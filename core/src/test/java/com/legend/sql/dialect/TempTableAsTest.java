// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;


import com.legend.sql.DialectCapability;

import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.exec.Sessions;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testbackend.TestSessions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two statements the test-data generator writes through its session's dialect (the dialect program's Phase 3, the PR
 * audit of 2026-10-16): a temporary table from a query ({@link SqlDml.CreateTempTableAs}), spelled where the
 * generator's sessions run it and refused by every other dialect; and a query on one line
 * ({@link SqlDialect#renderInline}), as the engine compares a trail with its newlines removed.
 */
class TempTableAsTest {

    private static SqlSelect values(String... texts) {
        List<SqlSelect.Projection> ps = new java.util.ArrayList<>();
        for (int i = 0; i < texts.length; i++) {
            ps.add(new SqlSelect.Projection(new SqlExpr.StringLit(texts[i]), "v" + i, null));
        }
        return SqlSelect.starOf(new SqlSource.Dual()).withProjections(ps);
    }

    @Test
    void theGeneratorsSessionsHoldAQuerysRowsInATemporaryTable() throws Exception {
        for (var db : List.<Map.Entry<SqlDialect, DatabaseType>>of(Map.entry(new H2(), DatabaseType.H2),
                Map.entry(new DuckDb(), DatabaseType.DuckDB),
                Map.entry(new SQLite(), DatabaseType.SQLite))) {
            SqlDialect d = db.getKey();
            String name = d.getClass().getSimpleName();
            try (Sessions.Session c = TestBackends.bare(db.getValue()); Fixture st = Fixture.on(c)) {
                String create = d.render(new SqlDml.CreateTempTableAs("tdg_t", values("a")));
                assertTrue(create.startsWith("CREATE TEMPORARY TABLE tdg_t AS "), name + ": " + create);
                st.execute(create);
                try (Fixture.Read rs = st.read("SELECT * FROM tdg_t")) {
                    assertTrue(rs.next(), name);
                    assertEquals("a", rs.text(1), name);
                    assertFalse(rs.next(), name);
                }
            }
        }
    }

    /** Postgres spells it too (the writes design's leg 6, 2026-10-19: a Cypher statement's staged rows, its run measured
     *  on the embedded Postgres 16 by //core:cypher_parity_postgres_test), the table's name as a query reads a bare
     *  name: folded (PR #67's review, 2026-10-22: {@code "legend_stage_rowsA"} was made, {@code legend_stage_rowsa}
     *  read). */
    @Test
    void postgresSpellsItToo() {
        String create = new Postgres().render(new SqlDml.CreateTempTableAs("tdg_t", values("a")));
        assertEquals("CREATE TEMPORARY TABLE tdg_t AS SELECT 'a' AS \"v0\";", create);
        String staged = new Postgres().render(SqlDml.CreateTempTableAs.staged("legend_stage_rowsA", values("a"),
                List.of("v0")));
        assertEquals("CREATE TEMPORARY TABLE legend_stage_rowsa (\"v0\") AS SELECT 'a' AS \"v0\";", staged);
        assertEquals("legend_stage_rowsa", new Postgres().tableName("legend_stage_rowsA",
                com.legend.sql.NameQuoting.BARE), "the name a query reads");
    }

    /** A program's staged rows on H2 are its transaction's (PR #67's review, 2026-10-22, measured on H2 2.1.214):
     *  made without committing what the program wrote before them, seen by no other session, and gone when the
     *  transaction ends, committed or rolled back, with no DROP (which would commit). */
    @Test
    void h2StagesRowsInTheProgramsTransaction() throws Exception {
        for (H2 d : List.of(new H2())) {
            String name = d.getClass().getSimpleName();
            assertTrue(d.dropsStagedTablesWithTheirTransaction(), name);
            String database = "staged_" + name;
            try (Sessions.Session c = TestBackends.bareH2(database); Sessions.Session other = TestBackends.bareH2(database);
                    Fixture st = Fixture.on(c); Fixture o = Fixture.on(other)) {
                st.execute("CREATE TABLE T (ID INTEGER)");
                TestSessions.begin(c);
                st.execute("INSERT INTO T VALUES (1)");
                String create = d.render(SqlDml.CreateTempTableAs.staged("legend_stage_s", values("a"),
                        List.of("v0")));
                assertTrue(create.startsWith("CREATE LOCAL TEMPORARY TABLE legend_stage_s ON COMMIT DROP"
                        + " TRANSACTIONAL AS "), name + ": " + create);
                st.execute(create);
                try (Fixture.Read rs = st.read("SELECT * FROM legend_stage_s")) {
                    assertTrue(rs.next(), name);
                }
                assertEquals(0L, o.value("SELECT count(*) FROM T"),
                        name + ": the staged table committed the program's write");
                assertThrows(com.legend.error.DataError.class, () -> o.read("SELECT * FROM legend_stage_s"), name);
                TestSessions.rollback(c);
                assertEquals(0L, st.value("SELECT count(*) FROM T"), name);
                assertThrows(com.legend.error.DataError.class, () -> st.read("SELECT * FROM legend_stage_s"),
                        name + ": the staged table outlived its transaction");
            }
        }
    }

    @Test
    void everyOtherDialectRefusesIt() {
        for (SqlDialect d : List.<SqlDialect>of(new MariaDb(), new MySql(), new Trino(),
                new Snowflake(), new Databricks(), new BigQuery())) {
            DialectCapability refusal = assertThrows(DialectCapability.class,
                    () -> d.render(new SqlDml.CreateTempTableAs("tdg_t", values("a"))), d.getClass().getSimpleName());
            assertTrue(refusal.getMessage().contains(d.getClass().getSimpleName()), refusal.getMessage());
        }
    }

    /** ClickHouse's own (2026-11-07, docs/TS_DECISIONS_2026_11_07.md item 9b: a statement's shared relations staged,
     *  measured on the documents' examples): a Memory table of the HTTP session. */
    @Test
    void clickHousesIsAMemoryTableOfTheSession() {
        String sql = new ClickHouse().render(new SqlDml.CreateTempTableAs("tdg_t", values("a")));
        assertTrue(sql.startsWith("CREATE TEMPORARY TABLE \"tdg_t\" ENGINE = Memory AS "), sql);
    }

    /** One line, a literal's own newline kept: only the layout's newlines go. */
    @Test
    void aQueryOnOneLine() {
        // a LIMIT keeps the subselect a level of its own on every dialect (SelectMerge merges a plain one, 2026-11-04)
        SqlSelect inner = values("a\nb", "c").withLimit(1L);
        SqlSelect outer = SqlSelect.starOf(new SqlSource.Subselect(inner, "s", null));
        for (SqlDialect d : List.<SqlDialect>of(new DuckDb(), new H2(), new SQLite(), new Postgres())) {
            String name = d.getClass().getSimpleName();
            String laidOut = d.render(outer);
            String inline = d.renderInline(outer);
            assertTrue(laidOut.replace("'a\nb'", "").contains("\n"), name + " lays a subquery out: " + laidOut);
            assertTrue(inline.contains("'a\nb'"), name + ": " + inline);
            assertFalse(inline.replace("'a\nb'", "").contains("\n"), name + ": " + inline);
            // and the next render lays out again
            assertEquals(laidOut, d.render(outer), name);
        }
    }
}
