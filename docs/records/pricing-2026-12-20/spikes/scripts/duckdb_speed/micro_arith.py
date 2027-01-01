"""What arithmetic on DOUBLE columns costs, a row and operation: 1 million rows, the same step nested 20 times.
usage: micro_arith.py"""
import time
from common import session
c = session(1)
c.execute("CREATE TABLE t AS SELECT range * 1e-6 AS a, 1.0 - range * 1e-6 AS b, 0.5 + range * 1e-7 AS k FROM range(0, 1000000)")
FORMS = {"copy": "a", "a * 0.5": "a * 0.5E0", "a + b": "a + b * 0.0E0", "a * p + b * q": "a * 0.5E0 + b * 0.4E0", "greatest(a, b)": "greatest(a, b)",
    "CASE WHEN a > b": "CASE WHEN a > b THEN a ELSE b END", "a + (b - a) * p": "a + (b - a) * 0.4E0", "greatest of the step": "greatest(k - b * 0.9E0, a * 0.5E0 + b * 0.4E0)",
    "exp(-a)": "exp(-a)", "(a + b + abs(a - b)) / 2": "(a + b + abs(a - b)) * 0.5E0"}
base = None
for name, f in FORMS.items():
    q = "SELECT a, b, k FROM t"
    for _ in range(20): q = "SELECT %s AS a, b + 1e-9 AS b, k FROM (%s)" % (f, q)
    q = "SELECT sum(a), sum(b) FROM (%s)" % q
    best = 1e9
    for _ in range(4):
        t0 = time.perf_counter(); c.execute(q).fetchall(); best = min(best, time.perf_counter() - t0)
    base = base or best
    print("%-26s %5.2f ns a row" % (name, (best - base) * 1e9 / 2e7))
