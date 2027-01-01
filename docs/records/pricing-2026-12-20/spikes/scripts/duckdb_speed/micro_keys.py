"""A lookup whose key is computed from two tables (a day of one, a block number of the other): 20,000 rows x 9 blocks
into a table of 77,400; and 20,000 rows that index one long list instead. usage: micro_keys.py"""
import time
from common import session
c = session(1)
c.execute("CREATE TABLE o AS SELECT CAST(range AS INTEGER) AS id, CAST(range % 8600 AS INTEGER) AS day FROM range(0, 20000)")
c.execute("CREATE TABLE b AS SELECT CAST(range AS INTEGER) AS sb FROM range(0, 9)")
c.execute("CREATE TABLE g AS SELECT k * 100 + s AS gkey, k AS gday, s AS gsb, k * 0.5 AS v FROM range(0, 8600) a(k), range(0, 9) z(s)")
for name, q in {
    "no blocks, a join": "SELECT sum(v) FROM o JOIN (SELECT * FROM g WHERE gsb = 0) ON gday = o.day",
    "no blocks, one list indexed": "SELECT sum(vs[o.day + 1]) FROM o, (SELECT list(v ORDER BY gday) AS vs FROM g WHERE gsb = 0)",
    "key in the join's condition": "SELECT sum(v) FROM o, b JOIN g ON gkey = o.day * 100 + b.sb",
    "key made a column in a subquery": "SELECT sum(v) FROM (SELECT o.*, b.sb, o.day * 100 + b.sb AS k FROM o, b) q JOIN g ON gkey = q.k",
    "two conditions, one a table": "SELECT sum(v) FROM o, b JOIN g ON gday = o.day AND gsb = b.sb",
    "block unnested into the row first": "SELECT sum(v) FROM (SELECT *, unnest(range(0, 9)) AS sb FROM o) q JOIN g ON gkey = q.day * 100 + q.sb",
    "two lookups, key in the condition": "SELECT sum(g.v + h.v) FROM o, b JOIN g ON g.gkey = o.day * 100 + b.sb JOIN g h ON h.gkey = (o.day + 1) * 100 + b.sb",
    "two lookups, key a column": "SELECT sum(g.v + h.v) FROM (SELECT o.*, b.sb, o.day * 100 + b.sb AS k, (o.day + 1) * 100 + b.sb AS k2 FROM o, b) q JOIN g ON g.gkey = q.k JOIN g h ON h.gkey = q.k2"}.items():
    best = 1e9
    for _ in range(3):
        t0 = time.perf_counter(); r = c.execute(q).fetchone()[0]; best = min(best, time.perf_counter() - t0)
        if best > 5: break
    print("%-36s %7.3f s  %s" % (name, best, r))
