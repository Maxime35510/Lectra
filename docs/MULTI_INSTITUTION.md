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
A tested institution keeps its reviewed hosts only. The prompt appears only
while the student is not signed in, and only for a navigation leaving a page
of that institution (its Learn site or an already allowed sign-in page): a
link in a course, once signed in, is never offered
(`BlackboardWebPolicy.signInHostToApprove`, unit-tested). Lectra never reads
or stores passwords.

**Final security review (29 November 2026).** Every WebView is created by
`WebSessions` (no other `WebView(...)`, `CookieManager.getInstance()` or
`WebStorage.getInstance()` in the app); a Collaborate popup whose opener
profile cannot be read is refused instead of opening in another profile; the
only remaining Collaborate host checks are the generic provider rules; PSB's
host appears only in its tested profile and in the address example; changing
an institution's address also drops its old catalog from memory.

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

## 8. Validation (29 November 2026)

### Automated (executed)

| Check | Result |
|---|---|
| Unit tests | 266 tests, 32 suites, 0 failures (41 new: `InstitutionUrlTest`, `InstitutionRegistryTest`, `InstitutionMigrationTest`, `InstitutionIsolationTest`, updated web and acquisition tests) |
| Lint (warnings as errors) | Pass. AndroidX WebKit adds its own lint rules: every profile call is behind the `MULTI_PROFILE` check, and every WebView client now handles a crashed or killed renderer (`onRenderProcessGone`) |
| `assembleDebug`, `assembleRelease` | Pass |
| GitHub Actions on `f95d1b3` | Green |

Security tests (unit): http, `javascript:`, `intent:`, `file:`, `data:`
addresses; user info; custom ports; IPv4, IPv6, `localhost`, single-label,
punycode, non-ASCII and underscore hosts; reserved domains; sign-in,
Collaborate and Blackboard company hosts; query strings and long or
traversal paths dropped; look-alike, sub-domain and suffix redirects; another
institution's Learn, sign-in and Collaborate hosts blocked; the PSB rule
refused to a same-name institution, a forged profile and another ID; a
tampered registry file (forged tested flag, IP host, path traversal, bad
sign-in host, unknown active ID) loses only the bad entry.

### On the owner's phone (HONOR 600 Pro, Android 17, WebView 159, Lectra Debug)

| Test | Result | Evidence |
|---|---|---|
| Update over the existing install (`adb install -r`) | Pass | First install date kept (25 Nov) |
| Migration of the PSB install | Pass | Log `registry created: earlier install=true`; PSB Academy active, *Tested institution* |
| Data kept by the migration | Pass, byte-identical | MD5 before/after: catalog (moved to `files/institutions/psb-academy/catalog/`), 26 job files, personal-revision confirmations, Google accounts file, preferences, Responsible Use Agreement (not asked again); 31 files in Downloads/Lectra |
| WebView session kept | Pass | Same Default cookie store (cookies from the previous day still present). The Blackboard session itself had expired server-side (last use about 16 h before, normal 3-hour expiry), so the owner signed in again |
| WebView profiles supported | Yes | `WebView session mode: PROFILES` |
| Sign-in (PSB, Microsoft MFA by the owner) | Pass | *Connected*; Learn Ultra recorded for PSB |
| Courses (PSB) | Pass | Saved catalog shown at once with its open modules; course list read in 3.7 s |
| Duplicate detection on the migrated history | Pass | All four recordings *Completed*; *Already processed* asked before processing recording_1 again |
| **PSB recording download (regression)** | **Pass, end to end** | Route `INSTITUTION_AUTHORIZED_PLAYBACK` (*Allowed for revision*), 503.4 MB download, resumed after an interruption (105.8 MB kept, fresh authorized source), M4A 81.3 MB, uploaded to Google Drive and verified, phone copy deleted per setting |
| A running job never changes institution, account or destination | Pass | The job's specification (institution `psb-academy`, Blackboard account, module, recording, route, outputs, destination Google Drive, Google account, Drive folder) was identical before, during and after two institution switches made while it downloaded |
| Real cookie isolation between institutions | Pass | Debug test: a synthetic marker cookie written in each fictitious institution's profile is seen by its own profile only (`A's profile holds B's marker=false; B's profile holds A's marker=false`). Three separate cookie stores on disk (`Default`, `Profile 1`, `Profile 2`) |
| Session per institution kept across switches | Pass | PSB → Northwind → PSB: probe `authenticated=true` for PSB again, no new sign-in |
| Catalog separation | Pass | Northwind's Courses empty, PSB's catalog untouched |
| Connect to a fictitious institution | Pass (expected failure) | Its own page in its own profile; `ERR_NAME_NOT_RESOLVED` with Lectra's error message |
| Disconnect (PSB) | Pass | PSB's cookie store emptied (0 cookies, `BbRouter` absent); other profiles untouched |
| Add institution, validation in the form | Pass | http, IP, Microsoft sign-in host, reserved `.test`, user info and custom port refused with clear messages; PSB's address answered *This is PSB Academy. Choose "PSB Academy — Tested institution" instead.* |
| Add a valid institution with a temporary ticket in the URL | Pass | Stored host and `/webapps/login/` only; `ticket=SYNTHETIC123` stored nowhere |
| Edit institution | Pass | Name and address changed |
| Remove the active institution | Pass | Back to *Choose your institution* (remembered institutions listed); 27 jobs and PSB data kept; its WebView profile deleted at the next start (it was in use) |
| Phone without WebView profiles (forced in Debug) | Pass | `mode=SHARED`: the marker test shows one shared jar, Settings says *keeps one Blackboard session at a time*, the switch dialog warns *You will be signed out of PSB Academy on this phone*, the shared owner follows the active institution |
| Cold start | 535–568 ms (Debug, `am start -W`) | Session check still after the first frame |
| Light and dark themes | Pass | Settings › Institution, Add institution, Choose your institution, Courses; theme restored to *System* |
| Reconnect (PSB) | Pass | Owner signed in again after the Disconnect test: *Connected*; after a force-stop and restart, `stored=true` then `authenticated=true` |

Two defects found and fixed during these tests:

- At a cold start, `ProfileStore.getProfile()` returned null for the Default
  profile until a WebView had loaded it, so a saved PSB session was shown as
  *Not connected*. The check now opens the institution's profile
  (`getOrCreateProfile`); verified: `stored=true`, then `authenticated=true`.
- Institution rows were too long (host and session on several lines): the
  active row now reads *Connected · Tested institution*, the host moved to
  *Edit institution*, other rows read *Not tested · Tap to use*.

Not tested for real: any institution other than PSB Academy (fictitious
institutions only), another identity provider's sign-in and its approval
prompt with a real page, Learn Original, Collaborate regions other than `au`,
a phone whose WebView really lacks profiles (simulated by the Debug switch).

Owner data touched by the tests: one more `recording_1` M4A uploaded to the
owner's *My Drive/Lectra* (the regression test ran to the end) and one more
job in the history; the Blackboard session was signed out by the Disconnect
test and signed in again by the owner; two fictitious institutions remain in Lectra Debug (removable in
Settings).

## 9. Limits

- Only PSB Academy is tested. Other institutions are shown as *Not tested*.
- Collaborate regions other than `au` are blocked until observed.
- Learn Original: session detection only, no course list.
- Panopto, Kaltura, Microsoft Stream: not developed.
- Profiles need a WebView that reports AndroidX WebKit's `MULTI_PROFILE`
  feature (checked at run time; the owner's phone has WebView 159). Other
  WebViews use the one-session fallback.
