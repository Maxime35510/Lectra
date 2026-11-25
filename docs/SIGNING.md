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

## Android developer verification

Google enforces developer verification in Singapore for installs from
participating app stores, and announced direct sideloading for 2027. A free
limited-distribution (student/hobbyist) account exists. Registration will be
done only when it becomes necessary to install Lectra.
