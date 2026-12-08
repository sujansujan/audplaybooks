# AudPlayBooks

A standalone, **English-only** audiobooks Android player extracted from [Phnem/Vetro](https://github.com/Phnem/Vetro), stripped of all anime/movie/TV/manga/sync/Whisper components and all Russian UI/sources, and upgraded with offline-first library caching, built-in sequential downloading for instant torrent/HTTP streaming, speech-tuned buffering, and Voice Boost DSP.

## Attribution & License

AudPlayBooks is derived from **[Vetro](https://github.com/Phnem/Vetro)** (`Copyright (c) 2026 Ievg`), licensed under the **MIT License**.
The original MIT copyright notice and permission notice are preserved in [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).

## Audiobook Sources

- **Priority torrent & web sources (English-only, zero self-hosted servers):** `AudioBookBay` (#1 priority, explicit search only) + **Direct Magnet / Info-Hash paste** via `libtorrent4j` (`MagnetTorrentSource`), with automatic fallback to `PirateBay`, `RealAudiobooks`, `ipaudio` sites, and `Internet Archive` (LibriVox)
- **Local shared folder (`AudiobookStorageFolder`):** Choose any local folder on the device (default `/storage/emulated/0/Audiobooks/AudPlayBooks` when All-Files Access is granted) so downloaded books are real playable files usable by any other audiobook or file app
- **Local device folders:** Storage Access Framework (`content://`) audio folders (`.mp3`, `.m4b`, `.m4a`, etc.)

## Offline-First Library & Zero-Nag Caching

- **Personal Home Screen:** Home only shows books you have listened to, favorited, added from search, or imported—never scraping AudioBookBay or remote catalogs on startup.
- **Persistent Metadata & Magnet Cache (`TorrentReleaseCache`):** Saved books store their metadata in SQLite and their magnet links / info-hashes in `torrent_releases.json` so reopening or streaming a saved book uses the built-in torrent client directly without touching tracker websites again.
- **100% English UI:** All Russian UI strings, string tables, `values-ru` resources, and Russian Now Playing / chapter / notification strings have been removed.

## Streaming, Built-in Downloader & Playback Architecture

- **Built-in Sequential Downloader & Downloads Tab (`AudiobookDownloadManager`):** Dedicated **Downloads** tab with live progress, speed, peers, Pause/Resume/Delete, shared-folder selector, and a **Ready to stream** badge so you can tap **Listen** immediately while sequential downloading finishes into your chosen shared folder.
- **Lazy URI resolution + 2 GB LRU disk cache:** Tracks use stable `vetro-audio://track/<variant>/<index>` URIs resolved just-in-time via `ResolvingDataSource` + `ManifestResolver`. HTTP/HTTPS streams share Koin's `OkHttpClient` pool via `OkHttpDataSource` and cache chunks in Media3 `SimpleCache` keyed by the stable `vetro-audio://` URI so cached audio survives expiring signed URLs.
- **Network-aware sequential background caching (`AudiobookStreamPrefetcher` & `TorrentCacheWindow`):**
  - **Unmetered Wi-Fi:** Sequentially caches the full audiobook in background (`CacheWriter` for HTTP streams, sequential piece priorities for torrents) while streaming starts immediately.
  - **Cellular / metered:** Caches a **100 MB** rolling lookahead buffer ahead of playback and downloads the next **100 MB** chunk automatically once fewer than **25 MB** remain buffered ahead.
- **Speech-tuned buffering & DSP:** Custom `DefaultLoadControl` buffers 2–5 minutes ahead with fast 1.5s playback start, multi-level silence skipping (`LeveledSilenceChain`), toggleable **Voice Boost** (`LoudnessEnhancer`), **per-book speed memory**, 2s PCM buffer for Bluetooth A2DP stability, and `PlaybackStallDetector` / `AudioFeedWatchdog` auto-recovery.
- **Smart mirror failover:** `ManifestResolver.prefetchIfExpiringSoon()` refreshes expiring playlists before track boundaries, and `NarrationChain` deprioritizes mirrors sharing a failed `infrastructureGroup`.
- **Event-driven BitTorrent streaming:** `TorrentDataSource` waits on `PIECE_FINISHED` alerts instead of sleep-polling, prioritizes immediate 4 MB chunks plus tail pieces on `.m4b`/`.m4a` files for `moov`/chapter tables, and enforces a 2 GB LRU torrent storage quota.
- **Audiobookshelf sync:** Playback progress is synced back via `PATCH /api/me/progress/<itemId>`.

## Building Locally

Requires **JDK 21** and Android SDK (Platform 36).

```bash
JAVA_HOME=/path/to/jdk-21 ./gradlew :core:network:testDebugUnitTest :app:testDebugUnitTest
JAVA_HOME=/path/to/jdk-21 ./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
