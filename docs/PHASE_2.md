# Phase 2 — Blackboard authentication and integrated navigation

## Scope and result

Phase 2 adds the Internet permission, a hardened Android WebView, Microsoft
SSO/MFA through the official pages, local session persistence, session status,
course browsing, explicit disconnection, and ephemeral handling of valid
Collaborate links. It does not download media or captions.

## Security decisions

- Top-level navigation is HTTPS-only and restricted to exact reviewed
  Blackboard Learn, Collaborate, and Microsoft authentication hosts.
- TLS errors are cancelled. Safe Browsing remains enabled. Cleartext traffic,
  local file/content access, mixed content, file pickers, geolocation, media
  permissions, and unreviewed popup windows are denied. A user-initiated
  Collaborate "Watch now" popup is accepted only after exact-host HTTPS
  validation and is moved into the existing WebView.
- JavaScript and DOM storage are enabled because Blackboard requires them.
- First- and third-party cookies are accepted for the institutional SSO journey,
  flushed to Android's app-private WebView profile, and never read or exported
  by Lectra.
- No JavaScript bridge or injected authentication script exists.
- Collaborate `authToken` values are held only in a private, one-use in-memory
  object. They are never shown, logged, persisted, or included in saved state.
- WebView remote debugging is enabled only in debuggable builds and remains
  disabled in release builds.

## Authenticated-state evidence

Lectra does not infer authentication from the presence of cookies. A completed
page on the reviewed institution host is considered authenticated only when its
path is a Blackboard Ultra route (`/ultra` or `/ultra/...`). The public root
login page is reported as signed out. HTTP 401/403 responses are reported as an
expired session, and Microsoft navigation is reported as authentication in
progress.

## WebView layout correction

Blackboard Ultra sizes its main content with viewport units. A WebView created
directly by Compose `AndroidView` initially used native `WRAP_CONTENT` layout
parameters: DevTools showed a 654 px visual viewport but `100vh`, `html`,
`body`, and `#site-wrap` all resolved to 0 px. The result was a grey page with
only Blackboard's floating help control visible.

The WebView is now a `MATCH_PARENT` child of a `FrameLayout` whose bounds are
owned by Compose, and initial navigation waits for a non-zero layout. This gives
Blackboard a real viewport without allowing the platform view to cover Lectra's
native top bar.

## Real-device validation

Validated on the USB-connected Android phone on 2026-11-25:

| Check | Result |
|---|---|
| Microsoft SSO and MFA in the official pages | Pass |
| Blackboard Ultra Courses and institution pages | Pass |
| Collaborate recordings list and user-initiated Watch now navigation | Pass |
| Session after Activity recreation/configuration changes | Pass |
| Session after `am force-stop` and process restart | Pass |
| Session after repeated `adb install -r` debug upgrades | Pass |
| Explicit disconnect clears WebView cookies and WebStorage | Pass |
| Subsequent visit returns to Blackboard sign-in | Pass |
| Reconnection through Microsoft MFA | Pass |
| Authenticated state after an Ultra route | Pass |
| Public Blackboard root not accepted as authenticated | Pass |
| DOM viewport after layout correction | Pass (654 px, not 0 px) |
| Unit tests, Android lint, and debug build | Pass |
| Fatal WebView, TLS, or renderer errors in sanitized Logcat | None observed |

CI run 45547521002 produced signed release build 7. Its signature was verified
by `apksigner`, it installed over the existing stable package with `adb
install -r`, and it launched successfully. A subsequent signed update validates
the popup correction without replacing the established signing identity.
