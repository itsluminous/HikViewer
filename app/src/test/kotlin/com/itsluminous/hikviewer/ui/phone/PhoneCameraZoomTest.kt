package com.itsluminous.hikviewer.ui.phone

import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.widget.TextView
import androidx.activity.viewModels
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.hikviewer.HikViewerApp
import com.itsluminous.hikviewer.R
import com.itsluminous.hikviewer.core.auth.Region
import com.itsluminous.hikviewer.core.devices.Camera
import com.itsluminous.hikviewer.core.stream.StreamException
import com.itsluminous.hikviewer.fakes.FakeCloudServices
import com.itsluminous.hikviewer.fakes.TestGraph
import com.itsluminous.hikviewer.ui.UI_DEADLINE_MILLIS
import com.itsluminous.hikviewer.ui.UI_POLL_MILLIS
import com.itsluminous.hikviewer.ui.common.BurnInShift
import com.itsluminous.hikviewer.ui.grid.CameraTileView
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * Pinch to zoom on the phone camera screen: two fingers zoom the picture, one finger pans it while
 * zoomed, a swipe switches camera only at 1x, a double tap toggles the zoom, a tap still toggles
 * the controls sideways, and the overlays are never scaled.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp-port-xhdpi")
class PhoneCameraZoomTest {
    private val app = ApplicationProvider.getApplicationContext<HikViewerApp>()
    private val cloud =
        FakeCloudServices(cameraCount = 4, signalCount = 3).apply {
            playbackPaced = false
            playbackHold = true
            playbackFramesPerWindow = 24
        }
    private val account get() = cloud.accounts.single()

    @Before
    fun setUp() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        app.graph = TestGraph.create(app, cloud, topBarAutoHideMillis = IDLE_MILLIS)
        kotlinx.coroutines.runBlocking {
            app.graph.account.login("a", "secret", Region.INDIA)
            app.graph.account.loadInventory()
        }
        app.graph.settingsStore.verificationCode = FakeCloudServices.GOOD_CODE
    }

    private fun awaitUi(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + UI_DEADLINE_MILLIS
        while (!condition() && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(UI_POLL_MILLIS)
        }
        ShadowLooper.idleMainLooper()
        assertThat(condition()).isTrue()
    }

    private fun launch(
        index: Int = 0,
        block: (ActivityScenario<PhoneCameraActivity>) -> Unit,
    ) = ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, index)).use { scenario ->
        awaitUi { account.opened.isNotEmpty() }
        scenario.onActivity { it.surfaceCreated() }
        block(scenario)
    }

    /**
     * Robolectric's `SurfaceView` never creates a surface by itself; the picture moves only once
     * it has one, so the tests report its creation the way the platform would.
     */
    private fun PhoneCameraActivity.surfaceCreated(settle: Boolean = true) {
        val holder = shadowOf(tile.surfaceView as SurfaceView).fakeSurfaceHolder
        holder.callbacks.toList().forEach { it.surfaceCreated(holder) }
        assertThat(tile.surfaceSettled).isFalse() // just created: a pinch would not move it yet
        if (!settle) return
        ShadowLooper.idleMainLooper(BurnInShift.SURFACE_QUIET_MILLIS, TimeUnit.MILLISECONDS)
        assertThat(tile.surfaceSettled).isTrue()
    }

    private fun PhoneCameraActivity.surfaceDestroyed() {
        val holder = shadowOf(tile.surfaceView as SurfaceView).fakeSurfaceHolder
        holder.callbacks.toList().forEach { it.surfaceDestroyed(holder) }
    }

    private val PhoneCameraActivity.tile get() = findViewById<CameraTileView>(R.id.video)
    private val PhoneCameraActivity.cameraIndex get() = viewModels<PhoneCameraViewModel>().value.index.value

    /** The tile's top-left corner in window coordinates, where the Activity reads touches. */
    private fun PhoneCameraActivity.tileOrigin(): Pair<Float, Float> {
        val location = IntArray(2)
        tile.getLocationInWindow(location)
        return location[0].toFloat() to location[1].toFloat()
    }

    @Test
    fun `a pinch out zooms the picture, not the overlays, and reopens nothing`() {
        launch { scenario ->
            scenario.onActivity { a ->
                val surface = a.tile.surfaceView
                assertThat(surface.scaleX).isEqualTo(1f)
                val opened = account.opened.size
                val (ox, oy) = a.tileOrigin()
                val cy = oy + a.tile.height / 2f
                val cx = ox + a.tile.width / 2f
                a.pinch(cx, cy, fromSpan = 360f, toSpan = 700f)
                val zoom = a.pictureZoom
                assertThat(zoom.isZoomed).isTrue()
                assertThat(zoom.scale).isGreaterThan(1.5f)
                assertThat(surface.scaleX).isEqualTo(zoom.scale)
                assertThat(surface.scaleY).isEqualTo(zoom.scale)
                assertThat(surface.translationX).isEqualTo(zoom.translationX)
                assertThat(surface.translationY).isEqualTo(zoom.translationY)
                // Centred on the fingers: the picture point under them is the tile's centre still.
                assertThat(zoom.scale * (a.tile.width / 2f) + zoom.translationX).isWithin(2f).of(a.tile.width / 2f)
                // The dot, the name label and the scrim keep their size and place.
                for (id in listOf(R.id.live_dot, R.id.name, R.id.error_overlay, R.id.spinner, R.id.focus_frame)) {
                    val overlay = a.findViewById<View>(id)
                    assertThat(overlay.scaleX).isEqualTo(1f)
                    assertThat(overlay.translationX).isEqualTo(0f)
                }
                assertThat(a.tile.scaleX).isEqualTo(1f)
                assertThat(account.opened).hasSize(opened)
                // A pinch in to 1x and below stays at the whole picture.
                a.pinch(cx, cy, fromSpan = 700f, toSpan = 100f)
                assertThat(zoom.scale).isEqualTo(1f)
                assertThat(surface.scaleX).isEqualTo(1f)
                assertThat(surface.translationX).isEqualTo(0f)
            }
        }
    }

    @Test
    fun `zoomed, a swipe pans instead of switching camera, and at 1x it switches`() {
        launch { scenario ->
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                val w = a.tile.width.toFloat()
                val cy = oy + a.tile.height / 2f
                a.pinch(ox + w / 2f, cy, fromSpan = 360f, toSpan = 700f)
                val zoom = a.pictureZoom
                val before = zoom.translationX
                a.swipe(fromX = ox + w * 0.8f, toX = ox + w * 0.2f, y = cy)
                assertThat(a.cameraIndex).isEqualTo(0)
                assertThat(zoom.translationX).isLessThan(before)
                assertThat(a.tile.surfaceView.translationX).isEqualTo(zoom.translationX)
                // Double tap: back to 1x, and the same swipe switches camera.
                a.doubleTap(ox + w / 2f, cy)
                assertThat(zoom.isZoomed).isFalse()
                a.swipe(fromX = ox + w * 0.8f, toX = ox + w * 0.2f, y = cy)
                assertThat(a.cameraIndex).isEqualTo(1)
            }
        }
    }

    @Test
    fun `a fast two-finger slide is not a camera switch`() {
        launch { scenario ->
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                val cy = oy + a.tile.height / 2f
                // Two fingers hardly spread (inside the pinch slop), slide left fast together and lift.
                a.pinch(ox + a.tile.width / 2f, cy, fromSpan = 360f, toSpan = 380f, slideX = -400f)
                assertThat(a.pictureZoom.isZoomed).isFalse()
                assertThat(a.cameraIndex).isEqualTo(0)
            }
        }
    }

    @Test
    fun `a double tap zooms in on the tapped point and a new camera starts at 1x`() {
        launch { scenario ->
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                val x = a.tile.width * 0.25f
                val y = a.tile.height * 0.25f
                a.doubleTap(ox + x, oy + y)
                val zoom = a.pictureZoom
                assertThat(zoom.scale).isEqualTo(PictureZoom.DOUBLE_TAP_SCALE)
                assertThat(zoom.scale * x + zoom.translationX).isWithin(2f).of(x)
                assertThat(zoom.scale * y + zoom.translationY).isWithin(2f).of(y)
                // The camera changes some other way than a swipe: the zoom belongs to the old one.
                a.viewModels<PhoneCameraViewModel>().value.step(+1)
                ShadowLooper.idleMainLooper()
                assertThat(a.cameraIndex).isEqualTo(1)
                assertThat(zoom.isZoomed).isFalse()
                assertThat(a.tile.surfaceView.scaleX).isEqualTo(1f)
            }
        }
    }

    @Test
    fun `turning the phone keeps the zoom on the same detail`() {
        launch(index = 1) { scenario ->
            var centre = 0f to 0f
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                a.doubleTap(ox + a.tile.width * 0.3f, oy + a.tile.height * 0.6f)
                val snapshot = a.pictureZoom.snapshot()
                centre = snapshot.centreX to snapshot.centreY
            }
            RuntimeEnvironment.setQualifiers("w640dp-h360dp-land-xhdpi")
            scenario.recreate()
            ShadowLooper.idleMainLooper()
            scenario.onActivity { a ->
                // Restored before the new surface exists, as the burn-in shift sets its offset.
                assertThat(a.tile.surfaceView.scaleX).isEqualTo(PictureZoom.DOUBLE_TAP_SCALE)
                assertThat(a.isUpright).isFalse()
                val zoom = a.pictureZoom
                assertThat(zoom.scale).isEqualTo(PictureZoom.DOUBLE_TAP_SCALE)
                assertThat(zoom.width).isEqualTo(a.tile.width.toFloat())
                assertThat(zoom.snapshot().centreX).isWithin(0.01f).of(centre.first)
                assertThat(zoom.snapshot().centreY).isWithin(0.01f).of(centre.second)
                assertThat(a.tile.surfaceView.scaleX).isEqualTo(zoom.scale)
                assertThat(a.tile.surfaceView.translationX).isEqualTo(zoom.translationX)
                assertThat(a.cameraIndex).isEqualTo(1)
            }
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun `sideways a tap still toggles the controls while zoomed and a double tap does not`() {
        launch { scenario ->
            scenario.onActivity { a ->
                ShadowLooper.idleMainLooper(IDLE_MILLIS + 100, TimeUnit.MILLISECONDS)
                assertThat(a.controlsShown).isFalse()
                val (ox, oy) = a.tileOrigin()
                val x = ox + a.tile.width / 2f
                val y = oy + a.tile.height * 0.3f
                a.doubleTap(x, y)
                assertThat(a.pictureZoom.isZoomed).isTrue()
                assertThat(a.controlsShown).isFalse() // a double tap is not a tap
                a.tap(x, y)
                assertThat(a.controlsShown).isTrue()
                assertThat(a.pictureZoom.isZoomed).isTrue()
                a.tap(x, y)
                assertThat(a.controlsShown).isFalse()
            }
        }
    }

    @Test
    fun `a double tap on the retry icon retries and does not zoom`() {
        val failing = Camera(FakeCloudServices.SERIAL, 1, "Camera 1", hasSignal = true, isOnline = true)
        account.nextStreamErrorFor[failing.key] = StreamException.ChannelOffline(failing)
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 0)).use { scenario ->
            var failed = false
            awaitUi {
                scenario.onActivity { a -> failed = a.tile.showsRetry }
                failed
            }
            scenario.onActivity { a ->
                a.surfaceCreated()
                val retry = a.findViewById<View>(R.id.retry)
                val location = IntArray(2)
                retry.getLocationInWindow(location)
                a.doubleTap(location[0] + retry.width / 2f, location[1] + retry.height / 2f)
                assertThat(a.pictureZoom.isZoomed).isFalse()
                assertThat(a.findViewById<TextView>(R.id.camera_name).text.toString()).isEqualTo("Camera 1")
            }
            awaitUi { account.opened.size >= 2 }
        }
    }

    @Test
    fun `nothing moves before the surface exists`() {
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 0)).use { scenario ->
            awaitUi { account.opened.isNotEmpty() }
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                a.doubleTap(ox + a.tile.width / 2f, oy + a.tile.height / 2f)
                assertThat(a.pictureZoom.isZoomed).isFalse()
                assertThat(a.tile.surfaceView.scaleX).isEqualTo(1f)
            }
        }
    }

    @Test
    fun `a pinch waits until the surfaces are quiet and stops once the surface goes`() {
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 0)).use { scenario ->
            awaitUi { account.opened.isNotEmpty() }
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                val cx = ox + a.tile.width / 2f
                val cy = oy + a.tile.height / 2f
                a.surfaceCreated(settle = false)
                a.pinch(cx, cy, fromSpan = 360f, toSpan = 700f)
                assertThat(a.pictureZoom.isZoomed).isFalse() // inside the quiet window
                assertThat(a.tile.surfaceView.scaleX).isEqualTo(1f)
                ShadowLooper.idleMainLooper(BurnInShift.SURFACE_QUIET_MILLIS, TimeUnit.MILLISECONDS)
                a.pinch(cx, cy, fromSpan = 360f, toSpan = 700f)
                assertThat(a.pictureZoom.isZoomed).isTrue()
                val zoomed = a.pictureZoom.scale
                a.surfaceDestroyed()
                a.doubleTap(cx, cy)
                a.pinch(cx, cy, fromSpan = 360f, toSpan = 700f)
                assertThat(a.pictureZoom.scale).isEqualTo(zoomed)
                assertThat(a.tile.surfaceView.scaleX).isEqualTo(zoomed)
            }
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun `sideways a second finger landing on the time bar while pinching does not scrub`() {
        launch { scenario ->
            awaitUi { account.searched.isNotEmpty() }
            scenario.onActivity { a ->
                assertThat(a.controlsShown).isTrue()
                val (ox, oy) = a.tileOrigin()
                val bar = a.findViewById<View>(R.id.time_bar)
                val location = IntArray(2)
                bar.getLocationInWindow(location)
                val barY = location[1] + bar.height / 2f
                // First finger high on the picture, the second lands on the bar and slides along it.
                a.twoFingers(
                    first = ox + a.tile.width / 2f to oy + a.tile.height * 0.2f,
                    secondFrom = location[0] + bar.width * 0.3f to barY,
                    secondTo = location[0] + bar.width * 0.7f to barY,
                )
            }
            ShadowLooper.idleMainLooper(2_000, TimeUnit.MILLISECONDS)
            scenario.onActivity { a ->
                assertThat(
                    a
                        .viewModels<PhoneCameraViewModel>()
                        .value.mode.value,
                ).isEqualTo(PhoneCameraMode.LIVE)
                assertThat(account.playbackOpened).isEmpty()
                assertThat(a.cameraIndex).isEqualTo(0)
            }
        }
    }

    @Test
    fun `after the process is gone a zoom saved for another camera is dropped`() {
        // The new process's ViewModel starts on the intent's camera 0; the saved zoom was on camera 2.
        val saved =
            android.os.Bundle().apply {
                putString("zoomCamera", "${FakeCloudServices.SERIAL}/3")
                putFloat("zoomScale", 3f)
                putFloat("zoomCentreX", 0.2f)
                putFloat("zoomCentreY", 0.8f)
            }
        val controller =
            org.robolectric.Robolectric
                .buildActivity(PhoneCameraActivity::class.java, PhoneCameraActivity.intent(app, 0))
                .setup(saved)
        val a = controller.get()
        ShadowLooper.idleMainLooper()
        assertThat(a.pictureZoom.isZoomed).isFalse()
        assertThat(a.tile.surfaceView.scaleX).isEqualTo(1f)
        controller.pause().stop().destroy()

        // A turn in the middle of a pinch saved a scale just above 1x: it comes back as the whole picture.
        val midPinch =
            android.os.Bundle().apply {
                putString("zoomCamera", "${FakeCloudServices.SERIAL}/1")
                putFloat("zoomScale", 1.03f)
            }
        val turned =
            org.robolectric.Robolectric
                .buildActivity(PhoneCameraActivity::class.java, PhoneCameraActivity.intent(app, 0))
                .setup(midPinch)
        ShadowLooper.idleMainLooper()
        assertThat(turned.get().pictureZoom.scale).isEqualTo(1f)
        turned.pause().stop().destroy()

        // The same camera, and a state that lost its scale: the zoom comes back at 1x, never broken.
        val partial = android.os.Bundle().apply { putString("zoomCamera", "${FakeCloudServices.SERIAL}/1") }
        val again =
            org.robolectric.Robolectric
                .buildActivity(PhoneCameraActivity::class.java, PhoneCameraActivity.intent(app, 0))
                .setup(partial)
        ShadowLooper.idleMainLooper()
        assertThat(again.get().pictureZoom.scale).isEqualTo(1f)
        again.pause().stop().destroy()
    }

    @Test
    fun `a pinch the system cancels just above 1x goes back to the whole picture`() {
        launch { scenario ->
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                val cx = ox + a.tile.width / 2f
                val cy = oy + a.tile.height / 2f
                // Spread past the slop to begin (at 445 px here), then back to about 1.03x, and the
                // system takes over.
                a.pinch(cx, cy, fromSpan = 360f, toSpan = 700f, end = false)
                a.pinch(cx, cy, fromSpan = 700f, toSpan = 458f, end = false, begin = false)
                assertThat(a.pictureZoom.scale).isGreaterThan(1f)
                assertThat(a.pictureZoom.scale).isLessThan(PictureZoom.SNAP_TO_FIT_BELOW)
                val t = SystemClock.uptimeMillis()
                a.send(MotionEvent.obtain(t, t, MotionEvent.ACTION_CANCEL, cx, cy, 0))
                assertThat(a.pictureZoom.scale).isEqualTo(1f)
                assertThat(a.tile.surfaceView.scaleX).isEqualTo(1f)
                // At 1x again, so the next swipe switches camera.
                a.swipe(fromX = ox + a.tile.width * 0.8f, toX = ox + a.tile.width * 0.2f, y = cy)
                assertThat(a.cameraIndex).isEqualTo(1)
            }
        }
    }

    @Test
    fun `a pinch let go while the surfaces are busy settles once they are quiet`() {
        launch { scenario ->
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                val cx = ox + a.tile.width / 2f
                val cy = oy + a.tile.height / 2f
                a.pinch(cx, cy, fromSpan = 360f, toSpan = 700f, end = false)
                a.pinch(cx, cy, fromSpan = 700f, toSpan = 458f, end = false, begin = false)
                val nearlyFit = a.pictureZoom.scale
                assertThat(nearlyFit).isGreaterThan(1f)
                assertThat(nearlyFit).isLessThan(PictureZoom.SNAP_TO_FIT_BELOW)
                BurnInShift.surfaceEvent() // another screen's surface comes or goes: the guard says no
                val t = SystemClock.uptimeMillis()
                a.send(MotionEvent.obtain(t, t, MotionEvent.ACTION_UP, cx, cy, 0))
                assertThat(a.pictureZoom.scale).isEqualTo(nearlyFit) // nothing moved meanwhile
                ShadowLooper.idleMainLooper(BurnInShift.SURFACE_QUIET_MILLIS, TimeUnit.MILLISECONDS)
                // The next touch settles it first, so the swipe switches camera.
                a.swipe(fromX = ox + a.tile.width * 0.8f, toX = ox + a.tile.width * 0.2f, y = cy)
                assertThat(a.pictureZoom.scale).isEqualTo(1f)
                assertThat(a.tile.surfaceView.scaleX).isEqualTo(1f)
                assertThat(a.cameraIndex).isEqualTo(1)
            }
        }
    }

    @Test
    fun `a tap followed at once by a pinch is a pinch and a tap followed by a drag is nothing`() {
        launch { scenario ->
            scenario.onActivity { a ->
                val (ox, oy) = a.tileOrigin()
                val cx = ox + a.tile.width / 2f
                val cy = oy + a.tile.height / 2f
                val t0 = SystemClock.uptimeMillis()
                a.send(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, cx, cy, 0))
                a.send(MotionEvent.obtain(t0, t0 + 50, MotionEvent.ACTION_UP, cx, cy, 0))
                ShadowLooper.idleMainLooper(DOUBLE_TAP_GAP_MILLIS, TimeUnit.MILLISECONDS)
                // The pinch's first finger lands inside the double-tap window: no jump to 2.5x.
                a.pinch(cx, cy, fromSpan = 360f, toSpan = 460f)
                assertThat(a.pictureZoom.scale).isLessThan(PictureZoom.DOUBLE_TAP_SCALE)
                assertThat(a.pictureZoom.scale).isGreaterThan(1f)
                a.doubleTap(cx, cy) // back to 1x
                assertThat(a.pictureZoom.isZoomed).isFalse()

                // A tap, then a quick drag: not a double tap, so no zoom.
                ShadowLooper.idleMainLooper(TAP_CONFIRM_MILLIS, TimeUnit.MILLISECONDS)
                val t1 = SystemClock.uptimeMillis()
                a.send(MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, cx, cy, 0))
                a.send(MotionEvent.obtain(t1, t1 + 50, MotionEvent.ACTION_UP, cx, cy, 0))
                ShadowLooper.idleMainLooper(DOUBLE_TAP_GAP_MILLIS, TimeUnit.MILLISECONDS)
                val t2 = t1 + 50 + DOUBLE_TAP_GAP_MILLIS
                a.send(MotionEvent.obtain(t2, t2, MotionEvent.ACTION_DOWN, cx, cy, 0))
                a.send(MotionEvent.obtain(t2, t2 + 100, MotionEvent.ACTION_MOVE, cx, cy + 200f, 0))
                a.send(MotionEvent.obtain(t2, t2 + 150, MotionEvent.ACTION_UP, cx, cy + 200f, 0))
                ShadowLooper.idleMainLooper(TAP_CONFIRM_MILLIS, TimeUnit.MILLISECONDS)
                assertThat(a.pictureZoom.isZoomed).isFalse()
            }
        }
    }

    /** One finger held at [first] while a second lands at [secondFrom], slides to [secondTo] and both lift. */
    private fun PhoneCameraActivity.twoFingers(
        first: Pair<Float, Float>,
        secondFrom: Pair<Float, Float>,
        secondTo: Pair<Float, Float>,
    ) {
        val t0 = SystemClock.uptimeMillis()
        var t = t0

        fun event(
            action: Int,
            second: Pair<Float, Float>?,
        ): MotionEvent {
            val points = listOfNotNull(first, second)
            val properties = Array(points.size) { i -> MotionEvent.PointerProperties().apply { id = i } }
            val coords =
                Array(points.size) { i ->
                    MotionEvent.PointerCoords().apply {
                        x = points[i].first
                        y = points[i].second
                        pressure = 1f
                        size = 1f
                    }
                }
            return MotionEvent.obtain(t0, t, action, points.size, properties, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        }

        fun send(event: MotionEvent) {
            dispatchTouchEvent(event)
            event.recycle()
        }
        val secondIndex = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(event(MotionEvent.ACTION_DOWN, null))
        t += 20
        send(event(MotionEvent.ACTION_POINTER_DOWN or secondIndex, secondFrom))
        val steps = 6
        for (i in 1..steps) {
            t += 20
            val x = secondFrom.first + (secondTo.first - secondFrom.first) * i / steps
            send(event(MotionEvent.ACTION_MOVE, x to secondFrom.second))
        }
        t += 20
        send(event(MotionEvent.ACTION_POINTER_UP or secondIndex, secondTo))
        t += 20
        send(event(MotionEvent.ACTION_UP, null))
        ShadowLooper.idleMainLooper()
    }

    /** Two fingers either side of ([cx], [cy]) whose distance goes from [fromSpan] to [toSpan], drifting [slideX]. */
    private fun PhoneCameraActivity.pinch(
        cx: Float,
        cy: Float,
        fromSpan: Float,
        toSpan: Float,
        slideX: Float = 0f,
        begin: Boolean = true,
        end: Boolean = true,
    ) {
        val t0 = SystemClock.uptimeMillis()
        var t = t0
        val steps = 8

        fun event(
            action: Int,
            span: Float,
            shift: Float,
            pointers: Int,
        ): MotionEvent {
            val properties =
                Array(pointers) { i -> MotionEvent.PointerProperties().apply { id = i } }
            val coords =
                Array(pointers) { i ->
                    MotionEvent.PointerCoords().apply {
                        x = cx + shift + if (i == 0) -span / 2 else span / 2
                        y = cy
                        pressure = 1f
                        size = 1f
                    }
                }
            return MotionEvent.obtain(t0, t, action, pointers, properties, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        }

        fun send(event: MotionEvent) {
            dispatchTouchEvent(event)
            event.recycle()
        }
        val secondIndex = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        if (begin) {
            send(event(MotionEvent.ACTION_DOWN, fromSpan, 0f, 1))
            t += 5
            send(event(MotionEvent.ACTION_POINTER_DOWN or secondIndex, fromSpan, 0f, 2))
        }
        for (i in 1..steps) {
            t += 10
            send(event(MotionEvent.ACTION_MOVE, fromSpan + (toSpan - fromSpan) * i / steps, slideX * i / steps, 2))
        }
        if (end) {
            t += 5
            send(event(MotionEvent.ACTION_POINTER_UP or secondIndex, toSpan, slideX, 2))
            t += 5
            send(event(MotionEvent.ACTION_UP, toSpan, slideX, 1))
        }
        ShadowLooper.idleMainLooper()
    }

    /** A fast horizontal drag through the window at height [y], as a finger would make it. */
    private fun PhoneCameraActivity.swipe(
        fromX: Float,
        toX: Float,
        y: Float,
    ) {
        val t0 = SystemClock.uptimeMillis()
        val steps = 5
        send(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, fromX, y, 0))
        for (i in 1..steps) {
            val x = fromX + (toX - fromX) * i / steps
            send(MotionEvent.obtain(t0, t0 + i * 10L, MotionEvent.ACTION_MOVE, x, y, 0))
        }
        send(MotionEvent.obtain(t0, t0 + steps * 10L + 5, MotionEvent.ACTION_UP, toX, y, 0))
        ShadowLooper.idleMainLooper(TAP_CONFIRM_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** A tap, then the wait for `GestureDetector` to confirm it as a single tap. */
    private fun PhoneCameraActivity.tap(
        x: Float,
        y: Float,
    ) {
        val t0 = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, x, y, 0))
        send(MotionEvent.obtain(t0, t0 + 50, MotionEvent.ACTION_UP, x, y, 0))
        ShadowLooper.idleMainLooper(TAP_CONFIRM_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** Dispatches [event] to the screen and recycles it. */
    private fun PhoneCameraActivity.send(event: MotionEvent) {
        dispatchTouchEvent(event)
        event.recycle()
    }

    /** Two taps 100 ms apart, inside `GestureDetector`'s double-tap window. */
    private fun PhoneCameraActivity.doubleTap(
        x: Float,
        y: Float,
    ) {
        val t0 = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, x, y, 0))
        send(MotionEvent.obtain(t0, t0 + 50, MotionEvent.ACTION_UP, x, y, 0))
        ShadowLooper.idleMainLooper(DOUBLE_TAP_GAP_MILLIS, TimeUnit.MILLISECONDS)
        val t1 = t0 + 50 + DOUBLE_TAP_GAP_MILLIS
        send(MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, x, y, 0))
        send(MotionEvent.obtain(t1, t1 + 50, MotionEvent.ACTION_UP, x, y, 0))
        ShadowLooper.idleMainLooper(TAP_CONFIRM_MILLIS, TimeUnit.MILLISECONDS)
    }

    private companion object {
        const val IDLE_MILLIS = 5_000L
        const val TAP_CONFIRM_MILLIS = 350L
        const val DOUBLE_TAP_GAP_MILLIS = 100L
    }
}
