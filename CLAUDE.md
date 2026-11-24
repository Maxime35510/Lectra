# CLAUDE.md — Lectra

Lectra is a personal Android app that turns PSB Academy / Coventry University
Blackboard lecture recordings into study material (timestamped transcripts,
optionally audio and video), stored on the phone and/or Google Drive.
Tagline: "From lectures to knowledge."

## Roles and communication

- Product owner and tester: the student. Software architect and reviewer: an
  external AI reviewer. Implementation: Claude Code.
- Talk to the product owner in **French**. Write code, comments, technical
  documentation, file names and commit messages in **English**. The app UI is
  in **English**.
- Explain significant technical decisions briefly; the owner is learning.

## Development environment constraints

- The owner develops **only from an Android phone** (Claude Code Cloud +
  GitHub + GitHub Actions). Never assume a PC, Android Studio, ADB, an
  emulator or a local Android SDK on their side.
- Every deliverable must be buildable by GitHub Actions and installable as an
  APK downloaded on the phone.
- Never ask for signing keys, passwords, tokens or other secrets in the
  conversation. Secrets go into GitHub Secrets, entered by the owner.

## Process

- Work strictly phase by phase. Never start the next phase without explicit
  approval. Each phase ends with its acceptance criteria reported as
  pass/fail with evidence, separating what was actually executed from what is
  assumed.
- Roadmap: 1 minimal app + CI · 2 Blackboard authentication and persistent
  session · 3 actual media provider identification · 4 authorized media and
  transcript acquisition · 5 local Whisper transcription · 6 Google Drive ·
  7 automated processing workflow · 8 notifications and sharing · 9 history,
  queue and preferences · 10 testing, security, performance.
- Never claim that Blackboard or provider media detection/download works
  until the owner has tested it on a real, authorized source.
- Identify the actual media provider (Phase 3) before writing any
  provider-specific acquisition code.
- Never simulate success: no fake detection, transcription, upload or
  progress. Unimplemented features are visibly marked as such in the UI.
- Do not require Android developer registration or OAuth production
  configuration before they are needed for testing.

## Architecture

- Single `app` module, package-by-feature under `com.lectra.app`
  (`model`, `web`, `detection`, `acquisition`, `media`, `transcription`,
  `drive`, `work`, `storage`, `settings`, `ui`, `util`). Create a package only
  when its phase needs it.
- Manual dependency injection (an `AppContainer` when needed). No Hilt, no
  navigation library, no multi-module setup without a demonstrated need.
- Kotlin, Jetpack Compose, Material 3, coroutines/Flow, DataStore for
  preferences.
- One processing job at a time initially, but design job state keyed by a
  job ID with an immutable job specification (source, outputs, Google account,
  destination) and persisted checkpoints, so a queue and history can be added
  in Phase 9 without redesign.
- Background work: see docs/ARCHITECTURE.md. Android 16 applies job runtime
  quotas to jobs running alongside a foreground service, so long CPU work
  (transcription) is not assumed to fit in a WorkManager worker. Decide in
  Phase 7 with measurements.
- Google account switching uses `AuthorizationRequest.Builder.setAccount()`
  and `setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)`. Switching
  account must NOT revoke the previous account. `revokeAccess()` is only for
  explicit disconnection. A job never moves to another account silently.
- Media: prefer platform APIs (MediaExtractor, MediaMuxer, MediaCodec), then
  Media3 if needed. **FFmpeg and yt-dlp are not allowed** unless a verified
  requirement justifies them and the owner approves.
- Whisper: whisper.cpp built from pinned sources; models downloaded after
  install and verified by SHA-256; never bundled in the APK or committed.
- Dependencies: every version pinned in `gradle/libs.versions.toml`; GitHub
  Actions pinned by commit SHA. Before adding a dependency, check maintenance,
  licence and size, and record it in docs/DEPENDENCIES.md.

## Security and privacy (non-negotiable)

- Never commit: credentials, cookies, tokens, keystores, signing passwords,
  OAuth client secrets, lecture recordings, transcripts, logs containing URLs,
  AI model binaries. `.gitignore` enforces most of this; check `git status`
  before every commit.
- Course content must never be uploaded to the development environment.
  Diagnostics shared with developers contain domains and content types only.
- Never collect, intercept, store or autofill passwords. Use official
  sign-in pages; support normal MFA. Never export cookies or tokens outside
  the app process.
- Never bypass DRM, disabled downloads, authentication or access controls.
  Only acquire what the provider's own interface explicitly offers.
  Detection is not the same as download authorization.
- WebView: no `addJavascriptInterface`; navigation restricted to an allowlist
  of hosts; HTTPS only; web content and provider metadata are untrusted.
- Never disable TLS verification. No cleartext traffic.
- Treat all external input (typed URLs, Share menu text, web pages,
  metadata) as untrusted; validate and bound it.
- Logs: domains only, never full URLs, query strings, headers or tokens. No
  analytics or crash-reporting SDKs.
- Google Drive: `drive.file` scope only; folders private by default; never
  create public sharing permissions automatically; report upload success only
  after Drive confirms it; keep local files until uploads are confirmed.
- Least privilege: add Android permissions only in the phase that needs them,
  with a justification. Phase 1 has no permissions at all.
- App data is excluded from backups (`allowBackup=false`, extraction rules).

## Code quality

- No blocking I/O on the main thread. Stream large media; never load whole
  files into RAM. Support lectures longer than two hours.
- Unit tests for pure logic (URL validation, parsing, formatting, file-name
  sanitising, state reducers). Keep such logic free of Android types so it
  runs on the JVM.
- CI (lint with warnings as errors, unit tests, APK build) must pass before a
  phase is reported complete.
- Commit messages: Conventional Commits style, in English.
