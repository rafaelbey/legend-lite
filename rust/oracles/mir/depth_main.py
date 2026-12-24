#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""depth_main.py: the driver of DepthMain.java (stage S, S3, the coordinator's call 2): per SHAPE (the 29 deep shapes
of the SQL layer's mutation test, rust/lite-dialect/tests/support/fuzz.rs SHAPES, their texts written by that engine
itself: LITE_FUZZ_SHAPE_TEXT) and per DIALECT, the deepest nesting MAIN'S Java answers and the shallowest at which it
overflows its stack, bisected in a JVM of its own per cell so that the JIT's state is the cell's.

  depth_main.py run   --java JAVA --cp MAIN_CP[:SEAM] --fuzz FUZZ_TEST_BINARY --shapes deep-shapes.tsv --out DIR
                      --mode render|shim --state jit|xint --thread platform|main|virtual [--op query.render]
                      [--jvms 2] [--rounds 3] [--jobs 8] [--only-shape S] [--only-dialect D] [--tag T]
                      [--resolution 256: a boundary is bisected to within 1/256 of its depth; 0: to one level]
  depth_main.py table DIR... > depth-main.tsv

`run` appends every probe to DIR/<tag>.probes.tsv (nothing is thrown away: a boundary that moves between rounds is
visible there) and the cells' bisected boundaries to DIR/<tag>.cells.tsv. An outcome is OK (an answer, or main's own
refusal: both end properly), SOE (StackOverflowError) or T (no answer within --cap seconds: the JVM is ended; a time
cap is not a failure of main's, it only bounds the search). States: `jit` (the default JVM, warmed on the cell's own
shape at 200 levels a hundred times before the search, and searched --rounds times), `xint` (-Xint: every frame an
interpreter's, the state of a JVM's first call).
"""
import argparse, os, subprocess, sys, threading, time, queue, collections

DIALECTS = ["DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks", "ClickHouse", "BigQuery", "Snowflake",
            "MariaDb", "MySql", "MongoDb"]
SHIM = ["write", "compact", "parse", "read"]
CAP_LEVELS = 131072
POISON = ("NoClassDefFoundError", "ExceptionInInitializerError")
FIXED = ("case chain in otherwise", "case chain in then", "case chain in condition", "casts", "joins to the right")
# the engine's `truth()`: t0.ID = 1 (rust/lite-dialect/tests/support/fuzz.rs)
_BIG = '{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":true}'
ON = ('{"_type":"call","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"BOOLEAN"},"nullable":true},'
      '"fn":"EQUAL","args":[{"_type":"column","type":' + _BIG + ',"table":"t0","name":"ID","origin":"PHYSICAL"},'
      '{"_type":"intLit","type":' + _BIG + ',"value":1}]}')


def json_levels(text):
    depth = deepest = 0
    quoted = escaped = False
    for ch in text:
        if quoted:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                quoted = False
        elif ch == '"':
            quoted = True
        elif ch in "{[":
            depth += 1
            deepest = max(deepest, depth)
        elif ch in "}]":
            depth -= 1
    return deepest


class Jvm:
    def __init__(self, a):
        cmd = [a.java, "-Xmx2g"] + (["-Xint"] if a.state == "xint" else []) + ["-cp", a.cp, "DepthMain"]
        self.p = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                  text=True, bufsize=1)
        self.q = queue.Queue()
        threading.Thread(target=self._read, daemon=True).start()
        self.head = [self.q.get(timeout=60), self.q.get(timeout=60)]

    def _read(self):
        for line in self.p.stdout:
            self.q.put(line.rstrip("\n"))
        self.q.put(None)

    def ask(self, line, timeout):
        self.p.stdin.write(line + "\n")
        self.p.stdin.flush()
        try:
            return self.q.get(timeout=timeout)
        except queue.Empty:
            return "TIMEOUT"

    def end(self):
        try:
            self.p.kill()
            self.p.wait()
        except Exception:
            pass


class Cell:
    """One (shape, dialect-or-step) in one JVM."""

    def __init__(self, a, shape, key, what, jvm_no, worker, log):
        self.a, self.shape, self.key, self.what, self.jvm_no, self.worker, self.log = a, shape, key, what, jvm_no, worker, log
        self.dir = os.path.join(a.out, "texts", str(worker))
        os.makedirs(self.dir, exist_ok=True)
        self.jvm = None
        self.round = 0
        self.levels = {}
        self.restarts = 0
        self.added = 0

    def start(self):
        if self.jvm:
            self.jvm.end()
        self.jvm = Jvm(self.a)
        self.loaded = None

    def text(self, n):
        env = dict(os.environ, LITE_ORACLES=self.a.empty, LITE_FUZZ_SHAPE="%s@%d" % (self.shape, n),
                   LITE_FUZZ_SHAPE_TEXT=self.dir)
        out = subprocess.run([self.a.fuzz, "--ignored", "--nocapture"], env=env, capture_output=True, text=True).stdout
        for line in out.splitlines():
            if "] wrote " in line:
                f = line.split("] wrote ", 1)[1].split("\t")
                self.levels[n] = int(f[3].split()[0]) + self.fixed(f[0], n)
                return f[0]
        raise RuntimeError("no text for %s@%d: %s" % (self.shape, n, out[-400:]))

    def fixed(self, path, n):
        """FIVE OF THE ENGINE'S SHAPES ARE TEXTS MAIN'S OWN READER REFUSES (so they never reach a renderer, main's or
        Rust's): the three case chains and the casts spell their reason `USER` where MirJson's word is `user`, and the
        joins nested to the right are LEFT joins with no ON, which main's SqlSource.Join refuses. They are measured
        with the reason spelled as MirJson does and with the ON of the engine's other join shape (`t0.ID = 1`). Returns
        the levels of JSON the change adds (the ON's own nesting under the deepest join)."""
        if self.shape not in FIXED:
            return 0
        was = open(path).read()
        if self.shape == "joins to the right":
            text = was.replace('"on":null', '"on":' + ON)
        else:
            text = was.replace('"reason":"USER"', '"reason":"user"')
        open(path, "w").write(text)
        if n <= 64:
            # counted on a small text (the first probe of a cell is at 4 levels); the same at every depth
            self.added = json_levels(text) - json_levels(was)
        return self.added

    def load(self, n):
        if self.loaded == n:
            return "ok"
        if self.loaded is not None:
            self.jvm.ask("drop\tx", 60)
            self.loaded = None
        path = self.text(n)
        r = self.jvm.ask("load\tx\t%s\t%s" % (path, self.key), 600)
        os.remove(path)
        if r == "loaded\tx\tok":
            self.loaded = n
            return "ok"
        return r or "DEAD"

    def one(self, n):
        a = self.a
        if a.mode == "render":
            op = a.op if self.key == "query" else a.op.replace("query.", "dml.")
            return self.jvm.ask("probe\tx\t%s\t%s\t%s" % (self.what, op, a.thread), a.cap)
        return self.jvm.ask("shim\tx\t%s\t%s" % (self.what, a.thread), a.cap)

    def probe(self, n, phase="search"):
        """OK, SOE or T at n levels; every probe is logged."""
        for attempt in range(3):
            if self.jvm is None or self.jvm.p.poll() is not None:
                self.start()
                if phase != "init":
                    self.warm()
            ld = self.load(n)
            if ld != "ok":
                # the tree could not be made on the 1 GiB thread: the search's ceiling, not main's renderer
                self.log(self, n, phase, "LOAD", ld, "-")
                self.start()
                return "T"
            r = self.one(n)
            if r == "TIMEOUT" or r is None:
                self.log(self, n, phase, "T", "no answer in %d s" % self.a.cap if r else "the JVM ended", "-")
                self.jvm.end()
                self.jvm = None
                return "T"
            f = r.split("\t")
            if f[1] == "E" and any(p in f[2] for p in POISON) and attempt < 2:
                # an overflow inside a static initialiser poisoned a class of this JVM: a new JVM, asked again
                self.log(self, n, phase, "POISON", f[2], f[3])
                self.restarts += 1
                self.jvm.end()
                self.jvm = None
                continue
            self.log(self, n, phase, f[1], f[2], f[3])
            return "SOE" if f[1] == "SOE" else "OK"
        return "T"

    def warm(self):
        if self.a.state != "jit":
            self.probe_quiet(4)
            return
        self.probe_quiet(4)
        if self.load(200) == "ok":
            for _ in range(self.a.warm):
                if self.one(200) in ("TIMEOUT", None):
                    break

    def probe_quiet(self, n):
        if self.load(n) == "ok":
            self.one(n)

    def bisect(self, lo, hi, hi_kind):
        """The largest OK and the smallest not-OK between a known OK and a known not-OK (and what the latter was)."""
        while hi - lo > max(1, lo // self.a.resolution if self.a.resolution else 1):
            mid = (lo + hi) // 2
            r = self.probe(mid)
            if r == "OK":
                lo = mid
            else:
                hi, hi_kind = mid, r
        return lo, hi, hi_kind

    def run(self):
        self.start()
        self.warm()
        rows = []
        lo, hi, kind = 4, None, None
        n = 1024
        if self.probe(4, "init") != "OK":
            return [(self, 0, 4, 4, "not OK at 4 levels")]
        while n <= CAP_LEVELS:
            r = self.probe(n)
            if r == "OK":
                lo = n
                n *= 2
            else:
                hi, kind = n, r
                break
        for rnd in range(self.a.rounds):
            self.round = rnd
            if hi is None:
                rows.append((self, rnd, lo, None, "answers at the search's ceiling"))
                break
            if rnd > 0:
                # the window of the last boundary, widened until its ends hold
                b = lo
                w = max(16, b // 8)
                lo2, hi2 = max(4, b - w), b + w
                while lo2 > 4 and self.probe(lo2) != "OK":
                    lo2 = max(4, lo2 - 2 * w)
                while True:
                    kind = self.probe(hi2)
                    if kind != "OK" or hi2 > 2 * CAP_LEVELS:
                        break
                    hi2 += 2 * w
                lo, hi = lo2, hi2
            lo, hi, kind = self.bisect(lo, hi, kind)
            rows.append((self, rnd, lo, hi, "time-capped at %d" % hi if kind == "T" else ""))
        if self.jvm:
            self.jvm.end()
        return rows


def run(a):
    shapes = []
    for line in open(a.shapes):
        f = line.rstrip("\n").split("\t")
        if f[0] != "shape":
            shapes.append((f[0], f[1]))
    if a.only_shape:
        shapes = [s for s in shapes if s[0] in a.only_shape]
    whats = SHIM if a.mode == "shim" else [d for d in DIALECTS if not a.only_dialect or d in a.only_dialect]
    os.makedirs(a.out, exist_ok=True)
    tag = a.tag or "%s.%s.%s" % (a.mode, a.state, a.thread)
    probes = open(os.path.join(a.out, tag + ".probes.tsv"), "a")
    cells = open(os.path.join(a.out, tag + ".cells.tsv"), "a")
    lock = threading.Lock()

    def log(c, n, phase, outcome, detail, ms):
        with lock:
            probes.write("\t".join(str(x) for x in (a.mode, a.state, a.thread, a.op if a.mode == "render" else "-",
                                                     c.shape, c.what, c.jvm_no, c.round, phase, n,
                                                     c.levels.get(n, "-"), outcome, str(detail).replace("\t", " "),
                                                     ms)) + "\n")
            probes.flush()

    work = queue.Queue()
    for jvm_no in range(a.jvms):
        for shape, key in shapes:
            for what in whats:
                work.put((shape, key, what, jvm_no))
    total = work.qsize()
    done = [0]
    heads = []

    def worker(w):
        while True:
            try:
                shape, key, what, jvm_no = work.get_nowait()
            except queue.Empty:
                return
            c = Cell(a, shape, key, what, jvm_no, w, log)
            try:
                rows = c.run()
            except Exception as e:  # a cell's failure is recorded, never dropped
                rows = [(c, -1, -1, -1, "DRIVER ERROR %r" % (e,))]
                if c.jvm:
                    c.jvm.end()
            with lock:
                if c.jvm and not heads:
                    heads.extend(c.jvm.head)
                for (c, rnd, lo, hi, note) in rows:
                    cells.write("\t".join(str(x) for x in (
                        a.mode, a.state, a.thread, a.op if a.mode == "render" else "-", c.shape, c.what, c.jvm_no, rnd,
                        lo, c.levels.get(lo, "-"), hi if hi is not None else "-",
                        c.levels.get(hi, "-") if hi is not None else "-", note, c.restarts)) + "\n")
                cells.flush()
                done[0] += 1
                if done[0] % 20 == 0 or done[0] == total:
                    print("%s %s: %d of %d cells" % (time.strftime("%H:%M:%S"), tag, done[0], total), flush=True)

    ts = [threading.Thread(target=worker, args=(w,)) for w in range(a.jobs)]
    for t in ts:
        t.start()
    for t in ts:
        t.join()
    with open(os.path.join(a.out, tag + ".head.txt"), "w") as h:
        h.write("\n".join(heads) + "\nargs %s\n" % (vars(a),))


def table(dirs):
    """One row per (mode, thread, op, shape, dialect-or-step): over every probe of every state, JVM and round, the
    deepest OK and the shallowest SOE, in the shape's levels and in levels of JSON."""
    ok = collections.defaultdict(lambda: (0, 0))
    soe = collections.defaultdict(lambda: (None, None))
    capped = collections.defaultdict(lambda: None)
    count = collections.Counter()
    keys = []
    for d in dirs:
        for f in sorted(os.listdir(d)):
            if not f.endswith(".probes.tsv"):
                continue
            for line in open(os.path.join(d, f)):
                f = line.rstrip("\n").split("\t")
                (mode, state, thread, op, shape, what, jvm, rnd, phase, n, levels, outcome) = f[:12]
                if phase == "init" or levels == "-":
                    continue
                k = (mode, thread, op, shape, what, state)
                if k not in count:
                    keys.append(k)
                count[k] += 1
                n, levels = int(n), int(levels)
                if outcome in ("A", "E") and n > ok[k][0]:
                    ok[k] = (n, levels)
                if outcome == "SOE" and (soe[k][0] is None or n < soe[k][0]):
                    soe[k] = (n, levels)
                if outcome in ("T", "LOAD") and (capped[k] is None or n < capped[k]):
                    capped[k] = n
    print("\t".join(["what is asked", "thread", "op", "shape", "dialect or step", "JVM state",
                     "deepest that ends properly: the shape's levels", "the same in levels of JSON",
                     "shallowest StackOverflowError: the shape's levels", "the same in levels of JSON",
                     "shallowest with no answer inside the time cap", "probes"]))
    for k in keys:
        print("\t".join(str(x) for x in (k[0], k[1], k[2], k[3], k[4], k[5], ok[k][0], ok[k][1],
                                          soe[k][0] if soe[k][0] is not None else "none seen",
                                          soe[k][1] if soe[k][1] is not None else "-",
                                          capped[k] if capped[k] is not None else "-", count[k])))


if __name__ == "__main__":
    if sys.argv[1] == "table":
        table(sys.argv[2:])
        sys.exit(0)
    p = argparse.ArgumentParser()
    p.add_argument("cmd")
    for name in ("java", "cp", "fuzz", "shapes", "out", "empty"):
        p.add_argument("--" + name, required=True)
    p.add_argument("--mode", default="render")
    p.add_argument("--state", default="jit")
    p.add_argument("--thread", default="platform")
    p.add_argument("--op", default="query.renderStatement")
    p.add_argument("--jvms", type=int, default=1)
    p.add_argument("--rounds", type=int, default=1)
    p.add_argument("--jobs", type=int, default=8)
    p.add_argument("--cap", type=int, default=120)
    p.add_argument("--warm", type=int, default=100)
    p.add_argument("--resolution", type=int, default=0)
    p.add_argument("--only-shape", action="append")
    p.add_argument("--only-dialect", action="append")
    p.add_argument("--tag")
    run(p.parse_args())
