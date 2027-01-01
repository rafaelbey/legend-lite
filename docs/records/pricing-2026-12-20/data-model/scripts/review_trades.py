"""41 more kinds of trade, from the trader's review, each entered in the PROPOSED columns by hand and priced from them alone,
as trades.py does, but with fixings: trades under way, coupons paid around the valuation day, accrual calendars unlike
the index's, odd rolls, FRAs.  Then 19 things that happen to a trade: bought at a price, ended, part-ended, changed,
cleared, assigned, shared out, or with a row lost.  The truth is QuantLib's own coupons on dates written out here, or a formula where QuantLib
has none or approximates.  usage: review_trades.py   (needs QuantLib 1.44.1)"""
import math
from collections import Counter
import QuantLib as ql
import trades as T
from trades import D, DC, BDC, CV, IX, CALS, CCY, Refused, boundaries, qindex

E, U, G, A = "EUR", "USD", "GBP", "AUD"
CALS["NYBANK"] = ql.UnitedStates(ql.UnitedStates.FederalReserve)        # New York bank days: open on Good Friday
CV["AUD3M"] = T.curve(.0425, .0020)
IX["BBSW3M"] = ("AUD3M", 3, 0, "SYDNEY", "MF", True, "ACT/365F")
TGT, NY = CALS["TARGET"], CALS["USNY"]
VERSION_1 = ("END", "START_DISCOUNTED")     # the payment timings version 1 prices


def read_contract(rows, fx):
    """The value of a contract from its rows.  30E/360 (ISDA) reads the contract's last date, not a payout's own."""
    ends = [CALS[r["cal"]].adjust(r["end"], BDC[r["ebdc"]]) for r in rows if r["kind"] != "AMOUNT"]
    return sum(read_row(r, fx, max(ends) if ends else None) for r in rows)


def read_row(r, fx, last):
    df, pcal, cal, vd = CV[r["ccy"]].discount, CALS[r["pcal"]], CALS[r["cal"]], T.VD
    if r["timing"] not in VERSION_1:
        raise Refused("the timing " + r["timing"])
    if r["kind"] == "AMOUNT":
        d = pcal.adjust(r["start"], BDC[r["pbdc"]])
        return r["dir"] * r["n"] * df(d) if d > vd else 0.0
    raw = boundaries(r)
    ds = [cal.adjust(d, BDC[r["sbdc"] if i == 0 else r["ebdc"] if i == len(raw) - 1 else r["bdc"]]) for i, d in enumerate(raw)]
    dcc = ql.Thirty360(ql.Thirty360.ISDA, last) if r["dc"] == "30E/360 ISDA" else DC[r["dc"]]
    pv = 0.0
    for s, e in zip(ds, ds[1:]):
        tau, pay = dcc.yearFraction(s, e), pcal.advance(e, r["lag"], ql.Days, BDC[r["pbdc"]])
        if r["index"] is None:
            amt = r["fixed"] * tau
        elif (s if r["timing"] == "START_DISCOUNTED" else pay) <= vd:
            continue
        elif IX[r["index"]][1]:                                         # a term rate
            c, m, own, ic, ib, eom, idc = IX[r["index"]]
            ical, P = CALS[ic], CV[c].discount
            f = ical.advance(s, -r["fixdays"], ql.Days, ql.Preceding)
            k = fx.get((r["index"], f.ISO())) if f <= vd else None
            if k is None:
                if f < vd:
                    raise Refused("MISSING_FIXING " + f.ISO())
                v = ical.advance(f, own, ql.Days); mt = ical.advance(v, ql.Period(m, ql.Months), BDC[ib], eom)
                k = (P(v) / P(mt) - 1) / DC[idc].yearFraction(v, mt)
            if r["timing"] == "START_DISCOUNTED":
                pv += r["dir"] * r["n"] * tau * (k - r["fixed"]) / (1 + tau * k) * df(s)
                continue
            amt = (k + r["spread"]) * tau
        else:                                                           # an overnight rate, day by day
            c, _, _, ic, _, _, idc = IX[r["index"]]
            ical, P, yf = CALS[ic], CV[c].discount, DC[idc].yearFraction
            days = [s] + list(ical.businessDayList(s + 1, e - 1)) + [e]
            n, g, back = len(days) - 1, 1.0, lambda d: ical.advance(d, -r["lookback"], ql.Days)
            for j in range(n):
                o = days[min(j, n - 1 - r["lockout"])]
                f = back(o if r["shift"] else ical.adjust(o, ql.Preceding))     # a first day with no fixing takes the one before
                k = fx.get((r["index"], f.ISO())) if f <= vd else None
                if k is None:
                    if f < vd:
                        raise Refused("MISSING_FIXING " + f.ISO())
                    f1 = ical.advance(f, 1, ql.Days); k = (P(f) / P(f1) - 1) / yf(f, f1)
                g *= 1 + k * (yf(back(days[j]), back(days[j + 1])) if r["shift"] else yf(days[j], days[j + 1]))
            amt = ((g - 1) / (yf(back(s), back(e)) if r["shift"] else yf(s, e)) + r["spread"]) * tau
        if pay > vd:
            pv += r["dir"] * r["n"] * amt * df(pay)
    return pv


def row(dir, kind, ccy, start, end, freq, cal, dc, fixed=None, index=None, spread=0.0, bdc="MF", sbdc=None, ebdc=None, pbdc=None, pcal=None,
        lag=0, roll="DAY", day=None, first=None, last=None, lookback=0, shift=False, lockout=0, fixdays=None, n=1e7, timing="END"):
    unit, length = ("TERM", 0) if freq == "TERM" else ("WEEK", int(freq[:-1])) if freq.endswith("W") else ("MONTH", int(freq[:-1]))
    return dict(dir=dir, kind=kind, ccy=ccy, n=n, start=D(start), end=D(end), first=D(first or start), last=D(last or end), unit=unit, length=length,
                cal=cal, bdc=bdc, sbdc=sbdc or bdc, ebdc=ebdc or bdc, pbdc=pbdc or bdc, pcal=pcal or cal, lag=lag, dc=dc, fixed=fixed, index=index,
                spread=spread, roll=roll, day=day or D(end).dayOfMonth(), lookback=lookback, shift=shift, lockout=lockout, timing=timing,
                fixdays=fixdays if fixdays is not None else IX[index][2] if index else None)


# ---- the truth ---------------------------------------------------------------------------------------------------------
def pv(flows, ccy): return sum(a * CV[ccy].discount(d) for d, a in flows if d > T.VD)
def pairs(ds): return list(zip(ds, ds[1:]))
def adj(cal, conv, *ds): return [CALS[cal].adjust(D(x), BDC[conv]) for x in ds]
def pay(cal, ds, lag=0, conv="MF"): return [CALS[cal].advance(d, lag, ql.Days, BDC[conv]) for d in ds[1:]]


def sched(a, b, per, cal, conv="MF"):
    return list(ql.Schedule(D(a), D(b), ql.Period(per), CALS[cal], BDC[conv], BDC[conv], ql.DateGeneration.Backward, False))


def fixed(ds, pays, k, dc, last=None):
    c = ql.Thirty360(ql.Thirty360.ISDA, last) if last else DC[dc]
    return [(p, 1e7 * k * c.yearFraction(s, e)) for (s, e), p in zip(pairs(ds), pays)]


def term(ds, pays, ix, dc, spread=0.0):
    return [(p, ql.IborLeg(nominals=[1e7], schedule=ql.Schedule([s, e]), index=qindex(ix), paymentDayCounter=DC[dc], spreads=[spread], paymentLag=0,
                           paymentConvention=ql.Unadjusted, paymentCalendar=ql.NullCalendar(), withIndexedCoupons=True, fixingDays=[IX[ix][2]])[0].amount())
            for (s, e), p in zip(pairs(ds), pays) if p > T.VD]


def overnight(ds, pays, ix, dc, spread=0.0, lookback=0, lockout=0, shift=False):
    kw = dict(lookbackDays=lookback) if lookback else {}
    return [(p, ql.OvernightLeg(nominals=[1e7], schedule=ql.Schedule([s, e]), index=qindex(ix), paymentDayCounter=DC[dc], spreads=[spread], paymentLag=0,
                                paymentConvention=ql.Unadjusted, paymentCalendar=ql.NullCalendar(), lockoutDays=lockout, applyObservationShift=shift, **kw)[0].amount())
            for (s, e), p in zip(pairs(ds), pays) if p > T.VD]


def sofr(a, b):
    """Every SOFR day in [a, b]: a base rate, a wiggle, and a jump on each month's last day, as repo has."""
    return {("SOFR", d.ISO()): round(.0380 + .0002 * math.sin(d.serialNumber()) + (.0012 if NY.advance(d, 1, ql.Days).month() != d.month() else 0), 6)
            for d in NY.businessDayList(D(a), D(b))}


def at(day):
    """Move the valuation day and rebuild the curves from it."""
    T.VD = day; ql.Settings.instance().evaluationDate = day
    for k, (b, s) in {"EUR": (.0200, .0060), "EUR3M": (.0225, .0055), "EUR6M": (.0235, .0052), "USD": (.0380, -.0040), "USD3M": (.0392, -.0040),
                      "GBP": (.0370, .0030), "AUD": (.0410, .0020), "AUD3M": (.0425, .0020)}.items():
        CV[k] = T.curve(b, s)


OUT, NOTES = [], []


def go(name, truth, rows, fx={}):
    """truth is a function, so that QuantLib sees this trade's fixings and no other's."""
    ql.IndexManager.instance().clearHistories()
    for (ix, d), v in fx.items():
        qindex(ix).addFixing(D(d), v, True)
    t = truth()
    try:
        got = read_contract(rows, fx); OUT.append((name, t, got, "exact" if abs(got - t) < 1e-3 else "WRONG"))
    except Refused as x:
        OUT.append((name, t, None, "REFUSED: %s" % x))


def fra(F, K, tau, d, ccy): return 1e7 * tau * (F - K) / (1 + tau * F) * CV[ccy].discount(d)


at(ql.Date(21, 12, 2026))
# ---- rolls and dates ---------------------------------------------------------------------------------------------------
for d, s in (("30th, through February", "2027-05-30"), ("29th, through leap and plain Februaries", "2027-05-29")):
    ds = sched(s, "2032" + s[4:], "3M", "TARGET")
    go("rolls on the " + d, lambda: -pv(fixed(ds, pay("TARGET", ds), .026, "ACT/360"), E), [row(-1, "FIXED", E, s, "2032" + s[4:], "3M", "TARGET", "ACT/360", fixed=.026)])
ds = sched("2027-01-31", "2032-01-31", "3M", "TARGET")
go("rolls on the 31st", lambda: pv(term(ds, pay("TARGET", ds), "E3M", "ACT/360"), E), [row(1, "TERM", E, "2027-01-31", "2032-01-31", "3M", "TARGET", "ACT/360", index="E3M")])
ds = adj("TARGET", "MF", "2027-08-30", "2028-02-29", "2028-08-30", "2029-02-28", "2029-08-30", "2030-02-28", "2030-08-30", "2031-02-28", "2031-08-30", "2032-02-29")
go("rolls on the 30th, ends 29 February", lambda: -pv(fixed(ds, pay("TARGET", ds), .026, "30E/360"), E), [row(-1, "FIXED", E, "2027-08-30", "2032-02-29", "6M", "TARGET", "30E/360", fixed=.026, day=30)])
ME = ("2027-01-31", "2027-07-31", "2028-01-31", "2028-07-31", "2029-01-31", "2029-07-31", "2030-01-31")
ds = adj("TARGET", "MF", *ME)
go("month end, from the end of January", lambda: pv(term(ds, pay("TARGET", ds), "E6M", "ACT/360"), E), [row(1, "TERM", E, ME[0], ME[-1], "6M", "TARGET", "ACT/360", index="E6M", roll="EOM")])
ds2 = adj("TARGET", "F", *ME)
go("month end, moved to the next open day", lambda: -pv(fixed(ds2, pay("TARGET", ds2, 0, "F"), .026, "ACT/360"), E), [row(-1, "FIXED", E, ME[0], ME[-1], "6M", "TARGET", "ACT/360", fixed=.026, bdc="F", roll="EOM")])
go("month end, its start printed already moved (29 January)", lambda: pv(term(ds, pay("TARGET", ds), "E6M", "ACT/360"), E), [row(1, "TERM", E, "2027-01-29", ME[-1], "6M", "TARGET", "ACT/360", index="E6M", roll="EOM")])
imm = [NY.adjust(ql.Date.nthWeekday(3, ql.Wednesday, m, y), ql.ModifiedFollowing) for y in (2027, 2028, 2029) for m in (3, 6, 9, 12)][:11]
ds3 = [D("2026-12-23")] + imm
go("spot start to the first IMM date, then IMM", lambda: pv(term(ds3, pay("USNY", ds3), "TSOFR3M", "ACT/360"), U), [row(1, "TERM", U, "2026-12-23", imm[-1].ISO(), "3M", "USNY", "ACT/360", index="TSOFR3M", roll="IMM", first="2027-03-17")])
ds4 = [D("2027-01-04")] + [NY.adjust(D("2027-01-20") + 28 * k, ql.Following) for k in range(27)]
go("28-day periods, a short first one", lambda: -pv(fixed(ds4, pay("USNY", ds4, 0, "F"), .0375, "ACT/360"), U), [row(-1, "FIXED", U, "2027-01-04", (D("2027-01-20") + 28 * 26).ISO(), "4W", "USNY", "ACT/360", fixed=.0375, bdc="F", first="2027-01-20")])
a, b = sched("2027-01-12", "2034-01-12", "6M", "TARGET+USNY"), sched("2027-01-12", "2034-01-12", "3M", "TARGET")
go("legs with their own calendars, lags and frequencies", lambda: -pv(fixed(a, pay("TARGET+USNY", a, 2), .0262, "30/360"), E) + pv(term(b, pay("TARGET", b, 1), "E3M", "ACT/360", .0004), E),
   [row(-1, "FIXED", E, "2027-01-12", "2034-01-12", "6M", "TARGET+USNY", "30/360", fixed=.0262, lag=2), row(1, "TERM", E, "2027-01-12", "2034-01-12", "3M", "TARGET", "ACT/360", index="E3M", spread=.0004, lag=1)])
FEB = ("2027-02-28", "2027-08-31", "2028-02-29", "2028-08-31", "2029-02-28", "2029-08-31", "2030-02-28", "2030-08-31", "2031-02-28")
f = adj("TARGET", "U", *FEB); fp = pay("TARGET", f, 0, "F")
feb = dict(cal="TARGET", dc="30E/360 ISDA", bdc="U", pbdc="F", roll="EOM", freq="6M")
go("30E/360 (ISDA), ends on the last day of February", lambda: pv(fixed(f, fp, .031, None, f[-1]), E), [row(1, "FIXED", E, FEB[0], FEB[-1], fixed=.031, **feb)])
go("  the same, 3% then 4%, booked as two payouts", lambda: pv(fixed(f[:5], fp[:4], .03, None, f[-1]) + fixed(f[4:], fp[4:], .04, None, f[-1]), E),
   [row(1, "FIXED", E, FEB[0], FEB[4], fixed=.03, **feb), row(1, "FIXED", E, FEB[4], FEB[-1], fixed=.04, **feb)])
g = [D("2027-05-15"), D("2027-11-15"), D("2028-05-15"), D("2028-11-15")]
go("accrual ends on a Saturday, paid 2 open days later", lambda: -pv(fixed(g, pay("USNY", g, 2, "F"), .037, "ACT/360"), U), [row(-1, "FIXED", U, "2027-05-15", "2028-11-15", "6M", "USNY", "ACT/360", fixed=.037, bdc="U", pbdc="F", lag=2)])
# ---- overnight rates ---------------------------------------------------------------------------------------------------
h = sched("2027-01-06", "2029-01-06", "3M", "USNY")
go("SOFR, a 5-day lookback and a lock-out together", lambda: pv(overnight(h, pay("USNY", h), "SOFR", "ACT/360", lookback=5, lockout=2), U), [row(1, "ON", U, "2027-01-06", "2029-01-06", "3M", "USNY", "ACT/360", index="SOFR", lookback=5, lockout=2)])
j = sched("2027-01-15", "2031-01-15", "3M", "GBLO")
go("SONIA, 5-day lookback, no shift", lambda: pv(overnight(j, pay("GBLO", j), "SONIA", "ACT/365F", .0120, lookback=5), G), [row(1, "ON", G, "2027-01-15", "2031-01-15", "3M", "GBLO", "ACT/365F", index="SONIA", spread=.0120, lookback=5)])
k = sched("2027-01-15", "2030-01-15", "6M", "USNY")
go("SOFR shifted 2 days, its coupon on 30/360", lambda: pv(overnight(k, pay("USNY", k, 2), "SOFR", "30/360", .001, lookback=2, shift=True), U), [row(1, "ON", U, "2027-01-15", "2030-01-15", "6M", "USNY", "30/360", index="SOFR", spread=.001, lookback=2, shift=True, lag=2)])
l = [D("2027-01-28"), D("2027-03-18")]; lp = [NY.advance(l[1], 2, ql.Days)]
go("one period between two central-bank dates", lambda: -pv(fixed(l, lp, .0385, "ACT/360"), U) + pv(overnight(l, lp, "SOFR", "ACT/360"), U),
   [row(-1, "FIXED", U, "2027-01-28", "2027-03-18", "TERM", "USNY", "ACT/360", fixed=.0385, lag=2), row(1, "ON", U, "2027-01-28", "2027-03-18", "TERM", "USNY", "ACT/360", index="SOFR", lag=2)])
# ---- deposits and FRAs -------------------------------------------------------------------------------------------------
y0, y1 = D("2027-12-15"), D("2028-03-15")
for dc in ("ACT/365F", "ACT/ACT"):
    go("deposit over a leap year's start, " + dc, lambda: pv([(y0, -1e7), (y1, 1e7 * (1 + .0405 * DC[dc].yearFraction(y0, y1)))], G),
       [row(-1, "AMOUNT", G, "2027-12-15", "2027-12-15", "TERM", "GBLO", dc), row(1, "FIXED", G, "2027-12-15", "2028-03-15", "TERM", "GBLO", dc, fixed=.0405), row(1, "AMOUNT", G, "2028-03-15", "2028-03-15", "TERM", "GBLO", dc)])
go("deposit under way", lambda: pv([(D("2027-02-02"), 1e7 * (1 + .0212 * 92 / 360))], E),
   [row(-1, "AMOUNT", E, "2026-11-02", "2026-11-02", "TERM", "TARGET", "ACT/360"), row(1, "FIXED", E, "2026-11-02", "2027-02-02", "TERM", "TARGET", "ACT/360", fixed=.0212), row(1, "AMOUNT", E, "2027-02-02", "2027-02-02", "TERM", "TARGET", "ACT/360")])
ff = lambda ix, d: qindex(ix).fixing(qindex(ix).fixingDate(d))
for nm, s, e in (("FRA from one IMM date to the next", "2027-03-17", "2027-06-16"), ("4-month FRA on the 3-month rate", "2027-03-23", "2027-07-23")):
    go(nm, lambda: fra(ff("E3M", D(s)), .020, (D(e) - D(s)) / 360, D(s), E), [row(1, "FRA", E, s, e, "TERM", "TARGET", "ACT/360", fixed=.020, index="E3M", timing="START_DISCOUNTED")])
    q = ql.ForwardRateAgreement(qindex("E3M"), D(s), D(e), ql.Position.Long, .020, 1e7, CV[E]).NPV()
    NOTES.append("%s: QuantLib's own FRA, given both dates, has %.2f, which is %.2f out" % (nm, q, q - OUT[-1][1]))
s, e = D("2027-03-22"), D("2027-06-22"); t = (e - s) / 365
go("Australian FRA, 100bp under the forward", lambda: 1e7 * (1 / (1 + (ff("BBSW3M", s) - .01) * t) - 1 / (1 + ff("BBSW3M", s) * t)) * CV[A].discount(s),
   [row(1, "FRA", A, "2027-03-22", "2027-06-22", "TERM", "SYDNEY", "ACT/365F", fixed=.0325, index="BBSW3M", timing="START_DISCOUNTED_AFMA")])
# ---- trades under way --------------------------------------------------------------------------------------------------
m = sched("2026-09-23", "2029-09-23", "12M", "USNY"); fx = sofr("2026-08-03", "2026-12-18")
R = dict(dir=1, kind="ON", ccy=U, start="2026-09-23", end="2029-09-23", freq="12M", cal="USNY", dc="ACT/360", index="SOFR")
for nm, kw, lag, f0 in (("SOFR swap 3 months old, Friday's the last fixing known", {}, 2, fx), ("  with today's fixing known", {}, 2, {**fx, ("SOFR", "2026-12-21"): .0391}),
                        ("  with a 5-day lookback, no shift", dict(lookback=5), 0, fx), ("  with a 5-day shift", dict(lookback=5, shift=True), 0, fx), ("  with a lock-out", dict(lockout=2), 0, fx)):
    go(nm, lambda: pv(overnight(m, pay("USNY", m, lag), "SOFR", "ACT/360", **kw), U), [row(lag=lag, **R, **kw)], f0)
f6 = sofr("2026-05-01", "2026-12-18")
for nm, d in (("coupon that ended on Friday and is paid tomorrow", "18"), ("coupon paid today: not counted", "17")):
    o = sched("2026-06-" + d, "2028-06-" + d, "6M", "USNY")
    go(nm, lambda: pv(overnight(o, pay("USNY", o, 2), "SOFR", "ACT/360"), U), [row(1, "ON", U, "2026-06-" + d, "2028-06-" + d, "6M", "USNY", "ACT/360", index="SOFR", lag=2)], f6)
q = sched("2026-09-23", "2028-09-23", "3M", "TARGET"); fe = {("E3M", "2026-09-21"): .0221}
for nm, f0 in (("EURIBOR leg, today's fixing out", {**fe, ("E3M", "2026-12-21"): .0234}), ("EURIBOR leg, today's fixing not out yet", fe)):
    go(nm, lambda: pv(term(q, pay("TARGET", q), "E3M", "ACT/360", .001), E), [row(1, "TERM", E, "2026-09-23", "2028-09-23", "3M", "TARGET", "ACT/360", index="E3M", spread=.001)], f0)
f3 = {("E3M", "2026-12-18"): .0229, ("E3M", "2026-12-17"): .0228}
go("FRA fixed on Friday, settles tomorrow", lambda: fra(.0229, .021, 90 / 360, D("2026-12-22"), E), [row(1, "FRA", E, "2026-12-22", "2027-03-22", "TERM", "TARGET", "ACT/360", fixed=.021, index="E3M", timing="START_DISCOUNTED")], f3)
go("FRA that settles today: not counted", lambda: 0.0, [row(1, "FRA", E, "2026-12-21", "2027-03-22", "TERM", "TARGET", "ACT/360", fixed=.021, index="E3M", timing="START_DISCOUNTED")], f3)
# ---- rates below zero --------------------------------------------------------------------------------------------------
CV["EUR"], CV["EUR6M"], CV["EUR3M"] = T.curve(-.0060, .0030), T.curve(-.0055, .0030), T.curve(-.0058, .0030)
u, w = sched("2026-12-23", "2033-12-23", "12M", "TARGET"), sched("2026-12-23", "2033-12-23", "6M", "TARGET")
go("7-year EURIBOR swap, rates below zero", lambda: -pv(fixed(u, pay("TARGET", u), -.0035, "30/360"), E) + pv(term(w, pay("TARGET", w), "E6M", "ACT/360"), E),
   [row(-1, "FIXED", E, "2026-12-23", "2033-12-23", "12M", "TARGET", "30/360", fixed=-.0035), row(1, "TERM", E, "2026-12-23", "2033-12-23", "6M", "TARGET", "ACT/360", index="E6M")])
go("FRA sold, rates below zero", lambda: -fra(ff("E3M", D("2027-03-23")), -.002, 92 / 360, D("2027-03-23"), E), [row(-1, "FRA", E, "2027-03-23", "2027-06-23", "TERM", "TARGET", "ACT/360", fixed=-.002, index="E3M", timing="START_DISCOUNTED")])
at(ql.Date(21, 12, 2026))
# ---- an accrual calendar unlike the index's ----------------------------------------------------------------------------
x = sched("2027-02-15", "2031-02-15", "6M", "TARGET+USNY")
go("EURIBOR leg accruing on two cities' calendar", lambda: pv(term(x, pay("TARGET+USNY", x), "E6M", "ACT/360"), E), [row(1, "TERM", E, "2027-02-15", "2031-02-15", "6M", "TARGET+USNY", "ACT/360", index="E6M")])
z = sched("2027-03-26", "2030-03-26", "6M", "NYBANK"); GF = dict(dir=1, kind="ON", ccy=U, start="2027-03-26", end="2030-03-26", freq="6M", cal="NYBANK", dc="ACT/360", index="SOFR", lag=2)
go("SOFR on bank days, starts on Good Friday, all to come", lambda: pv(overnight(z, pay("NYBANK", z, 2), "SOFR", "ACT/360"), U), [row(**GF)])
at(ql.Date(5, 4, 2027)); fx = sofr("2027-01-04", "2027-04-02")
go("  the same on 5 April, its first fixings known", lambda: pv(overnight(z, pay("NYBANK", z, 2), "SOFR", "ACT/360"), U), [row(**GF)], fx)
go("  the same with a 5-day lookback", lambda: pv(overnight(z, pay("NYBANK", z, 2), "SOFR", "ACT/360", lookback=5), U), [row(lookback=5, **GF)], fx)
at(ql.Date(20, 9, 2027)); fx = sofr("2027-04-01", "2027-09-17")
v = [D(d) for d in ("2027-08-01", "2028-02-01", "2028-08-01", "2029-02-01", "2029-08-01")]
go("SOFR leg matched to a bond, starts on a Sunday", lambda: pv(overnight(v, pay("USNY", v, 0, "F"), "SOFR", "ACT/360"), U), [row(1, "ON", U, "2027-08-01", "2029-08-01", "6M", "USNY", "ACT/360", index="SOFR", bdc="U", pbdc="F")], fx)

# ---- a trade's life: value = side x quantity x contract, plus the trade's own payments still to come ------------------------
at(ql.Date(21, 12, 2026)); fx = sofr("2025-06-02", "2026-12-18")
SIGN, CONTRACTS, TRADES = {"BUY": 1, "SELL": -1}, {}, len(OUT)


def contract(name, rows, count=None, flag=False): CONTRACTS[name] = (len(rows) if count is None else count, flag, rows); return name


def trade(side, quantity, name, payments=(), count=None):
    """What a trade's version says, and the trade's payments so far: (day, amount), positive where we receive it."""
    n, flag, rows = CONTRACTS[name]
    if flag: raise Refused("a term the tables do not hold")
    if len(rows) != n: raise Refused("%d rows where the terms count %d" % (len(rows), n))
    if len(payments) != (len(payments) if count is None else count): raise Refused("%d payments where the version counts %d" % (len(payments), count))
    return SIGN[side] * quantity * read_contract(rows, fx) + sum(a * CV[U].discount(D(d)) for d, a in payments if D(d) > T.VD)


def life(name, truth, *trades):
    ql.IndexManager.instance().clearHistories()
    for (ix, d), v in fx.items(): qindex(ix).addFixing(D(d), v, True)
    t = truth()
    try:
        got = sum(trade(*x) for x in trades); OUT.append((name, t, got, "exact" if abs(got - t) < 1e-3 else "WRONG"))
    except Refused as x:
        OUT.append((name, t, None, "REFUSED: %s" % x))


def swap(k, a, b, freq, **kw):          # as its buyer sees it: pays fixed, receives SOFR
    return [row(-1, "FIXED", U, a, b, freq, "USNY", "ACT/360", fixed=k, lag=2, **kw), row(1, "ON", U, a, b, freq, "USNY", "ACT/360", index="SOFR", lag=2, **kw)]


def flows(k, a, b, freq):               # QuantLib's, the coupons still to be paid
    ds = sched(a, b, freq, "USNY"); p = pay("USNY", ds, 2)
    return [(d, -x) for d, x in fixed(ds, p, k, "ACT/360") if d > T.VD] + overnight(ds, p, "SOFR", "ACT/360")


ten, S, L5 = ("2026-12-23", "2036-12-23", "12M"), ("2026-09-23", "2031-09-23", "6M"), ("2025-06-18", "2030-06-18", "6M")
contract("ten years", swap(.03, *ten)); contract("shared", swap(.03, *S)); contract("under way", swap(.03, *L5))
ql.IndexManager.instance().clearHistories()
for (ix, d), v in fx.items(): qindex(ix).addFixing(D(d), v, True)
P = lambda d: CV[U].discount(D(d))
worth = {n: pv(flows(.03, *x), U) for n, x in (("ten years", ten), ("shared", S), ("under way", L5))}
earned = sum(a for d, a in flows(.03, *L5) if d == D("2026-12-22"))                 # last week's coupon, paid tomorrow
rest = (worth["under way"] - earned * P("2026-12-22")) / P("2026-12-23")            # a fair fee for what follows it
life("10-year 3% payer bought today at its value", lambda: 0.0, ("BUY", 1, "ten years", [("2026-12-23", -worth["ten years"] / P("2026-12-23"))]))
life("  the same, sold", lambda: 0.0, ("SELL", 1, "ten years", [("2026-12-23", worth["ten years"] / P("2026-12-23"))]))
life("one contract in two of the group's books", lambda: 0.0, ("BUY", 1, "shared"), ("SELL", 1, "shared"))
life("sold to a client and cleared; the client ends it today: ours at the clearing house", lambda: pv(flows(.03, *S), U), ("BUY", 1, "shared"))
life("  and the client's, for an all-in fee, in its first period", lambda: -worth["shared"], ("SELL", 0, "shared", [("2026-12-23", -worth["shared"] / P("2026-12-23"))]))
life("ended today, last week's coupon still to be paid", lambda: pv(flows(.03, *L5), U), ("BUY", 0, "under way", [("2026-12-22", earned), ("2026-12-23", rest)]))
life("  40% of it ended today", lambda: pv(flows(.03, *L5), U), ("BUY", .6, "under way", [("2026-12-22", .4 * earned), ("2026-12-23", .4 * rest)]))
contract("ends in March", swap(.03, "2026-09-23", "2027-03-23", "6M"))
life("agreed today to end on 23 March 2027", lambda: pv(flows(.03, "2026-09-23", "2027-03-23", "6M"), U), ("BUY", 1, "ends in March"))
a35 = swap(.03, "2026-09-23", "2027-03-23", "6M")[:1] + swap(.035, "2027-03-23", "2031-09-23", "6M")[:1] + swap(.03, *S)[1:]
contract("3.5% from March", a35)
life("agreed today: 3.5% from 23 March 2027", lambda: pv(flows(.03, *S), U) - .005 * sum(1e7 * DC["ACT/360"].yearFraction(s, e) * CV[U].discount(p) for (s, e), p in
     zip(pairs(sched("2027-03-23", "2031-09-23", "6M", "USNY")), pay("USNY", sched("2027-03-23", "2031-09-23", "6M", "USNY"), 2))), ("BUY", 1, "3.5% from March"))
contract("40% less from March", swap(.03, *S), flag=True)
life("agreed today to end 40% on 23 March 2027", lambda: sum(x * CV[U].discount(d) * (1 if d <= D("2027-03-25") else .6) for d, x in flows(.03, *S)), ("BUY", 1, "40% less from March"))
contract("two years", swap(.036, "2026-12-23", "2028-12-23", "12M"))
life("a steepener, as its two trades", lambda: -4.8 * pv(flows(.036, "2026-12-23", "2028-12-23", "12M"), U) + worth["ten years"], ("SELL", 4.8, "two years"), ("BUY", 1, "ten years"))
life("a block, given today to two funds", lambda: pv(flows(.03, *ten), U), ("BUY", 0, "ten years"), ("BUY", .3, "ten years"), ("BUY", .7, "ten years"))
life("we step into it today at a fair fee; last week's coupon stays with the bank that leaves", lambda: 0.0, ("BUY", 1, "under way", [("2026-12-22", -earned), ("2026-12-23", -rest)]))
life("bought on Friday and ended today, both still to be paid", lambda: -300000 * P("2026-12-22") + 300100 * P("2026-12-23"), ("BUY", 0, "shared", [("2026-12-22", -300000), ("2026-12-23", 300100)], 2))
life("ended on Friday and moved to another book today, its fee still to be paid", lambda: 232396 * P("2026-12-22"), ("BUY", 0, "shared", [("2026-12-22", 232396)], 1))
life("  the same, its fee forgotten in the move", lambda: 232396 * P("2026-12-22"), ("BUY", 0, "shared", [("2026-12-22", 232396)], 0))
life("ended today, its fee's row lost", lambda: worth["shared"], ("BUY", 0, "shared", [], 1))
contract("fixed leg twice", swap(.03, *ten) + swap(.03, *ten)[:1], count=2); contract("floating leg lost", swap(.03, *ten)[:1], count=2)
life("a fixed leg loaded twice", lambda: worth["ten years"], ("BUY", 1, "fixed leg twice"))
life("a floating leg lost", lambda: worth["ten years"], ("BUY", 1, "floating leg lost"))

if __name__ == "__main__":
    for part in (OUT[:TRADES], OUT[TRADES:]):
        print("%-82s %15s %15s" % ("", "right", "from columns"))
        for n, t, got, res in part:
            print("%-82s %15.2f %15s  %s" % (n, t, "" if got is None else "%.2f" % got, res))
        print(dict(Counter(o[3].split(":")[0] for o in part)), "of", len(part), "\n")
    print(*NOTES, sep="\n")
