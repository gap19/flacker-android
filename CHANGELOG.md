# Changelog

All notable changes to FLACker for Android are documented here. Versions follow [Semantic Versioning](https://semver.org/).

## 1.1.0 — 2026-12-22

Parity with FLACker for Linux 1.1.2, high-refresh-rate fluidity, visual stage overhaul, and mobile listening tools.

- **Editorial `Stage`, `Sleeve` & dark-glass panels:** off-thread 128 px pre-blurred backdrop (3 separable 7-tap box blur passes, zero GPU blur cost per frame, identical look from Android 8.1+ onward), intrinsic cover aspect ratios, `1 dp` hairline edge borders, resting `-3°` tilted sleeve on the Featured strip, subtle press lift, and light-on-dark glass panels on both Light and Dark themes (fixing status bar and text contrast on Light theme).
- **120–144 Hz transitions and motion:** `SharedTransitionLayout` cover glides between the album grid / Featured strip / mini player / Now playing and Album page, animated repertoire reveal, predictive back enabled, stable occurrence keys with `animateItem()` sliding rows in the Queue, and `tabular-nums` alignment for clocks and track numbers.
- **Zero idle polling & faster pipeline:** `Timeline`, `MiniPlayer`, and the 15 s position checkpoint stop waking when paused; audio-only Media3 pipeline (`MediaCodecAudioRenderer` + `FlacExtractor` + dynamic scheduling + burst PCM buffering, shrinking the release APK to 2.7 MiB); two-lane prioritized `ArtCache` with O(1) thumbnail seeding on frame 0, content-hash deduplication (skipping redundant crossfades within an album), external cover caching by image file, transition-aware background warming, streaming bounded gallery decode, skipping SAF opens when no embedded cover/lyrics tag exists, debounced search, throttled scan progress, precomputed lowercase search/sort keys, cached `FilterCatalog`, thread-safe cached `SettingsStore`, binary `library.bin` and `queue.bin` (with transparent legacy JSON fallback), and lightweight `MediaItem` extras backed by an in-process registry.
- **Feature parity & mobile listening tools:** saved local M3U8 playlists (play, append, delete with Undo, import/export), optional local listening history (`Recently played`, off by default, 30 s / half-track threshold, capped at 500 listens), structured editorial `Edition details` sheet with clipboard copy, Undo snackbar on queue removal, manual `Next` advances during `Repeat One`, consistent filters and active summary chip across Albums / Artists / Tracks, `Cover size` & `Lyrics width` preferences, in-lyrics search with match counter, full `GalleryScreen` (embedded cover, semantic categories, bottom thumbnail strip, remembered page per album, `album.txt`/`album.json` notes, native `ImageDecoder` EXIF-aware booklet rendering, focal-point animated double-tap zoom), optional zero-copy `StereoMeter` (Peak + RMS with 600 ms peak-hold) and active output route in `NowScreen → Audio`, `FocusScreen` favorite / sleep timer / lyrics & queue toggle, `Sleep timer` (End of album, End of track, 15–90 min with 6 s fade-out), discreet touch `FastScroller`, album long-press quick menu, swipeable floating `MiniPlayer`, notification/lock-screen favorite button, clean playback stop and service shutdown when swiped closed from the app switcher (while keeping normal background/screen-off playback), `Read warnings` sheet, external `.flac`/`.m3u`/`.m3u8` opening (`ACTION_VIEW`), tablet/foldable `NavigationRail`, and hardware keyboard shortcuts.

## 1.0.0 — 2026-10-01

First public release.

- Read-only library from folders chosen with the Android folder picker, read once on setup; the saved shelf then opens instantly, with no empty screen. Refresh library reads only new files, reusing unchanged album folders and checking folders in parallel. Optional refresh on app start (off by default, never when returning to the app) and a full re-read in Preferences.
- Albums, artists, tracks and favorites with search, filters, sorting and whole-album shuffle.
- Album order from `playlist.m3u8`, separate editions, multi-disc folders.
- Background playback with Media3: media notification, lock screen and headset controls, gapless queue, repeat, shuffle from the chosen track, play next, ReplayGain with peak protection.
- Now playing with lyrics, queue and audio tabs; Focus Mode; booklet viewer with zoom.
- Reads ID3-prefixed FLAC files and covers stored as a non-front embedded picture.
- Unplayable files are skipped with a notice; queue and position restored after restarts; atomic state files.
- Landscape navigation rail, large text support, dark, light and system themes.
- Requires Android 8.1 or newer.
