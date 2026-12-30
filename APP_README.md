# Halo (Android)

| Layer | Language | File |
|---|---|---|
| UI | HTML + CSS + JS (WebView) | app/src/main/assets/ |
| App shell and JS bridge | Kotlin | MainActivity.kt |
| Live synth, seek and scrub | Java | AudioEngine.java |
| Track library generation | Python (Chaquopy) | python/tracks.py |

## Run
1. Install Android Studio and Python 3 (Chaquopy needs it on your PATH at build time).
2. File > Open > this folder, let Gradle sync (it creates the wrapper), then Run on a device or emulator.

Fonts load from Google Fonts when online and fall back to Georgia/system fonts offline.
Playback pauses when the app leaves the screen. Add a foreground MediaSession service for background play.

## Your own music
Tap "Add songs from files" under the player and pick audio from your phone (mp3, m4a, flac, wav, ogg, anything Android can decode).
Songs appear under the Files tab; open that tab to remove one. Spin-to-scrub works on them too.
Titles and artists come from the file tags, or from the file name ("Artist - Title.mp3") when tags are missing.

## Google Drive
The same "Add songs" button opens Android's file picker. Tap the menu icon in the picker and choose Drive (needs the Google Drive app).
Files from Drive and other cloud providers are downloaded into the app's own storage when you add them, so they play offline and scrub smoothly.
Removing a song from the Files tab also deletes its downloaded copy.

## Paste a link
Paste a link into the "Paste a song link" box and the song starts playing. It is also saved in the Files tab.
Works with direct audio links (mp3, m4a, ogg, wav, flac), public Google Drive share links, and Dropbox share links.
YouTube, Spotify and similar links are refused: those services do not hand out playable audio files.
Drive links must be shared as "Anyone with the link", and very large Drive files may not stream.

## Background play
Playback runs in PlaybackService (a foreground media service), so music keeps playing with the screen off or after you leave the app.
A notification and the lock screen show previous / play-pause / next. Songs advance on their own when one ends.
Android 13+ asks for notification permission the first time: allow it to see the controls.
Pausing from the notification after you have closed the app ends the session and removes the notification.

## Notification look
The media notification and lock screen show the Halo record as artwork: a vinyl with the song's accent colour on the label.
If an imported song has embedded cover art, that cover is shown on the record label instead.
Android 13+ also shows a seek bar there; dragging it seeks the song.

## Smartwatch
On a small screen (under 300dp wide, or a watch UI mode) the app switches to a watch layout: the record on the left with title, progress and prev/play/next underneath, and a scrolling "Songs" list on the right.
Rotate the crown to scroll the list, tap a song to play it, tap the record to play or pause, tap + to add songs from files or Drive. Spin the record to scrub as before.
The pasted-link box is hidden on the watch because typing on it is awkward. Playback, background play and the notification are the same as on the phone.
The APK includes armeabi-v7a because chips like the Spreadtrum SL8541E often run 32-bit Android.
