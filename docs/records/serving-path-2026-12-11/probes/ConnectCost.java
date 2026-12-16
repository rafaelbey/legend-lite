import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Properties;

/**
 * The serving path's pooling question (2026-12-13): what a request pays to open a connection today, against reusing
 * one. Today every request to a server database opens a connection and closes it (PLAN.md, D-pooling). Measured on the
 * drivers core pins: PostgreSQL 42.7.13 against a local PostgreSQL 16 (password login by SCRAM, with and without TLS),
 * H2 2.5.252, DuckDB 1.5.6.0. A proxy that holds each answer from the server for a set time counts the round trips a
 * connect needs, so its cost at any network distance is (local cost) + (round trips) x (that distance's round trip).
 * Run: java -cp postgresql.jar:h2.jar:duckdb_jdbc.jar ConnectCost.java DIR (a scratch directory for the file databases).
 */
public final class ConnectCost {
    static final int WARM = 5, RUNS = 30;

    interface Op {
        void run() throws Exception;
    }

    static double median(Op op) throws Exception {
        for (int i = 0; i < WARM; i++) op.run();
        long[] t = new long[RUNS];
        for (int i = 0; i < RUNS; i++) {
            long t0 = System.nanoTime();
            op.run();
            t[i] = System.nanoTime() - t0;
        }
        Arrays.sort(t);
        return t[RUNS / 2] / 1e6;
    }

    static void one(Connection c) throws Exception {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT 1")) {
            rs.next();
        }
    }

    /** A TCP proxy to the database whose every answer from the server waits {@code delayMs} before it is passed on. */
    static int proxy(int target, int delayMs) throws Exception {
        ServerSocket ss = new ServerSocket();
        ss.bind(new InetSocketAddress("127.0.0.1", 0));
        Thread.ofPlatform().daemon().start(() -> {
            while (true) {
                try {
                    Socket client = ss.accept();
                    Socket server = new Socket("127.0.0.1", target);
                    client.setTcpNoDelay(true);
                    server.setTcpNoDelay(true);
                    pump(client.getInputStream(), server.getOutputStream(), 0, client, server);
                    pump(server.getInputStream(), client.getOutputStream(), delayMs, client, server);
                } catch (Exception e) {
                    return;
                }
            }
        });
        return ss.getLocalPort();
    }

    static void pump(InputStream in, OutputStream out, int delayMs, Socket a, Socket b) {
        Thread.ofPlatform().daemon().start(() -> {
            byte[] buf = new byte[65536];
            try {
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (delayMs > 0) Thread.sleep(delayMs);
                    out.write(buf, 0, n);
                    out.flush();
                }
            } catch (Exception ignored) {
            } finally {
                try {
                    a.close();
                    b.close();
                } catch (Exception ignored) {
                }
            }
        });
    }

    static Properties pg(boolean tls) {
        Properties p = new Properties();
        p.setProperty("user", "probe");
        p.setProperty("password", "probe");
        p.setProperty("sslmode", tls ? "require" : "disable");
        return p;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        Files.createDirectories(dir);
        int direct = 55432;
        System.out.println("PostgreSQL 16, local, SCRAM password login; median of " + RUNS + " after " + WARM + " warm-up");
        for (boolean tls : new boolean[] {false, true}) {
            String name = tls ? "TLS" : "plain";
            double open0 = median(() -> {
                try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + direct + "/postgres", pg(tls))) {
                    one(c);
                }
            });
            int slow = proxy(direct, 10);
            double open10 = median(() -> {
                try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + slow + "/postgres", pg(tls))) {
                    one(c);
                }
            });
            try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + direct + "/postgres", pg(tls));
                    Connection d = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + slow + "/postgres", pg(tls))) {
                double reuse0 = median(() -> one(c));
                double reuse10 = median(() -> one(d));
                double valid0 = median(() -> c.isValid(5));
                double reset0 = median(() -> {
                    try (Statement s = c.createStatement()) {
                        s.execute("DISCARD ALL");
                    }
                });
                System.out.printf("  %-5s open + SELECT 1 + close: %6.2f ms local; %6.1f ms at a 10 ms round trip (%.1f round trips)%n",
                        name, open0, open10, (open10 - open0) / 10);
                System.out.printf("  %-5s SELECT 1 on an open connection: %6.2f ms local; %6.1f ms at 10 ms (%.1f round trips)%n",
                        name, reuse0, reuse10, (reuse10 - reuse0) / 10);
                System.out.printf("  %-5s isValid (a pool's liveness check): %.2f ms; DISCARD ALL (given back clean): %.2f ms%n",
                        name, valid0, reset0);
            }
        }
        System.out.println("H2 2.5.252, in the process");
        double h2mem = median(() -> {
            try (Connection c = DriverManager.getConnection("jdbc:h2:mem:")) {
                one(c);
            }
        });
        String h2file = "jdbc:h2:file:" + dir.resolve("h2db").toAbsolutePath();
        try (Connection c = DriverManager.getConnection(h2file); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS t AS SELECT X FROM SYSTEM_RANGE(1, 100000)");
        }
        double h2f = median(() -> {
            try (Connection c = DriverManager.getConnection(h2file)) {
                one(c);
            }
        });
        System.out.printf("  in-memory, open + SELECT 1 + close: %.2f ms; a file, the same: %.2f ms%n", h2mem, h2f);
        System.out.println("DuckDB 1.5.6.0, in the process");
        double dmem = median(() -> {
            try (Connection c = DriverManager.getConnection("jdbc:duckdb:")) {
                one(c);
            }
        });
        String dfile = "jdbc:duckdb:" + dir.resolve("duck.db").toAbsolutePath();
        try (Connection c = DriverManager.getConnection(dfile); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS t AS SELECT * FROM range(1000000)");
        }
        double df = median(() -> {
            try (Connection c = DriverManager.getConnection(dfile)) {
                one(c);
            }
        });
        try (Connection c = DriverManager.getConnection(dfile)) {
            double dreuse = median(() -> one(c));
            System.out.printf("  in-memory, open + SELECT 1 + close: %.2f ms; a file, the same: %.2f ms; on an open file: %.3f ms%n",
                    dmem, df, dreuse);
        }
    }
}
