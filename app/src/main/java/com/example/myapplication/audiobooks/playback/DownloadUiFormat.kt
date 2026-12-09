package com.example.myapplication.audiobooks.playback

/** Formatting helpers shared by download cards, details UI, and unit tests. */
internal object DownloadUiFormat {
    fun formatSizeMb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))

    fun formatSpeed(bytesPerSec: Long): String =
        if (bytesPerSec >= 1024L * 1024L) "%.1f MB/s".format(bytesPerSec / (1024.0 * 1024.0))
        else "${(bytesPerSec / 1024L).coerceAtLeast(1L)} KB/s"

    fun formatEta(remainingBytes: Long, speedBytesPerSec: Long): String? {
        if (remainingBytes <= 0L || speedBytesPerSec <= 0L) return null
        val secs = (remainingBytes / speedBytesPerSec).coerceAtLeast(1L)
        return when {
            secs < 60L -> "~${secs}s left"
            secs < 3600L -> "~${secs / 60L}m left"
            else -> {
                val hours = secs / 3600L
                val mins = (secs % 3600L) / 60L
                if (mins > 0L) "~${hours}h ${mins}m left" else "~${hours}h left"
            }
        }
    }
}
