// RECORD (2026-12-12): a 10M-row read by DuckDB's driver, whole and streamed (HOMEWORK.md, section 17). Scratch, not
//   built by Bazel: java -Xmx512m --enable-native-access=ALL-UNNAMED -cp <duckdb_jdbc> StreamProbe.java plain|props|url
import java.sql.*;
import java.util.Properties;

/** Does DuckDB's driver stream a result when asked by a property, and by the URL? Peak resident memory of a 10M-row read. */
public class StreamProbe {
    static long rssMb() throws Exception {
        for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/self/status"))) {
            if (l.startsWith("VmRSS:")) return Long.parseLong(l.replaceAll("[^0-9]", "")) / 1024;
        }
        return -1;
    }
    public static void main(String[] a) throws Exception {
        String mode = a[0];
        Connection c;
        if (mode.equals("props")) {
            Properties p = new Properties();
            p.setProperty("jdbc_stream_results", "true");
            c = DriverManager.getConnection("jdbc:duckdb:", p);
        } else if (mode.equals("url")) {
            c = DriverManager.getConnection("jdbc:duckdb:;jdbc_stream_results=true");
        } else {
            c = DriverManager.getConnection("jdbc:duckdb:");
        }
        long before = rssMb();
        long peak = before, rows = 0, sum = 0;
        long t0 = System.nanoTime();
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("select i, i * 2 as b, i::varchar as t, i / 3.0 as d, i % 7 as m from range(10000000) x(i)")) {
            long first = System.nanoTime() - t0;
            while (r.next()) {
                sum += r.getLong(1);
                if (++rows % 1_000_000 == 0) peak = Math.max(peak, rssMb());
            }
            System.out.println(mode + ": rows " + rows + " sum " + sum + " first result ms " + first / 1_000_000
                    + " total ms " + (System.nanoTime() - t0) / 1_000_000 + " rss before MB " + before + " peak MB " + peak);
        }
        // a second statement while a result is open
        try (Statement s1 = c.createStatement(); ResultSet r1 = s1.executeQuery("select i from range(100000) x(i)")) {
            r1.next();
            try (Statement s2 = c.createStatement(); ResultSet r2 = s2.executeQuery("select 42")) {
                r2.next();
            }
            long n = 1;
            try {
                while (r1.next()) n++;
                System.out.println(mode + ": the first result after a second statement on its connection: " + n + " rows of 100000");
            } catch (SQLException e) {
                System.out.println(mode + ": the first result after a second statement: " + e.getMessage());
            }
        }
        c.close();
    }
}
