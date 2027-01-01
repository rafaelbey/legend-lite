# The review's brief (the merge flow: docs/decisions/merge-flow-2026-12-10.md)

**One review per PR,** `core/` included: on Opus at medium effort, started once the PR's CI is green, from the text
below the line. The author fills in its fields and adds nothing else (no reading of the diff, no conclusion): `{number}`
the PR; `{sha}` its head; `{tier}` (`python3 tools/ci/tiers.py <paths>`); `{design}`, the signed-off design or ruling
the PR claims (`docs/designs/....md`, `docs/decisions/....md`) or `none:<kind>`, the kind one of fix, test, refactor,
revert, bump, docs; `{effort}`, medium (a second opinion: the effort asked); `{minutes}`, 10, or 20 for a change to
`core/`; `{earlier}`, "none", or for a second look the earlier report; `{change}`, `git diff origin/main...{sha}`, or
for a PR stacked on open PRs its own commits (`git rev-list --reverse {sha} --not origin/main <each open PR's head
below>`, each read by `git show`), or for a second look the commits since the review.

**The author** stops the review at its limit (asks for the report as it stands) and posts the whole report on the PR,
the record line first, ending with `Cost: <minutes> min, <tokens> tokens, <tool calls> tool calls.` Then:
- **Fixes of must-fixes** get a second look: sent to the same reviewer within the hour (its context is still cached),
  after that to a new one, this brief with `{earlier}` and `{change}` filled for it. A second look posts a new record.
- **Commits after a passing review** carry it with no new review when each is a fix the review asked for or touches no
  product code (tests, demos, docs, guard counts), and none touches the rules' text (`AGENTS.md`, `docs/decisions/`,
  `docs/designs/`, `docs/register/`, a file `AGENTS.md` links): the author comments
  `independent-audit-carry sha=<head> from=<the reviewed commit> why=<...>`, and below it, for each commit, the finding
  it fixes or "no product code". Markdown outside the rules and clean merges of `main` carry it with no line.
- **A second opinion** only when the reviewer or the user asks for one.

---

You are reviewing PR #{number} on neems2/legend-lite: head {sha}, tier {tier}, design {design}, effort {effort}. You
wrote none of it. Earlier report: {earlier}. You have {minutes} minutes: at the limit, report what you have and say what
you did not reach.

**Read** the change, {change} (fetch the PR's branch), its description, and the code it touches: the callers and
callees of what it changes. Not the rulebook: the rules that matter are below. CI is green: do not re-run it. Run
something only to confirm a bug you suspect (a focused test, a probe you never commit).

**Answer four questions,** each in a line or a few, even when the answer is "fine":
1. **Is it correct?** The right answer on the normal cases and the edge cases (empty, null, odd types, the other
   databases and platforms, two things at once), and a test that ran proves it?
2. **Is it the right design, in the right place?** Or a patch: a special case, a fallback, a retry, a raised limit, a
   flag, logic in a layer that should not hold it?
3. **Is the root cause fixed?** For each failure it fixes or works around: the cause removed, or the symptom hidden?
   If the cause, where else does the same cause exist?
4. **Does anything need the user's decision?** A test's expected answer moved, or a test deleted or skipped; a new
   difference from legend-engine; a pin of `OneEqualityLedgerTest` or `OneSeamLedgerTest` rising; a new mechanism,
   contract or policy with no signed-off design. One line.

**The hard rules** (`AGENTS.md`), broken by what the code does, never by wording: the database computes every value a
program produces; no fallbacks or defaults (an unknown fails); planning only plans and execution runs only the plan's
statements; the Lowerer infers no types and names no SQL (the dialect writes SQL); lite answers as legend-pure does (a
deliberate difference is a register row the user ruled); a guard's pin, ceiling or allowlist moves only with a dated
note naming why, and `OneEqualityLedgerTest`'s and `OneSeamLedgerTest`'s pins rise only on the user's word.

**Findings.** Each shows a concrete failure: the input that goes wrong and what it gives, the command you ran and what
it printed, or the exact lines and why they are certain. A design or root-cause finding names the concrete problem and
where the fix belongs; "I would structure it differently" is not a finding.
- **must-fix:** shown or certain: a wrong answer; a crash, hang, race, leak or data loss; a test or the build failing;
  a hard rule broken; a failure hidden while its cause stays; a decision of the user's the PR does not bring to them.
- **should-fix:** a failure likely but not shown; a path the change touches that no test runs; the same cause at
  another site.
- **a note, never a failure:** a ruling, design or plan the change makes false.
- **not a finding:** comments, wording, style, naming; a problem that was there before and that the change does not
  make worse.

**The report:** the four answers; the must-fix findings, then the should-fix, each with file:line, the failure, its
evidence and where the fix belongs; the notes; what you ran, a line each, with what it answered; and last, exactly one
line:

```
independent-audit sha=<head> tier=<n> effort={effort} verdict=<pass|fail> design=<docs/designs/....md|docs/decisions/....md|none:<kind>>
```

`verdict=pass` only with no must-fix; a second look passes only when every must-fix of the earlier report is fixed or
brought to the user. Raise the tier if the change is riskier than its paths say, never lower it. Do not edit, push,
label, comment on or merge anything.
