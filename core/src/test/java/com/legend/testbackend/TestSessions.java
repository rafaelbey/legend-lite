// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testbackend;

import com.legend.exec.Sessions;
import com.legend.model.ConnectionDefinition.DatabaseType;

import java.sql.Connection;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * THE TEST SIDE'S SESSIONS OVER ITS OWN CONNECTIONS (D70, 2026-10-30, the seam's step A). The product makes a session
 * once and holds it; a test opens a JDBC connection of its own, sends its own statements on it (its tables, its
 * asserts) and hands the same connection to the product many times. One session per connection is what the product's
 * memo needs (the seeds established, the session statements run, D66), so this class keeps it: {@link #over} answers
 * the one session over a connection, {@link #owning} registers the session a backend opens for the runner, and
 * {@link #connectionOf} gives a harness that sends its own JDBC on the body's session (the corpus's referee brackets,
 * the fixture asides) the connection beneath it. This is the keying the product's {@code SessionState} map did for
 * everyone until D70, moved to the one side that holds raw connections.
 */
public final class TestSessions {
    private TestSessions() {
    }

    /** The one session over each connection a test handed in. The session references its connection, so a weak key
     *  would never clear: every entry whose connection is closed is purged at each registration instead ({@link
     *  #purge}; the D70 audit: a closed connection, its session and its state -- the wire types of every statement
     *  the body ran -- stayed for the JVM otherwise). */
    private static final Map<Connection, Sessions.Session> OVER =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /** Each session's connection by the session's identity ({@link Sessions#identity}: an opaque token the session
     *  holds, so the entry clears with the session), for {@link #connectionOf}. */
    private static final Map<Object, Connection> OF =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /** The one session over {@code connection}: the owning session a backend registered for it ({@link #owning}), else
     *  a borrowed session made once ({@link Sessions#borrowed}: closing it closes nothing). */
    public static Sessions.Session over(Connection connection) {
        purge();
        return OVER.computeIfAbsent(connection, c -> {
            Sessions.FileFolder folder = FOLDERS.get(c);
            Sessions.Session s = folder == null ? Sessions.borrowed(c) : Sessions.borrowed(c, folder);
            OF.put(Sessions.identity(s), c);
            return s;
        });
    }

    /** The session that OWNS {@code connection} ({@link Sessions#owned}: closing it closes the connection), registered
     *  as the one session over it. */
    public static Sessions.Session owning(Connection connection) {
        purge();
        Sessions.FileFolder folder = FOLDERS.get(connection);
        Sessions.Session s = folder == null ? Sessions.owned(connection) : Sessions.owned(connection, folder);
        OVER.put(connection, s);
        OF.put(Sessions.identity(s), connection);
        return s;
    }

    /** {@code connection}'s database reads a load's file from {@code folder} (Sessions.FileFolder): every session this
     *  class makes over it carries it (A2b's follow-up, 2026-12-10: the backend that opens the connection says so, the
     *  warehouse's {@code DuckDbWarehouseBackend}, so every harness on it -- the corpus, the stress tool, the #TS
     *  tests -- stages a load's copy where its server reads files). */
    public static void readsFilesFrom(Connection connection, Sessions.FileFolder folder) {
        // registered before any session is made over the connection, and once: a late or second registration would be
        // ignored or would silently replace the first (the landing audit's N1) -- refused by name instead
        if (OVER.containsKey(connection)) {
            throw new IllegalStateException("a file folder registered after a session was made over the connection");
        }
        Sessions.FileFolder before = FOLDERS.putIfAbsent(connection, folder);
        if (before != null && !before.equals(folder)) {
            throw new IllegalStateException("a connection registered with two file folders: " + before + ", " + folder);
        }
    }

    /** Each connection's file folder, where its backend named one ({@link #readsFilesFrom}). */
    private static final Map<Connection, Sessions.FileFolder> FOLDERS =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /** The entries whose connection is closed, dropped: {@code isClosed} on a closed connection is the driver's own
     *  flag, no round trip. */
    private static void purge() {
        synchronized (OVER) {
            OVER.values().removeIf(Sessions::closed);
        }
    }

    /** {@code session} as a backend of {@code type} opened it ({@link TestBackend#openSession}): the type is what a
     *  test's own reads on it are checked against ({@link Fixture#on(Sessions.Session)}; the tests' contract, T,
     *  2026-12-15: a test holds the session, not the connection its backend opened). */
    public static Sessions.Session opened(Sessions.Session session, DatabaseType type) {
        TYPES.put(Sessions.identity(session), type);
        return session;
    }

    /** The database type of {@code session} (or any view of it): the one its backend named ({@link #opened}), else,
     *  for a session made over a test's own connection ({@link #over}), the one its connection's product names; any
     *  other session is refused by name. */
    public static DatabaseType typeOf(Sessions.Session session) {
        Object identity = Sessions.identity(session);
        DatabaseType type = TYPES.get(identity);
        if (type == null) {
            Connection beneath = OF.get(identity);
            if (beneath == null) {
                throw new IllegalStateException("no database type is known for this session: a test backend names the"
                        + " type of the sessions it opens (TestBackend.openSession); for any other, name it"
                        + " (Fixture.on(session, type))");
            }
            try {
                type = TestBackends.of(beneath).type();
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException("the session's database cannot be told from its connection", e);
            }
            TYPES.put(identity, type);
        }
        return type;
    }

    /** Each session's database type by the session's identity (the entry clears with the session). */
    private static final Map<Object, DatabaseType> TYPES =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /** The backend's own acts for {@code session}, where it has no JDBC connection beneath it
     *  ({@link TestBackend#ownSessions}); null for a JDBC session. */
    private static TestBackend.@com.legend.base.Nullable OwnSessions own(Sessions.Session session) {
        DatabaseType type = TYPES.get(Sessions.identity(session));
        if (type == null) {
            return null;
        }
        TestBackend.OwnSessions own = TestBackends.of(type).ownSessions();
        return own != null && own.isOne(session) ? own : null;
    }

    /** {@code made}, a session over {@code from}'s database, as one of {@code from}'s type. */
    private static Sessions.Session typed(Sessions.Session made, Sessions.Session from) {
        TYPES.put(Sessions.identity(made), typeOf(from));
        return made;
    }

    /** A host's {@link Sessions.Opener} over a test's own connections: each session it opens OWNS a new connection
     *  of them ({@link #owning}). */
    public static Sessions.Opener opening(Connections connections) {
        return () -> owning(connections.open());
    }

    /** A test's own connections, each one new. */
    @FunctionalInterface
    public interface Connections {
        Connection open() throws java.sql.SQLException;
    }

    /** The rows {@code sql} answers beneath {@code session}: each cell the database's own text, read as a referee
     *  reads, outside the body's run ({@code TestBackend.OwnSessions.refereeTexts}). */
    public static java.util.List<java.util.List<String>> refereeTexts(Sessions.Session session, String sql) {
        TestBackend.OwnSessions own = own(session);
        if (own != null) {
            return own.refereeTexts(session, sql);
        }
        java.util.List<java.util.List<String>> rows = new java.util.ArrayList<>();
        try (java.sql.Statement asked = connectionOf(session).createStatement();
                java.sql.ResultSet answered = asked.executeQuery(sql)) {
            while (answered.next()) {
                java.util.List<String> row = new java.util.ArrayList<>();
                for (int i = 1; i <= answered.getMetaData().getColumnCount(); i++) {
                    row.add(answered.getString(i));
                }
                rows.add(row);
            }
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(sql, e);
        }
        return rows;
    }

    /** Whether a JDBC connection is beneath {@code session}: false for one on its database's own library (DuckDB's),
     *  whose statements a test sends on the session itself ({@link Fixture}). */
    public static boolean onJdbc(Sessions.Session session) {
        return own(session) == null;
    }

    /** The connection beneath {@code session} (or any view of it), for a session this class made; a session it did
     *  not make, and one with no JDBC connection beneath it, is refused by name. */
    public static Connection connectionOf(Sessions.Session session) {
        Connection c = OF.get(Sessions.identity(session));
        if (c == null && own(session) != null) {
            throw new IllegalStateException("this session's database is read through a library of its own: there is"
                    + " no JDBC connection beneath it (send a test's statements on the session: Fixture)");
        }
        if (c == null) {
            throw new IllegalStateException("no connection is known beneath this session: the test side knows the"
                    + " sessions it made (TestSessions.over, TestSessions.owning), not the product's own");
        }
        return c;
    }

    /**
     * A RECORDING SESSION on {@code session}'s database: every statement the product sends on it is appended to
     * {@code into}, in order, as the driver is handed it (a prepared one at each execution: {@link
     * RecordingConnection}). A session of its own (its own state: seeds, reported types), over the same connection;
     * closing it closes nothing. What a test reads of a run's statements (the tests' contract, T, 2026-12-15: the test
     * holds the session and the list, and the recording is its backend's; it is the driver's connection recorded
     * until exec keeps a record of a run itself, the serving path's plan, 2.1).
     */
    public static Sessions.Session recording(Sessions.Session session, java.util.List<String> into) {
        TestBackend.OwnSessions own = own(session);
        if (own != null) {
            return typed(own.recording(session, into, false), session);
        }
        return watching(session, RecordingConnection.wrap(connectionOf(session), into), false);
    }

    /** {@link #recording}, the recording session OWNING the connection: closing it closes {@code session}'s
     *  connection (a runner's session source, which closes what it opened). */
    public static Sessions.Session recordingOwned(Sessions.Session session, java.util.List<String> into) {
        TestBackend.OwnSessions own = own(session);
        if (own != null) {
            return typed(own.recording(session, into, true), session);
        }
        return watching(session, RecordingConnection.wrap(connectionOf(session), into), true);
    }

    /** A session on {@code session}'s database that counts into {@code fetched} every row the product fetches on it
     *  ({@link RowCountingConnection}); a session of its own, as {@link #recording}'s; closing it closes nothing. */
    public static Sessions.Session countingRows(Sessions.Session session,
            java.util.concurrent.atomic.AtomicInteger fetched) {
        TestBackend.OwnSessions own = own(session);
        if (own != null) {
            return typed(own.countingRows(session, fetched), session);
        }
        return watching(session, RowCountingConnection.wrap(connectionOf(session), fetched), false);
    }

    /** An opener of recording sessions for a source that opens its own ({@code SessionSource.Fresh}): each session
     *  {@code opener} opens (a backend's: {@link TestBackend#openSession}), {@code setup}'s statements sent on it
     *  first (unrecorded: the test's own fixture), then every statement the product sends on it appended to
     *  {@code into}. */
    public static Sessions.Opener recordingOpener(Sessions.Opener opener, Setup setup, java.util.List<String> into) {
        return () -> {
            Sessions.Session opened = opener.open();
            Fixture fixture = Fixture.on(opened);
            setup.send(fixture::execute);
            return recordingOwned(opened, into);
        };
    }

    /** A fresh session's setup, sent before the session is recorded ({@link #recordingOpener}). */
    @FunctionalInterface
    public interface Setup {
        void send(Sender to) throws java.sql.SQLException;
    }

    /** Where a setup's statements go: the fresh session. */
    @FunctionalInterface
    public interface Sender {
        void execute(String sql) throws java.sql.SQLException;
    }

    /** A session of this class's own over {@code watching}, a recording or counting form of {@code session}'s
     *  connection: made here and never through {@link #over} (such a proxy answers equal to the connection it wraps,
     *  so the memo would answer {@code session} itself and nothing would be seen); it carries {@code session}'s file
     *  folder and database type, and its connection beneath is the watching one. */
    private static Sessions.Session watching(Sessions.Session session, Connection watching, boolean owned) {
        Sessions.FileFolder folder = FOLDERS.get(connectionOf(session));
        Sessions.Session s = owned
                ? folder == null ? Sessions.owned(watching) : Sessions.owned(watching, folder)
                : folder == null ? Sessions.borrowed(watching) : Sessions.borrowed(watching, folder);
        OF.put(Sessions.identity(s), watching);
        TYPES.put(Sessions.identity(s), typeOf(session));
        return s;
    }

    /**
     * A CASE'S OWN TRANSACTION begins on {@code session}: what the case writes is undone by {@link #rollback}, so the
     * next case starts from the same rows (the parity harnesses roll every write case back). The product joins a
     * transaction its caller holds and neither commits nor rolls it back ({@code exec.Sessions.inTransaction}). On the
     * JDBC session beneath that is autocommit off; held here, the one place, so no test file holds the connection
     * for it.
     */
    public static void begin(Sessions.Session session) {
        TestBackend.OwnSessions own = own(session);
        if (own != null) {
            own.begin(session);
            return;
        }
        try {
            connectionOf(session).setAutoCommit(false);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("the case's transaction could not begin", e);
        }
    }

    /** The case's transaction ({@link #begin}) rolled back and ended: the session commits each statement again. */
    public static void rollback(Sessions.Session session) {
        TestBackend.OwnSessions own = own(session);
        if (own != null) {
            own.rollback(session);
            return;
        }
        try {
            Connection c = connectionOf(session);
            c.rollback();
            c.setAutoCommit(true);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("the case's transaction could not be rolled back", e);
        }
    }

    /** The case's transaction ({@link #begin}) committed and ended: the session commits each statement again. */
    public static void commit(Sessions.Session session) {
        TestBackend.OwnSessions own = own(session);
        if (own != null) {
            own.commit(session);
            return;
        }
        try {
            Connection c = connectionOf(session);
            c.commit();
            c.setAutoCommit(true);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("the case's transaction could not be committed", e);
        }
    }

    /** Whether a transaction is open on {@code session}: a case's ({@link #begin}), or one a run left behind (which a
     *  test of the run's own transaction asserts is never so). */
    public static boolean transactionOpen(Sessions.Session session) {
        TestBackend.OwnSessions own = own(session);
        if (own != null) {
            return own.transactionOpen(session);
        }
        try {
            return !connectionOf(session).getAutoCommit();
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("the session's transaction state could not be read", e);
        }
    }
}
