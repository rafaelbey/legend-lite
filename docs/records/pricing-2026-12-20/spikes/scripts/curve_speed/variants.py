"""The variants: each returns [(table name, SELECT)], the last 'knots_out' (sid, curve, k, z): every knot."""
import os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from split import ctes

LITE = open(os.path.join(HERE, "..", "..", "data", "curve_boot_duckdb.sql")).read()   # as lite wrote it, 2026-12-21
PARTS, FINAL = ctes(LITE)
KNOTS = """SELECT sid, curve, k - 1 AS k, zp AS z FROM __let15 WHERE it = 0 AND k >= 2
  UNION ALL SELECT sid, curve, k - 1 AS k, zp AS z FROM __let18 WHERE it = 0 AND k >= 2"""

def lite():
    return list(PARTS) + [("knots_out", KNOTS)]

J = range(1, 21)
ERR = "error(chr(31) || ('LG#1') || chr(31))"

def fat_rec(eq, shape, M, key=None, skip=False):
    """Lite's recursion, M Newton steps a round: each step's 20 terms computed once; a knot commits in the round it
    converges (|step| <= 1e-10, as lite's), else the row carries x_M on. The same state rows as lite's.
    key: join the equations on an integer key column of that name (sid * 100 + k) instead of (sid, curve, k)."""
    cs = ", ".join("e.c_%d" % j for j in J)
    bs = ", ".join("s.b_%d" % j for j in J)
    ps = ", ".join("s.a2_%d * w.zpp + s.a_%d * w.zp AS p_%d" % (j, j, j) for j in J)
    on = ("w.sid * 100 + w.k = e.%s" % key) if key else "w.sid = e.csid AND w.curve = e.ccurve AND w.k = e.ck"
    q = ("SELECT w.sid, w.curve, w.k, w.it, w.u - w.dl AS x0, FALSE AS conv0, w.zp, w.zpp, w.ps, e.k0, e.k1, %s, s.pst, %s, %s"
         " FROM __WALK0 w JOIN %s e ON %s AND w.it < 30 JOIN %s s ON w.curve = s.sc AND w.k = s.sk") % (cs, bs, ps, eq, on, shape)
    for i in range(1, M + 1):
        if skip:   # an empty slot (c = 0) adds 0 either way: no exp for it
            es = ", ".join("CASE WHEN c_%d <> 0.0E0 THEN c_%d * exp(0.0E0 - (p_%d + b_%d * x%d)) ELSE 0.0E0 END AS e%d_%d" % (j, j, j, j, i - 1, i, j) for j in J)
        else:
            es = ", ".join("c_%d * exp(0.0E0 - (p_%d + b_%d * x%d)) AS e%d_%d" % (j, j, j, i - 1, i, j) for j in J)
        q = "SELECT *, %s FROM (%s)" % (es, q)
        f = "k0 + k1 * ps + " + " + ".join("e%d_%d" % (i, j) for j in J)
        fp = "0.0E0 - b_1 * e%d_1 + " % i + " + ".join("(0.0E0 - b_%d * e%d_%d)" % (j, i, j) for j in J if j > 1)
        q = "SELECT *, %s AS f%d, %s AS fp%d FROM (%s)" % (f, i, fp, i, q)
        dl = "CASE WHEN conv%d THEN 0.0E0 WHEN fp%d = 0 THEN %s ELSE f%d / fp%d END" % (i - 1, i, ERR, i, i)
        q = ("SELECT *, CASE WHEN conv%d THEN x%d ELSE x%d - dl%d END AS x%d, conv%d OR abs(dl%d) <= 1.0E-10 AS conv%d"
             " FROM (SELECT *, %s AS dl%d FROM (%s))") % (i - 1, i - 1, i - 1, i, i, i - 1, i, i, dl, i, q)
    out = ("SELECT sid, curve, CASE WHEN conv{M} THEN k + 1 ELSE k END AS k, CASE WHEN conv{M} THEN 0 ELSE it + {M} END AS it,"
           " x{M} AS u, 0.0E0 AS dl, CASE WHEN conv{M} THEN x{M} ELSE zp END AS zp, CASE WHEN conv{M} THEN zp ELSE zpp END AS zpp,"
           " CASE WHEN conv{M} AND k = 1 THEN exp(0.0E0 - pst * x{M}) ELSE ps END AS ps FROM ({q})").format(M=M, q=q)
    seed = ("SELECT csid AS sid, ccurve AS curve, 1 AS k, 0 AS it, g AS u, g - g AS dl, g - g AS zp, g - g AS zpp, g - g + 1.0E0 AS ps"
            " FROM %s WHERE ck = 1") % eq
    return "SELECT * FROM (WITH RECURSIVE __WALK0 AS (%s UNION ALL %s) SELECT * FROM __WALK0)" % (seed, out)

def _fat(M):
    out = []
    for n, sql in PARTS:
        if n == "__let15":
            sql = fat_rec("__let13", "__let14", M)
        elif n == "__let18":
            sql = fat_rec("__let17", "__let14", M)
        out.append((n, sql))
    return out + [("knots_out", KNOTS)]

def fat1(): return _fat(1)
def fat2(): return _fat(2)
def fat3(): return _fat(3)
def fat4(): return _fat(4)
def fat5(): return _fat(5)
def fat6(): return _fat(6)

def _fat_skip(M):
    out = []
    for n, sql in PARTS:
        if n == "__let15":
            sql = fat_rec("__let13", "__let14", M, skip=True)
        elif n == "__let18":
            sql = fat_rec("__let17", "__let14", M, skip=True)
        out.append((n, sql))
    return out + [("knots_out", KNOTS)]

def fat3s(): return _fat_skip(3)
def fat4s(): return _fat_skip(4)

# ---- lean: the equations made straight into one wide row per (quote set, knot), no reshaping of long rows ----
def _dfp():
    """Each swap payment date's place on EUR_D (seg, da, db), lite's own expression (__let16 without the quote sets)."""
    s = dict(PARTS)["__let16"]
    inner = s[s.index("FROM (") + len("FROM ("): s.index(") AS t131")]
    return "SELECT dpay, seg, da, db FROM (%s)" % inner

def _wide(src, key, slot, cols, n):
    """Pivot a small structural table: one row per key, n slots of each column."""
    sel = ", ".join("max(CASE WHEN %s = %d THEN %s END) AS %s_%d" % (slot, j, col, col, j) for col in cols for j in range(1, n + 1))
    return "SELECT %s, %s FROM (%s) GROUP BY %s" % (key, sel, src, key)

def _df(prefix, j, zs="z.zs0"):
    return "exp(0.0E0 - (%sda_%d * %s[%ssg_%d] + %sdb_%d * %s[%ssg_%d + 1]))" % (prefix, j, zs, prefix, j, prefix, j, zs, prefix, j)

def lean_eq3():
    """EUR_3M's equations, (sid, k) -> c_1..c_20, k0, k1, g, as lite's __let17 computes them, from EUR_D's knots as a list."""
    st = []
    st.append(("dfp", _dfp()))
    st.append(("zl", "SELECT sid, [0.0E0] || list(zp ORDER BY k) AS zs0 FROM __let15 WHERE it = 0 AND k >= 2 GROUP BY sid"))
    flt = ("SELECT t.k, t.j, t.role, t.fa AS fa, coalesce(d.seg, 0) AS sg, coalesce(d.da, 0.0E0) AS da, coalesce(d.db, 0.0E0) AS db"
           " FROM __let11 t LEFT JOIN dfp d ON t.role = 'FLT' AND t.dp = d.dpay WHERE t.curve = 'EUR_3M'")
    st.append(("s3", _wide(flt, "k", "j", ["fa", "sg", "da", "db"], 20)
               .replace("max(CASE WHEN j = 1 THEN fa END) AS fa_1", "max(CASE WHEN j = 1 THEN fa END) AS fa_1, max(CASE WHEN j = 1 THEN role END) AS role_1")))
    fix = ("SELECT f.k, row_number() OVER (PARTITION BY f.k ORDER BY f.pay) AS i, f.yf AS yf, d.seg AS sg, d.da AS da, d.db AS db"
           " FROM __let5 f JOIN dfp d ON f.pay = d.dpay WHERE f.ikind = 'SWAP' AND f.kind = 'FIXED'")
    st.append(("sa", _wide(fix, "k", "i", ["yf", "sg", "da", "db"], 20)))
    f1 = """SELECT t152.k, row_number() OVER (PARTITION BY t152.k ORDER BY t154.fk) AS m, t154.fk AS fk, t152.yf AS yf, d.seg AS sg, d.da AS da, d.db AS db
      FROM (SELECT * FROM __let6 t150 JOIN __let8 t151 ON t150.curve = t151.pc AND t150.k = t151.pk WHERE t150.mat <= t151.pp) t152
      JOIN (SELECT curve AS fc, k AS fk, v AS fv, mat AS fmat FROM __let7) t154 ON t152.curve = t154.fc AND t152.v = t154.fv AND t152.mat = t154.fmat
      JOIN dfp d ON t152.pay = d.dpay"""
    st.append(("sf", _wide(f1, "k", "m", ["fk", "yf", "sg", "da", "db"], 4)))
    st.append(("q4", "SELECT sid, " + ", ".join("max(CASE WHEN qk = %d THEN q END) AS q_%d" % (m, m) for m in range(1, 5))
               + " FROM __let12 WHERE qcurve = 'EUR_3M' AND qk <= 4 GROUP BY sid"))
    cs = ", ".join("CASE WHEN s.role_1 = 'RAT' AND %d = 1 THEN s.fa_1 WHEN s.fa_%d IS NULL THEN 0.0E0 ELSE s.fa_%d * %s END AS c_%d"
                   % (j, j, j, _df("s.", j), j) for j in J)
    sc = " + ".join("CASE WHEN s.fa_%d IS NULL OR (s.role_1 = 'RAT' AND %d = 1) THEN 0.0E0 ELSE s.fa_%d * %s END" % (j, j, j, _df("s.", j)) for j in J)
    an = " + ".join("CASE WHEN a.yf_%d IS NULL THEN 0.0E0 ELSE a.yf_%d * %s END" % (i, i, _df("a.", i)) for i in J)
    fq = lambda m: "CASE f.fk_%d WHEN 1 THEN q4.q_1 WHEN 2 THEN q4.q_2 WHEN 3 THEN q4.q_3 ELSE q4.q_4 END" % m
    f1s = " + ".join("CASE WHEN f.yf_%d IS NULL THEN 0.0E0 ELSE f.yf_%d * %s * %s END" % (m, m, fq(m), _df("f.", m)) for m in range(1, 5))
    tau = "SELECT k AS rk, (CAST(CAST(date_diff('day', v, mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS tau FROM __let7"
    st.append(("eq3a", """SELECT q.sid, q.qk AS k, q.q, q.qp, t.tau, %s, %s AS sc, CASE WHEN a.k IS NULL THEN NULL ELSE %s END AS an,
        CASE WHEN f.k IS NULL THEN NULL ELSE %s END AS f1
      FROM (SELECT * FROM __let12 WHERE qcurve = 'EUR_3M') q JOIN zl z ON q.sid = z.sid JOIN s3 s ON q.qk = s.k
      LEFT JOIN (%s) t ON q.qk = t.rk LEFT JOIN sa a ON q.qk = a.k LEFT JOIN sf f ON q.qk = f.k JOIN q4 ON q.sid = q4.sid""" % (cs, sc, an, f1s, tau)))
    st.append(("__let17", """SELECT sid AS csid, 'EUR_3M' AS ccurve, k AS ck, q AS g,
        CASE WHEN tau IS NOT NULL THEN 0.0E0 - (1.0E0 + q * tau) ELSE CASE WHEN anp IS NULL THEN f1 ELSE qp * anp END - q * an END - sc AS k0,
        0.0E0 AS k1, %s
      FROM (SELECT *, CASE WHEN an IS NULL THEN NULL ELSE lag(an) OVER (PARTITION BY sid, an IS NULL ORDER BY k) END AS anp FROM eq3a)""" % ", ".join("c_%d" % j for j in J)))
    return st

def lean1():
    """fat3s with EUR_3M's equations made straight (lean_eq3) in place of __let16 and __let17."""
    out = []
    for n, sql in PARTS:
        if n == "__let15":
            out.append((n, fat_rec("__let13", "__let14", 3, skip=True)))
        elif n == "__let16":
            out.extend(lean_eq3())
        elif n == "__let17":
            continue
        elif n == "__let18":
            out.append((n, fat_rec("__let17", "__let14", 3, skip=True)))
        else:
            out.append((n, sql))
    return out + [("knots_out", KNOTS)]

# ---- thin: each round makes its own equation from the quotes and a small table per knot; nothing per quote set is stored ----
def newton(seed, l0, M, extra=(), commit_extra=None, skip=True):
    """A recursion with M Newton steps a round. seed: SELECT of the state; l0: SELECT, FROM __WALK0 w, of
    sid, curve, k, it, x0, conv0, zp, zpp, ps, k0, k1, c_1..20, pst, b_1..20, p_1..20 and the extra state columns;
    commit_extra: {column: its value when the knot commits} (else it is carried)."""
    q = l0
    for i in range(1, M + 1):
        if skip:
            es = ", ".join("CASE WHEN c_%d <> 0.0E0 THEN c_%d * exp(0.0E0 - (p_%d + b_%d * x%d)) ELSE 0.0E0 END AS e%d_%d" % (j, j, j, j, i - 1, i, j) for j in J)
        else:
            es = ", ".join("c_%d * exp(0.0E0 - (p_%d + b_%d * x%d)) AS e%d_%d" % (j, j, j, i - 1, i, j) for j in J)
        q = "SELECT *, %s FROM (%s)" % (es, q)
        f = "k0 + k1 * ps + " + " + ".join("e%d_%d" % (i, j) for j in J)
        fp = "0.0E0 - b_1 * e%d_1 + " % i + " + ".join("(0.0E0 - b_%d * e%d_%d)" % (j, i, j) for j in J if j > 1)
        q = "SELECT *, %s AS f%d, %s AS fp%d FROM (%s)" % (f, i, fp, i, q)
        dl = "CASE WHEN conv%d THEN 0.0E0 WHEN fp%d = 0 THEN %s ELSE f%d / fp%d END" % (i - 1, i, ERR, i, i)
        q = ("SELECT *, CASE WHEN conv%d THEN x%d ELSE x%d - dl%d END AS x%d, conv%d OR abs(dl%d) <= 1.0E-10 AS conv%d"
             " FROM (SELECT *, %s AS dl%d FROM (%s))") % (i - 1, i - 1, i - 1, i, i, i - 1, i, i, dl, i, q)
    ce = commit_extra or {}
    ex = "".join(", CASE WHEN conv%d THEN %s ELSE %s END AS %s" % (M, ce[c], c, c) if c in ce else ", " + c for c in extra)
    out = ("SELECT sid, curve, CASE WHEN conv{M} THEN k + 1 ELSE k END AS k, CASE WHEN conv{M} THEN 0 ELSE it + {M} END AS it,"
           " x{M} AS u, 0.0E0 AS dl, CASE WHEN conv{M} THEN x{M} ELSE zp END AS zp, CASE WHEN conv{M} THEN zp ELSE zpp END AS zpp,"
           " CASE WHEN conv{M} AND k = 1 THEN exp(0.0E0 - pst * x{M}) ELSE ps END AS ps{ex} FROM ({q})").format(M=M, q=q, ex=ex)
    return "SELECT * FROM (WITH RECURSIVE __WALK0 AS (%s UNION ALL %s) SELECT * FROM __WALK0)" % (seed, out)

STATE = "w.sid, w.curve, w.k, w.it, w.u - w.dl AS x0, FALSE AS conv0, w.zp, w.zpp, w.ps"
SHAPE = ", s.pst, " + ", ".join("s.b_%d" % j for j in J) + ", " + ", ".join("s.a2_%d * w.zpp + s.a_%d * w.zp AS p_%d" % (j, j, j) for j in J)

def thin_d(M):
    """EUR_D: c_j from the knot's quote and the one before it (FIX: -q fa; PREV: q / qp; else fa), as lite's __let13."""
    st = []
    st.append(("qd", "SELECT sid, qk AS k, sid * 100 + qk AS key, q, qp FROM __let12 WHERE qcurve = 'EUR_D'"))
    terms = "SELECT k, j, CASE role WHEN 'FIX' THEN 1 WHEN 'PREV' THEN 2 ELSE 0 END AS rl, fa FROM __let11 WHERE curve = 'EUR_D'"
    st.append(("sd", "SELECT k, sum(CASE WHEN rl = 2 THEN 1 ELSE 0 END) AS np, "
               + ", ".join("max(CASE WHEN j = %d THEN rl END) AS rl_%d, max(CASE WHEN j = %d THEN fa END) AS fa_%d" % (j, j, j, j) for j in J)
               + " FROM (%s) GROUP BY k" % terms))
    rat = "CASE WHEN e.qp = 0 THEN %s ELSE e.q / e.qp END" % ERR
    cs = ", ".join("CASE d.rl_%d WHEN 1 THEN 0.0E0 - e.q * d.fa_%d WHEN 2 THEN %s WHEN 0 THEN d.fa_%d ELSE 0.0E0 END AS c_%d" % (j, j, rat, j, j) for j in J)
    l0 = ("SELECT %s, 0.0E0 AS k0, CASE WHEN w.k = 1 THEN 0.0E0 ELSE 1.0E0 - CASE WHEN d.np > 0 THEN %s ELSE 0.0E0 END END AS k1, %s%s"
          " FROM __WALK0 w JOIN qd e ON w.sid * 100 + w.k = e.key AND w.it < 30 JOIN sd d ON w.k = d.k JOIN __let14 s ON s.sc = 'EUR_D' AND w.k = s.sk") % (STATE, rat, cs, SHAPE)
    seed = "SELECT sid, 'EUR_D' AS curve, 1 AS k, 0 AS it, q AS u, q - q AS dl, q - q AS zp, q - q AS zpp, q - q + 1.0E0 AS ps FROM qd WHERE k = 1"
    st.append(("__let15", newton(seed, l0, M)))
    return st

def lean2():
    """lean1 with EUR_D's equations made in each round (thin_d) in place of __let13."""
    out = []
    for n, sql in PARTS:
        if n == "__let13":
            continue
        elif n == "__let15":
            out.extend(thin_d(3))
        elif n == "__let16":
            out.extend(lean_eq3())
        elif n == "__let17":
            continue
        elif n == "__let18":
            out.append((n, fat_rec("__let17", "__let14", 3, skip=True)))
        else:
            out.append((n, sql))
    return out + [("knots_out", KNOTS)]

def thin_3(M):
    """EUR_3M: each round makes its knot's equation from the quotes, EUR_D's knots (a list carried in the state) and
    small tables per knot; the previous swap's annuity is carried in the state (lite's LAG)."""
    st = [s for s in lean_eq3() if s[0] in ("dfp", "zl", "s3", "sa", "sf", "q4")]
    st.append(("q3", "SELECT sid, qk AS k, sid * 100 + qk AS key, q, qp FROM __let12 WHERE qcurve = 'EUR_3M'"))
    st.append(("tau3", "SELECT k AS rk, (CAST(CAST(date_diff('day', v, mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS tau FROM __let7"))
    df = lambda p, j: _df(p, j, "w.zs0")
    cs = ", ".join("CASE WHEN t3.role_1 = 'RAT' AND %d = 1 THEN t3.fa_1 WHEN t3.fa_%d IS NULL THEN 0.0E0 ELSE t3.fa_%d * %s END AS c_%d"
                   % (j, j, j, df("t3.", j), j) for j in J)
    sc = "CASE WHEN role_1 = 'RAT' THEN 0.0E0 ELSE " + " + ".join("c_%d" % j for j in J) + " END"   # FLT's c_j, each computed once
    an = " + ".join("CASE WHEN a.yf_%d IS NULL THEN 0.0E0 ELSE a.yf_%d * %s END" % (i, i, df("a.", i)) for i in J)
    fq = lambda m: "CASE f.fk_%d WHEN 1 THEN w.q_1 WHEN 2 THEN w.q_2 WHEN 3 THEN w.q_3 ELSE w.q_4 END" % m
    f1s = " + ".join("CASE WHEN f.yf_%d IS NULL THEN 0.0E0 ELSE f.yf_%d * %s * %s END" % (m, m, fq(m), df("f.", m)) for m in range(1, 5))
    extra = ("zs0", "q_1", "q_2", "q_3", "q_4", "anp")
    l0 = ("SELECT %s, e.q, e.qp, t.tau, t3.role_1, %s, CASE WHEN a.k IS NULL THEN NULL ELSE %s END AS an,"
          " CASE WHEN f.k IS NULL THEN NULL ELSE %s END AS fra1%s, w.zs0, w.q_1, w.q_2, w.q_3, w.q_4, w.anp"
          " FROM __WALK0 w JOIN q3 e ON w.sid * 100 + w.k = e.key AND w.it < 30 JOIN s3 t3 ON w.k = t3.k"
          " LEFT JOIN sa a ON w.k = a.k LEFT JOIN sf f ON w.k = f.k LEFT JOIN tau3 t ON w.k = t.rk"
          " JOIN __let14 s ON s.sc = 'EUR_3M' AND w.k = s.sk") % (STATE, cs, an, f1s, SHAPE)
    l0 = "SELECT *, %s AS sc FROM (%s)" % (sc, l0)
    l0 = ("SELECT *, CASE WHEN tau IS NOT NULL THEN 0.0E0 - (1.0E0 + q * tau) ELSE CASE WHEN anp IS NULL THEN fra1 ELSE qp * anp END"
          " - q * an END - sc AS k0, 0.0E0 AS k1 FROM (%s)") % l0
    seed = ("SELECT e.sid, 'EUR_3M' AS curve, 1 AS k, 0 AS it, e.q AS u, e.q - e.q AS dl, e.q - e.q AS zp, e.q - e.q AS zpp,"
            " e.q - e.q + 1.0E0 AS ps, z.zs0, q4.q_1, q4.q_2, q4.q_3, q4.q_4, CAST(NULL AS DOUBLE) AS anp"
            " FROM q3 e JOIN zl z ON e.sid = z.sid JOIN q4 ON e.sid = q4.sid WHERE e.k = 1")
    global L0_3
    L0_3 = l0
    st.append(("__let18", newton(seed, l0, M, extra, {"anp": "an"})))
    return st

def lean3(m3=3):
    """Both curves' equations made in each round (thin_d, thin_3): no equation table per quote set at all."""
    out = []
    for n, sql in PARTS:
        if n in ("__let13", "__let16", "__let17"):
            continue
        elif n == "__let15":
            out.extend(thin_d(3))
        elif n == "__let18":
            out.extend(thin_3(m3))
        else:
            out.append((n, sql))
    return out + [("knots_out", KNOTS)]

def lean3b(): return lean3(4)

def thin_3b(M, carry=False):
    """thin_3 with one table per knot (s3, sa, sf, tau and the shape joined once, outside the recursion) and EUR_D's
    knots joined each round from zl (carry=False) rather than carried in the state."""
    st = [s for s in lean_eq3() if s[0] in ("dfp", "zl", "s3", "sa", "sf", "q4")]
    st.append(("q3", "SELECT q.sid, q.qk AS k, q.sid * 100 + q.qk AS key, q.q, q.qp, q4.q_1, q4.q_2, q4.q_3, q4.q_4"
               " FROM __let12 q JOIN q4 ON q.sid = q4.sid WHERE q.qcurve = 'EUR_3M'"))
    st.append(("k3", "SELECT s3.*, " + ", ".join("a.yf_%d AS ayf_%d, a.sg_%d AS asg_%d, a.da_%d AS ada_%d, a.db_%d AS adb_%d" % ((i,) * 8) for i in J)
               + ", a.k IS NOT NULL AS has_a, f.k IS NOT NULL AS has_f, "
               + ", ".join("f.fk_%d AS ffk_%d, f.yf_%d AS fyf_%d, f.sg_%d AS fsg_%d, f.da_%d AS fda_%d, f.db_%d AS fdb_%d" % ((m,) * 10) for m in range(1, 5))
               + ", t.tau, s.pst, " + ", ".join("s.a2_%d AS sa2_%d, s.a_%d AS sa_%d, s.b_%d" % ((j,) * 5) for j in J)
               + " FROM s3 LEFT JOIN sa a ON s3.k = a.k LEFT JOIN sf f ON s3.k = f.k"
               " LEFT JOIN (SELECT k AS rk, (CAST(CAST(date_diff('day', v, mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS tau FROM __let7) t ON s3.k = t.rk"
               " JOIN __let14 s ON s.sc = 'EUR_3M' AND s3.k = s.sk"))
    zs = "w.zs0" if carry else "z.zs0"
    df = lambda p, j: _df(p, j, zs)
    cs = ", ".join("CASE WHEN t3.role_1 = 'RAT' AND %d = 1 THEN t3.fa_1 WHEN t3.fa_%d IS NULL THEN 0.0E0 ELSE t3.fa_%d * %s END AS c_%d"
                   % (j, j, j, df("t3.", j), j) for j in J)
    an = " + ".join("CASE WHEN t3.ayf_%d IS NULL THEN 0.0E0 ELSE t3.ayf_%d * %s END" % (i, i, df("t3.a", i)) for i in J)
    fq = lambda m: "CASE t3.ffk_%d WHEN 1 THEN e.q_1 WHEN 2 THEN e.q_2 WHEN 3 THEN e.q_3 ELSE e.q_4 END" % m
    f1s = " + ".join("CASE WHEN t3.fyf_%d IS NULL THEN 0.0E0 ELSE t3.fyf_%d * %s * %s END" % (m, m, fq(m), df("t3.f", m)) for m in range(1, 5))
    shape = ", t3.pst, " + ", ".join("t3.b_%d" % j for j in J) + ", " + ", ".join("t3.sa2_%d * w.zpp + t3.sa_%d * w.zp AS p_%d" % (j, j, j) for j in J)
    extra = ("zs0", "anp") if carry else ("anp",)
    l0 = ("SELECT %s, e.q, e.qp, t3.tau, t3.role_1, %s, CASE WHEN NOT t3.has_a THEN NULL ELSE %s END AS an,"
          " CASE WHEN NOT t3.has_f THEN NULL ELSE %s END AS fra1%s, %s w.anp"
          " FROM __WALK0 w JOIN q3 e ON w.sid * 100 + w.k = e.key AND w.it < 30 JOIN k3 t3 ON w.k = t3.k%s") % (
              STATE, cs, an, f1s, shape, "w.zs0," if carry else "", "" if carry else " JOIN zl z ON w.sid = z.sid")
    sc = "CASE WHEN role_1 = 'RAT' THEN 0.0E0 ELSE " + " + ".join("c_%d" % j for j in J) + " END"
    l0 = "SELECT *, %s AS sc FROM (%s)" % (sc, l0)
    l0 = ("SELECT *, CASE WHEN tau IS NOT NULL THEN 0.0E0 - (1.0E0 + q * tau) ELSE CASE WHEN anp IS NULL THEN fra1 ELSE qp * anp END"
          " - q * an END - sc AS k0, 0.0E0 AS k1 FROM (%s)") % l0
    global L0_3B
    L0_3B = l0
    seed = ("SELECT e.sid, 'EUR_3M' AS curve, 1 AS k, 0 AS it, e.q AS u, e.q - e.q AS dl, e.q - e.q AS zp, e.q - e.q AS zpp,"
            " e.q - e.q + 1.0E0 AS ps, %s CAST(NULL AS DOUBLE) AS anp FROM q3 e %s WHERE e.k = 1") % (
                ("z.zs0,", "JOIN zl z ON e.sid = z.sid") if carry else ("", ""))
    st.append(("__let18", newton(seed, l0, M, extra, {"anp": "an"})))
    return st

def lean4(carry=False):
    out = []
    for n, sql in PARTS:
        if n in ("__let13", "__let16", "__let17"):
            continue
        elif n == "__let15":
            out.extend(thin_d(3))
        elif n == "__let18":
            out.extend(thin_3b(3, carry))
        else:
            out.append((n, sql))
    return out + [("knots_out", KNOTS)]

def lean4c(): return lean4(True)

# ---- lean5: no LAG pass (the previous knot's quote is carried in the state), and each curve's own number of slots ----
def newton_n(seed, l0, M, slots, extra=(), commit_extra=None):
    """newton() over the given slots only (a curve's most terms in one knot)."""
    q = l0
    for i in range(1, M + 1):
        es = ", ".join("CASE WHEN c_%d <> 0.0E0 THEN c_%d * exp(0.0E0 - (p_%d + b_%d * x%d)) ELSE 0.0E0 END AS e%d_%d" % (j, j, j, j, i - 1, i, j) for j in slots)
        q = "SELECT *, %s FROM (%s)" % (es, q)
        f = "k0 + k1 * ps + " + " + ".join("e%d_%d" % (i, j) for j in slots)
        fp = " + ".join("(0.0E0 - b_%d * e%d_%d)" % (j, i, j) for j in slots)
        q = "SELECT *, %s AS f%d, %s AS fp%d FROM (%s)" % (f, i, fp, i, q)
        dl = "CASE WHEN conv%d THEN 0.0E0 WHEN fp%d = 0 THEN %s ELSE f%d / fp%d END" % (i - 1, i, ERR, i, i)
        q = ("SELECT *, CASE WHEN conv%d THEN x%d ELSE x%d - dl%d END AS x%d, conv%d OR abs(dl%d) <= 1.0E-10 AS conv%d"
             " FROM (SELECT *, %s AS dl%d FROM (%s))") % (i - 1, i - 1, i - 1, i, i, i - 1, i, i, dl, i, q)
    ce = commit_extra or {}
    ex = "".join(", CASE WHEN conv%d THEN %s ELSE %s END AS %s" % (M, ce[c], c, c) if c in ce else ", " + c for c in extra)
    out = ("SELECT sid, curve, CASE WHEN conv{M} THEN k + 1 ELSE k END AS k, CASE WHEN conv{M} THEN 0 ELSE it + {M} END AS it,"
           " x{M} AS u, 0.0E0 AS dl, CASE WHEN conv{M} THEN x{M} ELSE zp END AS zp, CASE WHEN conv{M} THEN zp ELSE zpp END AS zpp,"
           " CASE WHEN conv{M} AND k = 1 THEN exp(0.0E0 - pst * x{M}) ELSE ps END AS ps{ex} FROM ({q})").format(M=M, q=q, ex=ex)
    return "SELECT * FROM (WITH RECURSIVE __WALK0 AS (%s UNION ALL %s) SELECT * FROM __WALK0)" % (seed, out)

def shape_n(slots, tab="s"):
    return (", %s.pst, " % tab + ", ".join("%s.b_%d" % (tab, j) for j in slots) + ", "
            + ", ".join("%s.a2_%d * w.zpp + %s.a_%d * w.zp AS p_%d" % (tab, j, tab, j, j) for j in slots))

def thin_d5(M, n):
    slots = range(1, n + 1)
    st = [("qd", "SELECT sid, qk AS k, sid * 100 + qk AS key, q FROM quotes WHERE qcurve = 'EUR_D'")]
    terms = "SELECT k, j, CASE role WHEN 'FIX' THEN 1 WHEN 'PREV' THEN 2 ELSE 0 END AS rl, fa FROM __let11 WHERE curve = 'EUR_D'"
    st.append(("sd", "SELECT k, sum(CASE WHEN rl = 2 THEN 1 ELSE 0 END) AS np, "
               + ", ".join("max(CASE WHEN j = %d THEN rl END) AS rl_%d, max(CASE WHEN j = %d THEN fa END) AS fa_%d" % (j, j, j, j) for j in slots)
               + " FROM (%s) GROUP BY k" % terms))
    rat = "CASE WHEN w.qp = 0 THEN %s ELSE e.q / w.qp END" % ERR
    cs = ", ".join("CASE d.rl_%d WHEN 1 THEN 0.0E0 - e.q * d.fa_%d WHEN 2 THEN %s WHEN 0 THEN d.fa_%d ELSE 0.0E0 END AS c_%d" % (j, j, rat, j, j) for j in slots)
    l0 = ("SELECT %s, e.q, w.qp, 0.0E0 AS k0, CASE WHEN w.k = 1 THEN 0.0E0 ELSE 1.0E0 - CASE WHEN d.np > 0 THEN %s ELSE 0.0E0 END END AS k1, %s%s"
          " FROM __WALK0 w JOIN qd e ON w.sid * 100 + w.k = e.key AND w.it < 30 JOIN sd d ON w.k = d.k JOIN __let14 s ON s.sc = 'EUR_D' AND w.k = s.sk") % (STATE, rat, cs, shape_n(slots))
    seed = "SELECT sid, 'EUR_D' AS curve, 1 AS k, 0 AS it, q AS u, q - q AS dl, q - q AS zp, q - q AS zpp, q - q + 1.0E0 AS ps, q AS qp FROM qd WHERE k = 1"
    st.append(("__let15", newton_n(seed, l0, M, slots, ("qp",), {"qp": "q"})))
    return st

def thin_3c(M):
    """thin_3b with the quotes read straight (no LAG pass): the previous knot's quote is carried in the state."""
    st = [s for s in lean_eq3() if s[0] in ("dfp", "zl", "s3", "sa", "sf")]
    st.append(("q4", "SELECT sid, " + ", ".join("max(CASE WHEN qk = %d THEN q END) AS q_%d" % (m, m) for m in range(1, 5))
               + " FROM quotes WHERE qcurve = 'EUR_3M' AND qk <= 4 GROUP BY sid"))
    st.append(("q3", "SELECT q.sid, q.qk AS k, q.sid * 100 + q.qk AS key, q.q, q4.q_1, q4.q_2, q4.q_3, q4.q_4"
               " FROM quotes q JOIN q4 ON q.sid = q4.sid WHERE q.qcurve = 'EUR_3M'"))
    k3 = [s for s in thin_3b(M) if s[0] == "k3"][0]
    st.append(k3)
    # the round reads the carried previous quote; the state commits it as the knot's own quote
    l0 = L0_3B.replace("e.qp", "w.qp")
    seed = ("SELECT e.sid, 'EUR_3M' AS curve, 1 AS k, 0 AS it, e.q AS u, e.q - e.q AS dl, e.q - e.q AS zp, e.q - e.q AS zpp,"
            " e.q - e.q + 1.0E0 AS ps, CAST(NULL AS DOUBLE) AS anp, e.q AS qp FROM q3 e WHERE e.k = 1")
    st.append(("__let18", newton_n(seed, l0, M, J, ("anp", "qp"), {"anp": "an", "qp": "q"})))
    return st

def lean5(nd=7):
    out = []
    for n, sql in PARTS:
        if n in ("__let12", "__let13", "__let16", "__let17"):
            continue
        elif n == "__let15":
            out.extend(thin_d5(3, nd))
        elif n == "__let18":
            out.extend(thin_3c(3))
        else:
            out.append((n, sql))
    return out + [("knots_out", KNOTS)]

def lean5a(): return lean5(20)

# ---- broadcast: every quote set at the same knot in a round, the knot's own row joined as one row (constants) ----
def lean5b(nd=7):
    out = []
    for n, sql in lean5(nd):
        if n == "__let18":
            assert sql.count("JOIN k3 t3 ON w.k = t3.k") == 1
            sql = sql.replace("JOIN k3 t3 ON w.k = t3.k", "CROSS JOIN (SELECT * FROM k3 WHERE k = (SELECT max(k) FROM __WALK0)) t3")
        out.append((n, sql))
    return out

def lean5c(nd=7):
    """lean5b, and EUR_D's knot rows (sd, the shape) broadcast too."""
    out = []
    for n, sql in lean5b(nd):
        if n == "__let15":
            a, b = "JOIN sd d ON w.k = d.k", "JOIN __let14 s ON s.sc = 'EUR_D' AND w.k = s.sk"
            assert sql.count(a) == 1 and sql.count(b) == 1
            sql = sql.replace(a, "CROSS JOIN (SELECT * FROM sd WHERE k = (SELECT max(k) FROM __WALK0)) d").replace(
                b, "CROSS JOIN (SELECT * FROM __let14 WHERE sc = 'EUR_D' AND sk = (SELECT max(k) FROM __WALK0)) s")
        out.append((n, sql))
    return out

# ---- lockstep: one knot a round for every quote set (M Newton steps, the rest skipped once converged; an error if a
# knot has not converged after M), so the round's knot row is one row, joined as constants ----
NOCONV = "error(chr(31) || ('LG#2') || chr(31))"
STATE6 = "w.sid, w.curve, w.k, w.u AS x0, FALSE AS conv0, w.zp, w.zpp, w.ps"
KNOTS6 = """SELECT sid, curve, k - 1 AS k, zp AS z FROM __let15 WHERE k >= 2
  UNION ALL SELECT sid, curve, k - 1 AS k, zp AS z FROM __let18 WHERE k >= 2"""

SKIP = {"mode": "conv-first"}
def newton_ls(seed, l0, M, slots, extra=(), commit=None):
    """mode: conv-first (skip a converged row's terms, the check first), const-first (the empty-slot check first, so an
    empty slot stays a constant), none (every step computed; the freeze alone keeps x)."""
    mode = SKIP["mode"]
    q = l0
    for i in range(1, M + 1):
        p = i - 1
        term = "c_%d * exp(0.0E0 - (p_%d + b_%d * x%d))"
        if mode == "conv-first":
            es = ", ".join(("CASE WHEN conv%d OR c_%d = 0.0E0 THEN 0.0E0 ELSE " + term + " END AS e%d_%d") % (p, j, j, j, j, p, i, j) for j in slots)
        elif mode == "const-first":
            es = ", ".join(("CASE WHEN c_%d = 0.0E0 THEN 0.0E0 WHEN conv%d THEN 0.0E0 ELSE " + term + " END AS e%d_%d") % (j, p, j, j, j, p, i, j) for j in slots)
        else:
            es = ", ".join(("CASE WHEN c_%d <> 0.0E0 THEN " + term + " ELSE 0.0E0 END AS e%d_%d") % (j, j, j, j, p, i, j) for j in slots)
        q = "SELECT *, %s FROM (%s)" % (es, q)
        fs = "k0 + k1 * ps + %s" % " + ".join("e%d_%d" % (i, j) for j in slots)
        fps = " + ".join("(0.0E0 - b_%d * e%d_%d)" % (j, i, j) for j in slots)
        if mode == "none":
            f, fp = fs, fps
        else:
            f, fp = "CASE WHEN conv%d THEN 0.0E0 ELSE %s END" % (p, fs), "CASE WHEN conv%d THEN 1.0E0 ELSE %s END" % (p, fps)
        q = "SELECT *, %s AS f%d, %s AS fp%d FROM (%s)" % (f, i, fp, i, q)
        dl = "CASE WHEN conv%d THEN 0.0E0 WHEN fp%d = 0 THEN %s ELSE f%d / fp%d END" % (p, i, ERR, i, i)
        q = ("SELECT *, CASE WHEN conv%d THEN x%d ELSE x%d - dl%d END AS x%d, conv%d OR abs(dl%d) <= 1.0E-10 AS conv%d"
             " FROM (SELECT *, %s AS dl%d FROM (%s))") % (p, p, p, i, i, p, i, i, dl, i, q)
    ce = commit or {}
    ex = "".join(", %s AS %s" % (ce.get(c, c), c) for c in extra)
    out = ("SELECT sid, curve, k + 1 AS k, CASE WHEN conv{M} THEN x{M} ELSE {E} END AS u, CASE WHEN conv{M} THEN x{M} ELSE {E} END AS zp,"
           " zp AS zpp, CASE WHEN k = 1 THEN exp(0.0E0 - pst * x{M}) ELSE ps END AS ps{ex} FROM ({q})").format(M=M, q=q, ex=ex, E=NOCONV)
    return "SELECT * FROM (WITH RECURSIVE __WALK0 AS (%s UNION ALL %s) SELECT * FROM __WALK0)" % (seed, out)

ROUNDK = "(SELECT max(k) FROM __WALK0)"

def ls_d(M, n):
    slots = range(1, n + 1)
    st = [("qd", "SELECT sid, qk AS k, sid * 100 + qk AS key, q FROM quotes WHERE qcurve = 'EUR_D'")]
    terms = "SELECT k, j, CASE role WHEN 'FIX' THEN 1 WHEN 'PREV' THEN 2 ELSE 0 END AS rl, fa FROM __let11 WHERE curve = 'EUR_D'"
    st.append(("sd", "SELECT k, sum(CASE WHEN rl = 2 THEN 1 ELSE 0 END) AS np, "
               + ", ".join("max(CASE WHEN j = %d THEN rl END) AS rl_%d, max(CASE WHEN j = %d THEN fa END) AS fa_%d" % (j, j, j, j) for j in slots)
               + " FROM (%s) GROUP BY k" % terms))
    st.append(("kd", "SELECT d.*, s.pst, " + ", ".join("s.a2_%d, s.a_%d, s.b_%d" % (j, j, j) for j in slots)
               + " FROM sd d JOIN __let14 s ON s.sc = 'EUR_D' AND d.k = s.sk"))
    rat = "CASE WHEN w.qp = 0 THEN %s ELSE e.q / w.qp END" % ERR
    cs = ", ".join("CASE d.rl_%d WHEN 1 THEN 0.0E0 - e.q * d.fa_%d WHEN 2 THEN %s WHEN 0 THEN d.fa_%d ELSE 0.0E0 END AS c_%d" % (j, j, rat, j, j) for j in slots)
    l0 = ("SELECT %s, e.q, w.qp, 0.0E0 AS k0, CASE WHEN w.k = 1 THEN 0.0E0 ELSE 1.0E0 - CASE WHEN d.np > 0 THEN %s ELSE 0.0E0 END END AS k1, %s%s"
          " FROM __WALK0 w JOIN qd e ON w.sid * 100 + w.k = e.key CROSS JOIN (SELECT * FROM kd WHERE k = %s) d") % (
              STATE6, rat, cs, shape_n(slots, "d"), ROUNDK)
    seed = "SELECT sid, 'EUR_D' AS curve, 1 AS k, q AS u, q - q AS zp, q - q AS zpp, q - q + 1.0E0 AS ps, q AS qp FROM qd WHERE k = 1"
    st.append(("__let15", newton_ls(seed, l0, M, slots, ("qp",), {"qp": "q"})))
    return st

def ls_3(M):
    st = [(n, q.replace("WHERE it = 0 AND k >= 2", "WHERE k >= 2") if n == "zl" else q)
          for n, q in thin_3c(3) if n in ("dfp", "zl", "s3", "sa", "sf", "q4", "q3", "k3")]
    l0 = L0_3B.replace("e.qp", "w.qp").replace(STATE, STATE6).replace(" AND w.it < 30", "")
    a = "JOIN k3 t3 ON w.k = t3.k"
    assert l0.count(a) == 1
    l0 = l0.replace(a, "CROSS JOIN (SELECT * FROM k3 WHERE k = %s) t3" % ROUNDK)
    seed = ("SELECT e.sid, 'EUR_3M' AS curve, 1 AS k, e.q AS u, e.q - e.q AS zp, e.q - e.q AS zpp, e.q - e.q + 1.0E0 AS ps,"
            " CAST(NULL AS DOUBLE) AS anp, e.q AS qp FROM q3 e WHERE e.k = 1")
    st.append(("__let18", newton_ls(seed, l0, M, J, ("anp", "qp"), {"anp": "an", "qp": "q"})))
    return st

def lean6(md=6, m3=4, nd=7):
    out = []
    for n, sql in PARTS:
        if n in ("__let12", "__let13", "__let16", "__let17"):
            continue
        elif n == "__let15":
            out.extend(ls_d(md, nd))
        elif n == "__let18":
            out.extend(ls_3(m3))
        else:
            out.append((n, sql))
    return out + [("knots_out", KNOTS6)]

def lean6_53(): return lean6(5, 3)
def lean6_43(): return lean6(4, 3)
def lean6_63(): return lean6(6, 3)

def lean6c(): SKIP["mode"] = "const-first"; return lean6(4, 3)
def lean6n(): SKIP["mode"] = "none"; return lean6(4, 3)

def unrolled():
    import unrolled as U
    return U.statements()

def _unrolled_g(zpick):
    import unrolled_g as G
    qw, zw, yw, ko = G.statements(zpick)
    out = []
    for n, sql in lean6n():
        if n in ("__let15", "__let18", "knots_out", "qd", "zl", "q3", "q4"):
            continue
        out.append((n, sql))
    return out + [("qw", qw), ("zw", zw), ("yw", yw), ("knots_out", ko)]

def unrolled_g(): return _unrolled_g("list")
def unrolled_gc(): return _unrolled_g("case")

def lean6m(): SKIP["mode"] = "const-first"; return lean6(6, 5)

# ---- fold in a row: no recursion, one row per quote set, each curve a list_reduce over its knots (fold.py) ----
def fold1():
    import fold as F
    return F.fold()

def fold1u():
    import fold as F
    return F.fold(unroll=True)

def fold2():
    import fold2 as F
    return F.fold2()

def fold2d():
    import fold2 as F
    return F.fold2(let_dl=True)

# ---- lean6n in P parts by quote set, the parts' recursions side by side in one statement (UNION ALL) ----
def _parts(sql, P, seed_from):
    """sql: a statement SELECT * FROM (WITH RECURSIVE __WALK0 AS (seed UNION ALL step) SELECT * FROM __WALK0);
    each part's seed keeps sid % P = p."""
    assert sql.count(seed_from) == 1
    return " UNION ALL ".join("(%s)" % sql.replace(seed_from, "%s AND %s.sid %% %d = %d" % (seed_from, "e" if " e WHERE" in seed_from else "qd", P, p)) for p in range(P))

def lean6p(P=4):
    out = []
    for n, sql in lean6n():
        if n == "__let15":
            sql = _parts(sql, P, "FROM qd WHERE k = 1")
        elif n == "__let18":
            sql = _parts(sql, P, "FROM q3 e WHERE e.k = 1")
        out.append((n, sql))
    return out

def lean6p2(): return lean6p(2)
def lean6p8(): return lean6p(8)
