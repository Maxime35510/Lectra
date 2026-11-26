# Phase 5.5 — Interface redesign and downloads manager

## Summary

Phase 5.5 (owner's decision, 2026-11-26, before Google Drive) turns Lectra
into a simple, modern Material 3 app for several users and phones:

- **Bottom navigation** with four sections: Home, Courses, Downloads,
  Settings. History is part of Downloads. Theme System / Light / Dark.
- **Home** follows the real Blackboard session.
- **Downloads** is a real downloads manager: persistent queue (one CPU job at
  a time) and history, progress, remaining time, reorder, cancel, resume,
  retry, open, share, explicit deletion of output files.
- **Remaining time (ETA)** in the app and the notification, from the speed
  measured on the phone.
- **Courses**: expandable modules, recording counts, search, refresh, last
  update, NEW recordings, statuses, multi-selection.
- **Settings**: accounts, phone folder (system folder picker), storage and
  temporary files, processing preferences, notifications, theme.

There is no new library. Whisper settings, models, languages, threads and
the old modes are not reintroduced.

## Navigation and Home

`MainActivity` holds a Material 3 `NavigationBar` and switches four screens
with a cross-fade. It uses no navigation library: four tabs and one
full-screen browser do not justify one. The Blackboard sign-in browser and
the Collaborate player hide the bar.

Home adapts to the session state:

| Session | Home shows |
|---|---|
| Not connected, expired, error | One card: Connect Blackboard. No Blackboard control that needs a session |
| Checking | "Checking your session…", no controls yet |
| Connected, or session saved | Browse my courses, Paste URL |
| Always | Import local media file, Outputs (Video MP4, Audio M4A, Transcript TXT), Destination |

The **selected source card** appears only when a local file or a recording
is actually selected. A Blackboard recording shows "Download unavailable"
and cannot be started. Phone is the only destination that can be chosen.
Google Drive and Both are shown disabled until Phase 6.

**Session check at launch** (`web/SessionProbe`). When Blackboard cookies
exist (only their presence is checked; values are never read), an
off-screen WebView with the browser's rules (host allowlist, HTTPS, no
JavaScript bridge) loads My Courses. Lectra concludes on the page where
navigation settles (6 s without a new page). This was measured on the phone:
Ultra first loads its page shell, which looks authenticated, and redirects
to the sign-in page only afterwards. Sign-in pages may also be a step of a
silent single sign-on.

## Downloads manager

- `work/JobRecord`: the job's fixed specification (source, outputs,
  destination, **folder chosen at creation**, model download consent,
  Blackboard account and recording if any). It also holds status
  (QUEUED, RUNNING, INTERRUPTED, COMPLETED, CANCELLED, FAILED), queue order,
  times, message and published files.
- `work/JobRepository`: one small `.job` file (java.util.Properties) per job
  in `files/jobs/`, written atomically, excluded from backups. A database was
  not needed for tens of records read and written whole. When the process
  starts, a job still marked RUNNING becomes INTERRUPTED if its checkpoint
  exists, otherwise FAILED. Interrupted jobs from Phase 5 (checkpoint only)
  are added to the history.
- `ProcessingService` works through the queue: one job at a time, the next
  one starts automatically, and an existing checkpoint is resumed. Cancelling
  the running job lets the queue continue. An Android interruption (time
  limit, service destroyed) stops the queue: the running job becomes
  INTERRUPTED and the others stay queued.
- Actions: Cancel (running), Remove from queue, Move up/down, Resume, Save
  text so far, Retry (checks that the original is still readable), Open
  (system viewer), Share TXT, Delete files (with confirmation; only Lectra's
  outputs, never the imported original), Remove from history (files kept).
- Filters All / Active / Completed, and search by title.
- The live state is published to the screens at most once per second and to
  the notification at most every 2 seconds, immediately when a stage changes.
  Before this, the screen was redrawn several times per second during audio
  preparation (measured: the phone's UI dump could not even capture an idle
  screen).
- Open Drive folder, Copy Drive link and Upload status arrive with Phase 6.

## Remaining time (ETA)

- **Current stage** (`RateEstimator`): uses the speed observed during this
  stage on this phone, smoothed by an exponential moving average (time
  constant 30 s). No estimate is shown before 8 s and 0.5 % of progress:
  "Calculating remaining time". It restarts at every stage.
- **Whole job** (`EtaPlanner`): the current stage plus each later stage at
  the speed this phone measured in earlier jobs (`SpeedProfile`, stored in
  DataStore, averaged half and half). Speeds are kept separately for video
  copy, audio copy, audio preparation and transcription. If one later stage
  has never been measured, the total shows "Calculating remaining time".
  There is no built-in figure for any phone.
- Shown in the app and the notification: stage, real %, remaining time of
  the stage, audio processed and total duration, elapsed time, total
  remaining time, title and queue length. After a resume, elapsed time
  restarts.

## Courses

- `catalog/CatalogState`: per-account snapshot (courses, recordings per
  module, scan times, known recording IDs with first-seen time, NEW IDs),
  stored in `files/catalog/<account key>.catalog`, app-private. The
  **account key** is the first 16 hex characters of SHA-256 of Blackboard's
  internal user ID (for example `_12345_1`). Lectra reads that single field
  from the page's own initial context and never stores it. The first
  version read the name from Blackboard's side menu, but that menu is not
  rendered at phone width: every account got the key `unknown` (measured).
- **NEW** is separate from **Not processed**. The first scan of a module only
  learns its recordings. A later scan marks unseen IDs as NEW until they are
  opened or used. An empty read (a page that did not render) never erases a
  known list and does not count as a scan. Otherwise the next real read
  would mark every recording as NEW.
- **Statuses** come from Lectra's jobs (Queued, Processing, Completed,
  Failed), then from what the provider offers: **Download unavailable**
  unless a download is explicitly offered.
- **Multi-selection** works. **Add to queue stays disabled**: acquisition
  from Collaborate is blocked (downloads are not offered, PHASE_4.md). Lectra
  never presents it as possible.
- Modules expand and are read one at a time through Blackboard's own pages
  (same WebView as Phase 3, no unofficial API). Opening a module that was
  read more than 15 minutes ago reads it again. Refresh re-reads the course
  list and the open modules. "Check all modules" reads every module.
- The cached catalog of the last account is shown at once, before the
  refresh.

## Settings

| Section | Content |
|---|---|
| Accounts | Blackboard: state, Connect / Disconnect. Google Drive: placeholder for Phase 6 (drive.file only) |
| Storage | Phone folder: Downloads/Lectra by default, **Change folder** (Android folder picker, persisted read/write grant), back to Downloads/Lectra. Revoked or deleted folder detected. Free space, temporary files, Delete temporary files (keeps queued and interrupted jobs) |
| Google Drive folder | My Drive/Lectra by default, per account with Google's picker in Phase 6 |
| Processing | Default destination (Phone; Drive and Both disabled). Wi-Fi only for transfers (applies to the speech model now). Process while charging only. Delete after verified upload (disabled until Phase 6, off by default) |
| Notifications | Sound when a job finishes (off by default; a separate channel is used only when on). Link to Android's notification settings |
| Appearance | System / Light / Dark |

A new folder applies only to new jobs. A job that cannot write to its folder
any more fails with a clear message, and Retry then uses the current folder.

## Permissions

| Permission | Why |
|---|---|
| `ACCESS_NETWORK_STATE` (new, normal permission) | "Wi-Fi only for transfers" checks whether the network is metered |

No storage permission: the chosen folder uses the Storage Access Framework
(a grant for that folder only).

## Results on the owner's phone (HONOR 600 Pro, Android 17)

Silent tests with synthetic speech files. The media volume was not touched.

| Check | Result | How |
|---|---|---|
| Navigation between the four sections | Pass | uiautomator, each tab |
| Home disconnected (session expired) | Pass | "Checking your session…" then Connect Blackboard only |
| Session probe | Pass after fix | First build concluded too early on Ultra's page shell. Fixed: wait for navigation to settle |
| Import without Blackboard connection | Pass | Local file imported and transcribed while signed out |
| ETA in app and notification | Pass | "Calculating remaining time", then "Less than 1 min left"; total ETA on the 2 h 12 file during audio preparation: "about 18 min", then "about 16 min" (learned speeds) |
| Queue | Pass | 3 jobs; reorder (tech moved before JFK); cancel of the running job: queue continued tech, then JFK |
| Recovery after the process is killed | Pass | Install killed a running job: Home "1 job was interrupted", Downloads Interrupted with Resume; Resume continued |
| History after restart | Pass | force-stop, relaunch: 4 jobs, partial transcript of the cancelled job listed |
| Delete output files | Pass | Confirmation dialog; output removed, original `lectra_speech_jfk.m4a` kept |
| Change of local folder | Pass | Folder picker, Download/LectraTest; next transcript written there, not in Downloads/Lectra; Open worked; reset to default |
| Process while charging only | Pass | Unplug simulated with ADB: "Waiting for a charger", "Start now anyway" ran the job; battery state reset |
| Search | Pass | "noisy" filters to one job |
| Light and dark themes | Pass | Screenshots of Home (dark) and Downloads (light); status-bar overlap found and fixed |
| No Whisper or background regression | Pass | Technical sample WER 3.6 % (same as Phase 5); jobs ran in the foreground service, notifications silent |
| Existing files kept | Pass | Phase 5 outputs and test inputs untouched |
| Courses connected | Pass | After the owner signed in: course list read, last update shown; module 1 "0 recordings · No recordings in this module" (Collaborate's own empty message confirmed); module 2 "2 recordings", both "Download unavailable" |
| Account separation | Pass after fix | First build: key `unknown` (side menu not rendered). Fixed: hashed user ID, key `bb70…` |
| NEW detection | Pass | One known ID removed from the local cache (simulated new recording), Refresh: recording marked NEW, module "1 NEW", header "1 new"; "Use on Home" cleared it |
| Multi-selection | Pass | Selection bar; "Add to queue" disabled with the explanation that Blackboard does not offer the download |
| Open in player | Not executed | Avoids any audio playback (owner's rule); unchanged since Phase 3 except the trigger |

## UX refinements (approved by the owner after the UX review)

| Area | Change |
|---|---|
| Design | One accent colour (lavender/violet): secondary and tertiary roles moved into the same family, teal and amber removed. Grouped lists (`RowGroup`, `ListRow`, `SectionHeader`) on every screen. No mention of development phases in the UI ("Coming soon" instead) |
| Navigation bar | Material 3 `ShortNavigationBar`: **64 dp** above the system gesture area (was 80 dp). Measured: 64 dp + 22 dp gesture area, was 80 + 22 |
| Home | Dashboard: Lectra and its tagline, Blackboard status (Connect when needed), **Add lecture** (bottom sheet: Browse Blackboard and Paste URL when signed in, Import local file always), active job with progress and ETA, new recordings, the three latest transcripts |
| New lecture | After a source is chosen: source, the three outputs, one "Saved to" line with Change, **Start processing fixed at the bottom**. A Blackboard recording shows "Download unavailable" and a disabled button |
| Downloads | Sections In progress, Queue and History; one compact row per job (title, status, progress, ETA); secondary actions in a ⋮ menu (move, cancel, resume, retry, view, share, open, delete). One **Delete…** dialog: "Remove from history" (files kept) or "Delete files" (cannot be undone); the imported original is never deleted. Redundant file names removed |
| Courses | New recordings on top, pull-to-refresh, relative dates ("Updated 5 min ago", recording dates parsed from Collaborate's month-first format), short module names ("XY T100 ABC123IT Example Studies FT" → "Example Studies") with the full name shown when the module is open |
| Settings | Grouped lists: Accounts, Storage, Processing, Notifications, Appearance, About. Less text. Google Drive account and folder rows ready for Phase 6 |
| Transcript viewer | In-app reader: timestamps, search with highlight and "n of m" navigation, Copy, Share TXT. No summary, chatbot or translation |

**Accounts and privacy.** The account key is a pseudonymous identifier (a
hash of the Blackboard user ID), not anonymous data, and stays in
app-private storage. When the identity cannot be read, the account is
"unknown": its catalog starts empty, is kept in memory only, never saved, and
never mixed with a known account's cache (`AccountKey.baseSnapshot`, tested).
Recording statuses only use jobs of the same account. Caches written under
"unknown" by an earlier build are deleted when Courses opens. Diagnostic
screenshots kept from earlier phases on the developer PC were deleted. Module
codes and one recording title quoted in PHASE_3.md and PHASE_4.md were
replaced by neutral labels (they remain in the git history of already merged
commits).

### Results of the refinements on the phone

| Check | Result |
|---|---|
| Navigation bar | Pass: 64 dp measured (plus 22 dp gesture area) |
| Home dashboard, Add lecture sheet | Pass: three sources when signed in |
| New lecture screen | Pass: Start processing visible at the bottom without scrolling; Blackboard recording: disabled "Download not offered" |
| Downloads sections and ETA | Pass: "In progress (1)" with stage, %, ETA, audio and elapsed time; then History |
| Delete dialog | Pass: both choices and the "original never deleted" line shown; cancelled |
| Transcript viewer | Pass after fix: search "hash" → "1 of 3", next → "2 of 3", Copy → "Transcript copied". The search field did not take focus at first (typed text was lost); it now does |
| Relative dates | Pass after fix: a job finished seconds earlier showed a date instead of "Just now" |
| Courses | Pass: "Updated just now", pull-to-refresh moved the stored refresh time, short names, NEW section (empty during this test) |
| Accessibility | Pass: on the four tabs, 0 clickable element without a label and 0 touch target under 48 dp (rows clipped by the list edge excluded); system font scale 1.3 checked on Home, Downloads and Settings, then restored to 1.0 |
| Themes | Pass: light and dark captures of the four screens |

Unit tests: 108 passing (queue, codec, ETA, catalog, NEW, statuses,
account isolation, module names, relative dates, transcript reading and
search, notification texts). Lint: no warnings.

## Limitations

- Adding Blackboard recordings to the queue remains blocked while
  Collaborate does not offer downloads.
- The queue starts from the app (Android does not allow starting a
  foreground service from the background). With "charging only", plugging in
  while Lectra is open starts it.
- Google Drive (Phase 6) is not started.
