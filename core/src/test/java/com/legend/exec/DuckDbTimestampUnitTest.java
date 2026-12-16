// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.result.Batch;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Phase 5.1's spike of the serving path (2026-12-16, never merged), proof 5: what DuckDB's driver reports of a timestamp
 *  column, and the unit its connector reads from it (DatabaseConnector#timestampUnit), each declared precision. */
final class DuckDbTimestampUnitTest {

    @Test
    void theUnitIsReadFromWhatTheDriverReports() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:"); Statement s = c.createStatement()) {
            // every timestamp reports scale 0: the unit is in the type's name alone (the probe, 2026-12-16)
            List<Batch.Unit> units = new ArrayList<>();
            try (ResultSet rs = s.executeQuery("SELECT TIMESTAMP '2024-01-01 10:30:00.123456' AS a, CAST(TIMESTAMP '2024-01-01' AS TIMESTAMP_S) AS b, CAST(TIMESTAMP '2024-01-01' AS TIMESTAMP_MS) AS c, CAST(TIMESTAMP '2024-01-01' AS TIMESTAMP_NS) AS d, CAST(TIMESTAMP '2024-01-01' AS TIMESTAMPTZ) AS e")) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    units.add(Connectors.of(com.legend.executionplan.DatabaseType.DuckDB).timestampUnit(rs.getMetaData(), i));
                }
            }
            assertEquals(List.of(Batch.Unit.MICRO, Batch.Unit.SECOND, Batch.Unit.MILLI, Batch.Unit.NANO, Batch.Unit.MICRO), units);
        }
    }
}
