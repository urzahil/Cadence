# Cadence

A clean, Material 3 Expressive Android podcast player built with Kotlin, Jetpack Compose, Room, and Media3.

## Features

- **Material 3 Expressive UI**: Uses `MaterialExpressiveTheme` with `MotionScheme.expressive()`, dynamic color (Android 12+), warm terracotta expressive fallback palette, `LinearWavyProgressIndicator`, `ContainedLoadingIndicator`, and spring-morphing play/pause controls.
- **Stream & Offline Downloads**: Stream episodes directly or download locally to app storage for offline playback.
- **Up Next**: Unplayed episodes of your shows, oldest first. Drag the handle on an episode to put them in your own order (TalkBack users get Move up / Move down actions); newly published episodes join after the ones you placed, and the sort button puts the list back to oldest first. Back-catalogue episodes published more than 30 days before you subscribed stay on the show page unless you start or download them.
- **Auto-play**: When an episode ends, the next one in Up Next starts by itself. Turn it off in Settings → Playback.
- **Progress Times**: Wherever a progress bar is shown — Up Next, a show's episodes, an episode page, the Now Playing sheet — the elapsed time sits on the left and the episode's full length on the right. Switch the right-hand one to the time left in Settings → Playback.
- **Background Audio Playback**: Powered by AndroidX Media3 (`ExoPlayer` + `MediaSessionService`) so playback continues with the screen off or app minimized, complete with lock-screen & notification controls and automatic pause on headphone disconnect.
- **Android Auto**: Cadence shows up as a media app in Android Auto with two tabs: Up Next and Podcasts (a list of your shows, each leading to its episodes). Each episode shows how much of it you've heard, and Up Next marks the downloaded ones. Picking an episode resumes it where you left off with Up Next queued behind it, and progress, played state and gPodder sync are kept exactly as when you listen in the app. The skip back and forward buttons use the intervals set in the app, with next episode as an extra button. "Hey Google, play Cadence" starts the top of Up Next; naming a show plays its next episode.
- **Custom gPodder v2 Sync**: Connect to `gpodder.net` or any self-hosted gPodder API v2 server with custom URL and authentication (HTTP Basic + session cookies). Syncs both subscriptions and episode playback progress; progress is also uploaded a few seconds after you pause, finish an episode or mark episodes played, without waiting for the next sync.
- **RSS, Atom & OPML**: Subscribe directly via RSS or Atom feed URL or import/export OPML subscription files.
- **Refresh When You Need It**: Feeds and gPodder sync run on app startup, when you return to the app (at most every 15 minutes), and when you pull down to refresh or tap Sync Now.
- **Daily Background Refresh**: One `WorkManager` job a day at a time you choose (07:00 by default), optionally only on unmetered networks (such as Wi-Fi) or while charging. Android may run it later than the chosen time to save battery. Turn it off in Settings and the app does no background work at all; there are no alarms or polling.

## License

Released under the [GNU General Public License v3.0](LICENSE).
