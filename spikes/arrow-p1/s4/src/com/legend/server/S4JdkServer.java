// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import s4.Payload;

/**
 * Spike S4, server (a): the JDK's {@code com.sun.net.httpserver}, as P0 serves a streamed answer. In this package so it
 * uses the product's own {@link WriteStall} (package-private), compiled from core's source, unchanged.
 *
 * <p>Modes:
 * <ul>
 *   <li>{@code jdk}: chunked ({@code sendResponseHeaders(200, 0)}); each 64 KiB slice of the off-heap payload copied
 *       into one heap {@code byte[]} and written to the exchange's body. No stall wrapper.
 *   <li>{@code jdk-stall}: the same, through {@code WriteStall.watched} (its tick running, the 20 s default), as P0's
 *       {@code LegendHttpServer.Body.send} wraps the body.
 *   <li>{@code jdk-fixed}: a diagnostic, not a P0 shape: the length stated ({@code sendResponseHeaders(200, SIZE)}), so
 *       the JDK writes no 4 KiB chunks; isolates the chunked stream's cost.
 * </ul>
 *
 * <p>The pool is P0's: {@code max(8, 2 x cores)} platform threads ({@code LegendHttpServer.handlers}). What P0 does that
 * this does not: hold the first 64 KiB ({@code LegendHttpServer.Body}), and ArrowWriter's heap array per batch; so this
 * is the floor of the JDK route's copies, one reused heap slice per request.
 */
public final class S4JdkServer {
    static final int SLICE = 64 * 1024;

    private S4JdkServer() {}

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        Path portFile = Path.of(args[1]);
        boolean watched = mode.equals("jdk-stall");
        boolean fixed = mode.equals("jdk-fixed");
        if (!mode.equals("jdk") && !watched && !fixed) {
            throw new IllegalArgumentException("mode is jdk, jdk-stall or jdk-fixed, not " + mode);
        }
        Payload.enableCounters();
        ByteBuffer payload = Payload.allocate();
        String info = Payload.info(payload);

        WriteStall stall = new WriteStall(WriteStall.DEFAULT);
        if (watched) {
            stall.start();
        }
        ExecutorService pool = Executors.newFixedThreadPool(
                Math.max(8, 2 * Runtime.getRuntime().availableProcessors()),
                Thread.ofPlatform().name("legend-http-", 0).daemon(true).factory());
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(pool);
        server.createContext("/data", ex -> {
            try (ex) {
                ex.getResponseHeaders().add("Content-Type", "application/vnd.apache.arrow.stream");
                ex.sendResponseHeaders(200, fixed ? Payload.SIZE : 0);
                OutputStream raw = ex.getResponseBody();
                OutputStream out = watched ? stall.watched(raw) : raw;
                byte[] slice = new byte[SLICE];
                int size = (int) Payload.SIZE;
                for (int at = 0; at < size; ) {
                    int n = Math.min(SLICE, size - at);
                    payload.get(at, slice, 0, n);  // absolute: one payload shared by every request
                    out.write(slice, 0, n);
                    at += n;
                }
                out.close();
            }
        });
        server.createContext("/mark", ex -> text(ex, Payload.stats()));
        server.createContext("/info", ex -> text(ex, info));
        server.createContext("/quit", ex -> {
            text(ex, "bye\n");
            new Thread(() -> {
                server.stop(0);
                System.exit(0);
            }).start();
        });
        server.start();
        Path tmp = portFile.resolveSibling(portFile.getFileName() + ".tmp");
        Files.writeString(tmp, Integer.toString(server.getAddress().getPort()));
        Files.move(tmp, portFile, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void text(HttpExchange ex, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        try (ex) {
            ex.getResponseHeaders().add("Content-Type", "text/plain");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        }
    }
}
