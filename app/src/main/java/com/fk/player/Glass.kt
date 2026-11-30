package com.fk.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.WeakHashMap

/**
 * Thème « Verre » : panneaux de verre posés sur un mur d'affiches.
 * Le flou n'est calculé qu'une fois (petite image) puis dessiné derrière chaque panneau : rien à recalculer pendant la navigation.
 * Ses écrans sont dans « layout-night », ses couleurs dans « values-night » (voir Neon.applyColors).
 */
object Glass {
    val on: Boolean get() = Prefs.theme == 4

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wall: Bitmap? = null
    private var blur: Bitmap? = null
    private var posters: List<String> = emptyList()
    private val roots = WeakHashMap<View, Unit>()

    /* ---------- Pose sur un écran ---------- */

    fun install(a: Activity, root: View) {
        if (a is LoginActivity) return  // l'ouverture a son propre fond
        if (wall == null) render(emptyList()).let { wall = it; blur = soften(it) }
        val dim = a !is HomeActivity
        root.background = Wall(dim)
        roots[root] = Unit
        dress(root, dim)
        menu(a)
        // En entrant dans le menu ou les catégories, on arrive sur l'élément actif : traverser ne change rien
        val groups = listOfNotNull(a.findViewById<View>(R.id.tileHome)?.parent as? ViewGroup, a.findViewById<ViewGroup>(R.id.cats))
        a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, now ->
            val g = groups.firstOrNull { now?.parent === it && old != null && old.parent !== it } ?: return@addOnGlobalFocusChangeListener
            (0 until g.childCount).map { g.getChildAt(it) }.firstOrNull { it.isActivated }?.takeIf { it !== now }?.let { t -> t.post { t.requestFocus() } }
        }
    }

    private fun dress(v: View, dim: Boolean) {
        val r = v.resources.displayMetrics.density * 21
        when (v.tag) {
            "glass", "glass_pill" -> {
                v.background = Panel(v, if (v.tag == "glass") r else 999f * r, dim)
                v.clipToOutline = true
                v.addOnLayoutChangeListener { x, _, _, _, _, _, _, _, _ -> x.invalidate() }  // déplacé : le fond derrière n'est plus le même
            }
            "round" -> round(v, r)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) dress(v.getChildAt(i), dim)
    }

    /** Coins arrondis d'une image. */
    fun round(v: View, radius: Float) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(x: View, o: Outline) = o.setRoundRect(0, 0, x.width, x.height, radius)
        }
        v.clipToOutline = true
    }

    /* ---------- Menu de gauche ---------- */

    private fun menu(a: Activity) {
        val mode = a.intent.getIntExtra("mode", VodActivity.MOVIES)
        val active = when (a) {
            is LiveActivity -> R.id.tileLive
            is VodActivity -> if (mode == VodActivity.SERIES) R.id.tileSeries else if (mode == VodActivity.FAV) R.id.tileFav else R.id.tileFilms
            is DetailActivity -> R.id.tileFilms
            is SeriesActivity -> R.id.tileSeries
            is SearchActivity -> R.id.tileSearch
            is SettingsActivity -> R.id.tileSettings
            else -> R.id.tileHome
        }
        a.findViewById<View>(active)?.isActivated = true
        if (a is HomeActivity) return  // l'Accueil a ses propres actions
        fun go(id: Int, target: Intent?) = a.findViewById<View>(id)?.setOnClickListener {
            if (id == active && a !is DetailActivity && a !is SeriesActivity) return@setOnClickListener  // déjà là
            // Toujours par-dessus l'Accueil : Retour y ramène, sans empiler les écrans
            val home = Intent(a, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (target == null) a.startActivity(home) else a.startActivities(arrayOf(home, target))
        }
        fun vod(m: Int) = Intent(a, VodActivity::class.java).putExtra("mode", m)
        go(R.id.tileHome, null)
        go(R.id.tileLive, Intent(a, LiveActivity::class.java))
        go(R.id.tileFilms, vod(VodActivity.MOVIES))
        go(R.id.tileSeries, vod(VodActivity.SERIES))
        go(R.id.tileFav, vod(VodActivity.FAV))
        go(R.id.tileSearch, Intent(a, SearchActivity::class.java))
        go(R.id.tileSettings, Intent(a, SettingsActivity::class.java))
    }

    /* ---------- Mur d'affiches ---------- */

    /** Construit le mur avec les dernières affiches, en arrière-plan ; les couleurs de remplacement restent si rien ne charge. */
    fun prepare(c: Context) {
        if (!on) return
        val app = c.applicationContext
        scope.launch {
            val v = Repo.sorted(Repo.vod, Repo.SORT_RECENT).mapNotNull { it.icon }.distinct().take(20)
            val s = Repo.sorted(Repo.series, Repo.SORT_RECENT).mapNotNull { it.icon }.distinct().take(10)
            val urls = v + s
            if (urls.isEmpty() || urls == posters) return@launch
            val imgs = urls.map { u ->
                async {
                    withTimeoutOrNull(10_000) {
                        val req = ImageRequest.Builder(app).data(u).size(CW, CH).allowHardware(false).build()
                        (app.imageLoader.execute(req).drawable as? BitmapDrawable)?.bitmap
                    }
                }
            }.awaitAll().filterNotNull()
            if (imgs.isEmpty()) return@launch
            val w = render(imgs); val b = soften(w)
            withContext(Dispatchers.Main) {
                posters = urls; wall = w; blur = b
                roots.keys.toList().forEach { redraw(it) }
            }
        }
    }

    private fun redraw(v: View) {
        if (v.background is Wall || v.background is Panel) v.invalidate()
        if (v is ViewGroup) for (i in 0 until v.childCount) redraw(v.getChildAt(i))
    }

    private const val W = 960
    private const val H = 540
    private const val CW = 128   // case du mur
    private const val CH = 180
    private const val GAP = 12

    private val colors = arrayOf(
        intArrayOf(0xFFFF9A56.toInt(), 0xFF7A2848.toInt(), 0xFF1A1030.toInt()),
        intArrayOf(0xFFB36BFF.toInt(), 0xFF472A8C.toInt(), 0xFF130B2E.toInt()),
        intArrayOf(0xFFFFD36B.toInt(), 0xFFA8582A.toInt(), 0xFF26120D.toInt()),
        intArrayOf(0xFF39C6D6.toInt(), 0xFF17507E.toInt(), 0xFF0A1630.toInt()),
        intArrayOf(0xFF6FD39A.toInt(), 0xFF1D6A5C.toInt(), 0xFF081C22.toInt()),
        intArrayOf(0xFF7FA6FF.toInt(), 0xFF2A46A0.toInt(), 0xFF0A1130.toInt()),
    )

    private fun render(imgs: List<Bitmap>): Bitmap {
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(0xFF03060D.toInt())
        c.save()
        c.translate(-135f, -195f); c.rotate(-12f, 697f, 474f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val m = Matrix()
        for (n in 0 until 50) {
            val x = (n % 10) * (CW + GAP).toFloat(); val y = (n / 10) * (CH + GAP).toFloat()
            val k = n * 7 + n / 10  // ni deux affiches pareilles côte à côte, ni des colonnes identiques
            if (imgs.isEmpty()) {
                p.shader = LinearGradient(x, y, x + CW * 0.35f, y + CH, colors[k % colors.size], floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            } else {
                val b = imgs[k % imgs.size]
                val s = maxOf(CW / b.width.toFloat(), CH / b.height.toFloat())
                m.setScale(s, s); m.postTranslate(x + (CW - b.width * s) / 2, y + (CH - b.height * s) / 2)
                p.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
            }
            p.alpha = 204
            c.drawRoundRect(RectF(x, y, x + CW, y + CH), 12f, 12f, p)
        }
        c.restore()
        // Assombri à gauche (menu) et en bas (rangées), bleuté à droite
        p.alpha = 255
        p.shader = LinearGradient(0f, 0f, W.toFloat(), 0f, intArrayOf(0xE0030816.toInt(), 0x73030A1E, 0x6600286E), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)
        p.shader = LinearGradient(0f, H.toFloat(), 0f, H * 0.4f, 0xE602050E.toInt(), 0x0002050E, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)
        return out
    }

    /** Copie réduite et floutée du mur, couleurs un peu ravivées. */
    private fun soften(src: Bitmap): Bitmap {
        val w = 160; val h = 90
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).drawBitmap(src, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.5f) })
        })
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        repeat(3) { boxBlur(px, w, h, 3) }
        b.setPixels(px, 0, w, 0, 0, w, h)
        return b
    }

    /** Flou carré de rayon [r] sur une image opaque, bords prolongés. */
    internal fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        fun pass(lines: Int, len: Int, at: (Int, Int) -> Int) {
            val line = IntArray(len); val n = 2 * r + 1
            for (l in 0 until lines) {
                for (i in 0 until len) line[i] = px[at(l, i)]
                for (i in 0 until len) {
                    var cr = 0; var cg = 0; var cb = 0
                    for (d in -r..r) {
                        val v = line[(i + d).coerceIn(0, len - 1)]
                        cr += v shr 16 and 255; cg += v shr 8 and 255; cb += v and 255
                    }
                    px[at(l, i)] = (255 shl 24) or (cr / n shl 16) or (cg / n shl 8) or (cb / n)
                }
            }
        }
        pass(h, w) { l, i -> l * w + i }
        pass(w, h) { l, i -> i * w + l }
    }

    /* ---------- Dessins ---------- */

    private const val DIM = 0x6B020612  // listes et fiches : mur plus sombre que l'Accueil

    private abstract class Simple : Drawable() {
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class Wall(private val dim: Boolean) : Simple() {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG)
        override fun draw(c: Canvas) {
            wall?.let { c.drawBitmap(it, null, bounds, p) }
            if (dim) c.drawColor(DIM)
        }
    }

    private class Panel(private val v: View, private val radius: Float, private val dim: Boolean) : Simple() {
        private val back = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DIM }
        private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = v.resources.displayMetrics.density }
        private val m = Matrix(); private val loc = IntArray(2); private val box = RectF()
        private var last: Bitmap? = null; private var shader: BitmapShader? = null

        private fun r() = minOf(radius, bounds.height() / 2f)

        override fun onBoundsChange(b: Rect) {
            val w = b.width().toFloat(); val h = b.height().toFloat()
            tint.shader = LinearGradient(0f, 0f, w, h, intArrayOf(0x33FFFFFF, 0x0DFFFFFF, 0x1A007BFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            edge.shader = LinearGradient(0f, 0f, 0f, h, 0x80FFFFFF.toInt(), 0x40FFFFFF, Shader.TileMode.CLAMP)
        }

        override fun draw(c: Canvas) {
            val bmp = blur ?: return
            if (bmp !== last) { last = bmp; shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            // Le morceau de mur flou qui se trouve exactement derrière ce panneau
            v.getLocationInWindow(loc)
            m.setScale(v.rootView.width / bmp.width.toFloat(), v.rootView.height / bmp.height.toFloat())
            m.postTranslate(-loc[0].toFloat(), -loc[1].toFloat())
            shader?.setLocalMatrix(m); back.shader = shader
            box.set(bounds)
            val r = r()
            c.drawRoundRect(box, r, r, back)
            if (dim) c.drawRoundRect(box, r, r, shade)
            c.drawRoundRect(box, r, r, tint)
            box.inset(edge.strokeWidth / 2, edge.strokeWidth / 2)
            c.drawRoundRect(box, r, r, edge)
        }

        override fun getOutline(o: Outline) = o.setRoundRect(bounds, r())
    }
}
