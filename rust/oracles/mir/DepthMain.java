// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlQuery;
import com.legend.sql.dialect.SqlDialect;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AT WHAT NESTING DEPTH MAIN'S JAVA ITSELF FAILS (stage S, S3, the coordinator's call 2: the seam's counted depth limit
 * must sit at or above the deepest tree main answers; docs/rust-port/SQL_FUZZ.md "Depth: what main's Java answers",
 * docs/rust-port/sql-fuzz/depth-main.tsv). A probe server: one JVM, commands on stdin, one answer line each on stdout,
 * so that a driver (depth_main.py beside this file) holds the JIT's state across the probes of one cell and bisects.
 *
 * <p>Run on MAIN'S jars (by cquery, the flag //core_rust:swap unset; the code source of every class asked is printed
 * at the start), with NO -Xss: the stack is the JVM's own default, the one a junit_test's JVM gets (tools/junit/
 * defs.bzl passes none; measured from a running test JVM: ThreadStackSize=2048). The `shim` commands need the
 * overlay's generated {@code com.legend.executionplan.SeamMirJson} on the class path (the hand-off's writer and
 * reader, a copy of main's MirJson with the two tagged forms and the DML statements): they are asked in a JVM of
 * their own, and so are the two DML shapes, whose input only that reader reads (the dialect is main's).
 *
 * <pre>
 *   load ID FILE KEY          FILE = {"KEY": <MirJson>} (KEY query or dml), parsed and read by main's MirJson on a
 *                             1 GiB thread: never part of what is measured. -> loaded ID ok | loaded ID E <class>: <msg>
 *   probe ID DIALECT OP THREAD   one render of main's fresh DIALECT (OP: query.render, query.renderStatement,
 *                             dml.render, dml.renderStatement) on THREAD: platform (new Thread, default stack),
 *                             main (this JVM's main thread), virtual, or a number of KiB.
 *                             -> R A <chars> <ms> | R SOE <ms> | R E <class>: <msg> <ms>
 *   shim ID WHAT THREAD       the hand-off's own recursions on THREAD: write (SeamMirJson.query / dml: tree -> maps),
 *                             compact (Json.toCompact of those maps), parse (Json.parse of the text, at the depth
 *                             the shim reads an answer with, PlanJson.MAX_DEPTH), read (SeamMirJson.readQuery /
 *                             readDml of the parsed text). -> as probe
 *   handoff ID FILE           the args text the shim hands the library for the tree, written to FILE -> R A <chars> <ms>
 *   answer ID DIALECT OP [FILE]  main's answer on a 1 GiB thread (its SQL written to FILE): -> R A <UTF-8 bytes> <fnv1a64 of them> <ms> | as probe
 *   hash ID DIALECT OP THREAD   one render as `probe`, and the answer's hash taken char by char WITHOUT a copy of the
 *                             text (the heap holds main's own work alone: the literal pick's cells at a stated
 *                             -Xmx, pick-answers.tsv): -> R A <UTF-8 bytes> <fnv1a64 of them> <ms> | as probe
 *   drop ID | quit
 * </pre>
 */
public class DepthMain {
    record Loaded(String key, Object tree, Json.Obj obj, String text) {}

    static final Map<String, Loaded> LOADED = new HashMap<>();
    static final Json.Config DEEP = new Json.Config(1 << 24);

    static String where(String name) {
        try {
            Class<?> c = Class.forName(name);
            var cs = c.getProtectionDomain().getCodeSource();
            return name + " from " + (cs == null ? "null" : cs.getLocation().getPath().replaceAll(".*/", ""));
        } catch (ClassNotFoundException e) {
            return name + " ABSENT";
        }
    }

    static String oneLine(String s) {
        if (s == null) {
            return "null";
        }
        return (s.length() > 160 ? s.substring(0, 160) + "..." : s).replace("\n", "\\n").replace("\t", " ");
    }

    interface Work {
        String run() throws Throwable;
    }

    /** The work's outcome line, on the asked thread. An overflow is caught at the thread's first frame. */
    static String on(String thread, Work work) throws InterruptedException {
        String[] out = new String[1];
        Runnable r = () -> {
            long t0 = System.nanoTime();
            try {
                String a = work.run();
                out[0] = "R\tA\t" + a + "\t" + (System.nanoTime() - t0) / 1_000_000;
            } catch (StackOverflowError e) {
                out[0] = "R\tSOE\t-\t" + (System.nanoTime() - t0) / 1_000_000;
            } catch (Throwable e) {
                out[0] = "R\tE\t" + e.getClass().getName() + ": " + oneLine(e.getMessage()) + "\t"
                        + (System.nanoTime() - t0) / 1_000_000;
            }
        };
        switch (thread) {
            case "main" -> r.run();
            case "platform" -> {
                Thread t = new Thread(r, "probe");
                t.start();
                t.join();
            }
            case "virtual" -> {
                Thread t = Thread.ofVirtual().name("probe").start(r);
                t.join();
            }
            default -> {
                Thread t = new Thread(null, r, "probe", Long.parseLong(thread) << 10);
                t.start();
                t.join();
            }
        }
        return out[0];
    }

    static Object call(Class<?> c, String name, Class<?> param, Object arg) throws Throwable {
        Method m = c.getMethod(name, param);
        try {
            return m.invoke(null, arg);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("codesource " + where("com.legend.sql.dialect.SqlDialect") + "; "
                + where("com.legend.sql.dialect.DuckDb") + "; " + where("com.legend.sql.dialect.AnsiSqlRenderer") + "; "
                + where("com.legend.executionplan.MirJson") + "; " + where("com.legend.json.Json") + "; "
                + where("com.legend.executionplan.SeamMirJson") + "; " + where("com.legend.ffi.RustDialect"));
        System.out.println("jvm java " + System.getProperty("java.version") + " args "
                + java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments() + " maxMemory "
                + (Runtime.getRuntime().maxMemory() >> 20) + " MiB main-thread " + Thread.currentThread().getName());
        System.out.flush();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            String[] c = line.split("\t");
            String answer;
            switch (c[0]) {
                case "load" -> {
                    String[] out = new String[1];
                    Thread t = new Thread(null, () -> {
                        try {
                            String text = Files.readString(Path.of(c[2]), StandardCharsets.UTF_8);
                            Json.Obj args = (Json.Obj) Json.parse(text, DEEP);
                            Json.Obj mir = (Json.Obj) args.getOr(c[3], null);
                            // a DML statement has no reader in main's MirJson (main writes none into a plan): it
                            // is read by the overlay's generated SeamMirJson, a reader alone, into main's SqlDml
                            Object tree = c[3].equals("query") ? MirJson.readQuery(mir)
                                    : call(Class.forName("com.legend.executionplan.SeamMirJson"), "readDml",
                                            Json.Obj.class, mir);
                            // the MIR alone, as the shim would write it: its text is what `parse` and `read` take
                            LOADED.put(c[1], new Loaded(c[3], tree, mir, null));
                            out[0] = "loaded\t" + c[1] + "\tok";
                        } catch (Throwable e) {
                            out[0] = "loaded\t" + c[1] + "\tE " + e.getClass().getName() + ": " + oneLine(e.getMessage());
                        }
                    }, "load", 1L << 30);
                    t.start();
                    t.join();
                    answer = out[0];
                }
                case "probe" -> {
                    Loaded l = LOADED.get(c[1]);
                    String dialect = c[2];
                    String op = c[3];
                    answer = on(c[4], () -> {
                        SqlDialect d = (SqlDialect) Class.forName("com.legend.sql.dialect." + dialect)
                                .getDeclaredConstructor().newInstance();
                        String sql = switch (op) {
                            case "query.render" -> d.render((SqlQuery) l.tree());
                            case "query.renderStatement" -> d.renderStatement((SqlQuery) l.tree()).sql();
                            case "dml.render" -> d.render((SqlDml) l.tree());
                            case "dml.renderStatement" -> d.renderStatement((SqlDml) l.tree()).sql();
                            default -> throw new IllegalArgumentException("op " + op);
                        };
                        return String.valueOf(sql.length());
                    });
                }
                case "answer" -> {
                    // main's answer itself, for the frozen file of main's deepest answers (depth-answers.tsv): on a
                    // thread of 1 GiB of stack, so that the JIT's state decides nothing (the text is the tree's)
                    Loaded l = LOADED.get(c[1]);
                    String dialect = c[2];
                    String op = c[3];
                    answer = on(String.valueOf(1 << 20), () -> {
                        SqlDialect d = (SqlDialect) Class.forName("com.legend.sql.dialect." + dialect)
                                .getDeclaredConstructor().newInstance();
                        String sql = switch (op) {
                            case "query.render" -> d.render((SqlQuery) l.tree());
                            case "query.renderStatement" -> d.renderStatement((SqlQuery) l.tree()).sql();
                            case "dml.render" -> d.render((SqlDml) l.tree());
                            case "dml.renderStatement" -> d.renderStatement((SqlDml) l.tree()).sql();
                            default -> throw new IllegalArgumentException("op " + op);
                        };
                        if (c.length > 4) {
                            Files.writeString(Path.of(c[4]), sql, StandardCharsets.UTF_8);
                        }
                        long h = 0xcbf29ce484222325L;
                        for (byte b : sql.getBytes(StandardCharsets.UTF_8)) {
                            h = (h ^ (b & 0xff)) * 0x100000001b3L;
                        }
                        return sql.getBytes(StandardCharsets.UTF_8).length + " " + String.format("%016x", h);
                    });
                }
                case "hash" -> {
                    Loaded l = LOADED.get(c[1]);
                    String dialect = c[2];
                    String op = c[3];
                    answer = on(c[4], () -> {
                        SqlDialect d = (SqlDialect) Class.forName("com.legend.sql.dialect." + dialect)
                                .getDeclaredConstructor().newInstance();
                        String sql = switch (op) {
                            case "query.render" -> d.render((SqlQuery) l.tree());
                            case "query.renderStatement" -> d.renderStatement((SqlQuery) l.tree()).sql();
                            case "dml.render" -> d.render((SqlDml) l.tree());
                            case "dml.renderStatement" -> d.renderStatement((SqlDml) l.tree()).sql();
                            default -> throw new IllegalArgumentException("op " + op);
                        };
                        // the UTF-8 bytes of each code point, hashed as they are made: no second text in the heap
                        long h = 0xcbf29ce484222325L;
                        long n = 0;
                        for (int i = 0; i < sql.length(); ) {
                            int cp = sql.codePointAt(i);
                            i += Character.charCount(cp);
                            if (cp < 0x80) {
                                h = (h ^ cp) * 0x100000001b3L;
                                n++;
                                continue;
                            }
                            int[] bytes = cp < 0x800 ? new int[] {0xc0 | cp >> 6, 0x80 | cp & 0x3f}
                                    : cp < 0x10000 ? new int[] {0xe0 | cp >> 12, 0x80 | cp >> 6 & 0x3f, 0x80 | cp & 0x3f}
                                    : new int[] {0xf0 | cp >> 18, 0x80 | cp >> 12 & 0x3f, 0x80 | cp >> 6 & 0x3f,
                                        0x80 | cp & 0x3f};
                            for (int b : bytes) {
                                h = (h ^ b) * 0x100000001b3L;
                                n++;
                            }
                        }
                        return n + " " + String.format("%016x", h);
                    });
                }
                case "handoff" -> {
                    // the args text the shim hands the library for this tree ({"KEY": SeamMirJson's writing of it},
                    // compact), written to FILE: what the Rust side is asked with (depth-answers)
                    Loaded l = LOADED.get(c[1]);
                    Class<?> seam = Class.forName("com.legend.executionplan.SeamMirJson");
                    answer = on(String.valueOf(1 << 20), () -> {
                        Map<String, Object> args = new LinkedHashMap<>();
                        args.put(l.key(), l.key().equals("query") ? call(seam, "query", SqlQuery.class, l.tree())
                                : call(seam, "dml", SqlDml.class, l.tree()));
                        String text = Json.toCompact(args);
                        Files.writeString(Path.of(c[2]), text, StandardCharsets.UTF_8);
                        return String.valueOf(text.length());
                    });
                }
                case "shim" -> {
                    Loaded l = LOADED.get(c[1]);
                    Class<?> seam = Class.forName("com.legend.executionplan.SeamMirJson");
                    boolean query = l.key().equals("query");
                    Object[] held = new Object[2];
                    if (c[2].equals("compact") || c[2].equals("parse")) {
                        // the maps, and their text, made on a deep thread: only the asked step is on THREAD
                        Thread t = new Thread(null, () -> {
                            try {
                                Map<String, Object> args = new LinkedHashMap<>();
                                args.put(l.key(), query ? call(seam, "query", SqlQuery.class, l.tree())
                                        : call(seam, "dml", SqlDml.class, l.tree()));
                                held[0] = args;
                                held[1] = Json.toCompact(args);
                            } catch (Throwable e) {
                                held[1] = null;
                            }
                        }, "make", 1L << 30);
                        t.start();
                        t.join();
                    }
                    answer = on(c[3], () -> switch (c[2]) {
                        case "write" -> {
                            Map<String, Object> args = new LinkedHashMap<>();
                            args.put(l.key(), query ? call(seam, "query", SqlQuery.class, l.tree())
                                    : call(seam, "dml", SqlDml.class, l.tree()));
                            yield String.valueOf(args.size());
                        }
                        case "compact" -> String.valueOf(Json.toCompact(held[0]).length());
                        case "parse" -> String.valueOf(Json.parse((String) held[1], new Json.Config(
                                com.legend.executionplan.PlanJson.MAX_DEPTH + 1)) != null);
                        case "read" -> String.valueOf((query ? call(seam, "readQuery", Json.Obj.class, l.obj())
                                : call(seam, "readDml", Json.Obj.class, l.obj())) != null);
                        default -> throw new IllegalArgumentException("shim " + c[2]);
                    });
                }
                case "drop" -> {
                    LOADED.remove(c[1]);
                    answer = "dropped\t" + c[1];
                }
                case "quit" -> {
                    return;
                }
                default -> answer = "unknown\t" + c[0];
            }
            System.out.println(answer);
            System.out.flush();
        }
    }
}
