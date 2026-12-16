// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

// RECORD (2026-12-13): D12's numbers (HOMEWORK.md 27): an empty in-memory DuckDB's and H2's memory and threads,
//   as the product opens them. Run alone on the pinned drivers, as ConnectCost.java is; no target builds it.

import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Standalone probe (not part of legend-lite): the memory of an empty in-memory DuckDB and H2, as the product opens
 *  them (DuckDbConnector.openPrivate: "jdbc:duckdb:"; H2Connector's named mem URL). Reads VmRSS and the thread count
 *  from /proc/self, DuckDB's own duckdb_memory() and PRAGMA database_size, and H2's DISK_SPACE_USED. */
public class EmptyEngine {
    static long rssKb() throws Exception {
        for (String l : Files.readAllLines(Path.of("/proc/self/status"))) {
            if (l.startsWith("VmRSS:")) return Long.parseLong(l.replaceAll("[^0-9]", ""));
        }
        return -1;
    }
    static long threads() throws Exception {
        try (var s = Files.list(Path.of("/proc/self/task"))) { return s.count(); }
    }
    static long heapUsed() {
        for (int i = 0; i < 3; i++) System.gc();
        Runtime r = Runtime.getRuntime();
        return r.totalMemory() - r.freeMemory();
    }
    static String one(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            StringBuilder b = new StringBuilder();
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                for (int i = 1; i <= n; i++) b.append(rs.getMetaData().getColumnLabel(i)).append('=').append(rs.getString(i)).append(' ');
                b.append("; ");
            }
            return b.toString();
        }
    }
    public static void main(String[] a) throws Exception {
        int n = Integer.parseInt(a.length > 0 ? a[0] : "8");
        Class.forName("org.duckdb.DuckDBDriver");
        System.out.println("cores=" + Runtime.getRuntime().availableProcessors());
        System.out.println("baseline rssKb=" + rssKb() + " threads=" + threads());
        List<Connection> open = new ArrayList<>();
        long prevRss = rssKb(), prevThr = threads();
        for (int i = 0; i < n; i++) {
            Properties props = new Properties();
            if (a.length > 1) props.setProperty("threads", a[1]);
            Connection c = DriverManager.getConnection("jdbc:duckdb:", props);
            one(c, "SELECT 1");
            open.add(c);
            Thread.sleep(200);
            long rss = rssKb(), thr = threads();
            String mem = one(c, "SELECT coalesce(sum(memory_usage_bytes),0) AS mem FROM duckdb_memory()");
            String size = one(c, "PRAGMA database_size");
            String set = one(c, "SELECT current_setting('threads') AS threads, current_setting('memory_limit') AS memory_limit");
            System.out.println("duckdb#" + (i + 1) + " rssKb=" + rss + " dRssKb=" + (rss - prevRss) + " threads=" + thr
                    + " dThreads=" + (thr - prevThr) + " | " + mem + "| " + set + "| " + size);
            prevRss = rss; prevThr = thr;
        }
        for (Connection c : open) c.close();
        Thread.sleep(500);
        System.out.println("after close rssKb=" + rssKb() + " threads=" + threads());

        // a DuckDB with rows: what duckdb_memory() reports for a table of N rows, against RSS
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:"); Statement s = c.createStatement()) {
            long r0 = rssKb();
            for (int rows : new int[] {0, 10, 1000, 100000, 1000000}) {
                s.execute("DROP TABLE IF EXISTS t");
                s.execute("CREATE TABLE t AS SELECT i AS id, 'name_' || i AS name, i * 1.5 AS amount, DATE '2020-01-01' + (i % 1000)::INT AS d FROM range(" + rows + ") r(i)");
                System.out.println("duckdb rows=" + rows + " | " + one(c, "SELECT coalesce(sum(memory_usage_bytes),0) AS mem FROM duckdb_memory()")
                        + "| " + one(c, "SELECT tag, memory_usage_bytes FROM duckdb_memory() WHERE memory_usage_bytes > 0")
                        + "| " + one(c, "PRAGMA database_size") + " dRssKbFromEmpty=" + (rssKb() - r0));
            }
        }

        // H2: an in-memory database's DISK_SPACE_USED and a heap delta, for the same table
        Class.forName("org.h2.Driver");
        for (int rows : new int[] {0, 10, 1000, 100000}) {
            long h0 = heapUsed();
            Connection c = DriverManager.getConnection("jdbc:h2:mem:probe" + rows + ";LAZY_QUERY_EXECUTION=1;MODE=LEGACY");
            long h1 = heapUsed();
            try (Statement s = c.createStatement()) {
                s.execute("CREATE TABLE t(id BIGINT, name VARCHAR(64), amount DOUBLE, d DATE)");
                if (rows > 0) {
                    s.execute("INSERT INTO t SELECT X, 'name_' || X, X * 1.5, DATEADD(DAY, MOD(X, 1000), DATE '2020-01-01') FROM SYSTEM_RANGE(1, " + rows + ")");
                }
            }
            long h2 = heapUsed();
            System.out.println("h2 rows=" + rows + " emptyDbHeapDelta=" + (h1 - h0) + " tableHeapDelta=" + (h2 - h1)
                    + " | " + one(c, "SELECT DISK_SPACE_USED('PUBLIC.T') AS disk_space_used")
                    + "| " + one(c, "SELECT COUNT(*) AS n FROM t"));
            c.close();
        }
    }
}
