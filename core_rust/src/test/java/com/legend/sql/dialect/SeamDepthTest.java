// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.sql.dialect;

import com.legend.ffi.RustDialect;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE SWAPPED PRODUCT ANSWERS A TREE AS DEEP AS MAIN'S JAVA ANSWERS (stage S, step S3; the coordinator's ruling: a
 * tree main answers and the swapped product refuses or dies on is a behaviour difference). Main's renderers hold the
 * tree; the shadow writes it as JSON for the library, a recursion of its own that overflows a thread's stack before
 * main's renderer would (MEASURED, docs/rust-port/sql-fuzz/depth-main.tsv: groups nested 24,647 levels of JSON are
 * answered by main's Trino on a 2 MB thread, and the hand-off's writer overflows from 15,431 warmed and from 3,743 in
 * a cold JVM). Each test builds a shape AT MAIN'S DEEPEST MEASURED ANSWER, renders it with MAIN'S OWN DIALECT (main's
 * classes from main's jar by a loader of their own, on a thread whose stack holds main's recursion in a cold JVM) and
 * with the shadow ON A SMALL THREAD, where the hand-off's own recursion is sure to overflow: the shadow's text is
 * main's, and the hand-off was made again on a deep stack ({@link RustDialect#handed}). Past the seam's limit the
 * shadow throws main's class, {@link StackOverflowError}.
 */
class SeamDepthTest {

    private static final String PACKAGE = "com.legend.sql.dialect.";

    private static final List<OutputCol> COLUMNS = List.of(new OutputCol("n", SqlType.Scalar.BIGINT, true));

    private static final SqlSource TABLE = new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE);

    private static SqlQuery over(SqlExpr x, SqlSource from) {
        return new SqlSelect(List.of(new SqlSelect.Projection(x, "v", null)), false, from, null, List.of(), null,
                null, List.of(), null, null, List.of());
    }

    /** {@code body} on a thread of {@code stackBytes} of stack; what it throws is thrown here. */
    private static <T> T onAThreadOf(long stackBytes, Callable<T> body) throws Exception {
        Object[] out = new Object[2];
        Thread t = new Thread(null, () -> {
            try {
                out[0] = body.call();
            } catch (Throwable e) {
                out[1] = e;
            }
        }, "seam-depth-test", stackBytes);
        t.start();
        t.join();
        if (out[1] instanceof Error e) {
            throw e;
        }
        if (out[1] instanceof Exception e) {
            throw e;
        }
        @SuppressWarnings("unchecked")
        T answer = (T) out[0];
        return answer;
    }

    /** Main's dialect {@code simpleName}: main's layer defined from main's jar (the class path's second copy) by one
     *  loader of its own, as {@link SeamRefusalClassesTest} makes it. */
    private static Object mains(String simpleName) throws Exception {
        String name = PACKAGE.replace('.', '/') + "AnsiSqlRenderer.class";
        List<java.net.URL> hits = java.util.Collections.list(SeamDepthTest.class.getClassLoader().getResources(name));
        assertEquals(2, hits.size(), name + " on the class path: " + hits);
        assertTrue(hits.get(0).toString().contains("libsql_doors.jar"), hits.toString());
        assertTrue(hits.get(1).toString().contains("libsql_dialect.jar"), hits.toString());
        String jar = hits.get(1).toString();
        String root = jar.substring(0, jar.length() - name.length());
        ClassLoader here = SeamDepthTest.class.getClassLoader();
        ClassLoader mains = new ClassLoader(here) {
            @Override
            protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
                if (!n.startsWith(PACKAGE)) {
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
        Class<?> c = mains.loadClass(PACKAGE + simpleName);
        assertSame(mains, c.getClassLoader());
        assertTrue(c != Class.forName(PACKAGE + simpleName), simpleName + " is the overlay's");
        return c.getConstructor().newInstance();
    }

    /** Main's dialects made so far, one of a name (a ladder asks one dialect at many depths: its code stays warm). */
    private static final Map<String, Object> MAINS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Object mainsOnce(String simpleName) throws Exception {
        Object made = MAINS.get(simpleName);
        if (made == null) {
            made = mains(simpleName);
            MAINS.put(simpleName, made);
        }
        return made;
    }

    /** Main's text: main's own dialect on a thread of 2 GiB of stack (its recursion in a cold JVM takes several
     *  times the stack it takes warmed, where the depths were measured). */
    private static String mainsText(String simpleName, SqlQuery q) throws Exception {
        Object dialect = mains(simpleName);
        java.lang.reflect.Method render = dialect.getClass().getMethod("render", SqlQuery.class);
        return onAThreadOf(2L << 30, () -> (String) render.invoke(dialect, q));
    }

    /** The shadow's text asked on a thread of 256 KB, and whether the hand-off was made again on a deep stack. */
    private static String shadowsText(SqlDialect shadow, SqlQuery q) throws Exception {
        String jar = shadow.getClass().getProtectionDomain().getCodeSource().getLocation().getPath();
        assertTrue(jar.endsWith("libsql_doors.jar"), shadow.getClass().getName() + " was loaded from " + jar);
        long before = RustDialect.deepHandOffs();
        String text = onAThreadOf(256 << 10, () -> shadow.render(q));
        assertEquals(before + 1, RustDialect.deepHandOffs(), "the hand-off was not made again on a deep stack");
        return text;
    }

    private static SqlExpr column() {
        return SqlExpr.Column.of("t0", COLUMNS, "n");
    }

    @Test
    void aShallowTreesHandOffIsMadeOnce() throws Exception {
        SqlQuery q = over(new SqlExpr.Group(column()), TABLE);
        long before = RustDialect.deepHandOffs();
        String text = new Trino().render(q);
        assertEquals(before, RustDialect.deepHandOffs());
        assertEquals(mainsText("Trino", q), text);
    }

    @Test
    void groupsAtMainsDeepestAnswerAreAnsweredAsMainAnswersThem() throws Exception {
        // main's deepest answer of the shape: 24,647 levels of JSON at Trino (24,640 groups; the measurement's row
        // "groups", docs/rust-port/SQL_FUZZ.md round 3)
        SqlExpr e = column();
        for (int i = 0; i < 24_640; i++) {
            e = new SqlExpr.Group(e);
        }
        SqlQuery q = over(e, TABLE);
        String mains = mainsText("Trino", q);
        assertEquals(24_640, mains.chars().filter(c -> c == '(').count());
        assertEquals(mains, shadowsText(new Trino(), q));
    }

    @Test
    void selectsInFromAtMainsDeepestAnswerAreAnsweredAsMainAnswersThem() throws Exception {
        // main's deepest answer of the shape at Postgres: 18,951 levels of JSON (9,472 selects, each the next one's
        // FROM, all of its columns), which its passes fold into one select -- the tree crosses the hand-off whole,
        // and the library folds it as main does
        SqlQuery q = over(column(), TABLE);
        for (int i = 0; i < 9_472; i++) {
            q = new SqlSelect(List.of(), false, new SqlSource.Subselect(q, "s", null), null, List.of(), null, null,
                    List.of(), null, null, List.of());
        }
        String mains = mainsText("Postgres", q);
        assertTrue(mains.startsWith("SELECT "), mains.length() + " chars");
        assertEquals(mains, shadowsText(new Postgres(), q));
    }

    @Test
    void aConcatChainAtMainsDeepestAnswerIsAnsweredAsMainAnswersIt() throws Exception {
        // main's deepest answer of the shape: 37,895 levels of JSON at Trino (18,944 calls, each the next one's first
        // argument): the deepest answer main was seen to give on an expression whose JSON is as long as the tree
        // (a nest of typed struct or array literals is deeper still, 52,807 levels at MongoDb: the tests of the type
        // table below)
        SqlExpr e = new SqlExpr.StringLit("a");
        for (int i = 0; i < 18_944; i++) {
            e = new SqlExpr.Call(SqlFn.CONCAT, List.of(e, new SqlExpr.StringLit("b")));
        }
        SqlQuery q = over(e, TABLE);
        String mains = mainsText("Trino", q);
        assertTrue(mains.length() > 18_944 * 5, mains.length() + " chars");
        assertEquals(mains, shadowsText(new Trino(), q));
    }

    @Test
    void aTreePastTheSeamsLimitIsRefusedWithMainsClass() throws Exception {
        // 65,600 groups: more than the 65,536 levels of JSON the seam reads (lite_sql::MAX_DEPTH), a depth at which
        // main's own stack has ended on every shape measured: the library's refusal is main's StackOverflowError
        // (the JVM's own has no message; the seam's names its limit); the hand-off is made again once (its own
        // recursion overflowed first), and the library's refusal is not asked a second time
        SqlExpr e = column();
        for (int i = 0; i < 65_600; i++) {
            e = new SqlExpr.Group(e);
        }
        SqlQuery q = over(e, TABLE);
        long before = RustDialect.deepHandOffs();
        StackOverflowError refused = assertThrows(StackOverflowError.class,
                () -> onAThreadOf(256 << 10, () -> new Trino().render(q)));
        assertEquals("a MIR nests more than 65536 levels of JSON outside its types", refused.getMessage());
        assertEquals(before + 1, RustDialect.deepHandOffs());
    }

    // ---- a nest of typed literals: the hand-off's type table (stage S, step S4)

    /** {@code n} struct literals of one field (or array literals of one element), each the next one's value, over
     *  the literal 1: main's constructors type each from the one inside it (SqlTyping.structLitType, arrayLitType),
     *  so the nest's types are n objects, each holding the one below. */
    private static SqlExpr literals(boolean struct, int n) {
        SqlExpr e = new SqlExpr.IntLit(1);
        for (int i = 0; i < n; i++) {
            e = struct ? new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("f", e)))
                    : new SqlExpr.ArrayLit(List.of(e));
        }
        return e;
    }

    /** Main's text and the shadow's of {@code q}: main's dialect (one of a name) on a thread of 2 GiB of stack,
     *  the shadow on a thread of the default stack. */
    private static void assertAnsweredAsMain(String simpleName, SqlDialect shadow, SqlQuery q, String what)
            throws Exception {
        Object dialect = mainsOnce(simpleName);
        java.lang.reflect.Method render = dialect.getClass().getMethod("render", SqlQuery.class);
        String mains = onAThreadOf(2L << 30, () -> (String) render.invoke(dialect, q));
        String shadows = onAThreadOf(0, () -> shadow.render(q));
        assertTrue(mains.equals(shadows), what + ": main's text is " + mains.length() + " chars, the shadow's "
                + shadows.length());
    }

    @Test
    void nestedStructLiteralsAreAnsweredAsMainAnswersThemAtEveryRungToMainsDeepestAnswer() throws Exception {
        // main's deepest answer of the shape: 17,600 nested struct literals at MongoDb, 52,807 levels of JSON
        // (docs/rust-port/sql-fuzz/depth-main.tsv). Written with each literal's type in place the hand-off's text
        // was the square of the nest -- 25,182,408 chars at 1,000, 7.8 thousand million at 17,600 -- and the swapped
        // product's JVM ended in OutOfMemoryError in the writer (MEASURED at -Xmx4g, 5,000 nested); through the
        // type table the text is as long as the nest, and the answer main's at every rung
        for (int n : new int[] {1, 2, 3, 550, 1_100, 2_200, 4_400, 8_800, 13_200, 17_600}) {
            assertAnsweredAsMain("MongoDb", new MongoDb(), over(literals(true, n), TABLE), n + " struct literals");
        }
        // and at main's deepest from a small thread: the hand-off made again on a deep stack, the answer the same
        SqlQuery deepest = over(literals(true, 17_600), TABLE);
        String mains = mainsText("MongoDb", deepest);
        assertEquals(17_600, mains.split("\\{\"f\": ", -1).length - 1);
        assertEquals(mains, shadowsText(new MongoDb(), deepest));
    }

    @Test
    void nestedArrayLiteralsAreAnsweredAsMainAnswersThemAtEveryRungToMainsDeepestAnswer() throws Exception {
        // main's deepest answer of the shape: 20,544 nested array literals at Trino (and DuckDb, H2, Databricks,
        // MongoDb), 41,095 levels of JSON
        for (int n : new int[] {1, 2, 3, 642, 1_284, 2_568, 5_136, 10_272, 15_408, 20_544}) {
            assertAnsweredAsMain("Trino", new Trino(), over(literals(false, n), TABLE), n + " array literals");
        }
        SqlQuery deepest = over(literals(false, 20_544), TABLE);
        String mains = mainsText("Trino", deepest);
        assertEquals(20_544, mains.split("ARRAY\\[", -1).length - 1);
        assertEquals(mains, shadowsText(new Trino(), deepest));
    }

    @Test
    void nestsOfTypedLiteralsAtOtherDialectsDeepestAnswersAreAnsweredAsMainAnswersThem() throws Exception {
        // the same two shapes at other dialects, each at main's own deepest answer there (depth-main.tsv, render /
        // platform / jit). The dialects whose own Java takes seconds at that depth (DuckDb, H2, Postgres, Snowflake:
        // 2 to 12 s a cell cold) are held by the scratch ladder of the step, not by this small test
        assertAnsweredAsMain("MongoDb", new MongoDb(), over(literals(false, 20_544), TABLE), "arrays at MongoDb");
        assertAnsweredAsMain("Databricks", new Databricks(), over(literals(false, 20_544), TABLE),
                "arrays at Databricks");
        assertAnsweredAsMain("MySql", new MySql(), over(literals(false, 13_696), TABLE), "arrays at MySql");
        assertAnsweredAsMain("MariaDb", new MariaDb(), over(literals(true, 13_696), TABLE), "structs at MariaDb");
        assertAnsweredAsMain("Databricks", new Databricks(), over(literals(true, 8_192), TABLE),
                "structs at Databricks");
    }

    /** The chars of the args the shim hands the library for {@code q}, and the entries of their type table: with
     *  the hand-off's table open ({@code tabled}), or with every type in place, as main's MirJson writes a plan. */
    private static long[] handOff(SqlQuery q, boolean tabled) throws Exception {
        return onAThreadOf(1L << 30, () -> {
            Map<String, Object> args = new java.util.LinkedHashMap<>();
            if (!tabled) {
                args.put("query", com.legend.executionplan.SeamMirJson.query(q));
                return new long[] {com.legend.json.Json.toCompact(args).length(), 0};
            }
            try (com.legend.executionplan.SeamMirJson.TypeTable types =
                    com.legend.executionplan.SeamMirJson.typeTable()) {
                args.put("query", com.legend.executionplan.SeamMirJson.query(q));
                args.put("types", types.written());
                return new long[] {com.legend.json.Json.toCompact(args).length(), types.written().size()};
            }
        });
    }

    @Test
    void theHandOffsTextOfANestOfTypedLiteralsIsAsLongAsTheNest() throws Exception {
        for (boolean struct : new boolean[] {true, false}) {
            // in place: the square (twice the literals, four times the text) ...
            long small = handOff(over(literals(struct, 250), TABLE), false)[0];
            long large = handOff(over(literals(struct, 500), TABLE), false)[0];
            assertTrue(large * 10 > small * 39, small + " chars at 250 literals in place, " + large + " at 500");
            // ... with the table: the nest (each literal's type one entry, the innermost's in place)
            long[] at2k = handOff(over(literals(struct, 2_000), TABLE), true);
            long[] at4k = handOff(over(literals(struct, 4_000), TABLE), true);
            assertEquals(1_999, at2k[1]);
            assertEquals(3_999, at4k[1]);
            assertTrue(at4k[0] * 10 < at2k[0] * 21, at2k[0] + " chars at 2,000 literals, " + at4k[0] + " at 4,000");
            assertTrue(at4k[0] < 4_000 * 400, at4k[0] + " chars at 4,000 literals");
        }
        // a statement with no type that holds a type that holds types crosses in main's text: its table is empty
        SqlQuery flat = over(new SqlExpr.ArrayLit(List.of(column(), new SqlExpr.IntLit(2))), TABLE);
        long[] tabled = handOff(flat, true);
        assertEquals(0, tabled[1]);
        assertEquals(handOff(flat, false)[0] + ",\"types\":[]".length(), tabled[0]);
    }

    @Test
    void theTreeAfterThePassesComesBackThroughTheTypeTableAsMainsTree() throws Exception {
        // the library writes the tree back (the seam's `passed`): in place its text is the square too; through the
        // answer's table the records read share what the library's tree shares, and the tree is main's own
        for (boolean struct : new boolean[] {true, false}) {
            String name = struct ? "MongoDb" : "Trino";
            AnsiSqlRenderer shadow = struct ? new MongoDb() : new Trino();
            Object dialect = mainsOnce(name);
            Class<?> ansi = dialect.getClass();
            while (!ansi.getSimpleName().equals("AnsiSqlRenderer")) {
                ansi = ansi.getSuperclass();
            }
            java.lang.reflect.Method passed = ansi.getDeclaredMethod("passed", SqlQuery.class);
            passed.setAccessible(true);
            java.lang.reflect.Method render = dialect.getClass().getMethod("render", SqlQuery.class);
            // 4,400 nested: the two trees are equal as records (a deep equals is the square of the nest: main's
            // records compare a type by value)
            SqlQuery q = over(literals(struct, 4_400), TABLE);
            SqlQuery mains = onAThreadOf(2L << 30, () -> (SqlQuery) passed.invoke(dialect, q));
            SqlQuery shadows = onAThreadOf(0, () -> shadow.passed(q));
            assertTrue(onAThreadOf(2L << 30, () -> mains.equals(shadows)), "the tree after the passes, "
                    + (struct ? "struct" : "array") + " literals");
            // main's deepest answer of the shape (17,600 at MongoDb, 20,544 at Trino): the tree comes back, and
            // main's own renderer writes of it what it writes of main's tree
            SqlQuery deepest = over(literals(struct, struct ? 17_600 : 20_544), TABLE);
            SqlQuery mainsDeepest = onAThreadOf(2L << 30, () -> (SqlQuery) passed.invoke(dialect, deepest));
            SqlQuery shadowsDeepest = onAThreadOf(0, () -> shadow.passed(deepest));
            String ofMains = onAThreadOf(2L << 30, () -> (String) render.invoke(dialect, mainsDeepest));
            String ofShadows = onAThreadOf(2L << 30, () -> (String) render.invoke(dialect, shadowsDeepest));
            assertTrue(ofMains.equals(ofShadows), "the tree after the passes at main's deepest, "
                    + (struct ? "struct" : "array") + " literals");
        }
    }

    /** {@code n} struct literals of two fields, each over the one before: the first field's value is the literal
     *  before, the second a column of that literal's own type -- the same type object twice, so the nest's types
     *  are n objects that stand, written in place, for two to the n. */
    private static SqlExpr doubled(int n) {
        SqlExpr e = new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("f", new SqlExpr.IntLit(1))));
        for (int i = 0; i < n; i++) {
            e = new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("f", e),
                    new SqlExpr.StructLit.Field("g", new SqlExpr.Column("t0", "n", e.type(), null))));
        }
        return e;
    }

    @Test
    void aTypeThatHoldsOneTypeTwiceALevelIsAnsweredAsMainAnswersItAtEveryLevel() throws Exception {
        // n levels: n records in main's heap, 2^n type objects written in place. Main answers wherever nothing of
        // its Java reads the type through (MEASURED: 40 levels at these dialects in milliseconds); the hand-off's
        // table is as large as its ENTRIES, and nothing in the library reads a type once a holder (lite_sql's
        // SqlType: equal by identity first, hashed and keyed once a shared part)
        for (int n : new int[] {12, 16, 24, 32, 40}) {
            SqlQuery q = over(doubled(n), TABLE);
            assertAnsweredAsMain("MongoDb", new MongoDb(), q, n + " levels of a type held twice, MongoDb");
            assertAnsweredAsMain("Postgres", new Postgres(), q, n + " levels of a type held twice, Postgres");
            assertAnsweredAsMain("MariaDb", new MariaDb(), q, n + " levels of a type held twice, MariaDb");
            assertAnsweredAsMain("Databricks", new Databricks(), q, n + " levels of a type held twice, Databricks");
        }
        SqlQuery at40 = over(doubled(40), TABLE);
        assertEquals(40 + 1, mainsText("MongoDb", at40).split("\\{\"f\": ", -1).length - 1);
        long[] handed = handOff(at40, true);
        assertEquals(40, handed[1]);
        assertTrue(handed[0] < 40 * 600, handed[0] + " chars at 40 levels");
        // ... to main's deepest answer of a nest of struct literals (17,600 at MongoDb): 2^17600 type objects in
        // place, 17,600 entries
        SqlQuery deepest = over(doubled(17_600), TABLE);
        assertAnsweredAsMain("MongoDb", new MongoDb(), deepest, "17,600 levels of a type held twice");
        assertEquals(17_600, handOff(deepest, true)[1]);
        // the tree after the passes comes back through the answer's table, and main's renderer writes of it what
        // it writes of main's own
        Object dialect = mainsOnce("MongoDb");
        java.lang.reflect.Method render = dialect.getClass().getMethod("render", SqlQuery.class);
        MongoDb shadow = new MongoDb();
        SqlQuery back = onAThreadOf(0, () -> shadow.passed(at40));
        assertEquals(mainsText("MongoDb", at40), onAThreadOf(2L << 30, () -> (String) render.invoke(dialect, back)));
        // where main's Java WRITES the type in full (Trino), main's text is the two to the levels and the swapped
        // product's is main's: 16 levels, 5,898,420 chars (MEASURED; main ends past 24 levels in its String)
        assertAnsweredAsMain("Trino", new Trino(), over(doubled(16), TABLE), "16 levels at Trino, the type written");
    }
}
