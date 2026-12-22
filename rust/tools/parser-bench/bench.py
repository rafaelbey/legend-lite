#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""The parser benchmark's driver (docs/rust-port/PARSER_BENCH.md): native Rust against warm Java, bar item 7.

  bench.py record     the record: everything, at full length, on a quiet machine; writes OUT and, when it ends,
                      docs/rust-port/parser-bench/record-<time>.tsv and .md beside the earlier records, which it
                      never overwrites (commit them)
  bench.py trial      the same steps at a fraction of the length: proves the harnesses, is never a record
  bench.py regress    the 10% regression test: Rust alone, against the newest committed record (exit 1 when red)
  bench.py selftest   the regression rule held to doctored records: 11% worse is red, 9% worse is green
  bench.py table RAW [RESULTS.tsv]  the tables again from a run's raw.tsv
  bench.py probe      the Bazel steps alone (main's jars by cquery, the hand-off's overlay), one second of each view

Environment: BENCH_OUT (the run's directory; default rust/target/parser-bench/<mode>-<time>), BENCH_JARS (a directory
with cp.txt and head.txt naming the JDK, as stageG/tools/jars.sh writes; default: built here and listed by cquery),
BENCH_BAZEL (the bazel command, default `bazel`), BENCH_BAZEL_ARGS (its cache flags), BENCH_HANDOFF=0 (skip the
through-the-hand-off view), BENCH_FORCE=1 (a record on a machine whose load average is above 3), BENCH_RECORD (another results file for
`regress` to hold a run to, e.g. a trial's results.tsv).
"""

import datetime
import os
import re
import shlex
import statistics
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "../../.."))
RECORDS = os.path.join(ROOT, "docs/rust-port/parser-bench")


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
    "regress": {"rounds": 3, "measure_s": 3, "seconds": 0, "cold": 0, "warm_cap_s": 20},
    "probe": {"rounds": 1, "measure_s": 1, "seconds": 0, "cold": 0, "warm_cap_s": 10},
}
RSS_PASSES = {"small": 200, "medium": 20, "large": 2}
# metric -> whether lower is better; these gate (Rust must beat Java). Everything else is reported.
GATED = {
    "p50_ns": True, "p95_ns": True, "p99_ns": True,
    "cold_first_call_p50_ns": True, "cold_first_call_p95_ns": True, "cold_first_call_p99_ns": True,
    "cold_process_p50_ns": True,
    "calls_per_s_1t": False, "calls_per_s_Nt": False,
    "alloc_bytes_per_call": True, "peak_rss_bytes": True,
}
REPORTED = ("pass_ns", "pass_min_ns", "mean_ns", "mb_per_s_1t", "mb_per_s_Nt", "peak_footprint_bytes", "allocs_per_call",
            "cold_process_p95_ns", "warmup_s", "warmup_stable", "calls", "items", "bytes", "refused")


def sh(cmd, **kw):
    return subprocess.run(cmd, check=True, capture_output=True, text=True, **kw).stdout


def log(msg):
    print(f"[{datetime.datetime.now():%H:%M:%S}] {msg}", flush=True)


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
        self.out = os.environ.get("BENCH_OUT") or os.path.join(
            ROOT, "rust/target/parser-bench", f"{mode}-{datetime.datetime.now():%Y%m%d-%H%M%S}")
        os.makedirs(os.path.join(self.out, "in"), exist_ok=True)
        self.raw = open(os.path.join(self.out, "raw.tsv"), "a", encoding="utf-8")
        self.head = open(os.path.join(self.out, "head.txt"), "a", encoding="utf-8")
        self.threads = performance_cores()
        self.java = None
        self.noted = set()

    def note(self, text):
        self.head.write(text.rstrip("\n") + "\n")
        self.head.flush()

    def emit(self, side, klass, door, metric, value, round_=0):
        self.raw.write(f"{side}\t{klass}\t{door}\t{metric}\t{value}\t{round_}\n")
        self.raw.flush()

    def start(self):
        load = os.getloadavg()
        self.note(f"PARSER BENCH {self.mode.upper()} {datetime.datetime.now():%F %T}")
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
        # the timed binary is the harness under the library's allocator; the yardstick's stays on the system's
        self.rust, self.rust_alloc = newest("parser_bench_native"), newest("parser_bench_alloc")
        self.rust_sys = newest("parser_bench")
        self.note(f"rust {sh(['rustc', '--version'], cwd=os.path.join(ROOT, 'rust')).strip()}; cargo release profile "
                  f"(opt-level 3, panic unwind; Bazel's shipped library is opt-level 3 too: MODULE.bazel rust.toolchain)")
        self.note(f"rust binary {self.rust} (the library's allocator, rust/lite-ffi/src/alloc.rs); "
                  f"calibration {self.rust_sys} (the system allocator)")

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

    def measure(self, cmd, round_=0, wrap_time=False):
        """Run one harness process; its metric lines go to raw.tsv, its `#` lines to head.txt once."""
        full = (["/usr/bin/time", "-l"] if wrap_time else []) + cmd
        p = subprocess.run(full, capture_output=True, text=True)
        if p.returncode != 0:
            self.note(f"FAILED rc={p.returncode}: {' '.join(cmd)}\n{p.stderr[-2000:]}")
            log(f"FAILED rc={p.returncode}: {' '.join(cmd[-4:])}")
            return None
        lines = []
        for line in p.stdout.splitlines():
            if line.startswith("#"):
                side = "handoff" if "handoff" in cmd else "java"
                if (side, line) not in self.noted:
                    self.noted.add((side, line))
                    self.note(f"{line} [{side}]")
                # which parser answered is asserted, not assumed: main's own jars for `java`, the overlay's shadow of
                # PmcdParser for `handoff`
                if line.startswith("# codesource "):
                    overlay = line.split()[-1].startswith("core_rust_")
                    if (side == "java" and overlay) or (side == "handoff" and "PmcdParser" in line and not overlay):
                        sys.exit(f"the {side} side's class came from the wrong jar: {line}")
            elif line.count("\t") == 4:
                side, klass, door, metric, value = line.split("\t")
                if not wrap_time:
                    self.emit(side, klass, door, metric, value, round_)
                lines.append((side, klass, door, metric, value))
        if wrap_time:
            side, klass = lines[0][0], lines[0][1]
            m = re.search(r"(\d+)\s+maximum resident set size", p.stderr)
            f = re.search(r"(\d+)\s+peak memory footprint", p.stderr)
            if m:
                self.emit(side, klass, "all", "peak_rss_bytes", m.group(1), round_)
            if f:
                self.emit(side, klass, "all", "peak_footprint_bytes", f.group(1), round_)
        return lines

    def sides(self):
        out = [("java", self.java_cmd), ("rust", [self.rust])]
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
        first = {"java": [], "rust": []}
        whole = {"java": [], "rust": []}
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
        if not regress:
            self.jars()
            self.handoff()
        warm_args = [f"measure_s={self.len['measure_s']}", f"warm_cap_s={self.len['warm_cap_s']}"]
        if self.mode == "probe":
            for cmd in (self.java_cmd, self.handoff_cmd, [self.rust]):
                if cmd:
                    self.measure(cmd + ["warm", self.file("small")] + warm_args)
                    self.measure(cmd + ["warm", self.file("medium")] + warm_args)
            self.raw.close()
            return os.path.join(self.out, "raw.tsv")
        sides = [("rust", [self.rust])] if regress else self.sides()
        for r in range(self.len["rounds"]):
            for klass in CLASSES:
                self.measure([self.rust_sys, "calibrate"], f"{r}.{klass}")
                for side, cmd in sides:
                    log(f"warm {klass} {side} round {r + 1}")
                    self.measure(cmd + ["warm", self.file(klass)] + warm_args, r)
        for klass in CLASSES:
            log(f"mem {klass}")
            self.measure([self.rust_alloc, "mem", self.file(klass)])
            if regress:
                continue
            self.measure(self.java_cmd + ["mem", self.file(klass), warm_args[1]])
            for threads in (1, self.threads):
                for side, cmd in sides:
                    log(f"throughput {klass} {side} {threads} threads")
                    got = self.measure(cmd + ["throughput", self.file(klass), f"threads={threads}",
                                              f"seconds={self.len['seconds']}", warm_args[1]])
                    if got and threads != 1:
                        for s, k, door, metric, value in got:
                            self.emit(s, k, door, metric.replace(f"_{threads}t", "_Nt"), value)
            for side, cmd in sides:
                log(f"rss {klass} {side}")
                self.measure(cmd + ["rss", self.file(klass), f"passes={RSS_PASSES[klass]}"], wrap_time=True)
            log(f"cold {klass}: {self.len['cold']} fresh processes a side")
            self.cold(klass)
        if not regress:
            for side, cmd in sides:
                log(f"refusal set {side}")
                self.measure(cmd + ["warm", self.file("refusal")] + warm_args)
            if self.handoff_cmd:
                for klass in CLASSES:
                    log(f"hand-off {klass}")
                    self.measure(self.handoff_cmd + ["warm", self.file(klass)] + warm_args)
        self.raw.close()
        self.note(f"end {datetime.datetime.now():%F %T}; load average {os.getloadavg()}")
        return os.path.join(self.out, "raw.tsv")


def load(raw):
    """(side, class, door, metric) -> the median over the rounds; of a `_min_ns` metric, the minimum."""
    seen = {}
    with open(raw, encoding="utf-8") as f:
        for line in f:
            side, klass, door, metric, value, _ = line.rstrip("\n").split("\t")
            try:
                seen.setdefault((side, klass, door, metric), []).append(float(value))
            except ValueError:
                pass
    return {k: (min(v) if k[3].endswith("_min_ns") else statistics.median(v)) for k, v in seen.items()}


def results(raw, label, threads):
    """The machine-readable results and the tables. A row: class, door, metric, java, rust, rust/java, verdict."""
    got = load(raw)
    rows, losses = [], []
    keys = sorted({(k[1], k[2], k[3]) for k in got if k[0] in ("java", "rust")},
                  key=lambda k: (("small", "medium", "large", "refusal", "-").index(k[0]), k[1], k[2]))
    for klass, door, metric in keys:
        if metric not in GATED and metric not in REPORTED and not metric.startswith("calibration"):
            continue
        j, r = got.get(("java", klass, door, metric)), got.get(("rust", klass, door, metric))
        verdict = "reported"
        if metric in GATED and klass != "refusal" and j is not None and r is not None:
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
    return "\n".join(out) + "\n", "\n".join(md) + "\n", losses


def regress_check(record_path, fresh):
    """The 10% rule. Red when a fresh Rust number is over 10% worse than the record's:
    time -- each class and door's pass_min_ns (its fastest pass) divided by the same run's calibration_min_ns (the
    yardstick is measured on the machine the test runs on, so a slower machine moves both; minima, because a busy
    machine only ever adds time); memory -- alloc_bytes_per_call, which is exact."""
    record = {}
    with open(record_path, encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            klass, door, metric, _java, rust = line.rstrip("\n").split("\t")[:5]
            if rust:
                record[(klass, door, metric)] = float(rust)
    red, checked = [], 0
    calib_then = record.get(("-", "-", "calibration_min_ns"))
    calib_now = fresh.get(("rust", "-", "-", "calibration_min_ns"))
    for (klass, door, metric), then in sorted(record.items()):
        now = fresh.get(("rust", klass, door, metric))
        if now is None or klass == "refusal":
            continue
        if metric == "pass_min_ns" and calib_then and calib_now:
            worse = (now / calib_now) / (then / calib_then)
        elif metric == "alloc_bytes_per_call":
            worse = now / then
        else:
            continue
        checked += 1
        line = f"{klass}\t{door}\t{metric}\trecord {then:.10g}\tnow {now:.10g}\t{worse:.3f}x"
        print(("RED   " if worse > 1.10 else "green ") + line)
        if worse > 1.10:
            red.append(line)
    return red, checked


def selftest():
    """11% worse must be red and 9% worse green, for a time and for a memory row, on another machine's speed."""
    import tempfile
    with tempfile.NamedTemporaryFile("w", suffix=".tsv", delete=False) as f:
        f.write("# test\n-\t-\tcalibration_min_ns\t\t100\t\treported\t\n")
        f.write("small\tspec\tpass_min_ns\t900\t500\t0.5\treported\t\n")
        f.write("small\tspec\talloc_bytes_per_call\t9000\t2000\t0.2\trust wins\t\n")
    fails = []
    for name, calib, pass_ns, alloc, want_red in (
            ("the record again", 100, 500, 2000, 0), ("a machine half as fast", 200, 1000, 2000, 0),
            ("time 9% worse", 100, 545, 2000, 0), ("time 11% worse", 100, 555, 2000, 1),
            ("time 11% worse on the slower machine", 200, 1110, 2000, 1),
            ("memory 9% worse", 100, 500, 2180, 0), ("memory 11% worse", 100, 500, 2220, 1),
            ("both 11% worse", 100, 555, 2220, 2)):
        fresh = {("rust", "-", "-", "calibration_min_ns"): calib, ("rust", "small", "spec", "pass_min_ns"): pass_ns,
                 ("rust", "small", "spec", "alloc_bytes_per_call"): alloc}
        red, checked = regress_check(f.name, fresh)
        ok = len(red) == want_red and checked == 2
        print(f"{'ok  ' if ok else 'FAIL'} {name}: {len(red)} red of {checked}, wanted {want_red}")
        if not ok:
            fails.append(name)
    os.unlink(f.name)
    sys.exit(1 if fails else 0)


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
    if mode not in LENGTH:
        sys.exit(__doc__)
    run = Run(mode)
    raw = run.run()
    if mode == "regress":
        if not os.path.isfile(RECORD):
            sys.exit(f"no record to hold a fresh run to: {RECORD} is written by `bench.py record`")
        red, checked = regress_check(RECORD, load(raw))
        if not checked:
            sys.exit(f"no record to hold a fresh run to: {RECORD} holds no number yet (`bench.py record` writes it)")
        print(f"{checked} numbers held to the record, {len(red)} over 10% worse")
        sys.exit(1 if red or not checked else 0)
    head = open(os.path.join(run.out, "head.txt"), encoding="utf-8").read().splitlines()
    label = ("RECORD" if mode == "record" else mode.upper() + " (not a record: short, on a shared machine)") + " -- " + head[0] \
        + "; " + head[1] + "; " + head[2]
    tsv, md, losses = results(raw, label, run.threads)
    for name, text in (("results.tsv", tsv), ("table.md", md)):
        with open(os.path.join(run.out, name), "w", encoding="utf-8") as f:
            f.write(text)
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
