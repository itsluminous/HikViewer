package com.itsluminous.hikviewer.ui.common

import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.hikviewer.HikViewerApp
import com.itsluminous.hikviewer.R
import com.itsluminous.hikviewer.core.auth.Region
import com.itsluminous.hikviewer.fakes.FakeCloudServices
import com.itsluminous.hikviewer.fakes.TestGraph
import com.itsluminous.hikviewer.ui.grid.CameraGridLayout
import com.itsluminous.hikviewer.ui.grid.GridActivity
import com.itsluminous.hikviewer.ui.phone.PhoneCameraActivity
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * The burn-in shift reaches every screen through the Application's lifecycle callback and moves
 * the window's content view only: the tiles, their surfaces and the layout are left as they were,
 * and a tap still lands on the tile under the finger. The clock is Robolectric's, which the main
 * looper advances, so the handler and the walk stay in step.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp-port-xhdpi")
class BurnInShiftTest {
    private val app = ApplicationProvider.getApplicationContext<HikViewerApp>()
    private val interval = PixelShift.STEP_INTERVAL_MILLIS

    @Before
    fun setUp() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        app.graph = TestGraph.create(app, FakeCloudServices(cameraCount = 4, signalCount = 4))
        kotlinx.coroutines.runBlocking {
            app.graph.account.login("a", "secret", Region.INDIA)
            app.graph.account.loadInventory()
        }
        app.graph.settingsStore.verificationCode = FakeCloudServices.GOOD_CODE
        BurnInShift.clock = SystemClock::elapsedRealtime
        // Robolectric starts each test's clock again; an event time from an earlier test would sit in the future.
        BurnInShift.lastSurfaceEvent = Long.MIN_VALUE
    }

    @After
    fun tearDown() {
        BurnInShift.clock = SystemClock::elapsedRealtime
    }

    private fun content(scenario: ActivityScenario<*>): View {
        var view: View? = null
        scenario.onActivity { view = it.findViewById(android.R.id.content) }
        return view!!
    }

    /** The translation, in px on this xhdpi screen (2 px per dp), the walk wants at the current time. */
    private fun expected(): Pair<Float, Float> {
        val o = PixelShift.offsetAt(PixelShift.stepAt(SystemClock.elapsedRealtime()))
        return o.xDp * 2f to o.yDp * 2f
    }

    private fun View.translation(): Pair<Float, Float> = translationX to translationY

    private fun View.bounds(): List<Int> = listOf(left, top, right, bottom)

    private fun View.inWindow(): Pair<Int, Int> = IntArray(2).also(::getLocationInWindow).let { it[0] to it[1] }

    /** Advances the clock to [beforeBoundaryMillis] short of the next step. */
    private fun idleTo(beforeBoundaryMillis: Long) {
        val wait = PixelShift.millisUntilNextStep(SystemClock.elapsedRealtime()) - beforeBoundaryMillis
        if (wait > 0) ShadowLooper.idleMainLooper(wait, TimeUnit.MILLISECONDS)
    }

    @Test
    fun `with the setting off the content never moves`() {
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            val content = content(scenario)
            repeat(5) {
                assertThat(content.translation()).isEqualTo(0f to 0f)
                ShadowLooper.idleMainLooper(interval, TimeUnit.MILLISECONDS)
            }
        }
    }

    @Test
    fun `with the setting on the grid moves one step at each interval, without a layout or new tiles`() {
        app.graph.settingsStore.pixelShift = true
        // Start well before a boundary, so the first step is due after the settle time.
        idleTo(beforeBoundaryMillis = interval - 1_000)
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            val content = content(scenario)
            assertThat(content.translation()).isEqualTo(expected())
            var tiles: List<View> = emptyList()
            scenario.onActivity { a ->
                val grid = a.findViewById<CameraGridLayout>(R.id.grid)
                tiles = (0 until grid.childCount).map(grid::getChildAt)
            }
            val laidOut = tiles.map { it.bounds() }
            // Where each tile would be drawn with no offset: its window position minus the start's.
            val (sx, sy) = content.translation()
            val unshifted = tiles.map { it.inWindow() }.map { (x, y) -> x - sx.toInt() to y - sy.toInt() }
            val seen = mutableSetOf(content.translation())
            repeat(4) {
                idleTo(beforeBoundaryMillis = 0)
                // A step can find a layout pending (the status line is set twice a second) or a
                // surface just made, and then tries again a second later: give it a few seconds.
                ShadowLooper.idleMainLooper(5, TimeUnit.SECONDS)
                assertThat(content.translation()).isEqualTo(expected())
                seen += content.translation()
                // The tiles keep their layout; only where the window draws them moves, by the offset.
                assertThat(tiles.map { it.bounds() }).isEqualTo(laidOut)
                val (dx, dy) = content.translation()
                assertThat(tiles.map { it.inWindow() }).isEqualTo(
                    unshifted.map { (x, y) ->
                        x + dx.toInt() to
                            y + dy.toInt()
                    },
                )
            }
            assertThat(seen.size).isAtLeast(4)
            scenario.onActivity { a ->
                val grid = a.findViewById<CameraGridLayout>(R.id.grid)
                assertThat((0 until grid.childCount).map(grid::getChildAt)).containsExactlyElementsIn(tiles).inOrder()
            }
        }
    }

    @Test
    fun `the first move after a start waits for the settle time even when a step is due sooner`() {
        app.graph.settingsStore.pixelShift = true
        idleTo(beforeBoundaryMillis = 5_000)
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            val content = content(scenario)
            val atStart = content.translation()
            assertThat(atStart).isEqualTo(expected())
            // The boundary passes, the content stays put until the settle time is over.
            ShadowLooper.idleMainLooper(BurnInShift.START_SETTLE_MILLIS - 1_000, TimeUnit.MILLISECONDS)
            assertThat(content.translation()).isEqualTo(atStart)
            ShadowLooper.idleMainLooper(2_000, TimeUnit.MILLISECONDS)
            assertThat(content.translation()).isEqualTo(expected())
            assertThat(content.translation()).isNotEqualTo(atStart)
        }
    }

    @Test
    fun `a stopped screen schedules nothing and a start brings it to the current step`() {
        app.graph.settingsStore.pixelShift = true
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            val content = content(scenario)
            scenario.moveToState(Lifecycle.State.CREATED)
            val whenStopped = content.translation()
            ShadowLooper.idleMainLooper(3 * interval, TimeUnit.MILLISECONDS)
            assertThat(content.translation()).isEqualTo(whenStopped)
            assertThat(content.translation()).isNotEqualTo(expected())
            scenario.moveToState(Lifecycle.State.RESUMED)
            ShadowLooper.idleMainLooper()
            assertThat(content.translation()).isEqualTo(expected())
            // Turned off in Settings meanwhile: the next start puts the content back.
            app.graph.settingsStore.pixelShift = false
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            ShadowLooper.idleMainLooper()
            assertThat(content.translation()).isEqualTo(0f to 0f)
        }
    }

    @Test
    fun `a tap on a shifted tile opens that camera`() {
        app.graph.settingsStore.pixelShift = true
        // Step 12 is the far corner of the walk: 2 dp right and 2 dp down, 4 px each here.
        BurnInShift.clock = { 12 * interval }
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            assertThat(content(scenario).translation()).isEqualTo(4f to 4f)
            scenario.onActivity { a ->
                // The left tile of the first row. Drawn 4 px right of its layout, so its last 4 px
                // columns cover what the layout gives to the 2 px gap and the right-hand tile.
                val tile = a.findViewById<CameraGridLayout>(R.id.grid).getChildAt(0)
                val drawn = IntArray(2).also(tile::getLocationInWindow)
                val x = drawn[0] + tile.width - 2f
                val y = drawn[1] + tile.height / 2f
                assertThat(x).isGreaterThan(tile.right.toFloat() + 1f)
                val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0)
                val up = MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, x, y, 0)
                a.window.decorView.dispatchTouchEvent(down)
                a.window.decorView.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
                ShadowLooper.idleMainLooper()
                val next = shadowOf(a).nextStartedActivity
                assertThat(next.component!!.className).isEqualTo(PhoneCameraActivity::class.java.name)
                assertThat(next.getIntExtra(com.itsluminous.hikviewer.ui.fullscreen.FullscreenActivity.EXTRA_INDEX, -1))
                    .isEqualTo(0)
            }
        }
    }

    @Test
    fun `the camera screen is shifted from its first start too`() {
        app.graph.settingsStore.pixelShift = true
        BurnInShift.clock = { 12 * interval }
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 0)).use { scenario ->
            ShadowLooper.idleMainLooper()
            assertThat(content(scenario).translation()).isEqualTo(4f to 4f)
        }
    }

    @Test
    fun `a step waits while a surface was just created or destroyed, then moves`() {
        app.graph.settingsStore.pixelShift = true
        idleTo(beforeBoundaryMillis = interval - 1_000)
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            val content = content(scenario)
            idleTo(beforeBoundaryMillis = 500)
            val before = content.translation()
            BurnInShift.surfaceEvent()
            // The step falls due 500 ms after the event and finds the surfaces busy.
            ShadowLooper.idleMainLooper(1_000, TimeUnit.MILLISECONDS)
            assertThat(content.translation()).isEqualTo(before)
            // Its retries run every second until 2 s have passed without an event.
            ShadowLooper.idleMainLooper(BurnInShift.SURFACE_QUIET_MILLIS, TimeUnit.MILLISECONDS)
            assertThat(content.translation()).isEqualTo(expected())
            assertThat(content.translation()).isNotEqualTo(before)
        }
    }

    @Test
    fun `a step that finds a layout pending tries again a second later`() {
        app.graph.settingsStore.pixelShift = true
        idleTo(beforeBoundaryMillis = interval - 1_000)
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            val content = content(scenario)
            val before = content.translation()
            // Hold a layout request across the boundary: the frame that would run it is paused.
            idleTo(beforeBoundaryMillis = 1)
            org.robolectric.shadows.ShadowChoreographer
                .setPaused(true)
            try {
                content.requestLayout()
                ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)
                assertThat(content.translation()).isEqualTo(before)
            } finally {
                org.robolectric.shadows.ShadowChoreographer
                    .setPaused(false)
            }
            ShadowLooper.idleMainLooper(BurnInShift.RETRY_MILLIS + 100, TimeUnit.MILLISECONDS)
            assertThat(content.translation()).isEqualTo(expected())
            assertThat(content.translation()).isNotEqualTo(before)
        }
    }
}
