// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.StorelessRuntime;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which looked-up values Snowflake is given as text ({@link SubqueryFloatsAsText}). The answers are Snowflake's to give. */
class SubqueryFloatsAsTextTest {

    private static final String PRICES = "#TDS{k:Integer[1], x:Float[1], n:Integer[1], d:Decimal[1], s:String[1]\n"
            + "1, 0.1, 5, 1.5, a\n2, 0.2, 6, 2.5, b}#";
    private static final String ROWS = "|#TDS{id:Integer[1], y:Float[1]\n1, 0.5\n2, 0.2}#";

    private static String planned(DatabaseType type, String query) {
        String model = StorelessRuntime.declaring("", type, "specification: LocalH2 { };\n  auth: DefaultH2");
        return Compiler.query(Compiler.compileModel(model), query).executionPlan(StorelessRuntime.RUNTIME).answerSql()
                .statement();
    }

    private static String lookup(String key, String column) {
        return PRICES + "->filter(p|$p.k == " + key + ")->map(p|$p." + column + ")->toOne()";
    }

    /** How many values {@code type}'s SQL for {@code query} reads back from their full text. */
    private static int asText(DatabaseType type, String query) {
        String sql = planned(type, query);
        int read = count(") AS \"__one\") AS DOUBLE)", sql);
        assertEquals(read, count("\") AS DECFLOAT) AS VARCHAR)", sql), sql);
        return read;
    }

    private static int count(String text, String sql) {
        return sql.split(java.util.regex.Pattern.quote(text), -1).length - 1;
    }

    @Test
    void aFloatLookedUpForTheWholeStatementIs() {
        for (String query : List.of(
                ROWS + "->extend(~v: r|" + lookup("2", "x") + ")",
                ROWS + "->filter(r|$r.y == " + lookup("2", "x") + ")",
                ROWS + "->filter(r|$r.y == " + PRICES + "->map(p|$p.x)->max()->toOne())",
                "|erf(" + PRICES + "->map(p|$p.x)->sum())",
                "{|let v = " + lookup("2", "x") + "; " + ROWS.substring(1) + "->extend(~v: r|$r.y - $v);}")) {
            assertEquals(1, asText(DatabaseType.Snowflake, query), query);
        }
        // the value looked up, and erf of it
        assertEquals(2, asText(DatabaseType.Snowflake, ROWS + "->extend(~v: r|erf(" + lookup("2", "x") + "))"));
    }

    @Test
    void anyOtherValueIsReadAsItIs() {
        for (String column : List.of("n", "d", "s")) {
            assertEquals(0, asText(DatabaseType.Snowflake, ROWS + "->extend(~v: r|" + lookup("2", column) + ")"), column);
        }
        assertEquals(0, asText(DatabaseType.Snowflake, ROWS + "->extend(~v: r|" + lookup("$r.id", "x") + ")"));
    }

    @Test
    void noOtherDatabaseNeedsIt() {
        for (DatabaseType type : Databases.relational()) {
            int expected = type == DatabaseType.Snowflake ? 1 : 0;
            assertEquals(expected, asText(type, ROWS + "->extend(~v: r|" + lookup("2", "x") + ")"), type.name());
        }
    }
}
