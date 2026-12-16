# Lectra v1: Join class and notifications

Requested by the owner on 30 November 2026 as the final feature development
of Lectra v1 (PSB-first). Branch `v1-join-class-notifications`. Two
features, in this order: **Join class** (Calendar, Courses, Home) and
**Notifications** (Android notifications and a Notification Center).
Out of scope (after v1): Qwickly, the intelligent player, global search, new
video providers, Google Calendar, OCR, automatic recording acquisition.

The multi-institution support is unchanged: every link, reminder, check and
Notification Center entry belongs to an institution, uses that institution's
WebView profile and allowlist, and goes with it when it is removed.

## 1. Join class

### What the student sees

- **Home**: a *Next class* card under the connection status: title, day and
  time (in the class's own time zone, named when it is not the phone's),
  place or *Online*, what is verifiable about it, and **Join class** for an
  online class when there is something real to join.
- **Calendar**: the same card above the month; in each class's details a
  **Join class** section replaces the former *Coming soon* rows:
  - **Blackboard module**: the Blackboard course of the class's module.
    Lectra suggests it from the student's own catalog when exactly one course
    carries the timetable's module code (`901XY` in
    `CU T999 PSB901XY Distributed Systems FT`, fictitious example), or, failing that,
    exactly the module's name. *Suggested: matched by module code* stays
    visible until the student taps **Confirm**; **Change** lists the
    student's own courses; **Unlink** removes it. The link is stored per
    module code, so every class of the module and every newer timetable
    keep it.
  - **Class link**: a permanent HTTPS link typed or pasted by the student
    (*Added by you*), validated before storage and use (section 4). Stored
    per module. Join through Blackboard for private invitations and passcodes.
  - **Join class** / **Open in browser** (section 3).
  - No *Coming soon* row is left (owner, 1 December 2026: no unnecessary
    *Coming soon* in the final version); *Save recording when available* and
    the other import formats stay deferred and are simply not shown.
- **Courses**: each module card shows *Next class: Tomorrow, 9:00 AM ·
  Online* when the calendar has one for it (linked, or suggested by its
  code); tapping it opens the class in Calendar.

### Statuses: only what is verifiable

| Shown | Source | When |
|---|---|---|
| *Scheduled* + *Starts in 25 min* / *Scheduled now* | The imported timetable | Before and during the class's printed times |
| *Join open* / *Ended* on Collaborate | — | **Deferred**: not observable reliably on PSB's pages yet (§5); never shown, never simulated |
| Nothing | — | After the class: Lectra never says that a class took place, started, or was recorded |

### How a class is joined

| Target | Opens | Why |
|---|---|---|
| Class link on the institution's own pages (its Learn host, its Collaborate regions) | Lectra's Blackboard browser, in the institution's WebView profile, with the student's session | Same allowlist as the rest of Lectra |
| Class link on another site (Teams, Zoom...) | The student's browser, after a confirmation naming the site | Lectra never opens other sites inside its WebView |
| No link, Blackboard module linked or suggested | The module's page on Blackboard Learn Ultra (`/ultra/courses/<id>/outline`), in Lectra, where Collaborate's own *Join session* is | Lectra never builds or guesses a Collaborate session address |
| Nothing | No Join button; a hint says to link the module or add the link | Never invent a link |

Inside Lectra the WebView keeps refusing microphone and camera
(`onPermissionRequest` → deny, unchanged): the student can watch, listen and
chat; the hint says to use the browser for the microphone or camera. Learn
Original is not tested, so no course page is built for it.

### 1.4 Collaborate session detection

See §5 (investigation on the owner's real PSB pages).

## 2. Notifications

### Categories

| Category | Channel | How Lectra learns about it |
|---|---|---|
| Upcoming class | *Class reminders* | An alarm at each chosen delay before each class of the next 48 hours (exact with Android's *Alarms & reminders* access), planned by WorkManager and at every change |
| Online class available | *Online classes* | See §5 |
| New recording available | *New recordings* | When Courses reads a module (Notification Center only), and an off-screen read of each **linked** module 90 minutes and 6 hours after each of its classes |
| Processing completed / failed | Existing *Results* channels | The existing processing notifications (`ProcessingNotifications`), now also recorded in the Notification Center and switchable |
| New Blackboard announcement | *Announcements* | See §5 |
| Timetable changes | *Timetable changes* | When a newer timetable the student imports adds, changes or removes classes (Notification Center only: the student is in Lectra) |

Settings › Notifications: one switch per category with the line above, the
reminder delays (5, 10, 15, 30 min, 1 h; up to three; default 15 min), and
*Sound and vibration for class reminders* (off by default: every Lectra notification is
silent unless the student turns them on; reminders then use a separate
*Class reminders with sound* channel, high importance, with vibration).
Android's own per-channel settings stay available. Categories Lectra cannot
detect reliably (online class available, new announcement) are not offered.

**Isolation.** Every entry carries its institution and, when it concerns
one student, the hashed Blackboard account key (as the catalog and the
calendar do). The bell and the Notification Center show the active
institution's entries of its current account, plus entries of no
institution (processing); *Mark all read* and *Clear all* touch only those.
A recording seen by two accounts gives two keys.

### Notification Center

A discreet bell in Home's top bar, with the unread count (99+), opens the
Notification Center (a full-screen page, not a sixth tab: the five tabs are
unchanged). Entries newest first, the active institution's and those of no
institution (processing); unread dot; *Mark all read*; *Clear all* (asks
first); *Notification settings*; *Allow notifications* when Android's
permission is off. Tapping an entry opens its class (Calendar), Courses,
Downloads, or Blackboard's sign-in. Stored in
`files/notifications/center.json` (app-private, excluded from backups):
200 entries and 60 days at most; titles and texts only, never a URL, token
or cookie; targets are IDs validated on reading.

### No duplicates

Every notification has a stable key (a SHA-256 of what is notified: the
class, its institution, calendar owner, start instant and delay; the recording's institution, account and ID;
the job, its run and its outcome; the timetable revision). The Notification
Center keeps the keys it delivered for 60 days, even after *Clear all*, and
refuses a key it already delivered: two paths that see the same recording
(Courses and a background check), a reminder planned again, a job resumed,
or concurrent writers (64 concurrent posts tested) never notify twice.
Android processing results use the same claim, including Android-only states.
A reminder already delivered is not planned again.

### Scheduling and battery

- **Reminders**: one `AlarmManager` alarm per reminder of the next 48 hours
  (IDs and times only, to a non-exported receiver), planned at start, at
  every calendar change (import, correction, link), when the account or relevant settings change,
  after a reboot, an update or a clock or time-zone change, and by a
  WorkManager planning job every 12 hours; reminders that no longer apply
  (class moved or removed, delay changed, category off) are cancelled. When
  it fires, Lectra checks the owner, current delay and settings, and that the
  class still exists at the same time and has not started; a late reminder is dropped. A reminder whose time passed
  while its class has not started is shown at once, only the latest one per
  class; a delivered reminder is never planned again.
- **Exact alarms, only with the student's access.** The first version used
  WorkManager one-time jobs and no exact alarm, as planned. Measured on the
  owner's phone (§6): in deep Doze the WorkManager job never ran before the
  class (the reminder was lost), and an inexact `setAndAllowWhileIdle`
  alarm gets a one-hour window from Android. A class reminder that can
  arrive an hour late is useless, so Lectra declares
  `SCHEDULE_EXACT_ALARM`: Android's *Alarms & reminders* special access,
  off until the student turns it on (Settings › Notifications explains it
  and opens Android's page), revocable at any time. With it, reminders use
  `setExactAndAllowWhileIdle`; without it, the inexact alarm, and Settings
  says reminders may arrive late. Android can delay closely spaced reminders
  in deep Doze, even with exact access. `USE_EXACT_ALARM` is not used.
- **New-recording checks**: only for modules the student linked, two
  off-screen reads per class, on a network and not on low battery; nothing
  periodic; nothing when the institution has no stored session. A scheduled
  check can wait up to 24 hours after its due time for constraints to clear.
  It keeps its original institution, account and course. Learn identity is
  verified before and after reading the recording list. A failed read is not
  retried in a loop.
- **Expired Blackboard session** (Blackboard ends it after about 3 hours
  without activity): the check stops at the sign-in page and records *Blackboard
  session expired* once a day per account in the Notification Center (tap → sign-in);
  no Android alert, no retry.
- Lectra never promises instant Blackboard notifications: each category
  says how and when it is checked.

### Permissions

| Permission | Why | How it is obtained |
|---|---|---|
| `POST_NOTIFICATIONS` (existing) | Show notifications | Asked only when the student taps *Allow notifications* (Settings, Notification Center) or starts processing, never at launch |
| `SCHEDULE_EXACT_ALARM` (new) | Class reminders on time while the phone is locked and dozing (measured need above) | Special access *Alarms & reminders*, turned on by the student in Android's page opened from Settings › Notifications; Lectra works without it |
| `RECEIVE_BOOT_COMPLETED` (new, also merged from WorkManager) | Plan the reminders again after a reboot (alarms are cleared by it) | Normal permission |

WorkManager's other manifest entries (`WAKE_LOCK`, `ACCESS_NETWORK_STATE`,
`FOREGROUND_SERVICE`) were already declared. Its exported components are
guarded by system permissions (`SystemJobService`: `BIND_JOB_SERVICE`;
`DiagnosticsReceiver`: `DUMP`). Lectra's `ReminderRescheduleReceiver` is
exported for the system broadcasts `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`,
`TIME_SET`, `TIMEZONE_CHANGED` and
`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`, which only Android can
send, and only plans the reminders again; `ClassReminderReceiver` is not
exported. On the owner's HONOR phone these broadcasts did not start Lectra
while it was not running (§6): reminders are then re-planned when Lectra
is next opened, and Settings says so.

## 3. Architecture

```
liveclass/        ClassLinks (validation), CourseMatcher (module ↔ course
                  suggestion), LiveClasses (phase, next class, status, join
                  target), CalendarChanges (calendar changed signal)
notifications/    NotificationCategory, NotificationSettings(Store),
                  NotificationCenter (log, keys, codec, file), Notifier,
                  ReminderPlanner + ClassReminders (alarms, WorkManager
                  planning, receivers),
                  RecordingCheckPlanner + RecordingChecks, NewRecordingNotices,
                  NotificationFeatures
catalog/          RecordingsList (shared list script and parsing),
                  OffscreenModuleRead (background read of one module)
calendar/model    ModuleLink, CalendarData.moduleLinks (schema 1, additive)
ui/liveclass/     NextClassCard, JoinClassSection, dialogs
ui/notifications/ NotificationCenterScreen, NotificationSettingsSection,
                  rememberNotificationPermission
```

`ClassReminders` implements the calendar's prepared `ClassReminderScheduler`
role; `LiveClasses.joinTarget` replaces the prepared `ClassLinkResolver`
(no official link source exists in the timetable). Pure logic is free of
Android types and unit-tested.

## 4. Security review

| Area | Rule | Where |
|---|---|---|
| Typed class links | HTTPS on port 443, public hostname, no user-info or query, fragment dropped. Only public site roots and supported permanent Learn, Zoom and Teams routes are stored. Opaque invitations and credential-bearing paths are refused. Both calendar link locations are checked on write, read and open. Legacy invalid links are cleaned when their calendar loads. | `ClassLinks`, `CalendarStore`, `LiveClasses` |
| Opening a link | Institution pages in Lectra's WebView through the existing allowlist (`BlackboardWebPolicy`); any other site only in the browser after a confirmation naming it; `ACTION_VIEW` + `CATEGORY_BROWSABLE` on the validated address | `LiveClasses.joinTarget`, `MainActivity.openExternal` |
| Course links | Only IDs of the student's own catalog (`_n_1`), validated on reading; a suggestion never triggers a background read | `CourseMatcher`, `CalendarCodec`, `RecordingCheckPlanner` |
| Background reads | The original institution profile and hashed account are bound to the job. Learn’s signed-in identity is checked before and after the course read. Course linkage is rechecked before publishing. The read uses the existing navigation policy and a 60 s timeout. | `RecordingChecks`, `BlackboardIdentity`, `OffscreenModuleRead` |
| Notification taps | Immutable explicit `PendingIntent`s use a non-exported activity alias. The payload identifies an entry and action. The route and scope come from the stored entry. An external class link always gets a confirmation. | `NotificationTap`, `Notifier`, `MainActivity` |
| Stored data | Center: titles, texts, IDs; no URL, cookie or token; bounded file (4 MB) and lists; job data: IDs and times only | `NotificationCenter`, `ClassReminders` |
| Logs | The Debug recording check reports result categories and counts only. | `RecordingCheckWorker` |
| Institutions | Entries, reminders and checks carry their institution; removing an institution forgets its entries and re-plans (none left) | `InstitutionActions.remove` |

The follow-up to the independent review is recorded in [PHASE_V1_REVIEW.md](PHASE_V1_REVIEW.md).

## 5. Collaborate sessions and announcements (investigation)

Observed on 30 November 2026 at 19:02–19:03 (Singapore), in Lectra Debug,
with the owner's own Blackboard session, on the course of one of the
owner's modules (anonymized), read only (nothing was joined, nothing clicked
except menus):

- **Join class from a linked module works**: *Join class* opened the
  course's Learn Ultra page in Lectra, signed in. Its *Details & Actions*
  shows **Class Collaborate · Join session**; the menu next to it lists one
  entry, **Course Room**. No scheduled session was listed outside class
  time, and the course room was not joined (joining would show the owner as
  present in the class).
- **Online class available: deferred.** PSB's online
  classes are reached through the course room, which Collaborate keeps open
  whatever the timetable says; whether Ultra lists a scheduled session in
  that menu during an online class could not be observed (the next online
  class of the timetable is on 8 December). Lectra therefore shows only the
  timetable's *Scheduled*, and the category is not offered (owner, 1 December
  2026: nothing simulated, no *Coming soon*). To do: observe the menu during
  a real online class, then read it off-screen once around the class's
  start.
- **New Blackboard announcement: deferred.** The
  course's *Announcements* tab shows *0 Total · No class announcements
  yet*: there is no announcement to observe, so no reliable reader can be
  written. To do when one appears: read its list off-screen like the
  recordings list, with the same session and allowlist rules.

Neither category appears in the app until it can be observed and tested.

## 6. Validation (30 November – 1 December 2026)

### Automated

| Check | Result |
|---|---|
| Unit tests | 359 tests, 42 suites, 0 failures (28 new since Calendar milestone 1; 2 real-PDF tests skipped outside the developer PC) |
| Lint, all variants (warnings as errors) | Pass |
| `assembleDebug`, `assembleRelease` | Pass |

New tests: class links (valid, unsafe, credentials in the query, value
never echoed), module ↔ course suggestion (code, name, ambiguity, prefix
rules), next class and phases, verifiable statuses, join targets
(institution pages vs other sites, another institution, Learn Original),
module links through storage and a tampered file; Notification Center
(no duplicate even after *Clear all*, institutions, read marks, pruning and
bounds, codec and tampered files, 64 concurrent writers), keys, reminder
planning (48 h, overdue, moved class, late delivery, time-zone text,
bounded delays), processing categories, recording checks (linked modules
only, new IDs only for modules read before), the shared list parser.

### On the owner's phone (HONOR 600 Pro, Android 17, Lectra Debug, real PSB data)

| Test | Result | Evidence |
|---|---|---|
| Update over the existing install | Pass | `adb install -r`, first install date kept (25 Nov) |
| Home: *Next class* card and bell | Pass | *Module A* (anonymized), *Tomorrow, 3:30 PM – 6:30 PM*, *its room*, *Scheduled*, *Starts in 20 h 30 min*; bell with unread count |
| Module suggestion from the real catalog | Pass | *Suggested: matched by module code* (module code → its Blackboard course), **Confirm** → *Linked by you*, applied to every class of the module including online ones |
| Class link validation in the dialog | Pass | Zoom-style link with `pwd=` refused (message names the parameter, never its value); `http://` refused; valid `https` link saved as *Added by you*, fragment dropped; **Remove** |
| Join class, link on another site | Pass | Confirmation *Open in your browser?* naming the host; cancelled (fictitious host) |
| Join class, linked module | Pass | The course's Learn Ultra page opened in Lectra, signed in; *Class Collaborate · Join session* there (§5); nothing joined |
| Online class details | Pass | *Join class* + *Open in browser* with the hint about microphone and camera |
| Settings › Notifications | Pass | Categories with their detection lines, delays (15 min default, at most three), reminder sound off; after the owner's review (1 Dec) no *Coming soon* category or row anywhere |
| Reminder, phone in use | Pass | Due 19:07:00, shown 19:07:00.038 (WorkManager version) |
| Reminder, deep Doze (WorkManager version) | **Fail → redesigned** | Screen off, battery unplugged (simulated) and `deviceidle force-idle`: the job due at 19:24 never ran before the class; the reminder was lost |
| Inexact alarm (`setAndAllowWhileIdle`) | Not enough | Android set a one-hour delivery window |
| Reminder with *Alarms & reminders* allowed, **app process killed, screen locked, deep Doze forced** | Pass | Due 09:57:00, shown 09:57:00.633, silent, with *Join class* |
| *Alarms & reminders* flow | Pass | Without it Settings says reminders may be an hour late and opens Android's page; turning it on re-plans the alarms as exact (`exactAllowReason=permission`) |
| No duplicate | Pass | A delivered reminder is not planned again (its alarm is gone after re-planning); the recording check run twice with the same new recording: one notification, one entry |
| Notification Center | Pass | Entry with title, text, category and age; unread dot and badge; tapping opens the class in Calendar |
| Expired Blackboard session | Pass | Background check with the session expired overnight: stopped at the sign-in page, one *Blackboard session expired* entry (tap → sign-in), no Android alert; run again the same day: no second entry |
| Background check, valid session, **phone locked** | Pass | Module read off-screen: 4 recordings, 0 new (matches Courses) |
| New recording notified from the background, phone locked | Pass | With one recording ID temporarily removed from a copy of the catalog's known list: *New recording available · recording_4 · Module A* (anonymized), silent; catalog restored (same MD5) |
| HONOR power manager | Noted | `cmd jobscheduler run -f` is refused by HONOR's *iAware* (phone locked or not); a normally scheduled job ran while locked. Debug builds have a DUMP-guarded test trigger (`DebugRecordingCheckReceiver`, absent from release) |
| Owner data and settings | Restored, compared | Calendar file restored to its pre-test MD5 (`27e9e6a4…`, test corrections and module link removed); catalog MD5 unchanged; jobs, Drive accounts, preferences, agreement, personal-use confirmations and registry identical before and after; *Alarms & reminders* reset to its default (off); Doze and battery simulation reset; test Notification Center and debug files deleted. Changed: `notifications/alarms.txt` (new), ART profile and WebView's own preferences (reinstall, owner's sign-in) |

### Second round after the owner's review (1 December 2026)

The owner approved `SCHEDULE_EXACT_ALARM` and the new CLAUDE.md rule on
phone tests (sound and vibration allowed when needed, minimally disruptive,
settings restored), and asked for no *Coming soon* in the final version.

| Test | Result | Evidence |
|---|---|---|
| No *Coming soon* left | Pass | Settings shows Upcoming class, New recording, Processing completed and failed, Timetable changes only; event details and the empty calendar have no *Coming soon* row |
| Sound and vibration of a reminder | Pass (vibration); sound configured | Reminder at 10:50:00 on *Class reminders with sound* (importance high, not silent); the vibrator played Lectra's pattern at 10:50:00.249 for 1.5 s. The phone was in the owner's vibrate mode (not changed), in which Android itself mutes notification sounds |
| *Join class* from the Android notification | Pass | The action opened the module's Blackboard page in Lectra, signed in |
| Forged intent to the exported activity | Pass | An unknown notification key with *join* asked: ignored, Home kept |
| Notifications permission refused | Pass | Permission revoked: the reminder (10:53:00.036) was recorded in the Notification Center, no Android notification; the center and Settings say so; *Allow notifications* opened Android's page for Lectra (Android no longer shows its prompt after a refusal); permission and its flags restored |
| Class moved | Pass | Start 11:40 then 11:50: the 11:25 alarm was cancelled and an 11:35 one set |
| Classes removed | Pass | *Remove timetable*: every reminder alarm cancelled; calendar restored from its backup (same MD5), reminders back |
| *Alarms & reminders* withdrawn | Pass, with a limit | Android cancelled Lectra's exact alarms and stopped it; when Lectra opened again the reminders were re-planned as inexact alarms (windows of 30 min to 1 h) and Settings asked for the access again |
| Isolation by institution | Pass | Two fictitious institutions added with the Debug fixtures; with *Northwind (fictitious)* active: no next class, an empty Notification Center; back to PSB: its entries again. Both removed; their WebView profiles deleted at the next start; registry restored byte for byte |
| Isolation by account | Unit-tested | Entries carry the hashed account key; a second Blackboard account was not available on the phone |
| Reboot | **Limit on HONOR** | After a reboot and the owner's unlock, no alarm was re-planned until Lectra was opened (11:04:39, alarms 4 s later). A time-zone change (Asia/Singapore → Asia/Kuala_Lumpur → back, same offset) did not start Lectra either: HONOR's launch management keeps it from starting on system broadcasts while it is not running. The receivers follow Android's rules; Settings now tells the student to open Lectra once after a restart. Allowing Lectra in the phone's *App launch* settings may remove the limit (not changed: the owner's setting) |
| Release without Debug components | Pass | Release manifest: no `DebugRecordingCheckReceiver`; release dex and manifest: none of the debug markers (`debug_recording_check`, `RECORDING_CHECK`, `LectraCheck`, fixtures, simulated provider) |
| Owner data and settings | Restored, compared | Calendar, catalog, registry, jobs, Drive accounts, preferences, agreement and confirmations identical to before; notification permission and flags, *Alarms & reminders* (default), time zone (automatic, Asia/Singapore), Doze and battery restored; reminder-sound setting and test Notification Center entries deleted. Changed: ART profile, WebView's own preferences, two empty WebView profile preference files left by the fictitious institutions (as earlier sessions left four) |

Not tested on the phone: a real online class (next one on 8 December);
Lectra Release on the phone (built and signed by CI); a second Blackboard
account; processing results and timetable changes in the center
(unit-tested; no job or re-import was run on the owner's phone for this
phase); notification sound itself (the owner's phone stayed in vibrate
mode).
