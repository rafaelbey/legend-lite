#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""A SWAPPED FULL RUN AGAINST ITS LIST (the owner's bar, item 3; ruling 65 of docs/rust-port/PHASE3_SHIM_DESIGN.md).

Main's full suite with ONE layer swapped to Rust passes but for a short list of main's tests that reach inside the
Java layer. The list is core_rust/swap/<layer>/SWAP_DIFFERENCES.tsv -- one row per failing case: target, class, case,
group, kind, Rust twin, reason -- and core_rust/swap/<layer>/SWAP_REFERENCE.tsv is every test target's status in such a
run (main's rust/BASELINE.tsv, the port's own targets, and the listed targets FAILED). This script holds a run to
both, EXACTLY: a failing case the list does not name, a listed case that no longer fails, a target whose status is
not the reference's, a target the reference does not know or the run did not report -- each is printed, and the exit
code is 1. It also holds the list to ruling 65's form: `kind` is `behaviour` (the row names the Rust test of the same
check, or says `missing`, which is printed) or `structure` (no twin).

The run, then the check (from the workspace root; the parser's layer shown):

    bazel test //... --keep_going --//core_rust:swap=//core_rust:parser --build_event_json_file=/tmp/swap.bep.json
    python3 core_rust/swap/swap_check.py parser /tmp/swap.bep.json bazel-testlogs

`--write` rewrites SWAP_REFERENCE.tsv from the run (the statuses as they are, the listed targets marked), for a
merge of main that adds or removes test targets; it never writes SWAP_DIFFERENCES.tsv, which is edited by hand, a row
at a time, each with its measured reason. `--self-test` checks the script's own comparison on made-up runs.
"""
import glob
import json
import os
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
KINDS = ("behaviour", "structure")


def statuses(bep):
    """label -> status, as rust/BASELINE.tsv's table has it (a test target the platform skips: SKIPPED)."""
    tests, skipped, kinds = {}, set(), {}
    with open(bep) as f:
        for line in f:
            e = json.loads(line)
            i = e.get("id", {})
            if "targetConfigured" in i:
                kinds[i["targetConfigured"]["label"]] = e.get("configured", {}).get("targetKind", "")
            elif "testSummary" in i:
                tests[i["testSummary"]["label"]] = e["testSummary"].get("overallStatus", "")
            elif "targetCompleted" in i and e.get("aborted", {}).get("reason") == "SKIPPED":
                skipped.add(i["targetCompleted"]["label"])
    out = dict(tests)
    for s in skipped:
        if s not in out and kinds.get(s, "").endswith("_test rule"):
            out[s] = "SKIPPED"
    return out


def failing_cases(testlogs, target):
    """The (class, case) of every failing case of a target, from its test.xml (every shard); one ('', '') row for a
    target that failed with no failing case in its XML (a diff test, a shell test)."""
    d = os.path.join(testlogs, target[2:].replace(":", "/"))
    out = set()
    for x in glob.glob(d + "/test.xml") + glob.glob(d + "/shard_*/test.xml"):
        try:
            root = ET.parse(x).getroot()
        except ET.ParseError:
            continue
        for tc in root.iter("testcase"):
            if tc.findall("failure") or tc.findall("error"):
                out.add((tc.get("classname") or "", tc.get("name") or ""))
    return out or {("", "")}


def read_list(path):
    """SWAP_DIFFERENCES.tsv's rows: (target, class, case) -> (group, kind, twin, reason); the form's faults."""
    rows, faults = {}, []
    with open(path) as f:
        for n, line in enumerate(f, 1):
            if line.startswith("#") or not line.strip():
                continue
            c = line.rstrip("\n").split("\t")
            if len(c) != 7:
                faults.append("%s:%d: %d columns, not 7" % (os.path.basename(path), n, len(c)))
                continue
            key = (c[0], c[1], c[2])
            if key in rows:
                faults.append("%s:%d: the case is listed twice" % (os.path.basename(path), n))
            rows[key] = tuple(c[3:])
            if c[4] not in KINDS:
                faults.append("%s:%d: kind '%s' is neither behaviour nor structure" % (os.path.basename(path), n, c[4]))
            elif c[4] == "behaviour" and c[5] in ("", "-"):
                faults.append("%s:%d: a behaviour row names its Rust twin, or says missing" % (os.path.basename(path), n))
            elif c[4] == "structure" and c[5] not in ("", "-"):
                faults.append("%s:%d: a structure row has no twin" % (os.path.basename(path), n))
            if not c[6].strip():
                faults.append("%s:%d: no reason" % (os.path.basename(path), n))
    return rows, faults


def read_reference(path):
    out = {}
    with open(path) as f:
        for line in f:
            if line.startswith("#") or not line.strip():
                continue
            c = line.rstrip("\n").split("\t")
            out[c[0]] = c[1]
    return out


def compare(run, cases, listed, reference):
    """The differences of a run (label -> status; the failing cases as (target, class, case)) from the list and the
    reference, as printable lines; empty when the run is the reference's."""
    out = []
    for k in sorted(cases - set(listed)):
        out.append("NOT LISTED, FAILING\t" + "\t".join(k))
    for k in sorted(set(listed) - cases):
        out.append("LISTED, NOT FAILING\t" + "\t".join(k))
    for t in sorted(set(run) | set(reference)):
        if t not in reference:
            out.append("TARGET NOT IN THE REFERENCE\t%s\t%s" % (t, run[t]))
        elif t not in run:
            out.append("TARGET NOT IN THE RUN\t%s\t(reference: %s)" % (t, reference[t]))
        elif run[t] != reference[t]:
            out.append("STATUS\t%s\t%s\t(reference: %s)" % (t, run[t], reference[t]))
    return out


def self_test():
    listed = {("//a:t", "C", "m()"): ("L", "structure", "-", "why")}
    ref = {"//a:t": "FAILED", "//a:u": "PASSED"}
    same = compare({"//a:t": "FAILED", "//a:u": "PASSED"}, {("//a:t", "C", "m()")}, listed, ref)
    assert same == [], same
    more = compare({"//a:t": "FAILED", "//a:u": "FAILED"}, {("//a:t", "C", "m()"), ("//a:u", "D", "n()")}, listed, ref)
    assert [m.split("\t")[0] for m in more] == ["NOT LISTED, FAILING", "STATUS"], more
    fewer = compare({"//a:t": "PASSED", "//a:u": "PASSED"}, set(), listed, ref)
    assert [m.split("\t")[0] for m in fewer] == ["LISTED, NOT FAILING", "STATUS"], fewer
    moved = compare({"//a:t": "FAILED", "//a:v": "PASSED"}, {("//a:t", "C", "m()")}, listed, ref)
    assert [m.split("\t")[0] for m in moved] == ["TARGET NOT IN THE RUN", "TARGET NOT IN THE REFERENCE"], moved
    print("self-test: 4 comparisons as expected")


def main(argv):
    if argv == ["--self-test"]:
        self_test()
        return 0
    write = "--write" in argv
    argv = [a for a in argv if a != "--write"]
    if len(argv) != 3:
        sys.exit("usage: swap_check.py LAYER BEP.json TESTLOGS [--write] | swap_check.py --self-test")
    layer, bep, testlogs = argv
    listed, faults = read_list(os.path.join(HERE, layer, "SWAP_DIFFERENCES.tsv"))
    run = statuses(bep)
    cases = set()
    for t, st in run.items():
        if st not in ("PASSED", "SKIPPED"):
            cases |= {(t, c, k) for c, k in failing_cases(testlogs, t)}
    ref_path = os.path.join(HERE, layer, "SWAP_REFERENCE.tsv")
    if write:
        per = {}
        for (t, _, _), (group, kind, _, _) in listed.items():
            per.setdefault(t, []).append("%s %s" % (group, kind))
        with open(ref_path, "w") as o:
            o.write("# label\tstatus\tdetail -- a full run with --//core_rust:swap=//core_rust:%s: main's suite"
                    " (rust/BASELINE.tsv) and the port's own targets, with the listed differences"
                    " (SWAP_DIFFERENCES.tsv) and nothing else; swap_check.py holds a run to it\n" % layer)
            for t in sorted(run):
                detail = "listed: " + ", ".join(sorted(per[t])) if t in per else ""
                o.write("%s\t%s\t%s\n" % (t, run[t], detail))
        print("wrote %s: %d targets" % (ref_path, len(run)))
    out = compare(run, cases, listed, read_reference(ref_path))
    for line in faults + out:
        print(line)
    kinds = {}
    for _, kind, twin, _ in listed.values():
        key = kind if kind != "behaviour" or twin != "missing" else "behaviour, twin MISSING"
        kinds[key] = kinds.get(key, 0) + 1
    print("run: %d targets, %d failing cases; list: %d rows %s; differences: %d; faults of the list's form: %d"
          % (len(run), len(cases), len(listed), kinds, len(out), len(faults)))
    return 1 if out or faults else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
