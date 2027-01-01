"""erf as lite writes it for a database that has none (core's lowering/ErfFormula), and as #107 first wrote it: how far
each is from erf at 40 digits, and what each costs a value on DuckDB.
Usage: python3 formula.py accuracy | speed   (duckdb 2.0.1, numpy, mpmath). What it printed: README.md."""
import sys, time

SUN_P = [-2.37630166566501626084e-05, -5.77027029648944159157e-03, -2.84817495755985104766e-02, -3.25042107247001499370e-01,
         1.28379167095512558561e-01]
SUN_Q = [-3.96022827877536812320e-06, 1.32494738004321644526e-04, 5.08130628187576562776e-03, 6.50222499887672944485e-02,
         3.97917223959155352819e-01, 1.0]
CODY_P = [2.15311535474403846e-08, 5.64188496988670089e-01, 8.88314979438837594e+00, 6.61191906371416295e+01,
          2.98635138197400131e+02, 8.81952221241769090e+02, 1.71204761263407058e+03, 2.05107837782607147e+03,
          1.23033935479799725e+03]
CODY_Q = [1.0, 1.57449261107098347e+01, 1.17693950891312499e+02, 5.37181101862009858e+02, 1.62138957456669019e+03,
          3.29079923573345963e+03, 4.36261909014324716e+03, 3.43936767414372164e+03, 1.23033935480374942e+03]
# Cody's third fraction, for |x| above 4, which #107 used and lite no longer needs
FAR_P = [1.63153871373020978e-02, 3.05326634961232344e-01, 3.60344899949804439e-01, 1.25781726111229246e-01,
         1.60837851487422766e-02, 6.58749161529837803e-04]
FAR_Q = [1.0, 2.56852019228982242e+00, 1.87295284992346047e+00, 5.27905102951428412e-01, 6.05183413124413191e-02,
         2.33520497626869185e-03]

def accuracy(n=20000):
    import mpmath as mp, numpy as np
    mp.mp.dps = 40
    rng = np.random.default_rng(1)
    def poly(z, cs):
        e = np.full_like(z, cs[0])
        for c in cs[1:]: e = e * z + c
        return e
    def sun(x): return x + x * (poly(x * x, SUN_P) / poly(x * x, SUN_Q))
    def cody(x): return 1 - np.exp(-(x * x)) * (poly(x, CODY_P) / poly(x, CODY_Q))
    def far(x):
        r = 1 / (x * x)
        return 1 - np.exp(-(x * x)) * (0.5641895835477563 - r * (poly(r, FAR_P) / poly(r, FAR_Q))) / x
    after = np.nextafter(0.84375, 1)
    for name, f, a, b in (("Sun's", sun, 1e-12, 0.84375), ("Cody's second", cody, after, 4.0), ("Cody's second", cody, 4.0, 6.0),
                          ("Cody's third (#107)", far, 4.0, 6.0)):
        xs = np.unique(np.concatenate([np.linspace(a, b, n // 2), rng.uniform(a, b, n // 2), [a, b]]))
        got, worst, at = f(xs), 0.0, None
        for x, g in zip(xs, got):
            true = mp.erf(mp.mpf(float(x)))
            off = float(abs(mp.mpf(float(g)) - true) / mp.mpf(float(np.spacing(float(true)))))
            if off > worst: worst, at = off, x
        print("%-20s %.5f to %.5f: %5d values, at most %.2f units in the last place (at %.5f), %d steps down"
              % (name, a, b, len(xs), worst, at, int((np.diff(got) < 0).sum())))
    first = next(x for x in np.linspace(5.9, 5.95, 5001) if float(mp.erf(mp.mpf(float(x)))) == 1.0)
    print("erf is 1 in a double from %.4f; at 6 the formula gives %r" % (first, float(cody(np.array([6.0]))[0])))

def lit(c):
    s = repr(c).upper()
    return s if "E" in s else s + "E0"
def horner(z, cs):
    e = lit(cs[0])
    for c in cs[1:]: e = "(%s * %s + %s)" % (e, z, lit(c))
    return e
def lites(x):
    square, size = "(CAST(%s AS DOUBLE) * %s)" % (x, x), "abs(%s)" % x
    return ("CASE WHEN {a} <= 0.84375E0 THEN {x} + {x} * ({p} / {q}) WHEN {a} < 6E0 THEN CASE WHEN {x} < 0E0 THEN -1E0 ELSE 1E0"
            " END * (1E0 - exp(-{s}) * ({r} / {t})) WHEN {x} <= -6E0 THEN -1E0 WHEN -{x} <= -6E0 THEN 1E0 ELSE {x} END").format(
                a=size, x=x, s=square, p=horner(square, SUN_P), q=horner(square, SUN_Q), r=horner(size, CODY_P), t=horner(size, CODY_Q))
def first(x):
    """#107's: four pieces, the argument read 77 times"""
    size, clamped = "abs(%s)" % x, "LEAST(abs(%s), 27E0)" % x
    square = "(%s * %s)" % (clamped, clamped); near = "LEAST(%s, 0.7119140625E0)" % square
    sign = "CASE WHEN %s >= 0E0 THEN 1E0 ELSE -1E0 END" % x; e = "exp(-LEAST(%s, 700E0))" % square
    z = "GREATEST(%s, 4E0)" % clamped; r = "(1E0 / (%s * %s))" % (z, z)
    return ("CASE WHEN {x} IS NULL THEN NULL WHEN {x} <> {x} OR ({x} > 0E0 AND -{x} > 0E0) THEN {x} WHEN {a} <= 0.84375E0 THEN {x} + {x} *"
            " ({p1} / {q1}) WHEN {a} <= 4E0 THEN {s} * (1E0 - {e} * ({p2} / {q2})) WHEN {a} < 27E0 THEN {s} * (1E0 - ({e} *"
            " (0.5641895835477563E0 - {r} * ({p3} / {q3}))) / {z}) WHEN {a} >= 27E0 THEN {s} ELSE {x} END").format(x=x, a=size, s=sign, e=e,
                r=r, z=z, p1=horner(near, SUN_P), q1=horner(near, SUN_Q), p2=horner(clamped, CODY_P), q2=horner(clamped, CODY_Q),
                p3=horner(r, FAR_P), q3=horner(r, FAR_Q))

def speed(n=3_000_000):
    import duckdb
    c = duckdb.connect(); c.execute("SET threads = 1"); c.execute("SET disabled_optimizers = 'projection_pullup'")   # as lite's sessions run
    c.execute("CREATE TABLE t AS SELECT (sqrt(-2 * ln(random() + 1e-300)) * cos(6.283185307179586 * random()))::DOUBLE AS d FROM range(%d)" % n)
    d = "(d * 0.7071067811865476E0)"
    forms = {"#107's, of a computed value": "SELECT %s AS e FROM t" % first(d),
             "#107's, of a column": "SELECT %s AS e FROM (SELECT %s AS x FROM t)" % (first("x"), d),
             "lite's, of a computed value": "SELECT %s AS e FROM t" % lites(d),
             "lite's, of a column": "SELECT %s AS e FROM (SELECT %s AS x FROM t)" % (lites("x"), d)}
    def best(q):
        times = []
        for _ in range(5):
            a = time.time(); c.execute("SELECT sum(e) FROM (%s)" % q).fetchall(); times.append(time.time() - a)
        return min(times)
    alone = best("SELECT %s AS e FROM t" % d)
    for name, q in forms.items(): print("%-28s %6.1f ns a value, %5d characters" % (name, (best(q) - alone) * 1e9 / n, len(q)))
    print("largest difference: %r" % c.execute("SELECT max(abs(%s - %s)) FROM (SELECT %s AS x FROM t)" % (first("x"), lites("x"), d)).fetchone()[0])

{"accuracy": accuracy, "speed": speed}[sys.argv[1]]()
