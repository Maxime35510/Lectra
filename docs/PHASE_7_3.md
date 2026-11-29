# Phase 7.3: Courses cache, per-account Drive folders, session persistence

Approved by the owner on 28 November 2026 (Phase 7.2 accepted technically;
the real Blackboard download stays a priority and is **not** validated).
Branch `phase-7-recording-engine`, PR #6.

## Summary

| Item | Status | Evidence |
|---|---|---|
| Courses shows the saved catalog at once, no read on every tab switch | Implemented, tested | Phone, before/after measurement below |
| Non-blocking background read only when needed | Implemented, tested | `CatalogSync` rules, unit-tested |
| Open modules and scroll position kept | Implemented, tested (tab switches); open modules also saved per account across restarts | Phone |
| Manual refresh (pull or Refresh) | Tested | 5.7 s list + 5.9 s open module |
| Offline: saved catalog, no automatic read, "Offline" header | Implemented, tested | Wi-Fi and mobile data switched off over ADB, then restored |
| Cache kept on error | Tested | Failed read (expired session) left the catalog unchanged |
| One Drive folder per connected account in Settings | Implemented, tested | Two real accounts displayed; change and reset tested on fictitious simulated accounts |
| Session after restart / force-stop | Tested: **persists** | Probe `authenticated=true` after `force-stop` |
| Integrity after resume (size and SHA-256 vs synthetic source) | Tested: **identical** | 244,685,046 bytes, SHA-256 `af6f5394…de83298` |

## 1. Courses: cache and performance

### What was wrong (code)

- The hidden catalog WebView is created whenever Courses is composed, and its
  `doOnLayout` always called `loadingCourses()` and loaded *My Courses*: every
  return to the tab was a full Blackboard read, with Refresh disabled and the
  pull indicator spinning.
- Open modules were lost when the process restarted; the scroll position was
  lost on every tab switch.
- A module older than 15 minutes was re-read at every opening, and an empty
  module (never counted as scanned) at every opening.

### What changed

- `catalog/CatalogSync` (pure, unit-tested) decides automatic reads: module
  list when older than **6 h**, a module's recordings when older than
  **30 min**, never offline, and not again within **5 min** of an attempt
  (no retry loop). Manual refresh always reads.
- `BlackboardCatalogViewModel.onCoursesShown()` waits for the saved catalog,
  then applies the rule; the screen starts a read only when told to. The
  screen's `LaunchedEffect` uses its key's own value (it previously ran
  twice per showing).
- Reads run in the background: the list stays usable; the pull indicator is
  shown only for a refresh the student asked for; a thin bar shows a
  background read.
- Leaving the tab during a read (its WebView is destroyed) clears the busy
  state and the attempt, so nothing stays stuck and the next showing can read.
- Open modules are saved per account (`files/catalog/<account>.open`, course
  IDs only) and restored at start; the scroll position is kept in the
  ViewModel across tabs.
- Offline (`NetworkState`, no new permission): no automatic read, header
  *Offline · Updated …*, banner *You are offline* instead of the session
  message.
- The cache is still per Blackboard account (hashed key). Separation per
  **institution** comes with the institution profiles of Phase 10.

### Measurements (HONOR 600 Pro, real account, 28 November 2026)

Same scripted sequence on both builds (debug log `LectraPerf`: durations and
counts only, no URL or name): open Courses, switch to Downloads and back,
to Home and back, open a module, switch tabs again.

| | Before | After |
|---|---|---|
| Automatic Blackboard reads during 4 showings of Courses | **4** (one per showing) | **0** (saved list fresh) |
| Duration of each automatic read (module list) | 4.1 s, 6.2 s, 4.1 s, 4.4 s | — |
| Time with Refresh disabled and the indicator spinning per showing | 4.1–6.2 s | 0 s |
| Module opened again within 30 min | no read (15 min rule) | no read |
| Manual Refresh | — | list 5.7 s, then open module 5.9 s |
| Open module and recordings visible after a tab switch | yes | yes |

## 2. Google Drive: one folder per account

Phase 6 already stored a folder per account (`DriveAccountsStore`,
`DriveAccountsOps.setFolder(email, …)`) and every job keeps its own account
and folder. Settings showed only the active account's folder.

- Settings › Storage now lists **Drive folder · <account>** for every
  connected account, each with *Change* and, when customised, *Use My
  Drive/Lectra for <account>*. Changing one never makes it the default.
- The Accounts section says *default for new lectures* / *tap to make
  default*.
- Unit tests (`DriveFolderIsolationTest`): a change affects only that
  account (case-insensitive), not the default account, not other accounts;
  reset keeps the others; storage round trip; existing jobs keep their
  account and folder.
- Phone: the two real accounts each showed their own row. The change itself
  was exercised with the debug simulated Drive on two fictitious accounts
  (`student.one/two@example.test`): only the non-default account's folder
  changed in `accounts.properties` (file diff), the default stayed; reset
  restored it exactly. The owner's original `accounts.properties` was backed
  up before and restored after (same MD5), and the simulated switch removed.

## 3. Blackboard session persistence

Debug-only diagnostic `DebugSessionHooks` (trigger file
`files/debug_cookie_report`): logs cookie **metadata** only (host, name,
session or persistent, age, expiry), plus the expiry time Blackboard writes
inside its session cookie, parsed in the app process. No cookie value is
read into logs.

Findings:

- Blackboard's session cookie (`BbRouter`) is a session cookie with an
  internal expiry of **180 minutes, renewed on activity** (179.7 min, then
  179.3 min after a new request re-issued it).
- WebView keeps session cookies on disk: cookies 31 h old were still present
  after process restarts.
- `force-stop` then restart: the launch probe settled on an authenticated
  Ultra page, Home *Connected*. **No regression.**
- Microsoft keeps a persistent sign-in cookie (`ESTSAUTHPERSISTENT`, about
  90 days). When Blackboard's session has expired, Blackboard shows its own
  sign-in page and does not start Microsoft sign-in by itself, so Lectra
  reports *Not connected*; *Connect* then completes without MFA.

Conclusion: the disconnection of 27 November was Blackboard's normal
inactivity expiry, not a Lectra regression. Possible later improvement (not
done, needs approval): a one-tap *Reconnect* that opens Blackboard's
institutional sign-in directly.

## 4. Integrity after resume

The debug simulated provider now compares the downloaded file with its
synthetic source (size and SHA-256, logged under `LectraSim`). Scenario on
the phone: 245 MB source, cut at 60 MB, expired offer, `kill -9` at 170 MB,
*Resume* from Downloads → **IDENTICAL** (244,685,046 bytes, SHA-256
`af6f53944aad8febc50765479101f980847146cf6e99a5dd84050bb10de83298`, same as
the PC original); staging deleted after processing.

## 5. Real recordings

Courses now lists **four** real recordings in the module (a new 2 h 20
recording appeared); all four still have `canDownload = false` and no
captions. The real Blackboard download remains blocked (see PHASE_7.md §7.2).

## 6. Validation

| Check | Result |
|---|---|
| Unit tests | 185 tests, 23 suites, 0 failures (new: `CatalogSyncTest`, `DriveFolderIsolationTest`) |
| Lint (all variants), `assembleDebug`, `assembleRelease` | Pass locally; CI on the pushed commit |
| Phone | Measurements, Drive rows and isolation, session after force-stop, integrity after resume (above) |

Owner settings restored after the tests: default outputs (Audio), default
destination (Google Drive), Google accounts file (same MD5), simulated
provider and simulated Drive switches removed.

Offline on the phone: with Wi-Fi and mobile data off (restored right after),
Courses showed the saved catalog with *Offline · Updated 2 min ago*, made no
automatic read, and a manual Refresh failed after 12 s without touching the
saved catalog.

Not executed: a real Drive Picker change on a real account (avoids modifying the owner's
real configuration; the same code path was exercised with fictitious
accounts).
