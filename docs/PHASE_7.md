# Phase 7: Blackboard Recording Engine

## Summary

| Item | Result |
|---|---|
| Recording download offered by Collaborate on the owner's recordings | **No.** `canDownload = false` on three available recordings (instructor setting); the detailed phone inspection below covered two |
| Captions or transcript offered | **No.** No uploaded, embedded or automatic (ASR) captions |
| Blackboard recording → TXT on a real recording | **Not possible.** Blocked by the provider's settings, not by Lectra |
| Download availability shown in Courses | Now read from Collaborate's own flag: *Download not allowed* / *Download allowed* / *Download unavailable* (unknown) |
| "Open in player" | Defect found and fixed (race with Collaborate's link loading) |
| Import from Android's Share menu (audio, video, VTT/SRT) | Implemented |
| WebVTT/SRT captions → timestamped TXT (no Whisper) | Implemented |
| Lecture metadata in the TXT header | Implemented (title, module, recording date, duration when known) |
| Duplicate prevention | Implemented (content fingerprint; recording ID for Blackboard) |
| Automatic transcription of new recordings | Rules written and tested; not connected (nothing can be downloaded) |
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
| Download allowed | `canDownload = true` (not queueable: acquisition is not implemented, see §5) |
| Download unavailable | Flag not readable (page changed): nothing assumed |

The New lecture screen explains why, in one sentence, and what to do: ask the
instructor to allow downloads or add captions, or import a copy received
with permission. "Add to queue" stays disabled; nothing pretends otherwise.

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
Module: Distributed Systems    (Blackboard jobs, later)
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

- **Acquisition of a Blackboard recording** (download through Collaborate's
  own download item, then the existing pipeline): not implemented, because no
  recording with `canDownload = true` exists on the owner's account to build
  and test it against. Design when it exists: the student taps Collaborate's
  own download item (desktop mode if needed, with the owner's approval); the
  WebView's `DownloadListener` receives the file, which goes into the same
  private import folder and queue. The download URL is a credential: never
  logged or stored.
- **Caption download from Collaborate:** same reason (no recording has
  captions).
- **Older recordings:** Collaborate's list shows "Recent Recordings" by
  default; "Recordings In A Range" exists. Lectra reads the default view only.
