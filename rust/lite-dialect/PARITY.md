# Dialect parity: DuckDB, H2, H2Modern, the engine-text dialects, Postgres, SQLite, Trino, Databricks, ClickHouse,
# BigQuery, Snowflake, MariaDB, MySQL and MongoDB (2026-11-04)

Every dialect Rust answers, held to the JVM's own answers on the golden oracles (docs/rust-port/PHASE1.md §4): DuckDB
(step 3, its renderer and passes), the H2 family's execution dialects, H2 and H2Modern (step 4b), the engine-text
dialects, EngineStyleH2, EngineStyleDB2 and EngineStyleComposite (step 4c), Postgres (step 5b), SQLite (step 5d), Trino
and Databricks (step 6b), ClickHouse and BigQuery (step 6c), Snowflake (step 6e), MariaDB and MySQL (step 6f), MongoDB
(step 6g: its aggregation pipeline and JSON writer). (The engine-text dialects were deleted 2026-11-30; the edge's
spellings are the twelve dialects' upstream style: the last section.)
Each is ported from
its Java class, over a walk that keeps Java's identity semantics and a port of the typing rules Java's constructors
apply. This file measures each on the oracles and says what of Java it does not reproduce exactly.
A `Character` predicate a dialect's Java calls (`isDigit`, `isLetterOrDigit`, `isWhitespace`) is the build JDK's own
class of the UTF-16 unit Java's `charAt` gives it (`lite_javacompat::character`, walked over all 1,114,112 code
points against `oracles/java-compat/extras/char-classes.tsv` by `//rust/lite-javacompat:char_classes_test`).

Measured by `tests/dialect_differential.rs` over `//rust/oracles:mir_dump` (`mir/mir-dump.jsonl`),
`//rust/oracles:h2_dump` (`mir/h2-dump.jsonl`), `//rust/oracles:dialects_dump` (`mir/dialects-dump.jsonl`, the ten Java
dialects left after the H2 family's switch), `//rust/oracles:sqlite_arms` (`mir/sqlite-arms.jsonl`, the SQLite arms no
lane reaches, rendered by Java's own SQLite), `//rust/oracles:dialect_arms` (`mir/dialect-arms.jsonl`, the eight dialects
left to port over inputs that reach every arm each decides, rendered by Java's own dialects) and
`mir/tagged-engine.jsonl` (the one engine-text query holding a tagged value, as the shim sends it; deleted 2026-12-01 with
the engine-text dialects), an input more than one holds (the same dialect, op, configuration and MirJson; an
engine-text dialect's default configuration and the first dump's none are one) counted once:

- `<dialect>_renders_as_java_does` (`duckdb_`, `h2_`, `h2modern_`, `enginestyleh2_`, `enginestyledb2_`,
  `enginestylecomposite_`, `postgres_`, `sqlite_`, `trino_`, `databricks_`, `clickhouse_`, `bigquery_`,
  `snowflake_`, `mariadb_`, `mysql_`, `mongodb_`): every
  distinct input of the dialect, answered by a fresh Rust dialect of that
  name and configuration (made by the seam's `open`, as the JVM's shim makes it) and compared with the fresh JVM
  dialect's answer -- the SQL text exactly, a statement's binds, regions and raise sites (its `sites`, main's at
  `8d6bc27c5`, compared since 2026-11-30; an answer frozen before them is a statement of none) as Java's record text, a
  refusal by its Java class and message, an engine-text op's string (or a select list's null); at least the dialect's floor
  (`tests/<dialect>-floor.txt`) identical;
- `typing_reproduces_javas_facts`: every node of every distinct statement of the oracles (all dialects: one tree), its
  type fact recomputed by `src/typing.rs` from its children's and compared with the fact Java's constructor stored;
  every projection frame's outputs, union's labels and join's delivered columns likewise;
- `the_seam_answers_as_<dialect>s_renderer_does`: every op of the dialect's inputs answered through the seam
  (`SEAM.md`) exactly as a direct call answers it (an engine-text dialect's, each alias of each rendered query too, as
  `renderedAlias` after the render).

```
cd rust
LITE_ORACLES="<mir-dump.jsonl> <h2-dump.jsonl> <dialects-dump.jsonl> <sqlite-arms.jsonl> <dialect-arms.jsonl> ..." \
  cargo test --release -p lite-dialect --test dialect_differential -- --ignored --nocapture
```

(`LITE_ORACLES` names the oracle files, separated by whitespace; `LITE_DIALECT_MISMATCHES=<dir>` writes each dialect's
every mismatch to `<dir>/<dialect>.txt`.)

**Since `main`'s merge at `c4a39e06d` (2026-11-10; docs/rust-port/PHASE2.md §4, the merge's entry).** The oracles are
`main`'s Java's answers: every frozen file re-answered by `main`'s dialects (`oracles/mir/ReAnswer.java`, the inputs
byte for byte; 4,443 rows moved, each a hunk of the replay), and a seventh file, `//rust/oracles:merge_arms`
(`mir/merge-arms.jsonl`, `oracles/mir/MergeArms.java`), holds the arms `main` added that no frozen input reaches
(LIST_AT, a raw grid's report in each part, a CSV file's load, H2's folded navigation, JSON_TYPE and domain guard, one
alias in two query blocks) on each of `main`'s 15 dialects. H2Modern is no dialect (`main` folded it into H2): its lines
are H2's, and `h2modern_renders_as_java_does` and its seam twin are gone. Every dialect renders all of its distinct
inputs as `main`'s Java does, the first measurement: DuckDb 16,225, H2 22,259, EngineStyleH2 2,176, EngineStyleDB2 127,
EngineStyleComposite 95, Postgres 11,701, SQLite 2,600, Trino 2,701, Databricks 2,702, ClickHouse 2,714, BigQuery 2,714,
Snowflake 2,716, MariaDb 2,705, MySql 2,705, MongoDb 2,677. The per-dialect sections below were measured before the
merge, over the old answers; their counts are history, their findings stand unless `main`'s Java changed them (H2's
navigation, the list bound once, MySQL's JSON null, ClickHouse's NOT, the alias's block).

**Since `main`'s merge at `4dfbb5b76` (stage A, ruling 46, 2026-11-23).** The six frozen files are `main`'s Java's
answers again (`oracles/mir/ReAnswer.java --refreeze`): 12,102 answers moved, each a hunk of the A2 replay, measured
commit by commit (`oracles/mir/attribution-2026-11-23-stageA.tsv`); 252 lines whose input `main`'s MirJson no longer
reads (a sourceUrl with no form, a loadCsv with no types) are gone, and a line `main` reads but writes otherwise carries
its frozen `input` before `main`'s `mir`. Sixteen files join them: `//rust/oracles:stage_arms` (the replay's arms, one
per theme, `oracles/mir/StageArms.java`) and the suite's own calls at the seam (`:suite_dump`, `:suite_scan` under the
corpus lanes' scan order, `:suite_enginetext`). Every dialect renders all of its distinct inputs as `main`'s Java does:
DuckDb 69,929, H2 33,610, EngineStyleH2 3,564, EngineStyleDB2 1,464, EngineStyleComposite 1,431, Postgres 20,602,
SQLite 5,220, Trino 4,566, Databricks 4,562, ClickHouse 4,572, BigQuery 4,563, Snowflake 4,572, MariaDb 4,553, MySql
4,547, MongoDb 3,985.

**Since `main`'s merge at `8d6bc27c5` (stage B, rulings 46 and 48, 2026-11-30; re-frozen 2026-12-01).** The 21 frozen
files are `main`'s Java's answers in `main`'s form (`oracles/mir/ReAnswer.java`): every input `main`'s MirJson reads is
written again in its form, and 6,682 answers moved, each a hunk of the B2 replay measured commit by commit
(`oracles/mir/attribution-2026-11-30-stageB.tsv`); 86,903 lines `main` no longer reads or answers are gone (a Cast or
Case with no reason above all; the engine-text dialects and ops, and with them `:suite_enginetext` and
`mir/tagged-engine.jsonl`). New: the B2 replay's arms (`//rust/oracles:stageb_arms`, one file per helper and theme),
`main`'s own suite's calls at `8d6bc27c5` (`:suite_8d6bc27c5`, `_upstream`, `_scan`, `_tagged` in the seam's form,
`_raw`), Java's crashes (`:crashes`, compared with nothing: `dialect_crash_test` answers each without a panic) and the
deliberate list (`oracles/mir/deliberate-differences.tsv`: register S1113's six SQLite statements, which `main` answers
two ways; a listed statement is held to the list, never counted identical). Every dialect renders all of its distinct
inputs as `main`'s Java does, SQLite's six listed aside: DuckDb 162,480, H2 109,626, Postgres 65,131, SQLite 37,812,
Snowflake 34,977, ClickHouse 34,926, BigQuery 17,588, Databricks 17,577, MariaDb 17,521, MySql 17,515, Trino 17,504,
MongoDb 15,148.

**Since `main`'s merge at `f9d7c7c530` (stage C, rulings 51 and 52, re-frozen 2026-12-07).** The 44 frozen files are
`main`'s Java's answers at `f9d7c7c530` (`oracles/mir/ReAnswer.java`, `main`'s form unchanged): 7,459 answers moved,
each a hunk of the C2 replay measured commit by commit (`oracles/mir/attribution-2026-12-07-stageC.tsv`: the upstream
style answering as the product and its raw statements run as written, ruling 52; H2's regexp_replace, DuckDB's NaN,
Snowflake's FF9, MySQL's trim; S1113's six); 13,216 lines `main` no longer reads or answers are gone (FLOOR_RAW and
FLOAT_SHORTEST_TEXT calls; the corpus lanes' scan order, and with it `:suite_scan` and `:suite_8d6bc27c5_scan`); the
upstream raw statements of DuckDB and Postgres are answered by the tests' harness style too (`{"style":"harness"}`,
19,236 lines). New: the C2 replay's arms (`//rust/oracles:stagec_arms`, `oracles/mir/ArmsC.java`) and `main`'s own
suite's calls at `f9d7c7c530` (`:suite_f9d7c7c530`, `_upstream`, `_harness`, `_raw`). Every dialect renders all of its
distinct inputs as `main`'s Java does, SQLite's six listed aside: DuckDb 202,097, H2 137,805, Postgres 91,309, SQLite
55,782, Snowflake 51,929, ClickHouse 51,880, BigQuery 34,721, Databricks 34,711, MariaDb 34,650, MySql 34,644, Trino
34,638, MongoDb 32,266.

**Since `main`'s merge at `2a35b99442` (stage D, ruling 54, re-frozen 2026-12-08).** The 55 frozen files are `main`'s
Java's answers at `2a35b99442` (`oracles/mir/ReAnswer.java`, `main`'s form unchanged), the styles `main` deleted
re-keyed to the product: a `{"style":"upstream"}` line of H2 to legend-engine's settings
(`{"settings":[["MODE","LEGACY"],["DEFAULT_NULL_ORDERING","HIGH"]]}`, `main`'s `new H2(List<Setting>)`), of every other
dialect and every `{"style":"harness"}` line to `null`; 126,756 re-keyed lines whose new key a product line already
holds (the same answer, checked) are gone, the 39,821 twinless kept, and dialect-arms' 88 in-file duplicates are gone.
38,989 answers moved, each a hunk of the D2 replay measured commit by commit
(`oracles/mir/attribution-2026-12-08-stageD.tsv`: Snowflake's fold of a bare name, 91d4e42f4c; DuckDB's ORDER BY labels
and variant check, cffd5133a4; H2's `JSON_ARRAYAGG` order, 2de300c185; SQLite's `CHECK` and drop, MariaDB's and MySQL's
drop, 2ad1490490; 104 re-keyed lines the product answered already; S1113's 4). The 167,365 raw statements went in D2
with their four files. New: the D2 replay's arms (`//rust/oracles:staged_arms`, `oracles/mir/ArmsD.java`;
`ArmsStyle.java` and `ArmsC.java` retired) and `main`'s own suite's calls at `2a35b99442` (`:suite_2a35b99442`,
`_settings`). Every dialect renders all of its distinct inputs as `main`'s Java does, SQLite's six listed aside: DuckDb
152,424, H2 140,911, Postgres 58,152, SQLite 44,983, Snowflake 43,069, ClickHouse 43,016, BigQuery 25,857, Databricks
25,847, MariaDb 25,787, MySql 25,781, Trino 25,774, MongoDb 23,365 (fewer than stage C's but H2's: the raw statements
deleted and the style statements merged into their product twins).

**Since `main`'s merge at `5947f98e7b` (stage E, rulings 58-62, re-frozen 2026-12-20).** The 63 frozen files are
`main`'s Java's answers at `5947f98e7b` (`oracles/mir/ReAnswer.java`, stage D's program without its re-key). 2,072
answers moved, each a hunk of the E2 replay measured commit by commit (`oracles/mir/attribution-2026-12-16-stageE.tsv`:
HUGEINT's 39 digits and ClickHouse's recursion depth, dbb24abbe7; H2's time bucket and maxBy/minBy, 638b763be5;
RootNumericTypes's look-through, 00982eb284; S1113's 4); H2's `TIME_BUCKET` of no argument, now main's JDK crash, went
to `crashes.jsonl`. New: the E2 replay's arms (`//rust/oracles:stagee_arms`: `oracles/mir/ArmsInputsE.java`,
`ArmsE.java`) and `main`'s own suite's calls at `5947f98e7b` (`:suite_5947f98e7b`, `_settings`). Every dialect renders
all of its distinct inputs as `main`'s Java does, SQLite's six listed aside: DuckDb 166,901, H2 150,287, Postgres
64,506, SQLite 49,140, Snowflake 46,857, ClickHouse 46,802, BigQuery 29,554, Databricks 29,538, MariaDb 29,480, MySql
29,473, Trino 29,465, MongoDb 27,032.

# DuckDB

## The numbers

**16,154 of 16,154 statements identical (100 %)**; the floor (`tests/duckdb-floor.txt`) is 16,154. Step 1 (every pass
a stub) was 15,602.

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 1,346 | 0 | 0 | 0 |
| `dml.render` | 773 | 0 | 0 | 0 |
| `dml.renderStatement` | 773 | 0 | 0 | 0 |
| `query.render` | 1,023 | 0 | 0 | 0 |
| `query.renderStatement` | 12,239 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 11,183, `SqlWith` 2,056, `SqlUnion` 23, `CreateTable` 859,
`InsertValues` 840, `DropTable` 479, `InsertFromTable` 448, `CreateTempTableAs` 90, `InsertSelect` 88, `DeleteWhere` 38,
`Merge` 26, `Update` 16, `CreateSchema` 8. All 10 of Java's DuckDB refusals are reproduced, class and message, and Rust
refuses nothing Java rendered (step 1's 73 wrong refusals -- 72 folds, one checked-defects envelope -- are now Java's
`list_reduce` and list-lambda spellings). The 72 statements that bind or write a region carry Java's record text
exactly. (Since step 4b a statement is identical only with its binds and regions Java's record text; DuckDB's count did
not move.)

**Typing, over the first dump's every line: 1,494,436 facts of 26,095 statements, 0 different** -- every `Call` rule the
dump exercises (165 functions),
`Case` (24,368), `Cast` (35,557), the reducers and windows, the decimal and float literals, `ScalarSubquery`,
`StructGet`/`StructLit`, `FoldCall`, and 60,597 select outputs, 22,594 join outputs, 365 union labels, 8 star frames'
pad neutralizations, 192,143 projection slots' origin normalization.

The step 1 differences, by the pass that closed them: the Float canon's expansion with the substring clamp over it
(315), `UnqualifyPivotArgs` (75), `FoldToListReduce` (72), `SubstringClamp` alone (36, all 30 DML differences among
them), `VariantEgress` (28), `QuantileOrder` (18), `StoredReads` (7), `CheckedDefectsToLists` (1).

## What is ported

- **The passes** (`src/passes.rs`, `src/carrier.rs`, `src/scan_order.rs`), in Java's order (`ansi::render_passes`,
  `passes::duckdb_passes`): `FloatPrintText.Expansion`, `FloatCanonText.Expansion` (their binding forms too, which
  DuckDB does not use), `CarrierStrategies` (the whole class, over any `Caps`; identity on DuckDB's), `QuantileOrder`,
  `UnqualifyPivotArgs`, `FoldToListReduce`, `CheckedDefectsToLists`, `SubstringClamp`,
  `ConstantKeysAsExpressions` (both modes), `OuterJoinSubqueryFilters`, `StableScanOrder` with `ScanOrder` (under
  `DuckDb::engine_scan_order`), `VariantEgress`, `StoredReads`, and `Stars`. `ExplosionMarkers` and
  `FoldsAsRecursiveCtes` are not reached by any DuckDB pass (they are other dialects' passes) and wait for theirs.
- **The typing** (`src/typing.rs`, Java's `SqlTyping`): `callType` (every kind rule and nullability arm), `caseType`,
  `castType`, `membershipType`, `reduceCollectionType`, `reducerType`, `arrayLitType`, `structLitType`,
  `structGetType`, `scalarSubqueryType` with its one-row proof, `checkedOneType`, `foldType`, `windowType`,
  `decimalLitType` (over BigDecimal's text: precision, scale, `setScale(0)`, `bitLength`), the decimal and numeric
  promotions, `uniform`/`branchPromote`, `slotNullable`, `reconcileSlot`, `reconcileUnionLabels`,
  `wherePadNeutralized`; and `SqlExpr.children()`, `SqlAgg.aggregatesSelect`, `SqlQuery`/`SqlSource` `outputs()` and
  `alias()`, `Join.delivered`; `taggedType`/`taggedListType` (2026-11-30: a tagged value or list crosses the seam in
  its own form, below). Not ported: `subsumes` and `whereNullRejections` (no dialect calls them).
- **The constructors** (`src/build.rs`): every MIR record's canonical constructor as Java writes it, each computing its
  fact through `typing` -- `Call`, `Case`, `Cast`, `Group`, `ArrayLit` (with and without a given type), `StructGet`
  (likewise), `StructLit`, `Membership`, `ReduceCollection`, `OrderedListAgg`, `Reducer`, `ScalarSubquery`,
  `CheckedOne`, `CompactList`, `WindowCall`, `FoldCall`, the literals; `SqlSelect` (outputs rebuilt from the
  projections, a star frame's pads neutralized), `Projection` (an attached output normalized to `DERIVED`), `SqlUnion`
  (labels reconciled, two branches at least), `SqlWith`/`prepend`, `Join` (its ON kind-coupled, its columns
  delivered), and the `with*` copiers. The renderers' own built trees go through them too.

## Identity: where Java's `==` mattered

Java's walk (`SqlRewriter`) hands a node on as it is when no child changed (`==`) and rebuilds it through its record
constructor when one did; the constructor recomputes the node's fact, a select's outputs, a union's labels, a join's
columns. Rust has no identity, so every step answers `Rw::Same` (Java's `return e`) or `Rw::New` (anything else, an
equal copy included), and the walk rebuilds through `build` exactly where Java would. It matters in the output: a
rebuilt `ArrayLit` or `StructGet` loses the type it was given (the walk uses their one-type-less constructors), a
rebuilt `Lambda`'s fact becomes `UNKNOWN`, a rebuilt select's outputs adopt its projections' facts -- each pinned by a
unit test (`src/pass_tests.rs`). The passes' own identity tests, each reproduced:

- `SubstringClamp`: `clamped != st` -- a literal start of 1 or more leaves the call (and so its parents) as it came;
- `ConstantKeysAsExpressions`: `k != e`, the select rebuilt only when a key was cast;
- `OuterJoinSubqueryFilters`: `from == s.from()` through its join tree;
- `StoredReads`: a statement over no read table is returned as it came, a select whose stars reach no read table too;
- `VariantEgress`: `any ? withProjections(ps) : s`, root only; its union is always rebuilt (`new SqlUnion`), so its
  labels re-reconcile;
- `UnqualifyPivotArgs`: every pivot is rebuilt, so a select over one always recomputes its outputs;
- `FloatCanonText.Expansion` and `FloatPrintText.Expansion` (binding forms only, not DuckDB's): an equal call is looked
  up by record equality (a `HashMap`) and Java hands back the very node it built before, shared in the tree; Rust
  hands back a copy. The text is the same; only a later pass keyed by identity could tell, and none runs on DuckDB.
- `StableScanOrder` and `ScanOrder`: `stabilize` answers `Same` exactly where Java returns its input (its caller's
  `st == inner`), `walkFrom` where its source comes back (`l == left && r == right` for a join), the select hook where
  it returns `s`, `baseTableReducers` where its lazily copied list stays unmade; a firing is counted where the output
  differs from the input by `equals` (Rust's `PartialEq`). Its maps (`cteOrds`, `frames`, the frames needing order) are
  only looked up.
- `CarrierStrategies` (`src/carrier.rs`, every rule and helper over any `Caps`; on DuckDB's every hook answers `Same`):
  hooks answer `Same` exactly where Java returns its input; `substParam`, `remapAlias` and `literalNullTests` rebuild a
  node only where a child changed, through `carrier::with_children` (Java's `SqlExpr.withChildren`, which -- unlike
  the walk's constructors -- keeps an array literal's and a field read's given type and a lambda's own fact). Its JSON
  folds read literal JSON through `src/json.rs` (Java's `com.legend.sql.Json`: `parse`, `unescapeString`,
  `canonical`, `BigDecimal.toString`): an object keeps insertion order with a repeated key replaced in place, and that
  order reaches the folded text. `LIST_REDUCERS` is only looked up.

Map order reaching output: `StoredReads`' PIVOT refusal prints a table's read columns as Java's `HashMap` key set;
`java::hash_map_order` models `HashMap<String, _>` iteration (String.hashCode, the spread, the table doubling past
three quarters, a bucket's insertion order). Every other map or set of these passes is only looked up.

## What Java does that this does not reproduce exactly

None of these reaches the dump; each is a refusal's wording, an input the corpora do not hold, or a pass DuckDB does
not run.

- A `ClassCastException`'s message names the classes as `com.legend.sql.SqlExpr$X` without the JVM's module suffix
  (`... are in unnamed module of loader 'app'`); a reducer cast where it is no `SqlExpr` record is named
  `SqlExpr$Reducer` (Java's class is `com.legend.sql.SqlAgg$Reducer`), and a `DeferredTdsString` over a union names
  `SqlExpr$SqlUnion`. (The walk's pivot-USING cast names `com.legend.sql.SqlAgg$Reducer` as Java does, since step 6b.)
- A message that embeds a whole MIR node (the walk's "a pass rewrote a stored read's column into <node>") writes the
  node's simple name, not Java's full record `toString`. (`part()`'s "a date call's first argument is its part, not
  <node>" writes the whole record since stage B, 2026-11-30: main's suite feeds it malformed trees.)
- `CellTexts.Expansion` (`src/texts.rs`, main's at `8d6bc27c5`) drops the lowering's `COALESCE(.., '')` only around a
  row's join the pass wrote, which Java tells by identity (an `IdentityHashMap`); Rust tells it by equality, matching
  each join it wrote once, so an equal join written by the lowering itself inside the same wrapper (none is) would be
  unwrapped too.
- An index past the end is refused in `ArrayList`'s words (`Index 1 out of bounds for length 1`); Java's two-element
  `List.of` words it `Index: 1 Size: 1`.
- The Float expansions' equal-call lookup compares a double by its text and value, so a NaN-valued call never matches
  an earlier one; Java's record equality (`Double.compare`) finds it.
- `java::hash_map_order` does not model a bucket of eight or more keys, which Java turns into a tree.
- `CarrierStrategies` (not run on DuckDB): a refusal that embeds a node (the FULL OUTER sort key's), and a pivot
  value's generated column name over a non-literal node, write a short name where Java writes the record's whole text
  (literal values print Java's exact text); `json.rs`'s refusals of a malformed number, a cut-off string (Java's
  `StringIndexOutOfBoundsException`, worded differently across JDKs) and an index past `outputs` are close to Java's
  words but not exact; a lone surrogate written `\uXXXX` becomes U+FFFD (a Rust string cannot hold it).
- `StableScanOrder`'s firing count is per pass object (Java's is a static `AtomicLong`), and `ScanOrder`'s one-argument
  `stabilize(q)` overload (no frames) is the two-argument one over an empty set; the dump never sets the flag, so the
  pass is held by its unit tests alone.
- `ddlIdentifier`'s `toUpperCase(Locale.ROOT)` is Rust's `to_uppercase`: the same special casing, but each from its own
  Unicode version.
- `sourceUrl`'s `Path.of(URI.create(url))` is a hand-written POSIX reading (the path's escapes decoded, repeated and
  trailing slashes dropped); its refusals of an authority, a query, a fragment or an opaque URI keep Java's
  `IllegalArgumentException` and wording, but not `URI.create`'s syntax errors.
- `RawSqlBoundary.translated`'s regular expressions are hand-written matchers, Java's semantics (ASCII `(?i)`, `\w`,
  `\s` and `\b`); a `CREATE TABLE ... (` at the very end of the text, which Java refuses with a
  `StringIndexOutOfBoundsException`, is written as it came.
- A `SqlExpr.Tagged`/`TaggedList` reaching a dialect (the merge of main at `8d6bc27c5`, stage B's tagged helper,
  2026-11-30): it crosses the seam in MirJson's SEAM form (`tagged`, `taggedList`: `MirJson.seamQuery`, every
  component; a plan's entries keep main's refusal) and is answered where main's Java answers it -- `ansi::expr`'s arms
  (`tagged_reached`: main's `AnsiSqlRenderer.tagged`, DialectCapability with its candidates' count and its slots'
  kinds; the TaggedList arm with its channels' kinds), MongoDb's IllegalStateException arms, a cast to the tagged
  carrier written as its value (also under a negation's leading minus); main's passes carry it -- `children`,
  `with_children`, the rewriter (`same ? t : t.withChildren(cs)`), FoldToListReduce's and UnqualifyPivotArgs's
  `withChildren` (`build::tagged_mapped`), SelectMerge's `queriedBy` (true), CSE's identity (its kinds and slots).
  Held by the tagged helper's arms (port-scratch/mergeB/helpers/tagged/arms: 1,378 inputs, 10,697 lines, the two
  renders, `passed` and `sharedRelationsInPlace`), 0 mismatches on every product dialect. Java's `tagged` is a hook no
  dialect overrides at main; it is the free function `ansi::tagged_reached` here.
- Not ported, as no DuckDB render reaches it: `starsAsSourceColumns` (MariaDB, MySQL and BigQuery's). DuckDB's
  non-rendering surface -- the rest of `SqlDialect` (its catalog types and rules, host operations, session setup,
  scripts, `copySelectList`, the facts) -- is ported with the seam the JVM calls it through (`SEAM.md`, whose §6 says
  what of it is not exact).

# H2 and H2Modern

Step 4b (docs/rust-port/PHASE1.md §4): Java's `H2` and `H2Modern` (`src/h2.rs`) and every pass `H2.passes()` installs
(`src/h2_passes.rs`), each ported from its Java class.

## The numbers

**H2: 21,847 of 21,847 distinct statements identical (100 %); H2Modern: 394 of 394 (100 %).** The floors
(`tests/h2-floor.txt`, `tests/h2modern-floor.txt`) are 21,847 and 394. The oracles hold 29,379 H2 lines (21,453 of the
H2 dump, 7,926 of the first) and 763 H2Modern lines (386 and 377); an input both hold is one statement, and none has two
answers. The SQL, the binds and the regions are compared exactly: 59 H2 and 8 H2Modern statements bind a parameter
(declared placeholders among them since stage A, main's P4) and carry Java's record text. Every one of Java's refusals is reproduced, class and message --
H2's 939 (931 `DialectCapability`, 8 `IllegalStateException`), H2Modern's 19 (17 and 2) -- and Rust refuses nothing Java
rendered.

| H2 op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 1,295 | 0 | 0 | 0 |
| `dml.render` | 820 | 0 | 0 | 0 |
| `dml.renderStatement` | 395 | 0 | 0 | 0 |
| `fromEngineText` | 2,190 | 0 | 0 | 0 |
| `query.render` | 1,813 | 0 | 0 | 0 |
| `query.renderStatement` | 15,334 | 0 | 0 | 0 |

| H2Modern op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `dml.render` | 9 | 0 | 0 | 0 |
| `dml.renderStatement` | 9 | 0 | 0 | 0 |
| `query.render` | 17 | 0 | 0 | 0 |
| `query.renderStatement` | 359 | 0 | 0 | 0 |

By MIR kind every one is identical: H2's `SqlSelect` 13,544, `SqlWith` 3,565, `String` (the engine text) 2,190,
`InsertValues` 861, `DropTable` 664, `CreateTable` 618, `CreateTempTableAs` 187, `InsertSelect` 86, `DeleteWhere` 40,
`SqlUnion` 38, `Merge` 26, `Update` 14, `CreateSchema` 13, `DeleteAll` 1; H2Modern's `SqlSelect` 373,
`CreateTempTableAs` 6, `Update` 4, `SqlUnion` 3, `DeleteWhere`, `InsertSelect`, `InsertValues` and `Merge` 2 each.

The passes, measured by adding each in `H2.passes()`'s order (and, in brackets, the statements that differ with it alone
left out):

| passes | H2 identical | H2Modern identical |
|---|---:|---:|
| `CarrierStrategies` alone (the renderer and its hooks all ported) | 19,338 | 390 |
| + `ConstantLateralsAsRows` [4 and 4] | 19,342 | 394 |
| + `LateralExplodeToUnion` [16] | 19,358 | 394 |
| + `AggregatesDeliverDouble` (AVG) [104] | 19,462 | 394 |
| + `SourceSpelling` [2,385] | 21,847 | 394 |

The seam answers every op of them as a direct call does: H2's 21,847 ops and 1,813 inline renders (14,962 statements
read back from their JSON equal and with Java's record text, 1,103 refusals), H2Modern's 394 and 17 (352 statements, 20
refusals).

## What is ported

- **The dialect** (`src/h2.rs`): every one of `H2.java`'s 45 overrides -- the scalar and DDL type tables, the passes,
  `failingStatement`, the schema-qualified table name, the star's EXCEPT and its names, the `information_schema` catalog
  with H2's type names and codes, the local transactional staged table, the alias and reference rules (a derived label
  quoted always, a physical name as its DDL spelled it, an origin-less reference refused), the typed placeholders and
  declared placeholders (main's P4; the type hole until stage A), `forServer` and the facts, native QUALIFY, the whole `call` table, the frame bounds, the JSON carrier's
  literals and aggregates, the java.time date format, the aggregates (MIN for `first()`, the WITHIN GROUP percentiles,
  `JSON_ARRAYAGG` lists), banker's ROUND, the JSON-parsing and boolean-text casts, splitPart, the JSON kind and TYPEOF
  names, the standard store writes -- and `H2Modern.java`'s 10: H2Modern is the same struct with `modern` set, its own
  overrides (`serverVersions` refused, `forServer`, `variantGet`, `structLit`, `structGet`, `call`'s LIST_LENGTH,
  `variantAwareCast`'s navigation cast) each branch on it, and its `scalarTypeName`, `formatText` and `reducer` are H2's
  (Java's are exhaustive switches delegating every constant to `super`). The refusals Java words with the literal "H2"
  (a TYPEOF, a placeholder, an origin-less column) keep it on H2Modern; the interface's defaults name the dialect
  (`getClass().getSimpleName()`), so H2Modern's say "H2Modern".
- **The passes** (`src/h2_passes.rs`), in `H2.passes()`'s order (`h2_passes`): `CarrierStrategies` under H2's caps (no
  native lists, no correlated explosion, no JSON carrier, no native FULL OUTER: `src/carrier.rs`, ported with DuckDB and
  first exercised here), `QualifyToSubselect` where QUALIFY is not native (never on H2; its plain form, `new
  QualifyToSubselect()`, ported and unit-tested; the by-outputs form is Postgres's), `ConstantLateralsAsRows`,
  `LateralExplodeToUnion`, `CorrelatedFiltersAsJoins` (main's `0387cc567b`, merged 2026-11-30: a lateral that only
  filters its source by the row before it, a join on those conjuncts; `src/correlated_filters.rs`, its Java test's
  assertions in its tests module and its trees held to main's answers by stage B's arms), `AggregatesDeliverDouble` over
  AVG, and `SourceSpelling` last. `render_passes` runs the Float expansions before them and `StoredReads` after, as for
  DuckDB.
- **The shared renderer**, three changes the port needed: `column_name`, `column_ref` and `implicit_label` may refuse
  (H2's origin-less and per-key columns), `SqlDialect::server_versions` may refuse (H2Modern's, written in the facts as
  `keysSnapshot` is), and the base's `variant_get`, `struct_lit` and `struct_get` refusals are `ansi`'s free functions
  (H2Modern's `super` calls).

## Identity

- `ConstantLateralsAsRows`: the select as it came unless a lateral over a constant list became its rows and every read
  of an exploded struct element is a field read; then `new SqlSelect` over it, a projection or sort key rebuilt only
  where its expression changed (Java's `x == p.expr()`), each expression through `mapChildren` (`carrier::map_children`
  and `with_children`, which keep an array literal's given type and a lambda's fact). `rewriteJoins` rebuilds a join
  only where its left side changed or its lateral became rows. Its explosions are a `LinkedHashMap` (an alias replaced
  in place), only looked up.
- `LateralExplodeToUnion`: the select as it came on every guard, `withFrom` otherwise.
- `CorrelatedFiltersAsJoins`: the source as it came on every guard (its readers, `Reads` and `Respell`, see each node and
  rebuild none but a respelled column); a new join (`build::join`, its delivered columns recomputed) over the subselect
  rebuilt with its local conjuncts (`withWhere`) otherwise.
- `AggregatesDeliverDouble`: each AVG reducer the walk's hook sees, cast to DOUBLE (`new SqlExpr.Cast`); a window's
  reducer is handed to no hook (`rewriteAgg`), so a windowed AVG stays as Java leaves it.
- `SourceSpelling`: a reference re-stamped (`Column.of(table, out)`, the output's type and origin) only where its origin
  is not its source's declared one (a null origin is not); every other node as it came. Its scope (alias to outputs,
  over every source of the statement but a join and Dual, the last one of an alias the walk meets kept, as
  `HashMap.put` keeps it) is only looked up.

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- `formatAsConcat` reads the template by characters where Java reads UTF-16 units: a `%` before a character outside the
  Basic Multilingual Plane is refused naming that character whole, where Java's message holds its high surrogate alone
  (a lone surrogate a Rust string cannot hold). The `split_part` arm's one-character separator is one UTF-16 unit, and
  `translate`'s lengths are code points, as Java's.
- `equalArm`'s `toLowerCase(Locale.ROOT)`, `h2Interval`'s `toUpperCase(Locale.ROOT)` and `execPart`'s reserved-word
  check are Rust's `to_lowercase` and `to_uppercase`: the same casing for every word they compare, each from its own
  Unicode version (only ASCII reaches the reserved-word check, past the plain-word pattern).
- The seam refuses `duckdb.tables` and `duckdb.readsStored` on H2 and H2Modern (`'<op>' is DuckDb's op, not H2's`, an
  `IllegalArgumentException`): ops of DuckDB's shim that no Java method of H2's answers.
- Java's frame interval `n * 7` and H2Modern's index `ix + 1` are `long` arithmetic, wrapping: so are Rust's.

# The engine-text dialects: EngineStyleH2, EngineStyleDB2, EngineStyleComposite

(DELETED 2026-11-30, stage B's replay of main at `8d6bc27c5`, the owner's ruling 48: main's A2 deleted the Java
printers; `src/engine_style.rs`, `src/java_time.rs`, their tests, floors and seam ops went with them. This section is
their record as it stood; the compatibility edge's spellings are the upstream style, the last section.)

Step 4c (docs/rust-port/PHASE1.md §4): legend-engine's own SQL text, `EngineStyleH2.java`, `EngineStyleDB2.java` and
`EngineStyleComposite.java` (`src/engine_style.rs`), with Java's `EngineTextDialect` (`dialect::EngineTextDialect`).

## The numbers

**EngineStyleH2: 2,105 of 2,105 distinct inputs identical (100 %); EngineStyleDB2: 56 of 56; EngineStyleComposite: 24
of 24.** The floors (`tests/enginestyleh2-floor.txt`, `tests/enginestyledb2-floor.txt`,
`tests/enginestylecomposite-floor.txt`) are 2,105, 56 and 24. The oracles hold 2,132 EngineStyleH2 lines (2,092 of the
H2 dump over five configurations, 39 of the first, the tagged query's one), 61 EngineStyleDB2 lines (51 and 10) and 29
EngineStyleComposite lines (19 and 10). Every one of Java's refusals is reproduced, class and message --
EngineStyleH2's 18, DB2's 15, Composite's 15, all `DialectCapability` -- and Rust refuses nothing Java answered. No
engine-text statement binds a parameter (the plan text's parameters are FreeMarker templates in its text).

| EngineStyleH2 op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 292 | 0 | 0 | 0 |
| `dml.render` | 141 | 0 | 0 | 0 |
| `dml.renderStatement` | 12 | 0 | 0 | 0 |
| `engine.collectionSplice` | 6 | 0 | 0 | 0 |
| `engine.inTempTableSelect` | 2 | 0 | 0 | 0 |
| `engine.renderAsAliased` | 9 | 0 | 0 | 0 |
| `engine.renderedAlias` | 1 | 0 | 0 | 0 |
| `engine.selectList` | 4 | 0 | 0 | 0 |
| `query.render` | 1,638 | 0 | 0 | 0 |

| EngineStyleH2 configuration (`quoteIdentifiers`, `timeZone`) | distinct inputs | identical | of them `query.render` |
|---|---:|---:|---:|
| `false`, `null` (Java's `new EngineStyleH2()`; the first dump's) | 1,961 | 1,961 | 1,503 |
| `false`, `"GMT"` | 129 | 129 | 121 |
| `false`, `"EST"` | 1 | 1 | 1 |
| `false`, `"US/Arizona"` | 5 | 5 | 5 |
| `true`, `null` | 6 | 6 | 5 |
| `true`, `"GMT"` | 3 | 3 | 3 |

| EngineStyleDB2 op | identical | | EngineStyleComposite op | identical |
|---|---:|---|---|---:|
| `dml.render` | 5 | | `dml.render` | 5 |
| `dml.renderStatement` | 5 | | `dml.renderStatement` | 5 |
| `engine.collectionSplice` | 2 | | `query.render` | 14 |
| `engine.inTempTableSelect` | 2 | | | |
| `query.render` | 42 | | | |

(DB2 and Composite are met with their default configuration alone; nothing is different, refused or accepted.)

By MIR kind every one is identical: EngineStyleH2's `SqlSelect` 1,628, `CreateTable` 148, `InsertValues` 143,
`DropTable` 132, `SqlUnion` 23, `CreateSchema` 6, `DropSchema` 6, `PlanParam` 6, `String` 3, and `CreateTempTableAs`,
`DeleteWhere`, `InsertSelect`, `Merge` and `Update` 2 each; DB2's `SqlSelect` 42 and Composite's 14, and each two of
the five store writes, DB2's `PlanParam` 2 and `String` 2. The tagged query (`sqlstring::testGreatestLeast`, its
`SqlExpr.Tagged` replaced by its comparable as the shim will send it) renders as Java rendered the original:
`greatest("root".quantity, 1, 3)`.

The seam answers every op of them as a direct call does: EngineStyleH2's 2,105 ops, 1,638 inline renders and 5,104
aliases asked after a render (`engine.renderedAlias` with the rendered query, held to `render` then `renderedAlias` on
one dialect object), 26 refusals; DB2's 56, 42 and 43, 20 refusals; Composite's 24, 14 and 11, 20 refusals.

The first measurement was already 100 %: nothing was found by the differential that the port had not reproduced.

## What is ported

- **EngineStyleH2** (`EngineStyle` with `Profile::H2`): every one of its overrides but `tagged` -- the one-line `query`
  (WITH and UNION inline), the `select` (H2's `top`, `offset .. fetch next`, QUALIFY refused), the select head (an
  exists-key frame's bare DISTINCT keys), the projection (a date constant as a plain string, a scalar-map column
  unaliased, a view frame's unquoted aliases, a pre-quoted alias quoted once), the sources (a table's parts quoted under
  `quoteIdentifiers`, a subselect's frame depth, the plan variable), the engine's alias plan (`planQuery`: groups by
  lowercased table, frame or variable name, a root scope's leftmost source `"root"` spending its group's index once,
  pre-order numbering, correlated EXISTS in the outer numbering), `wrapTdsJoinTop`, the expression forms (Float and
  Decimal literals, the correlated `exists (select 1 ...)`, mixed-operator arithmetic wrapped, every plan-parameter
  template and `GMTtoTZ`, the enum selector and the optional parameter's null-safe equality, the dotted struct
  placeholder, the quoted frame reads, flat AND/OR, the guarded IN, the temp-table splice, the collection templates, a
  singleton IN as equality), `engineDateDiff` (the elapsed-time and Sunday-week folds, the decode chain, the lowercase
  CASE), the whole `call` table and `listCall` (variadic greatest/least, the infix reduction chains, firstNotNull as
  coalesce, joinStrings' flat concat, `collectionSize`), the aggregates (`listagg ... within group`, the percentiles,
  the bare ANY_VALUE), the window's ordered `listagg`, the lowercase keywords and sort keys (no null placement), the
  per-dynafunction casts, membership, the date, timestamp (with the zone shift) and time literals, the scalar types, the
  DDL (`DdlSpelling.engineText`, the engine's column rule, raw key names, `,`), `storedName`, `insertColumnName`, the
  seed rows, `renderStatement`'s refusal, `fromEngineText`, the passes (`CarrierStrategies(H2.CAPS, false)` -- its
  literal reductions not folded, a mode first run here -- then `LateralExplodeToUnion`), and `EngineTextDialect`'s five
  methods. `DecodeShapes.flattenDecode` and `sourceExpr` are `src/decode_shapes.rs`.
- **EngineStyleDB2** (`Profile::Db2`): each of its twelve overrides is a branch where EngineStyleH2's method is written
  -- `expr`'s null-safe OR expansions, `whereSql`'s wrap, `nullSafeEq`, `holderArgs`' quoted boolean, `groupKey`,
  `groupBySeparator`, `infixPad`, `variantAwareCast` (`varchar(16000)`, the bare date-typed parses), and `call`
  (`db2_call`: infix `concat`, `trim`, `cbrt`, `position`, `substr`, the pads, `reverse`, `dayofyear`, `trim(left(..))`,
  `date(current date)`, `CHARACTER_LENGTH(x,CODEUNITS32)`, the `date(1)` truncations, the labeled intervals, `to_date`
  and `timestamp_format`), every other function `h2_call` (Java's `super.call`). Its `scalarTypeName`, `formatText` and
  `reducer` delegate every constant to EngineStyleH2's, so they are its.
- **EngineStyleComposite** (`Profile::Composite`): `composite_call` (plain `char_length`, the full `substring`), every
  other function `db2_call`; its `scalarTypeName`, `formatText` and `reducer` are DB2's, which are H2's.
- **`java.time`** (`src/java_time.rs`), what `timestampLit` uses: `LocalDateTime.parse` (strict ISO, case-insensitive,
  Java's sign rules for the year) and `toString`, `ZoneId.of(id, SHORT_IDS)` (offset IDs, the `UTC`/`GMT`/`UT`
  prefixes, region names), and `java.time.zone.ZoneRules` over the JDK's tzdb, embedded (below): `getOffset(Instant)`,
  `getStandardOffset`, `getValidOffsets`, `getTransition` and `ZonedDateTime.of`'s resolution of a local date-time (a
  gap moved later by its length, an overlap's earlier offset), each written from its JDK 25 source -- Java's own
  `Arrays.binarySearch` (which of equal local transitions it finds is Java's), `findYear`, the last rules'
  `ZoneOffsetTransitionRule.createTransition` for any year (`previousOrSame`/`nextOrSame`, the end-of-day flag, the
  UTC, wall and standard time definitions), and a `DateTimeException` as `None`.

## The JDK's time-zone database

`rust/oracles/tzdb` (its `BUILD.bazel` and `MANIFEST.tsv`): `TzdbData.java`, a build action on the build's JDK
(`//rust/oracles/tzdb:tzdb_data`, JDK 25.0.4+7, tzdb 2026b), writes every region `ZoneId.of(id, SHORT_IDS)` accepts --
604 regions over 345 distinct rule sets (links share theirs), and the 28 short IDs -- each rule set copied from
`ZoneRules`' own fields (the standard transitions have no public accessor; each array is checked against the public
answers): the standard transitions and offsets, the savings transitions and wall offsets, the last rules. Its compact
form (`tzdb.bin`: LEB128 varints, the transitions delta-encoded) is 145,799 bytes, committed with its SHA-256 and
embedded by `include_bytes!`, read once. The release `liblite_ffi` grows from 4,185,776 to 4,320,976 bytes (+135,200,
3.2 %; the hand-carried zone tables it replaces went).

**Held to java.time: 0 different** (`the_zone_shift_answers_as_java_does`, `LITE_ZONE_ORACLES`):

| oracle | lines | different |
|---|---:|---:|
| `zone-golden.tsv` `O`: an instant's offset, standard offset and local date-time (every ID at 63 instants of years 1, 1000, 1800-2100 and 9999; every rule set at each transition of 1800-2100 and of years 1, 1000, 5000 and 9999, a second before and at it) | 119,376 | 0 |
| the same instants' UTC text through `timestampLit`'s shift (`shift_to_zone`) | 119,376 | 0 |
| `zone-golden.tsv` `L`: a local date-time's valid offsets, its transition and `ZonedDateTime.of` (the same days at noon for every ID; around every transition a second before the gap or overlap, its start, its middle and its end) | 196,892 | 0 |
| `engine-text-zones.tsv`: Java's own `EngineStyleH2(false, zone)` rendering `select TIMESTAMP'<iso>' as "t"`, 30 zones (half-hour and 45-minute offsets, negative and skipped-day transitions, short IDs, offset IDs, unknown ones) by their transitions of 1950, 2019 and 2050 and timestampLit's reading's edges | 684 | 0 |

The `O` and `L` lines are generated with the data (`zone-golden.tsv.zst`, 1.46 MB); the renders run on core's built
jars (`EngineTextZones.java`, its command in its comment), the only way to reach Java's dialect from `rust/oracles`.
The first measurement was already exact.

## Identity and state

- The engine text runs two passes, both ported for H2 (`CarrierStrategies`, `LateralExplodeToUnion`): their identity is
  H2's (above). `CarrierStrategies` with `foldLiteralReductions` false leaves a reduction over a literal list as it
  came; the engine text spells it as its infix chain.
- `wrapTdsJoinTop` builds its select through `new SqlSelect` (`build::select_of`, the outputs recomputed from the
  projections, each projection's output normalized to DERIVED), as Java's.
- `planQuery` mutates the dialect's alias plan (`renames`, `subselects`, `rootConsumed`, `placeholders`, cleared at each
  plan): Rust keeps it in a `RefCell` on the dialect, cleared at the same point (after the passes and the wrap). Java's
  `subselects` keeps the frame itself; Rust keeps only what `quotedFrameRead` reads of it (a union frame's output names,
  a plain frame's projection aliases, or nothing), replaced as Java's `put` replaces. `frameDepth` and
  `anonDistinctDepth` are `Cell`s restored after the frame is written, a refusal included (Java's `finally`).
- `renderedAlias` reads the last plan, as Java's; the seam replays it from the query the caller rendered (`SEAM.md`
  §3b), and the differential holds every alias of every rendered query to the stateful answer.

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced and pinned by a unit test; none is fixed here.

- `timestampLit` under a connection's zone: `LocalDateTime.toString` drops a zero second, and `:00` is put back only
  when nothing follows the 19 characters read, so `2019-04-08 18:00:00.000` shifts to `2019-04-08 13:00.000` (the
  seconds lost before the fraction). The shift also swallows every `DateTimeException`: a constant that is no date-time,
  or a zone Java does not know, is written unshifted, silently. A year past 9999 written `+10000-...` would not have its
  `T` replaced (only position 10 is looked at).
- `engineDateDiff` reads the elapsed time's unit through `(int) u.value()`: a `long` divisor of `2^32 + 60000` folds to
  `datediff(minute, ...)`.
- DB2's interval: `-v` of `Long.MIN_VALUE` stays negative (`x - -9223372036854775808 DAYS`) and a week count's `v * 7`
  wraps.
- `joinedReduction` checks only that a COALESCE's first argument is the string aggregate over a literal list, not that
  its default is `''`: `COALESCE(<joined list>, 'x')` is written as the flat concat, the default dropped.
- The IN arm writes any two-argument IN as equality (`x = y`), the second argument any expression, not only a literal
  (its comment says "singleton literal in-list").
- `wrapTdsJoinTop` quotes an output name into the wrap's column as `"<name>"` without doubling a quote inside it.
- The seed text refuses an integer literal cell ("a IntLit cell reached the engine's seed text, which writes values
  only"): it writes numbers from decimal literals alone.

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- **The tzdb is the build JDK's.** The JVM shifts by its own JDK's tzdb; the Rust library by the build JDK's (JDK
  25.0.4, tzdb 2026b), embedded. A JVM of another tzdb version (a later JDK, or `tzupdater`) could shift a constant of a
  zone whose rules changed differently until the data is regenerated (`rust/oracles/tzdb/BUILD.bazel`). (`SHORT_IDS`
  differs across JDKs too: `EST` is America/Panama on JDK 25 and the fixed `-05:00` before it -- the same offset since
  1908.)
- A refusal that embeds the call's argument list (`strftime format has no engine-H2 formatdatetime spelling yet: [...]`,
  the `strptime` one, DB2's `date_trunc unit`, `interval shape` and `strptime` ones) writes each argument's simple name
  (`[Column[...], FormatLit[...]]`) where Java writes `List.toString()` of the records' whole text; likewise the
  unreachable `decode branch is not an equality: <node>`. (2026-12-06, stage C: the FULL OUTER JOIN emulation's
  refusal of a sort key no output names is NOT among them -- main's own suite reaches it on H2, and it writes the key's
  `Column` record whole, as Java does: `carrier.rs`'s `record_text`.)
- `toLowerCase(Locale.ROOT)` (an alias group, a temp table's alias, the keywords, a type name) and the engine column
  rule's reserved-word check are Rust's `to_lowercase`: the same casing, each from its own Unicode version.
- `tagged` (Java's spelling of a `SqlExpr.Tagged` by its comparable) is not ported: the Rust MIR has no tagged node, and
  the JVM's shim replaces each by its comparable before sending a query (`tagged-engine.jsonl` holds the one the suite
  meets, its text Java's).
- The seam refuses `duckdb.*` on the engine-text dialects, as on H2, and `engine.*` on every other dialect: ops no Java
  method of theirs answers.

# Postgres

Step 5b (docs/rust-port/PHASE1.md §4): Java's `Postgres` and `PostgresHostOperations` (`src/postgres.rs`,
`src/host_ops.rs`; main deleted `PostgresHostOperations` at its final audit of 2026-11-12, and since stage A's merge
every Postgres host operation is refused by name), and the passes `Postgres.passes()` installs that no earlier dialect ran (`src/shared_passes.rs`).

## The numbers

**11,630 of 11,630 distinct inputs identical (100 %)**; the floor (`tests/postgres-floor.txt`) is 11,630. The oracles
hold 13,694 Postgres lines (11,613 of the dialects dump, 2,081 of the first); an input both hold is one statement, and
none has two answers. The SQL, the binds and the regions are compared exactly: 42 statements bind a parameter or write a
region and carry Java's record text. All 9 of Java's refusals are reproduced, class and message (8 `DialectCapability`
-- the four catalog grids, a PIVOT, three folds into a struct accumulator -- and one `IllegalStateException`, a bound
statement asked for as text), and Rust refuses nothing Java rendered. **The first measurement was already 100 %.**

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 45 | 0 | 0 | 0 |
| `dml.render` | 17 | 0 | 0 | 0 |
| `dml.renderStatement` | 1,398 | 0 | 0 | 0 |
| `query.render` | 42 | 0 | 0 | 0 |
| `query.renderStatement` | 10,128 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 10,070, `InsertSelect` 462, `Merge` 407, `CreateTempTableAs` 404,
`SqlUnion` 100, `DeleteWhere` 85, `Update` 37, `DropTable` 31, `InsertValues` 20, `CreateTable` 13, `CreateSchema` 1.

The oracle exercises nearly every arm of `call` (153 of the 181 `SqlFn`s; the maps, Levenshtein and Jaro-Winkler, the
exact Float remainder, printf, the list lambdas, folds and reductions, the regex family among them), 22 aggregates and
29 windowed functions. The 28 it holds none of -- `ALL_DISTINCT`, `LIST_DISTINCT`, `LIST_INIT`, the list Boolean
reductions, `REPEAT_VALUE`, `STRUCT_INSERT`, `JSON_ARRAY_LENGTH`, `JSON_PRETTY`, the epoch conversions, the day and
month names, `CONCAT_JOIN`, `FLOOR_RAW`, `IS_DISTINCT_FROM`, `NEGATE`, `ADD_INTERVAL_TEMPORAL`, every wall (`STRPTIME`,
`JSON_MERGE_PATCH`, `EPOCH_NS`, `FROM_EPOCH_NS`, `LIST_FLATTEN`, `LIST_ZIP`, `LIST_PRODUCT`, `TYPEOF`); `FLOAT_CANON`'s
arm, which the Float expansion run first leaves nothing to reach -- with the aggregates `ANY_VALUE`, `VARIANCE` and
`STDDEV` and the refusals of a shape Postgres cannot spell, are held to the Java by `src/postgres/tests.rs`, as
`fromEngineText` is (no oracle line).

The seam answers every op of them as a direct call does: 11,630 ops and 42 inline renders (11,523 statements read back
from their JSON equal and with Java's record text, 14 refusals).

## What is ported

- **The dialect** (`src/postgres.rs`): every one of `Postgres.java`'s overrides -- the lexicon (the documented reserved
  set), `maxFunctionArguments` (100), the scalar, struct, map and DDL type tables, the catalog (`CATALOG_TYPES` in
  Java's order, `CATALOG_RULES`), the session, the script and its abort, the host operations, `fromEngineText`, the keys
  snapshot and column limit, the static pivot, the passes, the materialized CTE, the whole `call` table (all 181
  `SqlFn`s, its walls among them) with its helpers (`maps`, `listCall`, `listConcat`, `listTransform`, `listReduce`,
  `range`, the predicates, `format`, `pattern`, the exact remainder, `roundHalfUp`, `timeBucket`, `dateTrunc`,
  `dateDiff`, the raise, `levenshtein`, `jaroWinkler`), `membership`, `reduceCollection`, the list literal,
  `unnestProjection`, `foldCall`, the stored reads as jsonb, the labels, `projection`'s three typed slots, the
  identifier rules (`ident`, `physicalName`, `bareNameReaches`, `ddlIdentifier`, `tableName`, `columnName`), the refused
  row order and star exclusion, `expr`'s array literal and ordered list aggregate, the declared placeholder (main's P4) and the literal's kept fraction (S181; truncated until stage A)
  timestamp literal, the NUL refusal, `variantAwareCast` (lists, maps, Variants, a value out of a variant, the Float
  text, the typed text), `variantGet`, `variantConstruct`, the struct literal and field read, `caseExpr`'s typed raise,
  `hashSigned`, `roundHalfEven`, `bitOp`, every aggregate, `windowCall`, the frame bounds, the JSON constructors, the
  date format, `jsonKindName`, `typeofName`, `deliversOwn` and the four store writes and the staged table. Java's
  `SqlWriter.Piece` is a shared closure (`postgres::P`): a piece written several times writes its parameters each time,
  and what Java evaluates when it makes a piece (a type's name, a string literal, an argument read eagerly) Rust
  evaluates then too.
- **The passes** (`src/shared_passes.rs`, where the dialects still to come find them): `StarExceptToColumns`,
  `WholePartitionOrderedSets`, `StringCountsAsInt`, `RootNumericTypes`, and `QualifyToSubselect`'s by-outputs form
  (`new QualifyToSubselect(true)`), moved there with its plain form and `AggregatesDeliverDouble` (re-exported by
  `h2_passes`). `CarrierStrategies` ran under Postgres's caps (no native lists, correlated explosion, the JSON carrier,
  FULL OUTER native) for the first time, unchanged; `SubstringClamp` and `ConstantKeysAsExpressions()` (the no-argument
  form, ported with DuckDB's) are `src/passes.rs`'.
- **`fromEngineText`**: `RawSqlBoundary.translated` (`src/raw_sql.rs`) with Postgres's column types --
  `(?i)\bDOUBLE\b(?!\s+PRECISION)` to `DOUBLE PRECISION` (`raw_sql::double_precision`), then `(?i)\bTINYINT\b` to
  `SMALLINT` (`raw_sql::replace_word`), each a hand-written matcher of Java's pattern -- and a bare name in lower case.
- **The shared renderer**, for the hooks Postgres reads a node's fact in or throws from: `call`, `case_expr` and
  `struct_get` take the node's type fact (Java's `c.type()`, `g.type()`; a field read's fact is not a function of its
  source), `fold_call` the `FoldCall` node; `string_lit` (the NUL refusal), `bound` (an unknown frame unit, an
  overflow), `row_order_column` and `star_except_keyword` may refuse. DuckDB, H2 and the engine text follow, their
  output unchanged.

## Identity

- `StarExceptToColumns`: the select as it came unless a projection is a star exclusion; then `withProjections`.
- `WholePartitionOrderedSets`: the select as it came when grouped, over a join or holding no whole-partition ordered
  set; a projection rebuilt (`new Projection`) only where its expression changed (Java's `e != p.expr()`), each
  expression through `withChildren` (`carrier::with_children`, which keeps an array literal's and a field read's given
  fact), the copy's alias `<from>_ops<i>` and one level down `_<child>`; a source no copy can be made of leaves the
  window.
- `StringCountsAsInt`: `new Call` only where a count was cast; every other call as the walk hands it on.
- `QualifyToSubselect` by outputs: its two expression walks are the rewriter's own (`rewrite_expr` with one hook), so a
  hidden column is minted in the walk's post-order; a projection is found by Java's `same` (a column by table and name,
  any other node by record equality).
- `RootNumericTypes`: root only (a union's branches and a WITH's body); a union always rebuilt, its labels
  re-reconciled; its `cast` map (a `HashMap` by equality, a repeated expression's last cast) only looked up.
- `AggregatesDeliverDouble` over Postgres's ten Float aggregates: each grouped one cast; a windowed one is the dialect's
  (`windowCall`).

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- `format` (printf unrolled): a precision on `%s` or `%d` (`%.3s`) is read and ignored, and the `0` flag of `%f`
  (`%08.2f`) pads with spaces -- only `%d` pads with zeros.
- A window frame's interval unit is looked up by its plural name alone (`YEARS`, ..., `SECONDS`; a week 7 days): a
  singular `DAY` is refused (`a DAY window frame offset has no Postgres interval qualifier`), where H2 takes either.
- `percentile` writes its value from the reducer's first argument and reads only the direction of its one order key,
  whatever that key's expression.
- `structGet`'s declared-field search does not stop at the first match: of two fields of one name the last decides the
  read's type.
- `LENGTH` over a text literal writes every argument the call holds (`length(<a>, <b>, ...)`); over anything else only
  the first.

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- `physicalName`'s, `bareNameReaches`' and `fromEngineText`'s `toLowerCase(Locale.ROOT)` and the frame unit's
  `toUpperCase(Locale.ROOT)` are Rust's `to_lowercase` and `to_uppercase`: the same casing, each from its own Unicode
  version.
- A lambda read as `(SqlExpr.Lambda) x` that is none is refused as a `ClassCastException` naming the simple classes
  (DuckDB's note above), and a lambda of too few parameters in `ArrayList`'s words (`Index 1 out of bounds for length
  1`; a `List.of` of two words it `Index: 1 Size: 1`).
- The seam refuses `duckdb.*` and `engine.*` on Postgres: ops no Java method of Postgres answers.

# SQLite

Step 5d (docs/rust-port/PHASE1.md §4): Java's `SQLite`, `SqliteRegex` and `SqliteDigests` (`src/sqlite.rs`,
`src/sqlite/`), and the two passes `SQLite.passes()` installs that no earlier dialect ran, in shared modules where
ClickHouse, MariaDB, Snowflake, Trino and BigQuery will find them: `ExplosionMarkers` (`src/explosion_markers.rs`) and
`CommonSubexpressions` (`src/common_subexpressions.rs`).

## The numbers

**2,529 of 2,529 distinct inputs identical (100 %)**; the floor (`tests/sqlite-floor.txt`) is 2,529. The oracles hold
4,162 SQLite lines of the two dumps (2,081 each; an input both hold is one: 2,158 distinct, none with two answers) and
371 of `mir/sqlite-arms.jsonl` (below). The SQL, the binds and the regions are compared exactly: 44 statements bind a
parameter or write a region and carry Java's record text. All 140 of Java's refusals are reproduced, class and message
(137 `DialectCapability`, 3 `IllegalStateException`), and Rust refuses nothing Java rendered. **The first measurement
was already 100 %**: 2,158 of 2,158 over the dumps, then every arm.

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 95 | 0 | 0 | 0 |
| `dml.render` | 79 | 0 | 0 | 0 |
| `dml.renderStatement` | 78 | 0 | 0 | 0 |
| `query.render` | 46 | 0 | 0 | 0 |
| `query.renderStatement` | 2,231 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 2,262, `InsertValues` 121, `DropTable` 46, `CreateTable` 45,
`CreateTempTableAs` 18, `SqlUnion` 12, `InsertSelect` 10, `CreateSchema` 3, `SqlWith` 3, `DeleteWhere`, `Merge` and
`Update` 2 each, `DeleteAll`, `DropSchema` and `InsertFromTable` 1 each.

**The arms the lanes do not reach, rendered by Java itself.** The dumps reach 138 of the 181 `SqlFn` arms on SQLite and
never the regular expressions' find path (only full matches), the maps, most casts, a quantified comparison, a VALUES
of no rows or a firing `CommonSubexpressions`. Rather than hold those to hand-derived texts, `rust/oracles/mir/
SqliteArms.java` builds 371 inputs with Java's own constructors, writes each as MirJson, reads it back and renders it
on a fresh `new SQLite()` (the tree the JVM's shim will send), on core's built jars and the build's JDK (25.0.4, its
command in its header): the other 43 `SqlFn` arms (with them all 181 are held; `FLOAT_CANON`'s input is expanded before
its arm, as on Postgres), `regexp_extract` with and without a group, `regexp_extract_all`, `regexp_replace` plain and
global with group references, the maps, the casts from twelve types to thirteen, `fromVariant`, the root's delivered
values (decimal, Float, big integer; a sort key moved to its expression; a union's and a WITH's), ANY and ALL, the
explosion markers' shapes (a CASE over three lists, a NULL list, an unqualified read, LEFT JOIN ON TRUE, a carried
list inlined, a star unwrapped, nested `__unnest<n>`), the lateral subqueries read as JSON rows, the windowed moments,
the interval RANGE frames and their refusals, the date-time formats, and `CommonSubexpressions` firing (`__cse0`
nested to `__cse2`, within a lambda, a raise left in place), 47 of them a refusal. `lite-sql` reads every one back to
Java's bytes (`//rust/lite-sql:mir_round_trip_test`). The first Rust measurement of them was 367 of 367.

The seam answers every op of them as a direct call does: 2,529 ops and 46 inline renders (2,189 statements read back
from their JSON equal and with Java's record text, 150 refusals).

## What is ported

- **The dialect** (`src/sqlite.rs`: the structure, the lexical hooks, the JSON helpers, the lists' building blocks, the
  Variant and the casts, the DDL and DML, its `SqlDialect`; `src/sqlite/functions.rs`: `calls`, `lists`, `maps`, the
  regular-expression, string and temporal helpers; `src/sqlite/aggregates.rs`: the signed hash, banker's ROUND, the bit
  operators, every reducer and the windows): every one of `SQLite.java`'s overrides -- the lexicon, the session's
  `PRAGMA case_sensitive_like`, the keys snapshot and the 2,000-column limit, `fromEngineText` refused, the scalar types
  as storage classes, the strftime format, the passes and `bindsFloatText`, the union's wrapped branches, the marker
  select over `json_each` positions (`__u<depth>`), the root's delivered values, the stars spelled over a marker, the
  lateral subqueries as JSON rows, the VALUES named by a select (`column<n>`), the NUL as `char(0)`, the ISO date and
  date-time texts, the REAL Float literal (`9e999` past the range, NaN refused), the JSON-held lists, structs, maps and
  Variants, the quantified comparison counted in three-valued logic, every `SqlFn` (the regular expressions as
  automaton walks, base64, Levenshtein and Jaro-Winkler as recursive walks, the digests in SQL), the large repeated
  operand bound once (`__b<n>`), every aggregate (the statistics extension's sample moments, the population ones from
  them, covariance and correlation from their sums, the quantiles over a sorted JSON array), the windows (a windowed
  moment as its sums, an interval RANGE frame over a date key's Julian day), the JSON constructors, the TEXT declared
  placeholders, the schema-qualified table as one delimited name, the DDL and DML, `tempTableAs`, `jsonKindName`,
  `typeofName`, `wireTypeName` and `deliversOwn`.
- **`SqliteRegex`** (`src/sqlite/regex.rs`): the RE2 subset's parser (the leading flags, classes and their escapes,
  groups capturing or not, named groups, alternation, the repetitions and their lazy forms, the anchors, every refusal
  by name), the Thompson NFA (Java's state numbers, edge order and predicate order), each closure ascending (Java's
  `BitSet`), and the two walks, `matches` and `find`, their SQL text Java's.
- **`SqliteDigests`** (`src/sqlite/digests.rs`): MD5, SHA-1 and SHA-256 as SQLite's own SQL.
- **The passes**: `ExplosionMarkers`' predicates (`explodedRead`, `nullList`, `nullOverNullList`, `isMarker`,
  `isUnnest`, `markerColumn`) and its three passes, and `CommonSubexpressions`. `CarrierStrategies` ran under SQLite's
  caps (Postgres's: no native lists, correlated explosion, the JSON carrier, FULL OUTER native) unchanged, and
  `FloatCanonText.Expansion`'s binding form (`__fc<n>`, SQLite's `bindsFloatText`) first ran on a dialect here, as
  ported with DuckDB.

## Identity and state

- **The statement's state.** Java's SQLite keeps five pieces of state on the dialect object while it writes (`laterals`,
  `rowLaterals`, `roots`, `rootSelects`, `binds`); Rust keeps them in `RefCell`s and `Cell`s, pushed and popped around
  the same calls, a guard popping them on a refusal (Java's `finally`). The fresh names (`__b<n>`) start over at each
  outermost query render (the user's ruling, 2026-11-03; Java's `binds[0] = 0` when `roots` is empty); `tempTableAs`
  pushes the root but starts no names over, as Java's. A name is taken when its piece is made (`over`), so nested binds
  number in Java's writing order.
- **The root selects.** Java keys `rootSelects` by identity (an `IdentityHashMap` of the written root, a union's
  branches, a WITH's body). Its last pass, `CommonSubexpressions`, hands every select equal to one already rewritten
  that one's rewrite -- the same object -- so over the written tree Java's identity is structural equality, and Rust
  keeps the root selects by content. Measured by Java (`mir/sqlite-arms.jsonl`): a root select met again inside another
  branch's subquery is delivered there too; a pointer identity would have missed it.
- **`ExplosionMarkers`**: `StarOverExplosionUnwrapped` and `LateralUnnestAsMarker` answer `Same` on every source they do
  not rewrite, `SelectListUnnestAsLateral` on every select; a rewrite goes through `build::join` (the delivered columns),
  `build::select` (the outputs from the projections) and `build::projection` (an attached output normalized). Its
  `__unnest<n>` is counted by the pass object, made fresh for each render. Java's `carried` (a `LinkedHashMap`) keeps a
  repeated name's last list in place.
- **`CommonSubexpressions`**: Java first makes every equal subtree one object (`canonical`), then counts each node's
  uses, sizes, movability and names, and replaces a node, by identity. Rust counts the uses over the expression's
  hash-consed DAG (a node per distinct subtree: its own fields and its children's nodes), replaces every subtree equal
  to the bound one, and binds a lambda equal to one already bound with that one's answer -- Java's identity over the
  pooled tree. Java's selects are rewritten once per content (`rewritten`, a `HashMap` by `equals`): an equal select met
  again is handed the first one's rewrite, `Rw::New` (another object than its input, so its parent is rebuilt). A
  projection whose expression is too small to repeat a 40-node subtree (its written size under 80) is skipped before
  the DAG is built: nothing in it could be bound.

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- A root select with an explosion marker or a lateral subquery in scope is respelled (`starsSpelled`, a new select)
  before its identity is looked up, so its values are never delivered as its labels say: a decimal column is not
  written at its scale, a Float not cast to REAL, a big integer not raised past 64 bits (`mir/sqlite-arms.jsonl` holds
  one). For the same reason `rootSelects.put(over, TRUE)`, the marker select's own registration, has no effect.
- `regexp_replace` reads any decimal digit unit after a backslash as a group number (`Character.isDigit`, its unit
  less `'0'`): `\٣` is group 1587, refused as "no group 1587".
- `structGet`'s declared-field search takes the last field of a name, but never runs on a struct that holds the field:
  a field read of a typed struct is typed by its first field when it is built (`SqlTyping.structGetType`).
- `windowCall` refuses "a windowed MODE" after the ordered sets' check, which MODE meets first: that message is never
  written.
- An interval RANGE frame's offset is written as Java's double text of its days (`3.0 PRECEDING`, `1.5 FOLLOWING`).
- Through one dialect object, a `CREATE TEMPORARY TABLE ... AS` after a query render keeps counting the query's fresh
  names (`tempTableAs` starts none over); the seam makes a dialect per call, so no answer through it shows that, and no
  test of core, pct, spec or parser-equivalence names a `__b<n>`, `__cse<n>` or `__unnest<n>` (grepped).

## What Java does that this does not reproduce exactly

None of these reaches the oracles but the first, whose oracle answers main gives two ways.

- **`CommonSubexpressions`' tie.** Of two repeated nodes of the same largest size, Java binds the first its
  `IdentityHashMap` iterates -- identity-hash order, the JVM's implementation's, not a rule; Rust binds the first met
  in a pre-order walk. The arms oracle holds no tie. The product oracle at 8d6bc27c5 holds six, all SQLite
  (`suite-8d6bc27c5.jsonl` lines 162549, 162552, 163115, 163118, 163121, 163122 -- since its re-freeze at f9d7c7c530,
  2026-12-07, lines 160949, 160952, 161515, 161518, 161521, 161522, and since stage E's at 5947f98e7b, 2026-12-20, its
  JDK crash line 119037 moved to `crashes.jsonl`, lines 160948, 160951, 161514, 161517, 161520, 161521 --: `__cse2`
  and `__cse3` bound to two equal-size nodes in either order; that re-freeze's answer is Rust's for the first and
  main's other one for the five others, and the same program run from another directory answered four of the six
  otherwise; stage E's is Rust's for three and main's other one for three, a third run answering two of them the
  other way, `oracles/mir/deliberate-differences.tsv`). Measured 2026-11-30 on main's jars at
  8d6bc27c5: a fresh JVM in the default identity-hash mode answers line 162549 as the oracle (six JVMs),
  `-XX:hashCode=2`, `3` or `4` the other way; within one JVM the answer moves with the identity-hash stream (40 asks of
  each line, a fresh dialect over a fresh read of the MIR each time and objects hashed between asks: the oracle's answer
  14 to 29 times over two such runs, the other the rest); Rust's answer is, for each line, one of main's two.
- `CommonSubexpressions`' `canonical` rebuilds a parent whose child was re-pooled, through `withChildren` (its fact
  recomputed); Rust keeps the tree as it came, whose facts are the recomputed ones wherever the typing holds (0
  different over the oracles).
- An unterminated named group (`(?P<n`, `(?<n`): Java reads the name to `indexOf('>') + 1`, the pattern's start, and
  parses the pattern again inside the group until its stack overflows (`StackOverflowError`, an `Error`); Rust refuses
  it as `java.lang.StackOverflowError` after 64 nested readings, the kind `STACK_OVERFLOW` at the seam.
- The pattern is read by UTF-16 units, as Java's; a refusal naming a lone surrogate unit (a flag, an escape) writes
  U+FFFD where Java writes the unit.
- `ddlType`'s `toUpperCase(Locale.ROOT)` is Rust's `to_uppercase`: the same casing, each from its own Unicode version.
- A non-finite Float literal: only a DOUBLE-fact `FloatLit` holds one (main's S20: any other is typed through
  `BigDecimal.valueOf`, which refuses it); NaN is refused and an infinity written `9e999`, as `floatLiteral` would.
- The seam refuses `duckdb.*` and `engine.*` on SQLite: ops no Java method of SQLite answers.

# Trino

Step 6b (docs/rust-port/PHASE1.md §4): Java's `Trino` (`src/trino.rs`; `src/trino/functions.rs` the `call` and
`listCall` tables and their helpers, `src/trino/aggregates.rs` the hooks of the base, the aggregates and windows, the
frame intervals and the date format), and the two passes it installs that no earlier dialect ran, in
`src/shared_passes.rs` where Snowflake and ClickHouse will find them: `PivotAsGroupBy` and `AsOfAsPick`.

## The numbers

**2,630 of 2,630 distinct inputs identical (100 %)**; the floor (`tests/trino-floor.txt`) is 2,630. The oracles hold
2,650 Trino lines (2,598 of `mir/dialect-arms.jsonl`, 25 of the dialects dump, 27 of the first; 20 repeat an input,
none with two answers). The SQL, the binds and the regions are compared exactly: 25 statements bind a parameter or
write a region and carry Java's record text. All 350 of Java's refusals are reproduced, class and message (215
`DialectCapability`, 134 `IllegalStateException`, one `NullPointerException`: a quantified comparison by
IS_DISTINCT_FROM, below), and Rust refuses nothing Java rendered. The first measurement was 2,626 of 2,630: four
`regexp_replace` replacements whose group number Rust's port of `Character.digit` misread, fixed.

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 47 | 0 | 0 | 0 |
| `dml.render` | 29 | 0 | 0 | 0 |
| `dml.renderStatement` | 29 | 0 | 0 | 0 |
| `fromEngineText` | 4 | 0 | 0 | 0 |
| `query.render` | 76 | 0 | 0 | 0 |
| `query.renderStatement` | 2,445 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 2,512, `CreateTable` 38, `InsertValues` 22, `DeleteAll` 8,
`CreateTempTableAs`, `DeleteWhere` and `Update` 6 each, `DropTable` and `SqlUnion` 5 each, `InsertSelect`, `Merge`,
`SqlWith` and `String` (the engine text, every one refused) 4 each, `CreateSchema`, `DropSchema` and `InsertFromTable` 2
each.

The arms oracle reaches every one of the 181 `SqlFn` arms, every `SqlAgg.Fn` of the exhaustive `reducer`, every own
wall and every pass that changes a query (`CarrierStrategies` changes none where lists are native) -- measured by
`rust/tools/dialect-arms-coverage.py` (PHASE1.md, 6a). What it cannot hold is unit-tested from the Java
(`src/trino/tests.rs`): `listCall`'s LIST_REVERSE, RANGE_FN, REPEAT_VALUE and default arms and `bitOp`'s default
(their one caller passes none of them), a list lambda that is no lambda (Java's `ClassCastException`, dropped from the
oracle: below), the frame intervals' overflow, a replacement's non-ASCII group digit, the literals past a DECIMAL's
digits, the identifier rule and the pass list.

The seam answers every op of them as a direct call does: 2,630 ops and 76 inline renders (2,152 statements read back
from their JSON equal and with Java's record text, 355 refusals).

## What is ported

- **The dialect**: every one of `Trino.java`'s 60 overrides -- the lexicon (Trino's reserved keywords), the scalar,
  array, map, ROW and DDL type tables, the session (`SET TIME ZONE 'UTC'`), no keys snapshot and no column limit, the
  static pivot, no temporary table and the session table refused, `fromEngineText` refused, the passes, `OFFSET`
  before `LIMIT`, the root's ROW columns as their JSON (`rowsAsJson`), the explosion marker as one `UNNEST` (`WITH
  ORDINALITY` for a bare one, `CROSS JOIN` or `LEFT JOIN ... ON TRUE` for a lateral one, a lateral subquery as `LEFT
  JOIN LATERAL`), the refused star exclusion, row order, as-of clause and PIVOT, every identifier quoted, the timestamp
  literal's space, the explicit labels and the typed NULL or raise in a declared slot, the CASE's raise cast to its
  slot, `BIGINT` integer literals, a big
  decimal as `DOUBLE`, the ordered list aggregate, the typed list of rows and ROW literals, the field read (a field
  number as a subscript), the lambdas, every list call (an index lambda over `zip_with` and the positions, the moments
  as rows reduced), the list predicates, membership, the collection reductions, the fold as `reduce`, Pure's splitPart,
  `struct_insert` as a typed ROW, the JSON Variant (`toVariant`, navigation through a map or an array of JSON, the
  casts: ISO text to a zoned timestamp, a timestamp's `T`, a JSON member's text, a double's text), the whole `call`
  table with its helpers (the regular expressions' first match, the replacement's groups, the date parts, truncations,
  intervals and differences by the floored epoch, the time buckets, the zone's fixed offsets, `strftime` over
  `format_datetime` and the value's own six digits, Jaro-Winkler as nested `reduce`s), the signed hash, banker's ROUND
  unrolled, the bit operators, every aggregate (`arbitrary`, `listagg` or `array_join(array_agg)`, `max_by`, the
  covariance and correlation over DOUBLE, the quantiles and the mode over the group's sorted values and its
  `histogram`), the windows (an ordered set over the frame, AVG as DOUBLE, a windowed `listagg` ordered by the window
  or its values), the frame intervals (a week as its days), the JSON constructors, the Joda date format, the JSON kind
  and TYPEOF names, and `deliversOwn`.
- **The passes** (`src/shared_passes.rs`): `PivotAsGroupBy` (a static pivot of one ON key as a grouped CASE
  aggregation, a value's column `v__|__alias`, its slot `CarrierStrategies.generatedSlot`'s) and `AsOfAsPick` (an as-of
  join as a LEFT JOIN on its condition, picked by `QUALIFY k = MAX(k) OVER (PARTITION BY every left column) OR MAX(k)
  OVER (...) IS NULL`), the pick's steps one function (`as_of_pick`) that Databricks' own `asOf` shares with its own
  words. `CarrierStrategies` (identity under Trino's caps), `StarExceptToColumns`, the three `ExplosionMarkers` passes,
  `CheckedDefectsToLists`, `SubstringClamp`, `AggregatesDeliverDouble` over AVG, `QualifyToSubselect` by outputs,
  `ConstantKeysAsExpressions()` and `RootNumericTypes` were ported with the dialects before it.

## Identity

- `rowsAsJson`: the select as it came unless a ROW column is cast to its declared ROW and then to JSON; then `new
  SqlSelect` over the new projections (`build::select`, the outputs recomputed), each cast column `new Projection`
  (its output normalized). The marker select and the offset's `withLimit(null).withOffset(null)` go through the
  constructors too.
- `PivotAsGroupBy`: every source as it came (`Rw::Same`) but a static pivot of one ON key, which becomes a new
  `Subselect` over `SqlSelect.starOf(source).withProjections(...).withGroupBy(...)`.
- `AsOfAsPick`: every select as it came but one over an as-of join, `withFrom(new Join(..., LEFT, on))` then
  `withQualify(pick)`; the window and the pick built through their constructors (`build::window_call`, `build::call`),
  the extreme window one node twice (Java shares the object; nothing reads it by identity).

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- A quantified comparison by IS_DISTINCT_FROM (`x IS DISTINCT FROM ANY (subquery)`) is a `NullPointerException`,
  `quantified comparison must be an infix operator: IS_DISTINCT_FROM` (the base's infix lookup answers no operator; in
  the arms oracle). Databricks writes its own quantified comparison and refuses it by name.
- A list call whose lambda is no lambda (`LIST_TRANSFORM` or `LIST_FILTER` over a column, a shape no lowering builds;
  likewise `LIST_EXISTS` and `LIST_FOR_ALL`) is Java's `ClassCastException` from `(SqlExpr.Lambda) args.get(1)`, not a
  refusal by name; the arms oracle could not hold its message (below).
- (Trino's `floatLiteral` override, the double's text past a DECIMAL's 38 digits, is gone on main with S20 (merged
  2026-11-30 at `8d6bc27c5`): a Float literal is the base's, the double `1.5E0` or the DECIMAL of its digits.)
- `hashSigned` of no argument writes `concat_ws(chr(31), )` (unit-tested).

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- **A `ClassCastException`'s message.** Java's names the JVM's class loader (`... (com.legend.sql.SqlExpr$Column and
  com.legend.sql.SqlExpr$Lambda are in unnamed module of loader 'app')`), so the arms oracle dropped those answers
  (PHASE1.md, 6a: LIST_TRANSFORM without a lambda on Trino and Databricks). Rust refuses with Java's class
  (`java.lang.ClassCastException`, `CLASS_CAST` at the seam) and Java's message less that clause: `class
  com.legend.sql.SqlExpr$Column cannot be cast to class com.legend.sql.SqlExpr$Lambda` (`src/trino/tests.rs`).
- `Character.digit` of a replacement's group digit is its place in its script's run of ten: the JDK's own (`isDigit`'s
  37 runs in the BMP each a multiple of ten long, read from `char-classes.tsv`, and Unicode assigns each run 0 to 9).
- The frame unit's `toUpperCase(Locale.ROOT)` is Rust's `to_uppercase`: the same casing, each from its own Unicode
  version.
- A lambda of too few parameters (a fold's) is refused in `ArrayList`'s words (`Index 1 out of bounds for length 1`).
- The seam refuses `duckdb.*` and `engine.*` on Trino: ops no Java method of Trino answers.

# Databricks

Step 6b (docs/rust-port/PHASE1.md §4): Java's `Databricks` (`src/databricks.rs`; `src/databricks/functions.rs` the
`call` and `listCall` tables and their helpers, `src/databricks/aggregates.rs` the bit operators, the aggregates and
windows, the frame bounds, the collected lists and the date format). Every pass it installs was ported before it.

## The numbers

**2,631 of 2,631 distinct inputs identical (100 %)**; the floor (`tests/databricks-floor.txt`) is 2,631. The oracles hold
2,652 Databricks lines (2,597 of `mir/dialect-arms.jsonl`, 26 of the dialects dump, 29 of the first; 21 repeat an
input, none with two answers). The SQL, the binds and the regions are compared exactly: 25 statements bind a parameter
or write a region and carry Java's record text. All 359 of Java's refusals are reproduced, class and message (229
`DialectCapability`, 130 `IllegalStateException`), and Rust refuses nothing Java rendered. **The first measurement was
already 100 %.**

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 47 | 0 | 0 | 0 |
| `dml.render` | 30 | 0 | 0 | 0 |
| `dml.renderStatement` | 30 | 0 | 0 | 0 |
| `fromEngineText` | 4 | 0 | 0 | 0 |
| `query.render` | 76 | 0 | 0 | 0 |
| `query.renderStatement` | 2,444 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 2,511, `CreateTable` 38, `InsertValues` 24, `DeleteAll` 8,
`CreateTempTableAs`, `DeleteWhere` and `Update` 6 each, `DropTable` and `SqlUnion` 5 each, `InsertSelect`, `Merge`,
`SqlWith` and `String` (the engine text, every one refused) 4 each, `CreateSchema`, `DropSchema` and `InsertFromTable` 2
each.

The arms oracle reaches every `SqlFn` arm, every `SqlAgg.Fn` of the exhaustive `reducer`, every own wall and every pass
that changes a query (PHASE1.md, 6a). What it cannot hold is unit-tested from the Java (`src/databricks/tests.rs`):
`listCall`'s unreached arms and `bitOp`'s default, the two answers that are Java's `ClassCastException` (a list lambda
that is no lambda; a pivot of AVG, below), the session's temporary view (no oracle line asks `sessionTable`), the frame
intervals and a RANGE offset in its key's type, the index lambda read 1-based, the split's `Pattern.quote`, the string
literal's escapes and NUL, the identifier rule and the pass list.

The seam answers every op of them as a direct call does: 2,631 ops and 76 inline renders (2,145 statements read back
from their JSON equal and with Java's record text, 364 refusals).

## What is ported

- **The dialect**: every one of `Databricks.java`'s 58 overrides -- the lexicon (backticks, ANSI mode's reserved
  words), the scalar (`STRING`, `VARIANT`, `INT`; TIME refused), array, map, STRUCT and DDL type tables, the session
  (`SET TIME ZONE 'UTC'`, `SET ANSI_MODE = true`), no keys snapshot and no column limit, the static pivot, the session
  table as a temporary view over its rows, `fromEngineText` refused, the passes, the as-of join's select (`asOf`: the
  shared pick with Databricks' own refusals), several unnests as one `inline(arrays_zip(...))`, native QUALIFY and
  `SELECT * EXCEPT`, the refused row order and as-of clause, the unparenthesized VALUES (a column of NULLs alone typed
  in its first row), the native PIVOT (a value's column named `v__|__agg`, several aggregates' aliases `_|__agg`),
  every identifier in backticks (a double-quoted declaration its inner name), the string literal's backslash escapes
  and NUL, the explicit labels, a list of no element type exploded as its declared type and the typed NULL or raise, the
  CASE's raise cast to its slot, `L` integer literals, the ordered list aggregate as a sorted `collect_list`, the
  quantified comparison's truth table, `array(...)`, `named_struct` (a composite member's NULL typed), the field read,
  the lambdas and the 1-based index (`oneBasedIndex`, `substitute`), every list call (the moments as rows reduced, the
  list's variance and deviation as DuckDB's own update), the list predicates, membership, the collection reductions,
  `explode`, the fold as `aggregate`, Pure's splitPart over the quoted split, `array_compact`, `struct_insert`, the
  VARIANT (`to_variant_object`, navigation through a map or an array of VARIANT, `parse_json`, `to_json`, a double's
  text in lower case), the whole `call` table with its helpers (the regular expressions' first match, the
  replacement's groups, the trims' standard form, `make_timestamp`, `strftime`'s year unsigned, the date parts,
  truncations, `timestampadd`, the differences by the floored epoch, the time buckets, `map_concat` keeping a key's last
  value, the JSON type by `schema_of_variant`, Jaro-Winkler as nested `aggregate`s), `xxhash64`, `bround`, the bit
  operators, every aggregate (`listagg`, the percentiles `WITHIN GROUP` with the discrete one cast, `max_by`), the
  windows with their own OVER clause (a ranking window ordered by 1, an INT argument, a RANGE offset in its key's
  type, the intervals as DAY TO SECOND or YEAR TO MONTH), the JSON constructors, the date format, and the JSON kind
  and TYPEOF names.
- **The shared renderer**: the `values_source` hook takes the source's declared outputs too (Java's `SqlSource.Values
  v`), which Databricks' typed NULL column reads; DuckDB's, H2's, the engine text's, Postgres's, SQLite's and Trino's
  output unchanged.

## Identity

- `asOf`: Java's static helper, called at render for a select over an as-of join; the pick built as `AsOfAsPick`
  builds it (`shared_passes::as_of_pick`), the select rendered again.
- `oneBasedIndex`: a lambda of two parameters becomes `new SqlExpr.Lambda([x, i__0], body)`, its body's every
  unqualified reference to `i` replaced by `i__0 + 1` (`substitute`: a node rebuilt through `withChildren` only where
  a child changed, `carrier::map_children`); a lambda of one parameter is itself.
- The walk's pivot USING: a reducer the passes rewrite into another node (`AggregatesDeliverDouble`'s cast of AVG) is
  Java's `ClassCastException` from `(SqlAgg.Reducer) rewriteExpr(u.agg())` (below).

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- A pivot whose aggregate is AVG (a shape lowering builds) is a `ClassCastException`: `AggregatesDeliverDouble` wraps
  the pivot's reducer in a cast to DOUBLE, which the walk reads back as a reducer (`(SqlAgg.Reducer)
  rewriteExpr(u.agg())`). Its message names the JVM's class loader, so the arms oracle dropped it (below).
- A list call whose lambda is no lambda (`LIST_TRANSFORM`, `LIST_FILTER`) is a `ClassCastException`, as on Trino.
- Several unnests side by side are checked for every clause but HAVING: a FROM-less select of unnests with a HAVING
  writes `SELECT inline(arrays_zip(...)) AS (...)`, its HAVING dropped (unit-tested).
- `LIST_EXISTS` and `LIST_FOR_ALL` write a lambda of the element and its index as it is (0-based, unlike `filter` and
  `transform`'s 1-based reading; Spark's `exists` and `forall` take the element alone, and Trino refuses it by name).
- A frame interval of a negative count writes each field signed (`INTERVAL '0 -1:00:00' DAY TO SECOND`), Java's
  `String.format("%02d")` of a negative number (unit-tested).

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- **A `ClassCastException`'s message**, as Trino's: Java's class and its message less the class-loader clause --
  `class com.legend.sql.SqlExpr$Column cannot be cast to class com.legend.sql.SqlExpr$Lambda`, and the pivot's `class
  com.legend.sql.SqlExpr$Cast cannot be cast to class com.legend.sql.SqlAgg$Reducer` (`src/databricks/tests.rs`).
- `Character.digit` of a replacement's group digit, and the frame unit's `toUpperCase(Locale.ROOT)`, as Trino's.
- A lambda of too few parameters (a fold's) is refused in `ArrayList`'s words.
- The seam refuses `duckdb.*` and `engine.*` on Databricks: ops no Java method of Databricks answers.

# ClickHouse

Step 6c (docs/rust-port/PHASE1.md §4): Java's `ClickHouse` (`src/clickhouse.rs`; `src/clickhouse/functions.rs` the
`call` and `listCall` tables, the list reductions, the several-unnests select, the variant hooks and the temporal arms,
`src/clickhouse/aggregates.rs` the aggregates and windows -- the collected lists, the RANGE frames by epoch milliseconds,
at the key's edge and fractional -- the bit operators, the JSON constructors, the date formats, the DDL and the wire
names), and the two passes only ClickHouse installs, in `src/clickhouse/passes_own.rs`: its nested
`ArrayJoinColumnsNamed` and `OuterJoinResidualsAsMatches`.

## The numbers

**2,643 of 2,643 distinct inputs identical (100 %)**; the floor (`tests/clickhouse-floor.txt`) is 2,643. The oracles
hold 2,672 ClickHouse lines (2,598 of `mir/dialect-arms.jsonl`, 37 of the dialects dump, 37 of the first; 29 repeat an
input, none with two answers). The SQL, the binds and the regions are compared exactly: 25 statements bind a parameter or
write a region and carry Java's record text. All 415 of Java's refusals are reproduced, class and message (291
`DialectCapability`, 123 `IllegalStateException`, one `NullPointerException`: a quantified comparison by
IS_DISTINCT_FROM, below), and Rust refuses nothing Java rendered. The first measurement was 2,607 of 2,643: the 36
ADD_INTERVAL statements, two slips in the date-range guard (a parenthesis, and the raise's message read as the raise
itself), fixed.

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 48 | 0 | 0 | 0 |
| `dml.render` | 30 | 0 | 0 | 0 |
| `dml.renderStatement` | 30 | 0 | 0 | 0 |
| `fromEngineText` | 4 | 0 | 0 | 0 |
| `query.render` | 86 | 0 | 0 | 0 |
| `query.renderStatement` | 2,445 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 2,522, `CreateTable` 39, `InsertValues` 24, `DeleteAll` 8,
`CreateTempTableAs`, `DeleteWhere` and `Update` 6 each, `DropTable` and `SqlUnion` 5 each, `InsertSelect`, `Merge`,
`SqlWith` and `String` (the engine text, every one refused) 4 each, `CreateSchema`, `DropSchema` and `InsertFromTable` 2
each.

The arms oracle reaches every one of the 181 `SqlFn` arms, every `SqlAgg.Fn` of the exhaustive `reducerIn`, every own
wall and every pass that changes a query (PHASE1.md, 6a: `CarrierStrategies` changes none where lists are native). What
it cannot hold is unit-tested from the Java (`src/clickhouse/tests.rs`): `listCall`'s LIST_REVERSE, RANGE_FN,
REPEAT_VALUE and default arms, `bitOp`'s and `temporal`'s defaults, `outsideDates`' units refused before it and
`jodaText`'s millisecond field (their one caller passes none of them), a list lambda that is no lambda (Java's
`ClassCastException`, dropped from the oracle: below), the date range and `Integer.parseInt`'s overflow, the literals,
the identifier rule, the per-render SETTINGS state, the wire names, the pass list, and `OuterJoinResidualsAsMatches`'
matches numbered per render and its refusal of a nested right side (below).

The seam answers every op of them as a direct call does: 2,643 ops and 86 inline renders (2,099 statements read back
from their JSON equal and with Java's record text, 430 refusals).

## What is ported

- **The dialect**: every one of `ClickHouse.java`'s 66 overrides -- the lexicon, the scalar (`Nullable(T)` throughout;
  TIME refused), array, map (its key never nullable), Tuple (a struct field its `Variant`) and DDL type tables, no
  session statements, no keys snapshot and no column limit, the static pivot, the session table (the default's two
  statements, refused when not temporary), `fromEngineText` refused, the passes, the root's SETTINGS clause (its two
  per-render counters below), the sources (a lateral marker as an `ARRAY JOIN` of its lists, several padded with NULL
  to the longest; an as-of join's lone inequality keyed by its operands' `cityHash64` times zero; an outer join reading
  one side re-keyed by `if(cond, 0, 1)`; a lateral filter as a join on its correlated conjuncts, each inner column read
  as the subquery's output; a null-safe join key as `isNotDistinctFrom`; any other lateral refused), native QUALIFY and
  `SELECT * EXCEPT`, a VALUES as the `values` table function (a Decimal column widened to its literals' scale), the
  refused row order and PIVOT, every identifier quoted, the string literal's escapes and NUL, the dates in range, the
  timestamp's six digits, the Float literal as an exact `Decimal(p, s)`, `toInt128` and `toInt64` literals, the
  explicit labels and the typed Boolean, NULL or raise in a declared slot, the CASE's raise cast (a list-typed one an
  `arrayResize`), the correlated subqueries (IN as its three-valued EXISTS, a quantified comparison answered over no
  rows first, a correlated EXISTS checked null-rejecting, an EXISTS of constants selecting the rows' columns), the
  ordered list aggregate, the empty typed list, the list literal's Decimal and Float64 unified, the Tuple literal, the
  field read (a struct field through `variantElement`), the lambdas, every list call, the list predicates, membership,
  the collection reductions (an interpolated quantile at a level that is no literal), `arrayJoin`, the zipped ARRAY
  JOIN of several unnests, the fold as `arrayFold`, Pure's splitPart, `struct_insert` as a typed Tuple, the Variant as
  its JSON text (a list read from a JSON null kept NULL, navigation, every cast), the whole `call` table with its
  helpers (the raise by a failed cast, the guarded remainders, the regular expressions, printf's conversions, the date
  parts, truncations, intervals guarded by ClickHouse's years, differences, time buckets and formats), the signed hash,
  banker's ROUND, the bit operators, every aggregate in its `OrNull` form (the sample statistics NULL under two values,
  the quantiles and the mode over the group's values, the collected lists sorted by their keys), the windows (`lag` and
  `lead` in frame, `cume_dist` as counts, a count or a rank an Int64, the RANGE frames), the JSON constructors, the
  formatDateTime and Joda formats, the JSON kind and TYPEOF names, `wireTypeName` and `deliversOwn`.
- **The passes** (`src/clickhouse/passes_own.rs`): `ArrayJoinColumnsNamed` (a star over a lateral explosion followed by
  its exploded columns, each labelled with its own name) and `OuterJoinResidualsAsMatches` (a LEFT join whose condition
  holds a both-sided conjunct that is no equality, as the left side LEFT-joined null-safely to its matches: each distinct
  tuple of the left columns the condition reads INNER-joined to the right side; its helper names `__oj<n>` numbered
  from 0 at each root). `CarrierStrategies`, `PivotAsGroupBy`, the explosion markers, `CheckedDefectsToLists`,
  `SubstringClamp`, `AggregatesDeliverDouble` over AVG, `ConstantKeysAsExpressions()` and `RootNumericTypes` were
  ported with the dialects before it.
- **The shared renderer**: the `date_lit`, `timestamp_lit` and `array_type_name` hooks may refuse (ClickHouse's dates
  outside 1900 to 2299; BigQuery's list of lists); every other dialect's output unchanged.

- **Stage A (main at `4dfbb5b76`)**: main's SETTINGS (the filter push-down, the subcolumn rewrite and 26.3's logical
  join step off), each raise numbered (`substring(toString(rand(n)), 1, 0)`, no `materialize`), the identifier's body
  escaped as ClickHouse's lexer reads it (`delimited_body`: a backslash and a quote each by a backslash; a valid
  double-quoted declaration its inner name, re-escaped), TIMEZONE's two meanings (`ansi::zoned_instant`: a plain value
  read as a wall time in the zone by `toTimeZone(toDateTime64(toString(t), 6, zone), 'UTC')`), `lag`/`lead` of an offset
  that is no positive literal as a `multiIf` by its sign, the CASE's branches unified as a list's members (an integer
  beside a Float64 its Float64, there and in a list), a computed GROUP BY key its select names written by that name
  (`group_by_keys`), and `ArrayJoinColumnsNamed`'s star spelled in the join's order (each source's star, each
  explosion's columns in its place).

## Identity and state

- Java's three per-render counters, `nesting` (how deep the writer is in `query`: the root writes the SETTINGS clause),
  `correlatedExists` (whether the root holds a correlated subquery, set by the subqueries it writes) and `raises` (each
  raise's number, from 1, never reset: main's), are `Cell`s of the dialect object, reset where Java resets them: the
  flag at the root's entry, the depth decremented whether or not the query wrote. A subquery written inline is no root;
  the seam makes a fresh dialect per call, so nothing outlives a render.
- `ArrayJoinColumnsNamed`: every select as it came but one over a lateral marker, rebuilt through `new SqlSelect` (its
  outputs recomputed), each named column `new Projection` over `Column.derived`; the markers by alias in a
  `LinkedHashMap`'s order (a repeated alias keeps its place, its last projections).
- `OuterJoinResidualsAsMatches`: a join rebuilt only where its left side changed or it is matched (`Rw::Same`
  otherwise); the left columns the condition reads kept once each in their first order (Java's `LinkedHashMap` keyed by
  the column record), the condition's substitution keyed by expression equality (Java's `HashMap.get`), a node rebuilt
  through `withChildren` only where a child changed.
- `TablesRead` and `InnerAsOutput` are the rewriter's whole walk (subqueries included), as Java's `SqlRewriter`
  subclasses; `conjuncts` flattens ANDs (and, in the pass, groups) as each Java class does.

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- A quantified comparison by IS_DISTINCT_FROM is a `NullPointerException`, `quantified comparison must be an infix
  operator: IS_DISTINCT_FROM`, after ClickHouse has written its `(CASE WHEN (SELECT count() ...` (the base's infix
  lookup answers no operator; in the arms oracle).
- A list call whose lambda is no lambda (`LIST_TRANSFORM`, `LIST_FILTER`, `LIST_EXISTS`, `LIST_FOR_ALL` over a column, a
  shape no lowering builds) is Java's `ClassCastException`, not a refusal by name; the arms oracle could not hold its
  message (below).
- `OuterJoinResidualsAsMatches` reads `j.right().alias()` before it checks the right side is no join: a select whose FROM
  joins a nested join on its right is refused, whatever the join's kind, with `IllegalStateException`: `a nested join
  has no single alias — resolve per side` (unit-tested).
- `aliasesOf` asks a FROM-less select for its alias: an EXISTS, a one-column IN or a quantified comparison over a
  FROM-less subquery, and a lateral filter over one, is `IllegalStateException`: `a Dual (FROM-less) source has no alias
  — caller bug` (unit-tested: an EXISTS of `SELECT 1`).

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- **A `ClassCastException`'s message**, as Trino's and Databricks': Java's class (`CLASS_CAST` at the seam) and its
  message less the JVM's class-loader clause, `class com.legend.sql.SqlExpr$Column cannot be cast to class
  com.legend.sql.SqlExpr$Lambda` (`src/clickhouse/tests.rs`).
- The fractional RANGE frame's refusal names the window function by its record `toString`: exact for a ranking or value
  function of no argument (`RankingFn[fn=RANK, args=[]]`, the oracle's one); an argument or a reducer is written by its
  simple name (`Column[...]`, `orderBy=[...]`), where Java writes each record whole.
- The frame unit's `toUpperCase(Locale.ROOT)` is Rust's `to_uppercase`, as Trino's.
- The seam refuses `duckdb.*` and `engine.*` on ClickHouse: ops no Java method of ClickHouse answers.

# BigQuery

Step 6c (docs/rust-port/PHASE1.md §4): Java's `BigQuery` (`src/bigquery.rs`; `src/bigquery/functions.rs` the `call`
table and its helpers, the casts and texts of a value, the maps, the regular expressions and the temporal helpers,
`src/bigquery/aggregates.rs` the bit operators, the aggregates and windows -- the grouped quantiles, the analytic
PERCENTILE_* and the descending one, `bqOver` -- the DDL and its types), and the pass only BigQuery installs,
`FoldsAsRecursiveCtes`, in `src/bigquery/folds.rs`.

## The numbers

**2,643 of 2,643 distinct inputs identical (100 %)**; the floor (`tests/bigquery-floor.txt`) is 2,643. The oracles hold
2,673 BigQuery lines (2,599 of `mir/dialect-arms.jsonl`, 35 of the dialects dump, 39 of the first; 30 repeat an input,
none with two answers). The SQL, the binds and the regions are compared exactly: 24 statements bind a parameter or write
a region and carry Java's record text. All 444 of Java's refusals are reproduced, class and message (310
`DialectCapability`, 134 `IllegalStateException`), and Rust refuses nothing Java rendered. **The first measurement was
already 100 %.**

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 48 | 0 | 0 | 0 |
| `dml.render` | 31 | 0 | 0 | 0 |
| `dml.renderStatement` | 31 | 0 | 0 | 0 |
| `fromEngineText` | 4 | 0 | 0 | 0 |
| `query.render` | 83 | 0 | 0 | 0 |
| `query.renderStatement` | 2,446 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 2,520, `CreateTable` 39, `InsertValues` 26, `DeleteAll` 8,
`CreateTempTableAs`, `DeleteWhere` and `Update` 6 each, `DropTable` and `SqlUnion` 5 each, `InsertSelect`, `Merge`,
`SqlWith` and `String` (the engine text, every one refused) 4 each, `CreateSchema`, `DropSchema` and `InsertFromTable` 2
each.

The arms oracle reaches every one of the 181 `SqlFn` arms, every `SqlAgg.Fn` of the exhaustive `reducer`, every own
wall but one and every pass that changes a query (PHASE1.md, 6a). What it cannot hold is unit-tested from the Java
(`src/bigquery/tests.rs`): the NULL list of unknown element type (a `NullLit` is always bottom-typed, so no built
statement holds one; the wall is reached here with an untyped `NullLit` made by hand), `maps`' and `bitOp`'s defaults
(their one caller passes none), the closed fold hoisted (and the fold that reads its row, and over the NULL list), the
regular-expression rewrites (`onlyGroup`, `shiftGroups` with a non-ASCII digit, FORMAT's conversions), the literals and
identifiers, the frame offsets in a key's days and their overflow, the parameter types, the wire names and the pass
list.

The seam answers every op of them as a direct call does: 2,643 ops and 83 inline renders (2,063 statements read back
from their JSON equal and with Java's record text, 450 refusals).

## What is ported

- **The dialect**: every one of `BigQuery.java`'s 66 overrides -- the lexicon, the scalar (`INT64`, `FLOAT64`,
  `BIGNUMERIC`, `DATETIME` and `TIMESTAMP`, `JSON`), array (a list of lists refused), map (its entries,
  `ARRAY<STRUCT<key, value>>`), STRUCT and DDL type tables, no session statements, no keys snapshot, 10,000 result
  columns, the static pivot, `fromEngineText` refused, the bound Float text and print forms, the passes, native QUALIFY
  and `SELECT * EXCEPT`, the refused row order, as-of clause and PIVOT, `render` and `renderStatement` keeping the
  statement's labels, `UNION DISTINCT` and the parenthesized branches, the selects (a marker's reads over its
  positions, a FROM-less select with a filter over one row, an OFFSET without a LIMIT the largest one, a MODE counted
  in a select over its source, the markers in scope and the stars over them spelled, the root's NULL by shape typed as
  its label), the sources (a marker over `UNNEST(GENERATE_ARRAY(...))`, a lateral one joined `CROSS JOIN` or `LEFT JOIN
  ... ON TRUE`, any other lateral derived table an unnested array of structs), the VALUES as a typed array of structs,
  every identifier in backticks with its escapes, the string literal's escapes (`\xHH`, `\x3f`), the DATETIME literal's
  six digits, the BIGNUMERIC literals, the explicit labels, the raise in a declared slot (a DATETIME's through text),
  the typed NULL in a composite or decimal slot, the CASE mixing text cast to STRING, the list literal typed (a Float
  list of exact literals BIGNUMERIC), the STRUCT literal typed when declared, the field read, `struct_insert`, the
  quantified comparison counted, every list operation over `UNNEST(xs) WITH OFFSET` (lambda bodies with the 1-based
  index and the JSON element typed), membership, the collection reductions, Pure's splitPart, the JSON Variant
  (`TO_JSON`, `PARSE_JSON`, the subscripts, the member's text, a Variant as a list or a map, every cast through text,
  `floatText`), the whole `call` table with its helpers (the composite equalities by JSON text, the NULL-skipping
  GREATEST and LEAST, the remainders through BIGNUMERIC, DuckDB's roundings, the regular expressions with one group
  capturing and the first-match replace, printf's `%s` as text, the maps with their key checks, the date parts,
  truncations, intervals, differences, time buckets and formats), FARM_FINGERPRINT, banker's ROUND over a BIGNUMERIC,
  the bit operators (an arithmetic right shift), every aggregate (the grouped quantiles over the sorted values, the
  ordered string and list aggregates, MAX_BY and MIN_BY), the windows (AVG as FLOAT64, the analytic PERCENTILE_*, the
  descending quantile over the negated values, a RANGE frame over a date's days or a date-time's microseconds), the
  JSON constructors, the FORMAT_DATETIME codes, the declared placeholders (PARSE_DATE for a Date), the GoogleSQL DDL, `DELETE ... WHERE TRUE`, the JSON
  kind and TYPEOF names, `wireTypeName` and `deliversOwn`.
- **The pass** (`src/bigquery/folds.rs`): `FoldsAsRecursiveCtes` -- a closed fold (or `list_reduce`) as a recursive
  CTE `__fold<n>` prepended at the root, read as its last accumulator; over the NULL list its init; a fold inside
  another hoisted first. `CarrierStrategies` (under BigQuery's caps: lists not native, it rewrites), `SubstringClamp`,
  the three explosion-marker passes, `AggregatesDeliverDouble` over AVG, `ConstantKeysAsExpressions()` and
  `CommonSubexpressions` were ported with the dialects before it, as the bound expansions of a Float's text and print
  forms (`binds_float_text`, `binds_float_print`: BigQuery is the first Rust dialect to bind the print form,
  its `__fp<n>` derived tables held by 4 oracle lines).
- **The shared renderer**: `ansi::stars_as_source_columns` (Java's `starsAsSourceColumns`, which MariaDB and MySQL use
  too).

## Identity and state

- Java's three per-render stacks are `RefCell` stacks of the dialect object: `roots` (pushed by `render` and
  `renderStatement` with the query's outputs before the passes, popped after), `laterals` (each select's markers in
  scope, innermost last; a column's read looks from the innermost out, as Java's `ArrayDeque` iterates) and
  `modeCounts` (each select's counted MODEs). Each is pushed and popped where Java's is, whether or not the select
  wrote; what a scope holds is cloned out before it is written, so no borrow outlives a write.
- A counted MODE is found by Java's record equality: a grouped one is its reducer; a windowed one its window's
  function, partition, order and frame (its type fact is its function's, as the typing differential holds).
- `FoldsAsRecursiveCtes` keeps the reads it made in an identity set, which its closedness test consults; Rust keeps them
  by value: a read is `SELECT __acc FROM __fold<n> ORDER BY __i DESC LIMIT 1` over the pass's own CTE name, which no
  other node of a statement equals.
- A STRUCT literal's own type (Java's `typeOf(st)`) is recomputed from its fields (`typing::struct_lit_type`), as its
  constructor computed it.

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- `modesCounted` asks the select's FROM for its alias before its own check: a MODE over a join is
  `IllegalStateException`, `a nested join has no single alias — resolve per side` (in the arms oracle), and over a
  FROM-less select with no filter or grouping `a Dual (FROM-less) source has no alias — caller bug` (unit-tested), where
  `a MODE over a Join reached BigQuery` was meant.
- A DISTINCT MODE of one argument is refused as `a mode of 1 arguments reached BigQuery` (in the arms oracle).
- `rootNulls` reads the statement's labels for every select written at depth 0 -- a subquery written inline (an EXISTS,
  an IN, a scalar subquery) is one -- so such a subquery with as many columns as the root, one of them NULL by its
  shape, has that column cast to the root's label of its position.

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- The frame unit's `toUpperCase(Locale.ROOT)` is Rust's `to_uppercase`, as Trino's.
- The seam refuses `duckdb.*` and `engine.*` on BigQuery: ops no Java method of BigQuery answers.

# Snowflake

Step 6e (docs/rust-port/PHASE1.md §4): Java's `Snowflake` (`src/snowflake.rs`: the lambda scopes, the lateral FLATTENs,
the selects and sources, the literals and type names, the hooks; `src/snowflake/functions.rs`: the `call` table and
`list`, the collection reductions, the fold, the maps, the variant reads and casts, error(), printf, the regular
expressions and the temporal helpers; `src/snowflake/texts.rs`: a Float's shortest digits and its three texts,
Jaro-Winkler; `src/snowflake/aggregates.rs`: banker's ROUND, the bit operators, the aggregates and windows), and the
pass only Snowflake installs, its own nested `PivotAsGroupBy` (`src/snowflake.rs`, over the shared rewrite).

## The numbers

**2,645 of 2,645 distinct inputs identical (100 %)**; the floor (`tests/snowflake-floor.txt`) is 2,645. The oracles
hold 2,675 Snowflake lines (2,598 of `mir/dialect-arms.jsonl`, 39 of the dialects dump, 38 of the first; 30 repeat an
input, none with two answers). The SQL, the binds and the regions are compared exactly: 24 statements bind a parameter
or write a region and carry Java's record text. All 374 of Java's refusals are reproduced, class and message (258
`DialectCapability`, 115 `IllegalStateException`, one `NullPointerException`: a quantified comparison by
IS_DISTINCT_FROM, below), and Rust refuses nothing Java rendered. The first measurement was 2,644 of 2,645: printf's
`%f` piece one closing parenthesis short, a port slip, fixed.

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 48 | 0 | 0 | 0 |
| `dml.render` | 30 | 0 | 0 | 0 |
| `dml.renderStatement` | 30 | 0 | 0 | 0 |
| `fromEngineText` | 4 | 0 | 0 | 0 |
| `query.render` | 88 | 0 | 0 | 0 |
| `query.renderStatement` | 2,445 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 2,523, `CreateTable` 39, `InsertValues` 24, `DeleteAll` 8,
`CreateTempTableAs`, `DeleteWhere` and `Update` 6 each, `DropTable`, `SqlUnion` and `SqlWith` 5 each, `InsertSelect`,
`Merge` and `String` (the engine text, every one refused) 4 each, `CreateSchema`, `DropSchema` and `InsertFromTable` 2
each.

The arms oracle reaches every one of the 181 `SqlFn` arms, every `SqlAgg.Fn` of the exhaustive `reducer` and
`reduceCollection`, 64 of the 65 own walls and every pass that changes a query (PHASE1.md, 6a: `CarrierStrategies`
changes none where lists are native). What it cannot hold is unit-tested from the Java (`src/snowflake/tests.rs`):
`list`'s and `bitOp`'s defaults (their one caller passes none), `dateTrunc`'s parts that `unit` refuses before its own
wall (that wall is dead: the oracle holds the three parts' `unit` refusals), a list lambda that is no lambda (Java's
`ClassCastException`, dropped from the oracle: below), the index lambda over the positions, a captured name carried
through a REDUCE and an enclosing parameter refused, Snowflake's own `PivotAsGroupBy`, the fresh names' counter, printf
(`format`'s own default is dead: its pattern admits s, d and f alone), the regular expressions' readers, the literals,
identifiers and types, a raise in a tagged slot, the wire names and the pass list.

The seam answers every op of them as a direct call does: 2,645 ops and 88 inline renders (2,127 statements read back
from their JSON equal and with Java's record text, 379 refusals).

## What is ported

- **The dialect**: every one of `Snowflake.java`'s 68 overrides -- the lexicon, the scalar (`NUMBER(38,0)` for HUGEINT,
  `TIMESTAMP_NTZ` and `TIMESTAMP_LTZ`, `VARIANT`; DECIMAL_TEXT refused), list (`ARRAY`), map and struct (`OBJECT`, a
  struct's fields spelled first) and DDL type tables, the session's one `ALTER SESSION`, no keys snapshot and no column
  limit, the static pivot, `fromEngineText` refused, a Float's three texts spelled here (no expansion runs), the passes,
  native QUALIFY, the refused row order, the as-of join written whole by `source` (the base's clause an
  `IllegalStateException`) and the PIVOT refused naming its columns, `render` and `renderStatement` keeping the
  statement's labels and starting the fresh names over at the outermost one, the selects (`LIMIT NULL OFFSET n`, a
  marker select over a FLATTEN of its positions under a fresh `__u<n>`, the markers' FLATTENs in scope for their column
  reads, a star over them spelled out, the root's NULL over the NULL list typed as its label), the sources (a lateral
  marker as `CROSS JOIN LATERAL FLATTEN(INPUT => ...)`, `OUTER => TRUE` for a LEFT one, a marker in FROM as
  `TABLE(FLATTEN(...))`, an as-of join's one inequality its `MATCH_CONDITION`, any other LEFT lateral refused), VALUES
  of constants only (else a UNION ALL of selects), every identifier and CTE name quoted, the string literal's backslash
  and NUL, the timestamp's six digits, a decimal or Float literal whose trailing zeros carry its scale spelled with its
  type, the explicit labels, the raise in a declared slot (a projection's, a CASE branch's), the lambda scopes (an
  element lambda typed, an index lambda over the positions, a captured name carried through a REDUCE's OBJECT state, any
  other enclosing read refused), a column read as a lambda parameter, a field of a struct parameter or an exploded
  element, every list call and reduction over REDUCE and the `ARRAY_*` functions (the moments by Welford's update, the
  median, the mode and the quantile over the sorted elements, a list of structs sorted field by field), membership, the
  fold, Pure's splitPart, the OBJECT literal and its field read and insert, the VARIANT (`TO_VARIANT`, `GET`, `$.*`,
  every cast through `PARSE_JSON`, `TO_JSON`, `AS_ARRAY`, `AS_OBJECT`), the whole `call` table with its helpers (the
  NULL- ignoring concat, the NaN of an out-of-domain ACOS, the roundings in binary over a FLOAT, printf unrolled, the
  regular expressions as POSIX reads them, the maps by REDUCE, JSON_TYPE in DuckDB's names, the date parts, truncations,
  intervals, differences, time slices and TO_CHAR formats), Jaro-Winkler as three REDUCEs, a Float's shortest digits by
  its exact decimal, `HASH`, the bit operators, every aggregate (a Float aggregate over DOUBLE arguments, LISTAGG
  guarded, the percentiles WITHIN GROUP, `ARRAY_AGG` keeping a NULL, `MAX_BY`), the windows (a frame only with an ORDER
  BY, a ranking window ordered by NULL, FIRST/LAST/NTH_VALUE under a cumulative frame unrolled, an ordered string
  aggregate its ordered ARRAY_AGG joined, a windowed continuous quantile over the partition's sorted values, the zero
  interval of a RANGE frame of peers over a temporal key), the JSON constructors, the date format, the declared placeholders, the
  JSON kind and TYPEOF names, `wireTypeName`, `typingWireName` and `deliversOwn`.
- **The pass**: `Snowflake.PivotAsGroupBy`, Snowflake's own copy of `PivotAsGroupBy` (its nested class shadows the
  package's in `passes()`): a pivot whose aggregate takes no argument is left as it came, for the writer to refuse, and
  a value with no column name is refused in Snowflake's words. `shared_passes::pivot_as_group_by` is the one rewrite,
  over each copy's words (`PivotWords`); the package pass's answers are unchanged. `CarrierStrategies`, the explosion
  markers, `CheckedDefectsToLists`, `SubstringClamp`, `ConstantKeysAsExpressions()` and `RootNumericTypes` were ported
  with the dialects before it.
- **The shared helpers**: `crate::pieces` (`P`, `pc`, `text`, `Ex::ex`), the piece helpers six dialects had copied,
  moved to one module before Snowflake would have copied them a seventh time (no output changed: the differential over
  every oracle).

## Identity and state

- Java's per-render state is the dialect object's own: `roots` (pushed by `render` and `renderStatement` with the
  query's outputs before the passes, popped after), `scopes` (each lambda being written: its parameters and the names it
  writes in their stead), `laterals` (each select's FLATTENs in scope, innermost last) -- `RefCell` stacks pushed and
  popped where Java's `ArrayDeque`s are, iterated innermost first as Java's are -- and `fresh` (a `Cell`, set to 0 by
  the outermost query render, as Java's since the user's ruling). What a scope or a FLATTEN holds is cloned out before
  it is written, so no borrow outlives a write.
- A lambda scope's substitutions (Java's `Map<String, SqlWriter.Piece>`) are data, `Sub`: fixed text, or a list's
  element at a position, its list written where the name is read -- in the scopes of that read, as Java's piece is (a
  list reading an enclosing lambda's parameter is refused there, as Java's).
- The insertion-ordered collections are Java's: the captured names (`LinkedHashSet`), a scope's substitutions and a
  select's FLATTENs and their columns (`LinkedHashMap`: a key met again keeps its place, its value replaced).
- Java's `reduceCollection(writer, rc)` reads the node's own type (`typeOf(rc)`), which the base's hook does not pass:
  Snowflake's expression walk passes it from the node, and the hook (which no caller reaches) recomputes it as the
  node's constructor did.
- A window aggregate's own order compared with the window's (`r.orderBy().equals(win.orderBy())`) is Java's record
  equality.

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- A quantified comparison by IS_DISTINCT_FROM is a `NullPointerException`, `quantified comparison must be an infix
  operator: IS_DISTINCT_FROM` (the base's infix lookup answers no operator; in the arms oracle).
- A list call whose lambda is no lambda (`LIST_TRANSFORM`, `LIST_FILTER`, `LIST_EXISTS`, `LIST_FOR_ALL` over a value, a
  shape no lowering builds) is Java's `ClassCastException`, not a refusal by name; the arms oracle could not hold its
  message (below).
- printf's check reads a stray `%` only in the text after the last directive, and counts every `%` against the
  arguments: a directive other than `%s`, `%d` and `%f` before a real one (`%e %s`) is written as text where the count
  balances, and the argument it would have read is dropped (the arms oracle holds one, `'|%e|'`).
- `structTypeName` spells each field's type before answering `OBJECT`, which names none of them: a struct holding a
  field Snowflake cannot cast (DECIMAL_TEXT) is refused (unit-tested).
- A struct field read of no type of its own takes the type of the source struct's LAST field of that name.
- `dateTrunc` reads `unit(part)` before its switch: NANOSECOND, DAY_OF_YEAR and ISO_DAY_OF_WEEK are refused as `a <part>
  unit has no Snowflake spelling`, never by `dateTrunc`'s own wall (in the arms oracle).
- The package's `PivotAsGroupBy` is unused: `passes()` names `PivotAsGroupBy`, which is Snowflake's own nested class;
  a pivot of an aggregate of no argument reaches the writer, whose refusal speaks of a dynamic pivot or several keys
  (`... emulates a static one; this one has 1 pivot columns`).

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- **A `ClassCastException`'s message**, as Trino's, Databricks' and ClickHouse's: Java's class (`CLASS_CAST` at the
  seam) and its message less the JVM's class-loader clause, `class com.legend.sql.SqlExpr$IntLit cannot be cast to
  class com.legend.sql.SqlExpr$Lambda` (`src/snowflake/tests.rs`).
- **The fresh names of a DML render through the seam.** Java's `fresh` is started over only by a query's render
  (`render(SqlQuery)`, `renderStatement(SqlQuery)`), so a DML render on an object that rendered before counts on from
  that render's last name; the seam makes a dialect for each call, so a DML render's names start at 0. Only a row's cell
  whose spelling names a lambda's parameter or state (a Float's text, a list call with a lambda, a map) holds one, and
  the name is the lambda's own: the SQL means the same. One Rust dialect object counts on as Java's
  (`the_outermost_render_starts_the_fresh_names_over`).
- `isNumber`'s `equalsIgnoreCase("NUMBER")` is ASCII case-insensitivity, which is Java's on that word (no other
  character folds to its letters); its `trim` is Java's (every character at or below U+0020).
- The seam refuses `duckdb.*` and `engine.*` on Snowflake: ops no Java method of Snowflake answers.

# MariaDB and MySQL

Step 6f (docs/rust-port/PHASE1.md §4): Java's `MariaDb` and `MySql` (`extends MariaDb`) as one struct, `MariaDb`, its
`mysql` profile MySQL's (`src/mariadb.rs`: the family's hooks, the statement's root and its selects, the markers, the
lateral rows, the selects and sources, the literals and type names, the renderer's hooks; `src/mariadb/functions.rs`:
the `call` table and its helpers, printf both ways, the regular expressions, the lists, the maps and the temporal
helpers; `src/mariadb/json.rs`: how a list, a struct, a map and a Variant hold a value as JSON text, the list
operations over `JSON_TABLE`, the casts and texts of a value, a double's text laid out as DuckDB's, the folds and walks
as recursive CTEs; `src/mariadb/aggregates.rs`: the base's hooks, the aggregates and windows, the DDL and the wire),
and the two passes only this family installs, `WindowAggregatesAsCorrelated` (both) and `WindowsComputedBelow`
(MySQL), in `src/mariadb/passes_family.rs`.

## The numbers

**MariaDb 2,634 of 2,634 and MySql 2,634 of 2,634 distinct inputs identical (100 %)**; the floors
(`tests/mariadb-floor.txt`, `tests/mysql-floor.txt`) are 2,634 each. The oracles hold 2,655 lines of each (2,599 of
`mir/dialect-arms.jsonl`, 27 of the dialects dump, 29 of the first; 21 repeat an input, none with two answers). The
SQL, the binds and the regions are compared exactly: 24 statements of each bind a parameter or write a region and
carry Java's record text. All of Java's refusals are reproduced, class and message -- MariaDb's 394 (265
`DialectCapability`, 125 `IllegalStateException`, 3 `IndexOutOfBoundsException`, one `NullPointerException`), MySql's
383 (252, 127, 3 and one) -- and Rust refuses nothing Java rendered. **The first measurement of each was already
100 %.**

| op | MariaDb identical | MySql identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|---:|
| `ddl.render` | 48 | 48 | 0 | 0 | 0 |
| `dml.render` | 30 | 30 | 0 | 0 | 0 |
| `dml.renderStatement` | 30 | 30 | 0 | 0 | 0 |
| `fromEngineText` | 4 | 4 | 0 | 0 | 0 |
| `query.render` | 76 | 76 | 0 | 0 | 0 |
| `query.renderStatement` | 2,446 | 2,446 | 0 | 0 | 0 |

By MIR kind every one is identical, the same for both: `SqlSelect` 2,513, `CreateTable` 39, `InsertValues` 24,
`DeleteAll` 8, `CreateTempTableAs`, `DeleteWhere` and `Update` 6 each, `DropTable` and `SqlUnion` 5 each,
`InsertSelect`, `Merge`, `SqlWith` and `String` (the engine text, every one refused) 4 each, `CreateSchema`,
`DropSchema` and `InsertFromTable` 2 each.

The arms oracle reaches every one of the 181 `SqlFn` arms, every `SqlAgg.Fn` of the exhaustive `reducer`, 59 of
MariaDb's 61 own walls and 53 of MySql's 62, and every pass that changes a query (PHASE1.md, 6a). What it cannot hold
is unit-tested from the Java (`src/mariadb/tests.rs`, 21): `bitOp`'s, `lists`' and `maps`' defaults (their one caller
passes none); the cast type names no cast reaches (`scalarTypeName`'s JSON, TEMPORAL_TEXT, TIME and the DECIMAL_TEXT
wall, `structTypeName`'s wall: MariaDB spells each of its own casts in `castTo`); the non-finite Float wall (a
`FloatLit` holds no NaN); MySQL's seven answers where MariaDB's walls stand behind `!correlatesDerived()` (a fold, a
list reduction, an edit distance and a Jaro-Winkler similarity that read a row, a lateral join to no derived table, a
lateral subquery of no declared column and one whose projections do not match its outputs); every family hook of both
profiles; the literals; the facts, the wire names and the pass lists; a root select's delivered values beside a
nested one's, MySQL's JSON as its text, and the stacks empty after a render; a MODE and a ranked quantile no count
reached; the frame offsets in days; printf both ways; the replacements' group references; and the two passes, shape
by shape. The arms that stay unreached are dead in Java: `extract`'s second switch (YEAR returns first through
`yearOf`, and the nine labels the first switch names) and `scalarOfText`'s BOOLEAN, VARCHAR, TEMPORAL_TEXT and
DECIMAL_TEXT (each answered before that switch).

The seam answers every op of them as a direct call does: 2,634 ops and 76 inline renders of each (MariaDb's 2,108
statements read back from their JSON equal and with Java's record text, 400 refusals; MySql's 2,119 and 389), and
`src/seam/mariadb_tests.rs` (5) holds every op of both to the Java.

## What is ported

- **The dialect**: every one of `MariaDb.java`'s 63 overrides and `MySql.java`'s 28 -- the lexicon (MySql's the
  same), the scalar (`SIGNED`, `DECIMAL(38,0)`, `DATETIME(6)`, `TIME(6)`, `CHAR`; DECIMAL_TEXT refused), list and map
  (`LONGTEXT`) and DDL type tables (`LONGTEXT`, `LONGBLOB`, `DECIMAL(p,s)`; a nanosecond date-time refused), the
  session statements of each, the REPEATABLE READ snapshot, 4,096 result columns, the static pivot, `fromEngineText`
  refused, a Float's literal spelling the dialect's own (its print form expanded), the passes (MySQL's with
  `WindowsComputedBelow` last), the refused star exclusion, as-of clause and PIVOT, every identifier double-quoted (a
  valid double-quoted declaration as it is), `render` and `renderStatement` keeping the statement's labels and its
  root's selects, a union's ordered or limited branch parenthesized, an ordered derived table given the largest LIMIT,
  the selects (a marker's reads over its positions, a MODE counted -- and on MySQL a whole partition's quantile ranked
  -- in a select over its source, the markers in scope and the stars over them spelled, a root select's values
  delivered as its labels say, MySQL's JSON root values as their text, an OFFSET given the largest LIMIT), the sources
  (a marker over `JSON_TABLE` of its longest list, a lateral one joined `CROSS JOIN` or `LEFT JOIN ... ON TRUE`, any
  other lateral derived table on MariaDB its rows as JSON read back by `JSON_TABLE`, on MySQL LATERAL), the VALUES as a
  union of one-row selects, both string literals (MariaDB's backslash runs spelled around `CHAR(92 USING utf8mb4)`,
  MySQL's quote and backslash each its own character), the DATETIME(6) literal, the Float literal's exponent, MySQL's
  HUGEINT literal a DECIMAL, the explicit labels, the NULL placement as a key of its own, the CASE raising in its own
  type, every list operation over `JSON_TABLE` (the JSON element typed, lambda bodies reading a struct parameter's
  fields), membership, the collection reductions, Pure's splitPart, the JSON Variant and every cast through it, the
  whole `call` table with its helpers (the composite equalities by compact JSON, the raise kept in `@legend_raise`, the
  NULL-skipping GREATEST, LEAST and CONCAT, DuckDB's roundings, printf through SFORMAT on MariaDB and written out on
  MySQL, the PCRE patterns, the first-match replace through a lazy prefix on MariaDB and ICU's occurrence on MySQL, the
  maps as JSON objects, the date parts, truncations, intervals, differences, time buckets and formats, the edit
  distance and Jaro-Winkler as recursive walks), the hash of a value's JSON text, banker's ROUND over a DECIMAL, the
  bit operators read back signed, every aggregate (GROUP_CONCAT, the JSON array of a group in MySQL's GROUP_CONCAT form
  where ordered, the grouped quantiles over the sorted values, the JSON or counted MODE, argMax and argMin, the moments
  by their sums), the windows (the native PERCENTILE_CONT and the ranked one, the moments and pairs from window sums, a
  RANGE frame over a date's days), the JSON constructors, the declared placeholders, the JSON kind and TYPEOF names,
  `wireTypeName` and `deliversOwn`.
- **The passes** (`src/mariadb/passes_family.rs`): `WindowAggregatesAsCorrelated` -- a windowed GROUP_CONCAT (the
  aggregates the dialect names: STRING_AGG) as the aggregate of the numbered rows in the row's frame, a correlated
  scalar subquery over the FROM read numbered under its own alias (each call's partition values, arguments, position
  and, for a RANGE frame, rank), its helper columns `__wa<n>c<k>...` numbered per statement -- and MySQL's
  `WindowsComputedBelow`: each window call inside a larger expression computed in a select below (`__wb<n>w<k>`), the
  expression and the ORDER BY written over its column. No other dialect installs either. `CarrierStrategies` (under
  MariaDB's caps: lists not native, FULL OUTER emulated), `StarExceptToColumns`, `SubstringClamp`, the three
  explosion-marker passes, `QualifyToSubselect(true)` and `ConstantKeysAsExpressions()` were ported with the dialects
  before them, and the base's `starsAsSourceColumns` with ClickHouse and BigQuery (step 6c).

## Identity and state

- Java's per-render state is the dialect object's own: `roots` and `rootSelects` (pushed by `render` and
  `renderStatement` -- and so by `renderInline` -- with the query's outputs before the passes and an empty map, popped
  after), `laterals` (each select's markers in scope, innermost last; a column's read looks from the innermost out, as
  Java's `ArrayDeque` iterates), `modeCounts` (each select's counted MODEs and ranked quantiles) and `asText` --
  `RefCell` stacks and a list, pushed and popped where Java's are, so nothing outlives a render and a dialect made per
  call is exact.
- `rootSelects` and `asText` are identity maps in Java (`IdentityHashMap`). Here a root select is its address in the
  statement being written: the first `query` call of a render records the addresses of the root's selects (the root, a
  union's branches, a WITH's body, as Java's `selectsOf`), stable while the statement is borrowed, and `select` asks
  for its own. A select Java's `put` makes a root in another's stead is one by being made from one: a marker's reads
  (`over`) carry the mark while they are written, a counted MODE's select its source select's -- and a select whose
  stars over a marker are spelled (a new object, so never a root in Java) is delivered as it is. A root value written
  as its text is the projection's own node in the select about to be written, forgotten once that select is written
  (Java's `remove` on the first write; a value Java never wrote stays in its set and matches no other node).
- `modeCounts` is keyed by Java's record equality: a grouped MODE by its reducer, a windowed one by its window's
  function, partition, order and frame (its type fact is its function's). The insertion-ordered maps are Java's
  (`LinkedHashMap`: a key met again keeps its place, its value replaced), `delivered`'s moved names among them.
- The passes number their helper columns per statement (`rewriteRoot` sets the count to 0), as Java's `next`.

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- A collection's CORR, COVAR_SAMP or COVAR_POP over a list of structs is an `IndexOutOfBoundsException`, `Index 1 out
  of bounds for length 1`: the list's reduction is one reducer over the element alone, and `moments` reads its second
  argument (3 lines of each in the arms oracle).
- A quantified comparison by IS_DISTINCT_FROM is a `NullPointerException`, `quantified comparison must be an infix
  operator: IS_DISTINCT_FROM` (the base's infix lookup answers no operator; in the arms oracle).
- `passes()` installs `new ConstantKeysAsExpressions()`, Postgres's: a NULL ORDER BY key or an untyped constant key
  is refused as `... reached Postgres, ...` (unit-tested).
- `fromEngineText` and `typeofName` name MariaDB on MySQL too (their texts are literals, not `product()`).
- `modesCounted` asks the select's FROM for its alias before its own check: a MODE over a join is
  `IllegalStateException`, `a nested join has no single alias — resolve per side`, where `a MODE over a Join reached
  MariaDB` was meant (in the arms oracle).
- `delivered` drops its casts when no changed projection has an output name (it answers the select as it came), and
  its new projection takes the output name as its alias.
- A MODE or a whole partition's ranked quantile written outside the projections, HAVING and QUALIFY (an ORDER BY's)
  was never counted: `IllegalStateException`, `a MODE reached MariaDB's writer uncounted: modesCounted did not run`
  (unit-tested).

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- **A node a pass shares.** The identity of a root select and of a root value is its address (above): Java would take
  one object a pass placed both at the root and elsewhere for a root at both places. No pass of this dialect shares a
  root select or a root value that way (each rebuilds what it moves), and no oracle line holds one.
- The frame unit's and a sized DDL kind's `toUpperCase(Locale.ROOT)` are Rust's `to_uppercase`, as Trino's and
  BigQuery's.
- A regexp_replace option that is a lone surrogate is named in its refusal as U+FFFD (a Rust string holds no lone
  surrogate); every other option character as Java's.
- The seam refuses `duckdb.*` and `engine.*` on MariaDb and MySql: ops no Java method of either answers.

# MongoDB

Step 6g (docs/rust-port/PHASE1.md §4): Java's `MongoDb` with its pipeline writer `MongoDbPipeline` and its JSON writer
`MongoJson` -- the one target whose text is no SQL but an `aggregate` command, a pipeline in MongoDB's Extended JSON
(docs/MONGODB_PLAN_2026_10_16.md). `src/mongodb.rs` is the dialect (its hooks, the expression writer, a column
reference's spelling in each pipeline scope, the per-key column, the parameter's marker document, the DDL and DML
commands, the facts); `src/mongodb/pipeline.rs` the stages (a select's sources, `$lookup` subqueries and joins, the
`$group` and its markers, the `$setWindowFields` stages, the sort carries, the `$replaceWith` projection, `$unwind`);
`src/mongodb/functions.rs` the `call` table and its helpers; `src/mongodb/aggregates.rs` the accumulators, the pushed
route reduced at the read, the window outputs; `src/mongodb/texts.rs` the casts and the long compositions (a number's
text as Pure spells it, a value's JSON text by its kind at run time, the string distances, printf, a date's text);
`src/mongodb/json.rs` `MongoJson`; `src/mongodb/java_text.rs` the records' `toString` that the lowering-bug refusals
embed (an as-of join's match, a pivot value that is no literal, a list operator's argument that is no lambda).

## The numbers

**MongoDb 2,606 of 2,606 distinct inputs identical (100 %)**; the floor (`tests/mongodb-floor.txt`) is 2,606. The
oracles hold 2,613 lines (2,598 of `mir/dialect-arms.jsonl`, 8 of the dialects dump, 7 of the first; 7 repeat an input,
none with two answers). The text, the binds and the regions are compared exactly: 29 statements bind a parameter (the
marker document `{"$legendParam": "?"}`, a per-key region's key cell among them) or write a region and carry Java's
record text. All of Java's 408 refusals are reproduced, class and message (274 `DialectCapability`, 133
`IllegalStateException`, one `IndexOutOfBoundsException`), and Rust refuses nothing Java rendered. **The first
measurement was already 100 %.**

| op | identical | different | refused (Java rendered) | accepted (Java refused) |
|---|---:|---:|---:|---:|
| `ddl.render` | 43 | 0 | 0 | 0 |
| `dml.render` | 22 | 0 | 0 | 0 |
| `dml.renderStatement` | 22 | 0 | 0 | 0 |
| `fromEngineText` | 4 | 0 | 0 | 0 |
| `query.render` | 67 | 0 | 0 | 0 |
| `query.renderStatement` | 2,448 | 0 | 0 | 0 |

By MIR kind every one is identical: `SqlSelect` 2,506, `CreateTable` 36, `InsertValues` 18, `DeleteAll` 8, `SqlUnion`
5, `CreateTempTableAs`, `DeleteWhere`, `SqlWith`, `String` (the engine text, every one refused) and `Update` 4 each,
`DropTable` 3, `CreateSchema`, `DropSchema`, `InsertFromTable`, `InsertSelect` and `Merge` 2 each.

The arms oracle reaches 179 of the 181 `SqlFn` arms, 79 of the 80 `SqlAgg.Fn` labels, 74 of MongoDb's 80 own walls and
148 of its 158 pattern labels (PHASE1.md, 6a). What it cannot hold is unit-tested from the Java (`src/mongodb/tests.rs`,
16): FLOAT_CANON and FLOAT_PRINT (expanded before every pass: the base's portable compositions, written here), the
`Tagged` and `TaggedList` arms having no MirJson (no lite_sql variant) until the seam's form of 2026-11-30 (now held by
the tagged helper's arms); `reduceArray`'s COUNT (`arrayReduction` answers
`$size` first); `scalarTypeName`'s BOOLEAN, TIMESTAMPTZ, JSON and DECIMAL_TEXT (`variantAwareCast` takes each first);
`structTypeName`'s wall; `ddlType`'s 21 labels and its walls (its `render(SqlDdl)` writes no column type); the
nested-query wall (the pipeline writes every query itself) and the flat-join wall (`join` refuses a joined right side
first); the helpers' defaults their one caller never passes (`bitOp`'s, `listCall`'s, `jsonText`'s, `accumulator`'s,
`emptyInput`'s); the window over a grouped aggregate the arms oracle dropped (below); the JSON writer's variable names,
field keys, strings, one-argument operators and BSON dates; the insert's values; the records' text; and the per-render
state. The pattern labels that stay unreached are dead in Java: `timeBucket`'s month-count default (only YEAR, QUARTER
and MONTH reach it), `strftime`'s composed-part default (only a composed part reaches it) and the pipeline's two
subquery defaults (its marker list holds subqueries alone).

The seam answers every op of them as a direct call does: 2,606 ops and 67 inline renders (2,102 statements read back
from their JSON equal and with Java's record text, 416 refusals), and `src/seam/mongodb_tests.rs` (5) holds every op to
the Java.

## What is ported

- **The dialect**: every one of `MongoDb.java`'s 50 overrides -- the lexicon (no quoting: every name a JSON string),
  `CarrierStrategies` alone among its passes (lists native, so it changes no query: `PHASE1.md`, 6a), a stored
  objectId (a plain `OTHER`) read as `{"$toString": ...}`, `fromEngineText` refused, the whole expression writer (a
  string literal `$literal`, the numbers `$numberLong`, `$numberDouble` and `$numberDecimal`, a date or date-time a
  BSON `$date` to the millisecond, a plan parameter the marker document, a key cell the marker in its region, a column
  reference by its scope: an aggregate's, subquery's or window's marker its registered read, a group key `_id`, a lambda
  parameter its variable, a lookup's outer alias its `let` variable, its flat alias the bare field, a per-key column
  `"$alias._pk<n>_name"`), the struct and the JSON object as documents, a CASE as `$switch`, a fold as `$reduce`, every
  cast (`$convert` to the BSON type, a decimal rounded to its scale, a zoned date-time parsed from its padded text, a
  Variant the value itself or its JSON text written at run time, a date's text, a number's text as Pure spells it, a
  boolean's text read by its word), membership (a list parameter bound whole), the collection reductions, every arm of
  `call` (the null guard of D7 over `$let`-bound operands, the literal operands of raising operators read through the
  row, the regular expressions, the string distances as folds, printf, the date parts, truncations, intervals,
  differences, buckets and formats, the list operators over BSON arrays and their index lambdas, the maps as
  documents, the raise a conversion that cannot succeed), every aggregate (the native accumulators, SUM's count of
  values beside it, the pushed route sorted by its keys' null flags, made distinct, reduced at the read), the type
  names, the JSON kind and TYPEOF names, the DDL commands (`create`, `drop`) and the DML (`insert` of literal values,
  `delete` of every document), the store writes refused, the facts (not relational, no temporary tables, no keys
  snapshot, no column limit).
- **The pipeline**: the command over its base collection (or the database), a union's `$unionWith` branches, the
  select clause by clause (its sources wrapped under their aliases, its subqueries as `$lookup`s into marker fields,
  the WHERE as `$match`, the `$group` with its accumulators and SQL's one row over no input, the HAVING, the
  `$setWindowFields` stages grouped by window and need, the QUALIFY, the sort carries and their null flags, the
  `$replaceWith` projection with its stars merged and its per-key run, DISTINCT as a `$group` by the whole row, the
  `$sort`, `$skip` and `$limit`), the scan with each declared column `$ifNull`'d, the literal rows as `$documents`, a
  subselect wrapped by `$replaceWith`, a static pivot as two groups and a projection, the joins as `$lookup` and
  `$unwind` (a right join looked up from the right, a full join's unmatched right rows appended, an as-of join's
  nearest row by its match's right column), the exploded lists `$unwind`'d or zipped.
- **The JSON writer** (`MongoJson`): a JSON string's escapes, a field name's refusal (empty, `$`-led, holding a dot or
  a NUL), a path, a `$let` variable (each UTF-16 unit an ASCII letter or digit kept, any other `_`), the operators
  over arguments and pieces, the null guard, a BSON date literal from an ISO text (its fraction to three digits, finer
  digits refused unless zeros, `Z` added unless an offset ends it -- read as Java's `matches` reads it: no line
  terminator before it).

## Identity and state

- Java's per-render state is the dialect object's own: `scopes` (each pipeline level -- the lookup's variable aliases,
  the flat alias, the reads its stages registered, the select's sole alias) and `lambdaVariables`, two `RefCell`
  stacks, reset by every query render as Java's `query` resets them, a lookup's level popped and a lambda's variables
  unbound even when what they wrap is refused (Java's `finally`). So nothing outlives a render, and a dialect made per
  call is exact; a DDL or DML render reads neither.
- Java's `SqlWriter.Piece` is a closure handed the dialect when it is written (`Pc`). A read a stage registers (an
  aggregate's, a subquery's, a window's) owns what it writes -- the reducer, the window's argument -- so it outlives the
  stage that made it, as Java's lambda does, and is written where the clause reads its marker, its parameters bound
  there.
- Java's `e == p.expr()` (a projection kept when the walk handed its expression back) is the walk's `None`
  (`carrier::map_children`'s identity rule): a projection is rebuilt, its output name kept as its alias, exactly where
  Java rebuilds it. The group's aggregates, the window calls and a pivot column are found by Java's record equality
  (`indexOf`).

## Java's behavior reproduced that looks like a bug

Each is Java's text or refusal as it is, reproduced; none is fixed here.

- A source of no fields writes invalid JSON: `{"$project": {"_id": 0"t0": {}}}`, the `_id` exclusion's comma written
  only before a field (4 lines of the arms oracle; unit-tested).
- A window NTH_VALUE of one argument is an `IndexOutOfBoundsException`, `Index 1 out of bounds for length 1`: the
  window's `$push` is written, then its nth argument read (in the arms oracle).
- `render(SqlDml)` and `renderStatement(SqlDml)` refuse a store write in two wordings: the first MongoDb's own (`an
  insert of a query's rows reached MongoDb: a store write is not shaped on MongoDb`), the second the base's hook,
  which MongoDb does not override (`an INSERT of a query's rows on MongoDb: no spelling measured on its database ...`)
  (both in the arms oracle).
- A group field's and a per-key column's name are written between quotes unescaped (`"__agg0_pk"`, `"$alias._pk"`):
  `MongoJson.key` refuses a `$`, a dot and a NUL, not a quote or a backslash, so a name holding one would write
  invalid JSON (no oracle line holds one).

## What Java does that this does not reproduce exactly

None of these reaches the oracles.

- **A window over a grouped aggregate** (`SUM(SUM(n)) OVER ()` in a grouped select, a shape lowering does build) is
  Java's `ClassCastException`: the group's rewrite replaces the window's reducer by its marker column, which no window
  function is. Its message names the JVM's class loader, so the arms oracle dropped it; it is refused here with Java's
  class (`CLASS_CAST` at the seam) and Java's message less the class-loader clause, `class
  com.legend.sql.SqlExpr$Column cannot be cast to class com.legend.sql.SqlAgg`, as the earlier ports' (unit-tested).
- The records' text a lowering-bug refusal embeds is written component for component as Java's record `toString`; a
  table's stored types (a Java `Map`) inside a subquery's records are written in their stored order, where Java's map
  writes its own (no oracle line holds a subquery in such a refusal).
- The frame unit's `toUpperCase(Locale.ROOT)` is Rust's `to_uppercase`, as Trino's.
- The seam refuses `duckdb.*` and `engine.*` on MongoDb: ops no Java method of it answers.

# Typing

Over the oracles, every distinct statement (every dialect's, the ten dialects' of the dialects dump, the eight
dialects' of the arms oracle and the engine-text ops' queries included: one tree, counted once): **4,057,096 facts of
36,890 statements, 0 different** (4,045,363 of 34,069 before the arms oracle was read, step 6b; the same with
ClickHouse and BigQuery ported, step 6c, with Snowflake, step 6e, with MariaDB and MySQL, step 6f, and with MongoDB,
step 6g: the oracles are unchanged).

# Tests

- `src/pass_tests.rs`: each pass's rewrite over a hand-built tree from its Java class's logic, with the identity cases
  (an untouched tree `Same`, a clamp's parent rebuilt with its fact recomputed and its untouched sibling not, the
  rebuilt `Lambda` and `ArrayLit` facts), refusals in Java's words, and the typing rules' own receipts (the decimal
  literal and arithmetic matrix, CASE and reducer nullability, the one-row proof, pad neutralization, `HashMap` order).
- `src/scan_order.rs` (9 tests): a positional cap over a join of scans keyed by each scan's `rowid` (one firing), a
  joined subselect adding no key, a user sort, a GROUP BY, DISTINCT, an aggregate, a single table or a frame name left
  alone with no firing, a cap wrapper ordering its inner, an order-sensitive `STRING_AGG` keyed over a scan, over a
  sorted frame (`__agg_ord0`, `__agg_key0`, their slots reconciled) and over a UNION ALL frame (`__agg_leg`,
  `__agg_legord`), a frame CTE threading its ordinals only when a reader needs order, and DuckDB's pipeline with
  `engine_scan_order` writing `ORDER BY t0.rowid NULLS LAST, t1.rowid NULLS LAST`.
- `src/carrier/tests.rs` (28 tests) and `src/json.rs` (4): `CarrierStrategies` under DuckDB's caps handing back the
  very input at every hook, and under H2's every rule -- the FULL OUTER emulation, each explode placement, ASOF, the
  static PIVOT as GROUP BY, the literal folds (a literal `LIST_SUM` cast to HUGEINT; a literal `LIST_PRODUCT` written
  `CAST(... AS DOUBLE)` because its leading `1.0` is a DECIMAL(2,1), as Java's), the collect fusions, the JSON literal
  navigation, membership -- each rewritten tree rendered without passes and held to the Java's logic; and Java's JSON
  reading and canonical text.
- `src/seam/tests.rs` (18 tests), `src/host_ops.rs` (6), `src/catalog_model.rs` (3), `src/wire_names.rs` (1): every op
  of the seam through `dispatch`, each answer held to the Java's logic -- the facts, the renders, `sessionTable`, the
  names, `raw` and the engine text, the wire names, the script, every catalog decision and refusal, the catalog
  question's text, the copy's select list, each host operation's statements and the browser reader's every refusal,
  `SqlDialect`'s defaults (on a dialect that overrides none), the records' JSON forms read back through their
  constructors, the refusal kinds, and a MIR exactly at MirJson's depth limit.
- `src/h2/tests.rs` (25 tests): H2's and H2Modern's hooks on hand-built nodes, from their Java -- the alias, reference
  and table-name rules and the refusals of an origin-less or per-key reference, the lexicon, every own spelling of
  `call` and its refusals by name, a boolean compared with text, the format template's concatenation and its three
  refusals, `split_part` (which the oracles hold none of) and `regexp_extract`, Pure's splitPart, `translate`, the
  aggregates (MIN for `first()` and its refusals naming the type, the WITHIN GROUP percentiles, the JSON list, the
  ordered NULL placement), banker's ROUND, the JSON carrier, the JSON-parsing and boolean-text casts, H2Modern's
  navigation and its navigation cast, the frame intervals (a week as 7 days), the date format, the placeholders and
  declared placeholders, a projection labelled from its declared output, the DDL types, the staged temporary table, the catalog
  grid, and the pass list.
- `src/h2_passes/tests.rs` (9 tests): `QualifyToSubselect`'s wrap; `ConstantLateralsAsRows` over scalar elements, a NULL
  list (`WHERE FALSE`), struct elements read by field, and each case it leaves as it came; `LateralExplodeToUnion`'s
  keyed union, its null-dropping singleton and CROSS lateral, what it leaves alone, and its refusal of a list of no
  element type; `AggregatesDeliverDouble` (a windowed AVG not cast); `SourceSpelling`'s re-stamp and what it keeps.
- `src/seam/h2_tests.rs` (9 tests): every op of the seam for H2 and H2Modern (§3a of `SEAM.md`): the facts, `forServer`
  and a spec's `server`, the renders and a declared placeholder's JSON, the DDL and a session table, the names, the engine text,
  the interface's defaults, `failingStatement`, the catalog and host refusals naming the dialect, and the DuckDB-only
  ops refused.
- `src/engine_style/tests.rs` (15 tests): the engine-text dialects' hooks on hand-built nodes, from their Java -- the
  alias plan (a self-join, a joined subselect numbered pre-order, a view frame, the DISTINCT root frame, an exists-key
  frame's bare keys, a plan variable, a correlated EXISTS), `renderedAlias` after a render and after `renderAsAliased`,
  the TDS join's wrap and its select list, a union's and a WITH's, the literals and references (`quoteIdentifiers`, the
  zone-shifted constants), every plan-parameter template, the enum selector and the optional parameter's null-safe
  equality (H2's and DB2's), the boolean text and every IN form, the date-difference and decode folds, H2's, DB2's and
  Composite's function spellings and their refusals (DB2's truncations and intervals the oracles hold none of), the
  list calls and joinStrings, the aggregates and windows, the clauses (top, fetch, the group keys, DB2's WHERE wrap),
  the casts, the DDL and the seed rows, and Java's bugs listed above.
- `src/java_time.rs` (6 tests) and `src/decode_shapes.rs` (1): `LocalDateTime`'s strict reading and its `toString`,
  the embedded tzdb's versions and counts, `ZoneId.of` with `SHORT_IDS` over every ID form (each measured on JDK 25),
  New York's gap and overlap and its last rules in 2500, Lord Howe's half hour, Dublin's rearguard summer, the shifts
  (Panama's local mean time, Arizona's 1967 summer), and the decode chain's branches and one source.
- `src/seam/engine_tests.rs` (6 tests): every op of the seam for the three (§3b of `SEAM.md`): the spec's
  configuration and its refusals, the facts, the renders and the refused statement, the DDL, seed rows and a session
  table, the names, the raw text and the interface's defaults naming each dialect, and the five engine ops (a null
  select list, a refused RAW splice, `renderedAlias` with and without the rendered query), refused on every other
  dialect.
- `src/postgres/tests.rs` (22 tests): Postgres's hooks on hand-built nodes, from its Java and the texts core's own
  Postgres tests pin -- the identifier rules (every name the query writes quoted, a store's bare name folded, a
  reserved or non-word name delimited, the stored table, the catalog name a bare declaration reaches), the references
  by origin and the refused row order and star exclusion, the NUL refusal, the kept fraction (S181) and the declared placeholder,
  the typed list literal, the list calls the oracles hold none of and the empty collection, the scalar calls they hold
  none of, every wall and refusal by name, printf unrolled, the RE2 flags as ARE options, the exact remainder and the
  roundings, every aggregate and its shape refusals, the windowed Float cast and the ordered-set refusal, the frame
  units and their overflow, every cast branch (`NullVariantCastTest`'s typed NULL), the jsonb navigation and the
  struct read, the typed projections, the constant ORDER BY key (`PostgresDialectTest`), the DDL and the staged table
  (`TempTableAsTest`), the type tables and the date format, the stored reads (`StoredReadsTest`), `fromEngineText`,
  the catalog decisions (`PostgresCatalogTest`'s probe), the interface's answers, and the pass list.
- `src/shared_passes/tests.rs` (7 tests): `StarExceptToColumns`' spelled star and its identity;
  `WholePartitionOrderedSets`' correlated copy (the filter remapped, the partition matched null-safely), what it
  leaves alone, a nested ordered set one level down; `StringCountsAsInt`'s casts and what it leaves; the
  `AggregatesDeliverDouble` cast; `QualifyToSubselect` by outputs (a hidden window column, a star when nothing is
  hidden, the DISTINCT and subquery refusals) and its plain form; `RootNumericTypes`' casts, the unbounded Decimal, the
  DISTINCT sort key, a union's branches.
- `src/seam/postgres_tests.rs` (7 tests): every op of the seam for Postgres (§3c of `SEAM.md`): the facts and
  `forServer`, the renders and a declared date-time's placeholder, the DDL, the DML and a session table, the names and the
  engine text, the interface's answers and refusals naming Postgres, the catalog decisions, the host operations (a
  query counted, everything else refused by name), and `readsStored` and `tableName` for every dialect.
- `src/sqlite/tests.rs` (7 tests), `src/sqlite/functions.rs` (1), `src/sqlite/regex.rs` (6) and `src/sqlite/digests.rs`
  (1): SQLite's hooks where the oracles cannot reach them -- a non-finite Float literal (no Java FloatLit holds one), the
  state of one dialect object (the fresh names started over at each query render, a DML render counting on, the state
  popped on a refusal), a root select known by its content, the pass list, the DDL's storage classes, a lambda's struct
  parameter read as JSON; printf's conversions as Java's regular expression finds them; the regular expressions' tables
  (a literal, a search's any-prefix state, classes and case folds, bounded and lazy repetitions, the multi-line anchors,
  a find's tracked groups) and every refusal by name, `Integer.parseInt`'s and the unterminated named group's among
  them; the digests' constants and padding.
- `src/explosion_markers/tests.rs` (5 tests), `src/common_subexpressions/tests.rs` (9): the markers' predicates and
  exploded reads, each pass's rewrite and every case it leaves as it came (`Rw::Same`), `__unnest<n>` counted by the
  pass object; a repeated 40-node subtree bound once, the largest first then within it, a lambda's body within itself
  and never above it, a raise, a fresh value and an aggregate's projection left in place, the walks' and subqueries'
  weights, a bind of its own shape movable, equal selects sharing one rewrite, and Rust's tie order.
- `src/seam/sqlite_tests.rs` (7 tests): every op of the seam for SQLite (§3d of `SEAM.md`): the facts and `forServer`, the
  renders and a declared date's TEXT placeholder, the DDL and DML and a session table, the names and `tableName`, the engine text
  refused, the wire names and `deliversOwn`, the interface's defaults and refusals naming SQLite, the host operations
  refused, `readsStored`, and the DuckDB and engine-text ops refused.
- `src/trino/tests.rs` (7 tests): Trino's hooks where the oracles cannot reach them -- `listCall`'s LIST_REVERSE,
  RANGE_FN, REPEAT_VALUE and default arms, `bitOp`'s default, a list lambda that is no lambda (Java's
  `ClassCastException`) and the index lambda over `zip_with`, the frame intervals (a week as its days, the overflow,
  the refusal), a replacement's groups (`\1` to `$1`, an Arabic-Indic digit, a fullwidth nine raised to 10), the
  literals (BIGINT, the plain and the extreme Float, a decimal past 38 digits, a big integer, the timestamp's space),
  the identifier rule and the type names, and the pass list.
- `src/databricks/tests.rs` (9 tests): Databricks' hooks where the oracles cannot reach them -- `listCall`'s and
  `bitOp`'s unreached arms, the two `ClassCastException`s (a list lambda that is no lambda, a pivot of AVG) and a
  native pivot, several unnests as one `inline(arrays_zip(...))` (a HAVING dropped, a WHERE refused), the session's
  temporary view (with rows, without, not temporary, a bound parameter), the frame
  intervals and a RANGE offset in its key's type, a ranking window ordered by 1, the 1-based index, the string
  literal's escapes and NUL, the identifiers, the quoted split (`Pattern.quote`, a delimiter's `\E`), a non-ASCII
  group digit, the scalar walls and the pass list.
- `src/shared_passes/tests.rs` (2 more): `PivotAsGroupBy`'s grouped CASE aggregation, the pivots it leaves as they came,
  an integer value's column, a value of no text and an aggregate of no argument refused; `AsOfAsPick`'s pick by MAX and
  by MIN, any other join left as it came, the refusals of no inequality and of a select that filters or windows.
- `src/seam/trino_tests.rs` (7 tests) and `src/seam/databricks_tests.rs` (5): every op of the seam for Trino and
  Databricks (§3e and §3f of `SEAM.md`): the facts and `forServer`, the renders (OFFSET before LIMIT, the literals),
  the DDL and DML, the session table (refused on Trino, a temporary view on Databricks), the names and `tableName`, the
  engine text refused, the wire names and `deliversOwn`, the interface's defaults and refusals naming each, the host
  operations refused, `readsStored`, and the DuckDB and engine-text ops refused.
- `src/clickhouse/tests.rs` (10 tests): ClickHouse's hooks where the oracles cannot reach them -- `listCall`'s
  LIST_REVERSE, RANGE_FN, REPEAT_VALUE and default arms, `bitOp`'s and `temporal`'s defaults, `outsideDates`' units and
  `jodaText`'s millisecond fields, the descending key of no type, a list lambda that is no lambda (Java's
  `ClassCastException`, for all four list calls) and the index lambda over `arrayEnumerate`, the literals (the escapes
  and NUL, the dates in and out of range, `Integer.parseInt`'s overflow, the timestamp's six digits, the exact Decimal,
  the extreme Float and NaN, a decimal past 76 digits, an Int128), the identifier rule and the type names, the root's
  SETTINGS (a second render and an inline one), the wire names, the pass list, and `OuterJoinResidualsAsMatches`'
  matches numbered from 0 at each render and its refusal of a nested right side, and a FROM-less subquery's refused alias.
- `src/bigquery/tests.rs` (9 tests): BigQuery's hooks where the oracles cannot reach them -- the NULL list of unknown
  element type and the bottom-typed empty list, `maps`' and `bitOp`'s defaults and the arithmetic right shift,
  `FoldsAsRecursiveCtes` (a closed fold hoisted, a fold that reads its row left, a fold over the NULL list its init),
  `onlyGroup`, `shiftGroups` (a non-ASCII digit's number), FORMAT's conversions, the literals and identifiers, a RANGE
  frame over a date's days with its NULLs moved, an offset over the key refused and its overflow, a ROWS frame's keys,
  the declared placeholders, the wire names, `deliversOwn`, the column limit, TYPEOF refused, the pass list, a MODE over a FROM-less
  select (Dual's refusal) and an inline subquery's NULL typed by the root's label.
- `src/seam/clickhouse_tests.rs` (5 tests) and `src/seam/bigquery_tests.rs` (5): every op of the seam for ClickHouse and
  BigQuery (§3g and §3h of `SEAM.md`): the facts and `forServer`, the renders (the SETTINGS clause; an OFFSET without a
  LIMIT), the DDL and DML (a key NOT ENFORCED, a DELETE's WHERE TRUE), the session table (the default's two statements,
  refused when not temporary), the names and `tableName`, the engine text refused, the wire names and `deliversOwn`, the
  interface's defaults and refusals naming each, the host operations refused, `readsStored`, and the DuckDB and
  engine-text ops refused.
- `src/snowflake/tests.rs` (12 tests): Snowflake's hooks where the oracles cannot reach them -- `list`'s and `bitOp`'s
  defaults, a list lambda that is no lambda (Java's `ClassCastException`, for all four list calls), the index lambda
  over the positions and a lambda of three parameters refused, a captured name carried through a REDUCE and an
  enclosing lambda's parameter refused, `dateTrunc`'s three parts refused by `unit`, Snowflake's own
  `PivotAsGroupBy` (an aggregate of no argument left for the writer, an unnamed value in Snowflake's words), the
  fresh names started over by each outermost query render (`render`, `renderStatement`, `renderInline`) and counted
  on by a DML render, printf (a zero-padded width, a precision, `%%`, a blank-padded width, the stray directive
  refused or taken as text, `Integer.parseInt`'s overflow), the regular expressions (flags as parameters, a
  non-capturing group, a lazy quantifier and a lookaround refused, the text before a match or a group, the
  replacement's options), the literals and identifiers (the trailing-zero scales, the escapes and NUL, the six
  digits, a quote-bearing name), the declared placeholders, the DDL types, a struct's fields spelled first, the date format, a
  raise in each slot (a tagged one refused), the wire names, `deliversOwn`, the facts and the pass list.
- `src/seam/snowflake_tests.rs` (5 tests): every op of the seam for Snowflake (§3i of `SEAM.md`): the facts (its
  session statement), `forServer` and a configured spec refused, the renders (`LIMIT NULL OFFSET n`), the DDL and
  DML, the session table (the default's two statements), the names, `raw` and the engine text refused, the wire
  names and `deliversOwn`, the interface's defaults and refusals naming Snowflake, the host operations refused,
  `readsStored`, and the DuckDB and engine-text ops refused.
- `src/mariadb/tests.rs` (21 tests): MariaDB's and MySQL's hooks where the oracles cannot reach them -- `bitOp`'s,
  `lists`' and `maps`' defaults, the cast type names no cast reaches and the STRUCT wall, a Float literal's exponent
  and the non-finite wall, MySQL's seven answers behind MariaDB's `!correlatesDerived()` walls (a fold, a reduction, an
  edit distance and a similarity reading a row; a lateral join to a table, a lateral subquery of no declared column and
  one whose projections miss its outputs), every family hook of both profiles, the literals and identifiers, the facts,
  the wire names and the declared placeholders, the pass lists, a root select's labels delivered (a Float a DOUBLE, MySQL's list
  as text) where a nested select's are not and the stacks empty after a render, a MODE and a ranked quantile no count
  reached, `ConstantKeysAsExpressions` naming Postgres, the RANGE frame's day offsets, `extract` and `dateTrunc`'s
  refused parts and MySQL's YEAR cast, printf both ways, the replacements' group references (PCRE's shifted, ICU's
  `$n`), and the two passes: `WindowAggregatesAsCorrelated` over a ROWS frame and an ordered window's default RANGE
  frame, the shapes it leaves as they came, its helper columns deduplicated and numbered per statement;
  `WindowsComputedBelow` computing a window inside an expression below, its ORDER BY substituted, a bare window left.
- `src/seam/mariadb_tests.rs` (5 tests): every op of the seam for MariaDb and MySql (§3j and §3k of `SEAM.md`): the
  facts (each one's session statements), `forServer` and a configured spec refused, the renders (the quote each way, an
  OFFSET's largest LIMIT), the DDL (its types, a nanosecond date-time refused) and DML, the session table, the names,
  `raw` and the engine text refused (naming MariaDB on both), the wire names and `deliversOwn`, the interface's
  defaults and refusals naming each dialect, the host operations refused, `readsStored`, and the DuckDB and engine-text
  ops refused.
- `src/mongodb/tests.rs` (16 tests): MongoDB's hooks from its Java where the oracles cannot reach -- `bitOp`'s,
  `listCall`'s, `jsonText`'s, `accumulator`'s and `emptyInput`'s defaults and a group field's name refused, every
  scalar type name (BOOLEAN read by its word in the cast), `structTypeName`'s wall, `ddlType`'s every column type and
  wall with a TIME column's table created whole, the nested-query and flat-join walls, `reduceArray`'s COUNT, the Float
  forms as the base's compositions, the window over a grouped aggregate (Java's `ClassCastException`), the NTH_VALUE of
  one argument, the source of no fields, the insert's values and refusals, BSON dates, variable names, keys, strings
  and one-argument operators, the records' text, a marker with no read and an empty scope, a dialect reused after a
  refusal inside a lookup answering as a fresh one, the facts and the pass list, the stored objectId's read.
- `src/seam/mongodb_tests.rs` (5 tests): every op of the seam for MongoDb (§3l of `SEAM.md`): the facts, `forServer`
  and a configured spec refused, the renders (the aggregate command, a plan parameter's marker document and its bind, a
  statement with a bind refused as text), the DDL and DML commands, a schema refused, the session table (a temporary
  one refused), the names, `raw` and the engine text refused, the wire names and `deliversOwn`, the interface's
  defaults and refusals naming MongoDb, the host operations refused, `readsStored`, and the DuckDB and engine-text ops
  refused.
- `tests/dialect_differential.rs`: the differentials above, one per dialect, the typing test, and the seam's, one per
  dialect: every op of the dialect's inputs (and each `query.render` asked inline, and for an engine-text dialect each
  of its aliases after the render) answered through `dispatch` exactly as a direct call answers it, each statement read
  back from its JSON equal to the direct one with Java's record text -- DuckDB's 16,154 ops and 1,023 inline renders
  (13,011 statements, 10 refusals), H2's 21,847 and 1,813 (14,962 statements, 1,103 refusals), H2Modern's 394 and 17
  (352 statements, 20 refusals), EngineStyleH2's 2,105, 1,638 and 5,104 aliases (7 statements, 26 refusals),
  EngineStyleDB2's 56, 42 and 43 (20 refusals), EngineStyleComposite's 24, 14 and 11 (20 refusals), Postgres's 11,630
  and 42 (11,523 statements, 14 refusals), SQLite's 2,529 and 46 (2,189 statements, 150 refusals), Trino's 2,630 and 76
  (2,152 statements, 355 refusals), Databricks' 2,631 and 76 (2,145 statements, 364 refusals), ClickHouse's 2,643 and 86
  (2,099 statements, 430 refusals), BigQuery's 2,643 and 83 (2,063 statements, 450 refusals), Snowflake's 2,645 and 88
  (2,127 statements, 379 refusals), MariaDb's 2,634 and 76 (2,108 statements, 400 refusals), MySql's 2,634 and 76 (2,119
  statements, 389 refusals), MongoDb's 2,606 and 67 (2,102 statements, 416 refusals): all the same; and the zone shift held to java.time (above).

# Stack

The deepest DuckDB statement needs between 1 and 2 MB of stack in a debug build for its parse, read, passes and render
together, the deepest H2 statement (and the typing walk over both oracles) between 2 and 4 MB, and every one less than 1
MB in release (`LITE_DIALECT_STACK_MB` sets the test thread's; it defaults to 256 MB). The thirty-three tests (and the two
zone tests) run in 57 s under Bazel (`//rust/lite-dialect:dialect_differential_test`, `size = medium`: 300 s; 47 s
before Postgres's two, 54 s before SQLite's and before Trino's and Databricks' four with the arms oracle, 53 s before
ClickHouse's and BigQuery's four, 57 s before Snowflake's two, before MariaDB's and MySQL's four and before MongoDB's
two) and 15 s in release; `//rust/lite-sql:mir_round_trip_test` in 70 s (cached: its inputs unchanged). A MIR at MirJson's depth limit (2,045 nested calls) needs between 32 and
64 MB in a debug build and more than 1 MB in release; the seam's C export runs each call on a 256 MB thread (`SEAM.md`
§1). Since stage S step S3 (2026-12-24) the seam reads 65,536 levels outside a type's nesting and 1,048,576 in all,
and answers a MIR past 4,096 levels (128 on a thread that is not the export's worker) on a thread of its own whose
stack holds both limits (`src/stack.rs`; `SEAM.md` §1, §2).

**CommonSubexpressions' memo** (stage S step S3). Java's `rewritten` is a `HashMap` by `equals` whose key is a
reference to the select; this tree holds its children by value, so a key kept whole was a copy of every select under
it -- on a nest of selects, memory as the square of the nesting. The memo is keyed by a 128-bit identity of the
select's content, read through the tree's derived `Hash` (`Double` hashes and compares its text, Java's record
equality of a `double`: `NaN` equals itself, `0.0` is not `-0.0`). With `LITE_CSE_VERIFY` set in the environment
(and in every unit test) the pass keeps the first 256 selects of a statement and asserts that identity and equality
part them the same way; the differential, the crash test and both mutation tests were run with it set at the
change (`port-scratch/stageS/s3/depth/runs/c2.summary`).

# The merge of main at 4dfbb5b76 (stage A, ruling 46): the dialect replay, part 1 (2026-11-23)

Main's statements, data delivery and setup, replayed into every dialect and held to main's Java at `4dfbb5b76` (its
answers to the readable frozen inputs, the SQL helper's constructed arms, and the stage's own arms: inputs main's
constructors make, answered by a fresh main dialect of each class; `deliver` and `csvLoad` answered as ops of their own).
The numbers above are the c4a39e06d merge's; part A3 re-measures them and re-freezes the oracles.

- **The statement** (P4, S181): a binding is main's `One(nullType, asText)`, `Array(elementSqlType, fraction)`, `Key`,
  `Source(location)`, `Payload(json)`; the type hole is gone. A declared parameter is cast to its dialect's
  `parameterType` (a date or date-time bound as its text), a slot of fewer than nine digits of a second raising on a
  finer value in the statement (S181); BigQuery's Date `PARSE_DATE`, ClickHouse's range-or-raise placeholder,
  MongoDB's pipeline variable `"$$lpN"`. A date-time literal keeps no digit past its database's
  `literalFractionDigits` (`kept_fraction`: zeros dropped, any other refused by name), with Postgres's, BigQuery's and
  Snowflake's cuts gone, ClickHouse's `DateTime64(9)`, DuckDB's `microsecondsOnly`, Trino's `parse_datetime` and
  MongoDB's `keptMillis` refusals.
- **Data delivery** (the JSON pass): `deliver(DataPayload)` on every dialect, each dialect's `data:` read over one bound
  payload or the statement's own rows (`inline_rows`), `refuse_unread`, a `file:` source a bound pointer, H2's
  `valuesColumn` and STRINGDECODE navigation, Databricks' and Snowflake's VALUES of JSON texts.
- **A CSV file's load** (A3): `CsvLoad(statements, after)`; DuckDB's strict `read_csv`, H2's `CSVREAD` with its record
  check; every other database refused by name.
- **The host's operations**: main's records (a copy's catalog `convert`, `Synthesize`, a secret's fields bound, held
  variables, a host's file, a remote location), read in `RustDialectJson`'s encoding; Postgres's refused.
- **Tables and sessions**: DuckDB's `CREATE TABLE ... AS`, a temporary table's drop (ClickHouse's `DROP TEMPORARY
  TABLE`), ClickHouse's Memory session tables and MergeTree tables, H2's `SET NON_KEYWORDS` session statement and the
  words the engine frees quoted upper-case; `temporaryTables`, `sessionTable` and `loadsRowsInBulk` gone with main's.

Every arm of these themes answers as main's Java but where another theme's change is on the same statement: ClickHouse's
SETTINGS list and numbered raises, Trino's `TIMESTAMP(9)`, the root's result labels (part 2), the computed frame bounds
(part 2), ClickHouse's backslash escape in an identifier.

The replay's part 2 (helpers/dialect2's arms, `StageArms.java`'s `labels` ...):

- **The result labels** (main's 2026-11-12, `AnsiSqlRenderer#labeled`): every column a query's root answers labeled
  with its Pure name (a WITH's body, each branch of a union) -- a column projected under its own name carries it as its
  label, a root star is spelled as the columns it passes through (a join's sides in turn, a padded side nullable, a
  star's exceptions left out), a star over a source that declares no columns kept whole; the query's root and a
  snapshot's copy (`create_table_as`) alone; `labels_results` false on the engine-text printers and MongoDB.
- **The select passes** (`src/select_levels.rs`, `src/shared_relations.rs`; main's `5b7803675`, `8b948df5d`,
  `07ce4597b`, `4c3a2cfbe`): `SelectMerge` (a select over one subselect written over its source where every row, value
  and raise is kept) and `SelectLayers` (a chain of windowed levels laid out again, each value once at its lowest level)
  on DuckDB, H2, Postgres, SQLite, ClickHouse and Snowflake, each with its database's bare label (`BareLabel`: as
  written, upper case on H2, lower case on Postgres); H2's `ProjectionWrapsFold`; `typing::raises_nothing` (Java's
  `SqlExpr.raisesNothing`); MongoDB's `SharedRelationsInPlace` (with `AliasPrefix`), which the seam's
  `sharedRelationsInPlace` also answers for the database judge's side (`RustDialects.sharedRelationsInPlace`,
  `BodyDriver.planValue`). Their Java is deleted.
- **The carriers** (main's CarrierStrategies, docs/TS_SCALE_2026_11_07.md F2): an as-of join on a database without one
  as one window pass (`as_of_by_window`: the left side, frame `asOfMatched`, carrying each row's match `__asof_m`, the
  running MAX or MIN of the right's dates over one stream of both sides) where its shape reads so, else the correlated
  MAX; a star over the matched side spelled without the match (`spelled_over_as_of`); a parenthesized conjunction
  flattened.
- **The frames** (main's `fa9ecbe27`, `c77bb9948`): a bound the database computes written as its expression,
  parenthesized, into the writer (`ansi::write_bound`; SQLite's own frame writer too), the window inside the CASE that
  checks its offsets (`ansi::frame_guarded`, Java's FrameGuard: upstream's text for a start after the end, S170's for
  a negative or empty offset); refused by name on MariaDB and MySQL, BigQuery, Databricks, Snowflake, MongoDB (where
  its bound is written), the engine-text printers and ClickHouse's RANGE frames; Snowflake's ROWS frames past 1000 rows
  as RANGE frames over the rows' numbers (`long_rows.rs`, Java's LongRowsFramesAsRanges). FrameGuard.java and
  LongRowsFramesAsRanges.java are deleted.
- **The base renderer's other hooks** (main's AnsiSqlRenderer at `4dfbb5b76`): `condition` (a WHERE, a HAVING, a join's
  ON, a CASE's WHEN, an UPDATE's and a DELETE's WHERE) and `boolean_operand` (an operand of AND, OR and NOT), where a
  database requires a boolean, and `group_by_keys`, each the expression as any other in the base -- the hooks
  Postgres's raise in a condition and ClickHouse's grouping by a numbered raise's name override (their dialects'
  replay).

The replay's part 3 (helpers/dialect3's arms, `StageArms.java`'s `clickhouse`, `temporal` ...: each dialect's own
spellings):

- **ClickHouse** (above, its own section's stage A note): main's SETTINGS, the numbered raises, the identifier's
  backslash escape (`delimited_body`, the base renderer's hook: the quote doubled; ClickHouse's and BigQuery's a
  backslash escape), TIMEZONE's two meanings, `lag`/`lead` of any sign, the CASE's branches unified, the GROUP BY keys
  by their names, a star over an ARRAY JOIN in the join's order.
- **TIMEZONE's two meanings** (main's `a58084cd9`, `b8337475d`; `ansi::zoned_instant`, Java's `zonedInstant`): a plain
  value read as a wall time in the zone becomes its instant, an instant the zone's wall time -- Trino's
  `at_timezone(with_timezone(t, zone), 'UTC')`, Databricks' `to_utc_timestamp`, H2's text with the zone's name cast to
  a `TIMESTAMP(9) WITH TIME ZONE` (an instant's text in the zone's offset by `FORMATDATETIME`), ClickHouse's
  `toTimeZone(toDateTime64(toString(t), 6, zone), 'UTC')`. H2's zoned type is `TIMESTAMP(9) WITH TIME ZONE`.
- **Trino's nine digits** (main's round 34, B, M1, S13): every cast to a date-time a `TIMESTAMP(9)` (a
  `TIMESTAMP(6)` rounds), the epoch's microseconds and nanoseconds read from its `TIMESTAMP(9)` text, a microsecond's
  addition through the epoch's nanoseconds (`from_nanos`), a microsecond truncation through its epoch microseconds,
  the sub-day differences and fixed time buckets by an exact BIGINT floor division (`floor_div`), `strftime`'s six or
  nine digits read from the text; a nanosecond epoch refused in main's words.
- **Databricks' exact floor division** (S13): the sub-day differences and fixed time buckets by `pmod` and `div`.
- **SQLite's sample statistics** (main's W10): `stdev` and `variance` (the driver's extension, 0 over one value) none
  where fewer than two values are read, `(CASE WHEN count(x) > 1 THEN stdev(x) END)`.
- **Snowflake** (main's TS decisions item 10): CORR, COVAR_SAMP and COVAR_POP over an ordered window written from
  their frame's sums (`pair_moments`: COUNT and SUM of the pairs both of whose values are present, NULL over no pair,
  COVAR_SAMP NULL below two, CORR NULL where a side's values are all one); a group's continuous quantile of a level that
  is no number's literal (under casts and parentheses) the group's values sorted and interpolated as a window's
  (`window_quantile` with no window), a discrete one refused by name; an as-of join's conditions that read the right
  side only a filter of the right side, written as its subselect, before the join, its ON refused unless equalities,
  a parenthesized conjunction split; the identifier's one pre-quoted check (`ansi::quoted_identifier`).
- **MongoDB's insert of a parameter**: refused by its own name (a parameter is a pipeline variable, which only an
  aggregate command's `let` binds), ahead of any other expression's refusal.
- **MongoDB's subselect inside a lookup** (main's MongoDbPipeline, PR #81 round T2): its own pipeline keeps the
  lookup's variables and reads no alias flat (`enter_subselect`), so a source of the lookup's flat alias inside it is
  wrapped under that alias like any other; the level popped whatever the query answers.
- **Postgres's raise where a boolean is required** (main's B1): a condition, or an operand of AND, OR or NOT, that IS
  error() raised as a BOOLEAN (`boolean_operand`), its CASE's WHEN written as a condition; Postgres's, MariaDB's and
  BigQuery's pre-quoted names through the one check (`ansi::quoted_identifier`).
- An engine-text dialect's refusal that embeds its call's argument records stays this file's documented difference
  (each record's simple name, above): the stage's arms hold no such line (`StageArms.java` skips it).

# The edge's upstream style (stage B, B2 wave 3, 2026-11-30; the owner's ruling 48)

main's `edge.PureText` dialects at `8d6bc27c5` -- twelve Java classes, each subclassing its product dialect and
overriding the arms that spell legend-pure's and legend-engine's text -- are one style of the Rust product dialects
(`src/upstream.rs`), chosen through the seam's spec (`"style": "upstream"`, SEAM.md §2) as `engineScanOrder` is. Every
upstream spelling lives in that module; a product dialect holds only the call of the hook, which answers the product's
own form outside the style:

- `spelling_passes` (Java's `spellingPasses()`, the base renderer's first passes, `ansi::render_passes`):
  `PurePrintForms` -- a `FLOAT_TO_TEXT` as legend-engine's cast of the Float to text, a literal operand legend-pure's
  print (`CellText.carriedFloat`, a `DecimalLit` whose text is `BigDecimal.toString`'s), H2's `PRINT_AS_FLOAT` its
  `CAST(.. AS DOUBLE)`; a `DATETIME_TO_TEXT` as `PureDateTimePrint`'s composition (`texts::composed` with `+0000`); a
  joined element's text `COALESCE(x, 'TDSNull')`, a row's cells and separator concatenated -- then `TdsNullCells`;
- `float_to_text` (Java's `floatToText`, a node no pass reached): every dialect's `FLOAT_TO_TEXT` arm calls it;
- `raw`: DuckDB's and Postgres's translation of legend-engine's H2 text (`raw_sql::translated`), `ansi::raw`;
- `engine_scan_order`: DuckDB's `StableScanOrder` (main's `PureText.DuckDb.scanOrderPasses`; the product's DuckDB runs
  none, main's W6: the spec's `engineScanOrder` true is refused outside the upstream DuckDB);
- `refuses_decimal_arithmetic` (SQLite), `date_time_format` (MongoDB's `%Y-%m-%dT%H:%M:%S.%L+0000`), `h2_settings`
  (H2's `MODE=LEGACY`, `DEFAULT_NULL_ORDERING=HIGH`: main's `EngineDatabaseSettings`).

The numbers (the differential over main's answers at `8d6bc27c5`, port-scratch/mergeB): the style oracles
(`diffbase/oracles/style/*.jsonl`, 41,430 lines of main's suite answered by `PureText`'s dialects, the scan order's
`{"style":"upstream","engineScanOrder":true}` among them) 0 mismatches on every dialect (before the style: DuckDb 751,
H2 382, Postgres 4, SQLite 47); the style's arms (`helpers/style/arms`: `raw` over the 2,273 statements of the engine
text the old `fromEngineText` lines held and the boundary's own arms, on every edge dialect and the product's DuckDB and
Postgres; `facts`; the print forms, the literal processors, the TDSNull joins, SQLite's decimal arithmetic and
MongoDB's date-time texts through `query.render`, `query.renderStatement` and `passed`; the scan order on the edge's
and the product's DuckDB with the property set) 0 mismatches; the product oracles unchanged (0 but S1113's six SQLite
CSE ties).

# The merge of main at f9d7c7c530 (stage C, C2, 2026-12-02; the owner's rulings 51 and 52)

- The codec: `Reason::DatabaseText` (`database_text`, main's `ee59e3e55c`), written by legend-engine's door's
  FLOAT_TEXT_BY_CAST and DATE_TIME_TEXT_BY_CAST rows, is the plain `CAST(x AS <text type>)` on every dialect
  (`ansi::database_text`, Java's final `databaseText`, after `judgesAsHeld`), MongoDB's refused by name (its
  `refuseDatabaseText`, `b3c93f7b49`).
- `FLOOR_RAW` and `FLOAT_SHORTEST_TEXT` are gone (main's `3a77e88968`): every dialect's arm of each, the
  `FloatShortestText.Expansion` pass and its composition (`float_text.rs`), BigQuery's `reads_long_text_once`,
  Snowflake's `spells_float_shortest_text` and its own `float_shortest_text`; a frozen plan's call of either is refused
  by name (`unknown function 'FLOOR_RAW'`), as FLOAT_CANON's is.
- main's product changes: H2's `regexp_replace` reads the options as every dialect does (`'g'`, `'i'`, `'c'`; the
  first match alone `^([\s\S]*?)(p)` with its groups moved by two, five refusals by name: `h2.rs` `regexp_replace`, by
  UTF-16 unit, a digit as Java's `Character.isDigit` says); MySQL's two-sided trim ends at the text's end alone
  (`, 1, 0, 'u'`, Java's `endAnchoredReplace`); DuckDB's Float text reads `-nan` as `NaN`; Snowflake's date-time text
  keeps nine digits (`FF9`).
- The upstream style follows main's `PureText` (the owner's ruling 52): of ruling 48's seven hooks `src/upstream.rs`
  keeps SQLite's `refuses_decimal_arithmetic` and H2's `h2_settings` (and `raw` until the tests' harness style); the
  print forms (`spelling_passes`: PurePrintForms with PureDateTimePrint, TdsNullCells), `float_to_text` (each dialect's
  `FLOAT_TO_TEXT` arm writes the product's text), MongoDB's `date_time_format` (the product's `...%L000Z` on both),
  DuckDB's `engine_scan_order` with `scan_order.rs` (`StableScanOrder`, `ScanOrder`), the seam's `engineScanOrder`
  field and its refusal and the op `scanOrderFirings` are gone (main's `27896bd5f9`, `3a77e88968`, `6c6fd266b4`,
  `b014747715`, S446).
- `raw` stays Rust (ruling 52): the tests' harness style (`"style": "harness"`, `Style::Harness`; main's
  `compat.HarnessText.DuckDb` and `.Postgres`, `ce78537498`) is the product's dialect with legend-engine's H2 text
  translated (`raw_sql::raw`), DuckDB's and Postgres's alone (any other refused by name); the upstream style runs a raw
  statement as written, as main's `PureText` does. The JVM's `HarnessText.HARNESS_STYLE` names it; the Java
  `RawSqlBoundary.translated` is deleted (its constants kept).

# The merge of main at 2a35b99442 (stage D, D2, 2026-12-08; the owner's ruling 54)

main's #150, #153 (the setup-SQL build), #160 and the one-edition program's L2, L4 and L6, replayed in ten themes, each
held to main's Java's answers on the inputs helper's jar snapshot of `2a35b99442`:

- The codec (theme 1): `ColumnKind::TimestampFinest` (main's `TIMESTAMP_FINEST`, by its enum name; each dialect's DDL
  arm main's) and `CreateSchema.if_not_exists` (`"ifNotExists"`, written only when false and read absent as true, so
  every frozen line keeps its text).
- The facts (theme 2): `finest_timestamp_digits` (main's values: 9, 6 or MongoDB's 3) and the script's one `;` per
  statement (`dialect::terminated_each`, main's `AnsiSqlRenderer.terminatedEach`: none added to a statement ending in its
  own, none written for no statement).
- The ANSI hooks (theme 3): `order_by_keys`, `create_schema` and `drop_schema`; `PER_KEY_PREFIX`; a stored column read
  above LongRows' subselect is derived there.
- DuckDB (theme 4, #150): a key that is one of its select's projections is ordered by that projection's label where the
  label is written exactly once (DuckDB's case-blind match); the Variant elements' check written once for a value
  holding a check of its own.
- H2 (theme 5, L6): its settings are its connection's data (the seam spec's `settings`, `H2::with_settings`); an ordered
  `JSON_ARRAYAGG` writes each key by `sort_key`, its null order included.
- DDL (theme 6): SQLite's schema drop refused with main's sentence, its date and date-time columns' ISO `CHECK`, its
  Decimal arithmetic refused at every door (L4); MariaDB's and MySQL's drop without `CASCADE`; BigQuery's `CREATE
  SCHEMA` honours `IF NOT EXISTS` as written; `ExistsJoins` without `keys_where` (L2).
- Postgres (theme 7, #160): the least or greatest instance an ordered `array_agg`'s first element (`x IS NULL`, then
  its fields in declared order); a windowed extreme of a jsonb value refused by name; an empty collection under a list
  slot cast to its element's carrier array.
- Snowflake (theme 8): a store's bare name folded to upper case (`physical_name`, `table_name`, `column_name`,
  `ddl_identifier`, `bare_name_reaches`); the schema's creation an `EXECUTE IMMEDIATE $$` block keeping the session's
  schema (a name holding `$$` refused); `CteReadsAsCtes` (`src/shared_passes.rs`, main's new pass; the Java class
  deleted) first of its passes, `StarExceptToColumns` after the carrier strategies, SelectMerge's and SelectLayers'
  bare labels upper case.
- The deletions (theme 9, ruling 54): the upstream style (`src/upstream.rs`, `Style`, `AnsiState.style`) and the tests'
  harness style go with main's `edge.PureText` and `compat.HarnessText` dialects -- a spec naming `style` is refused by
  name -- and the raw statement with main's `SqlDialect.raw` (#153, `85546560c6`): `src/raw_sql.rs`, `SqlDialect::raw`
  and its eleven arms, `ansi::raw` and the seam op `raw`; a raw source inside a query is written as written on every
  database. The oracles' 167,365 raw lines (every line of `stageb-style-raw-arms`, `stagec-dialect-raw-arms`,
  `suite-8d6bc27c5-raw` and `suite-f9d7c7c530-raw`) are deleted with their files; the differential fails on a raw line
  and answers a frozen style's line by the seam's refusal.
- The guards (theme 10, each a commit of its own): EdgeOnlyDataTest's `RUST_READS` names `SqlSource$Table#quoting`
  again (theme 8's `CteReadsAsCtes` reads it in the library, the Java deleted) and reads every product source (no style
  module aside); HookRulingTest reads a library with no style (no hook, no style reader, the seam included).

The numbers (the dialect helper's runs, port-scratch/mergeD/helpers/dialect/runs): FROZEN -- every frozen input of the
58 product files answered again by main's Java at `2a35b99442` (the inputs helper's `frozen-2a35b99442`, the styles'
lines re-keyed as the stage's contract writes them, the raw lines listed and never answered) -- 0 mismatches on every
dialect but S1113's six SQLite CSE ties, which answer as the deliberate list names them (the distinct statements: DuckDB
146,349, H2 127,675 with its settings, Postgres 52,426, SQLite 41,875, Snowflake 40,072, ClickHouse 40,023, BigQuery
22,864, Databricks 22,854, MariaDB 22,791, MySQL 22,785, Trino 22,781, MongoDB 20,409; the typing's 1,780; and the
seam's dispatch of each 0); the crash pass (`crashes.jsonl`, 7,132) no panic on any dialect; the replay's arms
(`arms/*.jsonl`, ArmsD.java on main's jars: the codec 4,290, DuckDB 6,031, H2 5,663, Postgres 5,760, Snowflake 14,436
lines) 0 mismatches on every dialect (2,959 distinct statements each, H2's 3,631 with its settings). The committed
oracles were main's answers at `f9d7c7c530` and differed where main moved since (DuckDB's ORDER BY labels, H2's
`JSON_ARRAYAGG` null order, SQLite's drop and ISO `CHECK`, MariaDB's and MySQL's drop, Snowflake's fold); since the
stage's re-freeze (D3, 2026-12-08) they are main's at `2a35b99442`, every such move in them and attributed (above,
`oracles/mir/attribution-2026-12-08-stageD.tsv`).

**2026-12-08 (D3; the mir helper's runs, port-scratch/mergeD/helpers/mir/runs/bz2.testlogs).** Over the re-frozen
oracles every dialect renders all of its distinct statements as main's Java does (the floors of "Since `main`'s merge at
`2a35b99442`" near this file's head, DuckDb 152,424 to MongoDb 23,365), SQLite's 44,989 less S1113's six, which answer
as the deliberate list names them (6 met of 6); main's own suite at `2a35b99442` (`suite-2a35b99442`, 8,483 lines, and
`-settings`, H2 with legend-engine's settings, 7,453) 0 mismatches; the typing pass 136,060 distinct statements,
8,797,843 facts; the crash pass over the re-keyed `crashes.jsonl` (7,082) no panic on any dialect; the MIR round trip
142,141 distinct texts read back.

**2026-12-20 (E3; the mir helper's runs, port-scratch/mergeE/helpers/mir/runs).** Over the oracles re-frozen from
`main`'s Java at `5947f98e7b` every dialect renders all of its distinct statements as main's Java does (the floors of
"Since `main`'s merge at `5947f98e7b`" near this file's head, DuckDb 166,901 to MongoDb 27,032), SQLite's 49,146 less
S1113's six, which answer as the deliberate list names them (6 met of 6); main's own suite at `5947f98e7b`
(`suite-5947f98e7b`, 18,248 lines, and `-settings`, 1,686) and stage E's arms (44,137 lines) 0 mismatches; the typing
pass 148,908 distinct statements, 11,434,475 facts; the crash pass over `crashes.jsonl` (7,097) no panic on any
dialect; the MIR round trip 154,995 distinct texts read back.

Register rows S181 and S367, which this file cites above, were amended on main within the stage, neither so that an
answer here moves: S181 by edition (2026-12-05, #153, `dfa07c8a5a`: legend-engine's door sends an `executeInDb`'s text
whole, and the database holds each value as it does; lite's own refusal, never cut, which the statements, literals and
placeholders above write, stands), S367 on the user's word (2026-12-02, #148's L2, `5a37696340`: legend-engine's join
to the distinct keys is written nowhere, every door writes the correlated EXISTS as lowered; ClickHouse's decomposition,
`UncorrelatableExistsAsJoins` in `src/clickhouse.rs`, is kept).

**2026-12-23 (the SQL generation gate, stage S step S2; the `diff` helper's runs, port-scratch/stageS/s2/diff/runs).**
The differential is EXACT (`tests/dialect_differential.rs`, counts in `tests/dialect-counts.tsv` and
`tests/ops-counts.tsv`, both held as equalities by `//rust/lite-dialect:dialect_differential_test` and printed without
`--nocapture`): per dialect and op, identical + listed = total, 0 unlisted. Over the 71 compared files (709,078 lines)
699,041 distinct statements = 699,035 identical + 6 listed (S1113, SQLite); per dialect DuckDb 166,901, H2 150,287,
Postgres 64,506, SQLite 49,146 (49,140 + 6), Snowflake 46,857, ClickHouse 46,802, BigQuery 29,554, Databricks 29,538,
MariaDb 29,480, MySql 29,473, Trino 29,465, MongoDb 27,032; 96,383 of them Java's refusals, answered with the same
class and message. The crash oracle (7,097 lines): the same class on every line, 0 panics, 0 answered; the message the
same on 6,051, less the JDK's loader clause on 1,044, different on 2 (`rust/oracles/mir/listed-differences.tsv`, 36
classes held exactly). EVERY OTHER OP -- each of main's 41 `SqlDialect` methods and each seam op of `SEAM.md` §3 the
render oracles do not answer -- is held to main's Java by a new oracle (`rust/oracles/mir/OpsArms.java` on main's jars,
the flag unset; `mir/MANIFEST.tsv`): 200,018 lines, the direct call identical on 199,855 (163 are of members this crate
does not export), the seam on 196,990 (3,028 are of ops the seam gets with the shadows' branch; measured identical
there), 0 different; `renderInline` over every frozen query, 252,370 inputs = 248,443 identical + 3,927 in the seam's
tagged form (no Java answer exists), 0 different. Negative checks: a planted moved answer, a listed row that no longer
differs and a moved ops answer each turn the differential red (three tests of the same file, no oracle needed). Two
differences THROUGH THE HAND-OFF are measured and listed (`listed-differences.tsv`; the answer-size one is the class
of ruling 66, the depth one has no ruling for this layer and the helper stopped on it): main renders a query
nested past the seam's 4,096 levels while its thread's stack lasts (4,097 levels: 11 of 12 dialects answer on a 2 MB
stack; since stage S step S3 the seam reads 65,536 levels, above main's deepest measured answer, and the row is
closed but for the cells the list names), and main's DuckDb returns a statement of 1,073,741,849 UTF-8 bytes, past the seam's wide-answer limit; no
frozen or suite input reaches either. What of main's suite ran this layer outside the probe is in
`rust/oracles/mir/suite-uncovered-targets.tsv` (120 targets over a TeaVM module, which no probe and no swap reaches; 137
not run, the cloud lanes among them).
