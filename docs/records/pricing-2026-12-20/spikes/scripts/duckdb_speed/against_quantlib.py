"""The hand-written answers against QuantLib's own (data/*_expected.txt, *_ref_*.txt): the worst difference of each, on
the trades QuantLib priced. usage: against_quantlib.py"""
import os
import numpy as np
import monte_carlo, options, swaps, trees
from common import DATA, session
def answer(m, version):
    tables, make = m.VERSIONS[version]
    c = session(4); tables(c)
    return c.execute(make()).fetchall()
def lines(file):
    return [l.strip().split(",") for l in open(os.path.join(DATA, file)) if l.strip()]
def compare(name, got, want):
    keys = [k for k in want if k in got]
    worst = max(keys, key=lambda k: abs(got[k] - want[k]))
    print("%-40s %5d of QuantLib's %5d, worst |difference| %.1e (of %.6g)" % (name, len(keys), len(want), abs(got[worst] - want[worst]), want[worst]))
book = lambda f: {int(q[2]): float(q[3]) for q in lines(f) if q[:2] == ["LINEAR_ZERO", "FLAT_FWD"]}
compare("options", dict(answer(options, "split")), book("opt_expected.txt") | {int(a): float(b) for a, b in lines("opt_scaled_expected.txt")})
compare("swaps", dict(answer(swaps, "hand")), book("lr_expected.txt") | {int(a): float(b) for a, b in lines("lr_scaled_expected.txt")})
q = lines("risk_expected.txt")
compare("89 scenarios", {(s, t): v for s, t, v in answer(swaps, "scenarios_30")}, {(int(a[0]), int(a[1])): float(a[2]) for a in q})
q = [a[2:] for a in lines("risk_deltas.txt") if a[:2] == ["LINEAR_ZERO", "FLAT_FWD"]]
got = {(t, c, p): v for t, c, p, v in answer(swaps, "deltas_hand") if t < 100}
want = {(int(a[0]), a[1], a[2]): float(a[3]) for a in q}
top = {t: max(abs(v) for k, v in want.items() if k[0] == t) for t, _, _ in want}
compare("deltas, over each trade's largest", {k: v / top[k[0]] for k, v in got.items()}, {k: v / top[k[0]] for k, v in want.items() if k in got})
print("   the largest QuantLib delta absent from the SQL's answer: %.1e" % max(abs(float(a[3])) for a in q if (int(a[0]), a[1], a[2]) not in got))
one = lambda f: dict(enumerate(float(x) for x in lines(f)[0]))
compare("American puts", dict(answer(trees, "put_10x5_once")), one("tree_ref_100x1000.txt"))
compare("Bermudan swaptions", dict(answer(trees, "swaption_10x5")), one("hw_ref_100x600.txt"))
w = one("mc_ref_1000000.txt")   # numpy's European, geometric and arithmetic
ari, geo = answer(monte_carlo, "as_blocks")[0]
compare("Monte Carlo (against numpy)", {0: answer(monte_carlo, "eu_blocks")[0][0], 1: geo, 2: ari}, {k: w[k] for k in range(3)})
