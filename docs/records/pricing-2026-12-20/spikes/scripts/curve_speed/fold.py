"""Fold in a row: no recursion. One row per quote set; each curve is one list_reduce over its knots' rows (a constant
list of structs, made in SQL from the same knot tables as lean6n), the state a struct; each knot's M Newton steps an
inner list_reduce. A value read more than once is bound once by a one-element list_transform (a let). The arithmetic is
lean6n's, term for term and in the same order."""
import os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import variants as V

ERR = V.ERR
NOCONV = V.NOCONV
J20 = range(1, 21)

def let(value, name, body):
    """body with name bound once to value."""
    return "list_transform([%s], lambda %s: %s)[1]" % (value, name, body)

def struct(fields):
    return "{" + ", ".join("%s: %s" % (n, v) for n, v in fields) + "}"

def newton(M, slots, coef, b, x0, unroll=False):
    """M Newton steps from x0 ({x, conv}), as lean6n's 'none' mode: every step computed, a converged x kept.
    coef: the struct name holding c_j, p_j, k0, k1, ps (ps the state's); b: the struct holding b_j."""
    def step(s):
        es = struct([("e_%d" % j, "CASE WHEN %s.c_%d <> 0.0E0 THEN %s.c_%d * exp(0.0E0 - (%s.p_%d + %s.b_%d * %s.x)) ELSE 0.0E0 END"
                      % (coef, j, coef, j, coef, j, b, j, s)) for j in slots])
        f = "%s.k0 + %s.k1 * %s.ps + %s" % (coef, coef, coef, " + ".join("ev.e_%d" % j for j in slots))
        fp = " + ".join("(0.0E0 - %s.b_%d * ev.e_%d)" % (b, j, j) for j in slots)
        dl = "CASE WHEN %s.conv THEN 0.0E0 WHEN fv.fp = 0 THEN %s ELSE fv.f / fv.fp END" % (s, ERR)
        nxt = struct([("x", "CASE WHEN %s.conv THEN %s.x ELSE %s.x - dv END" % (s, s, s)), ("conv", "%s.conv OR abs(dv) <= 1.0E-10" % s)])
        return let(es, "ev", let(struct([("f", f), ("fp", fp)]), "fv", let(dl, "dv", nxt)))
    init = struct([("x", x0), ("conv", "FALSE")])
    if unroll:   # s0 = init, s1 = step(s0), ..., the value step(s_{M-1})
        def chain(i):
            return step("s%d" % i) if i == M - 1 else let(step("s%d" % i), "s%d" % (i + 1), chain(i + 1))
        return let(init, "s0", chain(0))
    return "list_reduce(range(%d), lambda st, i: %s, %s)" % (M, step("st"), init)

def eur_d(M=4, n=7, unroll=False):
    slots = range(1, n + 1)
    rat = "CASE WHEN ac.qp = 0 THEN %s ELSE qv / ac.qp END" % ERR
    coef = struct([("k0", "0.0E0"), ("k1", "CASE WHEN kn.k = 1 THEN 0.0E0 ELSE 1.0E0 - CASE WHEN kn.np > 0 THEN %s ELSE 0.0E0 END END" % rat),
                   ("ps", "ac.ps")]
                  + [("c_%d" % j, "CASE kn.rl_%d WHEN 1 THEN 0.0E0 - qv * kn.fa_%d WHEN 2 THEN %s WHEN 0 THEN kn.fa_%d ELSE 0.0E0 END" % (j, j, rat, j)) for j in slots]
                  + [("p_%d" % j, "kn.a2_%d * ac.zpp + kn.a_%d * ac.zp" % (j, j)) for j in slots])
    x = "CASE WHEN sv.conv THEN sv.x ELSE %s END" % NOCONV
    commit = struct([("x", x), ("zp", x), ("zpp", "ac.zp"), ("ps", "CASE WHEN kn.k = 1 THEN exp(0.0E0 - kn.pst * sv.x) ELSE ac.ps END"),
                     ("qp", "qv"), ("zs", "list_append(ac.zs, %s)" % x)])
    body = let("qdl[kn.k]", "qv", let(coef, "tc", let(newton(M, slots, "tc", "kn", "ac.x", unroll), "sv", commit)))
    init = struct([("x", "qdl[1]"), ("zp", "0.0E0"), ("zpp", "0.0E0"), ("ps", "1.0E0"), ("qp", "qdl[1]"), ("zs", "[0.0E0]")])
    return ("SELECT sid, q3l, list_reduce(KD, lambda ac, kn: %s, %s).zs AS zs0 FROM qw"
            " CROSS JOIN (SELECT list(d ORDER BY d.k) AS KD FROM kd d)") % (body, init)

def df(p, j):
    return "exp(0.0E0 - (kn.%sda_%d * zs0[kn.%ssg_%d] + kn.%sdb_%d * zs0[kn.%ssg_%d + 1]))" % (p, j, p, j, p, j, p, j)

def eur_3m(M=3, unroll=False):
    cs = [("c_%d" % j, "CASE WHEN kn.role_1 = 'RAT' AND %d = 1 THEN kn.fa_1 WHEN kn.fa_%d IS NULL THEN 0.0E0 ELSE kn.fa_%d * %s END"
           % (j, j, j, df("", j))) for j in J20]
    an = "CASE WHEN NOT kn.has_a THEN NULL ELSE %s END" % " + ".join(
        "CASE WHEN kn.ayf_%d IS NULL THEN 0.0E0 ELSE kn.ayf_%d * %s END" % (i, i, df("a", i)) for i in J20)
    fq = lambda m: "CASE kn.ffk_%d WHEN 1 THEN q3l[1] WHEN 2 THEN q3l[2] WHEN 3 THEN q3l[3] ELSE q3l[4] END" % m
    f1 = "CASE WHEN NOT kn.has_f THEN NULL ELSE %s END" % " + ".join(
        "CASE WHEN kn.fyf_%d IS NULL THEN 0.0E0 ELSE kn.fyf_%d * %s * %s END" % (m, m, fq(m), df("f", m)) for m in range(1, 5))
    t1 = struct(cs + [("an", an), ("fra1", f1)])
    sc = "CASE WHEN kn.role_1 = 'RAT' THEN 0.0E0 ELSE " + " + ".join("t1.c_%d" % j for j in J20) + " END"
    k0 = ("CASE WHEN kn.tau IS NOT NULL THEN 0.0E0 - (1.0E0 + qv * kn.tau) ELSE CASE WHEN ac.anp IS NULL THEN t1.fra1 ELSE ac.qp * ac.anp END"
          " - qv * t1.an END - %s" % sc)
    coef = struct([("k0", k0), ("k1", "0.0E0"), ("ps", "ac.ps")] + [("c_%d" % j, "t1.c_%d" % j) for j in J20]
                  + [("p_%d" % j, "kn.sa2_%d * ac.zpp + kn.sa_%d * ac.zp" % (j, j)) for j in J20])
    x = "CASE WHEN sv.conv THEN sv.x ELSE %s END" % NOCONV
    commit = struct([("x", x), ("zp", x), ("zpp", "ac.zp"), ("ps", "CASE WHEN kn.k = 1 THEN exp(0.0E0 - kn.pst * sv.x) ELSE ac.ps END"),
                     ("anp", "t1.an"), ("qp", "qv"), ("zs", "list_append(ac.zs, %s)" % x)])
    body = let("q3l[kn.k]", "qv", let(t1, "t1", let(coef, "tc", let(newton(M, J20, "tc", "kn", "ac.x", unroll), "sv", commit))))
    init = struct([("x", "q3l[1]"), ("zp", "0.0E0"), ("zpp", "0.0E0"), ("ps", "1.0E0"), ("anp", "CAST(NULL AS DOUBLE)"),
                   ("qp", "q3l[1]"), ("zs", "CAST([] AS DOUBLE[])")])
    return ("SELECT sid, zs0, list_reduce(K3, lambda ac, kn: %s, %s).zs AS zs3 FROM zd"
            " CROSS JOIN (SELECT list(t ORDER BY t.k) AS K3 FROM k3 t)") % (body, init)

QW = """SELECT sid, list(q ORDER BY qk) FILTER (WHERE qcurve = 'EUR_D') AS qdl, list(q ORDER BY qk) FILTER (WHERE qcurve = 'EUR_3M') AS q3l
  FROM quotes GROUP BY sid"""
KNOTS = """SELECT sid, 'EUR_D' AS curve, unnest(range(1, len(zs0))) AS k, unnest(zs0[2:]) AS z FROM z3
  UNION ALL SELECT sid, 'EUR_3M' AS curve, unnest(range(1, len(zs3) + 1)) AS k, unnest(zs3) AS z FROM z3"""

def fold(md=4, m3=3, unroll=False):
    V.SKIP["mode"] = "none"
    keep = []
    for n, sql in V.lean6(md, m3):
        if n in ("__let15", "__let18", "knots_out", "qd", "zl", "q3", "q4"):
            continue
        keep.append((n, sql))
    return keep + [("qw", QW), ("zd", eur_d(md, 7, unroll)), ("z3", eur_3m(m3, unroll)), ("knots_out", KNOTS)]

def fold_u(): return fold(unroll=True)
