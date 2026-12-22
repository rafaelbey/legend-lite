// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.reach;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The record {@link ReachAgent} keeps: every load of a class of main's parser layer and every entry into one of its
 * methods, each with its ORIGIN -- the nearest frame of the calling stack that is neither the layer (a class this
 * agent instrumented) nor the JDK. An entry is {@code direct} when the origin is the method's immediate caller (the
 * boundary into the layer) and {@code via} when frames of the layer lie between (the layer working for that origin).
 *
 * <p>One row per (event, class, member, direct/via, origin class): a count, the origin's jar, and the first stack
 * seen, as its frames outside the JDK from the origin outwards.
 */
public final class ReachLog {

    /** One row of the record. */
    public record Event(String kind, String className, String member, boolean direct, String origin, String originJar,
            long count, String stack) {

        String line() {
            return String.join("\t", kind, className, member, direct ? "direct" : "via", origin, originJar,
                    Long.toString(count), stack);
        }
    }

    private record Key(String kind, String member, boolean direct, Class<?> origin) {
    }

    private static final class Cell {
        final AtomicLong count = new AtomicLong();
        final String stack;

        Cell(String stack) {
            this.stack = stack;
        }
    }

    private static final String SELF = ReachLog.class.getName();
    private static final String AGENT = ReachAgent.class.getName();
    private static final int STACK_FRAMES = 10;
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final Set<String> LAYER = ConcurrentHashMap.newKeySet();
    private static final Map<String, String> LAYER_JAR = new ConcurrentHashMap<>();
    private static final Map<Key, Cell> CELLS = new ConcurrentHashMap<>();
    private static final List<String> FAILURES = new ArrayList<>();
    private static final ThreadLocal<boolean[]> BUSY = ThreadLocal.withInitial(() -> new boolean[1]);
    private static volatile boolean started;

    private ReachLog() {
    }

    /** True when the agent is in this JVM (a JVM started without it records nothing). */
    public static boolean active() {
        return started;
    }

    static void start(String directory) {
        started = true;
        if (directory != null) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    dump(Path.of(directory));
                } catch (RuntimeException e) {
                    System.err.println("ReachLog: no report written: " + e);
                }
            }, "reach-log"));
        }
    }

    static boolean inLayerPackages(String internalOrBinaryName) {
        return internalOrBinaryName.startsWith("com/legend/parser/") || internalOrBinaryName.startsWith("com/legend/lexer/")
                || internalOrBinaryName.startsWith("com.legend.parser.") || internalOrBinaryName.startsWith("com.legend.lexer.");
    }

    /** {@code <package directory>/<jar>} of a code source ({@code core/libparser.jar}), or {@code ?}. */
    static String jarOf(ProtectionDomain domain) {
        CodeSource source = domain == null ? null : domain.getCodeSource();
        URL location = source == null ? null : source.getLocation();
        if (location == null) {
            return "?";
        }
        String path = location.getPath();
        int last = path.lastIndexOf('/');
        int before = last <= 0 ? -1 : path.lastIndexOf('/', last - 1);
        return path.substring(before + 1);
    }

    /** Main's parser layer is the classes of the two packages in //core:parser's and //core:lexer's jars. */
    static boolean isMainsLayerJar(String jar) {
        return jar.equals("core/libparser.jar") || jar.equals("core/liblexer.jar");
    }

    static void loaded(String className, String jar) {
        LAYER.add(className);
        LAYER_JAR.put(className, jar);
        record("load", className, "-");
    }

    static synchronized void failed(String name, Throwable t) {
        FAILURES.add(name + ": " + t);
    }

    /** The call the agent puts at the head of every method of the layer. */
    public static void enter(String member) {
        boolean[] busy = BUSY.get();
        if (busy[0]) {
            return;
        }
        busy[0] = true;
        try {
            record("enter", member.substring(0, member.indexOf('#')), member.substring(member.indexOf('#') + 1));
        } finally {
            busy[0] = false;
        }
    }

    private static boolean jdk(String name) {
        return name.startsWith("java.") || name.startsWith("jdk.") || name.startsWith("sun.")
                || name.equals(SELF) || name.startsWith(AGENT);
    }

    private static void record(String kind, String className, String member) {
        // [0] the origin, [1] true when a frame of the layer other than the entered method's own lies before it
        Object[] found = WALKER.walk(frames -> {
            Object[] out = {null, Boolean.FALSE};
            boolean own = kind.equals("enter");
            java.util.Iterator<StackWalker.StackFrame> it = frames.iterator();
            while (it.hasNext()) {
                StackWalker.StackFrame f = it.next();
                String name = f.getClassName();
                if (jdk(name)) {
                    continue;
                }
                if (own) {
                    own = false;   // the entered method itself
                } else if (LAYER.contains(name)) {
                    out[1] = Boolean.TRUE;
                } else {
                    out[0] = f.getDeclaringClass();
                    break;
                }
            }
            return out;
        });
        Class<?> origin = (Class<?>) found[0];
        boolean direct = found[1] == Boolean.FALSE;
        Key key = new Key(kind, className + "#" + member, direct, origin == null ? Thread.class : origin);
        Cell cell = CELLS.get(key);
        if (cell == null) {
            cell = CELLS.computeIfAbsent(key, k -> new Cell(stack()));
        }
        cell.count.incrementAndGet();
    }

    /** The frames outside the JDK, JUnit and the layer, origin first, at most {@link #STACK_FRAMES}. */
    private static String stack() {
        return WALKER.walk(frames -> {
            StringBuilder out = new StringBuilder();
            int[] n = {0};
            frames.filter(f -> !jdk(f.getClassName()) && !f.getClassName().startsWith("org.junit.")
                    && !LAYER.contains(f.getClassName())).limit(STACK_FRAMES)
                    .forEach(f -> out.append(n[0]++ == 0 ? "" : " < ").append(f.getClassName()).append('.')
                            .append(f.getMethodName()).append(':').append(f.getLineNumber()));
            return out.toString();
        });
    }

    /** The record so far, sorted. A row whose origin is {@code java.lang.Thread} had no frame outside the JDK and the
     *  layer under it (a thread's own start). */
    public static List<Event> events() {
        Map<String, Event> sorted = new TreeMap<>();
        CELLS.forEach((key, cell) -> {
            int hash = key.member().indexOf('#');
            Event e = new Event(key.kind(), key.member().substring(0, hash), key.member().substring(hash + 1),
                    key.direct(), key.origin().getName(), jarOf(key.origin().getProtectionDomain()),
                    cell.count.get(), cell.stack);
            sorted.put(e.kind() + "\t" + e.className() + "\t" + e.member() + "\t" + e.direct() + "\t" + e.origin(), e);
        });
        return List.copyOf(sorted.values());
    }

    /** The classes the agent could not instrument (none, or the record is not to be trusted). */
    public static synchronized List<String> failures() {
        return List.copyOf(FAILURES);
    }

    /** The classes of main's layer this JVM defined, each with its jar. */
    public static Map<String, String> layerClasses() {
        return new TreeMap<>(LAYER_JAR);
    }

    /** Writes {@code reach-<pid>-<nanos>.tsv}: {@code #} head lines (the JVM's command, where the three shadowed
     *  names come from on its class path, the classes defined), then {@link Event}s as tab-separated lines. */
    public static Path dump(Path directory) {
        StringBuilder out = new StringBuilder();
        out.append("# command\t").append(System.getProperty("sun.java.command", "?").replace('\t', ' ')).append('\n');
        for (String shadowed : List.of("PmcdParser", "SpecParser", "SectionGrammarRegistry", "RustParsers")) {
            URL at = ClassLoader.getSystemResource("com/legend/parser/" + shadowed + ".class");
            String where = at == null ? "absent" : at.getPath().replaceFirst("!.*$", "");
            int last = where.lastIndexOf('/');
            int before = last <= 0 ? -1 : where.lastIndexOf('/', last - 1);
            out.append("# first\t").append(shadowed).append('\t').append(where.substring(before + 1)).append('\n');
        }
        out.append("# classes\t").append(LAYER_JAR.size()).append('\n');
        synchronized (ReachLog.class) {
            for (String failure : FAILURES) {
                out.append("# FAILED\t").append(failure.replace('\t', ' ').replace('\n', ' ')).append('\n');
            }
        }
        for (Event e : events()) {
            out.append(e.line()).append('\n');
        }
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve("reach-" + ProcessHandle.current().pid() + "-" + System.nanoTime() + ".tsv");
            Files.writeString(file, out.toString(), StandardCharsets.UTF_8);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
