# The normalizer on demand: the measurements (2026-12-16)

The measurements behind the design `docs/designs/2026-12-16-normalizer-on-demand.md`. This page has the baseline (`main`
at `5947f98e`, without PR #322's reader) and the scratch experiments. The design's step 1 adds its own before and after
here.

## Method

- **The model:** the PMCD speed record's (`../pmcd-json-speed-2026-12-15/scripts/make-model.sh`). That is every project
  in `projects/` but timeseries: 3,158,582 bytes, SHA-1 `6bcb0b9a93658cac240c848c3e23b8ff5451b42d`. Its PMCD is lite's
  own `PmcdParser.parseDocument(text, false)` (9,554,024 characters, `NormBench make-pmcd`).
- **The lambdas:** `lambdaReturnType` takes `|1`. `lambdaRelationType` takes
  `|core_party::LegalEntity.all()->project(~[entityId: x|$x.entityId, legalName: x|$x.legalName])`.
- **The JVM:** [scripts/NormBench.java](scripts/NormBench.java) on the build's JDK (Zulu 25.0.4), with `-Xmx6g`. Each
  route runs in a process of its own, 40 runs, and warm is the median of the last 20. Processes alternate A B B A.
- **wasm:** the engine module (`//wasm:engine_planner_dir`, TeaVM 0.15.0) in Node 22.23.5. [scripts/routes.mjs](scripts/routes.mjs)
  times a route on its own, with 10 runs after 2 warm-ups. [scripts/paired.mjs](scripts/paired.mjs) compares two builds
  in one process.
- **Phases and kinds in wasm:** [scripts/WasmBench.java](scripts/WasmBench.java), a module of its own, run by
  [scripts/wbench.mjs](scripts/wbench.mjs).
- **Profiles:** JFR on the JVM (NormBench's `profile` mode: 20 warm-ups, then 1 ms samples over 40 runs), read by
  [scripts/JfrTree.java](scripts/JfrTree.java) and [scripts/JfrIncl.java](scripts/JfrIncl.java). Node's inspector in
  wasm ([scripts/profile.mjs](scripts/profile.mjs)), on a module with TeaVM's names kept
  (`tools/teavm/TeaVmCompile.java`'s `setObfuscated(false)`, never committed), read by
  [scripts/cputree.mjs](scripts/cputree.mjs).
- **Where:** a 4-core, 15 GB shared cloud container. Runs vary by 20 to 40%: compare medians, ratios and the fastest
  runs.

The scratch targets, added to `wasm/BUILD.bazel` for a run and never committed. Copy the two Java files to
`wasm/scratch_normbench/` and `wasm/scratch_normbench_wasm/`, add `legend_java_binary` to the file's `//tools/java:defs.bzl`
load, then:

```
legend_java_library(
    name = "scratch_normbench",
    nullaway = False,
    srcs = glob(["scratch_normbench/*.java"]),
    deps = [":boundary", ":edge_boundary", "//core:edge", "//core:plan_side", "//json"],
)

legend_java_binary(
    name = "scratch_normbench_jvm",
    main_class = "normbench.NormBench",
    jvm_flags = ["-Xmx6g"],
    runtime_deps = [":scratch_normbench"],
)

legend_java_library(
    name = "scratch_normbench_wasm_lib",
    nullaway = False,
    srcs = glob(["scratch_normbench_wasm/*.java"]),
    deps = [":boundary", ":tab", "//core:plan_side", "//json", "//tools/teavm:api"],
)

teavm_wasm(
    name = "scratch_normbench_wasm",
    main_class = "normbenchwasm.WasmBench",
    deps = [":scratch_normbench_wasm_lib", "@maven_teavm//:org_teavm_teavm_classlib", "@maven_teavm//:org_teavm_teavm_jso"],
)
```

## The routes on `main`

| Route | JVM, warm median (two processes) | wasm, median of 10 |
|---|---|---|
| compile (PMCD) | 356, 331 ms | 1,694 ms |
| compile text | 381, 360 ms | 1,691 ms |
| jsonToGrammar | 117, 126 ms | 568 ms |
| lambdaReturnType | 213, 240 ms | 831 ms |
| lambdaRelationType | 189, 205 ms | 813 ms |

The compile routes answer the model's one error, on both: a derived property calls `orElse`, which lite's catalog
lacks.

## Where the time goes

**lambdaReturnType on the JVM, JFR** (share of all samples):
- reading the JSON: 42%;
- `Compiler.compileModel`: 56%. Of that:
  - phase E (`normalizeWithSystem`): 35.8%. The mapping normalizer is 24.6% of it: writing the class and association
    functions 17.8%, its pre-pass 6.0%. Resolving names in the synthesized bodies (E.6) is 8.6%;
  - phase F (`PureModelContext.from`): 12.0%, of which `ModelIntegrity.check` is 9.8%;
  - the door's records to the model: 4.2%;
  - name resolution: 4.3%.

**In wasm, Node's profiler** (share of all samples):
- **lambdaReturnType:** phase E 31.8% and phase F 9.3%, with garbage collection at 18.7% of the samples.
- **compile:** the body checks are 42.2%, and the model's compile (A to F) 23.7%, with garbage collection at 15.2%.

**Phases:** milliseconds a run, the median of the warm half.

| Phase | JVM | wasm |
|---|---|---|
| `Json.parse` | 46 | 186-220 |
| `ModelReader.read` | 48 | 150-154 |
| the door (`Parse.model`) | 8 | 35 |
| `NameResolver.resolveAlongside` | 9 | 36 |
| `ModelNormalizer.normalize` (E) | 67-76 | 263-275 |
| `Compiler.compileModel(records)` (A to F) | 105-119 | 414-488 |

**The body checks by kind:** every function `Compiler.bodyFailures` checks, timed alone over a fresh model each round.
On the JVM this is the median of three processes of 30 rounds, which ranged widely (the class functions 112 to 179 ms).
wasm used lite's edition, because the scratch module carries no engine edition.

| Kind | Functions | JVM | wasm |
|---|---|---|---|
| `$class$` | 893 | 154 ms | 600 ms |
| `$prop$` (146 refused) | 1,211 | 25 ms | 100 ms |
| `$assoc$` | 455 | 16 ms | 64 ms |
| `$constraint$` | 348 | 4.5 ms | 19 ms |
| `$view$` | 50 | 4.3 ms | 17 ms |
| the user's functions | 44 | 0.5 ms | 1.6 ms |

**The class functions by the mapping's shape:** JVM, 20 rounds, `NormBench census`.

| Shape | Sets | Total | Each |
|---|---|---|---|
| columns only | 378 | 14.2 ms | 0.04 ms |
| columns and enumeration columns | 27 | 2.9 ms | 0.11 ms |
| a join navigated | 370 | 61.2 ms | 0.17 ms |
| `~filter`, `~distinct` or `~groupBy` | 111 | 53.4 ms | 0.48 ms |
| embedded | 5 | 1.3 ms | 0.25 ms |
| other (unions, extends, implicit sets) | 86 | 12.5 ms | 0.15 ms |

The model has 1,114 joins, 225 filters, 50 views and 734 tables. Its 55 mappings hold 7,179 column property
mappings, 930 join property mappings, 284 join-terminal columns, 74 enumeration columns and 7 embedded ones.

**E.6** (`NormBench e6`, JVM) spends 17.0 to 34.3 ms on the class functions, 1.8 to 4.7 ms on the association
functions, and about 2 ms on the rest. On the derived properties (1,211) and constraints (348), as lifted before E.6,
it changes no body.

## The scratch experiments

Each experiment is a one-line change to a build, never committed: answers checked, then reverted.

1. **No mapping functions written.** In `MappingNormalizer.normalize`, each legacy mapping is skipped after its
   pre-pass. `lambdaReturnType` and `lambdaRelationType` answer the same.

   | Measure | `main` | not written |
   |---|---|---|
   | wasm lambdaReturnType, 12 pairs | 794 ms | 603 ms (1.32 times; faster in 11 of 12) |
   | wasm lambdaRelationType, 12 pairs | 823 ms | 584 ms (1.44 times; faster in 11 of 12) |
   | JVM lambdaReturnType, fastest | 200, 187 ms | 132, 132 ms |
   | JVM lambdaRelationType, fastest | 193, 189 ms | 132, 131 ms |
   | phase E, JVM | 67-68 ms | 18-19 ms |
   | phase E, wasm | 263 ms | 57 ms |
   | A to F, JVM | 105-111 ms | 56 ms |
   | A to F, wasm | 414 ms | 192 ms |

2. **No class or association function type-checked.** In `Compiler.bodyFailures`, names holding `$class$` or `$assoc$`
   are skipped.

   | Measure | `main` | not checked |
   |---|---|---|
   | wasm compile (PMCD), 8 pairs | 1,615 ms | 907 ms (1.84 times; faster in 8 of 8) |
   | wasm compile text, 8 pairs | 1,410 ms | 771 ms (1.81 times; faster in 8 of 8) |
   | JVM compile, warm median | 348, 351 ms | 257, 248 ms |

## The two new compile rules, against legend-engine (2026-12-17)

Step 1 refuses two kinds of model `main` mostly compiled: a join a database declares with one table and no `{target}`,
none, or more than two (`main` refused one a mapping used, at compile); and a relational set with no main table to name
or infer where neither upstream finds one (`main` refused it at compile where an XStore end needed it). After the third
audit, each rule's shapes
were run through legend-engine 4.145.0's compiler (`//tools/engine-runner:testable`) and lite's `Compiler.compileModel`,
one model each ([probes/engine-check/](probes/engine-check/)): **18 of 18 verdicts match.** The join refusals are in the
same words; the main-table refusals name the class (`'Person'`, legend-pure's words) where legend-engine names the set
id (`'p'`), CompileKind's choice before this PR.

| Probe | The shape (the rest of the model valid) | legend-engine | lite |
|---|---|---|---|
| `j01_no_table` | `Join Nothing(1 = 1)` | refused | refused |
| `j02_three_tables` | a join over PERSON, FIRM and CITY | refused | refused |
| `j03_default_schema` | `PERSON.ID = default.PERSON.FIRM_ID` | refused | refused |
| `j04_function` | `equal(PERSON.FIRM_ID, FIRM.ID)` | compiles | compiles |
| `j05_one_table` | `PERSON.ID = PERSON.FIRM_ID` | refused | refused |
| `j06_target` | `PERSON.ID = {target}.FIRM_ID` | compiles | compiles |
| `mt01_empty` | a set with no property mapping | refused | refused |
| `mt02_inline_only` | only `firm() Inline[f]` | refused | refused |
| `mt03_embedded_cols` | only an embedded block reading PERSON | compiles | compiles |
| `mt04_literal_only` | only `name: 'x'` | refused | refused |
| `mt05_pk_and_join` | `~primaryKey` on PERSON, and a join | refused | refused |
| `mt06_groupby_join` | `~groupBy` on PERSON, and a join | refused | refused |
| `mt07_extends` | extends a set with a main table; its own, a join | compiles | compiles |
| `mt08_otherwise` | an embedded block reading PERSON, otherwise a join | compiles | compiles |
| `mt09_local_only` | only a local property reading PERSON | compiles | compiles |
| `mt10_enum_column` | only an enumerated column | compiles | compiles |
| `mt11_join_terminal` | only `name: @PersonFirm \| FIRM.LEGAL` | refused | refused |
| `mt12_only_joins` | only a join | refused | refused |

## Where each mapping error is raised: the probes

The [probes](probes/) are a two-class model, one error planted in each. The lite columns come from NormBench's `probe`
mode. The legend-engine column comes from 4.145.0's compile through the engine runner (`//tools/engine-runner:testable`).

| Probe | lite: model (A to F) | lite: compile route | lite: lambdaReturnType | legend-engine compile |
|---|---|---|---|---|
| `ok` | compiles | 200 | 200 | compiles |
| `unknown-column` | compiles | 400, typing `p::M$class$p::Person` | 200 | refused: "Can't find column 'NAMEX'" |
| `unknown-join` | refused in E | 400 | 400 | refused: "Can't find join 'PersonFirmX' in database 'Db'" |
| `unknown-table` (main table) | refused in E | 400 | 400 | not run |
| `unknown-enum-mapping` | refused in E | 400 | 400 | not run |
| `unknown-property` | refused in E (validation) | 400 | 400 | not run |
| `type-mismatch` (column against property) | compiles | 200 | 200 | compiles |
| `dyna-type-error` (expression against property) | compiles | 400, typing the class function | 200 | compiles |

## The spikes before step 1 (2026-12-16, after the sign-off)

1. **Where each error of the expansion goes:** [ERRORS.md](ERRORS.md).
   - 21 name checks and 20 structure checks move into the record.
   - 13 of lite's gaps, today raised as model errors, go to plan time.
   - About 45 errors are already "not supported yet" refusals; the association mappings' ones stop failing a strict
     compile.
   - 13 errors are bugs.
2. **A later expansion is the same expansion.** For the spike, a scratch hook in `MappingNormalizer.normalize` (never
   committed) re-runs each mapping's `normalizeMapping` after the model is built: phase F has indexed it, the
   platform's elements are in, every other mapping is expanded. It then compares the compiled mapping and its
   functions with phase E's (NormBench's `spike2` mode).
   - On the benchmark model, 56 mappings (its 55 and the platform's) are the same.
   - On the projects with the 226 stress files of `core/src/test/resources/stress/`, 263 mappings are the same. This
     model fails a strict compile on an M2M explosion, one of the 11 gaps above, so the spike built it tolerantly, as
     lite's tests do.
3. **Readers of mappings, and models shared across threads.** Every reader of a compiled mapping or its functions goes
   through the one index (`ModelBuilder`): `findMapping`, `findFunction`, `mappings()`, `functions()`. Step 1 expands
   there. Three readers want names, or every function, and must not expand anything:
   - the element names (`elementFqns`, behind the typer's `isPackage`, the islands and lineage);
   - the declaration and implementation tables, which each model builds over every function at its first typed call.
     A function added later reads as a body there, as `UserCallInliner` already treats a missing row;
   - phase F's integrity check.

   A compiled model is shared only through `HeldModels`, one thread at a time per model, and through the platform and
   library layers. The platform layer holds one mapping (`meta::lite::metamodel::MetamodelMapping`), so those layers
   are expanded whole when built.

## Step 1: the results (2026-12-16, PR #323)

Step 1 is the record (every reference and structure check of the census, in phase E's pre-pass, on every route) and
the expansion on demand (a legacy mapping's binding table and functions written at the first lookup that needs them).
The compile route still expands every mapping and types every body; step 2 checks the mappings' code in place instead
(its plan and the research behind it: [STEP2.md](STEP2.md)).

**Same answers.** The five routes answer the benchmark model byte for byte as `main` (`381bd615`, PMCD reader #322
included) does. Counted with a temporary print in the index (never committed): `lambdaReturnType` and
`lambdaRelationType` expand no mapping; compile and compile text expand all 55.

**wasm,** the engine module, `main` against step 1's final commit (`9eae5fb0`, after both audits' fixes; the answers
byte for byte the same), 10 pairs: in one Node process ([scripts/paired.mjs](scripts/paired.mjs)), and in one Chromium
158 tab ([scripts/chrome-paired.mjs](scripts/chrome-paired.mjs)), each module its own instance, as in Node. The
times are each module's median; "pairs" is the median of the ten pairs' ratios, `main`'s time over step 1's (above 1,
step 1 is faster), and "faster" the pairs step 1 won, so it can differ from the medians' own ratio:

| Route | Node: `main` | step 1 | pairs | faster | Chrome: `main` | step 1 | pairs | faster |
|---|---|---|---|---|---|---|---|---|
| lambdaReturnType | 479 ms | 369 ms | 1.41 | 10/10 | 291 ms | 201 ms | 1.48 | 10/10 |
| lambdaRelationType | 498 ms | 333 ms | 1.41 | 10/10 | 346 ms | 235 ms | 1.47 | 10/10 |
| compile | 1,229 ms | 1,209 ms | 1.03 | 7/10 | 733 ms | 738 ms | 1.00 | 5/10 |
| compile text | 1,181 ms | 1,249 ms | 0.93 | 3/10 | 918 ms | 967 ms | 1.04 | 6/10 |
| jsonToGrammar | 231 ms | 238 ms | 0.96 | 3/10 | 183 ms | 199 ms | 0.96 | 3/10 |

A module's place costs a few percent: jsonToGrammar, which no change of step 1 reaches, reads 0.99 in Chrome with the
two modules swapped (163 against 162 ms), so the second module's place, step 1's here, reads a little slow. The audits'
fixes (the database's join check in phase F, the record's further checks) cost the type routes 1.9% and 2.4% by the
pairs' median ratio (Node, step 1 before them against after, 10 pairs, `paired.mjs` over the modules of `4f8338ab` and
`9eae5fb0`: lambdaReturnType 309 against 310 ms, the pairs 0.981, after faster in 4 of 10; lambdaRelationType 306
against 323 ms, the pairs 0.976, after faster in 3 of 10; each run's summary line:
[results/step1-final-timings.txt](results/step1-final-timings.txt)). Before them, at `4f8338ab`, Node gave 559 against 359 ms and 590 against 377 ms on a slower
container.

**JVM,** at `4f8338ab`, before the audits' fixes, warm medians of two processes each, alternating A B B A (the fastest
run of each process in brackets):

| Route | `main` | step 1 |
|---|---|---|
| lambdaReturnType | 187, 171 ms (146, 149) | 136, 159 ms (100, 138) |
| lambdaRelationType | 153, 155 ms (140, 142) | 130, 165 ms (102, 107) |
| compile | 306, 324 ms (276, 267) | 356, 340 ms (269, 278) |
| compile text | 373, 375 ms (325, 332) | 385, 380 ms (331, 347) |

The JVM's compile medians swing by 10% between runs here: six more processes gave `main` 304, 301, 292 ms and step 1
331, 319, 331 ms, with the fastest runs equal (272 to 281 ms against 277 to 278 ms), and a further pair 315 against
309 ms. On the compile route, step 1 adds the record (about 5% of the route under JFR: the set walks, the association
ends' injection and the column check) and removes nothing yet, so it stands about level with `main`; the expansion
reads the record's injected view rather than computing it again (the record's second-largest cost). Phase E alone
(NormBench's `phases`, 30 rounds): 68 and 90 ms on `main`, 43 and 30 ms with step 1.

**What moved** (the census's predictions, `ERRORS.md`): a model with one of lite's gaps compiles and its class, set or
association is refused when a query needs it (register S1 amended, S21); an unknown column ("Can't find column", read
by a property mapping, behind a join, in `~groupBy` or in `~primaryKey`), and a mapping's table in a database the model
lacks ("Can't find database"), are refused on every route; an XStore or ModelJoin mapping of an undeclared association
is refused as "Can't find association" rather than as a gap; an association mapping's unknown join is refused on any
of its lines; a join that names one table and no `{target}`, none, or more than two is refused when the database is
checked, used or not, in legend-engine's words, its tables counted as both upstreams count them, a join navigation's
terminal not among them (the user, 2026-12-17: "yeah that is a user error so should be compile error right?"); a
relational set with no main table to name or infer and no set to extend (one mapping only joins, say) is refused at
compile in legend-pure's words where neither legend-engine nor legend-pure finds a table (no column read directly,
outside a join navigation), as both refuse it, where `main` refused it when a query used it, or at compile in its own
words where an XStore end needed it; a join between a view and the table the view reads, which legend-engine compiles
and `main` refused at compile, compiles, and its set is refused when a query reads the class, a gap of lite's (the
second and third audits of PR #323, 2026-12-17). In legend-engine's corpus, 12
source files that lite dropped load now (the reference lane's re-bless,
`docs/gates/log/2026-12-16-the-reference-lane-re-blessed-the-normalizer-on-demand-step-1.md`).
