package com.example.myapplication.audiobooks.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListeningTimeCountdownTest {
    @Test fun countsOnlyWhilePlayingAndFadesAtTheEnd() {
        val timer = ListeningTimeCountdown(20_000L)
        assertEquals(15_000L, timer.advance(5_000L, playing = true))
        assertEquals(15_000L, timer.advance(60_000L, playing = false))
        assertEquals(10_000L, timer.advance(5_000L, playing = true))
        assertEquals(1f, timer.volume)
        assertEquals(5_000L, timer.advance(5_000L, playing = true))
        assertEquals(0.25f, timer.volume)
        assertEquals(0L, timer.advance(7_000L, playing = true))
    }

    @Test fun extendAddsRemainingTimeAndRestoresVolume() {
        val timer = ListeningTimeCountdown(4_000L)
        assertEquals(0.16f, timer.volume, 0.001f)
        timer.extend(10 * 60_000L)
        assertEquals(604_000L, timer.remainingMs)
        assertEquals(1f, timer.volume)
    }

    @Test fun formatEtaFormatsSecondsMinutesHoursAndHandlesZeroSpeed() {
        assertNull(DownloadUiFormat.formatEta(0L, 1024L))
        assertNull(DownloadUiFormat.formatEta(10_000L, 0L))
        assertEquals("~45s left", DownloadUiFormat.formatEta(45_000L, 1_000L))
        assertEquals("~12m left", DownloadUiFormat.formatEta(12L * 60_000L, 1_000L))
        assertEquals("~2h 15m left", DownloadUiFormat.formatEta((2L * 3600L + 15L * 60L) * 1_000L, 1_000L))
        assertEquals("~1h left", DownloadUiFormat.formatEta(3600L * 1_000L, 1_000L))
    }
}
