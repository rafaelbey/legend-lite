"""OIS curve bootstrap in SQL, three ways, against QuantLib.

Shape: SHALLOW and WIDE. The recursion is over pillars (15 here, at most three Newton steps each), and every curve
is solved in the same round. Run under each venv: python -I bootstrap.py <curves>

Conventions (matched to QuantLib's OISRateHelper, NullCalendar, spot lag 0, payment lag 0, telescopic value dates):
  fixed leg annual, alpha = days/365 (the index's ACT/365F); float leg on the same curve = 1 - P(T_n);
  curve log-linear in discount factor, t = days/365 from the reference date.
"""
import sys
import time

import duckdb
import QuantLib as ql

REF = (2025, 1, 15)
TENORS = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 15, 20, 25, 30]


def par_rate(tenor, scen):
    # a smooth upward curve; each scenario shifted by a small amount so the curves differ
    import math
    return 0.030 + 0.012 * (1 - math.exp(-tenor / 6.0)) + 1e-5 * (scen % 97) - 2e-6 * (scen % 13) * tenor / 30.0


def quantlib_curve(rates):
    today = ql.Date(REF[2], REF[1], REF[0])
    ql.Settings.instance().evaluationDate = today
    index = ql.OvernightIndex("ON", 0, ql.USDCurrency(), ql.NullCalendar(), ql.Actual365Fixed())
    helpers = [ql.OISRateHelper(0, ql.Period(n, ql.Years), ql.QuoteHandle(ql.SimpleQuote(rates[n])), index,
                                ql.YieldTermStructureHandle(), True) for n in TENORS]
    try:
        curve = ql.PiecewiseLogLinearDiscount(today, helpers, ql.Actual365Fixed(), [], [], ql.LogLinear(),
                                              ql.IterativeBootstrap(1e-15))
        acc = "1e-15"
    except Exception:  # older bindings: the default accuracy
        curve = ql.PiecewiseLogLinearDiscount(today, helpers, ql.Actual365Fixed())
        acc = "default"
    return {n: curve.discount(today + ql.Period(n, ql.Years)) for n in TENORS}, acc


SETUP = """
CREATE OR REPLACE TABLE sched AS
  SELECT n, CAST(DATE '{ref}' + to_years(CAST(n AS INTEGER)) AS DATE) AS d FROM range(0, 31) t(n);
CREATE OR REPLACE TABLE tenor(k INTEGER, tenor INTEGER);
INSERT INTO tenor VALUES {tenor_rows};
-- per pillar: the times of the pillar before and its own, and the coupons in its gap, pivoted to five slots
-- (a coupon slot unused has alpha 0)
CREATE OR REPLACE TABLE ps AS
WITH p AS (
  SELECT k, tenor, coalesce(lag(tenor) OVER (ORDER BY k), 0) AS prev FROM tenor
), c AS (
  SELECT p.k, s.n - p.prev AS j,
         (s.d - s0.d) / 365.0 AS alpha,
         (s.d - DATE '{ref}') / 365.0 AS t
  FROM p JOIN sched s ON s.n > p.prev AND s.n <= p.tenor JOIN sched s0 ON s0.n = s.n - 1
)
SELECT p.k,
       (sp.d - DATE '{ref}') / 365.0 AS t_prev,
       (sk.d - DATE '{ref}') / 365.0 AS t_k,
       {slots}
FROM p JOIN sched sp ON sp.n = p.prev JOIN sched sk ON sk.n = p.tenor
JOIN c ON c.k = p.k
GROUP BY p.k, sp.d, sk.d;
"""


def slots():
    out = []
    for j in range(1, 6):
        out.append(f"coalesce(max(CASE WHEN c.j = {j} THEN c.alpha END), 0.0) AS a{j}")
        out.append(f"coalesce(max(CASE WHEN c.j = {j} THEN (c.t - (sp.d - DATE '{{ref}}') / 365.0)"
                   f" / ((sk.d - sp.d) / 365.0) END), 1.0) AS w{j}")
    return ",\n       ".join(out)


# Newton on x = P_k / P_{k-1}:  f(x) = S*A + S*P*sum(a_j x^w_j) + P*x - 1,  f'(x) = S*P*sum(a_j w_j x^(w_j-1)) + P
SAX = " + ".join(f"ps.a{j} * pow(b.x, ps.w{j})" for j in range(1, 6))
DSAX = " + ".join(f"ps.a{j} * ps.w{j} * pow(b.x, ps.w{j} - 1)" for j in range(1, 6))
SAXN = " + ".join(f"s.a{j} * pow(s.xn, s.w{j})" for j in range(1, 6))

RECURSIVE = f"""
WITH RECURSIVE boot(curve_id, k, p_prev, a_prev, x, it) AS (
  SELECT q.curve_id, 1, 1.0::DOUBLE, 0.0::DOUBLE, exp(-q.s * ps.t_k), 0
  FROM quotes q JOIN ps ON ps.k = q.k WHERE q.k = 1
  UNION ALL
  SELECT s.curve_id,
         CASE WHEN s.conv THEN s.k + 1 ELSE s.k END,
         CASE WHEN s.conv THEN s.p_prev * s.xn ELSE s.p_prev END,
         CASE WHEN s.conv THEN s.a_prev + s.p_prev * ({SAXN}) ELSE s.a_prev END,
         CASE WHEN s.conv THEN exp(-qn.s * (pn.t_k - pn.t_prev)) ELSE s.xn END,
         CASE WHEN s.conv THEN 0 ELSE s.it + 1 END
  FROM (
    SELECT b.curve_id, b.k, b.p_prev, b.a_prev, b.it, ps.a1, ps.a2, ps.a3, ps.a4, ps.a5,
           ps.w1, ps.w2, ps.w3, ps.w4, ps.w5,
           b.x - (q.s * b.a_prev + q.s * b.p_prev * ({SAX}) + b.p_prev * b.x - 1.0)
               / (q.s * b.p_prev * ({DSAX}) + b.p_prev) AS xn,
           abs((q.s * b.a_prev + q.s * b.p_prev * ({SAX}) + b.p_prev * b.x - 1.0)
               / (q.s * b.p_prev * ({DSAX}) + b.p_prev)) <= 1e-13 * b.x AS conv
    FROM boot b JOIN quotes q ON q.curve_id = b.curve_id AND q.k = b.k JOIN ps ON ps.k = b.k
    WHERE b.k <= {len(TENORS)} AND b.it < 50
  ) s
  LEFT JOIN quotes qn ON qn.curve_id = s.curve_id AND qn.k = s.k + 1
  LEFT JOIN ps pn ON pn.k = s.k + 1
)
SELECT curve_id, k - 1 AS k, p_prev AS df, (SELECT max(it) FROM boot) AS max_it, (SELECT count(*) FROM boot) AS steps
FROM boot WHERE it = 0 AND k >= 2
"""

# The annual case alone (every schedule date a pillar): A_n = (A_{n-1} + a_n) / (1 + S_n a_n) is LINEAR in A, so it
# is a scan, as ewmaClosed's average is: A_n = exp(L_n) * sum_{i<=n} e_i exp(-L_i), L_n = sum_{j<=n} ln c_j,
# c_j = 1/(1 + S_j a_j), e_j = a_j c_j; then P_n = 1 - S_n A_n. No recursion.
SCAN = """
WITH a AS (
  SELECT q.curve_id, q.k, q.s, (s.d - s0.d) / 365.0 AS alpha
  FROM quotes_annual q JOIN sched s ON s.n = q.k JOIN sched s0 ON s0.n = q.k - 1
), l AS (
  SELECT curve_id, k, s, alpha,
         sum(-ln(1.0 + s * alpha)) OVER w AS lk
  FROM a WINDOW w AS (PARTITION BY curve_id ORDER BY k ROWS UNBOUNDED PRECEDING)
), e AS (
  SELECT curve_id, k, s, lk,
         sum(alpha / (1.0 + s * alpha) * exp(-lk)) OVER w AS acc
  FROM l WINDOW w AS (PARTITION BY curve_id ORDER BY k ROWS UNBOUNDED PRECEDING)
)
SELECT curve_id, k, 1.0 - s * exp(lk) * acc AS df FROM e
"""


def main():
    curves = int(sys.argv[1]) if len(sys.argv) > 1 else 100
    ref = f"{REF[0]:04d}-{REF[1]:02d}-{REF[2]:02d}"
    con = duckdb.connect()
    con.execute("SET threads = 4")
    tenor_rows = ", ".join(f"({i + 1}, {n})" for i, n in enumerate(TENORS))
    con.execute(SETUP.replace("{slots}", slots()).format(ref=ref, tenor_rows=tenor_rows))
    # the quotes, made by the database (the same formula as par_rate); QuantLib is fed the quotes DuckDB holds
    rate = ("0.030 + 0.012 * (1 - exp(-{n} / 6.0)) + 1e-5 * (c % 97) - 2e-6 * (c % 13) * {n} / 30.0")
    con.execute(f"""CREATE OR REPLACE TABLE quotes AS
        SELECT CAST(c AS INTEGER) AS curve_id, t.k, {rate.format(n='t.tenor')} AS s
        FROM range(0, {curves}) r(c) CROSS JOIN tenor t""")
    con.execute(f"""CREATE OR REPLACE TABLE quotes_annual AS
        SELECT CAST(c AS INTEGER) AS curve_id, CAST(n AS INTEGER) AS k, {rate.format(n='n')} AS s
        FROM range(0, {curves}) r(c) CROSS JOIN range(1, 31) a(n)""")

    # the recursion, timed (best of 3)
    best = 1e9
    for _ in range(3):
        t0 = time.perf_counter()
        rows = con.execute(RECURSIVE).fetchall()
        best = min(best, time.perf_counter() - t0)
    got = {(c, k): df for c, k, df, _, _ in rows}
    max_it, steps = rows[0][3], rows[0][4]
    assert len(rows) == curves * len(TENORS), f"incomplete: {len(rows)} of {curves * len(TENORS)} pillars solved"
    assert max_it < 50, "a curve reached the round cap"


    best_scan = 1e9
    for _ in range(3):
        t0 = time.perf_counter()
        srows = con.execute(SCAN).fetchall()
        best_scan = min(best_scan, time.perf_counter() - t0)
    sgot = {(c, k): df for c, k, df in srows}

    # QuantLib, on a few curves
    worst = 0.0
    acc = None
    for c in [0, curves // 2, curves - 1]:
        held = dict(con.execute("SELECT t.tenor, q.s FROM quotes q JOIN tenor t ON t.k = q.k WHERE q.curve_id = ?",
                                [c]).fetchall())
        ref_dfs, acc = quantlib_curve(held)
        for i, n in enumerate(TENORS):
            worst = max(worst, abs(got[(c, i + 1)] - ref_dfs[n]))
    # the scan against the recursion, on the annual pillars both have (1..10)
    worst_scan = max(abs(sgot[(c, n)] - got[(c, n)]) for c in range(min(curves, 200)) for n in range(1, 11))

    print(f"duckdb {duckdb.__version__}  curves={curves:>7}  recursion: {best * 1000:9.1f} ms"
          f" ({steps} state rows, max Newton rounds {max_it}, {len(TENORS)} pillars)"
          f"  |df - QuantLib| <= {worst:.1e} (QuantLib accuracy {acc})"
          f"  ||  annual scan: {best_scan * 1000:7.1f} ms, |scan - recursion| <= {worst_scan:.1e}")


if __name__ == "__main__":
    main()
