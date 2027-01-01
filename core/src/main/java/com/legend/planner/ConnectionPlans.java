// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.executionplan.AuthenticationSpec;
import com.legend.executionplan.Connection;
import com.legend.executionplan.ConnectionSpecification;
import com.legend.executionplan.DatabaseType;
import com.legend.model.ConnectionDefinition;

/**
 * THE PLAN'S CONNECTION DESCRIPTION, COPIED FROM THE MODEL'S (docs/PLAN_AS_DATA_2026_11_07.md 2.6, the design's step 7,
 * 2026-11-08): each variant to the plan's variant of the same name, field by field -- the plan holds no model type, and
 * the model depends on no plan (invariant 6j). An exhaustive switch each way: a variant the plan lacks does not compile.
 */
public final class ConnectionPlans {

    private ConnectionPlans() {
    }

    /** The plan's description of {@code d}. */
    public static Connection of(ConnectionDefinition d) {
        // a source's specification on a database's type is the model's mistake, refused by name before the copy
        com.legend.database.Databases.requireItsSpecification(d);
        return new Connection(d.qualifiedName(), d.storeName(), type(d.databaseType()), specification(d.specification()),
                authentication(d.authentication()), d.queryTimeOutInSeconds());
    }

    /** The plan's name of the model's database type (the same constant). A topic store's brokers (Kafka), a drop
     *  location (Files), a simulated source (Simulated) and a catalog of tables (Iceberg) are no database a plan runs on
     *  ({@code Databases.answersQueries}): refused by name. */
    public static DatabaseType type(ConnectionDefinition.DatabaseType t) {
        if (!com.legend.database.Databases.answersQueries(t)) {
            throw new IllegalArgumentException("a " + t + " connection is no database a plan runs on: it is where"
                    + " an ingest's rows come from, or a catalog its tables are in (docs/DEPLOYMENT_DESIGN_2026_11_14.md §8)");
        }
        return DatabaseType.valueOf(t.name());
    }

    /** The model's name of the plan's database type (the same constant). */
    public static ConnectionDefinition.DatabaseType model(DatabaseType t) {
        return ConnectionDefinition.DatabaseType.valueOf(t.name());
    }

    /** The connection of {@code deployment}'s history target as a plan has it, with the catalog its tables are in where they
     *  are in none of its own ({@link #catalog}). */
    static Connection ofHistory(com.legend.compiler.element.ModelContext ctx, String deployment) {
        com.legend.protocol.Protocol.PDeploymentTarget history = java.util.Objects.requireNonNull(ctx.findDeployment(
                deployment).orElseThrow().deployment().history());
        Connection its = of(ctx.findConnection(history.connection()).orElseThrow());
        Connection.Catalog in = catalog(ctx, history);
        return in == null ? its : its.with(in);
    }

    /** The catalog {@code history} says its tables are in, by the name its statements call it: its warehouse and where
     *  that is, which tell it from any other. Null where they are in its connection's own database. */
    static Connection.@com.legend.base.Nullable Catalog catalog(com.legend.compiler.element.ModelContext ctx,
            com.legend.protocol.Protocol.PDeploymentTarget history) {
        if (history.catalog() == null) {
            return null;
        }
        ConnectionDefinition c = ctx.findConnection(history.catalog().connection()).orElseThrow();
        com.legend.model.ConnectionSpecification.Iceberg lake =
                (com.legend.model.ConnectionSpecification.Iceberg) c.specification();
        java.net.URI at = java.net.URI.create(lake.uri());
        String name = lake.warehouse() + " at " + at.getHost() + (at.getPort() < 0 ? "" : ":" + at.getPort());
        com.legend.sql.dialect.CatalogSignIn in = java.util.Objects.requireNonNull(com.legend.database.Databases.dialect(
                ctx.findConnection(history.connection()).orElseThrow().databaseType()).signsIn(name, lake.uri(), lake.warehouse()));
        return new Connection.Catalog(name, c.qualifiedName(), lake.uri(), lake.warehouse(), authentication(c.authentication()),
                in.ways().stream().map(w -> new Connection.SignIn(w.statement(), w.values().stream().map(v -> switch (v) {
                    case ID -> Connection.SignIn.Value.id;
                    case SECRET -> Connection.SignIn.Value.secret;
                    case TOKEN -> Connection.SignIn.Value.token;
                }).toList())).toList(), in.attach());
    }

    /** What keeps {@code lake}, signed in to by {@code auth}, from being the catalog a deployment's tables are in, its
     *  {@code namespace} a schema of it; null where nothing does. */
    static @com.legend.base.Nullable String noCatalog(com.legend.model.ConnectionSpecification.Iceberg lake,
            com.legend.model.AuthenticationSpec auth, String namespace) {
        java.net.URI uri;
        try {
            uri = new java.net.URI(lake.uri());
        } catch (java.net.URISyntaxException e) {
            uri = java.net.URI.create("");
        }
        if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null) {
            return "has no address of a catalog: uri is '" + lake.uri() + "' (https://catalog.example.com/api/catalog)";
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            return "says more in its uri than a catalog's address: who signs in is its auth's";
        }
        if (lake.warehouse().strip().isEmpty()) {
            return "names no warehouse (warehouse: 'desk')";
        }
        if (!(auth instanceof com.legend.model.AuthenticationSpec.VaultUserNamePassword)) {
            return "signs in with no id and secret it names (auth: UserNamePassword { userNameVaultReference: '...';"
                    + " passwordVaultReference: '...'; })";
        }
        return namespace.indexOf('.') < 0 ? null : "has namespaces of one level, and '" + namespace + "' is of more";
    }

    private static ConnectionSpecification specification(com.legend.model.ConnectionSpecification s) {
        return switch (s) {
            case com.legend.model.ConnectionSpecification.InMemory x -> new ConnectionSpecification.InMemory();
            case com.legend.model.ConnectionSpecification.LocalFile x -> new ConnectionSpecification.LocalFile(x.path());
            case com.legend.model.ConnectionSpecification.LocalH2 x -> new ConnectionSpecification.LocalH2(x.url());
            case com.legend.model.ConnectionSpecification.EmbeddedH2 x -> new ConnectionSpecification.EmbeddedH2(
                    x.databaseName(), x.directory(), x.autoServerMode());
            case com.legend.model.ConnectionSpecification.StaticDatasource x ->
                    new ConnectionSpecification.StaticDatasource(x.host(), x.port(), x.database());
            case com.legend.model.ConnectionSpecification.Trino x -> new ConnectionSpecification.Trino(x.host(),
                    x.port(), x.catalog(), x.schema(), x.clientTags(), x.ssl());
            case com.legend.model.ConnectionSpecification.Snowflake x -> new ConnectionSpecification.Snowflake(
                    x.databaseName(), x.accountName(), x.warehouseName(), x.region(), x.accountType(), x.cloudType(),
                    x.enableQueryTags(), x.organization(), x.role());
            case com.legend.model.ConnectionSpecification.Spanner x -> new ConnectionSpecification.Spanner(
                    x.projectId(), x.instanceId(), x.databaseId());
            case com.legend.model.ConnectionSpecification.Databricks x -> new ConnectionSpecification.Databricks(
                    x.hostname(), x.port(), x.protocol(), x.httpPath());
            case com.legend.model.ConnectionSpecification.BigQuery x -> new ConnectionSpecification.BigQuery(
                    x.projectId(), x.defaultDataset());
            case com.legend.model.ConnectionSpecification.Deephaven x -> new ConnectionSpecification.Deephaven(
                    x.host(), x.port(), x.useTls());
            // a topic store's brokers: no query runs on them, so no plan carries them (the desk roadmap's B2)
            case com.legend.model.ConnectionSpecification.Kafka x -> throw new IllegalArgumentException("a Kafka"
                    + " connection (" + x.bootstrapServers() + ") is a topic store's brokers: no plan runs on it");
            case com.legend.model.ConnectionSpecification.Files x -> throw new IllegalArgumentException("a Files"
                    + " connection (" + x.location() + ") is a drop location: no plan runs on it");
            case com.legend.model.ConnectionSpecification.Simulated x -> throw new IllegalArgumentException("a Simulated"
                    + " connection (the world " + x.world() + ") is a source: no plan runs on it");
            case com.legend.model.ConnectionSpecification.Iceberg x -> throw new IllegalArgumentException("an Iceberg"
                    + " connection (" + x.warehouse() + " at " + x.uri() + ") is a catalog of tables: no plan runs on it");
        };
    }

    private static AuthenticationSpec authentication(com.legend.model.AuthenticationSpec a) {
        return switch (a) {
            case com.legend.model.AuthenticationSpec.NoAuth x -> new AuthenticationSpec.NoAuth();
            case com.legend.model.AuthenticationSpec.DefaultH2 x -> new AuthenticationSpec.DefaultH2();
            case com.legend.model.AuthenticationSpec.UsernamePassword x -> new AuthenticationSpec.UsernamePassword(
                    x.username(), x.passwordVaultRef());
            case com.legend.model.AuthenticationSpec.TestAuth x -> new AuthenticationSpec.TestAuth();
            case com.legend.model.AuthenticationSpec.DelegatedKerberos x -> new AuthenticationSpec.DelegatedKerberos(
                    x.serverPrincipal(), x.kerberosRemoteServiceName(), x.kerberosUseCanonicalHostname());
            case com.legend.model.AuthenticationSpec.VaultUserNamePassword x ->
                    new AuthenticationSpec.VaultUserNamePassword(x.baseVaultReference(), x.userNameVaultReference(),
                            x.passwordVaultReference());
            case com.legend.model.AuthenticationSpec.SnowflakePublic x -> new AuthenticationSpec.SnowflakePublic(
                    x.publicUserName(), x.privateKeyVaultReference(), x.passPhraseVaultReference());
            case com.legend.model.AuthenticationSpec.GCPApplicationDefaultCredentials x ->
                    new AuthenticationSpec.GCPApplicationDefaultCredentials();
            case com.legend.model.AuthenticationSpec.ApiToken x -> new AuthenticationSpec.ApiToken(x.apiToken());
            case com.legend.model.AuthenticationSpec.MiddleTierUserNamePassword x ->
                    new AuthenticationSpec.MiddleTierUserNamePassword(x.vaultReference());
            case com.legend.model.AuthenticationSpec.OAuth x -> new AuthenticationSpec.OAuth(x.oauthKey(),
                    x.scopeName());
            case com.legend.model.AuthenticationSpec.GcpWorkloadIdentityFederation x ->
                    new AuthenticationSpec.GcpWorkloadIdentityFederation(x.serviceAccountEmail(),
                            x.additionalGcpScopes());
            case com.legend.model.AuthenticationSpec.PreSharedKey x -> new AuthenticationSpec.PreSharedKey(
                    x.keyVaultReference());
        };
    }
}
