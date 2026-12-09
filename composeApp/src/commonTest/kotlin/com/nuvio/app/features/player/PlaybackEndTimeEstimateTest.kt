package com.nuvio.app.features.player

import kotlinx.datetime.TimeZone
import kotlin.test.*
import kotlin.time.Instant

class PlaybackEndTimeEstimateTest {
    private fun at(value: String) = Instant.parse(value).toEpochMilliseconds()
    private val utc = TimeZone.UTC

    @Test fun usesActualRemainingMediaTimeAndPlaybackSpeed() {
        assertEquals(5_562_000L, remainingPlaybackWallTimeMs(8_100_000L, 2_538_000L, 1f))
        assertEquals(2_781_000L, remainingPlaybackWallTimeMs(8_100_000L, 2_538_000L, 2f))
        assertEquals(11_124_000L, remainingPlaybackWallTimeMs(8_100_000L, 2_538_000L, .5f))
        assertEquals(3_708_000L, remainingPlaybackWallTimeMs(8_100_000L, 2_538_000L, 1.5f))
    }

    @Test fun invalidDurationPositionOrSpeedDoesNotInventAnEndTime() {
        assertNull(remainingPlaybackWallTimeMs(0, 0, 1f))
        assertNull(remainingPlaybackWallTimeMs(-1, 0, 1f))
        assertNull(remainingPlaybackWallTimeMs(100, -1, 1f))
        listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY).forEach {
            assertNull(remainingPlaybackWallTimeMs(100, 10, it))
        }
        assertEquals(0L, remainingPlaybackWallTimeMs(100, 1000, 1f))
    }

    @Test fun midnightAndTomorrowUseCivilDatesNotJustClockHours() {
        val clock = playbackWallClockSnapshot(at("2026-11-25T23:30:00Z"), 7_200_000L, utc)
        assertEquals("11:30 PM", clock.currentTime)
        assertEquals("1:30 AM", clock.endTime)
        assertEquals(1, clock.endDayOffset)
        assertEquals("2026-11-26", clock.endDate)
        val faster = playbackWallClockSnapshot(at("2026-11-25T23:30:00Z"), 3_600_000L, utc)
        assertEquals("12:30 AM", faster.endTime)
        assertEquals(1, faster.endDayOffset)
    }

    @Test fun noonAndMidnightAlwaysUseTwelveHourAmPm() {
        assertEquals("12:01 PM", playbackWallClockSnapshot(at("2026-11-25T11:59:00Z"), 120_000L, utc).endTime)
        assertEquals("12:01 AM", playbackWallClockSnapshot(at("2026-11-25T23:59:00Z"), 120_000L, utc).endTime)
        assertEquals("1:00 PM", playbackWallClockSnapshot(at("2026-11-25T13:00:00Z"), 0L, utc).endTime)
    }

    @Test fun timeZoneChangesAndDstAreResolvedFromRealInstants() {
        val now = at("2026-11-25T18:00:00Z")
        val india = playbackWallClockSnapshot(now, 3_600_000L, TimeZone.of("Asia/Kolkata"))
        assertEquals("12:30 AM", india.endTime)
        assertEquals(1, india.endDayOffset)
        val universal = playbackWallClockSnapshot(now, 3_600_000L, utc)
        assertEquals("7:00 PM", universal.endTime)
        assertEquals(0, universal.endDayOffset)
        val dst = playbackWallClockSnapshot(at("2026-03-08T06:30:00Z"), 3_600_000L, TimeZone.of("America/New_York"))
        assertEquals("1:30 AM", dst.currentTime)
        assertEquals("3:30 AM", dst.endTime)
    }

    @Test fun stalledPlaybackAndWallClockChangesMoveTheEstimate() {
        val now = at("2026-11-25T18:00:00Z")
        val remaining = remainingPlaybackWallTimeMs(7_200_000, 3_600_000, 1f)!!
        assertEquals("7:00 PM", playbackWallClockSnapshot(now, remaining, utc).endTime)
        assertEquals("7:10 PM", playbackWallClockSnapshot(now + 600_000, remaining, utc).endTime)
        val afterSeek = remainingPlaybackWallTimeMs(7_200_000, 5_400_000, 1f)!!
        assertEquals("6:30 PM", playbackWallClockSnapshot(now, afterSeek, utc).endTime)
    }

    @Test fun multidayEstimateCarriesUnambiguousDate() {
        val clock = playbackWallClockSnapshot(at("2026-12-31T23:00:00Z"), 90_000_000L, utc)
        assertEquals(2, clock.endDayOffset)
        assertEquals("2027-01-02", clock.endDate)
        assertEquals("12:00 AM", clock.endTime)
    }
}
