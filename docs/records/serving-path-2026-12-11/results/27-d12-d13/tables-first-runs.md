JVMs read: 6

### JVMs

| suite | target / JVM | builds | distinct keys | distinct contents (kind, table:rows) | peak live kept | live at end | acquisitions | lock holds | outermost runs | JVM life |
|---|---|---|---|---|---|---|---|---|---|---|
| core_v1 | //core:core_tests_server | 12 | 12 | 6 | 12 | 12 | 44 | 44 | 105 | 34.0 s |
| core_v1 | //core:core_tests_exec | 16 | 16 | 13 | 16 | 16 | 28 | 15 | 1296 | 17.2 s |
| stress | //compatibility/test-runner:stress_suites | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5811 | 26.1 s |
| stress | //compatibility/test-runner:stress_suites_h2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5743 | 21.3 s |
| corpus_duckdb | corpus_duckdb | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 3056 | 68.7 s |
| corpus_h2 | corpus_h2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2917 | 44.7 s |

### Build cost (open + loads), rows

| suite | store | kind | builds | build p50 | build p95 | build max | loads-only p50 | rows p50 | rows p95 | rows max | tables p50 | tables max |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| core_v1 | NAMED | H2, cold (first of its engine in the JVM) | 1 | 171 ms | 171 ms | 171 ms | 170 ms | 100,000 | 100,000 | 100,000 | 1.00 | 1 |
| core_v1 | NAMED | H2, warm | 4 | 0.61 ms | 2.31 ms | 2.60 ms | 0.22 ms | 1.00 | 2.70 | 3 | 1.00 | 1 |
| core_v1 | PROJECTS | DuckDB, cold (first of its engine in the JVM) | 1 | 293 ms | 293 ms | 293 ms | 0.90 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| core_v1 | PROJECTS | DuckDB, warm | 7 | 13.1 ms | 20.3 ms | 23.0 ms | 2.53 ms | 2.00 | 1,401 | 2,000 | 1.00 | 1 |
| core_v1 | PROJECTS | H2, cold (first of its engine in the JVM) | 1 | 86.4 ms | 86.4 ms | 86.4 ms | 0.02 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| core_v1 | PROJECTS | H2, warm | 3 | 2.29 ms | 3.90 ms | 4.08 ms | 1.04 ms | 2.00 | 2.00 | 2 | 1.00 | 1 |
| core_v1 | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 9.52 ms | 9.52 ms | 9.52 ms | 2.02 ms | 1.00 | 1.00 | 1 | 1.00 | 1 |
| core_v1 | SHARED | DuckDB, warm | 7 | 8.80 ms | 9.86 ms | 9.99 ms | 1.33 ms | 1.00 | 2.40 | 3 | 1.00 | 1 |
| core_v1 | SHARED | SQLite, cold (first of its engine in the JVM) | 1 | 0.40 ms | 0.40 ms | 0.40 ms | 0.24 ms | 3.00 | 3.00 | 3 | 1.00 | 1 |
| core_v1 | SHARED | SQLite, warm | 2 | 0.25 ms | 0.29 ms | 0.29 ms | 0.13 ms | 1.00 | 1.00 | 1 | 1.00 | 1 |

### Memory once built

| suite | store | kind | duckdb_memory n | p50 | p95 | max | heap-delta n | p50 | p95 | max | RSS delta p50 (noisy) | RSS delta p95 (noisy) | threads|memory_limit |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| core_v1 | NAMED | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 5,692 KiB | 5,692 KiB |  |
| core_v1 | NAMED | H2, warm | 0 | - | - | - | 0 | - | - | - | 2.00 KiB | 7.40 KiB |  |
| core_v1 | PROJECTS | DuckDB, cold (first of its engine in the JVM) | 1 | 0.00 KiB | 0.00 KiB | 0.00 KiB | 0 | - | - | - | 14,884 KiB | 14,884 KiB | 4|10.6 GiB |
| core_v1 | PROJECTS | DuckDB, warm | 7 | 556 KiB | 1,278 KiB | 1,580 KiB | 0 | - | - | - | 2,364 KiB | 5,025 KiB | 4|10.6 GiB |
| core_v1 | PROJECTS | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 4,020 KiB | 4,020 KiB |  |
| core_v1 | PROJECTS | H2, warm | 0 | - | - | - | 0 | - | - | - | 64.0 KiB | 1,173 KiB |  |
| core_v1 | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 68.0 KiB | 68.0 KiB | 68.0 KiB | 0 | - | - | - | -5,440 KiB | -5,440 KiB | 4|10.6 GiB |
| core_v1 | SHARED | DuckDB, warm | 7 | 68.0 KiB | 68.0 KiB | 68.0 KiB | 0 | - | - | - | 2,484 KiB | 5,330 KiB | 4|10.6 GiB |
| core_v1 | SHARED | SQLite, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 4.00 KiB | 4.00 KiB |  |
| core_v1 | SHARED | SQLite, warm | 0 | - | - | - | 0 | - | - | - | 0.00 KiB | 0.00 KiB |  |

### Reuse and idle gaps (acquisitions per kept database)

| suite | JVM | store | kind | kept dbs | acquisitions | never reused | uses p50 | uses max | gaps | max gap | gaps > 60 s | gaps > 600 s | last use to JVM end p50 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| core_v1 | //core:core_tests_server | PROJECTS | DuckDB | 8 | 38 | 4 | 2.50 | 21 | 30 | 0.66 s | 0 | 0 | 0.88 s |
| core_v1 | //core:core_tests_server | PROJECTS | H2 | 4 | 6 | 3 | 1.00 | 3 | 2 | 0.02 s | 0 | 0 | 0.54 s |
| core_v1 | //core:core_tests_exec | NAMED | H2 | 5 | 14 | 2 | 2.00 | 8 | 9 | 0.00 s | 0 | 0 | 3.99 s |
| core_v1 | //core:core_tests_exec | SHARED | DuckDB | 8 | 10 | 6 | 1.00 | 2 | 2 | 0.00 s | 0 | 0 | 10.3 s |
| core_v1 | //core:core_tests_exec | SHARED | SQLite | 3 | 4 | 2 | 1.00 | 2 | 1 | 0.00 s | 0 | 0 | 3.90 s |

### Time in the store's get-or-build call (a hit includes waiting for another request's build)

| suite | store | kind | hit/build | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|
| core_v1 | NAMED | H2 | build | 5 | 1.54 ms | 141 ms | 169 ms | 175 ms |
| core_v1 | NAMED | H2 | hit | 9 | 174 ms | 175 ms | 176 ms | 176 ms |
| core_v1 | PROJECTS | DuckDB | build | 8 | 18.0 ms | 210 ms | 289 ms | 309 ms |
| core_v1 | PROJECTS | DuckDB | hit | 30 | 0.01 ms | 0.02 ms | 0.04 ms | 0.04 ms |
| core_v1 | PROJECTS | H2 | build | 4 | 5.07 ms | 82.0 ms | 92.6 ms | 95.3 ms |
| core_v1 | PROJECTS | H2 | hit | 2 | 0.02 ms | 0.02 ms | 0.02 ms | 0.02 ms |
| core_v1 | SHARED | DuckDB | build | 8 | 13.2 ms | 17.2 ms | 17.9 ms | 18.1 ms |
| core_v1 | SHARED | DuckDB | hit | 2 | 0.02 ms | 0.02 ms | 0.02 ms | 0.02 ms |
| core_v1 | SHARED | SQLite | build | 3 | 0.69 ms | 1.15 ms | 1.19 ms | 1.20 ms |
| core_v1 | SHARED | SQLite | hit | 1 | 0.00 ms | 0.00 ms | 0.00 ms | 0.00 ms |

### Lock holds on a kept database (outermost views only): what a second request would wait behind

| suite | store | kind | holds | hold p50 | hold p95 | hold p99 | hold max | contended | wait max | wait p50 when contended |
|---|---|---|---|---|---|---|---|---|---|---|
| core_v1 | ? | ? | 1 | 0.01 ms | 0.01 ms | 0.01 ms | 0.01 ms | 0 | 0.00 ms | - |
| core_v1 | PROJECTS | DuckDB | 38 | 1.10 ms | 3.59 ms | 8.48 ms | 11.2 ms | 0 | 0.01 ms | - |
| core_v1 | PROJECTS | H2 | 6 | 2.29 ms | 8.88 ms | 9.56 ms | 9.73 ms | 0 | 0.00 ms | - |
| core_v1 | SHARED | DuckDB | 10 | 0.48 ms | 0.67 ms | 0.70 ms | 0.71 ms | 0 | 0.01 ms | - |
| core_v1 | SHARED | SQLite | 4 | 0.05 ms | 0.13 ms | 0.14 ms | 0.14 ms | 0 | 0.00 ms | - |

### Run durations (start to end of the entry), every outcome

| suite | entry | depth | kind | outcome | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|---|
| core_v1 | PlanRunner.stream | nested | DuckDB | failed | 35 | 3.24 ms | 990 ms | 1,656 ms | 1,995 ms |
| core_v1 | PlanRunner.stream | nested | DuckDB | ok | 492 | 2.71 ms | 6.65 ms | 12.6 ms | 108 ms |
| core_v1 | PlanRunner.stream | nested | H2 | failed | 15 | 1.12 ms | 2.59 ms | 3.73 ms | 4.01 ms |
| core_v1 | PlanRunner.stream | nested | H2 | ok | 266 | 2.01 ms | 4.70 ms | 10.4 ms | 18.7 ms |
| core_v1 | PlanRunner.stream | nested | SQLite | ok | 6 | 0.26 ms | 2.23 ms | 2.68 ms | 2.79 ms |
| core_v1 | PlanRunner.stream | nested | SQLite+loads | failed | 14 | 0.48 ms | 1.08 ms | 1.79 ms | 1.96 ms |
| core_v1 | PlanRunner.stream | nested | SQLite+loads | ok | 276 | 0.47 ms | 0.96 ms | 1.40 ms | 5.44 ms |
| core_v1 | PlanRunner.stream | nested | none (constant) | ok | 85 | 0.02 ms | 0.09 ms | 0.14 ms | 0.16 ms |
| core_v1 | PlanRunner.stream | outermost | DuckDB | failed | 7 | 0.32 ms | 10.9 ms | 11.3 ms | 11.3 ms |
| core_v1 | PlanRunner.stream | outermost | DuckDB | ok | 116 | 0.70 ms | 13.3 ms | 15.9 ms | 22.3 ms |
| core_v1 | PlanRunner.stream | outermost | H2 | failed | 9 | 1.40 ms | 8.80 ms | 10.4 ms | 10.8 ms |
| core_v1 | PlanRunner.stream | outermost | H2 | ok | 44 | 0.85 ms | 176 ms | 177 ms | 178 ms |
| core_v1 | PlanRunner.stream | outermost | SQLite+loads | failed | 2 | 0.88 ms | 1.10 ms | 1.12 ms | 1.13 ms |
| core_v1 | PlanRunner.stream | outermost | SQLite+loads | ok | 4 | 0.73 ms | 1.37 ms | 1.45 ms | 1.47 ms |
| core_v1 | PlanRunner.stream | outermost | none (constant) | ok | 11 | 0.03 ms | 0.03 ms | 0.03 ms | 0.03 ms |
| core_v1 | PlanRunner.stream | outermost | platform:SQLite | ok | 1 | 1.04 ms | 1.04 ms | 1.04 ms | 1.04 ms |
| core_v1 | ProductRun.run | outermost | DuckDB | failed | 38 | 3.36 ms | 999 ms | 1,629 ms | 1,998 ms |
| core_v1 | ProductRun.run | outermost | DuckDB | ok | 492 | 2.82 ms | 7.26 ms | 21.6 ms | 109 ms |
| core_v1 | ProductRun.run | outermost | H2 | failed | 16 | 1.19 ms | 4.28 ms | 4.43 ms | 4.46 ms |
| core_v1 | ProductRun.run | outermost | H2 | ok | 266 | 2.11 ms | 4.82 ms | 12.7 ms | 18.9 ms |
| core_v1 | ProductRun.run | outermost | SQLite | ok | 6 | 0.33 ms | 2.33 ms | 2.77 ms | 2.89 ms |
| core_v1 | ProductRun.run | outermost | SQLite+loads | failed | 14 | 0.57 ms | 1.15 ms | 1.86 ms | 2.03 ms |
| core_v1 | ProductRun.run | outermost | SQLite+loads | ok | 276 | 0.52 ms | 1.02 ms | 1.46 ms | 5.51 ms |
| core_v1 | ProductRun.run | outermost | none (constant) | ok | 85 | 0.05 ms | 0.18 ms | 0.23 ms | 0.31 ms |
| core_v1 | ProgramRunner.run | outermost | DuckDB | failed | 5 | 0.19 ms | 2.42 ms | 2.71 ms | 2.78 ms |
| core_v1 | ProgramRunner.run | outermost | DuckDB | ok | 9 | 1.31 ms | 7.44 ms | 7.80 ms | 7.89 ms |
| corpus_duckdb | ProgramRunner.run | outermost | DuckDB | failed | 143 | 2.88 ms | 45.4 ms | 55.9 ms | 63.9 ms |
| corpus_duckdb | ProgramRunner.run | outermost | DuckDB | ok | 2891 | 5.07 ms | 31.1 ms | 52.5 ms | 253 ms |
| corpus_duckdb | ProgramRunner.run | outermost | none (constant) | failed | 17 | 0.15 ms | 0.27 ms | 0.28 ms | 0.28 ms |
| corpus_duckdb | ProgramRunner.run | outermost | none (constant) | ok | 5 | 0.05 ms | 0.47 ms | 0.54 ms | 0.56 ms |
| corpus_h2 | ProgramRunner.run | outermost | H2 | failed | 130 | 1.13 ms | 9.59 ms | 28.8 ms | 54.7 ms |
| corpus_h2 | ProgramRunner.run | outermost | H2 | ok | 2764 | 1.38 ms | 7.95 ms | 26.8 ms | 695 ms |
| corpus_h2 | ProgramRunner.run | outermost | none (constant) | failed | 18 | 0.14 ms | 0.35 ms | 0.58 ms | 0.63 ms |
| corpus_h2 | ProgramRunner.run | outermost | none (constant) | ok | 5 | 0.05 ms | 0.08 ms | 0.08 ms | 0.08 ms |
| stress | ProgramRunner.run | outermost | DuckDB | failed | 8 | 0.56 ms | 1.79 ms | 2.25 ms | 2.37 ms |
| stress | ProgramRunner.run | outermost | DuckDB | ok | 5803 | 1.10 ms | 3.10 ms | 4.67 ms | 786 ms |
| stress | ProgramRunner.run | outermost | H2 | failed | 24 | 0.20 ms | 0.33 ms | 1.27 ms | 1.56 ms |
| stress | ProgramRunner.run | outermost | H2 | ok | 5719 | 0.31 ms | 0.81 ms | 2.25 ms | 508 ms |

### Outermost runs by session source

| suite | kind | source | outcome | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|
| core_v1 | DuckDB | Acquired | failed | 6 | 0.20 ms | 2.33 ms | 2.69 ms | 2.78 ms |
| core_v1 | DuckDB | Acquired | ok | 115 | 0.70 ms | 4.45 ms | 7.75 ms | 8.62 ms |
| core_v1 | DuckDB | Given | failed | 1 | 1.18 ms | 1.18 ms | 1.18 ms | 1.18 ms |
| core_v1 | DuckDB | Given/Admitting | failed | 1 | 1.21 ms | 1.21 ms | 1.21 ms | 1.21 ms |
| core_v1 | DuckDB | Given/Admitting | ok | 41 | 0.88 ms | 2.87 ms | 8.06 ms | 9.66 ms |
| core_v1 | DuckDB | Given/Given | failed | 24 | 3.26 ms | 8.64 ms | 9.07 ms | 9.11 ms |
| core_v1 | DuckDB | Given/Given | ok | 364 | 3.09 ms | 6.90 ms | 12.3 ms | 108 ms |
| core_v1 | DuckDB | ProjectDatabases/Admitting | failed | 11 | 510 ms | 1,500 ms | 1,898 ms | 1,998 ms |
| core_v1 | DuckDB | ProjectDatabases/Admitting | ok | 77 | 1.68 ms | 3.38 ms | 13.4 ms | 19.7 ms |
| core_v1 | DuckDB | ProjectDatabases/Shared | failed | 2 | 4.71 ms | 8.78 ms | 9.14 ms | 9.23 ms |
| core_v1 | DuckDB | ProjectDatabases/Shared | ok | 10 | 16.2 ms | 74.3 ms | 102 ms | 109 ms |
| core_v1 | DuckDB | Refusing | failed | 2 | 0.21 ms | 0.31 ms | 0.32 ms | 0.32 ms |
| core_v1 | DuckDB | Shared | failed | 3 | 9.91 ms | 11.2 ms | 11.3 ms | 11.3 ms |
| core_v1 | DuckDB | Shared | ok | 10 | 13.5 ms | 19.6 ms | 21.8 ms | 22.3 ms |
| core_v1 | H2 | Acquired | ok | 1 | 4.63 ms | 4.63 ms | 4.63 ms | 4.63 ms |
| core_v1 | H2 | Given | failed | 6 | 1.10 ms | 9.57 ms | 10.6 ms | 10.8 ms |
| core_v1 | H2 | Given | ok | 26 | 0.23 ms | 2.84 ms | 22.2 ms | 28.6 ms |
| core_v1 | H2 | Given/Admitting | ok | 6 | 0.83 ms | 2.04 ms | 2.22 ms | 2.26 ms |
| core_v1 | H2 | Given/Given | failed | 14 | 1.15 ms | 2.85 ms | 3.95 ms | 4.23 ms |
| core_v1 | H2 | Given/Given | ok | 257 | 2.13 ms | 4.76 ms | 12.2 ms | 18.9 ms |
| core_v1 | H2 | ProjectDatabases/Shared | failed | 2 | 3.05 ms | 4.32 ms | 4.43 ms | 4.46 ms |
| core_v1 | H2 | ProjectDatabases/Shared | ok | 3 | 10.2 ms | 12.9 ms | 13.1 ms | 13.2 ms |
| core_v1 | H2 | Shared | failed | 3 | 2.42 ms | 4.42 ms | 4.60 ms | 4.64 ms |
| core_v1 | H2 | Shared | ok | 17 | 5.63 ms | 177 ms | 178 ms | 178 ms |
| core_v1 | SQLite | Given/Admitting | ok | 6 | 0.33 ms | 2.33 ms | 2.77 ms | 2.89 ms |
| core_v1 | SQLite+loads | Given/Given | failed | 14 | 0.57 ms | 1.15 ms | 1.86 ms | 2.03 ms |
| core_v1 | SQLite+loads | Given/Given | ok | 276 | 0.52 ms | 1.02 ms | 1.46 ms | 5.51 ms |
| core_v1 | SQLite+loads | Shared | failed | 2 | 0.88 ms | 1.10 ms | 1.12 ms | 1.13 ms |
| core_v1 | SQLite+loads | Shared | ok | 4 | 0.73 ms | 1.37 ms | 1.45 ms | 1.47 ms |
| core_v1 | none (constant) | Given | ok | 11 | 0.03 ms | 0.03 ms | 0.03 ms | 0.03 ms |
| core_v1 | none (constant) | Given/Admitting | ok | 1 | 0.08 ms | 0.08 ms | 0.08 ms | 0.08 ms |
| core_v1 | none (constant) | Given/Given | ok | 84 | 0.05 ms | 0.18 ms | 0.23 ms | 0.31 ms |
| core_v1 | platform:SQLite | Acquired | ok | 1 | 1.04 ms | 1.04 ms | 1.04 ms | 1.04 ms |
| corpus_duckdb | DuckDB | Marked | failed | 143 | 2.88 ms | 45.4 ms | 55.9 ms | 63.9 ms |
| corpus_duckdb | DuckDB | Marked | ok | 2891 | 5.07 ms | 31.1 ms | 52.5 ms | 253 ms |
| corpus_duckdb | none (constant) | Marked | failed | 17 | 0.15 ms | 0.27 ms | 0.28 ms | 0.28 ms |
| corpus_duckdb | none (constant) | Marked | ok | 5 | 0.05 ms | 0.47 ms | 0.54 ms | 0.56 ms |
| corpus_h2 | H2 | Marked | failed | 130 | 1.13 ms | 9.59 ms | 28.8 ms | 54.7 ms |
| corpus_h2 | H2 | Marked | ok | 2764 | 1.38 ms | 7.95 ms | 26.8 ms | 695 ms |
| corpus_h2 | none (constant) | Marked | failed | 18 | 0.14 ms | 0.35 ms | 0.58 ms | 0.63 ms |
| corpus_h2 | none (constant) | Marked | ok | 5 | 0.05 ms | 0.08 ms | 0.08 ms | 0.08 ms |
| stress | DuckDB | Marked | failed | 8 | 0.56 ms | 1.79 ms | 2.25 ms | 2.37 ms |
| stress | DuckDB | Marked | ok | 5803 | 1.10 ms | 3.10 ms | 4.67 ms | 786 ms |
| stress | H2 | Marked | failed | 24 | 0.20 ms | 0.33 ms | 1.27 ms | 1.56 ms |
| stress | H2 | Marked | ok | 5719 | 0.31 ms | 0.81 ms | 2.25 ms | 508 ms |

