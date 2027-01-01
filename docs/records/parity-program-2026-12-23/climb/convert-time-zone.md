# convertTimeZone in a query (no corpus test)

**What was missing.** `$x.at->map(t|$t->convertTimeZone('Asia/Tokyo', 'yyyy-MM-dd HH:mm:ss'))` was refused, "which the
platform does not carry yet". A relational mapping's `convertTimeZone` was answered already.

**What changed.** The function is declared with legend-engine's signature (dateExtension.pure), whose body is
`format('%t{[zone]format}', time)`, and lowered by the rule lite's `format` has for that text. Legend-engine 4.145.0's
answers are the test's: a summer and a winter instant, in zones each side of UTC, projected and in a filter.

**A mapping's too.** It read its format as the parse functions do, so `hh` was the 24-hour hour, a quoted `"T"` kept its
quotes and `dd/MM/yy` answered `04/06/yy`. It takes the same rule now.

**Found beside it, in `format`'s `%t` as well.** `SSSSSS` wrote the milliseconds twice, and `X` in a zone wrote UTC's `Z`
beside the zone's time. Both are refused by name now. Legend-pure writes the value's own digits for a long run of `S`, and
legend-engine pads to six or nine: the owner's to rule.

**A time or a zone that is absent.** With the zone's offset at the end (`...ssZ`) the text is joined from the time, a
sign and the offset's digits, and the join reads a NULL as an empty text: a mapped property answered `+` for a row
with no time, and for one with no zone where the zone is a column's. It answers nothing now, in a mapping and in
`format`'s `%t`: the join is written only where the time and the zone are there, the two values the text reads.

**What is left.** Refused by name: those two, a two-digit year, a month's or a weekday's name, and `SSS` on H2. On H2 a
mapped property over a column that may be absent fails in the database (`Cannot parse "TIMESTAMP WITH TIME ZONE"
constant "UTC"`), with `main`'s lowering too; the query's form answers there.

**Test.** `ConvertTimeZoneIntegrationTest`, on DuckDB and H2 (the mapped property on DuckDB); SQLite has no time zones.
