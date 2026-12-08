# AudPlayBooks

A standalone, audiobooks-only Android player extracted from [Phnem/Vetro](https://github.com/Phnem/Vetro), stripped of all anime/movie/TV/manga/sync/Whisper components and upgraded with disk stream caching, speech-tuned buffering, Voice Boost DSP, per-book playback speed, and improved torrent/server streaming.

## Attribution & License

AudPlayBooks is derived from **[Vetro](https://github.com/Phnem/Vetro)** (`Copyright (c) 2026 Ievg`), licensed under the **MIT License**.
The original MIT copyright notice and permission notice are preserved in [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).

## Audiobook Sources

- **Self-hosted libraries:** Audiobookshelf (with chapter metadata and progress sync) & Subsonic / OpenSubsonic (Navidrome, Airsonic, Gonic)
- **Public domain & English web sources:** Internet Archive (LibriVox & Audio Books & Poetry), RealAudiobooks, and `ipaudio` sites
- **Russian web sources:** Aknigi24, Yakniga, Audiokniga.one, Izib, Knigavuhe, Baza-Knig, Slushat-Knigi, Audioknigi.fun
- **BitTorrent streaming:** `libtorrent4j` (`Rutor`, `Audioboo`, `AudioBookBay`, `PirateBay`)
- **Local device folders:** Storage Access Framework (`content://`) audio folders (`.mp3`, `.m4b`, `.m4a`, etc.)

## Streaming & Playback Architecture

- **Lazy URI resolution + 512 MB LRU disk cache:** Tracks use stable `vetro-audio://track/<variant>/<index>` URIs resolved just-in-time via `ResolvingDataSource` + `ManifestResolver`. HTTP/HTTPS streams share Koin's `OkHttpClient` pool via `OkHttpDataSource` and cache chunks in Media3 `SimpleCache` keyed by the stable `vetro-audio://` URI so cached audio survives expiring signed URLs.
- **Speech-tuned buffering & DSP:** Custom `DefaultLoadControl` buffers 2–5 minutes ahead with fast 1.5s playback start, multi-level silence skipping (`LeveledSilenceChain`), toggleable **Voice Boost** (`LoudnessEnhancer`), **per-book speed memory**, 2s PCM buffer for Bluetooth A2DP stability, and `PlaybackStallDetector` / `AudioFeedWatchdog` auto-recovery.
- **Smart mirror failover:** `ManifestResolver.prefetchIfExpiringSoon()` refreshes expiring playlists before track boundaries, and `NarrationChain` deprioritizes mirrors sharing a failed `infrastructureGroup`.
- **Event-driven BitTorrent streaming:** `TorrentDataSource` waits on `PIECE_FINISHED` alerts instead of sleep-polling, prioritizes tail pieces on `.m4b`/`.m4a` files for `moov`/chapter tables, and enforces a 2 GB LRU torrent storage quota.
- **Audiobookshelf sync:** Playback progress is synced back via `PATCH /api/me/progress/<itemId>`.

## Building Locally

Requires **JDK 21** and Android SDK (Platform 36).

```bash
JAVA_HOME=/path/to/jdk-21 ./gradlew :core:network:testDebugUnitTest :app:testDebugUnitTest
JAVA_HOME=/path/to/jdk-21 ./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
