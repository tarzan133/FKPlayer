package com.fk.player

import android.app.Activity
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.ContextCompat

/** Thème « Cinéma Néon » : fond rose et cyan, contour en tube néon ; l'Accueil montre le titre choisi en grand. */
object Neon {
    val on: Boolean get() = Prefs.theme == 3

    fun install(a: Activity, root: View) {
        root.setBackgroundResource(R.drawable.bg_neon)
        a.findViewById<View>(R.id.aur1)?.setBackgroundResource(R.drawable.aurora_pink_neon)
        a.findViewById<View>(R.id.aur2)?.setBackgroundResource(R.drawable.aurora_cyan_neon)
        // Les cases à contour cyan (affiches, tuiles) prennent le contour néon dès qu'elles sont choisies
        a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            (now as? FrameLayout)?.takeIf { it.foreground != null && it.getTag(R.id.neon) == null }?.apply {
                setTag(R.id.neon, true); foreground = ContextCompat.getDrawable(a, R.drawable.focus_ring_neon)
            }
        }
    }
}