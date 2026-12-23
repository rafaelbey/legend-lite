# The SQL generation benchmark: native Rust against warm Java

The SQL gate's seventh item (docs/rust-port/PHASE3_SHIM_DESIGN.md section 10, ruling 63's last bullet): the Rust
renderer (`rust/lite-dialect`), called natively, must beat main's Java dialects (`com.legend.sql.dialect` in
`//core:sql_dialect`) on a warm JVM on latency, throughput and memory; a test holds later runs within 10% of the
committed record. The method is the parser's (docs/rust-port/PARSER_BENCH.md), by the same driver; this file says
what differs.

**State (2026-12-23): the harnesses are ready, NO RECORD is taken.** Records are the stage lead's, alone on a quiet
machine; they are written to `docs/rust-port/sql-bench/` as `record-<yyyymmdd-hhmm>.tsv` and `.md`, never
overwritten. A trial has proved the harnesses ("The trial" below): it is no record, and it shows native Rust LOSING
gated rows.

## One command

```
python3 rust/tools/parser-bench/bench.py sql record      # the record: about 90 minutes (inferred, below)
python3 rust/tools/parser-bench/bench.py sql regress     # the 10% test: about 45 minutes; exit 1 red, 2 no verdict
python3 rust/tools/parser-bench/bench.py sql verify      # both sides' answers held to Java's frozen SQL; nothing timed
python3 rust/tools/parser-bench/bench.py sql trial       # every step at a fraction of the length: never a record
```

`bench.py` takes the layer as its first word; with none it is the parser's benchmark, every command and output of
which is unchanged (`selftest`, `table`, `check`, `compared` and `spread` over stage G's kept runs are byte-identical
before and after the change: measured). The environment is the parser's (`BENCH_OUT`, `BENCH_BAZEL`,
`BENCH_BAZEL_ARGS`, `BENCH_JARS`, `BENCH_HANDOFF`, `BENCH_FORCE`, `BENCH_RECORD`, `BENCH_ALLOWANCE`); a run's
directory is `rust/target/sql-bench/<mode>-<time>` (`head.txt`, `raw.tsv`, `results.tsv`, `table.md`, `views.md`).
A record refuses a machine whose 1-minute load average is above 3, and `head.txt` holds the busiest processes and
every Bazel server at its start and its end.

The driver builds the Rust harness with cargo (release), builds `//core:database` and `//core:execution_plan` with
the flag `//core_rust:swap` unset and takes their runtime jars by cquery (11 jars), compiles the Java harness against
them with the build's own JDK, prepares the inputs, VERIFIES them (below), and runs both sides in turn. It stops if
a class of the Java side comes from an overlay jar, or the hand-off side's dialect does not.

## What is measured

**The layer.** Main's `com.legend.sql.dialect`: a SQL tree (`com.legend.sql.SqlQuery`, main's Java on both sides of
the swap) rendered to one dialect's SQL text. Rust: `lite_dialect`'s `SqlDialect::render_statement` and `render`
over a `lite_sql::SqlQuery`.

**The timed region of a call: an in-memory tree to text, on both sides** (the coordinator's call, 2026-12-23).

- Java: `Databases.dialect(type)` -- main's own door, the product's settings -- then `dialect.renderStatement(q)` or
  `dialect.render(q)` on a `SqlQuery` that main's `MirJson.readQuery` read from its MirJson text BEFORE the clock.
- Rust: `lite_dialect::seam::open(spec)` -- the constructor the seam calls -- then `render_statement(q)` or
  `render(q)` on a tree `lite_sql::read_query` read before the clock, and the drop of the answer.
- **The dialect is made INSIDE the region, on both sides** (`dialect=fresh`). In the product a dialect is made per
  use on both sides: main's `Databases.dialect` is `new <Dialect>()` on every call ("new for each use: a dialect
  holds state while it writes"; a plan keeps the one it was given for its renders: `PlanEnv`), and the
  seam makes a Rust dialect for EVERY call (`dispatch` opens the spec each time; rust/lite-dialect/SEAM.md section
  1, "Fresh per call"). Timing a fresh dialect on both sides is the like-for-like choice that charges Rust what the
  seam really does. The other choice, one dialect held by the thread and made before the clock, is measured as a
  reported view (`java-held`, `rust-held`).
- **Rust's `render` takes the tree by value.** Each Rust call is handed a clone made BEFORE the clock, and its region
  includes the consumption (the drop) of that tree; Java's side frees nothing inside its region but what its
  collector does. Because the clone sits between calls, every metric counts IN-REGION time only, on both sides: see
  the table.
- Both sides call on a thread with a 512 MiB stack (the hand-off worker's). Clocks: `System.nanoTime`,
  `std::time::Instant` (41.67 ns ticks on Apple silicon).

**One process a side per dialect and class.** A JVM that warmed twelve dialects would see the shared renderer's
call sites with twelve receivers; a product process plans for one or two databases. So a door is `<Dialect>/<op>`
and each (class, dialect) input file is measured by its own Java process and its own Rust process.

**The gated rows: 612.** All twelve dialects (DuckDb, H2, Postgres, SQLite, Snowflake, ClickHouse, BigQuery,
Databricks, MariaDb, MySql, Trino, MongoDb), the two query-path render ops (`query.renderStatement`: the statement a
plan executes, with its binds, regions and raise sites; `query.render`: the same tree as one text), three size
classes. Per dialect, op and class (72): `p50_ns`, `p95_ns`, `p99_ns`, `calls_per_s_1t`, `calls_per_s_Nt`,
`alloc_bytes_per_call` (432 rows). Per dialect and class (36): `cold_first_call_p50/p95/p99_ns`,
`cold_process_p50_ns`, `peak_rss_bytes` (180 rows).

| metric | definition (both sides) |
|---|---|
| `p50_ns`, `p95_ns`, `p99_ns` | warm: after the warm-up, every call's region timed alone over whole passes (the mode's `measure_s` and at least 5 passes; more, toward 20,000 calls, within three times `measure_s`); nearest-rank percentiles over the op's calls; a record's number is the median of 3 rounds |
| `calls_per_s_1t`, `calls_per_s_Nt` | 1 and N threads (N = the performance cores) each walking the op's items from its own start with its own dialects: a thread's calls over the SUM OF ITS REGIONS' time, the threads' rates added (not calls over wall time: Rust's clone sits between regions). Taken once a round, in the latency's process; a record keeps the best of 3 |
| `alloc_bytes_per_call` | bytes allocated inside the regions of one pass, over its calls: Rust under the counting allocator (`sql_bench_alloc`: every allocation's and reallocation's requested size), Java by `ThreadMXBean.getCurrentThreadAllocatedBytes` around a pass after the warm-up. Exact for Rust; the same inputs allocate the same bytes |
| `cold_first_call_p50/p95/p99_ns` | the first call of a fresh process (a fresh JVM): a fresh dialect and its first render, the tree already read; 30 processes a dialect and class, each given one statement, the two sides in turn |
| `cold_process_p50_ns` | the same processes from exec to exit, as the driver sees them |
| `peak_rss_bytes` | `/usr/bin/time -l` of one process that makes a fixed number of passes of both ops (small 200, medium 100, large 5). It holds the class's trees too (and, on the Rust side, one clone at a time) |

The warm-up (both sides): batches of whole passes, each at least `batch_ms` of in-region time, until three in a row
differ by at most 2% and at least five ran, or `warm_cap_s`; `warmup_stable` says which. A gated call that does not
answer stops the harness.

**The inputs** are chosen by `rust/tools/parser-bench/sql_inputs.py select` from the MIR oracles
(`rust/oracles/mir/*.jsonl.zst` but the crashes' file) and written down in
`rust/lite-dialect/benches/sql-bench-inputs.tsv` (7,072 rows). A statement is a distinct (dialect, op, MirJson text)
of the product's configuration (`config` null) that Java ANSWERED (no refusal), that the deliberate list does not
name (S1113) and that `sql-bench-excluded.tsv` does not name (empty: nothing is excluded). Its size is its MirJson
text's UTF-8 bytes. Per dialect and gated op, from that op's own statements:

| class | rule | statements a dialect and op |
|---|---|---:|
| small | at most 1,024 bytes; evenly spaced in sha order | 100 |
| medium | 1,500 to 4,000 bytes; evenly spaced in sha order | 100 |
| large | the 20 largest of at most 1,048,576 bytes | 20 |
| setup | `ddl.render`, `dml.render`, `dml.renderStatement`: at most 65,536 bytes, evenly spaced (reported) | up to 60 each |

small and medium take what main's SUITE rendered first (the oracle files `suite-*` and `*-dump`) and fill from the
constructed ARMS (`*-arms`) only where the suite gives fewer than 100. What each class holds (measured,
`sql_inputs.py describe`):

- **small**: from the suite everywhere but 2 of MongoDb's 200; 257 to 1,023 bytes.
- **medium**: DuckDb and H2 all from the suite; `query.renderStatement` all from the suite for every dialect but
  MongoDb (6 of 100); `query.render` is where the cloud dialects' suite inputs are thin -- from the suite: Postgres
  18, SQLite 32, ClickHouse 8, MongoDb 7, Snowflake 5, BigQuery 4, MariaDb 2, MySql 2, Databricks 1, Trino 1 of 100,
  the rest arms.
- **large**, by dialect, smallest to largest statement in bytes (`query.renderStatement`; `query.render`): DuckDb
  892,909 to 1,041,090; 76,501 to 847,588. Postgres 868,547 to 1,041,090; 10,219 to 21,399. H2 489,394 to 645,221;
  48,881 to 141,549. SQLite 478,415 to 645,221; 14,245 to 32,480. Trino 27,560 to 1,014,400; 7,270 to 8,399.
  Snowflake 28,962 to 47,742 and ClickHouse 27,464 to 47,742; both 10,217 to 12,513. BigQuery 23,949 to 47,742,
  Databricks, MariaDb and MySql 27,496 to 47,742; all four 7,270 to 8,399. MongoDb 14,409 to 28,962; 5,723 to
  7,508. So "large" is three orders of magnitude apart
  between DuckDb's `query.renderStatement` and a cloud dialect's `query.render`: the oracles hold no larger
  statement for those. From the suite: all 40 of DuckDb's, H2's and SQLite's, 23 of Postgres's, 14 to 19 of the
  other dialects' `query.renderStatement` (MongoDb: none), none of their `query.render`.
- **In no set**: the statements over 1 MiB (DuckDb 53, Postgres 48, Databricks 5, H2 1, all `query.renderStatement`,
  up to 10,026,897 bytes): twenty trees of 4 to 10 MB make a process's peak memory the inputs' own and a pass seconds
  long. OPEN: they are not benchmarked.

**Verified before anything is timed** (`bench.py sql verify`, and the first step of every other mode): every input
is answered once by a fresh dialect of each side and held to Java's frozen SQL text. A gated statement either side
answers otherwise stops the run. Measured 2026-12-23: 5,280 of 5,280 gated answers and 1,840 of 1,840 setup-class answers
are the frozen text on both sides.

**Reported, never gating** (`views.md`, and the record's `.md`):

- **The setup ops**: `ddl.render`, `dml.render`, `dml.renderStatement` over the `setup` class, and four bundles of
  the calls that take no tree and have no Java-answer oracle at this base -- `names` (`physicalName`, `storedName`,
  `insertColumnName` over six names), `facts` (`sessionSetup`, `timestampColumnDigits`, `finestTimestampDigits`),
  `catalog` (`catalogColumnsQuery`), `host` (`hostOperations()`'s open, use and close of a database) -- each with a
  fresh dialect in the region: latency and one-thread calls a second. A dialect's lexicon has no entry point of its
  own on `SqlDialect`: it is read inside the names and every render. `verify` holds the two sides' answers of the
  four bundles to each other (48 dialect-ops, 48 equal: measured).
  WHY NOT GATED (measured): (1) no three size classes exist for them -- seven of the twelve dialects have at most 11
  distinct answered `dml.renderStatement` statements of at most 65,536 bytes in all the oracles (Snowflake, MariaDb,
  MySql, Trino 10; BigQuery, Databricks 11; MongoDb 2); (2) the four bundles have no committed Java answer, so "both sides answer the same" is this run's
  own cross-check, not an oracle's; (3) gating seven ops on twelve dialects would add about 500 rows to the 612 and
  double the regression test's length; (4) they run once a session or a table, not once a query.
  `dml.renderStatement` therefore does NOT belong to the gated query path: it is the statement of a load or a
  store's write, and only DuckDb, H2, Postgres, SQLite and ClickHouse (51) have a population of it.
- **`rust-decode`**: Rust with the MirJson text read into the tree INSIDE the region (parse and `read_query`), what
  the seam does per call.
- **`handoff`**: the same Java harness with the SQL overlay's jars (`//core_rust:sql` under
  `--//core_rust:swap=//core_rust:sql`) ahead of main's and `-Dlegend.lite.library` naming cargo's release
  `liblite_ffi`: main's tree written as MirJson, the call through lite-ffi, the answer read back.
- **`java-held`, `rust-held`**: one dialect held by the thread, made before the clock.

**Java.** As the parser's: the JDK the Bazel build uses, `-Xss512m -Xmx8g -XX:+UseG1GC`, no JMH;
`rust/tools/parser-bench/SqlBench.java`. `head.txt` prints the code source of each dialect class, of
`AnsiSqlRenderer`, `SqlDialect`, `Databases` and `MirJson`: main's own jars. The reported setup ops' DDL and DML are
read by `SeamMirJson`, which is main's `MirJson` with the statements' codec spliced in: the driver generates it from
main's source with the overlay's own generator (`SeamMirJsonGen`) and compiles it into the harness's classes, so no
overlay jar is on the Java side's class path. Main's `MirJson` reads no statement.

**Rust.** `rust/lite-dialect/benches/sql_bench.rs`, cargo's release profile, no dependency of its own, cargo only.
Three binaries of the one harness, each printing the allocator it set: `sql_bench_native` (mimalloc: the one
timed), `sql_bench_alloc` (the counting allocator: bytes a call), `sql_bench` (the system allocator). The regression
test's yardstick is the parser benchmark's (`parser_bench calibrate`: it calls nothing of any layer).

**The allocator: the same as the library's, and how.** The timed binary sets `mimalloc::MiMalloc` as its
`#[global_allocator]` from lite-dialect's `[dev-dependencies]` line `mimalloc = { workspace = true }`: the
workspace's ONE pin (`rust/Cargo.toml` `[workspace.dependencies]`: `=0.1.52`, features `local_dynamic_tls` and `v2`,
mimalloc v2.3.2's C sources), the line lite-ffi's `[dependencies]` names for the cdylib. One version, one feature
set, one profile, one build of `libmimalloc-sys` in cargo's target directory: the hand-off view's `liblite_ffi` and
the timed binary link the same object code of the allocator. (Bazel's library builds the same sources with its own
C flags: PARSER_BENCH.md, "The allocator".) The price in main's build files: `MODULE.bazel.lock` records the
checksums of `rust/Cargo.lock` and of each manifest and holds the generated `crates.bzl`, so three of its lines
changed in place (no line added); `rust/lite-guards/crate-layers.txt` holds `[dependencies]` only and did not move.

## The verdict

As the parser's: a gated row is `rust wins` when Rust's number is strictly better than Java's in the same run,
`RUST LOSES` otherwise; `table.md` ends with the count and names each.

## The 10% regression test

`bench.py sql regress` is the parser's test in the parser's form, reading the newest record under
`docs/rust-port/sql-bench/`: Rust beside Java in one run of three rounds; **pass** rows (72: each door's fastest
pass over the yardstick's fastest run), **alloc** rows (72: exact), **ratio** rows (360: `p50/p95/p99_ns` and both
throughputs as Rust's cost against Java's in the same run, the best round) and **peak** rows (36: Rust's peak RSS):
540 numbers. Red is worse than the record by more than 10% plus the row's allowance; the take-level screen gives NO
VERDICT (exit 2) when a side's `p50_ns` rounds are over 1.5 times apart or its throughput rounds over 2.0 times.
`bench.py sql selftest` runs the rule's own cases (the parser's 22: the rule is one function).

- **The allowances are NOT MEASURED.** `rust/tools/parser-bench/sql-regress-allowance.tsv` holds no row; the lead
  takes them from undisturbed takes (`bench.py sql spread OUT.tsv <record raw.tsv> fresh=<take raw.tsv>...`). Until
  then every ratio and peak row is red by the rule "a row with no allowance is red".
- **The screen's two lines (1.5 and 2.0) are the parser's**, measured on the parser's rows; they are NOT measured
  for these rows. An in-region throughput and a 20-statement class may spread otherwise.
- The cold rows are gated by the record and not held by this test, as the parser's.
- A record's throughput is the best of its three rounds and its latency the median; the test reads the best round's
  ratio. PARSER_BENCH.md's first limit ("the record's number is not the test's") applies unchanged.

## Duration

INFERRED from the trial's step times and the modes' lengths, not measured on a quiet machine: a record about 90
minutes (3 rounds x 36 dialect-classes x 2 sides x 2 ops, each a warm-up of up to 6 s, 1.5 to 4.5 s of latency and
2 x 2 s of throughput: about 60 minutes; memory, peak and 30 cold processes a dialect-class: about 12; the views and
the setup ops: about 15); a regress take about 45 minutes. The parser's are 25 and 18 minutes for 7 doors; this is
72.

## The trial

A trial is no record: one round at a fraction of the length, 2026-12-23 15:01 to 15:41, on a machine other work
was using (1-minute load average 12 to 34: four other helpers' fuzz and Bazel runs, a game). Its numbers are not
this document's to publish as the layer's; its VERDICTS that survive a narrow re-take are stated because they stop
the work.

- **The harnesses work** (measured): 612 of 612 gated rows measured, both sides and the hand-off verified first
  (5,280 of 5,280 on each), every view and setup op answered, no step failed; `bench.py sql check` holds 540 numbers
  against a record (0 red against itself with allowances, 396 red with none: no silent pass).
- **Native Rust LOSES 307 of the 612 gated rows** in the trial. It wins every cold row (144 of 144: first call
  0.5 ms against a JVM's 1.4 s under that load) and every peak-RSS row (36 of 36: 1.4% to 21% of Java's). It loses
  `alloc_bytes_per_call` on all 72 doors -- an exact count, the load cannot move it: 1.4 to 10.0 times Java's
  (median 3.6 small, 3.4 medium, 4.6 large) -- and warm latency and throughput on most: `p50_ns` lost on 51 of 72
  doors, `calls_per_s_1t` on 46, `calls_per_s_Nt` on 53.
- **The loss holds in a narrow re-take** (six groups alone, 2 s of measurement each, both warm-ups stable, load 10
  to 12; `p50_ns` Java, Rust):

  | group | Java | Rust | Rust/Java | Rust bytes a call |
  |---|---:|---:|---:|---:|
  | small DuckDb/query.renderStatement | 1,000 | 4,375 | 4.4 | 22,915 (Java 5,371) |
  | small DuckDb/query.render | 1,083 | 5,292 | 4.9 | 23,406 (Java 5,097) |
  | medium DuckDb/query.render | 3,167 | 9,416 | 3.0 | 35,034 |
  | large Snowflake/query.render | 6,959 | 34,833 | 5.0 | 169,470 |
  | large Postgres/query.renderStatement | 4,041,875 | 7,550,084 | 1.9 | 26,265,900 |
  | small MongoDb/query.render | 792 | 2,959 | 3.7 | 13,120 |

  The dialect's construction is not the cause: with a held dialect the same groups read within 4% on both sides.
  The trial's rows where Rust "won" by 10 times and more (and Java "won" by 50) are the load's: single rounds of
  0.5 s on a machine at load 30.
- **Where the time goes** (measured: `sample`, 6 s of the Rust harness on each of the six groups, on-CPU samples by
  the function on top): 37% to 56% in `lite_dialect::rewriter::rewrite::<Pass>` and `rewrite_expr::<Pass>` -- the
  generic tree walk, monomorphised per pass, 77 to 136 distinct instances on top, none above 2% alone; 5% to 16% in
  `memmove`; 6% to 10% in mimalloc; 5% to 6% in drop glue; 3% to 9% in `Clone` of `SqlExpr`, `String` and `SqlType`;
  the text writer (`ansi`) 0.5% to 4%. So the cost is the pass pipeline (`ansi::passed`: every pass of
  `render_passes` takes the whole tree by value and rebuilds it), not the writing of text. INFERRED, not measured:
  Java's passes return the node they were given where nothing changes, so an untouched tree costs it no allocation.
- **Nothing was tuned.** The brief's rule: a lost gated row is reported with numbers and a profile, and
  lite-dialect is not touched without the lead's word.
