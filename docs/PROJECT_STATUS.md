# Project status — 26 November 2026

## Current phase

Phase 7.1, Blackboard Recording Engine, is partially implemented on branch
`phase-7-recording-engine`. Phases 1–6 are recorded as completed in ROADMAP.
Do not start Phase 8 or merge the Phase 7 PR without the owner's approval.

## Operational now

- Blackboard sign-in, Collaborate catalog and player, existing local media
  processing, on-device Whisper, queue/history, notifications and Google Drive
  upload are inherited from earlier phases. The owner's session and Google
  grants must remain intact.
- Phase 7 detects Collaborate's per-recording download/caption availability.
  Unknown availability fails closed. The player-opening race was fixed.
- Android Share and file-picker import accept authorized local audio/video and
  VTT/SRT captions. Caption conversion produces a timestamped TXT without
  Whisper. Metadata headers, duplicate checks, and private import staging are
  implemented. The automatic transcription policy is tested but not connected
  to the UI or scheduler.

## Blocked or unverified

- An acquisition path is implemented for `canDownload=true`: it invokes
  Collaborate's official download action and streams the offered MP4 into
  private staging before queuing the existing pipeline. It has not been
  exercised on a real allowed recording. `canDownload = false` on all three
  recordings the owner and Claude investigated. Playback over a signed CDN
  URL is technically possible but is not a download offer.
- No captions are offered on the two recordings inspected in detail. The
  third recording's caption state is not independently documented here.
- Courses selection and the output/destination UI are connected to this
  acquisition path. Direct Blackboard end-to-end processing remains
  unverified and unavailable for the owner's three disabled recordings.
  Local imports use the established processing and delivery path.
- Acquisition currently needs the New lecture screen to remain open until
  the MP4 is staged; transfer resume, acquisition ETA and direct Collaborate
  captions are not implemented. Background media processing begins after
  queueing.
- The owner reports an official PSB slide allowing personal revision
  downloads, subject to partner rules. PSB/course staff should confirm the
  scope for these recordings, private Drive storage and transcription, and
  provide an official download route or enable Collaborate downloads.

## Validation and next action

The initial Phase 7 verification on 26 November 2026 passed 150 unit tests
(18 XML test suites), `lintDebug`, `assembleDebug` and `assembleRelease`.
Claude also reported phone checks. See PHASE_7.md for the detailed inspection
and acceptance gaps.

Phase 7.1 local tests now pass: 153 tests across 20 suites, zero failures.
The updated Debug APK was installed over the existing app. Courses refreshed
under the retained Blackboard session and showed all three recordings as
Download not allowed; Google Drive remained connected. The disabled selection
did not navigate to New lecture. The allowed-recording acquisition path has
not been tested against Collaborate because this account has no allowed item.
After an official downloadable recording becomes available, verify the
Collaborate menu and end-to-end output choices, then finish acquisition
background/resume and caption handling before claiming Phase 7 acceptance.
