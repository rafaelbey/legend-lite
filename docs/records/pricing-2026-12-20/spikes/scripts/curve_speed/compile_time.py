"""How long DuckDB takes to plan the unrolled statements (no rows), and which optimizer passes cost most."""
import json, os, time, duckdb
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import OUT
import unrolled as U
st = dict(U.statements())
c = duckdb.connect(); c.execute("SET disabled_optimizers = 'projection_pullup'")
c.execute("CREATE TABLE qw AS SELECT 0 AS sid, " + ", ".join("1.0E0 AS qd_%d" % k for k in range(1, 13)) + ", " + ", ".join("1.0E0 AS q3_%d" % k for k in range(1, 12)) + " LIMIT 0")
c.execute("CREATE TABLE zw AS SELECT * FROM (%s) LIMIT 0" % st["zw"])
for name in ("zw", "yw"):
    sql = st[name]
    best = 1e9
    for _ in range(3):
        t0 = time.perf_counter(); c.execute("EXPLAIN " + sql); best = min(best, time.perf_counter() - t0)
    print("%s: %d chars, EXPLAIN %.3f s" % (name, len(sql), best))
    c.execute("PRAGMA enable_profiling = 'json'"); c.execute("PRAGMA profiling_output = '%s'" % os.path.join(OUT, "cprof.json"))
    c.execute("SET profiling_mode = 'detailed'")
    c.execute("CREATE OR REPLACE TABLE t_%s AS SELECT * FROM (%s) LIMIT 0" % (name, sql))
    c.execute("PRAGMA disable_profiling")
    p = json.load(open(os.path.join(OUT, "cprof.json")))
    flat = {}
    def walk(d, pre=""):
        for k, v in d.items():
            if isinstance(v, dict): walk(v, pre + k + ".")
            elif isinstance(v, (int, float)) and not isinstance(v, bool): flat[pre + k] = v
    walk(p)
    items = sorted(((v, k) for k, v in flat.items() if "row" not in k.lower() and "card" not in k.lower()), reverse=True)[:14]
    print("   " + ", ".join("%s %.3f" % (k, v) for v, k in items))
