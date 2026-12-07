package com.itsluminous.hikviewer.ui.grid

import android.content.Context
import android.text.Layout
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isGone
import androidx.core.view.isVisible
import com.itsluminous.hikviewer.R
import kotlin.math.ceil

/**
 * The grid's top bar. A plain [LinearLayout] hands the status, its first text child, all the
 * width it asks for, so a long status ("14 cameras · 7 live · 7 at 1 fps" in a large font) left
 * the app's name no room, not even for its logo, and pushed the Settings button off the edge. In
 * a row, this bar keeps at least the logo's width for the name ([BarTitleView.leastWidth]) and
 * the buttons' own widths: when they do not fit, the status gets a maximum width and wraps onto a
 * second line (one line when a very large font leaves the bar no room for two), and a status too
 * long for that ends in an ellipsis. In a column (the phone sideways, where the bar has no name
 * and the status is stacked in short lines) the status has no limit.
 *
 * The D-pad moves between the bar's buttons by fixed rules, not by the window's nearest-view
 * search: the bar is drawn over the grid's top row, so that search also sees the tiles under it
 * and in some 1 + N layouts took RIGHT from Layout to a tile instead of Settings ([focusSearch]).
 */
class GridTopBar
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : LinearLayout(context, attrs) {
        private val title: BarTitleView? by lazy { findViewById(R.id.title) }
        private val status: TextView? by lazy { findViewById(R.id.status) }

        /**
         * The view the D-pad goes to when it leaves the bar for the grid: DOWN from a row, or the
         * grid's side from a column. When this is null or returns null, the window's own search
         * decides.
         */
        var onLeave: (() -> View?)? = null

        /**
         * Moves the D-pad from a button. Along the bar it goes to the next button on screen and
         * stays on the end button at either end. Toward the grid it goes to [onLeave]. Away from
         * the grid it stays put. Tab and views outside the bar keep the default search.
         */
        override fun focusSearch(
            focused: View?,
            direction: Int,
        ): View? {
            val buttons = buttons()
            val index = focused?.let(::childHolding)?.let(buttons::indexOf) ?: -1
            if (index < 0 || direction !in DPAD_DIRECTIONS) return super.focusSearch(focused, direction)
            val axis = axis()
            return when (direction) {
                axis.back -> buttons.getOrNull(index - 1) ?: focused
                axis.forward -> buttons.getOrNull(index + 1) ?: focused
                axis.toGrid -> onLeave?.invoke() ?: super.focusSearch(focused, direction)
                else -> focused
            }
        }

        /** The focus directions along the bar and toward the grid, for its orientation and layout direction. */
        private class Axis(
            val back: Int,
            val forward: Int,
            val toGrid: Int,
        )

        /**
         * A row (the TV, a phone upright) sits above the grid. A column (a phone sideways) sits on
         * the grid's start side, which is the right side in a right-to-left language.
         */
        private fun axis(): Axis = when {
            orientation == HORIZONTAL -> Axis(FOCUS_LEFT, FOCUS_RIGHT, FOCUS_DOWN)
            layoutDirection == LAYOUT_DIRECTION_RTL -> Axis(FOCUS_UP, FOCUS_DOWN, FOCUS_LEFT)
            else -> Axis(FOCUS_UP, FOCUS_DOWN, FOCUS_RIGHT)
        }

        /** The focusable, visible children in screen order along the bar (left to right, or top to bottom). */
        private fun buttons(): List<View> = (0 until childCount)
            .map(::getChildAt)
            .filter { it.isVisible && it.isFocusable }
            .sortedBy { if (orientation == HORIZONTAL) it.left else it.top }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val title = title
            val status = status ?: return
            val applies =
                orientation == HORIZONTAL &&
                    MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED &&
                    title != null &&
                    !title.isGone
            val limited = status.maxWidth != Int.MAX_VALUE
            when {
                !applies -> if (limited) unlimit(status) else return
                !limited -> {
                    if (title.measuredWidth >= title.leastWidth) return
                    val room = statusRoom(widthMeasureSpec, heightMeasureSpec, title, status)
                    limit(status, room, heightMeasureSpec)
                }
                else -> {
                    // Already capped: lift the cap once the whole status fits beside the logo again.
                    val room = statusRoom(widthMeasureSpec, heightMeasureSpec, title, status)
                    if (oneLineWidth(status) <= room) unlimit(status) else limit(status, room, heightMeasureSpec)
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        /** The width [status] needs to draw its text on one line. */
        private fun oneLineWidth(status: TextView): Int =
            ceil(Layout.getDesiredWidth(status.text, status.paint)).toInt() +
                status.compoundPaddingLeft + status.compoundPaddingRight

        /** The width left for [status] once the name has its logo and every other child its own width. */
        private fun statusRoom(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
            title: BarTitleView,
            status: TextView,
        ): Int {
            var used =
                paddingLeft + paddingRight + title.leastWidth + horizontalMargins(title) + horizontalMargins(status)
            for (index in 0 until childCount) {
                val child = getChildAt(index)
                if (child === title || child === status || child.isGone) continue
                val params = child.layoutParams as MarginLayoutParams
                val vertical = paddingTop + paddingBottom + params.topMargin + params.bottomMargin
                val height = getChildMeasureSpec(heightMeasureSpec, vertical, params.height)
                child.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), height)
                used += child.measuredWidth + horizontalMargins(child)
            }
            return (MeasureSpec.getSize(widthMeasureSpec) - used).coerceAtLeast(0)
        }

        private fun horizontalMargins(view: View): Int {
            val params = view.layoutParams as MarginLayoutParams
            return params.marginStart + params.marginEnd
        }

        /**
         * Caps [status] at [maxWidth] and at as many lines as the bar's height holds (two at the
         * default font size, one with a very large one), ending the last in an ellipsis. Each
         * property is set only when it changes, so a measure that decides the same asks for no layout.
         */
        private fun limit(
            status: TextView,
            maxWidth: Int,
            heightMeasureSpec: Int,
        ) {
            val params = status.layoutParams as MarginLayoutParams
            val room =
                MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom - params.topMargin -
                    params.bottomMargin - status.compoundPaddingTop - status.compoundPaddingBottom
            val lines =
                if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || status.lineHeight <= 0) {
                    MOST_LINES
                } else {
                    (room / status.lineHeight).coerceIn(1, MOST_LINES)
                }
            if (status.maxWidth != maxWidth) status.maxWidth = maxWidth
            if (status.maxLines != lines) status.maxLines = lines
            if (status.ellipsize != TextUtils.TruncateAt.END) status.ellipsize = TextUtils.TruncateAt.END
        }

        /** Takes the cap of [limit] off again: the status got shorter, or the bar is a column. */
        private fun unlimit(status: TextView) {
            if (status.maxWidth != Int.MAX_VALUE) status.maxWidth = Int.MAX_VALUE
            if (status.maxLines != Int.MAX_VALUE) status.maxLines = Int.MAX_VALUE
            if (status.ellipsize != null) status.ellipsize = null
        }

        private companion object {
            /** The most lines a capped status takes, however tall the bar. */
            const val MOST_LINES = 2
        }
    }
