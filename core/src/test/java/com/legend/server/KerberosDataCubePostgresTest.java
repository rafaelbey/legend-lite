// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.testing.EmbeddedKerberosPostgres;
import com.legend.testing.Runfile;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DATACUBE ON POSTGRES THROUGH LITE'S SERVER (docs/designs/2026-12-26-query-from-anywhere.md), as people use it: the page
 * from the server's own address, in Firefox, each query run in Postgres as the person at the browser, by their Kerberos
 * ticket. In front of both is what a company has in front of lite: one address that serves the page and hands on the rest.
 */
class KerberosDataCubePostgresTest {

    private static final String MODEL = """
            ###Pure
            Profile lake::landing { tags: [keepAtLeast]; }
            Class desk::Trade { id: Integer[1]; owner: String[1]; region: String[1]; qty: Integer[1]; }

            ###Relational
            Database desk::DB ( Table trades (id INTEGER PRIMARY KEY, owner VARCHAR(20), region VARCHAR(20), qty INTEGER) )

            ###Mapping
            Mapping desk::Mapping
            ( *desk::Trade: Relational { ~mainTable [desk::DB] trades
                id: [desk::DB] trades.id, owner: [desk::DB] trades.owner, region: [desk::DB] trades.region, qty: [desk::DB] trades.qty } )

            ###Lakehouse
            Ingest desk::Feed Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned
            [ FILL( ID: Varchar(8)[1], OWNER: Varchar(20)[1], QTY: BigInt[1] ) pk=[ ID ]; ]
            Deployment desk::OnPostgres { deploys: [ desk::Feed, desk::Desk ]; history: desk::Lake; }
            Ingest {lake::landing.keepAtLeast = '50%'} desk::Stock Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned datasetGroup=fresh
            [ STOCK( ID: Varchar(8)[1], N: BigInt[1] ) pk=[ ID ]; ]
            Ingest {lake::landing.keepAtLeast = '50%'} desk::Held autoTrigger=true datasetGroup=fresh
            [ HELD( |#I{desk::Stock.STOCK}#->latest()->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
            Deployment desk::Fresh { deploys: [ desk::Stock, desk::Held, desk::StockDesk ]; history: desk::Lake; }

            ###DataProduct
            DataProduct desk::Desk
            { title: 'Desk' accessPoints: [ tables ('Its tables') [
                mine ('Its reader\\'s own'): LH(|#I{desk::Feed.FILL}#->latest()->filter(f|$f.OWNER == currentUserId())),
                fills ('Every fill'): LH(|#I{desk::Feed.FILL}#->latest()),
                above ('The fills above a quantity'): LH(beyond: Integer[1]|#I{desk::Feed.FILL}#->latest()->filter(f|$f.QTY > $beyond)) ] ] }

            DataProduct desk::StockDesk
            { title: 'Stock' accessPoints: [ tables ('Its tables') [ now ('The stock'): LH(|#I{desk::Stock.STOCK}#->latest()) ] ] }

            ###Connection
            RelationalDatabaseConnection desk::Lake
            { store: desk::DB; type: Postgres; specification: Static { name: 'postgres'; host: 'localhost'; port: 5432; };
              auth: DelegatedKerberos; }

            ###Runtime
            Runtime desk::RT { mappings: [ desk::Mapping ]; connections: [ desk::DB: [ db: desk::Lake ] ]; }

            ###DataSpace
            DataSpace desk::Space
            { executionContexts: [ { name: 'pg'; title: 'Trades'; mapping: desk::Mapping; defaultRuntime: desk::RT; } ];
              defaultExecutionContext: 'pg'; title: 'The desk'; }
            """;

    /** What a person does in the page, and what the page then holds. */
    private static final String PERSON = """
            const [what, args, done] = arguments;
            const until = async (test, wanted) => {
              for (const end = Date.now() + 90000; ;) {
                const got = await test();
                if (got) return got;
                if (Date.now() > end) throw new Error('not ' + wanted + ': ' + document.body.innerText.slice(0, 3000));
                await new Promise((r) => setTimeout(r, 100));
              }
            };
            const label = (text) => [...document.querySelectorAll('.dc-menu-item')]
              .find((i) => i.querySelector(':scope > .dc-menu-label')?.textContent === text);
            const tiles = () => [...document.querySelectorAll('[data-tile]')].map((t) => t.dataset.tile);
            const select = async (n, text) => {
              const s = await until(() => { const it = document.querySelectorAll('.dc-picker select')[n];
                return it && !it.disabled && [...it.options].some((o) => o.textContent === text) && it; }, 'offered: ' + text);
              s.value = [...s.options].find((o) => o.textContent === text).value;
              s.dispatchEvent(new Event('change'));
            };
            const picker = async (section) => {
              await until(() => document.querySelectorAll('.dc-row').length > 0, 'the page drawn');
              (await until(() => document.querySelector('.dc-titlebar-menu'), 'started')).click();
              (await until(() => label('Data Source\\u2026'), 'a menu')).click();
              (await until(() => document.querySelector('.dc-picker-tab[data-section="' + section + '"]'), 'the picker')).click();
              await select(0, 'Desk');
            };
            // what a tile's own grid says, whatever another beside it has said
            const alertOf = (tile) => { const its = document.querySelector('[data-tile="' + tile + '"] [data-dc-cube]')?.dataset.dcCube;
              return its && document.querySelector('.dc-app-overlay[data-dc-cube="' + its + '"] .dc-alert'); };
            const rows = (tile, columns) => {
              const v = window.__dataPage.grid(tile)?.view;
              if (!v) return null;
              const of = columns.map((n) => v.rows.columns.find((c) => c.name === n));
              return Array.from({ length: v.rows.rowCount }, (_, i) => of.map((c) => String(c?.values[i])).join(' '));
            };
            const does = {
              async open(section, place, offer, columns, given = []) {
                await picker(section);
                const before = tiles();
                await select(1, place);
                (await until(() => document.querySelector('.dc-picker-row[data-offer="' + offer + '"]'), 'offered')).click();
                if (given.length > 0) {
                  const form = await until(() => document.querySelector('.dc-picker-form'), 'asked for its values');
                  given.forEach((v, i) => { form.querySelectorAll('input')[i].value = v; });
                  form.querySelector('.dc-primary').click();
                }
                await until(() => { const why = document.querySelector('.dc-picker-status.dc-failed');
                  if (why) throw new Error(why.textContent);
                  return !document.querySelector('.dc-picker'); }, 'opened');
                const tile = await until(() => tiles().find((t) => !before.includes(t)), 'on the page');
                window.__tile = tile;
                return until(() => { const why = alertOf(tile);
                  if (why) throw new Error(why.textContent);
                  return rows(tile, columns); }, 'filled');
              },
              async edit(command, columns) {
                const grid = window.__dataPage.grid(window.__tile);
                const refused = await grid.edit([command], 'a gesture');
                if (refused) throw new Error(refused);
                return rows(window.__tile, columns);
              },
              async bar() { return [window.__dataPage.grid(window.__tile).view.receipts.at(-1).where, document.body.innerText]; },
              async asks(place, opens, file, ...then) {
                if (!document.querySelector('.dc-picker')) { await picker('tables'); await select(1, place); }
                const press = async (name) => (await until(() => [...document.querySelectorAll('.dc-picker button')]
                  .find((b) => b.textContent === name && !b.disabled), 'to press: ' + name)).click();
                await press(opens);
                if (file) {
                  const given = new DataTransfer();
                  given.items.add(new File([file], 'stock.csv', { type: 'text/csv' }));
                  const input = await until(() => document.querySelector('.dc-picker-list input[type=file]'), 'a place for a file');
                  input.files = given.files;
                  input.dispatchEvent(new Event('change', { bubbles: true }));
                }
                let said;
                for (const name of then.length > 0 ? then : [undefined]) {
                  if (name) await press(name);
                  said = await until(() => { const notes = [...document.querySelectorAll('.dc-picker-list .dc-picker-note')];
                    return notes.length > 0 && !document.querySelector('.dc-picker-list [role=status]')
                      && notes.map((n) => n.firstChild.textContent); }, 'answered');
                }
                document.querySelector('.dc-picker-close').click();
                return said;
              },
              async waits(columns, wanted) {
                await until(() => JSON.stringify(rows(window.__tile, columns)) === wanted, 'reading again: ' + wanted);
                return rows(window.__tile, columns);
              },
              async unreached(section) {
                await until(() => document.querySelectorAll('.dc-row').length > 0, 'the page drawn');
                await picker(section);
                return until(() => { const list = document.querySelector('.dc-picker-list').innerText;
                  return !/^(Choose a project|Reading the project)/.test(list) && list; }, 'the project read');
              },
            };
            does[what](...JSON.parse(args)).then((a) => done(JSON.stringify(a)), (e) => done('refused: ' + (e?.message ?? e)));
            """;

    private static Path tmp;
    private static EmbeddedKerberosPostgres realm;
    private static Served.Carried lite;
    private static HttpServer address;
    private static ExecutorService hands;
    private static HttpClient client;

    @BeforeAll
    static void aCompany() throws Exception {
        tmp = Path.of(System.getenv("TEST_TMPDIR"));
        realm = new EmbeddedKerberosPostgres(tmp);
        realm.change("CREATE ROLE alice LOGIN", "CREATE ROLE bob LOGIN", "CREATE ROLE carol LOGIN",
                "CREATE TABLE trades (id integer PRIMARY KEY, owner text, region text, qty integer)",
                "INSERT INTO trades SELECT i, 'alice', CASE i % 3 WHEN 0 THEN 'EU' WHEN 1 THEN 'UK' ELSE 'US' END, i"
                        + " FROM generate_series(1, 1500) i",
                "INSERT INTO trades VALUES (2001, 'bob', 'JP', 7), (2002, 'bob', 'JP', 8)",
                "ALTER TABLE trades ENABLE ROW LEVEL SECURITY",
                "CREATE POLICY own ON trades USING (owner = current_user)", "GRANT SELECT ON trades TO alice, bob",
                "GRANT CREATE ON SCHEMA public TO alice", "GRANT CREATE ON DATABASE postgres TO alice",
                "ALTER DEFAULT PRIVILEGES FOR ROLE alice REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC");
        lite = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES, Transport.Listen.DEFAULT_STALL,
                Transport.Listen.DEFAULT_KEEP_ALIVE,
                new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(5), Duration.ofMinutes(1)),
                LegendHttpServer.BUSY_WAIT, realm.keytab());
        lite.server().start();
        client = HttpClient.newHttpClient();
        hands = Executors.newCachedThreadPool();
        address = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        address.setExecutor(hands);
        address.createContext("/", KerberosDataCubePostgresTest::answered);
        address.start();
        landed();
    }

    @AfterAll
    static void closed() throws Exception {
        address.stop(0);
        hands.shutdownNow();
        client.close();
        lite.server().stop();
        realm.close();
    }

    private static String model() {
        return MODEL.replace("5432", String.valueOf(realm.port()));
    }

    /** Alice's fills and bob's, landed by alice, who gives bob his own of them and carol every one, by the product alone. */
    private static void landed() throws Exception {
        byte[] fills = "ID,OWNER,QTY\na1,alice,10\na2,alice,20\nb1,bob,5\n".getBytes(StandardCharsets.UTF_8);
        String digest = java.util.HexFormat.of().formatHex(com.legend.executionplan.DataStores.sha256().digest(fills));
        asAlice("PUT", LegendHttpServer.FILES + digest, fills);
        for (Map<String, ?> command : List.of(Map.of("deploy", Map.of()), Map.of("load", Map.of("ingest", "desk::Feed", "files",
                List.of(Map.of("dataset", "FILL", "name", "fills.csv", "size", fills.length, "digest", digest)))))) {
            asAlice("POST", LiteV1Planning.API + "deployment/run", Json.toCompact(Map.of("model", model(), "deployment",
                    "desk::OnPostgres", "command", command)).getBytes(StandardCharsets.UTF_8));
        }
        realm.change("GRANT USAGE ON SCHEMA desk__desk TO bob, carol", "GRANT SELECT ON desk__desk.mine TO bob",
                "GRANT SELECT ON desk__desk.fills TO carol", "GRANT EXECUTE ON FUNCTION desk__desk.above(BIGINT) TO carol");
    }

    private static void asAlice(String method, String path, byte[] body) throws Exception {
        HttpResponse<String> answer = client.send(HttpRequest.newBuilder(URI.create("http://localhost:"
                + lite.transport().port() + path)).method(method, HttpRequest.BodyPublishers.ofByteArray(body)).header(
                        "Authorization", EmbeddedKerberosPostgres.ticket(EmbeddedKerberosPostgres.signIn("alice"), "HTTP",
                                true)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, answer.statusCode(), answer.body());
    }

    /** The page, its settings and its project's model; what the page asks of the API, handed on to lite as it came. */
    private static void answered(HttpExchange asked) throws IOException {
        try (asked) {
            String path = asked.getRequestURI().getPath();
            if (path.startsWith("/api/")) {
                handedOn(asked);
                return;
            }
            Path file = Runfile.property("datacube.page").getParent().getParent().resolve(path.substring(1)).normalize();
            boolean noServer = String.valueOf(asked.getRequestHeaders().getFirst("Referer")).contains("alone");
            byte[] body = switch (path) {
                case "/demo/config.json" -> Json.toCompact(Map.of("legendLite", noServer ? "" : "http://localhost:"
                        + address.getAddress().getPort(), "user", "me", "vendor", "./vendor/", "depot",
                        Map.of("sdlc", "page", "releases", "./releases/"))).getBytes(StandardCharsets.UTF_8);
                case "/demo/releases/index.json" -> Json.toCompact(Map.of("versions", List.of(Map.of("groupId", "test",
                        "artifactId", "desk", "versionId", "1.0.0", "title", "Desk", "files", List.of("desk/model.pure")))))
                        .getBytes(StandardCharsets.UTF_8);
                case "/demo/releases/desk/model.pure" -> model().getBytes(StandardCharsets.UTF_8);
                default -> Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
            };
            asked.getResponseHeaders().set("Content-Type", TYPES.getOrDefault(path.substring(path.lastIndexOf('.') + 1),
                    "text/plain"));
            asked.sendResponseHeaders(body == null ? 404 : 200, body == null || body.length == 0 ? -1 : body.length);
            if (body != null && body.length > 0) {
                asked.getResponseBody().write(body);
            }
        }
    }

    private static final Map<String, String> TYPES = Map.of("html", "text/html", "js", "text/javascript", "css", "text/css",
            "json", "application/json", "wasm", "application/wasm");

    private static void handedOn(HttpExchange asked) throws IOException {
        HttpRequest.Builder on = HttpRequest.newBuilder(URI.create("http://localhost:" + lite.transport().port()
                + asked.getRequestURI())).method(asked.getRequestMethod(), HttpRequest.BodyPublishers.ofByteArray(
                        asked.getRequestBody().readAllBytes()));
        for (String name : Set.of("Authorization", "Content-Type", "Origin")) {
            String value = asked.getRequestHeaders().getFirst(name);
            if (value != null) {
                on.header(name, value);
            }
        }
        try {
            HttpResponse<byte[]> answer = client.send(on.build(), HttpResponse.BodyHandlers.ofByteArray());
            for (String name : Set.of("WWW-Authenticate", "Content-Type")) {
                answer.headers().firstValue(name).ifPresent(v -> asked.getResponseHeaders().set(name, v));
            }
            asked.sendResponseHeaders(answer.statusCode(), answer.body().length == 0 ? -1 : answer.body().length);
            asked.getResponseBody().write(answer.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Firefox browser(String person, boolean handsOn) throws Exception {
        Map<String, Object> settings = new HashMap<>();
        settings.put("network.negotiate-auth.trusted-uris", "http://localhost");
        if (handsOn) {
            settings.put("network.negotiate-auth.delegation-uris", "http://localhost");
        }
        settings.put("network.negotiate-auth.allow-non-fqdn", true);
        settings.put("network.negotiate-auth.using-native-gsslib", false);
        settings.put("network.negotiate-auth.gsslib", realm.library().toString());
        settings.put("network.proxy.type", 0);
        return new Firefox(tmp, realm.atTheirMachine(person), settings);
    }

    private static void opened(Firefox theirs, String page) throws Exception {
        theirs.open("http://localhost:" + address.getAddress().getPort() + "/demo/index.html" + page);
    }

    private static String does(Firefox theirs, String what, Object... args) throws Exception {
        return theirs.script(PERSON, what, Json.toCompact(List.of(args)));
    }

    private static List<Json.Node> rows(String answer) {
        assertTrue(answer.startsWith("["), answer);
        return ((Json.Arr) Json.parse(answer)).items();
    }

    private static final String DEPLOYMENT = "desk::OnPostgres (Postgres, through lite's server)";
    private static final String SPACE = "The desk: Trades (Postgres, through lite's server)";

    @Test
    void eachPersonOpensAndWorksWithTheirOwnRows() throws Exception {
        try (Firefox hers = browser("alice", true)) {
            opened(hers, "");
            assertEquals("[\"a1 10\",\"a2 20\",\"b1 5\"]", does(hers, "open", "tables", DEPLOYMENT, "desk::Feed::FILL",
                    List.of("ID", "QTY")));
            assertEquals("[\"a1 10\",\"a2 20\"]", does(hers, "open", "tables", DEPLOYMENT, "desk::Desk::mine",
                    List.of("ID", "QTY")));
            assertEquals(1000, rows(does(hers, "open", "models", SPACE, "desk::Trade", List.of("id"))).size());
            String bar = does(hers, "bar");
            assertTrue(bar.startsWith("[\"Postgres, through lite's server at localhost:"), bar);
            assertTrue(bar.contains("Showing the first 1,000 of 1,500 rows"), bar);
            assertEquals("[\"1500\",\"1499\"]", Json.toCompact(rows(does(hers, "edit", Map.of("kind", "sorts", "sorts",
                    List.of(Map.of("column", "id", "direction", "desc"))), List.of("id"))).subList(0, 2)));
            // each region's sum, of all 1,500
            assertEquals(List.of("374750", "375250", "375750"), rows(does(hers, "edit", Map.of("kind", "group", "rows",
                    List.of("region")), List.of("qty"))).stream().map(n -> ((Json.Str) n).value()).sorted().toList());
        }
        try (Firefox his = browser("bob", true)) {
            opened(his, "");
            assertEquals("[\"b1 5\"]", does(his, "open", "tables", DEPLOYMENT, "desk::Desk::mine", List.of("ID", "QTY")));
            assertEquals("[\"2001 JP\",\"2002 JP\"]", does(his, "open", "models", SPACE, "desk::Trade",
                    List.of("id", "region")));
        }
        assertEquals(0, realm.sessions());
    }

    /** A person given the product and nothing else opens each kind of its access points and works with it; what it reads is
     *  closed to them. */
    @Test
    void whoIsGivenTheProductAloneOpensItAndNoneOfItsTables() throws Exception {
        List<String> shown = List.of("ID", "QTY");
        try (Firefox theirs = browser("carol", true)) {
            opened(theirs, "");
            assertEquals("[\"a1 10\",\"a2 20\",\"b1 5\"]", does(theirs, "open", "tables", DEPLOYMENT, "desk::Desk::fills", shown));
            assertEquals("[\"b1 5\",\"a1 10\",\"a2 20\"]", does(theirs, "edit", Map.of("kind", "sorts", "sorts",
                    List.of(Map.of("column", "QTY", "direction", "asc"))), shown));
            assertEquals("[\"a1 10\",\"a2 20\"]", does(theirs, "edit", Map.of("kind", "filter", "filter", Map.of("kind", "condition",
                    "column", "OWNER", "operator", "equal", "value", "alice")), shown));
            assertEquals("[\"30\"]", does(theirs, "edit", Map.of("kind", "group", "rows", List.of("OWNER")), List.of("QTY")));
            assertEquals("[\"a1 10\",\"a2 20\"]", does(theirs, "open", "tables", DEPLOYMENT, "desk::Desk::above", shown,
                    List.of("5")));
            String said = does(theirs, "open", "tables", DEPLOYMENT, "desk::Feed::FILL", shown);
            assertTrue(said.startsWith("refused: ") && said.contains("permission denied for table fill"), said);
        }
        assertEquals(0, realm.sessions());
    }

    private static String deploys(Firefox person, String deployment) throws Exception {
        return does(person, "asks", deployment, "Deploy", "").replaceAll("desk::StockDesk\\.now is deployed as the [^\"]*",
                "now is deployed");
    }

    private static final String DEPLOYED = "[\"now is deployed\",\"desk::StockDesk.refreshed is deployed as the view"
            + " desk__stockdesk.refreshed.\",\"desk::StockDesk.refreshed_from is deployed as the view desk__stockdesk.refreshed_from.\"]";

    @Test
    void aFileIsLoadedItsViewsRefreshedAndItsProductDeployed() throws Exception {
        String fresh = "desk::Fresh (Postgres, through lite's server)";
        try (Firefox hers = browser("alice", true)) {
            opened(hers, "");
            assertTrue(does(hers, "open", "tables", fresh, "desk::Stock::STOCK", List.of("ID")).contains(
                    "desk::Stock.STOCK has no table yet: deploy desk::Fresh first."));
            String none = does(hers, "open", "tables", fresh, "desk::StockDesk::now", List.of("ID"));
            assertTrue(none.contains("desk::StockDesk.now (desk__stockdesk.now) is not there as this model has it: deploy"
                    + " desk::Fresh first. The database says: "), none);
            assertEquals(DEPLOYED, deploys(hers, fresh));
            assertEquals("[\"STOCK: batch 1 landed. Rows: 4 read, 4 added, 0 changed, 0 ended.\",\"HELD: batch 1 landed. Rows: 4 read,"
                    + " 4 added, 0 changed, 0 ended.\"]", does(hers, "asks", fresh, "Load a file\u2026",
                            "ID,N\na,1\nb,2\nc,3\nd,4\n", "Load"));
            assertEquals("[\"a 1\",\"b 2\",\"c 3\",\"d 4\"]", does(hers, "waits", List.of("ID", "N"),
                    "[\"a 1\",\"b 2\",\"c 3\",\"d 4\"]"));
            assertEquals(DEPLOYED, deploys(hers, fresh));
            String few = "\"Nothing landed: the snapshot of STOCK would leave 1 of the 4 rows it has now, and its ingest keeps at"
                    + " least 50%\"";
            assertEquals("[" + few + "]", does(hers, "asks", fresh, "Load a file\u2026", "ID,N\na,1\n", "Load"));
            assertEquals("[\"HELD: batch 2 landed. Rows: 1 read, 0 added, 0 changed, 3 ended.\"]", does(hers, "asks", fresh,
                    "Load a file\u2026", "ID,N\na,1\n", "Load", "Load it anyway", "Refresh it anyway"));
        }
        try (Firefox his = browser("bob", true)) {
            opened(his, "");
            String said = does(his, "asks", fresh, "Load a file\u2026", "ID,N\na,1\nb,2\n", "Load");
            assertTrue(said.startsWith("[\"Nothing landed: ") && said.contains("permission denied"), said);
        }
        try (Firefox theirs = browser("carol", true)) {
            opened(theirs, "");
            String said = does(theirs, "open", "tables", fresh, "desk::StockDesk::now", List.of("ID"));
            assertTrue(said.contains("this account may not read desk::StockDesk.now (desk__stockdesk.now): ask for access to it."
                    + " The database says: ") && said.contains("permission denied for schema desk__stockdesk"), said);
        }
        assertEquals(List.of(List.of("1")), realm.asked("postgres", "SELECT count(*) FROM fresh.stock WHERE lake_out_id = 999999999"));
        assertEquals(0, realm.sessions());
    }

    @Test
    void whoIsNotLetInIsToldWhy() throws Exception {
        try (Firefox hers = browser("alice", false)) {
            opened(hers, "");
            String said = does(hers, "open", "models", SPACE, "desk::Trade", List.of("id"));
            assertTrue(said.startsWith("refused: ") && said.contains("alice@LITE.TEST was not handed on"), said);
        }
    }

    @Test
    void aPageWithNoServerSaysSoWherePeopleChoose() throws Exception {
        try (Firefox hers = browser("alice", true)) {
            opened(hers, "?alone");
            for (String[] of : new String[][] {{"tables", "desk::OnPostgres"}, {"models", "The desk: Trades"}}) {
                String seen = does(hers, "unreached", of[0]);
                assertTrue(seen.contains(of[1] + ": Postgres is not reached from this page: it goes through lite's server or"
                        + " lite's warehouse, and config.json names neither (legendLite, warehouse)"), seen);
                opened(hers, "?alone");
            }
        }
    }
}
