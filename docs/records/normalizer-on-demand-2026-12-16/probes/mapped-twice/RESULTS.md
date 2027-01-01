# A property its set maps twice: legend-pure, legend-engine and lite, run 2026-12-18 and 2026-12-19

The fourth audit of PR #336 found that lite refused a property routed twice to one set in one placement of the two
lines and still answered in the others. So every placement was written as a model and asked of the three, before
anything was built. The sixth audit found a placement the first 24 did not hold, the two lines with a line to
another set between them: four more models (`n1` to `n4`), run the same way.

- **The models:** `generate.py` writes the 28 beside any directory (`python3 generate.py <dir>`), each the seeded
  model of `../engine-queries/d14_routed_twice_two_joins.pure` with a third firm (id 30, so the join by age finds
  one for Ann) and the person's and the firm's class mappings as its row below writes them. `@A` is
  `PersonFirm(PERSON.FIRM_ID = FIRM.ID)`, `@B` is `PersonFirmByAge(PERSON.AGE = FIRM.ID)`. Ann is 30 and of firm 1
  (Acme), Bob 40 and of firm 2 (Bolt), Cy 50 and of none.
- **legend-pure 5.99.0:** the compile verdict. For the first 24, by lite's record of its rule
  (`MappingReferences.once`, each shape of which was run through legend-pure's own compiler: `../three-compilers/`,
  the probes `s2` and `d1` to `d15`). For `n1` to `n4`, and `y0` and `y1` beside them as controls, by legend-pure's
  own compiler (`//tools/reference:pure_probe`, 2026-12-19; the models without their connection and runtime, which
  it does not read).
- **legend-engine 4.145.0:** plan generation and the plan run on H2 2.1.214, through the engine runner's classpath
  (a scratch main, not committed). Its answer to every query of `requests.tsv` on every model is kept as data:
  `engine-answers.tsv` (468 cells; the last five queries were asked of the embedded models alone).
- **lite:** each query at legend-engine's door, in legend-engine's edition, on `main` (`882b7d5a`) and on this
  build (a scratch runner, not committed). The build's own tests hold the same placements
  (`MappingCheckedByEditionTest`, `RefusalInvariantTest`).

## What each said of a query that reads the property

Every model compiles on legend-engine, and on lite in legend-engine's edition. On legend-engine and on `main` a
query that does not read the property answers the same rows, in every row below. "As `main`" is every query's
rows, cell by cell (the two runs compared, 2026-12-19): this build does not refuse a class's property mapped
twice at the query (below). In lite's and legend-pure's editions its compile check refuses each mapping the
legend-pure column refuses, but `n4`.

| probe | the lines | legend-pure | legend-engine | lite on `main` | lite, this build |
|---|---|---|---|---|---|
| `y1` | `firm: @A, firm: @B` | refuses the mapping | **the last line's join alone:** Ann, Thirty | the first line's: Ann, Acme. **Other rows** | as `main` |
| `y1r` | `firm: @B, firm: @A` | refuses | the last line's: Ann, Acme | the first line's: Ann, Thirty. **Other rows** | as `main` |
| `y1s` | `firm: @A, firm: @A` | refuses | one join: Ann, Acme | the same rows | as `main` |
| `y2` | `firm[w_Firm]: @A, firm[w_Firm]: @B` (the root set by its id) | refuses | the last line's | the first line's. **Other rows** | as `main` |
| `y3` | `firm: @A, firm[w_Firm]: @B` | refuses | the last line's | the first line's. **Other rows** | as `main` |
| `y4` | `firm[f2]: @A, firm[f2]: @B` (a set that is not the root) | refuses | a projection: **either join's rows** (Ann twice: Acme and Thirty). A graph: fails ("... an element at offset 0 where the collection is of size 0") | the projection: the same rows; the graph fails in the database ("Scalar subquery contains more than one row") | as `main` |
| `u1` | `firm[f1]: @A, firm[f1]: @B, firm[f2]: @A` (the firm a union of `f1`, `f2`) | refuses | **no firm for Ann:** Ann, null; Bob, Bolt | Ann, Acme; Bob, Bolt. Both lines' joins are read; the second, by age, reads `f1`'s rows, which the filter leaves firm 1 alone, so it finds no firm for Ann (firm 30 is in `f2`). **Other rows** | as `main` |
| `u2` | `firm[f1]: @A, firm[f1]: @A, firm[f2]: @A` | refuses | Ann, Acme; Bob, Bolt | **Ann twice**; the graph fails in the database | as `main` |
| `u3` | `firm: @A, firm: @B`, the firm a union | refuses | fails ("Found unexpected Operation set implementation for w_Firm on properties firm,firm") | the first line's join: answers | as `main` |
| `x2` | the root set extends a set with `firm: @A, firm: @B`, and has no line for the firm | refuses (the parent's lines) | the last line's | the last line's: the same rows | as `main` |
| `x6` | the root set extends a set with `firm: @A`, and has `firm: @A, firm: @B` itself | refuses | the last line's | the last line's: the same rows | as `main` |
| `x3` | the parent has `firm: @A, firm: @B`, the child `firm: @A` | refuses (the parent's lines) | the child's line: Ann, Acme | the same rows | the same rows: the child's one line replaces the parent's two |
| `x1` | the parent has `firm: @A`, the child `firm[w_Firm]: @B` | **compiles** (it counts a set's own lines) | the child's line: Ann, Thirty | the parent's line: Ann, Acme. **Other rows** | as `main` |
| `x1b` | the parent has `firm: @A`, the child `firm: @B` | compiles | the child's line | the same rows | the same rows |
| `x4` | the parent has `name: PERSON.NAME, name: PERSON.BORN_TEXT`, the child no line for it | refuses | refuses the query ("Found 2 property mappings found for: "name" in "c0"") | the last line's value: **a wrong answer** | refused where the name is read, as legend-engine; any other query answers |
| `x5` | the same parent, the child `name: PERSON.NAME` | refuses | the child's line | the same rows | the same rows |
| `e1` | `firm ( legal: ..., addr: @PA, addr: @PB )`, the firm embedded, its address joined twice | refuses | a projection: **both joins' rows** (Ann twice: Oslo and Lima); a graph: **the last join's alone** (Ann, Lima) | the first join's, in both: Ann, Oslo. **Other rows** | as `main` |
| `e2` | `firm ( legal: ..., addr: @PA, addr: @PA )` | refuses | one join | the same rows | as `main` |
| `e3` | `firm ( legal: PERSON.NAME, legal: PERSON.BORN_TEXT, addr: @PA )` | refuses | refuses the query ("Found 2 property mappings found for: "legal" in "w_Person_firm""); the address answers | the last line's value: **a wrong answer** | the same as legend-engine: refused where the legal is read, and the address answers |
| `n1` | `firm[f1]: @A, firm[f2]: @A, firm[f1]: @A` (the firm a union of `f1`, `f2`; a line to the other member between the two) | **compiles** | the firm once: Ann, Acme; Bob, Bolt | **Ann twice**; the graph fails in the database | as `main` |
| `n2` | `firm[f1]: @A, firm[f2]: @A, firm[f1]: @B` | **compiles** | **no firm for Ann:** Ann, null; Bob, Bolt | Ann, Acme; Bob, Bolt, as `u1`: both lines' joins are read, and the second finds no firm in `f1`. **Other rows** | as `main` |
| `n3` | `firm: @A, firm[f2]: @A, firm: @B` (two sets of the firm's, no union) | **compiles** | the last line's join alone: Ann, Thirty; Bob, none | the first line's: Ann, Acme; Bob, Bolt. **Other rows** | as `main` |
| `n4` | `firm ( legal: PERSON.NAME ), firm[f2]: @A, firm ( legal: PERSON.K )` | refuses, by another rule ("Duplicate mapping found with id: 'w_Person_firm'") | a projection: the last embedded line's column (Ann, "a"); a graph: fails ("Cannot cast a collection of size 2 to multiplicity [1]") | the projection: the same rows; the graph answers | as `main`. lite compiles it in every edition: an embedded mapping's id used twice is a named gap |

The controls (`y0`, `y0b`, `u0`, `x0`, `e0`: one line each) answer the same rows on legend-engine and on lite, but
`e0`'s two filters (below).

## What it comes to

- **legend-engine has no one reading of a class's property mapped twice.** By where the two lines stand it reads
  the last line's join, either join's rows, no firm, both joins' rows in a projection and the last's in a graph of
  the same mapping, or fails. A data type's property it refuses, plainly.
- **legend-pure refuses the mapping where the second line follows the first for its set, and not otherwise.** It
  keeps one line a property and compares each new line with that one alone
  (`RelationalInstanceSetImplementationValidator.validatePropertyMappings`), so two lines to one set with a line
  to another set between them compile (`n1`, `n2`, `n3`).
- **lite on `main` had another reading for each:** the first line's join where legend-engine reads the last's,
  both lines' rows where the lines name a set that is not the root (a union's member: each row twice for a line
  written twice), the last line's value of a data type's.
- **This build refuses a data type's property with two lines where a query reads it,** naming it, and any other
  query answers, as legend-engine refuses it (`x4`, `e3`, the probe `s2`). The count is lite's own: any two lines
  of the property in the set.
- **This build does not refuse a class's property mapped twice at the query: it answers as `main` does, which is
  neither upstream's answer. A known fault, pinned by name** (`MappingCheckedByEditionTest`:
  `aClassPropertyMappedTwiceIsStillAnswered` for the person's own lines, the `y`, `u`, `n` and `x` rows and a
  property embedded twice; `aClassPropertyMappedTwiceBeyondItsOwnSetIsStillAnswered` for `e1`, `e2` and a union's
  member reached through routes). PR #336 built the refusal three ways
  and an audit failed each (the record's section 12): on the binding, which a filter asking whether the firm
  exists and a union do not read; by leaving the property out of its set, which a union reached through routes
  read as a member that does not map it; and on the whole set, sound for every reader but counted as legend-pure
  counts, which misses `n1` to `n3`, and refusing every query on the set where legend-engine answers. It is the
  next change: lite's own count (two lines of one property to one set, wherever they stand) and a refusal on the
  property that every reader raises.
- **A set that extends another** (`x1`): legend-pure counts a set's own lines and legend-engine reads a set's own
  lines before its parent's; lite merges a child's lines into its parent's by property and set named, and reads
  the parent's join there: other rows than legend-engine's, on `main` too. Merging by property is fidelity (the
  plan's step 3).

## Found on the way, on `main` too, and no part of this change

- `e0`, the clean embedded model: a filter that asks whether the embedded firm's address exists
  (`$p.firm.addr->exists(...)`, `->isNotEmpty()`) fails in lite ("resolver bug: undemanded navigation ... STRIPPED
  join slot 'addr'") where legend-engine answers. A projection and a graph through the same join answer.
- `x1`, above: the extends merge by property and set named.
- A class's property mapped twice, above: every row of the table marked "other rows", and `u2`'s and `n1`'s rows
  twice.
- A union of a member that joins a class and a member that embeds it reads the joining member's as NULL (the
  sixth audit of PR #336, its own run; not one of these models).
- A class's root set the expansion withholds, for a shape it does not read, is answered from the class's other
  set where it has one (found while a withheld set was tried as this rule's refusal: `x1` and `x6` answered the
  parent's join).
