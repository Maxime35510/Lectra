# Project status — 28 November 2026

## Current phase

**Phase 7.5 (authorized source discovery, Collaborate CDN host, Open in
player)** is implemented on branch `phase-7-recording-engine` (draft PR #6),
after the 7.4 investigation of the player's media source and Phase 7.3
(Courses cache, per-account Drive folders, session check). Phase 7.2
(acquisition engine) was accepted by the owner on the technical side; the
**real Blackboard download is not validated** and remains a priority.
Do not merge PR #6, start Phase 8 or any backlog feature without the owner's
approval. Vision: [PRODUCT_VISION.md](PRODUCT_VISION.md); approved future
features: [FEATURE_BACKLOG.md](FEATURE_BACKLOG.md).

## Status by feature

| Feature | Status | Evidence |
|---|---|---|
| Blackboard sign-in, persistent session | Tested | Survives `force-stop` (28 Nov); Blackboard expires it after about 3 h without activity |
| Courses: saved catalog at once, background reads only when needed, open modules and scroll kept, offline, cache kept on error | Implemented, tested (Phase 7.3) | Before: 4 reads for 4 showings (4.1–6.2 s each); after: 0 |
| Collaborate `canDownload` / captions flags | Tested | Four real recordings (one new on 28 Nov): all *Download not allowed*, no captions |
| Courses → outputs → destination → Start processing; background download, progress, ETA, cancel, resume, verification | Implemented, tested with the debug simulated provider (Phase 7.2) | Resume after cut, expired offer and kill: SHA-256 identical to the source |
| **Real Collaborate download** | **Blocked** | `canDownload = false` (instructor setting) |
| Discovery of an authorized source separated from the download (routes: provider download action, institution-published file) | Implemented, unit-tested (Phase 7.5) | Collaborate CDN host allowed for official downloads only; institution route has no PSB host yet (no such source observed) |
| Open in player (Courses) | Implemented (Phase 7.5), **phone test pending** | Defect reproduced on the phone before the fix (module stuck "Reading…", no player); fix not yet run on the phone |
| Playback MP4 as a download source | Not used, by decision | It would bypass *Allow recording downloads* (PHASE_7.md §7.4) |
| Caption download from Collaborate | Implemented, not verified | No captions exist |
| Google Drive: one folder per connected account in Settings | Implemented, tested (Phase 7.3) | Real accounts listed; change isolated on fictitious accounts |
| Local import, Share menu, captions → TXT, Whisper, Drive upload | Tested (Phases 4–7.1) | |
| Automatic processing of new recordings | Partially implemented (rules only) | Not connected |
| Multi-institution architecture | Planned (Phase 10) | FEATURE_BACKLOG C |
| Calendar, player, search, resources, notifications, attendance | Planned | FEATURE_BACKLOG D |

## Blockers

1. **Provider setting:** Collaborate's *Allow recording downloads* is off on
   every recording of the owner's account (four as of 28 November). Lectra
   does not bypass it. Authorized routes: the instructor enables downloads
   and/or captions, uploads the file to the course, or PSB provides it
   through an official channel ([PHASE_7.md](PHASE_7.md) §7.2).

## Validation (28 November 2026)

Phase 7.5: 204 unit tests (26 suites, 0 failures), lint on all variants,
`assembleDebug`, `assembleRelease`, Debug APK installed with `adb install -r`;
before-fix reproduction of *Open in player* on the phone. Not executed yet:
the after-fix phone test (phone locked; owner chose later). Details in
[PHASE_7.md](PHASE_7.md) §7.5.

Phase 7.3:

Executed: 185 unit tests (23 suites, 0 failures), lint on all variants,
`assembleDebug`, `assembleRelease`; phone tests on Lectra Debug: Courses
before/after measurements with the real account, offline (network switched
off and restored), Drive folder rows and isolation, session after
`force-stop`, integrity after resume (synthetic media, simulated provider).
Details in [PHASE_7_3.md](PHASE_7_3.md).

Owner settings restored after the tests: default outputs (Audio),
destination (Google Drive), Google accounts file (same MD5), Wi-Fi and mobile
data on, simulation switches removed. Synthetic test outputs remain in
Downloads/Lectra (*Simulated lecture (synthetic test file)*); they can be
deleted from Lectra's Downloads.

Not executed: a real Collaborate download (blocked); a Drive Picker change on
a real account (tested on fictitious accounts instead).

## Next action

0. Run the *Open in player* phone test of Phase 7.5 (cold start and warm).
1. Owner: ask the instructor or PSB to enable *Allow recording downloads*
   (and captions if possible) on at least one recording, then test Courses →
   Start processing on it. This is the main open priority.
2. Owner: review Phase 7.3 on the phone and decide on PR #6 and the next
   phase.
