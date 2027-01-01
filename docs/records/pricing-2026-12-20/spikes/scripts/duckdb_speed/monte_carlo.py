"""The Monte Carlo spike's SQL by hand: a European call and an Asian call on 12 dates, a million paths each.
VERSIONS: name to (tables, SQL)."""
import os, re
from common import DATA, asian_one, better, one, unguarded
from options import horner

# Wichura's AS241: the inverse normal, highest power first
A = [2509.0809287301226727, 33430.575583588128105, 67265.770927008700853, 45921.953931549871457, 13731.693765509461125, 1971.5909503065514427, 133.14166789178437745, 3.387132872796366608]
B = [5226.495278852545925, 28729.085735721942674, 39307.89580009271061, 21213.794301586595867, 5394.1960214247511077, 687.1870074920579083, 42.313330701600911252, 1.0]
C = [7.7454501427834140764e-4, 0.0227238449892691845833, 0.24178072517745061177, 1.27045825245236838258, 3.64784832476320460504, 5.7694972214606914055, 4.6303378461565452959, 1.42343711074968357734]
D = [1.05075007164441684324e-9, 5.475938084995344946e-4, 0.0151986665636164571966, 0.14810397642748007459, 0.68976733498510000455, 1.6763848301838038494, 2.05319162663775882187, 1.0]
E = [2.01033439929228813265e-7, 2.71155556874348757815e-5, 0.0012426609473880784386, 0.026532189526576123093, 0.29656057182850489123, 1.7848265399172913358, 5.4637849111641143699, 6.6579046435011037772]
F = [2.04426310338993978564e-15, 1.4215117583164458887e-7, 1.8463183175100546818e-5, 7.868691311456132591e-4, 0.0148753612908506148525, 0.13692988092273580531, 0.59983220655588793769, 1.0]

def normals(src, ms, keep=""):
    """from uniform columns u<m> of src, normal columns z<m>, each value the formula reads twice made a column once"""
    each = lambda f: ", ".join(f.replace("#", m) for m in ms)
    central, tail, far = (horner("r#", A) + " / " + horner("r#", B), horner("(t# - 1.6E0)", C) + " / " + horner("(t# - 1.6E0)", D),
        horner("(t# - 5.0E0)", E) + " / " + horner("(t# - 5.0E0)", F))
    return ("(SELECT " + keep + each("CASE WHEN abs(q#) <= 0.425E0 THEN q# * (" + central + ") ELSE sign(q#) * CASE WHEN t# <= 5.0E0 THEN " + tail + " ELSE " + far + " END END AS z#")
        + " FROM (SELECT " + keep + each("q#, 0.180625E0 - q# * q# AS r#, CASE WHEN abs(q#) > 0.425E0 THEN sqrt(-ln(0.5E0 - abs(q#))) END AS t#")
        + " FROM (SELECT " + keep + each("u# - floor(u#) - 0.5E0 AS q#") + " FROM " + src + ")))")

# the paths' numbers: from one generated row source, which one thread reads; stored, or grouped, so that threads share them
PATHS = "range(0, 1000000) p(n)"
def blocks(size):
    return "(SELECT b * {0} + unnest(range(0, {0})) AS n FROM (SELECT b FROM range(0, 1000000 // {0}) r(b) GROUP BY b))".format(size)
UNION = "(" + " UNION ALL ".join("SELECT * FROM range(%d, %d)" % (i * 125000, (i + 1) * 125000) for i in range(8)) + ") p(n)"

def european(paths):
    u = "(SELECT 0.5E0 + (n + 1) * (1.0E0 / 1.618033988749895E0) AS u FROM " + paths + ")"
    return "SELECT exp(-0.05E0) * avg(greatest(100.0E0 * exp(0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0) + 0.3E0 * z) - 100.0E0, 0.0E0)) AS p FROM " + normals(u, [""])
DATES = [str(m) for m in range(1, 13)]
DRIFT, VOL = "((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 12.0E0))", "(0.3E0 * sqrt(1.0E0 / 12.0E0))"
def asian(paths):
    """one row a path, a column a date: the running sum is an addition, and there is no window and no group"""
    al = ["(exp(%s.0E0 * ln(1.0E0 / 1.0570505752212285E0)) - floor(exp(%s.0E0 * ln(1.0E0 / 1.0570505752212285E0))))" % (m, m) for m in DATES]
    u = "(SELECT " + ", ".join("0.5E0 + (n + 1) * %s AS u%s" % (a, m) for a, m in zip(al, DATES)) + " FROM " + paths + ")"
    s = normals(u, DATES)
    for m in DATES:   # each date's running sum, from the one before it
        before = "s%d + " % (int(m) - 1) if m != "1" else ""
        s = "(SELECT *, %s%s + %s * z%s AS s%s FROM %s)" % (before, DRIFT, VOL, m, m, s)
    return ("SELECT exp(-0.05E0) * avg(greatest(a - 100.0E0, 0.0E0)) AS ari, exp(-0.05E0) * avg(greatest(exp(ln(100.0E0) + g) - 100.0E0, 0.0E0)) AS geo FROM (SELECT ("
        + " + ".join("exp(ln(100.0E0) + s%s)" % m for m in DATES) + ") / 12.0E0 AS a, (" + " + ".join("s" + m for m in DATES) + ") / 12.0E0 AS g FROM " + s + ")")

def asian_lists(paths):
    """one row a path, a list of its dates: the number of dates is data, not columns"""
    central = horner("(0.180625E0 - q * q)", A) + " / " + horner("(0.180625E0 - q * q)", B)
    tail, far = (horner("(t - %s)" % x, a) + " / " + horner("(t - %s)" % x, b) for x, a, b in (("1.6E0", C, D), ("5.0E0", E, F)))
    return ("SELECT exp(-0.05E0) * avg(greatest(a - 100.0E0, 0.0E0)) AS ari, exp(-0.05E0) * avg(greatest(exp(ln(100.0E0) + g) - 100.0E0, 0.0E0)) AS geo"
        " FROM (SELECT list_avg(list_transform(s, lambda x: exp(ln(100.0E0) + x))) AS a, list_avg(s) AS g"
        " FROM (SELECT list_transform(z, lambda x, i: list_sum(z[1:i])) AS s"
        " FROM (SELECT list_transform(q, lambda q, i: " + DRIFT + " + " + VOL + " * CASE WHEN abs(q) <= 0.425E0 THEN q * (" + central + ") ELSE sign(q) * list_transform([ts[i]], lambda t: CASE WHEN t <= 5.0E0 THEN "
        + tail + " ELSE " + far + " END)[1] END) AS z"
        " FROM (SELECT q, list_transform(q, lambda q: CASE WHEN abs(q) > 0.425E0 THEN sqrt(-ln(0.5E0 - abs(q))) END) AS ts"
        " FROM (SELECT list_transform(list_transform(al, lambda a: 0.5E0 + (n + 1) * a), lambda u: u - floor(u) - 0.5E0) AS q FROM " + paths +
        ", (SELECT list(w - floor(w) ORDER BY m) AS al FROM (SELECT m, exp(m * ln(1.0E0 / 1.0570505752212285E0)) AS w FROM range(1, 13) r(m))) d)))))")

def lite(kind):
    return open(os.path.join(DATA, "mc_%s_duckdb.sql" % kind)).read()
def shared(kind, rows):
    """as_table, but the paths' numbers in a form that threads share"""
    return as_table(kind).replace("range(0, 1000000) AS t2(n)", rows + " AS t2(n)")
STORED = "(WITH p AS MATERIALIZED (SELECT * FROM range(0, 1000000)) SELECT * FROM p)"
def as_table(kind):
    """lite's SQL, but the paths' numbers come from the table function, not from a list made while planning"""
    s, n = re.subn(r"FROM one AS t0\s+CROSS JOIN LATERAL \(\s+SELECT UNNEST\(range\(0, 1000000\)\) AS n\s+\) AS t2", "FROM one AS t0 CROSS JOIN range(0, 1000000) AS t2(n)", lite(kind))
    assert n == 1
    return s
def no_window():
    """as_table, but each path's sums from a list folded once a path in place of the window and the group"""
    s = as_table("asian")
    i = s.index("SELECT t7.n, AVG("); j = s.index("SELECT t12.n AS n, t12.m AS m, CASE WHEN abs(t12.u"); k = s.index(") AS t6\n")
    step = re.search(r"SUM\((.*?)\) OVER", s[i:j]).group(1)
    return (s[:i] + "SELECT n, list_sum(list_transform(ls, lambda x: exp(ln(100.0E0) + x))) / 12.0E0 AS a, list_sum(ls) / 12.0E0 AS g FROM (SELECT n, list_transform(range(1, 13), lambda i: list_sum(l[1:i])) AS ls"
        " FROM (SELECT n, list(" + step + " ORDER BY t6.m) AS l FROM (" + s[j:k] + ") AS t6 GROUP BY n))\n  ) AS t8\n) AS t9")

VERSIONS = {"eu_lite": (one, lambda: lite("european")), "eu_as_table": (one, lambda: as_table("european")),
    "eu_better": (one, lambda: better("european")), "as_better": (asian_one, lambda: better("asian")),
    "eu_unguarded": (one, lambda: unguarded(as_table("european"))),
    "eu_shared": (one, lambda: shared("european", blocks(2000))), "eu_stored": (one, lambda: shared("european", STORED)),
    "eu_hand": (one, lambda: european(PATHS)), "eu_blocks": (one, lambda: european(blocks(2000))), "eu_union": (one, lambda: european(UNION)),
    "as_lite": (asian_one, lambda: lite("asian")), "as_as_table": (asian_one, lambda: as_table("asian")), "as_unguarded": (asian_one, lambda: unguarded(as_table("asian"))),
    "as_shared": (asian_one, lambda: shared("asian", blocks(2000))), "as_stored": (asian_one, lambda: shared("asian", STORED)), "as_no_window": (asian_one, no_window),
    "as_hand": (asian_one, lambda: asian(PATHS)), "as_blocks": (asian_one, lambda: asian(blocks(2000))), "as_lists": (asian_one, lambda: asian_lists(PATHS)), "as_blocks_1000": (asian_one, lambda: asian(blocks(1000))), "as_blocks_20000": (asian_one, lambda: asian(blocks(20000))),
    "as_union": (asian_one, lambda: asian(UNION))}
