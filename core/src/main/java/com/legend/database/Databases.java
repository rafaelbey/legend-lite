// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.database;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.dialect.SqlDialect;

/**
 * THE plan-side owner of every per-database decision (docs/PLAN_EXECUTION_SPLIT_AND_DATABASE_OWNER_2026_10_03.md
 * C3): given a DECLARED {@link DatabaseType}, the dialect this platform writes its SQL in, which answers every plan
 * fact of its database itself (its server versions, how its rows load: the dialect program's Phase 5, 2026-10-16,
 * when this class shrank to type to dialect). legend-engine's golden TEXT for a type is not here: its renderers are
 * quarantined (AGENTS invariant 4d), so their one owner is {@code com.legend.planner.EngineText} (the driver's until the
 * seam program's S2g, 2026-10-31).
 * Upstream's own split: SQL generation per database type ({@code dbExtension.pure}, {@code loadDbExtension}) apart
 * from connection management (the execution side, {@code com.legend.exec.Connectors}). Every type is listed in the
 * switch, none has a {@code default} arm, and a database with no dialect is refused by name. Nothing here touches
 * JDBC: the browser planner uses it.
 */
public final class Databases {

    private Databases() {
    }

    /** The database the platform runs a query on when its runtime binds no database at all — only model data
     *  (a {@code ModelStore}'s JSON, instances): its own in-process engine (SEMANTICS_REGISTER S27, decision D3). */
    public static final DatabaseType PLATFORM = DatabaseType.DuckDB;

    /** The databases a browser's page has one of its own of, which keeps what a server's does: the platform's own
     *  in-process engine, which runs in a page too. */
    public static final java.util.Set<DatabaseType> IN_A_PAGE = java.util.Set.of(PLATFORM);

    /** The databases a browser's page opens a deployment's history in: its own, and those outside it that it has a road
     *  to where its settings name one (docs/designs/2026-12-26-query-from-anywhere.md). */
    public static final java.util.Set<DatabaseType> OPENED_FROM_A_PAGE = java.util.Set.of(PLATFORM, DatabaseType.Postgres,
            DatabaseType.Snowflake);

    // (REPLAY_REFEREE, the database the SQL-text replay runs on: the test runner's since step 9's S7, 2026-11-30 --
    // testplan.RefereeCopy.DATABASE)

    /** A {@code DatabaseType} by its Pure enum name ({@code meta::relational::runtime::DatabaseType.DB2} → DB2).
     *  The Pure enum also has {@code SparkSQL} and {@code DebugPrint}, which this platform does not model: refused. */
    public static DatabaseType named(String name) {
        for (DatabaseType t : DatabaseType.values()) {
            if (t.name().equals(name)) {
                return t;
            }
        }
        throw new com.legend.error.NotImplementedException("database type '" + name
                + "' is not one this platform models " + java.util.Arrays.toString(DatabaseType.values()));
    }

    /** Every database the platform executes on: those {@link #dialect} gives a dialect, in the declared type's order
     *  (the dialect program's Phase 6, 2026-10-16: tests and tools iterate it instead of listing databases by hand). */
    public static java.util.List<DatabaseType> implemented() {
        return executedBy(Runs.PLATFORM);
    }

    /** Every database the platform plans for and a HOST executes on, in the declared type's order: the plan is the
     *  platform's, running it the embedding host's (Deephaven: a browser tab's session sends the plan to the server
     *  itself, docs/DEEPHAVEN_PLAN_2026_10_22.md DH21; that session is engine-client's {@code deephaven.ts}, landed by
     *  unit 4 of the Deephaven landing's phase 2, #348, docs/designs/2026-12-18-deephaven-landing-phase-2.md). Never
     *  among {@link #implemented}: no session of the platform's opens on one (its connector refuses by name) and no
     *  test backend runs one. */
    public static java.util.List<DatabaseType> hostExecuted() {
        return executedBy(Runs.HOST);
    }

    private static java.util.List<DatabaseType> executedBy(Runs who) {
        java.util.List<DatabaseType> out = new java.util.ArrayList<>();
        for (DatabaseType type : DatabaseType.values()) {
            if (runs(type) == who) {
                out.add(type);
            }
        }
        return java.util.Collections.unmodifiableList(out);
    }

    /** Every database a {@code RelationalDatabaseConnection} declares: those {@link #implemented} whose dialect is
     *  relational ({@link SqlDialect#relational}: all but MongoDB's, 2026-10-22), in the declared type's order. */
    public static java.util.List<DatabaseType> relational() {
        return implemented().stream().filter(t -> dialect(t).relational()).toList();
    }

    /** Who runs a plan for a database: the platform's own sessions, the host that embeds the planner, nobody yet, or
     *  nobody ever. */
    private enum Runs { PLATFORM, HOST, NONE, NEVER }

    /** Who executes on {@code type}: {@link #dialect} gives one exactly when someone does (a test holds the two
     *  together). */
    private static Runs runs(DatabaseType type) {
        return switch (type) {
            case DuckDB, H2, Postgres, Databricks, Snowflake, BigQuery, SQLite, MariaDB, MySQL, Trino,
                 ClickHouse, MongoDB -> Runs.PLATFORM;
            case DB2, MemSQL, Sybase, SybaseIQ, Composite, SqlServer, Hive, Presto, Redshift, Spanner, Athena, Oracle,
                 Aurora -> Runs.NONE;
            // a host sends a Deephaven plan to the server itself, by design a browser tab's session
            // (docs/DEEPHAVEN_PLAN_2026_10_22.md DH21; engine-client's deephaven.ts, since phase 2's unit 4, #348); no
            // server-side session of lite's does
            case Deephaven -> Runs.HOST;
            // a topic store's brokers, a drop location, a simulated source: no query ever runs there (an ingest reads
            // its rows from them; the desk roadmap's B2, docs/DEPLOYMENT_DESIGN_2026_11_14.md §8, §9, §11); a catalog of
            // Iceberg tables, which a database reads and writes them through
            case Kafka, Files, Simulated, Iceberg -> Runs.NEVER;
        };
    }

    /** Whether a query runs on {@code type}'s connections: every database's but a topic store's brokers (Kafka), a
     *  drop location (Files) and a simulated source (Simulated), which are where rows come from (the desk roadmap's
     *  B2), and a catalog of tables (Iceberg), never a query's target. */
    public static boolean answersQueries(DatabaseType type) {
        return runs(type) != Runs.NEVER;
    }

    /** A source's declared type and its specification go together (PR #339's audit, 2026-12-18): a topic store's
     *  brokers take a Kafka specification, a drop location a Files one, a simulated source a Simulated one, and a
     *  database's connection none of the three. A model can write the mismatch (the model language carries a type and
     *  a specification and decides nothing by either, D9), so it is refused here, by name, where a runtime's
     *  connections are first read ({@code Compiler.executesOn}) and where the plan copies one
     *  ({@code ConnectionPlans.of}): until then a database's type with a source's specification reached the plan's
     *  copy as a raw error, and a source's type with a database's specification was read as a source with nothing
     *  said. */
    public static void requireItsSpecification(com.legend.model.ConnectionDefinition c) {
        com.legend.model.ConnectionSpecification s = c.specification();
        String aSources = s instanceof com.legend.model.ConnectionSpecification.Kafka ? "Kafka"
                : s instanceof com.legend.model.ConnectionSpecification.Files ? "Files"
                : s instanceof com.legend.model.ConnectionSpecification.Simulated ? "Simulated"
                : s instanceof com.legend.model.ConnectionSpecification.Iceberg ? "Iceberg" : null;
        boolean paired = switch (c.databaseType()) {
            case Kafka -> s instanceof com.legend.model.ConnectionSpecification.Kafka;
            case Files -> s instanceof com.legend.model.ConnectionSpecification.Files;
            case Simulated -> s instanceof com.legend.model.ConnectionSpecification.Simulated;
            case Iceberg -> s instanceof com.legend.model.ConnectionSpecification.Iceberg;
            case DuckDB, H2, Postgres, Databricks, Snowflake, BigQuery, SQLite, MariaDB, MySQL, Trino, ClickHouse,
                 MongoDB, DB2, MemSQL, Sybase, SybaseIQ, Composite, SqlServer, Hive, Presto, Redshift, Spanner, Athena,
                 Oracle, Aurora, Deephaven -> aSources == null;
        };
        if (paired) {
            return;
        }
        throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                aSources != null
                        ? "connection '" + c.qualifiedName() + "' is declared 'type: " + c.databaseType() + "' with a "
                                + aSources + " specification: a " + aSources + " specification is a 'type: "
                                + aSources + "' connection's ("
                                + (s instanceof com.legend.model.ConnectionSpecification.Iceberg ? "a catalog of tables"
                                        : "where an ingest's rows come from") + "; no query runs on it)"
                        : "connection '" + c.qualifiedName() + "' is declared 'type: " + c.databaseType()
                                + "' with another kind's specification: a 'type: " + c.databaseType()
                                + "' connection takes a " + c.databaseType() + " specification",
                c.qualifiedName());
    }

    /** The product's session settings, read by the dialect of a database that takes them (H2's own,
     *  {@code H2.PRODUCT_SETTINGS}; no other database's dialect reads any). */
    public static final java.util.List<SqlDialect.Setting> PRODUCT_SETTINGS = com.legend.sql.dialect.H2.PRODUCT_SETTINGS;

    /** The dialect a query on {@code type} is planned and executed with: the product's, on its own settings. */
    public static SqlDialect dialect(DatabaseType type) {
        return dialect(type, PRODUCT_SETTINGS);
    }

    /** The dialect a query on {@code target} is planned and executed with: its database's own, on the session settings
     *  its connection carries ({@link com.legend.model.ConnectionData}: the product's, named, where the model declares
     *  it; a door's where the door overlays it). New
     *  for each use (a dialect holds state while it writes). The planner's one read of a connection's settings
     *  (2026-12-06: until then a PlanStyle the planner was handed). */
    public static SqlDialect dialect(Target target) {
        return dialect(target.type(), settings(target.sessionSettings()));
    }

    /** A connection's session settings as its dialect reads them, as the connection carries them: never none (the
     *  product's are a named value, {@code ConnectionData.PRODUCT_SESSION_SETTINGS}; the independent audit of
     *  2026-12-06, 4a: an empty list meant the product's until then). */
    public static java.util.List<SqlDialect.Setting> settings(
            java.util.List<com.legend.model.ConnectionData.SessionSetting> settings) {
        if (settings.isEmpty()) {
            throw new IllegalArgumentException("a connection's session settings, none: the product's are named"
                    + " (ConnectionData.PRODUCT_SESSION_SETTINGS), never none");
        }
        return settings.stream().map(s -> new SqlDialect.Setting(s.name(), s.value())).toList();
    }

    /** The dialect a statement on {@code type} is written in beside a query on {@code on}: that database's own, on the
     *  session settings of {@code on}'s connection (a statement routed to a catalog beside the body's database). */
    public static SqlDialect dialect(DatabaseType type, Target on) {
        return dialect(type, settings(on.sessionSettings()));
    }

    /** The dialect a query on {@code type} is planned and executed with, on a connection whose session settings are
     *  {@code settings} (connection data, P8 of the one-edition proof: legend-engine's H2 declares MODE=LEGACY and
     *  DEFAULT_NULL_ORDERING=HIGH). H2's dialect reads them; every other database's has none to read. Build 4,
     *  2026-12-04: the edge's door wrote its own arm for H2 until then ({@code PureText.dialect}). */
    public static SqlDialect dialect(DatabaseType type, java.util.List<SqlDialect.Setting> settings) {
        return switch (type) {
            case DuckDB -> new com.legend.sql.dialect.DuckDb();
            case H2 -> new com.legend.sql.dialect.H2(settings);
            case Postgres -> new com.legend.sql.dialect.Postgres();
            case Databricks -> new com.legend.sql.dialect.Databricks();
            case Snowflake -> new com.legend.sql.dialect.Snowflake();
            case BigQuery -> new com.legend.sql.dialect.BigQuery();
            // a dialect of its own since 2026-10-11 (docs/CLOUD_BACKENDS_PCT_2026_10_11.md §12): T3.2 made it a
            // Lexicon row when it differed only lexically; its PCT lane measured otherwise
            case SQLite -> new com.legend.sql.dialect.SQLite();
            // docs/CLOUD_BACKENDS_PCT_2026_10_11.md §13
            case MariaDB -> new com.legend.sql.dialect.MariaDb();
            // docs/CLOUD_BACKENDS_PCT_2026_10_11.md §14: MariaDB's dialect where the two agree
            case MySQL -> new com.legend.sql.dialect.MySql();
            // docs/CLOUD_BACKENDS_PCT_2026_10_11.md §18
            case Trino -> new com.legend.sql.dialect.Trino();
            // docs/CLOUD_BACKENDS_PCT_2026_10_11.md §19
            case ClickHouse -> new com.legend.sql.dialect.ClickHouse();
            // docs/MONGODB_PLAN_2026_10_16.md (D1, D2): the aggregation pipeline as the one compiler's target
            case MongoDB -> new com.legend.sql.dialect.MongoDb();
            // docs/DEEPHAVEN_PLAN_2026_10_22.md (DH1, DH21): Deephaven's table operations, planned here, sent by a host
            case Deephaven -> new com.legend.sql.dialect.Deephaven();
            case DB2, MemSQL, Sybase, SybaseIQ, Composite, SqlServer, Hive, Presto,
                 Redshift, Spanner, Athena, Oracle, Aurora ->
                    throw new com.legend.error.NotImplementedException(
                            "SQL dialect for database type '" + type + "' is not implemented yet");
            case Kafka -> throw new com.legend.error.NotImplementedException("a Kafka connection is a topic store's"
                    + " brokers: no query runs on it (a stream's ingest reads its topics)");
            case Files -> throw new com.legend.error.NotImplementedException("a Files connection is a drop location:"
                    + " no query runs on it (a deployment lands its files)");
            case Simulated -> throw new com.legend.error.NotImplementedException("a Simulated connection is a world"
                    + " simulated where its rows land: no query runs on it (a deployment lands from it)");
            case Iceberg -> throw new com.legend.error.NotImplementedException("an Iceberg connection is a catalog of"
                    + " tables: no query runs on it (a deployment's history target keeps its tables there)");
        };
    }

}
