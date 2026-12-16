// RECORD (2026-12-12): a query that fails late, read whole and streamed (HOMEWORK.md, section 17). Scratch, not built
//   by Bazel: java --enable-native-access=ALL-UNNAMED -cp <duckdb_jdbc> StreamLate.java "<the statement>"
import java.sql.*;
public class StreamLate {
    public static void main(String[] a) throws Exception {
        for (String url : new String[] {"jdbc:duckdb:", "jdbc:duckdb:;jdbc_stream_results=true"}) {
            try (Connection c = DriverManager.getConnection(url); Statement st = c.createStatement()) {
                long n = 0;
                try (ResultSet rs = st.executeQuery(a[0])) {
                    while (rs.next()) { n++; }
                    System.out.println(url + " read all " + n);
                } catch (SQLException e) {
                    System.out.println(url + " failed after " + n + ": " + e.getMessage().split("\n")[0]);
                }
            }
        }
    }
}
