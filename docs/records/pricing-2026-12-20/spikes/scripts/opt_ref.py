"""QuantLib references for the options spike, on the linear-rates spike's curves and calendars (lr_ref.py): FX options
(Garman-Kohlhagen, EUR/USD), caps and floors on E3M (Black and Bachelier, indexed coupons) and European swaptions on
E3M swaps (Black and Bachelier, physical settlement). Writes the lite spike's option tables as SQL INSERTs, QuantLib's
NPVs under the four curve set-ups, and the caplets one by one. usage: opt_ref.py <out dir>"""
import math, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import QuantLib as ql
import lr_ref as L

vd, TGT, A365 = L.vd, L.TGT, L.A365
qd, iso = L.qd, L.iso

SPOTS = [("EURUSD", 1.08)]
# FX options: (trade, pair, foreign curve, domestic curve, expiry, strike, 1 call / -1 put, notional in EUR, vol)
FXO = [
    (101, "EURUSD", "EUR_D", "USD_D", "2027-06-21", 1.10, 1, 1e7, 0.085),
    (102, "EURUSD", "EUR_D", "USD_D", "2027-12-21", 1.05, -1, 5e6, 0.092),
    (103, "EURUSD", "EUR_D", "USD_D", "2029-12-21", 1.20, 1, 2e7, 0.100),
    (104, "EURUSD", "EUR_D", "USD_D", "2027-03-22", 1.12, -1, 1e7, 0.078),
    (105, "EURUSD", "EUR_D", "USD_D", "2026-12-28", 1.08, 1, 1e7, 0.070),
]
# caps and floors: (trade, strike, 1 cap / -1 floor, vol, LN or N); each one's E3M leg is in LEGS below
CAPS = [
    (201, 0.025, 1, 0.30, "LN"),
    (202, 0.020, -1, 0.28, "LN"),
    (203, 0.024, 1, 0.0085, "N"),
    (204, 0.023, -1, 0.0075, "N"),
]
# swaptions: (trade, expiry, strike, 1 payer / -1 receiver, vol, LN or N); each one's swap is in LEGS below
SWAPTIONS = [
    (301, "2027-12-21", 0.026, 1, 0.25, "LN"),
    (302, "2028-12-21", 0.027, -1, 0.22, "LN"),
    (303, "2031-12-22", 0.028, 1, 0.0080, "N"),
    (304, "2027-12-21", 0.024, -1, 0.0070, "N"),
    (305, "2027-03-22", 0.0265, 1, 0.27, "LN"),
]
CAP_LEGS = {201: (1e7, "2027-03-23", "2032-03-23"), 202: (5e6, "2027-06-23", "2030-06-24"),
            203: (2e7, "2027-12-23", "2037-12-23"), 204: (1e7, "2027-03-23", "2029-03-23")}
SWAPTION_TERMS = {301: (1e7, 5), 302: (5e6, 10), 303: (2e7, 5), 304: (1e7, 2), 305: (1e7, 10)}


def swap_dates(t):
    e = [s for s in SWAPTIONS if s[0] == t][0]
    start = TGT.advance(qd(e[1]), 2, ql.Days)
    end = start + ql.Period(SWAPTION_TERMS[t][1], ql.Years)
    return start, end


def base_book():
    """The book: FX options as FXO; caps as (trade, strike, w, vol, model, notional, start, end); swaptions as (trade,
    expiry, strike, w, vol, model, notional, swap start, swap end)."""
    caps = [(t, k, w, vol, m) + CAP_LEGS[t] for (t, k, w, vol, m) in CAPS]
    sws = [(t, x, k, w, vol, m, SWAPTION_TERMS[t][0]) + tuple(iso(d) for d in swap_dates(t))
           for (t, x, k, w, vol, m) in SWAPTIONS]
    return list(FXO), caps, sws


def shift(d, g):
    return iso(qd(d) + (g % 97))


def shifted(g):
    """Copy g of the book: trade + 1000 g; dates (expiries, starts, ends) + (g mod 97) days; FX strikes times
    1 + (g mod 7) / 64; cap and swaption strikes (and the swaption's fixed rate) + (g mod 11) * 2^-14; notionals times
    1 + (g mod 5) / 8; vols times 1 + (g mod 11) / 32. Every step is exact in binary or one rounding the database
    repeats (opt spike's scaleBook)."""
    fx, caps, sws = base_book()
    nf = lambda n: n * (1 + (g % 5) * 0.125)
    vf = lambda v: v * (1 + (g % 11) * 0.03125)
    kf = lambda k: k + (g % 11) * 0.00006103515625
    fx = [(t + 1000 * g, pr, fc, dc, shift(x, g), k * (1 + (g % 7) * 0.015625), w, nf(n), vf(vol))
          for (t, pr, fc, dc, x, k, w, n, vol) in fx]
    caps = [(t + 1000 * g, kf(k), w, vf(vol), m, nf(n), shift(s, g), shift(e, g))
            for (t, k, w, vol, m, n, s, e) in caps]
    sws = [(t + 1000 * g, shift(x, g), kf(k), w, vf(vol), m, nf(n), shift(s, g), shift(e, g))
           for (t, x, k, w, vol, m, n, s, e) in sws]
    return fx, caps, sws


def legs(book):
    """The legs table's rows (lr_ref's columns) for each cap's E3M leg and each swaption's swap (fixed annual 30/360
    at the strike, E3M quarterly ACT/360)."""
    fx, caps, sws = book
    out = []
    for (t, k, w, vol, m, n, s, e) in caps:
        out.append((t, 1, 1, "IBOR", "EUR", n, s, e, 3, "TGT", "MF", 0, "TGT", 0, "ACT_360", 0.0, "E3M", 0, 0, 0))
    for (t, x, k, w, vol, m, n, s, e) in sws:
        out.append((t, 1, -1, "FIXED", "EUR", n, s, e, 12, "TGT", "MF", 0, "TGT", 0, "30_360", k, "", 0, 0, 0))
        out.append((t, 2, 1, "IBOR", "EUR", n, s, e, 3, "TGT", "MF", 0, "TGT", 0, "ACT_360", 0.0, "E3M", 0, 0, 0))
    return out


DETAIL = None


def npvs(interp, extrap, book=None):
    fxs, caps, sws = base_book() if book is None else book
    hs = {c: L.curve(c, interp, extrap) for c in L.KNOTS}
    e3m = ql.IborIndex("E3M", ql.Period(3, ql.Months), 2, ql.EURCurrency(), TGT, ql.ModifiedFollowing, True,
                       ql.Actual360(), hs["EUR_3M"])
    res = {}
    spot = dict(SPOTS)
    for (t, pair, fc, dc, x, k, w, n, vol) in fxs:
        proc = ql.GarmanKohlagenProcess(ql.QuoteHandle(ql.SimpleQuote(spot[pair])), hs[fc], hs[dc],
                                        ql.BlackVolTermStructureHandle(ql.BlackConstantVol(vd, ql.NullCalendar(), vol, A365)))
        o = ql.VanillaOption(ql.PlainVanillaPayoff(ql.Option.Call if w > 0 else ql.Option.Put, k),
                             ql.EuropeanExercise(qd(x)))
        o.setPricingEngine(ql.AnalyticEuropeanEngine(proc))
        res[t] = n * o.NPV()
    for (t, k, w, vol, m, n, s, e) in caps:
        sch = ql.Schedule(qd(s), qd(e), ql.Period(3, ql.Months), TGT, ql.ModifiedFollowing, ql.ModifiedFollowing,
                          ql.DateGeneration.Backward, False)
        leg = ql.IborLeg(nominals=[n], schedule=sch, index=e3m, paymentDayCounter=ql.Actual360(),
                         paymentConvention=ql.ModifiedFollowing, fixingDays=[2], spreads=[0.0], paymentCalendar=TGT,
                         paymentLag=0, withIndexedCoupons=True)
        cf = ql.Cap(leg, [k]) if w > 0 else ql.Floor(leg, [k])
        q = ql.QuoteHandle(ql.SimpleQuote(vol))
        cf.setPricingEngine(ql.BlackCapFloorEngine(hs["EUR_D"], q, A365) if m == "LN"
                            else ql.BachelierCapFloorEngine(hs["EUR_D"], q))
        res[t] = cf.NPV()
        if DETAIL is not None:
            for c, p in zip(leg, cf.optionletsPrice()):
                c = ql.as_floating_rate_coupon(c)
                DETAIL.append("%d,%s,%s,%s,%s,%r,%r" % (t, iso(c.fixingDate()), iso(c.accrualStartDate()),
                                                        iso(c.accrualEndDate()), iso(c.date()), c.indexFixing(), p))
    for (t, x, k, w, vol, m, n, s, e) in sws:
        s, e = qd(s), qd(e)
        fsch = ql.Schedule(s, e, ql.Period(12, ql.Months), TGT, ql.ModifiedFollowing, ql.ModifiedFollowing,
                           ql.DateGeneration.Backward, False)
        lsch = ql.Schedule(s, e, ql.Period(3, ql.Months), TGT, ql.ModifiedFollowing, ql.ModifiedFollowing,
                           ql.DateGeneration.Backward, False)
        sw = ql.VanillaSwap(ql.Swap.Payer if w > 0 else ql.Swap.Receiver, n, fsch, k,
                            ql.Thirty360(ql.Thirty360.BondBasis), lsch, e3m, 0.0, ql.Actual360(), ql.ModifiedFollowing,
                            True)
        so = ql.Swaption(sw, ql.EuropeanExercise(qd(x)))
        q = ql.QuoteHandle(ql.SimpleQuote(vol))
        so.setPricingEngine(ql.BlackSwaptionEngine(hs["EUR_D"], q, A365) if m == "LN"
                            else ql.BachelierSwaptionEngine(hs["EUR_D"], q, A365))
        res[t] = so.NPV()
        if DETAIL is not None:
            DETAIL.append("%d,annuity,%r,forward,%r" % (t, so.annuity(), so.atmForward()))
    return res


def main(out):
    global DETAIL
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, "opt_data.sql"), "w") as f:
        f.write("INSERT INTO legs VALUES " + ", ".join(
            "(%d, %d, %d, '%s', '%s', %r, DATE '%s', DATE '%s', %d, '%s', '%s', %d, '%s', %d, '%s', %r, '%s', %d, %d, %d)"
            % l for l in legs(base_book())) + ";\n")
        f.write("INSERT INTO spots VALUES " + ", ".join("('%s', %r)" % s for s in SPOTS) + ";\n")
        f.write("INSERT INTO fxo VALUES " + ", ".join("(%d, '%s', '%s', '%s', DATE '%s', %r, %d, %r, %r)" % o
                                                      for o in FXO) + ";\n")
        f.write("INSERT INTO caps VALUES " + ", ".join("(%d, %r, %d, %r, '%s')" % c for c in CAPS) + ";\n")
        f.write("INSERT INTO swaptions VALUES " + ", ".join("(%d, DATE '%s', %r, %d, %r, '%s')" % s
                                                            for s in SWAPTIONS) + ";\n")
    DETAIL = []
    npvs("LINEAR_ZERO", "FLAT_FWD")
    with open(os.path.join(out, "opt_caplets.txt"), "w") as f:
        f.write("\n".join(DETAIL) + "\n")
    DETAIL = None
    with open(os.path.join(out, "opt_expected.txt"), "w") as f:
        for interp in ["LINEAR_ZERO", "LOGLINEAR_DF"]:
            for extrap in ["FLAT_FWD", "FLAT_ZERO"]:
                for t, v in sorted(npvs(interp, extrap).items()):
                    f.write("%s,%s,%d,%r\n" % (interp, extrap, t, v))
                    print(interp, extrap, t, v)
    GS = list(range(1, 97)) + [97, 1000, 5000, 7142]
    with open(os.path.join(out, "opt_scaled_expected.txt"), "w") as f:
        for g in GS:
            for t, v in sorted(npvs("LINEAR_ZERO", "FLAT_FWD", shifted(g)).items()):
                f.write("%d,%r\n" % (t, v))
    print("scaled references:", len(GS), "copies")


if __name__ == "__main__":
    main(sys.argv[1])
