// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A join's columns are both its sides', a side's that may have no row in the join being columns that may be absent.
 * They are listed when they are first read, so what a join answers is the same whichever join of a row of them is
 * read first, and a long row of joins is listed without a call for each join.
 */
class JoinColumnsTest {

    private static final SqlExpr ON = new SqlExpr.BoolLit(true);

    private static OutputCol column(String name, boolean absent) {
        return new OutputCol(name, SqlType.Scalar.BIGINT, absent, OutputCol.Origin.PHYSICAL);
    }

    private static SqlSource table(String name) {
        return new SqlSource.Table("T_" + name, name, List.of(column(name, false)), false, Map.of(), NameQuoting.BARE);
    }

    private static SqlSource.Join join(SqlSource left, SqlSource right, SqlSource.Join.Kind kind) {
        return new SqlSource.Join(left, right, kind, ON);
    }

    @Test
    @DisplayName("a side that may have no row in the join gives columns that may be absent")
    void aSideWithNoRowGivesColumnsThatMayBeAbsent() {
        assertEquals(List.of(column("a", false), column("b", false)),
                join(table("a"), table("b"), SqlSource.Join.Kind.INNER).outputs());
        assertEquals(List.of(column("a", false), column("b", true)),
                join(table("a"), table("b"), SqlSource.Join.Kind.LEFT).outputs());
        assertEquals(List.of(column("a", true), column("b", false)),
                join(table("a"), table("b"), SqlSource.Join.Kind.RIGHT).outputs());
        assertEquals(List.of(column("a", true), column("b", true)),
                join(table("a"), table("b"), SqlSource.Join.Kind.FULL).outputs());
    }

    @Test
    @DisplayName("a row of joins lists each table's columns once, in their order, and a join over it changes "
            + "nothing of what the joins under it answer")
    void aRowOfJoins() {
        SqlSource.Join two = join(table("a"), table("b"), SqlSource.Join.Kind.INNER);
        SqlSource.Join three = join(two, table("c"), SqlSource.Join.Kind.LEFT);
        SqlSource.Join four = join(three, table("d"), SqlSource.Join.Kind.FULL);
        assertEquals(List.of(column("a", true), column("b", true), column("c", true), column("d", true)),
                four.outputs());
        assertEquals(List.of(column("a", false), column("b", false), column("c", true)), three.outputs());
        assertEquals(List.of(column("a", false), column("b", false)), two.outputs());
        assertEquals(4, four.outputs().size());
    }

    @Test
    @DisplayName("a join's columns read every way a list is read are the same columns")
    void readEveryWay() {
        List<OutputCol> expected = List.of(column("a", false), column("b", false), column("c", true));
        java.util.function.Supplier<List<OutputCol>> columns = () -> join(
                join(table("a"), table("b"), SqlSource.Join.Kind.INNER), table("c"), SqlSource.Join.Kind.LEFT).outputs();
        assertEquals(List.of("a", "b", "c"), columns.get().stream().map(OutputCol::name).toList());
        assertEquals(2, columns.get().indexOf(column("c", true)));
        assertEquals(-1, columns.get().indexOf(column("c", false)));
        assertEquals(expected.subList(1, 3), columns.get().subList(1, 3));
        assertEquals(expected, List.copyOf(columns.get()));
        assertEquals(expected, List.of(columns.get().toArray()));
        assertEquals(expected.get(1), columns.get().listIterator(1).next());
        List<OutputCol> each = new java.util.ArrayList<>();
        columns.get().forEach(each::add);
        assertEquals(expected, each);
        assertEquals(expected.hashCode(), columns.get().hashCode());
        assertEquals(expected.toString(), columns.get().toString());
    }

    @Test
    @DisplayName("what each join answers is the same whichever of them is read first")
    void whicheverIsReadFirst() {
        SqlSource.Join under = join(join(table("a"), table("b"), SqlSource.Join.Kind.LEFT), table("c"),
                SqlSource.Join.Kind.RIGHT);
        SqlSource.Join over = join(under, table("d"), SqlSource.Join.Kind.LEFT);
        List<OutputCol> first = List.copyOf(under.outputs());
        List<OutputCol> then = List.copyOf(over.outputs());

        SqlSource.Join under2 = join(join(table("a"), table("b"), SqlSource.Join.Kind.LEFT), table("c"),
                SqlSource.Join.Kind.RIGHT);
        SqlSource.Join over2 = join(under2, table("d"), SqlSource.Join.Kind.LEFT);
        assertEquals(then, over2.outputs());
        assertEquals(first, under2.outputs());
        assertEquals(List.of(column("a", true), column("b", true), column("c", false), column("d", true)), then);
        assertEquals(over, over2);
        assertEquals(over.hashCode(), over2.hashCode());
    }

    @Test
    @DisplayName("a join inside a join's right side: its columns may be absent in the outer join, and are its own "
            + "inside")
    void aJoinInsideARightSide() {
        SqlSource.Join inside = join(table("b"), join(table("c"), table("d"), SqlSource.Join.Kind.INNER),
                SqlSource.Join.Kind.INNER);
        SqlSource.Join outer = join(table("a"), inside, SqlSource.Join.Kind.LEFT);
        assertEquals(List.of(column("a", false), column("b", true), column("c", true), column("d", true)),
                outer.outputs());
        assertEquals(List.of(column("b", false), column("c", false), column("d", false)), inside.outputs());
    }

    @Test
    @DisplayName("a row of twenty thousand joins is listed, the last join read first")
    void aLongRowOfJoins() {
        SqlSource row = table("t0");
        for (int i = 1; i <= 20_000; i++) {
            row = join(row, table("t" + i), SqlSource.Join.Kind.LEFT);
        }
        List<OutputCol> all = row.outputs();
        assertEquals(20_001, all.size());
        assertEquals(column("t0", false), all.get(0));
        assertEquals(column("t20000", true), all.get(20_000));
        assertEquals(20_001, all.stream().map(OutputCol::name).distinct().count());
    }
}
