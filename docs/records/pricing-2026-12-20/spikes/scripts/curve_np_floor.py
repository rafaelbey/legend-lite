"""The same bootstrap as the lite spike (curve_ref.py's prototype: one Newton step a round on the gap's cash flows),
vectorised across S quote sets in numpy, one thread: a floor for what the arithmetic itself costs. Checks a few
scenarios against QuantLib (curve_ref.build).  usage: curve_np_floor.py <S> <interp>"""
import sys, time, math
import os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # curve_ref.py, lr_ref.py beside it
import numpy as np
import curve_ref as C

S, interp = int(sys.argv[1]), sys.argv[2]
TOL = 1e-10
ois, e3 = C.instruments(C.base_quotes())          # dates and accruals: the same for every quote set
t0 = time.perf_counter()
sid = np.arange(1, S + 1)
b = C.base_quotes()
def scen(name, c):
    k = np.arange(1, len(b[name]) + 1)
    return (np.array(b[name])[None, :] + ((sid % 11) - 5)[:, None] * 2.0 ** -13
            + (((sid[:, None] * 7 + k[None, :] * 3 + c) % 13) - 6) * 2.0 ** -15)
qd, q3 = scen("EUR_D", 0), scen("EUR_3M", 1)       # (S, 12), (S, 11)


def solve(rounds, pst, guess):
    """rounds[k] = (K0 (S,), K1 (S,), C (S, m), A2 (m,), A (m,), B (m,)); returns z (S, n)."""
    u = guess.copy(); zp = np.zeros(S); zpp = np.zeros(S); ps = np.ones(S)
    out = []
    for k, (K0, K1, Cc, A2, A, B) in enumerate(rounds, start=1):
        x = u
        for it in range(30):
            e = Cc * np.exp(-(A2[None, :] * zpp[:, None] + A[None, :] * zp[:, None] + B[None, :] * x[:, None]))
            dl = (K0 + K1 * ps + e.sum(1)) / (-(B[None, :] * e).sum(1))
            x = x - dl
            if np.abs(dl).max() <= TOL:
                break
        out.append(x)
        if k == 1:
            ps = np.exp(-pst * x)
        zpp, zp, u = zp, x, x
    return np.stack(out, 1)


ts = [0.0] + [C.t_of(i["pillar"]) for i in ois]
rounds = []
for k, ins in enumerate(ois, start=1):
    prev = ois[k - 2] if k >= 2 else None
    early = [c for c in ins["fixed"] if k >= 2 and c[0] <= prev["pillar"]]
    gap = [c for c in ins["fixed"] if not (k >= 2 and c[0] <= prev["pillar"])]
    r = qd[:, k - 1] / qd[:, k - 2] if early else np.zeros(S)
    cols, co = [], []
    if k == 1:
        cols.append(np.ones(S)); co.append(C.coef(ins["s"], k, ts, interp))
    cols.append(-np.ones(S)); co.append(C.coef(ins["e"], k, ts, interp))
    for d, tau in gap:
        cols.append(-qd[:, k - 1] * tau); co.append(C.coef(d, k, ts, interp))
    if early:
        cols.append(r); co.append(C.coef(prev["pillar"], k, ts, interp))
    co = np.array(co)
    rounds.append((np.zeros(S), np.zeros(S) if k == 1 else 1.0 - r, np.stack(cols, 1), co[:, 0], co[:, 1], co[:, 2]))
t1 = time.perf_counter()
zd = solve(rounds, C.t_of(ois[0]["s"]), qd[:, 0])
t2 = time.perf_counter()
# EUR_3M: the discount factors it reads, per quote set, from each date's EUR_D segment
tsd = np.array(ts)
def D(d):
    t = C.t_of(d)
    K = int(np.searchsorted(tsd, t - 1e-12))       # the segment (ts[K-1], ts[K]]
    tk, tp = ts[K], ts[K - 1]
    w = (t - tp) / (tk - tp)
    zK = zd[:, K - 1]; zP = zd[:, K - 2] if K >= 2 else np.zeros(S)
    if K == 1:
        return np.exp(-zK * t)
    if interp == "LINEAR_ZERO":
        return np.exp(-((1 - w) * zP + w * zK) * t)
    return np.exp(-((1 - w) * zP * tp + w * zK * tk))
ts3 = [0.0] + [C.t_of(i["pillar"]) for i in e3]
fras = {(i["v"], i["m"]): (j, i["tau"]) for j, i in enumerate(e3) if i["kind"] == "FRA"}
rounds = []
for k, ins in enumerate(e3, start=1):
    q = q3[:, k - 1]
    if ins["kind"] == "FRA":
        sl, sm = C.coef(ins["v"], k, ts3, interp), C.coef(ins["m"], k, ts3, interp)
        rounds.append((-(1.0 + q * ins["tau"]), np.zeros(S), np.ones((S, 1)), np.array([sl[0] - sm[0]]),
                       np.array([sl[1] - sm[1]]), np.array([sl[2] - sm[2]])))
        continue
    prev = e3[k - 2]
    ann = sum(tau * D(d) for d, tau in ins["fixed"])
    early = [c for c in ins["flt"] if c[1] <= prev["pillar"]]
    gap = [c for c in ins["flt"] if c[1] > prev["pillar"]]
    if prev["kind"] == "SWAP":
        frun = q3[:, k - 2] * sum(tau * D(d) for d, tau in prev["fixed"])
    else:
        frun = sum(ta / tf * D(p) * q3[:, fras[(v, m)][0]] * fras[(v, m)][1] for (v, m, p, ta, tf) in early)
    cols, co = [], []
    k0 = frun - q * ann
    for (v, m, p, ta, tf) in gap:
        c = ta / tf * D(p)
        sv, sm = C.coef(v, k, ts3, interp), C.coef(m, k, ts3, interp)
        cols.append(c); co.append((sv[0] - sm[0], sv[1] - sm[1], sv[2] - sm[2]))
        k0 = k0 - c
    co = np.array(co)
    rounds.append((k0, np.zeros(S), np.stack(cols, 1), co[:, 0], co[:, 1], co[:, 2]))
t3 = time.perf_counter()
z3 = solve(rounds, 0.0, q3[:, 0])
t4 = time.perf_counter()
worst = 0.0
for s in (1, 7, S // 2, S):
    ref = C.build(C.scen_quotes(s), interp)
    worst = max(worst, max(abs(zd[s - 1, k] - ref["EUR_D"][k][2]) for k in range(12)),
                max(abs(z3[s - 1, k] - ref["EUR_3M"][k][2]) for k in range(11)))
print("%s, %d quote sets, numpy one thread: %.2f s in all (EUR_D rounds %.2f s, solve %.2f s; EUR_3M rounds %.2f s,"
      " solve %.2f s), %.1f us a curve pair; worst |z - QuantLib| on 4 sampled %.1e"
      % (interp, S, t4 - t0, t1 - t0, t2 - t1, t3 - t2, t4 - t3, (t4 - t0) / S * 1e6, worst))
