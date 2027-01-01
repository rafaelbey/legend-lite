"""American puts by backward induction on a binomial tree, in SQL, against QuantLib's CRR engine.

Shape: DEEP and WIDE. One recursion round per time step (N of them); each round holds every trade's layer of nodes.
This is the shape a Bermudan swaption on a short-rate lattice needs. Run: python -I lattice.py <steps> <trades> [form]
  form = window : a plain WITH RECURSIVE ... UNION ALL, the next node read by LEAD in the recursive term
  form = key    : DuckDB's USING KEY (only the latest row per (trade, j) is kept)
"""
import math
import sys
import time

import duckdb
import QuantLib as ql

S0, R, Q, SIG, T = 100.0, 0.05, 0.02, 0.30, 1.0


def strikes(n):
    return [80.0 + 40.0 * i / max(n - 1, 1) for i in range(n)]


def quantlib_price(k, steps):
    today = ql.Date(15, 1, 2025)
    ql.Settings.instance().evaluationDate = today
    dc = ql.Actual365Fixed()
    process = ql.BlackScholesMertonProcess(
        ql.QuoteHandle(ql.SimpleQuote(S0)),
        ql.YieldTermStructureHandle(ql.FlatForward(today, Q, dc)),
        ql.YieldTermStructureHandle(ql.FlatForward(today, R, dc)),
        ql.BlackVolTermStructureHandle(ql.BlackConstantVol(today, ql.NullCalendar(), SIG, dc)))
    opt = ql.VanillaOption(ql.PlainVanillaPayoff(ql.Option.Put, k), ql.AmericanExercise(today, today + 365))
    opt.setPricingEngine(ql.BinomialVanillaEngine(process, "crr", steps))
    return opt.NPV()


def sql(form, steps):
    # QuantLib's CoxRossRubinstein: dx = sigma sqrt(dt), pu = 1/2 + 1/2 (r - q - sigma^2/2) dt / dx, node price
    # S0 exp((2j - i) dx), discount exp(-r dt) a step
    head = f"""
    WITH RECURSIVE consts AS (
      SELECT {T} / {steps} AS dt, {SIG} * sqrt({T} / {steps}) AS dx,
             0.5 + 0.5 * (({R} - {Q} - 0.5 * {SIG} * {SIG}) * ({T} / {steps})) / ({SIG} * sqrt({T} / {steps})) AS pu,
             exp(-{R} * {T} / {steps}) AS disc
    )"""
    base = f"""
      SELECT t.trade, {steps} AS i, g.j, greatest(t.k - {S0} * exp((2 * g.j - {steps}) * c.dx), 0.0) AS v
      FROM trades t CROSS JOIN range(0, {steps} + 1) g(j) CROSS JOIN consts c"""
    step = f"""
      SELECT s.trade, s.i - 1, s.j,
             greatest(t.k - {S0} * exp((2 * s.j - (s.i - 1)) * c.dx),
                      c.disc * (c.pu * s.vup + (1.0 - c.pu) * s.v))
      FROM (SELECT trade, i, j, v, lead(v) OVER (PARTITION BY trade ORDER BY j) AS vup
            FROM lat WHERE i > 0) s
      JOIN trades t ON t.trade = s.trade CROSS JOIN consts c
      WHERE s.j < s.i"""
    if form == "window":
        return f"""{head}, lat(trade, i, j, v) AS ({base} UNION ALL {step})
        SELECT trade, v FROM lat WHERE i = 0 ORDER BY trade"""
    if form == "key":
        return f"""{head}, lat(trade, i, j, v) USING KEY (trade, j) AS ({base} UNION ALL {step})
        SELECT trade, v FROM lat WHERE i = 0 ORDER BY trade"""
    raise SystemExit(f"unknown form {form}")


def main():
    steps = int(sys.argv[1])
    ntrades = int(sys.argv[2])
    form = sys.argv[3] if len(sys.argv) > 3 else "window"
    ks = strikes(ntrades)
    con = duckdb.connect()
    con.execute("SET threads = 4")
    con.execute("CREATE TABLE trades(trade INTEGER, k DOUBLE)")
    con.executemany("INSERT INTO trades VALUES (?, ?)", list(enumerate(ks)))
    q = sql(form, steps)
    best = 1e9
    rows = None
    for _ in range(2):
        t0 = time.perf_counter()
        try:
            rows = con.execute(q).fetchall()
        except Exception as e:  # noqa: BLE001 -- report the database's refusal as it is
            print(f"duckdb {duckdb.__version__}  steps={steps:>5} trades={ntrades:>4} form={form:<6}  REFUSED: "
                  f"{str(e).splitlines()[0][:160]}")
            return
        best = min(best, time.perf_counter() - t0)
    worst = 0.0
    for trade, v in rows[:: max(1, len(rows) // 5)]:
        worst = max(worst, abs(v - quantlib_price(ks[trade], steps)) / max(1e-12, abs(v)))
    print(f"duckdb {duckdb.__version__}  steps={steps:>5} trades={ntrades:>4} form={form:<6}  {best * 1000:10.1f} ms"
          f"  ({len(rows)} prices; rel. diff to QuantLib CRR <= {worst:.1e})")


if __name__ == "__main__":
    main()
