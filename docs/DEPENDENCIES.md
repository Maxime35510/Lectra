# Dependencies

All versions are pinned in `gradle/libs.versions.toml` (libraries and
plugins), `gradle/wrapper/gradle-wrapper.properties` (Gradle) and
`.github/workflows/android.yml` (actions pinned by commit SHA).
Versions were checked against Google Maven, Maven Central, the Gradle
Plugin Portal and services.gradle.org on 2026-11-24.

## Build toolchain

| Component | Version | Licence | Notes |
|---|---|---|---|
| Gradle (wrapper) | 9.9.2 | Apache 2.0 | Distribution SHA-256 pinned; wrapper JAR checksum matches the official one |
| Android Gradle Plugin | 9.5.2 | Apache 2.0 | Supports API levels up to 37; requires Gradle 9.6.0+ and JDK 17+; built-in Kotlin support |
| Kotlin (Compose compiler plugin) | 2.4.21 | Apache 2.0 | Overrides AGP's bundled Kotlin Gradle Plugin (2.2.10) |
| JDK (CI) | Temurin 21 | GPLv2 + CE | Build-time only |
| Android SDK | platform 37.2, build-tools 36.0.0 | Android SDK licence | compileSdk 37.2 is required by Compose 1.13 |
| Android NDK | 28.2.13676358 | Android SDK licence | Builds whisper.cpp and the JNI bridge (Phase 5), `arm64-v8a` only |
| CMake | 3.31.6 | BSD 3-Clause | Native build; installed by the SDK manager in CI |

## Runtime libraries (in the APK)

| Library | Version | Licence | Why |
|---|---|---|---|
| Compose BOM | 2026.11.01 | Apache 2.0 | Aligns Compose library versions |
| `androidx.compose.ui:ui` | from BOM | Apache 2.0 | Compose UI |
| `androidx.compose.foundation:foundation` | from BOM | Apache 2.0 | Layout, scrolling, selection |
| `androidx.compose.material3:material3` | from BOM | Apache 2.0 | Material 3 components |
| `androidx.activity:activity-compose` | 1.13.0 | Apache 2.0 | `setContent`, edge-to-edge, back handling |
| `androidx.lifecycle:lifecycle-runtime-compose` | 2.11.1 | Apache 2.0 | `collectAsStateWithLifecycle` |
| `androidx.lifecycle:lifecycle-viewmodel` | 2.11.1 | Apache 2.0 | `ViewModel` |
| `androidx.core:core-ktx` | 1.19.0 | Apache 2.0 | `NotificationCompat` for the processing notifications, `toUri()` (Phase 5) |
| `androidx.datastore:datastore-preferences` | 1.3.0 | Apache 2.0 | Remembers the chosen outputs and destination (Phase 5) |
| `androidx.webkit:webkit` | 1.18.0 (current stable, Nov 2026) | Apache 2.0 | WebView profiles (`ProfileStore`, `WebViewCompat.setProfile`, feature `MULTI_PROFILE`): one cookie jar, storage and cache per institution (multi-institution support, docs/MULTI_INSTITUTION.md). No other way exists in the platform API without one process per institution. Maintained by Google (AndroidX); AAR 289 KB; depends only on `androidx.core` (already present), `androidx.annotation`, `annotation-experimental` and `jspecify` |
| `androidx.work:work-runtime` | 2.12.0 (23 Sep 2026, current stable) | Apache 2.0 | The checks for new recordings after each linked class (persisted one-time jobs with an initial delay, network and battery constraints, kept across reboots) and the planning of class reminders every 12 hours (Lectra v1, [PHASE_V1.md](PHASE_V1.md)); the reminders themselves are alarms, because a WorkManager job did not run in deep Doze on the owner's phone. Maintained by Google (AndroidX, regular releases). AAR 1.26 MB; brings `room-runtime` 2.7.0 and `sqlite` (WorkManager's own job database), `startup-runtime`, `lifecycle-service`/`-livedata`, `tracing`, `concurrent-futures`, `listenablefuture` (Kotlin coroutines were already present). Its manifest adds `RECEIVE_BOOT_COMPLETED` (re-plans jobs after a reboot), `WAKE_LOCK`, `ACCESS_NETWORK_STATE` and `FOREGROUND_SERVICE` (the last three were already declared by Lectra) and its own non-exported receivers and job service. Long processing stays in Lectra's foreground service (ARCHITECTURE.md) |
| `com.google.android.gms:play-services-auth` | 22.0.0 (Aug 2026, current) | Android Software Development Kit License / Google APIs Terms of Service | Google Identity Services `AuthorizationClient` for the `drive.file` scope, account choice, revocation and the native Drive Picker (Phase 6). Brings `play-services-base`, `-basement`, `-tasks`, `-auth-base`, `-auth-api-phone`. About +2.7 MB to the unminified debug APK. Google Drive REST v3 is called over HTTPS with the platform `HttpURLConnection` and `org.json`: no Google API client library |
| whisper.cpp (native, static) | v1.9.5, commit `d1be6fde11ac6e0407606b4e42fe72d34add8037` | MIT | On-device speech recognition. Fetched by CMake `FetchContent`, archive checked by SHA-256 `ff1a9053feb509ff9d7729703355541ae9690073a6b1c40eb692c962e0dc1720`. Builds for Android ARM64 with Armv8-A and Neon. The APK carries the upstream MIT notice at `assets/licenses/whisper.cpp.txt`. |

### Speech models (downloaded after install, never in the APK or the repository)

| Model | File | Size | Licence | Use |
|---|---|---|---|---|
| Whisper `base.en` q5_1 | `ggml-base.en-q5_1.bin` | 57 MB | MIT (OpenAI weights, ggml conversion by ggerganov) | Default for every user |

Source: `huggingface.co/ggerganov/whisper.cpp` at pinned revision
`5359861c739e955e79d9a303bcbc70fb988958b1`. The download is confirmed by the
user, resumable, and verified by size and SHA-256 before installation and
before each use. Other catalogued models (`tiny.en`, `small.en`, multilingual
`base`, `small`) were used for the benchmark only and are not offered in the
interface.

Phase 4 media processing adds **no dependency**. It uses Android's
`MediaExtractor`, `MediaMuxer`, `MediaCodec` and `MediaStore`, plus pure
Kotlin DSP. Coroutines (`kotlinx-coroutines-android` 1.9.0) come transitively
from Lifecycle 2.11.1. Media3 and FFmpeg were evaluated and rejected (see
docs/PHASE_4.md). ffmpeg on the developer PC was used only to generate and
analyse synthetic test files, never in the app.

Icons are two hand-copied Material Icons vectors (Apache 2.0), so the large
icon libraries are not needed.

## Test libraries

| Library | Version | Licence |
|---|---|---|
| JUnit | 4.13.2 | EPL 1.0 |
| org.json:json | 20260719 | Public domain | JVM tests use the library because the Android SDK test stub does not implement JSON parsing. The APK uses the Android platform library. This version fixes [GHSA-ghc9-756g-vrcv](https://github.com/advisories/GHSA-ghc9-756g-vrcv). |

## GitHub Actions

| Action | Version | Commit |
|---|---|---|
| actions/checkout | v7.0.1 | `3d3c42e5aac5ba805825da76410c181273ba90b1` |
| actions/setup-java | v6.3.0 | `d1374f8ac74474200d16ef8ecee22c7ae7a51880` |
| gradle/actions/setup-gradle | v6.4.1 | `8da46b539cd8fe6ab27ca75128919a18d757604c` |
| actions/upload-artifact | v7.0.2 | `cf430e030ddbb5b0abf93d22962f4752f3646cd9` |
| actions/download-artifact | v8.0.2 | `9000827ccba6bdab643e8b6fd33ac0654aef8333` |

## Explicitly excluded

| Component | Reason |
|---|---|
| FFmpeg / FFmpegKit forks | Upstream retired; large native code; LGPL/GPL. Only with a verified need. |
| yt-dlp / youtubedl-android | Embeds Python; would need session cookies. Only with a verified need. |
| Hilt, Navigation, Room | Not justified at the current size. Room is present only as WorkManager's internal dependency; Lectra's own data stays in files. |
| `USE_EXACT_ALARM` | Not used: exact class reminders rely on `SCHEDULE_EXACT_ALARM`, which the student grants and can withdraw (PHASE_V1.md, measured need). |
| Room (re-evaluated for the calendar, Nov 2026) | Needs the KSP plugin and schema migrations for a few hundred records read whole; the calendar uses atomic JSON files like the rest of Lectra (docs/CALENDAR.md). |
| PdfBox-Android, `androidx.pdf` | Several MB or Android 15+ only for text; the calendar's PDF text extraction is pure Kotlin (no dependency added). OCR libraries wait for Calendar milestone 2. |
| Analytics / crash reporting SDKs | Privacy. |
