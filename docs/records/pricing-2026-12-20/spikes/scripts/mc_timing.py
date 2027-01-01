import time, math, sys, numpy as np, QuantLib as ql
sys.argv = ["x", "1000000", "/dev/null"]
t0 = time.perf_counter()
exec(open("mc_ref.py").read().split("# QuantLib references")[0])
S0, K, r, q, vol, T, M = 100.0, 100.0, 0.05, 0.02, 0.3, 1.0, 12
N = 1000000
n = np.arange(N, dtype=float) + 1.0
t0 = time.perf_counter()
g12 = rd_g(M); ig = 1.0 / g12
alpha = np.array([math.exp(m * math.log(ig)) - math.floor(math.exp(m * math.log(ig))) for m in range(1, M + 1)])
u = 0.5 + n[:, None] * alpha[None, :]; u = u - np.floor(u)
z = ppnd16(u.ravel()).reshape(u.shape)
dt = T / M
ls = np.cumsum((r - q - 0.5 * vol * vol) * dt + vol * math.sqrt(dt) * z, axis=1)
a = np.mean(np.exp(math.log(S0) + ls), axis=1)
ari = math.exp(-r * T) * np.mean(np.maximum(a - K, 0.0))
print("numpy 1M x 12 asian: %.0f ms" % ((time.perf_counter() - t0) * 1000))
ref = ql.Date(15, 1, 2026); ql.Settings.instance().evaluationDate = ref
dc = ql.Thirty360(ql.Thirty360.BondBasis)
proc = ql.BlackScholesMertonProcess(ql.QuoteHandle(ql.SimpleQuote(S0)),
    ql.YieldTermStructureHandle(ql.FlatForward(ref, q, dc, ql.Continuous)),
    ql.YieldTermStructureHandle(ql.FlatForward(ref, r, dc, ql.Continuous)),
    ql.BlackVolTermStructureHandle(ql.BlackConstantVol(ref, ql.NullCalendar(), vol, dc)))
payoff = ql.PlainVanillaPayoff(ql.Option.Call, K)
fix = [ref + ql.Period(m, ql.Months) for m in range(1, M + 1)]
for cv in (False, True):
    ari = ql.DiscreteAveragingAsianOption(ql.Average.Arithmetic, 0.0, 0, fix, payoff, ql.EuropeanExercise(ql.Date(15, 1, 2027)))
    ari.setPricingEngine(ql.MCDiscreteArithmeticAPEngine(proc, "lowdiscrepancy", requiredSamples=1000000, controlVariate=cv))
    t0 = time.perf_counter(); v = ari.NPV()
    print("QuantLib MC arithmetic 1M sobol cv=%s: %.0f ms (%.6f)" % (cv, (time.perf_counter() - t0) * 1000, v))
