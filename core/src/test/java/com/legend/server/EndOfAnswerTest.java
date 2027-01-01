// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EVERY ANSWER ENDS BY SAYING WHETHER IT IS WHOLE (the serving path's step 7, D15), over a real server: lite's Arrow
 * answer whose database fails after its first rows went (H2 reads a part at a time; a division by zero at a late row)
 * ends with Arrow's end marker and its status, failed, with its rows so far and its error, and is then cut (its
 * client's read fails: no end of the body); the same query with no failing row ends whole, with its count. Its JSON
 * answer ends with the same status, and is cut.
 */
final class EndOfAnswerTest {

    /** 200,000 rows, row 150,000's divisor zero. */
    private static final String LATE = """
            ###Relational
            Database late1::DB ( Table LATE ( ID BIGINT PRIMARY KEY, D BIGINT NOT NULL ) )
            ###Connection
            RelationalDatabaseConnection late1::Conn { store: late1::DB; type: H2; specification: LocalH2 {
                testDataSetupSqls: ['DROP TABLE IF EXISTS LATE', 'CREATE TABLE LATE (ID BIGINT NOT NULL PRIMARY KEY, D BIGINT NOT NULL) AS SELECT X, CASE WHEN X = 150000 THEN 0 ELSE 1 END FROM SYSTEM_RANGE(1, 200000)'];
            }; auth: DefaultH2; }
            ###Runtime
            Runtime late1::RT { mappings: []; connections: [ late1::DB: [ db: late1::Conn ] ]; }
            """;

    /** The same 200,000 rows, no divisor zero. */
    private static final String WHOLE = """
            ###Relational
            Database late2::DB ( Table LATE ( ID BIGINT PRIMARY KEY, D BIGINT NOT NULL ) )
            ###Connection
            RelationalDatabaseConnection late2::Conn { store: late2::DB; type: H2; specification: LocalH2 {
                testDataSetupSqls: ['DROP TABLE IF EXISTS LATE', 'CREATE TABLE LATE (ID BIGINT NOT NULL PRIMARY KEY, D BIGINT NOT NULL) AS SELECT X, CASE WHEN X = 0 THEN 0 ELSE 1 END FROM SYSTEM_RANGE(1, 200000)'];
            }; auth: DefaultH2; }
            ###Runtime
            Runtime late2::RT { mappings: []; connections: [ late2::DB: [ db: late2::Conn ] ]; }
            """;

    /** The rows of {@link #LATE} as objects of a class, each its quotient. */
    private static final String OBJECTS = """
            ###Pure
            Class late3::Row { id: Integer[1]; r: Float[1]; }
            ###Relational
            Database late3::DB ( Table LATE ( ID BIGINT PRIMARY KEY, D BIGINT NOT NULL ) )
            ###Mapping
            Mapping late3::M ( *late3::Row: Relational {
                ~primaryKey ([late3::DB]LATE.ID) ~mainTable [late3::DB]LATE
                id: [late3::DB]LATE.ID, r: divide([late3::DB]LATE.ID, [late3::DB]LATE.D) } )
            ###Connection
            RelationalDatabaseConnection late3::Conn { store: late3::DB; type: H2; specification: LocalH2 {
                testDataSetupSqls: ['DROP TABLE IF EXISTS LATE', 'CREATE TABLE LATE (ID BIGINT NOT NULL PRIMARY KEY, D BIGINT NOT NULL) AS SELECT X, CASE WHEN X = 150000 THEN 0 ELSE 1 END FROM SYSTEM_RANGE(1, 200000)'];
            }; auth: DefaultH2; }
            ###Runtime
            Runtime late3::RT { mappings: [late3::M]; connections: [ late3::DB: [ db: late3::Conn ] ]; }
            """;

    /** A graph fetch of {@link #OBJECTS}. */
    private static final String FETCH = "|late3::Row.all()->graphFetch(#{late3::Row{id,r}}#)"
            + "->serialize(#{late3::Row{id,r}}#)->from(late3::M, late3::RT)";

    /** Far above a run of 200,000 rows, far below a test's patience. */
    private static final Duration BOUND = Duration.ofSeconds(60);

    /** Arrow's end-of-stream marker: the continuation marker and a length of 0. */
    private static final byte[] END_MARKER = {-1, -1, -1, -1, 0, 0, 0, 0};

    @Test
    @DisplayName("an Arrow answer that fails after its first rows went ends with its status, failed, and is cut")
    void anAnswerThatFailsLateEndsSayingSo_andIsCut() throws Exception {
        Served.Carried carried = Served.on(LegendHttpServer.LITE, Transport.Listen.DEFAULT_STALL,
                Transport.Limits.named(null, null, null, null, null));
        carried.server().start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            Arrived arrived = new Arrived();
            int[] answered = new int[1];
            assertThrows(IOException.class, () -> client.send(post(carried, LATE, "late1"), response -> {
                answered[0] = response.statusCode();
                return arrived;
            }), "the failed answer's body ended as a whole one does: it was not cut");
            assertEquals(200, answered[0]);
            byte[] body = arrived.bytes.toByteArray();
            assertTrue(body.length > 64 * 1024, "the failure came before the answer's first bytes went: "
                    + body.length);
            Json.Obj status = Json.parseObject(afterTheEnd(body));
            assertEquals("failed", status.getString("end"), status.toString());
            long rows = ((Json.Num) status.get("rows")).longValue();
            assertTrue(rows > 0 && rows < 150_000, "the rows written before the failure: " + rows);
            Json.Obj error = status.getObj("error");
            assertEquals("data", error.getString("kind"), error.toString());
            assertEquals("divideByZero", error.getString("raise"), error.toString());

            HttpResponse<byte[]> whole = client.send(post(carried, WHOLE, "late2"),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, whole.statusCode());
            assertEquals("{\"end\":\"whole\",\"rows\":200000}", afterTheEnd(whole.body()));
        } finally {
            carried.server().stop();
        }
    }

    @Test
    @DisplayName("a JSON answer that fails after its first rows went is cut, a relation's rows and a graph fetch's"
            + " objects alike, and says so first: its status, failed, its last field, no brace after it")
    void aJsonAnswerThatFailsLateEndsSayingSo_andIsCut() throws Exception {
        LegendHttpServer server = Served.on(0, java.net.InetAddress.getLoopbackAddress(),
                LegendHttpServer.Origins.LOOPBACK, null, LegendHttpServer.NO_SOURCES);
        server.start();
        try {
            for (String request : List.of(request(LATE, quotients("late1"), "late1::RT", "json"),
                    request(OBJECTS, FETCH, "late3::RT", "json"))) {
                Wire.Answer cut = Wire.send(server.getPort(), "POST", LiteV1Planning.API + "query/run", request);
                String text = new String(cut.body(), StandardCharsets.UTF_8);
                assertEquals("HTTP/1.1 200 OK", cut.statusLine(), text);
                assertEquals("chunked, cut", cut.framing());
                assertThrows(RuntimeException.class, () -> Json.parse(text), "a failed answer read as a whole one");
                Json.Obj answer = Json.parseObject(text + "}");
                Json.Obj status = answer.getObj("status");
                assertEquals("failed", status.getString("end"), status.toString());
                long rows = ((Json.Num) status.get("rows")).longValue();
                assertTrue(rows > 0 && rows < 150_000, "the rows written before the failure: " + rows);
                assertEquals(rows, answer.getArr("rows").items().size());
                Json.Obj error = status.getObj("error");
                assertEquals("data", error.getString("kind"), error.toString());
                assertEquals("divideByZero", error.getString("raise"), error.toString());
            }
        } finally {
            server.stop();
        }
    }

    /** Every byte that arrived before the cut. The client's own stream drops what it holds unread when the body fails. */
    private static final class Arrived implements HttpResponse.BodySubscriber<Void> {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<Void> whole = new CompletableFuture<>();

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> parts) {
            for (ByteBuffer part : parts) {
                byte[] read = new byte[part.remaining()];
                part.get(read);
                bytes.writeBytes(read);
            }
        }

        @Override
        public void onError(Throwable cut) {
            whole.completeExceptionally(cut);
        }

        @Override
        public void onComplete() {
            whole.complete(null);
        }

        @Override
        public CompletionStage<Void> getBody() {
            return whole;
        }
    }

    /** What {@code body} holds after its last end marker, as text; refused where it has none. */
    private static String afterTheEnd(byte[] body) {
        for (int at = body.length - END_MARKER.length; at >= 0; at--) {
            if (java.util.Arrays.equals(body, at, at + END_MARKER.length, END_MARKER, 0, END_MARKER.length)) {
                return new String(body, at + END_MARKER.length, body.length - at - END_MARKER.length,
                        StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("the answer has no Arrow end marker (" + body.length + " bytes)");
    }

    /** {@code query/run}'s request for each row's quotient, as Arrow. */
    private static HttpRequest post(Served.Carried carried, String model, String name) {
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + carried.transport().port() + LiteV1Planning.API + "query/run"))
                .timeout(BOUND)
                .POST(HttpRequest.BodyPublishers.ofString(request(model, quotients(name), name + "::RT", "arrow")))
                .build();
    }

    /** Each row's quotient. */
    private static String quotients(String name) {
        return "|#>{" + name + "::DB.LATE}#->extend(~r: x|$x.ID / $x.D)->select(~r)";
    }

    private static String request(String model, String query, String runtime, String format) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson(query, false)));
        request.put("runtime", runtime);
        request.put("format", format);
        return Json.toCompact(request);
    }
}
