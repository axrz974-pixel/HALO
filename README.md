<p align="center">
  <img src="logo.png" width="120" alt="Halo logo: a vinyl record with a pink label and a tonearm">
</p>

<h1 align="center">Halo</h1>

<p align="center">
  A vinyl-style music player for Android, with a layout for smartwatches.<br>
  Play your own songs, import from Google Drive, or paste a link.
</p>

<p align="center">
  <a href="https://github.com/axrz974-pixel/HALO/releases/latest/download/Halo.apk"><b>⬇ Download the latest Halo (Android APK)</b></a><br>
  <a href="https://github.com/axrz974-pixel/HALO/actions/workflows/build.yml"><img src="https://github.com/axrz974-pixel/HALO/actions/workflows/build.yml/badge.svg" alt="Build status"></a>
  <a href="https://github.com/axrz974-pixel/HALO/releases/latest"><img src="https://img.shields.io/github/v/release/axrz974-pixel/HALO?label=latest%20build" alt="Latest release"></a>
</p>

---

## Install

1. On your Android phone, open the **[direct download link](https://github.com/axrz974-pixel/HALO/releases/latest/download/Halo.apk)** (or the [Releases page](https://github.com/axrz974-pixel/HALO/releases/latest)).
2. Open the downloaded `Halo.apk`. If Android asks, allow installing from this source (your browser or file manager).
3. Open Halo. On Android 13 and newer, allow notifications the first time, so you can see the playback controls.

The download always points to the newest build: every change pushed to `main` is built automatically and replaces the release.

> **Note:** this APK is signed with a debug key, not a Play Store key. Android will ask for permission to install it, and it can't be updated from the Play Store.

Requires Android 7.0 (API 24) or newer. The APK includes 32-bit and 64-bit ARM and x86 builds, so it also installs on older 32-bit phones.

## What it does

- **Record-player interface.** A spinning vinyl with a tonearm, an accent colour per song and a live visualiser. Spin the record to scrub through the song.
- **Eight built-in tracks.** Generated on your device (synth, house, lo-fi and ambient), so there is something to play right away and nothing to download.
- **Your own music.** Tap *Add songs from files* and pick audio from your phone: mp3, m4a, flac, wav, ogg, or anything Android can decode. Titles and artists come from the file tags, or from the file name (`Artist - Title.mp3`).
- **Google Drive and other cloud storage.** The same picker opens Drive (needs the Google Drive app). Files are copied into the app's own storage, so they play offline. Removing a song removes its copy.
- **Paste a link.** Direct audio links (mp3, m4a, ogg, wav, flac), public Google Drive share links and Dropbox share links. The song is saved to your library.
- **Background play.** Music keeps playing with the screen off. A notification and the lock screen show previous / play-pause / next, the Halo record as artwork and, on Android 13+, a seek bar. If a song has embedded cover art, the cover is cut into a circle and fills the whole record; black letterbox bars are trimmed first, so video thumbnails don't show as a rectangle. The notification card shows a wide version with the record on the right over a random wallpaper (never the same one twice in a row); you can replace the wallpapers in `app/src/main/assets/bg/`. While a song plays and the screen is on, the record in the notification turns (about one turn every 12 seconds). Android can't animate notifications, so the app swaps the artwork twice a second; Android 12 and older show a still record.

## Smartwatch

On a small screen (under 300dp wide, or a small physical screen) or a watch UI mode, Halo switches to a watch layout: the record with the title, progress and controls on the left, and a scrolling **Songs** list on the right.

- Rotate the crown to scroll the list.
- Tap a song to play it, tap the record to play or pause, tap **+** to add songs.
- **Switch layouts by hand:** hold your finger still on the record for 5 seconds (a ring fills around it) to switch to the watch layout, and again to switch back. In the watch layout you can also hold the *Songs* title for 2 seconds. The choice is remembered, and a short hint appears after you switch. Turning the record still scrubs the song. Text selection and the long-press menu are turned off (except in the link and search boxes) so a long press is never taken as "select text".
- The link box is hidden on the watch, because typing there is awkward.

Playback, background play and the notification are the same as on the phone. It is the same app with a different layout, not a separate Wear OS app. On a paired Wear OS watch, the phone's media notification also gives watch media controls, but this has not been tested.

## Not supported

- YouTube, Spotify and similar links: those services do not hand out playable audio files.
- Very large Google Drive files may not stream from a pasted link; add them with the file picker instead.
- Fonts load from Google Fonts when online and fall back to system fonts offline.

## How it is built

| Layer | Language | Where |
|---|---|---|
| Interface | HTML, CSS and JavaScript in a WebView | `app/src/main/assets/` |
| App shell and bridge | Kotlin | `MainActivity.kt` |
| Background playback and notification | Kotlin | `PlaybackService.kt` |
| Live synth, seek and scrub | Java | `AudioEngine.java` |
| Built-in track library and link handling | Python ([Chaquopy](https://chaquo.com/chaquopy/)) | `app/src/main/python/tracks.py` |

## Status

Halo is a hobby project under active development. The build is checked by the automatic build workflow; the app has been installed on a phone, but the smartwatch layout has not been verified on a real watch.

## License

No license has been chosen yet, so all rights are reserved by the repository owner.
