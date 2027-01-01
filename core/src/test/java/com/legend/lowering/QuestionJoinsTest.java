// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.sql.Conditions;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** {@link QuestionJoins}: which questions become a join, and that those of the same rows are one. */
class QuestionJoinsTest {

    private static final OutputCol ID = new OutputCol("id", SqlType.Scalar.BIGINT, false);
    private static final OutputCol FIRM = new OutputCol("firm", SqlType.Scalar.BIGINT, true);
    private static final OutputCol AGE = new OutputCol("age", SqlType.Scalar.BIGINT, true);
    private static final OutputCol TOWN = new OutputCol("town", SqlType.Scalar.VARCHAR, true);
    private static final SqlSource FIRMS = new SqlSource.Cte("firm", "f", List.of(ID, TOWN));

    private static SqlExpr col(String table, OutputCol c) {
        return SqlExpr.Column.of(table, c);
    }

    private static SqlExpr same(SqlExpr a, SqlExpr b) {
        return SqlExpr.Call.of(SqlFn.EQUAL, a, b);
    }

    private static SqlExpr sum(String people) {
        return SqlAgg.Reducer.of(SqlAgg.Fn.SUM, col(people, AGE));
    }

    /** {@code value} of the people of a firm, those {@code kept}. */
    private static SqlExpr ofPeople(String people, SqlExpr value, SqlExpr... kept) {
        List<SqlExpr> all = new ArrayList<>(List.of(same(col(people, FIRM), col("f", ID))));
        all.addAll(List.of(kept));
        return new SqlExpr.ScalarSubquery(SqlSelect.starOf(new SqlSource.Cte("person", people, List.of(FIRM, AGE, TOWN)))
                .withProjections(List.of(as(value, "agg"))).withWhere(Conditions.allOf(all.toArray(SqlExpr[]::new))));
    }

    private static SqlSelect.Projection as(SqlExpr value, String name) {
        return new SqlSelect.Projection(value, name, new OutputCol(name, SqlType.Scalar.BIGINT, true));
    }

    private static SqlSelect firms(SqlExpr... columns) {
        List<SqlSelect.Projection> out = new ArrayList<>();
        for (SqlExpr c : columns) {
            out.add(as(c, "c" + out.size()));
        }
        return SqlSelect.starOf(FIRMS).withProjections(out);
    }

    private static SqlQuery joined(SqlQuery q) {
        int[] n = {0};
        return QuestionJoins.of(q, Set.of("p", "p2"), () -> "j" + n[0]++);
    }

    private static String sql(SqlQuery q) {
        return TestBackends.platform().dialect().render(joined(q)).replaceAll("\\s+", " ").replace("( SELECT", "(SELECT")
                .replace(" ) AS ", ") AS ");
    }

    private static void stays(SqlQuery q) {
        assertSame(q, joined(q));
    }

    @Test
    void theQuestionsOfTheSameRowsAreOneJoin() {
        assertEquals("SELECT j0.agg AS c0, coalesce(j0.agg_1, 0) AS c1, j0.agg AS c2 FROM firm AS f"
                + " LEFT OUTER JOIN (SELECT p.firm, SUM(p.age) AS agg, COUNT(*) AS agg_1 FROM person AS p"
                + " GROUP BY p.firm) AS j0 ON j0.firm = f.id",
                sql(firms(ofPeople("p", sum("p")), ofPeople("p2", SqlAgg.Reducer.of(SqlAgg.Fn.COUNT)),
                        ofPeople("p2", sum("p2")))));
    }

    @Test
    void theQuestionsOfOtherRowsAreAnotherJoin() {
        SqlExpr inRome = same(col("p", TOWN), new SqlExpr.StringLit("Rome"));
        SqlExpr ofItsTown = same(col("p", TOWN), col("f", TOWN));
        assertEquals("SELECT j0.agg AS c0, j1.agg AS c1, j2.agg AS c2 FROM firm AS f"
                + " LEFT OUTER JOIN (SELECT p.firm, SUM(p.age) AS agg FROM person AS p"
                + " GROUP BY p.firm) AS j0 ON j0.firm = f.id"
                + " LEFT OUTER JOIN (SELECT p.firm, SUM(p.age) AS agg FROM person AS p WHERE p.town = 'Rome'"
                + " GROUP BY p.firm) AS j1 ON j1.firm = f.id"
                + " LEFT OUTER JOIN (SELECT p.firm, p.town, SUM(p.age) AS agg FROM person AS p"
                + " GROUP BY p.firm, p.town) AS j2 ON j2.firm = f.id AND j2.town = f.town",
                sql(firms(ofPeople("p", sum("p")), ofPeople("p", sum("p"), inRome), ofPeople("p", sum("p"), ofItsTown))));
    }

    @Test
    void aGroupAsksOfEachOfItsRows() {
        SqlExpr count = ofPeople("p", SqlAgg.Reducer.of(SqlAgg.Fn.COUNT));
        assertEquals("SELECT coalesce(j0.agg, 0) AS c0, SUM(j0.agg_1) AS c1 FROM firm AS f"
                + " LEFT OUTER JOIN (SELECT p.firm, COUNT(*) AS agg, SUM(p.age) AS agg_1 FROM person AS p"
                + " GROUP BY p.firm) AS j0 ON j0.firm = f.id GROUP BY coalesce(j0.agg, 0)",
                sql(firms(count, SqlAgg.Reducer.of(SqlAgg.Fn.SUM, ofPeople("p", sum("p")))).withGroupBy(List.of(count))));
    }

    @Test
    void everyColumnIsStillTheRowsOwn() {
        assertEquals("SELECT f.id AS id, f.town AS town FROM firm AS f LEFT OUTER JOIN (SELECT p.firm, SUM(p.age) AS agg FROM person AS p"
                + " GROUP BY p.firm) AS j0 ON j0.firm = f.id WHERE j0.agg = f.id",
                sql(SqlSelect.starOf(FIRMS).withWhere(same(ofPeople("p", sum("p")), col("f", ID)))));
    }

    @Test
    void aQuestionWhoseRowsNoKeyFindsStaysASubquery() {
        SqlExpr older = SqlExpr.Call.of(SqlFn.GREATER, col("p", AGE), col("f", ID));
        SqlExpr ofTwoTypes = same(col("p", TOWN), col("f", ID));
        SqlExpr withTheRow = SqlAgg.Reducer.of(SqlAgg.Fn.SUM, SqlExpr.Call.of(SqlFn.PLUS, col("p", AGE), col("f", ID)));
        for (SqlExpr q : List.of(ofPeople("p", sum("p"), older), ofPeople("p", sum("p"), ofTwoTypes),
                ofPeople("p", withTheRow), ofPeople("p", col("p", AGE)))) {
            stays(firms(q));
        }
        // no mapping ties these rows to the row around them
        stays(firms(ofPeople("written", sum("written"))));
    }

    /** The ages of the people of a firm, each once ({@code apart}) or as they are, found by {@code key}. */
    private static SqlSelect ages(String people, boolean apart, SqlExpr key) {
        SqlSelect ages = SqlSelect.starOf(new SqlSource.Cte("person", people, List.of(FIRM, AGE, TOWN)))
                .withProjections(List.of(new SqlSelect.Projection(col(people, AGE), null, AGE))).withWhere(key);
        return apart ? ages.withDistinct() : ages;
    }

    private static SqlExpr sumOf(SqlQuery rows) {
        return new SqlExpr.ScalarSubquery(SqlSelect.starOf(new SqlSource.Subselect(rows, "d", null))
                .withProjections(List.of(as(sum("d"), "agg"))));
    }

    @Test
    void theKeysOfRowsToldApartAreColumnsOfTheirs() {
        assertEquals("SELECT j0.agg AS c0 FROM firm AS f LEFT OUTER JOIN (SELECT d.k_0, SUM(d.age) AS agg FROM"
                + " (SELECT DISTINCT p.age, p.firm AS k_0 FROM person AS p) AS d GROUP BY d.k_0) AS j0 ON j0.k_0 = f.id",
                sql(firms(sumOf(ages("p", true, same(col("p", FIRM), col("f", ID)))))));
    }

    @Test
    void twoListsFoundAlikeAreOneJoin() {
        SqlExpr byFirm = same(col("p2", FIRM), col("f", ID));
        SqlQuery both = SqlUnion.ofBranches(List.of(ages("p", false, same(col("p", FIRM), col("f", ID))),
                ages("p2", false, byFirm)), true);
        assertEquals("SELECT j0.agg AS c0 FROM firm AS f LEFT OUTER JOIN (SELECT d.k_0, SUM(d.age) AS agg FROM"
                + " (SELECT p.age, p.firm AS k_0 FROM person AS p UNION ALL SELECT p2.age, p2.firm AS k_0"
                + " FROM person AS p2) AS d GROUP BY d.k_0) AS j0 ON j0.k_0 = f.id", sql(firms(sumOf(both))));
        // one by the firm, the other by its town
        stays(firms(sumOf(SqlUnion.ofBranches(List.of(ages("p", false, same(col("p", TOWN), col("f", TOWN))),
                ages("p2", false, byFirm)), true))));
    }
}
