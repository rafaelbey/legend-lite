// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.sql.Conditions;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** {@link JoinedTables}: which rows of a question are joined as the tables they are. */
class JoinedTablesTest {

    private static final OutputCol ID = new OutputCol("id", SqlType.Scalar.BIGINT, false);
    private static final OutputCol FIRM = new OutputCol("firm", SqlType.Scalar.BIGINT, true);
    private static final OutputCol HOME = new OutputCol("home", SqlType.Scalar.BIGINT, true);
    private static final OutputCol TOWN = new OutputCol("town", SqlType.Scalar.VARCHAR, true);
    private static final SqlSource FIRMS = new SqlSource.Cte("firm", "f", List.of(ID));
    private static final SqlSource PEOPLE = new SqlSource.Cte("person", "p", List.of(FIRM, HOME));
    private static final SqlSource PLACES = new SqlSource.Cte("place", "a", List.of(ID, TOWN));
    private static final SqlSource.Join.Kind INNER = SqlSource.Join.Kind.INNER;
    private static final SqlSource.Join.Kind LEFT = SqlSource.Join.Kind.LEFT;
    private static final SqlExpr LIVES = same(col("a", ID), col("p", HOME));
    private static final SqlExpr IN_ROME = same(col("a", TOWN), new SqlExpr.StringLit("Rome"));

    private static SqlExpr col(String table, OutputCol c) {
        return SqlExpr.Column.of(table, c);
    }

    private static SqlExpr same(SqlExpr a, SqlExpr b) {
        return SqlExpr.Call.of(SqlFn.EQUAL, a, b);
    }

    /** People, all their columns, each with the town they live in. */
    private static SqlSelect housed(SqlSource.Join.Kind kind, SqlExpr on) {
        return SqlSelect.starOf(new SqlSource.Join(PEOPLE, PLACES, kind, on)).withProjections(List.of(
                new SqlSelect.Projection(new SqlExpr.Star("p"), null, null),
                new SqlSelect.Projection(col("a", TOWN), "a_town", new OutputCol("a_town", SqlType.Scalar.VARCHAR, true))));
    }

    /** The towns of the people {@code rows} are, joined to the firm {@code f}. */
    private static SqlSelect towns(SqlSource.Join.Kind kind, SqlQuery rows, SqlExpr on) {
        SqlExpr town = SqlExpr.Column.derived("d", "a_town");
        return SqlSelect.starOf(new SqlSource.Join(FIRMS, new SqlSource.Subselect(rows, "d", null), kind, on))
                .withProjections(List.of(new SqlSelect.Projection(town, "town", TOWN)))
                .withWhere(Conditions.allOf(same(col("f", ID), new SqlExpr.IntLit(1)),
                        SqlExpr.Call.of(SqlFn.IS_NOT_NULL, town)));
    }

    private static SqlExpr ofTheFirm() {
        return same(SqlExpr.Column.derived("d", "firm"), col("f", ID));
    }

    private static SqlQuery joined(SqlQuery q) {
        return JoinedTables.of(q, new HashSet<>(Set.of("f")));
    }

    private static String sql(SqlQuery q) {
        return TestBackends.platform().dialect().render(joined(q)).replaceAll("\\s+", " ");
    }

    @Test
    void rowsThatAreTablesJoinedAreJoinedAsThose() {
        assertEquals("SELECT a.town AS town FROM firm AS f JOIN person AS p ON p.firm = f.id"
                + " LEFT OUTER JOIN place AS a ON a.id = p.home WHERE f.id = 1 AND a.town IS NOT NULL",
                sql(towns(INNER, housed(LEFT, LIVES), ofTheFirm())));
        assertEquals("SELECT a.town AS town FROM firm AS f LEFT OUTER JOIN person AS p ON p.firm = f.id"
                + " LEFT OUTER JOIN place AS a ON a.id = p.home WHERE f.id = 1 AND a.town IS NOT NULL",
                sql(towns(LEFT, housed(LEFT, LIVES), ofTheFirm())));
    }

    @Test
    void whatKeepsRowsAnInnerJoinFindsIsTheQuestions() {
        assertEquals("SELECT a.town AS town FROM firm AS f JOIN person AS p ON p.firm = f.id"
                + " JOIN place AS a ON a.id = p.home WHERE f.id = 1 AND a.town IS NOT NULL AND a.town = 'Rome'",
                sql(towns(INNER, housed(INNER, LIVES).withWhere(IN_ROME), ofTheFirm())));
    }

    @Test
    void rowsAnOuterJoinMayNotFindStayWhereTheyWouldBeOthers() {
        // kept by a condition of theirs, joined to rows that must be there, or found where the first is not
        SqlExpr anywhere = SqlExpr.Call.of(SqlFn.IS_NOT_NULL, col("a", TOWN));
        for (SqlQuery rows : List.of(housed(LEFT, LIVES).withWhere(IN_ROME), housed(INNER, LIVES), housed(LEFT, anywhere))) {
            SqlQuery q = towns(LEFT, rows, ofTheFirm());
            assertSame(q, joined(q));
        }
    }

    @Test
    void rowsToldApartCutOrFoundByAnotherTableStay() {
        SqlExpr byTown = same(SqlExpr.Column.derived("d", "a_town"), new SqlExpr.StringLit("Rome"));
        for (SqlQuery q : List.of(towns(INNER, housed(LEFT, LIVES).withDistinct(), ofTheFirm()),
                towns(INNER, housed(LEFT, LIVES).withLimit(2L), ofTheFirm()),
                towns(INNER, housed(LEFT, LIVES), byTown))) {
            assertSame(q, joined(q));
        }
    }

    @Test
    void aQueryThatIsNoQuestionStays() {
        SqlQuery q = towns(INNER, housed(LEFT, LIVES), ofTheFirm());
        assertSame(q, JoinedTables.of(q, new HashSet<>(Set.of("other"))));
    }
}
