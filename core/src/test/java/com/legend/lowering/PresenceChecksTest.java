// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** {@link PresenceChecks}: where the check that a joined row is there is left out. */
class PresenceChecksTest {

    private static final OutputCol ID = new OutputCol("id", SqlType.Scalar.BIGINT, false);
    private static final OutputCol FIRM = new OutputCol("firm", SqlType.Scalar.BIGINT, true);
    private static final OutputCol AGE = new OutputCol("age", SqlType.Scalar.BIGINT, true);
    private static final OutputCol NAME = new OutputCol("name", SqlType.Scalar.VARCHAR, true);
    private static final SqlExpr OLD = SqlExpr.Call.of(SqlFn.GREATER, col("p", AGE), new SqlExpr.IntLit(30));
    private static final SqlExpr GREETING = SqlExpr.Call.of(SqlFn.CONCAT, new SqlExpr.StringLit("Hi "), col("p", NAME));

    private static SqlExpr col(String table, OutputCol c) {
        return SqlExpr.Column.of(table, c);
    }

    private static SqlExpr where(OutputCol there, SqlExpr value) {
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.IS_NOT_NULL, col("p", there)), value)),
                new SqlExpr.NullLit(), SqlExpr.Case.Reason.USER);
    }

    /** {@code value} of each firm and each of its people, where it has some. */
    private static SqlSelect ofEach(SqlExpr value) {
        SqlSource firms = new SqlSource.Cte("firm", "f", List.of(ID));
        SqlSource people = new SqlSource.Cte("person", "p", List.of(FIRM, AGE, NAME));
        return SqlSelect.starOf(new SqlSource.Join(firms, people, SqlSource.Join.Kind.LEFT,
                SqlExpr.Call.of(SqlFn.EQUAL, col("p", FIRM), col("f", ID)))).withProjections(List.of(
                        new SqlSelect.Projection(value, "v", new OutputCol("v", SqlType.Scalar.VARCHAR, true))));
    }

    private static String sql(SqlQuery q) {
        return TestBackends.platform().dialect().render(PresenceChecks.lean(q)).replaceAll("\\s+", " ")
                .replace(" FROM firm AS f LEFT OUTER JOIN person AS p ON p.firm = f.id", " ...");
    }

    private static void stays(SqlQuery q) {
        assertSame(q, PresenceChecks.lean(q));
    }

    @Test
    void aValueThatIsNullWithoutTheRowNeedsNoCheck() {
        assertEquals("SELECT p.age > 30 AS v ...", sql(ofEach(where(FIRM, OLD))));
        assertEquals("SELECT p.name AS v ...", sql(ofEach(where(FIRM, col("p", NAME)))));
        assertEquals("SELECT CASE WHEN p.age > 30 THEN 'old' ELSE NULL END AS v ...", sql(ofEach(where(FIRM,
                new SqlExpr.Case(List.of(new SqlExpr.Case.When(OLD, new SqlExpr.StringLit("old"))),
                        new SqlExpr.NullLit(), SqlExpr.Case.Reason.USER)))));
    }

    @Test
    void aValueWorkedOutOfNothingKeepsItsCheck() {
        stays(ofEach(where(FIRM, GREETING)));
        stays(ofEach(where(FIRM, new SqlExpr.StringLit("a constant"))));
        stays(ofEach(where(FIRM, new SqlExpr.Case(List.of(new SqlExpr.Case.When(OLD, new SqlExpr.StringLit("old"))),
                new SqlExpr.StringLit("young"), SqlExpr.Case.Reason.USER))));
    }

    @Test
    void aCheckOfAColumnThatMayHoldNoValueInARowThatIsThereStays() {
        stays(ofEach(where(AGE, col("p", NAME))));
    }

    @Test
    void aCountOfAConstantCountsTheRowsThere() {
        assertEquals("SELECT COUNT(p.firm) AS v ...", sql(ofEach(SqlAgg.Reducer.of(SqlAgg.Fn.COUNT,
                where(FIRM, new SqlExpr.IntLit(1))))));
        stays(ofEach(SqlAgg.Reducer.of(SqlAgg.Fn.SUM, where(FIRM, new SqlExpr.IntLit(1)))));
    }

    @Test
    void rowsKeptForTheirValueAreThere() {
        SqlExpr checked = where(FIRM, GREETING);
        assertEquals("SELECT concat('Hi ', p.name) AS v ... WHERE p.firm IS NOT NULL",
                sql(ofEach(checked).withWhere(SqlExpr.Call.of(SqlFn.IS_NOT_NULL, checked))));
        assertEquals("SELECT f.id AS id, p.firm AS firm, p.age AS age, p.name AS name ... WHERE p.firm IS NOT NULL",
                sql(SqlSelect.starOf(Objects.requireNonNull(ofEach(checked).from()))
                        .withWhere(SqlExpr.Call.of(SqlFn.IS_NOT_NULL, checked))));
    }

    @Test
    void aNumberCastToAFloatIsThereWhereTheNumberIs() {
        SqlExpr checked = where(FIRM, new SqlExpr.Cast(col("p", AGE), SqlType.Scalar.DOUBLE, SqlExpr.Reason.OPERATOR));
        assertEquals("SELECT CAST(p.age AS DOUBLE) AS v ... WHERE p.age IS NOT NULL",
                sql(ofEach(checked).withWhere(SqlExpr.Call.of(SqlFn.IS_NOT_NULL, checked))));
    }

    @Test
    void aValueThatMayBeMissingIsCheckedToo() {
        SqlExpr checked = where(FIRM, new SqlExpr.Case(List.of(new SqlExpr.Case.When(OLD, col("p", NAME))),
                new SqlExpr.StringLit("young"), SqlExpr.Case.Reason.USER));
        String value = "CASE WHEN p.age > 30 THEN p.name ELSE 'young' END";
        assertEquals("SELECT " + value + " AS v ... WHERE p.firm IS NOT NULL AND " + value + " IS NOT NULL",
                sql(ofEach(checked).withWhere(SqlExpr.Call.of(SqlFn.IS_NOT_NULL, checked))));
    }
}
