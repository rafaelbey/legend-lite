"""Where does the narrow fold's EUR_D time go? 100,000 quote sets, one thread: the fold with 0 to 4 Newton steps a knot."""
import os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import connect
import variants, fold2 as F2
c = connect(100000, 1)
for n, sql in variants.fold2():
    if n in ("zd", "z3", "knots_out"):
        continue
    c.execute("CREATE TEMP TABLE %s AS %s" % (n, sql))
def t(label, sql):
    best = 1e9
    for _ in range(2):
        t0 = time.perf_counter(); c.execute("CREATE OR REPLACE TEMP TABLE x AS " + sql); best = min(best, time.perf_counter() - t0)
    print("%-44s %.2f s" % (label, best))
for M in (0, 1, 2, 4):
    sql = F2.eur_d(M).replace(F2.NOCONV, "sv.x")   # timing only: fewer steps do not converge
    if M == 0:
        sql = sql.replace("list_reduce(range(0), lambda st, i:", "list_reduce(CAST([] AS INT[]), lambda st, i:")
    t("EUR_D fold, %d Newton steps a knot" % M, sql)
t("EUR_D fold, the state only (no lets)", "SELECT sid, list_reduce(KD, lambda ac, kn: {x: ac.x, zp: ac.x, zpp: ac.zp, ps: ac.ps, qp: qdl[kn.k], zs: list_append(ac.zs, ac.x)}, "
  "{x: qdl[1], zp: 0.0E0, zpp: 0.0E0, ps: 1.0E0, qp: qdl[1], zs: [0.0E0]}).zs AS zs0 FROM qw CROSS JOIN (SELECT list(d ORDER BY d.k) AS KD FROM kdl d)")
t("EUR_D fold, state, no zs list", "SELECT sid, list_reduce(KD, lambda ac, kn: {x: ac.x + 1.0E0, zp: ac.x, zpp: ac.zp, ps: ac.ps, qp: qdl[kn.k]}, "
  "{x: qdl[1], zp: 0.0E0, zpp: 0.0E0, ps: 1.0E0, qp: qdl[1]}).x AS z FROM qw CROSS JOIN (SELECT list(d ORDER BY d.k) AS KD FROM kdl d)")
