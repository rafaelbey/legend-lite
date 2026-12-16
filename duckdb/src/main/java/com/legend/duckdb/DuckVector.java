package com.legend.duckdb;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_INT_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_LONG_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_SHORT_UNALIGNED;

import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;

/**
 * One column of a chunk, read in place ({@code duckdb_vector}): whether a row is null (its validity mask), a row's value
 * at the width its type stores it ({@link #getLong}, {@link #getInt} ...), a text's bytes ({@code duckdb_string_t}), a
 * 128-bit integer's halves, a list's entry (offset and length into its child), and a struct's, a list's or an array's
 * child vectors. Valid while its chunk is: nothing is copied until a value is read. Its type is the column's, which
 * the reader knows ({@link DuckResult#columns}): the vector itself names none.
 */
public final class DuckVector {

    private final MemorySegment vector;
    private final MemorySegment data;
    private final MemorySegment validity;

    DuckVector(MemorySegment vector) {
        this.vector = vector;
        Duck d = Duck.api();
        try {
            this.data = ((MemorySegment) d.vectorData.invokeExact(vector)).reinterpret(Long.MAX_VALUE);
            MemorySegment mask = (MemorySegment) d.vectorValidity.invokeExact(vector);
            this.validity = mask.equals(MemorySegment.NULL) ? MemorySegment.NULL : mask.reinterpret(Long.MAX_VALUE);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** Whether row {@code row} holds a value (not SQL's null). */
    public boolean valid(int row) {
        if (validity.equals(MemorySegment.NULL)) {
            return true;
        }
        long word = validity.getAtIndex(JAVA_LONG_UNALIGNED, row >>> 6);
        return (word & (1L << (row & 63))) != 0;
    }

    public boolean getBoolean(int row) {
        return data.get(JAVA_BYTE, row) != 0;
    }

    public byte getByte(int row) {
        return data.get(JAVA_BYTE, row);
    }

    public short getShort(int row) {
        return data.get(JAVA_SHORT_UNALIGNED, 2L * row);
    }

    public int getInt(int row) {
        return data.get(JAVA_INT_UNALIGNED, 4L * row);
    }

    public long getLong(int row) {
        return data.get(JAVA_LONG_UNALIGNED, 8L * row);
    }

    public float getFloat(int row) {
        return data.get(JAVA_FLOAT_UNALIGNED, 4L * row);
    }

    public double getDouble(int row) {
        return data.get(JAVA_DOUBLE_UNALIGNED, 8L * row);
    }

    /** A 128-bit value's low 64 bits ({@code duckdb_hugeint.lower}, unsigned). */
    public long getLower(int row) {
        return data.get(JAVA_LONG_UNALIGNED, 16L * row);
    }

    /** A 128-bit value's high 64 bits ({@code duckdb_hugeint.upper}). */
    public long getUpper(int row) {
        return data.get(JAVA_LONG_UNALIGNED, 16L * row + 8);
    }

    /** An interval's months, days and microseconds ({@code duckdb_interval}: int32, int32, int64). */
    public int intervalMonths(int row) {
        return data.get(JAVA_INT_UNALIGNED, 16L * row);
    }

    public int intervalDays(int row) {
        return data.get(JAVA_INT_UNALIGNED, 16L * row + 4);
    }

    public long intervalMicros(int row) {
        return data.get(JAVA_LONG_UNALIGNED, 16L * row + 8);
    }

    /** An INTERVAL as DuckDB writes it ({@code duckdb_get_varchar} of the value: the text its JDBC driver handed). */
    public String intervalText(int row) {
        Duck d = Duck.api();
        try (java.lang.foreign.Arena a = java.lang.foreign.Arena.ofConfined()) {
            MemorySegment in = a.allocate(Duck.INTERVAL);
            in.set(java.lang.foreign.ValueLayout.JAVA_INT, 0, intervalMonths(row));
            in.set(java.lang.foreign.ValueLayout.JAVA_INT, 4, intervalDays(row));
            in.set(java.lang.foreign.ValueLayout.JAVA_LONG, 8, intervalMicros(row));
            MemorySegment value = (MemorySegment) d.createInterval.invokeExact(in);
            try {
                return d.owned((MemorySegment) d.getVarchar.invokeExact(value));
            } finally {
                MemorySegment p = a.allocate(ADDRESS);
                p.set(ADDRESS, 0, value);
                d.destroyValue.invokeExact(p);
            }
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A UUID: a 128-bit integer whose top bit DuckDB flips so they sort as text does (as its JDBC driver read it). */
    public java.util.UUID getUuid(int row) {
        return new java.util.UUID(getUpper(row) ^ Long.MIN_VALUE, getLower(row));
    }

    /** A text's (or a blob's) bytes: a {@code duckdb_string_t}, at most 12 bytes inlined, else a pointer to them. */
    public byte[] getBytes(int row) {
        long at = 16L * row;
        int length = data.get(JAVA_INT_UNALIGNED, at);
        byte[] out = new byte[length];
        if (length <= 12) {
            MemorySegment.copy(data, JAVA_BYTE, at + 4, out, 0, length);
        } else {
            MemorySegment pointer = data.get(ADDRESS.withByteAlignment(1), at + 8).reinterpret(length);
            MemorySegment.copy(pointer, JAVA_BYTE, 0, out, 0, length);
        }
        return out;
    }

    /** A text, decoded as UTF-8. */
    public String getString(int row) {
        return new String(getBytes(row), StandardCharsets.UTF_8);
    }

    // ---- a column's rows read whole (the serving path's phase 6, 2026-12-15): rows [from, from + n) copied to
    // the caller's bytes, little-endian, in the layouts Arrow gives a column (a validity bitmap whose set bit is a
    // value, eight bytes an integer, a bit a boolean, a text column's ends and bytes). A null row's bytes are
    // written as zero, never as whatever the chunk holds under it.

    private static final java.lang.foreign.ValueLayout.OfLong LE_LONG =
            JAVA_LONG_UNALIGNED.withOrder(java.nio.ByteOrder.LITTLE_ENDIAN);
    private static final java.lang.foreign.ValueLayout.OfInt LE_INT =
            JAVA_INT_UNALIGNED.withOrder(java.nio.ByteOrder.LITTLE_ENDIAN);
    private static final boolean LITTLE_ENDIAN = java.nio.ByteOrder.nativeOrder() == java.nio.ByteOrder.LITTLE_ENDIAN;
    /** All of memory from address 0: a text's bytes are read through it at the address its cell holds. */
    private static final MemorySegment MEMORY = MemorySegment.NULL.reinterpret(Long.MAX_VALUE);

    /** How many of rows {@code [from, from + n)} are null. */
    public int nulls(int from, int n) {
        if (validity.equals(MemorySegment.NULL)) {
            return 0;
        }
        int nulls = 0;
        int row = from;
        int end = from + n;
        while (row < end) {
            long word = validity.getAtIndex(JAVA_LONG_UNALIGNED, row >>> 6);
            int bit = row & 63;
            int take = Math.min(64 - bit, end - row);
            long mask = take == 64 ? -1L : ((1L << take) - 1) << bit;
            nulls += take - Long.bitCount(word & mask);
            row += take;
        }
        return nulls;
    }

    /** Rows {@code [from, from + n)}'s validity as bits {@code [0, n)} of {@code out} (a set bit: a value), which
     *  the caller hands with every bit set: only a null row's bit is cleared. */
    public void validity(int from, int n, byte[] out) {
        if (validity.equals(MemorySegment.NULL)) {
            return;
        }
        if (LITTLE_ENDIAN && (from & 7) == 0) {
            // the mask's 64-bit words, low byte first, are the bitmap's bytes
            int whole = n >>> 3;
            MemorySegment.copy(validity, JAVA_BYTE, from >>> 3, out, 0, whole);
            int rest = n & 7;
            if (rest != 0) {
                int last = validity.get(JAVA_BYTE, (from >>> 3) + whole);
                out[whole] = (byte) (last | 0xFF << rest);
            }
            return;
        }
        for (int i = 0; i < n; i++) {
            if (!valid(from + i)) {
                out[i >>> 3] &= (byte) ~(1 << (i & 7));
            }
        }
    }

    /** Rows {@code [from, from + n)} of a column stored {@code width} bytes a row, copied as they are stored (a
     *  BIGINT, a DOUBLE or a timestamp at 8; a 128-bit integer at 16, its low half first). */
    public void fixed(int width, int from, int n, byte[] out) {
        MemorySegment.copy(data, JAVA_BYTE, (long) width * from, out, 0, width * n);
        if (nulls(from, n) != 0) {
            for (int i = 0; i < n; i++) {
                if (!valid(from + i)) {
                    java.util.Arrays.fill(out, i * width, (i + 1) * width, (byte) 0);
                }
            }
        }
    }

    /** Rows {@code [from, from + n)} of an integer column stored {@code width} bytes a row (1, 2 or 4), each as
     *  eight bytes: sign-extended where {@code signed}, else the unsigned value. */
    public void widened(int width, boolean signed, int from, int n, byte[] out) {
        MemorySegment to = MemorySegment.ofArray(out);
        boolean nulls = nulls(from, n) != 0;
        for (int i = 0; i < n; i++) {
            int row = from + i;
            long v;
            if (nulls && !valid(row)) {
                v = 0;
            } else {
                v = switch (width) {
                    case 1 -> signed ? data.get(JAVA_BYTE, row) : data.get(JAVA_BYTE, row) & 0xFFL;
                    case 2 -> signed ? data.get(JAVA_SHORT_UNALIGNED, 2L * row)
                            : data.get(JAVA_SHORT_UNALIGNED, 2L * row) & 0xFFFFL;
                    case 4 -> signed ? data.get(JAVA_INT_UNALIGNED, 4L * row)
                            : data.get(JAVA_INT_UNALIGNED, 4L * row) & 0xFFFF_FFFFL;
                    default -> throw new IllegalArgumentException("an integer of " + width + " bytes is not widened");
                };
            }
            to.set(LE_LONG, (long) i << 3, v);
        }
    }

    /** Rows {@code [from, from + n)} of a signed integer column stored {@code width} bytes a row (2, 4 or 8), each
     *  as sixteen bytes, sign-extended: a DECIMAL's unscaled value as a 128-bit integer. */
    public void widened128(int width, int from, int n, byte[] out) {
        MemorySegment to = MemorySegment.ofArray(out);
        boolean nulls = nulls(from, n) != 0;
        for (int i = 0; i < n; i++) {
            int row = from + i;
            long v;
            if (nulls && !valid(row)) {
                v = 0;
            } else {
                v = switch (width) {
                    case 2 -> data.get(JAVA_SHORT_UNALIGNED, 2L * row);
                    case 4 -> data.get(JAVA_INT_UNALIGNED, 4L * row);
                    case 8 -> data.get(JAVA_LONG_UNALIGNED, 8L * row);
                    default -> throw new IllegalArgumentException("an integer of " + width + " bytes is not widened");
                };
            }
            to.set(LE_LONG, (long) i << 4, v);
            to.set(LE_LONG, ((long) i << 4) + 8, v >> 63);
        }
    }

    /** Rows {@code [from, from + n)} of a BOOLEAN column as bits {@code [0, n)} of {@code out}, which the caller
     *  hands with every bit clear: a true row's bit is set. */
    public void bits(int from, int n, byte[] out) {
        boolean nulls = nulls(from, n) != 0;
        for (int i = 0; i < n; i++) {
            int row = from + i;
            if (data.get(JAVA_BYTE, row) != 0 && !(nulls && !valid(row))) {
                out[i >>> 3] |= (byte) (1 << (i & 7));
            }
        }
    }

    /** How many bytes the texts of rows {@code [from, from + n)} take together (a null row none). */
    public long textBytes(int from, int n) {
        boolean nulls = nulls(from, n) != 0;
        long bytes = 0;
        for (int i = 0; i < n; i++) {
            int row = from + i;
            if (!(nulls && !valid(row))) {
                bytes += data.get(JAVA_INT_UNALIGNED, 16L * row);
            }
        }
        return bytes;
    }

    /** Rows {@code [from, from + n)} of a text column: each row's bytes one after the other in {@code bytes} (which
     *  holds {@link #textBytes} of them), and where row {@code i}'s end as the {@code i + 1}-th int32 of
     *  {@code ends} (the first is the caller's 0; a null row ends where the row before it did). */
    public void texts(int from, int n, byte[] ends, byte[] bytes) {
        MemorySegment to = MemorySegment.ofArray(ends);
        boolean nulls = nulls(from, n) != 0;
        int at = 0;
        for (int i = 0; i < n; i++) {
            int row = from + i;
            if (!(nulls && !valid(row))) {
                long cell = 16L * row;
                int length = data.get(JAVA_INT_UNALIGNED, cell);
                if (length <= 12) {
                    MemorySegment.copy(data, JAVA_BYTE, cell + 4, bytes, at, length);
                } else {
                    MemorySegment.copy(MEMORY, JAVA_BYTE, data.get(JAVA_LONG_UNALIGNED, cell + 8), bytes, at, length);
                }
                at += length;
            }
            to.set(LE_INT, (long) (i + 1) << 2, at);
        }
    }

    /** How many elements the lists (or the maps' entries) of rows {@code [from, from + n)} hold together (a null
     *  row none), where they stand one after another in the child vector, in row order: the rows' elements are then
     *  that many of the child's rows, from the place {@link #lists} answers. Where they stand apart (a list two rows
     *  name; a child holding, between two rows' elements, ones no row names), the count {@code c} as
     *  {@code -1 - c}: a negative number. */
    public long listElements(int from, int n) {
        boolean nulls = nulls(from, n) != 0;
        long total = 0;
        long next = -1;
        boolean apart = false;
        for (int i = 0; i < n; i++) {
            int row = from + i;
            if (!(nulls && !valid(row))) {
                long length = data.get(JAVA_LONG_UNALIGNED, 16L * row + 8);
                if (length != 0) {
                    long offset = data.get(JAVA_LONG_UNALIGNED, 16L * row);
                    apart |= next >= 0 && offset != next;
                    next = offset + length;
                    total += length;
                }
            }
        }
        return apart ? -1 - total : total;
    }

    /** Rows {@code [from, from + n)} of a list column (or a map's) whose elements stand one after another
     *  ({@link #listElements}, which the caller has checked an int32 counts): where row {@code i}'s elements end
     *  among them, as the {@code i + 1}-th int32 of {@code ends} (the first is the caller's 0; a null row ends where
     *  the row before it did). Answers where the first of them stands in the child vector; 0 when the rows hold
     *  none. */
    public long lists(int from, int n, byte[] ends) {
        MemorySegment to = MemorySegment.ofArray(ends);
        boolean nulls = nulls(from, n) != 0;
        long first = -1;
        int at = 0;
        for (int i = 0; i < n; i++) {
            int row = from + i;
            if (!(nulls && !valid(row))) {
                long length = data.get(JAVA_LONG_UNALIGNED, 16L * row + 8);
                if (length != 0) {
                    if (first < 0) {
                        first = data.get(JAVA_LONG_UNALIGNED, 16L * row);
                    }
                    at += (int) length;
                }
            }
            to.set(LE_INT, (long) (i + 1) << 2, at);
        }
        return first < 0 ? 0 : first;
    }

    /** A list's first element in its child vector ({@code duckdb_list_entry.offset}). */
    public long listOffset(int row) {
        return data.get(JAVA_LONG_UNALIGNED, 16L * row);
    }

    /** A list's length ({@code duckdb_list_entry.length}). */
    public long listLength(int row) {
        return data.get(JAVA_LONG_UNALIGNED, 16L * row + 8);
    }

    /** A list's (or a map's) elements, a vector of their own. */
    public DuckVector listChild() {
        try {
            return new DuckVector((MemorySegment) Duck.api().listVectorChild.invokeExact(vector));
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A struct's field {@code field} (from 0), a vector of the struct's rows. */
    public DuckVector structChild(int field) {
        try {
            return new DuckVector((MemorySegment) Duck.api().structVectorChild.invokeExact(vector, (long) field));
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** An array's elements, {@code size} a row, one after another. */
    public DuckVector arrayChild() {
        try {
            return new DuckVector((MemorySegment) Duck.api().arrayVectorChild.invokeExact(vector));
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }
}
