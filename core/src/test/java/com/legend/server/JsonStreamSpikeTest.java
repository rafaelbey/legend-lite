// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.ExecutionPlan.Column;
import com.legend.executionplan.ExecutionPlan.TdsResult.Shape;
import com.legend.json.Json;
import com.legend.result.Batcher;
import com.legend.result.ResultSink;
import com.legend.result.SpikeShadow;
import com.legend.result.TypedRowsWriter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE STREAMED-JSON SPIKE (scratch only, never lands): the rows of docs/records/json-stream-spike-2026-12-11/README.md,
 * R1 (a, b), R2 (a, b), R3 and R5. Each line it prints starts {@code [json-spike]}.
 */
@Tag("perf")
final class JsonStreamSpikeTest {

    private static final int BENCH_ROWS = 100_000;
    private static Path dir;
    private static String bench;
    private static String kinds;
    private static LegendHttpServer server;

    @BeforeAll
    static void setUp() throws Exception {
        dir = Files.createTempDirectory("json-spike");
        Path database = dir.resolve("bench.duckdb");
        ArrowScorecardTest.generate(database, BENCH_ROWS);
        bench = ArrowScorecardTest.Bench.model(database);
        Path k = dir.resolve("kinds.duckdb");
        try (Connection c = com.legend.testbackend.TestBackends.platformFile(k); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE K (ID INTEGER, I BIGINT, DEC DECIMAL(20,3), F DOUBLE, S VARCHAR, B BOOLEAN, D DATE,"
                    + " TS TIMESTAMP)");
            s.execute("INSERT INTO K VALUES"
                    + " (1, 9223372036854775807, 2.500, 1.0, 'say \"hi\" \\ back/slash', true, DATE '2024-01-02',"
                    + "  TIMESTAMP '2024-01-02 10:30:00.5'),"
                    + " (2, -9223372036854775808, -0.000, -0.0, chr(9) || 'tab' || chr(10) || 'nl' || chr(1) || chr(127)"
                    + "  || ' ü 日本 😀  ', false, DATE '1970-01-01', TIMESTAMP '1970-01-01 00:00:00'),"
                    + " (3, 0, 123456789012345.678, 'NaN'::DOUBLE, '', true, DATE '2000-02-29',"
                    + "  TIMESTAMP '2000-02-29 23:59:59.999999'),"
                    + " (4, NULL, NULL, NULL, NULL, NULL, NULL, NULL),"
                    + " (5, 1, 1, 'Infinity'::DOUBLE, 'x', false, DATE '2024-12-31', TIMESTAMP '2024-12-31 00:00:00'),"
                    + " (6, 2, 0.001, '-Infinity'::DOUBLE, 'y', true, DATE '2024-06-15', TIMESTAMP '2024-06-15 12:00:00'),"
                    + " (7, 3, 1000000, 1e15, 'z', false, DATE '2024-06-16', TIMESTAMP '2024-06-16 12:00:00'),"
                    + " (8, 4, 7.000, 2.5e-7, '0', true, DATE '2024-06-17', TIMESTAMP '2024-06-17 12:00:00'),"
                    + " (9, 5, 0.100, 123456789123456789.99, 'w', false, DATE '2024-06-18', TIMESTAMP '2024-06-18 12:00:00')");
        }
        kinds = """
                ###Relational
                Database spike::DB ( Table K (ID INTEGER PRIMARY KEY, I BIGINT, DEC DECIMAL(20,3), F DOUBLE, S VARCHAR(200), B BIT, D DATE, TS TIMESTAMP) )
                ###Connection
                RelationalDatabaseConnection spike::Conn { store: spike::DB; type: DuckDB; specification: DuckDB { path: '%s'; }; auth: Test; }
                ###Runtime
                Runtime spike::RT { mappings: [ ]; connections: [ spike::DB: [ db: spike::Conn ] ]; }
                """.formatted(k.toString().replace("\\", "/"));
        server = new LegendHttpServer(0, InetAddress.getLoopbackAddress(), LegendHttpServer.Origins.LOOPBACK, null,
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

    // ---- R1 (a): lite's query/run, the old route against the streamed, in process --------------------------------

    @Test
    void r1a_liteRoute() throws Exception {
        LiteV1Planning.Runner runner = ConnectionResolver.liteRunner(dir.toString());
        String trading = resource("upstream-api/query-app/trading.pure");
        Map<String, String[]> cases = new LinkedHashMap<>();
        cases.put("every kind", new String[] {kinds, "|#>{spike::DB.K}#->sort(~ID->ascending())->from(spike::RT)",
                "spike::RT"});
        cases.put("no row", new String[] {kinds, "|#>{spike::DB.K}#->filter(r|$r.ID > 100)->from(spike::RT)",
                "spike::RT"});
        cases.put("a value", new String[] {kinds, "|#>{spike::DB.K}#->size()->from(spike::RT)", "spike::RT"});
        cases.put("values", new String[] {kinds,
                "|#>{spike::DB.K}#->sort(~ID->ascending())->map(r|$r.S)->from(spike::RT)", "spike::RT"});
        cases.put("decimals", new String[] {kinds,
                "|#>{spike::DB.K}#->sort(~ID->ascending())->map(r|$r.DEC)->from(spike::RT)", "spike::RT"});
        cases.put("a folded constant", new String[] {kinds, "|'abc'->from(spike::RT)", "spike::RT"});
        cases.put("a computed column", new String[] {kinds, "|#>{spike::DB.K}#->sort(~ID->ascending())"
                + "->extend(~[half: r|$r.DEC->toOne() / 2, pi: r|3.14159d, n: r|$r.ID->toOne() * 1000000000000])"
                + "->select(~[ID, half, pi, n])->from(spike::RT)", "spike::RT"});
        cases.put("bench, 1000 rows", new String[] {bench, "|bench::Row.all()->project(~[id: r|$r.id, name: r|$r.name,"
                + " amount: r|$r.amount, ts: r|$r.ts, bucket: r|$r.bucket])->sort(~id->ascending())->limit(1000)"
                + "->from(bench::M, bench::RT)", "bench::RT"});
        cases.put("a graph fetch, many", new String[] {trading, "|demo::trading::Trade.all()->graphFetch(#{demo::trading"
                + "::Trade{tradeId}}#)->serialize(#{demo::trading::Trade{tradeId}}#)->from(demo::trading::TradingMapping,"
                + " demo::trading::H2Runtime)", "demo::trading::H2Runtime"});
        cases.put("a graph fetch, none", new String[] {trading, "|demo::trading::Trade.all()->filter(x|$x.tradeId == 99)"
                + "->graphFetch(#{demo::trading::Trade{tradeId}}#)->serialize(#{demo::trading::Trade{tradeId}}#)"
                + "->from(demo::trading::TradingMapping, demo::trading::H2Runtime)", "demo::trading::H2Runtime"});
        cases.put("refused", new String[] {kinds, "|#>{spike::DB.K}#->select(~[NOPE])->from(spike::RT)", "spike::RT"});
        int same = 0;
        List<String> differ = new ArrayList<>();
        for (Map.Entry<String, String[]> c : cases.entrySet()) {
            String body = liteRequest(c.getValue()[0], c.getValue()[1], c.getValue()[2]);
            LiteV1Api.Buffered a = new LiteV1Api.Buffered();
            LiteV1Api.Answer old = a.answer(LiteV1Planning.queryRunWhole(body, runner, LiteV1Api.Models.COMPILED, a));
            LiteV1Api.Buffered b = new LiteV1Api.Buffered();
            LiteV1Api.Answer streamed = b.answer(LiteV1Planning.queryRun(body, runner, LiteV1Api.Models.COMPILED, b));
            boolean equal = old.status() == streamed.status() && old.contentType().equals(streamed.contentType())
                    && old.json().equals(streamed.json()) && old.headers().keySet().equals(streamed.headers().keySet())
                    && old.bytes() == null && streamed.bytes() == null;
            System.out.println("[json-spike] R1a " + c.getKey() + ": status " + old.status() + "/" + streamed.status()
                    + ", " + old.json().length() + " chars, " + (equal ? "IDENTICAL" : "DIFFERENT") + " :: "
                    + head(streamed.json()));
            if (equal) {
                same++;
            } else {
                differ.add(c.getKey() + "\n  old:      " + head(old.json()) + " " + old.headers() + "\n  streamed: "
                        + head(streamed.json()) + " " + streamed.headers());
            }
        }
        System.out.println("[json-spike] R1a " + same + " of " + cases.size() + " identical");
        assertTrue(differ.isEmpty(), String.join("\n", differ));
    }

    // ---- R1 (a): the writer against today's build, every cell kind ------------------------------------------------

    @Test
    void r1a_everyCellKind() throws Exception {
        List<Column> columns = List.of(
                col("I", "Integer", "BIGINT"), col("DEC", "Decimal", "DECIMAL(20,3)"), col("F", "Float", "DOUBLE"),
                col("S", "String", "VARCHAR"), col("B", "Boolean", "BOOLEAN"), col("D", "StrictDate", "DATE",
                        ExecutionPlan.Precision.DAY),
                col("TS", "DateTime", "TIMESTAMP", ExecutionPlan.Precision.INSTANT),
                col("T", "StrictTime", "TIME"), col("a \"q\" \\ \n name", "String", "VARCHAR"),
                many("L", "Decimal", "DECIMAL(10,2)[]"), many("LI", "Integer", "BIGINT[]"),
                col("P", "meta::pure::functions::collection::Pair<Integer, Decimal>", "STRUCT<first BIGINT, second DECIMAL>"),
                col("O", "model::Thing", "STRUCT<amount DECIMAL>"));
        Map<String, Object> thing = new LinkedHashMap<>();
        thing.put("amount", new BigDecimal("1.50"));
        thing.put("f", 1.0);
        thing.put("__id", "o1");
        List<List<?>> rows = List.of(
                Arrays.asList(9223372036854775807L, new BigDecimal("2.500"), 1.0, "say \"hi\" \\ / \u0001 ü 日本 😀",
                        true, date("2024-01-02"), date("2024-01-02T10:30:00.5"), time("10:30:00"), "x",
                        List.of(new BigDecimal("1.50"), new BigDecimal("2")), List.of(1L, 2L),
                        Map.of("first", 1L, "second", new BigDecimal("3.10")), thing),
                Arrays.asList(new BigInteger("170141183460469231731687303715884105727"), new BigDecimal("-0.000"),
                        -0.0, "", false, date("1970-01-01"), date("1970-01-01T00:00:00"), time("00:00:00"), "",
                        List.of(), List.of(), Map.of("first", 0L, "second", new BigDecimal("0")), Map.of()),
                Arrays.asList(-1L, new BigDecimal("1E+3"), Double.NaN, "\t\n\r", true, null, null, null, null, null,
                        null, null, null),
                Arrays.asList(0L, new BigDecimal("0.001"), Double.POSITIVE_INFINITY, "a", null, null, null, null, null,
                        null, null, null, null),
                Arrays.asList(null, null, Double.NEGATIVE_INFINITY, null, null, null, null, null, null, null, null,
                        null, null),
                Arrays.asList(1L, new BigDecimal("123456789012345678901234567890.123"), 1e15, "b", null, null, null,
                        null, null, null, null, null, null),
                Arrays.asList(2L, new BigDecimal("7"), 2.5e-7, "c", null, null, null, null, null, null, null, null,
                        null),
                Arrays.asList(3L, new BigDecimal("0.1"), 123456789123456789.99, "d", null, null, null, null, null,
                        null, null, null, null),
                Arrays.asList(4L, new BigDecimal("5"), 1.0e-4, "\"x\"", null, null, null, null, null, null, null, null,
                        null),
                Arrays.asList(5L, new BigDecimal("5"), "a text under a Float column", "e", null, null, null, null,
                        null, null, null, null, null));
        List<String> differ = new ArrayList<>();
        int compared = 0;
        for (Shape shape : Shape.values()) {
            for (int capacity : new int[] {1, 2, 1024}) {
                for (int n : new int[] {0, 1, rows.size()}) {
                    String old = whole(shape, columns, rows.subList(0, n), capacity);
                    String streamed = streamed(shape, columns, rows.subList(0, n), capacity);
                    compared++;
                    if (!old.equals(streamed)) {
                        differ.add(shape + " capacity " + capacity + " rows " + n + "\n  old:      " + old
                                + "\n  streamed: " + streamed);
                    }
                }
            }
        }
        // one row at a time, each kind alone, so a refusal of one kind does not hide another's spelling
        for (int i = 0; i < columns.size(); i++) {
            for (List<?> r : rows) {
                List<Column> one = List.of(columns.get(i));
                List<List<?>> cell = List.of(Arrays.asList(r.get(i)));
                String old = whole(Shape.RELATION, one, cell, 1);
                String streamed = streamed(Shape.RELATION, one, cell, 1);
                compared++;
                if (!old.equals(streamed)) {
                    differ.add(columns.get(i).name() + " " + r.get(i) + "\n  old:      " + old + "\n  streamed: "
                            + streamed);
                }
            }
        }
        System.out.println("[json-spike] R1a cell kinds: " + compared + " compared, " + differ.size() + " different;"
                + " the sample: " + streamed(Shape.RELATION, columns, rows.subList(0, 2), 1024));
        assertTrue(differ.isEmpty(), String.join("\n", differ));
    }

    /** Today's build of the typed rows, or its refusal. */
    private static String whole(Shape shape, List<Column> columns, List<List<?>> rows, int capacity) {
        SpikeShadow.Answered a = new SpikeShadow.Answered();
        a.answers(com.legend.result.Answer.unstated(shape, java.util.UUID.randomUUID()));
        try {
            feed(a, columns, rows, capacity);
            return a.json();
        } catch (RuntimeException | IOException e) {
            return "THREW " + e;
        }
    }

    /** The streaming writer's text, or its refusal. */
    private static String streamed(Shape shape, List<Column> columns, List<List<?>> rows, int capacity) {
        StringWriter out = new StringWriter();
        try {
            feed(new TypedRowsWriter(out, shape), columns, rows, capacity);
            return out.toString();
        } catch (RuntimeException | IOException e) {
            return "THREW " + e;
        }
    }

    private static void feed(ResultSink sink, List<Column> columns, List<List<?>> rows, int capacity)
            throws IOException {
        Batcher b = new Batcher(columns, sink, capacity);
        b.start();
        for (List<?> r : rows) {
            b.row(r);
        }
        b.end();
    }

    private static final ExecutionPlan.Multiplicity ONE = new ExecutionPlan.Multiplicity(1, 1);

    private static Column col(String name, String type, String slot) {
        return new Column(name, type, ONE, slot, null, null);
    }

    private static Column col(String name, String type, String slot, ExecutionPlan.Precision precision) {
        return new Column(name, type, ONE, slot, null, precision);
    }

    private static Column many(String name, String type, String slot) {
        return new Column(name, type, new ExecutionPlan.Multiplicity(0, null), slot, null, null);
    }

    private static com.legend.values.PureDateLiteral date(String text) {
        return com.legend.values.PureDateLiteral.parse(text);
    }

    private static com.legend.values.PureTimeLiteral time(String text) {
        return com.legend.values.PureTimeLiteral.parse(text);
    }

    // ---- R1 (b): over HTTP, large, against the old route in process -------------------------------------------------

    @Test
    void r1b_liteOverHttp() throws Exception {
        String body = liteRequest(bench, "|bench::Row.all()->project(~[id: r|$r.id, name: r|$r.name,"
                + " amount: r|$r.amount, ts: r|$r.ts, bucket: r|$r.bucket])->sort(~id->ascending())"
                + "->from(bench::M, bench::RT)", "bench::RT");
        LiteV1Api.Buffered a = new LiteV1Api.Buffered();
        LiteV1Api.Answer old = a.answer(LiteV1Planning.queryRunWhole(body,
                ConnectionResolver.liteRunner(dir.toString()), LiteV1Api.Models.COMPILED, a));
        byte[] expected = old.body();
        String small = liteRequest(kinds, "|#>{spike::DB.K}#->sort(~ID->ascending())->from(spike::RT)", "spike::RT");
        LiteV1Api.Buffered s = new LiteV1Api.Buffered();
        byte[] smallExpected = s.answer(LiteV1Planning.queryRunWhole(small,
                ConnectionResolver.liteRunner(dir.toString()), LiteV1Api.Models.COMPILED, s)).body();
        List<String> differ = new ArrayList<>();
        for (String version : List.of("HTTP/1.1", "HTTP/1.0")) {
            Whole r = post(server.getPort(), "/api/lite/v1/query/run", body, version);
            boolean ok = r.status == 200 && r.complete && Arrays.equals(expected, r.body)
                    && "application/json".equals(r.headers.get("content-type"))
                    && r.headers.containsKey(LiteV1Planning.EXECUTION_HEADER.toLowerCase(Locale.ROOT));
            System.out.println("[json-spike] R1b " + version + " large: " + r.body.length + " bytes (old "
                    + expected.length + "), framing " + framing(r) + ", " + (ok ? "IDENTICAL" : "DIFFERENT"));
            if (!ok) {
                differ.add(version + " large " + r.status + " " + r.headers + " " + head(new String(r.body,
                        StandardCharsets.UTF_8)));
            }
            Whole t = post(server.getPort(), "/api/lite/v1/query/run", small, version);
            boolean tok = t.status == 200 && t.complete && Arrays.equals(smallExpected, t.body);
            System.out.println("[json-spike] R1b " + version + " small: " + t.body.length + " bytes, framing "
                    + framing(t) + ", " + (tok ? "IDENTICAL" : "DIFFERENT"));
            if (!tok) {
                differ.add(version + " small " + t.status + " " + t.headers);
            }
        }
        assertTrue(expected.length > 64 * 1024, "the large answer is larger than the server's hold");
        assertTrue(differ.isEmpty(), String.join("\n", differ));
    }

    // ---- R2 (a): legend-engine's execute, the old route against the streamed, in process ---------------------------

    @Test
    void r2a_engineRoute() throws Exception {
        LiteV1Api.Runner runner = com.legend.edge.EdgeServer.runner(dir.toString());
        String trades = resource("upstream-api/trades-h2.pure");
        String trading = resource("upstream-api/query-app/trading.pure");
        String t = "#>{trades::h2::DB.TRADES_SCHEMA.TRADES}#";
        List<String[]> cases = new ArrayList<>();
        cases.add(new String[] {"a relation", trades, "|" + t + "->select(~[year, region])->limit(20)->from(trades::h2::RT)"});
        cases.add(new String[] {"a relation, no row", trades,
                "|" + t + "->select(~[year, region])->filter(r|$r.year == 1)->from(trades::h2::RT)"});
        cases.add(new String[] {"a value", trades, "|" + t + "->size()->from(trades::h2::RT)"});
        cases.add(new String[] {"values", trades, "|" + t + "->limit(2)->map(r|$r.region)->from(trades::h2::RT)"});
        cases.add(new String[] {"a folded constant", trades, "|'abc'->from(trades::h2::RT)"});
        cases.add(new String[] {"a folded Boolean", trades, "|true->from(trades::h2::RT)"});
        cases.add(new String[] {"a print", trades,
                "|" + t + "->select(~[year, region])->limit(2)->from(trades::h2::RT)->toString()"});
        cases.add(new String[] {"refused before its first byte", trades,
                "|" + t + "->select(~[year, region])->limit(2)->from(trades::h2::RT)->toString(true)"});
        cases.add(new String[] {"bench, 1000 rows", bench, "|bench::Row.all()->project(~[id: r|$r.id, name: r|$r.name,"
                + " amount: r|$r.amount, ts: r|$r.ts, bucket: r|$r.bucket])->sort(~id->ascending())->limit(1000)"
                + "->from(bench::M, bench::RT)"});
        Json.Arr fetches = (Json.Arr) Json.parse(resource("upstream-api/query-app/graph-fetch-execute.json"));
        int i = 0;
        for (Json.Node n : fetches.items()) {
            cases.add(new String[] {"a graph fetch " + (++i), trading, ((Json.Obj) n).getString("query")});
        }
        int same = 0;
        List<String> differ = new ArrayList<>();
        for (String[] c : cases) {
            String body = engineRequest(c[1], c[2]);
            LiteV1Api.Answer old = com.legend.edge.PureV1Routes.executeWhole(body, runner, LiteV1Api.Models.COMPILED);
            LiteV1Api.Answer streamed = com.legend.edge.PureV1Routes.execute(body, runner, LiteV1Api.Models.COMPILED);
            boolean equal = old.status() == streamed.status() && old.contentType().equals(streamed.contentType())
                    && ids(old.json()).equals(ids(streamed.json())) && old.headers().equals(streamed.headers())
                    && streamed.bytes() == null;
            System.out.println("[json-spike] R2a " + c[0] + ": status " + old.status() + "/" + streamed.status() + ", "
                    + old.json().length() + " chars, " + (equal ? "IDENTICAL" : "DIFFERENT") + " :: "
                    + head(streamed.json()));
            if (equal) {
                same++;
            } else {
                differ.add(c[0] + "\n  old:      " + head(old.json()) + "\n  streamed: " + head(streamed.json()));
            }
        }
        System.out.println("[json-spike] R2a " + same + " of " + cases.size() + " identical (the run's id masked)");
        assertTrue(differ.isEmpty(), String.join("\n", differ));
    }

    // ---- R2 (b): legend-engine's execute over HTTP, large ------------------------------------------------------------

    @Test
    void r2b_engineOverHttp() throws Exception {
        String body = engineRequest(bench, "|bench::Row.all()->project(~[id: r|$r.id, name: r|$r.name,"
                + " amount: r|$r.amount, ts: r|$r.ts, bucket: r|$r.bucket])->sort(~id->ascending())"
                + "->from(bench::M, bench::RT)");
        LiteV1Api.Answer old = com.legend.edge.PureV1Routes.executeWhole(body,
                com.legend.edge.EdgeServer.runner(dir.toString()), LiteV1Api.Models.COMPILED);
        assertEquals(200, old.status(), head(old.json()));
        String expected = ids(old.json());
        List<String> differ = new ArrayList<>();
        for (String version : List.of("HTTP/1.1", "HTTP/1.0")) {
            Whole r = post(server.getPort(), "/api/pure/v1/execution/execute", body, version);
            String got = ids(new String(r.body, StandardCharsets.UTF_8));
            boolean ok = r.status == 200 && r.complete && expected.equals(got)
                    && old.body().length == r.body.length
                    && "application/json".equals(r.headers.get("content-type"));
            System.out.println("[json-spike] R2b " + version + ": " + r.body.length + " bytes (old " + old.body().length
                    + "), framing " + framing(r) + ", " + (ok ? "IDENTICAL" : "DIFFERENT") + " (the run's id masked)");
            if (!ok) {
                differ.add(version + " " + r.status + " " + r.headers + " " + head(got));
            }
        }
        assertTrue(old.body().length > 64 * 1024, "the large answer is larger than the server's hold");
        assertTrue(differ.isEmpty(), String.join("\n", differ));
    }

    // ---- R3: allocation per row ---------------------------------------------------------------------------------------

    @Test
    void r3_allocation() throws Exception {
        SpikeShadow.on = false;
        try {
            String lite = liteRequest(bench, "|bench::Row.all()->project(~[id: r|$r.id, name: r|$r.name,"
                    + " amount: r|$r.amount, ts: r|$r.ts, bucket: r|$r.bucket])->sort(~id->ascending())"
                    + "->from(bench::M, bench::RT)", "bench::RT");
            String engine = engineRequest(bench, "|bench::Row.all()->project(~[id: r|$r.id, name: r|$r.name,"
                    + " amount: r|$r.amount, ts: r|$r.ts, bucket: r|$r.bucket])->sort(~id->ascending())"
                    + "->from(bench::M, bench::RT)");
            LiteV1Planning.Runner liteRunner = ConnectionResolver.liteRunner(dir.toString());
            LiteV1Api.Runner engineRunner = com.legend.edge.EdgeServer.runner(dir.toString());
            long[] liteWhole = measure(() -> {
                LiteV1Api.Buffered a = new LiteV1Api.Buffered();
                return a.answer(LiteV1Planning.queryRunWhole(lite, liteRunner, LiteV1Api.Models.COMPILED, a)).body()
                        .length;
            });
            long[] liteStreamed = measure(() -> {
                ArrowScorecardTest.Counting sink = new ArrowScorecardTest.Counting();
                LiteV1Api.Answer a = LiteV1Planning.queryRun(lite, liteRunner, LiteV1Api.Models.COMPILED, to(sink));
                assertEquals(200, a.status(), a.json());
                return sink.count;
            });
            long[] engineWhole = measure(() -> com.legend.edge.PureV1Routes.executeWhole(engine, engineRunner,
                    LiteV1Api.Models.COMPILED).body().length);
            long[] engineStreamed = measure(() -> {
                ArrowScorecardTest.Counting sink = new ArrowScorecardTest.Counting();
                LiteV1Api.Answer a = com.legend.edge.PureV1Routes.execute(engine, engineRunner,
                        LiteV1Api.Models.COMPILED, to(sink));
                assertEquals(200, a.status(), a.json());
                return sink.count;
            });
            report("lite query/run json", liteWhole, liteStreamed);
            report("legend-engine execute json", engineWhole, engineStreamed);
            assertTrue(liteStreamed[0] <= liteWhole[0], "lite's streamed answer allocates more than its whole build");
            assertTrue(engineStreamed[0] <= engineWhole[0], "legend-engine's streamed answer allocates more than its"
                    + " whole build");
        } finally {
            SpikeShadow.on = true;
        }
    }

    private static void report(String what, long[] whole, long[] streamed) {
        System.out.println("[json-spike] R3 " + what + ": whole " + whole[0] / BENCH_ROWS + " bytes/row, "
                + whole[0] * 100 / whole[1] + " x100/answer byte (" + whole[1] + " answer bytes); streamed "
                + streamed[0] / BENCH_ROWS + " bytes/row, " + streamed[0] * 100 / streamed[1]
                + " x100/answer byte (" + streamed[1] + " answer bytes)");
    }

    @FunctionalInterface
    private interface Call {
        long run() throws Exception;
    }

    /** The heap this thread allocates for one call, the median of three after two warm-up calls, and the answer's
     *  length: {@code [allocated, answer bytes]}. */
    private static long[] measure(Call call) throws Exception {
        for (int i = 0; i < 2; i++) {
            call.run();
        }
        long[] allocated = new long[3];
        long bytes = 0;
        for (int i = 0; i < 3; i++) {
            long before = ArrowScorecardTest.Bench.allocatedHere();
            bytes = call.run();
            allocated[i] = ArrowScorecardTest.Bench.allocatedHere() - before;
        }
        return new long[] {ArrowScorecardTest.median(allocated), bytes};
    }

    private static LiteV1Api.Response to(OutputStream sink) {
        return new LiteV1Api.Response() {
            @Override
            public OutputStream open(String contentType, Map<String, String> headers) {
                return sink;
            }
        };
    }

    // ---- R5: CSV ------------------------------------------------------------------------------------------------------

    @Test
    void r5_csvWritesEachBatchAsItArrives() throws Exception {
        StringWriter out = new StringWriter();
        com.legend.result.CsvWriter csv = new com.legend.result.CsvWriter(out, Shape.RELATION);
        List<Column> columns = List.of(col("ID", "Integer", "BIGINT"), col("S", "String", "VARCHAR"));
        Batcher b = new Batcher(columns, csv, 2);
        b.start();
        b.row(List.of(1L, "a"));
        b.row(List.of(2L, "b"));
        String afterOneBatch = out.toString();
        b.row(List.of(3L, "c"));
        b.end();
        System.out.println("[json-spike] R5 after one batch, before the end: " + Json.toCompact(afterOneBatch)
                + "; whole: " + Json.toCompact(out.toString()));
        assertEquals("ID,S\r\n1,a\r\n2,b\r\n", afterOneBatch);
    }

    // ---- helpers --------------------------------------------------------------------------------------------------

    private static String liteRequest(String model, String query, String runtime) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson(query, false)));
        request.put("runtime", runtime);
        request.put("format", "json");
        return Json.toCompact(request);
    }

    private static String engineRequest(String model, String query) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("_type", "text");
        m.put("code", model);
        return "{\"clientVersion\":\"vX_X_X\",\"function\":"
                + com.legend.edge.PureV1Routes.grammarToJsonLambda(query, false).json() + ",\"model\":"
                + Json.toCompact(m) + ",\"context\":{\"_type\":\"BaseExecutionContext\"}}";
    }

    /** {@code text} with every run's id masked: an answer's activity names its run, one id a run. */
    private static String ids(String text) {
        return text.replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "<run>");
    }

    private static String head(String text) {
        return text.length() <= 240 ? text : text.substring(0, 240) + "...";
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = JsonStreamSpikeTest.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("no resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String framing(Whole r) {
        return "chunked".equalsIgnoreCase(r.headers.get("transfer-encoding")) ? "chunked"
                : r.headers.containsKey("content-length") ? "content-length " + r.headers.get("content-length")
                : "to the close";
    }

    /** An answer read whole: its status, headers, body and whether it ended as its framing says. */
    record Whole(int status, Map<String, String> headers, byte[] body, boolean complete) {
    }

    /** POST {@code body} as {@code version}, the answer read whole (chunked, a stated length, or to the close). */
    static Whole post(int port, String path, String body, String version) throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(300_000);
            OutputStream out = socket.getOutputStream();
            out.write(("POST " + path + " " + version + "\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\n"
                    + "Content-Length: " + payload.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.write(payload);
            out.flush();
            InputStream in = new BufferedInputStream(socket.getInputStream(), 1 << 16);
            String status = line(in);
            Map<String, String> headers = new LinkedHashMap<>();
            for (String h = line(in); h != null && !h.isEmpty(); h = line(in)) {
                int colon = h.indexOf(':');
                headers.put(h.substring(0, colon).trim().toLowerCase(Locale.ROOT), h.substring(colon + 1).trim());
            }
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            boolean complete;
            if ("chunked".equalsIgnoreCase(headers.get("transfer-encoding"))) {
                complete = false;
                while (true) {
                    String size = line(in);
                    if (size == null) {
                        break;
                    }
                    int n = Integer.parseInt(size.split(";")[0].trim(), 16);
                    if (n == 0) {
                        complete = true;
                        break;
                    }
                    byte[] chunk = in.readNBytes(n);
                    b.write(chunk);
                    if (chunk.length != n || line(in) == null) {
                        break;
                    }
                }
            } else if (headers.containsKey("content-length")) {
                int n = Integer.parseInt(headers.get("content-length"));
                byte[] all = in.readNBytes(n);
                b.write(all);
                complete = all.length == n;
            } else {
                b.write(in.readAllBytes());
                complete = true;
            }
            return new Whole(Integer.parseInt(status.split(" ")[1]), headers, b.toByteArray(), complete);
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                int end = s.length();
                return end > 0 && s.charAt(end - 1) == '\r' ? s.substring(0, end - 1) : s.toString();
            }
            s.append((char) c);
        }
        return s.length() == 0 ? null : s.toString();
    }
}
