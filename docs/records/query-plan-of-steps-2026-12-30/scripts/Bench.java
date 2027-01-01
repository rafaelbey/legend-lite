import java.nio.file.*; import java.sql.*; import java.util.*;
/** Bench <load.sql> <dir a> <dir b> <queries.tsv> [runs]: loads DuckDB, then times each query's SQL from both dirs (each materialised into a temp table). */
public class Bench {
    static Connection c; static final boolean EXPLAIN = System.getProperty("explain") != null;
    static double[] time(String sql, int runs, long capMs) throws Exception {
        double[] t = new double[runs + 1]; // last = rows
        for (int r = -1; r < runs; r++) {
            final Statement st = c.createStatement(); final Throwable[] err = new Throwable[1]; long t0 = System.nanoTime();
            Thread th = new Thread(() -> { try { st.execute((EXPLAIN ? "EXPLAIN " : "CREATE OR REPLACE TEMP TABLE res AS ") + sql); } catch (Throwable e) { err[0] = e; } });
            th.start(); th.join(capMs);
            if (th.isAlive()) { st.cancel(); th.join(); throw new RuntimeException("over " + capMs / 1000 + " s"); }
            if (err[0] != null) throw new RuntimeException(String.valueOf(err[0].getMessage()).replace('\n', ' '));
            if (r >= 0) t[r] = (System.nanoTime() - t0) / 1e6;
            st.close();
        }
        if (!EXPLAIN) try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT count(*) FROM res")) { rs.next(); t[runs] = rs.getLong(1); }
        return t;
    }
    static String sum() throws Exception {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT bit_xor(hash(res)) FROM res")) { rs.next(); return String.valueOf(rs.getObject(1)); }
        catch (Exception e) { return "?"; }
    }
    static double mid(double[] t, int runs) { double[] s = Arrays.copyOf(t, runs); Arrays.sort(s); return s[runs / 2]; }
    public static void main(String[] a) throws Exception {
        c = DriverManager.getConnection("jdbc:duckdb:");
        try (Statement st = c.createStatement()) { st.execute("SET threads=4"); st.execute("SET memory_limit='9GB'");
            for (String s : Files.readString(Path.of(a[0])).split(";\n")) if (!s.isBlank()) st.execute(s); }
        List<String> names = Files.readAllLines(Path.of(a[3])); int runs = a.length > 4 ? Integer.parseInt(a[4]) : 5;
        System.out.println("query\tn\tchars a\tchars b\tms a\tms b\trows a\trows b\tsame rows");
        for (int i = 1; i <= names.size(); i++) {
            String[] p = names.get(i - 1).split("\t", 3); Path pa = Path.of(a[1], i + ".sql"), pb = Path.of(a[2], i + ".sql");
            if (!Files.exists(pa) || !Files.exists(pb)) { System.out.println(p[0] + "\t" + p[1] + "\tnot planned"); continue; }
            String sa = Files.readString(pa), sb = Files.readString(pb); String ra, rb, rowsA = "", rowsB = "", same = "";
            try { double[] t = time(sa, runs, 180_000); ra = String.format("%.0f", mid(t, runs)); rowsA = String.valueOf((long) t[runs]); same = sum(); } catch (Exception e) { ra = "FAILED: " + e.getMessage(); ra = ra.substring(0, Math.min(90, ra.length())); }
            if (sa.equals(sb)) { rb = "same SQL"; rowsB = rowsA; same = "-"; }
            else { try { double[] t = time(sb, runs, 180_000); rb = String.format("%.0f", mid(t, runs)); rowsB = String.valueOf((long) t[runs]); same = same.equals(sum()) ? "yes" : "NO"; } catch (Exception e) { rb = "FAILED: " + e.getMessage(); rb = rb.substring(0, Math.min(90, rb.length())); same = "?"; } }
            System.out.println(p[0] + "\t" + p[1] + "\t" + sa.length() + "\t" + sb.length() + "\t" + ra + "\t" + rb + "\t" + rowsA + "\t" + rowsB + "\t" + same);
        }
    }
}
