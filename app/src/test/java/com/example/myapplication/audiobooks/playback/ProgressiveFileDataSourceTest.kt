package com.example.myapplication.audiobooks.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.domain.model.AudioTrack
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.TrackUriCodec
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.domain.source.ManifestSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@UnstableApi
class ProgressiveFileDataSourceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `streams sequential bytes as file grows and renames on completion`() {
        val partFile = File(tmp.root, "01 - Chapter 1.mp3.part")
        val finalFile = File(tmp.root, "01 - Chapter 1.mp3")
        val variant = VariantId("real:book-42")
        val totalChunks = 8
        val chunkSize = 16 * 1024
        val payload = ByteArray(totalChunks * chunkSize) { i -> (i % 251).toByte() }
        val handle = ProgressiveTrackHandle(partFile, finalFile, payload.size.toLong())

        val writer = thread {
            FileOutputStream(partFile).use { fos ->
                var written = 0L
                for (c in 0 until totalChunks) {
                    val start = c * chunkSize
                    fos.write(payload, start, chunkSize)
                    fos.flush()
                    written += chunkSize
                    handle.onBytesWritten(written, payload.size.toLong())
                    Thread.sleep(25)
                }
            }
            partFile.renameTo(finalFile)
            handle.markCompleted(finalFile.length())
        }

        val dataSource = ProgressiveFileDataSource { v, idx ->
            if (v == variant && idx == 0) handle else null
        }
        val uriString = ProgressiveFileDataSource.trackUri(variant, 0)
        dataSource.openRaw(uriString)

        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = dataSource.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, n)
        }
        dataSource.close()
        writer.join(5_000)

        assertArrayEquals(payload, out.toByteArray())
    }

    @Test
    fun `resolveSpec routes active progressive HTTP download and falls back on far seek`() {
        val partFile = File(tmp.root, "track0.mp3.part")
        val finalFile = File(tmp.root, "track0.mp3")
        val variant = VariantId("ipaudiobooks:100")
        val trackUri = TrackUriCodec.encode(variant, 0)
        val handle = ProgressiveTrackHandle(partFile, finalFile, 20L * 1024 * 1024)
        handle.onBytesWritten(512L * 1024)

        val resolver = ManifestResolver(
            listOf(
                object : ManifestSource {
                    override fun supports(variantId: VariantId) = variantId == variant
                    override suspend fun refresh(variantId: VariantId) = MediaManifest(
                        variant = variantId,
                        tracks = listOf(AudioTrack(0, "https://cdn.example/track0.mp3")),
                        chapters = emptyList(),
                        resolvedAt = 1L,
                        expiresAt = null,
                    )
                },
            ),
        )

        val streamingSpec = VetroAudioDataSource.resolveSpec(
            uriString = trackUri,
            existingHeaders = emptyMap(),
            resolver = resolver,
            activeHttpTrack = { v, idx -> if (v == variant && idx == 0) handle else null },
            requestedPosition = 0L,
        )
        assertEquals(ProgressiveFileDataSource.trackUri(variant, 0), streamingSpec.url)

        val farSeekSpec = VetroAudioDataSource.resolveSpec(
            uriString = trackUri,
            existingHeaders = emptyMap(),
            resolver = resolver,
            activeHttpTrack = { v, idx -> if (v == variant && idx == 0) handle else null },
            requestedPosition = 10L * 1024 * 1024,
        )
        assertEquals("https://cdn.example/track0.mp3", farSeekSpec.url)
    }
}
