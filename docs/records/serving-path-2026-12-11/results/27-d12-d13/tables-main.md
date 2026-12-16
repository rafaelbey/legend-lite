JVMs read: 18

### JVMs

| suite | target / JVM | builds | distinct keys | distinct contents (kind, table:rows) | peak live kept | live at end | acquisitions | lock holds | outermost runs | JVM life |
|---|---|---|---|---|---|---|---|---|---|---|
| core | //core:core_tests_server | 12 | 12 | 6 | 12 | 12 | 44 | 44 | 105 | 34.8 s |
| core | //core:core_tests_exec | 16 | 16 | 13 | 16 | 16 | 28 | 15 | 1296 | 19.7 s |
| core | //core:core_tests_integration_h2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2116 | 28.2 s |
| core | //core:core_edge_tests | 8 | 8 | 4 | 8 | 8 | 79 | 76 | 789 | 36.0 s |
| core | //core:core_tests_integration | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2225 | 49.0 s |
| core | //core:core_tests_resolver | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 26 | 3.42 s |
| core | //core:core_tests_compiler | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 68 | 4.18 s |
| core | //core:core_tests_root | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 233 | 5.82 s |
| core | //core:core_tests_lowering | 4 | 4 | 4 | 4 | 4 | 6 | 6 | 154 | 5.60 s |
| compat | //compatibility/test-runner:tests | 19 | 19 | 14 | 19 | 19 | 233 | 233 | 1986 | 31.9 s |
| compat | //test-runner:runner_tests_integration_h2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 13 | 2.09 s |
| compat | //core:core_edge_tests_integration_h2 | 1 | 1 | 1 | 1 | 1 | 3 | 0 | 548 | 6.25 s |
| pct_relation | //pct:pct_duckdb_relation | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 474 | 32.5 s |
| pct_relation | //pct:pct_h2_relation | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 457 | 25.1 s |
| stress2 | //compatibility/test-runner:stress_suites | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5811 | 30.1 s |
| stress2 | //compatibility/test-runner:stress_suites_h2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5743 | 19.9 s |
| corpus_duckdb2 | corpus_duckdb2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 3056 | 75.4 s |
| corpus_h2_2 | corpus_h2_2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2917 | 44.8 s |

### Build cost (open + loads), rows

| suite | store | kind | builds | build p50 | build p95 | build max | loads-only p50 | rows p50 | rows p95 | rows max | tables p50 | tables max |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| compat | NAMED | H2, cold (first of its engine in the JVM) | 1 | 1.70 ms | 1.70 ms | 1.70 ms | 1.17 ms | 2.00 | 2.00 | 2 | 1.00 | 1 |
| compat | PROJECTS | DuckDB, warm | 5 | 12.9 ms | 26.6 ms | 26.9 ms | 2.28 ms | 2.00 | 2,400 | 2,500 | 1.00 | 1 |
| compat | PROJECTS | H2, cold (first of its engine in the JVM) | 1 | 1.54 ms | 1.54 ms | 1.54 ms | 0.02 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| compat | PROJECTS | H2, warm | 8 | 0.74 ms | 4.62 ms | 6.45 ms | 0.02 ms | 0.00 | 1,301 | 2,000 | 0.00 | 1 |
| compat | PROJECTS | SQLite, cold (first of its engine in the JVM) | 1 | 0.56 ms | 0.56 ms | 0.56 ms | 0.27 ms | 1.00 | 1.00 | 1 | 1.00 | 1 |
| compat | PROJECTS | SQLite, warm | 3 | 0.60 ms | 1.48 ms | 1.58 ms | 0.33 ms | 2.00 | 1,800 | 2,000 | 1.00 | 1 |
| compat | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 6.41 ms | 6.41 ms | 6.41 ms | 0.39 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| core | NAMED | H2, cold (first of its engine in the JVM) | 1 | 229 ms | 229 ms | 229 ms | 228 ms | 100,000 | 100,000 | 100,000 | 1.00 | 1 |
| core | NAMED | H2, warm | 5 | 0.90 ms | 2.90 ms | 2.98 ms | 0.38 ms | 1.00 | 2.80 | 3 | 1.00 | 1 |
| core | PROJECTS | DuckDB, cold (first of its engine in the JVM) | 3 | 16.5 ms | 262 ms | 289 ms | 0.97 ms | 0.00 | 2.70 | 3 | 0.00 | 1 |
| core | PROJECTS | DuckDB, warm | 10 | 12.7 ms | 22.6 ms | 27.9 ms | 3.28 ms | 2.00 | 1,101 | 2,000 | 1.00 | 2 |
| core | PROJECTS | H2, cold (first of its engine in the JVM) | 2 | 96.3 ms | 108 ms | 110 ms | 0.32 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| core | PROJECTS | H2, warm | 6 | 2.17 ms | 3.86 ms | 4.03 ms | 0.58 ms | 1.00 | 2.00 | 2 | 0.50 | 1 |
| core | PROJECTS | SQLite, cold (first of its engine in the JVM) | 1 | 96.1 ms | 96.1 ms | 96.1 ms | 5.05 ms | 3.00 | 3.00 | 3 | 1.00 | 1 |
| core | PROJECTS | SQLite, warm | 1 | 1.17 ms | 1.17 ms | 1.17 ms | 0.73 ms | 3.00 | 3.00 | 3 | 2.00 | 2 |
| core | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 10.7 ms | 10.7 ms | 10.7 ms | 2.95 ms | 1.00 | 1.00 | 1 | 1.00 | 1 |
| core | SHARED | DuckDB, warm | 7 | 9.32 ms | 11.1 ms | 11.8 ms | 1.75 ms | 1.00 | 2.40 | 3 | 1.00 | 1 |
| core | SHARED | SQLite, cold (first of its engine in the JVM) | 1 | 0.54 ms | 0.54 ms | 0.54 ms | 0.33 ms | 3.00 | 3.00 | 3 | 1.00 | 1 |
| core | SHARED | SQLite, warm | 2 | 0.48 ms | 0.57 ms | 0.58 ms | 0.22 ms | 1.00 | 1.00 | 1 | 1.00 | 1 |

### Memory once built

| suite | store | kind | duckdb_memory n | p50 | p95 | max | heap-delta n | p50 | p95 | max | RSS delta p50 (noisy) | RSS delta p95 (noisy) | threads|memory_limit |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| compat | NAMED | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 16.0 KiB | 16.0 KiB |  |
| compat | PROJECTS | DuckDB, warm | 5 | 556 KiB | 1,586 KiB | 1,588 KiB | 0 | - | - | - | -300 KiB | 7,399 KiB | 4|10.6 GiB |
| compat | PROJECTS | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 28.0 KiB | 28.0 KiB |  |
| compat | PROJECTS | H2, warm | 0 | - | - | - | 0 | - | - | - | 12.0 KiB | 321 KiB |  |
| compat | PROJECTS | SQLite, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 20.0 KiB | 20.0 KiB |  |
| compat | PROJECTS | SQLite, warm | 0 | - | - | - | 0 | - | - | - | 92.0 KiB | 160 KiB |  |
| compat | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 0.00 KiB | 0.00 KiB | 0.00 KiB | 0 | - | - | - | 40.0 KiB | 40.0 KiB | 4|10.6 GiB |
| core | NAMED | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 25,348 KiB | 25,348 KiB |  |
| core | NAMED | H2, warm | 0 | - | - | - | 0 | - | - | - | 12.0 KiB | 492 KiB |  |
| core | PROJECTS | DuckDB, cold (first of its engine in the JVM) | 3 | 0.00 KiB | 531 KiB | 590 KiB | 0 | - | - | - | 1,932 KiB | 19,806 KiB | 4|10.6 GiB |
| core | PROJECTS | DuckDB, warm | 10 | 556 KiB | 1,250 KiB | 1,580 KiB | 0 | - | - | - | -3,156 KiB | 3,968 KiB | 4|10.6 GiB |
| core | PROJECTS | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 4,144 KiB | 4,263 KiB |  |
| core | PROJECTS | H2, warm | 0 | - | - | - | 0 | - | - | - | 32.0 KiB | 105 KiB |  |
| core | PROJECTS | SQLite, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 3,028 KiB | 3,028 KiB |  |
| core | PROJECTS | SQLite, warm | 0 | - | - | - | 0 | - | - | - | 56.0 KiB | 56.0 KiB |  |
| core | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 68.0 KiB | 68.0 KiB | 68.0 KiB | 0 | - | - | - | -1,220 KiB | -1,220 KiB | 4|10.6 GiB |
| core | SHARED | DuckDB, warm | 7 | 68.0 KiB | 68.0 KiB | 68.0 KiB | 0 | - | - | - | 2,412 KiB | 4,222 KiB | 4|10.6 GiB |
| core | SHARED | SQLite, cold (first of its engine in the JVM) | 0 | - | - | - | 0 | - | - | - | 104 KiB | 104 KiB |  |
| core | SHARED | SQLite, warm | 0 | - | - | - | 0 | - | - | - | 94.0 KiB | 99.4 KiB |  |

### Reuse and idle gaps (acquisitions per kept database)

| suite | JVM | store | kind | kept dbs | acquisitions | never reused | uses p50 | uses max | gaps | max gap | gaps > 60 s | gaps > 600 s | last use to JVM end p50 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| core | //core:core_tests_server | PROJECTS | DuckDB | 8 | 38 | 4 | 2.50 | 21 | 30 | 0.76 s | 0 | 0 | 1.09 s |
| core | //core:core_tests_server | PROJECTS | H2 | 4 | 6 | 3 | 1.00 | 3 | 2 | 0.02 s | 0 | 0 | 0.72 s |
| core | //core:core_tests_exec | NAMED | H2 | 5 | 14 | 2 | 2.00 | 8 | 9 | 0.00 s | 0 | 0 | 4.34 s |
| core | //core:core_tests_exec | SHARED | DuckDB | 8 | 10 | 6 | 1.00 | 2 | 2 | 0.00 s | 0 | 0 | 11.6 s |
| core | //core:core_tests_exec | SHARED | SQLite | 3 | 4 | 2 | 1.00 | 2 | 1 | 0.00 s | 0 | 0 | 4.25 s |
| core | //core:core_edge_tests | NAMED | H2 | 1 | 3 | 0 | 3.00 | 3 | 2 | 0.01 s | 0 | 0 | 21.4 s |
| core | //core:core_edge_tests | PROJECTS | DuckDB | 3 | 13 | 1 | 3.00 | 9 | 10 | 0.02 s | 0 | 0 | 19.5 s |
| core | //core:core_edge_tests | PROJECTS | H2 | 4 | 63 | 1 | 15.0 | 32 | 59 | 0.14 s | 0 | 0 | 29.8 s |
| core | //core:core_tests_lowering | PROJECTS | DuckDB | 2 | 3 | 1 | 1.50 | 2 | 1 | 0.01 s | 0 | 0 | 3.61 s |
| core | //core:core_tests_lowering | PROJECTS | SQLite | 2 | 3 | 1 | 1.50 | 2 | 1 | 0.04 s | 0 | 0 | 3.51 s |
| compat | //compatibility/test-runner:tests | PROJECTS | DuckDB | 5 | 88 | 4 | 1.00 | 84 | 83 | 2.64 s | 0 | 0 | 22.1 s |
| compat | //compatibility/test-runner:tests | PROJECTS | H2 | 9 | 136 | 6 | 1.00 | 82 | 127 | 2.11 s | 0 | 0 | 22.0 s |
| compat | //compatibility/test-runner:tests | PROJECTS | SQLite | 4 | 4 | 4 | 1.00 | 1 | 0 | - | 0 | 0 | 22.1 s |
| compat | //compatibility/test-runner:tests | SHARED | DuckDB | 1 | 5 | 0 | 5.00 | 5 | 4 | 0.01 s | 0 | 0 | 26.4 s |
| compat | //core:core_edge_tests_integration_h2 | NAMED | H2 | 1 | 3 | 0 | 3.00 | 3 | 2 | 0.01 s | 0 | 0 | 0.29 s |

### Time in the store's get-or-build call (a hit includes waiting for another request's build)

| suite | store | kind | hit/build | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|
| compat | NAMED | H2 | build | 1 | 6.54 ms | 6.54 ms | 6.54 ms | 6.54 ms |
| compat | NAMED | H2 | hit | 2 | 0.02 ms | 0.03 ms | 0.03 ms | 0.03 ms |
| compat | PROJECTS | DuckDB | build | 5 | 17.5 ms | 31.9 ms | 31.9 ms | 31.9 ms |
| compat | PROJECTS | DuckDB | hit | 83 | 0.01 ms | 0.01 ms | 0.04 ms | 0.05 ms |
| compat | PROJECTS | H2 | build | 9 | 1.50 ms | 5.51 ms | 6.84 ms | 7.18 ms |
| compat | PROJECTS | H2 | hit | 127 | 0.01 ms | 0.02 ms | 0.12 ms | 4.05 ms |
| compat | PROJECTS | SQLite | build | 4 | 1.15 ms | 1.93 ms | 2.02 ms | 2.04 ms |
| compat | SHARED | DuckDB | build | 1 | 13.1 ms | 13.1 ms | 13.1 ms | 13.1 ms |
| compat | SHARED | DuckDB | hit | 4 | 0.01 ms | 0.02 ms | 0.02 ms | 0.02 ms |
| core | NAMED | H2 | build | 6 | 2.94 ms | 179 ms | 225 ms | 236 ms |
| core | NAMED | H2 | hit | 11 | 232 ms | 236 ms | 236 ms | 236 ms |
| core | PROJECTS | DuckDB | build | 13 | 19.2 ms | 142 ms | 273 ms | 305 ms |
| core | PROJECTS | DuckDB | hit | 41 | 0.01 ms | 0.03 ms | 0.04 ms | 0.05 ms |
| core | PROJECTS | H2 | build | 8 | 4.24 ms | 112 ms | 121 ms | 123 ms |
| core | PROJECTS | H2 | hit | 61 | 0.02 ms | 0.03 ms | 0.07 ms | 0.09 ms |
| core | PROJECTS | SQLite | build | 2 | 50.6 ms | 94.2 ms | 98.1 ms | 99.0 ms |
| core | PROJECTS | SQLite | hit | 1 | 0.02 ms | 0.02 ms | 0.02 ms | 0.02 ms |
| core | SHARED | DuckDB | build | 8 | 15.3 ms | 19.9 ms | 21.2 ms | 21.6 ms |
| core | SHARED | DuckDB | hit | 2 | 0.03 ms | 0.03 ms | 0.03 ms | 0.03 ms |
| core | SHARED | SQLite | build | 3 | 1.10 ms | 1.21 ms | 1.22 ms | 1.22 ms |
| core | SHARED | SQLite | hit | 1 | 0.01 ms | 0.01 ms | 0.01 ms | 0.01 ms |

### Lock holds on a kept database (outermost views only): what a second request would wait behind

| suite | store | kind | holds | hold p50 | hold p95 | hold p99 | hold max | contended | wait max | wait p50 when contended |
|---|---|---|---|---|---|---|---|---|---|---|
| compat | PROJECTS | DuckDB | 88 | 1.38 ms | 10.1 ms | 12.4 ms | 12.7 ms | 46 | 18.0 ms | 6.79 ms |
| compat | PROJECTS | H2 | 136 | 1.11 ms | 3.78 ms | 6.05 ms | 6.69 ms | 27 | 12.1 ms | 3.43 ms |
| compat | PROJECTS | SQLite | 4 | 0.16 ms | 0.24 ms | 0.25 ms | 0.25 ms | 0 | 0.00 ms | - |
| compat | SHARED | DuckDB | 5 | 0.49 ms | 1.13 ms | 1.26 ms | 1.29 ms | 0 | 0.01 ms | - |
| core | ? | ? | 1 | 0.01 ms | 0.01 ms | 0.01 ms | 0.01 ms | 0 | 0.00 ms | - |
| core | PROJECTS | DuckDB | 54 | 1.43 ms | 5.14 ms | 8.88 ms | 11.6 ms | 0 | 0.01 ms | - |
| core | PROJECTS | H2 | 69 | 2.70 ms | 9.58 ms | 18.2 ms | 24.0 ms | 0 | 0.01 ms | - |
| core | PROJECTS | SQLite | 3 | 15.3 ms | 22.9 ms | 23.5 ms | 23.7 ms | 0 | 0.01 ms | - |
| core | SHARED | DuckDB | 10 | 0.69 ms | 0.97 ms | 1.02 ms | 1.04 ms | 0 | 0.01 ms | - |
| core | SHARED | SQLite | 4 | 0.07 ms | 0.12 ms | 0.12 ms | 0.12 ms | 0 | 0.00 ms | - |

### Run durations (start to end of the entry), every outcome

| suite | entry | depth | kind | outcome | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|---|
| compat | PlanRunner.stream | nested | DuckDB | failed | 10 | 1.44 ms | 11.4 ms | 15.9 ms | 17.1 ms |
| compat | PlanRunner.stream | nested | DuckDB | ok | 262 | 1.04 ms | 8.12 ms | 12.4 ms | 22.6 ms |
| compat | PlanRunner.stream | nested | H2 | failed | 22 | 1.17 ms | 3.42 ms | 4.50 ms | 4.78 ms |
| compat | PlanRunner.stream | nested | H2 | ok | 803 | 0.97 ms | 2.29 ms | 6.09 ms | 39.6 ms |
| compat | PlanRunner.stream | nested | SQLite | failed | 8 | 0.33 ms | 0.41 ms | 0.42 ms | 0.42 ms |
| compat | PlanRunner.stream | nested | SQLite | ok | 121 | 0.28 ms | 0.46 ms | 0.59 ms | 0.65 ms |
| compat | PlanRunner.stream | nested | SQLite+loads | ok | 15 | 0.44 ms | 3.08 ms | 5.98 ms | 6.70 ms |
| compat | PlanRunner.stream | nested | none (constant) | ok | 16 | 0.05 ms | 0.11 ms | 0.11 ms | 0.11 ms |
| compat | PlanRunner.stream | nested | system:SQLite+loads | ok | 4 | 0.75 ms | 0.80 ms | 0.81 ms | 0.81 ms |
| compat | PlanRunner.stream | outermost | DuckDB | ok | 119 | 1.08 ms | 4.42 ms | 12.4 ms | 17.7 ms |
| compat | PlanRunner.stream | outermost | H2 | failed | 3 | 0.95 ms | 1.36 ms | 1.40 ms | 1.41 ms |
| compat | PlanRunner.stream | outermost | H2 | ok | 19 | 0.74 ms | 5.62 ms | 8.66 ms | 9.42 ms |
| compat | PlanRunner.stream | outermost | none (constant) | ok | 7 | 0.06 ms | 0.07 ms | 0.07 ms | 0.07 ms |
| compat | ProductRun.run | outermost | DuckDB | failed | 13 | 1.41 ms | 18.3 ms | 18.8 ms | 18.9 ms |
| compat | ProductRun.run | outermost | DuckDB | ok | 262 | 1.71 ms | 15.2 ms | 21.3 ms | 36.5 ms |
| compat | ProductRun.run | outermost | H2 | failed | 24 | 1.19 ms | 3.48 ms | 4.62 ms | 4.95 ms |
| compat | ProductRun.run | outermost | H2 | ok | 803 | 1.09 ms | 4.29 ms | 8.62 ms | 54.5 ms |
| compat | ProductRun.run | outermost | SQLite | failed | 8 | 0.40 ms | 0.47 ms | 0.48 ms | 0.48 ms |
| compat | ProductRun.run | outermost | SQLite | ok | 121 | 0.34 ms | 0.52 ms | 0.73 ms | 1.13 ms |
| compat | ProductRun.run | outermost | SQLite+loads | failed | 3 | 0.10 ms | 0.12 ms | 0.12 ms | 0.12 ms |
| compat | ProductRun.run | outermost | SQLite+loads | ok | 15 | 0.64 ms | 3.64 ms | 6.19 ms | 6.82 ms |
| compat | ProductRun.run | outermost | none (constant) | ok | 16 | 0.11 ms | 0.29 ms | 0.38 ms | 0.40 ms |
| compat | ProductRun.run | outermost | system:SQLite+loads | ok | 4 | 0.91 ms | 0.97 ms | 0.98 ms | 0.98 ms |
| compat | ProgramRunner.run | outermost | DuckDB | failed | 246 | 1.87 ms | 12.4 ms | 17.0 ms | 25.5 ms |
| compat | ProgramRunner.run | outermost | DuckDB | ok | 422 | 2.69 ms | 11.4 ms | 18.2 ms | 101 ms |
| compat | ProgramRunner.run | outermost | H2 | failed | 88 | 1.33 ms | 12.7 ms | 16.4 ms | 19.3 ms |
| compat | ProgramRunner.run | outermost | H2 | ok | 259 | 1.22 ms | 9.72 ms | 46.7 ms | 596 ms |
| compat | ProgramRunner.run | outermost | SQLite | failed | 14 | 1.68 ms | 2.24 ms | 2.25 ms | 2.25 ms |
| compat | ProgramRunner.run | outermost | SQLite | ok | 33 | 0.75 ms | 1.26 ms | 1.54 ms | 1.60 ms |
| compat | ProgramRunner.run | outermost | SQLite,seedsteps:1 | ok | 8 | 0.54 ms | 1.13 ms | 1.33 ms | 1.38 ms |
| compat | ProgramRunner.run | outermost | SQLite,system:SQLite+loads,seedsteps:2 | ok | 1 | 1.11 ms | 1.11 ms | 1.11 ms | 1.11 ms |
| compat | ProgramRunner.run | outermost | SQLite,system:SQLite+loads,seedsteps:3 | ok | 1 | 3.75 ms | 3.75 ms | 3.75 ms | 3.75 ms |
| compat | ProgramRunner.run | outermost | none (constant) | failed | 37 | 0.16 ms | 0.20 ms | 0.25 ms | 0.28 ms |
| compat | ProgramRunner.run | outermost | none (constant) | ok | 15 | 0.08 ms | 0.31 ms | 0.31 ms | 0.31 ms |
| compat | ProgramRunner.run | outermost | system:SQLite+loads,seedsteps:1 | failed | 1 | 1.02 ms | 1.02 ms | 1.02 ms | 1.02 ms |
| compat | ProgramRunner.run | outermost | system:SQLite+loads,seedsteps:1 | ok | 4 | 0.88 ms | 12.4 ms | 14.0 ms | 14.4 ms |
| compat | ProgramRunner.run | outermost | system:SQLite+loads,seedsteps:2 | ok | 1 | 1.86 ms | 1.86 ms | 1.86 ms | 1.86 ms |
| core | PlanRunner.stream | nested | DuckDB | failed | 131 | 1.35 ms | 257 ms | 995 ms | 1,995 ms |
| core | PlanRunner.stream | nested | DuckDB | ok | 3667 | 1.22 ms | 6.58 ms | 21.4 ms | 389 ms |
| core | PlanRunner.stream | nested | H2 | failed | 84 | 0.77 ms | 4.95 ms | 7.81 ms | 9.99 ms |
| core | PlanRunner.stream | nested | H2 | ok | 2101 | 0.82 ms | 4.42 ms | 12.7 ms | 46.2 ms |
| core | PlanRunner.stream | nested | SQLite | failed | 4 | 0.92 ms | 1.49 ms | 1.52 ms | 1.52 ms |
| core | PlanRunner.stream | nested | SQLite | ok | 78 | 0.35 ms | 1.64 ms | 4.37 ms | 5.07 ms |
| core | PlanRunner.stream | nested | SQLite+loads | failed | 14 | 0.61 ms | 1.38 ms | 1.92 ms | 2.06 ms |
| core | PlanRunner.stream | nested | SQLite+loads | ok | 280 | 0.60 ms | 1.08 ms | 5.75 ms | 23.6 ms |
| core | PlanRunner.stream | nested | none (constant) | ok | 122 | 0.03 ms | 0.10 ms | 0.14 ms | 0.15 ms |
| core | PlanRunner.stream | outermost | DuckDB | failed | 17 | 1.62 ms | 11.2 ms | 11.4 ms | 11.4 ms |
| core | PlanRunner.stream | outermost | DuckDB | ok | 282 | 1.76 ms | 12.6 ms | 21.2 ms | 27.3 ms |
| core | PlanRunner.stream | outermost | H2 | failed | 15 | 1.28 ms | 8.18 ms | 9.85 ms | 10.3 ms |
| core | PlanRunner.stream | outermost | H2 | ok | 125 | 2.23 ms | 234 ms | 243 ms | 243 ms |
| core | PlanRunner.stream | outermost | SQLite | ok | 47 | 0.56 ms | 0.97 ms | 15.6 ms | 27.8 ms |
| core | PlanRunner.stream | outermost | SQLite+loads | failed | 2 | 1.27 ms | 1.70 ms | 1.74 ms | 1.75 ms |
| core | PlanRunner.stream | outermost | SQLite+loads | ok | 4 | 1.15 ms | 1.39 ms | 1.41 ms | 1.41 ms |
| core | PlanRunner.stream | outermost | none (constant) | ok | 13 | 0.03 ms | 0.06 ms | 0.06 ms | 0.06 ms |
| core | PlanRunner.stream | outermost | platform:SQLite | ok | 1 | 1.06 ms | 1.06 ms | 1.06 ms | 1.06 ms |
| core | ProductRun.run | outermost | DuckDB | failed | 138 | 1.38 ms | 504 ms | 1,006 ms | 1,998 ms |
| core | ProductRun.run | outermost | DuckDB | ok | 3667 | 1.30 ms | 7.16 ms | 25.6 ms | 389 ms |
| core | ProductRun.run | outermost | H2 | failed | 87 | 0.83 ms | 5.13 ms | 7.83 ms | 10.3 ms |
| core | ProductRun.run | outermost | H2 | ok | 2101 | 0.89 ms | 4.83 ms | 13.1 ms | 153 ms |
| core | ProductRun.run | outermost | SQLite | failed | 4 | 1.02 ms | 1.62 ms | 1.66 ms | 1.67 ms |
| core | ProductRun.run | outermost | SQLite | ok | 78 | 0.44 ms | 1.96 ms | 4.57 ms | 5.18 ms |
| core | ProductRun.run | outermost | SQLite+loads | failed | 14 | 0.72 ms | 1.55 ms | 2.01 ms | 2.13 ms |
| core | ProductRun.run | outermost | SQLite+loads | ok | 280 | 0.68 ms | 1.16 ms | 9.31 ms | 103 ms |
| core | ProductRun.run | outermost | none (constant) | ok | 122 | 0.08 ms | 0.19 ms | 0.35 ms | 0.58 ms |
| core | ProgramRunner.run | outermost | DuckDB | failed | 5 | 0.16 ms | 2.64 ms | 2.92 ms | 2.99 ms |
| core | ProgramRunner.run | outermost | DuckDB | ok | 9 | 1.37 ms | 4.56 ms | 4.57 ms | 4.57 ms |
| core | ProgramRunner.run | outermost | none (constant) | ok | 1 | 0.47 ms | 0.47 ms | 0.47 ms | 0.47 ms |
| corpus_duckdb2 | ProgramRunner.run | outermost | DuckDB | failed | 143 | 3.16 ms | 40.8 ms | 55.0 ms | 84.1 ms |
| corpus_duckdb2 | ProgramRunner.run | outermost | DuckDB | ok | 2891 | 5.65 ms | 33.3 ms | 56.5 ms | 264 ms |
| corpus_duckdb2 | ProgramRunner.run | outermost | none (constant) | failed | 17 | 0.19 ms | 0.26 ms | 0.26 ms | 0.26 ms |
| corpus_duckdb2 | ProgramRunner.run | outermost | none (constant) | ok | 5 | 0.04 ms | 0.42 ms | 0.49 ms | 0.51 ms |
| corpus_h2_2 | ProgramRunner.run | outermost | H2 | failed | 130 | 1.17 ms | 11.4 ms | 27.6 ms | 61.4 ms |
| corpus_h2_2 | ProgramRunner.run | outermost | H2 | ok | 2764 | 1.26 ms | 8.41 ms | 26.3 ms | 670 ms |
| corpus_h2_2 | ProgramRunner.run | outermost | none (constant) | failed | 18 | 0.11 ms | 0.32 ms | 0.52 ms | 0.57 ms |
| corpus_h2_2 | ProgramRunner.run | outermost | none (constant) | ok | 5 | 0.05 ms | 0.06 ms | 0.06 ms | 0.06 ms |
| pct_relation | PlanRunner.stream | nested | DuckDB | ok | 474 | 2.07 ms | 5.09 ms | 10.3 ms | 699 ms |
| pct_relation | PlanRunner.stream | nested | H2 | ok | 457 | 1.08 ms | 2.89 ms | 11.8 ms | 37.8 ms |
| pct_relation | ProductRun.run | outermost | DuckDB | ok | 474 | 11.9 ms | 20.6 ms | 24.4 ms | 724 ms |
| pct_relation | ProductRun.run | outermost | H2 | ok | 457 | 2.09 ms | 4.46 ms | 13.6 ms | 271 ms |
| stress2 | ProgramRunner.run | outermost | DuckDB | failed | 8 | 0.80 ms | 2.33 ms | 2.97 ms | 3.13 ms |
| stress2 | ProgramRunner.run | outermost | DuckDB | ok | 5803 | 1.25 ms | 3.68 ms | 4.66 ms | 856 ms |
| stress2 | ProgramRunner.run | outermost | H2 | failed | 24 | 0.20 ms | 0.31 ms | 1.18 ms | 1.43 ms |
| stress2 | ProgramRunner.run | outermost | H2 | ok | 5719 | 0.31 ms | 0.72 ms | 1.63 ms | 311 ms |

### Outermost runs by session source

| suite | kind | source | outcome | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|
| compat | DuckDB | Acquired | ok | 113 | 1.10 ms | 4.24 ms | 8.84 ms | 12.6 ms |
| compat | DuckDB | Given/Given | failed | 9 | 1.69 ms | 12.5 ms | 16.8 ms | 17.9 ms |
| compat | DuckDB | Given/Given | ok | 174 | 0.95 ms | 4.43 ms | 12.0 ms | 23.3 ms |
| compat | DuckDB | Marked | failed | 246 | 1.87 ms | 12.4 ms | 17.0 ms | 25.5 ms |
| compat | DuckDB | Marked | ok | 422 | 2.69 ms | 11.4 ms | 18.2 ms | 101 ms |
| compat | DuckDB | ProjectDatabases/Admitting | ok | 1 | 36.5 ms | 36.5 ms | 36.5 ms | 36.5 ms |
| compat | DuckDB | ProjectDatabases/Shared | failed | 4 | 0.20 ms | 16.1 ms | 18.4 ms | 18.9 ms |
| compat | DuckDB | ProjectDatabases/Shared | ok | 87 | 7.60 ms | 18.8 ms | 21.8 ms | 33.0 ms |
| compat | DuckDB | Shared | ok | 6 | 0.68 ms | 16.3 ms | 17.4 ms | 17.7 ms |
| compat | H2 | Given | failed | 3 | 0.95 ms | 1.36 ms | 1.40 ms | 1.41 ms |
| compat | H2 | Given | ok | 15 | 0.55 ms | 1.62 ms | 2.00 ms | 2.09 ms |
| compat | H2 | Given/Admitting | failed | 8 | 1.22 ms | 3.44 ms | 3.50 ms | 3.52 ms |
| compat | H2 | Given/Admitting | ok | 350 | 0.87 ms | 1.93 ms | 5.16 ms | 54.5 ms |
| compat | H2 | Given/Given | failed | 14 | 1.23 ms | 2.77 ms | 4.52 ms | 4.95 ms |
| compat | H2 | Given/Given | ok | 315 | 1.28 ms | 2.27 ms | 5.35 ms | 29.9 ms |
| compat | H2 | Marked | failed | 88 | 1.33 ms | 12.7 ms | 16.4 ms | 19.3 ms |
| compat | H2 | Marked | ok | 259 | 1.22 ms | 9.72 ms | 46.7 ms | 596 ms |
| compat | H2 | None/Given | failed | 1 | 0.54 ms | 0.54 ms | 0.54 ms | 0.54 ms |
| compat | H2 | ProjectDatabases/Admitting | failed | 1 | 0.26 ms | 0.26 ms | 0.26 ms | 0.26 ms |
| compat | H2 | ProjectDatabases/Admitting | ok | 50 | 1.49 ms | 3.66 ms | 8.42 ms | 8.44 ms |
| compat | H2 | ProjectDatabases/Shared | ok | 88 | 2.05 ms | 8.63 ms | 12.5 ms | 12.9 ms |
| compat | H2 | Shared | ok | 4 | 3.97 ms | 8.79 ms | 9.30 ms | 9.42 ms |
| compat | SQLite | Given/Given | failed | 8 | 0.40 ms | 0.47 ms | 0.48 ms | 0.48 ms |
| compat | SQLite | Given/Given | ok | 120 | 0.34 ms | 0.51 ms | 0.64 ms | 0.75 ms |
| compat | SQLite | Marked | failed | 14 | 1.68 ms | 2.24 ms | 2.25 ms | 2.25 ms |
| compat | SQLite | Marked | ok | 33 | 0.75 ms | 1.26 ms | 1.54 ms | 1.60 ms |
| compat | SQLite | ProjectDatabases/Shared | ok | 1 | 1.13 ms | 1.13 ms | 1.13 ms | 1.13 ms |
| compat | SQLite+loads | Given/Given | ok | 12 | 0.57 ms | 3.95 ms | 6.25 ms | 6.82 ms |
| compat | SQLite+loads | ProjectDatabases/Shared | failed | 3 | 0.10 ms | 0.12 ms | 0.12 ms | 0.12 ms |
| compat | SQLite+loads | ProjectDatabases/Shared | ok | 3 | 1.48 ms | 2.20 ms | 2.26 ms | 2.28 ms |
| compat | SQLite,seedsteps:1 | Marked | ok | 8 | 0.54 ms | 1.13 ms | 1.33 ms | 1.38 ms |
| compat | SQLite,system:SQLite+loads,seedsteps:2 | Marked | ok | 1 | 1.11 ms | 1.11 ms | 1.11 ms | 1.11 ms |
| compat | SQLite,system:SQLite+loads,seedsteps:3 | Marked | ok | 1 | 3.75 ms | 3.75 ms | 3.75 ms | 3.75 ms |
| compat | none (constant) | Given | ok | 7 | 0.06 ms | 0.07 ms | 0.07 ms | 0.07 ms |
| compat | none (constant) | Given/Admitting | ok | 14 | 0.11 ms | 0.20 ms | 0.24 ms | 0.25 ms |
| compat | none (constant) | Marked | failed | 37 | 0.16 ms | 0.20 ms | 0.25 ms | 0.28 ms |
| compat | none (constant) | Marked | ok | 15 | 0.08 ms | 0.31 ms | 0.31 ms | 0.31 ms |
| compat | none (constant) | ProjectDatabases/Admitting | ok | 2 | 0.23 ms | 0.38 ms | 0.39 ms | 0.40 ms |
| compat | system:SQLite+loads | Given/Given | ok | 3 | 0.94 ms | 0.97 ms | 0.98 ms | 0.98 ms |
| compat | system:SQLite+loads | ProjectDatabases/Shared | ok | 1 | 0.72 ms | 0.72 ms | 0.72 ms | 0.72 ms |
| compat | system:SQLite+loads,seedsteps:1 | Marked | failed | 1 | 1.02 ms | 1.02 ms | 1.02 ms | 1.02 ms |
| compat | system:SQLite+loads,seedsteps:1 | Marked | ok | 4 | 0.88 ms | 12.4 ms | 14.0 ms | 14.4 ms |
| compat | system:SQLite+loads,seedsteps:2 | Marked | ok | 1 | 1.86 ms | 1.86 ms | 1.86 ms | 1.86 ms |
| core | DuckDB | Acquired | failed | 9 | 1.25 ms | 2.59 ms | 2.91 ms | 2.99 ms |
| core | DuckDB | Acquired | ok | 239 | 1.56 ms | 6.37 ms | 9.55 ms | 10.2 ms |
| core | DuckDB | Given | failed | 8 | 1.74 ms | 6.94 ms | 8.90 ms | 9.39 ms |
| core | DuckDB | Given | ok | 42 | 1.71 ms | 21.0 ms | 23.9 ms | 25.4 ms |
| core | DuckDB | Given/Admitting | failed | 86 | 1.10 ms | 4.69 ms | 8.65 ms | 9.52 ms |
| core | DuckDB | Given/Admitting | ok | 2977 | 1.18 ms | 6.39 ms | 25.5 ms | 389 ms |
| core | DuckDB | Given/Given | failed | 34 | 3.68 ms | 8.81 ms | 10.4 ms | 10.4 ms |
| core | DuckDB | Given/Given | ok | 569 | 3.06 ms | 7.69 ms | 11.9 ms | 124 ms |
| core | DuckDB | None/Given | ok | 1 | 12.6 ms | 12.6 ms | 12.6 ms | 12.6 ms |
| core | DuckDB | None/Refusing | failed | 4 | 0.08 ms | 0.12 ms | 0.12 ms | 0.12 ms |
| core | DuckDB | ProjectDatabases/Admitting | failed | 12 | 510 ms | 1,454 ms | 1,889 ms | 1,998 ms |
| core | DuckDB | ProjectDatabases/Admitting | ok | 104 | 1.98 ms | 15.8 ms | 28.5 ms | 31.8 ms |
| core | DuckDB | ProjectDatabases/Shared | failed | 2 | 5.26 ms | 9.88 ms | 10.3 ms | 10.4 ms |
| core | DuckDB | ProjectDatabases/Shared | ok | 16 | 9.42 ms | 57.7 ms | 104 ms | 115 ms |
| core | DuckDB | Refusing | failed | 2 | 0.25 ms | 0.34 ms | 0.35 ms | 0.35 ms |
| core | DuckDB | Shared | failed | 3 | 11.1 ms | 11.4 ms | 11.4 ms | 11.4 ms |
| core | DuckDB | Shared | ok | 10 | 15.7 ms | 23.0 ms | 26.4 ms | 27.3 ms |
| core | H2 | Acquired | failed | 2 | 1.10 ms | 1.50 ms | 1.53 ms | 1.54 ms |
| core | H2 | Acquired | ok | 51 | 2.46 ms | 4.53 ms | 21.7 ms | 38.3 ms |
| core | H2 | Given | failed | 10 | 1.26 ms | 8.93 ms | 10.00 ms | 10.3 ms |
| core | H2 | Given | ok | 53 | 0.85 ms | 4.30 ms | 20.3 ms | 37.1 ms |
| core | H2 | Given/Admitting | failed | 63 | 0.60 ms | 1.92 ms | 4.08 ms | 7.43 ms |
| core | H2 | Given/Admitting | ok | 1730 | 0.78 ms | 3.04 ms | 12.2 ms | 49.8 ms |
| core | H2 | Given/Given | failed | 16 | 1.72 ms | 5.91 ms | 6.49 ms | 6.63 ms |
| core | H2 | Given/Given | ok | 308 | 2.09 ms | 6.60 ms | 16.0 ms | 28.5 ms |
| core | H2 | None/Given | failed | 1 | 0.27 ms | 0.27 ms | 0.27 ms | 0.27 ms |
| core | H2 | None/Given | ok | 1 | 1.34 ms | 1.34 ms | 1.34 ms | 1.34 ms |
| core | H2 | ProjectDatabases/Admitting | failed | 5 | 4.89 ms | 9.27 ms | 10.1 ms | 10.3 ms |
| core | H2 | ProjectDatabases/Admitting | ok | 59 | 2.88 ms | 10.7 ms | 73.4 ms | 153 ms |
| core | H2 | ProjectDatabases/Shared | failed | 2 | 3.02 ms | 4.08 ms | 4.18 ms | 4.20 ms |
| core | H2 | ProjectDatabases/Shared | ok | 3 | 9.77 ms | 14.6 ms | 15.0 ms | 15.1 ms |
| core | H2 | Shared | failed | 3 | 1.47 ms | 2.28 ms | 2.35 ms | 2.36 ms |
| core | H2 | Shared | ok | 21 | 4.71 ms | 243 ms | 243 ms | 243 ms |
| core | SQLite | Acquired | ok | 47 | 0.56 ms | 0.97 ms | 15.6 ms | 27.8 ms |
| core | SQLite | Given/Admitting | ok | 48 | 0.39 ms | 1.72 ms | 3.45 ms | 3.88 ms |
| core | SQLite | Given/Given | failed | 4 | 1.02 ms | 1.62 ms | 1.66 ms | 1.67 ms |
| core | SQLite | Given/Given | ok | 30 | 0.49 ms | 3.10 ms | 4.95 ms | 5.18 ms |
| core | SQLite+loads | Given/Given | failed | 14 | 0.72 ms | 1.55 ms | 2.01 ms | 2.13 ms |
| core | SQLite+loads | Given/Given | ok | 277 | 0.68 ms | 1.12 ms | 1.73 ms | 7.65 ms |
| core | SQLite+loads | ProjectDatabases/Shared | ok | 3 | 26.0 ms | 95.1 ms | 101 ms | 103 ms |
| core | SQLite+loads | Shared | failed | 2 | 1.27 ms | 1.70 ms | 1.74 ms | 1.75 ms |
| core | SQLite+loads | Shared | ok | 4 | 1.15 ms | 1.39 ms | 1.41 ms | 1.41 ms |
| core | none (constant) | Given | ok | 13 | 0.03 ms | 0.06 ms | 0.06 ms | 0.06 ms |
| core | none (constant) | Given/Admitting | ok | 34 | 0.07 ms | 0.16 ms | 0.19 ms | 0.20 ms |
| core | none (constant) | Given/Given | ok | 84 | 0.09 ms | 0.19 ms | 0.29 ms | 0.37 ms |
| core | none (constant) | ProjectDatabases/Admitting | ok | 4 | 0.10 ms | 0.51 ms | 0.56 ms | 0.58 ms |
| core | none (constant) | Refusing | ok | 1 | 0.47 ms | 0.47 ms | 0.47 ms | 0.47 ms |
| core | platform:SQLite | Acquired | ok | 1 | 1.06 ms | 1.06 ms | 1.06 ms | 1.06 ms |
| corpus_duckdb2 | DuckDB | Marked | failed | 143 | 3.16 ms | 40.8 ms | 55.0 ms | 84.1 ms |
| corpus_duckdb2 | DuckDB | Marked | ok | 2891 | 5.65 ms | 33.3 ms | 56.5 ms | 264 ms |
| corpus_duckdb2 | none (constant) | Marked | failed | 17 | 0.19 ms | 0.26 ms | 0.26 ms | 0.26 ms |
| corpus_duckdb2 | none (constant) | Marked | ok | 5 | 0.04 ms | 0.42 ms | 0.49 ms | 0.51 ms |
| corpus_h2_2 | H2 | Marked | failed | 130 | 1.17 ms | 11.4 ms | 27.6 ms | 61.4 ms |
| corpus_h2_2 | H2 | Marked | ok | 2764 | 1.26 ms | 8.41 ms | 26.3 ms | 670 ms |
| corpus_h2_2 | none (constant) | Marked | failed | 18 | 0.11 ms | 0.32 ms | 0.52 ms | 0.57 ms |
| corpus_h2_2 | none (constant) | Marked | ok | 5 | 0.05 ms | 0.06 ms | 0.06 ms | 0.06 ms |
| pct_relation | DuckDB | Fresh/Shared | ok | 474 | 11.9 ms | 20.6 ms | 24.4 ms | 724 ms |
| pct_relation | H2 | Fresh/Shared | ok | 457 | 2.09 ms | 4.46 ms | 13.6 ms | 271 ms |
| stress2 | DuckDB | Marked | failed | 8 | 0.80 ms | 2.33 ms | 2.97 ms | 3.13 ms |
| stress2 | DuckDB | Marked | ok | 5803 | 1.25 ms | 3.68 ms | 4.66 ms | 856 ms |
| stress2 | H2 | Marked | failed | 24 | 0.20 ms | 0.31 ms | 1.18 ms | 1.43 ms |
| stress2 | H2 | Marked | ok | 5719 | 0.31 ms | 0.72 ms | 1.63 ms | 311 ms |

### Outermost runs that acquired a kept in-memory database (start to end of the run)

| suite | kind | built in the run? | outcome | n | p50 | p95 | p99 | max | lock held in run p50 | p99 | max |
|---|---|---|---|---|---|---|---|---|---|---|---|
| compat | DuckDB | built one | failed | 1 | 18.9 ms | 18.9 ms | 18.9 ms | 18.9 ms | 0.79 ms | 0.79 ms | 0.79 ms |
| compat | DuckDB | built one | ok | 5 | 18.4 ms | 35.8 ms | 36.3 ms | 36.5 ms | 0.96 ms | 4.73 ms | 4.88 ms |
| compat | DuckDB | kept only | ok | 87 | 6.29 ms | 18.6 ms | 19.2 ms | 20.0 ms | 1.35 ms | 12.4 ms | 12.7 ms |
| compat | H2 | built one | ok | 10 | 2.53 ms | 8.71 ms | 9.28 ms | 9.42 ms | 0.75 ms | 2.28 ms | 2.35 ms |
| compat | H2 | kept only | ok | 129 | 1.55 ms | 8.43 ms | 11.6 ms | 12.9 ms | 1.12 ms | 6.10 ms | 6.69 ms |
| compat | SQLite | built one | ok | 1 | 1.13 ms | 1.13 ms | 1.13 ms | 1.13 ms | 0.25 ms | 0.25 ms | 0.25 ms |
| compat | SQLite+loads | built one | ok | 3 | 1.48 ms | 2.20 ms | 2.26 ms | 2.28 ms | 0.14 ms | 0.18 ms | 0.18 ms |
| core | DuckDB | built one | failed | 1 | 321 ms | 321 ms | 321 ms | 321 ms | 3.18 ms | 3.18 ms | 3.18 ms |
| core | DuckDB | built one | ok | 16 | 19.0 ms | 38.3 ms | 38.4 ms | 38.4 ms | 1.03 ms | 4.46 ms | 4.72 ms |
| core | DuckDB | kept only | failed | 3 | 2.77 ms | 4.80 ms | 4.98 ms | 5.03 ms | 2.58 ms | 4.66 ms | 4.70 ms |
| core | DuckDB | kept only | ok | 35 | 1.61 ms | 6.30 ms | 10.2 ms | 12.0 ms | 1.42 ms | 9.85 ms | 11.6 ms |
| core | H2 | built one | failed | 1 | 4.20 ms | 4.20 ms | 4.20 ms | 4.20 ms | 0.47 ms | 0.47 ms | 0.47 ms |
| core | H2 | built one | ok | 12 | 7.40 ms | 193 ms | 233 ms | 243 ms | 0.79 ms | 22.4 ms | 24.0 ms |
| core | H2 | kept only | failed | 4 | 5.06 ms | 9.52 ms | 10.1 ms | 10.3 ms | 4.84 ms | 9.89 ms | 10.0 ms |
| core | H2 | kept only | ok | 67 | 2.88 ms | 238 ms | 243 ms | 243 ms | 2.46 ms | 11.4 ms | 15.5 ms |
| core | SQLite+loads | built one | ok | 5 | 1.41 ms | 87.4 ms | 99.7 ms | 103 ms | 0.12 ms | 22.9 ms | 23.7 ms |
| core | SQLite+loads | kept only | ok | 2 | 7.84 ms | 14.8 ms | 15.4 ms | 15.5 ms | 7.67 ms | 15.2 ms | 15.3 ms |

### Seeding programs: a database the harness seeds with a model's data (a proxy for a kept build)

| suite | JVM | kind | seed runs | distinct sessions seeded | seed p50 | seed p95 | seed max | rows p50 | rows p95 | rows max | tables max | duckdb_memory p50 | p95 | max | heap delta p50 | p95 | max |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| compat | //compatibility/test-runner:tests | DuckDB | 78 | 77 | 9.75 ms | 17.3 ms | 101 ms | 4.00 | 5.00 | 2,000 | 2 | 1,132 KiB | 1,132 KiB | 1,580 KiB | - | - | - |
| compat | //compatibility/test-runner:tests | H2 | 57 | 57 | 1.61 ms | 10.1 ms | 73.9 ms | 4.00 | 5.00 | 2,000 | 2 | - | - | - | - | - | - |
| compat | //compatibility/test-runner:tests | SQLite | 10 | 10 | 0.63 ms | 2.71 ms | 3.78 ms | 2.00 | 1,101 | 2,000 | 1 | - | - | - | - | - | - |
| compat | //compatibility/test-runner:tests | system:SQLite | 5 | 5 | 0.97 ms | 11.9 ms | 14.4 ms | 0.00 | 0.00 | 0 | 0 | - | - | - | - | - | - |
| compat | //test-runner:runner_tests_integration_h2 | H2 | 7 | 2 | 6.22 ms | 520 ms | 597 ms | 0.00 | 0.00 | 0 | 0 | - | - | - | - | - | - |
| corpus_duckdb2 | corpus_duckdb2 | DuckDB | 12 | 7 | 10.4 ms | 19.0 ms | 25.8 ms | 155 | 317 | 332 | 79 | 4,332 KiB | 12,970 KiB | 16,688 KiB | - | - | - |
| corpus_h2_2 | corpus_h2_2 | H2 | 12 | 7 | 2.35 ms | 13.0 ms | 19.9 ms | 155 | 161 | 166 | 41 | - | - | - | - | - | - |
| stress2 | //compatibility/test-runner:stress_suites | DuckDB | 16 | 16 | 3.87 ms | 232 ms | 858 ms | 11.0 | 1,292 | 5,031 | 399 | 1,740 KiB | 104,302 KiB | 394,374 KiB | - | - | - |
| stress2 | //compatibility/test-runner:stress_suites_h2 | H2 | 16 | 16 | 1.79 ms | 82.1 ms | 312 ms | 11.0 | 1,292 | 5,031 | 399 | - | - | - | - | - | - |

