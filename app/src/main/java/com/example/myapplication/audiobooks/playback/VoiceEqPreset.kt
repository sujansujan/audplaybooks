package com.example.myapplication.audiobooks.playback

/**
 * Voice-clarity Equalizer presets tuned for audiobook narration.
 */
enum class VoiceEqPreset(
    val label: String,
    val shortLabel: String,
    val description: String,
) {
    OFF("Off", "Off", "Flat response"),
    VOICE_BOOST("Voice Boost", "Voice", "Enhances speech clarity (1–4 kHz) and reduces rumble"),
    DE_MUDDY("De-muddy", "Clear", "Cuts boxy low-mids for crisp narration"),
    NIGHT("Night Mode", "Night", "Softens harsh highs and bass for quiet listening"),
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): VoiceEqPreset = entries.getOrElse(ordinal) { OFF }

        fun bandGainMb(
            preset: VoiceEqPreset,
            centerFreqHz: Int,
            minMb: Short,
            maxMb: Short,
        ): Short {
            val raw = when (preset) {
                OFF -> 0
                VOICE_BOOST -> when {
                    centerFreqHz < 120 -> -300
                    centerFreqHz < 400 -> -100
                    centerFreqHz < 1000 -> 100
                    centerFreqHz < 4500 -> 350
                    else -> 150
                }
                DE_MUDDY -> when {
                    centerFreqHz < 120 -> -250
                    centerFreqHz < 450 -> -350
                    centerFreqHz < 1500 -> 100
                    centerFreqHz < 5000 -> 250
                    else -> 100
                }
                NIGHT -> when {
                    centerFreqHz < 150 -> -350
                    centerFreqHz < 500 -> -100
                    centerFreqHz < 3000 -> 250
                    centerFreqHz < 6000 -> -150
                    else -> -300
                }
            }
            return raw.coerceIn(minMb.toInt(), maxMb.toInt()).toShort()
        }
    }
}
