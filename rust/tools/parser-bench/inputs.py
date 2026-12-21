#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""The parser benchmark's input sets (docs/rust-port/PARSER_BENCH.md): chosen from the front oracle, written down.

  inputs.py select QUESTIONS.zst ANSWERS.zst DELIBERATE.tsv IDS.tsv   choose the sets, write the ids file (committed)
  inputs.py prepare QUESTIONS.zst IDS.tsv OUTDIR                       write OUTDIR/<class>.bin for the two harnesses

The choice is a pure function of the three oracle files: texts are ordered by their sha and taken evenly spaced.
  small    one-line texts (no line break, at most 256 UTF-8 bytes) with a spec or lambda ask; doors spec, lambda
  medium   model texts of 2,000 to 8,000 UTF-8 bytes; door pmcd
  large    the 40 largest model texts; door pmcd
  refusal  texts every ask of which is refused by Java (kind E), none of them a listed deliberate difference
For small, medium and large every ask of the text (all doors, all dialects) is answered (kind A) in the frozen
answers, the text holds no overlay section of the test-only toy grammar, and none of its asks is a listed difference.

A .bin file: per item a header line `door<TAB>dialect<TAB>sha<TAB>bytes` and then that many UTF-8 bytes and a line feed.
"""

import hashlib
import json
import subprocess
import sys

COUNTS = {"small": 400, "medium": 200, "large": 40, "refusal": 200}
DOORS = {"small": ("spec", "lambda"), "medium": ("pmcd",), "large": ("pmcd",), "refusal": ("spec", "lambda", "block", "pmcd")}


def zcat(path):
    return subprocess.run(["zstd", "-dc", path], check=True, capture_output=True).stdout.decode("utf-8")


def evenly(items, n):
    if len(items) <= n:
        return items
    return [items[(i * len(items)) // n] for i in range(n)]


def select(questions, answers, deliberate, out):
    kinds = [line.split("\t") for line in zcat(answers).splitlines()]
    listed = set()
    with open(deliberate, encoding="utf-8") as f:
        for line in f:
            if line.strip() and not line.startswith("#"):
                listed.add(line.split("\t")[2])
    at = 0
    pools = {c: [] for c in COUNTS}
    for line in zcat(questions).splitlines():
        q = json.loads(line)
        asks = []
        for door, dialect in q["asks"]:
            k = kinds[at]
            at += 1
            assert k[0] == door and k[1] == dialect, (k, door, dialect)
            asks.append((door, dialect, k[3]))
        text, sha = q["text"], q["sha"]
        size = len(text.encode("utf-8"))
        if sha in listed:
            continue
        doors = {a[0] for a in asks}
        if all(a[2] == "E" for a in asks):
            pools["refusal"].append((sha, size, asks))
            continue
        if not all(a[2] == "A" for a in asks) or "Toy" in text:
            continue
        if doors & {"spec", "lambda"} and "\n" not in text and "\r" not in text and size <= 256:
            pools["small"].append((sha, size, asks))
        if "pmcd" in doors:
            if 2000 <= size <= 8000:
                pools["medium"].append((sha, size, asks))
            pools["large"].append((sha, size, asks))
    assert at == len(kinds)
    rows = []
    for c in ("small", "medium", "large", "refusal"):
        pool = sorted(pools[c])
        if c == "large":
            chosen = sorted(sorted(pool, key=lambda p: (-p[1], p[0]))[: COUNTS[c]])
        else:
            chosen = evenly(pool, COUNTS[c])
        for sha, size, asks in chosen:
            for door, dialect, kind in asks:
                if door in DOORS[c]:
                    rows.append((c, door, dialect, sha, str(size), kind))
        sizes = [p[1] for p in chosen]
        print(f"{c}: {len(chosen)} texts of a pool of {len(pool)}, {sum(sizes)} bytes, min {min(sizes)} max {max(sizes)}")
    with open(out, "w", encoding="utf-8") as f:
        f.write("# The parser benchmark's inputs (rust/tools/parser-bench/inputs.py select): class, door, dialect,\n")
        f.write("# the text's sha in rust/oracles/front/questions.jsonl.zst, its UTF-8 bytes, Java's frozen kind.\n")
        for r in rows:
            f.write("\t".join(r) + "\n")
    print(f"{len(rows)} rows")


def prepare(questions, ids, outdir):
    want = {}
    with open(ids, encoding="utf-8") as f:
        for line in f:
            if not line.startswith("#"):
                c, door, dialect, sha, size, _ = line.rstrip("\n").split("\t")
                want.setdefault(sha, []).append((c, door, dialect, int(size)))
    files = {c: open(f"{outdir}/{c}.bin", "wb") for c in COUNTS}
    found = 0
    for line in zcat(questions).splitlines():
        q = json.loads(line)
        for c, door, dialect, size in want.get(q["sha"], ()):
            data = q["text"].encode("utf-8")
            assert len(data) == size, (q["sha"], len(data), size)
            files[c].write(f"{door}\t{dialect}\t{q['sha']}\t{size}\n".encode() + data + b"\n")
            found += 1
    for f in files.values():
        f.close()
    assert found == sum(len(v) for v in want.values()), "an id of the ids file is not in the questions"
    for c in COUNTS:
        with open(f"{outdir}/{c}.bin", "rb") as f:
            print(f"{c}.bin sha256 {hashlib.sha256(f.read()).hexdigest()}")


if __name__ == "__main__":
    if sys.argv[1] == "select":
        select(*sys.argv[2:6])
    elif sys.argv[1] == "prepare":
        prepare(*sys.argv[2:5])
    else:
        sys.exit(__doc__)
