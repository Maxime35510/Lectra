# Project status — 26 November 2026

## Current phase

Phase 7, Blackboard Recording Engine, is partially implemented on branch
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

- Direct Collaborate acquisition is not implemented. `canDownload = false` on
  all three recordings the owner and Claude investigated. Playback over a
  signed CDN URL is technically possible but is not a download offer.
- No captions are offered on the two recordings inspected in detail. The
  third recording's caption state is not independently documented here.
- The one-tap choice of Video/Audio/Transcript and Phone/Drive/Both for a
  Blackboard recording cannot yet complete a job. Local imports can use the
  existing processing and delivery path.
- The owner reports an official PSB slide allowing personal revision
  downloads, subject to partner rules. PSB/course staff should confirm the
  scope for these recordings, private Drive storage and transcription, and
  provide an official download route or enable Collaborate downloads.

## Validation and next action

Local verification on 26 November 2026: 150 unit tests passed (18 XML test
suites), `lintDebug`, `assembleDebug` and `assembleRelease` all completed with
`BUILD SUCCESSFUL`. Claude also reported silent phone checks. ADB sees the
HONOR phone and both Lectra package variants are installed; this continuation
did not rerun the interactive phone flows. See PHASE_7.md for the detailed
inspection and acceptance gaps.
After an official downloadable recording or authorized synthetic fixture is
available, implement acquisition through the provider's offered action,
exercise the end-to-end output choices, then seek the owner's acceptance.
