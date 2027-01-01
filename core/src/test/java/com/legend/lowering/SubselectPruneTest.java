// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A RELATION A STATEMENT WRITES ONCE HAS THE COLUMNS THAT ARE READ OF IT, wherever a read stands. */
class SubselectPruneTest {

    @Test
    void theReadsOfAnExpressionsSubqueryAreItsReadsToo() {
        for (String question : List.of("exists", "in", "scalar")) {
            assertEquals(with(rows("P", "p", "id", "x", "y"), question, "id", "x", "y"),
                    SubselectPrune.prune(with(rows("P", "p", "id", "x", "y", "z"), question, "id", "x", "y", "z")), question);
            assertEquals(with(union(rows("P", "p", "id", "x", "y"), rows("Q", "q", "id", "x", "y")), question, "id", "x", "y"),
                    SubselectPrune.prune(with(union(rows("P", "p", "id", "x", "y", "z"), rows("Q", "q", "id", "x", "y", "z")),
                            question, "id", "x", "y", "z")), question);
        }
    }

    /** What a star reads stays whole. */
    @Test
    void aStarReadsEveryColumn() {
        SqlSource.Cte read = shared("b", "id", "x");
        SqlQuery query = new SqlWith(List.of(new SqlWith.Cte("__let0", rows("P", "p", "id", "x"))), SqlSelect.starOf(read)
                .withWhere(asked("exists", "id", "x")), false);
        assertEquals(query, SubselectPrune.prune(query));
    }

    /** {@code a}'s {@code x} where {@code question} holds, {@code a} and it each a read of the one relation. */
    private static SqlQuery with(SqlQuery relation, String question, String... columns) {
        return new SqlWith(List.of(new SqlWith.Cte("__let0", relation)), SqlSelect.starOf(shared("a", columns))
                .withProjections(List.of(as("a", "x"))).withWhere(asked(question, columns)), false);
    }

    /** A question that reads {@code id} and {@code y} of the relation. */
    private static SqlExpr asked(String question, String... columns) {
        SqlSelect of = SqlSelect.starOf(shared("b", columns));
        SqlExpr same = SqlExpr.Call.of(SqlFn.EQUAL, SqlExpr.Column.derived("a", "id"), SqlExpr.Column.derived("b", "id"));
        SqlSelect ys = of.withProjections(List.of(as("b", "y"))).withWhere(same);
        return switch (question) {
            case "exists" -> new SqlExpr.Exists(ys);
            case "in" -> new SqlExpr.InSubquery(SqlExpr.Column.derived("a", "x"), ys);
            default -> SqlExpr.Call.of(SqlFn.EQUAL, SqlExpr.Column.derived("a", "x"), new SqlExpr.ScalarSubquery(ys));
        };
    }

    private static SqlSource.Cte shared(String alias, String... columns) {
        return new SqlSource.Cte("__let0", alias, outputs(columns));
    }

    private static SqlSelect rows(String table, String alias, String... columns) {
        return SqlSelect.starOf(new SqlSource.Table(table, alias, outputs("id", "x", "y", "z"), false, Map.of(),
                NameQuoting.BARE)).withProjections(Stream.of(columns).map(c -> as(alias, c)).toList());
    }

    private static SqlUnion union(SqlSelect one, SqlSelect two) {
        return new SqlUnion(List.of(one, two), true, one.outputs());
    }

    private static SqlSelect.Projection as(String alias, String column) {
        return new SqlSelect.Projection(SqlExpr.Column.derived(alias, column), null, outputs(column).get(0));
    }

    private static List<OutputCol> outputs(String... columns) {
        return Stream.of(columns).map(c -> new OutputCol(c, SqlType.Scalar.BIGINT, true)).toList();
    }
}
