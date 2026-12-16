# Lectra feature backlog

Approved by the owner on 27 November 2026; **PSB-first direction** since
30 November 2026 (PRODUCT_VISION.md): items serve PSB Academy first, and
universal-compatibility work is deferred unless a real PSB need appears. The
existing multi-institution support (§C) is kept in full and unchanged.
Every item below is part of the
product vision ([PRODUCT_VISION.md](PRODUCT_VISION.md)) but is **not** developed
until its phase is approved ([ROADMAP.md](ROADMAP.md)). Items are never built
simultaneously. Statuses use the vocabulary of PRODUCT_VISION.md:
Implemented, Tested, Partially implemented, Planned, Blocked, Requires
investigation.

## A. Immediate priority: recording acquisition (Phase 7.2)

See [PHASE_7.md](PHASE_7.md) for the investigation and the engine. Summary in
[PROJECT_STATUS.md](PROJECT_STATUS.md).

## B. UX improvements after acquisition (Phase 7.3)

Approved and done on 28 November 2026. The analysis below is kept as the
record of what was wrong.

### B1. Courses: cache and performance — Implemented and tested in Phase 7.3 ([PHASE_7_3.md](PHASE_7_3.md)); per-institution separation waits for Phase 10

What exists (checked 27 November 2026): `CatalogStore` keeps one catalog file
per Blackboard account (hashed key) and `BlackboardCatalogViewModel` shows
the last account's cached catalog at once. Defects observed in the code:

- The hidden catalog WebView is recreated whenever Courses is composed again,
  and its factory always loads *My Courses*: switching tabs triggers a full
  refresh (`BlackboardCatalogScreen`, `factory` → `loadingCourses()` +
  `loadUrl(BLACKBOARD_COURSES)`).
- Open modules (`expanded`) and the scroll position live in a ViewModel and
  `LazyColumn` state that are lost when the tab changes.
- A module is re-read when it is older than 15 minutes, even if nothing
  changed.

Target (fix the existing cache rather than recreate it):

- Show the last known catalog immediately; do not reload on every tab change.
- Background sync only when needed (older than a threshold, or manual).
- Keep open modules and the scroll position.
- Manual refresh (already: pull to refresh and the Refresh button).
- Show the last successful sync (already: "Updated …"); keep it accurate.
- Keep the cache on a network error (already); usable offline.
- Separate caches per institution **and** account (today: per account only).

### B2. Google Drive: one folder per account — Implemented and tested in Phase 7.3 ([PHASE_7_3.md](PHASE_7_3.md))

What exists: `DriveAccountsStore` already stores a folder ID and name **per
Google account** (Phase 6), each job keeps the account and folder it was
created with, and New lecture can change the account and its folder.
Missing: Settings shows only the *active* account's folder.

Target:

- In Settings, each connected account shows its own destination folder
  (e.g. account 1 → My Drive/Lectra 1, account 2 → My Drive/Lectra 2), each
  editable independently, without making that account active first.
- Keep: a default account, the account choice before each job, the original
  destination of existing jobs, account and folder verification, `drive.file`
  only.

## A2. Recording acquisition — done in Phases 7.5 to 7.7

Real PSB recordings are acquired under PSB's personal-revision authorization
(PHASE_7.md §7.6), with a Responsible Use Agreement at first launch (§7.7).
Institution rules for other institutions come with Phase 10, one by one,
with evidence and the owner's approval.

## C. Multi-institution architecture (Phase 10) — Implemented (brought forward on 29 November 2026; PSB tested, other institutions fictitious only; see [MULTI_INSTITUTION.md](MULTI_INSTITUTION.md))

Kept in full and unchanged under the PSB-first direction (owner, 30 November
2026): interface, first-launch choice, Settings › Institution, isolation.
Nothing of it is removed, hidden or modified; it is part of the portfolio.
New features are developed and tested against PSB Academy, the reference
institution.

Lectra must not be tied to PSB Academy permanently.

**First launch**: "PSB Academy — Tested institution" or "Other institution".
For *Other institution*, the user gives the institution's name and its main
Blackboard URL or the stable URL of its sign-in page. Help text: *Enter your
institution's Blackboard homepage or login page URL.* Only PSB Academy is used
as an example address. A URL holding temporary authentication tokens is never
accepted as a permanent configuration. The user signs in on the real
institutional page.

**Settings**: Add institution, Change institution, Edit institution,
Disconnect Blackboard, Reconnect, Remove institution. A student who moves
from PSB to another university keeps using Lectra, with their downloaded
files, history and Google Drive accounts preserved.

**Internal architecture**:

- Institution Manager; configurable institution profiles.
- Isolated sessions and cookies per institution (separate WebView data
  directories / profiles); isolated accounts and caches.
- Detection of Blackboard Ultra vs Original.
- Specialised video provider adapters: Collaborate (implemented for PSB),
  Panopto, Kaltura, Microsoft Stream — designed for, **not** claimed
  compatible.
- Strict validation of domains and SSO redirects; no widening of allowed
  hosts without a profile.
- PSB is the real reference environment; NTU is a possible second test
  institution (owner's brother, with consent); fictitious institutions test
  configuration, isolation and switching.
- No permanent external server.

## D. Future features (each in its own phase)

### D1. Intelligent Lecture Player — Planned

Built-in video and audio player; transcript synchronised with the video;
clickable timestamps; Whisper-generated subtitles; search in the transcript;
custom playback speed; resume at the last position; bookmarks and notes on
timestamps; export of selected passages; audio playback with the screen
locked; Picture-in-Picture; offline playback.

### D2. Global Search — Planned

Local search across all transcripts; filters by institution, module and date;
matching passages shown; direct access to the video timestamp; works offline.

### D3. Blackboard Course Resources — Planned

Download of authorized PDF, PPTX, DOCX, XLSX, ZIP and code files; detection
of new and modified documents; automatic organisation by module; batch
download; **Study Package** (transcript, slides and related resources to give
to an AI assistant). Also an authorized acquisition route for recordings an
instructor uploads as course files.

### D4. Intelligent Student Calendar (PSB) — Partially implemented (PSB PDF timetable import, [CALENDAR.md](CALENDAR.md))

Done (PR #11): PSB PDF timetable import on the phone, month and day views,
corrections, re-imports and updates, offline. **Next for PSB**, in this
order and each after the owner's approval: Blackboard calendar
synchronization; course and timetable association; Join class (official
link only); Save recording when available; timetable update handling.
**Deferred** unless a real PSB need appears: Excel, Word, image/OCR
timetables and other universities' formats.

Original scope, kept for reference (the calendar must not depend only on
Blackboard's built-in calendar):

- read Blackboard calendars;
- extract text and tables from PDFs; read Excel tables and Word documents;
- use local OCR when a document is scanned;
- identify dates, times, modules and rooms; online vs on-site classes;
- handle recurring classes and time zones;
- detect timetable changes; avoid duplicate events; identify deadlines;
- show a preview before import; ask for confirmation when data is ambiguous;
- **never invent times**; allow manual corrections;
- work offline after sync; optionally export or sync to Google Calendar.

Deterministic algorithms, structured extraction and local OCR come before any
additional AI model. No Google Calendar permission is requested before that
phase.

### D5. Live Classes — Partially implemented (Lectra v1: Join class, [PHASE_V1.md](PHASE_V1.md))

Detection of scheduled sessions and of an available *Join session*; direct
access; notifications before the start and when a session becomes
accessible; upcoming classes on Home. *Join available* does not mean the
class or the recording has started.

Done in v1: next class on Home, Calendar and Courses; module ↔ Blackboard
course link; class link typed by the student; Join class in Lectra or the
browser; reminders before classes; statuses only when verifiable. See
PHASE_V1.md §5 for the detection of Collaborate sessions.

### D6. Blackboard Notification Center — Partially implemented (Lectra v1, [PHASE_V1.md](PHASE_V1.md))

Independently configurable notifications: New recording, New announcement,
New course material, New assignment, Assignment deadline, New grade,
Schedule change, Class starting, Attendance reminder, Processing completed.
Respect Android background limits; never promise instant detection when it
cannot be guaranteed.

Done in v1: Notification Center (bell on Home), Class starting (reminders),
New recording, Processing completed and failed, Schedule change (timetable
imports), per-category settings and reminder delays. New course material,
new assignment, deadlines, grades and attendance reminders stay planned;
see PHASE_V1.md §5 for announcements and online classes.

### D7. Qwickly Attendance — Postponed (30 November 2026: nothing is developed for now)

Customisable reminders; different times per module; opening Qwickly
directly; detection of an open attendance session if an authorized interface
exists; study of a same-phone check-in integration. Qwickly's controls are
preserved entirely: no simulated camera, no automatic fraudulent validation,
no reuse of expired QR codes, no bypass of attendance controls.

### D8. Automatic Recording Processing — Partially implemented (rules only)

Per-module option *Automatically process new recordings*: opt-in;
configurable outputs and destination; Wi-Fi only; charging only; duplicate
detection; respect of authorizations; notifications. `AutoTranscribePolicy`
(rules, unit-tested) exists; it is not connected to the UI or a scheduler.

### D9. Offline Mode — Partially implemented

When data was downloaded and kept locally: catalog, video and audio playback,
transcripts, documents, global search and calendar work offline; new
information syncs when the connection returns. Files only on Google Drive
need a local copy to work offline. Today: the cached catalog and local
transcripts are readable offline, and the calendar since Calendar milestone 1.
No complex personal library; the only fifth menu is Calendar (owner's
approval, 29 November 2026).

### D10. Google Drive Production — Planned (Phase 11)

Simple connection for every student; production OAuth; no manual test-user
list; automatic Lectra folder; multiple accounts; independent folders;
branding and privacy policy; compatible with GitHub distribution.

### D11. Other future improvements — Planned

Favourite modules; storage manager; backup and restore of non-sensitive
settings; tablet layout; Android widget for the next class; long-term
multilingual transcription; optional biometric lock; local personal
statistics; bug reporting; updates from GitHub.

### D12. Public Release — Planned (Phase 12)

Security audit; privacy audit; Git history audit; check of the Lectra name;
tests on different devices; student alpha and beta; terms of use (the
Responsible Use Agreement of Phase 7.7 is a first version); privacy
policy; signed APK on GitHub; user guide; About page; portfolio. Minimal
creator credits were added early at the owner's request (Phase 7.8).
