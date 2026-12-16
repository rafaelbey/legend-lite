// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.ExecutionPlan;
import com.legend.result.Batch;
import com.legend.result.ResultSink;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestSessions;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * PHASE 5.1'S SPIKE, PROOF 4 (docs/records/serving-path-5-1-batch-spike-2026-12-14/PROOF.md): a typed statement's rows
 * reach the sink as batches the JDBC session filled itself, a cell at a time into each column, and every cell reads
 * back as the carrier the row path's decode makes of it. The timestamp column's unit is the connector's rule (proof 5):
 * the default batch a session of cells makes is in nanoseconds, so a microsecond column shows the JDBC fill ran.
 */
final class JdbcBatchFillTest {

    private static ExecutionPlan.Column col(String name, String type, String slot) {
        return new ExecutionPlan.Column(name, type, new ExecutionPlan.Multiplicity(0, 1), slot, null, null);
    }

    private static final List<ExecutionPlan.Column> COLUMNS = List.of(
            col("I", "Integer", "BIGINT"),
            col("F", "Float", "DOUBLE"),
            col("B", "Boolean", "BOOLEAN"),
            col("S", "String", "VARCHAR"),
            col("D", "Decimal", "DECIMAL(18,2)"),
            col("DT", "StrictDate", "DATE"),
            col("TS", "DateTime", "TIMESTAMP"));

    private static String sql(DatabaseConnector connector) {
        String nulls = "SELECT CAST(NULL AS BIGINT), CAST(NULL AS DOUBLE), CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR(10)),"
                + " CAST(NULL AS DECIMAL(18,2)), CAST(NULL AS DATE), CAST(NULL AS TIMESTAMP)";
        String row = "SELECT CAST(%d AS BIGINT) AS I, CAST(%s AS DOUBLE) AS F, %s AS B, CAST('%s' AS VARCHAR(10)) AS S,"
                + " CAST(%s AS DECIMAL(18,2)) AS D, DATE '%s' AS DT, TIMESTAMP '%s' AS TS";
        if (!connector.typedCells()) {
            // a database whose cells carry their own storage class reads a date and a timestamp as their text
            row = row.replace("DATE '%s'", "'%s'").replace("TIMESTAMP '%s'", "'%s'");
        }
        return String.format(java.util.Locale.ROOT, row, 1, "1.5", "TRUE", "héllo", "12.30", "2024-01-02",
                "2024-01-01 10:30:00.123456") + " UNION ALL " + nulls + " UNION ALL "
                + String.format(java.util.Locale.ROOT, row, -7, "-0.25", "FALSE", "", "-0.01", "1969-12-31",
                        "1969-12-31 23:59:59");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.legend.testbackend.TestBackends#inProcess")
    void theSessionFillsTheBatchAndEveryCellIsTheDecodesCarrier(TestBackend backend) throws Exception {
        ExecutionPlan.Target target = new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(
                com.legend.planner.ConnectionPlans.type(backend.type()), null), List.of(), List.of(), null,
                com.legend.testbackend.TestBackends.settings(backend.type()), null);
        DatabaseConnector connector = Connectors.of(com.legend.planner.ConnectionPlans.type(backend.type()));
        String sql = sql(connector);
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new ExecutionPlan.TdsResult(
                ExecutionPlan.TdsResult.Shape.RELATION, COLUMNS, ExecutionPlan.Sql.of(sql, target)));
        List<Batch> batches = new ArrayList<>();
        List<List<Object>> decoded = new ArrayList<>();
        Batch.Unit[] reported = new Batch.Unit[1];
        try (Connection c = backend.open()) {
            PlanRunner.stream(plan, Map.of(), PlanSessions.acquired(TestSessions.over(c), target), new ResultSink() {
                @Override
                public void columns(List<ExecutionPlan.Column> columns) {
                    assertEquals(COLUMNS, columns);
                }

                @Override
                public void batch(Batch batch) {
                    batches.add(batch);
                }

                @Override
                public void end() {
                }
            }, java.util.UUID.randomUUID());
            // the row path's carriers, the decode's, of the same statement
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
                JdbcDecode.Reader reader = new JdbcDecode.Reader(COLUMNS, connector.decoding());
                java.sql.ResultSetMetaData m = rs.getMetaData();
                int type = m.getColumnType(7);
                reported[0] = type == java.sql.Types.TIMESTAMP || type == java.sql.Types.TIMESTAMP_WITH_TIMEZONE
                        ? connector.timestampUnit(m, 7) : Batch.Unit.NANO;
                while (rs.next()) {
                    decoded.add(reader.row(rs));
                }
            }
        }
        assertEquals(1, batches.size());
        Batch b = batches.get(0);
        List<List<Object>> filled = new ArrayList<>();
        for (int r = 0; r < b.size(); r++) {
            filled.add(b.row(r));
        }
        assertEquals(decoded, filled, "every cell is the decode's carrier");
        assertEquals(List.of(Batch.Layout.INT64, Batch.Layout.FLOAT64, Batch.Layout.BOOL, Batch.Layout.UTF8,
                Batch.Layout.DECIMAL128, Batch.Layout.DATE32, Batch.Layout.TIMESTAMP),
                java.util.stream.IntStream.range(0, b.width()).mapToObj(b::layout).toList());
        // the unit each driver gives, by its declared precision, is held by the tests named for each database
        // (DuckDbTimestampUnitTest, H2TimestampUnitTest, SqliteTimestampUnitTest): a test about every database names
        // none (DialectLeakRatchetTest's ban)
        assertEquals(reported[0], b.unit(6), "the timestamp column's unit is the connector's, read from the result");
        if (connector.typedCells()) {
            for (int k = 0; k < b.width(); k++) {
                assertFalse(b.held(k), "column " + COLUMNS.get(k).name() + " holds every cell in its layout");
            }
        }
    }
}
