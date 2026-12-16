# Lectra v1.0 release candidate engineering audit

## Executive summary

The feature freeze continues in [PR #12](https://github.com/Maxime35510/Lectra/pull/12) in the private repository. PSB Academy remains the reference institution, and institution selection, management and isolation remain part of the product. The first engineering candidate was `1.0.0-rc.1` (build 97, OpenAI Codex). Claude Code took over after Codex's interruption, completed the outstanding validations and the independent review, and produced the `1.0.0` candidate described in [Independent review and completion](#independent-review-and-completion-claude-code-1617-december-2026). Merge, tag and publication require the owner's decision.

## Starting state

- On 16 December 2026 the local checkout directory was absent. A fresh checkout of the existing PR branch was made at `C:\Dev\Lectra`. The existing PR was open, mergeable and unchanged since `ef66d8cd4e00fef8f15c54e35dc3e7d3a3c8da50`. The original [pull request run](https://github.com/Maxime35510/Lectra/actions/runs/46598122697) and [push run](https://github.com/Maxime35510/Lectra/actions/runs/46598110960) passed. The earlier review and its physical-device evidence are in [PHASE_V1_REVIEW.md](PHASE_V1_REVIEW.md).
- HONOR 600 Pro, Android 17 / API 37, ARM64, 4 KiB kernel pages. Release `com.lectra.app` was `0.1.0` build 87 with the stable signing certificate. Debug `com.lectra.app.debug` was `0.1.0-debug` build 1. Release initially reported that Blackboard was disconnected. The owner completed Microsoft authentication on the phone during the audit. Lectra displayed Connected and populated the Courses catalog afterward.
- The engineering corrections are in [`ae4a378`](https://github.com/Maxime35510/Lectra/commit/ae4a378). Its [push run](https://github.com/Maxime35510/Lectra/actions/runs/49770984102) and [PR run](https://github.com/Maxime35510/Lectra/actions/runs/49770992902) failed before signing. Android Lint flagged the concrete WebView client base class for lacking a renderer-exit handler even though every current caller handled it. [`bbf216b`](https://github.com/Maxime35510/Lectra/commit/bbf216b4fdae985f91b81faf6eabdaae9488477e) makes the common client abstract and requires every client to implement renderer cleanup. It also upgrades JSON-java in the JVM test configuration.

## Findings and corrections

| Severity | Finding, root cause and disposition |
|---|---|
| Critical | None confirmed in the reviewed scope. |
| High | Drive accepted a same-size response with no MD5 as verified. A local copy could be eligible for deletion without evidence of identical contents. Upload verification and the independent deletion recheck now require size and matching MD5. The regression exercises both stages with a synthetic Drive response. |
| High | A queued recording carried a Blackboard account, but fresh source discovery only resolved its institution. A different login in the same WebView profile could be used for that job. A real offer now verifies a known job owner against the signed-in Learn identity before each discovery. A failure stops acquisition and asks for the correct account. Legacy provider-download jobs without a known account remain subject to the provider's download flag and institution checks. |
| Medium | The exported activity also accepted internal processing-notification extras. Android's private notification alias now handles these actions. The immutable intent data distinguishes each transcript job so one pending action cannot be overwritten by another. The Android share chooser still requires the user's destination selection. |
| Medium | WebView's navigation callback skips POST, and the application previously relied on it for main-frame network navigation. Institution WebViews now check the initial main-frame request against the same HTTPS origin policy. The visible browser also stops unexpected page starts. Android's resource callback sees only the initial URL in a redirect chain. Microsoft SSO and Collaborate rely on real-device verification; normal subresources continue to use the web platform's origin and content rules. [Android WebViewClient](https://developer.android.com/reference/android/webkit/WebViewClient) |
| Medium | Generic shared-file metadata was queried before validating the URI and on the activity thread. A shared file now requires a readable external content URI with an explicit grant before metadata or bytes are read, and the metadata call runs on the I/O dispatcher. Plain-text links keep their existing validation flow. [Android URI grants](https://developer.android.com/reference/android/content/Context#checkUriPermission(android.net.Uri,int,int,int)) |
| Medium | The only packaged ABI used mandatory Armv8.2 dot-product and FP16 instructions. This could trap on CPUs that satisfy Android's Armv8-A ABI. The candidate builds Whisper for Armv8-A with Neon. A transcription benchmark on a modern phone can catch a material throughput regression. [Android ABIs](https://developer.android.com/ndk/guides/abis#arm64-v8a) |
| Low | The packaged static Whisper library lacked the upstream MIT notice. The APK now carries the license from the hash-pinned upstream archive. [Pinned Whisper license](https://github.com/ggml-org/whisper.cpp/blob/d1be6fde11ac6e0407606b4e42fe72d34add8037/LICENSE) |
| Low | The JVM test dependency JSON-java was affected by a numeric parsing resource-exhaustion advisory. The test pin moves to the first fixed version, `20260719`. Android uses its platform library at runtime. [JSON-java advisory](https://github.com/advisories/GHSA-ghc9-756g-vrcv) |
| Low | Historical phone results in the project status recorded personal account identifiers. The current project status uses role-based descriptions. The historical private Git commits are preserved. |

## Security and dependency review

- Blackboard and Collaborate use exact HTTPS host rules and per-institution WebView profiles. The shared-profile fallback permits one institution session at a time. The app disables WebView file and content access on regular views, mixed content and cleartext. It does not expose a JavaScript bridge. A user-approved sign-in origin applies to the selected institution. The Blackboard personal-use route, the provider permission route, DRM restrictions and per-hop download host checks remain in force.
- The launcher and Android Share target use the public activity. Notifications with app-specific actions use a private alias and immutable PendingIntents. The processing service, class-alarm receiver, interruption receiver, copy-link receiver and narrow cache FileProvider are app-private. Reminder replanning accepts the listed system broadcast actions. The FileProvider grants read access only for the intended share. Backup and transfer rules exclude project data, and the network configuration trusts platform CAs over HTTPS.
- Drive uses `drive.file`, explicit account selection and job-bound account and destination. Resumable upload URLs remain in the app-private job record while a transfer can resume. Recording source credentials stay in memory. The audit used neither credential dumps nor private-media copies. [Google Drive scopes](https://developers.google.com/workspace/drive/api/guides/api-specific-auth) · [Google Drive uploads](https://developers.google.com/workspace/drive/api/guides/manage-uploads)
- The PDF reader applies limits to input, unpacked streams, structure and execution time. Media is parsed with platform components, and the download and processing paths apply size, free-space and cancellation checks. Review covered existing recovery tests and synthetic fixtures.
- Gitleaks 8.30.1 scanned all fetched refs. It inspected 47 non-merge commits in a 59-commit history. Eight rule matches were in synthetic JVM fixtures. A tracked-history filename pass found no PDFs, recordings, transcripts, models, signing keys or credential files in the reviewed extensions. GitHub Dependabot alerts are disabled. The local staged diff passed the secret scan before the engineering commit was pushed.
- OSV was queried for 148 Maven coordinates (resolved runtime graph plus selected test and build tools) and the pinned Whisper source commit. It identified the JSON-java test advisory and an advisory targeting the Whisper HTTP server. Gradle resolved JSON-java `20260719` on the JVM test runtime classpath, and a follow-up OSV query reported no advisories for that version. The Android build excludes the Whisper server and CLI. The JNI path supplies fixed parameters and does not expose the server's offset argument. Continue tracking the upstream native advisory. [Whisper advisory](https://osv.dev/vulnerability/CVE-2026-150756)

## Validation and performance

On `bbf216b`, local Gradle passed `testDebugUnitTest lintDebug lintRelease assembleDebug assembleRelease`. The JVM reported 370 cases across 42 suites, with 368 passes and two skipped private-timetable cases. It exercised Drive and Blackboard transport fixtures, calendar import and merge, queue, cancellation, retries, output verification and notification ownership. Drive's checksum regression and the private notification action regression passed. The repository has no separate Android instrumentation suite.

The optimized, signed candidate is `lectra-1.0.0-rc.1-build97-bbf216b-release.apk` from [private GitHub Actions run 49772929958](https://github.com/Maxime35510/Lectra/actions/runs/49772929958). The [PR build](https://github.com/Maxime35510/Lectra/actions/runs/49772941961) and local verification also passed. The APK SHA-256 is `2e6a7cd6ec8881800d04d019ac05ed341c1ba2af41cf4e80bc65a3ec4856d0ac` and its signer SHA-256 is `1051bd6395d857f27c4e075b52bd71dfc606582ded8d7b12fcff437ac9b586a6`, matching the previous Release on the phone. Local verification covered the CI checksum and Android signature, 16 KiB ZIP alignment, the three AArch64 ELF libraries' 16 KiB load alignment, and the upstream Whisper notice. The candidate manifest has a private notification alias and disabled backups and cleartext. No fixture components, debuggable flag, debug simulation markers or bundled JVM JSON implementation were found.

| Physical-device check | Observed outcome |
|---|---|
| Signed Release update and preserved data | `adb install -r` upgraded `com.lectra.app` from build 87 to build 97 with its original first-install timestamp. Calendar, Downloads history and the visible Settings and institution summary matched their anonymized pre-update snapshots. Release still showed the configured Drive connection and Blackboard returned to Connected after checking the saved session. Courses opened with its cache and additional visible rows. The preservation check used the Release interface and Android package metadata. |
| Release calendar and both themes | The monthly Calendar moved between months using the next and previous buttons and a swipe on the day grid. Today returned to the current month. Home displayed the next-class card. There was no Join class action for the observed next class. All five tabs rendered in light and dark system modes. The system theme returned to its original automatic setting. |
| Real PSB background recording lookup | After the owner completed Microsoft sign-in in Debug, a report-only run against one authorized module completed with 10 recordings after verifying the signed-in account. The diagnostic found 10 IDs absent from the saved known set. Publication was deliberately suppressed. The test removed only its appended diagnostic and kept the earlier log. |
| Debug in-place update and local processing | Reinstalled the matching-signature build 1 package over Debug using `adb install -r`. Imported a 13.7-second generated video and speech clip through Android's document picker. The phone-only job completed in the background and produced MP4 (112,731 bytes), M4A (106,186 bytes) and local Whisper TXT (467 bytes). The transcript viewer displayed a phrase from the generated speech. The Android completion notification opened Lectra's Downloads view. |
| Fixture cleanup | Restored and rechecked the original Debug output and destination choices. Deleted the synthetic job and its outputs through the job's own delete action and removed the exact temporary input. The synthetic job no longer appeared in history. |
| Startup and memory | Installed Release build 87 recorded a 186 ms cold activity launch and a separate 77 ms hot launch. After the owner signed in and Courses loaded, one Android memory snapshot reported 153 MiB total PSS and 337 MiB total RSS. These are single samples. |
| Recurring work and battery | WorkManager uses two event-driven lookups for linked classes with a network and battery constraint, and replans local reminders every 12 hours. No extended battery measurement was run. Prior physical lock-screen and forced-Doze results are in [PHASE_V1_REVIEW.md](PHASE_V1_REVIEW.md). |

## Remaining limitations and independent handover

1. Review the account check on fresh recording offers, Drive's destructive-action preconditions, private notification routing and the interaction between the WebView main-frame policy and Microsoft SSO. Examine the resolved advisories, the artifact contents and the evidence linked from PR #12.
2. During an authorized PSB class window, join from Home, Calendar and the Android notification as appropriate. Verify the account and actual live-room admission. Course-page or player access alone does not establish live participation.
3. Coordinate with the owner for any fresh real recording acquisition, official provider-enabled download or substantial Drive upload. Use two authorized accounts for live cross-account verification when available. Verify a new real recording after authentication and the Google-account/folder pairing across a resumable upload. The prior phases contain successful real acquisition and Drive results, and those results apply to their tested builds.
4. Review the existing interface independently, including reduced space and large text, notification discoverability, error copy and branding. Compare Whisper throughput against the historical optimized build before deciding whether further performance work belongs in a later phase. Defer additional features to [FEATURE_BACKLOG.md](FEATURE_BACKLOG.md).

## Independent review and completion (Claude Code, 16–17 December 2026)

Codex was interrupted during this audit. Claude Code recovered its uncommitted
work (the documentation de-identification above and this file) without
resetting or discarding anything, kept Codex's scripts in
`C:\Temp\Lectra-final-audit` (outside the repository), and completed the
handover items. Temporary probe logging used for diagnosis was removed
byte-for-byte before any change was made; a release-APK marker scan confirms
no probe or debug simulation code is shipped.

### Finding: Collaborate's recordings list has ten rows per page

Old queued PSB recordings failed after the 90-second discovery wait with
*Collaborate did not show its download option*. Diagnosis on the real PSB
module: the navigation and the main-frame POST to Collaborate were allowed
(no regression from the WebView policy); the recording's row was simply not
on the page. Collaborate shows ten recordings per page (*Page 1 of 2*), and
Lectra read and searched page 1 only, so Courses showed 10 of the module's 14
recordings and could not open or acquire the four oldest.

| Change | Where |
|---|---|
| The list script reads every page by pressing Collaborate's own *Move to Next Page* (at most 20 pages, 8 s settle), and reports `complete` only after the last one | `catalog/RecordingsList`, used by Courses and `OffscreenModuleRead` (background checks) |
| Opening or acquiring a recording looks for its row on every page (back to page 1, then forward), and stops with *no longer lists this recording* once every page was shown | `web/CollaborateLaunch.seekScript`, `acquisition/CollaboratePlayerSource` |
| The timeout message of the personal-revision route names the player, not a download option | `acquisition/RecordingAcquisition` |

No authorization check changed: the recording's own restriction check, the
institution rule, the module confirmation and the account verification run
exactly as before, on whichever page the row is.

Real-device evidence (Debug, PSB account, Wi-Fi off, so **mobile data was
used**): refresh read 14 recordings (four new rows without a false NEW badge);
Collaborate's player opened a page-2 recording (duration matching the
catalog); retrying the previously failed queued recording found its
authorized source in 15.5 s, and the download was cancelled after about 14 s
with the partial file deleted. A first manual check before the fix also
reached the authorized source and was cancelled at 17 %. The backward search
(a page-1 recording opened while Collaborate shows page 2) is unit-tested
only: the Debug Blackboard session had expired by the final check.

### UX review (Release build 97, light and dark)

All five tabs, the Notification centre, Settings and About (credits,
GitHub, LinkedIn), New lecture and the recording player rendered correctly in
both themes. First launch was checked on a temporary separate package
(`com.lectra.app.demo`, removed afterwards) so the owner's apps were not
reset: *Study responsibly.* with Get started disabled until the box is
ticked, then the institution choice, then Home. Fixed:

- *Use on Home* broke onto two lines on the recording row: the two actions now
  wrap as whole buttons.
- New lecture showed an output a file cannot give (video for captions) as
  ticked with a red error, although the job already skips it: now shown
  unticked, disabled, with a neutral note. The saved choice is unchanged.

Left as is (cosmetic): a long Drive address wraps at `@` in Settings; a file
name without spaces wraps mid-word in Home's recent transcripts.

### Whisper ARM64 performance

The Armv8-A baseline build (Debug `bbf216b`, `base.en` q5_1, 6 threads)
transcribed a 211-second synthetic speech file in a 21.0 s job, about 11×
real time, with a word error rate of 0.7 % on its body. Phase 5's dotprod
build measured 10.8× (178 s in 16.7 s). No regression. The benchmark updated
the Debug app's own speed estimate; the synthetic files were deleted.

### Security, history and artifacts

Reviewed without change: Drive deletion preconditions (`DriveUploader.matches`
requires not trashed, same size and MD5; `stillOnDrive` re-checks before
`deleteLocalCopies`), account verification before discovery
(`OffscreenModuleRead.verify`; no modules without an account in
`PersonalUseStore`), exact-host allowlists, immutable PendingIntents, the
private notification alias, the FileProvider limited to `cache/shared/`, two
exported components (launcher activity, action-filtered reminder receiver),
release stubs for every debug hook.

gitleaks 8.30.1 over all refs (49 commits) found 8 matches, all synthetic test
fixtures (a fake JWT with subject `test`, `0123456789abcdef` keys); the working
tree adds only an upstream whisper.cpp CI file in the ignored `app/.cxx`. No
keystore, media, PDF, real token, cookie or recording ID is in history.
**Personal data in history, for the owner to decide before any public
repository** (history was not rewritten): the commit author e-mail of most
commits, earlier documentation revisions naming the owner's personal account
handles, PSB module codes, and a product-vision example naming a personal
assistant. A `.mailmap` hides an address in some views but not in the Git
objects; only a history rewrite removes it. A second pass (17 December)
also removed real module, cohort and classroom details from the current
tree and proposed a cleanup strategy:
[PUBLICATION_CHECKLIST.md](PUBLICATION_CHECKLIST.md).

### Final local validation (`1.0.0`)

`./gradlew clean testDebugUnitTest lintDebug lintRelease assembleDebug
assembleRelease` passed: 372 JVM tests, 0 failures, 2 skipped
(private-timetable cases); lint 0 errors, 0 warnings. The minified release
APK: package `com.lectra.app`, `arm64-v8a` only, not debuggable, 16 KiB ZIP and
ELF alignment, Whisper MIT notice present, backups and cleartext disabled, no
debug fixture component, no simulation or probe marker in its DEX. The signed
CI candidate and its installation are recorded in PROJECT_STATUS.md.

### Not verified in this review

Joining a live class (no class window), a second real Blackboard account, a
provider-enabled Collaborate download, a real Drive upload of a new
recording, Drive for a Google account outside the OAuth test users
([GOOGLE_SETUP.md](GOOGLE_SETUP.md)), and whether Collaborate's default
*Recent Recordings* filter drops old recordings over a semester.
