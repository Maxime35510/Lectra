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
  **Join class** section replaces the *Coming soon* row:
  - **Blackboard module**: the Blackboard course of the class's module.
    Lectra suggests it from the student's own catalog when exactly one course
    carries the timetable's module code (`901XY` in
    `CU T999 PSB901XY Distributed Systems FT`), or, failing that,
    exactly the module's name. *Suggested: matched by module code* stays
    visible until the student taps **Confirm**; **Change** lists the
    student's own courses; **Unlink** removes it. The link is stored per
    module code, so every class of the module and every newer timetable
    keep it.
  - **Class link**: the official link of the class, typed or pasted by the
    student (*Added by you*), validated (section 4). Stored per module.
  - **Join class** / **Open in browser** (section 3).
  - *Recording* stays *Coming soon* (Save recording when available is a
    later step).
- **Courses**: each module card shows *Next class: Tomorrow, 9:00 AM ·
  Online* when the calendar has one for it (linked, or suggested by its
  code); tapping it opens the class in Calendar.

### Statuses: only what is verifiable

| Shown | Source | When |
|---|---|---|
| *Scheduled* + *Starts in 25 min* / *Scheduled now* | The imported timetable | Before and during the class's printed times |
| *Join open on Collaborate* | Collaborate's own session list, read in the student's session | Only from a reading less than 10 minutes old, around the class's time (see §1.4) |
| *Ended on Collaborate* | Same | Same |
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
| Upcoming class | *Class reminders* | WorkManager job at each chosen delay before each class of the next 48 hours |
| Online class available | *Online classes* | See §5 |
| New recording available | *New recordings* | When Courses reads a module (Notification Center only), and an off-screen read of each **linked** module 90 minutes and 6 hours after each of its classes |
| Processing completed / failed | Existing *Results* channels | The existing processing notifications (`ProcessingNotifications`), now also recorded in the Notification Center and switchable |
| New Blackboard announcement | *Announcements* | See §5 |
| Timetable changes | *Timetable changes* | When a newer timetable the student imports adds, changes or removes classes (Notification Center only: the student is in Lectra) |

Settings › Notifications: one switch per category with the line above, the
reminder delays (5, 10, 15, 30 min, 1 h; up to three; default 15 min), and
*Sound for class reminders* (off by default: every Lectra notification is
silent unless the student turns sound on). Android's own per-channel
settings stay available. A category Lectra cannot detect reliably is shown
*Coming soon* with its reason, never promised.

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
class, its start instant and the delay; the recording's institution and ID;
the job, its run and its outcome; the timetable revision). The Notification
Center keeps the keys it delivered for 60 days, even after *Clear all*, and
refuses a key it already delivered: two paths that see the same recording
(Courses and a background check), a reminder planned again, a job resumed,
or concurrent writers (64 concurrent posts tested) never notify twice.
A reminder already delivered is not planned again.

### Scheduling and battery

- **Reminders**: one unique WorkManager one-time job per reminder of the
  next 48 hours (IDs and times only), planned at start, at every calendar
  change (import, correction, link), every settings change, and by a
  planning job every 12 hours; reminders that no longer apply (class moved
  or removed, delay changed, category off) are cancelled. At run time the
  job checks that the class still exists at the same time and has not
  started; a late job is dropped. A reminder whose time passed while its
  class has not started is shown at once, only the latest one per class.
- **No exact alarm**: no `SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM`. Delay
  measured on the owner's phone: §6.
- **New-recording checks**: only for modules the student linked, two
  off-screen reads per class, on a network and not on low battery; nothing
  periodic; nothing when the institution has no stored session. A failed
  read is not retried in a loop.
- **Expired Blackboard session** (Blackboard ends it after about 3 hours
  without activity): the check stops at the sign-in page and records *Blackboard
  session expired* once a day in the Notification Center (tap → sign-in);
  no Android alert, no retry.
- Lectra never promises instant Blackboard notifications: each category
  says how and when it is checked.

### Permissions

No new permission is declared by Lectra. `POST_NOTIFICATIONS` (already
declared) is asked only when the student taps *Allow notifications*
(Settings or Notification Center) or starts processing, never at launch.
WorkManager's own manifest adds `RECEIVE_BOOT_COMPLETED` (it re-plans its
jobs after a reboot); its other entries (`WAKE_LOCK`,
`ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`) were already declared.

## 3. Architecture

```
liveclass/        ClassLinks (validation), CourseMatcher (module ↔ course
                  suggestion), LiveClasses (phase, next class, status, join
                  target), CalendarChanges (calendar changed signal)
notifications/    NotificationCategory, NotificationSettings(Store),
                  NotificationCenter (log, keys, codec, file), Notifier,
                  ReminderPlanner + ClassReminders (WorkManager),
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
| Typed class links | Trimmed, at most 2 048 characters, no spaces or control characters; `https` only; a public DNS name (no IP literal, no single-label host); no user-info; port 443 only; no credential in the query (`token`, `auth`, `pwd`, `passcode`, `key`, `signature`, `session`... as a name or a word of it, so Collaborate's `authToken` and meeting passcodes are refused); fragment dropped; validated again when read from storage and before opening | `ClassLinks` |
| Opening a link | Institution pages in Lectra's WebView through the existing allowlist (`BlackboardWebPolicy`); any other site only in the browser after a confirmation naming it; `ACTION_VIEW` + `CATEGORY_BROWSABLE` on the validated address | `LiveClasses.joinTarget`, `MainActivity.openExternal` |
| Course links | Only IDs of the student's own catalog (`_n_1`), validated on reading; a suggestion never triggers a background read | `CourseMatcher`, `CalendarCodec`, `RecordingCheckPlanner` |
| Background reads | `WebSessions.create` (institution profile), top-level navigation allowlist, no JavaScript bridge, desktop layout off-screen like the download offer, the same list script as Courses (IDs, titles, flags only), 60 s limit, stops at a sign-in page | `OffscreenModuleRead` |
| Notification taps | Explicit `PendingIntent`s, `FLAG_IMMUTABLE`; extras validated (target from an enum, IDs `[A-Za-z0-9_-]{1,64}`); `MainActivity` is exported, so an intent is acted on only when its key is one the Notification Center delivered | `Notifier`, `MainActivity.handleNotification` |
| Stored data | Center: titles, texts, IDs; no URL, cookie or token; bounded file (4 MB) and lists; job data: IDs and times only | `NotificationCenter`, `ClassReminders` |
| Logs | Nothing new is logged | — |
| Institutions | Entries, reminders and checks carry their institution; removing an institution forgets its entries and re-plans (none left) | `InstitutionActions.remove` |

## 5. Collaborate sessions and announcements (investigation)

To be completed with the owner's authenticated session (§6).

## 6. Validation

To be completed.
