package com.itsluminous.hikviewer.ui.phone

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsluminous.hikviewer.core.devices.Camera
import com.itsluminous.hikviewer.core.playback.RecorderClock
import com.itsluminous.hikviewer.data.AccountRepository
import com.itsluminous.hikviewer.data.GridArrangementStore
import com.itsluminous.hikviewer.data.RecorderClocks
import com.itsluminous.hikviewer.data.SettingsStore
import com.itsluminous.hikviewer.player.PlaybackCoordinator
import com.itsluminous.hikviewer.player.PlaybackFactory
import com.itsluminous.hikviewer.player.TilePlayer
import com.itsluminous.hikviewer.ui.common.CameraCarousel
import com.itsluminous.hikviewer.ui.grid.CameraOrder
import com.itsluminous.hikviewer.ui.playback.PlaybackPhase
import com.itsluminous.hikviewer.ui.playback.PlaybackViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/** What the phone screen's single picture shows. */
enum class PhoneCameraMode {
    /** The live stream; the time bar's playhead is the clock. */
    LIVE,

    /** Recorded footage from the time the user scrubbed to. */
    PLAYBACK,
}

/**
 * The phone's single-camera screen: live picture on top, the day's time bar underneath. Live and
 * recorded footage share one surface, so exactly one player owns it at a time ([activePlayer]):
 * the live [PlaybackCoordinator] (one camera, hardware decoder) or the recorded engine, a
 * [PlaybackViewModel] embedded per camera on this ViewModel's scope, the same engine as the TV
 * playback screen, so seek, speed and day changes behave identically.
 *
 * Scrubbing the bar (a tap or a drag, debounced by the engine's [com.itsluminous.hikviewer.ui.playback.SeekController])
 * stops the live stream and opens recorded footage at that time; [goLive]
 * closes the footage and reopens the live stream. Switching camera (swipe) always comes back to
 * live: the new camera's footage is listed again so the bar shows its own recordings.
 *
 * Opened from the tile menu's Playback entry ([startInPlayback]), the screen begins in
 * [PhoneCameraMode.PLAYBACK] instead: the live stream is never opened and the engine plays the
 * day's footage from where the TV playback screen would (near the end of today's recording). The
 * phone keeps its orientation either way; the Activity's two layouts do the rest.
 *
 * "Today" and "now" on the bar are the recorder's, through its [RecorderClock] ([clocks]): the
 * bar's numbers match the clock burnt into the picture whatever zone the phone is in, and the
 * engine of each camera opens on the recorder's current day ([PlaybackViewModel]).
 */
class PhoneCameraViewModel(
    private val account: AccountRepository,
    settings: SettingsStore,
    arrangement: GridArrangementStore,
    startIndex: Int,
    private val factory: PlaybackFactory,
    /** True when the grid that sent [startIndex] was upright: the index counts in its portrait layout. */
    portraitGrid: Boolean = false,
    /** True to open on recorded footage rather than the live stream. */
    startInPlayback: Boolean = false,
    /** The recorders' clocks; every engine lists the recorder's today and teaches them. */
    private val clocks: RecorderClocks,
    /** The day the engines open on, or null for the recorder's today; tests pin a day. */
    private val startDay: LocalDate? = null,
    /** Where recording searches run; a test dispatcher in tests. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Monotonic milliseconds for the engines' seek timing; tests pass their scheduler's time. */
    private val clock: () -> Long = { SystemClock.uptimeMillis() },
    liveFactory: (PhoneCameraViewModel) -> PlaybackCoordinator,
) : ViewModel() {
    private val carousel =
        CameraCarousel(
            CameraOrder.arranged(
                account.inventory.value
                    ?.cameras
                    .orEmpty(),
                settings,
                arrangement,
                portraitGrid,
            ),
            startIndex,
        )
    private val modeFlow = MutableStateFlow(PhoneCameraMode.LIVE)
    private val recordingsWantedFlow = MutableStateFlow(startInPlayback)
    private val recordedFlow = MutableStateFlow<PlaybackViewModel?>(null)
    private val activePlayerFlow = MutableStateFlow<TilePlayer?>(null)
    private var visible = false
    private var recreating = false

    /** Cameras in grid order ([CameraOrder]), so the index handed back to the grid is the tile to refocus. */
    val cameras: List<Camera> get() = carousel.cameras

    /** Index of the camera on screen. */
    val index: StateFlow<Int> get() = carousel.index

    /** Live or recorded. */
    val mode: StateFlow<PhoneCameraMode> = modeFlow.asStateFlow()

    /**
     * True once the user reached for the camera's recordings (a touch on the bar or the date
     * chip, or the screen opened on footage). False again after going live or switching camera.
     * While live, a failed listing is only reported when this is true.
     */
    val recordingsWanted: StateFlow<Boolean> = recordingsWantedFlow.asStateFlow()

    /** The recorded-footage engine of the camera on screen (null until there is a camera). */
    val recorded: StateFlow<PlaybackViewModel?> = recordedFlow.asStateFlow()

    /** The player that owns the surface right now. */
    val activePlayer: StateFlow<TilePlayer?> = activePlayerFlow.asStateFlow()

    /** Live playback of the camera on screen. */
    val live: PlaybackCoordinator = liveFactory(this)

    /** The camera on screen, or null when the grid is empty. */
    val camera: Camera? get() = carousel.camera

    /** Watchdog period for the recorded player's [TilePlayer.tick]. */
    val watchdogMillis: Long = factory.watchdogMillis

    /**
     * The clock of the camera on screen's recorder (the device's own when there is no camera or
     * nothing is known yet): the live playhead sits at its now and the label mentions its offset.
     */
    fun recorderClock(): RecorderClock =
        recordedFlow.value?.recorderClock ?: clocks.clock(camera?.deviceSerial.orEmpty())

    init {
        rebuildRecorded()
        if (startInPlayback) {
            recordedFlow.value?.let { engine ->
                modeFlow.value = PhoneCameraMode.PLAYBACK
                activePlayerFlow.value = engine.player
            }
        }
    }

    /** Swipe: [delta] cameras on, wrapping around; back to live. */
    fun step(delta: Int) {
        if (!carousel.step(delta)) return
        modeFlow.value = PhoneCameraMode.LIVE
        recordingsWantedFlow.value = false
        rebuildRecorded()
        showLive()
    }

    /**
     * A tap on the bar at [fraction] of the day: recorded footage from there. A day whose listing
     * failed is listed again instead, and the failure is reported if it fails again.
     */
    fun scrubTo(fraction: Float) {
        val engine = recordedFlow.value ?: return
        recordingsWantedFlow.value = true
        if (engine.state.value.phase == PlaybackPhase.ERROR) {
            engine.retry()
            return
        }
        if (engine.state.value.segments
                .isEmpty()
        ) {
            return
        }
        if (modeFlow.value == PhoneCameraMode.LIVE) {
            live.stop()
            modeFlow.value = PhoneCameraMode.PLAYBACK
        }
        activePlayerFlow.value = engine.player
        engine.seekToFraction(fraction)
    }

    /** Retry on the failed picture: the footage when it is on screen, else the live stream. */
    fun retry() {
        val engine = recordedFlow.value
        if (modeFlow.value != PhoneCameraMode.LIVE && engine != null) {
            engine.retry()
        } else {
            live.players.value
                .firstOrNull()
                ?.let(live::retry)
        }
    }

    /** The Live button: drop the footage and reopen the live stream. */
    fun goLive() {
        if (modeFlow.value == PhoneCameraMode.LIVE) return
        recordedFlow.value?.onStop()
        modeFlow.value = PhoneCameraMode.LIVE
        recordingsWantedFlow.value = false
        showLive()
    }

    /** The date chip: another day on the bar (never past the recorder's today); while live only the bar changes. */
    fun changeDay(delta: Int) {
        val engine = recordedFlow.value ?: return
        val before = engine.state.value.day
        engine.changeDay(delta)
        // Only a day actually listed asks for the recordings; a press past today changes nothing.
        if (engine.state.value.day != before) recordingsWantedFlow.value = true
    }

    /** The speed button; only meaningful while playing footage. */
    fun cycleSpeed() {
        if (modeFlow.value == PhoneCameraMode.PLAYBACK) recordedFlow.value?.cycleSpeed()
    }

    /** Periodic watchdog from the Activity. */
    fun tick() {
        if (modeFlow.value == PhoneCameraMode.PLAYBACK) recordedFlow.value?.tick()
    }

    /** Streams may run. */
    fun onStart() {
        visible = true
        when (modeFlow.value) {
            PhoneCameraMode.LIVE -> {
                showLive()
                val engine = recordedFlow.value
                if (engine?.state?.value?.phase == PlaybackPhase.ERROR && !recreating) {
                    // A failure seen before the screen went away is old news: try again quietly.
                    recordingsWantedFlow.value = false
                    engine.retry()
                } else {
                    engine?.listDay()
                }
            }
            PhoneCameraMode.PLAYBACK -> {
                recordedFlow.value?.onStart()
            }
        }
        recreating = false
    }

    /**
     * Release everything. [recreating] is true when the Activity stops only to be recreated (a
     * rotation): the user is still on the screen, so a failure they asked to see stays shown.
     */
    fun onStop(recreating: Boolean = false) {
        this.recreating = recreating
        visible = false
        live.stop()
        recordedFlow.value?.onStop()
    }

    override fun onCleared() {
        live.release()
        recordedFlow.value?.close()
    }

    private fun showLive() {
        val current = camera ?: return
        live.setCameras(listOf(current))
        live.heroIndex = 0
        activePlayerFlow.value = live.players.value.firstOrNull()
        if (visible) live.start()
    }

    private fun rebuildRecorded() {
        recordedFlow.value?.close()
        val current = camera
        recordedFlow.value =
            current?.let {
                PlaybackViewModel(
                    it,
                    account,
                    factory,
                    clocks,
                    startDay,
                    io = io,
                    clock = clock,
                    externalScope = viewModelScope,
                )
            }
        if (visible) recordedFlow.value?.listDay()
    }
}
