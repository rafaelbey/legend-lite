"""The steps the options and the swaps share, written by hand: calendars, curves, schedules, index and payment dates.
Each constant is a run of WITH steps over the spike's tables. Day numbers k count from 2026-12-01."""
# adjd: one row per calendar (ci), convention (bi: 0 F, 1 P, 2 MF) and day: the business day a it moves to
CALENDARS = """
days AS (SELECT c.cal, c.ci, k, DATE '2026-12-01' + CAST(k AS INTEGER) AS d
  FROM cals c, range(0, 9000) r(k)),
marked AS (SELECT ci, k, d, year(d) * 12 + month(d) AS ym, CASE WHEN isodow(d) <= 5 AND hd IS NULL THEN d END AS bd
  FROM days LEFT JOIN holiday ON hcal = cal AND hd = d),
adj AS (SELECT ci, k, d, ym, CASE WHEN bd IS NOT NULL THEN 1 ELSE 0 END AS biz,
    CAST(count(bd) OVER upto AS INTEGER) AS bn,
    max(bd) OVER upto AS pre,
    min(bd) OVER (PARTITION BY ci ORDER BY k ROWS BETWEEN CURRENT ROW AND UNBOUNDED FOLLOWING) AS fol,
    max(bd) OVER (PARTITION BY ci, ym) AS eomb
  FROM marked WINDOW upto AS (PARTITION BY ci ORDER BY k)),
bdays AS (SELECT ci * 100000 + bn AS bk, d AS bt FROM adj WHERE biz = 1),
conv AS (SELECT bdc, bi FROM (VALUES ('F', 0), ('P', 1), ('MF', 2)) v(bdc, bi)),
adjd AS (SELECT (ci * 10 + bi) * 100000 + k AS akey, ci, bi, k, d,
    CASE bi WHEN 0 THEN fol WHEN 1 THEN pre ELSE CASE WHEN month(fol) = month(d) THEN fol ELSE pre END END AS a,
    bn, biz, eomb, CASE WHEN d >= eomb THEN 1 ELSE 0 END AS beom, ym
  FROM adj, conv WHERE fol IS NOT NULL AND pre IS NOT NULL),
"""
# grid: each curve's discount factor for every day, and the derivative of -log of it by the zero rates of its segment's
# (sg) two knots, sa and sb; null where there is none
CURVES = """
nodes AS (SELECT c.cid, c.interp, c.extrap, n.t, n.z, n.z * n.t AS y, n.pillar, row_number() OVER w AS r, lag(n.pillar) OVER w AS p0,
    lag(n.t) OVER w AS t0, lag(n.z) OVER w AS z0, lag(n.z * n.t) OVER w AS y0, lead(n.t) OVER w AS tn
  FROM (SELECT curve, pillar, (kd - DATE '2026-12-21') / 365.0E0 AS t, z FROM knots
        UNION ALL SELECT curve, pillar, 0.0E0, z FROM knots WHERE pillar = '1W') n
  JOIN curves c USING (curve) WINDOW w AS (PARTITION BY c.cid ORDER BY n.t)),
segs AS (SELECT cid, cid * 100 + r AS sg, p0 AS pa, pillar AS pb, extrap, NULL AS ta, interp, 'I' AS kind, t0 AS a, t AS b, z0 AS za, z AS zb, y0 AS ya, y AS yb, 0.0E0 AS sl
  FROM nodes WHERE t0 IS NOT NULL
  UNION ALL SELECT cid, cid * 100 + r + 1, p0, pillar, extrap, t0, interp, 'E', t, 1.0E6, z, z, y, y, CASE WHEN extrap = 'FLAT_ZERO' THEN z
      WHEN interp = 'LINEAR_ZERO' THEN z + t * ((z - z0) / (t - t0)) ELSE (y - y0) / (t - t0) END
  FROM nodes WHERE tn IS NULL),
grid AS (SELECT cid * 100000 + k AS gkey, cid, k, exp(-(CASE WHEN kind = 'E' THEN ya + sl * (g.t - a)
      WHEN interp = 'LINEAR_ZERO' THEN (za + (zb - za) * ((g.t - a) / (b - a))) * g.t
      ELSE ya + (yb - ya) * ((g.t - a) / (b - a)) END)) AS df, sg,
    nullif(CASE WHEN kind = 'I' THEN CASE WHEN interp = 'LINEAR_ZERO' THEN (1.0E0 - (g.t - a) / (b - a)) * g.t ELSE a * (1.0E0 - (g.t - a) / (b - a)) END
      WHEN extrap = 'FLAT_ZERO' THEN 0.0E0 WHEN interp = 'LINEAR_ZERO' THEN -((g.t - a) * (a / (a - ta))) ELSE -((g.t - a) * (ta / (a - ta))) END, 0.0E0) AS sa,
    nullif(CASE WHEN kind = 'I' THEN CASE WHEN interp = 'LINEAR_ZERO' THEN (g.t - a) / (b - a) * g.t ELSE b * ((g.t - a) / (b - a)) END
      WHEN extrap = 'FLAT_ZERO' THEN g.t WHEN interp = 'LINEAR_ZERO' THEN a + (g.t - a) * (1.0E0 + a / (a - ta)) ELSE a + (g.t - a) * (a / (a - ta)) END, 0.0E0) AS sb
  FROM (SELECT cid, k, k / 365.0E0 AS t FROM curves, range(0, 8600) r(k)) g JOIN segs USING (cid)
  WHERE g.t >= a AND g.t <= b AND (g.t > a OR a = 0.0E0)),
"""
# adjm: adjd by month and day of the month (a day past the month's end is its last day), so that stepping back k months
# is a subtraction of whole numbers
MONTHS = """
adjm AS (SELECT (ci * 10 + bi) * 12800 + (ym - 24300) * 32 + dd AS mkey, a, a - DATE '2026-12-01' AS k
  FROM adjd, LATERAL (SELECT unnest(CASE WHEN d = last_day(d) THEN range(day(d), 32) ELSE [day(d)] END)) u(dd)),
"""
INDICES = """
ixs AS (SELECT i.idx, i.tenor, i.fixdays, i.ieom, c.ci, v.bi, p.cid AS pcid, CAST(row_number() OVER (ORDER BY i.idx) AS INTEGER) AS xi
  FROM indices i JOIN cals c ON c.cal = i.icl JOIN conv v ON v.bdc = i.ibdc JOIN curves p ON p.curve = i.pcurve),
"""
# fwds: one row per index and start day: its fixing date and its forward
FORWARDS = """
fdates AS (SELECT s.xi, s.k, s.v, s.fixd, s.pcid, CASE WHEN s.ieom = 1 AND j.beom = 1 THEN m.eomb ELSE m.a END AS mat
    FROM (SELECT x.xi, x.ci, x.bi, x.ieom, x.pcid, a.k, a.a AS v, CAST(a.a + to_months(x.tenor) AS DATE) AS v3, b.bt AS fixd
      FROM ixs x JOIN adjd a ON a.ci = x.ci AND a.bi = 0 AND a.k < 8600 AND x.tenor > 0
      JOIN bdays b ON b.bk = a.ci * 100000 + a.bn - x.fixdays + 1 - a.biz) s
    JOIN adjd j ON j.akey = s.ci * 1000000 + (s.v - DATE '2026-12-01')
    JOIN adjd m ON m.akey = (s.ci * 10 + s.bi) * 100000 + (s.v3 - DATE '2026-12-01')),
fwds AS (SELECT q.xi, q.k, q.fixd, (v.df / m.df - 1.0E0) / ((q.mat - q.v) / 360.0E0) AS fwd,
    v.df / m.df / ((q.mat - q.v) / 360.0E0) AS r, v.gkey AS vk, m.gkey AS mk
  FROM fdates q
  JOIN grid v ON v.gkey = q.pcid * 100000 + (q.v - DATE '2026-12-21')
  JOIN grid m ON m.gkey = q.pcid * 100000 + (q.mat - DATE '2026-12-21')),
"""
# lg: one row per leg with its number of periods, found from its two dates, and what its periods' lookups need; whole: its
# first period is a regular one
def month_day(d):
    return "(year(%s) * 12 + month(%s) - 24300) * 32 + day(%s)" % (d, d, d)
LEGS = """
rules AS (SELECT *, CAST(row_number() OVER () AS INTEGER) AS ri FROM (SELECT DISTINCT l.paycal, l.bdc, l.paylag, l.ccy FROM legs l)),
legs1 AS (SELECT l.*, r.ri, (c.ci * 10 + v.bi) * 100000 AS cb,
    (c.ci * 10 + v.bi) * 12800 AS mb, ((year(l.end_d) - year(l.start_d)) * 12 + month(l.end_d) - month(l.start_d)) // l.months AS k0,
    l.end_d = last_day(l.end_d) AS ceom
  FROM legs l JOIN cals c ON c.cal = l.cal JOIN conv v ON v.bdc = l.bdc
  JOIN rules r ON r.paycal = l.paycal AND r.bdc = l.bdc AND r.paylag = l.paylag AND r.ccy = l.ccy),
legs2 AS (SELECT *, CASE WHEN eom = 1 AND ceom THEN last_day(CAST(end_d - to_months(k0 * months) AS DATE)) ELSE CAST(end_d - to_months(k0 * months) AS DATE) END AS rk FROM legs1),
legs3 AS (SELECT *, k0 - CASE WHEN rk < start_d THEN 1 ELSE 0 END AS km FROM legs2),
legs4 AS (SELECT *, CASE WHEN eom = 1 AND ceom THEN last_day(CAST(end_d - to_months(km * months) AS DATE)) ELSE CAST(end_d - to_months(km * months) AS DATE) END AS rm FROM legs3),
lg AS (SELECT l.trade, l.kind, {COLUMNS} l.notional, l.dc, l.ri, coalesce(x.xi, 0) AS xi, l.months * 32 AS ms,
    l.mb + (year(l.end_d) * 12 + month(l.end_d) - 24300) * 32 + CASE WHEN l.eom = 1 AND (l.ceom OR t.beom = 1) THEN 31 ELSE day(l.end_d) END AS mk,
    l.mb + """ + month_day("l.end_d") + """ AS ek, l.mb + """ + month_day("l.start_d") + """ AS sk,
    CASE WHEN l.km = 0 THEN 1 ELSE l.km + CASE WHEN r.a <> s.a THEN 1 ELSE 0 END END AS np, l.km > 0 AND r.a = s.a AND NOT (l.eom = 1 AND t.beom = 1 AND NOT l.ceom) AS whole
  FROM legs4 l JOIN adjd s ON s.akey = l.cb + (l.start_d - DATE '2026-12-01')
  JOIN adjd t ON t.akey = l.cb + (l.end_d - DATE '2026-12-01')
  JOIN adjd r ON r.akey = l.cb + (l.rm - DATE '2026-12-01')
  LEFT JOIN ixs x ON x.idx = l.idx {JOINS}),
"""
# pays: the discount factor on the payment date of a period ending on day k, one row per payment rule and day
PAYS = """
paydays AS (SELECT r.ri, a.k, u.cid, CASE WHEN r.paylag = 0 THEN a.a ELSE b.bt END AS pay
    FROM rules r JOIN cals c ON c.cal = r.paycal JOIN conv v ON v.bdc = r.bdc
    JOIN curves u ON u.curve = CASE WHEN r.ccy = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
    JOIN adjd a ON a.ci = c.ci AND a.bi = v.bi JOIN bdays b ON b.bk = a.ci * 100000 + a.bn + r.paylag),
pays AS (SELECT p.ri * 100000 + p.k AS pkey, g.df, g.sg, g.sa, g.sb FROM paydays p
  JOIN grid g ON g.gkey = p.cid * 100000 + (p.pay - DATE '2026-12-21') WHERE p.pay > DATE '2026-12-21'),
"""
# per: one row per period, with its two dates' keys; e and s, its end and start, then join on them. The range is written as
# a table: from a list unnested in the SELECT, DuckDB takes the 3 million periods for 10 thousand
PERIODS = """
per AS NOT MATERIALIZED (SELECT * EXCLUDE (ek, sk, mk, ms, np, j), CASE WHEN j = 0 THEN ek ELSE mk - j * ms END AS e_k,
    CASE WHEN j = np - 1 THEN sk ELSE mk - (j + 1) * ms END AS s_k
  FROM (SELECT lg.*, CAST(r.j AS INTEGER) AS j FROM lg CROSS JOIN range(0, lg.np) AS r(j))),
"""
YEAR_FRACTION = """CASE WHEN p.dc = 'ACT_360' THEN (e.a - s.a) / 360.0E0 WHEN p.dc = 'ACT_365F' THEN (e.a - s.a) / 365.0E0
      WHEN p.dc = '30_360' THEN (360 * (year(e.a) - year(s.a)) + 30 * (month(e.a) - month(s.a)) + CASE WHEN day(e.a) = 31 AND day(s.a) >= 30 THEN 30 ELSE day(e.a) END - least(day(s.a), 30)) / 360.0E0
      WHEN p.dc = '30E_360' THEN (360 * (year(e.a) - year(s.a)) + 30 * (month(e.a) - month(s.a)) + least(day(e.a), 30) - least(day(s.a), 30)) / 360.0E0
      ELSE year(e.a) - year(s.a) - 1 + (make_date(year(s.a) + 1, 1, 1) - s.a) / CAST(make_date(year(s.a) + 1, 1, 1) - make_date(year(s.a), 1, 1) AS DOUBLE)
        + (e.a - make_date(year(e.a), 1, 1)) / CAST(make_date(year(e.a) + 1, 1, 1) - make_date(year(e.a), 1, 1) AS DOUBLE) END"""
# overnight: one row per overnight index, lookback and business day: that day's rate, its dates, its log growth, and the
# growth of every day before it
OVERNIGHT = """
odays AS (SELECT x.xi, x.lb, b.bk - x.ci * 100000 AS n, b.bt AS dv, d.bt AS dn, (t.bt - s.bt) / 360.0E0 AS be,
    x.pcid * 100000 + (s.bt - DATE '2026-12-21') AS sk, x.pcid * 100000 + (t.bt - DATE '2026-12-21') AS tk
    FROM (SELECT DISTINCT i.xi, i.ci, i.pcid, l.lookback AS lb FROM legs l JOIN ixs i ON i.idx = l.idx WHERE l.kind = 'OIS') x
    JOIN bdays b ON b.bk // 100000 = x.ci JOIN bdays d ON d.bk = b.bk + 1 LEFT JOIN bdays s ON s.bk = b.bk - x.lb LEFT JOIN bdays t ON t.bk = b.bk - x.lb + 1),
overnight AS (SELECT CAST((xi * 1000 + lb) * 100000 + n AS BIGINT) AS okey, dv, dn, f, r, sk, tk, r * ((dn - dv) / 360.0E0) / (1.0E0 + f * ((dn - dv) / 360.0E0)) AS u, g, coalesce(sum(g) OVER (PARTITION BY xi, lb ORDER BY n ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING), 0.0E0) AS before
  FROM (SELECT *, coalesce(ln(1.0E0 + f * ((dn - dv) / 360.0E0)), 0.0E0) AS g FROM (SELECT x.*, (p.df / q.df - 1.0E0) / x.be AS f, p.df / q.df / x.be AS r
    FROM odays x LEFT JOIN grid p ON p.gkey = x.sk LEFT JOIN grid q ON q.gkey = x.tk))),
"""
