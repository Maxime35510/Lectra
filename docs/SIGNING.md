# APK signing

## Why it matters

Android only installs an update over an existing app if both APKs are signed
with the **same key**. Google OAuth (Phase 6) also identifies the Android app
by its package name (`com.lectra.app`) **plus the SHA-1 fingerprint of the
signing certificate**. A stable key is therefore required before:

- keeping data across updates (for example a Blackboard session, Phase 2 onward), and
- registering the Android OAuth client for Google Drive (Phase 6).

## Phase 1: temporary debug signing

The CI builds a **debug APK** signed with the Android Gradle Plugin's
auto-generated debug key. GitHub Actions runners are ephemeral, so that key
is **different on every build**. Consequences:

- Uninstall the previous Lectra before installing a new debug build.
- Debug builds cannot be used for Google OAuth.

No key of any kind is stored in the repository.

## Later: stable release signing (not configured yet)

The build already supports a release key that is supplied **only** through
four GitHub Secrets. When they are absent (the current situation), the
workflow simply skips the signed release build.

| GitHub Secret | Content |
|---|---|
| `LECTRA_KEYSTORE_BASE64` | The keystore file, base64-encoded |
| `LECTRA_KEYSTORE_PASSWORD` | Keystore password |
| `LECTRA_KEY_ALIAS` | Key alias, for example `lectra` |
| `LECTRA_KEY_PASSWORD` | Key password |

### Planned procedure (phone only; do it when the owner decides)

The key must be created **on the owner's phone** so the private key never
passes through a chat, a cloud development container or a CI log.

1. Install **Termux** from F-Droid or its GitHub releases.
2. In Termux:
   ```sh
   pkg install openjdk-17
   keytool -genkeypair -v -keystore lectra-release.jks -alias lectra \
     -keyalg RSA -keysize 4096 -validity 10000
   base64 -w 0 lectra-release.jks > lectra-release.b64
   ```
   `keytool` asks for the passwords interactively. Use strong ones and store
   them in a password manager.
3. Back up `lectra-release.jks` and its passwords somewhere safe and private
   (for example a password manager's file attachment). **If the key is lost,
   updates and the OAuth registration must be redone, and installed copies
   must be uninstalled.**
4. On GitHub (browser): **Settings › Secrets and variables › Actions › New
   repository secret**, create the four secrets above (copy the content of
   `lectra-release.b64` into `LECTRA_KEYSTORE_BASE64`).
5. Delete `lectra-release.b64` from the phone afterwards.
6. Run the workflow. It then also produces `lectra-…-release.apk`, signed
   with the stable key. The certificate's SHA-1, which Google Cloud needs,
   can be printed with
   `keytool -list -v -keystore lectra-release.jks -alias lectra` in Termux.

Secrets are never shown in logs (GitHub masks them), are not available to pull
requests from forks, and the decoded keystore is deleted at the end of the job.

### Notes

- From the first stable-signed install onward, only stable-signed builds
  can update it. Installing a debug build would require uninstalling first.
- Android developer verification: Google enforces it in Singapore for
  installs from participating app stores, with direct sideloading announced
  for 2027. A free limited-distribution (student/hobbyist) account exists.
  Registration will only be done when it becomes necessary for installing
  Lectra.
