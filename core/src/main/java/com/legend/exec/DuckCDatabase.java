package com.legend.exec;

import static java.lang.foreign.ValueLayout.ADDRESS;

import com.legend.base.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * One DuckDB database (a file, or in memory), through the C API. It carries the
 * identity function; every connection opened from it belongs to one principal.
 */
public final class DuckCDatabase implements AutoCloseable {

    final DuckC d;
    private final MemorySegment handle;   // duckdb_database
    final Set<String> keywords;
    private boolean closed;

    private DuckCDatabase(DuckC d, MemorySegment handle) throws DuckCException {
        this.d = d;
        this.handle = handle;
        MemorySegment owner = rawConnect();
        try {
            this.keywords = keywords(owner);
        } finally {
            disconnect(owner);
        }
    }

    /** Opens the database at {@code file} (created if absent), or an in-memory one for null. */
    public static DuckCDatabase open(@Nullable Path file) throws DuckCException {
        DuckC d = DuckC.api();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment out = a.allocate(ADDRESS), error = a.allocate(ADDRESS);
            MemorySegment path = file == null ? MemorySegment.NULL : a.allocateFrom(file.toString());
            int state = (int) d.openExt.invokeExact(path, out, MemorySegment.NULL, error);
            if (state != 0) {
                MemorySegment e = error.get(ADDRESS, 0);
                throw new DuckCException(-1, e.equals(MemorySegment.NULL) ? "could not open " + file : d.owned(e));
            }
            return new DuckCDatabase(d, out.get(ADDRESS, 0));
        } catch (DuckCException e) {
            throw e;
        } catch (Throwable t) {
            throw DuckC.fail(t);
        }
    }

    /**
     * The session every connection starts in: the platform's naive-UTC temporal contract, the same
     * statement legend-lite's DuckDB dialect sets up ({@code DuckDb.sessionSetup}; the warehouse does not
     * reach core). A zoned timestamp then reads as its UTC instant -- its year, its month, a comparison
     * with a timestamp literal -- whatever zone the machine is in (measured 2026-10-02: unpinned, a
     * session took the machine's {@code America/New_York}; docs/DATACUBE_APP_PLAN_2026_10_02.md, leg B).
     * SESSION scope: an owner may still set their own session's zone, and no other session sees it.
     */
    static final String SESSION_SETUP = "SET SESSION TimeZone = 'UTC'";

    /**
     * A connection belonging to {@code principal}: what {@code authenticated_user()} answers on it, and
     * what its {@code current_user} and {@code session_user} show; in the UTC session ({@link #SESSION_SETUP}).
     */
    public DuckCConn connect() throws DuckCException {
        // the spike: no statement of the binding's own (no SESSION_SETUP, no macros): the plan sets the session up
        return new DuckCConn(this, rawConnect());
    }

    /**
     * Closes the database off from the machine, for good (measured on 1.5.5: nothing turns it back on
     * while the database runs): files and URLs, ATTACH, COPY, INSTALL and LOAD are refused, except
     * files under {@code importDir} (an owner loads data from there), when given. Settings stay open:
     * an owner's session sets its TimeZone; a reader can only send a SELECT.
     */
    public void lockDown(@Nullable Path importDir) throws DuckCException {
        DuckCConn c = new DuckCConn(this, rawConnect());
        try {
            // the allowed directories first: they cannot change once external access is off
            if (importDir != null) {
                c.exec("SET allowed_directories = [" + literal(importDir.toAbsolutePath().toString()) + "]");
            }
            c.exec("SET enable_external_access = false");
        } finally {
            c.close();
        }
    }

    /**
     * Attach another database READ_ONLY under {@code alias}, through the DuckDB extension at {@code extension}
     * ({@code ATTACH ... (TYPE <type>)}): before {@link #lockDown}, which closes LOAD and ATTACH for good.
     */
    public void attach(Path extension, String connection, String alias, String type) throws DuckCException {
        DuckCConn c = new DuckCConn(this, rawConnect());
        try {
            c.exec("LOAD " + literal(extension.toAbsolutePath().toString()));
            c.exec("ATTACH " + literal(connection) + " AS " + alias + " (TYPE " + type + ", READ_ONLY)");
        } finally {
            c.close();
        }
    }

    private static String literal(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    private MemorySegment rawConnect() throws DuckCException {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment out = a.allocate(ADDRESS);
            int state;
            synchronized (this) {
                if (closed) throw new DuckCException(-1, "the database is closed");
                state = (int) d.connect.invokeExact(handle, out);
            }
            if (state != 0) throw new DuckCException(-1, "could not connect");
            return out.get(ADDRESS, 0);
        } catch (DuckCException e) {
            throw e;
        } catch (Throwable t) {
            throw DuckC.fail(t);
        }
    }

    void disconnect(MemorySegment c) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(ADDRESS);
            p.set(ADDRESS, 0, c);
            d.disconnect.invokeExact(p);
        } catch (Throwable t) {
            throw DuckC.fail(t);
        }
    }

    /** DuckDB's keywords, every category: a STRUCT field named like one is quoted in a type name. */
    private Set<String> keywords(MemorySegment owner) throws DuckCException {
        Set<String> out = new HashSet<>();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment res = a.allocate(DuckC.RESULT);
            int state = (int) d.query.invokeExact(owner, a.allocateFrom("SELECT keyword_name FROM duckdb_keywords()"), res);
            try {
                if (state != 0) throw new DuckCException(-1, "could not read DuckDB's keywords");
                long rows = (long) d.rowCount.invokeExact(res);
                for (long i = 0; i < rows; i++) {
                    out.add(d.owned((MemorySegment) d.valueVarchar.invokeExact(res, 0L, i)).toLowerCase(Locale.ROOT));
                }
            } finally {
                d.destroyResult.invokeExact(res);
            }
        } catch (DuckCException e) {
            throw e;
        } catch (Throwable t) {
            throw DuckC.fail(t);
        }
        return Set.copyOf(out);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(ADDRESS);
            p.set(ADDRESS, 0, handle);
            d.close.invokeExact(p);
        } catch (Throwable t) {
            throw DuckC.fail(t);
        }
    }
}
