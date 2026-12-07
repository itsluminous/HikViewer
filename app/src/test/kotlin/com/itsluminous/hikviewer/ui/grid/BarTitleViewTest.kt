package com.itsluminous.hikviewer.ui.grid

import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.hikviewer.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * The bar's name slot: text when the name fits the width it is given, the logo otherwise; and the
 * bar ([GridTopBar]) that keeps the logo's width for it when the status runs long.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BarTitleViewTest {
    private val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_HikViewer)
    private val bar = LayoutInflater.from(context).inflate(R.layout.activity_grid, null)
    private val title = bar.findViewById<BarTitleView>(R.id.title)
    private val text = title.findViewById<TextView>(R.id.title_text)
    private val logo = title.findViewById<ImageView>(R.id.title_logo)

    /** Measures and lays out the slot at [width] px, as the bar's weight hands it over. */
    private fun layOut(width: Int) {
        title.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        title.layout(0, 0, title.measuredWidth, title.measuredHeight)
    }

    /** The width the name needs on one line, with the gap after it. */
    private fun needed(): Int {
        text.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        val params = text.layoutParams as android.view.ViewGroup.MarginLayoutParams
        return text.measuredWidth + params.marginStart + params.marginEnd
    }

    @Test
    fun `the name is text when it fits on one line and the logo when one pixel is missing`() {
        val needed = needed()
        layOut(needed)
        assertThat(title.showsText).isTrue()
        assertThat(text.visibility).isEqualTo(View.VISIBLE)
        assertThat(logo.visibility).isEqualTo(View.GONE)
        assertThat(text.lineCount).isEqualTo(1)
        layOut(needed - 1)
        assertThat(title.showsText).isFalse()
        assertThat(text.visibility).isEqualTo(View.GONE)
        assertThat(logo.visibility).isEqualTo(View.VISIBLE)
        assertThat(logo.drawable).isNotNull()
        // More room again (the phone turned, the status got shorter): the text comes back.
        layOut(needed + 100)
        assertThat(title.showsText).isTrue()
        assertThat(text.visibility).isEqualTo(View.VISIBLE)
        assertThat(logo.visibility).isEqualTo(View.GONE)
    }

    @Test
    fun `the slot is one accessibility node named HikViewer whichever face it draws`() {
        assertThat(title.contentDescription.toString()).isEqualTo("HikViewer")
        assertThat(title.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_YES)
        assertThat(text.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        assertThat(logo.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        assertThat(text.maxLines).isEqualTo(1)
    }

    @Test
    fun `a status too long for the bar wraps and leaves the logo and the buttons whole`() {
        val row = bar.findViewById<GridTopBar>(R.id.top_bar)
        val status = row.findViewById<TextView>(R.id.status)
        val settings = row.findViewById<View>(R.id.settings_button)
        status.text = "14 cameras · 7 live · 7 at 1 fps"
        val width = (400 * context.resources.displayMetrics.density).toInt()
        val height = context.resources.getDimensionPixelSize(R.dimen.top_bar_height)
        row.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        row.layout(0, 0, width, height)
        assertThat(title.showsText).isFalse()
        assertThat(title.width).isAtLeast(title.leastWidth)
        assertThat(logo.right).isAtMost(title.width)
        assertThat(logo.visibility).isEqualTo(View.VISIBLE)
        assertThat(settings.right).isAtMost(width - row.paddingRight)
        assertThat(status.lineCount).isEqualTo(2)
        assertThat(status.bottom).isAtMost(height)
        // Too long even for two lines: the second ends in an ellipsis instead of running out of the bar.
        status.text = "14 cameras · 7 live · 7 at 1 fps · 14 cameras · 7 live · 7 at 1 fps"
        row.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        row.layout(0, 0, width, height)
        assertThat(status.lineCount).isEqualTo(2)
        assertThat(status.layout.getEllipsisCount(1)).isGreaterThan(0)
        assertThat(title.width).isAtLeast(title.leastWidth)
        // A short status again: the limit goes and the status is one line.
        status.text = "14 live"
        row.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        row.layout(0, 0, width, height)
        assertThat(status.maxWidth).isEqualTo(Int.MAX_VALUE)
        assertThat(status.maxLines).isEqualTo(Int.MAX_VALUE)
        assertThat(status.ellipsize).isNull()
        assertThat(status.lineCount).isEqualTo(1)
        assertThat(title.showsText).isTrue()
    }

    @Test
    @org.robolectric.annotation.Config(fontScale = 2.0f)
    fun `with a very large font the capped status takes one line and stays inside the bar`() {
        val row = bar.findViewById<GridTopBar>(R.id.top_bar)
        val status = row.findViewById<TextView>(R.id.status)
        status.text = "14 cameras · 7 live · 7 at 1 fps"
        val width = (400 * context.resources.displayMetrics.density).toInt()
        val height = context.resources.getDimensionPixelSize(R.dimen.top_bar_height)
        row.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        row.layout(0, 0, width, height)
        assertThat(status.maxLines).isEqualTo(1)
        assertThat(status.lineCount).isEqualTo(1)
        assertThat(status.bottom).isAtMost(height)
        assertThat(title.width).isAtLeast(title.leastWidth)
    }
}
