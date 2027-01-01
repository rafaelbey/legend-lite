# `&&` and `||` stop at the side that decides them, wherever they are read (2026-12-30)

**Signed off:** the user, 2026-12-30: "Yes" (asked: "Do you sign off the `&&` / `||` design, including the size
pins rising by the amounts above?").

**Since then, 2026-12-30** (the last section says what and why): a reading of a group's key is written as the key is;
a form that wrote each side once was tried twice and withdrawn twice.

## The problem

Pure reads `a && b` from the left and stops at the side that decides it: where `a` is false, `b` is never worked out.
People write guards that way:

    $x.age->isNotEmpty() && ($x.age->toOne() > 18)
    ($x.n != 0) && ((100 / $x.n) > 5)

Lite writes SQL's `a AND b`, and SQL promises no order. A database stops at the deciding side only where the AND is a
**test**: a filter, a join's condition, the test of an `if`. Where it is a **value**, DuckDB and SQLite work out both
sides, and the guarded side raises for the very row the guard refused. On `main`, for the second guard above over a row
with `n = 0`:

| Where it is read | DuckDB | SQLite | H2 |
|---|---|---|---|
| a filter (of a class, of a relation, on a mapped class's property), the test of an `if` | answers | answers | answers |
| a column (`project`, `extend`, a derived property, a mapped class's line) | **Division by zero** | **Division by zero** | answers |
| a value of a graph fetch (a derived property, a line of a class mapped in Pure) | **Division by zero** | answers | answers |
| a rule's verdict in a checked fetch | **Division by zero** | **Division by zero** | refused, for a list |
| under a `!` | **Division by zero** | **Division by zero** | answers |
| a lambda over a list (`map`, `filter`, `exists`) | **Division by zero** | answers | answers, or refused for a list |
| a sort key, a group's value | **Division by zero** | raises or answers | answers |

`||` is the same with the sides' roles turned. It is a fault of today's product, in any query, and it is why the rules of
a checked fetch's source wait (`docs/records/parity-program-2026-12-23/model-to-model/step-3/PLAN.md`): a rule's
verdict and a mapping's line are values.

**Read in the pinned sources:**
- legend-pure: `and` and `or` are handed their sides unevaluated and stop at the first that decides
  (`legend-pure-runtime-java-engine-interpreted/.../natives/grammar/_boolean/operation/And.java` and `Or.java`:
  `deferParameterExecution`, the loop that returns at the first false or true); compiled, they are Java's `&&` and `||`
  (`legend-pure-runtime-java-engine-compiled/.../_boolean/operation/And.java:32`, `Or.java:32`).
- legend-engine's model to model writes them as Java's `&&` and `||` too
  (`core_external_language_java_conventions_essential/grammar/boolean.pure:90-91`, `metamodel_factories.pure:1783-1790`).

**Measured on DuckDB 2.0.1 (lite's), 6 million rows, one in a thousand refused by the guard:** it stops at the deciding
side in a WHERE, a join's ON, a HAVING, a QUALIFY and a CASE's WHEN, with a costly guard first too; it works out both
sides of a column, and of an AND under a NOT even inside a WHERE.

## What stands

- **The laziness rule** (2026-11-12): a value that may raise is never moved ahead of its condition. Its test is
  `LetBinding.canRaise`.
- **Compute once** (`docs/designs/2026-12-21-compute-once-per-row.md`): a filter's conditions that cannot raise go
  first, and a condition of several parts is never made a column, because the databases "stop at the part that decides
  it only where it is a test" (measured there, 2026-12-22). This design is the other half of that sentence.
- **Invariant 3a:** the SQL data is closed. A CASE is in it already, and a CASE's tests are the one place where SQL
  promises an order.

## The approach

One rule: **an AND or an OR that is read as a value, with a side after the first that can raise, is written as a CASE
whose test is the sides before it.**

    a AND b   is written   CASE WHEN NOT a THEN FALSE ELSE a AND b END
    a OR b    is written   CASE WHEN a THEN TRUE ELSE a OR b END

- **No answer moves but a raise that becomes Pure's answer.** On every row where nothing raises the CASE gives what the
  AND gave, a NULL side included (`a` NULL still gives `NULL AND b`).
- **A guard that is TRUE or FALSE by its form is written once** (`IS NULL`, `IS NOT NULL`: `isEmpty()` and
  `isNotEmpty()`): `CASE WHEN a THEN b ELSE FALSE END`.
- **A chain is one list of sides, however its pairs are nested.** `a && b && c` has three sides, so a guard is written
  twice and never more. (Found when it was built: read a pair at a time, each pair wrote the pair inside it twice, and
  one recorded statement of five sides grew from 12,000 characters to 56,000.)
- **"Can raise" is the laziness rule's own test,** `LetBinding.canRaise`. No second list.
- **Where no later side can raise, nothing is written differently.** The text of every such query stays as it is.
- **A test stays an AND:** a filter's, a HAVING's, a QUALIFY's, a join's condition and a CASE's WHEN, and each side of
  an AND or an OR that is one. The rules that read a filter's parts (`KnownConditions`, the conditions that cannot raise
  first, `OncePerRow`) read them as today.
- **A reading of a group's key is written as the key is.** A database knows a reading of a key by how it is written.
  A key that gets the CASE, read again by the HAVING or by an `if`'s test, was left the AND there, and DuckDB and H2
  refused the statement ("must appear in the GROUP BY clause"). So among what a select reads of its groups (its
  columns, its HAVING, its QUALIFY, its sort keys), a test that is one of its keys is written as that key is. Its
  filter and its source are read before it groups and stay tests.
- **Where it runs:** one rule of the lowering's last list (`LeanRules.of`), on the finished statement, before the rule
  that counts a value's copies. Only there is it known whether an AND is a test or a value: the folds move a column
  into a filter and back. A first attempt wrote the CASE where `&&` is lowered (#766's third round, set aside): it
  reached filters too, and three pinned tests of the rules above failed.
- **Not in a dialect.** A dialect writes SQL and rewrites nothing (the layer table). H2 would not need the CASE; every
  other database either needs it or does not say. One lowering keeps a plan the same data everywhere.

## What it will not do

- **Change a filter.** `filter(x | ((100 / $x.n) > 5) && ($x.n != 0))` answers on DuckDB and H2 where Pure raises for
  `n = 0`: the database picks the order, and compute once puts the condition that cannot raise first. As today.
- **Guard the first side.** `((100 / $x.n) > 5) && ($x.n != 0)` as a column raises, as Pure does.
- **Touch `if`.** Its branches are a CASE already.
- **Set anything on a database** (the user, 2026-12-21: "In general I don't want to customize anything in databases").

## What moves

- **Answers:** the trial, asked all 3,952 recorded questions of `core/src/test/resources/worked-answers/`: one answer
  moves, `mapped-checked`'s `ownguardJ`, from "Cannot cast a collection of size 0 to multiplicity [1]" to its objects
  and their defects, recorded again here (the file landed with pull request #766). The table above: every row answers
  on DuckDB, SQLite and H2 alike (22 questions, three databases).
  A test's answer moving to the right one (the user, 2026-12-29: "moving to correctly answered always good").
- **Size: pins rise, which is the user's to agree.** A value that gets the CASE grows by its guard written a second
  time (the price of changing nothing where a guard is NULL). Measured on the trial:

  | Pin | Grows by |
  |---|---|
  | the size baseline (`lean-sql/baseline.tsv`), a filter's family: the usual guard in a list's filter | 26 to 52 characters, 0.2% to 0.5%, on each database |
  | the size baseline, a select's family | 52 characters, 0.2% |
  | the size baseline, `size`: objects compared inside a list's lambda, their values read by a cast that can raise | 2.8% on DuckDB, 3.2% on SQLite |
  | the pricing model's four statements (`PricingValuesTest`): two date tests whose later side holds a cast | 280 to 288 characters each on DuckDB, 0.3% to 0.5%. **Measured when it was built:** 326 to 334 on SQLite (0.2% to 0.3%) and 404 to 412 on Postgres (0.3% to 0.6%), whose text for the same guards is longer |
  | **found when it was built, and not in the page the user signed:** the census of casts and cases (`lean-sql/cast-case-census.tsv`), the cases an operator writes | 70 to 72 on each of the 11 databases: the two CASEs of the size baseline's filter, counted there as characters |
  | **found when it was built:** the corpus's size baseline (`rcorpus/lean-sql-baseline.tsv`), one family of 184 statements, `meta::relational::testDataGeneration::tests` | DuckDB: 4,928 characters, 0.57% (repeated characters 1.58%, the plan 1.43%); H2: 5,520 characters, 0.64% (repeated 1.75%, the plan 1.43%). No other family of the corpus moves |
  | **found when it was built:** the PCT relation suite's judge statements (`channelb/ratchets.tsv`) | 52 characters of 1,162,907; the plan 390 of 21.3 million |

  **Two more files move that are no size pin** (found when it was built):
  - `SqlFnSortedTest`'s list of who reads `IS_NULL` gains `SidesInOrder`, with its dated note: the rule reads a guard
    that is a test of a NULL to write it once, and writes none.
  - The edge corpus's H2 record (`edge/corpus_h2_host_judge-host.tsv`) holds two tests that fail before and after, for
    a statement H2 does not parse; their rows record the statement, whose text changes. Its condition is the worst
    case measured: `(a AND b AND c AND d) OR (e AND f AND g)`, every side a comparison of two results, grows from about
    6,000 characters to about 15,700. **A guard that is itself an AND or an OR with the CASE is written four times:**
    the growth doubles with each level of one inside another's guard, and never with a chain's length.

  Each rises with a dated note that names this design (2026-12-30, in the commit that moves it: the files hold no
  notes). No statement with no such value changes by a character.

## The proof

- **A focused test per placement** (`SidesInOrderTest`): a column, an argument, under a NOT, a lambda's body, a rule's
  verdict are a CASE; a filter, a join's condition, an `if`'s test and an AND with no raising later side are the AND
  they were; a guard that is TRUE or FALSE by its form is written once; a chain is one list of sides however its
  pairs are nested; a group's key read by its HAVING, its QUALIFY or an `if` is the key's own CASE, and its filter is
  not.
- **The three pinned tests of the rules that stand** keep their pins (they pass on the trial, with the lowering's
  other 311 tests):
  `ScaleCostsDuckDbTest.aGuardKeptForARootsCheckIsLeftOutWhenTheCheckIs`,
  `KnownConditionsTest.aNotNullTestIsLeftOutOnlyWhereNoOtherConjunctMayRaise`,
  `OncePerRowTest.aConditionsAndIsNeverAColumn`.
- **Recorded answers** (`sides-in-order`, on DuckDB, H2 and SQLite): 20 of the table's 22 questions (the two whose
  first side raises are left out, raising before and after); six of a group's key read again, by a filter, by a filter
  with a second condition, by an `if`, by a sort; six over a table that leaves an age and a flag NULL, and nine of an
  object that is not there and of a mapping's own `and(...)` and `or(...)`, all fifteen answering as `main` does.
  Eight are on H2's floor: four for a list that lite's H2 dialect does not write yet, four where H2 does
  not know a key's reading beside a second condition or under an `if`, as on `main`.
- **The cloud databases:** `run-cloud` on the final commit.

## Tier and landing

Tier 2 (`core/`). One pull request, with its review. Then the next piece of the model to model plan's order: a rule
that raises is written as a defect, and the source's own rules are switched on.

## Since the sign-off (2026-12-30)

The review of the pull request found two faults. Both are fixed in it.

**A group's key and its readings were written differently.** The key, a value, got the CASE; its copy in the HAVING or
in an `if`'s test, a test, did not. Six queries that answer on `main` failed on DuckDB, for one:

    ->extend(~k: r|($r.id > 1) && ((100 / $r.id) > 30))->groupBy(~[k], ~n: r|$r.id : c|$c->count())->filter(r|$r.k->toOne())

The rule is "The approach"'s: a reading of a key is written as the key is.

**A form that wrote each side once was tried twice, and is withdrawn.**

    a AND b   was written   CASE WHEN a THEN b ELSE FALSE END

A CASE's test reads a guard that is NULL as not true, so this form answers FALSE where the AND answers NULL. In
lite's SQL a NULL is how a value is not there, and an `&&` has to pass it on:

- **First,** it was put in on the claim that lite's SQL holds every side TRUE or FALSE. It does not: a comparison of a
  computed value is NULL where its input is missing (`($x.age + 1) > 5` is written `AGE + 1 > 5`), and so is a Boolean
  column with no value. Under a `!` a filter kept rows it had dropped
  (`filter(x|!((($x.age + 1) > 5) && ((100 / $x.id) > 20)))` over five rows: 2 and 5 on `main`, 2, 4 and 5 with it).
- **Then** the user was shown that cost as one of rows whose data breaks the model's `[1]`, and chose the form for
  its size (2026-12-30: "Okay your recommendations for both"). What they were shown was not all of it, and the review
  of that commit found the rest: **a NULL guard is also an object that is not there.** `$x.firm.good`, a derived
  property that holds such an `&&`, read for a person with no firm, answered `false` where `main` and Pure answer
  nothing; `->isEmpty()` of it kept no row where it had kept that person, and a count of it gave 5 for 3; a mapping's
  own `and(...)` of a property that may be missing did the same. On data that keeps its model, on DuckDB, H2 and
  SQLite. The commit is reverted, and nine recorded questions hold these answers (`sides-in-order`, model `o`).

The form is the one signed: it changes when a side is worked out and never what the AND or the OR answers, and its
price is the size table above. To read the guard once and keep its NULL, SQL has one form, a CASE over an operand
(`CASE a WHEN TRUE THEN b WHEN FALSE THEN FALSE END`), which lite's SQL data does not hold: a piece of its own, if the
size ever calls for it (`docs/records/parity-program-2026-12-23/FOLLOW-UPS.md`).
