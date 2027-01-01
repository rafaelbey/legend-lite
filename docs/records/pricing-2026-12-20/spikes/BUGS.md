# Lite bugs and gaps the pricing spikes found (2026-12-21)

The user, 2026-12-21: "We should definitely fix all of these bugs … Let's write down list of bugs so we don't lose
them". Each is to be fixed in lite as a product change, with its own tests; the spike's workaround is named only to say
how the spike got past it. Evidence is in this folder's README and scripts. Fixed so far: 6, 10, 12, 16, 17, 25, 28,
32, 33 and 35, but for what each says is left.

## Wrong answers

1. **A Float literal is written as a DECIMAL, and Snowflake rounds a recursion with it, with no error.**
   - *What happens:* spike 5's curve knots came out 2.8e-2 off on Snowflake.
   - *Why:* lite writes a Float literal as the exact DECIMAL of its digits on Snowflake, ClickHouse and BigQuery
     (`floatLiteralKind()` in `sql/dialect/Snowflake.java`, `ClickHouse.java` and `BigQuery.java`; register S20, whose
     DOUBLE literal "waits on this lane's measurement"). Snowflake takes a recursive CTE's column types from its seed,
     so a seed of `0.0` typed the column `NUMBER(1,1)`, and every round was rounded to one decimal place.
   - *Measured alone:* a seed of `CAST(0.0 AS NUMBER(1,1))` adding 0.0277 a round gives 0, 0, 0, 0; a DOUBLE seed
     gives 0, 0.0277, 0.0554, 0.0831.
   - *On ClickHouse 26:* the same literal unioned or `if`-ed with a Float column makes a `Variant(Decimal(2, 1),
     Float64)` column, which `sum` refuses.
   - *Not measured:* BigQuery.
   - *Fix:* finish S20 on those lanes, writing a Float literal as a DOUBLE. It may change some tests' printed
     answers, which go to the user first.
   - *Spike's workaround:* the seeds compute their Floats from a column (`$x.g - $x.g`).
37. **In a graph fetch a computed property takes a missing value for one.** `worth() { $this.amt *
    $this.rates->filter(r | ..)->toOne().rate }` answers 300.0 for an amount of 300 with no rate, with no error. In a
    `project` the same property is empty.
    - *Measured:* DuckDB and Snowflake.
    - *Why:* in a graph fetch lite writes the two as a list and takes its product, which passes over an empty element.
    - *Fix:* the plain `*` that `project` writes, since each side is one value. Databricks refuses the list (35).
38. **`distinct()->toOne()` of looked-up values answers the whole list, with no error.** In a column,
    `filter(r | ..)->map(r | $r.name)->distinct()->toOne()` answers `[A]` for the text `A`, a `length()` after it is 3,
    and three different names come back as `[A, B, C]`.
    - *Measured:* DuckDB. Snowflake refuses the query.
    - *Why:* `distinct` makes the rows a list, and the `toOne` after it still takes them for rows, which the database
      would count.
    - *Fix:* the list's one element, and an error for more, as lite does for any other list.
39. **On Snowflake a list inside an object is `null` where it has no rows.** `graphFetch(#{Trade{id, rates{rate}}}#)`
    answers `"rates":null` for a trade with no rates; DuckDB answers `"rates":[]`.
    - *Why:* the list is a subquery that reads the row around it, and Snowflake gives such a subquery no value at all
      where no row matches, not the empty list its `ARRAY_AGG` gives elsewhere.
    - *Fix:* an empty list in its place, as DuckDB's SQL has.
41. **A sum that reads the row around it can read its own row instead, with no error.** `trades->extend(~v: t |
    book->filter(q | $q.k == $t.k)->aggregate(~y: q | $q.x * $t.x : y | $y->sum())->map(q | $q.y)->toOne())` multiplies
    the book's `x` by itself where both tables have an `x`: 20 where 600 is right. With another name for the trade's column
    it is refused ("aggregate reference 'n' cannot be resolved even after isolation"). Written `map(q | $q.x *
    $t.x)->sum()` it is right.
    - *Measured:* DuckDB; lite's SQL reads the wrong table, so on every database.
    - *Why:* a group's keys, sums and orders, and a window's columns, look a column up by its name alone, whoever's it is.
    - *So too* a lookup inside a lookup, inside a group's sum: it took the trade's `x` for the inner table's total (1000
      where 60 is right). In a filter after a group, `map(q | $g.n)` in a lookup counts the lookup's rows for the group's,
      and on H2 a sum does so too. A column after a group whose lookup multiplies by the group's sum is not planned
      ("reference names unresolvable even after isolation"), and a window's column compared in there is refused.
    - *Fix:* a row's column is looked for in that row alone, and a group or a window that is read from inside becomes a
      level of its own. Found by the random programs of 35.
42. **A comparison with a column that a left join left empty is empty, not false.** `l->join(r, JoinKind.LEFT,
    ..)->extend(~x: t | $t.F == false)` answers nothing for a row of `l` that found no row of `r`, where Pure answers
    false. So `if(($t.F == false) == false, |1, |0)` answers 0 there, where 1 is right. A filter on `$t.F == false` is
    right, and so is `$t.F != false`.
    - *Measured:* DuckDB; lite's SQL lacks the guard, so on every database.
    - *When:* `F` is never empty in its own table. Where it can be, lite guards the comparison (`COALESCE(.., FALSE)`).
    - *Why:* lite asks whether a side may be empty of its declaration (`Equalities.mayHoldNoValue`), and in Pure a left join
      leaves its columns declared as they were.
    - *Fix:* ask the join too: its SQL tree already knows which side it can leave empty (`SqlSource.Join.Kind.padsRight`).
      Found while pricing a leg that has no index.

## Correct programs refused

2. **ClickHouse refuses correct dates under an unnest.** "A date outside the years 1900 to 2299" on every row,
   though every date is inside.
   - *Why:* lite guards each date step as `CASE WHEN <outside> THEN <raise> ELSE <step> END`, because ClickHouse clamps
     such dates in silence. Under an `ARRAY JOIN` clause (lite's `flatten`), ClickHouse 26.3 computes, before the join
     and for every row, any part of an expression that reads no array-joined column, whatever the CASE's condition
     (`EXPLAIN` shows it). The date raise reads no column, so it fires. The `arrayJoin()` function form does not do
     this.
   - *Minimal repro:* `SELECT sum(CASE WHEN kk > 100000 THEN toInt64(concat('x', substring(toString(rand(2)), 1, 0)))
     ELSE toInt64(kk) END) FROM (SELECT 1 AS a) ARRAY JOIN range(10) AS kk` raises.
   - *Where in lite:* `ClickHouse.java`'s `ADD_INTERVAL` raise, and `guardedError`, which guards a raise only inside a
     lambda. PR #130 made a raise read its computed operands for this reason, but the date raise has only constants.
   - *Fix:* make the raise read a value computed once a row, the date itself.
   - *The spike's patch and why it is not the fix:* the patch made the raise read its own range check
     (`scripts/clickhouse-date-raise-spike.diff`). It answers right but repeats the date's whole expression: the
     schedule's statement grew from 48 KB to 232 KB and took 23.5 s to plan, against 1.7 s.
   - *Upstream:* worth reporting to ClickHouse as well.
3. **Snowflake refuses a filter on a recursion's own rows.** Lite writes `$r->filter(...)` in a recursive step as a
   derived table over the recursive reference, which Snowflake refuses: "'__WALK0' is an invalid Recursive CTE".
   - *Fix:* write the filter as the recursive step's own `WHERE`. It would not be enough for the trees, whose step reads a
     neighbouring row: Snowflake refuses a window function there too (`../snowflake-by-hand.md`, "Trees").
   - *Spike's workaround:* the round cap goes in the join's condition.
4. **Databricks refuses a recursion past 100 rounds or a million rows.** These are its defaults, and both are
   refused by name.
   - *Fix:* lite writes `MAX RECURSION LEVEL <n>` on the recursive name and `LIMIT ALL` on its read
     (`scripts/databricks-recursion-spike.diff` writes 1000).
   - *Open:* Pure has no limit, so which `<n>` to write is the user's call. The recommendation is one no recursion
     reaches.
5. **On DuckDB an Integer window sum is a HUGEINT, which `range` refuses.**
   - *Fix:* write the bounds `range` is handed as BIGINT; whether to do it at the sum or at `range` is part of the fix.
   - *Spike's workaround:* the bounds go through a Float, exact below 2^53.
6. **`erf` of a computed value was refused on H2, Snowflake, Databricks, MariaDB, MySQL and MongoDB.** *Fixed.* This was
   #107's own open item, "a column shared within a step", and every option formula computes its argument.
   - *Fix:* the lowering writes `erf`'s formula, and what it reads more than once is computed once as any other value is
     (`docs/designs/2026-12-21-erf.md`).
   - *Spike's workaround:* `distinct()` before the calls.
7. **H2 dialect gaps:** lite's H2 dialect writes no placement for an unnest and no column list on a recursive CTE.
   H2 itself has both (common mistake 12).
8. **Postgres dialect gap:** lite writes no cast to align a recursion's column types, which Postgres requires to
   match.
9. **Deephaven:** lite refuses every spike at planning:
   - the tree on its column `k`, a name Deephaven's formulas reserve (lite could rename it inside the query);
   - "a recursive WITH reached Deephaven: no shape yet";
   - "function UNNEST reached Deephaven: no shape yet";
   - with the calendars from a table, "a join with no equality between its sides … (DH20)".

19. **A fold that reads its state twice is refused when the state and the elements have different types:** "unbound
    variable '$z'", on every database.
    - *Repro:* `[1, 2]->fold({i: Integer[1], z: Float[1] | $z - ($z / 2.0)}, 8.0)`. With `[1.0, 2.0]` it works.
    - *Why:* `FoldChecker.elementTransform` takes the state off the front of the body and calls the rest the element's
      own part, without checking that the rest reads the state again.
    - *Fix:* check it, and fold such a body as it is written. Snowflake runs that today. For DuckDB lite refuses it by
      name (`FoldToListReduce`, "the accumulator is scalar"), a limit DuckDB 2.0.1 no longer has: its `list_reduce`
      takes a start value of another type than the elements.
20. **On Snowflake a fold that starts from a written `0.0` is refused:** "a fold of unknown type reached Snowflake".
    - *Repro:* `[1.0, 2.0]->fold({x, a | $a + $x * $r.ID->toFloat()}, 0.0)`. Starting from a column's value works.
    - *Why:* 1's cause. The literal is a DECIMAL there and the step a DOUBLE, so lite gives the fold no type.
    - *Fix:* 1's.

22. **MariaDB raises for a row an earlier filter dropped.** `filter(x != 0)`, a join, then `filter(10 / x > 1)` stops
    with a division by zero. MariaDB writes a derived table, or a part of a WITH, into the select that reads it, and
    tests that select's condition first. An inner or a left join between the two filters is enough. MySQL keeps the
    order.
    - *Fix:* on MariaDB alone, each level answers its filter as a column, and a condition that can raise tests that
      column first. Tried over 1,500 random programs: 290 statements change, 8 answer that raised, none differs, and
      the SQL grows about 1%. A PR of its own.
23. **MySQL raises on every division by a grouped value.** `groupBy(~k, ~s: r | $r.x : x | $x->sum())->filter(r |
    10 / $r.s > 0)` stops even where no sum is 0, and so does the division as a column. MySQL evaluates the raise of an
    expression over an aggregate whatever its test says.
    - *Fix:* the aggregate computed in a level of its own, over which MySQL reads the test (measured by hand). It is
      what `WindowsComputedBelow` does for a window.
24. **On DuckDB, whole numbers read from an INTEGER column overflow at 32 bits.** `($x.trade * 100000) * 1000` stops
    with "Overflow in multiplication of INT32 (99 * 100000000)!", where Pure's Integer holds the product.
    - *Why:* lite writes the column as it is (`t0."trade" * 100000 * 1000`), and DuckDB multiplies two INTEGERs in 32
      bits.
    - *Spike's workaround:* lookup keys kept below 2^31.
    - *Fix:* widen a column narrower than BIGINT where arithmetic reads it. Not measured: its cost, and the other
      databases.

27. **On Snowflake a query that answers a list of decimals is refused.** `range(1, 5)->map(x | $x * 1.50D)` stops with
    "an UNNEST Snowflake cannot place reached the writer"; DuckDB and BigQuery answer it.

40. **On Databricks a sum of values looked up by the row's own key is refused.** `filter(p | $p.k == $r.k)->map(p |
    $p.x)->sum()` in a column stops with "Correlated scalar subqueries can only be used in filters, aggregations,
    projections". `max`, `size` and `first` there run.
    - *Why:* lite gathers the values into a list and sums its elements as rows (`explode`), and Databricks takes no
      subquery that reads the row around it there.
    - *Fix:* sum the rows themselves, as `max` does.
42. **On Databricks a table sorted and then made distinct is refused.** `->sort(~x->ascending())->distinct()` stops with
    "[UNRESOLVED_COLUMN.WITH_SUGGESTION] A column .. with name `_tds0`.`x` cannot be resolved". Snowflake and DuckDB
    answer it.
    - *Why:* lite writes both in one select, and Databricks sorts what the DISTINCT leaves, whose `x` is no longer the
      table's.

## Slow

10. **Snowflake's flatten of one list is quadratic.** Lite flattens the list's positions and reads each element with
    `GET(list, INDEX)`, which builds the list again for each element; an overnight coupon's 250 days cost 250 x 250.
    - *Fix:* flatten the list itself and read `VALUE` (`scripts/snowflake-flatten-spike.diff`).
    - *Measured:* the staged book went from over 5 minutes to 18 to 25 s.
    - *BigQuery did the same* (`xs[SAFE_OFFSET(position)]`): a Monte Carlo of 100,000 paths had not finished in 85 s.
    - *It was never only ranges:* a query that answers a list of 100,000 numbers had not finished in a minute on either.
    - *Fixed* on both: a list alone is expanded itself. Where one of its elements may be NULL, which Snowflake's FLATTEN
      drops, each element is first put in a list of its own.
    - *Left:* lists side by side on both, a list of structs on BigQuery, and every list on MariaDB and SQLite are still
      read by position.
11. **A let over a recursion's result, read twice, is written out at each read, and the recursion runs twice.**
    - *Spike's workaround:* spike 5 reads each recursion by name.
12. **A row-level let, or a function's body, is written out at every read.**
    - The inverse normal as a Pure function made 52k characters of SQL and ran 2 to 6 times slower than the same
      steps as columns.
    - `erf` cost about 5,500 characters a call, which Snowflake pays for in compiling; 1,350 to 2,400 since (6).
    - Spike 5's fastest SQL needs it first: the function and its derivative both read each Newton step's
      exponentials (README, "How fast DuckDB can go").
    - *Fixed* outside a recursion's step by step 1 of `docs/designs/2026-12-21-compute-once-per-row.md`; step 3 is
      the recursion's.
    - *Left there:* a value that reads both the row and a query, as `$r.x / $total` does, is written at each read
      (`erf`'s formula has 44). Computed in the step before, it is a column.
13. **A once-used let inside a recursive step is recomputed every round.** The Hull-White tree's first form took 38 s.
14. **DuckDB misjudges sizes lite leaves it to guess.** These are not DuckDB bugs, but lite's SQL meets them.
    - It estimates `UNNEST(range(...))` at one row. Lookups that shared a calendar-name key were joined to each other
      first, filling 26 GB of temporary space. One integer key per lookup fixed it.
    - *Fix for that one:* write a range whose bounds are constants as a table, `FROM range(0, 9000)`, which DuckDB sizes
      right. The same two lookups then take 0.01 s, where the unnested list runs out of 4 GB in 6 s
      (`scripts/duckdb_speed/micro_range.py`). It is for safety, not speed: README, "What did not help".
    - It cannot size a common table expression. Spike 5 joined 8 million discount factors to 2.3 million quotes on
      the quote set alone, making 184 million rows twice. Storing the lets as tables fixed it.
16. **Snowflake compiles a formula at its written-out size, however short its SQL.** It writes a subquery's columns back
    into what reads them, through every level (`EXPLAIN` shows one expression again and again).
    - *Measured (2026-12-22):* an option book of 852,623 characters took 39 s to compile and 0.3 s to run; the same
      book with each value computed once, 11,404 characters, took 32 s and 0.4 s. A Monte Carlo Asian option of 7,762
      characters took 340 s to compile.
    - *What makes it so large:* mostly lite's own checks (a division by zero, a root's and a log's domain). Each reads
      its operand a second time, one inside the other. Without them the option book compiles in 2.4 s.
    - *Fix:* one `UNPIVOT` of a constant beside a level's columns, which Snowflake does not write back through. The book
      compiles in 0.35 s and the Asian option in 0.6 s, checks kept, answers the same (`../snowflake-compile.md`).
      Built in #429.
    - *Not fixed by it:* the joins (17) and the curves (18).
17. **Snowflake multiplies two tables when a join's key is worked out from both.** The payment date's lookup (a business
    day from one table plus a lag from another) made it join two calendars first, 500 million rows. With 11 legs in the
    book it picked a better order by itself; with 63 it did not, in six of the seven rates, options and risk statements.
    - *Fix, by hand:* the key made a plain column of a level Snowflake cannot see through. All seven statements then
      run in 0.5 to 2.0 s, and 100,002 swaps in 11 s (`../snowflake-by-hand.md`). Built in #429.
18. **Inside a recursion, Snowflake writes a shared part out again at every read.** Spike 5's bootstrap comes to 107
    million characters and does not compile. Its quote deltas have no recursion, but square a matrix again and again,
    seven parts deep, most reading the ones before twice: 357 million.
    - *Fix, by hand:* both written with folds, in one statement each, with nothing stored: 12 to 23 s of compiling and
      1 to 2 s of running (`../snowflake-by-hand.md`). The Pure program changes, and 19 to 21 come first.
25. **While it planned, lite walked a shared part of a program again at every read.** *Fixed.* The better programs for
    the swaps' deltas and scenarios (README, "How long lite takes to plan") took 2.9 s and 4.8 s to plan in a warm
    process, longer than DuckDB takes to run them on four threads.
    - *Why:* a `let` of a relation is one object that each of its reads points to. Some twenty of the planner's walks
      followed every pointer and remembered nothing, so the deltas' 5,669 nodes were visited 2.1 million times a walk.
      Lets that read lets multiply.
    - *The library's shape was worse.* A function's body added seven more such walks, a class query one and a parameter
      one. The pricing library's first program, some 35 lets in functions with a class query joined at the end, did not
      plan in two minutes.
    - *Fix:* each of those walks visits a node once (`docs/designs/2026-12-22-planning-visits-once.md`). The two
      programs plan in 0.18 and 0.38 s, and lite writes the same SQL byte for byte. Forty lets in any of those places,
      each reading the one before it twice, plan in under 0.1 s.
28. **A let over a class query, or one read inside a filter, is written out again at every read.** *The first half is
    fixed.* A let over a table or a list is not: it is one common table expression, however often it is read.
    - *Measured (2026-12-22):* twelve lets over `Person.all()`, each joining the one before it to itself, came to
      1,139,867 characters and read the table 4,096 times. Twelve over a table, each filtering the one before it by a
      count of its own rows (`$a->filter(r | $a->filter(q | $q.id == $r.id)->size() > 0)`), came to 384,754.
    - *Why:* the class query was turned into a query of its table at each read, so each read was a different object, and
      only one object read twice is shared. What a filter reads is written inside that filter.
    - *Fixed (2026-12-23):* a class query is turned into a query of its table once under each mapping
      (`docs/designs/2026-12-23-a-class-step-is-written-once.md`). The first twelve come to 1,246 characters and read the
      table once.
    - *Left:* what a filter reads.
29. **A formula's lets are lowered again at each read.** The SQL is short, since what repeats is computed once in it,
    but lite works through the formula's every path to write it.
    - *Measured (2026-12-22):* sixteen lets of a number, each reading the one before it twice (`$x * 0.5 + $x * 0.25`),
      take 2.1 s to plan and come to 2,389 characters. Each further one doubles the time.
    - *Fix:* the lowering remembers what it wrote for a value within one row.
30. **In a function generic over its relation, each let doubles the time lite plans it in.** The SQL doubled too; now
    each let is one common table expression there, as in any other function.
    - *Measured (2026-12-22):* twelve lets, each joined to its own totals, came to 2,024,336 characters and now come to
      2,942, planned in 0.08 s. Sixteen take 0.45 s and twenty do not finish.
    - *Why:* such a body is typed into its call as functions within functions, one for each let, and the inliner goes
      through what the inner ones wrote again.
32. **SQLite and MySQL drew again at each read of a random draw's column.** *Fixed.* `extend(~u: x|random())` and then
    a formula that reads `$x.u` twice read two numbers: both databases write a derived table's columns into what reads
    them. `erf`'s formula reads its argument 44 times, so there `erf($x.u)` came out as nonsense.
    - *Fix:* such a derived table ends in `OFFSET 0` on SQLite and in a `LIMIT` on MySQL, which each then computes
      first. On SQLite so does a union's branch that draws; MySQL computes a union first by itself.
    - *Measured:* DuckDB, H2, Postgres, MariaDB, Trino, ClickHouse and MongoDB drew once without it. MariaDB must not
      have it: `SELECT DISTINCT RAND() .. LIMIT n` answers one row there, not one a draw.
    - *Checked by hand on 2026-12-23:* Snowflake, Databricks and BigQuery draw once without it.
33. **On Snowflake a Float looked up for a whole statement was rounded to ten digits, with no error.** *Fixed.* It is
    how lite reads one value beside rows: `filter(p | $p.k == 2)->map(p | $p.x)->toOne()`, a column's `max()`, `erf` of
    a query's value, each alone or in a `let`.
    - *What happened:* on a table of Snowflake's own samples, 1918.6466666666665 looked up came back as 1918.646666667,
      so a filter that compares the column with it found no row.
    - *Why:* Snowflake runs a subquery that reads no row around it first, and writes its value into the statement as
      text: ten digits of a FLOAT. A decimal, a date-time and a text keep every digit, and so does a joined value.
    - *Fix:* there the subquery answers the Float's full text, read back as a Float (`SubqueryFloatsAsText`). 1,119
      doubles of every size come back exactly, the largest and the smallest too. `LookedUpValuesTest` holds every
      database to it, the warehouses in the nightly and by `run-cloud`.
    - *Cost:* the 230 statements tuned for Snowflake (these spikes', the pricing library's, the time series gallery's)
      hold no such value, and their SQL is unchanged. Over 15 million rows, one such value took at most 11 ms more to
      compile and ten took 17 ms, less than the runs vary by, and neither took longer to run.
    - *Where it costs:* lite writes a looked-up value's query again at each read (12), and each copy is 317 characters
      longer now. An option price over three such values takes 0.4 s to compile worked out in steps, before and after.
      Written as one formula, which reads them 634 times, it took 4.3 to 4.5 s and now takes 6.3 to 7.3 s. A `WITH` for
      each does not help (6.5 s): Snowflake writes it back into every read.
    - *Left:* 34.
34. **On Snowflake a list's Float beside rows keeps sixteen digits, and some need seventeen.** `first`, `at`, `average`,
    `sum`, `percentile` and every fold read a list, and Snowflake writes the list into the statement as text too (33).
    - *Measured:* a filter that compares a column with its own value taken from such a list found no row for
      1918.6466666666665 (the SQL by hand, on a sample table). Some three doubles in ten need the seventeenth digit.
    - *Fix:* carry the list's Floats as 33 carries one. It lengthens every such list, so its cost comes first.
35. **On Snowflake and Databricks a value looked up by the row's own key was refused.** *Fixed for a key; a lookup by day
    comes next.* A column that reads `filter(p | $p.k == $r.k)->map(p | $p.x)->toOne()` stopped with "Unsupported
    subquery type cannot be evaluated" on the one and "Correlated scalar subqueries must be aggregated to return at most
    one row" on the other. So did such a value in a filter, a formula or a group's sum, and in a graph fetch an object
    inside an object and a computed property that reads one. BigQuery always answered them.
    - *Why:* both answer a subquery that reads the row around it only where an aggregate makes it one row.
    - *Fix:* the rows are joined, grouped by the key with a count of them, once for all the values read there
      (`LookupsAsJoins`; `docs/designs/2026-12-23-lookups-as-joins.md`). A second row for a key is an error for the row
      that asks, and only for that one.
    - *Measured:* 66 queries on both accounts, against DuckDB. Every lookup by key answers as DuckDB does or is refused
      for its two rows, those over 15 million orders with 500,000 doubled keys no order has too, in each of eight places a
      value can be read.
    - *And random programs,* against a plain evaluation of the same program in Java: lookups in lookups, before and after
      a group, in tables filtered, joined, unioned, grouped, ranked or made distinct first. 1,200 on the accounts and 7,600
      on DuckDB with the final code: one wrong, which is 41's, and the few refused are 41's and 42's.
    - *Cost:* none for what ran before: it changes only what the two refused, and the 230 statements of 33 hold no such
      join. What it takes, 15 million rows on Snowflake and 7.5 million on Databricks, lite's SQL beside a join by hand:

      | | by hand, nothing checked | lite |
      |---|---|---|
      | Snowflake, one value, 25 keys | 0.23 s | 0.26 s |
      | Snowflake, ten values, 1.5 million keys | 0.55 s | 0.79 s |
      | Databricks, one value, 25 keys | 0.60 s | 0.70 s |
      | Databricks, ten values, 750,000 keys | 0.78 s | 1.10 s |

    - *Left, refused as before:* on both, a lookup by more than equal keys (a day between two dates), one whose two keys
      are of two types, and one that reads two of the rows around it; on Snowflake, one with `limit(1)` before `toOne()`
      (`first()` in place of both runs); on Databricks a sum of many looked-up values (40).
36. **On SQLite a value looked up that matches two rows is the first of them.** SQLite answers a subquery of many rows
    with its first. DuckDB, H2, Snowflake, Databricks and BigQuery refuse it (`LookedUpValuesTest.twoRowsAreRefused`).

## To check

15. **The latest of a StrictDate column, by `max` in an aggregate, came back as a `Date`** in spike 5, so the spike
    picks it with a `rowNumber` window. Lite declares `max(StrictDate[*])`, so this needs a look before calling it a
    bug.

21. **A group's values gathered into one list.** `groupBy(~[dept], ~[v: r | $r.age : y | $y->toVariant()])` stops with
    an internal message ("an instance literal has no row scope for $y"). A fold over a curve's rows needs such a list.
    What upstream answers comes first.

26. **A list inside another list, in `project` over written instances, stays a list.**
    `[^P(kids=[^K(k=1, toys=['t', 'u'])])]->project(~[k: p | $p.kids.k, toy: p | $p.kids.toys])` answers one row whose
    `toy` is the list `['t', 'u']` on DuckDB; Snowflake and BigQuery refuse it where another instance has no kids. Lite
    expands only the first list on the way (`InstanceProjection`). What upstream answers comes first.

31. **A `groupBy` column of two aggregates is refused with an internal message.** `~v: r | $r.x : y | $y->sum() +
    $y->count()` stops with "aggregate reducer argument of kind TypedCollection is not supported (literals only)". One
    aggregate in a formula, or two under an `if`, runs. What upstream answers comes first.

## Designs they point to

- **Stored lets:** whether lite stores a let as a table, and when, per engine.
  - Spike 5 ran twice as fast on DuckDB that way, and the warehouses could not compile its one statement otherwise.
  - Lite already does it on ClickHouse.
  - The linear-rates book ran 4.5 times slower that way on DuckDB, so it cannot always be on.
- **Compute a value once per row:** `erf`'s argument, ClickHouse's date check, and row-level lets.
- **Exact deltas derived by lite:** the spikes wrote the chain rule by hand for each product.

## Database limits, not lite bugs

- DuckDB refuses some lookups for a doubled key that no row asks for ("More than one row returned by a subquery"): it works
  one inside another lookup out for every row of the outer's table, and one in a branch of an `if` for the rows that take
  the other (4 in 100 of 35's random programs). BigQuery refuses a doubled key that is itself looked up where there is no
  row to compare it with ("Scalar subquery produced more than one element"). The joins of 35 do neither, one more reason
  to write them there too.
- Databricks does not finish `erf(erf(erf(0.5)))`, three deep on a number written in the query (cancelled after ten
  minutes, 2026-12-23). Lite's SQL is 5,755 characters. Most likely its optimizer writes a constant's formula into every
  place that reads it, and each `erf` reads the one below it 44 times. Two deep takes 0.3 s, and three deep on a column
  0.4 s.
- SQLite allows no subquery over the recursion's rows in a recursive step. Lite writes a filter on a window that way
  on SQLite (it has no QUALIFY), so SQLite refused the corrected tree ("circular reference"). It ran a window in a
  recursive step when nothing filtered on it (the tree's first form).
- Postgres allows no aggregate in a recursive step.
- SQLite's ranges, through JSON lists, are slow.
- Deephaven's SQL (experimental, Flight SQL) has no recursion, unnest, windows or outer joins.
- Deephaven's server refuses formulas outside its allow-list by default.
