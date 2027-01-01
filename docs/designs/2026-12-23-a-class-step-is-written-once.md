# A step that reads a class is written once in the SQL, and a join reads a step directly (2026-12-23)

**Signed off:** the user, 2026-12-24: "Yes do it", to "Do you approve all four?", of which the first was "Merge the lite
fix (#472) once it is up to date with `main` and re-checked."

## The problem

A step that a program names and reads twice (a `let` of rows) is written once in the SQL, and its reads name it. If a
class query is anywhere in the step, it is written out again at each read, and steps that read steps multiply:

| Steps over `Person.all()`, each joined to the one before it | The SQL | Reads of the table |
|---|---|---|
| 4 | 2,434 characters | 16 |
| 8 | 54,927 | 256 |
| 12 | 1,147,989 | 4,096 |

This is the first half of bug 28 of the list the pricing spikes made (`docs/records/pricing-2026-12-20/spikes/BUGS.md`),
and dunstanm's #108 asked for it before that. It now shapes the pricing library. The library reads one class,
trade-capture's `TradeVersion`, for a trade's side and status, whose codes only its mapping knows. Read first, where it
belongs, it made the library's SQL 1.8 million characters. So it is read last, in two places, and two flags travel
through the steps before it. The last step of a book's scenarios then cannot start from a step that is kept: with the
library's next product added, DuckDB runs it on one core.

## The rulings it rests on

- **A `let` binds one value** ("lets bind eagerly, as Pure does", 2026-11-12).
- **A relation read twice is written once** (`lowering.SharedRelations`, 2026-11-04). This is that rule for the
  relations it missed.
- **The product's SQL only gets shorter** (goal G3).
- **The bug list:** "We should definitely fix all of these bugs" (the user, 2026-12-21).
- `2026-12-22-planning-visits-once.md` left this out: "Fixing that changes SQL, so it is a design of its own."

## The approach

1. **The resolver remembers what each relation became** (`StoreResolver.resolveNode`). It turns a class query into a
   query of its table, and did so at each read, so the lowering met a new object each time and could not see one
   relation read twice. It remembers by the relation and by the context it was read in, its mapping and its runtime:
   one step can be read under two mappings, and is then two.
2. **A join reads a shared step directly** (`lowering.SharedReads`). Where a side of a join only picks and renames a
   step's columns, `(SELECT t1.a AS b FROM __let0 AS t1) AS t2`, the side is now `__let0 AS t1`, and `t2.b` is `t1.a`.
   A side that does more, or that a `*` reads, stays, and so does a lateral join's right side, which SQL takes only as a
   query. Without this, writing small steps once made one family of legend-engine's tests 2% longer on H2, with 51 nested
   selects where it had 39. With it the family is 14% shorter, with 27.
3. **A statement's own steps are not steps it lacks** (`FrameCtes.referenced`). A statement that reads an earlier
   answer checks that every step it names is defined, and forgot the ones it defines itself. One of legend-engine's
   tests met that once its row was written once.

## What it gives

- **The twelve steps above** come to 1,246 characters and one read of the table, and plan in 0.01 s in place of 1.9 s.
- **Two families of legend-engine's tests** get shorter SQL on DuckDB and H2, by 1% and by 14%. No other family moves, and
  no test of lite's own.
- **The pricing library gets shorter as it is,** and its next product, cashflows that another system booked, fits below
  today's length. With that product in it, the trade's side is read first, with the rest of the trade, and the flags go:

| SQL on DuckDB | Today | With this change | And with booked cashflows |
|---|---|---|---|
| A book's values | 81,515 characters | 80,177 | 79,807 |
| Its values and deltas | 102,605 | 100,951 | 100,104 |
| Its values under scenarios | 116,592 | 112,304 | 108,957 |

- **Scenarios stay fast.** Two years of past days on a book of 10,000 swaps take 1.1 to 1.4 s with booked cashflows in the
  library. Without this change they take 2.5 to 3.5 s.

**What changes for other programs:** one that reads a class-based step twice gets it once, as it already does for a
table's. A database that works such a step out whole before its reads (PostgreSQL does) then does so for these too, so a
filter on one read no longer reaches into it.

## What it will not do

- **Change an answer, or make any SQL longer.** A test that shows either is a defect of this change.
- **Fix the other half of bug 28.** A step read inside a filter is still written inside that filter, at each read.
- **Read a table directly in the same way.** A side that renames a table's own columns stays as it is.
- **Find two queries that are alike.** Only a step the program names is one step.

## The proof

- **`LetSharingTest`**, on DuckDB, H2 and SQLite: forty steps over a class query, each reading the one before it twice
  (joined, grouped, windowed, in a union), written by the query and by a function, read the table once, and three give
  the right rows. With the first part taken out, it never plans. One step read under two mappings gives each mapping's
  rows; remembered without the mapping, it gave wrong ages, and the test said so. A lateral join over a step gives its
  rows on DuckDB and SQLite; H2 has none.
- **`SharedReadsTest`:** each kind of join, a side on the left and on the right, a query inside that reads it, and the
  sides that must stay, a lateral join's right among them.
- **`FrameCtesTest`** for the third part.
- **Every lane a PR runs,** with no answer moved and no SQL limit risen; those that fell are lowered.
- **The pricing library's own answers** against QuantLib, before and after.

## Tier and landing

Tier 2 (`core/`). One PR, with its review. The pricing library's part lands after it, with booked cashflows.
