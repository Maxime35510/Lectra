# Lectra

*From lectures to knowledge.* · **The student companion for Blackboard.**

Lectra is a free Android app that turns long Blackboard Collaborate lecture
recordings into study material a student can actually revise with: a
**timestamped transcript** made on the phone, and optionally the **audio**
and **video**, saved on the phone and/or in the student's own Google Drive.
It also keeps the timetable at hand: next class, reminders, *Join class*
and a notification centre for new recordings.

No ads, no subscription, no server, no account to create. Speech recognition
runs on the phone. Lectra is built **PSB-first**: first for students of
PSB Academy (Coventry University programmes), with a multi-institution
architecture kept in full.

> **Status: v1.0.0 release candidate.** Development is frozen for v1.0;
> see [Known limitations](#known-limitations) and the
> [final engineering audit](docs/FINAL_ENGINEERING_AUDIT.md).

## The problem

PSB lectures are recorded in Blackboard Collaborate and often last two to
three hours. Revising from them means scrubbing through a web player that
needs a connection, works poorly on a phone and cannot be searched. Students
who want to revise with their own AI assistant (ChatGPT, Claude, Gemini…)
first need the lecture as text, with timestamps to go back to the moment
that matters.

Lectra does that in a few taps, inside the student's own signed-in session,
only for recordings the student may use, and without sending course content
to any third-party service.

## Screenshots

All screenshots use synthetic data (a generated lecture, no real course,
account or recording).

| First launch | Home | New lecture |
|---|---|---|
| ![Study responsibly](docs/screenshots/onboarding-dark.png) | ![Home](docs/screenshots/home-light.png) | ![New lecture](docs/screenshots/new-lecture-dark.png) |

| Downloads | Transcript (light) | Transcript (dark) | About |
|---|---|---|---|
| ![Downloads](docs/screenshots/downloads-light.png) | ![Transcript](docs/screenshots/transcript-light.png) | ![Transcript, dark](docs/screenshots/transcript-dark.png) | ![Settings, About](docs/screenshots/settings-about-light.png) |

## Features

**Lectures and transcripts**

- **Courses**: the student's Blackboard modules and their Collaborate
  recordings (every page of Collaborate's list), search, NEW badges,
  multi-selection, and Collaborate's own player inside Lectra.
- **Authorized downloads only**: Collaborate's own *Download* action when the
  instructor enabled it, or, for PSB Academy only, the personal-revision route
  PSB allows (module confirmation and personal-use conditions first).
- **New lecture** from a Blackboard/Collaborate link, the Android Share menu or
  a local file (audio, video, WebVTT/SRT captions).
- **On-device transcription** with whisper.cpp (`base.en`), about 11× real
  time on a Snapdragon 8 Elite phone; captions are converted without Whisper.
- **Outputs**: lossless MP4 and M4A (platform media APIs, no FFmpeg) and a
  timestamped UTF-8 TXT with a metadata header, ready for any AI assistant.
- **Downloads manager**: persistent queue, background processing with a
  foreground service, progress and remaining time, cancel, resume after a
  kill or reboot, retry, history, in-app transcript viewer (search, copy,
  share).
- **Google Drive** (optional): several Google accounts, a folder per account
  chosen with Google's Drive Picker, resumable uploads verified by size and
  MD5 before the phone copy may be deleted.

**Classes**

- **Calendar**: PSB PDF timetable imported and read on the phone (no OCR, no
  server), month and day views, in person/online, safe re-import of newer
  timetables.
- **Next class** and **Join class** from Home, Calendar and Courses, through
  the linked Blackboard module or a validated permanent class link.
- **Notifications**: class reminders (on time in Doze when the student allows
  exact alarms), new recordings after each linked class, processing results
  and timetable changes, plus an in-app **Notification centre**.

**Institutions**

- PSB Academy is the tested institution. Other Blackboard institutions can be
  added by name and address and are labelled *Not tested*. Each institution
  has its own WebView profile (cookies, storage), host allowlist, catalog and
  calendar.

## Architecture and technology

| Area | Choice |
|---|---|
| Language and UI | Kotlin, Jetpack Compose, Material 3 (light, dark, system) |
| Structure | One `app` module, package-by-feature (`acquisition`, `catalog`, `calendar`, `drive`, `institution`, `media`, `notifications`, `transcription`, `web`, `work`, `ui`…), manual dependency injection |
| Concurrency and storage | Coroutines/Flow, DataStore, one properties file per job, atomic JSON files per institution and account |
| Blackboard | Official sign-in pages in an AndroidX WebKit profile per institution; HTTPS host allowlist on every main-frame navigation; no JavaScript bridge |
| Media | `MediaExtractor`, `MediaMuxer`, `MediaCodec`, `MediaStore` |
| Speech | whisper.cpp v1.9.5 (pinned, SHA-256-verified source) built with the NDK for ARM64 (Armv8-A + Neon, 16 KiB pages); models downloaded after install and SHA-256-checked |
| Background | Foreground service for processing, WorkManager for recording checks, `AlarmManager` for reminders |
| Google | Google Identity Services `AuthorizationClient`, Drive REST v3 over `HttpURLConnection`, scope `drive.file` only |
| Tests and CI | 370+ JVM unit tests, Android Lint with warnings as errors, debug and minified signed release APKs on GitHub Actions (actions pinned by SHA) |

Details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md),
[docs/DEPENDENCIES.md](docs/DEPENDENCIES.md).

## Install

Requirements: Android 10 or newer on a 64-bit ARM phone (nearly every phone
since 2019).

1. Download `lectra-<version>-release.apk` from the repository's
   **Releases** page (or from the **lectra-apk** artifact of a successful
   *Android build* run) and check it against `SHA256SUMS.txt`.
2. Allow your browser or Files app to install unknown apps when Android asks.
3. Install. Play Protect may warn about an unknown developer: Lectra is not
   distributed through Google Play.
4. Release APKs (`com.lectra.app`) are signed with one stable key, so each new
   version installs as an update and keeps your data. Signing certificate
   SHA-256: `1051bd6395d857f27c4e075b52bd71dfc606582ded8d7b12fcff437ac9b586a6`.

The first transcription downloads the speech model once (57 MB) after asking.
Building from source: JDK 21, Android SDK 37, NDK 28.2 and CMake 3.31; run
`./gradlew assembleDebug`. Signing: [docs/SIGNING.md](docs/SIGNING.md).

## Security and privacy

- No Lectra server, no analytics, no crash-reporting SDK, no ads.
- Lectra never reads, stores or autofills passwords: sign-in happens on the
  institution's and Microsoft's own pages (MFA supported).
- Cookies, Collaborate tokens and signed media addresses never leave the app
  process, are never logged, and are stripped from shared or pasted links.
- Lectures are transcribed on the phone. Course content is stored only on the
  phone and, if the student chooses, in the student's own Google Drive.
- Google Drive access is limited to `drive.file` (files Lectra creates or the
  student picks); a phone copy is deleted only after Drive confirms the same
  size and MD5 checksum, re-checked just before deletion.
- HTTPS only, platform certificate authorities only, no cleartext, no backups
  of app data, private notification entry point and immutable
  PendingIntents, non-exported components, debug-only test hooks compiled out
  of release builds.
- Detecting a recording is never treated as permission to download it.
  DRM-protected or segmented streams are refused.

## Supported institutions

| Institution | Status |
|---|---|
| PSB Academy (Blackboard Learn Ultra `psbacademyedu.blackboard.com`, Collaborate `au` region) | **Tested** on a real student account |
| Any other Blackboard Learn institution | Can be added; shown *Not tested*; no download route beyond Collaborate's own download option |

## Known limitations

- **Google Drive for other students**: the Google OAuth app is in *Testing*
  status. Only Google accounts added as test users can connect Drive, and
  Google may ask them to reconnect after about 7 days. Phone-only use needs
  no Google account. Production OAuth (branding verification, privacy policy
  page) is planned for Phase 11.
- Only one real student account and one institution were tested. A second
  real account, a provider-enabled Collaborate download and joining a live
  class were not available during the final validation.
- Collaborate's *Recent Recordings* list is the source of the catalog. Lectra
  now reads all of its pages; whether Collaborate keeps very old recordings in
  that list was not verified over a full semester.
- Whisper models are English (`base.en`); transcription quality depends on
  the audio.
- Lectra is not on Google Play and has no automatic update check.

## Responsible use

Lectra is for personal study. Download only recordings you have permission to
use, keep them for your own revision, and never sell or redistribute them.
PSB Academy allows recordings to be downloaded for personal revision; sale and
unauthorized redistribution are forbidden. Lectra respects each recording's
own download setting and every institution rule, and every build asks the
student to accept the Responsible Use Agreement on first launch.

## How Lectra was built

Lectra is a piece of **professional, openly AI-assisted software
engineering**. The owner acted as product owner, tester and
decision maker. ChatGPT served as software architect and product adviser.
Most of the code, tests and documentation were written by AI coding agents
(**Claude Code** and **OpenAI Codex**) under the owner's direction, phase by
phase, each phase ending with acceptance criteria checked on a real phone.
Commits keep their co-author lines. The value shown here is product ownership,
architecture, security, testing, documentation and CI/CD, not hand-written
code.

## Third-party software and acknowledgements

- [whisper.cpp](https://github.com/ggml-org/whisper.cpp) (MIT) and the
  OpenAI Whisper model weights (MIT); the licence notice ships in the APK
  (`assets/licenses/whisper.cpp.txt`).
- AndroidX, Jetpack Compose, Material 3, WorkManager, DataStore, WebKit
  (Apache 2.0); Google Play services auth (Android SDK License / Google APIs
  Terms of Service); Material Icons (Apache 2.0).
- Full list with versions and reasons: [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md).

Blackboard, Collaborate, Google Drive and other names are trademarks of their
owners. Lectra is an independent student project, not affiliated with or
endorsed by Anthology, Blackboard, PSB Academy, Coventry University or Google.

## Project documents

- [docs/PRODUCT_VISION.md](docs/PRODUCT_VISION.md) · [docs/ROADMAP.md](docs/ROADMAP.md) · [docs/PROJECT_STATUS.md](docs/PROJECT_STATUS.md) · [docs/FEATURE_BACKLOG.md](docs/FEATURE_BACKLOG.md)
- [docs/FINAL_ENGINEERING_AUDIT.md](docs/FINAL_ENGINEERING_AUDIT.md) · [docs/RELEASE_NOTES_v1.0.0.md](docs/RELEASE_NOTES_v1.0.0.md)
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) · [docs/SIGNING.md](docs/SIGNING.md) · [docs/GOOGLE_SETUP.md](docs/GOOGLE_SETUP.md) · [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md)
- Phase records: [2](docs/PHASE_2.md) · [3](docs/PHASE_3.md) · [4](docs/PHASE_4.md) · [5](docs/PHASE_5.md) · [5.5](docs/PHASE_5_5.md) · [6](docs/PHASE_6.md) · [7](docs/PHASE_7.md) · [7.3](docs/PHASE_7_3.md) · [Calendar](docs/CALENDAR.md) · [Multi-institution](docs/MULTI_INSTITUTION.md) · [v1](docs/PHASE_V1.md) · [v1 review](docs/PHASE_V1_REVIEW.md)
- [CLAUDE.md](CLAUDE.md): the engineering, security and process rules the agents follow.

## Credits

**Made by Lou-Ming.** Built for students, by a student.

- GitHub: [Maxime35510](https://github.com/Maxime35510)
- LinkedIn: [LinkedIn](https://www.linkedin.com/in/lou-ming-dastot/)

No open-source licence has been chosen for Lectra's own code yet; until one is
added, all rights are reserved.
