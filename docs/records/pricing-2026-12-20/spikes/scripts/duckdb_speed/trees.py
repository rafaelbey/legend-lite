"""The tree spikes' SQL by hand: 100 American puts on 1,000 steps, 100 Bermudan swaptions on 600.
VERSIONS: name to (tables, SQL)."""
import os
from common import DATA, better, puts, swaptions

DX = "(0.3E0 * sqrt(1.0E0 / 1000.0E0))"
DISC = "exp(-0.05E0 * (1.0E0 / 1000.0E0))"
PU = "(0.5E0 + 0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) / %s)" % DX

def put_blocks(B, S, steps=1000, join=False, once=False):
    """one row per trade and block of B neighbouring nodes, S steps (S <= B, dividing steps) a round: the window brings
    the next block's S values once a round, and each step is then arithmetic between columns"""
    assert steps % S == 0 and S <= B
    cols = lambda n: ", ".join("v%d" % m for m in range(n))
    leaf = ", ".join("greatest(k - 100.0E0 * exp((2 * (b * {B} + {m}) - {n}) * {DX}), 0.0E0) AS v{m}".format(B=B, m=m, n=steps, DX=DX) for m in range(B))
    # base: the stock price at the block's first node when the round starts; a node's price is base times a constant
    q = "(SELECT trade, k, i, b, 100.0E0 * exp((2 * b * %d - i) * %s) AS base, %s, %s FROM walk WHERE i > 0 WINDOW w AS (PARTITION BY trade ORDER BY b))" % (B, DX, cols(B),
        ", ".join("lead(v%d) OVER w AS v%d" % (m, B + m) for m in range(S)))
    if join:   # the next block's row by a join
        q = "(SELECT a.*, 100.0E0 * exp((2 * a.b * %d - a.i) * %s) AS base, %s FROM walk a LEFT JOIN walk n ON n.id = a.id + 1 WHERE a.i > 0)" % (B, DX,
            ", ".join("n.v%d AS v%d" % (m, B + m) for m in range(S)))
    if once:   # each payoff of the round a column: node m after s steps has the price of any other with the same 2 m + s
        q = "(SELECT *, %s FROM %s)" % (", ".join("k - base * exp(%d * %s) AS p%d" % (c, DX, c) for c in range(1, 2 * B + 2 * S - 2)), q)
    for s in range(1, S + 1):
        q = "(SELECT trade, k, i, b, base, %s%s FROM %s)" % ("".join("p%d, " % c for c in range(s + 1, 2 * B + 2 * S - s - 2)) if once else "", ", ".join(("greatest(" + ("p{c}" if once else "k - base * exp({c} * {DX})") + ", ({DISC} * {PU}) * v{up} + ({DISC} * (1.0E0 - {PU})) * v{m}) AS v{m}").format(
            c=2 * m + s, DX=DX, DISC=DISC, PU=PU, up=m + 1, m=m) for m in range(B + S - s)), q)
    if join:
        return """WITH RECURSIVE walk AS (SELECT trade * 10000 + CAST(b AS INTEGER) AS id, trade, k, %d AS i, CAST(b AS INTEGER) AS b, %s FROM trades, range(0, %d) r(b)
UNION ALL SELECT id, trade, k, i - %d, b, %s FROM %s WHERE b * %d <= i - %d)
SELECT trade, v0 AS v FROM walk WHERE i = 0 ORDER BY trade""" % (steps, leaf, steps // B + 1, S, cols(B), q.replace("SELECT trade, k, i,", "SELECT id, trade, k, i,"), B, S)
    return """WITH RECURSIVE walk AS (SELECT trade, k, %d AS i, CAST(b AS INTEGER) AS b, %s FROM trades, range(0, %d) r(b)
UNION ALL SELECT trade, k, i - %d, b, %s FROM %s WHERE b * %d <= i - %d)
SELECT trade, v0 AS v FROM walk WHERE i = 0 ORDER BY trade""" % (steps, leaf, steps // B + 1, S, cols(B), q, B, S)

def put_list():
    """one row per trade, its layer of the tree a list"""
    return """WITH RECURSIVE walk AS (SELECT trade, k, 1000 AS i, list_transform(range(0, 1001), lambda j: greatest(k - 100.0E0 * exp((2 * j - 1000) * {DX}), 0.0E0)) AS v FROM trades
UNION ALL SELECT trade, k, i - 1, list_transform(list_zip(v[2:], v[:-2]), lambda x, j: greatest(k - 100.0E0 * exp((2 * (j - 1) - (i - 1)) * {DX}), ({DISC} * {PU}) * x[1] + ({DISC} * (1.0E0 - {PU})) * x[2]))
  FROM walk WHERE i > 0)
SELECT trade, v[1] AS v FROM walk WHERE i = 0 ORDER BY trade""".format(DX=DX, DISC=DISC, PU=PU)

# What cannot change a put's price: above the strike by 5 standard deviations it is worth less than 1e-20 of the strike (to
# count, a path must also come back), and below the price at which even a put that never expires is exercised, it is exercised
GAMMA = "((0.5E0 * 0.3E0 * 0.3E0 - (0.05E0 - 0.02E0) - sqrt((0.05E0 - 0.02E0 - 0.5E0 * 0.3E0 * 0.3E0) ** 2 + 2.0E0 * 0.05E0 * 0.3E0 * 0.3E0)) / (0.3E0 * 0.3E0))"
LOW, HIGH = "(ln(k / 100.0E0) + ln({0} / ({0} - 1.0E0)))".format(GAMMA), "(ln(k / 100.0E0) + 5.0E0 * 0.3E0)"
UP, DOWN = "(%s * %s)" % (DISC, PU), "(%s * (1.0E0 - %s))" % (DISC, PU)

def put_levels(steps=1000):
    """one row a node, as lite, but on fixed price levels l (the stock at 100 exp(l DX)) and two steps a round, so that a
    row keeps its level, and only levels that matter are kept"""
    return """WITH RECURSIVE walk AS (SELECT trade, k, {n} AS i, l, greatest(k - 100.0E0 * exp(l * {DX}), 0.0E0) AS v
  FROM trades, (SELECT CAST(2 * x AS INTEGER) AS l FROM range(-{n} // 2, {n} // 2 + 1) r(x)) WHERE l * {DX} >= {LOW} AND l * {DX} <= {HIGH}
UNION ALL SELECT trade, k, i - 2, l, greatest(k - s, {UP} * vu + {DOWN} * vd)
  FROM (SELECT trade, k, i, l, s, greatest(k - s * exp({DX}), {UP} * above + {DOWN} * v) AS vu, greatest(k - s * exp(-{DX}), {UP} * v + {DOWN} * below) AS vd
    FROM (SELECT trade, k, i, l, v, 100.0E0 * exp(l * {DX}) AS s, coalesce(lead(v) OVER w, 0.0E0) AS above, coalesce(lag(v) OVER w, k - 100.0E0 * exp((l - 2) * {DX})) AS below
      FROM walk WHERE i > 0 WINDOW w AS (PARTITION BY trade ORDER BY l))))
SELECT trade, v FROM walk WHERE i = 0 AND l = 0 ORDER BY trade""".format(n=steps, DX=DX, LOW=LOW, HIGH=HIGH, UP=UP, DOWN=DOWN)

def put_band(B, S, steps=1000):
    """put_levels with a row per block of B levels and S steps a round (S even). t counts levels from the block's first"""
    assert S % 2 == 0 and steps % S == 0 and S <= 2 * B
    name = lambda t: "m%d" % -t if t < 0 else str(t)
    own, H = range(0, 2 * B, 2), S // 2
    pay = lambda t: "k - base * exp(%d * %s)" % (t, DX)
    q = "(SELECT a.id, a.trade, a.k, a.i, a.b, a.base, %s FROM (SELECT *, 100.0E0 * exp(2 * b * %d * %s) AS base FROM walk WHERE i > 0) a LEFT JOIN walk p ON p.id = a.id - 1 LEFT JOIN walk n ON n.id = a.id + 1)" % (
        ", ".join(["a.v%d" % t for t in own] + ["coalesce(p.v%d, a.%s) AS v%s" % (2 * B - 2 * m, pay(-2 * m).replace("base", "a.base"), name(-2 * m)) for m in range(1, H + 1)]
            + ["coalesce(n.v%d, 0.0E0) AS v%d" % (2 * m, 2 * B + 2 * m) for m in range(H)]), B, DX)
    q = "(SELECT *, %s FROM %s)" % (", ".join("%s AS p%s" % (pay(t), name(t)) for t in range(1 - S, 2 * B + S - 2)), q)
    for s in range(1, S + 1):
        made = range(s - S, 2 * B - 1 + S - s, 2)
        kept = range(s + 1 - S, 2 * B - 1 + S - s - 1) if s < S else []   # the payoffs the steps after this one read
        q = "(SELECT id, trade, k, i, b, %s FROM %s)" % (", ".join(["p" + name(t) for t in kept] + ["greatest(p{0}, {1} * v{2} + {3} * v{4}) AS v{0}".format(name(t), UP, name(t + 1), DOWN, name(t - 1)) for t in made]), q)
    leaf = ", ".join("greatest(k - 100.0E0 * exp((2 * b * %d + %d) * %s), 0.0E0) AS v%d" % (B, t, DX, t) for t in own)
    return """WITH RECURSIVE walk AS (SELECT trade * 10000 + b AS id, trade, k, %d AS i, b, %s
  FROM trades, (SELECT CAST(b AS INTEGER) AS b FROM range(-%d, %d) r(b)) WHERE (2 * b * %d + %d) * %s >= %s AND 2 * b * %d * %s <= %s
UNION ALL SELECT id, trade, k, i - %d, b, %s FROM %s)
SELECT trade, v0 AS v FROM walk WHERE i = 0 AND b = 0 ORDER BY trade""" % (steps, leaf, steps // (2 * B) + 1, steps // (2 * B) + 1, B, 2 * B - 2, DX, LOW, B, DX, HIGH, S, ", ".join("v%d" % t for t in own), q)

def lite(name):
    return open(os.path.join(DATA, "tree_%s_duckdb.sql" % name)).read()

def layers_once():
    """lite's Bermudan SQL, but the table each round reads (a row per layer) is made once, before the recursion"""
    s = lite("bermudan")
    i = s.index("(\n              SELECT t18.i AS li,"); j = s.index(") AS t19 ON", i) + 1; k = s.index("\nSELECT t25.trade")
    return s[:k] + ", layers AS MATERIALIZED " + s[i:j] + s[k:i] + "layers" + s[j:]

DT = "(6.0E0 / 600.0E0)"
ER = "exp(-0.1E0 * %s)" % DT
V2 = "((0.01E0 * 0.01E0) / (2.0E0 * 0.1E0) * (1.0E0 - exp(-2.0E0 * 0.1E0 * %s)))" % DT
STEP = "(sqrt(%s) * sqrt(3.0E0))" % V2
NODES = """nodes AS (SELECT j, CAST(k AS INTEGER) AS k, exp(-(j * {STEP}) * {DT}) AS d, (1.0E0 + e * e / {V2} - e * sqrt(3.0E0) / sqrt({V2})) / 6.0E0 AS p1,
    (2.0E0 - e * e / {V2}) / 3.0E0 AS p2, (1.0E0 + e * e / {V2} + e * sqrt(3.0E0) / sqrt({V2})) / 6.0E0 AS p3
  FROM (SELECT j, k, j * {STEP} * {ER} - k * {STEP} AS e FROM (SELECT j, floor(j * {STEP} * {ER} / {STEP} + 0.5E0) AS k FROM range(-600, 601) r(j))))""".format(STEP=STEP, DT=DT, V2=V2, ER=ER)

def swaption_blocks(B, S, half=520):
    """The branches are the same at every step but for the step's discount, which multiplies the whole layer and so comes
    out of the recursion. W is one step's branches: W^n on ones gives, at the middle node, the discounts (disc) and, at
    every node, the swap's bonds at each exercise date (exercise: value e - k y). walk then has one row per swaption and
    block of B nodes, and takes S steps a round."""
    assert 100 % S == 0 and S < B and 2 * half % B == 0
    name = lambda n: "m%d" % -n if n < 0 else str(n)
    blocks, own = 2 * half // B, range(B)
    vs = lambda f, sep=", ": sep.join(f.replace("#", str(m)) for m in own)
    weights = ", ".join("max(CASE WHEN o = %d THEN d * CASE j + (%d) - k WHEN -1 THEN p1 WHEN 0 THEN p2 WHEN 1 THEN p3 ELSE 0.0E0 END END) AS w%s_%s" % (n, d, name(n), name(d))
        for n in range(-S, B + S) for d in range(-2, 3))
    def rounds(src, keep, where):
        q = "(SELECT %s, w.*, %s FROM %s a JOIN weights w ON w.wb = a.b LEFT JOIN %s p ON p.id = a.id - 1 LEFT JOIN %s n ON n.id = a.id + 1 WHERE %s)" % (
            ", ".join("a." + c for c in keep), ", ".join(["a.v%d" % m for m in own] + ["coalesce(p.v%d, 0.0E0) AS v%s" % (B - m, name(-m)) for m in range(1, S + 2)]
                + ["coalesce(n.v%d, 0.0E0) AS v%d" % (m, B + m) for m in range(S + 1)]), src, src, src, where)
        for s in range(1, S + 1):   # each step needs a node more on each side, and one spare: the tree's edge branches two nodes in
            lo, hi = (s - S - 1, B + S - s + 1) if s < S else (0, B)
            have = range(lo - 1, hi + 1) if s < S else range(-2, B + 2)
            q = "(SELECT %s, %s FROM %s)" % (", ".join(keep + ["w%s_%s" % (name(n), name(d)) for n in (range(lo + 1, hi - 1) if s < S - 1 else own) for d in range(-2, 3) if s < S]), ", ".join(
                " + ".join("w%s_%s * v%s" % (name(n), name(d), name(n + d)) for d in range(-2, 3) if n + d in have) + " AS v" + name(n) for n in range(lo, hi)), q)
        return q
    mid = "v%d" % (half % B)
    return """WITH RECURSIVE """ + NODES + """,
weights AS MATERIALIZED (SELECT b AS wb, """ + weights + """
  FROM (SELECT CAST(b AS INTEGER) AS b, n.*, n.j - (b * {B} - {H}) AS o FROM range(0, {BL}) r(b) JOIN nodes n ON n.j >= b * {B} - {H} - {S} AND n.j < b * {B} - {H} + {B} + {S}) GROUP BY b),
ones AS (SELECT CAST(b AS INTEGER) AS id, CAST(b AS INTEGER) AS b, 0 AS i, """.format(B=B, H=half, BL=blocks, S=S) + vs("1.0E0 AS v#") + """ FROM range(0, %d) r(b)
  UNION ALL SELECT id, b, i + %d, """ % (blocks, S) + vs("v#") + " FROM " + rounds("ones", ["id", "b", "i"], "a.i < 600") + """),
disc AS (SELECT i, exp(-0.03E0 * (i * """ + DT + ")) / " + mid + " AS c FROM ones WHERE b = %d AND i %% 100 = 0)," % (half // B) + """
exercise AS MATERIALIZED (SELECT x.i AS xi, o.b AS xb, """ + vs("100.0E0 * any_value(x.c) - sum(CASE WHEN t.i = 600 THEN 100.0E0 * t.c * v# END) AS e#") + ", " + vs("sum(100.0E0 * t.c * v#) AS y#") + """
  FROM disc x JOIN disc t ON t.i > x.i JOIN ones o ON o.i = t.i - x.i WHERE x.i > 0 GROUP BY x.i, o.b),
walk AS (SELECT trade * 1000 + xb AS id, xb AS b, 500 AS i, trade, k, """ + vs("greatest(e# - k * y#, 0.0E0) AS v#") + """ FROM trades, exercise WHERE xi = 500
  UNION ALL SELECT id, b, i - %d, trade, k, """ % S + vs("CASE WHEN xi IS NULL THEN v# ELSE greatest(v#, e# - k * y#) END") + " FROM " + rounds("walk", ["id", "b", "i", "trade", "k"], "a.i > 0") + """ LEFT JOIN exercise ON xi = i - %d AND xb = b
  WHERE b * %d - %d <= i - %d AND (b + 1) * %d - %d > %d - i)
SELECT trade, %s AS o FROM walk WHERE i = 0 AND b = %d ORDER BY trade""" % (S, B, half, S, B, half, S, mid, half // B)

VERSIONS = {"put_lite": (puts, lambda: lite("put")), "put_better": (puts, lambda: better("puts")), "put_better_rows": (puts, lambda: better("puts_rows")),
    "put_list": (puts, put_list), "put_levels": (puts, put_levels),
    "swaption_lite": (swaptions, lambda: lite("bermudan")), "swaption_better": (swaptions, lambda: better("swaptions")), "swaption_better_rows": (swaptions, lambda: better("swaptions_rows")),
    "swaption_layers_once": (swaptions, layers_once)}
for B, S in ((1, 1), (2, 2), (10, 5), (10, 10), (20, 20)):   # B nodes to a row, S steps a round
    VERSIONS["put_%dx%d" % (B, S)] = (puts, lambda B=B, S=S: put_blocks(B, S))
    VERSIONS["put_%dx%d_join" % (B, S)] = (puts, lambda B=B, S=S: put_blocks(B, S, join=True))
    VERSIONS["put_%dx%d_once" % (B, S)] = (puts, lambda B=B, S=S: put_blocks(B, S, join=True, once=True))
for B, S in ((5, 4), (5, 10), (10, 4), (10, 8), (10, 10), (10, 20), (20, 10), (20, 20)): VERSIONS["put_band_%dx%d" % (B, S)] = (puts, lambda B=B, S=S: put_band(B, S))
for B, S in ((2, 1), (5, 4), (8, 5), (10, 5), (20, 10)): VERSIONS["swaption_%dx%d" % (B, S)] = (swaptions, lambda B=B, S=S: swaption_blocks(B, S))
# cut 110 nodes from the middle: 10 standard deviations of the rate at the end, where the whole tree reaches 46
for B, S in ((10, 5), (11, 5), (11, 10), (22, 10)): VERSIONS["swaption_cut_%dx%d" % (B, S)] = (swaptions, lambda B=B, S=S: swaption_blocks(B, S, 110))
