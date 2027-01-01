# The most recent and the previous day of the week (no corpus test)

**What was wrong.** `$x.day->mostRecentDayOfWeek(DayOfWeek.Monday)`, `day` a StrictDate, answered `2024-06-03T00:00:00`, and
`previousDayOfWeek` likewise. Pure and legend-engine 4.145.0 (asked) answer the day, `2024-06-03`.

**The cause.** SQL's date moved by an interval is a timestamp. `adjust` casts a day moved by days back to a day; these two
did not.

**What changed.** They do, by the rule `adjust` reads (`DateShifts.heldAsADay`). The days to move are one remainder in
place of a `CASE` that wrote its operand three times, so the SQL is shorter: 1477 to 1382 characters and 768 to 493 in
the corpus's two families on DuckDB.

**What is left.** Over a date with a time, lite and legend-engine keep the time. Pure drops it (`$date->datePart()`,
dateExtension.pure): the owner's to rule.

**Test.** `DayOfWeekDatesIntegrationTest`, on DuckDB, H2 and SQLite; Postgres asked once by hand.
