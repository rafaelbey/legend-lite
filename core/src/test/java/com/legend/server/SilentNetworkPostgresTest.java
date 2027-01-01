// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.exec.Sessions;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testing.EmbeddedPostgres;
import com.legend.testing.SilentNetwork;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * REQUESTS WHOSE DATABASE A SILENT NETWORK TOOK AWAY, through the server: a cancel cannot reach the database, so their
 * connections' own bound on a read ends them ({@code Sessions}); each is answered as stopped at its deadline, and the
 * places they held serve the next requests.
 */
class SilentNetworkPostgresTest {

    private static final Duration DEADLINE = Duration.ofSeconds(2);

    /** The ten seconds a read waits past the deadline, and slack for a loaded machine. */
    private static final Duration ENDED = DEADLINE.plusSeconds(20);

    private static final int PLACES = 2;

    /** A table every database has and nothing reads on its own: locked, it holds the queries on it in the server. */
    private static final String TABLE = "pg_description";

    @Test
    void requestsOnASilentNetworkEndAndFreeTheirPlaces() throws Exception {
        Served.Carried carried = Served.on(LegendHttpServer.LITE, Transport.Listen.DEFAULT_STALL,
                new Transport.Limits(PLACES, 4, 64L << 20, Duration.ofSeconds(1), DEADLINE));
        try (SilentNetwork network = new SilentNetwork(EmbeddedPostgres.shared().port());
                HttpClient client = HttpClient.newHttpClient();
                Sessions.Session watching = TestBackends.of(DatabaseType.Postgres).openSession();
                Fixture database = Fixture.on(watching);
                Sessions.Session locking = TestBackends.of(DatabaseType.Postgres).openSession();
                Fixture locks = Fixture.on(locking)) {
            carried.server().start();
            String name = one(database, "SELECT current_database()");
            assertEquals(name, one(locks, "SELECT current_database()"));
            warmUp(client, name, network.port());
            HttpRequest lost = ask(carried, name, network.port(), ENDED);

            locks.execute("BEGIN");
            locks.execute("LOCK TABLE " + TABLE + " IN ACCESS EXCLUSIVE MODE");
            List<CompletableFuture<HttpResponse<String>>> stuck = new ArrayList<>();
            long asked = System.nanoTime();
            for (int i = 0; i < PLACES; i++) {
                stuck.add(client.sendAsync(lost, HttpResponse.BodyHandlers.ofString()));
            }
            while (!one(database, "SELECT count(*) FROM pg_locks WHERE relation = '" + TABLE
                    + "'::regclass AND NOT granted")
                    .equals(String.valueOf(PLACES))) {
                assertTrue(System.nanoTime() - asked < DEADLINE.toNanos(), "the queries never reached the database");
                Thread.sleep(10);
            }
            network.silence();
            locks.execute("ROLLBACK");

            for (CompletableFuture<HttpResponse<String>> answer : stuck) {
                HttpResponse<String> stopped = answer.get();
                assertEquals(504, stopped.statusCode(), stopped.body());
                assertEquals("deadline", ((Json.Obj) Json.parse(stopped.body())).getString("kind"), stopped.body());
            }
            // a run is out once its answer is written, a moment after its client has read it
            long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (carried.transport().runsInside() > 0 && System.nanoTime() - end < 0) {
                Thread.onSpinWait();
            }
            assertEquals(0, carried.transport().runsInside(), "no run is left inside");
            assertAnswered(client.send(ask(carried, name, EmbeddedPostgres.shared().port(), ENDED),
                    HttpResponse.BodyHandlers.ofString()));
            network.restore();
            assertAnswered(client.send(lost, HttpResponse.BodyHandlers.ofString()));
        } finally {
            carried.server().stop();
        }
    }

    /** A connection lost under its query before the deadline (its server gone, a keepalive nothing answered) is the
     *  environment's failure, told as one: not the query's, nor a stop's. */
    @Test
    void aRequestWhoseConnectionIsLostIsAnsweredAsTheEnvironmentsFailure() throws Exception {
        Duration ample = Duration.ofMinutes(2);
        Served.Carried carried = Served.on(LegendHttpServer.LITE, Transport.Listen.DEFAULT_STALL,
                new Transport.Limits(PLACES, 4, 64L << 20, Duration.ofSeconds(1), ample));
        try (SilentNetwork network = new SilentNetwork(EmbeddedPostgres.shared().port());
                HttpClient client = HttpClient.newHttpClient();
                Sessions.Session watching = TestBackends.of(DatabaseType.Postgres).openSession();
                Fixture database = Fixture.on(watching);
                Sessions.Session locking = TestBackends.of(DatabaseType.Postgres).openSession();
                Fixture locks = Fixture.on(locking)) {
            carried.server().start();
            locks.execute("BEGIN");
            locks.execute("LOCK TABLE " + TABLE + " IN ACCESS EXCLUSIVE MODE");
            CompletableFuture<HttpResponse<String>> asked = client.sendAsync(ask(carried,
                    one(database, "SELECT current_database()"), network.port(), ample),
                    HttpResponse.BodyHandlers.ofString());
            while (!asked.isDone() && one(database, "SELECT count(*) FROM pg_locks WHERE relation = '" + TABLE
                    + "'::regclass AND NOT granted").equals("0")) {
                Thread.sleep(10);
            }
            network.close();
            HttpResponse<String> lost = asked.get();
            locks.execute("ROLLBACK");
            assertEquals(500, lost.statusCode(), lost.body());
            assertEquals("internal", ((Json.Obj) Json.parse(lost.body())).getString("kind"), lost.body());
        } finally {
            carried.server().stop();
        }
    }

    /** The request answered once by a server of its own: a process's first run loads what every later one finds loaded,
     *  which on a busy machine takes longer than {@link #DEADLINE}. */
    private static void warmUp(HttpClient client, String database, int port) throws Exception {
        Duration ample = Duration.ofMinutes(2);
        Served.Carried first = Served.on(LegendHttpServer.LITE, Transport.Listen.DEFAULT_STALL,
                new Transport.Limits(PLACES, 4, 64L << 20, Duration.ofSeconds(1), ample));
        try {
            first.server().start();
            assertAnswered(client.send(ask(first, database, port, ample), HttpResponse.BodyHandlers.ofString()));
        } finally {
            first.server().stop();
        }
    }

    private static void assertAnswered(HttpResponse<String> answer) {
        assertEquals(200, answer.statusCode(), answer.body());
    }

    private static String one(Fixture database, String sql) {
        return database.texts(sql).getFirst().getFirst();
    }

    /** {@code query/run}'s request for the table's rows, {@code database} reached at {@code port}. */
    private static HttpRequest ask(Served.Carried carried, String database, int port, Duration within) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", """
                ###Relational
                Database lost::DB ( Schema pg_catalog ( Table pg_description ( description VARCHAR(4000) ) ) )
                ###Connection
                RelationalDatabaseConnection lost::Conn { store: lost::DB; type: Postgres;
                  specification: Static { name: 'its_name'; host: '127.0.0.1'; port: 5432; }; auth: Test; }
                ###Runtime
                Runtime lost::RT { mappings: []; connections: [ lost::DB: [ db: lost::Conn ] ]; }
                """.replace("its_name", database).replace("5432", String.valueOf(port)));
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson("|#>{lost::DB.pg_catalog." + TABLE
                + "}#->limit(1)", false)));
        request.put("runtime", "lost::RT");
        request.put("format", "json");
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + carried.transport().port() + LiteV1Planning.API + "query/run"))
                .timeout(within)
                .POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(request))).build();
    }
}
