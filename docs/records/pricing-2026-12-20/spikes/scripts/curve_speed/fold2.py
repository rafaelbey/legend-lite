"""Fold in a row, narrow: as fold.py, but each knot's row holds its terms as lists (only the knot's own terms), so the
lambdas DuckDB nests carry little; each Newton step's terms are one list_transform, summed by list_sum and
list_dot_product. The knots' lists are made in SQL from the same knot tables as lean6n (kd, k3)."""
import os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import variants as V

ERR, NOCONV = V.ERR, V.NOCONV

def let(value, name, body):
    return "list_transform([%s], lambda %s: %s)[1]" % (value, name, body)

def struct(fields):
    return "{" + ", ".join("%s: %s" % (n, v) for n, v in fields) + "}"

def lst(cols):
    return "[" + ", ".join(cols) + "]"

def newton(M, g, b, x0, let_dl=False):
    """M Newton steps: g.c, g.p the terms' lists, g.k0 + g.k1ps the constant, b the slopes' list."""
    e = "list_transform(range(1, len(%s.c) + 1), lambda j: CASE WHEN %s.c[j] <> 0.0E0 THEN %s.c[j] * exp(0.0E0 - (%s.p[j] + %s[j] * st.x)) ELSE 0.0E0 END)" % (g, g, g, g, b)
    f = "%s.k0 + %s.k1ps + list_sum(ev)" % (g, g)
    fp = "(0.0E0 - list_dot_product(%s, ev))" % b
    dl = "CASE WHEN st.conv THEN 0.0E0 WHEN %s = 0 THEN %s ELSE (%s) / %s END" % (fp, ERR, f, fp)
    if let_dl:
        nxt = let(dl, "dv", "{x: CASE WHEN st.conv THEN st.x ELSE st.x - dv END, conv: st.conv OR abs(dv) <= 1.0E-10}")
    else:
        nxt = "{x: CASE WHEN st.conv THEN st.x ELSE st.x - (%s) END, conv: st.conv OR abs(%s) <= 1.0E-10}" % (dl, dl)
    return "list_reduce(range(%d), lambda st, i: %s, {x: %s, conv: FALSE})" % (M, let(e, "ev", nxt), x0)

def commit(extra):
    x = "CASE WHEN sv.conv THEN sv.x ELSE %s END" % NOCONV
    return struct([("x", x), ("zp", x), ("zpp", "ac.zp"), ("ps", "CASE WHEN kn.k = 1 THEN exp(0.0E0 - kn.pst * sv.x) ELSE ac.ps END")]
                  + extra + [("zs", "list_append(ac.zs, %s)" % x)])

# EUR_D's knots: each knot's n terms (role, fa, a2, a, b) as lists
KDL = ("SELECT k, np, pst, n, rl[1:n] AS rl, fa[1:n] AS fa, a2[1:n] AS a2, a[1:n] AS a, b[1:n] AS b FROM (SELECT k, np, pst, %s AS rl, %s AS fa, %s AS a2, %s AS a, %s AS b,"
       " len(list_filter(%s, lambda v: v IS NOT NULL)) AS n FROM kd)") % tuple(
    lst(["%s_%d" % (c, j) for j in range(1, 8)]) for c in ("rl", "fa", "a2", "a", "b", "rl"))

def eur_d(M=4, let_dl=False):
    qv = "qdl[kn.k]"
    rat = "CASE WHEN ac.qp = 0 THEN %s ELSE %s / ac.qp END" % (ERR, qv)
    g = struct([("k0", "0.0E0"),
                ("k1ps", "CASE WHEN kn.k = 1 THEN 0.0E0 ELSE 1.0E0 - CASE WHEN kn.np > 0 THEN %s ELSE 0.0E0 END END * ac.ps" % rat),
                ("c", "list_transform(range(1, kn.n + 1), lambda j: CASE kn.rl[j] WHEN 1 THEN 0.0E0 - %s * kn.fa[j] WHEN 2 THEN %s WHEN 0 THEN kn.fa[j] ELSE 0.0E0 END)" % (qv, rat)),
                ("p", "list_transform(range(1, kn.n + 1), lambda j: kn.a2[j] * ac.zpp + kn.a[j] * ac.zp)")])
    body = let(g, "g", let(newton(M, "g", "kn.b", "ac.x", let_dl), "sv", commit([("qp", qv)])))
    init = struct([("x", "qdl[1]"), ("zp", "0.0E0"), ("zpp", "0.0E0"), ("ps", "1.0E0"), ("qp", "qdl[1]"), ("zs", "[0.0E0]")])
    return ("SELECT sid, q3l, list_reduce(KD, lambda ac, kn: %s, %s).zs AS zs0 FROM qw"
            " CROSS JOIN (SELECT list(d ORDER BY d.k) AS KD FROM kdl d)") % (body, init)

def _terms(prefix, cols, count, n=20):
    """A k3 slot group as lists, only its non-null entries (they come first)."""
    return ", ".join("%s[1:%s] AS %s%s" % (lst(["%s%s_%d" % (prefix, c, j) for j in range(1, n + 1)]), count, prefix, c) for c in cols)

def _count(col, n=20):
    return "len(list_filter(%s, lambda v: v IS NOT NULL))" % lst(["%s_%d" % (col, j) for j in range(1, n + 1)])

# EUR_3M's knots: the float leg's terms (fa, sg, da, db: c_j's), the fixed leg's (annuity), the FRA chain's, the slopes
K3L = ("SELECT k, tau, pst, role_1 = 'RAT' AS rat, has_a, has_f, n, %s, %s, %s, %s FROM (SELECT *, %s AS n, %s AS na, %s AS nf FROM k3)" % (
    _terms("", ["fa", "sg", "da", "db"], "n"), _terms("a", ["yf", "sg", "da", "db"], "na"), _terms("f", ["fk", "yf", "sg", "da", "db"], "nf", 4),
    _terms("s", ["a2", "a"], "n") + ", " + "%s[1:n] AS b" % lst(["b_%d" % j for j in range(1, 21)]),
    _count("fa"), _count("ayf"), _count("fyf", 4)))

def df(p):
    return "exp(0.0E0 - (kn.%sda[i] * zs0[kn.%ssg[i]] + kn.%sdb[i] * zs0[kn.%ssg[i] + 1]))" % (p, p, p, p)

def eur_3m(M=3, let_dl=False):
    qv = "q3l[kn.k]"
    g1 = struct([("c", "CASE WHEN kn.rat THEN [kn.fa[1]] ELSE list_transform(range(1, kn.n + 1), lambda i: kn.fa[i] * %s) END" % df("")),
                 ("an", "CASE WHEN NOT kn.has_a THEN NULL ELSE list_sum(list_transform(range(1, len(kn.ayf) + 1), lambda i: kn.ayf[i] * %s)) END" % df("a")),
                 ("fra1", "CASE WHEN NOT kn.has_f THEN NULL ELSE list_sum(list_transform(range(1, len(kn.fyf) + 1), lambda i: kn.fyf[i] * q3l[kn.ffk[i]] * %s)) END" % df("f"))])
    sc = "CASE WHEN kn.rat THEN 0.0E0 ELSE list_sum(g1.c) END"
    k0 = ("CASE WHEN kn.tau IS NOT NULL THEN 0.0E0 - (1.0E0 + %s * kn.tau) ELSE CASE WHEN ac.anp IS NULL THEN g1.fra1 ELSE ac.qp * ac.anp END"
          " - %s * g1.an END - %s" % (qv, qv, sc))
    g = struct([("k0", k0), ("k1ps", "0.0E0 * ac.ps"), ("c", "g1.c"),
                ("p", "list_transform(range(1, len(g1.c) + 1), lambda j: kn.sa2[j] * ac.zpp + kn.sa[j] * ac.zp)"), ("an", "g1.an")])
    body = let(g1, "g1", let(g, "g", let(newton(M, "g", "kn.b", "ac.x", let_dl), "sv", commit([("anp", "g.an"), ("qp", qv)]))))
    init = struct([("x", "q3l[1]"), ("zp", "0.0E0"), ("zpp", "0.0E0"), ("ps", "1.0E0"), ("anp", "CAST(NULL AS DOUBLE)"),
                   ("qp", "q3l[1]"), ("zs", "CAST([] AS DOUBLE[])")])
    return ("SELECT sid, zs0, list_reduce(K3, lambda ac, kn: %s, %s).zs AS zs3 FROM zd"
            " CROSS JOIN (SELECT list(t ORDER BY t.k) AS K3 FROM k3l t)") % (body, init)

def fold2(md=4, m3=3, let_dl=False):
    import fold as F
    keep = [(n, s) for n, s in F.fold(md, m3) if n not in ("zd", "z3", "knots_out")]
    return keep + [("kdl", KDL), ("k3l", K3L), ("zd", eur_d(md, let_dl)), ("z3", eur_3m(m3, let_dl)), ("knots_out", F.KNOTS)]
