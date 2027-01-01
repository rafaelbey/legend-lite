"""One line's exponential average on DuckDB, three ways, as lite plans each (the .sql files beside this one, printed
from the planner on 2026-12-17): lite's ema in a running window, timeseries::ewmaClosed and timeseries::ewmaRecursive.

    pip install duckdb==1.5.6        # the pin of lite's DuckDB
    python3 forms.py <rows> [first]  # first: the line's first value, as SQL (default 100.0; 'NaN'::DOUBLE; 1e30)

Each form's best of two runs, the rows that are NaN, and the rows on which two forms differ."""
import math
import pathlib
import sys
import time

import duckdb

HERE = pathlib.Path(__file__).parent
n = int(sys.argv[1])
first = sys.argv[2] if len(sys.argv) > 2 else "100.0"
# lite's ema folds each row's whole history: past 20,000 rows of one line DuckDB refuses it for memory (the design)
forms = [f for f in ("ema", "closed", "recursive") if f != "ema" or n <= 20000]
con = duckdb.connect()
if int(duckdb.__version__.split(".")[0]) >= 2:
    # DuckDB 2 refuses the arrow of a lambda as lite's dialect writes it today (`(acc, v) -> ...`) unless told to take it
    con.execute("SET lambda_syntax='ENABLE_SINGLE_ARROW'")
con.execute('CREATE TABLE p ("sym" VARCHAR(8), "d" DATE, "x" DOUBLE, "xi" BIGINT, "xd" DECIMAL(12, 4))')
con.execute(f"INSERT INTO p SELECT 'AAA', DATE '1900-01-01' + CAST(i AS INTEGER),"
            f" CASE WHEN i = 0 THEN {first} ELSE 100 + 5 * sin(i / 9.0) END, NULL, NULL FROM range({n}) r(i)")
answers = {}
for form in forms:
    sql = (HERE / f"{form}.duckdb.sql").read_text()
    best = None
    for _ in range(2):
        t0 = time.time()
        rows = con.execute(f"SELECT c FROM ({sql}) ORDER BY d").fetchall()
        took = time.time() - t0
        best = took if best is None else min(best, took)
    values = [r[0] for r in rows]
    answers[form] = values
    nan = sum(1 for v in values if v is not None and math.isnan(v))
    print(f"DuckDB {duckdb.__version__} rows {n} first {first} {form:9s} {best:8.2f} s  NaN rows {nan}  last {values[-1]!r}", flush=True)
names = list(answers)
for i, a in enumerate(names):
    for b in names[i + 1:]:
        differ = [k for k, (x, y) in enumerate(zip(answers[a], answers[b]))
                  if not (x == y or (math.isnan(x) and math.isnan(y)))]
        worst = max((abs(answers[a][k] - answers[b][k]) / abs(answers[a][k])
                     if not (math.isnan(answers[a][k]) or math.isnan(answers[b][k])) else math.inf
                     for k in differ), default=0.0)
        print(f"rows {n} first {first} {a} against {b}: {len(differ)} rows differ"
              + (f", the first at row {differ[0] + 1}, the widest by {worst:.2g} of the value" if differ else ""))
