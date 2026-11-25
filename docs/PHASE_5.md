# Phase 5 — Local Whisper transcription and background processing

## Summary

Lectra turns an authorized audio or video file into a timestamped UTF-8 TXT
transcript **on the phone**, with whisper.cpp built from pinned sources. There
is no backend, no paid service, and no audio or text leaves the device.
Processing runs in a **foreground service**, so it continues while the user
leaves Lectra, uses other apps, or locks the phone. Progress is shown in a
silent notification, and an interrupted job resumes from its last checkpoint.

The revised Phase 5 (owner's decision, 2026-11-25) favours a simple app for
many students and phones, not a Whisper tuning tool:

| Removed from the interface | Replaced by |
|---|---|
| Quick Study / Full Archive / Custom modes | Three independent, remembered checkboxes: Video (MP4), Audio (M4A), Transcript (TXT). Transcript only on first launch |
| Model choice (Tiny / Base / Small, multilingual) | `base.en` (q5_1) for everyone, downloaded once after confirmation |
| CPU thread choice | Automatic (`DevicePolicy`) |
| Language choice, auto-detection | English only for the MVP |
| Vocabulary hints field | Built-in default prompt (Python, Cyber Security…) |
| Keep the 16 kHz WAV option | The WAV is always temporary |

The internal components (model catalog, multilingual support, custom prompt,
WAV output) are kept, but they are not exposed in the interface.

## Results on the owner's phone (HONOR 600 Pro, Android 17, 11.5 GB RAM)

All tests were silent: synthetic speech files, no playback, media volume
untouched. "Executed" means run on the phone and checked; "not executed" is
stated as such.

### Long file, background, kills and resume (executed)

Test file: 2 h 12 min 47 s (7966.7 s), 33 cycles of [Python lecture, 20 s
silence, Cyber Security lecture, 45 s silence], with room tone throughout.
Outputs Audio (M4A) + Transcript (TXT).

| Step | Result |
|---|---|
| Start, then Home and the Settings app in front | Ran in the background. Notification `Preparing audio · n%`, then `Transcribing · n% · hh:mm:ss of 02:12:46` |
| **Real kill by the phone** (1) | At the start of Whisper, HONOR's memory manager killed the foreground service: `am_kill … iAwareR[LowMem](fg-service) … pss 452 MB`. Six other processes, including another app's foreground service, were killed in the same minute |
| Checkpoint after the kill | Kept: M4A and WAV done, transcription at 0 s. The 255 MB WAV was not redone |
| Resume (Interrupted processing card), then screen off and locked | Transcription continued with the screen locked, at about 10x real time, PSS 330 to 365 MB |
| **Real kill by the phone** (2) | At 54.7 % (screen locked), same reason, pss 436 MB |
| Second resume, screen locked | Resumed at 4355 s, finished: **Transcript ready** notification, M4A and TXT in Downloads/Lectra |
| Transcript | 1015 segments, UTF-8, timestamps monotonic (one 1.5 s overlap inside a chunk), **seamless at the resume point** (4354.5 s, then 4355.0 s, no duplicate) |
| Hallucinations (first build) | About 20 invented lines (2 %), all inside the 20 to 45 s silences ("So, let's go." x9…), and some real sentences started up to 21 s early |

The two kills led to three fixes, measured again on the phone:

| Fix | Measured |
|---|---|
| Speech check per segment | First 34 min of the same file: invented lines 8 to **0**; start error of each lecture part from up to −21 s to **±0.2 s**; no real sentence lost (only re-split) |
| One reused audio buffer | Avoids about 40 MB of temporary arrays per chunk. On the phone the total PSS stayed in the same range (340 to 400 MB, peak 411 MB against 420 to 452 MB before), which is within the measurement noise: not a demonstrated gain |
| Interruption watchdog | Process killed during a job (same SIGKILL as the memory manager), nothing running afterwards: **Processing interrupted** posted 286 s later, job resumable |

**Final run with all fixes** (killed at the start by the test, then the
watchdog notification, then Resume and screen locked until the end):

| Measure | First build | Final build |
|---|---|---|
| System kills during the run | 2 | 0 |
| Total time for 2 h 12 min (screen locked) | not comparable (two kills) | 32 min: M4A and WAV 17 min with the screen off, transcription 15 min |
| Peak PSS | 452 MB (at the kill) | 411 MB |
| Word error rate (whole file) | 5.4 % | **3.3 %** |
| Lines inside the 66 silences | 80 | **0** |
| Invented lines | about 20 | **0** |
| Start error of each lecture part | mean 8.4 s, worst −28.3 s | mean **0.11 s**, worst 0.3 s |
| Consecutive duplicate lines, overlaps | 8, 1 | 0, 0 |
| Technical terms (29) | 25 any case | 25 any case (missed: NumPy, pytest, phishing, Nmap) |

The phone was charging during these runs, so battery use was not measured;
the earlier benchmark gives about 15 mAh per 3 minutes of speech for
`base.en`. Skin temperature stayed at or below 45 °C.

### Cancellation (executed)

- Cancel during transcription (at 29 min of audio): `…_transcript_partial.txt`
  published in 4 s, work folder deleted.
- Bug found and fixed: after a cancel, the service stayed in the foreground
  with a frozen `Transcribing · 26%` notification. In a cancelled coroutine,
  `finish()` and the clean-up threw at their first suspending call. They now
  run in `NonCancellable`.
- The notification's **Cancel** sends the same `ACTION_CANCEL` to the service
  as the in-app button, and `dumpsys notification` shows the Open Lectra and
  Cancel actions. **Not executed:** tapping Cancel in the notification shade.
  HONOR's shade is never idle for `uiautomator` ("could not get idle state"),
  even with no Lectra job.

### Notifications (executed)

- Permission granted: progress notification with importance LOW, flags
  `SILENT`, no sound and no vibration, actions Open Lectra and Cancel. Final
  notification **Transcript ready** with Open TXT and Share.
- Permission refused (earlier test): processing ran and produced the files,
  without notifications.
- **Not executed by tap:** Open TXT and Share in the final notification. They
  use the same content URI as the in-app Share, which was tested.

### Other measures

- Unit tests: 98 passing. Lint: no warnings (warnings are errors).
- Audio preparation (M4A + 16 kHz WAV) of the 2 h 12 file took 5 min with
  the screen on and 10 to 17 min with the screen off. The phone seems to
  slow down this single-threaded step when the screen is off. This was not
  investigated further (limitation).
- Different RAM and CPU levels: covered by `DevicePolicy` unit tests (CPU
  layouts) and the fixed 450 MB memory check. Only the owner's phone was
  tested.

## Benchmark kept from the first Phase 5 build (178 s technical speech, 4 threads)

| Model | Time | Speed | Peak PSS | CPU peak | Energy | WER | Technical terms exact |
|---|---|---|---|---|---|---|---|
| tiny.en | 12.4 s | 14.5x | 334 MB | 64.8 °C | 8.7 mAh | 4.1 % | 19/29 |
| **base.en (default)** | 21.6 s | 8.3x | 396 MB | 66 °C | 14.5 mAh | 3.6 % | 20/29 |
| small.en | 58.7 s | 3.1x | 565 MB | 71.8 °C | 38 mAh | 3.1 % | 21/29 |

`base.en` with 6 threads: 16.7 s (10.8x), 398 MB. "Python" and "Cyber
Security" were transcribed exactly by every model. Typical misses: NumPy →
"number pi", pytest → "p-test", SHA-256 → "SHA256".


## Automatic configuration

- **Model:** `base.en` q5_1 (57 MB). In the benchmark below it was 2.7× faster
  than `small.en` and used about 170 MB less memory, for a WER of 3.6 % against
  3.1 %. It was also better than `tiny.en` on technical terms.
- **Threads** (`DevicePolicy.threads`): the number of fast cores, from 2 to 6.
  A core is fast when its kernel `cpu_capacity` is at least half of the
  largest one, which excludes Cortex-A5x efficiency cores even at similar
  clock speeds. If capacities are unreadable, Lectra falls back to maximum
  frequencies (at least 80 % of the top core), then to half the cores. The
  owner's Snapdragon 8 Elite (capacities 6 × 792 + 2 × 1024) gets 6 threads.
  Unit tests cover flagship, mid-range, budget, uniform and unreadable
  layouts.
- **Resources:** before transcription Lectra checks free storage (all outputs,
  the temporary WAV and a 64 MB margin) and free memory (at least 450 MB,
  since `base.en` peaked at about 400 MB PSS). Otherwise it stops with a clear
  message.

## Background processing

```
Start (screen visible) ─▶ ProcessingJobs.submit(request) ─▶ ProcessingService (foreground)
                                │                                 │ partial wake lock (≤ 10 h)
 Screens observe ◀── StateFlow<JobState> ◀── progress ──────────┤ model download → WAV → remux → Whisper
 Notification (silent) ◀────────────────────────────────────────┘ → publish to Downloads/Lectra
```

- `ProcessingService` uses type `mediaProcessing` on Android 15+ and
  `dataSync` before. It holds a partial wake lock so the CPU keeps working with
  the screen off, bounded to 10 hours. It runs independently of the screens
  and ViewModels. `ProcessingJobs` is the process-wide state that screens
  observe, so leaving and reopening Lectra keeps the progress.
- The service is started with the platform `startForeground(id, notification,
  type)`. `ServiceCompat.startForeground` was rejected on the owner's
  Android 17 phone with "Starting FGS with type none".
- **Notifications** (two channels, both `IMPORTANCE_LOW`, so silent by
  default):
  - Processing started, Downloading speech model %, Preparing audio %,
    Saving video and audio %;
  - Transcribing % with the processed audio time (for example
    `Transcribing · 42% · 00:55:46 of 02:12:46`), with **Open Lectra** and
    **Cancel** actions;
  - when the job ends: **Transcript ready** (Open TXT, Share), Processing
    cancelled, **Processing interrupted**, **Processing failed** (with the
    reason).
  - The progress notification is refreshed when a stage starts and at most
    every 2 seconds.
- **Notification permission** (Android 13+): asked once, just before the
  first start. If the user refuses, processing still runs, without
  notifications. This was tested on the phone.
- **One job at a time.** A queue is a later phase.

## Progressive save and resume

- Each job keeps a `checkpoint.properties` file next to its private work files
  (`files/media/.work/<id>/`). It records the completed steps and the next
  audio sample to transcribe, and is written atomically after every step and
  every transcribed chunk (about 5 minutes of audio). It contains no token,
  cookie or URL query.
- The transcript text is appended and synced to disk after every chunk.
- **Cancel** (in the app or the notification): the text transcribed so far is
  published as `<name>_transcript_partial.txt`, and other partial files are
  deleted.
- **Android stops the job** (time limit reached via `onTimeout`, service
  destroyed, or the process killed): everything is kept. The next time the
  processing screen opens, Lectra shows **Interrupted processing** with
  **Resume**, **Save the text transcribed so far**, and **Discard**. Resume
  skips finished steps and continues the transcription after the last saved
  chunk, appending to the same file. The source file stays readable through a
  persisted read permission, which is released when the job ends.
- Lectra does not promise uninterrupted execution. If Android kills the
  process, at most the current chunk (about 5 minutes of audio) is redone on
  resume.
- **Killed process.** A killed process cannot post anything, and its
  foreground notification disappears with it. While a job runs, the service
  pushes back an inexact alarm every minute (`InterruptionWatchdog`,
  `setAndAllowWhileIdle`, no permission needed). If the process dies, the
  alarm fires about 3 to 5 minutes later in a new process. It finds the
  checkpoint and posts **Processing interrupted · Tap to resume**. The home
  screen also shows an **Interrupted processing** card. Lectra never restarts
  work by itself: resuming is always the user's choice.

## Whisper integration (unchanged from the first Phase 5 build)

- whisper.cpp **v1.9.5** (commit `d1be6fd`) is fetched by CMake and checked by
  SHA-256 (`ff1a9053…dc1720`). Build: static libraries, ARMv8.2 with dotprod
  and fp16, no OpenMP, `-O3` also in debug, `arm64-v8a` only. NDK 28.2 and
  CMake 3.31.6 are pinned. The JNI bridge has progress, segment and abort
  callbacks, UTF-8 sanitising, and no logging.
- Models come from `huggingface.co/ggerganov/whisper.cpp` at pinned revision
  `5359861c`. The download is resumable (HTTP Range), checked for size and
  SHA-256 before installation, and re-verified before each use.
- Chunks of about 5 minutes are cut in the quietest 0.5 s of the last 15 s.
  Silent chunks (below −55 dBFS) are skipped. One audio buffer is reused for
  the whole job instead of new arrays for each chunk.
- **Speech check per segment** (`SpeechActivity`, added after the long test):
  the chunk is measured in 0.25 s windows. A segment is dropped when no window
  under it reaches −20 dB relative to the chunk's voice level (its
  90th-percentile window, never below −60 dBFS). A segment whose start lies in
  silence starts at the first window with sound. The level is relative, so a
  quietly recorded lecture is not treated as silence. Whisper runs with `no_context`,
  non-speech tokens suppressed and OpenAI's fallback thresholds. A
  hallucination filter removes non-speech tags, "Thank you." on silence, and
  repetition loops. Timestamps are `[hh:mm:ss.mmm --> hh:mm:ss.mmm]`.

## Permissions added in Phase 5 (least privilege)

| Permission | Why |
|---|---|
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROCESSING`, `FOREGROUND_SERVICE_DATA_SYNC` | Run the transcription as a visible foreground service (dataSync only below Android 15) |
| `POST_NOTIFICATIONS` | Show progress and results. Optional: processing works without it |
| `WAKE_LOCK` | Keep the CPU running with the screen off, during a job only |

`INTERNET` (already present) is also used for the one-time model download.

## Security and privacy

- Audio, transcripts and models stay on the phone. The only network access
  added in this phase is the user-confirmed model download (HTTPS,
  SHA-256-verified).
- Nothing is logged: no transcript text, path or URL. Notifications show the
  lecture title and progress only.
- Blackboard and Collaborate rules are unchanged. Lectra transcribes files the
  user is allowed to use, and downloading Collaborate recordings whose
  download is disabled remains blocked (PHASE_4.md).

## Limitations

- English only, one job at a time, no queue or history yet (later phases).
- A resumed transcription's speed figure covers only the resumed part.
- Some phones (the owner's HONOR included) kill even a foreground service
  under memory pressure. Lectra cannot prevent it. It keeps the work, tells
  the user, and resumes on request. Audio preparation is slower with the
  screen off.
- Android 15+ limits `mediaProcessing` foreground services to 6 hours per
  24 hours in the background. A longer job is interrupted and can be resumed.
- Google Drive (Phase 6) is not started.
