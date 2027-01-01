// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import com.legend.sql.SqlSource.Join.Kind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OuterReadsTest {

    private static final SqlSource.Table T = new SqlSource.Table("T", "t", List.of(), false, Map.of(), NameQuoting.BARE);

    private static SqlExpr col(String table) {
        return SqlExpr.Column.derived(table, "x");
    }

    private static SqlSelect select(SqlSource from, SqlExpr value) {
        return SqlSelect.starOf(from).withProjections(List.of(
                new SqlSelect.Projection(value, "x", new OutputCol("x", SqlType.Scalar.DOUBLE, true))));
    }

    private static SqlSource level(SqlQuery q, String alias) {
        return new SqlSource.Subselect(q, alias, null);
    }

    private static SqlExpr times(SqlExpr a, SqlExpr b) {
        return SqlExpr.Call.of(SqlFn.TIMES, a, b);
    }

    @Test
    void itsOwnRowsAreNotAroundIt() {
        assertFalse(OuterReads.in(select(T, col("t"))));
        assertFalse(OuterReads.in(select(level(select(T, col("t")), "u"), col("u"))));
        assertFalse(OuterReads.in(select(T, new SqlExpr.ScalarSubquery(select(level(select(T, col("t")), "u"),
                times(col("u"), col("t")))))));
        assertFalse(OuterReads.in(select(T, new SqlExpr.Lambda(List.of("p"), times(col("p"), SqlExpr.Column.derived(null, "p"))))));
    }

    @Test
    void aRowAroundItIsFoundWhereverItIsRead() {
        assertTrue(OuterReads.in(select(T, col("o"))));
        assertTrue(OuterReads.in(select(T, col("t")).withWhere(SqlExpr.Call.of(SqlFn.EQUAL, col("t"), col("o")))));
        assertTrue(OuterReads.in(select(level(select(T, col("o")), "u"), col("u"))));
        assertTrue(OuterReads.in(select(T, new SqlExpr.ScalarSubquery(select(level(select(T, col("t")), "u"), col("o"))))));
        assertTrue(OuterReads.in(new SqlUnion(List.of(select(T, col("t")), select(T, col("o"))), true, List.of())));
        assertTrue(OuterReads.in(select(T, new SqlExpr.WindowCall(new SqlAgg.ValueFn(SqlAgg.Fn.LAG, List.of(col("o"))),
                List.of(), List.of(), null))));
    }

    @Test
    void whatItReadsAroundItIsNamed() {
        assertEquals(Set.of(), OuterReads.of(select(T, col("t"))));
        assertEquals(Set.of("o", "p"), OuterReads.of(select(T, times(col("o"), new SqlExpr.ScalarSubquery(
                select(level(select(T, col("p")), "u"), times(col("u"), col("t"))))))));
        // a lambda's parameter is around what the lambda does not hold
        SqlExpr parameter = SqlExpr.Column.derived(null, "x");
        assertEquals(Set.of(OuterReads.UNNAMED), OuterReads.of(select(T, times(col("t"), parameter))));
        assertEquals(Set.of(), OuterReads.of(select(T, new SqlExpr.Lambda(List.of("x"), parameter))));
        assertFalse(OuterReads.in(select(T, parameter)));
    }

    /** A derived table named as a source around the query reads that source, not itself. */
    @Test
    void aNameTakenAgainIsTheOneInReach() {
        SqlSource again = level(select(new SqlSource.Dual(), times(col("lets"), col("lets"))), "lets");
        assertTrue(OuterReads.in(select(again, col("lets"))));
        assertFalse(OuterReads.in(select(level(select(new SqlSource.Dual(), new SqlExpr.FloatLit(0.5)), "lets"), col("lets"))));
    }

    @Test
    void onlyALateralSideReadsTheOtherSide() {
        SqlSource right = level(select(new SqlSource.Dual(), col("t")), "u");
        assertFalse(OuterReads.in(select(new SqlSource.Join(T, right, Kind.CROSS_LATERAL, null), col("u"))));
        assertTrue(OuterReads.in(select(new SqlSource.Join(T, right, Kind.CROSS, null), col("u"))));
    }
}
