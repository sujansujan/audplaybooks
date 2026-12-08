# AudPlayBooks

A standalone, **English-only** audiobooks Android player extracted from [Phnem/Vetro](https://github.com/Phnem/Vetro), stripped of all anime/movie/TV/manga/sync/Whisper components, Russian UI/sources, and self-hosted server dependencies. Styled in **Dracula** (dark) and **Alucard** (light), with offline-first library caching, a single unified sequential download-to-folder streaming pipeline, speech-tuned buffering, and Voice Boost DSP.

## Attribution & License

AudPlayBooks is derived from **[Vetro](https://github.com/Phnem/Vetro)** (`Copyright (c) 2026 Ievg`), licensed under the **MIT License**.
The original MIT copyright notice and permission notice are preserved in [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).

## Themes: Dracula & Alucard

- **Dracula (Dark):** Charcoal-slate background (`#282A36`), elevated cards (`#313444`), signature purple (`#BD93F9`), pink (`#FF79C6`), cyan (`#8BE9FD`), and green (`#50FA7B`) accents.
- **Alucard (Light):** Warm parchment background (`#FFFBEB`), crisp white cards (`#FFFFFF`), purple (`#644AC9`), pink (`#A3144D`), cyan (`#036A96`), and green (`#14710A`) accents.

## Audiobook Sources

- **Priority torrent & web sources (English-only, zero self-hosted servers):** `AudioBookBay` (#1 priority, explicit search only) + **Direct Magnet / Info-Hash paste** via `libtorrent4j` (`MagnetTorrentSource`), with automatic fallback to `PirateBay`, `RealAudiobooks`, `ipaudio` sites, and `Internet Archive` (LibriVox).
- **Local shared folder (`AudiobookStorageFolder`):** Choose any local folder on the device (default `/storage/emulated/0/Audiobooks/AudPlayBooks` when All-Files Access is granted) so downloaded books are real playable files usable by any other audiobook or file app.
- **Local device folders:** Storage Access Framework (`content://`) audio folders (`.mp3`, `.m4b`, `.m4a`, etc.).

## Unified Sequential Download & Instant Streaming

- **Single Download-to-Folder Pipeline (`AudiobookDownloadManager` + `ProgressiveFileDataSource` + `TorrentDataSource`):**
  - Tapping **Listen** automatically starts downloading sequentially straight into your selected shared folder (`<SelectedFolder>/<Book Title>/`) and shows live progress in the **Downloads** tab—with zero duplicate stream caching (`SimpleCache` removed).
  - Playback starts immediately as bytes land sequentially on disk: BitTorrent streams piece-by-piece via `TorrentDataSource`, while HTTP/HTTPS streams read directly from the growing local file via `ProgressiveFileDataSource` (`vetro-file-stream://`) and fall back seamlessly to `OkHttpDataSource` only for far-forward scrubs.
  - Once completed, audio plays directly from `file://` in your shared folder with zero network usage and full availability to external apps.
- **Network-aware lookahead:**
  - **Unmetered Wi-Fi (or explicitly pinned Full Book Download):** Sequentially downloads the entire book into your shared folder while you listen.
  - **Cellular / metered:** Keeps a **100 MB** rolling buffer ahead of your current playback position and automatically downloads the next **100 MB** window once fewer than **25 MB** remain buffered ahead.

## Offline-First Library & Audio Engine

- **Personal Home Screen:** Home only shows books you have listened to, favorited, added from search, or imported—never scraping AudioBookBay or remote catalogs on startup.
- **Persistent Metadata & Magnet Cache (`TorrentReleaseCache`):** Saved books store their metadata in SQLite and their magnet links / info-hashes in `torrent_releases.json` so reopening or streaming a saved book uses the built-in torrent client directly without touching tracker websites again.
- **100% English UI:** All Russian UI strings, string tables, `values-ru` resources, and Russian Now Playing / chapter / notification strings have been removed.
- **Speech-tuned buffering & DSP:** Custom `DefaultLoadControl` buffers 2–5 minutes ahead with fast 1.5s playback start, multi-level silence skipping (`LeveledSilenceChain`), toggleable **Voice Boost** (`LoudnessEnhancer`), **per-book speed memory**, 2s PCM buffer for Bluetooth A2DP stability, and `PlaybackStallDetector` / `AudioFeedWatchdog` auto-recovery.
- **Smart mirror failover:** `ManifestResolver.prefetchIfExpiringSoon()` refreshes expiring playlists before track boundaries, and `NarrationChain` deprioritizes mirrors sharing a failed `infrastructureGroup`.

## Building Locally

Requires **JDK 21** and Android SDK (Platform 36).

```bash
JAVA_HOME=/path/to/jdk-21 ./gradlew :core:network:testDebugUnitTest :app:testDebugUnitTest
JAVA_HOME=/path/to/jdk-21 ./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
