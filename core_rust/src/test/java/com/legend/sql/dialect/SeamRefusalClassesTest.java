// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.sql.dialect;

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
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A REFUSAL OF THE RUST DIALECTS ARRIVES AS MAIN'S CLASS WITH MAIN'S MESSAGE, for the three kinds of refusal that
 * crossed the C boundary as {@code ERR INTERNAL} until 2026-12-23 and were rethrown as an
 * {@link IllegalStateException} (stage S, S2, the gate's item 4; rust/lite-dialect/SEAM.md section 5;
 * docs/rust-port/SQL_FUZZ.md): a {@link NumberFormatException}, a {@link StackOverflowError}, and a refusal whose
 * message holds a NUL. Each is MAIN'S DIALECT ITSELF RUN BESIDE THE SHADOW on the same query: main's
 * {@code com.legend.sql.dialect} classes are defined from main's jar by a loader of their own (this target carries
 * the SQL layer, so the class path holds the overlay's classes first and main's second), and what main throws -- its
 * class and its message -- is what the shadow must throw.
 */
class SeamRefusalClassesTest {

    private static final String PACKAGE = "com.legend.sql.dialect.";

    private static final List<OutputCol> COLUMNS = List.of(new OutputCol("n", SqlType.Scalar.BIGINT, true),
            new OutputCol("xs", new SqlType.Array(SqlType.Scalar.BIGINT), true));

    private static SqlExpr column(String name) {
        return SqlExpr.Column.of("t0", COLUMNS, name);
    }

    private static SqlQuery over(SqlExpr x) {
        return new SqlSelect(List.of(new SqlSelect.Projection(x, "v", null)), false,
                new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE), null, List.of(), null,
                null, List.of(), null, null, List.of());
    }

    /** What a render threw: the class's name and the message. */
    private record Thrown(String type, String message) {
        static Thrown of(Throwable t) {
            return new Thrown(t.getClass().getName(), t.getMessage());
        }
    }

    /** Main's jar of the layer: the second place the class path holds a shadowed class. */
    private static String mainsRoot() throws Exception {
        String name = PACKAGE.replace('.', '/') + "AnsiSqlRenderer.class";
        List<java.net.URL> hits = java.util.Collections.list(
                SeamRefusalClassesTest.class.getClassLoader().getResources(name));
        assertEquals(2, hits.size(), name + " on the class path: " + hits);
        assertTrue(hits.get(0).toString().contains("libsql_doors.jar"), hits.toString());
        assertTrue(hits.get(1).toString().contains("libsql_dialect.jar"), hits.toString());
        String jar = hits.get(1).toString();
        return jar.substring(0, jar.length() - name.length());
    }

    /** Main's dialect {@code simpleName}, every class of main's layer defined from main's jar by one loader of its
     *  own (the package's classes see each other's package-private members); every other class is the test's. */
    private static Object mains(String simpleName) throws Exception {
        String root = mainsRoot();
        ClassLoader here = SeamRefusalClassesTest.class.getClassLoader();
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
        String jar = c.getProtectionDomain() == null || c.getProtectionDomain().getCodeSource() == null ? root
                : c.getProtectionDomain().getCodeSource().getLocation().toString();
        assertTrue(!jar.contains("libsql_doors.jar"), simpleName + " is the overlay's: " + jar);
        return c.getConstructor().newInstance();
    }

    /** What main's dialect throws rendering {@code q}. */
    private static Thrown mainsThrows(String simpleName, SqlQuery q) throws Exception {
        Object dialect = mains(simpleName);
        java.lang.reflect.Method render = dialect.getClass().getMethod("render", SqlQuery.class);
        try {
            Object sql = render.invoke(dialect, q);
            throw new AssertionError("main's " + simpleName + " answered: " + sql);
        } catch (java.lang.reflect.InvocationTargetException e) {
            return Thrown.of(e.getCause());
        }
    }

    /** What the shadow (the Rust dialect behind the seam) throws rendering {@code q}. */
    private static Thrown shadowThrows(SqlDialect shadow, SqlQuery q) {
        String jar = shadow.getClass().getProtectionDomain().getCodeSource().getLocation().getPath();
        assertTrue(jar.endsWith("libsql_doors.jar"), shadow.getClass().getName() + " was loaded from " + jar);
        try {
            String sql = shadow.render(q);
            throw new AssertionError("the shadow answered: " + sql);
        } catch (RuntimeException | StackOverflowError e) {
            return Thrown.of(e);
        }
    }

    @Test
    void aNumberFormatExceptionArrivesAsMains() throws Exception {
        // ClickHouse.inRange: Integer.parseInt of a year past an int
        SqlQuery q = over(new SqlExpr.DateLit("12345678901-01-01"));
        Thrown mains = mainsThrows("ClickHouse", q);
        assertEquals(new Thrown("java.lang.NumberFormatException", "For input string: \"12345678901\""), mains);
        assertEquals(mains, shadowThrows(new ClickHouse(), q));
    }

    @Test
    void aStackOverflowErrorArrivesAsMains() throws Exception {
        // list_transform(xs, e -> CASE WHEN error('a') = 1 THEN error('b') ELSE 2 END): inside a lambda a branch's
        // raise carries the condition its branch is taken on, whose own raise carries it again (ClickHouse's
        // raiseGuards): main's stack overflows; Rust refuses at the first condition written within itself
        SqlExpr raiseA = new SqlExpr.Call(SqlFn.ERROR, List.of(new SqlExpr.StringLit("a")));
        SqlExpr raiseB = new SqlExpr.Call(SqlFn.ERROR, List.of(new SqlExpr.StringLit("b")));
        SqlExpr body = new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                new SqlExpr.Call(SqlFn.EQUAL, List.of(raiseA, new SqlExpr.IntLit(1))), raiseB)),
                new SqlExpr.IntLit(2), SqlExpr.Reason.values()[0]);
        SqlQuery q = over(new SqlExpr.Call(SqlFn.LIST_TRANSFORM,
                List.of(column("xs"), new SqlExpr.Lambda(List.of("e"), body))));
        Thrown mains = mainsThrows("ClickHouse", q);
        assertEquals("java.lang.StackOverflowError", mains.type());
        assertNull(mains.message());
        assertEquals(mains, shadowThrows(new ClickHouse(), q));
    }

    @Test
    void aRefusalWhoseMessageHoldsANulArrivesAsMains() throws Exception {
        // ClickHouse.inRange quotes the literal's text: a NUL in it, a backslash, and the two characters `\0`, which
        // the C boundary's escape of the NUL must not be taken for
        for (String iso : List.of("2300-01-01\u0000", "2300-01-01\u0000\\x\\0\\\\\u0000\u0000", "2300-01-01\\0")) {
            SqlQuery q = over(new SqlExpr.DateLit(iso));
            Thrown mains = mainsThrows("ClickHouse", q);
            assertEquals(new Thrown("com.legend.sql.DialectCapability", "the date " + iso + " reached ClickHouse, whose"
                    + " dates are 1900 to 2299 (it clamps a date past either end)"), mains);
            assertEquals(mains, shadowThrows(new ClickHouse(), q), iso);
        }
        // and a NumberFormatException's message with a NUL: both at once (the year's digits end before it)
        SqlQuery q = over(new SqlExpr.DateLit("12345678901-\u0000"));
        Thrown mains = mainsThrows("ClickHouse", q);
        assertEquals("java.lang.NumberFormatException", mains.type());
        assertEquals(mains, shadowThrows(new ClickHouse(), q));
        // a message that holds the NUL itself: IllegalStateException, no year
        SqlQuery noYear = over(new SqlExpr.DateLit("x\u0000y"));
        Thrown mainsNoYear = mainsThrows("ClickHouse", noYear);
        assertEquals(new Thrown("java.lang.IllegalStateException",
                "a date literal with no year reached ClickHouse: x\u0000y"), mainsNoYear);
        assertEquals(mainsNoYear, shadowThrows(new ClickHouse(), noYear));
    }
}
