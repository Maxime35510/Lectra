# Lectra roadmap

Approved by the owner on 26 November 2026. Work strictly phase by phase: a
phase starts only after the owner approves it, and ends with its acceptance
criteria reported as pass/fail with evidence (executed vs assumed).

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

## Phase 7: Blackboard Recording Engine (top priority)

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

Status: partially implemented in Phase 7.1; direct acquisition is coded for
allowed recordings but remains unverified and blocked on the three observed
recordings' `canDownload = false` setting. See [PHASE_7.md](PHASE_7.md)
and [PROJECT_STATUS.md](PROJECT_STATUS.md). Phase 8 requires explicit owner
approval.

## Phase 8: Live Classes & Schedule

Scheduled Collaborate sessions, available times, the Join session button,
upcoming and currently accessible sessions, direct access, notifications
before a class, when a session becomes accessible and when a new recording is
published, configurable reminders, battery-friendly background checks.
*Join available* does not prove the class started or that recording is on:
distinguish **Scheduled**, **Join available** and **Recording active** (only
when really observable). Never invent a status.

## Phase 9: Attendance Assistant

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

## Phase 12: Reliability, Security and Public Release

Job recovery, network and Wi-Fi recovery; tests on several and on weaker
Android phones; real multi-hour lectures; security and privacy audits; audit
of the Git history before any public release; check of the Lectra name and
trademark conflicts; Android distribution requirements in Singapore; user
guide; privacy policy; GitHub Releases with signed APK and checksum; update
detection and installation with user confirmation; alpha with a few PSB
students, student beta, first stable public release. The development
repository is not made public without the owner's authorization.
