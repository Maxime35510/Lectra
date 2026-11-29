# Multi-institution support (Phase 10, brought forward)

Requested by the owner on 29 November 2026, before Phases 8 and 9: Lectra
must no longer depend on PSB Academy in its architecture, and must be built
as if hundreds of Blackboard institutions had to be supported. PSB Academy
stays the only institution really tested. Branch `phase-10-multi-institution`.

Scope: multi-institution support only. Calendar, PDF timetables, live
classes, notifications, Qwickly Attendance, the lecture player, global
search, resources, automatic processing and the public release are not
started (FEATURE_BACKLOG.md).

## 1. What was tied to PSB Academy (before)

| Place | Coupling |
|---|---|
| `web/LectureLink.kt` | `BLACKBOARD_HOST = "psbacademyedu.blackboard.com"`, `COLLABORATE_HOST = "au.bbcollab.com"` constants used everywhere |
| `web/BlackboardWebPolicy.kt` | A single global allowlist (PSB Learn, Collaborate AU, Microsoft hosts), home and courses URLs of PSB |
| `web/CollaborateLaunch.kt` | PSB Learn host, `au-lti` and `au` player hosts hard-coded |
| `web/SessionProbe.kt`, all WebViews | `CookieManager.getInstance()`: one cookie jar for the whole app |
| `catalog/CatalogStore.kt` | One `files/catalog/` folder, keyed by account only |
| `acquisition/*` | Download hosts of the AU region, PSB's `InstitutionDownloadProfile` as default, PSB policy looked up from the PSB host constant |
| `work/JobRecord.kt`, `DuplicateCheck` | A job identified by account and recording only |
| UI | "Blackboard" row in Settings, Connect opens the PSB home page, link errors name PSB's hosts |

## 2. Architecture (after)

New package `institution` (pure Kotlin except the manager and the actions):

| Component | Role |
|---|---|
| `Institution` | Profile of one institution: ID, name, Learn host, stable entry path, tested profile it comes from (if any), sign-in hosts, Collaborate regions, Learn platform (Ultra, Original, unknown), verification date. Never a cookie, token, password or URL query |
| `KnownInstitutions` | Tested profiles with reviewed hosts. Only **PSB Academy** (`psbacademyedu.blackboard.com`, Microsoft Entra sign-in, Collaborate `au`, Ultra) |
| `CollaborateRegions` | Collaborate regions observed on real recordings (`au` only); each gives its player, LTI and recording CDN hosts. Other regions are blocked until confirmed |
| `InstitutionUrl` | Validation of the address typed for "Other institution" (section 4) |
| `InstitutionRegistry` | Remembered institutions, the active one, pure reducers (add, edit, remove, switch, approve a sign-in host, record the platform) and its codec |
| `InstitutionManager` | Persists the registry (`files/institutions/registry.properties`), owns each institution's folder (`files/institutions/<id>/catalog/`), migrates an earlier install |
| `InstitutionActions` | Settings and first-launch actions: add, edit, change, disconnect, reconnect, remove, approve a sign-in host |
| `InstitutionMigration`, `LegacyJobs` | Migration of the single-institution install (section 7) |

Other changes:

- `web/BlackboardWebPolicy` is now built from one institution: its Learn
  host, its sign-in hosts and its Collaborate regions, exact host names. A
  WebView of one institution cannot navigate to another institution's site.
- `web/WebSessions` creates every WebView of Lectra in the institution's own
  WebView profile (section 3).
- `CollaborateLaunch`, `LectureLinks`, the session probe, the browser, the
  Courses hidden page, the Collaborate download offer and the player source
  all take the institution (or its policy). Background jobs use the
  **job's** institution, never the active one.
- `CatalogStore(context, institutionId)`: one catalog folder per institution;
  the Courses ViewModel follows the active institution and drops results
  read for an institution that is no longer active.
- `JobRecord.institutionId`: a Blackboard job is identified by institution,
  account, module and recording. `DuplicateCheck.recording(institution,
  account, recording)` (PSB Academy keeps its earlier format so its history
  still prevents duplicates).
- `detection/VideoProviders`: a `VideoProviderAdapter` per video provider.
  Collaborate is the only adapter (implemented); Panopto, Kaltura and
  Microsoft Stream are declared as **planned**, with no host, detection or
  download code.
- Learn Ultra and Original: `LearnPlatform`. Ultra is tested; for an
  institution not observed yet both route families count as evidence of a
  signed-in session and the first one seen is recorded. Courses reads course
  lists of Ultra only and says so for an Original institution (designed for,
  not built).

## 3. WebView session isolation: what Android really offers

| Option | Isolation | Decision |
|---|---|---|
| Default `CookieManager` / `WebStorage` | One cookie jar and storage for the whole app | Not isolation |
| `WebView.setDataDirectorySuffix()` (API 28) | Separate data folder, but **one per process**, set before the first WebView | Rejected: one process per institution (IPC, the foreground service, the Courses page) |
| Clearing cookies on every switch | Correct, but every switch signs out | Kept only as the fallback |
| **AndroidX WebKit profiles** (`WebViewFeature.MULTI_PROFILE`, `ProfileStore`, `WebViewCompat.setProfile`) | Each profile has its own cookie jar, DOM storage, HTTP cache, service workers and geolocation permissions, stored in its own folder | **Chosen** |

Implementation (`web/WebSessions.kt`):

- PSB Academy uses the WebView **Default** profile (where earlier builds
  stored its session, so it is kept); every other institution uses its own
  named profile `lectra-<institution id>`.
- A WebView is attached to its institution's profile as its very first call;
  Collaborate's *Watch now* windows get the opener's profile.
- **Fallback** (WebView without profiles): there is a single shared jar, and
  sign-in cookies (Microsoft for example) would be shared between
  institutions. Lectra then keeps one institution signed in at a time
  (`sharedSessionOwner`): changing institution clears the shared storage
  first, the student signs in again, and Settings says so. Lectra never
  claims isolation it does not have. Debug builds can force this mode
  (`files/debug_shared_webview`).
- Disconnect clears the cookies and DOM storage of that institution's
  profile only. Remove also deletes its named profile (deleted at the next
  start if it was still in use).

## 4. Security of a user-typed address

`InstitutionUrl.validate` (untrusted input, unit-tested):

- HTTPS only (a bare host means https), default port, no user name or
  password in the address;
- a public DNS name: no IP address, no single-label or local name, no
  reserved domain (`.test`, `.example` are accepted for debug fixtures only),
  no punycode (homographs) or non-ASCII name;
- not a sign-in provider, Collaborate or Blackboard company website;
- the query string and fragment (SAML requests, CAS tickets, session
  parameters) are always dropped and never stored; a path is kept only when
  it is short, made of safe characters and has no long segment (temporary
  data), otherwise `/`;
- an address of a tested institution is redirected to that profile
  ("This is PSB Academy. Choose PSB Academy — Tested institution"); the
  same host cannot be added twice.

Navigation (`BlackboardWebPolicy`, every main-frame navigation and redirect):
HTTPS, exact hosts of that institution only, no user info, default port.
TLS errors are cancelled (never bypassed); Safe Browsing stays on; no
JavaScript bridge; no file or content access.

**Sign-in on another identity provider.** Many institutions sign in on their
own provider (Shibboleth, ADFS, Okta...). For an institution the student
added, a navigation to a host outside its allowlist is stopped and the
student is asked, with the host shown: *Allow this sign-in page?* Only a
valid public DNS name can be approved (never an IP, Collaborate, Blackboard's
website or another institution's Learn host), at most 12 per institution,
for that institution alone; Edit institution lists them and can forget them.
A tested institution keeps its reviewed hosts only. Lectra never reads or
stores passwords.

## 5. Acquisition authorizations per institution

- `InstitutionPolicies.forInstitution` returns PSB Academy's written
  authorization only for PSB Academy's tested profile (same profile ID,
  institution ID and Learn host). An institution a student adds never has
  one, whatever its name or address; switching institutions never moves it.
- The player route's media hosts exist only for an institution with such an
  authorization; for any other institution that route has no host at all.
- Collaborate's own download action (`canDownload = true`) stays available
  for every institution, in its own Collaborate regions.
- Accepting the Responsible Use Agreement or the personal-use conditions
  never replaces these authorizations (unchanged from Phase 7.6–7.8).

## 6. Interface

- **First launch** (after "Study responsibly."): *Choose your institution* —
  *PSB Academy — Tested institution*, institutions already remembered, or
  *Other institution* (Institution name, Blackboard URL, help *Enter your
  institution's Blackboard homepage or login page URL.*, example
  `https://psbacademyedu.blackboard.com`, *You can change your institution
  anytime in Settings.*).
- **Settings › Institution**: active institution (Tested / Not tested,
  host, session) with Connect, Reconnect or Disconnect; Edit institution;
  the other remembered institutions (tap to change institution, Remove); Add
  institution; Remove the active one. Changing or removing an institution
  never deletes files, transcripts, history, Google accounts, Drive folders
  or preferences.
- Home, Courses, Downloads and Settings are unchanged otherwise; the browser
  shows the institution's name.

## 7. Migration of the existing PSB Academy install

On the first start of this version, when no registry exists:

- an earlier install (catalog, jobs, personal-use confirmations or WebView
  data present) gets PSB Academy, active;
- the WebView session stays in the Default profile: **no new sign-in**;
- `files/catalog/` moves to `files/institutions/psb-academy/catalog/`
  (atomic rename; the registry is written last, so an interrupted migration
  runs again);
- jobs are not rewritten: a Blackboard job without an institution is read as
  PSB Academy's; local-file jobs have none;
- personal-revision confirmations were already stored under `psb-academy`;
- Google accounts and folders, the Responsible Use Agreement and the
  preferences are untouched.

A new install starts with no institution and shows the choice.

## 8. Validation

See section 10 (filled in at the end of the phase).

## 9. Limits

- Only PSB Academy is tested. Other institutions are shown as *Not tested*.
- Collaborate regions other than `au` are blocked until observed.
- Learn Original: session detection only, no course list.
- Panopto, Kaltura, Microsoft Stream: not developed.
- Profiles need a WebView that reports AndroidX WebKit's `MULTI_PROFILE`
  feature (checked at run time; the owner's phone has WebView 159). Other
  WebViews use the one-session fallback.
