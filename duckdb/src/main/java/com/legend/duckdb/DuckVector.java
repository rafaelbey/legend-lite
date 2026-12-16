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
