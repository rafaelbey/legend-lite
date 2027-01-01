package com.legend.duckdb;

import static java.lang.foreign.ValueLayout.ADDRESS;

import com.legend.base.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A DuckDB database: a private one in memory, or a file through the process's one instance cache
 * ({@code duckdb_get_or_create_from_cache}), so every opening of one file in the process shares one engine on it, as
 * DuckDB's JDBC driver's cache did; each opened with the binding's own settings ({@link #FIXED_SETTINGS}) and its
 * caller's settings ({@code duckdb_set_config}: {@code access_mode}, {@code memory_limit}, {@code temp_directory}).
 * A file open while another opening holds it with other settings is DuckDB's own refusal. Closing it lets go of this
 * opening; the engine ends when no opening and no connection holds it.
 */
public final class DuckDatabase implements AutoCloseable {

    private final MemorySegment handle;
    private final String name;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Map<String, Catalog> catalogs = new java.util.HashMap<>();

    /** The process's one instance cache, made on first use and never destroyed (an engine it holds lives as long as
     *  an opening of it). */
    private static volatile @Nullable MemorySegment cache;

    private DuckDatabase(MemorySegment handle, String name) {
        this.handle = handle;
        this.name = name;
    }

    /**
     * The settings every database this binding opens carries before its caller's, which name none of them. Every
     * opening goes through here, the instance cache's included, so no two openings of one file differ by them. One:
     * a new file is written as DuckDB 1.5.6 wrote one ({@code storage_compatibility_version} {@code v0.10.2}, its
     * default: storage version 64). DuckDB 2.0.1's default writes version 69, which no DuckDB 1 opens, and a file lite
     * writes may still be read by one: legend-engine's (1.3.0, which reads 64 to 66) or a user's own tools (measured
     * 2026-12-20: a file 2.0.1 makes so is read by 1.3.0, 1.5.6 and 2.0.1; a file already in DuckDB 2's format is
     * still opened, read and written, and stays in it). Kept for now, as the user ruled ("storage format is fine for
     * now as short term", 2026-12-20; docs/designs/2026-12-20-duckdb-2.md); Python's host opens its files alike
     * ({@code legend_lite._planned.connect}). Core and the warehouse's server open every database here.
     *
     * <p>Two: DuckDB 2.0.1's {@code projection_pullup} optimizer off ({@code disabled_optimizers}). It answers wrongly:
     * a query joining two LEFT joins, each kept by an EXISTS, then comparing the two sides' ids, loses rows (the Cypher
     * lanes' variable-length paths, measured 2026-12-20; {@code DuckRoundTripTest.projectionPullupIsOff} holds the
     * smallest such query). Off as the user ruled ("Use the flag for cypher since that is a bug", 2026-12-20), and set
     * as the database opens, never by a plan ("Yes on setting", 2026-12-20): DuckDB holds it for the whole database
     * (a {@code SET} of it on one connection is every connection's, measured), so it is the database's, as the file
     * format is. Python's host opens its databases alike, and the browser's tab sets it once as it makes its own
     * (docs/designs/2026-12-20-duckdb-2.md, J).
     */
    static final Map<String, String> FIXED_SETTINGS = Map.of(
            "storage_compatibility_version", "v0.10.2",
            "disabled_optimizers", "projection_pullup");

    /**
     * What every connection is set to as it opens. DuckDB fills a streamed answer's buffer before it hands over the
     * first rows, and 2.0.1 fills it on one thread, so its default of 10 MiB only makes every row later. 2.0.2 fills it
     * on several, where the default is the faster one: this goes with that upgrade. DuckDB keeps the setting by
     * connection and refuses it as a database opens, so it is not one of {@link #FIXED_SETTINGS}.
     */
    private static final String CONNECTION_SETTINGS = "SET SESSION streaming_buffer_size = '1MB'";

    /** A private database in memory, gone when it is closed and its last connection with it. */
    public static DuckDatabase memory(Map<String, String> settings) throws DuckException {
        return open(null, settings, false);
    }

    /** The file {@code path}'s database, shared with every other opening of it in this process. */
    public static DuckDatabase file(String path, Map<String, String> settings) throws DuckException {
        return open(path, settings, true);
    }

    private static synchronized MemorySegment cache() throws Throwable {
        MemorySegment c = cache;
        if (c == null) {
            c = (MemorySegment) Duck.api().createInstanceCache.invokeExact();
            cache = c;
        }
        return c;
    }

    private static DuckDatabase open(@Nullable String path, Map<String, String> given, boolean cached)
            throws DuckException {
        return new DuckDatabase(opened(path, given, cached), path == null ? ":memory:" : path);
    }

    /** A database's handle, opened with the binding's own settings ({@link #FIXED_SETTINGS}) first, then
     *  {@code given}: this class's, and {@link Duck#openDatabase}'s for a caller that holds its own. */
    static MemorySegment opened(@Nullable String path, Map<String, String> given, boolean cached)
            throws DuckException {
        for (String name : FIXED_SETTINGS.keySet()) {
            if (given.containsKey(name)) {
                throw new IllegalArgumentException("the setting " + name + " is the binding's own"
                        + " (DuckDatabase.FIXED_SETTINGS): a caller names none of them");
            }
        }
        Map<String, String> settings = new java.util.LinkedHashMap<>(FIXED_SETTINGS);
        settings.putAll(given);
        Duck d = Duck.api();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment configOut = a.allocate(ADDRESS);
            if ((int) d.createConfig.invokeExact(configOut) != 0) {
                throw new DuckException(0, "DuckDB made no configuration");
            }
            MemorySegment config = configOut.get(ADDRESS, 0);
            try {
                for (Map.Entry<String, String> e : settings.entrySet()) {
                    MemorySegment name = Duck.cString(a, "a setting's name", e.getKey());
                    MemorySegment value = Duck.cString(a, "the setting " + e.getKey(), e.getValue());
                    int state = (int) d.setConfig.invokeExact(config, name, value);
                    if (state != 0) {
                        throw new DuckException(0, "DuckDB refused the setting " + e.getKey() + "=" + e.getValue());
                    }
                }
                MemorySegment out = a.allocate(ADDRESS);
                MemorySegment error = a.allocate(ADDRESS);
                error.set(ADDRESS, 0, MemorySegment.NULL);
                MemorySegment where = path == null ? MemorySegment.NULL
                        : Duck.cString(a, "the database's path", path);
                int state = cached
                        ? (int) d.getOrCreateFromCache.invokeExact(cache(), where, out, config, error)
                        : (int) d.openExt.invokeExact(where, out, config, error);
                if (state != 0) {
                    MemorySegment m = error.get(ADDRESS, 0);
                    String message = m.equals(MemorySegment.NULL) ? null : d.owned(m);
                    throw new DuckException(0, message == null || message.isEmpty()
                            ? "DuckDB could not open " + (path == null ? "a database in memory" : path) : message);
                }
                return out.get(ADDRESS, 0);
            } finally {
                d.destroyConfig.invokeExact(configOut);
            }
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A new connection to it, the caller's to close. */
    public DuckConnection connect() throws DuckException {
        return connect(false);
    }

    /** {@link #connect()}, where {@code readOnly} one that changes nothing: each of its transactions is begun
     *  {@code READ ONLY}, in which DuckDB refuses a statement that would change a database. A temporary table is the
     *  connection's own, and is still made. */
    public DuckConnection connect(boolean readOnly) throws DuckException {
        if (closed.get()) {
            throw new DuckException(0, "the database " + name + " is closed");
        }
        Duck d = Duck.api();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment out = a.allocate(ADDRESS);
            if ((int) d.connect.invokeExact(handle, out) != 0) {
                throw new DuckException(0, "DuckDB could not connect to " + name);
            }
            DuckConnection connection = new DuckConnection(out.get(ADDRESS, 0), name, readOnly);
            try {
                connection.run(CONNECTION_SETTINGS);
            } catch (DuckException | RuntimeException | Error e) {
                connection.close();
                throw e;
            }
            return connection;
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A catalog of tables: the name statements call it by, its address, and the values that say who signs in. */
    public record Catalog(String name, String at, java.util.List<String> who) {
        @Override
        public String toString() {
            return name;
        }
    }

    /** What signs a connection in to a catalog, for every connection to its database: its caller's statements. */
    @FunctionalInterface
    public interface SignIn {
        void on(DuckConnection connection) throws DuckException;
    }

    /** Every connection to it, those open already too, finds the tables of {@code catalog} by its name, once {@code signIn}
     *  has run. Asked again, it does nothing. Refused where the name is another address's or another's who signs in: DuckDB
     *  knows one of a name, for every connection. */
    public synchronized void attach(Catalog catalog, SignIn signIn) throws DuckException {
        // DuckDB finds a catalog by its name in any case
        String name = catalog.name().toLowerCase(java.util.Locale.ROOT);
        Catalog known = catalogs.get(name);
        if (catalog.equals(known)) {
            return;
        }
        if (known != null) {
            throw new DuckException(0, "the database " + this.name + " has the catalog " + known.name() + " open already: "
                    + catalog.name() + " is another by its " + (!known.name().equals(catalog.name()) ? "name's case"
                            : known.at().equals(catalog.at()) ? "sign-in" : "address, " + catalog.at()));
        }
        try (DuckConnection connection = connect()) {
            signIn.on(connection);
        }
        catalogs.put(name, catalog);
    }

    /** Where it is: its file, or {@code :memory:}. */
    public String name() {
        return name;
    }

    /** This opening let go ({@code duckdb_close}); the engine ends when no opening and no connection holds it. Once. */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(ADDRESS);
            p.set(ADDRESS, 0, handle);
            Duck.api().close.invokeExact(p);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }
}
