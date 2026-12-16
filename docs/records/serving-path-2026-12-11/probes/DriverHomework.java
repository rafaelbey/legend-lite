import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Steps 3 and 4's homework for the drivers that run in this container: what Statement.cancel() from a second
 * thread does (while the statement computes, and while its rows are read), what setQueryTimeout does, and how an
 * answer is read (whole, or as a cursor) under a small heap.
 *
 *   java -cp <driver jar> DriverHomework.java <h2|h2lazy|sqlite|postgres|postgresauto|mariadb>
 *        <cancel|cancel-wait|timeout|cancel-read|cursor> [fetch size]
 *
 * h2lazy is H2 with LAZY_QUERY_EXECUTION=1 in its URL; postgresauto is PostgreSQL left in autocommit (postgres turns
 * autocommit off whenever a fetch size is given, which its driver's cursor needs). The servers: a PostgreSQL 16 on
 * 127.0.0.1:54329 (user postgres, trust) and the MariaDB the tests use (@embedded_mariadb) on 127.0.0.1:33069 (user
 * legend), each started by hand.
 */
public class DriverHomework {
    static final String PAD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    public static void main(String[] args) throws Exception {
        String db = args[0];
        String mode = args[1];
        int fetch = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        try (Connection connection = open(db)) {
            switch (mode) {
                case "cancel" -> cancel(connection, longQuery(db));
                case "cancel-wait" -> cancel(connection, waitQuery(db));
                case "timeout" -> timeout(connection, longQuery(db));
                case "cancel-read" -> cancelRead(db, connection, fetch);
                case "cursor" -> cursor(db, connection, fetch);
                default -> throw new IllegalArgumentException(mode);
            }
        }
    }

    static Connection open(String db) throws SQLException {
        return switch (db) {
            case "h2" -> DriverManager.getConnection("jdbc:h2:mem:homework");
            case "h2lazy" -> DriverManager.getConnection("jdbc:h2:mem:homework;LAZY_QUERY_EXECUTION=1");
            case "sqlite" -> DriverManager.getConnection("jdbc:sqlite::memory:");
            case "postgres", "postgresauto" ->
                    DriverManager.getConnection("jdbc:postgresql://127.0.0.1:54329/postgres", "postgres", "");
            case "mariadb" -> DriverManager.getConnection(
                    "jdbc:mariadb://127.0.0.1:33069/homework?user=legend&createDatabaseIfNotExist=true");
            default -> throw new IllegalArgumentException(db);
        };
    }

    static String longQuery(String db) {
        return switch (db) {
            case "h2", "h2lazy" -> "SELECT SUM(a.x * b.x) FROM SYSTEM_RANGE(1, 1000000) a, SYSTEM_RANGE(1, 1000000) b";
            case "sqlite" -> "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 100000000000)"
                    + " SELECT sum(x) FROM c";
            case "postgres", "postgresauto" ->
                    "SELECT sum(a.i * b.i) FROM generate_series(1, 1000000) a(i), generate_series(1, 1000000) b(i)";
            case "mariadb" -> "SELECT SUM(a.seq * b.seq) FROM seq_1_to_1000000 a, seq_1_to_1000000 b";
            default -> throw new IllegalArgumentException(db);
        };
    }

    static String waitQuery(String db) {
        return switch (db) {
            case "postgres", "postgresauto" -> "SELECT pg_sleep(600)";
            case "mariadb" -> "SELECT SLEEP(600)";
            default -> throw new IllegalArgumentException("no wait written for " + db);
        };
    }

    static String rowsQuery(String db, long rows) {
        return switch (db) {
            case "h2", "h2lazy" -> "SELECT x, CAST(x AS VARCHAR) || '" + PAD + "' FROM SYSTEM_RANGE(1, " + rows + ")";
            case "sqlite" -> "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < " + rows + ")"
                    + " SELECT x, x || '" + PAD + "' FROM c";
            case "postgres", "postgresauto" ->
                    "SELECT i, i::text || '" + PAD + "' FROM generate_series(1, " + rows + ") i";
            case "mariadb" -> "SELECT seq, CONCAT(seq, '" + PAD + "') FROM seq_1_to_" + rows;
            default -> throw new IllegalArgumentException(db);
        };
    }

    /** A second thread cancels a statement that is computing; the run's thread says what it then saw. */
    static void cancel(Connection connection, String sql) throws Exception {
        try (Statement statement = connection.createStatement()) {
            AtomicReference<String> saw = new AtomicReference<>("nothing");
            AtomicLong ended = new AtomicLong();
            CountDownLatch done = new CountDownLatch(1);
            long start = System.nanoTime();
            Thread run = new Thread(() -> {
                try (ResultSet rows = statement.executeQuery(sql)) {
                    rows.next();
                    saw.set("an answer: " + rows.getObject(1));
                } catch (SQLException failed) {
                    saw.set(said(failed));
                } finally {
                    ended.set(System.nanoTime());
                    done.countDown();
                }
            }, "run");
            run.start();
            Thread.sleep(1000);
            long asked = System.nanoTime();
            try {
                statement.cancel();
            } catch (SQLException failed) {
                System.out.println("cancel() itself threw: " + said(failed));
            }
            long returned = System.nanoTime();
            boolean stopped = done.await(20, TimeUnit.SECONDS);
            System.out.println("cancel asked at " + ms(start, asked) + " ms; cancel() returned after "
                    + ms(asked, returned) + " ms; the run's thread "
                    + (stopped ? "ended " + ms(asked, ended.get()) + " ms after the cancel" : "was still running 20 s later")
                    + "; it saw: " + saw.get());
            if (stopped) {
                after(connection);
            } else {
                System.exit(3);
            }
        }
    }

    /** The driver's own bound, set on the run's thread. */
    static void timeout(Connection connection, String sql) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(1);
            long start = System.nanoTime();
            String saw;
            try (ResultSet rows = statement.executeQuery(sql)) {
                rows.next();
                saw = "an answer: " + rows.getObject(1);
            } catch (SQLException failed) {
                saw = said(failed);
            }
            System.out.println("setQueryTimeout(1): ended at " + ms(start, System.nanoTime()) + " ms; saw: " + saw);
            after(connection);
        }
    }

    /** A second thread cancels while the run's thread reads rows. */
    static void cancelRead(String db, Connection connection, int fetch) throws Exception {
        if (fetch > 0 && db.equals("postgres")) {
            connection.setAutoCommit(false);
        }
        try (Statement statement = connection.createStatement()) {
            if (fetch > 0) {
                statement.setFetchSize(fetch);
            }
            long start = System.nanoTime();
            long read = 0;
            String saw = "the end of the rows";
            try (ResultSet rows = statement.executeQuery(rowsQuery(db, 20_000_000L))) {
                long first = System.nanoTime();
                System.out.println("executeQuery returned after " + ms(start, first) + " ms");
                Thread canceller = null;
                while (rows.next()) {
                    read++;
                    if (read == 100_000) {
                        long at = System.nanoTime();
                        canceller = new Thread(() -> {
                            try {
                                statement.cancel();
                                System.out.println("cancel() returned after " + ms(at, System.nanoTime()) + " ms");
                            } catch (SQLException failed) {
                                System.out.println("cancel() itself threw: " + said(failed));
                            }
                        }, "cancel");
                        canceller.start();
                        canceller.join();
                    }
                }
            } catch (SQLException failed) {
                saw = said(failed);
            }
            System.out.println("cancelled at row 100000; the read went on to row " + read + " of 20000000 and saw: " + saw
                    + " (" + ms(start, System.nanoTime()) + " ms in all)");
            if (fetch > 0 && db.equals("postgres")) {
                try {
                    connection.rollback();
                } catch (SQLException failed) {
                    System.out.println("rollback: " + said(failed));
                }
                connection.setAutoCommit(true);
            }
            after(connection);
        }
    }

    /** An answer read to its end under the JVM's heap as given; the heap in use is sampled as it goes. */
    static void cursor(String db, Connection connection, int fetch) throws Exception {
        long want = 5_000_000L;
        if (fetch > 0 && db.equals("postgres")) {
            connection.setAutoCommit(false);
        }
        Runtime runtime = Runtime.getRuntime();
        try (Statement statement = connection.createStatement()) {
            if (fetch > 0) {
                statement.setFetchSize(fetch);
            }
            long start = System.nanoTime();
            long read = 0;
            long peak = 0;
            long bytes = 0;
            String saw = "whole";
            long first = 0;
            try (ResultSet rows = statement.executeQuery(rowsQuery(db, want))) {
                first = System.nanoTime();
                while (rows.next()) {
                    read++;
                    bytes += rows.getLong(1) > 0 ? rows.getString(2).length() : 0;
                    if ((read & 0xFFFF) == 0) {
                        peak = Math.max(peak, runtime.totalMemory() - runtime.freeMemory());
                    }
                }
            } catch (SQLException failed) {
                saw = said(failed);
            } catch (OutOfMemoryError full) {
                saw = "OutOfMemoryError: " + full.getMessage();
            }
            System.out.println(db + ", fetch size " + fetch + ", heap " + (runtime.maxMemory() >> 20) + " MiB: "
                    + saw + "; rows read " + read + " of " + want + "; executeQuery returned after "
                    + (first == 0 ? "never" : ms(start, first) + " ms") + "; " + ms(start, System.nanoTime())
                    + " ms in all; heap in use at most " + (peak >> 20) + " MiB (sampled); " + bytes + " chars; the process's peak resident memory " + resident());
        }
    }

    /** The process's peak resident memory (Linux: VmHWM), the driver's native memory and the server's not in it. */
    static String resident() {
        try {
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/self/status"))) {
                if (line.startsWith("VmHWM:")) {
                    return (Long.parseLong(line.replaceAll("[^0-9]", "")) >> 10) + " MiB";
                }
            }
        } catch (java.io.IOException | RuntimeException unread) {
            return "not read: " + unread;
        }
        return "not read";
    }

    static void after(Connection connection) {
        try (Statement next = connection.createStatement(); ResultSet one = next.executeQuery("SELECT 1")) {
            one.next();
            System.out.println("the connection afterwards: SELECT 1 answers " + one.getInt(1));
        } catch (SQLException failed) {
            System.out.println("the connection afterwards: " + said(failed));
        }
    }

    static String said(SQLException failed) {
        String message = String.valueOf(failed.getMessage()).replace('\n', ' ');
        return failed.getClass().getName() + " [SQLState " + failed.getSQLState() + ", code " + failed.getErrorCode()
                + "]: " + (message.length() > 160 ? message.substring(0, 160) + "..." : message);
    }

    static long ms(long from, long to) {
        return (to - from) / 1_000_000;
    }
}
