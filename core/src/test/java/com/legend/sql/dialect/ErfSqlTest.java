// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.error.NotImplementedException;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.testbackend.StorelessRuntime;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What each database is sent for {@code erf}: its own function where it has one, once ({@link SqlFn#ERF}), and the
 * lowering's formula where it has none, its argument computed once.
 */
class ErfSqlTest {

    /** The bound between the formula's two pieces, written once a call. */
    private static final String FORMULA = "0\\.84375|8\\.4375E-1";

    private static String render(AnsiSqlRenderer dialect, SqlExpr argument) {
        return dialect.renderStatement(new SqlSelect(
                List.of(new SqlSelect.Projection(SqlExpr.Call.of(SqlFn.ERF, argument), "v",
                        new OutputCol("v", SqlType.Scalar.DOUBLE, true))),
                false, new SqlSource.Dual(), null, List.of(), null, null, List.of(), null, null, List.of())).sql();
    }

    private static String planned(DatabaseType type, String query) {
        String model = StorelessRuntime.declaring("", type, "specification: LocalH2 { };\n  auth: DefaultH2");
        return Compiler.query(Compiler.compileModel(model), query).executionPlan(StorelessRuntime.RUNTIME).answerSql()
                .statement();
    }

    private static int count(String pattern, String sql) {
        return (int) Pattern.compile(pattern).matcher(sql).results().count();
    }

    private static final SqlExpr COMPUTED = SqlExpr.Call.of(SqlFn.PLUS,
            SqlExpr.Column.of("t", "x", SqlType.Scalar.DOUBLE, true, OutputCol.Origin.DERIVED), new SqlExpr.FloatLit(12.345));

    @Test
    void theDatabasesFunctionIsCalledOnce() {
        String postgres = render(new Postgres(), COMPUTED);
        assertTrue(postgres.contains("erf("), postgres);
        assertEquals(1, count("12\\.345", postgres), postgres);
        String trino = render(new Trino(), COMPUTED);
        assertTrue(trino.contains("(2 * normal_cdf(0, 0.7071067811865475, CAST("), trino);
        assertEquals(1, count("12\\.345", trino), trino);
        // ClickHouse's erf takes no Decimal
        for (SqlExpr argument : List.of(COMPUTED, new SqlExpr.DecimalLit(new java.math.BigDecimal("12.345")))) {
            String clickHouse = render(new ClickHouse(), argument);
            assertTrue(clickHouse.contains("erf(toFloat64("), clickHouse);
            assertEquals(1, count("12\\.345", clickHouse), clickHouse);
        }
    }

    @Test
    void everyDatabaseComputesItOfAComputedValueWrittenOnce() {
        for (DatabaseType type : Databases.relational()) {
            boolean own = Databases.dialect(type).hasErf();
            String sql = planned(type, "|#TDS{id, x\n1, 0.5\n2, 7.25}#->extend(~z: r|($r.x * 1.75) - 12.345)"
                    + "->extend(~e: r|erf($r.z))->select(~[id, e])");
            assertEquals(own ? 1 : 0, count("(?i)\\b(erf|normal_cdf)\\(", sql), type.name() + ": " + sql);
            assertEquals(own ? 0 : 1, count(FORMULA, sql), type.name() + ": " + sql);
            assertEquals(1, count("12\\.345|1\\.2345E1", sql), type.name() + ": " + sql);
        }
    }

    /** Each {@code erf} of the last is the argument of the next: the text grows with their number, and does not double. */
    @Test
    void oneInsideAnotherAddsItsOwnFormula() {
        for (DatabaseType type : Databases.relational()) {
            String rows = "|#TDS{id, x\n1, 0.5}#->extend(~e: r|%s)->select(~[id, e])";
            int one = planned(type, rows.formatted("erf($r.x * 0.25)")).length();
            int three = planned(type, rows.formatted("erf(erf(erf($r.x * 0.25)))")).length();
            assertTrue(three < 4 * one, type.name() + ": " + one + " characters, then " + three);
        }
    }

    /** No rule moves a value that reads a query, so the formula reads it from a row of its own; one that reads its row too
     *  is a column of the step before. */
    @Test
    void aValueThatReadsAQueryIsReadOnce() {
        String sum = "#TDS{k\n1\n2}#->map(q|$q.k * 12.345)->sum()";
        String rows = "|#TDS{id\n1\n2}#->extend(~z: r|$r.id * " + sum + ")";
        for (DatabaseType type : Databases.relational()) {
            for (List<String> q : List.of(List.of("|" + sum, "|erf(" + sum + ")"),
                    List.of("{|let z = " + sum + "; $z;}", "{|let z = " + sum + "; erf($z);}"),
                    List.of("|#TDS{id\n1\n2}#->extend(~e: r|" + sum + ")", "|#TDS{id\n1\n2}#->extend(~e: r|erf(" + sum + "))"),
                    List.of(rows, rows + "->extend(~e: r|erf($r.z))"))) {
                String sql = planned(type, q.get(1));
                assertEquals(count("12\\.345|1\\.2345E1", planned(type, q.get(0))), count("12\\.345|1\\.2345E1", sql),
                        type.name() + ": " + sql);
            }
        }
    }

    @Test
    void aRandomDrawIsNeverReadTwice() {
        for (DatabaseType type : Databases.relational()) {
            for (String direct : List.of("|#TDS{id\n1\n2}#->extend(~e: r|erf(random() - 0.5))",
                    "|erf(#TDS{id\n1\n2}#->map(r|random())->sum())",
                    "|erf(#TDS{id\n1\n2}#->extend(~u: r|random())->map(r|$r.u)->max()->toOne())",
                    "{|let u = #TDS{id\n1\n2}#->map(r|random())->sum(); erf($u);}",
                    "|#TDS{id\n1\n2}#->extend(~e: r|erf(#TDS{k\n1\n2}#->map(q|random())->sum()))")) {
                if (Databases.dialect(type).hasErf()) {
                    planned(type, direct);
                } else {
                    NotImplementedException refused = assertThrows(NotImplementedException.class,
                            () -> planned(type, direct), type.name() + ": " + direct);
                    assertTrue(refused.getMessage().contains("draw it in a step before"), refused.getMessage());
                }
            }
            String drawn = planned(type, "|#TDS{id\n1\n2}#->extend(~u: r|random())->extend(~e: r|erf($r.u - 0.5))");
            String once = planned(type, "|#TDS{id\n1\n2}#->extend(~u: r|random())");
            assertEquals(count("(?i)rand", once), count("(?i)rand", drawn), type.name() + ": " + drawn);
        }
    }

    /**
     * H2 reads a literal with a decimal point as NUMERIC, and one NUMERIC operand makes the whole expression NUMERIC:
     * erf would be computed in decimal arithmetic. So every number of the formula is cast.
     */
    @Test
    void everyNumberOfTheFormulaIsADoubleOnH2() {
        String sql = planned(DatabaseType.H2, "|erf(0.5)");
        Pattern cast = Pattern.compile("CAST\\(-?[0-9][0-9.]*(?:E-?[0-9]+)? AS DOUBLE PRECISION\\)");
        assertTrue(cast.matcher(sql).results().count() > 30, sql);
        Matcher bare = Pattern.compile("[0-9]+\\.[0-9]+(?:E-?[0-9]+)?|[0-9]+E-?[0-9]+")
                .matcher(cast.matcher(sql).replaceAll("#"));
        assertFalse(bare.find(), () -> bare.group() + " is not cast in " + sql);
    }

    @Test
    void aDialectWithNoneIsNeverHandedOne() {
        assertThrows(IllegalStateException.class,
                () -> new H2().call(null, SqlExpr.Call.of(SqlFn.ERF, new SqlExpr.FloatLit(0.5)), 0));
    }
}
