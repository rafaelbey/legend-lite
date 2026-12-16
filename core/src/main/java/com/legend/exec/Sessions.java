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
            } else if (s instanceof Returning r) {
                s = r.joined;
            } else if (s instanceof OnKeptFile k) {
                s = k.session;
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
        return locked(owner, null);
    }

    /** {@code session}'s kept in-memory database never lent again, where it is one the keeper lent ({@link #lent}): a
     *  load run on it failed part-way, so it may not hold what its key names ({@link Keeper.Loan#spoil}). Any other
     *  session is left as it is (the caller's own, or one opened for this use alone). */
    static void spoil(Session session) {
        if (session instanceof Locked l && l.loan != null) {
            l.loan.spoil();
        }
    }

    /** {@link #locked(Session)} on a kept in-memory database lent by the keeper ({@link Keeper.Databases#lend}): the
     *  loan given back when the view is closed, or where its turn is not taken (stopped, or busy). */
    static Session lent(Keeper.Loan<Session> loan) {
        boolean made = false;
        try {
            Session view = locked(loan.held(), loan);
            made = true;
            return view;
        } finally {
            if (!made) {
                loan.close();
            }
        }
    }

    private static Session locked(Session owner, Keeper.@com.legend.base.Nullable Loan<?> loan) {
        Session root = owner;
        while (root instanceof View v) {
            root = v.owner;
        }
        return new Locked(owner, root.requests, loan);
    }

    /** {@link #locked}'s view: the turn held from its making to its first close, and the keeper's loan, where there is
     *  one, given back after it. */
    private static final class Locked extends Session {
        private final Session owner;
        private final Wait.Turn turn;
        private final Keeper.@com.legend.base.Nullable Loan<?> loan;
        private final java.util.concurrent.atomic.AtomicBoolean held = new java.util.concurrent.atomic.AtomicBoolean(true);

        Locked(Session owner, Wait.Turn turn, Keeper.@com.legend.base.Nullable Loan<?> loan) {
            com.legend.base.RunControl control = com.legend.base.RunScope.waitControl();
            turn.take(control, control == null ? null : control.busy());
            this.owner = owner;
            this.turn = turn;
            this.loan = loan;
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
            // a view: the owner closes; the request's turn goes, then its loan
            if (held.compareAndSet(true, false)) {
                try {
                    turn.give();
                } finally {
                    if (loan != null) {
                        loan.close();
                    }
                }
            }
        }
    }

    /** {@code joined}, a session of its own on a kept database ({@link #joinKept}), closing which also gives back the
     *  keeper's {@code loan} of the database. */
    static Session returning(Session joined, Keeper.Loan<?> loan) {
        return new Returning(joined, loan);
    }

    /** {@link #returning}'s session: {@code joined}'s connection and state; its close closes it, then gives the loan
     *  back. */
    private static final class Returning extends Session {
        private final Session joined;
        private final Keeper.Loan<?> loan;

        Returning(Session joined, Keeper.Loan<?> loan) {
            this.joined = joined;
            this.loan = loan;
        }

        @Override
        Connection connection() {
            return joined.connection();
        }

        @Override
        Object identity() {
            return joined.identity();
        }

        @Override
        @com.legend.base.Nullable FileFolder fileFolder() {
            return joined.fileFolder();
        }

        @Override
        public SessionState state() {
            return joined.state();
        }

        @Override
        Statements statementsOf() {
            return joined.statementsOf();
        }

        @Override
        Statements statementsWith(SessionState state) {
            return joined.statementsWith(state);
        }

        @Override
        public void close() {
            try {
                joined.close();
            } finally {
                loan.close();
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
        while (s instanceof View || s instanceof Locked) {
            s = s instanceof View v ? v.owner : ((Locked) s).owner;
        }
        if (s instanceof OnKeptFile k) {
            s = k.session;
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
     *  checked first: one that carries a credential is refused by name, never ignored (no session the platform opens
     *  reads one yet). */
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

    /** {@link #open(Opening.Url, DatabaseConnector, ExecutionPlan.DatabaseSettings)} for a session that reads, or one
     *  that {@code writes}: where the connector keeps its files ({@link DatabaseConnector#keepsFiles}, the serving
     *  path's D27), a session on the file held open across sessions ({@link Keeper}), read-only where it only
     *  reads; where the connector's connections are pooled ({@link DatabaseConnector#pooled}: the serving path's step
     *  6, pooling), a connection from the server database's pool ({@link Keeper#borrow}), set up by {@code opening},
     *  its target's session statements, as it was opened, and given back when the session closes; else a connection
     *  opened for this session alone, on which the target's session statements run as before. */
    static Session open(Opening.Url url, DatabaseConnector connector,
            com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings, boolean writes,
            java.util.List<com.legend.executionplan.PlannedSql> opening) {
        com.legend.base.RunScope.opening("a session opened");
        if (settings != null && !settings.theDatabasesOwn()) {
            throw new IllegalStateException("a " + connector.type() + " database a connection declares is opened as"
                    + " declared and never modified, and the plan's target declares settings to write on it "
                    + settings.required() + ": a planner defect");
        }
        if (connector.keepsFiles()) {
            Session session = new OnKeptFile(Keeper.lease(url.url(), connector, writes));
            session.state().settingsHeld(settings);
            return session;
        }
        try {
            if (connector.pooled()) {
                Session session = pooled(url.url(), connector, opening);
                session.state().settingsHeld(settings);
                return session;
            }
            return opened(DriverManager.getConnection(url.url(), connector.serverAccess()), settings);
        } catch (SQLException e) {
            throw RaisedErrors.connectionError(e);
        }
    }

    /** Closes the holder of every kept database file ({@link Keeper}) no session uses, now, so the files are free
     *  before they would be idle: a test that deletes its file. A file still in use stays held until it is idle. */
    public static void releaseKeptFiles() {
        Keeper.releaseIdle();
    }

    /** A session on a kept database file (D27, {@link Keeper}): a session of its own beside the file's holder (its
     *  connector's, {@link Keeper.Holder}), closed with this one, and its place on the file returned. */
    private static final class OnKeptFile extends Session {
        private final Keeper.Lease lease;
        private final Session session;

        OnKeptFile(Keeper.Lease lease) {
            this.lease = lease;
            this.session = lease.session();
        }

        @Override
        Connection connection() {
            return session.connection();
        }

        @Override
        Statements statementsWith(SessionState state) {
            return session.statementsWith(state);
        }

        @Override
        @com.legend.base.Nullable FileFolder fileFolder() {
            return null;
        }

        @Override
        public SessionState state() {
            return session.state();
        }

        @Override
        public void close() {
            lease.close();
        }
    }

    /** A session on a connection from the pool of the server database {@code url} reaches ({@link Keeper#borrow}),
     *  among those opened as {@code connector}'s identity ({@link DatabaseConnector#identity}) with {@code opening}:
     *  one the pool opens is set up by them as it is opened, outside any transaction, so they hold for its life and
     *  are not sent on it again ({@link SessionState#openedWith}). */
    static Session pooled(String url, DatabaseConnector connector,
            java.util.List<com.legend.executionplan.PlannedSql> opening) throws SQLException {
        java.util.List<String> texts = opening.stream().map(com.legend.executionplan.PlannedSql::text).toList();
        Session session = new OnPooled(Keeper.borrow(url, connector.identity(), texts,
                () -> openedForPool(url, connector, opening)));
        session.state().connectionOpenedWith(texts);
        return session;
    }

    /** A connection to {@code url} opened with {@code connector}'s properties ({@link DatabaseConnector#serverAccess})
     *  and set up by {@code opening} as it is opened ({@link JdbcStatements#setUp}), or closed where that failed. */
    private static Connection openedForPool(String url, DatabaseConnector connector,
            java.util.List<com.legend.executionplan.PlannedSql> opening) throws SQLException {
        Connection made = DriverManager.getConnection(url, connector.serverAccess());
        boolean setUp = false;
        try {
            JdbcStatements.setUp(made, opening);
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

    /** A session on a server database's pooled connection (the serving path's step 6, pooling; {@link Keeper#borrow}):
     *  its state its own, as a fresh session's, and the connection given back when the session closes: its open
     *  transaction rolled back ({@link JdbcStatements#endTransaction}), and nothing else sent, since a request leaves
     *  nothing on it but its transaction; closed instead where that failed, or where a program sent SQL of its own on
     *  it ({@link SessionState#sentProgramsOwnSql}). */
    private static final class OnPooled extends Session {
        private final Keeper.Borrowed borrowed;
        private final Jdbc session;

        OnPooled(Keeper.Borrowed borrowed) {
            this.borrowed = borrowed;
            this.session = new Jdbc(borrowed.connection(), false, null);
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
                JdbcStatements.endTransaction(borrowed.connection());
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
