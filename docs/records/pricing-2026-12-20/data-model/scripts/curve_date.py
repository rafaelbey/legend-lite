"""A curve's knots are measured from the day it was built.  What happens if no table says which day that was, and the same
knots are read a day or a weekend later?  A 5-year SOFR swap of 10 million, receiving fixed at the rate that makes it
worth nothing on the curve's own day.  usage: curve_date.py   (needs QuantLib 1.44.1)"""
import math
import QuantLib as ql
NY, A365, A360, N = ql.UnitedStates(ql.UnitedStates.SOFR), ql.Actual365Fixed(), ql.Actual360(), 1e7


def knots(day):
    """Zero rates rising from 3% to 4% at five years, and the discount factors they give, both from `day`."""
    ds = [day] + [NY.advance(day, ql.Period(p)) for p in ["1W", "1M", "3M", "6M", "1Y", "2Y", "3Y", "4Y", "5Y", "7Y", "10Y"]]
    zs = [0.03 + 0.01 * min(A365.yearFraction(day, d), 7) / 5 for d in ds]
    return ds, zs, [math.exp(-z * A365.yearFraction(day, d)) for z, d in zip(zs, ds)]


def curve(ds, vs, zero):
    c = ql.ZeroCurve(ds, vs, A365, ql.NullCalendar(), ql.Linear(), ql.Continuous) if zero else ql.DiscountCurve(ds, vs, A365)
    c.enableExtrapolation()
    return c


def value(P, start, k):
    s = list(ql.Schedule(start, start + ql.Period(5, ql.Years), ql.Period(1, ql.Years), NY, ql.ModifiedFollowing,
                         ql.ModifiedFollowing, ql.DateGeneration.Backward, False))
    fixed = sum(k * A360.yearFraction(a, b) * P(NY.advance(b, 2, ql.Days)) for a, b in zip(s, s[1:]))
    floating = sum((P(a) / P(b) - 1) * P(NY.advance(b, 2, ql.Days)) for a, b in zip(s, s[1:]))
    return N * (fixed - floating)


for name, day, later in [("Monday's curve, read on Tuesday", ql.Date(14, 12, 2026), ql.Date(15, 12, 2026)),
                         ("Friday's curve, read on Monday", ql.Date(11, 12, 2026), ql.Date(14, 12, 2026))]:
    start = NY.advance(day, 2, ql.Days)
    ds, zs, ps = knots(day)
    for kind, vs in (("discount factors", ps), ("zero rates", zs)):
        own = curve(ds, vs, kind == "zero rates")
        a, b = value(own.discount, start, 0.0), value(own.discount, start, 0.01)
        k = 0.01 * -a / (b - a)
        right = value(lambda d: own.discount(d) / own.discount(later), start, k)
        # what a table with no curve date gives: the same dated knots, measured from the later day
        keep = [i for i, d in enumerate(ds) if d > later]
        stale = curve([later] + [ds[i] for i in keep], [1.0 if kind == "discount factors" else vs[0]] + [vs[i] for i in keep], kind == "zero rates")
        print("%-34s knots hold %-17s right %8.2f   read without its day %9.2f   wrong by %9.2f" % (
            name, kind, right, value(stale.discount, start, k), value(stale.discount, start, k) - right))
