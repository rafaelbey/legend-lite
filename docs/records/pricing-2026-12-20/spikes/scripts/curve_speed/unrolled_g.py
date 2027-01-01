"""Unrolled, but generic: lite could write this when the knot count is known when the query is written (the curve's
instruments listed in the program). Each knot's structural row is read from the database's own table (kd, k3: computed
in SQL, as lite computes them) and joined as one row; every expression is lean6n's round, slot for slot (no literal, no
decision made from a structural value)."""
import os
ERR = "error(chr(31) || ('LG#1') || chr(31))"
NOCONV = "error(chr(31) || ('LG#2') || chr(31))"

class Chain:
    def __init__(self, src, cols):
        self.sql, self.cols = src, list(cols)
    def add(self, exprs, drop=()):
        keep = [c for c in self.cols if c not in drop]
        self.sql = "SELECT %s FROM (%s)" % (", ".join(keep + ["%s AS %s" % (e, n) for n, e in exprs]), self.sql)
        self.cols = keep + [n for n, _ in exprs]
    def join_row(self, table, k, cols):
        """the knot's structural row, one row, its columns added (as constants)"""
        self.sql = "SELECT p.*, %s FROM (%s) p CROSS JOIN (SELECT * FROM %s WHERE k = %d) s" % (
            ", ".join("s.%s AS %s" % (c, c) for c in cols), self.sql, table, k)
        self.cols += cols

def newton(ch, slots, k1, M, x0):
    ch.add([("x0", x0), ("conv0", "FALSE")]); locs = ["x0", "conv0"]
    for i in range(1, M + 1):
        p = i - 1
        es = [("e%d_%d" % (i, j), "CASE WHEN c_%d <> 0.0E0 THEN c_%d * exp(0.0E0 - (p_%d + b_%d * x%d)) ELSE 0.0E0 END" % (j, j, j, j, p)) for j in slots]
        ch.add(es); locs += [n for n, _ in es]
        f = "k0 + %s * ps + %s" % (k1, " + ".join("e%d_%d" % (i, j) for j in slots))
        fp = " + ".join("(0.0E0 - b_%d * e%d_%d)" % (j, i, j) for j in slots)
        ch.add([("f%d" % i, f), ("fp%d" % i, fp)]); locs += ["f%d" % i, "fp%d" % i]
        ch.add([("dl%d" % i, "CASE WHEN conv%d THEN 0.0E0 WHEN fp%d = 0 THEN %s ELSE f%d / fp%d END" % (p, i, ERR, i, i))]); locs.append("dl%d" % i)
        ch.add([("x%d" % i, "CASE WHEN conv%d THEN x%d ELSE x%d - dl%d END" % (p, p, p, i)), ("conv%d" % i, "conv%d OR abs(dl%d) <= 1.0E-10" % (p, i))])
        locs += ["x%d" % i, "conv%d" % i]
    return locs

def eur_d(M=4, n=7, nk=12):
    slots = range(1, n + 1)
    ch = Chain("SELECT * FROM qw", ["sid"] + ["qd_%d" % k for k in range(1, 13)] + ["q3_%d" % k for k in range(1, 12)])
    ch.add([("ps", "1.0E0")])
    scols = ["np", "pst"] + ["%s_%d" % (c, j) for j in slots for c in ("rl", "fa", "a2", "a", "b")]
    for k in range(1, nk + 1):
        q, qp = "qd_%d" % k, "qd_%d" % (k - 1 if k > 1 else 1)
        zp, zpp = ("z_%d" % (k - 1) if k >= 2 else "0.0E0"), ("z_%d" % (k - 2) if k >= 3 else "0.0E0")
        ch.join_row("kd", k, scols)
        rat = "CASE WHEN %s = 0 THEN %s ELSE %s / %s END" % (qp, ERR, q, qp)
        pre = [("c_%d" % j, "CASE rl_%d WHEN 1 THEN 0.0E0 - %s * fa_%d WHEN 2 THEN %s WHEN 0 THEN fa_%d ELSE 0.0E0 END" % (j, q, j, rat, j)) for j in slots]
        pre += [("p_%d" % j, "a2_%d * %s + a_%d * %s" % (j, zpp, j, zp)) for j in slots]
        pre += [("k0", "0.0E0"), ("k1", "0.0E0" if k == 1 else "1.0E0 - CASE WHEN np > 0 THEN %s ELSE 0.0E0 END" % rat)]
        ch.add(pre)
        locs = newton(ch, slots, "k1", M, q if k == 1 else "z_%d" % (k - 1))
        commit = [("z_%d" % k, "CASE WHEN conv%d THEN x%d ELSE %s END" % (M, M, NOCONV))]
        commit.append(("ps_new", "exp(0.0E0 - pst * x%d)" % M if k == 1 else "ps"))
        ch.add(commit, drop=locs + [n for n, _ in pre] + scols + ["ps"])
        ch.add([("ps", "ps_new")], drop=["ps_new"])
    ch.add([], drop=["ps"])
    return ch.sql

def eur_3m(M=3, nk=11, zpick="list"):
    J = range(1, 21)
    ch = Chain("SELECT * FROM zw", ["sid"] + ["q3_%d" % k for k in range(1, 12)] + ["z_%d" % k for k in range(1, 13)])
    if zpick == "list":
        ch.add([("zs0", "list_value(0.0E0, %s)" % ", ".join("z_%d" % k for k in range(1, 13))), ("anp", "CAST(NULL AS DOUBLE)")])
        Z = lambda i: "zs0[%s]" % i
    else:
        ch.add([("anp", "CAST(NULL AS DOUBLE)")])
        Z = lambda i: "CASE %s WHEN 1 THEN 0.0E0 %s END" % (i, " ".join("WHEN %d THEN z_%d" % (m + 1, m) for m in range(1, 13)))
    df = lambda p, j: "exp(0.0E0 - (%sda_%d * %s + %sdb_%d * %s))" % (p, j, Z("%ssg_%d" % (p, j)), p, j, Z("%ssg_%d + 1" % (p, j)))
    scols = (["role_1", "has_a", "has_f", "tau", "pst"] + ["%s_%d" % (c, j) for j in J for c in ("fa", "sg", "da", "db", "ayf", "asg", "ada", "adb", "sa2", "sa", "b")]
             + ["%s_%d" % (c, m) for m in range(1, 5) for c in ("ffk", "fyf", "fsg", "fda", "fdb")])
    for k in range(1, nk + 1):
        q, qp = "q3_%d" % k, "q3_%d" % (k - 1 if k > 1 else 1)
        zp, zpp = ("y_%d" % (k - 1) if k >= 2 else "0.0E0"), ("y_%d" % (k - 2) if k >= 3 else "0.0E0")
        ch.join_row("k3", k, scols)
        cs = [("c_%d" % j, "CASE WHEN role_1 = 'RAT' AND %d = 1 THEN fa_1 WHEN fa_%d IS NULL THEN 0.0E0 ELSE fa_%d * %s END" % (j, j, j, df("", j))) for j in J]
        an = " + ".join("CASE WHEN ayf_%d IS NULL THEN 0.0E0 ELSE ayf_%d * %s END" % (i, i, df("a", i)) for i in J)
        fq = lambda m: "CASE ffk_%d WHEN 1 THEN q3_1 WHEN 2 THEN q3_2 WHEN 3 THEN q3_3 ELSE q3_4 END" % m
        fr = " + ".join("CASE WHEN fyf_%d IS NULL THEN 0.0E0 ELSE fyf_%d * %s * %s END" % (m, m, fq(m), df("f", m)) for m in range(1, 5))
        pre = cs + [("an", "CASE WHEN NOT has_a THEN NULL ELSE %s END" % an), ("fra1", "CASE WHEN NOT has_f THEN NULL ELSE %s END" % fr)]
        pre += [("p_%d" % j, "sa2_%d * %s + sa_%d * %s" % (j, zpp, j, zp)) for j in J]
        ch.add(pre)
        ch.add([("sc", "CASE WHEN role_1 = 'RAT' THEN 0.0E0 ELSE %s END" % " + ".join("c_%d" % j for j in J))])
        ch.add([("k0", "CASE WHEN tau IS NOT NULL THEN 0.0E0 - (1.0E0 + %s * tau) ELSE CASE WHEN anp IS NULL THEN fra1 ELSE %s * anp END - %s * an END - sc" % (q, qp, q)),
                ("k1", "0.0E0"), ("ps", "1.0E0")])
        locs = newton(ch, J, "k1", M, q if k == 1 else "y_%d" % (k - 1))
        ch.add([("y_%d" % k, "CASE WHEN conv%d THEN x%d ELSE %s END" % (M, M, NOCONV)), ("anp_new", "an")],
               drop=locs + [n for n, _ in pre] + scols + ["sc", "k0", "k1", "ps", "anp"])
        ch.add([("anp", "anp_new")], drop=["anp_new"])
    ch.add([], drop=["anp"] + (["zs0"] if zpick == "list" else []))
    return ch.sql

def statements(zpick="list"):
    import unrolled as U
    st = dict(U.statements())
    return st["qw"], eur_d(), eur_3m(zpick=zpick), st["knots_out"]
