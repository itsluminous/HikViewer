package com.itsluminous.hikviewer.ui.grid

import android.content.Context
import android.text.Layout
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isGone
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
 */
class GridTopBar
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : LinearLayout(context, attrs) {
        private val title: BarTitleView? by lazy { findViewById(R.id.title) }
        private val status: TextView? by lazy { findViewById(R.id.status) }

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
