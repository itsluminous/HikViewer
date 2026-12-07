package com.itsluminous.hikviewer.ui.grid

import android.view.View
import android.view.ViewGroup

/** The four arrow keys. Tab (forward and backward) keeps the default search. */
internal val DPAD_DIRECTIONS = setOf(View.FOCUS_LEFT, View.FOCUS_RIGHT, View.FOCUS_UP, View.FOCUS_DOWN)

/** The direct child of this group that is [view] or holds it (a button inside a tile), or null. */
internal fun ViewGroup.childHolding(view: View): View? {
    var child = view
    while (true) {
        val parent = child.parent as? ViewGroup ?: return null
        if (parent === this) return child
        child = parent
    }
}
