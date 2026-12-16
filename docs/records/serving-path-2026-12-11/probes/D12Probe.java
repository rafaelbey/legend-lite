// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

// RECORD (2026-12-13): D12's AND D13's NUMBERS (HOMEWORK.md 27). The lines that write a kept database's build,
//   acquisitions, lock holds and runs to $D12_OUT, applied with d12-instrumentation.diff to 099292d9c1; never built.

package com.legend.exec;

import com.legend.cache.Hash;
import com.legend.executionplan.ExecutionPlan;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

/** Writes one TSV line per kept-database build, acquisition, lock hold and run to $D12_OUT/d12-PID-START.tsv. */
final class D12Probe {
    private D12Probe() {
    }

    private static final java.io.@com.legend.base.Nullable PrintWriter OUT = open();
    static final boolean ON = OUT != null;
    private static final boolean HEAP = System.getenv("D12_HEAP") != null;
    private static final long T0 = System.currentTimeMillis();

    /** Every kept session built, by identity token: [store, kind, key]. */
    private static final java.util.Map<Object, String[]> KEPT =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    private static final java.util.Map<Object, Sessions.Session> KEPT_SESSIONS =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    private static final ThreadLocal<long[]> BUILT_HERE = ThreadLocal.withInitial(() -> new long[] {0});
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[] {0});
    private static final java.util.concurrent.atomic.AtomicLong BUILDS = new java.util.concurrent.atomic.AtomicLong();

    private static java.io.@com.legend.base.Nullable PrintWriter open() {
        String dir = System.getenv("D12_OUT");
        if (dir == null) {
            dir = System.getProperty("d12.out");
        }
        if (dir == null) {
            return null;
        }
        try {
            java.nio.file.Files.createDirectories(java.nio.file.Path.of(dir));
            long pid = ProcessHandle.current().pid();
            java.nio.file.Path f = java.nio.file.Path.of(dir, "d12-" + pid + "-" + System.currentTimeMillis() + ".tsv");
            java.io.PrintWriter w = new java.io.PrintWriter(java.nio.file.Files.newBufferedWriter(f,
                    java.nio.charset.StandardCharsets.UTF_8), true);
            w.println("JVM\t" + pid + "\t" + System.getenv("TEST_TARGET") + "\t" + System.getenv("D12_LABEL") + "\t"
                    + Runtime.getRuntime().availableProcessors() + "\t" + Runtime.getRuntime().maxMemory() + "\t"
                    + String.valueOf(System.getProperty("sun.java.command")).replace('\t', ' '));
            Runtime.getRuntime().addShutdownHook(new Thread(D12Probe::summary));
            return w;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static synchronized void line(String s) {
        java.io.PrintWriter w = OUT;
        if (w != null) {
            w.println(s);
        }
    }

    private static long ms() {
        return System.currentTimeMillis() - T0;
    }

    static String kind(ExecutionPlan.Target target) {
        return switch (target.database()) {
            case ExecutionPlan.Database.Platform p -> "platform:" + p.type();
            case ExecutionPlan.Database.Declared d -> String.valueOf(d.connection().databaseType());
            case ExecutionPlan.Database.System s -> "system:" + s.type();
        };
    }

    /** What to read before a build: [nanos, heap used after GC (or -1), rss kB]. */
    static long[] before() {
        if (!ON) {
            return new long[0];
        }
        long h = HEAP ? heap() : -1;
        long r = rssKb();
        return new long[] {System.nanoTime(), h, r};
    }

    static void opened(long[] b) {
        if (ON && b.length == 3) {
            long[] o = java.util.Arrays.copyOf(b, 4);
            o[3] = System.nanoTime();
            BUILT_HERE.get()[0] = o[3];
            OPENED.set(o);
        }
    }

    private static final ThreadLocal<long[]> OPENED = new ThreadLocal<>();

    /** The build of {@code s} (kept by {@code store} under {@code key}) is done: its numbers written. */
    static Sessions.Session built(String store, ExecutionPlan.Target target, Hash key, Sessions.Session s) {
        if (!ON) {
            return s;
        }
        long t2 = System.nanoTime();
        long[] o = OPENED.get();
        OPENED.remove();
        String kind = kind(target);
        String k = key.hex().substring(0, 12);
        long heapAfter = HEAP ? heap() : -1;
        long rss = rssKb();
        long rows = -1;
        long tables = -1;
        long mem = -1;
        String settings = "";
        String shape = "";
        long tMeasure = System.nanoTime();
        try {
            Connection c = s.connection();
            boolean auto = c.getAutoCommit();
            if (auto) {
                java.util.List<String> names = new java.util.ArrayList<>();
                java.sql.DatabaseMetaData md = c.getMetaData();
                String q = md.getIdentifierQuoteString().trim();
                try (ResultSet rs = md.getTables(null, null, "%", null)) {
                    while (rs.next()) {
                        String schema = rs.getString("TABLE_SCHEM");
                        String type = String.valueOf(rs.getString("TABLE_TYPE"));
                        String name = rs.getString("TABLE_NAME");
                        if (schema != null && (schema.equalsIgnoreCase("information_schema")
                                || schema.equalsIgnoreCase("pg_catalog"))) {
                            continue;
                        }
                        if (type.toUpperCase(java.util.Locale.ROOT).contains("VIEW")
                                || type.toUpperCase(java.util.Locale.ROOT).contains("SYSTEM")) {
                            continue;
                        }
                        names.add((schema == null ? "" : q + schema + q + ".") + q + name + q);
                    }
                }
                java.util.TreeMap<String, Long> counts = new java.util.TreeMap<>();
                rows = 0;
                try (Statement st = c.createStatement()) {
                    for (String n : names) {
                        try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + n)) {
                            rs.next();
                            long r = rs.getLong(1);
                            counts.put(n, r);
                            rows += r;
                        }
                    }
                    if (kind.contains("DuckDB")) {
                        try (ResultSet rs = st.executeQuery(
                                "SELECT coalesce(sum(memory_usage_bytes),0) FROM duckdb_memory()")) {
                            rs.next();
                            mem = rs.getLong(1);
                        }
                        try (ResultSet rs = st.executeQuery(
                                "SELECT current_setting('threads'), current_setting('memory_limit')")) {
                            rs.next();
                            settings = rs.getString(1) + "|" + rs.getString(2);
                        }
                    }
                }
                tables = names.size();
                shape = Integer.toHexString(counts.toString().hashCode());
            } else {
                settings = "autocommit-off";
            }
        } catch (Exception | Error e) {
            settings = "measure-failed:" + e.getClass().getSimpleName();
        }
        long tMeasured = System.nanoTime();
        long openNs = o == null ? -1 : o[3] - o[0];
        long loadNs = o == null ? -1 : t2 - o[3];
        long heapDelta = o == null || o[1] < 0 ? -1 : heapAfter - o[1];
        long rssDelta = o == null ? -1 : rss - o[2];
        Object id = Sessions.identity(s);
        KEPT.put(id, new String[] {store, kind, k});
        KEPT_SESSIONS.put(id, s);
        long n = BUILDS.incrementAndGet();
        line("BUILD\t" + ms() + "\t" + Thread.currentThread().getName() + "\t" + store + "\t" + kind + "\t" + k + "\t"
                + openNs + "\t" + loadNs + "\t" + tables + "\t" + rows + "\t" + mem + "\t" + heapDelta + "\t"
                + rssDelta + "\t" + rss + "\t" + settings + "\t" + shape + "\t" + n + "\t" + live() + "\t"
                + (tMeasured - tMeasure) + "\t" + target.loads().size());
        return s;
    }

    /** The kept sessions still open. */
    private static int live() {
        java.util.List<Sessions.Session> all;
        synchronized (KEPT_SESSIONS) {
            all = new java.util.ArrayList<>(KEPT_SESSIONS.values());
        }
        int n = 0;
        for (Sessions.Session s : all) {
            if (!Sessions.closed(s)) {
                n++;
            }
        }
        return n;
    }

    /** A call for {@code key} in {@code store} returned, {@code t0} when it began: a hit, or the build it made. */
    static void acquired(String store, ExecutionPlan.Target target, Hash key, long t0) {
        if (!ON) {
            return;
        }
        long[] b = BUILT_HERE.get();
        boolean built = b[0] != 0 && b[0] >= t0;
        b[0] = 0;
        COUNTS.get()[0]++;
        if (built) {
            COUNTS.get()[1]++;
        }
        line("ACQ\t" + ms() + "\t" + Thread.currentThread().getName() + "\t" + store + "\t" + kind(target) + "\t"
                + key.hex().substring(0, 12) + "\t" + (built ? "build" : "hit") + "\t" + (System.nanoTime() - t0));
    }

    /** A lock hold on a kept session ended. */
    static void held(Object identity, long waitNs, long holdNs, boolean contended, int holdCount) {
        if (!ON) {
            return;
        }
        String[] m = KEPT.get(identity);
        if (holdCount == 1) {
            COUNTS.get()[2] += holdNs;
            COUNTS.get()[3] += waitNs;
        }
        line("HOLD\t" + ms() + "\t" + Thread.currentThread().getName() + "\t" + (m == null ? "?" : m[0]) + "\t"
                + (m == null ? "?" : m[1]) + "\t" + (m == null ? "?" : m[2]) + "\t" + waitNs + "\t" + holdNs + "\t"
                + contended + "\t" + holdCount);
    }

    /** This thread's counters: kept acquisitions, builds, lock-held nanoseconds, lock-wait nanoseconds. */
    private static final ThreadLocal<long[]> COUNTS = ThreadLocal.withInitial(() -> new long[4]);
    private static final ThreadLocal<java.util.ArrayDeque<long[]>> MARKS =
            ThreadLocal.withInitial(java.util.ArrayDeque::new);

    static int enter() {
        MARKS.get().push(COUNTS.get().clone());
        return DEPTH.get()[0]++;
    }

    static void exit(String entry, int depth, long t0, String kinds, String source, boolean ok) {
        DEPTH.get()[0] = depth;
        long[] mark = MARKS.get().poll();
        if (!ON || mark == null) {
            return;
        }
        long[] c = COUNTS.get();
        line("RUN\t" + ms() + "\t" + Thread.currentThread().getName() + "\t" + entry + "\t" + depth + "\t"
                + (System.nanoTime() - t0) + "\t" + kinds + "\t" + source + "\t" + ok + "\t" + (c[0] - mark[0])
                + "\t" + (c[1] - mark[1]) + "\t" + (c[2] - mark[2]) + "\t" + (c[3] - mark[3]));
    }

    static String kinds(java.util.List<ExecutionPlan.Node> roots) {
        if (!ON) {
            return "";
        }
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        java.util.List<ExecutionPlan.Target> ts = new java.util.ArrayList<>();
        for (ExecutionPlan.Node r : roots) {
            PlanRunner.targets(r, ts);
        }
        for (ExecutionPlan.Target t : ts) {
            out.add(kind(t) + (t.loads().isEmpty() ? "" : "+loads"));
        }
        int seeds = 0;
        for (ExecutionPlan.Node r : roots) {
            seeds += loadSteps(r);
        }
        return String.join(",", out) + (seeds > 0 ? ",seedsteps:" + seeds : "");
    }

    /** A heap reading after GC before a seeding program, in heap mode; else -1. */
    static long seedHeap(String kinds) {
        return ON && HEAP && kinds.contains("seedsteps:") ? heap() : -1;
    }

    /** A program that seeded its caller's session ran: the seeded database's tables, rows and memory. */
    static void seeded(String kinds, java.util.List<ExecutionPlan.Node> roots, PlanSessions.Source sessions,
            long ns, long heapBefore) {
        if (!ON || !kinds.contains("seedsteps:")) {
            return;
        }
        long heapDelta = heapBefore < 0 ? -1 : heap() - heapBefore;
        ExecutionPlan.Load first = null;
        for (ExecutionPlan.Node r : roots) {
            first = firstLoad(r);
            if (first != null) {
                break;
            }
        }
        if (first == null) {
            return;
        }
        String kind = kind(first.target());
        long[] m = {-1, -1, -1};
        int id = -1;
        String note = "";
        try {
            Sessions.Session s = PlanSessions.d12Given(sessions);
            if (s == null) {
                note = "not-a-given-session:" + sessions.getClass().getSimpleName();
            } else {
                id = System.identityHashCode(Sessions.identity(s));
                m = measure(s.connection(), kind);
            }
        } catch (RuntimeException | java.sql.SQLException e) {
            note = "measure-failed:" + e.getClass().getSimpleName();
        }
        line("SEED\t" + ms() + "\t" + kind + "\t" + ns + "\t" + m[0] + "\t" + m[1] + "\t" + m[2] + "\t"
                + heapDelta + "\t" + Integer.toHexString(id) + "\t" + kinds + "\t" + note);
    }

    private static ExecutionPlan.@com.legend.base.Nullable Load firstLoad(ExecutionPlan.Node node) {
        if (node instanceof ExecutionPlan.Load l) {
            return l;
        }
        if (node instanceof ExecutionPlan.Sequence s) {
            for (ExecutionPlan.Node step : s.steps()) {
                ExecutionPlan.Load l = firstLoad(step);
                if (l != null) {
                    return l;
                }
            }
        }
        return null;
    }

    /** [tables, rows, duckdb_memory bytes or -1] of the database {@code c} is on. */
    private static long[] measure(Connection c, String kind) throws java.sql.SQLException {
        java.util.List<String> names = new java.util.ArrayList<>();
        java.sql.DatabaseMetaData md = c.getMetaData();
        String q = md.getIdentifierQuoteString().trim();
        try (ResultSet rs = md.getTables(null, null, "%", null)) {
            while (rs.next()) {
                String schema = rs.getString("TABLE_SCHEM");
                String type = String.valueOf(rs.getString("TABLE_TYPE")).toUpperCase(java.util.Locale.ROOT);
                if (schema != null && (schema.equalsIgnoreCase("information_schema")
                        || schema.equalsIgnoreCase("pg_catalog"))) {
                    continue;
                }
                if (type.contains("VIEW") || type.contains("SYSTEM")) {
                    continue;
                }
                names.add((schema == null ? "" : q + schema + q + ".") + q + rs.getString("TABLE_NAME") + q);
            }
        }
        long rows = 0;
        long mem = -1;
        try (Statement st = c.createStatement()) {
            for (String n : names) {
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + n)) {
                    rs.next();
                    rows += rs.getLong(1);
                }
            }
            if (kind.contains("DuckDB")) {
                try (ResultSet rs = st.executeQuery(
                        "SELECT coalesce(sum(memory_usage_bytes),0) FROM duckdb_memory()")) {
                    rs.next();
                    mem = rs.getLong(1);
                }
            }
        }
        return new long[] {names.size(), rows, mem};
    }

    private static int loadSteps(ExecutionPlan.Node node) {
        if (node instanceof ExecutionPlan.Load) {
            return 1;
        }
        if (node instanceof ExecutionPlan.Sequence s) {
            int n = 0;
            for (ExecutionPlan.Node step : s.steps()) {
                n += loadSteps(step);
            }
            return n;
        }
        return 0;
    }

    private static long heap() {
        for (int i = 0; i < 2; i++) {
            System.gc();
        }
        Runtime r = Runtime.getRuntime();
        return r.totalMemory() - r.freeMemory();
    }

    private static long rssKb() {
        try {
            for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/self/status"))) {
                if (l.startsWith("VmRSS:")) {
                    return Long.parseLong(l.replaceAll("[^0-9]", ""));
                }
            }
        } catch (java.io.IOException e) {
            return -1;
        }
        return -1;
    }

    private static void summary() {
        long threads = -1;
        try (var s = java.nio.file.Files.list(java.nio.file.Path.of("/proc/self/task"))) {
            threads = s.count();
        } catch (java.io.IOException e) {
            threads = -1;
        }
        line("END\t" + ms() + "\t" + BUILDS.get() + "\t" + live() + "\t" + rssKb() + "\t" + threads);
        java.io.PrintWriter w = OUT;
        if (w != null) {
            w.flush();
        }
    }
}
