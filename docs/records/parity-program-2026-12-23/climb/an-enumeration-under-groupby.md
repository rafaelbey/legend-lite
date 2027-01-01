# An enumeration's property of a `~groupBy` set

**What named it.** `CM_Enum_GroupBy` of the class-mapping generator (25 models): "PropertyMapping 'EnumeratedColumn' is not
supported under ~groupBy".

**What was missing.** Only a plain column or expression could be a grouped set's key or aggregate. An enumeration's line is
now the code it reads, grouped as any other, and decoded above the grouping. So two codes of one value stay two groups, as
in legend-engine 4.145.0.

**One key, several lines.** A key's column was read by the first line that is the key; a second line of it (`code: T.K,
kind: EnumerationMapping KM: T.K`) read a column the grouped row does not have. Every line that is the key reads its column
now. A line that is neither a key nor an aggregate has none: a query that reads it is refused, as legend-engine's fails, and
lite's own edition reports it at compile, as it did of a plain column.

**Tests.** `EnumerationUnderGroupByTest`: a key, an aggregate (`max` of the codes), a key read through a join (where
legend-engine fails, whatever the set maps, and lite already answered a plain column: register
`group-by-joined-column`), a filter on the value and on the
aggregate, several lines of one key, a line that is no key (read alone,
through a union, in a filter and in a graph fetch).
