"""What makes a list_reduce over wide knot rows slow? 100,000 rows, a fold over 11 constant structs of W fields, the
state {x}; the body (a) reads 3 fields, no inner lambda; (b) one inner lambda (a let) that reads the knot inside it;
(c) one inner lambda that reads only its own value; (d) like (b), the knot narrowed to 3 fields first."""
import time, duckdb
c = duckdb.connect(); c.execute("SET threads = 1")
c.execute("CREATE TABLE w AS SELECT i AS sid, 0.02E0 + CAST(i % 100 AS DOUBLE) * 1.0E-5 AS q FROM range(100000) t(i)")
for W in (3, 40, 246):
    c.execute("CREATE OR REPLACE TABLE kt AS SELECT k, " + ", ".join("CAST(k AS DOUBLE) * %d.0E-3 AS f%d" % (j, j) for j in range(1, W + 1)) + " FROM range(1, 12) t(k)")
    src = "w CROSS JOIN (SELECT list(t ORDER BY t.k) AS KL FROM kt t)"
    bodies = {
        "a no inner lambda": "{x: ac.x + kn.f1 * ac.x + kn.f2 - kn.f3}",
        "b let reads knot": "list_transform([kn.f1 * ac.x], lambda v: {x: ac.x + v + kn.f2 - kn.f3})[1]",
        "c let reads own": "list_transform([ac.x + kn.f1 * ac.x + kn.f2 - kn.f3], lambda v: {x: v})[1]",
        "d narrowed first": "list_transform([{a: kn.f1, b: kn.f2, c: kn.f3, x: ac.x}], lambda g: list_transform([g.a * g.x], lambda v: {x: g.x + v + g.b - g.c})[1])[1]",
    }
    for name, body in bodies.items():
        sql = "SELECT sum(r.x) FROM (SELECT list_reduce(KL, lambda ac, kn: %s, {x: q}) AS r FROM %s)" % (body, src)
        best = 1e9
        for _ in range(3):
            t0 = time.perf_counter(); r = c.execute(sql).fetchone(); best = min(best, time.perf_counter() - t0)
        print("W %3d  %-20s %.3f s  %.12g" % (W, name, best, r[0]))
