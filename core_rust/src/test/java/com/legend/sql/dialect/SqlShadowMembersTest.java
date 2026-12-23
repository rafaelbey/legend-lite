// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.sql.dialect;

import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlDdl.ColumnType;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlWith;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE MEMBERS OF MAIN'S SQL LAYER THAT MAIN'S CALLERS AND SAME-PACKAGE TESTS LINK AGAINST BEYOND {@link SqlDialect}'S
 * OWN, ANSWERED BY RUST (stage S, the SQL generation gate; the owner's ruling 65, and the coordinator's calls 1 and 2
 * of 2026-12-23). This target carries the SQL layer for itself, so the classes under test are the overlay's whatever
 * the flag says: the shadows of {@code DdlSpelling} and {@code SharedRelationsInPlace} (main's two classes with logic
 * that ran as Java on the swapped path), {@code SqlDialect.inlineRows} answered by every shadow, {@code H2.settings}
 * (public), and the non-public members the library answers ({@code passed}, {@code quotedIdentifier},
 * {@code joinCondition}, the two {@code OPERANDS_IN_A_QUERY}, {@code FREED_BY_THE_ENGINE}). The expectations are
 * main's: its Java's tables as read at 5947f98e7b, its own tests' values, and for {@code inlineRows} main's default
 * method itself, run beside the library's answer.
 */
class SqlShadowMembersTest {

    @Test
    void theShadowsAreTheOverlays() {
        for (Class<?> c : List.of(AnsiSqlRenderer.class, DdlSpelling.class, SharedRelationsInPlace.class, H2.class,
                DuckDb.class, Postgres.class, SQLite.class)) {
            String jar = c.getProtectionDomain().getCodeSource().getLocation().getPath();
            assertTrue(jar.endsWith("libsql_doors.jar"), c.getName() + " was loaded from " + jar);
        }
    }

    // ---- DdlSpelling

    /** main's {@code DdlSpelling.engineText} table, row by row; null where main refuses. */
    private static Map<ColumnType.Kind, String> engineTexts() {
        Map<ColumnType.Kind, String> t = new LinkedHashMap<>();
        t.put(ColumnType.Kind.BIGINT, "BIGINT");
        t.put(ColumnType.Kind.SMALLINT, "SMALLINT");
        t.put(ColumnType.Kind.TINYINT, "TINYINT");
        t.put(ColumnType.Kind.INTEGER, "INT");
        t.put(ColumnType.Kind.FLOAT, "FLOAT");
        t.put(ColumnType.Kind.DOUBLE, "DOUBLE");
        t.put(ColumnType.Kind.REAL, "REAL");
        t.put(ColumnType.Kind.BIT, "BIT");
        t.put(ColumnType.Kind.TIMESTAMP, "TIMESTAMP");
        t.put(ColumnType.Kind.DATE, "DATE");
        t.put(ColumnType.Kind.TIME, "TIME");
        t.put(ColumnType.Kind.TIMESTAMP_NS, "TIMESTAMP_NS");
        t.put(ColumnType.Kind.TIMESTAMP_FINEST, "TIMESTAMP_NS");
        t.put(ColumnType.Kind.JSON, "JSON");
        t.put(ColumnType.Kind.VARCHAR, "VARCHAR");
        t.put(ColumnType.Kind.OTHER, "OTHER");
        t.put(ColumnType.Kind.DISTINCT, null);
        t.put(ColumnType.Kind.ARRAY, null);
        t.put(ColumnType.Kind.OBJECT, null);
        return t;
    }

    @Test
    void ddlSpellingAnswersEveryKindAsMainsTable() {
        Map<ColumnType.Kind, String> table = engineTexts();
        assertEquals(List.of(ColumnType.Kind.values()), new ArrayList<>(table.keySet()), "a kind main added");
        for (Map.Entry<ColumnType.Kind, String> row : table.entrySet()) {
            ColumnType.Plain plain = new ColumnType.Plain(row.getKey());
            String unspelled = "no DDL spelling for declared column type " + row.getKey();
            if (row.getValue() != null) {
                assertEquals(row.getValue(), DdlSpelling.engineText(plain));
            } else {
                IllegalStateException refused = assertThrows(IllegalStateException.class,
                        () -> DdlSpelling.engineText(plain));
                assertEquals(unspelled, refused.getMessage());
            }
            assertEquals(unspelled, DdlSpelling.unspelled(row.getKey()).getMessage());
        }
    }

    @Test
    void ddlSpellingWritesASizedAndAScaledTypeAsTheStoreDeclaredThem() {
        ColumnType.Sized sized = new ColumnType.Sized("VARCHAR", 20);
        ColumnType.Scaled scaled = new ColumnType.Scaled("DECIMAL", 10, 2);
        assertEquals("VARCHAR(20)", DdlSpelling.sized(sized));
        assertEquals("VARCHAR(20)", DdlSpelling.engineText(sized));
        assertEquals("DECIMAL(10, 2)", DdlSpelling.scaled(scaled));
        assertEquals("DECIMAL(10, 2)", DdlSpelling.engineText(scaled));
    }

    // ---- SharedRelationsInPlace

    private static final OutputCol ID = new OutputCol("ID", SqlType.Scalar.INTEGER, false, OutputCol.Origin.PHYSICAL);

    private static SqlSelect idOf(SqlSource from, String alias) {
        return new SqlSelect(List.of(new SqlSelect.Projection(SqlExpr.Column.of(alias, ID), "ID", null)), false, from,
                null, List.of(), null, null, List.of(), null, null, List.of(ID));
    }

    @Test
    void aSharedRelationIsWrittenBackWhereEachReadStands_byTheLibrary() {
        SqlSelect shared = idOf(new SqlSource.Table("T", "t0", List.of(ID), false, Map.of(), NameQuoting.BARE), "t0");
        SqlSelect body = idOf(new SqlSource.Cte(SqlWith.SHARED_PREFIX + "0", "a", List.of(ID)), "a");
        SqlQuery with = new SqlWith(List.of(new SqlWith.Cte(SqlWith.SHARED_PREFIX + "0", shared, false)), body);
        SqlQuery out = SharedRelationsInPlace.all().rewriteRoot(with);
        // the WITH is gone: the body reads the relation's own query, a derived table under the read's alias, the
        // copy's aliases prefixed (main's AliasPrefix: s0_)
        SqlSelect select = assertInstanceOf(SqlSelect.class, out);
        SqlSource.Subselect read = assertInstanceOf(SqlSource.Subselect.class, select.from());
        assertEquals("a", read.alias());
        SqlSource.Table table = assertInstanceOf(SqlSource.Table.class,
                assertInstanceOf(SqlSelect.class, read.inner()).from());
        assertEquals("s0_t0", table.alias());
        // a statement that shares nothing is returned as it came, the same object, as main's walk returns it
        assertSame(shared, SharedRelationsInPlace.all().rewriteRoot(shared));
        assertSame(shared, SharedRelationsInPlace.all().rewrite(shared));
        // the walk's own road over a WITH is refused by name, never answered by Java
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> SharedRelationsInPlace.all().rewrite(with));
        assertTrue(refused.getMessage().startsWith("SharedRelationsInPlace is the Rust library's pass"),
                refused.getMessage());
    }

    // ---- SqlDialect.inlineRows

    /** main's interface default {@code SqlDialect.inlineRows}, run on a dialect that is none of the twelve: main's
     *  Java itself, beside the library's answer. */
    private static SqlSource mainsDefault(SqlDialect.DataPayload payload) throws Exception {
        InvocationHandler defaults = (proxy, method, args) -> {
            if (method.isDefault()) {
                return InvocationHandler.invokeDefault(proxy, method, args);
            }
            throw new AssertionError("main's inlineRows asked its dialect " + method);
        };
        SqlDialect none = (SqlDialect) Proxy.newProxyInstance(SqlDialect.class.getClassLoader(),
                new Class<?>[] {SqlDialect.class}, defaults);
        return none.inlineRows(payload);
    }

    @Test
    void inlineRowsIsTheLibrarysOnEveryShadow_andMainsDefaultsAnswer() throws Exception {
        OutputCol data = new OutputCol(SqlDialect.DataPayload.ELEMENT, SqlType.Scalar.JSON, true,
                OutputCol.Origin.PHYSICAL);
        OutputCol place = new OutputCol(SqlSource.SourceUrl.PLACE, SqlType.Scalar.BIGINT, false,
                OutputCol.Origin.PHYSICAL);
        List<AnsiSqlRenderer> shadows = List.of(new DuckDb(), new H2(), new Postgres(), new SQLite(), new Trino(),
                new Databricks(), new ClickHouse(), new BigQuery(), new Snowflake(), new MariaDb(), new MySql(),
                new MongoDb());
        int compared = 0;
        for (SqlSource.SourceUrl.Form form : SqlSource.SourceUrl.Form.values()) {
            for (List<OutputCol> outputs : List.of(List.of(data), List.of(data, place))) {
                for (List<String> elements : List.of(List.<String>of(), List.of("1"),
                        List.of("{\"a\":1}", "[2,\"x'y\"]", "null"))) {
                    SqlSource.SourceUrl source = new SqlSource.SourceUrl("data:application/json,[]", "u0", outputs,
                            form);
                    SqlDialect.DataPayload payload = SqlDialect.DataPayload.alone(source, elements);
                    SqlSource mains = mainsDefault(payload);
                    for (AnsiSqlRenderer shadow : shadows) {
                        assertEquals(mains, shadow.inlineRows(payload), shadow.getClass().getSimpleName() + " "
                                + form + " " + outputs.size() + " " + elements);
                        compared++;
                    }
                }
            }
        }
        assertEquals(SqlSource.SourceUrl.Form.values().length * 2 * 3 * 12, compared);
    }

    // ---- H2's members

    @Test
    void h2sSettingsSessionSetupAndFreedWordsAreTheLibrarys() {
        SqlDialect.DatabaseSettings settings = H2.settings(List.of(new SqlDialect.Setting("MODE", "LEGACY"),
                new SqlDialect.Setting("NO_SUCH", "X")));
        assertEquals(List.of(new SqlDialect.Setting("MODE", "LEGACY"), new SqlDialect.Setting("NO_SUCH", "X")),
                settings.required());
        assertEquals("SELECT R.SETTING || '=' || COALESCE(S.SETTING_VALUE, '(not reported)') FROM (VALUES ('MODE',"
                + " 'LEGACY'), ('NO_SUCH', 'X')) AS R(SETTING, REQUIRED) LEFT JOIN INFORMATION_SCHEMA.SETTINGS S ON"
                + " S.SETTING_NAME = R.SETTING WHERE S.SETTING_VALUE IS NULL OR S.SETTING_VALUE <> R.REQUIRED ORDER BY"
                + " R.SETTING", settings.readBack());
        // what an H2 made with the list answers, and the product's own
        assertEquals(settings, new H2(settings.required()).databaseSettings());
        assertEquals(H2.settings(H2.PRODUCT_SETTINGS), new H2().databaseSettings());
        // no setting: main's record refuses (the library answers the statement; the record is main's)
        IllegalArgumentException none = assertThrows(IllegalArgumentException.class, () -> H2.settings(List.of()));
        assertEquals("a database's settings name at least one setting", none.getMessage());
        // main's constant, which javac wrote into this class from main's H2 (a compile-time constant): the library's
        // session statement is main's
        assertEquals(List.of("SET NON_KEYWORDS " + H2.NON_KEYWORDS), H2.SESSION_SETUP);
        assertEquals(H2.SESSION_SETUP, new H2().sessionSetup());
        // main's H2KeywordsTest's set
        assertEquals(new TreeSet<>(List.of("any", "asymmetric", "authorization", "cast", "current_path",
                "current_role", "day", "default", "else", "end", "hour", "key", "minute", "month", "second",
                "session_user", "set", "some", "symmetric", "system_user", "to", "uescape", "user", "value", "when",
                "year")), new TreeSet<>(H2.FREED_BY_THE_ENGINE));
    }

    // ---- the non-public members the library answers

    @Test
    void theOperandSetsAreTheLibrarys() {
        // main's sets' sizes at 5947f98e7b (Postgres.java:310, SQLite.java:256); main's own test,
        // SelectMergeQueriedOperandsTest, holds each to what the renderer writes
        assertEquals(31, Postgres.OPERANDS_IN_A_QUERY.size());
        assertEquals(57, SQLite.OPERANDS_IN_A_QUERY.size());
        assertTrue(Postgres.OPERANDS_IN_A_QUERY.containsAll(List.of(SqlFn.UNNEST, SqlFn.FORMAT, SqlFn.MAP_KEYS)));
        assertTrue(SQLite.OPERANDS_IN_A_QUERY.containsAll(List.of(SqlFn.CONCAT, SqlFn.SHA256, SqlFn.LIST_REDUCE)));
        assertTrue(!Postgres.OPERANDS_IN_A_QUERY.contains(SqlFn.CONCAT));
    }

    @Test
    void aQuotedNameIsReadAsItsLexerReadsIt() {
        assertTrue(AnsiSqlRenderer.quotedIdentifier("\"a\"\"b\"", '"'));
        assertTrue(AnsiSqlRenderer.quotedIdentifier("`a``b`", '`'));
        assertTrue(!AnsiSqlRenderer.quotedIdentifier("\"a\" , x AS \"b\"", '"'));
        assertTrue(!AnsiSqlRenderer.quotedIdentifier("\"", '"'));
        assertTrue(!AnsiSqlRenderer.quotedIdentifier("\"date\"", '`'));
    }

    @Test
    void duckDbsJoinConditionIsTheLibrarys_theKeptOnTheSameObject() {
        SqlExpr.Column a = new SqlExpr.Column("l", "a");
        SqlExpr.Column b = new SqlExpr.Column("r", "b");
        SqlExpr guarded = SqlExpr.Call.of(SqlFn.AND, SqlExpr.Call.of(SqlFn.AND, SqlExpr.Call.of(SqlFn.IS_NOT_NULL, a),
                SqlExpr.Call.of(SqlFn.IS_NOT_NULL, b)), SqlExpr.Call.of(SqlFn.EQUAL, a, b));
        for (SqlSource.Join.Kind outer : List.of(SqlSource.Join.Kind.LEFT, SqlSource.Join.Kind.RIGHT,
                SqlSource.Join.Kind.FULL)) {
            assertEquals(SqlExpr.Call.of(SqlFn.EQUAL, a, b), new DuckDb().joinCondition(outer, guarded), outer.name());
        }
        assertSame(guarded, new DuckDb().joinCondition(SqlSource.Join.Kind.INNER, guarded));
    }

    @Test
    void passedIsTheLibrarysTreeAfterTheDialectsPasses() {
        SqlSelect q = idOf(new SqlSource.Table("T", "t0", List.of(ID), false, Map.of(), NameQuoting.BARE), "t0");
        for (AnsiSqlRenderer d : List.of(new DuckDb(), new H2(), new Postgres(), new H2(List.of(
                new SqlDialect.Setting("MODE", "LEGACY"))))) {
            // the tree the dialect then writes: its text is the statement's own
            assertEquals(d.render(q), d.render(d.passed(q)), d.getClass().getSimpleName());
        }
    }
}
