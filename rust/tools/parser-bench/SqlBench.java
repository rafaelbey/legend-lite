// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.database.Databases;
import com.legend.executionplan.MirJson;
import com.legend.executionplan.SeamMirJson;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlQuery;
import com.legend.sql.dialect.HostOperations;
import com.legend.sql.dialect.SqlDialect;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * The SQL generation benchmark's Java side (docs/rust-port/SQL_BENCH.md; bar item 7 of the SQL gate): main's dialects
 * ({@code com.legend.sql.dialect}, made by main's {@code Databases.dialect}) rendering main's own SQL tree on a warm
 * JVM, over the input sets rust/tools/parser-bench/sql_inputs.py writes, with the statistics
 * rust/lite-dialect/benches/sql_bench.rs takes of the Rust renderer, by the same definitions (that file's head names
 * the modes, the options and the timed region). A fixed-iteration harness, as the parser's ParserBench.
 *
 * <p>The tree is in memory before the clock: a query read from its MirJson text by main's {@code MirJson.readQuery},
 * a DDL or DML statement (the reported setup ops) by {@code SeamMirJson} -- main's MirJson with the statements' codec
 * spliced in, generated from main's source by the overlay's generator and compiled into this harness's own classes
 * (main's MirJson reads no statement; no jar of the overlay is on this side's class path). Which dialect answers is
 * the class path's matter: main's jars (the gating view), or the SQL overlay ahead of them with the Rust library
 * named (the hand-off view); the last lines say where the classes came from.
 *
 * <pre>java -cp CLASSES:JARS SqlBench SIDE MODE FILE [key=value...]</pre>
 * FILE is {@code <class>.<Dialect>.bin}; one line {@code SIDE<TAB>class<TAB>Dialect/op<TAB>metric<TAB>value} per number.
 */
public final class SqlBench {

    private SqlBench() {
    }

    private record Item(String op, String sha, int bytes, Object tree, String answer) {
    }

    private static final List<String> OPS = List.of("query.renderStatement", "query.render", "ddl.render", "dml.render",
            "dml.renderStatement", "names", "facts", "catalog", "host");
    private static final List<String> SYNTHETIC = List.of("names", "facts", "catalog", "host");
    private static final String[] NAMES = {"orders", "Order Items", "select", "tradeId", "a\"b", "PERSON_1"};
    private static final Json.Config DEEP = new Json.Config(1 << 20);
    private static final long STACK = 512L << 20;

    /** What keeps a call's answer alive past the call, so the JIT cannot drop the render. */
    private static volatile Object sink;

    private static String side;
    private static String klass;
    private static String dialect;
    private static DatabaseType type;
    private static boolean held;

    private static void line(String op, String metric, Object value) {
        System.out.println(side + "\t" + klass + "\t" + dialect + "/" + op + "\t" + metric + "\t" + value);
    }

    private static List<Item> read(String path, boolean synthetic) throws Exception {
        byte[] data = Files.readAllBytes(Path.of(path));
        List<Item> items = new ArrayList<>();
        int at = 0;
        while (at < data.length) {
            int end = at;
            while (data[end] != '\n') {
                end++;
            }
            String[] head = new String(data, at, end - at, StandardCharsets.UTF_8).split("\t");
            int bytes = Integer.parseInt(head[2]), answerBytes = Integer.parseInt(head[3]);
            Json.Obj mir = (Json.Obj) Json.parse(new String(data, end + 1, bytes, StandardCharsets.UTF_8), DEEP);
            int from = end + 1 + bytes + 1;
            Object tree = switch (head[0]) {
                case "query.renderStatement", "query.render" -> MirJson.readQuery(mir);
                case "ddl.render" -> SeamMirJson.readDdl(mir);
                case "dml.render", "dml.renderStatement" -> SeamMirJson.readDml(mir);
                default -> throw new IllegalArgumentException("no op " + head[0]);
            };
            items.add(new Item(head[0], head[1], bytes, tree,
                    new String(data, from, answerBytes, StandardCharsets.UTF_8)));
            at = from + answerBytes + 1;
        }
        if (synthetic) {
            for (String op : SYNTHETIC) {
                items.add(new Item(op, "-", 0, null, ""));
            }
        }
        return items;
    }

    /** The dialect a use is given: main's own door, the product's settings. */
    private static SqlDialect fresh() {
        return Databases.dialect(type);
    }

    private static String joined(Supplier<List<String>> parts) {
        try {
            return String.join("\u0001", parts.get());
        } catch (RuntimeException e) {
            return "!" + e.getClass().getSimpleName();
        }
    }

    /** One op of {@code d}: the SQL text (a synthetic op: its answers' text); a refusal throws. */
    private static String answer(SqlDialect d, Item item) {
        return switch (item.op) {
            case "query.renderStatement" -> d.renderStatement((SqlQuery) item.tree).sql();
            case "query.render" -> d.render((SqlQuery) item.tree);
            case "ddl.render" -> d.render((SqlDdl) item.tree);
            case "dml.render" -> d.render((SqlDml) item.tree);
            case "dml.renderStatement" -> d.renderStatement((SqlDml) item.tree).sql();
            case "names" -> {
                List<String> out = new ArrayList<>();
                for (String n : NAMES) {
                    out.add(d.physicalName(n));
                    out.add(d.storedName(n, false));
                    out.add(d.storedName(n, true));
                    out.add(d.insertColumnName(n, false));
                }
                yield String.join("\u0001", out);
            }
            case "facts" -> String.join("\u0001", d.sessionSetup()) + "\u0001" + d.timestampColumnDigits() + "\u0001"
                    + d.finestTimestampDigits();
            case "catalog" -> joined(() -> List.of(d.catalogColumnsQuery("main", "orders")));
            case "host" -> {
                HostOperations h = d.hostOperations();
                yield joined(() -> h.openDatabase("bench_db")) + "\u0002" + joined(() -> h.useDatabase("bench_db"))
                        + "\u0002" + joined(() -> h.closeDatabase("bench_db"));
            }
            default -> throw new IllegalArgumentException("no op " + item.op);
        };
    }

    /** One timed call: the region's nanoseconds, negative when it refused. {@code mine} is the thread's own dialect
     *  when the mode holds one, else a dialect is made inside the region. */
    private static long timed(SqlDialect mine, Item item) {
        long t0 = System.nanoTime();
        boolean answered;
        try {
            sink = answer(mine != null ? mine : fresh(), item);
            answered = true;
        } catch (RuntimeException | StackOverflowError e) {
            answered = false;
        }
        long ns = Math.max(1, System.nanoTime() - t0);
        return answered ? ns : -ns;
    }

    /** {@code k} back-to-back calls of one item under ONE pair of clock reads (the {@code finer} mode): the region's
     *  nanoseconds, negative when a call refused. Each call as {@link #timed}'s: its dialect made inside the region
     *  unless the mode holds one. */
    private static long timedK(SqlDialect mine, Item item, int k) {
        boolean answered = true;
        long t0 = System.nanoTime();
        for (int i = 0; i < k; i++) {
            try {
                sink = answer(mine != null ? mine : fresh(), item);
            } catch (RuntimeException | StackOverflowError e) {
                answered = false;
            }
        }
        long ns = Math.max(1, System.nanoTime() - t0);
        return answered ? ns : -ns;
    }

    /** Whether a duration is a whole number of the clock's 125/3 ns ticks (a difference of two readings each rounded
     *  down to a nanosecond: within one of n * 125 / 3). A clock of nanosecond steps passes 5 values in 125. */
    private static boolean onTick(long ns) {
        long r = ns % 125;
        return r == 0 || r == 41 || r == 42 || r == 83 || r == 84;
    }

    private static int passesOf(double passNs, int n, double measureS, int minPasses, int minSamples) {
        int passes = (int) Math.ceil(measureS * 1e9 / passNs);
        passes = Math.max(passes, minPasses);
        passes = Math.max(passes, Math.min((minSamples + n - 1) / n, (int) Math.floor(3 * measureS * 1e9 / passNs)));
        return Math.min(passes, Math.max(5_000_000 / n, minPasses));
    }

    /**
     * THE {@code finer} MODE'S FIGURES of one op, after its warm-up: a process of its own, never part of a gated run
     * (so no gated number's JIT profile moves). {@code p50/p95/p99_k1_ns}: every call timed alone, the gated
     * definition again in this process. {@code p50/p95/p99_k<K>_ns} ({@code k=K}, default 16): a SAMPLE IS K
     * BACK-TO-BACK CALLS OF ONE ITEM under one pair of clock reads, written as sample/K -- {@code System.nanoTime}
     * ticks 125/3 ns here (mach_absolute_time), so a K-call sample resolves 125/(3K) ns a call. The sampled unit
     * changes: a percentile of K-call means of one statement, not of single calls. The same definitions as
     * rust/lite-dialect/benches/sql_bench.rs's {@code finer}.
     */
    private static void finer(String op, List<Item> items, String[] args, double passNs) throws Exception {
        double measureS = option(args, "measure_s", 2);
        int minPasses = (int) option(args, "min_passes", 5), minSamples = (int) option(args, "min_samples", 20000);
        int k = (int) option(args, "k", 16);
        if (k < 1) {
            throw new IllegalArgumentException("k=K: at least 1");
        }
        SqlDialect mine = heldDialect();
        int n = items.size();
        int passes = passesOf(passNs, n, measureS, minPasses, minSamples);
        long[] singles = new long[passes * n];
        int at = 0, answered = 0;
        for (int p = 0; p < passes; p++) {
            for (Item item : items) {
                long t = timed(mine, item);
                if (t > 0) {
                    answered++;
                }
                singles[at++] = Math.abs(t);
            }
        }
        Arrays.sort(singles);
        line(op, "finer_k", k);
        line(op, "calls_k1", singles.length);
        line(op, "refused_k1", singles.length - answered);
        line(op, "p50_k1_ns", percentile(singles, 0.50));
        line(op, "p95_k1_ns", percentile(singles, 0.95));
        line(op, "p99_k1_ns", percentile(singles, 0.99));
        java.util.TreeMap<Long, Integer> distinct = new java.util.TreeMap<>();
        long on = 0;
        for (long s : singles) {
            distinct.merge(s, 1, Integer::sum);
            if (onTick(s)) {
                on++;
            }
        }
        line(op, "distinct_durations_k1", distinct.size());
        line(op, "tick_on_share_k1", String.format("%.4f", on / (double) singles.length));
        String hist = text(args, "hist");
        if (hist != null) {
            StringBuilder text = new StringBuilder();
            distinct.forEach((d, c) -> text.append(d).append('\t').append(c).append('\n'));
            Files.writeString(Path.of(hist + "." + op + ".tsv"), text);
        }
        passes = passesOf(passNs * k, n, measureS, minPasses, minSamples);
        long[] samples = new long[passes * n];
        at = 0;
        int whole = 0;
        long total = 0;
        for (int p = 0; p < passes; p++) {
            for (Item item : items) {
                long t = timedK(mine, item, k);
                if (t > 0) {
                    whole++;
                }
                samples[at++] = Math.abs(t);
                total += Math.abs(t);
            }
        }
        Arrays.sort(samples);
        line(op, "samples_k" + k, samples.length);
        line(op, "refused_k" + k, samples.length - whole);
        line(op, "p50_k" + k + "_ns", String.format("%.1f", percentile(samples, 0.50) / (double) k));
        line(op, "p95_k" + k + "_ns", String.format("%.1f", percentile(samples, 0.95) / (double) k));
        line(op, "p99_k" + k + "_ns", String.format("%.1f", percentile(samples, 0.99) / (double) k));
        line(op, "min_k" + k + "_ns", String.format("%.1f", samples[0] / (double) k));
        line(op, "mean_k" + k + "_ns", String.format("%.1f", total / ((double) samples.length * k)));
    }

    private static void finerMode(List<Item> items, String[] args, boolean gating) throws Exception {
        double batchMs = option(args, "batch_ms", 100), cap = option(args, "warm_cap_s", 20);
        String only = text(args, "only");
        for (String op : OPS) {
            List<Item> of = of(items, op);
            if (of.isEmpty() || (only != null && !only.equals(op))) {
                continue;
            }
            double[] w = warmUp(heldDialect(), op, of, batchMs, cap, gating);
            line(op, "warmup_stable_finer", (long) w[2]);
            finer(op, of, args, w[4]);
        }
    }

    private static SqlDialect heldDialect() {
        return held ? fresh() : null;
    }

    /** A pass: [the sum of its regions' nanoseconds, how many answered]. */
    private static long[] pass(SqlDialect mine, List<Item> items) {
        long ns = 0, answered = 0;
        for (Item i : items) {
            long t = timed(mine, i);
            ns += Math.abs(t);
            if (t > 0) {
                answered++;
            }
        }
        return new long[] {ns, answered};
    }

    private static double option(String[] args, String key, double otherwise) {
        String v = text(args, key);
        return v == null ? otherwise : Double.parseDouble(v);
    }

    private static String text(String[] args, String key) {
        for (String a : args) {
            if (a.startsWith(key + "=")) {
                return a.substring(key.length() + 1);
            }
        }
        return null;
    }

    /** Nearest rank: the smallest value with at least p of the samples at or below it. */
    private static long percentile(long[] sorted, double p) {
        int rank = (int) Math.min(sorted.length, Math.max(1, Math.ceil(p * sorted.length)));
        return sorted[rank - 1];
    }

    private static List<Item> of(List<Item> items, String op) {
        return items.stream().filter(i -> i.op.equals(op)).toList();
    }

    /** [batches, seconds, stable, passes a batch, the last batch's in-region ns a pass]. */
    private static double[] warmUp(SqlDialect mine, String op, List<Item> items, double batchMs, double cap,
            boolean gating) {
        long t0 = System.nanoTime();
        long[] first = pass(mine, items);
        if (gating && first[1] != items.size()) {
            throw new IllegalStateException(op + ": " + first[1] + " of " + items.size() + " answered");
        }
        int perBatch = (int) Math.max(1, Math.ceil(batchMs * 1e6 / Math.max(first[0], 1)));
        List<Double> times = new ArrayList<>();
        while (true) {
            long ns = 0;
            for (int i = 0; i < perBatch; i++) {
                ns += pass(mine, items)[0];
            }
            times.add((double) ns);
            int n = times.size();
            boolean stable = false;
            if (n >= 5) {
                double lo = Math.min(times.get(n - 1), Math.min(times.get(n - 2), times.get(n - 3)));
                double hi = Math.max(times.get(n - 1), Math.max(times.get(n - 2), times.get(n - 3)));
                stable = (hi - lo) / lo <= 0.02;
            }
            double spent = (System.nanoTime() - t0) / 1e9;
            if (stable || spent >= cap) {
                return new double[] {n, spent, stable ? 1 : 0, perBatch, times.get(n - 1) / perBatch};
            }
        }
    }

    private static void latency(String op, List<Item> items, String[] args, double passNs) {
        double measureS = option(args, "measure_s", 2);
        int minPasses = (int) option(args, "min_passes", 5), minSamples = (int) option(args, "min_samples", 20000);
        SqlDialect mine = heldDialect();
        int n = items.size();
        int passes = (int) Math.ceil(measureS * 1e9 / passNs);
        passes = Math.max(passes, minPasses);
        // more, toward minSamples calls, while that keeps the measurement within three times measure_s
        passes = Math.max(passes, Math.min((minSamples + n - 1) / n, (int) Math.floor(3 * measureS * 1e9 / passNs)));
        passes = Math.min(passes, Math.max(5_000_000 / n, minPasses));
        long[] samples = new long[passes * n];
        long[] passTimes = new long[passes];
        int at = 0;
        int answered = 0;
        long total = 0;
        for (int p = 0; p < passes; p++) {
            long sum = 0;
            for (Item item : items) {
                long t = timed(mine, item);
                if (t > 0) {
                    answered++;
                }
                samples[at++] = Math.abs(t);
                sum += Math.abs(t);
            }
            passTimes[p] = sum;
            total += sum;
        }
        Arrays.sort(samples);
        Arrays.sort(passTimes);
        int calls = samples.length;
        line(op, "calls", calls);
        line(op, "refused", calls - answered);
        line(op, "p50_ns", percentile(samples, 0.50));
        line(op, "p95_ns", percentile(samples, 0.95));
        line(op, "p99_ns", percentile(samples, 0.99));
        line(op, "min_ns", samples[0]);
        line(op, "max_ns", samples[calls - 1]);
        line(op, "mean_ns", String.format("%.1f", total / (double) calls));
        line(op, "pass_ns", percentile(passTimes, 0.50));
        line(op, "pass_min_ns", passTimes[0]);
    }

    /** {@code threads} threads, each walking the op's items from its own start with its own dialect(s): calls a second
     *  of IN-REGION time, each thread's rate, added. */
    private static void throughput(String op, List<Item> items, int threads, String[] args) throws Exception {
        double seconds = option(args, "seconds", 2), lead = option(args, "lead_s", 0.5);
        AtomicBoolean counting = new AtomicBoolean(), stop = new AtomicBoolean();
        long[][] counted = new long[threads][2];
        java.util.concurrent.atomic.AtomicReference<Throwable> died = new java.util.concurrent.atomic.AtomicReference<>();
        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int start = t * items.size() / threads;
            long[] mineCount = counted[t];
            Thread worker = new Thread(null, () -> {
                int at = start;
                long calls = 0, ns = 0;
                try {
                    SqlDialect mine = heldDialect();
                    while (!stop.get()) {
                        long region = Math.abs(timed(mine, items.get(at)));
                        if (counting.get()) {
                            calls++;
                            ns += region;
                        }
                        at = (at + 1) % items.size();
                    }
                } catch (Throwable e) {
                    // an OutOfMemoryError above all: a worker that died would make the count a lie
                    died.compareAndSet(null, e);
                }
                mineCount[0] = calls;
                mineCount[1] = ns;
            }, "sql-bench-" + t, STACK);
            workers.add(worker);
            worker.start();
        }
        Thread.sleep((long) (lead * 1000));
        counting.set(true);
        Thread.sleep((long) (seconds * 1000));
        counting.set(false);
        stop.set(true);
        for (Thread w : workers) {
            w.join();
        }
        if (died.get() != null) {
            throw new IllegalStateException(op + ": a worker died", died.get());
        }
        double rate = 0;
        long calls = 0;
        for (long[] c : counted) {
            calls += c[0];
            if (c[1] > 0) {
                rate += c[0] / (c[1] / 1e9);
            }
        }
        line(op, "calls_per_s_" + threads + "t", String.format("%.1f", rate));
        line(op, "counted_calls_" + threads + "t", calls);
    }

    private static void run(List<Item> items, String[] args, boolean gating) throws Exception {
        double batchMs = option(args, "batch_ms", 100), cap = option(args, "warm_cap_s", 20);
        String threads = text(args, "threads"), only = text(args, "only");
        for (String op : OPS) {
            List<Item> of = of(items, op);
            if (of.isEmpty() || (only != null && !only.equals(op))) {
                continue;
            }
            double[] w = warmUp(heldDialect(), op, of, batchMs, cap, gating);
            line(op, "items", of.size());
            line(op, "bytes", of.stream().mapToLong(Item::bytes).sum());
            line(op, "warmup_passes", (long) (w[0] * w[3]) + 1);
            line(op, "warmup_s", String.format("%.3f", w[1]));
            line(op, "warmup_stable", (long) w[2]);
            latency(op, of, args, w[4]);
            if (threads != null) {
                for (String t : threads.split(",")) {
                    if (!t.isEmpty()) {
                        throughput(op, of, Integer.parseInt(t), args);
                    }
                }
            }
        }
    }

    private static void cold(List<Item> items) {
        long ns = timed(null, items.get(0));
        line("first", "first_call_ns", Math.abs(ns));
        line("first", "first_call_answered", ns > 0 ? 1 : 0);
    }

    private static void mem(List<Item> items, String[] args) {
        com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        double batchMs = option(args, "batch_ms", 100), cap = option(args, "warm_cap_s", 20);
        for (String op : OPS) {
            List<Item> of = of(items, op);
            if (of.isEmpty()) {
                continue;
            }
            warmUp(null, op, of, batchMs, cap, false);
            long b0 = bean.getCurrentThreadAllocatedBytes();
            pass(null, of);
            long b1 = bean.getCurrentThreadAllocatedBytes();
            line(op, "alloc_bytes_per_call", String.format("%.1f", (b1 - b0) / (double) of.size()));
        }
    }

    private static void rss(List<Item> items, String[] args) {
        int passes = (int) option(args, "passes", 1);
        for (String op : OPS) {
            List<Item> of = of(items, op);
            if (of.isEmpty()) {
                continue;
            }
            for (int p = 0; p < passes; p++) {
                pass(null, of);
            }
            line(op, "rss_passes", passes);
        }
        line("all", "rss_ran", 1);
    }

    private static long fnv(String text) {
        long h = 0xcbf29ce484222325L;
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            h = (h ^ (b & 0xff)) * 0x100000001b3L;
        }
        return h;
    }

    /** Every item answered once by a fresh dialect and held to the frozen SQL text; a synthetic op's answer is printed
     *  as its hash, for the driver to hold the two sides to each other. */
    private static void verify(List<Item> items) {
        for (String op : OPS) {
            List<Item> of = of(items, op);
            if (of.isEmpty()) {
                continue;
            }
            int same = 0;
            for (Item item : of) {
                String got;
                try {
                    got = answer(fresh(), item);
                } catch (RuntimeException | StackOverflowError e) {
                    got = null;
                }
                if (SYNTHETIC.contains(op)) {
                    line(op, "answer_fnv", String.format("%016x", fnv(got == null ? "!" : got)));
                    same++;
                } else if (item.answer.equals(got)) {
                    same++;
                } else {
                    line(op, "differs", item.sha);
                }
            }
            line(op, "verified", of.size());
            line(op, "as_java", same);
        }
    }

    private static String source(Class<?> c) {
        var cs = c.getProtectionDomain().getCodeSource();
        return c.getName() + " " + (cs == null ? "null" : cs.getLocation().getPath().replaceAll(".*/", ""));
    }

    private static DatabaseType typeOf(String dialect) {
        return switch (dialect) {
            case "DuckDb" -> DatabaseType.DuckDB;
            case "MariaDb" -> DatabaseType.MariaDB;
            case "MySql" -> DatabaseType.MySQL;
            case "MongoDb" -> DatabaseType.MongoDB;
            default -> DatabaseType.valueOf(dialect);
        };
    }

    public static void main(String[] args) throws Exception {
        side = args[0];
        String mode = args[1];
        String path = args[2];
        String[] name = Path.of(path).getFileName().toString().split("\\.");
        klass = name[0];
        dialect = name[1];
        type = typeOf(dialect);
        held = "held".equals(text(args, "dialect"));
        boolean setup = klass.equals("setup");
        List<Item> items = read(path, setup && !mode.equals("cold"));
        Throwable[] failed = new Throwable[1];
        Thread work = new Thread(null, () -> {
            try {
                switch (mode) {
                    case "run" -> run(items, args, !setup);
                    case "cold" -> cold(items);
                    case "mem" -> mem(items, args);
                    case "rss" -> rss(items, args);
                    case "verify" -> verify(items);
                    case "finer" -> finerMode(items, args, !setup);
                    default -> throw new IllegalArgumentException("no mode " + mode);
                }
            } catch (Throwable t) {
                failed[0] = t;
            }
        }, "sql-bench", STACK);
        work.start();
        work.join();
        if (failed[0] != null) {
            failed[0].printStackTrace();
            System.exit(1);
        }
        if (!mode.equals("cold")) {
            // after the measurement (a cold run's clock must see the classes load): which jar answered, and the JVM
            System.out.println("# codesource dialect " + source(fresh().getClass()));
            System.out.println("# codesource " + source(com.legend.sql.dialect.AnsiSqlRenderer.class));
            System.out.println("# codesource " + source(SqlDialect.class));
            System.out.println("# codesource " + source(Databases.class));
            System.out.println("# codesource " + source(MirJson.class));
            System.out.println("# codesource " + source(SeamMirJson.class));
            System.out.println("# jvm " + System.getProperty("java.vm.name") + " " + System.getProperty("java.vm.version")
                    + " args " + ManagementFactory.getRuntimeMXBean().getInputArguments()
                    + " gc " + ManagementFactory.getGarbageCollectorMXBeans().stream().map(b -> b.getName()).toList()
                    + " maxheap " + Runtime.getRuntime().maxMemory());
        }
    }
}
