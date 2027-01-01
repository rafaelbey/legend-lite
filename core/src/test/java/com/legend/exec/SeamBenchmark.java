// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.executionplan.ExecutionPlan;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * THE SEAM MEASUREMENT (docs/PLAN_AND_RESULT_MODEL_2026_10_18.md §8): one generated relation (an integer, a text, a
 * decimal, a date-time, a nullable integer) drained through a counting sink by each way a result can cross the
 * runner's session seam, on each database its test names (SeamBenchmarkDuckDbTest, SeamBenchmarkH2Test; split by
 * database at main's merge, 2026-10-22, when a test naming a database must be named for it). Measured per path: wall time, the heap's peak, the characters that
 * crossed. A manual target, never a gate: {@code bazel test //core:seam_benchmark --test_output=all}; the
 * small-heap variant ({@code //core:seam_benchmark_small_heap}, 256 MB) runs the streaming paths, the product's paths
 * ({@link #product}) and the whole text at the same row count to show which of them drains: the streaming and the
 * product's paths must drain (asserted where the database streams), the whole text is measured, expected not to
 * (the user, 2026-12-10, heavy failures D2).
 *
 * <p>The paths: (1) typed columns read from the driver by the plan's slot (the typed method of the design's §3,
 * prototyped here); (2) the JSON rows wire (the database writes one object per row, Java decodes it by the plan's
 * columns: step 6's seam, retired for typed rows by step 7's typed method); (3) the same statement counted as text only, so the database's formatting and Java's
 * parsing are told apart; (4) a CSV line per row written by the database (§5's per-row rule); (5) the whole CSV
 * text in one value, as the CSV wire builds it today. Arrow is not measured: the build has no Java Arrow dependency,
 * and adding one is a decision of its own.
 *
 * <p>The product's paths ({@link #product}, the payoff measurement, 2026-11-01): the same relation as a plan the
 * plan runner runs, read raw by the driver (1'), into no writer (6), into each writer at the boundary (7 JSON rows, 8
 * CSV, 9 Arrow, 10 PureV1), and written by the database in the product's exact bytes where its test gives the
 * statements (4'', 3''). Switches: {@code -Dseam.crc} prints each output's CRC32 (a change that must not move a byte
 * is measured before and after), {@code -Dseam.sample=N} its first N characters, {@code -Dseam.jfr} dumps a flight
 * recording per path into the test's outputs, {@code -Dseam.rows=N} the DuckDB row count; one database alone by
 * {@code --test_filter=com.legend.exec.SeamBenchmarkDuckDbTest}.
 */
final class SeamBenchmark {

    private SeamBenchmark() {
    }


    static final boolean SMALL_HEAP = "small".equals(System.getProperty("seam.heap", ""));

    /** Path 5's name, in its line. */
    static final String WHOLE_TEXT = "5 csv whole text in one value";

    private static String n(String name, boolean upper) {
        return upper ? name.toUpperCase(java.util.Locale.ROOT) : name;
    }
    private static final List<ExecutionPlan.Column> PLAN_COLUMNS = List.of(
            new ExecutionPlan.Column("id", "Integer", new ExecutionPlan.Multiplicity(1, 1), "BIGINT", null, null),
            new ExecutionPlan.Column("name", "String", new ExecutionPlan.Multiplicity(1, 1), "VARCHAR", null, null),
            new ExecutionPlan.Column("amount", "Decimal", new ExecutionPlan.Multiplicity(1, 1), "DECIMAL(18,2)", null,
                    null),
            new ExecutionPlan.Column("ts", "DateTime", new ExecutionPlan.Multiplicity(1, 1), "TIMESTAMP", null,
                    ExecutionPlan.Precision.INSTANT),
            new ExecutionPlan.Column("bucket", "Integer", new ExecutionPlan.Multiplicity(0, 1), "INTEGER", null, null));

    /** Every path over {@code c}'s view {@code bench} of {@code rows} rows, written in {@code dialect} ({@code upper}:
     *  whether its unquoted names fold up), {@code csvLine} and {@code agg} its CSV line and its text aggregate;
     *  the whole text (path 5) on {@code wholeTextOn}. */
    static void run(String db, Connection c, TextDatabase wholeTextOn, com.legend.sql.dialect.SqlDialect dialect,
            boolean upper, long rows, boolean mustDrain, String csvLine, String agg) throws Exception {
        System.out.println("[seam] " + db + " rows=" + rows + " heap=" + (SMALL_HEAP ? "small" : "default")
                + " maxHeapMB=" + Runtime.getRuntime().maxMemory() / (1024 * 1024));
        // (the JSON rows wire the product wrote, its paths 2 and 3, went with the result boundary program's phase 3,
        // 2026-10-27: the typed columns are the product's path now)
        String plain = "SELECT id, name, amount, ts, bucket FROM bench";
        String csvRows = "SELECT " + csvLine + " AS line FROM bench";
        String csvWhole = "SELECT " + agg + " FROM (SELECT " + csvLine + " AS line FROM bench) AS r";

        if (!SMALL_HEAP) {
            measure(db, "1 typed columns (driver values by slot)", rows, mustDrain, () -> typedColumns(c, plain));
        }
        measure(db, "4 csv line per row by the database", rows, mustDrain, () -> textRows(c, csvRows, false));
        // the whole text is the path the design retires: whether it drains is the measurement, never the test. Where
        // it runs out of memory H2 shuts its database down (org.h2.command.Command: OUT_OF_MEMORY ->
        // shutdownImmediately), so on H2 it runs on a database of its own and every later path keeps its own (heavy
        // failures D2, 2026-12-10, docs/records/heavy-failures-2026-12-10/D2-root-cause.md), in a JVM of its own since
        // its error was seen to come through bare and end the test's run (2026-12-20, section 7 there: Apart)
        // (its database opened and set up before the path's clock starts: only the query is measured)
        wholeTextOn.measure(db, csvWhole, rows);
    }

    /**
     * THE PRODUCT'S PATHS (the payoff measurement, 2026-11-01; GATES "The product path's payoff measured"): the same
     * relation as a plan the product's runner runs ({@link PlanRunner#stream}: the typed seam, batches) into no
     * writer, then into each of the boundary's writers (JSON rows, CSV, PureV1, Arrow) onto a counting sink; the
     * database writing the product's exact bytes where its test gives the statements; and, as the same-machine
     * baseline for the wire the redesign retired, one JSON object per row written by the database and decoded by the
     * plan's columns.
     */
    static void product(String db, Connection c, com.legend.model.ConnectionDefinition.DatabaseType type, long rows,
            boolean mustDrain, String jsonLine, List<ExactText> exact) throws Exception {
        // the amount cast to the plan's declared DECIMAL(18,2) (the view's division answers a DOUBLE on DuckDB, a wider
        // decimal on H2: a real plan states the column the statement answers); the target's session statements the
        // dialect's own, as the planner writes them (H2's lazy execution, D2)
        String plain = "SELECT id, name, CAST(amount AS DECIMAL(18,2)) AS amount, ts, bucket FROM bench";
        // the honest floor: the same statement the product's plan sends, read raw by the same getters' kinds
        measure(db, "1' raw typed read of the product's own statement", rows, mustDrain, () -> typedColumns(c, plain));
        measure(db, "6 product runner, typed batches, no writer (again, beside 1')", rows, mustDrain,
                () -> productDrain(c, ExecutionPlan.reading(List.of(), new ExecutionPlan.TdsResult(
                        ExecutionPlan.TdsResult.Shape.RELATION, PLAN_COLUMNS, new ExecutionPlan.Sql(plain, List.of(),
                                new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(com.legend.planner.ConnectionPlans.type(type), null),
                                        com.legend.database.Databases.dialect(type).sessionSetup(), List.of(), null,
                                        com.legend.testbackend.TestBackends.settings(type), null),
                                null))), null, null));
        ExecutionPlan.Target target = new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(com.legend.planner.ConnectionPlans.type(type), null),
                com.legend.database.Databases.dialect(type).sessionSetup(),
                List.of(), null, com.legend.testbackend.TestBackends.settings(type), null);
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new ExecutionPlan.TdsResult(
                ExecutionPlan.TdsResult.Shape.RELATION, PLAN_COLUMNS, new ExecutionPlan.Sql(plain, List.of(), target,
                        null)));
        measure(db, "6 product runner, typed batches, no writer", rows, mustDrain,
                () -> productDrain(c, plan, null, null));
        measure(db, "7 product runner + JsonRowsWriter", rows, mustDrain, () -> {
            CountingWriter w = new CountingWriter();
            return productDrain(c, plan, new com.legend.result.JsonRowsWriter(w,
                    ExecutionPlan.TdsResult.Shape.RELATION), w::count);
        });
        measure(db, "8 product runner + CsvWriter", rows, mustDrain, () -> {
            CountingWriter w = new CountingWriter();
            return productDrain(c, plan, new com.legend.result.CsvWriter(w, ExecutionPlan.TdsResult.Shape.RELATION),
                    w::count);
        });
        measure(db, "10 product runner + PureV1Writer (the server's engine-format answer)", rows, mustDrain, () -> {
            CountingWriter w = new CountingWriter();
            return productDrain(c, plan, com.legend.edge.PureV1Writer.relation(w, columns ->
                    new com.legend.edge.PureV1Writer.Envelope("{\"_type\":\"tdsBuilder\"}", "SELECT",
                            columns.stream().map(ExecutionPlan.Column::name).toList()), java.util.UUID.randomUUID()), w::count);
        });
        measure(db, "9 product runner + ArrowWriter (bytes)", rows, mustDrain, () -> {
            CountingStream o = new CountingStream();
            return productDrain(c, plan, new com.legend.result.ArrowWriter(o, Map.of()), o::count);
        });
        if (!SMALL_HEAP && mustDrain) {
            // THE DATABASE WRITING THE PRODUCT'S OWN BYTES (2026-11-01): each row's CSV line and JSON object spelled
            // in SQL exactly as CsvWriter and JsonRowsWriter spell them (the checksums prove it; the statements the
            // database's own test's), sent to the same kind of output as the writers
            for (ExactText e : exact) {
                measure(db, e.label(), rows, false, () -> {
                    CountingWriter w = new CountingWriter();
                    return databaseText(c, e.sql(), w, e.head(), e.between(), e.after(), e.tail());
                });
            }
        }
        if (!SMALL_HEAP && mustDrain) {
            // the database's own JSON text, passed through untouched (what a database-written JSON answer costs)
            measure(db, "3' json object per row by the database, text passed through", rows, false,
                    () -> textRows(c, "SELECT " + jsonLine + " AS line FROM bench", false));
        }
        if (!SMALL_HEAP && mustDrain) {
            // after the product's paths: on H2 as our sessions open it the retired wire's shape runs out of memory and
            // closes the database (measured 2026-11-01), so it runs only where a session streams
            measure(db, "2' json object per row by the database, decoded (the retired wire's shape)", rows, false,
                    () -> textRows(c, "SELECT " + jsonLine + " AS line FROM bench", true));
        }
    }

    /** A statement whose one column is each row's text in the product's exact spelling, written by the database, and
     *  the text around the rows the product's writer writes ({@code head}, {@code between} rows, {@code after} each
     *  row, {@code tail}). */
    record ExactText(String label, String sql, String head, String between, String after, String tail) {
    }

    /** The small-fetch sizes ({@code -Dseam.small.sizes}, comma-separated; 10 to 1,000 rows by default). */
    static int[] smallSizes() {
        return java.util.Arrays.stream(System.getProperty("seam.small.sizes", "10,20,50,100,200,1000").split(","))
                .mapToInt(t -> Integer.parseInt(t.trim())).toArray();
    }

    /**
     * SMALL FETCHES (the user, 2026-11-01: "make sure we didn't over tune on large datasets only -- like datacube other
     * smaller fetches also"): the product's statement over the first n rows of the relation, for each n of
     * {@link #smallSizes}, through each path -- the raw JDBC read of the same statement (the floor), the plan runner
     * with no writer, and each writer at the boundary. Per path and size: its first call (the first size's is cold for
     * its writer), then fetches until {@code -Dseam.small.warmMs} (1,000) has passed, then each fetch timed alone until
     * {@code -Dseam.small.measureMs} (2,000) has passed (200 at least); the median and the 90th percentile printed in
     * microseconds. Every fetch is one {@link PlanRunner#stream} on a session borrowed for it, as a product request
     * runs. With {@code -Dseam.crc} each path's output at each size is checksummed once, outside the timing.
     */
    static void smallFetches(String db, Connection c, com.legend.model.ConnectionDefinition.DatabaseType type)
            throws Exception {
        long warmNs = Long.getLong("seam.small.warmMs", 1000L) * 1_000_000L;
        long measureNs = Long.getLong("seam.small.measureMs", 2000L) * 1_000_000L;
        ExecutionPlan.Target target = new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(com.legend.planner.ConnectionPlans.type(type), null),
                com.legend.database.Databases.dialect(type).sessionSetup(),
                List.of(), null, com.legend.testbackend.TestBackends.settings(type), null);
        for (int n : smallSizes()) {
            String sql = "SELECT id, name, CAST(amount AS DECIMAL(18,2)) AS amount, ts, bucket FROM bench WHERE id < "
                    + n;
            ExecutionPlan plan = ExecutionPlan.reading(List.of(), new ExecutionPlan.TdsResult(
                    ExecutionPlan.TdsResult.Shape.RELATION, PLAN_COLUMNS, new ExecutionPlan.Sql(sql, List.of(), target,
                            null)));
            java.util.Map<String, java.util.function.Function<Boolean, Path>> paths = new java.util.LinkedHashMap<>();
            paths.put("1' raw JDBC read", crc -> () -> typedColumns(c, sql));
            paths.put("6 plan runner, no writer", crc -> () -> productDrain(c, plan, null, null));
            // the same, every fetch on ONE session (its session statements sent once, not per fetch): what a
            // request's own session costs is the difference from path 6
            PlanSessions.Source held = PlanSessions.of(Sessions.borrowed(c));
            paths.put("6s  same, one session held", crc -> () -> productDrain(held, plan, null, null));
            paths.put("7 + JsonRowsWriter", crc -> () -> {
                CountingWriter w = new CountingWriter();
                return productDrain(c, plan, new com.legend.result.JsonRowsWriter(w,
                        ExecutionPlan.TdsResult.Shape.RELATION), crc ? w::count : null);
            });
            paths.put("8 + CsvWriter", crc -> () -> {
                CountingWriter w = new CountingWriter();
                return productDrain(c, plan, new com.legend.result.CsvWriter(w,
                        ExecutionPlan.TdsResult.Shape.RELATION), crc ? w::count : null);
            });
            paths.put("10 + PureV1Writer", crc -> () -> {
                CountingWriter w = new CountingWriter();
                return productDrain(c, plan, com.legend.edge.PureV1Writer.relation(w, columns ->
                        new com.legend.edge.PureV1Writer.Envelope("{\"_type\":\"tdsBuilder\"}", "SELECT",
                                columns.stream().map(ExecutionPlan.Column::name).toList()), java.util.UUID.randomUUID()), crc ? w::count : null);
            });
            paths.put("9 + ArrowWriter", crc -> () -> {
                CountingStream o = new CountingStream();
                return productDrain(c, plan, new com.legend.result.ArrowWriter(o, Map.of()), crc ? o::count : null);
            });
            for (java.util.Map.Entry<String, java.util.function.Function<Boolean, Path>> e : paths.entrySet()) {
                small(db, n, e.getKey(), e.getValue().apply(false), warmNs, measureNs);
                if (CRC && !e.getKey().startsWith("1'") && !e.getKey().startsWith("6")) {
                    System.out.print("[seam-small] " + db + " | n=" + n + " | " + e.getKey() + " | ");
                    System.out.flush();
                    e.getValue().apply(true).drain();
                }
            }
        }
    }

    private static void small(String db, int n, String name, Path path, long warmNs, long measureNs) throws Exception {
        long t0 = System.nanoTime();
        Drained first = path.drain();
        long firstNs = System.nanoTime() - t0;
        if (first.rows() != n) {
            throw new IllegalStateException(name + " drained " + first.rows() + " rows of " + n);
        }
        long warmEnd = System.nanoTime() + warmNs;
        while (System.nanoTime() < warmEnd) {
            path.drain();
        }
        long[] times = new long[1 << 17];
        int k = 0;
        long end = System.nanoTime() + measureNs;
        while ((System.nanoTime() < end || k < 200) && k < times.length) {
            long s0 = System.nanoTime();
            path.drain();
            times[k++] = System.nanoTime() - s0;
        }
        long[] t = java.util.Arrays.copyOf(times, k);
        java.util.Arrays.sort(t);
        System.out.printf(java.util.Locale.ROOT,
                "[seam-small] %s | n=%d | %-26s | first=%7.1fus | median=%7.1fus | p90=%7.1fus | fetches=%d%n", db, n,
                name, firstNs / 1e3, t[k / 2] / 1e3, t[(int) (k * 0.9)] / 1e3, k);
    }

    /** Each row's text the database wrote, onto {@code w}: {@code head}, the rows with {@code between} before every
     *  row but the first and {@code after} each, then {@code tail}. */
    private static Drained databaseText(Connection c, String sql, CountingWriter w, String head, String between,
            String after, String tail) throws Exception {
        long[] n = {0};
        java.io.Writer out = new java.io.BufferedWriter(w, 1 << 16);
        out.write(head);
        // the seam's acts are a run's (THE WALL's rule 3, 2026-11-06)
        try (var run = com.legend.base.RunScope.enter()) {
        new JdbcStatements(c, new SessionState()).query(com.legend.testbackend.Unplanned.sql(sql), List.of(), List.of(), row -> {
            try {
                if (n[0] > 0) {
                    out.write(between);
                }
                out.write(row == null ? "" : row);
                out.write(after);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            n[0]++;
        });
        }
        out.write(tail);
        out.flush();
        return new Drained(n[0], w.count());
    }

    /** {@code plan} run by the product's runner on {@code c}, its rows into {@code writer} (none: counted only). */
    private static Drained productDrain(Connection c, ExecutionPlan plan,
            com.legend.result.@com.legend.base.Nullable ResultSink writer,
            java.util.function.@com.legend.base.Nullable LongSupplier written) throws Exception {
        return productDrain(PlanSessions.of(Sessions.borrowed(c)), plan, writer, written);
    }

    private static Drained productDrain(PlanSessions.Source sessions, ExecutionPlan plan,
            com.legend.result.@com.legend.base.Nullable ResultSink writer,
            java.util.function.@com.legend.base.Nullable LongSupplier written) throws Exception {
        long[] n = {0};
        com.legend.result.ResultSink counting = new com.legend.result.ResultSink() {
            @Override
            public void columns(List<ExecutionPlan.Column> columns,
                    List<com.legend.result.Batch.Unit> units) throws java.io.IOException {
                if (writer != null) {
                    writer.columns(columns, units);
                }
            }

            @Override
            public void batch(com.legend.result.Batch batch) throws java.io.IOException {
                n[0] += batch.size();
                if (writer != null) {
                    writer.batch(batch);
                }
            }

            @Override
            public void end() throws java.io.IOException {
                if (writer != null) {
                    writer.end();
                }
            }
        };
        PlanRunner.stream(plan, Map.of(), sessions, counting, java.util.UUID.randomUUID());
        return new Drained(n[0], written == null ? 0 : written.getAsLong());
    }

    static final boolean CRC = System.getProperty("seam.crc") != null;
    static final int SAMPLE = Integer.getInteger("seam.sample", 0);

    private static final class CountingWriter extends java.io.Writer {
        private long n;
        final java.util.zip.CRC32 crc = new java.util.zip.CRC32();

        long count() {
            if (CRC) {
                System.out.println("[seam-crc] chars=" + n + " crc=" + Long.toHexString(crc.getValue()));
            }
            if (SAMPLE > 0) {
                System.out.println("[seam-sample]\n" + sample + "\n[/seam-sample]");
            }
            return n;
        }

        final StringBuilder sample = new StringBuilder();

        private void sum(char ch) {
            if (SAMPLE > 0 && sample.length() < SAMPLE) {
                sample.append(ch);
            }
            crc.update(ch & 0xff);
            crc.update(ch >>> 8);
        }

        @Override
        public void write(char[] cbuf, int off, int len) {
            n += len;
            if (CRC) {
                for (int i = 0; i < len; i++) {
                    sum(cbuf[off + i]);
                }
            }
        }

        @Override
        public void write(int ch) {
            n++;
            if (CRC) {
                sum((char) ch);
            }
        }

        @Override
        public void write(String str, int off, int len) {
            n += len;
            if (CRC) {
                for (int i = 0; i < len; i++) {
                    sum(str.charAt(off + i));
                }
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    private static final class CountingStream extends java.io.OutputStream {
        private long n;
        final java.util.zip.CRC32 crc = new java.util.zip.CRC32();

        long count() {
            if (CRC) {
                System.out.println("[seam-crc] bytes=" + n + " crc=" + Long.toHexString(crc.getValue()));
            }
            return n;
        }

        @Override
        public void write(int b) {
            n++;
            if (CRC) {
                crc.update(b);
            }
        }

        @Override
        public void write(byte[] b, int off, int len) {
            n += len;
            if (CRC) {
                crc.update(b, off, len);
            }
        }
    }

    static void exec(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    /** Where the whole text (path 5) runs: the measured connection itself, or a database of its own opened for that
     *  path alone, before its clock starts, in a JVM of its own (heavy failures D2, 2026-12-10: H2 shuts its database
     *  down when the path runs out of memory, as it is designed to under the small heap; and 2026-12-20, {@link
     *  Apart}: where that error comes through bare, the JVM the path ran in cannot go on). */
    interface TextDatabase {
        /** Path 5, {@code sql} over {@code rows} rows, measured and its line printed. */
        void measure(String db, String sql, long rows) throws Exception;

        /** The measured connection {@code c} itself, in the test's JVM. */
        static TextDatabase same(Connection c) {
            return (db, sql, rows) -> SeamBenchmark.measure(db, WHOLE_TEXT, rows, false, () -> wholeText(c, sql, rows));
        }

        /** A database of its own, opened from {@code url} and set up by the statements {@code setUp}, in a JVM of its
         *  own ({@link Apart}). */
        static TextDatabase apart(String url, List<String> setUp) {
            return (db, sql, rows) -> Apart.measure(db, sql, rows, url, setUp);
        }
    }

    /**
     * PATH 5 IN A JVM OF ITS OWN (2026-12-20, docs/records/heavy-failures-2026-12-10/D2-root-cause.md, section 7). On
     * H2 the path's OutOfMemoryError was seen to come through bare and leave the JVM it ran in unable to go on: a
     * second OutOfMemoryError outside every catch, on which JUnit ends the whole run (the launcher's exit 4), or a
     * closing that meets a database H2 has shut down. Letting the database go at once in that JVM was tried and failed
     * in CI, its closing itself running out. So the path runs in a JVM of its own, which no error of it outlives:
     * started from the test JVM's own Java, class path, maximum heap and settings ({@link #PROPERTIES}), it opens and
     * sets up its database, measures the path as the test's JVM would ({@link SeamBenchmark#measure}), prints its
     * line, and ends at once, closing nothing. The test's JVM prints that line as path 5's.
     *
     * <p>An OutOfMemoryError that ends the child's measuring before its line is out (one anywhere in
     * {@link SeamBenchmark#measure} but the path's own, which it catches and prints) ends the child with
     * {@link #RAN_OUT}, and the test's JVM records it as path 5's outcome, {@code OutOfMemoryError}, as the harness
     * records the path's own; the numbers it could not print are {@code -}.
     * Anything else fails the test: a child that does not start, outlasts {@link #BOUND}, ends any other way (an
     * uncaught error is 1, its stack on the test's log), or prints anything but its one line.
     */
    static final class Apart {

        private Apart() {
        }

        /** How a child ends whose measuring an OutOfMemoryError ended before its line was out: a code no JVM gives of
         *  itself (an uncaught error is 1, the JVM's own exit on running out 3, a signal 128 and up). */
        static final int RAN_OUT = 99;

        /** Far above the path's time (25 s under the small heap, 2026-12-18), far below the target's. */
        static final java.time.Duration BOUND = java.time.Duration.ofMinutes(10);

        /** The test JVM's settings the child is started with, each where the test's JVM has it: the clock, the locale
         *  and the encoding (tools/junit/defs.bzl), the test's own temporary folder (tools/junit/JUnitMain), and two of
         *  the benchmark's switches: {@code seam.jfr}, which the measuring reads, and {@code seam.heap}, which only the
         *  test's JVM uses (passed, it changes nothing). */
        static final List<String> PROPERTIES = List.of("user.timezone", "user.language", "user.country",
                "file.encoding", "java.io.tmpdir", "seam.heap", "seam.jfr");

        /** The test's half: the child started, waited for, and its line printed as path 5's. */
        static void measure(String db, String sql, long rows, String url, List<String> setUp) throws Exception {
            List<String> command = new ArrayList<>();
            command.add(java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java").toString());
            command.add(maxHeap());
            for (String property : PROPERTIES) {
                String value = System.getProperty(property);
                if (value != null) {
                    command.add("-D" + property + "=" + value);
                }
            }
            // its output its line alone, in the encoding read here: the JVM's own warnings go to its error stream
            command.addAll(List.of("-Dstdout.encoding=UTF-8", "-Xlog:disable", "-Xlog:all=warning:stderr"));
            command.addAll(List.of("-cp", System.getProperty("java.class.path"), Apart.class.getName(), db,
                    Long.toString(rows), sql, url));
            command.addAll(setUp);
            java.nio.file.Path out = Files.createTempFile("seam-path5-", ".out");
            try {
                Process child;
                try {
                    // what it says on its error stream reaches the test's log as it says it
                    child = new ProcessBuilder(command).redirectOutput(out.toFile())
                            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
                } catch (java.io.IOException e) {
                    throw new AssertionError("path 5's JVM (" + db + ") did not start", e);
                }
                if (!child.waitFor(BOUND)) {
                    child.destroyForcibly().waitFor(BOUND);
                    throw new AssertionError("path 5's JVM (" + db + ") did not end within " + BOUND.toMinutes()
                            + " minutes and was stopped; it printed: " + said(out));
                }
                print(db, child.exitValue(), said(out));
            } finally {
                Files.deleteIfExists(out);
            }
        }

        /** Path 5's line, from what its JVM printed ({@code said}) and how it ended ({@code exit}). */
        private static void print(String db, int exit, String said) {
            Pattern line = Pattern.compile(Pattern.quote("[seam] " + db + " | " + WHOLE_TEXT + " | ")
                    + ".+ \\| wall=\\d+ms \\| peakHeap=\\d+MB \\| chars=(?:\\d+|-)\\R");
            if (exit == 0 && line.matcher(said).matches()) {
                System.out.print(said);
            } else if (exit == RAN_OUT && !Pattern.compile("\\R").matcher(said).find()) {
                // no line finished (one cut short at most): its measuring ran out before its line was out
                System.out.println("[seam] " + db + " | " + WHOLE_TEXT + " | OutOfMemoryError | wall=- | peakHeap=-"
                        + " | chars=- (its JVM ran out of memory before it printed this line)");
            } else {
                throw new AssertionError("path 5's JVM (" + db + ") ended with exit " + exit + " and "
                        + (said.isEmpty() ? "printed nothing" : "printed: " + said) + " -- neither its one line and"
                        + " exit 0, nor exit " + RAN_OUT + " (out of memory) before any line; its error stream is in"
                        + " the test's log");
            }
        }

        /** What a child printed, as it printed it (UTF-8; a byte that is no character shown as one that says so). */
        private static String said(java.nio.file.Path out) throws java.io.IOException {
            return new String(Files.readAllBytes(out), StandardCharsets.UTF_8);
        }

        /** The test JVM's own maximum heap, as it was started: the child takes the same (the small heap's, or the
         *  other run's). None is a failure: no heap is assumed. */
        private static String maxHeap() {
            String heap = null;
            for (String argument : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
                if (argument.startsWith("-Xmx") || argument.startsWith("-XX:MaxHeapSize=")) {
                    heap = argument;   // the last one, as the JVM reads them
                }
            }
            if (heap == null) {
                throw new AssertionError("path 5's JVM takes the test JVM's maximum heap, and the test's JVM was"
                        + " started with none (-Xmx)");
            }
            return heap;
        }

        /**
         * The child's half. Its arguments: the run's name, the rows, path 5's statement, its database's URL, and the
         * statements that set the database up. The database is opened and set up before the path's clock starts, as
         * in the test's JVM, and never closed: once the line is out the JVM ends at once (a database the path ran out
         * of memory on was seen to fail its closing, 2026-12-18). An error of the setting up, or any but an
         * OutOfMemoryError of the measuring, ends the JVM as an uncaught error does.
         */
        public static void main(String[] args) throws Exception {
            if (args.length < 4) {
                throw new IllegalArgumentException("path 5's JVM takes the run's name, the rows, the statement, the URL"
                        + " and the setting up: " + List.of(args));
            }
            String db = args[0];
            long rows = Long.parseLong(args[1]);
            String sql = args[2];
            Connection own = DriverManager.getConnection(args[3]);
            for (String statement : List.of(args).subList(4, args.length)) {
                exec(own, statement);
            }
            try {
                SeamBenchmark.measure(db, WHOLE_TEXT, rows, false, () -> wholeText(own, sql, rows));
                System.out.flush();
            } catch (OutOfMemoryError ranOut) {
                // nothing that allocates: the heap may still be full
                Runtime.getRuntime().halt(RAN_OUT);
            }
            Runtime.getRuntime().halt(0);
        }
    }

    /** A path's result: the rows it drained and the characters that crossed the seam. */
    private record Drained(long rows, long chars) {
    }

    private interface Path {
        Drained drain() throws Exception;
    }

    private static void measure(String db, String name, long expected, boolean mustDrain, Path path)
            throws Exception {
        System.gc();
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                pool.resetPeakUsage();
            }
        }
        // the profile (2026-11-01): one flight recording per path, dumped where the test's outputs go
        jdk.jfr.Recording recording = null;
        if (System.getProperty("seam.jfr") != null) {
            recording = new jdk.jfr.Recording(jdk.jfr.Configuration.getConfiguration("profile"));
            recording.start();
        }
        long t0 = System.nanoTime();
        String outcome;
        Drained d = null;
        try {
            d = path.drain();
            outcome = d.rows() == expected ? "drained" : "ROWS MISMATCH " + d.rows();
        } catch (OutOfMemoryError e) {
            outcome = "OutOfMemoryError";
        } catch (Exception e) {
            outcome = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).lines().findFirst().orElse("");
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        if (recording != null) {
            recording.stop();
            String file = (db + "-" + name).replaceAll("[^A-Za-z0-9]+", "_") + ".jfr";
            String outputs = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR");
            recording.dump(java.nio.file.Path.of(outputs == null ? "." : outputs, file));
            recording.close();
        }
        long peak = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                peak += pool.getPeakUsage().getUsed();
            }
        }
        System.out.println("[seam] " + db + " | " + name + " | " + outcome + " | wall=" + ms + "ms | peakHeap="
                + peak / (1024 * 1024) + "MB | chars=" + (d == null ? "-" : d.chars()));
        if (mustDrain) {
            assertEquals("drained", outcome, db + " " + name);
        }
    }

    /** Path 1: the driver's values read by the plan's slot, one carrier conversion each, nothing kept. */
    private static Drained typedColumns(Connection c, String sql) throws Exception {
        long n = 0;
        long sink = 0;
        try (PreparedStatement st = c.prepareStatement(sql); ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                long id = rs.getLong(1);
                String name = rs.getString(2);
                java.math.BigDecimal amount = rs.getBigDecimal(3);
                java.time.LocalDateTime at = rs.getObject(4, java.time.LocalDateTime.class);
                Object bucket = rs.getObject(5);
                sink ^= id ^ name.length() ^ amount.scale() ^ at.getSecond() ^ (bucket == null ? 0 : 1);
                n++;
            }
        }
        if (sink == Long.MIN_VALUE) {
            throw new IllegalStateException("sink");
        }
        return new Drained(n, 0);
    }

    /** Paths 2 to 4: each row's one text from the seam, decoded by the plan's columns or counted. */
    private static Drained textRows(Connection c, String sql, boolean decode) throws Exception {
        long[] n = {0};
        long[] chars = {0};
        StringBuilder sample = new StringBuilder();
        // the seam's acts are a run's (THE WALL's rule 3, 2026-11-06)
        try (var run = com.legend.base.RunScope.enter()) {
        new JdbcStatements(c, new SessionState()).query(com.legend.testbackend.Unplanned.sql(sql), List.of(), List.of(), row -> {
            if (SAMPLE > 0 && sample.length() < SAMPLE && row != null) {
                sample.append(row).append('\n');
            }
            n[0]++;
            chars[0] += row == null ? 0 : row.length();
            if (decode) {
                List<Object> cells = com.legend.result.RowDecode.cells(row, PLAN_COLUMNS);
                if (cells.size() != PLAN_COLUMNS.size()) {
                    throw new IllegalStateException("decode");
                }
            }
        });
        }
        if (SAMPLE > 0) {
            System.out.println("[seam-sample]\n" + sample + "[/seam-sample]");
        }
        return new Drained(n[0], chars[0]);
    }

    /** Path 5: the whole text as one value; its lines are the rows. */
    private static Drained wholeText(Connection c, String sql, long rows) throws Exception {
        try (PreparedStatement st = c.prepareStatement(sql); ResultSet rs = st.executeQuery()) {
            if (!rs.next()) {
                throw new IllegalStateException("no text");
            }
            String text = rs.getString(1);
            if (text == null) {
                // DuckDB's driver hands back no value where the text does not fit (measured: 615 MB under 256 MB)
                throw new IllegalStateException("the driver returned no value for the whole text");
            }
            long lines = text.isEmpty() ? 0 : text.chars().filter(ch -> ch == '\n').count() + 1;
            return new Drained(lines, text.length());
        }
    }
}
