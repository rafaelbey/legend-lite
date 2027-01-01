# A JSON null read as text on SQLite

A JSON null read as text (`$r.DATA->get('v')->to(@String)`) is absent on DuckDB and H2; on SQLite it was the word
`null`, so `coalesce` and `isEmpty` missed it. SQLite's dialect kept a string's text by `->>` and every other value by
its JSON; a JSON null now goes by `->>` too, which is SQL's NULL. A string holding the word `null`, a number and a
boolean read as before. The statement is shorter (`iif` for the `CASE`), so the lean SQL pins go down.

Test: `JsonMappingIntegrationTest$PathTests#readsANullAsNothing`, on DuckDB, H2 and SQLite. No parity row moves: the
corpus answers on DuckDB and H2.
