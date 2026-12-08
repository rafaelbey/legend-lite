// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server.jetty;

import java.nio.ByteBuffer;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.Blocker;
import org.eclipse.jetty.util.Callback;

/**
 * SPIKE S4's JAR ROUTE (docs/ARROW_DATA_PATH_PLAN_2026_12_06.md, P1; measure only, on the spike branch alone, never
 * landed): the smallest library that uses a Jetty 12 core {@link Handler}, wired into {@code //core:server} so the
 * guards see Jetty's five jars where a shipped server would carry them. It writes an off-heap buffer's slices to the
 * response, each write waited for (back pressure).
 */
public final class JettyAnswers extends Handler.Abstract {
    private final ByteBuffer answer;

    public JettyAnswers(ByteBuffer answer) {
        this.answer = answer;
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {
        response.setStatus(200);
        response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/vnd.apache.arrow.stream");
        int size = answer.capacity();
        for (int at = 0; at < size; ) {
            int n = Math.min(64 * 1024, size - at);
            try (Blocker.Callback written = Blocker.callback()) {
                response.write(at + n == size, answer.slice(at, n), written);
                written.block();
            }
            at += n;
        }
        callback.succeeded();
        return true;
    }

    /** A server on a loopback port the system chooses, answering {@code answer}; started. */
    public static Server serve(ByteBuffer answer) throws Exception {
        Server server = new Server();
        ServerConnector connector = new ServerConnector(server);
        connector.setHost("127.0.0.1");
        connector.setPort(0);
        server.addConnector(connector);
        server.setHandler(new JettyAnswers(answer));
        server.start();
        return server;
    }
}
