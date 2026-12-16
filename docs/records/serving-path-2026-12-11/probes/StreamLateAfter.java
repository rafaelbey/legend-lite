// RECORD (2026-12-12): what JDBC says after a streamed read was ended by a late failure (HOMEWORK.md, section 17).
//   Scratch, not built by Bazel: java --enable-native-access=ALL-UNNAMED -cp <duckdb_jdbc> StreamLateAfter.java
import java.sql.*;
public class StreamLateAfter {
    interface Try { Object run() throws Exception; }
    static void t(String name, Try t) {
        try { System.out.println("  " + name + " -> " + t.run()); }
        catch (Throwable e) { System.out.println("  " + name + " THROWS " + e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).split("\n")[0]); }
    }
    public static void main(String[] a) throws Exception {
        String q = "SELECT CASE WHEN i = 5000000 THEN error('met late') ELSE CAST(i AS VARCHAR) END FROM range(10000000) t(i)";
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:;jdbc_stream_results=true")) {
            for (boolean prepared : new boolean[] {false, true}) {
                System.out.println(prepared ? "prepared" : "statement");
                Statement st = prepared ? c.prepareStatement(q) : c.createStatement();
                ResultSet rs = prepared ? ((PreparedStatement) st).executeQuery() : st.executeQuery(q);
                long n = 0;
                while (rs.next()) { n++; }
                System.out.println("  rows " + n);
                t("rs.next again", rs::next);
                t("rs.isAfterLast", rs::isAfterLast);
                t("rs.getWarnings", rs::getWarnings);
                t("st.getWarnings", st::getWarnings);
                t("c.getWarnings", c::getWarnings);
                t("rs.getString(1)", () -> rs.getString(1));
                t("rs.getMetaData", () -> rs.getMetaData().getColumnCount());
                t("st.getMoreResults", st::getMoreResults);
                t("st.getUpdateCount", st::getUpdateCount);
                t("rs.isClosed", rs::isClosed);
                t("rs.close", () -> { rs.close(); return "closed"; });
                t("st.close", () -> { st.close(); return "closed"; });
                t("next statement", () -> { try (Statement s2 = c.createStatement(); ResultSet r2 = s2.executeQuery("SELECT 42")) { r2.next(); return r2.getInt(1); } });
            }
        }
    }
}
