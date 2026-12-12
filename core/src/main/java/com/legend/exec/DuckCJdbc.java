package com.legend.exec;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

import com.legend.base.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * THE SPIKE (the serving path's step 8a; never merged): a {@code java.sql} facade over a copy of the warehouse's DuckDB C
 * binding ({@link DuckCConn}), installed only where the product opens DuckDB itself ({@link DuckDbConnector#openPrivate}
 * and {@code Sessions.open} of a {@code jdbc:duckdb:} URL), so core's {@link JdbcStatements} and {@link JdbcDecode} run
 * unchanged on the C read, and a test's own JDBC connections stay JDBC. On with {@code -Dlegend.duckc=true}. Every
 * method it does not implement refuses by name ({@link DuckCStubs}); an unknown bind or column type refuses by name.
 */
@SuppressWarnings("NullAway") // the spike: JDBC answers null for SQL NULL
final class DuckCJdbc {

    private DuckCJdbc() {
    }

    /** Whether the product's own DuckDB openings go through the C binding. */
    static boolean on() {
        return Boolean.getBoolean("legend.duckc");
    }

    /** Whether a query is executed streaming (the deprecated duckdb_execute_prepared_streaming). */
    private static final boolean STREAMING = !"false".equals(System.getProperty("legend.duckc.streaming"));

    // -- the library ----------------------------------------------------------------------------------------------------

    private static volatile @Nullable DuckC api;

    private static DuckC api() {
        DuckC d = api;
        if (d != null) return d;
        synchronized (DuckCJdbc.class) {
            if (api == null) api = DuckC.load(library());
            return api;
        }
    }

    /** {@code -Dlegend.duckdb.library}: a runfiles path (the BUILD's {@code $(rlocationpath)}) or a file's path. */
    private static Path library() {
        String p = System.getProperty("legend.duckdb.library");
        if (p == null) throw new IllegalStateException("-Dlegend.duckdb.library is not set (the 8a spike's BUILD sets it)");
        if (Files.exists(Path.of(p))) return Path.of(p);
        for (String root : new String[] {System.getenv("RUNFILES_DIR"), System.getenv("TEST_SRCDIR")}) {
            if (root != null && Files.exists(Path.of(root, p))) return Path.of(root, p);
        }
        throw new IllegalStateException("DuckDB's C library is not at " + p);
    }

    // -- the counters: per test class, what went through the binding and what through DuckDB's JDBC driver ----------

    /** [0] C opens, [1] C statements, [2] product statements on a DuckDB JDBC connection, [3] C read rows. */
    private static final Map<String, long[]> COUNTS = new ConcurrentHashMap<>();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(DuckCJdbc::dump, "duckc-counts"));
    }

    static void count(int which, long by) {
        String test = System.getProperty("legend.test.current", System.getProperty("legend.test.id", "(no test: class setup)"));
        int hash = test.indexOf('#');
        String key = hash < 0 ? test : test.substring(0, hash);
        long[] c = COUNTS.computeIfAbsent(key, k -> new long[4]);
        synchronized (c) {
            c[which] += by;
        }
    }

    /** A product statement on {@code c}: counted as the binding's or DuckDB JDBC's (JdbcStatements.send). */
    static void sent(Connection c) {
        if (c instanceof FConnection) {
            count(1, 1);
        } else if (c.getClass().getName().startsWith("org.duckdb.")) {
            count(2, 1);
        }
    }

    private static void dump() {
        StringBuilder sb = new StringBuilder("[duckc] counts (class | c_opens | c_statements | jdbc_duckdb_statements | c_rows)\n");
        for (Map.Entry<String, long[]> e : new TreeMap<>(COUNTS).entrySet()) {
            long[] c = e.getValue();
            sb.append("[duckc] ").append(e.getKey()).append(" | ").append(c[0]).append(" | ").append(c[1]).append(" | ")
                    .append(c[2]).append(" | ").append(c[3]).append('\n');
        }
        System.err.print(sb);
        System.err.flush();
    }

    // -- opening ----------------------------------------------------------------------------------------------------------

    /** One database per file, shared by every connection open on it (as DuckDB JDBC's instance cache). */
    private static final Map<String, Shared> FILES = new HashMap<>();

    private static final class Shared {
        final DuckCDatabase db;
        int refs;

        Shared(DuckCDatabase db) {
            this.db = db;
        }
    }

    /** A {@code jdbc:duckdb:} URL's connection: a file's shared database, or a new in-memory one for no path. */
    static Connection open(String url) throws SQLException {
        if (!url.startsWith("jdbc:duckdb:")) throw new SQLException("not a DuckDB URL: " + url);
        String path = url.substring("jdbc:duckdb:".length());
        if (path.contains("?")) throw new SQLException("the 8a spike opens no DuckDB URL with properties: " + url);
        api();
        count(0, 1);
        try {
            if (path.isEmpty() || path.equals(":memory:")) {
                DuckCDatabase db = DuckCDatabase.open(null);
                return new FConnection(db.connect(), db::close);
            }
            String key = Path.of(path).toAbsolutePath().normalize().toString();
            Shared s;
            synchronized (FILES) {
                s = FILES.get(key);
                if (s == null) {
                    s = new Shared(DuckCDatabase.open(Path.of(key)));
                    FILES.put(key, s);
                }
                s.refs++;
            }
            Shared held = s;
            return new FConnection(held.db.connect(), () -> {
                synchronized (FILES) {
                    if (--held.refs == 0) {
                        FILES.remove(key);
                        held.db.close();
                    }
                }
            });
        } catch (DuckCException e) {
            throw sql(e);
        }
    }

    /** THE SPIKE: a connector's private in-memory database, the C binding's for DuckDB when on. */
    static Connection privately(DatabaseConnector connector,
            com.legend.executionplan.ExecutionPlan.@Nullable DatabaseSettings settings) throws SQLException {
        if (on() && connector instanceof DuckDbConnector) {
            DatabaseConnector.noSettings(connector.type(), settings);
            return open("jdbc:duckdb:");
        }
        return connector.openPrivate(settings);
    }

    static SQLException sql(DuckCException e) {
        return new SQLException(e.getMessage(), null, 0, e);
    }

    // -- the connection -------------------------------------------------------------------------------------------------

    static final class FConnection extends DuckCStubs.StubConnection {
        final DuckCConn conn;
        private final Runnable onClose;
        private boolean autoCommit = true;
        private int isolation = Connection.TRANSACTION_REPEATABLE_READ;
        private boolean closed;

        FConnection(DuckCConn conn, Runnable onClose) {
            this.conn = conn;
            this.onClose = onClose;
        }

        void exec(String sql) throws SQLException {
            try {
                conn.execute(sql).close();
            } catch (DuckCException e) {
                throw sql(e);
            }
        }

        @Override
        public java.sql.Statement createStatement() throws SQLException {
            open();
            return new FStatement(this);
        }

        @Override
        public java.sql.PreparedStatement prepareStatement(String sql) throws SQLException {
            open();
            return new FPrepared(this, sql);
        }

        @Override
        public java.sql.DatabaseMetaData getMetaData() throws SQLException {
            return new FDatabaseMeta(conn.api().version());
        }

        @Override
        public void setAutoCommit(boolean on) throws SQLException {
            open();
            if (on == autoCommit) return;
            exec(on ? "COMMIT" : "BEGIN TRANSACTION");
            autoCommit = on;
        }

        @Override
        public boolean getAutoCommit() throws SQLException {
            open();
            return autoCommit;
        }

        @Override
        public void commit() throws SQLException {
            open();
            if (autoCommit) throw new SQLException("commit in auto-commit mode");
            exec("COMMIT");
            exec("BEGIN TRANSACTION");
        }

        @Override
        public void rollback() throws SQLException {
            open();
            if (autoCommit) throw new SQLException("rollback in auto-commit mode");
            exec("ROLLBACK");
            exec("BEGIN TRANSACTION");
        }

        @Override
        public void setTransactionIsolation(int level) throws SQLException {
            open();
            isolation = level;
        }

        @Override
        public int getTransactionIsolation() throws SQLException {
            open();
            return isolation;
        }

        @Override
        public java.sql.Array createArrayOf(String typeName, Object[] elements) throws SQLException {
            return new FArray(typeName, elements);
        }

        @Override
        public java.sql.SQLWarning getWarnings() {
            return null;
        }

        @Override
        public void clearWarnings() {
        }

        @Override
        public boolean isValid(int timeout) {
            return !closed;
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            try {
                conn.close();
            } finally {
                onClose.run();
            }
        }

        private void open() throws SQLException {
            if (closed) throw new SQLException("the connection is closed");
        }
    }

    static final class FDatabaseMeta extends DuckCStubs.StubDatabaseMetaData {
        private final String version;

        FDatabaseMeta(String version) {
            this.version = version;
        }

        @Override
        public String getDatabaseProductName() {
            return "DuckDB";
        }

        @Override
        public String getDatabaseProductVersion() {
            return version;
        }
    }

    // -- statements -----------------------------------------------------------------------------------------------------

    static final class FStatement extends DuckCStubs.StubStatement {
        private final FConnection c;
        private boolean closed;
        private long updateCount = -1;

        FStatement(FConnection c) {
            this.c = c;
        }

        private java.sql.@Nullable ResultSet current;

        @Override
        public boolean execute(String sql) throws SQLException {
            DuckCResult r;
            try {
                r = c.conn.execute(sql);
            } catch (DuckCException e) {
                throw sql(e);
            }
            updateCount = r.changed();
            if (r.hasRows()) {
                current = new FResultSet(c.conn, r);
                return true;
            }
            r.close();
            current = null;
            return false;
        }

        @Override
        public java.sql.ResultSet getResultSet() {
            return current;
        }

        @Override
        public boolean getMoreResults() throws SQLException {
            if (current != null) current.close();
            current = null;
            updateCount = -1;
            return false;
        }

        @Override
        public java.sql.Connection getConnection() {
            return c;
        }

        @Override
        public java.sql.ResultSet executeQuery(String sql) throws SQLException {
            DuckCResult r;
            try {
                r = c.conn.execute(sql);
            } catch (DuckCException e) {
                throw sql(e);
            }
            if (!r.hasRows()) {
                r.close();
                throw new SQLException("executeQuery of a statement that returns no rows");
            }
            return new FResultSet(c.conn, r);
        }

        @Override
        public int executeUpdate(String sql) throws SQLException {
            try (DuckCResult r = c.conn.execute(sql)) {
                return (int) Math.max(0, r.changed());
            } catch (DuckCException e) {
                throw sql(e);
            }
        }

        @Override
        public int getUpdateCount() {
            return (int) updateCount;
        }

        @Override
        public void cancel() {
            c.conn.interrupt();
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    static final class FPrepared extends DuckCStubs.StubPreparedStatement {
        private final FConnection c;
        private final String sql;
        private final MemorySegment ps;
        private final Map<Integer, Object> binds = new TreeMap<>();
        private boolean closed;

        /** A bound NULL (setNull). */
        private static final Object NULL = new Object();

        FPrepared(FConnection c, String sql) throws SQLException {
            this.c = c;
            this.sql = sql;
            try {
                MemorySegment p = c.conn.prepareLast(sql);
                if (p == null) throw new SQLException("an empty statement");
                this.ps = p;
            } catch (DuckCException e) {
                throw sql(e);
            }
        }

        @Override
        public void setObject(int i, Object v) {
            binds.put(i, v == null ? NULL : v);
        }

        @Override
        public void setString(int i, String v) {
            setObject(i, v);
        }

        @Override
        public void setLong(int i, long v) {
            setObject(i, v);
        }

        @Override
        public void setInt(int i, int v) {
            setObject(i, v);
        }

        @Override
        public void setDouble(int i, double v) {
            setObject(i, v);
        }

        @Override
        public void setBoolean(int i, boolean v) {
            setObject(i, v);
        }

        @Override
        public void setBigDecimal(int i, BigDecimal v) {
            setObject(i, v);
        }

        @Override
        public void setTimestamp(int i, java.sql.Timestamp v) {
            setObject(i, v);
        }

        @Override
        public void setDate(int i, java.sql.Date v) {
            setObject(i, v);
        }

        @Override
        public void setNull(int i, int sqlType) {
            binds.put(i, NULL);
        }

        @Override
        public void setArray(int i, java.sql.Array v) {
            setObject(i, v);
        }

        @Override
        public void clearParameters() {
            binds.clear();
        }

        private final List<Map<Integer, Object>> batch = new ArrayList<>();

        @Override
        public void addBatch() {
            batch.add(new TreeMap<>(binds));
        }

        @Override
        public void clearBatch() {
            batch.clear();
        }

        @Override
        public int[] executeBatch() throws SQLException {
            int[] out = new int[batch.size()];
            for (int i = 0; i < out.length; i++) {
                binds.clear();
                binds.putAll(batch.get(i));
                try (DuckCResult r = run(false)) {
                    out[i] = (int) Math.max(0, r.changed());
                }
            }
            batch.clear();
            return out;
        }

        @Override
        public java.sql.Connection getConnection() {
            return c;
        }

        private void bind() throws SQLException {
            DuckC d = c.conn.api();
            try (Arena a = Arena.ofConfined()) {
                for (Map.Entry<Integer, Object> e : binds.entrySet()) {
                    long at = e.getKey();
                    int st;
                    if (e.getValue() == NULL) {
                        st = (int) d.bindNull.invokeExact(ps, at);
                    } else {
                        MemorySegment v = value(d, e.getValue(), a);
                        try {
                            st = (int) d.bindValue.invokeExact(ps, at, v);
                        } finally {
                            destroy(d, v, a);
                        }
                    }
                    if (st != 0) throw new SQLException("could not bind parameter " + at + " of " + sql);
                }
            } catch (SQLException e) {
                throw e;
            } catch (Throwable t) {
                throw DuckC.fail(t);
            }
        }

        private DuckCResult run(boolean streaming) throws SQLException {
            bind();
            try {
                return c.conn.run(ps, streaming, false);
            } catch (DuckCException e) {
                throw sql(e);
            }
        }

        @Override
        public java.sql.ResultSet executeQuery() throws SQLException {
            DuckCResult r = run(STREAMING);
            if (!r.hasRows()) {
                r.close();
                throw new SQLException("executeQuery of a statement that returns no rows");
            }
            return new FResultSet(c.conn, r);
        }

        @Override
        public int executeUpdate() throws SQLException {
            try (DuckCResult r = run(false)) {
                return (int) Math.max(0, r.changed());
            }
        }

        @Override
        public boolean execute() throws SQLException {
            try (DuckCResult r = run(false)) {
                return r.hasRows();
            }
        }

        @Override
        public java.sql.ResultSetMetaData getMetaData() throws SQLException {
            DuckC d = c.conn.api();
            try {
                long n = (long) d.psColumnCount.invokeExact(ps);
                List<Col> cols = new ArrayList<>();
                for (long i = 0; i < n; i++) {
                    String name = DuckC.text((MemorySegment) d.psColumnName.invokeExact(ps, i));
                    MemorySegment type = (MemorySegment) d.psColumnLogicalType.invokeExact(ps, i);
                    try {
                        cols.add(Col.of(d, name, type, c.conn.keywords()));
                    } finally {
                        destroyType(d, type);
                    }
                }
                return new FMeta(cols);
            } catch (Throwable t) {
                throw DuckC.fail(t);
            }
        }

        @Override
        public java.sql.ParameterMetaData getParameterMetaData() throws SQLException {
            DuckC d = c.conn.api();
            try {
                long n = (long) d.nparams.invokeExact(ps);
                return new FParams((int) n);
            } catch (Throwable t) {
                throw DuckC.fail(t);
            }
        }

        @Override
        public void cancel() {
            c.conn.interrupt();
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            c.conn.destroyPrepared(ps);
        }
    }

    static final class FParams extends DuckCStubs.StubParameterMetaData {
        private final int n;

        FParams(int n) {
            this.n = n;
        }

        @Override
        public int getParameterCount() {
            return n;
        }
    }

    static final class FArray extends DuckCStubs.StubArray {
        final String typeName;
        final Object[] elements;

        FArray(String typeName, Object[] elements) {
            this.typeName = typeName;
            this.elements = elements;
        }

        @Override
        public Object getArray() {
            return elements;
        }

        @Override
        public String getBaseTypeName() {
            return typeName;
        }

        @Override
        public void free() {
        }
    }

    // -- binds: a Java value as a duckdb_value (the caller destroys it) -----------------------------------------------

    private static final long MICROS_PER_DAY = 86_400_000_000L;

    static MemorySegment value(DuckC d, Object v, Arena a) throws Throwable {
        return switch (v) {
            case String s -> {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                MemorySegment m = a.allocate(Math.max(1, b.length));
                MemorySegment.copy(b, 0, m, JAVA_BYTE, 0, b.length);
                yield (MemorySegment) d.createVarchar.invokeExact(m, (long) b.length);
            }
            case Long l -> (MemorySegment) d.createInt64.invokeExact((long) l);
            case Integer n -> (MemorySegment) d.createInt32.invokeExact((int) n);
            case Short n -> (MemorySegment) d.createInt16.invokeExact((short) n);
            case Byte n -> (MemorySegment) d.createInt8.invokeExact((byte) n);
            case Boolean b -> (MemorySegment) d.createBool.invokeExact((boolean) b);
            case Double x -> (MemorySegment) d.createDouble.invokeExact((double) x);
            case Float x -> (MemorySegment) d.createFloat.invokeExact((float) x);
            case BigDecimal x -> decimal(d, x, a);
            case BigInteger x -> {
                if (x.bitLength() > 127) throw new SQLException("the 8a spike binds no integer wider than HUGEINT: " + x);
                MemorySegment h = a.allocate(DuckC.HUGEINT);
                h.set(JAVA_LONG, 0, x.longValue());
                h.set(JAVA_LONG, 8, x.shiftRight(64).longValue());
                yield (MemorySegment) d.createHugeint.invokeExact(h);
            }
            case LocalDate x -> {
                MemorySegment s = a.allocate(DuckC.INT32);
                s.set(JAVA_INT, 0, Math.toIntExact(x.toEpochDay()));
                yield (MemorySegment) d.createDate.invokeExact(s);
            }
            case java.sql.Date x -> value(d, x.toLocalDate(), a);
            case LocalDateTime x -> {
                MemorySegment s = a.allocate(DuckC.INT64);
                s.set(JAVA_LONG, 0, micros(x));
                yield (MemorySegment) d.createTimestamp.invokeExact(s);
            }
            case java.sql.Timestamp x -> value(d, x.toLocalDateTime(), a);
            case LocalTime x -> {
                MemorySegment s = a.allocate(DuckC.INT64);
                s.set(JAVA_LONG, 0, x.toNanoOfDay() / 1000);
                yield (MemorySegment) d.createTime.invokeExact(s);
            }
            case OffsetDateTime x -> {
                MemorySegment s = a.allocate(DuckC.INT64);
                s.set(JAVA_LONG, 0, micros(x.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()));
                yield (MemorySegment) d.createTimestampTz.invokeExact(s);
            }
            case FArray x -> list(d, x, a);
            default -> throw new SQLException("the 8a spike binds no " + v.getClass().getName());
        };
    }

    private static long micros(LocalDateTime t) {
        return Math.addExact(Math.multiplyExact(t.toLocalDate().toEpochDay(), MICROS_PER_DAY), t.toLocalTime().toNanoOfDay() / 1000);
    }

    private static MemorySegment decimal(DuckC d, BigDecimal x, Arena a) throws Throwable {
        int scale = Math.max(0, x.scale());
        BigInteger unscaled = x.setScale(scale).unscaledValue();
        int width = Math.max(1, Math.max(x.precision(), scale));
        if (width > 38) throw new SQLException("the 8a spike binds no decimal wider than 38 digits: " + x);
        MemorySegment s = a.allocate(DuckC.DECIMAL);
        s.set(JAVA_BYTE, 0, (byte) width);
        s.set(JAVA_BYTE, 1, (byte) scale);
        s.set(JAVA_LONG, 8, unscaled.longValue());
        s.set(JAVA_LONG, 16, unscaled.shiftRight(64).longValue());
        return (MemorySegment) d.createDecimal.invokeExact(s);
    }

    /** A list parameter: its element type from {@code createArrayOf}'s type name; an empty list's values pointer is
     *  never NULL (duckdb_create_list_value answers NULL for one, and binding that NULL crashes the process). */
    private static MemorySegment list(DuckC d, FArray x, Arena a) throws Throwable {
        MemorySegment type = elementType(d, x.typeName, x.elements);
        try {
            int n = x.elements.length;
            MemorySegment vs = a.allocate(ADDRESS, Math.max(1, n));
            for (int i = 0; i < n; i++) {
                Object e = x.elements[i];
                vs.setAtIndex(ADDRESS, i, e == null ? (MemorySegment) d.createNull.invokeExact() : value(d, e, a));
            }
            MemorySegment out = (MemorySegment) d.createList.invokeExact(type, vs, (long) n);
            for (int i = 0; i < n; i++) destroy(d, vs.getAtIndex(ADDRESS, i), a);
            if (out.equals(MemorySegment.NULL)) {
                throw new SQLException("DuckDB made no list of " + x.typeName + " from " + n + " values");
            }
            return out;
        } finally {
            destroyType(d, type);
        }
    }

    private static MemorySegment elementType(DuckC d, String name, Object[] elements) throws Throwable {
        String n = name.toUpperCase(java.util.Locale.ROOT);
        int id = switch (n) {
            case "BIGINT" -> DuckC.BIGINT;
            case "INTEGER", "INT" -> DuckC.INTEGER;
            case "VARCHAR" -> DuckC.VARCHAR;
            case "DOUBLE" -> DuckC.DOUBLE;
            case "BOOLEAN" -> DuckC.BOOLEAN;
            case "DATE" -> DuckC.DATE;
            case "TIMESTAMP" -> DuckC.TIMESTAMP;
            case "DECIMAL" -> -1;
            default -> throw new SQLException("the 8a spike binds no list of " + name);
        };
        if (id != -1) return (MemorySegment) d.createLogicalType.invokeExact(id);
        int width = 1, scale = 0;
        for (Object e : elements) {
            if (e instanceof BigDecimal b) {
                scale = Math.max(scale, Math.max(0, b.scale()));
                width = Math.max(width, b.precision() - b.scale());
            }
        }
        int w = Math.min(38, width + scale);
        return (MemorySegment) d.createDecimalType.invokeExact((byte) w, (byte) scale);
    }

    static void destroy(DuckC d, MemorySegment v, Arena a) throws Throwable {
        MemorySegment p = a.allocate(ADDRESS);
        p.set(ADDRESS, 0, v);
        d.destroyValue.invokeExact(p);
    }

    static void destroyType(DuckC d, MemorySegment type) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(ADDRESS);
            p.set(ADDRESS, 0, type);
            d.destroyLogicalType.invokeExact(p);
        }
    }

    // -- columns ----------------------------------------------------------------------------------------------------------

    /** A column as JDBC's metadata reports it (the 1.5.6.0 driver's numbers, measured: notes-probes.md), and its reader. */
    record Col(String name, String typeName, int jdbcType, int precision, int scale, Reader reader) {

        static Col of(DuckC d, @Nullable String name, MemorySegment type, java.util.Set<String> keywords) throws Throwable {
            String typeName = DuckCTypeNames.of(d, type, keywords);
            int id = (int) d.typeId.invokeExact(type);
            int precision = 0, scale = 0, jdbc;
            switch (id) {
                case DuckC.TIMESTAMP, DuckC.TIMESTAMP_NS, DuckC.TIMESTAMP_MS, DuckC.TIMESTAMP_S -> {
                    jdbc = Types.TIMESTAMP;
                    precision = 29;
                }
                case DuckC.TIMESTAMP_TZ -> {
                    jdbc = Types.TIMESTAMP_WITH_TIMEZONE;
                    precision = 35;
                }
                case DuckC.DATE -> {
                    jdbc = Types.DATE;
                    precision = 13;
                }
                case DuckC.TIME -> {
                    jdbc = Types.TIME;
                    precision = 15;
                }
                case DuckC.TINYINT -> {
                    jdbc = Types.TINYINT;
                    precision = 3;
                }
                case DuckC.SMALLINT -> {
                    jdbc = Types.SMALLINT;
                    precision = 5;
                }
                case DuckC.INTEGER -> {
                    jdbc = Types.INTEGER;
                    precision = 10;
                }
                case DuckC.BIGINT -> {
                    jdbc = Types.BIGINT;
                    precision = 19;
                }
                case DuckC.HUGEINT_T -> {
                    jdbc = Types.OTHER;
                    precision = 38;
                }
                case DuckC.UBIGINT -> {
                    jdbc = Types.OTHER;
                    precision = 19;
                }
                case DuckC.FLOAT -> {
                    jdbc = Types.FLOAT;
                    precision = 8;
                }
                case DuckC.DOUBLE -> {
                    jdbc = Types.DOUBLE;
                    precision = 17;
                }
                case DuckC.DECIMAL_T -> {
                    jdbc = Types.DECIMAL;
                    precision = Byte.toUnsignedInt((byte) d.decimalWidth.invokeExact(type));
                    scale = Byte.toUnsignedInt((byte) d.decimalScale.invokeExact(type));
                }
                case DuckC.VARCHAR -> {
                    boolean json = typeName.equals("JSON");
                    jdbc = json ? Types.OTHER : Types.VARCHAR;
                    precision = json ? 0 : Integer.MAX_VALUE;
                }
                case DuckC.BOOLEAN -> {
                    jdbc = Types.BOOLEAN;
                    precision = 5;
                }
                case DuckC.LIST, DuckC.ARRAY -> jdbc = Types.ARRAY;
                case DuckC.STRUCT -> jdbc = Types.STRUCT;
                case DuckC.BLOB -> jdbc = Types.BLOB;
                default -> jdbc = Types.OTHER;
            }
            return new Col(name == null ? "" : name, typeName, jdbc, precision, scale, Reader.of(d, type));
        }
    }

    static final class FMeta extends DuckCStubs.StubResultSetMetaData {
        private final List<Col> cols;

        FMeta(List<Col> cols) {
            this.cols = cols;
        }

        @Override
        public int getColumnCount() {
            return cols.size();
        }

        @Override
        public String getColumnLabel(int i) {
            return cols.get(i - 1).name();
        }

        @Override
        public String getColumnName(int i) {
            return cols.get(i - 1).name();
        }

        @Override
        public String getColumnTypeName(int i) {
            return cols.get(i - 1).typeName();
        }

        @Override
        public int getColumnType(int i) {
            return cols.get(i - 1).jdbcType();
        }

        @Override
        public int getPrecision(int i) {
            return cols.get(i - 1).precision();
        }

        @Override
        public int getScale(int i) {
            return cols.get(i - 1).scale();
        }

        @Override
        public int isNullable(int i) {
            return java.sql.ResultSetMetaData.columnNullable;
        }
    }

    // -- reading an Arrow chunk -----------------------------------------------------------------------------------------

    /** Reads one cell of an Arrow array at a logical index, as the Java value DuckDB JDBC's getObject answers (java.time
     *  for temporal values, a List for a list, an Object[] for a struct, a LinkedHashMap for a map). */
    abstract static class Reader {
        abstract @Nullable Object read(MemorySegment array, long j);

        static Reader of(DuckC d, MemorySegment type) throws Throwable {
            int id = (int) d.typeId.invokeExact(type);
            return switch (id) {
                case DuckC.BOOLEAN -> leaf((b, p) -> (bit(b, p)));
                case DuckC.TINYINT -> leaf((b, p) -> b.get(JAVA_BYTE, p));
                case DuckC.SMALLINT -> leaf((b, p) -> b.get(JAVA_SHORT, p * 2));
                case DuckC.INTEGER -> leaf((b, p) -> b.get(JAVA_INT, p * 4));
                case DuckC.BIGINT -> leaf((b, p) -> b.get(JAVA_LONG, p * 8));
                case DuckC.UTINYINT -> leaf((b, p) -> (short) Byte.toUnsignedInt(b.get(JAVA_BYTE, p)));
                case DuckC.USMALLINT -> leaf((b, p) -> Short.toUnsignedInt(b.get(JAVA_SHORT, p * 2)));
                case DuckC.UINTEGER -> leaf((b, p) -> Integer.toUnsignedLong(b.get(JAVA_INT, p * 4)));
                case DuckC.UBIGINT -> leaf((b, p) -> new BigInteger(Long.toUnsignedString(b.get(JAVA_LONG, p * 8))));
                case DuckC.FLOAT -> leaf((b, p) -> b.get(JAVA_FLOAT, p * 4));
                case DuckC.DOUBLE -> leaf((b, p) -> b.get(JAVA_DOUBLE, p * 8));
                case DuckC.HUGEINT_T -> leaf((b, p) -> int128(b, p));
                case DuckC.DECIMAL_T -> {
                    int scale = Byte.toUnsignedInt((byte) d.decimalScale.invokeExact(type));
                    yield leaf((b, p) -> new BigDecimal(int128(b, p), scale));
                }
                case DuckC.DATE -> leaf((b, p) -> LocalDate.ofEpochDay(b.get(JAVA_INT, p * 4)));
                case DuckC.TIME -> leaf((b, p) -> LocalTime.ofNanoOfDay(b.get(JAVA_LONG, p * 8) * 1000));
                case DuckC.TIMESTAMP -> leaf((b, p) -> timestamp(b.get(JAVA_LONG, p * 8), 1_000_000L, 1000));
                case DuckC.TIMESTAMP_MS -> leaf((b, p) -> timestamp(b.get(JAVA_LONG, p * 8), 1000L, 1_000_000));
                case DuckC.TIMESTAMP_S -> leaf((b, p) -> timestamp(b.get(JAVA_LONG, p * 8), 1L, 1_000_000_000));
                case DuckC.TIMESTAMP_NS -> leaf((b, p) -> timestamp(b.get(JAVA_LONG, p * 8), 1_000_000_000L, 1));
                case DuckC.TIMESTAMP_TZ -> leaf((b, p) -> timestamp(b.get(JAVA_LONG, p * 8), 1_000_000L, 1000)
                        .atOffset(ZoneOffset.UTC));
                case DuckC.VARCHAR, DuckC.BLOB, DuckC.UUID -> new Bytes(id);
                case DuckC.ENUM -> new Enum((int) d.enumInternalType.invokeExact(type));
                case DuckC.LIST -> {
                    MemorySegment child = (MemorySegment) d.listChild.invokeExact(type);
                    try {
                        yield new ListOf(of(d, child));
                    } finally {
                        destroyType(d, child);
                    }
                }
                case DuckC.ARRAY -> {
                    MemorySegment child = (MemorySegment) d.arrayChild.invokeExact(type);
                    long size = (long) d.arraySize.invokeExact(type);
                    try {
                        yield new ArrayOf(of(d, child), size);
                    } finally {
                        destroyType(d, child);
                    }
                }
                case DuckC.STRUCT -> {
                    long n = (long) d.structCount.invokeExact(type);
                    List<Reader> kids = new ArrayList<>();
                    for (long i = 0; i < n; i++) {
                        MemorySegment child = (MemorySegment) d.structType.invokeExact(type, i);
                        try {
                            kids.add(of(d, child));
                        } finally {
                            destroyType(d, child);
                        }
                    }
                    yield new StructOf(kids);
                }
                case DuckC.MAP -> {
                    MemorySegment k = (MemorySegment) d.mapKey.invokeExact(type);
                    MemorySegment v = (MemorySegment) d.mapValue.invokeExact(type);
                    try {
                        yield new MapOf(of(d, k), of(d, v));
                    } finally {
                        destroyType(d, k);
                        destroyType(d, v);
                    }
                }
                default -> new Refused(DuckCTypeNames.of(d, type, java.util.Set.of()) + " (DuckDB type id " + id + ")");
            };
        }

        static LocalDateTime timestamp(long v, long perSecond, int nanosPerUnit) {
            if (v == Long.MAX_VALUE || v == -Long.MAX_VALUE) {
                throw new IllegalStateException("the 8a spike reads no infinite timestamp");
            }
            long seconds = Math.floorDiv(v, perSecond);
            long rest = Math.floorMod(v, perSecond);
            return LocalDateTime.ofEpochSecond(seconds, (int) (rest * nanosPerUnit), ZoneOffset.UTC);
        }

        static BigInteger int128(MemorySegment b, long p) {
            long lower = b.get(JAVA_LONG, p * 16);
            long upper = b.get(JAVA_LONG, p * 16 + 8);
            return BigInteger.valueOf(upper).shiftLeft(64).add(new BigInteger(Long.toUnsignedString(lower)));
        }

        interface Cell {
            Object at(MemorySegment buffer, long physical);
        }

        static Reader leaf(Cell cell) {
            return new Reader() {
                @Override
                @Nullable Object read(MemorySegment a, long j) {
                    long p = offset(a) + j;
                    if (!valid(a, p)) return null;
                    return cell.at(buffer(a, 1), p);
                }
            };
        }
    }

    static final class Refused extends Reader {
        private final String type;

        Refused(String type) {
            this.type = type;
        }

        @Override
        @Nullable Object read(MemorySegment a, long j) {
            throw new IllegalStateException("the 8a spike reads no column of " + type);
        }
    }

    static final class Bytes extends Reader {
        private final int id;

        Bytes(int id) {
            this.id = id;
        }

        @Override
        @Nullable Object read(MemorySegment a, long j) {
            long p = offset(a) + j;
            if (!valid(a, p)) return null;
            MemorySegment offsets = buffer(a, 1);
            int from = offsets.get(JAVA_INT, p * 4), to = offsets.get(JAVA_INT, p * 4 + 4);
            byte[] b = buffer(a, 2).asSlice(from, to - from).toArray(JAVA_BYTE);
            return switch (id) {
                case DuckC.BLOB -> b;
                case DuckC.UUID -> java.util.UUID.fromString(new String(b, StandardCharsets.UTF_8));
                default -> new String(b, StandardCharsets.UTF_8);
            };
        }
    }

    static final class Enum extends Reader {
        private final int internal;

        Enum(int internal) {
            this.internal = internal;
        }

        @Override
        @Nullable Object read(MemorySegment a, long j) {
            long p = offset(a) + j;
            if (!valid(a, p)) return null;
            MemorySegment idx = buffer(a, 1);
            long k = switch (internal) {
                case DuckC.UTINYINT -> Byte.toUnsignedInt(idx.get(JAVA_BYTE, p));
                case DuckC.USMALLINT -> Short.toUnsignedInt(idx.get(JAVA_SHORT, p * 2));
                default -> Integer.toUnsignedLong(idx.get(JAVA_INT, p * 4));
            };
            MemorySegment dict = a.get(ADDRESS, 56).reinterpret(80);
            return new Bytes(DuckC.VARCHAR).read(dict, k);
        }
    }

    static final class ListOf extends Reader {
        private final Reader item;

        ListOf(Reader item) {
            this.item = item;
        }

        @Override
        @Nullable Object read(MemorySegment a, long j) {
            long p = offset(a) + j;
            if (!valid(a, p)) return null;
            MemorySegment offsets = buffer(a, 1);
            int from = offsets.get(JAVA_INT, p * 4), to = offsets.get(JAVA_INT, p * 4 + 4);
            MemorySegment child = child(a, 0);
            List<Object> out = new ArrayList<>(to - from);
            for (int k = from; k < to; k++) out.add(item.read(child, k));
            return out;
        }
    }

    static final class ArrayOf extends Reader {
        private final Reader item;
        private final long size;

        ArrayOf(Reader item, long size) {
            this.item = item;
            this.size = size;
        }

        @Override
        @Nullable Object read(MemorySegment a, long j) {
            long p = offset(a) + j;
            if (!valid(a, p)) return null;
            MemorySegment child = child(a, 0);
            List<Object> out = new ArrayList<>((int) size);
            for (long k = p * size; k < (p + 1) * size; k++) out.add(item.read(child, k));
            return out;
        }
    }

    static final class StructOf extends Reader {
        private final List<Reader> kids;

        StructOf(List<Reader> kids) {
            this.kids = kids;
        }

        @Override
        @Nullable Object read(MemorySegment a, long j) {
            long p = offset(a) + j;
            if (!valid(a, p)) return null;
            Object[] out = new Object[kids.size()];
            for (int k = 0; k < out.length; k++) out[k] = kids.get(k).read(child(a, k), p);
            return out;
        }
    }

    static final class MapOf extends Reader {
        private final Reader key;
        private final Reader value;

        MapOf(Reader key, Reader value) {
            this.key = key;
            this.value = value;
        }

        @Override
        @Nullable Object read(MemorySegment a, long j) {
            long p = offset(a) + j;
            if (!valid(a, p)) return null;
            MemorySegment offsets = buffer(a, 1);
            int from = offsets.get(JAVA_INT, p * 4), to = offsets.get(JAVA_INT, p * 4 + 4);
            MemorySegment entries = child(a, 0);
            MemorySegment keys = child(entries, 0), values = child(entries, 1);
            Map<Object, Object> out = new LinkedHashMap<>();
            for (int k = from; k < to; k++) {
                long e = offset(entries) + k;
                out.put(key.read(keys, e), value.read(values, e));
            }
            return out;
        }
    }

    static long offset(MemorySegment a) {
        return a.get(JAVA_LONG, 16);
    }

    static MemorySegment buffer(MemorySegment a, int k) {
        long n = a.get(JAVA_LONG, 24);
        return a.get(ADDRESS, 40).reinterpret(8 * n).getAtIndex(ADDRESS, k).reinterpret(Long.MAX_VALUE);
    }

    static MemorySegment child(MemorySegment a, int k) {
        long n = a.get(JAVA_LONG, 32);
        return a.get(ADDRESS, 48).reinterpret(8 * n).getAtIndex(ADDRESS, k).reinterpret(80);
    }

    static boolean valid(MemorySegment a, long p) {
        long n = a.get(JAVA_LONG, 24);
        MemorySegment v = a.get(ADDRESS, 40).reinterpret(8 * n).getAtIndex(ADDRESS, 0);
        if (v.equals(MemorySegment.NULL)) return true;
        return bit(v.reinterpret(Long.MAX_VALUE), p);
    }

    static boolean bit(MemorySegment b, long p) {
        return ((b.get(JAVA_BYTE, p >> 3) >> (p & 7)) & 1) != 0;
    }

    // -- the result set ---------------------------------------------------------------------------------------------------

    static final class FResultSet extends DuckCStubs.StubResultSet {
        private final DuckCResult r;
        private final List<Col> cols;
        private final Arena arena = Arena.ofConfined();
        private final MemorySegment array = arena.allocate(DuckC.ARRAY_SIZE, 8);
        private Object[][] rows = new Object[0][];
        private int at = -1;
        private boolean done;
        private boolean wasNull;
        private boolean closed;

        FResultSet(DuckCConn conn, DuckCResult r) throws SQLException {
            this.r = r;
            List<Col> cs = new ArrayList<>();
            try {
                for (int i = 0; i < r.columns().size(); i++) {
                    cs.add(Col.of(conn.api(), r.columns().get(i).name(), r.logicalType(i), conn.keywords()));
                }
            } catch (Throwable t) {
                r.close();
                throw DuckC.fail(t);
            }
            this.cols = cs;
        }

        @Override
        public boolean next() throws SQLException {
            if (closed) throw new SQLException("the result set is closed");
            if (at + 1 < rows.length) {
                at++;
                return true;
            }
            while (!done) {
                boolean more;
                try {
                    more = r.next(array);
                } catch (DuckCException e) {
                    throw sql(e);
                }
                if (!more) {
                    done = true;
                    break;
                }
                try {
                    long n = array.get(JAVA_LONG, 0);
                    Object[][] chunk = new Object[(int) n][];
                    for (int row = 0; row < n; row++) {
                        Object[] values = new Object[cols.size()];
                        for (int c = 0; c < values.length; c++) values[c] = cols.get(c).reader().read(child(array, c), row);
                        chunk[row] = values;
                    }
                    count(3, n);
                    rows = chunk;
                    at = 0;
                } finally {
                    r.release(array);
                }
                if (rows.length > 0) return true;
            }
            return false;
        }

        private @Nullable Object cell(int i) throws SQLException {
            if (at < 0 || at >= rows.length) throw new SQLException("no current row");
            Object v = rows[at][i - 1];
            wasNull = v == null;
            return v;
        }

        @Override
        public Object getObject(int i) throws SQLException {
            return cell(i);
        }

        @Override
        public <T> T getObject(int i, Class<T> type) throws SQLException {
            Object v = cell(i);
            if (v == null || type.isInstance(v)) return type.cast(v);
            throw new SQLException("the 8a spike reads no " + v.getClass().getName() + " as " + type.getName());
        }

        @Override
        public String getString(int i) throws SQLException {
            Object v = cell(i);
            return switch (v) {
                case null -> null;
                case String s -> s;
                case BigDecimal b -> b.toPlainString();
                case Long n -> n.toString();
                case Integer n -> n.toString();
                case Short n -> n.toString();
                case Byte n -> n.toString();
                case BigInteger n -> n.toString();
                case Boolean b -> b.toString();
                case LocalDate t -> t.toString();
                default -> throw new SQLException("the 8a spike gives no text for a " + v.getClass().getName()
                        + " (DuckDB JDBC's getString renders it)");
            };
        }

        @Override
        public long getLong(int i) throws SQLException {
            Object v = cell(i);
            if (v == null) return 0;
            if (v instanceof Number n) return n.longValue();
            throw new SQLException("the 8a spike reads no " + v.getClass().getName() + " as a long");
        }

        @Override
        public int getInt(int i) throws SQLException {
            return Math.toIntExact(getLong(i));
        }

        @Override
        public boolean getBoolean(int i) throws SQLException {
            Object v = cell(i);
            if (v == null) return false;
            if (v instanceof Boolean b) return b;
            throw new SQLException("the 8a spike reads no " + v.getClass().getName() + " as a boolean");
        }

        @Override
        public double getDouble(int i) throws SQLException {
            Object v = cell(i);
            if (v == null) return 0;
            if (v instanceof Number n) return n.doubleValue();
            throw new SQLException("the 8a spike reads no " + v.getClass().getName() + " as a double");
        }

        @Override
        public BigDecimal getBigDecimal(int i) throws SQLException {
            Object v = cell(i);
            return switch (v) {
                case null -> null;
                case BigDecimal b -> b;
                case Long n -> BigDecimal.valueOf(n);
                case Integer n -> BigDecimal.valueOf(n);
                case BigInteger n -> new BigDecimal(n);
                default -> throw new SQLException("the 8a spike reads no " + v.getClass().getName() + " as a BigDecimal");
            };
        }

        @Override
        public int findColumn(String label) throws SQLException {
            for (int c = 0; c < cols.size(); c++) {
                if (cols.get(c).name().equalsIgnoreCase(label)) return c + 1;
            }
            throw new SQLException("no column " + label);
        }

        @Override
        public Object getObject(String label) throws SQLException {
            return getObject(findColumn(label));
        }

        @Override
        public String getString(String label) throws SQLException {
            return getString(findColumn(label));
        }

        @Override
        public long getLong(String label) throws SQLException {
            return getLong(findColumn(label));
        }

        @Override
        public int getInt(String label) throws SQLException {
            return getInt(findColumn(label));
        }

        @Override
        public boolean getBoolean(String label) throws SQLException {
            return getBoolean(findColumn(label));
        }

        @Override
        public double getDouble(String label) throws SQLException {
            return getDouble(findColumn(label));
        }

        @Override
        public boolean wasNull() {
            return wasNull;
        }

        @Override
        public java.sql.ResultSetMetaData getMetaData() {
            return new FMeta(cols);
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            try {
                r.close();
            } finally {
                arena.close();
            }
        }
    }
}
