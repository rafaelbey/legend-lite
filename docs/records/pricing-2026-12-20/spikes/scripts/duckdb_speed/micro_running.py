"""Running totals: 60,000 rows in 3,000 groups of 20, for 1 and for 60 columns, in the forms DuckDB has.
usage: micro_running.py [threads]"""
import sys, time
from common import session
c = session(int(sys.argv[1]) if len(sys.argv) > 1 else 1)
K = 60
c.execute("CREATE TABLE t AS SELECT CAST(range // 20 AS INTEGER) AS g, CAST(range %% 20 AS INTEGER) AS n, %s FROM range(0, 60000)" % ", ".join("(range + %d) * 1e-7 AS x%d" % (i, i) for i in range(K)))
def forms(k):
    over = lambda spec: "SELECT %s FROM (SELECT %s FROM t WINDOW w AS (%s))" % (", ".join("sum(y%d)" % i for i in range(k)), ", ".join("sum(x%d) OVER w AS y%d" % (i, i) for i in range(k)), spec)
    return {
        "window, frame to 1 preceding": over("PARTITION BY g ORDER BY n ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING"),
        "window, ROWS to current row": over("PARTITION BY g ORDER BY n ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW"),
        "window, default frame": over("PARTITION BY g ORDER BY n"),
        "window, whole group (no order)": over("PARTITION BY g"),
        "no partition: order by g, n": over("ORDER BY g, n ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW"),
        "no partition, no order (rows as they lie)": over("ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW"),
        "join to the earlier rows and group": "SELECT %s FROM (SELECT a.g, a.n, %s FROM t a JOIN t b ON b.g = a.g AND b.n <= a.n GROUP BY a.g, a.n)" % (", ".join("sum(y%d)" % i for i in range(k)), ", ".join("sum(b.x%d) AS y%d" % (i, i) for i in range(k))),
        "unnest the later places and group": "SELECT %s FROM (SELECT g, m, %s FROM (SELECT *, unnest(range(n, 20)) AS m FROM t) GROUP BY g, m)" % (", ".join("sum(y%d)" % i for i in range(k)), ", ".join("sum(x%d) AS y%d" % (i, i) for i in range(k))),
    }
for k in (1, K):
    print("%d column%s" % (k, "s"[:k > 1]))
    for name, q in forms(k).items():
        best = 1e9
        for _ in range(3):
            t0 = time.perf_counter(); r = c.execute(q).fetchone(); best = min(best, time.perf_counter() - t0)
        print("  %-42s %7.1f ms  %6.0f ns a value  %.6f" % (name, best * 1e3, best * 1e9 / 60000 / k, r[0]))
