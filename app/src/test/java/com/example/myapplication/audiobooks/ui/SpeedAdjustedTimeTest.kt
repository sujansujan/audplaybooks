package com.example.myapplication.audiobooks.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedAdjustedTimeTest {

    @Test
    fun `speedAdjustedMs scales raw duration by clamped playback speed`() {
        assertEquals(60_000L, speedAdjustedMs(60_000L, 1.0f))
        assertEquals(40_000L, speedAdjustedMs(60_000L, 1.5f))
        assertEquals(30_000L, speedAdjustedMs(60_000L, 2.0f))
        assertEquals(120_000L, speedAdjustedMs(60_000L, 0.25f)) // clamped to 0.5x
        assertEquals(20_000L, speedAdjustedMs(60_000L, 5.0f)) // clamped to 3.0x
        assertEquals(0L, speedAdjustedMs(-10_000L, 1.5f))
    }

    @Test
    fun `formatDurationCompact rounds cleanly to hours and minutes`() {
        assertEquals("0m", formatDurationCompact(0L))
        assertEquals("<1m", formatDurationCompact(15_000L))
        assertEquals("1m", formatDurationCompact(45_000L))
        assertEquals("2h", formatDurationCompact(2 * 3_600_000L))
        assertEquals("1h 20m", formatDurationCompact(4_800_000L))
    }
}
