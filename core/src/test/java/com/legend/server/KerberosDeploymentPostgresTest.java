// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.exec.DeploymentCasesCheck;
import com.legend.executionplan.DataStores;
import com.legend.json.Json;
import com.legend.testing.EmbeddedKerberosPostgres;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import javax.security.auth.Subject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A LOAD, A REFRESH AND A DEPLOY ASKED OF THE SERVER (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, step 10):
 * run in Postgres as the person who asks, by the Kerberos ticket their request hands on, with the files they sent first; the
 * runners' shared cases, and who may.
 */
class KerberosDeploymentPostgresTest {

    private static final String RUN = LiteV1Planning.API + "deployment/run";

    private static EmbeddedKerberosPostgres realm;
    private static Served.Carried lite;
    private static HttpClient client;
    private static Subject alice;
    private static Subject bob;
    private static Json.Obj fixture;
    private static int databases;

    @BeforeAll
    static void aCompany() throws Exception {
        realm = new EmbeddedKerberosPostgres(Path.of(System.getenv("TEST_TMPDIR")));
        realm.change("CREATE ROLE alice LOGIN", "CREATE ROLE bob LOGIN");
        alice = EmbeddedKerberosPostgres.signIn("alice");
        bob = EmbeddedKerberosPostgres.signIn("bob");
        lite = served(Duration.ofMinutes(1));
        client = HttpClient.newHttpClient();
        fixture = Json.parseObject(Files.readString(Runfile.property("lite.deployment.cases"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closed() throws Exception {
        client.close();
        lite.server().stop();
        realm.close();
    }

    /** A server whose runs may take {@code limit}, and which gives links to send a file to S3 by. */
    private static Served.Carried served(Duration limit) throws Exception {
        Path uploads = Files.writeString(Path.of(System.getenv("TEST_TMPDIR"), "uploads"), "bucket=b\nregion=us-east-2\n"
                + "folder=callers\naddress=@LANDING\nkeyId=its-id\nsecretKey=its-secret\n");
        Served.Carried made = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES, Transport.Listen.DEFAULT_STALL,
                Transport.Listen.DEFAULT_KEEP_ALIVE, new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(1), limit),
                LegendHttpServer.BUSY_WAIT, realm.keytab(), null, uploads.toString());
        made.server().start();
        return made;
    }

    /** An empty database of alice's own, where not everybody may call a function that she makes. */
    private static String database() throws Exception {
        String name = "d" + ++databases;
        realm.change("CREATE DATABASE " + name + " OWNER alice");
        realm.changeIn(name, "ALTER DEFAULT PRIVILEGES FOR ROLE alice REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC");
        return name;
    }

    private static String model(String connection) {
        return fixture.getString("model").replace("{CONNECTION}", connection);
    }

    private static String on(String database) {
        return model("type: Postgres; specification: Static { name: '" + database + "'; host: 'localhost'; port: "
                + realm.port() + "; }; auth: DelegatedKerberos;");
    }

    private static HttpResponse<String> send(String method, String path, byte[] body, String... headers) throws Exception {
        return send(lite, method, path, body, headers);
    }

    private static HttpResponse<String> send(Served.Carried to, String method, String path, byte[] body, String... headers)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder().timeout(Duration.ofMinutes(1)).uri(URI.create(
                "http://localhost:" + to.transport().port() + path)).method(method,
                        HttpRequest.BodyPublishers.ofByteArray(body));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String[] as(Subject person) {
        return new String[] {"Authorization", EmbeddedKerberosPostgres.ticket(person, "HTTP", true)};
    }

    private static String digest(byte[] bytes) {
        return HexFormat.of().formatHex(DataStores.sha256().digest(bytes));
    }

    private static HttpResponse<String> sendFile(byte[] bytes, String... headers) throws Exception {
        return send("PUT", LegendHttpServer.FILES + digest(bytes), bytes, headers);
    }

    private static HttpResponse<String> run(String model, String deployment, Object command, String... headers)
            throws Exception {
        return send("POST", RUN, asked(model, deployment, command), headers);
    }

    private static byte[] asked(String model, String deployment, Object command) {
        return Json.toCompact(Map.of("model", model, "deployment", deployment, "command", command)).getBytes(
                StandardCharsets.UTF_8);
    }

    private static final Map<String, Object> DEPLOY = Map.of("deploy", Map.of());

    /** {@code deployment} deployed by alice, who then owns every table that a load of it lands in. */
    private static void deployed(String model, String deployment) throws Exception {
        HttpResponse<String> made = run(model, deployment, DEPLOY, as(alice));
        assertEquals(200, made.statusCode(), made.body());
    }

    /** A load of {@code ingest} of the one file {@code bytes}, as a request says it. */
    private static Map<String, Object> load(String ingest, String dataset, byte[] bytes) {
        return Map.of("load", Map.of("ingest", ingest, "files", List.of(file(dataset, bytes))));
    }

    private static Map<String, Object> file(String dataset, byte[] bytes) {
        return Map.of("dataset", dataset, "name", "a.csv", "size", bytes.length, "digest", digest(bytes));
    }

    /** {@link #load}, sent by {@code person}, its batch saying of itself that it is {@code day}'s. */
    private static HttpResponse<String> loaded(String model, Subject person, String ingest, String dataset, byte[] bytes,
            String day) throws Exception {
        assertEquals(200, sendFile(bytes, as(person)).statusCode());
        return run(model, "feed::Deployed", Map.of("load", Map.of("ingest", ingest, "files", List.of(file(dataset, bytes)),
                "attributes", Map.of("businessDate", day))), as(person));
    }

    private static final byte[] TWO = "ID,SYMBOL,QTY,PX,AT\na,AAPL,10,,\nb,MSFT,5,,\n".getBytes(StandardCharsets.UTF_8);
    private static final Map<String, Object> TRADES = load("feed::Trades", "TRADE", TWO);

    private static void refused(int status, String words, HttpResponse<String> answer) {
        assertEquals(status, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains(words), answer.body());
    }

    @Test
    void theServerAnswersEachCaseAsJavasRunnerDoes() {
        List<Executable> each = new ArrayList<>();
        for (Json.Node n : fixture.getArr("cases").items()) {
            Json.Obj one = (Json.Obj) n;
            if (!one.has("notOn") || !Json.toCompact(one.get("notOn")).contains("Postgres")) {
                each.add(() -> answers(one));
            }
        }
        assertTrue(each.size() > 1, "the file holds cases");
        assertAll(each);
    }

    private static void answers(Json.Obj one) throws Exception {
        String database = database();
        String deployment = (one.has("deployment") ? one : fixture).getString("deployment");
        String first = DeploymentCasesCheck.deployed(one, deployment);
        if (first != null) {
            deployed(on(database), first);
        }
        for (Json.Node n : one.getArr("steps").items()) {
            Json.Obj step = (Json.Obj) n;
            String says = one.getString("name") + " -- " + step.getString("says");
            if (step.has("check")) {
                DeploymentCasesCheck.answers(step, on(database), deployment, says, (operation, request) -> {
                    HttpResponse<String> answer = send("POST", LiteV1Planning.API + operation, Json.toCompact(request)
                            .getBytes(StandardCharsets.UTF_8), as(alice));
                    assertEquals(200, answer.statusCode(), says + ": " + answer.body());
                    return answer.body();
                });
            } else {
                answers(step, asked(on(database), deployment, step.getObj("command")), says);
            }
            for (Json.Node t : step.getArr("tables").items()) {
                Json.Obj table = (Json.Obj) t;
                assertEquals(Json.toCompact(table.get("rows")), Json.toCompact(realm.asked(database, table.getString("sql"))),
                        says);
            }
        }
    }

    private static void answers(Json.Obj step, HttpResponse<String> answer, String says) {
        if (step.has("refused")) {
            // another file than the one it says is refused as it comes, before any run
            String words = Json.toCompact(step.get("command")).contains("\"handed\"")
                    ? "the bytes sent are not those of the SHA-256" : step.has("refusedOn") && step.getObj("refusedOn").has(
                            "Postgres") ? step.getObj("refusedOn").getString("Postgres") : step.getString("refused");
            assertTrue(answer.statusCode() >= 400, says + ": " + answer.body());
            assertTrue(Json.parseObject(answer.body()).getString("message").contains(words), says + ": " + answer.body());
        } else {
            assertEquals(200, answer.statusCode(), says + ": " + answer.body());
            Json.Obj landed = Json.parseObject(answer.body());
            assertEquals(Json.toCompact(step.get("answer")), cells(landed), says);
            wentOn(step.has("next") ? step.getArr("next").items() : List.of(), landed.getArr("next").items(), says);
        }
    }

    private static void wentOn(List<Json.Node> says, List<Json.Node> went, String step) {
        assertEquals(says.size(), went.size(), step + ": " + went);
        for (int i = 0; i < says.size(); i++) {
            Json.Obj said = (Json.Obj) says.get(i);
            Json.Obj did = (Json.Obj) went.get(i);
            assertEquals(said.getStringOr("name", null), did.getStringOr("name", null), step);
            if (said.has("refused")) {
                assertTrue(did.getString("failed").contains(said.getString("refused")), step + ": " + did);
            } else {
                assertEquals(Json.toCompact(said.get("answer")), cells(did), step);
            }
        }
    }

    /** The cells of an answer's rows, as the shared cases write them. */
    private static String cells(Json.Obj answer) {
        return Json.toCompact(answer.getArr("rows").items().stream().map(row -> List.copyOf(((Json.Obj) row).fields()
                .values())).toList());
    }

    /** {@code command} asked by alice, each file it delivers sent first: the answer of the first that is refused, or the
     *  run's. */
    private static HttpResponse<String> asked(String model, String deployment, Json.Obj command) throws Exception {
        if (!command.has("load")) {
            return run(model, deployment, command, as(alice));
        }
        Map<String, Object> load = new LinkedHashMap<>(command.getObj("load").fields());
        List<Object> files = new ArrayList<>();
        for (Json.Node n : command.getObj("load").getArr("files").items()) {
            Json.Obj file = (Json.Obj) n;
            byte[] bytes = file.has("text") ? file.getString("text").getBytes(StandardCharsets.UTF_8)
                    : Base64.getDecoder().decode(file.getString("base64"));
            Map<String, Object> its = new LinkedHashMap<>(Map.of("dataset", file.getString("dataset"), "name", file.getString(
                    "name"), "size", bytes.length, "digest", digest(bytes)));
            String line = DataStores.firstLine(Files.write(Path.of(System.getenv("TEST_TMPDIR"), "sent"), bytes));
            if (line != null) {
                its.put("firstLine", line);
            }
            files.add(its);
            HttpResponse<String> sent = send("PUT", LegendHttpServer.FILES + digest(bytes), file.has("handed")
                    ? file.getString("handed").getBytes(StandardCharsets.UTF_8) : bytes, as(alice));
            if (sent.statusCode() != 200) {
                return sent;
            }
        }
        load.put("files", files);
        return run(model, deployment, Map.of("load", load), as(alice));
    }

    /** What the server does for a person Postgres holds to their own rights: what alice lands is hers, and bob, who may
     *  write nothing there, is refused in Postgres's words. */
    @Test
    void eachMayWhatTheDatabaseLetsThemAlone() throws Exception {
        String database = database();
        deployed(on(database), "feed::Deployed");
        assertEquals(200, sendFile(TWO, as(alice)).statusCode());
        HttpResponse<String> landed = run(on(database), "feed::Deployed", TRADES, as(alice));
        assertEquals("{\"rows\":[{\"dataset\":\"TRADE\",\"batch\":1,\"already_landed\":false,\"incoming\":2,\"inserted\":2,"
                + "\"updated\":0,\"terminated\":0}],\"next\":[]}", landed.body());
        assertEquals(List.of(List.of("alice")), realm.asked(database, "SELECT tableowner FROM pg_tables WHERE tablename = 'trade'"));
        assertEquals(200, sendFile(TWO, as(bob)).statusCode());
        refused(422, "permission denied", run(on(database), "feed::Deployed", TRADES, as(bob)));
        refused(422, "permission denied", run(on(database), "feed::Deployed", DEPLOY, as(bob)));
        assertEquals(List.of(List.of("2")), realm.asked(database, "SELECT count(*) FROM trade"));
        assertEquals(0, realm.sessions());
    }

    /** The ordinary case: a person who may write to the tables that stand and may make none. Their load lands, and a view of it
     *  is refreshed; an ingest that nobody has deployed yet is refused by name, one they were given nothing on and a deploy in
     *  Postgres's words, and each leaves nothing. */
    @Test
    void whoeverMayMakeNoTableLoadsIntoThoseThatStand() throws Exception {
        String database = database();
        String model = on(database).replaceFirst("(Ingest feed::Trades [^\n]*)", "$1 datasetGroup=desk")
                .replaceFirst("Ingest feed::Views", "Ingest feed::Views datasetGroup=views");
        Map<String, Object> refresh = Map.of("refresh", Map.of("ingest", "feed::Views"));
        deployed(model, "feed::Deployed");
        assertEquals(200, sendFile(TWO, as(alice)).statusCode());
        assertEquals(200, run(model, "feed::Deployed", TRADES, as(alice)).statusCode());
        assertEquals(200, run(model, "feed::Deployed", refresh, as(alice)).statusCode());
        for (String schema : List.of("desk", "views")) {
            realm.changeIn(database, "GRANT USAGE ON SCHEMA " + schema + " TO bob",
                    "GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA " + schema + " TO bob");
        }
        byte[] one = "ID,SYMBOL,QTY,PX,AT\nc,AAPL,1,,\n".getBytes(StandardCharsets.UTF_8);
        assertEquals(200, sendFile(one, as(bob)).statusCode());
        HttpResponse<String> landed = run(model, "feed::Deployed", load("feed::Trades", "TRADE", one), as(bob));
        assertEquals(200, landed.statusCode(), landed.body());
        HttpResponse<String> refreshed = run(model, "feed::Deployed", refresh, as(bob));
        assertEquals(200, refreshed.statusCode(), refreshed.body());
        assertEquals(List.of(List.of("10"), List.of("11")), realm.asked(database, "SELECT qty FROM views.by_symbol WHERE symbol ="
                + " 'AAPL' ORDER BY lake_in_id"));

        String made = "SELECT n.nspname, c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relkind"
                + " IN ('r', 'v') AND n.nspname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1, 2";
        List<List<String>> before = realm.asked(database, made);
        byte[] rate = "ID,N\nr,1\n".getBytes(StandardCharsets.UTF_8);
        assertEquals(200, sendFile(rate, as(bob)).statusCode());
        refused(422, "permission denied", run(model, "feed::Deployed", load("feed::Rates", "RATE", rate), as(bob)));
        String newer = model.replaceFirst("Ingest feed::Rates ", "Ingest feed::Newer Delta<CSV(parseHeader=true)>"
                + " writeMode=AppendOnly [ NEWER( ID: Varchar(8)[1], N: BigInt[1] ); ]\nIngest feed::Rates ")
                .replaceFirst("deploys: \\[ feed::Trades,", "deploys: [ feed::Newer, feed::Trades,");
        assertEquals(200, sendFile(rate, as(bob)).statusCode());
        refused(422, "feed::Newer has no table NEWER yet: deploy feed::Deployed first", run(newer, "feed::Deployed",
                load("feed::Newer", "NEWER", rate), as(bob)));
        refused(422, "permission denied", run(model, "feed::Deployed", DEPLOY, as(bob)));
        assertEquals(before, realm.asked(database, made));
    }

    /** What a batch says of itself comes with its load, goes on to the refresh that follows where its ingest names the same
     *  class, and is held to: sent by a person who may write to the tables that stand and may make none. */
    @Test
    void whatABatchSaysOfItselfComesWithItsLoad() throws Exception {
        String database = database();
        String model = on(database);
        deployed(model, "feed::Deployed");
        assertEquals(200, loaded(model, alice, "feed::Fills", "FILL", "ID,N\na,1\n".getBytes(StandardCharsets.UTF_8),
                "2026-12-23").statusCode());
        realm.changeIn(database, "GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO bob");
        byte[] two = "ID,N\nb,2\n".getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> landed = loaded(model, bob, "feed::Fills", "FILL", two, "2026-12-24");
        assertEquals(200, landed.statusCode(), landed.body());
        assertEquals("[[\"feed::Filled\",\"FILLED\",2],[\"feed::Count\",\"COUNTED\",2]]", Json.toCompact(Json.parseObject(landed
                .body()).getArr("next").items().stream().map(n -> (Json.Obj) n).map(n -> {
                    Json.Obj row = (Json.Obj) n.getArr("rows").items().getFirst();
                    return List.of(n.get("name"), row.get("dataset"), row.get("batch"));
                }).toList()));
        String kept = "SELECT table_name, (additional_metadata -> 'batch_attributes') ->> 'businessDate' FROM batch_metadata"
                + " WHERE table_batch_id = 2 ORDER BY 1";
        String said = "[[\"counted\",null],[\"fill\",\"2026-12-24\"],[\"filled\",\"2026-12-24\"]]";
        assertEquals(said, Json.toCompact(realm.asked(database, kept)));
        refused(422, "has landed with other batch attributes", loaded(model, bob, "feed::Fills", "FILL", two, "2026-12-25"));
        refused(400, "which is no StrictDate", loaded(model, bob, "feed::Fills", "FILL", two, "24/12/2026"));
        assertEquals(said, Json.toCompact(realm.asked(database, kept)));
    }

    /** Views that wait at their barrier: the run that came to them says on what, in rows and never as a failure; asked for by
     *  hand they are refused, and land where the request ignores their barrier. All for a person who may make no table, and
     *  may do no more than read the feed they do not load. */
    @Test
    void viewsThatWaitAtTheirBarrierAreNoFailure() throws Exception {
        String database = database();
        String model = on(database).replaceFirst("(Ingest feed::Buys [^\n]*)", "$1 datasetGroup=buys")
                .replaceFirst("(Ingest feed::Sells [^\n]*)", "$1 datasetGroup=sells")
                .replaceFirst("Ingest feed::Net", "Ingest feed::Net datasetGroup=net")
                .replaceFirst("Ingest feed::Seen", "Ingest feed::Seen datasetGroup=seen");
        deployed(model, "feed::Deployed");
        assertEquals(200, loaded(model, alice, "feed::Buys", "BUY", "ID,N\na,1\n".getBytes(StandardCharsets.UTF_8),
                "2026-12-23").statusCode());
        String first = loaded(model, alice, "feed::Sells", "SELL", "ID,N\ns,1\n".getBytes(StandardCharsets.UTF_8), "2026-12-23")
                .body();
        assertTrue(first.contains("\"dataset\":\"SEEN\",\"batch\":1") && !first.contains("failed"), first);
        for (String schema : List.of("buys", "sells", "net", "seen")) {
            realm.changeIn(database, "GRANT USAGE ON SCHEMA " + schema + " TO bob", "GRANT SELECT" + (schema.equals("sells") ? ""
                    : ", INSERT, UPDATE") + " ON ALL TABLES IN SCHEMA " + schema + " TO bob");
        }
        HttpResponse<String> landed = loaded(model, bob, "feed::Buys", "BUY", "ID,N\nb,1\n".getBytes(StandardCharsets.UTF_8),
                "2026-12-24");
        assertEquals(200, landed.statusCode(), landed.body());
        String waits = "{\"dataset\":null,\"batch\":null,\"already_landed\":null,\"incoming\":null,\"inserted\":null,"
                + "\"updated\":null,\"terminated\":null,\"read\":null,\"waits_for\":\"feed::%s, saying"
                + " {\\\"businessDate\\\":\\\"2026-12-%d\\\"}\"}";
        assertEquals("[{\"name\":\"feed::Net\",\"rows\":[" + waits.formatted("Buys 2, new", 24) + "," + waits.formatted(
                "Sells 1, read already", 23) + "]},{\"name\":\"feed::Seen\",\"rows\":[{\"dataset\":\"SEEN\",\"batch\":1,"
                + "\"already_landed\":true,\"incoming\":2,\"inserted\":2,\"updated\":0,\"terminated\":0,"
                + "\"read\":\"feed::Net 1\",\"waits_for\":null}]}]", Json.toCompact(Json.parseObject(landed.body()).get("next")));
        refused(422, "the views of feed::Net wait, and none is refreshed: their barrier does not hold over the last batches of"
                + " feed::Buys and feed::Sells", run(model, "feed::Deployed", Map.of("refresh", Map.of("ingest", "feed::Net")),
                        as(bob)));
        HttpResponse<String> ignored = run(model, "feed::Deployed", Map.of("refresh", Map.of("ingest", "feed::Net", "barrier",
                "ignore")), as(bob));
        assertEquals(200, ignored.statusCode(), ignored.body());
        assertEquals(List.of(List.of("net.bought", "2", "true"), List.of("net.net", "2", "true")), realm.asked(database, "SELECT"
                + " table_name, table_batch_id, batch_source_info ->> 'barrier_ignored' FROM net.batch_metadata WHERE table_batch_id = 2"
                + " ORDER BY 1"));
    }

    /** A load past the server's time limit is stopped, and leaves nothing: here it waits for another's batch until then. */
    @Test
    void aLoadPastTheServersTimeLimitLeavesNothing() throws Exception {
        String database = database();
        deployed(on(database), "feed::Deployed");
        assertEquals(200, sendFile(TWO, as(alice)).statusCode());
        assertEquals(200, run(on(database), "feed::Deployed", TRADES, as(alice)).statusCode());
        byte[] one = "ID,SYMBOL,QTY,PX,AT\nc,AAPL,1,,\n".getBytes(StandardCharsets.UTF_8);
        CompletableFuture<Void> landing = CompletableFuture.runAsync(() -> {
            try {
                realm.changeIn(database, "DO 'BEGIN LOCK TABLE batch_lock; PERFORM pg_sleep(4); END'");
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        while (realm.asked(database, "SELECT 1 FROM pg_locks WHERE relation = 'batch_lock'::regclass AND granted").isEmpty()) {
            assertFalse(landing.isDone(), "nobody holds the lock");
            Thread.sleep(20);
        }
        Served.Carried brief = served(Duration.ofSeconds(1));
        try {
            assertEquals(200, send(brief, "PUT", LegendHttpServer.FILES + digest(one), one, as(alice)).statusCode());
            refused(504, "ran past its deadline", send(brief, "POST", RUN, asked(on(database), "feed::Deployed", load(
                    "feed::Trades", "TRADE", one)), as(alice)));
        } finally {
            brief.server().stop();
        }
        assertFalse(landing.isDone(), "the other's batch was to outlast the load");
        landing.join();
        assertEquals(0, realm.sessions());
        assertEquals(List.of(List.of("2")), realm.asked(database, "SELECT count(*) FROM trade"));
        assertEquals(200, sendFile(one, as(alice)).statusCode());
        assertEquals("{\"rows\":[{\"dataset\":\"TRADE\",\"batch\":2,\"already_landed\":false,\"incoming\":1,\"inserted\":1,"
                + "\"updated\":0,\"terminated\":0}],\"next\":[]}", run(on(database), "feed::Deployed", load("feed::Trades", "TRADE",
                        one), as(alice)).body());
    }

    /** A file is its sender's alone, serves one run, and is what its SHA-256 says. */
    @Test
    void aFileIsItsSendersForOneRun() throws Exception {
        String model = on(database());
        deployed(model, "feed::Deployed");
        assertEquals(200, sendFile(TWO, as(alice)).statusCode());
        refused(400, "the file a.csv of TRADE is not here: send it first (PUT " + LegendHttpServer.FILES + digest(TWO),
                run(model, "feed::Deployed", TRADES, as(bob)));
        assertEquals(200, run(model, "feed::Deployed", TRADES, as(alice)).statusCode());
        refused(400, "is not here: send it first", run(model, "feed::Deployed", TRADES, as(alice)));
        refused(400, "the bytes sent are not those of the SHA-256 " + "0".repeat(64), send("PUT", LegendHttpServer.FILES
                + "0".repeat(64), TWO, as(alice)));
        for (String path : List.of(LegendHttpServer.FILES + "9F", LegendHttpServer.FILES + digest(TWO) + "/x")) {
            refused(400, "a load's file is sent by PUT", send("PUT", path, TWO, as(alice)));
        }
        refused(400, "a load's file is sent by PUT", send("GET", LegendHttpServer.FILES + digest(TWO), new byte[0], as(alice)));
        refused(400, "is run by POST", send("PUT", RUN, new byte[0], as(alice)));
        refused(400, "is run by POST", send("POST", RUN + "ning", new byte[0], as(alice)));
    }

    @Test
    void whoeverDoesNotShowWhoTheyAreIsRefused() throws Exception {
        String model = on(database());
        long before = opened();
        refused(401, "a file is kept for the person who sends it", sendFile(TWO));
        refused(401, "forged", sendFile(TWO, "Authorization", "Negotiate bGV0IG1lIGlu"));
        refused(401, "carried no Kerberos ticket", run(model, "feed::Deployed", TRADES));
        refused(401, "carried no Kerberos ticket", run(model, "feed::Deployed", DEPLOY));
        // a ticket that is not handed on says who sends a file, and opens no database
        String[] kept = {"Authorization", EmbeddedKerberosPostgres.ticket(alice, "HTTP", false)};
        assertEquals(200, sendFile(TWO, kept).statusCode());
        kept[1] = EmbeddedKerberosPostgres.ticket(alice, "HTTP", false);
        refused(403, "alice@LITE.TEST was not handed on", run(model, "feed::Deployed", TRADES, kept));
        assertEquals(before, opened());
    }

    /** A link to send a file to S3 by is for a person the server knows, and for their own folder. */
    @Test
    void aLinkIsGivenToAPersonTheServerKnows() throws Exception {
        String path = LiteV1Planning.API + "deployment/link";
        byte[] asked = ("{\"name\":\"a.csv\",\"size\":" + TWO.length + ",\"digest\":\"" + digest(TWO) + "\"}").getBytes(
                StandardCharsets.UTF_8);
        for (Map.Entry<String, Subject> each : Map.of("alice", alice, "bob", bob).entrySet()) {
            HttpResponse<String> given = send("POST", path, asked, as(each.getValue()));
            assertEquals(200, given.statusCode(), given.body());
            assertTrue(Json.parseObject(given.body()).getString("address").startsWith("@LANDING/" + each.getKey() + "=40LITE.TEST/"),
                    given.body());
        }
        refused(401, "a link is given to a person the server knows", send("POST", path, asked));
        refused(400, "is asked for by POST", send("GET", path, new byte[0], as(alice)));
    }

    /** The server does nothing as itself: a deployment on a connection that opens as whoever holds a password is refused. */
    @Test
    void aDatabaseThatDoesNotOpenAsThemIsRefusedByName() throws Exception {
        long before = opened();
        String connection = "type: Postgres; specification: Static { name: 'postgres'; host: 'localhost'; port: " + realm.port()
                + "; }; auth: UserNamePassword { baseVaultReference: 'L_'; userNameVaultReference: 'U'; passwordVaultReference: 'P'; };";
        refused(400, "the server runs a command as the person asking, and connection 'feed::History' does not open as them",
                run(model(connection), "feed::Deployed", Map.of("refresh", Map.of("ingest", "feed::Views")), as(alice)));
        refused(400, "no key password", run(on("postgres"), "feed::Deployed", Map.of("deploy", Map.of("password", "x")), as(alice)));
        assertEquals(before, opened());
    }

    private static long opened() throws Exception {
        return realm.log().lines().filter(l -> l.contains("connection received")).count();
    }
}
