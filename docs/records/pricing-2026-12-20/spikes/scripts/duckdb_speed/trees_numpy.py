"""The trees in numpy: what they cost there, how many of their nodes matter, and the check of trees.py's blocks at every
node, not only at the price. usage: trees_numpy.py"""
import math
import numpy as np

A, SIGMA, N, DT, H = 0.1, 0.01, 600, 6 / 600, 510
V2 = SIGMA ** 2 / (2 * A) * (1 - math.exp(-2 * A * DT)); DX = math.sqrt(V2) * math.sqrt(3)
def branches(half):
    """each node's three branches, their middle one and its discount, on a tree cut half nodes from its middle"""
    j = np.arange(-half, half + 1); k = np.floor(j * DX * math.exp(-A * DT) / DX + 0.5).astype(int); e = j * DX * math.exp(-A * DT) - k * DX; s = math.sqrt(3) / math.sqrt(V2)
    return [(1 + e * e / V2 - e * s) / 6, (2 - e * e / V2) / 3, (1 + e * e / V2 + e * s) / 6], np.clip(k + half, 1, 2 * half - 1), np.exp(-j * DX * DT)
def back(v, tree):
    p, c, d = tree
    return d * (p[0] * v[..., c - 1] + p[1] * v[..., c] + p[2] * v[..., c + 1])
def swaptions(half=H):
    tree = p, c, d = branches(half); strikes = (0.02 + 0.02 * np.arange(100) / 99)[:, None]; q = np.zeros(2 * half + 1); q[half] = 1; phi = []
    for i in range(N):
        phi.append(math.log((q * d).sum() / math.exp(-0.03 * (i + 1) * DT)) / DT)
        q = sum(np.bincount(c + b, q * d * math.exp(-phi[i] * DT) * w, 2 * half + 1) for b, w in zip((-1, 0, 1), p))
    b = np.repeat(100 * (1 + strikes), 2 * half + 1, 1); o = np.zeros_like(b)
    for i in range(N - 1, -1, -1):
        b, o = back(b, tree) * math.exp(-phi[i] * DT), back(o, tree) * math.exp(-phi[i] * DT)
        if i % 100 == 0 and 100 <= i <= 500: o = np.maximum(o, 100 - b)
        if i % 100 == 0 and 200 <= i <= 500: b = b + 100 * strikes
    return o[:, half]
def puts(cut=False):
    """the American puts; cut: 0 above 5 standard deviations over the strike, exercised below the price at which even a put
    that never expires is, and how many nodes a strike of 100 leaves"""
    n = 1000; dt = 1 / n; dx = 0.3 * math.sqrt(dt); drift = 0.05 - 0.02 - 0.045; pu = 0.5 + 0.5 * drift * dt / dx; disc = math.exp(-0.05 * dt)
    k = (80 + 40 * np.arange(100) / 99)[:, None]; gamma = (-drift - math.sqrt(drift ** 2 + 2 * 0.05 * 0.09)) / 0.09; low, high = math.log(gamma / (gamma - 1)), 5 * 0.3
    v, kept = None, 0
    for i in range(n, -1, -1):
        x = (2 * np.arange(i + 1) - i) * dx; pay = k - 100 * np.exp(x)
        v = np.maximum(pay, 0 if v is None else disc * (pu * v[:, 1:] + (1 - pu) * v[:, :-1]))
        if cut: over = x - np.log(k / 100); v = np.where(over > high, 0, np.where(over < low, pay, v))
        if i < n: kept += ((x >= low) & (x <= high)).sum()
    return v[:, 0], kept
if __name__ == "__main__":
    import trees
    from common import session
    (whole, _), (cut, kept) = puts(), puts(True)
    print("puts: %d of 500500 nodes left at a strike of 100; the prices differ by %.1e at most" % (kept, np.abs(whole - cut).max()))
    print("swaptions: 110 nodes each side, not %d; the prices differ by %.1e at most" % (H, np.abs(swaptions() - swaptions(110)).max()))
    v, tree = np.ones(2 * H + 1), branches(H)
    for _ in range(N): v = back(v, tree)
    for sql, B, name, half, reach in [(trees.swaption_blocks(B, S), B, "%d x %d" % (B, S), 520, 501) for B, S in ((8, 5), (10, 5), (20, 10))] + [(trees.swaption_blocks(11, 5, 110), 11, "11 x 5, cut", 110, 60)]:
        sql = sql[:sql.rindex("\nSELECT trade,")] + " SELECT b, %s FROM ones WHERE i = 600 ORDER BY b" % ", ".join("v%d" % m for m in range(B))
        c = session(1); trees.swaptions(c)
        got = np.array(c.execute(sql).fetchall(), float)[:, 1:].ravel()[half - reach:half + reach + 1]   # the tree's nodes
        print("%s: %d nodes, worst %.1e relative" % (name, len(got), np.abs(got / v[H - reach:H + reach + 1] - 1).max()))
