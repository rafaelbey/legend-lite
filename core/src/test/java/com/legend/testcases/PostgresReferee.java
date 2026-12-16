// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testcases;

import com.legend.exec.Sessions;
import com.legend.testbackend.TestSessions;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * POSTGRES ANSWERING FOR ITSELF, by its own driver: the referee the Postgres lanes check their recorded answers
 * against. A statement is sent as written and read as upstream's {@code DirectPostgresRunner} reads one (labels,
 * {@code getObject} cells, a refusal's SQLState and first line), never through the product under test: the answer a
 * lane judges lite by must not be read by lite.
 *
 * <p>It holds JDBC by design, one of the tests' contract's named holders (the tests' contract, T, 2026-12-15: a test
 * holds a product session; the referees and the JDBC implementation's own tests are the list). A test hands it its
 * session ({@link #on}) and it answers on the connection beneath, so a case's own transaction
 * ({@code TestSessions.begin}) covers the referee's statement and the product's alike, as when the test held the
 * connection itself. Upstream's fixture on the same database is {@link PostgresSeed}.
 */
public final class PostgresReferee {

    private final Connection pg;

    private PostgresReferee(Connection pg) {
        this.pg = pg;
    }

    /** The referee on {@code session}'s own connection: a session a test backend opened on Postgres. */
    public static PostgresReferee on(Sessions.Session session) {
        return new PostgresReferee(TestSessions.connectionOf(session));
    }

    /** What Postgres answers {@code sql}: its rows, or its error. */
    public SqlParity.Answer answer(String sql) {
        try (Statement s = pg.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            return new SqlParity.Rows(Psql.grid(rs));
        } catch (SQLException e) {
            return rejected(e);
        }
    }

    /** What Postgres answers {@code sql}, a statement that writes a table: its count of rows (one column,
     *  {@code count}), the rows it returns (RETURNING), or its error; a failed statement leaves the transaction to its
     *  rollback. */
    public SqlParity.Answer written(String sql) {
        try (Statement s = pg.createStatement()) {
            if (s.execute(sql)) {
                // (RETURNING: the rows it returns)
                try (ResultSet rs = s.getResultSet()) {
                    return new SqlParity.Rows(Psql.grid(rs));
                }
            }
            long count = s.getLargeUpdateCount();
            return new SqlParity.Rows(new SqlParity.Grid(List.of("count"), List.of(List.of((Object) count))));
        } catch (SQLException e) {
            return rejected(e);
        }
    }

    private static SqlParity.Rejected rejected(SQLException e) {
        String message = e.getMessage() == null ? "" : e.getMessage().split("\n")[0];
        return new SqlParity.Rejected(e.getSQLState() == null ? "" : e.getSQLState(), message);
    }

    /** A query's labels and its cells as the driver's own objects ({@code getObject}), a refusal thrown as the
     *  driver's. */
    public record Objects(List<String> columns, List<List<Object>> rows) {
    }

    /** What Postgres answers {@code sql}, each cell the driver's own object. */
    public Objects objects(String sql) throws SQLException {
        try (Statement s = pg.createStatement(); ResultSet r = s.executeQuery(sql)) {
            int n = r.getMetaData().getColumnCount();
            List<String> columns = new ArrayList<>();
            for (int i = 1; i <= n; i++) {
                columns.add(r.getMetaData().getColumnLabel(i));
            }
            List<List<Object>> rows = new ArrayList<>();
            while (r.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    row.add(r.getObject(i));
                }
                rows.add(row);
            }
            return new Objects(columns, rows);
        }
    }
}
