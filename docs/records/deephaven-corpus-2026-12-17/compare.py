"""Compare, service by service, main's generated stress files with the branch's.

A service's text is split into its query (everything before `testSuites`) and its tests (the rest); the
`// N rows` comment lines are dropped, so only what a program is asked and what it is expected to answer counts.
"""
import re, subprocess, sys, collections

FILES = ["92-services", "94-fanout-services", "94-gap-services", "99-m2m-services", "99-relmap-services",
         "99-unreached-services", "99-vocab-services"]

def show(rev, path):
    return subprocess.run(["git", "show", f"{rev}:{path}"], capture_output=True, text=True, check=True).stdout

def services(text):
    out = collections.OrderedDict()
    parts = re.split(r"(?m)^(?=Service \S+)", text)
    for p in parts[1:]:
        name = p.split()[1]
        body = "\n".join(l for l in p.splitlines() if not re.match(r"\s*//", l))
        q, _, t = body.partition("testSuites")
        out[name] = (q, t)
    return out

base, head = sys.argv[1], sys.argv[2]
total = collections.Counter()
families = collections.Counter()
for f in FILES:
    path = f"core/src/test/resources/stress/{f}.pure"
    a, b = services(show(base, path)), services(show(head, path))
    c = collections.Counter()
    moved = []
    for n, (q, t) in a.items():
        if n not in b:
            c["removed"] += 1; moved.append(("removed", n)); continue
        q2, t2 = b[n]
        if q == q2 and t == t2: c["identical"] += 1
        elif q == q2: c["same query, expected answer differs"] += 1; moved.append(("answer", n))
        elif t == t2: c["query differs, same expected answer"] += 1; moved.append(("query", n))
        else: c["both differ"] += 1; moved.append(("both", n))
    c["added"] = sum(1 for n in b if n not in a)
    total.update(c)
    print(f"{f}: {len(a)} on base, {len(b)} on head: {dict(c)}")
    for kind, n in moved:
        if kind in ("answer", "both"):
            families[re.sub(r"\d+$", "", n.split("::")[-1].split("_")[0])] += 1
print("TOTAL", dict(total))
print("expected answers that differ, by the service name's family:")
for fam, k in families.most_common():
    print(f"  {fam}: {k}")
