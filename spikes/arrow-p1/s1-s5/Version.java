import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

/** The DuckDB library's version and source id, as the pinned JDBC jar reports them (PRAGMA version). */
public class Version {
    public static void main(String[] a) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:");
                Statement s = c.createStatement();
                ResultSet r = s.executeQuery("PRAGMA version")) {
            while (r.next()) System.out.println(r.getString(1) + " " + r.getString(2));
        }
    }
}
