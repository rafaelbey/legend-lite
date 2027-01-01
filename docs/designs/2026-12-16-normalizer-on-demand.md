# The normalizer: mappings checked in place, expanded on demand (2026-12-16)

**Signed off:** the user, 2026-12-16: "Yes approved"

## The problem

On every request that brings a model, phase E expands every mapping into Pure functions, one for each class mapping,
association mapping and aggregate view. It resolves the names in each (E.6), and phase F indexes them all. In the
benchmark model that is 1,348 functions from 55 mappings (893 class, 455 association). The type routes read none of
them, and the compile route type-checks every one.

Measured on `main` at `5947f98e`, without PR #322's reader, in a 4-core cloud container. The model is the PMCD speed
record's: every project but timeseries, 3.2 MB of text, 9.6 MB of PMCD. The method, the scripts and every number are in
`docs/records/normalizer-on-demand-2026-12-16/`.

| Route | JVM, warm median | wasm, warm median |
|---|---|---|
| compile (PMCD) | 331-356 ms | 1,694 ms |
| compile text | 360-381 ms | 1,691 ms |
| jsonToGrammar | 117-126 ms | 568 ms (no compile; untouched here) |
| lambdaReturnType | 213-240 ms | 831 ms |
| lambdaRelationType | 189-205 ms | 813 ms |

- **The expansion is most of phase E.** Phase E costs 67-76 ms a request on the JVM and 263-275 ms in wasm. A scratch
  build that expands no mapping takes it to 19 ms on the JVM and 57 ms in wasm.
  - The type routes answer the same, and in wasm `lambdaReturnType` runs 1.32 times faster and `lambdaRelationType`
    1.44 times faster.
  - The compile route runs 2.26 times faster in wasm (1,528 to 672 ms, 8 of 8 pairs) and about 2 times faster on the
    JVM (329-347 to 160-169 ms). That is a ceiling: this model has no mapping error, and that build checks nothing in
    its mappings.
- **Most of the compile route's typing is code lite wrote, or the same user code again.** The compile route spends
  about 800 ms of a compile in wasm type-checking bodies, and the class functions are 600 ms of it. A class function is
  mostly the expansion's own scaffolding: the table read, the join steps, the object built. The user's code inside it
  (joins, filters, expressions) is copied into every class that uses it and checked again in each. The model has 1,114
  joins and 225 filters. On the JVM, a class function of plain columns costs 0.04 ms to type, one navigating joins 0.17
  ms, and one with `~filter` or `~groupBy` 0.48 ms.
- **What the checks find** (probed against legend-engine 4.145.0 through the engine runner):

| A mapping with | lite's compile route | lite's lambdaReturnType | legend-engine |
|---|---|---|---|
| an unknown join | refused (in E) | refused | refused |
| an unknown column | refused (typing the class function) | **answers** | refused: "Can't find column" |
| an expression of another type than its property | refused (typing the class function) | answers | **accepts** |
| a column of another type than its property | accepts | answers | accepts |

## The rulings it rests on

- `docs/TENETS.md`: eager Knowledge, demand-driven Work. "Normalizing a mapping's semantics" is Work; reference and
  structural safety is Knowledge, checked eagerly and totally.
- Register row S1 (D10, the user, 2026-09-29): a query that touches only valid code runs; compile-all fails on any
  error. This design adds: a shape lite cannot expand is a gap in lite, not an error in the model. It is refused when a
  query needs it, and no compile fails on it, as legend-engine compiles such a model.
- The normalizer clean sheet of 2026-09-13 (`docs/NORMALIZER_CLEAN_SHEET_HOMEWORK_2026_09_13.md`): one validated
  record per mapping before translation, and translation with "no policy, no fact-finding inside".
- legend-engine's own split: its compiler builds and checks the mapping's metamodel, and its planner lowers from that
  metamodel at plan time.
- The user's words for this program: no second normalizer, no fallback; caching only after the parser, normalizer and
  typer.

## The approach

**One record per mapping, read by two consumers.**

1. **The record, on every request.** Each mapping is resolved once:
   - every name is bound to its element: class, property, set, table or view, column, join, filter, enumeration
     mapping, association;
   - `extends` is flattened, includes and store substitutions are applied, and the structure is checked.

   Most of this exists already: the pre-pass and its validation. What joins it are the reference checks the expansion
   raises today, and the column check, which today only the compile route makes.
2. **The check: the user's code, in place, once.** The compile route types:
   - the functions, class bodies, service queries and views, as today;
   - in mappings, each M2M transform and filter against its source class, and each relational expression against its
     table's row, its type against the property's;
   - in stores, each join against its two tables and each filter against its table.

   It uses the same typer and the same translation of store expressions the expansion uses. It writes no mapping
   function.
3. **The expansion: lowering only.** The normalizer runs when a query reads a mapping, and only for the mappings it
   reads. It writes what it writes today, reads only the record, and raises no model error. A shape it cannot expand is
   refused as "lite cannot run this yet" when the query is planned.

**Derived properties, constraints, defaults, conditions and service queries already have this shape.** Each is
lifted as one function that holds the user's own body, with no scaffolding. It is typed once on the compile route, and
elsewhere only when a query uses it. They keep that. Step 1 drops only E.6's second name resolution on them: their names
were resolved with the model, and on the benchmark model it changes none of the 1,211 derived properties or 348
constraints. What their checks cost on the compile route (in wasm, 100 ms for the derived properties and 19 ms for the
constraints) is the typer's cost, the next step's.

**Kept from drifting by:**
- **One record.** The check and the expansion read the same record; neither looks anything up on its own.
- **A guard.** The expansion constructs no model error. If the expansion meets something wrong with the model, the
  record is missing a check: a bug, fixed in the record, never handled in the expansion.
- **A comparison over the corpus, on every push.** Every mapping the check accepts is expanded and typed. It must pass,
  or be refused by name as not supported yet.

**Two steps:**
1. The record, with every reference check, on every route; the expansion on demand. The compile route still expands
   and types every mapping until step 2, so its checks hold in between.
2. The check in place. The compile route then stops expanding.

**What we need from the typer:**
- **Errors that name what the user wrote**: the mapping, set, property or join. Today an error names the written
  function and prints Java records: `in function 'p::M$class$p::Person': property 'name' of 'p::Person': expected
  String, got Integer (value: AppliedFunction[function=meta::legend::lite::trustOne, ...`.
- **A lower cost per node.** The compile route's remaining bodies are then the user's own: derived properties, joins,
  filters, transforms.

## What moves

| | Today | After |
|---|---|---|
| A mapping's record and its reference checks | E and F, partly inside the expansion | E, every route, before anything is expanded |
| Column references | the compile route only | every route, as legend-engine |
| The 1,348 mapping functions written, resolved (E.6), indexed (F) | every request | a query's mappings, when it is planned |
| Typing the user's code in mappings and stores | once per class function that copies it | once, where written (step 2) |
| A shape lite cannot expand yet | a model error on every route | a refusal when a query needs it |
| E.6 on derived properties, constraints, defaults, conditions, service queries | every request (it changes none) | dropped |

Answers move on broken models only:
- a shape lite cannot expand yet no longer fails any compile;
- an unknown column is refused on every route;
- where a model has several errors, which one a route reports first can change.

Each test that moves comes to you, with its register row.

## What it will not do

- Hold compiled models (caching), rewrite the JSON reader (PR #322), or rebuild the typer.
- Keep a second normalizer or a fallback: one expansion, today's, run later.
- Decide whether to keep lite's stricter type checks of mapping code where legend-engine accepts (an Integer expression
  mapped to a String property). Step 2 keeps today's, and the question comes back to you.
- Expand one set at a time: a mapping at a time, until a profile says a query's expansion matters.

## The proof

- **Answers:**
  - every lane on the draft PR: core, the corpus on DuckDB and H2, PCT, compatibility;
  - the five routes' answers byte for byte, `main` against the branch, on the JVM and in wasm;
  - the corpus comparison above.
- **Guards:**
  - the expansion constructs no model error;
  - `lambdaReturnType` expands no mapping;
  - a query expands only the mappings it reads.
- **Timings:** the five routes on the JVM (one process each, alternating, with `-Xlog:gc`) and in wasm (paired in one
  Node process), recorded with their scripts in `docs/records/normalizer-on-demand-2026-12-16/`.

## Tier and landing

Core, so the audit's tier is xhigh. Each step is a PR of its own, with its audit. Step 1 carries the register row S1
amendment.

## Amended

**2026-12-17, the user: "Okay"** (PR #323, after its second audit, on the author's recommendations):
- **Binding once is step 2's first part.** Step 1's record checks every name with the expansion's own lookup, and the
  expansion looks each name up again (a miss is an internal error, never a silent one). Step 2 binds each name once, for
  the check in place and the expansion to read.
- **Step 1's answers that move,** beyond the gaps: a join a database declares with one table and no `{target}`, none, or
  more than two is refused in phase F, used or not, in legend-engine's words (the user: "yeah that is a user error so
  should be compile error right?"); a relational set with no main table to name or infer, where neither legend-engine
  nor legend-pure finds one, is refused by the record in legend-pure's words, as both refuse it; a join landing that
  only lite's view resolution leaves empty is a gap.
- **An error placed at the join it names,** not at its database, is the typer's error frames' work (PR #325).

**2026-12-17, the user: "Yes to everything except the relation one"** (after the research phase, measured:
[STEP2.md](../records/normalizer-on-demand-2026-12-16/STEP2.md)). It replaces "binding once is step 2's first part":
PR #331, which built binding's first half, refused a broken include by leaving it out, a refusal became an absence,
and was closed unmerged. Step 2, in order:
1. **The record refuses three more names** legend-engine refuses when it compiles a mapping, which only typing the
   class functions found: a `~mainTable`'s database, and its table or view (PR #332). The plan the user approved
   listed a fourth, an M2M set's `~src` class. It is a type in the set's code: the typer resolves it once the model is
   built (`$src`'s type, platform types such as `Any` and `Pair` included), and the record runs before, so it could
   only copy that lookup (the first audit of PR #332, M1). It is refused where that code is typed, by the check in
   place. (The user, 2026-12-17, asked "OK for the mapping check to refuse three names, with an unknown source class
   caught by 2b's check?": "Stop asking me questions about ordering - we need to do all of it anyway, just do the work -
   all of it".)
2. **The check in place.** The compile route stops expanding mappings and typing their class functions, and writes
   none; it types the user's code where it is written: an M2M set's code against its `~src` type, a store filter's
   condition (it must be Boolean, as legend-engine refuses one that is not), and the relational shapes below. The
   prototype the research measured typed the M2M sets' class functions (expanding them) as a stand-in; the check in
   place answers its M2M probes as it did.
3. **Fidelity:** the differences the one-name probes and PR #332's audits found against legend-engine (STEP2.md lists
   them), each settled with upstream's answer read, any answer that moves brought to the user.
4. **Binding once,** with a refused set's refusal landing on the property that uses it, at use: thrown when the set's
   class function is written, it refuses every query on the class. (A type refusal at use lands on its property in
   step 2: the ruling below.)

**The stricter relational type checks** ("What it will not do"), the user, 2026-12-17: "Agree with six as recommended".
Of the six shapes the probes found, which legend-engine compiles and then answers a query on with a wrong-typed value
or a failure: the five lite knows are wrong (an Integer, Boolean or mixed-type formula for a String property, a
class-typed property mapped to a column, a primitive property mapped to a join) stay compile errors, checked in place;
a function lite does not know is refused at use, as not supported, since it may be one lite lacks; a refusal at use
lands on its property, so a query not using it answers (register: relational-mapping-type-at-compile).

**2026-12-18, the user: "Let's measure with m2m first please in engine and lite before we start but yes let's do it"**
(asked: "Do you want me to go ahead and make lite's compile check exactly what legend-pure checks?", after "with
lite's three extra type errors moved to first use"; the M2M measurement asked for is in the record). It replaces step
2's "check in place", and answers "What it will not do"'s open question on lite's stricter checks. The evidence, every
number and the three compilers' answers: [FOLLOW_PURE.md](../records/normalizer-on-demand-2026-12-16/FOLLOW_PURE.md).

- **Why the check in place is withdrawn.** It had to find every error typing every set's function finds while typing
  less, and only typing finds what typing finds. PR #334's first build typed a subset and lost errors; its second
  typed more, ran 1.2 times faster, and still lost errors (two failed audits). Closed unmerged. The ladder in the
  record prices it: with no mapping type-checked the compile route runs 2.3 times faster, and each kind of check added
  back (association functions, join chains, set functions) costs speed until every set typed is `main`'s time.
- **What legend-pure and legend-engine check** (32 broken mappings through the three compilers, and both sources
  read). In a relational mapping: names and structure, and no types. Neither compares a column's type or multiplicity
  with its property, checks a formula's type, or looks a formula's function up. In an M2M mapping: the transform's
  type and multiplicity, as lite. lite's typing of every relational set finds seven more kinds of error than they do
  (the four of "What moves", a column of another table with no join, an enumeration mapping of another
  enumeration, a property of a class read through a Binding), and misses two they find.
- **The rule: at compile, a mapping is checked as legend-pure checks it.**
  1. **Names and structure: the record, on every route** (step 1), with the structure legend-pure checks that lite
     found only by typing or not at all: a class-typed property mapped to a column, or to a join and a column; a
     primitive property mapped to a bare join; an enumeration property with no enumeration mapping; an embedded
     mapping on a property of no class (legend-pure refuses each by the mapping's shape; found by 27 more probes,
     written from its validator once this was decided); a join chain whose first hop does not touch the set's table,
     or a later hop the table before it (legend-pure refuses it in a property mapping, inside a function and in a
     class mapping's filter, legend-engine in the first two; lite compiled it); a property mapped twice in one set
     (legend-pure refuses; lite compiled it); a store filter that is not a condition (all three refuse).
     A property is mapped twice by legend-pure's count, over a set's own lines: two lines of a data type's
     property, or two routed to one set, each line routed to the set written, else its class's default, and an
     embedded mapping to its own; so a property embedded and joined, or joined to two sets, compiles (corrected
     after the first audit of PR #336, whose build refused those). A value read through a Binding (legend-engine's
     transformer; legend-pure's grammar has none) is its property's instance: a class needs no join there.
  2. **The user's Pure is typed** on the compile route, as legend-pure types it: an M2M set's function, a
     relation-function set's, whole, as today. The compile route chooses by the set's kind alone, a closed switch: it
     predicts nothing about what the typer would say. A clean-sheet mapping's functions are the user's own Pure,
     in the model since it was normalized, and are typed as any function is.
  3. **The relational language is not typed on the compile route**: no relational set's function, no relational
     association's, no join's or filter's condition. A relational set is typed when a query first reads it, as every
     query route types it today. What the typer refuses there lands on the property that holds it, in the typer's
     words, and a query not reading that property answers (the ruling of 2026-12-17; `typed.TypedRefusal`); a function
     lite does not know is refused there as not supported, in a formula, a join or a filter. In a formula the
     refusal is its property's. In a filter's or a join's condition it is the set's, every query on the class: a
     set's function attaches its joins before it builds its properties. For a join written as a property of the
     class mapping that is stricter than legend-engine, which answers a query not navigating the join, and than
     the ruling's "a query not using it answers" (posted to the user 2026-12-18; **accepted as built, the user,
     2026-12-19**, the last amendment below; step 4 lands a join's refusal on its property). A first build of
     that was in PR #336 for one commit (`3e356afb`, on the user's "Yes do audit" to "Shall I run the third audit
     on PR #336 with the join fix included?") and is out again
     (`3bfe00c2`): it left the refused join off the row, and a union then read a member's refused join as a join the
     member does not have, a missing value where a refusal belonged (the third audit's M1; PR #331's failure, "a
     refusal became an absence"). Step 4 keeps the refusal on the pipeline, for every reader to raise. **In a
     union** a member's refusal is the class's: a union reads each member's every property, so every query on the
     class is refused, the ones that read none of it included (the third audit's M3; louder than a set's own, and
     never an answer without the member's value; posted to the user with the rest, and accepted with it,
     2026-12-19).
     **The refusal invariant** (`RefusalInvariantTest`, 2026-12-18): of a clean model and the same model with one
     thing broken, a query that reads it is refused and any other plans the clean model's SQL, or is refused in the
     same words, never other SQL; over twelve kinds of class mapping, fifteen breaks (three of them the compile
     check by edition's, below) and 49 queries. It names where
     a refusal is louder than its property's: the two above, an association mapping's other direction, a set a
     property is routed to (read whole), and a `~distinct` set's column of another table (the record's section 10;
     posted to the user, and accepted as built, 2026-12-19).
- **What moves** (each a register row; each lite test that moves listed on the PR):
  - to the first query reading the property, from the compile route: a column its property's type cannot be read from
    (a VARCHAR column for a StrictDate property); a property's multiplicity its value cannot fill (`String[1..*]` on
    one column); a formula of another type than its property; an unknown function in a formula, a join or a filter.
    For a formula's type this supersedes "the five lite knows are wrong stay compile errors" (the ruling of
    2026-12-17): two of the five stay compile errors, as legend-pure refuses them (the class-typed property on a
    column, the primitive property on a join), and the three formula shapes move. Three more the build moved, named
    after the first audit of PR #336 (**posted to the user 2026-12-18**: the go-ahead was asked on "three extra type
    errors"): a column of a table that is not the set's, with no join; an enumeration mapping of another enumeration
    than the property's; a property of a class read through a Binding, which lite does not read. Where the Binding
    includes the class legend-engine compiles the mapping and reads the property; where it does not, legend-engine
    refuses the mapping at compile, as `main`'s typing did, and this build compiles it and refuses the property at
    use (the probe `c7`).
  - new compile errors: the join that does not touch its set's table; the property mapped twice. Two more, named
    after the same audit (**posted to the user 2026-12-18**): a store filter that is a bare Boolean column, which
    both upstreams refuse and lite compiled, its type being Boolean; and the join rule in a class mapping's
    `~filter`, where legend-pure refuses and legend-engine compiles (register
    relational-filter-join-not-from-table, not yet ruled then: ruled by the compile check by edition, below).
- **Speed, measured** (the record, section 3; the benchmark model, relational type-checks off, the new structural
  rules not yet built): the compile route 2.3 times faster on the JVM (299 to 131 ms), 2.5 in Node (1,237 to 488 ms)
  and 2.5 in Chromium (952 to 385 ms) from PMCD, 2.3 from text; the other routes unchanged; every route's answer byte
  for byte the same. An M2M model is unchanged (158 ms before and after for 900 sets; legend-engine compiles it in
  156 ms after 1,657 ms of parsing).
- **Kept from drifting by:** the probes as tests (`MappingCheckedAsPureTest`: the 59, and 24 the two audits of
  PR #336 asked for), each compile verdict legend-pure's but for fourteen named, each moved error refused at first
  use; a guard that the compile route expands no mapping, types no relational set's function, and types a
  clean-sheet mapping's (`ExpansionOnDemandTest`).
- **What it does not do:** close the fourteen places the probes found lite looser than legend-pure, on `main` as
  after this (association mappings' set ids, properties and joins; a join chain's landing table; an enumeration
  mapping's source types and ids; a target set's class; a class with sets and no root; a main table on a set that
  extends; and two shapes of this amendment's own two rules, found by the second audit of PR #336: the join rule on
  a property routed to a named set, and an embedded mapping's written id in the count of a property's mappings), or
  probe a view's rules: fidelity (step 3), any answer that moves brought to the user. Type a lifted view's function
  later than the compile route, which types it as before. Make typing an M2M set cheaper (about 70 ms of the M2M
  model's 158 ms). Hold compiled models.

**2026-12-18, later that day, the user: "Agreed on all, including lite query time refusal in engine mode"** (asked:
"Do you want this as the decision: engine mode checks what legend-engine checks, pure mode what legend-pure checks,
and lite mode adds full type checking, with first-query refusal kept in every mode?"; the user's own proposal, that
day: "I wonder if in engine mode we should follow engine structure only, but it lite mode do the real type
checking"). It replaces "the rule: at compile, a mapping is checked as legend-pure checks it" of the amendment above,
and that amendment's "what moves". The evidence, every number:
[FOLLOW_PURE.md](../records/normalizer-on-demand-2026-12-16/FOLLOW_PURE.md), section 11.

- **Why one rule could not stand.** The two upstream compilers do not check the same things: of 87 broken mappings,
  legend-engine compiles 19 that legend-pure refuses, and neither types a relational mapping. Following legend-pure
  at legend-engine's door refuses models Studio's users compile today; following either at lite's door drops the
  type errors lite's authors get from `main`.
- **The rule: the compile check follows the code's edition.** One answer an edition
  (`EditionRules.mappingChecks`: names, structure, or structure and types), asked by the type-checker alone, which
  runs the compile check (`SpecCompiler.checkEveryBody`; the planner's `Compiler.bodyFailures` asks it for the
  failures):

  | edition | admitted by | names, and the structure both upstreams refuse | legend-pure's five rules | a relational set is typed |
  |---|---|---|---|---|
  | `engine` | legend-engine's routes (`pure/v1`: Studio's) | yes | no | at the first query |
  | `pure` | legend-pure's own tests (no door compiles a model in it yet) | yes | yes | at the first query |
  | `lite` | lite's own doors (its API's `model/check`, the SDLC's compile, `Compiler.compileAllBodies`) | yes | yes | at compile, as `main` types it, and at the first query |

  legend-pure's five, which legend-engine compiles: a property mapped once; an enumeration property mapped through an
  enumeration mapping; a data type's property not mapped to a bare join; a class's property mapped by a join; a
  class mapping's filter's join starting at its table. They leave the model's build, where PR #336's first builds
  ran them on every route. The mapping's record answers them where it is asked (`MappingExpansion.structure`), and
  its functions in the user's Pure beside (`MappingExpansion.check`); neither question takes anything of an
  edition, so the normalizer and the planner hold none of the edition's say. (A build that passed each edition's
  list to the planner and the normalizer, which branched on it in some fifteen places, was a flag outside the
  edition's one reader: the fourth audit of PR #336.) The build holds what every edition refuses, so a model builds
  alike in the three, and a query route asks no edition.
- **The first query, in every edition** (the user: "including lite query time refusal in engine mode"): a query
  that reads a property its mapping cannot give is refused, on that property, in the typer's words, and any other
  query answers. lite copies no wrong-typed answer of legend-engine's. In lite's edition the compile check has said
  so already. What each of the five does there, in legend-engine's edition, run against legend-engine 4.145.0:
  a class's property on a column, a data type's on a join and an enumeration property with no enumeration mapping
  are refused by their types; a filter's join that leaves its table refuses every query on the class, as
  legend-engine fails each; a property mapped twice has its own bullet, below. **Where a refusal is wider than its
  property,** each case pinned by name (`RefusalInvariantTest.LOUDER_THAN_NEEDED`, the list of record), never a
  wrong answer: a join's or a filter's condition the typer refuses is the whole set's; a union's member's refusal
  is the union's class's, through a route to the member too; an
  association mapping's is both its directions'; a set a property is routed to is read whole; and a `~distinct`
  set's column of another table is refused where the set lists its columns.
- **In lite's edition against `main`:** every error `main` reports, and eleven more of the 87 probes, each a rule an
  upstream holds: a property mapped twice (five shapes), a join chain that leaves the table it reached (five), a
  store filter that is not a condition (one). None lost.
- **Where an upstream's edition is not its upstream,** each probe pinned by name (`MappingCheckedByEditionTest`),
  leaving its list when it closes (fidelity, step 3): legend-pure's, the fourteen of "what it does not do" above;
  legend-engine's, looser on six structure rules (an enumeration mapping's mixed source types, an association
  mapping's unknown property, a class with sets and no root, an enumeration mapping's id twice, the join rule on a
  routed property, an embedded mapping's id) and a Binding's two (a class it does not include, a primitive
  property), and stricter on one: an M2M set's filter that is not Boolean, the user's Pure, typed in every edition.
- **A data type's property with two lines is refused where a query reads it, in every edition** (posted to the
  user 2026-12-18, asked: "Shall I go ahead with both fixes: the one ledger row, and mapped-twice refused at the
  first query in every mode?"; **ruled by the user, 2026-12-19**, the last amendment below). **A class's property
  mapped twice is answered as on `main`: a defect this change leaves standing, named below.** Every placement of two lines for one property was run on all
  three (`probes/mapped-twice/RESULTS.md`, 28 models): legend-pure refuses the mapping where the second line
  follows the first for its set, and compiles two lines to one set with a line to another set between them;
  legend-engine compiles every one, refuses a query that reads a data type's property with two lines ("Found 2
  property mappings"), and has no one reading of a class's (the last line's join alone, or either join's rows, or
  no row for a union's member, or both joins' rows in a projection and the last's in a graph of one mapping, or
  an error); `main` reads the first line's join where legend-engine reads the last's, both lines' rows where the
  lines name a set that is not the root, and the last line's value of a data type's.
  - **A data type's property:** the expansion binds it a second time, as the mapping has it, and the type-checker
    refuses a property a set's function binds twice (`NewChecker`). The query that reads it is refused, naming it
    ("property 'legal' of 'w::Firm' has two mappings, and a property takes one"), and any other query answers, as
    legend-engine refuses it. Its binding is the one way a data type's property is read, so every reader meets
    the refusal. The count is lite's own, not legend-pure's: any two lines of the property in the set, whatever
    they are and wherever they stand, a set's own lines replacing those of the set it extends
    (`MappingReferences.dataTypeMappedAgain`).
  - **A class's property is not refused at the query.** PR #336 built that refusal three ways and an audit failed
    each. Refusing the binding: a filter asking whether the firm exists, and a union, answered (a navigation is
    read through its join's slot and its routes besides its binding). Leaving the property out of its set: a
    union reached through routes read the member as one that does not map the property, and answered its rows
    without it (the fifth audit). Failing the set's function: sound for every reader, but it counted as
    legend-pure counts, which misses two lines with a line to another set between them, and it refused every
    query on the set, 51 cells of the legend-engine comparison where legend-engine answers (the sixth audit).
    What it needs is lite's own count (two lines of one property to one set, wherever they stand) and a refusal
    on the property that every reader raises (step 4): a change of its own, with its evidence and the user's
    ruling on what it refuses.
  - **Until then,** a class's property joined twice to one set is answered as `main` answers it, which is neither
    upstream's answer: the first line's join where the lines name no set, or the root set; both lines' rows where
    they name a set that is not the root, a union's member among them (a line written twice: each row twice);
    the last line's in a set that extends another. The compile check tells it in lite's and legend-pure's
    editions wherever legend-pure's count does. The placements run are pinned by name as a known fault, to leave
    when the refusal lands (`MappingCheckedByEditionTest.aClassPropertyMappedTwiceIsStillAnswered`: thirteen of
    the person's own lines, the parent's line beside the child's, a property embedded twice;
    `aClassPropertyMappedTwiceBeyondItsOwnSetIsStillAnswered`: inside an embedded mapping, and in a union's
    member reached through the person's routes and through an association's own mapping).
- **Speed, measured on the build** (the record, section 11; the benchmark model, `main` at `882b7d5a` against the
  branch with it merged, paired runs): legend-engine's compile route runs 2.4 times faster in Chromium
  (766 to 311 ms from PMCD, 821 to 350 ms from text) and in Node (1,000 to 422 ms, 1,125 to 480 ms), and 2.0 times
  on the JVM (248 to 121 ms), its answers the same bytes. lite's own check costs `main`'s time (802 and 812 ms in
  Chromium, 1,108 and 1,133 ms in Node: the pairs' ratio 1.00 and 0.98, inside the run's noise) and finds eleven
  more errors; the five rules' second pass over each mapping is 1.8% of it on the JVM's profile. Of the type routes
  lambdaRelationType is unchanged and lambdaReturnType reads 2 to 3% slower in the browser's module (the record's
  rules at the model's build). **Measured again on the build that stands** (the record, section 12; a quiet
  machine): the compile route 2.5 times faster in Chromium (815 to 330 ms) and in Node (1,097 to 442 ms), 2.0 on
  the JVM (256 to 127 ms); the type routes and jsonToGrammar `main`'s time (pairs 0.99 to 1.02); lite's own check
  `main`'s time in Chromium (pairs 1.00) and on the JVM, and up to 4% slower in Node (pairs 0.96; 0.96, 1.01 and
  0.98 in the three runs before): it runs legend-pure's five rules besides.
- **The ledgers.** One new read of the edition, the spec compiler asking `EditionRules.mappingChecks`: one row of
  the edition-reads ledger, posted to the user 2026-12-18 (the go-ahead had been asked on one pin of
  `OneSeamLedgerTest`, 26 to 27, which this build does not move) and **added on the user's word, 2026-12-19**, the
  last amendment below; until then `EditionReadsLedgerTest` and `SystemEditionReadsLedgerTest` failed on it. It is
  the whole of the edition's reach here. No hook is added and no call into one: `OneSeamLedgerTest`
  and the scoreboard do not move (a first build that had the edge supply the lists cost two call sites and two
  scoreboard pins, and was dropped for this one).
- **Kept from drifting by:** `MappingCheckedByEditionTest` (each upstream edition against its upstream's verdict on
  the 87 probes; which editions' checks expand a mapping; a view's set under the five rules; a data type's
  property with two lines of each kind, in every pair and both orders, side by side and apart, through a set that
  extends another and inside an embedded mapping; a class's property mapped twice in the placements named
  above, pinned as the known fault it is; the read back from the firm, refused with one line or two);
  `MappingCheckedAsPureTest` in lite's edition (legend-pure's verdict and lite's types
  besides; a refused class mapping hides no other's error); `RefusalInvariantTest`, four breaks of two lines for
  a data type's property (on the set, a property of many values, on the set navigated to, in an embedded
  mapping), sixteen breaks in all on thirteen kinds of class mapping (the thirteenth a union's member read
  through the person's routes to the members) and 49 queries: no wrong answer, each refusal wider than its
  property pinned by name; `ExpansionOnDemandTest`.
- **Found on the way, on `main` too, and no part of this change** (each run against legend-engine 4.145.0 on H2;
  the record lists them): a property embedded and then joined reads the join where legend-engine reads the
  embedded column (`d1`: other rows); a join chain whose mapping names another table answers where legend-engine
  fails in the database (`r2`); a graph fetch of a property no line maps answers null where legend-engine fails. A
  filter that asks whether an embedded mapping's joined class exists fails as a resolver bug where legend-engine
  answers (`e0`); a set that extends another merges its lines by property and set named where both upstreams
  merge by property (`x1`); a class's property mapped twice is answered by one line or the other (above); a
  class's root set the expansion withholds is answered from the class's other set; and a union of a member that
  joins a class and a member that embeds it reads the joining member's as NULL:
  `probes/mapped-twice/RESULTS.md`.

**2026-12-19, the user: "Yes"** (asked: "May I add the edition-reads ledger row, keep the
primitive-or-enumeration-property refusal, and land PR #336 with the six posted behaviours as they are, merging
once CI is green apart from that row?"). The three things that question named, as they were put to the user that
day:

1. **The edition-reads ledger's one row** (`compiler.spec.SpecCompiler ->
   compiler.spec.edition.EditionRules.mappingChecks`): the single place the type-checker asks which checks its
   edition runs.
2. **A data type's property (a primitive's or an enumeration's) mapped by two lines is refused at the first query
   that reads it,** in every edition, as legend-engine refuses it.
3. **The six behaviours posted since 2026-12-18 stand as built in this change;** narrowing them is later work
   (step 4, and fidelity, step 3). Five refusals wider than legend-engine's, each a refusal and never a wrong
   answer, each pinned by name (`RefusalInvariantTest.LOUDER_THAN_NEEDED`): a join's or a filter's condition lite
   cannot type refuses every query on its class mapping; a union's member's mistake refuses every query on the
   union's class; an association mapping's mistake refuses both its directions; a mistake in any line of a class
   mapping a property is routed to refuses every query through that property; a `~distinct` set refuses a column
   of another table for every query on it. And one model lite compiles where legend-engine refuses: a Binding
   whose class the Binding does not include.

Not ruled, and not in this change: a class's property mapped twice (above), which is answered as on `main`.

**2026-12-19, the user: "Views - is that what pure does as well?  I think views and everything else should follow
it's edition just like everything else"** (asked, as the first of three items: "**Views.** Your ruling of 2026-09-22
makes a view lite cannot expand fail the whole model. legend-engine compiles such models. I recommend it becomes a
refusal where a query or mapping reads the view, as mappings have been since 2026-12-16. That fixes four of the 13
with no feature work."; their question is answered by a run of 15 views through both upstream compilers:
[HOMEWORK.md](../records/normalizer-on-demand-2026-12-16/probes/engine-compile-tests/HOMEWORK.md), section 5). A
store view is checked as its edition checks one, as a mapping has been since 2026-12-18:

| | legend-engine's edition | legend-pure's | lite's |
|---|---|---|---|
| a view's names (a column's table and column, its joins, its filter) and its one root table | refused | refused | refused |
| legend-engine's rules of an array operation (PR #385; legend-pure has no such grammar) | refused | refused | refused |
| a column name mapped twice (legend-pure: "Multiple columns named 'x' found in view V") | compiles, the name's first mapping read | refused | refused |
| a column's expression the typer refuses (an undeclared function, a wrong argument type) | compiles; refused by the query or mapping that reads the view | the same | refused at compile |
| a view lite cannot lift yet (a function with no lowering, a lambda over an array) | compiles; the query or mapping that reads the view meets the gap | the same | the same |

The last row changes the ruling of 2026-09-22 (a view that walls fails the build) for a gap of lite's alone: a
view's own error still fails every build. A view's own errors are the ones both upstream compilers refuse, found by
a record of the view as written, read before the view is translated (`ViewRecord`): a table, a column, a join or a
filter no database declares, in a column, a group-by key or the filter; columns that name no root table, or more
than one, by the upstream compilers' own rule; a view that expands through itself. The first two rows are checked
when the model is built, on every route. "Compiles" is the whole model: a function that names such a view compiles
too, the view keeping its declared columns, and only what needs its rows meets the refusal (register
`views-by-edition`).

**2026-12-20, the user: "Okay"** (asked, with the table above before them: "Is the table above the reading of
"views follow the edition" you want, so that PR #386 can land?"). The table is the ruling.

**What the table's rows mean, run on both upstream compilers after the second audit of PR #386** (2026-12-20, 65
views: `view-rules.tsv` in the homework's folder):

- *The one root table* is the upstream compilers' rule, the same code in both. Two columns that each name another
  table are refused. ONE column that reads two tables names no root and is not refused for it
  (`x: concat(T.NAME, T2.LABEL)` beside `id: T.ID` compiles in both); the table the view never joins is a gap of
  lite's, row five.
- *Rules only legend-pure holds* (row three, by the user's second answer of 2026-12-19) are two: a column name
  mapped twice, and a column that names a table of a database the view's own does not include ("All tables
  referenced in View: V should come from the View's owning or included DB"). The second refuses a join's
  `{target}` too, which has no table, and a join column that names no table of its own (a function of two
  columns after the join, or no column at all): legend-engine compiles each, so lite's own edition now refuses
  three shapes it compiled, and legend-engine's edition compiles a `{target}` column lite refused. Two more rules
  of legend-pure's and one of legend-engine's are found and not held yet (the homework's section 5).
- **Answered by the user 2026-12-20, through the ruling "check what is asked"** (`docs/decisions/`, "Go ahead with
  both"): a view whose `~filter` condition reads a table the view does not join. Both upstream compilers compile it,
  and every query on it fails in legend-engine ("T2 not found in unionBase, root, subselect", 4.145.0, run
  2026-12-20), so it is the model's error raised at run, not a gap of lite's: lite's edition refuses it at compile
  and every edition at the first query that reads the view, in lite's sentence ("The view V reads the table 'T2' in
  its filter, which it does not join: its root table is 'T'", `CompileKind.VIEW_TABLE_NOT_JOINED`). A filter that
  reads a table a column of the view joins is read through that join. A column reading two tables no join connects
  stays a gap of lite's (row five): what legend-engine does with its query is not run yet.
- **Amended 2026-12-24, signed off by the user that day ("Yes, both (Recommended)", on the parity program's
  question for #517, passed on by its coordinating session):** one more case joins
  `RefusalInvariantTest.LOUDER_THAN_NEEDED`. A
  `~distinct` set is distinct by the values its lines compute (legend-engine 4.145.0's rule; lite was distinct by the
  columns they read, a wrong answer), so a line whose function lite does not have is refused at every query of the set,
  not only at one that reads the line: without the value, which rows are one is not known.
