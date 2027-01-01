# A value a row reads more than once, computed once (2026-12-21)

**Signed off:** the user, 2026-12-22: "Yes to all" (to "does the #423 design look right to you, so I can start
building step 1?"). What step 1 then had to do differently is listed under "Changed since the sign-off", and accepted
there.

## The problem

Lite writes a row's value out again at each place the row's computation reads it. The copies come from two places:

- **A `let`'s value at each read, and a user function's argument at each read of its parameter.** G½
  (`UserCallInliner`) substitutes them forward, since SQL has no call frame. The passes in the table below put some
  copies back together, but none puts a row's together on every database.
- **An operand a native's SQL writes more than once.** `erf`'s expansion (#107) reads its argument 77 times.
  ClickHouse's guarded date step writes its date and its amount twice (a range check, then the step), so a date built
  by steps on steps doubles at each one.

What the pricing spikes measured (2026-12-21; `docs/records/pricing-2026-12-20/spikes/`, its `BUGS.md` 2, 6 and 12):

- **Size and time.** Monte Carlo's inverse normal as a Pure function made 51,774 to 54,149 characters of SQL and ran
  1.8 to 5.9 times slower on DuckDB than the same steps written as columns (5,322 to 8,481 characters). At a million
  paths: European calls 999 ms against 448, Asian 6,837 ms against 3,860.
- **Refusals.** H2, Snowflake, Databricks, MariaDB, MySQL and MongoDB refuse `erf` of a computed argument; SQLite and
  BigQuery bind it once, and DuckDB writes it out. Every option formula computes its argument, and lite merges an
  `extend` into the `erf` that reads it, so the spike priced options on Snowflake and Databricks only after a
  `distinct()` made each argument a column.
- **Compile time.** Each `erf` call is about 5,500 characters. On Snowflake three calls took 27 to 42 s to compile
  against 1.5 to 6.6 s to run.
- **ClickHouse.** A schedule's dates are steps on steps: its statement was 48 KB. The spike's patch for bug 2, which
  makes each date's raise read its range check, grew it to 232 KB and 23.5 s of planning.

Each existing mechanism covers a part; none covers a row's value on every database:

| Mechanism | Where | What it computes once |
|---|---|---|
| `LetBinding.bindRepeats` (P1a) | the lowering | a repeat in the root's FROM-less select: constants, no row |
| `Fold.Budget`, `Fold.overCopied` | the lowering | a base's computed column copied into its readers; not a repeat inside one expression, nor a dialect's own copies |
| `SelectLayers` | DuckDB, SQLite, ClickHouse, H2, Postgres | the values of a chain with windows ("a chain of row values alone is the lowering's to lay out") |
| `CommonSubexpressions` | SQLite, BigQuery | a repeat, in a correlated scalar subquery: a form measured on those two alone (H2 reads no outer column there, measured for P1a) |

## The rulings it rests on

- **P1 of the lean SQL design** (`docs/LEAN_PRODUCT_SQL_DESIGN_2026_11_12.md` §5.1): "an expression the SQL needs more
  than once is computed once and read by name". P1a, the root's, is built. This is P1b for a value over rows, in the
  one form every database runs outside a recursion's step: a column. P1b's per-expression forms (a scalar subquery, a singleton list lambda)
  stay the design for a value inside a lambda.
- **Call by value.** A Pure `let` and argument are evaluated once ("lets bind eagerly, as Pure does", ruled
  2026-11-12). Computing once is Pure's meaning, and writing out was the deviation: no answer changes, no register row.
- **The laziness rule** (2026-11-12): a value that may raise is never moved ahead of its condition. P1b's wording:
  "bind a guard's OPERAND (evaluated anyway), never its guarded RESULT". Step 1 keeps the rule and goes past the
  wording: it computes a guarded result once, together with its guard.
- **The fold authority** (`Fold`): the one owner of the choice between copying a value into its readers and computing
  it at its own level, by one budget (`Fold.Budget`, 100 nodes a pass, as Calcite's).
- **Invariant 3:** the dialect owns all SQL rendering. A dialect states how many times its SQL writes an operand as
  data, as it states how it computes a Float literal (`SqlDialect.floatLiteralKind`, handed to the lowering by the
  planner). The lowering reads a number, never a spelling. This changes `Fold.overCopied`'s rule that a dialect's
  copies are "a spelling the lowering may not know".
- **The user, 2026-12-21:** "We should definitely fix all of these bugs"; on this design: "Yes do it - let's go!".

## The approach

One rule: **a value a row's computation writes more than once, whose copies cost more than the fold's budget, is
computed once, as a column of the rows it is computed over, and read by name.** The fold applies it today to an
extend's column: an over-copied column is computed at its own level and read through it (`Lowerer.isolate`). This
design widens what counts as a copy. It adds no MIR construct and uses the fold's budget. It has three steps:

1. **A repeat inside one select counts.** It is the last of the lean rules (`LeanRules`; the class is `OncePerRow`): by
   then the folds have brought a row's computation together, and the other rules have dropped the copies they can. In
   each select, equal values among the expressions it evaluates for a row (its filter, columns, sort keys, group keys
   and aggregates' arguments) are found by structure, as P1a finds them at the root. A value whose copies cost more
   than the budget becomes a column of a select below, and every copy reads the column. The largest saving goes first,
   until none pays. The column is computed on the rows that computed the copies:
   - **every row:** the column is the value;
   - **a CASE decides:** the column is the value under the same tests and NULL on the other rows
     (`CASE WHEN x > 0 THEN ln(x) END`), so it raises only where it did;
   - **a filter's condition:** the column is computed for the rows that pass the conditions before it. The conditions
     that cannot raise go first, as the databases themselves test them, so a row they drop computes nothing;
   - **the SQL does not tell which rows** (a later part of an AND or an OR inside an expression, a later default, a
     lambda, a window's argument, a column beside a QUALIFY): the copies stay.
2. **A native's own copies count.** Each dialect states, per function and operand, how many times its SQL writes that
   operand: `erf`'s expansion, ClickHouse's guarded date step, the functions SQLite's `REPEATING` set lists. This is
   the one contract the design adds, because those copies exist only in the dialect's text. The fold counts them too.
   A computed argument of `erf` then becomes a column, which every database takes, and the refusal goes (bug 6).
   `erf`'s own formula is layered the same way: its working values become columns, so it reads `x` about 6 times in
   place of 77 and each expansion is 3.5 to 4 times smaller at the same precision, by the estimate of #107's author
   (step 2 measures it). ClickHouse's raise can then read its date, the fix bug 2 needs, at no cost in size.
3. **Inside a recursion's step, one database at a time.** A column of a step's rows is a level over the recursion's
   own rows. DuckDB runs one: the spike's fastest SQL is written that way. Snowflake and SQLite refuse one (measured:
   "invalid Recursive CTE", "circular reference"). Steps 1 and 2 leave a step's SQL as it is. Step 3 gives a step's
   rows a level where the dialect states that its database takes one, measured lane by lane, starting with DuckDB.

**Never moved:**

- a value out of its condition: where only some rows evaluate it, its column has the same tests, and where the SQL does
  not tell which rows do, the copies stay, even for a value that looks unable to raise;
- a condition of several parts (an AND, an OR, a negation of one): DuckDB and SQLite stop at the part that decides it
  only where it is a test, and compute every part of a column (measured, 2026-12-22);
- a value holding an aggregate, a window or a subquery (each has its own level already), or guarded by a test that
  holds one;
- a fresh draw (`random()`, a generated id), or a value guarded by one;
- a value that reads a lambda's parameter (it is per element, not per row);
- a value that is no plain scalar (a list, a struct, JSON, a tagged value).

## What it will not do

- Change an answer or the words of a refusal. A test whose answer moves is a defect of the step that moved it.
- Compute once a value inside a lambda over a list (per element). That needs P1b's per-expression forms, measured per
  database, in a later design.
- Store a let of a whole relation read twice (`BUGS.md` 11 and 13): that is a design of its own (stored lets).
- Compute once in a join's condition reading both of its sides: no level holds both sides' rows before the join.
- Split a select whose source is read in its own shape (a pivot, a report, a payload's records, a list's elements),
  one that unnests beside its columns, or one that both groups and holds a window.
- Keep a deep chain of lets from being written out first. G½ writes every copy, and step 1 then puts them together, so
  a chain of six lets, each read ten times, still runs out of memory while it is planned, as today. Keeping a let shared
  from the inliner on is a later design.
- Retire `CommonSubexpressions` or SQLite's operand binding, which still serve values inside a lambda. Whether they
  can go is measured after step 2.
- Set anything on a database (the user, 2026-12-21: "In general I don't want to customize anything in databases").

## The proof

- **Answers:** every lane a PR runs, unchanged. H2's lane is watched for its planner, which a chain of levels once ran
  out of heap (W4, 2026-11-06). The cloud databases run by `run-cloud` on each step's final commit.
- **A focused test per rule** (`OncePerRowTest`):
  - a let and an argument read twice: computed once past the budget, copied under it;
  - a raising let in a branch not taken: still not evaluated;
  - a fresh draw: never shared;
  - a recursion's step: untouched by steps 1 and 2;
  - `erf` of a computed argument: planned and answered on H2 and SQLite (step 2, after #107 lands).
- **Size:** the product SQL size baseline (G3) moves down only, re-pinned with each step's date.
- **The spikes, measured:**
  - step 1: Monte Carlo's function form against its columns form, in characters and time
    (`docs/records/pricing-2026-12-20/compute-once-step-1.md`, with an option book, the cloud databases and random
    programs);
  - step 2: the options without the `distinct()`;
  - step 3: spike 5's bootstrap.

## Changed since the sign-off

What the user signed off is this page at 1f2ac28f7c. Building step 1 changed six things in it. The user asked what they
are and what accepting them costs, and then, 2026-12-22: "Yes do both, let's keep pushing" (to "shall I run #423's
cloud tests and the random programs on ClickHouse, MySQL, MariaDB and Trino, get its one review, and merge #423 into
main?").

1. **Where the rule runs.** It was to run after each pass of the lowering. It runs once, after them all: a value counted
   earlier may lose its copies to a later rule, and a column made earlier stops a later fold.
2. **A value only some rows evaluate** was to stay copied. It is computed once, under its own tests. The pricing
   formulas compute their logs and divisions inside CASEs, so most of their copies would have stayed.
3. **What the SQL does not tell stays copied,** even a value that looks unable to raise, and a condition of several parts
   is never a column.
4. **Only plain scalar values** become columns. A window's arguments, and the sources listed under "What it will not
   do", are left out.
5. **A filter's conditions that cannot raise go first.** One answer moves with it, on H2 alone: an AND written inside an
   expression, whose first part raises for a row its second part would refuse. H2 answered, because it tests the parts
   in its own order. It raises now where the first part is large enough to become a column, as Pure and the other
   databases do.
6. **A limit stated:** a deep chain of lets is still written out before it is put together.

No answer moved in those programs at the rule's own setting. They did find a bug `main` already has on MariaDB, which
tests a later filter before an earlier one (`BUGS.md` 22). This rule writes more levels, so it can meet that bug more
often: one program of 225 did, with the budget cut to a fifth. Its fix is for a PR of its own.

## Tier and landing

Tier 2 (`core/`). Three PRs, in order, each with its review (the merge flow, amended 2026-12-21):

1. this page and step 1;
2. step 2. Its `erf` part is done with no count of copies (2026-12-22, `2026-12-21-erf.md`): the lowering writes the
   formula, so step 1's rule sees what it reads. The count is for ClickHouse's date steps and SQLite's functions;
3. step 3.

Any answer that moves goes to the user before its PR lands.
