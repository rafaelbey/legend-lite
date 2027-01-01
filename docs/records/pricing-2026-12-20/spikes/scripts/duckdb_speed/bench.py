"""Times versions of one spike's SQL and checks every answer against the first version's.
usage: bench.py <options|monte_carlo|trees|swaps|swaps_roll> <version,version...> [threads,threads] [repeats]
Versions are the module's VERSIONS. They take turns, so that a slow minute of the machine meets them all, in one DuckDB per
set of tables; a time is the statement and the fetch of its answer."""
import importlib, os, sys, time
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import session

def run(versions, threads, repeats):
    """each version's times and answer; versions: name to (tables, SQL)"""
    open_ = {}
    for tables, _ in versions.values():
        if tables not in open_: open_[tables] = session(threads); tables(open_[tables])
    times, answers = {name: [] for name in versions}, {}
    for _ in range(repeats):
        for name, (tables, sql) in versions.items():
            t0 = time.perf_counter()
            answers[name] = list(open_[tables].execute(sql).fetchnumpy().values())   # masked where null
            times[name].append(time.perf_counter() - t0)
    for c in open_.values(): c.close()
    return times, answers

def diff(ref, got):
    """the worst difference, relative to the column's largest value; the keys must be the same"""
    worst = 0.0
    for a, b in zip(ref, got, strict=True):
        if len(a) != len(b): return "%d ROWS, NOT %d" % (len(b), len(a))
        if np.ma.getmaskarray(a).any() or np.ma.getmaskarray(b).any(): return "NULLS"
        a, b = np.asarray(a), np.asarray(b)
        if a.dtype.kind in "fO" and b.dtype.kind in "fO" and not isinstance(a[0], str):
            if not (np.isfinite(a.astype(float)).all() and np.isfinite(b.astype(float)).all()): return "NOT FINITE"
            worst = max(worst, float(np.max(np.abs(a.astype(float) - b.astype(float))) / np.max(np.abs(a.astype(float)))))
        elif not np.array_equal(a, b): return "KEYS DIFFER"
    return "%.1e" % worst

if __name__ == "__main__":
    m = importlib.import_module(sys.argv[1])
    threads = [int(t) for t in (sys.argv[3] if len(sys.argv) > 3 else "1,4").split(",")]
    repeats = int(sys.argv[4]) if len(sys.argv) > 4 else 3
    versions = {name: (m.VERSIONS[name][0], m.VERSIONS[name][1]()) for name in sys.argv[2].split(",")}
    cells, off, ref = {name: [] for name in versions}, {name: [] for name in versions}, {}
    for t in threads:
        times, answers = run(versions, t, repeats)
        for name, (tables, _) in versions.items():
            cells[name].append("%d thread%s %.3f s (to %.3f)" % (t, "s"[:t > 1], min(times[name]), max(times[name])))
            off[name].append(diff(ref.setdefault(tables, answers[name]), answers[name]))
            rows = len(answers[name][0])
    for name, (_, sql) in versions.items():
        print("%-20s %6d chars  %s; off by %s" % (name, len(sql), ", ".join(cells[name]), " and ".join(off[name])), flush=True)
    print("%d rows" % rows)
