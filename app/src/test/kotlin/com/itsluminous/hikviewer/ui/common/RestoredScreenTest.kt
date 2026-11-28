package com.itsluminous.hikviewer.ui.common

import android.app.Activity
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.hikviewer.HikViewerApp
import com.itsluminous.hikviewer.core.auth.Region
import com.itsluminous.hikviewer.fakes.FakeCloudServices
import com.itsluminous.hikviewer.fakes.TestGraph
import com.itsluminous.hikviewer.ui.fullscreen.FullscreenActivity
import com.itsluminous.hikviewer.ui.login.LoginActivity
import com.itsluminous.hikviewer.ui.phone.PhoneCameraActivity
import com.itsluminous.hikviewer.ui.playback.PlaybackActivity
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/**
 * A single-camera screen that Android recreates after the process died has no camera list: it
 * goes back through the login screen (and from there to the grid) instead of closing the app.
 */
@RunWith(AndroidJUnit4::class)
class RestoredScreenTest {
    private val app = ApplicationProvider.getApplicationContext<HikViewerApp>()
    private val cameraKey = "${FakeCloudServices.SERIAL}/1"

    @Before
    fun setUp() {
        // Logged in, but the inventory was never loaded in this process: the state after a restore.
        app.graph = TestGraph.create(app, FakeCloudServices())
        kotlinx.coroutines.runBlocking { app.graph.account.login("a", "secret", Region.INDIA) }
    }

    @Test
    fun `a restored playback screen goes back to the grid instead of crashing`() {
        assertLeaves(PlaybackActivity::class.java, PlaybackActivity.intent(app, cameraKey))
    }

    @Test
    fun `a restored fullscreen screen goes back to the grid instead of staying blank`() {
        assertLeaves(FullscreenActivity::class.java, FullscreenActivity.intent(app, 0))
    }

    @Test
    fun `a restored phone camera screen goes back to the grid instead of staying blank`() {
        assertLeaves(PhoneCameraActivity::class.java, PhoneCameraActivity.intent(app, 0))
    }

    @Test
    fun `a screen opened from the grid stays`() {
        kotlinx.coroutines.runBlocking { app.graph.account.loadInventory() }
        val activity =
            Robolectric
                .buildActivity(PlaybackActivity::class.java, PlaybackActivity.intent(app, cameraKey))
                .create()
                .get()
        assertThat(activity.isFinishing).isFalse()
        activity.finish()
    }

    private fun <A : Activity> assertLeaves(
        type: Class<A>,
        intent: Intent,
    ) {
        // Only create(): Android takes an Activity that finishes in onCreate straight to onDestroy,
        // but Robolectric's controller would still run onStart and onResume on it.
        val controller = Robolectric.buildActivity(type, intent).create()
        val activity = controller.get()
        assertThat(activity.isFinishing).isTrue()
        val next = shadowOf(activity).nextStartedActivity
        assertThat(next.component?.className).isEqualTo(LoginActivity::class.java.name)
        assertThat(next.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK).isNotEqualTo(0)
        controller.destroy()
    }
}
