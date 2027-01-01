# `run-platforms` runs the other platforms as the night does (2026-12-21)

**Signed off:** the user, 2026-12-21: "After merging let's fix the label so runs platforms like nightly", then "Yes do
both CI fixes please". After the first audit, the second fix (a label taken off re-tests nothing green) was dropped:
"I'll say simplify even further to original when you take label off just reruns Linux again if you think that is
better". The labelled run's jobs at once were exempted from a PR's cap of 50: "Yes I sign off on number of jobs being
exempt".

## The problem
- **The label ran the other platforms the slow way.** `run-platforms` ran macOS and Windows as one job per lane, so the
  slowest lane set the run's length. On #405 the labelled run (50691956889) took 34.9 minutes: one Windows lane job
  took 34.5 of them, and macOS's slowest 25.5. The nightly runs the same platforms as a build stage, early shards and
  late shards, packed from each platform's measured times (`tools/ci/shards-<platform>.json`). The night of 2026-12-20
  (50626755971) ran macOS's 42 jobs in 17.5 minutes, Windows' 33 in 18.6, and Linux arm64's 32 in 10.2, every test
  afresh.
- **Linux arm64 ran four lanes on a PR**, `corpus_duckdb`, `pct_duckdb`, `pct_h2` and `warehouse`, not its suite. A
  labelled PR checked less on arm64 than the night does: the night of 2026-12-20 found a 13-byte bundle budget
  difference there (`datacube/test/bundle-budget.test.ts`, fixed by #408), which no PR's label could have shown.

## The rulings it rests on
- The merge flow (`docs/decisions/merge-flow-2026-12-10.md`, section 1): CI policy starts from a signed-off design.
- AGENTS.md's dev loop: labels are one-shot, on for one run and off when it ends; `run-platforms` is for rare changes.
  Unchanged: what changes is what the label runs.
- The simple nightly (`docs/records/ci-clean-sheet-2026-12-07/NIGHTLY-SIMPLE.md`): PRs never read the night, and the
  cache is the one link. Unchanged: the labelled jobs use the PR's cache and never run afresh.
- `gates green` fails closed (`//tools/guards:ci_policy_test`). Kept: it needs every new job, and a skip is intended
  only where the plan did not ask for it.
- A PR's cap of 50 jobs at once (the user, 2026-12-11: `docs/records/ci-bazel-judges-2026-12-10/PLAN.md`). It holds
  for every PR run but a `run-platforms` one, which the user exempted (above).

## The approach
1. **Each other platform runs as the nightly runs it.** In `gate.yml`, the single `linux-arm`, `macos` and `windows`
   jobs become three each, as in `nightly.yml`:
   - `<p>-build`: the build stage;
   - `<p>-early`: the shards that read no piece of the stage;
   - `<p>`: the late shards and whole lanes.

   They read the same platform maps the night does, which `//tools/ci:shards_test` already holds to each platform's
   suite. The late shards follow the stage by `needs` with `!cancelled()`, as the night's do, not by Linux's wait
   step. A job waiting on `needs` holds no runner, so late shards never sit on a macOS or Windows runner while the stage
   queues for one. A build job that fails leaves its pieces for the shards to build, and reds the run itself. The
   runners are unchanged: `ubuntu-24.04-arm`, `macos-15` with `low-memory`, `windows-2022`. A dispatch keeps the lanes
   mode, since it names lanes.
   - *Why not the lanes mode:* one job per lane means the slowest lane sets the time. The shard maps exist to fix that.
   - *Its jobs at once:* a labelled run peaks at about 111 (87 in the lanes mode; a PR's run without the label, 50). No
     cap holds it back: the account runs 180 jobs at once, and a run beside a night's waits for runners, never fails.
2. **The Linux late shards' wait reads every page of the run's jobs.** A labelled run is about 163 jobs, or about 183
   with `run-heavy` and `run-cloud` too. The wait read 200 at most, and a stage job it could not see would have failed
   the shard as a stale map. Up to 200 jobs it makes the same calls as before.

## What it will not do
- **No change to taking a label off.** It runs Linux again, as since 2026-12-09: about 4 minutes from the cache
  (#405's run 50695641293: 56 jobs, 3.9 minutes). So the label stays a probe: a platform's failure, a known flake's
  among them, is cleared by taking the label off, which a skip or a trigger left out would not do.
- **Forks.** A fork's labelled run gets no disk cache from its other platforms' stage: the fork-run sharing is tied to
  Linux's wait step, as `docs/designs/2026-12-13-fork-run-sharing.md` says for platforms and `run-heavy` jobs.
- **No change to the nightly,** to what the labels mean, or to when to use them.

## The proof
- Locally: `//tools/guards:ci_policy_test`, `//tools/guards:workflows_test` (actionlint, bite-checked with a planted
  error), `//tools/ci:shards_test`, `//tools/ci:stage_wait_test`, zizmor, `gates green`'s script on planted results,
  and the wait's page loop on a stand-in `gh` (one page up to 100 jobs, two up to 200, three at 230).
- On the PR itself, with the label on (run 50705046949): the three platforms ran as their three jobs each, from their
  maps, 163 jobs in 12.6 minutes, all green.

## Tier and landing
Tier 2, audited at xhigh (`.github/`, `gates/`, `docs/designs/`). One PR, and the label once, for the proof above.
