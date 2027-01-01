// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import jdk.net.ExtendedSocketOptions;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.StandardSocketOptions;
import javax.net.SocketFactory;

/**
 * The sockets of a driver that switches a TCP keepalive on but cannot say when it asks: each made with
 * {@link DatabaseConnector}'s times. A system that cannot take them fails the open: its own are hours. Public, with a
 * constructor of no arguments, since the driver makes it by its name.
 */
public final class KeepAliveSockets extends SocketFactory {

    @Override
    public Socket createSocket() throws IOException {
        return new Socket().setOption(StandardSocketOptions.SO_KEEPALIVE, true)
                .setOption(ExtendedSocketOptions.TCP_KEEPIDLE, (int) DatabaseConnector.ASKED_AFTER.toSeconds())
                .setOption(ExtendedSocketOptions.TCP_KEEPINTERVAL, (int) DatabaseConnector.ASKED_EVERY.toSeconds())
                .setOption(ExtendedSocketOptions.TCP_KEEPCOUNT, DatabaseConnector.UNANSWERED);
    }

    @Override
    public Socket createSocket(String host, int port) {
        throw connected();
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress from, int fromPort) {
        throw connected();
    }

    @Override
    public Socket createSocket(InetAddress host, int port) {
        throw connected();
    }

    @Override
    public Socket createSocket(InetAddress host, int port, InetAddress from, int fromPort) {
        throw connected();
    }

    private static UnsupportedOperationException connected() {
        return new UnsupportedOperationException("a driver connects its own socket, within its own timeout");
    }
}
