import java.sql.*;

/**
 * What lite's PostgreSQL read sends, case by case, each case marked in the server's statement log (HOMEWORK.md 22;
 * the user's question on D10, 2026-12-13: "what do we send and how? Why not on the connection?"). Run on a scratch
 * PostgreSQL 16.15 started by hand with log_statement=all on 127.0.0.1:54331 (user postgres, trust), pgjdbc 42.7.13:
 *
 *   java -cp postgresql-42.7.13.jar PgWire.java
 */
public class PgWire {
    static final String URL = "jdbc:postgresql://127.0.0.1:54331/postgres";

    public static void main(String[] args) throws Exception {
        try (Connection c = DriverManager.getConnection(URL, "postgres", ""); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS t AS SELECT g AS id FROM generate_series(1, 3500) g");
        }
        // A: as built (JdbcStatements.cursorRead -> inSnapshot(TRANSACTION)): per read
        try (Connection c = DriverManager.getConnection(URL, "postgres", "")) {
            mark(c, "A as built: one read in its own transaction");
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            int n = read(c, 1000);
            c.commit();
            c.setAutoCommit(auto);
            mark(c, "A after: the session back in autocommit, rows=" + n);
            System.out.println("A rows=" + n + " autocommit after=" + c.getAutoCommit());
        }
        // B: autocommit left on, the fetch size asked: what pgjdbc does then
        try (Connection c = DriverManager.getConnection(URL, "postgres", "")) {
            mark(c, "B autocommit on, fetch size 1000");
            System.out.println("B rows=" + read(c, 1000));
        }
        // C: on the connection: autocommit off for its life, the fetch size a URL setting
        try (Connection c = DriverManager.getConnection(URL + "?defaultRowFetchSize=1000", "postgres", "")) {
            c.setAutoCommit(false);
            mark(c, "C on the connection: request 1");
            System.out.println("C rows=" + read(c, 0));
            // between requests: what the server sees, and what a schema change on t does
            try (Connection other = DriverManager.getConnection(URL, "postgres", ""); Statement o = other.createStatement()) {
                try (ResultSet rs = o.executeQuery("SELECT state FROM pg_stat_activity WHERE pid <> pg_backend_pid()"
                        + " AND datname = 'postgres' AND state IS NOT NULL AND backend_type = 'client backend'")) {
                    while (rs.next()) System.out.println("C between requests, the kept connection is: " + rs.getString(1));
                }
                o.execute("SET lock_timeout = '1s'");
                try {
                    o.execute("ALTER TABLE t ADD COLUMN x int");
                    System.out.println("C schema change: ran");
                } catch (SQLException e) {
                    System.out.println("C schema change: " + e.getMessage());
                }
            }
        }
    }

    static int read(Connection c, int fetch) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT id FROM t ORDER BY id")) {
            if (fetch > 0) st.setFetchSize(fetch);
            int n = 0;
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) n++;
            }
            return n;
        }
    }

    static void mark(Connection c, String what) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("SELECT '---- " + what + "'");
        }
    }
}
