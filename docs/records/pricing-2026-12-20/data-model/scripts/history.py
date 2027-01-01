"""Which trades, contracts, collateral terms and payments does a valuation read, once some of them have changed?  On DuckDB.
Six valuations read fourteen trades that were amended, ended, cancelled, moved, corrected or booked late.  The answers
were written by hand first.
  one time:  the row last recorded by the valuation's time, as the first draft of the design had it.
  two dates: Legend's business and processing dates, by four plain comparisons.
Then: which trades are refused, so that none is lost without a word.
The same rows gave the same answers through lite on DuckDB, H2 and SQLite.  usage: history.py"""
import duckdb
c = duckdb.connect()
DATES = "from_z DATE, thru_z DATE, in_z TIMESTAMP, out_z TIMESTAMP"
c.execute(f"""CREATE TABLE version(trade TEXT, {DATES}, n INT, status TEXT, contract TEXT, quantity INT, payments INT, book TEXT, PRIMARY KEY (trade, from_z, in_z));
CREATE TABLE payment(payment TEXT, {DATES}, trade TEXT, amount INT, pay_date DATE, PRIMARY KEY (payment, from_z, in_z));
CREATE TABLE terms(contract TEXT, {DATES}, n INT, PRIMARY KEY (contract, from_z, in_z));
CREATE TABLE csa(book TEXT, {DATES}, csa TEXT, PRIMARY KEY (book, from_z, in_z))""")
EVER, OPEN = "9999-12-31", "9999-12-31 00:00:00"
KEY = {"version": "trade", "payment": "payment", "terms": "contract", "csa": "book"}


def say(table, key, day, at, *row, until=EVER):
    """At `at` we learn that from `day` until `until` it is `row`, or nothing.  Every row on record that this touches is
    closed, the days it leaves alone are put back, and the new row is added."""
    k = KEY[table]
    put = lambda a, b, r: c.execute("INSERT INTO %s VALUES (%s)" % (table, ",".join("?" * (5 + len(r)))), [key, a, b, at, OPEN, *r])
    for old in c.execute(f"SELECT * FROM {table} WHERE {k} = ? AND out_z = ? AND from_z < ? AND thru_z > ?", [key, OPEN, until, day]).fetchall():
        c.execute(f"UPDATE {table} SET out_z = ? WHERE {k} = ? AND from_z = ? AND in_z = ?", [at, key, old[1], old[3]])
        if str(old[1]) < day: put(old[1], day, old[5:])
        if str(old[2]) > until: put(until, old[2], old[5:])
    if row: put(day, until, row)


L, P, e, u = "LONDON", "PARIS", "EUR_ESTR", "USD_SOFR"
T1, T9, T10 = "2026-12-01 09:00", "2026-12-09 15:00", "2026-12-10 15:00"
for trade, contract in (("AMENDED", "A"), ("AMENDED THE DAY IT WAS DONE", "B"), ("A CLIENT'S", "SHARED"), ("ITS CLEARED TWIN", "SHARED"), ("CANCELLED", "C"), ("MOVED TO ANOTHER BOOK", "D"),
                        ("HOLDS A BOND", "BOND"), ("BOOKED TO THE WRONG BOOK", "E"), ("BOOKED WITH THE WRONG DATE", "F"), ("ENDED AND THEN MOVED", "J")):
    say("version", trade, "2026-12-01", T1, 1, "NEW", contract, 1, int(trade == "BOOKED TO THE WRONG BOOK"), L)
say("payment", "price paid on the 8th", "2026-12-01", T1, "BOOKED TO THE WRONG BOOK", -25000, "2026-12-08")
say("version", "BOOKED LATE", "2026-12-04", "2026-12-07 08:00", 1, "NEW", "G", 1, 0, L)
say("version", "DONE ON THE 14TH", "2026-12-14", "2026-12-14 09:00", 1, "NEW", "H", 1, 0, L)
say("version", "DONE IN TOKYO", "2026-12-22", "2026-12-22 01:00", 1, "NEW", "I", 1, 0, L)
for contract in ("A", "A2", "B", "B2", "SHARED", "C", "D", "E", "E2", "F", "G", "H", "I", "J", "K", "BOND"):
    say("terms", contract, "2020-01-01", "2020-01-01 09:00", 1)
for book in (L, P):
    say("csa", book, "2020-01-01", "2020-01-01 09:00", e)
say("version", "AMENDED THE DAY IT WAS DONE", "2026-12-01", "2026-12-01 15:00", 2, "AMENDED", "B2", 1, 0, L)
say("version", "BOOKED WITH THE WRONG DATE", "2026-12-01", "2026-12-07 10:00", until="2026-12-03")     # it was done on the 3rd
say("csa", L, "2026-12-01", "2026-12-10 09:00", u)                                                    # from the 1st, entered on the 10th
say("version", "AMENDED", "2026-12-10", T10, 2, "AMENDED", "A2", 1, 0, L)                             # a changed rate is a new contract
say("version", "A CLIENT'S", "2026-12-10", T10, 2, "AMENDED", "SHARED", 0, 1, L)                      # ended for a fee: its cleared twin goes on
say("payment", "client fee", "2026-12-10", T10, "A CLIENT'S", -25000, "2026-12-14")
say("version", "BOUGHT AND THEN ENDED", "2026-12-09", T9, 1, "NEW", "K", 1, 1, L)                     # its price is still unpaid when it ends
say("payment", "price", "2026-12-09", T9, "BOUGHT AND THEN ENDED", -400000, "2026-12-11")
say("version", "BOUGHT AND THEN ENDED", "2026-12-10", T10, 2, "AMENDED", "K", 0, 2, L)
say("payment", "end fee", "2026-12-10", T10, "BOUGHT AND THEN ENDED", 400100, "2026-12-14")
say("version", "ENDED AND THEN MOVED", "2026-12-09", T9, 2, "AMENDED", "J", 0, 1, L)                  # its fee is still unpaid when it moves
say("payment", "move fee", "2026-12-09", T9, "ENDED AND THEN MOVED", 232396, "2026-12-14")
say("version", "ENDED AND THEN MOVED", "2026-12-10", T10, 3, "AMENDED", "J", 0, 1, P)
say("version", "CANCELLED", "2026-12-01", T10, 2, "CANCELLED", "C", 1, 0, L)                          # it should never have been booked
say("version", "MOVED TO ANOTHER BOOK", "2026-12-10", T10, 2, "AMENDED", "D", 1, 0, P)
say("version", "BOOKED TO THE WRONG BOOK", "2026-12-10", T10, 2, "AMENDED", "E2", 1, 1, L)            # changed, its book still wrong
say("terms", "BOND", "2020-01-01", "2026-12-11 10:00", 2)                                             # its day count was entered wrongly
say("version", "BOOKED TO THE WRONG BOOK", "2026-12-01", "2026-12-14 10:00", 3, "AMENDED", "E", 1, 1, P, until="2026-12-10")
say("version", "BOOKED TO THE WRONG BOOK", "2026-12-10", "2026-12-14 10:00", 4, "AMENDED", "E2", 1, 1, P)  # the later row had it wrong too

# trade: contract, its terms' version, quantity, book, CSA, payments still to come
first = {t: (k, 1, 1, L, e, -25000 if k == "E" else 0) for t, k in (("AMENDED", "A"), ("AMENDED THE DAY IT WAS DONE", "B2"), ("A CLIENT'S", "SHARED"), ("ITS CLEARED TWIN", "SHARED"), ("CANCELLED", "C"),
         ("MOVED TO ANOTHER BOOK", "D"), ("HOLDS A BOND", "BOND"), ("BOOKED TO THE WRONG BOOK", "E"), ("BOOKED WITH THE WRONG DATE", "F"), ("ENDED AND THEN MOVED", "J"))}
new_csa = lambda w: {t: (*r[:4], u if r[3] == L else e, r[5]) for t, r in w.items()}
without = lambda w, *ts: {t: r for t, r in w.items() if t not in ts}
again = without(new_csa({**first, "HOLDS A BOND": ("BOND", 2, 1, L, e, 0), "BOOKED TO THE WRONG BOOK": ("E", 1, 1, P, e, -25000), "BOOKED LATE": ("G", 1, 1, L, e, 0)}), "CANCELLED")
noon = new_csa({**first, "BOOKED TO THE WRONG BOOK": ("E", 1, 1, L, e, 0), "BOOKED LATE": ("G", 1, 1, L, e, 0), "BOUGHT AND THEN ENDED": ("K", 1, 1, L, e, -400000), "ENDED AND THEN MOVED": ("J", 1, 0, L, e, 232396)})
close = without({**noon, "AMENDED": ("A2", 1, 1, L, u, 0), "A CLIENT'S": ("SHARED", 1, 0, L, u, -25000), "MOVED TO ANOTHER BOOK": ("D", 1, 1, P, e, 0), "BOOKED TO THE WRONG BOOK": ("E2", 1, 1, L, u, 0),
                 "BOUGHT AND THEN ENDED": ("K", 1, 0, L, u, 100), "ENDED AND THEN MOVED": ("J", 1, 0, P, e, 232396)}, "CANCELLED")
later = {t: (*r[:5], 0) for t, r in close.items()} | {"HOLDS A BOND": ("BOND", 2, 1, L, u, 0), "BOOKED TO THE WRONG BOOK": ("E2", 1, 1, P, e, 0), "DONE ON THE 14TH": ("H", 1, 1, L, u, 0)}
WANT = [("2 December, run again on the 14th", "2026-12-02", "2026-12-14 12:00", without(again, "BOOKED LATE", "BOOKED WITH THE WRONG DATE")),
        ("4 December, as first run", "2026-12-04", "2026-12-04 22:00", first), ("4 December, run again on the 14th", "2026-12-04", "2026-12-14 12:00", again),
        ("10 December, at noon", "2026-12-10", "2026-12-10 12:00", noon), ("10 December, at the close", "2026-12-10", "2026-12-10 22:00", close),
        ("21 December, New York's close", "2026-12-21", "2026-12-22 04:30", later)]
TWO = "SELECT * FROM {t} WHERE from_z <= DATE '{d}' AND thru_z > DATE '{d}' AND in_z <= TIMESTAMP '{a}' AND out_z > TIMESTAMP '{a}'"
ONE = "SELECT * FROM {t} WHERE in_z <= TIMESTAMP '{a}' QUALIFY row_number() OVER (PARTITION BY {k} ORDER BY in_z DESC, from_z DESC) = 1"
BROKEN = [("CLOSED AND NOTHING PUT BACK", "2026-12-01", EVER, T1, T10, 1, "NEW", "A", 1, 0, L), ("A DAY LEFT OUT", "2026-12-01", "2026-12-10", T1, OPEN, 1, "NEW", "A", 1, 0, L),
          ("IN FORCE TWICE", "2026-12-01", EVER, T1, OPEN, 1, "NEW", "A", 1, 0, L), ("IN FORCE TWICE", "2026-12-02", EVER, T1, OPEN, 2, "NEW", "A2", 1, 0, L), ("IN AN UNKNOWN BOOK", "2026-12-01", EVER, T1, OPEN, 1, "NEW", "A", 1, 0, "ROME"),
          ("ITS FEE'S ROW LOST", "2026-12-01", EVER, T1, OPEN, 1, "NEW", "A", 0, 1, L), ("ITS FEE FORGOTTEN WHEN IT MOVED", "2026-12-01", EVER, T1, OPEN, 1, "NEW", "A", 0, 0, P)]

LATE = [("ITS ROWS NEVER ARRIVED", "2026-12-01", T1), ("DONE ON THE 14TH AND ITS ROWS NEVER ARRIVED", "2026-12-14", "2026-12-14 09:00"),
        ("DONE ON THE 4TH, ENTERED ON THE 7TH, AND ITS ROWS NEVER ARRIVED", "2026-12-04", "2026-12-07 08:00")]      # a trade, its date, when it was entered

if __name__ == "__main__":
    for name, rule in (("one time", ONE), ("two dates", TWO)):
        print("==== " + name)
        for v, d, a, want in WANT:
            q = lambda t: rule.format(t=t, k=KEY[t], d=d, a=a)
            got = {r[0]: r[1:] for r in c.execute(f"""SELECT v.trade, v.contract, t.n, v.quantity, v.book, s.csa, coalesce(p.owed, 0) FROM ({q("version")}) v LEFT JOIN ({q("terms")}) t USING (contract)
                LEFT JOIN ({q("csa")}) s ON s.book = v.book LEFT JOIN (SELECT trade, sum(amount) FILTER (pay_date > DATE '{d}') AS owed FROM ({q("payment")}) GROUP BY 1) p USING (trade) WHERE v.status <> 'CANCELLED'""").fetchall()}
            bad = [t for t in sorted(set(got) | set(want)) if got.get(t) != want.get(t)]
            print("  %-36s %2d trades, %d read wrongly%s" % (v, len(want), len(bad), ": " + ", ".join(bad) if bad else ""))
    # a trade on the list, done by the day and entered by the time, must have a version; its rows on record may not leave a day out; its book must exist; and its payments must be as many as it counts
    c.executemany("INSERT INTO version VALUES (%s)" % ",".join("?" * 11), BROKEN)
    say("payment", "forgotten fee", "2026-12-01", T1, "ITS FEE FORGOTTEN WHEN IT MOVED", 232396, "2026-12-31")
    c.execute("CREATE TABLE trade AS SELECT trade, min(from_z) AS done, min(in_z) AS entered FROM version GROUP BY 1")
    c.executemany("INSERT INTO trade VALUES (?, ?, ?)", LATE)
    print("==== refused")
    for v, d, a, want in WANT:
        live = f"in_z <= TIMESTAMP '{a}' AND out_z > TIMESTAMP '{a}' AND from_z <= DATE '{d}'"
        r = c.execute(f"""SELECT t.trade, count(v.trade) + (any_value(t.done) > DATE '{d}' OR any_value(t.entered) > TIMESTAMP '{a}')::INT, count(*) FILTER (in_z <= TIMESTAMP '{a}'), count(*) FILTER (in_z <= TIMESTAMP '{a}' AND out_z > TIMESTAMP '{a}'), count(*) FILTER ({live}), count(*) FILTER ({live} AND thru_z > DATE '{d}'),
              coalesce(bool_or(book NOT IN ('LONDON', 'PARIS') OR payments <> coalesce(p.found, 0)) FILTER ({live} AND thru_z > DATE '{d}'), false)
              FROM trade t LEFT JOIN version v USING (trade) LEFT JOIN (SELECT trade, count(*) AS found FROM payment WHERE {live} AND thru_z > DATE '{d}' GROUP BY 1) p USING (trade) GROUP BY 1""").fetchall()
        print("  %-36s %s" % (v, "; ".join(sorted(t for t, n, by, rec, begun, now, lost in r if n == 0 or (by and not rec) or (begun and now != 1) or lost))))
