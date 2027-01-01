"""A recursive CTE's cost by row width, every column kept (stored as a table, as the bench does): 100k rows, 12 rounds."""
import time, duckdb
c = duckdb.connect()
c.execute("SET disabled_optimizers = 'projection_pullup'")
c.execute("CREATE TABLE seed AS SELECT CAST(i AS BIGINT) AS sid FROM range(100000) t(i)")
c.execute("CREATE TABLE side AS SELECT CAST(i AS BIGINT) * 100 + k AS key, random() AS q FROM range(100000) t(i), range(1, 13) s(k)")
for T in (1, 4):
    c.execute("SET threads = %d" % T)
    for ncol in (2, 10, 20, 40):
        for join in (False, True):
            cols = ", ".join("CAST(sid AS DOUBLE) AS d%d" % i for i in range(ncol))
            rcols = ", ".join("w.d%d + %s AS d%d" % (i, "e.q" if join else "1.0E0", i) for i in range(ncol))
            src = "w JOIN side e ON w.sid * 100 + w.k = e.key" if join else "w"
            sql = ("CREATE OR REPLACE TEMP TABLE r AS WITH RECURSIVE w AS (SELECT sid, 1 AS k, %s FROM seed UNION ALL"
                   " SELECT w.sid, w.k + 1, %s FROM %s WHERE w.k < 12) SELECT * FROM w") % (cols, rcols, src)
            best = 1e9
            for _ in range(3):
                t0 = time.perf_counter(); c.execute(sql); best = min(best, time.perf_counter() - t0)
            n = c.execute("SELECT count(*) FROM r").fetchone()[0]
            print("threads %d, %2d doubles, %-12s: %.3f s  (%d rows)" % (T, ncol, "key join" if join else "no join", best, n))
