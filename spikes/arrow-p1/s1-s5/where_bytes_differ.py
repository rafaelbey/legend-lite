"""Where two IPC streams of the same answer differ: for each differing byte, its batch, column, buffer and whether
the slot it belongs to is null. Usage: where_bytes_differ.py A.arrows B.arrows

Used to explain why the ADBC route's bytes are not identical from one run to the next (S1)."""
import collections
import sys

import pyarrow as pa
import pyarrow.ipc as ipc


def layout(path):
    """[(start, end, batch, column, buffer kind, the batch's validity bitmap for that column, width)] per buffer."""
    data = open(path, "rb").read()
    whole = pa.py_buffer(data)
    reader = ipc.open_stream(whole)
    schema = reader.schema
    spans = []
    pos = 0
    # walk the encapsulated messages: continuation, metadata length, metadata, body
    import struct
    batch = -1
    while pos < len(data):
        cont, mlen = struct.unpack_from("<iI", data, pos)
        if mlen == 0:
            break
        msg = ipc.read_message(whole.slice(pos))
        body_start = pos + 8 + mlen
        if msg.type == "record batch":
            batch += 1
            rb = ipc.read_record_batch(msg, schema)
            kinds = {"ID": ["validity", "values"], "NAME": ["validity", "offsets", "data"],
                     "AMOUNT": ["validity", "values"], "TS": ["validity", "values"], "BUCKET": ["validity", "values"]}
            widths = {"ID": 8, "AMOUNT": 16, "TS": 8, "BUCKET": 4}
            offset = body_start
            for c, f in enumerate(schema):
                arr = rb.column(c)
                for k, b in zip(kinds[f.name], arr.buffers()):
                    size = 0 if b is None else b.size
                    spans.append((offset, offset + size, batch, f.name, k, arr, widths.get(f.name)))
                    offset += (size + 7) & ~7
        pos = body_start + msg.body.size
    return data, spans


def main():
    a, spans = layout(sys.argv[1])
    b = open(sys.argv[2], "rb").read()
    if len(a) != len(b):
        print(f"lengths differ: {len(a)} vs {len(b)}")
    counts = collections.Counter()
    null_slot = collections.Counter()
    j = 0
    diffs = [i for i in range(min(len(a), len(b))) if a[i] != b[i]] if len(a) < 50_000_000 else None
    if diffs is None:
        # fast path: compare in chunks
        diffs = []
        step = 1 << 20
        for start in range(0, min(len(a), len(b)), step):
            if a[start:start + step] != b[start:start + step]:
                diffs.extend(i for i in range(start, min(start + step, len(a), len(b))) if a[i] != b[i])
    spans.sort()
    for i in diffs:
        while j < len(spans) and spans[j][1] <= i:
            j += 1
        if j >= len(spans) or not (spans[j][0] <= i < spans[j][1]):
            counts["outside any buffer (metadata or padding)"] += 1
            continue
        start, end, batch, col, kind, arr, width = spans[j]
        counts[f"{col}.{kind}"] += 1
        if kind == "values" and width:
            row = (i - start) // width
            null_slot["null slot" if not arr[row].is_valid else "VALID slot"] += 1
        elif kind == "validity":
            bit_byte = i - start
            null_slot["validity byte " + ("past the length" if bit_byte * 8 >= len(arr) else "within the length")] += 1
    print(f"{len(diffs)} differing bytes")
    for k, v in counts.most_common():
        print(f"  {k}: {v}")
    for k, v in null_slot.most_common():
        print(f"  {k}: {v}")


if __name__ == "__main__":
    main()
