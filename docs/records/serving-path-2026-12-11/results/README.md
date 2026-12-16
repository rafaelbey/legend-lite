# The raw outputs behind `HOMEWORK.md`

Kept 2026-12-13 by the self-check before PR #276's fourth audit, which read every number in the plan, the homework
and #276's description against its source. Each file is a run's output as printed, but for two edits: the JVM's
"Picked up JAVA_TOOL_OPTIONS" line (the session container's proxy settings) is left out, and the session's scratch
folder is written `<scratch>`; a `.log` is stored as `.txt`, since the repository ignores `*.log`. Each section of `HOMEWORK.md` says where its figures come from; a figure no file here
holds was read off the console at the time, and its section says so.

| Folder or file | `HOMEWORK.md` | What it holds |
|---|---|---|
| `16-flags/` | 16 | the shipped binary started with flags (`run_flags.*`), a refused flag (`refuse.err`), a stop with its wait (`stop_round2.out`), `/health` with both limits full at five sizes (`starve_round2.txt`) |
| `18-19-drivers/` | 18, 19 | `probes/DriverHomework.java`: each driver's cancel during a read and its read as a cursor (`read.txt`); MariaDB's runs (`maria.txt`) |
| `22-pgwire-log.txt` | 22 | PostgreSQL's statement log for `probes/PgWire.java` |
| `23-kept-file/` | 23 | `probes/KeptFile.java`, two runs |
| `25-c-library/` | 25 | `probes/CProbe.java` and `probes/JProbe.java` on DuckDB 1.5.6.0 (`d20_*`) and 2.0.1 (`duck2_*`) |
| `26-connect-cost.txt` | 26 | `probes/ConnectCost.java` |
| `27-d12-d13/` | 27 | the tables as the scripts printed them, the scripts (stored as `.txt`), and the empty engine's runs; the probe's raw lines (6.1 MB) and the suites' logs (2.6 MB) are not committed |
| `28-engine-budget/` | none: the pool design page (`docs/designs/2026-12-13-server-database-pool.md`) | the spikes on DuckDB's memory share, threads and spill for a kept engine, each program (stored as `.txt`) and its output |
| `29-pool-trial/` | none: the pool design page | `PoolSpike`, the trial of a pool of connections on PostgreSQL, and its output |
| `30-setup-again/` | none: the first plan's step 6 | `SetupAgainMain`, three requests in a row whose connection declares setup statements, on lite and on legend-engine, and each one's output |

The knee's runs (section 15) are `../knee/runs.txt`; the baseline's (section 13), `../baseline/`.
