import time, QuantLib as ql
# Bermudan swaptions on the Hull-White tree: 100 strikes x 600 steps, as the spike
a, sigma, r0, N0 = 0.1, 0.01, 0.03, 100.0
ref = ql.Date(15, 1, 2026); ql.Settings.instance().evaluationDate = ref
dc = ql.Thirty360(ql.Thirty360.BondBasis); cal = ql.NullCalendar()
ts = ql.YieldTermStructureHandle(ql.FlatForward(ref, r0, dc, ql.Continuous, ql.Annual))
index = ql.IborIndex("X1Y", ql.Period(1, ql.Years), 0, ql.USDCurrency(), cal, ql.Unadjusted, False, dc, ts)
sched = ql.Schedule(ql.Date(15, 1, 2027), ql.Date(15, 1, 2032), ql.Period(1, ql.Years), cal, ql.Unadjusted,
                    ql.Unadjusted, ql.DateGeneration.Forward, False)
model = ql.HullWhite(ts, a, sigma)
ex = ql.BermudanExercise([sched[i] for i in range(5)])
t0 = time.perf_counter()
for i in range(100):
    K = 0.02 + 0.02 * i / 99
    sw = ql.Swaption(ql.VanillaSwap(ql.VanillaSwap.Payer, N0, sched, K, dc, sched, index, 0.0, dc), ex)
    sw.setPricingEngine(ql.TreeSwaptionEngine(model, 600))
    sw.NPV()
print("QuantLib HW 100 x 600: %.1f ms" % ((time.perf_counter() - t0) * 1000))
# American puts on CRR: 100 strikes x 1000 steps
ql.Settings.instance().evaluationDate = ql.Date(15, 1, 2026)
proc = ql.BlackScholesMertonProcess(ql.QuoteHandle(ql.SimpleQuote(100.0)),
    ql.YieldTermStructureHandle(ql.FlatForward(ref, 0.02, ql.Actual365Fixed())),
    ql.YieldTermStructureHandle(ql.FlatForward(ref, 0.05, ql.Actual365Fixed())),
    ql.BlackVolTermStructureHandle(ql.BlackConstantVol(ref, ql.NullCalendar(), 0.3, ql.Actual365Fixed())))
t0 = time.perf_counter()
for i in range(100):
    opt = ql.VanillaOption(ql.PlainVanillaPayoff(ql.Option.Put, 80 + 40 * i / 99), ql.AmericanExercise(ref, ref + 365))
    opt.setPricingEngine(ql.BinomialVanillaEngine(proc, "crr", 1000))
    opt.NPV()
print("QuantLib CRR 100 x 1000: %.1f ms" % ((time.perf_counter() - t0) * 1000))
