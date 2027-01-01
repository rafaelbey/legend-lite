"""Two questions of speed, on DuckDB with 4 threads, best of 5.  usage: speed.py
Does the key's kind matter?  100,000 swaps, 2 payouts each, 6.6 million coupons: value each trade, by a whole number, by
a short text key and by a long one.
How are a day's trades found?  One book of 10,000 trades among a million, three versions each: by Legend's four dates,
or as each trade's latest version."""
import duckdb, time
c = duckdb.connect(); c.execute("SET threads=4"); print("duckdb", duckdb.__version__)
c.execute("""CREATE TABLE payout AS SELECT t AS tid, 'SW'||lpad(t::VARCHAR,8,'0') AS sid, 'OTC-SWAP-2026-12-'||lpad(t::VARCHAR,12,'0') AS lid,
  p AS pid, CASE p WHEN 0 THEN 'FIXED' ELSE 'FLOAT' END AS pname, 1e6+t AS n FROM range(100000) a(t), range(2) b(p)""")
c.execute("CREATE TABLE trade AS SELECT DISTINCT tid, 'TRADE-'||lpad(tid::VARCHAR,14,'0') AS trade_id, sid, lid, 'CSA'||(tid%5) AS csa FROM payout")
def best(q):
    b = 9
    for _ in range(5):
        t = time.perf_counter(); r = c.execute(q).fetchone(); b = min(b, time.perf_counter() - t)
    return b * 1000, r
for name, k, k2 in [("whole number", "tid", "pid"), ("text, 10 characters", "sid", "pname"), ("text, 29 characters", "lid", "pname")]:
    q = f"""SELECT count(*), sum(v) FROM (SELECT {k}, csa, sum(n*x.cf*0.0001) v FROM payout JOIN trade USING ({k}),
        (SELECT range AS cf FROM range(33)) x GROUP BY {k}, csa)"""
    print("%-22s %7.1f ms  %s" % ((name,) + best(q)))
q = """WITH d AS (SELECT *, row_number() OVER () AS no FROM trade)
  SELECT count(*), sum(v) FROM (SELECT no, sum(n*x.cf*0.0001) v FROM (SELECT p.n, d.no FROM payout p JOIN d USING (lid)) p, (SELECT range AS cf FROM range(33)) x GROUP BY no)"""
print("%-22s %7.1f ms  %s" % (("long text, numbered first",) + best(q)))

c.execute("""CREATE TABLE ver AS SELECT 'TRADE-'||lpad(i::VARCHAR,12,'0') AS trade_id, v AS n, 'BOOK'||(i%100) AS book, 'SW-'||i AS instrument_id,
  DATE '2026-01-01' + ((i%80)+v*80)::INTEGER AS from_z, DATE '9999-12-31' AS thru_z, TIMESTAMP '2026-01-01' + to_days(((i%80)+v*80)::INTEGER) AS in_z,
  CASE WHEN v<3 THEN TIMESTAMP '2026-01-01' + to_days(((i%80)+(v+1)*80)::INTEGER) ELSE TIMESTAMP '9999-12-31' END AS out_z
  FROM range(1000000) a(i), range(1,4) b(v)""")
AT, DAY = "TIMESTAMP '2026-12-21 22:00:00'", "DATE '2026-12-21'"
for name, q in [("the four dates", f"SELECT * FROM ver WHERE in_z<={AT} AND out_z>{AT} AND from_z<={DAY} AND thru_z>{DAY} AND book='BOOK7'"),
                ("the latest, by a group", f"SELECT v.* FROM ver v JOIN (SELECT trade_id, max(n) AS n FROM ver WHERE in_z<={AT} GROUP BY 1) USING (trade_id, n) WHERE book='BOOK7'"),
                ("the latest, by a window", f"SELECT * FROM (SELECT *, row_number() OVER (PARTITION BY trade_id ORDER BY n DESC) AS k FROM ver WHERE in_z<={AT}) WHERE k=1 AND book='BOOK7'")]:
    print("a book's trades by %-27s %7.1f ms  %s" % ((name,) + best("SELECT count(*), max(instrument_id) FROM (" + q + ")")))
