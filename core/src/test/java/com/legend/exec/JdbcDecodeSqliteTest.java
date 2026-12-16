// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.ExecutionPlan;
import com.legend.model.ConnectionDefinition.DatabaseType;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SQLITE'S TYPED ROWS: SQLite types each CELL, not each column ({@code DatabaseConnector.Decoding.typesEachCell}), and
 * its driver's metadata describes the first row alone. So no column of it is read by a typed getter chosen from the
 * metadata: every cell is its carrier, checked by its slot's rule, whatever the rows before it held. The audit of the
 * serving path's phase 5 (2026-12-15, M1): the typed read answered a later REAL as 9223372036854775807 and a text as
 * 0 where the cell-by-cell read refused them by name, and the same rows answered differently by their order.
 */
class JdbcDecodeSqliteTest {

    private static final DatabaseType SQLITE = DatabaseType.SQLite;

    /** Rows of one column {@code v}, in the order written, read in that order (no table: a subquery's rows). */
    private static String rows(String... values) {
        StringBuilder sql = new StringBuilder("SELECT v FROM (");
        for (int i = 0; i < values.length; i++) {
            sql.append(i == 0 ? "" : " UNION ALL ").append("SELECT ").append(i).append(" AS k, ").append(values[i])
                    .append(" AS v");
        }
        return sql.append(") ORDER BY k").toString();
    }

    /** A product whose first row fits and whose second is past 64 bits: SQLite answers the second as a REAL. */
    @Test
    void anIntegerPastSixtyFourBitsIsRefusedByName_neverReadAsTheLargestLong() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            List<ExecutionPlan.Column> columns = List.of(JdbcDecodeCases.col("v", "Integer", "BIGINT"));
            assertEquals(List.of(List.of(6L)), JdbcDecodeCases.rows(c, SQLITE, rows("2 * 3"), columns));
            for (String sql : List.of(rows("2 * 3", "9223372036854775807 * 4"),
                    rows("9223372036854775807 * 4", "2 * 3"))) {
                IllegalStateException refused = assertThrows(IllegalStateException.class,
                        () -> JdbcDecodeCases.rows(c, SQLITE, sql, columns), sql);
                assertTrue(refused.getMessage().contains("column 'v' is declared Integer in slot BIGINT, and the"
                        + " driver's value, a java.lang.Double 3.6893488147419103E19, is not of that kind"),
                        refused.getMessage());
            }
        }
    }

    /** A column whose rows are not all of one type (ordinary in SQLite, where a column's declared type is an
     *  affinity): each cell is read for what it is, wherever it stands. */
    @Test
    void aCellThatIsNotOfItsColumnsTypeIsReadByItsSlotsRule_whereverItStands() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            List<ExecutionPlan.Column> integer = List.of(JdbcDecodeCases.col("v", "Integer", "BIGINT"));
            // a REAL after a row that holds an integer: refused, never truncated to 2
            IllegalStateException real = assertThrows(IllegalStateException.class,
                    () -> JdbcDecodeCases.rows(c, SQLITE, rows("2", "2.75"), integer));
            assertTrue(real.getMessage().contains("a java.lang.Double 2.75, is not of that kind"), real.getMessage());
            // a text that is no number: refused, never read as 0
            assertThrows(NumberFormatException.class,
                    () -> JdbcDecodeCases.rows(c, SQLITE, rows("2", "'abc'"), integer));
            List<ExecutionPlan.Column> floating = List.of(JdbcDecodeCases.col("v", "Float", "DOUBLE"));
            assertThrows(NumberFormatException.class,
                    () -> JdbcDecodeCases.rows(c, SQLITE, rows("1.5", "'abc'"), floating));
            // the rows that are of the column's type are read as before
            assertEquals(List.of(List.of(2L), List.of(9223372036854775807L)),
                    JdbcDecodeCases.rows(c, SQLITE, rows("2", "9223372036854775807"), integer));
            assertEquals(List.of(List.of(1.5), List.of(2.5), List.of(4.5)),
                    JdbcDecodeCases.rows(c, SQLITE, rows("1.5", "2.5", "4.5"), floating));
        }
    }
}
