"""QuantLib's and numpy's times beside the hand-written SQL, one thread, called from Python.
usage: references.py options|swaps|european|trees"""
import math, os, runpy, sys, time
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import numpy as np
what = sys.argv[1]
if what in ("options", "swaps"):   # 100 copies of the book, each trade built and priced once
    import lr_ref as L, opt_ref as O
    t0 = time.perf_counter(); n = 0
    for g in range(100):
        n += len(O.npvs("LINEAR_ZERO", "FLAT_FWD", O.shifted(g)) if what == "options" else L.npvs("LINEAR_ZERO", "FLAT_FWD", L.shifted(g), False))
    t = time.perf_counter() - t0
    print("QuantLib, %s: %d in %.2f s, %.0f us each; 100,002 would take %.1f s" % (what, n, t, t / n * 1e6, t / n * 100002))
elif what == "european":
    sys.argv = ["x", "1000000", "/dev/null"]
    exec(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "mc_ref.py")).read().split("# QuantLib references")[0])
    for _ in range(3):
        t0 = time.perf_counter()
        u = 0.5 + (np.arange(1000000, dtype=float) + 1.0) * (1.0 / 1.618033988749895)
        st = 100.0 * np.exp(0.03 - 0.045 + 0.3 * ppnd16(u - np.floor(u)))
        p = math.exp(-0.05) * np.mean(np.maximum(st - 100.0, 0.0))
        print("numpy, European, a million paths: %.3f s (%.12f)" % (time.perf_counter() - t0, p))
elif what == "trees":
    n = 1000; dt = 1 / n; dx = 0.3 * math.sqrt(dt); pu = 0.5 + 0.5 * ((0.05 - 0.02 - 0.045) * dt) / dx; disc = math.exp(-0.05 * dt); k = 80 + 40 * np.arange(100) / 99
    for _ in range(3):
        t0 = time.perf_counter(); v = np.maximum(k[:, None] - 100 * np.exp((2 * np.arange(n + 1) - n) * dx), 0)
        for i in range(n - 1, -1, -1):
            v = np.maximum(k[:, None] - 100 * np.exp((2 * np.arange(i + 1) - i) * dx), disc * (pu * v[:, 1:] + (1 - pu) * v[:, :-1]))
        print("numpy, American puts: %.3f s (%.12f)" % (time.perf_counter() - t0, v[50, 0]))
    from trees_numpy import swaptions
    for _ in range(3):
        t0 = time.perf_counter(); o = swaptions(); print("numpy, Bermudan swaptions: %.3f s (%.12f)" % (time.perf_counter() - t0, o[0]))
    runpy.run_path(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "ql_timing.py"))
else:
    sys.exit("no references for " + what)
