"""A day's value for 3.2 million coupons, one thread: by a join on a whole-number key, whose keys lie close or far apart,
or by indexing one long list. usage: micro_lookup.py"""
import time
from common import session
c = session(1)
c.execute("CREATE TABLE cp AS SELECT CAST(1 + hash(range) % 3 AS INTEGER) AS cid, CAST(hash(range * 7) % 8600 AS INTEGER) AS k FROM range(0, 3200000)")
c.execute("CREATE TABLE g AS SELECT cid, k, cid * 100000 + k AS near, cid * 100000000 + k AS far, exp(-k * 0.0001 * cid) AS df FROM range(1, 4) a(cid), range(0, 8600) b(k)")
c.execute("CREATE TABLE one_list AS SELECT list(df ORDER BY near) AS dfs FROM g")
c.execute("CREATE TABLE lists AS SELECT cid, list(df ORDER BY k) AS dfs FROM g GROUP BY cid")
def ns(q, rows, repeats=5):
    best = 1e9
    for _ in range(repeats):
        t0 = time.perf_counter(); c.execute(q).fetchone(); best = min(best, time.perf_counter() - t0)
    return best / rows * 1e9
nothing = ns("SELECT sum(cid * 100000 + k) FROM cp", 3.2e6)
for name, q in {
    "a join, the keys within a million": "SELECT sum(df) FROM (SELECT cid * 100000 + k AS kk FROM cp) JOIN g ON near = kk",
    "a join, the keys spread out": "SELECT sum(df) FROM (SELECT cid * 100000000 + k AS kk FROM cp) JOIN g ON far = kk",
    "a left join, the keys within a million": "SELECT sum(df) FROM (SELECT cid * 100000 + k AS kk FROM cp) LEFT JOIN g ON near = kk",
    "one list, indexed": "SELECT sum(dfs[(cid - 1) * 8600 + k + 1]) FROM cp, one_list"}.items():
    print("%-40s %8.1f ns a row" % (name, ns(q, 3.2e6) - nothing), flush=True)
print("%-40s %8.1f ns a row" % ("a list a curve, joined, then indexed", ns("SELECT sum(dfs[k + 1]) FROM (SELECT * FROM cp LIMIT 20000) JOIN lists USING (cid)", 2e4, 1)))
