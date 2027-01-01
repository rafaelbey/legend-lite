"""The linear-rates spike's SQL by hand: 100,002 swaps, an FRA and a deposit. VERSIONS: name to (tables, SQL)."""
import os
from common import DATA, better, mixed_swaps, ranges_as_tables, swaps
from rates import CALENDARS, CURVES, FORWARDS, INDICES, LEGS, MONTHS, OVERNIGHT, PAYS, PERIODS, YEAR_FRACTION

BOOK = CALENDARS.strip() + CURVES + MONTHS + INDICES + LEGS.replace("{COLUMNS}", "l.dir, l.rate, l.lookback, l.lockout,").replace("{JOINS}", "")
# a coupon of a fixed or term-rate leg; amount per unit of rate and discounted: nq; an overnight coupon, with its
# first business day os and its number of days n in the index's calendar
COUPONS = PERIODS + """
cpn AS NOT MATERIALIZED (SELECT p.trade, p.kind, p.rate, p.dir * p.notional * """ + YEAR_FRACTION + """ * y.df AS nq, p.xi * 100000 + s.k AS fk, y.sg, y.sa, y.sb
  FROM per p JOIN adjm e ON e.mkey = p.e_k JOIN adjm s ON s.mkey = p.s_k JOIN pays y ON y.pkey = p.ri * 100000 + e.k WHERE p.kind <> 'OIS'),
ocp AS MATERIALIZED (SELECT q.*, ob.bn + 1 - ob.biz - oa.bn AS n, CAST((q.xi * 1000 + q.lookback) * 100000 + oa.bn AS BIGINT) AS os, x.ci * 100000 + oa.bn AS o0, x.pcid
  FROM (SELECT p.trade, p.rate, p.lookback, p.lockout, p.xi, p.dir * p.notional * """ + YEAR_FRACTION + """ * y.df AS nq, y.sg, y.sa, y.sb, e.a AS e, s.a AS s
    FROM per p JOIN adjm e ON e.mkey = p.e_k JOIN adjm s ON s.mkey = p.s_k JOIN pays y ON y.pkey = p.ri * 100000 + e.k WHERE p.kind = 'OIS') q
  JOIN ixs x ON x.xi = q.xi JOIN adjd oa ON oa.akey = x.ci * 1000000 + (q.s - DATE '2026-12-01') JOIN adjd ob ON ob.akey = x.ci * 1000000 + (q.e - DATE '2026-12-01')),
"""
GROWTH = """
-- the days whose rate is their own, by two running totals, their first and last days' own dates put right; without a lookback, by two discount factors
own AS (SELECT o.*, v.gkey AS vk, t.gkey AS tk, (o.e - o.s) / 360.0E0 AS tau, CASE WHEN o.lookback = 0 THEN ln(v.df / t.df)
      WHEN o.n = 1 THEN ln(1.0E0 + a.f * ((o.e - o.s) / 360.0E0))
      ELSE z.before + z.g - a.before + CASE WHEN o.s <> a.dv THEN ln(1.0E0 + a.f * ((a.dn - o.s) / 360.0E0)) - a.g ELSE 0.0E0 END
        + CASE WHEN o.lockout = 0 AND o.e <> z.dn THEN ln(1.0E0 + z.f * ((o.e - z.dv) / 360.0E0)) - z.g ELSE 0.0E0 END END AS g
  FROM ocp o JOIN overnight a ON a.okey = o.os JOIN overnight z ON z.okey = o.os + o.n - 1 - o.lockout
  JOIN bdays v0 ON v0.bk = o.o0 JOIN bdays vt ON vt.bk = o.o0 + o.n - o.lockout
  JOIN grid v ON v.gkey = o.pcid * 100000 + (v0.bt - DATE '2026-12-21') JOIN grid t ON t.gkey = o.pcid * 100000 + (vt.bt - DATE '2026-12-21')),
-- the lockout days repeat the last own day's rate
locked AS (SELECT o.trade, o.s, sum(ln(1.0E0 + z.f * ((CASE WHEN o.i = o.n - 1 THEN o.e ELSE d.dn END - d.dv) / 360.0E0))) AS g
  FROM (SELECT *, unnest(range(n - lockout, n)) AS i FROM ocp WHERE lockout > 0) o JOIN overnight d ON d.okey = o.os + o.i JOIN overnight z ON z.okey = o.os + o.n - 1 - o.lockout GROUP BY ALL),
"""
# the same with a row for every overnight day of every coupon
GROWTH_BY_DAY = """
own AS (SELECT o.*, (o.e - o.s) / 360.0E0 AS tau, CASE WHEN o.lookback = 0 THEN ln(v.df / t.df) ELSE 0.0E0 END AS g FROM ocp o JOIN bdays v0 ON v0.bk = o.o0 JOIN bdays vt ON vt.bk = o.o0 + o.n - o.lockout
  JOIN grid v ON v.gkey = o.pcid * 100000 + (v0.bt - DATE '2026-12-21') JOIN grid t ON t.gkey = o.pcid * 100000 + (vt.bt - DATE '2026-12-21')),
locked AS (SELECT o.trade, o.s, sum(ln(1.0E0 + z.f * ((CASE WHEN o.i = o.n - 1 THEN o.e ELSE d.dn END - CASE WHEN o.i = 0 THEN o.s ELSE d.dv END) / 360.0E0))) AS g
  FROM (SELECT *, unnest(range(CASE WHEN lookback = 0 THEN n - lockout ELSE 0 END, n)) AS i FROM ocp) o JOIN overnight d ON d.okey = o.os + o.i
  JOIN overnight z ON z.okey = o.os + least(o.i, o.n - 1 - o.lockout) GROUP BY ALL),
"""
OTHERS = """
fra AS (SELECT a.trade, a.notional * a.dir * (f - a.k) * tt / (1.0E0 + f * tt) * d.df AS pv, a.notional * a.dir * d.df * (1.0E0 + a.k * tt) / a.r AS kk, a.vk, a.mk, d.gkey AS dk
  FROM (SELECT f.*, v.gkey AS vk, m.gkey AS mk, v.df / m.df AS r, (j.a - f.fv) / 360.0E0 AS tt, (v.df / m.df - 1.0E0) / ((j.a - f.fv) / 360.0E0) AS f
    FROM fras f JOIN ixs x ON x.idx = f.fidx JOIN adjd j ON j.akey = (x.ci * 10 + x.bi) * 100000 + (f.fm - DATE '2026-12-01')
    JOIN grid v ON v.gkey = x.pcid * 100000 + (f.fv - DATE '2026-12-21') JOIN grid m ON m.gkey = x.pcid * 100000 + (j.a - DATE '2026-12-21')) a
  JOIN curves c ON c.curve = 'EUR_D' JOIN grid d ON d.gkey = c.cid * 100000 + (a.fv - DATE '2026-12-21')),
dep AS (SELECT p.trade, p.notional * (1.0E0 + p.k * ((p.de - p.ds) / 360.0E0)) * e.df AS ae, p.notional * s.df AS bs, s.gkey AS sk, e.gkey AS ek FROM deposits p JOIN curves c ON c.curve = CASE WHEN p.ccy = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
  JOIN grid s ON s.gkey = c.cid * 100000 + (p.ds - DATE '2026-12-21') JOIN grid e ON e.gkey = c.cid * 100000 + (p.de - DATE '2026-12-21'))"""
def npv(growth=GROWTH):
    return "WITH " + BOOK + FORWARDS + PAYS + OVERNIGHT + COUPONS + growth.strip() + OTHERS + """
SELECT trade, sum(pv) AS npv FROM (
  SELECT c.trade, c.nq * CASE WHEN c.kind = 'FIXED' THEN c.rate ELSE f.fwd + c.rate END AS pv FROM cpn c LEFT JOIN fwds f ON f.xi * 100000 + f.k = c.fk
  UNION ALL SELECT o.trade, o.nq * ((exp(o.g + coalesce(l.g, 0.0E0)) - 1.0E0) / o.tau + o.rate) FROM own o LEFT JOIN locked l USING (trade, s)
  UNION ALL SELECT trade, pv FROM fra UNION ALL SELECT trade, ae - bs FROM dep)
GROUP BY trade ORDER BY trade"""

# sens: what one unit of a day's rate moves, by curve segment (da, db: its two knots); fwds' by start day, overnight's by day
SENSITIVITIES = """,
fsens AS (SELECT fk, sg, sum(da) AS da, sum(db) AS db FROM (SELECT f.xi * 100000 + f.k AS fk, sg, -sa AS da, -sb AS db FROM fwds f JOIN grid ON gkey = vk
  UNION ALL SELECT f.xi * 100000 + f.k, sg, sa, sb FROM fwds f JOIN grid ON gkey = mk) GROUP BY fk, sg),
osens AS (SELECT okey, sg, sum(da) AS da, sum(db) AS db, any_value(u) AS u FROM (SELECT o.okey, o.u, sg, -sa AS da, -sb AS db FROM overnight o JOIN grid ON gkey = sk
  UNION ALL SELECT o.okey, o.u, sg, sa, sb FROM overnight o JOIN grid ON gkey = tk) GROUP BY okey, sg),
-- the overnight days' running totals within each segment, and the days each segment has
ototal AS (SELECT okey * 1000 + sg AS tkey, okey, okey // 100000 AS ox, sg, sum(u * da) OVER w AS ta, sum(u * db) OVER w AS tb, u * da AS ua, u * db AS ub, count(da) OVER w AS na, count(db) OVER w AS nb FROM osens WINDOW w AS (PARTITION BY okey // 100000, sg ORDER BY okey)),
ospan AS (SELECT ox, sg, min(okey) AS lo, max(okey) AS hi FROM ototal GROUP BY ox, sg),
ocf AS MATERIALIZED (SELECT o.*, o.nq * exp(o.g + coalesce(l.g, 0.0E0)) / o.tau AS mm FROM own o LEFT JOIN locked l USING (trade, s)),
ocs AS (SELECT trade, sg, -(nq * (mm / nq - 1.0E0 / tau + rate)) * sa AS a, -(nq * (mm / nq - 1.0E0 / tau + rate)) * sb AS b FROM ocf
  UNION ALL SELECT o.trade, g.sg, -o.mm * g.sa, -o.mm * g.sb FROM ocf o JOIN grid g ON g.gkey = o.vk WHERE o.lookback = 0
  UNION ALL SELECT o.trade, g.sg, o.mm * g.sa, o.mm * g.sb FROM ocf o JOIN grid g ON g.gkey = o.tk WHERE o.lookback = 0
  UNION ALL SELECT o.trade, o.sg, CASE WHEN z.na > a.na OR a.ua IS NOT NULL THEN o.mm * (z.ta - coalesce(a.ta, 0.0E0) + coalesce(a.ua, 0.0E0)) END,
      CASE WHEN z.nb > a.nb OR a.ub IS NOT NULL THEN o.mm * (z.tb - coalesce(a.tb, 0.0E0) + coalesce(a.ub, 0.0E0)) END
    FROM (SELECT f.trade, f.mm, s.sg, greatest(f.os, s.lo) AS first, least(f.os + f.n - 1 - f.lockout, s.hi) AS last
      FROM ocf f JOIN ospan s ON s.ox = f.os // 100000 WHERE f.lookback > 0 AND s.lo <= f.os + f.n - 1 - f.lockout AND s.hi >= f.os) o
    JOIN ototal a ON a.tkey = o.first * 1000 + o.sg JOIN ototal z ON z.tkey = o.last * 1000 + o.sg
  UNION ALL SELECT x.trade, s.sg, x.m * s.da, x.m * s.db   -- the lockout days, and first and last days with their own dates
    FROM (SELECT o.trade, o.mm * z.r * o.al / (1.0E0 + z.f * o.al) AS m, z.okey FROM (SELECT k.*, (CASE WHEN k.i = k.n - 1 THEN k.e ELSE d.dn END - d.dv) / 360.0E0 AS al
          FROM (SELECT *, unnest(range(n - lockout, n)) AS i FROM ocf WHERE lockout > 0) k JOIN overnight d ON d.okey = k.os + k.i) o JOIN overnight z ON z.okey = o.os + o.n - 1 - o.lockout
      UNION ALL SELECT o.trade, o.mm * (d.r * o.al / (1.0E0 + d.f * o.al) - d.u), d.okey
        FROM (SELECT f.trade, f.mm, d.okey, (CASE WHEN f.n = 1 AND f.lockout = 0 THEN f.e ELSE d.dn END - f.s) / 360.0E0 AS al FROM ocf f JOIN overnight d ON d.okey = f.os WHERE f.lookback > 0 AND d.dv <> f.s
          UNION ALL SELECT f.trade, f.mm, d.okey, (f.e - d.dv) / 360.0E0 FROM ocf f JOIN overnight d ON d.okey = f.os + f.n - 1 WHERE f.lookback > 0 AND f.lockout = 0 AND d.dn <> f.e AND (f.n > 1 OR d.dv = f.s)) o
        JOIN overnight d ON d.okey = o.okey) x
    JOIN osens s ON s.okey = x.okey)"""
def deltas():
    return "WITH " + BOOK + FORWARDS + PAYS + OVERNIGHT + COUPONS + GROWTH.strip() + OTHERS + SENSITIVITIES + """,
numbered AS (SELECT curve, pillar, cid, row_number() OVER (ORDER BY curve, pillar) AS kn FROM knots JOIN curves USING (curve)),   -- the knots in the answer's order
ends AS (SELECT s.sg, a.kn AS ka, b.kn AS kb FROM segs s JOIN numbered a ON a.cid = s.cid AND a.pillar = s.pa JOIN numbered b ON b.cid = s.cid AND b.pillar = s.pb),
others AS (SELECT o.trade, g.sg, o.m * g.sa AS a, o.m * g.sb AS b FROM (SELECT trade, vk AS gk, -kk AS m FROM fra UNION ALL SELECT trade, mk, kk FROM fra UNION ALL SELECT trade, dk, -pv FROM fra
    UNION ALL SELECT trade, ek, -ae FROM dep UNION ALL SELECT trade, sk, bs FROM dep) o JOIN grid g ON g.gkey = o.gk),
bysegment AS (SELECT trade, sg, sum(a) AS da, sum(b) AS db FROM (
  SELECT c.trade, c.sg, -pv * c.sa AS a, -pv * c.sb AS b FROM (SELECT c.*, c.nq * CASE WHEN c.kind = 'FIXED' THEN c.rate ELSE f.fwd + c.rate END AS pv FROM cpn c LEFT JOIN fwds f ON f.xi * 100000 + f.k = c.fk) c
  UNION ALL SELECT c.trade, s.sg, c.nq * f.r * s.da, c.nq * f.r * s.db FROM cpn c JOIN fwds f ON f.xi * 100000 + f.k = c.fk JOIN fsens s ON s.fk = c.fk WHERE c.kind = 'IBOR'
  UNION ALL SELECT * FROM ocs UNION ALL SELECT * FROM others) GROUP BY trade, sg)
SELECT trade, curve AS cv, pillar AS pl, delta FROM (SELECT trade, kn, sum(d) AS delta FROM (SELECT trade, ka AS kn, da AS d FROM bysegment JOIN ends USING (sg) WHERE da IS NOT NULL
  UNION ALL SELECT trade, kb, db FROM bysegment JOIN ends USING (sg) WHERE db IS NOT NULL) GROUP BY trade, kn) JOIN numbered USING (kn) ORDER BY trade, kn"""

def scenarios(B):
    """every trade under every scenario: the dates as in npv, once; the scenarios B to a row, as columns, so that a coupon
    looks its dates up once per B scenarios"""
    import rates
    def cs(f, sep=", "): return sep.join(f.replace("#", str(m)) for m in range(B))
    upto = lambda text, end: text[:text.index(end)]
    W = "((g.t - a) / (b - a))"
    return "WITH " + BOOK.replace(CURVES, "\n") + upto(FORWARDS, "fwds AS (") + upto(PAYS, "pays AS (") + upto(OVERNIGHT, "overnight AS (").rstrip() + """
sids AS (SELECT sid, CAST((row_number() OVER (ORDER BY sid) - 1) // {B} AS INTEGER) AS sb, CAST((row_number() OVER (ORDER BY sid) - 1) % {B} AS INTEGER) AS sl FROM (SELECT DISTINCT sid FROM scen)),
moved AS (SELECT k.curve, k.pillar, i.sb, any_value(k.kd - DATE '2026-12-21') / 365.0E0 AS t, """.format(B=B) + cs("any_value(k.z) + sum(CASE WHEN sl = # THEN s.dz END) AS z#") + """
  FROM knots k JOIN scen s ON s.scurve = k.curve AND s.spillar = k.pillar JOIN sids i USING (sid) GROUP BY k.curve, k.pillar, i.sb),
nodes AS (SELECT c.cid, c.interp, c.extrap, n.*, lag(t) OVER w AS t0, lead(t) OVER w AS tn, """ + cs("lag(z#) OVER w AS p#") + """
  FROM (SELECT * FROM moved UNION ALL SELECT curve, pillar, sb, 0.0E0, """ + cs("z#") + """ FROM moved WHERE pillar = '1W') n JOIN curves c USING (curve) WINDOW w AS (PARTITION BY c.cid, sb ORDER BY t)),
segs AS (SELECT cid, sb, interp, 'I' AS kind, t0 AS a, t AS b, """ + cs("p# AS za#, z# AS zb#, 0.0E0 AS sl#") + """ FROM nodes WHERE t0 IS NOT NULL
  UNION ALL SELECT cid, sb, interp, 'E', t, 1.0E6, """ + cs("z#, z#, CASE WHEN extrap = 'FLAT_ZERO' THEN z# WHEN interp = 'LINEAR_ZERO' THEN z# + t * ((z# - p#) / (t - t0)) ELSE (z# * t - p# * t0) / (t - t0) END") + """ FROM nodes WHERE tn IS NULL),
grid AS MATERIALIZED (SELECT (cid * 100000 + k) * 100 + sb AS gkey, """ + cs("exp(-(CASE WHEN kind = 'E' THEN za# * a + sl# * (g.t - a) WHEN interp = 'LINEAR_ZERO' THEN (za# + (zb# - za#) * " + W + ") * g.t ELSE za# * a + (zb# * b - za# * a) * " + W + " END)) AS d#") + """
  FROM (SELECT cid, k, k / 365.0E0 AS t FROM curves, range(0, 8600) r(k)) g JOIN segs USING (cid) WHERE g.t >= a AND g.t <= b AND (g.t > a OR a = 0.0E0)),
fwds AS (SELECT CAST(q.xi * 100000 + q.k AS BIGINT) * 100 + q.sb AS fk, """ + cs("(v.d# / m.d# - 1.0E0) / tau AS f#") + """ FROM (SELECT *, (mat - v) / 360.0E0 AS tau, unnest(range(0, (SELECT max(sb) + 1 FROM sids))) AS sb FROM fdates) q
  JOIN grid v ON v.gkey = (q.pcid * 100000 + (q.v - DATE '2026-12-21')) * 100 + q.sb JOIN grid m ON m.gkey = (q.pcid * 100000 + (q.mat - DATE '2026-12-21')) * 100 + q.sb),
pays AS (SELECT p.ri * 100000 + p.k AS pkey, p.sb, """ + cs("g.d#") + """ FROM (SELECT *, unnest(range(0, (SELECT max(sb) + 1 FROM sids))) AS sb FROM paydays) p JOIN grid g ON g.gkey = (p.cid * 100000 + (p.pay - DATE '2026-12-21')) * 100 + p.sb WHERE p.pay > DATE '2026-12-21'),
overnight AS (SELECT CAST((xi * 1000 + lb) * 100000 + n AS BIGINT) * 100 + sb AS okey, dv, dn, """ + cs("f#, g#, coalesce(sum(g#) OVER w, 0.0E0) AS h#") + """
  FROM (SELECT *, """ + cs("coalesce(ln(1.0E0 + f# * ((dn - dv) / 360.0E0)), 0.0E0) AS g#") + """ FROM (SELECT x.*, """ + cs("(p.d# / q.d# - 1.0E0) / x.be AS f#") + """ FROM (SELECT *, unnest(range(0, (SELECT max(sb) + 1 FROM sids))) AS sb FROM odays) x
    LEFT JOIN grid p ON p.gkey = x.sk * 100 + x.sb LEFT JOIN grid q ON q.gkey = x.tk * 100 + x.sb)) WINDOW w AS (PARTITION BY xi, lb, sb ORDER BY n ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING)),""" + PERIODS + """
cpn AS NOT MATERIALIZED (SELECT p.trade, p.kind, p.rate, p.dir * p.notional * """ + YEAR_FRACTION + """ AS n0, p.xi * 100000 + s.k AS fk, p.ri * 100000 + e.k AS pk, p.xi, p.lookback, p.lockout, e.a AS e, s.a AS s
  FROM per p JOIN adjm e ON e.mkey = p.e_k JOIN adjm s ON s.mkey = p.s_k),
ocp AS MATERIALIZED (SELECT q.*, ob.bn + 1 - ob.biz - oa.bn AS n, CAST((q.xi * 1000 + q.lookback) * 100000 + oa.bn AS BIGINT) AS os, x.ci * 100000 + oa.bn AS o0, x.pcid
  FROM (SELECT * FROM cpn WHERE kind = 'OIS') q JOIN ixs x ON x.xi = q.xi JOIN adjd oa ON oa.akey = x.ci * 1000000 + (q.s - DATE '2026-12-01') JOIN adjd ob ON ob.akey = x.ci * 1000000 + (q.e - DATE '2026-12-01')),
own AS (SELECT o.*, """ + cs("""CASE WHEN o.lookback = 0 THEN ln(v.d# / t.d#) WHEN o.n = 1 THEN ln(1.0E0 + a.f# * ((o.e - o.s) / 360.0E0))
      ELSE z.h# + z.g# - a.h# + CASE WHEN o.s <> a.dv THEN ln(1.0E0 + a.f# * ((a.dn - o.s) / 360.0E0)) - a.g# ELSE 0.0E0 END
        + CASE WHEN o.lockout = 0 AND o.e <> z.dn THEN ln(1.0E0 + z.f# * ((o.e - z.dv) / 360.0E0)) - z.g# ELSE 0.0E0 END END AS g#""") + """
  FROM (SELECT *, unnest(range(0, (SELECT max(sb) + 1 FROM sids))) AS sb FROM ocp) o JOIN overnight a ON a.okey = o.os * 100 + o.sb JOIN overnight z ON z.okey = (o.os + o.n - 1 - o.lockout) * 100 + o.sb
  JOIN bdays v0 ON v0.bk = o.o0 JOIN bdays vt ON vt.bk = o.o0 + o.n - o.lockout
  JOIN grid v ON v.gkey = (o.pcid * 100000 + (v0.bt - DATE '2026-12-21')) * 100 + o.sb JOIN grid t ON t.gkey = (o.pcid * 100000 + (vt.bt - DATE '2026-12-21')) * 100 + o.sb),
locked AS (SELECT o.trade, o.s, o.sb, """ + cs("sum(ln(1.0E0 + z.f# * ((CASE WHEN o.i = o.n - 1 THEN o.e ELSE d.dn END - d.dv) / 360.0E0))) AS l#") + """
  FROM (SELECT *, unnest(range(0, (SELECT max(sb) + 1 FROM sids))) AS sb FROM (SELECT *, unnest(range(n - lockout, n)) AS i FROM ocp WHERE lockout > 0)) o JOIN overnight d ON d.okey = (o.os + o.i) * 100 + o.sb JOIN overnight z ON z.okey = (o.os + o.n - 1 - o.lockout) * 100 + o.sb GROUP BY ALL),
fra AS (SELECT q.trade, q.sb, """ + cs("q.notional * q.dir * ((v.d# / m.d# - 1.0E0) / tt - q.k) * tt / (v.d# / m.d#) * d.d# AS v#") + """
  FROM (SELECT f.*, j.a AS mat, x.pcid, (j.a - f.fv) / 360.0E0 AS tt, unnest(range(0, (SELECT max(sb) + 1 FROM sids))) AS sb FROM fras f JOIN ixs x ON x.idx = f.fidx JOIN adjd j ON j.akey = (x.ci * 10 + x.bi) * 100000 + (f.fm - DATE '2026-12-01')) q JOIN curves c ON c.curve = 'EUR_D'
  JOIN grid v ON v.gkey = (q.pcid * 100000 + (q.fv - DATE '2026-12-21')) * 100 + q.sb JOIN grid m ON m.gkey = (q.pcid * 100000 + (q.mat - DATE '2026-12-21')) * 100 + q.sb
  JOIN grid d ON d.gkey = (c.cid * 100000 + (q.fv - DATE '2026-12-21')) * 100 + q.sb),
dep AS (SELECT p.trade, p.sb, """ + cs("p.notional * (1.0E0 + p.k * ((p.de - p.ds) / 360.0E0)) * e.d# - p.notional * s.d# AS v#") + """ FROM (SELECT *, unnest(range(0, (SELECT max(sb) + 1 FROM sids))) AS sb FROM deposits) p JOIN curves c ON c.curve = CASE WHEN p.ccy = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
  JOIN grid s ON s.gkey = (c.cid * 100000 + (p.ds - DATE '2026-12-21')) * 100 + p.sb JOIN grid e ON e.gkey = (c.cid * 100000 + (p.de - DATE '2026-12-21')) * 100 + p.sb),
valued AS (SELECT trade, sb, """ + cs("sum(v#) AS v#") + """ FROM (
  SELECT c.trade, y.sb, """ + cs("c.n0 * c.rate * y.d# AS v#") + """ FROM cpn c JOIN pays y ON y.pkey = c.pk WHERE c.kind = 'FIXED'
  UNION ALL SELECT c.trade, y.sb, """ + cs("c.n0 * y.d# * (f.f# + c.rate)") + """ FROM cpn c JOIN pays y ON y.pkey = c.pk JOIN fwds f ON f.fk = c.fk * 100 + y.sb WHERE c.kind = 'IBOR'
  UNION ALL SELECT o.trade, o.sb, """ + cs("o.n0 * y.d# * ((exp(o.g# + coalesce(l.l#, 0.0E0)) - 1.0E0) / ((o.e - o.s) / 360.0E0) + o.rate)") + """ FROM own o JOIN pays y ON y.pkey = o.pk AND y.sb = o.sb LEFT JOIN locked l ON l.trade = o.trade AND l.s = o.s AND l.sb = o.sb
  UNION ALL SELECT * FROM fra UNION ALL SELECT * FROM dep) GROUP BY trade, sb)
SELECT sid, trade, npv FROM (SELECT sb, trade, unnest(range(0, """ + str(B) + """)) AS sl, unnest([""" + cs("v#") + """]) AS npv FROM valued) JOIN sids USING (sb, sl) ORDER BY sid, trade"""

def lite(name=""):
    return open(os.path.join(DATA, "swaps%s_duckdb.sql" % name)).read()

def for_deltas(c):   # swaps' twin: bench.py compares the versions that name the same tables
    swaps(c)
def slice_of_8(c):
    swaps(c, shards=8)
def whole(c):
    swaps(c)
def mixed(c):
    mixed_swaps(c)
def mixed_for_deltas(c):
    mixed_swaps(c)
def mixed_slice(c):
    mixed_swaps(c, 12000)
VERSIONS = {"by_day": (swaps, lambda: npv(GROWTH_BY_DAY)), "whole_better": (whole, lambda: better("scenarios")),
    "lite_tables": (swaps, lambda: ranges_as_tables(lite())), "better_tables": (swaps, lambda: ranges_as_tables(better("swaps"))),
    "deltas_lite_tables": (for_deltas, lambda: ranges_as_tables(lite("_deltas"))), "deltas_better_tables": (for_deltas, lambda: ranges_as_tables(better("deltas")))}
for book, name in ((swaps, ""), (mixed, "mixed_")):
    VERSIONS.update({name + "lite": (book, lite), name + "better": (book, lambda: better("swaps")), name + "hand": (book, npv)})
for book, name in ((for_deltas, ""), (mixed_for_deltas, "mixed_")):
    VERSIONS.update({name + "deltas_lite": (book, lambda: lite("_deltas")), name + "deltas_better": (book, lambda: better("deltas")), name + "deltas_hand": (book, deltas)})
for book, name in ((slice_of_8, ""), (mixed_slice, "mixed_")):
    VERSIONS.update({name + "scenarios_lite": (book, lambda: lite("_scenarios")), name + "scenarios_better": (book, lambda: better("scenarios"))})
    for B in (1, 10, 15, 30, 45): VERSIONS[name + "scenarios_%d" % B] = (book, lambda B=B: scenarios(B))
for B in (10, 15, 30): VERSIONS["whole_%d" % B] = (whole, lambda B=B: scenarios(B))
