"""QuantLib references for the linear-rates spike: a small book of swaps (fixed against a term rate, fixed against
SOFR with and without lookback and lockout), an FRA and a deposit, under four curve set-ups (linear zero rates or
log-linear discount factors; a flat forward or a flat zero rate after the last knot). Writes the lite spike's input
tables as SQL INSERTs and QuantLib's NPVs. usage: lr_ref.py <out dir>"""
import math, os, sys
import QuantLib as ql

vd = ql.Date(21, 12, 2026)
ql.Settings.instance().evaluationDate = vd
TGT = ql.TARGET()
USNY = ql.UnitedStates(ql.UnitedStates.SOFR)
JOINT = ql.JointCalendar(TGT, USNY, ql.JoinHolidays)
CALS = {"TGT": TGT, "USNY": USNY, "JOINT": JOINT}
A365 = ql.Actual365Fixed()

def iso(d):
    return "%04d-%02d-%02d" % (d.year(), d.month(), d.dayOfMonth())

def qd(s):
    y, m, d = map(int, s.split("-"))
    return ql.Date(d, m, y)

# knots: (pillar, tenor) and a zero rate per curve, continuous, ACT/365F
PILLARS = ["1W", "1M", "3M", "6M", "1Y", "2Y", "3Y", "5Y", "7Y", "10Y", "15Y", "20Y"]
def zero_of(curve, t):
    base = {"EUR_D": 0.0200, "EUR_3M": 0.0225, "USD_D": 0.0380}[curve]
    slope = {"EUR_D": 0.0060, "EUR_3M": 0.0055, "USD_D": -0.0040}[curve]
    return base + slope * (1 - math.exp(-t / 4.0)) + 0.0004 * math.sin(t)
KNOTS = {}
for c in ["EUR_D", "EUR_3M", "USD_D"]:
    ks = []
    for p in PILLARS:
        d = vd + ql.Period(p)
        t = A365.yearFraction(vd, d)
        ks.append((p, d, zero_of(c, t)))
    KNOTS[c] = ks

def curve(c, interp, extrap):
    ks = KNOTS[c]
    dates = [vd] + [k[1] for k in ks]
    zs = [ks[0][2]] + [k[2] for k in ks]
    tN = A365.yearFraction(vd, ks[-1][1])
    if extrap == "FLAT_ZERO":
        far = vd + ql.Period(100, ql.Years)
        dates.append(far)
        zs.append(ks[-1][2])
    if interp == "LINEAR_ZERO":
        h = ql.ZeroCurve(dates, zs, A365, ql.NullCalendar(), ql.Linear(), ql.Continuous)
    else:
        dfs = [math.exp(-z * A365.yearFraction(vd, d)) for d, z in zip(dates, zs)]
        dfs[0] = 1.0
        h = ql.DiscountCurve(dates, dfs, A365)
    h.enableExtrapolation()
    return ql.YieldTermStructureHandle(h)

# the book: (trade, leg, dir, kind, ccy, notional, start, end, months, cal, bdc, eom, paycal, lag, dc, rate, idx,
#            lookback, lockout, shift)
LEGS = [
    (1, 1, -1, "FIXED", "EUR", 1e7, "2026-12-23", "2036-12-23", 12, "TGT", "MF", 0, "TGT", 0, "30_360", 0.0245, "", 0, 0, 0),
    (1, 2, 1, "IBOR", "EUR", 1e7, "2026-12-23", "2036-12-23", 3, "TGT", "MF", 0, "TGT", 0, "ACT_360", 0.0, "E3M", 0, 0, 0),
    (2, 1, 1, "FIXED", "EUR", 5e6, "2027-03-15", "2034-08-20", 6, "TGT", "MF", 0, "TGT", 0, "30E_360", 0.0251, "", 0, 0, 0),
    (2, 2, -1, "IBOR", "EUR", 5e6, "2027-03-15", "2034-08-20", 3, "TGT", "MF", 0, "TGT", 0, "ACT_360", 0.0010, "E3M", 0, 0, 0),
    (3, 1, -1, "FIXED", "EUR", 2e7, "2026-12-31", "2048-12-31", 12, "TGT", "MF", 1, "JOINT", 2, "ACT_ACT", 0.0262, "", 0, 0, 0),
    (3, 2, 1, "IBOR", "EUR", 2e7, "2026-12-31", "2048-12-31", 3, "TGT", "MF", 1, "JOINT", 2, "ACT_360", 0.0, "E3M", 0, 0, 0),
    (4, 1, -1, "FIXED", "USD", 1e7, "2026-12-23", "2031-12-23", 12, "USNY", "MF", 0, "USNY", 2, "ACT_360", 0.0365, "", 0, 0, 0),
    (4, 2, 1, "OIS", "USD", 1e7, "2026-12-23", "2031-12-23", 12, "USNY", "MF", 0, "USNY", 2, "ACT_360", 0.0, "SOFR", 0, 0, 0),
    (5, 1, 1, "OIS", "USD", 1e7, "2026-12-23", "2028-12-23", 12, "USNY", "MF", 0, "USNY", 0, "ACT_360", 0.0005, "SOFR", 2, 0, 0),
    (6, 1, 1, "OIS", "USD", 1e7, "2026-12-23", "2028-12-23", 12, "USNY", "MF", 0, "USNY", 2, "ACT_360", 0.0, "SOFR", 0, 2, 0),
    (7, 1, -1, "FIXED", "EUR", 3e6, "2027-02-10", "2030-02-11", 3, "TGT", "F", 0, "TGT", 1, "ACT_365F", 0.0240, "", 0, 0, 0),
]
# FRA 3x6 on E3M, bought (receive the floating), strike 2.3%; a 6m deposit placed at 2.2% ACT/360
FRAS = [(20, "E3M", "2027-03-23", "2027-06-23", 0.023, 1e7, 1)]
DEPOSITS = [(30, "EUR", 1e7, "2026-12-23", "2027-06-23", 0.022, "ACT_360")]
INDICES = [("E3M", 3, 2, "TGT", "MF", 1, "ACT_360", "EUR_3M"), ("SOFR", 0, 0, "USNY", "F", 0, "ACT_360", "USD_D")]
DISC = {"EUR": "EUR_D", "USD": "USD_D"}

def dc_of(s):
    return {"30_360": ql.Thirty360(ql.Thirty360.BondBasis), "30E_360": ql.Thirty360(ql.Thirty360.European),
            "ACT_360": ql.Actual360(), "ACT_365F": A365, "ACT_ACT": ql.ActualActual(ql.ActualActual.ISDA)}[s]

def bdc_of(s):
    return {"MF": ql.ModifiedFollowing, "F": ql.Following, "P": ql.Preceding}[s]

DETAIL = None

def npvs(interp, extrap, legs_list=None, with_others=True):
    hs = {c: curve(c, interp, extrap) for c in KNOTS}
    e3m = ql.IborIndex("E3M", ql.Period(3, ql.Months), 2, ql.EURCurrency(), TGT, ql.ModifiedFollowing, True,
                       ql.Actual360(), hs["EUR_3M"])
    sofr = ql.OvernightIndex("SOFR", 0, ql.USDCurrency(), USNY, ql.Actual360(), hs["USD_D"])
    estr = ql.OvernightIndex("ESTR", 0, ql.EURCurrency(), TGT, ql.Actual360(), hs["EUR_D"])
    res = {}
    by_trade = {}
    for L in (LEGS if legs_list is None else legs_list):
        by_trade.setdefault(L[0], []).append(L)
    for t, legs in by_trade.items():
        qlegs, payer = [], []
        for (_, leg, d, kind, ccy, n, s, e, m, cal, bdc, eom, paycal, lag, dc, rate, idx, lb, lo, sh) in legs:
            sch = ql.Schedule(qd(s), qd(e), ql.Period(m, ql.Months), CALS[cal], bdc_of(bdc), bdc_of(bdc),
                              ql.DateGeneration.Backward, bool(eom))
            if kind == "FIXED":
                lg = ql.FixedRateLeg(schedule=sch, dayCount=dc_of(dc), nominals=[n], couponRates=[rate],
                                     paymentAdjustment=bdc_of(bdc), paymentCalendar=CALS[paycal], paymentLag=lag)
            elif kind == "IBOR":
                lg = ql.IborLeg(nominals=[n], schedule=sch, index=e3m, paymentDayCounter=dc_of(dc),
                                paymentConvention=bdc_of(bdc), fixingDays=[2], spreads=[rate],
                                paymentCalendar=CALS[paycal], paymentLag=lag, withIndexedCoupons=True)
            else:
                kw = dict(nominals=[n], schedule=sch, index=estr if idx == "ESTR" else sofr, paymentDayCounter=dc_of(dc),
                          paymentConvention=bdc_of(bdc), spreads=[rate], paymentCalendar=CALS[paycal],
                          paymentLag=lag, lockoutDays=lo, applyObservationShift=bool(sh))
                if lb:
                    kw["lookbackDays"] = lb
                lg = ql.OvernightLeg(**kw)
            qlegs.append(lg)
            payer.append(d < 0)
        if DETAIL is not None:
            for L, lg in zip(legs, qlegs):
                for cf in lg:
                    c = ql.as_coupon(cf)
                    DETAIL.append("%d,%d,%s,%s,%s,%r" % (L[0], L[1], iso(c.accrualStartDate()), iso(c.accrualEndDate()),
                                                         iso(c.date()), c.amount()))
        sw = ql.Swap(qlegs, payer)
        sw.setPricingEngine(ql.DiscountingSwapEngine(hs[DISC[legs[0][4]]]))
        res[t] = sw.NPV()
    for (t, idx, v, m, k, n, d) in (FRAS if with_others else []):
        fra = ql.ForwardRateAgreement(e3m, qd(v), qd(m), ql.Position.Long if d > 0 else ql.Position.Short, k, n,
                                      hs["EUR_D"])
        res[t] = fra.NPV()
    for (t, ccy, n, s, e, k, dc) in (DEPOSITS if with_others else []):
        tau = dc_of(dc).yearFraction(qd(s), qd(e))
        flows = [ql.SimpleCashFlow(-n, qd(s)), ql.SimpleCashFlow(n * (1 + k * tau), qd(e))]
        res[t] = ql.CashFlows.npv(flows, hs[DISC[ccy]].currentLink(), False, vd, vd)
    return res

# the scaled book's copies: copy g of base trade t is trade t + 100 g, notional * (1 + (g mod 7) * 0.125), rate +
# (g mod 11) * 2^-14, start and end + (g mod 97) days (exact binary steps, so every engine computes the same doubles)
def shifted(g):
    out = []
    for L in LEGS:
        L = list(L)
        L[0] = L[0] + 100 * g
        L[5] = L[5] * (1 + (g % 7) * 0.125)
        L[15] = L[15] + (g % 11) * 0.00006103515625
        for i in (6, 7):
            d = qd(L[i]) + (g % 97)
            L[i] = iso(d)
        out.append(tuple(L))
    return out


def main(out):
    global DETAIL
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, "lr_data.sql"), "w") as f:
        rows = []
        for name, cal in CALS.items():
            for d in ql.Calendar.holidayList(cal, ql.Date(1, 12, 2026), ql.Date(31, 12, 2073), False):
                rows.append("('%s', DATE '%s')" % (name, iso(d)))
        f.write("INSERT INTO holiday VALUES " + ", ".join(rows) + ";\n")
        f.write("INSERT INTO cals VALUES ('TGT', 1), ('USNY', 2), ('JOINT', 3);\n")
        f.write("INSERT INTO knots VALUES " + ", ".join(
            "('%s', '%s', DATE '%s', %r)" % (c, p, iso(d), z) for c, ks in KNOTS.items() for (p, d, z) in ks) + ";\n")
        f.write("INSERT INTO legs VALUES " + ", ".join(
            "(%d, %d, %d, '%s', '%s', %r, DATE '%s', DATE '%s', %d, '%s', '%s', %d, '%s', %d, '%s', %r, '%s', %d, %d, %d)"
            % L for L in LEGS) + ";\n")
        f.write("INSERT INTO indices VALUES " + ", ".join("('%s', %d, %d, '%s', '%s', %d, '%s', '%s')" % i
                                                          for i in INDICES) + ";\n")
        f.write("INSERT INTO fras VALUES " + ", ".join("(%d, '%s', DATE '%s', DATE '%s', %r, %r, %d)" % x
                                                       for x in FRAS) + ";\n")
        f.write("INSERT INTO deposits VALUES " + ", ".join("(%d, '%s', %r, DATE '%s', DATE '%s', %r, '%s')" % x
                                                           for x in DEPOSITS) + ";\n")
    DETAIL = []
    npvs("LINEAR_ZERO", "FLAT_FWD")
    with open(os.path.join(out, "lr_coupons.txt"), "w") as f:
        f.write("\n".join(DETAIL) + "\n")
    DETAIL = None
    with open(os.path.join(out, "lr_expected.txt"), "w") as f:
        for interp in ["LINEAR_ZERO", "LOGLINEAR_DF"]:
            for extrap in ["FLAT_FWD", "FLAT_ZERO"]:
                for t, v in sorted(npvs(interp, extrap).items()):
                    f.write("%s,%s,%d,%r\n" % (interp, extrap, t, v))
                    print(interp, extrap, t, v)

    GS = list(range(1, 97)) + [97, 1000, 5000, 14285]
    with open(os.path.join(out, "lr_scaled_expected.txt"), "w") as f:
        for g in GS:
            for t, v in sorted(npvs("LINEAR_ZERO", "FLAT_FWD", shifted(g), False).items()):
                f.write("%d,%r\n" % (t, v))
    print("scaled references:", len(GS), "copies")


if __name__ == "__main__":
    main(sys.argv[1])
