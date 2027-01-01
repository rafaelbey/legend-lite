// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BOTH DOORS' JSON ANSWERS, STREAMED OVER HTTP (the serving path's step 5, 2026-12-14, the owner's ruling of 2026-12-09
 * on #165: one streaming mode for every answer): lite's {@code query/run} and legend-engine's {@code execute}, each in
 * JSON over a generated DuckDB relation larger than the server holds, asked of the shipped server over a socket. Over
 * HTTP/1.1 each goes chunked as the run makes it, whole; over HTTP/1.0 each is held whole with its length. Either way
 * the body is the one the same route answers in process, held whole ({@link LiteV1Api.Buffered}): byte for byte for
 * lite's, and for legend-engine's byte for byte with each run's id masked (the id is each run's own, in the answer's
 * activity; the whole body read and compared since the owner's-eye review of #259, 2026-12-12: until then its length
 * and head). The spike that measured the change first: docs/records/json-stream-spike-2026-12-11/README.md.
 *
 * <p>legend-engine's run that fails is asked here too (should-fix 2 of the second round of the step's audit, on #262,
 * 2026-12-15): its route now opens the response before the run, so a failure while the answer is held is answered as
 * the route's refusal by the server's held answer, and one after its first bytes went is cut short. Until then only
 * lite's door was asked so ({@code StreamedResponseTest}).
 */
final class StreamedJsonTest {

    /** The relation's rows: enough that each door's answer is past the server's held bytes. */
    private static final int ROWS = 3_000;

    private static final String QUERY = "|bench::Row.all()->project(~[id: r|$r.id, name: r|$r.name,"
            + " amount: r|$r.amount, ts: r|$r.ts, bucket: r|$r.bucket])->sort(~id->ascending())"
            + "->from(bench::M, bench::RT)";

    private static Path dir;
    private static String model;
    private static LegendHttpServer server;

    @BeforeAll
    static void setUp() throws Exception {
        dir = Files.createTempDirectory("streamed-json");
        Path database = dir.resolve("bench.duckdb");
        ArrowScorecardTest.generate(database, ROWS);
        model = ArrowScorecardTest.Bench.model(database);
        server = Served.on(0, java.net.InetAddress.getLoopbackAddress(), LegendHttpServer.Origins.LOOPBACK, null,
                dir.toString(), com.legend.edge.EdgeServer.UPSTREAM);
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
    @DisplayName("lite's query/run in JSON: chunked over HTTP/1.1, held whole over HTTP/1.0, byte for byte the route's"
            + " answer in process, its run's id in its header")
    void litesJsonAnswer() throws IOException {
        String body = liteBody("json");
        LiteV1Api.Buffered held = new LiteV1Api.Buffered();
        LiteV1Api.Answer whole = held.answer(LiteV1Api.route(LiteV1Planning.API + "query/run", body,
                ConnectionResolver.liteRunner(dir.toString()), LiteV1Api.Models.COMPILED, held));
        assertEquals(200, whole.status(), whole.json());
        assertNull(whole.bytes(), "a JSON answer held whole is its text");
        assertTrue(whole.json().startsWith("{\"shape\":\"RELATION\",\"columns\":[{\"name\":\"id\""), whole.json());
        byte[] expected = whole.body();
        assertTrue(expected.length > 2 * LegendHttpServer.Streamed.HELD, "past the held bytes: " + expected.length);
        for (String version : List.of("HTTP/1.1", "HTTP/1.0")) {
            Http.Response r = Http.post(server.getPort(), "/api/lite/v1/query/run", body, null, version, 60_000);
            assertEquals(200, r.status(), version + ": " + r.text());
            assertFraming(version, expected.length, r);
            java.util.UUID.fromString(r.headers().get(LiteV1Planning.EXECUTION_HEADER.toLowerCase(Locale.ROOT)));
            assertEquals(expected.length, r.length(), version);
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(expected);
            assertEquals(crc.getValue(), r.crc(), version + ": the body is the route's answer in process");
        }
    }

    @Test
    @DisplayName("legend-engine's execute in JSON: chunked over HTTP/1.1, held whole over HTTP/1.0, the route's answer"
            + " in process but for the run's id")
    void legendEnginesJsonAnswer() throws IOException {
        String body = engineBody(QUERY);
        LiteV1Api.Answer whole = com.legend.edge.PureV1Routes.execute(body,
                com.legend.edge.EdgeServer.runner(dir.toString()), LiteV1Api.Models.COMPILED);
        assertEquals(200, whole.status(), whole.json());
        assertNull(whole.bytes(), "a JSON answer held whole is its text");
        byte[] expected = whole.body();
        assertTrue(expected.length > 2 * LegendHttpServer.Streamed.HELD, "past the held bytes: " + expected.length);
        String masked = ids(new String(expected, StandardCharsets.UTF_8));
        for (String version : List.of("HTTP/1.1", "HTTP/1.0")) {
            Http.Response r = Http.post(server.getPort(), "/api/pure/v1/execution/execute", body, null, version,
                    60_000);
            assertEquals(200, r.status(), version + ": " + r.text());
            assertFraming(version, expected.length, r);
            assertEquals(expected.length, r.length(), version);
            assertTrue(r.text().contains("executionTraceID"), r.text());
            // the whole body, read again whole, compared with the run's id masked
            Wire.Answer raw = Wire.sendAs(version, server.getPort(), "POST", "/api/pure/v1/execution/execute", body);
            assertTrue(raw.framing().equals("chunked, whole") || raw.framing().equals("length " + expected.length),
                    version + ": " + raw.framing());
            assertEquals(masked, ids(new String(raw.body(), StandardCharsets.UTF_8)),
                    version + ": the body is the route's answer in process, the run's id masked");
        }
    }

    /** legend-engine's {@code execute} of one column, its run scripted ({@link #failingAfter}). */
    private static final String ONE_COLUMN = "|bench::Row.all()->project(~[id: r|$r.id])->from(bench::M, bench::RT)";

    /** {@code /test/engine?rows=N}: legend-engine's execute ({@link com.legend.edge.PureV1Routes#execute}, the function
     *  the server's own route calls) in JSON, its run scripted to fail after N rows ({@link #failingAfter}). */
    private static final LegendHttpServer.Routes FAILING = new LegendHttpServer.Routes() {
        @Override
        public String prefix() {
            return "/test/engine";
        }

        @Override
        public LiteV1Api.Answer answer(String method, String path, String rawQuery, String body,
                LiteV1Api.Response response) {
            int rows = Integer.parseInt(rawQuery.substring("rows=".length()));
            return com.legend.edge.PureV1Routes.execute(body, failingAfter(rows), LiteV1Api.Models.COMPILED,
                    response);
        }
    };

    /** A run of the query's plan that tells {@code rows} rows of its one column to the route's receiver, in batches of
     *  256 as a run tells them, then fails: the receiver made from the plan, as a run makes it ({@code ProductRun}),
     *  since legend-engine's answer states the plan's statement and columns. */
    private static LiteV1Api.Runner failingAfter(int rows) {
        return (query, runtime, output) -> {
            com.legend.executionplan.ExecutionPlan plan = query.plan(runtime).plan();
            List<com.legend.executionplan.ExecutionPlan.Column> columns =
                    java.util.Objects.requireNonNull(plan.answerColumns(), "the plan states its columns");
            com.legend.result.Batcher b = new com.legend.result.Batcher(columns,
                    output.writerFor(plan, java.util.UUID.randomUUID()));
            b.start();
            for (com.legend.result.Batch batch : com.legend.result.Batch.of(columns,
                    java.util.stream.LongStream.range(0, rows).mapToObj(i -> List.of(i)).toList(), 256)) {
                b.batch(batch);
            }
            throw new com.legend.error.NotImplementedException("the run failed after " + rows + " rows");
        };
    }

    @Test
    @DisplayName("legend-engine's execute in JSON whose run fails while its answer is held is answered over HTTP/1.1 as"
            + " the route's refusal in process, none of the rows sent; one that fails after its first bytes went is cut"
            + " short")
    void legendEnginesFailedRunIsItsRefusalWhileHeldAndCutAfter() throws IOException {
        String body = engineBody(ONE_COLUMN);
        // 300 rows: two batches, of 256 rows and 44, written into the held bytes before the run fails, well within them
        LiteV1Api.Answer refused = com.legend.edge.PureV1Routes.execute(body, failingAfter(300),
                LiteV1Api.Models.COMPILED);
        assertNotEquals(200, refused.status(), refused.json());
        assertTrue(refused.json().contains("the run failed after 300 rows"), refused.json());
        LegendHttpServer failing = Served.on(0, java.net.InetAddress.getLoopbackAddress(),
                LegendHttpServer.Origins.LOOPBACK, null, LegendHttpServer.NO_SOURCES,
                context -> new LegendHttpServer.Mounted(List.of(FAILING), List.of()));
        failing.start();
        try {
            Wire.Answer held = Wire.sendAs("HTTP/1.1", failing.getPort(), "POST", "/test/engine?rows=300", body);
            assertTrue(held.statusLine().startsWith("HTTP/1.1 " + refused.status() + " "), held.statusLine());
            assertEquals("length " + refused.body().length, held.framing(),
                    "the refusal goes whole, its length stated");
            assertEquals(ids(refused.json()), ids(new String(held.body(), StandardCharsets.UTF_8)),
                    "the refusal is the route's in process, the run's id masked");
            // 20,000 rows: past the held bytes before the run fails
            Http.Response cut = Http.post(failing.getPort(), "/test/engine?rows=20000", body, null, "HTTP/1.1",
                    60_000);
            assertEquals(200, cut.status(), "the status went with the answer's first bytes");
            assertEquals("chunked", cut.headers().get("transfer-encoding"));
            assertFalse(cut.complete(), "a cut answer has no terminal chunk");
        } finally {
            failing.stop();
        }
    }

    /** 200,000 rows as objects of a class, each its quotient, a late row's divisor zero: H2 reads a part at a
     *  time, so the first objects have gone when the row is met. */
    private static final String LATE = """
            ###Pure
            Class late4::Row { id: Integer[1]; r: Float[1]; }
            ###Relational
            Database late4::DB ( Table LATE ( ID BIGINT PRIMARY KEY, D BIGINT NOT NULL ) )
            ###Mapping
            Mapping late4::M ( *late4::Row: Relational {
                ~primaryKey ([late4::DB]LATE.ID) ~mainTable [late4::DB]LATE
                id: [late4::DB]LATE.ID, r: divide([late4::DB]LATE.ID, [late4::DB]LATE.D) } )
            ###Connection
            RelationalDatabaseConnection late4::Conn { store: late4::DB; type: H2; specification: LocalH2 {
                testDataSetupSqls: ['DROP TABLE IF EXISTS LATE', 'CREATE TABLE LATE (ID BIGINT NOT NULL PRIMARY KEY, D BIGINT NOT NULL) AS SELECT X, CASE WHEN X = 150000 THEN 0 ELSE 1 END FROM SYSTEM_RANGE(1, 200000)'];
            }; auth: DefaultH2; }
            ###Runtime
            Runtime late4::RT { mappings: [late4::M]; connections: [ late4::DB: [ db: late4::Conn ] ]; }
            """;

    @Test
    @DisplayName("legend-engine's graph fetch in JSON whose database fails after its first objects went is cut with no"
            + " ending of lite's: its text is no JSON value")
    void legendEnginesGraphFetchThatFailsLateIsCut() throws IOException {
        Wire.Answer cut = Wire.send(server.getPort(), "POST", "/api/pure/v1/execution/execute", engineBody(LATE,
                "|late4::Row.all()->graphFetch(#{late4::Row{id,r}}#)->serialize(#{late4::Row{id,r}}#)"
                        + "->from(late4::M, late4::RT)"));
        String text = new String(cut.body(), StandardCharsets.UTF_8);
        assertEquals("HTTP/1.1 200 OK", cut.statusLine(), text);
        assertEquals("chunked, cut", cut.framing());
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () -> Json.parse(text));
        assertFalse(text.contains("\"end\":\"failed\""), text.substring(text.length() - 200));
    }

    @Test
    @DisplayName("a client whose connection fails as its answer is written ends its run as a client gone, its open"
            + " statements cancelled: every streamed answer of both doors, cut at its first byte, inside it and at its"
            + " last")
    void aFailedWriteOfTheAnswerIsTheClientGone() throws IOException {
        LegendHttpServer routes = Call.server(null, dir.toString(), com.legend.edge.EdgeServer.UPSTREAM);
        String lite = "/api/lite/v1/query/run";
        String engine = "/api/pure/v1/execution/execute";
        record Asked(String what, String target, String body) {
        }
        List<String> wrong = new java.util.ArrayList<>();
        for (Asked a : List.of(new Asked("lite's JSON", lite, liteBody("json")),
                new Asked("lite's Arrow", lite, liteBody("arrow")),
                new Asked("legend-engine's JSON", engine, engineBody(QUERY)),
                new Asked("legend-engine's JSON of a relation's print", engine, engineBody(QUERY + "->toString()")),
                new Asked("legend-engine's Arrow", engine + "?serializationFormat=ARROW_IPC", engineBody(QUERY)))) {
            Call.Answered whole = Call.send(routes, "POST", a.target(), a.body());
            assertEquals(Call.Outcome.ENDED, whole.outcome(), a.what() + ": " + whole.thrown());
            int length = whole.body().length;
            assertTrue(length > LegendHttpServer.Streamed.HELD, a.what() + " is past the held bytes: " + length);
            for (int takes : List.of(0, length / 2, length - 1)) {
                java.util.concurrent.atomic.AtomicInteger cancels = new java.util.concurrent.atomic.AtomicInteger();
                Call.Answered cut = Call.sendTaking(takes, routes, a.target(), a.body(), cancels::incrementAndGet);
                String said = String.valueOf(cut.thrown());
                if (cut.outcome() != Call.Outcome.CUT || cancels.get() != 1 || !said.contains("its client is gone")
                        || a.target().equals(lite) && !said.contains("\"kind\":\"gone\"")) {
                    wrong.add(a.what() + ", " + takes + " of " + length + " bytes taken: " + cut.outcome() + ", "
                            + cancels.get() + " cancels, " + said);
                }
            }
        }
        assertEquals(List.of(), wrong);
    }

    /** lite's {@code query/run} request for {@link #QUERY} over the bench's model, in {@code format}. */
    private static String liteBody(String format) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson(QUERY, false)));
        request.put("runtime", "bench::RT");
        request.put("format", format);
        return Json.toCompact(request);
    }

    /** legend-engine's {@code execute} request for {@code query} over the bench's model. */
    private static String engineBody(String query) {
        return engineBody(model, query);
    }

    /** legend-engine's {@code execute} request for {@code query} over {@code code}, a model's text. */
    private static String engineBody(String code, String query) {
        Map<String, Object> text = new LinkedHashMap<>();
        text.put("_type", "text");
        text.put("code", code);
        return "{\"clientVersion\":\"vX_X_X\",\"function\":"
                + com.legend.edge.PureV1Routes.grammarToJsonLambda(query, false).json() + ",\"model\":"
                + Json.toCompact(text) + ",\"context\":{\"_type\":\"BaseExecutionContext\"}}";
    }

    /** Chunked over HTTP/1.1, whole and complete; held whole with its length over HTTP/1.0; JSON either way. */
    private static void assertFraming(String version, long length, Http.Response r) {
        assertEquals("application/json", r.headers().get("content-type"), version);
        assertTrue(r.complete(), version + ": whole");
        if (version.equals("HTTP/1.1")) {
            assertEquals("chunked", r.headers().get("transfer-encoding"), version);
        } else {
            assertEquals(String.valueOf(length), r.headers().get("content-length"), version);
            assertNull(r.headers().get("transfer-encoding"), version);
        }
    }

    /** {@code text} with every UUID masked. */
    private static String ids(String text) {
        return text.replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "<id>");
    }
}
