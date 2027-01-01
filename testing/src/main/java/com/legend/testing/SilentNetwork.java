// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testing;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A NETWORK THAT CAN GO SILENT between a client and a server on this machine: a port of its own, each connection to it
 * carried to the server's. While silent it carries nothing and closes nothing, as a firewall that drops packets or a
 * machine that is gone: a read waits, a write waits once the sockets' buffers are full, and a new connection is
 * accepted and never answered.
 */
public final class SilentNetwork implements AutoCloseable {

    private final int to;
    private final ServerSocket listening;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private boolean silent;

    /** A network to {@code to}, a port of the loopback interface. */
    public SilentNetwork(int to) throws IOException {
        this.to = to;
        this.listening = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread.ofVirtual().start(this::accept);
    }

    /** The port a client connects to. */
    public int port() {
        return listening.getLocalPort();
    }

    /** From here on nothing is carried, until {@link #restore}. */
    public synchronized void silence() {
        silent = true;
    }

    /** Everything is carried again, what was sent meanwhile first. */
    public synchronized void restore() {
        silent = false;
        notifyAll();
    }

    private synchronized void whileSilent() throws InterruptedException {
        while (silent) {
            wait();
        }
    }

    private void accept() {
        try {
            while (true) {
                Socket client = listening.accept();
                Socket server = new Socket("127.0.0.1", to);
                sockets.add(client);
                sockets.add(server);
                Thread.ofVirtual().start(() -> carry(client, server));
                Thread.ofVirtual().start(() -> carry(server, client));
            }
        } catch (IOException closed) {
            // the network was closed
        }
    }

    private void carry(Socket from, Socket into) {
        byte[] bytes = new byte[8192];
        try (from; into) {
            int read;
            do {
                read = from.getInputStream().read(bytes);
                whileSilent();
                if (read > 0) {
                    into.getOutputStream().write(bytes, 0, read);
                }
            } while (read >= 0);
        } catch (IOException | InterruptedException ended) {
            // one side closed its connection, or the network was closed
        }
    }

    @Override
    public void close() throws IOException {
        listening.close();
        for (Socket s : sockets) {
            s.close();
        }
        restore();
    }
}
