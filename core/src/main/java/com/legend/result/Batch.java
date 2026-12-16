// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.result;

import com.legend.executionplan.ExecutionPlan;
import com.legend.values.PureDateLiteral;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Rows of a typed result, held column by column in ARROW'S LAYOUT (phase 5.1's spike of the serving path, 2026-12-14:
 * the design's "one batch", V9 (ii) ruled 2026-12-15, "Batch okay"; until then one typed Java array per column, the
 * ruling of 2026-10-26, docs/RESULT_BOUNDARY_PROGRAM_2026_10_26.md R8). A column's layout is the answer's Arrow kind,
 * read once from the plan's facts ({@link #layoutOf}): a scalar column holds primitives and bytes as Arrow lays them
 * out, each with its validity (a bit a value, least significant first; zeros under a null slot) -- an int64, a float64,
 * a bool, a decimal128 at the column's scale, a date32, a timestamp in the column's own unit (D20), and text as
 * offsets and UTF-8 bytes. A structure, a tagged cell, a bare Decimal, a written temporal, a time and a JSON or class
 * value stay an object a cell, as before ({@link Layout#OBJECT}, {@link Layout#TAGGED}).
 *
 * <p>Two reads: a cell's ({@link #get}, {@link #isNull}, {@link #tag}), the session's carrier exactly as it was handed
 * in, for the judges, the tests and the writers that spell a cell; and a whole column's ({@link #validity},
 * {@link #values}, {@link #offsets}), read-only, for a writer that frames the column as it is. A cell that is not its
 * column's exact form (an integer past 64 bits under an int64 column, a decimal at another scale than its column's, a
 * timestamp finer than its column's unit or past its range, a text Java holds no UTF-8 for, a carrier of another kind)
 * is HELD BESIDE the column, exactly as it came ({@link #held}): its bytes in the column are zero, its cell read is the
 * carrier, and a writer that frames the column reads such a column a cell at a time. Nothing here rounds, cuts or
 * converts a value: an epoch day, a count of the unit since the epoch and a decimal's unscaled digits at the column's
 * scale are Arrow's representation of the value held whole.
 *
 * <p>A batch is immutable once built ({@link Builder#build}).
 */
public final class Batch {

    /** How a column is held. */
    public enum Layout {
        /** int64: 8 bytes a value. */
        INT64(8),
        /** float64: 8 bytes a value. */
        FLOAT64(8),
        /** bool: a bit a value. */
        BOOL(0),
        /** decimal128(p, s): 16 bytes a value, the unscaled digits at the column's scale, two's complement. */
        DECIMAL128(16),
        /** date32: 4 bytes a value, days since 1970-01-01. */
        DATE32(4),
        /** timestamp in the column's unit: 8 bytes a value, that unit since 1970-01-01T00:00 UTC. */
        TIMESTAMP(8),
        /** utf8: offsets (n + 1 int32s) and the bytes. */
        UTF8(0),
        /** the session's carrier a cell. */
        OBJECT(0),
        /** a tagged cell's carrier a cell, and its slot ({@link TaggedCell}). */
        TAGGED(0);

        private final int width;

        Layout(int width) {
            this.width = width;
        }

        /** The bytes a value takes in a fixed-width column; 0 for a bit, a text or an object. */
        public int width() {
            return width;
        }
    }

    /** A timestamp column's unit, as its database answers it (D20, ruled 2026-12-15: the column's own). */
    public enum Unit {
        SECOND(1L),
        MILLI(1_000L),
        MICRO(1_000_000L),
        NANO(1_000_000_000L);

        private final long perSecond;

        Unit(long perSecond) {
            this.perSecond = perSecond;
        }

        /** How many of the unit make a second. */
        public long perSecond() {
            return perSecond;
        }

        /** How many nanoseconds make one of the unit. */
        long nanos() {
            return 1_000_000_000L / perSecond;
        }

        /** The coarsest unit that holds a timestamp of {@code digits} fractional digits exactly: a column's own
         *  (D20), from the precision its database states for it. */
        public static Unit ofDigits(int digits) {
            if (digits < 0 || digits > 9) {
                throw new IllegalArgumentException("a timestamp of " + digits + " fractional digits: no unit holds it");
            }
            return digits == 0 ? SECOND : digits <= 3 ? MILLI : digits <= 6 ? MICRO : NANO;
        }
    }

    /** The layout {@code c} is held in: a tagged column's and a many-valued column's own; else the answer's Arrow
     *  kind ({@link ArrowWriter#kindIfAny}), its scalar kinds in Arrow's layout and the rest an object a cell. */
    public static Layout layoutOf(ExecutionPlan.Column c) {
        if (RowDecode.slotWord(c.slot()).equals("TAGGED")) {
            return Layout.TAGGED;
        }
        if (c.multiplicity().upper() == null || c.multiplicity().upper() > 1) {
            return Layout.OBJECT;
        }
        ArrowWriter.Kind kind = ArrowWriter.kindIfAny(c);
        if (kind == null) {
            return Layout.OBJECT;
        }
        return switch (kind) {
            case INT64 -> Layout.INT64;
            case FLOAT64 -> Layout.FLOAT64;
            case BOOLS -> Layout.BOOL;
            case DECIMAL128, HUGEINT -> Layout.DECIMAL128;
            case DATE32 -> Layout.DATE32;
            case TIMESTAMP -> Layout.TIMESTAMP;
            case TEXT -> Layout.UTF8;
            case DIGITS, PURE_TEXT, TIME64, LIST, STRUCT, MAP, UNION, JSON_TEXT -> Layout.OBJECT;
        };
    }

    private final List<ExecutionPlan.Column> columns;
    private final Vector[] vectors;
    private final int size;

    private Batch(List<ExecutionPlan.Column> columns, Vector[] vectors, int size) {
        this.columns = columns;
        this.vectors = vectors;
        this.size = size;
    }

    /** The columns, with their three type facts. */
    public List<ExecutionPlan.Column> columns() {
        return columns;
    }

    /** How many rows. */
    public int size() {
        return size;
    }

    /** How many columns. */
    public int width() {
        return vectors.length;
    }

    /** How column {@code column} is held. */
    public Layout layout(int column) {
        return vectors[column].layout();
    }

    /** A timestamp column's unit; refused by name on any other column. */
    public Unit unit(int column) {
        if (vectors[column] instanceof Timestamps t) {
            return t.unit;
        }
        throw notA(column, "timestamp");
    }

    /** A decimal128 column's precision and scale ({@code [p, s]}); refused by name on any other column. */
    public int[] decimal(int column) {
        if (vectors[column] instanceof Decimals d) {
            return new int[] {d.precision, d.scale};
        }
        throw notA(column, "decimal128");
    }

    /** How many cells of column {@code column} are null. */
    public int nullCount(int column) {
        return vectors[column].nulls;
    }

    /** Whether a cell of column {@code column} is held beside the column ({@link Batch}'s rule): such a column is
     *  framed a cell at a time, never as it is. */
    public boolean held(int column) {
        return vectors[column] instanceof Fixed f && f.heldCount > 0;
    }

    /** Column {@code column}'s validity bitmap, read-only and little-endian: {@code ceil(n / 8)} bytes, a set bit a
     *  value; empty where nothing is null. Refused by name on an object column. */
    public ByteBuffer validity(int column) {
        if (vectors[column] instanceof Fixed f) {
            return f.nulls == 0 ? ByteBuffer.allocate(0).asReadOnlyBuffer()
                    : view(f.validity, Fixed.bitBytes(size));
        }
        throw notA(column, "scalar column");
    }

    /** Column {@code column}'s values, read-only and little-endian: a fixed-width column's {@code n} values (a bool's
     *  bits), a text column's bytes. Refused by name on an object column. */
    public ByteBuffer values(int column) {
        return switch (vectors[column]) {
            case Bits b -> view(b.values, Fixed.bitBytes(size));
            case Texts t -> view(t.data, t.offsetAt(size));
            case Fixed f -> view(f.values, f.layout().width() * size);
            default -> throw notA(column, "scalar column");
        };
    }

    /** A text column's offsets, read-only and little-endian: {@code n + 1} int32s. Refused by name on any other. */
    public ByteBuffer offsets(int column) {
        if (vectors[column] instanceof Texts t) {
            return view(t.offsets, 4 * (size + 1));
        }
        throw notA(column, "text column");
    }

    /** Each column's unit: a timestamp column's, null at every other. */
    public List<@com.legend.base.Nullable Unit> units() {
        List<@com.legend.base.Nullable Unit> units = new ArrayList<>(vectors.length);
        for (Vector v : vectors) {
            units.add(v instanceof Timestamps t ? t.unit : null);
        }
        return Collections.unmodifiableList(units);
    }

    /** The units of a host's batch of {@code columns}: nanoseconds at each timestamp column, the precision of a
     *  carrier's nine subsecond digits ({@link #builder(List, int)}); null at every other. */
    public static List<@com.legend.base.Nullable Unit> hostUnits(List<ExecutionPlan.Column> columns) {
        List<@com.legend.base.Nullable Unit> units = new ArrayList<>(columns.size());
        for (ExecutionPlan.Column c : columns) {
            units.add(layoutOf(c) == Layout.TIMESTAMP ? Unit.NANO : null);
        }
        return Collections.unmodifiableList(units);
    }

    // ---- the writer's read of a column as it is (ArrowWriter, this package): the column's own arrays and how much of
    // each the batch fills, never copied and never written -- the public reads above are their read-only views ----

    /** Column {@code column}'s validity array, its first {@link #validityLength} bytes the batch's. */
    byte[] validityArray(int column) {
        return ((Fixed) vectors[column]).validity;
    }

    /** How many bytes of column {@code column}'s validity the batch fills: none where nothing is null. */
    int validityLength(int column) {
        return vectors[column].nulls == 0 ? 0 : Fixed.bitBytes(size);
    }

    /** Column {@code column}'s values array (a text column's bytes), its first {@link #valuesLength} bytes the
     *  batch's. */
    byte[] valuesArray(int column) {
        return vectors[column] instanceof Texts t ? t.data : ((Fixed) vectors[column]).values;
    }

    /** How many bytes of column {@code column}'s values the batch fills. */
    int valuesLength(int column) {
        return switch (vectors[column]) {
            case Bits b -> Fixed.bitBytes(size);
            case Texts t -> t.offsetAt(size);
            case Fixed f -> f.layout().width() * size;
            default -> throw notA(column, "scalar column");
        };
    }

    /** A text column's offsets array, its first {@code 4 * (n + 1)} bytes the batch's. */
    byte[] offsetsArray(int column) {
        return ((Texts) vectors[column]).offsets;
    }

    private static ByteBuffer view(byte[] bytes, int length) {
        return ByteBuffer.wrap(bytes, 0, length).slice().asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
    }

    private IllegalStateException notA(int column, String what) {
        ExecutionPlan.Column c = columns.get(column);
        return new IllegalStateException("column '" + c.name() + "' (" + c.type() + ", slot " + c.slot() + ") is held as "
                + vectors[column].layout() + ", not a " + what);
    }

    /** Whether row {@code row}'s cell of column {@code column} is null. */
    public boolean isNull(int row, int column) {
        check(row);
        return vectors[column].isNull(row);
    }

    /** Row {@code row}'s cell of column {@code column}: the session's carrier, or null. */
    public @com.legend.base.Nullable Object get(int row, int column) {
        check(row);
        return vectors[column].get(row);
    }

    /** Row {@code row}'s tag of tagged column {@code column}: the slot index its cell is in ({@link TaggedCell}), or
     *  -1 for a null cell; refused by name on a column that carries no tag. */
    public int tag(int row, int column) {
        check(row);
        return vectors[column].tag(row, columns.get(column));
    }

    /** Row {@code row}'s cells, in column order (a collector's and a test's convenience). */
    public List<Object> row(int row) {
        check(row);
        List<Object> out = new ArrayList<>(vectors.length);
        for (Vector v : vectors) {
            out.add(v.get(row));
        }
        return Collections.unmodifiableList(out);
    }

    private void check(int row) {
        if (row < 0 || row >= size) {
            throw new IndexOutOfBoundsException("row " + row + " of a batch of " + size);
        }
    }

    /**
     * A batch of {@code columns} being filled from carriers a host or a test makes, up to {@code capacity} rows: a
     * timestamp column in nanoseconds, the precision of the carrier's nine subsecond digits (a session's batch takes
     * the unit its database answers: {@link #builder(List, List, int)}).
     */
    public static Builder builder(List<ExecutionPlan.Column> columns, int capacity) {
        return new Builder(columns, hostUnits(columns), capacity);
    }

    /** A batch of {@code columns} being filled, up to {@code capacity} rows, each timestamp column in the unit
     *  {@code units} names at its index (null at every other). */
    public static Builder builder(List<ExecutionPlan.Column> columns, List<@com.legend.base.Nullable Unit> units,
            int capacity) {
        return new Builder(columns, units, capacity);
    }

    /** A batch of {@code like}'s columns and units being filled, up to {@code capacity} rows. */
    public static Builder builderLike(Batch like, int capacity) {
        return new Builder(like.columns, like.units(), capacity);
    }

    /** Fills a batch row by row; {@link #build} hands it over and the builder is spent. */
    public static final class Builder {
        private final List<ExecutionPlan.Column> columns;
        private final Vector[] vectors;
        private final int capacity;
        private int size;
        private boolean built;

        private Builder(List<ExecutionPlan.Column> columns, List<@com.legend.base.Nullable Unit> units, int capacity) {
            if (capacity < 1) {
                throw new IllegalArgumentException("a batch holds at least one row: capacity " + capacity);
            }
            if (units.size() != columns.size()) {
                throw new IllegalArgumentException(units.size() + " units for " + columns.size() + " columns");
            }
            this.columns = List.copyOf(columns);
            this.capacity = capacity;
            this.vectors = new Vector[this.columns.size()];
            for (int i = 0; i < vectors.length; i++) {
                vectors[i] = Vector.of(this.columns.get(i), units.get(i), capacity);
            }
        }

        /** Adds one row, its cells in column order. */
        public void add(List<?> cells) {
            if (cells.size() != vectors.length) {
                throw new IllegalArgumentException("a row of " + cells.size() + " cells for " + vectors.length
                        + " columns " + columns.stream().map(ExecutionPlan.Column::name).toList());
            }
            for (int i = 0; i < vectors.length; i++) {
                set(i, cells.get(i));
            }
            endRow();
        }

        // ---- the fill a cell at a time (phase 5.1's proof 4): a session's reader writes each cell of the row in
        // progress into its column, each column once, then ends the row -- no list a row, and no carrier for a cell a
        // scalar column holds ----

        /** The row in progress: column {@code column}'s cell is {@code cell}, a carrier or null. */
        public void set(int column, @com.legend.base.Nullable Object cell) {
            begin(column).set(size, cell, columns.get(column));
        }

        /** The row in progress: column {@code column}'s cell is null. */
        public void setNull(int column) {
            begin(column).set(size, null, columns.get(column));
        }

        /** The row in progress: int64 column {@code column}'s cell is {@code value}. */
        public void setLong(int column, long value) {
            if (!(vectors[column] instanceof Longs v)) {
                throw wrongFill(column, "setLong");
            }
            begin(column);
            v.present(size);
            v.buffer.putLong(8 * size, value);
        }

        /** The row in progress: float64 column {@code column}'s cell is {@code value}. */
        public void setDouble(int column, double value) {
            if (!(vectors[column] instanceof Doubles v)) {
                throw wrongFill(column, "setDouble");
            }
            begin(column);
            v.present(size);
            v.buffer.putDouble(8 * size, value);
        }

        /** The row in progress: bool column {@code column}'s cell is {@code value}. */
        public void setBoolean(int column, boolean value) {
            if (!(vectors[column] instanceof Bits v)) {
                throw wrongFill(column, "setBoolean");
            }
            begin(column);
            v.present(size);
            if (value) {
                v.values[size >>> 3] |= (byte) (1 << (size & 7));
            }
        }

        /** The row in progress: date32 column {@code column}'s cell is the day {@code day}. */
        public void setDay(int column, LocalDate day) {
            if (!(vectors[column] instanceof Days v)) {
                throw wrongFill(column, "setDay");
            }
            begin(column);
            v.present(size);
            if (!v.putDay(size, day.toEpochDay())) {
                v.hold(size, PureDateLiteral.fromLocalDate(day));
            }
        }

        /** The row in progress: timestamp column {@code column}'s cell is the wall clock {@code t} the database
         *  answered, its count of the column's unit since the epoch; a clock finer than the unit, or past its range,
         *  held beside the column as the database's timestamp ({@code PureDateLiteral.fromDatabaseTimestamp}). */
        public void setTimestamp(int column, LocalDateTime t) {
            if (!(vectors[column] instanceof Timestamps v)) {
                throw wrongFill(column, "setTimestamp");
            }
            begin(column);
            v.present(size);
            if (!v.putInstant(size, t.toEpochSecond(ZoneOffset.UTC), t.getNano())) {
                v.hold(size, PureDateLiteral.fromDatabaseTimestamp(t));
            }
        }

        /** Ends the row in progress: every column's cell set once. */
        public void endRow() {
            for (int i = 0; i < vectors.length; i++) {
                if (vectors[i].count != size + 1) {
                    throw new IllegalStateException("row " + size + " ended with column '" + columns.get(i).name()
                            + "' unset: every column's cell is set once a row");
                }
            }
            size++;
        }

        private Vector begin(int column) {
            if (built) {
                throw new IllegalStateException("a built batch takes no more rows");
            }
            if (size == capacity) {
                throw new IllegalStateException("the batch is full: " + capacity + " rows");
            }
            Vector v = vectors[column];
            if (v.count != size) {
                throw new IllegalStateException("column '" + columns.get(column).name() + "' set twice in row " + size);
            }
            v.count++;
            return v;
        }

        private IllegalStateException wrongFill(int column, String fill) {
            ExecutionPlan.Column c = columns.get(column);
            return new IllegalStateException(fill + " on column '" + c.name() + "' (" + c.type() + ", slot " + c.slot()
                    + "), which is held as " + vectors[column].layout());
        }

        public int size() {
            return size;
        }

        public boolean full() {
            return size == capacity;
        }

        public Batch build() {
            if (built) {
                throw new IllegalStateException("a batch is built once");
            }
            built = true;
            return new Batch(columns, vectors, size);
        }
    }

    // ---- the columns ----------------------------------------------------------------------------------------------

    /** One column's cells. */
    private abstract static sealed class Vector permits Fixed, Cells, TaggedCells {
        int nulls;
        /** The cells set so far (the builder's check: each column once a row). */
        int count;

        static Vector of(ExecutionPlan.Column c, @com.legend.base.Nullable Unit unit, int capacity) {
            Layout layout = layoutOf(c);
            if (unit != null && layout != Layout.TIMESTAMP) {
                throw new IllegalArgumentException("column '" + c.name() + "' (" + c.type() + ", slot " + c.slot()
                        + ") is held as " + layout + " and takes no unit: " + unit);
            }
            return switch (layout) {
                case INT64 -> new Longs(capacity);
                case FLOAT64 -> new Doubles(capacity);
                case BOOL -> new Bits(capacity);
                case DECIMAL128 -> {
                    int[] ps = ArrowWriter.kindIfAny(c) == ArrowWriter.Kind.HUGEINT ? new int[] {38, 0}
                            : java.util.Objects.requireNonNull(ArrowWriter.precisionAndScale(c.slot()),
                                    "a decimal128 column's declared precision and scale");
                    yield new Decimals(capacity, ps[0], ps[1], ArrowWriter.kindIfAny(c) == ArrowWriter.Kind.HUGEINT);
                }
                case DATE32 -> new Days(capacity);
                case TIMESTAMP -> new Timestamps(capacity, java.util.Objects.requireNonNull(unit, () -> "column '"
                        + c.name() + "' is held as a timestamp, and its unit was not given"));
                case UTF8 -> new Texts(capacity);
                case OBJECT -> new Cells(capacity);
                case TAGGED -> new TaggedCells(capacity);
            };
        }

        abstract Layout layout();

        abstract boolean isNull(int row);

        abstract @com.legend.base.Nullable Object get(int row);

        abstract void set(int row, @com.legend.base.Nullable Object cell, ExecutionPlan.Column c);

        int tag(int row, ExecutionPlan.Column c) {
            throw new IllegalStateException("column '" + c.name() + "' (" + c.type() + ", slot " + c.slot()
                    + ") carries no tag: it is no tagged column");
        }
    }

    /** A scalar column in Arrow's layout: its validity, its values, and the cells held beside it. */
    private abstract static sealed class Fixed extends Vector permits Longs, Doubles, Bits, Decimals, Days, Timestamps,
            Texts {
        final byte[] validity;
        final byte[] values;
        final ByteBuffer buffer;
        private Object @com.legend.base.Nullable [] held;
        int heldCount;

        Fixed(int capacity, int valueBytes) {
            validity = new byte[bitBytes(capacity)];
            values = new byte[valueBytes];
            buffer = ByteBuffer.wrap(values).order(ByteOrder.LITTLE_ENDIAN);
        }

        static int bitBytes(int n) {
            return (n + 7) >>> 3;
        }

        @Override
        boolean isNull(int row) {
            return (validity[row >>> 3] & (1 << (row & 7))) == 0;
        }

        @Override
        final @com.legend.base.Nullable Object get(int row) {
            if (isNull(row)) {
                return null;
            }
            Object[] h = held;
            return h != null && h[row] != null ? h[row] : value(row);
        }

        /** Row {@code row}'s value, read from the column: present and not held. */
        abstract Object value(int row);

        @Override
        final void set(int row, @com.legend.base.Nullable Object cell, ExecutionPlan.Column c) {
            if (cell == null) {
                nulls++;
                skip(row);
                return;
            }
            present(row);
            if (!put(row, cell)) {
                hold(row, cell);
            }
        }

        /** Row {@code row} holds a value: its validity bit set. */
        final void present(int row) {
            validity[row >>> 3] |= (byte) (1 << (row & 7));
        }

        /** Row {@code row}'s cell {@code cell} held beside the column, exactly as it came; its bytes stay zero. */
        final void hold(int row, Object cell) {
            if (held == null) {
                held = new Object[validity.length * 8];
            }
            held[row] = cell;
            heldCount++;
        }

        /** {@code cell} into row {@code row} of the column where it is the column's exact form; false to hold it. */
        abstract boolean put(int row, Object cell);

        /** Row {@code row} is null: nothing to write but what a layout keeps for every row (a text's offset). */
        void skip(int row) {
        }
    }

    private static final class Longs extends Fixed {
        Longs(int capacity) {
            super(capacity, 8 * capacity);
        }

        @Override
        Layout layout() {
            return Layout.INT64;
        }

        @Override
        Object value(int row) {
            return buffer.getLong(8 * row);
        }

        @Override
        boolean put(int row, Object cell) {
            if (cell instanceof Long l) {
                buffer.putLong(8 * row, l);
                return true;
            }
            return false;
        }
    }

    private static final class Doubles extends Fixed {
        Doubles(int capacity) {
            super(capacity, 8 * capacity);
        }

        @Override
        Layout layout() {
            return Layout.FLOAT64;
        }

        @Override
        Object value(int row) {
            return buffer.getDouble(8 * row);
        }

        @Override
        boolean put(int row, Object cell) {
            if (cell instanceof Double d) {
                buffer.putDouble(8 * row, d);
                return true;
            }
            return false;
        }
    }

    private static final class Bits extends Fixed {
        Bits(int capacity) {
            super(capacity, bitBytes(capacity));
        }

        @Override
        Layout layout() {
            return Layout.BOOL;
        }

        @Override
        Object value(int row) {
            return (values[row >>> 3] & (1 << (row & 7))) != 0;
        }

        @Override
        boolean put(int row, Object cell) {
            if (cell instanceof Boolean b) {
                if (b) {
                    values[row >>> 3] |= (byte) (1 << (row & 7));
                }
                return true;
            }
            return false;
        }
    }

    /** decimal128(p, s): a cell AT THE COLUMN'S SCALE and within its precision, as its unscaled digits; a HUGEINT
     *  column's (38, 0) holds the integral carriers its decode gives (a {@code long}, a {@code BigInteger} past 63
     *  bits). A cell at another scale is held, so its cell read keeps its scale. */
    private static final class Decimals extends Fixed {
        final int precision;
        final int scale;
        private final boolean integral;

        Decimals(int capacity, int precision, int scale, boolean integral) {
            super(capacity, 16 * capacity);
            this.precision = precision;
            this.scale = scale;
            this.integral = integral;
        }

        @Override
        Layout layout() {
            return Layout.DECIMAL128;
        }

        @Override
        Object value(int row) {
            byte[] big = new byte[16];
            for (int k = 0; k < 16; k++) {
                big[k] = values[16 * row + 15 - k];
            }
            BigInteger unscaled = new BigInteger(big);
            if (!integral) {
                return new BigDecimal(unscaled, scale);
            }
            return unscaled.bitLength() <= 63 ? (Object) unscaled.longValue() : unscaled;
        }

        @Override
        boolean put(int row, Object cell) {
            BigInteger unscaled;
            int digits;
            if (integral) {
                switch (cell) {
                    case Long l -> unscaled = BigInteger.valueOf(l);
                    // a BigInteger the decode gives is one past 63 bits; one within them is another carrier's form
                    case BigInteger b when b.bitLength() > 63 -> unscaled = b;
                    default -> {
                        return false;
                    }
                }
                String text = unscaled.toString();
                digits = text.charAt(0) == '-' ? text.length() - 1 : text.length();
            } else {
                if (!(cell instanceof BigDecimal d) || d.scale() != scale) {
                    return false;
                }
                unscaled = d.unscaledValue();
                digits = d.precision();
            }
            if (unscaled.bitLength() > 127 || digits > precision) {
                return false;
            }
            byte[] big = unscaled.toByteArray();
            for (int k = 0; k < big.length; k++) {
                values[16 * row + k] = big[big.length - 1 - k];
            }
            if (big[0] < 0) {
                // two's complement: a negative value's sign extended to 16 bytes
                for (int k = big.length; k < 16; k++) {
                    values[16 * row + k] = -1;
                }
            }
            return true;
        }
    }

    /** date32: a day as days since 1970-01-01. */
    private static final class Days extends Fixed {
        Days(int capacity) {
            super(capacity, 4 * capacity);
        }

        @Override
        Layout layout() {
            return Layout.DATE32;
        }

        @Override
        Object value(int row) {
            return PureDateLiteral.fromLocalDate(LocalDate.ofEpochDay(buffer.getInt(4 * row)));
        }

        @Override
        boolean put(int row, Object cell) {
            return cell instanceof PureDateLiteral.StrictDate d
                    && putDay(row, LocalDate.of(d.year(), d.month(), d.day()).toEpochDay());
        }

        boolean putDay(int row, long day) {
            if (day < Integer.MIN_VALUE || day > Integer.MAX_VALUE) {
                return false;
            }
            buffer.putInt(4 * row, (int) day);
            return true;
        }
    }

    /** A timestamp in the column's unit since 1970-01-01T00:00 UTC: a cell of the form a database's timestamp
     *  decodes to (nine subsecond digits, {@code PureDateLiteral.fromDatabaseTimestamp}), within the unit's range
     *  and with no digit finer than it; any other is held. */
    private static final class Timestamps extends Fixed {
        final Unit unit;

        Timestamps(int capacity, Unit unit) {
            super(capacity, 8 * capacity);
            this.unit = unit;
        }

        @Override
        Layout layout() {
            return Layout.TIMESTAMP;
        }

        @Override
        Object value(int row) {
            long v = buffer.getLong(8 * row);
            long seconds = Math.floorDiv(v, unit.perSecond());
            long nanos = Math.floorMod(v, unit.perSecond()) * unit.nanos();
            return PureDateLiteral.fromDatabaseTimestamp(LocalDateTime.ofEpochSecond(seconds, (int) nanos,
                    ZoneOffset.UTC));
        }

        @Override
        boolean put(int row, Object cell) {
            if (!(cell instanceof PureDateLiteral.DateWithSubsecond s) || s.subsecond().length() != 9) {
                return false;
            }
            long nanos = 0;
            for (int i = 0; i < 9; i++) {
                int digit = s.subsecond().charAt(i) - '0';
                if (digit < 0 || digit > 9) {
                    return false;
                }
                nanos = nanos * 10 + digit;
            }
            return putInstant(row, LocalDateTime.of(s.year(), s.month(), s.day(), s.hour(), s.minute(), s.second())
                    .toEpochSecond(ZoneOffset.UTC), nanos);
        }

        /** The instant {@code seconds} and {@code nanos} past them as a count of the unit into row {@code row}; false
         *  for one finer than the unit or past its range. */
        boolean putInstant(int row, long seconds, long nanos) {
            if (nanos % unit.nanos() != 0) {
                return false;
            }
            try {
                buffer.putLong(8 * row, Math.addExact(Math.multiplyExact(seconds, unit.perSecond()),
                        nanos / unit.nanos()));
            } catch (ArithmeticException outside) {
                return false;
            }
            return true;
        }
    }

    /** utf8: a text's UTF-8 bytes, end to end, and n + 1 offsets. A text with an unpaired surrogate, which no UTF-8
     *  holds, is held. */
    private static final class Texts extends Fixed {
        final byte[] offsets;
        private final ByteBuffer offsetBuffer;
        byte[] data;
        private int end;

        Texts(int capacity) {
            super(capacity, 0);
            offsets = new byte[4 * (capacity + 1)];
            offsetBuffer = ByteBuffer.wrap(offsets).order(ByteOrder.LITTLE_ENDIAN);
            data = new byte[capacity < 4 ? 64 : 16 * capacity];
        }

        @Override
        Layout layout() {
            return Layout.UTF8;
        }

        int offsetAt(int row) {
            return offsetBuffer.getInt(4 * row);
        }

        @Override
        Object value(int row) {
            int from = offsetAt(row);
            return new String(data, from, offsetAt(row + 1) - from, StandardCharsets.UTF_8);
        }

        @Override
        boolean put(int row, Object cell) {
            // every row's end offset is written as the row is set (a null or a held text spans nothing): set is
            // called for each row in order, so the next row starts where this one ends
            boolean fits = cell instanceof String s && encode(s);
            offsetBuffer.putInt(4 * (row + 1), end);
            return fits;
        }

        @Override
        void skip(int row) {
            offsetBuffer.putInt(4 * (row + 1), end);
        }

        /** {@code s}'s UTF-8 bytes appended; false, and nothing appended, for a text with an unpaired surrogate. */
        private boolean encode(String s) {
            int n = s.length();
            ensure(end + 3 * n);
            int at = end;
            for (int i = 0; i < n; i++) {
                char ch = s.charAt(i);
                if (ch < 0x80) {
                    data[at++] = (byte) ch;
                } else if (ch < 0x800) {
                    data[at++] = (byte) (0xC0 | (ch >> 6));
                    data[at++] = (byte) (0x80 | (ch & 0x3F));
                } else if (Character.isSurrogate(ch)) {
                    if (!Character.isHighSurrogate(ch) || i + 1 == n || !Character.isLowSurrogate(s.charAt(i + 1))) {
                        return false;
                    }
                    int cp = Character.toCodePoint(ch, s.charAt(++i));
                    data[at++] = (byte) (0xF0 | (cp >> 18));
                    data[at++] = (byte) (0x80 | ((cp >> 12) & 0x3F));
                    data[at++] = (byte) (0x80 | ((cp >> 6) & 0x3F));
                    data[at++] = (byte) (0x80 | (cp & 0x3F));
                } else {
                    data[at++] = (byte) (0xE0 | (ch >> 12));
                    data[at++] = (byte) (0x80 | ((ch >> 6) & 0x3F));
                    data[at++] = (byte) (0x80 | (ch & 0x3F));
                }
            }
            end = at;
            return true;
        }

        private void ensure(int bytes) {
            if (bytes > data.length) {
                data = Arrays.copyOf(data, bytes > 2 * data.length ? bytes : 2 * data.length);
            }
        }
    }

    /** Any other column: the session's carrier for each cell. */
    private static final class Cells extends Vector {
        private final Object[] values;

        Cells(int capacity) {
            values = new Object[capacity];
        }

        @Override
        Layout layout() {
            return Layout.OBJECT;
        }

        @Override
        boolean isNull(int row) {
            return values[row] == null;
        }

        @Override
        @com.legend.base.Nullable Object get(int row) {
            return values[row];
        }

        @Override
        void set(int row, @com.legend.base.Nullable Object cell, ExecutionPlan.Column c) {
            if (cell == null) {
                nulls++;
            } else {
                values[row] = cell;
            }
        }
    }

    /** A tagged column: each cell's carrier in its slot's own kind, and the slot index beside it (the tag the decoders
     *  read with the row: {@link TaggedCell}); a cell that is no tagged cell refused by name. */
    private static final class TaggedCells extends Vector {
        private final Object[] values;
        private final int[] tags;

        TaggedCells(int capacity) {
            values = new Object[capacity];
            tags = new int[capacity];
        }

        @Override
        Layout layout() {
            return Layout.TAGGED;
        }

        @Override
        boolean isNull(int row) {
            return values[row] == null;
        }

        @Override
        @com.legend.base.Nullable Object get(int row) {
            return values[row];
        }

        @Override
        void set(int row, @com.legend.base.Nullable Object cell, ExecutionPlan.Column c) {
            switch (cell) {
                case null -> nulls++;
                case TaggedCell t -> {
                    values[row] = t.value();
                    tags[row] = t.slot();
                }
                default -> throw new IllegalArgumentException("column '" + c.name() + "' (" + c.type() + ", slot "
                        + c.slot() + "): a tagged column's cell carries its tag (TaggedCell); a bare "
                        + cell.getClass().getSimpleName() + " " + cell + " does not");
            }
        }

        @Override
        int tag(int row, ExecutionPlan.Column c) {
            return values[row] == null ? -1 : tags[row];
        }
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("Batch").append(columns.stream().map(ExecutionPlan.Column::name).toList())
                .append(" of ").append(size).append(':');
        for (int r = 0; r < size; r++) {
            b.append(' ').append(Arrays.toString(row(r).toArray()));
        }
        return b.toString();
    }
}
