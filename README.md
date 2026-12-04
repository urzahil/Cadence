# Cadence

A clean, Material 3 Expressive Android podcast player built with Kotlin, Jetpack Compose, Room, and Media3.

## Features

- **Material 3 Expressive UI**: Uses `MaterialExpressiveTheme` with `MotionScheme.expressive()`, dynamic color (Android 12+), warm terracotta expressive fallback palette, `LinearWavyProgressIndicator`, `ContainedLoadingIndicator`, and spring-morphing play/pause controls.
- **Stream & Offline Downloads**: Stream episodes directly or download locally to app storage for offline playback, with live download progress, cancellation, and storage management.
- **Up Next**: Unplayed episodes of your shows, oldest first. Back-catalogue episodes published more than 30 days before you subscribed stay on the show page unless you start or download them.
- **Background Audio Playback**: Powered by AndroidX Media3 (`ExoPlayer` + `MediaSessionService`) so playback continues with the screen off or app minimized, complete with lock-screen & notification controls and automatic pause on headphone disconnect.
- **Custom gPodder v2 Sync**: Connect to `gpodder.net` or any self-hosted gPodder API v2 server with custom URL and authentication (HTTP Basic + session cookies). Syncs both subscriptions and episode playback progress; the password is encrypted with an Android Keystore key.
- **RSS, Atom & OPML**: Subscribe directly via RSS or Atom feed URL or import/export OPML subscription files (no built-in search).
- **Zero Background OS Jobs**: No `WorkManager`, alarms, or background polling. Feeds and gPodder sync run strictly on app startup and when you pull down to refresh or tap Sync Now.

## Build & Run

Requirements: JDK 17+ and an Android SDK with platform 37 (set `ANDROID_HOME` or `sdk.dir` in `local.properties`).

Run the unit tests and build a debug APK:

```bash
./gradlew testDebugUnitTest assembleDebug
```

On Windows use `gradlew.bat` instead of `./gradlew`. Or open the project in Android Studio and run the `app` configuration.

Room schemas are exported to `app/schemas/`; commit them whenever the database version changes.
