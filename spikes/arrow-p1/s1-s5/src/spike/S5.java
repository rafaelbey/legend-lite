package spike;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Spike S5 (docs/ARROW_DATA_PATH_PLAN_2026_12_06.md, P1): can one DuckDB database (a held or named in-memory one) be
 * reached through JDBC and through FFM at once? First, that the FFM side resolves from the SAME library image the
 * JDBC driver loaded (two images share no database); then every sharing mechanism, a row written through one route and
 * read through the other. Usage: S5 SCRATCH_DIR. Prints RESULT lines.
 */
public final class S5 {

    static final List<String> results = new ArrayList<>();

    /** The names this spike opens as ":memory:NAME", and their write-ahead logs. */
    static final String[] STRAY = {":memory:s5named", ":memory:s5named.wal", ":memory:s5plain", ":memory:s5plain.wal",
            ":memory:s5other", ":memory:s5other.wal"};

    static void result(String line) {
        System.out.println("RESULT " + line);
        results.add(line);
    }

    public static void main(String[] a) throws Throwable {
        Path scratch = Path.of(a[0]);
        Files.createDirectories(scratch);
        // The C API and ADBC read ":memory:NAME" as a FILE path relative to the working directory (found by this spike:
        // see capiPlainOpen). A file left by an earlier run would make a later run's "sharing" read old tables, so the
        // spike's own leftovers are removed first, and the ones this run makes are listed and removed at the end.
        Path cwd = Path.of("").toAbsolutePath();
        for (String n : STRAY) Files.deleteIfExists(cwd.resolve(n));

        // ---- the held database, as lite opens it (DuckDbConnector.openPrivate: "jdbc:duckdb:", private, uncached) ----
        Connection held = DriverManager.getConnection("jdbc:duckdb:");
        try (Statement s = held.createStatement()) {
            s.execute("CREATE TABLE h AS SELECT range AS v FROM range(5)");
        }

        oneImage(scratch);

        SymbolLookup lib = SymbolLookup.loaderLookup();
        Adbc.Driver driver = new Adbc.Driver(lib);
        C c = new C(lib);

        controls();
        adbcByName(driver);
        capiCache(c);
        capiPlainOpen(c, driver);
        adbcOption(driver);
        adbcMidStream(driver);
        jdbcArrowExport(held);
        pun(held, c);
        sameFile(driver, scratch);

        held.close();
        List<String> made = new ArrayList<>();
        for (String n : STRAY) if (Files.exists(cwd.resolve(n))) made.add(n + " (" + Files.size(cwd.resolve(n)) + " bytes)");
        result("files the run left in the working directory " + cwd + ": " + made
                + " -- ':memory:NAME' through the C API and ADBC is an on-disk database file, not memory");
        for (String n : STRAY) Files.deleteIfExists(cwd.resolve(n));
        System.out.println();
        System.out.println("SUMMARY");
        for (String r : results) System.out.println("  " + r);
        System.out.println("RESULT counts " + Adbc.COUNTS + " balanced=" + Adbc.COUNTS.balanced());
    }

    // ---- 1. one library image -------------------------------------------------------------------------------------

    static void oneImage(Path scratch) throws Exception {
        SymbolLookup loader = SymbolLookup.loaderLookup();
        MemorySegment init = loader.find("duckdb_adbc_init").orElseThrow();
        MemorySegment jni = loader.find("Java_org_duckdb_DuckDBNative_duckdb_1jdbc_1startup").orElse(MemorySegment.NULL);
        Native.Image image = Native.image(init);
        Native.Image jniImage = jni.equals(MemorySegment.NULL) ? null : Native.image(jni);
        System.out.println("loaderLookup: duckdb_adbc_init 0x" + Long.toHexString(init.address()) + " in " + image.file()
                + " (base 0x" + Long.toHexString(image.base()) + ")");
        System.out.println("loaderLookup: the JNI entry JDBC's startup calls, "
                + (jniImage == null ? "not found" : "0x" + Long.toHexString(jni.address()) + " in " + jniImage.file()
                + " (base 0x" + Long.toHexString(jniImage.base()) + ")"));
        String tmp = System.getProperty("java.io.tmpdir");
        boolean jdbcs = Path.of(image.file()).getFileName().toString().startsWith("libduckdb_java")
                && Path.of(image.file()).toRealPath().startsWith(Path.of(tmp).toRealPath());
        MemorySegment again = SymbolLookup.libraryLookup(Path.of(image.file()), Arena.global())
                .find("duckdb_adbc_init").orElseThrow();
        System.out.println("libraryLookup(that file): duckdb_adbc_init 0x" + Long.toHexString(again.address()));
        String mapsBefore = mappings();
        System.out.println("vmmap, images named libduckdb_java*: " + mapsBefore);
        // the negative control: a second copy of the same bytes is a second image
        Path copy = scratch.resolve("libduckdb_java_copy.so");
        Files.copy(Path.of(image.file()), copy, StandardCopyOption.REPLACE_EXISTING);
        MemorySegment other = SymbolLookup.libraryLookup(copy, Arena.global()).find("duckdb_adbc_init").orElseThrow();
        Native.Image otherImage = Native.image(other);
        System.out.println("negative control, libraryLookup(a copy): duckdb_adbc_init 0x" + Long.toHexString(other.address())
                + " in " + otherImage.file() + " (base 0x" + Long.toHexString(otherImage.base()) + ")");
        System.out.println("vmmap after the copy: " + mappings());
        result("one_image: JDBC's extracted file (" + (jdbcs ? "java.io.tmpdir/libduckdb_java*.so" : image.file())
                + "); loaderLookup == libraryLookup(that path): " + (again.address() == init.address())
                + "; JDBC's JNI entry in the same image: " + (jniImage != null && jniImage.base() == image.base())
                + "; a copied file loads as a second image: " + (other.address() != init.address()));
    }

    /** The distinct files named libduckdb_java* that vmmap shows mapped in this process. */
    static String mappings() {
        try {
            Process p = new ProcessBuilder("vmmap", "-w", Long.toString(ProcessHandle.current().pid()))
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor();
            java.util.TreeMap<String, Integer> files = new java.util.TreeMap<>();
            for (String line : out.split("\n")) {
                int at = line.indexOf('/');
                if (at >= 0 && line.contains("libduckdb_java") && line.startsWith("__TEXT")) {
                    files.merge(line.substring(at).trim(), 1, Integer::sum);
                }
            }
            return files.isEmpty() ? "(no __TEXT line names libduckdb_java; vmmap said: "
                    + out.lines().limit(3).toList() + ")" : files.size() + " image(s) " + files;
        } catch (Exception e) {
            return "(vmmap failed: " + e + ")";
        }
    }

    // ---- helpers: JDBC, ADBC, the C API ------------------------------------------------------------------------------

    static String jdbcText(Connection c, String sql) {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            return r.next() ? r.getString(1) : "(no row)";
        } catch (Exception e) {
            return "error: " + firstLine(e.getMessage());
        }
    }

    /** The non-internal databases an instance names, and each one's path (NULL for an in-memory one). */
    static final String DATABASES = "SELECT string_agg(database_name || '=' || coalesce(path, 'NULL'), ', ') FROM duckdb_databases() WHERE NOT internal";

    static String jdbcLong(Connection c, String sql) {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            return r.next() ? Long.toString(r.getLong(1)) : "(no row)";
        } catch (Exception e) {
            return "error: " + firstLine(e.getMessage());
        }
    }

    static void jdbcExec(Connection c, String sql) throws Exception {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    /** The message on one line (DuckDB's JDBC errors put the cause on a later line). */
    static String firstLine(String m) {
        if (m == null) return "(no message)";
        String one = m.replaceAll("\\s*\\n\\s*", " | ").trim();
        return one.length() > 220 ? one.substring(0, 220) + "..." : one;
    }

    /** One statement over ADBC; its first column's first value (an int64), or the error. */
    /** Whether the instance behind an ADBC connection is in memory: its non-internal databases with a NULL path, and
     *  with a path (a file). ADBC's reader here takes an int64, so the path itself is printed through the C API. */
    static String adbcPathNulls(Adbc.Connection conn) {
        return "in memory " + adbcLong(conn, "SELECT count(*) FROM duckdb_databases() WHERE NOT internal AND path IS NULL")
                + ", files " + adbcLong(conn, "SELECT count(*) FROM duckdb_databases() WHERE NOT internal AND path IS NOT NULL");
    }

    static String adbcLong(Adbc.Connection conn, String sql) {
        try (Arena arena = Arena.ofConfined()) {
            Adbc.Statement st = conn.statement(arena, sql);
            MemorySegment stream = arena.allocate(CData.STREAM_SIZE, 8);
            String out;
            try {
                st.execute(arena, stream);
                List<CData.Column> cols = CData.schema(stream, arena);
                MemorySegment array = arena.allocate(CData.ARRAY_SIZE, 8);
                long len = CData.next(stream, array);
                if (len <= 0) {
                    out = "(no row)";
                } else {
                    if (cols.isEmpty() || !cols.get(0).format().equals("l")) {
                        out = "(a row; first format " + (cols.isEmpty() ? "none" : cols.get(0).format()) + ")";
                    } else {
                        out = Long.toString(CData.columns(array, cols)[0].buffers()[1].get(JAVA_LONG, 0));
                    }
                    CData.releaseArray(array);
                    while (CData.next(stream, array) >= 0) CData.releaseArray(array);
                }
            } catch (RuntimeException e) {
                out = "error: " + firstLine(e.getMessage());
            } finally {
                if (!stream.get(ADDRESS, CData.STREAM_RELEASE).equals(MemorySegment.NULL)) CData.releaseStream(stream);
                st.close();
            }
            return out;
        } catch (Exception e) {
            return "error: " + firstLine(e.getMessage());
        }
    }

    /** DuckDB's C API, the few functions S5 needs (duckdb.h v1.5.6; duckdb_result is 48 bytes). */
    static final class C {
        final MethodHandle connect, disconnect, query, destroyResult, resultError, valueInt64, close, createCache,
                getOrCreate, destroyCache, rowCount, openExt, valueVarchar, free;

        C(SymbolLookup lib) {
            valueVarchar = h(lib, "duckdb_value_varchar", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_LONG, JAVA_LONG));
            free = h(lib, "duckdb_free", FunctionDescriptor.ofVoid(ADDRESS));
            rowCount = h(lib, "duckdb_row_count", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            openExt = h(lib, "duckdb_open_ext", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
            connect = h(lib, "duckdb_connect", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
            disconnect = h(lib, "duckdb_disconnect", FunctionDescriptor.ofVoid(ADDRESS));
            query = h(lib, "duckdb_query", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
            destroyResult = h(lib, "duckdb_destroy_result", FunctionDescriptor.ofVoid(ADDRESS));
            resultError = h(lib, "duckdb_result_error", FunctionDescriptor.of(ADDRESS, ADDRESS));
            valueInt64 = h(lib, "duckdb_value_int64", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_LONG));
            close = h(lib, "duckdb_close", FunctionDescriptor.ofVoid(ADDRESS));
            createCache = h(lib, "duckdb_create_instance_cache", FunctionDescriptor.of(ADDRESS));
            getOrCreate = h(lib, "duckdb_get_or_create_from_cache",
                    FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
            destroyCache = h(lib, "duckdb_destroy_instance_cache", FunctionDescriptor.ofVoid(ADDRESS));
        }

        static MethodHandle h(SymbolLookup lib, String name, FunctionDescriptor d) {
            return Adbc.L.downcallHandle(lib.find(name).orElseThrow(() -> new IllegalStateException(name)), d);
        }

        /** A connection (duckdb_connection) on {@code database} (a duckdb_database handle). */
        MemorySegment connect(MemorySegment database) throws Throwable {
            try (Arena a = Arena.ofConfined()) {
                MemorySegment out = a.allocate(ADDRESS);
                int st = (int) connect.invokeExact(database, out);
                if (st != 0) throw new IllegalStateException("duckdb_connect failed");
                return out.get(ADDRESS, 0);
            }
        }

        void disconnect(MemorySegment conn) throws Throwable {
            try (Arena a = Arena.ofConfined()) {
                MemorySegment p = a.allocate(ADDRESS);
                p.set(ADDRESS, 0, conn);
                disconnect.invokeExact(p);
            }
        }

        /** {@code sql}'s first value as text, or its error. */
        String text(MemorySegment conn, String sql) throws Throwable {
            try (Arena a = Arena.ofConfined()) {
                MemorySegment r = a.allocate(48, 8);
                int st = (int) query.invokeExact(conn, a.allocateFrom(sql), r);
                String out;
                if (st != 0) {
                    out = "error: " + firstLine(CData.text((MemorySegment) resultError.invokeExact(r)));
                } else {
                    MemorySegment p = (MemorySegment) valueVarchar.invokeExact(r, 0L, 0L);
                    out = CData.text(p);
                    free.invokeExact(p);
                }
                destroyResult.invokeExact(r);
                return out;
            }
        }

        /** {@code sql}'s first value as an int64 ("ok" for a statement with no rows), or its error. */
        String query(MemorySegment conn, String sql) throws Throwable {
            try (Arena a = Arena.ofConfined()) {
                MemorySegment r = a.allocate(48, 8);
                int st = (int) query.invokeExact(conn, a.allocateFrom(sql), r);
                String out;
                if (st != 0) {
                    out = "error: " + firstLine(CData.text((MemorySegment) resultError.invokeExact(r)));
                } else {
                    long rows = (long) rowCount.invokeExact(r);
                    out = rows == 0 ? "ok (no rows)" : Long.toString((long) valueInt64.invokeExact(r, 0L, 0L));
                }
                destroyResult.invokeExact(r);
                return out;
            }
        }
    }

    // ---- 2. the mechanisms -------------------------------------------------------------------------------------------

    /** Controls: JDBC's named in-memory database is shared between two JDBC connections (the JNI's static instance
     *  cache); the held form ("jdbc:duckdb:") is not. Without the first, a wrong URL form would read as "cannot". */
    static void controls() throws Exception {
        Connection a = DriverManager.getConnection("jdbc:duckdb::memory:s5named");
        jdbcExec(a, "CREATE TABLE t AS SELECT 42 AS v");
        try (Connection b = DriverManager.getConnection("jdbc:duckdb::memory:s5named")) {
            result("control JDBC->JDBC ':memory:s5named' (named): second connection reads " + jdbcLong(b, "SELECT v FROM t"));
        }
        try (Connection h1 = DriverManager.getConnection("jdbc:duckdb:");
                Connection h2 = DriverManager.getConnection("jdbc:duckdb:")) {
            jdbcExec(h1, "CREATE TABLE t AS SELECT 1 AS v");
            result("control JDBC->JDBC 'jdbc:duckdb:' (lite's held form, opened twice): second connection reads "
                    + jdbcLong(h2, "SELECT v FROM t"));
        }
        result("what JDBC's databases are: 'jdbc:duckdb::memory:s5named' names " + jdbcText(a, DATABASES)
                + "; a file named ':memory:s5named' in the working directory after JDBC opened it: "
                + Files.exists(Path.of(":memory:s5named")));
        // keep 'a' open for the next tests: the named database lives while a connection to it is open
        namedKeeper = a;
    }

    static Connection namedKeeper;

    /** ADBC's DatabaseInit opens with duckdb_open_ext and no instance cache: a name reaches nothing JDBC holds. */
    static void adbcByName(Adbc.Driver d) throws Exception {
        // an all-ADBC held database: one AdbcDatabase on ":memory:", kept, its connections sharing it
        try (Arena arena = Arena.ofConfined()) {
            Adbc.Database mem = d.database(arena, "path", ":memory:");
            Adbc.Connection m1 = mem.connect(arena);
            adbcLong(m1, "CREATE TABLE k AS SELECT CAST(3 AS BIGINT) AS v");
            Adbc.Connection m2 = mem.connect(arena);
            result("ADBC->ADBC ':memory:' (in memory: databases " + adbcPathNulls(m2) + "), one AdbcDatabase kept,"
                    + " a second connection reads " + adbcLong(m2, "SELECT v FROM k"));
            Adbc.Database mem2 = d.database(arena, "path", ":memory:");
            Adbc.Connection m3 = mem2.connect(arena);
            result("ADBC ':memory:' on a second AdbcDatabase (the control): reads " + adbcLong(m3, "SELECT v FROM k"));
            m3.close();
            mem2.close();
            m2.close();
            m1.close();
            mem.close();
        }
        try (Arena arena = Arena.ofConfined()) {
            Adbc.Database db = d.database(arena, "path", ":memory:s5named");
            Adbc.Connection conn = db.connect(arena);
            result("JDBC->ADBC ':memory:s5named' (JDBC wrote t = 42): ADBC reads " + adbcLong(conn, "SELECT v FROM t")
                    + "; ADBC's ':memory:s5named' is " + adbcPathNulls(conn));
            adbcLong(conn, "CREATE TABLE u AS SELECT CAST(7 AS BIGINT) AS v");
            result("ADBC->ADBC ':memory:s5named' (ADBC wrote u = 7 on one AdbcDatabase): same AdbcDatabase, second"
                    + " connection reads " + adbcLong(db.connect(arena), "SELECT v FROM u"));
            Adbc.Database db2 = d.database(arena, "path", ":memory:s5named");
            Adbc.Connection conn2 = db2.connect(arena);
            result("ADBC->ADBC ':memory:s5named' on a second AdbcDatabase: reads " + adbcLong(conn2, "SELECT v FROM u"));
            result("ADBC->JDBC ':memory:s5named' (ADBC wrote u): JDBC reads " + jdbcLong(namedKeeper, "SELECT v FROM u"));
            conn2.close();
            db2.close();
            conn.close();
            db.close();
        }
    }

    /** The C API's instance cache is an object: duckdb_create_instance_cache makes a new one, never the JNI's. */
    static void capiCache(C c) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cache = (MemorySegment) c.createCache.invokeExact();
            MemorySegment db1 = arena.allocate(ADDRESS), db2 = arena.allocate(ADDRESS), err = arena.allocate(ADDRESS);
            int s1 = (int) c.getOrCreate.invokeExact(cache, arena.allocateFrom(":memory:s5named"), db1,
                    MemorySegment.NULL, err);
            MemorySegment conn1 = c.connect(db1.get(ADDRESS, 0));
            result("JDBC->C API cache ':memory:s5named' (JDBC wrote t = 42): reads " + c.query(conn1, "SELECT v FROM t")
                    + " (open " + s1 + ")");
            result("what the C API cache's ':memory:s5named' is: " + c.text(conn1, DATABASES)
                    + "; it reads ADBC's table u (written to ADBC's ':memory:s5named' earlier): "
                    + c.query(conn1, "SELECT v FROM u"));
            c.query(conn1, "CREATE TABLE w AS SELECT CAST(9 AS BIGINT) AS v");
            int s2 = (int) c.getOrCreate.invokeExact(cache, arena.allocateFrom(":memory:s5named"), db2,
                    MemorySegment.NULL, err);
            MemorySegment conn2 = c.connect(db2.get(ADDRESS, 0));
            result("C API cache -> C API cache, same cache object, same name (w = 9): reads "
                    + c.query(conn2, "SELECT v FROM w") + " (open " + s2 + ")");
            result("C API cache -> JDBC ':memory:s5named' (C wrote w): JDBC reads " + jdbcLong(namedKeeper, "SELECT v FROM w"));
            c.disconnect(conn1);
            c.disconnect(conn2);
            c.close.invokeExact(db1);
            c.close.invokeExact(db2);
            MemorySegment cp = arena.allocate(ADDRESS);
            cp.set(ADDRESS, 0, cache);
            c.destroyCache.invokeExact(cp);
        }
    }

    /** The C API's plain open (duckdb_open_ext, the call ADBC's DatabaseInit makes), twice by one name: shared? */
    static void capiPlainOpen(C c, Adbc.Driver d) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment db1 = arena.allocate(ADDRESS), db2 = arena.allocate(ADDRESS), err = arena.allocate(ADDRESS);
            int s1 = (int) c.openExt.invokeExact(arena.allocateFrom(":memory:s5plain"), db1, MemorySegment.NULL, err);
            MemorySegment c1 = c.connect(db1.get(ADDRESS, 0));
            String made = c.query(c1, "CREATE TABLE p AS SELECT CAST(11 AS BIGINT) AS v");
            int s2 = (int) c.openExt.invokeExact(arena.allocateFrom(":memory:s5plain"), db2, MemorySegment.NULL, err);
            MemorySegment c2 = c.connect(db2.get(ADDRESS, 0));
            result("C API duckdb_open_ext ':memory:s5plain' twice, no cache object (the first wrote p = 11, " + made
                    + "): the second reads " + c.query(c2, "SELECT v FROM p") + " (opens " + s1 + ", " + s2 + ")");
            try (Arena a2 = Arena.ofConfined()) {
                Adbc.Database db = d.database(a2, "path", ":memory:s5plain");
                Adbc.Connection conn = db.connect(a2);
                result("C API duckdb_open_ext -> ADBC ':memory:s5plain': ADBC reads " + adbcLong(conn, "SELECT v FROM p"));
                conn.close();
                db.close();
            }
            try (Connection j = DriverManager.getConnection("jdbc:duckdb::memory:s5plain")) {
                result("C API duckdb_open_ext -> JDBC ':memory:s5plain': JDBC reads " + jdbcLong(j, "SELECT v FROM p"));
            }
            // the diagnosis: are the two handles one DuckDB object, or two that share by name?
            long duck1 = db1.get(ADDRESS, 0).reinterpret(16).get(JAVA_LONG, 0);
            long duck2 = db2.get(ADDRESS, 0).reinterpret(16).get(JAVA_LONG, 0);
            System.out.println("plain open: wrapper 1 0x" + Long.toHexString(db1.get(ADDRESS, 0).address()) + " -> DuckDB* 0x"
                    + Long.toHexString(duck1) + "; wrapper 2 0x" + Long.toHexString(db2.get(ADDRESS, 0).address())
                    + " -> DuckDB* 0x" + Long.toHexString(duck2));
            System.out.println("plain open: handle 1 databases " + c.text(c1, "SELECT string_agg(database_name || '='"
                    + " || coalesce(path, 'NULL'), ', ') FROM duckdb_databases() WHERE NOT internal"));
            System.out.println("plain open: handle 2 databases " + c.text(c2, "SELECT string_agg(database_name || '='"
                    + " || coalesce(path, 'NULL'), ', ') FROM duckdb_databases() WHERE NOT internal"));
            // controls: another name, and the unnamed ":memory:", each opened fresh
            MemorySegment db3 = arena.allocate(ADDRESS), db4 = arena.allocate(ADDRESS), db5 = arena.allocate(ADDRESS);
            int s3 = (int) c.openExt.invokeExact(arena.allocateFrom(":memory:s5other"), db3, MemorySegment.NULL, err);
            MemorySegment c3 = c.connect(db3.get(ADDRESS, 0));
            int s4 = (int) c.openExt.invokeExact(arena.allocateFrom(":memory:"), db4, MemorySegment.NULL, err);
            MemorySegment c4 = c.connect(db4.get(ADDRESS, 0));
            c.query(c4, "CREATE TABLE q AS SELECT CAST(12 AS BIGINT) AS v");
            int s5 = (int) c.openExt.invokeExact(arena.allocateFrom(":memory:"), db5, MemorySegment.NULL, err);
            MemorySegment c5 = c.connect(db5.get(ADDRESS, 0));
            result("C API duckdb_open_ext controls: ':memory:s5other' reads p: " + c.query(c3, "SELECT v FROM p")
                    + "; ':memory:' opened twice (the first wrote q): the second reads " + c.query(c5, "SELECT v FROM q")
                    + " (opens " + s3 + ", " + s4 + ", " + s5 + "); the two ':memory:s5plain' handles' DuckDB* "
                    + (duck1 == duck2 ? "EQUAL" : "differ"));
            for (MemorySegment x : new MemorySegment[] {c1, c2, c3, c4, c5}) c.disconnect(x);
            for (MemorySegment x : new MemorySegment[] {db1, db2, db3, db4, db5}) c.close.invokeExact(x);
        }
    }

    /** ADBC: a stream open on a connection when the same connection runs another statement (adbc.cpp materializes
     *  the open stream first). */
    static void adbcMidStream(Adbc.Driver d) {
        try (Arena arena = Arena.ofConfined()) {
            Adbc.Database db = d.database(arena);
            Adbc.Connection conn = db.connect(arena);
            adbcLong(conn, "CREATE TABLE m AS SELECT range AS v FROM range(10000)");
            Adbc.Statement st = conn.statement(arena, "SELECT v FROM m ORDER BY v");
            MemorySegment stream = arena.allocate(CData.STREAM_SIZE, 8);
            st.execute(arena, stream);
            List<CData.Column> cols = CData.schema(stream, arena);
            MemorySegment array = arena.allocate(CData.ARRAY_SIZE, 8);
            long n = CData.next(stream, array), first = n;
            CData.releaseArray(array);
            String mid = adbcLong(conn, "SELECT count(*) FROM m");
            String rest;
            try {
                for (long len; (len = CData.next(stream, array)) >= 0; ) {
                    n += len;
                    CData.releaseArray(array);
                }
                rest = "the stream then gave " + n + " rows in all";
            } catch (RuntimeException e) {
                rest = "the stream then failed: " + firstLine(e.getMessage()) + " after " + n + " rows";
            }
            CData.releaseStream(stream);
            st.close();
            result("ADBC, one connection: a stream of 10000 rows read " + first + ", another statement on the same"
                    + " connection answered " + mid + ", " + rest + " (format " + cols.get(0).format() + ")");
            conn.close();
            db.close();
        }
    }

    /** DatabaseSetOption passes an unknown key to duckdb_set_config: no key takes an existing instance. */
    static void adbcOption(Adbc.Driver d) {
        for (String key : new String[] {"database", "duckdb_database", "instance_cache"}) {
            try (Arena arena = Arena.ofConfined()) {
                Adbc.Database db = d.database(arena, key, "0x1234");
                result("ADBC option '" + key + "': accepted (unexpected)");
                db.close();
            } catch (Adbc.AdbcException e) {
                result("ADBC option '" + key + "': refused, " + firstLine(e.getMessage()));
            }
        }
    }

    /** JDBC's own Arrow export on the held database: JDBC executes, the ArrowArrayStream is read through FFM. */
    static void jdbcArrowExport(Connection held) throws Exception {
        // (streamed, interrupted): the materialized result interrupted; the streamed one alone (the control) and interrupted
        for (boolean[] run : new boolean[][] {{false, true}, {true, false}, {true, true}}) {
            boolean streamed = run[0], interrupted = run[1];
            Connection c = held;
            Properties p = new Properties();
            if (streamed) {
                // a streamed JDBC result needs jdbc_stream_results; the held connection is opened without it, so use
                // DuckDBConnection.duplicate() (a public API: a second JDBC connection on the same instance) with it set
                c = (Connection) held.getClass().getMethod("duplicate").invoke(held);
                try {
                    jdbcExec(c, "SET jdbc_stream_results = true");
                } catch (Exception e) {
                    result("JDBC's Arrow export, streamed variant: not testable, SET jdbc_stream_results failed: "
                            + firstLine(e.getMessage()));
                    c.close();
                    continue;
                }
            }
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT v FROM h ORDER BY v");
                    Arena arena = Arena.ofConfined()) {
                MemorySegment stream = S1.jdbcArrowStream(rs, 2);   // two rows per batch, so the stream stays open
                List<CData.Column> cols = CData.schema(stream, arena);
                MemorySegment array = arena.allocate(CData.ARRAY_SIZE, 8);
                List<Long> got = new ArrayList<>();
                long len = CData.next(stream, array);
                for (int i = 0; i < len; i++) got.add(CData.columns(array, cols)[0].buffers()[1].getAtIndex(JAVA_LONG, i));
                CData.releaseArray(array);
                // a result open on the other route: the same JDBC connection runs another statement mid-stream
                String mid = interrupted ? jdbcLong(c, "SELECT count(*) FROM h") : null;
                String rest;
                try {
                    while ((len = CData.next(stream, array)) >= 0) {
                        for (int i = 0; i < len; i++) got.add(CData.columns(array, cols)[0].buffers()[1].getAtIndex(JAVA_LONG, i));
                        CData.releaseArray(array);
                    }
                    rest = "the stream finished";
                } catch (IllegalStateException e) {
                    rest = "the stream failed: " + firstLine(e.getMessage());
                }
                CData.releaseOwnedStream(stream);
                result("JDBC executes, FFM reads JDBC's Arrow export on the held database (" + (streamed
                        ? "streamed result, a duplicate() connection" : "materialized result, lite's held connection")
                        + "): formats " + cols.stream().map(CData.Column::format).toList() + ", values " + got
                        + (got.size() == 5 ? " (all 5)" : " (ONLY " + got.size() + " of 5, and no error)")
                        + (interrupted ? "; a JDBC statement on the same connection mid-stream answered " + mid
                                : "; no statement mid-stream (the control)") + ", then " + rest);
            }
            if (streamed) c.close();
        }
    }

    static java.lang.reflect.Method createDbRef, destroyDbRef;
    static java.lang.reflect.Field connRef, dbAddress;

    /**
     * The unsupported pun: JDBC's private handles as C API handles. DuckDB's JNI {@code duckdb_jdbc_create_db_ref}
     * returns a {@code DBHolder*}, whose one field is a {@code shared_ptr<DuckDB>} (holders.hpp); the C API's
     * {@code duckdb_database} is a {@code DatabaseWrapper*} whose one field is a {@code shared_ptr<DuckDB>}
     * (capi_internal.hpp). Same library image, same C++ type: duckdb_connect reads only that field. Checked first: the
     * holder's first word equals {@code DuckDBConnection.dbAddress} (the JNI's raw {@code DuckDB*}).
     */
    static void pun(Connection held, C c) throws Throwable {
        Class<?> nat = Class.forName("org.duckdb.DuckDBNative");
        createDbRef = nat.getDeclaredMethod("duckdb_jdbc_create_db_ref", ByteBuffer.class);
        destroyDbRef = nat.getDeclaredMethod("duckdb_jdbc_destroy_db_ref", ByteBuffer.class);
        createDbRef.setAccessible(true);
        destroyDbRef.setAccessible(true);
        Class<?> conn = Class.forName("org.duckdb.DuckDBConnection");
        connRef = conn.getDeclaredField("connRef");
        dbAddress = conn.getDeclaredField("dbAddress");
        connRef.setAccessible(true);
        dbAddress.setAccessible(true);
        ByteBuffer ref = (ByteBuffer) createDbRef.invoke(null, connRef.get(held));
        MemorySegment holder = MemorySegment.ofBuffer(ref);
        MemorySegment asDatabase = MemorySegment.ofAddress(holder.address()).reinterpret(16);
        long first = asDatabase.get(JAVA_LONG, 0), duck = (long) dbAddress.get(held);
        System.out.println("pun: DBHolder* 0x" + Long.toHexString(holder.address()) + ", its shared_ptr's DuckDB* 0x"
                + Long.toHexString(first) + ", DuckDBConnection.dbAddress 0x" + Long.toHexString(duck));
        if (first != duck) {
            result("pun: the DBHolder's first word is not the JDBC connection's DuckDB*: layout differs, not attempted");
            destroyDbRef.invoke(null, ref);
            return;
        }
        MemorySegment cconn = c.connect(MemorySegment.ofAddress(holder.address()));
        String read = c.query(cconn, "SELECT count(*) FROM h");
        c.query(cconn, "INSERT INTO h VALUES (100)");
        String jdbcAfter = jdbcLong(held, "SELECT count(*) FROM h");
        // a JDBC result open while the C API connection writes, and the reverse
        String withOpen;
        try (Statement s = held.createStatement(); ResultSet rs = s.executeQuery("SELECT v FROM h ORDER BY v")) {
            rs.next();
            String w = c.query(cconn, "INSERT INTO h VALUES (101)");
            int n = 1;
            while (rs.next()) n++;
            withOpen = "C API insert while a JDBC result was open: " + w + ", the JDBC result then had " + n + " rows";
        }
        String final_ = jdbcLong(held, "SELECT count(*) FROM h");
        c.disconnect(cconn);
        destroyDbRef.invoke(null, ref);
        result("pun (UNSUPPORTED): C API connection on the held database through JDBC's DBHolder read count(h) = " + read
                + " (JDBC wrote 5); after its INSERT JDBC reads " + jdbcAfter + "; " + withOpen + "; JDBC then reads "
                + final_);
    }

    /** One DuckDB file opened by both routes in one process: two instances (the JNI's cache and ADBC's open_ext). */
    static void sameFile(Adbc.Driver d, Path scratch) throws Exception {
        Path f = scratch.resolve("s5-same-file.duckdb");
        Files.deleteIfExists(f);
        Files.deleteIfExists(Path.of(f + ".wal"));
        try (Connection j = DriverManager.getConnection("jdbc:duckdb:" + f)) {
            jdbcExec(j, "CREATE TABLE f AS SELECT CAST(3 AS BIGINT) AS v");
            try (Arena arena = Arena.ofConfined()) {
                Adbc.Database db;
                try {
                    db = d.database(arena, "path", f.toString());
                } catch (Adbc.AdbcException e) {
                    result("same file, JDBC open then ADBC open: ADBC refused, " + firstLine(e.getMessage()));
                    return;
                }
                Adbc.Connection conn = db.connect(arena);
                String first = adbcLong(conn, "SELECT count(*) FROM f");
                jdbcExec(j, "INSERT INTO f VALUES (4)");
                String afterJdbcInsert = adbcLong(conn, "SELECT count(*) FROM f");
                String adbcWrite = adbcLong(conn, "INSERT INTO f VALUES (5)");
                String jdbcSees = jdbcLong(j, "SELECT count(*) FROM f");
                result("same file, both routes open (two instances in one process): ADBC first reads count(f) = " + first
                        + "; after a JDBC INSERT ADBC reads " + afterJdbcInsert + "; ADBC's INSERT: " + adbcWrite
                        + "; JDBC then reads " + jdbcSees);
                conn.close();
                db.close();
            }
        }
    }
}
