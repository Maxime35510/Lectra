# Project status — 28 November 2026

## Current phase

**Phase 7.6 (Blackboard download under PSB's personal-revision
authorization)** is implemented on branch `phase-7-recording-engine` (draft
PR #6), after 7.5 (authorized source discovery, CDN host, Open in player),
the 7.4 investigation and 7.3 (Courses cache, Drive folders). **Real
Blackboard recordings are now downloaded and processed** through PSB's
written authorization, with the owner's confirmations; awaiting the owner's
review.
Do not merge PR #6, start Phase 8 or any backlog feature without the owner's
approval. Vision: [PRODUCT_VISION.md](PRODUCT_VISION.md); approved future
features: [FEATURE_BACKLOG.md](FEATURE_BACKLOG.md).

## Status by feature

| Feature | Status | Evidence |
|---|---|---|
| Blackboard sign-in, persistent session | Tested | Survives `force-stop` (28 Nov); Blackboard expires it after about 3 h without activity |
| Courses: saved catalog at once, background reads only when needed, open modules and scroll kept, offline, cache kept on error | Implemented, tested (Phase 7.3) | Before: 4 reads for 4 showings (4.1–6.2 s each); after: 0 |
| Collaborate `canDownload` / captions flags | Tested | Four real recordings (one new on 28 Nov): Collaborate's download option off on all (shown "Download option off"), no captions. PSB itself allows personal-revision downloads (owner, opening slide) |
| Courses → outputs → destination → Start processing; background download, progress, ETA, cancel, resume, verification | Implemented, tested with the debug simulated provider (Phase 7.2) | Resume after cut, expired offer and kill: SHA-256 identical to the source |
| Collaborate's own download action (`canDownload = true`) | Implemented, not verifiable | `canDownload = false` on every recording of the account |
| Discovery of an authorized source separated from the download (routes: provider download action, institution-published file) | Implemented, unit-tested (Phase 7.5) | Collaborate CDN host allowed for official downloads only; institution route has no PSB host yet (no such source observed) |
| Open in player (Courses) | Implemented, tested (Phase 7.5) | Before: 0 of 4 openings (module stuck "Reading…"); after: 4 of 4, player 0.3 s after Watch now was ready |
| **Blackboard download under PSB's personal-revision authorization** | **Implemented, tested on real recordings (Phase 7.6)** | Real 2 h 20 recording: download, MP4 + M4A + TXT, Google Drive verified; progress, ETA, resume after kill, cancel, silence checked (PHASE_7.md §7.6) |
| Caption download from Collaborate | Implemented, not verified | No captions exist |
| Google Drive: one folder per connected account in Settings | Implemented, tested (Phase 7.3) | Real accounts listed; change isolated on fictitious accounts |
| Local import, Share menu, captions → TXT, Whisper, Drive upload | Tested (Phases 4–7.1) | |
| Automatic processing of new recordings | Partially implemented (rules only) | Not connected |
| Multi-institution architecture | Planned (Phase 10) | FEATURE_BACKLOG C |
| Calendar, player, search, resources, notifications, attendance | Planned | FEATURE_BACKLOG D |

## Blockers

None for PSB recordings. Collaborate's own *Allow recording downloads* stays
off on every recording of the account; Lectra does not change it and uses
PSB's personal-revision authorization instead (PHASE_7.md §7.6). Other
institutions have no such rule and are not enabled.

## Validation (28 November 2026)

Phase 7.6: 218 unit tests (27 suites, 0 failures), lint on all variants,
`assembleDebug`, `assembleRelease`; on the phone with real recordings: full
flow (MP4, M4A, TXT, Google Drive verified), progress and ETA, resume after
`kill -9` during the download, cancel during the download, silence. Details
and what was not verifiable: [PHASE_7.md](PHASE_7.md) §7.6.

Phase 7.5: 204 unit tests (26 suites, 0 failures), lint on all variants,
`assembleDebug`, `assembleRelease`, Debug APK installed with `adb install -r`;
*Open in player* on the phone before (0/4) and after the fix (4/4). Phone
setting "stay awake while charging" was switched on for the test and
restored to off. Details in [PHASE_7.md](PHASE_7.md) §7.5.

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

0. Owner: review Phase 7.6 on the phone (Courses → recording → outputs → destination → Start processing) and decide on PR #6.
1. Owner: ask the instructor or PSB to enable *Allow recording downloads*
   (and captions if possible) on at least one recording, then test Courses →
   Start processing on it. This is the main open priority.
2. Owner: review Phase 7.3 on the phone and decide on PR #6 and the next
   phase.
