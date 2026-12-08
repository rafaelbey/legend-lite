# Spike S4: what Jetty saves (the JDK server against Jetty 12, 515 MB off-heap), 2026-12-08

Spike S4 of the Arrow data path plan (`docs/ARROW_DATA_PATH_PLAN_2026_12_06.md`, P1: measure only, nothing lands).
Branch `claude/arrow-p1-s4`, cut from `claude/byte-stream-arrow-plan-643271` at 841c5bf3e4 (P0, draft PR #165).
The benchmark is `spikes/arrow-p1/s4/` (commit 9b36519d82); the jar route's edits are their own commit (section 6).
**Every timing in sections 2 to 7 is PRELIMINARY:** other agents' Bazel test JVMs ran on the machine throughout
(section 4). The numbers of record are the quiet re-run's, section 7a (2026-12-08 14:27 EST); its conclusion is the
same, with a smaller gap.

## 1. The question and the pass line (verbatim, the plan's P1 table)

**Question:** What does Jetty save? Serve 515 MB from off-heap memory through (a) the JDK server, chunked, with heap
copies, and (b) a Jetty 12 core `Handler`; 1 and 8 clients on loopback. Also Jetty's jar route: `http_jar` for
jetty-server, -http, -io, -util and slf4j-api under `CompileOnlyTest` and `ClasspathTest`

**Pass:** CPU seconds and wall time for both; a recommendation with the numbers

## 2. Verdict: PASS

CPU seconds and wall time are measured for both servers at 1 and 8 clients (section 3), twice; the recommendation with
its numbers is section 7; the jar route was built and its guard objections listed (section 6). One of the two guards
the question names, `ClasspathTest`, cannot run on macOS (Bazel finds it incompatible): it was read through its own
report rule over the spike's three targets, and a query predicts its verdict on the committed state (section 6).
Preliminary only in that the machine was not quiet: `run-timings.sh` re-measures every number on a quiet machine.

**The headline.** Serving one 515 MB answer to one client, the JDK server (chunked, as P0 streams) takes 0.25-0.26 s
of server CPU and 0.25-0.26 s of wall; Jetty 12 with 64 KiB writes takes about 0.08 s of each, with 1 MiB writes about
0.06 s. That is 0.18-0.19 s of server CPU saved per answer, 0.34-0.36 s per GB (64 KiB writes). At 8 clients at once, the JDK server
spends about 10 s of CPU on 4.1 GB and its aggregate throughput does not rise above one client's (about 1.7 GB/s);
Jetty spends 2.9 s (64 KiB writes) or 1.4 s (1 MiB writes), at 3.3 or 5.5 GB/s.

**Why (attribution, partly inferred):** the JDK's chunked encoder cuts every body into 4,096-byte chunks
(`sun.net.httpserver.ChunkedOutputStream.CHUNK_SIZE`, JDK 25's source), 125,733 chunks per answer (counted by the
client), each written to the socket on its own; 77% of the JDK route's server CPU at 1 client and 93% at 8 clients is
system time. The heap copies are cheap: the JDK server with the length stated (`jdk-fixed`, a diagnostic: no 4 KiB
chunks, the same heap copies) costs 0.10 s per answer at 1 client, about Jetty's. The plan's estimate of 0.25 s for
the copies (section 0) is therefore high for the copies and about right for the JDK route's whole serving cost, which
is the chunking.

## 3. The numbers

Each download is 515,000,000 bytes (515 MB, decimal; MB = 10^6 bytes throughout) from one off-heap segment
(`Arena.global()`, filled once, every page touched). Each configuration is its own server JVM; 8 clients means 8
downloads of the whole answer at once (4.12 GB). Each cell is the median / the minimum of 7 repetitions taken
round-robin across the six servers, after a CRC32C check of every byte of each server's answer and three warm-up
rounds. Server CPU is the server process's (`OperatingSystemMXBean.getProcessCpuTime`, user + system, every thread);
"of which system" is the live Java threads' CPU minus their user time (`ThreadMXBean`), the kernel's share; client CPU
is the client process's; heap allocated is the server's (`com.sun.management.ThreadMXBean.getTotalThreadAllocatedBytes`).
Raw per-repetition rows: `S4-runs/run1.txt`, `S4-runs/run2.txt`.

The configurations:

| Name | Server | Body | Writes |
|---|---|---|---|
| `jdk` | JDK `com.sun.net.httpserver`, P0's pool (`max(8, 2 x cores)` platform threads) | chunked (`sendResponseHeaders(200, 0)`) | each 64 KiB of the off-heap payload copied into one reused heap `byte[]`, then written |
| `jdk-stall` | the same | chunked | the same, through `WriteStall.watched` (core's own `WriteStall.java`, its tick running, the 20 s default) |
| `jdk-fixed` | the same | the length stated (`sendResponseHeaders(200, SIZE)`) | the same as `jdk`. A diagnostic, not a P0 shape: no 4 KiB chunks |
| `jetty` | Jetty 12.1.16 core `Handler.Abstract`, no servlets, `QueuedThreadPool(64)` | chunked (no length) | each 64 KiB a view of the off-heap payload (`ByteBuffer.slice`, no copy), `Response.write(last, slice, callback)`, blocked on from the handler's thread (`Blocker.callback()`) before the next |
| `jetty-1m` | the same | chunked | the same, 1 MiB views |
| `jetty-async` | the same | chunked | 64 KiB views from an `IteratingCallback`, the next written on the last one's success, no thread blocked |

**Run 1** (timing script at the benchmark's code, 2026-12-08):

| Config | Clients | Wall s | MB/s (median) | Server CPU s | of which system | Client CPU s | Server heap alloc MB | Chunks per answer |
|---|---|---|---|---|---|---|---|---|
| jdk | 1 | 0.264 / 0.257 | 1,949 | 0.264 / 0.257 | 0.204 | 0.164 | 6.2 | 125,733 |
| jdk | 8 | 2.394 / 2.182 | 1,721 | 10.037 / 9.671 | 9.382 | 3.653 | 49.4 | 125,733 |
| jdk-stall | 1 | 0.256 / 0.238 | 2,015 | 0.257 / 0.237 | 0.194 | 0.157 | 6.5 | 125,733 |
| jdk-stall | 8 | 2.378 / 2.341 | 1,732 | 10.157 / 9.802 | 9.481 | 3.749 | 51.4 | 125,733 |
| jdk-fixed | 1 | 0.097 / 0.090 | 5,311 | 0.098 / 0.092 | 0.063 | 0.056 | 0.3 | none (length) |
| jdk-fixed | 8 | 1.086 / 0.983 | 3,793 | 1.893 / 1.810 | 1.586 | 1.465 | 2.0 | none (length) |
| jetty | 1 | 0.077 / 0.066 | 6,697 | 0.078 / 0.068 | 0.072 | 0.053 | 2.0 | 7,859 |
| jetty | 8 | 1.231 / 1.052 | 3,348 | 2.942 / 2.589 | 2.622 | 1.909 | 32.5 | 7,859 |
| jetty-1m | 1 | 0.060 / 0.048 | 8,542 | 0.061 / 0.049 | 0.059 | 0.042 | 0.1 | 492 |
| jetty-1m | 8 | 0.753 / 0.703 | 5,473 | 1.392 / 1.101 | 1.288 | 1.099 | 9.6 | 492 |
| jetty-async | 1 | 0.073 / 0.062 | 7,050 | 0.074 / 0.063 | 0.069 | 0.049 | 1.7 | 7,859 |
| jetty-async | 8 | 1.151 / 1.066 | 3,578 | 3.542 / 3.242 | 3.068 | 1.787 | 29.7 | 7,859 |

**Run 2** (the same script again, at commit 9b36519d82, about 20 minutes later, under a different load):

| Config | Clients | Wall s | MB/s (median) | Server CPU s | of which system | Client CPU s | Server heap alloc MB |
|---|---|---|---|---|---|---|---|
| jdk | 1 | 0.253 / 0.240 | 2,033 | 0.252 / 0.240 | 0.197 | 0.164 | 6.2 |
| jdk | 8 | 2.282 / 1.860 | 1,805 | 10.094 / 8.703 | 9.424 | 3.571 | 49.4 |
| jdk-stall | 1 | 0.237 / 0.207 | 2,171 | 0.238 / 0.207 | 0.176 | 0.146 | 6.5 |
| jdk-stall | 8 | 2.329 / 1.925 | 1,769 | 9.938 / 8.903 | 9.220 | 3.590 | 51.4 |
| jdk-fixed | 1 | 0.094 / 0.081 | 5,474 | 0.091 / 0.082 | 0.058 | 0.052 | 0.3 |
| jdk-fixed | 8 | 0.989 / 0.628 | 4,167 | 1.685 / 1.360 | 1.379 | 1.213 | 2.0 |
| jetty | 1 | 0.076 / 0.064 | 6,808 | 0.076 / 0.065 | 0.069 | 0.050 | 2.0 |
| jetty | 8 | 1.178 / 0.612 | 3,497 | 2.473 / 2.144 | 2.167 | 1.637 | 33.8 |
| jetty-1m | 1 | 0.060 / 0.052 | 8,530 | 0.062 / 0.053 | 0.060 | 0.047 | 0.2 |
| jetty-1m | 8 | 0.641 / 0.540 | 6,423 | 1.335 / 1.021 | 1.215 | 0.892 | 9.4 |
| jetty-async | 1 | 0.085 / 0.061 | 6,063 | 0.083 / 0.062 | 0.078 | 0.057 | 1.7 |
| jetty-async | 8 | 1.106 / 0.683 | 3,727 | 3.202 / 2.345 | 2.739 | 1.597 | 29.7 |

**What Jetty saves** (medians, `jdk` minus each Jetty configuration; run 1 / run 2):

| Against | Clients | Server CPU saved per 515 MB answer | per GB served | Wall saved | Client CPU saved | Server CPU ratio (JDK / Jetty) |
|---|---|---|---|---|---|---|
| jetty (64 KiB) | 1 | 0.186 / 0.176 s | 0.361 / 0.342 s | 0.187 / 0.178 s | 0.110 / 0.114 s | 3.4x / 3.3x |
| jetty (64 KiB) | 8 | 0.887 / 0.953 s | 1.722 / 1.850 s | 1.164 / 1.104 s (for 8 answers) | 1.744 / 1.934 s | 3.4x / 4.1x |
| jetty-1m | 1 | 0.203 / 0.190 s | 0.394 / 0.369 s | 0.204 / 0.193 s | 0.122 / 0.118 s | 4.3x / 4.1x |
| jetty-1m | 8 | 1.081 / 1.095 s | 2.098 / 2.126 s | 1.641 / 1.641 s (for 8 answers) | 2.553 / 2.679 s | 7.2x / 7.6x |
| jetty-async | 1 | 0.190 / 0.169 s | 0.369 / 0.328 s | 0.191 / 0.168 s | 0.114 / 0.107 s | 3.6x / 3.0x |
| jetty-async | 8 | 0.812 / 0.862 s | 1.576 / 1.673 s | 1.243 / 1.177 s (for 8 answers) | 1.866 / 1.975 s | 2.8x / 3.2x |

Readings:
- **The JDK route's cost is its 4 KiB chunks, not its copies.** `jdk-fixed` (the same heap copies, no chunking) costs
  0.09-0.10 s per answer at 1 client, within 0.02 s of Jetty's 64 KiB writes, and less than them at 8 clients. The
  chunked JDK route is 77% system time at 1 client and 93% at 8 (one socket write per 4,096-byte chunk, read from
  JDK 25's `ChunkedOutputStream` and `ServerImpl`: the chunk is copied into the chunker's buffer, a
  `BufferedOutputStream` of 8 KiB that flushes per chunk, `Request.WriteStream`'s heap `ByteBuffer`, and NIO's
  temporary direct buffer). Its user-mode CPU, all four copies and the framing, is about 0.06 s per answer.
- **The JDK server does not scale across clients on this machine:** 8 answers at once take 9x one answer's wall and
  38-40x its CPU, aggregate 1.7-1.8 GB/s, the same as one client. Jetty reaches 3.3-3.5 GB/s (64 KiB) and 5.5-6.4 GB/s
  (1 MiB). Every server's CPU per GB rises at 8 clients, all of it system time (macOS loopback under contention; Linux
  not measured).
- **The client pays too:** reading the JDK's 4 KiB chunks costs the client 0.16 s per answer against Jetty's 0.05 s.
- **Write size matters for Jetty:** 1 MiB writes cost 0.12 s of CPU per GB against 64 KiB writes' 0.15 s (1 client),
  0.32-0.34 against 0.60-0.71 s (8 clients). An Arrow-native batch handed to Jetty whole would be in the 1 MiB class.
- **Blocking and async Jetty are within noise of each other** at 1 client; at 8 the async handler took 20-30% more
  CPU (run 1 3.54 s against 2.94; run 2 3.20 against 2.47): no reason seen to prefer async for one thread a request.
- **`WriteStall` costs nothing measurable:** `jdk-stall` minus `jdk` is -0.007 / -0.014 s at 1 client and +0.12 /
  -0.16 s at 8 (the sign flips between runs: noise). It allocates 0.3 MB more per answer (a set entry per 64 KiB write).
- **Allocation:** the chunked JDK route allocates 6.2 MB of heap per answer (a hex `String` and its `char[]` per
  chunk, `Integer.toHexString` in `writeChunk`; 0.3 MB with the length stated); Jetty 1.7-2.0 MB at 64 KiB (4 MB per
  answer at 8 clients), 0.1-0.2 MB at 1 MiB. No GC ran in any timed repetition. The heap `byte[]` slice the JDK route
  needs is one 64 KiB array per request here; P0's `ArrowWriter` allocates an array per batch, which this spike does
  not model.
- **Run-to-run:** the two runs' medians of wall and server CPU agree within 8% on every 1-client cell but
  `jetty-async`'s (16%), and within 19% on the 8-client cells; the 8-client minimums vary more (other agents' builds
  started and stopped during the runs). The gap itself (the "What Jetty saves" table) moved by 12% at most.

**Framing, checked once with curl (not timed):** Jetty 12.1.16 sends a streamed body chunked to an HTTP/1.1 client
that keeps its connection, but ended by closing the connection, with no `Transfer-Encoding`, to one that sends
`Connection: close` (and to an HTTP/1.0 client). The JDK server sends `Connection: close` requests chunked. So under
Jetty a cut answer would read as whole to a `Connection: close` client, the case P0's audit fixed for HTTP/1.0
(MUST-FIX 1): a P6 port must hold such an answer whole or force chunked framing. The spike's client keeps its
connection so every configuration is chunked (it refuses a run that is not); a first smoke run with `Connection:
close` found this.

## 4. The machine, and what else was running

Apple M4 Max, 16 cores, 64 GB, macOS 26.7.3; Temurin 25.0.4.1+1 (`/Library/Java/JavaVirtualMachines/temurin-25.jdk`);
loopback (`127.0.0.1`). Server JVM flags, the same for all six: `-Xms1g -Xmx1g -XX:+UseG1GC -XX:MaxDirectMemorySize=1g`;
client: `-Xms512m -Xmx512m -XX:+UseG1GC`. The client is one JVM (8 platform threads), its own process.

Other agents' work ran throughout (`ps -Ao pcpu,comm -r | head`, at each run's start and end, in `S4-runs/`):
- run 1: two Bazel test JVMs at its start (`//core:cypher_parity_native_test` about 217%, `//core:ts_island_test`
  115%), and later `//core:iq_parity_test` and `//core:ts_gsquant_parity_test` (about 110-190% each); earlier, during
  the smoke runs, a `bfs` at 290-435%;
- run 2: at its start two TeaVM compiles (376% and 215%), a GraalVM JVM (249%), `//parser-equivalence:parser_parity`
  (123%) and `//core:cypher_parity_postgres_test` (117%); at its end the last two (128%, 74%).
So 3-9 of the 16 cores were busy with other work while these numbers were taken.

## 5. The exact commands

The timing, from a cold shell, no arguments (it fetches the five jars into a temporary directory of its own and checks
each sha256, compiles with `javac --release 25`, starts the six servers, runs the client, stops the servers):

```
spikes/arrow-p1/s4/run-timings.sh
```

Run here as `env -i HOME="$HOME" PATH=/usr/bin:/bin:/usr/sbin:/sbin TMPDIR="$TMPDIR" /bin/bash
spikes/arrow-p1/s4/run-timings.sh`, twice (`S4-runs/run1.txt`, `S4-runs/run2.txt`; run 1's header names 841c5bf3e4
because the benchmark was not yet committed: its code is commit 9b36519d82's). Optional: `S4_REPS` (default 7, at
least 5), `S4_JAVA_HOME`, `S4_JARS` (a directory holding the jars; still checked), `S4_KEEP=1`.

The jars (Maven Central, 2026-12-08; each sha1 checked against Maven Central's `.sha1`):

| Jar | Bytes | sha256 |
|---|---|---|
| `org.eclipse.jetty:jetty-server:12.1.16` | 706,974 | `3cd4768b25c1e7d764585e485ea1a5e6bfcb3140bb8751a6cf11bec4bdd6ccd9` |
| `org.eclipse.jetty:jetty-http:12.1.16` | 483,908 | `cf30fbee766db7c495bfdb6e3057a46be9704a3add47165ecb3eeb4a6b468613` |
| `org.eclipse.jetty:jetty-io:12.1.16` | 387,009 | `ade89a3ef354f37e04db012b22aaf611ee9abc8b7fa419c69e9913fd9d42e3c9` |
| `org.eclipse.jetty:jetty-util:12.1.16` | 734,354 | `6c9e18106ab47835af6c5ae51c10b8a2029b75abfe8e1d992508d8639b140fe7` |
| `org.slf4j:slf4j-api:2.0.20` | 70,255 | `7e1446499b359675d8aabe6af2de86b85e72ae8a2a932c0b40d0e5ba57097439` |
| `org.slf4j:slf4j-api:2.0.12` (the jar route's pin, section 6; not used by the timings) | 68,115 | `a79502b8abdfbd722846a27691226a4088682d6d35654f9b80e2a9ccacf7ed47` |

12.1.16 is the latest Jetty 12 release on Maven Central that day (`maven-metadata.xml`: latest 12.1.16, 2026-12-04;
the 12.0 line's latest is 12.0.42). slf4j-api 2.0.20 is the version Jetty 12.1.16's parent POM names
(`jetty-project`, `slf4j.version`). jetty-server's POM's compile dependencies are exactly jetty-http, jetty-io and
slf4j-api (jetty-jmx optional); jetty-http's add jetty-util. Five jars, 2.38 MB.

The jar route (section 6), through the session's Bazel wrapper (`bz.sh`: bazelisk with the shared output root, disk
and repository caches), one command at a time, in this order, each after the edit section 6 names:

```
# 1. the first cut (no not_layers line, :jetty_spike outside :core_jars, slf4j-api 2.0.20)
bz.sh build --jobs=4 --keep_going //core:jetty_spike //core:jetty_spike_test //core:server
bz.sh test --lockfile_mode=error --jobs=4 --local_test_jobs=2 --keep_going --test_output=errors \
  //tools/guards:compile_only_test //tools/guards:classpath_test //core:guardrails //core:jetty_spike_test \
  //tools/deps:core_layering_test //tools/deps:core_closure_test //tools/guards:inventory_test
# 2. the not_layers line, and the classpath report of the spike's targets
bz.sh test --lockfile_mode=error --jobs=4 --local_test_jobs=2 --keep_going --test_output=errors \
  //tools/deps:core_layering_test //core:jetty_spike_classpaths
# 3. an upper bound on the targets where Jetty in :server_lib would meet a pool's slf4j-api (every edge)
bz.sh query 'kind("java_test|java_binary", rdeps(//..., //core:server_lib)) intersect rdeps(//...,
  @maven_test//:org_slf4j_slf4j_api + @maven_upstream//:org_slf4j_slf4j_api + @maven_runner//:org_slf4j_slf4j_api)'
# 4. :jetty_spike in :product_jars and :core_jars; the probe test beside core's test library in the report
bz.sh test --lockfile_mode=error --jobs=4 --local_test_jobs=2 --keep_going --test_output=errors \
  --build_tests_only=false //core:guardrails //core:jetty_spike_classpaths //tools/guards:compile_only_test \
  //tools/deps:core_layering_test //tools/deps:core_closure_test
# 5. :jetty_spike on //core:guardrails' classpath, slf4j-api pinned at 2.0.12 (the committed state)
bz.sh test --lockfile_mode=error --jobs=4 --local_test_jobs=2 --keep_going --test_output=errors \
  --build_tests_only=false //core:guardrails //core:jetty_spike_test //core:jetty_spike_classpaths \
  //tools/guards:compile_only_test //tools/deps:core_layering_test //tools/deps:core_closure_test \
  //tools/guards:inventory_test
# 6. ClasspathTest's verdict on the committed state, predicted (no build): the JVM targets that reach Jetty 12's
#    library AND a pool jar of another version (slf4j-api 1.7.36; Jetty 9.4.44), by any edge; then the path of each
bz.sh query --keep_going 'kind("java_test|java_binary|_java_run", //...) intersect rdeps(//..., //core:jetty_spike)
  intersect rdeps(//..., @maven_upstream//:org_slf4j_slf4j_api + @maven_runner//:org_slf4j_slf4j_api
  + @maven_runner//:org_eclipse_jetty_jetty_server + @maven_runner//:org_eclipse_jetty_jetty_util
  + @maven_runner//:org_eclipse_jetty_jetty_http + @maven_runner//:org_eclipse_jetty_jetty_io)'
bz.sh query 'somepath(//core:guardrails_edge, //core:jetty_spike)'   # and the same for the pool jars, and for
                                                                     # //compatibility/test-runner:guardrails
```

The classpath report is `bazel-bin/core/jetty_spike_classpaths.tsv`; CompileOnlyTest's is
`bazel-bin/tools/guards/build_action_kinds.tsv`.

## 6. The jar route: Jetty's five jars under the guards (commit 7e76e35c1e, this branch only)

What was added, the repository's own mechanism for a leaf jar (the `product_jars` extension of `tools/deps/jars.bzl`
makes each row of `jars_table.bzl` an `http_jar` repository, rules_java's, so this is the question's `http_jar` route):
- `tools/deps/jars_table.bzl`: five entries (`jetty_server`, `jetty_http`, `jetty_io`, `jetty_util`, `slf4j_api`),
  each a coordinate, its sha256 and `users = ["core"]`; `MODULE.bazel`: the five names in `use_repo(product_jars,
  ...)`. `MODULE.bazel.lock` did not change (the extension is reproducible); every Bazel test ran with
  `--lockfile_mode=error`.
- `core/BUILD.bazel`: `:jetty_spike`, a `legend_java_library` over its own source set `core/src/main/jetty/`
  (`com.legend.server.jetty.JettyAnswers`, a `Handler.Abstract` writing an off-heap buffer's 64 KiB slices, each
  write waited for), compiling against the four Jetty jars, slf4j-api at run time only; in `//core:server`'s
  `runtime_deps`, so it is in `//:java`'s closure, as a shipped server would carry it; `:jetty_spike_test` (Jetty
  serving 300,000 bytes off-heap, chunked, read back whole: passes); `:jetty_spike_classpaths` and the manual probe
  `:jetty_spike_beside_core_tests` (below).
- It compiles under NullAway and the shared javacopts with no change; javac needs no slf4j class.

The guards, and each objection with the smallest edit that met it:

| Guard | Result | Objection | Smallest edit that met it |
|---|---|---|---|
| `//tools/guards:compile_only_test` | PASSED | none. Not vacuous: its report lists, in the `java` tier, `java_import JavaIjar` for the five jars and `java_library Javac`, `Turbine`, `JavaSourceJar` for `//core:jetty_spike`: all allowlisted pairs | none |
| `//tools/guards:classpath_test` | cannot run on macOS: Bazel finds it incompatible (`//core:guard_classpaths` reaches `//core:product_raise_probe`, `target_compatible_with = EMBEDDED_MONGODB_COMPATIBLE`) | read instead with its own rule (`classpath_report`) over the spike's targets: `//core:server` and `//core:jetty_spike_test` hold each coordinate once. A probe test carrying Jetty beside core's test library (`:jetty_spike_beside_core_tests`, ArchUnit inside) holds `org.slf4j:slf4j-api` at 2.0.12 (`@maven_test`) and 2.0.20 (Jetty's): two versions of one coordinate, ClasspathTest's failure (G11) | pin `slf4j_api` at 2.0.12, `@maven_test`'s version, inside Jetty 12.1's declared range `[2.0,3.0)`: then one version on every classpath read, and Jetty runs on it (`:jetty_spike_test` passed). Not taken: `@maven_test`'s pin moved to 2.0.20 (a `MODULE.bazel` line and a re-pin of `maven_test_install.json`), or an `ALLOWED` row in `ClasspathTest` |
| `//core:guardrails` | PASSED with `:jetty_spike` outside `:core_jars`, which is vacuous for its jar-reading rules (they read `:core_jars`, an explicit list; nothing checks that a library in `//core:server`'s closure is on it). With `:jetty_spike` added to `:product_jars` and `:core_jars`, as `:mongodb_connector` is: 1 of 81 failed | `NoEagerTypeReferencesTest.noForbiddenTypeFieldsOutsideAllowlist`: "com.legend.server.jetty.JettyAnswers : does not load (java.lang.ClassNotFoundException ...) — the guard cannot check it" (it loads every class of `:core_jars` from its own classpath) | `:jetty_spike` in `//core:guardrails`' `runtime_deps`, as `:mongodb_connector` is; with Jetty's slf4j-api 2.0.20 that would put two slf4j versions on the guard's classpath (ArchUnit's 2.0.12), so it needs the slf4j pin above. With both: PASSED |
| `//tools/deps:core_layering_test` (not asked; a new `//core` library meets it) | FAILED | "//core:jetty_spike is a library with no line in tools/deps/core-layers.txt (add its allowed layers, or name it in core/BUILD.bazel's not_layers with why)" | a `not_layers` entry in `core/BUILD.bazel` with its reason, as `:mongodb_connector` and `:postgres_cells` have. Then PASSED |
| `//tools/deps:core_closure_test` (not asked) | PASSED | none: Jetty is outside `//core:core` and `//core:drivers`. Jetty inside `:server_lib` (so inside `:core`) would fail `coreReachesNoJarAtAll` by the test's text (not run that way): the plan's "own module" for P6 is what this guard requires | none |
| `//tools/guards:inventory_test` (not asked) | PASSED | none | none |

Final state on the branch: every guard above passes on macOS (ClasspathTest by its report, read for the spike's three
targets). What a P6 landing would carry: the five table rows with their reasons (the plan's section 6: "a reviewed
edit with its reason"), the `use_repo` names, its library's `not_layers` line (or a layers line), its library in
`:product_jars`, `:core_jars` and the guard's `runtime_deps`, and one slf4j-api version on every classpath.

**ClasspathTest's verdict on the committed state, predicted (commands, section 5, item 6).** `@maven_upstream` and
`@maven_runner` hold slf4j-api 1.7.36, and `@maven_runner` holds Jetty 9.4.44 (legend-engine's, through WireMock);
`@maven_test` holds slf4j-api 2.0.12, the pin's version; no other pool holds either. Four JVM targets reach both
`:jetty_spike` and one of those jars, by any edge: `//core:guardrails_edge`, `//compatibility/test-runner:guardrails`,
`//tools/guards:classpath_test` and `//tools/guards:markdown_inputs_test`. Each reaches them through `data` (the two
guardrails hold `:product_jars` or `:core_jars` and `:build_time_jars` as files to read; the last two hold the
reports), never through its runtime classpath, which is all `classpath_report` reads. So with Jetty where the spike
put it (`//core:server`'s `runtime_deps`), ClasspathTest is predicted to pass on Linux; it was not run. Where it would
object: if Jetty moved into a library tests share. An upper bound, by the same kind of query: 253 test and binary
targets reach both `//core:server_lib` and one of the pools' slf4j-api (every edge, so an overcount).

## 7. Recommendation (evidence for the owner's decision 2, not a ruling)

**S4 measured a gap.** Per 515 MB answer, the JDK server as P0 streams costs 0.25-0.26 s of server CPU and of
wall; Jetty 12 costs 0.06-0.08 s of each. Across Jetty's three handlers, the gap is 0.17-0.20 s of CPU per answer at
one client (0.33-0.39 s per GB), 0.8-1.1 s per answer with 8 clients at once (1.6-2.1 s per GB), and the JDK server's aggregate stops at about
1.7-1.8 GB/s on this machine where Jetty reaches 3.3-6.4 GB/s. The client spends 0.11-0.12 s less per answer reading
Jetty's larger chunks.

**What it is worth, by phase:**
- **Today (before P2):** the 10M x 5 Arrow answer takes 7.0-7.1 s (GATES, 2026-11-01); the JDK's serving cost is
  about 0.25 s of it, 3.5%. Jetty would save about 0.19 s of that, under 3%. On its own that does not pay for five
  jars (2.38 MB) and the guard edits of section 6.
- **After P2 (the plan's target 1.2 s, done at 1.5 s or less):** the same 0.25 s would be 17-21% of the answer's
  time, and Jetty's 0.06-0.08 s 4-7%. With several clients the JDK server becomes the ceiling (1.7 GB/s aggregate
  here). That is the gap the plan's P6 names, and about the size the plan estimated (0.25 s), but it comes from the
  JDK's 4 KiB chunking, not from the copies the estimate counted.

**The numbers that would justify Jetty, then:** P2 at or near its 1.2-1.5 s target (so serving is a fifth of the
answer), or more than a few concurrent large answers (where the JDK route spends 3.3-4.1x the CPU of Jetty with
64 KiB writes and 7x with 1 MiB, and does not scale). The numbers that would not: P2 stalling well above its target,
or answers that stay small and single (at 1 client the saving is 0.33-0.39 s of CPU per GB served).

**No JDK-only fix was found for a streamed answer:** the JDK server's chunk size is a constant (4,096), and its only
route without it is a stated length (`jdk-fixed`, about Jetty's cost), which a streamed answer does not know up front.
Not measured: HTTP framing written by hand over a raw socket, or another server.

**If P6 builds it:** write Arrow batches whole (1 MiB writes cost about a fifth less CPU than 64 KiB ones at 1
client and about half less at 8), block on the write's callback from the run's thread (async measured no better), keep
Jetty in its own library outside
`//core:core` (CoreClosureTest), keep one slf4j-api version (section 6), and hold whole or force chunked an answer to
a `Connection: close` or HTTP/1.0 client (section 3's framing check). P0's `WriteStall` has no measurable cost, so it
is no reason to move.

## 7a. The quiet re-run (the numbers of record)

`spikes/arrow-p1/s4/run-timings.sh` at 79960c3ac5, run alone at 14:27 EST after five quiet minutes in a row (every
process together under 150% of one core; the start's load 123%). Raw output: `S4-runs/run3-quiet.txt`, with the load
sampled every 5 s while it ran. The samples read 393-672% (19 of 20 over 300%), which is the benchmark's own load:
at 8 clients the JDK route's server and client spend (8.5 + 3.2) s of CPU in 2.25 s of wall, about 520%. Every row's
seven reps are tight (the JDK's 8-client wall 2.20-2.32 s; its server CPU 7.55-9.75 s, where the first quiet attempt
spread from 4.90 s).

Each cell is the median of 7 reps (min after the slash) for one 515 MB answer per client:

| Server | Clients | Wall (s) | Aggregate (MB/s) | Server CPU (s) | Of it, system (s) | Client CPU (s) |
|---|---|---|---|---|---|---|
| jdk (chunked, as P0) | 1 | 0.205 / 0.203 | 2,516 | 0.206 / 0.204 | 0.142 | 0.122 |
| jdk | 8 | 2.247 / 2.197 | 1,833 | 8.496 / 7.553 | 7.845 | 3.165 |
| jdk-stall (`WriteStall` on) | 1 | 0.206 / 0.201 | 2,501 | 0.207 / 0.201 | 0.142 | 0.125 |
| jdk-stall | 8 | 2.242 / 2.200 | 1,837 | 8.624 / 7.942 | 7.957 | 3.293 |
| jdk-fixed (the length stated) | 1 | 0.080 / 0.078 | 6,474 | 0.081 / 0.079 | 0.044 | 0.046 |
| jdk-fixed | 8 | 1.064 / 0.989 | 3,870 | 1.443 / 1.399 | 1.158 | 1.308 |
| jetty (64 KiB writes) | 1 | 0.061 / 0.060 | 8,413 | 0.063 / 0.061 | 0.058 | 0.042 |
| jetty | 8 | 1.394 / 1.320 | 2,955 | 2.529 / 2.360 | 2.190 | 1.848 |
| jetty-1m (1 MiB writes) | 1 | 0.047 / 0.045 | 11,059 | 0.048 / 0.046 | 0.046 | 0.033 |
| jetty-1m | 8 | 0.688 / 0.625 | 5,985 | 1.074 / 0.999 | 0.964 | 0.965 |
| jetty-async | 1 | 0.061 / 0.060 | 8,416 | 0.062 / 0.060 | 0.058 | 0.042 |
| jetty-async | 8 | 1.257 / 1.192 | 3,277 | 3.442 / 3.221 | 2.911 | 1.701 |

Against the preliminary numbers (sections 3 and 7):
- **One client:** the JDK route costs 0.21 s of server CPU (preliminary 0.25-0.26), Jetty 0.05-0.06 s (0.06-0.08).
  Jetty's three handlers save 0.28-0.31 s of server CPU per GB (preliminary 0.33-0.39), 0.14-0.16 s an answer.
- **Eight clients (4.12 GB):** the JDK spends 8.5 s at 1.8 GB/s (preliminary 10.0-10.1 s at 1.7-1.8 GB/s); Jetty
  1.1-3.4 s at 3.0-6.0 GB/s. Jetty saves 1.2-1.8 s of server CPU per GB (preliminary 1.6-2.1).
- **The cause holds:** with the length stated (`jdk-fixed`) the JDK route costs 0.08 s at one client, about what Jetty
  does, so the 4,096-byte chunked encoder (125,733 chunks an answer, 69-92% of its CPU in the kernel) is the cost, not
  the heap copies. `WriteStall` still costs nothing measurable (0.207 s against 0.206 s).
- **Section 7's recommendation, re-read:** today the JDK's serving cost is about 3% of the 7 s answer and Jetty would
  save about 2%; after P2 (1.2-1.5 s) the JDK's 0.21 s would be 14-17% of the answer and Jetty's 0.05-0.06 s 3-5%. The
  gap is real and smaller; the case for Jetty is still P2 at its target, or several large answers at once.

## 8. What was NOT verified

- **Linux and CI.** macOS arm64 loopback only. Linux's loopback, socket buffers and syscall costs differ; the 8-client
  scaling result may not hold there. Windows not measured.
- **A quiet machine.** Sections 2 to 7 were taken with 3-9 of 16 cores busy with other agents' builds (section 4).
  Section 7a re-measured every row alone; the load samples total every process, so they show no outside load only
  by matching the benchmark's own CPU.
- **lite's own route.** The spike serves a prepared off-heap buffer; it does not run P0's `LegendHttpServer.Streamed`
  (its 64 KiB hold), `LiteV1Api.Response`, `ArrowWriter` (an array per batch) or a plan. The JDK route measured is the
  floor of P0's copies.
- **The attribution's mechanism.** "One socket write per 4 KiB chunk" is read from JDK 25's source and supported by
  the system-time share and by `jdk-fixed`; the syscalls were not traced (no `dtruss`), and "system time" is the live
  Java threads' CPU minus their user time, not the process's.
- **A real network**, TLS, HTTP/2, more than 8 clients, slow or stalled readers (Jetty's idle timeout as the
  counterpart of `WriteStall`), and a failure mid-stream under Jetty (decision 4: no terminal chunk).
- **ClasspathTest itself** did not run (incompatible on macOS); its report rule ran over the spike's three targets
  only, and its verdict on the whole committed state is a query's prediction (pass; section 6), not a run. `//compatibility/test-runner:guardrails` (`SystemArchitectureTest.PRODUCT_LIBRARIES`,
  `ShippedArtifactsHoldNoTestMachineryTest`), `//test-runner:guardrails`, the native image (`//native:*`, GraalVM with
  Jetty) and the WebAssembly builds were not run with the jar route.
- **Jetty's own slf4j version.** The timings ran Jetty on slf4j-api 2.0.20, the jar route on 2.0.12 (its test
  passed); slf4j found no provider in either, so no logging ran.
- Jetty's 12.0 line and its servlet layer were not tried.

## 9. Draft `docs/GATES.md` entry (not added to `docs/GATES.md`)

> ## 2026-12-08 — The Arrow data path's spike S4: the JDK server against Jetty 12, 515 MB off-heap (measure only)
>
> Branch `claude/arrow-p1-s4` from P0's 841c5bf3e4; the benchmark `spikes/arrow-p1/s4/` (commit 9b36519d82), the jar
> route 7e76e35c1e, the record `docs/records/arrow-p1-spikes-2026-12-08/S4-jdk-vs-jetty.md`. Evidence for decision 2
> (the plan's section 5), not a ruling. Measured on macOS arm64 over loopback with other agents' builds running, so
> preliminary (two runs of 7 repetitions, medians; `spikes/arrow-p1/s4/run-timings.sh` re-measures): one 515 MB answer
> from off-heap memory to one client costs the JDK server, chunked as P0 streams, 0.25-0.26 s of server CPU and of
> wall, and a Jetty 12.1.16 core `Handler` writing the off-heap slices 0.08 s (64 KiB writes) or 0.06 s (1 MiB); at 8
> clients at once the JDK server spends 10.0-10.1 s of CPU on 4.12 GB at 1.7-1.8 GB/s, Jetty 2.5-2.9 s at 3.3-3.5
> GB/s (64 KiB) or 1.3-1.4 s at 5.5-6.4 GB/s (1 MiB): Jetty's three handlers save 0.33-0.39 s of server CPU per GB
> at 1 client and 1.6-2.1 s per GB at 8. The cost is the JDK's chunked encoder (4,096-byte chunks, 125,733 an answer,
> 77-93% of its CPU in the kernel): with the length stated the JDK server costs about what Jetty does, so the heap
> copies are not it; `WriteStall` costs nothing measurable. Today the JDK's serving cost is under 4% of the 7 s answer
> (Jetty would save under 3%); after P2's 1.2-1.5 s it would be about a fifth. The jar route: five product jars
> (2.38 MB) through `jars_table.bzl`'s `http_jar`s; CompileOnlyTest passes; ClasspathTest's report (the test is
> incompatible on macOS; a query predicts it passes) finds slf4j-api at two versions where Jetty meets ArchUnit, met
> by pinning 2.0.12; `//core:guardrails` objects once (NoEagerTypeReferencesTest cannot load the
> library) until it is on the guard's classpath; CoreLayeringTest wants a `not_layers` line. Jetty answers a
> `Connection: close` client without chunked framing. Not measured: Linux, a quiet machine, lite's own route, a real
> network, a failure mid-stream under Jetty.
