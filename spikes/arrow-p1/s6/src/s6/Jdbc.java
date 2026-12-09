package s6;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import net.snowflake.client.api.resultset.SnowflakeResultSet;
import net.snowflake.client.api.resultset.SnowflakeResultSetSerializable;

/**
 * S6's JDBC rows, on the same link, query and session settings as the ADBC rows, in a JVM that never loads the ADBC
 * driver: the pinned snowflake-jdbc 4.4.0 (tools/deps/jars_table.bzl), {@code getObject} on every cell, as the earlier
 * measurement's two JDBC routes (docs/GATES.md, the Arrow ceiling, 2026-11-01).
 *
 * <pre>
 *   jdbc1  ROWS WARM REPS   one thread
 *   jdbc8  ROWS WARM REPS   getResultSetSerializables (16 MiB parts) read on 8 threads
 * </pre>
 */
public final class Jdbc {

    static final long PART_BYTES = 16L << 20;

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        long rows = Long.parseLong(args[1]);
        int warm = Integer.parseInt(args[2]), reps = Integer.parseInt(args[3]);
        Sf sf = new Sf();
        long t0 = System.nanoTime();
        try (Connection c = DriverManager.getConnection(sf.jdbcUrl(), sf.jdbcProperties());
                Statement st = c.createStatement()) {
            System.out.println("CONNECTED in " + (System.nanoTime() - t0) / 1_000_000 + " ms; MEM " + S6.mem());
            for (String s : Sf.SESSION) st.execute(s);
            try (ResultSet r = st.executeQuery("SHOW PARAMETERS LIKE 'JDBC_QUERY_RESULT_FORMAT' IN SESSION")) {
                while (r.next()) System.out.println("SESSION " + r.getString("key") + " = " + r.getString("value"));
            }
            for (int i = 0; i < warm + reps; i++) {
                String label = (i < warm ? "WARM " : "ROW ") + mode + " rep=" + (i < warm ? i + 1 : i - warm + 1);
                long[] r0 = Proc.rusage();
                long s0 = System.nanoTime();
                Tally t;
                try (ResultSet rs = st.executeQuery(Sf.sql(rows))) {
                    long exec = System.nanoTime() - s0;
                    t = mode.equals("jdbc1") ? read(rs, s0) : parallel(rs, s0, sf.accountUrl());
                    t.exec = exec;
                }
                long total = System.nanoTime() - s0;
                long[] r1 = Proc.rusage();
                long cpu = (r1[0] - r0[0]) + (r1[1] - r0[1]);
                double after = (total - t.first.get()) / 1e9;
                System.out.println(String.format("%s rows=%d parts=%d exec_ms=%d first_ms=%d total_ms=%d rows_per_s=%.0f"
                                + " rows_per_s_after_first=%.0f cpu_ms=%d id_sum=%d bucket_nulls=%d%s %s",
                        label, t.rows.get(), t.parts, t.exec / 1_000_000, t.first.get() / 1_000_000, total / 1_000_000,
                        t.rows.get() / (total / 1e9), t.rows.get() / after, cpu / 1_000_000, t.idSum.get(),
                        t.nulls.get(), t.sizes, S6.mem()));
                long want = rows * (rows - 1) / 2;
                boolean ok = t.rows.get() == rows && t.idSum.get() == want && t.nulls.get() == (rows + 9) / 10;
                System.out.println("  " + (ok ? "VALUES OK" : "VALUES WRONG"));
            }
        }
    }

    static final class Tally {
        final AtomicLong rows = new AtomicLong(), idSum = new AtomicLong(), nulls = new AtomicLong(),
                first = new AtomicLong(Long.MAX_VALUE);
        long exec;
        int parts = 1;
        String sizes = "";
    }

    static Tally read(ResultSet rs, long s0) throws Exception {
        Tally t = new Tally();
        drain(rs, s0, t);
        return t;
    }

    static void drain(ResultSet rs, long s0, Tally t) throws Exception {
        long rows = 0, sum = 0, nulls = 0;
        boolean first = true;
        while (rs.next()) {
            if (first) {
                long f = System.nanoTime() - s0;
                t.first.accumulateAndGet(f, Math::min);
                first = false;
            }
            sum += ((Number) rs.getObject(1)).longValue();
            rs.getObject(2);
            rs.getObject(3);
            rs.getObject(4);
            if (rs.getObject(5) == null) nulls++;
            rows++;
        }
        t.rows.addAndGet(rows);
        t.idSum.addAndGet(sum);
        t.nulls.addAndGet(nulls);
    }

    static Tally parallel(ResultSet rs, long s0, String accountUrl) throws Exception {
        Tally t = new Tally();
        List<SnowflakeResultSetSerializable> parts =
                rs.unwrap(SnowflakeResultSet.class).getResultSetSerializables(PART_BYTES);
        long compressed = 0, uncompressed = 0;
        for (SnowflakeResultSetSerializable p : parts) {
            compressed += p.getCompressedDataSizeInBytes();
            uncompressed += p.getUncompressedDataSizeInBytes();
        }
        t.parts = parts.size();
        t.sizes = String.format(" compressed=%s uncompressed=%s", Proc.mib(compressed), Proc.mib(uncompressed));
        var config = SnowflakeResultSetSerializable.ResultSetRetrieveConfig.Builder.newInstance()
                .setSfFullURL(accountUrl).build();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (SnowflakeResultSetSerializable p : parts) {
                done.add(pool.submit(() -> {
                    try (ResultSet part = p.getResultSet(config)) {
                        drain(part, s0, t);
                    }
                    return null;
                }));
            }
            for (Future<?> f : done) f.get();
        } finally {
            pool.shutdown();
        }
        return t;
    }
}
