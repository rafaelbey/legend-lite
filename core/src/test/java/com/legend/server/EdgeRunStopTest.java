// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LEGEND-ENGINE'S DOOR IS STOPPED TOO (the serving path's D29, ruled 2026-12-13, its follow-up; lite's door's runs are
 * {@code RunStopTest}'s): a run through {@code pure/v1/execution/execute} on a server mounting legend-engine's routes
 * is under its request's control ({@code LiteV1Api.Response#control}, asked by the edge's runner when the run starts).
 * Past a deadline of 1 s, a query that would run for hours is answered in legend-engine's error body (500, the stop's
 * words: legend-engine's failure of a run) within the design's bound, its statement cancelled, nothing left inside, and
 * the same database answers the next query at once.
 */
class EdgeRunStopTest {

    /** The design's "its database free within a second", with two seconds of slack, as {@code RunStopTest}'s. */
    private static final Duration FREED = Duration.ofSeconds(3);

    /** How long a check waits: far below the slow query's own time. */
    private static final Duration BOUND = Duration.ofSeconds(30);

    private static Path dir;
    private static String model;

    @BeforeAll
    static void setUp() throws Exception {
        dir = Files.createTempDirectory("edge-run-stop");
        Path database = dir.resolve("slow.duckdb");
        try (com.legend.exec.Sessions.Session c = com.legend.testbackend.TestBackends.platformFileSession(database);
                com.legend.testbackend.Fixture s = com.legend.testbackend.Fixture.on(c)) {
            // one generated table, which no model's data can say (the fixtures' census, FixtureWriteCensusTest)
            s.execute("CREATE TABLE T AS SELECT CAST(i AS BIGINT) AS ID, 'a' || CAST(i AS VARCHAR) AS NAME"
                    + " FROM range(1000000) t(i)");
        }
        model = """
                ###Relational
                Database slow::DB ( Table T ( ID BIGINT PRIMARY KEY, NAME VARCHAR(16) NOT NULL ) )
                ###Connection
                RelationalDatabaseConnection slow::Conn
                { store: slow::DB; type: DuckDB; specification: DuckDB { path: '%s'; }; auth: Test; }
                ###Runtime
                Runtime slow::RT { mappings: []; connections: [ slow::DB: [ db: slow::Conn ] ]; }
                """.formatted(database.toString().replace("\\", "/"));
    }

    @AfterAll
    static void tearDown() throws IOException {
        if (dir != null) {
            try (var files = Files.walk(dir)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** Every pair of names compared, a million by a million, before the first row: hours of work. */
    private static final String SLOW = "|#>{slow::DB.T}#->join(#>{slow::DB.T}#->select(~NAME)->rename(~NAME, ~NAME2),"
            + " meta::pure::functions::relation::JoinKind.INNER, {a, b | $a.NAME->contains($b.NAME2 + 'x')})";

    /** One row, at once. */
    private static final String QUICK = "|#>{slow::DB.T}#->limit(1)";

    /** legend-engine's execute input for {@code query}: its lambda as the edge reads it, the model as text. */
    private static String execute(String query) {
        return "{\"clientVersion\":\"vX_X_X\",\"function\":"
                + com.legend.edge.PureV1Routes.grammarToJsonLambda(query, false).json()
                + ",\"model\":" + Json.toCompact(Map.of("_type", "text", "code", model))
                + ",\"runtime\":{\"_type\":\"runtimePointer\",\"runtime\":\"slow::RT\"}"
                + ",\"context\":{\"_type\":\"BaseExecutionContext\"}}";
    }

    private static HttpRequest post(Served.Carried carried, String body) {
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + carried.transport().port() + "/api/pure/v1/execution/execute"))
                .timeout(BOUND)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    @Test
    void aRunOnLegendEnginesDoorPastItsDeadlineIsStopped_answered500InItsErrorBody() throws Exception {
        Served.Carried carried = Served.on(com.legend.edge.EdgeServer.UPSTREAM, dir.toString(),
                Transport.Listen.DEFAULT_STALL,
                new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(5), Duration.ofSeconds(1)));
        carried.server().start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            long started = System.nanoTime();
            HttpResponse<String> answer = client.send(post(carried, execute(SLOW)),
                    HttpResponse.BodyHandlers.ofString());
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            assertEquals(500, answer.statusCode(), answer.body());
            Json.Obj body = (Json.Obj) Json.parse(answer.body());
            assertEquals("error", body.getString("status"), answer.body());
            assertTrue(body.getString("message").contains("it ran past its deadline"), answer.body());
            assertTrue(took.compareTo(Duration.ofSeconds(1).plus(FREED)) < 0,
                    "the deadline of 1 s ended the run after " + took);
            long end = System.nanoTime() + BOUND.toNanos();
            while (carried.transport().runsInside() != 0) {
                assertTrue(System.nanoTime() < end, "a run was left inside");
                Thread.sleep(10);
            }
            long next = System.nanoTime();
            HttpResponse<String> quick = client.send(post(carried, execute(QUICK)),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, quick.statusCode(), quick.body());
            assertTrue(Duration.ofNanos(System.nanoTime() - next).compareTo(FREED) < 0,
                    "the database answered the next query at once");
        } finally {
            carried.server().stop();
        }
    }
}
