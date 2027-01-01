# Comparisons through a navigation that reaches nothing (3 tests)

**What the rows named.** 3 wrong answers: `TQ_NotAnd_Hop`, `TQ_NotGt_Hop`, `TQ_NotLe_Hop`. `!($x.firm.size > 10)` left
out the people with no firm.

**What was wrong.** A navigation's value took its column's own type: a firm's size is always there, in the firm's
table. Reached from a person it may not be, and only an operand known to be optional is guarded in a negation.

**What changed.** A value read through an optional navigation is optional in every comparison:
- negated, or read as a value, it is guarded as an optional column is;
- two navigations that may both reach nothing are compared null-safe, as legend-engine's own SQL does
  (`nullSafeEqualsOperation`): two people with no address have the same address name;
- in a filter no null test is written for it: a row that is not there and a comparison that is false are one answer.

A second wrong answer stood beside it: `$x.name->in(<a query's names>)` was true of an object with no name where the
query had a row with none. An empty is in no list.

**The size of the SQL.** A null-safe comparison is longer than `=`, so three families of upstream's tests grow, five
shrink, and the whole is smaller (2,264,132 to 2,263,866 characters on DuckDB, 2,288,163 to 2,287,871 on H2):

| Family | DuckDB | H2 |
|---|---|---|
| `mapping::union` | +21 | +21 |
| `projection::functionvariables` | +63 | +63 |
| `milestoning::businessdate` | +43 | +47 |
| the five that shrink | -393 | -423 |

Legend-engine's own expected SQL for the `functionvariables` tests has the same null-safe comparison there.

**How the rows moved,** with the two entries that landed beside it (`filters-through-typed-joins.md`, 10 tests;
`model-to-model-transforms.md`, 19):

    before: features in scope 148: right in lite 129, refused 18, wrong 1; tests 6283: same 6105, refused 128, wrong 50
    after:  features in scope 148: right in lite 133, refused 14, wrong 1; tests 6283: same 6137, refused 99, wrong 47

All 3 are `same`.

**Tests.** `NullSemanticsTest`: `partitionContractThroughANavigation`, `aFilterThroughANavigationHasNoNullTest`,
`twoNavigationsThatReachNothingAreEqual`, `anEmptyIsInNoList`.
