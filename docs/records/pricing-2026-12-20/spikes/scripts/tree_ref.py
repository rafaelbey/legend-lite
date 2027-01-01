"""QuantLib's CRR American put prices for the tree spike: S0 100, r 5%, q 2%, vol 30%, 1 year; strikes 80..120."""
import sys
import QuantLib as ql

S0, R, Q, SIG = 100.0, 0.05, 0.02, 0.30


def price(k, steps):
    today = ql.Date(15, 1, 2025)
    ql.Settings.instance().evaluationDate = today
    dc = ql.Actual365Fixed()
    process = ql.BlackScholesMertonProcess(
        ql.QuoteHandle(ql.SimpleQuote(S0)),
        ql.YieldTermStructureHandle(ql.FlatForward(today, Q, dc)),
        ql.YieldTermStructureHandle(ql.FlatForward(today, R, dc)),
        ql.BlackVolTermStructureHandle(ql.BlackConstantVol(today, ql.NullCalendar(), SIG, dc)))
    opt = ql.VanillaOption(ql.PlainVanillaPayoff(ql.Option.Put, k), ql.AmericanExercise(today, today + 365))
    opt.setPricingEngine(ql.BinomialVanillaEngine(process, "crr", steps))
    return opt.NPV()


n, steps = int(sys.argv[1]), int(sys.argv[2])
ks = [80.0 + 40.0 * i / max(n - 1, 1) for i in range(n)]
print(", ".join(repr(price(k, steps)) for k in ks))
