// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.ExecutionPlan;
import com.legend.values.PureDateLiteral;
import com.legend.values.PureTimeLiteral;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The typed seam's decode (docs/PLAN_AND_RESULT_MODEL_2026_10_18.md §3 and §4; the plan path program's step 7,
 * 2026-10-18): a JDBC session's typed rows, each cell read from the driver by the plan's column -- the slot first,
 * the Pure type where the slot is none -- as the one carrier the judges read. The cases are each database's own
 * ({@code JdbcDecodeDuckDbTest}, {@code JdbcDecodeH2Test}: the drivers hand the same kinds back in different Java
 * classes; split by database at main's merge, 2026-10-22); these are their columns and their read.
 */
final class JdbcDecodeCases {

    private JdbcDecodeCases() {
    }

    // (no written-precision fact: the decoders read none; it is the writers' -- CellText -- and ResultWritersTest's)
    static ExecutionPlan.Column col(String name, String type, String slot) {
        return new ExecutionPlan.Column(name, type, new ExecutionPlan.Multiplicity(1, 1), slot, null, null);
    }

    static ExecutionPlan.Column opt(String name, String type, String slot) {
        return new ExecutionPlan.Column(name, type, new ExecutionPlan.Multiplicity(0, 1), slot, null, null);
    }

    static ExecutionPlan.Column many(String name, String type, String slot) {
        return new ExecutionPlan.Column(name, type, new ExecutionPlan.Multiplicity(0, null), slot, null, null);
    }

    static List<List<Object>> rows(Connection c, com.legend.model.ConnectionDefinition.DatabaseType type, String sql,
            List<ExecutionPlan.Column> columns) throws Exception {
        JdbcStatements made = new JdbcStatements(c, new SessionState());
        return rows(() -> made, type, sql, columns, 3);
    }

    /** {@link #rows(Connection, com.legend.model.ConnectionDefinition.DatabaseType, String, List)} on a session's own
     *  statements: the read the product makes on it, whichever library reads its database (the serving path's
     *  phase 6, 2026-12-15: DuckDB's sessions are its C library's). */
    static List<List<Object>> rows(Sessions.Session session, com.legend.model.ConnectionDefinition.DatabaseType type,
            String sql, List<ExecutionPlan.Column> columns) throws Exception {
        return rows(session::statements, type, sql, columns, 3);
    }

    /** {@link #rows(Sessions.Session, com.legend.model.ConnectionDefinition.DatabaseType, String, List)} in batches
     *  of {@code capacity} rows: a capacity the database's own chunk fits in reads each chunk as one batch. */
    static List<List<Object>> rows(Sessions.Session session, com.legend.model.ConnectionDefinition.DatabaseType type,
            String sql, List<ExecutionPlan.Column> columns, int capacity) throws Exception {
        return rows(session::statements, type, sql, columns, capacity);
    }

    /** The read, on the statements {@code statements} gives inside the run (a session's are a run's alone). */
    private static List<List<Object>> rows(java.util.function.Supplier<Statements> statements,
            com.legend.model.ConnectionDefinition.DatabaseType type, String sql, List<ExecutionPlan.Column> columns,
            int capacity) throws Exception {
        List<List<Object>> out = new ArrayList<>();
        // checked against its database first, as the runner checks every session (the timestamp re-read is its fact)
        // the seam's acts are a run's (THE WALL's rule 3, 2026-11-06)
        try (var run = com.legend.base.RunScope.enter()) {
            Statements st = statements.get();
            st.check(new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(com.legend.planner.ConnectionPlans.type(type), null),
                    List.of(), List.of(), null, com.legend.testbackend.TestBackends.settings(type), null));
            // batches of three rows where no capacity is asked, so a read of more crosses a batch's end
            st.batches(com.legend.testbackend.Unplanned.sql(sql), List.of(), List.of(), columns, capacity, batch -> {
                for (int r = 0; r < batch.size(); r++) {
                    List<Object> cells = new ArrayList<>(batch.row(r));
                    for (int i = 0; i < cells.size(); i++) {
                        // a tagged column's cell with its tag: the batch keeps the two apart (TaggedCell)
                        if (cells.get(i) != null && com.legend.result.RowDecode.slotWord(columns.get(i).slot())
                                .equals("TAGGED")) {
                            cells.set(i, new com.legend.result.TaggedCell(batch.tag(r, i), cells.get(i)));
                        }
                    }
                    out.add(cells);
                }
            });
        }
        return out;
    }

    static List<Object> row(Connection c, com.legend.model.ConnectionDefinition.DatabaseType type, String sql,
            List<ExecutionPlan.Column> columns) throws Exception {
        List<List<Object>> rows = rows(c, type, sql, columns);
        assertEquals(1, rows.size(), sql);
        return rows.get(0);
    }

    /** {@link #row(Connection, com.legend.model.ConnectionDefinition.DatabaseType, String, List)} on a session. */
    static List<Object> row(Sessions.Session session, com.legend.model.ConnectionDefinition.DatabaseType type,
            String sql, List<ExecutionPlan.Column> columns) throws Exception {
        List<List<Object>> rows = rows(session, type, sql, columns);
        assertEquals(1, rows.size(), sql);
        return rows.get(0);
    }
}
