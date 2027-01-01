"""Is a fold inside one row fast in DuckDB? 100k rows, each runs 69 Newton-like steps (23 knots x 3) with 7 exp terms,
as (a) list_reduce over a constant list of steps with a struct accumulator, (b) the same steps unrolled as nested
projections. Same arithmetic; compare the time."""
import time, duckdb
c = duckdb.connect(); c.execute("SET threads = 1")
c.execute("CREATE TABLE w AS SELECT i AS sid, 0.02E0 + CAST(i % 100 AS DOUBLE) * 1.0E-5 AS q FROM range(100000) t(i)")
N, J = 69, 7
steps = [[0.25 * (j + 1) * (1 + 0.01 * s) for j in range(J)] for s in range(N)]
lst = "[" + ", ".join("{%s}" % ", ".join("b%d: %rE0" % (j, v) for j, v in enumerate(st)) for st in steps) + "]"
f = " + ".join("exp(0.0E0 - s.b%d * acc.x)" % j for j in range(J)) + " - %rE0" % (J * 0.97)
fp = " + ".join("(0.0E0 - s.b%d * exp(0.0E0 - s.b%d * acc.x))" % (j, j) for j in range(J))
red = "SELECT sum(r.x) FROM (SELECT list_reduce(%s, lambda acc, s: {x: acc.x - (%s) / (%s)}, {x: q}) AS r FROM w)" % (lst, f, fp)
q = "SELECT q AS x FROM w"
for s, st in enumerate(steps):
    es = ", ".join("exp(0.0E0 - %rE0 * x) AS e%d" % (v, j) for j, v in enumerate(st))
    q = "SELECT x - (%s - %rE0) / (%s) AS x FROM (SELECT x, %s FROM (%s))" % (
        " + ".join("e%d" % j for j in range(J)), J * 0.97, " + ".join("(0.0E0 - %rE0 * e%d)" % (v, j) for j, v in enumerate(st)), es, q)
unr = "SELECT sum(x) FROM (%s)" % q
for name, sql in (("list_reduce", red), ("unrolled", unr)):
    best = 1e9
    for _ in range(3):
        t0 = time.perf_counter(); r = c.execute(sql).fetchone(); best = min(best, time.perf_counter() - t0)
    t0 = time.perf_counter(); c.execute("EXPLAIN " + sql); pt = time.perf_counter() - t0
    print("%-12s %.3f s (planning %.3f s)  %.15g" % (name, best, pt, r[0]))
