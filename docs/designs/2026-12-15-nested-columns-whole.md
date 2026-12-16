# Lists, structs, maps and Variants read whole from DuckDB's vectors (2026-12-15)

**Signed off:** the user, 2026-12-15: "Yes, let's pick raw vectors as long as we can get lists, maps, structs, json,
variant similar to the arrow version"

## The problem

Phase 6 reads DuckDB's vectors straight into the batch for numbers, text, decimals and timestamps. A list, a struct, a
map and a Variant still went cell by cell: one boxed carrier a cell, and for a Variant a parse and a re-write of every
document. Measured on a million rows, read and written as Arrow, median of seven, in milliseconds:

| Column | DuckDB's own Arrow export | Lite before | Lite now |
|---|---|---|---|
| list of three numbers | 26 to 27 | 234 | 26 |
| list of two texts | 67 | not measured | 69 to 76 |
| struct of a number and a text | 54 | not measured | 52 to 54 |
| map of text to number | 443 | not measured | 429 to 435 |
| Variant under a JSON slot | 109 to 116 | 771 | 126 |
| Variant under no slot | 109 to 116 | 214 | 112 |
| a class's instances, two properties | not measured | not measured | 37 to 40 |
| a class's instances, six properties, one a class | not measured | not measured | 137 to 143 |
| a property's values, numbers (`Class.all().age`) | not measured | 28 | 5 |
| a property's values, texts (`Class.all().name`) | not measured | 66 | 17 |

The last four rows are real plans (a class's instances are a struct a row on DuckDB, its identity fields beside its
properties); the others are hand-written statements under the plan's column types.

## The rulings it rests on

- The serving path's design (PR #294, `docs/designs/2026-12-14-serving-path-end-to-end.md`): one batch, the plan's
  types, "No emulator of a library, in any phase."
- The user, 2026-12-15, choosing the direct vector read over DuckDB's own Arrow export, on the condition quoted above.
- Register row S115: a Variant cell is the database's own JSON text, compacted, each number keeping the database's
  digits. That rule stands; this page only skips the read and the write where they would change no byte.
- Tenet 2 of the six: Java decides nothing about a value. Nothing here changes a cell; `Batch.get` answers the same
  carrier as before.
- Ruling D20 and register row S125: a timestamp column is written to Arrow in the unit its database holds it in.

## What moves

No cell moves: every cell is the cell the cell-by-cell read answers. One Arrow type moves, as D20 and S125 already
rule it. A many-valued DateTime column (a property's values, `Class.all().createdAt`) over a DuckDB `TIMESTAMP` was
a carrier column, so Arrow wrote it `timestamp[ns, UTC]` and refused an instant before 1678 or after 2261. It is now
read whole in the column's own unit, so Arrow writes `timestamp[us, UTC]`, as it already did for a relation's column,
and that refusal ends.

## The approach

- **The batch holds three more kinds of column**, in Arrow's layout: a list (where each row's elements end, and the
  elements a column of their own), a struct (a column a field) and a map (where each row's entries end, and keys and
  values a column each). A part is any kind of column, so they nest. `Batch.get` builds the carrier on demand, so the
  JSON and CSV writers, the tests and the judges read what they read before.
- **DuckDB's read plans each column once a statement**, part by part: whole where DuckDB holds the type in a layout
  the batch takes, else each cell as its carrier, as before. DuckDB may hold a list's elements apart in its vector, or
  a null struct over a field that is not null; those rows are read cell by cell (no statement tried produced either).
  A batch's text of more than 2 GB in one column is read cell by cell too.
- **The slot and DuckDB's type decide how a cell is read, never the column's multiplicity.** A value's many elements
  arrive one a row under their own slot (a property's values, a class's instances as structs), and a cell is decoded by
  its slot alone, so they are read whole as a relation's column is. Until this page a many-valued column was a carrier
  a cell under every slot.
- **A Variant under a JSON slot** is the text lite's writer writes for the document. `Json.CompactCheck` scans the bytes
  and says yes only where that text is the database's text, byte for byte; a batch whose cells all pass is taken whole,
  any other is read and written cell by cell, as before. A yes is never wrong; a no only costs time. A text the
  reader refuses is never a yes (a number whose exponent its exact decimal does not hold, `1e99999999999`, among
  them: the audit's finding, 2026-12-15), so it is refused as before, whatever the batch.
- **The Arrow writer writes those columns from their buffers.**

No existing mechanism does this: the batch had no column kind for a structure, so every structure had to be a carrier.

## What it will not do

- Pass DuckDB's Arrow through: the answer's types stay the plan's, on one road for every database and format.
- Change any other database's read: a JDBC driver's structure is still a carrier a cell.
- Read whole an object carried as JSON text: an object among a mix of values of other kinds (`[1, 'a', ^P(...)]`), or
  a self-referencing class past its second level. Its answer is Pure's spelling of the object without its identity
  fields, not the database's text, and no plan tried holds many of them. A class's instances themselves are structs
  on DuckDB and are read whole.
- Read whole a list of a fixed length (DuckDB's `ARRAY`) or a tagged column (a mix of number kinds): cell by cell.
- Change the JSON or CSV writers: they read cells.

## The proof

- `JdbcDecodeDuckDbTest`: 49 statements of lists, structs, maps, Variants and many-valued values read through DuckDB's
  JDBC driver (each cell decoded alone) and through the product's session, in batches of three rows and of a whole
  chunk: equal cells.
  And 39,000 generated and damaged documents: every one called compact is the text the cell read answers.
- `ArrowWriterDuckDbTest`: the whole columns written as Arrow and read back by pyarrow as the values the JSON rows
  spell; the same rows as carriers read back the same.
- `JsonCompactCheckTest`: 40,000 damaged documents, every one called compact written back as its own bytes.
- The corpus, the PCT lanes and the scorecards in CI.

## Tier and landing

Tier 2 (`core/`), audited at xhigh. One PR, stacked on phase 6 (#316).
