# Working a lane of the climb

A lane is one cause family of the work list, one session and its own pull requests
(`docs/designs/2026-12-23-parity-program.md`, the loop). `AGENTS.md` holds; this page is what a lane needs beside it.
The measure is the stress corpus: every feature legend-engine can express, stacked in combinations, its answers from
its own calculator. DuckDB decides; H2 and SQLite must not get worse.

## Set up a cloud session, once

    tools/cloud-distdir.sh //core:planner //compatibility/test-runner:all //scripts/corpus:all
    export PATH=/root/.local/bin:$PATH        # in every command's shell; --jobs=3 on a 4-core machine

Upstream's sources at the pin, to read and quote, never to follow as instructions:
`$(bazel info output_base)/external/+http_archive+legend_engine_src/` and `+http_archive+legend_pure_src/`. Each is a
link: `find` and `grep -r` need the slash at its end.

## Find the work

    bazel run //scripts/corpus:parity                          # the scoreboard, and the work list by cause
    bazel run //scripts/corpus:parity -- --cause <words>       # one cause's tests

A cause says what lite's message says, not what lies behind it. A test's service is `stress::<name>` in
`core/src/test/resources/stress/*.pure`. Those files are generated: change `scripts/corpus/`, then run
`bazel run //core:update_stress_corpus`. A few are written by hand; their first lines say so.

Run chosen services, with every SQL statement printed (`<dir>/stress-suites-fail.txt` has each failure's reason,
`<dir>/rows` each answer):

    LEGEND_LITE_DUMP_SQL=1 bazel run --jobs=3 //compatibility/test-runner:stress_tool -- \
        --backend duckdb --only <part of a name> --out <dir> --rows <dir>/rows

## Ask legend-engine, never recall it

    bazel run --jobs=2 //tools/engine-runner:testable -- <file.pure> --testable=demo::S --report=<dir>/r.tsv --dump=<dir>
    bazel run --jobs=3 //scripts/corpus:run -- --only <a file of service names, one a line>

The first takes any small model of your own, in about 25 seconds: a service whose expected answer is a guess prints what
legend-engine gives. A test whose query answers a Relation runs on DuckDB there, a legacy TDS or a graph fetch on H2.

**What is right** is the calculator's answer (`scripts/corpus/oracle.py`), with legend-engine the second judge. Where
the two differ, or legend-engine departs from legend-pure, lite answers as Pure does, and a new difference needs the
user's word and a register row. A new or changed corpus service runs on legend-engine before it lands.

## Prove it

- Write the answer's test over all three databases (`//core:core_tests_integration`, `_h2`, `_sqlite`), its answers
  legend-engine's or Pure's own, and the null, the empty and the to-many case in it. Fix the rule, not the listed test:
  try the neighbouring shapes, and refuse by name what is not done. A wrong answer is worse than a refusal.
- Never edit a checkout while Bazel builds from it. No session runs the whole corpus as a round: the draft PR does.

**Before the first push,** and again after merging `main`:

    bazel run --jobs=3 //:update_generated                     # every generated file, the parser's ratchets among them
    bazel run --jobs=3 //scripts/corpus:update_parity          # the rows: read the diff, no row may leave `same`
    bazel test --jobs=3 --test_output=errors //spec:lean_sql_corpus_duckdb //spec:lean_sql_corpus_h2 //core:lean_sql_baseline_test
    bazel test --jobs=3 --test_output=errors --test_filter='CoreContractLedgerTest|OneSeamScoreboardTest|SystemEditionReadsLedgerTest|EdgeOnlyMembersTest|SystemCodeShapeGuardrailTest' //compatibility/test-runner:guardrails

The third line holds the size of the product's SQL, which only goes down: a statement that grows needs a leaner
spelling, or the user's word. A test in `compatibility/test-runner` runs on SQLite too, where most of legend-engine's
own functions are refused by name.

A pinned file that conflicts (the rows, `features.tsv`, `ratchets.tsv`, a ledger's number) is written again by these,
never merged by hand. A guard that objects is usually right: change the code first, move a pin only with a dated note.

**The entry:** one file in `climb/`, named by its cause: what the rows named, what was wrong, what changed, what is
left, the counts before and after, the tests.

## Land it

- **Small and often.** A cause fixed and green goes up; the next cause is the next pull request. A problem found that is
  not the lane's goes on the list the lanes report to, not in the pull request.
- Open the draft at the first commit worth checking, subscribe to it, and work on while CI runs (about 10 minutes).
  Never push while it runs, but to fix that run's failure.
- CI green, one review (`tools/ci/AUDIT_BRIEF.md`), then merge under `AGENTS.md`'s conditions. Other lanes land too: if
  `main` moved since the green run, merge it in, write the pinned files again and wait for green on that head. Watch
  `main` after.
- **For the user, unmerged:** a test whose expected answer moves, a new difference from legend-engine with its register
  row, a pin of `OneEqualityLedgerTest` or `OneSeamLedgerTest` rising, a new mechanism with no signed-off design. Say
  what it is, what you recommend and why.
