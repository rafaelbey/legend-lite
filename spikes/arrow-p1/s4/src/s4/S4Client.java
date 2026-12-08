// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package s4;

import java.io.EOFException;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.CRC32C;

/**
 * Spike S4, the client: its own process, so each server's CPU is the server's alone. Raw sockets and a hand-written
 * HTTP/1.1 decoder, so the client is not the bottleneck: each download reads every byte off its socket into a direct
 * buffer, discards it, requires the terminal chunk, and checks the length (and, once per server and untimed, the
 * CRC32C of every byte against the server's).
 *
 * <p>Arguments: {@code REPS name:port ...}. Every server is warmed, then the repetitions run round-robin (each rep
 * starting one server later), 1 client and then 8 clients each, so load from elsewhere on the machine falls on every
 * configuration alike.
 */
public final class S4Client {
    static final int[] CLIENTS = {1, 8};
    static final double MB = 1e6;

    record Server(String name, InetSocketAddress addr) {}

    record Run(String server, int clients, int rep, double wallS, double serverCpuS, double serverSysS,
               double clientCpuS, double serverAllocMB, long serverGcs, long chunksPerDownload, boolean chunked) {
        double mbPerS() {
            return clients * Payload.SIZE / MB / wallS;
        }
    }

    /** One download's result. */
    record Got(long body, long chunks, boolean chunked, long crc) {}

    public static void main(String[] args) throws Exception {
        int reps = Integer.parseInt(args[0]);
        List<Server> servers = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            String[] p = args[i].split(":");
            servers.add(new Server(p[0], new InetSocketAddress(InetAddress.getLoopbackAddress(),
                    Integer.parseInt(p[1]))));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8, Thread.ofPlatform().name("client-", 0).factory());
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

        // check every server once, untimed: every byte's CRC32C against the server's, and the length
        for (Server s : servers) {
            String[] info = small(s.addr, "/info").trim().split(" ");
            long size = Long.parseLong(info[0]);
            long crc = Long.parseLong(info[1]);
            Got g = download(s.addr, "/data", true);
            if (size != Payload.SIZE || g.body != size || g.crc != crc) {
                throw new IllegalStateException(s.name + ": body " + g.body + " crc " + g.crc + ", the server's "
                        + size + " " + crc);
            }
            System.out.printf(Locale.ROOT, "# checked %s: %d bytes, crc32c %d, chunked %s, %d chunks%n", s.name,
                    g.body, g.crc, g.chunked, g.chunks);
        }
        // warm up: every server, 1 and 8 clients, several times
        for (int w = 0; w < 3; w++) {
            for (Server s : servers) {
                for (int n : CLIENTS) {
                    measure(s, n, -1, pool, os);
                }
            }
        }
        System.out.println("# warmed up");

        List<Run> runs = new ArrayList<>();
        System.out.println("#raw\tserver\tclients\trep\twall_s\tMB_per_s\tserver_cpu_s\tserver_sys_s\tclient_cpu_s"
                + "\tserver_alloc_MB\tserver_gcs\tchunks_per_download\tchunked");
        for (int rep = 0; rep < reps; rep++) {
            List<Server> order = new ArrayList<>(servers);
            Collections.rotate(order, -rep);
            for (Server s : order) {
                for (int n : CLIENTS) {
                    Run r = measure(s, n, rep, pool, os);
                    runs.add(r);
                    System.out.printf(Locale.ROOT, "raw\t%s\t%d\t%d\t%.3f\t%.0f\t%.3f\t%.3f\t%.3f\t%.1f\t%d\t%d\t%s%n",
                            r.server, r.clients, r.rep, r.wallS, r.mbPerS(), r.serverCpuS, r.serverSysS, r.clientCpuS,
                            r.serverAllocMB, r.serverGcs, r.chunksPerDownload, r.chunked);
                }
            }
        }
        summarize(servers, runs);
        for (Server s : servers) {
            small(s.addr, "/quit");
        }
        pool.shutdown();
    }

    static Run measure(Server s, int n, int rep, ExecutorService pool, com.sun.management.OperatingSystemMXBean os)
            throws Exception {
        long[] before = marks(small(s.addr, "/mark"));
        long c0 = os.getProcessCpuTime();
        long t0 = System.nanoTime();
        List<Future<Got>> got = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            got.add(pool.submit(() -> download(s.addr, "/data", false)));
        }
        long chunks = 0;
        boolean chunked = true;
        for (Future<Got> f : got) {
            Got g = f.get();
            if (g.body != Payload.SIZE) {
                throw new IllegalStateException(s.name + ": a download read " + g.body + " bytes");
            }
            chunks = g.chunks;
            chunked &= g.chunked;
        }
        if (chunked == s.name.equals("jdk-fixed")) {
            throw new IllegalStateException(s.name + ": chunked " + chunked + " (only jdk-fixed states a length)");
        }
        long t1 = System.nanoTime();
        long c1 = os.getProcessCpuTime();
        long[] after = marks(small(s.addr, "/mark"));
        double sys = ((after[4] - after[5]) - (before[4] - before[5])) / 1e9;
        return new Run(s.name, n, rep, (t1 - t0) / 1e9, (after[0] - before[0]) / 1e9, sys, (c1 - c0) / 1e9,
                (after[1] - before[1]) / MB, after[2] - before[2], chunks, chunked);
    }

    static long[] marks(String line) {
        String[] f = line.trim().split(" ");
        long[] m = new long[f.length];
        for (int i = 0; i < f.length; i++) {
            m[i] = Long.parseLong(f[i]);
        }
        return m;
    }

    private static final ThreadLocal<ByteBuffer> BUFFER = ThreadLocal.withInitial(
            () -> ByteBuffer.allocateDirect(1 << 20));

    /** A small answer's body as text. */
    static String small(InetSocketAddress addr, String path) throws IOException {
        try (SocketChannel ch = SocketChannel.open(addr)) {
            Decoder d = new Decoder(ch, ByteBuffer.allocate(64 * 1024), true);
            d.request(path);
            d.body();
            return new String(d.kept.toByteArray(), StandardCharsets.US_ASCII);
        }
    }

    /** One download: every byte read off the socket and discarded; the length counted; the CRC if asked. */
    static Got download(InetSocketAddress addr, String path, boolean crc) throws IOException {
        try (SocketChannel ch = SocketChannel.open(addr)) {
            Decoder d = new Decoder(ch, BUFFER.get(), false);
            if (crc) {
                d.crc = new CRC32C();
            }
            d.request(path);
            d.body();
            return new Got(d.bodyBytes, d.chunks, d.chunked, crc ? d.crc.getValue() : 0);
        }
    }

    /** HTTP/1.1, the response's head and its body (chunked, or a stated length). */
    static final class Decoder {
        final SocketChannel ch;
        final ByteBuffer buf;  // read mode between calls
        final boolean keep;
        final java.io.ByteArrayOutputStream kept = new java.io.ByteArrayOutputStream();
        CRC32C crc;
        long bodyBytes;
        long chunks;
        boolean chunked;

        Decoder(SocketChannel ch, ByteBuffer buf, boolean keep) {
            this.ch = ch;
            this.buf = buf;
            this.keep = keep;
            buf.clear().flip();
        }

        void request(String path) throws IOException {
            // keep-alive (HTTP/1.1's default), the client closing after the last chunk: asked "Connection: close",
            // Jetty 12 sends a streamed body ended by closing the connection, not chunked (seen in this spike)
            ByteBuffer req = ByteBuffer.wrap(("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            while (req.hasRemaining()) {
                ch.write(req);
            }
        }

        void body() throws IOException {
            String status = line();
            if (!status.startsWith("HTTP/1.1 200")) {
                throw new IOException("status " + status);
            }
            long length = -1;
            for (String h = line(); !h.isEmpty(); h = line()) {
                String lower = h.toLowerCase(Locale.ROOT);
                if (lower.startsWith("transfer-encoding:") && lower.contains("chunked")) {
                    chunked = true;
                } else if (lower.startsWith("content-length:")) {
                    length = Long.parseLong(h.substring(h.indexOf(':') + 1).trim());
                }
            }
            if (chunked) {
                while (true) {
                    String sizeLine = line();
                    int semi = sizeLine.indexOf(';');
                    long size = Long.parseLong(semi < 0 ? sizeLine.trim() : sizeLine.substring(0, semi).trim(), 16);
                    if (size == 0) {
                        for (String t = line(); !t.isEmpty(); t = line()) {
                            // trailers: none expected
                        }
                        return;
                    }
                    chunks++;
                    skip(size);
                    if (!line().isEmpty()) {
                        throw new IOException("no CRLF after a chunk");
                    }
                }
            } else if (length >= 0) {
                skip(length);
            } else {
                throw new IOException("neither chunked nor a stated length");
            }
        }

        private boolean fill() throws IOException {
            buf.compact();
            int n = ch.read(buf);
            buf.flip();
            return n >= 0;
        }

        /** The next line, its CRLF taken off. */
        private String line() throws IOException {
            StringBuilder sb = new StringBuilder();
            while (true) {
                while (buf.hasRemaining()) {
                    byte b = buf.get();
                    if (b == '\n') {
                        int len = sb.length();
                        return len > 0 && sb.charAt(len - 1) == '\r' ? sb.substring(0, len - 1) : sb.toString();
                    }
                    sb.append((char) b);
                }
                if (!fill()) {
                    throw new EOFException("the connection ended inside a line: " + sb);
                }
            }
        }

        /** {@code n} body bytes taken off and discarded (kept for a small answer; checksummed if asked). */
        private void skip(long n) throws IOException {
            while (n > 0) {
                if (!buf.hasRemaining() && !fill()) {
                    throw new EOFException("the connection ended with " + n + " bytes of a chunk unread");
                }
                int k = (int) Math.min(n, buf.remaining());
                if (crc != null || keep) {
                    ByteBuffer view = buf.duplicate();
                    view.limit(view.position() + k);
                    if (crc != null) {
                        crc.update(view.duplicate());
                    }
                    if (keep) {
                        byte[] b = new byte[k];
                        view.get(b);
                        kept.write(b, 0, k);
                    }
                }
                buf.position(buf.position() + k);
                n -= k;
                bodyBytes += k;
            }
        }
    }

    static void summarize(List<Server> servers, List<Run> runs) {
        int reps = runs.stream().mapToInt(Run::rep).max().orElse(-1) + 1;
        System.out.println();
        System.out.println("# SUMMARY: payload " + Payload.SIZE + " bytes (515 MB decimal) per download; MB = 10^6 bytes;"
                + " each cell median / min over " + reps + " reps (MB/s: median / at the min wall)");
        System.out.println("server\tclients\twall_s\tMB_per_s\tserver_cpu_s\tserver_sys_s\tclient_cpu_s"
                + "\tserver_alloc_MB\tserver_cpu_s_per_GB\tchunks_per_download\tchunked");
        Map<String, double[]> medians = new LinkedHashMap<>();
        for (Server s : servers) {
            for (int n : CLIENTS) {
                List<Run> rs = runs.stream().filter(r -> r.server.equals(s.name) && r.clients == n).toList();
                double[] wall = rs.stream().mapToDouble(Run::wallS).sorted().toArray();
                double[] scpu = rs.stream().mapToDouble(Run::serverCpuS).sorted().toArray();
                double[] ssys = rs.stream().mapToDouble(Run::serverSysS).sorted().toArray();
                double[] ccpu = rs.stream().mapToDouble(Run::clientCpuS).sorted().toArray();
                double[] alloc = rs.stream().mapToDouble(Run::serverAllocMB).sorted().toArray();
                double[] mbs = rs.stream().mapToDouble(Run::mbPerS).sorted().toArray();
                double gb = n * Payload.SIZE / 1e9;
                System.out.printf(Locale.ROOT,
                        "%s\t%d\t%.3f s / %.3f s\t%.0f / %.0f MB/s\t%.3f s / %.3f s\t%.3f s / %.3f s"
                                + "\t%.3f s / %.3f s\t%.1f / %.1f MB\t%.3f / %.3f s/GB\t%d\t%s%n",
                        s.name, n, median(wall), wall[0], median(mbs), mbs[mbs.length - 1], median(scpu), scpu[0],
                        median(ssys), ssys[0], median(ccpu), ccpu[0], median(alloc), alloc[0], median(scpu) / gb, scpu[0] / gb,
                        rs.get(0).chunksPerDownload, rs.get(0).chunked);
                medians.put(s.name + "@" + n, new double[] {median(wall), median(scpu), median(ccpu), median(alloc)});
            }
        }
        System.out.println();
        System.out.println("# server CPU s saved per GB served, median (a minus b), each JDK mode against each Jetty mode");
        for (Server a : servers) {
            if (!a.name.startsWith("jdk")) {
                continue;
            }
            for (Server b : servers) {
                if (!b.name.startsWith("jetty")) {
                    continue;
                }
                for (int n : CLIENTS) {
                    double gb = n * Payload.SIZE / 1e9;
                    double[] ma = medians.get(a.name + "@" + n);
                    double[] mb = medians.get(b.name + "@" + n);
                    System.out.printf(Locale.ROOT,
                            "%s - %s @ %d clients: server CPU %.3f s per GB (%.3f s per 515 MB); wall %.3f s;"
                                    + " client CPU %.3f s%n",
                            a.name, b.name, n, (ma[1] - mb[1]) / gb, (ma[1] - mb[1]) / n, ma[0] - mb[0],
                            ma[2] - mb[2]);
                }
            }
        }
    }

    static double median(double[] sorted) {
        int n = sorted.length;
        return n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2;
    }
}
