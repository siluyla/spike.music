# NodeLink Spike

An Android music client for self-hosted NodeLink servers. It searches a server catalog, streams tracks through Media3, and keeps likes, playlists, and listening history on the device.

## Requirements

- JDK 17
- Android SDK Platform 37 and a compatible Android build-tools installation
- A NodeLink server exposing `/v4/info`, `/v4/loadtracks`, and `/v4/loadstream`

The app supports Android 8.0 (API 26) and newer. Set `ANDROID_HOME` or `ANDROID_SDK_ROOT` to your SDK directory. For this workspace:

```bash
export ANDROID_HOME=/home/codespace/Android/Sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
```

## Build and Verify

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleRelease
./gradlew :app:bundleRelease
```

On a connected emulator or device, run Room and UI instrumentation tests with `./gradlew :app:connectedDebugAndroidTest`. The Library screen's Recently played section includes a confirmed **Clear listening history** action; likes and playlists are preserved.

Install a debug build on a connected device with `./gradlew :app:installDebug`. Local release builds are unsigned unless `SPIKE_KEYSTORE_PATH`, `SPIKE_KEYSTORE_PASSWORD`, `SPIKE_KEY_ALIAS`, and `SPIKE_KEY_PASSWORD` are configured in the environment. Never commit a signing key or use the Android debug key for releases.

The `ci.yml` workflow runs unit tests, Android lint, Kotlin compilation, debug assembly, and emulator instrumentation tests on pushes and pull requests, and publishes test reports. The `vi.yml` workflow additionally runs debug and release lint. To publish a signed APK, push a `vMAJOR.MINOR.PATCH` tag such as `v0.9.0`. Add these repository Actions secrets first: `SPIKE_KEYSTORE_BASE64`, `SPIKE_KEYSTORE_PASSWORD`, `SPIKE_KEY_ALIAS`, and `SPIKE_KEY_PASSWORD`. The checked-in `.env.example` lists the secret names; keep any populated `.env` local and private. The release workflow sets the app `versionName` from the tag (without its leading `v`) and derives Android's `versionCode` from its numeric components, then attaches the verified APK and SHA-256 checksum to the GitHub Release.

## Project Layout

```text
app/src/main/java/dev/lsm/spike/
  core/          Session state and shared formatting
  data/          NodeLink API, Room library, and server credentials
  playback/      MediaSession service and playback UI state
  ui/components/ Shared Compose components and icons
  ui/screens/    Home, search, library, player, and server screens
  ui/theme/      Color, shape, and typography system
  MainActivity.kt Application entry point and navigation
```

## Server Security

Server passwords are encrypted at rest with AES-GCM using a key held by Android Keystore. HTTPS is recommended. HTTP remains available for self-hosted servers on a trusted local network; Android cleartext access is enabled because server addresses are user-configurable. HTTP does not protect credentials or audio traffic from other devices on that network, so do not use it over public or untrusted networks.

## Data

Likes, playlists, and playback history are stored locally in the app's Room database. Server passwords are stored separately in encrypted form. Clearing app storage removes this local data.

## License

Apache License 2.0. Copyright 2026 SiLuyla Development. See [LICENSE](./LICENSE).