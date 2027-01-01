# Answers that were wrong with no error (16 tests)

**What the rows named.** 33 tests whose answer differs from the calculator's where legend-engine's does not. 12 of them
are differences already ruled or recorded: a Float's digits (10, register row S20) and `toDecimal` (2, S423). Of the
other 21, 16 are right now.

**What was wrong, and what changed.**

- **`substring` in a service test over a relation (9).** Legend-engine's test runner plans such a query with
  `CORRECT_SQL_SUBSTRING_INDEXING`, so the indexes mean what Pure says they do; over a legacy TDS it does not. Lite's
  runner now writes the same flag in the query (row S130).
- **A path into a JSON column (3).** `extractFromSemiStructured`'s path (`legs[0].hop`, `["desk info"]["book.code"]`)
  was read as the name of one key, so any path but a single name answered null. It is read step by step, as
  legend-engine reads it (`parseSemiStructuredPathNavigation`, `dbExtension.pure`), and one that cannot be read is
  refused.
- **`!=` and `<>` in a store (2).** A store's comparison is the database's own: neither equal nor unequal to a null.
  Lite read both as Pure's `!(a == b)`, which is true of one null, in joins, filters, views and property expressions.
- **A constraint's external id in a checked fetch (2).** It was always null.

**What is left.**

- `CK_LineChecked` and `CK_LineBasketDefects`: a checked fetch does not look at the constraints of the objects below the
  one it fetches, unless the tree has them.
- `TQ_NotAnd_Hop`, `TQ_NotGt_Hop` and `TQ_NotLe_Hop` were left here, and are right since: `negated-navigations.md`.

**Tests.** `ServiceTestSubstringTest`, `JsonMappingIntegrationTest.PathTests`, `DynaFunctionIntegrationTest`
(`testNotEqualOverNull`), `GraphFetchCheckedIntegrationTest` (`aDefectHasWhatItsConstraintSays`).
