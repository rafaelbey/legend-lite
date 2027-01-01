"""The swaps by running totals along the roll. Legs with the same terms, rolling on the same day of the month, share
their coupons: so each distinct roll is priced once, coupon by coupon, per unit of notional, with a running total, and a
leg is the difference of two totals, plus its first period where that is a stub. For legs with one notional and one rate.
VERSIONS: name to (tables, SQL)."""
from common import mixed_swaps, swaps
from rates import CALENDARS, CURVES, FORWARDS, INDICES, LEGS, MONTHS, OVERNIGHT, PAYS, YEAR_FRACTION
from swaps import OTHERS, lite, npv as by_coupon

# mk: the key (calendar and convention, month, day of the month) of a leg's last regular date; ms: its period in keys
BOOK = CALENDARS.strip() + CURVES + MONTHS + INDICES + LEGS.replace("{COLUMNS}", "l.dir, l.rate, l.lookback, l.lockout, t.a AS last,").replace("{JOINS}", "")
ROLLS = """
terms AS (SELECT *, CAST(row_number() OVER () AS INTEGER) AS gi FROM (SELECT DISTINCT kind, dc, ri, xi, lookback, lockout, ms, mk // 12800 AS cb FROM lg)),
-- a leg still paying: its roll (terms, day of the month, month within the period) and the period keys at its two ends
leg AS MATERIALIZED (SELECT l.trade, l.dir * l.notional AS nd, l.rate, l.ek, l.sk, l.mk, l.ms, l.np, l.mk - (l.np - 1) * l.ms AS bk, l.whole, (t.gi * 32 + l.mk % 32) * 100 + (l.mk // 32) % (l.ms // 32) AS roll, t.gi
  FROM lg l JOIN terms t ON t.kind = l.kind AND t.dc = l.dc AND t.ri = l.ri AND t.xi = l.xi AND t.lookback = l.lookback AND t.lockout = l.lockout AND t.ms = l.ms AND t.cb = l.mk // 12800
  JOIN pays y ON y.pkey = l.ri * 100000 + (l.last - DATE '2026-12-01')),
rolls AS (SELECT roll, any_value(gi) AS gi, any_value(ms) AS ms, max(mk) AS hi, min(bk) AS lo FROM leg GROUP BY roll),
-- the periods to price: each roll's, from its latest back; a leg's first, where that is not a regular one; and its last,
-- where that ends on its own date
periods AS MATERIALIZED (SELECT *, row_number() OVER () AS id FROM (
  SELECT roll, gi, hi - n * ms AS e_k, hi - (n + 1) * ms AS s_k, n, NULL AS trade, NULL AS nd, NULL AS rate FROM (SELECT *, CAST(unnest(range(0, (hi - lo) // ms + 2)) AS INTEGER) AS n FROM rolls)   -- and one past the earliest
  UNION ALL SELECT NULL, gi, CASE WHEN np = 1 THEN ek ELSE bk END, sk, NULL, trade, nd, rate FROM leg WHERE NOT whole
  UNION ALL SELECT NULL, gi, ek, mk - ms, NULL, trade, nd, rate FROM leg WHERE (np > 1 OR whole) AND ek <> mk
  UNION ALL SELECT NULL, gi, mk, mk - ms, NULL, trade, -nd, rate FROM leg WHERE (np > 1 OR whole) AND ek <> mk)),
"""
PRICED = """dated AS NOT MATERIALIZED (SELECT p.id, t.kind, t.xi, t.lookback, t.lockout, """ + YEAR_FRACTION.replace("p.dc", "t.dc") + """ * y.df AS ann, e.a AS e, s.a AS s, s.k AS sday
  FROM periods p JOIN terms t USING (gi) JOIN adjm e ON e.mkey = p.e_k JOIN adjm s ON s.mkey = p.s_k JOIN pays y ON y.pkey = t.ri * 100000 + e.k),
ocp AS MATERIALIZED (SELECT q.*, ob.bn + 1 - ob.biz - oa.bn AS n, CAST((q.xi * 1000 + q.lookback) * 100000 + oa.bn AS BIGINT) AS os, x.ci * 100000 + oa.bn AS o0, x.pcid
  FROM dated q JOIN ixs x ON x.xi = q.xi JOIN adjd oa ON oa.akey = x.ci * 1000000 + (q.s - DATE '2026-12-01') JOIN adjd ob ON ob.akey = x.ci * 1000000 + (q.e - DATE '2026-12-01') WHERE q.kind = 'OIS'),
own AS (SELECT o.id, o.ann, (o.e - o.s) / 360.0E0 AS tau, CASE WHEN o.lookback = 0 THEN ln(v.df / t.df)
      WHEN o.n = 1 THEN ln(1.0E0 + a.f * ((o.e - o.s) / 360.0E0))
      ELSE z.before + z.g - a.before + CASE WHEN o.s <> a.dv THEN ln(1.0E0 + a.f * ((a.dn - o.s) / 360.0E0)) - a.g ELSE 0.0E0 END
        + CASE WHEN o.lockout = 0 AND o.e <> z.dn THEN ln(1.0E0 + z.f * ((o.e - z.dv) / 360.0E0)) - z.g ELSE 0.0E0 END END AS g
  FROM ocp o JOIN overnight a ON a.okey = o.os JOIN overnight z ON z.okey = o.os + o.n - 1 - o.lockout
  JOIN bdays v0 ON v0.bk = o.o0 JOIN bdays vt ON vt.bk = o.o0 + o.n - o.lockout
  JOIN grid v ON v.gkey = o.pcid * 100000 + (v0.bt - DATE '2026-12-21') JOIN grid t ON t.gkey = o.pcid * 100000 + (vt.bt - DATE '2026-12-21')),
locked AS (SELECT o.id, sum(ln(1.0E0 + z.f * ((CASE WHEN o.i = o.n - 1 THEN o.e ELSE d.dn END - d.dv) / 360.0E0))) AS g
  FROM (SELECT *, unnest(range(n - lockout, n)) AS i FROM ocp WHERE lockout > 0) o JOIN overnight d ON d.okey = o.os + o.i JOIN overnight z ON z.okey = o.os + o.n - 1 - o.lockout GROUP BY o.id),
-- each period per unit of notional: ann, times a fixed rate; flt, what the index pays
priced AS (SELECT d.id, d.ann, d.ann * coalesce(f.fwd, 0.0E0) AS flt FROM dated d LEFT JOIN fwds f ON f.xi * 100000 + f.k = d.xi * 100000 + d.sday WHERE d.kind <> 'OIS'
  UNION ALL SELECT o.id, o.ann, o.ann * ((exp(o.g + coalesce(l.g, 0.0E0)) - 1.0E0) / o.tau) FROM own o LEFT JOIN locked l USING (id)),
-- each roll's totals over the periods later than each
totals AS (SELECT CAST(p.roll AS BIGINT) * 1000 + p.n AS tkey, coalesce(sum(v.ann) OVER w, 0.0E0) AS ann, coalesce(sum(v.flt) OVER w, 0.0E0) AS flt FROM (SELECT * FROM periods WHERE roll IS NOT NULL) p LEFT JOIN priced v USING (id)
  WINDOW w AS (PARTITION BY p.roll ORDER BY p.n ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING))"""
def npv():
    return "WITH " + BOOK + FORWARDS + PAYS + OVERNIGHT.strip() + ROLLS + PRICED + "," + OTHERS + """
SELECT trade, sum(pv) AS npv FROM (
  SELECT l.trade, l.nd * (l.rate * (b.ann - a.ann) + b.flt - a.flt) AS pv FROM (SELECT l.*, CAST(l.roll AS BIGINT) * 1000 + (r.hi - l.mk) // l.ms AS tkey FROM leg l JOIN rolls r USING (roll)) l
    JOIN totals a ON a.tkey = l.tkey JOIN totals b ON b.tkey = l.tkey + l.np - CASE WHEN l.whole THEN 0 ELSE 1 END
  UNION ALL SELECT p.trade, p.nd * (p.rate * v.ann + v.flt) FROM periods p JOIN priced v USING (id) WHERE p.trade IS NOT NULL
  UNION ALL SELECT trade, pv FROM fra UNION ALL SELECT trade, ae - bs FROM dep)
GROUP BY trade ORDER BY trade"""

VERSIONS = {"lite": (swaps, lite), "hand": (swaps, by_coupon), "roll": (swaps, npv), "mixed_hand": (mixed_swaps, by_coupon), "mixed_roll": (mixed_swaps, npv)}
