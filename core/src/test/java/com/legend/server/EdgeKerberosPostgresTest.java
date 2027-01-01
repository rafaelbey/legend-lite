// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LEGEND-ENGINE'S ROUTE OPENS NO DATABASE AS THE PERSON ASKING (docs/designs/2026-12-24-server-auth-delegation.md): a
 * connection that says so is refused there by name, as any connection lite does not open is, and nothing is opened.
 */
class EdgeKerberosPostgresTest {

    private static final String MODEL = """
            ###Relational
            Database asked::DB ( Table T ( ID INTEGER PRIMARY KEY ) )
            ###Connection
            RelationalDatabaseConnection asked::Conn
            {
              store: asked::DB; type: Postgres; specification: Static { name: 'none'; host: 'localhost'; port: 1; };
              auth: DelegatedKerberos;
            }
            ###Runtime
            Runtime asked::RT { mappings: []; connections: [ asked::DB: [ db: asked::Conn ] ]; }
            """;

    @Test
    void suchAConnectionIsRefusedByName() throws Exception {
        Served.Carried carried = Served.on(com.legend.edge.EdgeServer.UPSTREAM, Transport.Listen.DEFAULT_STALL,
                Transport.Limits.named(null, null, null, null, null));
        carried.server().start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            String body = "{\"clientVersion\":\"vX_X_X\",\"function\":"
                    + com.legend.edge.PureV1Routes.grammarToJsonLambda("|#>{asked::DB.T}#->select(~ID)", false).json()
                    + ",\"model\":" + Json.toCompact(Map.of("_type", "text", "code", MODEL))
                    + ",\"runtime\":{\"_type\":\"runtimePointer\",\"runtime\":\"asked::RT\"}"
                    + ",\"context\":{\"_type\":\"BaseExecutionContext\"}}";
            HttpResponse<String> answer = client.send(HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + carried.transport().port()
                            + "/api/pure/v1/execution/execute")).timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            Json.Obj said = (Json.Obj) Json.parse(answer.body());
            assertEquals(500, answer.statusCode(), answer.body());
            assertNotNull(said.getStringOr("errorType", null), answer.body());
            assertTrue(said.getString("message").contains("'asked::Conn' opens as the person asking"), answer.body());
        } finally {
            carried.server().stop();
        }
    }
}
