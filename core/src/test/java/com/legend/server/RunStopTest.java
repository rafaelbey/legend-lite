// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.server.jetty.JettyTransport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A RUN IS STOPPED BY ITS DEADLINE, BY ITS CLIENT LEAVING AND BY THE SERVER'S STOP (the serving path's step 3,
 * docs/designs/2026-12-11-serving-path.md; D6, D8, D9 and D21 of its plan, docs/records/serving-path-2026-12-11/PLAN.md,
 * each ruled 2026-12-13): a real server, lite's own routes on Jetty, running a query that keeps DuckDB busy for far
 * longer than any bound here (ten million rows' names each compared with every other: a hundred million million
 * comparisons), or an
 * answer far larger than a connection holds, and each way a run is stopped ends it, its statement cancelled in the
 * database or its write failed, well inside the bound.
 *
 * <p>No timing decides a verdict but the bounds: the design's second, with slack ({@link #FREED}), from what stopped
 * the run to its end, and the next query on the same database answered within it; a run that was not stopped would
 * run past them. The server's count of
 * the runs inside ({@link JettyTransport#runsInside}) drops only once the route has returned, and the route returns
 * only once its statement has ended, so a count back at zero is a statement ended.
 */
final class RunStopTest {

    /** Far below the slow query's own time, far above the time a stopped run takes to end: how long a check waits. */
    private static final Duration BOUND = Duration.ofSeconds(30);

    /** The design's proof, "its database free within a second" of what stopped the run, with two seconds of slack
     *  for a loaded CI machine (the audit of PR #274, should-fix d: the bound here was 30 s alone). Measured here: 0.05
     *  to 0.6 s. */
    private static final Duration FREED = Duration.ofSeconds(3);

    private static Path dir;
    private static String model;
    /** The same model, its connection declaring a query timeout of 1 s. */
    private static String timedModel;

    @BeforeAll
    static void setUp() throws Exception {
        dir = Files.createTempDirectory("run-stop");
        Path database = dir.resolve("slow.duckdb");
        try (com.legend.exec.Sessions.Session c = com.legend.testbackend.TestBackends.platformFileSession(database);
                com.legend.testbackend.Fixture s = com.legend.testbackend.Fixture.on(c)) {
            // one generated table, which no model's data can say (the fixtures' census, FixtureWriteCensusTest)
            s.execute("CREATE TABLE T AS SELECT CAST(i AS BIGINT) AS ID, 'a' || CAST(i AS VARCHAR) AS NAME"
                    + " FROM range(" + ROWS + ") t(i)");
        }
        model = """
                ###Relational
                Database slow::DB ( Table T ( ID BIGINT PRIMARY KEY, NAME VARCHAR(16) NOT NULL ) )
                ###Connection
                RelationalDatabaseConnection slow::Conn { store: slow::DB; type: DuckDB; specification: DuckDB { path: '%s'; }; auth: Test; }
                ###Runtime
                Runtime slow::RT { mappings: []; connections: [ slow::DB: [ db: slow::Conn ] ]; }
                """.formatted(database.toString().replace("\\", "/"));
        timedModel = model.replace("auth: Test; }", "auth: Test; queryTimeOutInSeconds: 1; }");
    }

    @AfterAll
    static void tearDown() throws IOException {
        if (dir != null) {
            try (var files = Files.walk(dir)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** The table's rows: its ids alone are 80 MB of Arrow at least, far more than a connection's buffers hold. */
    private static final long ROWS = 10_000_000;

    /** {@code query/run}'s request for {@code query} in {@code format}. */
    private static String run(String query, String format) {
        return run(model, query, format);
    }

    /** {@code query/run}'s request for {@code query} in {@code format}, on {@code model}. */
    private static String run(String model, String query, String format) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson(query, false)));
        request.put("runtime", "slow::RT");
        request.put("format", format);
        return Json.toCompact(request);
    }

    /** Every pair of names compared, ten million by ten million, before the first row: the answer begins once the run
     *  ends, hours from now. */
    private static final String SLOW = "|#>{slow::DB.T}#->join(#>{slow::DB.T}#->select(~NAME)->rename(~NAME, ~NAME2),"
            + " meta::pure::functions::relation::JoinKind.INNER, {a, b | $a.NAME->contains($b.NAME2 + 'x')})";

    /** Ten million ids, read at once: an answer that is written for as long as its client reads. */
    private static final String LARGE = "|#>{slow::DB.T}#->select(~ID)";

    /** One row, at once. */
    private static final String QUICK = "|#>{slow::DB.T}#->limit(1)";

    /** A server of lite's own routes, its runs' deadline {@code deadline}, its stop's wait {@code stopWait}. */
    private static Served.Carried served(Duration deadline, Duration stopWait) throws IOException {
        Served.Carried carried = Served.on(LegendHttpServer.LITE, dir.toString(), Transport.Listen.DEFAULT_STALL,
                new Transport.Limits(4, 4, 64L << 20, stopWait, deadline));
        carried.server().start();
        return carried;
    }

    @Test
    @DisplayName("a run past its deadline before its answer began is a 504, its statement cancelled")
    void theDeadlineStopsARunBeforeItsAnswer() throws Exception {
        Served.Carried carried = served(Duration.ofSeconds(1), Duration.ofSeconds(5));
        try (HttpClient client = HttpClient.newHttpClient()) {
            long started = System.nanoTime();
            HttpResponse<String> answer = client.send(post(carried, run(SLOW, "json")),
                    HttpResponse.BodyHandlers.ofString());
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            assertEquals(504, answer.statusCode(), answer.body());
            assertEquals("deadline", ((Json.Obj) Json.parse(answer.body())).getString("kind"), answer.body());
            assertTrue(answer.body().contains("it ran past its deadline"), answer.body());
            assertTrue(took.compareTo(Duration.ofSeconds(1).plus(FREED)) < 0,
                    "the deadline of 1 s ended the run after " + took);
            assertTrue(until(() -> carried.transport().runsInside() == 0), "a run was left inside");
            assertAnswersPromptly(client, carried);
        } finally {
            carried.server().stop();
        }
    }

    @Test
    @DisplayName("a connection's query timeout before the server's deadline stops the run there, a 504, its statement"
            + " cancelled")
    void aConnectionsQueryTimeoutStopsTheRunFirst() throws Exception {
        // the serving path's follow-up, ruled 2026-12-13: "1 - B yes" (register row
        // connection-query-timeout-bounds-the-run): the server's deadline is ten minutes, the connection's 1 s
        assertTrue(timedModel.contains("queryTimeOutInSeconds: 1;"), timedModel);
        Served.Carried carried = served(Duration.ofMinutes(10), Duration.ofSeconds(5));
        try (HttpClient client = HttpClient.newHttpClient()) {
            long started = System.nanoTime();
            HttpResponse<String> answer = client.send(post(carried, run(timedModel, SLOW, "json")),
                    HttpResponse.BodyHandlers.ofString());
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            assertEquals(504, answer.statusCode(), answer.body());
            assertEquals("deadline", ((Json.Obj) Json.parse(answer.body())).getString("kind"), answer.body());
            assertTrue(took.compareTo(Duration.ofSeconds(1).plus(FREED)) < 0,
                    "the connection's timeout of 1 s ended the run after " + took);
            assertTrue(until(() -> carried.transport().runsInside() == 0), "a run was left inside");
            // a quick query on the same connection is answered within its timeout
            HttpResponse<String> quick = client.send(post(carried, run(timedModel, QUICK, "json")),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, quick.statusCode(), quick.body());
        } finally {
            carried.server().stop();
        }
    }

    @Test
    @DisplayName("a run waiting for its database file behind a waiting write is stopped by its deadline, a 504")
    void aRunWaitingForItsFileIsStoppedByItsDeadline() throws Exception {
        // the serving path's D27, the round 9 audit of PR #276, must-fix 1: the answer's session is opened before the
        // plan's run enters, and its wait for the kept file reads the request's control all the same
        var ctx = com.legend.Compiler.compileModel(model);
        Served.Carried carried = served(Duration.ofSeconds(1), Duration.ofSeconds(5));
        java.util.concurrent.CompletableFuture<Throwable> write;
        try (HttpClient client = HttpClient.newHttpClient()) {
            try (com.legend.exec.Sessions.Session read = ServerSessions.session(ctx, "slow::RT")) {
                write = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try (com.legend.exec.Sessions.Session w = ServerSessions.changing(ctx, "slow::RT")) {
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                });
                Thread.sleep(200);
                assertTrue(!write.isDone(), "the write waits for the read");
                long started = System.nanoTime();
                HttpResponse<String> answer = client.send(post(carried, run(QUICK, "json")),
                        HttpResponse.BodyHandlers.ofString());
                Duration took = Duration.ofNanos(System.nanoTime() - started);
                assertEquals(504, answer.statusCode(), answer.body());
                assertEquals("deadline", ((Json.Obj) Json.parse(answer.body())).getString("kind"), answer.body());
                assertTrue(took.compareTo(Duration.ofSeconds(1).plus(FREED)) < 0,
                        "the deadline of 1 s ended the waiting run after " + took);
                assertTrue(!write.isDone(), "the write still waits for the read");
            }
            assertEquals(null, write.get(30, java.util.concurrent.TimeUnit.SECONDS),
                    "the write takes the file once the read closed");
            assertTrue(until(() -> carried.transport().runsInside() == 0), "a run was left inside");
            // no session open: the next read opens the file read-only again and is answered
            HttpResponse<String> quick = client.send(post(carried, run(QUICK, "json")),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, quick.statusCode(), quick.body());
        } finally {
            carried.server().stop();
        }
    }

    @Test
    @DisplayName("a run past its deadline while its answer is written has its connection closed, its run ended")
    void theDeadlineStopsARunWhileItsAnswerIsWritten() throws Exception {
        Served.Carried carried = served(Duration.ofSeconds(2), Duration.ofSeconds(5));
        try (HttpClient client = HttpClient.newHttpClient();
                Socket socket = new Socket(InetAddress.getLoopbackAddress(), carried.transport().port())) {
            // the server warmed, so the large answer begins well inside its deadline
            assertTrue(warmed(client, carried), "a quick query never answered inside the deadline of 2 s");
            send(socket, run(LARGE, "arrow"));
            InputStream in = socket.getInputStream();
            String status = statusLine(in);
            assertTrue(status.startsWith("HTTP/1.1 200"), status);
            long begun = System.nanoTime();
            // the client reads no further: the server's writes wait once the connection's buffers are full, and only
            // the deadline ends them
            assertTrue(until(() -> carried.transport().runsInside() == 0), "the run went on past its deadline");
            Duration took = Duration.ofNanos(System.nanoTime() - begun);
            assertTrue(took.compareTo(Duration.ofSeconds(2).plus(FREED)) < 0,
                    "the deadline of 2 s ended the answer after " + took);
            assertAnswersPromptly(client, carried);
            // what was sent before the cut, and no more: the answer is cut short of its rows
            socket.setSoTimeout((int) BOUND.toMillis());
            long read = 0;
            byte[] buffer = new byte[1 << 16];
            try {
                for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                    read += n;
                }
            } catch (IOException reset) {
                // the connection closed under the read: the deadline's cut, as much as an end of stream is
            }
            assertTrue(read < ROWS * Long.BYTES, "the whole answer came, " + read + " bytes: nothing was cut");
        } finally {
            carried.server().stop();
        }
    }

    /** True once a quick query is answered inside the deadline (the server's first run loads what every run uses). */
    private static boolean warmed(HttpClient client, Served.Carried carried) throws Exception {
        for (int tries = 0; tries < 5; tries++) {
            if (client.send(post(carried, run(QUICK, "json")), HttpResponse.BodyHandlers.ofString())
                    .statusCode() == 200) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("a run whose client closed its connection is stopped, its statement cancelled")
    void aClientGoneStopsItsRun() throws Exception {
        Served.Carried carried = served(Duration.ofMinutes(10), Duration.ofSeconds(5));
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertAClientGoneIsSeen(carried);
            assertAnswersPromptly(client, carried);
        } finally {
            carried.server().stop();
        }
    }

    /**
     * Every request on one kept-alive connection is watched in turn, and a client gone after them is still seen (the
     * audit of PR #274, must-fix 2: a connection's next request registered its channel again before a select had
     * dropped the last request's cancelled watch, which threw and ended the watch's thread, so no client gone was
     * seen again). Fifty requests back to back on one connection, each answered, then a client that leaves.
     */
    @Test
    @DisplayName("each request on a kept-alive connection is watched, and a client gone after them is still seen")
    void aKeptAliveConnectionsRequestsAreEachWatched() throws Exception {
        Served.Carried carried = served(Duration.ofMinutes(10), Duration.ofSeconds(5));
        try (HttpClient client = HttpClient.newHttpClient();
                Socket socket = new Socket(InetAddress.getLoopbackAddress(), carried.transport().port())) {
            socket.setSoTimeout((int) BOUND.toMillis());
            InputStream in = socket.getInputStream();
            for (int i = 0; i < 50; i++) {
                send(socket, run(QUICK, "json"));
                String status = statusLine(in);
                assertTrue(status.startsWith("HTTP/1.1 200"), "request " + i + " on one connection: " + status);
                readAnswersRest(in);
            }
            assertTrue(until(() -> carried.transport().runsInside() == 0), "a request was left inside");
            assertAClientGoneIsSeen(carried);
            assertAnswersPromptly(client, carried);
        } finally {
            carried.server().stop();
        }
    }

    /** A slow run whose client closes its connection, ended within {@link #FREED} of the close. */
    private static void assertAClientGoneIsSeen(Served.Carried carried) throws Exception {
        long started;
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), carried.transport().port())) {
            send(socket, run(SLOW, "json"));
            assertTrue(until(() -> carried.transport().runsInside() == 1), "the run never began");
            assertStillRunning(carried);
            started = System.nanoTime();
        }
        assertTrue(until(() -> carried.transport().runsInside() == 0), "the run went on with its client gone");
        Duration took = Duration.ofNanos(System.nanoTime() - started);
        assertTrue(took.compareTo(FREED) < 0, "the run ended " + took + " after its client left");
    }

    /** The database the stopped run read is free: a quick query on it is answered within {@link #FREED}. */
    private static void assertAnswersPromptly(HttpClient client, Served.Carried carried) throws Exception {
        long started = System.nanoTime();
        HttpResponse<String> answer = client.send(post(carried, run(QUICK, "json")),
                HttpResponse.BodyHandlers.ofString());
        Duration took = Duration.ofNanos(System.nanoTime() - started);
        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(took.compareTo(FREED) < 0, "the next query on the database was answered after " + took);
    }

    /** The rest of an answer whose status line was read: its headers, then its body by its length or its chunks. */
    private static void readAnswersRest(InputStream in) throws IOException {
        long length = -1;
        boolean chunked = false;
        for (String header = line(in); !header.isEmpty(); header = line(in)) {
            String lower = header.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("content-length:")) {
                length = Long.parseLong(lower.substring("content-length:".length()).strip());
            } else if (lower.startsWith("transfer-encoding:") && lower.contains("chunked")) {
                chunked = true;
            }
        }
        if (chunked) {
            for (long size = Long.parseLong(line(in).split(";")[0].strip(), 16); size > 0;
                    size = Long.parseLong(line(in).split(";")[0].strip(), 16)) {
                in.readNBytes((int) size);
                line(in);
            }
            // the trailers, none sent, to the empty line that ends the answer
            String trailer;
            do {
                trailer = line(in);
            } while (!trailer.isEmpty());
        } else if (length >= 0) {
            in.readNBytes((int) length);
        } else {
            throw new IOException("an answer on a kept-alive connection with neither a length nor chunks");
        }
    }

    @Test
    @DisplayName("the server's stop stops the runs inside, their statements cancelled, before it returns")
    void theServersStopStopsItsRuns() throws Exception {
        Served.Carried carried = served(Duration.ofMinutes(10), Duration.ZERO);
        try (HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> running = client.sendAsync(post(carried, run(SLOW, "json")),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(until(() -> carried.transport().runsInside() == 1), "the run never began");
            assertStillRunning(carried);
            long started = System.nanoTime();
            carried.server().stop();
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            // the design's bound, and the second Jetty's pool is given to stop after a wait that ran out
            assertTrue(took.compareTo(FREED.plusSeconds(1)) < 0, "the stop took " + took);
            // The stop returns once Jetty's pool has had its second, whether or not the run it stopped has let go:
            // the run is given the design's bound from the stop's start, as every other case here is. Asserted the
            // instant the stop returned, a run that took over a second to let go failed this once on Windows (the
            // audit of PR #298, must-fix 1, 2026-12-15: PR #276's Windows run at 0ea6d689).
            long freed = started + FREED.toNanos();
            while (carried.transport().runsInside() != 0 && System.nanoTime() < freed) {
                Thread.sleep(10);
            }
            assertEquals(0, carried.transport().runsInside(), "the stopped run is still inside " + FREED.toSeconds()
                    + " s after the stop began");
            // its client hears the stop's 503, or its connection closed: either way, the request ended
            try {
                HttpResponse<String> answer = running.get(BOUND.toSeconds(), TimeUnit.SECONDS);
                assertEquals(503, answer.statusCode(), answer.body());
            } catch (java.util.concurrent.ExecutionException closed) {
                assertTrue(closed.getCause() instanceof IOException, String.valueOf(closed.getCause()));
            }
        } finally {
            carried.server().stop();
        }
    }

    /** The audit of PR #298, should-fix 5 (2026-12-15): the stop walks the runs inside once, so a request still
     *  planning then, which asked for its run's control afterwards, was handed one nothing stopped and ran to its
     *  end, holding its database. */
    @Test
    @DisplayName("a run that begins after the server's stop is stopped as it begins, for the server's stop")
    void aRunBegunAfterTheServersStopIsStoppedAsItBegins() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch stopped = new CountDownLatch(1);
        CompletableFuture<com.legend.base.RunControl.Reason> found = new CompletableFuture<>();
        LegendHttpServer.Routes plans = new LegendHttpServer.Routes() {
            @Override
            public String prefix() {
                return "/test/plans";
            }

            @Override
            public LiteV1Api.Answer answer(String method, String path, String rawQuery, String body,
                    LiteV1Api.Response response) {
                inside.countDown();
                // still planning as the server stops (it hears no interrupt), and its run begins afterwards
                long end = System.nanoTime() + BOUND.toNanos();
                while (stopped.getCount() > 0 && System.nanoTime() < end) {
                    try {
                        stopped.await(100, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                        // the pool's interrupt, which planning does not hear
                    }
                }
                try {
                    found.complete(response.control().reason());
                } catch (Throwable failed) {
                    found.completeExceptionally(failed);
                }
                return new LiteV1Api.Answer(503, "stopped");
            }
        };
        Served.Carried carried = Served.on(
                context -> new LegendHttpServer.Mounted(List.of(plans), List.of("/test/plans")),
                Transport.Listen.DEFAULT_STALL,
                new Transport.Limits(4, 4, 64L << 20, Duration.ZERO, Duration.ofMinutes(10)));
        carried.server().start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> asked = client.sendAsync(HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + carried.transport().port() + "/test/plans"))
                    .timeout(BOUND).POST(HttpRequest.BodyPublishers.ofString("")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(inside.await(BOUND.toSeconds(), TimeUnit.SECONDS), "the request never reached its route");
            carried.server().stop();
            assertEquals(0, carried.transport().runsInside(), "no run had begun as the server stopped");
            stopped.countDown();
            assertEquals(com.legend.base.RunControl.Reason.STOPPING, found.get(BOUND.toSeconds(), TimeUnit.SECONDS),
                    "the run's control as it was handed over");
            asked.handle((answer, failed) -> answer).get(BOUND.toSeconds(), TimeUnit.SECONDS);
        } finally {
            stopped.countDown();
            carried.server().stop();
        }
    }

    private static HttpRequest post(Served.Carried carried, String body) {
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + carried.transport().port() + LiteV1Planning.API + "query/run"))
                .timeout(BOUND)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    /** {@code body} posted to {@code query/run} on {@code socket}, by hand, so the test holds the connection. */
    private static void send(Socket socket, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        OutputStream out = socket.getOutputStream();
        out.write(("POST " + LiteV1Planning.API + "query/run HTTP/1.1\r\nHost: localhost\r\n"
                + "Content-Type: application/json\r\nContent-Length: " + bytes.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    /** The answer's first line, read a byte at a time. */
    private static String statusLine(InputStream in) throws IOException {
        return line(in);
    }

    /** One line of an answer's head, read a byte at a time, its line break dropped. */
    private static String line(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int b = in.read(); b >= 0 && b != '\n'; b = in.read()) {
            line.append((char) b);
        }
        return line.toString().strip();
    }

    /** The run is inside still, half a second after it began: one that ended on its own (a refusal) proves nothing. */
    private static void assertStillRunning(Served.Carried carried) throws InterruptedException {
        Thread.sleep(500);
        assertEquals(1, carried.transport().runsInside(), "the run ended on its own, before anything stopped it");
    }

    /** True once {@code holds}, false if it never did within the bound. */
    private static boolean until(BooleanSupplier holds) throws InterruptedException {
        long end = System.nanoTime() + BOUND.toNanos();
        while (!holds.getAsBoolean()) {
            if (System.nanoTime() > end) {
                return false;
            }
            Thread.sleep(10);
        }
        return true;
    }
}
