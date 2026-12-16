// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LEGEND-ENGINE'S DOOR IS NEVER ANSWERED BUSY: IT WAITS ITS TURN (the serving path's D13, the user's ruling of
 * 2026-12-15; lite's own door's half is {@code BusyTest}). The wait before busy is the door's to name on its run's
 * control ({@code RunControl.busyAfter}), and lite's own HTTP door alone names one; legend-engine's API has no such
 * answer, so a request through {@code pure/v1/execution/execute} for a kept in-memory database another request
 * holds waits, past the second lite's door would have waited, until the other lets it go, and is then answered
 * 200. Its wait is still its run's: the transport stops it at its deadline, when its client leaves or when the
 * server stops ({@code EdgeRunStopTest}).
 */
class EdgeBusyTest {

    private static final String MODEL = """
            ###Relational
            Database edgebusy::DB ( Table T ( ID INTEGER PRIMARY KEY ) )
            ###Connection
            RelationalDatabaseConnection edgebusy::Conn
            { store: edgebusy::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime edgebusy::RT { mappings: []; connections: [ edgebusy::DB: [ db: edgebusy::Conn ] ]; }
            """;

    /** Twice the second lite's own door waits before busy: a request still waiting after it was not refused. */
    private static final Duration PAST_BUSY = Duration.ofSeconds(2);

    /** How long a check waits: far above the wait, far below a test's patience. */
    private static final Duration BOUND = Duration.ofSeconds(30);

    @Test
    void aRequestOnLegendEnginesDoorForADatabaseInUseWaitsItsTurn_andIsAnswered() throws Exception {
        var ctx = com.legend.Compiler.compileModel(MODEL);
        // the kept database's table, so the request answered once the holder lets go reads one
        Seed.sql(MODEL, "CREATE TABLE IF NOT EXISTS T (ID INTEGER)", "edgebusy::RT");
        Served.Carried carried = Served.on(com.legend.edge.EdgeServer.UPSTREAM, Transport.Listen.DEFAULT_STALL,
                Transport.Limits.named(null, null, null, null, null));
        carried.server().start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> waiting;
            try (com.legend.exec.Sessions.Session held = ServerSessions.session(ctx, "edgebusy::RT")) {
                waiting = client.sendAsync(post(carried), HttpResponse.BodyHandlers.ofString());
                Thread.sleep(PAST_BUSY.toMillis());
                assertFalse(waiting.isDone(), "legend-engine's door waits for the database, past lite's wait before"
                        + " busy: " + (waiting.isDone() ? waiting.join().body() : ""));
                assertTrue(!com.legend.exec.Sessions.closed(held), "the holder's session is untouched");
            }
            HttpResponse<String> answer = waiting.get(BOUND.toSeconds(), TimeUnit.SECONDS);
            assertEquals(200, answer.statusCode(), answer.body());
        } finally {
            carried.server().stop();
        }
    }

    /** legend-engine's execute input for the table's ids: its lambda as the edge reads it, the model as text. */
    private static HttpRequest post(Served.Carried carried) {
        String body = "{\"clientVersion\":\"vX_X_X\",\"function\":"
                + com.legend.edge.PureV1Routes.grammarToJsonLambda("|#>{edgebusy::DB.T}#->select(~ID)", false).json()
                + ",\"model\":" + Json.toCompact(Map.of("_type", "text", "code", MODEL))
                + ",\"runtime\":{\"_type\":\"runtimePointer\",\"runtime\":\"edgebusy::RT\"}"
                + ",\"context\":{\"_type\":\"BaseExecutionContext\"}}";
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + carried.transport().port() + "/api/pure/v1/execution/execute"))
                .timeout(BOUND)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }
}
