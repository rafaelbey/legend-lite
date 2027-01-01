"""What the DuckDB speed scripts share: each spike's tables, made as its test makes them, in a fresh in-memory DuckDB
set up as lite's sessions run."""
import os, re
import duckdb
HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "..", "..", "data")

def session(threads):
    c = duckdb.connect()
    c.execute("SET disabled_optimizers = 'projection_pullup'")   # as lite's DuckDB sessions run
    c.execute("SET threads = %d" % threads)
    c.execute("SET enable_progress_bar = false")
    return c

def load(c, file, only=""):
    for line in open(os.path.join(DATA, file)):
        if line.strip() and only in line:
            c.execute(line.strip().rstrip(";"))

def better(name):
    """lite's SQL for the better program pure/<name>.pure (PricingSpikePlanTest writes it)"""
    return open(os.path.join(HERE, "pure", name + ".sql")).read()

RATES = """cals (cal VARCHAR, ci INTEGER); holiday (hcal VARCHAR, hd DATE)
knots (curve VARCHAR, pillar VARCHAR, kd DATE, z DOUBLE); curves (curve VARCHAR, cid INTEGER, interp VARCHAR, extrap VARCHAR)
legs (trade INTEGER, leg INTEGER, dir INTEGER, kind VARCHAR, ccy VARCHAR, notional DOUBLE, start_d DATE, end_d DATE, months INTEGER, cal VARCHAR, bdc VARCHAR, eom INTEGER, paycal VARCHAR, paylag INTEGER, dc VARCHAR, rate DOUBLE, idx VARCHAR, lookback INTEGER, lockout INTEGER, shift INTEGER)
indices (idx VARCHAR, tenor INTEGER, fixdays INTEGER, icl VARCHAR, ibdc VARCHAR, ieom INTEGER, idc VARCHAR, pcurve VARCHAR)
fras (trade INTEGER, fidx VARCHAR, fv DATE, fm DATE, k DOUBLE, notional DOUBLE, dir INTEGER)
deposits (trade INTEGER, ccy VARCHAR, notional DOUBLE, ds DATE, de DATE, k DOUBLE, dc VARCHAR)
scen (sid INTEGER, scurve VARCHAR, spillar VARCHAR, dz DOUBLE)"""
OPTIONS = """spots (pair VARCHAR, spot DOUBLE)
fxo (trade INTEGER, pair VARCHAR, fcurve VARCHAR, dcurve VARCHAR, expiry DATE, k DOUBLE, w INTEGER, notional DOUBLE, vol DOUBLE)
caps (trade INTEGER, k DOUBLE, w INTEGER, vol DOUBLE, model VARCHAR)
swaptions (trade INTEGER, expiry DATE, k DOUBLE, w INTEGER, vol DOUBLE, model VARCHAR)"""

def create(c, tables):
    for t in re.split(r"[;\n]", tables):
        c.execute("CREATE TABLE " + re.sub(r"([A-Z])([,)])", r"\1 NOT NULL\2", t.strip()))

def rates(c):
    create(c, RATES)
    load(c, "lr_data.sql")
    c.execute("DELETE FROM curves")
    c.execute("INSERT INTO curves VALUES ('EUR_D', 1, 'LINEAR_ZERO', 'FLAT_FWD'), ('EUR_3M', 2, 'LINEAR_ZERO', 'FLAT_FWD'), ('USD_D', 3, 'LINEAR_ZERO', 'FLAT_FWD')")

def swaps(c, copies=14286, shards=1, shard=0):
    """copies x 7 swaps, those of one shard, the FRA and the deposit (on shard 0), and the 89 scenarios"""
    rates(c)
    load(c, "risk_scen.sql")
    c.execute("CREATE TEMP TABLE base AS SELECT * FROM legs"); c.execute("DELETE FROM legs")
    c.execute("""INSERT INTO legs SELECT trade + 100 * g, leg, dir, kind, ccy, notional * (1 + (g % 7) * 0.125), start_d + CAST(g % 97 AS INTEGER),
        end_d + CAST(g % 97 AS INTEGER), months, cal, bdc, eom, paycal, paylag, dc, rate + CAST(g % 11 AS DOUBLE) * 0.00006103515625, idx, lookback, lockout, shift
        FROM base, range(0, {}) t(g) WHERE g % {} = {}""".format(copies, shards, shard))
    c.execute("DROP TABLE base")
    if shard: c.execute("DELETE FROM fras"); c.execute("DELETE FROM deposits")

def mixed_swaps(c, n=100002):
    """n swaps that share as little as a real book might: random starts over 3.5 years, 13 tenors, a stub on one in five, and
    about 190 kinds of terms (frequency, day count, calendars, conventions, payment lag, month ends, lookback or lockout)"""
    rates(c)
    load(c, "risk_scen.sql")
    h = lambda salt, m: "CAST(hash(i * 31 + %d) %% %d AS INTEGER)" % (salt, m)
    c.execute("DELETE FROM legs")
    c.execute("""CREATE TEMP TABLE book AS SELECT CAST(i AS INTEGER) + 100 AS trade, %s < 7 AS eur, DATE '2026-12-23' + %s AS s, [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 15, 20][1 + %s] AS y, CASE WHEN %s = 0 THEN %s ELSE 0 END AS stub,
        1e6 * (1 + %s) AS notional, 0.02 + %s * 1e-5 AS rate, CASE WHEN %s = 0 THEN 1 ELSE -1 END AS dir, [12, 12, 6, 6, 3][1 + %s] AS months, ['30_360', '30E_360', 'ACT_360', 'ACT_365F', 'ACT_ACT'][1 + %s] AS dc,
        %s = 0 AS joint, CASE WHEN %s = 0 THEN 'F' ELSE 'MF' END AS bdc, CASE WHEN %s = 0 THEN 1 ELSE 0 END AS eom, 2 * %s AS paylag, %s AS look FROM range(0, %d) r(i)"""
        % (h(1, 10), h(2, 1260), h(3, 13), h(4, 5), h(5, 80) + " + 5", h(6, 50), h(7, 1200), h(8, 2), h(9, 5), h(10, 5), h(11, 3), h(12, 4), h(13, 10), h(14, 2), h(15, 3), n))
    end, cal = "CAST(s + to_years(y) AS DATE) - stub", "CASE WHEN joint THEN 'JOINT' WHEN eur THEN 'TGT' ELSE 'USNY' END"
    c.execute("""INSERT INTO legs SELECT trade, 1, dir, 'FIXED', CASE WHEN eur THEN 'EUR' ELSE 'USD' END, notional, s, {0}, CASE WHEN eur THEN months ELSE 12 END, {1}, bdc, eom, {1}, paylag, dc, rate, '', 0, 0, 0 FROM book
        UNION ALL SELECT trade, 2, -dir, CASE WHEN eur THEN 'IBOR' ELSE 'OIS' END, CASE WHEN eur THEN 'EUR' ELSE 'USD' END, notional, s, {0}, CASE WHEN eur THEN 3 ELSE 12 END, {1}, bdc, eom, {1}, paylag, 'ACT_360',
        CASE WHEN trade % 4 = 0 THEN 0.0005 ELSE 0.0 END, CASE WHEN eur THEN 'E3M' ELSE 'SOFR' END, CASE WHEN NOT eur AND look = 1 THEN 2 ELSE 0 END, CASE WHEN NOT eur AND look = 2 THEN 2 ELSE 0 END, 0 FROM book""".format(end, cal))
    c.execute("DROP TABLE book")

def options(c, copies=7143):
    """copies x 14 options: 5 FX options, 4 caps and floors, 5 swaptions"""
    rates(c)
    create(c, OPTIONS)
    for t in ("legs", "fras", "deposits"): c.execute("DELETE FROM " + t)
    load(c, "opt_data.sql")
    NF, VF, KF = "(1 + CAST(g % 5 AS DOUBLE) * 0.125)", "(1 + CAST(g % 11 AS DOUBLE) * 0.03125)", "CAST(g % 11 AS DOUBLE) * 0.00006103515625"
    T, DAY = "CAST(trade + 1000 * g AS INTEGER)", "{} + CAST(g % 97 AS INTEGER)"
    for t, cols in (("fxo", [T, "pair", "fcurve", "dcurve", DAY.format("expiry"), "k * (1 + CAST(g % 7 AS DOUBLE) * 0.015625)", "w", "notional * " + NF, "vol * " + VF]),
            ("caps", [T, "k + " + KF, "w", "vol * " + VF, "model"]),
            ("swaptions", [T, DAY.format("expiry"), "k + " + KF, "w", "vol * " + VF, "model"]),
            ("legs", [T, "leg", "dir", "kind", "ccy", "notional * " + NF, DAY.format("start_d"), DAY.format("end_d"), "months", "cal", "bdc", "eom", "paycal", "paylag",
                "dc", "CASE WHEN kind = 'FIXED' THEN rate + " + KF + " ELSE rate END", "idx", "lookback", "lockout", "shift"])):
        c.execute("CREATE TEMP TABLE base AS SELECT * FROM " + t); c.execute("DELETE FROM " + t)
        c.execute("INSERT INTO %s SELECT %s FROM base, range(0, %d) gen(g)" % (t, ", ".join(cols), copies))
        c.execute("DROP TABLE base")

def one(c):
    c.execute("CREATE TABLE one (x INTEGER NOT NULL)"); c.execute("INSERT INTO one VALUES (1)")

def strikes(c, lo, hi, n=100):
    c.execute("CREATE TABLE trades (trade INTEGER NOT NULL, k DOUBLE NOT NULL)")
    c.execute("INSERT INTO trades VALUES " + ", ".join("(%d, %r)" % (i, lo + (hi - lo) * i / (n - 1)) for i in range(n)))
    one(c)
def asian_one(c):   # one's twin: bench.py compares the versions that name the same tables
    one(c)

def ranges_as_tables(sql):
    """lite's SQL with every range written as the table function, not as an unnested list: what lite could write"""
    parts, at = [], 0
    for m in re.finditer(r"CROSS JOIN LATERAL \(\s*SELECT UNNEST\(range\(", sql):
        end, depth = m.end(), 1   # the end of range's own arguments
        while depth: depth += (sql[end] == "(") - (sql[end] == ")"); end += 1
        tail = re.match(r"\) AS (\w+)\s*\) AS (\w+)", sql[end:])
        parts += [sql[at:m.start()], "CROSS JOIN range(", sql[m.end():end], " AS %s(%s)" % (tail[2], tail[1])]
        at = end + tail.end()
    new = "".join(parts) + sql[at:]
    assert parts and "UNNEST" not in new
    return new

def unguarded(sql):
    """lite's SQL without its checks for a zero divisor: a measurement of what they cost, since each check reads the
    divisor once more"""
    mark = " = 0 THEN error(chr(31) || ("
    while mark in sql:
        end = sql.index(mark); i = end; depth = 0
        while not (depth == 0 and sql.startswith("WHEN ", i)):   # back to the check's own WHEN
            i -= 1
            depth += (sql[i] == ")") - (sql[i] == "(")
        els = sql.index(" || chr(31)) ", end) + len(" || chr(31)) ")
        if sql.startswith("ELSE ", els) and sql[:i].endswith("CASE "):   # CASE WHEN d = 0 THEN .. ELSE x END is x
            j = els + 5; depth = 0; k = j; case = 0
            while True:
                depth += (sql[k] == "(") - (sql[k] == ")")
                case += sql.startswith("CASE ", k) and depth == 0
                if depth == 0 and sql.startswith(" END", k):
                    if case == 0: break
                    case -= 1
                k += 1
            sql = sql[:i - 5] + "(" + sql[j:k] + ")" + sql[k + 4:]
        else:   # one WHEN among others
            sql = sql[:i] + sql[els:]
    return sql

def puts(c):
    strikes(c, 80.0, 120.0)
def swaptions(c):
    strikes(c, 0.02, 0.04)
