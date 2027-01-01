// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A database whose driver is handed JSON as bytes ({@code MariaDb.jsonIsBinary}) delivers a statement's JSON column
 * as its text. That holds for the column's place in the list: a value listed twice is text twice, whether its two
 * places hold two equal expressions or one and the same, and a value read inside another column is not cast there.
 */
class JsonDeliveredAsTextTest {

    private static final OutputCol DOC = json("DOC");

    private static OutputCol json(String name) {
        return new OutputCol(name, SqlType.Scalar.JSON, true, OutputCol.Origin.DERIVED);
    }

    private static SqlSelect listing(List<SqlSelect.Projection> columns) {
        return SqlSelect.starOf(new SqlSource.Table("T", "t0", List.of(DOC), false, Map.of(), NameQuoting.BARE))
                .withProjections(columns);
    }

    private static int casts(String sql) {
        int n = 0;
        for (int at = sql.indexOf(" AS CHAR)"); at >= 0; at = sql.indexOf(" AS CHAR)", at + 1)) {
            n++;
        }
        return n;
    }

    @Test
    @DisplayName("one JSON value listed twice is its text in both places, the two places one expression")
    void oneExpressionListedTwice() {
        SqlExpr doc = SqlExpr.Column.of("t0", DOC);
        String sql = new MySql().render(listing(List.of(new SqlSelect.Projection(doc, "a", json("a")),
                new SqlSelect.Projection(doc, "b", json("b")))));
        assertEquals(2, casts(sql), sql);
    }

    @Test
    @DisplayName("one JSON value listed twice is its text in both places, the two places equal expressions")
    void equalExpressionsListedTwice() {
        String sql = new MySql().render(listing(List.of(
                new SqlSelect.Projection(SqlExpr.Column.of("t0", DOC), "a", json("a")),
                new SqlSelect.Projection(SqlExpr.Column.of("t0", DOC), "b", json("b")))));
        assertEquals(2, casts(sql), sql);
    }

    @Test
    @DisplayName("a JSON value read inside an earlier column is cast where it is a column of its own, not there")
    void readInsideAnotherColumnFirst() {
        SqlExpr doc = SqlExpr.Column.of("t0", DOC);
        SqlExpr either = new SqlExpr.Call(SqlFn.COALESCE, List.of(doc, doc));
        String sql = new MySql().render(listing(List.of(new SqlSelect.Projection(either, "a", json("a")),
                new SqlSelect.Projection(doc, "b", json("b")))));
        // each column is cast once, as a whole: the value inside the first is not
        assertEquals(2, casts(sql), sql);
        assertTrue(sql.contains(" AS CHAR) AS \"a\"") && sql.contains(" AS CHAR) AS \"b\""), sql);
    }

    @Test
    @DisplayName("a database handed JSON as JSON casts none of them")
    void whereJsonIsNotBytes() {
        SqlExpr doc = SqlExpr.Column.of("t0", DOC);
        String sql = new MariaDb().render(listing(List.of(new SqlSelect.Projection(doc, "a", json("a")),
                new SqlSelect.Projection(doc, "b", json("b")))));
        assertEquals(0, casts(sql), sql);
    }
}
