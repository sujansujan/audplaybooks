package com.example.myapplication.audiobooks.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEqPresetTest {

    @Test
    fun `fromOrdinal safely falls back to OFF for out-of-range ordinals`() {
        assertEquals(VoiceEqPreset.OFF, VoiceEqPreset.fromOrdinal(-1))
        assertEquals(VoiceEqPreset.OFF, VoiceEqPreset.fromOrdinal(0))
        assertEquals(VoiceEqPreset.VOICE_BOOST, VoiceEqPreset.fromOrdinal(1))
        assertEquals(VoiceEqPreset.DE_MUDDY, VoiceEqPreset.fromOrdinal(2))
        assertEquals(VoiceEqPreset.NIGHT, VoiceEqPreset.fromOrdinal(3))
        assertEquals(VoiceEqPreset.OFF, VoiceEqPreset.fromOrdinal(99))
    }

    @Test
    fun `bandGainMb produces flat, voice, de-muddy, and night curves clamped to hardware range`() {
        val bands = listOf(60, 230, 910, 3600, 14000)
        val minMb: Short = -300
        val maxMb: Short = 300

        // OFF is flat
        bands.forEach { freq ->
            assertEquals(0.toShort(), VoiceEqPreset.bandGainMb(VoiceEqPreset.OFF, freq, minMb, maxMb))
        }

        // VOICE_BOOST cuts sub-bass, boosts presence, clamps cleanly to [-300, 300]
        val voice = bands.map { VoiceEqPreset.bandGainMb(VoiceEqPreset.VOICE_BOOST, it, minMb, maxMb).toInt() }
        assertTrue(voice[0] < 0)
        assertTrue(voice[3] > 0)
        assertEquals(300, voice[3]) // clamped from 350 to 300

        // DE_MUDDY cuts 230Hz boxiness stronger than sub-bass
        val clear = bands.map { VoiceEqPreset.bandGainMb(VoiceEqPreset.DE_MUDDY, it, (-1500).toShort(), 1500.toShort()).toInt() }
        assertEquals(-350, clear[1])
        assertTrue(clear[3] > 0)

        // NIGHT boosts mid speech while rolling off extreme lows & highs
        val night = bands.map { VoiceEqPreset.bandGainMb(VoiceEqPreset.NIGHT, it, (-1500).toShort(), 1500.toShort()).toInt() }
        assertEquals(-350, night[0])
        assertEquals(250, night[2])
        assertEquals(-300, night[4])
    }
}
