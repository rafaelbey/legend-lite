"""Ways to write "divide, and raise where the divisor is zero", 4 million rows, one thread: of two columns, and of two
polynomials, which a check writes out once more. DuckDB itself answers 1/0 with infinity. usage: micro_checks.py"""
import time
from common import session
c = session(1)
c.execute("CREATE TABLE t AS SELECT CAST(range % 97 AS DOUBLE) + 1 AS x, CAST(range % 13 AS DOUBLE) + 2 AS y FROM range(0, 4000000)")
def poly(cs):
    e = "%r" % cs[0]
    for k in cs[1:]: e = "(%s * (y * 0.01E0) + %r)" % (e, k)
    return e
for name, n, d in (("columns", "x", "y"), ("polynomials", poly([2509.0, 33430.5, 67265.7, 45921.9, 13731.6, 1971.5, 133.1, 3.3]), poly([5226.4, 28729.0, 39307.8, 21213.7, 5394.1, 687.1, 42.3, 1.0]))):
    base = None
    for form in ("n / d", "CASE WHEN d = 0 THEN error('zero') ELSE n / d END", "CASE WHEN d <> 0 THEN n / d ELSE error('zero') END", "coalesce(n / nullif(d, 0), error('zero'))",
            "n / coalesce(nullif(d, 0), error('zero'))", "n / d + CASE WHEN d = 0 THEN error('zero') ELSE 0.0E0 END"):
        q = "SELECT sum(%s) FROM t" % "".join({"n": "(%s)" % n, "d": "(%s)" % d}.get(w, w) for w in __import__("re").split(r"\b([nd])\b", form))
        best = 1e9
        for _ in range(5):
            t0 = time.perf_counter(); c.execute(q).fetchone(); best = min(best, time.perf_counter() - t0)
        base = base or best
        print("%-12s %-58s %5.1f ns a row more" % (name, form, (best - base) / 4e6 * 1e9), flush=True)
