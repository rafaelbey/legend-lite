// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.ExecutionPlan;
import com.legend.result.Batch;
import com.legend.json.Json;
import com.legend.values.PureDateLiteral;
import com.legend.values.PureTimeLiteral;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * THE DRIVER DECODE (the plan path program's step 7, docs/PLAN_AND_RESULT_MODEL_2026_10_18.md §3 and §4,
 * 2026-10-18): a typed row's cell read from a JDBC driver's value by the plan's column -- the SLOT first (its kind
 * is the carrier's), the Pure type where the slot is none or the cell is a structure's, the driver's own kind where
 * both are silent. The twin of {@link com.legend.result.RowDecode}, which reads the same cells off a JSON object (a document's row):
 * the rules are the same, the carrier differs -- here the driver's Java object, there a JSON token. Each conversion
 * is one hop from the driver's object to the one carrier the host adjudication layer reads (a date kind
 * {@link PureDateLiteral}, a time {@link PureTimeLiteral}, a Decimal its exact {@link BigDecimal}, an Integer a
 * {@code long}, a Float a {@code double}, a structure its ordered map or list); nothing is computed (Charter C1.2),
 * and a value no arm reads is refused by name, never guessed (AGENTS.md invariant 4).
 *
 * <p>The rules the legacy executor's fetch and unwrap held, kept with their reasons: a timestamp or a time is
 * re-read from the driver as {@code java.time} (a {@code java.sql.Timestamp} drops the BC era: year -21457
 * surfaced as +21458); a text the database holds under a numeric slot is the text unless the Pure type is itself
 * numeric (the engine's test store declares {@code interactionTable.ID INT} over a VARCHAR column; step 6's
 * finding); an integral slot's scale-0 {@code BigDecimal} (DuckDB types a literal past int64 DECIMAL) is its exact
 * integral; a double slot's {@code BigDecimal} (H2's LEGACY mode hands a DOUBLE aggregate back so) is the double; a
 * JSON cell arrives as text, as H2's UTF-8 bytes or as a driver's own node object, read to its text beside the
 * driver ({@link DriverCells}); a list or a struct the database carries as JSON text (H2's list, Postgres's jsonb
 * struct) decodes by the slot's declared layout; a boolean SQLite answers as 1 or 0 is the boolean.
 */
final class JdbcDecode {

    private JdbcDecode() {
    }

    /** A JSON cell's text as a session that reads its database itself hands it (DuckDB's, through its C library:
     *  {@code DuckDbDecode}): the carrier its JDBC driver's own node object was ({@link DriverCells}), read where that
     *  was -- a JSON slot's text, a Variant's, a structure's under a class -- and refused where that was refused (a
     *  text slot reads the database's text, never this). */
    record JsonText(String text) {
    }

    /** A list's elements as a session that reads its database itself hands them (DuckDB's: {@code DuckDbDecode}),
     *  each the object its JDBC driver's array held: read where a driver's {@link java.sql.Array} is. */
    record Items(List<Object> items) {
    }

    /**
     * ONE STATEMENT'S READ OF ITS ROWS, INTO BATCHES (the payoff measurement, 2026-11-01; the serving path's phase 5,
     * 2026-12-15): what each column's cells need is decided once, before the first row -- its slot's kind, read from
     * the plan's column, and HOW IT IS FILLED, read from what the result reports of it -- never per cell. A column
     * whose result column the driver reports as the SQL type its slot names is read by the driver's typed getter
     * straight into the batch's buffer ({@link Fill}): the value its carrier would hold, with no object made for it
     * and no list a row. Every other column's cell is its carrier ({@link #cell}), as before: a structure, a tagged
     * cell, a cell that carries its own scale or precision, a column whose kind is the wire's.
     *
     * <p>A column of a TIMESTAMP slot whose driver answers {@code java.sql.Timestamp}, which the read re-reads as
     * {@code java.time}, is read as {@code java.time} at once from its second cell on: its first non-null cell shows
     * the class the driver answers for it (one SQL type, one class on every row of a result), and the re-read is the
     * value either way -- the driver's own conversion, done once instead of twice per cell. A re-read that answers
     * nothing for a cell that is not SQL's null ({@code wasNull}, which every driver sets for the getter it last
     * answered, {@code getObject(int, Class)} among them; checked against each supported driver, PR #85's review) is
     * refused. A driver that re-reads no timestamp ({@code Decoding.javaTime} false: Snowflake, Databricks) keeps
     * its own object on every row.
     */
    static final class Reader {
        /** The batch's columns: the plan's. */
        private final List<ExecutionPlan.Column> held;
        /** The columns each cell is decoded by: the plan's, but a column whose kind is the wire's as its result
         *  reports it ({@code WireTypes.decodedAs}). */
        private final List<ExecutionPlan.Column> columns;
        private final DatabaseConnector.Decoding driver;
        private final @com.legend.base.Nullable DatabaseConnector connector;
        /** Each column's decode kind, from its slot ({@link Kind#of}). */
        private final Kind[] kinds;
        /** Whether each column's slot is TIMESTAMP (the one slot whose cells may be read as java.time at once). */
        private final boolean[] timestampSlot;
        /** Each column's timestamp read: {@link #UNSEEN} until its first non-null cell, then {@link #DIRECT} where
         *  its slot is TIMESTAMP and the driver answered a {@code java.sql.Timestamp} the read re-reads, else
         *  {@link #AS_ANSWERED}. */
        private final byte[] timestamps;
        /** How each column is filled, decided once from what the result reports of it. */
        private final Fill[] fills;
        /** The unit each {@link Fill#TIMESTAMP} column is held in: the one its database answers the type in. */
        private final List<Batch.@com.legend.base.Nullable Unit> units;
        /** The scale each {@link Fill#DECIMAL} column's cells are held at. */
        private final int[] scales;

        private static final byte UNSEEN = 0;
        private static final byte DIRECT = 1;
        private static final byte AS_ANSWERED = 2;

        /** How a column's cells reach the batch: by one of the driver's typed getters, or as the carrier. */
        private enum Fill { CARRIER, LONG, DOUBLE, BOOLEAN, TEXT, DECIMAL, TIMESTAMP }

        /** The names a driver gives a result column it reports as {@code BIGINT} that hold a signed 64-bit integer,
         *  upper case: such a column is read by {@code getLong}. A column reported BIGINT under another name
         *  (MariaDB's BIGINT UNSIGNED, Snowflake's NUMBER; DuckDB's UINTEGER too, which a long would hold) is read
         *  as its carrier, exact past 63 bits. (DuckDB's UBIGINT is reported {@code OTHER}, so it is a carrier
         *  whatever its name.) */
        private static final java.util.Set<String> SIGNED_64 = java.util.Set.of("BIGINT", "INT8", "INT64", "BIGSERIAL",
                "INTEGER", "INT", "LONG");

        /**
         * The read of a result whose metadata is {@code md}: {@code held} the batch's columns, {@code read} the
         * columns each cell is decoded by (the same list but for a column whose kind is the wire's), {@code connector}
         * the database's (the unit it answers each timestamp type in, and whether its driver is asked a type's
         * name), null for a read that asks none. A column is read by a typed getter only where the metadata is the
         * type of every cell: on a database that types each cell ({@code Decoding.typesEachCell}: SQLite) every
         * column is its cells' carriers, each checked by its slot's rule (the audit of phase 5, 2026-12-15: a typed
         * getter chosen from the first row's class answered a later REAL as the largest long, a text as 0). A
         * column's type name is asked only where it decides (a BIGINT's signedness, a timestamp's unit), and never
         * of a driver that answers it by a statement of its own ({@code DatabaseConnector.namesResultTypes}).
         */
        Reader(List<ExecutionPlan.Column> held, List<ExecutionPlan.Column> read, DatabaseConnector.Decoding driver,
                java.sql.ResultSetMetaData md, @com.legend.base.Nullable DatabaseConnector connector)
                throws SQLException {
            this.held = List.copyOf(held);
            this.columns = List.copyOf(read);
            this.driver = driver;
            this.connector = connector;
            int n = columns.size();
            this.kinds = new Kind[n];
            this.timestampSlot = new boolean[n];
            for (int i = 0; i < n; i++) {
                String word = com.legend.result.RowDecode.slotWord(columns.get(i).slot());
                kinds[i] = Kind.of(word);
                timestampSlot[i] = word.equals("TIMESTAMP");
            }
            this.timestamps = new byte[n];
            this.fills = new Fill[n];
            this.scales = new int[n];
            List<Batch.@com.legend.base.Nullable Unit> told = new ArrayList<>(java.util.Collections.nCopies(n, null));
            // a tagged column's slots stand beside it: the i-th column is then not the i-th result column
            boolean plainColumns = com.legend.result.RowDecode.physicalColumns(columns) == n;
            boolean named = connector == null || connector.namesResultTypes();
            for (int i = 0; i < n; i++) {
                ExecutionPlan.Column c = columns.get(i);
                fills[i] = Fill.CARRIER;
                Integer upper = c.multiplicity().upper();
                if (driver.typesEachCell() || !plainColumns || upper == null || upper > 1
                        || !c.equals(this.held.get(i))) {
                    // a database that types each cell says nothing of a column; a many-valued cell is a list; a
                    // column decoded by the wire's kind is its carrier
                    continue;
                }
                int reported = md.getColumnType(i + 1);
                String type = c.type();
                switch (kinds[i]) {
                    case INTEGRAL -> {
                        boolean fits = reported == java.sql.Types.INTEGER || reported == java.sql.Types.SMALLINT
                                || reported == java.sql.Types.TINYINT
                                || reported == java.sql.Types.BIGINT && (!named || SIGNED_64.contains(typeName(md, i)));
                        if (type.equals("Integer") && fits) {
                            fills[i] = Fill.LONG;
                        }
                    }
                    case FLOATING -> {
                        if (type.equals("Float") && reported == java.sql.Types.DOUBLE) {
                            fills[i] = Fill.DOUBLE;
                        }
                    }
                    case BOOLEAN -> {
                        if (type.equals("Boolean") && reported == java.sql.Types.BOOLEAN) {
                            fills[i] = Fill.BOOLEAN;
                        }
                    }
                    case TEXT -> {
                        if (heldAsCells(type) && (reported == java.sql.Types.VARCHAR || reported == java.sql.Types.CHAR
                                || reported == java.sql.Types.LONGVARCHAR)) {
                            fills[i] = Fill.TEXT;
                        }
                    }
                    case DECIMAL -> {
                        int scale = declaredScale(c);
                        if (heldAsCells(type) && com.legend.result.RowDecode.numericPure(type) && scale >= 0
                                && !driver.dropsDecimalZeros() && (reported == java.sql.Types.DECIMAL
                                || reported == java.sql.Types.NUMERIC)) {
                            fills[i] = Fill.DECIMAL;
                            scales[i] = scale;
                        }
                    }
                    case TEMPORAL -> {
                        Batch.Unit unit = connector != null && timestampSlot[i] && reported == java.sql.Types.TIMESTAMP
                                ? connector.timestampUnit(named ? typeName(md, i) : "") : null;
                        if (heldAsCells(type) && unit != null) {
                            fills[i] = Fill.TIMESTAMP;
                            told.set(i, unit);
                        }
                    }
                    default -> { }
                }
            }
            this.units = java.util.Collections.unmodifiableList(told);
        }

        /** The name the driver gives result column {@code i}'s type, upper case. */
        private static String typeName(java.sql.ResultSetMetaData md, int i) throws SQLException {
            return String.valueOf(md.getColumnTypeName(i + 1)).toUpperCase(java.util.Locale.ROOT);
        }

        /** Whether a single-valued column of Pure type {@code type} is held as its cells' carriers where no layout is
         *  chosen for it ({@code Batch}'s own rule). */
        static boolean heldAsCells(String type) {
            return !type.equals("Integer") && !type.equals("Float") && !type.equals("Boolean");
        }

        /** A batch of the held columns to fill, each column laid out as it is filled. */
        Batch.Builder builder(int capacity) {
            Batch.Builder b = Batch.builder(held, capacity);
            for (int i = 0; i < fills.length; i++) {
                switch (fills[i]) {
                    case TEXT -> b.asUtf8(i);
                    case DECIMAL -> b.asDecimals(i, scales[i]);
                    case TIMESTAMP -> b.asTimestamps(i, java.util.Objects.requireNonNull(units.get(i)));
                    default -> { }
                }
            }
            return b;
        }

        /** The row {@code rs} stands on, written into {@code b} as its next row: the i-th column read from the i-th
         *  result column (a typed-rows statement answers the plan's columns in their order). */
        void fill(ResultSet rs, Batch.Builder b) throws SQLException {
            for (int i = 0; i < fills.length; i++) {
                switch (fills[i]) {
                    case LONG -> {
                        long v = rs.getLong(i + 1);
                        if (rs.wasNull()) {
                            b.setNull(i);
                        } else {
                            b.setLong(i, v);
                        }
                    }
                    case DOUBLE -> {
                        double v = rs.getDouble(i + 1);
                        if (rs.wasNull()) {
                            b.setNull(i);
                        } else {
                            b.setDouble(i, v);
                        }
                    }
                    case BOOLEAN -> {
                        boolean v = rs.getBoolean(i + 1);
                        if (rs.wasNull()) {
                            b.setNull(i);
                        } else {
                            b.setBoolean(i, v);
                        }
                    }
                    case TEXT -> {
                        String s = text(rs, i + 1);
                        if (s == null) {
                            b.setNull(i);
                        } else {
                            b.setText(i, s);
                        }
                    }
                    case DECIMAL -> {
                        BigDecimal d = rs.getBigDecimal(i + 1);
                        if (d == null) {
                            b.setNull(i);
                        } else if (d.scale() == scales[i] && d.precision() <= 18) {
                            b.setDecimal(i, d.unscaledValue().longValue());
                        } else {
                            b.setCell(i, d);
                        }
                    }
                    case TIMESTAMP -> timestamp(rs, i, b);
                    case CARRIER -> b.setCell(i, cell(rs, i));
                }
            }
            b.endRow();
        }

        /** Column {@code i}'s cell of the row {@code rs} stands on, as its carrier. */
        private @com.legend.base.Nullable Object cell(ResultSet rs, int i) throws SQLException {
            ExecutionPlan.Column c = columns.get(i);
            if (kinds[i] == Kind.TAGGED) {
                return tagged(rs, i, c, driver);
            }
            if (timestamps[i] == DIRECT) {
                return decode(javaTime(rs, i + 1, LocalDateTime.class, c, true), c, kinds[i], driver);
            }
            Object answered = answered(rs, i + 1, kinds[i]);
            if (answered instanceof java.sql.Date d) {
                certain(java.time.YearMonth.from(day(d)), c, connector);
            }
            if (timestamps[i] == UNSEEN && answered != null) {
                timestamps[i] = timestampSlot[i] && answered instanceof java.sql.Timestamp
                        && driver.javaTime() ? DIRECT : AS_ANSWERED;
            }
            return decode(reread(rs, i + 1, c, answered, driver), c, kinds[i], driver);
        }

        /** A cell of a TIMESTAMP column whose database names the unit it answers the type in
         *  ({@code DatabaseConnector.timestampUnit}): its {@code LocalDateTime} written as the count of that unit it is,
         *  the value its carrier would hold ({@link #temporal}); a cell the unit cannot hold exactly is held as that
         *  carrier. */
        private void timestamp(ResultSet rs, int i, Batch.Builder b) throws SQLException {
            ExecutionPlan.Column c = columns.get(i);
            LocalDateTime t = driver.javaTime() ? javaTime(rs, i + 1, LocalDateTime.class, c, true)
                    : atUtc(rs, i + 1, c, connector);
            if (t == null) {
                b.setNull(i);
            } else if (!b.setTimestamp(i, t.toEpochSecond(ZoneOffset.UTC), t.getNano())) {
                b.setCell(i, temporal(t, c));
            }
        }
    }

    /**
     * A column's decode kind, read once from its slot's word ({@link com.legend.result.RowDecode#slotWord}): the slot
     * labels that ARE the decode instruction, the SQL kinds grouped by the carrier they decode to, and a column with
     * no slot (a late-bound grid's column, a pivot's generated column), which its Pure type decides. A cell's decode
     * switches on it ({@link #decode}), never on the word (the review of PR #85's tier 1, 2026-11-01: a string
     * compared per cell).
     */
    enum Kind {
        TAGGED, DECIMAL_TEXT, TEMPORAL_TEXT, TEMPORAL, TIME, INTEGRAL, FLOATING, DECIMAL, BOOLEAN, TEXT, JSON, ARRAY,
        STRUCT, MAP, BY_PURE_TYPE;

        static Kind of(String slotWord) {
            return switch (slotWord) {
                case "TAGGED" -> TAGGED;
                case "DECIMAL_TEXT" -> DECIMAL_TEXT;
                case "TEMPORAL_TEXT" -> TEMPORAL_TEXT;
                case "DATE", "TIMESTAMP", "TIMESTAMPTZ" -> TEMPORAL;
                case "TIME" -> TIME;
                case "INTEGER", "BIGINT", "SMALLINT", "TINYINT", "HUGEINT" -> INTEGRAL;
                case "DOUBLE", "FLOAT", "REAL" -> FLOATING;
                case "DECIMAL", "NUMERIC" -> DECIMAL;
                case "BOOLEAN" -> BOOLEAN;
                case "VARCHAR", "CHAR", "TEXT" -> TEXT;
                case "JSON" -> JSON;
                case "ARRAY" -> ARRAY;
                case "STRUCT" -> STRUCT;
                case "MAP" -> MAP;
                // no slot word this decode names: the Pure type decides (a late-bound grid's column, a pivot's
                // generated column), as the word switch's default did
                default -> BY_PURE_TYPE;
            };
        }

        /** Whether its cells read the driver's object ({@link #answered}), not its text. */
        boolean readsObject() {
            return this != DECIMAL_TEXT && this != TEMPORAL_TEXT && this != TEXT;
        }
    }

    /** The cells of the one row {@code rs} stands on, read as a statement's {@link Reader} fills a batch with it
     *  (one read path: a test of a single row tests the product's). */
    static List<Object> row(ResultSet rs, List<ExecutionPlan.Column> columns, DatabaseConnector.Decoding driver)
            throws SQLException {
        Reader reader = new Reader(columns, columns, driver, rs.getMetaData(), null);
        Batch.Builder b = reader.builder(1);
        reader.fill(rs, b);
        return b.build().row(0);
    }

    /** A tagged column (docs/RESULTS_AND_RENDERERS_2026_10_22.md §5a) at result column {@code i + 1}: its cell is the
     *  tag, the slot index, read as the integer it is; the value stands in that slot's column beside it, read with
     *  the slot's own type. */
    private static @com.legend.base.Nullable Object tagged(ResultSet rs, int i, ExecutionPlan.Column c,
            DatabaseConnector.Decoding driver) throws SQLException {
        Object tag = cell(rs, i + 1, com.legend.result.RowDecode.tagOf(c), driver);
        if (tag == null) {
            return null;
        }
        int index = ((Number) tag).intValue();
        ExecutionPlan.Column slot = com.legend.result.RowDecode.taggedSlot(c, index);
        Object value = cell(rs, rs.findColumn(slot.name()), slot, driver);
        if (value == null) {
            throw new IllegalStateException("the row's tagged column '" + c.name() + "' names slot "
                    + slot.name() + ", and that slot's column is null");
        }
        // the tag rides into the batch beside the carrier (TaggedCell; track F, 2026-10-29)
        return new com.legend.result.TaggedCell(index, java.util.Objects.requireNonNull(
                com.legend.result.RowDecode.presented(value, slot)));
    }

    /** Result column {@code i} as the cell of {@code c}. */
    static @com.legend.base.Nullable Object cell(ResultSet rs, int i, ExecutionPlan.Column c, DatabaseConnector.Decoding driver)
            throws SQLException {
        Kind kind = Kind.of(com.legend.result.RowDecode.slotWord(c.slot()));
        return decode(reread(rs, i, c, answered(rs, i, kind), driver), c, kind, driver);
    }

    /** Result column {@code i}'s object as the driver answers it for a column of slot kind {@code kind}: the text of
     *  a text slot (a label whose text carries its own kind, and a text slot: a number the database holds under a
     *  text slot keeps its digits, as its JSON token did), else the driver's object. */
    private static @com.legend.base.Nullable Object answered(ResultSet rs, int i, Kind kind) throws SQLException {
        return kind.readsObject() ? rs.getObject(i) : text(rs, i);
    }

    /** Result column {@code i}'s text as the driver answers it: a text column's cell, and a statement's one text a
     *  row (the database's own, passed on unread). The one place a result's text is read. */
    static @com.legend.base.Nullable String text(ResultSet rs, int i) throws SQLException {
        return rs.getString(i);
    }

    /** {@code v}, result column {@code i}'s answered object, re-read where the driver's object loses what java.time
     *  keeps: a timestamp or a time re-read as java.time -- BC-faithful, and a time with the microseconds its column
     *  holds (the legacy executor's fetch); a driver that answers the re-read with nothing is refused, never kept. A
     *  database whose driver re-reads no timestamp keeps the driver's Timestamp, as the legacy executor did
     *  (Snowflake's refuses the re-read and Databricks' answers it with text, both measured 2026-10-11; on the typed
     *  seam Snowflake's refusal failed 48 channel B tests, measured on its lane 2026-10-21). */
    private static @com.legend.base.Nullable Object reread(ResultSet rs, int i, ExecutionPlan.Column c,
            @com.legend.base.Nullable Object v, DatabaseConnector.Decoding driver) throws SQLException {
        if (v instanceof java.sql.Timestamp && driver.javaTime()) {
            return javaTime(rs, i, LocalDateTime.class, c, false);
        }
        if (v instanceof java.sql.Date && driver.javaTime()) {
            // a date too (DatabaseConnector.decoding().javaTime): java.sql.Date drops a BC date's era, 44 BC read as
            // 44 AD (the legacy executor re-read it; PostgresArmTest, 2026-10-27)
            return javaTime(rs, i, LocalDate.class, c, false);
        }
        if (v instanceof java.sql.Time) {
            // as a timestamp it has its microseconds too, where the driver re-reads it no other way
            return driver.javaTime() ? javaTime(rs, i, LocalTime.class, c, false)
                    : java.util.Objects.requireNonNull(atUtc(rs, i, c, null)).toLocalTime();
        }
        return v;
    }

    /** Result column {@code i} read as the {@code java.time} class {@code as}: the one place a cell is read so. A
     *  read that answers nothing is refused by name, but SQL's null where {@code nullable} (a cell not read before:
     *  a re-read's first read already answered a value). */
    private static <T extends java.time.temporal.Temporal> @com.legend.base.Nullable T javaTime(ResultSet rs, int i,
            Class<T> as, ExecutionPlan.Column c, boolean nullable) throws SQLException {
        T t = rs.getObject(i, as);
        if (t == null && !(nullable && rs.wasNull())) {
            throw refused(c, as);
        }
        return t;
    }

    /** Result column {@code i}'s date-time or time of day, null where it is SQL's null, from a driver that reads none as
     *  {@code java.time}: its {@code Timestamp} asked for at UTC and read by a clock there. This process's own clock skips an
     *  hour a year. */
    private static @com.legend.base.Nullable LocalDateTime atUtc(ResultSet rs, int i, ExecutionPlan.Column c,
            @com.legend.base.Nullable DatabaseConnector connector) throws SQLException {
        java.util.GregorianCalendar utc = new java.util.GregorianCalendar(java.util.TimeZone.getTimeZone(ZoneOffset.UTC));
        java.sql.Timestamp t = rs.getTimestamp(i, utc);
        if (t == null) {
            return null;
        }
        utc.setTime(t);
        int year = utc.get(java.util.Calendar.YEAR);
        return certain(java.time.YearMonth.of(utc.get(java.util.Calendar.ERA) == java.util.GregorianCalendar.BC ? 1 - year
                : year, utc.get(java.util.Calendar.MONTH) + 1), c, connector).atDay(utc.get(java.util.Calendar.DAY_OF_MONTH))
                .atTime(utc.get(java.util.Calendar.HOUR_OF_DAY), utc.get(java.util.Calendar.MINUTE),
                        utc.get(java.util.Calendar.SECOND), t.getNanos());
    }

    /** {@code month}, refused by name where the database's driver gives some of its days for others. */
    private static java.time.YearMonth certain(java.time.YearMonth month, ExecutionPlan.Column c,
            @com.legend.base.Nullable DatabaseConnector connector) {
        if (connector != null && connector.monthsMisread().contains(month)) {
            throw new IllegalStateException("column '" + c.name() + "': the driver of " + connector.type() + " gives some days"
                    + " of " + month + " for others, so none of that month is read");
        }
        return month;
    }

    private static IllegalStateException refused(ExecutionPlan.Column c, Class<?> as) {
        return new IllegalStateException("column '" + c.name() + "': the driver answered the re-read of its cell as "
                + as.getSimpleName() + " with nothing");
    }

    /** {@code v}, a driver's value (a cell, or a structure's element), as the cell of {@code c}: by the slot first,
     *  then by the Pure type. */
    static @com.legend.base.Nullable Object decode(@com.legend.base.Nullable Object v, ExecutionPlan.Column c,
            DatabaseConnector.Decoding driver) throws SQLException {
        return decode(v, c, Kind.of(com.legend.result.RowDecode.slotWord(c.slot())), driver);
    }

    /** {@link #decode(Object, ExecutionPlan.Column, DatabaseConnector.Decoding)} with {@code c}'s slot kind
     *  {@code kind} already read (a reader's: this class's, and {@code DuckDbDecode}'s). */
    static @com.legend.base.Nullable Object decode(@com.legend.base.Nullable Object v, ExecutionPlan.Column c,
            Kind kind, DatabaseConnector.Decoding driver) throws SQLException {
        if (v == null) {
            return null;
        }
        String type = c.type();
        switch (kind) {
            // the slot labels that ARE the decode instruction: a text-carried temporal or decimal parses (the
            // LITERAL spelling carrier's arm, a cell parsed by its Pure-literal text, left with track L's L2,
            // 2026-10-29: a mixed value is a tagged value, read in its slot)
            case TAGGED -> throw new IllegalStateException("column '" + c.name() + "': a tagged cell is read with"
                    + " its row (its slot columns stand beside it), never alone");
            case DECIMAL_TEXT -> {
                return com.legend.result.RowDecode.decimalText(text(v, c));
            }
            case TEMPORAL_TEXT -> {
                return com.legend.result.RowDecode.temporalText(text(v, c), c);
            }
            // the SQL kinds: the carrier is the slot's -- but a text the database holds is the column's own text
            // unless the Pure type is numeric (RowDecode's rule, the step-6 finding)
            case TEMPORAL -> {
                return temporal(v, c);
            }
            case TIME -> {
                return time(v, c);
            }
            case INTEGRAL -> {
                return v instanceof String s && !com.legend.result.RowDecode.numericPure(type) ? s : integral(v, c);
            }
            case FLOATING -> {
                return v instanceof String s && !com.legend.result.RowDecode.numericPure(type) ? s : floating(v, c);
            }
            case DECIMAL -> {
                if (v instanceof String s && !com.legend.result.RowDecode.numericPure(type)) {
                    return s;
                }
                BigDecimal d = decimal(v, c);
                // a driver that drops a decimal's trailing zeros (BigQuery's): the slot's declared scale is the
                // value's own, its digits padded back -- setScale to a greater scale never rounds
                int scale = driver.dropsDecimalZeros() ? declaredScale(c) : -1;
                return scale > d.scale() ? d.setScale(scale) : d;
            }
            case BOOLEAN -> {
                return bool(v, c);
            }
            case TEXT -> {
                return text(v, c);
            }
            // a JSON cell: its text, read by the Pure type as a document's cell is
            case JSON -> {
                String json = jsonText(v, c);
                Json.Node node = driver.nonFiniteJson() ? NonFiniteJson.parse(json) : Json.parse(json);
                // a Variant's cell is its JSON text, a JSON null included: the SQL cell is not NULL, so the null is
                // the Variant's value (toJSON of it is 'null'), never an absent one
                return type.equals(com.legend.result.RowDecode.VARIANT) ? Json.toCompact(node) : com.legend.result.RowDecode.cell(node, c);
            }
            case ARRAY -> {
                return array(v, c, driver);
            }
            case STRUCT -> {
                return struct(v, c, driver);
            }
            case MAP -> {
                return map(v, c, driver);
            }
            case BY_PURE_TYPE -> {
                // no slot (a late-bound grid's column, a pivot's generated column): the Pure type decides
            }
        }
        return byPureType(v, c, driver);
    }

    /** A timestamp as the engine reads one from a database: nine subsecond digits
     *  ({@link PureDateLiteral#fromDatabaseTimestamp}); a date a day; a text its written precision, but a store's
     *  declared TIMESTAMP column's text read as the database's timestamp, as every other database's is. */
    private static Object temporal(Object v, ExecutionPlan.Column c) {
        return switch (v) {
            case LocalDateTime t -> PureDateLiteral.fromDatabaseTimestamp(t);
            // a structure's leaf, never re-read, or a driver that re-reads no timestamp: its wall clock, its era kept
            case java.sql.Timestamp ts -> PureDateLiteral.fromDatabaseTimestamp(wallClock(ts));
            // a zoned value a driver hands (DuckDB's TIMESTAMPTZ under a read-only catalog source's declared
            // TIMESTAMP): carried as the UTC wall clock it already is -- every session runs in UTC
            // (SqlDialect.sessionSetup) -- and any other offset refused by name, never shifted in Java (E1 item 3,
            // docs/LEAN_PRODUCT_P3_2026_11_10.md site 3, 2026-11-12: until then withOffsetSameInstant moved it here)
            case OffsetDateTime o when o.getOffset().equals(ZoneOffset.UTC) ->
                    PureDateLiteral.fromDatabaseTimestamp(o.toLocalDateTime());
            case OffsetDateTime o -> throw new com.legend.error.NotImplementedException("column '" + c.name()
                    + "': the database answered a zoned date-time at offset " + o.getOffset() + ", not UTC: cast it to"
                    + " TIMESTAMP at UTC in the SQL (a date-time is carried, never shifted between zones)");
            // a DATE the database holds is a day, whichever slot declares it (the canon's own dispatch: a column
            // declared DATE may hold timestamps, and the driver's kind says which)
            case LocalDate d -> PureDateLiteral.fromLocalDate(d);
            case java.sql.Date d -> PureDateLiteral.fromLocalDate(day(d));
            // a database that holds its dates as text (SQLite): a store's declared TIMESTAMP column read as every other
            // database's driver hands one, the database's timestamp (the user's ruling, 2026-11-10, "Yes to both": the
            // type round trip's SQLite cells); any other text at its written precision
            case String s -> declaredTimestamp(c)
                    ? PureDateLiteral.fromDatabaseTimestamp(PureDateLiteral.parse(s.trim().replace(' ', 'T'))
                            .toInstantFloor())
                    : PureDateLiteral.parse(s.trim().replace(' ', 'T'));
            default -> throw refused(v, c);
        };
    }

    /** Whether {@code c} is a store's column the store declares a date-time (the plan's typed {@code store} fact; the
     *  checkpoint tenets audit's 3, 2026-11-10: until then its grammar spelling matched by its text). */
    private static boolean declaredTimestamp(ExecutionPlan.Column c) {
        return c.store() instanceof com.legend.sql.SqlDdl.ColumnType.Plain p
                && (p.kind() == com.legend.sql.SqlDdl.ColumnType.Kind.TIMESTAMP
                        || p.kind() == com.legend.sql.SqlDdl.ColumnType.Kind.TIMESTAMP_NS);
    }

    /** A driver's Timestamp as the wall clock it holds, its era kept: {@code Timestamp.toLocalDateTime} reads the
     *  year of the era, so a BC year surfaced positive (year -21457 as 21458, its month and day kept: Databricks'
     *  driver, measured by its lane 2026-10-27, which re-reads no timestamp as java.time); the calendar's own ERA field
     *  says which, and an astronomical year is 1 minus a BC year. */
    static LocalDateTime wallClock(java.sql.Timestamp ts) {
        LocalDateTime t = ts.toLocalDateTime();
        return beforeChrist(ts) ? t.withYear(1 - t.getYear()) : t;
    }

    /** A driver's {@link java.sql.Date} as the day it holds, its era kept ({@link #wallClock}'s rule). */
    static LocalDate day(java.sql.Date d) {
        LocalDate day = d.toLocalDate();
        return beforeChrist(d) ? day.withYear(1 - day.getYear()) : day;
    }

    private static boolean beforeChrist(java.util.Date d) {
        java.util.GregorianCalendar calendar = new java.util.GregorianCalendar();
        calendar.setTime(d);
        return calendar.get(java.util.Calendar.ERA) == java.util.GregorianCalendar.BC;
    }

    private static Object time(Object v, ExecutionPlan.Column c) {
        return switch (v) {
            case LocalTime t -> PureTimeLiteral.fromLocalTime(t);
            case java.sql.Time t -> PureTimeLiteral.fromLocalTime(t.toLocalTime());
            case String s -> PureTimeLiteral.parse(s.trim());
            default -> throw refused(v, c);
        };
    }

    private static Object integral(Object v, ExecutionPlan.Column c) {
        BigInteger whole = switch (v) {
            case Long l -> BigInteger.valueOf(l);
            case Integer n -> BigInteger.valueOf(n);
            case Short n -> BigInteger.valueOf(n);
            case Byte n -> BigInteger.valueOf(n);
            case BigInteger b -> b;
            case BigDecimal d when d.stripTrailingZeros().scale() <= 0 -> d.toBigIntegerExact();
            case String s -> new BigInteger(s.trim());
            default -> throw refused(v, c);
        };
        // 63 bits beside the sign fit a long (the track A audit's finding 2, 2026-10-29: 63 exclusive until then)
        return whole.bitLength() <= 63 ? (Object) whole.longValue() : whole;
    }

    private static Object floating(Object v, ExecutionPlan.Column c) {
        return switch (v) {
            case Double d -> d;
            // a REAL's own digits, as the JSON writer's shortest text spelled them, never the widened binary
            case Float f -> Double.parseDouble(Float.toString(f));
            case BigDecimal d -> d.doubleValue();
            case Long l -> (double) l;
            case Integer n -> (double) n;
            case BigInteger b -> b.doubleValue();
            case String s -> Double.valueOf(s.trim());
            default -> throw refused(v, c);
        };
    }

    private static BigDecimal decimal(Object v, ExecutionPlan.Column c) {
        return switch (v) {
            case BigDecimal d -> d;
            case Long l -> BigDecimal.valueOf(l);
            case Integer n -> BigDecimal.valueOf(n);
            case Short n -> BigDecimal.valueOf(n);
            case BigInteger b -> new BigDecimal(b);
            case Double d -> BigDecimal.valueOf(d);
            case Float f -> new BigDecimal(Float.toString(f));
            case String s -> new BigDecimal(s.trim());
            default -> throw refused(v, c);
        };
    }

    /** The scale a {@code DECIMAL(p,s)} slot declares; -1 for a slot that declares none. */
    static int declaredScale(ExecutionPlan.Column c) {
        String slot = c.slot() == null ? "" : c.slot();
        int comma = slot.indexOf(',');
        return slot.startsWith("DECIMAL(") && comma > 0 && slot.endsWith(")")
                ? Integer.parseInt(slot.substring(comma + 1, slot.length() - 1).trim()) : -1;
    }

    private static Boolean bool(Object v, ExecutionPlan.Column c) {
        return switch (v) {
            case Boolean b -> b;
            // SQLite answers a boolean as 1 or 0
            case Integer n -> n != 0;
            case Long n -> n != 0;
            default -> throw refused(v, c);
        };
    }

    /** A text slot's cell: the text, or a number's own digits where the database holds a number under it. */
    private static String text(Object v, ExecutionPlan.Column c) {
        return switch (v) {
            case String s -> s;
            case BigDecimal d -> d.toPlainString();
            case Long n -> Long.toString(n);
            case Integer n -> Integer.toString(n);
            case Short n -> Short.toString(n);
            case Byte n -> Byte.toString(n);
            case BigInteger b -> b.toString();
            case Double d -> Double.toString(d);
            case Float f -> Float.toString(f);
            default -> throw refused(v, c);
        };
    }

    /** A JSON cell's text: as the driver hands it (a String), H2's UTF-8 bytes, or a driver's own node object read
     *  beside the driver. */
    private static String jsonText(Object v, ExecutionPlan.Column c) {
        if (v instanceof String s) {
            return s;
        }
        if (v instanceof JsonText j) {
            return j.text();
        }
        if (v instanceof byte[] b) {
            return new String(b, StandardCharsets.UTF_8);
        }
        String s = DriverCells.jsonTextOf(v);
        if (s == null) {
            throw refused(v, c);
        }
        return s;
    }

    /** A driver's array as its items: the one place one is read. */
    private static Object[] items(java.sql.Array a) throws SQLException {
        return (Object[]) a.getArray();
    }

    private static Object array(Object v, ExecutionPlan.Column c, DatabaseConnector.Decoding driver) throws SQLException {
        ExecutionPlan.Column element = com.legend.result.RowDecode.element(c);
        // a driver's Array, or a list inside ClickHouse's Tuple, which its driver hands as a java.util.List (channel
        // B's testHeadComplex and testFirstComplex, 2026-10-20)
        Object[] items = v instanceof java.sql.Array a ? items(a)
                : v instanceof List<?> l ? l.toArray() : v instanceof Items i ? i.items().toArray() : null;
        if (items != null) {
            List<Object> out = new ArrayList<>(items.length);
            for (Object item : items) {
                out.add(decode(item, element, driver));
            }
            return out;
        }
        // a list the database carries as JSON text (the list-less carrier: H2's), each element by the element slot
        if (v instanceof String || v instanceof byte[]) {
            Json.Node node = Json.parse(jsonText(v, c));
            if (node instanceof Json.Arr arr) {
                List<Object> out = new ArrayList<>(arr.items().size());
                for (Json.Node item : arr.items()) {
                    out.add(com.legend.result.RowDecode.cell(item, element));
                }
                return out;
            }
        }
        throw refused(v, c);
    }

    private static @com.legend.base.Nullable Object struct(Object v, ExecutionPlan.Column c, DatabaseConnector.Decoding driver)
            throws SQLException {
        List<ExecutionPlan.Column> fields = com.legend.result.RowDecode.fields(c);
        Map<String, Object> out = new LinkedHashMap<>();
        // a struct's attributes in order: a driver's Struct, or ClickHouse's Tuple, which its driver hands as the
        // Object[] of its fields (the legacy executor's ClickHouse.normalize; channel B's find, head and zip tests,
        // 2026-10-20)
        Object[] attrs = v instanceof java.sql.Struct s ? s.getAttributes() : v instanceof Object[] tuple ? tuple : null;
        if (attrs != null) {
            if (attrs.length != fields.size()) {
                throw new IllegalStateException("column '" + c.name() + "': a struct cell of " + attrs.length
                        + " attributes under a slot of " + fields.size() + " fields (" + c.slot() + ")");
            }
            for (int i = 0; i < attrs.length; i++) {
                out.put(fields.get(i).name(), decode(attrs[i], fields.get(i), driver));
            }
            return out;
        }
        // a struct the database carries as JSON (Postgres's jsonb, SQLite's text, H2's bytes): its fields by the
        // slot's declared layout; a JSON null is an absent instance
        Json.Node node = Json.parse(jsonText(v, c));
        if (node instanceof Json.Null) {
            return null;
        }
        if (node instanceof Json.Obj o) {
            for (ExecutionPlan.Column f : fields) {
                Json.Node fv = o.fields().get(f.name());
                if (fv == null && com.legend.result.CellText.synthetic(f.name())) {
                    continue;   // an identity field the JSON does not carry: not a null property (RowDecode's rule)
                }
                out.put(f.name(), fv == null ? null : com.legend.result.RowDecode.cell(fv, f));
            }
            return out;
        }
        throw refused(v, c);
    }

    private static @com.legend.base.Nullable Object map(Object v, ExecutionPlan.Column c, DatabaseConnector.Decoding driver)
            throws SQLException {
        ExecutionPlan.Column[] kv = com.legend.result.RowDecode.mapSlots(c);
        ExecutionPlan.Column key = kv[0];
        ExecutionPlan.Column value = kv[1];
        Map<Object, Object> out = new LinkedHashMap<>();
        if (v instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.put(decode(e.getKey(), key, driver), decode(e.getValue(), value, driver));
            }
            return out;
        }
        // a map carried as its entries: a list of (key, value) structs, or of JSON objects {"key", "value"}
        // (Postgres's jsonb[]; found by channel B on Postgres, step 9, 2026-10-19)
        if (v instanceof java.sql.Array a) {
            for (Object entry : items(a)) {
                if (entry instanceof java.sql.Struct s && s.getAttributes().length == 2) {
                    Object[] attrs = s.getAttributes();
                    out.put(decode(attrs[0], key, driver), decode(attrs[1], value, driver));
                    continue;
                }
                Json.Node node = Json.parse(jsonText(entry, c));
                if (node instanceof Json.Obj o && o.fields().containsKey("key") && o.fields().containsKey("value")) {
                    out.put(com.legend.result.RowDecode.cell(o.fields().get("key"), key), com.legend.result.RowDecode.cell(o.fields().get("value"), value));
                    continue;
                }
                throw new IllegalStateException("column '" + c.name() + "': a map cell's entry is neither a"
                        + " (key, value) struct nor a {\"key\", \"value\"} object: " + entry);
            }
            return out;
        }
        // a map the database carries as JSON (SQLite's text, MariaDB's and MySQL's JSON, Postgres's jsonb, as a
        // struct is): its entries by the slot's key and value, the JSON row's own map cell (RowDecode); a JSON null
        // is an absent map. Found by channel B on SQLite (step 9, 2026-10-19: the six map put and putAll cases
        // refused since the typed rows of step 6, which the DuckDB and H2 lanes, whose drivers deliver a Map, never
        // met).
        Json.Node node = Json.parse(jsonText(v, c));
        if (node instanceof Json.Null) {
            return null;
        }
        if (node instanceof Json.Obj) {
            return com.legend.result.RowDecode.cell(node, c);
        }
        throw refused(v, c);
    }

    /** A cell with no slot: the Pure type decides, and where it is a class, an enumeration or Any, the driver's own
     *  kind (a structure's JSON text parsed as a document's cell is). */
    private static @com.legend.base.Nullable Object byPureType(Object v, ExecutionPlan.Column c, DatabaseConnector.Decoding driver)
            throws SQLException {
        String type = c.type();
        if (type.equals(com.legend.result.RowDecode.VARIANT)) {
            // a variant keeps its JSON text
            return jsonText(v, c);
        }
        if (type.equals("Integer")) {
            return integral(v, c);
        }
        if (type.equals("Float")) {
            return floating(v, c);
        }
        if (type.equals("Decimal") || type.startsWith("Decimal(")) {
            return decimal(v, c);
        }
        if (type.equals("Number")) {
            return switch (v) {
                case Long l -> l;
                case Integer n -> (long) n;
                case Short n -> (long) n;
                case BigInteger b -> b.bitLength() <= 63 ? (Object) b.longValue() : b;
                case BigDecimal d -> d;
                case Double d -> d;
                case Float f -> Double.parseDouble(Float.toString(f));
                // a Number the driver hands as text: its kind is not read from its characters (E1 item 5, Q5,
                // 2026-11-12: until then a '.', 'e' or 'E' chose a Decimal) -- refused by name
                case String s -> throw new com.legend.error.NotImplementedException("column '" + c.name()
                        + "' is declared Number with no slot, and the driver answered its cell as text: a Number's"
                        + " kind is never chosen from its text -- give the column a numeric type in the SQL");
                default -> throw refused(v, c);
            };
        }
        if (type.equals("String")) {
            return text(v, c);
        }
        if (type.equals("Boolean")) {
            return bool(v, c);
        }
        if (type.equals("StrictDate") || type.equals("DateTime") || type.equals("Date")) {
            return temporal(v, c);
        }
        if (type.equals("Time")) {
            return time(v, c);
        }
        // a class instance, an enumeration's value, Any: the driver's own kind -- a structure's JSON text read as a
        // document's cell (the declared kind, a class or Any, says it is a structure), a scalar as it is
        return switch (v) {
            // a text is the String it is, as upstream writes a String cell (E1 item 5, Q5, 2026-11-12: until then a
            // text starting '{' or '[' was parsed as a structure, a kind chosen from the value; a structure's column
            // is read by its slot, JSON or STRUCT)
            case String s -> s;
            case Boolean b -> b;
            case Long l -> l;
            case Integer n -> (long) n;
            case Short n -> (long) n;
            case BigInteger b -> b.bitLength() <= 63 ? (Object) b.longValue() : b;
            case BigDecimal d -> d;
            case Double d -> d;
            case Float f -> Double.parseDouble(Float.toString(f));
            case LocalDateTime t -> temporal(t, c);
            case java.sql.Timestamp t -> temporal(t, c);
            case LocalDate d -> temporal(d, c);
            case java.sql.Date d -> temporal(d, c);
            case LocalTime t -> time(t, c);
            case java.sql.Time t -> time(t, c);
            case java.sql.Array a -> {
                Object[] items = items(a);
                List<Object> out = new ArrayList<>(items.length);
                for (Object item : items) {
                    out.add(decode(item, c, driver));
                }
                yield out;
            }
            case Items i -> {
                List<Object> out = new ArrayList<>(i.items().size());
                for (Object item : i.items()) {
                    out.add(decode(item, c, driver));
                }
                yield out;
            }
            default -> {
                String json = v instanceof JsonText j ? j.text() : DriverCells.jsonTextOf(v);
                if (json == null) {
                    throw refused(v, c);
                }
                yield com.legend.result.RowDecode.cell(Json.parse(json), c);
            }
        };
    }

    private static IllegalStateException refused(Object v, ExecutionPlan.Column c) {
        String text = String.valueOf(v);
        return new IllegalStateException("column '" + c.name() + "' is declared " + c.type()
                + (c.slot() == null ? "" : " in slot " + c.slot()) + ", and the driver's value, a "
                + v.getClass().getName() + " " + (text.length() > 120 ? text.substring(0, 120) + "..." : text)
                + ", is not of that kind");
    }
}
