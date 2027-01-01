# Compiler pipeline performance: the homework (2026-12-19)

The brief (the user, 2026-12-19, through the fidelity session): look at the compiler pipeline's performance, clean sheet,
built for speed; make the parser, normalizer and typer fast before any caching; measure Studio's five routes on the JVM
and in Chromium, and compare both hosts again after every change. Node was dropped as a measure on 2026-12-19 (the
user: "Should we care about node at all?"): nothing shipped runs the engine module in Node, and Node 22's V8 (12.4) is
about three and a half years older than Chromium 158's.

## The answer

- **Section 2's numbers reproduce** within noise (below).
- **No phase dominates.** The compile route's time splits into the JSON read, the normalizer, the body checks, phase F and
  name resolution, each 6 to 30%. Inside each phase the profiles are flat too: on the compile route no function's own
  time is over 9% (the JSON parser's `parseString` takes 12 to 15% of lambdaReturnType and jsonToGrammar).
- **In the browser every phase is 2 to 3 times the JVM's**, and on top of that the collector takes 13 to 15% and the
  JavaScript string's copy into the module 4 to 8%. That is systemic, not one phase: allocation, and virtual calls
  through TeaVM's dispatch thunks (`X::m@caller`: a cast and a call). The class library is not the gap itself: its own
  time is 31% of the compile route in Chromium and 42% on the JVM (hash maps 9% and 16%), so lite's code leans on
  string-keyed maps and strings on both hosts.
- **What a user feels most is the first request on a fresh page:** 3 to 3.5 times a warm one (compile 1,044 to
  1,230 ms against about 360; lambdaReturnType 866 to 1,068 against about 265). It is V8's lazy compilation and
  tier-up, not lite's code. One small request at load (a 42 KB model, about 450 ms in the background) halves it.
- **Measured and not taken:** Binaryen's `wasm-opt` (no gain open-world; closed-world breaks the module), and scanning a
  `char[]` copy of the text (the copy costs what it saves).
- **A bound model's lookups are not a speed fix; a rebuild of the middle is not measured** (2026-12-20, below):
  answering the middle's lookups from bound tables, measured in place, saved 5 to 8 ms in Chromium, about what the swap
  paid to build its tables twice a compile (8.6 ms), and no route moved beyond noise. By the steps' marks, what a
  rebuild would save lies between a net loss and about 64 ms in Chromium (every step it removes or shrinks gone whole,
  about 17% of a compile from JSON); only a rebuilt step would place it.

## The numbers reproduced (`main` at `ba622783`)

The model, the PMCD and the lambdas are the brief's, byte for byte (`make-model.sh`, SHA-1 `6bcb0b9a…`; with `orElse`
rewritten, 3,167,604 characters; the PMCD 9,615,087). Every route answers 200 on both hosts.

| Route | JVM (8 processes of 60, warm medians) | Chromium 158 (20 pairs, both medians) | Node 22 (20 pairs) |
|---|---|---|---|
| compile, JSON | 118 to 127 ms (median 123) | 322, 323 ms | 431, 437 ms |
| compile, text | 175 to 184 ms (median 178) | 385, 393 ms | 512, 521 ms |
| jsonToGrammar | | 194, 206 ms | 263, 264 ms |
| lambdaReturnType | | 238, 253 ms | 325, 330 ms |
| lambdaRelationType | | 240, 243 ms | 339, 341 ms |
| lite's `model/check` (every relational set typed) | 381 ms (one process of 30) | 915 to 940 ms | |

legend-engine's row was not measured again: it does not move with lite's changes.

## Where the time goes

**The phases**, milliseconds a run (NormBench's and WasmBench's `phases`, the warm half's mean; the read as the routes
read today, through the cursor over the text):

| Phase | JVM | wasm in Chromium | wasm / JVM | JVM allocates |
|---|---|---|---|---|
| reading the PMCD into records (`ModelReader.read`) | 42.8 | 89.8 | 2.1 | 22.1 MB |
| records to the model (the door) | 6.4 | 19.5 | 3.0 | 5.9 MB |
| name resolution | 8.2 | 24.7 | 3.0 | 5.8 MB |
| the index (`ModelBuilder.from`) | 1.4 | 1.5 | | 0.9 MB |
| the normalizer (E: the mappings' records and checks) | 25.7 | 69.7 | 2.7 | 26.1 MB |
| phase F (`PureModelContext.from`; its integrity check) | about 9.7 | about 22 | 2.3 | about 13 MB |
| the body checks, legend-engine's edition | about 23.4 | about 73 | 3.1 | about 25 MB |
| the JS string copied into the module | | about 14 | | |

**The routes' profiles in Chromium** (shares of the busy samples; the collector cannot be given to a phase):

| Phase | compile | text | lambdaReturnType | jsonToGrammar | `model/check` |
|---|---|---|---|---|---|
| reading the JSON | 21.8% | 6.3% | 28.1% | 35.6% | |
| parsing the text (the door) | | 22.6% | | | 9.2% |
| records to the model | 3.6% | 6.1% | 4.7% | | 2.1% |
| name resolution | 5.6% | 5.3% | 7.4% | | 2.0% |
| the normalizer (E) | 17.4% | 15.7% | 24.2% | | 6.3% |
| phase F | 9.9% | 9.4% | 14.6% | | 3.8% |
| the body checks | 23.6% | 20.9% | | | 63.4% |
| printing the text | | | | 41.0% | |
| the JS string in | 4.4% | 1.4% | 5.4% | 8.0% | |
| the garbage collector | 13.0% | 11.5% | 14.7% | 13.7% | 9.0% |

The JVM's (JFR, inclusive): compile is 32% reading, 22% normalizing (the mapping pre-pass 17%), 23% checking bodies,
12% phase F (the integrity check 10%), 7% resolving names, 5% the door; lambdaReturnType is 41% reading.

**Inside the JSON read** (`scan`, milliseconds a run):

| | JVM | wasm in Chromium |
|---|---|---|
| a bare scan, nothing kept | 25.5 | 29.9 |
| every key and string read through the table | 31.2 | 43.4 |
| the records (the whole read) | 45.6 | 76.1 |
| a plain `charAt` loop over the text | 9.8 to 10.7 | 25.7 |
| `toCharArray`, then a loop over the array | 8.3 + 3.8 | 14.1 + 14.6 |

So in wasm the readers are the largest part (about 33 ms over the walk; 14 on the JVM); the scanner is near what a
`charAt` loop costs; a `char[]` loop is 1.75 times faster than `charAt` there, but copying the array costs a pass.

**Hot spots named by the profiles** (Chromium, the compile route unless said):
- the text route's `Json$Parser.finishString`: the request's 3 MB `code` string, escaped, appended one character at a
  time: 5.5% of the text route in Chromium, 6.7% self (8.0% inclusive) on the JVM;
- jsonToGrammar's `String.join`, which reaches TeaVM's `AbstractStringBuilder.insert` a character at a time
  (`append(CharSequence)` is not among the appends lite's class library fixed on 2026-12-15): 9.6% of the route, and
  the builders' growth (`Arrays.copyOf`, `ensureCapacity`) 5.5%;
- `String.equals`: 4.7%. Its callers are the hash maps' lookups and the readers' switches on a key, whose `case`
  literal is never the parser's instance of the key, so each match compares every character;
- `SignatureMangle` (`segment`, `mangle`): 2.2%, a function's id spelled anew by each table keyed by it (the index,
  the integrity check, the declaration and implementation tables, the function compiler);
- the class library's own time: hash maps and sets 8.6%, `String` 8.2%, lists and their iterators 3.8% (`size` and
  `get` through dispatch thunks), streams 2.6%, `List.copyOf` 1.6%; 31% in all. On the JVM it is 42%, the hash maps 16%,
  spread over many callers (none over 2%: `put`, the index's `SymbolTable.resolveId`, sets' `add` in the walks);
- the typer (lite's `model/check`): flat, its largest own costs `String.equals` 2.0%, `InferenceKernel.resolve` 1.4%,
  `RelationType.firstRepeatedName` 1.3%, `TdsLegacy.matches` and `NativeFn.Member.matches` 1.3%.

## The spikes

1. **Binaryen 132's `wasm-opt`** on the production module (`version_132`, its Linux release, SHA-256
   `195ddc94…`). Open world, `-O2`: the module 10,179,980 to 9,086,813 bytes, every answer the same (nine questions,
   three of them refusals), and no faster in 12 pairs in Chromium (the pairs' median ratios 0.95 to 1.07 by route).
   Closed world (`--closed-world -O2`): every route traps (`unreachable`) in the export's wrapper; closed world assumes
   no module object comes back in from JavaScript, and TeaVM hands Java objects to JavaScript as `externref` and takes
   them back. Not taken.
2. **The first request on a fresh page** (production module, three fresh pages a route, six runs each):

   | Route | first request | then | module load |
   |---|---|---|---|
   | compile, JSON | 1,044 to 1,230 ms | 332 to 436 ms | 147 to 200 ms |
   | compile, text | 1,097 to 1,208 ms | 379 to 503 ms | |
   | jsonToGrammar | 335 to 378 ms | 193 to 233 ms | |
   | lambdaReturnType | 866 to 1,068 ms | 252 to 345 ms | |
   | lambdaRelationType | 872 to 1,037 ms | 250 to 351 ms | |

   With one compile, lambdaReturnType and jsonToGrammar of a 42 KB model first (core-types and core-party; about
   450 ms), the first compile took 622 and 658 ms and the first lambdaReturnType 410 and 474 ms; six such rounds first
   (about 600 ms), 565 to 580 and 374 to 395 ms.

3. **Three local fixes, measured after the list was drawn, none worth a change alone:**
   - the parser's loops on locals, the string table keeping each string's hash beside it, and `finishString` copying
     each run of plain characters at once: on the JVM the scan read 18.6 and 22.6 ms before, 19.0 and 18.2 after, the
     whole read 35.5 and 40.7 before, 38.7 and 35.7 after, the text route's 3 MB string 17.3 and 17.6 ms before, 19.4
     and 17.8 after, and the text route 187 ms before, 186 after (4 processes each): no change. In Chromium the scan
     read 29.4 and 30.6 ms before, 27.3 and 27.1 after (8% faster), the whole read 76.8 and 76.9 before, 75.2 and 74.7
     after (2%); the routes, 16 pairs: compile 1.031 (faster in 12), text 1.004, the others 0.998 to 1.027. Both
     compilers already keep the fields in registers, and the JDK's per-character append is tight;
   - TeaVM's builder appending a string's range at once: `String.join` reaches `insert` a character at a time, 24 ms a
     run of jsonToGrammar's profile, and 12 ms after; the route 1.027 by the pairs (faster in 10 of 16);
   - the per-request work that does not scale with the model: a one-class model compiles in 4 ms on the JVM and its
     lambdas type in 1 ms, so at most 3% of the benchmark model's compile. Of it, the declaration and implementation
     tables over the platform's functions, rebuilt for each model (`PureModelContext.declarations`), are 3.5% of the
     compile route on the JVM.

   Summed over Chromium's compile profile: TeaVM's dispatch thunks (`@caller`) are 5.7% of the samples, the lambdas'
   own bodies 4.9%, `java.util` 20.8%, strings and builders 9.7%, the collector 12.9%.

## Symbols: the function-identity spike (2026-12-20)

The user, 2026-12-19: "How would we expertly fix the complie time / We used to have string interning with a symbol
table / Do we need to see how hard it would be to get rid of all strings". What strings cost, and a first slice:

- **Today's symbol table** (`compiler/SymbolTable`) interns a name to an id for storage, but every caller looks up by
  the `String`: a hash map probe, a compare and an unboxing a lookup. The design that had references as interned ids
  and "no string lookup of model elements downstream of the type-check boundary" (`docs/pipeline-invariants.md` 1.3
  and 1.4, after rustc's ids) was written for the frozen engine module and was never carried into the core.
- **What strings cost** (self time, the warm routes): hashing and comparing names 5.7% of the JVM's compile, 6.4% of
  Chromium's; building and cutting names 3.2% and 2.4%; hash maps and sets, mostly keyed by names, 17.5% and 8.6%. In
  all 26% of the JVM's compile (33% of lite's `model/check`) and 17% of Chromium's (15%). Time under a lookup by name:
  20.5% of the JVM's compile, 12.1% of Chromium's (TeaVM inlines some of those frames away).
- **How much code:** in the layers the compile routes run (protocol readers, model, compiler, normalizer), about 1,950
  maps and sets keyed by a string, 940 uses of an element's full name, 280 lookups by name and 140 places that build or
  cut a name with `::`, over about 600 files.
- **The slice, function identity** (branch `claude/symbols-spike`, never to merge, on `main` `61d172eb`):
  - a declaration's id spelled once (kept by the declaration's identity): no measurable gain. The JVM's compile 117
    against 118 ms (one process of 100 each); Chromium within noise;
  - the declaration and implementation tables, which a model builds whole at its first typed call over its 3,096
    functions (1,028 the catalog's, 2,068 the model's and the platform's Pure), cost 5.9 ms on the JVM (8.7 ms in a
    slower hour) and 8.3 to 10.8 ms in Chromium. Answered when asked instead, they answer as the whole tables do on
    every one of the benchmark's 3,096 ids and 2,645 names: the change below.
- **What it says:** at this site the cost was eager work, done whole for every request, not the strings. Property
  lookup is not the next slice it looked like: of the 4.7% of the JVM's compile under `findProperty` and
  `propertyType`, 2.2 points are the class compiles `findProperty` is the first to ask for (once a class, phase F's
  work), and most of `propertyType`'s 2.0 is asked by the normalizer's mapping validation (the fidelity session's
  code); what a flattened table would save is under a point (2026-12-20, the compile route's JFR file).

## The function tables answered when asked (2026-12-20)

- **What changed.** A model's declaration and implementation tables were built whole at its first typed call: 3,096
  functions, every id spelled, every row decided. A compile asks 72 of those rows, all the model's own. Each table now
  answers when asked: one id's declaration or row, one name's overloads, worked out the first time and kept, as of the
  same moment as before (the functions the index met before the table's first question: a mapping expanded later is
  in neither, as before). A whole view (`ids`, `rows`, `dangling`, `conflicts`) builds the whole table; no product
  code asks one of a model's table.
- **The shape.** A table built whole is an immutable value, as on `main`; the table answered when asked is its own
  class. The catalog's declaration table is built once a process and the lowering's catalog-only table reads it (it
  built its own copy before). The registrations' rules are derived when a table is made (0.08 ms on the JVM), so
  nothing is cached across requests.
- **Exact:** on the benchmark model every id and name answers as the whole tables do (`NormBench verify-tables`); the
  unit tests hold the same over hand-made tables and two compiled models (`AskedTables`).
- **Why on demand:** the tenets' test (`docs/TENETS.md`): no compile-time check read a model table's whole reports, and
  the whole build cost every request 6 to 11 ms for rows nobody asked. The design, signed off by the user's "Do the on
  demand" (2026-12-20): `docs/designs/2026-12-20-function-tables-on-demand.md`. It answers the question approach 3 of
  the typer's design left to the user (#325, `docs/designs/2026-12-16-typer-hotspots.md` on its branch: eager or on
  demand), done its own way: a model's whole views still build its whole table, when asked.
- **Measured** (`main` at `15ccffc6` against the change; the time on `main` over the change's, the pairs' median, and
  in how many pairs the change was faster; above 1 the change is faster). Chromium: the change as it lands, two runs of
  40 pairs in a noisy hour, and the version before it, a 30-pair and a 40-pair run in a quiet one; the JVM: the version
  before, the warm medians of four alternating processes each:

| Route | Chromium | Chromium, the version before | JVM |
|---|---|---|---|
| compile JSON | 1.020 (24 of 40), 1.011 (22) | 1.026 (23 of 30), 1.027 (29 of 40); 305 to 303, 279 to 272 ms | 108 to 103.5 ms |
| compile text | 1.047 (27), 1.055 (31) | 1.024 (21 of 30), 1.027 (32 of 40) | within noise |
| lambdaReturnType of a lambda that calls `core_fx::convert` | 1.036 (25), 1.036 (27) | 1.024 (25 of 30), 1.021 (29 of 40); 236 to 230, 216 to 211 ms | 88 to 78.5 ms |
| jsonToGrammar; lambdaReturnType of `\|1`; lambdaRelationType (no table asked) | 0.994, 0.987; 1.006, 1.001; 0.994, 1.007 | 1.001, 1.000; 0.999, 0.983; 1.003, 0.995 | `\|1`: within noise |
| lite's `model/check` | 1.062 (26), 1.030 (25) | 1.007 (17 of 30), 1.022 (27 of 40) | not measured |

  The version before recorded every function the index met, on every request, in an identity map (in TeaVM's, an entry
  object and a boxed place each): `|1`, which asks no table, came out 1 to 2% slower in all three of its runs. The
  index now records only the functions it meets after a table's first question, and `|1` is flat.

## Text in and out (2026-12-20, #399)

- **What changed.** Lite's class library joins over a list as the JDK does (each element copied once into a result of
  their exact length, where a builder of 16 characters grew by copying and took each element a character at a time),
  and appends a character sequence's range by copying a string's or a builder's characters at once. The lexer reserves
  a token for every 6 characters, not 3: model text runs 7 to 21 characters a token (the benchmark 9.4; 338,334 tokens
  where 1,055,868 were reserved), code-dense text about 3 (the timeseries library 3.2); its line table is one pass.
- **Measured** (`main` at `2be367d2` against the change; Chromium, two runs of 30 pairs, the time on `main` over the
  change's): jsonToGrammar 1.122 and 1.139 (faster in 23 and 29 of 30 pairs, 205 to 185 ms); compile from text 1.058
  and 1.038; the JSON routes flat (0.992 to 1.010). The lexer's part alone measured no time change in Chromium (the text
  route 1.017 and 0.984); on the JVM, tokenizing the benchmark text allocates 20.0 MB on `main` and 13.6 MB after, the
  text's whole parse into the model 62.4 and 57.8 MB.
- **Measured and not taken, the same day:**
  - the JSON read over a `char[]` copy of the request: the copy (`new char[]` and `getChars`) costs 14.0 ms in wasm and
    a pass over it 18.0, against 35.0 for a pass with `charAt`: about 3 ms a pass, for 19 MB more garbage a request;
  - the readers' keys matched by identity: the parser's string table seeded with the 551 literals the readers switch on
    (keys and `_type`s), for at most the 1.9% of compile `String.equals` takes in wasm: a hand-kept list; and interning
    the keys instead would grow a process-wide pool with each request's strings;
  - name resolution's copies: it already gives back every unchanged element as itself (all 455 associations, 55
    databases, 54 of 55 mappings, 51 enumerations); its 6.4 MB a request is the classes' and functions' bodies, whose
    bare function names it qualifies (901 of 906 classes, all 44 functions);
  - the platform's own functions' signatures typed once a process: under 1.7% of the JVM's compile is the function
    compiler, the platform's share of it smaller still, for a cache of the process to register;
  - compile errors without a Java stack (#329's): the benchmark model compiles clean, and no exception's cost shows in
    its profiles (0.0%); it pays where bodies fail.

## The bound model, side by side (2026-12-20, `main` at `cd91f220`)

The user, 2026-12-20, on a property index this session was about to add beside the classes: "it does sort of feel like
yet another cache if it's not how we store classes? What is the right clean sheet expert way to do all of these
optimizations?", then "Also measure it in wasm please". The index was dropped; the spike measures the clean way instead.

- **Why a site at a time does not pay.** The lookups by name are spread thin (no site over about 2%; a flattened
  property table saves under a point, above), and each fix adds a table keyed by a name beside records that cannot
  answer: a cache in all but name. A class has four shapes a request (the JSON record, the door's, name resolution's
  copy of 901 of the 906 classes, phase F's `TypedClass`), and "property p of class C" two implementations,
  `KnowledgeLayer.propertyType` (E) and `PureModelContext.findProperty` (F), which search in different orders (a
  class's association ends before its superclasses in one, after them in the other).
- **The spike** (`scripts/bindspike/`; the wasm module compiles the same `Bind.java` in `WasmBench`'s package): from
  the door's output, one pass gives every element a dense id and a second binds every name in the declarations and
  mappings once. A class gets its superclasses, its property types, its association ends and its member table (its own
  properties, its association ends, then each superclass's, in `propertyType`'s order). A database gets its includes,
  schemas, tables and views, each table's columns, and its joins and filters. A mapping gets its includes, each set's
  class and main table, each property mapping's property (through the member table) and columns (through the table),
  its joins and its target sets. After binding nothing is looked up by a name.
- **Exact:** every reference the spike binds resolves (it leaves a join's 5 `{target}` columns aside), and every answer
  is today's (`BindSpike verify`: `scripts/bindspike/results/verify.txt`): 1,525 elements; 13,717 member entries and
  9,444 property references against `KnowledgeLayer.propertyType`, 12,632 column references against
  `KnowledgeLayer.column`; no mismatch (734 tables, 54 views, 7,420 columns, 1,114 joins; 892 mapping sets, 2,205
  joins).
- **Measured** (the JVM: four alternating processes, each the median of 60 runs after 20, by `run2.sh`, where `run.sh`
  ran an earlier, smaller binder whose output is not kept; Chromium 158: three fresh pages of 60 runs, the warm half's
  mean, the pages' median, by `WasmBench`'s `bindspike` export; the outputs in `scripts/bindspike/results/`; the door,
  6.8 and 23.1 ms, is outside both sides):

| | JVM | allocated | Chromium |
|---|---|---|---|
| today: name resolution | 8.2 ms | 5.8 MB | 26.5 ms |
| today: adoption and the index | 1.4 | 0.9 | 2.7 |
| today: the normalizer (E) | 25.4 | 26.1 | 69.6 |
| today: phase F and its gate (the whole compile less the door through E) | 15.9 | | 30.9 |
| **today, the door's output through phase F** | **50.9** | **45.5** | **128.5** |
| bound: the ids | 0.2 | 0.1 | 0.2 |
| bound: the classes | 2.3 | 0.8 | 2.9 |
| bound: the stores | 2.0 | 0.5 | 2.7 |
| bound: the mappings | 4.0 | 0.3 | 6.7 |
| **bound, all** | **8.4** | **1.8** | **12.5** |

- **What today's span does beyond binding** (the compile route's JVM profile): name resolution rewrites the names in
  901 classes' bodies and all 44 functions' (a copy; bound, a body's names are bound when the typer types it). E
  rebuilds records (include surfaces, extends flattened, implicit inheritance, store references qualified, implicit
  operations: 6.2% of the compile and most of its 23.7 MB); it checks the mappings' shapes (a class-typed property
  needs a join, a property mapped twice, a join from the main table, an inline set a subtype: comparisons of ids once
  bound); and it lifts derived properties, constraints, defaults and views into functions (1.4%). Phase F types each
  class, checks generic arity, annotations, databases and function signatures, and spells duplicate signatures (9.9% in
  all). Under lookups, hash maps and strings: 56% of E, 42% of F, 14% of name resolution.
- **What it seemed to say, and why it was wrong.** It measured what binding costs, not how much of today's middle is
  binding. Its estimate (13 to 15 ms on the JVM, the middle three to four times faster, compile about 30% faster in
  Chromium) assumed most of today's other time was copies a bound model does not make. Measured in place (below), the
  lookups were worth little and the rest is not measured; the design drafted from it (#403, never signed off) was
  withdrawn.

## The bound model in place (2026-12-20, `main` at `c83050e6`)

The user, 2026-12-20, before anything was built: "We've gotten excited about these speed ups before and then
implemented and then realized it wasn't the thing we rebuilt that was taking the te at all ... do we know if all that
has to stay? Are there any spikes we should do before?" This spike measured today's code with the change in place, on a
local branch never pushed (`scripts/inplace/`: its patch, which holds its core changes; its runs' outputs and answer
checks in `results/`, `verify-jvm.txt` the run that checked each answer, `answers-jvm-spk.txt` the swap's answers
unchecked; the scripts that print these tables; the harness that ran it, its bench modes and run scripts, is not
kept), against a bar set before it ran: compile from JSON at least 10% faster in Chromium from the swap alone.

- **Every step of the middle, timed in place** (the JVM: four processes of 40 runs, fine timers; Chromium 158: three
  fresh pages of 60 runs, the warm half, coarse timers, since a clock read costs about 5 µs in wasm; "≈" splits a
  Chromium whole by the JVM's shares). Its JVM wholes run higher than the side-by-side spike's for the same span (the
  model's compile 76.2 against 57.6 ms), a gap this record does not explain; the JVM column compares within this spike
  only.
  Each step is marked from its code: R, a bound model removes it (lookups by name,
  copies made only to look things up); S, it shrinks to comparisons of ids; K, kept (work the pipeline needs).

| Step | JVM ms | Chromium ms | Mark |
|---|---|---|---|
| name resolution: declarations (rewritten with full names, copied) | 6.7 | ≈21 (of 30.6) | R |
| name resolution: bodies (moves into typing; compile types every body) | 3.0 | ≈9.5 | K |
| the index (`ModelBuilder.from`) | 1.7 | 1.7 | R |
| E: include surface, stores | 0.9 | 1.6 | S |
| E: keys, the record, extends, implicit inheritance | 6.1 | 11.3 | K |
| E: store qualification, implicit operations | 3.3 | 5.0 | R |
| E: the sets' checks (`lineNames`, shapes) | 2.8 | 6.3 | R |
| E: mapping-level checks (roots, duplicate ids, enumeration mappings) | 1.4 | 1.7 | S |
| E: the expansion view (association ends' property mappings synthesized) | 3.7 | 7.8 | K |
| E: `checkSet`, `checkAssociation`, mapped classes | 5.2 | 11.5 | S |
| E: `checkColumns` | 3.2 | 7.1 | R |
| E: lifts, views lifted, E.6, assembly, findings | 5.0 | 6.2 | K |
| the layer's merge and adoption | 1.2 | 1.0 | K |
| the E-to-F gate (`index.add`) | 2.5 | 3.5 | S |
| F, classes: annotations | 0.5 | ≈2.0 | R |
| F, classes: property and derived property types (a `Type` each) | 4.4 | ≈17.0 (classes whole 21.0) | K |
| F, classes: supertypes, constraints | 0.5 | ≈2.0 | S |
| F: functions' signatures | 1.2 | 2.6 | K |
| F: graph edges (each class's lineage walked by name, the classes sorted) | 2.5 | 4.1 | R |
| F: databases | 2.6 | 4.6 | S |
| F: duplicate signatures, the rest | 3.0 | 4.5 | S |
| **the middle (the model's compile less the door, 7.8 and 26.1 ms)** | **68.5** | **136.8** | R 20.7 and ≈47.3; S 16.1 and ≈29.4; K 24.7 and ≈55.4; untimed 7.0 and 4.7 |

- **The swap:** the knowledge layer's member and table answers (`propertyType`, `propertyDef`, `derivedInline`,
  `table`, `column`, `columnKind`), `findProperty`, and `MappingReferences`' view and column lookups answered from the
  bound model; everything else unchanged and nothing made lazy, so no work could move between routes. About 41,000
  lookups a model compile (one Chromium page's counts over its 60 runs), every answer today's (about 334,000 checked
  over seven routes, no mismatch; the JVM's routes byte for byte; nine questions in Chromium, three of them refusals).
  The steps that ask them came out 3 to 4 ms faster on the JVM and 5 to 8 in Chromium (each step's median with and
  without the swap, `swap-steps.py`); building the bound model cost 6.8 and 8.6 ms (twice a compile, as the knowledge
  layer is built), and the model's compile came out 3.5 ms slower on the JVM and 9.7 in Chromium.

| Route | JVM: `main`, swap | Chromium: `main`, swap | Chromium pairs' ratio | swap faster |
|---|---|---|---|---|
| compile, JSON | 152.5, 154.0 ms | 373, 393 ms | 0.977 | 11 of 30 |
| compile, text | 226, 234 | 406, 391 | 1.035 | 18 of 30 |
| lambdaReturnType | 118.5, 119.5 | 256, 259 | 0.987 | 11 of 30 |
| lambdaRelationType | 120.5, 143.5 (noisy) | 264, 271 | 0.992 | 13 of 30 |
| lambdaReturnType, a call | 130.5, 125 | 266, 271 | 0.982 | 13 of 30 |
| lite's `model/check` | 400, 407.5 | 1,003, 995 | 0.991 | 12 of 30 |
| jsonToGrammar (no change reaches it) | 71, 69 | 180, 183 | 1.007 | 16 of 30 |

- **The bar is not met:** no route moved beyond noise. That measures the lookups, not a rebuild. The swap reached three
  R steps (implicit operations, the sets' checks, `checkColumns`: 18.0 ms in Chromium), which kept 11.0 of it with only
  their lookups answered (4.56 to 3.49, 6.32 to 2.81, 7.07 to 4.68 ms); what a rebuild would keep of them is not
  measured. It did not reach five: name resolution's rewrite of the declarations (≈21.1), the index (1.7), store
  qualification (0.5), F's annotations (≈2.0) and its graph edges (4.1), about 29.4 ms in Chromium.
- **What a rebuild would save, not measured:** the steps' marks bound it (a reading of the code, with each step's
  time in place; the top holds only if every K step is kept whole). At the bottom, the lookups alone: 5 to 8
  ms in Chromium, less than binding's own 12.5 ms (the side-by-side spike), a net loss. At the top, every step marked R
  or S gone whole (47.3 and ≈29.4 ms) for binding's 12.5: about 64 ms in Chromium, about 17% of a compile from JSON.
  Where it falls depends on what the steps keep of their walks, copies and comparisons when written over bound tables,
  which only a rebuilt step would show.
- **Where the middle's time is:** the largest kept parts are E's records and synthesis (about 13 ms on the JVM, 23 in
  Chromium), phase F's `Type`s for every property and signature (about 6 and 20; F's classes run 3.5 times their JVM
  time in Chromium) and the bodies' names (about 4 and 11, moving into typing if moved at all). No step of the middle
  type-checks a body.
- **Nor hidden temporaries:** with the JVM's escape analysis off (`-XX:-DoEscapeAnalysis`; the door through F on
  `main` at `cd91f220`, 20 runs then the median of 40, one process each: `scripts/inplace/results/escape-analysis.txt`),
  the middle allocates 52.1 MB against 45.7 and runs no slower, so the JVM is not faster for removing short-lived
  objects that wasm keeps. Lite's class library already answers an immutable list's `List.copyOf` as it is.
- **So:** answering the middle's lookups from bound tables is not a speed fix (measured). What a rebuild of the middle
  would save is not measured: by the steps' marks it lies between a net loss and about 64 ms in Chromium, and only a
  rebuilt step would place it. The method that caught the first estimate is this record's from now on: a change is
  measured in place, by removal, on the compile route too, against a bar set before it runs.

## The ranked list

Each change is exact: the same answers, the same refusals. Sizes are the profiles' upper bounds unless measured. Rows 7
and 8 stand as written; the in-place timers above give their parts.

| # | Change | Where | Lane | Size |
|---|---|---|---|---|
| 1 | Warm the engine module at load, in its worker, with one small request | `engine-client` (the host) | the user's word: a new mechanism | the first request 45 to 55% faster (measured) |
| 2 | The JSON read's reader layer: the readers' per-object costs (a `Fields`, a list copied, a lambda), the string table seeded with the readers' keys so a switch matches by identity | `json/`, `core/.../protocol/` | this program | the layer is 33 ms of the read's 76 in wasm, 14 of 45 on the JVM; the scanner's own loops measured 2% (spike 3) |
| 3 | ~~jsonToGrammar's composers writing into one builder~~: done in the class library instead, `String.join` and a range's append copied once (above) | `third_party/teavm_classlib/` | this program | measured: jsonToGrammar 12 to 14% faster in Chromium |
| 4 | ~~The platform's part of the function tables built once a process~~: done another way, a model's tables answered when asked (above) | `compiler/element/PureModelContext`, `platform/` | this program | measured: about 2% of compile and 2 to 4% of a lambda that calls a function, in Chromium |
| 5 | The typer's own costs: ids spelled once, fewer copies and streams, the named hot spots | `core/.../compiler/spec/` (not `checkEveryBody`), `model/SignatureMangle` | this program | the checks are 24% of compile and 63% of `model/check` in wasm: a tenth to a fifth of that |
| 6 | The class library where lite's code leans on it: immutable lists iterated without dispatch (TeaVM's class); in the core, fewer string-keyed lookups and copies at the sites the profiles name | `third_party/teavm_classlib/`, the sites | this program | it is 31% of compile in wasm and 42% on the JVM: a few percent a site |
| 7 | Name resolution and the door: fewer rebuilt copies of the model | `compiler/NameResolver`; the door's `FromProtocol` is the fidelity session's | shared | together 44 ms in wasm, 15 on the JVM |
| 8 | The normalizer's mapping pre-pass (records, references, validation) and phase F's integrity check | `normalizer/`, `compiler/element/ModelIntegrity` | the fidelity session's | 70 and 22 ms in wasm; 26 and 10 on the JVM |

Every allocation saved counts more in the browser, where the collector is an eighth of the time.

## Method

- **Where:** a 4-core, 15 GB shared cloud container; Bazel shut down before timing. Runs vary by 20 to 40%: compare
  medians and the pairs' ratios.
- **The JVM:** the scratch deploy jar (`NormBench`) on the build's JDK (Zulu 25.0.4), `-Xmx6g`; routes as
  `route <model.pure> <model.pmcd.json> <rel-lambda.json> compile|text 60` in alternating processes; profiles by
  `profile ... 40 <out.jfr>` with `-XX:FlightRecorderOptions:stackdepth=2048`, read by `JfrSelf.java`,
  `JfrCallers.java` and the 2026-12-16 record's `JfrTree.java` and `JfrIncl.java`; exact allocation by the thread's
  counter (`alloc`, `phases`). JFR's allocation samples were not used: their weights clustered on the parser
  (92 samples of about 26 MB each), where the thread's counter gives the read 22 MB a run.
- **Chromium:** Playwright's Chromium 158; `chrome-paired.mjs` (two modules in one tab, both answers compared on every
  pair), `chrome-profile.mjs` (the CPU profiler around N requests, on a module built with TeaVM's names kept:
  `tools/teavm/TeaVmCompile.java`'s `setObfuscated(false)`, never committed), `phases.mjs` (a profile by phase),
  `chrome-cold.mjs` (fresh pages), `chrome-wbench.mjs` (WasmBench's exports), `answers.mjs` (nine questions to two
  modules, the answers compared whole).
- **The scratch targets:** `scripts/scratch-targets.patch` adds them to `wasm/BUILD.bazel` (with `NormBench.java` in
  `wasm/scratch_normbench/` and `WasmBench.java` in `wasm/scratch_normbench_wasm/`); applied for a build, then taken out.
  Never committed.
