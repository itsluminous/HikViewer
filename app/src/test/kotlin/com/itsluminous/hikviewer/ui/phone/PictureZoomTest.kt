package com.itsluminous.hikviewer.ui.phone

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The zoom and pan arithmetic of the phone camera screen, on a 1600 x 900 picture. */
class PictureZoomTest {
    private fun zoom() = PictureZoom().apply { resize(W, H) }

    /** The picture covers the view: no edge of it is inside the view. */
    private fun PictureZoom.assertCovers() {
        assertThat(translationX).isAtMost(0f)
        assertThat(translationY).isAtMost(0f)
        assertThat(translationX + scale * width).isAtLeast(width - EPS)
        assertThat(translationY + scale * height).isAtLeast(height - EPS)
    }

    @Test
    fun `starts at the whole picture`() {
        val z = zoom()
        assertThat(z.scale).isEqualTo(1f)
        assertThat(z.translationX).isEqualTo(0f)
        assertThat(z.translationY).isEqualTo(0f)
        assertThat(z.isZoomed).isFalse()
    }

    @Test
    fun `a pinch keeps the picture point under the focus`() {
        val z = zoom()
        z.pinch(2f, 400f, 300f)
        assertThat(z.scale).isEqualTo(2f)
        // Picture point (400, 300) is still drawn at (400, 300).
        assertThat(z.scale * 400f + z.translationX).isWithin(EPS).of(400f)
        assertThat(z.scale * 300f + z.translationY).isWithin(EPS).of(300f)
        z.pinch(1.5f, 1000f, 600f)
        assertThat(z.scale).isWithin(EPS).of(3f)
        val px = (1000f - (-400f)) / 2f // the point under (1000, 600) before the second step
        assertThat(z.scale * px + z.translationX).isWithin(EPS).of(1000f)
        z.assertCovers()
    }

    @Test
    fun `moving fingers carry the picture with them`() {
        val z = zoom()
        z.pinch(2f, 800f, 450f)
        val before = z.translationX
        z.pinch(1f, 800f, 450f, 700f, 450f)
        assertThat(z.translationX).isWithin(EPS).of(before - 100f)
        assertThat(z.scale).isEqualTo(2f)
    }

    @Test
    fun `the scale stays between 1x and the maximum`() {
        val z = zoom()
        z.pinch(10f, 800f, 450f)
        assertThat(z.scale).isEqualTo(PictureZoom.MAX_SCALE)
        z.pinch(0.01f, 800f, 450f)
        assertThat(z.scale).isEqualTo(1f)
        assertThat(z.translationX).isEqualTo(0f)
        assertThat(z.translationY).isEqualTo(0f)
        z.pinch(Float.NaN, 800f, 450f)
        z.pinch(0f, 800f, 450f)
        z.pinch(-2f, 800f, 450f)
        assertThat(z.scale).isEqualTo(1f)
    }

    @Test
    fun `a pinch at a corner never shows a gap`() {
        val z = zoom()
        z.pinch(3f, 0f, 0f)
        assertThat(z.translationX).isEqualTo(0f)
        assertThat(z.translationY).isEqualTo(0f)
        z.pinch(1f, 0f, 0f, 2000f, 2000f) // fingers dragged far past the corner
        assertThat(z.translationX).isEqualTo(0f)
        assertThat(z.translationY).isEqualTo(0f)
        z.assertCovers()
        z.pinch(0.5f, W, H) // out again at the far corner
        z.assertCovers()
    }

    @Test
    fun `a pan stops at the picture's edges`() {
        val z = zoom()
        z.pinch(2f, 800f, 450f)
        z.panBy(10_000f, 10_000f)
        assertThat(z.translationX).isEqualTo(0f)
        assertThat(z.translationY).isEqualTo(0f)
        z.panBy(-10_000f, -10_000f)
        assertThat(z.translationX).isEqualTo(W - 2f * W)
        assertThat(z.translationY).isEqualTo(H - 2f * H)
        z.panBy(50f, 20f)
        assertThat(z.translationX).isEqualTo(-W + 50f)
        assertThat(z.translationY).isEqualTo(-H + 20f)
    }

    @Test
    fun `a pan at 1x moves nothing`() {
        val z = zoom()
        z.panBy(300f, -200f)
        assertThat(z.translationX).isEqualTo(0f)
        assertThat(z.translationY).isEqualTo(0f)
    }

    @Test
    fun `a double tap zooms in on the tapped point and the next one goes back`() {
        val z = zoom()
        z.toggleAt(1200f, 300f)
        assertThat(z.scale).isEqualTo(PictureZoom.DOUBLE_TAP_SCALE)
        assertThat(z.scale * 1200f + z.translationX).isWithin(EPS).of(1200f)
        assertThat(z.scale * 300f + z.translationY).isWithin(EPS).of(300f)
        z.toggleAt(100f, 100f)
        assertThat(z.isZoomed).isFalse()
        assertThat(z.translationX).isEqualTo(0f)
    }

    @Test
    fun `a pinch let go just above 1x snaps back to the whole picture`() {
        val z = zoom()
        z.pinch(1.04f, 800f, 450f)
        assertThat(z.isZoomed).isTrue()
        z.settle()
        assertThat(z.scale).isEqualTo(1f)
        assertThat(z.translationX).isEqualTo(0f)
        z.pinch(1.2f, 800f, 450f)
        z.settle()
        assertThat(z.scale).isWithin(EPS).of(1.2f)
    }

    @Test
    fun `reset goes back to the whole picture`() {
        val z = zoom()
        z.pinch(3f, 100f, 800f)
        z.reset()
        assertThat(z.scale).isEqualTo(1f)
        assertThat(z.translationX).isEqualTo(0f)
        assertThat(z.translationY).isEqualTo(0f)
        z.resize(W / 2, H / 2)
        assertThat(z.translationX).isEqualTo(0f)
    }

    @Test
    fun `a resize keeps the same detail at the centre`() {
        val z = zoom()
        z.pinch(2f, 400f, 300f)
        val centreX = (W / 2 - z.translationX) / (z.scale * W)
        val centreY = (H / 2 - z.translationY) / (z.scale * H)
        z.resize(800f, 450f) // the view at half the size, like upright after sideways
        assertThat(z.scale).isEqualTo(2f)
        assertThat((400f - z.translationX) / (z.scale * 800f)).isWithin(EPS).of(centreX)
        assertThat((225f - z.translationY) / (z.scale * 450f)).isWithin(EPS).of(centreY)
        z.assertCovers()
    }

    @Test
    fun `a snapshot restores on another size before and after the layout`() {
        val z = zoom()
        z.pinch(3f, 1500f, 100f)
        z.pinch(1f, 1500f, 100f, 1400f, 200f)
        val snapshot = z.snapshot()
        // A new instance after a rotation: restored before its first layout, then laid out.
        val turned = PictureZoom()
        turned.restore(snapshot)
        assertThat(turned.translationX).isEqualTo(0f)
        turned.resize(1920f, 1080f)
        assertThat(turned.scale).isWithin(EPS).of(3f)
        assertThat(turned.snapshot().centreX).isWithin(EPS).of(snapshot.centreX)
        assertThat(turned.snapshot().centreY).isWithin(EPS).of(snapshot.centreY)
        turned.assertCovers()
    }

    @Test
    fun `a snapshot out of range is brought back into range`() {
        val z = zoom()
        z.restore(PictureZoom.Snapshot(scale = 99f, centreX = -3f, centreY = Float.NaN))
        assertThat(z.scale).isEqualTo(PictureZoom.MAX_SCALE)
        z.assertCovers()
        z.restore(PictureZoom.Snapshot(scale = Float.NEGATIVE_INFINITY, centreX = 0.5f, centreY = 0.5f))
        assertThat(z.scale).isEqualTo(1f)
    }

    @Test
    fun `nothing moves before the first layout`() {
        val z = PictureZoom()
        z.pinch(2f, 10f, 10f)
        z.panBy(5f, 5f)
        assertThat(z.scale).isEqualTo(1f)
        assertThat(z.translationX).isEqualTo(0f)
    }

    private companion object {
        const val W = 1600f
        const val H = 900f
        const val EPS = 0.01f
    }
}
