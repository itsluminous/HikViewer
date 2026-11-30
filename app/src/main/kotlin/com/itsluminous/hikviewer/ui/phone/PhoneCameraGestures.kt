package com.itsluminous.hikviewer.ui.phone

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import com.itsluminous.hikviewer.ui.common.SwipeDetector
import kotlin.math.hypot

/**
 * The phone camera screen's touch gestures on the picture, in the picture's own coordinates:
 * - Two fingers pinch the picture between 1x and [PictureZoom.MAX_SCALE], around the point
 *   between them, and moving both fingers moves the picture with them.
 * - One finger dragged over a zoomed picture pans it. At 1x the same horizontal swipe switches
 *   camera ([onStep], +1 or -1, as [SwipeDetector] decides), so a swipe never does both.
 * - A double tap zooms in on the tapped point, or back to 1x when zoomed. It acts when the second
 *   tap lifts where it landed, so a tap followed at once by a pinch is a pinch, and a tap
 *   followed at once by a drag is neither, not a jump to 2.5x first.
 * - A single tap is [onTap] (sideways: show or hide the controls), confirmed once the double-tap
 *   window has passed, as before zoom existed.
 *
 * A gesture that had a second finger in it never ends in a camera switch, even when it ends at 1x
 * or the fingers hardly spread (a pinch that never got past the platform's slop is still a
 * pinch), and a swipe that started zoomed only pans. The platform's one-finger "quick scale" (double tap, then
 * drag) is off, because its first tap is the double tap that toggles zoom here. Long press is off
 * too: it would stop the pan of a finger that rested before it moved.
 *
 * [onChange] runs after every change of [zoom], so the owner can move the picture. While
 * [canMove] says no, pinches, pans and double taps change nothing; swipes and taps still work.
 */
class PhoneCameraGestures(
    context: Context,
    val zoom: PictureZoom,
    private val onTap: (() -> Unit)?,
    private val onStep: (Int) -> Unit,
    private val onChange: () -> Unit,
    private val canMove: () -> Boolean = { true },
) {
    /** True from a second finger's touch to the end of its gesture: no swipe may come out of it. */
    private var twoFingersThisGesture = false

    /** True from a pinch's start to the end of its gesture: the zoom settles when it lifts. */
    private var pinchedThisGesture = false

    /** A pinch ended while [canMove] said no: the zoom settles at the next event that may move it. */
    private var settlePending = false

    /** True when the gesture's first finger came down on a zoomed picture. */
    private var startedZoomed = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val scaleListener =
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private var lastX = 0f
            private var lastY = 0f

            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (!canMove()) return false
                pinchedThisGesture = true
                lastX = detector.focusX
                lastY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!canMove()) return false
                zoom.pinch(detector.scaleFactor, lastX, lastY, detector.focusX, detector.focusY)
                lastX = detector.focusX
                lastY = detector.focusY
                onChange()
                return true
            }
        }

    private val scaleDetector =
        ScaleGestureDetector(context, scaleListener).apply { isQuickScaleEnabled = false }

    private val tapListener =
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val tap = onTap ?: return false
                tap()
                return true
            }

            private var secondTapX = 0f
            private var secondTapY = 0f

            override fun onDoubleTap(e: MotionEvent): Boolean = true

            override fun onDoubleTapEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        secondTapX = e.x
                        secondTapY = e.y
                    }
                    // GestureDetector stops sending these when a second finger lands, so an UP
                    // here belongs to a one-finger second tap; one that travelled is a drag.
                    MotionEvent.ACTION_UP -> {
                        val stayed = hypot(e.x - secondTapX, e.y - secondTapY) <= touchSlop
                        if (stayed && !twoFingersThisGesture && canMove()) {
                            zoom.toggleAt(secondTapX, secondTapY)
                            onChange()
                        }
                    }
                }
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (!zoom.isZoomed || e2.pointerCount > 1 || scaleDetector.isInProgress || !canMove()) return false
                zoom.panBy(-distanceX, -distanceY)
                onChange()
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float,
            ): Boolean {
                if (twoFingersThisGesture || startedZoomed || zoom.isZoomed) return false
                val start = e1 ?: return false
                val direction = SwipeDetector.direction(e2.x - start.x, e2.y - start.y, velocityX) ?: return false
                onStep(direction)
                return true
            }
        }

    private val gestureDetector =
        GestureDetector(context, tapListener).apply { setIsLongpressEnabled(false) }

    /** Feeds one event of a gesture that began on the picture, in the picture's coordinates. */
    fun onTouchEvent(event: MotionEvent) {
        if (settlePending && canMove()) {
            settlePending = false
            settle()
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                twoFingersThisGesture = false
                pinchedThisGesture = false
                startedZoomed = zoom.isZoomed
            }
            MotionEvent.ACTION_POINTER_DOWN -> twoFingersThisGesture = true
        }
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        val ended = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        if (ended && pinchedThisGesture) {
            // A cancel too (the system took the gesture over): a pinch left just above 1x would
            // look like the whole picture while blocking the swipe.
            if (canMove()) settle() else settlePending = true
        }
    }

    private fun settle() {
        val before = zoom.scale
        zoom.settle()
        if (zoom.scale != before) onChange()
    }
}
