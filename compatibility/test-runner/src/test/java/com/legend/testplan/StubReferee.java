// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.testplan;

import com.legend.executionplan.ExecutionPlan;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** The referee of the engine-text witnesses: the golden replayed on the body's OWN connection (the texts the
 *  witnesses use run on every in-process backend), its rows against ours as sorted text multisets -- a test
 *  double of the SPI, not the harness's comparison policy (spec's {@code ReplayReferee}); a golden the connection
 *  refuses is a decline. The generator's fetch entries are not exercised by any witness here. A referee: the
 *  database answering by its own driver, as the SPI's rows are (JDBC's objects and type codes), so it holds the
 *  connection beneath the session (its own file since phase 4.4, 2026-12-15: {@code BodyRouterParityTest}'s own
 *  class until then). */
final class StubReferee implements com.legend.compat.SqlReplayReferee {
    /** The body's session, and the JDBC connection beneath it: none where its database is read through a library
     *  of its own (DuckDB's C library, the serving path's phase 6, 2026-12-15), where the golden is replayed on the
     *  connection beneath it by the test side, its cells the database's own text
     *  ({@code TestSessions.refereeTexts}). */
    private final com.legend.exec.Sessions.Session session;
    private final @com.legend.base.Nullable Connection c;

    private StubReferee(com.legend.exec.Sessions.Session session, @com.legend.base.Nullable Connection c) {
        this.session = session;
        this.c = c;
    }

    /** The stub over the body's own session: the connection beneath it, asked of the test side. */
    static StubReferee on(com.legend.exec.Sessions.Session session) {
        return new StubReferee(session, com.legend.testbackend.TestSessions.onJdbc(session)
                ? com.legend.testbackend.TestSessions.connectionOf(session) : null);
    }

    @Override
    public RefereeRows rows(String sql) {
        if (c == null) {
            // (no witness here asks the generator's fetch entries: the class's note)
            throw new IllegalStateException("the stub referee's typed rows are a JDBC driver's objects and type"
                    + " codes: this session has no JDBC connection beneath it");
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            List<String> labels = new ArrayList<>();
            List<Integer> types = new ArrayList<>();
            for (int i = 1; i <= n; i++) {
                labels.add(rs.getMetaData().getColumnLabel(i));
                types.add(rs.getMetaData().getColumnType(i));
            }
            List<List<Object>> rows = new ArrayList<>();
            while (rs.next()) {
                List<Object> cells = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    cells.add(rs.getObject(i));
                }
                rows.add(cells);
            }
            return new RefereeRows(labels, types, rows);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    @Override
    public RowVerdict verify(ExecutionPlan.Target on, String goldenSql, com.legend.testexecutionplan.TypedSide ours,
            @com.legend.base.Nullable String mappingFqn, @com.legend.base.Nullable String rootClassFqn,
            ReplayFacts facts, com.legend.compat.Appeal.Enums enums) {
        List<String> golden = new ArrayList<>();
        if (c == null) {
            try {
                for (List<String> row : com.legend.testbackend.TestSessions.refereeTexts(session, goldenSql)) {
                    List<String> cells = new ArrayList<>();
                    for (String cell : row) {
                        cells.add(String.valueOf(cell));
                    }
                    golden.add(String.join("|", cells));
                }
            } catch (com.legend.error.DataError e) {
                return RowVerdict.declined("golden execution: " + e.getMessage());
            }
            return compared(golden, ours);
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(goldenSql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<String> cells = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    cells.add(String.valueOf(rs.getObject(i)));
                }
                golden.add(String.join("|", cells));
            }
        } catch (java.sql.SQLException e) {
            return RowVerdict.declined("golden execution: " + e.getMessage());
        }
        return compared(golden, ours);
    }

    private static RowVerdict compared(List<String> golden, com.legend.testexecutionplan.TypedSide ours) {
        List<String> mine = new ArrayList<>();
        for (com.legend.testexecutionplan.Row r : ours.rows()) {
            List<String> cells = new ArrayList<>();
            for (Object v : r.values()) {
                cells.add(String.valueOf(v));
            }
            mine.add(String.join("|", cells));
        }
        java.util.Collections.sort(golden);
        java.util.Collections.sort(mine);
        return golden.equals(mine) ? RowVerdict.match()
                : RowVerdict.diverged("golden rows " + golden + ", ours " + mine);
    }
}
