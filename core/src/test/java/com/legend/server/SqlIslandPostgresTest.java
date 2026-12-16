// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.testing.Lean;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testcases.PostgresReferee;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackends;
import com.legend.testcases.SqlIslandCases;
import com.legend.testing.EmbeddedPostgres;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The {@code #SQL{...}#} cases on a REAL Postgres (docs/LEGEND_SQL_STUDY_2026_10_11.md §3): Postgres is the spec, so
 * each case's recorded answer must be Postgres's own (run as plain SQL), and the island must give the same rows when
 * legend-lite lowers it through the Postgres dialect. Its own target ({@code //core:sql_island_postgres_test}), as
 * {@code PostgresArmTest}: it needs the embedded Postgres in its runfiles.
 */
class SqlIslandPostgresTest {

    private static String model;

    @BeforeAll
    static void seed() throws SQLException {
        EmbeddedPostgres pg = EmbeddedPostgres.shared();
        try (Sessions.Session admin = TestBackends.of(DatabaseType.Postgres).openSession();
                Fixture s = Fixture.on(admin)) {
            // a connection with auth: Test logs in as the operating-system account (PostgresArmTest): it needs a
            // login role, and it reads the table
            String account = "\"" + System.getProperty("user.name").replace("\"", "\"\"") + "\"";
            if (s.readBound("SELECT 1 FROM pg_roles WHERE rolname = ?", System.getProperty("user.name")).rows()
                    .isEmpty()) {
                s.execute("CREATE ROLE " + account + " LOGIN");
            }
            {
                s.execute("DROP TABLE IF EXISTS EMP");
                s.execute(SqlIslandCases.table(TestBackends.of(DatabaseType.Postgres)));
                s.execute("INSERT INTO EMP VALUES " + SqlIslandCases.ROWS);
                s.execute("GRANT SELECT ON EMP TO " + account);
            }
        }
        model = SqlIslandCases.model(String.format(Locale.ROOT, "type: Postgres;\n specification: Static {"
                + " host: '127.0.0.1'; port: %d; name: 'postgres'; };\n auth: Test;", pg.port()));
    }

    static Stream<Arguments> cases() {
        return SqlIslandCases.CASES.stream().map(c -> Arguments.of(c.sql(), c));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theRecordedAnswerIsPostgres(String sql, SqlIslandCases.Case c) throws SQLException {
        try (Sessions.Session pg = TestBackends.of(DatabaseType.Postgres).openSession()) {
            // Postgres answering for itself, by its own driver
            PostgresReferee.Objects answered = PostgresReferee.on(pg).objects(c.plain());
            List<List<String>> rows = new ArrayList<>();
            for (List<Object> cells : answered.rows()) {
                List<String> row = new ArrayList<>();
                for (Object cell : cells) {
                    row.add(SqlIslandCases.cell(cell));
                }
                rows.add(row);
            }
            assertEquals(c.columns(), answered.columns(), sql);
            assertRows(c, rows);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theIslandThroughThePostgresDialectAgrees(String sql, SqlIslandCases.Case c) throws SQLException {
        try (Sessions.Session pg = TestBackends.of(DatabaseType.Postgres).openSession()) {
            var result = Lean.run(model, c.island(), SqlIslandCases.RUNTIME, pg);
            List<List<String>> rows = new ArrayList<>();
            for (var row : result.rows()) {
                List<String> cells = new ArrayList<>();
                for (Object value : row) {
                    cells.add(SqlIslandCases.cell(value));
                }
                rows.add(cells);
            }
            assertEquals(c.columns(), result.columns().stream().map(col -> col.name()).toList(), sql);
            assertRows(c, rows);
        }
    }

    private static void assertRows(SqlIslandCases.Case c, List<List<String>> rows) {
        if (c.ordered()) {
            assertEquals(c.rows(), rows, c.sql());
        } else {
            assertEquals(c.rows().stream().map(Object::toString).sorted().toList(),
                    rows.stream().map(Object::toString).sorted().toList(), c.sql());
        }
    }
}
