# The comment rule: a short why, never history (2026-12-21)

**Signed off:** the user, 2026-12-21, first: "Honestly we should think about stop writing comments in the code
completely they never hold up"; then, of the rule below as put to them: "Yes I like it".

- **New code:** a comment says only a short why, where the code does not; never history: no dates, PR numbers or "the
  user said". The history is in git, the PRs and `docs/`.
- **Stale comments** the code makes false are deleted, never reworded.
- **Reviews ignore comments:** a comment is never a finding (`tools/ci/AUDIT_BRIEF.md`).
- **A guard's dated notes stay.** A guard's ceiling, pin or allowlist entry moves only with a dated note naming why
  (`AGENTS.md`, "guard files are load-bearing"): those notes are records, not comments.
- **No sweep** of old comments: one goes when the code around it changes and it is stale.

**Why.** Comments drift from the code, and reviews spent rounds on rewording them. In `core/src/main/java` on
2026-12-21, about 91,000 of 392,000 non-blank lines were comments (23%), and about 5,700 of them carried a date, a PR
number or "the user".
