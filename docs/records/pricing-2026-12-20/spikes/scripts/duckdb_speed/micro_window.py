"""A window over the rows a list made, partitioned by the row each came from (1.8 million rows, 100,000 groups): the
forms that give each group's largest value, and each row's next value. usage: micro_window.py [threads,threads]"""
import sys, time
from common import session
MAKE = """CREATE TABLE t AS SELECT CAST(range AS INTEGER) AS trade, CAST(1 + range % 2 AS INTEGER) AS leg, DATE '2030-01-01' + CAST(range % 97 AS INTEGER) AS d,
  CAST(8 + range % 21 AS INTEGER) AS n, 'MF' AS b, 1.5 * range AS x, 2.5 * range AS y FROM range(0, 100000)"""
ROWS = "(SELECT trade, leg, d, b, x, y, unnest(range(1, n + 1)) AS k FROM t)"
NARROW = "(SELECT trade, leg, unnest(range(1, n + 1)) AS k FROM t)"
END = "SELECT sum(x + y + m + leg), count(d), max(b) FROM "
FORMS = {
    "no window": END + "(SELECT *, k AS m FROM %s)" % ROWS,
    "max over (two keys)": END + "(SELECT *, max(k) OVER (PARTITION BY trade, leg) AS m FROM %s)" % ROWS,
    "max over (one key)": END + "(SELECT *, max(k) OVER (PARTITION BY trade) AS m FROM %s)" % ROWS,
    "max by group and join": END + "(SELECT r.*, m FROM %s r JOIN (SELECT trade, leg, max(k) AS m FROM %s GROUP BY trade, leg) g USING (trade, leg))" % (ROWS, NARROW),
    "max of the list, before unnest": END + "(SELECT *, unnest(l) AS k FROM (SELECT *, list_max(l) AS m FROM (SELECT *, range(1, n + 1) AS l FROM t)))",
    "lead over (two keys)": END + "(SELECT *, lead(k) OVER (PARTITION BY trade, leg ORDER BY k) AS m FROM %s)" % ROWS,
    "lead over, rows narrow": "SELECT sum(m), count(*) FROM (SELECT leg, lead(k) OVER (PARTITION BY trade, leg ORDER BY k) AS m FROM %s)" % NARROW,
    "next of the list, two unnests": END + "(SELECT *, unnest(l) AS k, unnest(l[2:]) AS m FROM (SELECT *, range(1, n + 1) AS l FROM t))",
}
threads = [int(t) for t in (sys.argv[1] if len(sys.argv) > 1 else "1,4").split(",")]
cs = [session(t) for t in threads]
for c in cs: c.execute(MAKE)
for name, sql in FORMS.items():
    out = []
    for c in cs:
        best = 1e9
        for _ in range(4):
            t0 = time.perf_counter(); r = c.execute(sql).fetchall(); best = min(best, time.perf_counter() - t0)
        out.append("%.3f s" % best)
    print("%-34s %s   %s" % (name, "  ".join(out), r[0][:2]))
