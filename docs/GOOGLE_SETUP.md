# Google Cloud setup for Google Drive (Phase 6)

Lectra uploads to Google Drive with Google Identity Services
(`AuthorizationClient`, Google Play services) and the Drive REST API v3. It
requests **only** the `https://www.googleapis.com/auth/drive.file` scope: it
can see and change the files and folders it created, and the folders the user
picks in the Drive Picker, nothing else.

No secret is stored in the app or in the repository. Android OAuth clients
are matched by package name and signing-certificate SHA-1, which are public.
There is no client secret, no API key and no `google-services.json`.

## One-time setup in Google Cloud Console (owner)

1. **Project**: <https://console.cloud.google.com> → *Select a project* →
   *New project* → name `Lectra` → *Create*, then select it.
2. **APIs**: *APIs & Services* → *Library* → enable **Google Drive API** and
   **Google Picker API** (Google's Android Picker guide asks for the Picker
   API; no API key or app ID is needed on Android).
3. **Consent screen** (*Google Auth Platform*):
   - *Branding*: app name `Lectra`, user support email, developer contact.
   - *Audience*: **External**, publishing status **Testing**; under *Test
     users*, add every Google account that will connect to Lectra.
   - *Data access*: add the scope `.../auth/drive.file` only.
4. **OAuth clients** (*Google Auth Platform* → *Clients* → *Create client* →
   type **Android**), one per installed app identity:

| Client name | Package name | SHA-1 of the signing certificate |
|---|---|---|
| Lectra Debug (PC) | `com.lectra.app.debug` | `8C:97:9F:B8:25:3B:4D:C5:A0:17:4B:93:9B:E5:9E:A1:E2:78:5C:04` (debug keystore of the development PC) |
| Lectra Release | `com.lectra.app` | `44:E3:B0:6D:70:9A:7E:C5:8A:A4:91:B7:9F:17:BD:6C:AF:4A:81:1E` (stable release key, printed by CI) |

The release SHA-1 is printed in every CI run summary ("Release signing
certificate"). If the release key ever changes, update the client.

## Which builds can connect

| Build | Google Drive |
|---|---|
| Release APK (CI, stable key) | Works |
| Debug APK installed from the development PC | Works (PC debug keystore) |
| Debug APK built by CI | **Does not work**: CI debug builds use a new temporary key each time, so no OAuth client can match it |

## Notes

- In **Testing** status Google may expire the grant after about 7 days; Lectra
  then shows *Authentication required* and the user reconnects from Settings
  or Downloads. Publishing the app (verification) is not needed for personal
  use.
- Disconnecting an account in Lectra calls `revokeAccess`, which removes all
  of Lectra's access for that account (Google revokes every scope of the app
  for that user, not only `drive.file`). Switching account never revokes the
  other accounts.
- Lectra never asks for a Google password: account choice and consent happen
  in Google Play services' own screens.

## v1.0.0 distribution readiness (assessed 17 December 2026)

What is verified and what is not:

| Item | State |
|---|---|
| Scope | `drive.file` only (non-sensitive). No restricted scope, so no CASA security assessment applies |
| Android client for `com.lectra.app` | Bound to the stable release key (SHA-1 above). Any copy of the signed release APK, on any phone, matches it. No client secret exists |
| Consent screen publishing status | **Testing** according to this document and the last owner setup. Not re-checked in the console during the final review (no console access): the owner confirms it |
| Who can connect Drive today | Only Google accounts listed as **test users** (Google caps the list at 100). Their grants can expire after about 7 days; Lectra then shows *Authentication required* and the student reconnects |
| Other students today | Lectra works fully **without** Google Drive (phone storage). Drive needs the owner to add their Google account as a test user first |
| Public distribution | **Not ready.** Needs Phase 11: publishing status *In production*, branding (name, logo, support email), a public home page and privacy policy on a domain the owner verifies, and Google's brand verification when Google requires it for the consent screen. Re-check the current Google Auth Platform *Verification center* requirements before switching |
| Google Play | Not used. With Play App Signing a third Android client (Play signing SHA-1) would be needed |

So v1.0.0 is distributable as an APK for phone-only use by anyone, and for
Google Drive use by the owner and registered test users only.

## Letting other students connect Google Drive

### Why other students cannot connect today

Lectra's Google project is in **Testing** status. In Testing, Google lets
only the accounts listed under *Audience › Test users* (at most 100) sign in;
everyone else gets an *access blocked* error on the consent screen. Test
users see a warning that the app is in testing, and their grant can expire
after about 7 days, after which Lectra shows *Authentication required*. None
of this affects students who keep their files on the phone: Drive is
optional.

Nothing in Lectra itself blocks other students. The Android OAuth client is
matched by the package name and the release signing certificate, which every
copy of the signed release APK shares, and `drive.file` is a non-sensitive
scope.

### Option A: a small group now (no Google review)

1. Google Cloud Console › Google Auth Platform › **Audience** › *Test users*
   › **Add users**: the student's Google address.
2. The student installs the signed release APK, then **Settings › Accounts ›
   Connect Google Drive**.
3. Expect the testing warning on the consent screen and a reconnection about
   once a week. Remove test users who no longer need access.

### Option B: any student (production)

1. **Decide the project.** Google asks for separate projects for testing and
   production. Either publish the current project, or create a production
   project with the **Google Drive API** and **Google Picker API** enabled
   and move the *Lectra Release* Android client to it (same package
   `com.lectra.app`, same release SHA-1); keep the debug client in the
   testing project. An Android package and certificate pair can be
   registered in one project only, so delete it from the old project first.
2. **Public pages.** Publish a home page and a privacy policy, for example
   with GitHub Pages once the repository is public, on a domain the owner
   verifies in Google Search Console and lists under *Branding › Authorized
   domains*. The privacy policy must say what Lectra does with Drive data
   (it creates and updates only the files and folders it makes or the student
   picks, on the student's own Drive; no Lectra server) and include Google's
   *Limited Use* statement from the Google API Services User Data Policy.
3. **Branding.** App name *Lectra*, a **dedicated support e-mail** (it is
   shown to every user, so not a personal address), developer contact, home
   page and privacy policy links. A logo is optional; adding one requires
   Google's brand verification.
4. **Data access.** Keep only `.../auth/drive.file`. Being non-sensitive, it
   needs no sensitive-scope or restricted-scope review and no security
   assessment.
5. **Publish.** *Audience* › **Publish app** (Testing → In production). Then
   submit **brand verification** from the *Verification center*; Google
   reviews the name, logo and domains, usually in a few business days. Check
   the current requirements there before submitting, as Google changes them.
6. **Check with a new account.** With a Google account that was never a test
   user: Connect Google Drive, consent, pick a folder, upload a short
   synthetic file, and confirm that Lectra reports it as uploaded only after
   Drive confirms the checksum.

No Lectra code change and no new APK are needed for either option. This is
Phase 11 work in docs/ROADMAP.md and is not started without the owner's
approval.

Google references: [Choose Google Drive API scopes](https://developers.google.com/workspace/drive/api/guides/api-specific-auth),
[authentication policy compliance](https://developers.google.com/identity/verification/authentication-policy-compliance),
[brand verification](https://developers.google.com/identity/verification/authentication-verification).

## Toward a public release (later, not needed for testing)

- `drive.file` is a **non-sensitive** scope: it needs only basic OAuth app
  verification (brand verification), no security assessment.
- Before switching *Audience* to **In production**: app name and logo, a
  public home page and privacy policy on a domain the owner controls
  (verified in Search Console and listed as an authorized domain), support
  email. Google then reviews the branding (typically a few business days).
- If Lectra is distributed through Google Play with Play App Signing, Google
  re-signs the APK: add a third Android client with the **Play app signing**
  SHA-1 shown in Play Console (same package `com.lectra.app`).
- Each user's files go to their own Drive and count against their own
  storage, not the developer's.

## Costs and quotas

- The Drive API, the Picker API and Google Identity Services are free for
  standard use; no billing account is needed for this project.
- Default Drive API quotas are per Cloud project and per user per minute
  (see *APIs & Services* → *Google Drive API* → *Quotas*). Lectra makes a few
  requests per file plus one per 8 MiB chunk, far below them. Rate-limit
  answers (403 rate limit, 429) are retried with backoff.
- Google has announced usage tiers with daily no-charge allowances for
  Workspace APIs; check the current Drive quota page before a large public
  release.
