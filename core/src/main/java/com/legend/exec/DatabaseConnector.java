// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.DatabaseType;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * One database's sessions (the dialect program's Phase 5, docs/DIALECT_LEAK_CENSUS_AND_PLAN_2026_10_12.md): the product
 * name its JDBC driver reports, how a connection declared on it is opened, whether it has a private in-process
 * instance, and what its sessions hold that the platform reads back. The execution side's counterpart of a dialect:
 * each database's knowledge in a class of its own ({@code DuckDbConnector}, {@code H2Connector} ...), and
 * {@link Connectors} the one place a declared type finds its connector. {@link Sessions} decides nothing by a database
 * of its own; it asks the connector.
 */
public interface DatabaseConnector {

    /** The database type this connector opens sessions on. */
    DatabaseType type();

    /** The product name its JDBC driver reports ({@code DatabaseMetaData.getDatabaseProductName}): what a session
     *  handed to execution is checked against. */
    String jdbcProduct();

    /** How {@code def}, a connection declared on this database, is opened; a specification this database is not opened
     *  from is refused by name ({@link #refused}). Its authentication is checked before
     *  ({@link Sessions#openingFor}). */
    Sessions.Opening opening(com.legend.executionplan.Connection def);

    /** Whether it has a private in-process instance ({@link #openPrivate}): the engines the process's catalog is made
     *  on (B4, 2026-11-11: a server has none, and its statements reading the system store run on the platform's own
     *  engine's catalog). Each connector answers: a default would make a catalog on a server. */
    boolean inProcess();

    /** A PRIVATE in-memory instance, gone when the connection closes (the system database, the platform's engine),
     *  made with {@code settings}, the ones the plan's target says its database must have (null for none: the C
     *  checkpoint's SHOULD-FIX 3, 2026-11-12); refused by name for a database with none ({@link #inProcess} false). */
    default Connection openPrivate(com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) throws SQLException {
        throw new com.legend.error.NotImplementedException("no in-memory instance of database type '" + type() + "'");
    }

    /** {@link #openPrivate}'s instance as a session, owned: closing it closes the instance. A database read through a
     *  library of its own gives its own session (DuckDB's, through its C library: {@code DuckDbConnector}). */
    default Sessions.Session privateSession(com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) throws SQLException {
        return Sessions.owned(openPrivate(settings));
    }

    /** {@code settings} refused by name for a database whose instance takes none where it is opened: only a target
     *  that declares none opens it. */
    static void noSettings(com.legend.executionplan.DatabaseType type, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        if (settings != null) {
            throw new com.legend.error.NotImplementedException("a " + type + " database is opened with no settings, and"
                    + " the plan's target declares " + settings.required() + ": never opened without them");
        }
    }

    // (urlWith, a declared connection's URL with the target's settings written on it, went 2026-11-12 with the third
    // re-audit's MUST-FIX 2: a declared database is opened as its connection declares it and never modified,
    // Sessions.open(Opening.Url, ...); it was the C final audit's J1, which wrote H2's settings into the user's database)

    /** Whether a plan's target on this database declares the settings its database must have
     *  ({@code ExecutionPlan.Target.settings}): a session checked against a target that declares none where it must,
     *  or some where it takes none, is refused by name (the C final audit's J4, 2026-11-12). Default: none (H2's
     *  dialect alone declares them). */
    default boolean takesSettings() {
        return false;
    }

    // (raiseRecovery, the two statements that read back a raise a session holds: the PLAN's since C2, 2026-11-12 --
    // SqlDialect.raiseReadBack, carried by ExecutionPlan.Target.raiseReadBack and sent by the seam after a failure, the
    // charter's A3(c); a connector declares no statement)

    /** Whether this database ABORTS its whole transaction when a statement in it fails, refusing every statement after
     *  it until a rollback (DuckDB, Postgres), where another rolls back the failed statement alone (H2, SQLite): a run's
     *  turn on the catalog is rolled back at once after a failure where it aborts, so the run's next statement runs
     *  (docs/DATA_DELIVERY_DESIGN_2026_11_10.md §3 rule 3, A4). Each connector answers. */
    boolean abortsTransactionOnError();

    /** Whether this database's driver TAKES a transaction the platform opens across statements (autocommit off, then a
     *  commit or a rollback). ClickHouse's refuses one ("setAutoCommit(false) is not supported", measured 2026-11-07 on
     *  the timeseries line, PR #81): there a load's steps and a program's statements run unbracketed, each its own, and
     *  a load's no-leftovers rule is its drop first and its drop at release (docs/DATA_DELIVERY_DESIGN_2026_11_10.md §3
     *  rule 1, the orchestrator's check of 2026-11-10). Each connector answers. */
    boolean takesTransactions();

    /** Whether {@code refusal}, what the database said of a statement it refused, says that the statement, which has then
     *  changed nothing, lost only to another program changing the same table: on a database that has such a statement wait
     *  for no other, the runner waits, and sends it again ({@code JdbcStatements}). No, by default: the database has it
     *  wait. */
    default boolean lostItsTurn(String refusal) {
        return false;
    }

    /** Whether a statement this database has been sent may be told to stop (JDBC's {@code cancel}), as a run's stop
     *  tells it. No where a stopped statement leaves a transaction of its own open, which nothing then ends: the run
     *  then reads its stop once the statement has ended. Yes, by default. */
    default boolean stopsAStatement() {
        return true;
    }

    /** Whether its driver answers the rows of a statement that is a text of several, made after the changes the others
     *  make, only to JDBC's {@code execute}, after their counts: a read of typed rows is then sent so, and reads the first
     *  answer of rows. No, by default: its {@code executeQuery} answers them. */
    default boolean answersRowsAfterCounts() {
        return false;
    }

    /** The rows a read of typed rows asks this database's driver to hold at a time ({@code Statement.setFetchSize}),
     *  where asking is what makes the driver read an answer as a cursor, row by row, rather than whole into memory
     *  before its first row; 0 where it is not asked: its driver reads as a cursor already, asking changes nothing, or
     *  what asking does is not yet run (the serving path's step 4; each database's driver read and run,
     *  docs/records/serving-path-2026-12-11/HOMEWORK.md 19). Each connector answers. */
    int fetchRows();

    /** Whether this database's driver reads an answer by {@link #fetchRows} only inside a transaction (autocommit off):
     *  then the read of typed rows runs in a transaction of its own, committed after it and rolled back if it fails, or
     *  joins one the caller holds (PostgreSQL's driver: a fetch size in autocommit is not used, HOMEWORK.md 19; the
     *  serving path's D10, ruled 2026-12-13). Each connector answers. */
    boolean fetchesInTransaction();

    /** The facts of this database's JDBC driver that reading a row back needs and no plan column's slot can say
     *  (D72, 2026-10-30; until then four {@code SqlDialect} hooks the runtime read through the plan side -- a driver's
     *  fact is the connector's, the execution side's counterpart of a dialect): whether the driver re-fetches a
     *  timestamp and a date cell as {@code java.time} (the BC-faithful carriers the reader reads every timestamp and
     *  date as; measured 2026-10-17 on pgjdbc, DuckDB's and H2's drivers, the other drivers' JDBC 4.2 support of
     *  LocalDate first measured in their cloud lanes), whether it hands a decimal back with its trailing zeros
     *  dropped (padded back to the column's declared scale, never rounded), whether it opens the result of a
     *  statement that fails before its columns are known with none (its error on the first read: a result with no
     *  columns is then no claim to check), and whether the database's JSON writes a double that is not finite as a
     *  bare token ({@code NaN}, {@code Infinity}, {@code -Infinity}: read as that double, written back as read,
     *  {@link NonFiniteJson}), and whether the database types each CELL, not each column (SQLite: a column's
     *  declared type is an affinity, a product past 64 bits is a REAL, and its driver's metadata describes the first
     *  row alone; measured on sqlite-jdbc 3.53.1.0 by the audit of the serving path's phase 5, 2026-12-15: over such
     *  a column {@code getLong} answered 9223372036854775807 for a REAL of 3.7e19 and 0 for a text): no column is
     *  then read by a typed getter chosen from the metadata, every cell is its carrier, checked by its slot's rule
     *  ({@code JdbcDecode.Reader}); and, the one fact of sending a value rather than reading one, whether the driver binds
     *  a {@code java.time} date and date-time as a statement's parameter (JDBC 4.2's {@code setObject}; Snowflake's
     *  does not, measured 2026-11-07 in its cloud lane, docs/TS_DECISIONS_2026_11_07.md item 10: those are bound as
     *  {@code java.sql.Date} and {@code java.sql.Timestamp}). Whether it takes a transaction at all is
     *  {@link #takesTransactions}, the one answer (the correctness audit of PR #81, 2026-11-13: a sixth field here
     *  repeated it, read by nothing). Default: re-fetches, keeps the zeros, reports its columns, writes JSON alone,
     *  types each column, binds java.time. */
    default Decoding decoding() {
        return new Decoding(true, false, false, false, false, true);
    }

    /** The unit a result column holds a timestamp in, where the driver names the column's type {@code typeName}
     *  (upper case; empty where it is not asked, {@link #namesResultTypes}): the column's own unit as this database
     *  answers it (the serving path's D20, ruled 2026-12-15), which the batch's column is held in. A connector that names
     *  one says too that its driver reads that type exactly, from the first row, as a {@code java.time.LocalDateTime} or,
     *  where it re-reads none ({@link #decoding}), as a {@code Timestamp} ({@code JdbcDecode.Reader}). Null where this
     *  connector names none: the column's cells are then its carriers, which an answer in Arrow counts in nanoseconds, of
     *  the years 1678 to 2261 alone. */
    default com.legend.result.Batch.@com.legend.base.Nullable Unit timestampUnit(String typeName) {
        return null;
    }

    /** The months of which this database's driver gives some day for another: a cell of one is refused by name ({@code
     *  JdbcDecode.Reader}). None, by default. */
    default java.util.List<java.time.YearMonth> monthsMisread() {
        return java.util.List.of();
    }

    /** {@link #decoding}'s six facts, the reader's five in the order it reads them, then the binder's (the
     *  connector's own record since the D72 audit: the decoder's package-private class had held it, a
     *  type no caller outside exec could name). */
    record Decoding(boolean javaTime, boolean dropsDecimalZeros, boolean failedWithoutColumns,
            boolean nonFiniteJson, boolean typesEachCell, boolean bindsJavaTime) {
    }

    /** Whether the typed read may ask this database's driver a result column's type name
     *  ({@code ResultSetMetaData.getColumnTypeName}): what tells a signed 64-bit integer from another the driver
     *  reports as {@code BIGINT}, and what a timestamp's unit is named by ({@link #timestampUnit}). No where the
     *  driver answers a name by a statement of its own to the database, which is not the plan's (the execution
     *  tenet: exec sends only the plan's statements): the connector then says that every column its driver reports
     *  {@code BIGINT} holds a signed 64-bit integer, and names one unit for all its timestamps or none. Yes, by
     *  default. */
    default boolean namesResultTypes() {
        return true;
    }

    /** Whether a database FILE this connector's opening names ({@link Sessions.Opening.Url}) is kept open across
     *  requests ({@link #keepFile}) in the process's {@link ConnectionPool}, each request's session a connection of its
     *  own on it, and closed when idle. No, by default: such a URL is opened anew for each session and closed with
     *  it. */
    default boolean keepsFiles() {
        return false;
    }

    /** A catalog of tables that a session's statements read and change beside its own database, and who signs in to it: the
     *  plan's statement that says so, and the values it takes, in order. */
    record Catalog(com.legend.executionplan.Connection.Catalog at, com.legend.executionplan.Connection.SignIn way,
            java.util.List<String> values) {
        @Override
        public String toString() {
            return at.name();
        }
    }

    /** A database file open in this process. */
    interface OpenFile {
        /** Tells the open database of {@code catalog}, for every session on it: a file opened again is told again. A
         *  failure is a {@link com.legend.error.DataError}. */
        void attach(Catalog catalog);

        /** A session of its own on the file, which stays open for it even once this is closed: one that reads,
         *  whose database refuses it a change, or one that {@code writes}. */
        Sessions.Session connect(boolean writes);

        /** The file let go, once no session is on it. */
        void close();
    }

    /** The database file {@code path} opened to be kept ({@link #keepsFiles}): read-write, or read-only where this
     *  process may not write it. One that is not there is made for a session that {@code writes}, and refused for one
     *  that reads. A failure is a {@link com.legend.error.DataError}. */
    default OpenFile keepFile(String path, boolean writes) {
        throw new IllegalStateException(type() + " keeps no database file open across sessions (keepsFiles)");
    }

    /** How long a server may take to answer a connection's open before it fails, by {@link #serverAccess}. */
    static final java.time.Duration OPENS_WITHIN = java.time.Duration.ofSeconds(10);

    /** How a server that is gone is told from one still working on a query, which sends nothing either: a connection
     *  silent for this long is asked for a sign of life (a TCP keepalive), which the server's system answers. */
    static final java.time.Duration ASKED_AFTER = java.time.Duration.ofSeconds(10);

    /** How long one that did not answer is given before it is asked again. */
    static final java.time.Duration ASKED_EVERY = java.time.Duration.ofSeconds(5);

    /** How many go unanswered before the connection is lost, and a read on it fails. A network that is out for as long
     *  as they span, 25 seconds, and comes back loses no query: fewer would find a dead server sooner, and end healthy
     *  queries in a shorter outage. */
    static final int UNANSWERED = 6;

    /** The driver's properties a connection to a SERVER database this connector's opening names ({@link
     *  Sessions.Opening.Url}) is opened with, pooled or not (the serving path's step 6, pooling): the bounds of its
     *  open and its keepalive, which many drivers leave unbounded and off ({@code DriverTimeoutsTest} holds each to
     *  both). None, by default: the driver's own. */
    default java.util.Properties serverAccess() {
        return new java.util.Properties();
    }

    /** Who a connection to a SERVER database this connector opens by URL opens as (the serving path's end-to-end
     *  design, the database contract's "who is asking": nothing kept or pooled is lent from one identity to another):
     *  the user its {@link #serverAccess} names, or none of its own, the process's, where it names none. A pool's key
     *  holds the answer ({@link ConnectionPool#borrow}), so two identities never share a pool. */
    default String identity() {
        String user = serverAccess().getProperty("user");
        return user == null ? "" : user;
    }

    /** The driver's properties that sign in to a SERVER database this connector opens by URL as {@code auth} says, each
     *  secret {@code secret}'s of the name the model gives it. Null, by default: no session signs in to this database so. */
    default java.util.@com.legend.base.Nullable Properties signsIn(com.legend.executionplan.AuthenticationSpec auth,
            java.util.function.UnaryOperator<String> secret) {
        return null;
    }

    /** The driver's properties a session is opened with as the person asking, by the Kerberos ticket on the opening
     *  thread, but for their name; in place of {@link #serverAccess}'s. Null, by default: none opens so. */
    default java.util.@com.legend.base.Nullable Properties callerAccess() {
        return null;
    }

    /** The kinds of token a person signs in to this database with, as its driver names them. Where it names any, a session a
     *  request opens is the asking person's, by a token of theirs, whatever the connection's {@code auth} says. None, by
     *  default. */
    default java.util.List<String> tokenKinds() {
        return java.util.List.of();
    }

    /** The driver's properties a session is opened with as the person whose {@code token} it is, beside {@link
     *  #serverAccess}'s: of a database that names {@link #tokenKinds}. */
    default java.util.Properties tokenAccess(com.legend.caller.DatabaseToken token) {
        throw new IllegalStateException(type() + " is signed in to with no token");
    }

    /** Whether an open with {@link #tokenAccess} that failed with the driver's {@code errorCode} is this database's refusal of
     *  who asks. */
    default boolean refusesWhoAsks(int errorCode) {
        return false;
    }

    /** The name the server database {@code def} declares has at a company's login server ({@code postgres/its-host}),
     *  where a session is opened with {@link #callerAccess}. */
    default String callerService(com.legend.executionplan.Connection def) {
        throw new IllegalStateException(type() + " opens no session as the person asking");
    }

    /** Whether a connection to a SERVER database this connector opens by URL is kept in a pool between requests
     *  ({@link ConnectionPool#borrow}, as {@link Sessions#SERVER_CONNECTIONS}; the serving path's step 6, pooling):
     *  where a request leaves nothing on its connection but what its transaction held, and its target's session
     *  statements hold once run as the connection opens. No, by default: a connection opened for each session and
     *  closed after it. */
    default boolean pooled() {
        return false;
    }

    /** Whether its sessions are its own and not JDBC's (MongoDB's, docs/MONGODB_PLAN_2026_10_16.md D12, 2026-10-17):
     *  {@link #open} opens one on a declared connection, its credential read by the connector and carried no further,
     *  and nothing reads a JDBC product, an opening or a held raise from it. */
    default boolean ownSessions() {
        return false;
    }

    /** A session of its own on {@code def} ({@link #ownSessions}), owned by the caller: closing it releases it. A
     *  specification or an authentication the connector does not open is refused by name. */
    default Sessions.Session open(com.legend.executionplan.Connection def) {
        throw new IllegalStateException(type() + "'s sessions are JDBC's, opened by Sessions.openingFor (connection '"
                + def.qualifiedName() + "')");
    }

    /** The specification and authentication a storeless runtime declares for this database's in-process session
     *  ({@code testbackend.StorelessRuntime}, the tests'), in the model's connection grammar. */
    default String storelessDeclaration() {
        throw new IllegalArgumentException("no storeless runtime on " + type()
                + ": the platform does not execute on it");
    }

    /** An in-memory database that outlives its connections by NAME ({@link Sessions.Opening.Named}): a connector whose
     *  database keeps one by name. */
    interface NamedMemory {

        /** A connection to the named in-memory database {@code name}, which outlives it, with {@code settings} (the
         *  plan's target's; null for none). */
        Connection openNamed(String name, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) throws SQLException;

        /** A connection to the named in-memory database {@code name}, which lives only while a connection to it is
         *  open: its opener keeps this one, and when that one closes with no other open, the database is gone. */
        Connection openKept(String name, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) throws SQLException;

        /** Another connection to the kept database {@code name} ({@link #openKept}), which must still be open: one
         *  whose keeper closed is gone, and connecting fails by name rather than making an empty database of that
         *  name. */
        Connection joinKept(String name, com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) throws SQLException;
    }

    /** {@code def}'s specification, refused: this database is not opened from it. */
    static Sessions.Opening refused(com.legend.executionplan.Connection def) {
        throw new com.legend.error.NotImplementedException("a " + def.databaseType() + " connection with a "
                + def.specification().getClass().getSimpleName() + " specification is not implemented (connection '"
                + def.qualifiedName() + "')");
    }

    /** {@code def}, refused: the platform opens no declared connection to its database yet (its sessions are the
     *  test harnesses' or a host's). */
    static Sessions.Opening notOpened(com.legend.executionplan.Connection def) {
        throw new com.legend.error.NotImplementedException("connections to database type '" + def.databaseType()
                + "' are not implemented (connection '" + def.qualifiedName() + "')");
    }
}
