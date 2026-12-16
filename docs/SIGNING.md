# APK signing (Phase 1.5)

## Why it matters

Android installs an update over an existing app only if both APKs are signed
with the **same key**. Google OAuth (Phase 6) also identifies the Android app
by its package name (`com.lectra.app`) **plus the SHA-1 fingerprint of its
signing certificate**. A stable key is therefore needed before:

- keeping the Blackboard session across app updates (Phase 2), and
- registering the Android OAuth client for Google Drive (Phase 6).

## Build identities

| Build | Application ID | Label | Signed with |
|---|---|---|---|
| Release | `com.lectra.app` | Lectra | Stable Lectra key (GitHub Secrets) |
| Debug | `com.lectra.app.debug` | Lectra Debug | Throwaway key, different on every CI run |

The two can be installed side by side. Only the release build is meant for
daily use once signing is configured.

## How CI uses the key

The key is supplied **only** through GitHub Secrets. Nothing secret is stored
in the repository, printed in logs or kept after the job.

| Name | Kind | Content |
|---|---|---|
| `LECTRA_KEYSTORE_BASE64` | Secret | The PKCS#12 keystore file, base64-encoded |
| `LECTRA_KEYSTORE_PASSWORD` | Secret | Keystore password |
| `LECTRA_KEY_ALIAS` | Secret | `lectra` |
| `LECTRA_KEY_PASSWORD` | Secret | Same value as the keystore password (PKCS#12 uses one password) |
| `LECTRA_RELEASE_CERT_SHA256` | Variable (not secret) | Certificate SHA-256 fingerprint, used to pin the key |

When all four secrets exist, the workflow builds `lectra-…-release.apk`,
prints the certificate fingerprints in the run summary, and, if the variable
is set, **fails** if the APK was signed with any other key. If only some
secrets exist, the build fails with an explanatory error. If none exist, only
the debug APK is built.

## Procedure on the phone (Termux)

The key is created **on the owner's phone**, so the private key never passes
through a chat, a cloud development container or a CI log. Passwords are
typed into hidden prompts and kept in a password manager. No secret ever goes
into the conversation with the AI assistant.

### 0. Prepare

- Install **Termux** from F-Droid (`https://f-droid.org/packages/com.termux/`)
  or from the Termux GitHub releases. Avoid outdated copies from other sources.
- In a password manager, create an entry "Lectra signing key" with a new
  random password of at least 24 characters, **letters and digits only** (this
  avoids shell-escaping problems).

### 1. Install the tools

```sh
pkg update && pkg upgrade -y
pkg install -y openjdk-21 gh
mkdir -p ~/lectra-signing && cd ~/lectra-signing
```

### 2. Enter the password once (hidden input)

```sh
read -rs -p "Keystore password: " KSPW; echo
read -rs -p "Repeat password: " KSPW2; echo
[ "$KSPW" = "$KSPW2" ] && echo "OK: passwords match" || echo "ERROR: passwords differ"
unset KSPW2; export KSPW
```

`read -s` does not echo what is typed, and the value is not saved in the shell
history. It lives only in this Termux session.

### 3. Create the key

```sh
keytool -genkeypair -v -keystore lectra-release.jks -storetype PKCS12 \
  -alias lectra -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=Lectra" -storepass:env KSPW -keypass:env KSPW
```

`CN=Lectra` is the only identity in the certificate; no personal data is
needed.

### 4. Show the fingerprints (public information)

```sh
keytool -list -v -keystore lectra-release.jks -alias lectra -storepass:env KSPW \
  | grep -E "SHA1:|SHA256:"
```

Keep this output: SHA-256 pins the key in CI, and SHA-1 will be needed for
Google OAuth in Phase 6. Fingerprints are not secret.

### 5. Sign in to GitHub from Termux

```sh
gh auth login --hostname github.com --git-protocol https --web
```

`gh` shows a one-time code. Open `https://github.com/login/device` in the
phone's browser, enter the code and authorize **GitHub CLI**.

### 6. Store the secrets and the pin

```sh
R=Maxime35510/Lectra
base64 -w 0 lectra-release.jks | gh secret set LECTRA_KEYSTORE_BASE64 --repo "$R"
printf '%s' "$KSPW" | gh secret set LECTRA_KEYSTORE_PASSWORD --repo "$R"
printf '%s' "$KSPW" | gh secret set LECTRA_KEY_PASSWORD --repo "$R"
gh secret set LECTRA_KEY_ALIAS --repo "$R" --body lectra
gh variable set LECTRA_RELEASE_CERT_SHA256 --repo "$R" --body "$(keytool -list -v \
  -keystore lectra-release.jks -alias lectra -storepass:env KSPW \
  | grep -m1 'SHA256:' | awk '{print $2}')"
gh secret list --repo "$R"
gh variable list --repo "$R"
```

Values are piped directly into `gh`. They are never displayed, never placed on
the clipboard and never written to a file. `gh secret list` shows names only.

### 7. Back up the keystore (essential)

**If the keystore or its password is lost, the app can never be updated
again with the same identity.** Reinstalling and redoing the Google OAuth
registration would be required.

```sh
termux-setup-storage            # allow Termux to see shared storage, once
cp lectra-release.jks ~/storage/downloads/lectra-release.jks
```

Then move `Downloads/lectra-release.jks` to a private place, for example a
password-manager attachment or a private Google Drive folder. The file is
encrypted by its password. Delete the copy from `Downloads` afterwards. Keep
the password **only** in the password manager, never next to the file.

### 8. Clean up

```sh
unset KSPW
gh auth logout --hostname github.com
```

Optionally also revoke "GitHub CLI" under GitHub › Settings › Applications ›
Authorized OAuth Apps. Keep `~/lectra-signing/lectra-release.jks` in Termux
or delete it once the backup is verified. Uninstalling Termux deletes its
files.

## Verification (Phase 1.5 acceptance criteria)

1. `gh secret list` shows the four `LECTRA_*` secrets, and `gh variable list`
   shows `LECTRA_RELEASE_CERT_SHA256`.
2. GitHub › Actions › Android build › **Run workflow** with *Publish the APK as
   a GitHub prerelease* ticked succeeds. The run summary shows the release
   certificate, with no "not pinned" warning, and its SHA-256 equals the
   value from step 4.
3. Uninstall the old Phase 1 "Lectra" build (it was a debug build signed with a
   throwaway key under `com.lectra.app`). Install `lectra-…-release.apk`.
   Settings shows "Version 0.1.0 (build N)".
4. Run the workflow again. Install the new release APK **without
   uninstalling**: Android offers **Update**, the app opens, and Settings shows
   the higher build number.

CI sets the Android `versionCode` to the workflow run number plus 1000
(`.github/workflows/android.yml`, *Read version*). The offset keeps every
build of this repository above the builds of the private development
repository, whose run numbers reached about 100, so updates install over
them without uninstalling.

## Phase 1.5 validation result

**Completed on 2026-11-25 on the owner's HONOR 600 Pro (Android 17 / API 37).**

| Check | Result | Evidence |
|---|---|---|
| Four signing secrets configured | Pass | GitHub lists `LECTRA_KEYSTORE_BASE64`, `LECTRA_KEYSTORE_PASSWORD`, `LECTRA_KEY_ALIAS` and `LECTRA_KEY_PASSWORD`; secret values were never read. |
| Certificate pin configured | Pass | `LECTRA_RELEASE_CERT_SHA256` matches the release certificate SHA-256 fingerprint. |
| First signed release | Pass | GitHub Actions run `45540926274` produced version code 4 and published prerelease `v0.1.0-build.4`. |
| APK checksum | Pass | The downloaded build 4 release APK matched the workflow's `SHA256SUMS.txt` (`2bff5ed50fba23641d9c2de14eaba9e06229cc047e902e34fff24625f7d9adb8`). |
| APK signature | Pass | `apksigner` verified one RSA 4096-bit signer, subject `CN=Lectra`, using APK Signature Scheme v2. SHA-256: `10:51:BD:63:95:D8:57:F2:7C:4E:07:5B:52:BD:71:DF:C6:06:58:2D:ED:8D:7B:12:FC:FF:43:7A:C9:B5:86:A6`. |
| Migration from the Phase 1 debug-signed app | Pass | The old `com.lectra.app` certificate differed, so the owner explicitly approved its one-time uninstall. Build 4 then installed successfully through ADB. |
| First launch | Pass | `com.lectra.app/.MainActivity` became the top resumed activity, the main screen rendered correctly, and Logcat contained no fatal exception. |
| Second signed release | Pass | GitHub Actions run `45541885201` produced version code 5 and published prerelease `v0.1.0-build.5`. |
| Signed update without uninstall | Pass | `adb install -r` updated version code 4 to 5 successfully. The app data directory remained `/data/user/0/com.lectra.app`, and `firstInstallTime` remained `2026-11-25 11:41:44`; only `lastUpdateTime` changed. |
| Local-data preservation | Pass, within Phase 1 scope | Android retained the same application data container. Phase 1 does not yet persist lecture selections or processing jobs, so there was no user-created persistent record to compare. |
| Collaborate synthetic-token handling | Pass | `LectureLinkTest` and `MainViewModelTest` ran 41 tests with zero failures. They verify accepted `au.bbcollab.com` playback links, immediate removal of synthetic access tokens from parsed links and UI state, and rejection of unapproved hosts, regions, schemes and paths. |

The stable signing identity is now established. Future release builds must keep
using this keystore and certificate. Phase 2 requires explicit product-owner
approval before implementation starts.

## Android developer verification

Google enforces developer verification in Singapore for installs from
participating app stores, and announced direct sideloading for 2027. A free
limited-distribution (student/hobbyist) account exists. Registration will be
done only when it becomes necessary to install Lectra.
