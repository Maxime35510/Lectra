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
| `acquisition` | Resumable downloads, caption/transcript retrieval | 4 |
| `media` | Audio remux, PCM decode, resampling (platform APIs) | 4–5 |
| `transcription` | whisper.cpp (JNI), model manager, chunking, TXT writer | 5 |
| `drive` | Google authorization, Drive REST v3, resumable upload | 6 |
| `work` | Job execution, checkpoints, notifications | 7–8 |
| `storage`, `settings`, `util` | MediaStore output, DataStore, sanitising | as needed |

Packages are created only when their phase needs them.

## Phase 1 decisions

- **No permissions.** The manifest declares none; not even `INTERNET`.
  (AndroidX adds its own signature-level `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`,
  which grants nothing to other apps.)
- **Two screens without a navigation library.** A saved boolean switches
  between Main and Settings; `BackHandler` handles back.
- **State in a `ViewModel` exposing `StateFlow<MainUiState>`.** Pure Kotlin
  logic (`BlackboardUrl`, `MainUiState`) is unit-tested on the JVM.
- **Untrusted input.** Typed and shared links are length-bounded and must be
  `https://psbacademyedu.blackboard.com/...` exactly: no other scheme,
  subdomain, user-info or custom port.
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

Planned design (Phase 6, **to validate** on device):

- **Connect / Change account:** `authorize()` with scope `drive.file` and
  `setPrompt(SELECT_ACCOUNT)`. The previous account's grant is left untouched.
  The chosen account is read from the result and stored as the selected
  account in preferences.
- **Silent token refresh for a job:** `authorize()` with
  `setAccount(job.account)` and no prompt. If `hasResolution()` is true, the
  job pauses and posts an "Authentication required" notification. It never
  falls back to a different account.
- **Disconnect (explicit user action only):** `revokeAccess()` for that
  account, then clear it from preferences. Jobs bound to it are blocked, not
  redirected.
- `clearToken()` is used to discard a token the Drive API rejected (401)
  before requesting a fresh one.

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
3. WorkManager is used only for short, deferrable housekeeping (temporary
   file cleanup, checking for a resumable job). It never starts a foreground
   service from the background. If a job needs to resume, the user gets a
   "Tap to resume" notification.
4. The job state (spec + checkpoints) is persisted, so any of the above can be
   killed and resumed without redoing completed work.

## Jobs, queue and history (architecture correction 3)

One active job at a time. Each job has a stable ID, an immutable `JobSpec`
(source URL, outputs, destination, Google account) and a persisted, append-only
list of checkpoints and produced files. Phase 7 stores only the current job.
Phase 9 can add a queue and history by keeping finished or pending jobs in the
same keyed store, without changing the execution model.

## Media tooling (architecture correction 4)

Platform APIs first (`MediaExtractor`, `MediaMuxer`, `MediaCodec`), Media3
only if a verified source format needs it. FFmpeg and yt-dlp are excluded
unless a verified requirement justifies them and the owner approves.

## Provider identification first (architecture correction 5)

Phase 3 builds a sanitised diagnostic (provider, iframe origins, resource
content types, whether the provider UI offers a download or transcript) and
runs it on real lectures before any provider-specific acquisition code is
written in Phase 4.
