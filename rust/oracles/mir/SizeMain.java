// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.dialect.SqlDialect;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * HOW LONG A SQL TEXT MAIN'S JAVA CAN WRITE (stage S, S3, the coordinator's call 5: the Rust writer's cap is set from
 * main's MEASURED limit; docs/rust-port/SQL_FUZZ.md "The writer's cap"). One call of main's fresh dialect in a JVM of
 * its own, on main's jars (the flag unset; the code source printed): a select of K string literals whose text is
 * EXACTLY TOTAL chars, all Latin-1 (`latin`: 'a'; `latin1`: U+00FF, two bytes of UTF-8 and one of the JDK's Latin-1) or holding a character above U+00FF (`wide`: U+4E2D, so the
 * writer's StringBuilder is a UTF-16 one), so that the driver can walk TOTAL across the JDK's limits one char at a
 * time. K = 1 is one append of nearly the whole text; a larger K reaches the limit by many appends.
 *
 * <pre>
 *   SizeMain FRAME.json DIALECT OP latin|wide K TOTAL     FRAME.json = {"query": <a select of one projection>}
 *   -> SIZE <dialect> <op> <tier> k=<K> total=<TOTAL> ANSWERS <chars> chars <ms> ms; utf8 fnv1a64 <h>; begins .. ends ..
 *    | SIZE ... E <class>: <message> <ms> ms; thrown at <the first frames>
 * </pre>
 */
public class SizeMain {
    static String where(Class<?> c) {
        var cs = c.getProtectionDomain().getCodeSource();
        return c.getName() + " from " + (cs == null ? "null" : cs.getLocation().getPath().replaceAll(".*/", ""));
    }

    static SqlQuery query(SqlSelect frame, String unit, int k, long content) {
        List<SqlSelect.Projection> ps = new ArrayList<>();
        long each = content / k;
        for (int i = 0; i < k; i++) {
            long n = i == k - 1 ? content - each * (k - 1) : each;
            ps.add(new SqlSelect.Projection(new SqlExpr.StringLit(unit.repeat((int) n)), "x" + i, null));
        }
        return frame.withProjections(ps);
    }

    /** FNV-1a 64 over the text's UTF-8 bytes (what the Rust side's tests/dialect_text_cap.rs computes of its own
     *  answer), without making the bytes. */
    static long fnv(String sql) {
        long h = 0xcbf29ce484222325L;
        final long p = 0x100000001b3L;
        for (int i = 0; i < sql.length(); ) {
            int c = sql.codePointAt(i);
            i += Character.charCount(c);
            if (c < 0x80) {
                h = (h ^ c) * p;
            } else if (c < 0x800) {
                h = (h ^ (0xc0 | c >> 6)) * p;
                h = (h ^ (0x80 | c & 0x3f)) * p;
            } else if (c < 0x10000) {
                h = (h ^ (0xe0 | c >> 12)) * p;
                h = (h ^ (0x80 | c >> 6 & 0x3f)) * p;
                h = (h ^ (0x80 | c & 0x3f)) * p;
            } else {
                h = (h ^ (0xf0 | c >> 18)) * p;
                h = (h ^ (0x80 | c >> 12 & 0x3f)) * p;
                h = (h ^ (0x80 | c >> 6 & 0x3f)) * p;
                h = (h ^ (0x80 | c & 0x3f)) * p;
            }
        }
        return h;
    }

    static String render(SqlDialect d, String op, SqlQuery q) {
        return op.equals("query.render") ? d.render(q) : d.renderStatement(q).sql();
    }

    public static void main(String[] a) throws Exception {
        SqlSelect frame = (SqlSelect) MirJson.readQuery((Json.Obj) ((Json.Obj) Json.parse(
                Files.readString(Path.of(a[0]), StandardCharsets.UTF_8), new Json.Config(4096))).getOr("query", null));
        String dialect = a[1];
        String op = a[2];
        String unit = a[3].equals("wide") ? "\u4e2d" : a[3].equals("latin1") ? "\u00ff" : "a";
        int k = Integer.parseInt(a[4]);
        long total = Long.parseLong(a[5]);
        Class<?> c = Class.forName("com.legend.sql.dialect." + dialect);
        System.out.println("codesource " + where(c) + "; " + where(SqlDialect.class) + "; " + where(MirJson.class)
                + "; java " + System.getProperty("java.version") + " maxMemory "
                + (Runtime.getRuntime().maxMemory() >> 20) + " MiB");
        SqlDialect small = (SqlDialect) c.getDeclaredConstructor().newInstance();
        // the text around the literals, from a small one of the same K: every literal char is one char of text
        long overhead = render(small, op, query(frame, unit, k, 64L * k)).length() - 64L * k;
        String head = "SIZE " + dialect + " " + op + " " + a[3] + " k=" + k + " total=" + total + " (overhead "
                + overhead + ") ";
        long t0 = System.nanoTime();
        try {
            SqlQuery q = query(frame, unit, k, total - overhead);
            SqlDialect d = (SqlDialect) c.getDeclaredConstructor().newInstance();
            String sql = render(d, op, q);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            System.out.println(head + "ANSWERS " + sql.length() + " chars " + ms + " ms; utf8 fnv1a64 "
                    + String.format("%016x", fnv(sql)) + "; begins " + sql.substring(0, Math.min(12, sql.length()))
                            .replace('\n', ' ')
                    + " ends " + sql.substring(Math.max(0, sql.length() - 28)).replace('\n', ' '));
        } catch (Throwable e) {
            StringBuilder at = new StringBuilder();
            StackTraceElement[] st = e.getStackTrace();
            for (int i = 0; i < Math.min(8, st.length); i++) {
                at.append(" <- ").append(st[i].getClassName().replaceAll(".*\\.", "")).append('.')
                        .append(st[i].getMethodName()).append(':').append(st[i].getLineNumber());
            }
            System.out.println(head + "E " + e.getClass().getName() + ": " + e.getMessage() + " "
                    + (System.nanoTime() - t0) / 1_000_000 + " ms; thrown at" + at);
        }
    }
}
