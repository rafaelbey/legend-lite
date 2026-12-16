# The serving path's D15 probe (2026-12-13; HOMEWORK.md 24), at the user's "what about arrow?": does a standard Arrow
# reader notice a stream cut short, and does it read past a trailer after the end marker? Run: python ArrowCut.py DIR
# (pyarrow; DIR a directory of its own, where it leaves the streams ArrowCut.mjs reads).
import io, os, sys, pyarrow as pa, pyarrow.ipc as ipc
out = sys.argv[1]
t = pa.table({"n": pa.array(range(30000), pa.int64())})
marks, buf = [], io.BytesIO()
w = ipc.new_stream(buf, t.schema)
for i, b in enumerate(t.to_batches(max_chunksize=10000)):   # three batches
    w.write_batch(b); marks.append((f"after batch {i+1}", len(buf.getvalue())))
w.close(); marks.append(("whole, with the end marker", len(buf.getvalue())))
whole = buf.getvalue()
def read(data):
    try:
        return f"read {ipc.open_stream(pa.BufferReader(data)).read_all().num_rows} rows, no error"
    except Exception as e:
        return f"{type(e).__name__}: {str(e).splitlines()[0][:110]}"
print("pyarrow", pa.__version__, "| whole stream", len(whole), "bytes, last 8:", whole[-8:].hex())
for what, n in marks:
    print(f"cut at {what:28s} ({n:6d} bytes): {read(whole[:n])}")
mid = (marks[0][1] + marks[1][1]) // 2
print(f"cut in the middle of batch 2    ({mid:6d} bytes): {read(whole[:mid])}")
print(f"cut 4 bytes into the end marker ({len(whole)-4:6d} bytes): {read(whole[:-4])}")
trailer = whole + b'{"status":"complete","rows":30000}\n'
print("trailer after the end marker: pyarrow", read(trailer))
for name, data in (("whole", whole), ("cut1", whole[:marks[0][1]]), ("cutmid", whole[:mid]), ("trailer", trailer)):
    open(os.path.join(out, name + ".arrows"), "wb").write(data)
