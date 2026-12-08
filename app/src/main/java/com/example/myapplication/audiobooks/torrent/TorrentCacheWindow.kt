package com.example.myapplication.audiobooks.torrent

import kotlin.math.max

/**
 * Pure Kotlin sliding-window planner for sequential audiobook torrent streaming.
 *
 * - On unmetered Wi-Fi: prioritizes the immediate playback buffer (`TOP`) and queues every audio
 *   piece in the entire book (`DEFAULT`) so sequential download finishes the whole audiobook.
 * - On cellular / metered networks: maintains a 100 MB rolling lookahead buffer ahead of the
 *   active playback piece, expanding to a fresh 100 MB chunk once remaining buffered/queued audio
 *   ahead drops below 25 MB (or when the user seeks outside the active window).
 */
internal object TorrentCacheWindow {

    const val IMMEDIATE_BYTES = 4L * 1024 * 1024
    const val CELLULAR_WINDOW_BYTES = 100L * 1024 * 1024
    const val CELLULAR_REFILL_THRESHOLD_BYTES = 25L * 1024 * 1024

    enum class PiecePriority {
        IGNORE,
        DEFAULT,
        TOP,
    }

    data class State(
        val startIndex: Int,
        val endIndexExclusive: Int,
        val isWifi: Boolean,
    )

    data class Plan(
        val state: State,
        val priorities: Map<Int, PiecePriority>,
        val deadlinePieces: List<Int>,
    )

    fun computePlan(
        orderedAudioPieces: List<Int>,
        pieceLength: Int,
        currentPiece: Int,
        isWifi: Boolean,
        previousState: State? = null,
        tailPieces: Set<Int> = emptySet(),
        alreadyDownloaded: (Int) -> Boolean = { false },
    ): Plan {
        if (orderedAudioPieces.isEmpty() || pieceLength <= 0) {
            return Plan(State(0, 0, isWifi), emptyMap(), emptyList())
        }
        val total = orderedAudioPieces.size
        val currentIdx = orderedAudioPieces.indexOf(currentPiece).let { if (it >= 0) it else 0 }
        val immediateCount = ceilDiv(IMMEDIATE_BYTES, pieceLength.toLong()).coerceAtLeast(1)

        val endIdx = if (isWifi) {
            total
        } else {
            val windowCount = ceilDiv(CELLULAR_WINDOW_BYTES, pieceLength.toLong()).coerceAtLeast(immediateCount)
            val refillCount = ceilDiv(CELLULAR_REFILL_THRESHOLD_BYTES, pieceLength.toLong()).coerceAtLeast(1)
            val reusePrev = previousState != null &&
                !previousState.isWifi &&
                currentIdx in previousState.startIndex until previousState.endIndexExclusive &&
                (previousState.endIndexExclusive - currentIdx >= refillCount || previousState.endIndexExclusive >= total)
            if (reusePrev && previousState != null) {
                previousState.endIndexExclusive.coerceAtMost(total)
            } else {
                (currentIdx + windowCount).coerceAtMost(total)
            }
        }

        val immediateEnd = (currentIdx + immediateCount).coerceAtMost(endIdx)
        val priorities = LinkedHashMap<Int, PiecePriority>(total)
        val deadlines = ArrayList<Int>(immediateCount + tailPieces.size)

        for (i in orderedAudioPieces.indices) {
            val piece = orderedAudioPieces[i]
            val priority = when {
                piece in tailPieces -> PiecePriority.TOP
                i in currentIdx until immediateEnd -> PiecePriority.TOP
                isWifi -> PiecePriority.DEFAULT
                i in immediateEnd until endIdx -> PiecePriority.DEFAULT
                alreadyDownloaded(piece) -> PiecePriority.DEFAULT
                else -> PiecePriority.IGNORE
            }
            priorities[piece] = priority
            if (priority == PiecePriority.TOP && !alreadyDownloaded(piece)) {
                deadlines += piece
            }
        }

        return Plan(
            state = State(startIndex = currentIdx, endIndexExclusive = endIdx, isWifi = isWifi),
            priorities = priorities,
            deadlinePieces = deadlines.distinct(),
        )
    }

    private fun ceilDiv(num: Long, den: Long): Int =
        max(1L, (num + den - 1L) / den).toInt()
}
