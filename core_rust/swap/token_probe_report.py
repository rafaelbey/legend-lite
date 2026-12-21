#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""token_probe_report.py DIR: the sum of a token-entry differential run (//core_rust:parser_token_probe; the probe's
class says how to run it, core_rust/src/probe/java/com/legend/parser/SpecParser.java): per entry and first caller
outside the layer, the calls, those where main's Java and Rust answer the same value, raise the same error, or differ;
then the differences by kind. Exit 1 when an ANSWER differs (one side answers and the other raises, or both answer
differently); error-only differences (ERROR-DIFF: both raise) are printed with their count and do not fail."""
import collections
import glob
import os
import sys

d = sys.argv[1]
calls = collections.defaultdict(lambda: [0, 0, 0, 0])
jvms = 0
java_ns = rust_ns = 0
targets = collections.defaultdict(int)
for p in glob.glob(os.path.join(d, "counts-*.tsv")):
    jvms += 1
    n = 0
    target = "?"
    for line in open(p, errors="replace"):
        f = line.rstrip("\n").split("\t")
        if f[0] == "#ns":
            java_ns += int(f[1]); rust_ns += int(f[2])
        elif f[0] == "#target":
            target = f[1]
        elif f[0] == "#cmd" and target in ("?", "null"):
            target = "action: " + f[1].split(" ")[0]
        elif not f[0].startswith("#") and len(f) == 6:
            for i in range(4):
                calls[(f[0], f[1])][i] += int(f[2 + i])
            n += int(f[2])
    targets[target] += n
kinds = collections.Counter()
samples = collections.defaultdict(list)
for p in glob.glob(os.path.join(d, "diffs-*.txt")):
    block = []
    for line in open(p, errors="replace"):
        if not line.startswith("  ") and block:
            kinds[block[0].split("\t")[0]] += 1
            if len(samples[block[0].split("\t")[0]]) < 3: samples[block[0].split("\t")[0]].append("".join(block))
            block = []
        block.append(line)
    if block:
        kinds[block[0].split("\t")[0]] += 1
        if len(samples[block[0].split("\t")[0]]) < 3: samples[block[0].split("\t")[0]].append("".join(block))
total = [sum(v[i] for v in calls.values()) for i in range(4)]
print("JVMs that made a token-entry call: %d; calls %d: same value %d, same error %d, different %d"
      % (jvms, total[0], total[1], total[2], total[3]))
print("time in the entries: main's Java %.1f s, Rust through the hand-off %.1f s" % (java_ns / 1e9, rust_ns / 1e9))
print("by entry and first caller outside the layer (calls, same value, same error, different):")
for (entry, caller), v in sorted(calls.items(), key=lambda kv: -kv[1][0]):
    print("  %9d %9d %7d %5d  %s  %s" % (v[0], v[1], v[2], v[3], entry, caller))
print("by test target or build action (calls):")
for t, n in sorted(targets.items(), key=lambda kv: -kv[1]):
    if n: print("  %9d  %s" % (n, t))
print("differences by kind:", dict(kinds))
for k, ss in samples.items():
    for s in ss:
        print(s[:1500].rstrip())
answer = kinds.get("ANSWER-DIFF", 0) + kinds.get("ANSWER-VS-ERROR", 0)
sys.exit(1 if answer else 0)
