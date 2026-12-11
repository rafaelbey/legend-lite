// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE STREAMED-JSON SPIKE'S CAPPED HEAP (scratch only, never lands): R4 of docs/records/json-stream-spike-2026-12-11/
 * README.md. lite's {@code query/run} in JSON for {@link #ROWS} bench rows, asked of the server over a socket in a JVM
 * whose heap is 256 MB ({@code //core:json_stream_spike_heap_test}), the client keeping nothing; then the old route in
 * process, for contrast.
 */
@Tag("perf")
final class JsonStreamSpikeHeapTest {

    private static final int ROWS = 2_000_000;

    @Test
    void theStreamedAnswerFitsTheCappedHeap() throws Exception {
        Path dir = Files.createTempDirectory("json-spike-heap");
        LegendHttpServer server = null;
        try {
            Path database = dir.resolve("bench.duckdb");
            ArrowScorecardTest.generate(database, ROWS);
            String body = ArrowScorecardTest.Bench.request(ArrowScorecardTest.Bench.model(database))
                    .replace("\"format\":\"arrow\"", "\"format\":\"json\"");
            assertTrue(body.contains("\"format\":\"json\""), body);
            server = new LegendHttpServer(0, java.net.InetAddress.getLoopbackAddress(),
                    LegendHttpServer.Origins.LOOPBACK, null, dir.toString());
            server.start();
            boolean passed;
            String why;
            try {
                Http.Response r = Http.post(server.getPort(), "/api/lite/v1/query/run", body, null, "HTTP/1.1", 120_000);
                passed = r.status() == 200 && r.complete();
                why = "status " + r.status() + ", " + r.length() + " bytes, " + (r.complete() ? "whole" : "cut short")
                        + ", framing " + r.headers().getOrDefault("transfer-encoding", "length") + ", in a "
                        + (Runtime.getRuntime().maxMemory() >> 20) + " MB heap";
            } catch (java.io.IOException e) {
                passed = false;
                why = "no whole answer: " + e;
            }
            System.out.println("[json-spike] R4 streamed: " + (passed ? "PASS" : "FAIL") + ", " + ROWS + " rows, " + why);
            String contrast;
            try {
                LiteV1Api.Buffered whole = new LiteV1Api.Buffered();
                LiteV1Api.Answer a = whole.answer(LiteV1Planning.queryRunWhole(body,
                        ConnectionResolver.liteRunner(dir.toString()), LiteV1Api.Models.COMPILED, whole));
                contrast = "status " + a.status() + ", " + a.body().length + " bytes";
            } catch (OutOfMemoryError e) {
                contrast = "out of memory: " + e.getMessage();
            }
            System.out.println("[json-spike] R4 the old route in process, for contrast: " + contrast);
            assertTrue(passed, why);
        } finally {
            if (server != null) {
                server.stop();
            }
            try (var files = Files.walk(dir)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }
}
