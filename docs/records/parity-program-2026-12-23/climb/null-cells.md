# The word `null` in a test-data cell

**What the rows named.** 21 semi-structured tests, behind their first cause: "the table PERSON_SCHEMA.PERSON_TABLE's
column MANAGERID is INTEGER, and its data holds 'null', which is not one".

**What legend-engine does.** Its loader quotes a text, date, date-time or semi-structured cell and pastes any other as it
is written (`convertValuesToCsv`). Run on DuckDB, one service a column type:

| the cell `null` in a column of | legend-engine |
|---|---|
| INTEGER, BIGINT, DOUBLE, DECIMAL, BIT (`NULL` and ` null ` in an INTEGER too) | null |
| VARCHAR, CHAR | the text `null` |
| DATE, TIMESTAMP | the load fails: no date |
| the cell `lots` in an INTEGER | the load fails |

**What changed.** Lite loads the word as null in a number's, a bit's and a time's cell, which it refused; the time's is by
legend-engine's source, not run. Every other cell is as before, a date's still the database's to refuse. The seed text lite
writes as legend-engine's (`setUpDataSQLs`) follows it for numbers and bits (it writes no time), and so does the comparison
of generated test data (`assertTestData`), there in the one spelling `null`: legend-engine compares the inserts' texts.

**The tests.** `RowLoadCellsTest`, `EngineSeedRowTest`, `GeneratedTestDataProgramTest`.

## `testExtractEnumProperty`, the one wrong semi-structured answer

The test expects a mapped enumeration's stored codes (`O`, `C`); lite answers its names (`Organization`, `Company`). The
same query as a service on legend-engine answers the names too: the test's expected text is the plan's rows before the
enumeration is applied. The row says so, and lite is unchanged.
