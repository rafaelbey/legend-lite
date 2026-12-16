## 1. Build cost of every kept database the suites built

| kind | builds | n | build p50 | build p95 | build max | loads p50 | loads p95 | loads max | rows p50 | rows p95 | rows max | tables max | built empty (0 tables) |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| DuckDB | all | 27 | 10.5 ms | 27.6 ms | 289 ms | 1.80 ms | 17.4 ms | 18.3 ms | 1.00 | 2,000 | 2,500 | 2 | 8 |
| DuckDB | first kept build of its engine in a JVM | 5 | 10.7 ms | 235 ms | 289 ms | 0.97 ms | 5.90 ms | 6.63 ms | 0.00 | 2.60 | 3 | 1 | 3 |
| DuckDB | later builds | 22 | 10.3 ms | 26.9 ms | 27.9 ms | 2.01 ms | 18.0 ms | 18.3 ms | 1.00 | 2,000 | 2,500 | 2 | 5 |
| H2 | all | 24 | 1.56 ms | 106 ms | 229 ms | 0.31 ms | 5.28 ms | 228 ms | 1.00 | 1,700 | 100,000 | 1 | 11 |
| H2 | first kept build of its engine in a JVM | 5 | 82.8 ms | 205 ms | 229 ms | 0.62 ms | 183 ms | 228 ms | 0.00 | 80,000 | 100,000 | 1 | 3 |
| H2 | later builds | 19 | 1.23 ms | 4.28 ms | 6.45 ms | 0.24 ms | 2.71 ms | 5.79 ms | 1.00 | 203 | 2,000 | 1 | 8 |
| SQLite | all | 9 | 0.58 ms | 58.3 ms | 96.1 ms | 0.33 ms | 3.54 ms | 5.05 ms | 2.00 | 1,201 | 2,000 | 2 | 1 |
| SQLite | first kept build of its engine in a JVM | 3 | 0.56 ms | 86.6 ms | 96.1 ms | 0.33 ms | 4.58 ms | 5.05 ms | 3.00 | 3.00 | 3 | 1 | 0 |
| SQLite | later builds | 6 | 0.59 ms | 1.48 ms | 1.58 ms | 0.29 ms | 1.14 ms | 1.28 ms | 1.50 | 1,501 | 2,000 | 2 | 1 |

### Memory once built

| kind | duckdb_memory() n | p50 | p95 | max | heap delta (GC before and after) n | p50 | p95 | max |
|---|---|---|---|---|---|---|---|---|
| DuckDB | 27 | 68.0 KiB | 1,580 KiB | 1,588 KiB | 27 | -0.48 KiB | 44.5 KiB | 687 KiB |
| H2 | 0 | - | - | - | 24 | 25.7 KiB | 925 KiB | 10,089 KiB |
| SQLite | 0 | - | - | - | 9 | 1.83 KiB | 277 KiB | 459 KiB |

## 3. How many kept databases each JVM made

| suite | JVM | kept databases built | by kind | distinct contents | peak open at once | acquisitions | used by one acquisition only | JVM life |
|---|---|---|---|---|---|---|---|---|
| core | //core:core_tests_server | 12 | DuckDB 8, H2 4 | 6 | 12 | 44 | 7 | 34.8 s |
| core | //core:core_tests_exec | 16 | DuckDB 8, H2 5, SQLite 3 | 13 | 16 | 28 | 10 | 19.7 s |
| core | //core:core_edge_tests | 8 | DuckDB 3, H2 5 | 4 | 8 | 79 | 2 | 36.0 s |
| core | //core:core_tests_lowering | 4 | DuckDB 2, SQLite 2 | 4 | 4 | 6 | 2 | 5.60 s |
| compat | //compatibility/test-runner:tests | 19 | DuckDB 6, H2 9, SQLite 4 | 14 | 19 | 233 | 14 | 31.9 s |
| compat | //core:core_edge_tests_integration_h2 | 1 | H2 1 | 1 | 1 | 3 | 0 | 6.25 s |

Total kept databases built over these JVMs: 60; none was closed before its JVM ended.

### The harnesses' own seeded databases (not the keeper; the same declared data a kept database is built from)

| suite | JVM | kind | seed runs | distinct databases seeded | seed p50 | seed p95 | seed max | rows max | tables max | duckdb_memory max |
|---|---|---|---|---|---|---|---|---|---|---|
| stress2 | //compatibility/test-runner:stress_suites | DuckDB | 16 | 16 | 3.87 ms | 232 ms | 858 ms | 5,031 | 399 | 394,374 KiB |
| stress2 | //compatibility/test-runner:stress_suites_h2 | H2 | 16 | 16 | 1.79 ms | 82.1 ms | 312 ms | 5,031 | 399 | - |
| corpus_duckdb2 | corpus_duckdb2 | DuckDB | 12 | 7 | 10.4 ms | 19.0 ms | 25.8 ms | 332 | 79 | 16,688 KiB |
| corpus_h2_2 | corpus_h2_2 | H2 | 12 | 7 | 2.35 ms | 13.0 ms | 19.9 ms | 166 | 41 | - |
| compat | //compatibility/test-runner:tests | DuckDB | 78 | 77 | 9.75 ms | 17.3 ms | 101 ms | 2,000 | 2 | 1,580 KiB |
| compat | //compatibility/test-runner:tests | H2 | 57 | 57 | 1.61 ms | 10.1 ms | 73.9 ms | 2,000 | 2 | - |
| compat | //compatibility/test-runner:tests | SQLite | 10 | 10 | 0.63 ms | 2.71 ms | 3.78 ms | 2,000 | 1 | - |
| compat | //compatibility/test-runner:tests | system:SQLite | 5 | 5 | 0.97 ms | 11.9 ms | 14.4 ms | 0 | 0 | - |
| compat | //test-runner:runner_tests_integration_h2 | H2 | 7 | 2 | 6.22 ms | 520 ms | 597 ms | 0 | 0 | - |

## 4. How long a request holds a kept database

### The lock on a kept database, from the request's view taken to its close

| suite | kind | holds | p50 | p95 | p99 | max | holds that waited | wait p50 (waited) | wait max |
|---|---|---|---|---|---|---|---|---|---|
| compat | DuckDB | 93 | 1.29 ms | 10.1 ms | 12.4 ms | 12.7 ms | 46 | 6.79 ms | 18.0 ms |
| compat | H2 | 136 | 1.11 ms | 3.78 ms | 6.05 ms | 6.69 ms | 27 | 3.43 ms | 12.1 ms |
| compat | SQLite | 4 | 0.16 ms | 0.24 ms | 0.25 ms | 0.25 ms | 0 | - | 0.00 ms |
| core | DuckDB | 64 | 1.34 ms | 4.71 ms | 8.37 ms | 11.6 ms | 0 | - | 0.01 ms |
| core | H2 | 69 | 2.70 ms | 9.58 ms | 18.2 ms | 24.0 ms | 0 | - | 0.01 ms |
| core | SQLite | 7 | 0.12 ms | 21.2 ms | 23.2 ms | 23.7 ms | 0 | - | 0.01 ms |

### Every run that finished, start to end (outermost entry), per suite and kind

| suite | kind | took | entry | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|
| compat | DuckDB | a kept database | PlanRunner.stream | 5 | 0.64 ms | 14.3 ms | 17.1 ms | 17.7 ms |
| compat | DuckDB | a kept database | ProductRun.run | 87 | 7.60 ms | 18.8 ms | 33.5 ms | 36.5 ms |
| compat | DuckDB | no kept database | PlanRunner.stream | 114 | 1.10 ms | 4.36 ms | 11.4 ms | 12.6 ms |
| compat | DuckDB | no kept database | ProductRun.run | 175 | 0.95 ms | 4.60 ms | 11.9 ms | 23.3 ms |
| compat | DuckDB | no kept database | ProgramRunner.run | 422 | 2.69 ms | 11.4 ms | 18.2 ms | 101 ms |
| compat | H2 | a kept database | PlanRunner.stream | 3 | 2.74 ms | 8.76 ms | 9.29 ms | 9.42 ms |
| compat | H2 | a kept database | ProductRun.run | 136 | 1.58 ms | 8.41 ms | 11.4 ms | 12.9 ms |
| compat | H2 | no kept database | PlanRunner.stream | 16 | 0.57 ms | 2.87 ms | 4.73 ms | 5.20 ms |
| compat | H2 | no kept database | ProductRun.run | 667 | 1.02 ms | 2.22 ms | 5.77 ms | 54.5 ms |
| compat | H2 | no kept database | ProgramRunner.run | 259 | 1.22 ms | 9.72 ms | 46.7 ms | 596 ms |
| core | DuckDB | a kept database | PlanRunner.stream | 10 | 15.7 ms | 23.0 ms | 26.4 ms | 27.3 ms |
| core | DuckDB | a kept database | ProductRun.run | 41 | 1.73 ms | 24.5 ms | 38.4 ms | 38.4 ms |
| core | DuckDB | no kept database | PlanRunner.stream | 272 | 1.69 ms | 9.30 ms | 20.6 ms | 25.4 ms |
| core | DuckDB | no kept database | ProductRun.run | 3626 | 1.29 ms | 6.98 ms | 25.4 ms | 389 ms |
| core | DuckDB | no kept database | ProgramRunner.run | 9 | 1.37 ms | 4.56 ms | 4.57 ms | 4.57 ms |
| core | H2 | a kept database | PlanRunner.stream | 17 | 7.54 ms | 243 ms | 243 ms | 243 ms |
| core | H2 | a kept database | ProductRun.run | 62 | 2.93 ms | 13.0 ms | 69.3 ms | 153 ms |
| core | H2 | no kept database | PlanRunner.stream | 108 | 2.14 ms | 4.58 ms | 34.9 ms | 38.3 ms |
| core | H2 | no kept database | ProductRun.run | 2039 | 0.87 ms | 4.41 ms | 12.7 ms | 49.8 ms |
| corpus_duckdb2 | DuckDB | no kept database | ProgramRunner.run | 2891 | 5.65 ms | 33.3 ms | 56.5 ms | 264 ms |
| corpus_h2_2 | H2 | no kept database | ProgramRunner.run | 2764 | 1.26 ms | 8.41 ms | 26.3 ms | 670 ms |
| pct_relation | DuckDB | no kept database | ProductRun.run | 474 | 11.9 ms | 20.6 ms | 24.4 ms | 724 ms |
| pct_relation | H2 | no kept database | ProductRun.run | 457 | 2.09 ms | 4.46 ms | 13.6 ms | 271 ms |
| stress2 | DuckDB | no kept database | ProgramRunner.run | 5803 | 1.25 ms | 3.68 ms | 4.66 ms | 856 ms |
| stress2 | H2 | no kept database | ProgramRunner.run | 5719 | 0.31 ms | 0.72 ms | 1.63 ms | 311 ms |

### Runs that failed or were stopped (tests that expect it, deadlines among them)

| suite | kind | took | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|
| compat | DuckDB | a kept database | 1 | 18.9 ms | 18.9 ms | 18.9 ms | 18.9 ms |
| compat | DuckDB | no kept database | 258 | 1.85 ms | 12.6 ms | 17.3 ms | 25.5 ms |
| compat | H2 | no kept database | 115 | 1.31 ms | 12.5 ms | 15.7 ms | 19.3 ms |
| core | DuckDB | a kept database | 4 | 3.90 ms | 274 ms | 312 ms | 321 ms |
| core | DuckDB | no kept database | 156 | 1.38 ms | 134 ms | 1,005 ms | 1,998 ms |
| core | H2 | a kept database | 5 | 4.89 ms | 9.27 ms | 10.1 ms | 10.3 ms |
| core | H2 | no kept database | 97 | 0.84 ms | 3.48 ms | 7.55 ms | 10.3 ms |
| corpus_duckdb2 | DuckDB | no kept database | 143 | 3.16 ms | 40.8 ms | 55.0 ms | 84.1 ms |
| corpus_h2_2 | H2 | no kept database | 130 | 1.17 ms | 11.4 ms | 27.6 ms | 61.4 ms |
| stress2 | DuckDB | no kept database | 8 | 0.80 ms | 2.33 ms | 2.97 ms | 3.13 ms |
| stress2 | H2 | no kept database | 24 | 0.20 ms | 0.31 ms | 1.18 ms | 1.43 ms |

