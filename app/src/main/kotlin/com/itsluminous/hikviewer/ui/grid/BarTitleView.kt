package com.itsluminous.hikviewer.ui.grid

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.itsluminous.hikviewer.R
import kotlin.math.ceil

/**
 * The app's name at the start of the grid's top bar, which gets whatever width the status and the
 * buttons leave. It is drawn as text when "HikViewer" and the 8 dp gap after it fit that width on
 * one line, and as the app's
 * logo when it does not, so the name never wraps onto a second line. The decision is made on every
 * measure from the width the bar hands over, so it follows a rotation, a font scale change and a
 * status text that grows or shrinks. A measure with no width limit (a probe) keeps the last
 * decision. Either way the slot itself is the one accessibility node, named by its content
 * description; the text and the logo inside it are not announced on their own.
 *
 * Children, from the layout: the name ([R.id.title_text]) and the logo ([R.id.title_logo]).
 */
class BarTitleView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : FrameLayout(context, attrs) {
        private val text: TextView by lazy { findViewById(R.id.title_text) }
        private val logo: ImageView by lazy { findViewById(R.id.title_logo) }

        /** The narrowest width that still shows the logo whole; the bar keeps at least this much ([GridTopBar]). */
        val leastWidth: Int
            get() = paddingLeft + paddingRight + outerWidth(logo, logo.layoutParams.width)

        /** True while the name is drawn as text, false while the logo stands in for it. */
        var showsText: Boolean = true
            private set

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
                val label = text
                val textWidth = ceil(label.paint.measureText(label.text, 0, label.text.length)).toInt()
                val needed = outerWidth(label, textWidth + label.compoundPaddingLeft + label.compoundPaddingRight)
                showsText = needed <= available
                show(label, showsText)
                show(logo, !showsText)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        /** [width] plus [view]'s start and end margins. */
        private fun outerWidth(
            view: View,
            width: Int,
        ): Int {
            val params = view.layoutParams as MarginLayoutParams
            return width + params.marginStart + params.marginEnd
        }

        /** Changes [view]'s visibility only when it differs: a measure that decides the same asks for no layout. */
        private fun show(
            view: View,
            shown: Boolean,
        ) {
            val wanted = if (shown) VISIBLE else GONE
            if (view.visibility != wanted) view.visibility = wanted
        }
    }
