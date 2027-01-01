"""Can a table hold a real trade well enough to price it?  Each trade is written as its contract states it and priced by
QuantLib (the truth).  It is then booked, as well as it can be, into a table's columns, and a separate pricer that
reads ONLY those columns prices it again.  The two share the curves, the calendars, and QuantLib's date moves and day
counts; the schedules, the rates, the compounding and the discounting are each done twice.
usage: trades.py [merged|by-hand|proposed]   (needs QuantLib 1.44.1)
merged: #436's table, one payout a leg.  by-hand: the same table, a leg split into as many payouts as it takes."""
import sys, math, copy
import QuantLib as ql

VD = ql.Date(21, 12, 2026)
ql.Settings.instance().evaluationDate = VD
A365 = ql.Actual365Fixed()
TGT, USNY, GBLO = ql.TARGET(), ql.UnitedStates(ql.UnitedStates.SOFR), ql.UnitedKingdom(ql.UnitedKingdom.Settlement)
SYD = ql.Australia()
CALS = {"SYDNEY": SYD, "TARGET": TGT, "USNY": USNY, "GBLO": GBLO, "TARGET+USNY": ql.JointCalendar(TGT, USNY, ql.JoinHolidays),
        "GBLO+USNY": ql.JointCalendar(GBLO, USNY, ql.JoinHolidays)}
BDC = {"F": ql.Following, "MF": ql.ModifiedFollowing, "P": ql.Preceding, "U": ql.Unadjusted}
DC = {"30/360": ql.Thirty360(ql.Thirty360.BondBasis), "30E/360": ql.Thirty360(ql.Thirty360.European),
      "ACT/360": ql.Actual360(), "ACT/365F": A365, "ACT/ACT": ql.ActualActual(ql.ActualActual.ISDA)}


def D(s):
    y, m, d = map(int, s.split("-"))
    return ql.Date(d, m, y)


def curve(base, slope):
    ds, zs = [VD], []
    for p in ["1W", "1M", "3M", "6M", "1Y", "2Y", "3Y", "5Y", "7Y", "10Y", "15Y", "20Y", "30Y"]:
        ds.append(VD + ql.Period(p))
    for d in ds:
        t = A365.yearFraction(VD, d)
        zs.append(base + slope * (1 - math.exp(-t / 4.0)) + 0.0004 * math.sin(t))
    h = ql.ZeroCurve(ds, zs, A365, ql.NullCalendar(), ql.Linear(), ql.Continuous)
    h.enableExtrapolation()
    return ql.YieldTermStructureHandle(h)


CV = {"EUR": curve(.0200, .0060), "EUR3M": curve(.0225, .0055), "EUR6M": curve(.0235, .0052), "EUR1M": curve(.0215, .0057),
      "USD": curve(.0380, -.0040), "USD3M": curve(.0392, -.0040), "GBP": curve(.0370, .0030), "AUD": curve(.0410, .0020)}
# index: (curve, tenor months or 0, fixing days, calendar, convention, end of month, day count)
IX = {"E1M": ("EUR1M", 1, 2, "TARGET", "MF", True, "ACT/360"), "E3M": ("EUR3M", 3, 2, "TARGET", "MF", True, "ACT/360"),
      "E6M": ("EUR6M", 6, 2, "TARGET", "MF", True, "ACT/360"), "TSOFR3M": ("USD3M", 3, 2, "USNY", "MF", False, "ACT/360"),
      "SOFR": ("USD", 0, 0, "USNY", "F", False, "ACT/360"), "ESTR": ("EUR", 0, 0, "TARGET", "F", False, "ACT/360"),
      "SONIA": ("GBP", 0, 0, "GBLO", "F", False, "ACT/365F")}
CCY = {"AUD": ql.AUDCurrency(), "EUR": ql.EURCurrency(), "USD": ql.USDCurrency(), "GBP": ql.GBPCurrency()}


def qindex(n):
    c, m, fd, cal, bdc, eom, dc = IX[n]
    if m:
        return ql.IborIndex(n, ql.Period(m, ql.Months), fd, CCY[c[:3]], CALS[cal], BDC[bdc], eom, DC[dc], CV[c])
    return ql.OvernightIndex(n, 0, CCY[c[:3]], CALS[cal], DC[dc], CV[c])


# ---- the contract, as a confirmation states it --------------------------------------------------------------------
def leg(d, kind, ccy, start, end, months, cal, dc, rate=0.0, index=None, bdc="MF", pbdc=None, ebdc=None, pcal=None, lag=0,
        roll="DAY", first=None, last=None, lookback=0, shift=False, lockout=0, method="COMPOUNDED", spread_in=False,
        stub=None, fixdays=None, weeks=0, n=1e7, sbdc=None, resets=1, arrears=False, other=None):
    return dict(dir=d, kind=kind, ccy=ccy, start=D(start), end=D(end), months=months, weeks=weeks, cal=cal, dc=dc, rate=rate,
                index=index, bdc=bdc, pbdc=pbdc or bdc, ebdc=ebdc or bdc, pcal=pcal or cal, lag=lag, roll=roll,
                first=D(first) if first else None, last=D(last) if last else None, lookback=lookback, shift=shift,
                lockout=lockout, method=method, spread_in=spread_in, stub=stub, fixdays=fixdays, n=n, sbdc=sbdc or bdc, resets=resets,
                arrears=arrears, other=other)


def truth(L):
    """QuantLib's present value of one leg, from the contract's terms."""
    if L["kind"] == "FRA":
        c, m, *_ = IX[L["index"]]
        f = ql.ForwardRateAgreement(qindex(L["index"]), L["start"], L["end"], ql.Position.Long, L["rate"], L["n"], CV[L["ccy"]])
        return L["dir"] * f.NPV()
    if L["kind"] == "AMOUNT":
        d = CALS[L["pcal"]].adjust(L["start"], BDC[L["pbdc"]])
        return L["dir"] * L["n"] * CV[L["ccy"]].discount(d) if d > VD else 0.0
    cal = CALS[L["cal"]]
    if L["months"] == 0 and not L["weeks"]:
        s = ql.Schedule([cal.adjust(L["start"], BDC[L["bdc"]]), cal.adjust(L["end"], BDC[L["ebdc"]])])
    else:
        per = ql.Period(L["weeks"], ql.Weeks) if L["weeks"] else ql.Period(L["months"], ql.Months)
        rule = ql.DateGeneration.ThirdWednesday if L["roll"] == "IMM" else ql.DateGeneration.Backward
        s = ql.Schedule(L["start"], L["end"], per, cal, BDC[L["bdc"]], BDC[L["ebdc"]], rule, L["roll"] == "EOM",
                        L["first"] or ql.Date(), L["last"] or ql.Date())
        if L["sbdc"] != L["bdc"]:
            s = ql.Schedule([cal.adjust(L["start"], BDC[L["sbdc"]])] + list(s)[1:])
    kw = dict(paymentCalendar=CALS[L["pcal"]], paymentLag=L["lag"], nominals=[L["n"]], schedule=s)
    if L["kind"] == "FIXED":
        lg = ql.FixedRateLeg(dayCount=DC[L["dc"]], couponRates=[L["rate"]], paymentAdjustment=BDC[L["pbdc"]], **kw)
    elif L["kind"] == "TERM":
        ix = qindex(L["index"])
        if L["resets"] > 1:     # the index's own periods, compounded, and paid once every so many
            ds, pv = list(s), 0.0
            for k in range(0, len(ds) - 1, L["resets"]):
                g = 1.0
                for a, b in zip(ds[k:k + L["resets"]], ds[k + 1:k + 1 + L["resets"]]):
                    g *= 1 + ix.fixing(ix.fixingDate(a)) * DC[L["dc"]].yearFraction(a, b)
                pv += L["n"] * (g - 1) * CV[L["ccy"]].discount(CALS[L["pcal"]].advance(ds[k + L["resets"]], L["lag"], ql.Days, BDC[L["pbdc"]]))
            return L["dir"] * pv
        if L["arrears"]:        # the rate fixed for the period that starts where this one ends (no convexity adjustment)
            ds, pv = list(s), 0.0
            for a, b in zip(ds, ds[1:]):
                pv += L["n"] * (ix.fixing(ix.fixingDate(b)) + L["rate"]) * DC[L["dc"]].yearFraction(a, b) * CV[L["ccy"]].discount(CALS[L["pcal"]].advance(b, L["lag"], ql.Days, BDC[L["pbdc"]]))
            return L["dir"] * pv
        lg = ql.IborLeg(index=ix, paymentDayCounter=DC[L["dc"]], paymentConvention=BDC[L["pbdc"]],
                        fixingDays=[L["fixdays"] if L["fixdays"] is not None else IX[L["index"]][2]], spreads=[L["rate"]],
                        withIndexedCoupons=True, **kw)
        if L["stub"]:       # the first coupon's rate: fixed, or between two tenors by its days
            cs = [ql.as_floating_rate_coupon(c) for c in lg]
            pv = sum(c.amount() * CV[L["ccy"]].discount(c.date()) for c in cs[1:] if c.date() > VD)
            c0 = cs[0]
            if L["stub"][0] == "FIXED":
                r = L["stub"][1]
            else:
                rs = []
                for nme in L["stub"][1:]:
                    i2 = qindex(nme)
                    fx = i2.fixingDate(c0.accrualStartDate())
                    rs.append((i2.maturityDate(i2.valueDate(fx)), i2.fixing(fx)))
                (d1, r1), (d2, r2) = rs
                r = r1 + (r2 - r1) * (c0.accrualEndDate() - d1) / (d2 - d1)
            pv += L["n"] * (r + L["rate"]) * c0.accrualPeriod() * CV[L["ccy"]].discount(c0.date())
            return L["dir"] * pv
    elif L["spread_in"]:
        # by the definition, each day's rate plus the spread compounded: QuantLib 1.44.1's coupon returns the rate without
        # the spread for days still to fix unless a lookback is set (overnight.py)
        ds, pv, ic = list(s), 0.0, CALS[IX[L["index"]][3]]
        P = CV[IX[L["index"]][0]].discount
        for a, b in zip(ds, ds[1:]):
            days, g = [a] + list(ic.businessDayList(a + 1, b - 1)) + [b], 1.0
            for x, y in zip(days, days[1:]):
                dt = DC[IX[L["index"]][6]].yearFraction(x, y)
                g *= 1 + ((P(x) / P(y) - 1) / dt + L["rate"]) * dt
            pay = CALS[L["pcal"]].advance(b, L["lag"], ql.Days, BDC[L["pbdc"]])
            pv += L["n"] * (g - 1) / DC[IX[L["index"]][6]].yearFraction(a, b) * DC[L["dc"]].yearFraction(a, b) * CV[L["ccy"]].discount(pay)
        return L["dir"] * pv
    else:
        k2 = dict(index=qindex(L["index"]), paymentDayCounter=DC[L["dc"]], paymentConvention=BDC[L["pbdc"]], spreads=[L["rate"]],
                  lockoutDays=L["lockout"], applyObservationShift=L["shift"], compoundSpreadDaily=L["spread_in"],
                  averagingMethod=ql.RateAveraging.Simple if L["method"] == "AVERAGED" else ql.RateAveraging.Compound, **kw)
        if L["lookback"]:
            k2["lookbackDays"] = L["lookback"]
        lg = ql.OvernightLeg(**k2)
    sw = ql.Swap([lg], [L["dir"] < 0])
    sw.setPricingEngine(ql.DiscountingSwapEngine(CV[L["ccy"]]))
    return sw.NPV()


# ---- a pricer that reads only a row --------------------------------------------------------------------------------
def month_end(y, m):
    return ql.Date.endOfMonth(ql.Date(1, m, y))


def roll_to(y, m, roll, day):
    if roll == "EOM":
        return month_end(y, m)
    if roll == "IMM":
        return ql.Date.nthWeekday(3, ql.Wednesday, m, y)
    return ql.Date(min(day, month_end(y, m).dayOfMonth()), m, y)


class Refused(Exception):
    pass


def boundaries(r):
    """The unadjusted period boundaries, from a row's dates, frequency and roll.  Whole periods run from the first regular
    date to the last; with no odd period those are the start and the end."""
    a, b = r["first"], r["last"]
    if r["unit"] == "TERM":
        return [r["start"], r["end"]]
    out, k = [], 0
    while True:
        if r["unit"] == "WEEK":
            d = a + 7 * r["length"] * k
        else:
            i = a.year() * 12 + a.month() - 1 + k * r["length"]
            d = roll_to(i // 12, i % 12 + 1, r["roll"], r["day"])
        if d > b:
            break
        out.append(d)
        k += 1
    if out[0] != a or out[-1] != b:
        raise Refused("the dates do not fit the frequency and the roll")
    return ([r["start"]] if a != r["start"] else []) + out + ([r["end"]] if b != r["end"] else [])


def read_leg(r):
    """The present value of a row, from its columns alone."""
    df = CV[r["ccy"]].discount
    pcal = CALS[r["pcal"]]
    if r["kind"] == "AMOUNT":
        d = pcal.adjust(r["start"], BDC[r["pbdc"]])
        return r["dir"] * r["n"] * df(d) if d > VD else 0.0
    cal = CALS[r["cal"]]
    raw = boundaries(r)
    ds = [cal.adjust(d, BDC[r["ebdc"] if i == len(raw) - 1 else (r.get("sbdc") or r["bdc"]) if i == 0 else r["bdc"]])
          for i, d in enumerate(raw)]
    pv = 0.0
    for i, (s, e) in enumerate(zip(ds, ds[1:])):
        tau = DC[r["dc"]].yearFraction(s, e)
        pay = pcal.advance(e, r["lag"], ql.Days, BDC[r["pbdc"]])
        if r["index"] is None:
            amt = r["fixed"] * tau
        else:
            c, m, fd, ic, ib, ieom, idc = IX[r["index"]]
            P, ical, idcc = CV[c].discount, CALS[ic], DC[idc]
            if m:
                fx = ical.advance(s, -(r["fixdays"] if r["fixdays"] is not None else fd), ql.Days, ql.Preceding)
                def fwd(name):
                    c2, m2, fd2, cc2, bb2, ee2, dd2 = IX[name]
                    v = CALS[cc2].advance(fx, fd2, ql.Days)
                    mt = CALS[cc2].advance(v, ql.Period(m2, ql.Months), BDC[bb2], ee2)
                    return mt, (CV[c2].discount(v) / CV[c2].discount(mt) - 1) / DC[dd2].yearFraction(v, mt)
                F = fwd(r["index"])[1]
                if i == 0 and r["stub"]:
                    if r["stub"][0] == "FIXED":
                        F = r["stub"][1]
                    else:
                        (d1, r1), (d2, r2) = fwd(r["stub"][1]), fwd(r["stub"][2])
                        F = r1 + (r2 - r1) * (e - d1) / (d2 - d1)
                if r["timing"] == "START_DISCOUNTED":
                    pv += r["dir"] * r["n"] * tau * (F - r["fixed"]) / (1 + tau * F) * df(s)
                    continue
                amt = (F + r["spread"]) * tau
            else:
                days = [s] + [d for d in ical.businessDayList(s + 1, e - 1)] + [e]
                n = len(days) - 1
                g, avg = 1.0, 0.0
                for j in range(n):
                    o = min(j, n - 1 - r["lockout"])
                    f0 = ical.advance(days[o] if r["shift"] else ical.adjust(days[o], ql.Preceding), -r["lookback"], ql.Days)
                    f1 = ical.advance(f0, 1, ql.Days)
                    rate = (P(f0) / P(f1) - 1) / idcc.yearFraction(f0, f1)
                    if r["shift"]:
                        w0, w1 = ical.advance(days[j], -r["lookback"], ql.Days), ical.advance(days[j + 1], -r["lookback"], ql.Days)
                    else:
                        w0, w1 = days[j], days[j + 1]
                    w = idcc.yearFraction(w0, w1)
                    if r["spread_in"]:
                        rate += r["spread"]
                    g *= 1 + rate * w
                    avg += rate * w
                tc = idcc.yearFraction(ical.advance(s, -r["lookback"], ql.Days), ical.advance(e, -r["lookback"], ql.Days)) \
                    if r["shift"] else idcc.yearFraction(s, e)
                R = (avg if r["method"] == "AVERAGED" else g - 1) / tc
                amt = (R + (0 if r["spread_in"] else r["spread"])) * tau
        if pay > VD:
            pv += r["dir"] * r["n"] * amt * df(pay)
    return pv


# ---- booking a contract into each table's columns ------------------------------------------------------------------
def common(L):
    fixed = L["kind"] == "FIXED"
    unit = "WEEK" if L["weeks"] else ("MONTH" if L["months"] else "TERM")
    return dict(dir=L["dir"], kind=L["kind"], ccy=L["ccy"], n=L["n"], start=L["start"], end=L["end"], unit=unit,
                length=L["weeks"] or L["months"], cal=L["cal"], bdc=L["bdc"], pcal=L["pcal"], lag=L["lag"], dc=L["dc"],
                first=L["first"] or L["start"], last=L["last"] or L["end"],
                fixed=L["rate"] if fixed or L["kind"] == "FRA" else None, index=L["index"], spread=None if fixed else L["rate"],
                lookback=L["lookback"], shift=L["shift"], lockout=L["lockout"],
                timing="START_DISCOUNTED" if L["kind"] == "FRA" else "END")


def book_merged(L):
    """The merged table (PR_RATE_PAYOUT, #436): one business-day convention, a roll day and an end-of-month flag, one
    stub of a kind, no accrual method, no spread rule, no stub rate, no fixing offset of the trade's own.  Every
    booking a careful person might try is returned: the best one is scored."""
    lost = []
    r = common(L)
    both = L["first"] and L["last"]
    r.update(ebdc=L["bdc"], pbdc=L["bdc"], method="COMPOUNDED", spread_in=False, stub=None,
             fixdays=None, day=(L["last"] or L["end"]).dayOfMonth(), roll="EOM" if L["roll"] == "EOM" else "DAY")
    if both:                # room for one stub: the first period as a payout of its own, and the rest
        r1 = copy.copy(r); r1.update(end=L["first"], unit="TERM", first=L["start"], last=L["first"])
        r2 = copy.copy(r); r2.update(start=L["first"], first=L["first"])
        return [[r1, r2]], ["booked as two payouts"]
    tries = [r]
    if L["pbdc"] != L["bdc"]:
        lost.append("the payment's own convention")
        t = copy.copy(r); t.update(bdc=L["pbdc"], ebdc=L["pbdc"], pbdc=L["pbdc"]); tries.append(t)
    if L["ebdc"] != L["bdc"]:
        lost.append("the end date's own convention")
    if L["roll"] == "IMM":
        lost.append("rolling on third Wednesdays")
    if L["method"] == "AVERAGED":
        lost.append("averaging, not compounding")
    if L["spread_in"]:
        lost.append("the spread inside the compounding")
    if L["stub"] and L["stub"][0] == "FIXED":
        got, w = book_proposed(L)
        return got, w
    if L["stub"]:
        lost.append("the stub's own rate")
    if L["fixdays"] is not None and L["fixdays"] != IX[L["index"]][2]:
        lost.append("the trade's own fixing offset")
    if L["sbdc"] != L["bdc"]:
        lost.append("the start date's own convention")
    if L["resets"] > 1:         # as paid, or as set: neither is the contract
        t = copy.copy(r); t.update(length=L["months"] * L["resets"]); tries.append(t); lost.append("several resets to a payment")
    if L["arrears"]:
        lost.append("a rate set at the period's end")
    return tries, lost


def book_by_hand(L):
    """#436's table again, by someone who will write a payout for each period where one payout a leg goes wrong: each with
    its dates already moved, no convention, and a day more of lag where the period ends on a closed day."""
    tries, lost = book_merged(L)
    if not lost or L["kind"] in ("AMOUNT", "FRA") or L["stub"]:
        return tries, lost
    raw = boundaries(dict(common(L), roll=L["roll"], day=(L["last"] or L["end"]).dayOfMonth()))
    c, p = CALS[L["cal"]], CALS[L["pcal"]]
    ds = [c.adjust(d, BDC[L["sbdc"] if i == 0 else L["ebdc"] if i == len(raw) - 1 else L["bdc"]]) for i, d in enumerate(raw)]
    each = []
    for a, b in zip(ds, ds[1:]):
        r = common(L)
        r.update(start=a, end=b, first=a, last=b, unit="TERM", length=0, bdc="U", ebdc="U", pbdc="U", method="COMPOUNDED", spread_in=False,
                 stub=None, fixdays=None, day=b.dayOfMonth(), roll="DAY", lag=L["lag"] + (0 if p.isBusinessDay(b) else 1))
        each.append(r)
    return tries + [each], lost + ["tried as %d payouts" % len(each)]


def book_proposed(L):
    """The proposed table: the first and last regular dates, a roll rule (a day, month end, IMM), the start date's, the end
    date's and the payment's own conventions, a fixing offset of its own, and one flag a contract: it has a term these
    columns do not hold.  A contract with the flag is refused by name."""
    r = common(L)
    named = ["overnight method " + ("AVERAGED" if L["method"] == "AVERAGED" else "COMPOUNDED_WITH_SPREAD")] if (
        L["method"] != "COMPOUNDED" or L["spread_in"]) else ["stub rate INTERPOLATED"] if L["stub"] and L["stub"][0] != "FIXED" else []
    other = named or L["resets"] > 1 or L["arrears"] or L["other"]
    r.update(roll=L["roll"], day=(L["last"] or L["end"]).dayOfMonth(), ebdc=L["ebdc"],
             pbdc=L["pbdc"], method="COMPOUNDED", spread_in=False, stub=None, fixdays=L["fixdays"], sbdc=L["sbdc"])
    if other:
        return "REFUSED", named or ["the flag: " + (L["other"] or ("several resets to a payment" if L["resets"] > 1 else "set at the period's end"))]
    if L["stub"]:           # a rate already agreed is a known amount: an amount payout, and the leg from its next period
        raw = boundaries(r)
        s, e = (CALS[L["cal"]].adjust(d, BDC[L["bdc"]]) for d in raw[:2])
        pay = CALS[L["pcal"]].advance(e, L["lag"], ql.Days, BDC[L["pbdc"]])
        r0 = dict(kind="AMOUNT", ccy=L["ccy"], dir=L["dir"], pcal=L["pcal"], pbdc="F", start=pay,
                  n=L["n"] * (L["stub"][1] + L["rate"]) * DC[L["dc"]].yearFraction(s, e))
        r.update(start=L["first"])
        return [[r0, r]], ["booked as a known amount and the rest"]
    return [r], []


E = "EUR"; U = "USD"; G = "GBP"
TRADES = [
    ("SOFR swap, 10y", [leg(-1, "FIXED", U, "2026-12-23", "2036-12-23", 12, "USNY", "ACT/360", .0365, lag=2),
                        leg(1, "ON", U, "2026-12-23", "2036-12-23", 12, "USNY", "ACT/360", index="SOFR", lag=2)]),
    ("ESTR swap, 5y", [leg(-1, "FIXED", E, "2026-12-23", "2031-12-23", 12, "TARGET", "ACT/360", .0225, lag=1),
                       leg(1, "ON", E, "2026-12-23", "2031-12-23", 12, "TARGET", "ACT/360", index="ESTR", lag=1)]),
    ("SONIA swap, 5y", [leg(-1, "FIXED", G, "2026-12-21", "2031-12-21", 12, "GBLO", "ACT/365F", .0385),
                        leg(1, "ON", G, "2026-12-21", "2031-12-21", 12, "GBLO", "ACT/365F", index="SONIA")]),
    ("6M EURIBOR swap, 10y", [leg(-1, "FIXED", E, "2026-12-23", "2036-12-23", 12, "TARGET", "30/360", .0265),
                              leg(1, "TERM", E, "2026-12-23", "2036-12-23", 6, "TARGET", "ACT/360", index="E6M")]),
    ("3M against 6M EURIBOR basis swap", [leg(1, "TERM", E, "2026-12-23", "2031-12-23", 3, "TARGET", "ACT/360", .0008, index="E3M"),
                                          leg(-1, "TERM", E, "2026-12-23", "2031-12-23", 6, "TARGET", "ACT/360", index="E6M")]),
    ("Term SOFR swap, 5y", [leg(-1, "FIXED", U, "2026-12-23", "2031-12-23", 12, "USNY", "ACT/360", .0375),
                            leg(1, "TERM", U, "2026-12-23", "2031-12-23", 3, "USNY", "ACT/360", index="TSOFR3M")]),
    ("5y swap starting in 5y", [leg(-1, "FIXED", E, "2031-12-23", "2036-12-23", 12, "TARGET", "30/360", .0275),
                                leg(1, "TERM", E, "2031-12-23", "2036-12-23", 6, "TARGET", "ACT/360", index="E6M")]),
    ("short first period", [leg(-1, "FIXED", E, "2027-03-15", "2034-08-20", 12, "TARGET", "30E/360", .0255, first="2027-08-20"),
                            leg(1, "TERM", E, "2027-03-15", "2034-08-20", 6, "TARGET", "ACT/360", index="E6M", first="2027-08-20")]),
    ("long first period", [leg(-1, "FIXED", E, "2027-03-15", "2034-08-20", 6, "TARGET", "30E/360", .0255, first="2028-02-20")]),
    ("short last period", [leg(-1, "FIXED", E, "2027-02-10", "2032-05-20", 6, "TARGET", "30E/360", .0255, last="2032-02-10")]),
    ("month-end swap", [leg(-1, "FIXED", E, "2027-02-28", "2033-02-28", 6, "TARGET", "30E/360", .0255, roll="EOM"),
                        leg(1, "TERM", E, "2027-02-28", "2033-02-28", 6, "TARGET", "ACT/360", index="E6M", roll="EOM")]),
    ("payment on two cities' calendar, 2 days late", [leg(-1, "FIXED", E, "2026-12-31", "2036-12-31", 12, "TARGET", "ACT/ACT", .0262, pcal="TARGET+USNY", lag=2, roll="EOM")]),
    ("four-weekly swap", [leg(-1, "FIXED", U, "2027-01-06", "2030-02-27", 0, "USNY", "ACT/360", .0375, weeks=4)]),
    ("SOFR, 5-day lookback with shift", [leg(1, "ON", U, "2027-01-06", "2030-01-06", 3, "USNY", "ACT/360", .0010, index="SOFR", lookback=5, shift=True)]),
    ("SOFR, 2-day lockout", [leg(1, "ON", U, "2026-12-23", "2028-12-23", 3, "USNY", "ACT/360", index="SOFR", lockout=2, lag=2)]),
    ("FRA, 3 months in 3 months", [leg(1, "FRA", E, "2027-03-23", "2027-06-23", 0, "TARGET", "ACT/360", .023, index="E3M")]),
    ("6-month deposit", [leg(-1, "AMOUNT", E, "2026-12-23", "2026-12-23", 0, "TARGET", "ACT/360"),
                         leg(1, "FIXED", E, "2026-12-23", "2027-06-23", 0, "TARGET", "ACT/360", .022),
                         leg(1, "AMOUNT", E, "2027-06-23", "2027-06-23", 0, "TARGET", "ACT/360")]),
    ("overnight deposit", [leg(-1, "AMOUNT", U, "2026-12-22", "2026-12-22", 0, "USNY", "ACT/360"),
                           leg(1, "FIXED", U, "2026-12-22", "2026-12-23", 0, "USNY", "ACT/360", .038),
                           leg(1, "AMOUNT", U, "2026-12-23", "2026-12-23", 0, "USNY", "ACT/360")]),
    # ---- ordinary trades a desk also has
    ("IMM swap: rolls on third Wednesdays", [leg(-1, "FIXED", U, "2027-03-17", "2032-03-17", 12, "USNY", "ACT/360", .0370, roll="IMM"),
                                             leg(1, "TERM", U, "2027-03-17", "2032-03-17", 3, "USNY", "ACT/360", index="TSOFR3M", roll="IMM")]),
    ("swap matched to a bond: whole coupons, paid on the next good day", [leg(-1, "FIXED", E, "2027-02-15", "2034-02-15", 12, "TARGET", "30E/360", .0300, bdc="U", pbdc="F"),
                                                              leg(1, "TERM", E, "2027-02-15", "2034-02-15", 6, "TARGET", "ACT/360", index="E6M")]),
    ("accrues modified following, pays following", [leg(-1, "FIXED", E, "2027-01-31", "2034-01-31", 6, "TARGET", "ACT/360", .0260, bdc="MF", pbdc="F", roll="EOM")]),
    ("last date not moved, the others are", [leg(-1, "FIXED", U, "2027-01-15", "2034-01-15", 12, "USNY", "ACT/360", .0370, ebdc="U", pbdc="MF")]),
    ("short periods at both ends", [leg(-1, "FIXED", E, "2027-03-15", "2034-11-20", 12, "TARGET", "30E/360", .0255, first="2027-08-20", last="2034-08-20")]),
    ("first period's rate between two tenors", [leg(1, "TERM", E, "2027-01-12", "2032-03-23", 3, "TARGET", "ACT/360", index="E3M", first="2027-03-23", stub=("BETWEEN", "E1M", "E3M"))]),
    ("first period's rate already agreed", [leg(1, "TERM", E, "2027-01-12", "2032-03-23", 3, "TARGET", "ACT/360", index="E3M", first="2027-03-23", stub=("FIXED", .0195))]),
    ("averaged overnight rate", [leg(1, "ON", U, "2026-12-23", "2031-12-23", 3, "USNY", "ACT/360", index="SOFR", method="AVERAGED")]),
    ("spread compounded with the rate", [leg(1, "ON", U, "2026-12-23", "2031-12-23", 12, "USNY", "ACT/360", .0100, index="SOFR", spread_in=True)]),
    ("forward start on a weekend, rolls on the 21st", [leg(-1, "FIXED", "AUD", "2027-08-21", "2028-08-21", 3, "SYDNEY", "ACT/365F", .0420)]),
    ("start date not moved, the others are", [leg(-1, "FIXED", E, "2027-05-15", "2034-05-15", 6, "TARGET", "ACT/360", .0260, sbdc="U")]),
    ("rate set at each period's end", [leg(1, "TERM", E, "2026-12-29", "2036-12-29", 6, "TARGET", "ACT/360", index="E6M", arrears=True)]),
    ("3-month rate compounded, paid yearly", [leg(1, "TERM", E, "2026-12-29", "2036-12-29", 3, "TARGET", "ACT/360", index="E3M", resets=4)]),
    ("fixes 5 days before, not 2", [leg(1, "TERM", E, "2026-12-29", "2036-12-29", 6, "TARGET", "ACT/360", index="E6M", fixdays=5)]),
]


def score(book):
    print("%-68s %14s  %s" % ("trade", "off by, on 10m", "why"))
    tally = {}
    for name, legs in TRADES:
        why, total, worst = [], 0.0, None
        for L in legs:
            rows, lost = book(L)
            why += [w for w in lost if w not in why]
            if rows == "REFUSED":
                worst = "REFUSED"; continue
            t = truth(L)
            errs = []
            for r in rows:
                try:
                    errs.append((sum(map(read_leg, r)) if isinstance(r, list) else read_leg(r)) - t)
                except Refused as e:
                    errs.append(None); why.append(str(e))
            ok = [e for e in errs if e is not None]
            if not ok:
                worst = worst or "NOT BOOKED"
            else:
                total += min(ok, key=abs)
        if worst:
            res, shown = worst, worst
        else:
            res = "exact" if abs(total) < 1e-3 else "WRONG"
            shown = "%.6f" % abs(total) if res == "exact" else "%.2f" % abs(total)
        tally[res] = tally.get(res, 0) + 1
        print("%-68s %14s  %s" % (name, shown, "; ".join(why)))
    print(tally, "of", len(TRADES))


if __name__ == "__main__":
    for w in (sys.argv[1:] or ["merged", "by-hand", "proposed"]):
        print("\n==== " + w); score({"merged": book_merged, "by-hand": book_by_hand, "proposed": book_proposed}[w])
