# Intelligent Student Calendar

Part of Phase 8 (Live Classes & Schedule), FEATURE_BACKLOG §D4. Requested by
the owner on 29 November 2026. Since 30 November 2026 the calendar is
**PSB-first** (PRODUCT_VISION.md):

| Step | Content | Status |
|---|---|---|
| **1** | Calendar foundation and PSB PDF timetable import | **Done**: PR #11 merged on 30 November 2026 (`7fc18ad`), tested in Lectra Debug and Release build 87 |
| Next | Blackboard calendar synchronization | Planned (interface only) |
| v1 | Course and timetable association | **Implemented** (Lectra v1, [PHASE_V1.md](PHASE_V1.md)): module ↔ Blackboard course, suggested from the catalog, confirmed by the student |
| v1 | Join class (official link only) | **Implemented** (Lectra v1, [PHASE_V1.md](PHASE_V1.md)) |
| Next | Save recording when available | Planned (interface only) |
| Next | Timetable update handling | Planned (re-import and change detection exist) |
| Deferred | Excel, Word, OCR and other universities' formats | Deferred unless a real PSB need appears (interfaces kept) |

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
- **Month navigation**: swipe left for the next month, right for the
  previous one (a `HorizontalPager` that follows the finger and settles on a
  month; only horizontal drags are taken, so the page still scrolls
  vertically); the arrows and **Today** (always in the top bar) animate the
  same pager. Every month has six rows, so the height never jumps while
  swiping.
- **Last timetable update** line (*Timetable updated 25 Nov 2026 · imported
  …*), **Remove timetable** (asks first).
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
`ClassReminderScheduler` (3), `RecordingMatcher` (4) — since Lectra v1 the
reminders and the join target are implemented by `notifications/ClassReminders`
and `liveclass/LiveClasses` (PHASE_V1.md), and module links are stored in
`CalendarData.moduleLinks`; `EventLinks` (course
ID, class URL with its origin *official* / *entered by the student*,
recording ID) is stored with each event and empty today. The UI marks *Join
class* and *Recording* as *Coming soon* (milestone 1; since Lectra v1 Join
class is implemented and no *Coming soon* row is shown, PHASE_V1.md).

### Security and limits

Input is untrusted. Limits, all enforced before or during parsing:

| Limit | Value | On breach |
|---|---|---|
| File size (read from the picker in 64 KB chunks, stopped as soon as it is exceeded) | 10 MB | *too large for a timetable* |
| Kind | From the first bytes (`%PDF-`), never from the name or MIME type | *not a PDF timetable* / *not supported yet* |
| Time | 20 s per import (`ImportBudget`, checked in every long loop) | *takes too long to read* |
| Cancellation | Cancel or leaving the institution stops the parser at its next check | Import silently dropped |
| Objects | 500 000; counts read from the file are never used to size an allocation | *too complex* |
| Pages | 200 | *too many pages* |
| Decompression (Flate bombs) | 16 MB per stream, 64 MB per file | *too complex* |
| Nesting, strings, arrays, dictionaries | depth 64, 1 MB, 200 000 items, 4 096 entries | *too complex* |
| Content operations, text runs | 2 000 000, 100 000 | *too complex* |
| Weekday rows per page | 60 | *too many weekday rows* |
| Reference cycles | Page tree visited once, references followed 32 hops at most, an object being resolved is never re-entered | Part ignored |

A damaged part of a file (a bad object, an unsupported image filter) is
skipped and the rest is read; a limit or a cancellation is never hidden by
that tolerance. Any other failure, including `StackOverflowError` and, as a
last resort, `OutOfMemoryError`, becomes a typed error shown as a plain
message: a malformed PDF cannot crash Lectra. Parsing runs on
`Dispatchers.Default`; reading the file and saving on `Dispatchers.IO`; the
main thread only shows the result. Peak memory stays a few times the file
size (file bytes, one Latin-1 text view for keyword search, decoded streams
within the limits above). Encrypted PDFs are refused; no JavaScript, action,
link, form, attachment or embedded file is interpreted. Nothing leaves the
phone; no new permission (the system file picker grants access to the chosen
file only).

The owner's timetable and personal documents are not in Git: tests use
synthetic PDFs generated in code (`SyntheticTimetablePdf`, fictitious
modules, people and rooms) and a local-only test reads the real file when
`LECTRA_REAL_TIMETABLE` is set on the developer's PC; its expected counts are
in a local file named by `LECTRA_REAL_TIMETABLE_EXPECTED` (`.local/`, ignored
by Git), so the repository holds no real timetable data.

### Supported PDF features

| Supported | Not supported (refused or skipped, never guessed) |
|---|---|
| PDF 1.0–2.0 text layers; classic cross-reference tables and compressed ones (cross-reference streams, object streams), damaged tables (objects found by scanning) | Encrypted or password-protected PDFs (refused) |
| Filters: FlateDecode, ASCIIHexDecode, ASCII85Decode (chained) | LZW, RunLength, CCITT, JBIG2, DCT, JPX streams (skipped: images carry no text) |
| Fonts: TrueType, Type 1, Type 3 (widths via font matrix), Type 0 / CID with Identity-H/V or embedded CMaps | Predefined CJK CMaps other than Identity (characters shown as U+FFFD and counted) |
| Unicode: ToUnicode CMaps (bfchar, bfrange, arrays), WinAnsi, MacRoman, Standard encodings, Differences with common glyph names | Glyph names outside the common Latin set without ToUnicode (U+FFFD, counted, preview warns) |
| Text operators (Tj, TJ, ', "), text and graphics matrices, rise, spacing, scaling, clipping rectangles, form XObjects (4 levels), page rotation, inline images skipped | Scanned or photographed timetables with no text layer (*no text layer*: OCR is milestone 2); text drawn as vector paths; non-rectangular clips (treated by their bounding box) |
| Layouts: weekly grids with weekday header rows, date rows and labelled session rows (PSB Academy) | Other layouts (*could not recognise a timetable*): new parsers plug into `TimetableParsers` |

**OCR (milestone 2, prepared, not implemented).** `OcrEngine.recognize`
returns the same `ExtractedPage` (positioned `TextRun`s) as the PDF
extractor, so layout recognition, parsers and everything after them are
reused unchanged; `ExtractionMethod.OCR` will mark such imports and lower
their confidence. OCR will run only when a page has no text layer (the
*no text layer* case), on the phone, with a model chosen and approved then.

### Persistence

- **Atomic writes**: the new calendar is written to `<account>.json.tmp`,
  synced to disk (`fsync`), then renamed over `<account>.json`. An
  interruption leaves the old or the new calendar, never half of one.
- **Recovery**: a leftover temporary file is ignored while the saved file
  exists (it is replaced at the next save); if the saved file is missing (the
  process died between the fallback delete and rename), the complete
  temporary file is recovered. A corrupted or foreign file loads as empty
  and is not trusted.
- **Serialization**: one lock for every calendar file and one single-thread
  dispatcher in the view model: saves never interleave (64 concurrent saves
  tested).
- **Isolation**: one file per institution folder and Blackboard account key;
  a file whose institution ID does not match is refused.
- **Corrections** are stored apart from the timetable's values and survive
  every re-import.

### Time zones

- PSB Academy (tested profile): `Asia/Singapore`, from the institution
  profile. Other institutions never get it implicitly: the phone's zone is
  proposed, the preview says *Your institution's time zone is not known*, and
  **Import stays disabled until the student taps Confirm or chooses another
  zone** (*Change*: the phone's zone, common zones or any IANA zone ID,
  validated). PSB's zone can also be changed in the preview.
- Changing the zone keeps the printed wall-clock times (15:30 stays 15:30 in
  the chosen zone) and the corrections already made in the preview; the
  import is re-planned in the background.

### Performance (owner's phone, Lectra Debug, real PSB PDF, 272 KB, 2 pages, 47 events)

| Measure | First import of the session | Repeat |
|---|---|---|
| Read the file | 7 ms | 5 ms |
| PDF extraction | 179 ms | 81 ms |
| Timetable parsing | 78 ms | 49 ms |
| Import plan (duplicates, changes) | 1 ms | 0 ms |
| **Total** | **268 ms** | **137 ms** |
| Java heap growth during the import | 6.4 MB | 2.2 MB |
| Thread | Background (`mainThread=false`) | Background |

Logged by Debug builds only (`LectraPerf`: durations, sizes and counts,
never names or content). Frames over the whole sequence (file picker
returning, preview shown): 61 frames, 3 slow (99th percentile 93 ms, the
activity transition and first preview composition); the parsing itself never
runs on the main thread. On the developer PC (JVM) the same file is
extracted and parsed in under 0.5 s.

## 3. Validation (29–30 November 2026)

Pre-merge review (30 November 2026, owner's request): limits and time budget
for the PDF extractor, cancellation, limits never hidden by error tolerance,
recovery of interrupted saves, serialized saves, time-zone confirmation and
correction, lectures and activities listed and labelled apart, performance
measured on the phone (sections above). New tests: decompression bomb,
forged object count, reference cycle, timeout, cancellation, too many
weekday rows, 10 MB cap, interrupted saves (two cases), 64 concurrent saves,
time zones (unknown institution, confirmation and change, PSB).

### Automated

| Check | Result |
|---|---|
| Unit tests | 331 tests, 38 suites, 0 failures (65 new; 2 real-PDF tests skipped outside the developer PC) |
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

### The owner's real PSB timetable (25 November 2026; module names and codes anonymized)

| Expected | Result |
|---|---|
| 16 weeks, 23 Nov 2026 – 14 Mar 2027 | Pass (16 weeks, coverage 23 Nov 2026 – 14 Mar 2027) |
| 24 lectures of *Module A* | Pass (24) |
| 20 lectures of *Module B* | Pass (20) |
| 44 lectures, 37 physical, 7 online | Pass (44, 37, 7) |
| Workshops and student activities separate | Pass: *Reference Workshop* (30 Nov, online, new students only), *SSO - GNET* (8 Dec, new students only), *SSO - Student Well-Being* (9 Dec, all students) |
| 21 December: two distinct lectures of one module | Pass: *Module A* lectures 17 (12:00–15:00) and 18 (15:30–18:30) |
| 8 and 9 December: activities and online lectures | Pass: one activity and one online lecture each day |
| *Module B*: missing numbers never invented | Pass: lectures 3, 7, 11 and 14 reported as *not in this timetable* |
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

| Month swipe (30 Nov) | Pass | Swipe left: Nov → Dec → Jan 2027; swipe right back; six quick swipes Nov → May 2027; arrows (next, previous ×2) and Today return to November 2026; the pager and the title stay in step |
| Swipe vs vertical scroll (30 Nov) | Pass | A mostly vertical drag started on the grid scrolls the page as far as a pure vertical scroll and keeps the month |
| Smoothness (Lectra Debug, 120 Hz) | Measured | 455 frames over the swipe tests: median 6 ms, 90th percentile 18 ms, 5 % slow frames (Debug build, no R8; Release not measured on the phone) |
| Month swipe in dark theme | Pass | Theme restored to *System* afterwards; the PSB calendar file unchanged (same MD5) |

Fixed during the phone tests: *Coming soon* badge squeezed next to a long
line, start time touching the title, *Join class* label wrapping, the import
button on two lines, online colour too close to in-person (now teal).

Not tested: Lectra Release on the phone (built and signed by CI only), a
phone without the HONOR file picker's app lock, Excel/Word/images (milestone
2), timetables of other institutions (none available).

Test files pushed to `Download/LectraCalendarTest/` on the phone for the
picker were deleted afterwards.
