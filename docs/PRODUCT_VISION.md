# Lectra: product vision

*From lectures to knowledge.*
**The student companion for Blackboard.**

First approved by the owner on 26 November 2026; updated with the owner's
definitive vision on 27 November 2026. This file is the reference for every
development session (Claude Code, Codex). Change it only with the owner's
approval. Detailed future features are in
[FEATURE_BACKLOG.md](FEATURE_BACKLOG.md); the phases are in
[ROADMAP.md](ROADMAP.md); what really works today is in
[PROJECT_STATUS.md](PROJECT_STATUS.md).

## Mission

Lectra is a free Android app, exclusively specialised in Blackboard, for
students all over the world. Its first job is to turn long university
recordings (often two to three hours) into files a student can revise with:
**video, audio and a timestamped transcript**, saved on the phone and/or in
the student's own Google Drive, ready to give to ChatGPT, Claude, Gemini or
any AI assistant the student chooses.

Over time Lectra also helps students follow their courses: course resources,
an intelligent calendar, live classes, attendance reminders and Blackboard
notifications, all locally on the phone.

Origin: revision needs at PSB Academy (Singapore), where lectures are
recorded in Blackboard Collaborate.

## Users and institutions

- Students whose institution uses Blackboard (Learn Ultra or Original, with
  Collaborate or another video provider embedded in Blackboard).
- **PSB Academy** is the first and reference institution
  (`psbacademyedu.blackboard.com`, Collaborate on `au.bbcollab.com`): the only
  one really tested today.
- Lectra is designed as if hundreds of institutions had to be supported
  (institution profiles, isolated sessions, caches and accounts, provider
  adapters), but an institution is announced as compatible only after real
  tests. NTU may become the second test institution with the participation and
  consent of the owner's brother. Fictitious institutions are used to test
  configuration, isolation and switching.
- Phones less powerful than the owner's (HONOR 600 Pro, Snapdragon 8 Elite,
  12 GB) must remain supported.

## Principles

- **Free**, **no advertising**, **no subscription**.
- **No permanent server.** Everything runs on the phone; Google Drive is the
  student's own storage.
- **Local AI**: Whisper on the phone; no external transcription service.
- **Privacy**: course content stays on the phone and in the student's Drive;
  no analytics; no tokens or cookies leave the app.
- **Modern, simple, professional interface**, entirely in English. Four main
  menus only: **Home, Courses, Calendar, Downloads, Settings** (Calendar
  added as the fifth menu by the owner on 29 November 2026). No other menu.
- **Distribution**: signed APK on GitHub. Google Play is not a priority.
- **Weaker phones** stay supported.
- **Institutional authorizations and access controls are respected.** Lectra
  only acquires what the provider and the institution make available to the
  student. It never bypasses a download restriction that is actually enforced,
  DRM, authentication or access controls, never alters provider flags, and
  never reuses playback tokens outside their authorized context. Technical
  availability of a file is not the same as permission to download it.
- **Never simulate success.** Unfinished features are visibly marked.
- No tool that helps attendance fraud.

## The main user flow (target)

1. Open **Courses**.
2. Select one or more recordings.
3. Choose **Video**, **Audio** and/or **Transcript**.
4. Choose **Phone**, **Google Drive** or **Both**.
5. Tap **Start processing**.
6. Lectra does the work in the background (download, conversion,
   transcription, upload), with real progress, ETA, cancel and resume.
7. A notification says when the files are ready.

No DevTools, no technical URL, no token and no external software is ever
needed from the user.

## Excluded features

- Built-in AI chatbot, AI summaries, automatic translation.
- Built-in voice recorder.
- Social network features; automatic public sharing of recordings.
- Features unrelated to Blackboard (general-purpose transcription app).
- Complex Whisper settings; manual choice of threads or models.
- A complex personal library or a sixth menu.
- Independent assignment, deadline or examination management in the calendar.

Local import stays available as a complement, for course files the student
obtained with permission (including from Android's Share menu).

## Features to preserve

Blackboard sign-in with Microsoft MFA and a persistent session; module and
recording catalog with NEW detection and multi-selection; Blackboard player;
local import and Share menu; outputs Video MP4, Audio M4A, Transcript TXT;
captions (VTT/SRT) to TXT without Whisper; English Whisper with timestamps;
background processing with notifications, progress and ETA; queue, history,
cancel and resume; duplicate prevention; transcript viewer with search;
configurable phone folder; Google Drive with several accounts, configurable
folders, resumable uploads, deletion of the phone copy after a verified
upload, Open folder, Copy link and Share TXT; light and dark themes; signed
APK and GitHub CI. No new general redesign.

## Status vocabulary (used in every document)

| Status | Meaning |
|---|---|
| **Implemented** | Code exists and passes automated tests |
| **Tested** | Exercised for real on the owner's phone (state the source: real or synthetic) |
| **Partially implemented** | Some of the feature exists; the rest is listed |
| **Planned** | Approved, not started |
| **Blocked** | Cannot progress for a reason outside Lectra (stated) |
| **Requires investigation** | Feasibility or authorization not yet established |

A simulated feature is never presented as validated.
