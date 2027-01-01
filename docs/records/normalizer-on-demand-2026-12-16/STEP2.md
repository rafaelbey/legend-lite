# The normalizer on demand: step 2's plan (2026-12-17)

**Approved:** the user, 2026-12-17: "Yes to everything except the relation one", after the research below. The design:
[docs/designs/2026-12-16-normalizer-on-demand.md](../../designs/2026-12-16-normalizer-on-demand.md), amended that day.

## The order

1. **The record refuses three more names** legend-engine refuses when it compiles a mapping, which only typing the
   generated class functions found, on the compile route alone: a `~mainTable`'s database, and its table or view
   (PR #332). The plan the user approved listed a fourth, an M2M set's `~src` class. It is a type in the set's code:
   the typer resolves it once the model is built (`$src`'s type, platform types such as `Any` and `Pair` included),
   and the record runs before, so it could only copy that lookup, which is how the first audit of PR #332 found `Any`
   and `Pair` refused (M1). It is refused where the set's code is typed, by the check in place. (The user,
   2026-12-17, asked "OK for the mapping check to refuse three names, with an unknown source class caught by 2b's
   check?": "Stop asking me questions about ordering - we need to do all of it anyway, just do the work - all of
   it".)
2. **The compile route checks what legend-pure checks** (the user, 2026-12-18: "Let's measure with m2m first please
   in engine and lite before we start but yes let's do it"; the design's amendment of that day). It replaces "the check
   in place (2b)", which had to find every error typing every set's function finds while typing less: PR #334's two
   builds lost errors or kept only 1.2 times of the speed, failed two audits, and was closed unmerged. Measured before
   it was decided ([FOLLOW_PURE.md](FOLLOW_PURE.md)): 32 broken mappings through legend-pure's, legend-engine's and
   lite's compilers, the ladder of what each kind of check costs, the compile route with no relational set typed (2.3
   to 2.5 times faster on the JVM, in Node and in Chromium), and an M2M model in lite and legend-engine. The record
   gains the structure legend-pure checks; the compile route types the user's Pure (M2M and relation-function sets)
   and no function written in the relational language; a relational set is typed when a query first reads it, a
   refusal landing on its property; an M2M passthrough compiles (register: m2m-passthrough-refused-at-build).
3. **Fidelity:** the five differences the one-name probes and PR #332's audits found against legend-engine, each run
   through legend-engine 4.145.0's runner (2026-12-17, PR #333), each settled with upstream's answer read, any
   answer that moves brought to the user:
   - **Settled by PR #333:** a column mapped to a property of a user-declared primitive (`ExtendedString`) converts as
     the platform primitive it is based on does (legend-engine's core_relational Pure, which legend-pure compiles,
     maps one; the reference lane's body and the census's now type); an enumeration mapping of an enumeration
     nothing declares is refused, as legend-engine refuses it ("Can't find enumeration 'w::NoSuchEnum'"), the
     prelude's and the native catalog's found. Both move an answer on a user's model (the first compiled in lite
     and is refused now; the second was refused and answers now), and were brought to the user, 2026-12-19: "Yes
     land", asked "May I land PR #333 with these two changes: an enumeration mapping of an undeclared enumeration
     is refused when the model is built, and a column mapped to a user-declared primitive converts as its base
     type and answers?".
   - **A union naming a member set no mapping has** (legend-engine refuses it: "Can't find class mapping 'nope' in
     mapping 'w::M'"): lite's strict build and compile route refuse it in those words already; a module build refuses
     the union and then answers the class from its other, non-root set. Goes to binding once (step 4): the refused root
     a verdict the class-level lookup reads, where a class's poison cannot say it (a poison is also a note: legend-engine's
     `XStore::inMemoryAndRelational::crossMapping2` keeps a class with one).
   - **An `Inline` set id no set has** (legend-engine compiles it, a query not using the property answers, one using it
     fails as it is planned: "Found too many or not enough matches [] for inline implementation Set Id [nope]"): lite
     refuses the model. Goes to binding once (step 4), where a refusal the record makes lands on its property, at use
     (PR #336 built that for what the typer refuses, a relational set's property; the check in place it was first
     planned in, 2b, was withdrawn), which lets lite answer as legend-engine does.
   - **A bare `~mainTable` name found only in a schema other than the default** (legend-engine refuses it: "Can't find
     table 'PERSON' in schema 'default' and database 'DB'"). legend-engine's rule, read from the pinned 4.145.0
     sources: a table written without its schema is the `default` schema's, set by the parser
     (`RelationalParseTreeWalker.java:1017-1018`, "a minor inference for the schema name"), unless a scope names one:
     a view declared inside a schema reads its bare names in that schema (`:217`), and a mapping's
     `scope([DB] S.T)` block names its schema (`:1146-1175`, `:1193-1206`). The compiler then looks only in the
     schemas of that name, in the database and its includes (`HelperRelationalBuilder.java:1599-1602`, `:284-293`,
     `:295-335`): none found is "Can't find table 'T' in schema 'default' and database 'DB'" (`:290`), more than one
     "The relation 'T' has been found N times in the schema 'default' of the database ..." (`:330-332`). Lite's one
     lookup (`TableIndex.find`) reads a bare name as the default schema's table, then as any schema's: wider. Not
     settled here, since the fix is more than narrowing that lookup: lite's own readers ask it for tables by their
     bare names too (the platform's text names every system table with its schema, `metamodel.plans`,
     `SystemMetamodel.java:242` onward, yet an instrumented run found those names asked for bare in every JVM), so
     narrowed alone it would miss lite's own tables, and the same run's 49 names in the stress corpus and 50 in
     legend-engine's core_relational world cannot tell a user's bare spelling from lite's own. A bare name is a
     column's table and a join's too, not only a `~mainTable`. Goes to binding once (step 4): each table reference
     bound once by legend-engine's rule, the readers reading the bound table, never a name; a model that compiles
     today and is refused then is a moved answer, brought to the user with the list.
   - **Beyond the five, each a new refusal and so a moved answer to bring to the user,** the twelve structure rules
     of legend-pure's that the three-compiler probes found lite looser on, on `main` as after step 2 ([FOLLOW_PURE.md](FOLLOW_PURE.md), section 6): a join chain landing
     on a table other than its target set's, in a class mapping and in an association's; an association's join not
     touching its source set's table; an association mapping naming a set or a property that is not there, mapping a
     property to a column, or mapping one its class mapping maps too; an enumeration mapping's mixed source types; two
     enumeration mappings with one id; a target set of another class than the property's; two sets and no root; a main
     table written on a set that extends another. Two more the second audit of PR #336 found (FOLLOW_PURE.md, section
     8): the join rule on a property routed to a named set, and an embedded mapping's written id in the count of a
     property's mappings. *2026-12-19: three of the twelve are closed by PR #372 (an enumeration mapping's mixed
     source types, two enumeration mappings with one id, two sets and no root: legend-engine's own compile tests
     name them too, [probes/engine-compile-tests/RESULTS.md](probes/engine-compile-tests/RESULTS.md)), and a
     fourth by the PR stacked on it (an association mapping naming a property that is not there); ten of the
     fourteen remain.* And a Binding's own rules, which legend-engine checks at compile and lite does not
     (FOLLOW_PURE.md, section 7): a Binding on a primitive property, and a class its Binding does not include.
4. **Binding once:** each name resolved once, for the check and the expansion to read, with a refused set's refusal
   landing on the property that uses it, at use. A join written as a property of its class mapping is the case step 2
   leaves: an unknown function in its condition refuses every query on the class, where legend-engine answers one
   that does not navigate it (register relational-mapping-type-at-compile; posted to the user 2026-12-18). A first
   build left the refused join off the row (`3e356afb`, reverted): a union read that as a member with no such join
   and answered with the value missing. The refusal has to stay on the pipeline, for every reader to raise; the
   union's own readers with it, where a member's refusal today refuses every query on the class.

Then the next costs R1 measured: the PMCD reader, phase F's integrity checks, the record itself.

PR #331, which built binding's first half before 2b, refused a broken include by leaving it out: a refusal became an
absence, which changes what lookups and queries resolve to, and its two audits failed on it. Closed unmerged.

## The research (main at `1fa8e0fb`, every parser speed PR in; measured, the scratch harnesses never committed)

- **R1, where the time goes** (the benchmark model: 55 mappings, 892 relational sets). The JVM compile route, median
  396 ms: typing 39% (the class functions 91.8 ms a run, the association functions 9.6 ms), expanding mappings 19%, the
  PMCD reader 20%, the record 6% (its view 1.5%), integrity 5%. `lambdaReturnType`, 112 ms: the reader 44%, the record
  13%. In wasm, compile: typing 47.7%, expanding 12.4%, GC 13.4%. So 2b's payoff is about half the compile route, and
  binding once has no speed role. The ceiling (the compile route expanding and typing no mapping, answers byte for byte
  the same): Node compile JSON 994 to 408 ms, compile text 1,088 to 448 ms; Chromium 158 892 to 370 ms and 873 to
  382 ms.
- **R2, what the compile route's typing catches.** Prototype variants of the compile route on lite's suites (core,
  server, compiler, integration, exec, normalizer, edge, compatibility): nothing lost but the test pinning today's
  mechanism. On 47 probe models against legend-engine 4.145.0: M2M answers as today with M2M sets still typed; lost
  and refused by legend-engine, a non-Boolean store filter and the unknown main table; lost and compiled by
  legend-engine, the six relational shapes below. 25 one-name probes against legend-engine: the record missed the four
  names of step 1 above; three of the differences of step 3; every other name, both refuse.
- **R3, binding once, prototyped** (a set by id with its record's verdict): 11 call sites, flagged by the compiler;
  valid models unchanged. A refusal thrown when a set's class function is written refuses every query on the class, so
  it must land on the property that uses the set, at use.
- **R4, tolerant builds in practice:** legend-engine's core_relational world (771 mappings) builds in 4.5 s with no
  crash; 72 mappings carry refusals, all lite's own gaps; the walled include PR #331 handled never occurs.
- **R5:** no test in lite's suites expects a relational type error at compile. In legend-engine's corpus, typing the
  class functions finds 15 failing bodies (typed in the pure edition, as the census types): 8 lite's own synthesis,
  `transpose` (a function lite lacks), 2 in a union lite writes, 1 Integer column (`ID INT`) mapped to a property of
  type `ExtendedString`, a user-declared primitive based on String (`simpleRelationalMapping`'s
  `Interaction_ExtendedPrimitives.id`): lite's edition refuses it too ("expected String, got Integer"), since lite
  converted a column to a platform primitive's type and not to a declared one's until PR #333 (step 3 above); 3 M2M. None is one of
  the six.

## The relational question

Six shapes of a relational property mapping that cannot fit its property's type: an Integer, Boolean or mixed-type
formula for a String property (`name: plus(PERSON.AGE, 1)`), an unknown function, a class-typed property mapped to a
column, a primitive property mapped to a join. Run through both (2026-12-17, two rows of data):

- **legend-engine** compiles all six. A query that does not use the property answers. A query that does gets a
  wrong-typed value (`"name": 2` for a String, or `true`), or fails: at run time (a graph fetch: "Error reading in
  property 'name' of type String from SQL column of type 'INTEGER'"), in the database (a filter), or while it is
  planned, in words that do not name the mapping ("meta::pure::router::store::routing::Void not supported!").
- **lite** refuses all six on the compile route, naming the property, and at query time refuses every query on the
  class, including one that does not use the property.

**Ruled** (the user, 2026-12-17: "Agree with six as recommended"): the compile route refuses the five lite knows are
wrong; an unknown function is refused at use, as not supported, since it may be a function lite lacks (`transpose`);
either way the refusal at use lands on the property. Register: relational-mapping-type-at-compile; the probes and both
systems' answers: [probes/relational-type/](probes/relational-type/RESULTS.md).
