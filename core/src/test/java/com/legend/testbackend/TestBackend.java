// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testbackend;

import com.legend.database.Databases;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.dialect.SqlDialect;
import com.legend.testbackend.StorelessRuntime;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * One database as the tests run on it (the dialect program's Phase 6, docs/DIALECT_LEAK_CENSUS_AND_PLAN_2026_10_12.md):
 * a session of its own, the storeless runtime a model declares for that session, and, for a server, the system
 * connection the platform's system database lives on. The tests' counterpart of a connector: each database's harness
 * knowledge in a class of its own ({@code DuckDbBackend}, {@code PostgresBackend} ...), {@link TestBackends} the one
 * place a test finds it. A test names no database: it takes {@link TestBackends#platform()}, the backend a lane names,
 * or every one ({@link TestBackends#all()}).
 */
public interface TestBackend {

    /** The database type its sessions are on. */
    DatabaseType type();

    /** The plan's name for this backend's database type (the same constant): what a plan's target and the run's system
     *  connections are keyed by (slice 5, 2026-11-09). */
    default com.legend.executionplan.DatabaseType planType() {
        return com.legend.executionplan.DatabaseType.valueOf(type().name());
    }

    /** Whether it holds a NaN it computes itself (Infinity - Infinity); empty: no test holds it to either. */
    default java.util.Optional<Boolean> holdsNaN() {
        return java.util.Optional.empty();
    }

    /** Its name as a lane spells it ({@code LEGENDLITE_PCT_BACKEND}): lower case. */
    String name();

    /** A session on it, for one test, THE PRODUCT'S ({@code ConnectionData.PRODUCT}'s database: the audit's J22, 2026-11-17,
     *  the orchestrator's ruling -- an edge run opens {@link #open(com.legend.model.ConnectionData)}, and exec's read-back
     *  refuses by name an edge plan run on a product session): in-process, a private in-memory instance; a server, a new
     *  session on the test server's database; a cloud, the suite's one session (closing it is a no-op). */
    Connection open() throws SQLException;

    /** A session on the database {@code style}'s plans run on (H2's settings are its connection's data, the list its H2
     *  dialect was made with: the audit's J22, L6). A backend whose database is the same under every style opens its one. */
    default Connection open(com.legend.model.ConnectionData style) throws SQLException {
        return open();
    }

    /** Whether {@link #open()} gives a JDBC session: true but on a database that speaks no JDBC, whose plan runs on
     *  the session its connector opens (MongoDB, D12; asked by //core:product_raise_probe, 2026-11-15). */
    default boolean opensJdbc() {
        return true;
    }

    /** {@link #open()} as a session its holder owns: closing it closes the connection (D68, 2026-10-30: the test
     *  runners hold sessions, not connections; the tests' contract, T, 2026-12-15: every test does, and sends its own
     *  statements on it by {@link Fixture}); a connection the driver refuses is a {@code DataError} (a backend
     *  that opens no JDBC session refuses by its own name, as before). A backend that holds one session for the suite
     *  ({@link #held}) gives a view of it. */
    default com.legend.exec.Sessions.Session openSession() {
        try {
            return sessionOver(open());
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** {@code opened}, a connection this backend just gave, as the session a test holds: the suite's one held
     *  session ({@link #held}: a cloud's, which every open answers) is the one platform session over it, viewed, so
     *  its state is the suite's and closing the view closes nothing (CloudBackend's one view, 2026-11-05: a new
     *  session per test sent the session statements again, a round trip a test); any other is owned by its holder.
     *  Every form of open goes through here (2026-12-15, PR #314: until then only {@link #openSession()} did, and a
     *  styled or workspace open on a cloud made a new session per call). */
    private com.legend.exec.Sessions.Session sessionOver(Connection opened) throws SQLException {
        Connection held = held();
        if (held != null && held == opened) {
            return TestSessions.opened(com.legend.exec.Sessions.view(TestSessions.over(held)), type());
        }
        return TestSessions.opened(TestSessions.owning(opened), type());
    }

    /** {@link #openSession()}, its database reading a load's file from {@code folder}
     *  ({@code Sessions.FileFolder}): the session carries it, as a backend that fences its database registers it. */
    default com.legend.exec.Sessions.Session openSession(com.legend.exec.Sessions.FileFolder folder) {
        try {
            Connection opened = open();
            TestSessions.readsFilesFrom(opened, folder);
            return sessionOver(opened);
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** {@link #open(com.legend.model.ConnectionData)} as a session its holder owns ({@link #openSession()}). */
    default com.legend.exec.Sessions.Session openSession(com.legend.model.ConnectionData style) {
        try {
            return sessionOver(open(style));
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** {@link #openSystem()} as a session its holder owns, a cloud's too: one of its own beside the suite's. */
    default com.legend.exec.Sessions.Session openOwnSession() {
        try {
            return sessionOver(openSystem());
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** {@link #openWorkspace()} as a session its holder owns ({@link #openSession()}). */
    default com.legend.exec.Sessions.Session openWorkspaceSession() {
        try {
            return sessionOver(openWorkspace());
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** {@link #openWorkspace(com.legend.model.ConnectionData)} as a session its holder owns
     *  ({@link #openSession()}). */
    default com.legend.exec.Sessions.Session openWorkspaceSession(com.legend.model.ConnectionData style) {
        try {
            return sessionOver(openWorkspace(style));
        } catch (SQLException e) {
            throw new com.legend.error.DataError(String.valueOf(e.getMessage()), e);
        }
    }

    /** Whether it runs in-process (the platform opens its own private instances of it), or is a server. */
    boolean inProcess();

    /** What the tests' helpers do on a session of this backend that has NO JDBC connection beneath it (a database the
     *  product reads through a library of its own: DuckDB's, the serving path's phase 6, 2026-12-15), or null for a
     *  backend whose every session is JDBC's ({@link TestSessions} then works on the driver's connection). */
    default @com.legend.base.Nullable OwnSessions ownSessions() {
        return null;
    }

    /** {@link TestSessions}' acts on a session with no JDBC connection beneath it: its backend's to do. */
    interface OwnSessions {
        /** Whether {@code session} is one of these (a backend may open JDBC sessions too). */
        boolean isOne(com.legend.exec.Sessions.Session session);

        /** A session of its own over {@code session}'s database connection that appends each statement the product
         *  sends on it to {@code into}; closing it closes the connection where {@code owning}. */
        com.legend.exec.Sessions.Session recording(com.legend.exec.Sessions.Session session,
                java.util.List<String> into, boolean owning);

        /** A session of its own over {@code session}'s database connection that counts into {@code fetched} every
         *  row the product is handed on it; closing it closes nothing. */
        com.legend.exec.Sessions.Session countingRows(com.legend.exec.Sessions.Session session,
                java.util.concurrent.atomic.AtomicInteger fetched);

        void begin(com.legend.exec.Sessions.Session session);

        void rollback(com.legend.exec.Sessions.Session session);

        void commit(com.legend.exec.Sessions.Session session);

        boolean transactionOpen(com.legend.exec.Sessions.Session session);

        /** The statement a fixture sends to read {@code sql}'s answer as text, given the type the database reports
         *  for each of its columns: {@code sql} itself, or, where a column is a list or a struct (which a text slot
         *  does not read on a session of the database's own library), one that has the database write each column's
         *  text itself. */
        String asTexts(String sql, java.util.List<String> reported);

        /** The rows {@code sql} answers on the connection beneath {@code session}, every cell the text the database
         *  writes it as (a null a null): a referee's read, sent as a referee sends on a driver's connection and no
         *  step of a run (a referee answers while the body's run is open, and a run starts no run). A statement the
         *  database refuses is a {@code DataError}. */
        java.util.List<java.util.List<String>> refereeTexts(com.legend.exec.Sessions.Session session, String sql);
    }

    /** The statements a test runs on a fresh session of this backend so the suite's answers are deterministic
     *  (the platform's: its clock in UTC); none for a backend whose session takes the launcher's one zone (track T,
     *  T-d, 2026-10-29: the decision is the backend's, never a test's). */
    default java.util.List<String> sessionSetUp() {
        return java.util.List.of();
    }

    /** The statements a test runs after loading a table ({@code storedTable}, as its dialect stores the name) and
     *  before querying it: none where the database plans as well from a table just loaded; Postgres's gathers its
     *  planner statistics, which its auto-analyze otherwise gathers on its own clock (heavy failures D1, 2026-12-10,
     *  docs/records/heavy-failures-2026-12-10/D1-root-cause.md: the decision is the backend's, never a test's). */
    default java.util.List<String> afterLoad(String storedTable) {
        return java.util.List.of();
    }

    /** A statement answering the year of this backend's own clock, as text (a test of {@code now()} reads it either
     *  side of its query); ANSI's {@code EXTRACT}, which SQLite has not (T-d2, 2026-10-29). */
    default String yearOfNowSql() {
        return "SELECT CAST(EXTRACT(YEAR FROM CURRENT_TIMESTAMP) AS VARCHAR)";
    }

    /** A NEW session on this server, owned (closing it closes it): a server lane's session per plan where it holds
     *  none ({@code PctBackend}). An in-process backend has none: the platform opens its own private instance. (The
     *  platform's system database on a server, which it opened until B4, 2026-11-11, is the in-process catalog.) */
    Connection openSystem() throws SQLException;

    /** The suite's one held session ({@link #open}'s: closing it is a no-op, the JVM's exit closes it), where a login is
     *  dear (a cloud), or null where a new session per use costs nothing worth holding (the servers in this process's
     *  reach; an in-process backend opens its own). The PCT harness runs channel A's plans on it where they make no
     *  table of the session's own, as the merge-base's route ran every case on it. 2026-10-21: a login per plan cost
     *  every test on the Snowflake lane a second or more, its suites two to three times the merge-base's. 2026-10-22:
     *  the held SYSTEM session that replaced it was BigQuery's with {@code EnableSession}, which doubles each query's
     *  latency (216 ms against 421 ms for {@code SELECT 1}): BigQuery's channel A was 1.8 to 2.4 times the
     *  merge-base's, all of it inside BigQuery (measured on the lane at 78bd5da3). */
    default @com.legend.base.Nullable Connection held() throws SQLException {
        return null;
    }

    /** The specification and authentication a connection declares for the session {@link #open} opens (a
     *  {@code RelationalDatabaseConnection}'s body after its {@code type}): an in-process database's in-memory
     *  specification, a server's coordinates, a cloud's coordinates with its credential by reference. */
    String specificationAndAuth();

    /** A connection's body for the session {@link #open} opens, as a {@code RelationalDatabaseConnection} declares it:
     *  its type, specification and authentication, each ending in {@code ;}. */
    default String connectionBody() {
        return "type: " + type() + ";\n  " + specificationAndAuth() + ";";
    }

    /** {@code model} with the storeless runtime on this backend declared beside it: the session {@link #open} opens. */
    default String withStorelessRuntime(String model) {
        return StorelessRuntime.declaring(model, type(), specificationAndAuth());
    }

    /** The dialect its queries are written in. */
    default SqlDialect dialect() {
        return Databases.dialect(type());
    }

    /** A corpus WORKSPACE on it (the relational corpus's package session): a session whose tables are its own, beside
     *  other workspaces, and gone when it closes. Refused by name where none is built. */
    default Connection openWorkspace() throws SQLException {
        throw new com.legend.error.NotImplementedException("no corpus workspace on the test backend '" + name() + "'");
    }

    /** {@link #openWorkspace()} on the database {@code style}'s plans run on (H2's settings are the style's: the audit's
     *  J22, 2026-11-17). A backend whose database is the same under every style opens its one. */
    default Connection openWorkspace(com.legend.model.ConnectionData style) throws SQLException {
        return openWorkspace();
    }

    /** The session statements that fence this backend's database to reading files from {@code folder} alone, as a
     *  server that names its import folder fences it (the warehouse's lockdown; A2b's DataLoadsTest); null where this
     *  database has no such fence. */
    default java.util.@com.legend.base.Nullable List<String> fenceTo(java.nio.file.Path folder) {
        return null;
    }

    /** A second reader of {@code session}'s data, a connection of its own (the referee reads our side's rows while
     *  {@code session} may hold an open result). Refused, as an {@link SQLException} the referee declines by, where
     *  this backend has none. */
    default Connection readerOn(Connection session) throws SQLException {
        throw new SQLException("no second reader of a session on the test backend '" + name() + "'");
    }
}
