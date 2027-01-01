// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.testing.EmbeddedKerberosPostgres;
import com.legend.testing.Runfile;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE PROGRAMS PEOPLE CALL LITE FROM, SIGNED IN BY KERBEROS (docs/designs/2026-12-24-server-auth-delegation.md): a Python
 * script and a real browser, each on the machine of a person who signed in with {@code kinit}, get that person's own rows
 * from Postgres, and none of them hands a ticket on unless told to. ({@code KerberosPostgresTest} has the rest, its caller
 * Java's.)
 */
class KerberosCallersPostgresTest {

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

    private static final String ALICES = "[[\"a1\"],[\"a2\"]]";
    private static final String BOBS = "[[\"b1\"]]";

    private static Path tmp;
    private static EmbeddedKerberosPostgres realm;
    private static Served.Carried lite;
    private static String request;
    private static Map<String, String> alice;
    private static Map<String, String> bob;

    @BeforeAll
    static void aCompany() throws Exception {
        tmp = Path.of(System.getenv("TEST_TMPDIR"));
        realm = new EmbeddedKerberosPostgres(tmp);
        realm.change("CREATE ROLE alice LOGIN", "CREATE ROLE bob LOGIN", "CREATE TABLE policed (owner text, item text)",
                "INSERT INTO policed VALUES ('alice', 'a1'), ('alice', 'a2'), ('bob', 'b1')",
                "ALTER TABLE policed ENABLE ROW LEVEL SECURITY",
                "CREATE POLICY own ON policed USING (owner = current_user)", "GRANT SELECT ON policed TO alice, bob");
        alice = realm.atTheirMachine("alice");
        bob = realm.atTheirMachine("bob");
        lite = served(realm.keytab());
        Map<String, Object> asked = new LinkedHashMap<>();
        asked.put("model", MODEL.replace("5432", String.valueOf(realm.port())));
        asked.put("query", Json.parse(com.legend.door.Parse.lambdaJson(
                "|#>{t::DB.policed}#->select(~[item])->sort(ascending(~item))", false)));
        asked.put("runtime", "t::RT");
        asked.put("format", "json");
        request = Json.toCompact(asked);
    }

    private static Served.Carried served(String keytab) throws Exception {
        Served.Carried carried = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES,
                Transport.Listen.DEFAULT_STALL, Transport.Listen.DEFAULT_KEEP_ALIVE,
                new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(1), Duration.ofMinutes(1)),
                LegendHttpServer.BUSY_WAIT, keytab);
        carried.server().start();
        return carried;
    }

    @AfterAll
    static void closed() throws Exception {
        lite.server().stop();
        realm.close();
    }

    private static String lites(String path) {
        return "http://localhost:" + lite.transport().port() + path;
    }

    private static long opened() throws Exception {
        return realm.log().lines().filter(l -> l.contains("connection received")).count();
    }

    private static void assertRows(String rows, String answer) {
        assertTrue(answer.startsWith("200\n") && answer.contains(rows), answer);
    }

    private static void assertNotHandedOn(String answer) {
        assertTrue(answer.startsWith("403\n") && answer.contains("alice@LITE.TEST was not handed on"), answer);
    }

    /** What {@code person}'s script prints. */
    private static String script(Map<String, String> person, String handedOn) throws Exception {
        Path asked = Files.writeString(Files.createTempFile(tmp, "request", ".json"), request);
        Path said = Files.createTempFile(tmp, "script", ".log");
        ProcessBuilder b = new ProcessBuilder(Runfile.property("kerberos.caller").toString(),
                lites(LiteV1Planning.API + "query/run"), asked.toString(), handedOn).redirectErrorStream(true)
                .redirectOutput(said.toFile());
        b.environment().putAll(person);
        b.environment().put("RUNFILES_DIR", System.getenv("TEST_SRCDIR"));
        b.environment().put("NO_PROXY", "localhost");
        Process script = b.start();
        if (!script.waitFor(60, TimeUnit.SECONDS)) {
            script.destroyForcibly();
        }
        return Files.readString(said);
    }

    @Test
    void aPythonScript() throws Exception {
        assertRows(ALICES, script(alice, "handed-on"));
        assertRows(BOBS, script(bob, "handed-on"));
        long before = opened();
        assertNotHandedOn(script(alice, "kept"));
        assertEquals(before, opened());
    }

    /** A browser as a company sets it up: the sites it sends a ticket to, and those it hands one on to. */
    private static Firefox browser(Map<String, String> person, boolean handsOn) throws Exception {
        Map<String, Object> settings = new HashMap<>();
        settings.put("network.negotiate-auth.trusted-uris", "http://localhost");
        if (handsOn) {
            settings.put("network.negotiate-auth.delegation-uris", "http://localhost");
        }
        // this machine is no company's: its name has no dot, its library is the test's, and there is no proxy
        settings.put("network.negotiate-auth.allow-non-fqdn", true);
        settings.put("network.negotiate-auth.using-native-gsslib", false);
        settings.put("network.negotiate-auth.gsslib", realm.library().toString());
        settings.put("network.proxy.type", 0);
        settings.put("network.dns.localDomains", "elsewhere.test");
        // lite's own address shown as a page, not in the browser's viewer of JSON, whose pages may ask for nothing
        settings.put("devtools.jsonview.enabled", false);
        return new Firefox(tmp, person, settings);
    }

    /** A page of lite's own address, in each person's browser: the browser answers the server's 401 with their ticket by
     *  itself. */
    @Test
    void aBrowser() throws Exception {
        String run = lites(LiteV1Planning.API + "query/run");
        try (Firefox theirs = browser(alice, true)) {
            theirs.open(lites("/health"));
            assertRows(ALICES, theirs.post(run, request, "application/json"));
        }
        try (Firefox theirs = browser(bob, true)) {
            theirs.open(lites("/health"));
            assertRows(BOBS, theirs.post(run, request, "application/json"));
        }
        long before = opened();
        try (Firefox theirs = browser(alice, false)) {
            theirs.open(lites("/health"));
            assertNotHandedOn(theirs.post(run, request, "application/json"));
        }
        assertEquals(before, opened());
    }

    /** A server with no key cannot read the ticket the browser answers it with: the person is told so, and the browser asks
     *  them for nothing. */
    @Test
    void aBrowserWhoseTicketCannotBeRead() throws Exception {
        Served.Carried keyless = served(null);
        try (Firefox hers = browser(alice, true)) {
            String at = "http://localhost:" + keyless.transport().port();
            hers.open(at + "/health");
            String answer = hers.post(at + LiteV1Planning.API + "query/run", request, "application/json");
            assertTrue(answer.startsWith("401\n") && answer.contains("--kerberos-keytab"), answer);
        } finally {
            keyless.server().stop();
        }
    }

    /** Another page in alice's browser, which hands her ticket on to lite: one of another site reaches nothing, and one of
     *  her own machine, let through as it was, may not read what her ticket got. */
    @Test
    void anotherPageInTheirBrowser() throws Exception {
        HttpServer pages = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        pages.createContext("/", page -> {
            page.getResponseHeaders().set("Content-Type", "text/html");
            byte[] html = "<p>a page".getBytes(StandardCharsets.UTF_8);
            page.sendResponseHeaders(200, html.length);
            page.getResponseBody().write(html);
            page.close();
        });
        pages.start();
        String run = lites(LiteV1Planning.API + "query/run");
        try (Firefox hers = browser(alice, true)) {
            long before = opened();
            hers.open("http://elsewhere.test:" + pages.getAddress().getPort() + "/");
            String answer = hers.post(run, request, "text/plain");
            assertTrue(answer.startsWith("TypeError"), answer);
            assertEquals(before, opened(), "another site's page opened a database as her");
            hers.open("http://127.0.0.1:" + pages.getAddress().getPort() + "/");
            answer = hers.post(run, request, "text/plain");
            assertTrue(answer.startsWith("TypeError"), answer);
            assertEquals(before + 1, opened(), "her own machine's page is let through, and the refusal above was the site's");
        } finally {
            pages.stop(0);
        }
    }
}
