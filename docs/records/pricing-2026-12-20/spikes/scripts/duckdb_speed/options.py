"""The options spike's SQL by hand: 100,002 caps, swaptions and FX options. VERSIONS: name to (tables, SQL)."""
import os, re
from common import DATA, better, options, ranges_as_tables
from rates import CALENDARS, CURVES, FORWARDS, INDICES, LEGS, MONTHS, PAYS, PERIODS, YEAR_FRACTION

def lit(c):
    s = repr(c); return s.upper() if 'e' in s else s + "E0"
def horner(x, cs):
    e = lit(cs[0])
    for c in cs[1:]: e = "(%s * %s + %s)" % (e, x, lit(c))
    return e
P1=[-2.3763016656650163E-5,-0.005770270296489442,-0.02848174957559851,-0.3250421072470015,0.12837916709551256]
Q1=[-3.960228278775368E-6,1.3249473800432164E-4,0.005081306281875766,0.0650222499887673,0.39791722395915535,1.0]
P2=[2.1531153547440383E-8,0.5641884969886701,8.883149794388377,66.11919063714163,298.6351381974001,881.952221241769,1712.0476126340707,2051.0783778260716,1230.3393547979972]
Q2=[1.0,15.744926110709835,117.6939508913125,537.1811018620099,1621.3895745666903,3290.7992357334597,4362.619090143247,3439.3676741437216,1230.3393548037495]
P3=[0.016315387137302097,0.30532663496123236,0.36034489994980445,0.12578172611122926,0.016083785148742275,6.587491615298378E-4]
Q3=[1.0,2.568520192289822,1.8729528499234604,0.5279051029514285,0.06051834131244132,0.0023352049762686918]
def ncdf(u, a, s):
    """N(x) from u = x / sqrt 2, a = abs(u), s = u * u, all columns"""
    r = "(1.0E0 / %s)" % s
    return ("CASE WHEN {a} <= 0.84375E0 THEN 0.5E0 + 0.5E0 * ({u} + {u} * ({p1} / {q1}))"
            " WHEN {a} <= 4.0E0 THEN CASE WHEN {u} >= 0.0E0 THEN 1.0E0 - 0.5E0 * (exp(-{s}) * ({p2} / {q2})) ELSE 0.5E0 * (exp(-{s}) * ({p2} / {q2})) END"
            " WHEN {a} < 27.0E0 THEN CASE WHEN {u} >= 0.0E0 THEN 1.0E0 - 0.5E0 * {t} ELSE 0.5E0 * {t} END"
            " ELSE CASE WHEN {u} >= 0.0E0 THEN 1.0E0 ELSE 0.0E0 END END").format(u=u, a=a, s=s, p1=horner(s,P1), q1=horner(s,Q1),
            p2=horner(a,P2), q2=horner(a,Q2), t="(exp(-%s) * (0.5641895835477563E0 - %s * (%s / %s)) / %s)" % (s, r, horner(r,P3), horner(r,Q3), a))
def price(src):
    """the undiscounted option value of rows (f, k, w, sd, model), Black or Bachelier"""
    return ("(SELECT *, abs(u1) AS au1, u1 * u1 AS s1, abs(u2) AS au2, u2 * u2 AS s2 FROM (SELECT *, d1 * 0.7071067811865476E0 AS u1,"
            " CASE WHEN model = 'LN' THEN (d1 - w * sd) * 0.7071067811865476E0 END AS u2 FROM (SELECT *, CASE WHEN model = 'LN'"
            " THEN (w * (ln(f / k) + 0.5E0 * sd * sd)) / sd ELSE w * (f - k) / sd END AS d1 FROM %s)))" % src)
VALUE = ("CASE WHEN model = 'LN' THEN w * (f * %s - k * %s) ELSE w * (f - k) * %s + sd * (exp(-s1) * 0.3989422804014327E0) END"
         % (ncdf("u1", "au1", "s1"), ncdf("u2", "au2", "s2"), ncdf("u1", "au1", "s1")))

CAPS = LEGS.replace("{COLUMNS}", "o.k, CAST(o.w AS DOUBLE) AS w, o.vol, o.model,").replace("{JOINS}", "LEFT JOIN caps o ON o.trade = l.trade")
SD = "sqrt((%s - DATE '2026-12-21') / 365.0E0)"
# a coupon: its rate's amount, year fraction and discount factor together (nq), and its forward
PER_DAY = FORWARDS + PAYS + PERIODS + """
cpn AS %s (SELECT p.trade, p.k, p.w, p.vol, p.model, p.kind, p.notional * """ + YEAR_FRACTION + """ * y.df AS nq, p.xi * 100000 + s.k AS fk
  FROM per p JOIN adjm e ON e.mkey = p.e_k JOIN adjm s ON s.mkey = p.s_k JOIN pays y ON y.pkey = p.ri * 100000 + e.k),
flt AS NOT MATERIALIZED (SELECT c.*, f.fwd, f.fixd FROM cpn c LEFT JOIN fwds f ON f.xi * 100000 + f.k = c.fk),
"""
# the same with every coupon looking its own dates up
PER_COUPON = PERIODS + """
raw AS NOT MATERIALIZED (SELECT p.*, p.notional * """ + YEAR_FRACTION + """ AS ny, e.a AS e, s.a AS s FROM per p JOIN adjm e ON e.mkey = p.e_k JOIN adjm s ON s.mkey = p.s_k),
paid AS NOT MATERIALIZED (SELECT r.*, CASE WHEN u.paylag = 0 THEN a.a ELSE b.bt END AS pay, v.cid FROM raw r JOIN rules u ON u.ri = r.ri JOIN cals c ON c.cal = u.paycal JOIN conv o ON o.bdc = u.bdc
  JOIN curves v ON v.curve = CASE WHEN u.ccy = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
  JOIN adjd a ON a.akey = (c.ci * 10 + o.bi) * 100000 + (r.e - DATE '2026-12-01') JOIN bdays b ON b.bk = a.ci * 100000 + a.bn + u.paylag),
cpn AS MATERIALIZED (SELECT p.*, p.ny * g.df AS nq FROM paid p JOIN grid g ON g.gkey = p.cid * 100000 + (p.pay - DATE '2026-12-21') WHERE p.pay > DATE '2026-12-21'),
dated AS NOT MATERIALIZED (SELECT c.*, x.ci, x.bi, x.ieom, x.pcid, a.a AS v, CAST(a.a + to_months(x.tenor) AS DATE) AS v3, b.bt AS fixd FROM cpn c JOIN ixs x ON x.xi = c.xi
  JOIN adjd a ON a.akey = x.ci * 1000000 + (c.s - DATE '2026-12-01') JOIN bdays b ON b.bk = a.ci * 100000 + a.bn - x.fixdays + 1 - a.biz),
matured AS NOT MATERIALIZED (SELECT d.*, CASE WHEN d.ieom = 1 AND j.beom = 1 THEN m.eomb ELSE m.a END AS mat FROM dated d
  JOIN adjd j ON j.akey = d.ci * 1000000 + (d.v - DATE '2026-12-01') JOIN adjd m ON m.akey = (d.ci * 10 + d.bi) * 100000 + (d.v3 - DATE '2026-12-01')),
flt AS MATERIALIZED (SELECT m.trade, m.k, m.w, m.vol, m.model, m.kind, m.nq, m.fixd, (v.df / t.df - 1.0E0) / ((m.mat - m.v) / 360.0E0) AS fwd FROM matured m
  JOIN grid v ON v.gkey = m.pcid * 100000 + (m.v - DATE '2026-12-21') JOIN grid t ON t.gkey = m.pcid * 100000 + (m.mat - DATE '2026-12-21')
  UNION ALL SELECT trade, k, w, vol, model, kind, nq, NULL, NULL FROM cpn WHERE kind = 'FIXED'),
"""
def options_sql(coupons):
    return "WITH " + CALENDARS.strip() + CURVES + MONTHS + INDICES + CAPS + coupons + """
fxr AS (SELECT o.trade, s.spot * f.df / d.df AS f, o.k, CAST(o.w AS DOUBLE) AS w, o.vol * """ + SD % "o.expiry" + """ AS sd, o.notional * d.df AS sc, 'LN' AS model
  FROM fxo o JOIN spots s ON s.pair = o.pair JOIN curves fc ON fc.curve = o.fcurve JOIN curves dc ON dc.curve = o.dcurve
  JOIN grid f ON f.gkey = fc.cid * 100000 + (o.expiry - DATE '2026-12-21') JOIN grid d ON d.gkey = dc.cid * 100000 + (o.expiry - DATE '2026-12-21')),
swo AS (SELECT o.trade, a.fpv / a.ann, o.k, CAST(o.w AS DOUBLE), o.vol * """ + SD % "o.expiry" + """, a.ann, o.model FROM swaptions o
  JOIN (SELECT trade, sum(CASE WHEN kind = 'FIXED' THEN nq END) AS ann, sum(CASE WHEN kind = 'IBOR' THEN nq * fwd END) AS fpv FROM flt WHERE model IS NULL GROUP BY trade) a
    ON a.trade = o.trade),
clt AS (SELECT trade, fwd AS f, k, w, vol * """ + SD % "fixd" + """ AS sd, nq AS sc, model FROM flt WHERE kind = 'IBOR' AND model IS NOT NULL)
SELECT trade, sum(pv) AS npv FROM (
  SELECT trade, sc * (""" + VALUE + ") AS pv FROM " + price("clt") + """ UNION ALL
  SELECT trade, sc * (""" + VALUE + ") AS pv FROM " + price("(SELECT * FROM fxr UNION ALL SELECT * FROM swo)") + """)
GROUP BY trade ORDER BY trade"""

def lite():
    return open(os.path.join(DATA, "opt_duckdb.sql")).read()
def row_test():
    """lite's SQL, but a schedule's row asks its own next date whether it is the first, in place of a window's max"""
    s = lite()
    date = re.search(r"CASE WHEN t55\.eom = 1 AND t55\.ceom = 1 THEN .*? ELSE CAST\(t55\.end_d \+ to_months\(0 - t57\.k \* t55\.months\) AS DATE\) END(?= AS rd)", s).group(0)
    for a, b in ((" AS r_key\n", " AS r_key, %s >= t55.start_d AS more\n" % date.replace("t57.k", "(t57.k + 1)")),
            (", MAX(t61.kk) OVER (PARTITION BY t61.trade, t61.leg) AS km", ""), ("WHERE t64.kk < t64.km OR", "WHERE t64.more OR")):
        assert s.count(a) == 1, a
        s = s.replace(a, b)
    return s
def grouped(sql):
    """lite's SQL, but the window that gives a leg's largest k is a group over the same rows, joined back"""
    end = sql.index(") AS t58\n"); i = end; depth = 1
    while depth:
        i -= 1; depth += (sql[i] == ")") - (sql[i] == "(")
    rows = sql[i + 1:end]
    w = "MAX(t61.kk) OVER (PARTITION BY t61.trade, t61.leg) AS km"; end = sql.index(") AS t64\n")
    assert sql.count(w) == 1
    return (sql[:end].rstrip() + " JOIN (SELECT trade AS gt, leg AS gl, MAX(kk) AS km FROM (" + rows + ") GROUP BY trade, leg) AS tg ON tg.gt = t61.trade AND tg.gl = t61.leg\n" + sql[end:]).replace(", " + w, "")
def not_stored():
    """row_test, with the coupons and the forwards computed at each read instead of stored"""
    s = row_test()
    for t in ("__let6", "__let7"): s = s.replace(t + " AS (", t + " AS NOT MATERIALIZED (")
    return s

def better_erf_once():
    """lite's SQL for the better program, but erf's inner values made columns, once a row, by this file's price()"""
    s = better("options"); i = s.rindex("\nSELECT ") + 1; f = s.index("\nFROM (\n", i)
    rows, alias = re.fullmatch(r"(.*\)) AS (\w+)", s[f + 6:s.rindex("GROUP BY")].strip(), re.S).groups()
    return s[:i] + "SELECT trade, sum(sc * (" + VALUE + ")) AS npv FROM " + price("(SELECT trade, f, k, w, sd, sc, model FROM " + rows + ")") + " GROUP BY trade ORDER BY trade"

VERSIONS = {"lite": (options, lite), "better": (options, lambda: better("options")), "better_erf_once": (options, better_erf_once),
    "lite_tables": (options, lambda: ranges_as_tables(lite())), "better_tables": (options, lambda: ranges_as_tables(better("options"))), "row_test": (options, row_test), "grouped": (options, lambda: grouped(lite())), "not_stored": (options, not_stored),
    "no_window": (options, lambda: options_sql(PER_COUPON)),
    "per_day": (options, lambda: options_sql(PER_DAY % "MATERIALIZED")),
    "split": (options, lambda: options_sql(PER_DAY % "NOT MATERIALIZED"))}
