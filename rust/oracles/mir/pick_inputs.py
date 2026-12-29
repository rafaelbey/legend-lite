#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""THE INPUTS OF THE LITERAL PICK'S MEASUREMENTS (stage S step S3; docs/rust-port/SQL_FUZZ.md "The pick's bound",
docs/rust-port/sql-fuzz/s3.main-pick.txt, rust/oracles/mir/listed-differences.tsv). Each is {"query": <a select of T
with one projection>}: the args of `query.renderStatement`, read by main's MirJson (DepthMain.java) and by the seam.

  pick_inputs.py nest K D OUT [FN]        FN (LIST_AT; LIST_GET for the dialects that write it as the pick) of a
                                          literal array of K BIGINTs at a COMPUTED position, the position itself such
                                          a read, D levels; the innermost position is the column ID.   kKdD.json
  pick_inputs.py top KTOP K D OUT [FN]    the nest with ONE more pick of KTOP elements on top: a single pick of
                                          KTOP * (2^(D+1) - 1) arms for K = 2.                         tKTOPkKdD.json
  pick_inputs.py dropped K D OUT [FN]     the nest as the one element of a literal array whose LIST_LENGTH is the
                                          projection: the carrier rewrite folds the length, the picks are never
                                          written.                                                     dropKdD.json
  pick_inputs.py many M K D OUT [FN]      M projections, each the nest.                                mMkKdD.json
"""
import copy
import json
import sys

FRAME = {"query": {"_type": "select", "projections": [{"expr": None, "alias": "c0", "out": None}], "distinct": False,
                   "from": {"_type": "table", "name": "T", "alias": "t0", "outputs": [], "call": False,
                            "storedTypes": {}, "quoting": {"schema": False, "table": False}},
                   "where": None, "groupBy": [], "orderBy": [], "limit": None, "outputs": []}}


def big(nullable):
    return {"_type": "typed", "sqlType": {"_type": "scalar", "name": "BIGINT"}, "nullable": nullable}


ARRAY = {"_type": "typed", "sqlType": {"_type": "array", "element": {"_type": "scalar", "name": "BIGINT"}},
         "nullable": False}


def literal(elements):
    return {"_type": "arrayLit", "type": ARRAY, "elements": elements}


def ints(k):
    return literal([{"_type": "intLit", "type": big(False), "value": i + 1} for i in range(k)])


def nest(k, d, fn):
    e = {"_type": "column", "type": big(True), "table": "t0", "name": "ID", "origin": "PHYSICAL"}
    for _ in range(d):
        e = {"_type": "call", "type": big(True), "fn": fn, "args": [ints(k), e]}
    return e


def main(a):
    mode = a[0]
    frame = copy.deepcopy(FRAME)
    if mode == "nest":
        k, d, out = int(a[1]), int(a[2]), a[3]
        frame["query"]["projections"][0]["expr"] = nest(k, d, a[4] if len(a) > 4 else "LIST_AT")
    elif mode == "top":
        kt, k, d, out = int(a[1]), int(a[2]), int(a[3]), a[4]
        fn = a[5] if len(a) > 5 else "LIST_AT"
        frame["query"]["projections"][0]["expr"] = {"_type": "call", "type": big(True), "fn": fn,
                                                    "args": [ints(kt), nest(k, d, fn)]}
    elif mode == "dropped":
        k, d, out = int(a[1]), int(a[2]), a[3]
        frame["query"]["projections"][0]["expr"] = {"_type": "call", "type": big(False), "fn": "LIST_LENGTH",
                                                    "args": [literal([nest(k, d, a[4] if len(a) > 4 else "LIST_AT")])]}
    elif mode == "many":
        m, k, d, out = int(a[1]), int(a[2]), int(a[3]), a[4]
        e = nest(k, d, a[5] if len(a) > 5 else "LIST_AT")
        frame["query"]["projections"] = [{"expr": e, "alias": "c%d" % i, "out": None} for i in range(m)]
    else:
        raise SystemExit(__doc__)
    with open(out, "w") as f:
        json.dump(frame, f, separators=(",", ":"))


if __name__ == "__main__":
    sys.setrecursionlimit(1 << 20)  # a nest of 1,000 levels is 4,000 frames of json.dump
    main(sys.argv[1:])
