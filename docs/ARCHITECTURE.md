# Lectra architecture

Status legend: **Verified** = confirmed from official documentation or by
inspecting the library itself; **To validate** = assumption that a later
phase must prove on the owner's phone.

## Overview

Single Android application module (`:app`), Kotlin + Jetpack Compose +
Material 3, organised by feature under `com.lectra.app`:

| Package | Purpose | Phase |
|---|---|---|
| `model` | Plain data: modes, outputs, destinations, later job specs | 1 |
| `web` | Blackboard URL policy; later WebView session and host allowlist | 1–2 |
| `ui` | Compose screens, theme, shared components | 1 |
| `detection` | Provider detection behind a `MediaDetector` interface | 3 |
| `acquisition` | Authorized source discovery (`SourceDiscovery`, `DownloadRoute`, per-route host policy; institution rules, personal-use confirmations and player source in 7.6) separate from resumable verified downloads; captions (debug-only simulated provider in src/debug) | 7.2, 7.5, 7.6 |
| `media` | Audio remux, PCM decode, resampling (platform APIs) | 4–5 |
| `transcription` | whisper.cpp (JNI), model manager, chunking, TXT writer | 5 |
| `drive` | Google authorization, Drive REST v3, resumable upload | 6 |
| `work` | Job execution, checkpoints, notifications | 7–8 |
| `storage`, `settings`, `util` | MediaStore output, DataStore, sanitising | as needed |
| `institution` | Institution profiles, registry, Institution Manager, migration, Settings actions (docs/MULTI_INSTITUTION.md) | 10 |
| `detection` | `VideoProviders`: one adapter per video provider (Collaborate only; Panopto, Kaltura, Microsoft Stream planned) | 10 |
| `liveclass` | Join class: class-link validation, module ↔ Blackboard course suggestion, next class, verifiable statuses, join target ([PHASE_V1.md](PHASE_V1.md)) | v1 |
| `notifications` | Notification categories and settings, Notification Center (deduplicated, on the phone), class reminders and new-recording checks with WorkManager ([PHASE_V1.md](PHASE_V1.md)) | v1 |
| `calendar` | Intelligent calendar: document extraction (own PDF text extractor), layout and table recognition, timetable parsers (PSB first), normalization, validation, duplicate and update detection, import revisions, JSON storage per institution and account ([CALENDAR.md](CALENDAR.md)) | 8 (milestone 1) |

Packages are created only when their phase needs them.

## Multi-institution support (Phase 10, brought forward on 29 November 2026)

Every Blackboard-dependent component is resolved from an `Institution`
(Learn host, sign-in hosts, Collaborate regions, Learn platform), never from
a constant. Each institution has its own WebView profile (AndroidX WebKit
`MULTI_PROFILE`: separate cookies, storage and cache), its own catalog folder
and its own navigation allowlist; a job runs with its own institution. Without
profile support, one institution stays signed in at a time. Details and the
comparison of the isolation options: [MULTI_INSTITUTION.md](MULTI_INSTITUTION.md).
The Phase 1 to 7 decisions below that name PSB's hosts describe the reference
institution's profile (`KnownInstitutions.PSB_ACADEMY`).

## Phase 1 decisions

- **No permissions.** The manifest declares none; not even `INTERNET`.
  (AndroidX adds its own signature-level `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`,
  which grants nothing to other apps.)
- **Two screens without a navigation library.** A saved boolean switches
  between Main and Settings; `BackHandler` handles back.
- **State in a `ViewModel` exposing `StateFlow<MainUiState>`.** Pure Kotlin
  logic (`BlackboardUrl`, `MainUiState`) is unit-tested on the JVM.
- **Untrusted input.** Typed and shared links are length-bounded and must be
  https links on `psbacademyedu.blackboard.com` or `au.bbcollab.com` exactly:
  no other scheme, subdomain, user-info or custom port. Collaborate links are
  reduced to their recording ID (see below).
- **Debug and release identities.** Release: `com.lectra.app`, signed with the
  stable key. Debug: `com.lectra.app.debug`, labelled "Lectra Debug", signed
  with a throwaway key. The two can be installed side by side.
- **Fixed brand colour scheme** instead of wallpaper dynamic colour, so the
  app looks consistent; light/dark follows the system.
- **Backups disabled** (`allowBackup=false`, empty extraction rules) because
  later phases store session cookies and tokens.

## Google account switching (architecture correction 1)

**Verified** by inspecting `com.google.android.gms:play-services-auth:22.0.0`:
`AuthorizationRequest.Builder` exposes `setAccount(android.accounts.Account)`
and `setPrompt(int)`, with `AuthorizationRequest.Prompt.SELECT_ACCOUNT`,
`CONSENT` and `NOT_SET`. `AuthorizationClient` exposes `authorize()`,
`revokeAccess()` and `clearToken()`. `AuthorizationResult` exposes
`getAccessToken()`, `getGrantedScopes()`, `hasResolution()`,
`getPendingIntent()` and `toGoogleSignInAccount()`.

**Implemented in Phase 6** (details in docs/PHASE_6.md):

- **Connect / Add account:** `authorize()` with scope `drive.file` and
  `setPrompt(SELECT_ACCOUNT)`. Other accounts' grants are left untouched.
  The authorization result does **not** identify the account (Google's guide
  says so), so Lectra asks Drive: `about.get?fields=user(displayName,emailAddress)`,
  which accepts `drive.file`. Nothing is created at connection. Only if Drive
  hides the email does Lectra fall back to the owner of its `Lectra` folder.
  No extra scope is requested.
- **Silent token for a job:** `authorize()` with `setAccount(job.account)` and
  no prompt. If `hasResolution()` is true, the job becomes *Authentication
  required*; it never falls back to a different account.
- **Disconnect (explicit user action only):** `revokeAccess()` for that
  account, then it is removed from Lectra. Jobs bound to it are blocked, not
  redirected.
- `clearToken()` discards a token the Drive API rejected (401) before one
  silent retry.
- **Drive Picker:** native, through the same API (`PICKER_OAUTH_TRIGGER`,
  folder selection), since `play-services-auth` 21.6.0.

## Background processing (architecture correction 2)

**Verified facts**

- Android 15+ limits `dataSync` and `mediaProcessing` foreground services to
  6 hours per 24 hours each, while the app is in the background; the counter
  resets when the user brings the app to the foreground. On timeout the
  service gets `Service.onTimeout()` and must stop within seconds.
- Android 16: jobs that run **concurrently with a foreground service** now
  respect the job runtime quota. This explicitly includes WorkManager. A
  WorkManager worker promoted with `setForeground()` therefore no longer gets
  an unlimited runtime on Android 16+. Google points to user-initiated data
  transfer (UIDT) jobs for user-initiated transfers.
- UIDT jobs (Android 14+, `JobInfo.Builder.setUserInitiated(true)`, permission
  `RUN_USER_INITIATED_JOBS`) are meant for long, user-started **data
  transfers**. They must be scheduled while the app is visible, show a
  notification, are exempt from App Standby quotas, can be stopped by the user
  or system, and need persisted transfer state. The documentation stated
  that no Jetpack library supports them.
- Apps targeting Android 14+ must declare a foreground service type for
  long-running workers.

**Comparison**

| | Foreground service | WorkManager (long-running) | UIDT job |
|---|---|---|---|
| Fit for CPU-heavy transcription (more than 1 h) | Yes (`mediaProcessing`) | Risky on Android 16 (job quota) | No (data transfer only) |
| Fit for large downloads/uploads | Yes (`dataSync`, 6 h/24 h) | Risky on Android 16 | Yes, designed for it (API 34+) |
| Survives process death / reboot | No (we must persist and resume) | Yes (persisted, retries) | Persisted by JobScheduler |
| Start restrictions | Must start while app visible (user tapped Start) | Deferrable; background FGS start restricted | Must schedule while app visible |
| Constraints (network, retry) | Manual | Built-in | Built-in (network required) |

**Proposed direction (decision in Phase 7, after measurements):**

1. User taps **Start** → a single foreground service (`mediaProcessing`)
   runs the CPU pipeline (decode → transcribe) with checkpoints after every
   chunk.
2. Network transfers (download, Drive upload) run as UIDT jobs on Android
   14+, or inside the foreground service (`dataSync`) as a fallback. This must
   be validated on the owner's Android version.
3. WorkManager (a dependency since Lectra v1, docs/PHASE_V1.md) is used only
   for short, deferrable work: planning class reminders (delivered by alarms) and the checks for new
   recordings after linked classes. It never runs the processing pipeline and never starts a foreground
   service from the background. If a job needs to resume, the user gets a
   "Tap to resume" notification.
4. The job state (spec + checkpoints) is persisted, so any of the above can be
   killed and resumed without redoing completed work.

**Implemented in Phase 5 (local media and transcription):** step 1 and step 4
exist. `work/ProcessingService` is a foreground service of type
`mediaProcessing` (Android 15+) or `dataSync` (Android 10 to 14), started only
from a tap on Start while Lectra is visible, holding a partial wake lock
bounded to 10 hours. `work/ProcessingJobs` holds the process-wide
`StateFlow<JobState>` that screens and the notification observe, so the job
does not depend on any screen or ViewModel. `media/JobCheckpoint` is written
atomically after each step and each transcribed chunk. On `onTimeout`, service
destruction or process death the work folder is kept, and the user resumes
from the app (Resume / Save the text transcribed so far / Discard). There is no
automatic restart from the background. On the owner's HONOR phone the vendor
memory manager killed the foreground service twice in a 2-hour job, so this
path is the normal case, not an edge case. `work/InterruptionWatchdog` (an
inexact alarm pushed back every minute while a job runs) posts "Processing
interrupted · Tap to resume" a few minutes after such a kill. The one-time
model download and, since Phase 6, Google Drive uploads run in the same
service; during an upload the service switches its foreground type to
`dataSync` (the category for transfers) and back to `mediaProcessing` for
processing. UIDT jobs were not needed: uploads are resumable and start from a
user action or from Lectra being open.

## Jobs, queue and history (architecture correction 3)

One active job at a time. Each job has a stable ID, an immutable
specification (source, outputs, destination, folder, later the Google
account) and a persisted checkpoint. **Implemented in Phase 5.5:**
`work/JobRepository` keeps the queue and the history as one properties file
per job; `ProcessingService` runs queued jobs one after the other; the
Downloads screen shows the queue and the history. See docs/PHASE_5_5.md.

## Media tooling (architecture correction 4)

Platform APIs first (`MediaExtractor`, `MediaMuxer`, `MediaCodec`), Media3
only if a verified source format needs it. FFmpeg and yt-dlp are excluded
unless a verified requirement justifies them and the owner approves.

## Lecture provider: Blackboard Collaborate (confirmed 2026-11-25)

**Observed by the owner on a real course:** recordings are Blackboard
Collaborate playback pages:

```
https://au.bbcollab.com/collab/ui/session/playback/load/<recording ID>?authToken=<JWT>
```

- Recording ID: 32 hexadecimal characters (one observation; validation is
  strict and is widened only on evidence).
- `authToken`: a JWT that expires about 300 seconds after it is issued. It is a
  temporary credential.

**Design consequences**

1. **Token hygiene (implemented).** `LectureLinks.validate()` reduces a
   Collaborate link to `CollaborateRecording(host, recordingId)`. The query
   string and fragment are dropped and never stored. The main screen strips the
   token as soon as a link is pasted or shared, so it never remains in the text
   field, UI state or screenshots. Any query parameter whose name looks like a
   credential (`token`, `auth`, `key`, `session`, `sig`...) is stripped from
   every link, including rejected ones.
2. **Links expire; that is normal.** A pasted link is a *pointer* to a
   recording, not a way in. Lectra never replays or extends a token. Fresh
   access comes from the owner's own authenticated navigation:
   Blackboard Learn → course → Collaborate → Recordings → recording, which
   makes Blackboard issue a new token to Lectra's WebView.
3. **Two entry points.**
   - *Paste/share a link* (available now): recognised and reduced to a
     recording ID. Whether a recording can be reopened from its ID alone, in an
     authenticated session, is **to validate** in Phase 3. If not, Lectra
     explains this and guides the user to entry point 2.
   - *Browse inside Lectra* (implemented in Phase 2): an embedded Blackboard WebView
     limited to allowed hosts, where the user navigates normally. When a
     Collaborate recording page is open, Lectra offers "Use this recording".
     This reuses Blackboard's own interface instead of re-implementing course
     lists. The Blackboard REST API needs an institution-registered
     application, so Lectra does not use it.
4. **Multi-selection (Phase 9).** The browse entry point will let the user add
   several recordings to a queue processed one at a time. Each queued item
   stores the recording ID and metadata only, never a token. Each item obtains
   fresh access when its turn comes, which may require the user to open Lectra.
5. **Authorized acquisition only (Phase 3 diagnostic, Phase 4 implementation).**
   For Collaborate, the instructor controls "Allow recording downloads" per
   session, and captions may or may not exist. Phase 3 records, on real
   recordings, whether the player offers *Download recording* and/or *Download
   captions*. Phase 4 uses only those options. Without them, Lectra reports
   that the recording is viewable but not downloadable, and suggests asking the
   instructor or using a lawfully obtained local file.
6. **Session (validated in Phase 2).** The owner signs in through Microsoft
   SSO and MFA in Lectra's WebView. Cookies and DOM storage stay in Android's
   app-private WebView profile and survive process restarts and signed app
   updates. Lectra never reads or exports them. A successful Blackboard Ultra
   path is the evidence used for the connected state; merely reaching the
   public Blackboard landing page is not treated as authentication.
7. **WebView sizing.** The platform WebView is a `MATCH_PARENT` child of a
   Compose-bounded `FrameLayout`. This is required because Blackboard Ultra
   uses `100vh`; a `WRAP_CONTENT` WebView resolves that value to zero and clips
   the whole page behind its grey background.
8. **Catalog (Phase 3).** A native My Courses / My Recordings screen reads
   module cards and the Collaborate recordings table from the pages Blackboard
   renders in a hidden WebView (no direct API calls). Collaborate's
   Watch now opens the player through `window.open()` after an asynchronous
   request; a one-shot, 15-second `OneShotPopupGate`, armed only by the
   native Open recording tap, allows that single window, whose target is
   still checked against the host allowlist. First observation: the
   recording menu offers Watch now and Get link, no download, and the
   recording has no captions. See [PHASE_3.md](PHASE_3.md).
9. **Media (Phase 4).** The Collaborate player streams an unencrypted
   progressive MP4 (H.264 Baseline + AAC 48 kHz stereo) from its CDN using
   time-limited CloudFront cookies. Recording download is an instructor setting
   ("Allow recording downloads"), and it is off for the owner's recordings, so
   Lectra does not acquire Collaborate media. The `media` package processes
   authorized local files with platform APIs only: `MediaExtractor` and
   `MediaMuxer` for lossless MP4/M4A, `MediaCodec` plus a Kotlin polyphase
   resampler for the 16 kHz mono WAV that Whisper needs. Results are written
   privately, then published to Downloads/Lectra/ through MediaStore. See
   [PHASE_4.md](PHASE_4.md).
