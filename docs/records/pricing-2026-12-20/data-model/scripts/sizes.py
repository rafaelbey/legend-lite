"""What each fault costs on a notional of 10 million, on trades.py's curves: the right value, and the one the tables would
give.  usage: sizes.py   (needs QuantLib 1.44.1)"""
import math
import QuantLib as ql
import trades as T
from trades import leg, truth, D, CV, DC, CALS, USNY, TGT, VD, A365

U, E = "USD", "EUR"


def payer(k, start, end, n=1e7):        # as its buyer sees it: pays fixed, receives SOFR
    return [leg(-1, "FIXED", U, start, end, 12, "USNY", "ACT/360", k, lag=2, n=n), leg(1, "ON", U, start, end, 12, "USNY", "ACT/360", index="SOFR", lag=2, n=n)]


def value(legs): return sum(map(truth, legs))
def say(what, right, got): print("%-88s right %12.0f   given %12.0f   apart %12.0f" % (what, right, got, got - right))


ten = dict(T.TRADES)["SOFR swap, 10y"]
say("a 10-year swap whose floating payout is lost", value(ten), truth(ten[0]))
off = payer(.0300, "2026-12-23", "2036-12-23")
say("a 10-year 3% payer bought today at its value, to be paid in two days", 0, value(off))
say("a 3% payer to 2030, 40% of it ended from June 2027, booked as a quantity of 0.6", value(payer(.03, "2026-12-23", "2030-12-23", 6e6)) + value(payer(.03, "2026-12-23", "2027-06-23", 4e6)),
    value(payer(.03, "2026-12-23", "2030-12-23", 6e6)))

# a stress stored pillar by pillar, on a market whose curve has gained a 4-year point
P = ["1Y", "2Y", "3Y", "5Y", "7Y", "10Y"]; Q = P[:3] + ["4Y"] + P[3:]
flat = CV[U]


def move(pillars, moved):
    ds = [VD] + [VD + ql.Period(p) for p in pillars]
    h = ql.ZeroCurve(ds, [flat.zeroRate(A365.yearFraction(VD, d) or 1 / 365, ql.Continuous, True).rate() + (.01 if p in moved else 0) for p, d in zip([pillars[0]] + pillars, ds)],
                     A365, ql.NullCalendar(), ql.Linear(), ql.Continuous)
    h.enableExtrapolation(); CV[U] = ql.YieldTermStructureHandle(h)
    v = value(payer(.0365, "2026-12-23", "2030-12-23")); CV[U] = flat
    return v


say("rates up 1%, a row a pillar, once the curve has a 4-year one: a 4-year payer's gain", move(Q, Q) - move(Q, []), move(Q, P) - move(Q, []))

# one index, two clearing houses: a swap done at Eurex's market rate, 2bp above LCH's, valued on LCH's curve
a = [leg(-1, "FIXED", E, "2026-12-23", "2036-12-23", 12, "TARGET", "30/360", 1.0), leg(1, "TERM", E, "2026-12-23", "2036-12-23", 6, "TARGET", "ACT/360", index="E6M")]
par = truth(a[1]) / -truth(a[0])
say("a 10-year swap done at one clearing house's rate, on the curve of another 2bp lower", 0, value([dict(a[0], rate=par + .0002), a[1]]))

# an Australian forward rate agreement settled by ISDA's formula
F, K, t = .0425, .0325, 91 / 365
say("a 3-month Australian FRA 100bp under the forward, settled ISDA's way", 1e7 * (1 / (1 + K * t) - 1 / (1 + F * t)), 1e7 * t * (F - K) / (1 + F * t))

# what a rerun loses when something it read has moved
P0, flows = flat.discount, []
s = list(ql.Schedule(D("2026-12-23"), D("2036-12-23"), ql.Period("1Y"), USNY, ql.ModifiedFollowing, ql.ModifiedFollowing, ql.DateGeneration.Backward, False))
for x, y in zip(s, s[1:]):
    flows.append((USNY.advance(y, 2, ql.Days), 1e7 * ((P0(x) / P0(y) - 1) - .03 * DC["ACT/360"].yearFraction(x, y))))
disc = lambda up: sum(c * P0(d) * math.exp(-up * A365.yearFraction(VD, d)) for d, c in flows)
say("a 10-year 3% payer, its collateral terms read as another's, whose curve is 25bp higher", disc(0), disc(.0025))
base, whole, fixed = [truth(L) for L in ten], 0, 0
for d in [ql.Date(k, 12, y) for y in range(2026, 2037) for k in range(16, 32)]:
    if d > VD and USNY.isBusinessDay(d):
        USNY.addHoliday(d); v = [truth(L) for L in ten]; USNY.removeHoliday(d)
        whole, fixed = max(whole, abs(sum(v) - sum(base))), max(fixed, abs(v[0] - base[0]))
print("one December holiday added to a 10-year swap's calendar: the swap moves by up to %.0f, its fixed leg alone by %.0f" % (whole, fixed))

print("\ntwo business days before Saturday 15 May 2027: %s; by the count of days open so far, less two: %s" % (TGT.advance(D("2027-05-15"), -2, ql.Days).ISO(), TGT.advance(D("2027-05-14"), -2, ql.Days).ISO()))
NY = ql.UnitedStates(ql.UnitedStates.FederalReserve)
for name, conv in (("New York bank days, modified following", ql.ModifiedFollowing), ("dates that are not moved", ql.Unadjusted)):
    far, n = (0, ""), 0
    for k in range(0, 1460):
        for m in (3, 12):
            x, y = NY.adjust(D("2027-01-02") + k, conv), NY.adjust(D("2027-01-02") + k + ql.Period(m, ql.Months), conv)
            if x < y:
                g = ql.OvernightLeg(nominals=[1e7], schedule=ql.Schedule([x, y]), index=T.qindex("SOFR"), paymentDayCounter=DC["ACT/360"], paymentConvention=ql.Unadjusted,
                                    paymentCalendar=ql.NullCalendar(), paymentLag=0)[0].amount() - 1e7 * (P0(x) / P0(y) - 1)
                n += abs(g) > 1e-3; far = max(far, (abs(g), x.ISO()))
    print("SOFR coupon as P(start)/P(end), %-40s off by more than 0.001 in %4d of 2,920 periods, by %.2f at most (from %s)" % (name + ":", n, *far))
