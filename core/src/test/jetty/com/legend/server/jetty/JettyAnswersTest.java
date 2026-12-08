// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server.jetty;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.junit.jupiter.api.Test;

/** SPIKE S4's jar route (measure only, never landed): Jetty runs in a test JVM, so the classpath guard sees it there. */
class JettyAnswersTest {
    @Test
    void anOffHeapAnswerIsServedWholeAndChunked() throws Exception {
        byte[] bytes = new byte[300_000];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (i * 31);
        }
        ByteBuffer answer = ByteBuffer.allocateDirect(bytes.length).put(bytes).flip();
        Server server = JettyAnswers.serve(answer);
        try {
            int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
            HttpResponse<byte[]> got = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, got.statusCode());
            assertEquals("chunked", got.headers().firstValue("Transfer-Encoding").orElse(""));
            assertArrayEquals(bytes, got.body());
        } finally {
            server.stop();
        }
    }
}
