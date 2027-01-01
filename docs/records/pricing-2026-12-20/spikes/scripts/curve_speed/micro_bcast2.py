"""1.1M rows each joined to its knot's row of 200 structural columns (11 rows): what the join itself costs, hash join vs
a one-row side (all rows the same knot), measured against the same sum with no join at all."""
import time, duckdb
c = duckdb.connect(); c.execute("SET disabled_optimizers = 'projection_pullup'"); c.execute("SET threads = 1")
c.execute("CREATE TABLE w AS SELECT CAST(i AS BIGINT) AS sid, 5 AS k, random() AS x FROM range(1100000) t(i)")
c.execute("CREATE TABLE s AS SELECT k, " + ", ".join("random() AS c%d" % j for j in range(200)) + " FROM range(1, 12) t(k)")
c.execute("CREATE TABLE wide AS SELECT w.*, " + ", ".join("s.c%d" % j for j in range(200)) + " FROM w JOIN s ON w.k = s.k")
use = " + ".join("c%d" % j for j in range(200))
for name, src in (("no join (stored wide)", "wide"), ("hash join on k", "(SELECT w.x, s.* FROM w JOIN s ON w.k = s.k)"),
                  ("one-row side", "(SELECT w.x, s.* FROM w, (SELECT * FROM s WHERE k = 5) s)"),
                  ("one-row side, by subquery", "(SELECT w.x, s.* FROM w, (SELECT * FROM s WHERE k = (SELECT max(k) FROM w)) s)")):
    sql = "SELECT sum(%s) FROM %s" % (use, src)
    best = 1e9
    for _ in range(3):
        t0 = time.perf_counter(); r = c.execute(sql).fetchone(); best = min(best, time.perf_counter() - t0)
    print("%-28s %.3f s  %.8g" % (name, best, r[0]))
