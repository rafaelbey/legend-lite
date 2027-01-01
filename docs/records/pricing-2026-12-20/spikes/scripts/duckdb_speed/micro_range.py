"""What DuckDB thinks a generated range holds, and what it then does: a calendar of 3 x 9,000 days made from a range, and
two lookups into it by calendar name and date, the form that once filled 26 GB of disk. usage: micro_range.py"""
import re, time
from common import session
for name, days in {
    "UNNEST(range(0, 9000)), as lite writes it": "cals CROSS JOIN LATERAL (SELECT UNNEST(range(0, 9000)) AS k) AS r",
    "range(0, 9000) as a table": "cals CROSS JOIN range(0, 9000) AS r(k)"}.items():
    c = session(4)
    c.execute("SET max_temp_directory_size = '4GB'"); c.execute("SET memory_limit = '4GB'")
    c.execute("CREATE TABLE cals AS SELECT * FROM (VALUES ('TGT', 1), ('USNY', 2), ('JOINT', 3)) v(cal, ci)")
    c.execute("CREATE TABLE legs AS SELECT range AS id, ['TGT', 'USNY', 'JOINT'][1 + range % 3] AS cal, DATE '2027-01-01' + CAST(range % 3000 AS INTEGER) AS s, DATE '2030-01-01' + CAST(range % 3000 AS INTEGER) AS e FROM range(0, 100000)")
    cal = "SELECT cal, DATE '2026-12-01' + CAST(k AS INTEGER) AS d, k AS bd FROM " + days
    q = "WITH adj AS MATERIALIZED (%s) SELECT count(*), sum(a.bd + b.bd) FROM legs l JOIN adj a ON a.cal = l.cal AND a.d = l.s JOIN adj b ON b.cal = l.cal AND b.d = l.e" % cal
    plan = "\n".join(str(r[1]) for r in c.execute("EXPLAIN " + cal).fetchall())
    print("%-44s DuckDB expects %s rows; there are 27,000" % (name, re.findall(r"~?([\d,]+) [Rr]ows?", plan)[0]))
    t0 = time.perf_counter()
    try: r = c.execute(q).fetchone(); print("   two lookups: %.3f s" % (time.perf_counter() - t0))
    except Exception as e: print("   two lookups: stopped after %.1f s, %s" % (time.perf_counter() - t0, str(e).split("\n")[0][:150]))
