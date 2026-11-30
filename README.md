# Lectra

*From lectures to knowledge.*

Lectra is a free Android app, specialised in Blackboard, for turning
university lecture recordings into study material: timestamped transcripts first, and optionally
audio and video, saved on the phone and/or in Google Drive. It is built for
personal, authorized study only and respects institutional access controls.

## Status

**Version 0.1.0 (Lectra Release build 87). Phases 1 to 7 and Phase 10 (multi-institution support, brought forward) are complete. Phase 8 has started: Calendar milestone 1 (PSB PDF timetable import) is merged (PR #11). Lectra is PSB-first and openly built with AI agents (docs/PRODUCT_VISION.md).**
Current state, bugs and blockers: [docs/PROJECT_STATUS.md](docs/PROJECT_STATUS.md).

Confirmed lecture provider: **Blackboard Collaborate** (`au.bbcollab.com`),
reached from Blackboard Learn (`psbacademyedu.blackboard.com`).
Tested institution: **PSB Academy**. Other Blackboard institutions can be
added (name and Blackboard address); they are shown *Not tested* until real
tests.

| Feature | Status |
|---|---|
| Blackboard and Collaborate link input and validation, Share-menu reception | Implemented |
| Removal of Collaborate access tokens from pasted links | Implemented |
| Output checkboxes (Video MP4, Audio M4A, Transcript TXT) and destination, remembered | Implemented (Phase 5) |
| Bottom navigation (Home, Courses, Calendar, Downloads, Settings), System/Light/Dark theme | Implemented (Phase 5.5; Calendar added in Calendar milestone 1) |
| Calendar: PDF timetable import on the phone (preview, confirmation, re-import without duplicates, newer versions), month and day views, in person / online, corrections, offline | Implemented, tested with the owner's PSB timetable (Calendar milestone 1, [docs/CALENDAR.md](docs/CALENDAR.md)); Excel, Word, photos, Blackboard calendar, reminders: planned |
| Home dashboard with Add lecture, in-app transcript viewer (search, copy, share) | Implemented (Phase 5.5) |
| Home adapted to the Blackboard session (checked at launch) | Implemented (Phase 5.5) |
| Downloads: persistent queue and history, ETA, reorder, cancel, resume, retry, open, share, delete outputs | Implemented (Phase 5.5) |
| Courses: expandable modules, counts, search, refresh, NEW detection per account, statuses, multi-selection | Implemented; allowed recordings are queued at once and downloaded in the background (Phase 7.2); PSB recordings are allowed for personal revision (Phase 7.6) |
| Settings: accounts, phone folder (system folder picker), temporary files, Wi-Fi only, charging only, notification sound, theme | Implemented (Phase 5.5) |
| Blackboard sign-in, persistent session, in-app course browsing | Implemented (Phase 2) |
| Several institutions (one active), first-launch choice, Settings › Institution, one WebView profile (session, cookies) and catalog per institution, migration of the PSB install | Implemented (Phase 10 brought forward); PSB tested, other institutions fictitious only ([docs/MULTI_INSTITUTION.md](docs/MULTI_INSTITUTION.md)) |
| My Courses / My Recordings catalog, search, open in Collaborate player, recording selection | Implemented (Phase 3) |
| Collaborate download and caption availability | Read from Collaborate's own flags: Download option off / offered / unavailable (Phase 7) |
| Download under the institution's authorization | PSB Academy only: personal-revision downloads with module confirmation and personal-use conditions (Phase 7.6) |
| Local media processing: import, lossless MP4/M4A, 16 kHz WAV for Whisper, saved to Downloads/Lectra | Implemented (Phase 4) |
| Collaborate media download | Guarded official-download path implemented for `canDownload=true`, not yet verified on a real allowed recording. The owner's three recordings have `canDownload=false` (docs/PHASE_7.md) |
| Import from Android's Share menu (audio, video, WebVTT/SRT captions) | Implemented (Phase 7) |
| Captions (VTT, SRT) to timestamped TXT without Whisper; metadata header; duplicate prevention | Implemented (Phase 7) |
| Local Whisper transcription (`base.en`, English, automatic settings), timestamped UTF-8 TXT, preview and sharing | Implemented (Phase 5) |
| Background processing: foreground service, silent progress notifications, cancel, checkpoint and resume | Implemented (Phase 5) |
| Google Drive: several accounts, folder per account (Drive Picker), resumable verified uploads, Lectra/Module/Recording tree, Wi-Fi only, safe deletion of the phone copy | Implemented (Phase 6); see docs/PHASE_6.md and docs/GOOGLE_SETUP.md |

Permissions: Internet (Blackboard pages and the one-time speech model
download), network state (for "Wi-Fi only"), foreground service,
notifications (optional) and wake lock, the last three only for running a
transcription in the background
([docs/PHASE_5.md](docs/PHASE_5.md)). Authentication is performed inside the
institution's real Blackboard and Microsoft pages.

## Install the APK from an Android phone

Every push builds the app on GitHub Actions. Two ways to get the APK:

**A. From a prerelease (recommended: direct APK download)**

1. In the GitHub app or in your phone's browser (signed in to GitHub), open
   the repository, then **Actions › Android build › Run workflow**.
2. Choose the branch, tick **Publish the APK as a GitHub prerelease**, then
   run it. Wait for the green check (about 5 to 10 minutes).
3. Open the repository's **Releases** page, open the newest
   `Lectra v0.1.0-build.N` prerelease and tap `lectra-…-release.apk`
   (stable key, the normal choice once signing is configured) or
   `lectra-…-debug.apk` (throwaway key).

**B. From a workflow artifact (ZIP)**

1. Open **Actions**, then the latest successful **Android build** run.
2. Under **Artifacts**, download **lectra-apk** (a ZIP file).
3. Open the ZIP in the **Files** app, extract it, then tap the `.apk`.

**Installing**

1. When Android asks, allow your browser or Files app to install unknown apps
   (Settings › Apps › Special app access › Install unknown apps).
2. Tap **Install**. Google Play Protect may warn about an unknown developer.
   This is expected for a personal build; check that the file came from this
   repository before continuing.
3. **Release APKs** (`com.lectra.app`, "Lectra") are signed with the stable
   key and install as updates over each other.
   **Debug APKs** (`com.lectra.app.debug`, "Lectra Debug") use a key that
   changes on every build: uninstall the previous Lectra Debug before
   installing a new one. See [docs/SIGNING.md](docs/SIGNING.md).

## Build (CI)

`.github/workflows/android.yml` runs `lint` (warnings are errors),
`testDebugUnitTest` and `assembleDebug` on Ubuntu with JDK 21, and uploads the
APK, its SHA-256 checksums, and the lint and test reports.

Toolchain: Gradle 9.9.2 (wrapper, checksum-verified), Android Gradle Plugin
9.5.2, Kotlin 2.4.21, compileSdk 37.2, targetSdk 37, minSdk 29
(Android 10). Dependency versions live in `gradle/libs.versions.toml`.

## Project documents

- [docs/PRODUCT_VISION.md](docs/PRODUCT_VISION.md): mission, users, principles, excluded features.
- [docs/ROADMAP.md](docs/ROADMAP.md): approved phases 7 to 12.
- [docs/PROJECT_STATUS.md](docs/PROJECT_STATUS.md): what works, bugs, blockers, next action.
- [CLAUDE.md](CLAUDE.md): engineering, security and process rules.
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): architecture and open technical decisions.
- [docs/SIGNING.md](docs/SIGNING.md): how stable release signing will be set up.
- [docs/PHASE_2.md](docs/PHASE_2.md): authenticated Blackboard WebView design and validation.
- [docs/PHASE_3.md](docs/PHASE_3.md): course and recording catalog, Collaborate player access, observations.
- [docs/PHASE_4.md](docs/PHASE_4.md): Collaborate media investigation, media pipeline, silent validation.
- [docs/PHASE_5.md](docs/PHASE_5.md): on-device Whisper transcription, background processing, resume.
- [docs/PHASE_5_5.md](docs/PHASE_5_5.md): interface redesign, downloads manager, ETA, Settings, Courses.
- [docs/PHASE_6.md](docs/PHASE_6.md): Google Drive authorization, organisation, resumable uploads, local deletion.
- [docs/PHASE_7.md](docs/PHASE_7.md): Collaborate investigation, Phase 7.2 acquisition engine (resumable background downloads, authorization model), Share import, captions, duplicates and remaining limits.
- [docs/PHASE_7_3.md](docs/PHASE_7_3.md): Courses cache and performance (before/after measurements), one Google Drive folder per account, Blackboard session persistence.
- [docs/MULTI_INSTITUTION.md](docs/MULTI_INSTITUTION.md): institution profiles, WebView session isolation, address validation, migration, validation.
- [docs/FEATURE_BACKLOG.md](docs/FEATURE_BACKLOG.md): approved future features (calendar, player, search, multi-institution…), not yet developed.
- [docs/GOOGLE_SETUP.md](docs/GOOGLE_SETUP.md): Google Cloud Console setup (OAuth clients, APIs, test users).
- [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md): dependencies, versions, licences.

## Privacy

Lectra never sends lectures to external transcription services, never stores
Blackboard passwords, and never exports cookies or tokens. Course content
stays on the phone and in the user's own Google Drive.
