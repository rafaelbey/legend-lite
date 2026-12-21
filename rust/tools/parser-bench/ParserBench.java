// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.lexer.Lexer;
import com.legend.parser.GrammarLevel;
import com.legend.parser.PmcdParser;
import com.legend.parser.SpecParser;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The parser benchmark's Java side (docs/rust-port/PARSER_BENCH.md; bar item 7 of the parser gate): the parser's own
 * doors -- {@code Lexer.tokenize}, {@code SpecParser.parse}, {@code parseLambda}, {@code parseCodeBlock},
 * {@code PmcdParser.parse} -- on a warm JVM, over the input sets rust/tools/parser-bench/inputs.py writes, with the
 * statistics rust/lite-front/benches/parser_bench.rs takes of the Rust doors, by the same definitions (that file's
 * head names the modes and the timed region). A fixed-iteration harness: the repository's pinned Maven sets hold no JMH.
 * Which parser answers is the class path's matter: main's jars (the gating view), or the parser overlay ahead of them
 * with the Rust library named (the hand-off view); the first lines say where the classes came from.
 *
 * <pre>java -cp CLASSES:JARS ParserBench SIDE MODE FILE [key=value...]</pre>
 * One line {@code SIDE<TAB>class<TAB>door<TAB>metric<TAB>value} per number. The warm-up of every mode but
 * {@code cold} and {@code rss}: batches of whole passes (each at least batch_ms long) until three in a row differ by at
 * most 2% and at least five ran, or warm_cap_s. Every call runs on a thread whose stack is 512 MiB, as the Rust side's.
 */
public final class ParserBench {

    private ParserBench() {
    }

    private record Item(String door, GrammarLevel dialect, String text, int bytes) {
    }

    private record Group(String door, List<Item> items) {
    }

    /** What keeps a call's answer alive past the call, so the JIT cannot drop the parse. */
    private static volatile Object sink;

    private static String side;
    private static String klass;

    private static void line(String door, String metric, Object value) {
        System.out.println(side + "\t" + klass + "\t" + door + "\t" + metric + "\t" + value);
    }

    private static List<Item> read(String path) throws Exception {
        byte[] data = Files.readAllBytes(Path.of(path));
        List<Item> items = new ArrayList<>();
        int at = 0;
        while (at < data.length) {
            int end = at;
            while (data[end] != '\n') {
                end++;
            }
            String[] head = new String(data, at, end - at, StandardCharsets.UTF_8).split("\t");
            int bytes = Integer.parseInt(head[3]);
            items.add(new Item(head[0], GrammarLevel.valueOf(head[1]),
                    new String(data, end + 1, bytes, StandardCharsets.UTF_8), bytes));
            at = end + 1 + bytes + 1;
        }
        return items;
    }

    /** One call of a door; whether it answered (a refusal, any exception, is false). */
    private static boolean call(String door, Item item) {
        try {
            switch (door) {
                case "lex" -> sink = Lexer.tokenize(item.text);
                case "spec" -> sink = SpecParser.parse(item.text, item.dialect);
                case "lambda" -> sink = SpecParser.parseLambda(item.text, item.dialect);
                case "block" -> sink = SpecParser.parseCodeBlock(item.text, item.dialect);
                case "pmcd" -> sink = PmcdParser.parse(item.text, item.dialect);
                default -> throw new IllegalArgumentException("no door " + door);
            }
            return true;
        } catch (RuntimeException | StackOverflowError e) {
            return false;
        }
    }

    /** The file's items by door, in the fixed order lex, spec, lambda, block, pmcd; lex is each distinct text once. */
    private static List<Group> groups(List<Item> items) {
        List<Group> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<Item> lex = new ArrayList<>();
        for (Item i : items) {
            if (seen.add(i.text)) {
                lex.add(i);
            }
        }
        out.add(new Group("lex", lex));
        for (String door : List.of("spec", "lambda", "block", "pmcd")) {
            List<Item> of = items.stream().filter(i -> i.door.equals(door)).toList();
            if (!of.isEmpty()) {
                out.add(new Group(door, of));
            }
        }
        return out;
    }

    private static int pass(String door, List<Item> items) {
        int answered = 0;
        for (Item i : items) {
            if (call(door, i)) {
                answered++;
            }
        }
        return answered;
    }

    private static double option(String[] args, String key, double otherwise) {
        for (String a : args) {
            if (a.startsWith(key + "=")) {
                return Double.parseDouble(a.substring(key.length() + 1));
            }
        }
        return otherwise;
    }

    /** Nearest rank: the smallest value with at least p of the samples at or below it. */
    private static long percentile(long[] sorted, double p) {
        int rank = (int) Math.min(sorted.length, Math.max(1, Math.ceil(p * sorted.length)));
        return sorted[rank - 1];
    }

    /** [batches, seconds, stable, passes a batch, the last batch's ns a pass]. */
    private static double[] warmUp(Group g, double batchMs, double cap, boolean refusals) {
        long t0 = System.nanoTime();
        int answered = pass(g.door, g.items);
        if (!refusals && answered != g.items.size()) {
            throw new IllegalStateException(g.door + ": " + answered + " of " + g.items.size() + " answered");
        }
        double first = (System.nanoTime() - t0) / 1e9;
        int perBatch = (int) Math.max(1, Math.ceil(batchMs / 1000.0 / Math.max(first, 1e-9)));
        List<Double> times = new ArrayList<>();
        while (true) {
            long b0 = System.nanoTime();
            for (int i = 0; i < perBatch; i++) {
                pass(g.door, g.items);
            }
            times.add((System.nanoTime() - b0) / 1e9);
            int n = times.size();
            boolean stable = false;
            if (n >= 5) {
                double lo = Math.min(times.get(n - 1), Math.min(times.get(n - 2), times.get(n - 3)));
                double hi = Math.max(times.get(n - 1), Math.max(times.get(n - 2), times.get(n - 3)));
                stable = (hi - lo) / lo <= 0.02;
            }
            double spent = (System.nanoTime() - t0) / 1e9;
            if (stable || spent >= cap) {
                return new double[] {n, spent, stable ? 1 : 0, perBatch, times.get(n - 1) / perBatch * 1e9};
            }
        }
    }

    private static void warm(List<Item> items, String[] args, boolean refusals) {
        double batchMs = option(args, "batch_ms", 250), cap = option(args, "warm_cap_s", 60);
        double measureS = option(args, "measure_s", 5);
        int minPasses = (int) option(args, "min_passes", 5), minSamples = (int) option(args, "min_samples", 20000);
        for (Group g : groups(items)) {
            double[] w = warmUp(g, batchMs, cap, refusals);
            int n = g.items.size();
            line(g.door, "items", n);
            line(g.door, "bytes", g.items.stream().mapToLong(Item::bytes).sum());
            line(g.door, "warmup_batches", (long) w[0]);
            line(g.door, "warmup_passes", (long) (w[0] * w[3]) + 1);
            line(g.door, "warmup_s", String.format("%.3f", w[1]));
            line(g.door, "warmup_stable", (long) w[2]);
            int passes = (int) Math.ceil(measureS * 1e9 / w[4]);
            passes = Math.max(passes, minPasses);
            // more, toward minSamples calls, while that keeps the measurement within three times measure_s
            passes = Math.max(passes, Math.min((minSamples + n - 1) / n, (int) Math.floor(3 * measureS * 1e9 / w[4])));
            passes = Math.min(passes, Math.max(5_000_000 / n, minPasses));
            long[] samples = new long[passes * n];
            long[] passTimes = new long[passes];
            int at = 0;
            int answered = 0;
            long t0 = System.nanoTime();
            for (int p = 0; p < passes; p++) {
                long p0 = System.nanoTime();
                for (Item item : g.items) {
                    long c0 = System.nanoTime();
                    if (call(g.door, item)) {
                        answered++;
                    }
                    samples[at++] = System.nanoTime() - c0;
                }
                passTimes[p] = System.nanoTime() - p0;
            }
            double total = (System.nanoTime() - t0) / 1e9;
            Arrays.sort(samples);
            Arrays.sort(passTimes);
            int calls = samples.length;
            line(g.door, "calls", calls);
            line(g.door, "refused", calls - answered);
            line(g.door, "p50_ns", percentile(samples, 0.50));
            line(g.door, "p95_ns", percentile(samples, 0.95));
            line(g.door, "p99_ns", percentile(samples, 0.99));
            line(g.door, "min_ns", samples[0]);
            line(g.door, "max_ns", samples[calls - 1]);
            line(g.door, "mean_ns", String.format("%.1f", Arrays.stream(samples).sum() / (double) calls));
            line(g.door, "pass_ns", percentile(passTimes, 0.50));
            line(g.door, "pass_min_ns", passTimes[0]);
            line(g.door, "timed_calls_per_s", String.format("%.1f", calls / total));
        }
    }

    private static void throughput(List<Item> items, String[] args) throws Exception {
        int threads = (int) option(args, "threads", 1);
        double seconds = option(args, "seconds", 5), lead = option(args, "lead_s", 2);
        double batchMs = option(args, "batch_ms", 250), cap = option(args, "warm_cap_s", 60);
        for (Group g : groups(items)) {
            warmUp(g, batchMs, cap, false);
            // every thread walks the set from its own start; calls are counted between `counting` rising and falling
            AtomicBoolean counting = new AtomicBoolean(), stop = new AtomicBoolean();
            AtomicLong calls = new AtomicLong(), bytes = new AtomicLong();
            java.util.concurrent.atomic.AtomicReference<Throwable> died = new java.util.concurrent.atomic.AtomicReference<>();
            List<Thread> workers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int start = t * g.items.size() / threads;
                Thread worker = new Thread(null, () -> {
                    int at = start;
                    long mine = 0, mineBytes = 0;
                    try {
                        while (!stop.get()) {
                            Item item = g.items.get(at);
                            call(g.door, item);
                            if (counting.get()) {
                                mine++;
                                mineBytes += item.bytes;
                            }
                            at = (at + 1) % g.items.size();
                        }
                    } catch (Throwable e) {
                        // an OutOfMemoryError above all: a worker that died would make the count a lie
                        died.compareAndSet(null, e);
                    }
                    calls.addAndGet(mine);
                    bytes.addAndGet(mineBytes);
                }, "parser-bench-" + t, STACK);
                workers.add(worker);
                worker.start();
            }
            Thread.sleep((long) (lead * 1000));
            long t0 = System.nanoTime();
            counting.set(true);
            Thread.sleep((long) (seconds * 1000));
            counting.set(false);
            double elapsed = (System.nanoTime() - t0) / 1e9;
            stop.set(true);
            for (Thread w : workers) {
                w.join();
            }
            if (died.get() != null) {
                throw new IllegalStateException(g.door + ": a worker died", died.get());
            }
            line(g.door, "calls_per_s_" + threads + "t", String.format("%.1f", calls.get() / elapsed));
            line(g.door, "mb_per_s_" + threads + "t", String.format("%.3f", bytes.get() / 1e6 / elapsed));
            line(g.door, "counted_calls_" + threads + "t", calls.get());
        }
    }

    private static void cold(List<Item> items) {
        Item item = items.get(0);
        long t0 = System.nanoTime();
        boolean answered = call(item.door, item);
        long ns = System.nanoTime() - t0;
        line(item.door, "first_call_ns", ns);
        line(item.door, "first_call_answered", answered ? 1 : 0);
    }

    private static void mem(List<Item> items, String[] args, boolean refusals) {
        com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        double batchMs = option(args, "batch_ms", 250), cap = option(args, "warm_cap_s", 60);
        for (Group g : groups(items)) {
            warmUp(g, batchMs, cap, refusals);
            long b0 = bean.getCurrentThreadAllocatedBytes();
            pass(g.door, g.items);
            long b1 = bean.getCurrentThreadAllocatedBytes();
            line(g.door, "alloc_bytes_per_call", String.format("%.1f", (b1 - b0) / (double) g.items.size()));
            line(g.door, "alloc_bytes_per_input_byte",
                    String.format("%.3f", (b1 - b0) / (double) g.items.stream().mapToLong(Item::bytes).sum()));
        }
    }

    private static void rss(List<Item> items, String[] args) {
        int passes = (int) option(args, "passes", 1);
        for (Group g : groups(items)) {
            for (int p = 0; p < passes; p++) {
                pass(g.door, g.items);
            }
            line(g.door, "rss_passes", passes);
        }
    }

    private static final long STACK = 512L << 20;

    private static String source(Class<?> c) {
        var cs = c.getProtectionDomain().getCodeSource();
        return c.getName() + " " + (cs == null ? "null" : cs.getLocation().getPath().replaceAll(".*/", ""));
    }

    public static void main(String[] args) throws Exception {
        side = args[0];
        String mode = args[1];
        String path = args[2];
        klass = Path.of(path).getFileName().toString().split("\\.")[0];
        boolean refusals = klass.equals("refusal");
        List<Item> items = read(path);
        Throwable[] failed = new Throwable[1];
        Thread work = new Thread(null, () -> {
            try {
                switch (mode) {
                    case "warm" -> warm(items, args, refusals);
                    case "throughput" -> throughput(items, args);
                    case "cold" -> cold(items);
                    case "mem" -> mem(items, args, refusals);
                    case "rss" -> rss(items, args);
                    default -> throw new IllegalArgumentException("no mode " + mode);
                }
            } catch (Throwable t) {
                failed[0] = t;
            }
        }, "parser-bench", STACK);
        work.start();
        work.join();
        if (failed[0] != null) {
            failed[0].printStackTrace();
            System.exit(1);
        }
        if (!mode.equals("cold")) {
            // after the measurement (a cold run's clock must see the classes load): which jar answered, and the JVM
            System.out.println("# codesource " + source(PmcdParser.class));
            System.out.println("# codesource " + source(SpecParser.class));
            System.out.println("# codesource " + source(Lexer.class));
            System.out.println("# jvm " + System.getProperty("java.vm.name") + " " + System.getProperty("java.vm.version")
                    + " args " + ManagementFactory.getRuntimeMXBean().getInputArguments()
                    + " gc " + ManagementFactory.getGarbageCollectorMXBeans().stream().map(b -> b.getName()).toList()
                    + " maxheap " + Runtime.getRuntime().maxMemory());
        }
    }
}
