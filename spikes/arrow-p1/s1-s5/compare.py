"""S1's value check: pyarrow reads the ADBC route's IPC stream; its values must equal the JDBC route's, cell for cell.

Usage: compare.py STREAM.arrows DUMP_DIR

DUMP_DIR is S1's `dump` mode output: the JDBC route's values, read with JDBC getters (getLong, getString,
getBigDecimal, getObject(LocalDateTime), getInt + wasNull) and written as raw little-endian column buffers, so the
comparison never goes through Arrow on the JDBC side's reading. Modelled on the repository's oracle
(core/src/test/python/arrow_matches_rows.py, `same()`), which is not used as is: it reads JsonRowsWriter's rows.json in
Pure's spelling, wants a `legend.type` in each field's metadata, and reads a timestamp's integer as nanoseconds
(D55's timestamp[ns]); DuckDB's TIMESTAMP arrives as timestamp[us] with no metadata.

How each column is compared:
- ID     int64 against JDBC getLong.
- NAME   utf8 against JDBC getString's UTF-8 bytes.
- AMOUNT the Arrow decimal's 128-bit unscaled integer and its type's scale against BigDecimal.unscaledValue() with
         BigDecimal.scale() asserted 2 on every row (an exact comparison of the number, not of a spelling); also, on a
         sample, decimal.Decimal(Arrow value) == decimal.Decimal(BigDecimal.toPlainString()).
- TS     the Arrow timestamp's int64 (unit asserted microseconds, no time zone) against LocalDateTime's epoch
         microseconds computed in UTC arithmetic (toEpochSecond(UTC) * 1e6 + nano / 1000, sub-microsecond asserted 0);
         also, on a sample, the Arrow value's ISO text against LocalDateTime.toString().
- BUCKET int32 with nulls: the null masks equal, and the values where valid (Arrow's equality ignores a null slot's
         bytes) against getInt with wasNull.
Exits 1 on any difference.
"""
import datetime
import decimal
import pathlib
import sys

import pyarrow as pa
import pyarrow.compute as pc
import pyarrow.ipc as ipc


def main():
    stream_path, dump = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
    meta = dict(line.split("=", 1) for line in (dump / "meta.txt").read_text().split())
    n = int(meta["rows"])
    with pa.memory_map(str(stream_path)) as source:
        reader = ipc.open_stream(source)
        table = reader.read_all()
    print(f"stream: {table.num_rows} rows, {len(table.columns)} columns, {table.column(0).num_chunks} batches")
    print("schema:", ", ".join(f"{f.name} {f.type} nullable={f.nullable}" for f in table.schema))
    diffs = 0

    def check(name, ok, detail=""):
        nonlocal diffs
        print(f"  {name}: {'equal' if ok else 'DIFFERENT'} {detail}")
        if not ok:
            diffs += 1

    check("rows", table.num_rows == n, f"({table.num_rows} vs {n})")

    def buf(name):
        return pa.py_buffer((dump / name).read_bytes())

    def col(name):
        return table.column(name).combine_chunks()

    ids = pa.Array.from_buffers(pa.int64(), n, [None, buf("ID.i64")])
    check("ID", col("ID").equals(ids))

    names = pa.Array.from_buffers(pa.string(), n, [None, buf("NAME.offsets"), buf("NAME.data")])
    check("NAME", col("NAME").equals(names))

    amount = col("AMOUNT")
    t = amount.type
    check("AMOUNT type", pa.types.is_decimal(t) and t.scale == 2, f"({t})")
    jdbc_amount = pa.Array.from_buffers(pa.decimal128(t.precision, t.scale), n, [None, buf("AMOUNT.i128")])
    if t.bit_width != 128:
        amount = amount.cast(pa.decimal128(t.precision, t.scale))
    check("AMOUNT (128-bit unscaled values at scale 2)", amount.equals(jdbc_amount))

    ts = col("TS")
    check("TS type", pa.types.is_timestamp(ts.type) and ts.type.unit == "us" and ts.type.tz is None, f"({ts.type})")
    jdbc_ts = pa.Array.from_buffers(pa.int64(), n, [None, buf("TS.us")])
    check("TS (epoch microseconds)", ts.cast(pa.int64()).equals(jdbc_ts))

    bucket = col("BUCKET")
    jdbc_bucket = pa.Array.from_buffers(pa.int32(), n, [buf("BUCKET.validity"), buf("BUCKET.i32")])
    check("BUCKET null mask", pc.is_null(bucket).equals(pc.is_null(jdbc_bucket)),
          f"(Arrow {bucket.null_count} nulls, JDBC {meta['null_buckets']})")
    check("BUCKET values where valid", bucket.equals(jdbc_bucket))

    # the sample, by Python values, against the JDBC route's own texts (BigDecimal.toPlainString, LocalDateTime)
    sample_diffs = 0
    rows = 0
    for line in (dump / "sample.tsv").read_text(encoding="utf-8").splitlines():
        i, id_, name, amount_text, when_text, bucket_text = line.split("\t")
        i = int(i)
        row = table.slice(i, 1).to_pylist()[0]
        want_when = datetime.datetime.fromisoformat(when_text)
        ok = (row["ID"] == int(id_) and row["NAME"] == name
              and row["AMOUNT"] == decimal.Decimal(amount_text)
              and row["TS"] == want_when
              and (row["BUCKET"] is None if bucket_text == "NULL" else row["BUCKET"] == int(bucket_text)))
        rows += 1
        if not ok:
            sample_diffs += 1
            if sample_diffs <= 5:
                print(f"  sample row {i}: Arrow {row}, JDBC {line}")
    check("sample by Python values", sample_diffs == 0, f"({rows} rows)")
    print(f"{diffs} differences")
    sys.exit(1 if diffs else 0)


if __name__ == "__main__":
    main()
