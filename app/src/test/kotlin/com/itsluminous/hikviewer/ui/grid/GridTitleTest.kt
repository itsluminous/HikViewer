package com.itsluminous.hikviewer.ui.grid

import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * The app's name at the start of the grid's top bar. It never wraps: when the bar has no room for
 * "HikViewer" on one line beside the status and the icons, the bar shows the app's logo instead,
 * still named "HikViewer" for a screen reader. Native graphics, so text is measured with real fonts.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GridTitleTest {
    private val app = ApplicationProvider.getApplicationContext<HikViewerApp>()

    @Before
    fun setUp() {
        app.graph = TestGraph.create(app, FakeCloudServices(cameraCount = 14, signalCount = 14))
        kotlinx.coroutines.runBlocking { app.graph.account.login("a", "secret", Region.INDIA) }
        app.graph.settingsStore.verificationCode = FakeCloudServices.GOOD_CODE
    }

    private fun phone() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
    }

    private fun withTitle(block: (title: View, bar: View) -> Unit) {
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            scenario.onActivity { a -> block(a.findViewById(R.id.title), a.findViewById(R.id.top_bar)) }
        }
    }

    /** [root] and every view below it. */
    private fun subtree(root: View): List<View> = if (root is ViewGroup) {
        listOf(root) + (0 until root.childCount).flatMap { subtree(root.getChildAt(it)) }
    } else {
        listOf(root)
    }

    private fun shownText(title: View): List<TextView> =
        subtree(title).filterIsInstance<TextView>().filter { it.isShown }

    private fun shownLogo(title: View): List<ImageView> =
        subtree(title).filterIsInstance<ImageView>().filter { it.isShown && it.drawable != null }

    /** The title slot's own name for accessibility, whichever of its two faces is drawn. */
    private fun accessibleName(title: View): String = title.contentDescription?.toString().orEmpty()

    /** A 320 dp wide screen (a small phone, or a larger display size) with 14 cameras loading. */
    @Test
    @Config(qualifiers = "w320dp-h712dp-port-xhdpi")
    fun `a narrow phone upright shows the logo instead of a wrapped title`() {
        phone()
        withTitle { title, bar ->
            assertThat(bar.findViewById<TextView>(R.id.status).text.toString()).isEqualTo("14 cameras · 0 live")
            assertThat(shownText(title).map { it.lineCount }).doesNotContain(2)
            assertThat(shownText(title)).isEmpty()
            val logo = shownLogo(title).single()
            assertThat(logo.width).isGreaterThan(0)
            assertThat(logo.height).isGreaterThan(0)
            // The logo is all inside its slot and the bar, never cut by the status next to it.
            assertThat(logo.right).isAtMost(title.width)
            assertThat(title.right).isAtMost(bar.findViewById<View>(R.id.status).left)
            assertThat(accessibleName(title)).isEqualTo("HikViewer")
        }
    }

    @Test
    @Config(qualifiers = "w392dp-h872dp-port-xhdpi", fontScale = 1.3f)
    fun `large text on an ordinary phone shows the logo too`() {
        phone()
        withTitle { title, _ ->
            shownText(title).forEach { assertThat(it.lineCount).isAtMost(1) }
            assertThat(shownLogo(title)).hasSize(1)
            assertThat(accessibleName(title)).isEqualTo("HikViewer")
        }
    }

    /** The phone bar (icon-only buttons) with the longest status the grid writes. */
    @Test
    @Config(qualifiers = "w320dp-h712dp-port-xhdpi", fontScale = 1.3f)
    fun `a long status on a narrow phone wraps and leaves the logo and both buttons whole`() {
        phone()
        ActivityScenario.launch(GridActivity::class.java).use { scenario ->
            ShadowLooper.idleMainLooper()
            scenario.onActivity { a ->
                a.findViewById<TextView>(R.id.status).text = "14 cameras · 7 live · 7 at 1 fps"
            }
            ShadowLooper.idleMainLooper()
            scenario.onActivity { a ->
                val bar = a.findViewById<View>(R.id.top_bar)
                val title = a.findViewById<BarTitleView>(R.id.title)
                val status = a.findViewById<TextView>(R.id.status)
                assertThat(title.showsText).isFalse()
                assertThat(title.width).isAtLeast(title.leastWidth)
                assertThat(shownLogo(title)).hasSize(1)
                assertThat(a.findViewById<View>(R.id.settings_button).right).isAtMost(bar.width - bar.paddingRight)
                assertThat(status.lineCount).isAtMost(2)
                assertThat(status.bottom).isAtMost(bar.height)
            }
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port-xhdpi")
    fun `an ordinary phone upright keeps the title on one line and no logo`() {
        phone()
        withTitle { title, _ ->
            val text = shownText(title).single()
            assertThat(text.text.toString()).isEqualTo("HikViewer")
            assertThat(text.lineCount).isEqualTo(1)
            assertThat(shownLogo(title)).isEmpty()
            assertThat(accessibleName(title)).isEqualTo("HikViewer")
        }
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun `the TV bar keeps the title on one line`() {
        withTitle { title, _ ->
            // The TV bar is invisible until a key arrives, but laid out: read the views directly.
            val text = subtree(title).filterIsInstance<TextView>().single { it.visibility == View.VISIBLE }
            assertThat(text.text.toString()).isEqualTo("HikViewer")
            assertThat(text.lineCount).isEqualTo(1)
            assertThat(subtree(title).filterIsInstance<ImageView>().filter { it.visibility == View.VISIBLE }).isEmpty()
        }
    }
}
