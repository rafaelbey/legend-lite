// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A REQUEST FOR A KEPT DATABASE IN ANOTHER REQUEST'S USE IS ANSWERED BUSY AT LITE'S OWN DOOR (the serving path's D13;
 * the kind, a 503 telling the client when to ask again, is signed with the design of 2026-12-14; the wait is the
 * door's, the server's {@code --busy-wait}, 30 seconds by default), and legend-engine's door names none: the user's
 * ruling of 2026-12-15, {@code EdgeBusyTest} its other half): a real server, lite's own routes on Jetty, here with a
 * wait of two seconds, and a request for an in-memory database another holds waits them, then is answered 503 with
 * {@code Retry-After: 1}, a second whatever the wait, and the kind {@code busy}; once the other lets it go, the same
 * request is answered. The server's other routes are not held meanwhile: {@code /health} answers while the request
 * waits. The setting itself is read by name, refused out of its range.
 */
final class BusyTest {

    private static final String MODEL = """
            ###Relational
            Database busy::DB ( Table T ( ID INTEGER PRIMARY KEY ) )
            ###Connection
            RelationalDatabaseConnection busy::Conn { store: busy::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime busy::RT { mappings: []; connections: [ busy::DB: [ db: busy::Conn ] ]; }
            """;

    /** The wait before busy this test's server is given: longer than the second {@code Retry-After} says. */
    private static final Duration WAIT = Duration.ofSeconds(2);

    /** Far above the wait before busy, far below a test's patience: how long a request may take. */
    private static final Duration BOUND = Duration.ofSeconds(30);

    @Test
    @DisplayName("a request for a kept in-memory database in another's use waits its wait, then is a 503 busy, Retry-After 1")
    void aRequestForADatabaseInUseIsAnsweredBusy() throws Exception {
        var ctx = com.legend.Compiler.compileModel(MODEL);
        // the kept database's table, so the request answered once the holder lets go reads one
        Seed.sql(MODEL, "CREATE TABLE IF NOT EXISTS T (ID INTEGER)", "busy::RT");
        Served.Carried carried = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES,
                Transport.Listen.DEFAULT_STALL, Transport.Listen.DEFAULT_KEEP_ALIVE,
                Transport.Limits.named(null, null, null, null, null), WAIT);
        carried.server().start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            try (com.legend.exec.Sessions.Session held = ServerSessions.session(ctx, "busy::RT")) {
                long started = System.nanoTime();
                java.util.concurrent.CompletableFuture<HttpResponse<String>> waiting =
                        client.sendAsync(post(carried), HttpResponse.BodyHandlers.ofString());
                // the database is held and a request for it is on its way or waiting: the health route, which
                // reads no database, is answered all the same (no order between the two is asserted: a loaded
                // runner could answer either first)
                HttpResponse<String> health = client.send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + carried.transport().port() + "/health"))
                        .timeout(BOUND).GET().build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(200, health.statusCode(), health.body());
                HttpResponse<String> answer = waiting.get(BOUND.toSeconds(), java.util.concurrent.TimeUnit.SECONDS);
                Duration took = Duration.ofNanos(System.nanoTime() - started);
                assertEquals(503, answer.statusCode(), answer.body());
                assertEquals("busy", ((Json.Obj) Json.parse(answer.body())).getString("kind"), answer.body());
                assertEquals("1", answer.headers().firstValue("Retry-After").orElse(null),
                        "a second, not the wait: " + answer.headers());
                assertTrue(took.compareTo(WAIT) >= 0, "answered busy before its wait: " + took);
                assertTrue(!com.legend.exec.Sessions.closed(held), "the holder's session is untouched");
            }
            HttpResponse<String> answer = client.send(post(carried), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, answer.statusCode(), answer.body());
        } finally {
            carried.server().stop();
        }
    }

    @Test
    @DisplayName("a server that reads tickets (--kerberos-keytab) answers a request on a database that asks for none as"
            + " before: with no ticket, or with one it cannot read")
    void aRequestOnADatabaseThatAsksForNoTicketRunsAsBefore(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path keytab = java.nio.file.Files.createFile(dir.resolve("lite.keytab"));
        Served.Carried carried = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES,
                Transport.Listen.DEFAULT_STALL, Transport.Listen.DEFAULT_KEEP_ALIVE,
                Transport.Limits.named(null, null, null, null, null), WAIT, keytab.toString());
        try (HttpClient client = HttpClient.newHttpClient()) {
            carried.server().start();
            HttpResponse<String> answer = client.send(post(carried), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, answer.statusCode(), answer.body());
            // what a Windows client sends where it has no ticket: NTLM's first message
            HttpResponse<String> other = client.send(HttpRequest.newBuilder(post(carried), (name, value) -> true)
                    .header("Authorization", "Negotiate TlRMTVNTUAABAAAAB4IIogAAAAAAAAAAAAAAAAAAAAA=").build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, other.statusCode(), other.body());
        } finally {
            carried.server().stop();
        }
        IllegalArgumentException refused = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> KerberosKey.in(dir.resolve("none").toString(), null));
        assertTrue(refused.getMessage().contains("no such file"), refused.getMessage());
    }

    @Test
    @DisplayName("--busy-wait: a whole number of seconds from 0 to 3600, 30 where none is named")
    void theWaitBeforeBusyIsASetting() {
        assertEquals(Duration.ofSeconds(30), LegendHttpServer.busyWait(null));
        assertEquals(Duration.ZERO, LegendHttpServer.busyWait("0"));
        assertEquals(Duration.ofSeconds(30), LegendHttpServer.busyWait(" 30 "));
        assertEquals(Duration.ofHours(1), LegendHttpServer.busyWait("3600"));
        for (String refused : java.util.List.of("3601", "-1", "1.5", "a second", "", "99999999999999999999")) {
            IllegalArgumentException e = org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalArgumentException.class, () -> LegendHttpServer.busyWait(refused), refused);
            assertTrue(e.getMessage().startsWith("--busy-wait takes a whole number of seconds from 0 to 3600"),
                    e.getMessage());
        }
        assertTrue(LegendHttpServer.USAGE.contains("--busy-wait SECONDS"), LegendHttpServer.USAGE);
    }

    /** {@code query/run}'s request for the table's ids, as JSON. */
    private static HttpRequest post(Served.Carried carried) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", MODEL);
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson("|#>{busy::DB.T}#->select(~ID)", false)));
        request.put("runtime", "busy::RT");
        request.put("format", "json");
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + carried.transport().port() + LiteV1Planning.API + "query/run"))
                .timeout(BOUND)
                .POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(request))).build();
    }
}
