"""Writes this folder's Parquet files, which the history loads' tests read (com.legend.exec.HistoryLoads).

Run by hand where a case changes, with pyarrow installed: `python3 make.py .` (written with pyarrow 27). The files are
committed: no test runs this.
"""
import datetime
import decimal
import sys

import pyarrow as pa
import pyarrow.parquet as pq

out = sys.argv[1]
utc = datetime.timezone.utc


def write(name, columns):
    pq.write_table(pa.table(columns), f"{out}/{name}.parquet", compression="snappy")


def every(**other):
    columns = {
        # not the dataset's order: a Parquet file's columns go by their names
        "OK": pa.array([True, False, None], pa.bool_()),
        "ID": pa.array(["a", "b", "c"], pa.string()),
        "N": pa.array([9223372036854775807, -9223372036854775808, None], pa.int64()),
        "Free Text": pa.array(['says "hi", twice', "é ünï", None], pa.string()),
        "I": pa.array([-2147483648, 0, None], pa.int32()),
        "S": pa.array([32767, 0, None], pa.int16()),
        "T": pa.array([1, 0, None], pa.uint8()),
        "F": pa.array([1.5, -0.25, None], pa.float32()),
        "D": pa.array([0.1, 1e3, None], pa.float64()),
        "P": pa.array([decimal.Decimal("12.30"), decimal.Decimal("-0.01"), None], pa.decimal128(10, 2)),
        # a whole number is a decimal's value too
        "Q": pa.array([1125, 0, None], pa.int64()),
        # a time that says it is UTC's, and one that says no zone
        "AT": pa.array([datetime.datetime(2026, 12, 22, 9, 0, 0, 123456, utc),
                        datetime.datetime(2026, 12, 22, 14, 0, 0, 0, utc), None], pa.timestamp("us", tz="UTC")),
        "SEEN": pa.array([datetime.datetime(2026, 12, 22, 9, 0, 0, 120000), None, None], pa.timestamp("ms")),
        "DAY": pa.array([datetime.date(2026, 12, 22), datetime.date(2026, 2, 28), None], pa.date32()),
        "DOC": pa.array(['{"px": 1.5, "tags": ["a"]}', "[]", None], pa.string()),
    }
    columns.update(other)
    return {name: column for name, column in columns.items() if column is not None}


write("every", every())
write("missing", every(DAY=None))
# columns the dataset has not, which are not read: a whole number's, and one that holds a structure
write("more", every(EXTRA=pa.array([1, 2, 3], pa.int64())))
write("more-nested", every(EXTRA=pa.array([{"a": 1}, {"a": 2}, None], pa.struct([("a", pa.int64())]))))
# a column under a name that is not its dataset's: one more that is not read, and one the file has not
write("misspelt", every(DAY=None, Day=every()["DAY"]))
# a column more whose name is a dataset's column's in another case, after that column and before it
write("other-case-after", every(id=pa.array(["x", "y", "z"], pa.string())))
write("other-case-before", {"id": pa.array(["x", "y", "z"], pa.string()), **every()})
# a dataset's column's name twice, each of whole numbers: columns of one name are no dictionary's
both = every()
pq.write_table(pa.table(list(both.values()) + [pa.array([1, 2, 3], pa.int64())], names=list(both) + ["N"]),
               f"{out}/twice.parquet", compression="snappy")
# a dataset's column's name twice, the second a structure's
pq.write_table(pa.table(list(both.values()) + [pa.array([{"a": 1}, {"a": 2}, None], pa.struct([("a", pa.int64())]))],
                        names=list(both) + ["N"]), f"{out}/twice-nested.parquet", compression="snappy")
# a column whose name holds a comma and a space, and a column more whose name begins as another's does
write("comma", {"ID": pa.array([1, 2], pa.int64()), "Last, First": pa.array([10, 20], pa.int64()),
                "ID, x": pa.array([80, 90], pa.int64())})
# a column whose name in another case is another column's: one reader names the second of the two n_1
write("renamed", {"ID": pa.array([1, 2], pa.int64()), "N": pa.array([10, 20], pa.int64()),
                  "n": pa.array([80, 90], pa.int64())})
write("another-kind", every(N=pa.array(["1", "2", None], pa.string())))
# bytes the file does not say are a text
write("raw-bytes", every(ID=pa.array([b"a", b"b", b"c"], pa.binary())))
write("too-large", every(I=pa.array([2147483648, 0, None], pa.int64())))
write("too-long", every(ID=pa.array(["a", "b", "c" * 21], pa.string())))
write("no-document", every(DOC=pa.array(["{}", "not a document", None], pa.string())))
# a text column that says its text is JSON
write("json-typed", every(DOC=pa.ExtensionArray.from_storage(pa.json_(pa.string()), every()["DOC"])))
write("nanoseconds", every(SEEN=pa.array([1797930000123456789, None, None], pa.timestamp("ns"))))
write("nanoseconds-utc", every(AT=pa.array([1797930000123456789, 1797948000000000000, None], pa.timestamp("ns", tz="UTC"))))
# the first moment of the year 10000, in microseconds since 1970
write("time-10000", every(SEEN=pa.array([253402300800000000, None, None], pa.int64()).cast(pa.timestamp("us"))))
# the day after 9999-12-31, in days since 1970
write("year-10000", every(DAY=pa.array([2932897, None, None], pa.int32()).cast(pa.date32())))
# a column of no values that its file gives no type: of whole numbers to both databases, so no text's
write("no-type", every(Q=pa.array([None, None, None], pa.null())))
write("no-type-text", every(DOC=pa.array([None, None, None], pa.null())))
# more digits past the point than the dataset's column keeps
write("finer-decimal", every(P=pa.array([decimal.Decimal("12.345"), decimal.Decimal("-0.015"), None],
                                        pa.decimal128(10, 3))))
for day, rows in [("monday", [(1, 10), (2, 10)]), ("tuesday", [(1, 10), (2, 20), (3, 30)])]:
    write(day, {"ID": pa.array([r[0] for r in rows], pa.int64()), "N": pa.array([r[1] for r in rows], pa.int64())})
# a delta's two deliveries, each row with the field that marks it deleted
for name, rows in [("delta-first", [(1, 10, None), (2, 10, None)]), ("delta-next", [(1, None, "Y"), (2, 20, None), (3, 30, None)])]:
    write(name, {"ID": pa.array([r[0] for r in rows], pa.int64()), "N": pa.array([r[1] for r in rows], pa.int64()),
                 "GONE": pa.array([r[2] for r in rows], pa.string())})
# a delta's delivery whose field that marks a row deleted is under another name
write("delta-misspelt", {"ID": pa.array([1], pa.int64()), "N": pa.array([None], pa.int64()),
                         "Gone": pa.array(["Y"], pa.string())})
# a time in each unit a file keeps one in, with its zone and without, at the ends of what each holds or of the years 1 to
# 9999; and a whole number written as a decimal of no digits past the point
last = datetime.datetime(9999, 12, 31, 23, 59, 59, 999999)
first = datetime.datetime(1, 1, 1)
nanos = [9223372036854775000, -9223372036854775000, None]
write("times", {
    "ID": pa.array([1, 2, 3], pa.int64()),
    "N": pa.array([decimal.Decimal("100000000000000000"), decimal.Decimal("-1"), None], pa.decimal128(18, 0)),
    "MS": pa.array([last.replace(microsecond=999000), first, None], pa.timestamp("ms")),
    "US": pa.array([last, first.replace(microsecond=1), None], pa.timestamp("us")),
    "NS": pa.array(nanos, pa.timestamp("ns")),
    "USZ": pa.array([last.replace(tzinfo=utc), first.replace(tzinfo=utc), None], pa.timestamp("us", tz="UTC")),
    "NSZ": pa.array(nanos, pa.timestamp("ns", tz="UTC")),
})
# texts with whitespace at their ends, and one that is nothing else
write("padded", {"ID": pa.array([" ab ", "abc   "], pa.string()), "NAME": pa.array([" x y\t", "  \n "], pa.string()),
                 "N": pa.array([1, 2], pa.int64())})
