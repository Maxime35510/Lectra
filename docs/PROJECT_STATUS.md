# Project status — 27 November 2026

## Current phase

**Phase 7.2, Recording Acquisition Engine**, on branch
`phase-7-recording-engine` (draft PR #6). Phases 1–6 are complete. Do not
start Phase 7.3 or Phase 8, or merge PR #6, without the owner's approval.
The definitive vision is in [PRODUCT_VISION.md](PRODUCT_VISION.md), approved
future features in [FEATURE_BACKLOG.md](FEATURE_BACKLOG.md).

## Status by feature

| Feature | Status | Evidence |
|---|---|---|
| Blackboard sign-in, persistent session | Tested (Phase 2) | **Session currently expired on the phone**: the owner must sign in again (see below) |
| Courses catalog, NEW detection, multi-selection | Tested | Real account; cache defects documented (backlog B1) |
| Collaborate `canDownload` / captions flags | Tested | Three real recordings: *Download not allowed*, no captions |
| Courses → outputs → destination → Start processing (queued at once, several recordings) | Implemented, tested with the debug simulated provider | Synthetic MP4, 27 Nov 2026 |
| Background download stage (foreground service, screen off) | Implemented, tested (simulated provider) | 245 MB synthetic file |
| Real progress, ETA, cancel, cleanup | Implemented, tested (simulated provider) | Cancel bug found and fixed in this session |
| Resume after a cut, an expired link, a process kill | Implemented, tested (simulated provider) + unit tests | Resumed from 179 MB |
| File verification (size, MP4 signature, probe, duration) | Implemented, tested (simulated provider) + unit tests | |
| Duplicate prevention for recordings | Implemented, tested | *Already processed … Process again?* |
| Provider refusal, expired session messages | Implemented, tested (simulated provider) | |
| **Real Collaborate download** | **Blocked** | `canDownload = false` on every recording of the account (instructor setting) |
| Caption download from Collaborate | Implemented, **not verified** | No recording has captions |
| Wi-Fi only for recording downloads | Implemented, unit-tested only | |
| Drive destination for an acquired recording | Implemented (unchanged Phase 6 stage), not re-run | Avoids test files in the owner's real Drive |
| Local import, Share menu, captions → TXT, Whisper, Drive | Tested (Phases 4–7.1) | |
| Automatic processing of new recordings | Partially implemented (rules only) | Not connected |
| Courses cache fixes, per-account Drive folders in Settings | Planned (Phase 7.3) | FEATURE_BACKLOG B1, B2 |
| Multi-institution architecture | Planned (Phase 10) | FEATURE_BACKLOG C |
| Calendar, player, search, resources, notifications, attendance | Planned | FEATURE_BACKLOG D |

## Blockers

1. **Provider setting:** Collaborate's *Allow recording downloads* is off on
   the owner's recordings. Lectra does not bypass it (no playback URL used as
   a download, no altered flag, no replayed token). Authorized routes: the
   instructor enables downloads (and/or captions), or uploads the file to the
   course, or PSB provides it through an official channel. Details in
   [PHASE_7.md](PHASE_7.md) §7.2.
2. **Blackboard session expired on the phone** during the 27 November
   tests (after a `force-stop` of Lectra Debug; cause not proven, Phase 2 had
   shown the session survives `force-stop`). The owner must sign in again in
   Lectra Debug (Home › Connect).

## Validation of this phase (27 November 2026)

Executed: 173 unit tests (21 suites, 0 failures), `lint` on all variants,
`assembleDebug`, `assembleRelease`; phone tests on Lectra Debug with
synthetic media through the debug-only simulated provider (full flow, screen
off, cut, expired offer, kill and resume, cancel, refusal, expired session,
duplicate); real Courses check (three recordings still *Download not
allowed*). The owner's default outputs (Audio) and destination (Google
Drive) were restored after the tests; the simulated provider files were
removed from the phone. Test outputs remain in Downloads/Lectra
(*Simulated lecture (synthetic test file)*): they can be deleted from
Lectra's Downloads.

Not executed: a real Collaborate download (blocked), real captions, Drive
destination for an acquired recording, metered network with *Wi-Fi only*,
the real off-screen offer probe (no session).

## Next action

1. Owner: sign in to Blackboard again in Lectra Debug; ask the instructor or
   PSB to enable *Allow recording downloads* (and captions if possible) on at
   least one recording, then test Courses → Start processing on it.
2. Owner: review PR #6 and decide whether Phase 7.2 can be accepted with the
   real-download check pending, and whether Phase 7.3 (Courses cache,
   per-account Drive folders) may start.
