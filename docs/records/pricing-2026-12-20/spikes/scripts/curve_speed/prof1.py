"""Profile one statement of a variant: run the statements before it, then EXPLAIN ANALYZE it.
usage: prof1.py <variant> <quote sets> <table> [threads]"""
import os, sys, json
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import OUT, connect
import variants
name, n, target = sys.argv[1], int(sys.argv[2]), sys.argv[3]
T = int(sys.argv[4]) if len(sys.argv) > 4 else 4
c = connect(n, T)
for tname, sql in getattr(variants, name)():
    if tname == target:
        c.execute("PRAGMA enable_profiling = 'json'"); c.execute("PRAGMA profiling_output = '%s'" % os.path.join(OUT, "prof_out.json"))
        c.execute("CREATE TEMP TABLE %s AS %s" % (tname, sql))
        c.execute("PRAGMA disable_profiling")
        break
    c.execute("CREATE TEMP TABLE %s AS %s" % (tname, sql))
p = json.load(open(os.path.join(OUT, "prof_out.json")))
ops = []
def walk(node, depth):
    t = node.get("timing", 0.0) or 0.0
    ops.append((t, depth, node.get("name", "?").strip(), node.get("intermediate_rows", 0), node.get("extra_info") or {}))
    for ch in node.get("children", []): walk(ch, depth + 1)
for ch in p["operator"]: walk(ch, 0)
print("total %.2f s, cpu %.2f s, rows through operators %d" % (p["query"]["total_time"], p["query"]["cpu_time"], p["query"]["total_intermediate_rows"]))
for t, d, nm, card, ex in sorted(ops, key=lambda o: -o[0])[:16]:
    info = {k: (v if len(str(v)) < 100 else str(v)[:100] + "...") for k, v in ex.items() if k in ("Join Type", "Conditions", "Groups", "Aggregates", "Estimated Cardinality", "Table", "Function")}
    print("%6.3f s  d%-2d %-22s rows %-10s %s" % (t, d, nm, card, info))
