# YT Music Base

Bare-bones Android app (Kotlin, Jetpack Compose, Material 3) that searches YouTube Music songs and plays
the audio through [InnerTubeX](https://github.com/MetrolistGroup/innertubex) `v0.14.0` and Media3 ExoPlayer.

## Build and install

Requirements: JDK 17 or newer, Android SDK with platform 37 and recent build-tools (Android Studio
installs both), and internet access for Gradle, Google Maven, Maven Central and JitPack.

```bash
# 1. Point Gradle at your SDK (skip if ANDROID_HOME is set, or you opened the project in Android Studio)
echo "sdk.dir=$HOME/Android/Sdk" > local.properties      # macOS: $HOME/Library/Android/sdk

# 2. Build the debug APK
./gradlew assembleDebug                                    # Windows: gradlew.bat assembleDebug
#    -> app/build/outputs/apk/debug/app-debug.apk

# 3a. Install on a connected device / running emulator (USB debugging on)
adb install -r app/build/outputs/apk/debug/app-debug.apk
# 3b. ...or build and install in one go
./gradlew installDebug
```

The first build is slow: it downloads Gradle 9.9.3, the Android Gradle Plugin and JitPack builds
`innertubex` and `quackjs` on first request (a JitPack 404/timeout on the very first try is normal;
just run the command again after a minute). On a slow connection the Gradle download can hit the 10 s
`networkTimeout` in `gradle/wrapper/gradle-wrapper.properties`; raise it (e.g. to `60000`) if it does.

## How it fits together

| Piece | File | Job |
|---|---|---|
| Shared InnerTubeX stack | `data/AppContainer.kt` | One `HttpClient` -> one `InnerTube` -> cipher service (hosted QuackJS) -> `InnerTubeExtractor`. `prewarm()` runs at app start; `close()` closes `InnerTube`, then the client. |
| Stream cache | `data/StreamRepository.kt` | `extractor.extract(...)` with audio-only hints, cached until shortly before expiry. |
| URL resolution | `playback/StreamResolver.kt` | Media3 `ResolvingDataSource` resolver: swaps the placeholder item URI for the signed URL and applies the stream's headers. |
| Range chunking | `playback/ChunkedRangeDataSource.kt` | Reads in bounded `Range` chunks when InnerTubeX flags the stream `requireBoundedRange`/`useRangeChunks`. |
| Player + notification | `playback/PlaybackService.kt` | `MediaSessionService` owning ExoPlayer. |
| UI | `ui/MainScreen.kt`, `ui/MainViewModel.kt` | Search field, results list, mini-player. The ViewModel talks to the service through a `MediaController`. |

## Behaviors worth knowing

- **Transports:** extraction is limited to what plain Media3 progressive playback handles (direct URLs, with
  bounded-range reads when required). HLS and SABR are switched off in `StreamRepository.HINTS`. Tracks that
  YouTube only serves via SABR will show "No playable audio stream" in the mini-player. That is the first thing
  to extend if you hit it (needs a SABR-aware `DataSource` built on InnerTubeX's `SabrAudioStream`).
- **No secrets in logs or UI:** the app never logs an `ExtractedStream`, signed URLs, headers or PO tokens, the
  resolver reports a constant URI to ExoPlayer, and every error shown on screen is passed through a URL scrubber.
- **No PO-token provider** is installed (`TokenProvider` is host-owned in InnerTubeX), so clients that require
  one are skipped by the extractor's fallback logic.
- **Errors you can see:** a failed search shows the error where the list would be; a failed stream or playback
  error shows under the seek bar. Pressing Play again after an error re-runs extraction.
- Versions are pinned to what InnerTubeX v0.14.0 itself builds with (Kotlin 2.5.0, AGP 9.5.3, Ktor 3.6.2,
  coroutines 1.11.0, Gradle 9.9.3). InnerTubeX is a `0.x` library: check its CHANGELOG before upgrading.

InnerTubeX is GPL-3.0 licensed; that applies to apps that link it. It is independent of YouTube/Google, and you
are responsible for complying with their terms.

## Modules (music sources)

Settings (gear icon) > Modules lets you switch sources on/off and test them.

- **Subsonic / Navidrome**: base URL, username, password. Streams the original file (`format=raw`), so FLAC stays FLAC; seeking uses HTTP Range.
- **Local files**: audio indexed by MediaStore (needs audio permission).
- **YouTube Music**: built in, always on, and the automatic fallback: if a module can't resolve a track, the same song is looked up on YouTube Music.
- **Test module** runs separate *Search* and *Stream* checks (the stream check probes the first result and reports HTTP status, content-type, range support and sniffed format).

Add a source by implementing `AudioSourceModule` (`searchTracks`, `resolveStream`, `testConnection`) and registering it in `ModuleRegistry`.

Notes: cleartext HTTP is allowed so LAN servers work; the Subsonic password is stored unencrypted in app-private SharedPreferences.
