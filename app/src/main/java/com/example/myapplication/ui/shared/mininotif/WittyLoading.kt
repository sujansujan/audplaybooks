package com.example.myapplication.ui.shared.mininotif

/**
 * Rotating status phrases displayed while an audiobook stream or chapter list is loading.
 */
object WittyLoading {
    const val IntervalMillis: Long = 2000L

    private val phrases = listOf(
        "Searching audiobook sources",
        "Fetching chapters",
        "Warming up playback",
        "Connecting to peers",
        "Buffering next segment",
        "Loading narration",
    )

    fun phrase(index: Int): String =
        phrases[Math.floorMod(index, phrases.size)]
}
