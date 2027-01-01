// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.testing.EmbeddedKerberosPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.security.auth.Subject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A QUERY RUNS IN POSTGRES AS A PERSON WHO HANDED NO TICKET ON (docs/designs/2026-12-24-server-auth-delegation.md, "The
 * restricted kind"): lite's own account asks MIT's login server for one in their name, and gets it for the services listed
 * for that account and no other.
 */
class KerberosRestrictedPostgresTest {

    private static final String ACCOUNT = "HTTP/localhost@LITE.TEST";

    private static EmbeddedKerberosPostgres realm;
    private static Served.Carried lite;
    private static HttpClient client;
    private static Subject alice;
    private static Subject bob;

    @BeforeAll
    static void aCompany() throws Exception {
        realm = EmbeddedKerberosPostgres.restricted(Path.of(System.getenv("TEST_TMPDIR")));
        realm.change("CREATE ROLE alice LOGIN", "CREATE ROLE bob LOGIN", "CREATE ROLE carol LOGIN",
                "CREATE TABLE policed (owner text, item text)",
                "INSERT INTO policed VALUES ('alice', 'a1'), ('alice', 'a2'), ('bob', 'b1')",
                "ALTER TABLE policed ENABLE ROW LEVEL SECURITY",
                "CREATE POLICY own ON policed USING (owner = current_user)",
                "GRANT SELECT ON policed TO alice, bob, carol");
        alice = EmbeddedKerberosPostgres.signIn("alice");
        bob = EmbeddedKerberosPostgres.signIn("bob");
        lite = served(ACCOUNT);
        client = HttpClient.newHttpClient();
    }

    @AfterAll
    static void closed() throws Exception {
        client.close();
        lite.server().stop();
        realm.close();
    }

    private static Served.Carried served(String account) throws Exception {
        Served.Carried carried = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES,
                Transport.Listen.DEFAULT_STALL, Transport.Listen.DEFAULT_KEEP_ALIVE,
                new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(1), Duration.ofMinutes(1)),
                LegendHttpServer.BUSY_WAIT, realm.keytab(), account);
        carried.server().start();
        return carried;
    }

    private static final String MODEL = """
            ###Relational
            Database t::DB ( Table policed (owner VARCHAR(20), item VARCHAR(20)) )
            ###Connection
            RelationalDatabaseConnection t::Conn
            {
              store: t::DB;
              type: Postgres; specification: Static { name: 'postgres'; host: 'localhost'; port: 5432; }; auth: DelegatedKerberos;
            }
            ###Runtime
            Runtime t::RT { mappings: []; connections: [ t::DB: [ db: t::Conn ] ]; }
            """;

    private static final String QUERY = "|#>{t::DB.policed}#->select(~[item])->sort(ascending(~item))";

    private static HttpRequest ask(Served.Carried server, String host, String ticket) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", MODEL.replace("5432", String.valueOf(realm.port())).replace("'localhost'", "'" + host + "'"));
        request.put("query", Json.parse(com.legend.door.Parse.lambdaJson(QUERY, false)));
        request.put("runtime", "t::RT");
        request.put("format", "json");
        return HttpRequest.newBuilder().timeout(Duration.ofMinutes(1)).header("Authorization", ticket)
                .uri(URI.create("http://localhost:" + server.transport().port() + LiteV1Planning.API + "query/run"))
                .POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(request))).build();
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** A ticket for lite alone. */
    private static String ticket(Subject person) {
        return EmbeddedKerberosPostgres.ticket(person, "HTTP", false);
    }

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

    private static void refused(HttpResponse<String> answer, String person, String service) {
        assertEquals(403, answer.statusCode(), answer.body());
        assertEquals("signIn", ((Json.Obj) Json.parse(answer.body())).getString("kind"), answer.body());
        assertTrue(answer.body().contains("no ticket to " + service + " in the name of " + person + "@LITE.TEST"),
                answer.body());
        // the login server's own words, and each thing they may mean: it says no more than its own number for them all
        for (String words : List.of("(13)", "is not on the list of services", "kinit -f")) {
            assertTrue(answer.body().contains(words), answer.body());
        }
        assertFalse(answer.headers().allValues("WWW-Authenticate").contains("Negotiate"), "they are not asked again");
    }

    @Test
    void eachGetsTheirOwnRowsAndHandsNothingOn() throws Exception {
        assertItems(send(ask(lite, "localhost", ticket(alice))), "a1", "a2");
        assertItems(send(ask(lite, "localhost", ticket(bob))), "b1");
        assertItems(send(ask(lite, "localhost", ticket(alice))), "a1", "a2");
        assertTrue(realm.log().contains("GSS (authenticated=yes, encrypted=yes"), realm.log());
        assertTrue(realm.log().lines().noneMatch(l -> l.contains("principal=HTTP/")), "never as lite's own account");
    }

    @Test
    void whoHandsTheirTicketOnIsServedAsBefore() throws Exception {
        assertItems(send(ask(lite, "localhost", EmbeddedKerberosPostgres.ticket(bob, "HTTP", true))), "b1");
    }

    /** A command as a query is: alice, who hands nothing on, deploys, sends a file and loads it, and what is made is hers. */
    @Test
    void aLoadRunsAsThemToo() throws Exception {
        realm.change("CREATE DATABASE hers OWNER alice");
        byte[] file = "ID\na\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String digest = java.util.HexFormat.of().formatHex(com.legend.executionplan.DataStores.sha256().digest(file));
        String model = MODEL.replace("5432", String.valueOf(realm.port())).replace("'postgres'", "'hers'") + """
                ###Lakehouse
                Ingest t::Feed Delta<CSV(parseHeader=true)> writeMode=AppendOnly [ NOTE( ID: Varchar(4)[1] ) pk=[ ID ]; ]
                Deployment t::Deployed { deploys: [ t::Feed ]; history: t::Conn; }
                """;
        String at = "http://localhost:" + lite.transport().port();
        assertEquals(200, send(HttpRequest.newBuilder().uri(URI.create(at + LegendHttpServer.FILES + digest)).header("Authorization",
                ticket(alice)).PUT(HttpRequest.BodyPublishers.ofByteArray(file)).build()).statusCode());
        HttpResponse<String> deployed = send(HttpRequest.newBuilder().uri(URI.create(at + LiteV1Planning.API + "deployment/run"))
                .header("Authorization", ticket(alice)).POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(Map.of("model",
                        model, "deployment", "t::Deployed", "command", Map.of("deploy", Map.of()))))).build());
        assertEquals(200, deployed.statusCode(), deployed.body());
        HttpResponse<String> landed = send(HttpRequest.newBuilder().uri(URI.create(at + LiteV1Planning.API + "deployment/run"))
                .header("Authorization", ticket(alice)).POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(Map.of("model",
                        model, "deployment", "t::Deployed", "command", Map.of("load", Map.of("ingest", "t::Feed", "files",
                                List.of(Map.of("dataset", "NOTE", "name", "n.csv", "size", file.length, "digest", digest)))))))).build());
        assertEquals("{\"rows\":[{\"dataset\":\"NOTE\",\"batch\":1,\"already_landed\":false,\"incoming\":1,\"inserted\":1,\"updated\":0,"
                + "\"terminated\":0}],\"next\":[]}", landed.body());
        assertEquals(List.of(List.of("alice")), realm.asked("hers", "SELECT tableowner FROM pg_tables WHERE tablename = 'note'"));
    }

    @Test
    void bothAtOnce() throws Exception {
        List<CompletableFuture<HttpResponse<String>>> asked = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            asked.add(client.sendAsync(ask(lite, "localhost", ticket(i % 2 == 0 ? alice : bob)),
                    HttpResponse.BodyHandlers.ofString()));
        }
        for (int i = 0; i < asked.size(); i++) {
            assertItems(asked.get(i).get(), i % 2 == 0 ? new String[] {"a1", "a2"} : new String[] {"b1"});
        }
    }

    /** The login server gives lite's account a ticket of 10 seconds. */
    @Test
    void theServersAccountSignsInAgain() throws Exception {
        assertItems(send(ask(lite, "localhost", ticket(bob))), "b1");
        Thread.sleep(11_000);
        assertItems(send(ask(lite, "localhost", ticket(bob))), "b1");
    }

    /** The same Postgres by a name that is not listed, a person nobody may act for, and one whose ticket is not
     *  forwardable. */
    @Test
    void whatTheLoginServerDoesNotListIsRefusedAndNothingIsOpened() throws Exception {
        long before = opened();
        refused(send(ask(lite, "127.0.0.1", ticket(alice))), "alice", "postgres/127.0.0.1");
        refused(send(ask(lite, "localhost", ticket(EmbeddedKerberosPostgres.signIn("carol")))), "carol",
                "postgres/localhost");
        refused(send(ask(lite, "localhost", ticket(realm.signInNotForwardable("alice")))), "alice", "postgres/localhost");
        assertEquals(before, opened());
    }

    private static void down(HttpResponse<String> answer, String words) {
        assertEquals(500, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("Connection refused") && answer.body().contains(words), answer.body());
        assertFalse(answer.body().contains("on the list") || answer.body().contains("kinit"), answer.body());
    }

    /** It is said as that and never as a refusal, or as anything the person should do, while lite's account is signed in
     *  and after. */
    @Test
    void aLoginServerThatIsDownIsNamed() throws Exception {
        List<String> tickets = List.of(ticket(alice), EmbeddedKerberosPostgres.ticket(alice, "HTTP", true), ticket(alice));
        long before = opened();
        realm.withNoLoginServer(() -> {
            down(send(ask(lite, "localhost", tickets.get(0))), "alice@LITE.TEST");
            down(send(ask(lite, "localhost", tickets.get(1))), "no ticket to postgres/localhost in the name of alice@LITE.TEST");
            Thread.sleep(11_000);
            down(send(ask(lite, "localhost", tickets.get(2))), "this server's own account is not signed in");
            return null;
        });
        assertEquals(before, opened());
        servedAgain();
    }

    /** lite's account signs in by itself once the login server is back. */
    private static void servedAgain() throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        HttpResponse<String> back;
        do {
            Thread.sleep(200);
            back = send(ask(lite, "localhost", ticket(alice)));
        } while (back.statusCode() != 200 && System.nanoTime() < end);
        assertItems(back, "a1", "a2");
    }

    /** A login server that takes the call and never answers holds whoever asks it for 30 seconds at the least: lite's
     *  account signs in on a thread of its own, so a request that finds it signed out is told so at once. */
    @Test
    void noRequestWaitsForTheServersOwnAccount() throws Exception {
        String ticket = ticket(alice);
        realm.withFrozenLoginServer(() -> {
            Thread.sleep(11_000);
            long asked = System.nanoTime();
            HttpResponse<String> answer = send(ask(lite, "localhost", ticket));
            long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - asked);
            assertEquals(500, answer.statusCode(), answer.body());
            assertTrue(answer.body().contains("this server's own account is not signed in"), answer.body());
            assertTrue(seconds < 20, "held for " + seconds + " seconds");
            return null;
        });
        servedAgain();
    }

    /** A ticket handed on needs no list, and a host the login server does not know is on none. */
    @Test
    void aHostTheLoginServerDoesNotKnowIsNamed() throws Exception {
        HttpResponse<String> answer = send(ask(lite, "nowhere.invalid", EmbeddedKerberosPostgres.ticket(alice, "HTTP", true)));
        assertEquals(500, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("Server not found in Kerberos database"), answer.body());
        assertItems(send(ask(lite, "127.0.0.1", EmbeddedKerberosPostgres.ticket(alice, "HTTP", true))), "a1", "a2");
    }

    @Test
    void aServerWithNoAccountAsksForNobody() throws Exception {
        Served.Carried keyed = served(null);
        try {
            HttpResponse<String> answer = send(ask(keyed, "localhost", ticket(alice)));
            assertEquals(403, answer.statusCode(), answer.body());
            assertTrue(answer.body().contains("alice@LITE.TEST was not handed on"), answer.body());
        } finally {
            keyed.server().stop();
        }
    }

    @Test
    void anAccountThatCannotSignInStartsNoServer() throws Exception {
        for (String account : List.of("HTTP/elsewhere@LITE.TEST", "alice@LITE.TEST")) {
            String said = assertThrows(IllegalArgumentException.class, () -> served(account)).getMessage();
            assertTrue(said.contains("--kerberos-principal " + account), said);
        }
        assertTrue(assertThrows(IllegalArgumentException.class, () -> KerberosKey.in(null, ACCOUNT)).getMessage()
                .contains("--kerberos-keytab"));
        Path empty = Files.createTempFile(Path.of(System.getenv("TEST_TMPDIR")), "none", ".keytab");
        assertThrows(IllegalArgumentException.class, () -> KerberosKey.in(empty.toString(), ACCOUNT));
    }
}
