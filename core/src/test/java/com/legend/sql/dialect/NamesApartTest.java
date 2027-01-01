// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.sql.DialectCapability;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.testbackend.StorelessRuntime;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link NamesApart}: the statements of queries that hold two columns whose names differ only in case. What such queries answer
 *  on each database, {@code integration.NamesThatDifferInCaseTest} holds. */
class NamesApartTest {

    private static final String ROWS = "#TDS\n qty:Integer, QTY:Integer\n 5, 7\n 0, 9\n#";

    private static String statement(String query) {
        return Compiler.query(Compiler.compileModel(StorelessRuntime.with("", Databases.PLATFORM)), query)
                .executionPlan(StorelessRuntime.RUNTIME).answerSql().statement().replaceAll("\\s+", " ");
    }

    @Test
    void theSecondHasAnotherNameInsideTheStatementAndItsOwnInTheAnswer() {
        assertEquals("SELECT t0.qty AS qty, t0.QTY_2 AS QTY FROM ( SELECT _tds0.qty AS qty, _tds0.QTY_2 AS QTY_2 FROM (VALUES (5, 7),"
                + " (0, 9)) AS _tds0(qty, QTY_2) LIMIT 5 ) AS t0 WHERE t0.QTY_2 > 8", statement("|" + ROWS
                        + "->limit(5)->filter(x|$x.QTY > 8)"));
    }

    @Test
    void onADatabaseThatTellsThemApartTheyKeepTheirNames() {
        SqlQuery second = SqlSelect.starOf(new SqlSource.Subselect(columns("qty", "QTY").withLimit(5L), "t0", null)).withProjections(
                List.of(read("t0", "QTY", "QTY")));
        for (SqlDialect one : List.of(new DuckDb(), new SQLite(), new MariaDb(), new MySql(), new Trino())) {
            assertTrue(one.render(second).contains("QTY_2"), one.render(second));
        }
        for (SqlDialect two : List.of(new H2(), new Postgres(), new Snowflake(), new ClickHouse())) {
            assertFalse(two.render(second).contains("QTY_2"), two.render(second));
        }
    }

    /** SQLite's own passes give two sources one alias: a read is of the one in the innermost select around it. */
    @Test
    void aReadIsOfTheSourceInTheInnermostSelectAroundIt() {
        SqlSource both = new SqlSource.Subselect(columns("qty", "QTY"), "t0", null);
        SqlSource one = new SqlSource.Subselect(columns("QTY").withLimit(5L), "t0", null);
        SqlSelect inner = SqlSelect.starOf(one).withProjections(List.of(read("t0", "QTY", "QTY")));
        SqlSelect outer = SqlSelect.starOf(both).withProjections(List.of(read("t0", "QTY", "a"), new SqlSelect.Projection(
                new SqlExpr.ScalarSubquery(inner), "b", new OutputCol("b", SqlType.Scalar.INTEGER, true))));
        assertEquals("SELECT t0.QTY_2 AS a, (SELECT t0.QTY AS QTY FROM ( SELECT 1 AS QTY LIMIT 5 ) AS t0) AS b FROM ( SELECT 1"
                + " AS qty, 1 AS QTY_2 ) AS t0", new DuckDb().render(outer).replaceAll("\\s+", " "));
    }

    @Test
    void aStarLeavesOutTheColumnItWasToldTo() {
        SqlSelect rest = SqlSelect.starOf(new SqlSource.Subselect(columns("id", "qty", "QTY"), "t0", null)).withProjections(List.of(
                new SqlSelect.Projection(new SqlExpr.StarExcept("t0", List.of("QTY")), null, null), read("t0", "QTY", "k")));
        assertEquals("SELECT t0.id AS id, t0.qty AS qty, t0.QTY_2 AS k FROM ( SELECT 1 AS id, 1 AS qty, 1 AS QTY_2 ) AS t0",
                new DuckDb().render(rest).replaceAll("\\s+", " "));
    }

    /** DuckDB sorts by the last of two such labels, and MariaDB by the first. */
    @Test
    void distinctRowsAreSortedFromAbove_whereTwoOfTheirNamesDifferOnlyInCase() {
        assertEquals("SELECT __k0.c0 AS QTY, __k0.c1 AS qty FROM ( SELECT DISTINCT _tds0.b + ? AS c0, _tds0.a AS c1 FROM (VALUES (5, 9),"
                + " (6, 8)) AS _tds0(a, b) ) AS __k0 ORDER BY __k0.c0 NULLS LAST LIMIT 1", statement("{n: Integer[1]|#TDS\n a:Integer,"
                        + " b:Integer\n 5, 9\n 6, 8\n#->project(~[QTY: x|$x.b + $n, qty: x|$x.a])->distinct()->sort(~QTY->ascending())"
                        + "->limit(1)}"));
    }

    @Test
    void namesThatAreApartAreLeftAsTheyAre() {
        SqlQuery q = columns("qty", "other");
        assertSame(q, new NamesApart().rewriteRoot(q));
    }

    /** The names of a pivot's answer are the database's to give, and a recursion reads itself: neither is written with other
     *  names, and neither is answered wrong. */
    @Test
    void aPivotAndARecursionAreRefusedByName() {
        String cast = "->cast(@meta::pure::metamodel::relation::Relation<(";
        String keys = "#TDS\n k:String, v:Integer\n a, 5\n A, 0\n#";
        refused("a pivot of columns whose names differ only in case (QTY)", () -> statement("|" + ROWS + "->pivot(~qty, ~most: x|$x.QTY :"
                + " y|$y->sum())" + cast + "'5__|__most':Integer, '0__|__most':Integer)>)"));
        refused("a pivot on values that differ only in case (A)", () -> statement("|" + keys + "->pivot(~k, ~s: x|$x.v : y|$y->sum())" + cast
                + "'a__|__s':Integer, 'A__|__s':Integer)>)"));
        refused("a pivot of aggregates whose names differ only in case (S)", () -> statement("|" + keys + "->pivot(~k, ~[s: x|$x.v : y|"
                + "$y->sum(), S: x|$x.v : y|$y->count()])" + cast + "'a__|__s':Integer, 'a__|__S':Integer)>)"));
        // what it makes is not read here
        assertTrue(statement("|" + keys + "->pivot(~k, ~[s: x|1 : y|$y->sum(), S: x|1 : y|$y->count()])->select(~v)").contains("PIVOT"));
        SqlSelect one = columns("qty", "QTY");
        SqlQuery itself = new SqlWith(List.of(new SqlWith.Cte("r", new SqlUnion(List.of(one, SqlSelect.starOf(new SqlSource.Cte("r",
                "r0", one.outputs()))), true, one.outputs()))), SqlSelect.starOf(new SqlSource.Cte("r", "r1", one.outputs())), true);
        refused("a recursion of columns whose names differ only in case (QTY)", () -> new NamesApart().rewriteRoot(itself));
    }

    private static void refused(String why, Executable asked) {
        assertEquals(why + " reached a database that takes them for one", assertThrows(DialectCapability.class, asked).getMessage());
    }

    private static SqlSelect.Projection read(String table, String column, String label) {
        OutputCol of = new OutputCol(column, SqlType.Scalar.INTEGER, false);
        return new SqlSelect.Projection(SqlExpr.Column.of(table, of), label, of);
    }

    /** {@code SELECT 1 AS a, 1 AS b} */
    private static SqlSelect columns(String... names) {
        return SqlSelect.starOf(new SqlSource.Dual()).withProjections(Stream.of(names).map(n -> new SqlSelect.Projection(
                new SqlExpr.IntLit(1), n, new OutputCol(n, SqlType.Scalar.INTEGER, false))).toList());
    }
}
