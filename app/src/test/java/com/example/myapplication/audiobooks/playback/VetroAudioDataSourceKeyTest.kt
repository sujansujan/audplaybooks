package com.example.myapplication.audiobooks.playback

import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.domain.model.AudioTrack
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.TrackUriCodec
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.domain.source.ManifestSource
import org.junit.Assert.assertEquals
import org.junit.Test

@UnstableApi
class VetroAudioDataSourceKeyTest {

    @Test
    fun `resolving preserves stable vetro-audio URI as cache key`() {
        val targetVariant = VariantId("izib:book-123")
        val trackUri = TrackUriCodec.encode(targetVariant, 0)
        val resolver = ManifestResolver(
            listOf(
                object : ManifestSource {
                    override fun supports(variant: VariantId) = variant == targetVariant
                    override suspend fun refresh(variant: VariantId) = MediaManifest(
                        variant = variant,
                        tracks = listOf(
                            AudioTrack(
                                index = 0,
                                url = "https://cdn.example/audio.mp3?expires=999",
                                headers = mapOf("Referer" to "https://izib.uk/"),
                            ),
                        ),
                        chapters = emptyList(),
                        resolvedAt = 1L,
                        expiresAt = null,
                    )
                },
            ),
        )

        val resolved = VetroAudioDataSource.resolveSpec(
            uriString = trackUri,
            existingHeaders = mapOf("User-Agent" to "AudPlayBooks"),
            resolver = resolver,
        )

        assertEquals(trackUri, resolved.key)
        assertEquals("https://cdn.example/audio.mp3?expires=999", resolved.url)
        assertEquals("https://izib.uk/", resolved.headers["Referer"])
        assertEquals("AudPlayBooks", resolved.headers["User-Agent"])
    }
}
