// The serving path, step 4: H2's LAZY_QUERY_EXECUTION on the pinned 2.5.252 (HOMEWORK.md 21, 2026-12-13).
// Run: java -Xmx1g -cp h2-2.5.252.jar H2Lazy.java
import java.sql.*;

public class H2Lazy {
    public static void main(String[] a) throws Exception {
        for (String lazy : new String[] {"0", "1"}) {
            String url = "jdbc:h2:mem:p" + lazy + ";LAZY_QUERY_EXECUTION=" + lazy;
            try (Connection c = DriverManager.getConnection(url)) {
                try (Statement s = c.createStatement()) {
                    s.execute("CREATE TABLE T AS SELECT X AS ID, CASE WHEN X = 50000 THEN 0 ELSE 1 END AS D FROM SYSTEM_RANGE(1, 100000)");
                }
                System.out.println("== LAZY " + lazy);
                // 1. a late failure: rows before it?
                int n = 0;
                try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT ID / D FROM T")) {
                    while (r.next()) n++;
                    System.out.println("late failure: read all " + n + " (no failure?)");
                } catch (SQLException e) {
                    System.out.println("late failure: after " + n + " rows: " + e.getErrorCode() + " " + e.getMessage().split("\n")[0]);
                }
                // 2. a second statement while a lazy result is open
                try (Statement s1 = c.createStatement(); ResultSet r1 = s1.executeQuery("SELECT ID FROM T ORDER BY ID")) {
                    r1.next(); r1.next();
                    long at = r1.getLong(1);
                    try (Statement s2 = c.createStatement(); ResultSet r2 = s2.executeQuery("SELECT COUNT(*) FROM T")) {
                        r2.next();
                        System.out.println("second query while open: " + r2.getLong(1));
                    }
                    try (Statement s3 = c.createStatement()) {
                        s3.execute("CREATE TEMP TABLE X(A INT)");
                        s3.execute("INSERT INTO X VALUES (1)");
                        System.out.println("DDL + insert while open: ok");
                    } catch (SQLException e) {
                        System.out.println("DDL while open: " + e.getErrorCode() + " " + e.getMessage().split("\n")[0]);
                    }
                    int more = 0; long last = at;
                    boolean ordered = true;
                    while (r1.next()) { long v = r1.getLong(1); if (v != last + 1) ordered = false; last = v; more++; }
                    System.out.println("first result read on after: " + more + " more rows, in order " + ordered + ", last " + last);
                } catch (SQLException e) {
                    System.out.println("open result after second statement: " + e.getErrorCode() + " " + e.getMessage().split("\n")[0]);
                }
                // 3. which shapes stream: first row time for 2M rows
                try (Statement s = c.createStatement()) {
                    s.execute("CREATE TABLE BIG AS SELECT X AS ID, 'text text text text text text text text ' || X AS S FROM SYSTEM_RANGE(1, 300000)");
                }
                for (String q : new String[] {"SELECT * FROM BIG", "SELECT * FROM BIG ORDER BY ID", "SELECT * FROM BIG ORDER BY S",
                        "SELECT DISTINCT S FROM BIG", "SELECT ID, ROW_NUMBER() OVER (ORDER BY ID) FROM BIG", "SELECT S, COUNT(*) FROM BIG GROUP BY S"}) {
                    long t0 = System.nanoTime();
                    try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) {
                        r.next();
                        long first = (System.nanoTime() - t0) / 1_000_000;
                        System.out.println("first row " + first + " ms: " + q);
                    }
                }
            }
        }
    }
}
