// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * THE DIALECT SEAM'S FORM (the merge of main at {@code 8d6bc27c5}, stage B's tagged helper, 2026-11-30): a tagged value
 * or list -- a mixed selection or list that reaches a dialect, where main's renderers refuse it by name -- crosses the
 * Rust port's back seam in its own form ({@link MirJson#seamQuery}, {@link MirJson#readSeamQuery}), every component
 * kept, so the Rust dialect answers it where main's Java does. A plan's entries are main's: its writer refuses a
 * tagged node with main's words, and its reader refuses the seam's tags as unknown.
 */
class MirJsonSeamFormTest {

    private static final List<OutputCol> COLUMNS = List.of(new OutputCol("n", SqlType.Scalar.BIGINT, true),
            new OutputCol("d", SqlType.Scalar.DOUBLE, true));

    private static SqlExpr column(String name) {
        return SqlExpr.Column.of("t0", COLUMNS, name);
    }

    private static SqlExpr ints(long... vs) {
        return new SqlExpr.ArrayLit(java.util.Arrays.stream(vs).mapToObj(v -> (SqlExpr) new SqlExpr.IntLit(v))
                .toList());
    }

    /** A mixed greatest: two candidates of one kind and slot, one of another. */
    private static final SqlExpr TAGGED = new SqlExpr.Tagged(new SqlExpr.IntLit(1), column("d"), List.of(
            new SqlExpr.Tagged.Candidate("Integer", SqlType.Scalar.BIGINT, new SqlExpr.IntLit(3)),
            new SqlExpr.Tagged.Candidate("Integer", SqlType.Scalar.BIGINT, column("n")),
            new SqlExpr.Tagged.Candidate("Float", SqlType.Scalar.DOUBLE, column("d"))));

    /** A mixed list [1, 'a'] over its rows, sorted. */
    private static final SqlExpr TAGGED_LIST = new SqlExpr.TaggedList(ints(1, 2), ints(1, 2), ints(1, 0), List.of(
            new SqlExpr.TaggedList.Channel("Integer", SqlType.Scalar.BIGINT, ints(1, 0)),
            new SqlExpr.TaggedList.Channel("String", SqlType.Scalar.VARCHAR, new SqlExpr.ArrayLit(List.of(
                    new SqlExpr.NullLit(), new SqlExpr.StringLit("a"))))),
            new SqlExpr.ScalarSubquery(over(new SqlExpr.IntLit(1))), SqlExpr.TaggedList.Order.COMPARABLE_DESC,
            com.legend.sql.SqlTyping.UNKNOWN);

    private static SqlQuery over(SqlExpr x) {
        return new SqlSelect(List.of(new SqlSelect.Projection(x, "v", null)), false,
                new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE), null, List.of(), null,
                null, List.of(), null, null, List.of());
    }

    @Test
    void aPlanStillRefusesATaggedNodeWithMainsWords() {
        IllegalStateException value = assertThrows(IllegalStateException.class, () -> MirJson.query(over(TAGGED)));
        assertEquals("a tagged value (SqlExpr.Tagged) is resolved at its query's root before a plan is written: its tag"
                + " and slots are the plan's columns", value.getMessage());
        IllegalStateException list = assertThrows(IllegalStateException.class,
                () -> MirJson.query(over(TAGGED_LIST)));
        assertEquals("a tagged list (SqlExpr.TaggedList) is resolved at its query's root before a plan is written: its"
                + " rows' tag and slots are the plan's columns", list.getMessage());
    }

    @Test
    void theSeamWritesAndReadsEveryComponent() {
        for (SqlExpr x : List.of(TAGGED, TAGGED_LIST, new SqlExpr.Call(com.legend.sql.SqlFn.EQUAL,
                List.of(TAGGED, new SqlExpr.IntLit(1))))) {
            SqlQuery q = over(x);
            String text = Json.toCompact(MirJson.seamQuery(q));
            SqlQuery back = MirJson.readSeamQuery((Json.Obj) Json.parse(text));
            assertEquals(q, back, text);
            assertEquals(text, Json.toCompact(MirJson.seamQuery(back)));
        }
    }

    @Test
    void aPlansReaderRefusesTheSeamsTags() {
        String text = Json.toCompact(MirJson.seamQuery(over(TAGGED)));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> MirJson.readQuery((Json.Obj) Json.parse(text)));
        assertEquals("unknown expression tag 'tagged'", e.getMessage());
    }

    @Test
    void everyOtherNodeIsWrittenAtTheSeamAsInAPlan() {
        SqlQuery q = over(new SqlExpr.Call(com.legend.sql.SqlFn.PLUS, List.of(column("n"), new SqlExpr.IntLit(1))));
        assertEquals(Json.toCompact(MirJson.query(q)), Json.toCompact(MirJson.seamQuery(q)));
    }
}
