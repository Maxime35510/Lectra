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
| **Git history** | **Still contains personal information** (below) |
| Pull request texts (#6, #11) | Mention real module names or codes |
| GitHub Releases | Three obsolete `v0.1.0` prereleases (builds 2, 4, 5) from the first day |

### Personal information still in Git history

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

## Cleanup strategy (owner's approval required; nothing was rewritten)

**Recommended: publish a new public repository with rewritten history, and
keep this repository private as the archive.**

1. On GitHub: *Settings › Emails*, tick **Keep my email addresses private**
   and **Block command line pushes that expose my email**. Locally, set
   `git config user.email` to the GitHub `noreply` address.
2. In a fresh mirror clone (never in this working copy), run
   [`git filter-repo`](https://github.com/newren/git-filter-repo) with:
   - `--mailmap`: map the personal author address to the `noreply` address;
   - `--replace-text`: a private list (kept outside the repository) of the
     account handles and study details to replace with the same fictitious
     values used in the current tree.
3. Re-run the scans (gitleaks, the identifier scan) on the rewritten clone
   and check that the tree of its last commit is identical to the approved
   commit.
4. Rename this repository (for example `Lectra-dev`, private), create a new
   `Lectra` repository, push only the default branch (renamed `main`) and the
   `v1.0.0` tag. The owner adds the signing secrets to the new repository
   (docs/SIGNING.md) so CI can sign the release there.
5. Publish the release from the new repository's CI; keep it private until
   the owner switches it to public.

Why not rewrite and publish this repository: GitHub keeps every pull
request's commits (`refs/pull/*`), which cannot be rewritten, and its pull
request texts, Actions logs and artifacts would become public with it.

Alternative: a new repository with a **single snapshot commit** of the
approved tree. Simplest and certain, but it drops the visible commit history
that shows how the agents were steered (the documents still record it).

## Decisions for the owner

- History: rewritten history in a new repository (recommended), single
  snapshot, or keep everything private.
- The documents (CLAUDE.md, PRODUCT_VISION.md) say Lectra was built for the
  owner's own use at PSB Academy: part of the portfolio story, but it
  states the owner's institution. Keep or neutralise.
- The obsolete `v0.1.0` prereleases: delete before publication.
- The default speech-model prompt names general subject areas (programming,
  cyber security); harmless, kept unless the owner prefers otherwise.
