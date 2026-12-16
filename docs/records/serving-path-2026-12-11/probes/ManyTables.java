// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

// RECORD (2026-12-13): D12's numbers (HOMEWORK.md 27): duckdb_memory() against resident memory for many small
//   tables. Run alone on the pinned driver, as ConnectCost.java is; no target builds it.

import java.nio.file.*;
import java.sql.*;

/** Standalone probe: what duckdb_memory() reports for many small tables, against the process's RSS. */
public class ManyTables {
    static long rssKb() throws Exception {
        for (String l : Files.readAllLines(Path.of("/proc/self/status"))) {
            if (l.startsWith("VmRSS:")) return Long.parseLong(l.replaceAll("[^0-9]", ""));
        }
        return -1;
    }
    public static void main(String[] a) throws Exception {
        int tables = Integer.parseInt(a[0]), cols = Integer.parseInt(a[1]), rows = Integer.parseInt(a[2]);
        Connection warm = DriverManager.getConnection("jdbc:duckdb:");
        warm.createStatement().executeQuery("SELECT 1").close();
        long r0 = rssKb();
        Connection c = DriverManager.getConnection("jdbc:duckdb:");
        long r1 = rssKb();
        try (Statement s = c.createStatement()) {
            StringBuilder colsDef = new StringBuilder(), sel = new StringBuilder();
            for (int k = 0; k < cols; k++) {
                colsDef.append(k == 0 ? "" : ", ").append("c").append(k).append(k % 2 == 0 ? " VARCHAR" : " BIGINT");
                sel.append(k == 0 ? "" : ", ").append(k % 2 == 0 ? "'v' || i" : "i");
            }
            for (int t = 0; t < tables; t++) {
                s.execute("CREATE TABLE t" + t + " (" + colsDef + ")");
                if (rows > 0) s.execute("INSERT INTO t" + t + " SELECT " + sel + " FROM range(" + rows + ") r(i)");
            }
            Thread.sleep(300);
            long r2 = rssKb();
            try (ResultSet rs = s.executeQuery("SELECT coalesce(sum(memory_usage_bytes),0) FROM duckdb_memory()")) {
                rs.next();
                System.out.printf("tables=%d cols=%d rows/table=%d duckdb_memory=%d KiB rssDelta(open)=%d KiB rssDelta(tables)=%d KiB%n",
                        tables, cols, rows, rs.getLong(1) / 1024, r1 - r0, r2 - r1);
            }
            try (ResultSet rs = s.executeQuery("SELECT tag, memory_usage_bytes/1024 FROM duckdb_memory() WHERE memory_usage_bytes > 0")) {
                while (rs.next()) System.out.println("  " + rs.getString(1) + " " + rs.getLong(2) + " KiB");
            }
        }
    }
}
