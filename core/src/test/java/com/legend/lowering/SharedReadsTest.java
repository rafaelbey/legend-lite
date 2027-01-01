// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlSource.Join.Kind;
import com.legend.sql.SqlType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class SharedReadsTest {

    private static final SqlSource.Cte A = shared("a", "id", "x");
    private static final SqlSource.Cte B = shared("b", "id", "y");

    private static SqlSource.Cte shared(String alias, String... columns) {
        return new SqlSource.Cte("__let0", alias, List.of(columns).stream().map(c -> new OutputCol(c, SqlType.Scalar.BIGINT, false)).toList());
    }

    private static SqlExpr col(String table, String name) {
        return SqlExpr.Column.derived(table, name);
    }

    private static SqlSelect.Projection as(SqlExpr value, String name) {
        return new SqlSelect.Projection(value, value instanceof SqlExpr.Column c && c.name().equals(name) ? null : name,
                new OutputCol(name, SqlType.Scalar.BIGINT, true));
    }

    /** {@code b}'s two columns under other names, a join's side. */
    private static SqlSource side(UnaryOperator<SqlSelect> more) {
        return new SqlSource.Subselect(more.apply(SqlSelect.starOf(B).withProjections(List.of(as(col("b", "id"), "id2"), as(col("b", "y"), "z")))), "s", null);
    }

    private static SqlSource joined(SqlSource left, Kind kind, SqlSource right, String table, String name) {
        return new SqlSource.Join(left, right, kind, SqlExpr.Call.of(SqlFn.EQUAL, col("a", "id"), col(table, name)));
    }

    @ParameterizedTest
    @EnumSource(names = {"INNER", "LEFT", "RIGHT", "FULL", "ASOF_LEFT"})
    void aSideThatOnlyRenamesIsTheRelationItReads(Kind kind) {
        SqlSelect read = SqlSelect.starOf(joined(A, kind, side(s -> s), "s", "id2"))
                .withProjections(List.of(as(col("a", "x"), "x"), as(col("s", "z"), "z"))).withWhere(SqlExpr.Call.of(SqlFn.EQUAL, col("s", "z"), col("a", "x")));
        assertEquals(SqlSelect.starOf(joined(A, kind, B, "b", "id"))
                .withProjections(List.of(as(col("a", "x"), "x"), as(col("b", "y"), "z"))).withWhere(SqlExpr.Call.of(SqlFn.EQUAL, col("b", "y"), col("a", "x"))),
                SharedReads.direct(read));
        // on the left too
        assertEquals(SqlSelect.starOf(joined(B, kind, A, "b", "id")).withProjections(List.of(as(col("b", "y"), "z"))),
                SharedReads.direct(SqlSelect.starOf(joined(side(s -> s), kind, A, "s", "id2")).withProjections(List.of(as(col("s", "z"), "z")))));
    }

    @ParameterizedTest
    @EnumSource(names = {"CROSS_LATERAL", "LEFT_LATERAL"})
    void aLateralsRightSideStaysAQuery(Kind kind) {
        SqlSource right = new SqlSource.Subselect(SqlSelect.starOf(A).withProjections(List.of(as(col("a", "x"), "w"))), "r", null);
        SqlExpr on = kind == Kind.LEFT_LATERAL ? new SqlExpr.BoolLit(true) : null;
        stays(SqlSelect.starOf(new SqlSource.Join(A, right, kind, on)).withProjections(List.of(as(col("r", "w"), "w"))));
        // its left side is the relation it reads, as any join's
        assertEquals(SqlSelect.starOf(new SqlSource.Join(B, right, kind, on)).withProjections(List.of(as(col("b", "y"), "z"), as(col("r", "w"), "w"))),
                SharedReads.direct(SqlSelect.starOf(new SqlSource.Join(side(s -> s), right, kind, on))
                        .withProjections(List.of(as(col("s", "z"), "z"), as(col("r", "w"), "w")))));
    }

    @Test
    void aSideRenamedTwiceIsTheRelationToo() {
        SqlSource twice = new SqlSource.Subselect(SqlSelect.starOf(side(s -> s)).withProjections(List.of(as(col("s", "z"), "w"), as(col("s", "id2"), "id2"))), "u", null);
        assertEquals(SqlSelect.starOf(joined(A, Kind.LEFT, B, "b", "id")).withProjections(List.of(as(col("b", "y"), "w"))),
                SharedReads.direct(SqlSelect.starOf(joined(A, Kind.LEFT, twice, "u", "id2")).withProjections(List.of(as(col("u", "w"), "w")))));
    }

    @Test
    void aQueryInsideReadsTheRelationToo() {
        SqlSelect inside = SqlSelect.starOf(shared("c", "id")).withWhere(SqlExpr.Call.of(SqlFn.EQUAL, col("c", "id"), col("s", "id2")));
        SqlSelect read = SqlSelect.starOf(joined(A, Kind.LEFT, side(s -> s), "s", "id2")).withProjections(List.of(as(col("a", "x"), "x")));
        assertEquals(SqlSelect.starOf(joined(A, Kind.LEFT, B, "b", "id")).withProjections(List.of(as(col("a", "x"), "x")))
                        .withWhere(new SqlExpr.Exists(inside.withWhere(SqlExpr.Call.of(SqlFn.EQUAL, col("c", "id"), col("b", "id"))))),
                SharedReads.direct(read.withWhere(new SqlExpr.Exists(inside))));
    }

    @Test
    void aSideThatDoesMoreOrIsReadWholeStays() {
        List<UnaryOperator<SqlSelect>> more = List.of(
                s -> s.withWhere(SqlExpr.Call.of(SqlFn.EQUAL, col("b", "y"), new SqlExpr.IntLit(1))),
                s -> s.withLimit(1L),
                SqlSelect::withDistinct,
                s -> s.withProjections(List.of(s.projections().getFirst(), as(SqlExpr.Call.of(SqlFn.TIMES, col("b", "y"), col("b", "y")), "z"))));
        for (UnaryOperator<SqlSelect> m : more) {
            stays(SqlSelect.starOf(joined(A, Kind.LEFT, side(m), "s", "id2")).withProjections(List.of(as(col("s", "z"), "z"))));
        }
        SqlSelect whole = SqlSelect.starOf(joined(A, Kind.LEFT, side(s -> s), "s", "id2"));
        stays(whole);
        stays(whole.withProjections(List.of(new SqlSelect.Projection(new SqlExpr.Star("s"), null, null))));
        stays(whole.withProjections(List.of(as(SqlExpr.Column.derived(null, "z"), "z"))));
    }

    private static void stays(SqlQuery q) {
        assertSame(q, SharedReads.direct(q));
    }
}
