import java.sql.*;
import java.time.LocalDateTime;
import java.util.Properties;

/** Step 8a's spike: the same read as CProbe's part 4, through DuckDB's JDBC driver (1.5.6.0), as core reads today:
 *  materialized (core's default), and streamed (jdbc_stream_results). Each cell read by its type's getter. */
public final class JProbe {
    public static void main(String[] args) throws Exception {
        long n = Long.parseLong(args[0]);
        String sql = "SELECT i, i * 1.5 AS d, 'row ' || i AS s, TIMESTAMP '2024-01-01' + to_microseconds(i) AS ts FROM range("
                + n + ") t(i)";
        for (boolean streamed : new boolean[] {false, true}) {
            Properties p = new Properties();
            if (streamed) p.setProperty("jdbc_stream_results", "true");
            try (Connection c = DriverManager.getConnection("jdbc:duckdb:", p); Statement s = c.createStatement()) {
                s.execute("SET TimeZone='UTC'");
                for (int round = 0; round < 4; round++) {
                    long t0 = System.nanoTime(), rows = 0, touch = 0;
                    try (ResultSet rs = s.executeQuery(sql)) {
                        while (rs.next()) {
                            touch += rs.getLong(1);
                            touch += (long) rs.getDouble(2);
                            touch += rs.getString(3).length();
                            touch += rs.getObject(4, LocalDateTime.class).getNano();
                            rows++;
                        }
                    }
                    System.out.printf("  jdbc %s round %d: %d ms (%d rows)%n", streamed ? "streamed" : "materialized",
                            round, (System.nanoTime() - t0) / 1_000_000, rows);
                }
            }
        }
    }
}
