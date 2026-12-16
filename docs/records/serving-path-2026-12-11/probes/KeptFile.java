// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import java.sql.*;
import java.util.Properties;

/**
 * The serving path's D27 probe (2026-12-13; HOMEWORK.md 23): a DuckDB file held open by one connection, the HOLDER,
 * and what may open beside it in each access mode, in this process and in another. Run with core's pinned driver:
 * javac -cp duckdb_jdbc-1.5.6.0.jar -d out KeptFile.java && java -cp out:duckdb_jdbc-1.5.6.0.jar KeptFile DIR (DIR a
 * directory of its own: it makes t.duckdb there; the class files on the class path, which its second process reads).
 */
public class KeptFile {
    static Properties mode(String m) { Properties p = new Properties(); if (m != null) p.setProperty("access_mode", m); return p; }
    static String q(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) { r.next(); return r.getString(1); }
    }
    static void step(String what, java.util.concurrent.Callable<Object> f) {
        try { System.out.println(what + " -> " + f.call()); }
        catch (Exception e) { System.out.println(what + " -> FAIL " + e.getClass().getSimpleName() + ": " + e.getMessage().split("\n")[0]); }
    }
    public static void main(String[] a) throws Exception {
        String dir = a[0];
        String url = "jdbc:duckdb:" + dir + "/t.duckdb";
        try (Connection c = DriverManager.getConnection(url); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS t AS SELECT range AS n FROM range(10)");
        }
        Connection holder = DriverManager.getConnection(url, mode("READ_ONLY"));
        step("1 holder RO, session no props", () -> { try (Connection c = DriverManager.getConnection(url)) { return q(c, "SELECT count(*) FROM t"); } });
        step("2 holder RO, session RO", () -> { try (Connection c = DriverManager.getConnection(url, mode("READ_ONLY"))) { return q(c, "SELECT count(*) FROM t"); } });
        step("3 holder RO, session READ_WRITE", () -> { try (Connection c = DriverManager.getConnection(url, mode("READ_WRITE"))) { return q(c, "SELECT count(*) FROM t"); } });
        step("4 RO session write", () -> { try (Connection c = DriverManager.getConnection(url, mode("READ_ONLY")); Statement s = c.createStatement()) { s.execute("INSERT INTO t VALUES (99)"); return "wrote"; } });
        Connection open = DriverManager.getConnection(url, mode("READ_ONLY"));
        holder.close();
        step("5 holder closed, a session still open reads", () -> q(open, "SELECT count(*) FROM t"));
        open.close();
        step("6 all closed, RW opens", () -> { try (Connection c = DriverManager.getConnection(url)) { return q(c, "SELECT count(*) FROM t"); } });
        Connection rwHolder = DriverManager.getConnection(url, mode("READ_WRITE"));
        step("7 holder RW, session no props", () -> { try (Connection c = DriverManager.getConnection(url)) { return q(c, "SELECT count(*) FROM t"); } });
        step("8 holder RW, session RO", () -> { try (Connection c = DriverManager.getConnection(url, mode("READ_ONLY"))) { return q(c, "SELECT count(*) FROM t"); } });
        rwHolder.close();
        step("9 RO on a missing file", () -> { try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + dir + "/missing.duckdb", mode("READ_ONLY"))) { return q(c, "SELECT 1"); } });
        step("10 RW (no props) on a missing file", () -> { try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + dir + "/missing2.duckdb")) { return q(c, "SELECT 1") + " created=" + new java.io.File(dir + "/missing2.duckdb").exists(); } });
        Connection h2 = DriverManager.getConnection(url, mode("READ_ONLY"));
        step("11 RO held: another process RO", () -> runOther(dir, "READ_ONLY"));
        step("12 RO held: another process RW", () -> runOther(dir, "READ_WRITE"));
        h2.close();
        java.util.Properties p = mode("READ_ONLY");
        try (Connection c = DriverManager.getConnection(url, p); Statement s = c.createStatement()) {
            System.out.println("RO access_mode: " + q(c, "SELECT current_setting('access_mode')"));
            try { s.execute("DELETE FROM t"); } catch (SQLException e) { System.out.println("RO delete: " + e.getMessage().split("\n")[0]); }
        }
        try (Connection c = DriverManager.getConnection(url, mode("READ_WRITE"))) {
            System.out.println("RW access_mode: " + q(c, "SELECT current_setting('access_mode')"));
        }
        try (Connection c = DriverManager.getConnection(url, p); Statement s = c.createStatement()) {
            s.execute("CREATE TEMPORARY TABLE x AS SELECT * FROM t");
            System.out.println("temp in RO: " + q(c, "SELECT count(*) FROM x"));
            c.setAutoCommit(false); s.execute("SELECT 1"); c.commit(); c.setAutoCommit(true);
            System.out.println("transaction in RO: ok");
        }
    }
    static String runOther(String dir, String m) throws Exception {
        Process p = new ProcessBuilder("java", "-cp", System.getProperty("java.class.path"), "KeptFile$Other", dir, m).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()).trim();
        p.waitFor();
        return out.lines().filter(l -> !l.startsWith("Picked up")).reduce("", (x, y) -> x + y);
    }
    public static class Other {
        public static void main(String[] a) {
            try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + a[0] + "/t.duckdb", mode(a[1]))) {
                System.out.println("opened, count " + q(c, "SELECT count(*) FROM t"));
            } catch (Exception e) { System.out.println("FAIL " + e.getMessage().split("\n")[0]); }
        }
    }
}
