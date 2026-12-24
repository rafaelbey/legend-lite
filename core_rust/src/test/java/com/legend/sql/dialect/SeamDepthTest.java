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
        // (a nest of typed struct or array literals carries each literal's own type, the JSON's length the square
        // of the nesting: the hand-off's size ends those, not its depth -- docs/rust-port/SQL_FUZZ.md, round 4)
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
}
