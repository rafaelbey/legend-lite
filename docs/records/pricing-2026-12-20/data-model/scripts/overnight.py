"""Version 1's shortcut for an overnight coupon: growth = P(start) / P(end).  Is it exact when a period ends on a day the
index does not fix?  SOFR fixes on US government bond days; a New York bank day such as Good Friday is not one."""
import QuantLib as ql
from trades import *
NY = ql.UnitedStates(ql.UnitedStates.FederalReserve)
def coupon(s, e, inside=False, spread=0.0, lookback=None):
    kw = {} if lookback is None else dict(lookbackDays=lookback)
    lg = ql.OvernightLeg(nominals=[1e7], schedule=ql.Schedule([s, e]), index=qindex("SOFR"), paymentDayCounter=DC["ACT/360"],
                         paymentConvention=ql.Following, spreads=[spread], paymentCalendar=NY, paymentLag=0, compoundSpreadDaily=inside, **kw)
    return lg[0].amount()
P = CV["USD"].discount
print("%-46s %14s %14s %10s" % ("period", "QuantLib", "P(s)/P(e) - 1", "apart"))
for name, s, e in [("both days are SOFR days", "2027-01-15", "2027-04-15"), ("ends on Good Friday, 26 March 2027", "2026-12-28", "2027-03-26"),
                   ("starts on Good Friday, 26 March 2027", "2027-03-26", "2027-06-28"), ("ends on Columbus Day, 11 October 2027", "2027-07-12", "2027-10-11")]:
    s, e = D(s), D(e); q = coupon(s, e); t = 1e7 * (P(s) / P(e) - 1)
    print("%-46s %14.6f %14.6f %10.6f   SOFR day: %s, %s; bank day: %s, %s" % (name, q, t, q - t, USNY.isBusinessDay(s), USNY.isBusinessDay(e), NY.isBusinessDay(s), NY.isBusinessDay(e)))
print("\nthe spread inside the compounding, 1%: QuantLib's coupon, on a period still to come")
s, e = D("2027-01-15"), D("2027-04-15")
for lb in (None, 0, 1, 5):
    print("  lookback", lb, "without spread %.2f, with %.2f" % (coupon(s, e, True, 0.0, lb), coupon(s, e, True, .01, lb)))
print("\nlock-out: the last fixing dates of one coupon.  ISDA's memo on compounding: a lock-out of 5 uses one fixing 5 times")
for n in (0, 1, 2, 5):
    lg = ql.OvernightLeg(nominals=[1e7], schedule=ql.Schedule([D("2027-02-01"), D("2027-03-01")]), index=qindex("SOFR"), lockoutDays=n)
    f = [d.ISO() for d in ql.as_overnight_indexed_coupon(lg[0]).fixingDates()]
    print("  QuantLib's lockoutDays", n, "uses its last fixing", f.count(f[-1]), "times")
print("\na 5-day shift on a period from Good Friday 26 March 2027: its first fixing day")
c = ql.as_overnight_indexed_coupon(ql.OvernightLeg(nominals=[1e7], schedule=ql.Schedule([D("2027-03-26"), D("2027-06-28")]), index=qindex("SOFR"),
                                                   paymentDayCounter=DC["ACT/360"], lookbackDays=5, applyObservationShift=True)[0])
print("  QuantLib's %s; five fixing days before the 26th is %s" % (c.valueDates()[0].ISO(), USNY.advance(D("2027-03-26"), -5, ql.Days).ISO()))
