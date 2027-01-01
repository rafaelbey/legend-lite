// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE ARROW SCORECARD'S TIMING ROWS ({@link ArrowScorecardTest#TIMED}: first byte, run-ahead, speed and concurrency,
 * and JSON's first byte since the serving path's step 5, 2026-12-15), a card of their own that the nightly runs on
 * Linux x86_64 ({@code //core:arrow_scorecard_timing_test}, in {@code //gates:nightly_reports}) and no per-push PR
 * shard does; a PR labelled {@code run-heavy} runs the nightly's extra lanes, and this card with them (the owner's
 * ruling, 2026-12-09, on P0's pull request: "Gate PRs on the measures that repeat; move the timing measures to the
 * nightly", because "first byte measured up to 11% against its 12% gate on Linux, so as a PR gate it would turn
 * unrelated PRs red"). The rows, their pins, tolerances and slack are {@link ArrowScorecardTest}'s; each pinned row is
 * gated on Linux x86_64 alone, and printed, not gated, anywhere else. Speed has no pin since 2026-12-12 ({@link
 * ArrowScorecardTest#PINS}): it is measured and printed here, and gated nowhere, until the nightly's own runs pin it.
 * Nor has concurrency, since the same day: the ratio reads the machine's cores (the serving path's baseline), so it is
 * measured and printed, and that requests overlap at all is asked without a clock on every PR ({@code
 * ServerOverlapTest}). Measured alone ({@code exclusive}): a shard runs more than one test at once.
 *
 * <p>Measured as the one card measured them, after the same warm-up. Until the split, JUnit's default order (by the
 * methods' names' hashes) ran the planted copies first, then the allocation rows and the same answer, all in the same
 * JVM: five in-process runs with a sink that copies each write eight times, six with a counting sink, and one request
 * over HTTP. The timing rows' pins were taken after them, so this card runs those first and keeps nothing of them.
 * JSON's first byte is measured last, after every Arrow row, so the Arrow rows run as they ran before it was added.
 */
@Tag("perf")
final class ArrowScorecardTimingTest {

    private static Path dir;
    private static Path database;
    private static String model;
    private static LegendHttpServer server;

    @BeforeAll
    static void setUp() throws Exception {
        dir = Files.createTempDirectory("arrow-scorecard-timing");
        database = dir.resolve("bench.duckdb");
        ArrowScorecardTest.generate(database, ArrowScorecardTest.ROWS);
        model = ArrowScorecardTest.Bench.model(database);
        server = Served.on(0, java.net.InetAddress.getLoopbackAddress(), LegendHttpServer.Origins.LOOPBACK,
                null, dir.toString());
        server.start();
    }

    @AfterAll
    static void tearDown() throws IOException {
        if (server != null) {
            server.stop();
        }
        if (dir != null) {
            try (var files = Files.walk(dir)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    void scorecard() throws Exception {
        Map<String, Long> card = new LinkedHashMap<>();
        String body = ArrowScorecardTest.Bench.request(model);

        // the warm-up: what ran before the timing rows while the card was one, its numbers kept nowhere -- the planted
        // copies' two warm-up runs and three measured ones; the allocation rows' two and three; the same answer's
        // in-process run and its request over HTTP
        for (int i = 0; i < 5; i++) {
            ArrowScorecardTest.Bench.inProcess(body, dir, new ArrowScorecardTest.Copying(8));
        }
        for (int i = 0; i < 6; i++) {
            ArrowScorecardTest.Bench.inProcess(body, dir, new ArrowScorecardTest.Counting());
        }
        Http.Response warm = Http.post(server.getPort(), "/api/lite/v1/query/run", body, null);
        assertEquals(200, warm.status(), warm.status() + ": " + warm.text());

        // one request's time (the median of five)
        long[] http = new long[5];
        for (int i = 0; i < http.length; i++) {
            http[i] = answered(body).lastByteNanos();
        }

        // the reference: the raw JDBC read of the same rows, a getter per cell (the median of five). The server keeps
        // the file open read-only between requests (the serving path's D27), and the driver refuses a connection in
        // another mode beside it: let it go first, so the reference opens the file as it always has (the round 9
        // audit of PR #276, must-fix 2)
        com.legend.exec.Sessions.releaseKeptFiles();
        long[] raw = new long[5];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = rawRead(database);
        }
        card.put("arrow.speed_x100", ArrowScorecardTest.median(http) * 100 / ArrowScorecardTest.median(raw));

        // four requests at once, against four single requests
        long single = ArrowScorecardTest.median(http);
        long t0 = System.nanoTime();
        List<Thread> clients = new ArrayList<>();
        long[] statuses = new long[4];
        for (int i = 0; i < 4; i++) {
            int k = i;
            clients.add(Thread.ofPlatform().start(() -> {
                try {
                    statuses[k] = Http.post(server.getPort(), "/api/lite/v1/query/run", body, null).status();
                } catch (IOException e) {
                    statuses[k] = -1;
                }
            }));
        }
        for (Thread t : clients) {
            t.join();
        }
        long together = System.nanoTime() - t0;
        for (long s : statuses) {
            assertEquals(200, s, "a concurrent request's status");
        }
        card.put("arrow.concurrent_x100", together * 100 / (4 * single));

        // a slow reader: how much of the request's work the server has done while a client that read 1 MB waits
        long start = ArrowScorecardTest.Bench.allocatedByOthers();
        long[] ahead = {-1};
        Http.post(server.getPort(), "/api/lite/v1/query/run", body, read -> {
            if (ahead[0] < 0 && read >= 1 << 20) {
                // the server writes until the socket's buffers are full, then waits on the client: let it get there
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                ahead[0] = ArrowScorecardTest.Bench.allocatedByOthers() - start;
            }
        });
        long whole = ArrowScorecardTest.Bench.allocatedByOthers() - start;
        card.put("arrow.run_ahead_x100", ahead[0] * 100 / whole);

        // how soon each format's first byte comes
        card.put("arrow.first_byte_to_one_row_x100", firstByteToOneRow("arrow"));
        card.put("json.first_byte_to_one_row_x100", firstByteToOneRow("json"));

        assertEquals(new TreeSet<>(ArrowScorecardTest.TIMED), new TreeSet<>(card.keySet()),
                "the timing card measures every timing row and no other");
        ArrowScorecardTest.report("arrow-scorecard-timing", card);
    }

    /** The first byte of every bench row's answer in {@code format}, over the whole time of one row's, times 100. Each is
     *  the fastest of fifteen, the two asked in turn, so the machine's speed is in both and the rest of the long answer
     *  in neither. Unsorted, so the database can hand over its first rows at once. */
    private static long firstByteToOneRow(String format) throws IOException {
        String every = ArrowScorecardTest.Bench.request(model, format, "");
        String one = ArrowScorecardTest.Bench.request(model, format, "->filter(r|$r.id == 5)");
        long first = Long.MAX_VALUE;
        long whole = Long.MAX_VALUE;
        for (int i = 0; i < 15; i++) {
            first = Math.min(first, answered(every).firstByteNanos());
            whole = Math.min(whole, answered(one).lastByteNanos());
        }
        return first * 100 / whole;
    }

    /** {@code body} asked of {@code query/run} over HTTP, its answer whole. */
    private static Http.Response answered(String body) throws IOException {
        Http.Response r = Http.post(server.getPort(), "/api/lite/v1/query/run", body, null);
        assertTrue(r.status() == 200 && r.complete(), r.status() + ", whole " + r.complete() + ": " + r.text());
        return r;
    }

    /** The raw JDBC read of the bench rows in the query's order, a getter per cell: its time in nanoseconds. */
    private static long rawRead(Path database) throws Exception {
        long t0 = System.nanoTime();
        long n = 0;
        try (Connection c = com.legend.testbackend.TestBackends.platformFile(database);
                Statement s = c.createStatement();
                ResultSet r = s.executeQuery("SELECT ID, NAME, AMOUNT, TS, BUCKET FROM BENCH ORDER BY ID")) {
            while (r.next()) {
                r.getLong(1);
                r.getString(2);
                r.getBigDecimal(3);
                r.getObject(4, java.time.LocalDateTime.class);
                r.getInt(5);
                n++;
            }
        }
        if (n != ArrowScorecardTest.ROWS) {
            throw new IllegalStateException("the raw read drained " + n + " rows of " + ArrowScorecardTest.ROWS);
        }
        return System.nanoTime() - t0;
    }
}
