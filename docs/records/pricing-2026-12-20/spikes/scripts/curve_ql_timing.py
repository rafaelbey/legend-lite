"""QuantLib's time to bootstrap the curve spike's two EUR curves (EUR_D from 12 ESTR OIS, then EUR_3M from a deposit,
3 FRAs and 7 swaps discounted on EUR_D), one thread, as curve_ref.py builds them (IterativeBootstrap at 1e-15) and at
QuantLib's default accuracy: (a) fresh: helpers and curves built for each quote set; (b) reuse: one set of helpers on
SimpleQuotes, each scenario sets the 23 quotes and asks for the knots (the curves re-bootstrap lazily).
usage: curve_ql_timing.py <n scenarios> <accuracy or 'default'>"""
import sys, time
import os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # curve_ref.py, lr_ref.py beside it
import QuantLib as ql
import curve_ref as C

n = int(sys.argv[1])
acc = None if sys.argv[2] == "default" else float(sys.argv[2])


def curves(hd, h3, dh, ph, interp):
    boot = ql.IterativeBootstrap(acc) if acc is not None else None
    def mk(hs):
        if interp == "LINEAR_ZERO":
            return (ql.PiecewiseLinearZero(C.vd, hs, C.A365, [], [], ql.Linear(), boot) if boot
                    else ql.PiecewiseLinearZero(C.vd, hs, C.A365))
        return (ql.PiecewiseLogLinearDiscount(C.vd, hs, C.A365, [], [], ql.LogLinear(), boot) if boot
                else ql.PiecewiseLogLinearDiscount(C.vd, hs, C.A365))
    cd = mk(hd)
    dh.linkTo(cd)
    c3 = mk(h3)
    ph.linkTo(c3)
    return cd, c3


ql.Settings.instance().evaluationDate = C.vd
scen = [C.scen_quotes(sid) for sid in range(1, n + 1)]
for interp in ("LINEAR_ZERO", "LOGLINEAR_DF"):
    # (a) fresh
    t0 = time.perf_counter()
    for q in scen:
        dh, ph = ql.RelinkableYieldTermStructureHandle(), ql.RelinkableYieldTermStructureHandle()
        hd, h3, e3m = C.helpers(q, dh, ph)
        cd, c3 = curves(hd, h3, dh, ph, interp)
        cd.nodes(); c3.nodes()
    fresh = (time.perf_counter() - t0) / n
    # (b) reuse: the helpers' quotes are SimpleQuotes the scenario sets
    b = C.base_quotes()
    sq = {c: [ql.SimpleQuote(x) for x in v] for c, v in b.items()}
    dh, ph = ql.RelinkableYieldTermStructureHandle(), ql.RelinkableYieldTermStructureHandle()
    estr, e3m = C.indices(dh, ph)
    hd = [ql.OISRateHelper(2, ql.Period(t), ql.QuoteHandle(s), estr) for t, s in zip(C.OIS_T, sq["EUR_D"])]
    s3 = sq["EUR_3M"]
    h3 = [ql.DepositRateHelper(ql.QuoteHandle(s3[0]), e3m)]
    h3 += [ql.FraRateHelper(ql.QuoteHandle(s3[i]), m, e3m) for i, m in ((1, 3), (2, 6), (3, 9))]
    h3 += [ql.SwapRateHelper(ql.QuoteHandle(s), ql.Period(t), C.TGT, ql.Annual, ql.ModifiedFollowing,
                             ql.Thirty360(ql.Thirty360.BondBasis), e3m, ql.QuoteHandle(), ql.Period(0, ql.Days), dh,
                             ql.nullInt(), ql.Pillar.LastRelevantDate, ql.Date(), False, True)
           for t, s in zip(C.SWAP_T, s3[4:])]
    cd, c3 = curves(hd, h3, dh, ph, interp)
    cd.nodes(); c3.nodes()
    worst = 0.0
    t0 = time.perf_counter()
    last = None
    for q in scen:
        for c in ("EUR_D", "EUR_3M"):
            for s, x in zip(sq[c], q[c]):
                s.setValue(x)
        last = (cd.nodes(), c3.nodes())
    reuse = (time.perf_counter() - t0) / n
    # the last scenario's knots against a fresh build's (the reuse path computes the same curves)
    ref = C.build(scen[-1], interp)
    for name, nodes in (("EUR_D", last[0]), ("EUR_3M", last[1])):
        for (lab, d, z), (dn, v) in zip(ref[name], list(nodes)[1:]):
            zz = v if interp == "LINEAR_ZERO" else -__import__("math").log(v) / C.A365.yearFraction(C.vd, dn)
            worst = max(worst, abs(zz - z))
    print("%s accuracy %s: fresh %.2f ms a curve pair, reuse %.2f ms a curve pair (reuse vs fresh knots %.1e)"
          % (interp, sys.argv[2], fresh * 1e3, reuse * 1e3, worst))
