package com.itsluminous.hikviewer.ui.phone

import android.content.pm.PackageManager
import android.view.View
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
import com.itsluminous.hikviewer.player.TileState
import com.itsluminous.hikviewer.ui.grid.CameraTileView
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * The camera name on the phone camera screen. Upright the name has its own line under the
 * picture, so a loading or failed picture carries no label; sideways the picture is the whole
 * screen and a loading tile names itself as it does in the grid.
 */
@RunWith(AndroidJUnit4::class)
class PhoneCameraNameTest {
    private val app = ApplicationProvider.getApplicationContext<HikViewerApp>()

    @Before
    fun setUp() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        app.graph = TestGraph.create(app, FakeCloudServices(cameraCount = 4, signalCount = 3))
        kotlinx.coroutines.runBlocking {
            app.graph.account.login("a", "secret", Region.INDIA)
            app.graph.account.loadInventory()
        }
        app.graph.settingsStore.verificationCode = FakeCloudServices.GOOD_CODE
    }

    private fun withTile(block: (PhoneCameraActivity, CameraTileView, TextView) -> Unit) {
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 1)).use { scenario ->
            ShadowLooper.idleMainLooper()
            scenario.onActivity { a ->
                val tile = a.findViewById<CameraTileView>(R.id.video)
                block(a, tile, tile.findViewById(R.id.name))
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-xhdpi")
    fun `upright the picture never repeats the name line, loading or failed`() {
        withTile { a, tile, label ->
            assertThat(tile.nameWhileNoPicture).isFalse()
            tile.bind(TileState.Connecting)
            assertThat(label.visibility).isEqualTo(View.GONE)
            tile.bind(TileState.Error("No video"))
            assertThat(label.visibility).isEqualTo(View.GONE)
            assertThat(a.findViewById<TextView>(R.id.camera_name).text.toString()).isEqualTo("Camera 2")
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun `sideways a loading picture names its camera with names off`() {
        withTile { _, tile, label ->
            assertThat(tile.showName).isFalse()
            assertThat(tile.nameWhileNoPicture).isTrue()
            tile.bind(TileState.Connecting)
            assertThat(label.visibility).isEqualTo(View.VISIBLE)
            assertThat(label.text.toString()).isEqualTo("Camera 2")
            tile.bind(TileState.Live)
            assertThat(label.visibility).isEqualTo(View.GONE)
        }
    }
}
