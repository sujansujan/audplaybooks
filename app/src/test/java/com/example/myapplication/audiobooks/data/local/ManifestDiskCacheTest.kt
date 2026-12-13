package com.example.myapplication.audiobooks.data.local

import com.example.myapplication.audiobooks.domain.model.AudioTrack
import com.example.myapplication.audiobooks.domain.model.Chapter
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ManifestDiskCacheTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = kotlin.io.path.createTempDirectory("manifest_disk_cache_test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `persists non-expiring manifests and skips expiring manifests`() = runBlocking {
        val file = File(tempDir, "book.m4b").apply { writeText("audio") }
        val store = JsonMapFileStore(
            File(tempDir, "manifest_cache.json"),
            CachedManifest.serializer(),
            "ManifestTest",
        )
        val cache = ManifestDiskCache(store) { raw ->
            val p = java.net.URI(raw).path
            p != null && File(p).isFile
        }
        val variant = VariantId("shared-dir:abc")
        val manifest = MediaManifest(
            variant = variant,
            tracks = listOf(AudioTrack(0, file.toURI().toString(), mimeType = "audio/mp4", durationMs = 120_000L, sizeBytes = 5L)),
            chapters = listOf(
                Chapter(0, "Chapter 1", 0L, 60_000L),
                Chapter(1, "Chapter 2", 60_000L, 60_000L),
            ),
            resolvedAt = 5_000L,
            expiresAt = null,
        )

        cache.put(manifest)

        // Expiring manifest should be ignored
        val expiring = manifest.copy(variant = VariantId("exp:1"), expiresAt = 99_999L)
        cache.put(expiring)
        assertNull(cache.get(VariantId("exp:1")))

        // Reload from fresh store instance to prove disk persistence
        val reloaded = ManifestDiskCache(
            JsonMapFileStore(
                File(tempDir, "manifest_cache.json"),
                CachedManifest.serializer(),
                "ManifestTest2",
            ),
        ) { raw ->
            val p = java.net.URI(raw).path
            p != null && File(p).isFile
        }
        val restored = reloaded.get(variant)
        assertNotNull(restored)
        assertEquals(2, restored?.chapters?.size)
        assertEquals("Chapter 2", restored?.chapters?.get(1)?.title)

        // Deleting underlying file invalidates cache automatically
        file.delete()
        assertNull(reloaded.get(variant))
    }

    @Test
    fun `evicts legacy schemaVersion 1 cache entries so chapters re-parse cleanly`() = runBlocking {
        val file = File(tempDir, "legacy.m4b").apply { writeText("audio") }
        val fileUri = file.toURI().toString()
        val store = JsonMapFileStore(
            File(tempDir, "manifest_cache_legacy.json"),
            CachedManifest.serializer(),
            "ManifestLegacy",
        )
        val cache = ManifestDiskCache(store) { true }
        val legacyVariant = VariantId("shared-dir:legacy")
        store.update {
            it + (legacyVariant.value to CachedManifest(
                variant = legacyVariant.value,
                tracks = listOf(CachedTrack(0, fileUri, durationMs = 60_000L)),
                chapters = listOf(CachedChapter(0, "Only track", 0L, 60_000L)),
                resolvedAt = 1_000L,
                schemaVersion = 1,
            ))
        }

        // Legacy entry should be evicted cleanly on read
        assertNull(cache.get(legacyVariant))

        // Writing via put() upgrades to CURRENT_SCHEMA_VERSION and reloads normally
        val updatedManifest = MediaManifest(
            variant = legacyVariant,
            tracks = listOf(AudioTrack(0, fileUri, mimeType = "audio/mp4", durationMs = 60_000L, sizeBytes = 5L)),
            chapters = listOf(
                Chapter(0, "Chapter 1", 0L, 30_000L),
                Chapter(1, "Chapter 2", 30_000L, 30_000L),
            ),
            resolvedAt = 2_000L,
            expiresAt = null,
        )
        cache.put(updatedManifest)
        val reloaded = cache.get(legacyVariant)
        assertNotNull(reloaded)
        assertEquals(2, reloaded?.chapters?.size)
        assertEquals(ManifestDiskCache.CURRENT_SCHEMA_VERSION, store[legacyVariant.value]?.schemaVersion)
    }
}
