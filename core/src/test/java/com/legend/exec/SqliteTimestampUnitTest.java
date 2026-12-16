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

/** Phase 5.1's spike of the serving path (2026-12-16, never merged), proof 5: what SQLite's driver reports of a timestamp
 *  column, and the unit its connector reads from it (DatabaseConnector#timestampUnit), each declared precision. */
final class SqliteTimestampUnitTest {

    @Test
    void theUnitIsReadFromWhatTheDriverReports() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement s = c.createStatement()) {
            // no precision stated, whatever the declared word: the decode reads the text to nine digits
            List<Batch.Unit> units = new ArrayList<>();
            try (ResultSet rs = s.executeQuery("SELECT CAST('2024-01-01 10:30:00.123456789' AS TIMESTAMP) AS A, '2024-01-01' AS B")) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    units.add(Connectors.of(com.legend.executionplan.DatabaseType.SQLite).timestampUnit(rs.getMetaData(), i));
                }
            }
            assertEquals(List.of(Batch.Unit.NANO, Batch.Unit.NANO), units);
        }
    }
}
