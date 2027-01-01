"""MAKES A RECORDED DEEPHAVEN ANSWER'S FIXTURE (docs/designs/2026-12-17-deephaven-answer-loader.md): the stream's hex, and
its values as pyarrow reads them (Apache Arrow's C++ reader, a reader other than lite's), for
//engine-client:deephaven_ipc_test. A hand tool, run once on 2026-12-17 with pyarrow 26.0.1; no target builds or runs it.

    python3 -I make-fixtures.py <a lane's log> <the answer's signature, or its beginning> <the fixture's path, no suffix>

The log is a Deephaven lane's output with one line an answer, `REC <signature> ROWS <n> HEX <the stream>`: printed by a
temporary line in engine-client/src/deephaven-ipc.ts (never committed) for the answers that hold runs or dictionaries.
The .json written here is indented; the copies under engine-client/test/deephaven/ hold the same values, one column a
line.
"""
import json, re, sys, math
import pyarrow as pa, pyarrow.compute as pc

def names(t):
    if pa.types.is_string(t): return "Utf8"
    if pa.types.is_float64(t): return "Float64"
    if pa.types.is_int64(t): return "Int64"
    if pa.types.is_boolean(t): return "Bool"
    if pa.types.is_date64(t): return "Date64<MILLISECOND>"
    raise SystemExit(f"a type the script does not name: {t}")

def plain(arr):
    kinds = []
    if pa.types.is_run_end_encoded(arr.type):
        # expanded by hand from the array's own parts (pyarrow's kernel does not decode runs of dictionary entries)
        kinds.append("runs")
        if arr.offset != 0: raise SystemExit("a sliced run-end encoded array")
        ends, held = arr.run_ends.to_pylist(), arr.values
        if pa.types.is_dictionary(held.type):
            kinds.append("dictionary")
            held = held.dictionary_decode()
        take, run = [], 0
        for i in range(len(arr)):
            while ends[run] <= i: run += 1
            take.append(run)
        return held.take(pa.array(take, type=pa.int64())), kinds
    if pa.types.is_dictionary(arr.type):
        kinds.append("dictionary")
        arr = arr.dictionary_decode()
    return arr, kinds

def values(arr):
    t = arr.type
    if pa.types.is_date64(t):
        return arr.cast(pa.int64()).to_pylist()
    if pa.types.is_int64(t):
        return [None if v is None else str(v) for v in arr.to_pylist()]
    out = arr.to_pylist()
    for v in out:
        if isinstance(v, float) and not math.isfinite(v): raise SystemExit("a value JSON does not write")
    return out

def golden(stream):
    table = pa.ipc.open_stream(stream).read_all()
    cols = []
    for name, col in zip(table.column_names, table.columns):
        parts, kinds = [], set()
        for chunk in col.chunks:
            a, k = plain(chunk)
            parts.append(a); kinds.update(k)
        arr = pa.concat_arrays(parts) if parts else pa.array([], type=plain(pa.array([], type=col.type))[0].type)
        cols.append({"name": name, "type": names(arr.type), "encoded": sorted(kinds), "values": values(arr)})
    return {"reader": f"pyarrow {pa.__version__}", "numRows": table.num_rows, "columns": cols}

log, sig, out = sys.argv[1], sys.argv[2], sys.argv[3]
for line in open(log, errors="replace"):
    m = re.search(r"REC (\S.*?) ROWS (\d+) HEX ([0-9a-f]+)", line)
    if m and m.group(1).startswith(sig):
        stream = bytes.fromhex(m.group(3))
        g = golden(stream)
        open(out + ".hex", "w").write(m.group(3) + "\n")
        json.dump(g, open(out + ".json", "w"), indent=1); open(out + ".json", "a").write("\n")
        print(out, len(stream), "bytes", g["numRows"], "rows", [(c["name"], c["type"], c["encoded"]) for c in g["columns"]])
        break
else:
    raise SystemExit("no recorded answer of signature " + sig)
