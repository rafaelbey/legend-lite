// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EVERY ANSWER ENDS BY SAYING WHETHER IT IS WHOLE (the serving path's step 7, D15), over a real server: lite's Arrow
 * answer whose database fails after its first rows went (H2 reads a part at a time; a division by zero at a late row)
 * ends with Arrow's end marker and its status, failed, with its rows so far and its error, and is then cut (its
 * client's read fails: no end of the body); the same query with no failing row ends whole, with its count.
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
            HttpResponse<InputStream> late = client.send(post(carried, LATE, "late1"),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, late.statusCode());
            ByteArrayOutputStream read = new ByteArrayOutputStream();
            IOException cut = null;
            try (InputStream in = late.body()) {
                in.transferTo(read);
            } catch (IOException e) {
                cut = e;
            }
            assertNotNull(cut, "the failed answer's body ended as a whole one does: it was not cut");
            byte[] body = read.toByteArray();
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
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson(
                "|#>{" + name + "::DB.LATE}#->extend(~r: x|$x.ID / $x.D)->select(~r)", false)));
        request.put("runtime", name + "::RT");
        request.put("format", "arrow");
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + carried.transport().port() + LiteV1Planning.API + "query/run"))
                .timeout(BOUND)
                .POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(request))).build();
    }
}
