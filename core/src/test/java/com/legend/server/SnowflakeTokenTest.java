// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.executionplan.DataStores;
import com.legend.json.Json;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SNOWFLAKE THROUGH THE SERVER, AS THE PERSON WHOSE TOKEN A REQUEST CARRIES
 * (docs/designs/2026-12-26-query-from-anywhere.md, step 6): what the driver is given and nothing beside it, who is refused,
 * and that the token is said nowhere. The driver is a stand-in that refuses every sign-in; one that Snowflake takes is
 * {@code //engine-client:snowflake_server_live_test}'s.
 */
class SnowflakeTokenTest {

    private static final String SECRET = "a-persons-own-token";

    /** Snowflake's driver, as a server meets it: what each sign-in gave it, and each refused by {@code refusal}. */
    private static final class StandIn implements Driver {
        private final List<Map.Entry<String, Properties>> asked = new ArrayList<>();
        private SQLException refusal = new SQLException();

        @Override
        public Connection connect(String url, Properties info) throws SQLException {
            if (!acceptsURL(url)) {
                return null;
            }
            asked.add(Map.entry(url, info));
            throw refusal;
        }

        @Override
        public boolean acceptsURL(String url) {
            return url.startsWith("jdbc:snowflake:");
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 4;
        }

        @Override
        public int getMinorVersion() {
            return 4;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }
    }

    private static final StandIn SNOWFLAKE = new StandIn();
    private static Served.Carried lite;
    private static HttpClient client;

    @BeforeAll
    static void served() throws Exception {
        DriverManager.registerDriver(SNOWFLAKE);
        lite = Served.on(LegendHttpServer.LITE, Transport.Listen.DEFAULT_STALL, new Transport.Limits(4, 4, 64L << 20,
                Duration.ofSeconds(1), Duration.ofMinutes(1)));
        lite.server().start();
        client = HttpClient.newHttpClient();
    }

    @AfterAll
    static void closed() throws Exception {
        client.close();
        lite.server().stop();
        DriverManager.deregisterDriver(SNOWFLAKE);
    }

    private static String model(String account) {
        return """
                ###Lakehouse
                Ingest t::Trades Delta<CSV(parseHeader=true)> writeMode=AppendOnly [ TRADE( ID: Varchar(8)[1] ) pk=[ ID ]; ]
                Ingest t::Views [ SEEN( |#I{t::Trades.TRADE}# ) pk=[ ID ] writeMode=BatchMilestoned; ]
                Deployment t::On { deploys: [ t::Trades, t::Views ]; history: t::Cloud; }
                ###Relational
                Database t::DB ( )
                ###Connection
                RelationalDatabaseConnection t::Cloud
                {
                  store: t::DB; type: Snowflake;
                  specification: Snowflake { name: 'LAKE'; account: '%s'; warehouse: 'WH'; region: 'us-east-2'; cloudType: 'aws'; };
                  auth: SnowflakePublic { publicUserName: 'OWNER'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };
                }
                """.formatted(account);
    }

    private static HttpResponse<String> send(String method, String path, byte[] body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + lite.transport().port()
                + LiteV1Planning.API + path)).method(method, HttpRequest.BodyPublishers.ofByteArray(body));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> asked(String operation, Map<String, ?> request, String... headers) throws Exception {
        return send("POST", operation, Json.toCompact(request).getBytes(StandardCharsets.UTF_8), headers);
    }

    private static HttpResponse<String> query(String account, String... headers) throws Exception {
        return asked("query/run", Map.of("model", model(account), "runtime", "t::On", "format", "json", "query", Json.parse(
                com.legend.parser.SpecParser.lambdaJson("|#I{t::Trades.TRADE}#", false))), headers);
    }

    private static HttpResponse<String> refresh(String... headers) throws Exception {
        return asked("deployment/run", Map.of("model", model("acme"), "deployment", "t::On", "command", Map.of("refresh",
                Map.of("ingest", "t::Views"))), headers);
    }

    private static String[] token(String kind) {
        return new String[] {"X-Snowflake-Token", SECRET, "X-Snowflake-Token-Type", kind};
    }

    private static void refused(int status, String kind, String words, HttpResponse<String> answer) {
        assertEquals(status, answer.statusCode(), answer.body());
        Json.Obj said = Json.parseObject(answer.body());
        assertEquals(kind, said.getString("kind"), answer.body());
        assertTrue(said.getString("message").contains(words), answer.body());
        assertFalse(answer.headers().firstValue("WWW-Authenticate").isPresent(), "no browser is told to send a Kerberos ticket");
    }

    @Test
    void theDriverIsGivenTheTokenAndNobodysName() throws Exception {
        for (String kind : List.of("PROGRAMMATIC_ACCESS_TOKEN", "OAUTH")) {
            SNOWFLAKE.asked.clear();
            SNOWFLAKE.refusal = new SQLException("Programmatic access token is invalid.", "08001", 394400);
            refused(403, "signIn", "Snowflake does not take the token: Programmatic access token is invalid.", query("acme",
                    token(kind)));
            Map.Entry<String, Properties> given = SNOWFLAKE.asked.getFirst();
            assertEquals("jdbc:snowflake://acme.us-east-2.aws.snowflakecomputing.com/?allowUnderscoresInHost=true&db=LAKE"
                    + "&warehouse=WH", given.getKey());
            assertEquals(Map.of("authenticator", kind, "token", SECRET, "JDBC_QUERY_RESULT_FORMAT", "ARROW",
                    "JDBC_USE_SESSION_TIMEZONE", "true", "disablePlatformDetection", "true"), given.getValue());
        }
    }

    /** One who sends none is refused by name, and never signed in by the key the connection names. */
    @Test
    void whoeverSendsNoneIsRefusedWithNothingOpened() throws Exception {
        SNOWFLAKE.asked.clear();
        refused(403, "signIn", "this request carried no Snowflake token of theirs", query("acme"));
        assertEquals(401, refresh().statusCode());
        refused(400, "request", "one of them alone is no sign-in", query("acme", "X-Snowflake-Token", SECRET));
        refused(403, "signIn", "a token of the kind OAUTH or PROGRAMMATIC_ACCESS_TOKEN, not KEYPAIR_JWT", query("acme",
                token("KEYPAIR_JWT")));
        byte[] file = "ID\na\n".getBytes(StandardCharsets.UTF_8);
        String digest = HexFormat.of().formatHex(DataStores.sha256().digest(file));
        assertEquals(401, send("PUT", "deployment/files/" + digest, file).statusCode());
        assertEquals(400, send("PUT", "deployment/files/" + digest, file, "X-Snowflake-Token", SECRET).statusCode());
        assertEquals(200, send("PUT", "deployment/files/" + digest, file, token("OAUTH")).statusCode());
        assertEquals(List.of(), SNOWFLAKE.asked);
    }

    /** A page may send a token where a database is opened, or a file kept for its sender, and nowhere else. */
    @Test
    void aPageSendsItToTheRoutesThatNeedItAlone() throws Exception {
        for (Map.Entry<String, String> route : Map.of("query/run", ", X-Snowflake-Token, X-Snowflake-Token-Type",
                "deployment/run", ", X-Snowflake-Token, X-Snowflake-Token-Type",
                "deployment/files/ab", ", X-Snowflake-Token, X-Snowflake-Token-Type",
                "deployment/link", "", "model/check", "", "queries", "").entrySet()) {
            assertEquals("Content-Type" + route.getValue(), send("OPTIONS", route.getKey(), new byte[0], "Origin",
                    "http://localhost:3000", "Access-Control-Request-Headers", "content-type,x-other,x-snowflake-token,"
                            + "x-snowflake-token-type").headers().firstValue("Access-Control-Allow-Headers").orElseThrow(),
                    route.getKey());
        }
    }

    /** A model says the account, and may be another's: no name in it leads a person's token to a site of theirs. */
    @Test
    void aTokenGoesToSnowflakesOwnAddressAlone() throws Exception {
        SNOWFLAKE.asked.clear();
        for (String account : List.of("evil.example/?x=", "evil.example#", "evil.example:443/", "a@evil.example")) {
            HttpResponse<String> answer = query(account, token("OAUTH"));
            assertTrue(answer.statusCode() >= 400 && answer.body().contains("is no part of a Snowflake account's address"),
                    answer.body());
        }
        assertEquals(List.of(), SNOWFLAKE.asked);
    }

    /** Whatever the driver says as it fails, the token is in no answer and in nothing the server writes. */
    @Test
    void theTokenIsSaidNowhere() throws Exception {
        PrintStream out = System.out;
        PrintStream err = System.err;
        ByteArrayOutputStream written = new ByteArrayOutputStream();
        PrintStream heard = new PrintStream(written, true, StandardCharsets.UTF_8);
        StringBuilder answers = new StringBuilder();
        System.setOut(heard);
        System.setErr(heard);
        try {
            for (int code : new int[] {394400, 200001}) {
                SNOWFLAKE.refusal = new SQLException("no way in with " + SECRET, "08001", code, new IllegalStateException(SECRET));
                for (HttpResponse<String> answer : List.of(query("acme", token("OAUTH")), refresh(token("OAUTH")))) {
                    answers.append(answer.headers().map()).append(answer.body());
                }
            }
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
        assertTrue(answers.toString().contains("no way in with (the token)"), answers.toString());
        assertFalse((answers + written.toString(StandardCharsets.UTF_8)).contains(SECRET), "the token is said");
    }
}
