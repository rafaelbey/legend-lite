// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testbackend;

import com.legend.duckdb.DuckConnection;
import com.legend.duckdb.DuckDatabase;
import com.legend.duckdb.DuckException;
import com.legend.exec.DuckDbSessions;
import com.legend.exec.DuckDbTestSessions;
import com.legend.exec.Sessions;
import com.legend.model.ConnectionDefinition.DatabaseType;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * DuckDB's sessions: a private in-memory instance each, the platform's own engine ({@code Databases.PLATFORM}), READ
 * THROUGH ITS C LIBRARY AS THE PRODUCT READS IT (the serving path's phase 6, 2026-12-15): every session a test holds
 * ({@link #openSession}, a workspace, a file's, a bare engine's) is the binding's connection, with no JDBC connection
 * beneath it, and what the tests' helpers do on one -- record, count, hold a case's transaction -- is done on the
 * session ({@link #ownSessions}). Its corpus workspaces are catalogs of one long-lived in-memory instance
 * (session-topology ruling 2026-08-14; {@link DuckDbWorkspaces} is the same design over JDBC, the warehouse's).
 *
 * <p>{@link #open()} still answers a JDBC connection, by DuckDB's own driver, a private instance of its own: for the
 * JDBC implementation's own tests and the referees ({@code TestsHoldSessionsCensusTest}'s named lists), which read a
 * database by its driver. The driver is the tests' alone; no product class opens DuckDB by it.
 */
final class DuckDbBackend extends InProcessBackend {

    static final DuckDbBackend INSTANCE = new DuckDbBackend();

    /** family + private + probe + headroom; more open workspaces than this means a close/DETACH leak, which must fail
     *  fast ({@link DuckDbWorkspaces}'s ceiling). */
    private static final int LEAK_CEILING = 8;

    /** The workspaces' instance, opened on first use and kept for the JVM, and its root connection: the one the
     *  workspaces' catalogs are attached and detached over. */
    private @com.legend.base.Nullable DuckDatabase workspaces;
    private @com.legend.base.Nullable DuckConnection root;
    private final AtomicInteger ids = new AtomicInteger();
    private final Set<String> live = new java.util.LinkedHashSet<>();

    /** A bare engine's database by its first connection, so a second session can be opened on it ({@link #again});
     *  the entry clears with the connection. */
    private final Map<DuckConnection, DuckDatabase> bare = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    private DuckDbBackend() {
    }

    // ------------------------------------------------------------------ JDBC: the driver's own tests, the referees

    /** A DuckDB database in {@code file}, on a JDBC connection of its driver's own: the Arrow scorecard's raw read,
     *  the reference its speed is measured against (docs/ARROW_DATA_PATH_PLAN_2026_12_06.md section 3, 2026-12-07). */
    static Connection openFile(java.nio.file.Path file) throws SQLException {
        return DriverManager.getConnection("jdbc:duckdb:" + file);
    }

    /** {@inheritDoc} DuckDB's in memory, by its JDBC driver (its connector opens none: the product's is a session
     *  through its C library, {@link #openSession}). */
    @Override
    Connection openPrivate(com.legend.executionplan.DatabaseType t,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings)
            throws SQLException {
        if (settings != null) {
            throw new SQLException("DuckDB's private instance takes no settings: " + settings);
        }
        return DriverManager.getConnection("jdbc:duckdb:");
    }

    // ------------------------------------------------------------------ the product's sessions, through the C library

    @Override
    public Sessions.Session openSession() {
        return openSession(com.legend.model.ConnectionData.PRODUCT);
    }

    /** A private in-memory instance as the product opens one ({@code Sessions.openPrivate}), the dialect's session
     *  statements run on it, as a plan's run runs them first -- counted as the session's. */
    @Override
    public Sessions.Session openSession(com.legend.model.ConnectionData style) {
        com.legend.executionplan.DatabaseType t = com.legend.planner.ConnectionPlans.type(type());
        com.legend.executionplan.ExecutionPlan.Target target = com.legend.planner.Targets.of(
                new com.legend.executionplan.ExecutionPlan.Database.Platform(t, null),
                com.legend.database.Databases.dialect(type(), com.legend.database.Databases.settings(style.sessionSettings())));
        Sessions.Session session = Sessions.openPrivate(t, target.settings());
        try {
            for (String statement : target.session()) {
                send(DuckDbTestSessions.connectionOf(session), statement);
            }
        } catch (RuntimeException e) {
            session.close();
            throw e;
        }
        return TestSessions.opened(session, type());
    }

    /** {@inheritDoc} A private in-memory instance whose session carries {@code folder}
     *  ({@code DuckDbSessions.owned}), the dialect's session statements run on it as {@link #openSession()} runs
     *  them. */
    @Override
    public Sessions.Session openSession(Sessions.FileFolder folder) {
        DuckDbSessions.library();
        DuckConnection c;
        try {
            DuckDatabase database = DuckDatabase.memory(Map.of());
            try {
                c = database.connect();
            } catch (DuckException e) {
                database.close();
                throw e;
            }
            c.whenClosed(database::close);
        } catch (DuckException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
        Sessions.Session session = DuckDbSessions.owned(c, folder);
        try {
            com.legend.executionplan.ExecutionPlan.Target target = com.legend.planner.Targets.of(
                    new com.legend.executionplan.ExecutionPlan.Database.Platform(
                            com.legend.planner.ConnectionPlans.type(type()), null),
                    com.legend.database.Databases.dialect(type(), com.legend.database.Databases.settings(
                            com.legend.model.ConnectionData.PRODUCT.sessionSettings())));
            for (String statement : target.session()) {
                send(c, statement);
            }
        } catch (RuntimeException e) {
            session.close();
            throw e;
        }
        return TestSessions.opened(session, type());
    }

    /** {@code sql}, the backend's own statement, sent on {@code c} and counted as the session's. */
    private static void send(DuckConnection c, String sql) {
        com.legend.exec.StatementOrigin.count(com.legend.exec.StatementOrigin.SESSION);
        try {
            c.run(sql);
        } catch (DuckException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** A DuckDB database in {@code file}, as the session a test holds: the Arrow scorecard's generated relation. The
     *  file's engine is the process's one for it (the binding's instance cache), which the product's own sessions on
     *  the file share. */
    static Sessions.Session fileSession(java.nio.file.Path file) {
        DuckDbSessions.library();
        try (DuckDatabase database = DuckDatabase.file(file.toString(), Map.of())) {
            return TestSessions.opened(DuckDbSessions.owned(database.connect()), DatabaseType.DuckDB);
        } catch (DuckException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** A private in-memory instance AS THE ENGINE COMES: its own defaults, none of the product's settings and no
     *  session setup ({@code TestBackends.bare}). */
    Sessions.Session bare() {
        DuckDbSessions.library();
        try {
            DuckDatabase database = DuckDatabase.memory(Map.of());
            DuckConnection c;
            try {
                c = database.connect();
            } catch (DuckException e) {
                database.close();
                throw e;
            }
            // the opening is let go with its first connection: a second one made meanwhile keeps the engine
            c.whenClosed(database::close);
            bare.put(c, database);
            return TestSessions.opened(DuckDbSessions.owned(c), DatabaseType.DuckDB);
        } catch (DuckException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** Another session on the bare instance {@code session} is on ({@link #bare}), while that one is open: a second
     *  connection to one in-memory database, with no variable of the first's. */
    Sessions.Session again(Sessions.Session session) {
        DuckDatabase database = bare.get(DuckDbTestSessions.connectionOf(session));
        if (database == null) {
            throw new IllegalStateException("not a bare DuckDB session of this backend's: no second session on it");
        }
        try {
            return TestSessions.opened(DuckDbSessions.owned(database.connect()), DatabaseType.DuckDB);
        } catch (DuckException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    @Override
    public java.util.Optional<Boolean> holdsNaN() {
        return java.util.Optional.of(true);
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.DuckDB;
    }

    @Override
    public String name() {
        return "duckdb";
    }

    /** The platform's session in UTC, so TIMESTAMPTZ values come back in UTC (DuckDB's own syntax). */
    @Override
    public java.util.List<String> sessionSetUp() {
        return java.util.List.of("SET timezone='UTC'");
    }

    /** DuckDB's own fence, the warehouse server's lockdown (Database.lockDown): the allowed directories first, then
     *  external access off, which a session cannot turn back on. */
    @Override
    public java.util.List<String> fenceTo(java.nio.file.Path folder) {
        return java.util.List.of("SET allowed_directories = ['" + folder.toAbsolutePath().toString().replace("'", "''")
                + "']",
                "SET enable_external_access = false");
    }

    // ------------------------------------------------------------------ the corpus's workspaces

    /** {@inheritDoc} Refused: a DuckDB workspace is a session through its C library ({@link #openWorkspaceSession}),
     *  never a JDBC connection. */
    @Override
    public Connection openWorkspace() throws SQLException {
        throw new SQLException("a DuckDB workspace is a session read through its C library (openWorkspaceSession),"
                + " never a JDBC connection");
    }

    /** A fresh workspace: a catalog of its own on the one long-lived instance ({@code ATTACH ':memory:'}; the name
     *  collision-proof, {@code __ws_N}), and a connection of its own using it, in UTC; closing the session closes the
     *  connection and detaches the catalog. A leaked workspace trips the ceiling on the next open. */
    @Override
    public synchronized Sessions.Session openWorkspaceSession() {
        DuckConnection r = root();
        if (live.size() >= LEAK_CEILING) {
            throw new IllegalStateException("workspace leak: " + live.size() + " catalogs still attached " + live
                    + " -- a session was not closed (DETACH rides close())");
        }
        String ws = "__ws_" + ids.getAndIncrement();
        send(r, "ATTACH ':memory:' AS " + ws);
        DuckConnection c;
        try {
            c = java.util.Objects.requireNonNull(workspaces).connect();
        } catch (DuckException e) {
            detach(ws);
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
        live.add(ws);
        // the workspace's teardown rides the connection's close, as every call site's close discipline expects
        c.whenClosed(() -> detach(ws));
        try {
            send(c, "USE " + ws);
            // (harness WARMUP of the dialect's own session contract: the DECISION lives in the dialect's session
            // initialisation (B6); this pre-applies it to pooled workspaces before any execute)
            send(c, "SET TimeZone='UTC'");
        } catch (RuntimeException e) {
            c.close();
            throw e;
        }
        return TestSessions.opened(DuckDbSessions.owned(c), type());
    }

    /** {@inheritDoc} DuckDB's database is the same under every style: its one workspace. */
    @Override
    public Sessions.Session openWorkspaceSession(com.legend.model.ConnectionData style) {
        return openWorkspaceSession();
    }

    private DuckConnection root() {
        DuckConnection r = root;
        if (r == null) {
            DuckDbSessions.library();
            try {
                DuckDatabase database = DuckDatabase.memory(Map.of());
                r = database.connect();
                workspaces = database;
            } catch (DuckException e) {
                throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
            }
            // threads is global: set once, on the root
            send(r, "SET threads=1");
            root = r;
        }
        return r;
    }

    private synchronized void detach(String ws) {
        long t0 = System.nanoTime();
        try {
            com.legend.exec.StatementOrigin.count(com.legend.exec.StatementOrigin.SESSION);
            root().run("DETACH " + ws);
            long dt = System.nanoTime() - t0;
            WorkspaceCensus.closed(dt);
            if (com.legend.diagnostics.Diagnostics.on("detach-trace") && dt > 20_000_000L) {
                System.out.println("[ws-detach] " + dt / 1_000_000L + "ms " + ws);
            }
        } catch (DuckException | RuntimeException e) {
            // a failed DETACH must not mask the test's own outcome, but it may not vanish either: the ceiling above
            // turns a leak into a loud failure within a few sessions
        } finally {
            live.remove(ws);
        }
    }

    // ------------------------------------------------------------------ the helpers' acts on a session

    @Override
    public OwnSessions ownSessions() {
        return OWN;
    }

    private static final OwnSessions OWN = new OwnSessions() {
        @Override
        public boolean isOne(Sessions.Session session) {
            return DuckDbTestSessions.isOne(session);
        }

        @Override
        public Sessions.Session recording(Sessions.Session session, java.util.List<String> into, boolean owning) {
            return DuckDbTestSessions.watching(session, new DuckDbTestSessions.Watch() {
                @Override
                public void sent(String text) {
                    into.add(text);
                }

                @Override
                public void fetched(int rows) {
                }
            }, owning);
        }

        @Override
        public Sessions.Session countingRows(Sessions.Session session, AtomicInteger fetched) {
            return DuckDbTestSessions.watching(session, new DuckDbTestSessions.Watch() {
                @Override
                public void sent(String text) {
                }

                @Override
                public void fetched(int rows) {
                    fetched.addAndGet(rows);
                }
            }, false);
        }

        @Override
        public void begin(Sessions.Session session) {
            DuckDbTestSessions.begin(session);
        }

        @Override
        public void rollback(Sessions.Session session) {
            DuckDbTestSessions.rollback(session);
        }

        @Override
        public void commit(Sessions.Session session) {
            DuckDbTestSessions.commit(session);
        }

        @Override
        public boolean transactionOpen(Sessions.Session session) {
            return DuckDbTestSessions.transactionOpen(session);
        }

        /** {@inheritDoc} DuckDB writes a list's, an array's, a struct's, a map's or a union's text by its own cast:
         *  every column of the answer cast to VARCHAR, in the answer's order. */
        @Override
        public String asTexts(String sql, java.util.List<String> reported) {
            for (String type : reported) {
                String t = type.toUpperCase(java.util.Locale.ROOT);
                if (t.endsWith("]") || t.startsWith("STRUCT(") || t.startsWith("MAP(") || t.startsWith("UNION(")) {
                    return "SELECT CAST(COLUMNS(*) AS VARCHAR) FROM (" + sql + ") AS texts";
                }
            }
            return sql;
        }

        @Override
        public java.util.List<java.util.List<String>> refereeTexts(Sessions.Session session, String sql) {
            java.util.List<java.util.List<String>> rows = new java.util.ArrayList<>();
            try (com.legend.duckdb.DuckStatement asked = DuckDbTestSessions.connectionOf(session)
                    .prepare("SELECT CAST(COLUMNS(*) AS VARCHAR) FROM (" + sql + ") AS texts");
                    com.legend.duckdb.DuckResult answer = asked.execute()) {
                int width = answer.columns().size();
                for (com.legend.duckdb.DuckChunk next = answer.next(); next != null; next = answer.next()) {
                    try (com.legend.duckdb.DuckChunk chunk = next) {
                        for (int r = 0; r < chunk.size(); r++) {
                            java.util.List<String> row = new java.util.ArrayList<>(width);
                            for (int c = 0; c < width; c++) {
                                com.legend.duckdb.DuckVector cells = chunk.vector(c);
                                row.add(cells.valid(r) ? cells.getString(r) : null);
                            }
                            rows.add(java.util.Collections.unmodifiableList(row));
                        }
                    }
                }
            } catch (DuckException e) {
                throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
            }
            return java.util.Collections.unmodifiableList(rows);
        }
    };
}
