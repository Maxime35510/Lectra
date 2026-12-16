# Publication checklist (privacy review, 17 December 2026)

The repository stays **private** until the owner approves publication. This
review looked for personal information, account identifiers, credentials and
private university content in the tracked files, the whole Git history (all
refs, every blob and commit message), the screenshots, the pull requests and
the release artifacts. It names categories, not the values found.

The only personal information meant to be public: the *Made by Lou-Ming*
credit and the owner's GitHub and LinkedIn links (README, Settings › About).

## Results

| Area | Result |
|---|---|
| Credentials, cookies, tokens, keystores, OAuth secrets | None, in the tree or in history. gitleaks matches are synthetic test fixtures only |
| Lecture recordings, transcripts, timetable PDFs, real course or recording IDs, student ID, phone serial | None, in the tree or in history |
| Screenshots | Synthetic only: generated lecture, fictitious timetable, no account connected; status bar cropped |
| Signed APKs (v1.0.0 candidate) | No personal data. Contains the intended LinkedIn link and a generic speech-model vocabulary prompt |
| Current tree | Cleaned in this review: real module codes and names, cohort and programme codes, a classroom name and a personal account name replaced by fictitious or neutral wording; the owner's expected timetable results moved out of Git (`.local/`, ignored) |
| Git history | Contained personal information (below); removed by the rewrite described in *Cleanup carried out* |
| Pull request texts (#6, #11) | Mention real module names or codes |
| GitHub Releases | Three obsolete `v0.1.0` prereleases (builds 2, 4, 5) from the first day |

### Personal information found in the original history (removed here)

1. **Commit author e-mail.** Most commits were authored with a personal
   e-mail address; the others use GitHub's `noreply` address.
2. **Personal account handles** (two Google account names and a personal
   assistant name) in earlier revisions of the phase documents and product
   vision.
3. **Private study details** in earlier revisions of code comments, tests and
   documents: real module codes and names, cohort and programme codes, a
   classroom, class times and the owner's timetable counts.

A `.mailmap` only changes how names are displayed; the objects keep the
original data. Only a history rewrite removes it.

## Cleanup carried out (17 December 2026, owner's approval)

The owner approved the rewritten-history option (not a single snapshot).

| Step | Result |
|---|---|
| Development repository | Renamed `Lectra-dev`, kept **private** with its complete original history, pull requests, CI runs, artifacts and old prereleases |
| History rewrite | A fresh clone of the merged default branch only (65 commits, all kept), rewritten with `git filter-repo`: author and committer addresses mapped to the owner's GitHub `noreply` address; account handles, the programme, module codes and names, cohort codes, a classroom and enrolment statements replaced with fictitious or neutral text in every file revision and commit message. The replacement list is kept outside every repository |
| Comparison | The rewritten final tree differs from the original merged tree only in four wording changes (CLAUDE.md, PRODUCT_VISION.md, ROADMAP.md, this file); all code is identical |
| Rescan | Every blob, commit message and author/committer field: no personal e-mail, no account handle, no real module, cohort, programme or room; gitleaks finds only the 8 synthetic test fixtures; all screenshots synthetic |
| New repository | `Lectra`, **private**, default branch `main`, no tags, no pull requests, no CI artifacts and no releases transferred |
| Kept identities | Package `com.lectra.app`, the same release signing certificate (`1051bd63…b586a6`), the *Made by Lou-Ming* credit and the GitHub and LinkedIn links |
| Build numbers | CI `versionCode` = run number + 1000 (docs/SIGNING.md) |

PSB Academy stays the reference tested institution. Statements that Lectra
was built for the owner's own enrolment were reworded to "for PSB Academy
students"; the documents still describe tests on a real PSB student account
without naming its programme, modules or timetable.

## Before making the repository public (owner)

1. Settings › Emails: tick **Keep my email addresses private** and **Block
   command line pushes that expose my email**; use the `noreply` address in
   `git config user.email` for every future commit.
2. Add the release signing secrets to the new repository (docs/SIGNING.md §6).
3. Review the repository on GitHub, then change its visibility.

## Website (prepared 17 December 2026)

| Item | State |
|------|-------|
| Repository | `Maxime35510/Maxime35510.github.io`, **public** (owner's approval, 17 December 2026); two commits, author and committer the noreply address, history and image metadata rescanned clean; plain HTML and CSS, no JavaScript, no external requests |
| Pages | `index.html` (redirect), `lectra/index.html`, `lectra/privacy.html`, `lectra/terms.html` |
| Content | synthetic screenshots from `docs/screenshots/` (WebP); only the *Made by Lou-Ming* credit and the GitHub and LinkedIn links; scanned for e-mail addresses, handles, module and cohort strings: none |
| Privacy policy | written from the code: no server, no analytics, on-device transcription, `drive.file` only, tokens kept by Google Play services, stored account e-mail, name and folder IDs, revocation, Hugging Face model download, Safe Browsing, Limited Use and AI/ML statements |
| Download button | links the v1.0.0 APK on the GitHub release (enabled at the release, 17 December 2026) |
| Source link | links `https://github.com/Maxime35510/Lectra` (enabled at the release) |
| Contact | privacy policy and terms name the public support e-mail `malamax35510@gmail.com` |
| Search Console | verification file `google<token>.html` at the site root, kept |
| Publication | GitHub Pages from `main`, folder `/`, HTTPS enforced. Checked from outside: `/lectra/`, `/lectra/privacy.html`, `/lectra/terms.html` answer 200; HTTP redirects to HTTPS; the path is case-sensitive (`/Lectra/` is 404) |
| Google | Search Console and branding steps in [GOOGLE_SETUP.md](GOOGLE_SETUP.md#website-and-domain-verification-prepared-17-december-2026) |

## Final check before publication (17 December 2026)

Owner's approval to publish the sanitized repository, the `v1.0.0` tag and
the signed APK. `Lectra-dev` stays private.

| Area | Result |
|---|---|
| Repository state | Private before the switch; default branch `main` at `0762a07`; one merged pull request; no tag, no release |
| Commit metadata | 69 commits: authors and committers are the owner's `noreply` address, GitHub's merge address and Claude's `noreply`; no personal e-mail |
| Every file revision and commit message | Only synthetic e-mail addresses (`example.*`, test fixtures); no personal account name; module codes only the fictitious ones (901XY, 902XY, 777ZZ, 999XX). The test phone's model name (HONOR 600 Pro) appears, no serial number |
| Branches and tags | `main` only after deleting the merged `fix/privacy-policy-link`; tag `v1.0.0` on `0762a07` |
| Screenshots | 12 PNG files, no text or EXIF metadata chunks; synthetic content (earlier review) |
| CI log (run 6) | Secrets masked; only the public certificate fingerprints printed; no e-mail address |
| CI artifacts | The APKs and lint and test reports of the last runs (kept 14 days) become downloadable by signed-in GitHub users; nothing private in them |
| Published APK | `lectra-1.0.0-build1006-0762a07-release.apk`, SHA-256 `331070f693a5f10c4f1adf3889dc022879ae28c3c426a9d13bb398cfb3123333`; strings scanned: the *Made by Lou-Ming* credit, the GitHub and LinkedIn links, the privacy-policy address and the PSB Academy profile; no e-mail address, no developer path except the CI runner's |
| GitHub Actions | See PROJECT_STATUS.md, *GitHub Actions security* |

Not checked by the agent: the Google Cloud console (owner's report only).

## Remaining notes

- The obsolete `v0.1.0` prereleases stay in the private `Lectra-dev` only.
- The default speech-model prompt names general subject areas (programming,
  cyber security); harmless, kept unless the owner prefers otherwise.
