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
                DuckDb.class, Postgres.class, SQLite.class, CatalogModel.class, CatalogModel.Column.class,
                CatalogModel.Conversion.class, CatalogModel.Database.class, CatalogModel.Table.class,
                CatalogModel.Several.class)) {
            String jar = c.getProtectionDomain().getCodeSource().getLocation().getPath();
            assertTrue(jar.endsWith("libsql_doors.jar"), c.getName() + " was loaded from " + jar);
        }
    }

    // ---- CatalogModel's Database writer (stage S step S4, the coordinator's call 4): the library's, per dialect

    /** main's answers (rust/oracles/mir/ops-catalog.jsonl, answered by main's class): the same catalog rows are a
     *  different Database on DuckDb and on Postgres (a bare {@code T} does not reach Postgres's table), a conversion
     *  is the dialect's template over the column's name quoted, and a dialect with no catalog refuses the column. */
    @Test
    void catalogModelsDatabaseIsTheLibrarys_perDialect() {
        List<CatalogModel.Column> rows = List.of(new CatalogModel.Column("x y", "UBIGINT", "UBIGINT", null, null, false),
                new CatalogModel.Column("a", "VARCHAR", "VARCHAR", null, null, false));
        CatalogModel.Database duck = CatalogModel.database("t::DB", "my schema", "orders", rows, new DuckDb(), true);
        assertEquals("###Relational\nDatabase t::DB\n(\n    Schema \"my schema\"\n    (\n        Table orders\n"
                + "        (\n            \"x y\" DECIMAL(20,0),\n            a VARCHAR(4096)\n        )\n    )\n)\n",
                duck.text());
        assertEquals("#>{t::DB.\"my schema\".orders}#", duck.accessor());
        assertEquals(List.of(new CatalogModel.Conversion("x y", "CAST(\"x y\" AS DECIMAL(20,0))")), duck.conversions());
        assertEquals(List.of(), duck.excluded());
        assertEquals(duck.conversions(), CatalogModel.copyConversions(rows, new DuckDb()));

        List<CatalogModel.Column> one = List.of(new CatalogModel.Column("c", "VARCHAR", "VARCHAR", null, null, false));
        assertEquals("###Relational\nDatabase t::DB\n(\n    Table T\n    (\n        c VARCHAR(4096)\n    )\n)\n",
                CatalogModel.database("t::DB", null, "T", one, new DuckDb(), false).text());
        assertEquals("###Relational\nDatabase t::DB\n(\n    Table \"T\"\n    (\n        c VARCHAR(4096)\n    )\n)\n",
                CatalogModel.database("t::DB", null, "T", one, new Postgres(), false).text());
        assertEquals("Orders", CatalogModel.ident("Orders", new DuckDb()));
        assertEquals("\"Orders\"", CatalogModel.ident("Orders", new Postgres()));
        assertEquals("\"a\"\"b\"", CatalogModel.sqlIdent("a\"b"));

        CatalogModel.Several several = CatalogModel.database("local::DB", List.of(
                new CatalogModel.Table("s", "t1", one, true), new CatalogModel.Table(null, "t2", one, false)),
                new DuckDb());
        assertEquals(2, several.tables().size());
        assertEquals("#>{local::DB.s.t1}#", several.tables().get(0).accessor());
        assertEquals(several.text(), several.tables().get(1).text());
        assertTrue(several.text().indexOf("Table t2") < several.text().indexOf("Schema s"), several.text());

        // main's refusals, by class and message
        assertEquals("the table 'T' has no columns", assertThrows(IllegalArgumentException.class,
                () -> CatalogModel.database("t::DB", null, "T", List.of(), new DuckDb(), true)).getMessage());
        assertEquals("the table 't2' is given twice", assertThrows(IllegalArgumentException.class,
                () -> CatalogModel.database("local::DB", List.of(new CatalogModel.Table(null, "t2", one, true),
                        new CatalogModel.Table(null, "t2", one, true)), new DuckDb())).getMessage());
        assertTrue(assertThrows(com.legend.sql.DialectCapability.class,
                () -> CatalogModel.database("t::DB", null, "T", one, new SQLite(), true)).getMessage()
                .startsWith("column 'c': "));
        // a dialect that is not the library's is refused by name; a null argument before the seam
        SqlDialect foreign = (SqlDialect) Proxy.newProxyInstance(SqlDialect.class.getClassLoader(),
                new Class<?>[] {SqlDialect.class}, (proxy, method, args) -> {
                    throw new AssertionError(method.getName());
                });
        assertTrue(assertThrows(IllegalStateException.class,
                () -> CatalogModel.database("t::DB", null, "T", one, foreign, true)).getMessage()
                .contains("is not one"));
        // ... and so is a subclass of a shadow that answers catalogType itself (main's class would ask that object)
        SqlDialect overriding = new DuckDb() {
            @Override
            public CatalogType catalogType(CatalogModel.Column column) {
                return CatalogType.asStored("Integer");
            }
        };
        assertTrue(assertThrows(IllegalStateException.class,
                () -> CatalogModel.database("t::DB", null, "T", one, overriding, true)).getMessage()
                .contains("answers catalogType or bareNameReaches itself"));
        // a subclass that overrides neither is the shadow it extends
        assertEquals(CatalogModel.database("t::DB", null, "T", one, new DuckDb(), true),
                CatalogModel.database("t::DB", null, "T", one, new DuckDb() { }, true));
        assertThrows(NullPointerException.class, () -> CatalogModel.database("t::DB", null, "T", null, new DuckDb(), true));
    }

    // ---- main's own class beside its shadow

    /** main's class {@code name}, defined from MAIN'S jar's bytes by a loader of its own: the class path holds the
     *  overlay's class of the name first (the one this test links) and main's second. Its nested classes are defined
     *  the same way; every other class is the test's own (main's {@code SqlRewriter}, the records). */
    private static Class<?> mains(String name) throws Exception {
        ClassLoader here = SqlShadowMembersTest.class.getClassLoader();
        List<java.net.URL> hits = java.util.Collections.list(here.getResources(name.replace('.', '/') + ".class"));
        assertEquals(2, hits.size(), name + " on the class path: " + hits);
        assertTrue(hits.get(0).toString().contains("libsql_doors.jar"), hits.toString());
        assertTrue(hits.get(1).toString().contains("libsql_dialect.jar"), hits.toString());
        String jar = hits.get(1).toString();
        String root = jar.substring(0, jar.length() - (name.replace('.', '/') + ".class").length());
        ClassLoader mains = new ClassLoader(here) {
            @Override
            protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
                if (!n.equals(name) && !n.startsWith(name + "$")) {
                    return super.loadClass(n, resolve);
                }
                synchronized (getClassLoadingLock(n)) {
                    Class<?> c = findLoadedClass(n);
                    if (c == null) {
                        try (java.io.InputStream in = new java.net.URI(root + n.replace('.', '/') + ".class").toURL()
                                .openStream()) {
                            byte[] bytes = in.readAllBytes();
                            c = defineClass(n, bytes, 0, bytes.length);
                        } catch (java.io.IOException | java.net.URISyntaxException e) {
                            throw new ClassNotFoundException(n, e);
                        }
                    }
                    return c;
                }
            }
        };
        Class<?> c = mains.loadClass(name);
        assertSame(mains, c.getClassLoader());
        return c;
    }

    /** A static method's answer, or its refusal as "class: message". */
    private static String answered(java.lang.reflect.Method m, Object arg) throws Exception {
        try {
            Object out = m.invoke(null, arg);
            return out instanceof Throwable t ? t.getClass().getName() + ": " + t.getMessage() : String.valueOf(out);
        } catch (java.lang.reflect.InvocationTargetException e) {
            return e.getCause().getClass().getName() + ": " + e.getCause().getMessage();
        }
    }

    /** THE DIFFERENTIAL: main's {@code DdlSpelling} itself beside the shadow, every public member, every kind, and
     *  sized and scaled types at their edges. */
    @Test
    void ddlSpellingIsMainsOnEveryInput_mainsClassRunBesideTheShadow() throws Exception {
        Class<?> mains = mains("com.legend.sql.dialect.DdlSpelling");
        Class<?> shadow = DdlSpelling.class;
        List<ColumnType> types = new ArrayList<>();
        for (ColumnType.Kind kind : ColumnType.Kind.values()) {
            types.add(new ColumnType.Plain(kind));
        }
        List<ColumnType.Sized> sized = new ArrayList<>();
        List<ColumnType.Scaled> scaled = new ArrayList<>();
        for (String kind : List.of("VARCHAR", "CHAR", "varbinary", "", "DOUBLE PRECISION", "a\"b", "\u00c4\ud83d\ude00")) {
            for (int n : List.of(0, 1, 20, -1, Integer.MAX_VALUE, Integer.MIN_VALUE)) {
                sized.add(new ColumnType.Sized(kind, n));
                scaled.add(new ColumnType.Scaled(kind, n, 2));
                scaled.add(new ColumnType.Scaled(kind, 38, n));
            }
        }
        types.addAll(sized);
        types.addAll(scaled);
        int compared = 0;
        for (ColumnType t : types) {
            assertEquals(answered(mains.getMethod("engineText", ColumnType.class), t),
                    answered(shadow.getMethod("engineText", ColumnType.class), t), "engineText " + t);
            compared++;
        }
        for (ColumnType.Sized z : sized) {
            assertEquals(answered(mains.getMethod("sized", ColumnType.Sized.class), z),
                    answered(shadow.getMethod("sized", ColumnType.Sized.class), z), "sized " + z);
            compared++;
        }
        for (ColumnType.Scaled c : scaled) {
            assertEquals(answered(mains.getMethod("scaled", ColumnType.Scaled.class), c),
                    answered(shadow.getMethod("scaled", ColumnType.Scaled.class), c), "scaled " + c);
            compared++;
        }
        for (ColumnType.Kind kind : ColumnType.Kind.values()) {
            assertEquals(answered(mains.getMethod("unspelled", ColumnType.Kind.class), kind),
                    answered(shadow.getMethod("unspelled", ColumnType.Kind.class), kind), "unspelled " + kind);
            compared++;
        }
        // 19 kinds + 42 sized + 84 scaled as engineText; 42 sized; 84 scaled; 19 unspelled
        assertEquals(19 + 42 + 84 + 42 + 84 + 19, compared);
    }

    /** THE DIFFERENTIAL: main's {@code SharedRelationsInPlace} itself beside the shadow, a fresh {@code all()} per
     *  statement as main's caller makes one: a relation read once, read twice (two copies, their aliases numbered), one
     *  shared relation reading another, a WITH that shares nothing, a statement with no WITH. */
    @Test
    void sharedRelationsInPlaceIsMainsOnEveryShape_mainsClassRunBesideTheShadow() throws Exception {
        Class<?> mains = mains("com.legend.sql.dialect.SharedRelationsInPlace");
        SqlSelect t = idOf(new SqlSource.Table("T", "t0", List.of(ID), false, Map.of(), NameQuoting.BARE), "t0");
        String let0 = SqlWith.SHARED_PREFIX + "0";
        String let1 = SqlWith.SHARED_PREFIX + "1";
        SqlSelect readsLet0 = idOf(new SqlSource.Cte(let0, "a", List.of(ID)), "a");
        SqlSelect readsLet1 = idOf(new SqlSource.Cte(let1, "b", List.of(ID)), "b");
        SqlSelect twice = idOf(new SqlSource.Join(new SqlSource.Cte(let0, "a", List.of(ID)),
                new SqlSource.Cte(let0, "b", List.of(ID)), SqlSource.Join.Kind.INNER,
                SqlExpr.Call.of(SqlFn.EQUAL, SqlExpr.Column.of("a", ID), SqlExpr.Column.of("b", ID))), "a");
        List<SqlQuery> shapes = List.of(
                new SqlWith(List.of(new SqlWith.Cte(let0, t, false)), readsLet0),
                new SqlWith(List.of(new SqlWith.Cte(let0, t, false)), twice),
                new SqlWith(List.of(new SqlWith.Cte(let0, t, false), new SqlWith.Cte(let1, readsLet0, false)),
                        readsLet1),
                new SqlWith(List.of(new SqlWith.Cte("kept", t, false), new SqlWith.Cte(let0, t, false)), twice),
                new SqlWith(List.of(new SqlWith.Cte("kept", t, false)),
                        idOf(new SqlSource.Cte("kept", "a", List.of(ID)), "a")),
                t);
        for (SqlQuery q : shapes) {
            com.legend.sql.SqlRewriter main = (com.legend.sql.SqlRewriter) mains.getMethod("all").invoke(null);
            assertSame(mains, main.getClass());
            SqlQuery mainsAnswer = main.rewriteRoot(q);
            SqlQuery shadowsAnswer = SharedRelationsInPlace.all().rewriteRoot(q);
            assertEquals(mainsAnswer, shadowsAnswer, String.valueOf(q));
            // returned as it came by both, or by neither
            assertEquals(mainsAnswer == q, shadowsAnswer == q, String.valueOf(q));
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
