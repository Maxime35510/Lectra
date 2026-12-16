# Lectra v1.0.0 — release notes

*From lectures to knowledge.* The first complete version of Lectra, the
student companion for Blackboard, built PSB-first.

Status: **stable, released on 17 December 2026**
([GitHub release](https://github.com/Maxime35510/Lectra/releases/tag/v1.0.0)). The published APK was built and signed by CI from
commit `0762a07`, which the `v1.0.0` tag points at.

## Highlights

- **Recordings to revision material.** Browse your Blackboard modules and
  their Collaborate recordings, watch them in Collaborate's own player, and
  queue authorized recordings for a timestamped transcript, audio (M4A) and
  video (MP4).
- **On-device transcription.** whisper.cpp runs on the phone (about 11× real
  time on a recent flagship); nothing is sent to a transcription service.
- **Your storage.** Save to the phone, your own Google Drive, or both. A phone
  copy is deleted only after Drive confirms the same size and checksum.
- **Classes.** Import your PSB PDF timetable, see the next class, get
  reminders, join through the linked Blackboard module, and follow new
  recordings, results and timetable changes in the Notification centre.
- **Responsible by design.** Downloads only through Collaborate's own
  download option or PSB Academy's personal-revision authorization; DRM and
  segmented streams refused; Responsible Use Agreement on first launch.

## Changes since the previous release (0.1.0, build 87)

- Join class and Notification Center (Lectra v1 scope, PR #12).
- Security hardening from the final review: mandatory Drive MD5 and size
  verification before any local deletion; Blackboard account verification
  before each recording acquisition; HTTPS allowlist also enforced on
  main-frame POST navigations; processing notification actions moved to a
  private entry point; stricter validation of shared files; Whisper built for
  the baseline Armv8-A ABI; upstream whisper.cpp licence shipped in the APK.
- **Fix:** Courses and background checks now read every page of
  Collaborate's recordings list (it shows ten per page), and opening or
  downloading a recording finds it on any page. Before, only the ten newest
  recordings of a module were visible, and older queued recordings failed
  after a 90-second wait.
- **Fix:** New lecture shows an output a file cannot provide (for example
  video for an audio file) as unavailable instead of ticked with an error,
  and the saved choice is no longer changed by it.
- **Fix:** a recording's *Open in player* and *Use on Home* buttons wrap as
  whole buttons on narrow screens instead of breaking a label in two.
- A clearer message when Collaborate's player does not open a recording in
  time.
- *Settings › About › Privacy policy* opens the online privacy policy.

## Requirements

Android 10 or newer, 64-bit ARM. About 60 MB for the speech model,
downloaded once after confirmation.

## Known limitations

- Google Drive is optional. Lectra's Google OAuth app is *In production*
  (`drive.file` only), but Google's brand verification is still pending: the
  consent screen may show Lectra as unverified or without its name and logo
  until Google approves it. Drive has not yet been tested with an account
  that was never a test user. Phone-only use is not affected.
- Tested with one real PSB Academy account. Not verified in this release: a
  second real account, a recording whose Collaborate download option is on,
  joining a live class.
- English speech model only (`base.en`).
- No Google Play distribution and no automatic update check.

## Verification

- APK: `lectra-1.0.0-build1006-0762a07-release.apk` (package `com.lectra.app`, version 1.0.0, versionCode 1006).
- APK SHA-256: `331070f693a5f10c4f1adf3889dc022879ae28c3c426a9d13bb398cfb3123333`, also in `SHA256SUMS.txt` published with it.
- Signed with the stable Lectra key; certificate SHA-256
  `1051bd6395d857f27c4e075b52bd71dfc606582ded8d7b12fcff437ac9b586a6`.
- Evidence and test results: [FINAL_ENGINEERING_AUDIT.md](FINAL_ENGINEERING_AUDIT.md).

Support: malamax35510@gmail.com.

Built with Claude Code, OpenAI Codex and ChatGPT under the owner's direction.
