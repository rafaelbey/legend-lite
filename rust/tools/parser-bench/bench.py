#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""The benchmarks' driver: native Rust against warm Java, bar item 7 of a layer's gate. `bench.py [LAYER] MODE ...`:
LAYER is `parser` (the default: docs/rust-port/PARSER_BENCH.md; every command below without a layer is the parser's,
unchanged) or `sql` (SQL generation: docs/rust-port/SQL_BENCH.md; its harnesses rust/lite-dialect/benches and
SqlBench.java, its inputs sql_inputs.py, its records docs/rust-port/sql-bench/, its allowances
sql-regress-allowance.tsv; the modes record, trial, regress, probe, table, check, spread, selftest, and `verify`: both
sides' answers held to Java's frozen SQL text, nothing timed; its regression rule differs from the parser's in its
yardstick (YARDSTICK), its screen (the allowance file's `screen` rows: `screen_lines`, `java_share`) and the rounds
a latency row reads (`java_slow_rounds`): SQL_BENCH.md, "The 10% regression test").

  bench.py record     the record: everything, at full length, on a quiet machine; writes OUT and, when it ends,
                      docs/rust-port/parser-bench/record-<time>.tsv and .md beside the earlier records, which it
                      never overwrites (commit them)
  bench.py trial      the same steps at a fraction of the length: proves the harnesses, is never a record
  bench.py regress    the 10% regression test: Rust beside Java in one run, against the newest committed record
                      (exit 1 when red, 2 when the take was disturbed and gives no verdict); the rows and their
                      allowances: regress-allowance.tsv
  bench.py selftest   the regression rule held to doctored records, each kind of row: over its line red, under it green
  bench.py compare    a record-length run with the Rust side under each allocator in turn (the library's, the
                      system's) beside one Java side; writes OUT/compare.md, never a record
  bench.py compared RAW   a comparison run's table again from its raw.tsv; `check RAW`: the regression rule again
  bench.py spread OUT.tsv RAW...  the run-to-run spread of every gated row over several runs' raw.tsv, and the
                      allowance each row of the regression test needs (`fresh=RAW` adds a regress run's raw.tsv)
  bench.py table RAW [RESULTS.tsv]  the tables again from a run's raw.tsv
  bench.py probe      the Bazel steps alone (main's jars by cquery, the hand-off's overlay), one second of each view

Environment: BENCH_OUT (the run's directory; default rust/target/parser-bench/<mode>-<time>), BENCH_JARS (a directory
with cp.txt and head.txt naming the JDK, as stageG/tools/jars.sh writes; default: built here and listed by cquery),
BENCH_BAZEL (the bazel command, default `bazel`), BENCH_BAZEL_ARGS (its cache flags), BENCH_HANDOFF=0 (skip the
through-the-hand-off view), BENCH_FORCE=1 (a record on a machine whose load average is above 3), BENCH_RECORD (another results file for
`regress` to hold a run to, e.g. a trial's results.tsv), BENCH_ALLOCATOR (the allocator of the Rust side: `mimalloc`,
the library's and the default; `system`, which the library does not link: a seeded regression),
BENCH_ALLOWANCE (another allowance file for `regress`), BENCH_REPS (how often each throughput step is taken; the best
is kept: 1 for a record and a trial, 2 for a comparison, which takes a third when two disagree by over 10%).
BENCH_FINER_K (SQL generation, opt-in, default unset: e.g. 16) adds the FINER FIGURE after every gated step, in
processes of its own (the harnesses' `finer` mode; BENCH_FINER_CLASSES, default `small`): `p50/p95/p99_k<K>_ns`, a
sample being K back-to-back calls of one statement under one pair of clock reads, beside the single-call
`p50/p95/p99_k1_ns` of the same process -- reported rows, never gated, and a table of the gated latency rows within
3% with both figures (docs/rust-port/SQL_BENCH.md, "The clock's tick and the finer figure").

SQL generation's REFERENCE RULE (the sql layer's default since 2027-01-01; BENCH_REGRESS_RULE=record selects the
record rule above, every output of it unchanged; the parser never reads the variable and keeps the record rule):
`regress` and `check RAW` hold a take's Rust numbers -- each row the
MEDIAN over the take's rounds of the raw number, no yardstick, no Java -- to a reference built from five or more
finished takes, with lines in code (REF_LINE) and no allowance file; the screen is the calibration and Java's
numbers against the reference's (`reference_screen`); a `regress` waits for the machine to settle before its first
measurement (`settle`).
  bench.py sql reference RAW...   builds docs/rust-port/sql-bench/reference-<time>.tsv from the takes' raw.tsv (no
                      measuring; never overwrites; BENCH_REFERENCE_OUT names another file to write)
BENCH_REFERENCE names the reference a take is held to (default: the newest reference-<time>.tsv; none: a `regress`
measures and gives NO VERDICT, which is how a reference's takes are taken).
"""

import datetime
import hashlib
import os
import re
import shlex
import statistics
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "../../.."))
# the layer: `bench.py sql MODE ...`; none named, the parser
LAYER = sys.argv.pop(1) if len(sys.argv) > 1 and sys.argv[1] in ("parser", "sql") else "parser"
RECORDS = os.path.join(ROOT, f"docs/rust-port/{LAYER}-bench")


def newest_record():
    """The record a fresh run is held to: the newest dated one (record-<time>.tsv), else the first (record.tsv)."""
    dated = sorted(f for f in (os.listdir(RECORDS) if os.path.isdir(RECORDS) else [])
                   if re.fullmatch(r"record-\d{8}-\d{4}\.tsv", f))
    return os.path.join(RECORDS, dated[-1] if dated else "record.tsv")


RECORD = os.environ.get("BENCH_RECORD") or newest_record()
CLASSES = ("small", "medium", "large")
JVM = ["-Xss512m", "-Xmx8g", "-XX:+UseG1GC", "-Duser.timezone=GMT"]
LENGTH = {
    # rounds of the warm mode (each metric's median over the rounds), seconds measured, seconds of throughput,
    # fresh processes a class for cold, the warm-up's cap
    "record": {"rounds": 3, "measure_s": 10, "seconds": 10, "cold": 100, "warm_cap_s": 60},
    "trial": {"rounds": 1, "measure_s": 3, "seconds": 3, "cold": 10, "warm_cap_s": 20},
    "compare": {"rounds": 3, "measure_s": 10, "seconds": 10, "cold": 100, "warm_cap_s": 60},
    "regress": {"rounds": 3, "measure_s": 5, "seconds": 5, "cold": 0, "warm_cap_s": 20},
    "probe": {"rounds": 1, "measure_s": 1, "seconds": 0, "cold": 0, "warm_cap_s": 10},
}
RSS_PASSES = {"small": 200, "medium": 20, "large": 2}
if LAYER == "sql":
    # 72 groups (12 dialects x 2 ops x 3 classes) against the parser's 7: each round is one process a side per
    # dialect and class that takes the latency and both throughputs (so a record keeps three takes of a throughput).
    # lead_s: a throughput's lead; batch_ms: a warm-up batch's least length
    LENGTH = {
        "record": {"rounds": 3, "measure_s": 1.5, "seconds": 1.5, "lead_s": 0.5, "cold": 30, "warm_cap_s": 6, "batch_ms": 100},
        "trial": {"rounds": 1, "measure_s": 0.5, "seconds": 0.5, "lead_s": 0.3, "cold": 3, "warm_cap_s": 3, "batch_ms": 50},
        "regress": {"rounds": 3, "measure_s": 1, "seconds": 1, "lead_s": 0.4, "cold": 0, "warm_cap_s": 4, "batch_ms": 100},
        "probe": {"rounds": 1, "measure_s": 0.3, "seconds": 0, "lead_s": 0, "cold": 0, "warm_cap_s": 2, "batch_ms": 50},
        "verify": {"rounds": 0, "measure_s": 0, "seconds": 0, "lead_s": 0, "cold": 0, "warm_cap_s": 0, "batch_ms": 0},
    }
    RSS_PASSES = {"small": 200, "medium": 100, "large": 5}
# the classes that never gate: the parser's refusal set, SQL generation's setup ops
UNGATED = ("refusal", "setup")
# metric -> whether lower is better; these gate (Rust must beat Java). Everything else is reported.
GATED = {
    "p50_ns": True, "p95_ns": True, "p99_ns": True,
    "cold_first_call_p50_ns": True, "cold_first_call_p95_ns": True, "cold_first_call_p99_ns": True,
    "cold_process_p50_ns": True,
    "calls_per_s_1t": False, "calls_per_s_Nt": False,
    "alloc_bytes_per_call": True, "peak_rss_bytes": True,
}
# the Rust harness's binaries by the global allocator each sets (rust/lite-front/benches); each prints `# allocator`
ALLOCATORS = {"mimalloc": "parser_bench_native", "system": "parser_bench", "counting": "parser_bench_alloc"}
if LAYER == "sql":
    ALLOCATORS = {"mimalloc": "sql_bench_native", "system": "sql_bench", "counting": "sql_bench_alloc"}
ALLOCATOR = os.environ.get("BENCH_ALLOCATOR", "mimalloc")
ALLOWANCE = os.environ.get("BENCH_ALLOWANCE") or os.path.join(
    HERE, "sql-regress-allowance.tsv" if LAYER == "sql" else "regress-allowance.tsv")
# SQL generation's regression rule when BENCH_REGRESS_RULE is unset: `reference` (the reference rule, below
# `regress_check`; the default since its acceptance, 2027-01-01: docs/rust-port/SQL_BENCH.md) or `record` (the rule
# before it: the newest record and the allowance file). The parser's rule is `record` whatever the variable says.
SQL_REGRESS_RULE_DEFAULT = "reference"
REGRESS_RULE = (os.environ.get("BENCH_REGRESS_RULE") or SQL_REGRESS_RULE_DEFAULT) if LAYER == "sql" else "record"
if REGRESS_RULE not in ("record", "reference"):
    sys.exit(f"BENCH_REGRESS_RULE={REGRESS_RULE}: `record` (the rule in force) or `reference`")
# the finer figure (SQL generation, opt-in): K calls of one statement a sample; unset, nothing of it runs or is written
FINER_K = int(os.environ.get("BENCH_FINER_K") or 0) if LAYER == "sql" else 0
# The regression test's yardstick. The parser's: the run's fastest calibration run (`calibration_min_ns`). SQL
# generation's: the median over the run's steps of each step's median run (`calibration_ns`; a record holds both) --
# measured 2026-12-30 (docs/rust-port/SQL_BENCH.md, "The 10% regression test"): the fastest run of a run is its FIRST
# step's, taken before the machine has worked, and moves 8.86M to 10.69M ns between runs; the median moves 0.5%.
YARDSTICK = "calibration_ns" if LAYER == "sql" else "calibration_min_ns"
FINER_CLASSES = tuple((os.environ.get("BENCH_FINER_CLASSES") or "small").split(","))
FINER = tuple(f"{p}_k{k}_ns" for k in (1, FINER_K) for p in ("p50", "p95", "p99")) + ("tick_on_share_k1",) \
    if FINER_K else ()
REPORTED = FINER + ("pass_ns", "pass_min_ns", "mean_ns", "mb_per_s_1t", "mb_per_s_Nt", "peak_footprint_bytes", "allocs_per_call",
            "cold_process_p95_ns", "warmup_s", "warmup_stable", "calls", "items", "bytes", "refused")


def sh(cmd, **kw):
    return subprocess.run(cmd, check=True, capture_output=True, text=True, **kw).stdout


def log(msg):
    # the 1-minute load average beside each step: a step taken while something else ran can be told afterwards
    print(f"[{datetime.datetime.now():%H:%M:%S} load {os.getloadavg()[0]:.1f}] {msg}", flush=True)


def performance_cores():
    try:
        return int(sh(["sysctl", "-n", "hw.perflevel0.physicalcpu"]).strip())
    except (subprocess.CalledProcessError, FileNotFoundError):
        return os.cpu_count() or 1


def percentile(values, p):
    s = sorted(values)
    import math
    return s[min(len(s), max(1, math.ceil(p * len(s)))) - 1]


class Run:
    def __init__(self, mode):
        self.mode = mode
        self.len = LENGTH[mode]
        if os.environ.get("BENCH_QUICK") == "1":
            # a shake-out of the driver's steps at seconds' length: its numbers mean nothing
            self.len = {"rounds": 2, "measure_s": 1, "seconds": 1, "cold": 3 if self.len["cold"] else 0, "warm_cap_s": 5}
        self.out = os.environ.get("BENCH_OUT") or os.path.join(
            ROOT, f"rust/target/{LAYER}-bench", f"{mode}-{datetime.datetime.now():%Y%m%d-%H%M%S}")
        os.makedirs(os.path.join(self.out, "in"), exist_ok=True)
        self.raw = open(os.path.join(self.out, "raw.tsv"), "a", encoding="utf-8")
        self.head = open(os.path.join(self.out, "head.txt"), "a", encoding="utf-8")
        self.threads = performance_cores()
        self.java = None
        self.noted = set()
        # the class whose jar tells the hand-off side from main's: a `# codesource` line naming it
        self.handoff_class = "PmcdParser"

    def note(self, text):
        self.head.write(text.rstrip("\n") + "\n")
        self.head.flush()

    def emit(self, side, klass, door, metric, value, round_=0):
        self.raw.write(f"{side}\t{klass}\t{door}\t{metric}\t{value}\t{round_}\n")
        self.raw.flush()

    def start(self):
        load = os.getloadavg()
        self.note(f"{LAYER.upper()} BENCH {self.mode.upper()} {datetime.datetime.now():%F %T}")
        self.note(f"head {sh(['git', '-C', ROOT, 'rev-parse', 'HEAD']).strip()} status-lines "
                  f"{len(sh(['git', '-C', ROOT, 'status', '--porcelain']).splitlines())}")
        self.note(f"machine {sh(['uname', '-mrs']).strip()}; {self.threads} performance cores; load average {load}")
        try:
            self.note("cpu " + sh(["sysctl", "-n", "machdep.cpu.brand_string"]).strip()
                      + "; power " + sh(["pmset", "-g", "batt"]).splitlines()[0])
        except (subprocess.CalledProcessError, FileNotFoundError):
            pass
        self.note(f"length {self.len}; jvm flags {JVM}; rss passes {RSS_PASSES}")
        if self.mode == "record" and load[0] > 3 and os.environ.get("BENCH_FORCE") != "1":
            sys.exit(f"a record needs a quiet machine: the 1-minute load average is {load[0]:.1f} (BENCH_FORCE=1 overrides)")

    def build_rust(self):
        log("cargo build --release --benches -p lite-front (+ lite-ffi's library)")
        subprocess.run(["cargo", "build", "--release", "--benches", "-p", "lite-front"], check=True,
                       cwd=os.path.join(ROOT, "rust"))
        deps = os.path.join(ROOT, "rust/target/release/deps")

        def newest(prefix):
            found = [os.path.join(deps, f) for f in os.listdir(deps)
                     if re.fullmatch(prefix + r"-[0-9a-f]{16}", f)]
            return max(found, key=os.path.getmtime)
        # the timed binary is the harness under the library's allocator; the yardstick's stays on the system's.
        # A binary is held to the allocator it is timed as by the `# allocator` line it prints (measure).
        if ALLOCATOR not in ("mimalloc", "system"):
            sys.exit(f"BENCH_ALLOCATOR={ALLOCATOR}: mimalloc or system")
        self.bins = {name: newest(binary) for name, binary in ALLOCATORS.items()}
        self.allocator_of = {path: name for name, path in self.bins.items()}
        self.rust, self.rust_alloc = self.bins[ALLOCATOR], self.bins["counting"]
        self.rust_sys = self.bins["system"]
        self.note(f"rust {sh(['rustc', '--version'], cwd=os.path.join(ROOT, 'rust')).strip()}; cargo release profile "
                  f"(opt-level 3, panic unwind; Bazel's shipped library is opt-level 3 too: MODULE.bazel rust.toolchain)")
        self.note(f"allocator {ALLOCATOR}: rust binary {self.rust}"
                  + (" (the library's allocator: lite-ffi's default build links the same crate and features)"
                     if ALLOCATOR == "mimalloc" else " (NOT what the library links)")
                  + f"; calibration {self.rust_sys} (the system allocator); bytes per call {self.rust_alloc} "
                  f"(the counting allocator: the sizes asked for, whichever allocator serves them)")

    def inputs(self):
        o = os.path.join(ROOT, "rust/oracles/front")
        ids = os.path.join(ROOT, "rust/lite-front/benches/parser-bench-inputs.tsv")
        self.note(sh([sys.executable, os.path.join(HERE, "inputs.py"), "prepare",
                      os.path.join(o, "questions.jsonl.zst"), ids, os.path.join(self.out, "in")]))

    def file(self, klass):
        return os.path.join(self.out, "in", f"{klass}.bin")

    def bazel(self, *args):
        cmd = shlex.split(os.environ.get("BENCH_BAZEL", "bazel")) + [args[0]] + \
            shlex.split(os.environ.get("BENCH_BAZEL_ARGS", "")) + list(args[1:])
        return subprocess.run(cmd, check=True, capture_output=True, text=True, cwd=ROOT).stdout

    def cquery_jars(self, targets, flags, name):
        """The transitive runtime jars of `targets`, by cquery (never a listing of bazel-bin), copied to OUT/<name>."""
        self.bazel("build", *flags, "--remote_download_outputs=all", *targets)
        listed = self.bazel("cquery", *flags, "--output=starlark",
                            "--starlark:file=" + os.path.join(HERE, "runtime_jars.cquery"),
                            "set(" + " ".join(targets) + ")")
        root = self.bazel("info", *flags, "execution_root").strip()
        d = os.path.join(self.out, name)
        os.makedirs(d, exist_ok=True)
        cp = []
        for path in sorted({line.split("\t")[1] for line in listed.splitlines() if "\t" in line}):
            to = os.path.join(d, re.sub(r"^bazel-out/[^/]*/bin/", "", path).replace("/", "_"))
            subprocess.run(["cp", os.path.join(root, path), to], check=True)
            cp.append(to)
        return cp

    def jars(self):
        given = os.environ.get("BENCH_JARS")
        if given:
            self.cp = open(os.path.join(given, "cp.txt"), encoding="utf-8").read().strip()
            head = open(os.path.join(given, "head.txt"), encoding="utf-8").read()
            self.java = re.search(r"^JDK (.*)$", head, re.M).group(1)
            self.note(f"java jars GIVEN {given}:\n" + "\n".join("  " + line for line in head.splitlines()))
        else:
            log("bazel build //core:parser, the flag unset; its runtime jars by cquery")
            cp = self.cquery_jars(["//core:parser"], [], "jars")
            self.cp = ":".join(cp)
            base = self.bazel("info", "output_base").strip()
            found = [os.path.join(base, "external", d, "bin/java") for d in sorted(os.listdir(os.path.join(base, "external")))
                     if d.startswith("rules_java++toolchains+remotejdk") and not d.endswith(".marker")
                     and os.path.isfile(os.path.join(base, "external", d, "bin/java"))]
            self.java = found[-1]
            self.note(f"java jars by cquery of //core:parser, flag //core_rust:swap unset: {len(cp)} jars")
        self.note(f"jdk {self.java}")
        classes = os.path.join(self.out, "classes")
        os.makedirs(classes, exist_ok=True)
        subprocess.run([self.java + "c", "-cp", self.cp, "-d", classes, os.path.join(HERE, "ParserBench.java")], check=True)
        self.java_cmd = [self.java] + JVM + ["-cp", classes + ":" + self.cp, "ParserBench", "java"]
        self.handoff_cmd = None

    def handoff(self):
        """Java calling Rust through lite-ffi under the parser swap: the overlay's jars ahead of main's. Not gating."""
        if os.environ.get("BENCH_HANDOFF") == "0" or os.environ.get("BENCH_JARS"):
            self.note("hand-off view: skipped (BENCH_HANDOFF=0 or BENCH_JARS given: it needs this tree's Bazel build)")
            return
        try:
            log("bazel build //core_rust:parser under the parser swap; cargo's liblite_ffi")
            cp = self.cquery_jars(["//core_rust:parser"], ["--//core_rust:swap=//core_rust:parser"], "handoff-jars")
            subprocess.run(["cargo", "build", "--release", "-p", "lite-ffi"], check=True, cwd=os.path.join(ROOT, "rust"))
            lib = [os.path.join(ROOT, "rust/target/release", f) for f in os.listdir(os.path.join(ROOT, "rust/target/release"))
                   if f.startswith("liblite_ffi.") and f.split(".")[-1] in ("dylib", "so")][0]
            classes = os.path.join(self.out, "classes")
            # the overlay's own jars AHEAD of main's (cquery lists core's before core_rust's): a shadow wins by its place
            cp = [j for j in cp if os.path.basename(j).startswith("core_rust_")] + \
                [j for j in cp if not os.path.basename(j).startswith("core_rust_")]
            self.handoff_cmd = [self.java] + JVM + ["-Dlegend.lite.library=" + lib, "-cp",
                                                    classes + ":" + ":".join(cp) + ":" + self.cp, "ParserBench", "handoff"]
            self.note(f"hand-off view: {len(cp)} overlay jars ahead of main's, library {lib} (cargo release)")
        except (subprocess.CalledProcessError, IndexError, OSError) as e:
            self.note(f"hand-off view: NOT MEASURED ({e})")

    def measure(self, cmd, round_=0, wrap_time=False, side=None, rename=None):
        """Run one harness process; its metric lines go to raw.tsv, its `#` lines to head.txt once. `side` names the
        side its lines are written as (a Rust binary under another allocator: `rust-system`)."""
        full = (["/usr/bin/time", "-l"] if wrap_time else []) + cmd
        p = subprocess.run(full, capture_output=True, text=True)
        if p.returncode != 0:
            self.note(f"FAILED rc={p.returncode}: {' '.join(cmd)}\n{p.stderr[-2000:]}")
            log(f"FAILED rc={p.returncode}: {' '.join(cmd[-4:])}")
            return None
        lines = []
        named = side
        for line in p.stdout.splitlines():
            if line.startswith("#"):
                side = named or ("handoff" if "handoff" in cmd else "rust" if cmd[0] in self.allocator_of else "java")
                if (side, line) not in self.noted:
                    self.noted.add((side, line))
                    self.note(f"{line} [{side}]")
                # a Rust binary is the allocator it is timed as: the one it says it set
                if line.startswith("# allocator ") and line.split()[-1] != self.allocator_of.get(cmd[0]):
                    sys.exit(f"{cmd[0]} set the allocator `{line.split()[-1]}`, timed as `{self.allocator_of.get(cmd[0])}`")
                # which parser answered is asserted, not assumed: main's own jars for `java`, the overlay's shadow of
                # PmcdParser for `handoff`
                if line.startswith("# codesource "):
                    overlay = line.split()[-1].startswith("core_rust_")
                    if (side.startswith("java") and overlay) or \
                            (side == "handoff" and self.handoff_class in line and not overlay):
                        sys.exit(f"the {side} side's class came from the wrong jar: {line}")
            elif line.count("\t") == 4:
                side, klass, door, metric, value = line.split("\t")
                side = named or side
                if not wrap_time:
                    self.emit(side, klass, door, metric, value, round_)
                    if rename and rename[0] in metric:
                        self.emit(side, klass, door, metric.replace(*rename), value, round_)
                lines.append((side, klass, door, metric, value))
        if wrap_time:
            side, klass = lines[0][0], lines[0][1]
            # the process's door: `all`, or `<Dialect>/all` where a process is one dialect's (SQL generation)
            door = lines[0][2].split("/")[0] + "/all" if "/" in lines[0][2] else "all"
            m = re.search(r"(\d+)\s+maximum resident set size", p.stderr)
            f = re.search(r"(\d+)\s+peak memory footprint", p.stderr)
            if m:
                self.emit(side, klass, door, "peak_rss_bytes", m.group(1), round_)
            if f:
                self.emit(side, klass, door, "peak_footprint_bytes", f.group(1), round_)
        return lines

    def disagree(self, seen):
        """Whether any side and door's two takes of a throughput step differ by over 10% (then a third is taken)."""
        apart = [k for k, v in seen.items() if len(v) == 2 and min(v) > 0 and max(v) / min(v) > 1.10]
        if apart:
            self.note("throughput taken a third time: two takes over 10% apart for "
                      + ", ".join(f"{s_} {door}" for s_, door in apart))
        return bool(apart)

    def sides(self):
        """Java, then Rust under the gate's allocator; `compare` adds Rust under the other one, in the same run."""
        out = [("java", self.java_cmd), ("rust", [self.rust])]
        if self.mode == "compare":
            out += [("rust-" + name, [self.bins[name]]) for name in ("mimalloc", "system") if name != ALLOCATOR]
        return out

    def cold(self, klass):
        """Fresh processes, the two sides in turn: the first call of each, and the whole process from exec to exit."""
        n = self.len["cold"]
        items = []
        data = open(self.file(klass), "rb").read()
        at = 0
        while at < len(data):
            end = data.index(b"\n", at)
            size = int(data[at:end].split(b"\t")[3])
            items.append(data[at:end + 1 + size + 1])
            at = end + 1 + size + 1
        picks = [items[(i * len(items)) // min(n, len(items))] for i in range(min(n, len(items)))]
        first = {side: [] for side, _ in self.sides()}
        whole = {side: [] for side, _ in self.sides()}
        for i in range(n):
            path = os.path.join(self.out, "in", f"{klass}.cold.bin")
            with open(path, "wb") as f:
                f.write(picks[i % len(picks)])
            for side, cmd in self.sides():
                t0 = time.perf_counter_ns()
                p = subprocess.run(cmd + ["cold", path], capture_output=True, text=True)
                t1 = time.perf_counter_ns()
                got = dict((l.split("\t")[3], l.split("\t")[4]) for l in p.stdout.splitlines() if l.count("\t") == 4)
                if p.returncode != 0 or got.get("first_call_answered") != "1":
                    self.note(f"FAILED cold {side} {klass} #{i}: rc={p.returncode} {p.stderr[-500:]}")
                    continue
                first[side].append(int(got["first_call_ns"]))
                whole[side].append(t1 - t0)
        for side in first:
            if first[side]:
                for p, name in ((0.5, "p50"), (0.95, "p95"), (0.99, "p99")):
                    self.emit(side, klass, "first", f"cold_first_call_{name}_ns", percentile(first[side], p))
                    self.emit(side, klass, "first", f"cold_process_{name}_ns", percentile(whole[side], p))
                self.emit(side, klass, "first", "cold_processes", len(first[side]))

    def run(self):
        self.start()
        self.build_rust()
        self.inputs()
        regress = self.mode == "regress"
        # the regression test holds Rust's numbers as ratios to Java's of the same run: it needs main's jars too
        self.jars()
        if regress or self.mode == "compare":
            self.note("hand-off view: not part of this mode")
        else:
            self.handoff()
        warm_args = [f"measure_s={self.len['measure_s']}", f"warm_cap_s={self.len['warm_cap_s']}"]
        if self.mode == "probe":
            for cmd in (self.java_cmd, self.handoff_cmd, [self.rust]):
                if cmd:
                    self.measure(cmd + ["warm", self.file("small")] + warm_args)
                    self.measure(cmd + ["warm", self.file("medium")] + warm_args)
            self.raw.close()
            return os.path.join(self.out, "raw.tsv")
        sides = self.sides()
        for r in range(self.len["rounds"]):
            for klass in CLASSES:
                self.measure([self.rust_sys, "calibrate"], f"{r}.{klass}")
                for side, cmd in sides:
                    log(f"warm {klass} {side} round {r + 1}")
                    self.measure(cmd + ["warm", self.file(klass)] + warm_args, r, side=side)
        for klass in CLASSES:
            log(f"mem {klass}")
            self.measure([self.rust_alloc, "mem", self.file(klass)])
            if not regress:
                self.measure(self.java_cmd + ["mem", self.file(klass), warm_args[1]])
            # the regression test takes each throughput row once a round (its rule reads the best round); a
            # comparison takes it BENCH_REPS times (2) and a third time when any two disagree by over 10% -- ten
            # seconds of one process are exposed to whatever else the machine does -- and the tables keep the best
            reps = self.len["rounds"] if regress else int(os.environ.get("BENCH_REPS", "2" if self.mode == "compare" else "1"))
            for threads in (1, self.threads):
                seen = {}
                r = 0
                while r < reps or (r == reps and reps == 2 and not regress and self.disagree(seen)):
                    for side, cmd in sides:
                        log(f"throughput {klass} {side} {threads} threads" + (f" take {r + 1}" if reps > 1 else ""))
                        got = self.measure(cmd + ["throughput", self.file(klass), f"threads={threads}",
                                                  f"seconds={self.len['seconds']}", warm_args[1]], r, side=side,
                                           rename=(f"_{threads}t", "_Nt") if threads != 1 else None)
                        for s_, _, door, metric, value in got or ():
                            if metric.startswith("calls_per_s"):
                                seen.setdefault((s_, door), []).append(float(value))
                    r += 1
            for side, cmd in sides:
                if regress and side == "java":
                    continue
                log(f"rss {klass} {side}")
                self.measure(cmd + ["rss", self.file(klass), f"passes={RSS_PASSES[klass]}"], wrap_time=True, side=side)
            if self.len["cold"]:
                log(f"cold {klass}: {self.len['cold']} fresh processes a side")
                self.cold(klass)
        if not regress:
            for side, cmd in sides:
                log(f"refusal set {side}")
                self.measure(cmd + ["warm", self.file("refusal")] + warm_args, side=side)
            if self.handoff_cmd:
                for klass in CLASSES:
                    log(f"hand-off {klass}")
                    self.measure(self.handoff_cmd + ["warm", self.file(klass)] + warm_args)
        self.raw.close()
        self.note(f"end {datetime.datetime.now():%F %T}; load average {os.getloadavg()}")
        return os.path.join(self.out, "raw.tsv")


SQL_DIALECTS = ("DuckDb", "H2", "Postgres", "SQLite", "Snowflake", "ClickHouse", "BigQuery", "Databricks", "MariaDb",
                "MySql", "Trino", "MongoDb")
# the reported views of SQL generation, beside the gate's `java` and `rust`: a side's name -> what it is
SQL_VIEWS = {
    "java-held": "Java, one dialect held by the thread (made before the clock)",
    "rust-held": "Rust, one dialect held by the thread (made before the clock)",
    "rust-decode": "Rust, the region also reading the MirJson text into the tree (what the seam does per call)",
    "handoff": "Java calling Rust through lite-ffi under --//core_rust:swap=//core_rust:sql",
}


class SqlRun(Run):
    """SQL generation (docs/rust-port/SQL_BENCH.md): one process a side per dialect and class. A door is
    `<Dialect>/<op>`, a class small, medium, large (gated) or setup (reported)."""

    def __init__(self, mode):
        super().__init__(mode)
        self.handoff_class = "codesource dialect"
        if os.environ.get("BENCH_QUICK") == "1":
            # a shake-out of the driver's steps at seconds' length: its numbers mean nothing
            self.len = {"rounds": 2 if LENGTH[mode]["rounds"] else 0, "measure_s": 0.2, "seconds": 0.2, "lead_s": 0.1,
                        "cold": 2 if LENGTH[mode]["cold"] else 0, "warm_cap_s": 1, "batch_ms": 20}

    def emit(self, side, klass, door, metric, value, round_=0):
        # a verify step's lines (counts, a statement's name, an answer's hash) are no measurement: never in raw.tsv
        if round_ != "verify":
            super().emit(side, klass, door, metric, value, round_)

    def sample(self, when):
        """The busiest processes and any Bazel server, into head.txt: what else had the machine."""
        try:
            top = sh(["ps", "-axo", "pcpu,etime,comm", "-r"]).splitlines()[:9]
            bazel = [line for line in sh(["ps", "-axo", "etime,command"]).splitlines() if "bazel(" in line]
            self.note(f"processes at the {when} (by cpu): " + " | ".join(" ".join(line.split()) for line in top[1:])
                      + f"; bazel servers: {[' '.join(b.split()[:2]) for b in bazel]}")
        except (subprocess.CalledProcessError, FileNotFoundError):
            pass

    def start(self):
        super().start()
        self.sample("start")

    def build_rust(self):
        log("cargo build --release --benches -p lite-dialect -p lite-front (the yardstick is the parser's binary)")
        subprocess.run(["cargo", "build", "--release", "--benches", "-p", "lite-dialect", "-p", "lite-front"], check=True,
                       cwd=os.path.join(ROOT, "rust"))
        deps = os.path.join(ROOT, "rust/target/release/deps")

        def newest(prefix):
            found = [os.path.join(deps, f) for f in os.listdir(deps) if re.fullmatch(prefix + r"-[0-9a-f]{16}", f)]
            return max(found, key=os.path.getmtime)
        if ALLOCATOR not in ("mimalloc", "system"):
            sys.exit(f"BENCH_ALLOCATOR={ALLOCATOR}: mimalloc or system")
        self.bins = {name: newest(binary) for name, binary in ALLOCATORS.items()}
        self.allocator_of = {path: name for name, path in self.bins.items()}
        self.rust, self.rust_alloc = self.bins[ALLOCATOR], self.bins["counting"]
        # the regression test's yardstick calls nothing of any layer: the parser benchmark's, under the system allocator
        self.rust_sys = newest("parser_bench")
        self.allocator_of[self.rust_sys] = "system"
        self.note(f"rust {sh(['rustc', '--version'], cwd=os.path.join(ROOT, 'rust')).strip()}; cargo release profile "
                  f"(opt-level 3, panic unwind; Bazel's shipped library is opt-level 3 too: MODULE.bazel rust.toolchain)")
        self.note(f"allocator {ALLOCATOR}: rust binary {self.rust}"
                  + (" (the library's allocator: lite-ffi's default build links the same crate and features)"
                     if ALLOCATOR == "mimalloc" else " (NOT what the library links)")
                  + f"; calibration {self.rust_sys} (the system allocator); bytes per call {self.rust_alloc} "
                  f"(the counting allocator: the sizes asked for, whichever allocator serves them)")
        if REGRESS_RULE == "reference":
            # what a reference's header names: the file the take timed
            self.note(f"rust binary sha1 {hashlib.sha1(open(self.rust, 'rb').read()).hexdigest()}")

    def inputs(self):
        log("the input sets (sql_inputs.py prepare)")
        self.note(sh([sys.executable, os.path.join(HERE, "sql_inputs.py"), "prepare",
                      os.path.join(ROOT, "rust/oracles/mir"),
                      os.path.join(ROOT, "rust/lite-dialect/benches/sql-bench-inputs.tsv"), os.path.join(self.out, "in")]))

    def file(self, klass, dialect=None):
        return os.path.join(self.out, "in", f"{klass}.{dialect}.bin")

    def jars(self):
        given = os.environ.get("BENCH_JARS")
        if given:
            self.cp = open(os.path.join(given, "cp.txt"), encoding="utf-8").read().strip()
            head = open(os.path.join(given, "head.txt"), encoding="utf-8").read()
            self.java = re.search(r"^JDK (.*)$", head, re.M).group(1)
            self.note(f"java jars GIVEN {given}:\n" + "\n".join("  " + line for line in head.splitlines()))
        else:
            log("bazel build //core:database //core:execution_plan, the flag unset; their runtime jars by cquery")
            cp = self.cquery_jars(["//core:database", "//core:execution_plan"], [], "jars")
            self.cp = ":".join(cp)
            base = self.bazel("info", "output_base").strip()
            found = [os.path.join(base, "external", d, "bin/java") for d in sorted(os.listdir(os.path.join(base, "external")))
                     if d.startswith("rules_java++toolchains+remotejdk") and not d.endswith(".marker")
                     and os.path.isfile(os.path.join(base, "external", d, "bin/java"))]
            self.java = found[-1]
            self.note(f"java jars by cquery of //core:database and //core:execution_plan, flag //core_rust:swap unset: "
                      f"{len(cp)} jars")
        self.note(f"jdk {self.java}")
        classes = os.path.join(self.out, "classes")
        gen = os.path.join(self.out, "gen/com/legend/executionplan")
        os.makedirs(classes, exist_ok=True)
        os.makedirs(gen, exist_ok=True)
        # the statements' reader: main's MirJson with the DDL/DML codec spliced in, generated from main's source by
        # the overlay's own generator and compiled into the harness's classes (no overlay jar on the Java side)
        subprocess.run([self.java, os.path.join(ROOT, "core_rust/src/tools/java/com/legend/corerust/tools/SeamMirJsonGen.java"),
                        os.path.join(ROOT, "core/src/main/java/com/legend/executionplan/MirJson.java"),
                        os.path.join(ROOT, "core_rust/src/main/seam/SeamMirJson.members.java.txt"),
                        os.path.join(gen, "SeamMirJson.java")], check=True, cwd=ROOT)
        subprocess.run([self.java + "c", "-nowarn", "-cp", self.cp, "-d", classes, os.path.join(HERE, "SqlBench.java"),
                        os.path.join(gen, "SeamMirJson.java")], check=True)
        self.note("SeamMirJson (the DDL/DML reader of the reported setup ops): generated from main's MirJson.java by "
                  "core_rust's SeamMirJsonGen, compiled into the harness's classes")
        self.java_cmd = [self.java] + JVM + ["-cp", classes + ":" + self.cp, "SqlBench", "java"]
        self.handoff_cmd = None
        if REGRESS_RULE == "reference":
            # what the Java control of the reference rule is tied to: the Java side this take runs
            self.note(JAVA_IDENTITY_NOTE + java_identity(self.cp.split(":"), self.java, [
                os.path.join(HERE, "SqlBench.java"), os.path.join(gen, "SeamMirJson.java")])
                + f" ({len(self.cp.split(':'))} class path jars, the JDK's release file, SqlBench.java, SeamMirJson.java, "
                  "the JVM's flags)")

    def handoff(self):
        """Java calling Rust through lite-ffi under the SQL swap: the overlay's jars ahead of main's. Not gating."""
        if os.environ.get("BENCH_HANDOFF") == "0" or os.environ.get("BENCH_JARS"):
            self.note("hand-off view: skipped (BENCH_HANDOFF=0 or BENCH_JARS given: it needs this tree's Bazel build)")
            return
        try:
            log("bazel build //core_rust:sql under the SQL swap; cargo's liblite_ffi")
            cp = self.cquery_jars(["//core_rust:sql"], ["--//core_rust:swap=//core_rust:sql"], "handoff-jars")
            subprocess.run(["cargo", "build", "--release", "-p", "lite-ffi"], check=True, cwd=os.path.join(ROOT, "rust"))
            lib = [os.path.join(ROOT, "rust/target/release", f) for f in os.listdir(os.path.join(ROOT, "rust/target/release"))
                   if f.startswith("liblite_ffi.") and f.split(".")[-1] in ("dylib", "so")][0]
            classes = os.path.join(self.out, "classes")
            cp = [j for j in cp if os.path.basename(j).startswith("core_rust_")] + \
                [j for j in cp if not os.path.basename(j).startswith("core_rust_")]
            self.handoff_cmd = [self.java] + JVM + ["-Dlegend.lite.library=" + lib, "-cp",
                                                    classes + ":" + ":".join(cp) + ":" + self.cp, "SqlBench", "handoff"]
            self.note(f"hand-off view: {len(cp)} overlay jars ahead of main's, library {lib} (cargo release)")
        except (subprocess.CalledProcessError, IndexError, OSError) as e:
            self.note(f"hand-off view: NOT MEASURED ({e})")

    def verify(self):
        """Every item of every input file answered once by each side and held to Java's frozen SQL text. A gated
        statement either gate side answers otherwise stops the run (it belongs on the excluded list); the setup ops'
        and the hand-off's differences are noted."""
        log("verify: every input answered once by each side, held to Java's frozen SQL text")
        sides = [("java", self.java_cmd), ("rust", [self.rust])] + ([("handoff", self.handoff_cmd)] if self.handoff_cmd else [])
        differs, counts, synthetic = [], {}, {}
        for klass in CLASSES + ("setup",):
            for dialect in SQL_DIALECTS:
                for side, cmd in sides:
                    got = self.measure(cmd + ["verify", self.file(klass, dialect)], "verify", side=side)
                    if got is None:
                        sys.exit(f"verify failed: {side} {klass} {dialect} (head.txt has the error)")
                    for s_, k, door, metric, value in got:
                        c = counts.setdefault((s_, k in CLASSES), [0, 0])
                        if metric == "verified":
                            c[0] += int(value)
                        elif metric == "as_java":
                            c[1] += int(value)
                        elif metric == "differs":
                            differs.append((s_, k, door, value))
                        elif metric == "answer_fnv":
                            synthetic.setdefault((k, door), {})[s_] = value
        for (side, gated), (n, same) in sorted(counts.items()):
            self.note(f"verify {side} {'gated sets' if gated else 'setup set'}: {same} of {n} answers are Java's frozen SQL text")
        apart = sorted(door for (_, door), by in synthetic.items() if len(set(by.values())) > 1)
        self.note(f"verify setup ops without an oracle (names, facts, catalog, host): {len(synthetic)} dialect-ops asked "
                  f"of each side, {len(synthetic) - len(apart)} with one answer on every side"
                  + (f"; APART: {', '.join(apart)}" if apart else ""))
        with open(os.path.join(self.out, "verify-differs.tsv"), "w", encoding="utf-8") as f:
            for side, klass, door, sha in differs:
                f.write(f"{side}\t{klass}\t{door}\t{sha}\n")
        stop = [d for d in differs if d[0] in ("java", "rust") and d[1] in CLASSES]
        if stop:
            sys.exit(f"{len(stop)} gated statements are not answered with Java's frozen SQL text by a gate side "
                     f"({os.path.join(self.out, 'verify-differs.tsv')}): list them in "
                     "rust/lite-dialect/benches/sql-bench-excluded.tsv and run sql_inputs.py select again")

    def cold(self, klass, dialect=None):
        """Fresh processes, the two sides in turn: the first call of each (a fresh dialect and its first render), and
        the whole process from exec to exit."""
        n = self.len["cold"]
        data = open(self.file(klass, dialect), "rb").read()
        items, at = [], 0
        while at < len(data):
            end = data.index(b"\n", at)
            head = data[at:end].split(b"\t")
            size = int(head[2]) + 1 + int(head[3]) + 1
            items.append(data[at:end + 1 + size])
            at = end + 1 + size
        picks = [items[(i * len(items)) // min(n, len(items))] for i in range(min(n, len(items)))]
        sides = [("java", self.java_cmd), ("rust", [self.rust])]
        first = {side: [] for side, _ in sides}
        whole = {side: [] for side, _ in sides}
        path = os.path.join(self.out, "in", f"{klass}.{dialect}.cold.bin")
        for i in range(n):
            with open(path, "wb") as f:
                f.write(picks[i % len(picks)])
            for side, cmd in sides:
                t0 = time.perf_counter_ns()
                p = subprocess.run(cmd + ["cold", path], capture_output=True, text=True)
                t1 = time.perf_counter_ns()
                got = dict((l.split("\t")[3], l.split("\t")[4]) for l in p.stdout.splitlines() if l.count("\t") == 4)
                if p.returncode != 0 or got.get("first_call_answered") != "1":
                    self.note(f"FAILED cold {side} {klass} {dialect} #{i}: rc={p.returncode} {p.stderr[-500:]}")
                    continue
                first[side].append(int(got["first_call_ns"]))
                whole[side].append(t1 - t0)
        for side in first:
            if first[side]:
                for p, name in ((0.5, "p50"), (0.95, "p95"), (0.99, "p99")):
                    self.emit(side, klass, f"{dialect}/first", f"cold_first_call_{name}_ns", percentile(first[side], p))
                    self.emit(side, klass, f"{dialect}/first", f"cold_process_{name}_ns", percentile(whole[side], p))
                self.emit(side, klass, f"{dialect}/first", "cold_processes", len(first[side]))

    def run(self):
        self.start()
        self.build_rust()
        self.inputs()
        self.jars()
        regress = self.mode == "regress"
        if regress or self.mode == "verify":
            self.note("hand-off view: not part of this mode" if regress else "hand-off view: verified with the rest")
        if not regress:
            self.handoff()
        self.verify()
        raw = os.path.join(self.out, "raw.tsv")
        if self.mode == "verify":
            self.raw.close()
            log(f"verified; out {self.out}")
            return raw
        n = self.threads
        common = [f"measure_s={self.len['measure_s']}", f"warm_cap_s={self.len['warm_cap_s']}",
                  f"batch_ms={self.len['batch_ms']}"]
        thr = [f"threads=1,{n}" if n > 1 else "threads=1", f"seconds={self.len['seconds']}",
               f"lead_s={self.len['lead_s']}"] if self.len["seconds"] else []
        rename = (f"_{n}t", "_Nt")
        sides = [("java", self.java_cmd), ("rust", [self.rust])]
        files = [(klass, dialect) for klass in CLASSES for dialect in SQL_DIALECTS]
        if regress and REGRESS_RULE == "reference":
            # the reference rule: nothing is measured before the machine has settled from the build and the verify
            settled, load, waited = settle()
            self.note(f"settle: 1-minute load {load:.2f} after {waited} s (under {SETTLE_LOAD} wanted, at most {SETTLE_S} s)")
            if not settled:
                self.note("NO VERDICT: the machine did not settle; nothing was measured")
                self.raw.close()
                print(f"NO VERDICT: the machine did not settle: 1-minute load {load:.2f} after {SETTLE_S} s")
                sys.exit(2)
        for r in range(self.len["rounds"]):
            for klass in CLASSES:
                self.measure([self.rust_sys, "calibrate"], f"{r}.{klass}")
                for dialect in SQL_DIALECTS:
                    log(f"round {r + 1} {klass} {dialect}: latency and throughput, java then rust")
                    for side, cmd in sides:
                        self.measure(cmd + ["run", self.file(klass, dialect)] + common + thr, r, side=side, rename=rename)
        if self.mode != "probe":
            for klass, dialect in files:
                log(f"mem, rss{', cold' if self.len['cold'] else ''} {klass} {dialect}")
                self.measure([self.rust_alloc, "mem", self.file(klass, dialect)])
                if not regress:
                    self.measure(self.java_cmd + ["mem", self.file(klass, dialect), common[1], common[2]])
                for side, cmd in sides:
                    if regress and side == "java":
                        continue
                    self.measure(cmd + ["rss", self.file(klass, dialect), f"passes={RSS_PASSES[klass]}"],
                                 wrap_time=True, side=side)
                if self.len["cold"]:
                    self.cold(klass, dialect)
        if FINER_K:
            # the finer figure: after every gated step, each take a process of its own (no gated number's JIT or
            # cache state can move), as many takes as the latency has rounds; reported
            for r in range(max(self.len["rounds"], 1)):
                for klass in FINER_CLASSES:
                    for dialect in SQL_DIALECTS:
                        log(f"finer figure (k={FINER_K}) round {r + 1} {klass} {dialect}: java then rust")
                        for side, cmd in sides:
                            self.measure(cmd + ["finer", self.file(klass, dialect), f"k={FINER_K}"] + common, r, side=side)
        if not regress:
            # the reported views: one round each, never gating
            common = [f"measure_s={self.len['measure_s'] / 3:.3g}", f"warm_cap_s={self.len['warm_cap_s'] / 2:.3g}",
                      f"batch_ms={self.len['batch_ms']}"]
            for klass, dialect in files:
                log(f"views {klass} {dialect}: held dialects, the decode in the region"
                    + (", the hand-off" if self.handoff_cmd else ""))
                self.measure(self.java_cmd + ["run", self.file(klass, dialect), "dialect=held"] + common, side="java-held")
                self.measure([self.rust, "run", self.file(klass, dialect), "dialect=held"] + common, side="rust-held")
                self.measure([self.rust, "run", self.file(klass, dialect), "decode=1"] + common, side="rust-decode")
                if self.handoff_cmd:
                    self.measure(self.handoff_cmd + ["run", self.file(klass, dialect)] + common)
            for dialect in SQL_DIALECTS:
                log(f"setup ops {dialect} (reported)")
                for side, cmd in sides:
                    self.measure(cmd + ["run", self.file("setup", dialect), "threads=1", f"seconds={self.len['seconds']}",
                                        f"lead_s={self.len['lead_s']}"] + common, side=side)
        self.raw.close()
        self.sample("end")
        self.note(f"end {datetime.datetime.now():%F %T}; load average {os.getloadavg()}")
        return raw


def views(raw):
    """SQL generation's reported views as a table: the median latency and one-thread calls a second of each side."""
    got = load(raw)
    sides = ["java", "rust"] + [s for s in SQL_VIEWS if any(k[0] == s for k in got)]
    md = ["**Reported views (never gating).** " + " ".join(f"`{s}`: {SQL_VIEWS[s]}." for s in sides[2:])
          + " The `setup` class: the setup ops, each side as the gate's (a fresh dialect inside the region).", "",
          "| class | door | metric | " + " | ".join(sides) + " |", "|---|---|---|" + "---:|" * len(sides)]
    keys = sorted({(k[1], k[2]) for k in got if k[0] in sides and k[1] in CLASSES + ("setup",) and "/" in k[2]
                   and k[3] == "p50_ns"}, key=lambda k: ((CLASSES + ("setup",)).index(k[0]), k[1]))
    for klass, door in keys:
        for metric in ("p50_ns", "p99_ns") + (("calls_per_s_1t",) if klass == "setup" else ()):
            cells = [got.get((s, klass, door, metric)) for s in sides]
            md.append(f"| {klass} | {door} | {metric} | " + " | ".join("" if c is None else f"{c:.10g}" for c in cells) + " |")
    return "\n".join(md) + "\n"


def load(raw):
    """(side, class, door, metric) -> the median over the rounds; of a `_min_ns` metric, the minimum; of a throughput
    taken more than once (a comparison's takes), the best."""
    seen = {}
    with open(raw, encoding="utf-8") as f:
        for line in f:
            side, klass, door, metric, value, _ = line.rstrip("\n").split("\t")
            try:
                seen.setdefault((side, klass, door, metric), []).append(float(value))
            except ValueError:
                pass
    return {k: (min(v) if k[3].endswith("_min_ns") else max(v) if k[3].startswith(("calls_per_s", "mb_per_s"))
                else statistics.median(v)) for k, v in seen.items()}


def results(raw, label, threads):
    """The machine-readable results and the tables. A row: class, door, metric, java, rust, rust/java, verdict."""
    got = load(raw)
    rows, losses = [], []
    keys = sorted({(k[1], k[2], k[3]) for k in got if k[0] in ("java", "rust")},
                  key=lambda k: (("small", "medium", "large", "refusal", "setup", "-").index(k[0]), k[1], k[2]))
    for klass, door, metric in keys:
        if metric not in GATED and metric not in REPORTED and not metric.startswith("calibration"):
            continue
        j, r = got.get(("java", klass, door, metric)), got.get(("rust", klass, door, metric))
        verdict = "reported"
        if metric in GATED and klass not in UNGATED and j is not None and r is not None:
            wins = r < j if GATED[metric] else r > j
            verdict = "rust wins" if wins else "RUST LOSES"
            if not wins:
                losses.append((klass, door, metric, j, r))
        ratio = "" if j is None or r is None or j == 0 else f"{r / j:.4f}"
        h = got.get(("handoff", klass, door, metric))
        rows.append((klass, door, metric, "" if j is None else f"{j:.10g}", "" if r is None else f"{r:.10g}", ratio,
                     verdict, "" if h is None else f"{h:.10g}"))
    out = [f"# {label}", f"# N threads = {threads} (performance cores). Each number: the median over the run's rounds.",
           "# class\tdoor\tmetric\tjava\trust\trust/java\tverdict\tthrough-the-hand-off (not gating)"]
    out += ["\t".join(r) for r in rows]
    md = [f"**{label}**", "", f"N threads = {threads}. `rust/java` below 1 is Rust ahead where lower is better "
          "(latency, memory), above 1 where higher is better (calls a second).", "",
          "| class | door | metric | Java (warm) | Rust (native) | rust/java | verdict | through the hand-off |",
          "|---|---|---|---:|---:|---:|---|---:|"]
    for r in rows:
        if r[2] in GATED or r[2] in ("pass_ns", "calibration_ns"):
            md.append("| " + " | ".join(r) + " |")
    md += ["", f"Gated rows Rust loses: {len(losses)}."]
    for klass, door, metric, j, r in losses:
        md.append(f"- {klass} {door} {metric}: Java {j:.10g}, Rust {r:.10g} ({r / j:.3f})")
    md += finer_rows(got)
    return "\n".join(out) + "\n", "\n".join(md) + "\n", losses


def finer_rows(got):
    """The gated latency rows within 3% of a tie, each beside the finer figure of the same percentile (when the run
    took it: BENCH_FINER_K). Reported: the verdict column above is the gated definition's, unchanged."""
    if not FINER_K:
        return []
    md = ["", f"**Latency rows within 3%, beside the finer figure (k={FINER_K}: a sample is {FINER_K} back-to-back "
          "calls of one statement, written a call; `k1`: single calls in the same process). Reported, not gated.**", "",
          f"| class | door | metric | Java | Rust | rust/java | Java k1 | Rust k1 | Java k{FINER_K} | Rust k{FINER_K} "
          f"| rust/java k{FINER_K} | by the finer figure |", "|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|"]
    for (side, klass, door, metric), j in sorted(got.items()):
        r = got.get(("rust", klass, door, metric))
        if side != "java" or metric not in PERCENTILES or klass in UNGATED or r is None or abs(r / j - 1) > 0.03:
            continue
        p = metric[:-3]
        cells = [got.get((s, klass, door, f"{p}_k{k}_ns")) for k in (1, FINER_K) for s in ("java", "rust")]
        jk, rk = cells[2], cells[3]
        word = "not taken" if jk is None or rk is None else "rust ahead" if rk < jk else "RUST BEHIND"
        md.append(f"| {klass} | {door} | {metric} | {j:.10g} | {r:.10g} | {r / j:.4f} | "
                  + " | ".join("" if c is None else f"{c:.10g}" for c in cells)
                  + f" | {'' if jk is None or rk is None else f'{rk / jk:.4f}'} | {word} |")
    return md


def load_rounds(raw):
    """(side, class, door, metric) -> {round: value}, as the run wrote them."""
    seen = {}
    with open(raw, encoding="utf-8") as f:
        for line in f:
            side, klass, door, metric, value, round_ = line.rstrip("\n").split("\t")
            try:
                seen.setdefault((side, klass, door, metric), {})[round_] = float(value)
            except ValueError:
                pass
    return seen


# The regression test's rows that are held as a ratio to Java in the same run, and which way is worse.
PERCENTILES = ("p50_ns", "p95_ns", "p99_ns")
THROUGHPUTS = ("calls_per_s_1t", "calls_per_s_Nt")


def cost(metric, java, rust):
    """Rust's cost against Java's, higher is worse: rust/java of a latency, java/rust of a throughput."""
    return rust / java if metric in PERCENTILES else java / rust


def fresh_cost(rounds, klass, door, metric, java_round=None):
    """A fresh run's cost of a ratio row: the BEST round's, each round's ratio taken from that round's two sides
    (measured minutes apart; other work on the machine only ever adds to a side). None when a side is missing.
    `java_round` (SQL generation: the screen's `java-round` line): a LATENCY row does not read a round in which the
    door's Java `p50_ns` is over that many times its least round's -- Java's process measured before its compiler had
    finished, a round that would flatter Rust."""
    java, rust = rounds.get(("java", klass, door, metric), {}), rounds.get(("rust", klass, door, metric), {})
    use = [r for r in java if r in rust and java[r] > 0 and rust[r] > 0]
    if java_round and metric in PERCENTILES:
        use = [r for r in use if r not in java_slow_rounds(rounds, klass, door, java_round)]
    both = [cost(metric, java[r], rust[r]) for r in use]
    return min(both) if both else None


def java_slow_rounds(rounds, klass, door, java_round):
    """The rounds of a door in which Java's `p50_ns` is over `java_round` times its least round's."""
    p50 = {r: v for r, v in rounds.get(("java", klass, door, "p50_ns"), {}).items() if v > 0}
    return {r for r, v in p50.items() if v > java_round * min(p50.values())} if java_round else set()


# A take is DISTURBED when a side's number of a class and door in one round is over this many times its least
# round's: something else had the machine for a round. Measured 2026-12-22 on a machine in use. The median latency
# (p50_ns): at most 1.11 in the record and the takes nothing else touched, 1.56 to 7.43 in the takes during which
# another program ran. The throughputs (Java's 12-thread figure for the large texts moves by itself): at most 1.59
# in the first, 2.0 to 57 in the second -- among them a take whose latency rounds were clean.
DISTURBED = {"p50_ns": 1.5, "calls_per_s_1t": 2.0, "calls_per_s_Nt": 2.0}


def disturbed(rounds, lines=None):
    """The (side, class, door, metric, worst round / least round) of every median latency and throughput whose rounds
    are over DISTURBED apart. Such a take gives no verdict: the ratio rule reads the best round, and a round in which
    JAVA was held up flatters Rust (a real loss would pass), as one in which Rust was held up could turn a clean row
    red. `lines` (SQL generation): that layer's own lines, (side, metric) -> line, read from its allowance file
    (`screen_lines`); a side and metric with no line there is not screened."""
    out = []
    for (side, klass, door, metric), by_round in sorted(rounds.items()):
        line = DISTURBED.get(metric) if lines is None else lines.get((side, metric))
        if line is not None and side in ("java", "rust") and klass not in UNGATED and len(by_round) > 1:
            least = min(by_round.values())
            if least > 0 and max(by_round.values()) / least > line:
                out.append((side, klass, door, metric, max(by_round.values()) / least))
    return out


def screen_lines(allowance):
    """SQL generation's screen, kept beside its allowances (sql-regress-allowance.tsv's rows of class `screen`: side,
    metric, line): (side, metric) -> line. Two sides are no rounds-apart line: `java-round` is `fresh_cost`'s, and
    `java-share` is `java_share`'s."""
    return {(door, metric): line for (klass, door, metric), line in allowance.items() if klass == "screen"}


def java_share(record_path, rounds):
    """How much less of the machine Java's N threads got in this take than in the record: over the gated doors, the
    median of the record's `calls_per_s_Nt / calls_per_s_1t` of JAVA over the take's (each the best round). Java is
    main's on both sides of the comparison, so the figure is the machine's state, not the port's: 0.99 to 1.00 in
    undisturbed takes, 1.72 beside twelve threads of other work, a state no rounds-apart line sees (every round is
    held up alike) and one that flatters Rust (Java's 12-thread figure fell 1.90x, Rust's 1.70x). None when the
    record or the take holds no such pair. `record_path`: a record's .tsv, or (`spread`) a record-length run's
    numbers as `load` gives them, the same statistic."""
    then = {}
    if isinstance(record_path, dict):
        then = {k[1:]: v for k, v in record_path.items() if k[0] == "java" and k[3] in THROUGHPUTS and k[1] not in UNGATED}
    else:
        with open(record_path, encoding="utf-8") as f:
            for line in f:
                cells = line.rstrip("\n").split("\t")
                if not line.startswith("#") and cells[2] in THROUGHPUTS and cells[0] not in UNGATED and cells[3]:
                    then[(cells[0], cells[1], cells[2])] = float(cells[3])
    over = []
    for (klass, door, metric), wide in then.items():
        one = then.get((klass, door, "calls_per_s_1t"))
        now_wide = rounds.get(("java", klass, door, "calls_per_s_Nt"), {}).values()
        now_one = rounds.get(("java", klass, door, "calls_per_s_1t"), {}).values()
        if metric == "calls_per_s_Nt" and one and now_wide and now_one and max(now_wide) > 0:
            over.append((wide / one) / (max(now_wide) / max(now_one)))
    return statistics.median(over) if over else None


def held(record_path, rounds, allowance):
    """The regression rule over a take, after the disturbance screen: prints, and returns the exit code -- 0 green,
    1 red, 2 no verdict (a disturbed take: run it again on a quiet machine)."""
    red, checked = regress_check(record_path, rounds, allowance)
    lines = screen_lines(allowance) if LAYER == "sql" else None
    upset = disturbed(rounds, lines)
    for side, klass, door, metric, apart in upset:
        print(f"DISTURBED\t{side}\t{klass}\t{door}\t{metric}\tits rounds are {apart:.2f}x apart "
              f"(the line: {DISTURBED[metric] if lines is None else lines[(side, metric)]}x)")
    share = java_share(record_path, rounds) if lines and ("java-share", "calls_per_s_Nt") in lines else None
    if share is not None and share > lines[("java-share", "calls_per_s_Nt")]:
        upset.append(("java", "-", "-", "calls_per_s_Nt", share))
        print(f"DISTURBED\tjava\tevery door\tcalls_per_s_Nt over calls_per_s_1t\tthe record's is {share:.2f}x this "
              f"take's (the median door; the line: {lines[('java-share', 'calls_per_s_Nt')]}x): other work had the "
              "machine throughout")
    if lines is not None and not any(side in ("java", "rust") for side, _ in lines):
        # no silent pass: a layer whose screen is not measured gives no verdict
        print(f"{checked} numbers held to the record ({os.path.basename(record_path)}; allocator {ALLOCATOR}), "
              f"{len(red)} red; NO VERDICT: {os.path.basename(ALLOWANCE)} holds no screen line (class `screen`)")
        return 2
    print(f"{checked} numbers held to the record ({os.path.basename(record_path)}; allocator {ALLOCATOR}), {len(red)} red "
          "(worse by more than 10% plus the row's allowance, or not measured)"
          + (f"; NO VERDICT: the take was disturbed ({len(upset)} numbers too far apart between rounds): "
             "run it again on a quiet machine" if upset else ""))
    if not checked:
        print(f"no record to hold a fresh run to: {record_path} holds no number yet (`bench.py record` writes it)")
        return 1
    return 2 if upset else 1 if red else 0


def read_allowance(path):
    """regress-allowance.tsv: (class, door, metric) -> the fraction a clean run was measured to move past a clean
    record, added to the 10%."""
    out = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            if line.strip() and not line.startswith("#"):
                klass, door, metric, allowance = line.rstrip("\n").split("\t")[:4]
                out[(klass, door, metric)] = float(allowance)
    return out


def regress_check(record_path, rounds, allowance):
    """The 10% rule. A row is red when the fresh number is worse than the record's by more than 10% plus the row's
    measured allowance (regress-allowance.tsv; a ratio or memory-peak row with no allowance is red, and so is a row of
    the record the fresh run did not measure):
    pass     each class and door's pass_min_ns (its fastest pass) over the same run's calibration_min_ns (the
             yardstick is measured on the machine the test runs on; minima, a busy machine only ever adds time);
             SQL generation's yardstick is the run's calibration_ns (YARDSTICK), on both sides;
    alloc    alloc_bytes_per_call, which is exact; no allowance;
    ratio    p50/p95/p99_ns and calls_per_s_1t/_Nt: Rust's cost against JAVA'S IN THE SAME RUN (rust/java of a
             latency, java/rust of a throughput), the best of the run's rounds, against the record's same ratio
             (SQL generation: a latency row reads no round the screen's `java-round` line calls Java-slow);
    peak     peak_rss_bytes of the Rust side, against the record's."""
    record = {}
    with open(record_path, encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            klass, door, metric, java, rust = line.rstrip("\n").split("\t")[:5]
            if rust:
                record[(klass, door, metric)] = (float(java) if java else None, float(rust))
    fresh = {k: (min(v.values()) if k[3].endswith("_min_ns") else statistics.median(v.values())) for k, v in rounds.items()}
    red, checked = [], 0
    calib_then = record.get(("-", "-", YARDSTICK), (None, None))[1]
    calib_now = fresh.get(("rust", "-", "-", YARDSTICK))
    java_round = allowance.get(("screen", "java-round", "p50_ns")) if LAYER == "sql" else None
    for (klass, door, metric), (java_then, then) in sorted(record.items()):
        if klass in UNGATED:
            continue
        now = fresh.get(("rust", klass, door, metric))
        allowed, shown, missing = 0.0, "", None
        if metric == "pass_min_ns" and calib_then:
            kind = "pass"
            worse = (now / calib_now) / (then / calib_then) if now and calib_now else None
        elif metric == "alloc_bytes_per_call":
            kind, worse = "alloc", (now / then if now is not None else None)
        elif metric in PERCENTILES or metric in THROUGHPUTS:
            kind = "ratio"
            if not java_then:
                continue
            q = fresh_cost(rounds, klass, door, metric, java_round)
            worse = q / cost(metric, java_then, then) if q is not None else None
            shown = "" if q is None else f"\tcost against java: record {cost(metric, java_then, then):.4f}, now {q:.4f}"
            unread = java_slow_rounds(rounds, klass, door, java_round) if metric in PERCENTILES else ()
            if unread and q is not None:
                shown += f" (Java-slow rounds not read: {', '.join(str(int(r) + 1) for r in sorted(unread))})"
            missing = allowance.get((klass, door, metric))
        elif metric == "peak_rss_bytes":
            kind, worse = "peak", (now / then if now is not None else None)
            missing = allowance.get((klass, door, metric))
        else:
            continue
        if kind in ("ratio", "peak"):
            allowed = missing if missing is not None else 0.0
        checked += 1
        line = f"{kind}\t{klass}\t{door}\t{metric}\trecord {then:.10g}\tnow " + ("-" if now is None else f"{now:.10g}")
        if worse is None:
            verdict, line = "RED   ", line + "\tNOT MEASURED by this run (both sides are needed)"
        elif kind in ("ratio", "peak") and missing is None:
            verdict, line = "RED   ", line + f"\t{worse:.3f}x\tNO ALLOWANCE for the row in {os.path.basename(ALLOWANCE)}"
        else:
            verdict = "RED   " if worse > 1.10 + allowed else "green "
            line += f"\t{worse:.3f}x (line {1.10 + allowed:.3f}x)" + shown
        print(verdict + line)
        if verdict.startswith("RED"):
            red.append(line)
    return red, checked


# ---- SQL generation's reference rule (BENCH_REGRESS_RULE=reference) ------------------------------------------------
# A take's Rust numbers against a REFERENCE: the medians of five or more finished takes on this machine. No yardstick
# and no Java in a row's number (a row moves only when Rust moved); Java and the calibration are the SCREEN, which says
# whether the machine was the reference's machine. The constants are the rule: no allowance file is read.
REF_ROUNDS = 3
# the rows whose number is the median over the take's rounds, and those a take holds once
REF_ROUND = ("pass_min_ns", "p50_ns", "p95_ns", "p99_ns", "calls_per_s_1t", "calls_per_s_Nt")
REF_ONCE = ("alloc_bytes_per_call", "peak_rss_bytes")
REF_TAILS = ("p95_ns", "p99_ns")
# a row is red when it is worse than the reference's by more than its line
REF_LINE = {"pass_min_ns": 1.10, "p50_ns": 1.10, "calls_per_s_1t": 1.10, "alloc_bytes_per_call": 1.10,
            "peak_rss_bytes": 1.10, "p95_ns": 1.20, "p99_ns": 1.20, "calls_per_s_Nt": 1.20}
REF_KIND = {"pass_min_ns": "pass", "alloc_bytes_per_call": "alloc", "peak_rss_bytes": "peak", "p50_ns": "latency",
            "p95_ns": "latency", "p99_ns": "latency", "calls_per_s_1t": "throughput", "calls_per_s_Nt": "throughput"}
# a reference: at least this many takes; a tail row whose rounds (all of the takes') reach over this far past their
# median is UNHELD (printed, never red); more unheld rows than this and no reference is written
REF_MIN_TAKES = 5
REF_TAIL_SPREAD = 0.10
REF_MAX_UNHELD = 24
# the screen: the take's calibration, and the median over the doors of Java's number, each over the reference's, must
# be within the line either way
REF_CALIBRATION = 1.05
REF_JAVA = {"calls_per_s_1t": 1.05, "p50_ns": 1.05, "calls_per_s_Nt": 1.10}
# a `regress` measures nothing until the 1-minute load is under SETTLE_LOAD; it polls every SETTLE_POLL_S seconds and
# gives up (no verdict) after SETTLE_S
SETTLE_LOAD, SETTLE_S, SETTLE_POLL_S = 5.0, 600, 10


class Refused(Exception):
    """No reference is written: what the takes lack."""


JAVA_IDENTITY_NOTE = "java identity sha256 "


def java_identity(jars, java, sources):
    """THE JAVA SIDE'S IDENTITY of a take: the sha256 of these lines -- for every jar on the Java side's class path
    (main's runtime jars, the third parties' with them), sorted by file name, `<sha256 of its bytes>  <file name>`;
    `jdk <sha256 of the JDK's release file>` (the file beside its bin/, or the `java` path's text where there is
    none); for each harness source compiled into the Java side (`sources`), `<sha256>  <file name>`; `jvm <the JVM's
    flags>`. Paths are not hashed: two worktrees with the same Java give the same identity."""
    def sha(path):
        return hashlib.sha256(open(path, "rb").read()).hexdigest()
    lines = [f"{sha(jar)}  {os.path.basename(jar)}" for jar in sorted(jars, key=os.path.basename)]
    release = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(java))), "release")
    lines.append("jdk " + (sha(release) if os.path.isfile(release) else java))
    lines += [f"{sha(source)}  {os.path.basename(source)}" for source in sources]
    lines.append("jvm " + " ".join(JVM))
    return hashlib.sha256(("\n".join(lines) + "\n").encode()).hexdigest()


def take_java_identity(raw):
    """The Java identity a take noted in the head.txt beside its raw.tsv, or None (not recorded)."""
    try:
        with open(os.path.join(os.path.dirname(os.path.abspath(raw)), "head.txt"), encoding="utf-8") as f:
            return next((l[len(JAVA_IDENTITY_NOTE):].split()[0] for l in f if l.startswith(JAVA_IDENTITY_NOTE)), None)
    except OSError:
        return None


def newest_reference():
    """The reference a take is held to: the newest dated one (reference-<time>.tsv), or None."""
    dated = sorted(f for f in (os.listdir(RECORDS) if os.path.isdir(RECORDS) else [])
                   if re.fullmatch(r"reference-\d{8}-\d{4}\.tsv", f))
    return os.path.join(RECORDS, dated[-1]) if dated else None


def reference_path():
    return os.environ.get("BENCH_REFERENCE") or newest_reference()


def reference_order(key):
    return (CLASSES.index(key[0]), key[1], key[2])


def reference_stat(rounds, klass, door, metric, side="rust"):
    """THE STATISTIC, of a reference's takes and of a judged take alike: the median over the take's rounds of the raw
    number (three rounds; fewer is not measured: None); a number a take holds once (REF_ONCE), as it holds it."""
    by = rounds.get((side, klass, door, metric), {})
    if metric in REF_ONCE:
        return statistics.median(by.values()) if by else None
    return statistics.median(by.values()) if len(by) >= REF_ROUNDS else None


def reference_worse(metric, now, ref):
    """How many times worse than the reference: a throughput is worse when lower."""
    return ref / now if metric in THROUGHPUTS else now / ref


def reference_screen(java, calibration, rounds):
    """The screen's four figures of a take: [(name, the take's over the reference's or None, the line)]. The
    calibration: the median of the take's `calibration_ns` steps. Java's: per metric of REF_JAVA, the MEDIAN OVER THE
    DOORS of Java's median round in the take over the reference's; a door whose Java side the take did not measure
    leaves the figure None. `java`: (class, door, metric) -> the reference's, or None: the calibration alone (main's
    Java is not the reference's); `calibration`: the reference's."""
    steps = rounds.get(("rust", "-", "-", "calibration_ns"), {})
    out = [("calibration_ns", statistics.median(steps.values()) / calibration if steps and calibration else None,
            REF_CALIBRATION)]
    for metric, line in (REF_JAVA.items() if java is not None else ()):
        over = []
        for (klass, door, m), then in java.items():
            if m == metric:
                now = reference_stat(rounds, klass, door, metric, side="java")
                over.append(now / then if now and then else None)
        out.append((f"java {metric}", statistics.median(over) if over and None not in over else None, line))
    return out


def reference_tripped(figure):
    _, over, line = figure
    return over is None or not 1 / line <= over <= line


def reference_of(takes):
    """The reference of K takes ([(name, rounds)]): (rows, java, calibration), or Refused. rows: (class, door, metric)
    -> {ref: the median over the takes of the statistic, spread: a tail row's (max over the takes' rounds) / (their
    median) - 1, held, stats: each take's statistic}; java: the control values, per door Java's median round of
    REF_JAVA's metrics (the median over the takes); calibration: the median over the takes of each take's median
    `calibration_ns` step."""
    if len(takes) < REF_MIN_TAKES:
        raise Refused(f"a reference is built from {REF_MIN_TAKES} takes or more: {len(takes)} named")
    planted = [name for name, rounds in takes if any(k[3] == "plant_fraction" for k in rounds)]
    if planted:
        raise Refused("a planted take (SQL_BENCH_PLANT) is no reference take: " + ", ".join(planted))
    keys = sorted({k[1:] for _, rounds in takes for k in rounds
                   if k[0] == "rust" and k[1] in CLASSES and k[3] in REF_ROUND + REF_ONCE}, key=reference_order)
    if not keys:
        raise Refused("the takes hold no gated row")

    def every(side, key):
        """Each take's statistic of a row; a take that did not measure it refuses the reference."""
        stats = [reference_stat(rounds, *key, side=side) for _, rounds in takes]
        lacking = [name for (name, _), stat in zip(takes, stats) if stat is None or stat <= 0]
        if lacking:
            raise Refused(f"{side} {' '.join(key)} is not measured ({REF_ROUNDS} rounds) by: {', '.join(lacking)}")
        return stats

    rows = {}
    for key in keys:
        stats = every("rust", key)
        spread = None
        if key[2] in REF_TAILS:
            of_rounds = [v for _, rounds in takes for v in rounds[("rust",) + key].values()]
            spread = max(of_rounds) / statistics.median(of_rounds) - 1
        rows[key] = {"ref": statistics.median(stats), "spread": spread, "stats": stats,
                     "held": spread is None or not spread > REF_TAIL_SPREAD}
    unheld = [key for key in keys if not rows[key]["held"]]
    if len(unheld) > REF_MAX_UNHELD:
        raise Refused(f"{len(unheld)} tail rows are unheld (their rounds over {REF_TAIL_SPREAD} past their median); "
                      f"at most {REF_MAX_UNHELD}: these takes are no reference")
    java = {}
    for klass, door in sorted({key[:2] for key in keys if key[2] == "p50_ns"}, key=lambda d: (CLASSES.index(d[0]), d[1])):
        for metric in REF_JAVA:
            stats = every("java", (klass, door, metric))
            java[(klass, door, metric)] = {"ref": statistics.median(stats), "stats": stats}
    steps = [rounds.get(("rust", "-", "-", "calibration_ns"), {}) for _, rounds in takes]
    if not all(steps):
        raise Refused("calibration_ns is not measured by: " + ", ".join(n for (n, _), c in zip(takes, steps) if not c))
    calibration = {"stats": [statistics.median(c.values()) for c in steps]}
    calibration["ref"] = statistics.median(calibration["stats"])
    # a take of the set that the screen would leave out, against the set's own medians, is no reference take
    for name, rounds in takes:
        tripped = [f for f in reference_screen({k: v["ref"] for k, v in java.items()}, calibration["ref"], rounds)
                   if reference_tripped(f)]
        if tripped:
            raise Refused(f"the take {name} trips the screen against the set's own medians: "
                          + "; ".join(f"{n} {'not measured' if q is None else f'{q:.3f}x'} (the line {line}x)"
                                      for n, q, line in tripped))
    return rows, java, calibration


def write_reference(raws, out=None):
    """`bench.py sql reference RAW...`: the reference of the takes, written beside the records (or to
    BENCH_REFERENCE_OUT, or `out`) and never over a file. Returns (path, a summary line); Refused when the takes are none."""
    takes = [(raw, load_rounds(raw)) for raw in raws]
    identities = [take_java_identity(raw) for raw in raws]
    if len(set(identities)) > 1:
        raise Refused("the takes' Java sides differ (java identity): "
                      + "; ".join(f"{raw} {i[:12] if i else 'not recorded'}" for raw, i in zip(raws, identities)))
    rows, java, calibration = reference_of(takes)
    out = out or os.environ.get("BENCH_REFERENCE_OUT") or os.path.join(RECORDS, f"reference-{datetime.datetime.now():%Y%m%d-%H%M}.tsv")
    unheld = [key for key in rows if not rows[key]["held"]]
    by_metric = ", ".join(f"{m} {sum(1 for k in rows if k[2] == m)}" for m in REF_ROUND + REF_ONCE)
    try:
        head = sh(["git", "-C", ROOT, "rev-parse", "HEAD"]).strip()
    except (subprocess.CalledProcessError, FileNotFoundError):
        head = "unknown"
    lines = [f"# SQL generation: the reference of the 10% test (bench.py sql reference), built "
             f"{datetime.datetime.now():%F %T} from {len(takes)} takes; git HEAD {head}",
             f"# the rule's constants: rounds {REF_ROUNDS}; lines {REF_LINE}; a tail row ({', '.join(REF_TAILS)}) is unheld "
             f"over a spread of {REF_TAIL_SPREAD}, at most {REF_MAX_UNHELD}; the screen: calibration within "
             f"{REF_CALIBRATION}x, java {REF_JAVA}",
             f"# java identity: {identities[0] if identities and identities[0] else 'not recorded'}"]
    for i, raw in enumerate(raws):
        start, binary = "no head.txt beside it", "not recorded by the take"
        try:
            noted = open(os.path.join(os.path.dirname(os.path.abspath(raw)), "head.txt"), encoding="utf-8").read().splitlines()
            start = noted[0] if noted else start
            binary = next((l.split()[3] for l in noted if l.startswith("rust binary sha1 ")), binary)
        except OSError:
            pass
        lines.append(f"# take {i + 1}: {os.path.abspath(raw)}; sha256 {hashlib.sha256(open(raw, 'rb').read()).hexdigest()}; "
                     f"{start}; rust binary sha1: {binary}")
    lines += [f"# rows: {len(rows)} ({by_metric}); held {len(rows) - len(unheld)}, unheld {len(unheld)}",
              "# ref: the median over the takes of each take's statistic (the median over its rounds of the raw number); "
              "spread: a tail row's (max over the takes' rounds) / (their median) - 1",
              "# kind\tclass\tdoor\tmetric\tstate\tline\tref\tspread\t" + "\t".join(f"take {i + 1}" for i in range(len(takes)))]
    for (klass, door, metric), row in rows.items():
        lines.append("\t".join([REF_KIND[metric], klass, door, metric, "held" if row["held"] else "unheld",
                                repr(REF_LINE[metric]), repr(row["ref"]), "" if row["spread"] is None else repr(row["spread"])]
                               + [repr(v) for v in row["stats"]]))
    lines.append("# the control values: Java's median round per door (the median over the takes), and the calibration")
    for (klass, door, metric), row in java.items():
        lines.append("\t".join(["java", klass, door, metric, "control", repr(REF_JAVA[metric]), repr(row["ref"]), ""]
                               + [repr(v) for v in row["stats"]]))
    lines.append("\t".join(["calibration", "-", "-", "calibration_ns", "control", repr(REF_CALIBRATION),
                            repr(calibration["ref"]), ""] + [repr(v) for v in calibration["stats"]]))
    try:
        with open(out, "x", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
    except FileExistsError:
        raise Refused(f"{out} exists: a reference is never overwritten") from None
    return out, (f"reference of {len(takes)} takes: {len(rows)} rows ({by_metric}); held {len(rows) - len(unheld)}, "
                 f"unheld {len(unheld)}" + "".join(f"\n   unheld\t{' '.join(key)}\tspread {rows[key]['spread']:.3f}" for key in unheld))


def read_reference(path):
    """A reference file: (rows, java, calibration, identity). rows: (class, door, metric) -> (held, ref, spread);
    java: (class, door, metric) -> the control value; calibration: the control value; identity: the Java identity
    of its takes, or None (not recorded)."""
    rows, java, calibration, identity = {}, {}, None, None
    with open(path, encoding="utf-8") as f:
        for line in f:
            if line.startswith("# java identity: "):
                identity = line[len("# java identity: "):].strip()
                identity = None if identity == "not recorded" else identity
            if line.startswith("#") or not line.strip():
                continue
            kind, klass, door, metric, state, _, ref, spread = line.rstrip("\n").split("\t")[:8]
            if kind == "java":
                java[(klass, door, metric)] = float(ref)
            elif kind == "calibration":
                calibration = float(ref)
            else:
                rows[(klass, door, metric)] = (state == "held", float(ref), float(spread) if spread else None)
    return rows, java, calibration, identity


def reference_held(path, rounds, identity=None):
    """The reference rule over a take: prints every row and the screen, and returns the exit code -- 0 green, 1 red
    (a held row worse than the reference's by more than its line, or not measured), 2 no verdict (no reference, or
    the screen: the machine was not the reference's). `identity`: the take's Java identity (`take_java_identity`);
    where it and the reference's are both recorded and DIFFER, main's Java is not the reference's and Java's figures
    are no control: the screen is the calibration alone. Where either is not recorded the Java control is applied."""
    if not path or not os.path.isfile(path):
        print(f"NO VERDICT: no reference ({path or 'no reference-<time>.tsv in ' + RECORDS}): `bench.py sql reference "
              f"RAW...` builds one from {REF_MIN_TAKES} or more takes")
        return 2
    rows, java, calibration, reference_identity = read_reference(path)
    java_differs = bool(identity and reference_identity and identity != reference_identity)
    red, held_rows, unheld = [], 0, 0
    for key in sorted(rows, key=reference_order):
        klass, door, metric = key
        is_held, ref, spread = rows[key]
        now = reference_stat(rounds, klass, door, metric)
        worse = reference_worse(metric, now, ref) if now is not None and now > 0 else None
        line = f"{REF_KIND[metric]}\t{klass}\t{door}\t{metric}\treference {ref:.10g}\tnow " + ("-" if now is None else f"{now:.10g}")
        if not is_held:
            unheld += 1
            print("unheld " + line + ("\tnot measured" if worse is None else f"\t{worse:.3f}x")
                  + f"\tnot held, never red: the reference's rounds spread {spread:.3f} (over {REF_TAIL_SPREAD})")
            continue
        held_rows += 1
        if worse is None:
            verdict, line = "RED   ", line + f"\tNOT MEASURED by this take ({REF_ROUNDS} rounds are needed)"
        else:
            verdict = "RED   " if worse > REF_LINE[metric] else "green "
            line += f"\t{worse:.3f}x (line {REF_LINE[metric]:.3f}x)"
        print(verdict + line)
        if verdict.startswith("RED"):
            red.append(line)
    # a planted take (the bench's SQL_BENCH_PLANT) says so: reported, never gated
    for (side, klass, door, metric), by in sorted(rounds.items()):
        if metric == "plant_fraction":
            got = {m: statistics.median(rounds[(side, klass, door, m)].values())
                   for m in ("plant_achieved_latency", "plant_achieved_pass", "plant_achieved_1t", "plant_achieved_Nt")
                   if (side, klass, door, m) in rounds}
            print(f"PLANTED\t{side}\t{klass}\t{door}\tfraction {statistics.median(by.values()):g}; achieved "
                  + ", ".join(f"{m[len('plant_achieved_'):]} {v:.4f}" for m, v in got.items()))
    upset = []
    if java_differs:
        print(f"Java control not applicable: main's Java differs from the reference's (java identity {identity[:12]}, "
              f"the reference's {reference_identity[:12]}): the verdict rests on the calibration and the rows")
    elif not (identity and reference_identity):
        print("Java control applied: the java identity is not recorded by "
              + " and ".join(n for n, i in (("the take", identity), ("the reference", reference_identity)) if not i))
    for figure in reference_screen(None if java_differs else java, calibration, rounds):
        name, over, line = figure
        if reference_tripped(figure):
            upset.append(name)
            print(f"DISTURBED\t{name}\t" + ("NOT MEASURED by this take" if over is None else f"{over:.3f}x the reference's")
                  + f" (the line: within {line}x either way): the machine is not the reference's")
        else:
            print(f"screen\t{name}\t{over:.3f}x the reference's (the line: within {line}x either way)")
    print(f"{held_rows} numbers held to the reference ({os.path.basename(path)}; allocator {ALLOCATOR}), {unheld} unheld, "
          f"{len(red)} red (worse than the reference's by more than the row's line, or not measured)"
          + (f"; NO VERDICT: the take was disturbed ({', '.join(upset)}): run it again on a quiet machine" if upset else ""))
    if not held_rows:
        print(f"NO VERDICT: {path} holds no row")
        return 2
    return 2 if upset else 1 if red else 0


def settle(load=lambda: os.getloadavg()[0], sleep=time.sleep, say=log):
    """Waits until the 1-minute load is under SETTLE_LOAD: a poll every SETTLE_POLL_S seconds, each logged, for at
    most SETTLE_S. Returns (settled, the last load read, the seconds waited). `load`, `sleep`, `say`: the selftest's."""
    waited = 0
    while True:
        now = load()
        say(f"settle: 1-minute load {now:.2f} after {waited} s (under {SETTLE_LOAD} wanted; at most {SETTLE_S} s)")
        if now < SETTLE_LOAD:
            return True, now, waited
        if waited >= SETTLE_S:
            return False, now, waited
        sleep(SETTLE_POLL_S)
        waited += SETTLE_POLL_S


def selftest():
    """Each kind of row held to a doctored run: just over its line is red, just under it green; on a machine half as
    fast nothing moves; a row with no allowance, or that the run did not measure, is red."""
    import tempfile
    with tempfile.NamedTemporaryFile("w", suffix=".tsv", delete=False) as f:
        f.write(f"# test\n-\t-\t{YARDSTICK}\t\t100\t\treported\t\n")
        f.write("small\tspec\tpass_min_ns\t900\t500\t0.5\treported\t\n")
        f.write("small\tspec\talloc_bytes_per_call\t9000\t2000\t0.2\trust wins\t\n")
        f.write("small\tspec\tp99_ns\t3000\t2000\t0.6667\trust wins\t\n")
        f.write("small\tspec\tcalls_per_s_Nt\t1000000\t4000000\t4\trust wins\t\n")
        f.write("small\tall\tpeak_rss_bytes\t900000000\t4000000\t0.004\trust wins\t\n")
    allowance = {("small", "spec", "p99_ns"): 0.05, ("small", "spec", "calls_per_s_Nt"): 0.03,
                 ("small", "all", "peak_rss_bytes"): 0.02}

    def run(speed=1.0, pass_=1.0, alloc=1.0, p99=(1.0, 1.0, 1.0), nt=(1.0, 1.0, 1.0), rss=1.0, drop=None):
        """A fresh run: the record's numbers on a machine `speed` times slower, each Rust number worse by its factor
        (p99 and nt: one factor a round)."""
        rounds = {("rust", "-", "-", YARDSTICK): {"0.small": 100 * speed},
                  ("rust", "small", "spec", "pass_min_ns"): {"0": 500 * speed * pass_},
                  ("rust", "small", "spec", "alloc_bytes_per_call"): {"0": 2000 * alloc},
                  ("rust", "small", "all", "peak_rss_bytes"): {"0": 4000000 * rss},
                  ("java", "small", "spec", "p99_ns"): {str(r): 3000 * speed for r in range(3)},
                  ("rust", "small", "spec", "p99_ns"): {str(r): 2000 * speed * p99[r] for r in range(3)},
                  ("java", "small", "spec", "calls_per_s_Nt"): {str(r): 1000000 / speed for r in range(3)},
                  ("rust", "small", "spec", "calls_per_s_Nt"): {str(r): 4000000 / speed / nt[r] for r in range(3)}}
        for key in drop or ():
            del rounds[key]
        return rounds

    fails = []
    cases = (
        ("the record again", run(), allowance, 0),
        ("a machine half as fast", run(speed=2.0), allowance, 0),
        ("pass 9% worse", run(pass_=1.09), allowance, 0), ("pass 11% worse", run(pass_=1.11), allowance, 1),
        ("pass 11% worse on the slower machine", run(speed=2.0, pass_=1.11), allowance, 1),
        ("alloc 9% worse", run(alloc=1.09), allowance, 0), ("alloc 11% worse", run(alloc=1.11), allowance, 1),
        ("p99 14% worse every round (line 10% + 5%)", run(p99=(1.14, 1.14, 1.14)), allowance, 0),
        ("p99 16% worse every round", run(p99=(1.16, 1.16, 1.16)), allowance, 1),
        ("p99 16% worse on the slower machine", run(speed=2.0, p99=(1.16, 1.16, 1.16)), allowance, 1),
        ("p99 40% worse in two rounds, the record's in one (noise)", run(p99=(1.4, 1.0, 1.4)), allowance, 0),
        ("12-thread calls 12% fewer for the time every round (line 10% + 3%)", run(nt=(1.12, 1.12, 1.12)), allowance, 0),
        ("12-thread calls 14% worse every round", run(nt=(1.14, 1.14, 1.14)), allowance, 1),
        ("peak RSS 11% worse (line 10% + 2%)", run(rss=1.11), allowance, 0), ("peak RSS 13% worse", run(rss=1.13), allowance, 1),
        ("a ratio row with no allowance", run(), {k: v for k, v in allowance.items() if k[2] != "p99_ns"}, 1),
        ("Java's side not measured", run(drop=[("java", "small", "spec", "p99_ns")]), allowance, 1),
        ("everything 20% worse", run(pass_=1.2, alloc=1.2, p99=(1.2, 1.2, 1.2), nt=(1.2, 1.2, 1.2), rss=1.2), allowance, 5),
    )
    # the screen: Java held up in one round would hide a Rust p50 60% worse in every round; the take gives no verdict
    upset = run()
    upset[("java", "small", "spec", "p50_ns")] = {"0": 3000.0, "1": 1000.0, "2": 1000.0}
    upset[("rust", "small", "spec", "p50_ns")] = {"0": 320.0, "1": 320.0, "2": 320.0}
    calm = dict(upset)
    calm[("java", "small", "spec", "p50_ns")] = {"0": 1100.0, "1": 1000.0, "2": 1000.0}
    slow = dict(calm)
    slow[("java", "small", "spec", "calls_per_s_Nt")] = {"0": 400000.0, "1": 1000000.0, "2": 1000000.0}
    wavy = dict(calm)
    wavy[("java", "small", "spec", "calls_per_s_Nt")] = {"0": 650000.0, "1": 1000000.0, "2": 1000000.0}
    for name, rounds, want in (("Java held up threefold in one round: the take is disturbed", upset, 1),
                               ("Java's rounds 10% apart: not disturbed", calm, 0),
                               ("Java's 12-thread calls 2.5x apart between rounds: disturbed", slow, 1),
                               ("Java's 12-thread calls 1.54x apart between rounds: not disturbed", wavy, 0)):
        ok = len(disturbed(rounds)) == want
        print(f"{'ok  ' if ok else 'FAIL'} {name}: {len(disturbed(rounds))} flagged, wanted {want}")
        if not ok:
            fails.append(name)
    for name, rounds, allow, want_red in cases:
        red, checked = regress_check(f.name, rounds, allow)
        ok = len(red) == want_red and checked == 5
        print(f"{'ok  ' if ok else 'FAIL'} {name}: {len(red)} red of {checked}, wanted {want_red}")
        if not ok:
            fails.append(name)
    os.unlink(f.name)
    extra = sql_selftest(run, allowance, fails) if LAYER == "sql" else 0
    if REGRESS_RULE == "reference":
        extra += reference_selftest(fails)
    print(f"selftest: {len(cases) + 4 + extra - len(fails)} of {len(cases) + 4 + extra} cases hold")
    sys.exit(1 if fails else 0)


def sql_selftest(run, allowance, fails):
    """SQL generation's own branches of the rule: the yardstick (the steps' median, not the run's fastest run), the
    screen's lines read from the allowance file, a Java-slow round not read by a latency row. Returns the case count."""
    import contextlib
    import io
    import tempfile
    with tempfile.NamedTemporaryFile("w", suffix=".tsv", delete=False) as f:
        f.write("# test\n-\t-\tcalibration_min_ns\t\t90\t\treported\t\n-\t-\tcalibration_ns\t\t100\t\treported\t\n")
        f.write("small\tspec\tpass_min_ns\t900\t500\t0.5\treported\t\n")
        f.write("small\tspec\tp50_ns\t1000\t320\t0.32\trust wins\t\n")
        f.write("small\tspec\tp99_ns\t3000\t2000\t0.6667\trust wins\t\n")
        f.write("small\tspec\tcalls_per_s_1t\t250000\t1000000\t4\trust wins\t\n")
        f.write("small\tspec\tcalls_per_s_Nt\t1000000\t4000000\t4\trust wins\t\n")
    screen = {("screen", "rust", "p50_ns"): 1.25, ("screen", "java", "calls_per_s_Nt"): 1.5,
              ("screen", "java-round", "p50_ns"): 1.2, ("screen", "java-share", "calls_per_s_Nt"): 1.25}
    allow = {**allowance, **screen, ("small", "spec", "p50_ns"): 0.0, ("small", "spec", "calls_per_s_1t"): 0.0}

    def take(steps=(100, 100, 100), fastest=90, pass_=1.0, java_p50=(1000, 1000, 1000), rust_p50=(320, 320, 320),
             p99=(1.0, 1.0, 1.0), java_nt=1.0, rust_nt=1.0, one=1.0):
        """`java_nt`, `rust_nt`: how many times fewer 12-thread calls a side makes in every round; `one`: one-thread."""
        rounds = run(p99=p99)
        for r in range(3):
            rounds[("java", "small", "spec", "calls_per_s_Nt")][str(r)] = 1000000 / java_nt
            rounds[("rust", "small", "spec", "calls_per_s_Nt")][str(r)] = 4000000 / rust_nt
        rounds[("java", "small", "spec", "calls_per_s_1t")] = {str(r): 250000 / one for r in range(3)}
        rounds[("rust", "small", "spec", "calls_per_s_1t")] = {str(r): 1000000 / one for r in range(3)}
        del rounds[("rust", "-", "-", YARDSTICK)]
        rounds[("rust", "-", "-", "calibration_ns")] = {f"{i}.small": v for i, v in enumerate(steps)}
        rounds[("rust", "-", "-", "calibration_min_ns")] = {"0.small": fastest, "1.small": 95, "2.small": 95}
        rounds[("rust", "small", "spec", "pass_min_ns")] = {"0": 500 * pass_}
        rounds[("java", "small", "spec", "p50_ns")] = {str(r): float(v) for r, v in enumerate(java_p50)}
        rounds[("rust", "small", "spec", "p50_ns")] = {str(r): float(v) for r, v in enumerate(rust_p50)}
        return rounds

    slow = (1800, 1000, 1000)
    cases = (
        ("the record again", take(), allow, 0, 0, 0),
        ("the run's fastest yardstick run 13% faster than the record's (one fast first step): no pass row moves",
         take(fastest=78), allow, 0, 0, 0),
        ("one yardstick step 30% slow: the steps' median holds", take(steps=(100, 130, 100)), allow, 0, 0, 0),
        ("pass 11% worse over the steps' median", take(pass_=1.11), allow, 1, 0, 0),
        ("Java's p50 1.8x in one round (its compiler not done), Rust the record's: a verdict, green",
         take(java_p50=slow), allow, 0, 0, 0),
        ("that round, and Rust's p50 60% worse in every round: red (the round is not read)",
         take(java_p50=slow, rust_p50=(512, 512, 512)), allow, 1, 0, 0),
        ("that round, and Rust's p99 16% worse in the other two: red (the door's latency rows read none of it)",
         take(java_p50=slow, p99=(1.0, 1.16, 1.16)), allow, 1, 0, 0),
        ("no java-round line: that p99 is read from the Java-slow round's own pair, as the parser's rule",
         take(java_p50=slow, p99=(1.0, 1.16, 1.16)), {k: v for k, v in allow.items() if k[1] != "java-round"}, 0, 0, 0),
        ("Java's p50 rounds 1.15x apart, Rust's 15% worse: every round read, the best is the record's", take(java_p50=(1150, 1000, 1000), rust_p50=(368, 368, 368)),
         allow, 0, 0, 0),
        ("Rust's p50 rounds 1.3x apart (the line 1.25): no verdict", take(rust_p50=(416, 320, 320)), allow, 0, 1, 2),
        ("a side and metric with no line (Rust's 12-thread calls 3x apart) is not screened",
         {**take(), ("rust", "small", "spec", "calls_per_s_Nt"): {"0": 4e6, "1": 4e6 / 3, "2": 4e6}}, allow, 0, 0, 0),
        ("a file with no screen line: no verdict", take(), {k: v for k, v in allow.items() if k[0] != "screen"}, 0, 0, 2),
        ("other work throughout (Java's 12-thread calls 1.9x fewer, Rust's 1.7x, in every round; no row red, the "
         "throughput row flattered): no verdict by the java-share line", take(java_nt=1.9, rust_nt=1.7), allow, 0, 0, 2),
        ("a machine half as fast at every throughput: Java's share is the record's, a verdict",
         take(java_nt=2.0, rust_nt=2.0, one=2.0), allow, 0, 0, 0),
        ("Java's share 1.2x under the record's (the line 1.25): a verdict", take(java_nt=1.2, rust_nt=1.2), allow, 0, 0, 0),
    )
    for name, rounds, file_, want_red, want_upset, want_exit in cases:
        with contextlib.redirect_stdout(io.StringIO()):
            red, checked = regress_check(f.name, rounds, file_)
            upset = disturbed(rounds, screen_lines(file_))
            code = held(f.name, rounds, file_)
        ok = (len(red), len(upset), code) == (want_red, want_upset, want_exit or (1 if want_red else 0)) and checked == 5
        print(f"{'ok  ' if ok else 'FAIL'} sql: {name}: {len(red)} red of {checked}, {len(upset)} flagged, exit {code}")
        if not ok:
            fails.append(name)
    os.unlink(f.name)
    return len(cases)


def reference_selftest(fails):
    """SQL generation's reference rule held to doctored takes, through the real writer and reader (files in a
    temporary directory): the statistic (a median over three rounds: one round far off moves nothing), each line
    (1.10, 1.20) from both sides, an unheld tail, the screen (the calibration; Java's median over the doors), what a
    reference refuses, and the settle. Returns the case count."""
    import contextlib
    import io
    import shutil
    import tempfile
    tmp = tempfile.mkdtemp(prefix="bench-reference-selftest-")
    rust = {"pass_min_ns": 50000.0, "p50_ns": 1000.0, "p95_ns": 2000.0, "p99_ns": 3000.0,
            "calls_per_s_1t": 800000.0, "calls_per_s_Nt": 6000000.0}
    java = {"p50_ns": 3000.0, "calls_per_s_1t": 250000.0, "calls_per_s_Nt": 1500000.0}

    def take(doors=4, slower=1.0, wide=()):
        """A take as `load_rounds` gives it: `doors` doors of the class small (door i's numbers 1% apart from door
        i-1's), every Rust time `slower` times the base (a throughput that much lower); `wide`: (door, metric) whose
        round 0 is 1.3 times the others."""
        rounds = {("rust", "-", "-", "calibration_ns"): {f"{r}.small": 100.0 for r in range(3)}}
        for i in range(doors):
            door = f"D{i}/query.render"
            for metric, v in rust.items():
                v = v * (1 + i / 100) / slower if metric in THROUGHPUTS else v * (1 + i / 100) * slower
                rounds[("rust", "small", door, metric)] = {str(r): v * (1.3 if r == 0 and (i, metric) in wide else 1.0)
                                                           for r in range(3)}
            for metric, v in java.items():
                rounds[("java", "small", door, metric)] = {str(r): v * (1 + i / 100) for r in range(3)}
            rounds[("rust", "small", door, "alloc_bytes_per_call")] = {"0": 2000.0}
            rounds[("rust", "small", f"D{i}/all", "peak_rss_bytes")] = {"0": 4000000.0}
        return rounds

    def with_(rounds, *changes):
        """`rounds` with each change (side, door index or None for every door, metric, factor: one a round or one for
        all; None drops the row; a throughput's factor is how many times WORSE, as a time's)."""
        out = {k: dict(v) for k, v in rounds.items()}
        for side, i, metric, factor in changes:
            for key in [k for k in out if k[0] == side and k[3] == metric and (i is None or k[2].startswith(f"D{i}/"))]:
                if factor is None:
                    del out[key]
                    continue
                for n, r in enumerate(sorted(out[key])):
                    f = factor[n] if isinstance(factor, tuple) else factor
                    out[key][r] = out[key][r] / f if metric in THROUGHPUTS else out[key][r] * f
        return out

    def write(rounds, name, identity=None):
        """A take's raw.tsv; with `identity`, in a directory of its own beside a head.txt noting that Java identity."""
        path = os.path.join(tmp, name + ".raw.tsv")
        if identity is not None:
            os.makedirs(os.path.join(tmp, name))
            path = os.path.join(tmp, name, "raw.tsv")
            with open(os.path.join(tmp, name, "head.txt"), "w", encoding="utf-8") as f:
                f.write(f"a take\n{JAVA_IDENTITY_NOTE}{identity} (2 class path jars)\n")
        with open(path, "w", encoding="utf-8") as f:
            for (side, klass, door, metric), by in rounds.items():
                for r, v in by.items():
                    f.write(f"{side}\t{klass}\t{door}\t{metric}\t{v!r}\t{r}\n")
        return path

    def reference(name, takes, identities=None):
        """The reference file of the takes (each a `rounds`), or the refusal's text. `identities`: each take's noted
        Java identity."""
        try:
            return write_reference([write(t, f"{name}.take{n}", identities[n] if identities else None)
                                    for n, t in enumerate(takes)], out=os.path.join(tmp, name + ".reference.tsv"))[0]
        except Refused as e:
            return f"REFUSED {e}"

    # five takes, each 0.1% from the next (the middle one is `take()`); door 3's p99 has one round of fifteen at 1.3x
    five = [take(slower=1 + (t - 2) / 1000, wide=((3, "p99_ns"),) if t == 0 else ()) for t in range(5)]
    ref = reference("five", five)
    count = [0]

    def case(name, ok, shown):
        count[0] += 1
        print(f"{'ok  ' if ok else 'FAIL'} reference: {name}: {shown}")
        if not ok:
            fails.append("reference: " + name)

    def judged(name, rounds, want_exit, want_red, says=None, held_to=None, identity=None):
        text = io.StringIO()
        with contextlib.redirect_stdout(text):
            code = reference_held(ref if held_to is None else held_to, load_rounds(write(rounds, f"judged{count[0]}")), identity)
        lines = text.getvalue().splitlines()
        red = sum(1 for l in lines if l.startswith("RED"))
        unheld = sum(1 for l in lines if l.startswith("unheld "))
        ok = (code, red) == (want_exit, want_red) and (says is None or any(says in l for l in lines))
        case(name, ok, f"exit {code}, {red} red, {unheld} unheld" + (f", says `{says}`" if says and ok else ""))

    case("five takes make a reference: 32 rows, door 3's p99 unheld", not ref.startswith("REFUSED")
         and sum(1 for held, _, _ in read_reference(ref)[0].values() if not held) == 1
         and len(read_reference(ref)[0]) == 32, os.path.basename(ref) if not ref.startswith("REFUSED") else ref)
    judged("the reference's middle take again", take(), 0, 0)
    # the statistic: a median over three rounds
    for metric in REF_ROUND:
        judged(f"{metric}: one round of three 2x worse", with_(take(), ("rust", 0, metric, (2.0, 1.0, 1.0))), 0, 0)
        judged(f"{metric}: one round of three 2x better", with_(take(), ("rust", 0, metric, (1.0, 0.5, 1.0))), 0, 0)
    judged("p50_ns: two rounds of three 11% worse", with_(take(), ("rust", 0, "p50_ns", (1.11, 1.0, 1.11))), 1, 1)
    # the lines
    for metric in REF_ROUND + REF_ONCE:
        wide = REF_LINE[metric] == 1.20
        judged(f"{metric} (line {REF_LINE[metric]:.2f}): every round 9% worse", with_(take(), ("rust", 0, metric, 1.09)), 0, 0)
        judged(f"{metric} (line {REF_LINE[metric]:.2f}): every round 11% worse", with_(take(), ("rust", 0, metric, 1.11)),
               0 if wide else 1, 0 if wide else 1)
        if wide:
            judged(f"{metric} (line 1.20): every round 19% worse", with_(take(), ("rust", 0, metric, 1.19)), 0, 0)
            judged(f"{metric} (line 1.20): every round 21% worse", with_(take(), ("rust", 0, metric, 1.21)), 1, 1)
    judged("every number of every door 11% better", with_(take(), *[("rust", None, m, 1 / 1.11) for m in REF_ROUND + REF_ONCE]), 0, 0)
    judged("an unheld tail (door 3's p99) 2x in every round: printed, not red", with_(take(), ("rust", 3, "p99_ns", 2.0)),
           0, 0, says="\t2.000x\tnot held, never red")
    judged("that tail not measured: printed, not red", with_(take(), ("rust", 3, "p99_ns", None)), 0, 0, says="\tnot measured\tnot held")
    judged("a held row not measured: red", with_(take(), ("rust", 1, "p50_ns", None)), 1, 1, says="NOT MEASURED by this take")
    two_rounds = with_(take())
    del two_rounds[("rust", "small", "D1/query.render", "calls_per_s_Nt")]["2"]
    judged("a held row with two rounds of three: not measured, red", two_rounds, 1, 1, says="NOT MEASURED by this take")
    # the screen
    every_java = ("p50_ns", "calls_per_s_1t", "calls_per_s_Nt")
    judged("Java alone 2x worse on one door: the doors' median holds, green", with_(take(), *[("java", 0, m, 2.0) for m in every_java]), 0, 0)
    judged("Java alone 2x better on one door: green", with_(take(), *[("java", 0, m, 0.5) for m in every_java]), 0, 0)
    judged("Java's calls_per_s_1t 12% down on every door: no verdict", with_(take(), ("java", None, "calls_per_s_1t", 1 / 0.88)), 2, 0,
           says="DISTURBED\tjava calls_per_s_1t")
    judged("Java's calls_per_s_1t 4% down on every door: a verdict", with_(take(), ("java", None, "calls_per_s_1t", 1 / 0.96)), 0, 0)
    judged("Java's p50_ns 6% up on every door: no verdict", with_(take(), ("java", None, "p50_ns", 1.06)), 2, 0, says="DISTURBED\tjava p50_ns")
    judged("Java's calls_per_s_Nt 12% down on every door (line 1.10): no verdict", with_(take(), ("java", None, "calls_per_s_Nt", 1 / 0.88)),
           2, 0, says="DISTURBED\tjava calls_per_s_Nt")
    judged("Java's calls_per_s_Nt 8% down on every door: a verdict", with_(take(), ("java", None, "calls_per_s_Nt", 1 / 0.92)), 0, 0)
    judged("Java's calls_per_s_Nt 12% UP on every door: no verdict", with_(take(), ("java", None, "calls_per_s_Nt", 0.88)), 2, 0)
    judged("Java's side of one door not measured: no verdict", with_(take(), ("java", 2, "p50_ns", None)), 2, 0, says="NOT MEASURED")
    judged("the calibration 6% slower: no verdict", with_(take(), ("rust", None, "calibration_ns", 1.06)), 2, 0, says="DISTURBED\tcalibration_ns")
    judged("the calibration 6% faster: no verdict", with_(take(), ("rust", None, "calibration_ns", 1 / 1.06)), 2, 0)
    judged("the calibration 4% slower: a verdict", with_(take(), ("rust", None, "calibration_ns", 1.04)), 0, 0)
    judged("the calibration not measured: no verdict", with_(take(), ("rust", None, "calibration_ns", None)), 2, 0)
    judged("a red row in a disturbed take: no verdict, the row still printed red",
           with_(take(), ("rust", 0, "p50_ns", 1.11), ("rust", None, "calibration_ns", 1.06)), 2, 1)
    judged("no reference: no verdict", take(), 2, 0, says="NO VERDICT: no reference", held_to=os.path.join(tmp, "none.tsv"))
    # THE JAVA IDENTITY: the Java control is applied when the take's Java is the reference's (or either is not
    # recorded), and not applied when both are recorded and differ: then the calibration and the rows alone
    same, other = "a" * 64, "b" * 64
    ref_id = reference("five-id", five, identities=[same] * 5)
    case("a reference of takes with one java identity records it", not ref_id.startswith("REFUSED")
         and read_reference(ref_id)[3] == same and read_reference(ref)[3] is None, "recorded; none where the takes note none")
    down = with_(take(), ("java", None, "calls_per_s_1t", 1 / 0.88))
    judged("java identity equal, Java's calls_per_s_1t 12% down on every door: no verdict", down, 2, 0,
           says="DISTURBED\tjava calls_per_s_1t", held_to=ref_id, identity=same)
    judged("java identity equal, nothing moved: green", take(), 0, 0, held_to=ref_id, identity=same)
    judged("java identity DIFFERS, Java 12% down on every door: the control is not applied, green", down, 0, 0,
           says="Java control not applicable: main's Java differs from the reference's", held_to=ref_id, identity=other)
    judged("java identity DIFFERS, Java 2x on every door and every metric: green",
           with_(take(), *[("java", None, m, 2.0) for m in every_java]), 0, 0, held_to=ref_id, identity=other)
    judged("java identity DIFFERS, Java's side of one door not measured: green", with_(take(), ("java", 2, "p50_ns", None)), 0, 0,
           held_to=ref_id, identity=other)
    judged("java identity DIFFERS, the calibration 6% slower: no verdict all the same",
           with_(take(), ("rust", None, "calibration_ns", 1.06)), 2, 0, says="DISTURBED\tcalibration_ns", held_to=ref_id, identity=other)
    judged("java identity DIFFERS, a Rust row 11% worse: red", with_(down, ("rust", 0, "p50_ns", 1.11)), 1, 1,
           held_to=ref_id, identity=other)
    judged("the take's java identity not recorded, Java 12% down: the control is applied, no verdict", down, 2, 0,
           says="Java control applied: the java identity is not recorded by the take", held_to=ref_id)
    judged("the reference's java identity not recorded, Java 12% down: the control is applied, no verdict", down, 2, 0,
           says="Java control applied: the java identity is not recorded by the reference", identity=other)
    got = reference("two-javas", five, identities=[same] * 4 + [other])
    case("a reference of takes with two java identities: refused", got.startswith("REFUSED the takes' Java sides differ"),
         got.replace(tmp + os.sep, "")[:90])
    noted = write(take(), "noted", identity=same)
    case("a take's java identity is read from the head.txt beside its raw.tsv", take_java_identity(noted) == same
         and take_java_identity(os.path.join(tmp, "none", "raw.tsv")) is None, "read; None where there is no head.txt")

    def java_side(name, jar_bytes):
        """The identity of a Java side laid out under tmp/<name>: two jars, a JDK with its release file, a source."""
        d = os.path.join(tmp, name)
        os.makedirs(os.path.join(d, "jdk", "bin"))
        for file, data in (("a.jar", jar_bytes), ("b.jar", b"two"), ("jdk/release", b"JAVA_VERSION=25"), ("jdk/bin/java", b""),
                           ("H.java", b"class H {}")):
            with open(os.path.join(d, file), "wb") as f:
                f.write(data)
        return java_identity([os.path.join(d, "b.jar"), os.path.join(d, "a.jar")], os.path.join(d, "jdk", "bin", "java"),
                             [os.path.join(d, "H.java")])
    one, two, three = java_side("java1", b"one"), java_side("java2", b"one"), java_side("java3", b"ONE")
    case("java_identity: the same bytes under another path, the same identity; one jar's bytes changed, another",
         one == two and one != three and len(one) == 64, f"{one[:12]} = {two[:12]} != {three[:12]}")
    # a planted take (the bench's SQL_BENCH_PLANT rows, as the driver writes them) says so; the rows gate nothing
    plant = {("rust", "small", "D0/query.render", m): {str(r): v for r in range(3)} for m, v in (
        ("plant_fraction", 0.12), ("plant_achieved_latency", 0.1212), ("plant_achieved_pass", 0.1212),
        ("plant_achieved_1t", 0.1211), ("plant_achieved_12t", 0.121), ("plant_achieved_Nt", 0.121))}
    judged("a planted door's rows: reported, no row of the test", {**take(), **plant}, 0, 0,
           says="PLANTED\trust\tsmall\tD0/query.render\tfraction 0.12; achieved latency 0.1212, pass 0.1212, 1t 0.1211, Nt 0.1210")
    judged("the planted door 12% worse in every round: its 1.10 rows red, its 1.20 rows green",
           {**with_(take(), *[("rust", 0, m, 1.12) for m in REF_ROUND]), **plant}, 1, 3, says="PLANTED")
    # what a reference refuses
    for name, takes, want in (
            ("four takes", five[:4], f"REFUSED a reference is built from {REF_MIN_TAKES} takes or more"),
            ("five takes, one of them planted", five[:4] + [{**take(), **plant}], "REFUSED a planted take (SQL_BENCH_PLANT) is no reference take"),
            ("13 doors, every tail wide (26 unheld)",
             [take(13, wide=[(i, m) for i in range(13) for m in REF_TAILS] if t == 0 else ()) for t in range(5)], "REFUSED 26 tail rows are unheld"),
            ("a take whose Java calls_per_s_1t is 12% down on every door (the set's medians hold)",
             five[:4] + [with_(take(), ("java", None, "calls_per_s_1t", 1 / 0.88))], "trips the screen against the set's own medians: java calls_per_s_1t"),
            ("a take whose calibration is 6% slower", five[:4] + [with_(take(), ("rust", None, "calibration_ns", 1.06))],
             "trips the screen against the set's own medians: calibration_ns"),
            ("a take that did not measure a row", five[:4] + [with_(take(), ("rust", 1, "pass_min_ns", None))],
             "REFUSED rust small D1/query.render pass_min_ns is not measured"),
            ("a take with two rounds of a row", five[:4] + [two_rounds], "REFUSED rust small D1/query.render calls_per_s_Nt is not measured"),
            ("a take with no Java side of a door", five[:4] + [with_(take(), ("java", 2, "calls_per_s_Nt", None))],
             "REFUSED java small D2/query.render calls_per_s_Nt is not measured")):
        got = reference("refused" + str(count[0]), takes)
        case(f"a reference of {name}: refused", got.startswith("REFUSED") and want in got, got.replace(tmp + os.sep, "")[:110])
    got = reference("twelve", [take(12, wide=[(i, m) for i in range(12) for m in REF_TAILS] if t == 0 else ()) for t in range(5)])
    case("12 doors, every tail wide (24 unheld, the most): written", not got.startswith("REFUSED"), os.path.basename(got))
    got = reference("five", five)
    case("a reference is never written over a file", got.startswith("REFUSED") and "never overwritten" in got,
         got.replace(tmp + os.sep, ""))
    # the settle, with a load reader and a sleep of the test's own (nothing waits)

    def settled(loads):
        """`settle` over the loads read in turn (the last one for ever): (settled, seconds waited, polls, slept)."""
        polls, slept = [], []
        ok, _, waited = settle(load=lambda: polls.append(1) or loads[min(len(polls), len(loads)) - 1],
                               sleep=slept.append, say=lambda text: None)
        return ok, waited, len(polls), sum(slept)

    for name, loads, want in (
            ("under the load at once: proceeds, nothing waited", [SETTLE_LOAD - 0.1], (True, 0, 1, 0)),
            ("under the load at the third poll: proceeds after two polls' wait", [SETTLE_LOAD + 2, SETTLE_LOAD, SETTLE_LOAD - 0.01],
             (True, 2 * SETTLE_POLL_S, 3, 2 * SETTLE_POLL_S)),
            ("never under the load (at it for ever): gives up after SETTLE_S", [SETTLE_LOAD],
             (False, SETTLE_S, SETTLE_S // SETTLE_POLL_S + 1, SETTLE_S))):
        got = settled(loads)
        case(f"settle: {name}", got == want, f"settled {got[0]}, {got[1]} s waited, {got[2]} polls")
    shutil.rmtree(tmp)
    return count[0]


def gated_rows(got, side="rust"):
    """The gated rows a run measured on both sides: (class, door, metric) -> (java, rust)."""
    out = {}
    for (s, klass, door, metric), r in got.items():
        j = got.get(("java", klass, door, metric))
        if s == side and metric in GATED and klass not in UNGATED and j is not None:
            out[(klass, door, metric)] = (j, r)
    return out


def compare_tables(raw, label):
    """One Java side, the Rust side under each allocator of the same run: every gated row, and the rows each loses."""
    got = load(raw)
    # (`rust-own`: the hand-written allocator's side in a comparison taken before it was deleted, 2026-12-22)
    sides = [s for s in ("rust", "rust-mimalloc", "rust-own", "rust-system") if any(k[0] == s for k in got)]
    names = {"rust": ALLOCATOR, "rust-mimalloc": "mimalloc", "rust-own": "own", "rust-system": "system"}
    rows = sorted(gated_rows(got, sides[0]), key=lambda k: (CLASSES.index(k[0]), k[1], k[2]))
    md = [f"**{label}**", "", "One run: the Java side once, the Rust side under each allocator in turn. A cell: the "
          "number, and rust/java; **bold** where Rust loses the row.", "",
          "| class | door | metric | Java | " + " | ".join(names[s] for s in sides) + " |",
          "|---|---|---|---:|" + "---:|" * len(sides)]
    tsv = ["class\tdoor\tmetric\tjava\t" + "\t".join(f"{names[s]}\t{names[s]}/java" for s in sides)]
    lost = {s: [] for s in sides}
    for klass, door, metric in rows:
        j = got[("java", klass, door, metric)]
        cells, fields = [], []
        for s in sides:
            r = got.get((s, klass, door, metric))
            if r is None:
                cells.append("")
                fields += ["", ""]
                continue
            wins = r < j if GATED[metric] else r > j
            ratio = r / j if j else float("inf")
            if not wins:
                lost[s].append((klass, door, metric, ratio))
            cells.append(("{}{:.10g} ({:.3f}){}").format("" if wins else "**", r, ratio, "" if wins else "**"))
            fields += [f"{r:.10g}", f"{ratio:.4f}"]
        md.append(f"| {klass} | {door} | {metric} | {j:.10g} | " + " | ".join(cells) + " |")
        tsv.append(f"{klass}\t{door}\t{metric}\t{j:.10g}\t" + "\t".join(fields))
    md.append("")
    for s in sides:
        md.append(f"Gated rows Rust loses under `{names[s]}`: {len(lost[s])} of {len(rows)}"
                  + ("." if not lost[s] else ": " + "; ".join(f"{k} {d} {m} {q:.3f}" for k, d, m, q in lost[s]) + "."))
    return "\n".join(md) + "\n", "\n".join(tsv) + "\n", {names[s]: lost[s] for s in sides}


def spread(out_path, raws):
    """The run-to-run spread of every gated row over several runs, and the allowance the regression test gives a row:
    how far the test's number of one clean run (a ratio row's best round against Java, the Rust peak) was measured
    past the record's number of ANOTHER clean run (the medians), the worst of every ordered pair of runs. `fresh=RAW`
    names a run that is only ever the fresh side (a regress run: no cold rows, shorter rounds). SQL generation: the
    screen that leaves a take out and the `java-round` line are the allowance file's (BENCH_ALLOWANCE names a draft
    holding the screen's rows alone); OUT.pass.tsv is how far each pass row was past the record's (the rule gives a
    pass row no allowance: the file shows the 10% holds)."""
    records, fresh = [], []
    screen = java_round = None
    if LAYER == "sql":
        screen = screen_lines(read_allowance(ALLOWANCE))
        java_round = screen.get(("java-round", "p50_ns"))
        if not any(side in ("java", "rust") for side, _ in screen):
            # as `held`: no allowance is measured from takes no screen has passed
            sys.exit(f"{ALLOWANCE} holds no screen line (class `screen`): name a file that does (BENCH_ALLOWANCE)")
    for raw in raws:
        only_fresh = raw.startswith("fresh=")
        path = raw.split("=", 1)[1] if only_fresh else raw
        entry = (path, load(path), load_rounds(path))
        if disturbed(entry[2], screen):
            print(f"# LEFT OUT, a disturbed take: {path}: "
                  + ", ".join(f"{s} {k} {d} {m} {q:.2f}x" for s, k, d, m, q in disturbed(entry[2], screen)))
            continue
        # the whole of `held`'s screen: other work that lasted the take, against the first record-length run
        share = java_share(records[0][1], entry[2]) if records and screen and ("java-share", "calls_per_s_Nt") in screen else None
        if share is not None and share > screen[("java-share", "calls_per_s_Nt")]:
            print(f"# LEFT OUT, a disturbed take: {path}: java every door calls_per_s_Nt over calls_per_s_1t {share:.2f}x "
                  f"under the record's (the line: {screen[('java-share', 'calls_per_s_Nt')]}x)")
            continue
        fresh.append(entry)
        if not only_fresh:
            records.append(entry)
    rows = sorted(set().union(*(gated_rows(got) for _, got, _ in records)), key=lambda k: (CLASSES.index(k[0]), k[1], k[2]))
    lines = [f"# the spread of every gated row over {len(records)} record-length runs"
             + (f" and {len(fresh) - len(records)} regress-length runs" if len(fresh) > len(records) else "")
             + ": " + " ".join(os.path.basename(os.path.dirname(p)) for p, _, _ in fresh),
             "# java_spread, rust_spread, ratio_spread: (max - min) / median of the runs' numbers (ratio = rust/java);",
             "# rust_loses: the runs in which Rust loses the row; allowance: the regression test's (ratio rows and "
             "the Rust peak): the most a clean run's test number was past another clean run's record number",
             "# class\tdoor\tmetric\truns\tjava_median\trust_median\tratio_median\tjava_spread\trust_spread\t"
             "ratio_spread\tratio_min\tratio_max\trust_loses\tallowance"]
    allowances = {}
    for row in rows:
        klass, door, metric = row
        pairs = [gated_rows(got).get(row) for _, got, _ in records]
        pairs = [x for x in pairs if x]
        java, rust = [j for j, _ in pairs], [r for _, r in pairs]
        ratio = [r / j for j, r in pairs]

        def rel(values):
            return (max(values) - min(values)) / statistics.median(values)
        loses = sum(1 for j, r in pairs if not (r < j if GATED[metric] else r > j))
        allowance = ""
        if metric in PERCENTILES or metric in THROUGHPUTS or metric == "peak_rss_bytes":
            worst = 0.0
            for fp, fgot, frounds in fresh:
                if metric == "peak_rss_bytes":
                    now = fgot.get(("rust", klass, door, metric))
                else:
                    now = fresh_cost(frounds, klass, door, metric, java_round)
                for rp, rgot, _ in records:
                    then = gated_rows(rgot).get(row)
                    if now is None or then is None or rp == fp:
                        continue
                    then = then[1] if metric == "peak_rss_bytes" else cost(metric, *then)
                    worst = max(worst, now / then - 1)
            allowances[row] = worst
            allowance = f"{worst:.4f}"
        lines.append(f"{klass}\t{door}\t{metric}\t{len(pairs)}\t{statistics.median(java):.10g}\t{statistics.median(rust):.10g}\t"
                     f"{statistics.median(ratio):.4f}\t{rel(java):.4f}\t{rel(rust):.4f}\t{rel(ratio):.4f}\t"
                     f"{min(ratio):.4f}\t{max(ratio):.4f}\t{loses}\t{allowance}")
    with open(out_path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    with open(os.path.splitext(out_path)[0] + ".allowance.tsv", "w", encoding="utf-8") as f:
        f.write("# class\tdoor\tmetric\tallowance\n")
        for (klass, door, metric), a in sorted(allowances.items(), key=lambda kv: (CLASSES.index(kv[0][0]), kv[0][1], kv[0][2])):
            f.write(f"{klass}\t{door}\t{metric}\t{a:.4f}\n")
    if LAYER == "sql":
        # the pass rows: each run's pass_min_ns over its yardstick against every other record-length run's
        with open(os.path.splitext(out_path)[0] + ".pass.tsv", "w", encoding="utf-8") as f:
            f.write(f"# class\tdoor\tpass_min_ns over {YARDSTICK}: the most a run was past a record (1 = the record's)\n")
            for klass, door in sorted({(k[1], k[2]) for _, got, _ in records for k in got
                                       if k[0] == "rust" and k[3] == "pass_min_ns" and k[1] in CLASSES},
                                      key=lambda k: (CLASSES.index(k[0]), k[1])):
                def over(got):
                    num, den = got.get(("rust", klass, door, "pass_min_ns")), got.get(("rust", "-", "-", YARDSTICK))
                    return num / den if num and den else None
                worst = [over(fgot) / over(rgot) for fp, fgot, _ in fresh for rp, rgot, _ in records
                         if fp != rp and over(fgot) and over(rgot)]
                f.write(f"{klass}\t{door}\t{max(worst):.4f}\n" if worst else f"{klass}\t{door}\t\n")
    print("\n".join(lines))


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else ""
    if mode == "selftest":
        selftest()
    if mode == "table":
        tsv, md, losses = results(sys.argv[2], "from " + sys.argv[2], performance_cores())
        if len(sys.argv) > 3:
            with open(sys.argv[3], "w", encoding="utf-8") as f:
                f.write(tsv)
        print(md)
        sys.exit(0)
    if mode == "compared":
        # a comparison run's tables again from its raw.tsv
        md, tsv, _ = compare_tables(sys.argv[2], "from " + sys.argv[2])
        print(md)
        sys.exit(0)
    if mode == "spread":
        spread(sys.argv[2], sys.argv[3:])
        sys.exit(0)
    if mode == "reference":
        if LAYER != "sql":
            sys.exit("`reference` is SQL generation's (bench.py sql reference RAW...)")
        try:
            path, summary = write_reference(sys.argv[2:])
        except Refused as e:
            print(f"REFUSED: no reference written: {e}")
            sys.exit(1)
        print(f"{summary}\nwritten: {path}")
        sys.exit(0)
    if mode == "check" and REGRESS_RULE == "reference":
        # the reference rule again over a finished take's raw.tsv (no measuring)
        sys.exit(reference_held(reference_path(), load_rounds(sys.argv[2]), take_java_identity(sys.argv[2])))
    if mode == "check":
        # the regression rule again over a finished run's raw.tsv (no measuring)
        if not os.path.isfile(RECORD):
            sys.exit(f"no record to hold a run to: {RECORD} is written by `bench.py record`")
        sys.exit(held(RECORD, load_rounds(sys.argv[2]), read_allowance(ALLOWANCE)))
    if mode not in LENGTH:
        sys.exit(__doc__)
    if mode == "regress" and REGRESS_RULE != "reference" and not os.path.isfile(RECORD):
        sys.exit(f"no record to hold a fresh run to: {RECORD} is written by `bench.py record`")
    if LAYER == "sql" and mode == "compare":
        sys.exit("`compare` is the parser benchmark's (the allocators' history); SQL generation has record, trial, "
                 "regress, probe, verify")
    run = (SqlRun if LAYER == "sql" else Run)(mode)
    raw = run.run()
    if mode == "verify":
        sys.exit(0)
    if mode == "regress" and REGRESS_RULE == "reference":
        # with no reference the take is measured all the same and gives no verdict: a reference's own takes
        run.note(f"held to the reference {reference_path() or '(none: no verdict)'}; lines {REF_LINE}")
        sys.exit(reference_held(reference_path(), load_rounds(raw), take_java_identity(raw)))
    if mode == "regress":
        run.note(f"held to the record {RECORD}; allowances {ALLOWANCE}")
        sys.exit(held(RECORD, load_rounds(raw), read_allowance(ALLOWANCE)))
    head = open(os.path.join(run.out, "head.txt"), encoding="utf-8").read().splitlines()
    if mode == "compare":
        md, tsv, lost = compare_tables(raw, "COMPARISON (not a record) -- " + head[0] + "; " + head[1] + "; " + head[2])
        # the gate side's own table too, in a record's form (so `regress` can be held to this run: BENCH_RECORD)
        results_tsv, _, _ = results(raw, "COMPARISON (not a record) -- " + head[0] + f"; allocator {ALLOCATOR}", run.threads)
        for name, text in (("compare.md", md), ("compare.tsv", tsv), ("results.tsv", results_tsv)):
            with open(os.path.join(run.out, name), "w", encoding="utf-8") as f:
                f.write(text)
        print(md)
        log(f"out {run.out}; rows lost: " + ", ".join(f"{k} {len(v)}" for k, v in lost.items()))
        sys.exit(0)
    label = ("RECORD" if mode == "record" else mode.upper() + " (not a record: short, on a shared machine)") + " -- " + head[0] \
        + "; " + head[1] + "; " + head[2] + f"; allocator {ALLOCATOR}"
    tsv, md, losses = results(raw, label, run.threads)
    for name, text in (("results.tsv", tsv), ("table.md", md)):
        with open(os.path.join(run.out, name), "w", encoding="utf-8") as f:
            f.write(text)
    if LAYER == "sql":
        # the reported views beside the gate's two sides (never gating): written into the record's .md
        md += "\n" + views(raw)
        with open(os.path.join(run.out, "views.md"), "w", encoding="utf-8") as f:
            f.write(views(raw))
    if mode == "record":
        # beside the earlier records, never over one: a record is the evidence of its day
        os.makedirs(RECORDS, exist_ok=True)
        stem = os.path.join(RECORDS, f"record-{datetime.datetime.now():%Y%m%d-%H%M}")
        with open(stem + ".tsv", "x", encoding="utf-8") as f:
            f.write(tsv)
        with open(stem + ".md", "x", encoding="utf-8") as f:
            f.write(md + "\n```\n" + "\n".join(head) + "\n```\n")
        log(f"record {stem}.tsv and .md")
    print(md)
    log(f"out {run.out}; gated rows Rust loses: {len(losses)}")


if __name__ == "__main__":
    main()
