# CLAUDE.md — Lectra

Lectra is a free Android app for Blackboard, built **PSB-first** (owner,
30 Nov 2026): first and foremost for PSB Academy students (Coventry University programmes) and as the owner's portfolio; no commercial ambition; an
exceptional app for PSB rather than an average one for every university
("The student companion for Blackboard"). It first turns long
Blackboard lecture recordings into video, audio and timestamped transcripts,
stored on the phone and/or Google Drive, for revision with the student's own
AI assistant; later it helps follow courses (resources, calendar, live
classes, notifications). Free, no ads, no subscription, no permanent server,
local AI. Reference institution: PSB Academy (Coventry University); the
architecture is multi-institution. Tagline: "From lectures to knowledge."

**Read first, every session:** [docs/PRODUCT_VISION.md](docs/PRODUCT_VISION.md)
(mission, principles, excluded features), [docs/ROADMAP.md](docs/ROADMAP.md)
(approved phases) and [docs/PROJECT_STATUS.md](docs/PROJECT_STATUS.md)
(what really works, bugs, blockers, next action); approved future features
are in [docs/FEATURE_BACKLOG.md](docs/FEATURE_BACKLOG.md) (never build them
before their phase). Status words: Implemented, Tested, Partially
implemented, Planned, Blocked, Requires investigation. The versioned documents are
the source of truth, not the memory of earlier sessions. Update
PROJECT_STATUS.md (and ROADMAP.md if needed) at the end of every phase.

## Roles and communication

- Product owner and tester: the student. Software architect and product
  adviser: ChatGPT. Implementation: Claude Code (Codex may also contribute;
  preserve its work).
- Talk to the product owner in **French**. Write code, comments, technical
  documentation, file names and commit messages in **English**. The app UI is
  in **English**.
- Explain significant technical decisions briefly; the owner is learning.
- Lectra is **professional AI-assisted software engineering**, openly: never
  hide that agents write code. Keep the co-author lines in commits and say in
  PRs how work was produced; keep decisions, evidence and limits in the docs.
  The portfolio shows the owner steering agents, architecture, security,
  tests, documentation and CI/CD.
- PSB-first = PSB Academy is the reference institution for development and
  real tests; Lectra no longer actively seeks compatibility with every
  university (other providers, Excel/Word/OCR timetables) unless a real PSB
  need appears. **The multi-institution support is kept in full**: never
  remove, hide or modify its interface, the first-launch institution choice
  or the institution management in Settings (portfolio value).

## Development environment constraints

- The owner develops on a Windows PC (`C:\Dev\Lectra`, GitHub
  `Maxime35510/Lectra`) with ADB connected to the test phone (HONOR 600 Pro,
  Android 17), and sometimes from the phone only (Claude Code Cloud). Check
  `adb devices` before assuming the phone is reachable.
- Debug app `com.lectra.app.debug`, release app `com.lectra.app` (stable
  signing key). Install over the existing app (`adb install -r`); never
  uninstall Lectra without approval: it holds the owner's Blackboard session
  and Google grants.
- Phone tests may include audio playback, notification sounds and vibration
  when required to validate a feature. Keep testing minimally disruptive. Do
  not access unrelated applications or personal files. Restore any device
  settings changed during testing.
- Every deliverable must be buildable by GitHub Actions and installable as an
  APK downloaded on the phone.
- Never ask for signing keys, passwords, tokens or other secrets in the
  conversation. Secrets go into GitHub Secrets, entered by the owner.

## Process

- Work strictly phase by phase. Never start the next phase without explicit
  approval. Each phase ends with its acceptance criteria reported as
  pass/fail with evidence, separating what was actually executed from what is
  assumed.
- Roadmap (details in docs/ROADMAP.md): 1 to 6 done (app + CI, signing,
  Blackboard session, Collaborate diagnostics, media pipeline, Whisper, UX and
  downloads manager, Google Drive) · 7 Blackboard Recording Engine (7.1–7.8 done, merged
  29 Nov 2026 in PR #6; real PSB downloads via the 7.6 route; Release
  build 60 at that merge) · 8 Live Classes & Schedule (PSB calendar: PDF
  import done, PR #11 merged 30 Nov 2026, Release build 87, docs/CALENDAR.md; next, each after approval:
  Blackboard calendar sync, course/timetable association, Join class, Save
  recording when available, timetable updates; Excel/Word/OCR deferred) ·
  next major phase: Notification Center · 9 Attendance Assistant (Qwickly
  postponed: develop nothing about it) · 10 Multi-University Support (brought
  forward by the owner, done and merged 29 Nov 2026 in PR #8, Release build
  71 on the phone, docs/MULTI_INSTITUTION.md) · 11 Google Drive Production · 12 Reliability,
  Security and Public Release.
- Work on a dedicated branch per phase; never merge a PR without the owner's
  approval.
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
- Phase 7 finding (docs/PHASE_7.md): Collaborate's own per-recording flag
  `canDownload` (instructor setting "Allow recording downloads") is false on
  the owner's recordings, and no captions exist. Lectra shows that flag and
  never downloads when it is false or unknown. The download item is hidden on
  devices Collaborate classifies as mobile.
- Phase 7.2 (docs/PHASE_7.md §7.2): acquisition is a background stage of the
  job (`acquisition/`: `CollaborateOffer` off-screen WebView clicking
  Collaborate's own Download action, `ResumableDownloader` with Range /
  If-Range, fresh offers for expired links, verification). Technical
  availability (a signed CDN URL, JDownloader) is not permission: never use a
  playback URL as a download source outside the PSB personal-revision route
  below, never alter `canDownload`, never replay tokens. Offered URLs stay in memory only. Debug builds have a simulated
  provider (`files/debug_sim_collaborate/`) and an offer probe; release
  builds compile stubs. Inside a cancelled coroutine, keep all cleanup in one
  `withContext(NonCancellable)` block (a dispatcher switch skips the rest).
- Phase 7.3 (docs/PHASE_7_3.md): Courses reads Blackboard only through
  `catalog/CatalogSync` (module list > 6 h, module > 30 min, never offline,
  no retry within 5 min; manual refresh always). Do not reintroduce a read on
  every showing of the tab. Blackboard's session expires after about 3 hours
  without activity (sliding expiry in `BbRouter`); it survives force-stop.
  Debug-only diagnostics: `files/debug_cookie_report` (cookie metadata, never
  values) and `LectraPerf` timings.
- Phase 7.5 (docs/PHASE_7.md §7.5): discovery and download are separate.
  Only a `SourceDiscovery` creates an `AuthorizedSource`, which names its
  `DownloadRoute` (provider download action, or institution-published file);
  the transport checks every hop against `DownloadHosts.forRoute`. An
  institution profile can never list `*.bbcollab.com` hosts (Collaborate's
  `canDownload` decides). Courses follows module pages by polling
  (`ModulePageRead`, `PlayerOpenAttempt`), not by `onPageFinished` alone.
- PSB and its instructors allow downloads for personal revision (owner,
  28 Nov 2026; official slide at the start of recordings, quoted in
  docs/PHASE_7.md §7.6); sale and unauthorized redistribution are forbidden.
  `canDownload = false` is Collaborate's download option being off, not an
  institutional or legal prohibition: word it so ("Download option off").
- Phase 7.6 (implemented, docs/PHASE_7.md §7.6): route
  `INSTITUTION_AUTHORIZED_PLAYBACK` takes the media address Collaborate's own
  player receives, in the student's session (`CollaboratePlayerSource`), only
  when `AcquisitionEligibility` says `INSTITUTION`: an institution rule
  (`InstitutionPolicies`, PSB only, never enabled for another institution
  without evidence and the owner's approval), no restriction in the title or
  row, the module confirmed (partner caveat) and the personal-use conditions
  accepted (`PersonalUseStore`). Student confirmations never replace the
  institution rule. Never for DRM or segmented media; CDN host only; player
  kept silent; signed addresses in memory only. Collaborate's own download is
  always preferred when `canDownload` is true.
- Phase 7.7: every build shows the Responsible Use Agreement
  (`settings/ResponsibleUse.kt`, version `rua-v1`, own DataStore) before
  anything else; it is never a permission. ETA: `RateEstimator` ignores the
  jump to a restored point (resume) before its first estimate. Google's
  Drive Picker selects a folder with a long press: `DrivePickerHint` says so.
- Phase 7.8: first launch is the short "Study responsibly." screen (agreement
  `rua-v2`; full terms in Settings › About; "Made by Lou-Ming"). Google Drive
  is shown with its real logo (`ic_google_drive`, never tinted); creator
  credits in Settings › About. The Blackboard session check starts after the
  first frame (cold start 489 → 369 ms). Lists show `RecordingTitles` short
  names; bar icons follow Lectra's theme.
- Calendar milestone 1 (docs/CALENDAR.md): Calendar is the fifth tab
  (owner's approval). Timetables are read on the phone by `calendar/`
  (own PDF text extractor, no OCR when a text layer exists, no dependency);
  PSB's weekly grid is the parser (others only for a real PSB need). Never invent a
  time, session number, class URL or recording; holidays and breaks are day
  notes; classes missing from a newer timetable are removed only when it is
  complete and the student confirms. Storage: JSON per institution and
  Blackboard account (`files/institutions/<id>/calendar/`). The owner's
  timetable is never committed: tests use `SyntheticTimetablePdf`, and
  `RealTimetableTest` runs only with `LECTRA_REAL_TIMETABLE` set locally.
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

- Multi-institution (docs/MULTI_INSTITUTION.md): every Blackboard-dependent
  part is resolved from an `institution/Institution` (Institution Manager,
  `files/institutions/`). Never hard-code an institution's host again. Allowed
  hosts are per institution, exact match: its Learn host, its sign-in hosts
  (reviewed for a tested profile; approved one by one by the student for an
  institution they added) and its Collaborate regions (`au` only, others
  rejected until confirmed). Only PSB Academy is a tested profile
  (`KnownInstitutions`); any other institution is shown "Not tested" and is
  announced compatible only after real tests and the owner's approval.
- Every WebView is created by `web/WebSessions.create` in its institution's
  WebView profile (AndroidX WebKit `MULTI_PROFILE`; PSB keeps the Default
  profile). Without profile support, only one institution stays signed in
  and switching clears the shared storage. Never use `CookieManager.getInstance()`
  or `WebStorage.getInstance()` directly. A background job uses its own
  institution (`JobRecord.institutionId`), never the active one.
- Institution authorizations (`InstitutionPolicies.forInstitution`) bind to a
  tested profile's ID and host, never to a typed name or address; the PSB
  rule is never inherited. A typed institution address keeps no query string
  or temporary path (`InstitutionUrl`).
- Collaborate playback links look like
  `https://au.bbcollab.com/collab/ui/session/playback/load/<32-hex recording ID>?authToken=<JWT>`.
  The `authToken` is a temporary credential (observed lifetime: 300 s).
- Local files: Import local file, or Android's Share menu (audio, video,
  WebVTT/SRT captions). Shared files are copied into private storage first
  (their read grant ends with the screen). Captions are converted to TXT
  without Whisper.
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
  download neither the provider nor an institution rule allows can be
  selected but never queued.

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
- Never bypass DRM, authentication or access controls. Acquire only what
  the provider's own interface offers, or what an institution's recorded
  written authorization allows (Phase 7.6 route, with its confirmations).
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
