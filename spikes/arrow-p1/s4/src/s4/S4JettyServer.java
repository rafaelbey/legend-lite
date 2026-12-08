// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package s4;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.Blocker;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.IteratingCallback;
import org.eclipse.jetty.util.thread.QueuedThreadPool;

/**
 * Spike S4, server (b): a Jetty 12 core {@link Handler} (no servlets) writing views of the off-heap payload to the
 * response, chunked (no length stated), with no copy to the heap. Back pressure is honoured: the next slice is written
 * only once the last one's callback succeeded.
 *
 * <p>Modes:
 * <ul>
 *   <li>{@code jetty}: 64 KiB slices, each {@code Response.write(last, slice, callback)} blocked on from the handler's
 *       thread ({@link Blocker#callback()}): the shape lite's run thread would use, one thread a request.
 *   <li>{@code jetty-1m}: the same with 1 MiB slices, a batch-sized write (what an Arrow-native batch would hand it).
 *   <li>{@code jetty-async}: 64 KiB slices from an {@link IteratingCallback}, no thread blocked.
 * </ul>
 */
public final class S4JettyServer {
    private S4JettyServer() {}

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        Path portFile = Path.of(args[1]);
        int slice;
        boolean async;
        switch (mode) {
            case "jetty" -> { slice = 64 * 1024; async = false; }
            case "jetty-1m" -> { slice = 1024 * 1024; async = false; }
            case "jetty-async" -> { slice = 64 * 1024; async = true; }
            default -> throw new IllegalArgumentException("mode is jetty, jetty-1m or jetty-async, not " + mode);
        }
        Payload.enableCounters();
        ByteBuffer payload = Payload.allocate();
        String info = Payload.info(payload);

        QueuedThreadPool threads = new QueuedThreadPool(64);
        threads.setName("jetty");
        Server server = new Server(threads);
        ServerConnector connector = new ServerConnector(server);
        connector.setHost("127.0.0.1");
        connector.setPort(0);
        server.addConnector(connector);
        server.setHandler(new Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) throws Exception {
                String path = request.getHttpURI().getPath();
                switch (path) {
                    case "/data" -> {
                        response.setStatus(200);
                        response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/vnd.apache.arrow.stream");
                        if (async) {
                            new Slices(payload, slice, response, callback).iterate();
                        } else {
                            writeBlocking(payload, slice, response);
                            callback.succeeded();
                        }
                    }
                    case "/mark" -> text(response, callback, Payload.stats());
                    case "/info" -> text(response, callback, info);
                    case "/quit" -> {
                        text(response, callback, "bye\n");
                        new Thread(() -> {
                            try {
                                server.stop();
                            } catch (Exception ignored) {
                                // exiting anyway
                            }
                            System.exit(0);
                        }).start();
                    }
                    default -> {
                        response.setStatus(404);
                        callback.succeeded();
                    }
                }
                return true;
            }
        });
        server.start();
        Path tmp = portFile.resolveSibling(portFile.getFileName() + ".tmp");
        Files.writeString(tmp, Integer.toString(connector.getLocalPort()));
        Files.move(tmp, portFile, StandardCopyOption.ATOMIC_MOVE);
        server.join();
    }

    /** Each slice a view of the payload (no copy), written and waited for before the next. */
    static void writeBlocking(ByteBuffer payload, int slice, Response response) throws Exception {
        int size = (int) Payload.SIZE;
        for (int at = 0; at < size; ) {
            int n = Math.min(slice, size - at);
            boolean last = at + n == size;
            try (Blocker.Callback written = Blocker.callback()) {
                response.write(last, payload.slice(at, n), written);
                written.block();
            }
            at += n;
        }
    }

    /** The payload's slices written one after another, each on the last one's success; no thread waits. */
    private static final class Slices extends IteratingCallback {
        private final ByteBuffer payload;
        private final int slice;
        private final Response response;
        private final Callback done;
        private int at;
        private boolean wroteLast;

        Slices(ByteBuffer payload, int slice, Response response, Callback done) {
            this.payload = payload;
            this.slice = slice;
            this.response = response;
            this.done = done;
        }

        @Override
        protected Action process() {
            if (wroteLast) {
                return Action.SUCCEEDED;
            }
            int size = (int) Payload.SIZE;
            int n = Math.min(slice, size - at);
            ByteBuffer view = payload.slice(at, n);
            at += n;
            wroteLast = at == size;
            response.write(wroteLast, view, this);
            return Action.SCHEDULED;
        }

        @Override
        protected void onCompleteSuccess() {
            done.succeeded();
        }

        @Override
        protected void onCompleteFailure(Throwable cause) {
            done.failed(cause);
        }
    }

    private static void text(Response response, Callback callback, String s) {
        response.setStatus(200);
        response.getHeaders().put(HttpHeader.CONTENT_TYPE, "text/plain");
        response.write(true, ByteBuffer.wrap(s.getBytes(StandardCharsets.US_ASCII)), callback);
    }
}
