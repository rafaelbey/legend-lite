# Rust port — phase 3: the middle (2026-11-09)

Phase 3 of [`ROADMAP.md`](ROADMAP.md): the normalizer, compiler, resolver, lowering and planner move to Rust. The design
of its two hard questions and the owner's rulings are [`PHASE3_DESIGN.md`](PHASE3_DESIGN.md). This file says what has been
done, in the order of the design's §3.

## Order

0. **While Java exists: the identity hit-count oracle, and the `MirJson` dump for the corpora.**

   **Done 2026-11-09, no production Java changed.** A probe
   ([`rust/tools/identity-hits-probe.patch`](../../rust/tools/identity-hits-probe.patch), in the form of phase 0's: applied
   to a clean tree, run, reverted) counted, per question, the hits and misses of every identity table of the design's §1.1
   and the outcomes of its identity comparisons, and took the `MirJson` of every lowering. Frozen under
   [`rust/oracles/identity/`](../../rust/oracles/identity) with what each column means in its `MANIFEST.tsv`.

   - **The probe.** `com.legend.base.IdentityProbe` (reachable from every library that has a site), 108 edits to core:
     each site passes through a call that returns the value the site computed, so nothing is rewritten (`computeIfAbsent`,
     `merge`, `compute` stay as they are; where a hit cannot be read off the call it is counted beside it, by a `containsKey`
     on an `IdentityHashMap`, which calls no `equals`, or by the map's size). The patch being applied is the switch; there is
     no flag. `git apply`, `bazel test ... --nozip_undeclared_test_outputs`, read `identity-hits-*.tsv` and
     `identity-mir-*.jsonl` from each test's outputs and from each corpus pass's scratch directory
     (`bazel-bin/spec/judge_*_tmp`). `-Dlegend.identity.run=N` in `spec/corpus.bzl` is a no-op that makes the disk cache run
     a corpus pass again.

   - **A row is one question.** Its key is (kind, model, query, doors, use). A thread-local scope is entered at `TypedQuery`'s
     public methods, at `Execution.run` and `Execution.runProgram` (so `BodyDriver` counts into its test body's row), at
     `Compiler.lowerResolved`, `programFacts` and `compileAllBodies`, and a nested question stays in the outer one. Kinds:
     `B` the boot layer, `M` a model compile, `Q` a query, `L` below. The model id is a text's SHA-256 (`t:`) where the door
     has text, in `rust/oracles/front`'s form, so the texts are read from `front/questions.jsonl.zst`: every model and 31,427
     of the 31,508 query rows with text ids are there, the rest being `compileAllBodies`' constant and 31 newer texts. Where
     no text exists the id is what the door has: the source list (`s:`, the corpus and the stress suites), the runner's name
     for the question (`test:`, `fixture:`, `setup:`, `service:`), and, for 2,550 rows, the resolved spec's `toString` (`vs:`,
     stable, but no Rust runner can make it: those rows need a name before they are used). The doors called, the runtime, the
     dialect class and the judge pass are in the key, because the same body is another question on another pass.

   - **Model-tier tables.** A table named `model.*` (§1.1's sites on model records) can fire lazily inside a query, and on a
     shared context the first query to touch a class pays for it. So such a count joins the query's row only when that
     context served exactly that query (`use` = `solo`, 807 rows), and otherwise goes to one `L` row of the context, keyed by
     the hash of the queries that ran on it (8 rows: the corpus's four passes, the stress suite's two, two others). `Compiler.BOOT`'s one
     computation is its own row whichever test pays: 53 JVMs, 1 distinct `B` row.

   - **What was counted**, summed over the frozen rows (a row counts a question once however often a suite asks it):

     | Class | Table or site | Hit / true | Miss / false | Rows |
     |---|---|---:|---:|---:|
     | (a) memo | `SpecCompiler.memo` | 1,582,730 | 240,191 | 34,507 |
     | (a) memo | `Anchors.memo` | 134,771 | 5,305,268 | 48,778 |
     | (a) memo | `Anchors.spaceMemo` | 26,351 | 434,887 | 48,987 |
     | (a) memo | `ClassSources.routedSources` | 12,354 | 7,207 | 4,907 |
     | (a) memo | `ClassSources.perRoutes` | 12,354 | 7,207 | 4,907 |
     | (a) memo | `ContextReading.scoped` | 4,018,844 | 667,100 | 14,254 |
     | (a) memo | `ContextReading.timeZone.seen` | 3,834 | 2,247,049 | 19,647 |
     | (a′) side table | `whereZones[not-in-rust]` (ruling 3: marked, free to count) | 9,428 | 5,700 | 6,399 |
     | (a′) side table | `DateSplit.ctxStrips` | 36 | 3,768 | 36 |
     | (a′) side table | `DateSplit.dateRenames` | 226 | 3,542 | 36 |
     | (a′) side table | `StackBuilder.leaves` | 1,220 | 53,420 | 5,775 |
     | (a′) side table | `StoreResolver.aggReads` | 1,558 | 1,086,703 | 24,599 |
     | (a′) side table | `InnerDemand.inQueryReads` | 220 | 2,094 | 591 |
     | (a′) side table | `Lowerer.calCtx` | 882 | 20,882 | 7,532 |
     | (b) query tier | `TypedUserCall.equals.origin` | 0 | 0 | 0 |
     | (b) query tier | `Evaluation.equals.origin` | 0 | 804 | 12 |
     | (b) query tier | `Evaluation.Site.equals.origin` | 746,151 | 0 | 1,317 |
     | (b) query tier | `CallInstantiation.equals.frame` | 3,334 | 0 | 104 |
     | (b) query tier | `CallInstantiation.equals.origin` | 3,334 | 0 | 104 |
     | (b) query tier | `UserCallInliner.callInstantiations` | 3,334 | 1,266,951 | 13,472 |
     | (b) query tier | `SourceSubst.untrackedLetNodes` (read in `Evaluation.untrack`) | 4,400 | 2,452 | 237 |
     | (b) query tier | `ContextReading.lambdaBound` | 714,195 | 2,271,789 | 11,172 |
     | (b) query tier | `SyntheticHeads.valuesLambdas` | 144 | 143,771 | 23,239 |
     | (b) model tier | `model.ModelBuilder.indexed.*` (15 of its 16 arms fired) | 61,458 | 7,905 | 16,589 |
     | (b) model tier | `model.PureModelContext.CheckedLayer` | 6,385,510 | 173,890 | 2,728 |
     | (b) model tier | `model.DatabaseDefinition.defaultSchemaTables` | 141,942 | 23,336 | 3,487 |
     | (b) model tier | `model.DatabaseDefinition.defaultSchemaViews` | 163 | 31,007 | 199 |
     | (b) model tier | `model.TableIndex.inSchemas` | 2 | 1 | 3 |
     | (b) model tier | `model.LiftedViews.owners` | 112 | 0 | 40 |
     | (b) model tier | `model.LiftedViews.functions` | 393 | 112 | 40 |
     | (b) model tier | `model.LiftedViews.walls` | 0 | 112 | 40 |
     | (b) model tier | `model.LiftedViews.expanding` | 0 | 112 | 40 |
     | (b) model tier | `model.ViewSignatures.expanding` | 0 | 137 | 40 |
     | (b) model tier | `model.MappingDefinition.position` (per key sorted: the comparator's count is the JDK's) | 15,356 | 0 | 165 |
     | (b) model tier | `model.MappingClosures.first` | 0 | 2 | 2 |
     | (b) model tier | `model.MappingPrePass.selfEdge` | 11 | 0 | 2 |
     | (b) model tier | `model.AssociationSynthesis.self` | 66 | 64 | 19 |
     | (b) model tier | `model.ScanRelations.pm` | 24 | 24 | 4 |
     | (c) query tier | `UserCallInliner.reducedTerms` | 2,436,879 | 15,330,022 | 49,041 |
     | (c) query tier | `UserCallInliner.countReads` | 19 | 143 | 9 |
     | (c) query tier | `Typer.pretyped` | 2,594 | 101,565 | 176 |
     | (c) query tier | `Typer.withPretyped.shadowed` | 48 | 362 | 176 |
     | (c) query tier | `Overloads.pretyped` (registered or not: this table is built here and read as `Typer.pretyped`) | 410 | 812 | 244 |
     | (c) query tier | `InnerDemand.lambdas.seen` | 2,734 | 3,417 | 527 |
     | (c) model tier | `model.NameResolver.resolvedViews` | 7 | 105 | 40 |
     | (c) model tier | `model.ModelNormalizer.adopted` | 9 | 23 | 3 |
     | (c) model tier | `model.ModelBuilder.findAssociationAtClass` | 0 | 0 | 0 |
     | (e), for §1.1 | `ObjectSites.nodes` | 0 | 0 | 0 |

     Left out on purpose: class (d); class (e) but for `ObjectSites`; `protocol/sql/SqlToPure`'s five (phase 3 or the
     translators' wave, as §1.1 says); `judge/InstanceIds` (stays Java).

   - **What ran.** Everything through `Lean.run` or `Execution.run`, and more. `ObjectIdentityTest` asks 45 cases over one
     model text through `Compiler.query`, in `//core:core_tests_root`; the corpus lanes enumerate 2,613 tests, 108
     fixtures and a setup on each database (`MinimalCorpus`, `PureTestRunner`, named `test:` and `fixture:`). Frozen rows by
     set (a question two sets ask is one row, so these overlap):

     | Set | Rows |
     |---|---:|
     | `//spec:corpus_duckdb`, each of its host and database passes | 5,306 |
     | `//spec:corpus_h2`, each pass | 5,306 |
     | `//core:stress_suites` / `stress_suites_h2` | 9,443 / 4,723 |
     | `//core:core_tests_integration` / `_h2` / `_sqlite` | 2,976 / 2,970 / 2,937 |
     | `//core:iq_parity_test`, `cypher_parity_test`, `cypher_parity_native_test`, `sql_parity_test` | 8,503, 5,897, 5,917, 2,130 |
     | PCT: DuckDB's five lanes, `pct_h2`, channel B's six | 2,512, 491, 1,731 |
     | The rest of `//core/...` | 2,364 |
     | **All of it, distinct** | **66,994** (B 1, L 8, M 2,741, Q 64,244; 2,752 models) |

     *Left out, and why.* The six Postgres lanes (`iq_parity_postgres_test`, `cypher_parity_postgres_test`,
     `sql_parity_postgres_test`, `postgres_arm_test`, `sql_island_postgres_test`, `store_writes_postgres_test`) ran and
     passed, but their model text carries the server's port, so the model's id moves every run: no stable key, and their
     questions are the non-Postgres parity lanes' (with the model id set aside, their counts agreed between the runs too). The
     same goes for 96 keys of `core_tests_integration` (30 on each of its three lanes) and `core_tests_server` (6): a model
     holding a temporary path. PCT on
     SQLite, Postgres and the cloud lanes, and anything outside `//core`, `//spec` and `//pct`, were not run: the brief did not
     ask for them.

   - **Stable.** Two complete runs, A and B, of the same patched tree (the corpus passes forced to run again by the flag, the
     tests by `--nocache_test_results`), 147,657 rows each over 53 JVMs. Within a run no key has two vectors. Across the runs,
     of the 66,994 keys in both, **no count differs**. Only the Postgres-and-temp-path keys above (16,775) exist in one run
     and not the other, and those are not frozen. 72 lowering ids moved (one per row): each a corpus aggregation-aware test
     whose lowered `VALUES` holds the host's fresh `executionTraceID` UUID, 18 tests on each of the 4 passes; those ids are
     frozen as `~moved`, and the counts are. The first attempt had three keys with two vectors, from a label applied too
     widely (a test's name on the setups its first run prepared), fixed by naming the setups' own questions `setup:`; the two
     runs above are of the fixed patch. Nothing had to be run serially: a scope belongs to the thread that asks its question,
     and every shared memo is per query, boot's row or the `L` row.

   - **Counting changes nothing.** The patch also holds a tap at the JDBC seam (`base/SqlTap`, the seam's four sends: length
     and hash of every statement in order). A control run applied the tap alone (`git apply
     --include='*JdbcStatements.java' --include='*SqlTap.java'`). Against the probe's run, over 5,731,686 statements in 48
     processes, 42 processes' statements are identical in order, one (`core_tests_exec`) identical in another order (as it is
     between A and B), and the other five differ at exactly the positions where A differs from B (the UUID above, a temporary
     path). `//core:update_ladder_*` (the SQL pins) and the corpus rosters' `update_rcorpus_*` stayed green with the patch.
     The only test the patch fails is `//core:guardrails` (the probe's static collections, `model` and `lowering` reaching
     `base`'s new class, reflection), and the tap alone passes it.

   - **Frozen**: [`rust/oracles/identity/`](../../rust/oracles/identity): `hits.tsv.zst` 1.3 MB (20.6 MB of text),
     `mir-ids.tsv.zst` 2.4 MB, `mir-store.tsv.zst` 5.1 MB (816 MB of text), each with its SHA-256 in `MANIFEST.tsv`. Small
     enough that nothing went to the archive outside git.

   - **`MirJson`: what was missing, and what is frozen.** `rust/oracles/mir/*` (phase 0 step 4 and phase 1) and
     `//parser-equivalence:round_trip_proof` hold the seams, not the questions: a dialect's input and answer deduplicated
     by content, with no way back to the model and query, and the protocol JSON's round trip. "The corpora through a Rust CLI"
     needs, for a question, the trees Java lowered, so the probe takes `MirJson.query` (and `MirJson.dml`) of each
     `Lowerer.lower` and `lowerStoreWrite`, per row, in order: 146,594 lowerings, 39,266 distinct. `mir-ids.tsv.zst` is
     the question-to-ids map, `mir-store.tsv.zst` the text of each id. 2,774 lowerings have no text: `MirJson` refuses a
     tagged value or list (2,770 lists, 4 values; phase 1 notes the values) by design, and they are the row's
     `!IllegalStateException:...` entry, to be compared by the same refusal. The dump is of the lowering's own answer, before
     `PlanMaker`'s `EnumValueTables.apply` and `BodyDriver`'s post-processing.

   - **What §1.1 did not say, or said too strongly.**
     1. The (a′) column heading "the lookup must hit" is too strong for these tables: most lookups miss by design
        (`StoreResolver.aggReads` 1,086,703 of 1,088,261, `StackBuilder.leaves` 53,420 of 54,640, `Lowerer.calCtx`,
        `InnerDemand.inQueryReads`, `DateSplit.*`), the node simply having no such fact. §1.1's prose is right ("a miss changes
        behaviour") and that is the hazard: a lost entry looks like an absent fact.
     2. `SpecCompiler.memo` is not purely class (a): it is also `compileReachable`'s visited set, its cycle break
        (`SpecCompiler.java:135-147`). The port needs the identity, not only the speed.
     3. `TypedUserCall`'s `origin ==` was not reached by any question here (one unit test reaches it). `Evaluation.equals`'s
        was reached 804 times, all false. The one that works is `Evaluation.Site.equals` (746,151, all true): `ObjectSites.sites`
        keys. `ObjectSites.nodes` is confirmed dead on every set: no lookup, scoped or not.
     4. `ClassSources.routedSources` and `perRoutes` count the same in all 4,907 rows, so on these sets a routes list seen
        again always finds its inner key: one memo in effect.
     5. Never fired: `ModelBuilder.findAssociationAtClass`'s `!=` (it needs two injected ends), the `indexed` arm for a
        `LegacyMappingDefinition`. `TableIndex.inSchemas` fired 3 times. These sites' behaviour is not in the oracle.

   - **For the Rust side.** A Rust counter per name in the table, at the same sites, and a CLI that asks the question a row
     names. A row reproduces when the CLI compiles the model and asks exactly the doors of its `doors` column on a context with
     its `use`; the corpus rows need the sources and the test FQN, the `vs:` rows a name first. `whereZones` has no Rust table
     (ruling 3): its counts are for reading only.

   **Step 0 redone on the merged tree: done 2026-11-11, no production Java changed** ([`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md)
   §10, rulings 1 and 8; §5's steps 0 and 1). The first freeze above was made on the old tree, whose `driver` and `judge` `main`
   has since deleted; this redoes it at `1ea8fbf45` (core and `base` as of the merge of `main` at `c4a39e06d`, `9c08abbc7`) and
   adds the plan oracle. Everything above stands as the record of the first freeze; where the two differ, this entry is the
   oracle. The probe was applied to a clean tree, run and reverted with `git apply -R` of the same patch, never across a
   commit; the control likewise.

   - **The probe, retargeted** ([`rust/tools/identity-hits-probe.patch`](../../rust/tools/identity-hits-probe.patch), replaced:
     124 edits to 40 files of core, `spec/corpus.bzl`'s run flag, and `base`'s `IdentityProbe` and `SqlTap`). The first
     freeze's edits were re-checked by their exact text against the merged sources; 99 applied unchanged, and what moved with
     `main`:
     1. *The doors.* `TypedQuery.lower` is the product statement road now (`ProductStatements`) and keeps its door;
        `TypedQuery.resolve` is gone; `executionPlan` and `projectPlan` meet in `TypedQuery.planned`, the product query's one
        planning entry, whose door is `executionPlan@<runtime>[,<features>]` or `projectPlan@<runtime>`. `Execution.run` is one
        statement over that and carries no door (the first freeze's `run@<runtime>,<establish>`, which nested `executionPlan`).
        A test body's planning is `TestPlanner.plan` (`Execution.runProgram` with `BodyDriver`, the first freeze's door, is gone):
        `testPlan@<runtime>,<judge>,<rules>[,edge][,<features>]`, the judge `HOST`, `DATABASE` or `BOTH`, the rules `LITE` or
        `COMPILED_PURE_COMPAT`, `edge` when the compatibility edge was handed; `TestPlanner.planAhead`'s is `testPlanAhead@...`.
        The first freeze's dialect class is dropped from the name: it is a function of the model and the runtime, both in the
        key. `TypedQuery.withBody`'s copy keeps the query's scope (the lift and the unread lets are the same question).
     2. *The runners' names.* `PureTestRunner` plans a package's setup inside `runFixture` (`runSetup`'s `planBody`) and an
        on-demand fixture in `provideFixtures` (`planProgram`); both are labelled `fixture:` there.
     3. *The lowering's MirJson hook.* `Lowerer.lowerStoreWrite` gained `main`'s `RunScope` line; the hook is unchanged.
     4. *The SQL tap.* Nine of the JDBC seam's sends are tapped now, not four: `main` added typed rows and reported rows
        (stamped as a query is), a statement's columns, a prepared statement's description, a file read and a streamed
        insert. The recovery statements (a connector's constants) and the bulk loader's rows are not.
     5. *The new sites* (below) and *the plan oracle*: `IdentityProbe.plan` and `testPlan` record each plan's JSON, two new
        columns of a row.

   - **The sites on the merged tree.** The first freeze's javac census (every reference comparison and identity collection,
     attributed over core, `base`, `json`, `arrow_ipc`, 0 errors) run again at `1ea8fbf45` and matched to the old one by
     (file, enclosing method, text). Of §1.1's 33 identity collections all 33 stand, 13 at a moved line (`SpecCompiler` 46→48,
     `Typer` 108/118→112/122, `Overloads` 361→365, `UserCallInliner` 114→116, `NameResolver` 1388→1395, `ClassSources`
     320→333, `StoreResolver` 2216→2251, `Lowerer` 1166/2042→1206/2082, `ObjectSites` 16→24; the census's lines, of which
     §1.1 cites a few one off). Of its classified comparisons 29 stand where they were, 31 moved a
     few lines (`ModelBuilder`'s sixteen `indexed` arms 380-402→382-404 and `findAssociationAtClass` 786→798,
     `UserCallInliner` 136/268→138/283, the (e) sites of `VerdictSql`, `KeyedPivot`, `Lowerer`, `Fold`, `RelOpTranslator`,
     `FoldChecker`, `InferenceKernel`), and 3 went: `resolver/RawGridSchema` is gone on `main` (a raw grid is a keyed plan
     step now), with its 8 comparisons, 3 of them (e). The ten dialect shims' `d == rust` went with `main`'s `forServer`. In
     scope now: 36 identity collections and 438 reference comparisons (the old scope's 424 and `testplan`'s 14); `setup` and
     `testdatagen` have none. Added, each classified as §1.1 does:

     | Site (merged tree) | What | Class | Counted as |
     |---|---|---|---|
     | `testplan/TestKinds.java:76,78`, read at `TestDoor.java:163` (`byStep`) | an effect or seed step (an `ExecutionPlan.Node`) → its ledger texts, re-keyed by the step's place | (b): plan nodes are pure data, so two equal effect steps are equal records and must stay two (a map by content would merge them and `byStep`'s size check would refuse the body). The miss is loud, not silent. `testplan` is re-expressed (ruling 6): keying by the step's index, as `TestKinds.frameRuns` already does, removes the identity | `TestKinds.effects`, `TestKinds.seeds` (the reads); `TestKinds.effects.put`, `.seeds.put` (a step put twice: never) |
     | `testplan/BodyClass.java:231`, read at `:236,238` | a frame's query lambdas, by instance: the store scan descends into these alone | (b), as `SyntheticHeads.valuesLambdas`: an equal lambda handed elsewhere "runs nowhere" | `BodyClass.frameQueries` |
     | `testplan/SqlTextVerdicts.java:176,182,396,404` | the SQL-text collector's sentinel texts (`new String(...)`, "compared by identity, never a text a program spells") | (b): a token, as `Evaluation`'s `new Object()` origin | `SqlTextVerdicts.token`, `.goldenToken`, `.batchToken` |
     | `planner/ProgramFrames.java:235` (`pastes`) | how many times a frame's chain stands in the body, by reference: "a pasted read places the frame's chain itself" | (c) | `ProgramFrames.pastes` |
     | `testplan/TestPlanner.java:52,181`, `BodyClass.java:259,297,713`, `BodyDriver.java:122` (`withPlan`), `HostAsserts.java:355`, `compiler/spec/RelationCountAsserts.java:45,57`, `ResultEnvelopeSplice.java:669`, `planner/PlanAllocations.java:288`, `EnginePlans.java:105`, `sql/SqlRewriter.java:108` | hand back the original if nothing changed | (d), 13 | not counted, as before |
     | `sql/dialect/QueryBlocks.java:37,38,41,48` | the alias's query blocks | (d), 4: a dialect helper, in Rust since the merge's replay (`query_blocks::each`) | not counted |
     | `testplan/HostAsserts.java:350` (`program == env`), `SqlTextVerdicts.java:209` (`at == env`), `DatabaseJudge.java:309` (`fe == fa`, two `Type.Primitive` constants under `Type`), `lowering/Lowerer.java:2503` (`parent.children().get(0) != n`) | which did I pick, which child am I | (e), 4. The first two rely on `withPlan`'s (d) handing back `this`; the third is the database judge's (ruling 4) | not counted |

   - **What was counted**, summed over the frozen rows, beside the first freeze (a row counts a question once):

     | Class | Table or site | Hit / true | Miss / false | Rows | First freeze |
     |---|---|---:|---:|---:|---|
     | (a) memo | `SpecCompiler.memo` | 3,031,740 | 245,638 | 37,564 | 1,582,730 / 240,191 / 34,507 |
     | (a) memo | `Anchors.memo` | 152,740 | 5,235,155 | 52,376 | 134,771 / 5,305,268 / 48,778 |
     | (a) memo | `Anchors.spaceMemo` | 31,613 | 472,818 | 52,589 | 26,351 / 434,887 / 48,987 |
     | (a) memo | `ClassSources.routedSources`, `perRoutes` (each) | 14,859 | 8,824 | 4,966 | 12,354 / 7,207 / 4,907 |
     | (a) memo | `ContextReading.scoped` | 1,786,100 | 379,866 | 14,428 | 4,018,844 / 667,100 / 14,254 |
     | (a) memo | `ContextReading.timeZone.seen` | 3,974 | 1,504,862 | 21,468 | 3,834 / 2,247,049 / 19,647 |
     | (a′) side table | `whereZones[not-in-rust]` | 11,730 | 6,643 | 6,290 | 9,428 / 5,700 / 6,399 |
     | (a′) side table | `DateSplit.ctxStrips` | 56 | 5,800 | 36 | 36 / 3,768 / 36 |
     | (a′) side table | `DateSplit.dateRenames` | 346 | 5,454 | 36 | 226 / 3,542 / 36 |
     | (a′) side table | `StackBuilder.leaves` | 2,333 | 73,452 | 5,881 | 1,220 / 53,420 / 5,775 |
     | (a′) side table | `StoreResolver.aggReads` | 2,211 | 1,193,754 | 27,255 | 1,558 / 1,086,703 / 24,599 |
     | (a′) side table | `InnerDemand.inQueryReads` | 328 | 2,844 | 687 | 220 / 2,094 / 591 |
     | (a′) side table | `Lowerer.calCtx` | 1,326 | 24,091 | 7,746 | 882 / 20,882 / 7,532 |
     | (b) query tier | `TypedUserCall.equals.origin` | 0 | 0 | 0 | the same |
     | (b) query tier | `Evaluation.equals.origin` | 0 | 4,424 | 240 | 0 / 804 / 12 |
     | (b) query tier | `Evaluation.Site.equals.origin` | 749,188 | 0 | 1,260 | 746,151 / 0 / 1,317 |
     | (b) query tier | `CallInstantiation.equals.frame`, `.origin` (each) | 1,280 | 0 | 84 | 3,334 / 0 / 104 |
     | (b) query tier | `UserCallInliner.callInstantiations` | 1,280 | 1,319,305 | 13,528 | 3,334 / 1,266,951 / 13,472 |
     | (b) query tier | `SourceSubst.untrackedLetNodes` | 4,400 | 2,452 | 237 | the same |
     | (b) query tier | `ContextReading.lambdaBound` | 768,414 | 1,016,177 | 12,769 | 714,195 / 2,271,789 / 11,172 |
     | (b) query tier | `SyntheticHeads.valuesLambdas` | 208 | 172,736 | 25,949 | 144 / 143,771 / 23,239 |
     | (b) query tier, **was (e)** | `ObjectSites.nodes` (below) | 822 | 232 | 17 | 0 / 0 / 0 |
     | (b) query tier, **new** | `TestKinds.effects` | 2,281 | 30,036 | 17,606 | |
     | (b) query tier, **new** | `TestKinds.seeds` | 11,664 | 20,653 | 17,606 | |
     | (b) query tier, **new** | `TestKinds.effects.put`, `.seeds.put` | 0 | 2,283; 11,913 | 864; 11,913 | |
     | (b) query tier, **new** | `BodyClass.frameQueries` | 138,766 | 213,534 | 22,972 | |
     | (b) query tier, **new** | `SqlTextVerdicts.token`, `.goldenToken`, `.batchToken` | 336; 4; 94 | 10,546; 10,878; 0 | 6,588; 6,588; 94 | |
     | (b) model tier | `model.ModelBuilder.indexed.*` (15 of its 16 arms fired, as before) | 73,173 | 11,500 | 16,791 | 61,458 / 7,905 / 16,589 |
     | (b) model tier | `model.PureModelContext.CheckedLayer` | 6,478,837 | 183,150 | 2,779 | 6,385,510 / 173,890 / 2,728 |
     | (b) model tier | `model.DatabaseDefinition.defaultSchemaTables` | 238,543 | 34,183 | 3,733 | 141,942 / 23,336 / 3,487 |
     | (b) model tier | `model.DatabaseDefinition.defaultSchemaViews` | 307 | 76,425 | 356 | 163 / 31,007 / 199 |
     | (b) model tier | `model.MappingDefinition.position` | 23,989 | 0 | 242 | 15,356 / 0 / 165 |
     | (b) model tier | `model.AssociationSynthesis.self` | 68 | 66 | 19 | 66 / 64 / 19 |
     | (b) model tier | `model.TableIndex.inSchemas`, `LiftedViews.*`, `ViewSignatures.expanding`, `MappingClosures.first`, `MappingPrePass.selfEdge`, `ScanRelations.pm` | | | | the same, each |
     | (c) query tier | `UserCallInliner.reducedTerms` | 2,769,826 | 17,027,637 | 52,673 | 2,436,879 / 15,330,022 / 49,041 |
     | (c) query tier | `UserCallInliner.countReads` | 25 | 263 | 9 | 19 / 143 / 9 |
     | (c) query tier | `Typer.pretyped`, `Typer.withPretyped.shadowed`, `Overloads.pretyped` | | | | the same, each |
     | (c) query tier | `InnerDemand.lambdas.seen` | 3,558 | 4,632 | 531 | 2,734 / 3,417 / 527 |
     | (c) query tier, **new** | `ProgramFrames.pastes` | 88 | 1,782 | 89 | |
     | (c) model tier | `model.NameResolver.resolvedViews`, `ModelNormalizer.adopted`, `ModelBuilder.findAssociationAtClass` | | | | the same, each |

   - **What ran.** The first freeze's targets, on the merged tree: `//core/...` (121 test targets now: `main` added the
     `*_judge_database` and `*_judge_both` variants of thirteen lanes), `//spec:corpus_duckdb` and `corpus_h2` (each a host and
     a database pass, 2,613 tests, 108 fixtures and 113 setups), PCT's DuckDB five, `pct_h2` and channel B's six: 145 test
     targets and the four corpus passes, each run at most four actions and two tests at a time (`--jobs=4
     --local_test_jobs=2`, PHASE1.md §6), `--nocache_test_results` and the corpus flag making every one run again. Each run
     took 23 to 29 minutes. Two targets fail with the probe, both rules over the source and neither over what is computed:
     `//core:guardrails`, as in the first freeze (the probe's own shape), and `//core:census`'s `HarnessDisciplineTest` (the test door's name sorts its feature list: a "sort site" in
     `TestPlanner`). Frozen rows by set (a question two sets ask is one row):

     | Set | Rows |
     |---|---:|
     | `//spec:corpus_duckdb`, each of its host and database passes | 5,418 |
     | `//spec:corpus_h2`, each pass | 5,418 |
     | `//core:stress_suites` / `stress_suites_h2` | 12,147 / 6,077 |
     | `//core:core_tests_integration` / `_h2` / `_sqlite` / `_judge_database` / `_judge_both` | 2,984 / 2,979 / 2,955 / 2,984 / 2,984 |
     | `//core:iq_parity_test`, `cypher_parity_test`, `cypher_parity_native_test`, `sql_parity_test` | 8,503, 5,897, 5,917, 2,130 |
     | PCT: DuckDB's five lanes, `pct_h2`, channel B's six | 2,495, 491, 1,730 |
     | The rest of `//core/...` (50 lanes, 22 of them judge variants) | 4,241 |
     | **All of it, distinct** | **73,411** (B 1, L 24, M 2,792, Q 70,594; 2,803 models) |

     Query ids: `t:` 31,615, `test:` 15,536, `service:` 18,249, `vs:` 4,535, `fixture:` 432, `setup:` 227. *Left out, and
     why:* as before, the Postgres lanes (`iq_parity_postgres_test`, `cypher_parity_postgres_test`, `sql_parity_postgres_test`,
     `postgres_arm_test`, `sql_island_postgres_test`, `store_writes_postgres_test`, and `main`'s `relation_to_one_postgres_test`)
     and the 30 keys of each `core_tests_integration` lane and 6 of each `core_tests_server` lane whose model holds a temporary
     path: 16,851 keys in each run, none in both, and with the model id set aside their counts agree between the runs, lane
     by lane. `//core:ladder_report` (a build action: the cache answered it in both runs, so its rows are the compile check's
     alone) is not frozen. `TestPlanner.planAhead` was reached by no lane in these sets, so the oracle holds no plan made
     ahead. The texts of `t:` ids are read from `rust/oracles/front/questions.jsonl.zst`: 31,438 of the 31,615 `t:` query
     rows (the other 177 are `compileAllBodies`' constant id, 50 rows, and 127 rows of texts newer than that oracle) and
     35,652 of the 37,112 rows with a `t:` model (50 of 2,664 distinct model texts are newer).

   - **Stable.** Two complete runs, A and B, of the same patched tree, 180,219 rows each, 90,262 keys each. Within a run no key
     has two answers (counts, MirJson ids, plan ids). Of the 73,411 keys in both, **no count differs, no lowering id moved and no
     plan id moved**. The first freeze's 72 moved lowering ids are gone: they were a corpus aggregation-aware test's `VALUES`
     holding the host's fresh `executionTraceID`, read back by the body driver after a statement ran; a test body is planned
     before it runs now. Every plan text's id was checked against its text (SHA-256 of its UTF-16 units), 59,552 texts in each
     run.

   - **Counting changes nothing.** A control run C applied only the SQL tap and a plan tap at the plan oracle's three sites
     ([`rust/tools/identity-control-tap.patch`](../../rust/tools/identity-control-tap.patch): no counting, no scope; each plan's
     masked id written in order beside the statements). Against A, over 6,986,471 statements in 72 processes: 6,969,583 in
     the same order, one process (`core_tests_exec_judge_database`) the same 531 statements with two adjacent ones swapped,
     and three (`core_tests_integration`, `_judge_database`, `_judge_both`) differing at 15 statements each, every one of which
     differs between A and B too (a temporary path). The swap is the lane's own: the control alone, run four times on that
     lane, sends the two in one order three times and the other once. The plans, per process as a multiset: 58 of 72 the
     same; 13 differ only where A and B differ too (the Postgres lanes' port, the temporary paths); `ladder_report` has plans
     only in C (the cache answered it in A). The control fails only `//core:guardrails`, by its plan tap's reflection (rule
     F1.11). `//core:update_ladder_*` (the SQL pins), the corpus rosters' `update_rcorpus_*` and both corpus verdicts stayed
     green with the probe.

   - **What moved against the first freeze, and why.** Matched one to one by key with the doors normalized (`run@R,E` and
     `executionPlan@R`; `runProgram@R,D,J` and `testPlan@R,J`): 49,774 rows, of which 33,576 count exactly as before and
     16,198 differently. By question:
     1. *Test bodies* (`testPlan` rows, 11,128): the body is planned whole once by `testplan`, where `BodyDriver` walked it and
        re-ran the inliner, resolver and lowering per statement and per assert side (PHASE3_SHIM_DESIGN.md §3.3). So the
        context reader is asked far less (`ContextReading.scoped` 3.0M/0.46M → 0.05M/0.08M on those rows, `lambdaBound`'s
        misses 1.7M → 22K, `timeZone.seen`'s 1.26M → 0.21M), while the inliner and the memo see the whole program
        (`reducedTerms` and `SpecCompiler.memo` grow; `SpecCompiler.memo`'s hits 1.43M → 2.81M), and the new tables appear.
     2. *`programFacts`* (4,752 rows, the corpus's): only `SpecCompiler.memo` moves (misses 39,202 → 33,828).
     3. *Product queries* (`executionPlan`, 313 of 29,772 matched): only `SpecCompiler.memo` (hits 706 → 1,454: the product
        statement road asks it again for a body it has typed).
     4. *Models*: 5 `buildModel` rows whose boot-layer check moved (`CheckedLayer` 11,955/18,060 → 0/70).
     Unmatched: 17,139 old rows, 23,567 new; 14,266 of the old find their partner when only the model id differs (`main`
     changed the stress suites' and PCT's sources, so their `s:` ids moved), 1,014 when only the doors do. The new rows are
     mostly questions `main`'s tests added (the judge lanes, `core_tests_testplan`, the stress suites' 2,704 more rows).

   - **What the first freeze said that no longer holds.**
     1. *`ObjectSites.nodes` is alive* (the first freeze's finding 3, §1.1's class (e)). `main` folded the test road's per-node
        ids (`judge/InstanceIds`, gone) into `ObjectSites`: "a construction the compiler builds after the inliner keys by its
        node". 822 hits and 232 misses in 17 rows: PCT channel B's four lanes and `core_tests_testexec` under all three
        judges. It numbers objects (`o1`, `o2`, ... or the test road's `i1`, ...) by node instance, so two equal constructions
        are two objects and the numbering order reaches the SQL: class (b), and the port needs it.
     2. `judge/InstanceIds` "stays Java" falls away with it (PHASE3_SHIM_DESIGN.md §10, question 13).
     3. The 72 `~moved` lowering ids, and with them the need for a mask (above).
     4. Findings 1, 2, 4 and 5 still hold on the merged tree: the (a′) lookups still miss by design; `ClassSources`' two
        levels still count alike in every row (4,966); `TypedUserCall`'s `origin ==` and `findAssociationAtClass` are still
        never reached, nor the `indexed` arm for a `LegacyMappingDefinition`.

   - **The plan oracle (new;** [`rust/oracles/plan/`](../../rust/oracles/plan), its `MANIFEST.tsv`**).** For every question
     the lanes enumerate, the plan Java made: a product query's `ExecutionPlan` where `TypedQuery.planned` makes it
     (`PlanJson`, v31) and a test body's `TestPlan` where `TestPlanner.plan` makes it (`TestPlanJson`, v11 over the product's
     v31), in each row in order. A plan's id is the SHA-256 of its JSON's UTF-16 units after masking run-specific values.
     *Masking:* the one candidate, the execution-trace comment's UUID (`testplan/ActivityComments` reserves one at planning
     under a verdict batch), is masked to the zero UUID; it applied **0 times** in both runs, and a search of run A's every plan
     and MirJson text for any UUID found none. The temporary paths and Postgres ports some plans hold are in their model's text
     too, so those keys are not frozen at all. Nothing else differed, so every frozen id is the hash of exactly what Java's
     writer wrote. *Sizes:* 51,337 rows with a plan: 25,740 with an execution plan (25,741 plans; 46 through `projectPlan`),
     25,597 with a test plan. Test plans by judge: `HOST` 17,651 rows (12,318 under lite's rules, 5,333 under the
     compatibility rules), and, **marked** as the database judge's in their doors, `DATABASE` 5,800 and `BOTH` 2,146 (ruling 4:
     not ported at first; frozen because the same runs made them). Distinct texts: 17,044 execution plans (424 million
     characters), 16,247 host test plans (30.2 billion: each stress-suite plan carries its 500 KB test data CSV several times
     over, about 2.5 MB a plan, and compresses about 900 to 1), 6,850 test plans only the database judge's rows reach (4.0
     billion).

   - **Frozen.** [`rust/oracles/identity/`](../../rust/oracles/identity), replaced (its MANIFEST says what moved):
     `hits.tsv.zst` 1.4 MB (25.8 MB of text, 73,411 rows, 69 tables), `mir-ids.tsv.zst` 2.5 MB (51,606 rows, 167,833
     lowerings, 40,613 distinct, 2,546 refusals: 2,538 tagged lists, 8 tagged values), `mir-store.tsv.zst` 5.3 MB (876
     million characters). [`rust/oracles/plan/`](../../rust/oracles/plan), new: `plan-ids.tsv.zst` 2.4 MB (every plan's id,
     both judges') and `execution-plans.tsv.zst` 3.5 MB (every execution plan's text). The test plans' texts are archived
     outside git, as the front oracle's full answers are, by the MANIFEST's rule (a text store in git when it is under 10 MB
     compressed and not the database judge's): `~/.local/legend-lite/oracle-archive/plan-test-plans-host.tsv.zst` (65 MB) and
     `plan-test-plans-database-judge.tsv.zst` (8 MB), each with its SHA-256 in the MANIFEST and in `plan-test-plans.sha256`
     beside it, each checked by decompressing it. Every file was checked against its MANIFEST row, every MirJson and plan id
     against a text, and every execution plan's text re-hashed to its id.

   - **For the Rust side, the plans.** A Rust planner reproduces a row when its writer's JSON for the question, masked so,
     hashes to the row's ids in order: the product doors' plans at switch 1, `testplan`'s at switch 2 (§5 of
     PHASE3_SHIM_DESIGN.md), the host judge's rows first. The ids are in git, so the comparison needs no archive; the archive
     is for reading a mismatch.

   - **The host judge's test plans in git, deduplicated (2026-11-11,** PHASE3_SHIM_DESIGN.md §10 ruling 18**).** Measured
     first: of the archive's 30.2 billion bytes, one 516,123-byte CSV (the stress suites' `testDataSetupCsv`) stands 31,494
     times in 10,498 plans (16.3 GB) and SQL strings take 4.5 GB more, but deduplicating whole JSON strings still leaves 4.9
     GB of plan text even from 64 bytes: whole sub-objects repeat across a suite's plans (the session, the seed steps, MIR
     trees). So the grain is the whole JSON value: a string, array or object of at least 8,192 bytes that occurs twice or
     more, nested ones too, is stored once under its key (its text's id, the plan's rule), and its place holds a reference,
     U+0001, the key's 64 hex digits, U+0001, a character Java's compact JSON writer never writes and the archive never
     holds. 26,551 values; 154 MB of plan text and 91 MB of values left, in independent 2 MiB zstd frames so that one plan
     reads only its own frames (65 to 83 ms a plan from a fresh reader, a median 5.6 MB decompressed). The threshold is the
     measured smallest (the four files' bytes: 256 17.1 MB, 1,024 11.8, 4,096 10.3, 8,192 10.1, 16,384 10.3). In
     [`rust/oracles/plan/`](../../rust/oracles/plan): `test-plans-host.tsv.zst` 6.0 MB, `test-plan-values.tsv.zst` 3.9 MB,
     `test-plan-values-index.tsv.zst` 0.2 MB, `test-plan-frames.tsv` 13 KB, 10.1 MB together; the format, the writer, the
     reader and the check are [`rust/tools/test-plan-texts.py`](../../rust/tools/test-plan-texts.py) (a tool beside the
     probes, not a probe: reading the oracle needs it). **Lossless:** all 16,247 plans rebuilt, each hashing to its id,
     every value to its key, the rebuilt stream's SHA-256 the archive's (`17af882a…`), the ids exactly the host rows' test
     plan ids; the writer run twice wrote the same bytes. A host mismatch is read from git now (`test-plan-texts.py read`);
     the archive stays, as the source, and the database judge's plans stay in theirs only.

1. **`identity`, `Type`/`ExprType`; the `ValueSpecification` family to `Arc`.**

   - **The source tree's records are `Arc` (done 2026-11-11,** the design's §6 ruling 1**).** The generator
     (`FrontCodegen`, `//core:front_records_rs`) holds every record that is a `ValueSpecification` node -- the sealed
     parent's 25 records and `ColumnInstance`'s 2 and `TypeAnnotation`'s 4, 31 -- as `Arc<R>` wherever a slot or a
     sealed parent holds it, and their 19 list components as `Arc<[T]>`. Every other record stays `Box`, its lists
     `Vec`: a record a node holds that is not itself one (`KeyExpression`, `NewInstance.KeyBinding`,
     `GraphFetchLiteral.Node` and `SubTypeNode`, `PathLiteral.Segment` and its arguments, `RelationShape.Column`, the
     GraphQL island's records, `SourceInfo`, `TypeExpression`, `Multiplicity`, a stereotype), and an element's list of
     value specifications (a function's body). Forced outside the family: `PClassMappingFunction` and
     `PFunctionAssociationMapping`, whose `function` and `bodyLambda` are family records (`Option<Arc<_>>`). A map on a
     node is refused by the generator until its shape is ruled (none exists). The Java reader (`FrontRecords`) did not
     change.
   - **The parser.** A list is built as a `Vec` and frozen into its `Arc<[T]>` (`nodes.rs`' helpers keep their `Vec`
     parameters). The service grammar's signed-literal fold is rewritten as Java's `withChildren`: the same node or
     list back when nothing changed, a new one with the variant's losses when something did. A quoted form's `original`
     aliases its call, as Java's does; an assertion's lambda is rebuilt with its span extended. **One `Arc::get_mut`**:
     `parse_parenthesised` marks the call it has just parsed `grouped` (its `)` comes after it is built; nothing else
     holds it yet: the one node the parser clones and keeps while it reads on, `parse_key_value`'s at the engine's
     dialect, was built before, never the one returned here. A shared one would fail the `expect`, loudly, never
     silently). `Arc::unwrap_or_clone` moves the parts of a node just built (a move, as the count is one) in
     `parse_lambda`, a property over an element pointer read as an enum value, and `signed_literal`.
   - **No answer moved.** The three front differentials as before, every answer byte-pinned: the lexer 52,143 of
     52,143; the four doors 110,044 identical and 552 listed of 110,596; `document` and `lambdaJson` 29,848 and 216 of
     30,064; 0 differ. `//core:front_shim` the same two counts, 0 differ. A mutation fuzz (a scratch harness, one seed:
     about 12,000 of the oracle's texts, each and three mutations of it, at every door: 275,040 answers) gave every
     answer's form the same SHA-256 before and after, no panic.
   - **The parser's speed, natively** (release, no FFI, no JVM: a scratch harness over `lite_front::doors`, the oracle's
     every ask on one thread of `PARSE_STACK`, the records released inside the time; before and after alternated twice).
     Totals in ms, before → after. The model doors, the last of three passes (load 3.5 falling to 1.5):

     | | round 1 | round 2 |
     |---|---|---|
     | model texts, parse (`pmcd`, 29,188 a dialect): lite's | 1,812 → 1,846 | 1,788 → 1,800 |
     | the platform's | 1,793 → 1,833 | 1,771 → 1,788 |
     | the engine's (with the emitter's judge) | 2,410 → 2,433 | 2,381 → 2,350 |
     | parse and codec, lite's (the shim's model door) | 2,537 → 2,568 | 2,504 → 2,501 |
     | `document` (parse and emit) | 2,225 → 2,225 | 2,199 → 2,162 |

     The expression doors, whose totals are small, the least of ten passes (load 4.4-4.6):

     | | round 1 | round 2 |
     |---|---|---|
     | `spec`, every dialect (22,151) | 43.4 → 48.4 | 43.9 → 48.1 |
     | `lambda` (876) | 11.0 → 13.1 | 11.1 → 13.0 |
     | `lambdaJson` (parse and emit) | 12.9 → 15.0 | 13.0 → 14.8 |

     So the model texts' parse is 0.7-2.2% slower at lite's and the platform's dialects (p50 the same to 0.0003 ms, p95
     1.7-2.6% higher) and -1.3% to +1.0% at the engine's, the rounds differing by 1-3%; an expression's parse is 10-20%
     slower, about 0.2 µs a `spec` query and 2.4 µs a lambda. **Allocations**, counted in one pass: `spec` 48.2 → 51.3 an ask, `lambda` 303.5 →
     339.1, `pmcd` at lite's 1,544 → 1,596, at the engine's 1,693 → 1,687. A list frozen from its `Vec` is a second
     allocation and a copy, and an empty `Vec` frozen is one where it was none (`Arc::default()` allocates nothing); the
     counts' atomics are the rest. Not changed here, and not measured: freezing an empty list as `Arc::default()` (one
     shared empty list, as Java's `List.of()` is) and building a short list straight into its `Arc<[T]>` (both done the
     same day, "The flip's cost won back", below).
   - **Gates.** `bazel test //... --keep_going --local_test_jobs=2` against `rust/BASELINE.tsv`: 567 targets, 186
     executed; every target the baseline passes passing but two that timed out while the machine was loaded (load
     13-15, 3.5 GB of swap in use); gone the 3 ledgered; new 18, the port's, passing. The two,
     `//core:stress_suites_h2` (3,702 s) and `//parser-equivalence:parser_parity` (3,209 s, its 45 tests passing), pass
     on a quieter run of the same inputs (689 s, 190.5 s). `parser_parity`'s counts as at `bcf60ed8f`: 422 pins, line
     agreement 415 of 421, column exact 337; the sentinel 2,217 matched of 2,217, lenient 0; the composer sweep's 6,755
     sources, 0 mismatched; own corpus 3,025, 0 diffs. `:round_trip_proof` and `//core:front_reader_test` pass. `cargo
     test --workspace`, clippy `-D warnings` and `fmt --check` clean.
   - **Slice 1a: the foundations, `identity` and `Type` (done 2026-11-11;** [`PHASE3_CRATES.md`](PHASE3_CRATES.md)**).** No
     Java production code changed, and nothing calls the new crates yet.
     - *The crates.* `PHASE3_CRATES.md` maps phase 3's crates: one per layer of `tools/deps/core-layers.txt` that phase 3
       ports, `door` merged into `builtin` (an exact merge), `compiler` split into names, element and spec in that order
       so that F cannot reach G (four Java edges against the order are listed for their slices). Made now: `lite-base`
       (the layer `base`), `lite-types` (`compiler_element_type`) and `lite-guards` (tests only). `lite-guards` holds
       `rust/lite-guards/crate-layers.txt` exactly against every crate's Cargo.toml and, under Bazel, each library's
       genquery, every edge of it within the layers file (a crate may reach less than its Java layer, never more), and
       the sources to the arena ruling's two rules: `unsafe` only in `lite-base/src/arena.rs` and `lite-ffi`, every
       other crate root `#![forbid(unsafe_code)]` (added to `lite-javacompat`, `lite-json`, `lite-sql`, `lite-dialect`;
       `lite-front`'s waited on its own work, and was added when its exemption was lifted, below), and a pointer turned
       into an address only in `lite-base/src/identity.rs`.
       `lite-sql` gained Java's `SqlSource.Pivot.SEPARATOR`, `presented` and `SqlExpr.TDS_NULL_CELL`, which the type
       layer reads from the `sql` layer.
     - *The allocator* (`lite-base/src/arena.rs`, hand-written, no crates.io dependency): 298 lines, 203 of code. A bump
       through chunks that never move (4 KiB doubling to 1 MiB, each 16-aligned; a value past a quarter of the next chunk
       or aligned past 16 gets a chunk of its own; every value at least one byte, so two `alloc`s of a zero-sized record
       are two objects, and every empty slice is the one `&[]`, as Java's `List.of()` is one object); the sealed `Alloc`
       trait (`alloc<T: Copy>`, `alloc_slice`, `alloc_str`, `alloc_from_iter`, which refuses an iterator that lies about
       its length); `QueryArena`, `Send` and not `Sync` (both held at compile time), with its keep pool (`keep`, for a
       `Box` SQL tree or an `Arc` source node, dropped with the arena); `ModelArena`, `Send` and `Sync`, a mutex on the
       bump state and the value written outside it. Its `unsafe`: 10 blocks, 2 `unsafe impl Send` and the keep pool's one
       `unsafe fn`, with 12 `SAFETY:` comments (`clippy::undocumented_unsafe_blocks` denied). 21 tests, 12 of the arena
       (alignment to 4,096, zero-sized values, empty slices, copies, an iterator that allocates and two that lie, a 16 MB
       value, chunk growth over 6.4 MB, the keep pool's 1,001 drops, a query arena moved to another thread, eight threads
       on one model arena) and 9 of identity. **Miri was not run**: the pinned toolchain (1.99.1, stable) has no `miri`
       component. The module avoids the shapes stacked borrows refuse: chunks kept as `alloc`'s raw pointers, the keep
       pool's boxes leaked to raw pointers and rebuilt only to free them.
     - *identity* (`lite-base/src/identity.rs`): `same` over `Identity` (an arena record, slice or text; an `Arc` node or
       list), `Addr` (no order, no text, no number), `IdMap` and `IdSet` (lookup, insert, remove, no iteration; an `Arc`
       key kept alive), `Origin<'q>` (of a source node, which the query's keep pool then holds, or fresh: a byte of the
       arena). The design's §1.5 item 3: equal but not same, same after a copy, a `Filter` rebuilt with equal children
       not same, a copied list not the list.
     - *`Type<'a>`* (`lite-types`): Java's family as one `Copy` family with a lifetime, a leaf inline and a structural
       type a reference to its arena record; covariant, proved by a function that compiles only so and by the static
       late-bound schema beside a query's types; at most three words. Every operation of the layer that needs no later
       layer is ported (PHASE3_CRATES.md §4 lists them); `Multiplicity.from`, `PlatformTypes.eraseTdsRow`,
       `handleRowClass` and `isStatementOnly` wait for the layers they read (`protocol`'s records, `builtin`, `model`),
       and subtyping is the model's in Java (`ModelContext.isSubtype`), so it is not invented here.
     - *The differential.* `rust/oracles/types/TypeOracle.java`, run on core's built jars, froze Java's answers in
       `type-facts.tsv` (MANIFEST row; two runs byte-identical): 26,429 lines over 80 ops -- 356 types (every primitive,
       every `PlatformTypes` constant as a class, every `byFqn` name, the carriers with zero, one and two arguments,
       function, relation and schema-algebra types), 17 multiplicities, 20 decimals (Java's `int` wrapping included), 536
       strings; every type against every type for equality; every refusal by its exception and message.
       `//rust/lite-types:type_differential_test` builds each type in both arenas and holds every line: **26,429 of
       26,429 identical**, each op's count the oracle header's.
     - *Gates.* `cargo test --workspace`, `cargo clippy --workspace --all-targets -- -D warnings` and `cargo fmt --check`
       clean; the four new targets (`//rust/lite-base:lite_base_test`, `//rust/lite-types:lite_types_test`,
       `:type_differential_test`, `//rust/lite-guards:guards_test`) in `//gates:core`. `bazel test //... --keep_going`
       at `000520ef1`: 571 targets, 569 passed and 2 skipped (the baseline's two); of `rust/BASELINE.tsv`'s 550 passing
       targets every one passes but the three gone with their code and ledgered in `rust/RETIRED_TESTS.md`
       (`//core:core_tests_ide`, `//core:core_tests_lexer`, `//docs:update_dialect_capability_test`).
   - **The flip's cost won back, and `lite-front` under the source guards (done 2026-11-11,** the owner's ruling 20,
     [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10; `4cb1a8df5`, `2cd2b2a7e`**).** Every empty list of a node is the one shared empty list, `Arc::<[T]>::default()`
     (std's one static, no allocation), as Java's `List.of()` is one object; a list whose length is known is built
     straight into its `Arc<[T]>`, one allocation and no `Vec` first: `nodes::IntoList` (a `Vec`, an array, a list
     already frozen) and `nodes::list_of` (an iterator of known length), the helpers taking an array where the parser
     wrote `vec![..]`, and a call's receiver and arguments, an arithmetic run's operands, `.all()`'s class and dates, a
     range, a table reference and a grammar call's parameters built so. The service grammar's signed-literal fold makes
     a list only at its first changed value (the flip had it copy every list it visited). **No answer moved:** the
     mutation fuzz's 275,040 forms the same SHA-256 before and after (and the flip's own), every frozen question as
     before (the difference list's 768 asks exactly), the front differentials and `//core:front_shim` as before.
     **The speed**, natively (the flip's harness; three builds alternated: before the flip, the flip, now; load 2.3-2.7),
     total ms, before the flip / the flip / now:

     | | round 1 | round 2 | round 3 |
     |---|---|---|---|
     | `spec`, every dialect, least of ten passes | 42.3 / 44.4 / 42.7 | 42.7 / 44.2 / 43.1 | 42.1 / 43.9 / 42.6 |
     | `lambda` | 10.70 / 11.49 / 10.90 | 10.68 / 11.44 / 10.94 | 10.57 / 11.34 / 10.79 |
     | `lambdaJson` (parse and emit) | 12.62 / 13.39 / 12.69 | 12.66 / 13.31 / 12.77 | 12.42 / 13.20 / 12.59 |
     | `pmcd` at lite's dialect, the third of three passes | 1,743 / 1,798 / 1,764 | 1,777 / 1,820 / 1,795 | |
     | the platform's | 1,724 / 1,786 / 1,755 | 1,761 / 1,810 / 1,789 | |
     | the engine's | 2,344 / 2,365 / 2,327 | 2,383 / 2,386 / 2,373 | |
     | parse and codec, lite's (the shim's model door) | 2,457 / 2,488 / 2,463 | 2,496 / 2,525 / 2,493 | |
     | `document` (parse and emit) | 2,157 / 2,163 / 2,145 | 2,188 / 2,193 / 2,170 | |

     So of the flip's cost on this run (`spec` +3.5-4.9%, `lambda` +7.1-7.4%, `lambdaJson` +5.1-6.3%, the model texts
     +2.4-3.6% at lite's and the platform's dialects), about three quarters is won back: `spec` +0.9-1.3% over the
     unflipped parser, `lambda` +1.9-2.4%, `lambdaJson` +0.6-1.4%, the model texts +1.0-1.8%, the engine's dialect,
     the codec and `document` -0.8% to +0.3%. (The flip's own run, at load 4.4-4.6, measured its expression doors 10-20%
     slower; the same flipped build is 4-7% slower here.) **Allocations an ask**, one pass, before the flip / the flip /
     now: `spec` at lite's dialect 48.2 / 51.3 / 48.7, the platform's 27.2 / 29.1 / 27.8, the engine's 38.0 / 40.1 /
     39.3; `lambda` 303.5 / 339.1 / 306.5; `block` 31.6 / 34.4 / 32.4; `pmcd` at lite's 1,544 / 1,596 / 1,557, the
     platform's 1,553 / 1,605 / 1,566, the engine's 1,693 / 1,687 / 1,647. What remains is a list of unknown length
     (a call's arguments, a lambda's body, a collection's values), built as a `Vec` and frozen: two allocations where
     the unflipped parser made one. **The guards:** `lite-front`'s exemption from the arena ruling's source rules is
     lifted -- its `sources` filegroup handed to `//rust/lite-guards:guards_test`, its root `#![forbid(unsafe_code)]`
     (it holds no `unsafe` and no address conversion), the dated `CARGO_ONLY` entry removed, the list now empty.

2. **The model records, the platform's declarations and the text's door (slice 1b, done 2026-11-12;**
   [`PHASE3_CRATES.md`](PHASE3_CRATES.md) §6**).** No Java production code changed but the generators' second output;
   nothing calls the new crates yet. `ModelIndex`, its freeze and name resolution are the names slice's (step 2's rest).

   - *The crates.* `lite-error` (layer `error`, 257 lines: `LegendCompileException`'s phases, as the code has them --
     `RENDER` among them -- and the package's eleven classes as one record by kind), `lite-model` (`model`, reaching
     `lite-base`, `lite-front`, `lite-javacompat`; 4,632 generated lines and 4,310 by hand), `lite-builtin` (`builtin`
     and `door`, reaching `lite-error`, `lite-front`, `lite-model`; 3,317 generated and 4,918 by hand, 1,072 of tests),
     `lite-platform` (`platform`, reaching `lite-base`, `lite-builtin`, `lite-error`, `lite-model`; 2,450, and 945 of
     tests). `lite-values` is not made: nothing in `model`, `door`, `builtin` or `platform` reads `com.legend.values`
     (its records are `lite-front`'s). Each in `rust/lite-guards/crate-layers.txt` with its exact dependencies, the
     workspace, Bazel and `//gates:core`; each root `#![forbid(unsafe_code)]`.
   - *The model's records are generated* from the Java's by a third mode of `FrontCodegen` (`//core:model_records_rs`,
     held by `//rust/lite-model:update_generated_test` in `//:generated`): 190 types reached from `ParsedModel`,
     `NormalizedModel`, `Function`, `FunctionId` and `ClassMember` (153 records, 30 sealed parents, 7 enums, each enum
     with Java's `values`, `name`, `ordinal`, `valueOf`), each component an `Option` exactly where its source says
     `@Nullable`, with the lossless codec's writer, so both sides write the differential's canonical text from one
     schema. The model tier is `Arc` (PHASE3_DESIGN.md §6 ruling 1): a model record held as `Arc<R>`, a list
     `Arc<[T]>`, a map `Arc<[(K, V)]>` in Java's iteration order (every model map is a `LinkedHashMap`'s view: the
     differential's Java side checks it). **No model record writes its own `equals`** (searched: only `FunctionId` and
     `PoisonKey` write a `toString`), so every one derives `PartialEq`, and `Eq` and `Hash` where every component has
     them (126 of 190). A protocol record the model holds is `lite-front`'s.
   - *By hand in `lite-model`:* the converters, line for line -- `ModelFromProtocol` (the section index's imports, the
     spans, a parsed model's offsets), `FromProtocol`, `MappingFromProtocol`, `RelOpFromProtocol`,
     `MongoDeclarations` -- each throw Java's class and message (a converter's refusal named, as the door catches it by
     class); `FunctionId` and `SignatureMangle`; `ImportScope`'s builder; `ParsedModel`'s keys and positions;
     `RelationalIdentifier`, `JoinType`, `LogicalOp`, `ComparisonOp`, `SynthHat`, `SetId`, `DerivedPropertyNames`;
     `DatabaseDefinition`'s default-schema reads by identity (`lite_base::IdSet`, the schemas' and the flat lists sharing
     their records as Java's do). Left for the slice that first calls them: the methods the normalizer and the
     compiler call on `MappingDefinition`, `ClassMapping`'s witness-column names, `LegacyMappingDefinition`'s and
     `RuntimeDefinition`'s helpers, `RelationFunction.Col.bindSrc`.
   - *The text's door and the live differential.* `lite_builtin::door::parse` is `ModelFromText.parse`.
     `core/src/test/java/com/legend/frontoracle/ModelAnswers.java` asks Java's door every model text of the front
     oracle at every dialect it is asked at -- 87,564 asks over 29,188 texts; 74,292 answered (490,785 elements of 23
     kinds, 1,679,438 model records in sealed slots alone), 13,272 errors (`ParseException` 13,200,
     `IllegalStateException` 39, `UnsupportedOperationException` 33) -- and hashes each answer's canonical text (the front oracle's form: `A` and the record codec's JSON of the `ParsedModel`, every
     record and component, or `E`, the class, line, column and message). `//rust/lite-builtin:model_differential_test`
     holds Rust's door to every hash: **87,564 of 87,564 identical, on the first run**, with no list of differences.
     Java's hashes are frozen in [`rust/oracles/model/`](../../rust/oracles/model) (`answers.tsv.zst`, 1.4 MB, cut as
     the front oracle's; two Java runs byte-identical); the 87,564 texts (2.9 GB) are archived outside git
     (`model-texts-java.jsonl.zst`, 55 MB, its SHA-256 checked by decompressing it).
   - *The generators retargeted.* The two that write `builtin`'s Java tables gain a Rust output from the same inputs,
     so the two cannot drift at an upstream bump: `NativesGenerator --rust` reads `Pure.java` as `//spec:gen_natives`
     writes it and writes `rust/lite-builtin/src/natives.rs` (`//spec:gen_natives_rs`: the 891 constants' signature
     texts in the file's load-bearing order, each constant by its Java name as a `NativeId` -- so a constant the
     catalog lacks does not compile, as in Java -- and the 513 overload groups); `DynaFnGenerator --rust` writes
     `dyna_fn.rs` from the engine's registries (`//spec:gen_dynafn_rs`, 232 names). Both held by
     `//rust/lite-builtin:update_generated` in `//:generated`. The resources (`prelude.pure`, `engine-handlers.tsv`)
     are read by Rust as the same committed files (`include_str!`); `CoreImports.java` is the compiler's, the names
     slice's.
   - *By hand in `lite-builtin`:* `Pure` (the catalog parsed through the door at the platform's dialect on first read,
     its indexes, the lite vocabulary, the type FQN constants, the native classes and enumerations, the walled
     natives), `DynaFnDecisions` (its 191 decisions) with `DynaFn`'s methods, `EngineHandlers`, `Prelude`, `NativeFn`
     (the 21 families and `OperatorRun`), `SystemMetamodel` (its source written by the ported builders, byte for byte),
     `Subsumed`, `TdsLegacy`. Not ported: `DecisionProbe`, the untangle's measurement probe (a `ServiceLoader` hook, a
     no-op unless `LL_SHADOW` is set). `lite-platform` ports the whole package (`CoreFn`, `Feature`, `WalledBodies`,
     `DeclarationTable`, `Implementation`, `Registrations`, `ImplementationTable`, `PlatformPure`), with
     `ImplementationTableTest`'s, `DeclarationTableTest`'s and `FormOwnershipTest`'s cases as unit tests.
   - *The tables, held the same way.* [`rust/oracles/builtin/BuiltinAnswers.java`](../../rust/oracles/builtin) (a
     source program beside the frozen files, as the type oracle's is) dumps every table of `builtin` and `platform` one
     fact per line -- a record as the codec's JSON, a set Java keeps hashed written sorted -- and
     `//rust/lite-builtin:builtin_tables_test` and `//rust/lite-platform:platform_tables_test` write the same lines
     from Rust: **8,722 of 8,722** (the catalog with the dynafunctions, the handlers, the prelude, `Subsumed` and
     `TdsLegacy` 4,079; the families 2,741; the system metamodel 1,902) **and 5,028 of 5,028** (the platform: the
     declaration table over the catalog's, the prelude's and the system metamodel's functions, 1,078 ids; the
     implementation table over it and the registrations the platform holds; the Java tests' tables). Frozen with their
     MANIFEST, two runs byte-identical.
   - *Subtyping, held to the live Java (ruling 22).* `lite_model::subtyping` walks `PureModelContext.isSubtype`'s
     reach over class declarations; `lite_builtin::lattice` holds the boot layer's. `SubtypeProbe.java` asks the live
     Java's compiled boot model every ordered pair of its 509 class FQNs (with `Nil` and two absent names: 259,081
     pairs); `tests/subtype_live.rs` (ignored, run by hand: not frozen) holds the lattice to it. **The 366 children
     whose walk meets only FQN-spelled supertypes agree on every pair (186,294); the other 143 meet a supertype the
     prelude spells by its simple name under its section's imports** (`EngineRuntime extends Runtime`), which only
     name resolution answers -- held apart, not guessed, for the names slice.
   - *Gates.* `cargo test --workspace`, `cargo clippy --workspace --all-targets -- -D warnings` and `cargo fmt --check`
     clean. Bazel `test //... --keep_going` at `b73168539`: 581 targets, 579 passed, 2 skipped; of
     `rust/BASELINE.tsv`'s 550 passing targets every one passes but the three gone with their code and ledgered
     (`//core:core_tests_ide`, `//core:core_tests_lexer`, `//docs:update_dialect_capability_test`); 32 targets new
     since the baseline, the port's, all passing, ten of them this slice's. `ledger_check.sh c4a39e06d`: 80 rows ok,
     none missing.
   - *The ten fixed (the owner's ruling of 2026-11-12 on this slice's report: fix every Java behaviour that looked
     wrong, in Java and in Rust).* Each confirmed first -- what Java did, what it should do, and where "should" comes
     from -- then one commit per item, Java and Rust together, the tables re-dumped from Java (two runs
     byte-identical) and Rust held to them. (1) `PlatformPure.adopt` keeps the declaration's pre- and
     post-conditions; measured first, inert: no adopted declaration carries one (the boot layer adopts none; upstream's
     43 declarations at the platform's names carry none), so S94 and S89 cover it; a platform version with a condition
     is refused (`f206e51fa`, +70 table lines). (2) The six "dangling" FQNs each exist upstream at exactly that name
     (tds.pure, validation.pure, eval.pure, dbExtension.pure, extension.pure): they dangle only in the dump's table
     over the boot declarations, and spec's `ImplementationTableTest` holds the whole table to none -- no Java change,
     the dump says what its 16 are (`fd638cdce`). (3) `families()` lists `RowGetter` once (`f8d74a601`). (4)
     `OperatorRun`'s id map refuses an overload in two runs, `indexById`'s rule (`f2fefe45a`). (5) `RowGetter.of`
     reads applied spellings only, pinned for every getter (`013a80c24`). (6) The system source spells Pure's `'\n'`
     and has no blank line before the Database's `)`: five line breaks fewer, every value the same, positions alone
     moved; every path by which a system position can reach a frozen text was traced and none is taken (a raise's
     position, a plan's scope id, a function body's content id, the stores' key), the plan, identity and MIR oracles
     not regenerated (`5f88f8bb8`; builtin 8,722 -> 8,717 lines, platform 105 hashes). (7)
     `duplicates()` reports each id once (`d64f9a4c6`, one line). (8) A `JavaRoutine`'s class member is an owner and a
     property together (`e1092f457`). (9) `GroupAggregate` needs no `of`, held to its two readers (`fa7b21d88`). (10)
     `isBivariateMap` takes a resolved callee's id, never null (`793b86949`). Items 5, 8, 9 and 10 are invariants named
     and pinned, not wider types; 2 to 5 and 8 to 10 move no table line. The tables now: builtin 8,717 of 8,717,
     platform 5,098 of 5,098. Gates: `cargo test --workspace`, clippy `-D warnings` and `fmt --check` clean; Bazel
     `test //... --keep_going` on the tree of `5f88f8bb8` (item 6 not yet committed, as the stop condition asks) but
     for one comment line of `rust/oracles/builtin/MANIFEST.tsv` corrected after the run, which no target reads:
     581 targets, 579 passed, 2 skipped, every baseline target passing but the three ledgered;
     `ledger_check.sh c4a39e06d`: 81 rows ok, none missing (the governance test's two new cases ledgered).
   - *The frozen oracles re-measured after the ten (2026-11-12).* Item 6's tracing was then measured: step 0's probe
     (`rust/tools/identity-hits-probe.patch`, applying cleanly with no offsets) run once over the freeze's lanes at
     `d6c3f18cf`, in the verify worktree, `--nocache_test_results`, 27 min 55 s, the two probe-caused failures of the
     freeze and no other. **Of the 73,411 frozen keys, all 73,411 answered and equal, none moved**: 67,752 rows of
     counts, 167,833 MIR ids, 25,741 execution plan ids and 25,597 test plan ids, every id re-hashed to its text, the
     mask applied 0 times, every lane's key count run A's. The keys run R adds are the 16,851 the freeze left out by
     design (the Postgres lanes, the temporary-path models) and 24 of `//core:ladder_report`, which ran because its
     inputs changed (2 of its 26 keys are frozen, and equal). So nothing between the freeze at `1ea8fbf45` and
     `d6c3f18cf` -- the flip, the parser's last rulings, slice 1b and the ten -- moved a Java answer; no re-freeze.
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `013a80c247`,
     `5f88f8bb81`, `793b86949d`, `d64f9a4c65`, `e1092f457b`, `f206e51fa3`, `f2fefe45a3`, `f8d74a6015`, `fa7b21d883`.


   **The names slice: the model index and name resolution (done 2026-11-12;** [`PHASE3_CRATES.md`](PHASE3_CRATES.md)
   §7**).** Step D as the crate `lite-names` (`compiler/names`, the split's first part). No Java production code changed
   but the import generator's second output; nothing calls the new crate yet.

   - *Placement* (PHASE3_CRATES.md §7's table, measured by imports and qualified names): `NameResolver`, `BareNames`,
     `ResolvedNames`, `CoreImports`, `SynthFqn`, `ModelBuilder`, `SymbolTable`, `TableIndex`, `StoreLookups`,
     `RelationalKinds`, `DerivedProps` and `KnowledgeLayer` are D's (they reach `builtin`, `platform`, `model`,
     `protocol`, `error` and `compiler_element_type`'s `Type.Primitive`); `KnowledgeLayer.columnKind` (F's
     `RelationalTypeInference`), `StatementInline` (F's `ModelContext`, G's `Calls`, `SourceSubst`) and
     `LiteralMapUnroll` (G's `SourceSubst`) wait for their slices, and with them `Compiler.resolveQuery`, the query front
     door that runs them after the resolution. `DecisionProbe`'s hooks are no-ops unless `LL_SHADOW` is set: not ported.
     The guard took the line `split compiler names element spec` as it stood (it checks that a crate's part is declared,
     never that every part has a crate), so no guard changed.
   - *The crate* (`rust/lite-names`, 5,039 lines of source, 44 generated, 330 of unit tests; 950 of differential and
     live tests): the resolver (`resolver/`: the tiers, the call decision, every element and value-specification
     walker), the index (`model_index.rs`: registration, the lazy indexes, the include-closure store lookups, the view's
     main table and lift, the legacy sets by id), the kernel (`knowledge.rs`), the boot lattice (`lattice.rs`, moved from
     lite-builtin), `bare_names.rs`, `resolved_names.rs`, `synth_fqn.rs`, `derived_props.rs`, `relational_kinds.rs`.
     The walkers answer `None` for Java's `==` input and rebuild as Java's constructors rebuild, the convenience
     constructors' dropped components included (the list below). The records' own methods the resolver calls are where
     Java has them: the protocol records' in `lite-front/src/record_methods.rs`, the model's in
     `lite-model/src/relational_operation.rs`.
   - *The generator retargeted.* `ImportsGenerator <CompileContext.java> <out> --rust` writes
     `rust/lite-names/src/core_imports.rs` from the same `CompileContext.META_IMPORTS` (`//spec:gen_imports_rs`), held by
     `//rust/lite-names:update_generated` in `//:generated`.
   - *Identity, as step 0's census classified each D site:* `model.ModelBuilder.indexed.*` (b) is `same` on the slot's
     `Arc`; `ModelBuilder.findAssociationAtClass` (c) `same`; `model.NameResolver.resolvedViews` (c) an `IdMap` keyed by
     the schema view's `Arc`; `model.TableIndex.inSchemas` (b) an `IdSet`; `DatabaseDefinition`'s default-schema reads
     slice 1b's. Two facts the next slice relies on (the census of E and F, 2026-11-12) are pinned by tests: the index
     hands out the database's own view record from `findView`, `viewsOf` and every spelling (E's `LiftedViews` keys
     identity maps by it: `a_view_is_the_databases_own_record_from_every_lookup`), and holds the very records it is
     given, the boot layer's among them, a batch added again adding nothing (F's `CheckedLayer` recognizes them by
     identity: `the_index_holds_the_boot_layers_own_records`).
   - *Java's hash order* reaches no answer of D: every `HashMap` of `ModelBuilder`, `KnowledgeLayer` and `NameResolver`
     is only looked up, and the maps whose order is seen (`duplicateElements`, the primitive extensions, a legacy
     mapping's classes, a runtime's rebuilt bindings) are insertion-ordered in both. One order outside D was found:
     `PureModelContext.resolutionUniverse`'s iterator, a `HashSet`'s, which `testplan/JudgmentFacts` iterates (F's and
     the test planner's; listed for the owner).
   - *The live differential* (`//rust/lite-names:names_differential_test` against core's
     `frontoracle/NameAnswers.java`). **Models**: every model text of the front oracle at every dialect it is asked at
     that the door parses -- 74,292 asks over 26,324 texts -- each one canonical text of six resolutions and an index:
     `B` `resolveAlongside(parsed, bootFqns, null)` (the strict compile's), `T` the same tolerant, `P` and `Q` the bare
     `resolve` strict and tolerant, `K` and `L` the association adoption strict and tolerant, `X` the index of `L`'s model
     asked every question E and F ask it (by reading their calls into `ModelBuilder` and `KnowledgeLayer`), every record
     named by its place. 74,280 strict resolutions answered and 12 refused. **Queries**: every (model, query) pair of the
     identity oracle whose texts the front oracle holds -- 31,297 pairs, 20,857 query texts, 2,321 model texts -- each
     resolved `N` with no model (the sectionless scope: shim function 9's null model), `M` against the model's universe
     with no imports, `I` with the model's union imports. **Every text identical to Java's: 74,292 of 74,292 and 31,297
     of 31,297**, with no list of differences.
   - *The model's universe for a query* is the step-D index (the adopted model's elements with the boot layer's resolved
     elements added, asked as `PureModelContext.resolutionUniverse` asks), not the compiled model's, which also holds
     Phase E's products. Measured in the same Java run against the live compiled model's universe
     (`Compiler.compileModel(text).resolutionUniverse()`): **31,297 of 31,297 pairs answer the same**, every model
     compiling.
   - *Subtyping.* `PureModelContext.isSubtype` does not delegate to `KnowledgeLayer`: it walks the compiled classes on
     its own (`Nil` the bottom, a primitive's lattice walked, a failing class the question's failure) and asks the kernel
     for the lookup alone; `KnowledgeLayer.isSubtype` is E's other relation (raw heads, a primitive no class, no bottom).
     Java keeps two relations; Rust keeps both as answers over one walk (`lite_model::subtyping::reach`, in F's shape or
     E's), the kernel calling it. The boot lattice moved to `lite-names` (it resolves the boot layer's names first, as
     `Compiler.boot()` does), and the live check (`tests/subtype_live.rs` against `SubtypeProbe.java`, run by hand) now
     answers **all 509 classes, 259,081 pairs (1,898 subtype), identical**; slice 1b's 143 held apart are gone.
   - *Frozen*: [`rust/oracles/names/`](../../rust/oracles/names) -- `models.tsv.zst` 2.1 MB (74,292 lines: the text,
     the dialect, the canonical text's SHA-256) and `queries.tsv.zst` 1.6 MB (31,297 lines: the query, the model, the
     hash), each with its SHA-256 in `MANIFEST.tsv`; two Java runs byte-identical (A with the live universe check, 20 min
     43 s; B writing the texts, 19 min 4 s). The texts (4.3 billion characters of model forms, 7,476,103 index lines among
     them; 51 MB of query forms) are archived outside the repository,
     `~/.local/legend-lite/oracle-archive/names-model-texts-java.jsonl.zst` (53 MB) and `names-query-texts-java.jsonl.zst`
     (1.5 MB), their SHA-256 in `names-texts-java.sha256` beside them, each checked by decompressing it. Among the
     answers: 12 strict resolutions refused (an ambiguous name), 1,175 asks where the bare `resolve` answers otherwise
     than `resolveAlongside` (the boot layer's names), 116 adoptions and 15 refused, 32 indexes refused; `M` equals `N`
     on every pair and `I` differs from `M` on 183 -- a measurement of this corpus, whose `t:` queries spell their user
     elements fully qualified, not a property of the resolver (a bare user name under a core-import package would
     differ). Under Bazel the differential takes about 4 minutes (237 s, optimized): the largest Rust test in
     `//gates:core` by far (the model differential's is about 25 s), within `large`'s 900 s; whether it belongs in the
     local gate or in CI alone is the owner's.
   - *Not held to a Java answer by the differential* (each a composition of pieces it does hold): `built_call_names`
     (G's `Calls` asks it), `resolve_names` (`Compiler.resolveNames`' wrapper), `resolve_with_universe` (the
     lower-level `resolve(model, knownFqns)`, no prelude), `ModelIndex::derived`, `knowledge::canonical_table`,
     `ModelIndex::retain_legacy_surface`; the unit tests (`src/tests.rs`, 12) hold `built_call_names`, `resolve_names`,
     `derived` and `canonical_table` to what their pieces answer.
   - *Gates.* `cargo test --workspace`, `cargo clippy --workspace --all-targets -- -D warnings` and `cargo fmt --check`
     clean. Bazel `test //... --keep_going --local_test_jobs=2` on the tree of `76a191f11` (the crate, the oracle, the
     tool; the docs beside it are no test's input, G17): 584 targets, 582 passed, 2 skipped; of `rust/BASELINE.tsv`'s
     550 passing targets every one passes but the three gone with their code and ledgered (`//core:core_tests_ide`,
     `//core:core_tests_lexer`, `//docs:update_dialect_capability_test`), no status moved; 35 targets new since the
     baseline, the port's, all passing, three of them this slice's (`//rust/lite-names:lite_names_test`,
     `:names_differential_test`, `:update_generated_test`), and `//core:core_tests_lib` compiling `NameAnswers.java`.
     `lite_names_test` and the guards passed again on `5278bce01` (the compositions' unit tests, added during the run).
     `ledger_check.sh c4a39e06d`: 82 rows ok, none missing.
   - *Java behaviours that look wrong, ported as they are* (each a candidate for the owner, none changed):
     1. A resolved model drops its unclaimed sections and element spans when any element changed (`NameResolver.java`
        :257-259, the six-argument `ParsedModel`); the adoption drops the spans (`KnowledgeLayer.java`:478-480).
     2. The convenience constructors drop components on a rebuild: a name reference's, a relation column's, a
        parameter's, a lambda's, a variable's, a collection's, a type annotation's, an element pointer's and an applied
        property's position (`NameResolver.java` :645, :689, :889, :1987, :1968, :1937, :2052, :1860/:1875, :1903, the
        last also its owner class); an enum value's positions, so it becomes a node (:1879); a `ColSpec`'s position,
        declared type and multiplicity and annotations (:2043); a relation shape's spelled name and spans (:2060); a
        `NewInstance`'s multiplicity arguments (:1917); a constraint's external id, owner and position (:904); a
        function-reference realization's source (:1063); an embedded property mapping's primary key (:1363); a named
        relation-function mapping's primary key (:1224); a primitive extension's type variables (:409).
     3. A runtime's connection ids resolve only when something else in it changed (:1492-1496); two binding keys that
        resolve to one store merge into one entry (:1483).
     4. Not walked: an enumerated-expression property mapping's relational operation (:1331), a generic's type-variable
        values (:653), a quoted tree call's tree (:1838).
     5. A call position asks the call tiers for a qualified name the universe does not know (:337-349), though its
        comment says a qualified spelling matches no tier.
     6. A database registered twice keeps the first one's filter, join or view index when the second declares none
        (`ModelBuilder.java`:435-484); `findAssociationOf` climbs bare-name supertypes only (:784) where the
        direct-subclass index takes generic heads too; a join-only view's root reads the join in its database's own
        joins, not the include closure (:1198).
     7. `KnowledgeLayer.rawName` spells a non-name type by Java's record `toString` into a refusal's message (:526).
     8. `PureModelContext.resolutionUniverse` (F's) answers membership with the extensions and the function ids, but
        iterates and counts without them, in a `HashSet`'s order (`PureModelContext.java`:315-341), and
        `testplan/JudgmentFacts.java`:117 iterates it: a hash order reaching a plan (TRIAGE C1), outside this slice.
   - *The owner's choices this slice made* (PHASE3_CRATES.md §5, items 12 to 17): the records' methods where Java has
     them (`lite-front`, `lite-model`); subtyping one walk with Java's two relations as its shapes, the boot lattice in
     `lite-names`; what waits for F and G; the query differential's step-D universe; a generic's type-variable values
     refused rather than spelled in `rawName`'s message; the process-wide memos as `Mutex<HashMap>`. And the
     differential's own shape: the canonical text's six resolutions (the bare `resolve` beside the compile's
     `resolveAlongside`), the index asked by labels of place, the query pairs from the identity oracle's `t:` keys with
     the runner's section imports not recoverable from a key (no imports, and the model's union imports, instead).
   - *Open for the owner* (raised by the census of E and F, 2026-11-12, `port-scratch/efcensus/REPORT.md`): whether G's
     `Calls` (the call builder, about 120 uses in E, reaching only names-tier code) and F's `RelationalTypeInference`,
     `ViewSignatures` and `columnType` move into `lite-names` (with them, `KnowledgeLayer.columnKind` would be D's); and
     whether `PureModelContext.refuseDuplicates` belongs beside `duplicate_elements`. Not decided here: the brief's
     placement stands until the owner rules. (The first two ruled the same day, yes, `MilestoningStrategy` with them:
     the follow-up below. `refuseDuplicates`, ruled with ruling 28, moved in the names fixes below.)
   - *The follow-up (2026-11-12, the owner's rulings on the census's asks 1 and 2;* [`PHASE3_CRATES.md`](PHASE3_CRATES.md)
     §8*).* Five classes Java keeps in `compiler/spec` and `compiler/element`, which reach only names-tier code and
     which E calls first, are `lite-names`'; no Java production code changed, nothing calls the new code yet but tests.
     1. *What moved*, line for line, Java's refusals and messages included: `Calls` → `calls` (149 lines; its nine
        builders; `builtCallNames` was ported with the slice), `RelationalTypeInference` → `relational_type_inference`
        (264; `int` arithmetic wrapping as Java's, a function name lowered as `toLowerCase(Locale.ROOT)` lowers it),
        `ViewSignatures` → `view_signatures` (214; its types in the caller's arena, the views being expanded an `IdSet`
        as Java's identity set), `StoreCompiler.columnType` → `store_compiler` (50; the class's `tableSchema` waits for
        `lite-element`, `declaredType` for its first caller), `MilestoningStrategy` → `milestoning` (92); and
        `KnowledgeLayer.columnKind` → `Knowledge::column_kind`, which the slice had left out. None reaches F (the brief's
        stop condition met nothing); no crate edge moved. Java's hash order reaches none of their answers: the sets they
        keep (`columnKind`'s `seen`, `ViewSignatures`' identity set, the built-call memo) are only asked.
     2. *The edges*: `KnowledgeLayer`'s names → element crossing is gone, and so is the `Calls` half of names → spec
        (`StatementInline`'s one `Calls.platform`); `StatementInline` (F's `ModelContext`, G½'s `SourceSubst`) and
        `LiteralMapUnroll` (`SourceSubst`; it never reached `Calls`) still wait for `lite-spec`. E's normalizer → spec
        and → element crossings (`Calls`' 102 sites in 11 files, `LiftedViews`' `ViewSignatures`, `MilestoningFacts`')
        are gone with them.
     3. *The guard*: `rust/lite-guards`' `calls_are_built_only_by_the_builder` (PHASE3_CRATES.md §8) -- outside the
        parser's crate, a call record is built only in `lite-names/src/calls.rs` (3, pinned exactly) and the resolver's
        `src/resolver/values.rs` (1), and nothing names the parser's call factories; Java's ArchitectureTest rule stays
        for Java.
     4. *The differential* (`NameAnswers.java` and `tests/names_differential.rs` extended, two forms of their own so
        the frozen ones are unchanged). **Stores**, per model ask over the same index `X` asks (74,292; 74,260 with an
        index): every class's stereotypes' milestoning strategy (16,826: 3,954 business, 1,213 processing, 1,215
        bitemporal, 10,444 none), every table column's Pure type (357,625; 36 refused, a decimal's scale past its
        precision), every view's signature as `LiftedViews` asks it (2,809; 24 refused, two columns of one name),
        every view column's inferred SQL type with the scope and the index, with no scope and with no lookups (11,308
        columns), and the column kind of every column of every table or view spelling over the include closure, one
        absent column included (1,485,730). No stack overflow met; no cyclic view in the corpus (the unit test holds
        the refusal). **Calls**: 14,454 shapes -- every name the builder's 206 call sites build (read from them: E 102
        in 11 files, G 98 in 20, validation 5, `StatementInline` 1), at the arities they use (0 to 5 where a site's
        arguments are another call's), the names a site computes enumerated from the table it computes them from (the
        parse functions, the comparison shims, the legacy ranks, the sort directions, the dynafunctions' rows), a bare
        name through `exact`, a full name through `platform`, a sweep of every bare name the platform's tables know
        (the catalog, the engine surface, the forms, the prelude, the dynafunctions and their shims) at 0 to 8, every
        form at 0 to 4, and originals through `like` and `renamed` with no record, their built record, another and
        both, plain and with every written form set (`platform` 6,504, `like` 3,380, `renamed` 2,452, `infixRun` 732,
        `among` and `infixRunAmong` 478 each, `form` 370, `exact` 58, `carrier` 2). **Every text identical to Java's
        on the first run: models 74,292 of 74,292, stores 74,292 of 74,292, queries 31,297 of 31,297, calls 14,454 of
        14,454**, with no list of differences (cargo, release: 270 s).
     5. *Re-frozen* ([`rust/oracles/names/`](../../rust/oracles/names), its MANIFEST): run A (19 min 16 s) and run B
        (`--texts`, 19 min 35 s) byte-identical on all four files. **The answers frozen before are unchanged**:
        `models.tsv` and `queries.tsv` hash again to `4421f233...60b3bc` and `b5f77c9f...83b5b`, their `.zst` files
        untouched, and run B's texts to the archived `f3b5ac9a...721b` and `a5419b2b...6bff6`. New: `stores.tsv.zst`
        (1.4 MB, `d60c472c...4e37` uncompressed) and `calls.tsv.zst` (0.4 MB, `3d84bb66...0f984`); their texts (103 MB
        and 8.5 MB) archived as `oracle-archive/names-stores-texts-java.jsonl.zst` (1.7 MB, `4aa71030...1557`) and
        `names-calls-texts-java.jsonl.zst` (114 KB, `816451c4...f0efb`), each checked by decompressing it.
     6. *Java behaviours that look wrong, ported as they are* (each a candidate for the owner, none changed): (a)
        `RelationalTypeInference` has no cycle guard: a computed view column over a cyclic view chain recurses until the
        stack is gone (`RelationalTypeInference.java`:257-288, entered from `KnowledgeLayer.java`:406 and
        `ViewSignatures.java`:136; `ViewSignatures` guards only its own column-reference arm, `columnKind` only its own);
        Java throws `StackOverflowError`, Rust aborts -- the corpus has no such view. (b) `safe` lets a decimal beat any
        other type, a `VARCHAR`, a date or a `BIT` included, though its comment says "DECIMAL beats int/double/float"
        (:201-206), and spells a lone `NUMERIC` operand as `DECIMAL` (:201-206). (c) `sub` with no inferable operand is
        `INTEGER` (:86-87), a default; a concatenation's operand of no string type adds 0 to its size, so
        `concat(INT, 'ab')` is `VARCHAR(2)` (:94-105). (d) `max`, `min`, `distinct` and the string transforms read their
        first argument alone (:50-52, :75-78). (e) `ViewSignatures` types a column found nowhere `Any[0..1]` (:102) and a
        column with no inferred type `Any` (:137) -- documented as the engine's rule; an aggregate is recognized at one
        argument only (:104), so a `count()` of none is `Integer[0..1]`. (f) `columnKind`'s walk guard is the string
        `db + "@" + table + "." + col` (`KnowledgeLayer.java`:382): two triples that concatenate alike are one. (g)
        `MilestoningStrategy` answers nothing for an unknown `temporal.*` stereotype (:34, "the historical
        set-membership tolerance").
     7. *The owner's choices this follow-up made* (PHASE3_CRATES.md §5, items 18 to 22): `StoreCompiler` split by
        method; a module per moved class, column names into the type family as UTF-8; Java's missing cycle guard kept;
        the guard a source scan; the differential's new questions as forms of their own, `columnType` asked by
        reflection, the call shapes as listed.
     8. *Gates*: `cargo test --workspace` (630 passed, 0 failed, 44 ignored), `cargo clippy --workspace --all-targets
        -- -D warnings` and `cargo fmt --check` clean. Bazel `test //... --keep_going --local_test_jobs=2` on the tree of
        `8e2e0304a` (the code, the oracle and the guard; the docs beside it are no test's input, G17): 584 targets, 577
        passed, 2 skipped, 5 timed out -- the machine slept mid-run (37,354 s of wall clock), and each of the five
        (`//tools/guards:inventory_test`, whose own log says its one test passed, `//parser-equivalence:parser_parity`,
        `//core:core_tests_resolver_judge_both`, `:core_tests_normalizer_judge_both`,
        `//rust/lite-names:names_differential_test`) passed when re-run alone with the same flags (249 s; the
        differential 248 s). So of `rust/BASELINE.tsv`'s 550 passing targets every one passes but the three gone with
        their code and ledgered (`//core:core_tests_ide`, `//core:core_tests_lexer`,
        `//docs:update_dialect_capability_test`); 35 targets new since the baseline, all passing, `//rust/lite-guards:guards_test`,
        `//rust/lite-names:lite_names_test` and `:names_differential_test` among them. `ledger_check.sh c4a39e06d`: 82
        rows ok, none missing.
   - *The names fixes (2026-11-13, the owner's rulings 25, 28 and 29 on the slice's and the follow-up's "Java behaviours
     that look wrong"; the rows, every measurement and the held-back items' before and after:
     `port-scratch/namesfix/ROWS.md`).* Each item confirmed first -- what Java did, what it should do, and where "should"
     comes from (legend-engine 4.145.0's or legend-pure 5.99.0's pinned sources read, the code's own contract, a test) --
     and its reach measured: an instrumented build (never committed) counted, per site, the inputs that reach it and those
     whose answer the fix changes, over the names differential's asks (74,292 model asks, 31,297 query pairs) and over the
     front oracle's 8,794 Database texts compiled and seeded (`MetamodelSeeds`, so `RelationalOpRows` over every mapping
     expression and view column). One commit per item or coupled pair, Java and Rust together, each with its Java and Rust
     tests; the names oracle re-frozen in a commit only where its answers moved (two Java runs byte-identical, the texts
     archived with their SHA-256), lite-names held to every frozen answer on the first run. Then step 0's probe over the
     freeze's lanes, as the re-check ran it: four commits moved frozen keys, and were reverted (the stop condition).
     1. *Fixed, no answer moved* (NameAnswers at their state answering the frozen files byte for byte; the final probe
        equal): items 8 and 13 (`b25d64101`: the type inference refuses a view-on-view cycle by name, `ViewSignatures`'
        words, an identity set of the view columns being typed -- `infer` and `column_kind` answer a `Result` in Rust; the
        column-kind walk keys on its triple, a collision a text cannot make and a protocol model can); item 7
        (`eee2e98b2`: a qualified property returning a type that names no class is refused by its kind in words, never a
        record's `toString`; the port's refusal of a generic's values and its `toString` spelling deleted); item 5
        (`03b791378`: a qualified call matches no call tier); item 3 (`59f7c6a9a`: a runtime's ids resolve whatever else
        changed; two keys naming one store keep both lists -- the engine refuses several connections per store, a check
        lite makes for no runtime); items 9, 10's `sub` and 11 (`2be83bf8d`: a decimal is safe with the integer and float
        kinds alone -- the item's "lone NUMERIC comes out DECIMAL" is the engine's own rule, unchanged; `sub` has no
        default; `max`/`min` over several take the engine's safe type; `distinct` and the string transforms read their
        first argument as the engine's do).
     2. *Ruling 28's placement*: `refuseDuplicates` (`e4771f8b3`: `ModelIndex::refuse_duplicates` beside
        `duplicate_elements`, held by a question of its own, `duplicates.tsv`: 123 of 74,292 asks refused, frozen from two
        byte-identical runs; Java's stays where it is). The names oracle ends as the follow-up froze it, with
        `duplicates.tsv` beside it (its MANIFEST says which re-freezes the reverts took back).
     3. *Held back by the stop condition, reverted* (each landed with its tests and, where its answers moved, its names
        re-freeze; the probe then moved frozen keys and a revert commit took it back; the owner's to land):
        - Item 10's concat (`c4baaca19`, reverted by `371aef52e`) and item 4 (`5d162ee91`, reverted by `8f4c8003c`)
          moved 914 test plan ids in the corpus lanes (`bin/spec/judge_{host,database}_{duckdb,h2}`): every corpus plan
          seeds the system metamodel, and its rows moved -- concat's `Varchar(2)` type row for
          `simpleRelationalMappingWithConcat`'s `Order` property 0 (a `Varchar(2)` and an `Integer`) gone and the
          `DynaFunction` row's type reference null; 12 `TableAliasColumn` rows of enumerated expressions (the enumeration
          tests' `employeeTestMapping*`, the model-to-model tests' `relationalMapping`) naming their database by its full
          path (`column:myDB|...` -> `column:meta::relational::tests::mapping::enumeration::model::store::myDB|...`); the
          system database's `graphKey` with them. Landing either is a re-freeze of the plan oracle. Measured, not read
          off the rows: the probe at the item 4 revert moved no test plan id.
        - Items 1 and 2 (`d90670102`, reverted by `eaa5c1a27`) moved no answer but renamed 2,823 frozen keys: 2,801 of the
          4,535 `vs:` query ids (a query with no text is named by the SHA-256 of its resolved spec's `toString`, and a
          rebuilt node now keeps its positions) and 22 of the 24 `L` set keys built from them; grouped by kind, model,
          door and use, all 194 groups' new keys answer as the absent ones did, as multisets (counts, MirJson ids, plan
          ids). Landing them is a re-key of the identity and plan oracles, or a probe key that no `toString` makes. With
          them goes their last part, held back before: a rebuilt primitive extension's type variables
          (`NameResolver.java`:409), which flips acceptance (`Primitive test::IntCap(x:Integer[1]) extends Integer` used
          as `test::IntCap(2)` is refused today, "Wrong type variables count (1)", and would still be refused for
          another reason, "'2' is not an instance of Integer": a type variable's own type is never resolved, a class's
          no more than a primitive's; `test::IntCap()` is accepted today and would be refused).
        - Item 6 (`bca1e2eb3`, reverted by `bf26e88e4`) moved no plan, MirJson or test plan id and no names answer, but two
          counts of the identity oracle: `CallInstantiation.equals.frame` 32/0 -> 32/1 (`toPostgresModel`'s
          `testConvertSelectSQLQuery`, the host judge on DuckDB) and 64/0 -> 64/1 (`testConvertJoinTreeNode`, the
          database judge on H2), reproducibly (two full probes) and in one lane per test, the other three as frozen.
          Bisected with the corpus lanes alone (each lane its own JVM): as frozen at `631d4e0bf`, `b25d64101` and
          `59f7c6a9a`, both moved at `bca1e2eb3`. A hypothesis the reproduction supports: the probe counts
          `UserCallInliner`'s `CallInstantiation.equals`, which a `HashMap` calls when two keys' hashes are equal, and the
          record's `hashCode` is made of `System.identityHashCode`s (`UserCallInliner.java`:132-146), so a change that
          hashes one more object by identity on the lane's thread before these tests changes which distinct keys
          collide. That pair of counters (`.frame`, `.origin`) measures identity-hash collisions, not planning: a Rust
          port cannot be held to it, and the owner may drop or mask it as `executionTraceID` is masked; landing item 6
          is that, or a re-freeze of the two counts.
     4. *Register rows, for the owner* (ruling 29's third policy): S1376 (item 12: `ViewSignatures`' `Any`s and its
        one-argument aggregates), S1377 (item 14: an unknown `temporal.*` stereotype is no strategy at E, refused at F in
        the engine's words), S1378 (the inference's other differences from `getSafeType` found while confirming 9 to 11,
        and concat's, held back).
     5. *Guards*: the full suite found `//parser-equivalence:parser_parity` failing on the new Java test snippets
        (`bc493b435`). Item 7's case wrote a function type as a qualified property's return, grammar the engine's
        parser refuses, which three own-corpus guards keep to declared hosts; no guard was widened -- the case sets the
        function type on the parsed records instead. `own_corpus.matched` 3025 -> 3038: the standing fixes' snippets
        that join the own corpus and match the oracle (a `rust/RETIRED_TESTS.md` row). No other pin, ratchet or
        allowlist moved. `//rust/lite-names:names_differential_test` was `size = "large"` already (since
        `76a191f11`), in `//gates:core`; its BUILD comment says so now. PHASE3_CRATES.md §5 items 16 and 20 are marked
        overtaken.
     6. *The probe* (`rust/tools/identity-hits-probe.patch`, applying with hunks offset and no fuzz; the re-check's
        scripts, `--nocache_test_results`, the verify worktree; each full run 143 of 145 targets passing, the two
        probe-caused failures of the freeze, `//core:census` and `//core:guardrails`, and no other). At `c4baaca19`
        (every fix in): of the 73,411 frozen keys, 70,588 answered, 69,674 equal, 914 test plan ids moved and 2,823 keys
        absent. At `8f4c8003c` (items 4 and concat reverted): no plan, MirJson or test plan id moved, the same 2,823
        absent, and item 6's two counts. At `eaa5c1a27` (items 1 and 2 reverted too): all 73,411 answered, 73,409 equal,
        item 6's two counts. At `bf26e88e4` (item 6 reverted too), and again at `bc493b435` (item 7's test changed, the
        code otherwise the same; 22 min 34 s): **of the 73,411 frozen keys, all 73,411 answered and equal, none moved**
        -- 67,752 rows of counts, 167,833 MirJson ids, 25,741 execution plan ids and 25,597 test plan ids, every id
        re-hashed to its text, the mask applied 0 times, the lanes' table the re-check's line for line (the 16,875 keys the
        freeze left out by design). `check_manifest.py`: the identity and plan oracles' files all as their MANIFEST rows.
        Each run's 35-38 GB folder deleted; the verify worktree left clean.
     7. *Gates* (at `bc493b435`; the docs beside it are no test's input, G17): `cargo test --workspace` (637 passed,
        0 failed, 44 ignored), `cargo clippy --workspace --all-targets -- -D warnings` and `cargo fmt --check` clean.
        Bazel `test //... --keep_going --local_test_jobs=2` (1,121 s): 584 targets, 582 passed, 2 skipped, none failed
        or timed out; of `rust/BASELINE.tsv`'s passing targets every one passes but the three gone with their code and
        ledgered (`//core:core_tests_ide`, `//core:core_tests_lexer`, `//docs:update_dialect_capability_test`); the 35
        targets new since the baseline all pass. `ledger_check.sh c4a39e06d`: 84 rows ok, none missing.
   - *The names landings (2026-11-13, the owner's rulings 32 to 34, PHASE3_SHIM_DESIGN.md §10; every measurement and
     tool in `port-scratch/namesland/`).* What the names fixes' stop condition held back lands, in Java and Rust
     together, one commit per item, the names oracle re-frozen in each commit where its answers move (two byte-identical
     Java runs, the texts archived), lite-names held to every frozen answer; then the one re-freeze of the probe's
     oracles, every moved key attributed to its item by measurement.
     1. *A key Rust can compute* (`3f0bea95e`). The probe keyed a query with no text by the SHA-256 of the RESOLVED
        spec's Java `toString` (`vs:`), and a model given as records or as a client's PureModelContextData by theirs
        (`p:`, `protocol:`). The probe's v2 (`rust/tools/identity-hits-probe-v2.patch`, beside v1) keys them by the input
        AS GIVEN, before resolution, in the lossless record codec's form, the form lite-front's and lite-names' writers
        write byte for byte: `spec:` the resolve door's input (`NameResolver.resolveQuery`'s query,
        `resolveQueryIn`'s `[query, imports]`, `Compiler.resolveQuery`'s `[[statements], imports]`), `parsed:` a
        `ParsedModel`, `pmcd:` a PureModelContextData. The doors keep weak references compared by `==` (no identity hash
        asked), the keys computed at JVM exit. The protocol emitter's JSON, the first candidate, was measured beside it
        and lost: 193 rows refused (no rule for a new instance on a variable), 13 groups of old keys with differing
        answers collapsed. ONE run (K1, at `de483e694`, no fix applied, every lane): all 73,411 frozen keys answered by
        their old keys and equal; over its 180,217 rows the old -> new map is a bijection (4,665 components renamed, no
        split, no collapse); 4,659 frozen keys renamed (`vs:` 4,535, `p:` 40, `protocol:` 46 + 19, 22 of 24 `L` set
        keys), 68,752 kept; `vs:too-deep` 0 rows, frozen and in the run; all 8,762 no-text scopes came through a door.
        The identity and plan oracles re-keyed by the map (archived, `oracle-archive/identity-rekey-map-2026-11-13`,
        SHA-256 `5df32e62...`), held to K1 by the new keys: 73,411 of 73,411.
     2. *The identity-hash counters dropped* (`c467dc205`): `CallInstantiation.equals.frame` and `.origin` leave the
        frozen identity oracle as `executionTraceID` is masked -- a counts mask at freeze and at compare (84 rows, 69
        tables -> 67), the probe still writing them.
     3. *The held-back fixes, re-applied* (each a revert of its revert, its test cases back, the oracle files of a
        conflicted revert written from the runs, never from either side): item 4 (`05f5682e6`; models 18 lines), item
        10's concat (`6b98c3dfb`; stores 11 lines, the original's freeze confirmed byte for byte), items 1 and 2 with the
        root door's three span drops (`ec4889721`; models 55,336 and queries 7,422 lines, the names fixes' freezes
        confirmed; the Java case's unclaimed section now set on the records, since its `###Unknown` text grew an
        own-corpus leniency ledger), item 6 (`d46c99057`; no names answer moved).
     4. *A primitive extension's type variables, fully* (`c38aee9fb`): carried through the rebuild and every type
        variable's declared type resolved, a class's too; the engine's four cases (legend-pure `TestPrimitiveCompile`,
        `TestNewInstance`; legend-engine `CompileContext.newGenericType` :756-771) now answered as the engine answers
        them (three compile, `IntCap()` is refused in the engine's words). Models 21 lines (every one at the platform's
        dialect); the builtin and platform tables re-dumped from Java, byte for byte as frozen.
     5. *Item 3 measured* (`bed5107ce`): 30 of the names differential's asks (5 runtime-store pairs in 3 texts) bind
        several connections to one store under one key, none under several keys; so the merge stays, with register row
        S1379 (the engine refuses both: `HelperRuntimeBuilder.java:197-205`), and `RuntimeDefinition`'s javadoc says
        what each does.
     6. *S1376 and S1378 fixed to the engine* (`4307039aa`, `a1c8d3dbb`; rustfmt `ea9c4759d`). S1376: a view reading a
        column or table its database has not is refused in the engine's words, plain or nested (`Can't find column
        'c'`, `Can't find table 'T' in schema 'S' and database 'D'`), every such text already refused for another
        reason; aggregates typed at any arity; stores 36 lines. What remains in the row: a column no rule types is
        `Any[0..1]` (the engine has no type). S1378: the safe type the engine's exactly, count BIGINT, the string
        transforms a sized VARCHAR, `sub`'s rule, no rule for `group_concat`; stores 266 lines (799 view columns, every
        one a count INTEGER -> BIGINT). What remains in the row: the operators', `sum`'s and `average`'s own rule shapes,
        `case`'s assertion, a float literal, `upper`/`lower` -- found while fixing, the owner's. S1377 accepted as it is.
     7. *Guards* (`c67d9552e`): the full suite at `a1c8d3dbb` found three guards red, each on code these landings
        added; no guard was widened. `ErrorShapeGuardrailTest.defaultLiteralFallbacksOnlyShrink`: S1378's size, scale and
        integer-digit helpers ended in `default -> 0`, now the engine's rules written out (a CHAR's or VARCHAR's size, an
        OTHER's 0, any other kind refused; `getDecimalScale`'s and `getDecimalIntegerPrecision`'s 0 for a kind no NUMERIC
        or DECIMAL), lite-names' `size` refusing the same kind. `CodeShapeGuardrailTest.classNamesAreNeverLogic`: `sub`'s
        rule compared `getClass()`; the raw kind is an enum from an exhaustive switch, the safe-type map keyed by it.
        `ParserBoundaryArchTest`: `NameResolverTest`'s cases for items 1, 2 and step 4 named the parser's `Dialect`; they
        parse through the test door (`Own.model`), as item 4's does (a `rust/RETIRED_TESTS.md` row). Measured unchanged:
        NameAnswers at that commit answers all five names files byte for byte (one run), the builtin and platform tables
        re-dumped as frozen, and F9 (below) answers the re-frozen oracles exactly. No pin, ratchet or allowlist moved in
        that commit; across the landings one ratchet rose, `own_corpus.matched` 3038 -> 3063 (item 4 +6, concat +1, items
        1 and 2 +4, item 6 +8, step 4 +5, S1376 +1: each commit's new test elements joining the own corpus and matching
        the oracle, by `update_ratchets`, each a `rust/RETIRED_TESTS.md` row).
     8. *The one re-freeze, attributed* (`e2d9e87e8`): two complete probe runs at `a1c8d3dbb` (Z1 and Z2, every lane,
        143 of 145 targets passing each, the two probe-caused failures; Z2's corpus judge passes re-run as Z2c by a probe
        copy differing by one unused constant, since the action cache had answered them with Z1's outputs) agree on every
        key. Attributed by measurement, state against state (`rust/oracles/plan/attribution-2026-11-13.tsv`): item 4
        moved 914 corpus test plan ids (the system-metamodel seed's enumerated-expression columns naming their database
        in full; C4 against K1), item 10's concat the same 914 again (the seed's concat type row; C10 against C4), items 1
        and 2 nothing (F12, every lane: absent 0), item 6 nothing (C6; the six PCT channel-B lanes, P6all), S1376 and S1378
        nothing (C376; Z1 against C376 and against P4all), and step 4 the only move outside the corpus: PCT channel B
        walls a legend-pure source that does not compile, and `essential/lang/cast/cast.pure` (whose `a::P(8)` lite
        refused) now compiles, so its six lanes' models have new sources and new `s:` ids -- 1,719 keys renamed (each
        answering as before but one BOTH-judge test plan, which now seeds cast.pure's classes), the second wall round's 5
        model rows dropped, the first round's 5 model rows' counts moved (P4all against P6all; P4all equal to Z1 on those
        lanes, 1,725 keys). And 7 keys added, by the freeze's own rule (every key both runs answer alike is frozen, but
        the Postgres lanes', the temporary-path models' and `//core:ladder_report`'s): step 4's test case builds the
        engine's four primitive-extension cases through `buildModel`, 4 model rows and the three that compile's
        `compileAllBodies` rows, no MirJson or plan id -- placed by `//core:core_tests_compiler` under the probe at
        `d46c99057` (none), `c38aee9fb`, `4307039aa` and `c67d9552e` (all 7, equal). Nothing moved or was added that no
        item explains. Re-frozen: `identity/hits.tsv` 73,411 -> 73,413 rows (5 dropped, 7 added), `mir-ids.tsv` and
        `plan/plan-ids.tsv` re-keyed for the renamed rows; 784 new test plan ids (403 host, 381 database judge), the host
        store rebuilt by `rust/tools/test-plan-texts.py` from a new archive (twice byte for byte, checked: every plan its
        id, the archive's SHA-256, the host rows' ids exactly), both archives kept outside the repository with their
        SHA-256; no execution plan or MirJson id moved; `rust/oracles/mir` is render answers no item touches (its Bazel
        tests pass). *Confirmed*: F9, a third complete run at `c67d9552e`, against the files before the 7 were added:
        **all 73,406 answered and equal, none moved, none absent** (180,232 rows, 90,288 distinct keys, 143 of 145
        targets, the two probe-caused failures; its 16,882 run-only keys the 16,851 the freeze leaves out by design, 24
        of `//core:ladder_report` and the 7); `check_manifest.py`: every identity and plan file as its MANIFEST row. Every
        run's folder deleted; the verify worktree left clean.
     9. *Gates* (at `e2d9e87e8`; the docs beside it are no test's input, G17): `cargo test --workspace` (644 passed,
        0 failed, 44 ignored), `cargo clippy --workspace --all-targets -- -D warnings` and `cargo fmt --check` clean.
        Bazel `test //... --keep_going --local_test_jobs=2` (1,716 s): 584 targets, 582 passed, 2 skipped, none failed
        or timed out; of `rust/BASELINE.tsv`'s passing targets every one passes but the three gone with their code and
        ledgered (`//core:core_tests_ide`, `//core:core_tests_lexer`, `//docs:update_dialect_capability_test`); the 35
        targets new since the baseline all pass. `ledger_check.sh c4a39e06d`: 85 rows ok, none missing.
   - *The names follow-ups (2026-11-13 and 14, the owner's standing ruling 34, PHASE3_SHIM_DESIGN.md §10; the engine's sources
     this work's only spec; every measurement and tool in `port-scratch/namesfollow/`).* What the names landings left in
     register rows S1376 and S1378, in Java and Rust together, each item measured first (an instrumented build, never
     committed, or a check over the names differential's asks), the names oracle re-frozen in its commit where it moved
     (two byte-identical Java runs, the texts archived), lite-names held to every frozen answer; then the one attributed
     re-freeze of the probe's oracles.
     1. *S1378's remainder* (`04dc555aa`, corrected by `c59296c31`). `plus` over one argument widens it (TINYINT and
        SMALLINT an INTEGER, INTEGER and BIGINT a BIGINT, a DECIMAL or NUMERIC its own kind capped at precision 31, FLOAT
        and DOUBLE a DOUBLE; relationalExtension.pure:1409-1437); `plus` and `minus` over several their first argument's
        type when a safe type over all of them is possible (:1409-1437, :1209-1217); `times` the safe type of its first
        two (:1773-1781); `divide` and `average` DOUBLE (:693-701, :291-299); `sum` by its first argument's kind, DECIMAL
        and NUMERIC capped at 31, FLOAT and DOUBLE a DOUBLE, no rule for REAL (:1717-1741); a float literal FLOAT (:148);
        `upper` and `lower` no rule. The pair rule (the safe type over every argument) is gone. `04dc555aa` read four of
        `sum`'s five rules (its read stopped at :1735) and typed a FLOAT or DOUBLE nothing; the corpus probe at that
        commit caught it -- the engine's own `testSumAggregationWithJoinInference` (testRelationalExtension.pure:186-192,
        `sum` over a FLOAT, expects DOUBLE) failed on the host judge, and `//spec:corpus_{duckdb,h2}_verdict` with it --
        and `c59296c31` corrected it, every other cited rule re-read through its closing bracket. `case` keeps no type where
        no safe type is possible: the engine asserts there (:401-413) whatever `failOnMatchFailure` is, but its inference
        runs at plan generation (relationalMappingExecution.pure:205-208, from :96, :101), never when the database
        compiles (HelperRelationalBuilder.java:469-517), and lite infers when the model compiles and when it seeds the
        metamodel, where a failing inference would refuse or break what the engine compiles -- the form lite cannot
        spell, S1378. Reach (the corrected rule against the landings' state): over the 8,794 seeded Database texts, 1
        text's op type row (an `average` over an INTEGER now DOUBLE), no column kind, signature or compile outcome; over
        the names differential's 74,292 asks, 15 asks (a `sum` over a SMALLINT now INTEGER); `plus`, `minus`, `times`,
        `divide` reached and unchanged; `upper`, `lower`, a float literal unreached. Names oracle: stores.tsv 220 lines at
        `04dc555aa` (the misread's), 205 back at `c59296c31`, 15 (5 texts) from the landings' answers; MANIFEST entries 1
        and 3.
     2. *S1376's join terminal* (`edc11a648`). The engine compiles a join navigation's terminal as any other operation
        once the navigation's joins resolve (HelperRelationalBuilder.java:1181-1186: `getJoin` first, :1255, :167-192,
        then every `TableAliasColumn` through `getRelation` and `getColumn`, :1170-1171; a `{target}` column a
        self-join's, unchecked, :1162-1168), in the database of its last join (RelationalParseTreeWalker.java
        :1024-1044): it refuses a missing terminal, in S1376's words. `ViewSignatures.requireColumns` now walks the
        terminal in the navigation's database once every hop's join resolves (the store lookups gain `findJoin`; a
        missing join is left to the lift, refused first). Reach (ViewCheck3): 2,174 terminals over the 74,292 asks, 12
        references found nowhere (2 texts), every one where a join is missing too: nothing moves; one Java run at the
        commit answered all five names files as frozen. `own_corpus.matched` 3063 -> 3065 (the case's two databases).
     3. *Register rows* (`3b988d325`, `afefe2e8e`): S1378 FIXED where lite now matches the engine, the row describing
        only what still differs -- (1) the form lite cannot spell (an argument no rule types fails the engine's
        inference, the rules' own `inferRelationalType($rop)` being `failOnMatchFailure` true, :120-123; `case`'s
        assertion), (2) found while fixing, the owner's (116 of the map's names lite has no rule for, `joinStrings`'s
        size, a Boolean or date literal, four rules only lite has, a name matched in lower case); S1376 FIXED for the
        terminal, what remains no rule (`Any[0..1]`), and two wordings found (a missing join, a missing schema); S1379's
        status kept by ruling 32's second branch, its kind an outcome (the coordinator's word, 2026-11-14).
     4. *The one re-freeze, attributed* (`6e502d466`; `rust/oracles/plan/attribution-2026-11-14.tsv`). The probe v2 over
        the corpus lanes at each commit (NF0b at f391b32d0, NF1 at 04dc555aa, NF2 at edc11a648, NF3 at c59296c31; a run
        whose code an earlier probe run already built takes a copy of the probe differing by one unused constant, the
        landings' Z2c way, so the action cache cannot answer its corpus judge passes -- NF0's first try collected nothing
        for that reason) and two complete runs at c59296c31 (NZ1, NZ2, each its own tagged copy; 143 of 145 targets
        passing each, the two probe-caused failures). The base answered as frozen (NF0b: 16,202 corpus keys, all equal).
        NZ1 and NZ2 agree on every key: all 73,413 frozen keys answered, none absent, 914 test plan ids moved and nothing
        else (no count, MirJson or execution plan id), nothing added (`//core:ladder_report`'s 24 and each run's 16,851
        temporary-path keys by design). The 914 are item 1's (NF3 against NF0b; NF2 against NF1: item 2 moved 0): every
        corpus plan seeds the system metamodel, and its two op type rows of legend-engine's sqlFunction testMapping --
        `asin(divide(int1, 2))`, `acos(divide(int1, 2))`, testSqlFunctionsInMapping.pure:787-788 -- moved INTEGER ->
        DOUBLE (the engine's `divide` rule where the pair rule took the safe type), the system database's graphKey with
        them: one plan's text diffed row by row, the frozen archive's against NZ1's. 04dc555aa alone moved the same 914
        differently and failed the corpus verdicts; never frozen. Re-frozen: `plan/plan-ids.tsv` (914 test plan ids;
        783 new ids, 403 host and 380 database judge), the host store's four files rebuilt from a new archive by
        `rust/tools/test-plan-texts.py` (twice byte for byte, checked: every plan its id, the archive's SHA-256, the host
        rows' ids exactly), both new archives kept outside git with their SHA-256; `identity/hits.tsv` and `mir-ids.tsv`
        re-derived byte for byte as frozen, not rewritten; `rust/oracles/mir` untouched (its Bazel tests pass).
        `check_manifest`: every identity and plan file as its MANIFEST row. Each run's folder deleted; the verify worktree
        left clean and detached at c59296c31.
     5. *Gates* (at `6e502d466`, the re-freeze; the docs beside it are no test's input, G17): `cargo test --workspace` (646
        passed, 0 failed, 44 ignored), `cargo clippy --workspace --all-targets -- -D warnings` and `cargo fmt --check`
        clean. Bazel `test //... --keep_going --local_test_jobs=2` (1,758 s): 584 targets, 582 passed, 2 skipped, none
        failed or timed out; of `rust/BASELINE.tsv`'s passing targets every one passes but the three gone with their code
        and ledgered (`//core:core_tests_ide`, `//core:core_tests_lexer`, `//docs:update_dialect_capability_test`); the 35
        targets new since the baseline all pass. `ledger_check.sh c4a39e06d`: 85 rows ok, none missing. Found, not
        fixed (the owner's, to be scheduled under ruling 34; in rows S1376 and S1378): an argument no rule types and a `case`
        with no safe type (the form lite cannot spell); 116 of the engine map's names lite has no rule for, `joinStrings`'s
        size, a Boolean or date literal, the four rules only lite has, a name matched in lower case; a missing join and a
        missing schema refused in lite's own words; a `{target}` terminal in a view refused by lite's lift.
   - *The names batch (2026-11-14, the owner's rulings 34 and 35, PHASE3_SHIM_DESIGN.md §10; the engine's sources this
     work's only spec, every rule's answers ASKED of the engine; every measurement and tool in `port-scratch/namesbatch/`).*
     What the follow-ups recorded in rows S1376 and S1378 and did not fix, in Java and Rust together, before the normalizer
     slice (E) freezes its oracle, so E freezes on the engine's answers. Each item measured first by an instrumented
     build riding its new code (every node and call of the inference compared with the commit before's; the view
     signature's switch and refusal instrumented where an item reaches them), the names oracle run at each item's code
     (all five files as frozen each time, nothing re-frozen), lite-names held by the same cases as Java. Each rule's
     every arm was asked of legend-engine 4.145.0 -- the pinned release's own generated `inferRelationalType`
     (failOnMatchFailure false and true), on the engine runner's class path after its own compiler, over one Database
     whose every view column is a case (123 cases; the engine's own 21 type-inference tests pass there first) -- and
     the same cases through the legend-lsp daemon (interpreted, a newer checkout whose rule texts are the pinned tree's):
     both answer all 123 alike. The cases are KnowledgeLayerTest's and tests.rs' `ENGINE_CASES`, one text and one table
     on both sides; a case the engine fails is no type here (S1378).
     1. *The 30 rules the seeds use* (`b275440ae`; ruling 35): `abs`, `add`, `bitAnd`, `bitShiftLeft`, `bitXor`, `cbrt`,
        `coalesce`, `convertVarchar128`, `datePart`, `dayOfMonth`, `dayOfYear`, `firstDayOfMonth`,
        `firstDayOfQuarter`, `firstDayOfWeek`, `firstDayOfYear`, `firstHourOfDay`, `firstMinuteOfHour`,
        `firstSecondOfMinute`, `if`, `log`, `lpad`, `md5`, `mod`, `monthNumber`, `replace`, `sha256`, `sign`, `sin`,
        `sqrt`, `weekOfYear` (relationalExtension.pure:193-1891, each cited in the code) -- the follow-ups' list
        (seeds-M2.tsv), exactly 30, and the list by use too: once they type their arguments no other of the map's names
        is reached. Reach: 38 seeded texts' 913 op type rows from no type to a type; no column kind, view signature or
        compile outcome; no ask of the names differential. The follow-ups' 39th text reaches only a `coalesce` over an
        array, which the engine fails (`Not supported yet: ...LiteralList`): no type either way. The other 86 names are
        row S1378's, ported when a text first uses one. `own_corpus.matched` 3065 -> 3066.
     2. *The four rules only lite had* (`4edba3458`): `like`, `position`, `charindex`, `locate` have no rule. Reach: 3
        seeded texts' 24 op type rows INTEGER -> no type.
     3. *The name matched exactly* (`96985abbb`), in the inference and in `ViewSignatures`' aggregate switch
        (`->get($d.name)`, :114); lite-names' `java_string` went with its last callers. Reach: none at either site (the
        switch reached in 223 seeded texts and 667 asks, never by a name spelled otherwise).
     4. *`joinStrings`* (`cc7169c8c`): the map's rule (:1031-1039), a VARCHAR of max(4000, its first argument's CHAR or
        VARCHAR size), no rule for another first argument. The brief cited inferRelationalType's `JoinStrings` arm
        (:173, the parts' sizes summed): that arm types the operation only the engine's query translation builds, never
        a parsed `joinStrings`; the engine's answers are the map rule's. Reach: none.
     5. *Boolean and date literals* (`ad3affee6`, record only): neither grammar writes one in a relational operation (the
        engine's `constant` is `STRING | INTEGER | FLOAT`, RelationalParserGrammar.g4:216; both parsers refuse such a
        text); none in the front oracle's 52,143 distinct texts, and no JSON text with a Boolean relational literal. No
        parser change (ruling 29). A Boolean through the JSON door would be typed nothing (the engine's BIT): an
        inference-only arm, the owner's.
     6. *The missing schema* (`bbcb4da95`): a view column read through a schema neither its database nor an included one
        declares is refused `Can't find schema 's' in database 'D'` (validateSchemaExists, HelperRelationalBuilder.java
        :348-354), the database's own name, asked of the engine. Raised by `ViewSignatures`, not the lift. Reach: none
        (its refusal reached in 12 seeded texts and 36 asks, every one through a schema that exists).
        `own_corpus.matched` 3066 -> 3070.
     7. *`case` with no safe type, an argument no rule types* (`a59b05abb`, no code change; ruling 35): no type when the
        model compiles; the engine's refusal of a query reading such a column, made when it plans it, is carried to the
        resolver and lowering ("Carried to the slices not yet begun", at this file's end).
     8. *Register rows* (`8e9e0718c`): S1378 and S1376 FIXED where lite now matches, what still differs exact.
     9. *The one re-freeze, attributed* (`b62d7d6e8`; `rust/oracles/plan/attribution-2026-11-14-names-batch.tsv`). The
        probe v2 over the corpus lanes at each commit (NB0 at badd55f2e, NB1 b275440ae, NB2 4edba3458, NB3 96985abbb, NB4
        cc7169c8c, NB6 bbcb4da95; each its own tagged copy of the probe, every one passing its 12 tests) and two complete
        runs at bbcb4da95 (NBZ1, NBZ2, each its own copy; 143 of 145 targets passing each, the two probe-caused
        failures). The base answered as frozen (NB0: 16,202 corpus keys). NBZ1 and NBZ2 agree on every key: all 73,413
        frozen keys answered, none absent, 914 test plan ids moved and nothing else, nothing added. The 914 are the
        corpus plans' system-metamodel seed, moved by item 1 (NB1 against NB0: the seed's op type rows for the 30 rules'
        nodes in legend-engine's test mappings, 17 in one plan's text diffed row by row) and again by item 2 (NB2
        against NB1: the propertyfunc mappings' `position` rows, 6); items 3, 4, 6: 0. Re-frozen: `plan/plan-ids.tsv`
        (914 ids; 783 new, 403 host and 380 database judge), the host store's four files rebuilt (twice, byte for byte,
        checked), both new archives kept outside git with their SHA-256; `identity/hits.tsv` and `mir-ids.tsv`
        re-derived byte for byte as frozen; `rust/oracles/mir` untouched. Each run's folder deleted.
     10. *Found, the owner's, E's to settle first* (row S1376): since item 1 a view column using `datePart`,
        `firstDayOfMonth`, `firstDayOfWeek`, `firstDayOfYear`, or `coalesce`/`if` over mixed kinds, is refused when its
        lifted function is compiled (a query over the view, or `compileErrors`), where the engine compiles it: the
        signature now carries the engine's type (DATE a StrictDate; FLOAT, DECIMAL), the lifted body Pure's (Date,
        Number); `case`, `max`, `plus`, `minus` over mixed kinds were refused so before the batch (74 one-view models,
        the engine compiling every one). No view column in the texts we hold uses one. Widen the signature or relax the
        lift's check: the owner's choice, ruled 2026-11-14 (ruling 36: the check accepts one family's two types, for a
        lifted view's function only; carried to the typer's slice, at this file's end). Also E's, from S1376: a missing
        join in lite's words, and a `{target}` terminal the lift refuses.
     11. *Gates* (at `b62d7d6e8`, the re-freeze; the docs beside it are no test's input): `cargo test --workspace` (651 passed, 0 failed, 44 ignored), `cargo clippy --workspace --all-targets -- -D warnings` and
        `cargo fmt --check` clean. Bazel `test //... --keep_going --local_test_jobs=2` (1,580 s): 584 targets, 582 passed, 2
        skipped, none failed or timed out; of `rust/BASELINE.tsv`'s passing targets every one passes but the three gone
        with their code and ledgered (`//core:core_tests_ide`, `//core:core_tests_lexer`,
        `//docs:update_dialect_capability_test`); the 35 targets new since the baseline all pass. The early gates after
        each item (core's compiler, integration, root, architecture, normalizer and planner suites, the guardrails and
        census, the ratchets, lite-names' targets and from item 3 every Rust target, the corpus verdict lanes and their
        roster tests) all passed, the own-corpus ratchet once moved with items 1 and 6.
        `ledger_check.sh c4a39e06d`: 85 rows ok, none missing.
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `03b791378d`,
     `04dc555aa9`, `05f5682e68`, `2be83bf8de`, `371aef52e3`, `4307039aa6`, `4edba3458d`, `59f7c6a9ad`, `5d162ee911`,
     `6b98c3dfba`, `8f4c8003c0`, `96985abbb8`, `a1c8d3dbbf`, `b275440ae0`, `bbcb4da951`, `bca1e2eb33`, `bed5107ced`,
     `bf26e88e44`, `c38aee9fbc`, `c4baaca19c`, `c59296c311`, `c67d9552e6`, `cc7169c8c5`, `d46c99057c`, `d906701022`,
     `eaa5c1a273`, `ec48897213`, `edc11a6487` wholly; in part, their error-only part kept (RESORT section 6's table):
     `b25d641018`, `eee2e98b2d`; `eee2e98b2d` keeps words only. (Wording corrected 2026-12-12, stage J's follow-up.)

   **The normalizer slice: step E as `lite-normalizer` (done 2026-11-14;** [`PHASE3_CRATES.md`](PHASE3_CRATES.md)
   §9**).** E's Java made a refusal wherever a user's text reached a raw JDK exception, its one hash order declared,
   its two unreached Phase-D fallbacks deleted, then frozen (D then E, 74,364 asks), then ported family by family and
   held to the freeze byte for byte. Every measurement and tool is in `port-scratch/normalizer/`.

   - *Step 1, the raw exceptions (ruling 29's second policy; one commit per site or group, each with a
     `RefusalsNotCrashesTest` case).* A discovery run of the oracle's tool at the base named every raw exception a
     text reaches in D then E: `d2eacfead` ROT:610 (a relational lambda or `$x` at the translator's default arm, an
     ISE naming the Java class) and `59a5331ce` ROT:720 (a translated dynafunction no arm rewrites) are
     `NotImplementedException`s by name now (poison-only in a strict build on the property-mapping path: a deferred
     refusal, as their UNSUPPORTED sibling); `cdb60ee0f` an inline-embedded property of an unknown class and
     `f25760b47` a join hop to a table its database does not declare (`JoinChainEmission#3`, 3 front-oracle texts) are
     the model's errors; `a32e83c36` an included mapping's unknown association (`AssociationSynthesis#1`, 14 texts,
     tolerant only) is "Can't find association 'x'"; `33b0c97f0` MN:943/:1058's bare `orElseThrow()` (an association
     D left unresolved in a tolerant build) are "XStore/ModelJoin mapping references unknown association"; `7afe52b16`
     MN:1088, MJN:59 and MJN:117-118 (a ModelJoin's two lambda parameters of one name, a nested hop to a Pure end) are
     refused before the `Map.of`s, MJN:59 pinned as an invariant. `FallbackLedgerTest`'s never-fired floor 5 -> 3 and
     the own-corpus ratchet 3070 -> 3134 (the 64 elements of the new test texts, 58 of RefusalsNotCrashesTest's 14 and
     the M2M case's 6; the parser unchanged, so no existing element moved), each with its dated comment and row. Left
     unchanged, names- and types-tier code E calls (the owner's): `Type.RelationType`'s duplicate column through
     `ViewSignatures` (6 texts, 18 asks a mode) and `KnowledgeLayer.superClass`'s ISE (4 texts, 11 asks a mode) -- the
     29 raw refusals the freeze holds; and `resolveSynthesized` throws D's `ResolutionException`, unattributed, out of
     a module build (a Pure set's `~src` an ambiguous name).
   - *Ruling 29's first policy* (`56fc09f1e`, register S1380): `MappingPrePass`' M2M index is a `LinkedHashMap`, so the
     "Circular M2M ~src chain" text starts from the first-declared class (declaration order over a sort: the mapping's
     own order, no UTF-16 sort for Rust to copy); no frozen oracle held the text.
   - *Ruling 30's measurement and deletions* (`ad86fa895`). The tool over an uncommitted instrumented build, every ask
     strict and tolerant (asks reaching, S / T): AS `resolveAssociation`'s import wildcards tried 241 / 265, found 0 / 6
     (the 6 the slice's own case texts, step 1's tolerant crash); its same-package fallback tried 259 / 277, found 0 / 0;
     MN's poison-key `.orElse(am.associationName())` 207 / 218; MN's binding `.orElse` 0 / 0; SSR `qualifyStoreRefs`
     on 5,276 / 5,300 asks, an unqualified spelling no database has on 709 / 727, rewriting 0 / 0. Deleted, each a named
     refusal now (no text reaches either, so no frozen hash moved): the binding's `.orElse` ("Can't find association")
     and the rewrite ("Mapping references unknown database 'Db' (name resolution left it unqualified; the import 'p::*'
     names 'p::Db'); mapping=M"). Kept and ported verbatim, each with its count in a dated comment: the import
     wildcards, the same-package fallback (tried, never found: the owner's) and the poison key's `.orElse`.
   - *The oracle* (`5656ecd6f`, ruling 31; `rust/oracles/normalizer/`, its MANIFEST). `frontoracle/NormalizerAnswers`
     drives D then E only (`resolveAlongside`, the association adoption, `ModelBuilder.from`, `refuseDuplicates`,
     `ModelNormalizer.normalize`; never F) over every model text of the front oracle at every dialect asked and the
     slice's 24 case texts -- ten for census §10's oracle-blind sites (view-on-view cycles mapped and alone, a walled
     view reached from a mapping, two equal views in two schemas, a real `~src` chain, M2M cycles of three and of two in
     both orders, a duplicate set id across includes, a nested ModelJoin hop) and step 1's 14 -- strict (the first
     error) and tolerant (the walls, then the answer): slice 1b's codec over the `NormalizedModel` (every element, the
     binding tables, `NormalizationFacts` in insertion order, `resolvedStores`, the imports, the legacy surfaces).
     74,364 asks over 26,348 texts; strict 69,104 answered and 5,260 refused -- 188 before E (33 by D, 155 by the index
     or `refuseDuplicates`) and 5,072 by E (4,986 ModelException, 57 NotImplementedException, the 29 raw); tolerant 144
     refused (32 before E, 112 by E), 1,739 with walls E added. Two runs in parallel on one jar
     snapshot byte-identical (741 s, 743 s); every one of the 283 record types reached is in the Rust codec; each case's
     form shows what it was written for. The forms (3.4 GB) archived outside git
     (`oracle-archive/normalizer-forms-java-2026-11-14.jsonl.zst`, 36.6 MB, with the per-ask tags; SHA-256 in
     `normalizer-texts-java.sha256`, checked by decompressing). Reach, in texts (asks) of the front oracle, strict: a
     legacy mapping 7,379 (21,665), table-backed Relational sets 3,967, sets with no main table 1,094, M2M 1,324,
     relation functions 471, unions 251, inheritance 50, aggregation-aware 25, JSON-source sets 99 (278 asks: counted
     from the answers' `RelationalSource$Json` bindings, since the index bakes a runtime's JSON connection into the set
     and the input tags read what E was handed); ~filter 323, ~groupBy 42, ~distinct 72, extends 310, includes 707
     (store substitution 67), enumeration mappings 511; association mappings Relational 1,534, XStore 404, ModelJoin
     164; views 367 (lifted 266); clean-sheet mappings 40; derived properties 2,015, constraints 1,053, defaults 153,
     function PRE/POST 37, services 888; poisons 353, mixed unions 25, union key threads 94, routed targets 63, resolved
     stores 18; E walls (tolerant) 579. No text's lifted body calls `like`, `charindex`, `locate` or `COUNT`/`SUM`/`ABS`
     in capitals (the names batch's G refusals: 0 texts; the three that hang on argument types -- `mod` over floats,
     `md5` over an integer, `sub` over varchars -- were not counted).
   - *The crate* (PHASE3_CRATES.md §9). A skeleton first (every module, shared type and cross-file signature; the
     frame ported: the error type, `Pipeline`, `MappingLedger`, `MappingFacts`, `ResolvedMapping`, the memos, the
     `DynaFn` match), then eight helpers filled the families in parallel on disjoint files, each line for line against
     ad86fa895, and one wrote the differential; every branch cherry-picked here, their worktrees removed. Census §3's
     DON'T PORT rows are out, §4's RE-EXPRESS rows applied (the census's `Option<&MappingLedger>` is `&mut`: US:392
     writes a poison through the pipeline). Java class names in answer texts are spelled per variant: AS:418's
     association mapping kinds, AS:441's and JCE:195's and GBS:164's property-mapping kinds, `targetClassFqn`'s type
     expression kinds, US:613's set kinds, ROT's `literalToValueSpec` (`java.math.BigInteger`, `java.math.BigDecimal`),
     `dynaFnName`'s `DynaFn.<NAME>`.
   - *The differential* (`tests/normalizer_differential.rs`, `//rust/lite-normalizer:normalizer_differential_test`,
     large, in `//gates:core`): every ask through `lite-names` and `lite-normalizer`, held to the frozen hash, with
     equal / mismatch / unported buckets and a report against the Java forms. **74,364 of 74,364 asks identical to
     Java's** at the first full run after the merge, no list of differences (48 s, release, 4 threads); a corrupted
     frozen hash is caught. The cases alone run under plain `cargo test`.
   - *Register rows* S1381-S1392 (census ASK 12's E rows, ported exactly, the engine's answers read from the pinned
     sources, none run; each for the owner). Read against the code's comments, S1382's (Join property mappings are
     navigated over the grouped relation, and the engine's SQL carries a per-row column for `.all()` and an isolated
     grouped set), S1386's (the engine's H2 `splitPart` drops empty tokens too) and S1387's (the old H2 path) claims did
     not hold as written, and S1391 is wider than the census says.
   - *Guards*: `ParkedWorkLedgerTest`'s PARK-1 and PARK-26 anchors restated against the Rust sites
     (`rust/lite-guards` `the_parked_work_anchors_hold_in_the_normalizer`: PARK-1's wall words in
     `xstore_pure_ends.rs` alone, the one function; PARK-26's list count in `store_substitution_rewrite.rs`);
     `DynaFnRegistryTest`'s invariants are `dyna_fn.rs`' unit tests; rows in `rust/RETIRED_TESTS.md`, the Java tests
     unchanged and running. `FallbackLedgerTest`'s funnel, `LegacyReachbackCensusTest`'s E rows,
     `CodeShapeGuardrailTest`'s E allowlists and `ShadowWalkerCensusTest` read Java's sources and have no Rust form
     (the funnel is an `Option` per site in Rust); they retire with the Java.
   - *The probe, under the stop condition* (after the last Java change, at `3a5297c80`; nothing under `core`, `spec` or
     `pct` changed since, and of the Rust the JVM loads -- `lite-ffi` and its crates -- only `lite-front` did, by two
     added modules of `impl` blocks only `lite-normalizer` calls, `normalizer_methods_e1.rs` and `_e2.rs`): the v2 probe, a copy tagged NORM1 (`namesfollow/make_variant.py`), over the full freeze in the
     verify worktree (`namesland/full_at.sh`, KEEP unset; the Bazel wrapper retried once after a transient remote-cache
     error, the second invocation 145 of 145 targets, 143 passing, the two probe-caused failures `//core:guardrails` and
     `//core:census`). `compare2.py` with the counts mask against this worktree's frozen oracles: **all 73,413 frozen
     keys answered and equal, none moved (counts, MirJson, execution and test plans), none absent**; 16,903 new keys,
     the run's by design (the parity lanes' and the ladder report's temporary paths) and the 25 of step 1's new test
     texts (`core_tests_normalizer`'s RefusalsNotCrashesTest and M2M case: 14 module builds, 11 compiles). The run's
     38 GB folder deleted; the verify worktree clean and detached.
   - *Gates* (at `b3079159e`, the slice's docs commit -- run on `c3573afcf`, its tree byte for byte, before the fill's
     commits were replayed so that every commit builds; the docs are no test's input, G17): `cargo test --workspace` (872
     passed, 0 failed, 47 ignored), `cargo clippy --workspace --all-targets -- -D warnings` and `cargo fmt --check`
     clean. Bazel `test //... --keep_going --local_test_jobs=2` (1,838 s): 586 targets, 584 passed, 2 skipped, none
     failed or timed out; of `rust/BASELINE.tsv`'s passing targets every one passes but the three gone with their code
     and ledgered (`//core:core_tests_ide`, `//core:core_tests_lexer`, `//docs:update_dialect_capability_test`); the
     37 targets new since the baseline all pass, `//rust/lite-normalizer:lite_normalizer_test` and
     `:normalizer_differential_test` (38.2 s) among them. After the last edits (the view-body test whole again, the
     poison key's dated count; the MANIFEST's and this entry's refusal split corrected), the crate's, the guards' and
     the oracles' targets again: 3 of 3 passing (the differential 36.1 s). `ledger_check.sh c4a39e06d`: 88 rows ok,
     none missing.
   - *Java behaviours that look wrong beyond census ASK 13, ported as they are* (lines at ad86fa895; each the owner's):
     ROT:247-256 the hash arm has no arity guard -- `md5()` is a raw `ArrayIndexOutOfBoundsException` from a user's
     text (step 1's list missed it), `md5(a, b)` drops `b` -- and ROT:323-330 `convertDate()` with no argument the same;
     JCE:843 `determineTargetTable`'s text doubles `mapping=` (`mapping=mapping=a::M`, or `mapping=store=<db>`) through
     `hopTarget`; JCE:624-633 `mintNavSlotAlias` drops a main table's schema; JCE:192-213 and MN:2111-2118 a primitive
     property passes "non-class property type" (refused a step later, or built as `new(@String, ...)`); JCE:415-419 a
     walled view refuses a routed navigation that never reads it; JCE:567 vs :585 one route collects the written join
     and translates the declared one; MN:1695-1699 the INNER-filter rebuild drops `sourceUrl` and any source override;
     MN:2562-2602 a view-on-view column re-resolves against the mapping's database, not its reference's; MN:340/:404 a
     `~func` set binds as `ClassBinding.Pure` (no relational source); MN:539 the clean-sheet door does not flatten
     enumeration mappings with includes; US:467-512 synthUnion's pair-entry merge reaches no answer, only its errors;
     AS:87 the pre-pass looks an association up directly where synthesis resolves it through imports (an import-only
     Relational association mapping is refused first); XS:140 a Relational end's pipeline is the class's main source
     even for a non-root set; MN:1080 and MJN:85-93 a ModelJoin's ends and its nested ModelJoin chosen by class, last
     match, own mappings only; RR:131/:184 `bindSrc` and `substVars` ignore lambda shadowing; MPP:73-78 a pre-pass
     ModelException naming another element walls that element, not the mapping; MPP:237-240 a class's last Pure set
     replaces the earlier, whose chain is not checked; SSR:40-43 one store substituted twice, the last wins; SSR:137
     a substituted Embedded block loses its `~primaryKey`; ModelNormalizer:171-172 PRE/POST bodies resolve under no
     imports (their owner is the function's name, the imports are keyed by its id); M2mRouteGuards:121-133 an empty
     declared set id is not the default; DC/ROT:671 `default.T` is normalized only in the column-reference arm. Also
     found while reading the engine (the register helper): lite refuses an M2M class-typed property whose class has no
     set ("targets unmapped class", MN:1235-1241) where the engine accepts one whose transform returns the property's
     type (`ClassMappingThirdPassBuilder.java`:103-109) -- a divergence with no row.
   - *The owner's choices, taken conservatively*: the same-package fallback kept (tried, never found); ROT:610/720 as
     NotImplementedException (deferred, as the sibling); the two raw sites in names- and types-tier code unchanged;
     `Pipeline`'s ledger `&mut` (US:392); ModelNormalizer:220's identity by statement nodes (a shared `Arc` from the
     adoption would make it `same`); MN:742's operand order by Java's equality key, which cannot wall two lines by a
     position accident as Java's `toString` order could (census §4's hedge; no text differs); `Unported` kept as the
     port's marker; the differential's four threads under Bazel; whether the differential (48 s) stays in the local
     gate.
   - *The normalizer batch (2026-11-14/15; rulings 29, 30, 34 and the owner's ruling of 2026-11-15 on ruling 30's
     frozen-answer clause, ruling 37 (a)).* The fixes the owner ruled for E, made after the slice and before F freezes,
     in Java and Rust together, each tagged ENGINE-SOURCED (the engine asked: legend-engine 4.145.0 on the engine
     runner's class path, `port-scratch/normbatch/engine`) or LITE-ONLY, each measured first by one instrumented build
     of the base (`port-scratch/normbatch/reach`, every normalizer-oracle ask strict and tolerant, `runs/reach.tsv`),
     each re-freezing what it moved in its own commit from two byte-identical Java runs, every moved ask attributed
     (`rust/oracles/normalizer/attribution-2026-11-15-normalizer-batch.tsv`, the MANIFEST's block). Item 1 (`59787797c`,
     ENGINE-SOURCED, run): a VARCHAR's size is a 64-bit integer, the engine's Integer (`RelationalDataType.Varchar(long
     size)`, every sum, doubling and maximum in Java and Rust): asked of the engine, the VREPL view's RP6 column, a
     VARCHAR(2000000000) replaced, is VARCHAR(4000000000); `KnowledgeLayerTest` and lite-names' table pin it (they
     pinned the wrapped -294967296) with five VBIG cases past an int; reach 0, no oracle moved. Item 2, census ASK 13's
     ten: `fbe06d321` (b) an unknown XStore / ModelJoin association is "Can't find association 'x'" (run; it was a
     NotImplementedException naming the kind; E 218 asks / 75 texts; its follow-up `b77a6bf47` mends
     `LegendLiteGapTest`'s association-mapping case, which `fbe06d321` broke: it asserts what XStore and ModelJoin do
     over a declared association -- they compile -- and the engine's refusal of an unknown one); `6419dec51` (a) an
     embedded block keeps its `~primaryKey` when an association entry is injected (read) and (c) a view-backed set's
     EnumeratedExpression and OtherwiseEmbedded read through the view's frame (run; E unmoved); `3c3e8b6f2` (e) the
     mapping facts name a union member and a routed target by the effective set id, the first match (run; E 216 / 72);
     `2ea106085` (f, g) an enumeration mapping id taken twice across a closure is "Duplicated enumeration mappings found
     with ID 'x' in mapping 'M'" and an unknown value "Can't find enum value 'C' in enumeration 'E'" (run; E 72 / 24);
     `d25682e95` (d, h; LITE-ONLY, moving nothing) declaredAssertion reads a join terminal's kind through a view and a
     Database declared twice lifts its views once; `202b4c624` (i) an include cycle is named by its members alone (run:
     the engine's "Cycle: w::A -> w::B -> w::A"; its walk is hash order, so lite's is the declared order, S1393; E 6 / 2,
     the order of two A -> C -> B triangles); `b55232609` (j; LITE-ONLY, landed under ruling 37 (a)) an AggregationAware
     set's aggregate view sets keep their own declared keys (E 35 / 15; the one tagged ask unmoved is a view lift that
     fails first). Item 3 (`202b4c624`, PARK-26, run): the engine refuses one mapping included under two spellings as
     "Duplicated mapping include 'w::A' in mapping 'w::B'", by the resolved name, which lite already answered for every
     shape tried; the duplicate check now compares resolved names in Java and Rust, PARK-26 closed
     (ParkedWorkLedgerTest, PARKED_WORK_LEDGER, lite-guards' anchors, dated); E unmoved. Item 5 (`59475c162`, S1376,
     run): a view's own missing join is the engine's "Can't find join 'J' in database 'D'" (E 6 / 2); a `{target}`
     terminal in a view is not ported -- the engine compiles the view and plans no query over it (a NullPointerException
     at plan), so lite has nothing to match without walling a view a strict build keeps; written in S1376, reach 0. Item
     6 (measured and proposed, nothing changed): every G-refused spelling in 0 texts (like, charindex, locate, capitals'
     COUNT/SUM/ABS; mod over floats, md5 over an integer, sub over varchars: the 11 mod, 9 hash and 11 sub texts are
     integers and strings); the engine's SQL per call on H2 and DuckDB asked (like/charindex/locate refused at plan on
     both; capitals refused on H2, planned lower-case on DuckDB; mod over floats mod / cast(fmod as integer); md5 over
     an integer the dialect's hash; sub over varchars a minus); the proposal per call, for G with ruling 36, is in
     `port-scratch/normbatch/item6.md`. Item 7 (`029a63c12`, ruling 29's second policy): md5() and convertDate() with no
     argument and md5(a, b) refused by name (run: the engine compiles them and refuses at plan, so they stay deferred);
     `KnowledgeLayer.superClass`'s raw ISE is the engine's "Can't find type 'X'" (run; 11 asks / 4 texts); a view
     declaring a column twice is refused by name (run: the engine compiles it and fails at plan, "Cannot cast a
     collection of size 2 to multiplicity [1]"; LITE-ONLY wording, landed under ruling 37 (a); 18 / 6);
     `resolveSynthesized`'s ResolutionException walled at its element in a tolerant build (LITE-ONLY, reach 0) -- the
     names oracle re-frozen with it (models.tsv 74,260 lines, the lineage of an absent key now the superclass refusal;
     stores.tsv 18). Item 8 (`aa487f539`, ROT:610, run): a lambda in a relational expression anywhere but an array
     lambda function's second argument, and a `$x` out of every lambda, are the model's errors (the engine refuses the
     model: "Error in 'w::M'", "The lambda parameter 'x' is not in scope"); array_filter's lambda, which the engine
     compiles, stays a deferred refusal; ROT:720 (isNull with two arguments) stays deferred, as the engine compiles it
     and refuses at plan (E 9 / 3, the slice's cases). Item 9 (`fef8fa43f`, ASK 15, run): `resolveAssociation`'s
     same-package fallback deleted, as the engine refuses an unimported sibling ("Can't find association 'P_F'"); E
     unmoved, since D's own-package tier resolves such a name first (D's divergence, listed for the owner). Item 10
     (`847a12e7c`, Rust only but a Java comment): GBS:342 compares a Double literal by Java's bits; the model holds a
     derived property definition by `Arc` (FrontCodegen's rule, records regenerated), lite-names' adoption shares it and
     ModelNormalizer:220 is identity (lite-base's `same`); US:797 dedups class mappings by their codec text, every
     component equals reads (a source position too, which no two sets of one model differ by alone); a Rust unit test
     pins GBS's (`a_double_literal_matches_by_javas_double_equals`), none US's, and no text reaches either;
     `Thrown::Unported` and the `unported!` macro removed (the differential's UNPORTED bucket stays, empty); ad86fa895's
     comment slip fixed ("association lookups", Java and Rust); both differentials equal. Item 11 (`527419708`, S1394,
     LITE-ONLY): Java compares an XStore association's two lines modulo AND/OR commutation by record equality
     (`MappingNormalizer.sameModuloCommutation`) where it ordered the operands by `toString`, positions included -- the
     accident shown on hand-built conditions against the base's jars (`port-scratch/normbatch/i11check`); reach 28 / 10,
     E unmoved. Item 4 (`47d13b73f`, census ASK 10, LITE-ONLY, landed under ruling 37 (a)): (a) a view's wall its first
     line (none moved: every tagged view wall one line, so the split is unexercised); (b) resolveAllStores'
     duplicated-include and include-cycle refusals wall their mapping in a tolerant build (a cycle: its first member),
     E.4's untyped service parameter walls its service (a Rust unit test; no Java one), AggregateViewLift's failure
     poisons its class (functions and bindings withdrawn) where it walled the mapping; (c) a walled mapping's lifted
     functions leave with it (no text reaches this once (b) poisons the aggregate view failure, the one that did, and no
     test exercises it); (d) an association's NotImplementedException defers in a strict build too, as a class's does --
     a change of what a strict build answers, so ENGINE-OBSERVABLE, not LITE-ONLY as it was tagged (corrected by the
     second batch, below: its item 4 (e), `e8ac002d0` and `2505f9d1d`, asked the engine site by site and supersedes (d) where the engine
     refuses at compile). E
     468 / 157: (b) 84 / 29, every tolerant ask tagged (the aggregate view's one ask among them, whose orphan goes with
     its class); (d) 384 / 128, each now answered strict -- the 243 tagged strict asks unmoved are refused first by
     another ModelException (read from the run's forms). E.3c's IllegalStateException still escapes (a pipeline-order
     assertion: a bug is never walled). Item 12 (`b1d8fe8e0`): S1376 and S1378 marked FIXED with their commits; S1393 (the
     include cycle's order), S1394 (the XStore lines' comparison) and S1395 (the M2M unmapped class, read:
     `ClassMappingThirdPassBuilder.java` :96-115) written. Ruling 37 recorded (`503a98560`, docs only): §10's ruling,
     rows S1381-S1392 and S1395 ruled, the second batch carried.
   - *The batch's re-freezes.* The normalizer oracle: 1,059 moves over the batch, 1,053 distinct asks over 358 texts (2b
     218, 2e 216, 2fg 72, 2i 6, 5a 6, 7 29, 8 9, 2j 35, 4 468), each in its item's commit, each ask one the reach run
     tagged with the item's site, none untagged (`rust/oracles/normalizer/attribution-2026-11-15-normalizer-batch.tsv`,
     the MANIFEST's block); items 1, 2ac, 2dh, 3, 9, 10 and 11 moved nothing (a confirming run each, or the differential
     for item 10). The names oracle: item 7's re-freeze (models.tsv 74,260 lines, stores.tsv 18; the MANIFEST's note).
     The probe: the corpus lanes (//spec:corpus_duckdb, //spec:corpus_h2) under the probe v2 at the base and after each
     item that moved a front-oracle answer -- NN0 aa13a72da, NN1 item 1, NN2 2b, NN3 2e, NN4 2fg, NN5 3 and 2i, NN6 5a,
     NN7 7, NN8 2j -- each 16,202 keys answered, all equal (items 2ac, 2dh, 8, 9, 10 and 11 moved no front-oracle
     answer, so nothing downstream of E could move); then two complete runs at the last code commit, 47d13b73f (NNZ3,
     NNZ4; each its own tagged probe copy; 143 of 145 targets passing each, the two probe-caused failures //core:census
     and //core:guardrails): of the 73,413 frozen keys all answered, all equal, none moved or absent, in each -- no
     count, MirJson id, execution plan id or test plan id moved, so rust/oracles/plan, identity and mir are not
     re-frozen and no attribution file is written. Keys answered by both runs that the oracle does not hold, outside the
     freeze's exclusions (24 //core:ladder_report, the Postgres lanes' and 168 integration and server test models'
     temporary-path keys a run): 66 -- 64 in the core_tests_normalizer lanes, 2 in the core_tests_integration lanes,
     each matched to its text by the probe's own model id (`port-scratch/normbatch/keymap`), none with a plan id: 26 of
     the slice's step 1 texts (RefusalsNotCrashesTest's 14: their 14 module builds and 11 compiles, new at the slice's
     own probe, and TRANSLATED_SHAPE's bodies compile), 3 the bodies compiles of three of those texts that item 4 (d)
     lets a strict build compile (the ModelJoin shapes), and 37 of texts this batch added (NormalizerBatchTest 20,
     RefusalsNotCrashesTest's new cases 14, IncludeRulesTest's PARK-26 text 1, LegendLiteGapTest's `b77a6bf47` texts 2).
     Against the slice's count, 16,941 new keys = its 16,903 + these 40 - the 2 bodies compiles of LAMBDA_ARGUMENT and
     LAMBDA_PARAMETER, which item 8 makes a strict build refuse. None is added to the oracle, which freezes the base's
     keys and this batch moved none (namesland/refreeze3.py would add them: the lead's). A first pair at the same commit
     (03:48-04:10) ran without the probe -- its LiftedViews hunk no longer applied over item 4's wall line -- and
     answered nothing; the probe copy's hunk context rebased (normbatch/tools/make_variant4.py), the pair re-run. Every
     run's output folder deleted.
   - *Gates* (at `503a98560`, the code of `47d13b73f` with the two docs commits): cargo test --workspace (874 passed, 0
     failed), clippy -D warnings and fmt --check clean (CARGO_TARGET_DIR in the batch's scratch, Rust 1.99.1); the full
     Bazel suite, //... --keep_going --local_test_jobs=2: 584 of 586 targets passed and 2 skipped
     (//tools/guards:classpath_test, //tools/guards:markdown_inputs_test), every target passing in `rust/BASELINE.tsv`
     passing but the three ledgered gone ones (//core:core_tests_ide, //core:core_tests_lexer,
     //docs:update_dialect_capability_test); `port-tools/ledger_check.sh c4a39e06d`: no MISSING. The early gates after
     each item (`port-scratch/normbatch/tools/early.sh`: the normalizer, compiler, integration (H2 too), architecture
     and guard tests, lite-normalizer's, lite-names' and lite-guards' targets with both differentials, the corpus
     verdict lanes, the parser-equivalence ratchet) green at every commit; `own_corpus.matched` 3134 -> 3187 over the
     batch, each move regenerated by `update_ratchets` with its RETIRED_TESTS row.
   - *The owner's choices, taken conservatively*: name resolution's (D) own-package tier resolves `include A` and an
     unimported sibling association's simple name where the engine refuses both ("Can't find mapping 'A'", "Can't find
     association 'P_F'": D's, unchanged; `AssocSimpleNameProbeTest` runs through it); a mapping's own missing join keeps
     lite's words (the engine's getJoin would say "Can't find join", as a view's now does); a view's `{target}` terminal
     not ported (S1376); md5() / convertDate() with no argument, md5(a, b), isNull with two arguments and an array lambda
     function's lambda deferred (the engine compiles each and refuses at plan or plans it); a view declaring a column
     twice refused when the model compiles (the engine compiles it and fails at plan; landed under ruling 37 (a)); the
     include cycle's words lite's and its order the declared one (S1393); an enumeration mapping id written quoted keeps
     its quotes in the engine (''1''), lite's parser strips them (the reach run's note, phase 2's grammar unchanged);
     item 11's Java compares modulo commutation, the verdict any equality-consistent order gives, rather than ordering
     by an equality key Java does not have; item 4's include cycle walls its first member only (the refusal's element),
     and its (d) makes a strict build compile what an association's NotImplementedException defers (384 asks, among them
     RefusalsNotCrashesTest's three ModelJoin shapes) -- whether any such shape is the model's error upstream is the
     second batch's question (answered by its item 4 (e): two of the three are, in the engine's words since `e8ac002d0` and `2505f9d1d`); E.3c's ISE escapes a tolerant build; US:797's codec equality reads a source position the
     records' equals leaves out (no two sets of one model differ by it alone). The slice's own choices this batch
     settled: the same-package fallback deleted (item 9); ROT:610 the model's error (item 8; ROT:720 kept deferred); the
     two raw sites in names- and types-tier code fixed (item 7); ModelNormalizer:220 identity by a shared `Arc` (item
     10); MN:742's Java order (item 11); `Unported` removed (item 10). Corrections of the batch's own commits:
     `b77a6bf47` mends the `LegendLiteGapTest` case `fbe06d321` broke; `847a12e7c` corrects ad86fa895's comment ("store
     lookups" -> association lookups); nothing corrects `59787797c`.
   - *The normalizer's second batch (2026-11-15; rulings 34, 37 (b) and (c), 38 and 39).* The further E behaviours the
     slice listed, and the register rows ruled to take the engine's form, in Java and Rust together, before F freezes:
     each tagged ENGINE-SOURCED (legend-engine 4.145.0 asked on the engine runner's class path,
     `port-scratch/normbatch2/engine`, its cases `engine/cases/g1`-`g6`, `i1`, `i2`; run wherever the answer is an
     outcome, and executed through its PlanExecutor where it is a result, `engine/g5a-src`) or LITE-ONLY, each measured
     first by instrumented builds of the base (`port-scratch/normbatch2/reach`, `runs/reach.tsv` and `reach2.tsv`, every
     normalizer-oracle ask strict and tolerant), each re-freezing what it moved in its own commit from two
     byte-identical Java runs, every moved ask attributed (`rust/oracles/normalizer/attribution-2026-11-15-normalizer-batch2.tsv`,
     the MANIFEST's block). The engine's S1382 SQL fails on DuckDB, and on H2 by the data: the run that held S1382.
     Item 0 (`0f4f0d0b0`): two complete probe runs at the base (NB2Z1, NB2Z2), each 73,413 of 73,413 frozen keys equal;
     the 66 keys both answer that the identity oracle did not hold frozen and attributed
     (`rust/oracles/plan/attribution-2026-11-15-normalizer-batch2-keys66.tsv`: 26 the slice's step 1 texts, 37 the
     first batch's, 3 `47d13b73f`'s). Item 1, the ~25 behaviours, in four commits: `f5a9ce042` (JCE: a chain that
     leaves the table it is at is "Mapping error: the join J does not contain the source table T", the engine's
     validatePropertyMappings, run, and a hop's text names its owner once; an embedded or otherwise-embedded primitive
     "only complex classes can be the target of an embedded property mapping", run; a schema-qualified main table's
     slot keeps its schema, run; a routed navigation reads no walled view, LITE-ONLY; E 42 / 14), `1a30c5474` (the
     pre-pass walls a mapping a refusal names, LITE-ONLY; a class's M2M chain walked through its root set, run; one store
     substituted twice in one include is legend-pure's "Store substitution error: multiple substitutions for <store>",
     read; a substituted embedded block keeps its ~primaryKey, read; E unmoved), `c1464bdc1` (an XStore line naming a
     non-root set navigates through that set, run, E 9 / 3; a ModelJoin's ends are their classes' root sets and a
     nested hop's ModelJoin is found in an include, run; an included association mapping's name resolves through its
     own mapping's imports; E otherwise unmoved), `3970872b3` (a view-on-view column in the view's own database, run; a
     clean-sheet mapping's enumeration mappings with its includes'; a shadowing lambda left alone by bindSrc, run, and
     substVars; a function condition's imports by its key; the (INNER)-filter rebuild keeps its sourceUrl; E unmoved);
     left as the engine shares them, noted: US:467-512 (a pair-entry merge no answer reaches), MN:340/:404 (a ~func
     binding, seen only in a mixed union the engine refuses), M2mRouteGuards' empty id (the engine's rule; `['']` would
     need the grammar), JCE:567/:585 (no divergence at the site); item 23's quoted `"default"` schema, the parser's or
     the names tier's, written into S1376 for the owner. Item 2 (`685b28f0c`, S1395, run): an M2M class-typed property whose class has no
     set passes a conforming transform through, else "Can't find class mapping"; with item 3's S1389 (`pAllVersions`
     only for a temporal p, else "Can't find property 'pAllVersions' in [T, Any]", run); E 138 / 46. Item 3:
     `f1989ca67` (S1384, each direction by its own join, run, E 9 / 3; S1387, the week start exact and refused in the
     engine's words, run on a Sunday and a Saturday; S1386's comment, run); `de0d0be35` (S1390, the engine's main-table
     refusal and one table through two databases, run, E 21 / 7; S1382's comments; its two-databases clause superseded
     by `77591e8f2` under the owner's ruling 39: lite refuses one table named through two databases, as main does, a ruled
     divergence, reach 0) and `38b21215c` (S1390's tolerant half:
     an association whose end's set has no inferable table withheld, never anchored on the join's table; 0 asks moved,
     reach 0 in the oracle, its test the case; it completes `de0d0be35`); S1382 HELD (the emission waits on the lowering: carried to I); S1388 run, NOT fixed (the
     result reader's, J: carried); S1391 measured, NOT done (no text held reaches a wrong row; carried to H with E's
     share). Item 4: `6a8d9ae58` (a), a mapping's missing join "Can't find join 'J' in database 'D'" at every E site,
     run (E 540 / 184; completes `59475c162`'s view case); `6ff7c5398` (b), US:797's Rust set equality Java's equals
     exactly (a position and the target-set map's order no part of it; 234 comparisons over the differential, none
     where the old and the new differ; Rust only); `749d789da` (c), E.4's untyped-parameter wall's Java test, and the
     first batch's item 4 (c) truncation deleted as unreachable (supersedes that part of `47d13b73f`; a confirming run
     equal); (d) a quoted enumeration mapping id measured and written as S1397 (33 asks over 11 texts, the words differ
     on 18 / 6), nothing ported; `e8ac002d0` and its follow-up `2505f9d1d` (e), the lead's addition: the first batch's `47d13b73f` (d) -- an association's
     NotImplementedException out of a strict build's errors -- changed what a strict build answers, so it was
     ENGINE-OBSERVABLE, not LITE-ONLY as it was tagged; its strict reach censused by the site that threw (627 asks over
     211 texts, 411 / 137 reaching one at the batch's head) and the engine asked on every site's texts: where it
     compiles (a Pure-set end 216 / 72, an end with no Relation or Relational set 117 / 39, a Column-bodied line 9 / 3,
     a nested hop to a Pure set 3 / 1; corpus fragments it refuses for another file's class, as lite does, 18 / 6) the
     deferral is kept; where it refuses at compile -- a ModelJoin's parameter pairing (types, a self-association's
     names, "Cannot pair": 9 / 3 each), a shared parameter name's body under each direction's binding (6 / 2), an
     XStore line's property (9 / 3), the parameter count -- lite now refuses in its words at its point
     (`MappingValidation.requireEngineModelJoin`, `requireEngineXStore`, `enginePairing`; exact shapes only), E 42 / 14,
     superseding (d) at those sites; a temporal self-association's names (9 / 3) held for the owner (S1399). Item 5: ruling 38 recorded (`6a3cb3a7d`, docs only); the own-package tier measured and
     written as S1398 for the owner (no resolution changed).
   - *The second batch's re-freezes.* The normalizer oracle: 801 moves over the batch, 801 distinct asks over 271 texts, each move in its item's
     commit, each ask one the reach runs tagged with the item's site, none untagged (1a 42, 1c 9, 2 138, 3a 9, 3b 21,
     4a 540, 4e 42); items 1b, 1d, 3c and 4e's follow-up moved nothing (a pair each), 4b nothing (the differential,
     Rust only), 4c nothing (a confirming run).
     The differential equal at every commit (74,364 of 74,364). The names oracle: unmoved (a run of the measuring
     build with the tier on, every file equal to frozen: models.tsv 74,292 lines, queries.tsv 31,297, stores.tsv 74,292, calls.tsv 14,454, duplicates.tsv 74,292, each equal). The probe: corpus and core lanes
     (//spec:corpus_duckdb, //spec:corpus_h2, the normalizer and integration lanes) after each item that moved a
     front-oracle answer -- NB2L1 `f5a9ce042`, NB2L2 `1a30c5474`, NB2L3 `c1464bdc1`, NB2L4 `3970872b3`, NB2L5
     `685b28f0c`, NB2L6 `f1989ca67`, NB2L7 `de0d0be35`, NB2L8 `6a8d9ae58` -- each 19,276 frozen keys answered, one moved:
     M s:007b64a7... (the corpus judge lanes' buildModule) `model.LiftedViews.functions` 142/45 -> 138/45, item 1's
     JCE:415-419 (a variant run, NB2V1, of `f5a9ce042` with that hunk reverted answers it as frozen); then two complete
     runs at the last code commit, `77591e8f2` (with `08bdce13a`, the generated claims file, data only) (NB2Z3, NB2Z4): each its own tagged probe copy, every hunk checked to apply first; 142 of 145 targets passing each (//core:guardrails, probe-caused; //core:census, probe-caused and red at the commit for the batch's own reason too, which the suite fix `fc8966a9a` mends; and //core:update_generated_4_test, the generated claims file `08bdce13a` brings up to date); of the 73,479 frozen keys 73,473 equal in both, three moved (counts) and three answered by neither -- the 1a row (the corpus judge lanes' module, model.LiftedViews.functions 142/45 -> 138/45), 4e's two shared-name ModelJoin texts (now refused strict: their compileModel counts moved, their bodies compiles, which item 0 added, gone) and item 2's changed OneIndexTest module text (its key replaced) -- re-frozen and dropped with their attribution (`a78a2f390`: `rust/oracles/identity/attribution-2026-11-15-normalizer-batch2-refreeze.tsv`, the identity MANIFEST's item 6 block; hits.tsv 73,479 -> 73,476); no MirJson, execution plan or test plan id moved (mir-ids.tsv, plan-ids.tsv, rust/oracles/mir as frozen). Keys both runs answer that the oracle does not hold, outside the freeze's exclusions: 76, every one of a test text this batch added or changed, none added (38 named by text -- NormalizerBatch2Test's constants and formatted cases -- 36 more in the core_tests_normalizer lanes, NormalizerBatch2Test's composed texts and module builds; OneIndexTest's changed module; LegendLiteGapTest's new passthrough case). Two earlier pairs were stopped before they finished, at `e8ac002d0` and `2505f9d1d`, when a hole and then ruling 39 changed the code; the verify worktree reverted each time. Every run's output folder deleted (the measuring runs' tags kept, `port-scratch/normbatch2/tags`).
   - *Gates* at `fc8966a9a`, the last commit before this record: `cargo test --workspace` 879 passed, 0 failed; clippy `-D warnings` and `fmt --check` clean; the full Bazel suite 584 of 586 passing (2 skipped), every target BASELINE.tsv passes passing but the three ledgered gone targets; `ledger_check.sh c4a39e06d` no MISSING; the early gates green after each item; no test source names a replaced refusal text but in a dated comment. Not seen by the early gates, and found by the full suite at `a78a2f390`: //core:update_generated_4_test red at `e8ac002d0`, `2505f9d1d` and `77591e8f2` (the generated claims file, regenerated by `08bdce13a`); //parser-equivalence:parser_parity red from `f5a9ce042` (a template's second block a snippet of its own, refused at LEGEND_LITE) and from `3970872b3` (a clean-sheet text in an undeclared host), and //core:census red from `3970872b3` (a clean-sheet includer's two legacy reaches; red under the probe by design, so the item 6 runs hid it), both made green by `fc8966a9a`, test sources alone, the texts they build unchanged
   - *The owner's choices, taken conservatively*: S1382 held (the engine's SQL fails on DuckDB and, by the data, on H2;
     lite's relation groupBy cannot carry it), S1388 not fixed (the reader's), S1391 not done (its rows already the
     engine's for every text held) -- each the lead's; S1386's DuckDB past-the-end '' and H2's failing part below 1;
     S1387's class-level poison and H2's locale-dependent numbering; S1389's lineage order under multiple inheritance (not
     run); S1395's untyped transforms (9 / 3), subclass set ids and the passed-through child the resolver refuses; S1397
     (a quoted enumeration mapping id), S1398 (the own-package tier), S1399 (item 4 (e)'s held pairing) and S1376's quoted
     `"default"` schema, each written for the owner to rule (all four ruled divergences, lite's kept, by the owner's ruling 40,
     2026-11-15; S1399 carried to the milestoning port); ModelIntegrity's case check skipping a foreign-prefixed view column (engine "Can't find
     column 'id'", JCE:567's neighbour); two ModelJoins of one association (the engine compiles, the last used; lite
     refuses); a join-mediated filter reading the main table (the engine refuses at plan, lite plans); a three-table
     join lite compiles that the engine refuses; the clean-sheet arm's wall after lifting, which leaves its lifted
     functions (24 tolerant asks over 6 texts, the measuring build), as the legacy arm did before the first batch's 4 (c).
     Item 4 (e)'s holds (S1399): a temporal self-association's parameter names (9 / 3), and the shapes its checks do not
     decide, where lite answers unchecked as before -- a temporal end, an end whose sets are not plain or a body of
     several statements, a body beyond equal / and / or / not over property chains, an XStore line naming set ids or a
     class not mapped by one set (strict reach in the follow-up's message) -- and a typed parameter not spelled as its
     full path, which the engine refuses as "Can't find type 'X'" (an imported bare name) where lite, reading resolved
     names, compiles (2 / 1). The owner's ruling 39 (one table named through two databases refused, as main and
     java_bugFixes refuse it) is applied by `77591e8f2`, superseding `de0d0be35`'s two-databases clause. The suite fix's
     three pin moves, each dated for the owner's review (`fc8966a9a`): the own-corpus ledger's mapping-as-function 21 -> 22
     and the dialect census's MappingNormalizerTest extension pin 4 -> 5 (item 1's clean-sheet include test, moved
     there unchanged), and the reachback census's register gaining MappingNormalizer.java at 2 (its follow-up carried).
     Corrections and supersessions: `de0d0be35` carries `685b28f0c`'s rustfmt; `38b21215c` completes `de0d0be35`;
     `e8ac002d0` supersedes `47d13b73f` (d) where the engine refuses at compile (the pairing, a shared name's body, an
     XStore line's property, the parameter count), and records (d) as engine-observable, not LITE-ONLY; `2505f9d1d`
     completes `e8ac002d0` (its unmapped-end, spelling and nested-pairing holes);
     `6a8d9ae58` completes `59475c162`; `749d789da` deletes `47d13b73f`'s item 4 (c) truncation; `6ff7c5398` replaces
     the first batch's item 10 US:797 codec comparison (`847a12e7c`).
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `08bdce13ae`,
     `38b21215c5`, `3970872b32`, `3c3e8b6f2e`, `527419708f`, `59787797c0`, `6419dec517`, `749d789da1`, `847a12e7c4`,
     `ad86fa8951`, `b552326099`, `c1464bdc1f`, `d25682e95c`, `de0d0be354`, `fef8fa43ff` wholly; in part, their
     error-only part kept (RESORT section 6's table): `029a63c12a`, `1a30c54749`, `2505f9d1de`, `2ea1060856`,
     `47d13b73fe`, `685b28f0c6`, `e8ac002d05`, `f1989ca674`, `f5a9ce042e`; `2ea1060856`, `685b28f0c6`, `f1989ca674`
     keep words only. (Wording corrected 2026-12-12, stage J's follow-up.)

   **The element slice: step F as `lite-element` (2026-11-15;** [`PHASE3_CRATES.md`](PHASE3_CRATES.md) §10**).** E's
   carried include walk routed through one walker, a ModelJoin pairing E read one way corrected to a hold, F's Java made a
   refusal wherever a user's text reached a raw crash and its missing bounds check added, then F frozen (D, E with the
   boot layer, F: 74,418 asks), then ported family by family and held to the freeze byte for byte. Every measurement and
   tool is in `port-scratch/element/`.

   - *Step 0, E's carried include walk* (`5930cf4db`, PLUMBING): `MappingNormalizer.cleanSheetEnumerationMappings`
     enters `MappingClosures`' one include walk (`includedEnumerationMappings`; the legacy door's
     `Closure.enumerationMappings` the same walk with its policy): a clean-sheet includer skips an include the model has
     not, as before, a legacy one refuses it, as before; LegacyReachbackCensusTest's REGISTER back to MappingClosures' 2
     alone (dated, a RETIRED_TESTS row); Java and Rust tests pin the missing-include policy (direct and nested, strict
     and tolerant). Nothing moved: NormalizerAnswers 74,364 of 74,364 byte-identical, NameAnswers' five files each
     byte-identical, the Rust normalizer differential equal.
   - *Step 0b, the coordinator's addition* (`4e13412dd`, ENGINE-SOURCED, run; correcting `e8ac002d0` and `2505f9d1d`, as
     java_bugFixes_next's `0bde2ada6`): `ModelJoinNesting.pairEndVars` used the pairing of the direction whose source is
     property2's class for both directions of E's one predicate; legend-engine pairs each direction on its own, so with
     both parameters typed by a type both ends conform to (Any, a shared base) its first parameter is each direction's
     source (run: Firm_Person, `"root".FIRM_ID > "firm_0".ID` and `"root".ID > "person_0".FIRM_ID`), where lite's
     predicate meant direction 1 both ways. Engine-exact needs a predicate per direction, which E's one
     `AssociationBinding` and the resolver (H) cannot carry locally: so the hold, java_bugFixes_next's
     NotImplementedException, deferred (the association poisoned), register row SF1 for the owner, carried to H. A bare
     `Any` (the engine's "Can't find type 'Any'") unchanged: 2505f9d1d's hold. Reach 0 (normalizer 74,364 equal).
   - *Step 1, the Java changes before the freeze* (each with a Java test, `core/src/test/.../compiler/element/
     ElementRefusalsTest`): (a) `3a39152ec` PMC:415-440, `findProperty` on a walled cyclic class (a tolerant build)
     overflowed the stack, reached by 48 front-oracle asks over 16 texts: refused by name in ModelIntegrity's words for
     the same cycle, attributed to the walk's start (its path a `LinkedHashSet`, a diamond no cycle); `18feff3fe` PMC:439,
     a lookup of a walled association end [2..1] threw a raw IllegalArgumentException: the bounds check's refusal under
     the association. (b) `5ec185d05` ruling 30's bounds check on function parameters, returns and association ends, the
     property check's rule and words ("parameter 'x' of function w::f: invalid multiplicity — upper (1) must be >= lower
     (2)", "return of function ...", "property 'a' of association ..."), FunctionCompiler's false comment ":85 a STRICT
     build never gets here" made true; the engine asked first (SF5: it compiles a parameter, an end and a property
     [2..1] and refuses a return only by its body check); reach 0 front-oracle texts (the cases alone, lifted functions
     counted). (c) measured, no Java change: `resolutionUniverse`'s HashSet reaches a test plan only through
     JudgmentFacts:117's `Any` slot, and no `byClass` of the host test plans, the values index or the four archived
     database-judge plan files holds `meta::relational::metamodel::Literal` (prelude.pure:3622, the one `Any`-typed key);
     carried to testplan with that reach. (d) the raw sites beyond (a)'s two, ported as they are and listed: findTable's
     duplicate column and DECIMAL scale (21 asks over 7 texts), a walled class's [2..1] property met by findClass,
     isSubtype and findProperty (9 / 3), a nested function type's [2..1] escaping `from` raw even strict (the cases), an
     all-broken overload set rethrowing the bound's IllegalArgumentException.
   - *Step 2, the oracle* (`03d5017bc`, ruling 31; `rust/oracles/element/`, its MANIFEST): `frontoracle/ElementAnswers`
     drives D, E with the boot layer (`Compiler.normalizeWithSystem`, by reflection) and F (`PureModelContext.from`
     with the boot's checked layer), never G -- `Compiler.compileErrors` goes on to `compileAllBodies` whenever the
     elements compile, so the entry is `from`'s integrity result; the boot layer is in because the platform's profiles
     are prelude elements (680 texts use `doc`). 74,418 asks over 26,347 texts, the front oracle's and 43 cases (the
     bounds, the walled cycle, the swallow, GraphEdgesTest's every text, one per integrity check and one with all
     thirteen), strict and tolerant; two runs byte-identical (850 s, 845 s); forms 1.9 GB archived (19.8 MB). Reach,
     front oracle (texts, strict): classes 8,478, functions 12,697, associations 1,964, enums 1,451, databases 6,038,
     mappings 5,128, runtimes 4,185, services 503, data spaces 1,918; derived properties 1,301, constraints 251,
     supertypes 1,018; P6 facts 458; isSubtype bounded 52; GE2 refusals 8 (1,822 texts name `graph::graph`); the gate's
     own duplicates check 0 (a prelude shadow dropped, a system redefinition refused before F).
   - *Step 3, the model and type methods* (`f69497a5b`, census §8): `lite-types` gains `Multiplicity::from` and
     `platform::erase_tds_row` (its layer `compiler_element_type` reaches `protocol` and `builtin`: the edges to
     `lite-front` and `lite-builtin` added, crate-layers.txt dated), `lite-model` the `NormalizationFacts` keyed lookups
     (`element_methods.rs`); the `DatabaseDefinition` lookups beyond the default schema needed nothing (every one Java
     makes is `ModelBuilder`'s, which `ModelIndex` answers). The differential added one: `Function::java_equals`
     (`581367292`, step 5).
   - *Step 4, the crate* (PHASE3_CRATES.md §10): a skeleton first (`d2559bae1`: every module, type and cross-file
     signature; `typed.rs` and the cells' plumbing in full), then five helpers filled the families in parallel on
     disjoint files, line for line against 18feff3fe -- the type kernel (`type_classifier`, `store_compiler`'s
     `table_schema`, `equality_keys`' `is_key_stereotype`), the element compilers (`function_compiler`, `class_compiler`),
     the integrity pass (`model_integrity`, its 13 checks in Java's order, `with_element` a fold over the wall sink),
     GraphEdges' F-time rule (`graph_edges`, GE1 and GE2; GE3 left for the Cypher wave) and the model (`model`: P1-P10,
     `CheckedLayer`, the overlay) -- and a sixth wrote the differential; every branch cherry-picked here, the worktrees
     and branches removed. Census §3's DON'T PORT rows are out (PMC's public constructors and 4-argument `from`, MI's
     3-argument `check`, FC's DecisionProbe hook, GE3, ModelContext's overridden defaults, `TypedNominal`/`TypedElement`,
     `TypedFunction`'s test constructors, `TypedConstraint.externalId`/`of`), §4's RE-EXPRESS rows applied (ModelContext
     as `Model`'s inherent methods; `derived` named fields, only `Reach` F's; `packages`, the platform tables built at
     freeze; the universe a `contains` plus an ordered list; `Walked` the cell's cached refusal; TC:47 `lite_types::ENUM`,
     TC:111 the name classified directly; MI:434 a direct bounds test, MI:486 a match, MI:553 the literal names; FC:77's
     swallow a typed `Result`). The design: the model BORROWS its `ModelArena` (no `unsafe` in the crate: the owning
     handle and its erasure are the FFI's) and owns its index; the classifier and compilers are per-call views; the
     element memos `OnceLock` cells per FQN known at freeze, a refusal cached, one `Arc` per overload; `Reach` a mutex
     map computed outside its lock; `CheckedLayer` one `IdSet` per kind over the boot's very `Arc`s (the index adds
     `Arc`s, never records); a method that makes a `Type` takes the caller's arena; `Model` `Send + Sync`, checked at
     compile time. `TypedFunction` derives `PartialEq` and hashes by hand over a subset (protocol records are
     `PartialEq` only; H's resolver hashes calls by value, so a `Hash` is needed). Size: 8,979 lines with their 136 unit tests (model
     2,274, model_integrity 1,997, graph_edges 1,464, type_classifier 1,326, function_compiler 688, class_compiler 539,
     typed 314, store_compiler 220, lib 92, equality_keys 65); the differential 1,175 and its support 2,112 (the
     generated records 653).
   - *Step 5, the differential* (`tests/element_differential.rs`, `//rust/lite-element:element_differential_test`, large,
     in `//gates:core`): Rust writes ElementAnswers' canonical text for every ask over lite-names, lite-normalizer (a
     dev-dependency: `compiler` may not reach `normalizer`) and lite-element, the boot layer composed in its test support
     as `Compiler.boot()` and `normalizeWithSystem` compose it (the planner's code, not the crate's); the codec records
     are FrontCodegen's new element mode (`//core:element_records_rs`, `//rust/lite-element:update_generated`).
     Milestone 1: the boot's NormalizedModel equal to boot-normalized.tsv, all 1,013 elements -- Rust's E over the boot
     layer, never differentially held before, needed nothing. Milestone 2: boot.txt equal. Then **74,418 of 74,418 asks
     identical to Java's** (214 s, release, 4 threads; Bazel 189 s), after one fix the trial found: 118 asks over 104 texts
     differed where Rust compared two function declarations by their derived equality, source positions included, and
     Java's record `equals` leaves them out (lite-platform's `DeclarationTable::of` and the model's `find_function_by_id`;
     `Function::java_equals`, Rust only, its own commit).
   - *Register rows* S1000-S1004, each written for the owner to rule (ruled 2026-11-16, ruling 41: S1000 held and
     carried to H, the other four lite's kept; S1005, the qualified call under an import, ruled with them) (the engine
     RUN on the harness unless said): S1000 a ModelJoin's
     per-direction pairing held (step 0b, carried to H); S1001 CC:86's enforcement default (read and run); S1002
     ModelIntegrity's and TypeClassifier's lite-worded texts against the engine's (run); S1003 GE2's rule, lite-only (run:
     the engine compiles a misdeclared edge class); S1004 1 (b)'s four `[2..1]` answers. The register's numbering notes,
     ruling 15 and PHASE2.md's note say the owner's ruling on the blocks of 2026-11-16 (S300 to S399 the port's so far;
     S400 to S999 left to upstream, its Deephaven line S400-S499 and its bug-fix branches java_bugFixes* S500-S599; S1000
     and up the port's).
   - *Guards*: the Java guards that read F's sources keep running against the Java; `ErrorShapeGuardrailTest`'s pin of
     FC's one catch is restated as lite-guards' `the_element_compiler_catches_no_panic`, `NoEagerUserClassLoadsTest`'s as
     the model's cell tests (rows in `rust/RETIRED_TESTS.md`); `LegacyReachbackCensusTest`'s F rows,
     `CodeShapeGuardrailTest`'s PMC allowlist and `ArchitectureTest`'s `PROTOCOL_DESUGAR_DEBT` (TC:111) have no Rust
     form (re-expressed away) and retire with the Java.
   - *Java behaviours that look wrong, ported as they are* (lines at 18feff3fe; each the owner's): the raw sites of step
     1 (d); TC:114 a generic whose head is a primitive or an enum classifies (`String<Integer>`), TC:108 type-variable
     values beside type arguments ignored, TC:126 `Multiplicity.ofArgument`'s raw exceptions escape, TC:228/:260 an
     extension variable typed by no primitive accepts no value; CC:71/:83 the lifted FQN made even for a bound
     realization, CC:28 an unread `functions` field; FC:160 `returnsClassMany` takes a bare name only, FC:143 the shape
     text for an FQN with no function; MI:131-132/:209-210 any element passes as a store or a connection, MI:85-87 an
     association's derived properties checked for annotations alone, MI:533-554 only join and filter column references
     checked; GE:265-279 the to-many loop reads a superclass property the subclass redeclared, GE:195-215 a stored
     property and an association end of one name share `seen` (the end ignored), GE:248 an unmarked class's derived
     type markers read on the class alone; PMC:252-256 a walled class joins the reach before its cell is asked, PMC:257
     a raw exception on the reach escapes even a yes, PMC:320/:330 `contains` admits a function id the iteration never
     lists, PMC:394-399 `findFunctionById` lists an overload once per equal definition, PMC:774
     `milestoningWithIncludes`' `seen` starts without the root, PMC:624 an overlay's shadow check reads the base alone;
     ElementAnswers' header grammar leaves out three things its code writes (the F line's `same`/`apart`, X's `T|F`, the
     `D@` lines).
   - *The owner's choices, taken conservatively*: the boot layer in F's oracle (`requireAnnotations` reads the
     prelude's profiles); the reduced registrations (PlatformTables') handed to F, as Rust cannot yet build the
     lowering's; the model borrowing its arena; `find_property`, `find_type` and `find_table` allocating in the caller's
     arena; `TypedFunction`'s hand-written `Hash` over a subset; one `IdSet` per kind in `CheckedLayer`; the universe's
     ordered list declared (`elementFqns`' kinds in Java's order, each name at its first place, then the platform's names not
     already there, sorted in Java's String order; the oracle writes it sorted, so no frozen answer reads this order); `lite-normalizer` a dev-dependency of
     `lite-element` (the guards read `[dependencies]` alone; ruling 26 ratified lite-platform's test-only edge as a
     choice); `JStr::lossy` for names entering the arena (a lone surrogate becomes U+FFFD); the step 0b hold rather than
     an engine-exact emission that needs H; the integrity tests' boot classes stood in for.
   - *Gates* (the full suite at `f6a29822e` with this record's docs in the tree; after it a rustfmt commit and the
     docs alone, no test's input): `cargo test --workspace` 1,031 passed, 0 failed, 48 ignored; clippy `-D warnings` and
     `fmt --check` clean (Rust 1.99.1). Bazel `test //... --keep_going --local_test_jobs=2` (1,811 s): 589 targets, 587
     passed, 2 skipped (//tools/guards:classpath_test, :markdown_inputs_test), none failed; of `rust/BASELINE.tsv`'s
     passing targets every one passes but the three gone with their code and ledgered (//core:core_tests_ide,
     //core:core_tests_lexer, //docs:update_dialect_capability_test); the 40 targets new since the baseline all pass,
     `//rust/lite-element:lite_element_test`, `:element_differential_test` (189 s) and `:update_generated_test` among
     them. `ledger_check.sh c4a39e06d`: 98 rows ok, none missing. The early gates (`port-scratch/element/tools/early.sh`:
     the brief's -- //parser-equivalence:parser_parity, //core:census, every update_generated test, //core:
     core_tests_integration, //core:guardrails -- with the normalizer batch's set and the touched targets) green before
     every Java commit, 42 of 42 (a first step 0 run red at //core:census for the uncommitted ElementAnswers, which
     names a dialect before its allowlist entry: green re-run without it). The probe (EL1, `tools/probe_at.sh` at
     18feff3fe, the v2 probe in a tagged copy, the complete run, KEEP unset): 143 of 145 targets passing (//core:census
     and //core:guardrails, probe-caused), all 73,476 frozen keys answered and equal (counts, MirJson, execution and test
     plans), none moved or absent, 16,969 new keys (the run's by design and the slice's new test texts): no re-freeze;
     the 38 GB folder deleted, the verify worktree clean. No test source names a replaced refusal text but in a dated
     comment. Nothing held back by the stop condition.
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `4e13412ddf`,
     `5930cf4db3` wholly; in part, their error-only part kept (RESORT section 6's table): `2505f9d1de`, `5ec185d050`,
     `e8ac002d05`; `5ec185d050` keeps only a helper that `18feff3fe6`'s kept check uses. (Wording corrected
     2026-12-12, stage J's follow-up.)

   **The typer slice, stage 1a: the Java batch before G's oracle freezes (2026-11-16;** the owner's ruling 42,
   [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** The G census (`port-scratch/gcensus/REPORT.md`) ruled; the
   Java changes the owner ordered before step G's typed oracle freezes, each its own commit with Java tests, F's with
   lite-element's Rust twin; every measurement and tool is in `port-scratch/typer/` (its RESUME.md). Research by four
   read-only helpers first (`typer/research/`: the policy-2 sites, ContextReading, the view lift's spellings, the
   observables of ASK 2), each site run on lite at the base and on legend-engine 4.145.0.

   - *Item 1, ASK 18 (ii)* (`cc2f4dd41`, LITE-ONLY; register row S1006): an inlined lifted view's node reads exactly the
     columns ruling 36 newly accepts at the view's declared type (SpecCompiler.familyRelabelled, the one pairing of
     ruling 36, and viewInfo; TypedViewRelation.of). Measured: the bare root over `plus(T.I, T.F)` plans X as
     Integer[1] (it planned Float[1]) where the query says Integer[0..1]; under select(~X) the plan column Integer[0..1]
     and the MIR output column BIGINT over a DOUBLE plus, no cast (the engine labels such a column Varchar(1024):
     nothing to match; for the owner).
   - *Item 2, ASK 17: HELD for the owner* (no commit). The implementation helper stopped on two points the ruled design
     cannot meet as written: the lowering knows no dialect, so "the engine's words, per dialect" needs a planner-wide
     fact (H2 `toPostgresModel.pure:277`, every other `dbExtension.pure:192`), and a Nil-typed deferral column is refused
     at H4 in lite's words; the capitals lifted as ruled plan `SUM` under a view's ~groupBy as `SELECT MIN(...)` (a
     silent wrong value: ViewRelation asks isGroupReducer by spelling) and `COUNT` meets a raw IllegalStateException --
     and the engine refuses `COUNT`, `SUM`, `ABS` on DuckDB too (run; item6's "DuckDB plans abs(I)" did not hold: a
     case-insensitive file system). Reach 0 texts; `typer/item2/` holds the trial (all nine cases compile there). The
     other parts did not land alone either: md5's type-only assertion types and plans in the trial (DuckDB `md5(I)`, the
     engine's; H2 `RAWTOHEX(HASH('MD5', I))` where the engine calls `legend_h2_extension_hash_md5`), and the `mod` and
     `minus` shims, walled by name, refuse the whole view where the engine plans its other columns. Nothing in E
     changed, so the normalizer oracle was not re-asked.
   - *Item 3, ASK 4* (`dad2816bc`, LITE-ONLY; S1007): the six texts that printed a Java record's toString say what was
     written in Pure terms: the engine's "Can't find a match for function ..." words (NoMatch) where it refuses the same
     call at lambda compile, lite's otherwise.
   - *Item 4, ASK 12* (`b08fce6b9`, LITE-ONLY; S1008): ContextReading's four silent defaults refused by name, and a let
     re-bound to a value of its own name (which overflowed or never returned) refused by name in the reader's binding.
   - *Item 5, ruling 29's policy 2* (`129154736`, LITE-ONLY; S1009): the §10.2 rows a user's input reaches, each a proper
     refusal; F's two (a table's duplicate column and DECIMAL scale, a tolerant build's broken bound) in Java and
     lite-element together, the element oracle re-frozen with attribution (30 asks over 10 texts moved, each a raw
     IllegalArgumentException's text now a ModelException's: 12 a duplicate column, 9 a DECIMAL scale, 9 a broken bound;
     rust/oracles/element/attribution-2026-11-16-typer-stage1a.tsv; the Rust differential answers all 74,418 asks as the
     new freeze).
   - *Item 6, ruling 29's policy 1* (`021d6d905`, LITE-ONLY; S1010): the merge refusal's columns in the schema's order.
   - *The counter probe* (C1: v2 at dad2816bc with items 4-6 uncommitted and 48 hit counters, one per changed site):
     all 73,476 frozen keys answered and equal (the counters masked), none absent; item 4's 13 counters fired on no
     frozen key; item 5's on none but ResultEnvelopeSplice :344 (3 frozen keys, ExecuteFrameTest.relationRootAtOneIsLoud's
     refusal, whose frozen answer holds no text, unchanged); item 6's on 3 (the integration merge tests, no text frozen),
     item 3's on 41 (none holding a text), item 1's relabel on no question (LiftedViewFamilyTest's direct calls only). So
     items 4 to 6 landed with no frozen move (the element oracle's re-freeze aside). Nine of the 48 fired in no question
     at all, so no Java test reaches their sites: item 4's chain below the depth cap, the copy's csv, the typed csv and
     sql setups and the raw json url; item 5's Frames :124, ImportDataFlow's Variant key thread, ValidateDesugar's
     classless query and FunctionCompiler's return bound (its parameter bound fired in direct calls only).
   - *Item 7, ASK 2, names by place* (`c759ca718`, LITE-ONLY; S1011; its re-freeze `34025529c`): AlphaRename's
     `_nr<N>` and ColumnHygiene's `<made>_<N>` are each minted by the expansion's own counter from 0, skipping every name
     its body, its call's arguments and its place use (the typing environment's names; for a static inlining the fold's
     scope and the names it holds; for a column every column of every relation the call's arguments hold), so a re-typing
     mints the same names and no fresh binder captures a substituted variable (a StaticFold inlining's `_nr0` captured a
     user-written `$_nr0`; fixed). The probe before and after (P0 at `021d6d905`: all frozen keys equal; P1, P1b at
     `c759ca718`, agreeing on every key): six frozen keys moved, names only -- UserFunctionIntegrationTest's
     aNestedCallsColumnIsTheBodys (`m_2` -> `m_0`) and overItsOwnAnswer (the second fromMean's `t_m_4`, `t_v_5` ->
     `t_m_2`, `t_v_3`) over three models, two MirJsons and six execution plans, every moved text equal to its old one but
     for those names (P0 against P1 over all 73,644 keys both answer); no count, no test plan; re-frozen with attribution
     in rust/oracles/identity and plan (each MANIFEST's block, attribution-2026-11-16-typer-stage1a-names.tsv). `_nr` is
     in no frozen store. NOT re-made, for the owner: rust/oracles/mir's dumps, of which 10 lines (mir-dump 6, h2-dump 2,
     dialects-dump 2) hold the moved names -- those inputs are no longer what Java lowers for the two tests; each pair
     stays self-consistent (its answer renders its own input), and the answers are main's Java renderer's (ReAnswer on
     main's jars, the dumps' MANIFEST), which this tree no longer has (J answers through Rust). The observables (ASK 2,
     listed before coding; `port-scratch/typer/research/ask2`): freed by names by place -- the two names, in
     rust/oracles/identity's mir-ids and mir-store, rust/oracles/plan's execution plans (23 plans hold ColumnHygiene
     names, 6 moved) and rust/oracles/mir's dumps; `_nr` in none. Still following the typing count, for a Rust typer to reproduce where a re-typing decides a
     route: `Typer.pretyped` and `withPretyped`'s shadowed set, `Overloads.pretyped`, `SourceSubst.untrackedLetNodes`,
     ContextReading's typing-time reads, `model.DatabaseDefinition.defaultSchemaTables` (the islands) -- each a count in
     identity/hits.tsv. Not following it (read): `SpecCompiler.memo`, keyed by a function and asked for a whole
     function's typed body only after typing -- by G½ (UserCallInliner :596, StatementEffects, SeededStores), H, the
     planner and testplan, never by the typer; and G½'s tables (`UserCallInliner.reducedTerms`, keyed by a node of the
     one typed tree G½ walks; `callInstantiations`, its count reads, Evaluation). The pure repeats (Typer:540-547,
     ColumnsMetaFold:56/:67, SortChecker:73, GroupByChecker:175, JoinChecker:140-141) answer alike each time: the
     identity differential would flag a Rust typer that types them otherwise. Apart from that list: item 7 itself moved
     no count (P0 against P1), which says nothing of which counts a typer that types each subtree once would reproduce.
   - *Probes and gates*: the early gates (`port-scratch/typer/tools/early.sh`: the brief's -- //parser-equivalence:
     parser_parity, //core:census, every update_generated test, //core:core_tests_integration, //core:guardrails,
     //core:core_tests -- with the Rust crates, the corpus verdicts and the touched targets) green before every commit;
     the probe v2 runs C1, P0, P1, P1b (each its own tagged copy, every hunk checked to apply; 143 of 145 targets passing
     each, //core:census and //core:guardrails probe-caused), above; the 38 GB folders deleted, the verify worktree
     clean. The full suite at `34025529c`: build clean, 589 targets, 586 passed, 2 skipped, one failed --
     //python:engine_test, whose `test_page` pinned item 3's old kernel text (`no overload`), a target the early gates
     do not run; `89fda325f` (LITE-ONLY) reads the engine's words there and counts them as `overload` in the two census
     reason classes (a rust/RETIRED_TESTS.md row). At `89fda325f`: build clean, 589 targets, 587 passed, 2 skipped
     (//tools/guards:classpath_test, :markdown_inputs_test), none failed; against rust/BASELINE.tsv moved 0, new 40,
     gone 3, as at `9dba1053a`. Each Java commit's core/src part checked against origin/main (`git apply --check`):
     `dad2816bc`, `b08fce6b9`, `021d6d905` and `c759ca718` apply; `cc2f4dd41` does not (it builds on ruling 36's
     `9dba1053a`, the port's alone) nor `129154736` (Frames.java: origin/main's `fa9ecbe27`, since the merge base, plans
     a window frame sized by a parameter, which the port's Frames threw as a raw IllegalStateException and item 5 now
     refuses as a NotImplementedException -- the two will meet at the next merge of main; and `dad2816bc`'s NoMatch, the element
     slice's ElementRefusalsTest). `34025529c`, `89fda325f`, `be0c7ff46` (the identity MANIFEST's note on the MIR
     dumps corrected) and this record have no core/src part.
   - *What the census said that did not hold*: about 20 execution plans held ColumnHygiene names (9 + 11): 23 do, 6
     moved; item6's "DuckDB plans abs(I)" (item 2, above); LiteralUnroll :190's row is no raw exception a refusal should
     replace -- the engine answers that input, so the unroll leaves the field unfolded and the plan refuses by name later
     on H2 (S1009); TypedQuery :99-102 and CypherIslands :395 no input reaches (run). What held: PMC:767's 21 asks over
     7 texts (12 over 4 a duplicate column, 9 over 3 a DECIMAL scale), Overloads :1346 F's step 1 (d) site (9 asks), and
     every ASK 12 default refusable with no frozen move.
   - *Found, not changed (for the owner)*: a function signature naming a relation column twice escapes compileModel
     raw (ModelIntegrity :372, F); `if(true, |1, |2, |3)` drops its fourth argument and `emptyFirst([k1, k2])` its
     second key silently; ContextReading reads a raw helper call's first bodied overload whatever its arity, and
     programFacts reads with the raw-body paths off; a copy's `testDataSetupSqls` override is never read, and the typed
     fold joins a setup collection with no separator where the raw fold uses a newline (ContextReading :1146-1156); a
     StaticFold capture of a user-written `$_nr0` (fixed by item 7's avoid-set).
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `9dba1053a2`,
     `b08fce6b9c`, `c759ca7187`, `cc2f4dd41d` wholly; in part, their error-only part kept (RESORT section 6's table):
     `1291547369`. (Wording corrected 2026-12-12, stage J's follow-up.)

   **The typer slice, stage 1b: G's typed oracle, and the owner's measurements (2026-11-16;** the owner's ruling 42,
   [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** Step 0, TypedAnswers frozen, and what ruling 42 had
   measured first; every measurement and tool is in `port-scratch/typer1b/` (its RESUME.md, TABLE.md).

   - *Step 0.1, the 172 keys* (`409799123`, PLUMBING): stage 1a's P1 and P1b answered 172 keys the freeze did not
     hold; their folders were gone, so two fresh complete probe runs at `b12c55f87` (Z1, Z2: all 73,476 frozen keys
     equal, MOVED 0, ABSENT 0) agreed on exactly those keys and were frozen with attribution (identity 73,476 ->
     73,648 rows, 20 MirJson rows, 16 plan rows; 4 execution plans, 12 database-judge test plans in a new archive):
     148 the questions of test texts added since `0f4f0d0b0`, each matched to its test class, and 24 of
     //core:ladder_report, which the freeze's rule had left out as "a build action the cache answers" -- tagged probe
     copies rerun it in every run (0 files older than the run), so the rule now leaves out the Postgres lanes and the
     temporary-path models alone.
   - *Step 0b, the owner's ruling on S1007* (`0af0dc04a`, ENGINE-SOURCED): a call no overload takes is named as
     written, in full when written in full (run); the candidates stay in lite's order. Stage 1a's note that the call
     carries its written name did not hold -- name resolution qualifies a bare call too -- so `NoMatch.written` reads
     the spelling off the call's span (the parser's span of a call is its name's). No Rust twin builds the text.
   - *Step 0.2, the nine unreached sites* (`0bafd7f44`, PLUMBING): a test reaching each (ContextReadingRefusalsTest
     5, RawExceptionRefusalsTest 3, ElementRefusalsTest 1). FunctionCompiler's return bound is reached only through a
     tolerant build (ModelIntegrity.checkFunction :382 refuses it first in every strict door, read). Frames :124
     (intervalBound, :122-129 at this commit): the brief's premise did not hold -- origin/main's `fa9ecbe27` sizes a
     rows or range frame by a parameter (main's Frames.bound :84-88; this branch refuses it, :109-112,
     aNonLiteralFrameIsRefused) and keeps an interval's amount literal-only, throwing this same text raw (main's
     intervalBound :97-103). Run on origin/main `4dfbb5b76` (a throwaway test, never committed): a query `{n:
     Integer[1]|... ->extend(over(~p, [~o->ascending()], _range($n, DurationUnit.DAYS, 0, DurationUnit.DAYS)),
     ~s:{p,w,r|$r.v}:y|$y->plus())}` meets a raw IllegalStateException at Frames.java:101, from OverChecker as the
     query is typed (the literal amount plans); here it is a NotImplementedException refusal (:127). So the refusal
     stays at the next merge; the test's comment says so.
   - *Step 0.3, stage 1a's "found, not changed"*: landed -- F's relation type naming a column twice (`2dc93f06b`,
     ENGINE-SOURCED: legend-pure's "The relation contains duplicates: [A]", run; TypeClassifier and lite-element's
     twin; the element oracle re-asked, A = B, MOVED 0 of 74,418), `if(true, |1, |2, |3)` and a group lambda's
     `emptyFirst([k1, k2])` (`7a93fcef3`, ENGINE-SOURCED, ruling 34: the engine's compile-time words, run). To the
     table, unchanged, each with an engine run and its reach (TABLE.md, CR4): ContextReading's raw helper call read
     by its first bodied overload whatever the arity, a copy's unread testDataSetupSqls override, the typed fold's
     missing separator, programFacts reading with the raw-body paths off.
   - *The counter rule*: C2 (the probe with part 1 uncommitted and a counter at each changed site): all 73,636 frozen
     keys it answered equal; ABSENT 12, ContextReadingRefusalsTest's MODEL, which the uncommitted tests had extended
     (its text kept since; C3, the compiler lanes at `7a93fcef3`: the 12 answered and equal); the written-name
     counter on 2 frozen keys (AnswerTextsTest's tableReference questions, counts alone), every other counter on the
     new tests alone.
   - *ASK 4, found by TypedAnswers* (`fbc8f01e9`, LITE-ONLY, ruled): NewChecker's and IfChecker's multiplicity texts
     printed Java's `Bounded[lower=1, upper=1]` (34 asks); Pure's `[1]` now. R206, the full probe with it: all 73,648
     frozen keys equal, MOVED 0, ABSENT 0; its counters on 16 keys, 13 frozen (counts alone).
   - *Part 2, TypedAnswers* (`6626554ef`, PLUMBING; rust/oracles/typed/MANIFEST.tsv): 74,556 model asks (the front
     oracle's texts at each dialect, ElementAnswers' 43 cases, the typer's own 138: ruling 36's 74 one-view models,
     item6's nine spellings marked as the owner ruled ASK 17 -- like, charindex, locate, COUNT, SUM, ABS ruled; mod
     over floats, md5 over an integer, minus over strings carried to I -- and one case per site stage 1a and part 1
     fixed), G over every body in compileAllBodies' order with the compileErrors list, strict and tolerant; 31,530
     query asks (the identity oracle's 31,297 t: pairs -- Cypher 10,879, IQ 8,363, SQL 2,216, island-free 9,839, the
     coordinator's counts reproduced from the parsed queries -- and the cases' 233): G's statements, resultType and
     parameters, G-half's inlined body and queryLets without the splice hook, programFacts. The canonical text:
     sharing labels, origins as place labels, callees as FunctionView, maps and sets sorted, positions dropped,
     relation types deduplicated by value (one #Cypher CREATE wrote 1.27 billion characters without it), no toString
     (grepped); its schema from FrontCodegen's new typed mode (the text itself is TypedAnswers' reflective codec's:
     the Rust writer is lite-spec's, with the port). Two runs, four JVMs each (529 s, 538 s), byte-identical; a
     --check-door run found the replica's compileErrors equal to compileAllBodies' on all 125,184 model runs; F
     handed Compiler.buildModel's registrations moves no ask. In git 3.0 MB (rust/oracles/typed); the forms 7.8 GB,
     archived in 12.3 MB. Reach (port-scratch/typer1b/oracle/stage/reach-typed.tsv, 84 typed kinds): TypedVariable
     8,060 model texts and 11,173 query texts, TypedNativeCall 7,091 and 14,887, TypedPropertyAccess 6,942 and
     10,592, TypedNewInstance 5,316 and 454, TypedTableReference 4,242 and 6,403, TypedUserCall 1,330 and 155;
     strict, 23,892 builds refused as F's oracle refuses them and 10,463 of 149,014 bodies, 24 of them by raw Java
     exceptions no site list names (a time literal out of range, an unresolved multiplicity union, an index past a
     list: for the owner). A cheap timing mode rides the tags (each phase's wall time per ask, never hashed): D-E-F
     120 s, G over every body 670 s, a query's G 22 s, G-half 232 s, programFacts 27 s, summed over the four JVMs --
     the Java twin of §15 item 3 still needs a warm-JVM harness.
   - *Part 3, measured* (TABLE.md; register rows S1012-S1061): bounded as the brief says. Reach for ASK 15 and R1-R55
     from one instrumented build (a hit counter at each of 202 sites, `research/sitemap/sites.tsv` and
     `research/cr4`), asked twice: TypedAnswers at `fbc8f01e9` (three JVMs this time, every hash the freeze's: the
     counters pure, the answers independent of the sharding) and the full probe R206 (every lane: the doors
     TypedAnswers does not ask, the plan's and testplan's). The register rows S1012-S1061 carry each R-row's reach;
     R11, R19, R25 and R28 are main's S5, S2, S129 and S127 as corrected on java_bugFixes_next `a6bbae779`, R55 is
     S1010 (the register's note). Implement-and-diff in throwaway copies (`variants/*.patch`): ASK 1 (b) moves 91
     model and 33 query asks and 58 frozen keys; (b') nothing; ASK 3 (b) moves 20 asks -- all its `in` kind check's
     (18 an `in` left to SQL, 2 an engine corpus body, testPrerouting34, refused), its three defects reached by
     nothing -- and 19 frozen keys (MirJson, execution plans); ASK 3 (c) 37 asks and at least 158 frozen keys (5,390
     not asked: spec corpus shards fail under it); ASK 5 29 model asks and at least 295 frozen keys (2,684 not asked:
     the spec corpus shards fail under it, an effect not measured; of the 295, 104 test plans move -- 66 engine
     corpus tests, 38 stress services, H2 and DuckDB: the SQL a test runs -- and 16 more MirJson, lowerResolved of
     stress queries; no execution plan; the other 175 counts alone); ASK 8 (b) 40 model asks and 96 frozen keys'
     counts, no SQL or object id; typing each subtree once moves no answer anywhere (TypedAnswers, MirJson, execution
     and test plans) and the counts of seven identity tables in 2,278 frozen keys (ContextReading.scoped 2,096,
     Anchors.memo 98, ...), so a Rust typer that types each pure repeat once is held to every answer but not to those
     counts. ASK 15: (b) and (h) are reached by nothing (deletable), (e)'s suffix capture is real on a lite run (a
     user's `my::p::union(1, 2)` planned as a dedup UNION) and reached by nothing we hold, (g) misses generators in
     204 frozen test-door questions. S1006: the control `plus(T.I, T.J)` shows the same [1]/[0..1] gap (general, a
     table item); executed, the Integer-labelled DOUBLE column is refused by the batch with a raw
     IllegalArgumentException on H2 and DuckDB; it is PR #102's open split -- on origin/main and the PR the column is
     declared Float, so the uncast BIGINT-over-DOUBLE exists under the port's first-argument rule only (the
     coordinator's fact from java_bugFixes_next `3f56e6edc`). Recommendations per item in TABLE.md.
   - *Probes and gates*: the early gates (`port-scratch/typer1b/tools/early.sh`: stage 1a's set with
     //python:engine_test) green before every commit, 72 of 72 (`0bafd7f44`'s first try failed three -- the parser
     ratchet, 3356 -> 3367 by update_ratchets, and a helper named h2Runtime that //core:census's dialect-leak check
     flags -- then green; `2dc93f06b`'s failed the ratchet alone, 3367 -> 3368, and the gate over it green), and for
     `6626554ef` with //tools/guards:all and //rust/oracles:all, 78 passed, 2 skipped. Probe v2 runs, each its own
     tagged copy with every hunk checked to apply: Z1, Z2 (complete, at `b12c55f87`) and C2 (143 of 145 targets
     passing each, //core:census and //core:guardrails probe-caused), R206 (142: those two and an update_generated
     test its counters change), C3 (the compiler lanes), and the throwaway variants Vask1, Vask1b, Vask3b
     (cache-answered corpus, rerun as Vask3bR), Vask3c, Vask5, Vask8b, Vonce (143 each but Vask1 128, Vask3c 132,
     Vask5 135: the variants' own failures); the 35-38 GB folders deleted, the verify worktree clean. The full suite
     at `6626554ef`: build clean, 589 targets, 580 passed, 2 skipped (//tools/guards:classpath_test,
     :markdown_inputs_test), none failed, 7 TIMEOUT -- the Mac slept on battery overnight, which caffeinate does not
     hold (pmset's log), the timed-out walls 104 s to 47,048 s: //core:stress_suites, :stress_suites_h2,
     :core_tests_integration_sqlite, :front_reader_test, //datacube:verify_app_test, //projects:core-book_test,
     :index-core_test; the seven re-run awake on AC at the same commit, all passed (the stress suites 705 s and 659
     s, as the probes' 756-1,166 s). Against rust/BASELINE.tsv, the table as run: moved 6 (each PASSED -> TIMEOUT),
     new 40 (//core:front_reader_test's TIMEOUT among them), gone 3; with the seven as re-run (a merged table,
     port-scratch/typer1b/runs/VERIFY_merged.tsv): moved 0, new 40, gone 3, as at `89fda325f`.
   - *Commits against origin/main* (`git apply --check`, core/src): `409799123` and `6626554ef`'s data have no
     core/src product part; `2dc93f06b`'s and `fbc8f01e9`'s product parts apply, their tests do not (the port's
     ElementRefusalsTest, AnswerTextsTest); `0af0dc04a` and `7a93fcef3` do not (IfChecker carries stage 1a's
     port-only `129154736`), nor `0bafd7f44` (the port's test classes) nor `6626554ef`'s ParserBoundaryArchTest (the
     port's ElementAnswers entry).
   - *The lead's choices, for the owner*: `fbc8f01e9` was not in the brief (ASK 4's ruling, applied to texts
     TypedAnswers' grep found before the freeze); 0af0dc04a's and fbc8f01e9's counters fired on frozen keys (2 and
     13), each frozen answer counts alone and unchanged -- landed on stage 1a's precedent, where the brief's rule
     reads "stop on hits"; `2dc93f06b` refuses a duplicate relation column at every F site, not ModelIntegrity :372
     alone; emptyFirst refuses `[]` in lite's words (S1009) and `[k1, k2]` in the engine's (the brief), misleading as
     those are there; the canonical text's relation rule; FrontCodegen's typed mode emits the schema, the text being
     TypedAnswers' codec's; the freeze rule's ladder_report exclusion dropped; the typing-once patch's two risks
     (REPEAT-14 shares one subtree between a let's typing and a from() context; a let check misses names re-bound
     behind an alias chain). The cases' notes (rust/oracles/typed/cases.jsonl) record lite at `b12c55f87`, before
     part 1; the answers are `fbc8f01e9`'s. Two incidents: a misqueued probe overlapped a TypedAnswers variant run
     for four minutes (killed, the verify worktree reverted; the answers are deterministic), and its tag's corpus
     actions answered the next run of that tag from the cache (re-run as Vask3bR, complete). Stage 1b's own tests add
     26 keys the freeze does not hold (not added).
   - *What did not hold*: stage 1a's P1 and P1b folders were deleted (two fresh runs replaced them);
     //core:ladder_report's exclusion from the freeze rested on a cache tagged copies defeat; the call's written name
     is not `af.function()` after resolution (stage 1a's research); main's `fa9ecbe27` does not plan Frames :124's
     interval amount (the brief); `neverEqual` (S127's correction) is on java_bugFixes_next only -- this branch's
     `in` fold checks no kind; SORT_BY's raw exception was already a refusal (stage 1a), so ASK 3 (b) had three
     defects; TRUST_ONE has a fourth site, Overloads.derivedShadow; stage 1a's ASK 4 grep missed NewChecker's and
     IfChecker's `Bounded[...]` texts (fixed, `fbc8f01e9`), and the census's policy-2 list three raw exceptions
     TypedAnswers met in G (a time literal out of range, an unresolved multiplicity union, an index past a list; 24
     strict body refusals, for the owner); the census's estimates of the forms (5-20 GB, 50-200 MB compressed: 7.8
     GB, 12.3 MB) and the run (2-4 times the element oracle's 850 s: 529 s in four JVMs); TypeAnnotations' second
     lookup (ASK 15 (b)) and ValidateDesugar's re-qualification (ASK 15 (h)) are reached by nothing -- deletable; the
     `::`-suffix capture (ASK 15 (e)) is real (run) and reached by no text we hold; the full suite's run did not stay
     awake -- on battery the Mac slept, caffeinate notwithstanding, and seven targets timed out (re-run awake:
     passed).
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `7a93fcef31` wholly;
     in part, their error-only part kept (RESORT section 6's table): `1291547369`. (Wording corrected 2026-12-12,
     stage J's follow-up.)

   **The typer slice, stage 1c: the Java batch before the Rust typer (2026-11-17;** the owner's ruling 44 and their
   re-ruling of S1006 the same day, [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** Each item its own commit
   with Java tests, measured first against the frozen stores (TypedAnswers re-asked, the probe v2 run, a hit counter at
   each changed site); every measurement and tool is in `port-scratch/typer1c/` (its RESUME.md). The first measurement
   stopped the stage once (item 2, below); the coordinator's decisions then held INDEX_OF, took legend-pure's rule for
   the multiplicity union, lite's words for groupBy, and read a copy's sqls override as the csv one; the owner re-ruled
   S1006 to PR #102's rules entire.

   - *Item 0* (`4fb6740f2`, PLUMBING): java_bugFixes_next `29e43a0fc`'s shape for SpecCompiler's return conformance --
     the refusal rethrown through `returnRefusal`, no reason returned out of a catch, `beyondViewFamilies` gone, the
     caller calling `familyRelabelled` directly; the same acceptances and texts.
   - *Item 0b, the coordinator's* (`b98ddb368`, PLUMBING): `NoMatch.written` as java_bugFixes_next `0af0dc04a` has it (a
     span as wide as the resolved name is in full, any other the short name). The bug-fix line's reasoning held only in
     part: no partly written call reaches the partial-path branch (S1005), but a counter found it taken in 457 model
     asks over 181 texts and 59 query asks over 33 texts -- a `let` statement's span (17 or 28 wide) and a prefix `!`'s
     (12 wide) lined up with a `::` boundary ("lang::letFunction", "functions::lang::letFunction", "boolean::not"); the
     written name is used in a no-match text alone, and none moved (TypedAnswers re-asked). The javadoc says so;
     NAME_AFFIX_TEST 53 -> 48.
   - *Item 1, S1006, re-ruled* (`a21ef2ee9`, `5b0646ebc`, LITE-ONLY under ruling 37 (a)): PR #102's head `b5a6180d6`,
     all its type-inference rules, one rule for view columns and the seeded metamodel's rows (the numeric operators,
     case, max and min over numerics the database's promotion over every argument; position INTEGER; an untyped argument
     no type; a non-string concatenated sized by its text; sum of a REAL a DOUBLE; ViewSignatures' sum by its DynaFn),
     Java and `lite-names` together, the port's long VARCHAR sizes kept. NUM's `plus(T.I, T.F)` is Float, so ruling 36's
     relabel no longer fires there (LiftedViewFamilyTest's cases read DAT, as the bug-fix branch's do; the inliner's
     over a DAT model of its own, so NUM's frozen question stays its model's only one -- the first probe met it as
     absent when both were asked of one model). Executed on H2 and DuckDB: the database's 1.5 reads back as Float. The
     result batch's raw refusal (`a21ef2ee9`): a cell its column's type does not carry is a named DataError before any
     output (JsonRowsWriter opens its array with the first batch; a refusal past the first batch follows the rows
     written, the sink protocol having no abort; CodeShapeGuardrailTest allowlists the writer's new cursor); the run
     also met JdbcDecode.refused's raw IllegalStateException for a table column declared INTEGER holding a DOUBLE,
     before the batch (carried, below). Measured and re-frozen with attribution: the names oracle's stores, 59 asks over
     21 texts; the element and normalizer oracles, 11 asks over 4 texts each (ActiveOrderView's label String, it was
     Any; the normalizer's beyond the coordinator's list, approved 2026-11-19); TypedAnswers, 15 model and 8 query asks;
     the plan oracle's 914 test plan ids (two complete probe runs, S1006Z3 and S1006Z4; 120 of the plans diffed: the
     seed's type rows and graphKey alone, no fixture, query or verdict SQL). The engine's
     testDynaCaseWithDecimalInference_Decimal_Double (DECIMAL(4, 1) expected) joins the H2 and DuckDB fail rosters, as
     on PR #102 (its row S500); lite-names' store-helper test's two pins moved with the rules.
   - *Item 2, ASK 3 (b)* (`06f51db97`, LITE-ONLY): SF :396 (a literal past a long kept exact) and SF :920 (a float
     literal's exact digits kept); their counters reached no ask, nothing moved. INDEX_OF HELD by the coordinator, its
     arm as it was; ruling 45 (2026-11-17) gives indexOf and substring their own later batch. Measured on the way:
     leaving a string indexOf unfolded moved testPrerouting34's two typed answers to a refusal ("cannot access 'name' on
     String") -- **stage 1b's TABLE.md gave those two asks to LiteralUnroll's `in` kind check; they were INDEX_OF's**;
     folding it to the string position moved nothing.
   - *Item 3, typing each subtree once* (`4cd35ead8`, LITE-ONLY): once.patch as stage 1b measured it (the 17 pure
     repeats reuse the first typing through `Typer.typedOnce` and the let channel's `letTyping`; the 5 route-deciding
     re-typings kept). Moved: the counts of the seven tables stage 1b named, 2,338 entries in 2,278 keys
     (ContextReading.scoped 2,096, Anchors.memo 98, ContextReading.timeZone.seen 54, ContextReading.lambdaBound 48,
     Typer.pretyped 30, Overloads.pretyped 6, Typer.withPretyped.shadowed 6), re-frozen with attribution
     (rust/oracles/identity); no typed answer, MirJson, execution plan or test plan.
   - *Item 4, the small fixes*: ASK 8 (b) (`1acbf3a13`, LITE-ONLY): 40 typed answers (TypedUserCall.untracked) and 96
     identity counts (SourceSubst.untrackedLetNodes), both re-frozen with attribution, no SQL; ASK 15 (b) and (h)
     (`d5f0305c0`, PLUMBING): deleted, their counters on nothing (NAME_AFFIX_TEST 48 -> 46); (c) (`a10211fdc`,
     LITE-ONLY): 32 typed compileErrors texts over 13 texts, the parameterized names now whole; (d) (`4f2e29310`,
     ENGINE-SOURCED; S1026): the engine's model compiler refuses the `_this` spelling too (run, r7) -- then ruled by
     grammar level (`b8eb9a3e4`, ENGINE-SOURCED, the coordinator's ruling of 2026-11-23): the refusal holds at
     LEGEND_ENGINE and LEGEND_LITE, and at LEGEND_PLATFORM the receiver's function takes the call, as legend-pure
     compiles the engine's own Pure (the compiled context carries its grammar level); its one moved typed answer moved
     back; (e) (`66490ec3c`, LITE-ONLY): exact referents, stage 1b's run a test, nothing moved; (f) (`f4c24c5d6`,
     PLUMBING): the javadoc; (g) (`42d5425c5`, LITE-ONLY): the counter fired in stage 1b's 204 frozen test-door keys,
     but **the predicted programFacts counts did not move**: what moved is SpecCompiler.memo's counts in 4 keys
     (testGenerateSeedDataWith QuotedColumns' four test-plan doors, 167 -> 157 hits), the fix's reach being testplan's
     BodyKinds/BodyClass through `containsTdgGenerator`, re-frozen with attribution; the context reader (`510fa8450`,
     LITE-ONLY): the overload of the call's arity (several of it refused by name where one holds what the collector
     reads), a copy's sqls override read as its csv one (the coordinator's reading of "as the csv override is"), a typed
     setup list joined with newlines, nothing moved; ASK 1 (b') (`6ff4435c6`, LITE-ONLY; S1012): nothing moved. CR4.4
     (programFacts' raw-body paths), measured in a throwaway copy, changed nothing in the tree: TypedAnswers moved
     nothing (74,496 model and 31,530 query asks), but the probe at `5b0646ebc` with the change (CR44F) found the
     raw-body reader refusing a helper call that names several functions of its arity -- `join` (relation::join and
     tds::join) in 2,365 of the H2 host lane's corpus tests, `schema` in 56, `dayOfWeekNumber` in 21: the H2 host lane
     fails 2,507 tests (its roster holds 274) and DuckDB's 2,494 (109), so the database judge lanes do not run (10,466
     frozen keys unanswered), and 4,878 frozen keys' counts move (ContextReading's scoped, timeZone.seen and
     lambdaBound, SpecCompiler.memo); for the owner (port-scratch/typer1c/runs/cr44.log, CR44F.*).
   - *Item 5, the raw exceptions TypedAnswers found*: the time literal (`5b5c5d073`, ENGINE-SOURCED): legend-pure's
     words where the engine refuses at compile (run), "Invalid hour: 200" -- 21 asks, raw text to the engine's; the
     multiplicity union (`41f1d867f`, ENGINE-SOURCED, ruling 34): legend-pure's min-subsuming [*] in InferenceKernel
     (the engine compiles the input, run; Multiplicity and its lite-types twin untouched) -- 4 asks, six bodies now
     typed; groupBy over a function value (`c9500b26d`, LITE-ONLY, S1062): lite's words, the engine's being its own raw
     "Index: 2 Size: 2" -- 2 asks. New row S1063, for the owner: the engine's compiler refuses the lambda and let forms
     of a collection groupBy that lite (and legend-pure) type, ported as Java.
   - *Gates, probe and suite*: every commit after its early gates (and //rust/oracles:all), the parser-equivalence
     ratchet own_corpus.matched moving with each new test's model texts (3368 -> 3404). //spec:spec_tests joined the
     early gates after the full suite found c07's regression (its census, outside them until then). The final probe at
     item 1's commit (FINAL at `5b0646ebc`) and at the fix's code (C18P, the probe rebased onto the level-aware build
     entries): every frozen key answered, MOVED 0, ABSENT 0 (143 of 145 targets, the two the probe causes). The full
     suite at `b8eb9a3e4`: moved 0, new 40, gone 3, as at b11de17cf; every changed test file named in
     rust/RETIRED_TESTS.md (29 of 29). Twice the Mac slept on battery under caffeinate (c16's first gates timed out;
     re-run awake, they found a real guard failure, CodeShapeGuardrailTest's JsonRowsWriter.opened, allowlisted with its
     reason)
   - *Commits against origin/main* (`git apply --check`, core/src): applies: `06f51db97`, `1acbf3a13`, `66490ec3c`,
     `f4c24c5d6`, `42d5425c5`, `6ff4435c6`; does not (each on a file the port changed before, stage 1a or 1b's):
     `4fb6740f2` (SpecCompiler), `b98ddb368` (NoMatch, not on main), `4cd35ead8` (LetChecker), `d5f0305c0`
     (IdentityGuardrailTest; its main part applies), `a10211fdc` (SpecCompiler), `4f2e29310` (ReceiverOwnedFunctions),
     `510fa8450` (ContextReading), `5b5c5d073`, `41f1d867f` and `c9500b26d` (RawExceptionRefusalsTest, not on main;
     their main parts apply), `a21ef2ee9` (JsonRowsWriter), `5b0646ebc` (RelationalTypeInference, the names batch's),
     `b8eb9a3e4` (PureModelContext, ReceiverOwnedFunctions)
   - *What did not hold*: stage 1b's TABLE.md on ASK 3 (b) (above); the bug-fix line's "the partial branch never decides
     anything" in its literal form (above; nothing it decided reached a text); ASK 15 (g)'s predicted reach (above);
     stage 1b's S1006 run named the result batch's raw refusal the place a misstated column is met: a table column
     declared INTEGER whose database holds a DOUBLE is refused earlier, by JdbcDecode (carried, below); and item 1's
     first probe met NUM's frozen question as absent -- the probe's model use is per compiled context, and c17's test
     had asked DAT's inlined query of the same one (the test asks DAT of a model of its own now). On the way the Mac
     slept on battery twice under caffeinate (c16's first gates timed out; re-run awake, they found a real guard
     failure, fixed); and 4f2e29310's measured claim, "as the engine's compiler refuses it": its one typed answer is a
     text parsed only at the platform's level, which legend-pure compiles, and the full suite found the census's same
     two bodies refused (//spec:spec_tests, outside the early gates then): fixed forward by grammar level
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `06f51db971`,
     `1acbf3a134`, `41f1d867f7`, `42d5425c5d`, `4cd35ead8f`, `4f2e29310d`, `4fb6740f21`, `510fa8450f`, `5b0646ebcc`,
     `66490ec3ca`, `6ff4435c62`, `b8eb9a3e4d`, `d5f0305c01`, `f4c24c5d63`.

   **The merge of main at `4dfbb5b76` (the owner's ruling 46, stage A; 2026-11-23 to 2026-11-29;**
   [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** main's merge point of 2026-11-15 (PRs #95, #81, #101,
   #105, with #98, #103, #111), past the port's first merge at `c4a39e06d`. Every measurement and tool is in
   `port-scratch/mergeA/` (its RESUME.md).

   - *The register renumbered first* (`f2c08dad0`): the port's rows S300-S399 are S1300-S1399 (878 citations in 79
     files; the dated records of earlier renumberings kept; the register's "Renumbered 2026-11-23" note maps them).
   - *The merge* (A1, `703432751`, parents `f2c08dad0` and `4dfbb5b76`): 47 conflicts (33 content, 14
     modify/delete), exactly merge-tree's list, resolved by class (its message): the shims fitted to main's
     SqlDialect, the seam's five new facts and `host.transaction` in Rust; Frames by ruling 43 (main's `Frames.bound`,
     the interval form's refusal kept); PR #102's files untouched by main; guards main's text with the port's moves;
     ratchets re-measured. `0476ee6b0`: the pins that follow main's answers (ruling 43's frame, `7fd31cf14`'s function
     ids) and main's two censuses fitted.
   - *The replay* (A2), crate by crate, each zero-diff against main's Java at `4dfbb5b76` (asked of a throwaway
     checkout): lite-sql and MirJson (5 commits, `1508ea135` to `e24eacfeb`; a DropTable's temporary on the seam,
     `f77087f58`; the round trip over 70,807 texts, 0 diffs); lite-front (the island registry and #TS, `6bb68bbaa`);
     lite-error, lite-types, lite-builtin, lite-platform, lite-model, lite-names, lite-element (6 commits, `1cbb7cb05`
     to `33bb15778`: RawSqlRefusal, rowMappers, S146's function ids, layerOf; the lower tiers' targets are the merged
     head's Java, the port's rulings in it); lite-dialect (20 commits by theme, `b3a05ffe9` to `7f85c5b42`: the
     statement and the type hole's end, data delivery, the CSV load, the host's operations, tables and sessions, the
     result labels, the select passes, CarrierStrategies, frames, each dialect's own spellings) -- every dialect 0
     mismatches over the frozen inputs, 13 arms files and the suite's dump (75,722 lines from the merged head's suite,
     answered by main's Java); main's six new Java passes deleted (SelectMerge, SelectLayers, ProjectionWrapsFold,
     SharedRelationsInPlace -- BodyDriver now through the seam op `sharedRelationsInPlace` --, FrameGuard,
     LongRowsFramesAsRanges). The replay needed no register row.
   - *The re-freeze* (A3), every moved key attributed (`attribution-2026-11-23-stageA*.tsv` beside each oracle):
     builtin with its platform tables, types, front, model, names, normalizer and element (`43d99885f` to
     `d853aaa6e`), with stage A's supplement (`ccb4714ed`: 35 texts the frozen questions lacked -- #TS and a profile
     on each island, and three lower-tier arms -- answered by every question-keyed oracle); mir (`22c1b02a9`,
     `375aab7f9`: 12,354 moved rows, each the replay commit that moves it); typed (`867594d57`: 19,507 asks; S128's
     `3cfd5a4d8` 17, `fa9ecbe27` 2); the browser modules (`64e6b811e`, ruling 16); identity and plan (`954011d1d`,
     `c5f39beb5`, rounds 2 and 3 to `fe8b8f154`): of 73,648 frozen keys 73,522 kept, 126 dropped, 12,983 added, every
     plan id new (main's plan formats v51 / v21), every moved key measured against main itself; left out by rule: 24
     keys a run answers two ways, 57 only Postgres lanes answer, and PCT-LETS, 50 frozen and 5 new (every PCT channel
     A key whose expression prepends two or more captured lets: their order is the JVM's identity-hash order, measured
     by `-XX:hashCode=3`; the lead's option (a)); register rows S1089 (ruling 44's (g), in the 542 test plans main's
     `8135f28e0` makes it visible in) and S1090 (`ec4889721`, ruling 32: 42 testdatagen keys' positions), `895dedca1`;
     the typed and names query pairs re-keyed to the new identity (`98129ca4e`, `d58488c7d`): 31,297 -> 31,260 pairs,
     39 dropped by the identity's rules (31 PCT-LETS), 2 added.
   - *Ruling 47* (`cbc3cee77`; the owner, 2026-11-24, "Keep ruling 18"): the Rust front keeps refusing a raw line
     break inside a quoted Relational name at LEGEND_ENGINE, as legend-engine 4.145.0's grammar does, where main's
     Java accepts it and main's createClass writes such a column (F2, `d00692eee`): ModelTextInjectionFuzzTest's pin
     at "createClass, the source's column" 28 -> 24, register row S1088 (LITE-ONLY); two rules of the engine's grammar
     not yet written join S1352 (carried, below).
   - *The baseline and the suite* (`3cfd42c4d`): rust/BASELINE.tsv is main at `4dfbb5b76`, 598 targets, 594 passed, 4
     skipped (the old table kept as rust/BASELINE-c4a39e06d.tsv). The full suite at `ff44ee434`: verified by the
     coordinator. Every changed test file named in rust/RETIRED_TESTS.md (144 of 144 against `4dfbb5b76`).
   - *Noted*: main's FromProtocol drops an inline island's rowMappers when it names no store (ported as is);
     ClickHouse's numbered raises' counter is never reset on a Java dialect object and starts at 1 per seam call
     (TRIAGE item 6's class, `rust/lite-dialect/SEAM.md` §6); lite-names' `cargo fmt` and clippy drift, there before
     the stage (carried, below).
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `ec48897213`.

   **The merge of main at `8d6bc27c5` (the owner's ruling 46, stage B, pinned by ruling 48; 2026-11-30 to 2026-12-01;**
   [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** main's PRs #118 to #141 (the compatibility program's
   stages A and B, the edge audits, the error catalog, the edition program), past stage A's `4dfbb5b76`. Every
   measurement and tool is in `port-scratch/mergeB/` (its RESUME.md; each helper's in `helpers/<name>/`).

   - *Citations first* (B0, `5f3b57d5b`): PR #102's row is its S500; main's rows reach S436 inside S400-S499.
   - *The merge* (B1, `a2ec52423`, parents `5f3b57d5b` and `8d6bc27c5`): 107 conflicted paths (58 content, 49
     modify/delete, 1 rename/delete), exactly merge-tree's list, resolved by class (its message): the port's deletions
     kept, main's changes saved for the replay; main's EngineStyle shims deleted (ruling 48); the port's grammar-level
     enum folded into main's `GrammarLevel` (S1026's one fact, ratified). `c1d079afd`, `f4e487412`: main's new guards
     met the Rust seam, ruling 48's S1390 and main's moved words (`8a4d11fae`), ruling 42's pin moved to the edge;
     `0f12f7a839`: the ratchets measured (bare-name arms 206, fixture writes 933; unchanged at B2's end).
   - *The replay* (B2), each zero-diff against main's Java at `8d6bc27c5` (asked of a throwaway checkout):
     - lite-sql and MirJson (`e6bc448748` to `45bf8369cb`): the Cast/Case reasons, RaiseText and RaiseKind, a
       membership's rows, PlanParam's value type, a Float literal's kind, main's SqlFn; the round trip 108 constructed
       and 30,683 readable frozen texts, 0 diffs. The coordinator's checkpoint 4 at the codec alone: every failure of
       the 33 both-changed sources' tests named by cause, none a Java one (`port-scratch/mergeB/runs/ck4_report.md`).
     - lite-front (`a02b611fd1` S20, `0f5012110b` J21's lambda door at a grammar level, `b0b5f9681e`, `8a42a84af8` the
       coordinator's condition 2 pin, `858ab909bc` ruling 11's refusal kept); J35's Rust half with the re-freeze
       (`d2fa16be42`, below).
     - the lower tiers and D, E, F (`edc2daa526` to `dc336e5f7f`): main's natives and the comparison families, the
       generated tables, PlatformTypes and EqualityFacts, the COMPILER_OWN refusal, the main table (ruling 39 as main's;
       a set reading no table, S1097), F's words.
     - the error catalog (`8612f5965f` to `ae3bbff715`): lite-error's ErrorRecord, ErrorCode and CompileKind; D, E and
       F's records; the FFI's error contract carrying the record, Java and Rust; the frozen error lines with their
       records (no sentence byte moved); the coordinator's condition 3 -- the port's engine-worded refusals are catalog
       kinds, five sites taking main's MISSING and ten port-only kinds (S1105); CompileKind's "Can't find " pin
       6 -> 15 and a new " does not contain " row, the catalog's own rows, accepted by the coordinator as within it.
     - lite-dialect, two helpers by theme (`020a981aa1` to `a811f4ea89`, `213286e7d5`): S20's doubles, the Float and
       date-time texts, main's new functions, raise sites with their table (the differential now compares a
       statement's sites), the Reasons at dialect sites, main's passes (CarrierStrategies, SelectMerge,
       CorrelatedFiltersAsJoins, ExistsJoins on ClickHouse, ...), H2's product settings, the seam op `passed`; the
       tagged node across the seam (`43b7e6ff37`, `0316295ad9`: a seam-only MIR form, main's words in Rust); every
       product dialect 0 mismatches over 387,777 lines of main's answers (every frozen input main still reads,
       re-written in main's form, and main's own suite's 301,897 dialect calls) but S1113's six SQLite ties; main's
       dead Java deleted (CellTexts, DateTimeText, DateTimeCanonText, SameValuesForm, CorrelatedFiltersAsJoins,
       SpellingArm).
     - the edge's upstream style (`029ef9f712`) and the Rust EngineStyle deleted (`eadf84fb33`: engine_style.rs,
       java_time.rs, the engine ops, fromEngineText, the three shims), the guards fitted (`a617564f26`, `8ed408c966`):
       the style oracle (41,430 calls of main's PureText dialects) and 69,066 arms at 0.
     - *Ruling 49* (the owner, 2026-11-30, "Keep ruling 11") and *ruling 50* (the owner, 2026-12-01, "Keep S1089";
       the fit `ed8482f048`): §10.
   - *The full suite at the integrated head* (`38d74a9f54`, before the B3 oracles): 736 targets; against main's 697,
     4 moved and fixed -- `d68c5ec18c` (the dialect's answers read at the plan reader's depth: a statement's raise
     sites carry their operands as MIR; //core:iq_parity_test and its Postgres lane) and `2c68fb19a2` (S1006's line
     in main's new edge corpus goldens) --, 3 gone as before (the deleted Java lexer and IDE lanes, the dialect
     capability page), the Rust targets new.
   - *The re-freeze* (B3), every moved key attributed (`attribution-2026-11-30-stageB*.tsv` beside each oracle), two
     runs byte-identical each: the browser modules (`31f4a82a3a`, ruling 16); builtin, platform, types, front (ruling
     49's 48 keys kept as the port's, the J35 bare forms 1,475), model, names, normalizer, element (`7149a30333` to
     `15487a3352`); mir (`b1e41f42a3` to `fecc787f84`: 6,682 moved answers, each measured at the B2 commit that moves
     it; 86,903 frozen lines dropped with main's commit; the stage's arms, main's suite, the tagged re-dump and a
     crash file committed); typed (`593845713d`); identity and plan (`ab2c1bdc24`, `ee47cde62b`, `558f9433e5`; plan
     v61 / test plan v42) with the typed and names query pairs re-keyed (`5f6d4d16ee`, 31,260 -> 33,008). The
     coordinator's condition 8: Typer.synth's mode re-entries before typed-once change no typed answer and no
     identity or plan key (typed-once off or the order swapped, measured).
   - *The baseline* (`42c5e6c357`): rust/BASELINE.tsv is main at `8d6bc27c5`, 697 targets, 693 passed, 4 skipped (the
     old table kept as rust/BASELINE-4dfbb5b76.tsv).
   - *Noted*: the Mac slept on battery three times during runs (2026-11-30 18:21-21:35, 2026-12-01 00:14-01:06 and
     19:07-19:40); every run a sleep window touched was re-run on AC before it counted; main's
     TaggedComparables.java has no caller; the seam-only MirJson form threads a flag through main's MirJson, so the
     next merge of main's MirJson conflicts more often; the seam refuses `engineScanOrder` on a product dialect
     (main's product ignores it: the scan order is the edge's); H2's engine settings live in Java's
     EngineDatabaseSettings and Rust's `h2_settings`, a pair.
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `858ab909bc`,
     `8a42a84af8`.

   **The merge of main at `f9d7c7c530` (the owner's ruling 51, stage C; ruling 52; 2026-12-02 to 2026-12-07;**
   [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** main's PRs #142 to #146 (the edition program's step 8,
   part A; step 9, the test code out of the core; #145; step 8, part B, round 1; the relational corpus's catalog preload
   and planning fixes), past stage B's `8d6bc27c5`. Every measurement and tool is in `port-scratch/mergeC/` (its
   RESUME.md; each helper's in `helpers/<name>/`).

   - *The merge* (C1, `a2b202be20`, parents `8732dce41a` and `f9d7c7c530`): 46 conflicted paths (38 content, 8
     modify/delete), exactly merge-tree's list, resolved by class (its message): the port's deletions kept
     (AnsiSqlRenderer, CellTexts, five docs), main's StableScanOrder deletion taken (B9), the twelve shims the port's
     with main's four renamed SqlDialect members, Compiler with both sides, PureText the port's Rust style by name; the
     clean breakers fitted -- SystemArchitectureTest (main's new home of ArchitectureTest's rules) with the port's fits,
     HarnessText asking the Rust library by style name (ruling 52), DoorParityCanaryTest's planted dialects at the
     seam. `19e4976495`: the guards main's step 9 moved met the port's Java (nine cases, each a fit with its row);
     CoreContractLedgerTest's counts measured down (1,361 -> 1,360, 240 -> 238). Ratchets measured: parser-equivalence's
     own corpus 3,697, the bare-name arms 205, the fixture writes 933; two coverage floors lowered by the port's 84
     fewer core sources (OneEqualityGuard 1,016, CompatSpelling 916). S1002's sentences byte-identical. The codec
     checkpoint (the stage brief's): at the codec commit alone every corpus lane passed unedited.
   - *The replay* (C2), each zero-diff against main's Java at `f9d7c7c530` (asked of a jar snapshot of a throwaway
     checkout, with the head's MirJson):
     - lite-sql and lite-dialect (`8ede2008ea` to `fb00e61304`, `dbf670b480`): Cast reason DATABASE_TEXT and its plain
       cast; FLOOR_RAW, FLOAT_SHORTEST_TEXT and float_text.rs gone; H2's regexp_replace, MySQL's end-anchored trim,
       DuckDB's NaN text, Snowflake's FF9; the upstream style cut to main's PureText (SQLite's decimal arithmetic and
       H2's settings kept; the print forms, float_to_text, MongoDB's date format, the scan order, scan_order.rs and the
       seam's `engineScanOrder` and `scanOrderFirings` deleted: ruling 52); the harness style (`{"style":"harness"}`,
       `raw` the Rust library's) with HarnessText naming it and RawSqlBoundary's Java translation deleted; the FULL
       OUTER JOIN emulation's refusal writing its sort key's record as Java does. The frozen inputs re-answered
       (566,448 lines; 7,459 moved, each by main's theme) and main's own suite's dialect calls (product 19,009 and 936
       raw, style 5,953, harness 10,143): the product, style, harness and seam differentials, the typing pass (666,643
       facts) and the MIR round trip at 0, S1113's six ties excepted. The harness's 146 `script` calls are a side op,
       each Java's answer DuckDB's script form.
     - lite-builtin (`9ca9af64e2`, `570c3fc2dd`): main's `sqlTrim`; its re-asks moved only sqlTrim's keys. The
       others re-asked: nothing moved.
     - The 21 targets failing after C1's fits: 20 green at the C2 end with no expected file edited, the 21st main's
       own (below).
   - *The re-freeze* (C3), every moved key attributed, two runs byte-identical each: the typed oracle through the test
     runner's entry (`972ada8c2e`: TypedAnswers takes the facts writer, //test-runner:typed_facts_line supplies
     testplan.ProgramFacts::of -- the coordinator's direction, in place of C1's reflection; `54cbc63e83`: 2 model and 5
     query asks moved, by `3534526c38` and `5d8fec4ca6`; schema.txt re-made); the browser modules (`12c28edd5e`,
     `f522c761b6`, ruling 16); builtin, platform, names' calls.tsv and element (`766afd806d`, `31a916cb49`,
     `2df9b467bd`: sqlTrim's rows, element's U line), types (34,889), the error catalog (37), model (87,630),
     normalizer (74,419) and front confirmed unchanged, the floors unmoved (`70dcc0d7c0`, merged `e40c009a87`); mir
     (`789d6850c7` to `7bf1009827`: 7,459 moved answers, each measured at the replay commit that moves it -- 2,821
     upstream as product, 3,883 raw as written, 725 H2 regexp/NaN/FF9/MySQL trim and 25 JDK crashes, 24 H2 regexp
     refusals, S1113's 6; 2,956 lines main's MirJson cannot read and 10,260 scan-order lines dropped; stage C's arms and
     main's suite dump committed, the suite's line 699 dbf670b480's case; every dialect's floor at all its statements);
     identity and plan (`c9022266bb`, `cd2028d558`, merged `150a97f3d1`; the oracles' MANIFEST blocks): every moved
     key and plan asked of main at `f9d7c7c530` -- no key left at its frozen answer where the head moved, none main
     does not ask. Moved: 179,714 counts (ContextReading's tables in 179,713 keys, ProgramFacts reading the CSV alone,
     `fb4464092a`): 179,625 as main, 89 a third way, the port's typing each subtree once (`4cd35ead8f`, ruling 44's
     stage 1c), as main with it off (measured); 377 MirJson and 220 execution plans, main's; 101,292 test plans, the
     format v42 -> v43 (186,633 of 187,490 moved pairs the version alone, the rest the replay's texts). Dropped 13,008,
     main asking none (12,518 the doors' renames, `ffd793d97d`; 485 questions main's tests ask no more). Added 9,048:
     6,196 as main, 1,719 main's under its own model id (S1026), 1,133 otherwise, each a ruled port difference -- the
     typing once 673, the seed's load digest 428 (S1006), ASK 8 (b) 38, ruling 44's (g) 2. The names and typed query
     pairs re-keyed (`b16aa994e6`: 33,008 -> 33,252 and 33,241 -> 33,485, none dropped). Stage B's two inferred
     causes, measured: of the 907, none is asked by the head or by main at `f9d7c7c530` (main at `4dfbb5b76` asked
     731); of the 7 port-only plans, 3 are main's own and 4 differ by the port's ruled rows alone (main refuses one,
     ruling 44's arity read; the other three differ in that one fragment: S1384, the normalizer's batch 2 item 1,
     names by place).
   - *The baseline* (`ae13d71fd3`): rust/BASELINE.tsv is main at `f9d7c7c530`, 702 targets, 697 passed, 4 skipped and 1
     failed -- //spec:door_parity_corpus_h2, main's own stale pin (re-measured by main itself after the pin:
     `894cda8bbf`, #152's `6a2f5b4c58`; not merged here) -- the old table kept as rust/BASELINE-8d6bc27c5.tsv;
     port-tools/cmp_baseline.py takes a label map for step 9's 14 moved lanes.
   - *The integrated head* (`602a1cc737`; the gate, on AC with no sleep in its window: `bazel build //...`, then the
     C2 gate's 280 targets with every non-manual test of //rust/... and //tools/guards): 276 tests, 275 passed and 1
     failed -- //spec:door_parity_corpus_h2, its log main's own failing run's but for the timings (the baseline
     above); the test sources that differ from main's at `f9d7c7c530` each named in rust/RETIRED_TESTS.md
     (port-tools/ledger_check.sh: 196 ok).
   - *Noted*: SystemDatabaseOwners' row TYPED_FACTS_LINE (the typed oracle's entry names Oracle by the letters of its
     package, `frontoracle`, held to Oracle alone in one file: ratified by the coordinator 2026-12-06; not one of
     main's shrink-only pins); main's shrink-only pins (49 in 23 files): 16 entries stand above main's, all carried
     from earlier stages, each with its dated note and, since `710990325a`, its ruling (the coordinator's direction 3;
     the dialects' seam cited to the owner's founding direction for the port, PHASE1.md §3 and §4 step 3), none added
     or raised at this merge (STILL_REACHED and the three DoorParity ledgers main's byte for byte,
     CoreContractLedgerTest's two counts down); the Mac slept on battery during runs (2026-12-02 from 18:00,
     2026-12-03 from 23:16, AC back 2026-12-07): every run a sleep touched was voided and re-run (heavy.sh voids
     such a run itself since 2026-12-06, in local time since 2026-12-07); S1113's six answers follow the program's
     directory (rust/oracles/mir/MANIFEST.tsv); six stage B attribution files' SHA-256 lines, stale since
     `f2bbc8a763`, re-measured; main moved past the pin (#148, #150-#153 to `e515db55f5`) during the stage, none
     merged (ruling 51).
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `4cd35ead8f`.

   **The merge of main at `2a35b99442` (the owner's ruling 53, stage D; ruling 54; 2026-12-07 to 2026-12-08;**
   [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** main's PRs #148 (the one-edition program's first
   landing), #150 (lean SQL on DuckDB), #151 (honest verdicts, step 1), #152 (piece 2A), #153 (step 2B: a test's setup
   SQL written by each database's own dialect), #155 to #160, #161 (PlanStyle deleted) and #162 (goal 1's last
   fallbacks refused by name), past stage C's `f9d7c7c530`: the first catch-up merge of ruling 53, the weekly ones
   after it. Every measurement and tool is in `port-scratch/mergeD/` (its RESUME.md; each helper's in
   `helpers/<name>/`).

   - *The tools* (D0, 2026-12-07, read on battery, no Bazel): stage C's tools re-pointed (`mergeD/tools`), `slot.sh`
     giving back only its own owner's slot and `heavy.sh` giving by its own PID, refusing at once on battery (exit 76)
     and under 50 GiB free (exit 77). No test label moved between `f9d7c7c530` and `2a35b99442`
     (`mergeD/d0/label_check.md`: main's #158 deleted the 14 judge-matrix labels, it added others; confirmed at D3 by
     main's own suite), so cmp_baseline needs no map. The probe patch re-fit to main (`helpers/probe0`: 46 files, 41 of
     them changed by main; SqlTextVerdicts and EngineWhereZones out, SqlTextAtTheDoor and UpstreamTestBodies in; the
     door's suffix, PlanStyle's until #161, is the connection data by value and the edition); its smoke run on AC
     (2026-12-08): 9 of 11 lanes pass, the two guard lanes red by the probe's own lines alone, main's checkout pristine
     after.
   - *The merge* (D1, `6656ce87ac`, parents `7204f312f4` and `2a35b99442`; committed 2026-12-08 once the build was
     green): 54 conflicted paths, exactly merge-tree's and the survey's list, resolved by class (its message): the
     Java the port deleted and main changed kept deleted, main's changes saved for the replay (8: AnsiSqlRenderer,
     CellTexts, LongRowsFramesAsRanges, SelectLayers, SelectMerge, OperatorParts, CarrierDifferentialTest,
     SelectMergeAliasTest); the Java main deleted and the port changed deleted (HarnessText, RawSqlBoundary; ruling
     54); the 11 conflicting shims the port's final shims with a finestTimestampDigits delegate and no raw, H2 with
     main's settings list and its constructor (a TEMPORARY bridge to the library's two H2s, closed in D2); the Java
     both sides changed (8): ExecutionContext, EnginePlans and PureText main's whole (S1008's quoteIdentifiers clause
     lapses, ruling 54), ContextReading main's with the port's ruled refusals, Compiler and PureModelContext both
     sides', SpecParser the port's, native-claims.tsv regenerated; 25 guards, tests and docs (main's, the union, or
     re-measured on the merged tree; the register main's rows to S486, then the port's). The clean breakers fitted:
     ffi.RustDialect (raw dropped, finestTimestampDigits read from the facts), the oracle dumpers (ElementAnswers,
     TypedAnswers, NativeFnTables, PlatformTables, ArmsC, ArmsStyle), ArchitectureTest's named exception for
     ffi.RustDialect (ruling 54), DoorInputsRegistryTest's GrammarLevel doors 9 -> 8, GeneratedTestDataPrintingTest,
     TestDataGeneratorEffectsTest; ContextReadingAtTheEdgeTest retired; HookRulingTest and EdgeSpellingHookTest merged
     three-way (main's whole files, taken first, dropped the port's fits: the first build). Measured on the merged tree
     against main's: CoreContractLedgerTest's `CONTRACT_MEMBERS` 1,395 (main's, equal) and `TEST_ONLY_DOORS` 255 ->
     252; OneEqualityLedgerTest's `LINES` 13,857 -> 13,644 (main's less SameValuesForm.java's 213, the Rust library's
     since stage B); two floors lowered by the 83 core sources the port deleted, OneEqualityGuard 1,060 -> 977 and
     SystemArchitecture's core 1,000 -> 917; parser-equivalence's `own_corpus.matched` 3,697 (the port) and 3,463
     (main) -> 3,775 and `PURE-DIALECT-generics` 18; the fixture writes 897 and 926 within 933. Seven rises of main's
     exact pins, each a ruled port change (ruling 54's standing rule), and the two floors, accepted by the coordinator
     (2026-12-08): HARNESS_PROPERTIES gains `legend.lite.library` (2, the rise ruling 54 names); OneSeamScoreboard's
     EditionRows M2 147 -> 151 and its `RAW_TOTAL` 318 -> 322, `METHOD_TOTAL` 315 -> 319 and `LAYER_TOTAL` 255 -> 259
     (four Typer.synth calls: IfChecker#check, `7a93fcef31` ruling 34 and `1291547369` ruling 42;
     ReceiverOwnedFunctions#of, `4f2e29310d` ruling 44, S1026; TableReferenceChecker#malformed, `dad2816bc9` ruling
     42); `LOCAL_NAME_COMPARE` 85 -> 86 (MappingValidation#subtypeOf, `e8ac002d05`, ruling 34);
     `DEFAULT_LITERAL_FALLBACKS` 5 -> 6 (ContextReading#described, `dad2816bc9`, ruling 42). S1002's sentences
     byte-identical (its 53 sites before and after). Built: compile clean but one action, a DuckDB corpus overlay whose
     50 bodies read main's TIMESTAMP_FINEST; at the merge commit 12 targets red, each case the Rust not yet replayed,
     and door_parity_corpus_duckdb's `DOOR_REFUSES` 183 -> 215, its 32 new refusals that same column kind (measured
     against pristine main); no pin moved for them.
   - *The replay* (D2, 2026-12-08), each zero-diff against main's Java at `2a35b99442` (asked of a jar snapshot of a
     throwaway checkout, with the head's MirJson and its two `ifNotExists` hunks):
     - lite-sql and lite-dialect (`8d53d58fbf` to `8ebd4da072`, ten themes; rust/lite-dialect/PARITY.md, its stage D
       entry): the codec's TIMESTAMP_FINEST and CreateSchema's `ifNotExists`; finestTimestampDigits a seam fact and the
       script's one `;` per statement; ANSI's order-by-keys, create-schema and drop-schema hooks; DuckDB's ORDER BY
       label and variant check (#150); H2's settings the spec's data and JSON_ARRAYAGG's keys by their sort key (L6);
       SQLite's schema drop refused and its ISO CHECK, MariaDB's and MySQL's drop without CASCADE, BigQuery's IF NOT
       EXISTS; Postgres's least or greatest instance and a windowed jsonb extreme refused (#160); Snowflake's bare-name
       fold, its `$$` block and CteReadsAsCtes (replayed as main has it, ruling 54); the upstream and harness styles
       and the raw statement deleted (`df9cf59580`, ruling 54); EdgeOnlyDataTest and HookRulingTest fitted to the
       library with no style (`777a086fd6`, `480419ade0`, `0b57538d4c`). The frozen inputs re-answered by main's Java
       (894,183 lines read; 167,365 raw lines listed, never answered; 166,577 style lines re-keyed; 38,989 answers
       moved, each attributed): 0 mismatches on every dialect but S1113's six ties; the crash pass (7,132) no panic;
       the replay's arms (ArmsD.java, 36,180 lines) 0 mismatches; main's own suite's dialect calls at `2a35b99442`
       (`suite-2a35b99442`, 8,483 lines, and `-settings`, H2 with legend-engine's settings, 7,453: 15,936) 0
       mismatches (the mir helper's run at D3). The D1 TEMPORARIES (the H2 bridge, CteReadsAsCtes,
       finestTimestampDigits, raw's spelling-hook row, EdgeOnlyData's two readers) closed in their themes.
     - lite-builtin, lite-platform, lite-types, lite-model, lite-names and lite-normalizer (`90a30353ed`,
       `d6b33be11c`, `dc93ea7025`, `e5419e8b52`, `e2f5614132`; lite-names' clippy and rustfmt, `5f8824a948`,
       `f417b6d086`): main's 84 new natives (78 edition overloads of 56 functions, 3 executeInDbAsTheDatabaseHolds, the
       two one-argument declared casts, is), COMPILER_OWN +56, the edition lists, handsAQuery, forcesAtValuePosition
       gone; no feature overrides, slice's sliceAsTheDatabase, is's walls; PLAN_TEST_DATA_GENERATION gone (the type
       differential's floor 34,889 -> 34,773, the lead's ruling: all 116 lines main's `4bd7d5446d`); a connection's
       data (#161) and a String property's one-argument target (#151). main's re-asks answered by the Rust with 0
       differences: builtin 11,264 lines, platform 5,646, types 34,773, model 87,630 asks, names (models 74,347, calls
       15,254), normalizer 74,419, element 74,473 and its boot layer; the front's 156,935 asks and the engine's 30,111.
     - The 12 targets red at the merge commit: all green at the D2 end (`e2f5614132`: 225 of 233, the 8 red the
       frozen-oracle differentials D3 re-freezes; the gates' corpus, lean SQL, door parity and adapter lanes 19 of 19),
       with no pin of main's edited: door_parity_corpus_duckdb at main's 183, lean_sql_baseline unedited.
   - *The re-freeze* (D3, 2026-12-08), every moved key attributed, two runs byte-identical each, at the D3 base
     `e2f5614132` on one jar snapshot, each byte-identical to the D2 helper's re-ask: names (`20240b5fcd`: models
     11,784 of 74,347 moved, every one main's ConnectionData, #161; calls 14,694 -> 15,254, main's 56 edition
     functions); builtin and platform (`e65fac4db1`: 10,557 -> 11,264 and 5,274 -> 5,646 lines); types (`4b3e387573`:
     34,889 -> 34,773 lines, PLAN_TEST_DATA_GENERATION's 116); element (`7a478f0af9`, `2535f10cce`: 74,437 of 74,473
     moved, boot.txt 1,338 -> 1,336 lines, boot-normalized.tsv 999 -> 998; the last two asks measured by reverting
     `c0dc609c1c` and `624aec3fd8` in the head's sources); model (`ea2f2923dd`: 11,784 of 87,630, ConnectionData);
     normalizer (`ad36b6a317`: 11,835 of 74,419, ConnectionData 11,760, #151's target 51, both 24); front and error
     confirmed unchanged and lite-front's floors re-measured, unmoved (`baa04816c7`); typed (`1ac918aec7`: 20,024 of
     74,611 model asks and 25,303 of 33,485 query asks, all by #148, #151 and #157; schema.txt 394 -> 396 lines); the
     browser modules (`52dacd40b8`, `e5d683b7d0`; ruling 16: main's own suite's TeaVM build, taken from the disk cache
     by that suite's build-event digests); mir (`32a351a36d`, `33eaee3e86`, `17f7fa1b50`: the 55 files answered again
     by main's Java; 166,577 style lines re-keyed by ruling 54 -- H2's upstream lines to legend-engine's settings, every
     other upstream and every harness line to the product -- 126,756 of them dropped as twins, the 39,821 twinless
     kept, 88 in-file duplicates dropped; 38,989 answers moved, each measured at the replay commit that moved it, 0
     unattributed; the crashes 7,132 -> 7,082, 50 twins; stage D's arms and main's suite's dump added, ArmsStyle.java
     and ArmsC.java retired with SqlDialect.raw; every dialect's floor at all its statements, SQLite's 44,989 less
     S1113's six: 44,983). The attribution files: `attribution-2026-12-08-stageD.tsv` (mir) and
     `attribution-2026-12-08-stageD-<oracle>.tsv` (names, builtin, types, element, model, normalizer, typed).
   - *The identity and plan re-freeze* (`5160357002`, `dfd0061232`; the query pairs `61eadc0970`; rows
     `db09fb038b`). D0's probe, fitted to the head, ran twice, SD1 and SD2, at `c293df0d8b`. That base differs from
     D3BASE by oracle files and rows only. Each run executed 163 of 165 targets; the two that failed, the guardrails
     lanes, failed because of the probe, and main with the probe fails them too. The runs agree on all 313,886 keys.
     Every key was asked of main as well (MAINP1).
     - **Identity:** hits.tsv went from 302,169 to 295,998 rows. 268,660 keys are kept. The moved ones are 20,287
       counts (20,091 main's; 84 a third way; 111 that main's tests do not ask: 107 the boot layer's -2, `c0dc609c1c`,
       and 4 the execution context's readers, `4bd7d5446d`, by CR3), 4,836 MirJson, 1,343 execution plans and 88,655
       test plans. 33,509 were dropped; 33,248 of them are doors renamed by #161, #158, #159, #152 and #148, and none
       is a key main still asks except ruling 54's retired edge test. 27,338 were added: main asks 24,352 of them
       alike, 1,262 otherwise (each a ruled port rule), and 1,724 under its own model id (channel B, S1026). 167 were
       left out.
     - **Plan:** 148,541 of the kept keys' 174,777 moved test plans are main's TestPlanJson format alone, VERIFIED by
       transform (`facts.equality` in, `extensions.byVerdict` out, v43 kept). The rest are main's changes, main
       answering as the head; each theme is named by its shape, with #152's sides as statements (11,744) the largest.
       3 test plans were made or no longer made, as at main, with the commit not named.
     - **S1006:** the 384 keys of the port's own seed (stage C's 428: 44 no longer read the catalog, main alike) were
       moved by #162. R162 is the head less main's net MetamodelSeeds and OpSeeds change, and it gives stage C's seed
       digest in 384 of 384. Main answers them a third way by the port's ruled seed: the own-rows seed statements at
       the head and at main differ in 89 rows of 35 operations, 23 tied to S1006's inference and 12 to ruling 32's
       item 4, with none untied.
     - **The names and typed query pairs** were re-keyed, 33,252 to 33,251: QueryParametersTest.bothReadingsAgree was
       deleted by `4bd7d5446d`.
     - Every store is under 10 MB. The new archives are outside git, with their SHA-256 lines in
       plan-test-plans.sha256.
   - *The baseline* (`a5ef79d907`): rust/BASELINE.tsv is main at `2a35b99442`, 697 targets, 692 passed, 4 skipped and 1
     failed -- //pct:pct_channel_b_lite_postgres_standard, main's own on macOS arm64 (its ledger row 553 holds
     Postgres's x86-64 answer, which arm64's Postgres does not give; main split the row by platform for channel A in
     `7cfa7b7299` and runs the lane on Linux only); //spec:door_parity_corpus_h2, stage C's failure, passes (main's
     `894cda8bbf`, #152); 14 targets left (#158's judge lanes) and 9 came, none renamed; the old table kept as
     rust/BASELINE-f9d7c7c530.tsv.
   - *The integrated head* (`29a898c674`). The lead's last lanes ran on AC, with no sleep in their window:
     - The C1 test set, with every non-manual test of //rust/...: 233 tests, all passed. The run's exit code is 1
       only because four targets were named that this platform cannot build.
     - The gates' corpus lanes (with the overlay), the lean SQL lanes, the door parity lanes and the adapter lane:
       19 of 19 passed.
     - An earlier run at `b54789ae4f` was voided: the Mac slept on battery inside its window, and that run's
       timeouts are the sleep's.
     - Every test source that differs from main's at `2a35b99442` is named in rust/RETIRED_TESTS.md
       (port-tools/ledger_check.sh: 196 ok, 0 missing).
     - The coordinator's verify_at.sh run of the whole suite at this head follows. Its expected comparison with the
       baseline is `baseline 697, now 737; moved 0, new 43, gone 3`, with no label map. The 43 new targets are the
       port's, the same set as stage C's. The 3 gone are //core:core_tests_ide, //core:core_tests_lexer and
       //docs:update_dialect_capability_test, each retired earlier. //pct:pct_channel_b_lite_postgres_standard
       fails as main's does.
   - *Noted*: main's own suite at `2a35b99442` under the inputs helper's dump probe answered as without it (692, 4
     and 1, the failure's log identical); the RETIRED rows of the stage: 28 at D1, 40 at D2 and D3 (`c293df0d8b`), 4
     at the mir re-freeze (`fd45336279`), 2 at the identity and plan re-freeze (`db09fb038b`); the `is` walls are main's `624aec3fd8` (WalledBodies, merged by
     `a8a89184d3`), where the builtin and element MANIFESTs' stage D lines and their attribution rows name
     `c0dc609c1c` alone: a dated line in each MANIFEST (this entry's commit), the attribution files unchanged, read
     from the two commits' diffs; the runs' lessons (MAIND-BASE-FREE written 82 minutes late, a probe trial rebuilding
     main's browser modules before the snapshot, the mir helper stopped once at the 50 GiB disk floor, the last
     lanes' differentials disk-cache hits of the helpers' runs) are in the weekly runbook
     (`port-scratch/WEEKLY_MERGE.md`); main moved past the pin during the stage (#166, #167 to `b9bc974688`; #154
     still open), none merged (ruling 53: the first weekly merge's).
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `4f2e29310d`,
     `7a93fcef31` wholly; in part, their error-only part kept (RESORT section 6's table): `1291547369`, `e8ac002d05`.
     (Wording corrected 2026-12-12, stage J's follow-up.)

   **The typer slice, stage 1d: the editions' typed asks, ASK 5 and ruling 56 (2026-12-09;** the owner's rulings 55 and
   56, [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** Ruling 44's carried batches, after main's editions
   (#148): each item its own commit with Java tests, measured first against the frozen stores (TypedAnswers re-asked at
   every edition, the probe v2's complete run, the engine run on the cases); every measurement and tool is in
   `port-scratch/typer1d/` (its RESUME.md).

   - *Item 0* (read and run, no commit; `typer1d/ITEM0.md`): the edition gate. ASK 5 holds at every edition, as ruled
     (legend-engine and legend-pure both automap a receiver not exactly [1]); ASK 3 (c) went to the owner, who answered
     with ruling 56 (below). Item 1a measured the editions' asks first (`typer1d/oracle/full`).
   - *Item 1b* (`24555f2b27`, PLUMBING; `eaed6bb01c`): TypedAnswers asks every model and query ask again at
     legend-engine's and legend-pure's editions, each query admitted as its door admits it (compat's
     `TypedEditionsLine`), frozen as `typed/{models,queries}.editions.tsv.zst` from two byte-identical runs, lite's
     files unchanged: 74,611 model and 33,484 query asks at each of ENGINE and PURE; of them, ENGINE's differ from
     LITE's in 12,111 model and 16,066 query asks, PURE's in 10,782 and 12,055.
   - *Item 3, ASK 5* (`a7423c632b`, ENGINE-SOURCED; register S5): a qualified property called with arguments over a
     receiver not exactly [1] is legend-engine's automap, `map(v|$v.q(args))`, at the type-checker's three routes with
     arguments (Typer.automap's tree, synthesized by each); a [0..1] receiver was `trustOne($v)`. The zero-argument
     derived read keeps `trustOne` (the coordinator's condition: testQualifierWithInThroughJoin's no-guard plan; an
     automap there failed six corpus verdicts in the lowering, measured). Moved: the typed stores' 12 answers (two
     texts, at every edition) and the identity and plan oracles' 51 keys (I3F, the probe's complete run of the item
     alone: counts 51, MirJson 49, test plans 34 -- the stress model's dense services at the compatibility door, 15
     corpus differential lowerings, two host judge tests; within stage 1b's measured kind). Its test's shared model was
     restored in `687ef9bddd` (PLUMBING: `m::H` in the new test's own model, so the six frozen identity keys of that
     model keep their id; the probe at the item 2 head found them absent).
   - *Item 4, StaticFold's indexOf and substring* (read and run, not landed: `typer1d/ITEM4.md`): a STOP -- folding as
     the engine does contradicts main's fold rule by name at LITE, and ruling 45 is withdrawn (ruling 48).
   - *Item 2, ruling 56* (`fd62502341`, ENGINE-SOURCED; register S2, S1131): at legend-engine's edition, as one edition
     row (`EditionRows.writtenValuesAreTheDatabases`), an `in` over written values and a literal `if` of the program's
     own function, in a row's value, are the database's as the engine plans them (run), but an `in` in a filter's
     predicate (the engine throws) and NormalizeRequired bodies (its preeval), folded as before; LITE and PURE keep
     main's fold rule; a constant string `+` was already `concat` there. Moved: 8 ENGINE query asks of the typed stores
     (the IQ and Cypher islands' `in`) and the identity and plan oracles' 54 keys (counts 54, MirJson 6, test plans 6),
     every one at the compatibility door (legend-engine's edition), none at LITE or PURE: three engine tests' test plans
     now hold the SQL legend-engine's own tests assert (testAdvancedDerivedProperty, ...ThroughAssociation,
     testViewPropertyFilterWithPrimaryKey), the rest UserCallInliner's fold counts. The one-seam pins rise for the row
     alone, on the ruling (EditionRows' call sites 26 -> 28 and 151 -> 155, one more edition-row flag).
   - *The identity and plan re-freeze* (`d792fbe951`): PLUMBING; targeted, from two complete probe runs, Z1 (24555f2b27
     with both items' main sources, the tests as there) and Z2 (`fd62502341`), agreeing on the 105 keys they move
     (counts 105, MirJson 55, test plans 40, execution plans none). Attributed by difference against I3F: 51 item 3's,
     54 item 2's, none both (`identity/` and `plan/attribution-2026-12-09-typer-stage1d.tsv`, per key `-keys.tsv.zst`).
     No key added or dropped; QualifiedPropertyLookupTest's six kept as frozen. The host archive is stage D's with 40
     texts in and 40 out, its store written twice and checked. The probe at the re-freeze commit, ZF2, complete, on AC
     (ZF, before it, voided: the Mac slept on battery inside its window): every one of the 295,998 frozen keys answered
     as frozen -- MOVED 0, ABSENT 0, QualifiedPropertyLookupTest's six among them; the 20 new keys beyond the base runs'
     are the stage's new test asks (EditionRowsTest's ROWS model 16; the model with `m::H`, t:5becf10e..., and the
     shared model's two new asks 4).
   - *Noted*: the stage's six rust/RETIRED_TESTS.md rows (1b's two, item 3's, item 2's, the test fix's, the
     re-freeze's); the register's S2 corrected, S5 dated, S1131 new (ruling 56's residue at legend-engine's edition: the
     kept `in`'s coalesce wrap, an equality over written values still folded), the port's next new row S1132; git apply
     --check against origin/main `e1bd6659a6`: `fd62502341` applies; `a7423c632b`'s Overloads hunk with -C1 alone; 1b's
     commits touch TypedAnswers, which main lacks; `687ef9bddd` applies only with item 3's test change; the re-freeze
     touches no core/src. `plan-test-plans.sha256` is read-only, so the new archive's line is in
     `plan-test-plans-2026-12-09-typer1d.sha256`. The stage's scratch (`typer1d/TEMPORARIES.md`) is not committed.
   - *The coordinator's checks* (2026-12-10): the lead's own calls ratified -- the narrowings of item 2 (a filter's
     `in`, the program's own code, the recursion), the compatibility door read as ENGINE, the pins' rise read as the
     owner's word under ruling 56, S2's correction, equality and `contains` left to S1131, the PLUMBING tags, the new
     tests' 20 asks left unfrozen (one run answered them), the separate sha256 file. Ruling 56 in
     [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10 records them; its `in` kind check reading is the
     coordinator's. `a7423c632b`'s message says the re-freeze comes "from two complete runs at the final code": Z1 ran
     at `24555f2b27` with both items' sources patched in, so the runs at committed code are Z2 and ZF2; the message is
     not amended. ASK 5 landed in part: its zero-argument half stays carried (below).
   - *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry below): `a7423c632b`,
     `fd62502341`.

   **Stage J, the undo (the owner's rulings 58 to 60; the coordinator's calls, rulings 61 and 62; 2026-12-11 to
   2026-12-12;** [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** The port changes no Java behaviour: its
   crash-to-error fixes kept, every other change to Java that still runs undone with the Rust that mirrors it, at the
   pin `2a35b99442`, before the next merge of main. The re-sort (`port-scratch/javarevert/RESORT.md`, `resort/*.tsv`)
   decided every commit and hunk; the brief is `port-scratch/brief_stageJ.md`, the record `port-scratch/stageJ/`
   (its RESUME.md).

   - *J1, the Java* (`6a79ec5640`, `b7aaf9065a`; `4e9e3c1e6e`): the wholly undone files back to the pin's text, the
     B-UNDO hunks stripped from the mixed ones, the MIXED commits split by hunk, RESORT section 7's hand edits and the
     re-cuts ruling 61 settles; the names, normalizer, element and typer groups in one commit (none passes its gates
     alone), builtin, platform and the error catalog's four undone kinds in a second; 18feff3fe6 narrowed to its crash
     (the coordinator's Q1 (a)) in a third. Main's tests come back where the behaviour they pin is undone.
   - *J2, the stores* (`fdd4493ea0`, PLUMBING: identity and plan, re-frozen at `4e9e3c1e6e` from two complete probe
     runs, every moved value attributed to the undone commit that moved it, every moved value main's answer but one
     count, of a test main lacks): the names, normalizer, element, builtin, platform and error stores re-taken from the
     branch's Java after J1 (not main's: the kept error fixes stay in), staged for J3. Main against the head (stage D's
     MAINP1 method): where they differ, main's side is an error or a crash, each key mapped to a kept commit
     (`port-scratch/stageJ/j2/HANDBACK_J2.txt`; 18feff3fe6's six element keys main answers settled by its narrowing).
   - *J3, the Rust* (the coordinator's cut (A) of 2026-12-12: a crate commit red on a clean checkout only because a
     dependent crate's Rust or store lands later is merged with that dependent): `6d09834775` lite-model, with 59787797c0's
     hunks in lite-names and lite-element (the VARCHAR size; 3970872b32's class mapping;
     //rust/lite-model:update_generated_test green again, red since J1); `0919fc4c90`
     lite-builtin, lite-platform, lite-names, lite-normalizer and lite-element with their stores, five crates in one
     commit (lite-builtin alone moves platform-tables' adopt hashes, 105 lines; lite-builtin with lite-platform is
     red on the element differential: element's boot layer, 62 of 998 normalized lines, and 44 asks differ from the
     store frozen before J3 -- measured at that commit; the cause within the two crates (the system source, NativeFn,
     adopt, duplicates()) is inferred, not isolated; ec48897213's theme, all in lite-names, moves 53,930 normalizer and
     23,967 element keys, lite-names alone 55,206 and 24,282 mismatches); `5138ffd460`
     lite-front under ruling 62 (every check that refuses a text main's parser accepts undone whole; the deliberate
     list 829 -> 677; the Java pins back at main's values; the stores' 19 LEGEND_ENGINE keys and the model store's 57
     lines); `4051bb17b4` lite-error's catalog, 37 -> 33 kinds. Each commit gated on its own clean checkout (the brief's
     gate list: the guardrails, every update twin, the corpora, parser parity, the ratchets, every non-manual
     //rust, //wasm, //tools/guards and //tools/deps test, round_trip_proof, //core:front_shim and its --engine run),
     green but //spec:update_reference_lane_test (the coordinator's accepted red, pending). The names, normalizer
     and element differentials over the final stores: every ask identical (74,366, 74,438, 74,492).
   - *J4, the records* (this entry's commit): the register's rows of the undone fixes amended, each now "a difference
     from legend-engine, ported as main has it" or gone (S1088, S1089, S1090, S1095, S1131, S1368), its new rows S1133
     to S1166 (the bugs kept as main has them, S1133 to S1141; the differences from legend-engine the undo left
     unrecorded, S1142 to S1156; the error-only differences kept, ruling 60's Q3 case by case and Q5, S1157 to S1166);
     the slice entries above and the carried items below marked where stage J undid them; RETIRED_TESTS' row per J3
     commit, and a row correcting the PLUMBING row's typed sentence; a dated stage J note at the head of lite-front's
     PARITY.md and of PHASE2.md section 6 (the coordinator's Q4 (a)); the typed store's carried item.
   - *J5*: the full `//...` once, alone, compared with `port-tools/cmp_baseline.py` against `rust/BASELINE.tsv`; the
     coordinator then runs verify_at.
   - *Noted*: recorded moves of kept answers -- the strict build of a nested ModelJoin whose parameters share a name
     gives 7afe52b16e's refusal (ruling 61); the front's place moves (2359da5f, `import test::debug::console::* nope`,
     main [1:32], now the end of the input; the graph-fetch decimal and sign arguments at the `document` door, [1:1] ->
     the argument's token; the lone `\r` texts, [1:19] where main says [1:13]; three listed texts at their
     LITE/PLATFORM rows' place, 1680d307, 72b6e615, cce1d459); two kept front commits undone in part with the checks
     they served (47d609f3cc's empty-block place with ruling 21, bcf60ed8f2's ruling 27 order with ruling 20; its
     ruling 28 half, a refusal of texts main accepts, undone); J2's element attribution
     (`rust/oracles/element/attribution-2026-12-11-stageJ-element.tsv`, per key
     `port-scratch/stageJ/j2/cmp/ne.element.tsv`) files every bp-red key the failing log printed (25 of the 44) under
     ec48897213's THEME bucket (definition hash only), and the element MANIFEST calls the boot files' moves the
     theme's; at the commit of lite-builtin and lite-platform the theme was not yet undone, so that bucket and those
     boot lines hold moves of both causes (ec48897213 and the two crates' changes). The final values are main's either
     way (the element differential over the final store: every ask identical).
   - *Pending: the typed store* (the coordinator's answer to Q1 (a), recorded with ruling 62). `rust/oracles/typed` is
     still the store frozen before stage J. Its re-take is staged (`port-scratch/stageJ/j2/refreeze/typed`; re-asked
     with J3's front, 19 keys added: `port-scratch/stageJ/j2/typed/oracle/head3fA`) and waits on its query pairs'
     re-key to the identity of `fdd4493ea0`; it is the first work after stage J, before any typer stage resumes, with
     the identity and plan re-probe at the tip (the coordinator's Q2 (a): no target reads those stores; the carried
     items below). *Landed by stage K* (2026-12-16, `d6f4c9288f`; the stage K entry below).

   **Stage K, the typed store landed and the re-probe at the tip (2026-12-16;** the carried item below; the brief
   `port-scratch/brief_stageK.md`, the record `port-scratch/stageK/` (its RESUME.md)**).** At the tip `a4a763ddef`, the
   pin `2a35b99442`; no Java change.

   - *K1, identity and plan re-probed* (no commit: nothing moved): stage J's probe chain at the tip, two complete runs
     (KA, KB) and main at the pin (MAINK), none VOID. Re-frozen dry from KA and KB with no disposition, the three
     frozen files come out byte for byte as committed (`fdd4493ea0`: hits 295,854 lines, mir-ids, plan-ids): no key
     moved, dropped or added, no stop; MirJson and plan ids named, none new. Main against the head: of the 295,854
     frozen keys main answers 295,724 alike and 124 not at all (stage J's 121, RefusalsNotCrashesTest's counts key and
     TypedEditionsLineTest's two, tests main lacks); 6 otherwise, S1113's test plan ids. S1113's seventh key answered
     as the head in MAINK: main's two texts for it (MAINJ, MAINK) differ only in which SQLite CSE is `__cse2` and which
     `__cse3`, S1113's own class (main's numbering varies run to run, the head's does not).
   - *K2, the query pairs re-keyed* (no names commit: nothing moved): NameAnswers at the tip twice (A --live, B
     --texts), byte-identical to each other and to the committed names store in all five files, its 33,251 query
     pairs each line as committed; the typed pairs the same 33,251 (33,484 with the cases'). Between the identity
     the re-take was asked over (`b7aaf9065a`'s) and `fdd4493ea0`'s, 60 (t: query, t: model) pairs went and 1 came,
     none with a question-set model: both hold the same 34,474 such pairs.
   - *K3, the typed store* (`d6f4c9288f`): stage J's re-take landed, re-asked at the tip through
     `compat.TypedEditionsLine` twice (A, B --texts), byte-identical to each other and to J3's re-ask: models.tsv
     24,807 keys moved by J1 and 19 LEGEND_ENGINE keys added by J3's front, queries.tsv 636 moved, models.editions.tsv
     49,614 and 38, queries.editions.tsv 1,280; nothing dropped; every moved key attributed (J2's attribution, by
     theme), every added key by the front check that refused its text. Main against the head, where they differ:
     an error-words-only difference or main's refusal or crash, but t::tdsLongRow's 6 keys (the ruled Q3 (c)). Gated on
     its own clean checkout (the guards, //gates:local, //rust/oracles:all_files).
   - *K4, the records* (this entry's commit): this entry, the carried item below struck, the RETIRED_TESTS row
     (with K3's commit).
   - *K5*: the full `//...` once, alone, compared with `port-tools/cmp_baseline.py` against `rust/BASELINE.tsv`.

   **The merge of main at `5947f98e7b` (the owner's rulings 53 and 58 to 62, stage E; 2026-12-16 to 2026-12-20;**
   [`PHASE3_SHIM_DESIGN.md`](PHASE3_SHIM_DESIGN.md) §10**).** main's PRs #166 to #321 past stage D's `2a35b99442`, at
   the pin the owner chose ("Today's main", 2026-12-16): the first weekly merge after stage D's catch-up (ruling 53) and
   the first under rulings 58 to 62 -- main's Java wins every conflict, the port's Java differs from it only by its kept
   error-only hunks (S1157 to S1166 and one row this stage wrote), and the Rust replays main's Java exactly, bugs
   included. The survey is `port-scratch/mainsyncE/` (FINDINGS.md at `db3e5b69c7`, FINDINGS_TAIL.md to `5947f98e7b`),
   its calls C1 to C18 the coordinator's; every measurement and tool is in `port-scratch/mergeE/` (its RESUME.md; each
   helper's in `helpers/<name>/`). The owner's news of 2026-12-20: after this merge the port stops deleting Java and
   moves to overlay modules (`core_rust` on top of `core`); it changes nothing in this stage.

   - *The tools* (E0, 2026-12-16): stage D's tools re-pointed (`mergeE/tools`), and a `t.sh` that runs a Bazel test
     inside `heavy.sh` without taking a second slot (a test run inside `heavy.sh` held a slot it could not give back:
     freed by hand once). C9 first: on Bazel 9.3.3 (main's #199) with rules_rust 0.75.0, `mod deps
     --lockfile_mode=update` and `build --nobuild //rust/... //core:ffi` pass on the merged build files (264 targets
     analysed; the first try failed only on //core:server's two `deploy_manifest_lines`, a merge breaker): no rules_rust
     bump. The label map: one rename, `//tools/python:lock_matches_requirements` ->
     `//tools/python:lock_matches_pyproject` (main's #133; `mainsyncE/tail/fork_guards_tail_label_map.tsv`), confirmed
     by the coordinator (call 3) and by main's own suite at E3. The probe patch re-fit to main
     (`mergeE/e0/probe-v2-on-main-5947f98e7b.patch`, 46 files, 12 of them changed by main, none deleted): NameResolver
     merged three-way onto main's NameUniverse, JdbcStatements fitted by hand (main's `control.watch(st::cancel)` with
     the probe's `SqlTap.sent`); MirJson's overlay re-derived from the merged head (`e0/mainprobe-mirjson-E.diff`).
   - *The merge* (E1, `cf6b8993d8`, parents `4f54d1accb` and `5947f98e7b`; committed 2026-12-16 once the guards were
     measured on it): 49 conflicted paths (13 DU, 1 UD, 35 UU), exactly merge-tree's and the survey's list, resolved by
     class (its message): A, the 13 the port deleted that main changed, kept deleted, main's changes saved for the
     replay (`mergeE/main_changes/`: AnsiSqlRenderer, CarrierStrategies, CorrelatedFiltersAsJoins, MongoDbPipeline,
     OuterJoinResidualsAsMatches, OuterJoinSubqueryFilters, RootNumericTypes, SelectLayers, ConnectionSectionGrammar,
     SelectLayersTest, SqlWriterTest; `docs/build-inventory/generators/G3_dossiers.md` stays deleted, and
     `docs/SERVER_PROGRAM_2026_09_26.md` is main's file restored with its `docs/HISTORY.md` line dropped, the owner's
     word); B, `diagnostics.yml`, main's deletion; C, the 12 dialect shims, the port's; D, ModelNormalizer, main's with
     the port's kept error-only hunk re-fitted around main's lazy universe (its row:
     `docs/register/synthesized-body-unresolved-name-names-its-owner.md`); E, 16 guards, tests and build files (the
     union, or main's with the port's fits, measured on the merged tree); F, 6 docs (AGENTS.md, README.md, GATES.md,
     IN_FLIGHT.md, START_HERE.md as calls C7 and C8; the register split into one file a row, the port's 208 rows
     `docs/register/S<n>.md` with their numbers, S2, S5, S48, S130 and S134 amended in their files, main's S125 and its
     four slug rows taken as they are; the port's 20 GATES "Recent changes" entries and its cut's pointers moved to
     `docs/gates/log/`, 21 files). The residual-diff proof against `5947f98e7b`: the port modifies the same 98 main
     sources the survey listed, adds its 17 and deletes its 98; of the 28 main touched, the 12 shims,
     `native-claims.tsv` (regenerated, unchanged) and 14 Java files whose port hunks equal the port's pre-merge diff
     exactly, and MirJson, the port's plus a 2-line fit: every kept error-only hunk re-fitted, none dropped (main fixed
     none of the crashes). S1002's sentences byte-identical (79 sites before and after; ruling 41). The clean breakers
     fitted: MirJson's ListElements arms in the port's seam form (2 lines, the coordinator's call 1); main's
     `tools/ci/stage.bzl` and `builds.json` named //core:capability_matrix, which the port deleted (RETIRED_TESTS
     2026-11-30), so every //tools/ci genquery failed analysis -- the label removed from both, a breaker **the survey
     missed** (call 5); //core:server's duplicate `deploy_manifest_lines` made one; tools/junit/defs.bzl's second
     `--enable-native-access` removed (C17); TestsHoldSessionsCensusTest's REFEREES loses CarrierDifferentialTest (C12);
     H2KeywordsTest and JudgedInstantTest fitted to the deleted renderer; CompileOnlyTest main's with the port's Rust
     compile rows; the four PR shard maps hold the port's 41 lane tests (34 core, 7 checks) and lose main's 3 the port
     deleted (//core:core_tests_ide, //core:core_tests_lexer, //docs:update_dialect_capability_test), **edited by hand
     with no repack** (`repack.sh` needs main's run times): main's next repack rebalances them (call 4). Measured on the
     merged tree and set, each with its dated note: CoreContractLedgerTest's `TEST_ONLY_DOORS` 254 -> 251
     (`CONTRACT_MEMBERS` 1,395 holds); FixtureWriteCensusTest's `CEILING` 949 -> 931 (main's less the 18 writes of the
     test files the port deleted); `PURE-DIALECT-generics` 18 -> 19; PeRatchets in main's per-file form with nine dated
     notes, `ratchets.tsv` regenerated by `//parser-equivalence:update_ratchets` (4 rows gone with the port's deleted
     lexer and IDE tests, 5 moves below). **The rises, each a ruled port change the coordinator accepted (2026-12-16,
     call 2):** `IdentityGuardrailTest.NAME_AFFIX_TEST` 48 -> 49 (C18: main's own new site,
     `compiler/NameUniverse.java`'s `p.startsWith("::", pkg.length())`, #319 `af5f871383`; 49 by the compatibility
     guard's run, which also reads test-runner's `testplan/VerdictRoutes.java`, 48 by core's; main's pin is 55);
     `OneSeamScoreboardTest`'s `RAW_TOTAL`, `METHOD_TOTAL` and `LAYER_TOTAL` 316, 313 and 253 against main's 314, 311
     and 251 (`RULED_TOTAL` 160 and `COUNTED_TOTAL` 23 main's), with `PURE-DIALECT-generics` 19 against main's 18, as
     carried (ruling 42: EditionRows' two Typer.synth callers, IfChecker#check and TableReferenceChecker#malformed, and
     ExtensionGrammarRefusalsTest's model, error fixes kept by rulings 59 to 61); main's per-file ratchet rows, as
     carried test text (rulings 42 and 59 to 61; shrink_only_check against `5947f98e7b`): `own_corpus.matched`
     PhaseEntriesRefusedInsideARunTest 5 -> 4 and `own_corpus.rejected` ExtensionGrammarRefusalsTest 0 -> 1,
     LegendLiteGapTest 1 -> 2, NormalizerBatch2Test 0 -> 2, RefusalsNotCrashesTest 0 -> 1 (the rejected total 357 ->
     349). Beside them, two shrinks: `TEST_ONLY_DOORS` 251 and the census `CEILING` 931. Built: compile clean;
     //core:ladder_report and its 25 dependents red at the merge commit, every plan holding main's listElements, NULLIF
     or LOG_OUT_OF_DOMAIN, the Rust not yet replayed; each other red with a measured cause, all E2's
     (`mergeE/TEMPORARIES.md`, rows 6, 7 and 9: the lite-model and lite-builtin generated files and the ladder, closed
     in E2).
   - *The replay* (E2, 2026-12-16), each zero-diff against main's Java at `5947f98e7b`, asked of the inputs helper's jar
     snapshot of a throwaway checkout (`mainE`, with the merged head's MirJson):
     - lite-sql and lite-dialect (`c4d6c0ddcb` to `728bac370c`, eight themes; rust/lite-dialect/PARITY.md): the codec's
       `SqlSource.ListElements` (#179), `SqlFn.NULLIF` (#250) and `RaiseKind.LOG_OUT_OF_DOMAIN` (#268), lite-sql's name
       tables 197 -> 198 and 40 -> 41 in main's declaration places; ListElements in the twelve dialects; NULLIF's typing
       pinned; HUGEINT's 39 digits (#197), BigQuery's NULLs below the root (#187), ClickHouse's recursion depth (#247);
       H2's time bucket and maxBy/minBy (#212); RootNumericTypes' one-level look-through (#249); SelectLayers reading
       through a check and laying out a checked top (#289, `d78890f11a`); main's SelectLayersTest's five new cases as
       Rust units (`728bac370c`; three more of its cases changed only their harness, no unit owed); #264 and the
       conditions refactors (#299) need no Rust. main's Java re-answered the frozen inputs (652,090 lines; 2,072 moved,
       every one attributed: #197 1,460, #247 289, #212 287, #249 32, S1113's 4): 0 mismatches on every dialect outside
       `crashes.jsonl`, whose crash pass gives no panic; the inputs helper's arms (3,861 lines) and the dialect helper's
       own 0; main's own suite's dialect calls at `5947f98e7b` (18,248 lines, its 6 JDK crashes aside, `-settings`
       1,686) 0 mismatches, its 2,315 side ops the same through a throwaway probe; the MIR round trip 0 failures.
     - lite-names, lite-model, lite-front and lite-builtin (`2c43a194f7`, `f237473f31`, `77d4230af5`): #191 and #183
       re-land what stage J undid (C2: every rebuild keeps every component, a primitive extension's type variables ride
       it; the two lite-names cases J3 deleted restored); #300's `queryTimeOutInSeconds`, carried as declared and read
       as a bounded int (lite-model's `records.rs` regenerated; lite-front refuses 2147483648 by name, as main's
       ConnectionWireTest asserts); #268's `logAsTheDatabase` declared after `sqrtAsTheDatabase` (`natives.rs`
       regenerated). main's front re-asked byte-identical to the frozen (tokens 52,261, answers 156,935, engine 30,111);
       the head over main's re-asks with 0 differences: model 87,630 asks, builtin 11,279 lines, platform 5,651, names
       (models, stores and duplicates 74,366 each, queries 33,251, calls 15,264), normalizer 74,438 and 72 cases,
       element 74,492 and 126 cases and its boot layer. **ModelBuilder's `viewSpellings` shortcut (#321) settled:** over
       main's models forms the Rust's walk, with no shortcut, answers all 644,251 view probes as main does (3,209 find a
       view, 188 through an include); read: `viewsByDb` has one write, paired with `viewSpellings.addAll` (ModelBuilder
       :488), so the shortcut only skips walks that find nothing.
     - The lead's integration run at `b4202da4fe` (2026-12-16, on AC): 251 tests, 244 pass, the 7 red exactly the
       frozen-oracle differentials E3 re-freezes; every E1 red green, the equality positions pin among them once the
       codec landed (call 7: no message left to capture); the corpus, lean SQL, door parity and PCT H2 lanes 30 of 30.
     - **A gap from before this stage** (stage A): SelectLayersTest's `aColumnOfTheSourceIsCarriedUpToItsReaders`, at
       `2a35b99442` already, has had no Rust twin since stage A retired the Java test (the coordinator's call,
       2026-12-16; carried below).
   - *The re-freeze* (E3, 2026-12-16 to 2026-12-20), the probe's smoke run first (call 6: SMOKEE1 on `mainE`, 2026-12-16
     18:14, 9 of 11 tests pass, the two guard lanes red by the probe's own lines alone, main's checkout pristine after),
     every moved key attributed by measurement, two runs byte-identical each (mir's but for two of S1113's six lines,
     its tie), at the E3 base `b4202da4fe`:
     - names (`fb8d6aee2b`: models 57,677 of 74,366 moved, queries 8,083 of 33,251 answers moved with the pairs
       unchanged, calls 15,254 -> 15,264; #191/#183 45,892, both with #300 9,276, #300 alone 2,509); builtin and
       platform (`9cf7fa7474`: 11,269 -> 11,279 and 5,646 -> 5,651 lines, #268's renumbering); element (`96708e9dfb`:
       74,373 of 74,492 moved, #268's U line alone 50,183, with #191/#183 24,190; boot.txt 574 lines moved,
       boot-normalized.tsv 637); model (`4ee2cdf634`: 11,785 of 87,630, #300 `66f421d677`); normalizer (`c18ab2b3cf`:
       57,650 of 74,438; #191/#183 45,873, both 9,268, #300 2,509); front, error and types confirmed unchanged, the
       front's and types' floors re-measured, unmoved (`b1a2973804`); the browser modules (`d2dc793b76`, PHASE1.md's
       note `7d5c4151d3`; ruling 16: main's own suite's TeaVM build, from the disk cache by that suite's build-event
       digests, PlanJson 61 -> 62, the exports' names unchanged; 124 of the 126 targets that read them pass, the two
       guards incompatible here, //wasm:differential_test 69 of 69); typed (`7e12b95441`: re-taken wholesale on stage
       K's store, models.tsv 33,265 of 74,630, queries.tsv 24,895 of 33,484, the editions 66,533 of 149,260 and 49,787
       of 66,968; by #192/#196's `bodyOf`, #191's rebuilds, #183 and #268; residue 0; main's answers against the head
       differ on the same keys, of the same classes, as at stage K; schema.txt 396 -> 397 lines); mir (`ed28b63756`, the
       floors `f9e0ad3983`, comments `5a72187da5`: 63 files answered again by main's Java, 46 byte-identical; 2,072
       answers moved, each measured at the replay commit that moved it -- `dbb24abbe7` 1,749, `638b763be5` 287,
       `00982eb284` 32 -- and S1113's 4 by no commit, 1,964 distinct statements, the E2 differential's red count; one
       moved answer a JDK crash, `crashes.jsonl` 7,082 -> 7,097 with main's suite's 6 and the dialect arms' 8; main's
       suite at `5947f98e7b` and stage E's arms added; every dialect's floor at all its statements, DuckDb 166,901 to
       MongoDb 27,032, SQLite's 49,146 less S1113's six). The attribution files: `attribution-2026-12-16-stageE.tsv`
       (mir), `attribution-2026-12-20-stageE-<oracle>.tsv` (names, builtin, element, model, normalizer, typed).
     - **The moves over the survey's bounds, not a STOP** (the lead's ruling, accepted by the coordinator 2026-12-16:
       every key measured and attributed; the bounds were the survey's predictions, not pins): names' models 485 over
       54,683, normalizer 1,211 over 53,930, element 181 asks over 24,009 -- stage J's undo rows of
       `ec48897213`/`c38aee9fbc` and of other undone commits that the survey's theme row did not count, and 6 texts
       stage J's front undo added (`5138ffd460`), each measured #191/#183 by the names helper's shadow build -- and
       element's #268 U line, which the survey did not count; each attribution file's header names them.
     - **The held key** (`ts_ewma_forms_test`'s `executionPlan@e::RT`): ClickHouse's statement numbers its raises from
       `rand(1)` where main's Java dialect object counts on from its last render (`rand(2)` on). The coordinator's call
       under ruling 60 (4) (2026-12-16 20:20): fresh names per render, the FFI seam's shape, kept with register row
       S1163 (its dated note, this entry's commit; rust/lite-dialect/SEAM.md §6). Held out of the freeze as a RULED row;
       measured over every held and RULED row, the only one whose head and main answers differ by a dialect counter. The
       test itself passes at the head.
     - Every store under the 10 MB rule but `rust/oracles/mir/suite-8d6bc27c5.jsonl.zst`, still 12.27 MB (12,272,050
       bytes; carried below); the new `suite-5947f98e7b.jsonl.zst` 9.94 MB (9,942,917 bytes, `zstd -19`; 1.04 GB plain,
       151 lines over 1 MB), the sizes for the coordinator (its call (b)).
   - *The identity and plan re-freeze* (`1f8f5cbf1e`): the probe smoke first (2026-12-16 18:14, main at `5947f98e7b`
     with the re-fitted patch: 9 of 11 lanes pass, the 2 guard lanes failing only by the probe's own code), then two
     runs at the head (EA2, EB2) and one of main (MAINE), the door-parity lanes not probed (stage C's reason). Re-frozen
     179,477 keys, 65,958 of them moved (counts 5,931, mir 3,396, E 50,960, T 14,803), each main's answer but 7 T keys
     on S1113's list: PlanJson v62 (#179) VERIFIED by transform on E 50,845 and T 14,803, the other 115 E H2 plans now
     made (#212); every other move named by main's commit (#166, #183, #197, #212, #249, #250, #260, #268, #278, #285)
     or an E2 replay; 2 counts keys (#268) and one parsed model inferred. Dropped 116,377, every one main's too (doors
     91,839, uses 18,779, models 5,703, queries 52, unpaired 4); added 116,857, each answered alike by main; left out
     PCT-LETS 84, the Postgres lanes' 57, conflicted 26, ANON-ID 2 and the one held key above. No frozen plan gains
     `queryTimeOutInSeconds` (`66f421d677`; two temporary-path plans carry it, one run's keys). Every store under 10 MB
     (host 9.17, values 6.67, mir-store 8.34, execution-plans 7.69 MB); archives dated 2026-12-16-stageE. The names and
     typed query pairs re-keyed to it (`191b76a716`): a no-op, measured -- every pair as committed, two runs byte-equal.
   - *The baseline* (`6836e34491`): rust/BASELINE.tsv is main at `5947f98e7b`, 718 targets, 713 passed, 5 skipped as
     incompatible with the platform (stage D's four and main's new //core:ts_ewma_forms_clickhouse_test), none failed --
     //pct:pct_channel_b_lite_postgres_standard, stage D's failure, passes (main holds Postgres's testFloatStdDev rows
     to x86-64, `68b7130945`, S421); one label moved (call 3) and 21 came, none left; the old table kept as
     rust/BASELINE-2a35b99442.tsv.
   - *The gate*: the lead's lanes at the integrated head `47c99a1c51` (2026-12-20, AC): every test of //core,
     //test-runner, //compatibility/..., //tools/deps, //tools/guards, //gates, the update_generated tests, //rust/...,
     //tools/ci, //tools/format and //python's four, 251 of 251 passed (the host-incompatible targets not built, as on
     main), and the corpus, lean-SQL, door-parity, PCT door-parity and adapter lanes and //gates:pct_h2, 30 of 30. The
     coordinator's verify_at run, `cmp_baseline.py --map mainsyncE/tail/fork_guards_tail_label_map.tsv` and
     `ledger_check.sh 5947f98e7b` follow this entry.
   - *Noted*: the RETIRED rows of the stage, 12 at E1 (`cf6b8993d8`), 11 at E2 (`b4202da4fe`) and 12 at E3
     (`e35aa545cf`); one edition row main added, listed for G (ruling 55): `edge/EngineEditionRows.java`'s ENGINE row
     pairing `Pure.AT_MATH_LOG` with `AT_LEGEND_LITE_LOG_AS_THE_DATABASE` (`d672be9de8`, #268), the Rust tables not yet
     written; the typed re-freeze's message says main answers every moved line as the head, where 865 of its models.tsv
     moved lines (1,730 in models.editions.tsv) are keys stage K's head and main already answered differently, their
     classes unchanged (the typed helper's last check; not amended); the stage's runs paused on battery from 2026-12-16
     20:14 to 2026-12-20 13:01 (heavy.sh refused at once, exit 76; the probe helper expunged its output base and handed
     back), and `MAINE-BASE-FREE` was written by the coordinator at 16:08, 30 minutes after main's suite ended, the
     inputs helper blocked on it (the runbook, `port-scratch/WEEKLY_MERGE.md`, has the lessons).

## Carried to the slices not yet begun

Work an earlier slice found and ruled for a later one; each item names the ruling and the register row, and is done
when that slice lands.

- ~~**First after stage J, before any typer stage resumes: the typed store** (the coordinator's answer to stage J's Q1
  (a), 2026-12-12, recorded with ruling 62). `rust/oracles/typed` still holds the store frozen before stage J (the
  typer slice's stage 1d). Stage J re-took it from the branch's Java after J1
  (`port-scratch/stageJ/j2/refreeze/typed`) and re-asked it with J3's front
  (`port-scratch/stageJ/j2/typed/oracle/head3fA`: 19 LEGEND_ENGINE model keys added, the texts main's parser reads),
  and did not land it: it is PENDING until its query pairs are re-keyed to the identity re-frozen at `4e9e3c1e6e`
  (`fdd4493ea0`, whose message says so), then lands as its own commit, every moved key attributed (the J2 attribution:
  `port-scratch/stageJ/j2/HANDBACK_J2.txt`, its typed section). No test reads the store's contents (a `bazel query` of
  its reverse dependencies at `4686801f6a`: only `//rust/oracles:all_files`, the repository-file guards of
  `//tools/guards` and `//gates:local` list its files); the `typed_*` targets of `rust/oracles` wait for the Rust
  typer (lite-spec), and `//compatibility/test-runner:typed_editions_line` is the editions' run, a tool (wording
  corrected 2026-12-12). **The same first work re-probes identity and plan at the tip** (the coordinator's answer to
  stage J's Q2 (a), 2026-12-12): no target reads `rust/oracles/identity` or `rust/oracles/plan`, so stage J's J5
  (moved 0) could not show them moving, and their freeze (`fdd4493ea0`, taken at `4e9e3c1e6e`) predates J3's front; a
  moved key re-freezes with its attribution, its own commit.~~ Done by stage K, 2026-12-16 (the stage K entry above):
  the typed store landed, its query pairs re-keyed with none moved (`d6f4c9288f`); identity and plan re-probed at the
  tip `a4a763ddef`, re-frozen byte for byte as committed (no commit).
- ~~**The normalizer's second batch (E, before F freezes; ruling 37).** In Java and Rust together, each confirmed against
  the pinned engine first (run where it is an outcome), under rulings 34 and 37 (a) -- a fix that moves a frozen answer
  lands with its attributed re-freeze, any behaviour the engine shares left and noted: the ~25 further behaviours the
  normalizer slice listed (its entry above, "Java behaviours that look wrong beyond census ASK 13"); the M2M
  unmapped-class divergence (MN:1235-1241, register row S1395, written by the normalizer batch); and the register rows
  ruled to take the engine's form -- S1382 (a ~groupBy set's Join property mappings navigated inside the grouped select,
  multi-hop included: the emission in E, its lowering's share carried to slice I, the wrong comment fixed), S1384 (each
  direction by its own join, measured first), S1387 (dayOfWeekNumber's week start matched exactly, the engine run on a
  Sunday and a Saturday), S1388's NULL run (the engine asked of a NULL read for a [1] property; an answer that differs an
  engine-sourced fix), S1389 (pAllVersions only for a temporal p), S1390 (the engine's words in strict, the association
  walled in tolerant), S1391 (a real INNER join, measured first); S1386's wrong comment fixed with them. Rows S1381, S1383,
  S1385, S1386 and S1392 are ruled divergences, kept.~~ Done by the normalizer's second batch, 2026-11-15 (the normalizer slice's entry above, "the
  normalizer's second batch"), but for S1382's emission (carried to I), S1388's reader (J) and S1391's INNER join (H),
  below.

- **Lowering (I), with E: S1382** (ruling 37 (c); held by the normalizer's second batch). A ~groupBy set's Join property
  mapping navigated inside the grouped select, multi-hop included, as the engine does -- E's emission and the
  lowering's share together, since lite's relation `groupBy` carries key and aggregate columns only (shown: a `select`
  of the target's column after a join and a groupBy is "unknown column"). Asked of the engine first, executed
  (`port-scratch/normbatch2/engine/cases/g5a/d*`): its own SQL fails on DuckDB ("Binder Error: column \"NAME\" must
  appear in the GROUP BY clause ...") and on H2 by the data; a graphFetch of the property refused at plan. Reach: 12
  asks over 4 texts reach such a property mapping, none multi-hop.
- **The resolver (H), with E: S1391** (ruling 37 (c); not done by the normalizer's second batch). An (INNER) ~filter a
  real INNER JOIN in a subselect, whatever its condition: an INNER marker on the filter chain's join slot in E (Java and
  Rust) and H materializing it. Measured: (INNER) filters 56 asks over 19 texts strict, 83 / 28 tolerant; none whose
  condition reads no column of the chain's terminal (where LEFT plus WHERE would keep a row INNER drops); 3 / 1 refused
  as null-tolerant where the engine plans.
- **The result reader (J): S1388** (ruling 37 (c); run, not fixed, by the normalizer's second batch). A [1] property read
  NULL into a class result or a graphFetch is the engine's error, "Error reading in property 'p'. Property of
  multiplicity [1] can not be null" (", PKs: 2" after it for `P.all()`; run on H2, `g5a/c_null*`); a projection
  returns the null, as lite does; lite returns the null in the other two.
- **The milestoning port, with E: S1399** (the owner's ruling 40, 2026-11-15: a ruled divergence for now). A ModelJoin
  over a temporal self-association refused when the mapping compiles if its lambda's parameter names do not match the
  milestoned association's original property names, in the engine's words ("Self-association ModelJoin requires lambda
  parameter names to match the association property names ('reports' and 'reports'), got 'manager' and 'reports'";
  legend-engine 4.145.0 `HelperMappingBuilder.java`, `resolveOriginalPropertyName`), once lite holds the milestoned
  properties' original names and order; `MappingValidation.requireEngineModelJoin` and lite-normalizer's
  `require_engine_model_join` then stop holding a temporal end. Reach: 9 asks over 3 texts (legend-pure's MJBTSelf).
- ~~**E: a clean-sheet includer's include walk through MappingClosures** (the normalizer's second batch's suite fix,
  `fc8966a9a`; for the owner's review). `MappingNormalizer.cleanSheetEnumerationMappings`' walk (`walkIncludedEnums`,
  `3970872b3`, item 1's MN:539) reaches the legacy surface twice -- `findLegacyMapping` for the included mapping and
  for the package-local include probe -- registered in LegacyReachbackCensusTest's `REGISTER` at 2 (CONSTRUCTION);
  MappingClosures' closures are keyed by a legacy mapping and do not answer for a clean-sheet includer. One include
  walk for both doors takes the register back to MappingClosures' 2 alone, in Java and Rust together.~~ Done by the element
  slice's step 0, `5930cf4db` (the element slice's entry above): the register is MappingClosures' 2 alone, nothing moved.
  *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry above, before this section):
  `3970872b32`, `5930cf4db3`.
- **The resolver (H) and lowering (I).** *A query reading a relational column whose type inference the engine fails is
  refused when it is planned, in the engine's words* (the owner's ruling 35, 2026-11-14, PHASE3_SHIM_DESIGN.md §10;
  register row S1378). legend-engine runs `inferRelationalType` where a query asks it -- at plan generation,
  `getRelationalTypeFromRelationalPropertyMapping` (relationalMappingExecution.pure:205-208, a TDS column's source type,
  :96, :101), as `inferRelationalType(false)`: an operation no rule types answers nothing there, and the column falls
  back to its property's own type (`inferSourceDataType`, :96-102), but three failures refuse the query whatever the
  flag -- a relational `case` with no safe type over its branches asserts `Type inference not supported yet! Dyna
  function: case` (relationalExtension.pure:402-411); an argument no rule types asserts `Type inference not supported
  yet! Dyna function: <name>` (:111-118: the rules read their arguments with `inferRelationalType($rop)`, the flag
  true, :120-123); and a rule's own failure (a `toOne` over no type, an `at()` past the arguments, a match with no arm)
  raises the engine's execution error. It never runs it when the database compiles
  (HelperRelationalBuilder.java:469-517 types no view column). Lite types these columns when the model compiles and
  when it seeds the metamodel, where it keeps no type (ruling 35: lite compiles what the engine compiles); when H and I
  are ported, a query that reads such a column is refused there, in those words, and the frozen answers that move with
  it are re-frozen and attributed then.
- ~~**The typer (G), first, in Java before its oracle freezes.** *A lifted view's columns are checked within a family*
  (the owner's ruling 36, 2026-11-14, PHASE3_SHIM_DESIGN.md §10; register row S1376). `SpecCompiler`'s return
  conformance (the `declares return type ... but body returns ...` refusal) also accepts, for a lifted view's function
  only (the lift's synthesized function, never a user's), a column whose declared type and body type are of one family:
  numbers (Integer, Float, Decimal, Number) or dates (Date, StrictDate, DateTime); a query over the view reads the
  declared type, the engine's; a column whose types are of two families is still refused. Its cases are the names
  batch's 74 one-view models (`port-scratch/namesbatch/cl`, `gen_compile_cases2.py`, `cl.final.out`): the 14 refused
  there by this check compile (`datePart`, `firstDayOfMonth`, `firstDayOfWeek`, `firstDayOfYear`, and `coalesce`, `if`,
  `case`, `max`, `plus`, `minus` over mixed kinds), every other answer unchanged; zero reach in the texts we hold.~~
  Done in Java, the typer's share, `9dba1053a` (2026-11-16; LITE-ONLY): measured over the 74 before and after
  (`port-scratch/ruling36/runs/cl.{base,r36}.out`), the 14 compile and nothing else moves (the 9 refused elsewhere,
  the G census's §8.4, refused as before); reach 0 (no line of the seven oracles' stores, the archived test plans or
  the archived texts holds "declares return type"); the frozen-answer probe at `9dba1053a`
  (`port-scratch/ruling36/runs/R36.out`): all 73,476 frozen keys answered and equal, MOVED 0, ABSENT 0, no re-freeze;
  the full suite at `9dba1053a`: 589 targets, 587 pass, 2 skipped, against rust/BASELINE.tsv moved 0 (new 40, gone 3,
  as at `947978e0b`).
  The G½ share (the plan's column type) ruled (ii) by the owner, 2026-11-16 (ruling 42): only the newly accepted
  columns relabelled with the declared type in TypedViewRelation.of; lands in the typer slice's stage 1. Landed:
  `cc2f4dd41` (the typer slice's stage 1a item 1, register row S1006; its entry above).
  *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry above, before this section):
  `9dba1053a2`, `cc2f4dd41d`.
- **The resolver (H).** *`ConstructedInstances.ARG_FREE` made consistent with the names batch* (found by the names
  batch, 2026-11-14; register row S1378; the names batch's items 2-4, ruling 34). The set of relational functions whose
  type the resolver takes not to depend on their arguments (`resolver/ConstructedInstances.java`, `ARG_FREE`, read at
  the constructed instance's `DynaFunction` arm) still matches a name lower-cased, where the inference now matches it
  exactly (item 3), and still lists `joinstrings`, whose type now reads its first argument's size (item 4), and `like`,
  `position`, `charindex`, `locate`, which no longer have a rule (item 2). Measure its reach, then make it the
  inference's: the exact name, and only the rules whose type reads no argument.
- **The normalizer's follow-up (E, in Java and Rust together, after the port; ruling 30).** ~~Census ASK 13's ten
  behaviours that look wrong, fixed; PARK-26 settled by the engine's answer, asked first; tolerant mode's four wall
  shapes (census ASK 10 (a)-(d)) fixed; the view lift's missing join in lite's words where the engine says `Can't find
  join ...` (S1376).~~ Done by the normalizer batch, 2026-11-15 (the normalizer slice's
  entry above, "the normalizer batch"), each re-freezing `rust/oracles/normalizer` with its moved asks attributed. Left:
  a `{target}` terminal the lift refuses where the engine compiles it (S1376) -- written down, not ported: the engine
  plans no query over such a view, the owner's; the relational spellings the lift emits that G refuses (`like`,
  `charindex`, `locate`, capitals' `COUNT`/`SUM`/`ABS`, `mod` over floats, `md5` over an integer, `sub` over varchars;
  0 texts the oracles hold), measured and proposed per call for the typer's slice (G, with ruling 36;
  `port-scratch/normbatch/item6.md`; ruled by ruling 42 as ASK 17, and HELD by the typer slice's stage 1a for the
  owner: the lowering knows no dialect, and the capitals lifted as ruled plan a wrong value -- its entry above, item 2);
  ~~the register rows S1381-S1392 as the owner rules them~~ ruled (ruling 37), their
  fixes the normalizer's second batch's (above).
- **testplan: the resolution universe's order into a test plan** (the element slice's step 1 (c), 2026-11-15; ruling
  29's first policy, ruling 28). `JudgmentFacts:117` iterates `PureModelContext.resolutionUniverse()`, a `HashSet`, when
  a key slot is declared `Any`, so a test plan's `byClass` order is Java's hash order there. Reach measured: no `byClass`
  of `rust/oracles/plan/test-plans-host.tsv.zst`, its values index or the four archived database-judge plan files holds
  `meta::relational::metamodel::Literal` (prelude.pure:3622, the one `Any`-typed key the platform declares), and the
  three multi-class `byClass` maps there come from `withSubtree`; 8 front-oracle texts declare an `Any`-typed key. The
  Java is unchanged; `lite-element`'s `resolution_universe()` is a declared order (`elementFqns`' kinds in Java's order,
  each name at its first place, then the platform's names not already there, sorted in Java's String order) and F's
  oracle writes it sorted. When testplan is ported: a declared order (the universe sorted, or the index's order) with a register row, the
  Java changed with it, any test plan it moves re-frozen.
- **The resolver (H), with E: S1000** (the element slice's step 0b, 2026-11-15; the owner's ruling 41, 2026-11-16:
  held until H, made engine-exact there). A ModelJoin whose two
  parameters pair with the association's ends one way in each direction (both typed by a type both ends conform to:
  Any, a shared base) is deferred, its association poisoned, where legend-engine answers each direction under its own
  pairing (`$a` the source both ways). Engine-exact needs a predicate per direction: E emitting two functions, the
  binding naming both, and H choosing by direction.
- **The typer slice's stage 1c and its own batches (G, in Java, before the Rust typer; the owner's ruling 44,
  2026-11-17).** ~~Stage 1c: PR #102's split for a view column's arithmetic (S1006, Java and `lite-names` together, the
  names oracle re-frozen with attribution) and the result batch's raw refusal of a cell not its column's carrier
  named; StaticFold's three defects (ASK 3 (b)); typing each subtree once (ASK 2's open half; the seven identity
  tables' counts re-frozen with attribution); the small fixes (ASK 8 (b); ASK 15 (b)-(h); the context reader's
  arity, override and newline; programFacts' raw-body paths measured); ASK 1 (b′); the 24 strict refusals TypedAnswers
  found to be raw exceptions on no list (ruling 29's policy 2); the bug-fix branch's `returnRefusal` shape for
  SpecCompiler's return conformance (java_bugFixes_next `29e43a0fc`, for the next merge of main).~~ Done: the typer
  slice, stage 1c (above), S1006 re-ruled to PR #102's rules entire; StaticFold's string indexOf held (ruling 45, with
  substring, its own batch). Then, each its own
  measured batch with its attributed re-freeze: ~~ASK 5, the engine's automap for a [0..1] receiver in place of
  `trustOne` (main's S5; the lowering that fails the spec corpus's verdicts under it fixed first)~~ Done: the typer
  slice, stage 1d (above), item 3, for a qualified property called with arguments; the zero-argument derived read
  keeps `trustOne` (its automap fails six corpus verdicts in the lowering, measured). **Still carried under ruling 44:
  ASK 5's zero-argument half** (accessProperty's `trustOne`; legend-engine types that read `[0..1]` too, stage 1d's
  item 0, `port-scratch/typer1d/engine5/ask5.out`): the lowering that fails six corpus verdicts under the automap
  fixed first, then the automap, testQualifierWithInThroughJoin's no-guard plan kept. ~~ASK 3's `in` kind check and
  (c)'s narrowing (S2; testPrerouting34's refusal and the corpus failures understood first)~~ Replaced by ruling 56
  (2026-12-09) and done in its form: stage 1d's item 2, at legend-engine's edition alone (LITE and PURE keep main's
  fold rule; (c)'s narrowing dropped). ~~StaticFold's indexOf and substring (ruling 45, 2026-11-17): measured by stage
  1d's item 4 and not landed, a STOP for the owner (`port-scratch/typer1d/ITEM4.md`: folding as the engine does
  contradicts main's fold rule by name at LITE; ruling 45 withdrawn by ruling 48).~~ Ruled (ruling 57, 2026-12-10):
  left as they are, reach measured 0 (`typer1d/ITEM4_OPTIONS.md`); G ports StaticFold's arms as known bugs (S1132).
- **The executor (J): a driver's value its column's type does not carry, refused raw** (found by the typer slice's
  stage 1c, 2026-11-17, executing S1006's view; ruling 29's policy 2; the coordinator, 2026-11-23: carried, the code
  unchanged). A column the model declares INTEGER whose database holds a DOUBLE is refused by `JdbcDecode.refused`
  (core/src/main/java/com/legend/exec/JdbcDecode.java :653-659) with a raw IllegalStateException, "column 'D' is
  declared Integer in slot BIGINT, and the driver's value, a java.lang.Double 1.5, is not of that kind", before the
  result batch's DataError (stage 1c's `a21ef2ee9`) is reached; nothing is written (run on H2 and DuckDB:
  port-scratch/typer1c/research/s1006run/run.out, the T2 table). A named refusal in the batch's words, raised before
  any output, when the executor's layer is ported.
- **The context reader's raw-body paths (CR4.4): an owner question for the re-plan after stage B** (the typer
  slice's stage 1c, measured only; the coordinator, 2026-11-23: not landed). programFacts' raw-body reading
  (Compiler.java :769) choosing a helper call's overload by its arity, as CR4 does for the typed path, is ambiguous by
  arity alone: measured at `5b0646ebc` with the change (the probe CR44F, TypedAnswers), TypedAnswers moved nothing, but
  the corpus's host lanes refuse every body calling a helper whose name several functions of its arity share --
  `join` (relation::join and tds::join) in 2,365 tests, `schema` in 56, `dayOfWeekNumber` in 21: the H2 host lane
  fails 2,507 tests (its roster 274), DuckDB's 2,494 (109), the database judge lanes do not run (10,466 frozen keys
  unanswered) and 4,878 frozen keys' counts move (port-scratch/typer1c/runs/cr44.log, CR44F.*). The question: by
  the call's types, as the typed path, or as now.
  **2026-12-07 (stage C, main at `f9d7c7c530`):** the site is gone from Compiler on both sides: main's ProgramFacts, now
  the test runner's (`testplan.ProgramFacts`, `c013ece326`, `e94ded659f`), reads a body's CSV through the typed reader
  (`ExecutionContext.Reader.csvSetups`, `fb4464092a`); the question is that reader's, asked again on its new site
  before the re-plan; the measurement (`typer1c/runs/cr44.log`) predates stages B and C.
  **2026-12-08 (stage D, read at `a5ef79d907`, not run):** ProgramFacts.of (test-runner/src/main/java/com/legend/
  testplan/ProgramFacts.java :63-65, main's file byte for byte) asks `ExecutionContext.reader()` with its defaults
  (ExecutionContext :263, :283-285, main's whole since D1: no overloads, `f -> List.of()`) for each statement's CSV,
  so that site follows no helper call's body and picks no overload; the readers built with the model's overloads are
  the typer's (`FromChecker` :87, `Overloads` :270), which go through the port's ContextReading :48-73 (`510fa8450f`,
  ruling 44: a helper's overload of the call's arity, several of that arity holding what it reads refused by name;
  main's at `2a35b99442` reads the first body whatever its arity, `fnBody` :47). The owner's question stands, now on
  ContextReading's raw-body reading.
  *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry above, before this section):
  `510fa8450f`, `5b0646ebcc`.
  **2026-12-20 (stage E, read at `e35aa545cf`):** ProgramFacts and ExecutionContext unchanged since `2a35b99442` and
  equal to main's at `5947f98e7b` (ProgramFacts :63-65 asks `ExecutionContext.reader()`, :263, for each statement's
  CSV); ContextReading is main's but for the kept error-words hunk (`described`, ruling 42's ASK 4), and its `fnBody`
  (:47) reads the first overload with a body whatever its arity, main's. The owner's question stands there.
- **The typer (G), in Rust: the grammar level in the typer's context** (the typer slice's stage 1c, 2026-11-23;
  register row S1026, the coordinator's ruling). Java's compiled context carries the grammar level its compile entry
  parsed the model at (`GrammarLevel`, `ModelContext.grammarLevel()`, `b8eb9a3e4`): ReceiverOwnedFunctions refuses a
  model function of a platform form's name at LEGEND_ENGINE and LEGEND_LITE (the engine's model compiler) and types
  the receiver's `_this` function at LEGEND_PLATFORM (legend-pure's resolution by type). The Rust typer needs the
  same level in its context, set by the same compile entries. **2026-11-30 (stage B, the coordinator's
  ratification):** the port's level enum is folded into main's `GrammarLevel` (main's rename `6822db295`), and the
  compiled context carries one fact, `ModelContext.followsTheModelCompiler()`: the Rust typer needs that one fact.
  *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry above, before this section):
  `b8eb9a3e4d`.
- **Lowering (I): ASK 17's three calls the engine plans** (the owner's ruling 43, 2026-11-16; reach 0 texts). A view
  column's `mod` over floats, `md5` over an integer and `minus` over strings, which lite refuses when the lifted
  view's function is typed, planned as legend-engine 4.145.0 plans them per dialect (DuckDB `cast(fmod(F,G) as
  integer)`, H2 `legend_h2_extension_hash_md5(I)`, `V - W`; `port-scratch/typer/research/item2/engine/out`, run).
  `like`, `charindex`, `locate`, `COUNT`, `SUM` and `ABS` keep lite's refusal (ruled).
- ~~**The next merge of main: the rows-sized window frame** (the owner's ruling 43, 2026-11-16, as applied). The port's
  `Frames.bound` :109-112 refuses `rows($n, 0)` (stage 1a, `129154736`); origin/main's `fa9ecbe27` plans it, as the
  engine does, and takes its place at the merge. The interval form's refusal (`intervalBound` :122-129) stays: main
  throws a raw IllegalStateException there.~~ Done at the merge of main at `4dfbb5b76` (`703432751`: main's
  `Frames.bound`, the interval form's refusal kept; RawExceptionRefusalsTest's frame sized by a parameter and the typed
  oracle's frames109 moved, attributed to `fa9ecbe27`).
  *Undone by stage J* (2026-12-12; the owner's rulings 59 and 60; the stage J entry above, before this section): in
  part, their error-only part kept (RESORT section 6's table): `1291547369`. (Wording corrected 2026-12-12, stage J's
  follow-up.)
- **testplan: ASK 15 (i)** (the owner's ruling 44, 2026-11-17). VerdictQueries :63/:652/:735/:741 and
  AssertMessages :123 pick by arity whatever the types (10-20 frozen keys: assertAsPredicate's not/abs and
  lessThanEqual); pinned as Java when testplan is re-expressed, or picked by type then with the plan oracle's
  re-freeze.
  **2026-12-07 (stage C):** main renamed VerdictQueries to `compiler/spec/AssertConditions` (`4ddba31ff4`, step 9's S10;
  the typer's layer, G's: ruling 52); the lines are AssertConditions :68/:657/:740/:746 at `f9d7c7c530` (the same
  code, five lines lower); AssertMessages :123 unmoved.
  **2026-12-08 (stage D, read at `a5ef79d907`):** the stage C line above is not a reading: at `f9d7c7c530` those
  lines are `scalar`'s declaration, a javadoc line and two lines of another method's body, and AssertMessages :123 a
  javadoc line. The picks by arity whatever the types, at `f9d7c7c530`, `2a35b99442` and `a5ef79d907` alike:
  AssertConditions :50 (`assertEqualsOf`, :46, the first two-argument assertEquals), :442 (`instanceOfCondition`,
  :427, the first two-argument instanceOf), :689 (`native1`) and :695 (`native2`), each the first overload of that
  arity, and AssertMessages :119 (`overload`, :118). main moved neither pick in stage D; after the pick, `native2`'s
  `equal` goes through `SpecCompiler.asTheEditionMeans` (renamed from `asThisQueryCompares`) and so does `format`'s
  call now (`0784e1c795`, #148's C10/C11).
  **2026-12-20 (stage E, read at `e35aa545cf`):** the same picks at the same lines, AssertConditions :50, :442, :689 and
  :695 and AssertMessages :119: both files unchanged since `2a35b99442` and equal to main's at `5947f98e7b`.
- **The front: ruling 18's two rules not yet written** (the owner's ruling 47, 2026-11-24; register rows S1088 and
  S1352; carried, not closed in stage A). A lone `\r` inside a quoted Relational name, and a raw line break in
  `~mainTable`'s quoted path, both still accepted at LEGEND_ENGINE where legend-engine 4.145.0's grammar refuses them
  (`RelationalLexerGrammar.g4:63`; measured by stage A's front check,
  `port-scratch/mergeA/helpers/front2/evidence.tsv`). Refused there in the Rust front's words, as ruling 18 does the
  rest, with the front oracle's moved answers re-frozen and attributed and ModelTextInjectionFuzzTest's pins
  re-measured.
- **The oracles' PCT-LETS texts** (stage A's re-freeze, the lead's option (a), accepted by the coordinator
  2026-11-24; `rust/oracles/identity/MANIFEST.tsv`, "THE PCT-LETS RULE"). A PCT channel A expression that prepends
  two or more captured lets writes them in the JVM's identity-hash order (legend-pure's capturedObjects, measured by
  `-XX:hashCode=3`), so a corpus run need not make the same text twice. The identity, plan, typed and names keys of
  that construction are left out by rule (50 frozen and 5 new identity keys; the typed and names oracles' 31 pairs,
  `98129ca4e`, `d58488c7d`; the names oracle's 4 others are core's ObjectIdentityTest literal texts, their order the
  source's, kept). Still frozen: the front oracle's 46 such texts (spec questions at LEGEND_LITE), each answered as
  written, which a re-made question set may not hold again. Re-examined at stage B's re-freeze, or settled by the
  owner's option (b): the PCT adapter (`pct_adapter.pure`) sorting the captured lets. **2026-12-01 (stage B's
  re-freeze):** the counter fixed (a list-valued let was counted alone; `rust/oracles/identity/MANIFEST.tsv`'s dated
  line): the front's texts of that construction 46 -> 53; the names and typed pairs 42 after the re-key (38 by stage
  A's counter: 4 ObjectIdentityTest literal texts, the rest PCT expressions main's new lean_sql_baseline_test and
  cast_case_census_test read from captured files, their 840 identity keys answered alike by main, outside rule (a)).
  A second left-out rule, ANON-ID: two PCT keys whose text holds legend-pure's anonymous id, which changes run to
  run.
- ~~**lite-names: `cargo fmt` and clippy drift** (found at stage A's start head `3b54a4e58`, before the merge; left out
  of the stage's commits, the coordinator's decision). `cargo fmt --check` differs in `relational_type_inference.rs`
  and `tests.rs`; clippy's `question_mark` lint at `relational_type_inference.rs:706`. A formatting commit of its
  own, no behaviour. Still there at stage B's end (2026-12-01).~~ Done at the merge of main at `2a35b99442` (stage D's
  D2, the builtin helper): `5f8824a948` (clippy's `question_mark` in `relational_type_inference.rs`) and `f417b6d086`
  (rustfmt of `relational_type_inference.rs` and `tests.rs`), each its own commit, no behaviour change.
- **The editions (main's `b9c65b0cd`; ruling 45 withdrawn by ruling 48).** A door's edition reaches the typer, the
  planner and the lowering: the Rust typer and lowering slices carry it as main's Java does (lite's doors Pure's
  meaning, no flag; legend-engine's door the engine's SQL through the edition table, H2 and DuckDB, others refused by
  name).
  **2026-12-07 (stage C, main at `f9d7c7c530`):** main's step 8 adds five NamedRule rows the lowering writes and
  legend-engine's table names -- TRIM_AS_GIVEN, FLOAT_TEXT_BY_CAST, FLOAT_TEXT_BY_CAST_OF_A_DOUBLE,
  DATE_TIME_TEXT_BY_CAST, EMPTY_CELL_TEXT_AS_TDS_NULL (edge/EngineTable's rows for `trim/1`, a Float's and a DateTime's
  `toString`, an empty cell; EditionTable's `emptyCellWord`): the Rust lowering slice carries them as main's Java has
  them. The dialects already write their SQL (the cast reason DATABASE_TEXT, the trims: stage C's replay).
  **2026-12-08 (stage D, main at `2a35b99442`; ruling 54):** legend-pure's and legend-engine's edition rows
  (`EngineEditionRows`, `PureEditionRows`: the edge's Java, read by ServiceLoader, which now writes them) meet the
  Rust typer as finished data at boot or otherwise: ruled before G, beside the print doors (below).
  **2026-12-20 (stage E, main at `5947f98e7b`):** ruled by ruling 55 (the edition rows rewritten in Rust); main adds
  one ENGINE row, `edge/EngineEditionRows.java`'s pairing of `Pure.AT_MATH_LOG` with
  `Pure.AT_LEGEND_LITE_LOG_AS_THE_DATABASE` (`d672be9de8`, #268: a log at or below 0 at legend-engine's door is the
  database's answer), for G's tables; `PureEditionRows`, the CrossTypes files and `compiler/spec/edition/` unchanged
  (the survey's diffstat).
- **`#TS` with G (ruling 48).** Its translator (`protocol/ts`, TsIslands) stays Java and moves to Rust with G's
  translators and the `protocol/sql` it is built on (ruling 42's list).
- **The typer (G): records on two of its errors' paths** (stage B's error replay, the lead's call). NO_MATCHING_FUNCTION
  keeps its text without a record (the typer restores a record-less error by its text, `Overloads.restored`), and the
  typed oracle's error lines carry no record (no Rust differential reads them yet): both gain main's record when the
  Rust typer lands, with its differential.
- **ASK 17's review: r36.c73** (stage B's typed re-freeze). The case (one view model) is now refused when it compiles
  at LEGEND_LITE, in main's words, and its two queries' inlined bodies with it; its siblings carry the owner's rulings
  from ASK 17, it has none.
- **lite-front: the type `Dialect` named `GrammarLevel`** (main's rename `6822db295`, carried from stage B by the
  lead's call: a name only, 214 mentions in lite-front, the front oracle's ask keys say "dialect").
- **S1094: an overlay grammar's section in a quoted grammar's payload** (stage B's front replay). The Rust expression
  doors read no registered overlay; only a test grammar is registered, so the product cannot reach it; the front
  oracle leaves out the two `###Toy` payload texts (4 asks). Closed when the Rust doors read overlays.
- **testplan, ported last (stage C, 2026-12-07; ruling 3 holds, ruling 52).** main's TestPlanJson is v43 with a printed
  side (`TestPlan.Side.Printed`, `b188b631eb`, `fc12c4cced`), the edge hook's printed members (`EdgeHearing`), and
  every test body runs its plan read back from its JSON (`412ee94196`): the testplan slice ports them with the rest.
  **2026-12-08 (stage D, main at `2a35b99442`):** TestPlanJson stays v43, its format changed under the same number:
  `facts.equality` added (`f7ea446134` as a boolean `litesEquality`, made the named `equality` by `50d6c541b9`: #148's
  P7 and L3, the body's own equality stated in its plan) and `extensions.byVerdict` removed (`a5542f5b6b`, #148's
  one-seam build 1); the slice ports the format as main has it then. Ruling 4 (the host judge only) against main's
  #158, which makes both judges the default for lite's own tests, is re-ruled at this slice (ruling 54).
  **2026-12-20 (stage E, read at `e35aa545cf`):** TestPlanJson still v43; PlanJson 61 -> 62 (#179's ListElements); the
  plan oracle's re-freeze is stage E's entry's (its identity and plan paragraph).
- **The print doors read typed bodies (ruling 52; stage C, 2026-12-07).** main's edge and compatibility doors
  (compat.UpstreamPrints, edge/PrintedRelations, edge/JsonWalk) inline user calls and build TypedPrinted between the
  typer and the planner; ruling 7's premise no longer holds there. Ruled before G, on G's census: ported with G as
  ruling 42's islands, a typed view at the seam, or a Java typer kept for them.
  **2026-12-08 (stage D; ruling 54):** 1,172 main-source lines name typed nodes at `2a35b99442` (ruling 54's count;
  1,164 at `f9d7c7c530`), and the edge now writes the edition rows (above): both ruled together before G.
  **2026-12-20 (stage E):** ruled by ruling 55 (2026-12-09: ported, timed by switch); the line count not re-measured at
  `5947f98e7b`.
- ~~**The harness style after main's #153 (stage C, 2026-12-07).** main's #153 (after the pin; not merged in stage C,
  ruling 51) deletes main's harness regex translation of legend-engine's H2 text -- what stage C moved to the Rust
  library as the harness style's `raw` (ruling 52). The merge that takes #153 revisits the Rust harness style and
  measures it against main then; nothing was changed for it in stage C.~~ Done at the merge of main at `2a35b99442`
  (stage D; ruling 54, superseding ruling 52's bullet): main's #153 (`85546560c6`) deleted `SqlDialect.raw`,
  HarnessText and RawSqlBoundary, and the Rust harness and upstream styles, `raw_sql.rs`, the seam's `raw` op and its
  eleven arms went with them (`df9cf59580`, D2's dialect theme 9; their 167,365 frozen lines with their four files);
  no Java dialect came back.
- **The typed oracle's MANIFEST: a wording slip (stage D, 2026-12-08; the typed helper's last check,
  `port-scratch/mergeD/helpers/typed/RESUME.md` 14:26).** Its stage D section (`1ac918aec7`) lists under "Typings
  turned refusals" 54 model asks (`0c36af6831`), 12 (`4bd7d5446d`) and 6 (`9926a98494`): of those 72 asks, 69 turned
  from a typing to a refusal and 3 only re-worded an earlier refusal (two of `0c36af6831`'s, one of `4bd7d5446d`'s);
  with testIsPrimitive's ask (is's walled test, S463), 70 typings turned refusals. Every moved ask is attributed (the
  attribution file is exact); the section's wording takes the split at the typed oracle's next re-freeze, with a dated
  line.
  **2026-12-20 (stage E):** that re-freeze (`7e12b95441`) wrote its own section and no such line; still carried, for
  the next.
- **`rust/oracles/mir/suite-8d6bc27c5.jsonl.zst` over the 10 MB rule** (stage D's re-freeze, 2026-12-08: 12,267,744
  bytes; 12.28 MB at stage B, the MANIFEST's SIZES line). Every other mir file is under it. Kept as it is: it holds
  inputs main's suite at `2a35b99442` no longer reaches, and the differential reads it; a split or a smaller form is
  for the stage that next re-freezes it.
  **2026-12-20 (stage E's re-freeze, `ed28b63756`):** 12,272,050 bytes, re-frozen whole (its JDK crash line moved to
  `crashes.jsonl.zst`), not split; the new `suite-5947f98e7b.jsonl.zst` is 9,942,917 bytes (`zstd -19`, under the rule);
  the sizes for the coordinator (its call (b) of 2026-12-16). Still carried.
- **lite-dialect: a Rust twin of SelectLayersTest's `aColumnOfTheSourceIsCarriedUpToItsReaders`** (stage E's dialect
  helper, 2026-12-16; the coordinator's call, a gap from before the stage). The Java case is main's (at `2a35b99442`
  and `5947f98e7b`; at `5947f98e7b` only its harness changed); the port deleted SelectLayersTest with the Java renderer
  at stage A, and no Rust unit pins this case (`port-scratch/mergeE/helpers/dialect/retired_rows.md`, its last row).
  Written as main's test builds it, in `rust/lite-dialect/src/select_levels/tests.rs`, with its own RETIRED row.
