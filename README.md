# BeatDrop 2 for Android

[![Android](https://github.com/laiss3r/beatdrop-2/actions/workflows/android.yml/badge.svg)](https://github.com/laiss3r/beatdrop-2/actions/workflows/android.yml)

A native rebuild of BeatDrop in Kotlin and Jetpack Compose. Android 8.0 or newer. No account, no Google services, no API keys.

## Download

**[Download BeatDrop.apk](https://github.com/laiss3r/beatdrop-2/releases/latest/download/BeatDrop.apk)**, open it on your phone and allow the install when Android asks. All versions are on the [releases page](https://github.com/laiss3r/beatdrop-2/releases).

![Library and synced lyrics](docs/screens.jpg)

## Where the music comes from

| Source | What you get |
|---|---|
| Files on the phone | Full songs: MP3, FLAC, AAC, M4A, WAV, OGG, OPUS |
| Audius | Full songs from independent artists; downloads where the artist allows them |
| Internet Archive netlabels | Full Creative Commons albums, all downloadable |
| Podcasts (publishers' own feeds) | Full episodes, downloadable |
| SomaFM | Live radio |
| Deezer, Apple charts | Mainstream artwork, albums, charts and official 30 second previews |

Mainstream songs play as previews only. Full versions need a licensed service, and the YouTube extraction in the original app was removed on purpose.
To add a licensed source, implement `MusicProvider` in `data/Providers.kt` and list it in `BeatDropApp.kt`.

Lyrics come from LRCLIB, then lyrics.ovh. Lyrics without timing are always marked "Not synced".

## Build

Open the folder in Android Studio, or run (JDK 17, Android SDK 35):

    ./gradlew assembleRelease                  # shrunk with R8, needs about 2 GB of memory
    ./gradlew assembleRelease -PnoMinify=true  # not shrunk

Without a `keystore/` folder the build is signed with your own debug key. To sign it yourself, put a key in `keystore/` and describe it in `keystore/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). That folder is ignored by Git. Never publish it.

## Release a new version

    git tag v2.0.1
    git push origin v2.0.1

GitHub Actions runs the tests, builds and signs the app, opens it on Android 8 and Android 14 emulators, and publishes the release. It uses the repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` and `KEY_ALIAS`.

## Code

- `core/` models, formatting, typo-tolerant matching
- `data/` sources, search and home feed, library database, downloads, scanner, lyrics, backup
- `playback/` engine (queue, gapless, crossfade, autoplay), equalizer, media session service
- `ui/` theme, liquid glass, player, screens

## Tests

    ./gradlew testDebugUnitTest --tests '*EngineTest' --tests '*DataTest'

These run without a network. `LiveServices` needs `LIVE=1`, and `LiveTour` needs `SHOTS=<folder>`; both use the real services.

## License

MIT, see [LICENSE](LICENSE). Fonts and icons: [THIRD_PARTY.md](THIRD_PARTY.md).
