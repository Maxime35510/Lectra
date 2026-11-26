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
- Roadmap: 1 minimal app + CI · 1.5 stable APK signing · 2 Blackboard
  authentication and persistent session · 3 Collaborate recording access
  diagnostics · 4 authorized media and transcript acquisition · 5 local
  Whisper transcription · 5.5 UX redesign and downloads manager (bottom
  navigation, persistent queue and history, ETA, Settings) · 6 Google Drive ·
  7 automated processing workflow · 8 notifications and sharing · 9
  remaining history, queue and preference work · 10 testing, security,
  performance.
- Never claim that Blackboard or provider media detection/download works
  until the owner has tested it on a real, authorized source.
- Confirmed lecture recording provider: **Blackboard Collaborate** on
  `au.bbcollab.com`, reached from Blackboard Learn on
  `psbacademyedu.blackboard.com`. Collaborate has priority over every other
  provider. Do not write code for other providers without evidence that the
  owner's courses use them.
- Before writing acquisition code, establish on real recordings (Phase 3)
  which authorized options the Collaborate player offers (recording download,
  caption/transcript download). Recognising a recording is not permission to
  download it.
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
- One processing job at a time. Job state is keyed by a job ID with an
  immutable job specification (source, outputs, destination, folder, later
  the Google account) and persisted checkpoints; the queue and history live
  in `work/JobRepository` (one properties file per job).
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

## Lecture sources and entry points

- Allowed hosts: `psbacademyedu.blackboard.com` (Learn) and `au.bbcollab.com`
  (Collaborate), exact match only. Other Collaborate regions are rejected until
  confirmed.
- Collaborate playback links look like
  `https://au.bbcollab.com/collab/ui/session/playback/load/<32-hex recording ID>?authToken=<JWT>`.
  The `authToken` is a temporary credential (observed lifetime: 300 s).
- Entry point 1 (now): paste or share a Blackboard or Collaborate link.
  Collaborate links are reduced immediately to host + recording ID; the token
  is discarded on input.
- Entry point 2 (later): browse My Courses / recordings inside Lectra's own
  authenticated Blackboard WebView, using Blackboard's normal navigation.
  Lectra recognises recording pages; it does not scrape course lists through
  unofficial APIs.
- Expired links are expected. Fresh recording access always comes from the
  owner's authenticated Blackboard navigation, never from replaying or
  extending a token.
- The persistent queue (one CPU job at a time) and multi-selection in
  Courses were brought forward to Phase 5.5 by the owner. Recordings whose
  download the provider does not offer can be selected but never queued.

## Security and privacy (non-negotiable)

- Treat Collaborate `authToken` values, Blackboard and Microsoft cookies, and
  any URL query parameter that looks like a credential as secrets: never log,
  display, export, persist, commit, put in test fixtures or send them
  anywhere. Strip them from user input as early as possible. Tests use
  synthetic tokens only.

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
