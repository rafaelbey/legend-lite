"""Step 0 (c): MFT's grid (a mapping feature against a query feature) read off the stress corpus.

  python3 -B mft_grid.py <repo root> <lite pass ledger> <lite fail ledger> <lite skipped ledger>

A cell counts for legend-engine when a service that is not quarantined has the mapping construct (stacking.py's
profile) and its query text holds the query feature; for lite when that service also passed every test in lite's run.
"""
import glob, os, re, sys
from collections import defaultdict
root = os.path.abspath(sys.argv[1]); sys.path.insert(0, os.path.join(root, "scripts", "corpus")); os.chdir(root)
import executed, model, quarantine, stacking  # noqa: E402

def names(p): return {l.split(" / ")[0].strip() for l in open(p, encoding="utf-8") if l.strip()}
lite_ok = names(sys.argv[2]) - names(sys.argv[3]) - names(sys.argv[4])
c = model.load(); specs = executed.all_specs(c)
q = set(quarantine.ENGINE_QUARANTINE) | set(quarantine.HANGS)
prof = stacking.profile(c, specs, q)
src = {}
for p in glob.glob(os.path.join(root, "core/src/test/resources/stress/*.pure")):
    s = open(p, encoding="utf-8").read()
    for m in re.finditer(r"^Service (stress::\S+)\s*\n\{(.*?)(?=^Service |\Z)", s, re.S | re.M):
        body = m.group(2); i = body.find("query:"); j = body.find("testSuites:")
        src[m.group(1)] = body[i:j if j > 0 else len(body)]
MAPPING = [("simple (any relational)", None), ("filter", "B2  ~filter"), ("union", "E6  Operation union"),
           ("distinct", "B4  ~distinct"), ("embedded", "A6  embedded"), ("groupBy", "B5  ~groupBy"),
           ("crossStore", "E3  XStore"), ("model-to-model", "E2  Pure/M2M ~src")]
QUERY = [("tds", r"->project\("), ("graphFetch", r"->graphFetch"), ("filter", r"->filter\("), ("exists", r"->exists\("),
         ("isEmpty", r"->isEmpty\(\)|->isNotEmpty\(\)"), ("sort", r"->sort(By|ByReversed)?\("), ("take", r"->(take|limit)\("),
         ("drop", r"->drop\("), ("slice", r"->slice\("), ("first", r"->first\(\)"), ("distinct", r"->distinct\("),
         ("groupBy", r"->groupBy\(")]
cell_e = defaultdict(int); cell_l = defaultdict(int)
for name, feats in prof.items():
    text = src.get(name)
    if text is None: continue
    qs = [k for k, rx in QUERY if re.search(rx, text)]
    for mk, construct in MAPPING:
        if construct is None or construct in feats:
            for k in qs:
                cell_e[(mk, k)] += 1
                if name in lite_ok: cell_l[(mk, k)] += 1
print("cells: services on legend-engine / of them right in lite\n")
print(f"{'':24s}" + "".join(f"{k:>12s}" for k, _ in QUERY))
tot = cov_e = cov_l = 0
for mk, _ in MAPPING:
    row = ""
    for k, _ in QUERY:
        e, l = cell_e[(mk, k)], cell_l[(mk, k)]; tot += 1; cov_e += bool(e); cov_l += bool(l)
        row += f"{(str(e) + '/' + str(l)) if e else '.':>12s}"
    print(f"{mk:24s}{row}")
print(f"\ncells {tot}: a service on legend-engine {cov_e}; a service right in lite {cov_l}")
print("not in the pair matrix at all, so not counted here: MFT's extend, merge and M2M row explosion")
