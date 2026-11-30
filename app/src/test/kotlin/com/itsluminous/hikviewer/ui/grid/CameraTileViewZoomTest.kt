package com.itsluminous.hikviewer.ui.grid

import android.graphics.Rect
import android.graphics.Region
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.hikviewer.R
import org.junit.Test
import org.junit.runner.RunWith

/** The phone camera screen's zoom as the tile draws it: clip bounds and the transparent-region hint. */
@RunWith(AndroidJUnit4::class)
class CameraTileViewZoomTest {
    private val context: android.content.Context =
        ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_HikViewer)
    private val tile =
        CameraTileView(context).apply {
            measure(
                View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, W, H)
        }

    @Test
    fun `a zoom scales and shifts only the picture and clips it to the tile`() {
        tile.setPictureTransform(2f, -100f, -50f)
        for (id in listOf(R.id.surface, R.id.still)) {
            val picture = tile.findViewById<View>(id)
            assertThat(picture.scaleX).isEqualTo(2f)
            assertThat(picture.scaleY).isEqualTo(2f)
            assertThat(picture.pivotX).isEqualTo(0f)
            assertThat(picture.translationX).isEqualTo(-100f)
            assertThat(picture.translationY).isEqualTo(-50f)
            // The tile in the picture's own coordinates: (0 + 100) / 2 .. (400 + 100) / 2, and so on.
            assertThat(picture.clipBounds).isEqualTo(Rect(50, 25, 250, 138))
        }
        for (id in listOf(R.id.live_dot, R.id.name, R.id.fps, R.id.spinner, R.id.error_overlay, R.id.focus_frame)) {
            val overlay = tile.findViewById<View>(id)
            assertThat(overlay.scaleX).isEqualTo(1f)
            assertThat(overlay.translationX).isEqualTo(0f)
            assertThat(overlay.clipBounds).isNull()
        }
        tile.setPictureTransform(1f, 0f, 0f)
        val surface = tile.findViewById<View>(R.id.surface)
        assertThat(surface.scaleX).isEqualTo(1f)
        assertThat(surface.translationX).isEqualTo(0f)
        assertThat(surface.clipBounds).isNull() // the grid's tile, as before zoom existed
    }

    @Test
    fun `zoomed, the transparent-region hint stays inside the tile`() {
        // Stands in for a SurfaceView, which adds its unscaled rectangle at its shifted position.
        tile.addView(
            object : View(context) {
                override fun gatherTransparentRegion(region: Region?): Boolean {
                    region?.op(Rect(-300, -200, 300, 200), Region.Op.UNION)
                    return true
                }
            },
        )
        val elsewhere = Rect(1000, 1000, 1100, 1100) // another view's transparent area, left alone
        val zoomed = Region(elsewhere)
        tile.setPictureTransform(2f, -300f, -200f)
        tile.gatherTransparentRegion(zoomed)
        assertThat(zoomed.contains(-10, -10)).isFalse()
        assertThat(zoomed.contains(10, 10)).isTrue()
        assertThat(zoomed.contains(1050, 1050)).isTrue()
        assertThat(Rect(0, 0, W, H).contains(zoomed.bounds.left, zoomed.bounds.top)).isTrue()

        val plain = Region()
        tile.setPictureTransform(1f, 0f, 0f)
        tile.gatherTransparentRegion(plain)
        assertThat(plain.contains(-10, -10)).isTrue() // at 1x the tile does not touch the hint
    }

    private companion object {
        const val W = 400
        const val H = 225
    }
}
