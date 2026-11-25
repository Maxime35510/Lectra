# Phase 4 — Authorized media acquisition and audio/video processing

## Summary

| Item | Result |
|---|---|
| Collaborate player format | Progressive MP4 from the Collaborate CDN, H.264 + AAC, no DRM |
| Collaborate download of the owner's recording | **Not offered** (instructor setting): no acquisition from Collaborate |
| Captions / transcript | None for this recording; chat transcript download is offered |
| Local pipeline (import, MP4, M4A, WAV for Whisper) | Implemented and validated on the HONOR 600 Pro with synthetic samples |
| New dependencies | None (Android platform media APIs only) |

## 1. Investigation of the Collaborate player (2026-11-25)

Recording: PSB901XY "recording_1", 02:37:15, opened by the owner's account in
Lectra's debug WebView. The diagnostics were silent: the phone's media volume
was set to 0 and verified, and the `<audio>`/`<video>` elements were muted and
paused through DevTools before any inspection. Nothing was played. Only
sanitized data was printed: hosts, paths with identifiers masked, field names,
codec properties. No URL query string, cookie, token, header or media byte was
read or stored.

### Technical playback capability

| Property | Observed |
|---|---|
| Delivery | Progressive MP4 over HTTPS (`video/mp4`, HTTP 206 range requests) from `ultra-au-prod-sms.cloudfront.cdn.bbcollab.com` |
| Streaming format | Not HLS/DASH, no MediaSource; `kIsStreaming=false` |
| Video | H.264 Baseline, 1728×1080, BT.709, unencrypted |
| Audio | AAC (LC), 48 kHz, stereo, unencrypted |
| Independent audio track | No. The player's `<audio>` element is empty; audio is muxed in the MP4 |
| File size / bit rate | 527,862,950 bytes (503 MiB), about 448 kbit/s total |
| Duration | 9435.37 s (02:37:15) |
| DRM / EME | None (`mediaKeys` null, "Unencrypted" on both tracks) |
| Media access | Time-limited CloudFront cookies delivered to the player in its `data/secure` metadata (a credential, never read by Lectra) |
| Metadata fields (names only) | `streams.WEB`, `extStreams[1]`, `cookies`, `subtitlesInDownload`, `subtitles[]` (empty), `chats[]` (1), `chaptering`, `duration`, `name`… No download-permission field |

### Download authorization

| Where | Mobile WebView | Desktop user agent (vendor's documented workaround) |
|---|---|---|
| Recordings list menu | Watch now, Get link | Watch now |
| Player "Recording menu" | Class Collaborate help | **Download chat**, Class Collaborate help |
| Download recording | Absent | **Absent** |
| Captions | "No captions" / "Captions not available" | Same |

Class Collaborate's documentation says that participants can download a
recording only when the session's moderator enabled **Allow recording
downloads**. The option then appears in the player's Recording menu, and
captions are downloadable when they exist. The vendor also notes that mobile
browsers can hide the download option, which is why the desktop check above
was made. In desktop mode the menu shows "Download chat" but not "Download
recording". This shows that the official interface offers downloads where they
are allowed, and that the recording download is **disabled by the instructor**
for this recording.

**Conclusion.** Playing the recording is technically possible, and the media
is unencrypted. Downloading it is **not authorized**. Lectra must not fetch the
MP4 with the player's CloudFront cookies, replay the `data/secure` request, or
use tools that add a download button. That would bypass the instructor's
setting. Phase 4 therefore implements the pipeline for **authorized local
files**. Collaborate acquisition stays blocked until a recording whose
Recording menu shows "Download recording" is available for testing.

### Audio-only acquisition

Collaborate offers no separate audio rendition. Where a download is authorized,
the official download is the MP4. Audio-only is then obtained **locally**, by
copying the AAC track into an M4A without re-encoding (lossless, seconds per
hour). Fetching only audio byte ranges from the CDN would not be an official
option and is not done.

### Sources

- Class support: [Participant recordings](https://support.class.com/s/article/Participant-Recordings?language=en_US),
  [Moderator session settings](https://support.class.com/s/article/Moderator-Session-Settings?language=en_US),
  [Downloads on mobile](https://support.class.com/s/article/Unable-to-download-Collaborate-recordings-on-mobile-devices?language=en_US)
- University guides consistent with it: [CUNY QC](https://support.qc.cuny.edu/support/solutions/articles/15000020067-blackboard-collaborate-ultra-recordings),
  [GMU](https://its.gmu.edu/knowledge-base/downloading-blackboard-collaborate-recordings-and-files),
  [UAMS](https://educationaldevelopment.uams.edu/elearning/blackboard/blackboard-how-to/downloading-recordings-with-collaborate-ultra)
- Open-source tools reviewed and **not used**:
  [PyCollab](https://github.com/zerausolrac/PyCollab) (MIT) and its fork
  [BulkExportBBCollaborateRecordings](https://github.com/SimonXIX/BulkExportBBCollaborateRecordings)
  need institution-level Learn REST and Collaborate API credentials, so they are
  administrator tools. Browser add-ons that add a "Download recording" item
  ignore the instructor's setting and are out of bounds for Lectra.

## 2. Technical choice

| Option | Fit | Size / maintenance | Decision |
|---|---|---|---|
| `MediaExtractor` | Reads MP4/M4A/MP3 tracks and samples, streaming | Platform, 0 KB | **Used** (probe, remux, decode input) |
| `MediaMuxer` | Writes MP4/M4A from compressed samples (H.264, H.265, AAC) | Platform, 0 KB | **Used** (lossless MP4 and M4A) |
| `MediaCodec` | Hardware/software decoders; AAC and MP3 decoding to PCM | Platform, 0 KB | **Used** (WAV for Whisper) |
| Media3 Transformer/Muxer | Higher-level transcoding and editing; would help for re-encoding (e.g. MP3→AAC) | Several MB, frequent releases | Not needed now |
| FFmpeg | Universal, but native, large, licence obligations | Tens of MB, LGPL/GPL | Excluded; no requirement justifies it |

Resampling to 16 kHz is done in pure Kotlin (`StreamingResampler`:
windowed-sinc, Blackman window, polyphase table, anti-aliasing low-pass). It is
JVM-tested and processes audio in constant memory.

## 3. Implementation

- **Entry point:** main screen › *Process a local media file* › Android's
  document picker (`ACTION_OPEN_DOCUMENT`, `video/*` and `audio/*`). No storage
  permission is needed.
- **Probe** (`MediaProbe`): name, size, duration and tracks, shown before any
  processing. The display name is untrusted and sanitized
  (`FileNames.sanitizeBase`).
- **Outputs, selectable** (`MediaCapabilities` explains why an output is
  unavailable):
  - *Video (MP4)*: lossless remux of the first video track and the first audio
    track (H.264/H.265/MPEG-4 + AAC).
  - *Audio (M4A)*: lossless copy of the AAC track.
  - *Transcription audio (WAV 16 kHz mono 16-bit)*: decode (MediaCodec), then
    downmix, resample and write in a stream. This is the format whisper.cpp
    expects (Phase 5).
- **Lossless detail:** AAC encoders add a priming packet with a negative
  timestamp. All tracks are shifted by the same offset, so this packet is kept
  and A/V sync is unchanged. Verified by packet-level MD5.
- **Temporary files:** work happens in `files/media/.work/<job id>/`
  (app-private, excluded from backups). It is deleted on failure, on
  cancellation, and at the next start if the app was killed.
- **Publication:** only after every output succeeded are the files copied to
  **Downloads/Lectra/** through MediaStore (pending until complete, no
  permission). The private copies are then deleted. If publishing fails, entries
  already published for that job are removed.
- **Disk space:** the peak need (all outputs, plus the largest one twice while
  it is published, plus a 64 MB margin) is checked before starting and shown
  in the UI.
- **Progress and cancellation:** per-step progress bar; *Cancel* stops the
  coroutine within one sample or buffer and deletes partial files.
- **Errors:** user-facing messages without paths, URLs or tokens (unsupported
  file, missing track, decoder failure, not enough space, permission revoked).
- **Background:** the job runs on `Dispatchers.IO` in the ViewModel, and the
  screen stays on while it runs. The foreground service decision remains Phase 7.
- **Delete these files:** removes the published entries from Downloads/Lectra/.

## 4. Validation on the HONOR 600 Pro (Android 17), 2026-11-25

All tests were silent. The media volume was at 0 (verified before and after),
nothing was played on the phone or the PC, and audio was verified through
metadata, packet hashes, spectrum and levels (ffprobe, ffmpeg `-f md5`, numpy
FFT). The samples were synthetic tones generated on the PC (no course content).

| Test | Result |
|---|---|
| 20 s MP4 (H.264 Baseline 1280×720 + AAC 48 kHz stereo, 440 Hz at −12 dBFS) → MP4 + M4A + WAV | Pass. Video and audio packet MD5 identical to the source (939/939 AAC packets after the priming fix); WAV 16 kHz mono, 440.0 Hz, RMS −15.05 dBFS (theory −15.05), spurious −78 dB |
| 15 s M4A AAC 44.1 kHz (1 kHz at −6 dBFS) → M4A + WAV | Pass. M4A MD5 identical; WAV exactly 15.000 s, 1000.0 Hz, RMS −9.03 dBFS (theory −9.03) |
| 10 s MP3 22.05 kHz mono | Pass. MP4/M4A disabled with the reason shown; WAV 10.000 s, 300.0 Hz |
| 10 min MP4 1728×1080 (Collaborate-like) → all outputs | Pass. MD5 identical; WAV 9,600,000 samples (600.000 s); about 25 s end to end |
| 60 min M4A (220 Hz at −14 dBFS) → M4A + WAV | Pass. M4A 14.9 s, WAV 112.6 s (about 32× real time), 57,600,000 samples, RMS −16.99 dBFS (theory −16.99) |
| Memory during the 60 min job (`dumpsys meminfo` at 5, 30, 60 and 90 s) | Stable: Java heap 14–18 MB, native heap about 19 MB, so streaming does not depend on duration |
| Cancel during the WAV step | Pass. "Processing cancelled. Partial files were deleted."; work folder empty; nothing published |
| Delete these files | Pass. Files and MediaStore entries removed |
| Picker cancelled | Pass. No change, no crash |
| Same file processed twice | Pass. MediaStore keeps both files (`… (1).wav`) with a valid extension; this needed the `audio/x-wav` MIME type |
| Unit tests (84 in total, 25 new for Phase 4: DSP, resampler, WAV, rules, sizes, file names) | Pass |
| Android lint (warnings as errors) | No issues |

**Extrapolation for the 02:37:15 lecture** (not run, as requested): WAV about
5 minutes and 302 MB; M4A under a minute; MP4 remux of 503 MB about 1 to
2 minutes. Peak space is about 1.3 GB, checked automatically.

## 5. Limitations and next decisions

- **Collaborate acquisition is blocked** for the owner's recordings
  (instructor setting). If a downloadable recording appears, Phase 4b can
  accept the provider's own download (WebView `DownloadListener` triggered by
  the user's tap on *Download recording*, with the file then imported into
  this pipeline). This needs a real downloadable recording to test, and the
  owner's approval to use a desktop user agent in the catalog WebView if the
  mobile UI hides the option.
- Re-encoding (for example MP3 → M4A, VP9 → MP4) is not implemented, so those
  outputs are disabled with a reason.
- Processing runs only while Lectra is open (no foreground service before
  Phase 7). A job interrupted by the system is discarded and must be restarted.
- A sample-rate change in the middle of a stream is rejected (rare; reported).
- Whisper transcription is Phase 5 and has not been started.
