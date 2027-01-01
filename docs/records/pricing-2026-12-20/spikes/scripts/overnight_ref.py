"""QuantLib's overnight compounded coupon against version 1's formula, N ((C - 1) tau / tau_C + s tau): every variant
(plain, a lookback, a shift, a lockout) under three coupon day counts. C is compounded over the days that weight it
(the shifted period's under a shift, else the accrual period's), and tau_C is that period's year fraction by the
index's day count. Prints each case's worst error over 36 quarterly coupons, with the ratio and without it.
usage: overnight_ref.py"""
import QuantLib as ql

today = ql.Date(2, 1, 2026)
ql.Settings.instance().evaluationDate = today
curve = ql.FlatForward(today, 0.05, ql.Actual365Fixed())
index = ql.Sofr(ql.YieldTermStructureHandle(curve))
cal, index_dc = index.fixingCalendar(), index.dayCounter()
SPREAD = 0.001

def days(a, b):
    out = [a]
    while out[-1] < b:
        out.append(cal.advance(out[-1], 1, ql.Days))
    return out

def forward(d):
    e = cal.advance(d, 1, ql.Days)
    return (curve.discount(d) / curve.discount(e) - 1) / index_dc.yearFraction(d, e)

def coupon(start, end, dc, shift, lookback, lockout):
    leg = ql.OvernightLeg(nominals=[1.0], schedule=ql.Schedule([start, end], cal, ql.Unadjusted), index=index,
                          paymentDayCounter=dc, spreads=[SPREAD], lookbackDays=lookback, lockoutDays=lockout,
                          applyObservationShift=shift)
    fixed = days(cal.advance(start, -lookback, ql.Days), cal.advance(end, -lookback, ql.Days))
    weights = fixed if shift else days(start, end)
    n = len(weights) - 1
    growth = 1.0
    for i in range(n):
        growth *= 1 + forward(fixed[min(i, n - lockout - 1)]) * index_dc.yearFraction(weights[i], weights[i + 1])
    tau, tau_c = dc.yearFraction(start, end), index_dc.yearFraction(weights[0], weights[-1])
    return leg[0].amount(), (growth - 1) * tau / tau_c + SPREAD * tau, growth - 1 + SPREAD * tau

print("QuantLib", ql.__version__, index.name(), index_dc.name())
for dc in (ql.Actual360(), ql.Actual365Fixed(), ql.Thirty360(ql.Thirty360.BondBasis)):
    for shift, lookback, lockout in ((False, 0, 0), (False, 5, 0), (True, 5, 0), (False, 0, 3), (True, 5, 3)):
        with_ratio = without = 0.0
        for k in range(36):
            at = ql.Date(20, 1, 2026) + ql.Period(k, ql.Months)
            q, right, wrong = coupon(cal.adjust(at), cal.adjust(at + ql.Period(3, ql.Months)), dc, shift, lookback,
                                     lockout)
            with_ratio, without = max(with_ratio, abs(right - q)), max(without, abs(wrong - q))
        print("%-22s shift=%d lookback=%d lockout=%d  with the ratio %.1e  without it %.1e"
              % (dc.name(), shift, lookback, lockout, with_ratio, without))
