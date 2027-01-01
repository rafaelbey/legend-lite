// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;

import java.util.List;
import java.util.Set;

/** A batch landed on Snowflake in Iceberg tables of its own catalog (docs/designs/2026-12-27-iceberg-tables.md): every
 *  dataset, every view and lite's record of batches. What a load keeps to itself, its turns and the tables its rows wait
 *  in, is as on any Snowflake. Where such a table would change a value without a word, the value is refused. */
final class SnowflakeIcebergLanding extends SnowflakeBatchLanding {

    /** What describing a table as an Iceberg one fails with where it is there and is none (091371). */
    private static final int NO_ICEBERG_TABLE = 91371;

    /** The times a nanosecond column of Iceberg's keeps: those a whole number of 64 bits counts from 1970. */
    private static final String FIRST = "1677-09-21 00:12:43.145224193";
    private static final String LAST = "2262-04-11 23:47:16.854775807";

    private final Snowflake iceberg = new Snowflake() {
        @Override
        protected String ddlMakesTable() {
            return "Create Iceberg Table ";
        }

        /** The third version of the format is the one that keeps documents and nanoseconds. */
        @Override
        protected String ddlTableOptions(SqlDdl.CreateTable ct) {
            return " CATALOG = 'SNOWFLAKE' ICEBERG_VERSION = 3";
        }

        /** An Iceberg table has whole numbers of 32 and of 64 bits, and a text of no length. */
        @Override
        protected String ddlType(SqlDdl.ColumnType t) {
            return switch (t) {
                case SqlDdl.ColumnType.Sized s -> "VARCHAR";
                case SqlDdl.ColumnType.Scaled s -> super.ddlType(t);
                case SqlDdl.ColumnType.Plain p -> switch (p.kind()) {
                    case SMALLINT, TINYINT -> "INTEGER";
                    case TIMESTAMP -> "TIMESTAMP_NTZ(6)";
                    case BIGINT, INTEGER, FLOAT, DOUBLE, REAL, BIT, DATE, TIME, TIMESTAMP_NS, TIMESTAMP_FINEST, JSON,
                            VARCHAR, OTHER, DISTINCT, ARRAY, OBJECT -> super.ddlType(t);
                };
            };
        }
    };

    @Override
    String kindOf(Deployed kept) {
        return kept instanceof Deployed.Turns ? super.kindOf(kept) : "ICEBERG TABLE";
    }

    @Override
    String describes(SqlDdl.CreateTable table) {
        return "DESC ICEBERG TABLE " + named(table);
    }

    @Override
    String undescribed(SqlDdl.CreateTable table, String otherwise) {
        return "IF (SQLCODE = " + NO_ICEBERG_TABLE + ") THEN SELECT " + raise(RaiseKind.TABLE_NOT_ICEBERG, told(table))
                + "; ELSE " + otherwise + "END IF; ";
    }

    @Override
    String making(SqlDdl.CreateTable table, String sorted) {
        return made(statement(iceberg.render(table)) + sorted);
    }

    @Override
    String adding(SqlDdl.CreateTable table, List<SqlDdl.Column> columns) {
        return adding("ALTER ICEBERG TABLE ", iceberg, table, columns);
    }

    @Override
    public boolean keepsFinerTimes() {
        return true;
    }

    /** {@inheritDoc} A text has no length there. */
    @Override
    public SqlDdl.CreateTable keeping(SqlDdl.CreateTable table, Set<String> finest) {
        return new SqlDdl.CreateTable(table.schema(), table.table(), table.quoting(), table.columns().stream().map(c ->
                new SqlDdl.Column(c.name(), c.declaredQuoted(), c.type() instanceof SqlDdl.ColumnType.Sized
                        ? new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.VARCHAR) : finest.contains(c.name())
                                ? new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.TIMESTAMP_NS) : c.type(), c.notNull(),
                        c.primaryKey())).toList(), table.temporary(), table.ifNotExists());
    }

    @Override
    public int secondDigits(SqlDdl.Column c) {
        return nanoseconds(c) ? 9 : 6;
    }

    @Override
    public String yearsKept(SqlDdl.Column c) {
        return nanoseconds(c) ? ", from " + FIRST + " to " + LAST : "";
    }

    @Override
    String holdsTime(SqlDdl.Column c, String value) {
        return nanoseconds(c) ? value + " BETWEEN " + time(FIRST) + " AND " + time(LAST)
                : super.holdsTime(c, value) + " AND CAST(" + value + " AS TIMESTAMP_NTZ(6)) = " + value;
    }

    @Override
    String times(SqlDdl.Column c) {
        return nanoseconds(c) ? "a time from " + FIRST + " to " + LAST
                : super.times(c) + " with at most six digits of a second";
    }

    @Override
    String keeps(String kept, SqlDdl.Column c) {
        String same = super.keeps(kept, c);
        return c.type() instanceof SqlDdl.ColumnType.Plain p && (p.kind() == SqlDdl.ColumnType.Kind.TIMESTAMP
                || p.kind() == SqlDdl.ColumnType.Kind.TIMESTAMP_NS) ? same + " AND (" + kept + " IS NULL OR "
                        + holdsTime(c, kept) + ")" : same;
    }

    /** {@inheritDoc} Here it is read. */
    @Override
    String describedKey() {
        return "\"primary key\"";
    }

    @Override
    String described(boolean keyed) {
        return keyed ? "Y" : "N";
    }

    @Override
    String described(SqlDdl.ColumnType type) {
        return type instanceof SqlDdl.ColumnType.Plain p ? switch (p.kind()) {
            case VARCHAR -> "VARCHAR(134217728)";
            case BIGINT -> "NUMBER(19,0)";
            case INTEGER, SMALLINT, TINYINT -> "NUMBER(10,0)";
            case TIMESTAMP -> "TIMESTAMP_NTZ(6)";
            case TIMESTAMP_NS -> "TIMESTAMP_NTZ(9)";
            case FLOAT, DOUBLE, REAL, BIT, DATE, JSON, TIME, TIMESTAMP_FINEST, OTHER, DISTINCT, ARRAY, OBJECT ->
                    super.described(type);
        } : super.described(type);
    }

    private static boolean nanoseconds(SqlDdl.Column c) {
        return c.type() instanceof SqlDdl.ColumnType.Plain p && p.kind() == SqlDdl.ColumnType.Kind.TIMESTAMP_NS;
    }
}
