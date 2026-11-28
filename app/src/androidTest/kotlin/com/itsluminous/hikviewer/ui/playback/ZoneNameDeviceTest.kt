package com.itsluminous.hikviewer.ui.playback

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.Date
import java.util.TimeZone

/**
 * The local line's zone name with the device's own zone data. The JVM that runs the unit tests
 * has its own zone names, and in US English it calls India's zone IST. Android's US English names
 * do not, so only a device shows what a phone shows.
 */
@RunWith(AndroidJUnit4::class)
class ZoneNameDeviceTest {
    private val winter = Date.from(Instant.parse("2026-01-15T12:00:00Z"))
    private val summer = Date.from(Instant.parse("2026-07-15T12:00:00Z"))

    @Test
    fun indiaIsIst() {
        assertThat(RecorderTimeLabel.zoneName(TimeZone.getTimeZone("Asia/Kolkata"), winter)).isEqualTo("IST")
    }

    @Test
    fun americanZonesKeepTheirUsNames() {
        val pacific = TimeZone.getTimeZone("America/Los_Angeles")
        assertThat(RecorderTimeLabel.zoneName(pacific, winter)).isEqualTo("PST")
        assertThat(RecorderTimeLabel.zoneName(pacific, summer)).isEqualTo("PDT")
        assertThat(RecorderTimeLabel.zoneName(TimeZone.getTimeZone("America/New_York"), winter)).isEqualTo("EST")
    }

    @Test
    fun aZoneWithoutAnAbbreviationFallsBackToItsOffset() {
        val name = RecorderTimeLabel.zoneName(TimeZone.getTimeZone("Pacific/Kiritimati"), winter)
        assertThat(name).isEqualTo("GMT+14:00")
    }
}
