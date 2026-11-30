package com.itsluminous.hikviewer.ui.phone

/**
 * The zoom and pan of the phone camera screen's picture, as plain numbers with no Android in them.
 *
 * The picture fills a view of [width] x [height] pixels. Zoomed, a point `p` of the picture is
 * drawn at `scale * p + translation`, with the pivot at the view's top-left corner. [scale] runs
 * from 1 (the whole picture, as before zoom existed) to [maxScale], and the translation is always
 * clamped so the scaled picture covers the whole view: there is never a black gap at an edge.
 *
 * A pinch keeps the picture point under the fingers under the fingers: the point under the old
 * focus moves to the new focus while the scale changes. A pan moves the picture with the finger.
 * A double tap zooms to [DOUBLE_TAP_SCALE] on the tapped point, or back to 1 when zoomed.
 *
 * The view's size can change (the first layout, a rotation). [resize] keeps the picture point at
 * the view's centre where it was, as a fraction of the picture, so the same detail stays in view.
 */
class PictureZoom(
    val maxScale: Float = MAX_SCALE,
) {
    /** The view's width in pixels; 0 before the first layout. */
    var width: Float = 0f
        private set

    /** The view's height in pixels; 0 before the first layout. */
    var height: Float = 0f
        private set

    /** 1 is the whole picture; never below 1 or above [maxScale]. */
    var scale: Float = 1f
        private set

    /** Horizontal shift in pixels, between `width - scale * width` and 0. */
    var translationX: Float = 0f
        private set

    /** Vertical shift in pixels, between `height - scale * height` and 0. */
    var translationY: Float = 0f
        private set

    /** The picture point at the view's centre as a fraction of the picture, kept for [resize]. */
    private var centreX = HALF
    private var centreY = HALF

    /** True while the picture is enlarged enough to count: swipes then pan instead of switching camera. */
    val isZoomed: Boolean get() = scale > 1f + ZOOMED_EPSILON

    /** Sets the view's size, keeping the picture point at the centre where it was. */
    fun resize(
        newWidth: Float,
        newHeight: Float,
    ) {
        width = newWidth.coerceAtLeast(0f)
        height = newHeight.coerceAtLeast(0f)
        translationX = width * HALF - scale * width * centreX
        translationY = height * HALF - scale * height * centreY
        clampAndRemember()
    }

    /**
     * One step of a pinch: the scale multiplies by [factor] around the focus point, and the picture
     * follows the focus as it moves from ([fromX], [fromY]) to ([toX], [toY]). View pixels.
     */
    fun pinch(
        factor: Float,
        fromX: Float,
        fromY: Float,
        toX: Float = fromX,
        toY: Float = fromY,
    ) {
        if (width <= 0f || height <= 0f || factor.isNaN() || factor <= 0f) return
        val newScale = (scale * factor).coerceIn(1f, maxScale)
        // The picture point under the old focus, which must end under the new focus.
        val pictureX = (fromX - translationX) / scale
        val pictureY = (fromY - translationY) / scale
        scale = newScale
        translationX = toX - newScale * pictureX
        translationY = toY - newScale * pictureY
        clampAndRemember()
    }

    /** Moves the picture by ([dx], [dy]) view pixels, as far as its edges allow. */
    fun panBy(
        dx: Float,
        dy: Float,
    ) {
        if (width <= 0f || height <= 0f) return
        translationX += dx
        translationY += dy
        clampAndRemember()
    }

    /** A double tap at ([x], [y]): back to the whole picture when zoomed, else [DOUBLE_TAP_SCALE] there. */
    fun toggleAt(
        x: Float,
        y: Float,
    ) {
        if (isZoomed) reset() else pinch(DOUBLE_TAP_SCALE.coerceAtMost(maxScale) / scale, x, y)
    }

    /** After the fingers lift: a pinch that ended just above 1 snaps back to the whole picture. */
    fun settle() {
        if (scale < SNAP_TO_FIT_BELOW) reset()
    }

    /** The whole picture again. */
    fun reset() {
        scale = 1f
        translationX = 0f
        translationY = 0f
        centreX = HALF
        centreY = HALF
    }

    /** What a rotation carries over: the scale and the picture point at the view's centre. */
    fun snapshot(): Snapshot = Snapshot(scale, centreX, centreY)

    /** Takes [snapshot] back; the translation follows from the current (or next) [resize]. */
    fun restore(snapshot: Snapshot) {
        scale = snapshot.scale.takeIf { it.isFinite() }?.coerceIn(1f, maxScale) ?: 1f
        centreX = snapshot.centreX.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: HALF
        centreY = snapshot.centreY.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: HALF
        resize(width, height)
    }

    private fun clampAndRemember() {
        translationX = translationX.coerceIn(width - scale * width, 0f)
        translationY = translationY.coerceIn(height - scale * height, 0f)
        if (width > 0f) centreX = (width * HALF - translationX) / (scale * width)
        if (height > 0f) centreY = (height * HALF - translationY) / (scale * height)
    }

    /** The zoom as fractions, independent of the view's size: see [snapshot]. */
    data class Snapshot(
        val scale: Float,
        val centreX: Float,
        val centreY: Float,
    )

    /** Limits. */
    companion object {
        /** The largest enlargement: past 4x a sub-stream's pixels are blocks. */
        const val MAX_SCALE: Float = 4f

        /** Where a double tap zooms to. */
        const val DOUBLE_TAP_SCALE: Float = 2.5f

        /** A pinch released below this scale goes back to the whole picture. */
        const val SNAP_TO_FIT_BELOW: Float = 1.05f

        /** Scales this close to 1 count as the whole picture. */
        const val ZOOMED_EPSILON: Float = 0.01f

        private const val HALF = 0.5f
    }
}
