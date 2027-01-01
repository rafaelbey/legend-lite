// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.error.NotImplementedException;
import com.legend.executionplan.ExecutionPlan;
import com.legend.model.AuthenticationSpec;
import com.legend.model.ConnectionDefinition;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.model.ConnectionSpecification;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every database's sessions, as its connector answers them (the dialect program's Phase 5, 2026-10-16, the audit of the
 * branch): each declared type with each connection specification and each authentication, its driver's product name,
 * its private instance and its storeless runtime, against what {@code Sessions} answered before the connectors (its
 * switches, 59b547a). A connector refuses every specification it does not open, so a NEW specification or
 * authentication fails {@link #everySpecificationAndAuthenticationIsInTheTable} until its row says what each database
 * does with it: the decision the old exhaustive switches forced.
 */
class ConnectorsTest {

    private static final String Q = "q::C";

    /** One of each specification. */
    static final Map<Class<?>, ConnectionSpecification> SPECIFICATIONS = specifications();

    /** Every database a plan runs on: a topic store's brokers (Kafka) are none ({@code Databases.answersQueries}; the
     *  desk roadmap's B2), so no connector opens them and {@code ConnectionPlans} refuses them by name. */
    private static final java.util.List<DatabaseType> QUERIED = java.util.Arrays.stream(DatabaseType.values())
            .filter(com.legend.database.Databases::answersQueries).toList();

    /** A specification no session opens: a Kafka cluster's brokers, read by an ingest, never queried; a drop location
     *  (Files, 2026-11-15: docs/DEPLOYMENT_DESIGN_2026_11_14.md step 4), whose files a deployment lands. */
    private static final java.util.Set<Class<?>> NO_SESSION = java.util.Set.of(ConnectionSpecification.Kafka.class,
            ConnectionSpecification.Files.class, ConnectionSpecification.Simulated.class,
            ConnectionSpecification.Iceberg.class);

    private static Map<Class<?>, ConnectionSpecification> specifications() {
        Map<Class<?>, ConnectionSpecification> m = new LinkedHashMap<>();
        for (ConnectionSpecification s : List.of(new ConnectionSpecification.InMemory(),
                new ConnectionSpecification.LocalFile("/tmp/x.db"), new ConnectionSpecification.LocalH2(null),
                new ConnectionSpecification.EmbeddedH2("shared", "/tmp/dir", false),
                new ConnectionSpecification.StaticDatasource("db.example", 5432, "app"),
                new ConnectionSpecification.Trino("trino.example", 8080, "memory", "default", null, false),
                new ConnectionSpecification.Snowflake("d", "a", "w", "r", null, null, null, null, null),
                new ConnectionSpecification.Spanner("p", "i", "d"),
                new ConnectionSpecification.Databricks("h", "443", "https", "/sql"),
                new ConnectionSpecification.BigQuery("p", "d"),
                new ConnectionSpecification.Deephaven("dh.example", 10000, true))) {
            m.put(s.getClass(), s);
        }
        return m;
    }

    /** One of each authentication, and whether a session needs no credential for it. */
    private static final Map<AuthenticationSpec, Boolean> AUTHENTICATIONS = authentications();

    private static Map<AuthenticationSpec, Boolean> authentications() {
        Map<AuthenticationSpec, Boolean> m = new LinkedHashMap<>();
        m.put(new AuthenticationSpec.NoAuth(), true);
        m.put(new AuthenticationSpec.DefaultH2(), true);
        m.put(new AuthenticationSpec.TestAuth(), true);
        m.put(new AuthenticationSpec.UsernamePassword("u", "p"), false);
        m.put(new AuthenticationSpec.DelegatedKerberos(null, null, null), false);
        m.put(new AuthenticationSpec.VaultUserNamePassword(null, "u", "p"), false);
        m.put(new AuthenticationSpec.SnowflakePublic("u", "k", "p"), false);
        m.put(new AuthenticationSpec.GCPApplicationDefaultCredentials(), false);
        m.put(new AuthenticationSpec.ApiToken("t"), false);
        m.put(new AuthenticationSpec.MiddleTierUserNamePassword("v"), false);
        m.put(new AuthenticationSpec.OAuth("k", "s"), false);
        m.put(new AuthenticationSpec.GcpWorkloadIdentityFederation("e", List.of()), false);
        m.put(new AuthenticationSpec.PreSharedKey("vault/dh"), false);
        return m;
    }

    private static Set<String> names(Class<?>[] classes) {
        return Arrays.stream(classes).map(Class::getName).collect(Collectors.toCollection(TreeSet::new));
    }

    @Test
    void everySpecificationAndAuthenticationIsInTheTable() {
        assertEquals(names(java.util.Arrays.stream(ConnectionSpecification.class.getPermittedSubclasses())
                        .filter(c -> !NO_SESSION.contains(c)).toArray(Class<?>[]::new)),
                names(SPECIFICATIONS.keySet().toArray(Class<?>[]::new)),
                "a specification no row decides: say what each database's connector does with it");
        assertEquals(names(AuthenticationSpec.class.getPermittedSubclasses()),
                names(AUTHENTICATIONS.keySet().stream().map(Object::getClass).toArray(Class<?>[]::new)),
                "an authentication no row decides");
    }

    /** How {@code def} opens, or its refusal's message. */
    private static String opening(ConnectionDefinition def) {
        try {
            return switch (Sessions.openingFor(com.legend.planner.ConnectionPlans.of(def))) {
                case Sessions.Opening.Url u -> "url " + u.url();
                case Sessions.Opening.Named n -> {
                    assertSame(H2Connector.INSTANCE, n.memory());
                    yield "named " + n.name();
                }
                case Sessions.Opening.Held h -> {
                    assertSame(Connectors.of(com.legend.planner.ConnectionPlans.type(def.databaseType())), h.connector());
                    yield "held";
                }
            };
        } catch (NotImplementedException refused) {
            return "refused: " + refused.getMessage();
        }
    }

    /** What {@code Sessions.openingFor} answered for a type and a specification before the connectors. */
    private static String expected(DatabaseType type, ConnectionSpecification spec) {
        String refused = "refused: a " + type + " connection with a " + spec.getClass().getSimpleName()
                + " specification is not implemented (connection '" + Q + "')";
        Function<String, String> fileOrHeld = prefix -> switch (spec) {
            case ConnectionSpecification.LocalFile f -> "url " + prefix + f.path();
            case ConnectionSpecification.InMemory m -> "held";
            default -> refused;
        };
        Function<String, String> server = prefix -> spec instanceof ConnectionSpecification.StaticDatasource s
                ? "url " + prefix + s.host() + ":" + s.port() + "/" + s.database() : refused;
        return switch (type) {
            // its file by path: read through its C library, no JDBC URL (the serving path's phase 6, 2026-12-15)
            case DuckDB -> fileOrHeld.apply("");
            case SQLite -> fileOrHeld.apply("jdbc:sqlite:");
            case H2 -> switch (spec) {
                case ConnectionSpecification.LocalFile f -> "url jdbc:h2:file:" + f.path();
                case ConnectionSpecification.StaticDatasource s -> "url jdbc:h2:tcp://" + s.host() + ":" + s.port()
                        + "/" + s.database();
                case ConnectionSpecification.EmbeddedH2 e -> "named " + e.databaseName();
                case ConnectionSpecification.LocalH2 l -> "named null";
                case ConnectionSpecification.InMemory m -> "named null";
                default -> refused;
            };
            case Postgres -> server.apply("jdbc:postgresql://");
            case MariaDB, MySQL -> server.apply("jdbc:mariadb://");
            // since 59b547a (the plan path program's step 9, 2026-10-19): a Trino specification opens by its URL, and a
            // session names a user, which a connection of no authentication names none
            case Trino -> spec instanceof ConnectionSpecification.Trino
                    ? "refused: a Trino session names a user, and a connection of no authentication names none"
                            + " (connection '" + Q + "')"
                    : refused;
            // since 59b547a (docs/MONGODB_PLAN_2026_10_16.md D12, 2026-10-17): its connector opens its own sessions,
            // and no JDBC opening reaches it
            case MongoDB -> "refused: connection '" + Q + "' declares MongoDB, which no JDBC opening reaches: its"
                    + " connector opens it, through the plan runner";
            case Snowflake -> spec instanceof ConnectionSpecification.Snowflake
                    ? "url jdbc:snowflake://a.r.snowflakecomputing.com/?allowUnderscoresInHost=true&db=d&warehouse=w" : refused;
            case BigQuery -> spec instanceof ConnectionSpecification.BigQuery
                    ? "url jdbc:bigquery://https://www.googleapis.com/bigquery/v2:443;ProjectId=p;DefaultDataset=d;"
                            + "EnableSession=1;" : refused;
            default -> "refused: connections to database type '" + type + "' are not implemented (connection '" + Q
                    + "')";
        };
    }

    @Test
    void eachTypeOpensEachSpecificationAsBefore() {
        for (DatabaseType type : QUERIED) {
            for (ConnectionSpecification spec : SPECIFICATIONS.values()) {
                ConnectionDefinition def = new ConnectionDefinition(Q, null, type, spec,
                        new AuthenticationSpec.NoAuth());
                assertEquals(expected(type, spec), opening(def), type + " " + spec);
            }
        }
    }

    /** A Trino connection opens at legend-engine's URL (TrinoManager.buildURL: the catalog, then the schema), as the
     *  user the test authentications name, its prepared statements sent as one (the plan path program's step 9,
     *  2026-10-19; moved into the connector at main's merge, 2026-10-22). */
    @Test
    void aTrinoConnectionOpensAtTheEnginesUrl() {
        ConnectionDefinition def = new ConnectionDefinition(Q, null, DatabaseType.Trino,
                new ConnectionSpecification.Trino("trino.example", 8080, "memory", "default", null, false),
                new AuthenticationSpec.TestAuth());
        assertEquals("url jdbc:trino://trino.example:8080/memory/default?user=sa&explicitPrepare=false", opening(def));
        ConnectionDefinition tls = new ConnectionDefinition(Q, null, DatabaseType.Trino,
                new ConnectionSpecification.Trino("trino.example", 443, null, null, null, true),
                new AuthenticationSpec.TestAuth());
        assertEquals("refused: a Trino connection over TLS is not implemented (connection '" + Q + "')", opening(tls));
    }

    /** A Snowflake connection opens at the address legend-engine makes of its account's parts. */
    @Test
    void aSnowflakeConnectionOpensAtTheEnginesAddress() {
        Map<List<String>, String> addresses = new LinkedHashMap<>();
        addresses.put(Arrays.asList(null, "aws", null), "my_co.us-east-2.aws.");
        addresses.put(Arrays.asList("VPS", "aws", "org"), "my_co.org.us-east-2.aws.privatelink.");
        addresses.put(Arrays.asList("MultiTenant", "aws", "org"), "my_co.us-east-2.privatelink.");
        addresses.forEach((parts, address) -> assertEquals("url jdbc:snowflake://" + address + "snowflakecomputing.com/"
                + "?allowUnderscoresInHost=true&db=D+1&warehouse=W&role=R%26D", opening(new ConnectionDefinition(Q, null,
                        DatabaseType.Snowflake, new ConnectionSpecification.Snowflake("D 1", "my_co", "W", "us-east-2",
                                parts.get(0), parts.get(1), null, parts.get(2), "R&D"), new AuthenticationSpec.NoAuth()))));
    }

    /** What BigQuery refuses only because another program changes the same table, or as one statement too many of its
     *  user in a second, is sent again, after a wait; what it refuses otherwise, a question about a statement already
     *  begun among it, is the run's. */
    @Test
    void aStatementThatLosesItsTurnIsSentAgain() throws Exception {
        java.util.Iterator<String> refusals = List.of(
                "Transaction is aborted due to concurrent update against table t.batch_lock",
                "Exceeded rate limits: too many table update operations for this table",
                "Exceeded rate limits: too many api requests per user per method for this user_method (JobService.query).",
                "Exceeded rate limits: too many api requests per user per method for this user_method"
                        + " (JobService.getQueryResults).").iterator();
        java.util.concurrent.Callable<Object> refused = () -> {
            throw new java.sql.SQLException(refusals.next());
        };
        java.util.Iterator<java.util.concurrent.Callable<Object>> answers = List.<java.util.concurrent.Callable<Object>>of(
                refused, () -> false, refused, () -> 1, refused, () -> true, refused).iterator();
        java.sql.PreparedStatement sent = standIn(java.sql.PreparedStatement.class, Map.of("execute", () -> answers.next().call(),
                "executeUpdate", () -> answers.next().call()));
        Connection c = standIn(Connection.class, Map.of("createStatement", () -> sent, "prepareStatement", () -> sent,
                "getMetaData", () -> standIn(java.sql.DatabaseMetaData.class, Map.of("getDatabaseProductName",
                        () -> "Google BigQuery"))));
        com.legend.executionplan.PlannedSql sql = com.legend.testbackend.Unplanned.sql("SELECT 1");
        try (var run = com.legend.base.RunScope.enter()) {
            JdbcStatements session = new JdbcStatements(c, new SessionState());
            session.check(new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(
                    com.legend.planner.ConnectionPlans.type(DatabaseType.BigQuery), null), List.of(), List.of(), null, null, null));
            assertEquals(false, session.execute(sql));
            assertEquals(1, session.update(sql, List.of(), List.of()));
            assertEquals(true, session.execute(sql));
            assertThrows(com.legend.error.DataError.class, () -> session.execute(sql));
        }
    }

    /** A run stopped while BigQuery runs a statement of its tells BigQuery nothing: stopped, a text that began a
     *  transaction would keep its tables. A session whose database no plan named is told, as every other is. */
    @Test
    void aStatementBigQueryHasBeenSentIsNotToldToStop() throws Exception {
        for (boolean declared : List.of(true, false)) {
            com.legend.base.RunControl control = new com.legend.base.RunControl();
            java.util.concurrent.atomic.AtomicInteger told = new java.util.concurrent.atomic.AtomicInteger();
            java.sql.PreparedStatement sent = standIn(java.sql.PreparedStatement.class, Map.of("execute", () -> {
                control.stop(com.legend.base.RunControl.Reason.GONE);
                return false;
            }, "cancel", told::incrementAndGet));
            Connection c = standIn(Connection.class, Map.of("createStatement", () -> sent, "getMetaData", () -> standIn(
                    java.sql.DatabaseMetaData.class, Map.of("getDatabaseProductName", () -> "Google BigQuery"))));
            try (var run = com.legend.base.RunScope.enter(java.util.UUID.randomUUID(), control)) {
                JdbcStatements session = new JdbcStatements(c, new SessionState());
                if (declared) {
                    session.check(new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(
                            com.legend.planner.ConnectionPlans.type(DatabaseType.BigQuery), null), List.of(), List.of(), null,
                            null, null));
                }
                assertEquals(false, session.execute(com.legend.testbackend.Unplanned.sql("SELECT 1")));
            }
            assertEquals(declared ? 0 : 1, told.get());
        }
    }

    /** One that answers the methods named, and nothing to any other. */
    private static <T> T standIn(Class<T> type, Map<String, java.util.concurrent.Callable<?>> answers) {
        return type.cast(java.lang.reflect.Proxy.newProxyInstance(ConnectorsTest.class.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> answers.containsKey(method.getName()) ? answers.get(method.getName()).call() : null));
    }

    /** Whether a database runs in this process is one fact on both sides: the plan side's (its dialect's, which a plan
     *  writes the system metamodel store's tables by) and the execution side's (its connector's, which opens its
     *  private instance) -- the merge of main, 2026-10-22: the branch's {@code Databases.inProcess} became the
     *  dialect's, as main's Phase 5 made every plan fact. */
    @Test
    void aDatabaseRunsInProcessOnBothSidesAlike() {
        for (DatabaseType type : com.legend.database.Databases.implemented()) {
            assertEquals(Connectors.of(com.legend.planner.ConnectionPlans.type(type)).inProcess(), com.legend.database.Databases.dialect(type).inProcess(),
                    type.toString());
        }
    }

    /** A credential is refused by name before the specification is read, on every type. */
    @Test
    void aCredentialIsRefusedFirst() {
        AUTHENTICATIONS.forEach((auth, free) -> {
            assertEquals(free, auth.credentialFree(), auth.toString());
            for (DatabaseType type : QUERIED) {
                ConnectionDefinition def = new ConnectionDefinition(Q, null, type,
                        new ConnectionSpecification.InMemory(), auth);
                if (free) {
                    assertEquals(expected(type, def.specification()), opening(def), type + " " + auth);
                } else {
                    assertEquals("refused: " + auth.getClass().getSimpleName()
                            + " authentication is not implemented (connection '" + Q + "')", opening(def));
                }
            }
        });
    }

    @Test
    void eachTypesProductAndInstance() throws Exception {
        Map<DatabaseType, String> products = new LinkedHashMap<>();
        products.put(DatabaseType.DuckDB, "DuckDB");
        products.put(DatabaseType.H2, "H2");
        products.put(DatabaseType.Postgres, "PostgreSQL");
        products.put(DatabaseType.SQLite, "SQLite");
        products.put(DatabaseType.Databricks, "SparkSQL");
        products.put(DatabaseType.Snowflake, "Snowflake");
        products.put(DatabaseType.BigQuery, "Google BigQuery");
        products.put(DatabaseType.MariaDB, "MariaDB");
        products.put(DatabaseType.MySQL, "MySQL");
        products.put(DatabaseType.Trino, "Trino");
        products.put(DatabaseType.ClickHouse, "ClickHouse");
        Set<DatabaseType> inProcess = Set.of(DatabaseType.H2, DatabaseType.DuckDB, DatabaseType.SQLite);
        for (DatabaseType type : QUERIED) {
            String product = products.get(type);
            if (Connectors.of(com.legend.planner.ConnectionPlans.type(type)).ownSessions()) {
                // MongoDB (since 59b547a, D12 and D14): no JDBC product; a JDBC session handed for it is refused
                NotImplementedException refused = assertThrows(NotImplementedException.class,
                        () -> Sessions.jdbcProduct(com.legend.planner.ConnectionPlans.type(type)));
                assertEquals("sessions on MongoDB are not JDBC: its connector opens them, through the plan runner",
                        refused.getMessage());
            } else if (product == null) {
                NotImplementedException refused = assertThrows(NotImplementedException.class,
                        () -> Sessions.jdbcProduct(com.legend.planner.ConnectionPlans.type(type)));
                assertEquals("sessions on database type '" + type + "' are not implemented", refused.getMessage());
            } else {
                assertEquals(product, Sessions.jdbcProduct(com.legend.planner.ConnectionPlans.type(type)));
            }
            assertEquals(inProcess.contains(type), Sessions.inProcess(com.legend.planner.ConnectionPlans.type(type)), type.toString());
            if (inProcess.contains(type)) {
                // its private instance is a session of its own database, whose errors carry their raise: no read-back
                // declared by any target (the plan's since C2, 2026-11-12), so the seam reads nothing back after a
                // failure (JdbcStatements.held)
                DatabaseConnector connector = Connectors.of(com.legend.planner.ConnectionPlans.type(type));
                if (type == DatabaseType.DuckDB) {
                    // DuckDB's is read through its C library (the serving path's phase 6, 2026-12-15): a session with no
                    // JDBC connection, and a JDBC one refused by name
                    try (Sessions.Session s = connector.privateSession(com.legend.testbackend.TestBackends.settings(type))) {
                        assertNotNull(DuckDbSessions.duckOf(s));
                    }
                    assertThrows(IllegalStateException.class,
                            () -> connector.openPrivate(com.legend.testbackend.TestBackends.settings(type)));
                    continue;
                }
                try (Connection c = connector.openPrivate(com.legend.testbackend.TestBackends.settings(type))) {
                    assertSame(connector, Connectors.of(c));
                    assertNull(JdbcStatements.held(c, new SessionState(), new java.sql.SQLException("the statement's")));
                }
            } else {
                NotImplementedException refused = assertThrows(NotImplementedException.class,
                        () -> Sessions.openPrivate(com.legend.planner.ConnectionPlans.type(type), null));
                assertEquals("no in-memory instance of database type '" + type + "'", refused.getMessage());
            }
        }
    }

    @Test
    void eachTypesStorelessDeclaration() {
        Map<DatabaseType, String> declared = Map.of(
                DatabaseType.DuckDB, "specification: DuckDB { };\n  auth: Test",
                DatabaseType.H2, "specification: LocalH2 { };\n  auth: DefaultH2",
                DatabaseType.SQLite, "specification: SQLite { };\n  auth: Test");
        Set<DatabaseType> servers = Set.of(DatabaseType.Postgres, DatabaseType.MariaDB, DatabaseType.MySQL);
        for (DatabaseType type : QUERIED) {
            if (declared.containsKey(type)) {
                assertEquals(declared.get(type), Connectors.of(com.legend.planner.ConnectionPlans.type(type)).storelessDeclaration());
                continue;
            }
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> Connectors.of(com.legend.planner.ConnectionPlans.type(type)).storelessDeclaration());
            assertEquals(servers.contains(type)
                    ? type + " is a server: its storeless runtime declares the session's coordinates (onServer)"
                    // MongoDB (since 59b547a): a server whose connection is the engine's MongoDBConnection
                    : Connectors.of(com.legend.planner.ConnectionPlans.type(type)).ownSessions() ? type + " is a server, and its connection is the engine's"
                            + " MongoDBConnection: its storeless runtime declares the session's coordinates (onMongo)"
                    : "no storeless runtime on " + type + ": the platform does not execute on it", refused.getMessage());
        }
    }

    /** The driver facts each connector answers ({@code DatabaseConnector.decoding}; D72, 2026-10-30, the facts
     *  the dialect's four hooks held until then, carried: the D72 audit asked that they be pinned, since nothing had
     *  pinned the hooks). Positional, so a swapped argument shows here. The eleven JDBC connectors; MongoDB's
     *  statements read no JDBC row. */
    @Test
    void eachConnectorAnswersItsDriversDecodeFacts() {
        DatabaseConnector.Decoding dflt = new DatabaseConnector.Decoding(true, false, false, false, false, true);
        Map<DatabaseType, DatabaseConnector.Decoding> expected = new LinkedHashMap<>();
        // (ClickHouse's no transaction is takesTransactions's, its decoding the default: the correctness audit of PR
        // #81, 2026-11-13, removed the field that repeated it)
        for (DatabaseType t : List.of(DatabaseType.H2, DatabaseType.Postgres, DatabaseType.MariaDB,
                DatabaseType.MySQL, DatabaseType.ClickHouse)) {
            expected.put(t, dflt);
        }
        // SQLite types each cell, not each column: no column of it is read by a typed getter (the audit of the
        // serving path's phase 5, 2026-12-15)
        expected.put(DatabaseType.SQLite, new DatabaseConnector.Decoding(true, false, false, false, true, true));
        // no java.time re-fetch (the drivers refuse getObject(int, LocalDateTime.class); a BC date-time is designed)
        expected.put(DatabaseType.Databricks, new DatabaseConnector.Decoding(false, false, false, false, false, true));
        expected.put(DatabaseType.Snowflake, new DatabaseConnector.Decoding(false, false, false, false, false, false));
        // a decimal's trailing zeros dropped by the driver (BIGNUMERIC '3.0' reads 3), padded back to the slot's scale
        expected.put(DatabaseType.BigQuery, new DatabaseConnector.Decoding(true, true, false, false, false, true));
        // JSON spells a non-finite double as a bare token
        expected.put(DatabaseType.DuckDB, new DatabaseConnector.Decoding(true, false, false, true, false, true));
        // a failed statement's result opens with no columns, its error on the first read
        expected.put(DatabaseType.Trino, new DatabaseConnector.Decoding(true, false, true, false, false, true));
        for (Map.Entry<DatabaseType, DatabaseConnector.Decoding> e : expected.entrySet()) {
            assertEquals(e.getValue(), Connectors.of(com.legend.planner.ConnectionPlans.type(e.getKey())).decoding(), e.getKey().toString());
        }
    }

    /** Whether the typed read asks each connector's driver a result column's type name
     *  ({@code DatabaseConnector.namesResultTypes}): every JDBC connector but PostgreSQL's, whose driver answers one
     *  by reading the catalog (the audit of the serving path's phase 5, 2026-12-15). */
    @Test
    void eachConnectorSaysWhetherItsDriverIsAskedATypesName() {
        for (DatabaseType t : List.of(DatabaseType.H2, DatabaseType.SQLite, DatabaseType.Postgres, DatabaseType.MariaDB,
                DatabaseType.MySQL, DatabaseType.ClickHouse, DatabaseType.Databricks, DatabaseType.Snowflake,
                DatabaseType.BigQuery, DatabaseType.DuckDB, DatabaseType.Trino)) {
            assertEquals(t != DatabaseType.Postgres,
                    Connectors.of(com.legend.planner.ConnectionPlans.type(t)).namesResultTypes(), t.toString());
        }
    }

    /** A column's type name is asked of the driver only where it decides how the column is read (a column reported
     *  BIGINT: whether it is a signed 64-bit integer; a timestamp, of a connector that names units), and never of a
     *  driver that answers it by a statement of its own to the database (PostgreSQL's: the audit of the serving
     *  path's phase 5, 2026-12-15, should-fix 1; until then every column of every typed read was asked). The
     *  questions the read asks are recorded on an H2 result's metadata, any driver's standing for every one. */
    @Test
    void aTypesNameIsAskedOnlyWhereItDecides_andNeverOfADriverThatAsksItsDatabase() throws Exception {
        String sql = "SELECT CAST(7 AS BIGINT) AS N, CAST(3 AS INTEGER) AS I, 'x' AS S,"
                + " TIMESTAMP '2024-01-02 10:30:00' AS TS";
        List<ExecutionPlan.Column> cols = List.of(JdbcDecodeCases.col("N", "Integer", "BIGINT"),
                JdbcDecodeCases.col("I", "Integer", "INTEGER"), JdbcDecodeCases.col("S", "String", "VARCHAR"),
                JdbcDecodeCases.col("TS", "DateTime", "TIMESTAMP"));
        DatabaseConnector.Decoding driver = new DatabaseConnector.Decoding(true, false, false, false, false, true);
        Map<String, List<Integer>> expected = new java.util.LinkedHashMap<>();
        expected.put("none", List.of(1));                    // no connector: the BIGINT's name; no unit is named
        expected.put("Postgres", List.of());                 // its driver would ask the catalog
        expected.put("DuckDB", List.of(1, 4));               // and the timestamp's, whose unit it names
        Map<String, DatabaseConnector> connectors = new java.util.LinkedHashMap<>();
        connectors.put("none", null);
        connectors.put("Postgres", PostgresConnector.INSTANCE);
        connectors.put("DuckDB", DuckDbConnector.INSTANCE);
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(
                "jdbc:h2:mem:connectors_names" + com.legend.testbackend.TestBackends.h2UrlSettings())) {
            for (Map.Entry<String, DatabaseConnector> e : connectors.entrySet()) {
                List<Integer> named = new java.util.ArrayList<>();
                List<String> calls = new java.util.ArrayList<>();
                try (java.sql.Statement st = c.createStatement(); java.sql.ResultSet real = st.executeQuery(sql)) {
                    java.sql.ResultSetMetaData md = real.getMetaData();
                    java.sql.ResultSetMetaData asked = (java.sql.ResultSetMetaData) java.lang.reflect.Proxy
                            .newProxyInstance(ConnectorsTest.class.getClassLoader(),
                                    new Class<?>[] {java.sql.ResultSetMetaData.class}, (proxy, method, args) -> {
                                        if (method.getName().equals("getColumnTypeName")) {
                                            named.add((Integer) args[0]);
                                        }
                                        try {
                                            return method.invoke(md, args);
                                        } catch (java.lang.reflect.InvocationTargetException x) {
                                            throw x.getCause();
                                        }
                                    });
                    JdbcDecode.Reader reader = new JdbcDecode.Reader(cols, cols, driver, asked, e.getValue());
                    com.legend.result.Batch.Builder filling = reader.builder(4);
                    java.sql.ResultSet rs = (java.sql.ResultSet) java.lang.reflect.Proxy.newProxyInstance(
                            ConnectorsTest.class.getClassLoader(), new Class<?>[] {java.sql.ResultSet.class},
                            (proxy, method, args) -> {
                                calls.add(method.getName());
                                try {
                                    return method.invoke(real, args);
                                } catch (java.lang.reflect.InvocationTargetException x) {
                                    throw x.getCause();
                                }
                            });
                    assertTrue(rs.next());
                    reader.fill(rs, filling);
                    com.legend.result.Batch read = filling.build();
                    assertEquals(7L, read.get(0, 0), e.getKey());
                    assertEquals(3L, read.get(0, 1), e.getKey());
                    assertEquals("x", read.get(0, 2), e.getKey());
                    assertEquals(com.legend.values.PureDateLiteral.parse("2024-01-02T10:30:00.000000000"), read.get(0, 3), e.getKey());
                }
                assertEquals(expected.get(e.getKey()), named, e.getKey());
                // the BIGINT and the INTEGER are read by the typed getter either way
                assertEquals(2, calls.stream().filter(m -> m.equals("getLong")).count(), e.getKey() + " " + calls);
            }
        }
    }

    /** A date-time that no count of nanoseconds holds is held in the unit that its database's connector names, whether its
     *  driver reads {@code java.time} or, as Snowflake's, a {@code Timestamp} alone; and a time of day has its microseconds
     *  either way. An H2 result stands for each driver's. */
    @Test
    void aDateTimeIsHeldInTheUnitItsDatabaseNames() throws Exception {
        String sql = "SELECT TS, T FROM (VALUES (1, TIMESTAMP '1600-01-01 00:00:00.000001', TIME '10:09:37.123456'),"
                + " (2, TIMESTAMP '9999-12-31 00:00:00', TIME '00:00:00'), (3, NULL, NULL)) V(K, TS, T) ORDER BY K";
        List<ExecutionPlan.Column> cols = List.of(JdbcDecodeCases.opt("TS", "DateTime", "TIMESTAMP"),
                JdbcDecodeCases.opt("T", "StrictTime", "TIME"));
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(
                "jdbc:h2:mem:connectors_units" + com.legend.testbackend.TestBackends.h2UrlSettings())) {
            for (DatabaseConnector its : List.of(DuckDbConnector.INSTANCE, PostgresConnector.INSTANCE,
                    SnowflakeConnector.INSTANCE)) {
                try (java.sql.Statement st = c.createStatement(); java.sql.ResultSet rs = st.executeQuery(sql)) {
                    JdbcDecode.Reader reader = new JdbcDecode.Reader(cols, cols, its.decoding(), rs.getMetaData(), its);
                    com.legend.result.Batch.Builder filling = reader.builder(4);
                    while (rs.next()) {
                        reader.fill(rs, filling);
                    }
                    com.legend.result.Batch read = filling.build();
                    String on = its.type().toString();
                    assertEquals(com.legend.result.Batch.Unit.MICROSECOND, read.units().get(0), on);
                    assertEquals(com.legend.values.PureDateLiteral.parse("1600-01-01T00:00:00.000001000"), read.get(0, 0), on);
                    assertEquals(com.legend.values.PureTimeLiteral.parse("10:09:37.123456"), read.get(0, 1), on);
                    assertEquals(com.legend.values.PureDateLiteral.parse("9999-12-31T00:00:00.000000000"), read.get(1, 0), on);
                    assertNull(read.get(2, 0), on);
                    assertNull(read.get(2, 1), on);
                }
            }
        }
    }

    /** A day of a month of which a database's driver gives some days for others is refused by name, as a date-time and as a
     *  date; a database whose driver misreads none answers it. */
    @Test
    void aDayThatTheDriverMayGiveForAnotherIsRefused() throws Exception {
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(
                "jdbc:h2:mem:connectors_days" + com.legend.testbackend.TestBackends.h2UrlSettings());
                java.sql.Statement st = c.createStatement()) {
            for (Map.Entry<String, ExecutionPlan.Column> cell : Map.of(
                    "TIMESTAMP '1500-03-05 10:30:00'", JdbcDecodeCases.col("V", "DateTime", "TIMESTAMP"),
                    "DATE '1582-10-20'", JdbcDecodeCases.col("V", "StrictDate", "DATE")).entrySet()) {
                List<ExecutionPlan.Column> cols = List.of(cell.getValue());
                for (DatabaseConnector its : List.of(PostgresConnector.INSTANCE, SnowflakeConnector.INSTANCE)) {
                    try (java.sql.ResultSet rs = st.executeQuery("SELECT " + cell.getKey() + " AS V")) {
                        JdbcDecode.Reader reader = new JdbcDecode.Reader(cols, cols, its.decoding(), rs.getMetaData(), its);
                        com.legend.result.Batch.Builder filling = reader.builder(1);
                        assertTrue(rs.next());
                        if (its.monthsMisread().isEmpty()) {
                            reader.fill(rs, filling);
                            assertEquals(com.legend.values.PureDateLiteral.parse(cell.getKey().contains("1500")
                                    ? "1500-03-05T10:30:00.000000000" : "1582-10-20"), filling.build().get(0, 0));
                        } else {
                            String said = assertThrows(IllegalStateException.class, () -> reader.fill(rs, filling)).getMessage();
                            assertTrue(said.startsWith("column 'V': the driver of Snowflake gives some days of 1"), said);
                        }
                    }
                }
            }
        }
    }

    /** The rows each connector's driver fetches at a time ({@code DatabaseConnector.fetchRows}), and whether it reads
     *  them only inside a transaction ({@code fetchesInTransaction}; the serving path's step 4, PR #275, whose audit
     *  asked that each be pinned, and D10, ruled 2026-12-13): MariaDB's answers read as a cursor, 1,000 rows a fetch,
     *  in autocommit; PostgreSQL's 1,000 rows a fetch inside a transaction; every other JDBC connector 0, its driver's
     *  own way, each connector's javadoc saying why. MongoDB's statements read no JDBC row, and its connector is not
     *  on this test's class path. */
    @Test
    void eachConnectorDeclaresTheRowsItsDriverFetchesAtATime() {
        Map<DatabaseType, String> expected = new LinkedHashMap<>();
        for (DatabaseType t : List.of(DatabaseType.H2, DatabaseType.SQLite, DatabaseType.MySQL,
                DatabaseType.ClickHouse, DatabaseType.Databricks, DatabaseType.Snowflake, DatabaseType.BigQuery,
                DatabaseType.DuckDB, DatabaseType.Trino)) {
            expected.put(t, "0");
        }
        expected.put(DatabaseType.MariaDB, "1000");
        expected.put(DatabaseType.Postgres, "1000 in a transaction");
        for (Map.Entry<DatabaseType, String> e : expected.entrySet()) {
            DatabaseConnector connector = Connectors.of(com.legend.planner.ConnectionPlans.type(e.getKey()));
            assertEquals(e.getValue(), connector.fetchRows() + (connector.fetchesInTransaction() ? " in a transaction"
                    : ""), e.getKey().toString());
        }
    }

    /** THE ONE RULE for a project's Data (the M1 tenets audit's finding 1, 2026-11-09): the planner plans the fill only
     *  where {@code ConnectionSpecification.platformMakes} says the platform makes the database, and exec makes it only
     *  where a connector's opening is held or named by the opener. Equal for every database type and specification a
     *  connector opens. */
    @Test
    void thePlatformMakesExactlyTheDatabasesItsConnectorsOpenAsItsOwn() {
        // every database a plan runs on: a topic store's brokers (Kafka) are none (Databases.answersQueries)
        for (DatabaseType type : QUERIED) {
            for (ConnectionSpecification spec : SPECIFICATIONS.values()) {
                com.legend.executionplan.Connection plan = com.legend.planner.ConnectionPlans.of(
                        new ConnectionDefinition(Q, "q::S", type, spec, new AuthenticationSpec.TestAuth()));
                Sessions.Opening opening;
                try {
                    opening = Connectors.of(plan.databaseType()).opening(plan);
                } catch (RuntimeException refused) {
                    continue;
                }
                boolean own = opening instanceof Sessions.Opening.Held
                        || opening instanceof Sessions.Opening.Named n && n.name() == null;
                assertEquals(own, com.legend.executionplan.ConnectionSpecification.platformMakes(plan.specification()),
                        type + " " + spec.getClass().getSimpleName() + ": " + opening);
            }
        }
    }
}
