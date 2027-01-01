// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.json.Json;
import com.legend.protocol.PureComposer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LITE'S OWN API, v1, THE SERVER BINDING (lite's API v1 spec, docs/records/lite-api-v1-2026-11-17.md, §2-§5; the user's
 * go of 2026-11-17): each operation reached as a host reaches it, {@code /api/lite/v1/<operation>} through
 * {@link LiteV1Api#route} -- the model's ({@code model/check}, {@code model/elements}) and the query's
 * ({@code query/parse}, {@code query/print}, {@code query/type}, {@code query/plan}, {@code query/run}) -- each answering
 * what the product's own call answers, each request closed, and every refusal lite's one shape, {@code {kind, message,
 * where?, raise?}}, its status by its kind.
 */
class LiteV1PlanningTest {

    private static final String MODEL = """
            Enum demo::Tier { GOLD, SILVER }
            Class demo::Person
            {
              name: String[1];
              age: Integer[1];
              tier: demo::Tier[1];
            }
            ###Relational
            Database demo::DB ( Table PERSON ( NAME VARCHAR(100), AGE INTEGER, TIER VARCHAR(10) ) )
            ###Mapping
            Mapping demo::M
            (
              demo::Tier: EnumerationMapping TierMap
              {
                GOLD: 'G',
                SILVER: 'S'
              }
              *demo::Person: Relational
              {
                ~mainTable [demo::DB]PERSON
                name: [demo::DB]PERSON.NAME,
                age: [demo::DB]PERSON.AGE,
                tier: EnumerationMapping TierMap: [demo::DB]PERSON.TIER
              }
            )
            """;

    private static final String QUERY = "|demo::Person.all()->project(~[name: p|$p.name, age: p|$p.age])";

    /** The operation's answer, run nothing. */
    private static LiteV1Api.Answer call(String operation, Map<String, Object> request) {
        return Held.route(LiteV1Planning.API + operation, Json.toCompact(request), (q, r, values, output) -> {
            throw new AssertionError("nothing is run here");
        }, LiteV1Api.Models.COMPILED);
    }

    private static Map<String, Object> request(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], pairs[i + 1]);
        }
        return out;
    }

    private static Object lambdaOf(String text) {
        return Json.parse(com.legend.door.Parse.lambdaJson(text, false));
    }

    /** A refusal's kind, its status the kind's, and its message holding {@code words}. */
    private static Json.Obj refused(LiteV1Api.Answer a, String kind, int status, String words) {
        assertEquals(status, a.status(), a.json());
        Json.Obj error = Json.parseObject(a.json());
        assertEquals(kind, error.getString("kind"), a.json());
        assertTrue(error.getString("message").contains(words), a.json());
        // lite's shape alone: none of legend-engine's envelope (spec §3)
        assertFalse(error.has("code") || error.has("status") || error.has("errorType"), a.json());
        return error;
    }

    @Test
    @DisplayName("model/elements: the model's protocol elements, the parse door's")
    void modelElements() {
        LiteV1Api.Answer a = call("model/elements", request("model", MODEL));
        assertEquals(200, a.status(), a.json());
        assertEquals(Json.toCompact(Json.parseObject(com.legend.door.Parse.documentJson(MODEL, false)).get("elements")),
                Json.toCompact(Json.parseObject(a.json()).get("elements")));
    }

    @Test
    @DisplayName("model/elements of some kinds: those elements as the whole list has them, in its order, and no other")
    void modelElementsOfSomeKinds() {
        String model = "Enum demo::Side { BUY, SELL }\nEnum demo::Venue { NYSE }\n" + MODEL;
        List<Json.Node> all = Json.parseObject(call("model/elements", request("model", model)).json()).getArr("elements").items();
        for (List<String> kinds : List.of(List.of("Enumeration"), List.of("class", "runtime"), List.of("dataSpace"), List.<String>of())) {
            LiteV1Api.Answer a = call("model/elements", request("model", model, "kinds", kinds));
            assertEquals(200, a.status(), a.json());
            assertEquals(Json.toCompact(all.stream().filter(e -> kinds.contains(((Json.Obj) e).getString("_type"))).toList()),
                    Json.toCompact(Json.parseObject(a.json()).get("elements")), kinds.toString());
        }
        refused(call("model/elements", request("model", model, "kinds", List.of("dataspace"))), "request", 400,
                "a model has no elements of the kind 'dataspace'");
        refused(call("model/elements", request("model", model, "kinds", "class")), "request", 400,
                "the request's kinds is not a list of strings");
    }

    @Test
    @DisplayName("model/elements: a function that nests deeper than a request's JSON may")
    void modelElementsAsDeepAsAFunctionNests() {
        String deep = "function demo::deep(x: Integer[1]): Integer[1]\n{\n  abs($x)\n}\n"
                .replace("abs($x)", "abs(".repeat(100) + "$x" + ")".repeat(100));
        LiteV1Api.Answer a = call("model/elements", request("model", deep));
        assertEquals(200, a.status(), a.json());
        assertEquals(100, a.json().split("\"function\":\"abs\"", -1).length - 1);
    }

    @Test
    @DisplayName("model/check: every error in lite's shape, none when it compiles")
    void modelCheck() {
        assertEquals("{\"errors\":[]}", call("model/check", request("model", MODEL)).json());
        LiteV1Api.Answer a = call("model/check", request("model", "Class demo::Desk\n{\n  name: Strin[1];\n}\n"));
        assertEquals(200, a.status(), a.json());
        List<Json.Node> errors = Json.parseObject(a.json()).getArr("errors").items();
        assertEquals(1, errors.size(), a.json());
        Json.Obj e = (Json.Obj) errors.get(0);
        assertEquals("compile", e.getString("kind"), a.json());
        assertTrue(e.getString("message").contains("Strin"), a.json());
        assertTrue(e.has("where"), a.json());
    }

    @Test
    @DisplayName("query/parse and query/print: a query's text as its tree and back, pretty unless standard is asked")
    void parseAndPrint() {
        LiteV1Api.Answer parsed = call("query/parse", request("text", QUERY));
        assertEquals(200, parsed.status(), parsed.json());
        Json.Node query = Json.parseObject(parsed.json()).get("query");
        assertEquals(com.legend.door.Parse.lambdaJson(QUERY, false), Json.toCompact(query));
        String tree = Json.toCompact(query);
        assertEquals(PureComposer.lambda(tree, PureComposer.Style.PRETTY),
                Json.parseObject(call("query/print", request("query", query)).json()).getString("text"));
        assertEquals(PureComposer.lambda(tree, PureComposer.Style.PRETTY),
                Json.parseObject(call("query/print", request("query", query, "style", "pretty")).json()).getString("text"));
        assertEquals(PureComposer.lambda(tree, PureComposer.Style.STANDARD), Json.parseObject(call("query/print",
                request("query", query, "style", "standard")).json()).getString("text"));
    }

    @Test
    @DisplayName("query/parse keeps a number exact: an Integer past a double's 2^53, a Decimal's digits")
    void parseKeepsNumbersExact() {
        String text = "|9223372036854775807 + 0.1000000000000000000001D->toOne()->floor()";
        LiteV1Api.Answer parsed = call("query/parse", request("text", text));
        assertEquals(200, parsed.status(), parsed.json());
        assertTrue(parsed.json().contains("9223372036854775807"), parsed.json());
        assertTrue(parsed.json().contains("0.1000000000000000000001"), parsed.json());
    }

    @Test
    @DisplayName("query/parse reads lite's own grammar: an island (#Cypher{...}#) parses, as legend-engine's route does not")
    void parseReadsLitesGrammar() {
        String text = "|#Cypher{MATCH (p:Person) WHERE p.age > 30 RETURN p.name}#";
        LiteV1Api.Answer parsed = call("query/parse", request("text", text));
        assertEquals(200, parsed.status(), parsed.json());
        assertTrue(parsed.json().contains("MATCH (p:Person)"), parsed.json());
        // legend-engine's grammarToJson, the edge's, reads legend-engine's grammar: no island of lite's
        // legend-engine's grammar refuses it (its entry is the edge's door alone, J21: the parser asked here directly)
        assertThrows(RuntimeException.class, () -> com.legend.parser.SpecParser.lambdaJson(text, false));
    }

    @Test
    @DisplayName("query/type: each column's name and Pure type; an enumeration's says so")
    void queryType() {
        LiteV1Api.Answer a = call("query/type", request("model", MODEL, "query",
                lambdaOf("|demo::Person.all()->project(~[name: p|$p.name, age: p|$p.age, tier: p|$p.tier])")));
        assertEquals(200, a.status(), a.json());
        assertEquals("{\"columns\":[{\"name\":\"name\",\"type\":\"String\"},{\"name\":\"age\",\"type\":\"Integer\"},"
                + "{\"name\":\"tier\",\"type\":\"demo::Tier\",\"enumeration\":true}]}", a.json());
    }

    @Test
    @DisplayName("refusals carry their kind and the kind's status: parse, compile, request")
    void refusalsWithTheirKind() {
        Json.Obj parse = refused(call("query/parse", request("text", "|demo::Person.all()->")), "parse", 400, "");
        assertTrue(parse.has("where"), Json.toCompact(parse));
        refused(call("model/elements", request("model", "Class demo::{")), "parse", 400, "");
        refused(call("query/type", request("model", MODEL, "query",
                lambdaOf("|demo::Person.all()->project(~[x: p|$p.nope])"))), "compile", 400, "nope");
        refused(call("query/print", request("query", lambdaOf(QUERY), "style", "COMPACT")), "request", 400,
                "a query prints in the style pretty or standard, not 'COMPACT'");
        // a style refused before the query is read, as when the query was read from a tree (PR #324's audit, S1)
        refused(call("query/print", request("query", request("_type", "lambda", "body", List.of(request("_type",
                "nosuch"))), "style", "COMPACT")), "request", 400,
                "a query prints in the style pretty or standard, not 'COMPACT'");
    }

    @Test
    @DisplayName("each request is closed: a key it lacks or does not read, a value of the wrong JSON kind, refused by name")
    void closedRequests() {
        refused(call("query/parse", request("text", QUERY, "sourceInformation", false)), "request", 400,
                "a query/parse request has no key sourceInformation (it holds text)");
        refused(call("query/type", request("model", MODEL)), "request", 400,
                "a query/type request names no query (it holds model, query)");
        refused(call("model/elements", request("model", request("_type", "text", "code", MODEL))), "request", 400,
                "the request's model is not a string");
        refused(Held.route(LiteV1Planning.API + "query/parse", "[1]", (q, r, v, o) -> {
            throw new AssertionError();
        }, LiteV1Api.Models.COMPILED), "request", 400, "a query/parse request is not a JSON object");
        // a number Json.parse refuses as it reads it is refused with the request, in its words, as when the body was
        // read as a tree (PR #324's second audit, S1: the request's check passed it, and the query's reader refused it
        // as a defect, a 500)
        String body = Json.toCompact(request("model", MODEL, "query", request("_type", "lambda", "body",
                List.of(request("_type", "float", "value", 0.125)), "parameters", List.of())))
                .replace("0.125", "1e99999999999");
        String why = assertThrows(IllegalArgumentException.class, () -> Json.parse(body)).getMessage();
        refused(Held.route(LiteV1Planning.API + "query/type", body, (q, r, v, o) -> {
            throw new AssertionError();
        }, LiteV1Api.Models.COMPILED), "request", 400, "a query/type request is not a JSON object: " + why);
        // a key written twice holds its last value: a string then no string is no string, a string then a string the
        // second
        refused(Held.route(LiteV1Planning.API + "query/parse", "{\"text\":\"|1\",\"text\":1}", (q, r, v, o) -> {
            throw new AssertionError();
        }, LiteV1Api.Models.COMPILED), "request", 400, "the request's text is not a string");
        assertEquals(call("query/parse", request("text", "|2")).json(),
                (Held.route(LiteV1Planning.API + "query/parse", "{\"text\":1,\"text\":\"|1\",\"text\":\"|2\"}",
                        (q, r, v, o) -> {
                            throw new AssertionError();
                        }, LiteV1Api.Models.COMPILED)).json());
        // a model action's request lacking a key it needs (until 2026-11-17 the JSON reader's "Missing required field",
        // a defect's 500)
        refused(call("model/createClass", request()), "request", 400, "a createClass request names no project");
        refused(call("model/createDataSpace", request("project", request(), "package", "p")), "request", 400,
                "a createDataSpace request names no dataSpace");
    }

    @Test
    @DisplayName("a path that names no operation is refused by name, kind request; the old names answer no more")
    void anyOtherPath() {
        for (String old : List.of("grammar/parseLambda", "grammar/printLambda", "grammar/modelElements",
                "compilation/lambdaRelationType", "compilation/compile", "execution/plan", "execution/execute",
                "grammar/tsItem", "grammar/jsonToTs/lambda")) {
            refused(call(old, request()), "request", 400, "no such legend-lite API: /api/lite/v1/" + old);
        }
    }

    // ---- a query's plan and its run ------------------------------------------------------------------------------------

    /** A project with its own Data rows, on an in-memory DuckDB the server makes holding them (ProjectRowsTest's). */
    private static final String PARTY = """
            Class proj::Party { id: Integer[1]; name: String[1]; joined: StrictDate[1]; }
            ###Relational
            Database proj::PartyDB ( Schema PARTY ( Table PARTY (ID BIGINT PRIMARY KEY, NAME VARCHAR(200), JOINED DATE) ) )
            ###Mapping
            Mapping proj::PartyMapping
            (
              *proj::Party: Relational
              {
                ~primaryKey ([proj::PartyDB] PARTY.PARTY.ID)
                ~mainTable [proj::PartyDB] PARTY.PARTY
                id: [proj::PartyDB] PARTY.PARTY.ID,
                name: [proj::PartyDB] PARTY.PARTY.NAME,
                joined: [proj::PartyDB] PARTY.PARTY.JOINED
              }
            )
            ###Connection
            RelationalDatabaseConnection proj::Conn { store: proj::PartyDB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime proj::RT { mappings: [ proj::PartyMapping ]; connections: [ proj::PartyDB: [ db: proj::Conn ] ]; }
            ###Data
            Data proj::PartyData
            {
              Relational
              #{
                PARTY.PARTY:
                  'ID,NAME,JOINED\\n1,Meridian Capital,2021-03-04\\n9223372036854775807,Halberd Securities,2022-05-06\\n';
              }#
            }
            """;

    private static final String RUNTIME = "proj::RT";

    /** Parties from a date on, each its id, name and join date. */
    private static final String SINCE = "{since: StrictDate[1]|proj::Party.all()->filter(p|$p.joined >= $since)"
            + "->project(~[id: p|$p.id, name: p|$p.name, joined: p|$p.joined])->sort(~id->ascending())"
            + "->from(proj::PartyMapping, proj::RT)}";

    /** Parties up to an id. */
    private static final String UP_TO = "{n: Integer[1]|proj::Party.all()->filter(p|$p.id <= $n)"
            + "->project(~[id: p|$p.id])->sort(~id->ascending())->from(proj::PartyMapping, proj::RT)}";

    /** The operation's answer, its run the server's product door over its project databases. */
    private static LiteV1Api.Answer run(String operation, Map<String, Object> request) {
        return Held.route(LiteV1Planning.API + operation, Json.toCompact(request),
                ConnectionResolver.liteRunner(null), LiteV1Api.Models.COMPILED);
    }

    @Test
    @DisplayName("query/plan: lite's plan, data, planned and not run -- the plan query/run runs, as a host takes it; no runtime given, the query's own")
    void queryPlan() {
        LiteV1Api.Answer a = run("query/plan", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME));
        assertEquals(200, a.status(), a.json());
        com.legend.TypedQuery typed = com.legend.Compiler.query(com.legend.Compiler.compileModel(PARTY),
                com.legend.protocol.ProtocolReader.lambda(com.legend.door.Parse.lambdaJson(SINCE, false)));
        assertEquals(com.legend.executionplan.PlanJson.write(com.legend.planner.HostPlans.of(typed.projectPlan(RUNTIME), typed, RUNTIME)),
                Json.toCompact(Json.parseObject(a.json()).get("plan")));
        // the parameter is the plan's, bound when it runs: declared, never written into the statement
        assertTrue(a.json().contains("\"since\""), a.json());
        assertFalse(a.json().contains("2022-01-01"), a.json());
        LiteV1Api.Answer itsOwn = run("query/plan", request("model", PARTY, "query", lambdaOf(SINCE)));
        assertEquals(a.json(), itsOwn.json());
        String placeless = SINCE.replace("->from(proj::PartyMapping, proj::RT)", "->withMapping(proj::PartyMapping)");
        assertTrue(run("query/plan", request("model", PARTY, "query", lambdaOf(placeless))).json()
                .contains(com.legend.Compiler.NO_RUNTIME));
    }

    @Test
    @DisplayName("query/run: the plan run with its parameter bound at run, answered as lite's typed rows")
    void queryRun() {
        LiteV1Api.Answer a = run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "format", "json", "params", request("since", "2022-01-01")));
        assertEquals(200, a.status(), a.json());
        Json.Obj answer = Json.parseObject(a.json());
        assertEquals("RELATION", answer.getString("shape"));
        assertEquals("[{\"name\":\"id\",\"type\":\"Integer\"},{\"name\":\"name\",\"type\":\"String\"},"
                + "{\"name\":\"joined\",\"type\":\"StrictDate\"}]", Json.toCompact(answer.get("columns")));
        // one party from 2022 on: an Integer an exact JSON number (2^63-1, spec §4), a text, a date's text
        assertEquals("[[9223372036854775807,\"Halberd Securities\",\"2022-05-06\"]]", Json.toCompact(answer.get("rows")));
        assertFalse(answer.has("sql"), a.json());
        // another value, the same plan: both parties
        LiteV1Api.Answer both = run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2020-01-01"), "format", "json"));
        assertEquals(200, both.status(), both.json());
        assertEquals(2, Json.parseObject(both.json()).getArr("rows").items().size(), both.json());
        // every answer is one run's, and says which (census C35, 2026-12-03): the run's id in a header, one per run
        java.util.UUID first = java.util.UUID.fromString(a.headers().get(LiteV1Planning.EXECUTION_HEADER));
        java.util.UUID second = java.util.UUID.fromString(both.headers().get(LiteV1Planning.EXECUTION_HEADER));
        assertNotEquals(first, second, "each run its own id");
        LiteV1Api.Answer arrow = run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2020-01-01"), "format", "arrow"));
        assertEquals(200, arrow.status(), arrow.json());
        java.util.UUID.fromString(arrow.headers().get(LiteV1Planning.EXECUTION_HEADER));
    }

    @Test
    @DisplayName("query/run in Arrow on a kept database: an answer whose client fails mid-write lets the database go")
    void aFailedStreamLetsItsKeptDatabaseGo() throws Exception {
        // the client's stream fails at its first write, as a stalled client's does once the server cuts it
        // (the transport's write stall, Transport.Listen, decision 10, accepted by the owner 2026-12-09)
        LiteV1Api.Response gone = new LiteV1Api.Response() {
            private final com.legend.base.RunControl control = new com.legend.base.RunControl();

            @Override
            public com.legend.base.RunControl control() {
                return control;
            }

            @Override
            public java.io.OutputStream open(String contentType, Map<String, String> headers) {
                return new java.io.OutputStream() {
                    @Override
                    public void write(int b) throws java.io.IOException {
                        throw new java.io.IOException("the client accepted no bytes: its answer is cut short");
                    }

                    @Override
                    public void write(byte[] b, int off, int len) throws java.io.IOException {
                        write(0);
                    }
                };
            }
        };
        String arrow = Json.toCompact(request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2020-01-01"), "format", "arrow"));
        LiteV1Api.Answer failed = LiteV1Api.route(LiteV1Planning.API + "query/run", arrow,
                ConnectionResolver.liteRunner(null), LiteV1Api.Models.COMPILED, gone);
        assertNotEquals(200, failed.status(), failed.json());
        assertTrue(failed.json().contains("its answer is cut short"), failed.json());
        // the same kept database from another thread (its lock is reentrant: this thread would take it again even if
        // it were still held): were it held, that request would wait for it, and this test's wait would run out (its
        // worker then stays parked on the lock, past the test: the test fails all the same)
        java.util.concurrent.ExecutorService other = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            LiteV1Api.Answer next = other.submit(() -> run("query/run", request("model", PARTY, "query",
                    lambdaOf(SINCE), "runtime", RUNTIME, "params", request("since", "2020-01-01"), "format", "json")))
                    .get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(200, next.status(), next.json());
            assertEquals(2, Json.parseObject(next.json()).getArr("rows").items().size(), next.json());
        } finally {
            other.shutdownNow();
        }
    }

    @Test
    @DisplayName("query/run binds an Integer parameter in the 64-bit range, exact: 2^63-1 itself")
    void anIntegerParameterTakesThe64BitRange() {
        LiteV1Api.Answer max = run("query/run", request("model", PARTY, "query", lambdaOf(UP_TO), "runtime", RUNTIME,
                "format", "json", "params", Json.parseObject("{\"n\":9223372036854775807}")));
        assertEquals(200, max.status(), max.json());
        assertEquals("[[1],[9223372036854775807]]", Json.toCompact(Json.parseObject(max.json()).get("rows")));
        LiteV1Api.Answer below = run("query/run", request("model", PARTY, "query", lambdaOf(UP_TO), "runtime", RUNTIME,
                "format", "json", "params", Json.parseObject("{\"n\":9223372036854775806}")));
        assertEquals("[[1]]", Json.toCompact(Json.parseObject(below.json()).get("rows")), below.json());
        refused(run("query/run", request("model", PARTY, "query", lambdaOf(UP_TO), "runtime", RUNTIME,
                "format", "json", "params", Json.parseObject("{\"n\":9223372036854775808}"))), "parameters", 400,
                "parameter 'n' (Integer): given 9223372036854775808, which is beyond the 64-bit range an Integer holds");
        refused(run("query/run", request("model", PARTY, "query", lambdaOf(UP_TO), "runtime", RUNTIME,
                "format", "json", "params", Json.parseObject("{\"n\":1.5}"))), "parameters", 400,
                "parameter 'n' (Integer): given 1.5, which is no Integer's JSON value");
    }

    @Test
    @DisplayName("query/run in Arrow: the same rows as one Arrow IPC stream of typed columns, by the caller's ask")
    void queryRunInArrow() {
        LiteV1Api.Answer a = run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2020-01-01"), "format", "arrow"));
        assertEquals(200, a.status(), a.json());
        assertEquals(LiteV1Planning.ARROW, a.contentType());
        byte[] bytes = a.body();
        // an IPC stream: each message after the continuation marker 0xFFFFFFFF
        assertEquals(-1, java.nio.ByteBuffer.wrap(bytes, 0, 4).getInt(), "the continuation marker");
        String latin1 = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(latin1.contains("Halberd Securities") && latin1.contains("Meridian Capital"), "both rows' text");
        assertTrue(latin1.contains("joined"), "the columns by name");
        // the answer's shape and each column's Pure type ride as metadata (what the JSON answer says as shape, columns)
        assertTrue(latin1.contains("legend.shape") && latin1.contains("RELATION"), "the shape");
        assertTrue(latin1.contains("legend.type") && latin1.contains("StrictDate"), "the columns' types");
        refused(run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2020-01-01"), "format", "csv")), "request", 400,
                "a query runs in the format json or arrow, not 'csv'");
    }

    /** Arrow's end-of-stream marker: the continuation marker and a length of 0. */
    private static final byte[] END_MARKER = {-1, -1, -1, -1, 0, 0, 0, 0};

    /** What {@code body} holds after its last end marker, as text ({@code null}: no end marker). */
    private static String afterTheEnd(byte[] body) {
        for (int at = body.length - END_MARKER.length; at >= 0; at--) {
            if (java.util.Arrays.equals(body, at, at + END_MARKER.length, END_MARKER, 0, END_MARKER.length)) {
                return new String(body, at + END_MARKER.length, body.length - at - END_MARKER.length,
                        StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    @Test
    @DisplayName("query/run in Arrow ends by saying it is whole: its status after Arrow's end marker, its row count")
    void anArrowAnswerEndsWhole() {
        LiteV1Api.Answer a = run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2020-01-01"), "format", "arrow"));
        assertEquals(200, a.status(), a.json());
        assertEquals("{\"end\":\"whole\",\"rows\":2}", afterTheEnd(a.body()));
        // the run's id is the header's, so the same query's answer is the same bytes from one run to the next
        LiteV1Api.Answer again = run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime",
                RUNTIME, "params", request("since", "2020-01-01"), "format", "arrow"));
        assertArrayEquals(a.body(), again.body());
    }

    @Test
    @DisplayName("query/run in Arrow that fails once its stream began ends with Arrow's end marker and its status, failed")
    void anArrowAnswerThatFailsEndsSayingSo() throws Exception {
        java.io.ByteArrayOutputStream sent = new java.io.ByteArrayOutputStream();
        // a host whose body goes to its client as it is written
        LiteV1Api.Answer failed = LiteV1Api.route(LiteV1Planning.API + "query/run", arrowSince(), failsLate(),
                LiteV1Api.Models.COMPILED, writingTo(sent, true));
        assertEquals(422, failed.status(), failed.json());
        assertEquals("{\"end\":\"failed\",\"rows\":2,\"error\":" + failed.json() + "}",
                afterTheEnd(sent.toByteArray()));
        assertEquals("data", Json.parseObject(failed.json()).getString("kind"), failed.json());
    }

    @Test
    @DisplayName("query/run in JSON that fails once its answer began ends with its status, failed, as its last field, and"
            + " no last brace; one whose host still holds the body writes no ending into it")
    void aJsonAnswerThatFailsEndsSayingSo() throws Exception {
        String rows = run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2020-01-01"), "format", "json")).json();
        String soFar = rows.substring(0, rows.length() - "]}".length());
        java.io.ByteArrayOutputStream sent = new java.io.ByteArrayOutputStream();
        LiteV1Api.Answer failed = LiteV1Api.route(LiteV1Planning.API + "query/run", since("json"), failsLate(),
                LiteV1Api.Models.COMPILED, writingTo(sent, true));
        assertEquals(422, failed.status(), failed.json());
        assertEquals(soFar + "],\"status\":{\"end\":\"failed\",\"rows\":2,\"error\":" + failed.json() + "}",
                sent.toString(StandardCharsets.UTF_8));
        java.io.ByteArrayOutputStream held = new java.io.ByteArrayOutputStream();
        LiteV1Api.Answer refused = LiteV1Api.route(LiteV1Planning.API + "query/run", since("json"), failsLate(),
                LiteV1Api.Models.COMPILED, writingTo(held, false));
        assertEquals(422, refused.status(), refused.json());
        assertEquals(soFar, held.toString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("query/run in Arrow that fails while its host still holds the body writes no ending into it")
    void anArrowAnswerThatFailsWhileHeldWritesNoEnding() throws Exception {
        // the audit of PR #300, S1 (2026-12-15): the host answers the refusal whole while none of the body has gone,
        // and an ending written into the held bytes could push them out as a 200. So nothing follows the batch.
        java.io.ByteArrayOutputStream held = new java.io.ByteArrayOutputStream();
        LiteV1Api.Answer failed = LiteV1Api.route(LiteV1Planning.API + "query/run", arrowSince(), failsLate(),
                LiteV1Api.Models.COMPILED, writingTo(held, false));
        assertEquals(422, failed.status(), failed.json());
        String text = new String(held.toByteArray(), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertTrue(held.size() > 0 && !text.contains("\"end\""), "an ending was written into a held body: "
                + text.substring(Math.max(0, text.length() - 120)));
    }

    /** A response whose body is {@code body}, gone to its client as it is written ({@code sent}) or still held. */
    private static LiteV1Api.Response writingTo(java.io.ByteArrayOutputStream body, boolean sent) {
        return new LiteV1Api.Response() {
            private final com.legend.base.RunControl control = new com.legend.base.RunControl();

            @Override
            public com.legend.base.RunControl control() {
                return control;
            }

            @Override
            public java.io.OutputStream open(String contentType, Map<String, String> headers) {
                return body;
            }

            @Override
            boolean sent() {
                return sent;
            }
        };
    }

    private static String arrowSince() {
        return since("arrow");
    }

    private static String since(String format) {
        return Json.toCompact(request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2020-01-01"), "format", format));
    }

    /** The product's run, its answer failing after its first batch was written (as a database's error that arrives
     *  with a later batch does). */
    private static LiteV1Planning.Runner failsLate() {
        LiteV1Planning.Runner product = ConnectionResolver.liteRunner(null);
        return (query, runtime, values, output) -> product.run(query, runtime, values,
                new com.legend.result.Output.Rows(new com.legend.result.ResultSink() {
                    private final com.legend.result.ResultSink to = ((com.legend.result.Output.Rows) output).sink();

                    @Override
                    public void answers(com.legend.result.Answer answer) {
                        to.answers(answer);
                    }

                    @Override
                    public void columns(List<com.legend.executionplan.ExecutionPlan.Column> columns,
                            List<com.legend.result.Batch.Unit> units)
                            throws java.io.IOException {
                        to.columns(columns, units);
                    }

                    @Override
                    public void batch(com.legend.result.Batch batch) throws java.io.IOException {
                        to.batch(batch);
                        throw new com.legend.error.DataError("the database failed after the first batch");
                    }

                    @Override
                    public void end() throws java.io.IOException {
                        to.end();
                    }
                }));
    }

    @Test
    @DisplayName("query/run refuses the caller's values by name, kind parameters: one missing, one of the wrong kind")
    void queryRunRefusesParameters() {
        refused(run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "format", "json")), "parameters", 400, "no value for the parameter(s) since:StrictDate[1]");
        refused(run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "format", "json", "params", request("since", 20220101))), "parameters", 400,
                "parameter 'since' (StrictDate): given 20220101, which is no StrictDate's JSON value");
        refused(run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "format", "json", "params", request("since", "2022-13-01"))), "parameters", 400,
                "parameter 'since': given \"2022-13-01\", which is no StrictDate's text");
        refused(run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "format", "json", "params", request(), "parameterValues", List.of())), "request", 400,
                "a query/run request has no key parameterValues (it holds model, query, format; optional params, runtime)");
    }

    @Test
    @DisplayName("query/run's format is the caller's ask, never a guess: a request without it refused by name, kind request")
    void queryRunRequiresItsFormat() {
        // spec §4 (the orchestrator's ruling of 2026-11-17, G7): until then a missing format answered json
        refused(run("query/run", request("model", PARTY, "query", lambdaOf(SINCE), "runtime", RUNTIME,
                "params", request("since", "2022-01-01"))), "request", 400,
                "a query/run request names no format (it holds model, query, format; optional params, runtime)");
    }

    @Test
    @DisplayName("query/run's raise is the data's: kind data, 422, its kind named in raise")
    void aRaiseIsTheDatas() {
        Json.Obj error = refused(run("query/run", request("model", PARTY, "query",
                lambdaOf("|proj::Party.all()->project(~[x: p|$p.id->rem(0)])->from(proj::PartyMapping, proj::RT)"),
                "runtime", RUNTIME, "format", "json")), "data", 422, "");
        assertTrue(error.has("raise"), Json.toCompact(error));
    }

    @Test
    @DisplayName("lite's server mounts its operations: query/run over HTTP; a GET refused; user from the store")
    void theServerMountsThem() throws Exception {
        // the server's routes asked with no socket (Call): that they are mounted is the routes' answer
        LegendHttpServer server = Call.lite();
        java.net.http.HttpClient client = Call.client(server);
        String base = "http://localhost" + LiteV1Planning.API;
        java.net.http.HttpResponse<String> r = client.send(java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create(base + "query/run"))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(Json.toCompact(request("model", PARTY,
                        "query", lambdaOf(SINCE), "runtime", RUNTIME, "format", "json",
                        "params", request("since", "2022-01-01")))))
                .build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(200, r.statusCode(), r.body());
        assertEquals("[[9223372036854775807,\"Halberd Securities\",\"2022-05-06\"]]",
                Json.toCompact(Json.parseObject(r.body()).get("rows")));
        java.net.http.HttpResponse<String> get = client.send(java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create(base + "query/run")).GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(400, get.statusCode(), get.body());
        assertEquals("{\"kind\":\"request\",\"message\":\"lite's operations take POST, not GET: "
                + LiteV1Planning.API + "query/run\"}", get.body());
        java.net.http.HttpResponse<String> user = client.send(java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create(base + "user"))
                .POST(java.net.http.HttpRequest.BodyPublishers.noBody()).build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(200, user.statusCode(), user.body());
        assertEquals("{\"user\":\"anonymous\"}", user.body());
    }
}
