# Rust port — phase 3: the Java that stays, and typed records under the arena (2026-11-09)

**Status: a draft for the owner to rule on (§9). No port code.** It answers `PHASE3_DESIGN.md` question 13 and §1.6 item 3.
Nothing here has been committed.

## 0. Read this first: `main` has moved, and it changes the question

The brief asks what the Java `driver` and `judge` read from a typed tree. This worktree (`8c7de71fc`) sits on `cf73e6ef7`,
`main` as of 2026-11-01. Remote `main` is now **`770acc55e`, 436 commits later**. Two pull requests there did, in Java,
most of what this design was asked to weigh:

- **#83** (merged 2026-11-06): every test body is planned whole and run as one plan; the statement-by-statement walk closed
  for core and PCT.
- **#92** (merged today): the walk deleted, and **the `driver` and `judge` packages deleted**. Planning a test body is
  `testplan`, running one is `testexec`, the records between them `testexecutionplan`. `TestExecution.runProgram` is literally
  `TestRunner.runOpening(TestPlanner.plan(typed, runtimeFqn, options.planning()), ...)`.

The port branch has neither. So `ROADMAP.md`'s "What Java remains: the `driver` and `judge`", ruling 4 on `SystemDatabase`, and
part of the identity oracle frozen at `6475958e0` describe a tree that `main` has left.

**How each side was measured.** HEAD (`8c7de71fc`): a throwaway program over javac's Tree API, every reference resolved by
the compiler (0 errors in core; 38 in `wasm`/`native`, from their absent GraalVM and TeaVM jars). `main` (`770acc55e`): I
was not to touch the shared repository, so I read it through GitHub's API. A tree listing, and file text scanned in memory
by a throwaway script for mentions of moved classes (so **`main`'s numbers are name mentions, not resolved references**; §8).
Its build file `tools/deps/core-layers.txt` gives the exact statements about which library can reach which.

"**Moved**" below means a class phase 3 takes to Rust; "**staying**" a class Java keeps.

## 1. The answer on one page

| | HEAD `8c7de71fc` (javac) | `main` `770acc55e` (name mentions) |
|---|---:|---:|
| Staying production code in `core` that names a moved class (tools: §3.4) | 4,100 references, 47 files | 191 mentions, 15 files |
| Of which reads a typed node, step by step | 2,832 (69%), `driver` 2,582, `testdatagen` 237 | **0** once `setup` moves (one mention, `setup/CsvSeed.java`, a planning-side library) |
| What the runner may compile against | `driver` reaches the whole compiler | **`exec`, `exec_program`, `testexec`, `test_plan`: no moved library, by the build** |
| Lines moved in phase 3 | 140,398 (with `setup`, `testdatagen`) | **160,697** (`testplan` 13,251; `planner` 7,390, was 1,885) |
| Plan formats at the seam | `legend-lite-plan` v19 | v31, and `legend-lite-test-plan` v11 |
| Test methods reading internals | 1,315 of 5,492 (roadmap: 580–770) | not resolved; 130 files, 1,435 `@Test` (HEAD by the same measure: 108, 1,303) |

**Recommendation: port from `main`, and let Java receive plan-shaped answers only.** A *plan-shaped answer* is one call
returning data: a plan as JSON, a type's description, a list of errors. No typed node crosses the FFI. On `main` that is what
already holds in Java: the planning half is the code that walks typed trees, and it moves to Rust with the compiler; the run
half reads data. It answers `PHASE3_DESIGN.md` §1.4's open worry: the arena ruling stands, and no node needs an id for Java.

It also gives phase 3 a checkpoint the roadmap says it does not have: **every test body's plan is data with a JSON form**,
so Rust's plan can be compared with Java's, byte for byte, per question, before any switch.

## 2. Scope

| | Packages | Lines |
|---|---|---|
| Moves, as the roadmap lists | `compiler` (with `element`, `spec`, `spec.typed`), `normalizer`, `resolver`, `lowering`, `plan`, `planner`, `builtin`, `platform`, `lineage`, `validation`, root `Compiler`, `TypedQuery`, `HeldModels`; `PlanJson`'s writer | `main` 145,270 |
| Moves, new on `main` (planning-side by `core-layers.txt`: only planners reach them) | `testplan` 13,251, `setup` 1,106, `testdatagen` 1,070 | 15,427 |
| Stays | `exec` 6,468, `testexec` 6,066, `testexecutionplan` 4,088, `server` 3,860, `test` 1,465, `edge` 224, the doors `Execution`, `TestExecution`, `ExecuteOptions`, the test harnesses, `pct/`, `spec/` | |
| Gone | `probe/Shadow.java` (`probe` is reached by nothing; TRIAGE: "already scheduled for deletion") | |

`protocol/sql`, its `iq` and `cypher` name **no** moved class at HEAD, so the roadmap's open question about a Java copy of the
translator is not affected by this design.

## 3. Part 1, measured at HEAD

### 3.1 Who names a moved class

Excludes `PlanJson`/`MirJson`/`ModelReader` readers (1,011, data formats that stay) and the translators.

| Staying package | Refs | Most named |
|---|---:|---|
| `driver` | 3,438 | `TypedSpec` 834, `TypedNativeCall` 317, `SpecCompiler` 170, `ExprType` 137 |
| `testdatagen` | 277 | `lineage.ScanRelations.Rel`, `TypedSpec` |
| `server` | 159 | `Compiler`, `TypedQuery`, `Type` |
| `judge` | 79 | the `Type` family (69 of them) |
| `probe`, `test`, `setup`, root | 60, 35, 27, 25 | constants; `Compiler`; `ModelContext`; the doors |
| `exec` | 0 | (2 to `PlanJson`) |

### 3.2 What the callers do with them

Citations are `core/src/main/java/com/legend/` at HEAD.

| What the caller does | Refs | Representative | One call returning data? |
|---|---:|---|---|
| Compile, type or ask a query | 83 | `Execution.java:109`, `server/PureV1Api.java:695` | yes |
| Get or read a plan | 181 | `driver/JudgePlans.java:71`, `server/PureV1Api.java:863` | yes |
| Read a type | 575 | `driver/KindClass.java:100`, `driver/AssertVerdicts.java:1524` | yes, as data |
| Read the model | 243 | `driver/PlanAllocations.java:330`, `setup/CsvSeed.java:310` | yes, a named question each |
| Read a platform constant | 183 | `driver/AssertVerdicts.java:413` | yes; Java constants |
| Catch a compiler exception | 3 | `driver/PlanAllocations.java:201` | the error contract |
| **Subtotal** | **1,268** | | |
| Carry a typed node (parameter, local, list) | 875 | `driver/HostJudge.java:805` | no |
| Read a typed node's field | 788 | `driver/ConnectionLets.java:39`, `driver/SqlTextVerdicts.java:798` | no |
| Test a node's kind (`instanceof`, pattern) | 296 | `driver/BodyDriver.java:1499` | no |
| Walk `children()` | 32 | `driver/BodyCompiler.java:196` | no |
| Call a typed-tree helper (`Lets.bound`, the context reader) | 129 | `driver/BodyDriver.java:725` | no |
| Run a phase, or take the compiler off the query | 712 | `driver/BodyCompiler.java:289`, `driver/BodyDriver.java:2094` | no |
| Build a typed node with `new` | **0** | | (they call the compiler's helpers) |
| **Subtotal: truly walks typed nodes** | **2,832** | | |

### 3.3 What the body driver needs from a typed body (HEAD)

Read closely: `Execution.runProgram`, `BodyCompiler` whole, `BodyDriver` to `:1700` and its index beyond.

1. **The statements as typed nodes, to classify each**: effect, generator, let of which kind, frame, staged rows, raw grid,
   assert, value (`BodyCompiler.java:71-176`).
2. **The phases, re-run per statement and per assert side** on sub-trees it holds: inliner, resolver, lowerer, renderer
   (`BodyDriver.prepareValue:343`, `resolver:577`, `engineSql:620`, `BodyCompiler.java:289-292`).
3. **Literal arguments read off native calls** to learn a mapping, a connection, a feature flag (`planToString:718`,
   `toSqlString:508`, `planConnOf:1131`).
4. **New trees**, always through compiler helpers (`StagedRows.boundTo`, `ExecuteChainAssembly.chain`).
5. **Live database answers during planning**. "A verdicts segment is planned only after the effects before it have run: two
   facts are read from the live session at plan time" (`BodyCompiler.java:50-52`); `gridReferee:1369`, `keyReader:2126`,
   `establishContexts:1925`.
6. **The judges read `Type`**, not nodes: 69 of `judge`'s 79.

Item 5 is why, at HEAD, moving the walkers to Rust would not be a simple move: Rust would have to call back into a Java
session in the middle of planning. It is exactly what #83 removed: the probes were deleted one by one ("probe 0"), a raw grid
and a dynamic pivot became keyed plan steps.

### 3.4 The same question on `main`

`TestPlanner.plan` plans "with no session opened and no statement sent", enforced by `base/RunScope`. It reads the typed
tree (`testplan/*`, 30 files). `PlanTypesAreDataTest` walks every type reachable from `ExecutionPlan` and `TestPlan` and
refuses a function, an exception, `Object` or a foreign type: "Guard 1 is at zero". Every plan passes
`TestPlanJson.requireRoundTrip` before it leaves the planner. Build edges, from `main`'s `core-layers.txt`:

```
exec      base cache diagnostics error execution_plan json result sql values
testexec  base diagnostics error exec exec_program execution_plan json result sql test_plan values
test_plan base error execution_plan json sql values
```

The whole of staying production that still names a moved class (all 191 mentions):

| File | Mentions | What it does | The shim needs |
|---|---:|---|---|
| `server/PureV1Api` | 50 | compile, type, `resultType`, `target`, `plan`, `executionPlan`; prints types through `UpstreamRelationType` | §6 |
| `server/CreateClass` | 23 | `compileModel`, `query(...).resultType()`, then reads the columns of a `Type` | a read-only Java `Type` |
| `server/ModelInput`, `ModelChanges`, `DiagramService`, `PureLspServer` | 16 | `compileModel`, `compileErrors` | §6 |
| `test/PureTestRunner`, `ServiceTestRunner` | 23 | `resolveQuery`, `programFacts`, `queryResolved`, `withExecutionOverlay` | §6 |
| `Execution`, `TestExecution`, `ExecuteOptions` | 24 | composes the doors | §6; `PlanningOptions` as JSON |
| `setup/*` | 15 | planning-side | moves |
| `probe/Shadow` | 40 | | deleted |

Outside `core`, the build-time tools name moved classes too: `spec/src/gen` 42 mentions (TRIAGE already retargets those
generators to Rust), `wasm/.../planner/Boundary` 33 (phase 4: TRIAGE, "becomes the C-ABI layer"), `datacube/tools/offer-facts` 25,
`engine-client/tools/typefacts` 12. One walks a typed tree:
`OfferFacts.java:148-151` (HEAD), a loop to find which native a call resolved to. It needs its own small answer or a frozen output.

**One thing on `main` is not data.** `PlanningOptions.edge` is a Java interface called *during* planning
(`testexecutionplan/Edge.java`: `effect(texts, queries)`, `seed(texts)`; each answers records to plan at that step). A Rust
planner should not call back. It can return each such step's ledger texts beside the plan, and the Java door then asks
the edge and sets `extensionsByStep`, which the record already has. The planner reads `options.stores()` too, for a load's
digest; that is data.

### 3.5 Tests

**At HEAD, resolved and followed through helper methods and field initializers.** 5,492 test methods in 511 classes under
`core`, `pct`, `spec`, `parser-equivalence`.

| The deepest thing a test method reaches | Methods |
|---|---:|
| No moved class (through `Execution.run`, `Lean`, or nothing of the compiler) | 3,515 |
| A compiler exception class alone (the shim rethrows it) | 186 |
| The doors alone (`compileModel`, `query`, `plan`, a `ModelContext` held) | 173 |
| Plan records (`QueryPlan`, `QueryParameters`) | 245 |
| A `Type` | 58 |
| **Internals** (191 classes): a phase directly 832, `resolver`/`lowering` 325, `builtin`/`platform` 63, the model's elements 55, typed nodes and nothing deeper 40 | **1,315** |

506 methods in 62 classes name a typed node at some level. **The roadmap's "~580–770 retired" is about half what the code says.**
If the shim keeps nine more `Compiler` doors (§6), retirement falls to 1,151. I could not reconstruct how 580–770 was counted.

**At `main`, by file.** 759 test files, 264 name a moved class; 130 files (1,435 `@Test`) name something deeper than
door, plan or type; 34 files (328 `@Test`) name the typed package, the largest `compiler/spec/TypeCheckerTest` 125 and
`SpecCompilerTest` 62. They are unit tests of Java internals and retire with them.

**The runners, on `main`.**

| Runner | What it calls | Fate |
|---|---|---|
| `Lean.run`, `service`, `established` | `Execution.run(text, ...)`, `Compiler.query(Compiler.compileModel(...))`, `Execution.runOnProjectDatabases` | unchanged |
| PCT channel A, `PctPlanRoute` | `compileModel`, `query`, `executionPlan`, `resultType` | unchanged, over the shim. `ValueBridge` reads `Type` and three `ClassLayouts.SYNTHETIC_*` constants |
| PCT channel B, `ChannelB` | `parseSources`, filters out native declarations in Java, `buildModel(pruned)`, `NameResolver.resolveQuery`, `TestExecution.runProgram` | needs §6 rows 3 and 9 |
| Corpus, `MinimalCorpus` | `parseSources`, `withShapes`, `buildModule`, `withExecutionOverlay`, `resolveQuery`, `hasStatementEffects`, `planBody`, `runBody` | needs §6 rows 3, 4, 9, 10 |

## 4. The options

| | A. Plan-shaped answers; the walkers are Rust | B. Read-only FFI handles to typed nodes | C. A serialized typed snapshot | D. Keep Java's compiler for the test path |
|---|---|---|---|---|
| In one line | `testplan` moves; Java gets `ExecutionPlan`/`TestPlan` JSON | Java keeps `testplan` and walks Rust's nodes through handles | Rust sends the typed body as JSON; Java rebuilds and walks it | Product path switches to Rust; test bodies still planned by Java |
| On `main` this is | what the code already does | a reversal | a reversal | a transition, not an end state |
| Cost here | Port 13,251 + 5,505 (`planner`'s growth) + 1,070 lines (+14%). Most of it is a mechanical port of pattern matches and helper calls | Keep `testplan`. Generated Java views for 128 kinds; a downcall per field; the inliner, resolver and lowerer as node-to-node FFI | Keep 143 typed classes in Java, plus a codec for about 450 fields, both ways, since `testplan` calls the phases with sub-trees | Keeps every line that `testplan` reaches: in effect the whole 145K, until it is ported |
| Arena, query handle | Ideal: no node leaves; a query handle answers about six questions; `'q` erased once (§1.6 item 7) | `'q` escapes into Java objects that Java's type system cannot tie to the handle's life; a use after release aborts the JVM. Every node handle must keep Java `==` | Identity does not survive JSON: `origin`, shared nodes and identity maps need stored ids, which ruling 1 ended | None; two compilers |
| Roadmap's checkpoints | **Adds one**: `TestPlan` and `ExecutionPlan` JSON per question, Rust against Java, byte-exact, before the switch | None | A typed snapshot could be diffed, but it is a new oracle for a thing nobody needs | **Adds one**: the product path green on Rust while the test lanes are still Java's |
| Build order | One new step, §5 | `testplan` not ported; a large FFI surface first | Two codecs first | Two switches |
| Verdict | **Recommended** | No | No | Only as the order of A's two switches |

## 5. The recommendation, and the build order

**Option A, from `main`, with the two switches of D.** The reason is the numbers: on `main`, zero staying production reads a typed
node, and the build keeps it so. Porting the seam work again, or undoing it to leave Java a window on an arena, would both cost
more than the 20,000 lines `testplan` adds.

**The order, replacing `PHASE3_DESIGN.md` §3:**

0. **New. Take `main`.** Base→`main` changed 997 files, base→HEAD 1,777, and only **75 both**. But 27 files the port
   deleted were changed on `main`, 18 of them main sources (17 under `sql/dialect`, and `Lexer.java`), and 40 of `sql/dialect`'s
   71 files changed there: that delta is to be replayed into `lite-dialect` and `lite-front`.
   Then **re-freeze what was measured on the old tree**: `rust/oracles/identity` (its scopes are `Execution.runProgram`
   and `BodyDriver`; both changed), the `MirJson` dumps, `rust/BASELINE.tsv`. `compiler/spec` changed in 69 of 194 files,
   `lowering` 25 of 78, `resolver` 6 of 59, `compiler/element` 6 of 29, `normalizer` 1 of 29.
1. **New. A plan oracle, while Java exists**: for every question in the corpora, Java's `ExecutionPlan` JSON (v31) and
   `TestPlan` JSON (v11), under `rust/oracles/`, with run-specific values masked (`executionTraceID` moved 72 lowering ids in
   the identity runs).
2. As before: `identity`, `Type`, the source tree to `Arc`, records, `ModelIndex`, name resolution, boot, `builtin`.
3. The normalizer, F. 4. `TypedSpec`, the typer, the inliner; **stop and measure**. 5. The resolver, lowering, `plan`, `planner`.
6. **New. `testplan`, `setup`, `testdatagen`** with `TestPlanJson`'s writer. The Rust CLI answers both plan oracles byte for byte.
7. **Switch 1**: the shim's product doors. `Lean.run`, `Execution.run`, `pure/v1` run on Rust; PCT channel B and the corpus
   still planned by Java. A lane flag, never a run-time fallback.
8. **Switch 2**: `TestExecution`'s planning. PCT, channel B, the corpus on Rust. Delete the Java middle; retire about 1,150–1,300
   test methods with ledger rows.

**What would change this.** If the owner keeps the port on the 2026-11-01 tree, A means redoing #83 and #92 in Rust; I would then
choose D and leave `driver` on Java's compiler for the whole of iteration 1. If the plan JSON turns out not to be byte-stable
between runs beyond masking (§8), the oracle of step 1 weakens, though the design does not. If `main`'s planning code keeps
changing at this rate (436 commits in eight days), the port needs a rule for where Java freezes (§9, question 2).

## 6. The shim functions (replacing the roadmap's "about 8")

In `lite_dialect`'s style: UTF-8 strings in, an answer or the `ERR` form out. A handle is an opaque `long`. "Mentions" are on
`main`, production + tests.

| # | Function | In | Out | Java it stands behind (mentions) |
|---|---|---|---|---|
| 1 | `lite_model_compile` | model text | model handle | `Compiler.compileModel(String)` (17 + 371, all overloads) |
| 2 | `lite_model_compile_data` | `PureModelContextData` JSON | model handle | `compileModel(PureModelContextData)`, `ModelInput.Data` |
| 3 | `lite_model_build` | sources JSON, kept (source, element) pairs or null, tolerant flag | model handle, walls JSON | `compileModel(List<ModelSource>)`, `buildModel`, `buildModule` (27 + 15 test). A Java `ParsedModel` that was filtered or assembled is sent as its sources and the pairs kept: the parser's codec runs Rust to Java only, over protocol records |
| 4 | `lite_model_overlay` | model, runtime JSON, connection JSON | model handle | `PureModelContext.withExecutionOverlay` |
| 5 | `lite_model_errors` | text or data JSON | JSON list | `compileErrors` (3 + 15) |
| 6 | `lite_model_all_bodies` | model | JSON map | `compileAllBodies` (test) |
| 7 | `lite_model_target` | model, runtime or null | target JSON | `executesOn` |
| 8 | `lite_model_release` | model | | a `Cleaner` (§7.6) |
| 9 | `lite_names_resolve` | model or null, statements JSON, imports JSON, mode | resolved spec JSON | `resolveQuery`, `resolveNames`, `NameResolver.resolveQuery*` (5 + 11) |
| 10 | `lite_program_facts` | model, resolved JSON | facts JSON | `programFacts`, `hasStatementEffects` |
| 11 | `lite_query_type` | model, text or resolved JSON | query handle | `Compiler.query`, `queryResolved` (28 + 202) |
| 12 | `lite_query_ask` | query, one of `result_type`, `parameters`, `target`, `writes` | JSON | `TypedQuery`'s questions |
| 13 | `lite_query_execution_plan` | query, runtime, features JSON, server version, project flag | plan JSON v31 | `executionPlan`, `projectPlan` (8 + 63) |
| 14 | `lite_query_test_plan` | query, runtime, `PlanningOptions` JSON, ahead flag | test plan JSON v11 or null, ledger texts per step | `TestPlanner.plan`, `planAhead`; the door applies the `Edge` |
| 15 | `lite_query_text_plan` | query, runtime | `QueryPlan` JSON | `TypedQuery.plan` (11 + 78), for `pure/v1` |
| 16 | `lite_query_release` | query | | a `Cleaner` |
| 17 | `lite_live_handles` | | count | the gate of ruling 6 |

Plus, Java-side and data only: a read-only `Type` family built from JSON (13 records; used by `PureV1Api`, `CreateClass`,
`ValueBridge`), thin `Compiler`, `TypedQuery`, `ModelContext` shells over the handles, and the constants tests name.
Rows 2 and 15 can go when `pure/v1` moves in phase 4. **Not shimmed, retired with their tests:** `TypedQuery.body`, `expression`,
`specs`, `lower`, `lowerer`, `resolve`, `withBody`; `Compiler.lowerResolved`; `ModelContext.find*` as used by tests.

## 7. Part 2: typed records under the arena

Measured at HEAD by javac, every instance field and record component. Five of `compiler/spec/typed`'s 100 files changed on
`main`: `TypedTds` gains a list of `Parameter` (two ints and a text), `TypedSerialize` a `boolean`, `FreeVars`, `Literals` and
`TypedSerializeGraph` are the others. No new group appears. **Set B below is pre-`testplan`:** Option A adds `testplan`'s own
per-query records (its `BodyDriver.ExecEnv`, what `HostAsserts` and `JudgePlans` hold while planning). Re-run on the merged tree.

### 7.1 The census

Three sets. **A**: everything reachable as a field from `TypedSpec`'s permitted records, 128 types, 434 fields. **T**: the rest of
the `typed` package, 15 types, 20 fields. **B**: the records in `compiler.spec` and `resolver` that hold a typed node, with what
the brief named (`ClassSource`, `Substitution`'s, `CallInstantiation`), 73 types, 292 fields. No field of any of them is
non-final. Three walker classes (`ContextReading`, `FreeVars`, `Substitution`) are not records and are left out.

| Java field type | A | T | B | All | Arena form |
|---|---:|---:|---:|---:|---|
| Primitive, enum, boxed | 85 | 0 | 19 | 104 | as is; `Integer` that may be null is `Option<i32>` |
| Reference to another node, `Optional` of one | 116 | 2 | 91 | 209 | `&'q T`, `Option<&'q T>`; a sealed root is a `Copy` enum of `&'q Record` |
| `String`, `Optional<String>` | 75 | 5 | 54 | 134 | `&'q str`, `Option<&'q str>` |
| The `Type` family | 86 | 0 | 23 | 109 | §7.3, needs a ruling |
| `List` | 52 | 1 | 27 | 80 | `&'q [T]` (53 nodes, 21 text, 3 integers, 1 column, 1 list of lists, 1 source node) |
| `Map` | 5 | 3 | 50 | 58 | an insertion-ordered slice, §7.2 |
| `Set` | 2 | 4 | 11 | 17 | same; `Set<Feature>` is a bitset |
| `BigDecimal`, `Number` | 5 | 0 | 0 | 5 | §7.2 |
| `Object` | 2 | 1 | 2 | 5 | `Origin`, §1.6 item 5 |
| Model tier (`TypedFunction`) | 2 | 0 | 8 | 10 | `&'q TypedFunction`, into a frozen `OnceLock` cell |
| Source tree, `SourceInfo` | 3 | 0 | 2 | 5 | `&'q` into an `Arc` the query keeps; `SourceInfo` a `Copy` struct |
| SQL tree (`SqlQuery`) | 1 | 0 | 1 | 2 | §7.2 |
| A function value | 0 | 4 | 4 | 8 | not nodes, §7.2 |
| **Total** | **434** | **20** | **292** | **746** | |

### 7.2 The fields that resist, and what to do

**A record needs `Copy` only if it is put in the arena.** Of B's 73, 55 are held by no other tier record: they are what a helper
returns (`NavigateChecker.Parts`, `FlattenOps.BelowSplit`). They can be ordinary Rust structs that borrow `&'q` nodes and own a
`Vec`. Arena-held are A, and the records the ruling names because they are aliased across passes.

| Field | Where (`compiler/spec/typed/` unless shown) | Problem | Proposal |
|---|---|---|---|
| `TypedFrameRef.plan` | `TypedFrameRef.java:28` | an owned `Box` SQL tree in a node | A small **keep pool** on the query context: `cx.keep(tree) -> &'q SqlQuery`; the pool owns and drops it. The same pool holds the `Arc`s below. A few lines in the arena's one `unsafe` module |
| `TypedTableReference.storedTypes` | `TypedTableReference.java:36` | a map of `SqlDdl.ColumnType` (`Plain(Kind)`, `Sized(String, int)`, `Scaled(...)`) | a `Copy` mirror with `&'q str`, or borrow it from the model's table, where the facts come from |
| `TypedCInteger.value` | `TypedCInteger.java:8` | `Number`: `Long` or `BigInteger` (`big()`, `:26`) | `enum IntLit<'q> { Long(i64), Big(&'q str) }` |
| `WindowFrame.Bound.{Preceding,Following}.n` | `WindowFrame.java:19,25` | `Number` | `lite-sql`'s `JavaNumber` (`mir.rs:522`) with text as `&'q str` |
| `TypedCDecimal.value`, `TypedCFloat.exact` | `TypedCDecimal.java:8`, `TypedCFloat.java:11` | `BigDecimal` | `{ negative, digits: &'q str, scale }`, the shape of `lite-front`'s `jtypes::BigDecimal` (`jtypes.rs:87`), with scale-sensitive equality (TRIAGE B2). `lite-sql` holds text (`mir.rs:626`): pick one at the first slice |
| `origin`, `frame` (5) | `TypedUserCall.java:32`, `Evaluation.java:27,105`, `spec/UserCallInliner.java:133` | `Object` | `Origin`, as ruled |
| `query`, `params`, `call`, `predLam`, `pos` (6, one a list) | `TypedCsvCensus.java:23`, `TypedTestDataGen.java:20`, `spec/GroupLambdaAggs.java:54`, `spec/NavigateChecker.java:444`, `TypedNativeCall.java:28`, `TypedUserCall.java:31` | `Arc` source nodes | `&'q`, kept alive by the pool |
| `callee` | `TypedNativeCall.java:27`, `TypedUserCall.java:30` | model tier; but **two sites make a per-query `TypedFunction`** (`spec/SignatureApart.java:67`, `resolver/ObjectReferenceArms.java:69`) | `&'q TypedFunction`; the two through the pool |
| Functions (8) | `ExecutionContext.java:306-312`, `resolver/StackBuilder.java:996-997`, `resolver/StoreResolver.java:3438`, `resolver/Substitution.java:108` | closures | none is a node: a reader, a builder, a scope. Stack values; `&dyn Fn` |
| Identity maps (3) | `resolver/StoreResolver.java:2142`, `resolver/Substitution.java:95,96` | `Map<TypedSpec, _>` | `IdMap`, owned by the resolver; the record borrows it |
| Written after construction | `resolver/StackBuilder.java:273`…`:1278` (`Col.perArm`, `Group.entries`, `Group.keyByRead`, `Embedded.tops`: 14 writes), `resolver/SyntheticHeads.java:574,1080` | mutated through an accessor | builders, never nodes: stack structs |

**Maps are not sorted slices.** The brief suggested one, but Java's are `LinkedHashMap` and order is seen: `ClassSource.bindings`
"declaration order is load-bearing" (`resolver/ClassSource.java:35`), and `TypedTableReference`'s constructor copies into one
(`:41`). The form is `&'q [(K, V)]` in insertion order, with a sorted index of positions beside it when the map is large
(`ClassSource.bindings` holds a class's properties and is looked up per property). Built once from a `Vec`, then frozen. Both are
`Copy`.

### 7.3 The one the ruling does not cover: the `Type` family

109 fields, one on nearly every node (`ExprType`). `Type` lives on **both** tiers: 6 model-tier records hold it (`TypedFunction`,
`TypedParameter`, `Property.Stored`, `Property.Derived`, `TypedClass`, `LayoutMemo`), and about 360 `new Type.*` sites make one, some in
static tables, some per query. `GenericType`, `FunctionType` and `RelationType` hold lists; `ClassLayouts`' memo is keyed by any
`Type` (`compiler/element/ClassLayouts.java:83-87`).

| | (a) Two families | (b) One `Arc` family, nodes hold `&'q Type` | (c) One `Copy` family, `Type<'a>` |
|---|---|---|---|
| Shape | a model `Type` (`Arc`) and a query `Type<'q>` | every `Type` an owned heap value, kept by the pool | `&'a str`, `&'a [Type<'a>]`; model values in a bump arena inside `Model`, query values in the query's |
| Crossing tiers | a conversion at each read | none | none: Rust shortens `&'m Type<'m>` to `&'q Type<'q>` by itself, because the type is covariant in its lifetime |
| Cost | `Type.java` (736 lines) and `PlatformTypes.java` (816) twice | a `malloc` for each per-query type, on the commonest field | one more erasure in the `unsafe` module; and the model's arena grows while queries hold references into it: a `Type` entering `LayoutMemo` on a miss takes a mutex on the bump pointer, over chunks that never move |

**Recommendation: (c).** One definition, no conversion and no refcount. If the owner would rather not have a second erased arena,
(b) is safe and simple, and a slower-but-contained choice.

### 7.4 Plainly: is the arena ruling workable as ruled?

**Yes.** 447 of the 746 fields (primitives, nodes, text; `Copy` as they stand) need nothing but the spelling above. 80 lists and 75
maps and sets are mechanical. What resists is 35 fields and one type family (109 fields), each with a named answer, and no resister
is a node needing to be changed after it is made: **no field of any tier record is non-final**. The ruling needs two additions: the
keep pool (§7.2) and the decision on `Type` (§7.3).

**What would change that.** A typed node that must outlive its query, such as a cross-query memo of typed bodies (today
`SpecCompiler.memo` is per query); Option B, which lets `'q` escape to Java; or a measurement of §1.5 item 5 showing the pool or
map index dominates.

### 7.5 A consequence for the frozen-model ruling

`withExecutionOverlay` (`compiler/element/PureModelContext`, used per test by `ServiceTestRunner` and `MinimalCorpus`) makes a
new context over an old one. `PHASE3_DESIGN.md` §2 has no overlay. It needs one: a `Model` layered on an `Arc<Model>`.

### 7.6 A consequence for handles

Java's `TypedQuery` and `ModelContext` have no `close`, and the tests must stay untouched: about 230 `Compiler.query` sites hold one.
So release is by `java.lang.ref.Cleaner`, at garbage collection; its action posts the release to `on_big_stack`, because the `Arc` tiers drop
recursively and a Cleaner thread has a default stack (ruling 6). Two effects. The gate of ruling 6, "live handles zero at the end",
needs a forced collection first. And native memory is invisible to the JVM's heap sizing, so the shim should count live arena bytes
and request a collection past a threshold, as NIO's direct buffers do. The largest tree in §1.6's sample (340,000 nodes, a model's and
not a query's) at its 200 or so bytes a node would hold about 70 MB until the collector ran.

## 8. What I could not establish

- **`main` is unresolved.** Name mentions, not javac. Against HEAD by both methods: 2,382 mentions against 4,100 references (mentions
  miss a field read off a value). A zero between libraries is the build's and is exact; a count is not. The census should be re-run
  on the merged tree.
- **I built and ran nothing.** Whether `TestPlan` JSON is byte-stable across runs beyond the `executionTraceID`, I did not test. Round
  trip is `main`'s claim (`requireRoundTrip`), and its CI, which I did not re-check.
- **`testplan`, read in part.** I read `TestPlanner`, the door, `Edge`, `PlanningOptions`, the type guard's head. "It opens no session" rests
  on `RunScope`, the build and the pull requests' text, not on reading 13,251 lines.
- **The cost of the merge.** File overlap only. The semantic size of 40 changed dialect files, and how much of the frozen conformance sets
  move, are unknown.
- **The test count** does not follow calls through an overridden helper, and counts a `@TestFactory` as one.
- **`TypedSerializeGraph` and the other changed `typed` files** were compared by their record headers only. `compiler/spec` records changed on
  `main` were not re-censused.
- **`Number`'s real classes** in `TypedCInteger` and `WindowFrame` come from the javadoc and `lite-sql`, not from enumerating every construction.
- **Whether every assembled model fits §6 row 3.** `ChannelB`'s filter and `withShapes` do from reading them (per-section imports come with the
  source); nothing was built, and others were not looked for. There is no Java-to-Rust form of `ParsedModel` today (`ffi/FrontRead`, `FrontRecords`).
- **`testplan`'s own records** are not in §7's census (they join it under Option A).
- **FFI call cost, plan JSON size** on the largest body: not measured.

## 9. Questions for the owner

Each with my recommendation first.

1. **Port phase 3 from `main`: merge `770acc55e` (or later) into the port before G½ and H. Yes.** Alternative: stay on the 2026-11-01 tree
   and keep `driver` and `judge` in Java, which means keeping Java's compiler through iteration 1 (Option D as an end state).
2. **Where Java freezes. Freeze the planning middle on `main` at the merge, by agreement, with a dated list of what may still land; port any later
   change as a delta with its own row.** Alternative: port against a moving `main`, merging every week. Which programs on `main` are still to come
   (`GOALS_OF_RECORD`, the data-in-the-plan slices L2 to L8) I could not weigh; you can.
3. **Plan-shaped answers only, no typed node over the FFI (Option A). Yes.** Alternatives: §4's B or C, for which I see no case on `main`.
4. **`testplan`, `setup` and `testdatagen` move in phase 3 (about 15,400 lines, and `planner`'s growth). Yes.** It takes phase 3 from about 140K
   to about 161K lines. Update the roadmap.
5. **A plan oracle, frozen before Java is deleted: `ExecutionPlan` and `TestPlan` JSON per question, and re-freeze the identity and MIR oracles
   after the merge. Yes.**
6. **Two switches, product path first, by lane flag. Yes.** Alternative: one switch at the end, as the roadmap's "no Java checkpoint" assumes.
7. **The `Edge` hook leaves planning: Rust returns each step's ledger texts, the Java door asks the edge and sets the records. Yes.** Alternative: move
   the compatibility edge's planning half to Rust.
8. **The §6 list of 17 functions replaces the roadmap's "about 8", with `Type` as a small read-only Java family built from JSON. Yes.**
9. **The retirement ledger is about 1,150 to 1,300 test methods, not 580 to 770, and is reviewed as one list before the deletion. Yes.** Alternative: keep
   more doors in the shim for tests alone (each buys back tens of methods, at the cost of a surface with no production caller).
10. **`Type` as one `Copy` family with a lifetime, the model's values in an arena inside `Model` (§7.3 c). Yes.** Alternative: (b).
11. **Add the keep pool to the arena module: `cx.keep`, for `Box` SQL trees and `Arc` source nodes. Yes.** Alternative: put `TypedFrameRef`'s frame in a side table by name.
12. **Only records a node holds, or that are aliased across passes, go in the arena; the rest are ordinary Rust structs that borrow. Yes.** Alternative: every per-query record
    in the arena, which makes the builder records (§7.2) awkward for nothing.
13. **Ruling 4's Java map for `SystemDatabase` falls away.** On `main` it is `exec/SystemDatabase.java`, "keyed by the graph's store key the plan names, never the compiled
    graph". Likewise `PHASE3.md`'s "`judge/InstanceIds` stays Java": no file of that name exists on `main`. **Recorded as withdrawn. Yes.**
14. **`Model` gains an overlay form for `withExecutionOverlay` (§7.5). Yes.** Alternative: rebuild a model per overlay, if measured cheap.
15. **Handles released by `Cleaner`, with a byte threshold and a forced collection before the live-handle gate (§7.6). Yes.** Alternative: add `close` and change the tests.

## 10. Rulings (the owner)

1. **Question 1, 2026-11-09: merge `main` before any porting.** Once the parser work of ruling 18 (PHASE2.md §6) lands, `main` is merged into this
   branch, its dialect and lexer changes are replayed into the Rust crates, the oracles and `rust/BASELINE.tsv` are re-frozen, and phase 3 ports from there.
2. **Question 2, 2026-11-10: the planning middle freezes on `main` at the merge.** From then on it takes only changes on a dated list the owner agrees;
   anything else that lands is ported into Rust as a delta with its own row. The runner, server and test-execution code can keep moving.

**Ruled 2026-11-10, after reviewing what from the test path is worth porting** (questions 3 to 15 of §9, and four the review added):

3. **The test path is this project's alone.** `testplan` and `testexec` exist to prove the compiler against PCT and the corpus; users will not run tests
   through them. Nothing is built for them beyond what those suites need.
4. **The Rust port has the host judge.** The database judge (`DatabaseJudge`, `DatabaseAsserts`, `VerdictBatch`, `VerdictSql`) is not ported at the start: its corpus
   passes and agreement mode stop at the second switch. It is ported later, as its own work, only if it is missed.
5. **SQL-text checks and their appeals are ported as `main` has them** (`SqlTextVerdicts`; the replay and comparison stay in Java).
6. **`testplan` is re-expressed, not transcribed**: written from what each piece must produce and judged by the plan oracle, `TestPlan` JSON byte for byte, and ported
   last. Measurement-only classes (`CanonicalDivergence`, `probe/Shadow`) are not ported.
7. **Questions 3, 4, 7, 8: finished answers only.** No typed node crosses the FFI. §6's 17 functions, a read-only Java `Type` built from JSON, the `Edge` hook out of
   planning; `testplan`, `setup` and `testdatagen` move in phase 3.
8. **Questions 5, 6: the plan oracle, frozen before Java is deleted, with the identity and MIR oracles re-frozen after the merge; two switches by lane flag**, the
   product path first.
9. **Question 10: `Type<'a>`, one `Copy` family with a lifetime**, the model's values in an arena inside `Model` (§7.3 c).
10. **Questions 11, 12: the keep pool is added; only records a node holds, or that passes share, go in the arena.**
11. **Questions 14, 15: handles are released by a `Cleaner`** with a byte threshold and a forced collection before the live-handle gate; **`Model` gains an overlay form.**
12. **Question 9: the retirement ledger, about 1,150 to 1,300 test methods, is reviewed by the owner as one list before any Java is deleted.**
13. **SDLC-lite and Depot-lite stay in Java and out of the port for now** (the owner's question, not §9's). The compiler port does not touch them; what Python's
    local home does without `lite_sdlc_handle` and `lite_depot_handle` is decided at phase 4.
14. **The freeze list is empty** (2026-11-10, ruling 2's list): no line changes `main`'s planning code (the compiler,
    normalizer, resolver, lowering, plan, planner, builtin, testplan) after the merge until its part of the port is done;
    the plan-as-data slices, the timeseries line and the corpus burn-down's compiler fixes wait, or land as an exception
    the owner reviews. The merge point is `main` as it stands when the merge is made (`c4a39e06d` on 2026-11-10).
    **Pinned 2026-11-10: merged at `c4a39e06d`** (`origin/main` as fetched that day, PR #94's merge; the merge commit
    `9c08abbc7`, its replay and re-freeze after it: docs/rust-port/PHASE2.md §4, "The merge of `main` at `c4a39e06d`").
    `main`'s planning code is frozen at that commit for the port.
15. **The Rust port's register rows take S300 to S499** (2026-11-10), beside the other lines' numbering blocks: at the
    merge, the port's S128 to S196 are renumbered into it, with every citation. **Amended 2026-11-16 (the owner's ruling):** S300 to S399 are the port's
    so far; S400 to S999 are left to upstream (its Deephaven line holds S400-S499, its bug-fix branches java_bugFixes*
    hold S500-S599); S1000 and up are the port's (the element slice's first, S1000 to S1004; S1005 the qualified call
    under an import; `docs/SEMANTICS_REGISTER.md`'s numbering note). **Noted 2026-11-30 (stage B of ruling 46, at
    main's `8d6bc27c5`; ruling 48):** main now numbers its own rows up to S436, and S400-S402, S405 and S420-S436 are
    inside the S400-S499 block assigned above to its Deephaven line; main's numbers stay main's (ruling 46), none is a
    port row, and the port's new rows stay S1091 and up (2026-12-01: stage B wrote S1094, S1095, S1097, S1105 and
    S1113; the next new row is S1131, the SEMANTICS_REGISTER's block note).
    **Noted 2026-12-07 (stage C, at main's `f9d7c7c530`; ruling 51):** main's rows now reach S455 (S437-S455 added by
    step 8's parts A and B), all inside the S400-S499 block above; main's numbers stay main's, none collides with a
    port row; stage C wrote no new port row (the next new row is still S1131).
    **Noted 2026-12-08 (stage D, at main's `2a35b99442`; ruling 53):** main's rows now reach S486 (S456-S463,
    S465-S478 and S484-S486 added since `f9d7c7c530`; S464 and S479-S483 not in main's register at the pin), all inside
    the S400-S499 block above; main's numbers stay main's, none collides with a port row; stage D wrote no new port
    row (the next new row is still S1131).
    **Closed 2026-12-16 (stage E, at main's `5947f98e7b`; the owner's answer, "Follow main: slugs"; ruling 63):** main
    split its register into one file a row (`docs/register/`) and names new rows by slug; the port follows. The port's
    208 rows are files there, its numbered rows end at S1166, and every new port row is a slug file, as main's are;
    main's numbers stay main's.
16. **The browser modules are re-frozen from `main`** (2026-11-11): `wasm/planner/` and `sdlc-server/page/` are built by
    TeaVM from pristine `main` at `c4a39e06d` and frozen, so they write `main`'s plan format (v31) and the tab's Output
    into a table works again; the list of inputs where the frozen module and the Rust parser differ is regenerated.
17. **The merge's own choices are ratified** (2026-11-11): own corpus 2,943 to 3,025 (a bigger corpus, not a parity
    change); the dialect oracles re-frozen by asking `main`'s dialects every frozen input again, with 1,065 inputs for arms
    none reached; the guard pins it moved, each a ledger row; `H2Modern`'s inputs re-asked of H2; the five removed docs
    `main` edited stay removed. The two allowlist entries for fields that no longer exist (`EngineStyleH2.frameDepth`,
    `anonDistinctDepth`) are removed.
18. **The plan oracle's host test plans are deduplicated and committed** (2026-11-11): each repeated payload stored once
    by its hash, so that every checkout and CI can hold the Rust `testplan` to Java's plans byte for byte; if the result
    is still large, the owner rules again on the real size. The database judge's plans stay in the archive.
19. **Step 0's own choices on the merged tree are ratified** (2026-11-11): a test plan's key without the dialect; the
    classification of `testplan`'s identity sites, `ObjectSites.nodes` now semantic (b); the second patch,
    `identity-control-tap.patch`; and what is left out (`//core:ladder_report`, the Postgres lanes and temporary-path
    models, `planAhead`, which no lane reaches and which the Rust `testplan` tests on its own).
20. **The flip's cost is won back, measured** (2026-11-11): one shared empty `Arc<[T]>` for every empty list, and short
    lists built straight into `Arc<[T]>`, timed natively before and after, with no answer change.
21. **The crate map** (`PHASE3_CRATES.md`, 2026-11-11): the compiler is three crates, names < element < spec, so that F
    calling G fails to build, the four Java edges against that order rewired in the slices that port them; `door` is
    merged into `builtin`; a Rust crate may reach what its Java layer reaches or less, held exactly against Cargo and
    Bazel. Where the SQL translators (`protocol/sql`, `iq`, `cypher`) go stays open until the typer's slice is planned.
    (Settled by ruling 42, 2026-11-16: all three ported before the switch, the Postgres-SQL one with G.)
22. **Subtyping (`ModelContext.isSubtype`) is held to the live Java in slice 1b**, with the model; no freeze now.
23. **The flip's and slice 1a's own choices are ratified** (2026-11-11): only `ValueSpecification` nodes `Arc`, the rest
    of the records as they were; a map on a node refused by the generator until its shape is decided; the allocator at
    298 lines; a zero-size value one byte, every empty slice the one `&[]`; a lying iterator a panic; Miri not run.
24. **`RENDER` stays a phase** (2026-11-12): Rust's error type carries Java's nine phases as declared, though no code
    raises an error in `RENDER`; AGENTS.md and `docs/architecture/README.md` now say it is declared but never raised.
25. **The ten Java behaviours slice 1b found and ported as-is are fixed now, in Java and Rust together** (2026-11-12),
    each confirmed against its source before it was changed (upstream's pinned sources, the code's own contract, or a
    test), one commit each, the builtin and platform tables re-dumped from Java and Rust held to them; a fix that moved
    any other frozen oracle or a test's answer would have come back to the owner first (`PHASE3.md`, slice 1b's entry).
26. **Slice 1b's own choices are ratified** (2026-11-12): model maps as ordered key-value lists in Java's insertion
    order; no `lite-values` yet; `DecisionProbe` not ported; `ModelAnswers` in core's test tree beside `FrontAnswers`,
    and the tables' dump programs in `rust/oracles/builtin` with their own codec copy; `lite-platform`'s test-only
    dependency on `lite-front`; the families' id maps built on first lookup; the metamodel dump comparing records by
    value; and the 143 classes whose subtyping waits for name resolution.
27. **The names slice's placement, finished by two moves** (2026-11-12, the E/F census's questions 1 and 2):
    `Calls` (the one place a resolved call is built) and `builtCallNames` live in `lite-names`, which removes the
    names-to-spec edge through it; `RelationalTypeInference`, `ViewSignatures`, `StoreCompiler.columnType` and
    `MilestoningStrategy` live in `lite-names` too, so `KnowledgeLayer.columnKind` is D's and the names-to-element edge
    goes (done in the names follow-up, `a7616afa8`). Element code no F caller uses is ported with its first caller's
    slice (question 3: `ClassLayouts`, `EqualityKeys`, `RelationalOpRows`, `Temporal`, `StoreCompiler.declaredType`,
    `ModelContext.isDeclaredSubtype`, the Cypher view); `GraphEdges`' F-time rule is ported with F (question 4). The
    execution overlay (question 5) was already ruled: ruling 11's overlay form.
28. **The names slice** (2026-11-12): its Java behaviours that look wrong are fixed slice 1b's way (ruling 25), after
    the follow-up of ruling 27, the hash order into a test plan left for `testplan`; its six own choices are ratified
    (the records' methods beside their records; one subtyping walk in Java's two shapes, the lattice in `lite-names`;
    the query universe from D's index and the boot layer; a generic with type-variable values refused where Java
    prints a `toString`; `Mutex` memos and a type-keyed derived memo; `NameAnswers` in core's test tree); its
    differential stays in the local gate, tagged `large`.
29. **Three policies for every slice** (2026-11-12, the census's questions 6, 11 and 12): where Java's hash order reaches
    an answer, Rust uses a declared order with a `SEMANTICS_REGISTER` row, and a mangled-name collision is refused by
    name rather than picked; a raw Java exception a user's input can reach is made a proper refusal in Java first, then
    ported; a divergence the code documents without a register row is ported exactly and given a row with the
    engine's answer read from the pinned sources, each row then ruled by the owner.
30. **E and F's fixes** (2026-11-12, questions 7-10, 13, 15), each confirmed against its source, in Java and Rust
    together, any move of a frozen answer back to the owner before it lands: `FunctionCompiler`'s swallow ported as a
    typed `Result` and F's missing multiplicity-bounds check added (parameters, returns, association ends); PARK-1's
    duplicated rule one Rust function; PARK-26 settled by the engine's answer, asked first; tolerant mode's four wall
    shapes ported exactly, then fixed as a follow-up; the ten E/F behaviours that look wrong fixed; the Phase-D
    fallbacks measured over the lanes and deleted where unreached.
31. **E and F's scope** (2026-11-12, questions 14, 16, 17 and the census's §3-4): its DON'T PORT list (about 660 lines:
    test-only entry points, dead code, the probe hook, overridden defaults, the source-text guards over E retired with
    ledger rows) and RE-EXPRESS list (same answers, simpler structure) are ratified; `DynaFnRegistryTest` becomes one
    exhaustive match in Rust; Java's distinct subtype relations are kept (ruling 28); E's `NormalizedModel` and F's
    answers are held to the live Java by differentials and frozen before the slice lands. The census:
    [`EF_CENSUS.md`](EF_CENSUS.md), its evidence in [`ef-census/`](ef-census).
32. **The names fixes the stop condition held back land, re-frozen before E** (2026-11-13; `PHASE3.md`, the names
    slice's entry, "the names fixes"): items 4 and 10's `concat` are re-applied and the plan oracle's moved test plan
    ids re-frozen, each attributed to its item, before the normalizer slice freezes its own oracle. Items 1 and 2 (a
    rebuild keeps every component but its names, and the root door's three span drops, `Compiler.java` 358, 431, 476)
    land after the probe's key for a query with no text stops being the SHA-256 of a Java `toString` and becomes a key
    Rust can compute, the identity and plan oracles re-keyed once with every old key shown to answer as its new one.
    `CallInstantiation.equals.frame` and `.origin` leave the frozen identity oracle (they count identity-hash
    collisions, not planning, as `executionTraceID` was masked) and item 6 lands. A primitive extension's type
    variables are carried and every type variable's declared type is resolved (classes too), matching the engine,
    measured and re-frozen. Item 3: the inputs that write several connections for one store are counted; if none, both
    forms are refused in the engine's words (`HelperRuntimeBuilder.java:197-205`), else the merge stays with a register
    row and the count comes back. Register rows: S1376 and S1378 are fixed to the engine's answers (measured, re-frozen);
    S1377 is accepted as it is (a strict build answers as the engine does).
33. **The names fixes' own choices are ratified** (2026-11-13): item 7's test builds its function type as records rather
    than make `KnowledgeLayerTest.java` a grammar-guard host; Java's `refuseDuplicates` stays until the Java goes, held
    to `lite-names`' by the names oracle's `duplicates.tsv`; the own-corpus ratchet 3025 to 3038.
34. **Standing: a fix confirmed against upstream re-freezes and reports after** (2026-11-13). A fix whose right answer is
    read from legend-engine's or legend-pure's pinned sources (or asked of the engine) lands with a re-freeze of every
    frozen answer it moves, each moved key attributed to its item, and is reported after it lands. A fix whose only
    source is lite's own code or documentation still stops for the owner before it lands.
35. **The names follow-ups' finds: the rules the seeds use, and `case` refused at plan** (2026-11-14; `PHASE3.md`, the
    names slice's entry, "the names follow-ups"; register rows S1376, S1378). Of the 116 relational type-inference rules
    the engine has and lite lacks (legend-engine 4.145.0 `relationalExtension.pure`), the 30 the 8,794 seeded Database
    texts use (39 texts, 917 call sites) are ported before the normalizer slice freezes, each rule's answers checked by
    running the engine's own type-inference tests (or the engine itself), not by reading alone; the other 86, which no
    text we hold uses, are a register row listing them, ported when a text first uses one. A relational `case` with no
    safe type over its branches, and an argument no rule types, keep no type when the model compiles (lite compiles what
    the engine compiles); the engine's assertion, which it makes only when it plans a query reading that column
    (`relationalMappingExecution.pure:205-208`), is matched when the resolver and lowering are ported: lite refuses
    such a query then, in the engine's words.
36. **A lifted view's columns are checked within a family** (2026-11-14; `PHASE3.md`, the names slice's entry, "the
    names batch", item 10; register row S1376). The engine has no Pure body for a view and checks none: it types each
    column by its relational inference alone. Lite lifts each view to a function whose declared columns carry the
    engine's types (`ViewSignatures`), and the typer checks the lifted body against them (`SpecCompiler`'s return
    conformance), so where the engine's type maps to another Pure type than the translated function returns, lite
    refused a view the engine compiles (`datePart` the engine's DATE, a StrictDate, where Pure's returns Date;
    `coalesce` the engine's FLOAT where the body is Number; `plus` the engine's INTEGER, its first argument's, where the
    body is Float). For a lifted view's function only, the check also accepts a column whose declared type and body
    type are of one family -- numbers with numbers (Integer, Float, Decimal, Number), dates with dates (Date,
    StrictDate, DateTime) -- and a query over the view reads the declared type, the engine's; a column whose two types
    are of different families is still refused (a translation's bug). Measured over the names batch's 74 one-view
    models, every one compiled by the pinned engine: the 14 shapes refused (10 since the batch's item 1, 4 before) are
    this rule's; no view column in the texts we hold uses one, so no frozen answer moves. Lite-only, by the owner's
    word; carried to the typer's slice (G), done first there in Java, before its oracle freezes (`PHASE3.md`, "Carried
    to the slices not yet begun").
37. **The normalizer's lite-only fixes, its further behaviours, and its register rows** (2026-11-15; the questions the
    lead asked after the normalizer slice, aa13a72da: may a lite-only fix ruling 30 already ordered land when it moves a
    frozen answer; what of the ~25 further behaviours the slice listed; how is each of rows S1381-S1392 ruled). (a) Ruling
    30's frozen-answer clause: a lite-only fix the owner has already ruled (census ASK 13's ten, tolerant mode's wall
    shapes) that moves a frozen answer LANDS with its attributed re-freeze -- every moved key in every oracle attributed
    to its item by measurement -- and is reported after, as an engine-sourced fix does under ruling 34; a moved key no
    item explains is still a stop. (b) The ~25 further Java behaviours that look wrong (`PHASE3.md`, the normalizer
    slice's entry, "Java behaviours that look wrong beyond census ASK 13", and the M2M unmapped-class divergence,
    MN:1235-1241, register row S1395) are fixed as ASK 13's ten were: each confirmed against the pinned engine (run where
    it is an outcome), fixed in Java and Rust together under rulings 34 and 37 (a), any the engine shares left and noted
    -- a second batch, after the normalizer batch and before slice F freezes its oracle (`PHASE3.md`, "Carried to the
    slices not yet begun"). (c) Rows S1381-S1392, each in `docs/SEMANTICS_REGISTER.md`: S1381 keep lite's (the whole-model
    search; a ruled divergence). S1382 take the engine's form -- the join navigated inside the grouped select, multi-hop
    included (a new emission in E, lowering's share in slice I); fix the wrong comment. S1383 keep lite's first() /
    ANY_VALUE (a ruled divergence). S1384 take the engine's -- each direction by its own join; measured first. S1385 keep
    lite's loud cast (audit 19 F6; a ruled divergence). S1386 keep Pure's meaning on every dialect (empty tokens
    dropped); fix the wrong comment; a ruled divergence on DuckDB if its native split_part keeps empty tokens. S1387 take
    the engine's -- the week start matched exactly ('Sunday' / 'Monday'), refused otherwise in the engine's words, the
    engine run on Sunday and Saturday and its numbering matched. S1388 keep lite's; run the engine on a NULL read for a
    [1] property, and if its answer differs that is an engine-sourced fix. S1389 take the engine's -- pAllVersions only
    for a temporal p, otherwise refused in the engine's words. S1390 the engine's words in strict (naming the set id),
    and in tolerant the association walled rather than anchored on a non-root set's table. S1391 take the engine's -- a
    real INNER join whatever the condition; measured first. S1392 keep lite's precise [1] for key, NOT NULL and aggregate
    columns (a ruled divergence). The fixes of (c) belong to the second batch with (b).
38. **Four normalizer divergences kept** (2026-11-15; the questions the lead asked during the normalizer's second batch,
    its brief's item 5: register rows S1393, S1394, S1376's open part, and the duplicate view column, which had no row).
    All four are ruled divergences: lite keeps its behaviour, no code changes. S1393, an include cycle's refusal: lite's
    words ("mapping include cycle: [w::A, w::B] — a mapping cannot include itself, directly or through its includes"),
    the cycle in declared order, where the engine says "Detected a circular dependency in element prerequisites graph!
    Cycle: ..." in its walk's hash order. S1394, an XStore association's two lines: the batch's rule, equal modulo the
    order of an AND's or an OR's operands -- a lite-only rule; PARK-1 stays parked. A view declaring one column twice:
    refused when the model compiles, as `029a63c12` does, by the 2026-09-22 rule that a view lite cannot build fails the
    strict build, where the engine compiles the model and fails at plan on any query over the view ("Cannot cast a
    collection of size 2 to multiplicity [1]"; 18 answers over 6 texts; register row S1396). A view's `{target}` terminal
    (S1376's open part): refused when the model compiles, as the lift does, where the engine compiles the view and
    crashes with a NullPointerException on every query over it (reach 0). The own-package tier of name resolution (the
    brief's fourth bullet) is not ruled here: runs, reach and a row only, for the owner to rule.

39. **One table named through two databases refused** (2026-11-15; the owner ruled it on java_bugFixes and, at the
    lead's question during the normalizer's second batch, on rust-port too; register row S1390, amended). A Relational
    set with no ~mainTable whose property mappings read [db1]T and [db2]T, both databases defining T, is refused as
    main refuses it, "Inconsistent database definitions for the mapping of class 'C': [db1, db2]", where legend-engine
    4.145.0 compiles it and reads db1's T (one alias by schema and table, HelperRelationalBuilder.java:1172): a ruled
    divergence. `77591e8f2` restores the refusal, superseding that clause of `de0d0be35`; the rest of `de0d0be35` stands
    (the engine's words for a set with no inferable table and for two table names, a tolerant association end on such
    a set withheld). Reach 0 asks of the normalizer oracle. **Re-ruled 2026-11-30 (ruling 48): main's `aa9b01bf9` and
    `8a4d11fae`.**

40. **Four more divergences kept: the own-package tier, a quoted enumeration mapping id, a temporal self-association's
    pairing, a quoted default schema** (2026-11-15; the questions the lead asked on the normalizer's second batch's
    report: register rows S1398, S1397, S1399 and S1376's quoted `"default"` schema). All four are ruled divergences: lite
    keeps its behaviour, no code changes. S1398, the own-package tier: kept exactly as it is -- a simple name resolves
    through the element's own package, a tier below the imports and above the core imports and the prelude, so lite
    compiles a bare same-package name the engine refuses (16 of the 18 kinds asked) and an own-package element shadows
    a core element of its name (`Enum`), where legend-engine 4.145.0 resolves through the section's imports and the meta
    imports only (the tier off moves 492 asks over 184 texts of the normalizer oracle). S1397, an enumeration mapping id
    written quoted: lite's parser strips the quotes at the definition as at a reference, so the id is usable, where the
    engine keeps them and nothing can reference it (the words differ on 18 asks over 6 texts). S1399, a ModelJoin over a
    temporal self-association: lite compiles the model and refuses a query navigating the association, where the engine
    refuses a parameter name not matching the milestoned association's original property names when the mapping
    compiles (9 asks over 3 texts); ruled for now, and carried to the milestoning port, to be made exact when lite holds
    the milestoned properties' original names and order (PHASE3.md, carried items). S1376's quoted `"default"` schema:
    lite folds the quoted spelling into the default schema and compiles, where the engine refuses "Can't find schema
    '\"default\"' in database 'Db'" (reach 0).
41. **The element slice's five divergences kept or held, and a qualified call under an import** (2026-11-16; the
    questions the lead asked on the element slice's report: register rows S1000 to S1004; and S1005, ruled first on
    java_bugFixes, PR #102's review, its row S503, and confirmed here). S1000, a ModelJoin whose two parameters pair
    with the association's ends one way in each direction: the element slice's hold stays -- the association poisoned,
    a query navigating either direction refused at plan, no SQL emitted under the wrong pairing -- and the exact form is
    the resolver's slice's (H): a predicate per direction, the binding naming both, H choosing by the navigated
    direction, as legend-engine 4.145.0 does (`PHASE3.md`, carried items). S1001, a constraint's enforcement level
    through the protocol JSON door: lite's case-insensitive `Warn`, and ERROR for any other level, kept. S1002, the
    integrity pass's refusals: lite's words kept, the verdict and the place the engine's (S1300's precedent). S1003, the
    property-graph edge rule (GE2): lite's check kept, lite-only, where the engine compiles a misdeclared edge class (8
    front-oracle texts refused). S1004, a `[2..1]` parameter, return or association end: ruling 30's check kept,
    lite-only, where the engine compiles three of the four. S1005, a qualified call under a wildcard import
    (`import a::*;` then `b::f()`): lite follows legend-pure, which looks a packaged name up by its absolute path only,
    where legend-engine also prefixes each import (`03b791378` kept). No code changes.

42. **The typer's census, ruled** (2026-11-16; the questions the lead asked on the G census, `port-scratch/gcensus/REPORT.md`
    §6, read at f6a29822e). All as recommended:
    - **ASK 9, the islands.** `#SQL`, `#IQ` and `#Cypher` are all ported before the switch, so no island or lane is lost:
      - the Postgres-SQL translator (`protocol/sql`, 13,978 lines) with G;
      - IQ (`sql/iq`, 27,026) and Cypher (`cypher`, 24,701) as their own slice after it.
      - `#TS` (`protocol/ts`, 5,933, and TsIslands) with G too, on the `protocol/sql` it is built on (ruling 48).

      This settles ruling 21's open placement and the roadmap's "a Java copy stays for them": the census found that the
      `#SQL`/`#IQ` translation calls back into the typer partway through (`SqlIslands:94` → `Typer:218`), which ruling 7's
      FFI cannot do. Reach: 15,661 of the front oracle's 22,151 query texts (IQ 8,368, Cypher 5,085, SQL 2,232) and 7
      Bazel lanes.
    - **ASK 2, the fresh names.** In Java first, `AlphaRename`'s `_nr<N>` and `ColumnHygiene`'s `<made>_<N>` become
      names by place (or reset per expansion), not by the typing count. The frozen rows that hold them are re-frozen with
      attribution: 9 + 11 execution-plan rows, the MIR dumps and the identity store; `_nr` is in none. After that, Rust
      need not reproduce Java's typing count for the names. Whether other observables also follow it, such as the
      identity hit counts and the memo hit rates, is listed and measured with the change (the typer slice's stage 1a),
      and so is whether a Rust typer may type each subtree once.
    - **ASK 18, ruling 36 after G½** (the typer's share landed in `9dba1053a`). `TypedViewRelation.of` relabels only
      the columns ruling 36 newly accepts with the declared type, about 10 lines, so the plan's column type and the
      result type agree. Run: the engine's plan labels every such column `Varchar(1024)`, so there is no engine answer
      to match. Lands in the typer slice's stage 1a.
    - **ASK 4, Java internals in messages.** In Java, before G's oracle freezes, the texts that print a record's
      `toString` or an identity hash are reworded into Pure-level words. Rust reproduces the ~15 simple class names from a
      table.
    - **ASK 17, the view lift's relational spellings.** `normbatch/item6.md`'s proposals are adopted in G's slice (reach
      0):
      - `like`/`charindex`/`locate` become a deferred refusal in the engine's words per dialect;
      - capitals are lifted to the lower-case calls, keeping the spelling;
      - the shims `mod(Number, Number): Integer` and `minus(Any, Any)`;
      - a type-only String assertion for `md5`.
    - **ASKs 6, 7, 10, 11, 13 and 14, ratified:**
      - Java's typed-node equality, hand-written: positions out, `Double.compare`, BigDecimal scale-sensitive, Long never
        equal to BigInteger, maps and sets order-insensitive;
      - G's oracle text drops source positions;
      - lite-spec → lite-sql, with `json.rs`'s reader moved down to lite-sql and `RawSql`'s splitter ported there;
      - the source passes stay in lite-spec;
      - the splice hook lives in lite-planner behind a `Frames` trait, and G½'s oracle runs without it;
      - `RunScope.planning` has no Rust form, retired with ledger rows.
    - **Measured first: ASKs 1, 3, 5, 8, 15, and §10.3's 55 rows.** They are ported as Java answers, under ruling 29,
      each with a row, and brought to the owner with its reach once G's typed oracle exists.

      ASK 12's four silent defaults are refused by name in Java now (invariant 4), in the same batch as ruling 29's
      policy 2 (about 20 raw exceptions a user can reach) and policy 1 (`WriteChecker`'s HashSet order becomes the
      schema's).
    - **The four main-register rows that misdescribe lite** (S2, S5, S127, S129) are sent to the Java bug-fix session,
      to correct on its branch.

43. **The typer slice's stage 1a, ruled** (2026-11-16; the questions the lead asked on stage 1a's report, `b12c55f87`,
    its PHASE3.md entry and register rows S1006-S1011). All as recommended:
    - **ASK 17, the view lift's relational spellings** (stage 1a item 2, held: ruling 42's premise did not hold. The
      engine refuses the capitals on DuckDB too, since item6's `ABS` case files held a lower-case `abs`; and lifting the
      capitals as ruled planned `SUM` under a view's `~groupBy` as `MIN`). Split by the engine's runs
      (`port-scratch/typer/research/item2/engine/out`, run):
      - `like`, `charindex`, `locate`, `COUNT`, `SUM` and `ABS`: lite's refusal is kept, a ruled divergence. Every query
        over such a view is refused, as in the engine, but at compile and in lite's words ("unknown function 'COUNT'"),
        where the engine compiles the model and refuses at plan in each dialect's words (H2 "Couldn't find DynaFunction
        to Postgres model translation for SUM()."; DuckDB "dyna function [SUM] is not registered in ...
        DynaFunctionRegistry").
      - `mod` over floats, `md5` over an integer and `minus` over strings, which the engine plans: carried to the
        lowering slice (I), which knows the target dialect, to plan the engine's SQL (DuckDB `cast(fmod(F,G) as
        integer)`, H2 `legend_h2_extension_hash_md5(I)`, `V - W`). Reach 0 texts.
    - **S1007, the no-match refusal's form.** The call's name is printed as written, as the engine prints it (the full
      path for a call written in full), done in the typer slice's stage 1b before G's oracle froze (`0af0dc04a`). The candidates
      stay in lite's catalog order (the engine's is its handlers' order: for `minus` Integer, Float, Decimal, Number),
      a ruled divergence.
    - **S1008, an execution context's value the reader cannot read statically.** Lite's refusals by name are kept, a
      ruled divergence: lite reads the context without running it, folds what it can, and refuses the rest, where
      the engine evaluates a computed setup text, csv, url or quoteIdentifiers and plans with it.
    - **S1009, the inputs that reached a raw Java exception.** Lite's refusals are kept, ruled divergences: a Database
      declaring a column twice (the engine silently drops the duplicate, which invariant 4 forbids), a DECIMAL scale
      above its precision, a literal collection's field every element leaves empty, a row cell past the row, and
      groupByWithWindowSubset's ids past their lists. The window frame sized by a let or `toOne`: as applied with
      stage 1b's reading and run (`port-scratch/typer1b/RESUME.md`), the ROWS form (`rows($n, 0)`, the port's
      `Frames.bound` :109-112) takes main's answer at the next merge of main, since origin/main's `fa9ecbe27` plans it
      (`Frames.bound` :84-88), as the engine does; the INTERVAL form (`_range($n, DurationUnit.DAYS, 0,
      DurationUnit.DAYS)`, the port's `intervalBound` :122-129) stays refused by name, since origin/main still throws
      a raw IllegalStateException there (:97-103, reached at :101 from OverChecker, run at `4dfbb5b76`).
    - The Java bug-fix branch numbers its own rows for these (java_bugFixes_next, the owner's rulings there): S520 is
      S1004, S521 is S1376, S522 is S1008, S523 is S1009 (less the frame), S524 is S1007.

44. **The typer slice's stage 1b, ruled** (2026-11-17; the questions the lead asked on stage 1b's report, `08ab6f7e3`,
    its measured table `port-scratch/typer1b/TABLE.md`, and register rows S1012-S1061). As recommended, except ASK 5:
    - **S1006, PR #102's rules** (re-ruled 2026-11-17: this bullet first said "PR #102's split", but PR #102's head
      has no split by consumer, and the owner, asked again with that corrected, took its head whole). Lite takes PR
      #102 head `b5a6180d6`'s relational type inference, one rule for a view's columns and the seeded metamodel rows
      alike: `plus`, `minus`, `times` and `sub` the database's promotion over every argument (PR #102's S500, which
      its commit `4993f536a` named S400), `position` INTEGER, `plus` of one argument the engine's widening, `divide`
      DOUBLE; `case` over numeric branches, `max` and `min` promote; `concat` sizes an argument that is not a string
      (`130f44eb9`); an untyped argument leaves `max`, `min`, `case`, `concat`, the four operators and the safe-type
      fold untyped, and a `case` with no common type has none (PR #102's S500 and S501). So `X: plus(T.I, T.F)` is
      Float, ruling 36's relabel does not fire, and the database's 1.5 reads back as Float on H2 and DuckDB (measured:
      under the first-argument rule, lite's result batch failed with a raw IllegalArgumentException after the JSON
      writer had sent `[`). A LITE-ONLY divergence (ruling 37 (a)) under the port's row, which cites PR #102's rows
      and copies none into S400-S999. In Java and `lite-names` together, the names, element, normalizer, typed and
      plan oracles re-frozen with attribution; the result batch's refusal of a cell that is not its column's carrier
      named (ruling 29's policy 2). The typer slice's stage 1c (`a21ef2ee9`, `5b0646ebc`).
    - **ASK 5, a [0..1] receiver (main's S5).** NOT as recommended: the engine's automap (`HelperValueSpecificationBuilder`
      :284-316) replaces `trustOne` in its own Java batch now, before the Rust typer: the lowering that fails the spec
      corpus's verdict lanes under it fixed, the corpus re-judged, and every moved answer (measured in a throwaway
      copy: at least 295 frozen keys, 120 of them answers -- 104 test plans, 16 lowered queries -- and 2,684 keys not
      yet asked) re-frozen with attribution.
    - **ASK 3, StaticFold.** The three fold defects (SF :396's BigInteger, SF :920's inexact float, a string `indexOf`)
      fixed now (no answer moves). The `in` kind check and (c)'s narrowing -- `in`, cross-kind comparisons and an
      inlined user `if` left to the SQL, the computing arms confined to schema positions, as the engine plans them --
      in their own measured batch before the Rust typer, testPrerouting34's refusal and the corpus failures understood
      first, then an attributed re-freeze.
    - **ASK 2's open half, typing each subtree once.** Landed in Java first: the 17 pure repeats reuse the first
      typing (the 5 route-deciding re-typings kept), the seven identity tables' counts re-frozen with attribution
      (counts only: measured, no answer moves). Java and Rust then type each subtree once, and the identity
      differential compares every count.
    - **The small fixes, in Java now:** ASK 8 (b) (a construction built by a second let tracked as its own); ASK 15
      (b) and (h) deleted (dead), (c) the simple name cut at the raw head, (d) the engine's refusal (S1026), (e) a
      user's `my::p::union` no longer rewritten to the TDS union (exact referents), (f) the javadoc, (g) programFacts
      sees a typer-built test-data generator; the context reader's helper overload chosen by arity, a copy's
      `testDataSetupSqls` override refused by name, a setup list joined with newlines; programFacts' raw-body paths
      measured, and brought back if anything moves. ASK 15 (i), testplan's type-blind picks, stays Java until testplan
      is re-expressed.
      As landed (stage 1c, 2026-11-23): (d) holds at the engine's model compiler's grammar levels alone, LEGEND_ENGINE
      and LEGEND_LITE, and at LEGEND_PLATFORM legend-pure's resolution by type takes the call, as legend-pure compiles
      the engine's own Pure (`b8eb9a3e4`, the coordinator's ruling on `4f2e29310`, whose message wrongly said the engine
      refuses a LEGEND_PLATFORM text); the helper overload chosen by arity is not landed, since arity alone is
      ambiguous (`join` in 2,365 corpus tests, `schema` in 56, `dayOfWeekNumber` in 21), and goes back to the owner
      after stage B (PHASE3.md).
    - **ASK 1, overload choice.** Lite's retry loop is kept, a ruled divergence (S1012; legend-pure's loop moved 124
      typed answers and 58 frozen keys and failed 17 targets); (b′) Overloads :398 keeps the stricter error class.
    - **R1-R55 (S1012-S1061) ratified:** each ported as Java under its row, a ruled divergence, revisitable with its
      measured reach; S1026 (R16) as ASK 15 (d) above; R11, R19, R25, R28 and R55 ruled on main's rows S5, S2, S129,
      S127 and the port's S1010.

45. **WITHDRAWN (2026-11-30, ruling 48: main's editions); held until stage B (ruling 46) before that. Pure's string
    `indexOf` and `substring`: Pure's meaning by default, the engine's
    SQL on request** (2026-11-17; the owner's question, measured in `port-scratch/strfns/REPORT.md`: legend-pure's
    natives are Java's String methods, 0-based, `end` exclusive, -1 on a miss, and pass legend-pure's own tests;
    legend-engine 4.145.0's SQL answers `indexOf` 1-based in every dialect, refuses the three-argument `indexOf`, and
    passes Pure's 0-based start and exclusive end to SQL's 1-based start and length for `substring` unless
    `CORRECT_SQL_SUBSTRING_INDEXING` is set, which it is not by default; its own PCT ledgers the failures). Supersedes
    S134 (the owner, 2026-11-05: "kept until upstream adds a flag") and S130's default:
    - **Held (2026-11-23).** The survey of main for ruling 46 found that main's A3 (`ff069d8a8`, `f3553c634`,
      `c35e90888`, after main's `4dfbb5b76`) already rewrote S130 and S134 by door, not by flag: lite's own doors
      answer Pure's meaning, legend-engine's door the engine's SQL. The owner sees main's design beside this ruling at
      stage B and rules again; nothing below is built until then.
    - **`indexOf`** gains lite's own feature flag, ON by default: `indexOf(s, t)` answers Pure's position (-1 on a miss,
      0 for an empty search), and `indexOf(s, t, from)` Pure's from-index meaning. A request that sets the flag off
      gets the engine's SQL: the 1-based answer, and the three-argument form refused as the engine refuses it.
    - **`substring`**: `CORRECT_SQL_SUBSTRING_INDEXING` defaults to ON in lite (the engine's default is off). A request
      that sets it off gets the engine's uncorrected SQL.
    - Both flags are read from the request's execution context, as the substring flag already is, so a user can turn
      either off per request.
    - Lite's own three departures go with the flags: StaticFold's string `indexOf` (it folded `'abc'->indexOf('b')` to
      -1, a one-element collection's answer) gives the value the flag selects; `SubstringClamp` (a start below 1 moved
      to 1 on DuckDB, Postgres, SQLite and others) is gone when the flag is off, so those databases give the engine's
      SQL, and under the flag the out-of-range cases Pure throws on (a negative start, an end past the length, start
      after end) give one documented answer on every dialect, in a register row; the three-argument `indexOf`'s CASE
      (1-based from, 0 for a NULL column) is replaced.
    - Its own batch, in Java and the Rust renderers (`lite-dialect`) together, after the typer slice's stage 1c and
      before the Rust typer: every moved plan, lowering and test plan measured first and re-frozen with attribution;
      the PCT's known failures for `indexOf` and `substring` expected to pass by default. The engine's SQL differs: a
      port row, as PR #102's S500 records the engine's arithmetic. The Java bug-fix branch carries main's S130 and
      S134, so the change goes to main's line through it.

46. **Keeping up with main** (2026-11-23; the read-only survey `port-scratch/mainsync/REPORT.md`: origin/main
    `2942e9838` is 2,439 commits, +275,486/-40,387, past the port's last merge at `c4a39e06d`, in 13 PRs merged 11-13 to
    11-21; 339 of them touch layers the port has already moved to Rust; plan JSON v31 to v60, test plan v11 to v37; a
    trial merge into `c9500b26d` conflicts in 103 paths, and 25 cleanly merged files name classes the port deleted).
    Ruling 14's freeze of main's planning at `c4a39e06d` was the port's own and never announced on main, so main broke
    nothing; it no longer holds. All as recommended:
    - **Merge main now, in two stages**, after the typer slice's stage 1c is verified and pushed, and before the three
      Java batches (ruling 45's flags, ASK 5's automap, ASK 3's narrowing) and the Rust typer: stage A at main's
      `4dfbb5b76` (#95 to #105), then stage B at a pinned tip (#118 onward). Each stage is one merge commit resolved by
      class, the replay of main's changes in the already-ported layers into Rust, and one attributed re-freeze of every
      oracle that moves, as the merge of `c4a39e06d` was (`8191cac19`, `9c08abbc7`, the replay `0d6352c86` to
      `29e30e43c`, `d55a29a96`). The three Java batches are re-measured and re-planned after stage B; ruling 45 is held
      until the owner sees main's A3 (S130 and S134 rewritten by door, not flag) beside it.
    - **Then merge each of main's PRs as it lands**, each a small merge with its replay and attributed re-freeze.
    - **The register:** the port's own rows S300-S399 become S1300-S1399 (S376 is S1376), in a commit of their own
      before stage A, every citation updated; main's numbers stay main's on every merge. The port's new rows stay S1000
      and up, outside S1300-S1399.

47. **Ruling 18 holds against main's F2** (2026-11-24; the owner's answer, "Keep ruling 18", to stage A's first stop;
    `port-scratch/mergeA/helpers/front2/evidence.tsv`). main's Java at `4dfbb5b76` accepts a raw line break inside a
    quoted Relational name at every grammar level, and main's createClass writes such a column (F2, `d00692eee`);
    legend-engine 4.145.0's grammar refuses it (`RelationalLexerGrammar.g4:63`). The Rust front keeps ruling 18's
    refusal at LEGEND_ENGINE (`pmcd` and `document`) and accepts it at LEGEND_LITE and LEGEND_PLATFORM, as main does:
    - Nothing in the Rust front changes and no frozen front answer moves; ModelTextInjectionFuzzTest's
      `WRITTEN_BY_PLACE` at "createClass, the source's column" is what the port measures, 28 -> 24 (`cbc3cee77`).
    - Register row S1088, LITE-ONLY: a difference from main, not from the engine.
    - The two rules of the engine's grammar the stage's check found not yet written -- a lone `\r` inside a quoted
      name, a raw line break in `~mainTable`'s quoted path -- join S1352's list, carried, not closed in stage A
      (PHASE3.md, "Carried to the slices not yet begun").
    - **2026-11-30 (stage B, the coordinator's condition 2):** main's model routes moved to lite/v1 (`LiteV1Api`), which
      compiles at LEGEND_LITE (J21), where this ruling accepts the line break as main does: the fuzz pin's four
      line-break payloads are written again, 24 -> 28 (`c1d079afd`), read back at lite's level; LEGEND_ENGINE still
      refuses them. A direct pin holds the ruling at the doors: the four payloads in a quoted Relational column name are
      refused by name at LEGEND_ENGINE (`pmcd` and `document`) and accepted at LEGEND_LITE and LEGEND_PLATFORM
      (`8a42a84af8`, lite-front's `doors::refusal_tests`). Nothing else of the ruling moved.

48. **Stage B: merging main at `8d6bc27c5`** (2026-11-30; the read-only survey `port-scratch/mainsyncB/REPORT.md`,
    measured at `c04c30ec5` and re-measured at `8d6bc27c5`; each question asked alone; all as recommended):
    - **The pin:** `8d6bc27c5` (#141, the edition program, merged 2026-11-30). #118 to #141 in one merge: 107
      conflicted paths, plan v61 and test plan v42; one Rust replay and one attributed re-freeze, as at stage A.
    - **The edge's spellings:** an "upstream" style in `lite-dialect`, chosen through the seam's spec as
      `engineScanOrder` is. It carries what main's `PureText` changes in a dialect: PurePrintForms with
      PureDateTimePrint first, `floatToText`, SQLite's refusal of decimal arithmetic, MongoDB's date format and H2's
      settings. A differential against main's PureText over PCT channel A, the corpus and pure/v1 holds it. No Java
      dialect comes back. The port's Rust EngineStyle (`engine_style.rs`, the `engine.*` seam ops, `fromEngineText`
      and the three shims) is deleted, as main's A2 deleted the Java printers.
    - **The error catalog:** Rust follows main's. `lite-error` gains ErrorRecord, ErrorCode and CompileKind; D, E and F
      raise records; `lite-sql` carries RaiseText and `lite-dialect` the raise sites (`LG#n`) with their table; the
      FFI's error contract carries the record, its code and operands. The frozen error lines gain the code and its
      values, so every differential checks the record against main's Java. ErrorKind and AssertKind stay Java.
    - **Ruling 39, re-ruled:** main's `aa9b01bf9` (two declared tables give MAIN_TABLE_UNNAMED, one table a database
      includes gives MAIN_TABLE_DATABASES_INCONSISTENT) and `8a4d11fae` (legend-pure's words, the class's simple name,
      at NORMALIZE). S1390 is rewritten to main's. A set with no table keeps the port's refusal by name, under a row,
      where main throws a raw NotImplementedException.
    - **Ruling 45, withdrawn:** main's editions (`b9c65b0cd`). Lite's doors answer Pure's meaning and read no flag;
      legend-engine's door answers the engine's SQL through the edition table (H2 and DuckDB; other databases refused
      by name). No port row.
    - **`#TS`:** its translator (`protocol/ts`, TsIslands) stays Java and moves to Rust with G's translators, with the
      `protocol/sql` it is built on (ruling 42's list).
    - **S127, amended on main (2026-11-27):** taken. Two exact numbers are equal by value, an exact number and a Float
      never, and comparing them where both types are known is a compile error; a literal reads as the other side's
      type where nothing is lost. R28 follows main's row as before; ASK 3's (c) is re-planned on the amended rule
      after stage B.

49. **Ruling 11 holds against main's S20** (2026-11-30; the owner's answer, "Keep ruling 11", to stage B's question sent
    beside B2; `port-scratch/mergeB/helpers/front/reask/supp*`, `proposed_rows.md`). main's Java at `8d6bc27c5` reads a
    float literal through `Double.parseDouble` (S20, `62e87db69`), so at LEGEND_LITE and LEGEND_PLATFORM `1e999`,
    `1.0e999` and `1.5e99999999999` read as `Infinity`, and `1.5e-99999999999` and its kin as `0.0`, where before S20
    lite answered each with a raw `NumberFormatException` -- ruling 11's premise. This is a side effect of S20's IEEE
    ruling, not a decision about overflow. The Rust front keeps ruling 11's refusal, a `ParseException` `float literal
    out of range: '<text>'` at the number's token, at LEGEND_LITE and LEGEND_PLATFORM; what LEGEND_ENGINE reads is
    unchanged (`858ab909bc`):
    - Register row S1095, LITE-ONLY: a difference from main, and from the engine as ruling 11 already ruled; dated
      2026-11-30 lines on S1324 and S1326 (main now accepts them: S20, `62e87db69`; ruling 49 keeps the refusal).
    - Stage B's front re-freeze keeps the port's refusal on these keys, attributed to ruling 49 (48 `ruling49` rows of
      `rust/oracles/front/deliberate-differences.tsv`, `6114d97bb2`); every other front key S20 moved follows main as
      measured.

50. **Ruling 44 (g) holds where it reaches an outcome** (2026-12-01; the owner's answer, "Keep S1089", to stage B's
    question sent beside B2; the style helper's d1 diagnostic, `port-scratch/mergeB/helpers/style/RESUME.md`). main's
    GeneratedTestDataPrintingTest (new since `4dfbb5b76`) runs three timestamp bodies with a test-data generator under
    the BOTH judge on one given session; on the port, S1089 makes the typer-built generator an effect of the body
    (ProgramFacts' StatementEffects), and main's own IsolatedRun refuses a plan with effects on a given session
    (`TestPlan.writes` reads `facts.effects()`; main's ProgramFacts lists test-data generation among a body's effects),
    so the pair is refused by name, `NEEDS_A_SESSION_PER_JUDGE`, where main's Java, seeing no generator, runs both
    plans there. On a Fresh or Declared source both answer:
    - The test fitted (`ed8482f048`): the three bodies on both edge lanes assert IsolatedRun's named refusal, each with a
      dated row of rust/RETIRED_TESTS.md naming this ruling.
    - S1089's reach gains a dated line: from 2026-12-01 an OUTCOME, on a given session under the BOTH judge.
    - Any key of stage B's re-freeze this moves is attributed to ruling 50.

51. **Stage C: one catch-up merge of main at `f9d7c7c530`, then each PR as it lands** (2026-12-02; the owner's answer,
    "One catch-up merge", at stage B's end: `f2bbc8a763` verified and pushed, cmp moved 0, ledger 189 ok). While stage
    B ran, main merged five PRs past its pin `8d6bc27c5`: #142 (the edition program's step 8, part A), #144 (step 9),
    #145, #143 (step 8, part B, round 1) and #146 (the relational corpus's speed and planning fixes) -- 337 commits,
    851 files, 46 paths conflicting with the port when asked. They are taken in one merge, as stage B took #118 to
    #141: one Rust replay and one re-freeze, each moved key attributed to its PR by measurement. Ruling 46's third
    step, a merge per PR as it lands, applies from the next PR after `f9d7c7c530`.
    **Merged 2026-12-02 to 2026-12-07:** `a2b202be20`, its replay and re-freeze after it (docs/rust-port/PHASE3.md, "The
    merge of main at `f9d7c7c530`"); main's #148 and #150 to #153, merged after the pin, are the next merges'.

52. **Stage C's questions** (2026-12-02; the read-only survey `port-scratch/mainsyncC/FINDINGS.md` at `f9d7c7c530`,
    its §5; two owner answers, each asked alone, both as recommended, and three calls under the rulings standing):
    - **Main's shrink-only pins (the owner):** a rise of one of main's shrink-only counts
      (`tools/guards/shrink_only.py`'s 49 pins, CoreContractLedgerTest, CoreTestsReachNoTestMachineryTest's
      `STILL_REACHED`, the DoorParity ledgers) that a ruled port change causes lands with a dated note naming its
      ruling, and the merge's report lists each one; any other rise stops the merge for the owner. Rulings 34 and 37
      (a) do the same for frozen answers.
    - **Ruling 3 holds until main ships a user-test door (the owner).** main's #144 (step 9) makes asserts a product
      feature and the test runner (`test-runner/`) "a product feature above the core that runs every Pure test (users'
      own, PCT, the corpus)", leaving the user-test door "its own ruling"; none ships. testplan's slice keeps its
      scope and comes last. main's AssertConditions (renamed from VerdictQueries, `4ddba31ff4`) is the typer's layer,
      G's. If main ships a user-test door, the question comes back.
    - **The upstream style follows main's PureText (ruling 48, the coordinator):** main kept two of the style's hooks
      (SQLite's decimal arithmetic, H2's settings) and deleted the print forms, `floatToText`, MongoDB's date format
      and DuckDB's scan order (`27896bd5f9`, `3a77e88968`, `6c6fd266b4`, `b014747715`, S446); the Rust hooks and the
      seam's `engineScanOrder` go with them, with rows. `raw`, moved by main into the test harness's HarnessText over
      subclasses of the DuckDb and Postgres dialects (`ce78537498`), stays Rust: a harness style chosen through the
      seam by name, HarnessText fitted to ask RustDialects for it. The shims stay final; no Java dialect comes back.
    - **ProgramFacts in the test runner (the coordinator):** main moved it to `test-runner/` (`c013ece326`,
      `e94ded659f`) and its guard keeps core tests from reaching the runner. The typed oracle's facts line (`K`) is
      written by a `//test-runner` target, so it stays frozen and compared; ContextReadingRefusalsTest reads the CSV
      through `ExecutionContext.reader()` in core. No guard rises.
    - **The print doors read typed bodies (carried, the coordinator):** main's edge and compatibility doors inline
      user calls and build `TypedPrinted` nodes between the typer and the planner (UpstreamPrints, PrintedRelations,
      JsonWalk: 1,164 main-source lines naming typed nodes at `f9d7c7c530`, 938 at `8d6bc27c5`). Ruling 7's premise,
      "on `main`, zero staying production reads a typed node", no longer holds there. Nothing moves at stage C (G is
      Java); how the print doors meet the Rust typer -- ported with G as ruling 42's islands are, a typed view at the
      seam, or a Java typer kept for them -- is ruled before G, on G's census of them.

53. **Stage D: one catch-up merge of main at `2a35b99442`, then a catch-up merge each week** (2026-12-07; the owner's
    answer, "Catch up now, then weekly", at stage C's end: `c6a5acf406` verified and pushed, cmp moved 0, ledger 196
    ok). While stage C ran, main merged thirteen PRs past its pin `f9d7c7c530`: #148 (the one-edition program's first
    landing), #150 (lean SQL on DuckDB), #151 (honest verdicts, step 1), #152 (piece 2A, which re-pins
    `//spec:door_parity_corpus_h2`), #153 (step 2B: a test's raw setup SQL written by each database's own dialect, the
    harness's regex translation deleted), #155 to #160, #161 (PlanStyle deleted) and #162 (goal 1's last fallbacks
    refused by name) -- 1,083 files changed, 376 of them main's product sources, and 54 paths conflicting with the
    port when asked at `c6a5acf406`. They are taken in one merge, as stages B and C took theirs, after a read-only
    survey whose questions are asked one at a time. Ruling 51's merge per PR as it lands is replaced: from then on,
    one catch-up merge a week of whatever main has landed, each run as stage C was (one Rust replay, one re-freeze
    with every moved key attributed, the full suite against main's baseline before a push).
    **Merged 2026-12-07 to 2026-12-08:** `6656ce87ac`, its replay and re-freeze after it (docs/rust-port/PHASE3.md, "The
    merge of main at `2a35b99442`"); main's #166 and #167, merged after the pin (to `b9bc974688`), and #154 when it
    lands are the first weekly merge's.
    **Merged 2026-12-16 to 2026-12-20 (the first weekly merge, stage E, pinned at main's `5947f98e7b`, #321; ruling
    63):** `cf6b8993d8`, its replay and re-freeze after it (docs/rust-port/PHASE3.md, "The merge of main at
    `5947f98e7b`"); main's #322 and whatever lands after the pin are the next merge's.

54. **Stage D's questions** (2026-12-07; the read-only survey `port-scratch/mainsyncD/FINDINGS.md` at `2a35b99442`,
    its §5; three owner answers, each asked alone, all as recommended, and four calls under the rulings standing):
    - **The upstream style is deleted; H2's settings are connection data (the owner, amending ruling 48):** main's
      #148 makes SQLite refuse decimal arithmetic in the product (`0c36af6831`) and hands H2 its settings as a list
      (`326f0c051a`, `8909439f07`, `92e780ce1f`); #161 deletes PlanStyle and carries them as `model.ConnectionData`
      (`PRODUCT_SESSION_SETTINGS`, and the edge's `PureText.ENGINE_CONNECTION_DATA`), so every door plans with the
      product's dialect (`HookRulingTest.everyDoorPlansWithTheProductsDialect`). Of the 140,037 upstream answers with
      a product twin, 48 differed (H2's settings 1, SQLite's product refusal 47). The Rust upstream style
      (`upstream.rs`, the seam's style option) goes; the H2 shim takes main's settings list and constructor, and the
      port takes main's PureText and Databases. No Java dialect comes back.
    - **main's exact pins follow ruling 52's standing rule (the owner):** OneEditionFinishLine, DoorInputsRegistry and
      EditionReads (each with its system twin), #156's OneSeamScoreboard, #157's PlannerQuestions and #159's ledgers
      say no count moves up without the owner's word. A rise a ruled port change causes (the Rust seam under the
      owner's FFI-shim direction: `legend.lite.library`, RustParserProvider) lands with a dated note naming its ruling
      and is listed in the merge's report; any other rise stops the merge.
    - **S1008's quoteIdentifiers clause lapses (the owner, amending ruling 42 ASK 12):** main's #148 build 3
      (`4bd7d5446d`) deletes the flag from ExecutionContext with the connection's name, instance, store and
      PlanConnection; no planning path reads it on main. The port takes main's ExecutionContext and ContextReading,
      retires ContextReadingAtTheEdgeTest with a RETIRED row and notes S1008; its let-chase refusal stands.
    - **The harness style and `raw` go (the coordinator, superseding ruling 52's bullet):** main's #153 (`85546560c6`)
      deletes `SqlDialect.raw`, HarnessText and RawSqlBoundary: a test's setup SQL is read by `testplan.ForeignSql`
      and SetupTextReader and written by each database's own dialect. The Rust `raw_sql.rs`, the seam op, its eleven
      arms and `RustDialect.raw` are deleted with rows, as ruling 48 had the port follow main's text.
    - **The mir re-freeze (the coordinator, as stages B and C did):** the 167,365 raw-op lines are deleted with the
      seam op, in one commit; the upstream lines are re-keyed to the product dialect with main's engine connection
      data and the harness lines to the product, keeping their twinless keys; every moved line is attributed.
    - **Snowflake's bare-name fold is replayed as main has it (the coordinator; Java is the spec):** `00acc72472`,
      `76895f7d6a`, `e6d1ca8eec`, though main marks it awaiting the Snowflake lanes; a later fix comes with the weekly
      merge (ruling 53).
    - **ArchitectureTest's dialect-package rule names `ffi.RustDialect` (the coordinator):** main's
      `noDialectIsExtendedOutsideItsPackage` (#153) gets one named exception with a dated note: the Rust library's
      dialect, made only by RustDialectProvider and held only by `sql.dialect`'s shims, as ArchitectureTest already
      excludes it elsewhere.
    - **Carried, ruled later:** legend-pure's and legend-engine's edition rows (`EngineEditionRows`,
      `PureEditionRows`, edge Java read by ServiceLoader) meet the Rust typer as finished data at boot or otherwise,
      ruled before G beside the print doors (1,172 main-source lines naming typed nodes at `2a35b99442`; the edge now
      writes them); ruling 4 (the host judge only) against main's #158, which makes both judges the default for lite's
      tests, is re-ruled at testplan's slice.

55. **G's two carried questions: the print doors are ported, timed by switch, and the edition rows rewritten in Rust
    by hand** (2026-12-09; the read-only survey `port-scratch/gsurvey/FINDINGS.md` at main `2a35b99442` and the port
    `e49c97615a`, with the coordinator's checks in `gsurvey/COORDINATOR_CHECKS.md`; two owner answers, each asked
    alone, and the coordinator's calls under the rulings standing):
    - **The print doors are ported, timed by switch (the owner, closing ruling 52's carried item, extending ruling 42,
      keeping ruling 7):** main's edge and compatibility code reads and rewrites typed nodes between the typer and the
      planner: 1,172 lines in 30 files at `2a35b99442`, building 19 typed classes at 84 sites, rewriting at 41 and
      calling back into the typer about 91 times. Java does not reach it through a typed view at the seam. With G,
      before switch 1, pure/v1's lift goes to Rust as ruling 42's islands did: PrintedRelations' typed half,
      PrintTail's typed reads, PureCrossTypes and EngineCrossTypes (4 edge files, 1,538 Java lines), and
      HarnessDoor.underTheRuntime's rewrite (about 20 lines), so that PCT channel A runs on Rust at switch 1 as §5's
      step 7 says. Java's callers call a lifted variant of the query function and get back the query and a plain-data
      print descriptor (`PrintedRelations.Lifted`'s Form and PrintTail steps; the coordinator read that the staying
      callers only pass the relation to a runner, PureV1Routes :280, :340). These four files are the one exception to
      PHASE3_CRATES' "edge: not ported". With testplan (step 6, live at switch 2), the 16 test-only compatibility
      files (6,304 lines) and the 5 edge files only test doors reach (571 lines) are re-expressed in Rust under ruling
      5's terms, judged by the plan oracle's 18,413 `prints` rows. Until switch 2 they run on Java's typer.
    - **The edition rows are rewritten in Rust by hand (the owner; ruling 48 kept):** legend-engine's and legend-
      pure's rows (`edge/EngineEditionRows`, `edge/PureEditionRows`: about 117 constant keyed rows, every function
      they name already in lite-builtin, 136 of 136) become Rust tables written by hand beside lite-builtin. The owner
      chose this over a file generated from Java and over a hand-over at start-up. The cross-type rule's code (171
      lines) is ported with G, in the print doors' switch-1 half. The edge keeps its Java rows while it is Java,
      because its tests read them. A row change on main is re-ported by hand at the weekly merge: 3 in the two days
      after #148, and open #163 changes them again. The coordinator adds a differential comparing the Rust tables with
      Java's `EditionRules.installedRows()`, so the two copies cannot drift unseen.
    - **Before G's Rust code (the coordinator):** the typed oracle gains asks at the ENGINE and PURE editions and is
      re-frozen with attribution. TypedAnswers types at LITE only, so today nothing frozen judges a Rust typer at the
      editions except the plan oracle's 810 ENGINE and 4,980 PURE keys. ASK 5 and ASK 3 (c) stay ruling 44's Java
      batches before the Rust typer: main has not overtaken ASK 5, because `trustOne` is unchanged at 37 sites from
      `f9d7c7c530` to `d8c749b7e1`. If #163 (the placement pass, `edition/EditionPass`) lands first, the survey's
      census, `spec_calls` and `edition_rows` are re-run before G starts.

56. **ASK 3 (c) at legend-engine's edition only** (2026-12-09; amending ruling 44; typer stage 1d's item 0,
    `port-scratch/typer1d/ITEM0.md`; the owner's answer, asked alone, as recommended):
    - **What ruling 44 said, and what main has done since.** Ruling 44's ASK 3 (c) left `in`, a constant string `+`
      and a user `if` in value positions to the database, as legend-engine plans them (main's S2). It predates main's
      editions (#148). Its cross-kind part (c2) is main's answer now -- at ENGINE the database's comparison as written
      (EngineEditionRows :32-42, EngineCrossTypes), at PURE never equal (PureEditionRows :29-39), at LITE a compile
      error (S127 as amended, ruling 48) -- and is dropped. Its folds (c1, c4) contradict main's later fold rule at
      LITE (2026-11-26, LiteralUnroll.java :450-467, docs/records/edition-design-v3-2026-11-25.md §4: string, boolean,
      enum and whole-number constants fold at every edition).
    - **The owner's answer.** At the ENGINE edition only, as one legend-engine edition row, `in`, a constant string
      `+` and a user `if` in value positions are left to SQL as the engine plans them, except in the bodies the
      engine's preeval normalizes (NormalizeRequired; S2's correction). LITE and PURE keep main's fold rule.
    - **As landed** (typer stage 1d, `fd62502341`, ENGINE-SOURCED; the row `EditionRows.writtenValuesAreTheDatabases`;
      register S2 corrected, S1131 new): an `in` over written values and a literal `if` of the program's own function,
      in a row's value, are SQL's at ENGINE. A constant string `+` needed nothing: it was already `concat` in a row's
      value at every edition. The lead's narrowings, ratified by the coordinator: an `in` in a filter's predicate
      stays folded at every edition (run: legend-engine 4.145.0 does not plan it there, it throws); only the program's
      own code (not the prelude's functions nor the platform's Pure); an `if` whose branch calls a function being
      inlined keeps its fold (a recursion the unroll walks by its taken branch). Equality and `contains` over written
      values are untouched, and their fold at ENGINE is S1131's residue. Measured first against the typed oracle's new
      ENGINE store and the plan oracle: 8 ENGINE typed query asks and 54 identity and plan keys moved, every one at
      the compatibility door, none at LITE or PURE; re-frozen with attribution (`d792fbe951`). It is offered to main
      through the bug-fix session, and under ruling 55 it is ported by hand into the Rust edition tables at G.
    - **The coordinator's reading, not the owner's:** ruling 44's `in` kind check goes with (c). Where the row applies
      the `in` is SQL's; elsewhere -- LITE, PURE, and at ENGINE a filter's predicate and a NormalizeRequired body --
      main's inFold and its own kind check hold (LiteralUnroll's spelledAlike: a mixed list folds, other kinds never
      equal).

57. **StaticFold's string `indexOf` and `substring` left as they are, ported at G as known bugs** (2026-12-10; typer
    stage 1d's item 4, `port-scratch/typer1d/ITEM4.md` and `ITEM4_OPTIONS.md`; the owner's two answers, asked one at a
    time: "Leave it for now" for `indexOf`, over the recommended fix of the value alone, and "Leave it too" for
    `substring`, as recommended):
    - **What was measured.** A constant `'abc'->indexOf('b')` that lite computes itself -- in a column name, or in a
      body the engine's preeval normalizes -- gives -1, not 1, at every edition: StaticFold's INDEX_OF arm reads a
      String receiver as a one-element list (main's arm is the same). A constant `substring` in a column name is
      refused raw ("no overload of 'col' matches"; legend-engine 4.145.0 names the column `cbc`), and at ENGINE in a
      NormalizeRequired body lite sends SQL giving 'abc' where legend-engine computes 'bc'. A census over the typed
      run at every edition and the full probe at `47ef6d0638` (I4C, I4C2) found nothing any fix would move (the
      corpus's own LITE host pass, a build action the census cannot see, covered by proxy through
      DoorParityCorpusTest's planning at LITE and ENGINE; the run that would close it, `item4m/run3.sh`, was refused
      for disk): the string `indexOf` is reached only by testPrerouting34's two asks, where both readings agree; the
      three-argument `indexOf` and `substring` are never reached.
    - **The owner's answers.** Neither is fixed in Java now. The Rust typer at G ports StaticFold's arms as they are,
      the register's S1132 naming them as known bugs, to be fixed later in Java and Rust together. The measured
      options -- A, the value fixed where lite computes it; B, A with main's v3 §3.5 in row values (LITE and PURE to
      SQL, ENGINE's preeval fold alone); C, `substring` computed in a column name and at ENGINE in NormalizeRequired
      bodies -- are kept with their patches in `port-scratch/typer1d/item4m/`.
    - The coordinator's reading, not the owner's words: ruling 44's ASK 3 item "a string `indexOf`" fixed now is
      deferred with this ("for now"), not withdrawn; ruling 45 stays withdrawn (ruling 48).

58. **Fix no Java: the port takes main's Java as it is, and goes back to it** (2026-12-10; the owner's words, on
    learning that the typer slice's stages fixed Java before porting it: "we should fix NO java! We should take the
    code as is since otherwise it will be challenging to prove this work"; then the owner's answer, "Back to main's
    Java", as recommended, over keeping the port's changes and listing them, or offering them to main first):
    - **From now on** no stage changes the behaviour of Java that still runs: no fix-Java-first batch, no
      ENGINE-SOURCED change, no ruling that moves a Java answer. A difference from legend-engine is a register row,
      ported into Rust as main's Java has it, bugs included, and fixed later (if ever) on main first. The Java the
      port itself needs stays in scope: the FFI shim and its wiring, Java deleted because Rust replaced it, and
      test-only tooling (the oracles, probes and guards).
    - **What is already on the branch goes back to main's.** About 172 of the port's own commits change main's product
      Java (28 tagged ENGINE-SOURCED; many more refusals in legend-engine's words, rulings 4, 11-13, 29, 30 and the
      typer slice's 37-57). Wherever Java still runs it returns to exactly main's code at the merge pin, the frozen
      oracles are re-taken from main's Java, and the Rust already written is adjusted to main's behaviour, raw
      exceptions included. A read-only survey (`port-scratch/javarevert/`) first sorts every change into the port's
      own and a fix, and sizes what moves; the owner sees the size before anything is reverted.
    - **Superseded:** every ruling's part that ordered a Java behaviour change (the survey lists them), including
      ruling 56's edition row, stage 1d's ASK 5 half and ruling 44's batches. The typer slice's stage 1e (ASK 5's
      zero-argument half) was stopped before its first commit and shelved
      (`port-scratch/typer1e/shelved-2026-12-10/`).

59. **Ruling 58 narrowed: the error fixes kept, the behaviour changes undone** (2026-12-11; the owner's words, on the
    survey `port-scratch/javarevert/FINDINGS.md`: "Changing error messages and preventing java leakage make sense, but
    I'm worried we seem to have overextended the scope to engine vs lite behaviours"; then the owner's answer, "Keep
    errors, undo behaviour", as recommended, over undoing everything and over keeping everything):
    - **Kept:** the port's Java changes that change only an error -- a raw Java exception (a crash, Java's leakage)
      turned into a proper error, or an error's words -- with the Rust that mirrors them. Where main crashes and the
      port refuses, the difference is listed case by case.
    - **Undone, back to main's code with the Rust that mirrors them:** every other change to the behaviour of Java
      that still runs -- legend-engine's type-inference rules, the normalizer's semantics, overload choice, ASK 5,
      ruling 56's edition row, refusals of input main accepts (the parser's "never looser" rulings 15-16, 18 and 20),
      internal changes with no error in them (ruling 25's items), and the typed-once speed-up (`4cd35ead8f`). Answers
      to valid queries are then exactly main's.
    - **From now on** the only Java change a stage may make is "a crash becomes a proper error". A difference from
      legend-engine in what lite answers is a register row, ported into Rust as main has it.
    - **First** the survey re-sorts its 119 fix commits under this rule (by hunk where a commit mixes the two), and
      the owner sees the size of the undo before anything is touched. Ruling 58's text stands where this does not
      narrow it.

60. **Ruling 59 applied: the re-sort, and the undo stage J** (2026-12-11; the read-only re-sort
    `port-scratch/javarevert/RESORT.md`, each of the 119 fix commits judged by what main does on the same input; the
    owner's answer, "Keep, list each", as recommended, to the one question it left; the rest the coordinator's,
    applying ruling 59):
    - **The re-sort.** 27 commits kept (error-only: main fails on the input too), 74 undone (they change an answer
      main gives or refuse input main accepts; the typed-once speed-up among them), 16 split by hunk, 3 code-level
      calls. Java undone: about 70 files (+2,716/-544 added by the port); kept: 48 files (+935/-164). Rust changed
      back: roughly 3,000-3,500 lines of the ~9,600 a full revert would have touched.
    - **The owner's answer: when a crash becomes a proper error, main's own handling decides the outcome, and that is
      kept.** Where a tolerant build now walls the bad element and answers the rest, or a strict compile defers a
      poisoned class, or the error is raised earlier, the port keeps it and the register lists each case.
    - **The coordinator's calls, applying ruling 59:** (1) the parser's "never looser" rulings 15-16, 18 and 20 are
      split by main's answer, not undone wholesale as ruling 59's first wording guessed -- the 741 front asks where
      main also errors stay (only the error's place or words differ), the 88 where main accepts the input go back to
      accepting, with the refusals of hand-found inputs outside the question set; (2) multi-error reporting (ruling
      23) is kept: it changes only the errors of texts main also refuses; (3) the three code-level refusals of input
      main may answer (b08fce6b9c's cycle guard, 5ec185d050's signature bounds, eee2e98b2d's non-class association
      end) are undone; (4) fresh names per render (`1bc11496c7`) is kept with a register row: the FFI seam's shape,
      the Java it changed no longer runs.
    - **Stage J** lands it at the pin `2a35b99442`, before the next merge of main: J1 the Java by hunk, J2 the stores
      re-taken from the branch's Java after J1 with every moved key attributed, J3 the Rust crate by crate, J4 the
      records (a register row for each bug brought back as main has it and for each error-only difference kept), J5
      the full suite against main's baseline, moved only where a listed error-only difference says so.

61. **Stage J1's re-cuts, settled by main's answer** (2026-12-11; the coordinator's calls applying ruling 59, not the
    owner's; the stage J lead's hand-back at its STOP, and a probe run unchanged at the pin `2a35b99442` and at J1's
    end state, `port-scratch/stageJ/probe/`, `runs/probe_PIN.txt` and `runs/probe_J1.txt`: 76 lines each, differing on
    6 inputs and only in the words of errors main raises too):
    - **pairEndVars** takes main's pairing rule: where main pairs, main's answer (the kept body check runs under it);
      where main refuses and the engine pairs, main's NotImplementedException; where both refuse, the engine's words,
      kept.
    - **M2M class-typed property with no set** (685b28f0c6's M2mRouteGuards h6 and MappingNormalizer h22-h25): main
      refuses all nine probed bindings; J1 gives main's outcome on five and "Can't find class mapping" on the four
      main also refuses. The new guard `tgtSet != null && !isDefault(...)` leaves main's path unchanged.
    - **dayOfWeekNumber's week start** (f1989ca674): main and J1 accept Sunday and Monday in any case and refuse the
      rest; J1 in the engine's words. Words only, kept.
    - **One kept error changes its words**: the strict build of a nested ModelJoin whose two parameters share a name
      now gives 7afe52b16e's kept refusal, not e8ac002d05's, since the deferral that reached the latter (47d13b73fe
      (d)) is undone. An error on both sides; the one pre-approved exception to "every kept answer equals the
      branch's".
    - **LegendLiteGapTest h1-h3** follow the kept fbe06d3218, not the undone 47d13b73fe/ad86fa8951 as the re-sort
      said: main compiles and answers both of its `accepts(...)` models on DuckDB exactly as J1 does. They stay.
    - **A main test comes back only when the behaviour it pins is undone.** `OffsetDateLiteralKnownDefectTest` pins
      main's raw DateTimeException, which the kept part of 1c99204662 fixes, so it stays deleted.
    - **Gates:** `//rust/lite-model:update_generated_test` stays red between J1 and J3 (the generated `records.rs`
      follows 59787797c0's undo, and the Rust using it is J3's); `//spec:update_reference_lane_test`, a manual target,
      is red on main too (its committed report is stale at the pin). No intermediate J commit is pushed: only J5's
      verified head is.

62. **Stage J's remaining calls, and its result** (2026-12-11/12; the coordinator's calls applying ruling 59, not the
    owner's; the stage J lead's hand-backs, `port-scratch/stageJ/RESUME.md`):
    - **18feff3fe6 narrowed to its crash** (`4e9e3c1e6e`): it had made every association-end lookup refuse duplicate
      end names, which main answers (the last end). Now the end is found as main finds it and the association is
      looked up only to name the refusal of inverted bounds, where main crashes. A pin-versus-head probe showed main's
      answer back on the 6 element keys and the crash fix kept.
    - **A front check that refuses any input main accepts is undone wholesale**, even where it also placed errors on
      input main refuses: the 741 kept front asks are an allowance, not an obligation. Hard condition: wherever main
      errors, the Rust still errors; the place and words may move, each move listed. No new mechanism, neither main's
      code nor the branch's, keeps a placement.
    - **A commit that cannot pass alone is merged with the commit it waits on** (as stage J1's Java groups were):
      lite-builtin and lite-platform went in with lite-names, lite-normalizer and lite-element. Every commit was green
      on its own clean checkout, bar the manual `//spec:update_reference_lane_test`, red on main too.
    - **The typed store's re-take is pending**, with its query pairs' re-key and a re-probe of the identity and plan
      stores (no build target reads any of the three): the first work after stage J, before any typer stage resumes.
    - **Records:** one register row per undone legend-engine alignment (S1142-S1156), beside the bugs kept as main has
      them (S1133-S1141) and the error-only differences kept (S1157-S1166); dated notes, not rewrites, on lite-front's
      `PARITY.md` and PHASE2.md section 6.
    - **Result:** the full suite at `4686801f6a` against main's baseline at the pin moved 0 targets (new 43, gone 3,
      as before stage J), the stage lead's run and the coordinator's own verify alike. The port's Java now differs
      from main's only by turning crashes into proper errors and in errors' words, each listed.

63. **Stage E: the first weekly merge, main at `5947f98e7b`, and its result** (2026-12-16 to 2026-12-20; the owner's
    answers on the read-only survey `port-scratch/mainsyncE/FINDINGS.md` and `FINDINGS_TAIL.md`, and the coordinator's
    calls applying rulings 58 to 62, each marked):
    - **The owner's answers:** the pin is "Today's main", `5947f98e7b` (#166 to #321 past `2a35b99442`); the register
      "Follow main: slugs" (ruling 15's closing note); `docs/SERVER_PROGRAM_2026_09_26.md` "Restore main's copy"
      (G3_dossiers stays deleted).
    - **Main's Java wins every conflict** (49 paths, the survey's 49). The Java the port deleted stays deleted and
      main's changes to it are replayed in Rust; the port's kept error-only hunks (S1157-S1166) are re-fitted
      unchanged on main's code, none dropped (main fixed none of the crashes). Measured by the coordinator: outside
      tests, the port's added and removed Java lines are the same before the merge and after it, but for the twelve
      dialect shims, the guard CompileOnlyTest, and two lines of MirJson that pass the port's seam argument into
      main's new ListElements arms.
    - **The coordinator's calls on counts** (none new behaviour): the port's own pin IdentityGuardrail NAME_AFFIX_TEST
      48 -> 49, the one new site main's own NameUniverse line (#319; main's pin is 55); OneSeamScoreboard 316/313/253
      and OwnCorpus generics 19 carried under ruling 42; five per-file ratchet rows moved by the port's carried test
      text (rulings 42, 59-61), the files byte-equal to the pre-merge head's; the four PR shard maps edited by hand,
      not repacked (shards_test is their guard); main's tools/ci label for the deleted `//core:capability_matrix`
      removed, a clean breaker the survey missed.
    - **ClickHouse's numbered raises are ruling 60's call (4):** main's Java counts a dialect object's raises across
      renders, the seam's dialect starts at 1 per call; the SQL means the same. One plan key (ts_ewma_forms_test's
      `executionPlan@e::RT`) is held out of the freeze as a ruled row, and S1163 carries a dated note naming it; it is
      the only difference of the counter class among the 145 held or ruled rows.
    - **The re-freeze:** every moved key attributed by measurement -- PlanJson v62 verified by transform on 65,648 of
      the 65,958 moved identity and plan keys, the rest by main's commit or the replay; no frozen plan gains
      queryTimeOutInSeconds; the survey's bounds on names, normalizer and element were predictions, exceeded with
      every key attributed. `rust/BASELINE.tsv` is main at `5947f98e7b`: 718 targets, 713 passed, 5 skipped, none
      failed (stage D's one failure, the Postgres channel-B lane, passes by main's `68b7130945`), under main's new
      label `//tools/python:lock_matches_pyproject`.
    - **Carried, to measure:** the head's FunctionCompiler refuses a `[2..1]` parameter or return by ModelException
      before main's raw IllegalArgumentException (S1004, S1139's note; ruling 59's class if main errors too, not run);
      the first port slug row, `synthesized-body-unresolved-name-names-its-owner`, is pinned by no Java test since J1;
      Rust has had no twin of SelectLayersTest's aColumnOfTheSourceIsCarriedUpToItsReaders since stage A.
    - **Result:** the full suite at `d9b96e4e81` against main's baseline at the pin moved 0 targets (baseline 718, now
      758: new 43, gone 3; 753 passed, 5 skipped, none failed), the coordinator's own verify; the ledger against
      `5947f98e7b`, 171 ok.
    - **After this merge (the owner, 2026-12-20):** the port stops deleting and editing main's Java. Duplicate modules
      instead (`core_rust` beside `core`), `core_rust` an overlay: the Rust crates and the thin Java hand-off files
      only, depending on `core` for everything not yet ported. Sign-off in order -- parser, compiler, SQL generation,
      plan, then the server -- each on the same seven-item bar: (1) the same result as Java on every saved and suite
      input, 0 differences; (2) the same refusals both ways, differences of words or place each listed; (3) main's
      full suite passing with only that layer swapped to Rust; (4) 0 panics, a fuzz run included; (5) every Java entry
      point of the layer with a Rust twin or listed out of scope, a guard proving no Java class of the layer is
      reached on the `core_rust` path; (6) all of it re-run at each weekly merge; (7) Rust called natively beats warm
      Java on latency, throughput and memory, the same through the Java hand-off reported and not gating, a regression
      over 10% between merges red. The server stage adds the measures of load: concurrent connections, latency under
      load, memory per connection, a slow database.
64. **Stage O: the overlay -- main's Java is main's again, and the Rust layers swap in by a build flag** (2026-12-20
    to 2026-12-21; the owner's answers of 2026-12-20, and the coordinator's calls). Ruling 63's last bullet is the
    plan; this is what it became.
    - **The owner's answers (2026-12-20).** (1) The order of sign-off changes: SQL generation is signed early, so
      parser, SQL generation, compiler, plan, then the server; the seven-item bar of ruling 63 holds for each. (2)
      Item 3 for the compiler and the plan: they swap together, compiler through plan, with no typed bridge between
      them (ruling 7 stands); the parser swaps alone and SQL generation alone. (3) The port's proper errors stay in
      Rust, each listed, and the Java form of each fix is kept as a patch for a branch the owner may offer to main;
      nothing is sent without the owner's word. (4) The swap hook may cost main's build files about ten macro lines
      and one visibility line; no Java differs; a probe proves the shadow class wins. (5) Item 7 gates on Rust called
      natively against warm Java.
    - **The mechanism.** `//core_rust:swap` is a `label_flag`, `:none` by default, with the layers `:parser`, `:sql`,
      `:compiler_plan` (empty until its crates exist) and `:every_layer`. A layer is a jar of classes with the names
      of main's; `junit_test` and `java_run` put the flag's target first on the class path (`runtime_deps` come before
      `deps`), so the JVM loads the overlay's class when the flag names it and main's when it does not.
      `//core_rust:shadow_wins_test` and `//core_rust:overlay_wins_test` hold that, class by class. The native image,
      the TeaVM builds, the 43 `java_binary` targets (the server among them) and `//core:planner_on_java_base_test`
      are not reached by the flag: they run main's Java.
    - **What moved.** Step O1 `36a4f87384` (the hook, an empty overlay, the probe); step O2 `e137f61f02` (59 hand-off
      files, shims, doors, tests and generators moved under `core_rust`, byte-identical); the homes `bb790eabaf` (the
      port's code that lived inside main's files gets files of its own: the seam's writer is generated from main's
      `MirJson`, the spec generators' Rust modes are the overlay's tools); step O3 `829b9e8865` (main's Java
      restored). Two shadows exist only because main's bytecode links against main's class shapes: `AnsiSqlRenderer`,
      which the twelve dialect shadows extend, and `JavaSpecParser`, main's `SpecParser` generated under another name
      behind the shadow's four token entries.
    - **What still differs from main (`5947f98e7b`), measured at `829b9e8865`.** No Java file outside `rust/`,
      `core_rust/` and `docs/`, test sources included. Sixteen other files: (a) the hook and visibility, 13 lines in 6
      build files (`tools/junit/defs.bzl`, `tools/java_run/defs.bzl`, `core/BUILD.bazel`, `test-runner/BUILD.bazel`,
      `tools/deps/BUILD.bazel`, `tools/deps/pools.bzl`) -- more visibility lines than the owner's answer (4) counted,
      shown to the owner as the list; (b) six registries (the lane list in `gates/BUILD.bazel` and the four shard
      maps, the root `BUILD.bazel`); (c) four workspace files (`MODULE.bazel` and its lock, `.bazelignore`,
      `.gitignore`). Under `docs/`, 34 Java probe and evidence files stay deleted: the docs cleanup's, not product
      code (the coordinator's call).
    - **The coordinator's calls.** The ClickHouse numbered raises stay the listed exception of ruling 60 (4), S1163.
      Main's tests of a swapped layer's Java internals are excluded from a swapped run by list, each with its reason;
      the owner accepts or refuses that list at each gate, so item 3 is not met to the letter until then. `ide`
      belongs to the server stage. The tests of the parser's error fixes carry their own layer and run in every lane;
      the tests of the compiler's and normalizer's fixes (`compiler_error_tests`, 43 of 44 cases red on main's Java)
      are manual until the compiler layer exists, so until then those fixes exist only as patches. Differences of an
      error's place, token or status are listed differences under item 2, kept apart from crash-to-error fixes.
    - **Result, flag unset.** The coordinator's verify at `829b9e8865`, alone on AC: build and test exit 0; against
      `rust/BASELINE.tsv` baseline 718, now 768, moved 0, new 50 (all `//rust` and `//core_rust`, all passing), gone
      0; 763 passed, 5 skipped. The five targets red between O2 and O3 (main's path-walking guards) pass with main's
      text unedited. The ledger against `5947f98e7b`: 30 test sources differ, all under `core_rust`, all named.
    - **Result, swapped (the lead's runs at `829b9e8865`, each the full suite).** `:parser` 6 targets, 12 cases;
      `:sql` 6 targets, 49 cases; `:every_layer` 11 targets, 59 cases: 54 layer-internal, 3 guards that see the
      overlay, 1 crash-to-error fix (main's test pins the defect), 1 listed (`//wasm:round_trip_test`: 61 of 9,425
      inputs refused by both, 59 differing in place, 1 in the token, 1 in the status -- the same 61 as the port's list
      at `c3895400e5`). By exception, 46 of the 59 are `NoSuchMethodError` or `NoSuchFieldError`. No failing case is a
      mismatch of product output; that no answer differs is inferred from these runs, not measured by a differential.
    - **The Java patches** (`port-scratch/stageO/java-fixes/`, against `5947f98e7b`): 52, each passing `git apply
      --check`, not built. Four are not crash-to-error fixes (several parse errors reported where main reports one, in
      `Compiler` and `PureLspServer`; a stable column order in a refusal; the error kinds); ten have no register row;
      for two normalizer fixes main's behaviour on the input was not re-read. The other 50 Java files the port had
      changed are 22 comment-only and 28 seam wiring; the 16 large ones were not re-read line by line.
    - **Carried to the parser gate.** `SpecParser`'s four token entries are Java under the parser swap (item 5). The
      overlay's `PmcdParser` lacks `parseSections` and its `SectionGrammarRegistry` the built-ins, so under the parser
      swap `//parser-equivalence:parser_parity` measures nothing of the Rust parser (items 1 and 3). The three guard
      cases have no ruling. The oracles are to be re-taken from pristine main.
65. **Item 3's excluded tests (the owner, 2026-12-21), and the oracles re-taken from pristine main (stage G, step
    G4)** (2026-12-21).
    - **The owner's ruling on item 3.** Shown examples of the 59 cases that differ with every layer swapped
      (`CarrierDifferentialTest`, 21 cases, builds its own Java renderer; `SelectMergeQueriedOperandsTest` reads the
      Java constant `OPERANDS_IN_A_QUERY`; `HookRulingTest` plants a Java subclass), the owner ruled: main's tests
      that reach inside the Java layer are excluded from a swapped run by a list, each with its measured reason, the
      list as short as it can be; where an excluded test checks behaviour, a Rust test of the same check is required
      before that layer's sign-off and is named beside the row; a test that only reads Java constants or structure is
      listed with no twin. A test that fails only because a shadow lacks a public member main's callers link against
      is not listed: the shadow is fixed. This replaces ruling 64's "the coordinator's call" on the same point. The
      coordinator's own swapped run at `e4a93cf2cd` (`:every_layer`) equals the lead's list case for case (59 and 59);
      it ran on cached results, so it shows repeatability and nothing more.
    - **G4, what was done.** Every frozen store was re-asked of main's Java as it stands in the tree, flag unset (the
      code source of the classes measured), two runs equal. Twelve commits, `e4a93cf2cd..384e72b141`, all under
      `rust/`. Each Rust differential reads a list of differences and holds identical + listed = total with 0
      unlisted; 14 negative checks go red. Typed, identity and plan have no Rust reader: the lead checked their moved
      keys against their lists by hand.
    - **G4, what moved (the lead's measurements).** Names models 74,334 of 74,366 keys, names stores 18; normalizer
      1,093 (836 words or place, 257 where main crashes); element 1,126 (830 and 296); model 495 (492 and 3); typed
      5,025 (4,152 and 867); the error catalog's 6 port kinds; identity 2 moved, 73 dropped, 2 added. Builtin,
      platform, types, front (677 listed) and mir did not move. No key is an answer on valid input that differs.
    - **Kept apart from error-only, for the owner at the compiler's gate.** The tolerant build: where main crashes on
      the whole model, Rust walls the one element and answers the rest (normalizer 257, element 207, typed 624) --
      more than a crash becoming an error. The deferred rows: 132 normalizer and 132 element where both sides answer
      and only a wall's or poison's message differs. The ruled ones: `tdsLongRow`'s 6 typed keys, and S1163's key, now
      in the store with main's answer.
    - **The coordinator's calls on the lead's four.** (1) S1113: main answers 8 plan keys and 3 mir lines two ways,
      main against main; the store holds one of the two and the keys are listed in a class of their own -- accepted.
      (2) Identity: 73 keys and 24 query pairs dropped, 70 of them asked by no test on main's Java; no names or typed
      pair is affected -- accepted. (3) The supplementary probe ran with the hand-off jars on the class path and no
      shadowing class was found -- accepted as measured. (4) The phase-0 JVM receipt is refreshed; `errTypeMismatch`
      goes OK to ERR between main `cf73e6ef7` and the pin, main against main, read by no test, the commit not bisected
      -- accepted, open.
    - **Open, for the compiler's gate.** The names store now holds Rust to main on 32 keys of 74,366: the cause of the
      74,334 is to be stated and measured, and a comparison that survives it (the listed difference as a rule, not as
      a key) found, or item 1 for names is not evidence. The lists carry Rust's hash, not main's. Causes are inferred
      by patch file; no register row for normalizer 27, element 27, typed 345. Some typed crash lines depend on the
      JIT. `engine-text-zones.tsv` cannot be re-asked.
    - **Result.** The coordinator's verify at `384e72b141`, alone on AC, flag unset: build and test exit 0; baseline
      718, now 768, moved 0, new 50, gone 0; 763 passed, 5 skipped; the ledger against `5947f98e7b`, 30 ok, all under
      `core_rust`. No Java outside `rust/`, `core_rust/` and `docs/` differs from main.
66. **The parser gate (stage G, step G5): the owner's three rulings, the coordinator's calls, and what was measured**
    (2026-12-23).
    - **The owner, on an answer over 2 GiB through the Java hand-off (2026-12-22).** A proper error, listed: through
      the hand-off such an answer is a placed "answer too large" `ParseException`, listed under a heading of its own
      (class `behaviour-through-the-hand-off`), not among the error-only rows; native Rust keeps answering; no
      streamed reader is built. Measured threshold: 4,919,234 links of a chain.
    - **The owner, on the allocator (2026-12-22).** Try mimalloc in place of the hand-written
      `rust/lite-ffi/src/alloc.rs`; keep it and delete `alloc.rs` if native Rust still wins every gated row, else
      bring both records. Measured: the crate's default v3 C sources kill the JVM under the parser's swap (SIGSEGV in
      `mi_thread_init` on a pool thread's first allocation, `//test-runner:equality_positions_pin_test`, 3 of 3); with
      the same pinned crate's `v2` feature the test passes 6 of 6. The coordinator's call: v2 is within the ruling.
      The gate's record is `docs/rust-port/parser-bench/record-20261223-0907` (mimalloc v2, alone as far as measured):
      native Rust loses 0 of 57 gated rows; thinnest, small spec p99 at 1.047x. `alloc.rs` is deleted. Cost in main's
      files: `MODULE.bazel` +30/-1 and its lock +127, listed in `REMAINDER.md`. That `//core_rust:ffi_test` fails to
      build in a Linux lane with no C toolchain is inferred, not run.
    - **The owner, on the 10% test's widest row (2026-12-23).** The test holds 52 numbers against the record, each
      with an allowance measured from the spread between undisturbed takes (10% to 17.8%). One number, the large
      input's `lex` p95 in native Rust, draws 3.2 to 5.1 ms per round in two bands with no relation to load found
      (Java 7.9 to 8.9 ms: Rust wins the row in either band); its allowance is 32.5%. Ruled: accepted for sign-off and
      listed as a weakness (a regression of up to about 42% on that row alone would pass); the cause of the two bands
      is an open item due before the SQL gate's sign-off, after which the row returns to the measured-spread rule.
      Also listed: no control of the new allowance was taken on an idle machine (another session built during the
      window); the record's own window is clear of that session's Bazel commands.
    - **The coordinator's calls.** `com.legend.ide`'s reach into main's lexer and parser (283 rows of the entry-point
      table) is out of scope for this gate: the server stage. The 104 js/py targets bound to TeaVM, which the swap
      flag does not reach, are listed with a reason each. The probe `declarationExtents` keeps an unplaced
      `IllegalStateException` on 182 lane inputs (no Java caller; rulings 6 and 7): a listed open row.
    - **The seven items, as measured at `d862d3f3ba`.** (1) 0 different answers on every saved and suite input
      (156,277 distinct suite asks, 86,211 of them new). (2) Refusals the same both ways; differences listed (677 rows
      and the suite's 41). (3) Main's suite with only the parser swapped: 772 targets, 3 failing cases, exactly the
      list (2 behaviour with Rust twins, 1 structure; ruling 65). (4) 0 panics, aborts or hangs over 6,930,893 and
      5,824,438 mutation answers on the v2 library; nesting past 65,536 and the stack's backstop are placed errors.
      (5) 526 entry-point rows: twin 55, shared 188, out of scope 283, open 0; the reach guard runs in a lane. (6) One
      command, `core_rust/swap/parser_gate.sh`, exit 0 end to end. (7) As above; through the Java hand-off Rust is
      slower than Java (3x to 7x at the earlier record), reported and not gating.
    - **Result.** The coordinator's verify at `d862d3f3ba`, on AC, flag unset: build and test exit 0; baseline 718,
      now 772, moved 0, new 54, gone 0; the ledger against `5947f98e7b`, 34 ok. No Java of main's differs. Sign-off of
      the parser layer is the owner's and is recorded separately.
67. **The parser layer is signed off (the owner, 2026-12-23).** Shown the seven items as measured at `d862d3f3ba`
    (ruling 66) with item 7's weaknesses stated -- thinnest win 1.047x on small spec p99, inside Java's own run-to-run
    movement; no idle-machine control of the regression test's allowances; the large `lex` p95's two bands unexplained
    -- the owner signed the parser layer and ruled that the SQL generation gate starts. Carried: the cause of the
    `lex` p95 bands, due before the SQL gate's sign-off; `declarationExtents`' unplaced error; the Linux lane with no
    C toolchain, not run. The seven items are re-run at every weekly merge by `core_rust/swap/parser_gate.sh`.
68. **The SQL generation gate (stage S, steps S2 to S4): the owner's rulings before its sign-off, the coordinator's
    calls, and what was measured** (2026-12-24 to 2026-12-31). Not a sign-off: at the lead's tip `1c8135f6b3` the gate
    command with its bench step is red, and five rows wait for the owner (last bullet).
    - **The owner, on when to merge main (2026-12-30).** Main is 369 first-parent pull requests past the pin
      (`5947f98e7b` to `677faed55a`, #322 to #760); a survey by diff, nothing built, is `port-scratch/MAIN_IMPACT.md`:
      it reopens the signed parser layer and changes all 13 shadowed dialect classes. Ruled: the SQL gate is finished
      and signed at the current pin first; the merge is then its own stage (oracles frozen again, the parser's and
      SQL's twins extended, both gates re-run) before any compiler work.
    - **The owner, on what the resync leaves in Java (2026-12-30, 2026-12-31).** The Deephaven dialect and the
      `###Lakehouse` and `###DataProduct` grammars: main's Java is merged unchanged and keeps running as Java under
      the swap, no Rust twin, each listed out of scope (item 5). Main's new landing and deployed-views family
      (`batchLanding`, `icebergLanding`, `landingInACatalog`, `deployedViews`, about 4,800 lines): stays Java at the
      resync, listed out of scope, and its Rust port is a later step of the SQL layer. The linking this needs was read
      from source, not built (`port-scratch/RESYNC_OVERLAY_LINKS.md`): 73 class-to-member pairs under the SQL
      selection and 4 under the parser's would not link against today's shadows; a class compiled against main's
      `AnsiSqlRenderer` fails at `new` under the swap (`NoSuchMethodError AnsiSqlRenderer.<init>(Lexicon)`, measured
      by a call). The mechanism (a generated Java twin of main's base; a hand-back of the two sections) is proposed,
      not ruled. Not covered by these exclusions and open: the `#P{}` and `#I{}` accessors.
    - **The owner, on the 23-level `DATETIME_CANON_TEXT` rule (2026-12-30): "List now, memoise after resync".** Each
      level of that call uses its operand three times, and main's rewriter walks the shared composition as a tree with
      no memo, so time is 3x a level in main and in Rust alike: H2 at 17 and 18 levels, main 318.2 s and 963.4 s, Rust
      natively 316.6 s and 919.6 s, the same bytes. At 23 levels Rust refuses in under a millisecond (288 of 288 cells
      natively); main neither answered nor failed in the time given at the 8 cells run (7 at 300 s, 1 at 120 s). Where
      the nest's text is written (66 of 72 position-by-dialect cells) it is past a Java `StringBuilder` at 23 levels,
      inferred from the growth at 9 and 11. At six cells (a never-read subselect column that `SelectMerge` drops:
      DuckDb, SQLite, H2, Postgres, ClickHouse, Snowflake) main's statement is 29 to 343 characters at every level and
      main is inferred to answer after 2.8 to 96 days: these are not both-fail. Ruled: the row is listed under its own
      class `behaviour-owner-ruled`, no fix before sign-off; after the resync the walk is memoised in Rust over
      `Args::Shared`, and the same fix is prepared as a Java patch for the offer-to-main collection, not sent. Scope
      of the evidence the owner ruled on: direct nests over a column leaf, six positions, twelve dialects. Not
      screened, and outside the ruling if main answers quickly there: a nest through other expressions, a literal
      leaf, GROUP BY, window, CTE and set-operation positions, main at 24 levels and above, level 23 at heaps other
      than 512 MB and one 4,096 MB cell. Main emits the node at one site (`LiteralSpelling.java:481`); whether the
      compiler can nest it was not traced.
    - **The owner, on two further targets and on the agents (2026-12-30).** A WebAssembly build of the Rust code
      replaces the TeaVM build (the owner's reason: strings there cost memory and time past expectation), and a Python
      build replaces the GraalVM build; their place in the gate order is not decided. The coordinator chooses each
      subagent's effort and model.
    - **The coordinator's calls, S2 and S3 (2026-12-24 to 2026-12-29).** Tuning was authorised with no behaviour
      change and the differentials at 0 unlisted per commit. A depth limit sits at or above main's own failing depth
      (65,536 against main's deepest answer 52,807). The benchmark's timed region is the in-memory tree to text on
      both sides, the MirJson decode outside it, and the gated rows are the query-path render ops of all 12 dialects;
      the decode-included and through-the-hand-off views are reported, not gated. `CatalogModel`, `CatalogType` and
      `Lexicon` are listed shared; `CatalogModel.database` was dialect SQL text in main (1,006 of 1,678 multi-config
      inputs differ by dialect), so it is shadowed with a Rust twin and five seam ops, 15,843 oracle lines identical.
      A fuzz helper's rule that asked a failing case again alone was reverted; the cases pass by fixes.
    - **The coordinator's calls, S4 (2026-12-29 to 2026-12-31).** Typed-literal nests through the hand-off are fixed,
      not listed: a type crosses once, and the ladder gives main's bytes to 17,600 struct and 20,544 array levels. A
      bound that refused a type table entry standing for more than 2^26 type objects, where main answers 40 doubling
      levels, was not allowed and is deleted. The bar is measured at the suite's own heaps: the lead's "no `-Xmx`, 16
      GiB" was wrong, the suite's JVMs carry `-Xmx` from `tools/junit/defs.bzl`, 256 to 4,096 MB; there the swapped
      product was one level short (the shim un-escaped the answer into a second builder), and that is removed: swapped
      is at or above main at every measured cell. A foreign `SqlDialect` given to the shadowed `CatalogModel` is
      answered as main's class does (1,884 and 3,768 calls against main's class live, 0 different). Only cells where
      both sides fail may be listed without the owner. The reach guard's row kind for the two defaults that mirror
      runs is kept, listed. A bound for the native-only decimal-literal row goes in at the next source change.
    - **What was measured.** Product source frozen at `cf5e465a72`. Item 1: 699,041 distinct statements, 699,035
      identical and 6 listed, 0 unlisted. Item 3: 39 failing cases under the swap, equal to the list. Item 4: 757,566
      fuzz inputs, 0 panics, aborts or hangs; all 44 seam ops asked. Item 5: 106 classes and 785 members, 0 open. Item
      7's record, taken alone at `f70655507e`: native Rust wins 612 of 612 gated rows (427 lost on 2026-12-24, 3 on
      2026-12-29), also against Java's best round; on setup ops that are reported and not gated Rust does not win 157
      of 336 figures. The gate command with its bench step exits 0 at `cf5e465a72` and is RED twice at the tip on one
      pass row of the 10% test (small DuckDb `query.renderStatement`, 1.109x and 1.102x against 1.100x): the record's
      value for that row is a first-round fast state the two takes did not draw, the same binary, mechanism not found.
      The sql 10% test differs from the parser's in four places and its allowance file went from four to seven to ten
      takes (largest 16.4%, then 26.6%), each change after a red or a no-verdict.
    - **The coordinator's verify, and what it did not run.** `verify_at` at `07b64fb573` and at `1c8135f6b3`: build 0,
      test 0, baseline 718, now 776, moved 0, new 58, gone 0, ledger 38 ok; both pushed to the fork's `rust-port`.
      Both were served from the shared disk cache (5 and 2 of 776 tests executed). Run uncached on 2026-12-31, main's
      own `//core:iq_parity_test` and `//core:iq_parity_postgres_test` fail at the pin and at the tip alike, the 40
      FAIL lines identical: `lite/iq_reals/two_clock_readings_under_iqs_engine` counts rows on or before today's date,
      and main's `iq_reals.yaml` says its answer becomes 6 from 2026-12-31 and that `iq-answers.jsonl` is then changed
      by hand; main's tip has not done it. So an uncached run from that day shows 2 of main's targets failing unset
      and 41 cases swapped against the list's 39. Only those two targets were run uncached by the coordinator.
    - **Open for the owner at sign-off.** The `resource-limit, heap-dependent` row (Rust answers where main's own heap
      ends); the sql 10% test's rule, with its pass rows; the allowance file; the `lex` p95 statistic (carried from
      ruling 66: over 30 takes the Rust-to-Java ratio spreads 1.491 in the current form and 1.062 as the p95 of
      per-item medians, nothing switched); main's own date-dependent IQ case.
69. **The SQL generation gate (stage S, step S4): the owner's rulings on main's dated IQ row and on the 10% regression
    test, the one redesign of that test, and what it measured** (2026-12-31 to 2027-01-01). Not a sign-off: the heap
    row, the `lex` statistic and the sign-off itself wait for the owner (last bullet).
    - **The owner, on main's date-dependent IQ case (2026-12-31): "Apply main's one-row change".** Main's
      `iq_reals.yaml` prescribes it for that date: `core/src/test/resources/iq-parity/iq-answers.jsonl` line 1775,
      `lite/iq_reals/two_clock_readings_under_iqs_engine` at `iq17-default`, `["7","7","5"]` to `["7","7","6"]`
      (`2db87ca305`). Nothing else of main's changes; the row is listed (`rust/RETIRED_TESTS.md`, REMAINDER.md group
      d) and the same change is kept as a patch for the offer-to-main collection, not sent.
    - **The owner, on the sql 10% regression test (2026-12-31): "Redesign once, then sign".** Under the rule then in
      force six undisturbed takes of an unchanged tree read 1 green, 3 red, 2 no verdict; the test had been changed
      three times, each after a red or a no-verdict, and the coordinator refused a fourth change chosen on the
      evidence it would be judged by. Ruled: ONE redesign, registered with its acceptance criteria before any take it
      governs; if a registered criterion fails, the work stops and returns to the owner; no second redesign and no
      tuning without them.
    - **The owner, on the redesign's lines (2026-12-31): "Accept 20% on tails and N-thread".** The line is 1.10 on
      pass time, p50, one-thread calls per second, bytes per call and peak memory, and 1.20 on p95, p99 and N-thread
      calls per second (216 of 540 rows). A tail row whose reference rounds spread over 10% is unheld: printed, never
      red, at most 24 such rows. The lines move only on the owner's word.
    - **The owner, on the settle line (2026-12-31): "Raise the line to 5.0, retake reference".** The registered settle
      line, a 1-minute load under 3.0 before the timed region, sat under the machine's floor inside a run (3.3 to 4.5
      over 61 polls: the heavy-run wrapper holds the display awake and the lock screen renders). Found before any
      judged take; the line is 5.0 and the reference was taken again under it.
    - **The coordinator's calls.** Before any take: the check of Java's numbers as a machine control applies only when
      the take's Java side has the identity recorded in the reference (after a merge main's jars change, and the check
      would otherwise give no verdict every time). During the takes, procedure only, no registered constant or
      criterion touched: a take during which AC power is lost is void and retaken; on battery between takes the driver
      waits; a take is void when the machine is in use (HID idle reset) or a call process is running. After the takes:
      the full suite re-executed uncached on 2027-01-01 before the push (below).
    - **The redesign, as registered (`docs/rust-port/SQL_BENCH.md`; three freezes, `f0896afd6b`, `599245e869`,
      `3a8b7b9b90`, each before the takes it governs).** Per Rust row, the median over the take's three rounds of the
      raw number against the same median over a REFERENCE of five quiet takes made by the gate's own command: no
      Java-normalised ratio, no yardstick, no allowance file. No verdict (exit 2, a red step of the gate) when the
      calibration is off by 5%, when Java's median over the 72 doors is off by 5% or 10%, when there is no reference,
      or when the load does not come under the settle line in 600 s. No retake rule. The reference is re-taken only
      together with a new record. The parser layer keeps its record rule unchanged.
    - **What was measured (2026-12-31 18:21 to 2027-01-01 04:35, alone, AC, lid open).** The reference, five takes:
      540 rows, 530 held, 10 unheld (`reference-20261231-2223.tsv`, `39af678f97`). Six fresh takes, three of them
      through the gate command: 0 red, 0 no verdict. Two planted takes with the doors rotated: +5% green, +12% and
      +20% red on the pass, p50 and one-thread rows of the planted door, no red on an unplanted door. The default
      flipped (`22eaeade0e`), and at that commit `gate.sh sql` with its bench step exits 0 (530 held, 0 red, worst
      held row 1.058x, the lead tree's own build of the bench binary) and `gate.sh parser` with its bench step exits 0
      (52 numbers, 0 red). The one no-verdict allowed over all of it was not used. Voids, not counted: one by power
      (the charger), one by a call process (`cameracaptured` at 19.4% CPU, cause not looked into); one battery
      interval with no take in it. All six registered criteria are met.
    - **What it does not show.** The rule before read the seven unplanted takes green too, so the night does not
      separate the two rules out of sample; the redesign's case rests on its construction, on the replay of the 21
      takes held before it (in-sample: 17 of 32,000 judged combinations with a red) and on these greens. 0 false reds
      in 7 takes bounds the rate under about 35% at 95%. A strict variant, 1.10 on all 540 rows and none unheld, is
      red on 3 of the 7 (large H2 `renderStatement` p95 1.236x and 1.278x, large Trino `renderStatement` p95 1.103x),
      all on unheld rows: a regression confined to the tail of one of the ten unheld rows is not caught on that row.
      One night, one machine. The record (612 of 612) was not re-taken with the bench binary that carries the planting
      knob. The branch for a Java side of another identity has run in selftests only.
    - **The coordinator's verify.** `verify_at` at `16ec408d3b`: build 0, test 0, baseline 718, now 776, moved 0, new
      58, gone 0, ledger 39 ok; served from the shared disk cache. Every test re-executed on 2027-01-01 (the calendar
      had rolled since the last uncached run), `gate.sh sql` without its bench step and with `--cache_test_results=no`
      at `16ec408d3b`: swapped, 771 of 776 executed, 39 failing cases equal to the list's 39, 0 differences; flag
      unset, 771 of 776 executed, 771 pass, against the baseline moved 0, new 58, gone 0; 0 timeouts; both IQ targets
      pass in both halves (`3f941bd2ee` records it, docs only).
    - **Open for the owner at sign-off.** The `resource-limit, heap-dependent` row (Rust answers where main's own heap
      ends); the `lex` p95 statistic of the parser layer (carried from ruling 66); whether the record rule's sql
      allowance file is kept beside the reference rule; the sign-off of the SQL generation gate.
70. **The SQL generation gate is signed off** (the owner, 2027-01-01: "Sign off, start the resync"), at `c9f1168d1d`,
    the product source frozen at `cf5e465a72`; with it the owner's rulings on the heap row and on the `lex` statistic.
    Second layer signed, after the parser (ruling 67).
    - **What the owner signed, the seven items as measured (rulings 68 and 69 carry the detail).** (1) 699,041
      distinct statements, 699,035 identical and 6 listed, 0 unlisted. (2) The refusals listed, each class apart; the
      heap row ruled below. (3) Main's suite with only `//core_rust:sql` swapped: 39 failing cases, equal to the list;
      every test re-executed on 2027-01-01 at `16ec408d3b`, flag unset 771 of 771 executed pass, against the baseline
      moved 0, new 58, gone 0. (4) 757,566 fuzz inputs, 0 panics, aborts or hangs. (5) 106 classes and 785 members, 0
      open, from a full reach run. (6) `core_rust/swap/gate.sh sql` and `gate.sh parser`, each with its bench step,
      exit 0 at `22eaeade0e`; the commits after it are docs only. (7) Native Rust beats warm Java on 612 of 612 gated
      rows, and the 10% regression test, redesigned once by the owner's ruling, met its six registered criteria.
    - **The limits the owner signed with.** The rule before the redesign also read the seven unplanted takes green, so
      the two rules are not separated out of sample. A strict variant (1.10 on all 540 rows, none unheld) is red on 3
      of the 7 takes, all on the ten unheld tail rows. The record was not re-taken with the bench binary that carries
      the planting knob. One night, one machine. The bench gate ran at `22eaeade0e`, not at the signed tip.
    - **The owner, on the `resource-limit, heap-dependent` row: "List it, no change".** On nests whose SQL text is
      10^8 to 10^9 characters main ends in `OutOfMemoryError: Java heap space` at the heap it runs with (its writer is
      one doubling `StringBuilder`; the smallest heap that answers is 2.10 to 3.12 times the text), and Rust answers:
      natively at any JVM heap, under the swap where the text fits the heap twice. Measured at the suite's heaps, 256
      to 4,096 MB: the swapped product answers every level main answers. The row stays listed under its own class, no
      bound is added, no source changes. Cells still inferred stay marked so in
      `docs/rust-port/sql-fuzz/s4.canon23-partBC.txt`: the swapped product at BigQuery 18 levels (1,024 and 2,048 MB)
      and SQLite 16 (768 MB); both sides at SQLite 18 and BigQuery 19 and more.
    - **The owner, on the parser's `lex` p95 statistic (carried from ruling 66): "Switch at the resync re-gate".** The
      row's p95 over calls is the slowest call of the one 4.1 MB item; over 30 takes the Rust-to-Java ratio spreads
      1.491 in that form and 1.062 as the p95 of per-item medians. Ruled: the p95 of per-item medians is adopted,
      inside the resync stage, where the parser's record is retaken and its gate re-run anyway (`spread` measures the
      row's allowance then). Until then the 32.5% allowance stands and branch `stageS-lexj` stays unmerged. Known
      cost: a per-item median does not see a tail regression inside one item.
    - **The coordinator's calls.** The record rule stays selectable for the sql layer (`BENCH_REGRESS_RULE=record`)
      with its allowance file: it is the parser's code too. The native-only decimal-literal bound goes in at the next
      source change (ruling 68). The helper worktrees of stage S are removed once the owner has confirmed the list,
      `stageS-lexj` excepted.
    - **What follows.** The resync with main, as its own stage (ruling 68): the oracles frozen again, the parser's and
      SQL's twins extended, both gates re-run; Deephaven, `###Lakehouse`, `###DataProduct` and the landing and
      deployed-views SQL family stay Java, listed out of scope; after it the rewriter's walk is memoised over
      `Args::Shared`. Asked of the owner before it starts: the linking mechanism for the Java that stays, the `#P{}`
      and `#I{}` accessors, and where the WebAssembly and Python builds sit in the gate order. Then the compiler and
      plan layers, swapped together, then the server.
    - **Carried open, none blocking.** Causes not found: the first-round fast state of a process's first doors, Rust's
      large-class p95 high state (H2, Trino), why `cameracaptured` ran during one take. Decimal exponents 6e8 and 7e8:
      Rust natively answers, main's constructor gave no result in 180 s. The scope of ruling 68's evidence on the
      23-level rule. The setup ops that are reported and not gated, where Rust does not win 157 of 336 figures.
71. **The resync with main: what the swapped product refuses, and the order of the gates after it** (the owner,
    2027-01-01, five answers). For the swapped product this replaces ruling 68's bullet on what the resync leaves in
    Java: main's Java for these areas is still merged unchanged and is what runs with the flag unset, but under the
    swap it is not run, it is refused.
    - **The owner's reason, in their words (2027-01-01).** "We need to remember the swap under java is temporary. We
      want fully native rust and refusing will give us the cheapest path there while accepting some noise with the
      current swap approach." The swap will never be a production state. So where something of main's is not yet in
      Rust and would not link, or would answer wrongly, under the swap, the default is a placed refusal and a listed
      row; no Java machinery is built to keep it running on the swapped path, and the effort goes to the Rust port and
      its native evidence.
    - **The Deephaven dialect: "Refuse under the swap".** Today a class compiled against main's `AnsiSqlRenderer` dies
      at `new` under the SQL swap (`NoSuchMethodError AnsiSqlRenderer.<init>(Lexicon)`). Ruled: the shadow gains that
      constructor and throws a placed error that names the swap; Deephaven's suites are listed as failing under the
      swap. No generated Java twin of main's render engine, no class-loader split. Asked with three other mechanisms
      read from source and not built (`port-scratch/RESYNC_OVERLAY_LINKS.md`, options D-a to D-d).
    - **The landing and deployed-views SQL family (`batchLanding`, `icebergLanding`, `landingInACatalog`,
      `deployedViews`): "Refuse under the swap, like Deephaven".** Main's twelve dialects override these new
      `SqlDialect` members and the Rust-backed shadows do not, so a call under the swap would get the interface
      default without an error. Ruled: the shadows answer each of these members with a placed error, never the
      default; the suites that land or deploy (ingest, history loads, deployment, deployed access points) are listed
      under the swap until the family is ported to Rust, which stays a later step of the SQL layer (ruling 68).
    - **The `###Lakehouse` and `###DataProduct` section grammars: "Refuse under the swap".** Rust's walk refuses both
      section names with a placed error that names the swap (today it ends in an `IllegalStateException` for a lexed
      section whose grammar is lexable). Their tests and the suites downstream are listed. No hand-back of the section
      to main's Java, no splice in the shadow `PmcdParser`.
    - **The `#P{...}#` and `#I{...}#` accessors: "Refuse under the swap".** Two islands of main's `SpecParser` that
      build `DataProductAccessor` and `IngestAccessor`, legal in any section. Rust's spec parser refuses both with a
      placed error; `DataProductAccessorTest` and `IngestAccessorTest` are listed.
    - **How these are listed (the coordinator).** Each is a behaviour difference by the owner's ruling (main answers,
      the swapped product refuses), under its own class, apart from the error-only rows and from the out-of-scope rows
      of item 5; each refusal is placed and says which selection refuses it; none may be silent. Item 3's list for
      each selection grows by the named suites and is held to equality as before. Not covered by these answers and to
      be settled in the stage's plan: main's named-rendering and lone-statement families, Java objects wrapped around
      a dialect's protected internals (part of the 73 class-to-member pairs of `RESYNC_OVERLAY_LINKS.md`).
    - **The order of the gates: "Both after the server".** Resync, then the compiler and plan layers swapped together,
      then the server, then the WebAssembly build (in place of the TeaVM build of the planner), then the Python build
      (in place of the GraalVM native executable the wheel ships). No WebAssembly or Python work before the server
      gate.
    - **The pin.** Main's tip when the stage starts; at the time of writing `e1ec68ff6f` (#801), 386 first-parent pull
      requests past `5947f98e7b`, 17 past the tip the two surveys read (`677faed55a`). Inside the stage, by ruling 70:
      the parser's `lex` row switches to the p95 of per-item medians; after it, by ruling 68: the rewriter's walk
      memoised over `Args::Shared`.
72. **The resync (stage R): the plan's decisions, and three corrections to ruling 71's text** (the owner, 2027-01-01,
    four answers on the measured plan of step R1; the coordinator's calls beside them). Nothing is merged yet: R1 made
    a trial merge and one build, no test ran.
    - **The crates outside the two signed layers: "Replay now".** The normalizer, model, element, names, builtin,
      platform, types and error crates are replayed to main's behaviour at the new pin inside this stage, their oracle
      stores frozen again, every port target kept live; they are not parked. Measured size on those paths: 132 files,
      +20,407 / -8,372 lines of main's Java, the normalizer re-made. Known cost, stated to the owner: 6 to 10 working
      days more (inferred), and the same crates are replayed again when the compiler and plan stage takes its own pin.
    - **Snowflake's lone statement (`renderAlone`): "Port to Rust".** It is the render of every planned Snowflake
      statement, on the ordinary path of a twinned dialect: a replay item, not a refused area (472 lines of main's
      Java and the `alone` field on the output seam).
    - **The `AccountRights` family, DuckDb's read of `SqlSource.Deployed`, named rendering (`renderNamed`): "Refuse
      all three".** Placed refusals, listed. The first two sit behind refusals already ruled (their callers reach the
      landing code or `deployedViews()` first), so no case is expected to be listed beyond the landing family's; two
      nameless paths of the deployed read are not yet traced. Named rendering is reached from host plans only; if the
      first swapped run lists more than 50 cases for it, the question returns to the owner.
    - **Main's additions to the `###Connection` grammar (database types Deephaven, Kafka, Files; specs Deephaven,
      Kafka, Files, Simulated, Iceberg; auth PreSharedKey): "Refuse under the parser swap".** A placed refusal for the
      new kinds in Rust's connection parser; the classes that declare one are listed under the parser selection.
    - **The coordinator's calls.** `signsIn` and `ofAFunction` are refused with the landing and deployed-views family
      (all their callers are in it; unrefused, an unplaced `NullPointerException` would come before the ruled
      refusal); `landingSessionSetup` is followed by Rust (it is read for every Postgres host plan). The Deephaven
      refusal is thrown as main's own `com.legend.error.NotImplementedException`, which main's loops over every
      database type and the build action `//core:capability_matrix` already handle. A build action that meets a
      refusal under the swap is fixed by the exception's class or listed in a section of its own; it is not a listed
      case. Rust's MIR reader refuses an unknown key (today it drops `raiseText.among` and `quoting.in` without an
      error). Landing-origin inputs in the native SQL store are held by class and count, not rendered, unless their
      count says otherwise.
    - **Corrections to ruling 71's text, read from source in R1.** (1) The section refusal replaces a placed "not a
      known section parser" error at the lite and engine dialects and a SILENT unclaimed record at the platform
      dialect, not an `IllegalStateException`. (2) The accessor refusal fires only where main builds an accessor: a
      legacy `#P{name}#` at the platform door keeps its answer. (3) The landing refusal sits on the 10 (dialect,
      member) pairs main overrides, not on the shadows' base: on the other dialects the default `null` is main's own
      answer, "this database does not land".
    - **What R1 measured (`port-scratch/stageR/PLAN.md`).** The trial merge: 9 conflicts, none in Java. The first
      build: 2,627 of 2,660 actions, 7 failed, all in `//core_rust`. Main's suite: 717 to 790 targets of its own (775
      to 848 with the port's 58). Link rows: 87 class-to-member pairs, 78 of them gone with the ruled refusals; the
      parser's 4 are public members and are fixed. On the SQL path: +19,558 lines of main's Java, 12,386 behind
      refusals, 5,103 on the path Rust must follow, 9 passes and 10 helpers with no Rust twin. Estimate, inferred, a
      lower bound: 8 to 11 working days for the two gated layers, plus the replay above, and 12 to 16 hours of an
      untouched machine on AC for the records and the gates with bench. Every count of listed cases is an upper bound
      by annotation until the first swapped run.
73. **The resync (stage R): the merge is made (step R2); the coordinator's calls on what it showed** (the coordinator,
    2027-01-01; no ruling of the owner's is changed, one is corrected in its letter). The merge commit is `5a3c081dda`
    (parents `454a2c07e6` and main's `e1ec68ff6f`). It is NOT a verified head and is not pushed under the standing
    rule: the baseline of 718 targets belongs to the old pin, and 12 of the port's own targets are red with the flag
    unset until the replay (step R3).
    - **What was checked before accepting it.** Conflicts: the trial's 9, none in Java. Against main at `e1ec68ff6f`
      the merged tree modifies or deletes no `.java` file of main's; the 16 build and tool files it modifies carry the
      port's hunks with the same line counts as before the merge (`core/BUILD.bazel` 3/2, `tools/junit/defs.bzl` 3/1,
      `tools/java_run/defs.bzl` 2/1: the overlay's visibility and the swap on the class path); the 915 deleted files
      are the docs clean-up, the same 915 as before. `bazel build //...` unset: exit 0, 2,662 targets. Unset suite
      (run U1, 168 of 851 rows cache-served): 823 pass, 13 fail, 15 skipped. The 13: ten Rust differential, table and
      generated-file tests of crates not yet replayed, the two entry-point guards, and one target of main's own
      (below).
    - **The first swapped runs (P1 parser, Q1 SQL; both cache-served in part; no evidence, a census).** Parser: 785
      targets pass, 49 fail; 813 cases that pass unset fail in a class that meets a refusal (64 classes, 27 targets).
      By the failure's own text: `###Lakehouse` 628, a connection kind 69, an accessor 26, `###DataProduct` 8; the
      rest fail downstream of one (a class that cannot initialise, another exception type). The per-area figures of
      the hand-back (744, 214, 178, 146) are attributions by class and overlap. SQL: 702 pass, 121 fail; 765 cases
      hold a refusal token (landing 631, Deephaven 110, deployed views 13, named rendering 13, account rights 0,
      deployed read 0). These SQL counts are lower bounds: 2,211 cases stop earlier on DuckDB's lambda spelling and
      424 on the new shape of `jsonArrayAgg.orderKeys` (Rust at the old pin, both replay items), and
      `//core:core_tests_integration_h2` lost its result file (one failure text over JAXP's 100,000 limit; its log has
      648 failures, none with a token).
    - **A refusal never ends as an answer: the exception's class is chosen per area.** Ruling 72 threw
      `NotImplementedException` for Deephaven. R2 threw it for every SQL area. Main's production Java catches that
      class at 50 sites (42 in `core`), and one of them turns the landing refusal into an answer:
      `HistoryPlanner.viewAsks` (`:899`) catches it and returns `null`, so the compile check of a deployed view
      reports 0 errors where main reports 1 (`DeployedViewByEditionTest`, 6 cases, no token). That is a wrong answer
      without an error, which rulings 58 to 63 and 71 do not allow. The rule: step R3 begins with an inventory of
      every catch reachable from each refusal site (the 50, and the catches of `RuntimeException`, `Exception` and
      `Throwable`); where a reachable catch ends in an answer with no token, that area's refusal is thrown with an
      unchecked class the catch does not take (one of the JDK's if one escapes every such catch, else one class in
      `core_rust`), the message and the token kept. Where the catch keeps the message (`HistoryPlanner.named:419`,
      `IngestPlanner.planned:373`, `DeploymentPlanner.queried:1025`) nothing changes. A path that cannot be made loud
      comes back to the coordinator by name. Test code that catches a refusal (`TestBackendsTest`, 1 case) and the
      wasm and native sides of `//wasm:differential_test` and `//python:bindings_test` (main's Java compiled, which
      answers) are listed by name.
    - **Correction to ruling 72's letter: five database types, not three.** Main's `###Connection` grammar adds the
      database types Deephaven, Kafka, Files, Simulated and Iceberg; ruling 72 named the first three and all five
      specifications. All five are refused under the parser swap, as the owner ruled for the new kinds. Size: of the
      69 cases whose failure names a kind, Iceberg 47, Deephaven 13, Kafka 7, Files 2, Simulated 0.
    - **Main's own nondeterministic red at the pin.** `//core:core_tests_integration` fails in the pristine checkout
      of `e1ec68ff6f` 3 runs of 3, each with a different set of `UseCasesTest.answers(Asked)` cases (reviews-789,
      main's #796: the order of tied rows); seen so far: 3322, 3633, 3635, 3637, 3638. The pin is frozen, so the new
      baseline carries it as main's: step R4 runs the target 10 times in the pristine checkout and names the cases
      that ever fail as main's nondeterministic set; those cases are held neither way, every other case of the target
      is held as usual, and a failure outside the set is red. The defect joins the collection offered to main (not
      sent). `//python:ruff_test` and `ty_test` are SKIPPED (incompatible on this machine in pristine main too): the
      new baseline carries SKIPPED.
    - **Named rendering: the stop at 50 is neither tripped nor cleared.** 13 is a lower bound, since a statement that
      fails on the two replay items above never reaches `HostPlans.named`. Order in R3: the lambda spelling, then
      `orderKeys`, then the SQL census again; over 50, the question returns to the owner (ruling 72).
    - **The one silent temporary.** Until its port lands (ruled, 72) the Snowflake shadow answers main's default for
      `renderAlone` and loses the `alone` settings and the lone form. Accepted only because this head is neither
      pushed as verified nor used for evidence; it and every other row of `port-scratch/stageR/TEMPORARIES.md` (T1 to
      T13) are closed before the re-freeze (step R4).
74. **The resync (stage R): the replay in flight (step R3); the coordinator's calls up to the hand-back of 2027-01-02
    03:42** (the coordinator, 2027-01-01 and 2027-01-02; one answer of the owner's is recorded; two questions are put
    to the owner and are NOT decided here). The lead branch stands at `209da9f594` (`bazel build //...` unset: exit 0,
    largely cache-served). It is not a verified head.
    - **Where the unverified heads go (the owner, 2027-01-01: "Separate branch").** Heads of the resync are backed up
      as the work lands to `rust-port-resync` on the fork, by full SHA; `rust-port` stays at `454a2c07e6`, the last
      verified head, until the new baseline verifies. Nothing goes to `origin` or to any `main`. Pushed so far:
      `a1826b6c7c`, `dc24d514f1`, `658cc49264`, `209da9f594`.
    - **The stop rule of ruling 73, reworded.** Ruling 73 said a path that cannot be made loud comes back to the
      coordinator. Its own title is the rule: a refusal never ends as an ANSWER (a value, a plan, a document nothing
      checks). The lead stops only for that. A refusal that ends as another error's words, or as no response, is an
      error-only difference: listed by name on the coordinator's authority, pinned by a test where it can be driven
      (`SwapRefusalReadPathsTest`).
    - **The class each SQL area is thrown with** (`LiteSwapRefusal.Thrown`: `MAINS`, `JDK`, `PAST_EVERY_CATCH`).
      Landing: the JDK's `UnsupportedOperationException`. Measured with the sql swap and the tap over the 13 targets
      of main's that held a landing refusal, plus the server, edge and API targets (735 refusals, 647 stacks; not a
      full suite): the only catch of main's that takes it is `LiteV1Api:578`, which keeps the words and the token;
      main catches that class by name at three places (`SpecParser:1876`, `ModelComposer:159`, `Protocol:3985`), none
      around a dialect call. Deployed views: `LiteSwapRefused`, an `Error`. Driven with the class flipped to
      `UnsupportedOperationException`, `MappedProperties.of` (the `properties` request,
      `wasm/.../planner/Boundary.java:966`) ANSWERED `[id]` on Postgres and DuckDB after `ClassSources:1786` dropped
      the refusal; one answering door decides it. The price, listed by name: an HTTP route that plans a read of an
      access point on a deployment with a history target gets no response (`LiteV1Api.answer:578` does not take an
      `Error`, `JettyTransport$Routes.handle:384-397` closes the connection; the server's log has the refusal and its
      token); pinned by `anHttpReadOfTheAccessPointIsAnsweredByNothing`. Deephaven: main's `NotImplementedException`,
      as ruling 72 had it: no production path answers without the token; `//core:capability_matrix` builds and writes
      `-` for Deephaven's 244 rows, and the only consumer of that document, `//docs:update_dialect_capability_test`,
      is red on the difference and listed by name (`rdeps` of the rule: the other three tests read labels and class
      paths, not the file). Account rights, deployed read and named rendering: unchanged. The parser areas:
      `ParseException`, unchanged (3,433 refusals walked, every production catch keeps the words).
    - **The oracle stores are re-frozen inside R3, not in R4.** The crates outside the two layers cannot be replayed
      against the old pin's answers. The stores are taken from the pristine checkout of `e1ec68ff6f`, three dumps
      each; an ask whose answer differs between any two runs is NOT frozen and is reported by store, with its cause
      and main's source lines (so far: model 584, 306 more, SQL intermediate form 132, and the tap's own input set).
      The causes are owed before R3 closes. `rust/BASELINE.tsv`, the swap references and the lists of ruled
      differences stay in R4. Re-frozen so far: builtin, types, error, model, normalizer, names, front, SQL
      intermediate form; open: element and typed (below), identity, plan, depth.
    - **A list may change in R3 in two cases only.** A stale row leaves because main converged; or rows join an
      EXISTING ruled class, error-only, with evidence per row. Each is named at the hand-back. A new class, or any
      difference in an answer, is the coordinator's at R4. Accepted under it: the parser's suite list 41 to 60 (19
      truncated texts of the retaken suite; same class, same words, main at the end of the last token and Rust at the
      end of the input: ruling 18 part A), and the error catalog's port-only kinds 6 to 5 (main's
      `CompileKind.java:121` holds `MISSING_PROPERTY_IN_HIERARCHY` at the tip). Not yet reviewed, on branches not yet
      merged: the normalizer's list 1,093 to 537 and the names list re-keyed with 9 new rows. The JSON-source set
      leaves the Rust normalizer with its record: main removed `synthJsonSourceMapping` and `withJsonIdentitySets` (0
      uses at the tip).
    - **Refused grammar in the native stores.** An input of a refused area is held by class and by a pinned count in
      each differential (parser: 5,215 asks; accessor 1,162, `###Lakehouse` 3,371, a connection kind 647,
      `###DataProduct` 35), never as a new listed row.
    - **A run with the lid closed is void; the coordinator does not waive it.** The lid closed at 02:19:31 on
      2027-01-02 (AC attached); the machine stayed in dark wake under `caffeinate` and processes ran, but the rule is
      the owner's. Void: the parser-swapped suite P5 (one target lost to a timeout), and the three dumps behind store
      commit `219dc7fcf4` (51 normalizer asks; the three are content-identical). Those store commits may be used on
      scratch branches, flagged, and are frozen only when retaken non-void with identical hashes. Waiting on the lid:
      P5, the SQL-swapped suite, the unset suite, the depth ladder, the identity and plan probes, and the
      named-rendering re-count (ruling 72's stop at 50 is still neither tripped nor cleared). Put to the owner.
    - **Main moved the writing of generated bodies into the type-checker (#742); put to the owner.** At the old pin
      the normalizer wrote the statements of the functions a mapping, an association or a view generates. At the tip
      `FunctionBody.Generated` is a `compiler.spec.BodyWriter`: `write(BodyBuilder)` answers a `TypedSpec`, run by
      `SpecCompiler.compile`, so the body is written and typed in one walk and exists in no untyped form.
      `BodyBuilder` is built on the type-checker (`compiler/spec`: 253 files, 46,678 lines), which is the
      compiler+plan gate. The lead's provisional course: the stores of the normalizer and of the element layer hold a
      marker in place of the body; the old pin's body-writing Rust is parked (36 modules, 326 items, 8,837 lines;
      compiling, unreached, in commits of its own). That departs from the letter of ruling 72 ("replayed now, not
      parked"); the other course pulls the type-checker forward across a gate. The coordinator's conditions on the
      provisional course, whatever the owner answers: (1) the marker carries what main's normalizer still decides and
      that can be read without the type-checker (the writer's kind under a stable name, `BodyWriter.after()`, a record
      writer's components such as `SetWriter`'s `extended` and `mapped` and the view writer's `name`, `ones` and what
      it reads, and the exception of `LiftedViews.unwritten`), and Rust produces it live; the bare `{"@":"Generated"}`
      of commit `789e95f4fd` holds none of that; (2) the typed store is frozen with the bodies, from non-void runs,
      before R3 closes; (3) the row stays open past R3 (T14, beside T10) and is named in R3's end criterion; (4) the
      parked code is listed per function against main's writer site.
    - **Order and limits.** The crates outside the two layers started before the swapped suites of R3 (they sit behind
      the merge of the SQL passes): accepted. After the file-table exhaustion of 2027-01-01 15:34 (`kern.maxfiles`,
      which ended every Bazel server on the machine): one full suite at a time while helpers build. Free disk fell
      from 97 to 75 GiB in 3.5 hours: below 50 no new compile wave or output base, below 35 compile work stops and the
      lead hands back; nothing is deleted but a helper's own scratch.
75. **The resync (stage R): the owner's two answers of 2027-01-02, which overturn two lines of ruling 74** (the owner,
    by question; the consequences are the coordinator's). Ruling 74 put both questions with the coordinator's
    recommendation; the owner chose otherwise on each.
    - **The lid: "Waive for content-only runs".** Ruling 74's "the coordinator does not waive it" is replaced. With
      the lid closed on AC, a run whose result is content only counts: a store dump taken three times with identical
      hashes, and a suite read as pass or fail. So store commit `219dc7fcf4` stands. The waiver is a mode of the run
      tool, not a way round it: `heavy.sh` gets an explicit content-only mode, written into the run's record, which
      does not wake the display and does not void on a `Clamshell Sleep` entry; battery still voids. In a suite run
      under it, a TIMEOUT or an absent row fails the census and that target is re-run alone. Anything timed still
      waits for an open lid: the depth ladder, the fuzz run's timing cells, every benchmark, and the two gate runs of
      step R5.
    - **Generated bodies: "Pull the type-checker forward".** The owner keeps ruling 72's letter: nothing is parked.
      Ruling 74's conditions 2 to 4 on the provisional course fall away, and T14 is not a row left open past R3: it
      closes when Rust writes the bodies. What it means, measured on main at `e1ec68ff6f`: a body writer hands
      AUTHORED Pure to the type-checker (`BodyBuilder.written(ValueSpecification, ...)`: a Pure set's filter and the
      expressions of its lines, `MappingNormalizer.synthM2M:1014-1019`), so the part needed is not `BodyBuilder` and
      the 17 checkers it names but the expression type-checker itself. The class closure of `BodyBuilder` (`jdeps
      -verbose:class -filter:none` over main's jars; an upper bound, by class) holds 237 of the 253 classes of
      `compiler/spec`, 42,044 of its 46,678 lines; the rest of the closure is layers Rust already has (parser,
      protocol, model, names, element, builtin). That is step G of `PHASE3.md` (the typer slice, stages 1a to 1d): it
      has a plan and a frozen oracle (`rust/oracles/typed`, `TypedAnswers`) that no Rust test reads yet, and no Rust
      crate. So the resync now starts step G; it is not a new design.
    - **How the pulled-forward part is held.** Natively, with the flag unset and nothing swapped into the JVM: a
      differential of the Rust type-checker against the typed store re-frozen at the tip, every answer of the store
      (authored bodies and queries as well as the generated ones, since one rule types both), 0 differences, refusals
      both ways, each ruled difference listed. The seven-item bar and the swap of compiler and plan together stay with
      the compiler+plan gate (ruling 71). First work item: the typed store at the tip (its codec stopped at
      `TypedRefusal.error`; a form rule is written, uncommitted work saved as `95d4b47736`); it is content-only and
      may run with the lid closed.
    - **The marker stays, as what it is.** Before the type-checker main's own state is a writer, so the stores of the
      normalizer and the element layer keep `{"@":"Generated"}` in place of a body. Ruling 74's condition 1 (the
      marker carrying the writer's kind, `after()` and its components) is no longer required of the stores: once
      Rust's writers are live, the typed differential holds those choices. The old pin's body-writing Rust (36
      modules, 326 items, 8,837 lines) is not parked but reshaped into body writers over a Rust `BodyBuilder`; until
      then it compiles unreached, listed per function against main's writer site.
    - **Sequencing is put to the owner** (one question: the two signed gates are re-gated while the type-checker is
      being ported, or after it). Until answered, steps R4 and R5 are not started and the plan for step G is written
      but not executed; the rest of R3 goes on.
    - **The agents.** The lead and its four live helpers stopped at about 04:20 on 2027-01-02 on the account's usage
      limit for the model they ran on (it resets 2027-01-07 14:00, America/Puerto_Rico); nothing ran for five hours,
      no process was left. Their uncommitted work was saved by the coordinator as WIP commits, unbuilt and unreviewed
      (`stageR-stores` `95d4b47736`, `stageR-normcore` `77a0b71bf2`). Runs in flight at the stop are incomplete and
      are retaken: the names re-freeze, the depth run of the SQL passes, the probe suites. The work restarts with
      fresh agents on another model, briefed from `port-scratch/stageR` (`RESUME.md`, `TEMPORARIES.md`,
      `helpers3/WAVE6.md`, `helpers3/SEAM.md`) and rulings 74 and 75, in a narrow wave.

Question 13 follows from ruling 1: `SystemDatabase` on `main` is `exec`'s and stays there, so `PHASE3_DESIGN.md` §6's item on it falls away, and so does `PHASE3.md`'s
note that `judge/InstanceIds` stays Java.
