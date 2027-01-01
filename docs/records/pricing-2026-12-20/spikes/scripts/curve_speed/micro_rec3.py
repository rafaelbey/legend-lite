"""Where does REC_CTE's time go? The same 10-column state with a light step vs a heavy step (many exp columns made and
dropped inside the round), profiled."""
import json, os, time, duckdb
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import OUT
PROF = os.path.join(OUT, "micro_prof.json")
c = duckdb.connect(); c.execute("SET disabled_optimizers = 'projection_pullup'"); c.execute("SET threads = 4")
c.execute("CREATE TABLE seed AS SELECT CAST(i AS BIGINT) AS sid FROM range(100000) t(i)")
c.execute("CREATE TABLE side AS SELECT CAST(i AS BIGINT) * 100 + k AS key, random() AS q FROM range(100000) t(i), range(1, 13) s(k)")
cols = ", ".join("CAST(sid AS DOUBLE) * 1e-6 AS d%d" % i for i in range(8))
def step(heavy):
    if not heavy:
        return "SELECT w.sid, w.k + 1 AS k, " + ", ".join("w.d%d + e.q AS d%d" % (i, i) for i in range(8)) + " FROM w JOIN side e ON w.sid * 100 + w.k = e.key WHERE w.k < 12"
    inner = "SELECT w.*, e.q, " + ", ".join("exp(0.0E0 - (w.d%d * %d.0E0 + e.q)) AS e%d" % (i % 8, i, i) for i in range(60)) + " FROM w JOIN side e ON w.sid * 100 + w.k = e.key WHERE w.k < 12"
    return "SELECT sid, k + 1 AS k, " + ", ".join("d%d + %s AS d%d" % (i, " + ".join("e%d" % j for j in range(i, 60, 8)), i) for i in range(8)) + " FROM (%s)" % inner
for heavy in (False, True):
    sql = "CREATE OR REPLACE TEMP TABLE r AS WITH RECURSIVE w AS (SELECT sid, 1 AS k, %s FROM seed UNION ALL %s) SELECT * FROM w" % (cols, step(heavy))
    c.execute(sql)
    t0 = time.perf_counter(); c.execute(sql); wall = time.perf_counter() - t0
    c.execute("PRAGMA enable_profiling = 'json'"); c.execute("PRAGMA profiling_output = '%s'" % PROF)
    c.execute(sql); c.execute("PRAGMA disable_profiling")
    p = json.load(open(PROF))
    ops = []
    def walk(n):
        ops.append((n.get("timing", 0), n.get("name", "").strip(), n.get("intermediate_rows")))
        for ch in n.get("children", []): walk(ch)
    for ch in p["operator"]: walk(ch)
    print("heavy" if heavy else "light", "wall %.3f s, cpu %.3f s" % (wall, p["query"]["cpu_time"]))
    for t, nm, r in sorted(ops, reverse=True)[:6]:
        print("   %.3f %-16s %s" % (t, nm, r))
