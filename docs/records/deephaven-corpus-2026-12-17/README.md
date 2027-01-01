# The stress corpus on the Deephaven branch: what moves from `main` (2026-12-17)

The first measurement of phase 1 of `docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md` (ruling 3, and §6a item 4): can
`main`'s corpus stay as it is with the desk's sources beside it. **Not as the branch stands, and the cause is how the
corpus is generated.** The decision is the user's; nothing here moves an answer.

Measured on `claude/deephaven-3-browser` against `origin/main` at `1fa8e0fbf`, by reading the committed files of both
(no generator was run).

## How

- `python3 docs/records/deephaven-corpus-2026-12-17/compare.py origin/main HEAD` reads the seven generated service
  files both sides hold, splits each into its services, and compares a service's query and its tests' expected
  answers, comments dropped.
- `python3 docs/records/deephaven-corpus-2026-12-17/tables.py origin/main HEAD` compares the seeded rows of
  `93-testdata.pure`, a table at a time.

## What the branch changes

| | Count |
|---|---|
| Generated services on `main`, in the seven files | 5,522 |
| Identical on the branch | 3,954 |
| Same query, a different expected answer | 1,123 |
| A different query and a different expected answer | 423 |
| A different query, the same expected answer | 18 |
| Gone | 4 |
| New in those files | 93 |
| New in a file of their own (`99-trader-services.pure`) | 26 |

So **1,546 of `main`'s 5,522 expected answers differ on the branch** (28%). By family: the deep-stack services hold
1,429 of them (`DSTree` 368, `DSDeep` 283, `DSPost` 283, `DSSub` 243, `DSGroup` 152, `DSAgg` 36, `DSLocal` 34,
`DSQual` 30); the dense mappings 67 (`D`, `DMF`, `DMD`); the rest 50.

The mapping tests move too, which `compare.py` does not read (added 2026-12-19, PR #343's audit): 6 of the 60 in
`99-mapping-tests.pure`, all in `stress::MT_AllMapping`. `Q2_PnLBookDeskTrader` keeps its query and changes its
expected answer; `DSDeep_SalesCredit`, `DSDeep_TradeReport`, `DSGroup_Settlement`, `DSTree_Settlement` and
`D_TradeDense` change both. Each mirrors a service counted above. Lite's stress suites run services, not mapping
tests, so only legend-engine checks these six.

The seeded rows: of `main`'s 392 tables, 141 hold different rows on the branch, and three tables are new
(`MARKET_TRADE`, `NEWS_STORY`, `RFQ`).

- **16 by design**, the desk's own: each gains columns (a milestoned table's three, a trader screen's keys and sizes),
  and `MARKET_QUOTE` goes from 6 rows to 19.
- **125 with the same columns**, their values re-dealt: 124 hold the same number of rows, one (`TRADE_EXCEPTION`) a
  copied row more.

## Why

`scripts/corpus/seed.py`, the hand-written rows, is the same file on both sides. What differs is what the generator
makes of them, and it works over the whole model at once:

- the expansion (`scripts/corpus/expand.py`) gives a derived row its foreign key by the row's place among its parent's
  rows, so one parent row more or fewer re-deals every child;
- the spines pass (`scripts/corpus/spines.py`) re-points and copies rows so that each deep chain reaches a value, and
  it chooses over every chain the model has. The branch adds nine joins and their associations to `main`'s classes
  (an order's trader and book, a print's instrument, an option's instrument, a surface's underlying, a story's instrument and
  sector, a request's client and dealer), so the chains differ, and so do the pass's choices: `main`'s copied book
  `BK-CREDIT-SP1` is not made on the branch.

That is why the deep-stack families, which read those chains, hold nine in ten of the answers that move, and why 125
tables the desk never reads change. Every new expected answer is the reference evaluator's (`scripts/corpus/oracle.py`),
as every one on `main` is; none was written by hand.

## What this means for ruling 3

Ruling 3 reads: "The corpus keeps `main`'s generated files. The trader services and the desk's sources are added as
new files, so no existing answer moves." Three ways to land the trader corpus, for the user:

1. **Land it as the branch has it, alone and last.** Every product package of phase 1 lands first, each green against
   `main`'s corpus unchanged. Then one pull request changes only the corpus's sources, its generator and its generated
   files, no product file, and carries two proofs: the branch's generator run over `main`'s sources writes `main`'s
   files byte for byte (the generator's own changes move nothing), and the table above. 1,546 answers are re-derived
   by the reference evaluator in a pull request where the product cannot have changed.
2. **Teach the generator layers.** The existing families are generated from the model without the desk's additions,
   and the desk's services from the model with them, so the existing services' files stay as `main`'s. The seeded rows
   file still changes (the desk's tables gain columns and rows), the hand-written store and mappings are still edited,
   and services that read the desk's 16 tables still answer over more rows. A build of some days in the generator,
   not started and not measured.
3. **Give the desk a model of its own**: its tables, mappings and rows in new files, `main`'s corpus untouched. The
   desk then no longer reads the corpus's own tables, and the corpus loses the milestoned tables' coverage of its
   existing 5,522 services. A rebuild of the desk's model and of the lanes that read it.

Recommended: 1. The rule that an answer's move comes to the user exists so that a product regression cannot hide
behind a changed expectation; landing the corpus alone, after the product, with the generator shown neutral on
`main`'s sources, gives that without rebuilding the generator or the desk.

**Ruled:** the user, 2026-12-17: "5 okay", to 1. The landing plan's ruling 3 is amended to say so.

## The first proof, run: the generator on `main`'s sources (2026-12-17)

The branch's whole `scripts/corpus/` laid over a checkout of `main` at `1fa8e0fbf` (with the `ema` slice, which
touches neither the generator nor the stress files), then `bazel test //core:update_stress_corpus_tests`, which
regenerates `main`'s 22 generated stress files and the layout and compares each with the committed one.

| the branch's generator, over `main`'s sources | of 23 files, the same byte for byte |
|---|---|
| as it is | none: it stops ("tape.py: a MARKET_QUOTE row names ['ASK_SIZE', 'BID_SIZE'] unlike the ring's rows"), the market's hand-written day needing the desk's columns |
| the market's day and the trader services switched off | 21; `93-testdata.pure` and `94-fanout-services.pure` differ |
| and the deep roots' count back at 400 (the branch: 418) | **23** |

The three switches are `neutral-switches.patch` (four lines; never committed to the generator). Each is one of the
desk's own additions: its day (`tape.py`), its services (`features.py`), and the count of roots that get deep
variants, raised 400 to 418 on the branch because the desk's joins gave eighteen roots more reach (`deepstack.py`).

**What it shows:** with the desk's additions taken out, the branch's generator writes `main`'s files exactly. Every
answer that moves on the branch moves because of what the desk adds to the corpus (tables, joins, a day, services, and
the raised count), none because the generator's logic changed. **What it corrects:** way 1 above promised the proof
with no switch; the generator as the branch has it does not run on `main`'s sources, and with the count at 418 two
files differ. The corpus pull request carries this table and the patch.

## The corpus on `main`'s product, measured (2026-12-18)

The port of phase 1 (`main` at `8bc166708`, phase 1's packages, and the resolver's key widened through a join, which
the latest-version filters need) with this corpus laid over it: `bazel test //core:update_stress_corpus_tests` passes,
so the generators write every committed file here too. Then every service's suite, by
`bazel run //compatibility/test-runner:stress_tool` (DuckDB, shared sessions):

| | pass | fail | skipped |
|---|---|---|---|
| `main`'s corpus, on the port before this package | 5,696 | 379 | 12 |
| the branch's corpus, on the port | 5,809 | 381 | 12 |
| the branch's corpus, on the branch (`158fe9dde`) | 5,809 | 381 | 12 |

- **The port's pass and fail lists are the branch's, service for service, each failure with the same message.** Nothing
  the branch's product has and `main`'s lacks changes a corpus answer, the parked resolver code of #214 among it.
- **Against `main`'s corpus:** the 379 failing tests (359 services) still fail, and no other existing service does.
  Of the 119 new services, 117 pass and two fail. Four of `main`'s services are gone, and all four passed there
  (`AA_TraderCounts`, `D_CorporateActionDense`, `SP_defClearedTradeEmpty`, `SP_defDailyPnLEmpty`), so the pass count
  rises by 113. (Corrected 2026-12-19, PR #343's audit: this line said "113 new services pass".)
- **The two:** `TF_TradeScalars` and `TF_PrintScalars`, each a query's `substring(<a column>, 0, n)`. The reference
  evaluator answers Pure's (`'AGE'`); inside a store query of legend-engine's edition the product answers the
  database's SUBSTRING (`'AG'`: `main`'s L3, 2026-12-02). `main`'s own `VP_Substring`, `VF_Substring`,
  `VP_SubstringFrom` and `VF_SubstringFrom` fail the same way today: the two join that bucket, and are fixed with it.
- **Of the 1,546 re-derived answers, `main`'s product meets 1,527.** It checks none of the other 19. (Corrected
  2026-12-19, PR #343's audit: this line said it meets every one.)
  - 16 belong to services that fail before and after, on DuckDB and on H2: `DSDeep_CommodityContract`,
    `DSPost_FundingSource`, `D_BookDense`, `GG_AllocationTree`, `GG_CashSettlementTree`, `GG_ClearedTradeTree`,
    `GG_SalesCreditTree`, `GG_TradeExceptionTree`, `GG_TradeTree`, `MX_DealActivity`, `MX_DealActivityTree`,
    `TM_BookEmpty`, `TM_TradeEmpty`, `UJ_JoinAnsiNotEqual`, `UJ_JoinNotEqual` and `VC_MapSumTrades`.
  - 3 are in `94-gap-services.pure`, which lite's suites leave out (`StressExclusions`): `MX_DeskLoad`,
    `MX_DeskLoadIdle` and `MX_DeskLoadTree`.

  Only legend-engine's verdict checks these 19, with the six mapping tests above. Its whole verdict (below,
  "legend-engine's verdict") passes 12 of them and the six mapping tests. The other seven, the six `GG_` trees and
  `VC_MapSumTrades`, fail there as `main`'s quarantine records (F24, F82).
- **On H2** (CI: the nightly on `main` at `0b38cc9cc3` against this pull request's run at `de1ec7651d`): 5,607 pass and
  468 fail before, 5,721 and 469 after (5,722 and 468 as it landed: "As it landed", below). All 468 still fail. The one
  new failure is `TF_TapeEma`: lite's `ema` has no H2 spelling, by design (`docs/designs/2026-12-11-ema.md`).
  `TF_TradeScalars` and `TF_PrintScalars` pass on H2. It was a question for the user (below), ruled 2026-12-19: it lands
  failing on H2.
- `StressServiceSuitesTest.MIN_PASS` (5,614) is not moved by this package.

## legend-engine's verdict (2026-12-19)

The corpus's one check against upstream is `//scripts/corpus:engine_stress` (`scripts/corpus/run.py`): legend-engine
at the pin (4.145.0) parses and compiles the whole corpus as one model, then runs every testable. PR #343's audit found
two things of lite's own that would stop it, so that every testable would die:

- the desk's `###Lakehouse` section, which legend-engine has no parser for;
- `TF_TapeEma`, which calls lite's own `ema` (`docs/register/ema-moving-average.md`).

**The fix.** `run.py` gives the engine a feed of its own (`engine_feed`), and lite's files stay as they are. Each
ingest becomes a `###Relational` database of its own, with one table a dataset: the tables lite's suites read, with
the same columns, keys and NOT NULLs, and a batch milestoned one's three LAKE_ columns. `include Ingest x::Y` becomes
`include x::Y`. `TF_TapeEma` is left out by name (`quarantine.LITE_ONLY`, which names its register row) and reported
NOT RUN, as a hang is. `//scripts/corpus:quarantine_test` checks the committed corpus's feed on every pull request.

**The whole verdict:** `.github/workflows/engine-verdict.yml`, run 50434189139, dispatched by hand on 2026-12-19 at this
pull request's `31d644f54f`: eight jobs on GitHub's Linux runners, 24 minutes. Its summary: "6055 passed, 108
known-fail (quarantined), 2 not run (hangs, lite's own), 7 unexpected, 6172 total, fingerprint 4d0d57ea521f196c, from 8
of 8 shards".

| | testables | pass | known-fail | not run | unexpected |
|---|---|---|---|---|---|
| the whole corpus | 6,172 | 6,055 | 108 | 2 | 7 |
| the moved answers | 1,546 | 1,535 | 10 | 0 | 1 |
| the 93 new services in the seven files | 93 | 93 | 0 | 0 | 0 |
| the 26 trader services | 26 | 19 | 0 | 1 | 6 |

- **The feed works.** legend-engine parsed and compiled the model, with the desk's ingests as databases, in all eight
  jobs.
- **Not run:** `X1_ExternalEntityProjection` (F15, a hang, as on `main`) and `TF_TapeEma` (lite's own).
- **The 108 known-fails are `main`'s quarantine**, which the branch had not changed: its 109 entries less `X1`, and
  every one of them fails.
- **The moved answers:** 1,535 of the 1,546 pass. Ten fail as `main`'s quarantine records: `F2_BookChildCounts` and
  `F3_DeskChildCounts` (F6), the six `GG_` trees (F24), `VC_MapSumTrades` (F82) and `UJ_JoinArrayArg` (F83). One is
  unexpected, `F5_TraderChildCounts` (below). The six moved mapping tests pass: `MT_AllMapping` passes all 42 of its
  tests.
- **The 19 answers lite's product does not check** (above): 12 pass, and the other seven are among the ten known-fails.
- **The seven unexpected** are each a legend-engine defect, with a finding in `docs/UPSTREAM_FINDINGS.md`:
  - **F77**, a window count written without `OVER`: `TF_TradeBookTotals`, `TF_TradeLastFifteenMinutes`,
    `TF_TradeMoving` and `TF_TapeRollingFiveMinutes` error, each with DuckDB's "column ... must appear in the GROUP BY
    clause". Two of them count in a time-range frame and one in a rows frame; `VR_WindowCount` pins the same defect
    without a frame.
  - **F80**, `lag` with an offset of 2 answering the row before: `TF_TradeRunning`'s `twoBack` is the previous row's
    price in all twenty rows, and so wrong in 15. Every other column is as expected.
  - **F6**, `count()` over an empty to-many answering 1: `F5_TraderChildCounts`. The desk's data gave it its first
    childless trader, `TRD-002-SP1`, the spines pass's copy of `TRD-002` for the desk's new chains (an order's trader,
    a request's dealer). legend-engine counts 1 trade and 1 daily P&L for it, where 0 is right, and answers every other
    cell as expected. F5 stayed out of the quarantine as F6's control while it passed.
  - **F95, new:** `TF_InstrumentVwap` errors. Its first and last prices are a `minBy` and a `maxBy` over
    `rowMapper($x.price, $x.epoch)`, the key a `toEpochValue`, and legend-engine writes the computed key alone: "No
    function matches the given name and argument types 'min_by(BIGINT)'". `TF_TapeCandles`, keyed by a column,
    passes.

  The jobs' report cuts each answer short. So the seven were run again by hand at the same pin (2026-12-19), over the
  same model and the run's own feed: all seven fail the same way, and in `F5_TraderChildCounts` and `TF_TradeRunning`
  only the cells named above differ. That run's output is not committed, so the cells are this record's word (PR
  #343's second review could not check them); the verdict run above shows the seven failing.
- **Against `main`'s last recorded verdict** (5,948 pass, 108 known-fail, 1 not run (F15), 0 unexpected, of 6,057;
  2026-11-01, at `2f3b002fd`, on Linux; `docs/STRESS_CORPUS_PLAN_2026_10_19.md`; the same pin): 6,057 testables, less
  the four gone and with the 119 new, are 6,172. 5,948 passes, less the four gone (all passed) and F5, with the 93 new
  services and the 19 trader services that pass, are 6,055.

**A first run, by hand on the fix round's machine (2026-12-19), did not finish.** The session's memory limit killed the
engine's JVM again and again (other sessions held most of the machine's 14.3 GB), and the run stopped at 273 of the
6,172 testables. What it reached agrees with the run above.

**Rule 3, done (2026-12-19).** The stress plan's rule 3 says a new service that fails on legend-engine is quarantined
against a finding, or the oracle is fixed (`docs/STRESS_CORPUS_PLAN_2026_10_19.md`). The user, 2026-12-19: "3,4,5
yes", one answer to a list of five, whose third item asked to record the seven failures as known legend-engine bugs
and write up the new `minBy`/`maxBy` bug with a reproduction (its fourth and fifth were PR #362's).

- All seven are in `ENGINE_QUARANTINE` (`scripts/corpus/quarantine.py`), each against its finding: four F77, one F80,
  one F6 and one F95.
- `TF_TapeEma` is not among them. It is exempted, not quarantined: it calls lite's own `ema`, which legend-engine does
  not have, so it is not run there (`quarantine.LITE_ONLY`, naming the register row `ema-moving-average`) and reports
  NOT RUN. Rule 3 says so since 2026-12-19, as PR #343's second review asked; the user has not ruled the exemption
  as such, and it is before them (the landing plan's §6b).
- F95 is new in `docs/UPSTREAM_FINDINGS.md`, minimized in `scripts/corpus/repro/minby-computed-argument/` and run on
  legend-engine at the pin: `MinByColumns` passes; `MinByEpoch`, `MaxByEpoch` and `MinByDoubledValue` error. F6, F77
  and F80 name their new services.
- With the seven quarantined, this run would read 6,055 pass, 115 known-fail, 2 not run and 0 unexpected, of 6,172.
  That is arithmetic over its verdicts, not a second run.
- **One generated file moves with F5's quarantine.** `spread.py` chooses its coverage-directed services by what the
  passing services already execute, and a quarantined service does not count. So `94-fanout-services.pure` swaps two
  of them, `SP_defTradeCount` and `SP_defCurvePointGroup`: no service is added, removed or changed, and no answer
  moves (`bazel test //core:update_stress_corpus_tests` passes after the regeneration). The first proof above was run
  before this quarantine; PR #343's second review ran it again with it, at `46d1d750a4` over `main` `cb2df7f7d3`: 23
  of 23 files, byte for byte.

**Merged with `main` at `cb2df7f7d3` (2026-12-19).** The merge changes no stress file, generator or quarantine entry,
so no count of this record moves with it. Lite's counts above were measured before it; this pull request's CI
measures them again.

**As it landed (2026-12-19, PR #343 at `46d1d750a4`, `main` `e62790bbcb`).** Its CI (run 50446591555), read by its
second review against the run before the merge: 5,810 pass and 380 fail on DuckDB, and 5,722 and 468 on H2. One
service more passes on both, `UO_LiteralListIn`, which `main`'s product fixed; nothing new fails. The new failures
are the three ruled: `TF_TradeScalars` and `TF_PrintScalars` on DuckDB, and `TF_TapeEma` on H2.

## Before the user (2026-12-19)

PR #343's audit raised two questions only the user can answer. Each was asked here as in the pull request, and both
are answered.

1. **`TF_TapeEma` fails on H2.** It is one of the 26 new trader services. Lite's `ema` has no H2 spelling, by
   design, so on H2 the service fails with lite's own refusal by name; on DuckDB it passes. You approved two new
   failing services, not this third one. May it land failing on H2? Recommended: yes. The refusal is what the ema
   design asks for, and the H2 lane's floor does not move.

   **Ruled:** the user, 2026-12-19: "6 okay" (asked as question 6): it lands failing on H2.
2. **A shipped file and the released site change.** This pull request changes `datacube/src/stress-markets.ts`, and,
   through the trading model, the released site's markets project: the desk's Lakehouse section (nine ingests, nine
   include lines), 268 to 277 associations, 16 latest-version filters, and the LAKE_ columns and quote sizes in its
   data. The ruling and the design said this pull request changes no product file. May both changes land here?
   Recommended: yes. The site's change comes from the corpus's own store, so it cannot be held back without holding
   back the corpus; and the markets test holds the DataCube file to that store, so the file cannot wait for the market
   demo without that test failing here.

   **Ruled:** the user, 2026-12-19: "7 yes accept" (asked as question 7): both change here.
