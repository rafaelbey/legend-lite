# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""What QuantLib says of the trades in book.csv, which PricingValuesTest holds the library to: what each is worth, payout by
payout (quantlib.csv), what each gains for a basis point on each point of each curve (quantlib-deltas.csv), and what each
contract still pays, cashflow by cashflow (quantlib-cashflows.csv).

It reads the rows pricing::values reads, and nothing else.  Which rows are in force, the days a leg turns on, and the
one curve QuantLib lacks (linear in its discount factors) are worked out here.  Moving a day, the day counts, the other
curves, the coupons and the discounting are QuantLib's.

To add a trade, add its rows to book.csv, run --write, and read what changed.

usage: quantlib.py --write | --check        (needs QuantLib 1.44.1, and nothing else)
"""
import csv
import math
import multiprocessing
import pathlib
import sys
from functools import lru_cache

import QuantLib as ql

HERE = pathlib.Path(__file__).parent
MOVE = {"UNADJUSTED": ql.Unadjusted, "FOLLOWING": ql.Following, "MODIFIED_FOLLOWING": ql.ModifiedFollowing,
        "PRECEDING": ql.Preceding, "MODIFIED_PRECEDING": ql.ModifiedPreceding}
COUNT = {"ACT_360": ql.Actual360(), "ACT_365F": ql.Actual365Fixed(), "THIRTY_360": ql.Thirty360(ql.Thirty360.BondBasis),
         "THIRTY_E_360": ql.Thirty360(ql.Thirty360.European), "ACT_ACT_ISDA": ql.ActualActual(ql.ActualActual.ISDA)}
WEEK = {"MON": ql.Monday, "TUE": ql.Tuesday, "WED": ql.Wednesday, "THU": ql.Thursday, "FRI": ql.Friday,
        "SAT": ql.Saturday, "SUN": ql.Sunday}


def tables(text):
    """A test database's rows: its schema, a table's name, its columns and its rows, up to a line that is a dash."""
    out = {}
    for block in text.split("\n-\n"):
        lines = block.strip("\n").split("\n")
        if len(lines) > 2:
            out[lines[1]] = [{k: v or None for k, v in r.items()} for r in csv.DictReader(lines[2:])]
    return out


T = tables((HERE / (sys.argv[2] if len(sys.argv) > 2 else "book.csv")).read_text())


def rows(table, **key):
    return [r for r in T.get(table, []) if all(r[k] == v for k, v in key.items())]


def one(table, **key):
    found = rows(table, **key)
    if len(found) != 1:
        raise ValueError("%d rows of %s for %s" % (len(found), table, key))
    return found[0]


def in_force(table, today, time, **key):
    """The rows that apply on a day, as on record at a time.  ISO dates and times compare as text."""
    return [r for r in rows(table, **key) if r["FROM_Z"] <= today < r["THRU_Z"] and r["IN_Z"] <= time < r["OUT_Z"]]


@lru_cache(None)
def day(text):
    y, m, d = map(int, text.split("-"))
    return ql.Date(d, m, y)


@lru_cache(None)
def calendar(name):
    joined = [calendar(j["JOINED_CALENDAR_ID"]) for j in rows("PR_JOINT_CALENDAR", CALENDAR_ID=name)]
    if joined:
        return ql.JointCalendar(joined[0], joined[1], ql.JoinHolidays)
    c = ql.BespokeCalendar(name)
    for d in one("CC_CALENDAR", CALENDAR_ID=name)["WEEKEND_DAYS"].split(","):
        c.addWeekend(WEEK[d])
    for h in rows("CC_HOLIDAY", CALENDAR_ID=name):
        c.addHoliday(day(h["HOLIDAY_DATE"]))
    return c


# the curve and the point whose zero rate is moved, and by how much
MOVED = (None, None, 0.0)


def curve(model, market, name):
    return built(model, market, name, *(MOVED[1:] if MOVED[0] == name else (None, 0.0)))


@lru_cache(None)
def built(model, market, name, pillar, move):
    kind = one("MD_CURVE", MODEL_ID=model, CURVE_ID=name)
    today, act = day(one("MD_MARKET", MARKET_ID=market)["MARKET_DATE"]), ql.Actual365Fixed()
    knots = sorted((day(k["KNOT_DATE"]), float(k["KNOT_VALUE"]), move if k["PILLAR"] == pillar else 0.0)
                   for k in rows("MD_CURVE_KNOT", MODEL_ID=model, MARKET_ID=market, CURVE_ID=name))
    t = lambda d: (d - today) / 365
    # on the market's own day a factor is 1, which says nothing of its zero rate
    if (kind["KNOT_VALUE_KIND"], kind["INTERP_METHOD"]) == ("DISCOUNT_FACTOR", "LINEAR_ZERO"):
        knots = [k for k in knots if k[0] > today]
    zero = [(d, m + (v if kind["KNOT_VALUE_KIND"] == "ZERO_RATE" else -math.log(v) / t(d) if d > today else 0.0)) for d, v, m in knots]
    far = today + 40 * 365
    # before the first knot the zero rate is flat; after the last QuantLib carries the forward rate on, or a last knot far out
    # with the same zero rate keeps that flat
    nodes = ([(today, zero[0][1])] if zero[0][0] > today else []) + zero
    if kind["EXTRAP_METHOD"] == "FLAT_ZERO":
        nodes += [(far, zero[-1][1])]
    if kind["INTERP_METHOD"] == "LINEAR_ZERO":
        c = ql.ZeroCurve([d for d, _ in nodes], [z for _, z in nodes], act, ql.NullCalendar(), ql.Linear(), ql.Continuous)
    elif kind["INTERP_METHOD"] == "LOG_LINEAR_DF":
        c = ql.DiscountCurve([d for d, _ in nodes], [math.exp(-z * t(d)) for d, z in nodes], act)
    else:
        p = [(t(d), math.exp(-z * t(d))) for d, z in zero]
        (x0, p0), (x1, p1) = p[-2:]

        def linear(x):
            if x <= p[0][0]:
                return math.exp(-zero[0][1] * x)
            if x > x1:
                return math.exp(-zero[-1][1] * x) if kind["EXTRAP_METHOD"] == "FLAT_ZERO" else p1 * math.exp((p1 - p0) / (x1 - x0) / p1 * (x - x1))
            (a, pa), (b, pb) = next(s for s in zip(p, p[1:]) if x <= s[1][0])
            return pa + (pb - pa) * (x - a) / (b - a)
        every = [today + i for i in range(20 * 365)]
        c = ql.DiscountCurve(every, [linear(t(d)) for d in every], act)
    c.enableExtrapolation()
    return ql.YieldTermStructureHandle(c)


def index(name, projects=None):
    i = one("MD_RATE_INDEX", RATE_INDEX=name)
    ccy, cal, count = getattr(ql, i["CCY"] + "Currency")(), calendar(i["FIXING_CALENDAR_ID"]), COUNT[i["DAY_COUNT"]]
    projects = projects or ql.YieldTermStructureHandle()
    if i["INDEX_KIND"] == "OVERNIGHT":
        return ql.OvernightIndex(name, 0, ccy, cal, count, projects)
    tenor = ql.Period(int(i["TENOR_LENGTH"]), ql.Months if i["TENOR_UNIT"] == "MONTH" else ql.Weeks)
    return ql.IborIndex(name, tenor, int(i["FIXING_OFFSET_DAYS"]), ccy, cal, MOVE[i["BUSINESS_DAY_CONVENTION"]],
                        i["IS_END_OF_MONTH"] == "1", count, projects)


def turn(p, month):
    """The day a leg turns on in a month, counted from the year 0, before it is moved."""
    y, m = month // 12, month % 12 + 1
    end = ql.Date.endOfMonth(ql.Date(1, m, y))
    if p["ROLL_RULE"] == "IMM":
        return ql.Date.nthWeekday(3, ql.Wednesday, m, y)
    return end if p["ROLL_RULE"] == "MONTH_END" else ql.Date(min(int(p["ROLL_DAY"]), end.dayOfMonth()), m, y)


def boundaries(p):
    """The days a leg's periods start and end on, each moved as the leg says."""
    start, first, last, end = (day(p[c]) for c in ("START_DATE", "FIRST_REGULAR_DATE", "LAST_REGULAR_DATE", "END_DATE"))
    n = int(p["FREQUENCY_LENGTH"] or 0)
    if p["FREQUENCY_UNIT"] == "TERM":
        turns = [start, end]
    elif p["FREQUENCY_UNIT"] == "WEEK":
        turns = [first + 7 * n * k for k in range((last - first) // (7 * n) + 1)]
    else:
        of = lambda d: 12 * d.year() + d.month() - 1
        turns = [turn(p, m) for m in range(of(first), of(last) + 1, n)]
    move = lambda d, c: calendar(p["CALENDAR_ID"]).adjust(d, MOVE[p[c]])
    days = [move(d, "BUSINESS_DAY_CONVENTION") for d in turns]
    # an odd period at either end; or the leg's own first and last days, which a contract may print already moved
    if start < first:
        days.insert(0, move(start, "START_DATE_CONVENTION"))
    else:
        days[0] = move(start, "START_DATE_CONVENTION") if start == turns[0] else start
    if last < end:
        days.append(move(end, "END_DATE_CONVENTION"))
    else:
        days[-1] = move(end, "END_DATE_CONVENTION") if end == turns[-1] else end
    return days


def leg(p, over, projects):
    """When each of a leg's periods is paid, and what.  30E/360 (ISDA) reads the last day of the contract, `over`."""
    paid = lambda coupons: [(c.date(), c.amount) for c in coupons]
    count = ql.Thirty360(ql.Thirty360.ISDA, over) if p["DAY_COUNT"] == "THIRTY_E_360_ISDA" else COUNT[p["DAY_COUNT"]]
    terms = dict(nominals=[float(p["NOTIONAL"])], schedule=ql.Schedule(boundaries(p)), paymentCalendar=calendar(p["PAYMENT_CALENDAR_ID"]),
                 paymentLag=int(p["PAYMENT_LAG_DAYS"]))
    move = MOVE[p["PAYMENT_CONVENTION"]]
    if p["RATE_INDEX"] is None:
        return paid(ql.FixedRateLeg(dayCount=count, couponRates=[float(p["FIXED_RATE"])], paymentAdjustment=move, **terms))
    terms.update(index=index(p["RATE_INDEX"], projects), paymentDayCounter=count, paymentConvention=move, spreads=[float(p["SPREAD"] or 0)])
    if p["FIXING_OFFSET_DAYS"] is None:
        back = int(p["LOOKBACK_DAYS"]) if p["IS_OBSERVATION_SHIFT"] == "1" else 0
        if back == 0:
            return paid(ql.OvernightLeg(**terms))
        # a shifted period, over the days that weigh it.  From a closed day QuantLib's own shift counts a start back from the last
        # open day and an end from the next, so two periods share days; ISDA counts both from the day itself
        ix = terms["index"]
        days = ql.Schedule([ix.fixingCalendar().advance(d, -back, ql.Days) for d in boundaries(p)])
        weighed = ql.OvernightLeg(**dict(terms, schedule=days, paymentDayCounter=ix.dayCounter(), spreads=[0.0]))
        return [(c.date(), lambda c=c, w=w: c.nominal() * c.accrualPeriod() * (w.rate() + float(p["SPREAD"])))
                for c, w in zip(map(ql.as_overnight_indexed_coupon, ql.OvernightLeg(**terms)), map(ql.as_overnight_indexed_coupon, weighed))]
    # the rate over the index's own period, not over the coupon's
    coupons = ql.IborLeg(fixingDays=[int(p["FIXING_OFFSET_DAYS"])], withIndexedCoupons=True, **terms)
    if p["PAYMENT_TIMING"] == "PERIOD_END":
        return paid(coupons)

    # an FRA settles at its period's start, discounted over the period at the period's own rate (ql.ForwardRateAgreement's
    # amount, which it works out for a period that is its index's own alone)
    def settles(c):
        years, rate = c.accrualPeriod(), c.indexFixing()
        return c.nominal() * years * (rate - float(p["FIXED_RATE"])) / (1 + years * rate)
    return [(terms["paymentCalendar"].advance(c.accrualStartDate(), terms["paymentLag"], ql.Days, move), lambda c=c: settles(c))
            for c in map(ql.as_floating_rate_coupon, coupons)]


def periods(p, over):
    """A leg's periods, each as a cashflow: its kind, when it starts and ends, the day its rate is fixed, the days that rate is
    read from and until, when it is paid, the part of a year it lasts, and the part its rate is read over."""
    count = ql.Thirty360(ql.Thirty360.ISDA, over) if p["DAY_COUNT"] == "THIRTY_E_360_ISDA" else COUNT[p["DAY_COUNT"]]
    terms = dict(nominals=[1.0], schedule=ql.Schedule(boundaries(p)), paymentCalendar=calendar(p["PAYMENT_CALENDAR_ID"]),
                 paymentLag=int(p["PAYMENT_LAG_DAYS"]))
    move = MOVE[p["PAYMENT_CONVENTION"]]
    if p["RATE_INDEX"] is None:
        return [("FIXED", c.accrualStartDate(), c.accrualEndDate(), None, None, None, c.date(), c.accrualPeriod(), None)
                for c in map(ql.as_coupon, ql.FixedRateLeg(dayCount=count, couponRates=[0.0], paymentAdjustment=move, **terms))]
    ix = index(p["RATE_INDEX"])
    terms.update(index=ix, paymentDayCounter=count, paymentConvention=move)
    years = ix.dayCounter().yearFraction
    if p["FIXING_OFFSET_DAYS"] is None:
        # an overnight rate is weighed by the period's own days, or by those so many open days before each end
        back = int(p["LOOKBACK_DAYS"]) if p["IS_OBSERVATION_SHIFT"] == "1" else 0
        seen = [ix.fixingCalendar().advance(d, -back, ql.Days) if back else d for d in boundaries(p)]
        return [("OVERNIGHT_INDEX", c.accrualStartDate(), c.accrualEndDate(), None, a, z, c.date(), c.accrualPeriod(), years(a, z))
                for c, a, z in zip(map(ql.as_coupon, ql.OvernightLeg(**terms)), seen, seen[1:])]
    found = []
    for c in map(ql.as_floating_rate_coupon, ql.IborLeg(fixingDays=[int(p["FIXING_OFFSET_DAYS"])], withIndexedCoupons=True, **terms)):
        a = ix.valueDate(c.fixingDate())
        z = ix.maturityDate(a)
        late = p["PAYMENT_TIMING"] == "PERIOD_END"
        paid = c.date() if late else terms["paymentCalendar"].advance(c.accrualStartDate(), terms["paymentLag"], ql.Days, move)
        found.append(("TERM_INDEX" if late else "FRA", c.accrualStartDate(), c.accrualEndDate(), c.fixingDate(), a, z, paid, c.accrualPeriod(), years(a, z)))
    return found


def cashflows(valuation):
    """What each contract still pays after a valuation's day, as pricing::cashflows gives it: a row of PR_CASHFLOW for each period of
    each payout, and the cashflows another system booked as they stand.  A known amount lasts the day before the day it is paid,
    open or closed, and that day counts for a year."""
    v = one("RSK_VALUATION", VALUATION_ID=valuation)
    iso, time = one("MD_MARKET", MARKET_ID=v["MARKET_ID"])["MARKET_DATE"], v["VALUATION_TS"]
    text = lambda d: d and d.ISO()
    for name in sorted({t["INSTRUMENT_ID"] for t in rows("PR_TERMS")}):
        terms = in_force("PR_TERMS", iso, time, INSTRUMENT_ID=name)
        if len(terms) != 1:
            continue
        key = dict(INSTRUMENT_ID=name, TERMS_VERSION=terms[0]["TERMS_VERSION"])
        legs = rows("PR_RATE_PAYOUT", **key)
        for p in rows("PR_PAYOUT", **key):
            if p["PAYOUT_KIND"] == "AMOUNT":
                a = one("PR_AMOUNT_PAYOUT", PAYOUT_ID=p["PAYOUT_ID"], **key)
                moved = lambda d: calendar(a["PAYMENT_CALENDAR_ID"]).adjust(d, MOVE[a["BUSINESS_DAY_CONVENTION"]])
                ccy, of, found = a["CCY"], (None, float(a["AMOUNT"]), 1.0, 0.0), [("FIXED", moved(day(a["PAY_DATE"])) - 1, moved(day(a["PAY_DATE"])), None, None, None, moved(day(a["PAY_DATE"])), 1.0, None)]
            else:
                a = one("PR_RATE_PAYOUT", PAYOUT_ID=p["PAYOUT_ID"], **key)
                floats, early = a["RATE_INDEX"] is not None, a["PAYMENT_TIMING"] != "PERIOD_END"
                of = (a["RATE_INDEX"], float(a["NOTIONAL"]), float(a["FIXED_RATE"] or 0.0) if early or not floats else 0.0, float(a["SPREAD"] or 0.0) if floats and not early else 0.0)
                ccy, found = a["CCY"], periods(a, max(boundaries(x)[-1] for x in legs))
            for n, (kind, starts, ends, fixes, a0, z0, paid, years, over) in enumerate(found):
                if paid > day(iso):
                    yield (valuation, name, key["TERMS_VERSION"], p["PAYOUT_ID"], n + 1, ccy, kind, of[0], text(starts), text(ends), text(fixes), text(a0), text(z0), text(paid),
                           years, over, of[1], of[2], of[3], float(p["DIRECTION"]))
        for c in rows("PR_CASHFLOW", **key):
            if c["PAY_DATE"] > iso:
                yield (valuation, name, key["TERMS_VERSION"], c["LEG_ID"], int(c["CF_IDX"]), c["CCY"], c["COUPON_TYPE"], c["RATE_INDEX"], c["ACCRUAL_START_DATE"], c["ACCRUAL_END_DATE"], c["FIXING_DATE"],
                       c["OBS_START_DATE"], c["OBS_END_DATE"], c["PAY_DATE"], float(c["DCF"]), c["OBS_DCF"] and float(c["OBS_DCF"]), float(c["NOTIONAL"]), float(c["FIXED_RATE"]), float(c["SPREAD"]), float(c["PAY_RECEIVE"]))


CASHFLOWS = ("VALUATION_ID,INSTRUMENT_ID,TERMS_VERSION,LEG_ID,CF_IDX,CCY,COUPON_TYPE,RATE_INDEX,ACCRUAL_START_DATE,ACCRUAL_END_DATE,FIXING_DATE,OBS_START_DATE,"
             "OBS_END_DATE,PAY_DATE,DCF,OBS_DCF,NOTIONAL,FIXED_RATE,SPREAD,PAY_RECEIVE")


def booked_legs(key):
    legs = {}
    for c in rows("PR_CASHFLOW", **key):
        legs.setdefault((c["LEG_ID"], c["CCY"]), []).append(c)
    return legs


def amount(c, today, model, market, csa):
    """What a cashflow another system booked pays: at its fixed rate, or at its index's, over the days it says itself."""
    rate = float(c["FIXED_RATE"]) + float(c["SPREAD"])
    if c["RATE_INDEX"]:
        fixes, name = day(c["FIXING_DATE"] or c["OBS_START_DATE"]), one("MD_INDEX_BINDING", MODEL_ID=model, CSA=csa, RATE_INDEX=c["RATE_INDEX"])["PROJ_CURVE_ID"]
        p = curve(model, market, name).discount
        if index(c["RATE_INDEX"]).hasHistoricalFixing(fixes):
            rate += index(c["RATE_INDEX"]).fixing(fixes)
        elif fixes < day(today):
            raise ValueError("no fixing of %s on %s" % (c["RATE_INDEX"], fixes))
        else:
            rate += (p(day(c["OBS_START_DATE"])) / p(day(c["OBS_END_DATE"])) - 1) / float(c["OBS_DCF"])
    return float(c["NOTIONAL"]) * float(c["PAY_RECEIVE"]) * float(c["DCF"]) * rate


def values(valuation, model):
    v = one("RSK_VALUATION", VALUATION_ID=valuation)
    iso, time, market = one("MD_MARKET", MARKET_ID=v["MARKET_ID"])["MARKET_DATE"], v["VALUATION_TS"], v["MARKET_ID"]
    today = day(iso)
    ql.Settings.instance().evaluationDate = today
    ql.IndexManager.instance().clearHistories()
    for f in sorted(rows("MD_FIXING"), key=lambda f: f["RECEIVED_AT"]):
        if f["FIXING_DATE"] <= iso and f["RECEIVED_AT"] <= time:
            index(f["RATE_INDEX"]).addFixing(day(f["FIXING_DATE"]), float(f["FIXING_RATE"]), True)
    for t in rows("TC_TRADE"):
        for r in in_force("TC_TRADE_VERSION", iso, time, TRADE_ID=t["TRADE_ID"]):
            if r["VERSION_STATUS"] == "CANCELLED":
                continue
            pair = dict(BOOKING_ENTITY_ID=one("CB_BOOK", BOOK_ID=r["BOOK_ID"])["LEGAL_ENTITY_ID"],
                        COUNTERPARTY_ENTITY_ID=one("TC_COUNTERPARTY", COUNTERPARTY_ID=r["COUNTERPARTY_ID"])["ENTITY_ID"])
            csa = r["SIDE_LETTER_CSA"] or in_force("TC_ENTITY_CSA", iso, time, **pair)[0]["CSA"]
            discount = lambda ccy: curve(model, market, one("MD_DISCOUNT_BINDING", MODEL_ID=model, CCY=ccy, CSA=csa)["DISCOUNT_CURVE_ID"]).discount
            held = {"BUY": 1, "BOT": 1, "SELL": -1, "SS": -1}[r["SIDE"]] * float(r["VERSION_QUANTITY"])
            if held:
                terms = in_force("PR_TERMS", iso, time, INSTRUMENT_ID=r["INSTRUMENT_ID"])[0]
                key = dict(INSTRUMENT_ID=r["INSTRUMENT_ID"], TERMS_VERSION=terms["TERMS_VERSION"])
                legs = rows("PR_RATE_PAYOUT", **key)
                for p in rows("PR_PAYOUT", **key):
                    if p["PAYOUT_KIND"] == "AMOUNT":
                        a = one("PR_AMOUNT_PAYOUT", PAYOUT_ID=p["PAYOUT_ID"], **key)
                        ccy, flows = a["CCY"], [(calendar(a["PAYMENT_CALENDAR_ID"]).adjust(day(a["PAY_DATE"]), MOVE[a["BUSINESS_DAY_CONVENTION"]]), lambda a=a: float(a["AMOUNT"]))]
                    else:
                        a = one("PR_RATE_PAYOUT", PAYOUT_ID=p["PAYOUT_ID"], **key)
                        bound = a["RATE_INDEX"] and one("MD_INDEX_BINDING", MODEL_ID=model, CSA=csa, RATE_INDEX=a["RATE_INDEX"])["PROJ_CURVE_ID"]
                        ccy, flows = a["CCY"], leg(a, max(boundaries(x)[-1] for x in legs), bound and curve(model, market, bound))
                    worth = sum(amount() * discount(ccy)(d) for d, amount in flows if d > today)
                    yield valuation, model, t["TRADE_ID"], "PAYOUT", p["PAYOUT_ID"], ccy, held * int(p["DIRECTION"]) * worth + 0.0
                for (leg_id, ccy), flows in booked_legs(key).items():
                    worth = sum(amount(c, iso, model, market, csa) * discount(ccy)(day(c["PAY_DATE"])) for c in flows if c["PAY_DATE"] > iso)
                    yield valuation, model, t["TRADE_ID"], "PAYOUT", leg_id, ccy, held * worth + 0.0
            for p in in_force("TC_TRADE_PAYMENT", iso, time, TRADE_ID=t["TRADE_ID"]):
                if p["PAY_DATE"] > iso:
                    yield valuation, model, t["TRADE_ID"], "PAYMENT", p["PAYMENT_ID"], p["CCY"], float(p["AMOUNT"]) * discount(p["CCY"])(day(p["PAY_DATE"]))


def deltas(valuation, model):
    """What each trade gains as the zero rate at one point of one curve rises by a basis point, the others staying.  Its value is taken with
    the point 1 and 2 basis points higher and lower, and the two slopes put together (Richardson) so that only rounding is left."""
    global MOVED
    found = {}
    for k in rows("MD_CURVE_KNOT", MODEL_ID=model, MARKET_ID=one("RSK_VALUATION", VALUATION_ID=valuation)["MARKET_ID"]):
        for move, times in ((1e-4, 4 / 6), (-1e-4, -4 / 6), (2e-4, -1 / 12), (-2e-4, 1 / 12)):
            MOVED = (k["CURVE_ID"], k["PILLAR"], move)
            for _, _, trade, _, _, ccy, value in values(valuation, model):
                key = valuation, model, trade, k["CURVE_ID"], k["PILLAR"], ccy
                found[key] = found.get(key, 0.0) + times * value
    MOVED = (None, None, 0.0)
    return [(*k, round(v, 8)) for k, v in sorted(found.items()) if abs(v) > 1e-7]


def schedules(write):
    """Every contract's cashflows at NOON, and at each later valuation the ones NOON's lack: those of a contract whose terms were
    corrected since.  The rest of NOON's that a later day still pays are not written again."""
    found = list(cashflows("NOON"))
    first = {r[1:] for r in found}
    found += [r for v in ("EVENING", "SEPTEMBER") for r in cashflows(v) if r[1:] not in first]
    text = [",".join("" if x is None else repr(x) if isinstance(x, float) else str(x) for x in r) for r in found]
    path = HERE / "quantlib-cashflows.csv"
    if write:
        path.write_text(CASHFLOWS + "\n" + "".join(t + "\n" for t in text))
        print(len(found), "written to", path.name)
        return 0
    before = path.read_text().splitlines()[1:]
    off = sorted(set(before) ^ set(text))
    for t in off:
        print("kept" if t in before else "now", t)
    print(len(off), "of", len(text), "in", path.name, "differ")
    return len(off)


def kept(name, columns, found, write):
    """The file's answers written, or how many of them have changed."""
    path = HERE / name
    if write:
        path.write_text(columns + "\n" + "".join(",".join(map(str, r[:-1])) + ",%r\n" % r[-1] for r in found))
        print(len(found), "written to", name)
        return 0
    before = {tuple(r.values())[:-1]: float(list(r.values())[-1]) for r in csv.DictReader(path.read_text().splitlines())}
    now = {r[:-1]: r[-1] for r in found}
    off = [k for k in sorted(set(before) | set(now)) if k not in before or k not in now or abs(before[k] - now[k]) > 1e-6]
    for k in off:
        print(*k, "kept", before.get(k), "now", now.get(k))
    print(len(off), "of", len(now), "in", name, "differ")
    return len(off)


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in ("--write", "--check") or ql.__version__ != "1.44.1":
        sys.exit(__doc__ + "\nthis is QuantLib " + ql.__version__)
    write = sys.argv[1] == "--write"
    runs = [(v["VALUATION_ID"], m) for v in rows("RSK_VALUATION") for m in ("MAIN", "OTHER") if rows("MD_CURVE_KNOT", MODEL_ID=m, MARKET_ID=v["MARKET_ID"])]
    off = kept("quantlib.csv", "VALUATION_ID,MODEL_ID,TRADE_ID,PART,PART_ID,CCY,VALUE", [r for run in runs for r in values(*run)], write)
    with multiprocessing.Pool() as pool:
        found = [r for part in pool.starmap(deltas, runs) for r in part]
    off += kept("quantlib-deltas.csv", "VALUATION_ID,MODEL_ID,TRADE_ID,CURVE_ID,PILLAR,CCY,DELTA", found, write)
    off += schedules(write)
    sys.exit(1 if off else 0)


if __name__ == "__main__":
    main()
