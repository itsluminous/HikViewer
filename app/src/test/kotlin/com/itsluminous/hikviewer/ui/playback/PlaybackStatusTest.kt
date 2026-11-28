package com.itsluminous.hikviewer.ui.playback

import com.google.common.truth.Truth.assertThat
import com.itsluminous.hikviewer.R
import org.junit.Test

class PlaybackStatusTest {
    @Test
    fun `on footage every phase but playing has its line`() {
        for (phase in PlaybackPhase.entries) {
            assertThat(phase.phoneStatusRes(live = false, recordingsWanted = false)).isEqualTo(phase.statusRes)
        }
    }

    @Test
    fun `while live a failed listing is shown only once the recordings were asked for`() {
        assertThat(PlaybackPhase.ERROR.phoneStatusRes(live = true, recordingsWanted = false)).isNull()
        assertThat(PlaybackPhase.ERROR.phoneStatusRes(live = true, recordingsWanted = true))
            .isEqualTo(R.string.playback_error)
    }

    @Test
    fun `while live the transport's phases say nothing and the listing's other phases are shown`() {
        for (phase in listOf(PlaybackPhase.PLAYING, PlaybackPhase.PAUSED, PlaybackPhase.ENDED)) {
            assertThat(phase.phoneStatusRes(live = true, recordingsWanted = true)).isNull()
        }
        assertThat(PlaybackPhase.LOADING.phoneStatusRes(live = true, recordingsWanted = false))
            .isEqualTo(R.string.playback_loading)
        assertThat(PlaybackPhase.NO_RECORDINGS.phoneStatusRes(live = true, recordingsWanted = false))
            .isEqualTo(R.string.playback_no_recordings)
    }
}
