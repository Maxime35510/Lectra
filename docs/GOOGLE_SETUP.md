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
   **Google Picker API**.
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
