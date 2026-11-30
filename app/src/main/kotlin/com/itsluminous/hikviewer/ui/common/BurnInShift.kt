package com.itsluminous.hikviewer.ui.common

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.itsluminous.hikviewer.di.AppGraph
import kotlin.math.roundToInt

/**
 * Applies the "Shift the picture against burn-in" setting to every HikViewer window. Registered
 * once by the Application, like [KeepScreenOn]: when an Activity starts it moves the window's
 * content view (`android.R.id.content`, which holds the whole screen: tiles, dots, names, bars,
 * time labels) to the [PixelShift] offset for the current time, then moves it again at each later
 * step until the Activity stops. Settings calls [apply] itself when the switch is flipped.
 *
 * The move is a translation of that one view, rounded to whole pixels. Android draws the same
 * display lists at the new position: no measure, no layout, no redraw of the tiles. A
 * `SurfaceView` follows its parent's position and keeps its surface, so no decoder is reopened.
 * Touch hit testing follows the translation, so a tap lands on the tile where it is drawn. D-pad
 * focus search works on the layout, which does not change, and every view moves together, so
 * focus moves as before. Dialogs are windows of their own and do not move.
 *
 * Moving a `SurfaceView` while its surface is being created or destroyed crashed an Android 10
 * TV (see [com.itsluminous.hikviewer.ui.grid.CameraTileView]), so a move waits for the surfaces
 * to be quiet:
 * - A start only sets the offset, before the first frame. The first move after it comes at least
 *   [START_SETTLE_MILLIS] later.
 * - Every tile reports its surface being created, changed or destroyed ([surfaceEvent]). A step
 *   due less than [SURFACE_QUIET_MILLIS] after the last report waits [RETRY_MILLIS] and checks
 *   again. So does a step that finds a layout pending, because a layout can add or remove tiles.
 * A step that runs late moves to the offset of the time it runs.
 *
 * Nothing runs while no HikViewer screen is started: [onActivityStopped] removes the pending
 * step. The offset stays on the stopped window, because moving it while its surfaces go away is
 * the case the first guard avoids.
 */
object BurnInShift : Application.ActivityLifecycleCallbacks {
    /** How long a step waits when the surfaces are not quiet or a layout is pending. */
    const val RETRY_MILLIS: Long = 1_000L

    /** How long no surface may have been created, changed or destroyed before a step moves the content. */
    const val SURFACE_QUIET_MILLIS: Long = 2_000L

    /** The least time between a start and the first move after it. */
    const val START_SETTLE_MILLIS: Long = 30_000L

    /** The shared clock the walk follows. Tests and the debug demo mode pin it; nothing else sets it. */
    internal var clock: () -> Long = SystemClock::elapsedRealtime

    /** When a tile last reported a surface event, on [SystemClock.uptimeMillis]; never by default. Tests reset it. */
    internal var lastSurfaceEvent: Long = Long.MIN_VALUE

    /** A tile's surface was created, changed or destroyed. Main thread, like the surface callbacks. */
    fun surfaceEvent() {
        lastSurfaceEvent = SystemClock.uptimeMillis()
    }

    /**
     * True when no tile in the process reported a surface event in the last
     * [SURFACE_QUIET_MILLIS]: the rule for moving a `SurfaceView` safely, which the phone camera
     * screen's zoom follows too.
     */
    fun surfacesQuiet(): Boolean =
        lastSurfaceEvent == Long.MIN_VALUE || SystemClock.uptimeMillis() - lastSurfaceEvent >= SURFACE_QUIET_MILLIS

    private val handler by lazy { Handler(Looper.getMainLooper()) }

    /** The pending step of each started Activity. */
    private val pending = HashMap<Activity, Runnable>()

    /** Moves the content to the setting's offset now and schedules the next step, or puts it back when off. */
    fun apply(activity: Activity) {
        cancel(activity)
        val content = activity.findViewById<View>(android.R.id.content) ?: return
        if (!AppGraph.of(activity).settingsStore.pixelShift) {
            content.translationX = 0f
            content.translationY = 0f
            return
        }
        moveTo(content, PixelShift.offsetAt(PixelShift.stepAt(clock())))
        schedule(activity, content, maxOf(PixelShift.millisUntilNextStep(clock()), START_SETTLE_MILLIS))
    }

    private fun schedule(
        activity: Activity,
        content: View,
        delayMillis: Long,
    ) {
        val step =
            Runnable {
                pending.remove(activity)
                if (content.isLayoutRequested || !surfacesQuiet()) {
                    schedule(activity, content, RETRY_MILLIS)
                } else {
                    moveTo(content, PixelShift.offsetAt(PixelShift.stepAt(clock())))
                    schedule(activity, content, PixelShift.millisUntilNextStep(clock()))
                }
            }
        pending[activity] = step
        handler.postDelayed(step, delayMillis)
    }

    private fun moveTo(
        content: View,
        offset: PixelShift.Offset,
    ) {
        // Whole pixels: on a 1.33 density (720p TVs) a fractional offset would blur text and lines
        // and leave the video up to half a pixel off the hole its SurfaceView punches.
        val density = content.resources.displayMetrics.density
        content.translationX = (offset.xDp * density).roundToInt().toFloat()
        content.translationY = (offset.yDp * density).roundToInt().toFloat()
    }

    private fun cancel(activity: Activity) {
        pending.remove(activity)?.let(handler::removeCallbacks)
    }

    override fun onActivityStarted(activity: Activity) = apply(activity)

    override fun onActivityStopped(activity: Activity) = cancel(activity)

    override fun onActivityDestroyed(activity: Activity) = cancel(activity)

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) = Unit
}
