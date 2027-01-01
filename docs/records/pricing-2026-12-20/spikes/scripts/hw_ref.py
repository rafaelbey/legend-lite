"""QuantLib's TreeSwaptionEngine on Hull-White, and an independent re-implementation of the same tree, for the
spike. Bermudan payer swaptions 1y into 5y, annual both legs, 30/360 everywhere, no calendar, flat 3% continuous.
usage: hw_ref.py <steps> <n strikes> <out file>"""
import math, sys
import QuantLib as ql

steps, n, out = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
a, sigma, r0, N0 = 0.1, 0.01, 0.03, 100.0
ref = ql.Date(15, 1, 2026)
ql.Settings.instance().evaluationDate = ref
dc = ql.Thirty360(ql.Thirty360.BondBasis)
cal = ql.NullCalendar()
ts = ql.YieldTermStructureHandle(ql.FlatForward(ref, r0, dc, ql.Continuous, ql.Annual))
index = ql.IborIndex("X1Y", ql.Period(1, ql.Years), 0, ql.USDCurrency(), cal, ql.Unadjusted, False, dc, ts)
start, end = ql.Date(15, 1, 2027), ql.Date(15, 1, 2032)
sched = ql.Schedule(start, end, ql.Period(1, ql.Years), cal, ql.Unadjusted, ql.Unadjusted,
                    ql.DateGeneration.Forward, False)
model = ql.HullWhite(ts, a, sigma)
strikes = [0.02 + 0.02 * i / max(n - 1, 1) for i in range(n)]
ex = ql.BermudanExercise([sched[i] for i in range(5)])
qlv = []
for K in strikes:
    swap = ql.VanillaSwap(ql.VanillaSwap.Payer, N0, sched, K, dc, sched, index, 0.0, dc)
    sw = ql.Swaption(swap, ex)
    sw.setPricingEngine(ql.TreeSwaptionEngine(model, steps))
    qlv.append(sw.NPV())

# the same tree, written out: uniform grid of `steps` over 6 years
T = 6.0
dt = T / steps
v2 = sigma * sigma / (2 * a) * (1 - math.exp(-2 * a * dt))
v = math.sqrt(v2)
dx = v * math.sqrt(3.0)
P = lambda t: math.exp(-r0 * t)
Q = {0: 1.0}
layers = []  # per layer i: {j: (k, p1, p2, p3, disc)}
for i in range(steps):
    dxi = 0.0 if i == 0 else dx
    val = sum(q * math.exp(-(j * dxi) * dt) for j, q in Q.items())
    phi = math.log(val / P((i + 1) * dt)) / dt
    lay, nq = {}, {}
    for j, q in sorted(Q.items()):
        x = j * dxi
        m = x * math.exp(-a * dt)
        k = math.floor(m / dx + 0.5)
        e = m - k * dx
        p1 = (1 + e * e / v2 - e * math.sqrt(3.0) / v) / 6
        p2 = (2 - e * e / v2) / 3
        p3 = (1 + e * e / v2 + e * math.sqrt(3.0) / v) / 6
        disc = math.exp(-(x + phi) * dt)
        lay[j] = (k, p1, p2, p3, disc)
        for b, p in ((-1, p1), (0, p2), (1, p3)):
            nq[k + b] = nq.get(k + b, 0.0) + q * disc * p
    layers.append(lay)
    Q = nq
per_year = round(1 / dt)
mine = []
for K in strikes:
    # B: the fixed leg plus the notional, flows strictly after the node's time; O: the option
    B = {j: 0.0 for j in Q}
    O = {j: 0.0 for j in Q}
    # flows paid at maturity (layer steps)
    B = {j: N0 * (1 + K) for j in Q}
    for i in range(steps - 1, -1, -1):
        nb, no = {}, {}
        for j, (k, p1, p2, p3, disc) in layers[i].items():
            nb[j] = disc * (p1 * B[k - 1] + p2 * B[k] + p3 * B[k + 1])
            no[j] = disc * (p1 * O[k - 1] + p2 * O[k] + p3 * O[k + 1])
        t_years, rem = divmod(i, per_year)
        if rem == 0 and 1 <= t_years <= 5:  # an exercise date: the swap starting here
            no = {j: max(no[j], N0 - nb[j]) for j in no}
        if rem == 0 and 2 <= t_years <= 5:  # a fixed coupon paid here, for earlier exercise dates
            nb = {j: nb[j] + N0 * K for j in nb}
        B, O = nb, no
    mine.append(O[0])
worst = max(abs(x - y) / abs(y) for x, y in zip(mine, qlv))
print("QuantLib", qlv[:3], "... mine", mine[:3], "max rel diff", worst)
with open(out, "w") as f:
    f.write(",".join(repr(x) for x in qlv) + "\n")
