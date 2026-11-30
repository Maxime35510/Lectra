# Intelligent Student Calendar

Part of Phase 8 (Live Classes & Schedule), FEATURE_BACKLOG §D4. Requested by
the owner on 29 November 2026, split into four milestones:

| Milestone | Content | Status |
|---|---|---|
| **1** | Calendar foundation and PDF import | **Implemented, tested on the owner's phone** (branch `calendar-m1-pdf-import`) |
| 2 | Excel, Word, OCR and generic document parsing | Planned (interfaces only) |
| 3 | Blackboard calendar synchronization, class links and reminders | Planned (interfaces only) |
| 4 | Scheduled recording acquisition | Planned (interfaces only) |

Out of scope at every milestone: independent assignment, deadline or
examination management. Google Calendar sync and Android widgets are
optional future improvements.

## 1. What milestone 1 does

- **Calendar**, the fifth tab (Home, Courses, Calendar, Downloads, Settings;
  the owner approved the fifth menu on 29 November 2026).
- **Import timetable** (Android's file picker, PDF): the file is read on the
  phone, never uploaded, never executed.
- **Import preview**: file, title, *Last updated* date, period and weeks, time
  zone, lectures per module (in person / online), workshops and student
  activities counted separately, days without classes, notices (missing
  session numbers, overlaps, uncertain fields, format tested with PSB only),
  and, for a newer timetable, *new / changed / removed / unchanged* plus the
  classes kept. Tapping a class corrects it before import. Nothing is stored
  before **Import** / **Apply changes**.
- **Month grid** with distinct indicators: filled indigo dot = in person,
  teal ring = online, grey dash = day without classes (holiday, break,
  assessment period). **Daily agenda** below it: time, title, *Lecture n ·
  module code*, place (pin or camera icon), chips *In person / Online*, *New
  students only*, *Check details*, *Edited*, *Not in latest timetable*.
- **Event details** sheet: date, time with its time zone, location and
  delivery, lecturer, module, the timetable's own session code, class type,
  provenance (file, page, *updated* date), *Join class* and *Recording* marked
  *Coming soon*. **Correct details** (title, date, times, location,
  lecturer, in person/online) with validation and **Restore**.
- **Last timetable update** line (*Timetable updated 25 Nov 2026 · imported
  …*), **Remove timetable** (asks first), **Today**.
- **Offline**: everything is local; the calendar shows the same with
  airplane mode on.

## 2. Architecture (`com.lectra.app.calendar`)

```
document/          Document extraction
  Documents.kt       ImportedDocument (20 MB cap, kind from magic bytes, SHA-256),
                     TextRun / ExtractedDocument, DocumentExtractor, DocumentExtractors
  pdf/PdfObjects.kt  PDF lexer and object model (bounded nesting, strings, arrays)
  pdf/PdfFile.kt     Objects (classic and compressed: object streams), page tree,
                     Flate / ASCIIHex / ASCII85, encryption refused, decode budget
  pdf/PdfFonts.kt    Simple and Type0 fonts, ToUnicode CMaps, WinAnsi / MacRoman /
                     Standard encodings, glyph widths
  pdf/PdfTextExtractor.kt  Content-stream interpreter: text matrices, TJ kerning,
                     clipping rectangles, form XObjects, inline images skipped, rotation
layout/WeeklyGrid.kt Layout and table recognition: weekday header rows, date rows,
                     column bounds, row labels (Session n, Module, Timing, Class type,
                     Lecturer, Location), cells by column centre and nearest row label
parse/             Generic parsing interfaces and institution-specific parsers
  TimetableParsing.kt  TimetableParser, ParseContext, ParsedTimetable, registry,
                     institution time zones (PSB → Asia/Singapore)
  PsbTimetableParser.kt  PSB Academy weekly timetable (first tested format)
  TextValues.kt      Dates, time ranges, delivery, audience, class kinds, day notes
  EventNormalizer.kt Event normalization: typed values, keys, per-field confidence
  TimetableValidator.kt  Validation and confidence assessment
importing/ImportPlanner.kt  Duplicate detection, update detection (new / changed /
                     removed / kept), import revisions, corrections, stable event IDs
store/CalendarStore.kt  Persistent storage (JSON, atomic) per institution and account
model/CalendarModel.kt  CalendarEvent, EventDetails, Corrections, EventLinks, DayNote,
                     ImportRevision, CalendarData
CalendarPipeline.kt  document → plan; interfaces of milestones 2–4
ui/calendar/       CalendarViewModel, CalendarScreen, ImportPreviewScreen
```

Everything under `calendar/` except the store's file access is pure Kotlin
and runs on the JVM in unit tests.

### Decisions

- **PDF text extraction is written in Kotlin, with no dependency.** The
  platform's `PdfRenderer` only gives text from Android 15 (SDK extension),
  while Lectra supports Android 10; PdfBox-Android is several MB and adds a
  large attack surface. A timetable needs text with positions only. The
  extractor reads what Excel, Word and most generators produce (classic and
  compressed cross-references, object streams, Flate, simple and Type0 fonts
  with ToUnicode); unsupported features fail with a clear message, never a
  crash. **OCR is not used**: native text is exact; OCR is milestone 2, for
  scans only.
- **Clipping is honoured.** Spreadsheet exports draw hidden text outside cell
  clips (the owner's PDF repeats *WEEK 1* invisibly on page 2). Only text a
  reader would see is kept.
- **Positions, not text order.** A cell belongs to the weekday column its
  centre falls in and to the nearest row label; this keeps the relationship
  between weekday columns and session rows.
- **Storage: JSON files, not Room.** Room needs KSP (another build plugin) and
  schema migrations for a few hundred records read whole; the rest of Lectra
  stores data as files (jobs, catalog, institutions). One file per student:
  `files/institutions/<institution>/calendar/<account>.json`, atomic write
  (temporary file, `fsync`, rename), app-private, excluded from backups,
  deleted with the institution. The account is the hashed Blackboard account
  key used by the catalog, or `local` until one is identified (the first
  identified account adopts a local calendar). A file copied into another
  institution's folder is refused.
- **Explicit time zone.** Every event stores its date, wall-clock times and
  zone ID; `startsAt` is a `ZonedDateTime`. PSB events use
  `Asia/Singapore` from the tested profile; other institutions use the
  phone's zone and the preview says so.
- **Identity and versioning.** An event's key is the timetable's own session
  code (`CU_Tri999_FT_901XY_S01_Lec/1`), else title + date. Its ID is a hash
  of institution, series and key, stable across re-imports, ready for
  Blackboard links. The series is the programme code + cohort printed on the
  timetable (*FT CU BSc XX*, *Cohort 999*); a renamed title with the same
  classes stays in the same series. Each confirmed import is a revision
  (file name, SHA-256, size, pages, parser, *Last updated*, coverage,
  counts); the document itself is not kept.
- **Never delete silently.** Classes missing from a newer timetable are
  removed only when it is complete (no errors, every character read, not
  much smaller than what is stored) **and** covers their date, and only after
  the student sees them under *Removed* and confirms. Otherwise they are kept
  and marked *Not in latest timetable*. Removed events stay stored (hidden)
  and come back with the same ID if listed again.
- **Never invent.** Missing session numbers are reported, not filled;
  missing times or places stay missing and are flagged *Check details*;
  holidays, breaks and assessment weeks are day notes, never events; no class
  URL exists in the PDF and none is made up; a scheduled class is never
  assumed to have a recording.
- **Corrections** are stored apart from the timetable's values, so a newer
  timetable never overwrites them (the preview says when a changed field was
  corrected) and *Restore* returns to the timetable.

### Prepared for later milestones (interfaces only, no behaviour)

`OcrEngine` (2), `BlackboardCalendarSource`, `ClassLinkResolver`,
`ClassReminderScheduler` (3), `RecordingMatcher` (4); `EventLinks` (course
ID, class URL with its origin *official* / *entered by the student*,
recording ID) is stored with each event and empty today. The UI marks *Join
class* and *Recording* as *Coming soon*.

### Security and limits

Input is untrusted: 20 MB cap before parsing, kind from magic bytes, page,
object, nesting, string, array, decoded-stream (32 MB each, 96 MB total),
operation and run budgets; encrypted PDFs refused; no JavaScript, action,
link, form or attachment is interpreted; malformed files raise a typed error
shown as *This PDF could not be read*. Nothing leaves the phone; no new
permission (the system file picker grants access to the chosen file only).
The owner's timetable and personal documents are not in Git: tests use
synthetic PDFs generated in code (`SyntheticTimetablePdf`, fictitious
modules, people and rooms) and a local-only test reads the real file when
`LECTRA_REAL_TIMETABLE` is set on the developer's PC.

## 3. Validation (29–30 November 2026)

### Automated

| Check | Result |
|---|---|
| Unit tests | 318 tests, 37 suites, 0 failures (52 new; 2 real-PDF tests skipped outside the developer PC) |
| Lint, all variants (warnings as errors) | Pass |
| `assembleDebug`, `assembleRelease` | Pass |
| Real PDF, local only (`RealTimetableTest`, file never committed) | Pass: all counts below |

Synthetic coverage: compressed and classic PDFs, object and xref streams,
Type0/ToUnicode and WinAnsi decoding, TJ kerning merge, hidden clipped text,
rotation, inline images, JavaScript/launch actions ignored, encrypted,
empty, oversized, ZIP (Excel/Word), PNG, truncated and cyclic or deeply
nested files; dates (with and without year, crossing into the next year),
time ranges (meridiem carried over, invalid times), delivery, audience,
kinds, day notes; parsing of a 7-week synthetic term (two lectures of one
module on one Monday, activities and online lectures on the same day,
missing session numbers, holidays and breaks, repeated page headers on 1 or
3 pages); import plans (first import, same file, re-exported copy, changed
rooms and time, complete removal with confirmation and restoration with the
same ID, incomplete timetable keeping classes, much smaller timetable,
corrections kept and preview corrections, another series untouched);
storage round trip, isolation per institution and account, local adoption,
corrupted and foreign files, owner key validation.

### The owner's real PSB timetable (25 November 2026, cohort 999)

| Expected | Result |
|---|---|
| 16 weeks, 23 Nov 2026 – 14 Mar 2027 | Pass (16 weeks, coverage 23 Nov 2026 – 14 Mar 2027) |
| 24 Distributed Systems (901XY) lectures | Pass (24) |
| 20 Network Defence (902XY) lectures | Pass (20) |
| 44 lectures, 37 physical, 7 online | Pass (44, 37, 7) |
| Workshops and student activities separate | Pass: *Reference Workshop* (30 Nov, online, new students only), *SSO - GNET* (8 Dec, new students only), *SSO - Student Well-Being* (9 Dec, all students) |
| 21 December: two distinct lectures of one module | Pass: 901XY lectures 17 (12:00–15:00) and 18 (15:30–18:30) |
| 8 and 9 December: activities and online lectures | Pass: one activity and one online lecture each day |
| Network Defence: missing numbers never invented | Pass: lectures 3, 7, 11 and 14 reported as *not in this timetable* |
| Crossing from 2026 into 2027 | Pass (dates and `+08:00[Asia/Singapore]` instants) |
| Holidays and breaks never lectures | Pass: Christmas, New Year, Chinese New Year (2 days), mid-term breaks (9 days) and the assessment week (6 days) are day notes |
| New-students-only activities | Pass: audience *New students only* |
| Repeated page headers create no duplicates | Pass: legend, key dates and grid read once; hidden repeated *WEEK 1* dropped by clipping |
| No direct class URL | Pass: none in the PDF, none created |
| Key dates | *Orientation (for new students only)* and *Term start*, 23 Nov 2026, as day notes |

### On the owner's phone (HONOR 600 Pro, Android 17, Lectra Debug)

| Test | Result | Evidence |
|---|---|---|
| Update over the existing install | Pass | `adb install -r`, first install date kept (25 Nov) |
| Five tabs | Pass | Home, Courses, Calendar, Downloads, Settings |
| Import the real PDF from the phone | Pass | System file picker, preview with the counts above, *Import 47 classes*, snackbar *Timetable imported: 47 classes.* |
| Month and agenda | Pass | Nov/Dec indicators, 8 Dec (activity + online lecture), 21 Dec (two lectures), 25 Dec and 28–31 Dec dashes |
| Event details and correction | Pass | Location corrected, *Edited* chip, then *Restore* |
| Re-import of the same PDF | Pass | *Your calendar already matches this timetable*, *You imported this exact file before*, 0 new / 0 changed / 0 removed / 47 unchanged; the correction was kept |
| Incorrect files | Pass | Text renamed `.pdf`: *This file is not a PDF timetable.*; encrypted PDF: *password-protected or encrypted…* |
| Modified timetable (synthetic v2) | Pass | 5 changed (4 rooms, 1 time), 13 unchanged, 0 removed |
| Incomplete timetable (synthetic, last week missing) | Pass | 4 classes kept (*outside the dates the new timetable covers*), 0 removed; cancelled |
| Institution separation | Pass | A fictitious institution (*Northwind Test*, reserved `.example` host, added to the Debug registry) had an empty calendar, warned *format tested with PSB Academy only* and *phone's time zone*; PSB's calendar unchanged after switching back; the fictitious institution was removed in Settings (folder and WebView profile deleted; registry content identical to before) |
| Offline | Pass | Airplane mode, force-stop and restart: full calendar and correction shown; airplane mode restored to off |
| Persistence | Pass | Calendar kept across the app update, force-stop and restart |
| Light and dark themes | Pass | Month, agenda and details in both; Lectra theme restored to *System* |
| Owner data kept | Pass | MD5 before/after: 27 jobs, Google accounts, agreements, personal-revision confirmations identical; registry content identical. Changed files came from the owner's own use on 29 Nov 22:44–22:45 (catalog refresh, one cancelled job, measured speeds), not from the tests |

Fixed during the phone tests: *Coming soon* badge squeezed next to a long
line, start time touching the title, *Join class* label wrapping, the import
button on two lines, online colour too close to in-person (now teal).

Not tested: Lectra Release on the phone (built and signed by CI only), a
phone without the HONOR file picker's app lock, Excel/Word/images (milestone
2), timetables of other institutions (none available).

Test files pushed to `Download/LectraCalendarTest/` on the phone for the
picker were deleted afterwards.
