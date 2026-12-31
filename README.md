# Minimal Music

A small, private, native Android music player built with Kotlin, Jetpack Compose and AndroidX Media3.

It does three things:

- Search and play music from YouTube Music through [InnerTubeX](https://github.com/MetrolistGroup/innertubex).
- Play music from a local folder chosen with Android's Storage Access Framework.
- Keep settings and a lightweight local music index.

## Privacy and storage

The app does not create accounts, keep listening history, store search history, manage favourites or playlists, run analytics, or send telemetry.

Only the following is persisted:

- The selected local music folder and the small Room index of its audio files.
- The selected download destination.
- Essential app preferences.

YouTube search results, suggestions, stream URLs, queue items and artwork exist only in memory. Artwork uses a bounded in-memory cache. Playback buffers are kept in memory.

YouTube downloading is intentionally not implemented. Downloading would bypass YouTube's access controls and is not offered. The download destination setting is present for authorized downloads where a source permits them.

## Architecture

- `data/youtube` — InnerTubeX search, suggestions, stream resolution and watch-queue continuation.
- `data/local` — Room index, SAF recursive scanner and local metadata extraction.
- `playback` — a single Media3 ExoPlayer engine inside a `MediaSessionService`, plus direct, HLS and SABR data sources.
- `ui` — Compose UI with two swipeable pages (YouTube and Local Music), a mini-player, now-playing screen and compact settings.
- `data/SettingsRepository` — DataStore preferences.

## Build

The project builds in GitHub Actions using JDK 21 and Android SDK 37. Push to `main` or run the **Build APK** workflow manually; the debug APK is uploaded as an artifact.

Local build:

```bash
./gradlew :app:assembleDebug
```

## License

This project is licensed under the GNU General Public License v3.0 because it uses InnerTubeX, which is licensed under GPL-3.0. See [LICENSE](LICENSE). Any distributed build must remain GPL-3.0 compliant and make the corresponding source available.
