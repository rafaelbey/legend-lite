// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.testing.EmbeddedKerberos;
import com.legend.testing.SnowflakeExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.RSAPrivateCrtKey;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A PERSON'S KERBEROS TICKET GETS THEIR PAGE A SNOWFLAKE TOKEN, AND A COMMAND RUNS WITH IT ({@link TicketToSnowflake}): in a
 * real browser, with a stand-in for Snowflake's SQL API that checks what Snowflake says it does of a token: the user, the
 * print of the public key it knows them by, the times, and the signature by that key.
 * ({@code SnowflakeExchangeLiveTest} asks the real one.) What it cannot show: two people seeing different rows, since every
 * token is for our account's one user; and lite's server signing in to Snowflake, since the page does.
 */
class SnowflakeExchangeTest {

    private static final String ACCOUNT = "name: 'lake'; account: 'my_org-acme'; warehouse: 'wh'; region: 'us-east-2';";

    private static TicketToSnowflake way;
    private static SnowflakeExchange.TestUser user;
    private static HttpServer snowflake;
    /** The tokens Snowflake was sent, each once. */
    private static final List<String> TOKENS = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void aCompany() throws Exception {
        KeyPairGenerator keys = KeyPairGenerator.getInstance("RSA");
        keys.initialize(2048);
        user = new SnowflakeExchange.TestUser("my_org-acme", "test_user", (RSAPrivateCrtKey) keys.generateKeyPair().getPrivate());
        way = new TicketToSnowflake(Path.of(System.getenv("TEST_TMPDIR")), user);
        snowflake = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        snowflake.createContext("/api/v2/statements", asked -> {
            // what the real one was seen to answer a page of any origin, 2026-12-26
            asked.getResponseHeaders().set("Access-Control-Allow-Origin", asked.getRequestHeaders().getFirst("Origin"));
            asked.getResponseHeaders().set("Access-Control-Allow-Methods", "GET,POST");
            asked.getResponseHeaders().set("Access-Control-Allow-Headers",
                    "Authorization,Content-Type,User-Agent,Accept,X-Snowflake-Authorization-Token-Type");
            asked.getRequestBody().readAllBytes();
            String path = asked.getRequestURI().getPath();
            String said = "OPTIONS".equals(asked.getRequestMethod()) ? "" : path.endsWith("/statements")
                    ? "{\"statementHandles\":[\"last\"],\"data\":[]}"
                    : "{\"resultSetMetaData\":{\"partitionInfo\":[{}],\"rowType\":[" + described("text", "fixed", "boolean",
                            "fixed", "fixed", "fixed", "fixed") + "]},"
                            + "\"data\":[[\"TRADE\",\"1\",\"false\",\"3\",\"3\",\"0\",\"0\"]]}";
            int status = said.isEmpty() ? 204 : 200;
            if (status == 200) {
                String token = String.valueOf(asked.getRequestHeaders().getFirst("Authorization")).replaceFirst("^Bearer ", "");
                if (!"KEYPAIR_JWT".equals(asked.getRequestHeaders().getFirst("X-Snowflake-Authorization-Token-Type"))
                        || !holds(token)) {
                    status = 401;
                    said = "{\"message\":\"JWT token is invalid.\"}";
                } else if (!TOKENS.contains(token)) {
                    TOKENS.add(token);
                }
            }
            byte[] body = said.getBytes(StandardCharsets.UTF_8);
            asked.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            asked.getResponseBody().write(body);
            asked.close();
        });
        snowflake.start();
    }

    /** An answer's columns as Snowflake describes them, each by its type. */
    private static String described(String... types) {
        return Stream.of(types).map(type -> "{\"type\":\"" + type + "\",\"scale\":0}").collect(Collectors.joining(","));
    }

    @AfterAll
    static void closed() throws Exception {
        snowflake.stop(0);
        way.close();
    }

    /** What {@code token} says. */
    private static Json.Obj said(String token) {
        return (Json.Obj) Json.parse(new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                StandardCharsets.UTF_8));
    }

    private static long at(Json.Obj said, String when) {
        return Long.parseLong(Json.toCompact(said.get(when)));
    }

    /** Whether {@code token} is the user's, by the key they are known by, and for now. */
    private static boolean holds(String token) {
        try {
            String[] parts = token.split("\\.");
            String print = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(user.known().getEncoded()));
            Json.Obj said = said(token);
            long now = Instant.now().getEpochSecond();
            if (!said.getString("sub").equals(user.name()) || !said.getString("iss").equals(user.name() + ".SHA256:" + print)
                    || at(said, "iat") > now || at(said, "exp") <= now) {
                return false;
            }
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(user.known());
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
            return parts.length == 3 && signature.verify(Base64.getUrlDecoder().decode(parts[2]));
        } catch (java.security.GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    private static String standIn() {
        return "http://localhost:" + snowflake.getAddress().getPort();
    }

    @Test
    void aTicketRunsACommandOnSnowflake() throws Exception {
        List<String> before = way.exchange.given();
        TOKENS.clear();
        for (String person : List.of("alice", "bob")) {
            try (Firefox theirs = way.browser(way.company.atTheirMachine(person), 0)) {
                theirs.open(way.page("localhost"));
                String answer = way.land(theirs, standIn(), ACCOUNT, "feed");
                assertTrue(answer.contains("\"rows\":[[\"TRADE\",1,false,3,3,0,0]]"), answer);
            }
        }
        List<String> given = way.exchange.given();
        assertEquals(List.of("alice@LITE.TEST", "bob@LITE.TEST"), given.subList(before.size(), given.size()));
        assertEquals(2, TOKENS.size(), "one token a page, for all it asks");
        for (String token : TOKENS) {
            // the same user for both: our account has one
            assertEquals("MY_ORG-ACME.TEST_USER", said(token).getString("sub"));
            assertEquals(SnowflakeExchange.SECONDS, at(said(token), "exp") - at(said(token), "iat"));
        }
    }

    /** Someone signed in to nothing, and another site's page in the browser of someone who is. */
    @Test
    void whoShowsNoTicketGetsNoTokenAndNorDoesAnotherSite() throws Exception {
        List<String> before = way.exchange.given();
        Map<String, String> nobody = new HashMap<>(way.company.atTheirMachine("alice"));
        nobody.put("KRB5CCNAME", "FILE:" + System.getenv("TEST_TMPDIR") + "/no-tickets");
        try (Firefox theirs = way.browser(nobody, 0)) {
            theirs.open(way.page("localhost"));
            assertEquals("refused: the token service answered 401: send a Kerberos ticket",
                    way.land(theirs, standIn(), ACCOUNT, "feed"));
        }
        try (Firefox hers = way.browser(way.company.atTheirMachine("alice"), 0)) {
            hers.open(way.page("elsewhere.test"));
            String answer = hers.post(way.exchange.address(), "", "text/plain");
            assertTrue(answer.startsWith("TypeError"), answer);
        }
        assertEquals(before, way.exchange.given());
    }

    private static int asked(String page, String ticket) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(way.exchange.address()))
                .POST(HttpRequest.BodyPublishers.noBody()).header("Authorization", ticket);
        if (!page.isEmpty()) {
            request.header("Origin", page);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(answer.statusCode() == 200, answer.body().contains("token\""), answer.body());
            return answer.statusCode();
        }
    }

    @Test
    void aTicketIsForThisServiceAndForOnce() throws Exception {
        String page = way.page("localhost");
        javax.security.auth.Subject alice = EmbeddedKerberos.signIn("alice");
        List<String> before = way.exchange.given();
        assertEquals(401, asked(page, "Negotiate bGV0IG1lIGlu"));
        assertEquals(401, asked(page, "Basic YWxpY2U6cHc="));
        assertEquals(401, asked(page, EmbeddedKerberos.ticket(alice, EmbeddedKerberos.ANOTHER_SERVICE, false)));
        String once = EmbeddedKerberos.ticket(alice, "HTTP", false);
        assertEquals(403, asked("", once));
        assertEquals(403, asked("http://elsewhere.test", once));
        assertEquals(before, way.exchange.given());
        assertEquals(200, asked(page, once));
        assertEquals(401, asked(page, once), "sent before");
    }
}
