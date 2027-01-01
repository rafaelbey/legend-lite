// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.testing.EmbeddedKerberosPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.security.auth.Subject;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A QUERY RUNS IN POSTGRES AS THE PERSON WHO SENT IT (docs/designs/2026-12-24-server-auth-delegation.md): by the
 * Kerberos ticket their request hands on, checked with the server's own key; and every request that does not show who is
 * asking is refused by name before anything is opened.
 */
class KerberosPostgresTest {

    private static final PrintStream OUT = System.out;
    private static final PrintStream ERR = System.err;
    private static final ByteArrayOutputStream SAID = new ByteArrayOutputStream();
    /** Every ticket sent. */
    private static final List<String> TICKETS = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static EmbeddedKerberosPostgres realm;
    private static Served.Carried lite;
    private static HttpClient client;
    private static Subject alice;
    private static Subject bob;

    @BeforeAll
    static void aCompany() throws Exception {
        realm = new EmbeddedKerberosPostgres(Path.of(System.getenv("TEST_TMPDIR")));
        String reader = "COALESCE(NULLIF(current_setting('role'), 'none'), session_user)";
        realm.change("CREATE ROLE alice LOGIN", "CREATE ROLE bob LOGIN", "GRANT bob TO alice",
                "CREATE TABLE deals (owner text, item text)",
                "INSERT INTO deals VALUES ('alice', 'a1'), ('alice', 'a2'), ('bob', 'b1')",
                "CREATE TABLE policed AS SELECT * FROM deals", "ALTER TABLE policed ENABLE ROW LEVEL SECURITY",
                "CREATE POLICY own ON policed USING (owner = current_user)",
                "CREATE TABLE kept (owner text, item text)",
                "CREATE VIEW slow AS SELECT p.* FROM pg_sleep(11), deals p WHERE owner = 'alice'",
                "CREATE VIEW viewed WITH (security_barrier) AS SELECT * FROM deals WHERE owner = " + reader,
                "CREATE FUNCTION theirs() RETURNS SETOF deals LANGUAGE sql SECURITY DEFINER AS $$ SELECT * FROM deals"
                        + " WHERE owner = " + reader + " $$", "CREATE VIEW called AS SELECT * FROM theirs()",
                "GRANT SELECT ON deals, policed, viewed, called, slow TO alice, bob",
                "GRANT SELECT, INSERT ON kept TO alice, bob");
        alice = EmbeddedKerberosPostgres.signIn("alice");
        bob = EmbeddedKerberosPostgres.signIn("bob");
        lite = served(realm.keytab());
        client = HttpClient.newHttpClient();
        System.setOut(new PrintStream(SAID, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(SAID, true, StandardCharsets.UTF_8));
    }

    private static Served.Carried served(String keytab) throws Exception {
        Served.Carried carried = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES,
                Transport.Listen.DEFAULT_STALL, Transport.Listen.DEFAULT_KEEP_ALIVE,
                new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(1), Duration.ofMinutes(1)),
                LegendHttpServer.BUSY_WAIT, keytab);
        carried.server().start();
        return carried;
    }

    /** No ticket in what the server printed or in what the database wrote. */
    @AfterAll
    static void nothingKept() throws Exception {
        System.setOut(OUT);
        System.setErr(ERR);
        client.close();
        lite.server().stop();
        String written = SAID.toString(StandardCharsets.UTF_8) + realm.log();
        realm.close();
        assertFalse(TICKETS.isEmpty());
        for (String ticket : TICKETS) {
            assertFalse(written.contains(ticket.substring("Negotiate ".length())), "a ticket was written");
        }
    }

    private static String ticket(Subject person) {
        return ticket(person, "HTTP", true);
    }

    private static String ticket(Subject person, String service, boolean handedOn) {
        String ticket = EmbeddedKerberosPostgres.ticket(person, service, handedOn);
        TICKETS.add(ticket);
        return ticket;
    }

    private static final String MODEL = """
            ###Relational
            Database t::DB
            (
              Table deals (owner VARCHAR(20), item VARCHAR(20))
              Table policed (owner VARCHAR(20), item VARCHAR(20))
              Table viewed (owner VARCHAR(20), item VARCHAR(20))
              Table called (owner VARCHAR(20), item VARCHAR(20))
              Table kept (owner VARCHAR(20), item VARCHAR(20))
              Table slow (owner VARCHAR(20), item VARCHAR(20))
            )
            ###Connection
            RelationalDatabaseConnection t::Conn
            {
              store: t::DB;
              type: Postgres; specification: Static { name: 'postgres'; host: 'localhost'; port: 5432; }; auth: DelegatedKerberos;
            }
            ###Runtime
            Runtime t::RT { mappings: []; connections: [ t::DB: [ db: t::Conn ] ]; }
            """;

    /** The model's connection, its words after the store. */
    private static final String SERVER = MODEL.lines().filter(l -> l.contains("type: Postgres")).findFirst().orElseThrow();

    private static HttpRequest.Builder ask(Served.Carried server, String operation, String connection, String query) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", MODEL.replace(SERVER, connection.replace("5432", String.valueOf(realm.port()))));
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson(query, false)));
        request.put("runtime", "t::RT");
        if (operation.equals("run")) {
            request.put("format", "json");
        }
        return HttpRequest.newBuilder().timeout(Duration.ofMinutes(1)).uri(URI.create("http://localhost:"
                + server.transport().port() + LiteV1Planning.API + "query/" + operation))
                .POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(request)));
    }

    private static HttpResponse<String> send(HttpRequest.Builder request, String... headers) throws Exception {
        if (headers.length > 0) {
            request.headers(headers);
        }
        HttpResponse<String> answer = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        for (String ticket : TICKETS) {
            assertFalse(answer.body().contains(ticket.substring("Negotiate ".length())), "a ticket in an answer");
        }
        return answer;
    }

    private static String items(String table) {
        return "|#>{t::DB." + table + "}#->select(~[item])->sort(ascending(~item))";
    }

    private static final String ASKED = "|#>{t::DB.deals}#->filter(d|$d.owner == currentUserId())->select(~[item])"
            + "->sort(ascending(~item))";

    private static void assertItems(HttpResponse<String> answer, String... items) {
        assertEquals(200, answer.statusCode(), answer.body());
        List<String> said = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"([ab][0-9])\"").matcher(answer.body());
        while (m.find()) {
            said.add(m.group(1));
        }
        assertEquals(List.of(items), said, answer.body());
    }

    private static long opened() throws Exception {
        return realm.log().lines().filter(l -> l.contains("connection received")).count();
    }

    private static void noSessionLeft() throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (realm.sessions() > 0) {
            assertTrue(System.nanoTime() - end < 0, "a session is left");
            Thread.sleep(20);
        }
    }

    /** One request, sent by each: the query, a view, a function and the database's own policy each give them their own
     *  rows; the plan is the same bytes and holds no name. */
    @Test
    void eachGetsTheirOwnRows() throws Exception {
        for (String query : List.of(ASKED, items("viewed"), items("called"), items("policed"))) {
            assertItems(send(ask(lite, "run", SERVER, query), "Authorization", ticket(alice)), "a1", "a2");
            noSessionLeft();
            HttpResponse<String> bobs = send(ask(lite, "run", SERVER, query), "Authorization", ticket(bob));
            assertItems(bobs, "b1");
            assertTrue(bobs.headers().firstValue("WWW-Authenticate").orElse("").startsWith("Negotiate "),
                    "the server proves itself to its caller");
            noSessionLeft();
            String plan = send(ask(lite, "plan", SERVER, query), "Authorization", ticket(alice)).body();
            assertEquals(plan, send(ask(lite, "plan", SERVER, query), "Authorization", ticket(bob)).body());
            assertFalse(plan.contains("alice") || plan.contains("bob"), plan);
        }
        assertTrue(realm.log().contains("GSS (authenticated=yes, encrypted=yes"), realm.log());
    }

    @Test
    void whatOneWritesIsWrittenAsThem() throws Exception {
        HttpResponse<String> written = send(ask(lite, "run", SERVER, "|#>{t::DB.policed}#->write(#>{t::DB.kept}#)"),
                "Authorization", ticket(bob));
        assertEquals(200, written.statusCode(), written.body());
        noSessionLeft();
        assertItems(send(ask(lite, "run", SERVER, items("kept")), "Authorization", ticket(alice)), "b1");
    }

    /** The sign-in's reads are bounded at 10 seconds, and a query's are not. */
    @Test
    void aQueryMayBeSilentForLongerThanASignIn() throws Exception {
        assertItems(send(ask(lite, "run", SERVER, items("slow")), "Authorization", ticket(alice)), "a1", "a2");
    }

    /** Requests of both at once, on the server's several threads: neither ever gets the other's rows. */
    @Test
    void bothAtOnce() throws Exception {
        List<CompletableFuture<HttpResponse<String>>> asked = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            asked.add(client.sendAsync(ask(lite, "run", SERVER, items("policed")).header("Authorization",
                    ticket(i % 2 == 0 ? alice : bob)).build(), HttpResponse.BodyHandlers.ofString()));
        }
        for (int i = 0; i < asked.size(); i++) {
            assertItems(asked.get(i).get(), i % 2 == 0 ? new String[] {"a1", "a2"} : new String[] {"b1"});
        }
        noSessionLeft();
    }

    private static void refused(HttpResponse<String> answer, String words) {
        assertEquals(401, answer.statusCode(), answer.body());
        assertEquals("signIn", ((Json.Obj) Json.parse(answer.body())).getString("kind"), answer.body());
        assertTrue(answer.body().contains(words), answer.body());
        assertTrue(answer.headers().allValues("WWW-Authenticate").contains("Negotiate"), answer.headers().toString());
    }

    @Test
    void whoeverDoesNotShowWhoTheyAreIsRefusedAndNothingIsOpened() throws Exception {
        long before = opened();
        refused(send(ask(lite, "run", SERVER, ASKED)), "carried no Kerberos ticket");
        refused(send(ask(lite, "run", SERVER, ASKED), "Authorization", "Basic YWxpY2U6cHc="), "carried no Kerberos ticket");
        refused(send(ask(lite, "run", SERVER, ASKED), "Authorization", "Negotiate bGV0IG1lIGlu"), "forged");
        refused(send(ask(lite, "run", SERVER, ASKED), "Authorization", "Negotiate ???"), "forged");
        HttpResponse<String> late = send(ask(lite, "run", SERVER, ASKED), "Authorization",
                ticket(EmbeddedKerberosPostgres.signIn("late")));
        refused(late, "ended");
        refused(late, "expired"); // Java's own word for which of them it is
        refused(send(ask(lite, "run", SERVER, ASKED), "Authorization", ticket(alice, "postgres", true)),
                "for another service");
        HttpResponse<String> kept = send(ask(lite, "run", SERVER, ASKED), "Authorization", ticket(alice, "HTTP", false));
        assertEquals(403, kept.statusCode(), kept.body());
        assertTrue(kept.body().contains("alice@LITE.TEST was not handed on"), kept.body());
        assertFalse(kept.headers().allValues("WWW-Authenticate").contains("Negotiate"), "she is not asked again");
        assertEquals(before, opened());
        String once = ticket(alice);
        assertItems(send(ask(lite, "run", SERVER, ASKED), "Authorization", once), "a1", "a2");
        before = opened();
        refused(send(ask(lite, "run", SERVER, ASKED), "Authorization", once), "sent before");
        assertEquals(before, opened());
        Served.Carried keyless = served(null);
        try {
            refused(send(ask(keyless, "run", SERVER, ASKED), "Authorization", ticket(alice)), "--kerberos-keytab");
        } finally {
            keyless.server().stop();
        }
        assertEquals(before, opened());
    }

    /** A page of another site, in the browser of someone whose ticket it attaches by itself. */
    @Test
    void anotherSitesPageIsRefusedBeforeTheTicketIsRead() throws Exception {
        long before = opened();
        for (String page : List.of("https://elsewhere.example", "null", "http://localhost.elsewhere.example")) {
            HttpResponse<String> answer = send(ask(lite, "run", SERVER, ASKED).header("Content-Type", "text/plain"),
                    "Origin", page, "Authorization", ticket(alice));
            assertEquals(403, answer.statusCode(), answer.body());
        }
        assertEquals(before, opened());
        // a page let through is never told that it may read what a ticket got
        HttpResponse<String> near = send(ask(lite, "run", SERVER, ASKED), "Origin", "http://localhost:3000",
                "Authorization", ticket(alice));
        assertEquals(200, near.statusCode());
        assertTrue(near.headers().firstValue("Access-Control-Allow-Credentials").isEmpty());
        assertEquals("Content-Type", near.headers().firstValue("Access-Control-Allow-Headers").orElseThrow());
    }

    /** What a model writes for a host or a database is that and nothing more: no setting of the driver's. */
    @Test
    void aModelSetsNothingOfTheSession() throws Exception {
        for (String name : List.of("postgres?user=bob", "postgres?options=-c%20role=bob", "postgres&user=bob",
                "postgres?gssEncMode=disable")) {
            HttpResponse<String> answer = send(ask(lite, "run", SERVER.replace("'postgres'", "'" + name + "'"), ASKED),
                    "Authorization", ticket(alice));
            assertEquals(500, answer.statusCode(), answer.body());
            assertTrue(answer.body().contains("database \\\"" + name + "\\\" does not exist"), answer.body());
        }
        long before = opened();
        String rest = "localhost:" + realm.port() + "/postgres?options=-c%20role=bob&x=";
        for (String host : List.of(rest, rest + "\\n", rest + "\\n\\n", rest + "\n\n", "localhost:1,localhost", "localhost ",
                "")) {
            HttpResponse<String> answer = send(ask(lite, "run", SERVER.replace("'localhost'", "'" + host + "'"), ASKED),
                    "Authorization", ticket(alice));
            assertEquals(400, answer.statusCode(), host + ": " + answer.body());
            assertTrue(answer.body().contains("no host's name"), answer.body());
        }
        assertEquals(before, opened());
    }

    @Test
    void aConnectionWithAPasswordIsStillRefused() throws Exception {
        HttpResponse<String> answer = send(ask(lite, "run", SERVER.replace("DelegatedKerberos;",
                "UserNamePassword { userNameVaultReference: 'U'; passwordVaultReference: 'P'; };"), ASKED));
        assertEquals(400, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("VaultUserNamePassword authentication is not implemented"), answer.body());
    }
}
