"""QuantLib references for the linear-rates spike's risk: the base book under a set of curve scenarios (each knot's
zero rate bumped up and down by 1bp, parallel shifts, a steepener and a flattener, one currency at a time, and a few
fixed irregular shocks), and each trade's delta to each knot's zero rate by central differences (Richardson-improved)
under all four curve set-ups. Writes the scenarios as lite's input (risk_scen.sql) and QuantLib's answers
(risk_expected.txt: sid,trade,npv; risk_deltas.txt: interp,extrap,trade,curve,pillar,delta).
usage: lr_risk_ref.py <out dir>"""
import math, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lr_ref as R

CURVES = ["EUR_D", "EUR_3M", "USD_D"]
BASE = {c: list(R.KNOTS[c]) for c in CURVES}
H = 1e-4  # the key-rate bumps: 1bp

def scenarios():
    """(sid, {(curve, pillar): dz}) for every knot of every curve."""
    out = [(0, {})]
    sid = 1
    for ci, c in enumerate(CURVES):
        for i, p in enumerate(R.PILLARS):
            out.append((sid, {(c, p): H}))
            out.append((sid + 1, {(c, p): -H}))
            sid += 2
    def every(f):
        return {(c, p): f(ci, i) for ci, c in enumerate(CURVES) for i, p in enumerate(R.PILLARS)}
    for bp in (1, -1, 10, -10, 100, -100):
        out.append((sid, every(lambda ci, i, bp=bp: bp * 1e-4))); sid += 1
    out.append((sid, every(lambda ci, i: 0.0025 * (i - 5.5) / 5.5))); sid += 1   # steepener
    out.append((sid, every(lambda ci, i: -0.0025 * (i - 5.5) / 5.5))); sid += 1  # flattener
    out.append((sid, every(lambda ci, i: 0.001 if ci < 2 else 0.0))); sid += 1   # EUR +10bp
    out.append((sid, every(lambda ci, i: 0.001 if ci == 2 else 0.0))); sid += 1  # USD +10bp
    for s in range(6):  # fixed irregular shocks
        out.append((sid, every(lambda ci, i, s=s: 0.001 * math.sin(1.7 * i + 2.3 * s + 0.9 * ci)))); sid += 1
    return out

def set_knots(dz):
    for c in CURVES:
        R.KNOTS[c] = [(p, d, z + dz.get((c, p), 0.0)) for (p, d, z) in BASE[c]]

def npvs_under(dz, interp, extrap):
    set_knots(dz)
    try:
        return R.npvs(interp, extrap)
    finally:
        set_knots({})

def main(out):
    os.makedirs(out, exist_ok=True)
    sc = scenarios()
    with open(os.path.join(out, "risk_scen.sql"), "w") as f:
        rows = []
        for sid, dz in sc:
            for c in CURVES:
                for p in R.PILLARS:
                    rows.append("(%d, '%s', '%s', %r)" % (sid, c, p, dz.get((c, p), 0.0)))
        f.write("INSERT INTO scen VALUES " + ", ".join(rows) + ";\n")
    with open(os.path.join(out, "risk_expected.txt"), "w") as f:
        for sid, dz in sc:
            for t, v in sorted(npvs_under(dz, "LINEAR_ZERO", "FLAT_FWD").items()):
                f.write("%d,%d,%r\n" % (sid, t, v))
    print("scenarios:", len(sc))
    # deltas: central differences at h and h/2, Richardson-combined (truncation O(h^4)); h chosen below
    h1, h2 = 2e-4, 1e-4  # rounding ~1e-8/h against truncation ~h^4 N t^5 / 480: both near 1e-4 at 20 years
    with open(os.path.join(out, "risk_deltas.txt"), "w") as f:
        for interp in ["LINEAR_ZERO", "LOGLINEAR_DF"]:
            for extrap in ["FLAT_FWD", "FLAT_ZERO"]:
                for c in CURVES:
                    for p in R.PILLARS:
                        up1 = npvs_under({(c, p): h1}, interp, extrap)
                        dn1 = npvs_under({(c, p): -h1}, interp, extrap)
                        up2 = npvs_under({(c, p): h2}, interp, extrap)
                        dn2 = npvs_under({(c, p): -h2}, interp, extrap)
                        for t in sorted(up1):
                            d1 = (up1[t] - dn1[t]) / (2 * h1)
                            d2 = (up2[t] - dn2[t]) / (2 * h2)
                            f.write("%s,%s,%d,%s,%s,%r\n" % (interp, extrap, t, c, p, (4 * d2 - d1) / 3))
                print("deltas", interp, extrap)


if __name__ == "__main__":
    main(sys.argv[1])
