// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.DatabaseType;
import com.legend.executionplan.ConnectionSpecification;

import java.sql.Connection;
import java.sql.SQLException;

/** DuckDB's sessions: a file or an in-memory database, which lives exactly as long as its one connection
 *  ({@link Sessions.Opening.Held}). Read through DuckDB's C library ({@code //duckdb}; the serving path's phase 6,
 *  ruling D16, 2026-12-15), never its JDBC driver: a session is the binding's connection
 *  ({@link DuckDbSessions#owned(com.legend.duckdb.DuckConnection)}), a file is opened by its path, and the library is
 *  loaded once, from the file the property {@value #LIBRARY} names (the server's {@code --duckdb-library} sets it),
 *  else the one beside the jar this class is in (D18: never unpacked from a jar). */
final class DuckDbConnector implements DatabaseConnector {

    static final DuckDbConnector INSTANCE = new DuckDbConnector();

    /** The property naming DuckDB's library file ({@code libduckdb_java.so} and its kin, //duckdb:library). */
    static final String LIBRARY = "legend.duckdb.library";

    private DuckDbConnector() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.DuckDB;
    }

    /** DuckDB's four timestamp types, each its own unit (a result column's type named as the engine names it). */
    @Override
    public com.legend.result.Batch.@com.legend.base.Nullable Unit timestampUnit(String typeName) {
        return switch (typeName) {
            case "TIMESTAMP" -> com.legend.result.Batch.Unit.MICROSECOND;
            case "TIMESTAMP_NS" -> com.legend.result.Batch.Unit.NANOSECOND;
            case "TIMESTAMP_MS" -> com.legend.result.Batch.Unit.MILLISECOND;
            case "TIMESTAMP_S" -> com.legend.result.Batch.Unit.SECOND;
            default -> null;
        };
    }

    @Override
    public String jdbcProduct() {
        return "DuckDB";
    }

    @Override
    public Sessions.Opening opening(com.legend.executionplan.Connection def) {
        if (def.specification() instanceof ConnectionSpecification.LocalFile(String path)) {
            return new Sessions.Opening.Url(path);
        }
        if (def.specification() instanceof ConnectionSpecification.InMemory) {
            return new Sessions.Opening.Held(this);
        }
        return DatabaseConnector.refused(def);
    }

    /** {@inheritDoc} Yes (the serving path's D27, ruled 2026-12-13): a DuckDB file opened and closed once a request
     *  could refuse a short query where requests overlapped ("Unique file handle conflict", HOMEWORK.md 15 (c)); held,
     *  it never did. */
    @Override
    public boolean keepsFiles() {
        return true;
    }

    /** {@inheritDoc} The file opened through DuckDB's C library in DuckDB's {@code access_mode}: {@code READ_ONLY}
     *  lets another program read the file while it is kept, and none write it; {@code READ_WRITE} lets no other program
     *  open it. DuckDB refuses a second opening of a file in a mode other than the first's (HOMEWORK.md 23). */
    @Override
    public Keeper.Holder keepFile(String path, boolean writable) {
        library();
        return DuckDbSessions.keptFile(path, java.util.Map.of("access_mode", writable ? "READ_WRITE" : "READ_ONLY"));
    }

    /** DuckDB's library loaded, once a process: the file {@value #LIBRARY} names, else the one beside this class's jar
     *  under its platform's name (D18: the server's jar ships with it beside it); refused by name where there is
     *  neither (a product reads DuckDB through no other library). */
    static void library() {
        if (com.legend.duckdb.Duck.loaded()) {
            return;
        }
        String file = System.getProperty(LIBRARY);
        java.nio.file.Path path = file == null || file.strip().isEmpty()
                ? besideTheJar()
                : java.nio.file.Path.of(file).toAbsolutePath();   // a relative name, against the working folder
        if (path == null) {
            throw new com.legend.error.NotImplementedException("DuckDB's library is not given: put "
                    + com.legend.duckdb.DuckLibrary.resourceName() + " (the native library DuckDB's JDBC jar carries)"
                    + " beside the server's jar, or name it with --duckdb-library FILE (-D" + LIBRARY + "=FILE)");
        }
        try {
            com.legend.duckdb.DuckLibrary.load(path);
        } catch (java.io.IOException | IllegalArgumentException e) {
            throw new com.legend.error.NotImplementedException("DuckDB's library " + path + " is not loaded: "
                    + e.getMessage());
        }
    }

    /** The library beside the jar this class was loaded from, under its platform's name; null where there is none (a
     *  class loaded from a folder, as a test's are, or a jar with no library beside it). */
    private static java.nio.file.@com.legend.base.Nullable Path besideTheJar() {
        java.security.CodeSource source = DuckDbConnector.class.getProtectionDomain().getCodeSource();
        if (source == null || !"file".equals(source.getLocation().getProtocol())) {
            return null;
        }
        java.nio.file.Path jar;
        try {
            jar = java.nio.file.Path.of(source.getLocation().toURI());
        } catch (java.net.URISyntaxException e) {
            return null;
        }
        java.nio.file.Path folder = jar.getParent();
        if (folder == null || !java.nio.file.Files.isRegularFile(jar)) {
            return null;
        }
        java.nio.file.Path beside = folder.resolve(com.legend.duckdb.DuckLibrary.resourceName());
        return java.nio.file.Files.isRegularFile(beside) ? beside : null;
    }

    @Override
    public boolean inProcess() {
        return true;
    }

    /** {@inheritDoc} Refused: DuckDB's private instance is a session through its C library ({@link #privateSession}),
     *  never a JDBC connection. */
    @Override
    public Connection openPrivate(com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) throws SQLException {
        throw new IllegalStateException("DuckDB's private instance is a session read through its C library"
                + " (privateSession), never a JDBC connection");
    }

    /** {@inheritDoc} An in-memory DuckDB through its C library, its one connection the session's: the database lives
     *  exactly as long as that connection. */
    @Override
    public Sessions.Session privateSession(com.legend.executionplan.ExecutionPlan.@com.legend.base.Nullable DatabaseSettings settings) {
        DatabaseConnector.noSettings(type(), settings);
        library();
        // a budget per engine (the serving path's step 6): its share of the machine's memory where the server shares
        // it, and a folder of its own to spill to past it; its threads the database's own (the machine's cores:
        // measured 2026-12-13, a heavy query 1.4 to 3.4 times faster on 4 than on 1, and 64 idle engines' threads 33 MB)
        java.util.Map<String, String> budget = new java.util.LinkedHashMap<>();
        budget.put("temp_directory", Keeper.spillFolder());
        long memory = Keeper.engineMemory();
        if (memory > 0) {
            budget.put("memory_limit", memory + "B");
        }
        try (com.legend.duckdb.DuckDatabase database = com.legend.duckdb.DuckDatabase.memory(budget)) {
            // the opening let go at once: the engine lives as long as its one connection
            return DuckDbSessions.owned(database.connect());
        } catch (com.legend.duckdb.DuckException e) {
            throw DuckDbSessions.connectionError(e);
        }
    }

    @Override
    public String storelessDeclaration() {
        return "specification: DuckDB { };\n  auth: Test";
    }

    /** {@inheritDoc} Yes: DuckDB aborts the whole transaction on a failed statement and refuses every statement after it until a rollback (measured: "Current transaction is aborted (please ROLLBACK)"). */
    @Override
    public boolean abortsTransactionOnError() {
        return true;
    }

    /** {@inheritDoc} Yes: its driver takes autocommit off, a commit and a rollback. */
    @Override
    public boolean takesTransactions() {
        return true;
    }

    /** {@inheritDoc} The dialect's {@code jsonSpellsNonFiniteNumbers} until D72 (2026-10-30), carried: Yes: DuckDB's JSON writes a double that is not finite as {@code NaN}, {@code Infinity} or
     *  {@code -Infinity} (a float divided by a zero inside a list; the Cypher TCK's ordered values of every type). */
    @Override
    public DatabaseConnector.Decoding decoding() {
        return new DatabaseConnector.Decoding(true, false, false, true, false, true);
    }

    /** {@inheritDoc} 0: no fetch size is asked of DuckDB: its session streams every answer a chunk at a time through
     *  its C library (the serving path's phase 6). */
    @Override
    public int fetchRows() {
        return 0;
    }

    /** {@inheritDoc} No: it asks no fetch size ({@link #fetchRows}): DuckDB's stream needs no transaction. */
    @Override
    public boolean fetchesInTransaction() {
        return false;
    }
}
