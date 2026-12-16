# Lectra roadmap

Approved by the owner on 26 November 2026, updated on 27 November 2026 with
the definitive vision ([PRODUCT_VISION.md](PRODUCT_VISION.md)) and on
30 November 2026 with the **PSB-first direction**: Lectra is built for PSB Academy students (Coventry University programmes) and as a portfolio of
professional AI-assisted software engineering, with no commercial ambition.
The multi-institution support (Phase 10: interface, first-launch choice,
institution management in Settings, isolation) is **kept in full and
unchanged**; PSB Academy is the reference institution for development and
real tests, and compatibility with every university is no longer actively
pursued.

**Order from 30 November 2026:** finish the PSB calendar (Phase 8) → the
Notification Center (next major phase) → the rest, each after the owner's
approval. Qwickly Attendance (Phase 9) is postponed. Work strictly
phase by phase: a phase starts only after the owner approves it, and ends with
its acceptance criteria reported as pass/fail with evidence (executed vs
assumed). Approved features without a phase yet are kept in
[FEATURE_BACKLOG.md](FEATURE_BACKLOG.md).

## Done

| Phase | Content | Details |
|---|---|---|
| 1 | Minimal app and CI | README, ARCHITECTURE |
| 1.5 | Stable APK signing | [SIGNING.md](SIGNING.md) |
| 2 | Blackboard sign-in and persistent session | [PHASE_2.md](PHASE_2.md) |
| 3 | Collaborate recording access diagnostics, catalog | [PHASE_3.md](PHASE_3.md) |
| 4 | Authorized media pipeline (MP4, M4A, WAV) | [PHASE_4.md](PHASE_4.md) |
| 5 | Local Whisper transcription, background processing | [PHASE_5.md](PHASE_5.md) |
| 5.5 | Interface redesign, downloads manager | [PHASE_5_5.md](PHASE_5_5.md) |
| 6 | Google Drive (development configuration) | [PHASE_6.md](PHASE_6.md) |
| 7 | Blackboard Recording Engine (7.1–7.8), merged on 29 November 2026 (PR #6) | [PHASE_7.md](PHASE_7.md), [PHASE_7_3.md](PHASE_7_3.md) |

## Phase 7: Blackboard Recording Engine (done)

Turn an accessible, authorized Blackboard recording into video, audio and/or
a transcript, saved on the phone or in Google Drive.

- Reliable identification of the video provider.
- Detection of the download options the provider officially offers.
- Acquisition of videos when the download is authorized.
- Retrieval of officially accessible captions and transcripts; conversion to
  TXT; captions preferred over Whisper when they exist; Whisper otherwise.
- Integration in the existing queue; several recordings.
- Metadata: module, title, date, duration.
- Duplicate prevention; expired links and sessions; clear messages when an
  acquisition is unavailable.
- Import of course audio/video files from Android's Share menu.
- Study: opt-in per module "Automatically transcribe new recordings",
  respecting Android limits, network preferences, free space, the Blackboard
  session and download permissions, never running the same job twice.

Status: **done** (7.1–7.8), merged into the default branch on 29 November 2026
(PR #6, `8a8ebb6`); Lectra Release build 60 installed on the owner's phone.
Real PSB recordings are downloaded under PSB's personal-revision
authorization (7.6). Collaborate's own download action stays unverified
(`canDownload = false` on every recording of the account). Automatic
processing of new recordings is rules only (not connected).
See [PHASE_7.md](PHASE_7.md) and [PROJECT_STATUS.md](PROJECT_STATUS.md).

### Phase 7.2: Recording Acquisition Engine (accepted technically)

The built-in download of recordings is the main reason Lectra exists. Target
flow: Courses → select recordings → Video/Audio/Transcript → Phone/Drive/Both
→ Start processing → background work → notification. No DevTools, technical
URL, token or external software for the user.

- Acquisition is a stage of the job itself, in the existing foreground
  service and queue (not tied to a screen).
- Real progress, ETA, cancel, resume after interruption (HTTP range requests
  on a freshly offered download), expired links (a fresh offer from the
  provider's own action, never a replayed token), file verification,
  duplicate prevention, cleanup of temporary files.
- Officially offered captions acquired and converted without Whisper.
- Authorization model: technical availability, student authentication,
  institutional authorization, provider download options and real access
  controls are distinguished (PHASE_7.md). Lectra never forces `canDownload`,
  never uses a playback URL as a download source, never bypasses DRM or
  access controls.
- Validated with authorized synthetic media through a debug-only simulated
  provider; the real Collaborate download remains to be validated on a
  recording whose download the provider offers.

### Phase 7.3: UX follow-ups (implemented, 28 November 2026)

Courses cache and performance (no read on every tab switch, background
reads only when needed, open modules and scroll kept, offline), one Google
Drive folder per account in Settings, Blackboard session persistence
checked (normal 3-hour inactivity expiry, no regression), integrity after
resume. Details in [PHASE_7_3.md](PHASE_7_3.md). Phase 7.2 is accepted
technically; at that date the real Blackboard download was blocked by
`canDownload = false` (resolved for PSB by the 7.6 route).

### Phase 7.4 and 7.5: player source investigation and authorized discovery (28 November 2026)

7.4 (investigation only): the player streams a progressive MP4 without DRM
from a signed CDN URL; Lectra does not use playback URLs. 7.5 (implemented):
discovery of an authorized source separated from the download engine
(`DownloadRoute`: provider download action, institution-published file),
the Collaborate recording CDN allowed for official downloads only, and a
reliable *Open in player*. Details in [PHASE_7.md](PHASE_7.md) §7.4–7.5.

### Phase 7.6: PSB personal-revision route (implemented, 28 November 2026)

Approved by the owner with PSB's official statement: recordings whose
Collaborate download option is off are acquired from Collaborate's own
player in the student's session, only under PSB's written authorization,
per-module confirmation (partner caveat) and accepted personal-use
conditions; never for DRM or segmented media; never enabled for other
institutions automatically. Tested end to end on real recordings
([PHASE_7.md](PHASE_7.md) §7.6).

### Phase 7.7: consolidation before merging (implemented, 28 November 2026)

Responsible Use Agreement at first launch, ETA after resumes, queue of
several recordings, Drive Picker hint, review of access controls, logs, Git
history and temporary files ([PHASE_7.md](PHASE_7.md) §7.7). PR #6 was merged
on 29 November 2026.

### Phase 7.8: UX/UI and performance finish (implemented, 28 November 2026)

Short first-launch agreement, real Google Drive logo, creator credits,
readable lists and settings, status bar in both themes, faster cold start
(489 → 369 ms). No redesign ([PHASE_7.md](PHASE_7.md) §7.8).

## Phase 8: Live Classes & Schedule

Includes the **PSB calendar** (FEATURE_BACKLOG.md §D4, [CALENDAR.md](CALENDAR.md)):

1. Calendar foundation and PSB PDF timetable import — **done**
   (29–30 November 2026, PR #11 merged on 30 November 2026 as `7fc18ad`;
   Lectra Release build 87 on the owner's phone).
2. Next, to finish the PSB calendar (each step after the owner's approval):
   Blackboard calendar synchronization; association of courses and
   timetable classes; **Join class** (official class link only); **Save
   recording when available** (through the existing Recording Engine rules);
   timetable update handling.

Excel, Word, general OCR and other universities' timetable formats are
**deferred** unless a real PSB need appears. No assignment, deadline or
examination management. The owner approved the fifth menu (Calendar) on
29 November 2026.

Scheduled Collaborate sessions, available times, the Join session button,
upcoming and currently accessible sessions, direct access, notifications
before a class, when a session becomes accessible and when a new recording is
published, configurable reminders, battery-friendly background checks.
*Join available* does not prove the class started or that recording is on:
distinguish **Scheduled**, **Join available** and **Recording active** (only
when really observable). Never invent a status.

## Lectra v1: Join class and Notifications (implemented, awaiting the owner's review)

Requested by the owner on 30 November 2026 as the final feature
development of Lectra v1 (branch `v1-join-class-notifications`,
[PHASE_V1.md](PHASE_V1.md)). It takes the **Join class** step of Phase 8
and the **Notification Center** phase:

- Join class in Calendar, Courses and Home: next class, module ↔ Blackboard
  course link (suggested from the student's own catalog, confirmed by the
  student), class link typed by the student (validated, https only), Join
  in Lectra (institution's pages, student's session) or in the browser,
  statuses only when verifiable.
- Notifications: Android notifications (one channel per category) and a
  Notification Center behind a bell on Home (the five tabs are unchanged);
  class reminders, new recordings, processing completed or failed,
  timetable changes; Settings › Notifications with categories and reminder
  delays; alarms (exact with the student's *Alarms & reminders* access) and
  WorkManager, no server, no duplicates.

Not in v1: Blackboard calendar sync, Save recording when available,
Qwickly, the intelligent player, global search, new video providers,
Google Calendar, OCR, automatic recording acquisition.

## Phase 9: Attendance Assistant — postponed (30 November 2026)

**Postponed by the owner: nothing about Qwickly is developed until the owner
decides otherwise.** The study below is kept for reference.

PSB uses Qwickly Attendance. Help students who are really present not to
forget their check-in: customisable reminders tied to class times, opening
Qwickly Attendance directly, detecting an open attendance session if an
authorized interface allows it, notifying when attendance must be confirmed.

Study the same-device problem (the QR code is shown inside the live session
the student follows on the phone): look for an official integration
(Qwickly, Android, Blackboard documentation, maintained public integrations)
that keeps student authentication, QR validity and expiry, location checks,
Qwickly's official validation, user confirmation and institution rules. Never
simulate a camera, replay private validation requests, reuse expired QR codes
or automate attendance. Without an official integration, keep reminders and
opening Qwickly only; this must not block a release.

## Phase 10: Multi-University Support

**Brought forward by the owner on 29 November 2026, before Phases 8 and 9**
(branch `phase-10-multi-institution`, [MULTI_INSTITUTION.md](MULTI_INSTITUTION.md)).
Status: **done**, validated by the owner for PSB Academy and the simulated
environments, merged on 29 November 2026 (PR #8, `8888381`); Lectra Release
build 71 installed on the owner's phone. Other institutions are tested with
debug fixtures only and never announced as compatible. Phases 8
and 9 are unchanged and not started.

First-launch choice "PSB Academy — Tested institution" / "Other institution",
Institution Manager, institution profiles, isolated sessions, cookies,
accounts and caches, Ultra/Original detection, provider adapters
(Collaborate, Panopto, Kaltura, Microsoft Stream designed for, not claimed),
strict SSO redirect validation. Details in FEATURE_BACKLOG.md §C.

PSB Academy as reference institution; choice of institution; adding other
Blackboard domains; institutional authentication; Collaborate regions
progressively; Blackboard Ultra and Original; architecture open to video
providers embedded in Blackboard; separation of accounts and institutions;
strict domain validation; no cookie shared between institutions. Never widen
the allowed domains arbitrarily; announce an institution as compatible only
after real tests.

## Phase 11: Google Drive Production

Any eligible student uses Google Drive without configuring Google Cloud:
Connect Google Drive → official account choice → consent → back in Lectra →
`My Drive/Lectra` created at the first upload. Keep account and folder
switching. Prepare production OAuth, correctly signed Android clients,
`drive.file` only, OAuth branding, privacy policy, official project page,
appropriate Google verification, distribution without requiring Google Play.
Keep the current development configuration working.

**Status (17 December 2026): Partially implemented.** OAuth app *In
production*, `drive.file` only, both Android clients kept, website and
privacy policy on a Search Console-verified site; brand verification pending
at Google; a check with an account that was never a test user is still to do.

## Phase 12: Reliability, Security and Public Release

Job recovery, network and Wi-Fi recovery; tests on several and on weaker
Android phones; real multi-hour lectures; security and privacy audits; audit
of the Git history before any public release; check of the Lectra name and
trademark conflicts; Android distribution requirements in Singapore; user
guide; privacy policy; GitHub Releases with signed APK and checksum; update
detection and installation with user confirmation; alpha with a few PSB
students, student beta, first stable public release. The development
repository is not made public without the owner's authorization.

**Status (17 December 2026):** v1.0.0 published (sanitized public
repository, GitHub release with the signed APK and its checksum, user guide,
privacy policy). Lectra is in maintenance mode; the other items stay planned.

## Notification Center

FEATURE_BACKLOG.md §D6, for PSB's Blackboard. Brought into Lectra v1 by the
owner on 30 November 2026 (section above, [PHASE_V1.md](PHASE_V1.md)).

## Later phases (order to be approved)

Intelligent Lecture Player, Global Search, Blackboard Course Resources and
Study Package, Automatic Recording Processing, Offline Mode and the other
improvements of FEATURE_BACKLOG.md §D. Each gets its own phase.
