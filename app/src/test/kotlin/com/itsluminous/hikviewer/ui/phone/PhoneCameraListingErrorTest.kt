package com.itsluminous.hikviewer.ui.phone

import android.content.pm.PackageManager
import android.view.MotionEvent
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
import com.itsluminous.hikviewer.fakes.FakeCloudServices
import com.itsluminous.hikviewer.fakes.TestGraph
import com.itsluminous.hikviewer.ui.UI_DEADLINE_MILLIS
import com.itsluminous.hikviewer.ui.UI_POLL_MILLIS
import com.itsluminous.hikviewer.ui.playback.PlaybackPhase
import com.itsluminous.hikviewer.ui.playback.TimeBarView
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The phone camera screen when the day's recordings cannot be listed: nothing over the live picture until the user asks. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp-port-xhdpi")
class PhoneCameraListingErrorTest {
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
        // Longer than GestureDetector's 300 ms tap confirmation, so a hide never races a tap in the tests below.
        app.graph = TestGraph.create(app, cloud, topBarAutoHideMillis = 5_000)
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

    private fun PhoneCameraActivity.text(id: Int) = findViewById<TextView>(id).text.toString()

    @Test
    fun `a failed listing stays off the live picture until the bar is touched, which lists the day again`() {
        cloud.nextSearchError = java.io.IOException("connection reset")
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 0)).use { scenario ->
            awaitUi { account.searched.size == 1 && account.opened.isNotEmpty() }
            lateinit var vm: PhoneCameraViewModel
            scenario.onActivity { a ->
                vm = a.viewModels<PhoneCameraViewModel>().value
                assertThat(
                    vm.recorded.value!!
                        .state.value.phase,
                ).isEqualTo(PlaybackPhase.ERROR)
                assertThat(a.findViewById<View>(R.id.status).visibility).isEqualTo(View.GONE)
                // A touch on the bar asks for the recordings: the day is listed again, and fails again.
                cloud.nextSearchError = java.io.IOException("connection reset")
                a.tapBar()
            }
            awaitUi {
                account.searched.size == 2 &&
                    vm.recorded.value!!
                        .state.value.phase == PlaybackPhase.ERROR
            }
            scenario.onActivity { a ->
                assertThat(vm.mode.value).isEqualTo(PhoneCameraMode.LIVE)
                assertThat(a.findViewById<View>(R.id.status).visibility).isEqualTo(View.VISIBLE)
                assertThat(a.text(R.id.status)).isEqualTo(a.getString(R.string.playback_error))
                // The next touch lists it once more. This time the day comes back and the line goes.
                a.tapBar()
            }
            awaitUi {
                account.searched.size == 3 &&
                    vm.recorded.value!!
                        .state.value.segments
                        .isNotEmpty()
            }
            scenario.onActivity { a ->
                assertThat(a.findViewById<View>(R.id.status).visibility).isEqualTo(View.GONE)
                assertThat(account.playbackOpened).isEmpty()
                assertThat(vm.mode.value).isEqualTo(PhoneCameraMode.LIVE)
            }
        }
    }

    @Test
    fun `coming back to the screen lists a failed day again without showing the failure`() {
        cloud.nextSearchError = java.io.IOException("connection reset")
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 0)).use { scenario ->
            awaitUi { account.searched.size == 1 && account.opened.isNotEmpty() }
            lateinit var vm: PhoneCameraViewModel
            scenario.onActivity { a ->
                vm = a.viewModels<PhoneCameraViewModel>().value
                cloud.nextSearchError = java.io.IOException("connection reset")
                a.tapBar()
            }
            awaitUi {
                account.searched.size == 2 &&
                    vm.recorded.value!!
                        .state.value.phase == PlaybackPhase.ERROR
            }
            scenario.onActivity { a ->
                assertThat(a.findViewById<View>(R.id.status).visibility).isEqualTo(View.VISIBLE)
            }
            cloud.nextSearchError = java.io.IOException("connection reset")
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            awaitUi {
                account.searched.size == 3 &&
                    vm.recorded.value!!
                        .state.value.phase == PlaybackPhase.ERROR
            }
            scenario.onActivity { a ->
                assertThat(vm.recordingsWanted.value).isFalse()
                assertThat(a.findViewById<View>(R.id.status).visibility).isEqualTo(View.GONE)
            }
        }
    }

    @Test
    fun `a failure the user asked to see stays shown when the phone turns`() {
        cloud.nextSearchError = java.io.IOException("connection reset")
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 0)).use { scenario ->
            awaitUi { account.searched.size == 1 && account.opened.isNotEmpty() }
            lateinit var vm: PhoneCameraViewModel
            scenario.onActivity { a ->
                vm = a.viewModels<PhoneCameraViewModel>().value
                cloud.nextSearchError = java.io.IOException("connection reset")
                a.tapBar()
            }
            awaitUi {
                account.searched.size == 2 &&
                    vm.recorded.value!!
                        .state.value.phase == PlaybackPhase.ERROR
            }
            scenario.recreate()
            ShadowLooper.idleMainLooper()
            scenario.onActivity { a ->
                assertThat(account.searched).hasSize(2)
                assertThat(vm.recordingsWanted.value).isTrue()
                assertThat(a.findViewById<View>(R.id.status).visibility).isEqualTo(View.VISIBLE)
            }
        }
    }

    @Test
    fun `a date press past today neither lists nor shows a hidden failure`() {
        cloud.nextSearchError = java.io.IOException("connection reset")
        ActivityScenario.launch<PhoneCameraActivity>(PhoneCameraActivity.intent(app, 0)).use { scenario ->
            awaitUi { account.searched.size == 1 && account.opened.isNotEmpty() }
            scenario.onActivity { a ->
                a.findViewById<View>(R.id.day_forward).performClick()
                ShadowLooper.idleMainLooper()
                assertThat(account.searched).hasSize(1)
                assertThat(
                    a
                        .viewModels<PhoneCameraViewModel>()
                        .value.recordingsWanted.value,
                ).isFalse()
                assertThat(a.findViewById<View>(R.id.status).visibility).isEqualTo(View.GONE)
            }
        }
    }

    private fun PhoneCameraActivity.tapBar() {
        val bar = findViewById<TimeBarView>(R.id.time_bar)
        val tap = MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, bar.width / 2f, bar.height / 2f, 0)
        bar.dispatchTouchEvent(tap)
        tap.recycle()
        ShadowLooper.idleMainLooper()
    }
}
