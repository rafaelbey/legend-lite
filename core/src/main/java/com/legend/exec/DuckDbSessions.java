// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.Nullable;
import com.legend.duckdb.DuckConnection;
import com.legend.duckdb.DuckDatabase;
import com.legend.duckdb.DuckException;

/**
 * DuckDB's sessions, read through DuckDB's C library ({@code //duckdb}; the serving path's step 8, D16), never its
 * JDBC driver: a session is the binding's connection and its statements {@link DuckDbStatements}; a kept file's holder
 * ({@link Keeper.Holder}) is the binding's database on the file. DuckDB's own, as its connector is: exec's other classes
 * reach it through {@link Sessions.Library} and {@link Keeper.Holder} and name no database.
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

    /** A kept file's holder: the DuckDB file {@code path} opened with {@code settings} (its {@code access_mode}). */
    static Keeper.Holder keptFile(String path, java.util.Map<String, String> settings) {
        try {
            return new Held(DuckDatabase.file(path, settings));
        } catch (DuckException e) {
            throw connectionError(e);
        }
    }

    /** A kept DuckDB file's database: each session a connection of its own to it. */
    private record Held(DuckDatabase database) implements Keeper.Holder {
        @Override
        public Sessions.Session connect() {
            try {
                return new Native(database.connect(), true, null);
            } catch (DuckException e) {
                throw connectionError(e);
            }
        }

        @Override
        public void close() {
            try {
                database.close();
            } catch (IllegalStateException e) {
                // DuckDB's close answers nothing: the binding's call failing is its one failure (Duck.fail)
                throw new com.legend.error.DataError("DuckDB's database file did not close: " + e.getMessage(), e);
            }
        }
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
                    // the binding's call failing is its one failure (Duck.fail), a DataError as the holder's close is:
                    // the keeper drops a close's DataError as one that closed, and its sweep goes on (the round 13
                    // audit's nit 1: anything else ended the sweep's thread, and the idle close and the cap with it)
                    throw new com.legend.error.DataError("DuckDB's connection did not close: " + e.getMessage(), e);
                }
            }
        }
    }
}
