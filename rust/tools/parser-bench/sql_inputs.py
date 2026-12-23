#!/usr/bin/env python3
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""The SQL generation benchmark's input sets (docs/rust-port/SQL_BENCH.md): chosen from the MIR oracles, written down.

  sql_inputs.py select ORACLE_DIR DELIBERATE.tsv EXCLUDED.tsv IDS.tsv   choose the sets, write the ids file (committed)
  sql_inputs.py prepare ORACLE_DIR IDS.tsv OUTDIR                       write OUTDIR/<class>.<Dialect>.bin
  sql_inputs.py describe IDS.tsv                                        the sets per dialect, as SQL_BENCH.md's table

The choice is a pure function of the oracle files (rust/oracles/mir/*.jsonl.zst but crashes.jsonl.zst, in name order),
the deliberate list and the excluded list. A STATEMENT is a distinct (dialect, op, MirJson text) of the product's
configuration (`config` null) that Java ANSWERED (`{"ok": ...}`: no refusal), that the deliberate list does not name
(register S1113) and that the excluded list does not name (a statement the Rust side does not answer with Java's text:
`bench.py sql verify` finds them). Its size is its MirJson text's UTF-8 bytes; its name is the first 16 hex digits of
the SHA-256 of that text, with the oracle file and line that hold it first.

Per dialect (all twelve) and per gated op (query.renderStatement, query.render), from that op's own statements:
  small    at most 1,024 bytes: 100, evenly spaced in sha order
  medium   1,500 to 4,000 bytes: 100, evenly spaced in sha order
  large    the 20 largest of at most 1,048,576 bytes (ties by sha). A statement over 1 MiB is in no set (`select`
           prints how many each dialect and op has): twenty trees of 4 to 10 MB each make a process's peak memory the
           inputs' own and a pass seconds long
small and medium take the statements main's SUITE gave first (an oracle file named suite-* or *-dump: a dump of what
main's own tests rendered) and fill from the ARMS files (*-arms: constructed inputs, one renderer arm each) only where
the suite's are fewer than 100; `describe` says what each class holds.
  setup    per dialect and per op of ddl.render, dml.render, dml.renderStatement: up to 60 statements of at most
           65,536 bytes, evenly spaced in sha order (reported, never gating)

A .bin file: per item a header line `op<TAB>sha16<TAB>mir bytes<TAB>answer bytes`, the MirJson text, a line feed, Java's
frozen answer text (the SQL: a statement's `sql`, or the rendered string), a line feed.
"""

import glob
import hashlib
import json
import os
import subprocess
import sys

DIALECTS = ("DuckDb", "H2", "Postgres", "SQLite", "Snowflake", "ClickHouse", "BigQuery", "Databricks", "MariaDb",
            "MySql", "Trino", "MongoDb")
GATED_OPS = ("query.renderStatement", "query.render")
SETUP_OPS = ("ddl.render", "dml.render", "dml.renderStatement")
COUNTS = {"small": 100, "medium": 100, "large": 20, "setup": 60}
SMALL_MAX, MEDIUM = 1024, (1500, 4000)
SETUP_MAX = 65536
LARGE_MAX = 1 << 20


def oracle_files(directory):
    return [p for p in sorted(glob.glob(os.path.join(directory, "*.jsonl.zst")))
            if os.path.basename(p) != "crashes.jsonl.zst"]


def lines(path):
    """(line number from 1, the line's bytes) of an oracle file."""
    p = subprocess.Popen(["zstd", "-dc", "--long=27", path], stdout=subprocess.PIPE)
    for n, line in enumerate(p.stdout, 1):
        yield n, line.rstrip(b"\n")
    if p.wait() != 0:
        sys.exit(f"zstd failed on {path}")


def fields(line):
    """(dialect, op, config, mir, answer) of an oracle line, each the bytes Java wrote; None when it is no dialect's."""
    if not line.startswith(b'{"dialect":"'):
        return None
    dialect = line[12:line.index(b'"', 12)].decode()
    i = line.find(b',"op":"')
    op = line[i + 7:line.find(b'","kind":', i)].decode()
    c, f = line.find(b',"config":'), line.find(b',"fresh":')
    config = line[c + 10:f] if 0 <= c < i else b"null"
    m, a = line.find(b',"mir":'), line.rfind(b',"answer":')
    return dialect, op, config, line[m + 7:a], line[a + 10:-1]


def fnv(data):
    h = 0xcbf29ce484222325
    for b in data:
        h = ((h ^ b) * 0x100000001b3) & 0xFFFFFFFFFFFFFFFF
    return h


def is_suite(name):
    return name.startswith("suite-") or name.endswith("-dump.jsonl.zst")


def evenly(items, n):
    if len(items) <= n:
        return list(items)
    return [items[(i * len(items)) // n] for i in range(n)]


def select(directory, deliberate, excluded, out):
    listed = set()
    with open(deliberate, encoding="utf-8") as f:
        for line in f:
            if line.strip() and not line.startswith("#"):
                d, op, config, mir = line.split("\t")[:4]
                listed.add((d, op, int(mir, 16)))
    left_out = set()
    if os.path.isfile(excluded):
        with open(excluded, encoding="utf-8") as f:
            for line in f:
                if line.strip() and not line.startswith("#"):
                    left_out.add(tuple(line.rstrip("\n").split("\t")[:3]))
    # (dialect, op) -> sha16 -> [bytes, suite?, first file, first line]
    pools = {}
    for path in oracle_files(directory):
        name = os.path.basename(path)
        for n, line in lines(path):
            got = fields(line)
            if got is None:
                continue
            dialect, op, config, mir, answer = got
            if dialect not in DIALECTS or op not in GATED_OPS + SETUP_OPS or config != b"null" \
                    or not answer.startswith(b'{"ok"'):
                continue
            sha = hashlib.sha256(mir).hexdigest()[:16]
            if (dialect, op, sha) in left_out:
                continue
            entry = pools.setdefault((dialect, op), {}).setdefault(sha, [len(mir), False, name, n])
            assert entry[0] == len(mir), "two statements of one name"
            entry[1] = entry[1] or is_suite(name)
    wanted_fnv = {}

    def keep(dialect, op, chosen):
        """`chosen` when none of it is on the deliberate list; else None, the listed ones removed from the pool."""
        if not any(d == dialect and o == op for d, o, _ in listed):
            return chosen
        need = {(e[2], e[3]) for _, e in chosen} - set(wanted_fnv)
        by_file = {}
        for name, n in need:
            by_file.setdefault(name, set()).add(n)
        for name, ns in by_file.items():
            for n, line in lines(os.path.join(directory, name)):
                if n in ns:
                    wanted_fnv[(name, n)] = fnv(fields(line)[3])
        bad = [sha for sha, e in chosen if (dialect, op, wanted_fnv[(e[2], e[3])]) in listed]
        for sha in bad:
            print(f"left out, on the deliberate list: {dialect} {op} {sha}")
            del pools[(dialect, op)][sha]
        return None if bad else chosen

    rows = []
    for dialect in DIALECTS:
        for op in GATED_OPS + SETUP_OPS:
            classes = ("small", "medium", "large") if op in GATED_OPS else ("setup",)
            for c in classes:
                while True:
                    pool = sorted(pools.get((dialect, op), {}).items())
                    if c == "large":
                        over = sum(1 for p in pool if p[1][0] > LARGE_MAX)
                        chosen = sorted(sorted((p for p in pool if p[1][0] <= LARGE_MAX),
                                               key=lambda p: (-p[1][0], p[0]))[:COUNTS[c]])
                    elif c == "setup":
                        chosen = evenly([p for p in pool if p[1][0] <= SETUP_MAX], COUNTS[c])
                    else:
                        fits = [p for p in pool if (p[1][0] <= SMALL_MAX if c == "small"
                                                    else MEDIUM[0] <= p[1][0] <= MEDIUM[1])]
                        suite = [p for p in fits if p[1][1]]
                        if len(suite) >= COUNTS[c]:
                            chosen = evenly(suite, COUNTS[c])
                        else:
                            chosen = sorted(suite + evenly([p for p in fits if not p[1][1]], COUNTS[c] - len(suite)))
                    chosen = keep(dialect, op, chosen)
                    if chosen is not None:
                        break
                if c == "large" and over:
                    print(f"over 1 MiB, in no set: {dialect} {op}: {over} statements")
                if op in GATED_OPS and len(chosen) < COUNTS[c]:
                    sys.exit(f"{dialect} {op} {c}: only {len(chosen)} statements")
                for sha, (size, suite, name, n) in chosen:
                    rows.append((c, op, dialect, sha, str(size), "suite" if suite else "arms", name, str(n)))
    with open(out, "w", encoding="utf-8") as f:
        f.write("# The SQL generation benchmark's inputs (rust/tools/parser-bench/sql_inputs.py select): class, op,\n"
                "# dialect, the first 16 hex digits of the SHA-256 of the statement's MirJson text, its UTF-8 bytes,\n"
                "# whether main's suite gave it (suite) or only a constructed arm (arms), and the oracle file of\n"
                "# rust/oracles/mir and line that hold it first.\n")
        for r in rows:
            f.write("\t".join(r) + "\n")
    print(f"{len(rows)} rows")


def read_ids(ids):
    rows = []
    with open(ids, encoding="utf-8") as f:
        for line in f:
            if not line.startswith("#"):
                rows.append(line.rstrip("\n").split("\t"))
    return rows


def prepare(directory, ids, outdir):
    want = {}
    for c, op, dialect, sha, size, _, name, n in read_ids(ids):
        want.setdefault(name, {}).setdefault(int(n), []).append((c, op, dialect, sha, int(size)))
    items = {}
    for name, by_line in sorted(want.items()):
        for n, line in lines(os.path.join(directory, name)):
            for c, op, dialect, sha, size in by_line.get(n, ()):
                _, _, _, mir, answer = fields(line)
                assert hashlib.sha256(mir).hexdigest()[:16] == sha and len(mir) == size, (name, n, sha)
                ok = json.loads(answer)["ok"]
                text = (ok["sql"] if isinstance(ok, dict) else ok).encode("utf-8")
                items.setdefault((c, dialect), []).append(
                    (op, sha, f"{op}\t{sha}\t{size}\t{len(text)}\n".encode() + mir + b"\n" + text + b"\n"))
    assert sum(len(v) for v in items.values()) == sum(len(x) for by in want.values() for x in by.values())
    digest = hashlib.sha256()
    for (c, dialect), of in sorted(items.items()):
        data = b"".join(item for _, _, item in sorted(of))
        with open(os.path.join(outdir, f"{c}.{dialect}.bin"), "wb") as f:
            f.write(data)
        digest.update(f"{c}.{dialect}.bin {hashlib.sha256(data).hexdigest()}\n".encode())
    print(f"{len(items)} input files, {sum(len(v) for v in items.values())} items; sha256 of their names and "
          f"digests {digest.hexdigest()}")


def describe(ids):
    by = {}
    for c, op, dialect, sha, size, origin, name, n in read_ids(ids):
        e = by.setdefault((dialect, op, c), [[], 0])
        e[0].append(int(size))
        e[1] += origin == "suite"
    print("| dialect | op | class | statements | from the suite | MirJson bytes | smallest, largest |")
    print("|---|---|---|---:|---:|---:|---|")
    for dialect in DIALECTS:
        for op in GATED_OPS + SETUP_OPS:
            for c in ("small", "medium", "large", "setup"):
                if (dialect, op, c) in by:
                    sizes, suite = by[(dialect, op, c)]
                    print(f"| {dialect} | {op} | {c} | {len(sizes)} | {suite} | {sum(sizes):,} | "
                          f"{min(sizes):,}, {max(sizes):,} |")


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "select":
        select(*sys.argv[2:6])
    elif len(sys.argv) > 1 and sys.argv[1] == "prepare":
        prepare(*sys.argv[2:5])
    elif len(sys.argv) > 1 and sys.argv[1] == "describe":
        describe(sys.argv[2])
    else:
        sys.exit(__doc__)
