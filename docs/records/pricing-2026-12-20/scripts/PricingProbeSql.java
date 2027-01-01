package com.legend.integration;

/** RECORD (2026-12-20, docs/records/pricing-2026-12-20): the hand-written SQL beside PricingProbeTest, generated
 *  from the prototypes in this folder (linear.py, bootstrap.py) for 10,000 swaps and 1,000 curves. Built by no
 *  target. */
final class PricingProbeSql {
    static final String LIN_SETUP = """
CREATE OR REPLACE TABLE tenor AS SELECT * FROM (VALUES (0, 0), (1, 1), (2, 2), (3, 3), (4, 4), (5, 5), (6, 6), (7, 7), (8, 8), (9, 9), (10, 10), (11, 12), (12, 15), (13, 20), (14, 25), (15, 30)) v(k, tenor);
CREATE OR REPLACE TABLE knot AS
  SELECT c.curve, t.k, (CAST(DATE '2025-01-15' + to_years(CAST(t.tenor AS INTEGER)) AS DATE) - DATE '2025-01-15') / 365.0 AS t,
         CAST(NULL AS DOUBLE) AS y
  FROM tenor t CROSS JOIN (VALUES ('OIS'), ('TERM')) c(curve);
UPDATE knot SET y = (0.03 + 0.01 * (1 - exp(-t / 5.0))) * t + CASE WHEN curve = 'TERM' THEN 0.0015 * t ELSE 0.0 END;
CREATE OR REPLACE TABLE trades AS
  SELECT CAST(i AS INTEGER) AS trade_id,
         CAST(DATE '2025-02-01' + to_months(CAST(hash(i, 1) % 12 AS INTEGER)) + to_days(CAST(hash(i, 2) % 28 AS INTEGER)) AS DATE) AS start_d,
         CAST(1 + hash(i, 3) % 25 AS INTEGER) AS tenor_y,
         1e6 * CAST(1 + hash(i, 4) % 100 AS DOUBLE) AS notional,
         0.03 + CAST(hash(i, 5) % 200 AS DOUBLE) / 1e4 AS k_fixed,
         CASE WHEN hash(i, 6) % 2 = 0 THEN 1.0 ELSE -1.0 END AS dir
  FROM range(0, 10000) r(i);
-- the cashflows, generated from the terms (no calendar here: dates unadjusted, as QuantLib's NullCalendar)
CREATE OR REPLACE TABLE cf AS
  WITH f AS (SELECT trade_id, start_d, notional, k_fixed, dir, unnest(range(1, tenor_y + 1)) AS n FROM trades),
       l AS (SELECT trade_id, start_d, notional, dir, unnest(range(1, 4 * tenor_y + 1)) AS n FROM trades)
  SELECT trade_id, 'FIX' AS kind, CAST(start_d + to_months(CAST(12 * (n - 1) AS INTEGER)) AS DATE) AS s,
         CAST(start_d + to_months(CAST(12 * n AS INTEGER)) AS DATE) AS e, -dir * notional * k_fixed AS coef FROM f
  UNION ALL
  SELECT trade_id, 'FLT', CAST(start_d + to_months(CAST(3 * (n - 1) AS INTEGER)) AS DATE),
         CAST(start_d + to_months(CAST(3 * n AS INTEGER)) AS DATE), dir * notional FROM l;
""";
    static final String LIN_STATIC = """
CREATE OR REPLACE TABLE need AS
  SELECT DISTINCT 'OIS' AS curve, e AS d FROM cf
  UNION SELECT DISTINCT 'TERM', s FROM cf WHERE kind = 'FLT'
  UNION SELECT DISTINCT 'TERM', e FROM cf WHERE kind = 'FLT';
CREATE OR REPLACE TABLE wt AS
  WITH seg AS (SELECT curve, k, lag(t) OVER (PARTITION BY curve ORDER BY k) AS t0, t AS t1 FROM knot)
  SELECT n.curve, n.d, s.k, (((n.d - DATE '2025-01-15') / 365.0) - s.t0) / (s.t1 - s.t0) AS w
  FROM need n JOIN seg s ON s.curve = n.curve AND s.t0 IS NOT NULL
   AND (n.d - DATE '2025-01-15') / 365.0 > s.t0 AND (n.d - DATE '2025-01-15') / 365.0 <= s.t1;
""";
    static final String BOOT_SETUP = """
CREATE OR REPLACE TABLE b_sched AS
  SELECT n, CAST(DATE '2025-01-15' + to_years(CAST(n AS INTEGER)) AS DATE) AS d FROM range(0, 31) t(n);
CREATE OR REPLACE TABLE b_tenor(k INTEGER, tenor INTEGER);
INSERT INTO b_tenor VALUES (1, 1), (2, 2), (3, 3), (4, 4), (5, 5), (6, 6), (7, 7), (8, 8), (9, 9), (10, 10), (11, 12), (12, 15), (13, 20), (14, 25), (15, 30);
-- per pillar: the times of the pillar before and its own, and the coupons in its gap, pivoted to five slots
-- (a coupon slot unused has alpha 0)
CREATE OR REPLACE TABLE ps AS
WITH p AS (
  SELECT k, tenor, coalesce(lag(tenor) OVER (ORDER BY k), 0) AS prev FROM b_tenor
), c AS (
  SELECT p.k, s.n - p.prev AS j,
         (s.d - s0.d) / 365.0 AS alpha,
         (s.d - DATE '2025-01-15') / 365.0 AS t
  FROM p JOIN b_sched s ON s.n > p.prev AND s.n <= p.tenor JOIN b_sched s0 ON s0.n = s.n - 1
)
SELECT p.k,
       (sp.d - DATE '2025-01-15') / 365.0 AS t_prev,
       (sk.d - DATE '2025-01-15') / 365.0 AS t_k,
       coalesce(max(CASE WHEN c.j = 1 THEN c.alpha END), 0.0) AS a1,
       coalesce(max(CASE WHEN c.j = 1 THEN (c.t - (sp.d - DATE '2025-01-15') / 365.0) / ((sk.d - sp.d) / 365.0) END), 1.0) AS w1,
       coalesce(max(CASE WHEN c.j = 2 THEN c.alpha END), 0.0) AS a2,
       coalesce(max(CASE WHEN c.j = 2 THEN (c.t - (sp.d - DATE '2025-01-15') / 365.0) / ((sk.d - sp.d) / 365.0) END), 1.0) AS w2,
       coalesce(max(CASE WHEN c.j = 3 THEN c.alpha END), 0.0) AS a3,
       coalesce(max(CASE WHEN c.j = 3 THEN (c.t - (sp.d - DATE '2025-01-15') / 365.0) / ((sk.d - sp.d) / 365.0) END), 1.0) AS w3,
       coalesce(max(CASE WHEN c.j = 4 THEN c.alpha END), 0.0) AS a4,
       coalesce(max(CASE WHEN c.j = 4 THEN (c.t - (sp.d - DATE '2025-01-15') / 365.0) / ((sk.d - sp.d) / 365.0) END), 1.0) AS w4,
       coalesce(max(CASE WHEN c.j = 5 THEN c.alpha END), 0.0) AS a5,
       coalesce(max(CASE WHEN c.j = 5 THEN (c.t - (sp.d - DATE '2025-01-15') / 365.0) / ((sk.d - sp.d) / 365.0) END), 1.0) AS w5
FROM p JOIN b_sched sp ON sp.n = p.prev JOIN b_sched sk ON sk.n = p.tenor
JOIN c ON c.k = p.k
GROUP BY p.k, sp.d, sk.d;

CREATE OR REPLACE TABLE quotes AS SELECT CAST(c AS INTEGER) AS curve_id, t.k, 0.030 + 0.012 * (1 - exp(-t.tenor / 6.0)) + 1e-5 * (c % 97) - 2e-6 * (c % 13) * t.tenor / 30.0 AS s FROM range(0, 1000) r(c) CROSS JOIN b_tenor t;
""";
    static final String HAND_PV = """
WITH 
dfx AS (
  SELECT  wt.curve, wt.d, wt.k, wt.w, exp(-(lo.y + wt.w * (hi.y - lo.y))) AS p
  FROM wt JOIN knot lo ON lo.curve = wt.curve AND lo.k = wt.k - 1
          JOIN knot hi ON hi.curve = wt.curve AND hi.k = wt.k 
), dd AS (
  SELECT  d, max(CASE WHEN curve = 'OIS' THEN p END) AS p_ois, max(CASE WHEN curve = 'TERM' THEN p END) AS p_term
  FROM dfx GROUP BY  d
),
priced AS (
  SELECT cf.trade_id, cf.kind, cf.s, cf.e, cf.coef, (cf.e - cf.s) / 365.0 AS alpha,
         de.p_ois AS pd, ds.p_term AS ps, de.p_term AS pe
  FROM cf JOIN dd de ON de.d = cf.e LEFT JOIN dd ds ON ds.d = cf.s
)
SELECT trade_id, sum(CASE WHEN kind = 'FIX' THEN coef * alpha * pd ELSE coef * (ps / pe - 1.0) * pd END) AS pv
FROM priced GROUP BY trade_id
""";
    static final String HAND_ADJ = """
WITH 
dfx AS (
  SELECT  wt.curve, wt.d, wt.k, wt.w, exp(-(lo.y + wt.w * (hi.y - lo.y))) AS p
  FROM wt JOIN knot lo ON lo.curve = wt.curve AND lo.k = wt.k - 1
          JOIN knot hi ON hi.curve = wt.curve AND hi.k = wt.k 
), dd AS (
  SELECT  d, max(CASE WHEN curve = 'OIS' THEN p END) AS p_ois, max(CASE WHEN curve = 'TERM' THEN p END) AS p_term
  FROM dfx GROUP BY  d
),
priced AS (
  SELECT cf.trade_id, cf.kind, cf.s, cf.e, cf.coef, (cf.e - cf.s) / 365.0 AS alpha,
         de.p_ois AS pd, ds.p_term AS ps, de.p_term AS pe
  FROM cf JOIN dd de ON de.d = cf.e LEFT JOIN dd ds ON ds.d = cf.s
),
dsens AS (
  SELECT trade_id, 'OIS' AS curve, e AS d,
         CASE WHEN kind = 'FIX' THEN coef * alpha ELSE coef * (ps / pe - 1.0) END AS g FROM priced
  UNION ALL SELECT trade_id, 'TERM', s, coef * pd / pe FROM priced WHERE kind = 'FLT'
  UNION ALL SELECT trade_id, 'TERM', e, -coef * pd * ps / (pe * pe) FROM priced WHERE kind = 'FLT'
), wts AS (
  -- dP(d)/dy_k = -P(d) * dy(d)/dy_k
  SELECT curve, d, k AS knot, -p * w AS dp FROM dfx
  UNION ALL SELECT curve, d, k - 1, -p * (1.0 - w) FROM dfx WHERE k - 1 >= 1
),
book AS (SELECT curve, d, sum(g) AS g FROM dsens GROUP BY curve, d)
SELECT b.curve, w.knot, sum(b.g * w.dp) AS delta FROM book b JOIN wts w ON w.curve = b.curve AND w.d = b.d
GROUP BY b.curve, w.knot ORDER BY 1, 2
""";
    static final String HAND_BOOT = """
WITH RECURSIVE boot(curve_id, k, p_prev, a_prev, x, it) AS (
  SELECT q.curve_id, 1, 1.0::DOUBLE, 0.0::DOUBLE, exp(-q.s * ps.t_k), 0
  FROM quotes q JOIN ps ON ps.k = q.k WHERE q.k = 1
  UNION ALL
  SELECT s.curve_id,
         CASE WHEN s.conv THEN s.k + 1 ELSE s.k END,
         CASE WHEN s.conv THEN s.p_prev * s.xn ELSE s.p_prev END,
         CASE WHEN s.conv THEN s.a_prev + s.p_prev * (s.a1 * pow(s.xn, s.w1) + s.a2 * pow(s.xn, s.w2) + s.a3 * pow(s.xn, s.w3) + s.a4 * pow(s.xn, s.w4) + s.a5 * pow(s.xn, s.w5)) ELSE s.a_prev END,
         CASE WHEN s.conv THEN exp(-qn.s * (pn.t_k - pn.t_prev)) ELSE s.xn END,
         CASE WHEN s.conv THEN 0 ELSE s.it + 1 END
  FROM (
    SELECT b.curve_id, b.k, b.p_prev, b.a_prev, b.it, ps.a1, ps.a2, ps.a3, ps.a4, ps.a5,
           ps.w1, ps.w2, ps.w3, ps.w4, ps.w5,
           b.x - (q.s * b.a_prev + q.s * b.p_prev * (ps.a1 * pow(b.x, ps.w1) + ps.a2 * pow(b.x, ps.w2) + ps.a3 * pow(b.x, ps.w3) + ps.a4 * pow(b.x, ps.w4) + ps.a5 * pow(b.x, ps.w5)) + b.p_prev * b.x - 1.0)
               / (q.s * b.p_prev * (ps.a1 * ps.w1 * pow(b.x, ps.w1 - 1) + ps.a2 * ps.w2 * pow(b.x, ps.w2 - 1) + ps.a3 * ps.w3 * pow(b.x, ps.w3 - 1) + ps.a4 * ps.w4 * pow(b.x, ps.w4 - 1) + ps.a5 * ps.w5 * pow(b.x, ps.w5 - 1)) + b.p_prev) AS xn,
           abs((q.s * b.a_prev + q.s * b.p_prev * (ps.a1 * pow(b.x, ps.w1) + ps.a2 * pow(b.x, ps.w2) + ps.a3 * pow(b.x, ps.w3) + ps.a4 * pow(b.x, ps.w4) + ps.a5 * pow(b.x, ps.w5)) + b.p_prev * b.x - 1.0)
               / (q.s * b.p_prev * (ps.a1 * ps.w1 * pow(b.x, ps.w1 - 1) + ps.a2 * ps.w2 * pow(b.x, ps.w2 - 1) + ps.a3 * ps.w3 * pow(b.x, ps.w3 - 1) + ps.a4 * ps.w4 * pow(b.x, ps.w4 - 1) + ps.a5 * ps.w5 * pow(b.x, ps.w5 - 1)) + b.p_prev)) <= 1e-13 * b.x AS conv
    FROM boot b JOIN quotes q ON q.curve_id = b.curve_id AND q.k = b.k JOIN ps ON ps.k = b.k
    WHERE b.k <= 15 AND b.it < 50
  ) s
  LEFT JOIN quotes qn ON qn.curve_id = s.curve_id AND qn.k = s.k + 1
  LEFT JOIN ps pn ON pn.k = s.k + 1
)
SELECT curve_id, k - 1 AS k, p_prev AS df, 0 AS max_it, 0 AS steps
FROM boot WHERE it = 0 AND k >= 2
""";
    static final int SWAPS = 10000, CURVES = 1000;
}
