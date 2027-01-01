// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.DatabaseType;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * THE execution-side entry to a SESSION (docs/PLAN_EXECUTION_SPLIT_AND_DATABASE_OWNER_2026_10_03.md C3b): the product
 * name a database's JDBC driver reports (what a handed session is checked against), how a declared connection is
 * opened, and a private in-memory instance of a database (the platform's engine, the system database). Each answer is
 * the database's connector's ({@link Connectors}, the dialect program's Phase 5, 2026-10-16: until then this class held
 * a switch of every database for each); this class decides nothing by a database of its own. Upstream's counterpart is
 * the Java {@code ConnectionManagerSelector} and its per-type {@code DatabaseManager}s.
 *
 * <p>THE ONE WAY IN (D70, 2026-10-30, the seam's step A): a session is made here and nowhere else. A connection the
 * caller opened enters as {@link #owned} (closed with the session) or {@link #borrowed} (never closed here); a session
 * is shared as a {@link #view} (closing the view closes nothing); the openers ({@code open} of a URL,
 * {@link #openPrivate} and the rest) return owned sessions. {@link Session} is an abstract class whose constructor and
 * whose one door to the driver's connection are package-private: no class outside this package can be a session, and
 * nothing outside it reaches a connection through one (the pass-along hole the D69 audit named, closed by the Java
 * access rules); a holder of a view can learn which session it views ({@link #identity}: an opaque token) and nothing
 * more. Until D70 the seam offered ten ways in across two classes, and the server's resolver and the test backends
 * implemented sessions of their own over raw connections. A product session OWNS its connection: {@link #owned} is
 * called by the openers alone, and {@link #borrowed} by no product class
 * ({@code ArchitectureTest.theProductBorrowsNoConnection}) -- a connection wrapped twice would be two sessions with
 * two memos, and a declared seed (DROP IF EXISTS, CREATE) re-run on the second would silently drop what the first
 * wrote; the test side, which holds raw connections, keeps one session per connection ({@code TestSessions}).
 *
 * <p>The SQL a database is written in is the plan side's ({@code com.legend.database.Databases}); this class never
 * renders.
 */
public final class Sessions {
    private Sessions() {
    }

    /** A session handed to execution for a target (the driver's {@code com.legend.exec.SessionSource} since D72, 2026-10-30): closing it releases it -- for a session the caller owns,
     *  nothing; for one the source opened, whatever that source's lease says. Its state ({@link SessionState}: the
     *  seeds established on it, the database's reported column types, the session statements run, D66) is the owning
     *  session's own, one per connection, shared by every {@link #view} of it -- until D70 a process-wide weak map
     *  keyed by the driver's connection held it, because a connection was wrapped as a session anew at every call.
     *  A session is made by this class alone (D70): the constructor and {@link #connection()} are package-private. */
    public abstract static class Session implements AutoCloseable {
        /** This session's identity ({@link Sessions#identity}): an opaque token, so a holder of a view can tell
         *  which session it views and reach nothing of it (the D70 audit: the owner itself would be a closing
         *  session in a view-holder's hands). */
        private final Object token = new Object();

        /** One request at a time on a kept session ({@link Sessions#locked}), in the order they asked: its views'
         *  turn. */
        final Wait.Turn requests = new Wait.Turn();

        Session() {
        }

        /** The token of the session this one is: its own, or the owner's for a view. */
        Object identity() {
            return token;
        }

        /** The driver's connection beneath this session: the seam's alone. A session whose database speaks no JDBC
         *  (a connector's own, MongoDB's) refuses by name. */
        abstract Connection connection();

        /** The folder this session's database reads a load's file from, where the database's own settings name one (a
         *  server that reads files only from its import folder): a fact of the connection, given where the session is
         *  made ({@link #owned(Connection, FileFolder)}); null for none -- the runner's copy is then a private
         *  temporary file. Never the plan's: a deployment fact (G4). */
        abstract @com.legend.base.Nullable FileFolder fileFolder();

        /** What a body driver established on this session ({@link SessionState}): the seeds it ran, the database's
         *  reported column types per statement, whether a write ran since, the session statements run -- facts that
         *  live exactly as long as the session, however many views of it are taken (B1b; D70: the owner's). */
        public abstract SessionState state();

        /** The statements this session runs for the plan runner ({@link Statements}): JDBC's, over
         *  {@link #connection()}, unless the session's database speaks none -- a connector's session gives its own
         *  (2026-10-17, docs/MONGODB_PLAN_2026_10_16.md D12). Taken inside a plan's run alone (THE WALL's rule 3,
         *  {@link com.legend.base.RunScope#statement}, 2026-11-06): the one door to a session's statements. */
        public final Statements statements() {
            com.legend.base.RunScope.statement("a session's statements");
            return statementsOf();
        }

        /** This session's statements, unguarded: the session's own form (JDBC's; a view's its owner's; a connector's
         *  its own), reached through {@link #statements} alone -- and by the owner's transaction bracket. Each sends a
         *  plan's text as it is: no per-execution comment is written in front of it (C1, 2026-11-12, the user's ruling
         *  of 2026-11-10, "Agree with all": the execution id is bound plan data, ExecutionPlan.Sql#stamp). */
        Statements statementsOf() {
            return statementsWith(state());
        }

        /** This session's statements keeping {@code state} (a session opened on first use keeps its own state, the
         *  session beneath it opened later: {@link Lazy}): JDBC's over {@link #connection()}, unless the session reads
         *  its database through a library of its own ({@link Library}). */
        Statements statementsWith(SessionState state) {
            return new JdbcStatements(connection(), state);
        }

        /** {@code work} in one transaction on this session ({@link Statements#inTransaction}: a caller's open one
         *  joined): the body driver's bracket for a program that writes or stages rows (the doors, 2026-10-29: a
         *  session's own fact, reached without its statements, which only the plan runner takes). The owner's act,
         *  as an open is: refused while this thread plans (THE WALL's rule 2). */
        public <T> T inTransaction(java.util.function.Supplier<T> work) {
            com.legend.base.RunScope.opening("a transaction bracket");
            return statementsOf().inTransaction(work);
        }

        /** Whether a send on this session owns its transaction ({@link Statements#ownsTransaction}). The owner's
         *  question: refused while this thread plans. */
        public boolean ownsTransaction() {
            com.legend.base.RunScope.opening("a transaction's owner asked");
            return statementsOf().ownsTransaction();
        }

        @Override
        public abstract void close();
    }

    /**
     * The one folder a database reads a load's file from, named by the database's own settings (the warehouse's
     * {@code --import}; A2b, the user's "A2b okay" of 2026-12-10, under their ruling of 2026-11-10: "the server fences
     * by default: its startup settings name the folders"). Where a session has one, the runner stages a load's copy as
     * a fresh private file inside it, and the database reads that absolute path; where it has none, the copy is a
     * private temporary file. The copy is owner-only (rw------- where the file system is POSIX; on Windows the
     * folder's ACL decides), so the database must run as the runner's own OS user
     * on the same machine (a server elsewhere cannot read the runner's file: unsupported, its read fails; refusing it by
     * name is a follow-up of A2b's). Absolute
     * and normalized, or refused by name.
     */
    public record FileFolder(java.nio.file.Path path) {
        public FileFolder {
            if (!path.isAbsolute()) {
                throw new IllegalArgumentException("a database's file folder is named absolutely: " + path);
            }
            path = path.normalize();
        }
    }

    /** A session over a JDBC connection: the owning one, whose state is the connection's. */
    private static final class Jdbc extends Session {
        private final Connection c;
        private final boolean owning;
        private final SessionState state = new SessionState();
        private final @com.legend.base.Nullable FileFolder folder;

        Jdbc(Connection c, boolean owning, @com.legend.base.Nullable FileFolder folder) {
            this.c = c;
            this.owning = owning;
            this.folder = folder;
        }

        @Override
        @com.legend.base.Nullable FileFolder fileFolder() {
            return folder;
        }

        @Override
        Connection connection() {
            return c;
        }

        @Override
        public SessionState state() {
            return state;
        }

        @Override
        public void close() {
            if (!owning) {
                return;
            }
            try {
                c.close();
            } catch (SQLException e) {
                throw RaisedErrors.connectionError(e);
            }
        }
    }

    /** How long after its run is cancelled a read still waits for the database: far longer than a cancelled
     *  statement's answer and a rollback take. */
    private static final java.time.Duration AFTER_CANCEL = java.time.Duration.ofSeconds(10);

    /**
     * {@code c}'s reads bounded by the run on this thread: one that gets no byte for as long as the run has left, and
     * {@link #AFTER_CANCEL} more, fails, and the driver closes the connection. A cancel ends any other read first; it
     * cannot cross a network that lost the database. Never longer than the driver's own bound, which is answered (0:
     * none), and no bound where nothing cancels the run.
     */
    private static int readsBoundedByTheRun(Connection c) throws SQLException {
        int own = c.getNetworkTimeout();
        com.legend.base.RunControl control = com.legend.base.RunScope.waitControl();
        java.time.Duration left = control == null ? null : control.untilCancelled();
        if (left != null) {
            int within = Math.toIntExact(left.plus(AFTER_CANCEL).toMillis());
            if (own == 0 || within < own) {
                c.setNetworkTimeout(Runnable::run, within);
            }
        }
        return own;
    }

    /**
     * A session read through a library of its database's own, never a JDBC driver (DuckDB's C library, the serving
     * path's step 8, D16: {@code DuckDbSessions}, its database's own file): it has no JDBC connection --
     * {@link #connection()} refuses by name -- and every act on it is its statements' or its own. Exec reaches such a
     * database through this class alone, naming none.
     */
    abstract static class Library extends Session {
        @Override
        final Connection connection() {
            throw new IllegalStateException("a session read through its database's own library ("
                    + product() + "'s) has no JDBC connection");
        }

        /** Whether the session's connection is closed: the library's own flag, no round trip. */
        abstract boolean closedNow();

        /** The product name its database reports (as its JDBC driver's {@code getDatabaseProductName} would). */
        abstract String product();

        /** A catalog's turn begins ({@code begin}: autocommit off) or ends (rolled back, autocommit restored)
         *  ({@link #beginTurn}, {@link #endTurn}); a failure a {@link com.legend.error.DataError}. */
        abstract void turn(boolean begin);
    }

    /** The session {@code session} is or views, and for one opened on first use or on a kept file, the session
     *  beneath (opened now, for one opened on first use: asked inside a run). */
    static Session root(Session session) {
        Session s = session;
        while (true) {
            if (s instanceof View v) {
                s = v.owner;
            } else if (s instanceof Locked l) {
                s = l.owner;
            } else if (s instanceof Lent l) {
                s = l.borrowed.held();
            } else if (s instanceof Lazy l) {
                s = l.opened();
            } else {
                return s;
            }
        }
    }

    /** A non-closing view of a session: the owner's connection, state, version and statements. */
    private static final class View extends Session {
        private final Session owner;

        View(Session owner) {
            this.owner = owner;
        }

        @Override
        Connection connection() {
            return owner.connection();
        }

        @Override
        Object identity() {
            return owner.identity();
        }

        @Override
        @com.legend.base.Nullable FileFolder fileFolder() {
            return owner.fileFolder();
        }

        @Override
        public SessionState state() {
            return owner.state();
        }

        @Override
        Statements statementsOf() {
            return owner.statementsOf();
        }

        @Override
        Statements statementsWith(SessionState state) {
            return owner.statementsWith(state);
        }

        @Override
        public void close() {
            // a view: the owner closes
        }
    }

    /** A session OPENED ON FIRST USE (THE WALL, 2026-11-06): {@code open} runs when the session's connection is first
     *  reached -- a statement taken, inside a plan's run (rule 3) -- never when the session is made, so a planner may
     *  name it (the graph's system database, {@code SystemDatabase}) and open nothing (rule 2). Its state is its own
     *  from the start; closing it closes what it opened, if anything. */
    public static Session lazy(java.util.function.Supplier<Session> open) {
        return new Lazy(open);
    }

    /** {@link #lazy}'s session. */
    private static final class Lazy extends Session {
        private final java.util.function.Supplier<Session> open;
        private final SessionState state = new SessionState();
        /** The session beneath, once opened (set once). */
        private final java.util.concurrent.atomic.AtomicReference<@com.legend.base.Nullable Session> opened =
                new java.util.concurrent.atomic.AtomicReference<>();

        Lazy(java.util.function.Supplier<Session> open) {
            this.open = open;
        }

        /** Whether this session was closed: it opens nothing after (the final audit, 2026-11-06). */
        private final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();

        /** The session beneath, opened now if it is not yet; refused once this session is closed. */
        synchronized Session opened() {
            if (closed.get()) {
                throw new IllegalStateException("a session opened on first use, reached after it was closed");
            }
            Session o = opened.get();
            if (o == null) {
                o = open.get();
                opened.set(o);
            }
            return o;
        }

        /** The session beneath where it was opened, else null (nothing opened by asking). */
        @com.legend.base.Nullable Session ifOpened() {
            return opened.get();
        }

        @Override
        @com.legend.base.Nullable FileFolder fileFolder() {
            // asked inside a run, where a load's file is staged: the session beneath is open by then
            return opened().fileFolder();
        }

        @Override
        Connection connection() {
            return opened().connection();
        }

        @Override
        Statements statementsOf() {
            return opened().statementsWith(state);
        }

        @Override
        Statements statementsWith(SessionState state) {
            return opened().statementsWith(state);
        }

        @Override
        public SessionState state() {
            return state;
        }

        @Override
        public synchronized void close() {
            closed.set(true);
            Session o = ifOpened();
            if (o != null) {
                o.close();
            }
        }
    }

    /** A session that OWNS {@code connection}: closing it closes the connection (a close that fails is a
     *  {@link com.legend.error.DataError}). */
    public static Session owned(Connection connection) {
        return new Jdbc(connection, true, null);
    }

    /** {@link #owned(Connection)}, its database reading a load's file from {@code folder} ({@link FileFolder}): the
     *  folder its own settings name, given by whoever configured the connection to it. */
    public static Session owned(Connection connection, FileFolder folder) {
        return new Jdbc(connection, true, folder);
    }

    /** A session over a connection its caller keeps: closing it closes nothing. One session per connection is the
     *  caller's to keep (D70): a second session over the same connection has a state of its own. */
    public static Session borrowed(Connection connection) {
        return new Jdbc(connection, false, null);
    }

    /** {@link #borrowed(Connection)}, its database reading a load's file from {@code folder} ({@link FileFolder}). */
    public static Session borrowed(Connection connection, FileFolder folder) {
        return new Jdbc(connection, false, folder);
    }

    /** A non-closing view of {@code session}: the same connection, state and version; closing it closes nothing
     *  (the program entry's, the test runners': D68). */
    public static Session view(Session session) {
        return new View(session);
    }

    /** A view of a KEPT session (a project's database, a lane's shared one) that serves one request at a time
     *  (docs/DATA_DELIVERY_DESIGN_2026_11_10.md §3 rule 4, A4): it takes the owner's lock when made and lets it go when
     *  closed, so two requests never run statements on one connection at once (two payloads' tables dropped and made
     *  over each other: the correctness audit's S8). Reentrant: a request's nested views of its own session wait on
     *  nothing. The requests are served in the order they asked, and a wait for another's turn is stopped with this
     *  request's run ({@link Wait.Turn}), or refused as busy ({@link com.legend.error.Busy}) once it has waited the
     *  wait its run's caller named ({@code RunControl.busyAfter}: lite's own HTTP door names one; a run that names
     *  none waits its turn; the serving path's D13, ruled 2026-12-15). */
    static Session locked(Session owner) {
        Session root = owner;
        while (root instanceof View v) {
            root = v.owner;
        }
        return new Locked(owner, root.requests);
    }

    /** {@code session}'s kept in-memory database never lent again, where it is one the pool lent ({@link #lent}): a
     *  load run on it failed part-way, so it may not hold what its key names: closed when it is given back, and made
     *  again from its loads by the next request that needs it. Any other session is left as it is (the caller's own,
     *  or one opened for this use alone). */
    static void spoil(Session session) {
        if (session instanceof Lent l) {
            l.spoiled.set(true);
        }
    }

    /** {@code kind}'s kept in-memory database {@code key} names, borrowed from the process's pool
     *  ({@link ConnectionPool#borrow}): made by {@code make} on this thread where none is kept, lent to this request
     *  alone until the view is closed (the borrow is its turn), and given back then, closed where it was spoiled. */
    static Session lent(ConnectionPool.Kind<Session> kind, com.legend.cache.Hash key,
            java.util.function.Supplier<Session> make) {
        return lent(kind, new ConnectionPool.Key(java.util.List.of(key.hex())), make);
    }

    /** {@link #lent(ConnectionPool.Kind, com.legend.cache.Hash, java.util.function.Supplier)} by a pool's own key. */
    static Session lent(ConnectionPool.Kind<Session> kind, ConnectionPool.Key key,
            java.util.function.Supplier<Session> make) {
        return new Lent(ConnectionPool.inUse().borrow(kind, key, make::get, com.legend.base.RunScope.waitControl()));
    }

    /** A kept in-memory database's kind: one a key, lent one request at a time, alive while its
     *  connection is open ({@link #closed}), closed by its session's close. */
    static ConnectionPool.Kind<Session> keptDatabases(String name) {
        return new ConnectionPool.Kind<>(name, ConnectionPool.Shape.DATABASE, held -> !closed(held), Session::close);
    }

    /** {@link #lent}'s view: the borrowed database's connection and state; its close gives it back, to be kept unless
     *  it was spoiled ({@link #spoil}) or a program's own SQL ran on it ({@link SessionState#sentProgramsOwnSql}: it
     *  may leave anything on the session, a temporary table, a variable, a transaction it opened, and the next request
     *  would read it), as a server database's pooled connection is closed then. */
    private static final class Lent extends Session {
        private final ConnectionPool.Lent<Session> borrowed;
        private final java.util.concurrent.atomic.AtomicBoolean spoiled = new java.util.concurrent.atomic.AtomicBoolean();

        Lent(ConnectionPool.Lent<Session> borrowed) {
            this.borrowed = borrowed;
        }

        @Override
        Connection connection() {
            return borrowed.held().connection();
        }

        @Override
        Object identity() {
            return borrowed.held().identity();
        }

        @Override
        @com.legend.base.Nullable FileFolder fileFolder() {
            return borrowed.held().fileFolder();
        }

        @Override
        public SessionState state() {
            return borrowed.held().state();
        }

        @Override
        Statements statementsOf() {
            return borrowed.held().statementsOf();
        }

        @Override
        Statements statementsWith(SessionState state) {
            return borrowed.held().statementsWith(state);
        }

        @Override
        public void close() {
            borrowed.giveBack(!spoiled.get() && !state().sentProgramsOwnSql());
        }
    }

    /** {@link #locked}'s view: the turn held from its making to its first close. */
    private static final class Locked extends Session {
        private final Session owner;
        private final Wait.Turn turn;
        private final java.util.concurrent.atomic.AtomicBoolean held = new java.util.concurrent.atomic.AtomicBoolean(true);

        Locked(Session owner, Wait.Turn turn) {
            com.legend.base.RunControl control = com.legend.base.RunScope.waitControl();
            turn.take(control, control == null ? null : control.busy());
            this.owner = owner;
            this.turn = turn;
        }

        @Override
        Connection connection() {
            return owner.connection();
        }

        @Override
        Object identity() {
            return owner.identity();
        }

        @Override
        @com.legend.base.Nullable FileFolder fileFolder() {
            return owner.fileFolder();
        }

        @Override
        public SessionState state() {
            return owner.state();
        }

        @Override
        Statements statementsOf() {
            return owner.statementsOf();
        }

        @Override
        Statements statementsWith(SessionState state) {
            return owner.statementsWith(state);
        }

        @Override
        public void close() {
            // a view: the owner closes; the request's turn goes
            if (held.compareAndSet(true, false)) {
                turn.give();
            }
        }
    }

    /** The identity of the session {@code session} is or views: an opaque token, the same for every view of one
     *  session and for the session itself, and nothing else -- not the session, whose close is its owner's. A test
     *  harness keeps its own connection per session it opened by this ({@code TestSessions}: the corpus's SQL-text replay
     *  and fixture asides send their own JDBC on the body's connection); the product asks nothing of it. */
    public static Object identity(Session session) {
        return session.identity();
    }

    /** Whether {@code session}'s connection is closed -- or unanswerable, which only a broken connection produces;
     *  treating it live would cache the wreck (the handle stores' liveness test). A session over no JDBC connection
     *  (a connector's own) is never closed by this test: none is kept in a handle store. */
    public static boolean closed(Session session) {
        Session s = session;
        while (s instanceof View || s instanceof Locked || s instanceof Lent) {
            s = s instanceof View v ? v.owner : s instanceof Locked l ? l.owner : ((Lent) s).borrowed.held();
        }
        if (s instanceof Lazy l) {
            Session o = l.ifOpened();
            if (o == null) {
                return false;   // nothing opened: nothing closed (asking opens nothing)
            }
            return closed(o);
        }
        if (s instanceof Library l) {
            return l.closedNow();
        }
        if (!(s instanceof Jdbc jdbc)) {
            return false;
        }
        try {
            return jdbc.c.isClosed();
        } catch (SQLException e) {
            return true;
        }
    }

    /** The product name the driver of {@code session} reports: the handle a refusal names. */
    static String product(Session session) {
        Session root = root(session);
        return root instanceof Library l ? l.product() : product(root.connection());
    }

    /** Opens a session on a system connection: the HOST's to configure, apart from every runtime's (the platform holds
     *  no server credential, C3b) -- a server engine's system database lives in it (the driver's {@code SystemDatabase} since D72).
     *  It answers a session that owns its connection, made by exec's own makers ({@link #owned}, or a database's own
     *  library's: DuckDB's), never a bare JDBC connection: a database read through its own library has none to hand
     *  over (the serving path's step 8, 2026-12-14, PR #276: until then it answered a connection, which this class
     *  wrapped through JDBC). */
    @FunctionalInterface
    public interface Opener {
        Session open() throws SQLException;
    }

    /** The session {@code opener} opens, owned: a failure of the open is a {@link com.legend.error.DataError}. */
    public static Session open(Opener opener) {
        com.legend.base.RunScope.opening("a session opened");
        try {
            return opener.open();
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }

    /** Does {@code type} have a private in-process instance ({@link #openPrivate})? A server engine has none: its
     *  system database is on a system connection the host configures ({@link Opener}). */
    public static boolean inProcess(DatabaseType type) {
        return Connectors.of(type).inProcess();
    }

    /** The product name the JDBC driver of {@code type} reports ({@code DatabaseMetaData.getDatabaseProductName}). */
    public static String jdbcProduct(DatabaseType type) {
        return Connectors.of(type).jdbcProduct();
    }

    /** {@code session} is a session on {@code declared}: a session on another database is refused, never
     *  reinterpreted (D67, 2026-10-30: the execution front door holds no connection). */
    public static void check(Session session, DatabaseType declared) {
        com.legend.base.RunScope.statement("a session's check");
        Session root = root(session);
        checkProduct(root instanceof Library l ? l.product() : product(root.connection()), declared);
    }

    /** A session whose database reports {@code product} is a session on {@code declared}: else refused, never
     *  reinterpreted -- the driver's, and a library's of its database's own ({@link Library}). */
    static void checkProduct(String product, DatabaseType declared) {
        if (!jdbcProduct(declared).equals(product)) {
            throw new com.legend.error.NotImplementedException("the query executes on " + declared
                    + " but the session is " + product + " — dialect/connection mismatch");
        }
    }

    /** {@link #check(Session, DatabaseType)} of the driver's connection (the seam's): a DuckDB target is met on one
     *  only where a server speaks for DuckDB over a wire (the warehouse's PostgreSQL protocol); the product opens every
     *  DuckDB database of its own through its C library ({@link Library}). */
    static void check(Connection session, DatabaseType declared) {
        checkProduct(product(session), declared);
    }

    /** Whether the session commits each statement itself, so a transaction is its holder's to open: a caller that
     *  turned autocommit off (the corpus harness brackets an effect body as one attempt, committed on a pass and
     *  rolled back on a failure) holds it; a script's bracket must not nest inside, and a failure is the caller's to
     *  unwind. */
    static boolean ownsTransaction(Connection session) {
        try {
            return session.getAutoCommit();
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /**
     * {@code work} in one transaction of {@code session} (the writes design's L0, §4): when the session commits each
     * statement itself, autocommit is turned off, the work's statements commit together, and on any failure they roll
     * back, autocommit restored either way; when the caller turned autocommit off, the transaction is the caller's:
     * joined, neither committed nor rolled back here (the parity harnesses roll every write case back). {@code state}
     * is the session's: a rollback clears its memo of the session statements (D66).
     */
    static <T> T inTransaction(Connection session, SessionState state, java.util.function.Supplier<T> work) {
        if (!ownsTransaction(session)) {
            return work.get();
        }
        try {
            session.setAutoCommit(false);
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
        T out;
        // the seam's own transaction: the session statements are remembered inside it (J6), its rollback clears them
        state.ownTransactionBegan();
        try {
            out = work.get();
            session.commit();
        } catch (RuntimeException | Error failure) {
            unwind(session, state, failure);
            throw failure;
        } catch (SQLException e) {
            com.legend.error.DataError failure = RaisedErrors.dataError(e, java.util.List.of(), () -> JdbcStatements.held(session, state, e));
            unwind(session, state, failure);
            throw failure;
        } finally {
            state.ownTransactionEnded();
        }
        try {
            session.setAutoCommit(true);
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
        return out;
    }

    /** A run's turn on the process's system CATALOG begins (docs/SYSTEM_CATALOG_DESIGN_2026_11_08.md 4.5, L4b,
     *  2026-11-09): autocommit off, so what the run registers there -- its model's rows -- stays inside one transaction
     *  that {@link #endTurn} rolls back. Its holder's act ({@code SystemDatabase}), refused while this thread plans. */
    static void beginTurn(Session session) {
        com.legend.base.RunScope.opening("a catalog's turn");
        Session root = root(session);
        if (root instanceof Library l) {
            l.turn(true);
        } else {
            try {
                root.connection().setAutoCommit(false);
            } catch (SQLException e) {
                throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
            }
        }
        session.state().turnBegan();
    }

    /** A run's turn on the catalog ends: its transaction rolled back -- whatever the run registered or read -- and
     *  autocommit restored; the session's memo forgets what ran inside it (a registration, a session statement). */
    static void endTurn(Session session) {
        com.legend.base.RunScope.opening("a catalog's turn");
        session.state().rolledBack();
        session.state().turnEnded();
        Session root = root(session);
        if (root instanceof Library l) {
            l.turn(false);
            return;
        }
        try {
            Connection c = root.connection();
            c.rollback();
            c.setAutoCommit(true);
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** The transaction rolled back and autocommit restored after {@code failure}; a failure of either is suppressed
     *  into it, so the work's own failure is the one reported. */
    private static void unwind(Connection session, SessionState state, Throwable failure) {
        // a session statement run inside the transaction may be undone with it (Postgres's SET is transactional): the
        // session's memo forgets them, and the next statement runs them again (D66) -- before the rollback, whose own
        // failure would leave the transaction's fate unknown
        state.rolledBack();
        try {
            session.rollback();
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
        try {
            session.setAutoCommit(true);
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
    }

    /** The database product {@code session} reports (its connector reads it). */
    private static String product(Connection session) {
        try {
            return Connectors.product(session);
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** How a declared connection is opened, as its database's connector answers: a JDBC URL opened fresh per use, or an
     *  in-memory database whose identity the opener keeps (its tables persist across uses — the server's feature). */
    public sealed interface Opening {
        /** A database reached by URL; each use opens (and its lease closes) a connection. */
        record Url(String url) implements Opening {
        }

        /** An in-memory database a connector keeps by name: the user's name where the declaration gives one, else one
         *  the opener makes. */
        record Named(DatabaseConnector.NamedMemory memory, @com.legend.base.Nullable String name) implements Opening {
        }

        /** An in-memory database that lives exactly as long as its ONE connection: the opener keeps that connection
         *  ({@link #openHeld}, {@code connector}'s private instance) for as long as the database's tables must
         *  persist. */
        record Held(DatabaseConnector connector) implements Opening {
        }
    }

    /** The opening for {@code def}: its database's connector's, from its specification, with its authentication
     *  checked first: one that carries a credential is refused by name, never ignored. */
    public static Opening openingFor(com.legend.executionplan.Connection def) {
        if (!def.authentication().credentialFree()) {
            throw new com.legend.error.NotImplementedException(def.authentication().getClass().getSimpleName()
                    + " authentication is not implemented (connection '" + def.qualifiedName() + "')");
        }
        return Connectors.of(def.databaseType()).opening(def);
    }

    /** Opens {@code url}, the URL {@code connector}'s opening built for a DECLARED database (a file, a server), as the
     *  connection declares it: the user's database, never modified -- its target declares no settings or the
     *  database's own ({@code DatabaseSettings.THE_DATABASES_OWN}), and one that declares settings to write is refused
     *  by name (the third re-audit's MUST-FIX 2, 2026-11-12: the C final audit's J1 wrote H2's on the URL, and H2
     *  applies them to the whole open database, every other client's null order with it). A failure of the open is a
     *  {@link com.legend.error.DataError}, as every opener's is since D70. */
    public static Session open(Opening.Url url, DatabaseConnector connector,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        return open(url, connector, settings, false, java.util.List.of());
    }

    /** {@link #open(Opening.Url, DatabaseConnector, ExecutionPlan.DatabaseSettings, boolean, List, List)} of a plan that
     *  names no catalog's table. */
    static Session open(Opening.Url url, DatabaseConnector connector,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings, boolean writes,
            java.util.List<com.legend.executionplan.PlannedSql> opening) {
        return open(url, connector, settings, writes, opening, java.util.List.of());
    }

    /** {@link #open(Opening.Url, DatabaseConnector, ExecutionPlan.DatabaseSettings)} for a session that reads, or one
     *  that {@code writes} (which alone may make a kept file that is not there): where the connector keeps its
     *  files ({@link DatabaseConnector#keepsFiles}), a connection of this session's own to the file, which the pool
     *  keeps open ({@link ConnectionPool#join}); where the connector's connections are pooled ({@link DatabaseConnector#pooled}: the serving path's step
     *  6, pooling), a connection from the server database's pool ({@link ConnectionPool#borrow}), set up by {@code opening},
     *  its target's session statements, as it was opened, and given back when the session closes; else a connection
     *  opened for this session alone, on which the target's session statements run as before. {@code catalogs}: those its
     *  statements name tables of, told to the file as it is opened; no other database is told of any. */
    static Session open(Opening.Url url, DatabaseConnector connector,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings, boolean writes,
            java.util.List<com.legend.executionplan.PlannedSql> opening, java.util.List<DatabaseConnector.Catalog> catalogs) {
        com.legend.base.RunScope.opening("a session opened");
        asDeclared(connector, settings);
        if (!catalogs.isEmpty() && !connector.keepsFiles()) {
            throw new IllegalStateException("a " + connector.type() + " database is told of no catalog, and its plan names "
                    + catalogs + ": a planner defect");
        }
        if (connector.keepsFiles()) {
            Session session = ConnectionPool.inUse().<DatabaseConnector.OpenFile, Session, RuntimeException>join(
                    KEPT_FILES, new ConnectionPool.Key(java.util.List.of(url.url())),
                    () -> connector.keepFile(url.url(), writes), file -> {
                        catalogs.forEach(file::attach);
                        return file.connect(writes);
                    },
                    com.legend.base.RunScope.waitControl());
            session.state().settingsHeld(settings);
            return session;
        }
        try {
            if (connector.pooled()) {
                Session session = pooled(url.url(), connector, SERVER_CONNECTIONS, opening);
                session.state().settingsHeld(settings);
                return session;
            }
            return openedAt(connection(url, connector, connector.serverAccess()), settings);
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }

    /** A connection to {@code url}, or a refusal that says its database's driver is missing: not every one is part of the
     *  program. */
    private static Connection connection(Opening.Url url, DatabaseConnector connector, java.util.Properties access)
            throws SQLException {
        try {
            DriverManager.getDriver(url.url());
        } catch (SQLException e) {
            throw new SQLException("the class path has no JDBC driver for " + connector.type() + ": add its jar",
                    e.getSQLState(), e);
        }
        return DriverManager.getConnection(url.url(), access);
    }

    /** A session on a connection to the server {@code url} reaches, signed in with {@code credentials} (the connector's
     *  {@link DatabaseConnector#signsIn}), for this session alone: never pooled, so nothing signed in outlives it. */
    static Session signedIn(Opening.Url url, DatabaseConnector connector, java.util.Properties credentials,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        com.legend.base.RunScope.opening("a session opened");
        asDeclared(connector, settings);
        java.util.Properties access = connector.serverAccess();
        access.putAll(credentials);
        try {
            return openedAt(connection(url, connector, access), settings);
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }

    /** A session on a connection to the server {@code url} reaches, opened with {@code access} (the connector's
     *  {@link DatabaseConnector#tokenAccess} of {@code token}), for this session alone: never pooled, so nothing signed in
     *  outlives it. A failure says the token nowhere; one that is the server's refusal of it is said after {@code opens}. */
    static Session withToken(Opening.Url url, DatabaseConnector connector, java.util.Properties access,
            com.legend.caller.DatabaseToken token, String opens,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        com.legend.base.RunScope.opening("a session opened");
        asDeclared(connector, settings);
        java.util.Properties with = connector.serverAccess();
        with.putAll(access);
        Connection made;
        try {
            made = connection(url, connector, with);
        } catch (SQLException e) {
            // without the driver's own error, which may say what it was given
            String why = String.valueOf(token.hiddenIn(e.getMessage()));
            if (connector.refusesWhoAsks(e.getErrorCode())) {
                throw new com.legend.error.NotSignedIn(opens + connector.type() + " does not take the token: " + why, true);
            }
            throw RaisedErrors.connectionError(new SQLException(why, e.getSQLState(), e.getErrorCode()));
        }
        try {
            return openedAt(made, settings);
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }

    /** A session on a connection to the server {@code url} reaches, opened with {@code access} (the connector's
     *  {@link DatabaseConnector#callerAccess}) as {@code caller}, with their ticket, for this session alone. */
    static Session asCaller(Opening.Url url, DatabaseConnector connector, java.util.Properties access,
            com.legend.caller.Caller caller,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        com.legend.base.RunScope.opening("a session opened");
        asDeclared(connector, settings);
        access.setProperty("user", caller.user());
        try {
            Connection made = caller.with(() -> connection(url, connector, access));
            try {
                // the bound on the sign-in's reads ends with it: the run bounds its own
                made.setNetworkTimeout(Runnable::run, 0);
            } catch (SQLException e) {
                closeAfterFailure(made);
                throw e;
            }
            return openedAt(made, settings);
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        } catch (java.util.concurrent.CompletionException e) {
            if (e.getCause() instanceof SQLException refused) {
                throw RaisedErrors.connectionError(refused);
            }
            throw e;
        }
    }

    /** Refuses {@code settings} a target would write on a database its connection declares. */
    private static void asDeclared(DatabaseConnector connector,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        if (settings != null && !settings.theDatabasesOwn()) {
            throw new IllegalStateException("a " + connector.type() + " database a connection declares is opened as"
                    + " declared and never modified, and the plan's target declares settings to write on it "
                    + settings.required() + ": a planner defect");
        }
    }

    /** Every kept database file let go now, so it is free before it would be idle: a load that has ended, a test that
     *  deletes its file. One a request is on stays open until that request ends. */
    public static void releaseKeptFiles() {
        ConnectionPool.inUse().closeIdle(KEPT_FILES);
    }

    /** Database files this process keeps open: one a path, closed when idle. */
    static final ConnectionPool.Kind<DatabaseConnector.OpenFile> KEPT_FILES = new ConnectionPool.Kind<>(
            "database file", ConnectionPool.Shape.DATABASE, file -> true, DatabaseConnector.OpenFile::close);

    /** A session on a connection from the pool of the server database {@code url} reaches ({@link ConnectionPool#borrow}),
     *  among those opened as {@code connector}'s identity ({@link DatabaseConnector#identity}) with {@code opening}:
     *  one the pool opens is set up by them as it is opened, outside any transaction, so they hold for its life and
     *  are not sent on it again ({@link SessionState#openedWith}). */
    static Session pooled(String url, DatabaseConnector connector, ConnectionPool.Kind<Connection> pooling,
            java.util.List<com.legend.executionplan.PlannedSql> opening) throws SQLException {
        java.util.List<String> texts = opening.stream().map(com.legend.executionplan.PlannedSql::text).toList();
        java.util.List<String> rest = new java.util.ArrayList<>();
        rest.add(connector.identity());
        rest.addAll(texts);
        ConnectionPool.Lent<Connection> borrowed = ConnectionPool.inUse().<Connection, SQLException>borrow(pooling,
                ConnectionPool.Key.of(url, rest), () -> openedForPool(url, connector, opening),
                com.legend.base.RunScope.waitControl());
        int own;
        try {
            own = readsBoundedByTheRun(borrowed.held());
        } catch (SQLException e) {
            borrowed.giveBack(false);
            throw e;
        }
        Session session = new OnPooled(borrowed, own);
        session.state().connectionOpenedWith(texts);
        return session;
    }

    /** A server database's JDBC connections, as a pool keeps them: alive where the driver answers
     *  so within a second ({@link Connection#isValid}; a failure answers no), closed by the driver: the kind of a
     *  connector that pools its connections ({@link DatabaseConnector#pooled}). */
    static final ConnectionPool.Kind<Connection> SERVER_CONNECTIONS = new ConnectionPool.Kind<>(
            "connection of the database this request reads", ConnectionPool.Shape.CONNECTIONS, Sessions::alive,
            Connection::close);

    /** Whether {@code c} answers that it is alive within a second; a failure answers no. */
    private static boolean alive(Connection c) {
        try {
            return c.isValid(1);
        } catch (SQLException e) {
            return false;
        }
    }

    /** A connection to {@code url} opened with {@code connector}'s properties ({@link DatabaseConnector#serverAccess})
     *  and set up by {@code opening} as it is opened ({@link JdbcStatements#setUp}), or closed where that failed. */
    private static Connection openedForPool(String url, DatabaseConnector connector,
            java.util.List<com.legend.executionplan.PlannedSql> opening) throws SQLException {
        Connection made = DriverManager.getConnection(url, connector.serverAccess());
        boolean setUp = false;
        try {
            int own = readsBoundedByTheRun(made);
            JdbcStatements.setUp(made, opening);
            made.setNetworkTimeout(Runnable::run, own);
            setUp = true;
            return made;
        } finally {
            if (!setUp) {
                closeAfterFailure(made);
            }
        }
    }

    /** {@code made}, whose setup failed, closed; the setup's failure is the one thrown, a close's dropped. */
    private static void closeAfterFailure(Connection made) {
        try {
            made.close();
        } catch (SQLException e) {
            // the setup's failure is thrown on; a connection that will not close is the driver's to drop
        }
    }

    /** A session on a server database's pooled connection (the serving path's step 6, pooling; {@link ConnectionPool#borrow}):
     *  its state its own, as a fresh session's, and the connection given back when the session closes: its open
     *  transaction rolled back ({@link JdbcStatements#endTransaction}), and nothing else sent, since a request leaves
     *  nothing on it but its transaction; closed instead where that failed, or where a program sent SQL of its own on
     *  it ({@link SessionState#sentProgramsOwnSql}). */
    private static final class OnPooled extends Session {
        private final ConnectionPool.Lent<Connection> borrowed;
        /** The driver's own bound on the connection's reads, put back as it is given back. */
        private final int ownReads;
        private final Jdbc session;

        OnPooled(ConnectionPool.Lent<Connection> borrowed, int ownReads) {
            this.borrowed = borrowed;
            this.ownReads = ownReads;
            this.session = new Jdbc(borrowed.held(), false, null);
        }

        @Override
        Connection connection() {
            return session.connection();
        }

        @Override
        @com.legend.base.Nullable FileFolder fileFolder() {
            return null;
        }

        @Override
        public SessionState state() {
            return session.state();
        }

        /** The connection's transaction ended, then the connection given back to be kept; given back to be closed
         *  where that failed (a connection gone dead, a database restarted) or a program's own SQL ran on it. */
        @Override
        public void close() {
            boolean ended = false;
            try {
                JdbcStatements.endTransaction(borrowed.held());
                borrowed.held().setNetworkTimeout(Runnable::run, ownReads);
                ended = true;
            } catch (SQLException e) {
                // not as it was lent: never lent again (dropped, as a close's failure is: the product writes no log of
                // its own, and the next request opens another)
            } finally {
                borrowed.giveBack(ended && !state().sentProgramsOwnSql());
            }
        }
    }

    /** {@code connection}, opened by this platform with {@code settings} written where the database is opened (the
     *  plan's target's; null for none): owned, its state holding them, so the session is not read back for them
     *  ({@code JdbcStatements.check}; the C checkpoint's SHOULD-FIX 3, 2026-11-12). */
    private static Session opened(Connection connection, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        Session session = owned(connection);
        session.state().settingsHeld(settings);
        return session;
    }

    /** {@link #opened}, for a connection to a database a URL reaches: its reads bounded by its run. */
    private static Session openedAt(Connection connection, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) throws SQLException {
        try {
            readsBoundedByTheRun(connection);
        } catch (SQLException e) {
            closeAfterFailure(connection);
            throw e;
        }
        return opened(connection, settings);
    }

    /** Opens a session on {@code named}'s in-memory database {@code name}, which outlives it, with {@code settings}. */
    public static Session openNamed(Opening.Named named, String name, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        com.legend.base.RunScope.opening("a session opened");
        try {
            return opened(named.memory().openNamed(name, settings), settings);
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }

    /** Opens a session on {@code named}'s in-memory database {@code name}, which lives only while a connection to
     *  it is open: its opener keeps one, and when that one closes with no other open, the database is gone. */
    public static Session openKept(Opening.Named named, String name, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        com.legend.base.RunScope.opening("a session opened");
        try {
            return opened(named.memory().openKept(name, settings), settings);
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }

    /** Opens another session on the kept database {@code name} ({@link #openKept}), which must still be open: one
     *  whose keeper closed is gone, and connecting fails by name rather than making an empty database of that name. */
    public static Session joinKept(Opening.Named named, String name, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        com.legend.base.RunScope.opening("a session opened");
        try {
            return opened(named.memory().joinKept(name, settings), settings);
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }

    /** Opens the in-memory database a {@link Opening.Held} opening names: it lives as long as this session. */
    public static Session openHeld(Opening.Held held, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        com.legend.base.RunScope.opening("a session opened");
        return privateSession(held.connector(), settings);
    }

    /** A PRIVATE in-memory database of {@code type}, gone when this session closes (the system database, the
     *  platform's engine), made with {@code settings} (the plan's target's; null for none); a type with none is refused
     *  by name. */
    public static Session openPrivate(DatabaseType type, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        com.legend.base.RunScope.opening("a session opened");
        return privateSession(Connectors.of(type), settings);
    }

    /** {@code connector}'s private in-memory instance ({@link DatabaseConnector#privateSession}), its state holding
     *  {@code settings}: owned, gone when the session closes. */
    private static Session privateSession(DatabaseConnector connector,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        try {
            Session session = connector.privateSession(settings);
            session.state().settingsHeld(settings);
            return session;
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }
}
