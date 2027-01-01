"""Run a variant's structural statements and dump the knot rows (kd for EUR_D, k3 for EUR_3M) as JSON, for the
unrolled experiment's literals."""
import os, json
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import OUT, connect
import variants
c = connect(1)
want = {"kd", "k3"}
for tname, sql in variants.lean6n():
    if tname in ("__let15", "__let18", "knots_out"):
        continue
    if tname in ("zl",):
        continue
    c.execute("CREATE TEMP TABLE %s AS %s" % (tname, sql))
out = {}
for t in sorted(want):
    cur = c.execute("SELECT * FROM %s ORDER BY k" % t)
    cols = [d[0] for d in cur.description]
    out[t] = [dict(zip(cols, [v if not hasattr(v, "isoformat") else str(v) for v in r])) for r in cur.fetchall()]
json.dump(out, open(os.path.join(OUT, "struct.json"), "w"), indent=0)
print({t: (len(v), len(v[0])) for t, v in out.items()})
print(out["kd"][0])
print({k: v for k, v in out["k3"][4].items() if v is not None})
