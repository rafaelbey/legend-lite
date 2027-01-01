"""Does a knot row of lists cost less than one of scalars inside list_reduce with inner lambdas? 100,000 rows, a fold
over 11 constant structs; the same 240 values as 240 scalar fields or as 12 lists of 20; the body has one inner lambda."""
import time, duckdb
c = duckdb.connect(); c.execute("SET threads = 1")
c.execute("CREATE TABLE w AS SELECT i AS sid, 0.02E0 + CAST(i % 100 AS DOUBLE) * 1.0E-5 AS q FROM range(100000) t(i)")
c.execute("CREATE TABLE ks AS SELECT k, " + ", ".join("CAST(k AS DOUBLE) * %d.0E-3 AS f%d" % (j, j) for j in range(1, 241)) + " FROM range(1, 12) t(k)")
c.execute("CREATE TABLE kl AS SELECT k, " + ", ".join("list_transform(range(20), lambda i: CAST(k AS DOUBLE) * (%d + i) * 1.0E-3) AS l%d" % (20 * g, g) for g in range(12)) + " FROM range(1, 12) t(k)")
cases = {
    "240 scalars, no inner": ("ks", "{x: ac.x + kn.f1 * ac.x + kn.f2 - kn.f3}"),
    "240 scalars, inner let": ("ks", "list_transform([ac.x + kn.f1 * ac.x], lambda v: {x: v + kn.f2 - kn.f3})[1]"),
    "12 lists, no inner": ("kl", "{x: ac.x + kn.l0[1] * ac.x + kn.l0[2] - kn.l0[3]}"),
    "12 lists, inner let": ("kl", "list_transform([ac.x + kn.l0[1] * ac.x], lambda v: {x: v + kn.l0[2] - kn.l0[3]})[1]"),
    "12 lists, 20-term sum": ("kl", "{x: ac.x + 1.0E-3 * list_sum(list_transform(kn.l0, lambda b: exp(0.0E0 - b * ac.x)))}"),
}
for name, (t, body) in cases.items():
    sql = "SELECT sum(r.x) FROM (SELECT list_reduce(KL, lambda ac, kn: %s, {x: q}) AS r FROM w CROSS JOIN (SELECT list(t ORDER BY t.k) AS KL FROM %s t))" % (body, t)
    best = 1e9
    for _ in range(3):
        t0 = time.perf_counter(); r = c.execute(sql).fetchone(); best = min(best, time.perf_counter() - t0)
    print("%-26s %.3f s  %.12g" % (name, best, r[0]))
