"""References for the Monte Carlo spike: QuantLib's European (analytic), discrete geometric Asian (analytic) and
discrete arithmetic Asian (MC with a control variate) calls, S0 100, K 100, r 5%, q 2%, vol 30%, 1y, 12 monthly
fixings, 30/360; and the spike's own estimator re-implemented in numpy (R-sequence, Wichura's AS241), so lite's
answers can be checked to the last digits. usage: mc_ref.py <paths>"""
import math, sys
import numpy as np
import QuantLib as ql

N = int(sys.argv[1])
S0, K, r, q, vol, T, M = 100.0, 100.0, 0.05, 0.02, 0.3, 1.0, 12

def rd_g(d):
    g = 2.0
    for _ in range(200):
        g = (1.0 + g) ** (1.0 / (d + 1))
    return g

def ppnd16(p):
    p = np.asarray(p, dtype=float)
    q_ = p - 0.5
    out = np.empty_like(p)
    c = np.abs(q_) <= 0.425
    rr = 0.180625 - q_[c] * q_[c]
    out[c] = q_[c] * (((((((2509.0809287301226727 * rr + 33430.575583588128105) * rr + 67265.770927008700853) * rr
              + 45921.953931549871457) * rr + 13731.693765509461125) * rr + 1971.5909503065514427) * rr
              + 133.14166789178437745) * rr + 3.387132872796366608) / (((((((5226.495278852545925 * rr
              + 28729.085735721942674) * rr + 39307.89580009271061) * rr + 21213.794301586595867) * rr
              + 5394.1960214247511077) * rr + 687.1870074920579083) * rr + 42.313330701600911252) * rr + 1.0)
    t = ~c
    r0 = np.where(q_[t] < 0.0, p[t], 1.0 - p[t])
    rr = np.sqrt(0.0 - np.log(r0))
    s1 = rr - 1.6
    v1 = (((((((7.7454501427834140764e-4 * s1 + 0.0227238449892691845833) * s1 + 0.24178072517745061177) * s1
           + 1.27045825245236838258) * s1 + 3.64784832476320460504) * s1 + 5.7694972214606914055) * s1
           + 4.6303378461565452959) * s1 + 1.42343711074968357734) / (((((((1.05075007164441684324e-9 * s1
           + 5.475938084995344946e-4) * s1 + 0.0151986665636164571966) * s1 + 0.14810397642748007459) * s1
           + 0.68976733498510000455) * s1 + 1.6763848301838038494) * s1 + 2.05319162663775882187) * s1 + 1.0)
    s2 = rr - 5.0
    v2 = (((((((2.01033439929228813265e-7 * s2 + 2.71155556874348757815e-5) * s2 + 0.0012426609473880784386) * s2
           + 0.026532189526576123093) * s2 + 0.29656057182850489123) * s2 + 1.7848265399172913358) * s2
           + 5.4637849111641143699) * s2 + 6.6579046435011037772) / (((((((2.04426310338993978564e-15 * s2
           + 1.4215117583164458887e-7) * s2 + 1.8463183175100546818e-5) * s2 + 7.868691311456132591e-4) * s2
           + 0.0148753612908506148525) * s2 + 0.13692988092273580531) * s2 + 0.59983220655588793769) * s2 + 1.0)
    v = np.where(rr <= 5.0, v1, v2)
    out[t] = np.where(q_[t] < 0.0, 0.0 - v, v)
    return out

# QuantLib references
ref = ql.Date(15, 1, 2026)
ql.Settings.instance().evaluationDate = ref
dc = ql.Thirty360(ql.Thirty360.BondBasis)
proc = ql.BlackScholesMertonProcess(ql.QuoteHandle(ql.SimpleQuote(S0)),
    ql.YieldTermStructureHandle(ql.FlatForward(ref, q, dc, ql.Continuous)),
    ql.YieldTermStructureHandle(ql.FlatForward(ref, r, dc, ql.Continuous)),
    ql.BlackVolTermStructureHandle(ql.BlackConstantVol(ref, ql.NullCalendar(), vol, dc)))
expiry = ql.Date(15, 1, 2027)
payoff = ql.PlainVanillaPayoff(ql.Option.Call, K)
eu = ql.VanillaOption(payoff, ql.EuropeanExercise(expiry))
eu.setPricingEngine(ql.AnalyticEuropeanEngine(proc))
fix = [ql.Date(15, (1 + m) % 12 + 1 if False else 1, 2026) for m in range(0)]
fix = [ref + ql.Period(m, ql.Months) for m in range(1, M + 1)]
geo = ql.DiscreteAveragingAsianOption(ql.Average.Geometric, 1.0, 0, fix, payoff, ql.EuropeanExercise(expiry))
geo.setPricingEngine(ql.AnalyticDiscreteGeometricAveragePriceAsianEngine(proc))
ari = ql.DiscreteAveragingAsianOption(ql.Average.Arithmetic, 0.0, 0, fix, payoff, ql.EuropeanExercise(expiry))
ari.setPricingEngine(ql.MCDiscreteArithmeticAPEngine(proc, "pseudorandom", requiredSamples=2 ** 20,
                                                      controlVariate=True, seed=42))
print("times", [dc.yearFraction(ref, d) for d in fix][:3])
print("QL european %.12f geometric %.12f arithmetic %.8f +- %.1e" % (eu.NPV(), geo.NPV(), ari.NPV(),
                                                                       ari.errorEstimate()))

# the spike's estimator, in numpy
dt = T / M
n = np.arange(N, dtype=float) + 1.0
g1 = rd_g(1)
u1 = 0.5 + n * (1.0 / g1 - math.floor(1.0 / g1))
u1 = u1 - np.floor(u1)
z1 = ppnd16(u1)
st = S0 * np.exp((r - q - 0.5 * vol * vol) * T + vol * math.sqrt(T) * z1)
eu_mc = math.exp(-r * T) * np.mean(np.maximum(st - K, 0.0))
g12 = rd_g(M)
ig = 1.0 / g12
alpha = np.array([math.exp(m * math.log(ig)) - math.floor(math.exp(m * math.log(ig))) for m in range(1, M + 1)])
u = 0.5 + n[:, None] * alpha[None, :]
u = u - np.floor(u)
z = ppnd16(u.ravel()).reshape(u.shape)
inc = (r - q - 0.5 * vol * vol) * dt + vol * math.sqrt(dt) * z
ls = np.cumsum(inc, axis=1)
a = np.mean(np.exp(math.log(S0) + ls), axis=1)
gm = np.exp(math.log(S0) + np.mean(ls, axis=1))
ari_mc = math.exp(-r * T) * np.mean(np.maximum(a - K, 0.0))
geo_mc = math.exp(-r * T) * np.mean(np.maximum(gm - K, 0.0))
print("g1 %r g12 %r" % (g1, g12))
print("numpy N=%d european %.12f geometric %.12f arithmetic %.12f" % (N, eu_mc, geo_mc, ari_mc))
with open(sys.argv[2], "w") as f:
    f.write(",".join(repr(float(x)) for x in (eu_mc, geo_mc, ari_mc, eu.NPV(), geo.NPV(), ari.NPV(), ari.errorEstimate())) + "\n")
print("errors: european %.2e geometric %.2e arithmetic %.2e" % (eu_mc - eu.NPV(), geo_mc - geo.NPV(),
                                                                ari_mc - ari.NPV()))
