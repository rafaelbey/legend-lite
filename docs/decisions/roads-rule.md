# The roads rule: everything works through lite's server, a browser goes straight where it can, Python does both

**Signed off:** the user, 2026-12-26: "Yes exactly / The basic rule I think we are coming to is - every data source and
feature should work through server / For databases that can support we should have direct browser and we should find
ways if possible to have all features even uploads if possible - where not possible disable / Python should work in both
modes fully - through server and through local native embedded similar to wasm but fully featured / Is that right?"

*Ruled by the user, 2026-12-26, as they answered how DataCube reaches Snowflake and Postgres
(`docs/designs/2026-12-26-query-from-anywhere.md`). A little before, of the same: "we have to be careful bc with
datacube and wasm there might not be any server at all to call, so we should not assume there will be or build/rely on
features that only work through server or need to disable feature if no server". `AGENTS.md` states the rule in brief
and links here; a later ruling is added below as a dated "Amended" section.*

**The rule.**

1. **Through lite's server:** every data source and every feature, so that one interface reaches any database.
2. **Straight from a browser,** wherever a database can be reached so: every feature that a way can be found for,
   uploads too. A feature with no way is off there, and says why.
3. **Python, both ways and in full:** through lite's server, and by itself with the compiler inside it, as a page has
   it.

What it means:

- **Nothing in a page assumes a server.** One that is given a server's address may do more with it. One that is given
  none is whole without it, but for what is off and says so where a person looks for it.
- **"No way" is tried, never assumed.** The page or the pull request that switches a feature off on a road names what
  was tried. An upload to Snowflake without a server was thought to need one, until it was tried.
- **A road is a setting, and lite never takes the other when it fails** (invariant 4: no fallbacks). It says what
  failed.
- **A pull request that adds a feature says which roads have it,** and of each other road whether it comes later, and
  where that is written, or cannot.
- **Every road gets its plan from the one compiler** (G1), and no runner writes SQL. The roads run the same lists of
  cases, so a road that lacks a feature shows in its tests.
- A database inside the browser itself is the browser's alone. A database is added to a road when the user names it.
  BigQuery and Databricks are not: the amendments of 2026-12-25 in `docs/designs/2026-12-22-lakehouse-end-to-end.md`.

**Not settled:** whether Deephaven's live tables go through lite's server too. It was suggested to the user that they
stay direct, since Deephaven is a server itself and a page needs each change as it happens. Until they answer, they do.
