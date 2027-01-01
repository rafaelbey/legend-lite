"""What it saves to keep tables between runs, not make them inside the pricing statement: the per-day tables (days), or the
whole book's dates and amounts, so that only the market's part is priced again when the curves move (book). old: the
per-day tables of the spike's own program, as lite writes it. usage: stored.py <days|book|old> <swaps|mixed_swaps> [copies]"""
import re, sys, time
from common import mixed_swaps, session, swaps
from swaps import lite, npv
from bench import diff

def steps(sql):
    """the WITH steps of a statement, in order, as (name, the step, its query), and what follows them"""
    out, i = [], sql.index("WITH ") + 5
    while True:
        m = re.compile(r"\s*(?:--[^\n]*\n\s*)*(\w+) AS (?:NOT MATERIALIZED |MATERIALIZED )?\(").match(sql, i)
        j, depth, quoted = m.end(), 1, False
        while depth:
            if sql[j] == "'": quoted = not quoted
            if not quoted: depth += (sql[j] == "(") - (sql[j] == ")")
            j += 1
        out.append((m[1], sql[m.start():j].strip(), sql[m.end():j - 1]))
        if sql[j] != ",": return out, sql[j:]
        i = j + 1

DAYS = "days marked adj bdays conv adjd nodes segs grid adjm ixs rules fdates fwds paydays pays odays overnight".split()
MARKET = "nodes segs grid fwds pays overnight own locked fra dep".split()

def discounted_last():
    """npv() with a coupon's discount factor looked up where it is priced, so the coupons read no curve"""
    s = npv()
    for old, new, n in ((" * y.df AS nq", " AS n0, p.ri * 100000 + e.k AS pk", 2), (", y.sg, y.sa, y.sb", "", 2), (" JOIN pays y ON y.pkey = p.ri * 100000 + e.k", "", 2),
            ("c.nq * CASE", "c.n0 * y.df * CASE", 1), ("FROM cpn c LEFT JOIN", "FROM cpn c JOIN pays y ON y.pkey = c.pk LEFT JOIN", 1),
            ("o.nq * ((exp", "o.n0 * y.df * ((exp", 1), ("FROM own o LEFT JOIN locked l USING (trade, s)", "FROM own o JOIN pays y ON y.pkey = o.pk LEFT JOIN locked l USING (trade, s)", 1)):
        assert s.count(old) == n, (old, s.count(old))
        s = s.replace(old, new)
    return s

def split(sql, stored):
    """the statements that make the stored steps, and the statement that reads them"""
    all_steps, rest = steps(sql)
    return (["CREATE TABLE %s AS %s" % (name, body) for name, _, body in all_steps if stored(name)],
        "WITH " + ",\n".join(text for name, text, _ in all_steps if not stored(name)) + rest)

def reads_the_book(sql):
    """the names of the steps that read the trades, or a step that does"""
    found = set()
    for name, _, body in steps(sql)[0]:
        if re.search(r"\b(FROM|JOIN) (legs|fras|deposits)\b", body) or any(re.search(r"\b%s\b" % f, body) for f in found): found.add(name)
    return found

if __name__ == "__main__":
    what, book = sys.argv[1], {"swaps": swaps, "mixed_swaps": mixed_swaps}[sys.argv[2]]
    sizes = [int(sys.argv[3])] if len(sys.argv) > 3 else []
    once = lite() if what == "old" else npv(); trades = reads_the_book(once)
    made, again = split(once, lambda n: n not in trades) if what == "old" else split(once, lambda n: n in DAYS) if what == "days" else split(discounted_last(), lambda n: n not in MARKET)
    for threads in (1, 4):
        c = session(threads); book(c, *sizes)
        t0 = time.perf_counter()
        for q in made: c.execute(q)
        making = time.perf_counter() - t0
        if what == "book": c.execute("UPDATE knots SET z = z + 0.0001 * (1 + (epoch(kd) // 86400) % 3)")   # the market moves
        best, answers = {}, {}
        for _ in range(2 if what == "old" else 4):
            for name, q in (("one statement", once), ("again, from the tables", again)):
                t0 = time.perf_counter(); answers[name] = list(c.execute(q).fetchnumpy().values()); best[name] = min(best.get(name, 9e9), time.perf_counter() - t0)
        print("%-4s %-11s %d swaps, %d thread%s: tables made in %.3f s; %s (%s)" % (what, book.__name__, len(answers["one statement"][0]), threads, "s"[:threads > 1], making,
            ", ".join("%s %.3f s" % kv for kv in best.items()), diff(*answers.values())), flush=True)
        c.close()
