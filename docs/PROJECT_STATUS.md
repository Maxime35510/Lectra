# Project status — 17 December 2026

> Commit hashes, pull request and CI run numbers in this document refer to
> the private development repository; its history was rewritten for
> publication (docs/PUBLICATION_CHECKLIST.md), so the hashes differ here.

**Lectra v1.0.0 released on 17 December 2026. Maintenance mode.** The owner
approved the public release: this sanitized repository is public, tag
`v1.0.0` points at `0762a07`, the exact source of the published APK, and the
signed APK is on the [GitHub release](https://github.com/Maxime35510/Lectra/releases/tag/v1.0.0). The development repository
`Lectra-dev` stays private. The
[final engineering audit](FINAL_ENGINEERING_AUDIT.md) holds the evidence
(OpenAI Codex's candidate `1.0.0-rc.1`, then Claude Code's independent review
and completion); [RELEASE_NOTES_v1.0.0.md](RELEASE_NOTES_v1.0.0.md) the
user-facing changes.

| Item | Status |
|---|---|
| Published APK | `lectra-1.0.0-build1006-0762a07-release.apk`: package `com.lectra.app`, version 1.0.0, versionCode 1006, built and signed by CI run 6 of this repository (manual run on `0762a07`: lint, unit tests, signed release, pinned-certificate check, all green). SHA-256 `331070f693a5f10c4f1adf3889dc022879ae28c3c426a9d13bb398cfb3123333`. APK Signature Scheme v2, signer `1051bd63…b586a6` (the same key as every earlier Release). Rechecked at publication with `apksigner` and `aapt2`; contents scanned: only the intended credit, GitHub and LinkedIn links, no e-mail address or personal data. No rebuild |
| On the owner's phone | Build 1006 validated by the owner on the HONOR (owner's report). Read-only check at publication: `com.lectra.app` 1.0.0 (1006) installed, first install date 25 Nov 2026 kept |
| Collaborate list paging (10 per page): Courses, background checks, player and acquisition read every page | Fixed and tested on the phone (14 of 14 recordings; page-2 recording opened and its authorized source found) |
| New lecture: unavailable output; recording row buttons | Fixed, tested on the phone |
| Unit tests, lint, Debug and minified Release builds, release APK inspection | Pass (372 tests, 2 skipped) |
| Whisper ARM64 (Armv8-A) | About 11× real time, no regression |
| Google Drive for other students | Google OAuth app **In production** (owner's report, 17 Dec): any Google account can connect, `drive.file` only, both Android clients kept. Brand verification submitted and **pending**: until Google approves it, the consent screen may show Lectra as unverified or without its name and logo. **Not yet tested** with an account that was never a test user ([GOOGLE_SETUP.md](GOOGLE_SETUP.md)) |
| Live class join, second real account, provider-enabled download | Not verified (no opportunity) |
| Privacy review and history cleanup | Done with the owner's approval: rewritten history, rescanned clean, and rechecked before publication: commit metadata, branches, tags, documents, screenshots, CI log and the APK ([PUBLICATION_CHECKLIST.md](PUBLICATION_CHECKLIST.md)) |
| GitHub Actions security | Reviewed before going public: `pull_request` (never `pull_request_target`), so pull requests from forks get no secrets and a read-only token; workflow token read-only by default, write only for the publish job on `v*` tags and manual runs; every action pinned by commit; checkout without persisted credentials. Set after going public: approval required before workflows run for outside contributors, SHA pinning enforced |
| Build numbers in this repository | CI `versionCode` = run number + 1000, above every development build |
| Website | `https://maxime35510.github.io/lectra/`: privacy policy, terms and Search Console verification file kept; *Download APK* and *Source code* links enabled at the release; support e-mail added to the contact sections |
| In-app privacy policy link | Release compliance correction (owner's approval): *Settings › About › Privacy policy* opens the online policy; the *Privacy* notice names Hugging Face and Google Safe Browsing |

Public support e-mail: malamax35510@gmail.com.

**Next:** maintenance mode. Fixes only, each with the owner's approval.
Real-world tests still outstanding: Google Drive with a Google account that
was never a test user, Google's brand verification result, joining a live
Collaborate class, a recording whose Collaborate download option is on, and a
second real student account.

## Current work: Lectra v1 — Join class and Notifications — independent review follow-up

Requested by the owner on 30 November 2026 as the last major features of
Lectra v1 (branch `v1-join-class-notifications`). Details, decisions,
security review and evidence: [PHASE_V1.md](PHASE_V1.md). The independent
review fixes and final verification evidence are in
[PHASE_V1_REVIEW.md](PHASE_V1_REVIEW.md). The owner will decide when to merge.

| Item | Status | Evidence |
|---|---|---|
| Next class on Home, Calendar and Courses | Implemented, tested on the phone | PHASE_V1.md §6 |
| Module ↔ Blackboard course link (suggested from the catalog, confirmed by the student) | Implemented, tested on the phone (real catalog) | *Suggested: matched by module code* → *Linked by you* |
| Class link typed by the student (permanent HTTPS link) | Implemented, unit-tested, tested on the phone | Zoom `pwd=` and `http://` refused |
| Join class (institution pages in Lectra, other sites in the browser) | Implemented, tested on the phone | Course page opened signed in; nothing joined |
| Statuses: *Scheduled* from the timetable | Implemented | Collaborate's *Join open* / *Ended*: **Requires investigation** (PSB uses the course room; not observable before the 8 Dec online class); not shown, not simulated |
| Notification Center (bell on Home, unread count), five tabs unchanged | Implemented, tested on the phone | |
| Class reminders (choice of delays), exact with *Alarms & reminders* | Implemented, tested on the phone | Deep Doze, app killed, screen locked: shown 0.6 s after due time |
| New recording available (Courses, background check after linked classes) | Implemented, tested on the phone | Earlier PSB test while locked; account verification and delay tests in the review follow-up |
| Processing completed / failed, timetable changes | Implemented, unit-tested | Not exercised on the phone in this phase |
| Online class available, new Blackboard announcement | **Deferred** (not shown in the app) | No observable source yet (PHASE_V1.md §5) |
| Expired Blackboard session | Implemented, tested on the phone | One center entry a day per account, no Android alert |
| Sound and vibration, Join from the notification, permission refused, classes moved or removed, exact-alarm access withdrawn, institution isolation | Tested on the phone (1 Dec) | PHASE_V1.md §6, second round |
| Reminders after a reboot | Implemented; **limited on HONOR** | HONOR did not start Lectra after the reboot: reminders re-planned when Lectra opened; Settings says so |
| Unit tests, lint, Debug and Release builds | Pass | See the independent review follow-up for the current results |

New permissions: `SCHEDULE_EXACT_ALARM` (special access the student turns
on; measured need) and `RECEIVE_BOOT_COMPLETED`; new dependency WorkManager
2.12.0 (DEPENDENCIES.md).

**Next:** owner decision on PR #12 after the review fixes and GitHub checks.

## Previous work: Intelligent Student Calendar, milestone 1 (Phase 8) — done and merged

Started on 29 November 2026 at the owner's request: Calendar foundation and
PSB PDF timetable import. The owner validated it and approved the merge:
**PR #11 was merged on 30 November 2026** (merge commit `7fc18ad`).
Details, decisions and evidence: [CALENDAR.md](CALENDAR.md).

### Release after the merge (30 November 2026)

| Check | Result | Evidence |
|---|---|---|
| Default branch clean, CI | Pass | Working tree clean at `7fc18ad`; post-merge CI run #87 green (lint, unit tests, debug and signed release APK); the last PR commit's CI was green before the merge |
| Signed release APK | Pass | `lectra-0.1.0-build87-7fc18ad-release.apk`, versionCode 87, SHA-256 `b111e4b7…0522ac` (matches `SHA256SUMS.txt`), certificate SHA-256 `1051bd63…b586a6`, same as the installed app |
| Update on the phone | Pass | `adb install -r` over Lectra Release (71 → 87), not uninstalled; first install date kept (25 Nov 2026); cold start 211 ms |
| Data, accounts, preferences, history (Release) | Pass, compared on screen before and after | Home straight away (agreement not asked again, accepted 29 Nov 2026); PSB Academy active, *Tested institution*; default Google Drive account and *My Drive/Lectra*; phone folder *Downloads/Lectra*; default destination *Both*; Wi-Fi only, charging only, delete after upload and sound off (as before the update); theme *System*; Downloads history identical (1 job); five tabs |
| Calendar in Release | Pass | The owner's PSB timetable imported in Lectra Release from the phone (44 lectures, 37 in person, 7 online, 3 activities, 16 weeks, Asia/Singapore); month and day views shown |
| Month swipe in Release | Pass | Nov → Dec → Jan 2027 → Dec by swipes, Today back to Nov 2026, six quick swipes to May 2027; 381 frames, median 5 ms, 90th percentile 9 ms, 1.6 % slow frames |
| Lectra Debug calendar | Intact | 47 events identical one by one; one more import revision recorded at 13:07 (an up-to-date re-import confirmed in the app, not by the tests) |
| Blackboard session (Release) | Unchanged: *Not connected* before and after | Sign in again in the app when Release is used |

The PSB PDF copy pushed to `Download/LectraCalendarTest/` for the picker was
deleted afterwards. The repository stays private.

| Item | Status | Evidence |
|---|---|---|
| Calendar tab (fifth menu, approved by the owner), month grid, daily agenda, in-person / online indicators, event details, corrections, last update, offline | Implemented, tested on the phone | CALENDAR.md §3 |
| PDF timetable import (local text extraction, no OCR, no dependency), preview, confirmation | Implemented, tested on the owner's real PSB timetable | 44 lectures (24 + 20), 37 in person, 7 online, 16 weeks, 3 activities, missing lecture numbers of one module reported |
| Re-import, newer and incomplete timetables, duplicates | Implemented, tested (unit tests and phone, synthetic versions) | Same file: 47 unchanged; v2: 5 changed; incomplete: 4 kept, none removed |
| Institution and account separation | Implemented, tested (unit tests and a fictitious institution on the phone) | Fictitious institution removed afterwards |
| Excel, Word, OCR, Blackboard calendar, class links, reminders, recording automation | Planned (milestones 2–4) | Interfaces only |
| Pre-merge review: extractor limits, time budget and cancellation, interrupted-save recovery, serialized saves, time-zone confirmation, lectures vs activities | Implemented, tested (unit tests and phone) | CALENDAR.md §2–3 |
| Month swipe (left = next, right = previous), arrows kept, Today always shown, no conflict with vertical scrolling, light and dark | Implemented, tested on the phone | CALENDAR.md §3 |
| Import time of the real PDF on the phone | Measured | 268 ms first, 137 ms repeat, background thread, +6.4 MB heap |
| Unit tests, lint, Debug and Release builds | Pass | 331 tests, 0 failures |

**Direction since 30 November 2026: PSB-first** (PRODUCT_VISION.md). Next,
each after the owner's approval: finish the PSB calendar (Blackboard
calendar sync, course/timetable association, Join class, Save recording when
available, timetable updates), then the Notification Center. Excel, Word, OCR
and other universities' formats are deferred; Qwickly is postponed. The
multi-institution support is kept in full.

## Previous phase: multi-institution support (Phase 10, brought forward) — done and merged

The owner asked on 29 November 2026 for multi-institution support before
Phases 8 and 9, validated it for PSB Academy and the simulated environments,
and approved the merge: PR #8 was merged into the default branch
`ccr-2e1548d9-9lgkvx` on 29 November 2026 (merge commit `8888381`). Lectra no
longer depends on PSB Academy in its architecture; PSB Academy stays the only
**tested** institution, every other one is shown *Not tested*. Details,
evidence and limits: [MULTI_INSTITUTION.md](MULTI_INSTITUTION.md). The
repository stays private. No other feature is started; the intelligent
calendar (Phase 8 / FEATURE_BACKLOG §D4) will start in a new session after the
owner's approval.

### Release after the merge (29 November 2026)

| Check | Result | Evidence |
|---|---|---|
| Default branch clean, CI | Pass | Working tree clean at `8888381`; CI run on `8888381` green (lint, unit tests, debug and signed release APK) |
| Signed release APK | Pass | `lectra-0.1.0-build71-8888381-release.apk`, versionCode 71, SHA-256 `b9128aa3…3418196` (matches `SHA256SUMS.txt`), certificate SHA-256 `1051bd63…b586a6`, same as the installed app |
| Update on the phone | Pass | `adb install -r` over Lectra Release (60 → 71), not uninstalled; first install date kept (25 Nov 2026); Lectra Debug untouched |
| Migration of the Release data | Pass | Opened straight on Home (no institution choice, agreement not asked again): PSB Academy created and active, *Tested institution*; cold start 244 ms |
| Accounts, files, preferences, history | Pass, compared on screen before and after | Downloads history identical (1 job); default Google Drive account and *My Drive/Lectra*; phone folder *Downloads/Lectra*; default destination *Both*; Wi-Fi only, charging only, delete after upload and sound off; theme *System*; Responsible Use Agreement accepted 29 Nov 2026; *Personal revision* section for PSB Academy present. Release is not debuggable, so its private files were compared through the interface, not by checksum |
| Blackboard session (Release) | Unchanged: *Not connected* before and after | Its last use was 26 Nov, beyond Blackboard's ~3 h expiry; sign in again in the app when Release is used |
| Lectra Debug after the tests | Clean | Fictitious institutions removed (their WebView profiles deleted); PSB Academy only, active and connected (`authenticated=true` after a restart) |

| Item | Status | Evidence |
|---|---|---|
| Merged and released | Done | PR #8 (`8888381`); Lectra Release build 71 on the phone |
| Institution Manager, profiles, registry, first-launch choice, Settings › Institution (add, change, edit, connect, reconnect, disconnect, remove) | Implemented, tested on the phone | MULTI_INSTITUTION.md §8 |
| Migration of the PSB install | Tested on the owner's Lectra Debug | Catalog, 26 jobs, confirmations, Drive accounts, preferences and agreement byte-identical; Default WebView profile kept |
| Session isolation (one WebView profile per institution) | Tested on the phone | Synthetic marker cookies: each profile sees only its own |
| Fallback without WebView profiles (one session at a time) | Tested with the Debug switch only | No phone without profiles available |
| Validation of typed addresses and redirects | Implemented, unit-tested, form tested on the phone | 40 new unit tests |
| PSB recording download after the change | Tested end to end | 503 MB download with a resume, M4A, Drive verified |
| A running job keeps its institution, account and destination | Tested on the phone | Job specification identical across two switches |
| Other institutions, other sign-in providers, Learn Original, Collaborate regions other than `au`, Panopto, Kaltura, Microsoft Stream | Not tested / Planned | Never announced as compatible |

## Previous phase

**Phase 7 (Blackboard Recording Engine, 7.1–7.8) is complete and merged.**
The owner validated Phase 7.8 and approved the merge: PR #6 was merged into
the default branch `ccr-2e1548d9-9lgkvx` on 29 November 2026 (merge commit
`8a8ebb6`). Phase 7.8 brought the short "Study responsibly." first-launch
screen, the real Google Drive logo, creator credits, readable lists and
settings and a faster cold start; Phase 7.6 (download of real PSB recordings
under PSB's personal-revision authorization) was accepted by the owner.
The repository stays private. Do not start Phase 8 or any backlog feature
without the owner's approval. Vision: [PRODUCT_VISION.md](PRODUCT_VISION.md);
approved future features: [FEATURE_BACKLOG.md](FEATURE_BACKLOG.md).

### Phase 7 release after the PR #6 merge (29 November 2026, build 60, since replaced by build 71)

| Check | Result | Evidence |
|---|---|---|
| Default branch clean, CI | Pass | Working tree clean; CI run on `8a8ebb6` green (lint, unit tests, debug and signed release APK) |
| Signed release APK | Pass | `lectra-0.1.0-build60-8a8ebb6-release.apk`, versionCode 60, certificate SHA-256 `1051bd63…b586a6`, same as the installed app |
| Update on the phone | Pass | `adb install -r` over Lectra Release (33 → 60); first install date kept (25 Nov 2026), so app data kept; Lectra Debug untouched |
| Lectra Release starts | Pass | "Study responsibly." shown once (agreement `rua-v2` was new to this app), then Home; cold start median of 5: 115 ms (release build, no stored Blackboard session); Settings shows *Version 0.1.0 (build 60)* |
| Accounts and preferences | Pass, with a note | Primary Google Drive account kept. Blackboard shows *Not connected* in Lectra Release: its last use was 26 Nov, beyond Blackboard's ~3 h expiry; sign in again in the app |
| GitHub and LinkedIn links | Pass, partly | Each link opens the matching app (GitHub, LinkedIn); both apps are behind the phone's app lock, which was left to the owner, so the profile pages themselves were not seen |

## Status by feature

| Feature | Status | Evidence |
|---|---|---|
| Blackboard sign-in, persistent session | Tested | Survives `force-stop` (28 Nov); Blackboard expires it after about 3 h without activity |
| Courses: saved catalog at once, background reads only when needed, open modules and scroll kept, offline, cache kept on error | Implemented, tested (Phase 7.3) | Before: 4 reads for 4 showings (4.1–6.2 s each); after: 0 |
| Collaborate `canDownload` / captions flags | Tested | Four real recordings (one new on 28 Nov): Collaborate's download option off on all (shown "Download option off"), no captions. PSB itself allows personal-revision downloads (owner, opening slide) |
| Courses → outputs → destination → Start processing; background download, progress, ETA, cancel, resume, verification | Implemented, tested with the debug simulated provider (Phase 7.2) | Resume after cut, expired offer and kill: SHA-256 identical to the source |
| Collaborate's own download action (`canDownload = true`) | Implemented, not verifiable | `canDownload = false` on every recording of the account |
| Discovery of an authorized source separated from the download (routes: provider download action, institution-published file) | Implemented, unit-tested (Phase 7.5) | Collaborate CDN host allowed for official downloads only; institution route has no PSB host yet (no such source observed) |
| Responsible Use Agreement at first launch (all builds and institutions) | Implemented, tested on the phone (Phase 7.7, short screen in 7.8) | "Study responsibly." screen, unchecked box, *Get started* disabled until ticked, version `rua-v2` re-asked, full terms in Settings › About |
| Google Drive logo, creator credits, list and settings readability, bars in both themes | Implemented, checked on the phone (Phase 7.8) | PHASE_7.md §7.8 |
| Cold start | Measured (Phase 7.8) | 489 → 369 ms median (Lectra Debug) |
| ETA after a resume (download, transcript, upload) | Implemented (Phase 7.7) | Unit tests for the three resumes; download resume checked on the phone |
| Queue of several recordings | Tested (Phase 7.7) | Two real recordings in a row, one killed and resumed |
| Open in player (Courses) | Implemented, tested (Phase 7.5) | Before: 0 of 4 openings (module stuck "Reading…"); after: 4 of 4, player 0.3 s after Watch now was ready |
| **Blackboard download under PSB's personal-revision authorization** | **Implemented, tested on real recordings (Phase 7.6)** | Real 2 h 20 recording: download, MP4 + M4A + TXT, Google Drive verified; progress, ETA, resume after kill, cancel, silence checked (PHASE_7.md §7.6) |
| Caption download from Collaborate | Implemented, not verified | No captions exist |
| Google Drive: one folder per connected account in Settings | Implemented, tested (Phase 7.3) | Real accounts listed; change isolated on fictitious accounts |
| Local import, Share menu, captions → TXT, Whisper, Drive upload | Tested (Phases 4–7.1) | |
| Automatic processing of new recordings | Partially implemented (rules only) | Not connected |
| Multi-institution architecture | Implemented (Phase 10 brought forward), PSB tested, others fictitious only | MULTI_INSTITUTION.md |
| Intelligent calendar, milestone 1 (PDF timetables) | Implemented, tested on the phone (real PSB timetable) | [CALENDAR.md](CALENDAR.md) |
| Calendar milestones 2–4, player, search, resources, notifications, attendance | Planned | FEATURE_BACKLOG D, CALENDAR.md |

## Blockers

None for PSB recordings. Collaborate's own *Allow recording downloads* stays
off on every recording of the account; Lectra does not change it and uses
PSB's personal-revision authorization instead (PHASE_7.md §7.6). Other
institutions have no such rule and are not enabled.

## Validation (28 November 2026)

Phase 7.7: 223 unit tests (28 suites, 0 failures), lint on all variants,
`assembleDebug`, `assembleRelease`; on the phone: Responsible Use Agreement
(first launch, Back, relaunch, acceptance, Settings, session and files
kept), queue of two real recordings with a kill and resume, ETA after the
download resume; Git history scanned for secrets (none). Details:
[PHASE_7.md](PHASE_7.md) §7.7.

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

Phase 7.7 also ran the real Google Drive Picker on the second account: the
folder was saved for that account only; preferences restored afterwards.

## Next action

Calendar milestone 1: the owner reviews the PR and tests the import on the
phone; milestone 2 (Excel, Word, OCR) starts only after approval.

Earlier items:

0. Owner: sign in to Blackboard in Lectra Release (build 71) when it is
   used; the multi-institution regression test left one more `recording_1`
   M4A in *My Drive/Lectra* (owner's Drive, handled by the owner).
1. Next session: the intelligent calendar (Phase 8, FEATURE_BACKLOG §D4),
   after the owner's approval.

1. Owner: sign in to Blackboard again in Lectra Release if it is used
   instead of Lectra Debug; check the GitHub and LinkedIn links once the
   app lock is open.
2. Owner: the second Google account stays connected after the
   picker test; disconnect it in Settings if it is not wanted.
3. Owner: choose the next phase (Phase 8, Live Classes & Schedule, per
   [ROADMAP.md](ROADMAP.md)); nothing starts before that approval.
