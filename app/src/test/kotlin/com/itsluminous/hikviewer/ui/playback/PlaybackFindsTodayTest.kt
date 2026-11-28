// kotlinx-coroutines-test's dispatcher and time-control API is still marked experimental.
@file:OptIn(ExperimentalCoroutinesApi::class)

package com.itsluminous.hikviewer.ui.playback

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.hikviewer.core.auth.ApiException
import com.itsluminous.hikviewer.core.auth.Region
import com.itsluminous.hikviewer.core.devices.Camera
import com.itsluminous.hikviewer.core.playback.RecordSegment
import com.itsluminous.hikviewer.data.StoredRecorderClocks
import com.itsluminous.hikviewer.di.AppGraph
import com.itsluminous.hikviewer.fakes.FakeCloudServices
import com.itsluminous.hikviewer.fakes.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * How the first open finds the recorder's today when the cached offset is stale. The real cloud
 * answers a search for a recorder day that has not begun with meta 2004 (seen on the reference
 * DVR), not with an empty list, so these fakes throw that for any day after the recorder's today.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackFindsTodayTest {
    private val dispatcher = StandardTestDispatcher()
    private val cloud =
        FakeCloudServices(cameraCount = 4, signalCount = 4).apply {
            playbackPaced = false
            playbackHold = true
            playbackFramesPerWindow = 24
        }
    private lateinit var graph: AppGraph
    private lateinit var camera: Camera
    private val today = LocalDate.of(2026, 11, 28)

    /** 23:43:35 on a phone that is now on the recorder's clock. */
    private val deviceNow = today.atTime(23, 43, 35)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        graph = TestGraph.create(ApplicationProvider.getApplicationContext(), cloud, playbackDispatcher = dispatcher)
        kotlinx.coroutines.runBlocking {
            graph.account.login("a", "secret", Region.INDIA)
            graph.account.loadInventory()
        }
        graph.settingsStore.verificationCode = FakeCloudServices.GOOD_CODE
        camera =
            graph.account.inventory.value!!
                .cameras[1]
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val account get() = cloud.accounts.single()

    private fun run() = dispatcher.scheduler.runCurrent()

    /** An engine that follows the recorder's today, learning from the fake's footage with the device at [deviceNow]. */
    private fun followingToday(now: LocalDateTime = deviceNow): PlaybackViewModel {
        val clocks = StoredRecorderClocks(graph.settingsStore) { now }
        val vm =
            PlaybackViewModel(
                camera,
                graph.account,
                graph.playbackFactory,
                clocks,
                io = dispatcher,
                clock = { dispatcher.scheduler.currentTime },
            )
        vm.player.attachSurface(android.view.Surface(android.graphics.SurfaceTexture(1)))
        vm.onStart()
        run()
        return vm
    }

    private fun deviceUtcMinutes(): Int = ZoneId
        .systemDefault()
        .rules
        .getOffset(deviceNow.atZone(ZoneId.systemDefault()).toInstant())
        .totalSeconds / 60

    private fun notYet(day: LocalDate) =
        ApiException(HTTP_OK, META_DEVICE_ERROR, "/v3/streaming/records", "day $day not begun")

    /** Footage from 06:00 to [end] on [day]; any day after [today] is refused as not begun. */
    private fun recorderOnToday(end: (LocalDate) -> LocalDateTime) {
        cloud.recordings = { day ->
            if (day.isAfter(today)) throw notYet(day)
            listOf(RecordSegment(day.atTime(6, 0), end(day), RecordSegment.TYPE_TIMING))
        }
    }

    @Test
    fun `an offset cached before the move to the recorder's zone is learnt again instead of listing a day not begun`() {
        // Learnt as +13:30 on Pacific time by a build that did not store the zone. The phone is now
        // on Indian time like the recorder, so the old offset would put the recorder's today tomorrow.
        graph.settingsStore.setRecorderOffsetMinutes(camera.deviceSerial, 810, null)
        recorderOnToday { day -> if (day == today) deviceNow.minusMinutes(3) else day.plusDays(1).atStartOfDay() }

        val vm = followingToday()

        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.PLAYING)
        assertThat(vm.state.value.day).isEqualTo(today)
        assertThat(account.searched.map { it.second }).containsExactly(today)
        assertThat(vm.recorderClock.offset).isEqualTo(Duration.ZERO)
    }

    @Test
    fun `a today the cloud refuses as not begun falls back to the day before and learns there`() {
        // A stale offset stored with the current zone, so nothing corrects it before the listing.
        graph.settingsStore.setRecorderOffsetMinutes(camera.deviceSerial, 810, deviceUtcMinutes())
        recorderOnToday { deviceNow.minusMinutes(3) }

        val vm = followingToday()

        assertThat(account.searched.map { it.second }).containsExactly(today.plusDays(1), today).inOrder()
        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.PLAYING)
        assertThat(vm.state.value.day).isEqualTo(today)
        assertThat(vm.recorderClock.offset).isEqualTo(Duration.ZERO)
        assertThat(graph.settingsStore.recorderOffsetMinutes(camera.deviceSerial)).isEqualTo(0)
    }

    @Test
    fun `a network failure while looking for today is an error, not a reason to go back a day`() {
        cloud.nextSearchError = IOException("connection reset")

        val vm = followingToday()

        assertThat(account.searched.map { it.second }).containsExactly(today)
        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.ERROR)
    }

    @Test
    fun `a day the user picked is never swapped for another when the cloud refuses it`() {
        recorderOnToday { deviceNow.minusMinutes(3) }
        val vm = followingToday()
        val searches = account.searched.size
        cloud.recordings = { day -> throw notYet(day) }

        vm.changeDay(-1)
        run()

        assertThat(account.searched.drop(searches).map { it.second }).containsExactly(today.minusDays(1))
        assertThat(vm.state.value.day).isEqualTo(today.minusDays(1))
        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.ERROR)
    }

    @Test
    fun `another cloud error code, or a rejected session, is an error and keeps the day`() {
        graph.settingsStore.setRecorderOffsetMinutes(camera.deviceSerial, 0, deviceUtcMinutes())
        for (failure in listOf(
            ApiException(HTTP_OK, OTHER_META, "/v3/streaming/records", "offline"),
            ApiException(HTTP_UNAUTHORIZED, HTTP_UNAUTHORIZED, "/v3/streaming/records"),
        )) {
            account.searched.clear()
            cloud.nextSearchError = failure
            val vm = followingToday()
            assertThat(account.searched.map { it.second }).containsExactly(today)
            assertThat(vm.state.value.day).isEqualTo(today)
            assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.ERROR)
            vm.close()
        }
    }

    @Test
    fun `retrying a day the user picked lists only that day`() {
        recorderOnToday { day -> if (day == today) deviceNow.minusMinutes(3) else day.plusDays(1).atStartOfDay() }
        val vm = followingToday()
        cloud.nextSearchError = IOException("connection reset")
        vm.changeDay(-1)
        run()
        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.ERROR)
        val searches = account.searched.size

        // Yesterday runs to midnight, which on the first open would move the screen to today.
        vm.retry()
        run()

        assertThat(account.searched.drop(searches).map { it.second }).containsExactly(today.minusDays(1))
        assertThat(vm.state.value.day).isEqualTo(today.minusDays(1))
        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.PLAYING)
    }

    @Test
    fun `a 2004 on a day the device has already reached is an error, never a reason to go back`() {
        // The clocks agree, so the recorder's today is the device's date: the cloud refusing it
        // means something else (2004 also reads "not supported" or "device error").
        graph.settingsStore.setRecorderOffsetMinutes(camera.deviceSerial, 0, deviceUtcMinutes())
        cloud.recordings = { day -> throw notYet(day) }

        val vm = followingToday()

        assertThat(account.searched.map { it.second }).containsExactly(today)
        assertThat(vm.state.value.day).isEqualTo(today)
        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.ERROR)
    }

    @Test
    fun `a refused day is not tried again when the day before is empty`() {
        // A stale estimate a day ahead, and the recorder's real today has no footage yet.
        graph.settingsStore.setRecorderOffsetMinutes(camera.deviceSerial, 810, deviceUtcMinutes())
        cloud.recordings = { day -> if (day.isAfter(today)) throw notYet(day) else emptyList() }

        val vm = followingToday()

        assertThat(account.searched.map { it.second }).containsExactly(today.plusDays(1), today).inOrder()
        assertThat(vm.state.value.day).isEqualTo(today)
        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.NO_RECORDINGS)
    }

    @Test
    fun `a recorder behind the phone is found on the first open, the day before`() {
        // Nothing cached (a first open, or an offset 0.7 stored without the phone's UTC offset).
        // At 08:00 on the phone the recorder, on Pacific time 13:30 behind, is at 18:30 the day before.
        graph.settingsStore.setRecorderOffsetMinutes(camera.deviceSerial, -810, null)
        val yesterday = today.minusDays(1)
        val phoneNow = today.atTime(8, 0)
        val recorderNow = phoneNow.minusMinutes(13 * 60 + 30)
        cloud.recordings = { day ->
            if (day.isAfter(yesterday)) throw notYet(day)
            listOf(RecordSegment(day.atTime(6, 0), recorderNow.minusMinutes(3), RecordSegment.TYPE_TIMING))
        }

        val vm = followingToday(phoneNow)

        assertThat(account.searched.map { it.second }).containsExactly(today, yesterday).inOrder()
        assertThat(vm.state.value.day).isEqualTo(yesterday)
        assertThat(vm.state.value.phase).isEqualTo(PlaybackPhase.PLAYING)
        assertThat(vm.recorderClock.offset).isEqualTo(Duration.ofMinutes(-(13 * 60 + 30)))
    }

    private companion object {
        const val HTTP_OK = 200
        const val META_DEVICE_ERROR = 2004
        const val OTHER_META = 2003
        const val HTTP_UNAUTHORIZED = 401
    }
}
