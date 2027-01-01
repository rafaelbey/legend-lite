# Relation assertions (no row of the corpus's)

**What was missing.** A test may expect a table, `=> Relation #{ name, age ... }#`, in a function's test, a mapping's or
a service's. The runner refused it by name. The corpus writes none; legend-engine's own examples do.

**What changed.** The expected table is read into the JSON the answer reads back to, and compared as an `EqualToJson`
is, as legend-engine's `RelationResultHelper` does: rows in any order, each cell read by its column's type, `null` and an
empty cell null. A legacy TDS states no types, so its cells are read by what they look like, and the text `007` expected
of a String column is the number 7, which is not equal to it. Legend-engine answers so, and lite with it. A blank line is a row of nulls, but the one the closing `;` stands on.

**What is left.** The corpus has no Relation assertion, so nothing there holds this but its test. A service's test that sets
one beside another kind, in the default format, is skipped by name as any table in that format is. A cell the CSV reader
looks past is refused.

**Tests.** `RelationAssertionTest`, its verdicts legend-engine's.

**The edges, each as legend-engine 4.145.0 answers it.** A number is any text Java reads as one, a whole number of 19 digits
too. A `String` a function answers is read as JSON. A test of Relation assertions alone reads its answer raw, whatever format
it names or none. One on a graph fetch fails. A cell with a backslash, or a quote that does not close with it, is refused by
name: the CSV reader there looks past the cell.

**The parser, found by the test's own models.** A service's or a mapping's expected table that starts on the line of its
`#{` was given a span one line short of legend-engine's: lite took the line before the `;`, which is right only where the
table starts on the next line. Both now take the rule a function's test already had, the span of the table read again from
the brace (`MappingProtocolParser.assertionSpan`), and a data space's sample values with them.

