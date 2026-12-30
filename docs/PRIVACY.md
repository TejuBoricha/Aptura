# Privacy

Aptura is an offline video player. It does not collect, transmit or sell personal data. There is no analytics SDK, no advertising SDK, no account system and no crash-reporting service.

## The short version

- The app does not request `android.permission.INTERNET`. It cannot open a network connection.
- Nothing is uploaded. There is no server to upload to.
- Library data, playback progress, bookmarks and settings stay in the app's private storage on your device.
- Android backup is disabled for Aptura (`android:allowBackup="false"`), so that data is not copied to a cloud backup.
- Diagnostics are local. They leave the device only when you explicitly export or share them.

## Permissions

| Permission | Why |
|---|---|
| `READ_MEDIA_VIDEO` (Android 13+) | Read videos already indexed by Android's MediaStore. |
| `READ_MEDIA_VISUAL_USER_SELECTED` (Android 14+) | Let you pick specific videos instead of granting access to the entire library. |
| `READ_EXTERNAL_STORAGE` (Android 12 and lower) | The same access on older releases. |
| `FOREGROUND_SERVICE` | Keep playback alive while the app is in the background. |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Declare the foreground service type required by Android 14+. |
| `WAKE_LOCK` | Keep the device awake while a video plays and while the library scan runs. Added by the playback and background-work libraries. |
| `RECEIVE_BOOT_COMPLETED` | Let the background-work library (WorkManager) reschedule the library scan after a restart. Added by that library. |
| `ACCESS_NETWORK_STATE` | Added by the background-work library so it can check whether a network exists. It can only see whether one exists; it does not allow a connection. Aptura has no network features. |

The release build also holds one permission only Aptura itself can use (`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, added by AndroidX). It grants nothing to other apps.

Aptura does **not** request:

- `android.permission.INTERNET`
- `android.permission.MANAGE_EXTERNAL_STORAGE`
- `android.permission.POST_NOTIFICATIONS` (the media session is exempt)
- location, contacts, camera, microphone, calendar or phone state

Folder access outside MediaStore is granted one tree at a time through the system folder picker (Storage Access Framework). The app stores the URI permission you granted; it does not browse the rest of the file system.

## Data stored on the device

| Data | Where | Why |
|---|---|---|
| Video index (URI, title, size, duration, folder, format) | Room database in app-private storage | Show the library without rescanning every launch |
| Playback position, completion, last played | Room database | Resume and "Continue watching" |
| Title and progress of the last video, in the home screen widget (only if you add it, and only while Screen security is off) | Android's home screen | "Continue watching" in one tap |
| Bookmarks | Room database | Jump back to marked moments |
| Playlists you make or import | Room database | Play your own lists |
| Favorites, hidden videos and changes you make for one video (speed, shape, picture, sound timing) | Room database and Preferences DataStore | Keep your choices for each video |
| Audio and subtitle languages chosen in a folder | Preferences DataStore | Start the next episode in the same languages |
| The last playback queue | A private file, deleted with the watch history | Bring the queue back after a restart |
| Preferences (theme, speed, subtitle style, decoder, SAF folders) | Preferences DataStore | Remember your choices |
| Diagnostics events and crash reports | App-private `files/diagnostics` | Help you describe a bug without a telemetry service |
| Thumbnail cache | App cache directory | Avoid re-decoding frames |

Deleting the app removes all of it. Android backup is off, so a reinstall starts clean.

## Diagnostics

Aptura records a bounded set of local events with codes such as "scan started" or "playback failed", plus the exception class for failures. It does not record video titles, file names or exception messages, because those can contain what you watch. As a second line of defence, `RedactionEngine` removes the following before anything is stored or exported:

- storage paths (`/storage/...`, `/sdcard/...`, `/mnt/...`, `/data/...`), together with the rest of the line they are on, since file names contain spaces;
- `content://` and `file://` addresses, and percent-encoded paths and document ids (`primary:...`);
- file names, unless you explicitly choose to include them (a known extension such as `.mp4` is kept, because it helps diagnose a failure);
- email addresses;
- IPv4 and IPv6 addresses.

When in doubt it removes too much rather than too little. Settings shows an in-app preview of the redacted Markdown report so you can inspect every line before choosing to copy or share it.

Settings has **Export diagnostics** and **Delete diagnostic data**. Export creates a redacted Markdown report, previews it in-app, and only hands it to the share sheet when you tap Share. Delete clears the in-memory buffer and the on-device files immediately. There is no hidden copy and no automatic upload.

## When data leaves the app

Only when you initiate it:

- **Share** a video: Android's share sheet receives the content URI and the app you pick reads it.
- **Open with** another player: the same hand-off.
- **Search subtitles on the web**: Aptura opens your browser with a search query. The query is built from the title; the browser and search engine apply their own policies. Aptura itself does not make the request.
- **Export diagnostics**: after you review the in-app preview, the redacted report goes to the share target you choose.
- **Help & feedback**: opens your email app with a draft addressed to the developer containing the app version, Android version, and device model; Aptura never sends email itself.
- **Export a playlist**: writes an M3U file with the names, lengths and file paths of its videos to a location you choose. Hidden videos are left out.
- **Export backup**: writes a local JSON backup of settings, watch progress, bookmarks and playlists to a file location you choose via Android's Storage Access Framework.

## Children

Aptura has no accounts, ads, purchases or social features, and collects no personal data. It is suitable for general audiences.

## Changes

If a future version changes any of this, the change must be visible in the manifest, the dependency graph and this document. The zero-network invariant is enforced by tests and by the release build, so it cannot change silently.

Questions or corrections: write to tejasboricha225@gmail.com, open an issue or use the private reporting route in [SECURITY.md](../SECURITY.md).
