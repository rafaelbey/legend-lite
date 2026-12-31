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
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The record {@link ReachAgent} keeps: every load of a class of a layer of main's ({@link ReachLayer}) and every entry
 * into one of its methods, each with its ORIGIN -- the nearest frame of the calling stack that is neither that layer
 * (a class of it this agent instrumented) nor the JDK, nor a class the layer's classes EXTEND (main's
 * {@code com.legend.sql.SqlRewriter}, the base of the SQL layer's passes: its walk calling a pass's own hooks is the
 * layer working for whoever started the pass, not a caller of the layer). An entry is {@code direct} when the origin is the method's immediate caller (the
 * boundary into the layer) and {@code via} when frames of the layer lie between (the layer working for that origin).
 *
 * <p>One row per (event, class, member, direct/via, origin class): a count, the origin's jar (or, for an origin with
 * no code source, its defining loader: {@link #sourceOf}), and the first stack seen, as its frames outside the JDK
 * from the origin outwards. An entry into an interface's DEFAULT method is also the receiver's: one row per class of
 * object the method was entered on (the class that left the method to the interface).
 */
public final class ReachLog {

    /** One row of the record. {@code receiver}: for an entry into an interface's default method, the class of the
     *  object it was entered on, as {@code <class>@<where it comes from>} ({@link #sourceOf}); {@code -} for any
     *  other row (a load; a class's own method or constructor, where the class entered says it; a static method). */
    public record Event(String kind, String className, String member, boolean direct, String origin, String originJar,
            long count, String stack, String receiver) {

        String line() {
            return String.join("\t", kind, className, member, direct ? "direct" : "via", origin, originJar,
                    Long.toString(count), stack, receiver);
        }
    }

    private record Key(String kind, String member, boolean direct, Class<?> origin, Class<?> receiver) {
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
    /** every class of main's the agent instrumented, with its layer; and with its jar */
    private static final Map<String, ReachLayer> LAYER = new ConcurrentHashMap<>();
    private static final Map<String, String> LAYER_JAR = new ConcurrentHashMap<>();
    /** per layer, the classes outside it (and outside the JDK) that a class of it extends: frames of theirs are the
     *  layer's own for an origin (a base class calling the subclass's methods) */
    private static final Map<ReachLayer, java.util.Set<String>> FRAMEWORK = new java.util.EnumMap<>(ReachLayer.class);

    static {
        for (ReachLayer layer : ReachLayer.values()) {
            FRAMEWORK.put(layer, ConcurrentHashMap.newKeySet());
        }
    }
    private static final Map<Key, Cell> CELLS = new ConcurrentHashMap<>();
    private static final List<String> FAILURES = new ArrayList<>();
    private static final ThreadLocal<boolean[]> BUSY = ThreadLocal.withInitial(() -> new boolean[1]);
    private static volatile boolean started;
    private static boolean dumps;
    private static volatile java.util.Set<ReachLayer> recorded = java.util.EnumSet.noneOf(ReachLayer.class);

    private ReachLog() {
    }

    /** True when the agent is in this JVM (a JVM started without it records nothing). */
    public static boolean active() {
        return started;
    }

    /**
     * Starts the record, or widens it. {@code arguments} is {@code [LAYERS:][DIRECTORY]}: the layers to record
     * ({@code sql:}, {@code parser,sql:} -- a run over main's whole suite names the one it measures, since the other's
     * Java answers there and every entry costs a stack walk) and where to write the report. With no layers named,
     * every layer is recorded. A JVM that names the agent twice records the union and writes to the first directory
     * named. False when the agent was started in this JVM before.
     */
    static synchronized boolean start(String arguments) {
        String directory = arguments;
        java.util.EnumSet<ReachLayer> layers = java.util.EnumSet.allOf(ReachLayer.class);
        int colon = arguments == null ? -1 : arguments.indexOf(':');
        if (colon >= 0 && arguments.substring(0, colon).matches("(parser|sql)(,(parser|sql))*")) {
            layers = java.util.EnumSet.noneOf(ReachLayer.class);
            for (String name : arguments.substring(0, colon).split(",")) {
                layers.add(ReachLayer.named(name));
            }
            directory = arguments.substring(colon + 1);
        }
        String into = directory == null || directory.isBlank() ? null : directory;
        java.util.EnumSet<ReachLayer> all = java.util.EnumSet.copyOf(layers);
        all.addAll(recorded);
        recorded = all;
        boolean first = !started;
        started = true;
        if (into != null && !dumps) {
            dumps = true;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    dump(Path.of(into));
                } catch (RuntimeException e) {
                    System.err.println("ReachLog: no report written: " + e);
                }
            }, "reach-log"));
        }
        return first;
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

    /** The mark of an origin that has no code source: {@code ?loader:<the defining loader's class>@<that class's jar>}. */
    static final String LOADER = "?loader:";

    /**
     * Where a class comes from, for a row's origin: its code source's jar ({@link #jarOf}); and for a class with NO
     * code source -- one a loader defined from bytes ({@code ClassLoader.defineClass} given no protection domain: a
     * test running main's class file beside the overlay's shadow of the same name) -- what the JVM can still say of
     * it: its DEFINING LOADER's class and that class's own code source, as
     * {@code ?loader:<loader class>@<the loader class's jar>} (core_rust/swap/reach_report.py classes the origin by
     * the loader's jar). {@code ?} alone when the bootstrap loader defined it.
     */
    static String sourceOf(Class<?> type) {
        String jar = jarOf(type.getProtectionDomain());
        if (!jar.equals("?")) {
            return jar;
        }
        ClassLoader loader = type.getClassLoader();
        if (loader == null) {
            return "?";
        }
        return LOADER + loader.getClass().getName() + "@" + jarOf(loader.getClass().getProtectionDomain());
    }

    /** True when this JVM records the layer ({@link #start}). */
    public static boolean records(ReachLayer layer) {
        return recorded.contains(layer);
    }

    static void loaded(ReachLayer layer, String className, String jar) {
        LAYER.put(className, layer);
        LAYER_JAR.put(className, jar);
        record("load", className, "-", null);
    }

    /** A class outside the layer that a class of the layer extends (by its binary name). */
    static void extended(ReachLayer layer, String className) {
        FRAMEWORK.get(layer).add(className);
    }

    /** The classes outside each layer that its classes extend, as this JVM saw them. */
    public static java.util.Set<String> extendedBy(ReachLayer layer) {
        return new java.util.TreeSet<>(FRAMEWORK.get(layer));
    }

    /** True for a frame that is the layer's own: a class of it, or one its classes extend (and that one's nested). */
    private static boolean ofLayer(ReachLayer layer, String name) {
        if (LAYER.get(name) == layer) {
            return true;
        }
        java.util.Set<String> framework = FRAMEWORK.get(layer);
        if (framework.isEmpty()) {
            return false;
        }
        int nested = name.indexOf('$');
        return framework.contains(nested < 0 ? name : name.substring(0, nested));
    }

    static synchronized void failed(String name, Throwable t) {
        FAILURES.add(name + ": " + t);
    }

    /** The call the agent puts at the head of every method of the layer. */
    public static void enter(String member) {
        enterOn(null, member);
    }

    /** The call the agent puts at the head of an interface's default method: {@link #enter}, with the object the
     *  method was entered on (its class is the row's receiver; the object is not kept). */
    public static void enterOn(Object receiver, String member) {
        boolean[] busy = BUSY.get();
        if (busy[0]) {
            return;
        }
        busy[0] = true;
        try {
            record("enter", member.substring(0, member.indexOf('#')), member.substring(member.indexOf('#') + 1),
                    receiver == null ? null : receiver.getClass());
        } finally {
            busy[0] = false;
        }
    }

    private static boolean jdk(String name) {
        return name.startsWith("java.") || name.startsWith("jdk.") || name.startsWith("sun.")
                || name.equals(SELF) || name.startsWith(AGENT);
    }

    private static void record(String kind, String className, String member, Class<?> receiver) {
        // the layer of the class loaded or entered: its own classes are "the layer" here, another layer's are callers
        ReachLayer layer = LAYER.get(className);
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
                } else if (ofLayer(layer, name)) {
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
        Key key = new Key(kind, className + "#" + member, direct, origin == null ? Thread.class : origin, receiver);
        Cell cell = CELLS.get(key);
        if (cell == null) {
            cell = CELLS.computeIfAbsent(key, k -> new Cell(stack(layer)));
        }
        cell.count.incrementAndGet();
    }

    /** The frames outside the JDK, JUnit and the layer, origin first, at most {@link #STACK_FRAMES}. */
    private static String stack(ReachLayer layer) {
        return WALKER.walk(frames -> {
            StringBuilder out = new StringBuilder();
            int[] n = {0};
            frames.filter(f -> !jdk(f.getClassName()) && !f.getClassName().startsWith("org.junit.")
                    && !ofLayer(layer, f.getClassName())).limit(STACK_FRAMES)
                    .forEach(f -> out.append(n[0]++ == 0 ? "" : " < ").append(f.getClassName()).append('.')
                            .append(f.getMethodName()).append(':').append(f.getLineNumber()));
            return out.toString();
        });
    }

    /** The record so far of one layer (of every layer when null), sorted. A row whose origin is
     *  {@code java.lang.Thread} had no frame outside the JDK and the layer under it (a thread's own start).
     *
     *  <p>A row is an origin CLASS's, told by its name AND where it comes from ({@link #sourceOf}: its jar, or its
     *  defining loader): two classes of one name in one JVM -- the overlay's shadow and main's class file a test
     *  defined beside it -- are two rows. (Keyed on the name alone, one of the two replaced the other and its count
     *  was lost: the full reach run at 07b64fb573 held one of each such pair.) Classes equal in both -- the same
     *  bytes defined twice by two loaders of one class -- are one row, their counts summed. A default method's
     *  entries are apart by receiver class as well, told the same way. */
    public static List<Event> events(ReachLayer layer) {
        Map<String, Event> sorted = new TreeMap<>();
        CELLS.forEach((key, cell) -> {
            int hash = key.member().indexOf('#');
            if (layer != null && LAYER.get(key.member().substring(0, hash)) != layer) {
                return;
            }
            Event e = new Event(key.kind(), key.member().substring(0, hash), key.member().substring(hash + 1),
                    key.direct(), key.origin().getName(), sourceOf(key.origin()),
                    cell.count.get(), cell.stack,
                    key.receiver() == null ? "-" : key.receiver().getName() + "@" + sourceOf(key.receiver()));
            sorted.merge(e.kind() + "\t" + e.className() + "\t" + e.member() + "\t" + e.direct() + "\t" + e.origin()
                    + "\t" + e.originJar() + "\t" + e.receiver(), e, ReachLog::summed);
        });
        return List.copyOf(sorted.values());
    }

    /** Two rows of one key as one: the counts summed, the stack that sorts first (whichever cell came first). */
    private static Event summed(Event a, Event b) {
        return new Event(a.kind(), a.className(), a.member(), a.direct(), a.origin(), a.originJar(),
                a.count() + b.count(), a.stack().compareTo(b.stack()) <= 0 ? a.stack() : b.stack(), a.receiver());
    }

    /** The classes the agent could not instrument (none, or the record is not to be trusted). */
    public static synchronized List<String> failures() {
        return List.copyOf(FAILURES);
    }

    /** The classes of main's layer this JVM defined, each with its jar. */
    public static Map<String, String> layerClasses(ReachLayer layer) {
        Map<String, String> out = new TreeMap<>();
        LAYER.forEach((name, its) -> {
            if (its == layer) {
                out.put(name, LAYER_JAR.getOrDefault(name, "?"));
            }
        });
        return out;
    }

    /** Writes {@code reach-<pid>-<nanos>.tsv}: {@code #} head lines (the JVM's command, where each layer's shadowed
     *  names come from on its class path, the classes defined), then every layer's {@link Event}s as tab-separated
     *  lines of nine columns, the receiver last (core_rust/swap/reach_report.py takes a layer's by the classes'
     *  packages, and reads an older report's eight). */
    public static Path dump(Path directory) {
        StringBuilder out = new StringBuilder();
        out.append("# command\t").append(System.getProperty("sun.java.command", "?").replace('\t', ' ')).append('\n');
        for (ReachLayer layer : ReachLayer.values()) {
            for (String shadowed : layer.sentinels()) {
                URL at = ClassLoader.getSystemResource(layer.sentinelPackage() + shadowed + ".class");
                String where = at == null ? "absent" : at.getPath().replaceFirst("!.*$", "");
                int last = where.lastIndexOf('/');
                int before = last <= 0 ? -1 : where.lastIndexOf('/', last - 1);
                out.append("# first\t").append(shadowed).append('\t').append(where.substring(before + 1))
                        .append('\n');
            }
        }
        out.append("# layers\t").append(recorded).append('\n');
        for (ReachLayer layer : ReachLayer.values()) {
            if (!FRAMEWORK.get(layer).isEmpty()) {
                out.append("# extends\t").append(layer.flagName()).append('\t')
                        .append(String.join(" ", extendedBy(layer))).append('\n');
            }
        }
        out.append("# classes\t").append(LAYER_JAR.size()).append('\n');
        synchronized (ReachLog.class) {
            for (String failure : FAILURES) {
                out.append("# FAILED\t").append(failure.replace('\t', ' ').replace('\n', ' ')).append('\n');
            }
        }
        for (Event e : events(null)) {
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
