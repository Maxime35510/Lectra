# Phase 6 — Google Drive

## Summary

Lectra saves a lecture's files to the phone, to Google Drive, or to both.
Uploads run in the background in the same queue as processing, resume after
an interruption, and are reported with real progress and remaining time. Only
the `drive.file` scope is used. Setup steps for Google Cloud Console are in
[GOOGLE_SETUP.md](GOOGLE_SETUP.md).

## Authorization (Google Identity Services)

- `AuthorizationClient` from `play-services-auth` 22.0.0. No Google sign-in
  page in any WebView, no password, no refresh token on the device; Google
  Play services keeps the grant and returns short-lived access tokens, which
  Lectra never writes or logs.
- **Connect / Add account**: `AuthorizationRequest` with `drive.file` and
  `Prompt.SELECT_ACCOUNT` (Google's account chooser). The authorization
  result does not say which account was chosen, so Lectra asks Drive:
  `GET drive/v3/about?fields=user(displayName,emailAddress)`, which the
  `drive.file` scope allows (`fields` is required). Nothing is created in
  Drive at connection; `My Drive/Lectra` is created at the first upload. If
  Drive ever hides the email, Lectra falls back to the owner of its own
  `Lectra` folder. No extra scope (no email, profile or openid) is requested.
  Validated with two real accounts.
- **Several accounts**: every connected account is listed in Settings; one is
  active. Switching only changes the active account; nothing is revoked.
- **Silent tokens**: `setAccount(Account(email, "com.google"))`. If Google
  needs the user again (grant expired or removed), the job becomes
  *Authentication required* and the user reconnects from Downloads.
- **Disconnect**: `revokeAccess` for that account only, after confirmation.
  Google revokes all of Lectra's access for that user.
- **Folder choice**: Google's **Drive Picker for Android**, opened through the
  same authorization API (`PICKER_OAUTH_TRIGGER`, `PICKER_ALLOW_FOLDER_SELECTION`,
  `PICKER_MIMETYPES` = folders, `setOptOutIncludingGrantedScopes(true)`,
  `Prompt.CONSENT`), available since `play-services-auth` 21.6.0. The chosen
  folder ID comes back in `tokenResponseParams["picked_file_ids"]`. Picking a
  folder grants `drive.file` access to it. Google no longer allows the Picker
  in a WebView, so no API key or web page is involved. In the Picker a tap
  opens a folder; a **long press** selects it, then *Insert*. The Picker
  cannot create folders: the folder must exist in Drive first.
- **Reconnecting** a disconnected account starts fresh: its folder choice
  returns to `My Drive/Lectra`. Jobs created before keep their own folder.

## Destinations and job specification

New lecture offers **My phone**, **Google Drive**, **Phone + Google Drive**
(remembered). When Drive is selected it shows the active account and its
folder, both changeable. A job stores, at creation: destination, Google
account, Drive root folder (chosen folder or the account's `My Drive/Lectra`),
phone folder and the "delete phone copy" choice. Switching account or folder
later never redirects an existing job.

## Drive organisation

```
<root: My Drive/Lectra or the chosen folder>/
  <Module name>/<Recording title>/Video.mp4 · Audio.m4a · Transcript.txt
  Local imports/<File title>/<requested outputs only>
```

- Every Lectra folder and file carries `appProperties`: `lectraKey`
  (`root`, `module:<course ID>`, `recording:<recording ID>`,
  `local-imports`, `job:<job ID>`, `file:<job ID>:<output>`), plus
  `lectraJob` and `lectraOutput` on files. Folders are found by key, not by
  name: two recordings with the same title get two folders, and a retry finds
  the folder it created.
- Names are never overwritten: if a name is taken, Lectra uses
  `Transcript (2).txt`, `Week 1 (2)`. (With `drive.file`, Lectra only sees its
  own files; Drive itself never overwrites on create.)

## Upload

- Drive REST API v3 over HTTPS (`HttpURLConnection`, `org.json`): no Google
  API client library.
- **Resumable uploads** in 8 MiB chunks (a multiple of 256 KiB). The session
  URL and the confirmed offset are saved in the job after every chunk; after
  an interruption Lectra asks Drive where the upload stopped (`Content-Range:
  bytes */size`) and continues. If the session expired, a new one starts.
- **No duplicates**: before uploading a file, Lectra looks for the Drive file
  ID saved in the job, then for a file with the same `lectraJob` and
  `lectraOutput`; if its MD5 and size match, it is reused.
- **Verification**: a file counts as uploaded only when Drive's
  `md5Checksum` and `size` match the local file (MD5 computed while reading
  it).
- **Order**: transcript first, then audio, then video.
- **Errors**: expired token → cleared and renewed once silently, else
  *Authentication required*; full Drive → *Upload failed* ("Google Drive is
  full"); rate limits, server errors and lost connections → exponential
  backoff (2 s … 64 s, 5 attempts), then *Upload interrupted*; deleted
  destination folder → *Upload failed*; Wi-Fi only on a metered network →
  *Waiting for Wi-Fi*.
- **Wi-Fi only** is checked before every chunk. Jobs waiting for Wi-Fi start
  again automatically when Lectra is open and the network becomes unmetered.
- **Separate stages**: processing ends with the files on the phone and
  `processed = true`; the upload is the job's second stage. Retry upload never
  processes the media again (no new Whisper run).
- **Progress and ETA**: bytes confirmed by Drive / total, with the smoothed
  speed measured during the upload, in the app and the notification.

## Downloads and notifications

New statuses: *Uploading*, *Waiting for Wi-Fi*, *Upload interrupted*,
*Authentication required*, *Upload failed*; a finished Drive job shows
*Uploaded*. Menu actions: Retry upload, Reconnect Google Drive, Open Drive
folder, Copy Drive link. When every requested file is saved the notification
says **Your lecture is ready** with **Open folder**, **Copy link** and
**Share TXT**. When the transcript is only on Drive (phone copy deleted),
Share TXT opens Lectra on the transcript, downloads it from Drive and opens
the share sheet. The real Drive folder ID and link are stored in the history.
Lectra never changes sharing permissions: folders and files stay private;
the link only opens for the account owner.

The transcript viewer reads a transcript from Drive when its phone copy was
deleted (download into memory; Share writes a temporary copy to the private
cache and shares it through a `FileProvider` limited to that folder).

## Local deletion

| Destination | Phone copy after a verified upload |
|---|---|
| My phone | Kept (no upload) |
| Phone + Google Drive | **Always kept**, whatever the setting |
| Google Drive | Kept by default; deleted only if *Delete phone copy after upload* was on when the job was created |

Before deleting a phone copy Lectra checks that Drive confirmed the upload,
re-reads the Drive file and compares its MD5 and size once more, and has the
Drive file ID saved in the job. Any failure or doubt keeps the phone copy.
Imported originals are never deleted. Temporary work files (16 kHz WAV) are
deleted after processing, as before.

## Limitations

- Debug APKs built by CI cannot connect to Google (their key changes every
  build); use the release APK or the debug APK installed from the development
  PC.
- In Google Cloud "Testing" status the grant may expire after about 7 days:
  the job then shows *Authentication required*.
- An upload waiting for Wi-Fi resumes when Lectra is open on Wi-Fi (Android
  restricts starting a foreground service from the background).
- Blackboard recordings still cannot be queued (downloads not offered), so
  the Module/Recording tree is ready but only `Local imports` is used today.

## Simulated test environment (debug builds only)

`src/debug` contains `FakeDriveServer` (an in-process Drive REST v3 subset:
folders, appProperties queries, resumable sessions, MD5, quota, injected
connection losses, lost sessions, corrupted uploads) and `DebugDriveHooks`.
The simulation is active only while `files/debug_simulated_drive` exists in
the debug app's private storage (created over ADB). Fictitious accounts use
`@example.test`. Settings, Home and New lecture then say *simulated*.
`src/release` replaces `DebugDriveHooks` with a stub that returns `null`, so
release builds contain no simulation code (checked on the APK: no
`FakeDriveServer`, `SimulatedGoogle`, `debug_simulated_drive` or
`example.test` string).

Scenario switches next to the flag: `debug_sim_auth_expired`,
`debug_sim_quota` (bytes allowed), `debug_sim_drop_chunks` (number of
connection losses). `DriveIntegrationTest` runs the same server on the JVM.

## Validation status

Simulated (unit and integration tests on the JVM, and on the phone with the
debug build in simulation mode): connection and several accounts, account
switch, folder choice, folder tree and duplicates, resumable upload, retries
and interruption, kill during upload and restart, expired authorization,
full Drive, integrity check, Wi-Fi only, local deletion rule, transcript
viewer and Share TXT from Drive, final and error notifications (silent).

Real Google Drive (debug APK signed with the PC debug key, owner's two test
accounts, synthetic files only, 26 November 2026):

| Check | Result |
|---|---|
| Installed APK certificates match the OAuth clients (debug and release SHA-1) | Pass |
| Official Google account choice and `drive.file` consent | Pass |
| Account identified through `about.get` | Pass |
| Second account, switch active account, no revocation of the other | Pass |
| Drive Picker: choose an existing folder (long press, Insert) | Pass |
| Tree `Lectra test/Local imports/<title>/` with `Transcript.txt`, `Audio.m4a`, `Video.mp4` | Pass (checked by the owner in the Drive app: private) |
| Phone + Google Drive keeps phone copies; Google Drive only deletes them after verification | Pass |
| Progress in bytes during upload (ETA shows "calculating" on short uploads) | Pass |
| Final notification: Open folder, Copy link, Share TXT (silent) | Pass |
| Open folder opens the Drive app; Copy link copies a `drive.google.com/drive/folders/` link | Pass |
| Transcript read and shared from Drive after local deletion | Pass |
| App killed during an upload: *Upload interrupted*, retry resumes at the confirmed offset (64 MiB of 92.6 MB) | Pass |
| Disconnect revokes; transcript then asks to reconnect; reconnect asks consent again and works | Pass |
| Existing jobs keep their destination, account and folder after switch, revoke and reconnect | Pass |
| Release APK from CI (stable key): Google connection and an M4A upload to `My Drive/Lectra` | Pass |

Not yet tested on a real Drive: multi-hour
uploads, Wi-Fi-only waiting on mobile data, quota errors, expired grant after
7 days in Testing status.
