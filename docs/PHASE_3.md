# Phase 3 — Blackboard catalog and Collaborate recording access diagnostics

## Scope and result

Phase 3 adds a native **My Courses / My Recordings** screen. It lists the
owner's Blackboard modules and each module's Blackboard Collaborate
recordings, searches and refreshes them, opens a recording in the
Collaborate player, and lets the owner pick a recording for later
processing ("Use this recording"). It does **not** download media, captions
or transcripts. That is Phase 4 and needs the owner's approval.

## How it works

- A hidden, hardened WebView (same settings as Phase 2: HTTPS only, exact
  host allowlist, no JavaScript bridge, no file access, Safe Browsing) loads
  Blackboard's normal pages with the owner's existing session.
- Modules are read from the rendered **Courses** page
  (`article[data-course-id]` cards). Recordings are read from the rendered
  Collaborate **Recordings** table that Blackboard opens through its own LTI
  launch (`/outline/collab/launchRecordings` → `au-lti.bbcollab.com`).
  No Blackboard or Collaborate API is called directly. Lectra reads only what
  the pages already display.
- Only the module ID, module name, recording ID (32 hex), title, date,
  duration and "No captions" marker are extracted. No token, cookie or URL
  query is read, stored, logged or shown.
- Blackboard and Collaborate render after `onPageFinished`, so both parsers
  retry for up to about 10 seconds before accepting an empty list.

## "Open recording"

Collaborate's **Watch now** fetches a fresh playback link and then opens it
with `window.open()`. Because the click is scripted and the window opens
after an asynchronous request, it is not a page-level user gesture. With
`javaScriptCanOpenWindowsAutomatically = false`, the WebView therefore
dropped the window silently. This was the defect left by the previous
correction.

The fix uses a `OneShotPopupGate` (pure Kotlin, unit-tested):

1. The owner taps **Open recording** in Lectra (native user action).
2. For 15 seconds at most, and for one window only, automatic windows are
   allowed. Lectra then clicks the recording's own **Watch now** menu item.
3. The new window's target must pass the exact-host HTTPS allowlist. It is
   then loaded in the same WebView, so the temporary playback token stays
   inside the WebView.
4. The permission is withdrawn as soon as one window is created, when the
   15 seconds expire, on Back, or on Use this recording.

**Back** from the player reloads the recordings list if the player replaced
it. This stops playback, and **Open recording** keeps working. **Use this
recording** is in the top bar so it no longer covers Collaborate's controls.

## Collaborate options observed on a real recording (2026-11-25)

One recording in one module (PSB901XY), opened by the owner's account:

| Option in the Collaborate recording menu | Present |
|---|---|
| Watch now | Yes |
| Get link (hidden until needed) | Yes |
| Download recording | **Not offered** |
| Captions | **"No captions"** |

The second module (PSB902XY) currently lists no recordings. This is a single
observation. Download and caption availability must be checked on more
recordings before Phase 4 is designed. Until then, Lectra shows download
availability as `unknown` and never assumes it.

## Real-device validation

HONOR 600 Pro (VKP-NX9), Android 17, `adb install -r` over the existing
Lectra Debug (session kept, app not uninstalled), 2026-11-25:

| Check | Result |
|---|---|
| Module list loads on the first visit after a cold start (no Refresh) | Pass (failed before the retry fix) |
| Refresh of modules and recordings | Pass |
| Module with recordings lists title, date, duration, captions | Pass |
| Module without recordings shows the empty message | Pass |
| Search filters recordings; no-match message | Pass |
| Selecting a recording shows Open / Use buttons | Pass |
| Open recording opens the Collaborate player on `au.bbcollab.com` | Pass (failed before the popup gate) |
| Player page URL carries no query string once loaded | Pass |
| Back (top bar) returns to the list and closes the player | Pass |
| Android system Back returns to the list | Pass |
| Open recording works a second time | Pass |
| Use this recording from the player returns to the main screen with title, module, date and duration | Pass |
| Re-entering the catalog resumes the selected module | Pass |
| Crash buffer and Lectra exceptions in Logcat | None observed |
| Unit tests (59), Android lint (no issues), debug build | Pass |

Diagnostics were made through debuggable-build WebView DevTools. They printed
only hosts, paths with recording IDs masked, and DOM element types or labels.
Screenshots stayed on the owner's PC and are not committed.

## Known limitations

- The main screen shows "Session not checked" until a Blackboard page has been
  opened (browser or catalog). The catalog now reports the same evidence as the
  Phase 2 browser (authenticated Ultra route or Collaborate page), so after
  the catalog loads, the status reads "Blackboard session active". A sign-in
  page reached by the hidden catalog WebView shows the "verify the session"
  message instead of an endless spinner. Validated on the HONOR 600 Pro.
- Parsing depends on Blackboard Ultra and Collaborate page structure. A UI
  change by the provider shows the "could not be read" error instead of wrong
  data.
- The selected recording is not persisted yet (Phase 7/9).
