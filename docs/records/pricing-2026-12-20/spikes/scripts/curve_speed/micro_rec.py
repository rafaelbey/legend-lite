"""How much does a recursive CTE cost a round, by row width and thread count: 100k rows, 12 rounds, trivial work."""
import sys, time, duckdb
c = duckdb.connect()
c.execute("SET disabled_optimizers = 'projection_pullup'")
c.execute("CREATE TABLE seed AS SELECT CAST(i AS BIGINT) AS sid FROM range(100000) t(i)")
for T in (1, 4):
    c.execute("SET threads = %d" % T)
    for ncol in (2, 6, 10, 20):
        cols = ", ".join("CAST(sid AS DOUBLE) AS d%d" % i for i in range(ncol))
        rcols = ", ".join("w.d%d + 1.0E0 AS d%d" % (i, i) for i in range(ncol))
        for key in (False, True):
            if key:
                sql = ("WITH RECURSIVE w USING KEY (sid, k) AS (SELECT sid, 1 AS k, %s FROM seed UNION SELECT w.sid, w.k + 1, %s FROM w WHERE w.k < 12)"
                       " SELECT count(*), sum(d0) FROM w") % (cols, rcols)
            else:
                sql = ("WITH RECURSIVE w AS (SELECT sid, 1 AS k, %s FROM seed UNION ALL SELECT w.sid, w.k + 1, %s FROM w WHERE w.k < 12)"
                       " SELECT count(*), sum(d0) FROM w") % (cols, rcols)
            best = 1e9
            for _ in range(3):
                t0 = time.perf_counter(); r = c.execute(sql).fetchone(); best = min(best, time.perf_counter() - t0)
            print("threads %d, %2d doubles, %-9s: %.3f s  %s" % (T, ncol, "USING KEY" if key else "UNION ALL", best, r))
