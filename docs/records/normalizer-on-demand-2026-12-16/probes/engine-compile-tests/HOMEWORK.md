# The homework for the fidelity series (2026-12-19)

The user, 2026-12-19: "then we fix the 46 and 13 but do the right homework and spikes to get them done". This page is
that homework: the measure, the causes the cases share, each group's rule as legend-engine holds it (read at the pin,
not recalled), legend-pure's verdict, what lite has and lacks, the traps, and the probes to run on the real engine
before a line of the fix is written. `RESULTS.md` beside it has every case.

## 1. The measure is a test now, and it is wider than the 46 and the 13

`CompileParityTest` (`//parser-equivalence:parser_parity`) runs legend-engine itself on every model its own compile
tests compile (the fixture snapshot's compile rows: 960 texts of 24 test classes, 11 of them with no test recorded; 940
are models its grammar reads), asks lite's legend-engine route the same, compares the verdict, and holds the
differences to `docs/compile-parity-ledger.tsv`, row for row. A fix removes its rows and lowers a pin; a row that
appears fails the test; a row that is a difference the user ruled names its register row and stays. It replaces the
scratch runs the audits of PR #372 and PR #380 could not repeat.

Measured on `main` at `230dcb6b` (both of those PRs in):

| legend-engine's test class | judged | same verdict | missing check | valid model turned away | crash |
|---|---|---|---|---|---|
| `TestServiceCompilationFromGrammar` | 87 | 45 | 37 | 5 | 0 |
| `TestDomainCompilationFromGrammar` | 200 | 164 | 4 | 30 | 2 |
| `TestMappingCompilationFromGrammar` | 200 | 170 | 27 | 3 | 0 |
| `TestRelationalCompilationFromGrammar` | 124 | 95 | 19 | 7 | 3 |
| `TestMilestonedPropertyUsageInFunctionExpresions` | 48 | 35 | 0 | 13 | 0 |
| `TestPersistenceCompilationFromGrammar` | 12 | 3 | 9 | 0 | 0 |
| (no test recorded) | 11 | 3 | 8 | 0 | 0 |
| `TestRelationalFunctionHandler` | 10 | 2 | 0 | 8 | 0 |
| `TestRelationalMapperCompilationFromGrammar` | 9 | 2 | 7 | 0 | 0 |
| `TestDataCompilationFromGrammar` | 8 | 2 | 6 | 0 | 0 |
| `TestFunctionCompilationFromGrammar` | 12 | 7 | 5 | 0 | 0 |
| `TestRelationFunctions` | 99 | 94 | 5 | 0 | 0 |
| `TestAggregationAwareCompilationFromGrammar` | 9 | 5 | 4 | 0 | 0 |
| `TestRelationFunctionMappingCompilation` | 32 | 28 | 4 | 0 | 0 |
| eleven more classes | 79 | 68 | 10 | 1 | 0 |
| **all 24, and the 11 texts with no test recorded** | **940** | **723** | **145** | **67** | **5** |

**The 46 and the 13 are the two mapping classes' rows** (27 + 19 missing checks; 3 + 7 turned away and 3 crashes).
(As measured on `main` at 230dcb6b. Since: PR #384 took two crashes on models outside the two classes, and views
following the edition took the relational class's 3 crashes and 4 of its 7 turned away: 60 turned away and no
crash remain in the ledger.)
The rest of the ledger holds 99 more missing checks, 57 more valid models turned away and 2 crashes on models
legend-engine refuses (an association with one property), outside mappings: a service's own tests and executions
(37 and 5), functions lite does not have yet (about 27: the TDS and `olapGroupBy` family, a relational function
handler's), a milestoned class's generated properties (13), persistence (13), an element declared twice (8),
data elements, function tests, unit types and graph fetch trees.

**Three of the 67 are no work: the user ruled them.** A class's property or an enumeration's value declared twice
is refused by lite at every door, where legend-engine warns (register row `S395`, 2026-11-21). The ledger marks
them with their register row and the test counts them apart (64 turned away, 3 ruled). The first audit of PR #382
found them: the ledger had called every row a defect. A search of the register by each group's words and by
concept found no other row a ruling covers; a row is checked against the register again before it is worked.

Two things the wider run showed about the measure itself:

- **The harvest's own label is not the verdict.** It records `compile` or `compile-error` from the test's call, and
  58 of the 960 rows are otherwise on the real engine (a test that catches its own error, a class whose errors are
  legend-pure's, a parser's error). So the test asks the engine, live, as every parity class here does.
- **Where both refuse, the sentence is not judged yet.** Of the 48 such cases in the two mapping classes, 39 differ
  in words or position alone and 9 name another cause (`RESULTS.md`). A later column of the same test.

## 2. Three causes most of the cases share

1. **The model drops what the doors read.** Both doors (text and JSON) keep the fact in the `Protocol` record, and
   the model record made from it does not: a store's stereotypes and tagged values (group A), the order and
   positions of a table's milestoning clauses (B), a Binding's model unit and the Binding on four kinds of line (G),
   a mapping's tests and suites, whole (H), a relation function's signature (O), a local property's type and
   multiplicity (I1, N), a runtime's repeated connection id (D), and the kind and members of a set the reader skips
   (I3). PR #372's three failed audits had this cause (the written sets). **The rule the series follows: an
   upstream's rule about what is written reads the written record; the model keeps what the door read, and lite's
   working lists are made from it.** Each fix carries the fact it needs into the model, through every rebuild
   (`NameResolverRebuildGuardTest`), in the PR that reads it.
2. **A view lite cannot expand fails the whole model** (`LiftedViews.liftAll`, strict since the ruling of
   2026-09-22). Seven of the 13 die there: a function lite lacks inside a view (`array_size`, three), a view's
   filter from another database (one), and a view's column mapped twice, which throws past the door (three, the
   500s). A mapping lite cannot expand has been a gap refused where a query reads it since 2026-12-16; a view is
   not yet. Changing that changes a ruling: the user's.
3. **A set lite cannot expand is skipped without a word, so nothing in it is checked.** `MappingNormalizer`
   catches the gap (lines 634 and 656) and the compile check moves on: an M2M set with no `~src`, with an exploded
   line or an enumeration transformer, a ModelJoin with a Pure end, a relation function with parameters. That is
   why every case of I1, I2, N and O compiles. The fix is a way to type what is written without the expansion,
   not a check added after it.

And one limit, named and not fixed by this series: **which error is reported when a model has two.** legend-engine
reports a store's before a mapping's and a class mapping's first pass before the root count; lite's order is the
reverse in places (the index, then the mapping's record, then `ModelIntegrity`). Each of legend-engine's tests has
one mistake, so the measure does not see it.

## 3. The groups: rule, legend-pure, lite, size

Sizes: S a day's PR, M two or three, L a feature. "Pure" is legend-pure 5.99.0's verdict on the same cases.

| Group (cases) | legend-engine's rule, where it is held | Pure | What lite lacks | Size |
|---|---|---|---|---|
| A. A store's unknown stereotype or tag (6) | `PureModel.resolveStereotype/resolveTag`, asked of a database's stereotypes (not its tags), a schema, a table, a column (the first of each name), a view; not a tabular function, a join or a filter | refuses a database's; compiles a column's; no grammar for the rest | the model drops store annotations; the rule exists for classes (`ModelIntegrity.requireAnnotations`, `MISSING_PROFILE_MEMBER`) | M |
| B. A milestoning column not on the table (6) | `HelperRelationalBuilder.visitMilestoning`: "Milestone column 'x' not found on table definition", clauses in written order | refuses | the check; the model folds the clauses to two slots and loses their order | S |
| C. A relation found twice (2) | a rule of a reference, not a declaration (`findRelation`): over the named database and its includes, a table or view counted once a schema block | compiles one, refuses the other at the declaration | the index is first-wins and hides duplicates; a reference carries schema and table re-joined | M |
| D. Two connections against one store in a runtime (2) | `HelperRuntimeBuilder`, after every pair is built; a Binding's and the ModelStore's skipped | no grammar | the check; `NameResolver.resolveRuntime` overwrites two spellings of one store | S |
| G. A Binding's two rules (2) | `buildSemiStructuredPropertyMapping`: the property is a class; the class is in the Binding's model unit, by identity; first pass, so before H, I, N, O | no grammar | the model drops the unit, and the Binding on a bare join, a local, an enumerated and a relation-function line | M |
| H. Tests inside a mapping (7) | legacy tests' query compiled whole and inputs resolved; a suite's ids, emptiness, one assertion a test | no grammar | the model keeps no test; three of the seven need the test's query typed | L: names and structure (4) S to M, the query (3) M to L |
| I1. An M2M set with no `~src` (5) | `ClassMappingThirdPassBuilder`: the value's type in the property's hierarchy either way, then multiplicity | refuses (strict subtype) | cause 3; a supertype value lite's typer refuses and the engine compiles | M |
| I2. An M2M property through an enumeration mapping (3) | the expected type is the mapping's first source value's | **compiles** (another rule: the property's type is the mapping's enumeration) | cause 3 | M, after I1 |
| I3. A class-typed M2M property against the target set's `~src` (4) | the target by id through includes; each leaf of an operation cast to a Pure set | refuses one; **compiles the three union cases** | the cast is given a type and compared with nothing; skipped sets' kind | M to L |
| M. A milestoned property read without its date (1) | the expression compiler's, for any lambda: an association-owned property, sentence fixed to `businesstemporal` | refuses, a wider rule | the typer reads it as a plain property | S to M, and it reaches function bodies |
| N. A ModelJoin (4) | two parameters paired with the association's ends by type, then by name; the body Boolean of one, typed per pair of sets | refuses all four, by name only | cause 3; a local's type | M |
| O. A relation function mapping (4) | unknown function, not a Relation (the declared type), primary key column, and arguments only in post-validation | refuses three; no grammar for the primary key | the model drops the signature; the primary key is read by nothing | S for three, M for the key |

The 13 valid models:

| Group (cases) | legend-engine | Pure | Why lite turns it away | Size |
|---|---|---|---|---|
| A view's column mapped twice (3, the 500s) | keeps the first, warns | compiles one, refuses two ("Multiple columns named") | `RelationType`'s unique names, thrown past the door | S, and a ruling |
| A quoted table name with dots (1) | schema and table stay apart, each name with its quotes | compiles | the model re-joins them into one bare string, and some twenty places split it again, at the first dot or the last | M to L (section 5) |
| A view's filter from another database (1) | looks in the named database's own filters | (refuses for another reason) | a model error in the view lift | S, with cause 2 |
| `array_size` in a view (3) | no dynafunction name is checked | no grammar | lite lacks the function, and cause 2 | none beyond cause 2; L as a feature |
| Unit types (3) | each unit a type; four functions | compiles one | lite has no unit types | L |
| A Binding on a relation function line (1) | the type rule is skipped where a Binding is | no grammar | the model drops the Binding there | M |
| An association line's join chain not from the source set's table (1) | a warning (an error on a set's own line) | refuses | lite applies the set's rule to the line it injects | S to M, and a ruling |

## 4. What each fix must show before it lands

The run that passed the fourth audit of PR #372, made repeatable. The audit starts when the code is final and runs
beside the rest (AGENTS.md, how a session works, step 5):

1. probes of the rule's edges written and run on the real engine before the fix is written; the shapes that show a
   rule become the fix's tests, the others stay in this record;
2. `CompileParityTest` on the fix: its group's rows gone, no row new;
3. lite's own suites and the stress corpus's models, for a model that newly fails;
4. the JVM and wasm compile times beside `main`'s (the user's rule), in the PR's description before it merges.

## 5. Probes run so far (the real engine and `main`, 2026-12-19)

**A quoted name with dots** (14 models). It is wider than the one case, and no small fix is right:

- legend-engine compiles, and lite refuses ("Can't find table"): the case itself; a quoted schema with a dot
  (`"s.1".T`); the name in a join, in a view's column and in a filter.
- **One shape binds the wrong table without a word:** with a top-level table `"a.b"` beside `Schema a ( Table b )`,
  a set on `"a.b"` compiles in lite and reads schema `a`'s `b`.
- legend-engine keeps a name's quotes and compares exactly: `a."b"` does not find a table declared `b`. Lite
  strips quotes and finds it (a missing check that is in none of legend-engine's tests).
- The cause is cause 1 again. Both doors keep schema and table apart; the model joins them into one bare string
  (`MappingFromProtocol.tableName`, `RelOpFromProtocol`), and that string is split again in some twenty places
  across the index, the normalizer, the resolver, the lowering, lineage and the test-data generator, at the first
  dot in some and the last in others. Looking the whole name up before splitting only moves the wrong binding.
  The fix is one spelling and one splitter (`RelationalIdentifier.parts`), or the pair carried: its own PR, with a
  query run on a database, not a line in a bugs PR.

**A class that writes `Any` as its supertype** (14 models: `extends Any` and its full path). legend-engine compiles
every one. Lite answered a 500 wherever such a class has a relational set, a subclass has one, `Any` stands beside
another supertype, or a line names its property by its edge point ("class unresolved on a hierarchy walk"). The
knowledge layer's loud walks asked the index for `Any`, which is no class of a model. Fixed by PR #384: the walks
stop below `Any`. Twelve of the fourteen compile there; the two whose set names a property by its edge point get
lite's refusal of that shape, as they do without `Any` (one of the valid models lite turns away, `RESULTS.md`).

**An association of one or three properties** (the ledger's two `testFaultyAssociation` rows). legend-engine refuses
it when it compiles ("Expected 2 properties for an association 'X'"). Lite said the same words from the model's
door as an `IllegalStateException`, which its routes answered as a 500. It is a compile error now, in the same
words; the two rows left the ledger with the fix (PR #384; crashes 5 to 3).

**Views** (15 models, through legend-engine, legend-pure's own compiler and lite), run to answer the user's
question of 2026-12-19, "Views - is that what pure does as well?":

| A view whose column or filter... | legend-engine | legend-pure | lite on `main` |
|---|---|---|---|
| calls a function nobody declares (`madeUp(T.NAME)`), mapped or not | compiles | compiles | refuses |
| calls `array_size(T.NAME)` | compiles | compiles | refuses |
| names a column its table has not | refuses | refuses | refuses |
| names a table or a join the database has not | refuses | refuses | refuses |
| names a filter the database has not | refuses | refuses | refuses |
| has two columns that each read another table, no join between them | refuses | refuses | refuses |
| maps one column name twice (the same expression, or another) | compiles | refuses ("Multiple columns named 'x' found in view V") | fails inside (a 500) |
| takes its filter from another database (`~filter [db]F`) | compiles | no such grammar | compiles |

So yes: both upstreams check a view's names and its one root table, and neither looks inside a column's
expression. They differ on one rule, a column name mapped twice, which is legend-pure's alone.

**An array operation in the relational language** (104 models through the real engine as a mapping's line, a
set's clause, a join, a filter and a view: `array-rules.tsv` beside this file, each held by `EngineArrayRulesTest`.
The same shapes were first run as a view's column, 92 models, and three of them through legend-pure's own compiler;
those runs were the session's and are not kept here). This is the group behind `testArrayFilterLambda...`: a
lambda over an array (`array_filter`, `array_transform`, `array_reduce`), a lambda's parameter (`$x`) and a `[*]` path in
`extractFromSemiStructured`.

- **legend-pure has no such grammar.** Its parser refuses the lambda ("expected: ')' found: '|'"). The rules are
  legend-engine's alone, so they hold on every edition.
- **Lite read none of it.** On `main` all 104 compiled, the 63 legend-engine refuses among them, and a query
  that read a line with a lambda failed inside lite (the translator had no arm for one).
- **Lite holds them now** (`RelationalArrayRules`, called where a database's and a mapping's names are checked):
  104 of 104 the same verdict, and the same sentence wherever legend-engine has one. (A line that
  breaks a rule and also names a column its table has not is refused by both. Lite names the column; the engine
  names whichever its one left-to-right walk meets first, the rule where the lambda is written before the column.
  Lite checks an operation's names before its rules. Found by the PR's audit and then run on the engine in both
  orders: the last two rows of `array-rules.tsv`.) Four it refuses with no
  sentence (a lambda where its compiler expects none); lite refuses those in its own words. A line the rules pass
  compiles and is a gap of lite's at the first query that reads it, as any shape the translator cannot write.
- **Four facts the engine's source does not show, each read off the running engine:**
  1. A column declared `JSON` is refused as an array lambda's collection, and a view's column always is, even one
     that maps a SEMISTRUCTURED column. Lite's model read `JSON` as SEMISTRUCTURED (cause 1 again); it is a type
     of its own now, read as before everywhere else. That includes the system metamodel's row for a column's type,
     which has no `Json` class and still reads a JSON column as `SemiStructured` (older than this fix, and in no
     row of the register: for the metamodel's own work).
  2. `array_reduce` refuses a decimal starting value (`0.5`), though its source reads as taking one: the test of
     the value's class names `Double` and `Float`, which in that file are the column types, not the numbers
     (checked in the jar's bytecode). Lite follows the answer. One for the list sent to the Legend team.
  3. An argument after a filter's or a transform's lambda is not read at all, nor are the values of a `[a, b]`
     list: an unbound `$z` there compiles.
  4. A view whose column reads a second table only inside an array lambda compiles, though a view of two root
     tables is refused: the root-table check does not look inside a lambda. For the views fix to weigh.
- **A view's lambda stopped at the view's wall** ("not supported by this platform yet"), a refusal of the whole
  model, until views followed the edition (below).

**Views follow the edition** (built 2026-12-20 on the user's answer of 2026-12-19, section 6; the design's
amendment of that day has the table). What the build showed, through `CompileParityTest` and the probes above:

- **Seven rows leave the ledger and none is new** (crashes 3 to 0, valid models turned away 64 to 60): the three
  views that map a column name twice compile on legend-engine's route, which reads the name's first mapping; the
  three `testArrayFilterLambdaOver...` views and `testFilterFromNonIncludedDatabase` compile, their views a gap
  of lite's and no longer the model's error. The two `...Rejects...` models stay refused, now in legend-engine's
  sentence (PR #385's rules), where they were refused for lite's gap.
- **No test of lite's own expected the old strictness**: lite's suites pass unchanged.
- **Four things the build and its first audit found:**
  1. A view lite cannot lift needs its shape kept. A query that named one (`#>{db.V}#`) was told "unknown table
     'V'", and the first fix refused a function naming it at compile, on every edition, where legend-engine
     compiles (the first audit's M1; it also kept the gap in the index, which phase E does not write to: M2). The
     view keeps its lifted function, as its declared columns and the gap. What reads the columns is typed, and the
     query that needs the rows is refused in the lift's words ("the view 'V' of model::DB is not supported: ...").
  2. `extractFromSemiStructured` written with two arguments, or a type that is no string, failed inside lite (an
     `IllegalStateException` of the translator). It is a gap, as the engine compiles it.
  3. Naming the lifted view functions through the index's function list expanded every mapping on the compile
     route. They are named through the index's views.
  4. A name's second mapping is still read by the root-table rule: legend-engine refuses `x: T.NAME, x: T2.LABEL`
     as a view of two root tables, whichever comes first (run 2026-12-20, after the audit's S3). Lite reads it so.
     A `PRIMARY KEY` on a second mapping compiles in the engine, and marks the name, so its first mapping, in both.
- **Older than this, found by the audit, for its own fix:** a view column `x: @T_T2 | T3.LABEL`, whose join does
  not reach the table it reads, compiles in both upstream compilers and in lite, and lite plans it reading T2's
  `LABEL` for T3's without a word.

**A view's record** (the third round, 2026-12-20, after the second audit; 50 more views through both upstream
compilers, 65 with the first 15: `view-rules.tsv` beside this file, each rule held by `ViewsByEditionTest`). The
second audit found two holes of one cause: the view's own errors were found by the lift as it translated, so a
shape lite cannot write, met first, hid every error after it, and a name the lift never read (a filter reached
through joins) was never checked. The fix is a record of the view as written (`ViewRecord`), read before
anything is translated, in the order legend-engine reads a view. What the probes showed:

- **The root table is one rule in both compilers**, the same code in each (`findMainTable`), and not the rule
  lite had. Each column names at most one root: a column its table; a column reached through joins the table its
  chain starts from, walked back one join at a time; a function its arguments' table when they name exactly one
  between them, counting a table once for each argument (so `concat(T.A, T2.B)` names none, and neither does
  `concat(T.A, T.B)`); a literal and a `{target}` none. The view's root is the one table its columns name. Lite's
  rule was the tables of its non-join columns, which refused a view both compile (one column of two tables beside
  a root) and compiled one both refuse (`id: T.ID, x: @T2_T3 | T3.LABEL`, a join that does not start at the
  root). Lite has the upstream rule now, in their sentences ("View: V contains multiple main tables: [T,T2] ...",
  "Unable to determine mainTable for View: V"). The table one column of two tables reads that the view never
  joins is a gap of lite's at the query.
- **Both refuse a filter or a join no database declares**, the filter first, then each join it is reached
  through; and a join a column navigates. Lite's sentences for them are legend-pure's now ("The filter 'NOPE' has
  not been found.", "The join 'NoJoin' has not been found in the database 'DB'"), as its sentences for a missing
  table and column are; legend-engine's say "Can't find filter 'NOPE' in database 'DB'".
- **The order is legend-engine's**: a column's names, the root table, a group-by key, the filter (three views with
  two errors each).
- **Both compile a filter whose condition reads a table the view never joins** (`~filter F2` over `T2`, the
  view's columns all of `T`). This is the shape the ruling of 2026-09-22 was made on. Lite compiles it since this
  change, and the query that reads the view is refused. Asked of the user, 2026-12-20 (section 6).
- **legend-pure alone** refuses three more things, each compiled by legend-engine:
  1. A column that names a table of a database the view's own does not include, a join's `{target}`, or, through
     a join, no table at all (`x: @T_T2 | concat(T2.A, T2.B)`, `x: @T_T2`): "All tables referenced in View: V
     should come from the View's owning or included DB: 'model::DB', table: 'OT' does not" (`'null'` for the last
     three). **Held** on legend-pure's edition and lite's (`ViewRecord.tableOfAnotherDatabase`); on
     legend-engine's a `{target}` column compiles and is a gap of the lift, where lite refused the model.
  2. A group-by key of a table that is not the root ("View: V has a groupBy which refers to table: 'T2' which is
     not the mainTable: 'T'"). **Not held yet**: lite compiles it on every edition and refuses the query.
  3. A literal as a column (`x: 'abc'`, `n: 1`): "Literal are not currently supported in Views". **Not held**: it
     reads as a gap of legend-pure's, and lite writes such a column.
- **legend-engine alone** refuses a view whose `~filter` is declared by a database its own includes ("Can't find
  filter 'IF' in database 'DB'": it looks in the database's own filters); legend-pure compiles it. **Not held
  yet**: lite finds the filter through the includes on every edition, as before.
- **Sentences that differ where both refuse**: for a chain written out of order (`@T2_T3 > @T_T2 | T2.LABEL`)
  legend-engine lists `[T,T2]` and legend-pure `[T,T3]`; lite lists legend-engine's. legend-pure fails inside (a
  class cast) on any filter reached through joins, so that shape has legend-engine's answers alone.
- **Where lite stands after it**: on the 77 views run through legend-engine (these 65 and 12 run on it alone
  in the first rounds) lite's engine route gives legend-engine's verdict on 75. The two it compiles and
  legend-engine refuses are the filter of an included database (above) and a table declared by a database and by
  one it includes (group C, a relation found twice). Of legend-engine's 960 compile fixtures one more answer
  moves than on the PR's first heads, a sentence: `testMissingJoin`, a view's column through a join no database
  declares, refused in legend-pure's words where it was refused in lite's.
- **Found beside, each for its own fix**: a database filter whose own condition navigates a join no database
  declares is checked by nothing until a view reads the filter (not run on the upstream compilers); the system
  metamodel and the lineage read a view's first mapping of each name alone, so a name's second mapping is in
  neither (no query reads it).

**A table's milestoning** (group B; 26 tables through both upstream compilers, `milestoning-columns.tsv` beside
this file, 2026-12-20).

- **Both refuse a milestoning clause that names a column its table does not declare**, a mapping reading the
  table or not: legend-engine "Milestone column 'x' not found on table definition", legend-pure "Column: x not
  found in Table: T". The first missing one as written: clauses in their order, a clause's columns in its own
  (from then thru, in then out). Names compare exactly; a column of another table is not found; a table in a
  schema is held to the same; a dimension written twice has both clauses read.
- **Both refuse a column declared in quotes** (`"FROM_Z" DATE` with `BUS_FROM = FROM_Z`): each keeps a
  declaration's quotes in the column's name, and a clause names a bare identifier (both parsers refuse a quoted
  one there). Found by the PR's audit, then run on both; lite holds it.
- **Both compile** a milestoning column that is no date (a VARCHAR, an INT) and one column for both ends.
- **A table's milestoning is read before its joins**: a join on the undeclared name is refused for the milestoning.
- **Lite compiled all of them.** It read a milestoning name as a column of its table whether the table declared it
  or not, and its model kept two slots, which lose the order and a dimension written twice. The model keeps the
  columns as written now, and the check is the model's, on every edition, in legend-engine's sentence. No test
  of lite's own had such a table. The ledger's six `testMissingColumnOnMilestoning` rows leave (missing checks
  145 to 139).

## 6. The user's rulings for the series (2026-12-19)

Asked, in one message, three numbered items and then the question. The items, as written:

1. "**Views.** Your ruling of 2026-09-22 makes a view lite cannot expand fail the whole model. legend-engine
   compiles such models. I recommend it becomes a refusal where a query or mapping reads the view, as mappings have
   been since 2026-12-16. That fixes four of the 13 with no feature work."
2. "**Rules only one upstream holds.** I recommend each is held on that upstream's edition and on lite's own, so
   Studio's route never refuses what legend-engine compiles. Where legend-pure has no such construct (a Binding on
   a mapping line, mapping tests, runtimes), legend-engine's rule holds everywhere. This settles: eight checks only
   legend-engine makes; a view's column mapped twice (legend-engine keeps the first, legend-pure refuses); an
   association line's join chain (legend-engine warns, legend-pure refuses)."
3. "**Landing the series.** I recommend I land each fix without asking again when the test shows only ledger rows
   leaving, and bring you anything else that moves."

The question: "May I change the 2026-09-22 view ruling as in 1, hold one-upstream rules by edition as in 2, and
land each fix of the 46 and the 13 without asking again under the condition in 3?"

The user: "Views - is that what pure does as well?  I think views and everything else should follow it's edition
just like everything else / Yes on rules only 1 upstream holds, do the right editions where they exist / Yes on
landing".

What the answers settle, and what they leave to confirm:

- **A rule one upstream holds** is held on that upstream's edition and on lite's own ("Yes on rules only 1 upstream
  holds, do the right editions where they exist").
- **A fix lands without a question** when `CompileParityTest` shows only rows leaving the ledger and no row new
  ("Yes on landing"). Anything else that moves is brought to the user.
- **Views follow the edition** ("views and everything else should follow it's edition just like everything else").
  The user did not take item 1 as written (a refusal where the view is read, on every edition), and said nothing
  of lite's own edition. The author's reading went back to them as a table by edition, built as PR #386: names and
  the one root table, which both upstreams refuse, on every edition; legend-pure's rule of a column name mapped
  twice on legend-pure's edition and lite's, legend-engine's edition keeping the first as legend-engine does; what
  is inside a column's expression typed at compile on lite's edition alone, and refused where a query or a mapping
  reads the view on the others; a view lite cannot lift yet failing no build. Asked "Is the table above the
  reading of "views follow the edition" you want, so that PR #386 can land?", **the user, 2026-12-20: "Okay"**
  (the design's amendment has the table and these words).
- **Asked 2026-12-20, not answered yet** (the second audit of PR #386, M2): "May I record in the design that a
  view whose filter reads an unjoined table compiles on every edition, as both upstream compilers compile it, and
  is refused at the first query that reads it?" The other answer offered: refuse it at compile on lite's own
  edition. It is the shape the ruling of 2026-09-22 was made on, and the table above does not name it. PR #386
  does not land before the answer.
