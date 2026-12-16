JVMs read: 10

### JVMs

| suite | target / JVM | builds | distinct keys | distinct contents (kind, table:rows) | peak live kept | live at end | acquisitions | lock holds | outermost runs | JVM life |
|---|---|---|---|---|---|---|---|---|---|---|
| heap-core | //core:core_tests_server | 12 | 12 | 6 | 12 | 12 | 44 | 44 | 105 | 38.0 s |
| heap-core | //core:core_tests_integration_h2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2116 | 25.2 s |
| heap-core | //core:core_tests_integration | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2225 | 53.7 s |
| heap-core | //core:core_tests_exec | 16 | 16 | 13 | 16 | 16 | 28 | 15 | 1296 | 20.2 s |
| heap-compat | //core:core_edge_tests | 8 | 8 | 4 | 8 | 8 | 79 | 76 | 789 | 36.0 s |
| heap-compat | //core:core_edge_tests_integration_h2 | 1 | 1 | 1 | 1 | 1 | 3 | 0 | 548 | 6.29 s |
| heap-compat | //core:core_tests_lowering | 4 | 4 | 4 | 4 | 4 | 6 | 6 | 154 | 5.93 s |
| heap-compat | //compatibility/test-runner:tests | 19 | 19 | 14 | 19 | 19 | 233 | 233 | 1986 | 75.9 s |
| heap-stress | //compatibility/test-runner:stress_suites | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5811 | 30.5 s |
| heap-stress | //compatibility/test-runner:stress_suites_h2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5743 | 23.5 s |

### Build cost (open + loads), rows

| suite | store | kind | builds | build p50 | build p95 | build max | loads-only p50 | rows p50 | rows p95 | rows max | tables p50 | tables max |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| heap-compat | NAMED | H2, cold (first of its engine in the JVM) | 1 | 3.67 ms | 3.67 ms | 3.67 ms | 2.06 ms | 2.00 | 2.00 | 2 | 1.00 | 1 |
| heap-compat | NAMED | H2, warm | 1 | 4.08 ms | 4.08 ms | 4.08 ms | 2.32 ms | 2.00 | 2.00 | 2 | 1.00 | 1 |
| heap-compat | PROJECTS | DuckDB, cold (first of its engine in the JVM) | 2 | 14.3 ms | 18.2 ms | 18.6 ms | 3.63 ms | 1.50 | 2.85 | 3 | 0.50 | 1 |
| heap-compat | PROJECTS | DuckDB, warm | 8 | 14.4 ms | 27.3 ms | 28.1 ms | 5.53 ms | 2.00 | 2,325 | 2,500 | 1.00 | 2 |
| heap-compat | PROJECTS | H2, cold (first of its engine in the JVM) | 2 | 53.7 ms | 96.5 ms | 101 ms | 0.40 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| heap-compat | PROJECTS | H2, warm | 11 | 1.73 ms | 6.35 ms | 10.0 ms | 0.08 ms | 0.00 | 1,001 | 2,000 | 0.00 | 1 |
| heap-compat | PROJECTS | SQLite, cold (first of its engine in the JVM) | 2 | 46.4 ms | 87.3 ms | 91.8 ms | 3.05 ms | 2.00 | 2.90 | 3 | 1.00 | 1 |
| heap-compat | PROJECTS | SQLite, warm | 4 | 1.36 ms | 2.73 ms | 2.93 ms | 0.75 ms | 2.50 | 1,700 | 2,000 | 1.00 | 2 |
| heap-compat | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 9.90 ms | 9.90 ms | 9.90 ms | 1.19 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| heap-core | NAMED | H2, cold (first of its engine in the JVM) | 1 | 231 ms | 231 ms | 231 ms | 227 ms | 100,000 | 100,000 | 100,000 | 1.00 | 1 |
| heap-core | NAMED | H2, warm | 4 | 1.76 ms | 4.04 ms | 4.42 ms | 0.58 ms | 1.00 | 2.70 | 3 | 1.00 | 1 |
| heap-core | PROJECTS | DuckDB, cold (first of its engine in the JVM) | 1 | 306 ms | 306 ms | 306 ms | 1.21 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| heap-core | PROJECTS | DuckDB, warm | 7 | 15.6 ms | 27.5 ms | 31.2 ms | 3.14 ms | 2.00 | 1,401 | 2,000 | 1.00 | 1 |
| heap-core | PROJECTS | H2, cold (first of its engine in the JVM) | 1 | 104 ms | 104 ms | 104 ms | 0.06 ms | 0.00 | 0.00 | 0 | 0.00 | 0 |
| heap-core | PROJECTS | H2, warm | 3 | 4.48 ms | 4.58 ms | 4.59 ms | 2.52 ms | 2.00 | 2.00 | 2 | 1.00 | 1 |
| heap-core | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 13.3 ms | 13.3 ms | 13.3 ms | 3.24 ms | 1.00 | 1.00 | 1 | 1.00 | 1 |
| heap-core | SHARED | DuckDB, warm | 7 | 10.0 ms | 11.3 ms | 11.3 ms | 1.90 ms | 1.00 | 2.40 | 3 | 1.00 | 1 |
| heap-core | SHARED | SQLite, cold (first of its engine in the JVM) | 1 | 0.98 ms | 0.98 ms | 0.98 ms | 0.55 ms | 3.00 | 3.00 | 3 | 1.00 | 1 |
| heap-core | SHARED | SQLite, warm | 2 | 0.86 ms | 0.89 ms | 0.89 ms | 0.44 ms | 1.00 | 1.00 | 1 | 1.00 | 1 |

### Memory once built

| suite | store | kind | duckdb_memory n | p50 | p95 | max | heap-delta n | p50 | p95 | max | RSS delta p50 (noisy) | RSS delta p95 (noisy) | threads|memory_limit |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| heap-compat | NAMED | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 1 | 29.8 KiB | 29.8 KiB | 29.8 KiB | -16,316 KiB | -16,316 KiB |  |
| heap-compat | NAMED | H2, warm | 0 | - | - | - | 1 | -35.6 KiB | -35.6 KiB | -35.6 KiB | -154,828 KiB | -154,828 KiB |  |
| heap-compat | PROJECTS | DuckDB, cold (first of its engine in the JVM) | 2 | 295 KiB | 560 KiB | 590 KiB | 2 | -80.8 KiB | -4.74 KiB | 3.71 KiB | -15,430 KiB | -6,673 KiB | 4|10.6 GiB |
| heap-compat | PROJECTS | DuckDB, warm | 8 | 565 KiB | 1,585 KiB | 1,588 KiB | 8 | -0.93 KiB | 1.24 KiB | 1.35 KiB | -12,658 KiB | 9,062 KiB | 4|10.6 GiB |
| heap-compat | PROJECTS | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 2 | 257 KiB | 462 KiB | 485 KiB | -14,084 KiB | 3,639 KiB |  |
| heap-compat | PROJECTS | H2, warm | 0 | - | - | - | 11 | 21.2 KiB | 517 KiB | 1,002 KiB | 0.00 KiB | 676 KiB |  |
| heap-compat | PROJECTS | SQLite, cold (first of its engine in the JVM) | 0 | - | - | - | 2 | 230 KiB | 436 KiB | 459 KiB | 2,208 KiB | 4,098 KiB |  |
| heap-compat | PROJECTS | SQLite, warm | 0 | - | - | - | 4 | 1.04 KiB | 2.23 KiB | 2.30 KiB | -1,736 KiB | 1,253 KiB |  |
| heap-compat | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 0.00 KiB | 0.00 KiB | 0.00 KiB | 1 | 2.86 KiB | 2.86 KiB | 2.86 KiB | -12,388 KiB | -12,388 KiB | 4|10.6 GiB |
| heap-core | NAMED | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 1 | 10,089 KiB | 10,089 KiB | 10,089 KiB | 130,368 KiB | 130,368 KiB |  |
| heap-core | NAMED | H2, warm | 0 | - | - | - | 4 | 25.4 KiB | 26.8 KiB | 26.8 KiB | 18.0 KiB | 123 KiB |  |
| heap-core | PROJECTS | DuckDB, cold (first of its engine in the JVM) | 1 | 0.00 KiB | 0.00 KiB | 0.00 KiB | 1 | 687 KiB | 687 KiB | 687 KiB | 1,556 KiB | 1,556 KiB | 4|10.6 GiB |
| heap-core | PROJECTS | DuckDB, warm | 7 | 556 KiB | 1,278 KiB | 1,580 KiB | 7 | 2.06 KiB | 4.56 KiB | 4.86 KiB | -7,844 KiB | 1,356 KiB | 4|10.6 GiB |
| heap-core | PROJECTS | H2, cold (first of its engine in the JVM) | 0 | - | - | - | 1 | 405 KiB | 405 KiB | 405 KiB | 4,052 KiB | 4,052 KiB |  |
| heap-core | PROJECTS | H2, warm | 0 | - | - | - | 3 | 31.3 KiB | 32.0 KiB | 32.1 KiB | 576 KiB | 828 KiB |  |
| heap-core | SHARED | DuckDB, cold (first of its engine in the JVM) | 1 | 68.0 KiB | 68.0 KiB | 68.0 KiB | 1 | 1.77 KiB | 1.77 KiB | 1.77 KiB | -9,284 KiB | -9,284 KiB | 4|10.6 GiB |
| heap-core | SHARED | DuckDB, warm | 7 | 68.0 KiB | 68.0 KiB | 68.0 KiB | 7 | -2.31 KiB | 42.9 KiB | 61.5 KiB | -144 KiB | 1,254 KiB | 4|10.6 GiB |
| heap-core | SHARED | SQLite, cold (first of its engine in the JVM) | 0 | - | - | - | 1 | 4.33 KiB | 4.33 KiB | 4.33 KiB | 60.0 KiB | 60.0 KiB |  |
| heap-core | SHARED | SQLite, warm | 0 | - | - | - | 2 | 2.32 KiB | 2.78 KiB | 2.83 KiB | -19,520 KiB | -1,696 KiB |  |

### Reuse and idle gaps (acquisitions per kept database)

| suite | JVM | store | kind | kept dbs | acquisitions | never reused | uses p50 | uses max | gaps | max gap | gaps > 60 s | gaps > 600 s | last use to JVM end p50 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| heap-core | //core:core_tests_server | PROJECTS | DuckDB | 8 | 38 | 4 | 2.50 | 21 | 30 | 2.06 s | 0 | 0 | 2.09 s |
| heap-core | //core:core_tests_server | PROJECTS | H2 | 4 | 6 | 3 | 1.00 | 3 | 2 | 0.02 s | 0 | 0 | 1.61 s |
| heap-core | //core:core_tests_exec | NAMED | H2 | 5 | 14 | 2 | 2.00 | 8 | 9 | 0.00 s | 0 | 0 | 5.21 s |
| heap-core | //core:core_tests_exec | SHARED | DuckDB | 8 | 10 | 6 | 1.00 | 2 | 2 | 0.00 s | 0 | 0 | 12.1 s |
| heap-core | //core:core_tests_exec | SHARED | SQLite | 3 | 4 | 2 | 1.00 | 2 | 1 | 0.00 s | 0 | 0 | 3.64 s |
| heap-compat | //core:core_edge_tests | NAMED | H2 | 1 | 3 | 0 | 3.00 | 3 | 2 | 0.01 s | 0 | 0 | 21.8 s |
| heap-compat | //core:core_edge_tests | PROJECTS | DuckDB | 3 | 13 | 1 | 3.00 | 9 | 10 | 0.02 s | 0 | 0 | 19.6 s |
| heap-compat | //core:core_edge_tests | PROJECTS | H2 | 4 | 63 | 1 | 15.0 | 32 | 59 | 0.28 s | 0 | 0 | 30.2 s |
| heap-compat | //core:core_edge_tests_integration_h2 | NAMED | H2 | 1 | 3 | 0 | 3.00 | 3 | 2 | 0.01 s | 0 | 0 | 0.28 s |
| heap-compat | //core:core_tests_lowering | PROJECTS | DuckDB | 2 | 3 | 1 | 1.50 | 2 | 1 | 0.01 s | 0 | 0 | 3.82 s |
| heap-compat | //core:core_tests_lowering | PROJECTS | SQLite | 2 | 3 | 1 | 1.50 | 2 | 1 | 0.04 s | 0 | 0 | 3.56 s |
| heap-compat | //compatibility/test-runner:tests | PROJECTS | DuckDB | 5 | 88 | 4 | 1.00 | 84 | 83 | 11.5 s | 0 | 0 | 52.8 s |
| heap-compat | //compatibility/test-runner:tests | PROJECTS | H2 | 9 | 136 | 6 | 1.00 | 82 | 127 | 9.24 s | 0 | 0 | 52.2 s |
| heap-compat | //compatibility/test-runner:tests | PROJECTS | SQLite | 4 | 4 | 4 | 1.00 | 1 | 0 | - | 0 | 0 | 52.7 s |
| heap-compat | //compatibility/test-runner:tests | SHARED | DuckDB | 1 | 5 | 0 | 5.00 | 5 | 4 | 0.02 s | 0 | 0 | 69.1 s |

### Time in the store's get-or-build call (a hit includes waiting for another request's build)

| suite | store | kind | hit/build | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|
| heap-compat | NAMED | H2 | build | 2 | 203 ms | 206 ms | 207 ms | 207 ms |
| heap-compat | NAMED | H2 | hit | 4 | 0.02 ms | 0.03 ms | 0.04 ms | 0.04 ms |
| heap-compat | PROJECTS | DuckDB | build | 10 | 223 ms | 265 ms | 276 ms | 279 ms |
| heap-compat | PROJECTS | DuckDB | hit | 94 | 0.01 ms | 0.02 ms | 0.04 ms | 0.08 ms |
| heap-compat | PROJECTS | H2 | build | 13 | 226 ms | 247 ms | 248 ms | 249 ms |
| heap-compat | PROJECTS | H2 | hit | 186 | 0.01 ms | 0.02 ms | 89.0 ms | 95.0 ms |
| heap-compat | PROJECTS | SQLite | build | 6 | 202 ms | 242 ms | 244 ms | 245 ms |
| heap-compat | PROJECTS | SQLite | hit | 1 | 0.01 ms | 0.01 ms | 0.01 ms | 0.01 ms |
| heap-compat | SHARED | DuckDB | build | 1 | 180 ms | 180 ms | 180 ms | 180 ms |
| heap-compat | SHARED | DuckDB | hit | 4 | 0.01 ms | 0.03 ms | 0.04 ms | 0.04 ms |
| heap-core | NAMED | H2 | build | 5 | 185 ms | 362 ms | 398 ms | 406 ms |
| heap-core | NAMED | H2 | hit | 9 | 331 ms | 406 ms | 406 ms | 406 ms |
| heap-core | PROJECTS | DuckDB | build | 8 | 221 ms | 435 ms | 505 ms | 522 ms |
| heap-core | PROJECTS | DuckDB | hit | 30 | 0.01 ms | 0.05 ms | 0.06 ms | 0.06 ms |
| heap-core | PROJECTS | H2 | build | 4 | 194 ms | 336 ms | 356 ms | 361 ms |
| heap-core | PROJECTS | H2 | hit | 2 | 0.03 ms | 0.03 ms | 0.03 ms | 0.03 ms |
| heap-core | SHARED | DuckDB | build | 8 | 169 ms | 205 ms | 205 ms | 205 ms |
| heap-core | SHARED | DuckDB | hit | 2 | 0.03 ms | 0.04 ms | 0.04 ms | 0.04 ms |
| heap-core | SHARED | SQLite | build | 3 | 180 ms | 182 ms | 182 ms | 182 ms |
| heap-core | SHARED | SQLite | hit | 1 | 0.01 ms | 0.01 ms | 0.01 ms | 0.01 ms |

### Lock holds on a kept database (outermost views only): what a second request would wait behind

| suite | store | kind | holds | hold p50 | hold p95 | hold p99 | hold max | contended | wait max | wait p50 when contended |
|---|---|---|---|---|---|---|---|---|---|---|
| heap-compat | PROJECTS | DuckDB | 104 | 1.46 ms | 6.26 ms | 8.79 ms | 10.4 ms | 39 | 12.5 ms | 3.92 ms |
| heap-compat | PROJECTS | H2 | 199 | 1.62 ms | 5.05 ms | 11.5 ms | 22.2 ms | 25 | 10.8 ms | 2.12 ms |
| heap-compat | PROJECTS | SQLite | 7 | 0.94 ms | 19.9 ms | 22.0 ms | 22.5 ms | 0 | 0.01 ms | - |
| heap-compat | SHARED | DuckDB | 5 | 0.64 ms | 1.98 ms | 2.24 ms | 2.30 ms | 0 | 0.01 ms | - |
| heap-core | ? | ? | 1 | 0.00 ms | 0.00 ms | 0.00 ms | 0.00 ms | 0 | 0.00 ms | - |
| heap-core | PROJECTS | DuckDB | 38 | 1.67 ms | 7.61 ms | 14.7 ms | 18.0 ms | 0 | 0.01 ms | - |
| heap-core | PROJECTS | H2 | 6 | 3.29 ms | 11.6 ms | 12.7 ms | 13.0 ms | 0 | 0.00 ms | - |
| heap-core | SHARED | DuckDB | 10 | 0.70 ms | 1.07 ms | 1.21 ms | 1.25 ms | 0 | 0.01 ms | - |
| heap-core | SHARED | SQLite | 4 | 0.17 ms | 0.22 ms | 0.22 ms | 0.22 ms | 0 | 0.00 ms | - |

### Run durations (start to end of the entry), every outcome

| suite | entry | depth | kind | outcome | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|---|
| heap-compat | PlanRunner.stream | nested | DuckDB | failed | 46 | 1.16 ms | 10.4 ms | 553 ms | 986 ms |
| heap-compat | PlanRunner.stream | nested | DuckDB | ok | 1010 | 0.93 ms | 4.85 ms | 8.63 ms | 18.8 ms |
| heap-compat | PlanRunner.stream | nested | H2 | failed | 28 | 1.12 ms | 5.01 ms | 6.38 ms | 6.84 ms |
| heap-compat | PlanRunner.stream | nested | H2 | ok | 879 | 1.00 ms | 3.28 ms | 8.46 ms | 40.1 ms |
| heap-compat | PlanRunner.stream | nested | SQLite | failed | 8 | 0.26 ms | 0.40 ms | 0.41 ms | 0.41 ms |
| heap-compat | PlanRunner.stream | nested | SQLite | ok | 133 | 0.24 ms | 0.46 ms | 0.94 ms | 1.35 ms |
| heap-compat | PlanRunner.stream | nested | SQLite+loads | ok | 19 | 0.61 ms | 14.7 ms | 20.9 ms | 22.4 ms |
| heap-compat | PlanRunner.stream | nested | none (constant) | ok | 35 | 0.04 ms | 0.12 ms | 0.15 ms | 0.16 ms |
| heap-compat | PlanRunner.stream | nested | system:SQLite+loads | ok | 4 | 0.83 ms | 0.99 ms | 1.00 ms | 1.00 ms |
| heap-compat | PlanRunner.stream | outermost | DuckDB | ok | 130 | 1.28 ms | 5.39 ms | 13.6 ms | 187 ms |
| heap-compat | PlanRunner.stream | outermost | H2 | failed | 6 | 0.99 ms | 1.56 ms | 1.60 ms | 1.61 ms |
| heap-compat | PlanRunner.stream | outermost | H2 | ok | 38 | 0.73 ms | 35.5 ms | 207 ms | 209 ms |
| heap-compat | PlanRunner.stream | outermost | none (constant) | ok | 9 | 0.07 ms | 0.14 ms | 0.14 ms | 0.14 ms |
| heap-compat | ProductRun.run | outermost | DuckDB | failed | 53 | 1.16 ms | 17.8 ms | 575 ms | 998 ms |
| heap-compat | ProductRun.run | outermost | DuckDB | ok | 1010 | 1.01 ms | 7.43 ms | 16.7 ms | 285 ms |
| heap-compat | ProductRun.run | outermost | H2 | failed | 32 | 1.14 ms | 5.11 ms | 6.40 ms | 6.93 ms |
| heap-compat | ProductRun.run | outermost | H2 | ok | 879 | 1.12 ms | 5.43 ms | 198 ms | 273 ms |
| heap-compat | ProductRun.run | outermost | SQLite | failed | 8 | 0.33 ms | 0.45 ms | 0.46 ms | 0.46 ms |
| heap-compat | ProductRun.run | outermost | SQLite | ok | 133 | 0.29 ms | 0.53 ms | 1.48 ms | 205 ms |
| heap-compat | ProductRun.run | outermost | SQLite+loads | failed | 3 | 0.17 ms | 0.20 ms | 0.20 ms | 0.20 ms |
| heap-compat | ProductRun.run | outermost | SQLite+loads | ok | 19 | 1.17 ms | 237 ms | 246 ms | 248 ms |
| heap-compat | ProductRun.run | outermost | none (constant) | ok | 35 | 0.08 ms | 0.47 ms | 0.72 ms | 0.84 ms |
| heap-compat | ProductRun.run | outermost | system:SQLite+loads | ok | 4 | 0.98 ms | 1.19 ms | 1.21 ms | 1.21 ms |
| heap-compat | ProgramRunner.run | outermost | DuckDB | failed | 246 | 1.77 ms | 14.8 ms | 21.1 ms | 23.1 ms |
| heap-compat | ProgramRunner.run | outermost | DuckDB | ok | 422 | 3.03 ms | 14.3 ms | 20.5 ms | 105 ms |
| heap-compat | ProgramRunner.run | outermost | H2 | failed | 82 | 1.53 ms | 20.1 ms | 21.7 ms | 24.9 ms |
| heap-compat | ProgramRunner.run | outermost | H2 | ok | 252 | 1.65 ms | 10.5 ms | 22.4 ms | 81.1 ms |
| heap-compat | ProgramRunner.run | outermost | SQLite | failed | 14 | 2.02 ms | 2.73 ms | 2.75 ms | 2.76 ms |
| heap-compat | ProgramRunner.run | outermost | SQLite | ok | 33 | 1.00 ms | 1.49 ms | 1.86 ms | 2.00 ms |
| heap-compat | ProgramRunner.run | outermost | SQLite,seedsteps:1 | ok | 8 | 1.41 ms | 1.92 ms | 2.09 ms | 2.13 ms |
| heap-compat | ProgramRunner.run | outermost | SQLite,system:SQLite+loads,seedsteps:2 | ok | 1 | 2.53 ms | 2.53 ms | 2.53 ms | 2.53 ms |
| heap-compat | ProgramRunner.run | outermost | SQLite,system:SQLite+loads,seedsteps:3 | ok | 1 | 4.45 ms | 4.45 ms | 4.45 ms | 4.45 ms |
| heap-compat | ProgramRunner.run | outermost | none (constant) | failed | 37 | 0.20 ms | 0.28 ms | 0.31 ms | 0.31 ms |
| heap-compat | ProgramRunner.run | outermost | none (constant) | ok | 16 | 0.07 ms | 0.54 ms | 0.58 ms | 0.59 ms |
| heap-compat | ProgramRunner.run | outermost | system:SQLite+loads,seedsteps:1 | failed | 1 | 2.52 ms | 2.52 ms | 2.52 ms | 2.52 ms |
| heap-compat | ProgramRunner.run | outermost | system:SQLite+loads,seedsteps:1 | ok | 4 | 1.77 ms | 17.0 ms | 19.2 ms | 19.7 ms |
| heap-compat | ProgramRunner.run | outermost | system:SQLite+loads,seedsteps:2 | ok | 1 | 3.43 ms | 3.43 ms | 3.43 ms | 3.43 ms |
| heap-core | PlanRunner.stream | nested | DuckDB | failed | 90 | 1.59 ms | 508 ms | 1,109 ms | 1,991 ms |
| heap-core | PlanRunner.stream | nested | DuckDB | ok | 2808 | 1.44 ms | 7.79 ms | 24.7 ms | 378 ms |
| heap-core | PlanRunner.stream | nested | H2 | failed | 78 | 0.68 ms | 1.81 ms | 6.64 ms | 8.75 ms |
| heap-core | PlanRunner.stream | nested | H2 | ok | 2023 | 0.69 ms | 3.69 ms | 12.1 ms | 47.2 ms |
| heap-core | PlanRunner.stream | nested | SQLite | failed | 4 | 1.16 ms | 1.79 ms | 1.82 ms | 1.83 ms |
| heap-core | PlanRunner.stream | nested | SQLite | ok | 64 | 0.40 ms | 1.66 ms | 6.07 ms | 7.13 ms |
| heap-core | PlanRunner.stream | nested | SQLite+loads | failed | 14 | 0.46 ms | 0.96 ms | 1.41 ms | 1.52 ms |
| heap-core | PlanRunner.stream | nested | SQLite+loads | ok | 276 | 0.49 ms | 0.96 ms | 1.26 ms | 5.51 ms |
| heap-core | PlanRunner.stream | nested | none (constant) | ok | 103 | 0.03 ms | 0.09 ms | 0.14 ms | 0.14 ms |
| heap-core | PlanRunner.stream | outermost | DuckDB | failed | 16 | 1.74 ms | 117 ms | 118 ms | 119 ms |
| heap-core | PlanRunner.stream | outermost | DuckDB | ok | 160 | 0.81 ms | 29.7 ms | 204 ms | 207 ms |
| heap-core | PlanRunner.stream | outermost | H2 | failed | 12 | 0.96 ms | 116 ms | 129 ms | 133 ms |
| heap-core | PlanRunner.stream | outermost | H2 | ok | 58 | 1.40 ms | 408 ms | 410 ms | 411 ms |
| heap-core | PlanRunner.stream | outermost | SQLite+loads | failed | 2 | 99.1 ms | 103 ms | 103 ms | 103 ms |
| heap-core | PlanRunner.stream | outermost | SQLite+loads | ok | 4 | 181 ms | 182 ms | 183 ms | 183 ms |
| heap-core | PlanRunner.stream | outermost | none (constant) | ok | 11 | 0.02 ms | 0.04 ms | 0.06 ms | 0.06 ms |
| heap-core | PlanRunner.stream | outermost | platform:SQLite | ok | 1 | 1.51 ms | 1.51 ms | 1.51 ms | 1.51 ms |
| heap-core | ProductRun.run | outermost | DuckDB | failed | 93 | 1.67 ms | 523 ms | 1,081 ms | 1,995 ms |
| heap-core | ProductRun.run | outermost | DuckDB | ok | 2808 | 1.54 ms | 8.04 ms | 26.6 ms | 378 ms |
| heap-core | ProductRun.run | outermost | H2 | failed | 79 | 0.75 ms | 2.62 ms | 108 ms | 177 ms |
| heap-core | ProductRun.run | outermost | H2 | ok | 2023 | 0.75 ms | 3.87 ms | 12.9 ms | 206 ms |
| heap-core | ProductRun.run | outermost | SQLite | failed | 4 | 1.33 ms | 1.96 ms | 1.99 ms | 1.99 ms |
| heap-core | ProductRun.run | outermost | SQLite | ok | 64 | 0.53 ms | 1.80 ms | 6.27 ms | 7.37 ms |
| heap-core | ProductRun.run | outermost | SQLite+loads | failed | 14 | 0.53 ms | 1.01 ms | 1.45 ms | 1.56 ms |
| heap-core | ProductRun.run | outermost | SQLite+loads | ok | 276 | 0.55 ms | 1.03 ms | 1.37 ms | 5.57 ms |
| heap-core | ProductRun.run | outermost | none (constant) | ok | 103 | 0.07 ms | 0.18 ms | 0.22 ms | 0.23 ms |
| heap-core | ProgramRunner.run | outermost | DuckDB | failed | 5 | 0.12 ms | 2.39 ms | 2.69 ms | 2.77 ms |
| heap-core | ProgramRunner.run | outermost | DuckDB | ok | 9 | 1.48 ms | 4.63 ms | 5.06 ms | 5.16 ms |
| heap-stress | ProgramRunner.run | outermost | DuckDB | failed | 8 | 0.80 ms | 2.26 ms | 2.87 ms | 3.02 ms |
| heap-stress | ProgramRunner.run | outermost | DuckDB | ok | 5803 | 1.08 ms | 2.92 ms | 4.50 ms | 884 ms |
| heap-stress | ProgramRunner.run | outermost | H2 | failed | 24 | 0.25 ms | 0.37 ms | 1.47 ms | 1.79 ms |
| heap-stress | ProgramRunner.run | outermost | H2 | ok | 5719 | 0.29 ms | 0.75 ms | 1.53 ms | 317 ms |

### Outermost runs by session source

| suite | kind | source | outcome | n | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|
| heap-compat | DuckDB | Acquired | ok | 124 | 1.34 ms | 4.42 ms | 7.70 ms | 12.8 ms |
| heap-compat | DuckDB | Given/Admitting | failed | 29 | 1.16 ms | 3.89 ms | 4.18 ms | 4.20 ms |
| heap-compat | DuckDB | Given/Admitting | ok | 559 | 0.89 ms | 3.23 ms | 7.03 ms | 33.4 ms |
| heap-compat | DuckDB | Given/Given | failed | 15 | 1.62 ms | 16.7 ms | 22.9 ms | 24.4 ms |
| heap-compat | DuckDB | Given/Given | ok | 330 | 1.00 ms | 4.58 ms | 8.87 ms | 27.9 ms |
| heap-compat | DuckDB | Marked | failed | 246 | 1.77 ms | 14.8 ms | 21.1 ms | 23.1 ms |
| heap-compat | DuckDB | Marked | ok | 422 | 3.03 ms | 14.3 ms | 20.5 ms | 105 ms |
| heap-compat | DuckDB | None/Refusing | failed | 4 | 0.05 ms | 0.08 ms | 0.09 ms | 0.09 ms |
| heap-compat | DuckDB | ProjectDatabases/Admitting | failed | 1 | 998 ms | 998 ms | 998 ms | 998 ms |
| heap-compat | DuckDB | ProjectDatabases/Admitting | ok | 28 | 3.50 ms | 171 ms | 276 ms | 285 ms |
| heap-compat | DuckDB | ProjectDatabases/Shared | failed | 4 | 0.31 ms | 157 ms | 179 ms | 185 ms |
| heap-compat | DuckDB | ProjectDatabases/Shared | ok | 93 | 4.96 ms | 75.9 ms | 232 ms | 240 ms |
| heap-compat | DuckDB | Shared | ok | 6 | 1.04 ms | 144 ms | 178 ms | 187 ms |
| heap-compat | H2 | Given | failed | 6 | 0.99 ms | 1.56 ms | 1.60 ms | 1.61 ms |
| heap-compat | H2 | Given | ok | 30 | 0.60 ms | 1.87 ms | 2.18 ms | 2.27 ms |
| heap-compat | H2 | Given/Admitting | failed | 8 | 1.09 ms | 3.44 ms | 3.68 ms | 3.74 ms |
| heap-compat | H2 | Given/Admitting | ok | 363 | 0.77 ms | 1.90 ms | 5.87 ms | 55.4 ms |
| heap-compat | H2 | Given/Given | failed | 16 | 1.15 ms | 5.66 ms | 6.67 ms | 6.93 ms |
| heap-compat | H2 | Given/Given | ok | 319 | 1.29 ms | 2.61 ms | 5.66 ms | 29.9 ms |
| heap-compat | H2 | Marked | failed | 82 | 1.53 ms | 20.1 ms | 21.7 ms | 24.9 ms |
| heap-compat | H2 | Marked | ok | 252 | 1.65 ms | 10.5 ms | 22.4 ms | 81.1 ms |
| heap-compat | H2 | None/Given | failed | 2 | 0.48 ms | 0.51 ms | 0.52 ms | 0.52 ms |
| heap-compat | H2 | ProjectDatabases/Admitting | failed | 6 | 2.85 ms | 4.91 ms | 4.91 ms | 4.92 ms |
| heap-compat | H2 | ProjectDatabases/Admitting | ok | 109 | 2.21 ms | 187 ms | 252 ms | 273 ms |
| heap-compat | H2 | ProjectDatabases/Shared | ok | 88 | 1.84 ms | 188 ms | 230 ms | 243 ms |
| heap-compat | H2 | Shared | ok | 8 | 2.69 ms | 207 ms | 208 ms | 209 ms |
| heap-compat | SQLite | Given/Admitting | ok | 12 | 0.51 ms | 1.40 ms | 1.55 ms | 1.59 ms |
| heap-compat | SQLite | Given/Given | failed | 8 | 0.33 ms | 0.45 ms | 0.46 ms | 0.46 ms |
| heap-compat | SQLite | Given/Given | ok | 120 | 0.28 ms | 0.46 ms | 0.57 ms | 0.71 ms |
| heap-compat | SQLite | Marked | failed | 14 | 2.02 ms | 2.73 ms | 2.75 ms | 2.76 ms |
| heap-compat | SQLite | Marked | ok | 33 | 1.00 ms | 1.49 ms | 1.86 ms | 2.00 ms |
| heap-compat | SQLite | ProjectDatabases/Shared | ok | 1 | 205 ms | 205 ms | 205 ms | 205 ms |
| heap-compat | SQLite+loads | Given/Given | ok | 13 | 0.61 ms | 7.28 ms | 7.34 ms | 7.36 ms |
| heap-compat | SQLite+loads | ProjectDatabases/Shared | failed | 3 | 0.17 ms | 0.20 ms | 0.20 ms | 0.20 ms |
| heap-compat | SQLite+loads | ProjectDatabases/Shared | ok | 6 | 203 ms | 245 ms | 247 ms | 248 ms |
| heap-compat | SQLite,seedsteps:1 | Marked | ok | 8 | 1.41 ms | 1.92 ms | 2.09 ms | 2.13 ms |
| heap-compat | SQLite,system:SQLite+loads,seedsteps:2 | Marked | ok | 1 | 2.53 ms | 2.53 ms | 2.53 ms | 2.53 ms |
| heap-compat | SQLite,system:SQLite+loads,seedsteps:3 | Marked | ok | 1 | 4.45 ms | 4.45 ms | 4.45 ms | 4.45 ms |
| heap-compat | none (constant) | Given | ok | 9 | 0.07 ms | 0.14 ms | 0.14 ms | 0.14 ms |
| heap-compat | none (constant) | Given/Admitting | ok | 29 | 0.09 ms | 0.17 ms | 0.40 ms | 0.48 ms |
| heap-compat | none (constant) | Marked | failed | 37 | 0.20 ms | 0.28 ms | 0.31 ms | 0.31 ms |
| heap-compat | none (constant) | Marked | ok | 15 | 0.07 ms | 0.54 ms | 0.58 ms | 0.59 ms |
| heap-compat | none (constant) | ProjectDatabases/Admitting | ok | 6 | 0.08 ms | 0.75 ms | 0.82 ms | 0.84 ms |
| heap-compat | none (constant) | Refusing | ok | 1 | 0.12 ms | 0.12 ms | 0.12 ms | 0.12 ms |
| heap-compat | system:SQLite+loads | Given/Given | ok | 3 | 0.91 ms | 1.18 ms | 1.21 ms | 1.21 ms |
| heap-compat | system:SQLite+loads | ProjectDatabases/Shared | ok | 1 | 1.06 ms | 1.06 ms | 1.06 ms | 1.06 ms |
| heap-compat | system:SQLite+loads,seedsteps:1 | Marked | failed | 1 | 2.52 ms | 2.52 ms | 2.52 ms | 2.52 ms |
| heap-compat | system:SQLite+loads,seedsteps:1 | Marked | ok | 4 | 1.77 ms | 17.0 ms | 19.2 ms | 19.7 ms |
| heap-compat | system:SQLite+loads,seedsteps:2 | Marked | ok | 1 | 3.43 ms | 3.43 ms | 3.43 ms | 3.43 ms |
| heap-core | DuckDB | Acquired | failed | 8 | 0.55 ms | 5.05 ms | 6.03 ms | 6.28 ms |
| heap-core | DuckDB | Acquired | ok | 117 | 0.63 ms | 3.88 ms | 5.47 ms | 8.37 ms |
| heap-core | DuckDB | Given | failed | 8 | 1.75 ms | 6.06 ms | 7.61 ms | 8.00 ms |
| heap-core | DuckDB | Given | ok | 42 | 1.70 ms | 19.4 ms | 24.4 ms | 25.4 ms |
| heap-core | DuckDB | Given/Admitting | failed | 52 | 0.72 ms | 2.01 ms | 6.82 ms | 9.15 ms |
| heap-core | DuckDB | Given/Admitting | ok | 2309 | 1.32 ms | 7.25 ms | 25.7 ms | 378 ms |
| heap-core | DuckDB | Given/Given | failed | 28 | 3.11 ms | 6.82 ms | 11.6 ms | 13.0 ms |
| heap-core | DuckDB | Given/Given | ok | 411 | 2.89 ms | 8.56 ms | 12.5 ms | 101 ms |
| heap-core | DuckDB | None/Given | ok | 1 | 16.1 ms | 16.1 ms | 16.1 ms | 16.1 ms |
| heap-core | DuckDB | ProjectDatabases/Admitting | failed | 11 | 509 ms | 1,498 ms | 1,896 ms | 1,995 ms |
| heap-core | DuckDB | ProjectDatabases/Admitting | ok | 77 | 2.10 ms | 7.16 ms | 69.5 ms | 232 ms |
| heap-core | DuckDB | ProjectDatabases/Shared | failed | 2 | 49.5 ms | 93.6 ms | 97.5 ms | 98.5 ms |
| heap-core | DuckDB | ProjectDatabases/Shared | ok | 10 | 68.9 ms | 252 ms | 271 ms | 276 ms |
| heap-core | DuckDB | Refusing | failed | 2 | 0.23 ms | 0.30 ms | 0.31 ms | 0.31 ms |
| heap-core | DuckDB | Shared | failed | 3 | 116 ms | 118 ms | 119 ms | 119 ms |
| heap-core | DuckDB | Shared | ok | 10 | 138 ms | 206 ms | 207 ms | 207 ms |
| heap-core | H2 | Acquired | failed | 2 | 0.80 ms | 1.02 ms | 1.04 ms | 1.05 ms |
| heap-core | H2 | Acquired | ok | 3 | 2.16 ms | 4.41 ms | 4.61 ms | 4.66 ms |
| heap-core | H2 | Given | failed | 7 | 0.87 ms | 11.2 ms | 12.9 ms | 13.3 ms |
| heap-core | H2 | Given | ok | 38 | 0.57 ms | 3.39 ms | 26.9 ms | 40.6 ms |
| heap-core | H2 | Given/Admitting | failed | 63 | 0.59 ms | 1.90 ms | 7.13 ms | 8.83 ms |
| heap-core | H2 | Given/Admitting | ok | 1715 | 0.70 ms | 2.67 ms | 11.9 ms | 55.3 ms |
| heap-core | H2 | Given/Given | failed | 14 | 1.23 ms | 1.67 ms | 1.84 ms | 1.88 ms |
| heap-core | H2 | Given/Given | ok | 304 | 1.87 ms | 5.84 ms | 10.7 ms | 28.9 ms |
| heap-core | H2 | None/Given | ok | 1 | 0.97 ms | 0.97 ms | 0.97 ms | 0.97 ms |
| heap-core | H2 | ProjectDatabases/Shared | failed | 2 | 133 ms | 172 ms | 176 ms | 177 ms |
| heap-core | H2 | ProjectDatabases/Shared | ok | 3 | 191 ms | 205 ms | 206 ms | 206 ms |
| heap-core | H2 | Shared | failed | 3 | 101 ms | 130 ms | 132 ms | 133 ms |
| heap-core | H2 | Shared | ok | 17 | 187 ms | 409 ms | 411 ms | 411 ms |
| heap-core | SQLite | Given/Admitting | ok | 34 | 0.32 ms | 1.48 ms | 2.43 ms | 2.82 ms |
| heap-core | SQLite | Given/Given | failed | 4 | 1.33 ms | 1.96 ms | 1.99 ms | 1.99 ms |
| heap-core | SQLite | Given/Given | ok | 30 | 0.66 ms | 3.92 ms | 6.86 ms | 7.37 ms |
| heap-core | SQLite+loads | Given/Given | failed | 14 | 0.53 ms | 1.01 ms | 1.45 ms | 1.56 ms |
| heap-core | SQLite+loads | Given/Given | ok | 276 | 0.55 ms | 1.03 ms | 1.37 ms | 5.57 ms |
| heap-core | SQLite+loads | Shared | failed | 2 | 99.1 ms | 103 ms | 103 ms | 103 ms |
| heap-core | SQLite+loads | Shared | ok | 4 | 181 ms | 182 ms | 183 ms | 183 ms |
| heap-core | none (constant) | Given | ok | 11 | 0.02 ms | 0.04 ms | 0.06 ms | 0.06 ms |
| heap-core | none (constant) | Given/Admitting | ok | 19 | 0.07 ms | 0.19 ms | 0.22 ms | 0.23 ms |
| heap-core | none (constant) | Given/Given | ok | 84 | 0.07 ms | 0.18 ms | 0.21 ms | 0.22 ms |
| heap-core | platform:SQLite | Acquired | ok | 1 | 1.51 ms | 1.51 ms | 1.51 ms | 1.51 ms |
| heap-stress | DuckDB | Marked | failed | 8 | 0.80 ms | 2.26 ms | 2.87 ms | 3.02 ms |
| heap-stress | DuckDB | Marked | ok | 5803 | 1.08 ms | 2.92 ms | 4.50 ms | 884 ms |
| heap-stress | H2 | Marked | failed | 24 | 0.25 ms | 0.37 ms | 1.47 ms | 1.79 ms |
| heap-stress | H2 | Marked | ok | 5719 | 0.29 ms | 0.75 ms | 1.53 ms | 317 ms |

### Outermost runs that acquired a kept in-memory database (start to end of the run)

| suite | kind | built in the run? | outcome | n | p50 | p95 | p99 | max | lock held in run p50 | p99 | max |
|---|---|---|---|---|---|---|---|---|---|---|---|
| heap-compat | DuckDB | built one | failed | 1 | 185 ms | 185 ms | 185 ms | 185 ms | 1.34 ms | 1.34 ms | 1.34 ms |
| heap-compat | DuckDB | built one | ok | 8 | 223 ms | 273 ms | 283 ms | 285 ms | 1.92 ms | 6.03 ms | 6.27 ms |
| heap-compat | DuckDB | kept only | ok | 97 | 4.10 ms | 11.6 ms | 13.5 ms | 13.7 ms | 1.38 ms | 8.86 ms | 10.4 ms |
| heap-compat | H2 | built one | ok | 15 | 210 ms | 259 ms | 270 ms | 273 ms | 2.34 ms | 20.5 ms | 22.2 ms |
| heap-compat | H2 | kept only | failed | 4 | 4.01 ms | 4.91 ms | 4.91 ms | 4.92 ms | 3.84 ms | 4.72 ms | 4.72 ms |
| heap-compat | H2 | kept only | ok | 186 | 2.08 ms | 10.2 ms | 93.6 ms | 98.2 ms | 1.57 ms | 8.49 ms | 15.7 ms |
| heap-compat | SQLite | built one | ok | 1 | 205 ms | 205 ms | 205 ms | 205 ms | 0.74 ms | 0.74 ms | 0.74 ms |
| heap-compat | SQLite+loads | built one | ok | 5 | 207 ms | 245 ms | 247 ms | 248 ms | 0.94 ms | 21.7 ms | 22.5 ms |
| heap-compat | SQLite+loads | kept only | ok | 1 | 14.2 ms | 14.2 ms | 14.2 ms | 14.2 ms | 13.9 ms | 13.9 ms | 13.9 ms |
| heap-core | DuckDB | built one | failed | 1 | 542 ms | 542 ms | 542 ms | 542 ms | 4.12 ms | 4.12 ms | 4.12 ms |
| heap-core | DuckDB | built one | ok | 13 | 203 ms | 249 ms | 270 ms | 276 ms | 0.86 ms | 4.87 ms | 4.91 ms |
| heap-core | DuckDB | kept only | failed | 3 | 5.32 ms | 9.02 ms | 9.35 ms | 9.43 ms | 5.20 ms | 9.13 ms | 9.21 ms |
| heap-core | DuckDB | kept only | ok | 25 | 1.89 ms | 7.51 ms | 15.8 ms | 18.3 ms | 1.63 ms | 15.4 ms | 18.0 ms |
| heap-core | H2 | built one | failed | 1 | 177 ms | 177 ms | 177 ms | 177 ms | 0.83 ms | 0.83 ms | 0.83 ms |
| heap-core | H2 | built one | ok | 7 | 187 ms | 348 ms | 396 ms | 409 ms | 0.00 ms | 7.13 ms | 7.49 ms |
| heap-core | H2 | kept only | ok | 10 | 336 ms | 410 ms | 411 ms | 411 ms | 0.00 ms | 11.8 ms | 13.0 ms |
| heap-core | SQLite+loads | built one | ok | 3 | 181 ms | 183 ms | 183 ms | 183 ms | 0.18 ms | 0.22 ms | 0.22 ms |
| heap-core | SQLite+loads | kept only | ok | 1 | 0.29 ms | 0.29 ms | 0.29 ms | 0.29 ms | 0.05 ms | 0.05 ms | 0.05 ms |

### Seeding programs: a database the harness seeds with a model's data (a proxy for a kept build)

| suite | JVM | kind | seed runs | distinct sessions seeded | seed p50 | seed p95 | seed max | rows p50 | rows p95 | rows max | tables max | duckdb_memory p50 | p95 | max | heap delta p50 | p95 | max |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| heap-compat | //compatibility/test-runner:tests | DuckDB | 78 | 77 | 11.6 ms | 21.1 ms | 105 ms | 4.00 | 5.00 | 2,000 | 2 | 1,132 KiB | 1,132 KiB | 1,580 KiB | 0.96 KiB | 4.84 KiB | 320 KiB |
| heap-compat | //compatibility/test-runner:tests | H2 | 57 | 57 | 3.60 ms | 16.1 ms | 81.2 ms | 4.00 | 5.00 | 2,000 | 2 | - | - | - | 126 KiB | 1,047 KiB | 1,504 KiB |
| heap-compat | //compatibility/test-runner:tests | SQLite | 10 | 10 | 1.60 ms | 3.70 ms | 4.56 ms | 2.00 | 1,101 | 2,000 | 1 | - | - | - | 3.30 KiB | 44.3 KiB | 60.5 KiB |
| heap-compat | //compatibility/test-runner:tests | system:SQLite | 5 | 5 | 1.97 ms | 16.6 ms | 19.9 ms | 0.00 | 0.00 | 0 | 0 | - | - | - | 2.89 KiB | 21.3 KiB | 25.5 KiB |
| heap-stress | //compatibility/test-runner:stress_suites | DuckDB | 16 | 16 | 6.22 ms | 238 ms | 886 ms | 11.0 | 1,292 | 5,031 | 399 | 1,740 KiB | 104,302 KiB | 394,374 KiB | 0.20 KiB | 3.92 KiB | 4.45 KiB |
| heap-stress | //compatibility/test-runner:stress_suites_h2 | H2 | 16 | 16 | 3.85 ms | 88.7 ms | 319 ms | 11.0 | 1,292 | 5,031 | 399 | - | - | - | 145 KiB | 1,517 KiB | 5,270 KiB |

