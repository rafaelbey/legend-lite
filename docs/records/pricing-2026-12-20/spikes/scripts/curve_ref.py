"""QuantLib references for the curve-building spike: two EUR curves bootstrapped from quotes in dependency order, the
overnight curve EUR_D from ESTR OIS (1W to 20Y), then the term curve EUR_3M from a deposit, three FRAs and swaps
against E3M discounted on EUR_D (QuantLib's helpers, market conventions: TARGET, spot T+2, modified following, OIS
ACT/360 annual, swaps fixed annual 30/360 against quarterly E3M with indexed coupons), each under linear zero rates
and log-linear discount factors. Also: a prototype of the bootstrap the lite spike writes (one Newton step a round,
the gap's coupons as fixed slots), checked here against QuantLib first; the linear-rates book on the bootstrapped
curves; each trade's quote deltas by bump and rebuild; scenario quote sets for the scale test.
usage: curve_ref.py <out dir> [proto]"""
import math, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import QuantLib as ql
import lr_ref as R

vd = R.vd
TGT = R.TGT
A365 = R.A365
SPOT = TGT.advance(vd, 2, ql.Days)
N = 1e6

OIS_T = ["1W", "1M", "3M", "6M", "1Y", "2Y", "3Y", "5Y", "7Y", "10Y", "15Y", "20Y"]
E3M_T = ["3M", "6M", "9M", "1Y", "2Y", "3Y", "5Y", "7Y", "10Y", "15Y", "20Y"]  # deposit, FRA 3x6, 6x9, 9x12, swaps
SWAP_T = E3M_T[4:]


def yrs(p):
    q = ql.Period(p)
    return {ql.Weeks: q.length() / 52.0, ql.Months: q.length() / 12.0, ql.Years: float(q.length())}[q.units()]


def base_quotes():
    """Par rates: an upward EUR curve with a hump; E3M about 20bp over ESTR. Exact doubles (multiples of 2^-24)."""
    def r(x):
        return round(x * 2 ** 24) / 2 ** 24
    ois = [r(0.0195 + 0.0065 * (1 - math.exp(-yrs(t) / 4.0)) + 0.0005 * math.sin(yrs(t))) for t in OIS_T]
    e3m = [r(0.0215 + 0.0060 * (1 - math.exp(-yrs(t) / 4.5)) + 0.0004 * math.sin(yrs(t) + 0.3)) for t in E3M_T]
    return {"EUR_D": ois, "EUR_3M": e3m}


def scen_quotes(sid):
    """Scenario sid's quotes: the base plus exact binary steps (a level and a per-pillar twist), as the database
    makes them: q + ((sid mod 11) - 5) 2^-13 + (((sid * 7 + k * 3 + c) mod 13) - 6) 2^-15, c = 0 for EUR_D, 1 for
    EUR_3M, k counted from 1."""
    b = base_quotes()
    out = {}
    for c, (name, qs) in enumerate(sorted(b.items(), key=lambda kv: kv[0] != "EUR_D")):
        out[name] = [q + ((sid % 11) - 5) * 2.0 ** -13 + (((sid * 7 + (k + 1) * 3 + c) % 13) - 6) * 2.0 ** -15
                     for k, q in enumerate(qs)]
    return out


def indices(dh, ph):
    estr = ql.OvernightIndex("ESTR", 0, ql.EURCurrency(), TGT, ql.Actual360(), dh)
    e3m = ql.IborIndex("E3M", ql.Period(3, ql.Months), 2, ql.EURCurrency(), TGT, ql.ModifiedFollowing, True,
                       ql.Actual360(), ph)
    return estr, e3m


def helpers(quotes, dh, ph):
    estr, e3m = indices(dh, ph)
    hd = [ql.OISRateHelper(2, ql.Period(t), ql.QuoteHandle(ql.SimpleQuote(q)), estr)
          for t, q in zip(OIS_T, quotes["EUR_D"])]
    q3 = quotes["EUR_3M"]
    h3 = [ql.DepositRateHelper(ql.QuoteHandle(ql.SimpleQuote(q3[0])), e3m)]
    h3 += [ql.FraRateHelper(ql.QuoteHandle(ql.SimpleQuote(q3[i])), m, e3m) for i, m in ((1, 3), (2, 6), (3, 9))]
    h3 += [ql.SwapRateHelper(ql.QuoteHandle(ql.SimpleQuote(q)), ql.Period(t), TGT, ql.Annual, ql.ModifiedFollowing,
                             ql.Thirty360(ql.Thirty360.BondBasis), e3m, ql.QuoteHandle(), ql.Period(0, ql.Days), dh,
                             ql.nullInt(), ql.Pillar.LastRelevantDate, ql.Date(), False, True)
           for t, q in zip(SWAP_T, q3[4:])]
    return hd, h3, e3m


def build(quotes, interp):
    """Both curves bootstrapped, as knots {curve: [(label, date, z)]} (z continuous ACT/365F at each pillar)."""
    dh, ph = ql.RelinkableYieldTermStructureHandle(), ql.RelinkableYieldTermStructureHandle()
    hd, h3, e3m = helpers(quotes, dh, ph)
    acc = ql.IterativeBootstrap(1e-15)
    if interp == "LINEAR_ZERO":
        cd = ql.PiecewiseLinearZero(vd, hd, A365, [], [], ql.Linear(), acc)
    else:
        cd = ql.PiecewiseLogLinearDiscount(vd, hd, A365, [], [], ql.LogLinear(), acc)
    dh.linkTo(cd)
    if interp == "LINEAR_ZERO":
        c3 = ql.PiecewiseLinearZero(vd, h3, A365, [], [], ql.Linear(), acc)
    else:
        c3 = ql.PiecewiseLogLinearDiscount(vd, h3, A365, [], [], ql.LogLinear(), acc)
    ph.linkTo(c3)
    out = {}
    for name, crv, labels, hs in (("EUR_D", cd, OIS_T, hd), ("EUR_3M", c3, E3M_T, h3)):
        nodes = list(crv.nodes())[1:]
        assert [n[0] for n in nodes] == [h.pillarDate() for h in hs]
        ks = []
        for lab, (d, v) in zip(labels, nodes):
            t = A365.yearFraction(vd, d)
            ks.append((lab, d, v if interp == "LINEAR_ZERO" else -math.log(v) / t))
        out[name] = ks
    return out


# ---- the instruments as lite's input: legs and FRAs in the linear-rates spike's tables -------------------------------

def cal_legs(quotes):
    """(trade, leg, dir, kind, ccy, notional, start, end, months, cal, bdc, eom, paycal, lag, dc, rate, idx, lookback,
    lockout, shift): ESTR OIS 1001..1012, pay fixed; E3M swaps 2005..2011, pay fixed. Start the spot date, end the
    unadjusted spot plus the tenor, as QuantLib's MakeOIS and MakeVanillaSwap make them."""
    out = []
    for k, (t, q) in enumerate(zip(OIS_T, quotes["EUR_D"])):
        e = R.iso(SPOT + ql.Period(t))
        out.append((1001 + k, 1, -1, "FIXED", "EUR", N, R.iso(SPOT), e, 12, "TGT", "MF", 0, "TGT", 0, "ACT_360", q, "",
                    0, 0, 0))
        out.append((1001 + k, 2, 1, "OIS", "EUR", N, R.iso(SPOT), e, 12, "TGT", "MF", 0, "TGT", 0, "ACT_360", 0.0,
                    "ESTR", 0, 0, 0))
    for k, (t, q) in enumerate(zip(SWAP_T, quotes["EUR_3M"][4:])):
        e = R.iso(SPOT + ql.Period(t))
        out.append((2005 + k, 1, -1, "FIXED", "EUR", N, R.iso(SPOT), e, 12, "TGT", "MF", 0, "TGT", 0, "30_360", q, "",
                    0, 0, 0))
        out.append((2005 + k, 2, 1, "IBOR", "EUR", N, R.iso(SPOT), e, 3, "TGT", "MF", 0, "TGT", 0, "ACT_360", 0.0,
                    "E3M", 0, 0, 0))
    return out


def cal_fras(quotes):
    """The deposit and the FRAs as FRAs on E3M (2001..2004), bought: the deposit's rate is E3M's spot fixing."""
    dh, ph = ql.RelinkableYieldTermStructureHandle(), ql.RelinkableYieldTermStructureHandle()
    hd, h3, e3m = helpers(quotes, dh, ph)
    return [(2001 + i, "E3M", R.iso(h.earliestDate()), R.iso(h.maturityDate()), quotes["EUR_3M"][i], N, 1)
            for i, h in enumerate(h3[:4])]


def cinst():
    """The curves' instruments in pillar order: (curve, k, kind, trade, label)."""
    out = [("EUR_D", k + 1, "OIS", 1001 + k, t) for k, t in enumerate(OIS_T)]
    out += [("EUR_3M", k + 1, "FRA" if k < 4 else "SWAP", 2001 + k, t) for k, t in enumerate(E3M_T)]
    return out


# ---- the prototype: the bootstrap as the lite spike writes it ----------------------------------------------------------

def t_of(d):
    return A365.yearFraction(vd, d)


def coef(d, k, ts, interp):
    """ln P(d) = -(a2 z[k-2] + a z[k-1] + b z[k]) for a date in round k's gap or the segment before it; ts[0] = 0 and
    the first segment's zero rate is z[1]'s (QuantLib's piecewise curves extend the first knot to the origin)."""
    t = t_of(d)
    tk, tp = ts[k], ts[k - 1]
    if t >= tp - 1e-12:
        w = (t - tp) / (tk - tp)
        if k == 1:
            return 0.0, 0.0, t
        if interp == "LINEAR_ZERO":
            return 0.0, (1 - w) * t, w * t
        return 0.0, (1 - w) * tp, w * tk
    tpp = ts[k - 2]
    assert k >= 2 and t >= tpp - 1e-12, "a date two segments back"
    w = (t - tpp) / (tp - tpp)
    if k == 2:
        return 0.0, t, 0.0
    if interp == "LINEAR_ZERO":
        return (1 - w) * t, w * t, 0.0
    return (1 - w) * tpp, w * tp, 0.0


def instruments(quotes):
    """Each curve's rounds from QuantLib's own helper swaps: dates, accruals, pillars."""
    dh, ph = ql.RelinkableYieldTermStructureHandle(), ql.RelinkableYieldTermStructureHandle()
    hd, h3, e3m = helpers(quotes, dh, ph)
    ois = []
    for h in hd:
        sw = h.swap()
        fixed = [ql.as_coupon(c) for c in sw.fixedLeg()]
        flt = [ql.as_coupon(c) for c in sw.overnightLeg()]
        ois.append(dict(pillar=h.pillarDate(), s=flt[0].accrualStartDate(), e=flt[-1].accrualEndDate(),
                        fixed=[(c.date(), c.accrualPeriod()) for c in fixed]))
    e3 = []
    for i, h in enumerate(h3):
        if i < 4:
            v, m = h.earliestDate(), h.maturityDate()
            e3.append(dict(kind="FRA", pillar=h.pillarDate(), v=v, m=m, tau=ql.Actual360().yearFraction(v, m)))
        else:
            sw = ql.as_swap_rate_helper(h).swap() if hasattr(ql, "as_swap_rate_helper") else h.swap()
            flt = []
            for c in sw.floatingLeg():
                fc = ql.as_floating_rate_coupon(c)
                v = e3m.valueDate(fc.fixingDate())
                m = e3m.maturityDate(v)
                flt.append((v, m, fc.date(), fc.accrualPeriod(), ql.Actual360().yearFraction(v, m)))
            fixed = [(ql.as_coupon(c).date(), ql.as_coupon(c).accrualPeriod()) for c in sw.fixedLeg()]
            e3.append(dict(kind="SWAP", pillar=h.pillarDate(), flt=flt, fixed=fixed))
    return ois, e3


def p_of(knots, interp, d):
    """A discount factor from knots [(t, z)] (with t ascending, the first segment flat)."""
    t = t_of(d)
    if t <= knots[0][0]:
        return math.exp(-knots[0][1] * t)
    for (ta, za), (tb, zb) in zip(knots, knots[1:]):
        if t <= tb + 1e-12:
            w = (t - ta) / (tb - ta)
            if interp == "LINEAR_ZERO":
                return math.exp(-(za + (zb - za) * w) * t)
            return math.exp(-((1 - w) * za * ta + w * zb * tb))
    raise AssertionError("beyond the last knot")


TOL = 1e-10


def solve(rounds, pst, interp, guess, stats):
    """The recursion: rounds[k] = (K0, K1, [(c, a2, a, b)]); state (k, it, u, dl, zp, zpp, ps). Returns the knots."""
    n = len(rounds) - 1
    k, it, u, dl, zp, zpp, ps = 1, 0, guess, 0.0, 0.0, 0.0, 1.0
    out = []
    steps = 0
    while k <= n:
        steps += 1
        assert it < 30
        K0, K1, slots = rounds[k]
        x = u - dl
        if it > 0 and abs(dl) <= TOL:
            out.append(x)
            if k == 1:
                ps = math.exp(-pst * x)
            k, it, u, dl, zpp, zp = k + 1, 0, x, 0.0, zp, x
            continue
        ex = [c * math.exp(-(a2 * zpp + a * zp + b * x)) for (c, a2, a, b) in slots]
        f = K0 + K1 * ps + sum(ex)
        fp = sum(-b * e for (c, a2, a, b), e in zip(slots, ex))
        u, dl, it = x, f / fp, it + 1
    stats.append(steps)
    return out


def proto(quotes, interp, stats):
    ois, e3 = instruments(quotes)
    qd, q3 = quotes["EUR_D"], quotes["EUR_3M"]
    # EUR_D
    ts = [0.0] + [t_of(i["pillar"]) for i in ois]
    rounds = [None]
    slots_max = 0
    for k, ins in enumerate(ois, start=1):
        prev = ois[k - 2] if k >= 2 else None
        early = [c for c in ins["fixed"] if k >= 2 and c[0] <= prev["pillar"]]
        gap = [c for c in ins["fixed"] if not (k >= 2 and c[0] <= prev["pillar"])]
        r = qd[k - 1] / qd[k - 2] if early else 0.0
        if early:
            assert [c[0] for c in early] == [c[0] for c in prev["fixed"]], "the fixed legs do not nest"
        slots = []
        if k == 1:
            slots.append((1.0,) + coef(ins["s"], k, ts, interp))
        slots.append((-1.0,) + coef(ins["e"], k, ts, interp))
        for d, tau in gap:
            slots.append((-qd[k - 1] * tau,) + coef(d, k, ts, interp))
        if early:
            slots.append((r,) + coef(prev["pillar"], k, ts, interp))
        slots_max = max(slots_max, len(slots))
        rounds.append((0.0, 0.0 if k == 1 else 1.0 - r, slots))
    zd = solve(rounds, t_of(ois[0]["s"]), interp, qd[0], stats)
    kd = list(zip(ts[1:], zd))
    # EUR_3M, discounted on the prototype's own EUR_D
    D = lambda d: p_of(kd, interp, d)
    ts3 = [0.0] + [t_of(i["pillar"]) for i in e3]
    rounds = [None]
    for k, ins in enumerate(e3, start=1):
        q = q3[k - 1]
        if ins["kind"] == "FRA":
            sl = coef(ins["v"], k, ts3, interp)
            sm = coef(ins["m"], k, ts3, interp)
            rounds.append((-(1.0 + q * ins["tau"]), 0.0, [(1.0, sl[0] - sm[0], sl[1] - sm[1], sl[2] - sm[2])]))
            continue
        prev = e3[k - 2]
        ann = sum(tau * D(d) for d, tau in ins["fixed"])
        early = [c for c in ins["flt"] if c[1] <= prev["pillar"]]
        gap = [c for c in ins["flt"] if c[1] > prev["pillar"]]
        if prev["kind"] == "SWAP":
            assert [c[2] for c in early] == [c[2] for c in prev["flt"]], "the floating legs do not nest"
            frun = q3[k - 2] * sum(tau * D(d) for d, tau in prev["fixed"])
        else:
            fras = {(i["v"], i["m"]): q3[j] * i["tau"] for j, i in enumerate(e3) if i["kind"] == "FRA"}
            frun = sum(ta / tf * D(p) * fras[(v, m)] for (v, m, p, ta, tf) in early)
        slots = []
        k0 = frun - q * ann
        for (v, m, p, ta, tf) in gap:
            c = ta / tf * D(p)
            sv, sm = coef(v, k, ts3, interp), coef(m, k, ts3, interp)
            slots.append((c, sv[0] - sm[0], sv[1] - sm[1], sv[2] - sm[2]))
            k0 -= c
        slots_max = max(slots_max, len(slots))
        rounds.append((k0, 0.0, slots))
    z3 = solve(rounds, 0.0, interp, q3[0], stats)
    return {"EUR_D": zd, "EUR_3M": z3}, slots_max


SAMPLE_SIDS = list(range(1, 21)) + [97, 1000, 9999, 99999]
H = 1e-4


def npvs_on(ks, interp, extrap, legs):
    """The book and the curve instruments priced by QuantLib on given EUR knots (USD_D as the linear-rates spike's)."""
    saved = (R.KNOTS["EUR_D"], R.KNOTS["EUR_3M"])
    R.KNOTS["EUR_D"], R.KNOTS["EUR_3M"] = ks["EUR_D"], ks["EUR_3M"]
    try:
        return R.npvs(interp, extrap, legs, True)
    finally:
        R.KNOTS["EUR_D"], R.KNOTS["EUR_3M"] = saved


def main(out, mode):
    os.makedirs(out, exist_ok=True)
    qs = base_quotes()
    if mode == "proto":
        for interp in ("LINEAR_ZERO", "LOGLINEAR_DF"):
            ref = build(qs, interp)
            stats = []
            got, smax = proto(qs, interp, stats)
            for c in ("EUR_D", "EUR_3M"):
                dz = max(abs(g - z) for g, (_, _, z) in zip(got[c], ref[c]))
                print(interp, c, "knots", len(got[c]), "max |z - QuantLib| %.2e" % dz)
            print(interp, "recursion steps per curve", stats, "slots at most", smax)
        for sid in (1, 7, 1234):
            sq = scen_quotes(sid)
            for interp in ("LINEAR_ZERO", "LOGLINEAR_DF"):
                ref = build(sq, interp)
                got, _ = proto(sq, interp, [])
                print("scenario", sid, interp, "max |z - QuantLib| %.2e" % max(
                    abs(g - z) for c in ("EUR_D", "EUR_3M") for g, (_, _, z) in zip(got[c], ref[c])))
        return
    legs = list(R.LEGS) + cal_legs(qs)
    fras = cal_fras(qs)
    R.FRAS = list(R.FRAS) + fras
    with open(os.path.join(out, "curve_data.sql"), "w") as f:
        f.write("INSERT INTO cinst VALUES " + ", ".join("('%s', %d, '%s', %d, '%s')" % r for r in cinst()) + ";\n")
        f.write("INSERT INTO quotes VALUES " + ", ".join(
            "(0, '%s', %d, %r)" % (c, k + 1, q) for c in ("EUR_D", "EUR_3M") for k, q in enumerate(qs[c])) + ";\n")
        f.write("INSERT INTO legs VALUES " + ", ".join(
            "(%d, %d, %d, '%s', '%s', %r, DATE '%s', DATE '%s', %d, '%s', '%s', %d, '%s', %d, '%s', %r, '%s', %d, %d, %d)"
            % L for L in cal_legs(qs)) + ";\n")
        f.write("INSERT INTO fras VALUES " + ", ".join("(%d, '%s', DATE '%s', DATE '%s', %r, %r, %d)" % x
                                                       for x in fras) + ";\n")
        f.write("INSERT INTO indices VALUES ('ESTR', 0, 0, 'TGT', 'F', 0, 'ACT_360', 'EUR_D');\n")
    base = {}
    with open(os.path.join(out, "curve_knots.txt"), "w") as f:
        for interp in ("LINEAR_ZERO", "LOGLINEAR_DF"):
            base[interp] = build(qs, interp)
            for c in ("EUR_D", "EUR_3M"):
                for k, (lab, d, z) in enumerate(base[interp][c], start=1):
                    f.write("%s,%s,%d,%s,%s,%r\n" % (interp, c, k, lab, R.iso(d), z))
    with open(os.path.join(out, "curve_expected.txt"), "w") as f:
        for interp in ("LINEAR_ZERO", "LOGLINEAR_DF"):
            for extrap in ("FLAT_FWD", "FLAT_ZERO"):
                for t, v in sorted(npvs_on(base[interp], interp, extrap, legs).items()):
                    f.write("%s,%s,%d,%r\n" % (interp, extrap, t, v))
    # quote deltas: every quote bumped by +-h and +-2h, both curves rebuilt, the book repriced; central differences,
    # Richardson-combined
    with open(os.path.join(out, "curve_qdeltas.txt"), "w") as f:
        for interp in ("LINEAR_ZERO", "LOGLINEAR_DF"):
            for c in ("EUR_D", "EUR_3M"):
                for k in range(len(qs[c])):
                    res = {}
                    for m in (-2, -1, 1, 2):
                        b = {cc: list(v) for cc, v in qs.items()}
                        b[c][k] += m * H
                        ks = build(b, interp)
                        for extrap in ("FLAT_FWD", "FLAT_ZERO"):
                            res[(m, extrap)] = npvs_on(ks, interp, extrap, legs)
                    for extrap in ("FLAT_FWD", "FLAT_ZERO"):
                        for t in sorted(res[(1, extrap)]):
                            d1 = (res[(1, extrap)][t] - res[(-1, extrap)][t]) / (2 * H)
                            d2 = (res[(2, extrap)][t] - res[(-2, extrap)][t]) / (4 * H)
                            f.write("%s,%s,%d,%s,%d,%r\n" % (interp, extrap, t, c, k + 1, (4 * d1 - d2) / 3))
            print("quote deltas", interp)
    with open(os.path.join(out, "curve_scen_knots.txt"), "w") as f:
        for sid in SAMPLE_SIDS:
            sq = scen_quotes(sid)
            for interp in ("LINEAR_ZERO", "LOGLINEAR_DF"):
                ks = build(sq, interp)
                for c in ("EUR_D", "EUR_3M"):
                    for k, (lab, d, z) in enumerate(ks[c], start=1):
                        f.write("%d,%s,%s,%d,%r\n" % (sid, interp, c, k, z))
    print("written to", out)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "")
