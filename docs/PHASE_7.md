# Phase 7: Blackboard Recording Engine

## Summary

| Item | Result |
|---|---|
| Recording download offered by Collaborate on the owner's recordings | **No.** `canDownload = false` on three available recordings (instructor setting); the detailed phone inspection below covered two |
| Captions or transcript offered | **No.** No uploaded, embedded or automatic (ASR) captions |
| Blackboard recording → TXT on a real recording | **Not possible.** Blocked by the provider's settings, not by Lectra |
| Download availability shown in Courses | Read from Collaborate's own flag: *Download not allowed* / *Not processed* when allowed / *Download unavailable* (unknown) |
| "Open in player" | Defect found and fixed (race with Collaborate's link loading) |
| Import from Android's Share menu (audio, video, VTT/SRT) | Implemented |
| WebVTT/SRT captions → timestamped TXT (no Whisper) | Implemented |
| Lecture metadata in the TXT header | Implemented (title, module, recording date, duration when known) |
| Duplicate prevention | Implemented (content fingerprint; recording ID for Blackboard) |
| Automatic transcription of new recordings | Rules written and tested; not connected |
| New dependencies, new permissions | None |

## 1. Investigation on the owner's account (26 November 2026)

The owner independently verified a third available recording from a desktop
browser. Playback used an MP4 on Collaborate's CloudFront CDN with a temporary
signed URL; JDownloader 2 recognized a roughly 517 MiB available video. Claude
confirmed `canDownload = false` for all three recordings. The observations
below are the more detailed phone inspection of two of them.

Lectra Debug on the HONOR 600 Pro, the owner's own Blackboard session
(signed in by the owner, with MFA). Inspection through the debug build's
WebView DevTools over ADB. Only labels, booleans, hosts and paths with IDs
masked were printed: no URL query, token, cookie, header or media byte. The
player was opened with every `<audio>`/`<video>` element muted and paused (and
`play()` disabled) from the first script of the page; WebView also blocks
autoplay without a gesture. Nothing was played and the phone's volume was not
touched.

### What the account shows

| Module | Recordings (Collaborate "Recent Recordings") |
|---|---|
| Module A (workshop) | 0 |
| Module B | 0 |
| Module C | 2 (02:36:53 and 02:37:16, status Done, access "Course members only") |

### Options offered, per recording

| Where | Mobile WebView | Desktop user agent (Class's documented check) |
|---|---|---|
| Recordings list: row menu | Watch now | Watch now |
| Recordings list: captions column | "No captions" | "No captions" |
| Player: Recording menu | Class Collaborate help | **Download chat**, Class Collaborate help |
| Player: Closed captions | "Captions not available. This recording doesn't have captions." | Same |
| **Download recording** | Absent | **Absent** |

### Collaborate's own data for each recording

The recordings list page already holds, for the signed-in student, one
object per recording. Lectra read only these fields:

| Field | Recording 1 | Recording 2 | Meaning (from Collaborate's own page code) |
|---|---|---|---|
| `canDownload` | `false` | `false` | Session setting "Allow recording downloads" (`session.canDownloadRecording`) |
| `userSubtitles`, `embeddedSubtitles` | `false` | `false` | Uploaded or embedded captions |
| `asrStatus`, `asrSubtitles` | `NONE`, `false` | `NONE`, `false` | Automatic captions never generated |
| `restricted` | `false` | `false` | |

Collaborate's code also shows how downloads work when they are allowed:

- the recording's menu then has a download item, hidden on devices it
  classifies as mobile (`showRecordingLink = canDownload && device not in
  tv/tablet/mobile`), which is why the desktop check matters;
- the item asks Collaborate for a download URL and navigates to it
  (`download-recording` → `getDownloadUrl(id)` → `location.href`), so the file
  arrives as a normal browser download;
- caption files, when they exist, are opened the same way
  (`download-closed-captions`).

### Conclusion

All three recordings can be watched, but **the Collaborate download option is
disabled**,
and **no captions exist**. Lectra does not fetch the stream, does not replay
the player's requests and does not add a download button: that would bypass
the instructor's setting. The Blackboard → TXT path therefore cannot be
completed on the owner's real recordings today.

**What would unblock it (instructor or institution):**

1. In the Collaborate session settings, the moderator ticks **Allow recording
   downloads** ("Session settings › Recording"). The setting belongs to the
   session; whether existing recordings then show a download item must be
   checked on the recordings once it is on.
2. And/or the instructor or institution turns on **automatic captions** for
   the recordings, or uploads a caption file. Lectra would then convert the
   captions (no Whisper needed) once the caption download is offered to
   students.

Until then the student can still watch in the player, or import a recording
or caption file obtained with permission (Share menu or Import local file).

### Playback, policy, and permitted acquisition

The MP4 and signed CloudFront URL demonstrate technical playback access. A
download manager recognizing the bytes does not change the Collaborate
`canDownload` setting or grant Lectra permission to save the stream. The owner
also saw an official PSB Academy slide permitting students to download and use
lecture recordings and slides for personal revision, with possible different
rules for partner materials. That is relevant institutional evidence, but it
does not resolve the conflict with this session's disabled download control.

Permitted routes for Lectra are: (1) Collaborate's own Download recording
action when a moderator enables it for the recording; (2) an official file or
caption export supplied by the lecturer, PSB, or the partner, imported through
Android Share or the file picker; (3) an official authorized distribution
channel provided by the institution. Captions offered by the provider can be
converted directly to TXT. Synthetic, self-owned MP4/VTT/SRT files may be
used to exercise the pipeline without using the owner's courses.

Ask PSB/course staff to confirm in writing whether the slide applies to these
specific Coventry/partner recordings, whether personal offline copies and
on-device transcription are allowed, whether saving to a private Google Drive
folder is allowed, and whether they can enable Collaborate's recording
download option or supply files/captions via an official channel. Until the
provider offers that route, Lectra must not capture playback requests, use
the CDN URL as a download source, alter `canDownload`, replay tokens, or work
around DRM. The proposed one-tap Blackboard recording flow remains blocked.

## 2. Defect found and fixed: "Open in player"

**Symptom (measured):** after the first opening, *Open in player* left an
empty window and never showed the player, for both recordings, including in a
freshly created WebView.

**Cause:** Collaborate fetches the playback link when the recording's menu
opens (`GET …/recordings/<id>/url`, HTTP 200, 100 to 400 ms measured); until
then the *Watch now* button carries `loading-button--not-allowed` and its link
is empty. Lectra clicked *Watch now* after a fixed 400 ms, so on a slower
response Collaborate ran `window.open("", "_blank")` with an empty link.

**Fix:** Lectra now polls (every 200 ms, at most 10 s) until *Watch now* is
visible, enabled and, when Collaborate's controller is readable, its link is
present (only its presence is checked, never its value). An extra window that
never navigates is destroyed after 15 s instead of staying alive.

## 3. What was implemented

### Official download and caption availability (Courses, New lecture)

The recordings parser reads three booleans from each row's own data
(`canDownload`; uploaded/embedded/automatic subtitles). Missing data stays
`UNKNOWN`: Lectra never assumes a download. Statuses:

| Status | When |
|---|---|
| Download not allowed | `canDownload = false` |
| Not processed | `canDownload = true` (queueable through the Phase 7.1 path; real provider response unverified) |
| Download unavailable | Flag not readable (page changed): nothing assumed |

The New lecture screen explains a disabled or unknown flag and what to do:
ask the instructor to allow downloads or add captions, or import a copy
received with permission. For an allowed flag, Phase 7.1 enables the
acquisition flow described below.

### Share menu import

Lectra appears in Android's Share menu for audio, video, WebVTT and SRT
files (and for a plain-text share that carries a `.vtt`/`.srt` file). The
shared file opens **New lecture** directly.

- The shared URI is untrusted: only another app's `content://` URI is
  accepted (never `file://`, never Lectra's own provider).
- The read grant of a share ends with the receiving screen, while a job may
  run later, resume after a kill, or be retried. The file is therefore copied
  into private storage (`files/imports/<id>/`, excluded from backups) with a
  progress bar, after a free-space check (size + 256 MB), with a sanitised
  name.
- The copy is deleted after successful processing, when the selection is
  abandoned, when the job is removed from the history, and at start-up when no
  job refers to it. It is kept for a failed or cancelled job so Retry works.

### Captions (WebVTT, SRT) to TXT

`SubtitleConverter` (pure Kotlin, streaming, unit-tested) reads WebVTT and
SRT: BOM, CRLF, `hh:mm:ss.mmm` / `mm:ss.mmm` / `hh:mm:ss,mmm`, cue settings,
NOTE/STYLE/REGION blocks, cue identifiers, multi-line cues, markup tags and
HTML entities, consecutive repeats of live captions (merged). Bounds: 20 MB,
200,000 cues, 4,000 characters per line; control characters removed.

A captions file becomes a normal job (`SourceKind.SUBTITLES`): the queue,
history, transcript viewer, Share TXT and Google Drive upload are the same.
Only *Transcript (TXT)* is offered; no speech model is downloaded and Whisper
does not run. The header says the text was converted from captions, not
transcribed by Lectra. The document picker of *Import local file* also accepts
`.vtt` and `.srt`.

### Metadata

Transcripts (Whisper and captions) now start with the known details:

```
Lectra transcript
Source: week1.vtt
Title: Week 1
Module: Distributed Systems              (Blackboard jobs, later)
Recorded: 11/24/26                        (Blackboard jobs, later)
Duration: 02:37:16
```

Values are cleaned (no line breaks or control characters) and limited to
200 characters. The transcript viewer still reads only the timestamped lines.

### Duplicate prevention

- **Local files:** fingerprint = SHA-256 of the size and the first and last
  MiB (`ContentFingerprint`), independent of the name, so the same file
  shared twice or renamed is recognised. Stored in the job, never a path.
- **Blackboard recordings (for later):** account key + recording ID.
- Same source already queued, running, interrupted or uploading: **refused**
  ("This lecture is already in Downloads").
- Same source already completed with every requested output (complete, not
  partial): **confirmation** ("Already processed … Process it again?").
- Failed or cancelled jobs never block.

### Automatic transcription of new recordings (study)

`AutoTranscribePolicy` (tested, not connected) fixes the rules of the future
per-module opt-in "Automatically transcribe new recordings":

- only modules the student switched on, and only recordings first seen after
  that moment (never the back catalogue);
- only recordings whose download Collaborate explicitly allows;
- never a recording that already has a job in the same account, whatever its
  status (no repeated attempts);
- waits while the Blackboard session is not active, on a metered network with
  *Wi-Fi only*, without a charger with *charging only*, or without enough
  space.

It is not exposed in the interface: with downloads disabled it would never do
anything. Remaining design questions (for when a downloadable recording
exists): Android does not let an app start a foreground service from the
background, and the Blackboard session must be checked in a WebView. The
likely shape is a periodic catalog check while Lectra is open (or a
notification "2 new recordings ready to transcribe · Tap to start"), not an
invisible background download.

## 4. Validation

### Automated

| Check | Result |
|---|---|
| Unit tests | 150 passing (16 new: captions parser and writer, metadata, duplicates, fingerprints, codec compatibility of old jobs, Collaborate flags, statuses, automation rules) |
| Android lint (warnings as errors) | `lintDebug` passed locally on 26 November 2026; CI pending |
| Debug and release builds | `assembleDebug` and `assembleRelease` passed locally on 26 November 2026; CI pending |

### On the phone

See the "Phone validation" section of the pull request and
[PROJECT_STATUS.md](PROJECT_STATUS.md) for what was executed on the
HONOR 600 Pro.

## 5. Not done, and why

- **Acquisition of a Blackboard recording:** this was not implemented at the
  end of the initial Phase 7 work. Phase 7.1 adds the guarded path below;
  the real Collaborate response remains unverified because no recording with
  `canDownload=true` exists on the owner's account.
- **Caption download from Collaborate:** same reason (no recording has
  captions).
- **Older recordings:** Collaborate's list shows "Recent Recordings" by
  default; "Recordings In A Range" exists. Lectra reads the default view only.

## Phase 7.1 continuation (26 November 2026)

The owner authorized personal tests with their recordings and confirmed that
PSB's slide permits personal-revision downloads. This does not change the
provider's `canDownload=false` value on the three available recordings. No
playback request, CloudFront URL from DevTools, browser cookie or token was
collected or reused.

### Implemented for a future `canDownload=true` recording

- Courses can send one or several allowed recordings to New lecture. The
  first recording shows the output and destination choices; remaining selected
  recordings use the same choices automatically after the first is queued.
- Start processing opens the authenticated Collaborate recordings page in an
  app WebView with a desktop user agent (Collaborate hides its official
  download action on mobile). The row's current `canDownload` value must still
  be true. Lectra clicks Collaborate's own **Download recording** control and
  accepts the resulting WebView download or top-level download navigation.
- The temporary offered URL stays in memory and is never logged or persisted.
  Native streaming requires HTTPS on `au.bbcollab.com`, `au-lti.bbcollab.com`
  or a CloudFront host,
  checks each redirect, limits size and available phone space, checks a
  reported content length, and writes to Lectra's private import staging.
- The resulting MP4 is probed before a job is queued. Requested outputs must
  be supported by its tracks. The job records its Blackboard account and
  recording ID, module, title and date; existing media processing, Whisper,
  Drive upload, output notifications and private-source cleanup then apply.
- Active duplicate jobs are rejected; completed jobs require confirmation
  before another run. Unknown or false download flags still fail closed.

### Validation and limits

The acquisition transfer and URL policy have JVM tests with synthetic data.
The local Phase 7.1 suite passed 153 tests across 20 suites (zero failures).
The earlier media pipeline and local import remain the only routes executable
on this account. A `canDownload=true` recording has not been available, so
the exact Collaborate menu DOM and final download response have **not** been
verified against a real allowed recording. The code may require an adjustment
when that evidence exists; no success is claimed for direct acquisition yet.

Download discovery and transfer currently run while New lecture remains open;
after the MP4 is queued, media processing and Drive upload use the existing
foreground service and can continue with the screen locked. If Android kills
Lectra before the MP4 reaches the queue, the download must be started again
from Courses. Transfer-level resume, acquisition ETA, and fetching provider
captions directly are not implemented. Only the resulting media job has the
existing checkpoint/retry behavior.

The available official route is still to have the moderator enable **Allow
recording downloads** or to obtain a course file/captions from PSB or the
partner's approved channel and import it. Public PSB information mentions
Blackboard recording access for revision but does not identify another
distribution endpoint for these particular recordings. Staff should confirm
whether the slide applies to the Coventry recordings and permits private
Google Drive copies and on-device transcription, and either enable the
Collaborate option or supply the material through an approved channel.

Sources checked: [Blackboard Collaborate release notes on moderator-enabled
downloads](https://help.blackboard.com/Collaborate/Ultra/Administrator/Release_Notes/Release_Notes_Past/Release_Notes_2015_09),
[PSB's description of Blackboard recordings for revision](https://www.psb-academy.edu.sg/blog/online-learning-at-psb-academy).

### Phone check in this continuation

The Debug APK was installed with `adb install -r` over the existing app on the
HONOR 600 Pro. Courses refreshed under the existing Blackboard session and
showed three recordings in the relevant module, all labelled **Download not
allowed**. Selecting one displayed **Process selected** disabled; tapping it
did not open New lecture. Settings still displayed Google Drive as connected.
No real recording was downloaded or processed, and no audio was played.

## Phase 7.2: Recording Acquisition Engine (27 November 2026)

The built-in download of recordings is the main reason Lectra exists. This
continuation studies how a generic download manager obtains such files,
separates what is technically possible from what is authorized, and turns
acquisition into a real background stage of the existing job queue.

### 1. How a generic HTTP download manager (JDownloader 2) works

Studied from its public architecture and behaviour (JDownloader is GPLv3 and
is **not** integrated, copied or required):

| Mechanism | JDownloader 2 | Lectra 7.2 |
|---|---|---|
| Link source | A *crawler* turns pasted text, clipboard or browser links into downloadable links; the generic `DirectHTTP` plugin accepts any direct URL; host plugins resolve pages into media URLs | Only Collaborate's own *Download recording* action produces the URL, inside the student's session; Lectra never turns a page or a player request into a media URL |
| Probe | HEAD/GET to read `Content-Length`, `Accept-Ranges`, type and name | The first GET reads length, `Content-Range`, `ETag`/`Last-Modified` and type |
| Large files | Streams to a `.part` file; optional *chunks* (several parallel Range connections) | Streams to `.part` over one connection (a phone gains little from parallel connections to one CDN object, and the provider is not hammered); fsync every 16 MiB; bounded by free space minus 256 MiB and a 12 GiB cap |
| Resume | `Range: bytes=n-` when the server allows it; restart otherwise | `Range` + `If-Range` (validator); a 200 answer, a different validator or total, or a wrong `Content-Range` start restarts the part from zero instead of mixing two versions |
| Expired links | Signed URLs (for example CloudFront `Expires`) stop working; a host plugin can refresh the direct URL from its page, the generic plugin cannot | 401/403/410 or an HTML page → Lectra asks Collaborate for a **fresh offer** (its own action again, in the session); never replays or extends a token; at most 4 offers per run |
| Integrity | Size check, optional hash when the host publishes one | Exact size; MP4 signature (`ftyp` box) on the first bytes; HTML rejected; MediaExtractor probe; duration within 2 % (at least 60 s) of the duration Collaborate lists |

**Why JDownloader "works" on the owner's recordings:** it is given a direct
CloudFront URL that was signed for the player. It downloads whatever the URL
reaches; it does not know, and does not check, whether the provider or the
institution allows a download. That is technical availability, not
permission.

### 2. Five separate questions

| Question | Owner's three recordings | Evidence |
|---|---|---|
| **Technical availability** of the media | Yes: progressive MP4 on CloudFront (about 517 MiB for 2 h 36) | Owner's desktop test, JDownloader recognition |
| **Student authentication** | Yes: Blackboard session with Microsoft MFA; Collaborate access "Course members only" | Phases 2 and 3 |
| **Institutional authorization** | Yes for personal revision, subject to partner rules (PSB slide); teachers confirm personal use | Owner's report; no written document in the repository |
| **Provider download option** | **No**: Collaborate's `canDownload = false` (session setting *Allow recording downloads* off); no Download item, even with a desktop user agent; no captions | Phase 7 inspection above; re-confirmed on the phone on 27 November 2026 (Courses: *Download not allowed* on all three) |
| **Real access control** | The playback URL is a short-lived signed CDN URL issued to the player; the download control is Collaborate's per-session setting | Collaborate page code (Phase 7 §1) |

The conflict is between the institution's policy (download allowed for
revision) and the provider setting chosen for these sessions (download off).
Lectra does not resolve that conflict by itself: taking the player's signed
URL would turn a playback grant into a download the provider was configured
not to offer. This is the line the owner set: no falsified `canDownload`, no
playback token reused outside its context, no bypass of an enforced
restriction. Lectra therefore still **never** downloads a recording whose
`canDownload` is false or unknown.

### 3. Authorized routes (what can unblock the owner's account)

1. **The instructor enables *Allow recording downloads*** in the Collaborate
   session settings (Session settings › Recording; off by default). Some
   institutions' guides say a later change does not affect earlier sessions,
   others that it can be enabled before or after: to verify on a real
   recording. Once on, Courses shows *Not processed* and the whole Lectra
   flow applies.
2. **The instructor or PSB enables captions** (automatic captions or an
   uploaded file). With downloads allowed, Lectra downloads the official
   caption file and converts it without Whisper.
3. **The instructor uploads the MP4 to the course content** (moderators can
   always download their recordings): a Blackboard course file is an
   official student download. Lectra will support it with *Course Resources*
   (FEATURE_BACKLOG D3); until then, download it from Blackboard and use
   Import or Share.
4. **PSB IT** may change the institution-wide default for new sessions.
5. Ask PSB/staff to confirm in writing the scope (Coventry partner
   recordings, offline copy, private Drive, on-device transcription).

Sources: [Collaborate Ultra recordings (QC CUNY)](https://support.qc.cuny.edu/support/solutions/articles/15000020067-blackboard-collaborate-ultra-recordings),
[Downloading recordings with Collaborate Ultra (UAMS)](https://educationaldevelopment.uams.edu/elearning/blackboard-how-to/downloading-recordings-with-collaborate-ultra),
[Recording and storage management (Edinburgh)](https://www.ed.ac.uk/node/116525),
[Generate captions for Collaborate recordings (Teesside)](https://eatsupport.tees.ac.uk/staff/knowledgebase/generate-captions-for-collaborate-ultra-recordings),
[Collaborate release notes on moderator-enabled downloads](https://help.blackboard.com/Collaborate/Ultra/Administrator/Release_Notes/Release_Notes_Past/Release_Notes_2015_09).

**Blocker, precisely:** on the owner's account every recording has
`canDownload = false` and no captions. Only a provider-side setting (route 1
or 2) or an official file (route 3) unblocks the built-in flow. Nothing in
Lectra can or will change that.

### 4. What was built

Codex's screen-bound flow (an on-screen WebView and a download while *New
lecture* stayed open) was replaced by a background stage of the job. Its URL
policy, its `downloadActionScript` and its guarded checks are kept.

- **Queue at once.** *Start processing* queues one job per selected recording
  (`MediaViewModel.enqueueRecordings`) with `acquisition = PENDING`, the
  module, title, date and listed duration, the outputs, the destination and
  the Google account. Duplicates: in progress → skipped; completed →
  confirmation (*Process again*). Recordings not allowed are never queued.
- **Acquisition stage in `ProcessingService`** (`dataSync` foreground type),
  before media processing: `RecordingAcquisition` → `CollaborateOffer`
  (off-screen WebView with a desktop layout, Collaborate's own menu, current
  `canDownload` re-checked, nothing clicked when it is not `true`) →
  `ResumableDownloader` + `HttpDownloadTransport` (every redirect checked
  against the host policy, no cookie or header added, URL never logged or
  stored).
- **Progress and ETA:** stage *Downloading from Blackboard*, bytes done of
  total, percentage, stage ETA (smoothed rate), total ETA from the phone's
  measured speeds for the later stages; in Downloads, Home and the
  notification.
- **Cancel:** stops the transfer (closing the response unblocks the read)
  and deletes the partial file.
- **Resume:** network cut → automatic retries with backoff, then *Interrupted
  · download resumes where it stopped*; Android killing Lectra → the job is
  recovered as *Interrupted* when a `.part` exists; *Wi-Fi only* on a metered
  network → *Waiting for Wi-Fi*, restarted automatically on Wi-Fi.
- **Expired links and session:** fresh offer on 401/403/410/HTML; *Sign in to
  Blackboard again* when navigation settles on a sign-in page; *Collaborate no
  longer allows this recording* when the flag became false (partial deleted).
- **Verification:** size, MP4 signature, probe, duration match; otherwise the
  file is deleted and the job fails with a clear message.
- **Captions:** a transcript-only job on a recording with captions asks for
  Collaborate's caption download (`OfferKind.CAPTIONS`) and converts it
  without Whisper. Captions together with video/audio in one job: planned.
- **Cleanup:** staging is `files/imports/<job>/` (private, excluded from
  backups); deleted after processing, on cancel, on removal from history and
  at start-up when no job refers to it.
- **Courses:** a completed recording can be selected again (New lecture asks
  for confirmation); the selection bar no longer says "not allowed" for a
  recording that is only in progress.
- **Debug builds only:** a simulated Collaborate provider (fictitious module
  *Simulated course (test)*, synthetic file, throttled in-process server with
  Range, cut, expiry, refusal and sign-out scenarios) and an *offer probe*
  that runs the real off-screen Collaborate request once and logs only its
  category. Release builds compile stubs that return null.

No new dependency, no new permission. The one-job-at-a-time rule is kept: a
second recording downloads after the first job finishes (parallel download
of the next recording is a possible later improvement).

### 5. Validation (27 November 2026)

Executed:

| Check | Result |
|---|---|
| Unit tests | 173 tests, 21 suites, 0 failures. New: resumable downloader with an in-memory server and with a real local HTTP server (Range/If-Range, cut and resume, resume from an earlier part, expired offer, changed file, ignored Range, HTML page, non-media body, storage, Wi-Fi only, repeated failures, refusing provider, redirect to another host), Content-Range parsing, duration rules, caption choice, codec, recovery, script guard, re-selection rules |
| Lint (all variants, warnings as errors), `assembleDebug`, `assembleRelease` | Pass locally |
| Courses on the phone, real account | The three real recordings still show *Download not allowed*; they cannot be queued |
| Simulated provider, 2 min 32 synthetic MP4 (30 MB, Windows TTS speech and a test pattern), Video + Audio + Transcript → My phone | **Pass.** Courses → select → New lecture → Start processing → Downloads showed *Downloading from Blackboard · 30 %* and *8.6 MB of 28.9 MB downloaded*; then remux and Whisper; MP4, M4A and TXT published; notification *Transcript ready*; staging folder empty afterwards; transcript header with module and duration; text correct |
| Duplicate | Selecting the completed recording again → *Already processed … Process it again?* |
| 12 min 35 synthetic MP4 (245 MB) at 3 MB/s, Video only | **Pass.** The download continued with the screen off; a connection cut at 60 MB and an expired offer about 50 MB later were both recovered automatically (fresh offer, Range resume); `download.properties` held only the size and the validator |
| Process killed at 179 MB (`kill -9`) | **Pass.** At the next start the job was *Interrupted* ("The work done so far is saved") with the 179 MB part kept |
| Resume after the kill | **Pass.** *Resume* continued from 179 MB (not from zero), showed *91 % · Less than 1 min left* and *213.5 MB of 233.3 MB*; size and duration (12:35) verified; MP4 published; staging empty |
| ETA | Shown after the first seconds of transfer (*About 2 min left* at 15 %), stage and total |
| Cancel during the download | **Fail, then fixed.** First run: the partial file was deleted but the job stayed *Running* and no notification appeared (the cleanup switched dispatcher inside a cancelled coroutine, whose prompt-cancellation check skipped saving the outcome). After the fix (one `NonCancellable` block): job *Cancelled*, staging deleted, notification *Processing cancelled* |
| Retry of a failed/cancelled download | **Pass.** Restarts the acquisition (no readability check on a source that does not exist yet) |
| Provider refuses (simulated `canDownload` turned false) | **Pass.** *Failed · Collaborate no longer allows this recording to be downloaded.* Nothing kept |
| Session expired (simulated) | **Pass.** *Failed · Your Blackboard session expired. Sign in again from Courses, then retry.* |

Not executed or not validated:

- **Real Collaborate download:** impossible on this account
  (`canDownload = false`). The off-screen offer against the real page, the
  real *Download recording* menu and the real CDN response remain
  unverified; the code may need adjusting once a recording allows downloads.
- Real caption download (no captions exist).
- Google Drive destination with an acquired recording: the Drive stage is
  unchanged from Phase 6 and was not re-run, to avoid writing test files to
  the owner's real Drive.
- *Wi-Fi only* on a metered network (unit tests only).

### 6. Observations during the phone session

- **Blackboard session lost.** Courses was read with the owner's session at
  13:42. After a `force-stop` of Lectra Debug at 13:45 (used to reload the
  simulated catalog), Courses showed *Blackboard could not be read* and Home
  *Not connected*. Phase 2 had validated that the session survives
  `force-stop`, so the most likely cause is a server-side expiry, but this is
  not proven. The owner must sign in again (Lectra never enters passwords).
  The real Collaborate *offer probe* could not be run without a session.
- **Courses forgets open modules** when the tab changes or the app restarts
  (Phase 7.3 item B1, confirmed during these tests).
- Some `screencap` captures came back blank while the UI tree was normal
  (capture artefact on this phone; the UI was checked through the
  accessibility tree).

### 7. How to check the real Collaborate path later (owner)

1. With an allowed recording (Courses shows *Not processed*): select it,
   choose outputs and destination, *Start processing*. Downloads must show
   *Downloading from Blackboard* with real bytes.
2. Diagnostic without downloading (debug build, signed in):
   `adb shell "run-as com.lectra.app.debug sh -c 'echo <courseId> <recordingId> > files/debug_probe_collaborate'"`,
   bring Lectra Debug to the foreground, then
   `adb logcat -s LectraProbe`. Expected today: `Collaborate offer: Denied`.

## Phase 7.4 investigation: the player's media source (28 November 2026)

Requested by the owner, who found the MP4 source of the Collaborate player in
Chrome DevTools on the PC and saw JDownloader 2 download it. Studied on Lectra
Debug (HONOR 600 Pro) through the WebView's DevTools over ADB, in the owner's
own session, on the newest recording (2 h 20, Module C). Read-only: a
DevTools script printed hosts, path shapes, query-parameter **names**, media
element properties and computed lifetimes only; no URL value, signature,
cookie or token was printed, logged, stored or committed. Lectra made no
request of its own to the media URL. The video was muted and paused (a few
seconds of muted playback only, to observe buffering).

### What the page contains

| Layer | Observed |
|---|---|
| Recordings list (Collaborate LTI, `au-lti.bbcollab.com/collab/ui/scheduler/recording`) | Recording menu: **Watch now** only. Collaborate's own data: `canDownload=false`, no uploaded, embedded or ASR captions |
| Player page | `au.bbcollab.com/collab/ui/session/playback/load/<recording id>?authToken=…`, then `…/session/playback`. Player menu: *Open Recording menu*, *Closed Captions (Off)*; no download item |
| Media element | A plain `<video>` with `src` set directly to an MP4 file: **progressive MP4**, not MediaSource (no `blob:`), no HLS/DASH manifest, **no EME (no DRM)**; 1728×1080, duration 8,453 s; `crossorigin="anonymous"` (no cookies sent to the CDN); `preload="auto"` |
| Media URL | Host `ultra-au-prod-sms.cloudfront.cdn.bbcollab.com` (Blackboard's own CDN name on CloudFront); path `/content/<36-char id>/YY/MM/DD/HH/<60-char name>.mp4`; query `Expires`, `Signature`, `Key-Pair-Id` = a **CloudFront signed URL (canned policy)**, valid about **4 hours** (14,381 s left right after opening), not bound to an IP address; a new URL is issued each time the player opens |
| Loading | The media stack buffers in ranges (0–110 s buffered after 8 s of playback, seeking possible); in Android WebView these media fetches are made by the media pipeline and do not appear in DevTools' Network panel, so response headers were not observed |

### Three different addresses

1. **Player address** — `au.bbcollab.com/…/playback/load/<id>?authToken=<JWT>`:
   opens the player for a signed-in course member; the `authToken` is a
   short-lived credential (observed 300 s in Phase 3). Not a file.
2. **Playback media source** — the signed CloudFront MP4 above: what the
   player streams. It is a bearer URL: whoever holds it can read the file
   until it expires (~4 h), without any cookie. JDownloader works on this.
3. **Official download link** — produced only by Collaborate's *Download
   recording* action (`download-recording` → `getDownloadUrl(id)` in
   Collaborate's code, Phase 7 §1), which exists only when `canDownload=true`.
   **Absent on every recording of the account** (four as of 28 November).

### Comparison with JDownloader's DirectHTTP

DirectHTTP receives address 2, sends a GET (with `Range` for resume or
several connections), and writes the MP4 until the signature expires; after
~4 h it cannot refresh the link by itself (no Collaborate plugin), the user
must copy a new one from the player. Lectra's `ResumableDownloader` does the
same work (Range/If-Range resume, verification) and can additionally ask for
a fresh offer automatically. **Technically**, address 2 could be fed to the
existing engine: a progressive MP4 with ranges, no DRM, a 4-hour window,
renewable by opening the player again. Only the host allowlist would block
it today (`*.cdn.bbcollab.com` is not allowed).

### Authorization: why Lectra does not use the playback source

> **Updated 28 November 2026.** The owner has since clarified that PSB and
> the instructors explicitly authorize downloads for personal revision (an
> official slide at the start of the recordings). The analysis below is kept
> as written on the day; the revised position and the options are in §7.6.

The five questions of §7.2 apply unchanged:

| Question | Answer for these recordings |
|---|---|
| Technical availability | Yes (address 2, no DRM) |
| Student authentication | Yes (course member, session) |
| Institutional authorization | Owner reports a PSB slide and teachers allowing personal revision downloads, subject to partner rules; not in writing in the repository |
| Provider download option | **No**: `canDownload=false` (session setting *Allow recording downloads*, owned by the session's moderator/instructor) |
| Access control | The download control is enforced by Collaborate's interface and API (no download item, no download URL issued); the CDN itself only checks the signature |

Using address 2 as a download source turns a **playback** grant into a
**download** that Collaborate was configured not to issue. A control that is
only enforced in the interface is still the provider's control, and the
person who owns it for each session is the instructor. As a feature
distributed to students of any institution, it would apply to every
recording whose instructor disabled downloads, whatever the local rules.
This is the "disabled downloads" case that CLAUDE.md and the owner's own
rules exclude (no bypass of an effectively applied restriction, no playback
token reused outside its context). The institutional permission the owner
reports is real and relevant, but it does not change the provider setting
for these sessions, and Lectra cannot verify it per recording.

**Conclusion:** address 2 is **not** integrated into acquisition, in debug
or release. The authorized path stays the official one (address 3), already
implemented. Since the teachers say they allow downloads, the decisive and
quick step is for them to tick *Allow recording downloads* (Session settings
› Recording) — after which Lectra downloads automatically, with no technical
step for the student.

### Findings that do lead to changes

1. **Host allowlist for the official path.** The recording CDN is
   `ultra-au-prod-sms.cloudfront.cdn.bbcollab.com`, which
   `RecordingDownloadPolicy` would reject (it allows `au.bbcollab.com`,
   `au-lti.bbcollab.com` and `*.cloudfront.net`). If Collaborate's official
   download URL is on the same CDN when downloads are allowed, Lectra would
   refuse it. Proposed: allow this exact host for **offered** downloads only.
2. **"Open in player" intermittent.** On the first opening in a fresh
   WebView, the Collaborate list stayed inside Learn's iframe and Lectra did
   not trigger *Watch now*; the second attempt worked. To investigate.
3. **Helping the student ask.** For *Download not allowed*, a button that
   prepares an email to the instructor (sent by the student) asking to enable
   *Allow recording downloads* for personal revision.

Owner decision (28 November 2026): apply fixes 1 and 2 (done in Phase 7.5
below); fix 3 is **not** built for now.

## Phase 7.5: authorized source discovery, CDN host, Open in player (28 November 2026)

Approved by the owner after the 7.4 investigation: fix the host policy for
official downloads from the Collaborate CDN, fix "Open in player" for good,
keep the existing HTTP engine with a clear separation between **discovering
an authorized source** and **downloading** it, and prepare for direct MP4
sources that an institution officially authorizes. Not built: the "Ask your
instructor" button.

### 1. Discovery and download are separate (`acquisition/AuthorizedSource.kt`)

| Step | Code | Responsibility |
|---|---|---|
| Discovery | `SourceDiscovery.discover(kind)` → `DiscoveryResult` (`Found(AuthorizedSource)`, `Denied`, `SignedOut`, `NoAnswer`) | Finds a source an authority explicitly offers for download, in the student's session. Only a discovery creates an `AuthorizedSource`, and every source names its `DownloadRoute`. |
| Download | `ResumableDownloader` over `HttpDownloadTransport` (unchanged engine) | Fetches the bytes (Range / If-Range, fresh source on expiry, verification). Every hop, redirects included, is checked against the host policy of the source's route, `DownloadHosts.forRoute(route)`. The transport has no default policy. |

Routes (`DownloadRoute`):

- `PROVIDER_DOWNLOAD_ACTION`: Collaborate's own *Download recording*
  (`CollaborateOffer`, unchanged rules: clicked only when Collaborate's
  current `canDownload` is `true`). Hosts: `au.bbcollab.com`,
  `au-lti.bbcollab.com`, **`ultra-au-prod-sms.cloudfront.cdn.bbcollab.com`**
  (exact; fix 1) and `*.cloudfront.net` (kept from 7.2 until a real offered
  download shows where the official link points; to narrow then).
- `INSTITUTION_PUBLISHED_FILE`: a direct file (for example an MP4) that the
  institution itself publishes for download — a lecture file in a course, or
  an official direct link. Allowed hosts come from that institution's
  `InstitutionDownloadProfile` (exact hosts only; part of the Phase 10
  institution profiles). **PSB's profile allows no host** today: no such
  source has been observed. No discovery implements this route yet; it will
  be written only with real evidence of such a source (for example Phase D3
  Course Resources, or a link list PSB publishes), one source at a time.

Safeguards in code (unit-tested, `DownloadHostPolicyTest`):

- An institution profile **cannot list any `*.bbcollab.com` host**: the
  download permission of a Collaborate recording belongs to Collaborate's own
  setting, so an institution route can never become a way around
  `canDownload`. A playback URL is never an authorized source, whatever its
  host.
- Hosts are matched exactly (suffixes must cover a registrable domain), HTTPS
  on port 443 only, no user info; lookalikes are refused.
- `AuthorizedSource` and `DiscoveryResult` never print their URL; the URL
  stays in memory. The only new log (debug builds, tag `LectraAcquisition`)
  is the route name.

Allowing the CDN host does not open a path for playback media: URLs reach
the downloader only from a discovery, and `CollaborateOffer` never opens the
player, never reads media requests and accepts a navigation only after it
clicked Collaborate's download item for a row whose `canDownload` is `true`.

### 2. "Open in player" (Courses)

**Reproduced before the fix** (installed 7.4 build, owner's account, recording
of 2 h 20): after a cold start, *Open in player* left the module on
"Reading <module name>…" for more than 40 s and no player
opened (4 of 4 cold or warm attempts by script, one confirmed by screenshots).
The hidden page had reached the Collaborate list (host and path checked,
nothing else read), so the stall was in Lectra.

**Cause.** A module read was a chain of delayed callbacks: Learn's launch
page tried once, 1.2 s after load, to promote Collaborate's iframe, then a
parser ran 3 s later and on the list's own `onPageFinished`. The parser
returned silently whenever the page was on any other address — such as an
intermediate LTI hop, or Learn before the iframe existed — and nothing
restarted it, because onward hops do not always report `onPageFinished`. The
module stayed busy forever, so the pending *Open in player* never ran. The
*Watch now* click also depended on a popup permission armed at the tap,
before the module read, which could expire before Collaborate's asynchronous
`window.open`.

**Fix.**

- `catalog/ModulePageRead` (pure, unit-tested): each module read polls the
  page about once a second, promotes the iframe as soon as it exists
  (`web/CollaborateLaunch.PROMOTE_FRAME_SCRIPT`, at most one navigation per
  page), keeps waiting through intermediate hops, reads the list only after
  it has seen **its own** course's Learn page (never the previous module's
  list), accepts an empty list only after 8 reads, and gives up after 45 s
  with the error banner instead of staying "Reading…". A newer navigation
  replaces the read; its result is delivered once. On error, a pending open
  is dropped rather than opened later by surprise.
- `catalog/PlayerOpenAttempt` (pure, unit-tested): the screen asks the list
  every 250 ms whether *Watch now* has its playback link (presence only,
  never the value); when ready, it arms the one-shot popup gate **at the
  click**, clicks, and waits up to 8 s for the player; up to 3 clicks, 30 s
  in total, then a message: "Collaborate did not open the player. Tap Watch
  now in the list."
- A touch on the visible page also arms the gate, so the student's own tap on
  *Watch now* works as in a desktop browser. The popup target is still
  checked against the navigation allowlist.
- The off-screen `CollaborateOffer` uses the same polling (`follow()`)
  instead of two fixed attempts at 1.5 s and 6 s.

### 3. Validation

Executed: 204 unit tests (26 suites, 0 failures; new: `DownloadHostPolicyTest`,
`ModulePageReadTest`, `PlayerOpenAttemptTest`, `CollaborateLaunchTest`), lint
on all variants (warnings as errors), `assembleDebug`, `assembleRelease`,
Debug APK installed over the existing app (`adb install -r`).

Phone test of the fix (Lectra Debug, real account, 28 November, after the
owner unlocked the phone), outcome from `LectraPerf` logs and screenshots:

| Run | Module read | Player opened after Watch now was ready | Result |
|---|---|---|---|
| Cold start 1 | 6.0 s (4 recordings) | 0.35 s | Collaborate player ("Loading recording") |
| Cold start 2 | 6.0 s | 0.30 s | Player |
| Back, then again | 6.0 s (list reloaded) | 0.35 s | Player |
| List already loaded (another recording) | — | 0.28 s | Player |

4 of 4 openings succeeded at the first click (before the fix: 0 of 4). The
log line was then changed to report the click separately ("player: Watch now
clicked (n)"), because the player can open before the click's own callback
returns.

Silence: playback was never started by Lectra and the media volume was not
touched. In the last run the player page stayed open about 12 s and Android
reported an audio output stream of Lectra's WebView as started (Collaborate's
player page); whether anything was audible could not be measured. The page
was closed at once and no further opening was made.

Not verifiable on this account: the official download through the CDN host
(every recording has `canDownload = false`).

## Phase 7.6 study: integrated acquisition under the institution's authorization (28 November 2026)

Study as written before the owner's decision; option C is now implemented (next section). Requested by the owner
after clarifying the authorization.

### What changed in the facts

The owner states that **PSB Academy and the instructors explicitly authorize
downloading recordings for personal revision**; selling and unauthorized
redistribution are forbidden. The authorization is shown on an official
slide at the start of the recordings. The exact wording is to be transcribed
by the owner into the institution profile (below); no recording content is
copied into the repository.

Consequences already applied (Phase 7.5 wording): `canDownload = false` is
presented as what it is, **Collaborate's download option being off** for a
session ("Download option off"), not as an institutional or legal
prohibition. The five questions of §7.2 now read:

| Question | PSB recordings of the owner |
|---|---|
| Technical availability | Yes (progressive MP4, no DRM, §7.4) |
| Student authentication | Yes (signed-in course member) |
| **Institutional authorization** | **Yes, for personal revision** (PSB statement on the recordings' opening slide; no sale, no unauthorized redistribution) |
| Provider download option | Off (`canDownload = false`) |
| Access control | Blackboard sign-in and course membership; the player's media URL is signed per viewer for about 4 h |

The open question is therefore narrower than in §7.4: how Lectra can act on
a real institutional authorization **while keeping Blackboard's access
controls**, when the provider's own download option is off.

### Options

| # | Route | Lectra code | Keeps access controls | Assessment |
|---|---|---|---|---|
| A | PSB (or each instructor) turns on *Allow recording downloads*, ideally as the institution's default in Collaborate | None (route `PROVIDER_DOWNLOAD_ACTION` exists) | Yes | Cleanest; matches PSB's own policy; benefits every student; outside Lectra's control |
| B | Instructors upload the MP4 to the course, or PSB publishes official links | Discovery for `INSTITUTION_PUBLISHED_FILE` (Phase D3) | Yes | Clean; depends on staff work |
| C | **Institution-authorized player source**: for an institution whose profile records an explicit personal-use download authorization, Lectra opens the recording in Collaborate's own player in the student's session, takes the media address that the player received for that recording, and hands it to the existing engine | New discovery + route + consent; engine unchanged | Yes for sign-in and course membership (only recordings the student can open, only a URL issued live to the student's session); **no** for Collaborate's download option, which stays off and is not changed | Integrated and automatic; its legitimacy rests entirely on the institution's authorization, so it must be scoped per institution, recorded, and confirmed by the student |
| D | Hand the media URL to an external tool (copy/paste, JDownloader) | — | Exposes a signed URL outside the app | Rejected: breaks the URL-confidentiality rule |

### Recommended design for C (if the owner approves)

Rules that make C an authorized route rather than a workaround:

1. **Institution rule, not student claim.** `InstitutionAcquisitionPolicy`
   in the institution profile: `personalUseDownloads` with its evidence
   (source: "opening slide of PSB recordings", wording transcribed by the
   owner, date recorded, scope: personal revision, restrictions: no sale, no
   unauthorized redistribution). Off by default for every institution; added
   one institution at a time after evidence (Phase 10 rule). PSB: on, once the
   owner has transcribed the wording.
2. **Separate route.** `DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK`,
   available only when the profile has that policy. Hosts: the provider's
   recording CDN only (`ultra-au-prod-sms.cloudfront.cdn.bbcollab.com`). The
   current safeguard "an institution profile cannot list `*.bbcollab.com`
   hosts" stays for `INSTITUTION_PUBLISHED_FILE`; the new route has its own,
   fixed host list. Collaborate's own download (route A) is always preferred
   when `canDownload` is true.
3. **Blackboard's access controls kept.** The source is discovered live in
   the student's own signed-in session, by opening the recording with
   Collaborate's own *Watch now*; only recordings the student can play; the
   recording ID must match the player that was opened; the result is checked
   by duration (±2 %) as today. Lectra never builds, stores, replays or
   extends a URL or token: an expired link (about 4 h) is replaced by opening
   the player again (fresh source, as for route A). `canDownload` is never
   altered.
4. **Refusals.** No source if the player uses encrypted media (EME) or
   MediaSource segments, if the media host is not the fixed CDN, if the
   student is signed out, or if the institution policy is absent.
5. **Student confirmation (in addition, never instead).** Before the first
   such download: "I will use downloaded recordings for my personal revision
   only. I will not sell, share or redistribute them." Stored per institution
   with the date and the text version; revocable in Settings; jobs of this
   route need it. Plus **terms of use** in About/Settings forbidding sale and
   unauthorized redistribution (Phase 12 completes them).
6. **Transparency.** Courses shows "Download option off · Allowed by PSB for
   personal revision"; Downloads records the route ("PSB personal-use
   policy") per job. No URL, token or cookie is ever logged or saved.
7. **Silence.** The off-screen player is muted before its media loads and
   paused; `mediaPlaybackRequiresUserGesture` stays on.

Work estimate: one discovery class (off-screen WebView reusing
`CollaborateLaunch` and the Watch-now logic), the policy and consent store,
three UI touches, unit tests (policy gating, consent gating, host policy,
refusals) and a phone test on one short real recording.

### Limits and what is not claimed

- C does not change Collaborate's setting; it relies on PSB's statement that
  downloads for personal revision are allowed. If an instructor deliberately
  restricts a particular recording, Lectra cannot see that intent; the
  institution rule should then be narrowed (per course) or removed.
- This is not legal advice. The authority for the rule is the institution's
  own written statement, recorded in the profile.
- Route A remains the recommended first step: asking PSB to make *Allow
  recording downloads* the default would make Lectra download through
  Collaborate's own action, with no special rule.

## Phase 7.6 implementation: PSB personal-revision route (28 November 2026)

Approved by the owner ("proceed with option C for PSB recordings for which
personal downloading is authorized"), with the exact wording of PSB's
official slide:

> Unless prior approval is obtained by lecturers, students are not allowed to
> record (audio or video) lessons. Students are allowed to download and use
> lesson materials from PSB Academy (including lecture recordings and
> presentation slides) only for their personal revision. Different policies
> may apply for lesson materials by our academic and industry partners -
> please check with your School for more information.

The first sentence is about recording live lessons (Lectra never records
lessons). The second is the authorization. The third, the **partner
caveat**, is enforced per module (below).

### How it works

| Piece | Code | Rule |
|---|---|---|
| Institution rule | `acquisition/InstitutionAcquisitionPolicy.kt`: `PersonalUsePolicy`, `InstitutionPolicies.PSB_ACADEMY` | The statement word for word, its source and date. `forLearnHost()` returns it only for `psbacademyedu.blackboard.com`; **no other institution has one** and none is created automatically or by a student. |
| Eligibility (pure, unit-tested) | `AcquisitionEligibility.of(recording, access)` | Collaborate's own download first (`canDownload = true` → `PROVIDER`). Unknown flag → nothing assumed. No institution policy → `OFF`. A restriction in the recording's own title ("do not download", "confidential", "not for distribution", "restricted", …) → `RESTRICTED`. Module not confirmed (partner caveat) → `CONFIRM_MODULE`. Conditions not accepted → `ACCEPT_CONDITIONS`. Otherwise `INSTITUTION`. |
| Student confirmations | `PersonalUseStore` (`files/personal_use.properties`) | Personal-use conditions (`PersonalUseTerms`, version `personal-use-v1`: personal revision only, no sale, sharing, publication or redistribution; "does not replace that permission") accepted once; per account and module, "My lecturer or School confirmed that recordings of <module> may be downloaded for personal revision". No token, cookie, URL or name. Withdraw in Settings › Personal revision. **They never make a recording downloadable on their own**: without the institution rule the answer stays `OFF`. |
| Route | `DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK` | Stored in the job specification (`acquisitionRoute`). Hosts: the recording CDN only (`ultra-au-prod-sms.cloudfront.cdn.bbcollab.com`, exact). Eligibility is checked again when the job runs: a withdrawn confirmation stops the job before any download. |
| Discovery | `acquisition/CollaboratePlayerSource.kt` | Off-screen WebView in the student's own signed-in session: Learn launch page → Collaborate list → the recording's row (refused if Collaborate marks it `restricted`) → Collaborate's own *Watch now* → player. The player address must carry this recording's ID. The media must be a plain MP4 on the CDN: refused if encrypted (EME/DRM) or segmented (MediaSource). The player is silenced: playback is refused in the page, every media element muted, its buffering stopped as soon as the address is known, the WebView destroyed. |
| Download and processing | unchanged `ResumableDownloader`, `HttpDownloadTransport`, processing service | Range/If-Range resume, a fresh source (the player opened again) when the signed address expires, MP4 signature and duration check (±2 %) against the catalog. |
| Confidentiality | everywhere | The signed address stays in memory; `AuthorizedSource`/`DiscoveryResult` never print it; the only log is the route name (debug builds). `canDownload` is never read for permission, never altered. |

### Student experience

Courses shows *Confirm permission* (module not yet confirmed) or *Allowed for
revision* instead of *Download option off*. New lecture adds a **Permission**
section the first time only: PSB's statement, the module checkbox and the
personal-use checkbox; *Start processing* stays disabled until both are
ticked. Afterwards: select a recording, choose Video/Audio/Transcript and the
destination, press Start processing — no DevTools, no URL. (Downloads first
showed "· personal revision" on such jobs; removed in 7.8 to shorten the
lines, the route stays in the job.)

Release builds include this route (it is a product feature, not a debug
tool); it is limited to PSB by the institution rule.

### Validation (28 November 2026)

Executed locally: 218 unit tests (27 suites, 0 failures; new
`InstitutionAcquisitionPolicyTest`, additions to `CatalogStateTest`,
`AcquisitionRulesTest`, `CollaborateLaunchTest`), lint on all variants,
`assembleDebug`, `assembleRelease`.

Executed on the HONOR 600 Pro (Lectra Debug, owner's account, real PSB
recordings of one of the owner's modules). Before the test the owner
confirmed in chat that the lecturer/School allowed downloads for this module
(it is a Coventry University partner programme, so the partner caveat
applies); the confirmation was then ticked in New lecture.

| Check | Result |
|---|---|
| Courses statuses | *Confirm permission* before the module confirmation, *Allowed for revision* after; the *Download option off* chip stays (Collaborate's setting is unchanged) |
| New lecture, first time | Permission section with PSB's statement, module and personal-use checkboxes; *Start processing* disabled until both are ticked |
| New lecture, afterwards | No Permission section: recording → outputs → destination → Start processing |
| Discovery (4 runs) | `authorized source found: route INSTITUTION_AUTHORIZED_PLAYBACK` 10–26 s after start; no URL in any log |
| Full flow, recording_4 (2 h 20), MP4 + M4A + TXT → Google Drive | Downloaded 492,702,919 bytes in about 2.5 min; duration 2:20:53 vs 2:20:54 listed (check passed); processing interrupted once by Android ("The phone stopped Lectra", after the USB link dropped), *Resume* continued the transcript from 55 %; uploaded and **verified by Drive** (MD5 and size): MP4 492,479,634 B, M4A 61,995,208 B, TXT 89,117 B; local copies deleted after verification (owner's setting) |
| Download progress and ETA, recording_3 (2 h 41) | 0 → 21 → 44 → 91 % in about 110 s, "About 2 min left" then "Less than 1 min left"; M4A completed |
| Resume of the download, recording_2 (2 h 37) | `kill -9` at 58 % (partial file 331,443,140 B kept) → *Interrupted · download resumes where it stopped* → *Resume*: a fresh source from a new player opening, the remaining bytes in under 40 s (a full download takes about 110 s, so the part was reused); duration check passed; M4A 74,373,080 B |
| Cancel during the download, recording_1 | Cancelled at 45 MB: status CANCELLED, private staging folder (and its partial) deleted |
| Silence | Android's "Playback activity" log for the whole session (18:59 onwards, all four discoveries) has **no player of Lectra at all**; media volume untouched |

Observations:

- After a resume, the transcription ETA starts too low ("Less than 1 min
  left" at 55 %) and converges in about 2 minutes (5 min, correct). Existing
  ETA logic, not changed in this phase.
- The owner's default destination was switched to *My phone* for the
  resume/cancel tests and restored to Google Drive; default outputs Audio.
  Test outputs kept: recording_3 and recording_2 M4A in Downloads/Lectra
  (owner's lectures; deletable from Lectra's Downloads).

Not verified: a recording whose title announces a restriction, a recording
Collaborate marks `restricted`, and an encrypted (DRM) or segmented player —
none exists in the owner's courses (unit tests only for the rules).

## Phase 7.7: consolidation before merging PR #6 (28 November 2026)

Requested by the owner after accepting the real download and processing of
authorized PSB recordings.

### 1. Responsible Use Agreement (first launch)

Finding: the agreement the owner had asked for earlier **did not exist** in
the code or the Git history (the request had not reached this repository).
Implemented now from the owner's specification:

| Requirement | Implementation | Checked on the phone |
|---|---|---|
| Checkbox unchecked by default | `ResponsibleUseScreen` (`rememberSaveable` false) | Yes |
| *Agree & Continue* disabled until accepted | `Button(enabled = checked)` | Yes: a tap without the checkbox does nothing |
| No access to Lectra without acceptance | `MainActivity` shows only the agreement (or an empty surface while it is read) until accepted; Back leaves the app | Yes: Back → launcher; relaunch → agreement again |
| Version and date stored locally | `settings/ResponsibleUseStore`, its own DataStore (`responsible_use`), version `rua-v1` + epoch ms; separate from other preferences so saving them can never remove it | Yes: "Accepted on 28 Nov 2026 20:01:07 (version rua-v1)" |
| Accessible from Settings | Settings › About › *Responsible Use Agreement* (text, version, date) | Yes |
| Lectra and Lectra Debug, any institution | No build-type or institution condition | Debug tested; Release shares the code |
| Accounts, sessions and files preserved | Only a new key is written | Yes: Blackboard *Connected*, Google account, job history intact after acceptance |

The agreement states it is **not a permission**: downloads still need the
provider's option or an institution's recorded authorization (route rules of
§7.6 unchanged). The text (`ResponsibleUseAgreement`) is a first version for
the owner to review; a new `VERSION` asks every user again.

### 2. ETA after a resume

Cause: each stage's estimate started at the first progress report, often 0,
and a resumed stage then jumps to its restored point (partial download,
transcript checkpoint, confirmed upload bytes); that jump was counted as
speed, giving "Less than 1 min left" at 55 %. Fix in `RateEstimator`: before
a first estimate exists, a jump above 2 % within 3 s, or above 10 % at once,
becomes the new starting point; until real speed is measured the stage shows
*Calculating remaining time*. Unit tests cover download, transcript (slow
model load before the checkpoint) and upload resumes. Phone: download resumed
after `kill -9` at about 55 % → first estimate at 66 % "Less than 1 min
left", and the download indeed finished about 30 s later (correct).
Transcript and upload resumes: unit tests only (no new long run, as asked).

### 3. Queue of several recordings

Phone: recording_1 (Audio) and recording_3 (Video) queued together; the
first was killed during its download and resumed; the queue then started
the second job by itself; both completed, staging folders deleted.
Multi-selection skipped a recording already processed with the same outputs
(duplicate rule) instead of queueing it twice.

### 4. Google Drive folders with the real Google Picker

The owner reconnected the second Google account for this test (adding it made
it the default account; to restore). Finding by the owner: in Google's
picker a single tap **opens** a folder; selecting it needs a **long press**,
then Select — students would not guess it. Fix: `DrivePickerHint` is shown
before the picker (Settings › Change, New lecture › Change); checked on the
phone (Cancel does not open Google's screens). Result with the real picker:
the owner chose the folder *Lectra test* for the second account; Lectra saved
it for that account only, the first account's folder was unchanged (same
folder ID). Restored afterwards: second account back to *My Drive/Lectra*,
primary Drive account selected by default, Google Drive destination, Audio output
(checked in the stored preferences).

### 5. Access controls, signed URLs, restrictions

- Every log call reviewed: only route names, timings, categories, cookie
  metadata (debug); job messages never include an exception message from the
  network stack (class name only).
- Signed media addresses: in memory only (`AuthorizedSource` and
  `DiscoveryResult` never print them); `download.properties` holds a
  validator (ETag/Last-Modified), never a URL.
- Restrictions: title words, Collaborate's `restricted` row flag, DRM,
  segmented media, unknown `canDownload`, missing institution rule: unit
  tests; none exists in the owner's courses.
- Git history scanned for tokens, cookies, signed URLs, keys, media and
  models: none.

### 6. General review

- Temporary files: `files/imports` keeps only the staging folder of a
  failed, retryable job (by design); work folders are emptied after each job.
- Sessions: Blackboard stayed connected through reinstalls, force-stops and
  the agreement.
- 223 unit tests (28 suites, 0 failures), lint (warnings as errors) on all
  variants, `assembleDebug`, `assembleRelease`.

## Phase 7.8: UX/UI and performance finish (28 November 2026)

Requested by the owner before merging PR #6. No redesign; the acquisition
engine and Whisper are unchanged.

### 1. First launch: "Study responsibly."

The first-launch screen is now short: the Lectra mark, *Study responsibly.*,
*Only download materials you have permission to use. Keep them for personal
study, not for sale or unauthorized sharing.*, an unchecked *I understand and
agree.* checkbox, *Get started* (disabled until ticked), a *Read the full
terms* link and, discreetly at the bottom, *Made by Lou-Ming*. The full terms
stay in Settings › About. The accepted wording changed, so the version is now
`rua-v2`: on the phone the screen came back once although `rua-v1` had been
accepted (version handling checked). Institutional checks (§7.6) unchanged.

### 2. Google Drive logo

The Material "cloud" icon (which looked like OneDrive) is replaced everywhere
by the Google Drive product logo, a full-colour vector
(`res/drawable/ic_google_drive.xml`), never tinted (`ListRow(iconTint =
Color.Unspecified)`): Home, New lecture (account), Settings (accounts and
Drive folders), Downloads (uploaded jobs). It only identifies Google Drive
features, as Google's brand rules allow for apps that integrate Drive; it is
not Lectra's mark. `ic_cloud.xml` was removed (no other use).

### 3. Creator credits

Settings › About ends with *Made by Lou-Ming* / *Built for students, by a
student.* and two icon links (GitHub mark, LinkedIn logo in LinkedIn blue)
to https://github.com/Maxime35510 and
https://www.linkedin.com/in/lou-ming-dastot/, opened in the browser. Version
information and existing licence notes (icon sources, docs/DEPENDENCIES.md)
are unchanged; Lectra has no in-app licences screen yet (Phase 12).

### 4. Polish and performance

| Change | Why | Measured |
|---|---|---|
| Session check (CookieManager + probe WebView) started just after the first frame; Home shows *Checking your session…* meanwhile | Loading Chromium on the main thread delayed the first screen | Cold start (`am start -W`, Lectra Debug, median of 5): **489 ms → 369 ms** (−25 %); session still reported *Connected* |
| Lists show the recording's own name: *recording_4 · Distributed Systems* (Downloads, Home; fictitious module name), *recording_4* (Courses, New lecture) | Every Collaborate title starts with the module name: all rows were cut to the same prefix | — |
| E-mail addresses wrap after "@"; shorter subtitles (*Default account*, *Accepted 28 Nov 2026 · 1 module*), Drive folder rows titled by account, shorter Privacy text, no "personal revision" on every Downloads line | Text was cut in the middle of words and wrapped on 3–4 lines | — |
| Status and navigation bar icons follow Lectra's own theme | With Lectra in Light and the phone in Dark, the status bar icons were white on white | Checked on the phone, both themes |
| Downloads: row actions remembered; queue and history rows get a time that changes once a minute | While a job runs the screen ticks every second and every row was recomposed | Scrolling 26 jobs: p50 5 ms, p99 13–18 ms, ≤ 0.5 % janky frames, before and after (no scroll problem to fix) |
| Tab cross-fade 150 ms in / 90 ms out (was the default) | Quicker navigation, no motion added | — |

Not changed after measurement: memory (about 207 MB PSS on Home, mostly the
WebView/Chromium needed for Blackboard), Courses cache rules (Phase 7.3).

### 5. Validation

225 unit tests (28 suites, 0 failures), lint, `assembleDebug`, `assembleRelease`; on the phone:
first-launch screen (unchecked box, disabled button, version re-ask,
acceptance), both themes, all five screens, Drive logo, credits, startup and
scrolling measurements. Owner's preferences restored (theme System, Audio,
Google Drive, with the primary account selected).

## Follow-up (17 December 2026): Collaborate's list is paginated

Collaborate's recordings list in a module shows **ten recordings per page**
(newest first, footer *Page 1 of N*, pager buttons
`.recording-pagination button[ng-click="pagination.nextPage()"]` and
`prevPage()`). Lectra read page 1 only, so modules with more than ten
recordings lost their oldest ones in Courses and in background checks, and an
older queued recording could not be found by the player route. Since v1.0.0,
`RecordingsList.SCRIPT` reads every page and `CollaborateLaunch.seekScript`
finds a recording's row on any page; authorization checks are unchanged.
Evidence: [FINAL_ENGINEERING_AUDIT.md](FINAL_ENGINEERING_AUDIT.md).
