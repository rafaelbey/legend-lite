// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.model;

import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.ExecutionPlan.Database;
import com.legend.executionplan.ExecutionPlan.Sql;
import com.legend.executionplan.ExecutionPlan.Target;
import com.legend.executionplan.ExecutionPlan.TdsResult;
import com.legend.executionplan.PlanJson;
import com.legend.model.ConnectionDefinition.DatabaseType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The connection codec ({@link ConnectionWire}, the vocabulary's) reads back what it writes, through the lite plan
 * format: every database type, connection specification and authentication (PlanJsonTest's case until the dialect
 * program's Phase 6, 2026-10-16, when the codec had moved into the model).
 */
class ConnectionWireTest {

    private static final List<ConnectionSpecification> SPECIFICATIONS = List.of(
            new ConnectionSpecification.InMemory(),
            new ConnectionSpecification.LocalFile("/tmp/x.duckdb"),
            new ConnectionSpecification.LocalH2(null),
            new ConnectionSpecification.LocalH2("jdbc:h2:mem:x", "default\nT\nID\n1", List.of("create table T(ID INT)")),
            new ConnectionSpecification.EmbeddedH2("db", "/tmp", true),
            new ConnectionSpecification.StaticDatasource("127.0.0.1", 5432, "postgres"),
            new ConnectionSpecification.Trino("127.0.0.1", 8080, "memory", "default", null, false),
            new ConnectionSpecification.Trino("h", 443, null, null, "tag", true),
            new ConnectionSpecification.Snowflake("DB", "acct", "wh", "us-east-1", null, "aws", true, null, "ROLE"),
            new ConnectionSpecification.Spanner("p", "i", "d"),
            new ConnectionSpecification.Databricks("host", "443", "https", "/sql/1"),
            new ConnectionSpecification.BigQuery("p", "ds"),
            new ConnectionSpecification.Deephaven("dh.example", 10000, true));

    private static final List<AuthenticationSpec> AUTHENTICATIONS = List.of(
            new AuthenticationSpec.NoAuth(), new AuthenticationSpec.DefaultH2(), new AuthenticationSpec.TestAuth(),
            new AuthenticationSpec.GCPApplicationDefaultCredentials(),
            new AuthenticationSpec.UsernamePassword("u", "vault/p"),
            new AuthenticationSpec.DelegatedKerberos("svc@REALM", null, true),
            new AuthenticationSpec.VaultUserNamePassword(null, "vault/u", "vault/p"),
            new AuthenticationSpec.SnowflakePublic("u", "vault/k", "vault/pp"),
            new AuthenticationSpec.ApiToken("t"), new AuthenticationSpec.MiddleTierUserNamePassword("vault/m"),
            new AuthenticationSpec.OAuth("k", "s"),
            new AuthenticationSpec.GcpWorkloadIdentityFederation("sa@x", List.of("scope")),
            new AuthenticationSpec.PreSharedKey("vault/dh"));

    @Test
    void everyConnectionSpecificationAndAuthenticationReadsBack() {
        // every database a plan runs on: a topic store's brokers (Kafka) are none (Databases.answersQueries)
        for (DatabaseType type : java.util.Arrays.stream(DatabaseType.values())
                .filter(com.legend.database.Databases::answersQueries).toList()) {
            for (ConnectionSpecification spec : SPECIFICATIONS) {
                for (AuthenticationSpec auth : AUTHENTICATIONS) {
                    Target t = new Target(new Database.Declared(com.legend.planner.ConnectionPlans.of(new ConnectionDefinition("store::Conn", "store::DB",
                            type, spec, auth)), null), List.of(), List.of(), null, null, null);
                    // a database that is sent requests is sent each statement as its own request, and no other
                    // database's statement carries one (ExecutionPlan.Sql): the least request, its one operation
                    // exported where its first four bytes are
                    ExecutionPlan.Request request = !t.database().type().sentRequests() ? null
                            : new ExecutionPlan.Request("AAAAAAAA", List.of(new ExecutionPlan.Request.Export(0, 0, null)),
                                    1, "0".repeat(64));
                    ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                            new Sql("select 1", List.of(), t, null, List.of(), null, java.util.Map.of(), List.of(),
                                    request)));
                    assertEquals(plan, PlanJson.read(PlanJson.write(plan)), type + " / " + spec + " / " + auth);
                }
            }
        }
    }

    /** A connection's query timeout, as the model reads it from the connection's text, is carried into the plan and
     *  read back (the serving path's follow-up, ruled 2026-12-13: "1 - B yes"); one that declares none writes none. */
    @Test
    void aQueryTimeoutIsCarriedFromTheModelIntoThePlanAndReadBack() {
        String text = """
                ###Relational
                Database t::DB ( Table T ( ID INTEGER PRIMARY KEY ) )
                ###Connection
                RelationalDatabaseConnection t::Timed { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; queryTimeOutInSeconds: 42; }
                RelationalDatabaseConnection t::Plain { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                """;
        var ctx = com.legend.Compiler.compileModel(text);
        for (String name : List.of("t::Timed", "t::Plain")) {
            ConnectionDefinition d = ctx.findConnection(name).orElseThrow();
            com.legend.executionplan.Connection c = com.legend.planner.ConnectionPlans.of(d);
            assertEquals(name.equals("t::Timed") ? Long.valueOf(42) : null, c.queryTimeOutInSeconds(), name);
            Target t = new Target(new Database.Declared(c, null), List.of(), List.of(), null, null, null);
            ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                    new Sql("select 1", List.of(), t, null)));
            String json = PlanJson.write(plan);
            assertEquals(name.equals("t::Timed"), json.contains("\"queryTimeOutInSeconds\":42"), json);
            assertEquals(plan, PlanJson.read(json), name);
        }
        // an Integer, as legend-engine's grammar reads it: one past it is refused where it is written (the round 10
        // audit of #276, 2026-12-13: it had parsed, then failed the run with an overflow)
        RuntimeException tooLong = assertThrows(RuntimeException.class,
                () -> com.legend.Compiler.compileModel(text.replace("queryTimeOutInSeconds: 42;",
                        "queryTimeOutInSeconds: 2147483648;")));
        assertTrue(String.valueOf(tooLong.getMessage()).contains("queryTimeOutInSeconds out of range: 2147483648"),
                tooLong.getMessage());
    }
}
