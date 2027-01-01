"""The speed-of-light experiment: the bootstrap with no recursion. Every knot of both curves unrolled into nested
projections over one row per quote set, each knot's structural values written as literals (as a planner could when the
curve's definition is part of the program), the same arithmetic as lean6n's rounds, term for term."""
import json, os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import OUT
S = json.load(open(os.path.join(OUT, "struct.json")))   # written by dump_struct.py
ERR = "error(chr(31) || ('LG#1') || chr(31))"
NOCONV = "error(chr(31) || ('LG#2') || chr(31))"

def lit(v):
    r = repr(float(v))
    return r if ("e" in r or "inf" in r or "nan" in r) else r + "E0"

class Chain:
    """Nested projections: each layer keeps the carried columns and adds new ones."""
    def __init__(self, src, cols):
        self.sql, self.cols = src, list(cols)
    def add(self, exprs, drop=()):
        keep = [c for c in self.cols if c not in drop]
        sel = ", ".join(keep + ["%s AS %s" % (e, n) for n, e in exprs])
        self.sql = "SELECT %s FROM (%s)" % (sel, self.sql)
        self.cols = keep + [n for n, _ in exprs]

def newton(ch, cs, ps_expr, k0, k1, M, x0):
    """cs: [(slot, c expr or None (a column c_j), const?, p expr or None, b literal)]; adds x_M and conv_M as nx, nconv."""
    ch.add([("x0", x0), ("conv0", "FALSE")])
    locals_ = ["x0", "conv0"]
    for i in range(1, M + 1):
        p = i - 1
        es = []
        for j, c, const, pj, b in cs:
            if b == 0.0:
                arg = "0.0E0 - %s" % pj if pj else "0.0E0"
            else:
                bx = "%s * x%d" % (lit(b), p)
                arg = "0.0E0 - (%s + %s)" % (pj, bx) if pj else "0.0E0 - (%s)" % bx
            term = "%s * exp(%s)" % (c, arg)
            es.append(("e%d_%d" % (i, j), term if const else "CASE WHEN %s <> 0.0E0 THEN %s ELSE 0.0E0 END" % (c, term)))
        ch.add(es); locals_ += [n for n, _ in es]
        f = " + ".join([k0] + (["%s * %s" % (k1, ps_expr)] if k1 else []) + ["e%d_%d" % (i, j) for j, *_ in cs])
        fp = " + ".join("(0.0E0 - %s * e%d_%d)" % (lit(b), i, j) for j, c, const, pj, b in cs)
        ch.add([("f%d" % i, f), ("fp%d" % i, fp)]); locals_ += ["f%d" % i, "fp%d" % i]
        ch.add([("dl%d" % i, "CASE WHEN conv%d THEN 0.0E0 WHEN fp%d = 0 THEN %s ELSE f%d / fp%d END" % (p, i, ERR, i, i))])
        locals_.append("dl%d" % i)
        ch.add([("x%d" % i, "CASE WHEN conv%d THEN x%d ELSE x%d - dl%d END" % (p, p, p, i)),
                ("conv%d" % i, "conv%d OR abs(dl%d) <= 1.0E-10" % (p, i))])
        locals_ += ["x%d" % i, "conv%d" % i]
    return locals_

def eur_d(M=4):
    kd = S["kd"]
    cols = ["sid"] + ["qd_%d" % k for k in range(1, 13)] + ["q3_%d" % k for k in range(1, 12)]
    ch = Chain("SELECT * FROM qw", cols)
    ch.add([("ps", "1.0E0")])
    for r in kd:
        k = r["k"]
        q, qp = "qd_%d" % k, "qd_%d" % (k - 1 if k > 1 else 1)
        zp = "z_%d" % (k - 1) if k >= 2 else None
        zpp = "z_%d" % (k - 2) if k >= 3 else None
        rat = "CASE WHEN %s = 0 THEN %s ELSE %s / %s END" % (qp, ERR, q, qp)
        pre, cs = [], []
        for j in range(1, 8):
            rl = r["rl_%d" % j]
            if rl is None:
                continue
            fa = r["fa_%d" % j]
            if rl == 0:
                c, const = lit(fa), True
            else:
                pre.append(("c_%d" % j, "0.0E0 - %s * %s" % (q, lit(fa)) if rl == 1 else rat)); c, const = "c_%d" % j, False
            a2, a = r["a2_%d" % j], r["a_%d" % j]
            parts = (["%s * %s" % (lit(a2), zpp)] if a2 != 0.0 and zpp else []) + (["%s * %s" % (lit(a), zp)] if a != 0.0 and zp else [])
            pj = None
            if parts:
                pj = "pp_%d" % j; pre.append((pj, " + ".join(parts)))
            cs.append((j, c, const, pj, r["b_%d" % j]))
        k1 = None if k == 1 else ("1.0E0 - %s" % rat if r["np"] > 0 else "1.0E0 - 0.0E0")
        if k1:
            pre.append(("k1", k1))
        ch.add(pre)
        locs = newton(ch, cs, "ps", "0.0E0", "k1" if k1 else None, M, q if k == 1 else "z_%d" % (k - 1))
        commit = [("z_%d" % k, "CASE WHEN conv%d THEN x%d ELSE %s END" % (M, M, NOCONV))]
        if k == 1:
            commit.append(("ps_new", "exp(0.0E0 - %s * x%d)" % (lit(r["pst"]), M)))
        ch.add(commit, drop=locs + [n for n, _ in pre])
        if k == 1:
            ch.add([("ps", "ps_new")], drop=["ps", "ps_new"])
    ch.add([], drop=["ps"])
    return ch.sql

def eur_3m(M=3):
    k3 = S["k3"]
    cols = ["sid"] + ["q3_%d" % k for k in range(1, 12)] + ["z_%d" % k for k in range(1, 13)]
    ch = Chain("SELECT * FROM zw", cols)
    Z = lambda i: None if i == 1 else "z_%d" % (i - 1)          # zs0[i]: zs0 = [0.0, z_1, ..., z_12]
    def DF(da, db, sg):
        parts = (["%s * %s" % (lit(da), Z(sg))] if da != 0.0 and Z(sg) else []) + (["%s * %s" % (lit(db), Z(sg + 1))] if db != 0.0 and Z(sg + 1) else [])
        return "exp(0.0E0 - (%s))" % " + ".join(parts) if parts else "exp(0.0E0)"
    prev_has_a = False
    for r in k3:
        k = r["k"]
        q, qp = "q3_%d" % k, "q3_%d" % (k - 1 if k > 1 else 1)
        zp = "y_%d" % (k - 1) if k >= 2 else None
        zpp = "y_%d" % (k - 2) if k >= 3 else None
        rat = r["role_1"] == "RAT"
        pre, cs, sc = [], [], []
        for j in range(1, 21):
            fa = r["fa_%d" % j]
            if rat and j == 1:
                c = lit(fa); const = True
            elif fa is None:
                continue
            else:
                df = DF(r["da_%d" % j], r["db_%d" % j], r["sg_%d" % j])
                pre.append(("c_%d" % j, df if fa == 1.0 else "%s * %s" % (lit(fa), df))); c, const = "c_%d" % j, False
                sc.append(c)
            a2, a = r["sa2_%d" % j], r["sa_%d" % j]
            parts = (["%s * %s" % (lit(a2), zpp)] if a2 != 0.0 and zpp else []) + (["%s * %s" % (lit(a), zp)] if a != 0.0 and zp else [])
            pj = None
            if parts:
                pj = "pp_%d" % j; pre.append((pj, " + ".join(parts)))
            cs.append((j, c, const, pj, r["b_%d" % j]))
        an = None
        if r["has_a"]:
            terms = ["%s * %s" % (lit(r["ayf_%d" % i]), DF(r["ada_%d" % i], r["adb_%d" % i], r["asg_%d" % i]))
                     for i in range(1, 21) if r["ayf_%d" % i] is not None]
            pre.append(("an", " + ".join(terms))); an = "an"
        fra1 = None
        if r["has_f"]:
            terms = ["%s * q3_%d * %s" % (lit(r["fyf_%d" % m]), r["ffk_%d" % m], DF(r["fda_%d" % m], r["fdb_%d" % m], r["fsg_%d" % m]))
                     for m in range(1, 5) if r["fyf_%d" % m] is not None]
            pre.append(("fra1", " + ".join(terms))); fra1 = "fra1"
        ch.add(pre)
        scx = "0.0E0" if rat else " + ".join(sc)
        if r["tau"] is not None:
            k0 = "0.0E0 - (1.0E0 + %s * %s)" % (q, lit(r["tau"]))
        else:
            k0 = "%s - %s * an" % ("fra1" if not prev_has_a else "%s * anp" % qp, q)
        ch.add([("k0", "%s - (%s)" % (k0, scx))])
        locs = newton(ch, cs, None, "k0", None, M, q if k == 1 else "y_%d" % (k - 1))
        commit = [("y_%d" % k, "CASE WHEN conv%d THEN x%d ELSE %s END" % (M, M, NOCONV))]
        if an:
            commit.append(("anp_new", "an"))
        drops = locs + [n for n, _ in pre] + ["k0"]
        if prev_has_a:
            drops.append("anp")
        ch.add(commit, drop=drops)
        if an:
            ch.add([("anp", "anp_new")], drop=["anp_new"])
        prev_has_a = bool(an)
    return ch.sql

def statements():
    qw = ("SELECT sid, " + ", ".join("max(CASE WHEN qcurve = 'EUR_D' AND qk = %d THEN q END) AS qd_%d" % (k, k) for k in range(1, 13))
          + ", " + ", ".join("max(CASE WHEN qcurve = 'EUR_3M' AND qk = %d THEN q END) AS q3_%d" % (k, k) for k in range(1, 12))
          + " FROM quotes GROUP BY sid")
    ko = " UNION ALL ".join(["SELECT sid, 'EUR_D' AS curve, %d AS k, z_%d AS z FROM yw" % (k, k) for k in range(1, 13)]
                            + ["SELECT sid, 'EUR_3M' AS curve, %d AS k, y_%d AS z FROM yw" % (k, k) for k in range(1, 12)])
    return [("qw", qw), ("zw", eur_d()), ("yw", eur_3m()), ("knots_out", ko)]
