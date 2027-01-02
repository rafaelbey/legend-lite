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
        // (a dialect that is not the layer's own, and a subclass that answers catalogType or bareNameReaches itself:
        // answered as main's class answers it -- catalogModelAnswersADialectThatIsNotTheLayersOwn_asMainsClassDoes)
        // a subclass that overrides neither is the shadow it extends
        assertEquals(CatalogModel.database("t::DB", null, "T", one, new DuckDb(), true),
                CatalogModel.database("t::DB", null, "T", one, new DuckDb() { }, true));
        assertThrows(NullPointerException.class, () -> CatalogModel.database("t::DB", null, "T", null, new DuckDb(), true));
    }

    // ---- CatalogModel and a dialect that is not the layer's own (stage S step S4, the coordinator's call 2,
    // 2026-12-30): main's class asks the object it is given, and so does the shadow

    /** What a test dialect says of a column, by the column's {@code dataType}: every {@link CatalogType.Read}, a
     *  conversion with no, one and two places for the column, a refusal; any other type name as stored. */
    private static CatalogType testCatalogType(CatalogModel.Column c) {
        return switch (c.dataType()) {
            case "CONV" -> CatalogType.converted("String", "to_json(%s)");
            case "CONV2" -> CatalogType.converted("Decimal(20, 0)", "CAST(%s AS DECIMAL(20,0)) /* %s */");
            case "CONV0" -> CatalogType.converted("Integer", "42");
            case "COPY" -> CatalogType.copyConverted("DateTime", "timezone('UTC', %s)");
            case "OUT" -> CatalogType.leftOut("no Database type holds bytes");
            case "REFUSE" -> throw new com.legend.sql.DialectCapability("no catalog type REFUSE here");
            default -> CatalogType.asStored(c.dataType());
        };
    }

    /** An outcome: the answer, or its refusal as "threw class: message" (a NullPointerException by its class alone:
     *  its message is the JVM's, which names the local variable or slot that was null). */
    private static Object outcome(java.util.concurrent.Callable<Object> call) {
        try {
            return call.call();
        } catch (Exception | Error thrown) {
            Throwable e = thrown instanceof java.lang.reflect.InvocationTargetException t ? t.getCause() : thrown;
            return "threw " + e.getClass().getName() + ": " + (e instanceof NullPointerException ? "" : e.getMessage());
        }
    }

    private static CatalogModel.Column col(String name, String type, boolean notNull) {
        return new CatalogModel.Column(name, type, type, null, null, notNull);
    }

    /** THE DIFFERENTIAL: MAIN'S {@code CatalogModel} ITSELF (main's jar's bytes, flag or no flag) beside the shadow,
     *  over dialects that are NOT the layer's own -- (1) an implementation of {@link SqlDialect} the layer does not
     *  have, (2) a subclass of a shadow that answers {@code catalogType} itself, (3) one that answers
     *  {@code bareNameReaches} itself (its catalog types the library's Postgres's) -- and every member: the Database
     *  of one table and of several, {@code copyConversions}, {@code ident}; convertible and not, with and without
     *  schemas, names that need quotes or cannot be carried, every way a column reads, and each refusal. Answers
     *  are equal as records, refusals in class and message. */
    @Test
    void catalogModelAnswersADialectThatIsNotTheLayersOwn_asMainsClassDoes() throws Exception {
        String model = "com.legend.sql.dialect.CatalogModel";
        // main's class, its private Part and its switch table from main's bytes; the five public records are the ones
        // SqlDialect.catalogType and this test name (the overlay's: main's declarations, member for member)
        Class<?> mains = mains(model, java.util.Set.of(model + "$Column", model + "$Conversion", model + "$Database",
                model + "$Table", model + "$Several"));
        java.lang.reflect.Method one = mains.getMethod("database", String.class, String.class, String.class,
                List.class, SqlDialect.class, boolean.class);
        java.lang.reflect.Method several = mains.getMethod("database", String.class, List.class, SqlDialect.class);
        java.lang.reflect.Method copy = mains.getMethod("copyConversions", List.class, SqlDialect.class);
        java.lang.reflect.Method ident = mains.getDeclaredMethod("ident", String.class, SqlDialect.class);
        ident.setAccessible(true);

        List<String> asked = new ArrayList<>();
        SqlDialect foreign = (SqlDialect) Proxy.newProxyInstance(SqlDialect.class.getClassLoader(),
                new Class<?>[] {SqlDialect.class}, (proxy, method, args) -> {
                    asked.add(method.getName());
                    return switch (method.getName()) {
                        case "catalogType" -> testCatalogType((CatalogModel.Column) args[0]);
                        case "bareNameReaches" -> ((String) args[0]).equals(((String) args[0]).toLowerCase(java.util.Locale.ROOT));
                        default -> throw new AssertionError(method.getName());
                    };
                });
        SqlDialect answersCatalogType = new DuckDb() {
            @Override
            public CatalogType catalogType(CatalogModel.Column column) {
                return testCatalogType(column);
            }
        };
        SqlDialect answersBareNames = new Postgres() {
            @Override
            public boolean bareNameReaches(String catalogName) {
                return catalogName.startsWith("o");
            }
        };
        Map<String, SqlDialect> dialects = new LinkedHashMap<>();
        dialects.put("another implementation", foreign);
        dialects.put("a shadow's subclass answering catalogType", answersCatalogType);
        dialects.put("a shadow's subclass answering bareNameReaches", answersBareNames);
        // the shape a dialect kept in Java under the swap has (the owner's ruling for Deephaven's at the resync): a class
        // that extends the shadows' BASE and is none of the twelve -- answering neither method (SqlDialect's defaults
        // refuse), catalogType alone, and both
        Class<?>[] direct = directOfBase();
        DIRECT_TYPES.set(null, (java.util.function.Function<CatalogModel.Column, CatalogType>)
                SqlShadowMembersTest::testCatalogType);
        dialects.put("the shadows' base's direct subclass, answering neither",
                made(direct[0]));
        dialects.put("the shadows' base's direct subclass, answering catalogType",
                made(direct[1]));
        dialects.put("the shadows' base's direct subclass, answering both",
                made(direct[2]));
        for (SqlDialect d : dialects.values()) {
            assertEquals(d.getClass().getName().contains("DirectOfBase"), d instanceof AnsiSqlRenderer
                    && !(d instanceof DuckDb) && !(d instanceof Postgres), d.getClass().getName());
        }

        List<CatalogModel.Column> mixed = List.of(col("id", "Integer", true), col("Items", "CONV", false),
                col("ts z", "COPY", true), col("blob", "OUT", false), col("q\"uote", "CONV2", false),
                col("line\nbreak", "Varchar(10)", false), col("back\\slash", "CONV0", false));
        List<CatalogModel.Column> postgres = List.of(col("Name", "VARCHAR", true), col("n", "INT4", false),
                col("j", "JSON", false), col("order id", "INT4", false));
        List<List<CatalogModel.Column>> columnLists = new ArrayList<>(List.of(mixed, postgres,
                List.of(col("only", "CONV", false)), List.of(col("a", "INT4", false), col("A", "INT4", false)),
                List.of(), List.of(col("x", "REFUSE", false)), List.of(col("gone", "OUT", false), col("o", "OUT", true)),
                List.of(col("ok", "INT4", false), col("x", "REFUSE", false), col("ok", "INT4", false))));
        List<String> paths = java.util.Arrays.asList("t::DB", "local::My::DB", null);
        List<String> schemas = java.util.Arrays.asList(null, "s", "other", "My Schema", "bad.schema", "q\"s");
        List<String> tables = List.of("orders", "Orders", "a\"b\\c", "t(1)", "two words", "x=y");

        int compared = 0;
        int answers = 0;
        java.util.Set<String> refusals = new TreeSet<>();
        for (Map.Entry<String, SqlDialect> d : dialects.entrySet()) {
            SqlDialect dialect = d.getValue();
            List<Object[]> calls = new ArrayList<>();   // what was asked, main's outcome, the shadow's
            for (List<CatalogModel.Column> columns : columnLists) {
                for (boolean convertible : new boolean[] {true, false}) {
                    for (String schema : schemas) {
                        for (String table : tables) {
                            String path = paths.get((calls.size() / 7) % paths.size());
                            calls.add(new Object[] {"database " + path + " " + schema + " " + table + " " + columns
                                    + " " + convertible,
                                    outcome(() -> one.invoke(null, path, schema, table, columns, dialect, convertible)),
                                    outcome(() -> CatalogModel.database(path, schema, table, columns, dialect,
                                            convertible))});
                        }
                    }
                }
                calls.add(new Object[] {"copyConversions " + columns,
                        outcome(() -> copy.invoke(null, columns, dialect)),
                        outcome(() -> CatalogModel.copyConversions(columns, dialect))});
            }
            List<List<CatalogModel.Table>> tableLists = List.of(
                    List.of(new CatalogModel.Table("s", "orders", mixed, true),
                            new CatalogModel.Table(null, "t2", postgres, false),
                            new CatalogModel.Table("s", "T3", postgres, true),
                            new CatalogModel.Table("Other One", "orders", mixed, false),
                            new CatalogModel.Table(null, "Orders", mixed, true)),
                    List.of(new CatalogModel.Table(null, "t", postgres, true)),
                    List.of(),
                    List.of(new CatalogModel.Table(null, "t", postgres, true),
                            new CatalogModel.Table(null, "t", mixed, false)),
                    List.of(new CatalogModel.Table("s", "t", postgres, true),
                            new CatalogModel.Table("s", "t", postgres, true)),
                    List.of(new CatalogModel.Table("s", "t", postgres, true), new CatalogModel.Table("s", "u", List.of(), true)),
                    List.of(new CatalogModel.Table("a.b", "t", postgres, true)),
                    List.of(new CatalogModel.Table(null, "only", List.of(col("only", "CONV", false)), false)));
            for (List<CatalogModel.Table> list : tableLists) {
                for (String path : paths) {
                    calls.add(new Object[] {"several " + path + " " + list,
                            outcome(() -> several.invoke(null, path, list, dialect)),
                            outcome(() -> CatalogModel.database(path, list, dialect))});
                }
            }
            for (String name : List.of("a", "A", "orders", "Orders", "a b", "a\"b", "a\\b", "", "_x1", "1x", "o\n")) {
                calls.add(new Object[] {"ident " + name, outcome(() -> ident.invoke(null, name, dialect)),
                        outcome(() -> CatalogModel.ident(name, dialect))});
            }
            // a null where main's class reads an argument: main's NullPointerException, where main throws it (after its
            // earlier refusals), the arguments going to main's logic as they came
            List<CatalogModel.Column> holdsNull = java.util.Arrays.asList(col("a", "INT4", false), null);
            List<CatalogModel.Table> tableNull = java.util.Arrays.asList(
                    new CatalogModel.Table(null, "t", postgres, true), null);
            calls.add(new Object[] {"database, a null table", outcome(() -> one.invoke(null, "p", "s", null, postgres, dialect, true)),
                    outcome(() -> CatalogModel.database("p", "s", null, postgres, dialect, true))});
            calls.add(new Object[] {"database, a null table, no columns",
                    outcome(() -> one.invoke(null, "p", "s", null, List.of(), dialect, true)),
                    outcome(() -> CatalogModel.database("p", "s", null, List.of(), dialect, true))});
            calls.add(new Object[] {"database, null columns", outcome(() -> one.invoke(null, "p", "s", "t", null, dialect, true)),
                    outcome(() -> CatalogModel.database("p", "s", "t", null, dialect, true))});
            calls.add(new Object[] {"database, a null column",
                    outcome(() -> one.invoke(null, "p", "bad.schema", "t", holdsNull, dialect, true)),
                    outcome(() -> CatalogModel.database("p", "bad.schema", "t", holdsNull, dialect, true))});
            calls.add(new Object[] {"several, null tables", outcome(() -> several.invoke(null, "p", null, dialect)),
                    outcome(() -> CatalogModel.database("p", null, dialect))});
            calls.add(new Object[] {"several, a null table", outcome(() -> several.invoke(null, "p", tableNull, dialect)),
                    outcome(() -> CatalogModel.database("p", tableNull, dialect))});
            calls.add(new Object[] {"copyConversions, null columns", outcome(() -> copy.invoke(null, null, dialect)),
                    outcome(() -> CatalogModel.copyConversions(null, dialect))});
            calls.add(new Object[] {"copyConversions, a null column", outcome(() -> copy.invoke(null, holdsNull, dialect)),
                    outcome(() -> CatalogModel.copyConversions(holdsNull, dialect))});
            calls.add(new Object[] {"ident, a null name", outcome(() -> ident.invoke(null, null, dialect)),
                    outcome(() -> CatalogModel.ident(null, dialect))});
            int before = answers;
            for (Object[] call : calls) {
                assertEquals(call[1], call[2], d.getKey() + ": " + call[0]);
                compared++;
                if (call[1] instanceof String s && s.startsWith("threw ")) {
                    assertTrue(!s.contains("IllegalStateException: CatalogModel's Database writer"), s);
                    refusals.add(s.substring(6, s.indexOf(':')));
                } else {
                    answers++;
                }
            }
            System.out.println("SqlShadowMembersTest: CatalogModel, " + d.getKey() + ": " + calls.size()
                    + " calls equal to main's class's, " + (answers - before) + " of them answers");
            // (a direct subclass that leaves bareNameReaches, or both, to SqlDialect's defaults is refused wherever a
            // plain name or a column is asked: main's refusal, and few answers)
            assertTrue(answers - before > (d.getKey().endsWith("answering neither")
                    || d.getKey().endsWith("subclass, answering catalogType") ? 5 : 50),
                    d.getKey() + " answers: " + (answers - before));
        }
        // per dialect: 8 column lists x (2 x 6 schemas x 6 tables + 1) + 8 table lists x 3 paths + 11 names + 9 nulls
        assertEquals(6 * (8 * 73 + 24 + 11 + 9), compared);
        // no call of CatalogModel's asked a direct subclass of the base for a library dialect: it has none
        assertEquals(List.of(), DIRECT_ASKED.get(null), "delegate() was asked");
        assertEquals(new TreeSet<>(List.of("com.legend.sql.DialectCapability", "java.lang.IllegalArgumentException",
                "java.lang.NullPointerException")), refusals, "the refusals' classes");
        assertTrue(asked.contains("catalogType") && asked.contains("bareNameReaches"), "the given object was asked");

        // main's answers, said once (the comparison above is with main's class; these say what it is about)
        CatalogModel.Database db = CatalogModel.database("t::DB", "My Schema", "Orders", mixed, foreign, false);
        assertEquals("###Relational\nDatabase t::DB\n(\n    Schema \"My Schema\"\n    (\n        Table \"Orders\"\n"
                + "        (\n            id Integer NOT NULL,\n            \"ts z\" DateTime NOT NULL,\n"
                + "            \"line\nbreak\" Varchar(10)\n        )\n    )\n)\n", db.text());
        assertEquals("#>{t::DB.\"My Schema\".\"Orders\"}#", db.accessor());
        assertEquals(List.of(new CatalogModel.Conversion("ts z", "timezone('UTC', \"ts z\")")), db.conversions());
        assertEquals(List.of("Items", "blob", "q\"uote", "back\\slash"), db.excluded());
        assertEquals(List.of(new CatalogModel.Conversion("Items", "to_json(\"Items\")"),
                new CatalogModel.Conversion("ts z", "timezone('UTC', \"ts z\")"),
                new CatalogModel.Conversion("q\"uote", "CAST(\"q\"\"uote\" AS DECIMAL(20,0)) /* \"q\"\"uote\" */"),
                new CatalogModel.Conversion("back\\slash", "42")), CatalogModel.copyConversions(mixed, answersCatalogType));
        // the layer's own are still the library's: Postgres folds a bare name, the subclass above says otherwise
        assertEquals("\"Orders\"", CatalogModel.ident("Orders", new Postgres()));
        assertEquals("\"Orders\"", CatalogModel.ident("Orders", answersBareNames));
        assertEquals("orders", CatalogModel.ident("orders", answersBareNames));
        assertEquals("\"T\"", CatalogModel.ident("T", foreign));

        // WHICH WAY A CALL WENT, by the one thing that tells: a null name is refused by the shadow BEFORE the seam with
        // the message `name` on the library's way (the listed null-argument row), and by main's logic with the JVM's
        // own message on the other. The layer's own -- each of the twelve shadows, a subclass that answers neither
        // method itself, the library's dialect object -- go to the library; the three dialects above do not.
        Map<String, SqlDialect> own = new LinkedHashMap<>();
        for (SqlDialect shadow : List.of(new BigQuery(), new ClickHouse(), new Databricks(), new DuckDb(), new H2(),
                new MariaDb(), new MongoDb(), new MySql(), new Postgres(), new SQLite(), new Snowflake(), new Trino())) {
            own.put(shadow.getClass().getSimpleName(), shadow);
        }
        assertEquals(12, own.size());
        own.put("a subclass of DuckDb answering neither", new DuckDb() { });
        own.put("the library's DuckDb", RustDialects.provider().dialect("DuckDb"));
        for (Map.Entry<String, SqlDialect> d : own.entrySet()) {
            assertEquals("name", assertThrows(NullPointerException.class,
                    () -> CatalogModel.ident(null, d.getValue())).getMessage(), d.getKey() + " goes to the library");
        }
        for (Map.Entry<String, SqlDialect> d : dialects.entrySet()) {
            assertTrue(!"name".equals(assertThrows(NullPointerException.class,
                    () -> CatalogModel.ident(null, d.getValue())).getMessage()), d.getKey() + " is asked as main asks");
        }
    }

    // ---- a dialect that extends the shadows' base and is none of the twelve (the follow-up of the coordinator's S4
    // call 2, 2026-12-30): what a dialect kept in Java under the swap would be

    /** The source of the three classes, compiled at run time against the class path AS THE JVM RESOLVES IT (the
     *  overlay's {@code AnsiSqlRenderer} first: the shadows' base, whose constructor takes nothing and whose
     *  {@code delegate()} is abstract) -- this test's own sources are compiled against //core, where the name is
     *  main's renderer (a constructor over a Lexicon, thirteen abstract members of its own), so no source of this
     *  file can extend the shadows' base in both configurations. */
    private static final String DIRECT_OF_BASE = """
            package com.legend.sql.dialect;
            public class DirectOfBase extends AnsiSqlRenderer {
                public static final java.util.List<String> ASKED = new java.util.concurrent.CopyOnWriteArrayList<>();
                public static java.util.function.Function<CatalogModel.Column, CatalogType> TYPES;
                @Override SqlDialect delegate() {
                    ASKED.add("delegate");
                    throw new IllegalStateException("DirectOfBase has no dialect of the library's");
                }
                private static UnsupportedOperationException none(String what) {
                    return new UnsupportedOperationException("DirectOfBase." + what);
                }
                @Override public com.legend.sql.SqlExpr.FloatLit.Kind floatLiteralKind() { throw none("floatLiteralKind"); }
                @Override public String render(com.legend.sql.SqlQuery q) { return "DirectOfBase's own Java: render"; }
                @Override public String renderInline(com.legend.sql.SqlQuery q) { return "DirectOfBase's own Java: renderInline"; }
                @Override public RenderedStatement renderStatement(com.legend.sql.SqlQuery q) { throw none("renderStatement"); }
                @Override public int timestampColumnDigits() { throw none("timestampColumnDigits"); }
                @Override public int finestTimestampDigits() { throw none("finestTimestampDigits"); }
                @Override public SqlDialect.RaiseReadBack raiseReadBack() { throw none("raiseReadBack"); }
                @Override public SqlDialect.DatabaseSettings databaseSettings() { throw none("databaseSettings"); }
                @Override public com.legend.sql.SqlSource deliver(SqlDialect.DataPayload p) { throw none("deliver"); }
                @Override public String physicalName(String n) { throw none("physicalName"); }
                @Override public String storedName(String n, boolean q) { throw none("storedName"); }
                @Override public SqlDialect.CsvLoad csvLoad(com.legend.sql.SqlDml.LoadCsv l) { throw none("csvLoad"); }
                @Override public String render(com.legend.sql.SqlDdl d) { throw none("render(ddl)"); }
                @Override public String render(com.legend.sql.SqlDml d) { throw none("render(dml)"); }
                @Override public RenderedStatement renderStatement(com.legend.sql.SqlDml d) { throw none("renderStatement(dml)"); }
                @Override public String insertColumnName(String n, boolean q) { throw none("insertColumnName"); }
            }
            class DirectOfBaseTypes extends DirectOfBase {
                @Override public CatalogType catalogType(CatalogModel.Column c) { return TYPES.apply(c); }
            }
            class DirectOfBaseBoth extends DirectOfBaseTypes {
                @Override public boolean bareNameReaches(String n) { return !n.isEmpty() && n.charAt(0) != 'o'; }
            }
            """;

    /** {@code source} compiled by the JDK's own compiler against {@code classPath}: the directory of its classes. */
    private static java.nio.file.Path compiled(String name, String source, String classPath) throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("compiled-" + name);
        java.nio.file.Path file = dir.resolve(name + ".java");
        java.nio.file.Files.writeString(file, source);
        javax.tools.JavaCompiler javac = javax.tools.ToolProvider.getSystemJavaCompiler();
        assertTrue(javac != null, "the test's JVM has no compiler");
        java.io.ByteArrayOutputStream said = new java.io.ByteArrayOutputStream();
        int rc = javac.run(null, said, said, "-proc:none", "-nowarn", "-cp", classPath, "-d", dir.toString(),
                file.toString());
        assertEquals(0, rc, said.toString(java.nio.charset.StandardCharsets.UTF_8));
        return dir;
    }

    /** A new object of a class defined here (its constructor may be the package's). */
    private static SqlDialect made(Class<?> type) throws Exception {
        java.lang.reflect.Constructor<?> c = type.getDeclaredConstructor();
        c.setAccessible(true);
        return (SqlDialect) c.newInstance();
    }

    private static Class<?>[] directOfBase;
    private static java.lang.reflect.Field DIRECT_TYPES;
    private static java.lang.reflect.Field DIRECT_ASKED;

    /** The three classes, compiled once by the JDK's own compiler and defined in THIS test's loader, package and
     *  protection domain (the test's jar): the same run-time package as the shadows' base, as a class of
     *  {@code com.legend.sql.dialect} in a jar that is not the overlay's is. */
    private static synchronized Class<?>[] directOfBase() throws Exception {
        if (directOfBase == null) {
            ClassLoader here = SqlShadowMembersTest.class.getClassLoader();
            String base = String.valueOf(here.getResource("com/legend/sql/dialect/AnsiSqlRenderer.class"));
            assertTrue(base.contains("libsql_doors.jar"), "the base on the class path is the overlay's: " + base);
            java.nio.file.Path dir = compiled("DirectOfBase", DIRECT_OF_BASE, System.getProperty("java.class.path"));
            java.lang.invoke.MethodHandles.Lookup lookup = java.lang.invoke.MethodHandles.lookup();
            Class<?>[] out = new Class<?>[3];
            String[] names = {"DirectOfBase", "DirectOfBaseTypes", "DirectOfBaseBoth"};
            for (int i = 0; i < 3; i++) {
                out[i] = lookup.defineClass(java.nio.file.Files.readAllBytes(
                        dir.resolve("com/legend/sql/dialect/" + names[i] + ".class")));
                assertSame(here, out[i].getClassLoader());
            }
            assertSame(AnsiSqlRenderer.class, out[0].getSuperclass());
            assertTrue(AnsiSqlRenderer.class.getProtectionDomain().getCodeSource().getLocation().getPath()
                    .endsWith("libsql_doors.jar"));
            assertTrue(!out[0].getProtectionDomain().getCodeSource().getLocation().getPath()
                    .endsWith("libsql_doors.jar"), "the direct subclass is not of the overlay's jar");
            DIRECT_TYPES = out[0].getField("TYPES");
            DIRECT_ASKED = out[0].getField("ASKED");
            directOfBase = out;
        }
        return directOfBase;
    }

    /** WHAT SUCH A CLASS'S OTHER DOORS DO UNDER THE SWAP, each measured by a call and printed (the state as it is, for
     *  the lead: nothing outside {@code CatalogModel} is changed here, and only what cannot be otherwise is held):
     *  (1) a direct subclass of the shadows' base compiled against it; (2) a dialect class compiled against MAIN'S
     *  base -- main's own {@code DuckDb} from main's jar's bytes, defined beside the overlay as a dialect module
     *  outside the layer would be linked -- which is what main's Deephaven dialect is. */
    @Test
    void aDialectThatExtendsTheBaseAndIsNoneOfTheTwelve_itsOtherDoorsUnderTheSwap() throws Exception {
        SqlDialect direct = made(directOfBase()[0]);
        SqlSelect t = idOf(new SqlSource.Table("T", "t0", List.of(ID), false, Map.of(), NameQuoting.BARE), "t0");
        Map<String, Object> doors = new LinkedHashMap<>();
        doors.put("render(query), its own method (abstract in the base)", outcome(() -> direct.render(t)));
        doors.put("inlineRows(payload), the base's", outcome(() -> direct.inlineRows(null)));
        doors.put("passed(query), the base's", outcome(() -> ((AnsiSqlRenderer) direct).passed(t)));
        doors.put("sessionSetup(), SqlDialect's default", outcome(direct::sessionSetup));
        doors.put("script(statements), SqlDialect's default", outcome(() -> direct.script(List.of("a", "b;"))));
        doors.put("hostOperations(), SqlDialect's default",
                outcome(() -> direct.hostOperations().getClass().getName()));
        doors.put("catalogColumnsQuery, SqlDialect's default", outcome(() -> direct.catalogColumnsQuery("s", "t")));
        doors.put("RustDialects.passed(it, query): the provider's own hand-off",
                outcome(() -> RustDialects.provider().passed(direct, t)));
        doors.put("RustDialects.dialect(its simple name).render(query)",
                outcome(() -> RustDialects.provider().dialect(direct.getClass().getSimpleName()).render(t)));
        for (Map.Entry<String, Object> d : doors.entrySet()) {
            System.out.println("SqlShadowMembersTest: a direct subclass of the shadows' base, " + d.getKey() + " -> "
                    + d.getValue());
        }
        // what cannot be otherwise: its own method is its own Java; the base's doors ask its delegate()
        assertEquals("DirectOfBase's own Java: render", doors.get("render(query), its own method (abstract in the base)"));
        assertEquals("threw java.lang.IllegalStateException: DirectOfBase has no dialect of the library's",
                doors.get("inlineRows(payload), the base's"));
        ((List<?>) DIRECT_ASKED.get(null)).clear();

        // (2) compiled against MAIN'S base (main's jar first on the compiler's class path), defined in this test's
        // loader and package, where the name AnsiSqlRenderer links to the shadows' base
        ClassLoader here = SqlShadowMembersTest.class.getClassLoader();
        List<java.net.URL> bases = java.util.Collections.list(
                here.getResources("com/legend/sql/dialect/AnsiSqlRenderer.class"));
        assertEquals(2, bases.size(), bases.toString());
        assertTrue(bases.get(1).toString().contains("libsql_dialect.jar"), bases.toString());
        String mainsJar = java.nio.file.Path.of(new java.net.URI(bases.get(1).toString()
                .replaceFirst("^jar:", "").replaceFirst("!/.*$", ""))).toString();
        java.nio.file.Path dir = compiled("CompiledAgainstMainsBase", COMPILED_AGAINST_MAINS_BASE,
                mainsJar + java.io.File.pathSeparator + System.getProperty("java.class.path"));
        Class<?> againstMains = java.lang.invoke.MethodHandles.lookup().defineClass(java.nio.file.Files.readAllBytes(
                dir.resolve("com/legend/sql/dialect/CompiledAgainstMainsBase.class")));
        assertSame(AnsiSqlRenderer.class, againstMains.getSuperclass());
        Object linked = outcome(() -> made(againstMains));
        System.out.println("SqlShadowMembersTest: a dialect compiled against main's base, linked against the shadows'"
                + " base, new -> " + linked);
        if (linked instanceof SqlDialect dialect) {
            for (String name : List.of("render", "renderInline", "renderStatement")) {
                java.lang.reflect.Method m = SqlDialect.class.getMethod(name, SqlQuery.class);
                System.out.println("SqlShadowMembersTest: a dialect compiled against main's base, " + name + " -> "
                        + outcome(() -> m.invoke(dialect, t)));
            }
            System.out.println("SqlShadowMembersTest: a dialect compiled against main's base, CatalogModel.ident -> "
                    + outcome(() -> CatalogModel.ident("Orders", dialect)) + " / "
                    + outcome(() -> CatalogModel.ident("orders", dialect)));
        }
    }

    /** A dialect as a module outside the layer writes one against main: main's base's constructor over a Lexicon,
     *  main's base's abstract members, and the render doors INHERITED from main's base. */
    private static final String COMPILED_AGAINST_MAINS_BASE = """
            package com.legend.sql.dialect;
            public class CompiledAgainstMainsBase extends AnsiSqlRenderer {
                public CompiledAgainstMainsBase() { super(DuckDb.LEXICON); }
                private static UnsupportedOperationException none(String what) {
                    return new UnsupportedOperationException("CompiledAgainstMainsBase." + what);
                }
                @Override protected String product() { return "CompiledAgainstMainsBase"; }
                @Override protected java.util.List<com.legend.sql.SqlRewriter> passes() { return java.util.List.of(); }
                @Override protected SqlWriter call(SqlWriter w, com.legend.sql.SqlExpr.Call c, int p) { throw none("call"); }
                @Override protected String jsonKindName(com.legend.sql.JsonKind k) { throw none("jsonKindName"); }
                @Override protected String typeofName(com.legend.sql.SqlType.Scalar t) { throw none("typeofName"); }
                @Override protected SqlWriter floatToText(SqlWriter w, com.legend.sql.SqlExpr x) { throw none("floatToText"); }
                @Override protected SqlWriter reducer(SqlWriter w, com.legend.sql.SqlAgg.Reducer r) { throw none("reducer"); }
                @Override protected int literalFractionDigits() { return 9; }
                @Override protected String scalarTypeName(com.legend.sql.SqlType.Scalar s) { throw none("scalarTypeName"); }
                @Override protected String structTypeName(com.legend.sql.SqlType.Struct s) { throw none("structTypeName"); }
                @Override protected String formatText(com.legend.sql.SqlExpr.FormatLit f) { throw none("formatText"); }
                @Override protected String ddlType(com.legend.sql.SqlDdl.ColumnType t) { throw none("ddlType"); }
                @Override public int timestampColumnDigits() { return 6; }
                @Override public int finestTimestampDigits() { return 6; }
                @Override public SqlDialect.RaiseReadBack raiseReadBack() { throw none("raiseReadBack"); }
                @Override public SqlDialect.DatabaseSettings databaseSettings() { throw none("databaseSettings"); }
                @Override public com.legend.sql.SqlSource deliver(SqlDialect.DataPayload p) { throw none("deliver"); }
                @Override public CatalogType catalogType(CatalogModel.Column c) { return CatalogType.asStored(c.dataType()); }
                @Override public boolean bareNameReaches(String n) { return !n.isEmpty() && n.charAt(0) != 'O'; }
            }
            """;

    // ---- main's own class beside its shadow

    /** main's class {@code name}, defined from MAIN'S jar's bytes by a loader of its own: the class path holds the
     *  overlay's class of the name first (the one this test links) and main's second. Its nested classes are defined
     *  the same way; every other class is the test's own (main's {@code SqlRewriter}, the records). */
    private static Class<?> mains(String name) throws Exception {
        return mains(name, java.util.Set.of());
    }

    /** As {@link #mains(String)}, but the nested classes {@code shared} are the test's own (the overlay's): the types
     *  a class of the test's loader hands main's class and reads back. */
    private static Class<?> mains(String name, java.util.Set<String> shared) throws Exception {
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
                if ((!n.equals(name) && !n.startsWith(name + "$")) || shared.contains(n)) {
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
        // SelectMergeQueriedOperandsTest, holds each to what the renderer writes; SQLite's is 58 at e1ec68ff6f
        // (JSON_DATE_TIME, which comes with the replay of the pass that writes it: dialect.JsonDateTime)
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
