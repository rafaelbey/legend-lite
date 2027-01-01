# A calendar function in a column (no corpus test)

**What was wrong.** `$x.day->ytd('NY', %2022-11-16, $x.fte)` in a column of a `project` ended in an internal error ("no
scalar lowering registered"). In a `groupBy`'s aggregate it was answered where it stood alone, not under another function.

**What legend-engine answers.** 4.145.0, asked: the value for a row whose date the report's period holds, nothing for
another, in a column, beside other columns, under another function, over a navigation and in an aggregate. In a filter it
fails.

**What changed.** A calendar call is a value of its row wherever it stands: its two calendar rows are read in a subquery
(`CalendarAgg.ofARow`). A `groupBy`'s aggregate that is the call alone keeps the join it had. A first version joined the
calendar to the select for every column; a sorted relation then lost its order and a star showed the calendar's columns
(the reviews of PR #533), and nothing joined to the select can.

**What is left.** A call over a value computed in the same window or reduce (`$p->lag($r).day`, `$y->sum()`) is refused:
compute the value in a column first. DuckDB refuses the subquery in a pivot cast to a written relation type.

**How it was compared.** The 32 functions in 20 forms each (640 queries): the reports' ends on a weekend, in January, at a
year's end and on a day the calendar has not; a filter before; other reducers; other aggregates beside; a navigation; no
date and no value. 574 answer as legend-engine does. 64 legend-engine fails on and lite answers: over a relation's
`groupBy`, and a report's end read from a row. Legend-engine fails in a filter too, where lite answers. 2 differ in a sum's last digit (`pwa` and `pywa` in January).

**Test.** `CalendarColumnIntegrationTest`.
