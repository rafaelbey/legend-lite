// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.server.jetty.JettyTransport;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Duration;

/**
 * A SERVER ON A SOCKET, FOR A TEST: the server's routes carried by the product's own transport, Jetty's
 * ({@link JettyTransport}), as the shipped binary carries them (the serving path's step 2, 2026-12-12: the core names
 * no transport, so {@link LegendHttpServer} has no constructor that takes a port any more; a test that needs a socket
 * makes its server here, and one that needs none calls the routes through {@link Call}).
 */
final class Served {

    private Served() {
    }

    /** Lite's own routes on {@code port} of {@code bind}, at the default write stall and the standing limits. */
    static LegendHttpServer on(int port, InetAddress bind, LegendHttpServer.Origins origins,
            @com.legend.base.Nullable Path queryStore, String sources) throws IOException {
        return on(port, bind, origins, queryStore, sources, LegendHttpServer.LITE);
    }

    /** {@link #on(int, InetAddress, LegendHttpServer.Origins, Path, String)} with {@code mount}'s modules. */
    static LegendHttpServer on(int port, InetAddress bind, LegendHttpServer.Origins origins,
            @com.legend.base.Nullable Path queryStore, String sources, LegendHttpServer.Mount mount)
            throws IOException {
        return new LegendHttpServer(origins, queryStore, sources, mount,
                JettyTransport.MAKER.at(new Transport.Listen(bind, port, Transport.Listen.DEFAULT_STALL,
                        Transport.Listen.DEFAULT_KEEP_ALIVE, Transport.Limits.named(null, null, null, null, null))),
                LegendHttpServer.BUSY_WAIT, null, null, null);
    }

    /** A server and the transport that carries it: for a test that reads the transport's own counts. */
    record Carried(LegendHttpServer server, JettyTransport transport) {
    }

    /** {@code mount}'s modules beside lite's routes on any free port of the loopback interface, a client that accepts
     *  no bytes cut after {@code stall}, at {@code limits}. */
    static Carried on(LegendHttpServer.Mount mount, Duration stall, Transport.Limits limits) throws IOException {
        return on(mount, LegendHttpServer.NO_SOURCES, stall, limits);
    }

    /** {@link #on(LegendHttpServer.Mount, Duration, Transport.Limits)} with a query's file: sources fenced to
     *  {@code sources} ({@code --sources}). */
    static Carried on(LegendHttpServer.Mount mount, String sources, Duration stall, Transport.Limits limits)
            throws IOException {
        return on(mount, sources, stall, Transport.Listen.DEFAULT_KEEP_ALIVE, limits);
    }

    /** {@link #on(LegendHttpServer.Mount, String, Duration, Transport.Limits)} with a connection that has no request on
     *  it closed after {@code keepAlive} ({@code --keep-alive}). */
    static Carried on(LegendHttpServer.Mount mount, String sources, Duration stall, Duration keepAlive,
            Transport.Limits limits) throws IOException {
        return on(mount, sources, stall, keepAlive, limits, LegendHttpServer.BUSY_WAIT);
    }

    /** {@link #on(LegendHttpServer.Mount, String, Duration, Duration, Transport.Limits)} with a request of lite's own
     *  API refused busy after {@code busyWait} ({@code --busy-wait}). */
    static Carried on(LegendHttpServer.Mount mount, String sources, Duration stall, Duration keepAlive,
            Transport.Limits limits, Duration busyWait) throws IOException {
        return on(mount, sources, stall, keepAlive, limits, busyWait, null, null);
    }

    /** {@link #on(LegendHttpServer.Mount, String, Duration, Duration, Transport.Limits, Duration, String, String)} with a
     *  key that signs in nowhere. */
    static Carried on(LegendHttpServer.Mount mount, String sources, Duration stall, Duration keepAlive,
            Transport.Limits limits, Duration busyWait, @com.legend.base.Nullable String keytab) throws IOException {
        return on(mount, sources, stall, keepAlive, limits, busyWait, keytab, null);
    }

    /** {@link #on(LegendHttpServer.Mount, String, Duration, Duration, Transport.Limits, Duration)} with the server's own
     *  Kerberos key in {@code keytab} ({@code --kerberos-keytab}), which signs in as {@code principal}
     *  ({@code --kerberos-principal}). */
    static Carried on(LegendHttpServer.Mount mount, String sources, Duration stall, Duration keepAlive,
            Transport.Limits limits, Duration busyWait, @com.legend.base.Nullable String keytab,
            @com.legend.base.Nullable String principal) throws IOException {
        return on(mount, sources, stall, keepAlive, limits, busyWait, keytab, principal, null);
    }

    /** {@link #on(LegendHttpServer.Mount, String, Duration, Duration, Transport.Limits, Duration, String, String)} that gives
     *  the links {@code uploads} says ({@code --uploads}). */
    static Carried on(LegendHttpServer.Mount mount, String sources, Duration stall, Duration keepAlive,
            Transport.Limits limits, Duration busyWait, @com.legend.base.Nullable String keytab,
            @com.legend.base.Nullable String principal, @com.legend.base.Nullable String uploads) throws IOException {
        JettyTransport[] made = new JettyTransport[1];
        Transport.Binder binder = JettyTransport.MAKER
                .at(new Transport.Listen(InetAddress.getLoopbackAddress(), 0, stall, keepAlive, limits));
        LegendHttpServer server = new LegendHttpServer(LegendHttpServer.Origins.LOOPBACK, null,
                sources, mount, (routes, runs, always) -> {
                    made[0] = (JettyTransport) binder.bind(routes, runs, always);
                    return made[0];
                }, busyWait, keytab, principal, uploads);
        return new Carried(server, made[0]);
    }
}
