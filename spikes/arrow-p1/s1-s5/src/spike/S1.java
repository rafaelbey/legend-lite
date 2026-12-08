package spike;

import static java.lang.foreign.ValueLayout.ADDRESS;

import com.legend.arrowipc.ArrowIpc;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/**
 * Spike S1 (docs/ARROW_DATA_PATH_PLAN_2026_12_06.md, P1): DuckDB's ADBC driver through FFM, against the JDBC route.
 * Modes (each prints RESULT lines; times in milliseconds):
 * <pre>
 *   gen    DB ROWS                         the scorecard's BENCH table (ArrowScorecardTest.generate's SQL)
 *   table                                  the AdbcDriver table duckdb_adbc_init fills, slot by slot
 *   jdbc   DB ROWS REPS                    the raw JDBC read, a getter per cell (ArrowScorecardTest.rawRead)
 *   adbc   DB ROWS REPS none|copy|lengths  the ADBC route: execute, get_next, release, and the framer named
 *   file   DB ROWS OUT copy|lengths        the ADBC route's IPC stream written to OUT
 *   hybrid DB ROWS REPS BATCH none|lengths [stream]  JDBC executes; JDBC's own Arrow export (duckdb_jdbc_arrow_stream)
 *   dump   DB ROWS DIR                     the JDBC route's values, from getters, as raw column files (for compare.py)
 *   leak   DB ROWS ITERATIONS none|arrays  full ADBC cycles: RSS, malloc in use, NMT and the release counts
 * </pre>
 */
public final class S1 {

    static final String SQL = "SELECT ID, NAME, AMOUNT, TS, BUCKET FROM BENCH ORDER BY ID";

    public static void main(String[] a) throws Exception {
        switch (a[0]) {
            case "gen" -> gen(Path.of(a[1]), Long.parseLong(a[2]));
            case "table" -> table();
            case "jdbc" -> jdbc(Path.of(a[1]), Long.parseLong(a[2]), Integer.parseInt(a[3]));
            case "adbc" -> adbc(Path.of(a[1]), Long.parseLong(a[2]), Integer.parseInt(a[3]), a[4]);
            case "file" -> file(Path.of(a[1]), Long.parseLong(a[2]), Path.of(a[3]), a[4]);
            case "hybrid" -> hybrid(Path.of(a[1]), Long.parseLong(a[2]), Integer.parseInt(a[3]), Long.parseLong(a[4]),
                    a[5], a.length > 6 && a[6].equals("stream"));
            case "explain" -> {
                try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + a[1]); Statement s = c.createStatement();
                        ResultSet rs = s.executeQuery("EXPLAIN " + SQL)) {
                    while (rs.next()) System.out.println(rs.getString(2));
                }
            }
            case "hfile" ->hybridFile(Path.of(a[1]), Long.parseLong(a[2]), Path.of(a[3]), Long.parseLong(a[4]));
            case "dump" -> dump(Path.of(a[1]), Long.parseLong(a[2]), Path.of(a[3]));
            case "leak" -> leak(Path.of(a[1]), Long.parseLong(a[2]), Integer.parseInt(a[3]), a[4]);
            default -> throw new IllegalArgumentException(a[0]);
        }
    }

    static void gen(Path db, long rows) throws Exception {
        Files.deleteIfExists(db);
        Files.deleteIfExists(Path.of(db + ".wal"));
        long t0 = System.nanoTime();
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + db); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE BENCH AS SELECT CAST(i AS BIGINT) AS ID, 'name' || CAST(i AS VARCHAR) AS NAME,"
                    + " CAST(CAST(i AS DECIMAL(18,2)) / 7 AS DECIMAL(18,2)) AS AMOUNT,"
                    + " TIMESTAMP '2024-01-01 00:00:00' + INTERVAL (i % 86400) SECOND AS TS,"
                    + " CASE WHEN i % 10 = 0 THEN NULL ELSE CAST(i % 1000 AS INTEGER) END AS BUCKET"
                    + " FROM range(" + rows + ") t(i)");
        }
        System.out.printf("generated %d rows in %s (%d bytes) in %.0f ms%n", rows, db, Files.size(db),
                (System.nanoTime() - t0) / 1e6);
    }

    static void table() throws Exception {
        SymbolLookup lib = Native.duckdbThroughJdbcLoader();
        Adbc.Driver d = new Adbc.Driver(lib);
        Native.Image img = Native.image(d.initAddress);
        System.out.println("duckdb_adbc_init at 0x" + Long.toHexString(d.initAddress.address()) + " in " + img.file()
                + " (base 0x" + Long.toHexString(img.base()) + ")");
        int set = 0, outside = 0;
        for (int i = 0; i < Adbc.SLOTS.length; i++) {
            MemorySegment p = d.slotPointer(i);
            String where = "";
            if (!p.equals(MemorySegment.NULL)) {
                set++;
                Native.Image pi = Native.image(p);
                if (pi.base() != img.base()) outside++;
                where = pi.base() == img.base() ? " (in the image" + (pi.symbol() == null ? "" : ", " + pi.symbol()) + ")"
                        : " (OUTSIDE the image: " + pi.file() + ")";
            }
            System.out.printf("  slot %2d %-28s %s%s%n", i, Adbc.SLOTS[i] + (i >= Adbc.SLOTS_1_0_0 ? " [1.1]" : ""),
                    p.equals(MemorySegment.NULL) ? "NULL" : "0x" + Long.toHexString(p.address()), where);
        }
        System.out.println("RESULT table.slots_set=" + set + " of " + Adbc.SLOTS.length + "; outside the image " + outside);

        // The same entry asked for ADBC 1.1.0 (ADBC_VERSION_1_1_0 = 1001000): a driver asked for 1.0.0 leaves the 1.1
        // slots NULL whatever it supports, so the 1.0.0 table alone cannot say whether cancel exists.
        java.lang.invoke.MethodHandle init = Adbc.L.downcallHandle(d.initAddress,
                java.lang.foreign.FunctionDescriptor.of(java.lang.foreign.ValueLayout.JAVA_BYTE,
                        java.lang.foreign.ValueLayout.JAVA_INT, java.lang.foreign.ValueLayout.ADDRESS,
                        java.lang.foreign.ValueLayout.ADDRESS));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment t11 = arena.allocate(Adbc.DRIVER_SIZE, 8), err = arena.allocate(Adbc.ERROR_SIZE, 8);
            int st;
            try {
                st = ((byte) init.invokeExact(1_001_000, t11, err)) & 0xFF;
            } catch (Throwable x) {
                throw new IllegalStateException(x);
            }
            String message = "";
            if (!err.get(java.lang.foreign.ValueLayout.ADDRESS, Adbc.ERROR_RELEASE).equals(MemorySegment.NULL)) {
                MemorySegment m = err.get(java.lang.foreign.ValueLayout.ADDRESS, Adbc.ERROR_MESSAGE);
                message = m.equals(MemorySegment.NULL) ? " (no message)" : " \"" + m.reinterpret(Long.MAX_VALUE).getString(0) + "\"";
                Adbc.releaseAt(err, Adbc.ERROR_RELEASE);
            }
            int set11 = 0, set11Only = 0;
            List<String> nulls = new java.util.ArrayList<>();
            for (int i = 0; i < Adbc.SLOTS.length; i++) {
                if (!t11.getAtIndex(java.lang.foreign.ValueLayout.ADDRESS, i).equals(MemorySegment.NULL)) {
                    set11++;
                    if (i >= Adbc.SLOTS_1_0_0) set11Only++;
                } else {
                    nulls.add(Adbc.SLOTS[i]);
                }
            }
            System.out.println("table_1_1_0: NULL slots " + nulls);
            String cancel = "ConnectionCancel " + (t11.getAtIndex(java.lang.foreign.ValueLayout.ADDRESS,
                    Adbc.slot("ConnectionCancel")).equals(MemorySegment.NULL) ? "NULL" : "set") + ", StatementCancel "
                    + (t11.getAtIndex(java.lang.foreign.ValueLayout.ADDRESS, Adbc.slot("StatementCancel"))
                            .equals(MemorySegment.NULL) ? "NULL" : "set");
            System.out.println("RESULT table_1_1_0: duckdb_adbc_init(1001000) status " + st + message + "; slots set "
                    + set11 + " of " + Adbc.SLOTS.length + ", of them 1.1 slots " + set11Only + "; " + cancel);
        }
    }

    // -- JDBC ---------------------------------------------------------------------------------

    static void jdbc(Path db, long rows, int reps) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + db)) {
            long[] total = new long[reps + 1], exec = new long[reps + 1];
            for (int r = 0; r <= reps; r++) {
                long t0 = System.nanoTime(), n = 0, t1;
                try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(SQL)) {
                    t1 = System.nanoTime();
                    while (rs.next()) {
                        rs.getLong(1);
                        rs.getString(2);
                        rs.getBigDecimal(3);
                        rs.getObject(4, LocalDateTime.class);
                        rs.getInt(5);
                        n++;
                    }
                }
                long t2 = System.nanoTime();
                if (n != rows) throw new IllegalStateException("drained " + n + " of " + rows);
                total[r] = t2 - t0;
                exec[r] = t1 - t0;
                System.out.printf("jdbc %s: total %.0f ms (executeQuery %.0f ms, getters %.0f ms)%n",
                        r == 0 ? "warm-up" : "rep " + r, total[r] / 1e6, exec[r] / 1e6, (t2 - t1) / 1e6);
            }
            stats("jdbc.total_ms", total);
            stats("jdbc.execute_ms", exec);
        }
    }

    static void stats(String name, long[] withWarmup) {
        long[] v = Arrays.copyOfRange(withWarmup, 1, withWarmup.length);
        long[] s = v.clone();
        Arrays.sort(s);
        System.out.printf("RESULT %s median=%.1f min=%.1f reps=%d all=%s%n", name, s[s.length / 2] / 1e6, s[0] / 1e6,
                s.length, Arrays.toString(Arrays.stream(v).mapToObj(x -> String.format("%.0f", x / 1e6)).toArray()));
    }

    // -- ADBC ---------------------------------------------------------------------------------

    /** One read of SQL over a connection; times into t: [total, execute, schema, next, frame, release]. */
    static Frames.CrcSink read(Adbc.Connection conn, long rows, String framer, Frames.Sink sinkOrNull, long[] t,
            boolean plantLeak) {
        Frames.Sink sink = sinkOrNull != null ? sinkOrNull : new Frames.CrcSink();
        long t0 = System.nanoTime();
        try (Arena arena = Arena.ofConfined()) {
            Adbc.Statement st = conn.statement(arena, SQL);
            MemorySegment stream = arena.allocate(CData.STREAM_SIZE, 8);
            st.execute(arena, stream);
            long t1 = System.nanoTime();
            List<CData.Column> cols = CData.schema(stream, arena);
            if (!framer.equals("none")) sink.bytes(Frames.schemaMessage(cols));
            long t2 = System.nanoTime();
            MemorySegment array = arena.allocate(CData.ARRAY_SIZE, 8);
            long n = 0, next = 0, frame = 0, release = 0;
            while (true) {
                long a0 = System.nanoTime();
                long len = CData.next(stream, array);
                long a1 = System.nanoTime();
                next += a1 - a0;
                if (len < 0) break;
                n += len;
                if (!framer.equals("none")) {
                    CData.ColumnBuffers[] b = CData.columns(array, cols);
                    if (framer.equals("copy")) Frames.copyFramed(len, b, sink);
                    else Frames.lengthsFramed(len, b, sink);
                }
                long a2 = System.nanoTime();
                frame += a2 - a1;
                if (!plantLeak) CData.releaseArray(array);
                else array.fill((byte) 0);   // the planted leak: the batch dropped without its release
                release += System.nanoTime() - a2;
            }
            if (!framer.equals("none")) sink.bytes(ArrowIpc.end());
            long r0 = System.nanoTime();
            CData.releaseStream(stream);
            st.close();
            release += System.nanoTime() - r0;
            if (n != rows) throw new IllegalStateException("read " + n + " rows of " + rows);
            long end = System.nanoTime();
            t[0] = end - t0;
            t[1] = t1 - t0;
            t[2] = t2 - t1;
            t[3] = next;
            t[4] = frame;
            t[5] = release;
        }
        return sink instanceof Frames.CrcSink c ? c : null;
    }

    static Adbc.Database open(Adbc.Driver d, Arena arena, Path db) {
        return d.database(arena, "path", db.toString());
    }

    static void adbc(Path db, long rows, int reps, String framer) throws Exception {
        long l0 = System.nanoTime();
        SymbolLookup lib = Native.duckdbThroughJdbcLoader();
        Adbc.Driver d = new Adbc.Driver(lib);
        long l1 = System.nanoTime();
        Arena global = Arena.ofConfined();
        Adbc.Database database = open(d, global, db);
        Adbc.Connection conn = database.connect(global);
        long l2 = System.nanoTime();
        System.out.printf("library load + driver init %.0f ms; database init + connection %.0f ms%n", (l1 - l0) / 1e6,
                (l2 - l1) / 1e6);
        String[] names = {"total", "execute", "schema", "next", "frame", "release"};
        long[][] t = new long[names.length][reps + 1];
        for (int r = 0; r <= reps; r++) {
            long[] one = new long[names.length];
            Frames.CrcSink sink = read(conn, rows, framer, null, one, false);
            for (int k = 0; k < names.length; k++) t[k][r] = one[k];
            System.out.printf("adbc[%s] %s: total %.0f ms (execute %.0f, schema %.1f, get_next %.0f, frame %.0f,"
                    + " release %.0f) bytes %d crc %08x%n", framer, r == 0 ? "warm-up" : "rep " + r, one[0] / 1e6,
                    one[1] / 1e6, one[2] / 1e6, one[3] / 1e6, one[4] / 1e6, one[5] / 1e6, sink.count(), sink.crc());
        }
        for (int k = 0; k < names.length; k++) stats("adbc." + framer + "." + names[k] + "_ms", t[k]);
        conn.close();
        database.close();
        global.close();
        System.out.println("RESULT counts " + Adbc.COUNTS + " balanced=" + Adbc.COUNTS.balanced());
    }

    static void file(Path db, long rows, Path out, String framer) throws Exception {
        Adbc.Driver d = new Adbc.Driver(Native.duckdbThroughJdbcLoader());
        try (Arena global = Arena.ofConfined(); Frames.FileSink sink = new Frames.FileSink(out)) {
            Adbc.Database database = open(d, global, db);
            Adbc.Connection conn = database.connect(global);
            long[] t = new long[6];
            read(conn, rows, framer, sink, t, false);
            System.out.printf("RESULT file[%s] %s %d bytes in %.0f ms%n", framer, out, sink.count(), t[0] / 1e6);
            conn.close();
            database.close();
        }
        System.out.println("RESULT counts " + Adbc.COUNTS + " balanced=" + Adbc.COUNTS.balanced());
    }

    // -- JDBC executes, JDBC's own Arrow export is read through FFM -----------------------------

    static java.lang.reflect.Field resultRef;
    static java.lang.reflect.Method arrowStream;

    /** The ArrowArrayStream DuckDB's JNI makes of a JDBC result ({@code duckdb_jdbc_arrow_stream}, what the public
     *  {@code DuckDBResultSet.arrowExportStream} calls before handing the pointer to Arrow Java), reached
     *  reflectively: the public method needs Apache Arrow Java on the class path. */
    static MemorySegment jdbcArrowStream(ResultSet rs, long batch) throws Exception {
        if (resultRef == null) {
            resultRef = Class.forName("org.duckdb.DuckDBResultSet").getDeclaredField("resultRef");
            resultRef.setAccessible(true);
            arrowStream = Class.forName("org.duckdb.DuckDBNative").getDeclaredMethod("duckdb_jdbc_arrow_stream",
                    java.nio.ByteBuffer.class, long.class);
            arrowStream.setAccessible(true);
        }
        long p = (long) arrowStream.invoke(null, resultRef.get(rs), batch);
        Adbc.COUNTS.streamsOpened++;
        return MemorySegment.ofAddress(p).reinterpret(CData.STREAM_SIZE);
    }

    static void hybrid(Path db, long rows, int reps, long batch, String framer, boolean streaming) throws Exception {
        Native.duckdbThroughJdbcLoader();
        Properties props = new Properties();
        if (streaming) props.setProperty("jdbc_stream_results", "true");
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + db, props)) {
            String[] names = {"total", "execute", "next", "frame"};
            long[][] t = new long[names.length][reps + 1];
            for (int r = 0; r <= reps; r++) {
                Frames.CrcSink sink = new Frames.CrcSink();
                long t0 = System.nanoTime(), t1, n = 0, next = 0, frame = 0, batches = 0;
                try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(SQL); Arena arena = Arena.ofConfined()) {
                    MemorySegment stream = jdbcArrowStream(rs, batch);
                    t1 = System.nanoTime();
                    List<CData.Column> cols = CData.schema(stream, arena);
                    if (!framer.equals("none")) sink.bytes(Frames.schemaMessage(cols));
                    MemorySegment array = arena.allocate(CData.ARRAY_SIZE, 8);
                    while (true) {
                        long a0 = System.nanoTime();
                        long len = CData.next(stream, array);
                        long a1 = System.nanoTime();
                        next += a1 - a0;
                        if (len < 0) break;
                        n += len;
                        batches++;
                        if (!framer.equals("none")) Frames.lengthsFramed(len, CData.columns(array, cols), sink);
                        CData.releaseArray(array);
                        frame += System.nanoTime() - a1;
                    }
                    if (!framer.equals("none")) sink.bytes(ArrowIpc.end());
                    CData.releaseOwnedStream(stream);
                }
                long t2 = System.nanoTime();
                if (n != rows) throw new IllegalStateException("read " + n + " of " + rows);
                t[0][r] = t2 - t0;
                t[1][r] = t1 - t0;
                t[2][r] = next;
                t[3][r] = frame;
                System.out.printf("hybrid[%s,batch %d,%s] %s: total %.0f ms (executeQuery + export %.0f, get_next %.0f,"
                        + " frame+release %.0f) batches %d bytes %d crc %08x%n", framer, batch,
                        streaming ? "streamed" : "materialized", r == 0 ? "warm-up" : "rep " + r, t[0][r] / 1e6,
                        t[1][r] / 1e6, next / 1e6, frame / 1e6, batches, sink.count(), sink.crc());
            }
            for (int k = 0; k < names.length; k++) {
                stats("hybrid." + (streaming ? "streamed" : "materialized") + ".b" + batch + "." + framer + "." + names[k]
                        + "_ms", t[k]);
            }
        }
        System.out.println("RESULT counts " + Adbc.COUNTS + " balanced=" + Adbc.COUNTS.balanced());
    }

    /** The hybrid route's IPC stream written to {@code out} (lengths framer), for compare.py. */
    static void hybridFile(Path db, long rows, Path out, long batch) throws Exception {
        Native.duckdbThroughJdbcLoader();
        long n = 0;
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + db); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(SQL); Arena arena = Arena.ofConfined();
                Frames.FileSink sink = new Frames.FileSink(out)) {
            MemorySegment stream = jdbcArrowStream(rs, batch);
            List<CData.Column> cols = CData.schema(stream, arena);
            sink.bytes(Frames.schemaMessage(cols));
            MemorySegment array = arena.allocate(CData.ARRAY_SIZE, 8);
            for (long len; (len = CData.next(stream, array)) >= 0; ) {
                n += len;
                Frames.lengthsFramed(len, CData.columns(array, cols), sink);
                CData.releaseArray(array);
            }
            sink.bytes(ArrowIpc.end());
            CData.releaseOwnedStream(stream);
            System.out.println("RESULT hfile " + out + " " + sink.count() + " bytes, " + n + " rows; formats "
                    + cols.stream().map(CData.Column::format).toList());
        }
        if (n != rows) throw new IllegalStateException("read " + n + " of " + rows);
        System.out.println("RESULT counts " + Adbc.COUNTS + " balanced=" + Adbc.COUNTS.balanced());
    }

    // -- the JDBC route's values, for compare.py --------------------------------------------------

    static void dump(Path db, long rows, Path dir) throws Exception {
        Files.createDirectories(dir);
        int n = Math.toIntExact(rows);
        ByteBuffer ids = ByteBuffer.allocate(8 * n).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer amounts = ByteBuffer.allocate(16 * n).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer ts = ByteBuffer.allocate(8 * n).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer buckets = ByteBuffer.allocate(4 * n).order(ByteOrder.LITTLE_ENDIAN);
        byte[] bucketValid = new byte[(n + 7) / 8];
        ByteBuffer nameOffsets = ByteBuffer.allocate(4 * (n + 1)).order(ByteOrder.LITTLE_ENDIAN);
        java.io.ByteArrayOutputStream names = new java.io.ByteArrayOutputStream(16 * n);
        long nullBuckets = 0;
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + db);
                Statement s = c.createStatement(); ResultSet rs = s.executeQuery(SQL);
                PrintWriter sample = new PrintWriter(Files.newBufferedWriter(dir.resolve("sample.tsv")))) {
            int i = 0;
            nameOffsets.putInt(0);
            while (rs.next()) {
                long id = rs.getLong(1);
                String name = rs.getString(2);
                BigDecimal amount = rs.getBigDecimal(3);
                LocalDateTime when = rs.getObject(4, LocalDateTime.class);
                int bucket = rs.getInt(5);
                boolean bucketNull = rs.wasNull();
                ids.putLong(id);
                byte[] nb = name.getBytes(StandardCharsets.UTF_8);
                names.write(nb, 0, nb.length);
                nameOffsets.putInt(names.size());
                if (amount.scale() != 2) throw new IllegalStateException("row " + i + ": scale " + amount.scale());
                byte[] be = amount.unscaledValue().toByteArray();
                byte[] le = new byte[16];
                for (int k = 0; k < be.length; k++) le[k] = be[be.length - 1 - k];
                if (amount.signum() < 0) for (int k = be.length; k < 16; k++) le[k] = -1;
                amounts.put(le);
                if (when.getNano() % 1000 != 0) throw new IllegalStateException("row " + i + ": sub-microsecond");
                ts.putLong(when.toEpochSecond(ZoneOffset.UTC) * 1_000_000L + when.getNano() / 1000);
                buckets.putInt(bucketNull ? 0 : bucket);
                if (!bucketNull) bucketValid[i >>> 3] |= (byte) (1 << (i & 7));
                else nullBuckets++;
                if (i % 9973 == 0 || i == n - 1) {
                    sample.println(i + "\t" + id + "\t" + name + "\t" + amount.toPlainString() + "\t" + when + "\t"
                            + (bucketNull ? "NULL" : Integer.toString(bucket)));
                }
                i++;
            }
            if (i != n) throw new IllegalStateException("dumped " + i + " of " + n);
        }
        Files.write(dir.resolve("ID.i64"), ids.array());
        Files.write(dir.resolve("NAME.offsets"), nameOffsets.array());
        Files.write(dir.resolve("NAME.data"), names.toByteArray());
        Files.write(dir.resolve("AMOUNT.i128"), amounts.array());
        Files.write(dir.resolve("TS.us"), ts.array());
        Files.write(dir.resolve("BUCKET.i32"), buckets.array());
        Files.write(dir.resolve("BUCKET.validity"), bucketValid);
        Files.writeString(dir.resolve("meta.txt"), "rows=" + n + "\nnull_buckets=" + nullBuckets + "\n");
        System.out.println("RESULT dump " + n + " rows, " + nullBuckets + " NULL buckets, to " + dir);
    }

    // -- release and leaks --------------------------------------------------------------------------

    static void leak(Path db, long rows, int iterations, String plant) throws Exception {
        Adbc.Driver d = new Adbc.Driver(Native.duckdbThroughJdbcLoader());
        boolean planted = plant.equals("arrays");
        long[] nmt0 = Native.nmt();
        long rss0 = Native.rssKiB(), mal0 = Native.mallocInUse();
        System.out.printf("before: rss %d KiB, malloc in use %d KiB, NMT committed %d KiB, NMT malloc %d KiB,"
                + " NMT Other %d KiB%n", rss0, mal0 / 1024, nmt0[0], nmt0[1], nmt0[2]);
        long[] rss = new long[iterations], mal = new long[iterations], nmtC = new long[iterations],
                nmtM = new long[iterations];
        for (int it = 0; it < iterations; it++) {
            long t0 = System.nanoTime();
            try (Arena arena = Arena.ofConfined()) {
                Adbc.Database database = open(d, arena, db);
                Adbc.Connection conn = database.connect(arena);
                read(conn, rows, "lengths", null, new long[6], planted);
                conn.close();
                database.close();
            }
            long[] n = Native.nmt();
            rss[it] = Native.rssKiB();
            mal[it] = Native.mallocInUse();
            nmtC[it] = n[0];
            nmtM[it] = n[1];
            System.out.printf("iteration %2d: %.0f ms, rss %d KiB, malloc in use %d KiB, NMT committed %d KiB,"
                    + " NMT malloc %d KiB, NMT Other %d KiB; %s%n", it + 1, (System.nanoTime() - t0) / 1e6, rss[it],
                    mal[it] / 1024, n[0], n[1], n[2], Adbc.COUNTS);
        }
        int from = Math.min(5, iterations - 2);
        System.out.printf("RESULT leak[%s] iterations=%d rss_KiB first=%d after_warmup(it %d)=%d last=%d slope=%.0f KiB/it;"
                + " malloc_KiB after_warmup=%d last=%d slope=%.0f KiB/it; NMT_committed_KiB before=%d last=%d slope=%.1f;"
                + " NMT_malloc_KiB before=%d last=%d%n", plant, iterations, rss[0], from + 1, rss[from],
                rss[iterations - 1], slope(rss, from), mal[from] / 1024, mal[iterations - 1] / 1024,
                slope(mal, from) / 1024, nmt0[0], nmtC[iterations - 1], slope(nmtC, from), nmt0[1],
                nmtM[iterations - 1]);
        System.out.println("RESULT counts " + Adbc.COUNTS + " balanced=" + Adbc.COUNTS.balanced());
    }

    /** Least-squares slope per iteration of v[from..]. */
    static double slope(long[] v, int from) {
        int n = v.length - from;
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (int i = from; i < v.length; i++) {
            sx += i;
            sy += v[i];
            sxx += (double) i * i;
            sxy += (double) i * v[i];
        }
        return (n * sxy - sx * sy) / (n * sxx - sx * sx);
    }
}
