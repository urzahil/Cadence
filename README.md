# Cadence

A clean, Material 3 Expressive Android podcast player built with Kotlin, Jetpack Compose, Room, and Media3.

## Features

- **Material 3 Expressive UI**: Uses `MaterialExpressiveTheme` with `MotionScheme.expressive()`, dynamic color (Android 12+), warm terracotta expressive fallback palette, `LinearWavyProgressIndicator`, `ContainedLoadingIndicator`, and spring-morphing play/pause controls.
- **Stream & Offline Downloads**: Stream episodes directly or download locally to app storage for offline playback, with live download progress, cancellation, and storage management.
- **Background Audio Playback**: Powered by AndroidX Media3 (`ExoPlayer` + `MediaSessionService`) so playback continues with the screen off or app minimized, complete with lock-screen & notification controls and automatic pause on headphone disconnect.
- **Custom gPodder v2 Sync**: Connect to `gpodder.net` or any self-hosted gPodder API v2 server with custom URL and authentication (HTTP Basic + session cookies). Syncs both subscriptions and episode playback progress.
- **RSS & OPML**: Subscribe directly via RSS feed URL or import/export OPML subscription files (no built-in search).
- **Zero Background OS Jobs**: No `WorkManager`, alarms, or background polling. Feeds and gPodder sync run strictly on app startup and when you pull down to refresh or tap Sync Now.

## Build & Run

Open `c:\Users\crist\Cadence` in Android Studio (or switch your workspace to `c:\Users\crist\Cadence`) and run:

```powershell
gradle wrapper
.\gradlew.bat testDebugUnitTest assembleDebug
```

Or deploy directly to a connected device/emulator with Android CLI:

```powershell
android run
```
