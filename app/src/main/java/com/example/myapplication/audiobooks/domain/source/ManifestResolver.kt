package com.example.myapplication.audiobooks.domain.source

import com.example.myapplication.utils.runSuspendCatching
import com.example.myapplication.audiobooks.data.local.ManifestDiskCache
import com.example.myapplication.audiobooks.domain.model.AudioTrack
import com.example.myapplication.audiobooks.domain.model.Chapter
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.VariantId
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One source implements this for each family of variant IDs. */
interface ManifestSource {
    fun supports(variant: VariantId): Boolean
    suspend fun refresh(variant: VariantId): MediaManifest
}

/**
 * Главы, которые пользователь принял взамен разметки источника (автовосстановление глав).
 * null — своих нет, остаются главы манифеста.
 */
fun interface ChapterOverride {
    suspend fun chapters(manifest: MediaManifest): List<Chapter>?
}

/** Holds fresh manifests and serializes refreshes so prefetching adjacent tracks does not stampede. */
class ManifestResolver(
    private val sources: List<ManifestSource>,
    private val chapterOverride: ChapterOverride? = null,
    private val diskCache: ManifestDiskCache? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val manifests = mutableMapOf<VariantId, MediaManifest>()

    suspend fun put(manifest: MediaManifest) {
        validate(manifest)
        lock.withLock {
            manifests[manifest.variant] = manifest
        }
        diskCache?.put(manifest)
    }

    suspend fun invalidate(variant: VariantId) {
        lock.withLock {
            manifests.remove(variant)
        }
        diskCache?.remove(variant)
    }

    suspend fun manifest(variant: VariantId): MediaManifest = overlay(rawManifest(variant))

    /** Манифест как его отдал источник — без принятых пользователем глав. */
    suspend fun rawManifest(variant: VariantId): MediaManifest = lock.withLock {
        manifests[variant]?.takeIf(::isFresh)
            ?: diskCache?.get(variant)?.also { cached ->
                validate(cached)
                manifests[variant] = cached
            }
            ?: run {
                val source = sources.firstOrNull { it.supports(variant) }
                    ?: error("No manifest source for variant")
                source.refresh(variant).also {
                    validate(it)
                    require(it.variant == variant) { "Manifest belongs to another variant" }
                    manifests[variant] = it
                    diskCache?.put(it)
                }
            }
    }

    suspend fun resolve(variant: VariantId, trackIndex: Int): AudioTrack = lock.withLock {
        require(trackIndex >= 0)
        val cached = manifests[variant]?.takeIf(::isFresh)
            ?: diskCache?.get(variant)?.also { loaded ->
                validate(loaded)
                manifests[variant] = loaded
            }
        val manifest = cached ?: run {
            val source = sources.firstOrNull { it.supports(variant) }
                ?: error("No manifest source for variant")
            source.refresh(variant).also {
                validate(it)
                require(it.variant == variant) { "Manifest belongs to another variant" }
                manifests[variant] = it
                diskCache?.put(it)
            }
        }
        manifest.tracks.getOrNull(trackIndex)
            ?: error("Track index out of range")
    }

    private suspend fun overlay(manifest: MediaManifest): MediaManifest {
        val chapters = chapterOverride?.let { runSuspendCatching { it.chapters(manifest) }.getOrNull() } ?: return manifest
        return manifest.copy(chapters = chapters)
    }

    private fun isFresh(manifest: MediaManifest): Boolean =
        manifest.expiresAt == null || manifest.expiresAt > nowMs() + EXPIRY_MARGIN_MS

    /** Refreshes [variant] proactively before its signed URLs expire so track switches stay seamless. */
    suspend fun prefetchIfExpiringSoon(variant: VariantId, leadMs: Long = PREFETCH_LEAD_MS) {
        val current = lock.withLock { manifests[variant] } ?: return
        val expiresAt = current.expiresAt ?: return
        if (expiresAt - nowMs() > leadMs) return
        lock.withLock {
            val latest = manifests[variant] ?: return
            val exp = latest.expiresAt ?: return
            if (exp - nowMs() > leadMs) return
            val source = sources.firstOrNull { it.supports(variant) } ?: return
            runSuspendCatching {
                source.refresh(variant).also {
                    validate(it)
                    require(it.variant == variant)
                    manifests[variant] = it
                }
            }
        }
    }

    private fun validate(manifest: MediaManifest) {
        require(manifest.tracks.isNotEmpty())
        require(manifest.tracks.indices.all { manifest.tracks[it].index == it })
        require(manifest.tracks.all { it.url.isNotBlank() })
    }

    private companion object {
        const val EXPIRY_MARGIN_MS = 30_000L
        const val PREFETCH_LEAD_MS = 5 * 60_000L
    }
}
