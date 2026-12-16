// RECORD (2026-12-12): the driver's chunked results on a query that fails late (HOMEWORK.md, section 17). Scratch,
//   not built by Bazel: java --enable-native-access=ALL-UNNAMED -cp <duckdb_jdbc> StreamLateChunked.java
import java.sql.*;
import org.duckdb.*;
public class StreamLateChunked {
    public static void main(String[] a) throws Exception {
        String q = "SELECT CASE WHEN i = 5000000 THEN error('met late') ELSE CAST(i AS VARCHAR) END FROM range(10000000) t(i)";
        for (String url : new String[] {"jdbc:duckdb:", "jdbc:duckdb:;jdbc_stream_results=true"}) {
            try (Connection c = DriverManager.getConnection(url); PreparedStatement ps = c.prepareStatement(q)) {
                long n = 0;
                try (DuckDBChunkedResult r = ps.unwrap(DuckDBPreparedStatement.class).query()) {
                    while (r.nextChunk()) { n += r.chunk().rowCount(); }
                    System.out.println(url + " chunked read all " + n);
                } catch (Exception e) {
                    System.out.println(url + " chunked failed after " + n + ": " + e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).split("\n")[0]);
                }
            }
        }
    }
}
