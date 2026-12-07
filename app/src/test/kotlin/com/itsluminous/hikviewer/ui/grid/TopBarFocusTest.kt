package com.itsluminous.hikviewer.ui.grid

import android.content.pm.PackageManager
import android.view.KeyEvent
import android.view.View
import androidx.activity.viewModels
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.hikviewer.HikViewerApp
import com.itsluminous.hikviewer.R
import com.itsluminous.hikviewer.core.auth.Region
import com.itsluminous.hikviewer.fakes.FakeCloudServices
import com.itsluminous.hikviewer.fakes.TestGraph
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * D-pad paths into, along and out of the TV's top bar, in every layout a TV offers for 16
 * cameras. The bar is drawn over the grid's top row, so a search across the whole window from a
 * bar button also sees the tiles under it: in some 1 + N layouts RIGHT from Layout picked the
 * tile under the bar instead of Settings, and Settings could not be reached at all. Each path
 * here is the view `focusSearch` returns for the focused view. On a device the window moves
 * focus to that view when an arrow key is not handled.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TopBarFocusTest {
    private val app = ApplicationProvider.getApplicationContext<HikViewerApp>()

    @Before
    fun setUp() {
        app.graph = TestGraph.create(app, FakeCloudServices(cameraCount = 16, signalCount = 16))
        kotlinx.coroutines.runBlocking { app.graph.account.login("a", "secret", Region.INDIA) }
        app.graph.settingsStore.verificationCode = FakeCloudServices.GOOD_CODE
    }

    @Test
    fun `in every TV layout the bar's buttons are reached, walked and left with the D-pad`() {
        val problems = mutableListOf<String>()
        GridLayoutMode.available(CAMERAS).forEach { mode -> problems += pathsIn(mode) }
        assertThat(problems).isEmpty()
    }

    /** Every wrong step of the bar's D-pad paths in [mode], one line each. */
    private fun pathsIn(mode: GridLayoutMode): List<String> {
        app.graph.arrangementStore.lastLayout = mode
        val problems = mutableListOf<String>()
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            scenario.onActivity { a -> Paths(mode, a, problems).check() }
        }
        return problems
    }

    /** The checks of [pathsIn] on one screen. Each wrong step adds a line to [problems]. */
    private class Paths(
        private val mode: GridLayoutMode,
        private val activity: GridActivity,
        private val problems: MutableList<String>,
    ) {
        private val grid = activity.findViewById<CameraGridLayout>(R.id.grid)
        private val layout = activity.findViewById<View>(R.id.layout_button)
        private val settings = activity.findViewById<View>(R.id.settings_button)
        private val tiles = (0 until grid.shape.capacity).mapNotNull { grid.childAtPosition(it) }
        private val topRow = tiles.filter { grid.shape.cells[grid.positionOf(it)].row == 0 }

        fun check() {
            // Any key shows the bar. The tiles stay where they are.
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
            ShadowLooper.idleMainLooper()
            topRow.forEach { expect("UP from ${name(it)}", it.focusSearch(View.FOCUS_UP), layout) }
            // Come from the right-most top-row tile: under the bar's buttons in every layout.
            val from = topRow.maxBy { it.left }
            check(from.requestFocus())
            check(layout.requestFocus())
            expect("RIGHT from Layout", layout.focusSearch(View.FOCUS_RIGHT), settings)
            expect("RIGHT from Settings", settings.focusSearch(View.FOCUS_RIGHT), settings)
            expect("LEFT from Settings", settings.focusSearch(View.FOCUS_LEFT), layout)
            expect("LEFT from Layout", layout.focusSearch(View.FOCUS_LEFT), layout)
            expect("UP from Layout", layout.focusSearch(View.FOCUS_UP), layout)
            expect("UP from Settings", settings.focusSearch(View.FOCUS_UP), settings)
            expect("DOWN from Layout", layout.focusSearch(View.FOCUS_DOWN), from)
            expect("DOWN from Settings", settings.focusSearch(View.FOCUS_DOWN), from)
            // A remembered tile this layout hides (16 cameras, fewer places): DOWN takes the first.
            if (grid.shape.capacity < CAMERAS) {
                activity.viewModels<GridViewModel>().value.focusedIndex = CAMERAS - 1
                expect("DOWN to a hidden tile", layout.focusSearch(View.FOCUS_DOWN), grid.childAtPosition(0))
            }
            // Sideways and down, the tiles stay among themselves: only UP from the top row
            // enters the bar.
            for (tile in tiles) {
                for ((direction, key) in SIDEWAYS_AND_DOWN) {
                    val next = tile.focusSearch(direction)
                    val intoBar = next === layout || next === settings
                    if (intoBar) problems += "$mode: $key from ${name(tile)} went to ${name(next)}"
                }
            }
        }

        private fun expect(
            step: String,
            actual: View?,
            vararg allowed: View?,
        ) {
            if (actual !in allowed) problems += "$mode: $step went to ${name(actual)}"
        }

        private fun name(view: View?): String = when (view) {
            null -> "nothing"
            layout -> "Layout"
            settings -> "Settings"
            else -> grid.positionOf(view).let { if (it >= 0) "tile $it" else view.toString() }
        }
    }

    /**
     * A phone held sideways has the bar as a column on the grid's start side: UP and DOWN walk
     * it, the grid's side leaves it for the last focused tile, the other side stays, and the
     * tile next to the bar still reaches it.
     */
    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun `a phone's side bar is walked with UP and DOWN and left toward the grid`() {
        assertThat(sideBarPaths(towardGrid = View.FOCUS_RIGHT)).isEmpty()
    }

    @Test
    // Robolectric applies ldrtl only together with a right-to-left locale.
    @Config(qualifiers = "ar-ldrtl-w640dp-h360dp-land-xhdpi")
    fun `in a right-to-left language the side bar is on the right and LEFT leaves it`() {
        assertThat(sideBarPaths(towardGrid = View.FOCUS_LEFT)).isEmpty()
    }

    private fun sideBarPaths(towardGrid: Int): List<String> {
        val away = if (towardGrid == View.FOCUS_RIGHT) View.FOCUS_LEFT else View.FOCUS_RIGHT
        val problems = mutableListOf<String>()
        // A phone, not a TV: FormFactor treats a device without a touch screen as a television.
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            scenario.onActivity { a ->
                val grid = a.findViewById<CameraGridLayout>(R.id.grid)
                val layout = a.findViewById<View>(R.id.layout_button)
                val settings = a.findViewById<View>(R.id.settings_button)

                fun expect(
                    step: String,
                    actual: View?,
                    vararg allowed: View?,
                ) {
                    if (actual !in allowed) problems += "$step went to $actual"
                }
                check(layout.top < settings.top) { "not a column" }
                val tiles = (0 until grid.shape.capacity).mapNotNull { grid.childAtPosition(it) }
                // The top tile on the bar's side.
                val topRow = tiles.filter { it.top == 0 }
                val beside = if (away == View.FOCUS_LEFT) topRow.minBy { it.left } else topRow.maxBy { it.left }
                val from = tiles[tiles.size / 2]
                expect("toward the bar from the tile beside it", beside.focusSearch(away), layout, settings)
                check(from.requestFocus())
                expect("DOWN from Layout", layout.focusSearch(View.FOCUS_DOWN), settings)
                expect("DOWN from Settings", settings.focusSearch(View.FOCUS_DOWN), settings)
                expect("UP from Settings", settings.focusSearch(View.FOCUS_UP), layout)
                expect("UP from Layout", layout.focusSearch(View.FOCUS_UP), layout)
                expect("away from the grid", layout.focusSearch(away), layout)
                expect("toward the grid from Layout", layout.focusSearch(towardGrid), from)
                expect("toward the grid from Settings", settings.focusSearch(towardGrid), from)
            }
        }
        return problems
    }

    private companion object {
        const val CAMERAS = 16

        val SIDEWAYS_AND_DOWN =
            listOf(View.FOCUS_LEFT to "LEFT", View.FOCUS_RIGHT to "RIGHT", View.FOCUS_DOWN to "DOWN")
    }
}
