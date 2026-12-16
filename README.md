<div align="center">

# Lectra

**From lectures to knowledge.**

The student companion for Blackboard: turn long lecture recordings into
timestamped transcripts, audio and video on your phone, and keep your
timetable at hand.

![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
![On-device AI](https://img.shields.io/badge/transcription-on%20device-3F51B5)
![No ads, no tracking](https://img.shields.io/badge/no%20ads-no%20tracking-555555)

<img src="docs/screenshots/home.png" width="200" alt="Home"> &nbsp;
<img src="docs/screenshots/calendar.png" width="200" alt="Calendar"> &nbsp;
<img src="docs/screenshots/transcript.png" width="200" alt="Transcript"> &nbsp;
<img src="docs/screenshots/home-dark.png" width="200" alt="Home, dark theme">

<sub>All screenshots use synthetic data: a generated lecture and a fictitious timetable.</sub>

</div>

---

## Why Lectra

University lectures recorded in Blackboard Collaborate often run two to three
hours, and the web player is hard to use on a phone and impossible to search.
Lectra gives you the lecture as a **timestamped transcript** you can search,
read offline or give to the AI assistant of your choice, plus the audio or
video if you want them.

- **Private by design.** Speech recognition runs on your phone. No Lectra
  server, no account, no ads, no analytics.
- **Respects the rules.** Lectra downloads only what the recording's own
  settings or your institution's written policy allow.
- **Free.** No subscription, no in-app purchase.

Lectra is built **PSB-first**: PSB Academy (Blackboard Learn Ultra and
Collaborate) is the tested institution. Other Blackboard institutions can be
added and are labelled *Not tested*.

## Features

| | |
|---|---|
| **Courses** | Your Blackboard modules and their Collaborate recordings, with search, *NEW* badges, multi-selection and Collaborate's own player. |
| **Transcripts** | On-device Whisper (`base.en`), about 11× faster than real time on a recent phone. Captions files (VTT, SRT) are converted directly. |
| **Audio and video** | Lossless M4A and MP4, saved to `Downloads/Lectra`, your own Google Drive, or both. |
| **Downloads** | Background queue with progress, remaining time, cancel, resume after a restart, history and a built-in transcript viewer. |
| **Calendar** | Your PDF timetable read on the phone: month view, next class, in person or online, safe updates when a new version comes out. |
| **Join class** | One tap from Home or Calendar to your linked Blackboard course or a saved class link. |
| **Notifications** | Class reminders, new recordings, finished transcripts and timetable changes, plus an in-app notification centre. |
| **Institutions** | One Blackboard session, course list and calendar per institution, kept apart. |

## Install

1. Open the [latest release](https://github.com/Maxime35510/Lectra/releases/latest)
   (or the [website](https://maxime35510.github.io/lectra/)) on your phone and
   download `lectra-<version>-build<number>-<commit>-release.apk` (64-bit ARM
   phone, Android 10 or newer).
2. Open the file and allow your browser or Files app to install apps when
   Android asks. Play Protect may warn about an unknown developer: Lectra is
   not distributed through Google Play.
3. Install, then open **Lectra**.

Updates install over the previous version and keep your data. To check a
download, compare its SHA-256 with `SHA256SUMS.txt` in the release; the
signing certificate's SHA-256 is
`1051bd6395d857f27c4e075b52bd71dfc606582ded8d7b12fcff437ac9b586a6`.

## User guide

### 1. First launch

Read and accept **Study responsibly.**, then choose your institution:
**PSB Academy**, or **Other institution** with its name and Blackboard
address. You can change or add institutions later in **Settings ›
Institution**.

### 2. Connect Blackboard

Tap **Connect** next to *Blackboard* on Home and sign in on your institution's
own page (Microsoft sign-in and MFA work as usual). Lectra never sees your
password. The session stays on your phone; if it expires, Lectra asks you to
connect again.

### 3. Turn a recording into a transcript

- **From Courses:** open a module to see its recordings. Tap a recording for
  its details, then **Open in player** or **Use on Home**, or select several
  and tap **Process selected**. Each recording shows what is allowed:
  *Download offered*, *Download option off* or *Download unavailable*.
- **From a file:** on Home, tap **Add lecture › Import local file** and pick
  an audio, video or captions file. Files shared to Lectra from another app
  work too.
- Choose the outputs (**Transcript (TXT)**, **Audio (M4A)**, **Video (MP4)**)
  and where to save them, then **Start processing**. The first transcription
  asks to download the speech model once (57 MB).

Follow progress in **Downloads**. When a transcript is ready, open it from
Home's *Recent transcripts*: search it, copy it or share it.

> **PSB Academy students:** PSB allows recordings to be downloaded for
> personal revision. Lectra asks you once to confirm each module and accept
> the personal-use conditions (**Settings › Personal revision**).

### 4. Import your timetable

In **Calendar**, tap **Import timetable** and choose your timetable PDF. The
file is read on your phone only. Check the preview (dates, lectures, online
classes, anything missing), then import. When a newer version is published,
import it the same way: Lectra shows what changed before applying it.

### 5. Join a class and get reminders

Open a class in Calendar to link its **Blackboard module** (Lectra suggests
it from your courses) or save a **Class link**. **Join class** then appears on
Home and in Calendar. Choose reminder times in **Settings › Notifications**,
and allow *Alarms & reminders* for reminders on time while the phone sleeps.

### 6. Save to Google Drive (optional)

In **Settings › Accounts**, tap **Connect Google Drive**, then pick your
account and a folder. Lectra can only see the files it creates and the
folders you pick. With **Delete phone copy after upload**, the phone copy is
deleted only after Drive confirms an identical file.

### Tips

- **Wi-Fi only** and **Process while charging only** in Settings keep long
  downloads and transcriptions off mobile data and battery.
- The bell on Home opens the **notification centre**.
- **Theme:** System, Light or Dark in Settings.

## Screenshots

| Import timetable | New lecture | Notifications | Institutions |
|---|---|---|---|
| <img src="docs/screenshots/timetable-import-dark.png" width="190" alt="Timetable import preview"> | <img src="docs/screenshots/new-lecture.png" width="190" alt="New lecture"> | <img src="docs/screenshots/notifications.png" width="190" alt="Notification centre"> | <img src="docs/screenshots/institutions.png" width="190" alt="Institution settings"> |

| First launch | Calendar (dark) | Transcript (dark) | About |
|---|---|---|---|
| <img src="docs/screenshots/onboarding-dark.png" width="190" alt="First launch"> | <img src="docs/screenshots/calendar-dark.png" width="190" alt="Calendar, dark theme"> | <img src="docs/screenshots/transcript-dark.png" width="190" alt="Transcript, dark theme"> | <img src="docs/screenshots/about.png" width="190" alt="About and credits"> |

## Privacy and security

- Sign-in happens on your institution's and Microsoft's own pages. Lectra
  never reads, stores or fills in passwords.
- Cookies, Collaborate access tokens and signed media addresses stay inside
  the app. They are never logged, exported or shared.
- Lectures are transcribed on the phone. Your files stay on your phone and,
  if you choose, in your own Google Drive (`drive.file` access only).
- HTTPS only, an allowlist of institution hosts, no app-data backups, and no
  third-party SDK for analytics, crash reporting or ads.

Details: [docs/FINAL_ENGINEERING_AUDIT.md](docs/FINAL_ENGINEERING_AUDIT.md).

## Responsible use

Lectra is for personal study. Only download recordings you are allowed to
use, keep them for your own revision, and never sell or share them. Lectra
follows each recording's download setting and your institution's rules, and
never bypasses DRM or access controls.

## Known limitations

- **Google Drive** is optional. Google's brand verification of Lectra is
  still pending, so Google's consent screen may show Lectra as unverified or
  without its logo. Drive has not yet been tested with an account that was
  never a test user. Everything else works without Drive.
- Tested with one institution (PSB Academy) and one Android phone. Joining a
  live class and a recording whose Collaborate download option is on could
  not be tested.
- English speech model only.
- No Google Play listing and no automatic update check.

## Under the hood

Kotlin, Jetpack Compose and Material 3 in a single module organised by
feature; whisper.cpp built for ARM64 with the NDK; Android's own media APIs
(no FFmpeg); WorkManager and AlarmManager for background work; AndroidX
WebKit profiles to keep each institution's session apart. More than 370 unit
tests, lint with warnings as errors, and signed release builds on GitHub
Actions with every action pinned by commit.

| | |
|---|---|
| Architecture | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| Dependencies and licences | [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md) |
| Release notes | [docs/RELEASE_NOTES_v1.0.0.md](docs/RELEASE_NOTES_v1.0.0.md) |
| Engineering audit | [docs/FINAL_ENGINEERING_AUDIT.md](docs/FINAL_ENGINEERING_AUDIT.md) |
| Roadmap and status | [docs/ROADMAP.md](docs/ROADMAP.md), [docs/PROJECT_STATUS.md](docs/PROJECT_STATUS.md) |
| Build and signing | [docs/SIGNING.md](docs/SIGNING.md), [docs/GOOGLE_SETUP.md](docs/GOOGLE_SETUP.md) |

To build from source: JDK 21, Android SDK 37, NDK 28.2 and CMake 3.31, then
`./gradlew assembleDebug`.

## Built with AI, openly

Lectra is a piece of AI-assisted software engineering. Its owner directed the
product, the decisions and the testing; ChatGPT served as architecture and
product adviser; most code, tests and documentation were written by
**Claude Code** and **OpenAI Codex**, phase by phase, each phase checked on a
real phone. Commits keep their co-author lines, and the rules the agents
follow are in [CLAUDE.md](CLAUDE.md).

## Credits

**Made by Lou-Ming.** Built for students, by a student.
[GitHub](https://github.com/Maxime35510) · [LinkedIn](https://www.linkedin.com/in/lou-ming-dastot/)
· Support: malamax35510@gmail.com · [Website](https://maxime35510.github.io/lectra/)

Speech recognition by [whisper.cpp](https://github.com/ggml-org/whisper.cpp)
(MIT) with OpenAI's Whisper models (MIT). Blackboard, Collaborate and Google
Drive are trademarks of their owners. Lectra is an independent project, not
affiliated with or endorsed by Anthology, PSB Academy, Coventry University or
Google.

No open-source licence has been chosen for Lectra's own code yet; until one
is added, all rights are reserved.
