package s6;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.List;

/**
 * Spike S6 of docs/ARROW_DATA_PATH_PLAN_2026_12_06.md (P1): does the Snowflake ADBC driver (Go) run inside the JVM
 * through FFM? Its signal handling, its rate at 10M rows, the process's resident memory; and decision 6's question,
 * the Arrow type of a Snowflake NUMBER(38,0) column. {@code run.sh} runs every mode, each in its own JVM.
 *
 * <pre>
 *   types    LIB                 the stream's schema with use_high_precision true and false (1,000 rows)
 *   adbc     LIB ROWS WARM REPS  the rate: WARM untimed runs, then REPS timed
 *   cycles   LIB ROWS N          N full cycles in one JVM: resident memory and NMT after each
 *   signals  LIB ROWS            the JVM's own signal paths exercised while a stream is in flight (run.sh sends
 *                                SIGQUIT, runs jcmd, then SIGTERM)
 * </pre>
 * (The JDBC rows are {@link Jdbc}'s, in a JVM that never loads the ADBC driver.)
 */
public final class S6 {

    static final String INIT = "AdbcDriverInit";

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        if (mode.startsWith("jdbc")) {
            Jdbc.main(args);
            return;
        }
        Path lib = Path.of(args[1]);
        switch (mode) {
            case "types" -> types(lib);
            case "adbc" -> rate(lib, Long.parseLong(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]));
            case "cycles" -> cycles(lib, Long.parseLong(args[2]), Integer.parseInt(args[3]));
            case "signals" -> signals(lib, Long.parseLong(args[2]));
            default -> throw new IllegalArgumentException(mode);
        }
        System.out.println("COUNTS " + AdbcFfm.COUNTS + (AdbcFfm.COUNTS.balanced() ? " (each released once)" : " (NOT EACH RELEASED ONCE)"));
    }

    /** One connection: the driver loaded once per JVM, a database and a connection with the session's settings. */
    record Session(AdbcFfm.Driver d, MemorySegment db, MemorySegment conn, long connectNanos) {
        static Session open(AdbcFfm.Driver d, Arena arena, boolean highPrecision) throws Exception {
            long t0 = System.nanoTime();
            MemorySegment db = d.database(arena, new Sf().adbcOptions(highPrecision));
            MemorySegment conn = d.connect(arena, db);
            long connect = System.nanoTime() - t0;
            for (String s : Sf.SESSION) drain(d, conn, s);
            return new Session(d, db, conn, connect);
        }

        void close() {
            d.releaseConnection(conn);
            d.releaseDatabase(db);
        }
    }

    static void drain(AdbcFfm.Driver d, MemorySegment conn, String sql) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = d.statement(a, conn, sql);
            MemorySegment stream = a.allocate(AdbcFfm.STREAM_SIZE, 8);
            d.execute(a, st, stream);
            AdbcFfm.schema(stream, a);
            MemorySegment array = a.allocate(AdbcFfm.ARRAY_SIZE, 8);
            while (AdbcFfm.next(stream, array) >= 0) AdbcFfm.releaseArray(array);
            AdbcFfm.releaseStream(stream);
            d.releaseStatement(st);
        }
    }

    /** One query streamed to its end: every batch's ID values summed and BUCKET's nulls counted, then released. */
    record Run(long rows, long batches, long idSum, long bucketNulls, long execNanos, long firstNanos, long totalNanos,
            long cpuNanos, List<AdbcFfm.Column> schema) {
        String line(String label) {
            double total = totalNanos / 1e9, after = (totalNanos - firstNanos) / 1e9;
            return String.format("%s rows=%d batches=%d exec_ms=%d first_ms=%d total_ms=%d rows_per_s=%.0f"
                            + " rows_per_s_after_first=%.0f cpu_ms=%d id_sum=%d bucket_nulls=%d",
                    label, rows, batches, execNanos / 1_000_000, firstNanos / 1_000_000, totalNanos / 1_000_000,
                    rows / total, rows / after, cpuNanos / 1_000_000, idSum, bucketNulls);
        }

        String check(long n) {
            long want = n * (n - 1) / 2;
            boolean ok = rows == n && idSum == want && bucketNulls == (n + 9) / 10;
            return (ok ? "VALUES OK" : "VALUES WRONG") + " (rows " + rows + "/" + n + ", id sum " + idSum + "/" + want
                    + ", bucket nulls " + bucketNulls + "/" + (n + 9) / 10 + ")";
        }
    }

    static Run stream(Session s, String sql) {
        long[] r0 = Proc.rusage();
        long t0 = System.nanoTime();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = s.d().statement(a, s.conn(), sql);
            MemorySegment stream = a.allocate(AdbcFfm.STREAM_SIZE, 8);
            s.d().execute(a, st, stream);
            long exec = System.nanoTime() - t0;
            List<AdbcFfm.Column> cols = AdbcFfm.schema(stream, a);
            String idFormat = cols.get(0).format();
            MemorySegment array = a.allocate(AdbcFfm.ARRAY_SIZE, 8);
            long rows = 0, batches = 0, idSum = 0, nulls = 0, first = -1, n;
            try {
                while ((n = AdbcFfm.next(stream, array)) >= 0) {
                    if (first < 0) first = System.nanoTime() - t0;
                    rows += n;
                    batches++;
                    idSum += AdbcFfm.sum(AdbcFfm.child(array, 0), idFormat);
                    nulls += AdbcFfm.nulls(AdbcFfm.child(array, 4));
                    AdbcFfm.releaseArray(array);
                }
            } finally {
                // a failed get_next (the second run's connection reset, 2026-12-09) still releases the stream and the
                // statement: until then the error path left them, and the counts reported it as a missed release
                AdbcFfm.releaseStream(stream);
                s.d().releaseStatement(st);
            }
            long total = System.nanoTime() - t0;
            long[] r1 = Proc.rusage();
            return new Run(rows, batches, idSum, nulls, exec, first, total, (r1[0] - r0[0]) + (r1[1] - r0[1]), cols);
        }
    }

    static String mem() {
        long[] now = Proc.now(), ru = Proc.rusage();
        return "rss=" + Proc.mib(now[0]) + " peak_rss=" + Proc.mib(ru[2]) + " footprint=" + Proc.mib(Proc.footprint())
                + " threads=" + now[1];
    }

    static AdbcFfm.Driver driver(Path lib) {
        System.out.println("MEM before-load " + mem());
        AdbcFfm.Driver d = new AdbcFfm.Driver(lib, INIT);
        System.out.printf("LOADED %s: load %d ms, %s %d ms, %d of 55 function slots filled; %s%n", lib.getFileName(),
                d.loadNanos / 1_000_000, INIT, d.initNanos / 1_000_000, d.filledSlots(), "MEM " + mem());
        return d;
    }

    static void types(Path lib) throws Exception {
        AdbcFfm.Driver d = driver(lib);
        for (boolean hp : new boolean[] {true, false}) {
            try (Arena a = Arena.ofShared()) {
                Session s = Session.open(d, a, hp);
                Run r = stream(s, Sf.sql(1000));
                System.out.println("TYPES use_high_precision=" + hp + " " + r.check(1000));
                for (AdbcFfm.Column c : r.schema()) {
                    System.out.println("  " + c.name() + " format=" + c.format() + " nullable=" + c.nullable()
                            + " metadata=" + c.metadata());
                }
                s.close();
            }
        }
    }

    static void rate(Path lib, long rows, int warm, int reps) throws Exception {
        AdbcFfm.Driver d = driver(lib);
        try (Arena a = Arena.ofShared()) {
            Session s = Session.open(d, a, true);
            System.out.println("CONNECTED in " + s.connectNanos() / 1_000_000 + " ms; MEM " + mem());
            for (int i = 0; i < warm + reps; i++) {
                Run r = stream(s, Sf.sql(rows));
                String label = (i < warm ? "WARM adbc " : "ROW adbc ") + "rep=" + (i < warm ? i + 1 : i - warm + 1);
                System.out.println(r.line(label) + " " + mem());
                System.out.println("  " + r.check(rows));
            }
            s.close();
        }
    }

    static void cycles(Path lib, long rows, int n) throws Exception {
        AdbcFfm.Driver d = driver(lib);
        try (Arena a = Arena.ofShared()) {
            Session s = Session.open(d, a, true);
            System.out.println("CONNECTED " + mem() + " nmt_committed=" + Proc.nmtCommittedKiB() + " KiB malloc_in_use="
                    + Proc.mib(Proc.malloc()[0]));
            for (int i = 1; i <= n; i++) {
                Run r = stream(s, Sf.sql(rows));
                long[] m = Proc.malloc();
                System.out.println("CYCLE " + i + " " + r.check(rows) + " total_ms=" + r.totalNanos() / 1_000_000 + " "
                        + mem() + " nmt_committed=" + Proc.nmtCommittedKiB() + " KiB malloc_in_use=" + Proc.mib(m[0])
                        + " malloc_peak_in_use=" + Proc.mib(m[1]));
            }
            s.close();
            System.out.println("CLOSED " + mem() + " nmt_committed=" + Proc.nmtCommittedKiB() + " KiB");
        }
    }

    // ---- signals -------------------------------------------------------------------------------------------------

    static int length(String s) {
        return s.length();
    }

    static int depth;

    static void recurse() {
        depth++;
        recurse();
    }

    static void signals(Path lib, long rows) throws Exception {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("S6-SHUTDOWN-HOOK ran")));
        System.out.println("HANDLERS before-load\n" + Proc.signalHandlers());
        AdbcFfm.Driver d = driver(lib);
        System.out.println("HANDLERS after-load\n" + Proc.signalHandlers());
        Arena a = Arena.ofShared();
        Session s = Session.open(d, a, true);
        Run[] out = new Run[1];
        Throwable[] failed = new Throwable[1];
        Thread fetch = new Thread(() -> {
            try {
                out[0] = stream(s, Sf.sql(rows));
            } catch (Throwable t) {
                failed[0] = t;
            }
        }, "s6-fetch");
        fetch.start();
        Thread.sleep(1500);   // the query is running or its batches are arriving
        System.out.println("S6-STREAMING pid=" + ProcessHandle.current().pid() + " fetch alive=" + fetch.isAlive());
        System.out.flush();

        // 1. implicit null checks in JIT-compiled code: warm length() until C2 compiles it with no explicit check,
        //    then pass null: HotSpot takes a SIGSEGV (or SIGBUS) and turns it into the NPE
        long warm = 0;
        for (int i = 0; i < 3_000_000; i++) warm += length("x");
        int npes = 0;
        for (int i = 0; i < 1000; i++) {
            try {
                length(null);
            } catch (NullPointerException e) {
                npes++;
            }
        }
        System.out.println("EXERCISE npe: " + npes + " of 1000 caught (warm-up " + warm + "), fetch alive=" + fetch.isAlive());

        // 2. stack overflow: the JVM's guard pages, a SIGSEGV/SIGBUS its handler turns into StackOverflowError
        int soes = 0;
        for (int i = 0; i < 5; i++) {
            depth = 0;
            try {
                recurse();
            } catch (StackOverflowError e) {
                soes++;
            }
        }
        System.out.println("EXERCISE stack-overflow: " + soes + " of 5 caught (depth " + depth + "), fetch alive="
                + fetch.isAlive());

        // 3. safepoints and GC while Go's threads run
        long garbage = 0;
        for (int i = 0; i < 10; i++) {
            for (int j = 0; j < 50; j++) garbage += new byte[1 << 20].length;
            System.gc();
        }
        System.out.println("EXERCISE gc: 10 System.gc() over " + garbage / 1048576 + " MiB of garbage, fetch alive="
                + fetch.isAlive());

        // 4. SIGPIPE on a Java thread: a write to a pipe whose reader has closed it must be an IOException ("Broken
        //    pipe": the kernel raised SIGPIPE and the handler chain ignored it), not a dead process. The child closes its
        //    stdin and stays alive: a child that exits instead has Java close the stream itself, and the write never
        //    reaches the pipe (the first run's exercise, 2026-12-08, answered "Stream closed" for that reason).
        Process p = new ProcessBuilder("sh", "-c", "exec 0<&-; sleep 30").start();
        Thread.sleep(500);
        String pipe;
        try (OutputStream o = p.getOutputStream()) {
            byte[] buf = new byte[1 << 16];
            for (int i = 0; i < 64; i++) o.write(buf);
            o.flush();
            pipe = "no error (unexpected)";
        } catch (IOException e) {
            pipe = "IOException: " + e.getMessage();
        }
        p.destroy();
        System.out.println("EXERCISE sigpipe: " + pipe + ", fetch alive=" + fetch.isAlive());
        System.out.println("S6-EXERCISES-DONE");
        System.out.flush();

        fetch.join();
        if (failed[0] != null) {
            System.out.println("FETCH FAILED: " + failed[0]);
            failed[0].printStackTrace(System.out);
        } else {
            System.out.println(out[0].line("STREAM signals") + " " + mem());
            System.out.println("  " + out[0].check(rows));
        }
        s.close();
        System.out.println("HANDLERS after-stream\n" + Proc.signalHandlers());
        System.out.println("COUNTS " + AdbcFfm.COUNTS + (AdbcFfm.COUNTS.balanced() ? " (each released once)" : " (NOT EACH RELEASED ONCE)"));
        System.out.println("S6-AWAITING-TERM");
        System.out.flush();
        Thread.sleep(300_000);
        System.out.println("S6-NO-TERM within 300 s");
    }
}
