# AudPlayBooks

A standalone, **English-only** audiobooks Android player derived from [Phnem/Vetro](https://github.com/Phnem/Vetro), stripped of all anime/movie/TV/manga/sync/Whisper components, Russian localization, and self-hosted server dependencies. Built for instant offline-first listening with **Dracula** (dark) and **Alucard** (light) themes, embedded + online cover & chapter discovery, a frictionless full-feature player, a single unified sequential download-to-folder pipeline, and two-way **NocturneTXT** integration.

## Attribution & License

AudPlayBooks is derived from **[Vetro](https://github.com/Phnem/Vetro)** (`Copyright (c) 2026 Ievg`), licensed under the **MIT License**.
The original MIT copyright notice and permission notice are preserved in [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).

## Player & Playback Features

- **Instant Offline Playback & Prewarming:** Local library books and previously resolved manifests play straight from SQLite + disk (`ManifestDiskCache`, `AudiobookLauncher`) without redundant network probes on resume.
- **Full Chapter Support (`Mp4ChapterParser` & `EmbeddedChapterReader`):** Parses MP4/M4B `chpl` / Nero and `moov` chapter atoms directly alongside Media3 metadata & ID3 tags so single-file `.m4b` and multi-file folder audiobooks show complete, scrubbable chapter lists.
- **Frictionless Unified Player:**
  - **Dual Progress:** Dedicated **Total Book Progress** bar alongside the active **Chapter** scrubber.
  - **One-Tap Core Controls on Screen:** Playback speed (`0.5x`–`3.0x`), skip silence, Voice EQ & loudness boost, sleep timer (with **shake-to-extend** by +10 min), chapter selector, and quick bookmark button—no digging into hidden submenus.
  - **Flexible Skips & Protection:** Configurable skip-back / skip-forward intervals, long-press coarse skips, **Position History** to undo accidental seeks, and **Pocket Touch Lock** to prevent stray screen touches.
  - **Smart Rewind:** Automatically rewinds a few seconds based on how long playback was paused.
  - **Docked Mini-Player:** Persistent Dracula/Alucard mini-player bar above bottom navigation.

## Library, Covers & Backups

- **Home Library & Filtering:** Offline-cached Home library with instant search, sort controls, **Mark Finished / Restart**, Listening Stats & History (`ListeningStatsSheet`), and a Bookmarks tab with editable notes and timestamp jumps.
- **Automatic Cover Art (`BookCoverManager` & `BookCoverFinder`):** Extracts embedded artwork and folder covers (`cover.jpg`, `folder.jpg`, etc.) for local books, and automatically searches Open Library, Google Books, iTunes, and Wikidata when cover art is missing.
- **Two-Way File Deletion (`AudiobookDeleter` & `SharedFolderSource`):** Deleting an audiobook can remove its local files on disk, and files deleted externally from the shared folder are pruned automatically when scanning.
- **Resilient Persistence & Backup (`SQLDelightDatabaseFactory` & `AudiobookBackupManager`):** SQLite configured with WAL journaling, foreign keys, and `synchronous = NORMAL`, plus JSON library/progress/bookmark export and import.

## Themes, Readability & Accessibility

- **Dracula (Dark):** Charcoal-slate background (`#282A36`), elevated cards (`#313444`) with crisp borders (`#565B75`), high-contrast secondary ink (`#C6D0EA`), purple (`#BD93F9`), pink (`#FF79C6`), cyan (`#8BE9FD`), and green (`#50FA7B`) accents.
- **Alucard (Light):** Warm parchment background (`#FFFBEB`), white cards (`#FFFFFF`) with clear borders (`#C8C0A6`), crisp ink (`#1F1F1F` / `#4E4936`), purple (`#644AC9`), pink (`#A3144D`), cyan (`#036A96`), and green (`#14710A`) accents.
- **Accessibility:** Unified Dracula/Alucard theming across sheets and menus, explicit `LocalContentColor`, 48dp minimum touch targets on action controls, responsive layouts for large font scales, and TalkBack semantics.

## NocturneTXT Integration (`com.plaintext.audible`)

- **Auto-Download Bridge (`NocturneBridgeReceiver` + `NocturneAutoDownloadService` + `NocturnePendingFlushWorker`):** When [NocturneTXT](https://github.com/sujansujan/NocturneTXT) finds an AudioBookBay magnet link for a tracked Audible release, it broadcasts `com.sujansujan.audplaybooks.ACTION_AUTO_DOWNLOAD_MAGNET` with release metadata and active ABB mirror.
- **Background Wi-Fi Auto-Flush & Mark-Read Sync:** Queued magnets flush reliably when unmetered Wi-Fi is available via `WorkManager`, and finishing a book notifies NocturneTXT (`com.plaintext.audible.ACTION_EXTERNAL_MARK_READ`) to mark the release as read automatically (with optional auto-delete of finished files).
- **Custom AudioBookBay Mirrors & Fallback:** Configurable primary ABB mirror in Settings (or synced from NocturneTXT) with automatic fallback across `audiobookbay.lu`, `audiobookbay.is`, and `audiobookbay.li`.
- **Magnet Links:** Also handles direct `magnet:` `ACTION_VIEW` intents.

## Audiobook Sources

- **Priority Torrent & Web Sources (English-only, zero self-hosted servers):** `AudioBookBaySource` (#1 priority on explicit search) and direct **Magnet / Info-Hash** resolution via `libtorrent4j` (`MagnetTorrentSource`), with automatic fallback across `PirateBaySource`, `RealAudiobooksSource`, `ipaudio` sites, and `InternetArchiveSource` (LibriVox).
- **Shared Download Folder (`AudiobookStorageFolder` & `SharedFolderSource`):** Choose any local folder on the device (default `/storage/emulated/0/Audiobooks/AudPlayBooks` when All-Files Access is granted) so downloaded and dropped-in folders remain real, standard audio files usable by other apps.

## Unified Sequential Download & Streaming

- **Single Download-to-Folder Pipeline (`AudiobookDownloadManager` + `ProgressiveFileDataSource` + `TorrentDataSource`):**
  - Tapping **Listen** downloads sequentially straight into your selected shared folder (`<SelectedFolder>/<Book Title>/`) with live ETA and progress in **Downloads**—no duplicate `SimpleCache`.
  - Playback begins immediately as bytes land sequentially on disk: torrents stream piece-by-piece via `TorrentDataSource`, while HTTP/HTTPS streams read directly from the growing local file via `ProgressiveFileDataSource` and fall back to `OkHttpDataSource` only for far-forward scrubs.
  - Completed books play directly from `file://` in your shared folder with zero network usage.
- **Network-Aware Lookahead:**
  - **Unmetered Wi-Fi (or pinned Full Book Download):** Sequentially downloads the entire audiobook into your shared folder while you listen.
  - **Cellular / metered:** Maintains a **100 MB** rolling buffer ahead of playback and refills automatically below **25 MB**.

## Building & Testing Locally

Requires **JDK 21** and Android SDK (compileSdk / targetSdk 36).

```bash
JAVA_HOME=/path/to/jdk-21 ./gradlew :core:network:testDebugUnitTest :app:testDebugUnitTest
JAVA_HOME=/path/to/jdk-21 ./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
