"""One statement's time by operator. usage: prof.py <module> <version> [threads] [rows to show]"""
import importlib, json, os, sys, tempfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import session
tables, make = importlib.import_module(sys.argv[1]).VERSIONS[sys.argv[2]]
c = session(int(sys.argv[3]) if len(sys.argv) > 3 else 1); tables(c)
out = os.path.join(tempfile.mkdtemp(), "profile.json")
c.execute("PRAGMA enable_profiling='json'"); c.execute("PRAGMA profiling_output='%s'" % out)
c.execute(make()).fetchnumpy(); c.execute("PRAGMA disable_profiling")
j = json.load(open(out)); ops = []
def walk(o, d):
    ops.append((o.get("timing") or 0, d, o["name"].strip(), o.get("intermediate_rows", 0), o.get("extra_info") or {}))
    for ch in o.get("children", []): walk(ch, d + 1)
for o in j["operator"]: walk(o, 0)
print("total %.3f s, cpu %.3f; binding %.3f, optimizer %.3f" % (j["query"]["total_time"], j["query"]["cpu_time"], j["planner"]["total_time"], j["optimizer"].get("total_time", 0)))
by = {}
for o in ops: by[o[2]] = by.get(o[2], 0) + o[0]
print("  ".join("%s %.3f" % (k, v) for v, k in sorted(((v, k) for k, v in by.items()), reverse=True)[:10]))
for t, d, name, rows, e in sorted(ops, key=lambda o: -o[0])[:int(sys.argv[4]) if len(sys.argv) > 4 else 15]:
    print("%7.3f d%-2d %-20s %9d  %s" % (t, d, name, rows, "; ".join("%s=%s" % (k, str(v).replace("\n", " ")[:120]) for k, v in e.items()
        if k in ("Join Type", "Conditions", "Groups", "Aggregates", "Projections", "Table", "Expression", "CTE Name"))))
