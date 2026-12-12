package com.taxigroupe.tn.ui

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * Garde toolbar / boutons hors des barres système (status + navigation).
 */
object UiInsets {
    fun pinTop(view: View) {
        val start = view.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = start + bars.top)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    fun pinBottom(view: View) {
        val start = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(bottom = start + bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    fun pinVertical(view: View) {
        val top0 = view.paddingTop
        val bottom0 = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.updatePadding(top = top0 + bars.top, bottom = bottom0 + bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}
