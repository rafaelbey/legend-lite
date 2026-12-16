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

/** Phase 5.1's spike of the serving path (2026-12-16, never merged), proof 5: what H2's driver reports of a timestamp
 *  column, and the unit its connector reads from it (DatabaseConnector#timestampUnit), each declared precision. */
final class H2TimestampUnitTest {

    @Test
    void theUnitIsReadFromWhatTheDriverReports() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:"); Statement s = c.createStatement()) {
            // a column of each declared precision, as a cast states it (no table written: the fixture census)
            List<Batch.Unit> units = new ArrayList<>();
            try (ResultSet rs = s.executeQuery("SELECT CAST(NULL AS TIMESTAMP) AS A, CAST(NULL AS TIMESTAMP(0)) AS B, CAST(NULL AS TIMESTAMP(3)) AS C,"
                    + " CAST(NULL AS TIMESTAMP(9)) AS D, TIMESTAMP '2024-01-01 10:30:00' AS E")) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    units.add(Connectors.of(com.legend.executionplan.DatabaseType.H2).timestampUnit(rs.getMetaData(), i));
                }
            }
            assertEquals(List.of(Batch.Unit.MICRO, Batch.Unit.SECOND, Batch.Unit.MILLI, Batch.Unit.NANO, Batch.Unit.NANO), units);
        }
    }
}
