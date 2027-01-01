"""Step 0 (b): the corpus's feature and stacking scores, counted on lite's verdicts beside legend-engine's.

  python3 -B lite_coverage.py <repo root> [<stress-suites-pass.txt> <stress-suites-fail.txt> <stress-suites-skipped.txt>] [--pairs-out FILE]

A service counts for legend-engine when it is not quarantined (executed.py's and stacking.py's own rule), and for lite
when, besides, every one of its tests passed in lite's run: it is in the pass ledger and in neither the fail nor
the skipped ledger (a service lite never ran, such as one in a file lite excludes, does not count).
Reads scripts/corpus as it is; writes nothing there.
"""
import itertools
import os
import sys
from collections import Counter

root = os.path.abspath(sys.argv[1])
sys.path.insert(0, os.path.join(root, "scripts", "corpus"))
os.chdir(root)

import executed  # noqa: E402
import model  # noqa: E402
import quarantine  # noqa: E402
import stacking  # noqa: E402

args = [a for a in sys.argv[2:] if not a.startswith("--")]
lite_bad = set()
lite_pass = None
for path in args:
    names = set()
    for line in open(path, encoding="utf-8"):
        line = line.strip()
        if line:
            names.add(line.split(" / ")[0].strip())
    if "-pass" in os.path.basename(path):
        lite_pass = names
    else:
        lite_bad |= names

c = model.load()
specs = executed.all_specs(c)
q_engine = set(quarantine.ENGINE_QUARANTINE) | set(quarantine.HANGS)
names = {s.name for s in specs}
never_run = set()
if lite_pass is not None:
    never_run = names - lite_pass - lite_bad
    lite_bad |= never_run
q_lite = q_engine | lite_bad
print(f"specs lite never ran (no line in any of lite's ledgers): {len(never_run)}")
for n in sorted(never_run)[:40]:
    print("   ", n)
print(f"specs: {len(specs)}; quarantined on legend-engine: {len(q_engine & names)}; "
      f"not passing in lite: {len(lite_bad & names)} (of {len(lite_bad)} services in lite's ledgers)")

rows_e = executed.report(c, specs, q_engine)
rows_l = executed.report(c, specs, q_lite)
ok_e = {n for n, ok, _ in rows_e if ok}
ok_l = {n for n, ok, _ in rows_l if ok}
meas = [n for n, ok, _ in rows_e if ok is not None]
print(f"\nFEATURES executed by a passing service: legend-engine {len(ok_e)} of {len(meas)}; lite {len(ok_l)} of {len(meas)}")
lost = [n for n in meas if n in ok_e and n not in ok_l]
print(f"features legend-engine executes and lite does not ({len(lost)}):")
for n in lost:
    print("   ", n)


def pairs_of(q):
    prof = stacking.profile(c, specs, q)
    pairs, triples = Counter(), Counter()
    for feats in prof.values():
        fs = sorted(feats)
        for p in itertools.combinations(fs, 2):
            pairs[p] += 1
        for t in itertools.combinations(fs, 3):
            triples[t] += 1
    universe = sorted({f for v in prof.values() for f in v})
    return prof, pairs, triples, universe


prof_e, pairs_e, triples_e, uni_e = pairs_of(q_engine)
prof_l, pairs_l, triples_l, uni_l = pairs_of(q_lite)
possible = list(itertools.combinations(uni_e, 2))
possible3 = len(uni_e) * (len(uni_e) - 1) * (len(uni_e) - 2) // 6
feasible, blocked = stacking.feasible_pairs(c, uni_e)
print(f"\nSTACKING over {len(uni_e)} constructs (lite's passing services reach {len(uni_l)} of them)")
print(f"  passing services: legend-engine {len(prof_e)}; lite {len(prof_l)}")
print(f"  max depth: legend-engine {max(map(len, prof_e.values()))}; lite {max(map(len, prof_l.values()))}")
print(f"  pairs   of {len(possible)}: legend-engine {sum(1 for p in possible if pairs_e[p])}; "
      f"lite {sum(1 for p in possible if pairs_l[p])}")
print(f"  pairs a query could reach, of {len(feasible)}: legend-engine "
      f"{sum(1 for p in feasible if pairs_e[p])}; lite {sum(1 for p in feasible if pairs_l[p])}")
print(f"  triples of {possible3}: legend-engine {len(triples_e)}; lite {len(triples_l)}")
lost_pairs = sorted(p for p in possible if pairs_e[p] and not pairs_l[p])
print(f"\npairs legend-engine covers and lite does not ({len(lost_pairs)}):")
for a, b in lost_pairs[:80]:
    print(f"    {a.split('  ')[-1]:<30} + {b.split('  ')[-1]:<30} ({pairs_e[(a, b)]} services on legend-engine)")
missing = [u for u in uni_e if u not in uni_l]
if missing:
    print("\nconstructs no lite-passing service reaches:", ", ".join(m.split("  ")[-1] for m in missing))

# what the pair matrix leaves out: executed.py's features that are not among stacking.py's constructs
stack_names = {u for u in uni_e}
left_out = [n for n in meas if n not in stack_names]
print(f"\nexecuted.py features that are NOT constructs of the pair matrix: {len(left_out)} of {len(meas)}")
fam = Counter(n.split()[0][:1] if n[:2] != "--" else "--" for n in left_out)
print("  by family letter:", dict(sorted(fam.items())))
