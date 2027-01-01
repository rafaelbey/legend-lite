# A `~groupBy` set over a milestoned table

**What named it.** `CM_GroupBy_Business` of the class-mapping generator (17 models): "milestone filter pushdown through
TypedGroupBy is not supported yet".

**What was missing.** The date's filter is written over the table's own rows, beneath what the mapping does to them; it could
pass a filter, a join and a distinct, and not a grouping. It passes one now: the versions the date selects are what is
grouped, as in legend-engine 4.145.0.

**Beside it, a wrong answer.** Where the date's filter goes was chosen by whether the row has columns of the milestoning
columns' names. An aggregate named so (`from_z: min(T.FROM_Z)`) was taken for the table's own column and the groups were
filtered, not the versions. A grouped row has none of the table's columns now, whatever it calls its own. And a grouping
over a join to a milestoned table filters that table's versions too.

**Tests.** `MilestonedGroupByTest`: two dates that select different versions of one group, aggregates named as the
milestoning columns, a filter on the aggregate, an aggregate of a joined milestoned table.
