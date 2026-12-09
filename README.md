# AudPlayBooks

A standalone, **English-only** audiobooks Android player extracted from [Phnem/Vetro](https://github.com/Phnem/Vetro), stripped of all anime/movie/TV/manga/sync/Whisper components, Russian UI/sources, and self-hosted server dependencies. Styled in high-contrast **Dracula** (dark) and **Alucard** (light) themes with WCAG-friendly accessibility, a custom studio-headphones + open-book adaptive icon, offline-first library caching, a single unified sequential download-to-folder streaming pipeline, and **NocturneTXT** auto-download integration.

## Attribution & License

AudPlayBooks is derived from **[Vetro](https://github.com/Phnem/Vetro)** (`Copyright (c) 2026 Ievg`), licensed under the **MIT License**.
The original MIT copyright notice and permission notice are preserved in [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).

## Themes, Readability & Accessibility

- **Dracula (Dark):** Charcoal-slate background (`#282A36`), elevated cards (`#313444`) with crisp borders (`#565B75`), high-contrast secondary ink (`#C6D0EA`), purple (`#BD93F9`), pink (`#FF79C6`), cyan (`#8BE9FD`), and green (`#50FA7B`) accents.
- **Alucard (Light):** Warm parchment background (`#FFFBEB`), white cards (`#FFFFFF`) with clear borders (`#C8C0A6`), crisp ink (`#1F1F1F` / `#4E4936`), purple (`#644AC9`), pink (`#A3144D`), cyan (`#036A96`), and green (`#14710A`) accents.
- **Accessibility:** Explicit root & bottom-sheet `LocalContentColor`, 48dp minimum touch targets on action buttons, responsive `FlowRow` toolbars for large system font scales, and TalkBack semantics (headings, `Role.Tab` chips, progress `stateDescription`, and merged book cards).

## NocturneTXT Integration (`com.plaintext.audible`)

- **Auto-Download Bridge (`NocturneBridgeReceiver` + `NocturneAutoDownloadService` + `NocturnePendingFlushWorker`):** When [NocturneTXT](https://github.com/sujansujan/NocturneTXT) discovers an AudioBookBay magnet link for a tracked Audible release, it broadcasts `com.sujansujan.audplaybooks.ACTION_AUTO_DOWNLOAD_MAGNET` with clean Audible metadata (title, author, narrator, cover art) and active ABB mirror.
- **Background Wi-Fi Auto-Flush & Two-Way Sync:** Queued magnets flush automatically as soon as unmetered Wi-Fi returns via `WorkManager`, and finishing a book (or marking it listened) notifies NocturneTXT (`com.plaintext.audible.ACTION_EXTERNAL_MARK_READ`) to mark the release as read automatically (plus optional auto-delete of finished files).
- **Custom AudioBookBay Mirrors & Fallback:** Configurable primary ABB mirror in Settings (or synced from NocturneTXT) with automatic fallback across `audiobookbay.lu`, `audiobookbay.is`, and `audiobookbay.li`.
- **Magnet Links:** Also handles `magnet:` `ACTION_VIEW` intents directly.

## Audiobook Sources

- **Priority torrent & web sources (English-only, zero self-hosted servers):** `AudioBookBay` (#1 priority, explicit search only) + **Direct Magnet / Info-Hash paste** via `libtorrent4j` (`MagnetTorrentSource`), with automatic fallback to `PirateBay`, `RealAudiobooks`, `ipaudio` sites, and `Internet Archive` (LibriVox).
- **Local shared folder (`AudiobookStorageFolder`):** Choose any local folder on the device (default `/storage/emulated/0/Audiobooks/AudPlayBooks` when All-Files Access is granted) so downloaded books are real playable files usable by any other audiobook or file app.
- **Shared folder auto-scanner (`SharedFolderSource`):** External audiobook folders dropped into `<SelectedFolder>` are automatically discovered, indexed offline, and playable alongside downloaded books.
- **Docked Mini-Player, Library Filtering & Bookmarks:** Docked Dracula/Alucard mini-player bar above bottom navigation, instant library search/sort/series grouping, dedicated Bookmarks tab with note editing and timestamp jump, download ETA + cellular buffer/full-book badges with one-tap **Pin Full Book**, and shake-to-extend (+10 min) on the sleep timer.

## Unified Sequential Download & Instant Streaming

- **Single Download-to-Folder Pipeline (`AudiobookDownloadManager` + `ProgressiveFileDataSource` + `TorrentDataSource`):**
  - Tapping **Listen** automatically starts downloading sequentially straight into your selected shared folder (`<SelectedFolder>/<Book Title>/`) and shows live progress in the **Downloads** tab—with zero duplicate stream caching (`SimpleCache` removed).
  - Playback starts immediately as bytes land sequentially on disk: BitTorrent streams piece-by-piece via `TorrentDataSource`, while HTTP/HTTPS streams read directly from the growing local file via `ProgressiveFileDataSource` (`vetro-file-stream://`) and fall back seamlessly to `OkHttpDataSource` only for far-forward scrubs.
  - Once completed, files play straight from `file://` in your shared folder with zero network usage and full availability to external apps.
- **Network-aware lookahead:**
  - **Unmetered Wi-Fi (or explicitly pinned Full Book Download):** Sequentially downloads the entire book into your shared folder while you listen.
  - **Cellular / metered:** Keeps a **100 MB** rolling buffer ahead of your current playback position and automatically refills once fewer than **25 MB** remain buffered ahead.

## Building Locally

Requires **JDK 21** and Android SDK (Platform 36).

```bash
JAVA_HOME=/path/to/jdk-21 ./gradlew :core:network:testDebugUnitTest :app:testDebugUnitTest
JAVA_HOME=/path/to/jdk-21 ./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
