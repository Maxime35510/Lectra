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
