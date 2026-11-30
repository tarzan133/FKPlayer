package com.fk.player

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import androidx.lifecycle.lifecycleScope
import coil.load
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Accueil « Mosaïque » : grande tuile Direct + Films, Séries, Ma liste, Recherche, Paramètres. */
class HomeActivity : BaseActivity() {

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (needData()) return
        setContentView(if (Fx3d.on) R.layout.activity_home_3d else if (Neon.on) R.layout.activity_home_neon else if (Glass.on) R.layout.activity_home_glass else R.layout.activity_home)
        Glass.prepare(this)

        val live = findViewById<View>(R.id.tileLive)
        val films = findViewById<View>(R.id.tileFilms)
        val series = findViewById<View>(R.id.tileSeries)
        val fav = findViewById<View>(R.id.tileFav)
        val search = findViewById<View>(R.id.tileSearch)
        val settings = findViewById<View>(R.id.tileSettings)

        live.setOnClickListener { startActivity(Intent(this, LiveActivity::class.java)) }
        films.setOnClickListener { startActivity(Intent(this, VodActivity::class.java).putExtra("mode", VodActivity.MOVIES)) }
        series.setOnClickListener { startActivity(Intent(this, VodActivity::class.java).putExtra("mode", VodActivity.SERIES)) }
        fav.setOnClickListener { startActivity(Intent(this, VodActivity::class.java).putExtra("mode", VodActivity.FAV)) }
        search.setOnClickListener { startActivity(Intent(this, SearchActivity::class.java)) }
        settings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        if (Fx3d.on) {
            // Carrousel : Direct au centre dès l'ouverture
            val scroll = findViewById<android.widget.HorizontalScrollView>(R.id.homeScroll)
            Fx3d.row(scroll, listOf(search, films, live, series, fav, settings))
            scroll.post { scroll.scrollTo((live.parent as View).left + (live.left + live.right) / 2 - scroll.width / 2, 0) }
        } else if (Neon.on) {
            neonHome()
        } else if (Glass.on) {
            glassHome()
        } else {
            live.focusScale(1.02f)
            listOf(films, series, fav, search, settings).forEach { it.focusScale(1.04f) }
            popIn(live, films, series, fav, search, settings)
        }
        if (!big) {
            pulse(findViewById(R.id.liveDot))
            equalizer(findViewById(R.id.eq1), findViewById(R.id.eq2), findViewById(R.id.eq3))
            swing(findViewById(R.id.fanA), -9f, -13f)
            swing(findViewById(R.id.fanB), 7f, 11f)
        }

        (if (Glass.on) findViewById(R.id.tileHome) else live).requestFocus()

        // Dernier plantage : affiché une fois pour pouvoir le photographier et nous l'envoyer
        val crash = App.crashFile(this)
        if (crash.exists()) {
            val txt = crash.readText().lines().take(14).joinToString("\n"); crash.delete()
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("FK PLAYER s'est fermé la dernière fois")
                .setMessage("Prends une photo de ce message pour la correction :\n\n$txt").setPositiveButton("OK", null).showTv()
        }

        // Ouvert depuis les listes gardées sur la box : mise à jour discrète en arrière-plan
        // + vérification que le serveur répond toujours : nouvelle adresse du fournisseur → bascule toute seule
        if (intent.getBooleanExtra("refresh", false)) {
            lifecycleScope.launch {
                val before = Prefs.server
                try {
                    if (Repo.cacheAge() > 6 * 3600_000L || Repo.serverMoved()) { Repo.load(preferCache = false) { }; refreshTexts(); neonRows(); Glass.prepare(this@HomeActivity) }
                } catch (_: Exception) { }
                if (Prefs.server != before) toast("Nouvelle adresse du serveur : ${Prefs.server}")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTexts()
        resumeRow()
        neonRows()
        if (Glass.on && Repo.loaded) glassHero()
        // À l'ouverture, le focus est posé avant que les textes soient prêts (ou pas du tout en tactile)
        if (Neon.on && Repo.loaded) {
            menuHero(currentFocus ?: findViewById(R.id.tileLive))
            // « Continuer à regarder » vient peut-être d'apparaître au-dessus de la rangée choisie
            findViewById<android.widget.ScrollView>(R.id.rows).let { r -> r.postDelayed({ currentFocus?.let { r.findContainingRow(it) }?.let { r.smoothScrollTo(0, it.top) } }, 100) }
        }
    }

    /** Accueils à grande image et rangées d'affiches. */
    private val big get() = Neon.on || Glass.on

    /* ---------- Verre ---------- */

    private var heroItem: Item? = null
    private var heroSeries: String? = null

    private fun glassHome() {
        val watch = findViewById<View>(R.id.heroWatch)
        findViewById<View>(R.id.tileHome).setOnClickListener { if (watch.isShown) watch.requestFocus() }
        watch.setOnClickListener {
            val it = heroItem ?: return@setOnClickListener
            if (it.type == Type.MOVIE) playChoice(listOf(it), 0) else openResume(it, heroSeries)
        }
        findViewById<View>(R.id.heroFav).setOnClickListener { heroItem?.let { Prefs.toggleFav(it.key); glassFav() } }
        val rows = findViewById<android.widget.ScrollView>(R.id.rows)
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            val row = now?.let { rows.findContainingRow(it) } ?: return@addOnGlobalFocusChangeListener
            rows.post { rows.smoothScrollTo(0, row.top) }
        }
    }

    /** « À la une » : le dernier film ajouté, tant qu'aucune affiche n'est choisie. */
    private fun glassHero() {
        if (heroItem != null) { glassFav(); return }
        val first = (Repo.sorted(Repo.vod, Repo.SORT_RECENT) + Repo.series).firstOrNull()
        findViewById<View>(R.id.heroPanel).visibility = if (first == null) View.GONE else View.VISIBLE
        val any = listOf(R.id.resumeRow, R.id.newFilms, R.id.newSeries).any { findViewById<View>(it).visibility == View.VISIBLE }
        findViewById<View>(R.id.rowsPanel).visibility = if (any) View.VISIBLE else View.GONE
        first ?: return
        itemHero(first)
        findViewById<View>(R.id.heroWatch).requestFocus()
    }

    /** Haut depuis la rangee du dessus : bouton Regarder (sinon le focus part dans le menu de gauche, plus proche a l'oeil d'Android). */
    override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
        if (Glass.on && e.action == android.view.KeyEvent.ACTION_DOWN && e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) {
            val row = currentFocus?.let { findViewById<android.widget.ScrollView>(R.id.rows)?.findContainingRow(it) }
            val watch = findViewById<View>(R.id.heroWatch)
            if (row != null && row.top == 0 && watch.isShown) { watch.requestFocus(); return true }
        }
        return super.dispatchKeyEvent(e)
    }
    private fun glassFav() {
        val it = heroItem ?: return
        findViewById<TextView>(R.id.heroFav).apply {
            text = if (Prefs.isFav(it.key)) "♥  Dans Ma liste" else "♡  Ma liste"
            visibility = if (it.type == Type.EPISODE) View.GONE else View.VISIBLE
        }
    }

    /* ---------- Cinéma Néon ---------- */

    private var heroJob: Job? = null

    private fun neonHome() {
        findViewById<View>(R.id.aur2).visibility = View.GONE  // coupé net par le bas de la grande image
        val rows = findViewById<android.widget.ScrollView>(R.id.rows)
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            now ?: return@addOnGlobalFocusChangeListener
            menuHero(now)
            // La rangée choisie se cale en haut, titre compris ; le menu remet la première
            val row = rows.findContainingRow(now)
            if (row != null) rows.post { rows.smoothScrollTo(0, row.top) } else if (now.parent === findViewById<View>(R.id.tileLive).parent) rows.smoothScrollTo(0, 0)
        }
        // Image de fond qui respire lentement
        listOf("scaleX", "scaleY").forEach { p ->
            ObjectAnimator.ofFloat(findViewById<View>(R.id.heroImg), p, 1f, 1.08f).apply {
                duration = 12_000; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
            }
        }
    }

    private fun android.widget.ScrollView.findContainingRow(v: View): View? {
        val box = getChildAt(0)
        var x: View? = v
        while (x != null && x.parent !== box) x = x.parent as? View
        return x
    }

    /** Menu choisi : son nom et ses chiffres en grand, sur l'image du dernier film ajouté. */
    private fun menuHero(v: View) {
        val (title, sub) = when (v.id) {
            R.id.tileLive -> "TV en direct" to R.id.liveLast
            R.id.tileFilms -> "Films" to R.id.filmsSub
            R.id.tileSeries -> "Séries" to R.id.seriesSub
            R.id.tileFav -> "Ma liste" to R.id.favSub
            R.id.tileSearch -> "Recherche" to 0
            R.id.tileSettings -> "Paramètres" to 0
            else -> return
        }
        hero(title, if (sub != 0) findViewById<TextView>(sub).text else "", Repo.vod.firstOrNull { it.icon != null })
    }

    private fun hero(title: String, meta: CharSequence, item: Item?, details: Boolean = false) {
        findViewById<TextView>(R.id.heroTitle).text = title
        findViewById<TextView>(R.id.heroMeta).text = meta
        val plot = findViewById<TextView>(R.id.heroPlot); plot?.text = ""
        val img = findViewById<android.widget.ImageView>(R.id.heroImg)  // absente du thème Verre
        heroJob?.cancel()
        heroJob = lifecycleScope.launch {
            delay(350)  // on ne charge rien pour les affiches seulement traversées
            if (item?.icon != null) img?.load(item.icon) { crossfade(400) } else img?.clear()
            if (item?.type != Type.MOVIE) return@launch
            val i = Repo.vodInfo(item.id)
            ensureActive()  // vodInfo avale l'annulation : sans ça, la fiche d'un autre titre s'afficherait
            i ?: return@launch
            i.backdrop?.let { b -> img?.load(b) { crossfade(400) } }
            if (details) {
                plot?.text = i.plot ?: ""
                listOfNotNull(i.year, i.genre, i.duration, item.rating?.let { "★ $it" }).joinToString("  ·  ").let { if (it.isNotEmpty()) findViewById<TextView>(R.id.heroMeta).text = it }
            }
        }
    }

    private fun itemHero(it: Item, series: String? = null) {
        heroItem = it; heroSeries = series
        if (Glass.on) glassFav()
        hero(series ?: it.name, if (series != null) it.name else it.rating?.let { r -> "★ $r" } ?: "", it, details = true)
    }

    private val newAds = HashMap<Int, Adapter<Item>>()

    private fun neonRows() {
        if (!big || !Repo.loaded) return
        newRow(R.id.newFilms, R.id.newFilmsTitle, Repo.vod)
        newRow(R.id.newSeries, R.id.newSeriesTitle, Repo.series)
    }

    private fun newRow(id: Int, titleId: Int, all: List<Item>) {
        val rv = findViewById<androidx.recyclerview.widget.RecyclerView>(id) ?: return
        val list = Repo.sorted(all, Repo.SORT_RECENT).take(20)
        val vis = if (list.isEmpty()) View.GONE else View.VISIBLE
        rv.visibility = vis; findViewById<View>(titleId).visibility = vis
        val ad = newAds.getOrPut(id) {
            Adapter<Item>(posterLayout, 1.07f) { v, it, _ -> bindPoster(v, it) }.also { a ->
                a.focusTarget = R.id.card
                a.onFocus = { it, _ -> itemHero(it) }
                a.onClick = { _, i -> open(a.items, i) }
                rv.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this, androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false)
                rv.fast(); rv.adapter = a
            }
        }
        if (ad.items != list) ad.items = list  // sinon l'affiche choisie perdrait le focus au retour
    }

    private val posterLayout get() = if (Glass.on) R.layout.item_poster_row else R.layout.item_poster

    private fun bindPoster(v: View, it: Item) {
        v.layoutParams = v.layoutParams.apply { width = dp(if (big) 108 else 96) }
        v.findViewById<TextView>(R.id.name).text = it.name
        v.findViewById<TextView>(R.id.ini).text = it.name.take(40)
        val img = v.findViewById<RatioImageView>(R.id.img)
        if (it.icon != null) img.load(it.icon) { crossfade(true) } else img.clear()
        v.findViewById<View>(R.id.badge).visibility = View.GONE
        v.findViewById<View>(R.id.fav).visibility = View.GONE
    }

    /** Retour depuis une rangée : on remonte au menu au lieu de quitter l'appli. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (big && findViewById<View>(R.id.rows)?.hasFocus() == true) findViewById<View>(if (Glass.on) R.id.tileHome else R.id.tileLive).requestFocus()
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    /* ---------- Continuer à regarder ---------- */

    private var resumeAd: Adapter<Pair<Item, String?>>? = null

    private fun resumeRow() {
        if (!Repo.loaded) return
        val rv = findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.resumeRow) ?: return
        val list = Resume.items()
        val vis = if (list.isEmpty()) View.GONE else View.VISIBLE
        rv.visibility = vis; findViewById<View>(R.id.resumeTitle)?.visibility = vis
        val ad = resumeAd ?: Adapter<Pair<Item, String?>>(posterLayout, 1.07f) { v, (it, _), _ ->
            bindPoster(v, it)
            v.findViewById<android.widget.ProgressBar>(R.id.resume).apply { progress = Prefs.progress(it.key); visibility = View.VISIBLE }
        }.also { a ->
            a.focusTarget = R.id.card
            if (big) a.onFocus = { (it, series), _ -> itemHero(it, series) }
            a.onClick = { (it, series), _ -> openResume(it, series) }
            rv.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this, androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false)
            rv.fast(); rv.adapter = a; resumeAd = a
        }
        ad.items = list
    }

    /** Épisode : on ouvre la fiche de la série (elle se place sur l'épisode commencé) ; sinon lecture directe. */
    private fun openResume(it: Item, series: String?) {
        val serie = series?.let { n -> Repo.series.firstOrNull { s -> s.name == n } }
        when {
            it.type != Type.EPISODE -> open(listOf(it), 0)
            serie != null -> startActivity(Intent(this, SeriesActivity::class.java).putExtra("id", serie.id))
            else -> playChoice(listOf(it), 0, series)
        }
    }

    private fun refreshTexts() {
        if (!Repo.loaded) return
        val nf = java.text.NumberFormat.getIntegerInstance(java.util.Locale.FRANCE)
        findViewById<TextView>(R.id.liveCount)?.text = "DIRECT · ${nf.format(Repo.live.size)} chaînes"
        findViewById<TextView>(R.id.liveLast)?.text =
            if (Prefs.lastLiveName.isNotBlank()) "Dernière chaîne · ${Prefs.lastLiveName}" else "Toutes tes chaînes"
        findViewById<TextView>(R.id.liveBtn)?.text = if (Prefs.lastLiveName.isNotBlank()) "Reprendre le direct" else "Regarder le direct"

        val resume = Prefs.resumeKeys().firstNotNullOfOrNull { k -> if (k.startsWith("${Type.MOVIE}:")) Repo.byKey(k) else null }
        findViewById<TextView>(R.id.filmsSub)?.text = resume?.let { "Reprendre : ${it.name}" } ?: "${nf.format(Repo.vod.size)} films"
        findViewById<TextView>(R.id.seriesSub)?.text = "${nf.format(Repo.series.size)} séries"
        val favs = Prefs.favs()
        val ch = favs.count { it.startsWith("${Type.LIVE}:") }
        // Séries de Ma liste avec de nouveaux épisodes depuis la dernière visite
        val news = favs.count { k -> k.startsWith("${Type.SERIES}:") && Repo.byKey(k)?.let { Prefs.hasNew(it) } == true }
        findViewById<TextView>(R.id.favSub)?.text = "${favs.size - ch} titres · $ch chaînes" + if (news > 0) " · $news nouveauté" + (if (news > 1) "s" else "") else ""

        val chip = when {
            Repo.daysLeft() != null -> "Abonnement · " + daysText(Repo.daysLeft()!!)
            Prefs.mode == "m3u" -> "Playlist M3U"
            else -> "Abonnement illimité"
        }
        setTop("FK PLAYER", chip)
    }

    private fun swing(v: View, a: Float, b: Float) {
        ObjectAnimator.ofFloat(v, "rotation", a, b).apply {
            duration = 2500; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
        }
    }
}
