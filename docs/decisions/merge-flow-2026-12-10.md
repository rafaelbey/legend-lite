# The merge flow: agents land audited green PRs; the user signs designs off and rules on escalations (2026-12-10)

**Signed off:** the user, 2026-12-10: "Let's wrap at least the first 3 on merge flow now?"

The user, 2026-12-10: "mostly take me out of the merge flow - and make the rule that green PRs can only be merged if
have an independent audit and change maybe from Xhigh to whatever the effort appropriate is for the PR is"; "each piece
of work that needs it has a design doc signed off before the work starts maybe - and then if something serious comes up
in implementation or in audit then flags to me"; "revert on red is first try to roll forward if we think simple fix but
only if simple, if not revert"; "guard some if not all of our docs like agents.md with a review"; "make sure design doc
and audits have real mechanisms to enforce instead of vibes / hope / trust"; "Only idea I would change is that bug
refactor def needs a design" (a big refactor); on approvals at 0, "other contributors don't need any approval from me?
Seems not ideal"; and, of cutting this ruling to one page, "Yes".

## 1. Designs first

Needed for a new mechanism or contract, a change to what the product means, a new difference from upstream, CI or
landing policy, a change to a ruling, or a big refactor (across packages, modules or layers, or of many files) that no
signed-off design describes. Not needed for a bug fix, a test, a small refactor, a revert, a version bump with proof,
or a doc that records what is true. A design is one page in `docs/designs/` (its README says what it holds); a ruling
is its own design. Either is signed off only by the line `**Signed off:** the user, <date>: "<their words>"`. A PR that
adds or amends a design or a ruling lands on the user's word.

## 2. Escalations

An agent never merges, and tells the user, when: what a test expects changes (the values, rows or error; not its SQL
text, a pin going down or a revert) or a test is deleted or skipped; a new difference from upstream appears; a pin of
`OneEqualityLedgerTest` or `OneSeamLedgerTest` would rise, or a test would join a known-red suite; the work drifts from
its design; the author disputes an audit's must-fix; a third audit round is needed; the change is irreversible or
costly.

## 3. Merging

An agent marks its own PR ready and merges it when: (1) `gates green` holds through the merge queue; (2) an independent
audit at the PR's tier passed for the exact head commit, its record line on the PR; (3) its design is signed off, or
the auditor confirmed it needs none; (4) no escalation is open. Someone else's PR needs the same four and the user's
approving review of its head. Agents never approve a PR. A direct push to `main` is on the user's word alone (`pushing-to-main.md`).

## 4. Audits sized by risk

| Tier | Paths | Audit effort |
|---|---|---|
| 2 | `core/`; the build and CI (the root's build files, every `*.bzl`, `.github/`, `gates/`, `tools/`, `third_party/`); the guards (the ArchUnit, ledger, census, ratchet and system guard tests and their lists); the rules (`AGENTS.md`, `docs/decisions/`, `docs/register/`, `docs/designs/`, and every file `AGENTS.md` links) | xhigh, and `run-heavy` once for `core/` and the build |
| 1 | other code | high |
| 0 | other documents | medium |

`tools/ci/tiers.py` holds the exact classes once it lands. The auditor may raise a tier, never lower it. Every audit
starts from the fixed brief, `tools/ci/AUDIT_BRIEF.md`, to which the author adds no conclusion. One round, then fixes;
each later commit is re-audited alone, with the earlier reports, and passes only when every earlier must-fix is fixed
or escalated.

## 5. Red on `main`

Whoever's merge or push turned `main` red rolls forward when the fix is simple (a fix PR through the same gates,
within the hour), else reverts at once by a revert PR, the exact `git revert` of that commit, which needs no audit; and
tells the user either way. Every other revert, reset or force push of `main` is the user's.

## 6. Enforcement

Today every merge bypasses `main`'s ruleset (it asks for an approval that an agent, acting on GitHub as the user,
cannot give), so the agent checks section 3 by hand, reading (1) as `gates green` on the PR's head, or none for a PR
the gate skips (only `**/*.md` and the root's `progress*.txt`; a PR changing a Markdown file a test reads,
`docs/DATACUBE_ONE_API_PLAN_2026_10_21.md`, runs the gate by hand). Until the queue is on, PRs each green alone can
still turn `main` red together (section 5). Then, in order:

1. **The enforcing PR**, whose design is this ruling: `tools/ci/tiers.py`; the commit status `independent audit`
   (`.github/workflows/audit.yml`, `tools/ci/audit_gate.py`), success only with a record line for the head from an
   owner or member, its tier and effort high enough and its design signed off (or `none:<kind>`), and, on a PR not
   authored by the user's account, the user's approving review; an exact revert passes without a record; and
   `gate.yml`: `gates green` on every PR, a change the gate used to skip running no test job, and no test job on
   `main` for a commit the queue already tested.
2. **The user's switches:** a new ruleset on `main` that nobody bypasses, requiring `gates green` and `independent
   audit`, the merge queue, and no force push or deletion; and today's ruleset kept as the approval ruleset, its admin
   bypass skipping the approval alone. A direct push then means switching the checks ruleset off for it and on after.

**Limits.** Agents act as the user on GitHub, so this stops a skipped audit or design, never a forged one. The next
steps, each with its own design: the audit run by CI rather than by the author, and an identity of their own for
agents.

## Amended (2026-12-10): the tier table is a floor

`tools/ci/tiers.py` finds section 4's classes by what can be read mechanically: paths, names, an ArchUnit import, the
lists `tools/guards/shrink_only.py` pins, and ledger, ratchet, census, allowlist and baseline files. That is a floor:
a guard it misses (one known only by reading it) is the auditor's to raise, as section 4 already lets it. Four audit
rounds of the enforcing PR each found more guards a pattern misses; the user, asked how to end it, 2026-12-10: "Pick
something that can choose medium high Xhigh as needed".

## Amended (2026-12-11): the PR's author may post their own audit

The user, 2026-12-11, asked "I want contributors to also be able to post their own audits too right?", then, on the
proposal "a record counts if it's posted by an owner or member, or by the PR's own author; your approving review of
the exact commit is still required on a PR by someone outside the organization": "Yes, author's own audit counts".

A record line counts when its comment is by an owner or member of the repository, or by the PR's own author (section
6.1 named owners and members only); everything else in section 3 holds, so a PR not authored by the user's account
still needs the user's approving review of its head. The cause found on the way: the gate never counted a record,
because the user's membership of the `neems2` organization was private and GitHub showed their comments to the
workflow's token as not a member's; the user made it public, and the gate then read them (run 48753981682, attempt 2).

## Amended (2026-12-11): an audit carries forward; the go-ahead is the sign-off; asking the user

**Signed off:** the user, 2026-12-11: "Yes do that". On the narrowing below, to Markdown outside the rules, put to them
by round 2 of the PR's audit (#231): "Agents.md rules def need an audit so let's keep it".

The user, 2026-12-11, on the proposal to fix the merge process so that sessions stop spending hours on re-audits and
questions (an audit carrying forward across Markdown commits and clean merges of `main`, checked by the gate; their
go-ahead on a change as the word for the text that records it; asking once): "Yes do that".

**An audit carries forward.** Section 3's (2) becomes: an independent audit at the PR's tier passed for the head
commit, or for an earlier one with only Markdown commits or clean merges of `main` after it; section 6.1's status is
success for such an earlier record too. Section 4's re-audit holds for everything else after an audit (code, a
workflow, a build file, a merge that resolved a conflict): that diff alone. "Markdown" is Markdown outside the rules,
the author's refinement, which narrows the proposal: Markdown `tools/ci/tiers.py` puts at tier 0, so never `AGENTS.md`,
`docs/decisions/`, `docs/designs/`, `docs/register/` or a file `AGENTS.md` links (the rules' text keeps needing an
audit), nor Markdown a test reads or Markdown under `core/`, the build or CI. A clean merge of `main` is a merge whose
second parent is on `main` and whose tree is git's own merge of its two parents (`git merge-tree --write-tree`). The
gate checks both (`tools/ci/audit_gate.py`): with no record for the head, the nearest earlier commit with one, on the
head's first-parent line, decides as a record for the head would, a failing one included. The audit starts the moment
the change's code is final, in parallel with CI and any measurement, and its findings are fixed in one pass.

**The go-ahead is the sign-off.** Section 1's "a PR that adds or amends a design or a ruling lands on the user's word":
the user's go-ahead on a change, as it was described to them, is that word for the plan, design or ruling text that
records it, and its sign-off line quotes it; a new question arises only where the PR departs from what they approved.

**Asking the user.** What the rules already allow is decided and done without asking: opening, pushing and marking a PR
ready; labels; a nightly trial; a timing or probe run; a follow-up PR for a finding; merging when section 3 holds. The
user is asked only for section 2's escalations and for what the rules call their word (a new design or ruling, or a
change to one; a push to `main`; anything irreversible or costly), and once: one message at a natural checkpoint, every
open decision with a recommendation and its reason; never again what was answered, never before the result it depends on
is in, and a PR is never called ready before its audit passed for, or carries to, the commit that will merge. What waits
on CI or an audit runs in parallel, and a report gives results, not progress.

**Why.** On 2026-12-11, PR 6 of CI where Bazel judges (#223) worked by 08:45 and merged at 12:56 (UTC): four audit
rounds (three recorded on the PR, a fourth stopped unfinished), each 10 to 35 minutes, were spent on wording fixes,
merges of `main` and a recorded approval, and the user was asked the same questions repeatedly. A re-audit of a change
that leaves the audited code as it was costs time and buys nothing, and neither does asking again what was answered.

## Amended (2026-12-12): no `run-heavy` in the tier table

**Signed off:** the user, 2026-12-12: "We don't need heavy tests anymore they run as part of CI now, we need to
fix agents.md".

Tier 2's audit effort is xhigh alone: "and `run-heavy` once for `core/` and the build" is struck, as the dev loop's
ruling's amendment of this day says (the user, 2026-12-12: "We don't need heavy tests anymore they run as part of CI
now, we need to fix agents.md"). The heavy correctness tests run on every PR.

## Amended (2026-12-12): an audit proportional to its change

**Signed off:** the user, 2026-12-12: "We don't need a Xhigh audit for single rule change, do simple quick audit /
We should fix that too in agents - audit proportional to its change".

The table's effort is the most a PR of those paths needs, no longer the least: the author runs the audit at an effort
proportional to the change, so a small one takes less (a rule's wording or a few lines: a quick audit, low), and the
auditor, who may raise the tier, says as a must-fix that the effort was too little, naming the effort the change needs.
The tier is unchanged: still the highest of the PR's paths, a floor (the amendment of 2026-12-10). The gate
(`tools/ci/audit_gate.py`) checks that a record's tier is at least the paths' and that its effort is one it knows;
it no longer holds the effort to the tier's.

## Amended (2026-12-18): the auditor's model, and what a third round means

**Signed off:** the user, 2026-12-18: "Audits make sure run as opus not fable, add that to agents.md and change third
audit instead of wait for me to step back and think architecturally/design and find/fix root cause instead of patching
third audit usually means we are just patching instead of finding real problem and fixing".

**The auditor's model.** The author runs every audit on Opus, never on Fable, whatever model the session itself runs
on. Nothing checks it (the record line names no model): it is on the author.

**A third round.** Section 2's "a third audit round is needed" is struck from the escalations: a third round no longer
waits for the user. When a PR's audit has run twice and a third round is needed, the author stops patching: it steps
back, thinks about the architecture and the design, finds the root cause of what the rounds found, and fixes that.
The third round reads that fix. What the root cause changes still goes to the user where section 2 says so (the work
drifting from its design, a test's answer moving, a new difference from upstream).

**Why.** In the user's words, a third round "usually means we are just patching instead of finding real problem and
fixing". On 2026-12-18 the lakehouse (#341) took four rounds, the last two over records of the user's answers, and
`ema` (#337) failed its second round on what the fix of its first round's finding left behind (lite's names yielding
to a class as well as to a function, #352).

## Amended (2026-12-19): a stacked PR is audited on its own commits, and on its whole diff before it lands

**Signed off:** the user, 2026-12-19: "5 stacked yes", of the proposal to review stacked pull requests at the same
time, each reviewer reading only its own commits; then, after four audits of this amendment's first form failed, "7
okay keep the parallel reviews small and tight and not crazy effort level", of the form below as it was put to them:
"keep the parallel reviews, and add one review of each stacked pull request's whole change just before it lands, sized
to what changed below it (a quick one when nothing did). There's nothing to track, so nothing to get wrong." Its
downside, as put: "one extra review per stacked pull request. That's six for phases 3 and 4, most of them quick."

The proposal, as it was first put to them: "Today a pull request built on another unmerged one can't be reviewed until
the one below merges. So phase 2's five units go through review one after another. With this change, each unit's review
reads only its own commits, and all run at once." Its downsides, as put: "it changes the review rules. A reviewer may
miss a problem that only shows when two units combine, and if a lower unit changes, the units above need their merge
re-reviewed."

**A stacked PR.** A PR whose branch holds commits of other open PRs (the PRs below it, one or several) is audited at
once, on its own commits alone: those that neither `main` nor any PR below holds,
`git rev-list --reverse <head> --not origin/main <the head of each open PR below>`, each read as the brief says a
re-audit's are, at an effort proportional to them: small and tight. The commits of a PR below are that PR's audit's
while that PR is open, never this one's. Its re-audits read the commits since the last one, as any PR's do. The tier is
still the highest of the PR's paths (section 4), and the record line is the same.

**Before it lands.** A stacked PR lands only on `main` (a PR based on a branch below is retargeted to `main` first),
once every PR below it has landed or closed, and after a merge of `main` made since, so that its CI and its audits see
the tree that lands. Then it is audited once more, on its whole diff against `main`, `git diff origin/main...<head>`,
which is by then its own change alone, a closed PR's commits included: a first audit's read, at an effort sized to what
changed below it since its first audit (a quick one, low, when nothing did; a closed PR's commits count whole). What
changed below since is judged against the heads of the PRs below that the first audit's `{change}` command named, which
the author's note under its report on the PR states; they only size the audit, and the landing stands on the audit, not
on that record. The audit before landing is not counted as a round under the rule of 2026-12-18 (before a third round,
stop patching); its own re-audits are.

**At landing the gate holds none of this.** `tools/ci/audit_gate.py` judges the commits since the audited one, and once
a PR below has landed its commits are `main`'s, so a clean merge of `main` that brings them carries the last audit. The
audit of the whole diff before landing is on the author and the merging agent, and the `independent audit` status does
not show which audit passed.

**Why.** On 2026-12-19 phase 2 of the Deephaven landing was five PRs
(`docs/designs/2026-12-18-deephaven-landing-phase-2.md`), four of them built on another's unmerged branch: units 2 and 3
on unit 1, unit 4 on units 2 and 3, unit 5 on unit 4. Audited one after another, each waiting for the one below to land,
the phase would take five audit cycles end to end; read at once, each on its own commits, one or two. Each PR's CI runs
every lane over the tree it holds, and over the tree that lands once it merges `main` after the PRs below it land. The
first form of this amendment kept, for each stacked PR, the head of each PR below that its first audit read beside, and
asked for the whole diff only when one of them changed; its four audits failed on that bookkeeping (a fix or a merge
below that the record missed could land unread). The whole diff before landing reads all of it, at the cost of a quick
audit when nothing changed.

## Amended (2026-12-20): an audit hunts wrong answers and root causes, not wording

**Signed off:** the user, 2026-12-20: "We need to fix our audit instructions and template to focus lot lot less on
wording and doc changes/fixes, and lot more on correctness and root cause - can we do that before we send this for
review".

**What an audit looks for.** The brief (`tools/ci/AUDIT_BRIEF.md`) sends the auditor to the code and the tests: wrong
answers (the inputs, databases, platforms, doors and editions the tests skip); failures (a crash, a hang, a leak, a
race, data lost, an error swallowed); and, for every failure the change fixes or works around, its cause, wherever it
lies, and whether the change removes it or only hides what a test saw (a special case, a retry, a fallback, a weaker
assertion, a skipped test, an expected value rewritten to match, a moved pin, a switched-off setting). The auditor runs
what it can (a focused test, a probe of its own) before it argues.

**The classes are said once, and ordered.** Which finding is a must-fix, which a should-fix and which none is said in
one place, the brief's classes: an ordered list, each finding in the first class that fits it, so that no input has
two. The brief's other sections and this amendment point there and never restate it; where an earlier amendment names
a finding's class (that of 2026-12-12, for an effort too little), the brief's list carries it and governs.

The rest of the merge flow stands: the design question, the tier, the effort, the re-audit, the record line and
`tools/ci/audit_gate.py`, which reads that line alone.

**Why.** The brief asked for "a doc that says something false" and allowed five nits, and rounds went there: on
2026-12-11 the four rounds of #223 went on wording fixes, merges of `main` and a recorded approval (the amendment of
that day). On 2026-12-20 the second audit of the DuckDB 2.0.1 upgrade (#405) found every DuckDB plan carrying
`SET disabled_optimizers='projection_pullup'` and the size pins it raised, and proposed re-pinning them and correcting a
comment and the design. It was the user who asked whether session state had gone into the plan again; the fix of that
cause moved the setting to where each database opens, and every pin went back to `main`'s. The classes are said once
because the first two audits of this amendment (#409) each found one common input given two classes, by two statements
of them in different places, and the verdict then turned on which the auditor read; they are ordered because the third
found that stating them once was not enough while two of them could hold together, and that the rule scoping every
class to the change had been lost in the gathering.

## Amended (2026-12-20): an audit answers seven questions, its own view first

**Signed off:** the user, 2026-12-20, first: "For the audit instructions and template, take a step back and think
through how an expert would structure it - let's start with a very basic outline of what you think the most important
things are to check in an audit let's just look at those together in plain English first here"; then, of the outline
of seven questions put to them: "Yes, should we replace the whole audit template and instructions with these
questions? Or what is the best way to get best audit"; then "Yes do the audit change", of the answer as it was put to
them: the seven questions replace the brief's list of what to hunt, its design question and its classes; the auditor
forms its own view first; every finding comes with evidence; one grading question, "would merging this as it is hurt
someone?", and no nits; it answers every question, even when the answer is "fine"; a short practical part stays, last,
with the record line exactly as it is.

**What an audit is.** The brief (`tools/ci/AUDIT_BRIEF.md`) has the auditor write, before it reads how the PR does what
it is for, what the problem is, what a right fix must do and how it would do it. Then it answers the user's seven
questions, each in a line or a few: is the approach right; are the answers right; what else can it break; cause or
symptom; is it proven; did any behaviour change without the user deciding it; does it keep the project's hard rules in
what the code does. Question 6 asks for what the rules give to the user (section 2, `AGENTS.md`'s escalations), no
more. It grades each finding by the one question and gives the evidence for it. The grading is said once, in the
brief, and governs: its scope (a problem the change causes, makes worse, fixes or works around, but for the same cause
at another site) and its order (the first grade that fits) are those of the first amendment of this day; this
amendment does not restate it, and where an earlier amendment names a finding's grade (that of 2026-12-12, for an
effort too little), the brief's grading carries it.

**What it replaces.** Of the first amendment of this day (an audit hunts wrong answers and root causes, not wording),
the brief's list of what to hunt becomes questions 2 to 5 and 7, and its ordered classes the one grading question; what
it sent the auditor to look for stands. The rest of the merge flow stands too: the design question (question 6 asks it
now), the tier, the effort, the re-audit, the record line and `tools/ci/audit_gate.py`, which reads that line alone.

**Why.** An auditor spends its attention where the brief spends its words, and the brief spent most of them sorting
findings into classes: three of the four audits of #409 failed on how its classes were stated. The question an expert
asks first, whether the approach is right, was not asked at all; on the DuckDB 2.0.1 upgrade (#405) it was the user,
not an audit, who asked whether session state had gone into the plan again, after the second audit had proposed
re-pinning the size pins that the setting's statement raised. An auditor that writes its own way before it reads the
author's can tell the two apart; one that reads the author's first tends to agree with it.

## Amended (2026-12-21): one review, about the code

**Signed off:** the user, 2026-12-21, first: "We definitely need at least 1 review - maybe even two sometimes but it
should be about the code"; then, of the rule below as put to them: "Yes I like it - let's make sure it reviews for
correctness and architecture/design and tries to find root causes?", which the review's first three questions are.

**The review.** One per PR, `core/` included, on Opus at medium effort, started once the PR's CI is green, from the
brief (`tools/ci/AUDIT_BRIEF.md`, about a page). The reviewer reads the diff and the code it touches, not the rulebook
(the brief lists the hard rules), and answers four questions: is it correct, proven by a test that ran; is it the
right design in the right place, or a patch; is the root cause fixed, and where else is the same cause; does anything
need the user's decision. Every finding shows a concrete failure, and a design or root-cause finding names the
concrete problem and where the fix belongs. A ruling, design or plan the change makes false is a note, never a
failure; a comment is never a finding (the comment rule, `comment-rule.md`). The author stops the review at about 10
minutes (20 for a change to `core/`) and posts its cost (minutes, tokens, tool calls) with the report. A second opinion
only when the reviewer or the user asks.

**After it.** Fixes of must-fixes get a second look: from the same reviewer within the hour (its context is still
cached), after that from a new one given only the first report and the new commits. Commits after a passing review
carry it with no new review when each fixes what the review asked for or touches no product code (tests, demos,
docs, guard counts), and none touches the rules' text (`tools/ci/tiers.py`'s `is_rule`): the author comments
`independent-audit-carry sha=<head> from=<reviewed> why=<...>`, naming for each commit the finding it fixes or "no
product code", and the gate checks the rest (`tools/ci/audit_gate.py`). Markdown outside the rules and clean merges of
`main` carry it with no line, as before; anything else after it is reviewed, that diff alone.

**What it replaces.** Section 4's efforts by tier, and the amendment of 2026-12-12 (an effort proportional to the
change): every review runs at medium; the tier stays, in the record line and the gate. The two amendments of
2026-12-20 (the reviewer's own view first, seven questions, ordered grades): the brief's four questions and grades.
What stands: the record line, the gate, the reviewer on Opus, a third round's step back (2026-12-18), a stacked PR's
review of its own commits and of its whole diff before it lands (2026-12-19).

**Why.** Reviews cost more than they found. On 2026-12-21 the low review of the demo's cleanup (#421) took 19
minutes, about 339,000 tokens and 147 tool calls to ask for one test and one line of the plan; #416 took three
rounds, each a new reviewer reading the rulebook again. The user: "350k of tokens for a comment change is insane".
Revisit after about five PRs, from the costs the reports record.
