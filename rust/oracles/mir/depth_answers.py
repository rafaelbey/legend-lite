#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""depth_answers.py: MAIN'S DEEPEST ANSWERS, FROZEN (stage S, S3 round 2; rust/oracles/mir/depth-answers.tsv.zst).

For each cell of docs/rust-port/sql-fuzz/depth-main.tsv measured as render / platform / query.renderStatement / jit
(a deep shape of the fuzz engine x a dialect: the deepest nesting main's Java ended properly on, on a default 2 MB
thread, warmed), the shape's text at that nesting is made by the fuzz engine (LITE_FUZZ_SHAPE_TEXT) and read by main's
MirJson (the two DML shapes by the overlay's SeamMirJson, a reader alone). Then, in DepthMain.java:

  handoff   the args text THE SHIM HANDS THE LIBRARY for that tree ({"query": SeamMirJson's writing of it}, compact):
            the file's input. It is not the engine's text: main's records make their own types (a literal is not
            nullable, a struct literal's type is its fields'), and the library is asked with what main's tree is.
  answer    main's fresh dialect's renderStatement of the tree, on a 1 GiB thread (the JIT's state decides nothing).

One line a text: shape, levels (the shape's), levels of JSON of the args, op, the answers (`Dialect=A <UTF-8 bytes>
<fnv1a64 of main's SQL>` | `Dialect=E <class>: <message, cut at 160 chars>`, `;;`-separated), the args.

A NEST OF TYPED STRUCT OR ARRAY LITERALS IS TAKEN AT --literals LEVELS (default 1,000), not at main's deepest answer:
each literal carries its own type, so the hand-off's text is as long as the SQUARE of the nesting (measured: struct
literals 25.2 MB at 1,000 nested, 100.4 MB at 2,000; 7.8 GB at main's deepest answer, 17,600 at MongoDb, where no
Java String holds it). Their rows say so (`capped` in the levels column's note). AT MAIN'S OWN DEPTH they are frozen
by DepthLiterals.java beside this file (stage S step S4): its rows are appended to this script's output, their args
written under the seam's type table (`N tabled` in the levels column), whose text is as long as the nest.

  depth_answers.py --java JAVA --cp MAIN_CP:SEAM:DEPTHMAIN_CLASSES --fuzz FUZZ_TEST_BINARY --cells depth-main.tsv
                   --out depth-answers.tsv [--tmp DIR] [--cap SECONDS] [--literals N]     (then: zstd -19 --long=27)

The Rust side holds the file natively and at the C boundary (`the_seam_answers_mains_deepest_answers`,
`the_c_boundary_answers_mains_deepest_answers`).
"""
import argparse, csv, os, queue, subprocess, threading

DML = ("a delete's filter", "an insert's query")
QUADRATIC = ("struct literals", "array literals")


def json_levels(text):
    depth = deepest = 0
    quoted = escaped = False
    for ch in text:
        if quoted:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                quoted = False
        elif ch == '"':
            quoted = True
        elif ch in "{[":
            depth += 1
            deepest = max(deepest, depth)
        elif ch in "}]":
            depth -= 1
    return deepest


def main():
    p = argparse.ArgumentParser()
    for name in ("java", "cp", "fuzz", "cells", "out"):
        p.add_argument("--" + name, required=True)
    p.add_argument("--tmp", default="/tmp")
    p.add_argument("--cap", type=int, default=600)
    p.add_argument("--literals", type=int, default=1000)
    a = p.parse_args()
    cells = {}
    for r in csv.reader((l for l in open(a.cells) if not l.startswith("#")), delimiter="\t"):
        if r[:3] == ["render", "platform", "query.renderStatement"] and r[5] == "jit" and r[6].isdigit() and int(r[6]) > 0:
            n = int(r[6])
            if r[3] in QUADRATIC:
                n = min(n, a.literals)
            cells.setdefault((r[3], n), []).append(r[4])
    state = {}

    def start():
        jvm = subprocess.Popen([a.java, "-Xmx12g", "-cp", a.cp, "DepthMain"], stdin=subprocess.PIPE,
                               stdout=subprocess.PIPE, text=True, bufsize=1)
        lines = queue.Queue()
        threading.Thread(target=lambda: [lines.put(l.rstrip("\n")) for l in jvm.stdout], daemon=True).start()
        state["jvm"], state["lines"] = jvm, lines
        return [lines.get(timeout=60), lines.get(timeout=60)]

    def ask(line, cap):
        state["jvm"].stdin.write(line + "\n")
        state["jvm"].stdin.flush()
        try:
            return state["lines"].get(timeout=cap)
        except queue.Empty:
            # still in the call: this JVM is ended and a fresh one started for the cells after it
            state["jvm"].kill()
            start()
            return None

    head = start()
    out = open(a.out, "w")
    out.write("# MAIN'S DEEPEST ANSWERS, FROZEN: rust/oracles/mir/depth_answers.py over docs/rust-port/sql-fuzz/depth-main.tsv\n")
    for h in head:
        out.write("# " + h + "\n")
    out.write("# shape\tlevels\tlevels of JSON of the args\top\tanswers\targs (the shim's hand-off text of main's tree)\n")
    for (shape, n), dialects in sorted(cells.items()):
        env = dict(os.environ, LITE_ORACLES="", LITE_FUZZ_SHAPE="%s@%d" % (shape, n), LITE_FUZZ_SHAPE_TEXT=a.tmp)
        made = subprocess.run([a.fuzz, "--ignored", "--nocapture"], env=env, capture_output=True, text=True).stdout
        wrote = [l for l in made.splitlines() if "] wrote " in l]
        if not wrote:
            raise RuntimeError("no text for %s@%d: %s" % (shape, n, made[-400:]))
        f = wrote[0].split("] wrote ", 1)[1].split("\t")
        path, key = f[0], f[1]
        op = "dml.renderStatement" if shape in DML else "query.renderStatement"
        hand = path + ".handoff"
        r = ask("load\tx\t%s\t%s" % (path, key), 900)
        os.remove(path)
        if r != "loaded\tx\tok":
            print(shape, n, "LOAD", r, flush=True)
            continue
        r = ask("handoff\tx\t%s" % hand, 900)
        if r is None or not r.startswith("R\tA\t"):
            print(shape, n, "HANDOFF", r, flush=True)
            if r is not None:
                ask("drop\tx", 60)
            continue
        args = open(hand).read()
        os.remove(hand)
        answers = []
        for d in dialects:
            got = ask("answer\tx\t%s\t%s" % (d, op), a.cap)
            if got is None:
                print(shape, n, d, "T", flush=True)
                # the tree went with the JVM: loaded again for the dialects after this one
                r = ask("load\tx\t%s\t%s" % (path, key), 900) if False else None
                break
            f = got.split("\t")
            got = "A " + f[2] if f[1] == "A" else ("SOE" if f[1] == "SOE" else "E " + f[2])
            answers.append("%s=%s" % (d, got))
            print(shape, n, d, got[:100], flush=True)
        else:
            ask("drop\tx", 60)
        if answers:
            note = " capped" if shape in QUADRATIC else ""
            out.write("\t".join([shape, str(n) + note, str(json_levels(args)), op, ";;".join(answers), args]) + "\n")
            out.flush()
    state["jvm"].stdin.write("quit\n")
    state["jvm"].stdin.flush()


if __name__ == "__main__":
    main()
