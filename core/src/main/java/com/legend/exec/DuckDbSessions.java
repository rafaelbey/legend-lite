// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.Nullable;
import com.legend.duckdb.DuckConnection;
import com.legend.duckdb.DuckException;

/**
 * DuckDB's sessions, read through DuckDB's C library ({@code //duckdb}; the serving path's step 8, D16), never its
 * JDBC driver: a session is the binding's connection and its statements {@link DuckDbStatements}, a kept file's as
 * any other's. DuckDB's own, as its connector is: exec's other classes reach it through {@link Sessions.Library} and
 * name no database.
 */
public final class DuckDbSessions {

    private DuckDbSessions() {
    }

    /** DuckDB's library loaded, once a process, as every session of DuckDB's loads it (the file the server names): for
     *  a caller that opens the binding's database itself (the tests'). */
    public static void library() {
        DuckDbConnector.library();
    }

    /** A session that OWNS the DuckDB {@code connection}: closing it closes the connection. */
    public static Sessions.Session owned(DuckConnection connection) {
        return new Native(connection, true, null);
    }

    /** {@link #owned(DuckConnection)}, its database reading a load's file from {@code folder} alone (a database fenced
     *  to it, as {@link Sessions#owned(java.sql.Connection, Sessions.FileFolder)}'s). */
    public static Sessions.Session owned(DuckConnection connection, Sessions.FileFolder folder) {
        return new Native(connection, true, folder);
    }

    /** A session over the DuckDB {@code connection} its caller keeps: closing it closes nothing (one session per
     *  connection is the caller's to keep, as {@link Sessions#borrowed(java.sql.Connection)}'s). */
    public static Sessions.Session borrowed(DuckConnection connection) {
        return new Native(connection, false, null);
    }

    /** {@link #borrowed(DuckConnection)}, its database reading a load's file from {@code folder} alone. */
    public static Sessions.Session borrowed(DuckConnection connection, Sessions.FileFolder folder) {
        return new Native(connection, false, folder);
    }

    /** A DuckDB file open in this process: opening it is what costs, a connection to it almost nothing. */
    record OpenFile(com.legend.duckdb.DuckDatabase database) implements DatabaseConnector.OpenFile {
        @Override
        public Sessions.Session connect(boolean writes) {
            try {
                return owned(database.connect(!writes));
            } catch (DuckException e) {
                throw connectionError(e);
            }
        }

        @Override
        public void attach(DatabaseConnector.Catalog catalog) {
            try {
                database.attach(new com.legend.duckdb.DuckDatabase.Catalog(catalog.at().name(), catalog.at().uri(),
                        catalog.values()), connection -> new DuckDbStatements(connection, new SessionState()).signsIn(catalog));
            } catch (DuckException e) {
                throw connectionError(e);
            }
        }

        @Override
        public void close() {
            database.close();
        }
    }

    /** The DuckDB connection beneath {@code session}, or null for a session of any other database: what exec's own
     *  tests read the session's database through (a statement of their own, beside the plan's). */
    static @Nullable DuckConnection duckOf(Sessions.Session session) {
        return Sessions.root(session) instanceof Native n ? n.c : null;
    }

    /** A DuckDB session's open or close failed: {@code CONNECTION_ERROR}, DuckDB's own message verbatim (it gives no
     *  SQLSTATE), as {@link RaisedErrors#connectionError(java.sql.SQLException)} words a driver's. */
    static com.legend.error.DataError connectionError(DuckException e) {
        String own = String.valueOf(e.getMessage());
        return com.legend.error.DataError.database(com.legend.error.ErrorKind.CONNECTION_ERROR, null, own, own, e);
    }

    /**
     * A DuckDB session: the binding's connection, its statements {@link DuckDbStatements}. It has no JDBC connection
     * ({@link Sessions.Library}): every act on it is its statements' or its own.
     */
    private static final class Native extends Sessions.Library {
        private final DuckConnection c;
        private final boolean owning;
        private final Sessions.@Nullable FileFolder folder;
        private final SessionState state = new SessionState();

        Native(DuckConnection c, boolean owning, Sessions.@Nullable FileFolder folder) {
            this.c = c;
            this.owning = owning;
            this.folder = folder;
        }

        @Override
        Sessions.@Nullable FileFolder fileFolder() {
            return folder;
        }

        @Override
        public SessionState state() {
            return state;
        }

        @Override
        Statements statementsWith(SessionState state) {
            return new DuckDbStatements(c, state);
        }

        @Override
        boolean closedNow() {
            return c.closed();
        }

        @Override
        String product() {
            return DuckDbConnector.INSTANCE.jdbcProduct();
        }

        @Override
        void turn(boolean begin) {
            try {
                if (begin) {
                    c.setAutoCommit(false);
                } else {
                    c.rollback();
                    c.setAutoCommit(true);
                }
            } catch (DuckException e) {
                throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
            }
        }

        @Override
        public void close() {
            if (owning) {
                try {
                    c.close();
                } catch (IllegalStateException e) {
                    // the binding's call failing is its one failure (Duck.fail), a DataError as the holder's close is
                    // (the pool drops any close's failure, its evictor going on)
                    throw new com.legend.error.DataError("DuckDB's connection did not close: " + e.getMessage(), e);
                }
            }
        }
    }
}
