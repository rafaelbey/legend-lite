#!/usr/bin/env python3
"""The ledger's check: every file the Deephaven branch has and `main` has not is a row of ledger.tsv.

    python3 docs/records/deephaven-landing-ledger/check.py [<main ref> [<branch ref>]]

The refs default to origin/main and HEAD. It fails on a file of the difference with no row, on a row whose
package, phase or status is not one of the ledger's own, and on a path written twice. A note is optional. A row whose file is
no longer in the difference is reported and does not fail: that is a file which has landed on `main` or
left the branch, and its row is the record of where it went. Nothing but git and this folder is read.
"""
import csv
import pathlib
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent

# A package's slug begins with its phase: p1-ema is phase 1. These have none, and say what they are instead.
NO_PHASE = {
    "docs": "docs", "generated": "generated", "drop-214": "drop",
    "q-risk-demo": "question", "q-shared-subtrees": "question",
}
PACKAGES = {
    "p1-ema", "p1-connections", "p1-data-product", "p1-ingest", "p1-deployment", "p1-live-tab", "p1-market",
    "p1-data-space", "p1-datacube", "p1-depot", "p1-corpus", "p1-compiler",
    "p2-wire", "p2-dialect", "p2-plan-node", "p2-driver", "p2-reader", "p2-lanes",
    "p3-engine", "p3-grids", "p3-live", "p3-lanes",
    "p4-load",
    "p5-base",
} | set(NO_PHASE)
# In `also` only: a questioned thing a file holds beside its own package.
ALSO_ONLY = {"q-schedule", "q-parameters"}
COLUMNS = ["path", "status", "phase", "package", "also", "note"]


def main(argv):
    base = argv[1] if len(argv) > 1 else "origin/main"
    head = argv[2] if len(argv) > 2 else "HEAD"
    diff = subprocess.run(
        ["git", "diff", "--name-status", "--no-renames", base, head],
        check=True, capture_output=True, text=True,
    ).stdout
    changed = {}
    for line in diff.splitlines():
        status, path = line.split("\t", 1)
        changed[path] = status

    problems = []
    rows = {}
    with open(HERE / "ledger.tsv", newline="") as f:
        reader = csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
        header = next(reader)
        if header != COLUMNS:
            problems.append(f"the header is {header}, not {COLUMNS}")
        for n, row in enumerate(reader, start=2):
            if len(row) != len(COLUMNS):
                problems.append(f"line {n}: {len(row)} columns, not {len(COLUMNS)}")
                continue
            path, status, phase, package, also, note = row
            if path in rows:
                problems.append(f"line {n}: {path} is written twice")
            rows[path] = row
            if package not in PACKAGES:
                problems.append(f"line {n}: {path}: no such package, {package!r}")
            want = NO_PHASE.get(package, package[1:2])
            if phase != want:
                problems.append(f"line {n}: {path}: phase {phase!r} beside package {package!r} (expected {want!r})")
            for slug in filter(None, also.split(",")):
                if slug not in PACKAGES | ALSO_ONLY:
                    problems.append(f"line {n}: {path}: no such package in `also`, {slug!r}")
            if status not in ("A", "M", "D"):
                problems.append(f"line {n}: {path}: status {status!r}")

    for path in sorted(changed):
        if path not in rows:
            problems.append(f"no row: {path} ({changed[path]})")
        elif rows[path][1] != changed[path]:
            problems.append(f"{path}: the ledger says {rows[path][1]}, git says {changed[path]}")

    gone = sorted(p for p in rows if p not in changed)
    print(f"{len(changed)} files differ between {base} and {head}; the ledger has {len(rows)} rows.")
    if gone:
        print(f"{len(gone)} rows are of files no longer in the difference (landed on main, or gone from the branch):")
        for p in gone:
            print(f"  {p}  [{rows[p][3]}]")
    if problems:
        print(f"\n{len(problems)} problems:")
        for p in problems:
            print(f"  {p}")
        return 1
    print("Every file of the difference has its row.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
