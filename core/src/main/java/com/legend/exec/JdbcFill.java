// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.ExecutionPlan;
import com.legend.result.Batch;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * A typed statement's rows written into a batch's columns as JDBC reads each row (phase 5.1's spike of the serving
 * path, proof 4: docs/records/serving-path-5-1-batch-spike-2026-12-14/PROOF.md). Each column's read is chosen once,
 * before the first row, from three facts: the batch's layout of the plan's column, the JDBC type the result reports
 * for it, and the connector's ({@link DatabaseConnector#typedCells}). A column whose decode is the getter's own value
 * takes the getter ({@code getLong}, {@code getDouble}, {@code getBoolean}, {@code getString}, {@code getBigDecimal},
 * {@code getObject} as a {@code LocalDate} or a {@code LocalDateTime}); every other column -- a quirk the decode
 * handles, a tagged column, a structure, a column the plan reads as its result reports it -- is read through the
 * decode ({@link JdbcDecode.Reader}), its carrier set into the column. No list is made a row; no carrier is made for a
 * cell a getter reads into a scalar column (a text is still a {@code String}, a decimal a {@code BigDecimal} and a
 * timestamp a {@code LocalDateTime}: JDBC answers them so).
 *
 * <p>A timestamp column's unit is the column's own (D20), read from the result's metadata by the connector's rule
 * ({@link DatabaseConnector#timestampUnit}).
 */
final class JdbcFill {

    /** How a column is read. */
    private enum Read {
        DECODE, LONG, DOUBLE, BOOLEAN, TEXT, DECIMAL, DAY, TIMESTAMP
    }

    private final List<ExecutionPlan.Column> columns;
    private final List<Batch.@com.legend.base.Nullable Unit> units;
    private final int capacity;
    private final JdbcDecode.Reader reader;
    private final Read[] reads;
    private Batch.Builder batch;

    /**
     * The fill of {@code columns} (the plan's, the batch's own), read as {@code read} says (the plan's, but a column
     * the plan reads as its result reports it), from a result of metadata {@code m} answered by {@code connector}'s
     * driver, {@code capacity} rows a batch.
     */
    JdbcFill(List<ExecutionPlan.Column> columns, List<ExecutionPlan.Column> read, DatabaseConnector connector,
            ResultSetMetaData m, int capacity) throws SQLException {
        this.columns = List.copyOf(columns);
        this.capacity = capacity;
        this.reader = new JdbcDecode.Reader(read, connector.decoding());
        this.reads = new Read[columns.size()];
        DatabaseConnector.Decoding driver = connector.decoding();
        java.util.List<Batch.@com.legend.base.Nullable Unit> units = new java.util.ArrayList<>(columns.size());
        for (int i = 0; i < reads.length; i++) {
            // the i-th column at the i-th result column, as the decode reads it (JdbcDecode.Reader)
            int at = i + 1;
            ExecutionPlan.Column c = this.columns.get(i);
            Batch.Layout layout = Batch.layoutOf(c);
            int type = m.getColumnType(at);
            reads[i] = !read.get(i).equals(c) || !connector.typedCells() ? Read.DECODE
                    : read(c, layout, type, driver);
            units.add(layout != Batch.Layout.TIMESTAMP ? null
                    // a column the plan types a timestamp whose database answers another kind (a DATE, the decode's
                    // day) is held as the decode's carriers, nine digits: nanoseconds, as every answer was before
                    : type == Types.TIMESTAMP || type == Types.TIMESTAMP_WITH_TIMEZONE ? connector.timestampUnit(m, at)
                    : Batch.Unit.NANO);
        }
        this.units = java.util.Collections.unmodifiableList(units);
        this.batch = Batch.builder(this.columns, units, capacity);
    }

    /** Column {@code c}'s getter, where its decode is the getter's own value: its layout scalar, its slot's kind the
     *  JDBC type the result reports, and no decode quirk of {@code driver}'s in the way. */
    private static Read read(ExecutionPlan.Column c, Batch.Layout layout, int type, DatabaseConnector.Decoding driver) {
        String word = com.legend.result.RowDecode.slotWord(c.slot());
        return switch (layout) {
            // an integer the database holds (never a HUGEINT: decimal128): a long
            case INT64 -> (type == Types.BIGINT || type == Types.INTEGER || type == Types.SMALLINT
                    || type == Types.TINYINT) && !word.equals("HUGEINT") ? Read.LONG : Read.DECODE;
            // a double the database holds; a four-byte float is its value's shortest digits, the decode's (DuckDB
            // reports its four-byte FLOAT as JDBC's FLOAT: only DOUBLE is read as a double)
            case FLOAT64 -> type == Types.DOUBLE && word.equals("DOUBLE") ? Read.DOUBLE : Read.DECODE;
            case BOOL -> type == Types.BOOLEAN || type == Types.BIT ? Read.BOOLEAN : Read.DECODE;
            // the decode reads a text slot's cell as its text, whatever the database holds (Kind.TEXT); a text under
            // another slot is read by the slot's kind
            case UTF8 -> word.equals("VARCHAR") || word.equals("CHAR") || word.equals("TEXT") ? Read.TEXT
                    : Read.DECODE;
            // a decimal the database holds, from a driver that keeps its zeros (BigQuery's drops them: the decode's)
            case DECIMAL128 -> (type == Types.DECIMAL || type == Types.NUMERIC) && !word.equals("HUGEINT")
                    && !driver.dropsDecimalZeros() ? Read.DECIMAL : Read.DECODE;
            // a day or a timestamp re-read as java.time (BC-faithful), where the driver re-reads one (Decoding.javaTime)
            case DATE32 -> type == Types.DATE && driver.javaTime() ? Read.DAY : Read.DECODE;
            case TIMESTAMP -> type == Types.TIMESTAMP && word.equals("TIMESTAMP") && driver.javaTime() ? Read.TIMESTAMP
                    : Read.DECODE;
            case OBJECT, TAGGED -> Read.DECODE;
        };
    }

    /** The row {@code rs} stands on, written into the batch. */
    void row(ResultSet rs) throws SQLException {
        Batch.Builder b = batch;
        for (int i = 0; i < reads.length; i++) {
            int at = i + 1;
            switch (reads[i]) {
                case LONG -> {
                    long v = rs.getLong(at);
                    if (rs.wasNull()) {
                        b.setNull(i);
                    } else {
                        b.setLong(i, v);
                    }
                }
                case DOUBLE -> {
                    double v = rs.getDouble(at);
                    if (rs.wasNull()) {
                        b.setNull(i);
                    } else {
                        b.setDouble(i, v);
                    }
                }
                case BOOLEAN -> {
                    boolean v = rs.getBoolean(at);
                    if (rs.wasNull()) {
                        b.setNull(i);
                    } else {
                        b.setBoolean(i, v);
                    }
                }
                case TEXT -> b.set(i, rs.getString(at));
                case DECIMAL -> {
                    BigDecimal v = rs.getBigDecimal(at);
                    b.set(i, v);
                }
                case DAY -> {
                    LocalDate v = rs.getObject(at, LocalDate.class);
                    if (v == null) {
                        nullOrRefused(rs, i, LocalDate.class);
                    } else {
                        b.setDay(i, v);
                    }
                }
                case TIMESTAMP -> {
                    LocalDateTime v = rs.getObject(at, LocalDateTime.class);
                    if (v == null) {
                        nullOrRefused(rs, i, LocalDateTime.class);
                    } else {
                        b.setTimestamp(i, v);
                    }
                }
                case DECODE -> b.set(i, reader.cellAt(rs, i));
            }
        }
        b.endRow();
    }

    /** A re-read the driver answered with nothing: the cell's null, or refused where it is no SQL null (the decode's
     *  rule, {@link JdbcDecode}). */
    private void nullOrRefused(ResultSet rs, int i, Class<?> as) throws SQLException {
        if (!rs.wasNull()) {
            throw JdbcDecode.refused(columns.get(i), as);
        }
        batch.setNull(i);
    }

    /** Each timestamp column's unit, read from the result's metadata (null at every other column). */
    List<Batch.@com.legend.base.Nullable Unit> units() {
        return units;
    }

    /** Whether the batch holds its capacity. */
    boolean full() {
        return batch.full();
    }

    /** How many rows the batch holds. */
    int size() {
        return batch.size();
    }

    /** The batch, built; a new one begun. */
    Batch take() {
        Batch out = batch.build();
        batch = Batch.builder(columns, units, capacity);
        return out;
    }
}
