// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.sql.NameQuoting;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * MAIN'S ANSWERS AT NESTS OF TYPED LITERALS, AT MAIN'S OWN DEPTH (stage S, step S4; the rows of
 * rust/oracles/mir/depth-answers.tsv.zst whose levels say {@code tabled}). depth_answers.py freezes the two literal
 * shapes at 1,000 nested ({@code capped}): written with each type in place their hand-off text is the square of the
 * nest. Since the seam's type table (rust/lite-dialect/SEAM.md: {@code "types"}, {@code {"_type":"ref","n":k}}) the
 * text is as long as the nest, and this taker freezes the shapes where main's own answers end:
 *
 * <pre>
 *   java -cp SWAPPED_CP DepthLiterals.java SHAPE N DIALECT[,DIALECT...] OUT.tsv     (appends one row to OUT.tsv)
 *   SHAPE  struct  N struct literals of one field, nested over the literal 1
 *          array   N array literals of one element, nested over the literal 1
 *          twice   N struct literals of two fields over a struct of the literal 1: the first field the literal
 *                  below, the second a column of that literal's own type -- ONE type object held twice a level, so N
 *                  records that are two to the N type objects written in place
 * </pre>
 *
 * The tree is made by main's constructors (a literal's type is its children's type objects). The row's args are what
 * THE SHIM HANDS THE LIBRARY for it: {@code {"query": ..., "types": [...]}}, written by the overlay's
 * {@code SeamMirJson} under its type table, compact. The answers are MAIN'S: main's dialect classes are loaded from
 * main's own jar by a loader of their own (on the swapped class path the overlay's shadows are first: the loader
 * takes the LAST {@code AnsiSqlRenderer.class} on the class path and prints where every dialect class came from),
 * each a fresh dialect's {@code renderStatement} on a thread of 2 GiB of stack: {@code Dialect=A <UTF-8 bytes>
 * <fnv1a64>} or {@code Dialect=E <class>: <message, cut at 160 chars>}. The row is depth_answers.py's: shape, levels
 * ({@code N tabled}), the args' levels of JSON, the op, the answers joined by {@code ;;}, the args.
 *
 * <p>SWAPPED_CP is //core_rust:sql's jars ahead of //core:sql_dialect, //core:execution_plan and //core:database's
 * runtime jars (by cquery). No library call is made: the shadows are not asked.
 */
public class DepthLiterals {
    static final String PACKAGE = "com.legend.sql.dialect.";

    static <T> T on(long stack, Callable<T> body) throws Throwable {
        Object[] out = new Object[2];
        Thread t = new Thread(null, () -> {
            try {
                out[0] = body.call();
            } catch (Throwable e) {
                out[1] = e;
            }
        }, "depth-literals", stack);
        t.start();
        t.join();
        if (out[1] != null) {
            throw (Throwable) out[1];
        }
        @SuppressWarnings("unchecked")
        T a = (T) out[0];
        return a;
    }

    /** Main's dialect of that name: its class and every class of its package from main's jar, never the overlay's. */
    static Object mains(String simpleName) throws Exception {
        String name = PACKAGE.replace('.', '/') + "AnsiSqlRenderer.class";
        List<java.net.URL> hits = Collections.list(DepthLiterals.class.getClassLoader().getResources(name));
        String jar = hits.get(hits.size() - 1).toString();
        if (!jar.contains("libsql_dialect.jar")) {
            throw new IllegalStateException("main's dialects are not last on the class path: " + hits);
        }
        String root = jar.substring(0, jar.length() - name.length());
        ClassLoader here = DepthLiterals.class.getClassLoader();
        ClassLoader mains = new ClassLoader(here) {
            @Override
            protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
                if (!n.startsWith(PACKAGE)) {
                    return super.loadClass(n, resolve);
                }
                synchronized (getClassLoadingLock(n)) {
                    Class<?> c = findLoadedClass(n);
                    if (c == null) {
                        try (java.io.InputStream in =
                                new java.net.URI(root + n.replace('.', '/') + ".class").toURL().openStream()) {
                            byte[] b = in.readAllBytes();
                            c = defineClass(n, b, 0, b.length);
                        } catch (java.io.IOException | java.net.URISyntaxException e) {
                            throw new ClassNotFoundException(n, e);
                        }
                    }
                    return c;
                }
            }
        };
        Object made = mains.loadClass(PACKAGE + simpleName).getConstructor().newInstance();
        System.err.println("# " + simpleName + " from " + root.replaceAll(".*/([^/]+)!/$", "$1"));
        return made;
    }

    static String fnv(byte[] bytes) {
        long h = 0xcbf29ce484222325L;
        for (byte b : bytes) {
            h = (h ^ (b & 0xff)) * 0x100000001b3L;
        }
        return String.format("%016x", h);
    }

    static int jsonLevels(String text) {
        int depth = 0;
        int deepest = 0;
        boolean quoted = false;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    quoted = false;
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == '{' || ch == '[') {
                depth++;
                deepest = Math.max(deepest, depth);
            } else if (ch == '}' || ch == ']') {
                depth--;
            }
        }
        return deepest;
    }

    static SqlExpr nest(String shape, int n) {
        SqlExpr e = new SqlExpr.IntLit(1);
        if (shape.equals("twice")) {
            e = new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("f", e)));
        }
        for (int i = 0; i < n; i++) {
            e = switch (shape) {
                case "struct" -> new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("f", e)));
                case "array" -> new SqlExpr.ArrayLit(List.of(e));
                case "twice" -> new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("f", e),
                        new SqlExpr.StructLit.Field("g", new SqlExpr.Column("t0", "n", e.type(), null))));
                default -> throw new IllegalArgumentException(shape);
            };
        }
        return e;
    }

    public static void main(String[] a) throws Throwable {
        String shape = a[0];
        int n = Integer.parseInt(a[1]);
        SqlExpr e = on(1L << 30, () -> nest(shape, n));
        SqlSource table = new SqlSource.Table("T", "t0", List.of(), false, Map.of(), NameQuoting.BARE);
        SqlQuery q = new SqlSelect(List.of(new SqlSelect.Projection(e, "v", null)), false, table, null, List.of(),
                null, null, List.of(), null, null, List.of());
        String args = on(1L << 30, () -> {
            Map<String, Object> handed = new LinkedHashMap<>();
            try (com.legend.executionplan.SeamMirJson.TypeTable types =
                    com.legend.executionplan.SeamMirJson.typeTable()) {
                handed.put("query", com.legend.executionplan.SeamMirJson.query(q));
                handed.put("types", types.written());
                return com.legend.json.Json.toCompact(handed);
            }
        });
        List<String> answers = new ArrayList<>();
        for (String dialect : a[2].split(",")) {
            Object m = mains(dialect);
            long t0 = System.nanoTime();
            String answer;
            try {
                String sql = on(2L << 30, () -> {
                    try {
                        Object st = m.getClass().getMethod("renderStatement", SqlQuery.class).invoke(m, q);
                        return (String) st.getClass().getMethod("sql").invoke(st);
                    } catch (java.lang.reflect.InvocationTargetException x) {
                        if (x.getCause() instanceof Error err) {
                            throw err;
                        }
                        throw (Exception) x.getCause();
                    }
                });
                byte[] bytes = sql.getBytes(StandardCharsets.UTF_8);
                answer = "A " + bytes.length + " " + fnv(bytes);
            } catch (Throwable x) {
                String message = String.valueOf(x.getMessage()).replace("\n", "\\n").replace('\t', ' ');
                answer = "E " + x.getClass().getName() + ": "
                        + (message.codePointCount(0, message.length()) > 160
                                ? message.substring(0, message.offsetByCodePoints(0, 160)) + "..." : message);
            }
            answers.add(dialect + "=" + answer);
            System.err.println("# " + shape + " " + n + " " + dialect + " " + answer + " "
                    + (System.nanoTime() - t0) / 1_000_000 + " ms");
        }
        String name = switch (shape) {
            case "struct" -> "struct literals";
            case "array" -> "array literals";
            default -> "a type held twice a level";
        };
        String row = String.join("\t", name, n + " tabled", String.valueOf(jsonLevels(args)),
                "query.renderStatement", String.join(";;", answers), args) + "\n";
        Files.writeString(Path.of(a[3]), row, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND);
    }
}
