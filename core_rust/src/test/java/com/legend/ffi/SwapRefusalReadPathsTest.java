// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.json.Json;
import com.legend.parser.SpecParser;
import com.legend.planner.MappedProperties;
import com.legend.server.LegendHttpServer;
import com.legend.server.LiteV1Planning;
import com.legend.server.Transport;
import com.legend.server.jetty.JettyTransport;
import com.legend.testdoor.ExecuteOptions;
import com.legend.testplan.PlanningOptions;
import com.legend.testplan.TestPlanner;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE READ PATHS ON WHICH MAIN'S JAVA TAKES A REFUSAL OF THE SQL SELECTION AND DROPS IT (stage R, step R3; the owner's
 * ruling 73: a refusal under the swap never ends as an answer, and its class is chosen per area). Each shape below was
 * DRIVEN through main's public doors ({@code Compiler.query(..).plan(deployment)}, {@code TestPlanner.plan}) on
 * 2027-01-01 with {@code deployed-views} and {@code deephaven} thrown as main's {@code NotImplementedException}: the
 * tap ({@link LiteSwapTrace}) saw the refusal thrown inside the try of the catch named, and the caller got an error
 * WITHOUT the census token (the words are quoted at each shape). Here, with the areas thrown as {@link LiteSwapRefused},
 * the refusal reaches the caller with its token. Main's Java answers each with the flag unset (or refuses in its own
 * words, said at the shape).
 *
 * <p>The model is main's {@code AccessPointPlannerTest}'s, cut down: a deployment with a history target and one access
 * point; {@code t::g()} reads the access point, {@code t::f()} calls {@code t::g()}. The history target is a Postgres
 * server or a DuckDB file ({@code AccessPointPlanner.asDeployed}, {@code :100 dialect.deployedViews()}: the area
 * {@code deployed-views}) or a Deephaven connection ({@code :99 Databases.dialect(..)}: the area {@code deephaven};
 * a deployment main's {@code DeploymentPlanner.validate} refuses, and whose read main's query door answers with a
 * {@code NullPointerException} of {@code HistoryPlanner.landing}, flag unset).
 */
class SwapRefusalReadPathsTest {

    private static final String SERVER = "type: Postgres; specification: Static { name: 'lake'; host: '127.0.0.1'; port: 1; };"
            + " auth: Test;";
    private static final String FILE = "type: DuckDB; specification: DuckDB { path: '/tmp/x.duckdb'; }; auth: Test;";
    private static final String DEEPHAVEN = "type: Deephaven; specification: Deephaven { host: 'localhost'; port: 8443;"
            + " useTls: true; }; auth: PreSharedKey { keyVaultReference: 'deephaven.psk'; };";

    private static final String DEPLOYED_VIEWS = "refused under the swap [deployed-views]";
    private static final String OF_DEEPHAVEN = "refused under the swap [deephaven]";

    /** Each history target, and the token of the refusal a read of the access point on it meets first. */
    private static final Map<String, String> HISTORIES = Map.of(SERVER, DEPLOYED_VIEWS, FILE, DEPLOYED_VIEWS, DEEPHAVEN,
            OF_DEEPHAVEN);

    private static ModelContext model(String history) {
        return Compiler.compileModel(text(history));
    }

    private static String text(String history) {
        return ("""
                ###Lakehouse
                Ingest t::Trades Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned
                [ TRADE( ID: BigInt[1], VENUE: Varchar(8), QTY: Double, DAY: StrictDate, SEEN: Timestamp ) pk=[ ID ]; ]
                Deployment t::On { deploys: [ t::Desk ]; history: t::History keep [ appended: all, milestoned: versions ]; }

                ###DataProduct
                DataProduct t::Desk
                {
                  title: 'Desk'
                  accessPoints: [
                    tables ('Its tables') [
                      trades ('Every trade\\'s row'): LH(|#I{t::Trades.TRADE}#->latest()->select(~[ID, VENUE, DAY]))
                    ]
                  ]
                }

                ###Pure
                Class t::Row { id: Integer[1]; }
                Class t::Holder { id: Integer[1]; row: t::Row[0..1]; }
                Class t::Trade { id: Integer[1]; }
                Class t::SubTrade extends t::Trade { }
                function t::g(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{t::Desk.trades}# }
                function t::f(): meta::pure::metamodel::relation::Relation<Any>[1] { t::g() }
                function t::lit(): meta::pure::metamodel::relation::Relation<Any>[1] { #TDS
                ID
                1
                # }

                ###Mapping
                Mapping t::ViaFn ( *t::Row: Relation { ~func t::g():Relation<Any>[1] id: ID } )
                Mapping t::HeldRow
                (
                  *t::Holder: Relational { id: [t::DB]HELD.ID }
                  *t::Row: Relation { ~func t::g():Relation<Any>[1] id: ID }
                )
                Mapping t::LitSub
                (
                  *t::Trade: Relation { ~func t::lit():Relation<Any>[1] id: ID }
                  t::SubTrade: Relation { ~func t::g():Relation<Any>[1] id: ID }
                )

                ###Relational
                Database t::DB ( Table HELD ( ID BIGINT PRIMARY KEY ) )

                ###Connection
                RelationalDatabaseConnection t::History { store: t::DB; %s }
                """).formatted(history);
    }

    /** The refusal reaches whoever asked. An area thrown past every catch ({@code deployed-views}) arrives as {@link
     *  LiteSwapRefused} with {@code token}. {@code deephaven} keeps main's NotImplementedException (rulings 72, 73): on
     *  these paths it ends as a refusal too, never as an answer, but a catch of main's may have replaced its words by
     *  another refusal's (measured, said at each shape), so only the class is held. */
    private static void refusedWithItsToken(String token, String shape, Runnable asked) {
        if (token.equals(OF_DEEPHAVEN) && !LiteSwapRefusal.Area.DEEPHAVEN.pastEveryCatch()) {
            assertThrows(com.legend.error.NotImplementedException.class, asked::run, shape);
            return;
        }
        LiteSwapRefused refused = assertThrows(LiteSwapRefused.class, asked::run, shape);
        assertTrue(refused.getMessage().contains(token), shape + ": " + refused.getMessage());
    }

    /** WHY {@code deployed-views} IS AN ERROR AND NOT THE JDK'S CLASS landing is thrown in (the coordinator's check of
     *  2027-01-01). {@code MappedProperties.of} (the {@code properties} request of {@code wasm/.../planner/Boundary.java:966})
     *  builds the class's source with no plan after it: {@code StoreResolver.mappedProperties:3940 -> ClassSources.build
     *  :1785 -> get} of the subclass {@code -> AccessPointPlanner.asDeployed:100}. Measured with deployed-views thrown as
     *  UnsupportedOperationException: {@code ClassSources.java:1786} dropped it and the door ANSWERED {@code [id]} on the
     *  server and the file, no refusal after it (the query door goes on to {@code HistoryPlanner.LastBatches.apply} and
     *  meets {@code [landing]}; this door does not). {@code [id]} is main's answer too, flag unset; it is an answer all
     *  the same, so the refusal is thrown past that catch. */
    @Test
    void theMappedPropertiesOfAParentWhoseSubclassReadsTheAccessPoint() {
        for (String history : List.of(SERVER, FILE)) {
            ModelContext ctx = model(history);
            refusedWithItsToken(DEPLOYED_VIEWS, "the mapped properties of t::Trade on " + history,
                    () -> MappedProperties.of(Compiler.query(ctx, "|t::Trade.all()"), "t::LitSub", "t::On"));
        }
    }

    /** WHAT THE ERROR COSTS, DRIVEN (listed by name in stageR/TEMPORARIES.md): {@code POST /api/lite/v1/query/plan} of a
     *  read of the access point. {@code LiteV1Api.answer} ({@code :578}) catches {@code RuntimeException |
     *  StackOverflowError}, so the refusal passes it, and {@code JettyTransport$Routes.handle} ({@code :384-397}: "a
     *  route that throws before any answer is answered by nothing") closes the connection: the client gets NO RESPONSE
     *  (the JDK's client: {@code IOException: HTTP/1.1 header parser received no bytes}); the server's log has the
     *  refusal with its token (Jetty's {@code writeError: status=500, message=com.legend.ffi.LiteSwapRefused: ..}).
     *  Beside it the same route on a statement that meets the landing refusal, thrown as the JDK's class: answered, kind
     *  {@code internal}, the words and the token whole. Main answers a plan for both, flag unset. */
    @Test
    void anHttpReadOfTheAccessPointIsAnsweredByNothing() throws Exception {
        Transport.Binder binder = JettyTransport.MAKER.at(new Transport.Listen(InetAddress.getLoopbackAddress(), 0,
                Transport.Listen.DEFAULT_STALL, Transport.Listen.DEFAULT_KEEP_ALIVE,
                new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(1), Duration.ofMinutes(1))));
        Transport[] made = new Transport[1];
        LegendHttpServer server = new LegendHttpServer(LegendHttpServer.Origins.LOOPBACK, null, LegendHttpServer.NO_SOURCES,
                LegendHttpServer.LITE, (routes, runs, always) -> {
                    made[0] = binder.bind(routes, runs, always);
                    return made[0];
                }, LegendHttpServer.BUSY_WAIT, null, null, null);
        server.start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String history : List.of(SERVER, FILE)) {
                assertThrows(IOException.class, () -> planAsked(client, made[0].port(), history, "|#P{t::Desk.trades}#"),
                        history);
                HttpResponse<String> landing = planAsked(client, made[0].port(), history, "|t::lit()");
                Json.Obj said = Json.parseObject(landing.body());
                assertEquals("internal", said.getString("kind"), landing.body());
                assertTrue(said.getString("message").startsWith("UnsupportedOperationException: ")
                        && said.getString("message").contains("refused under the swap [landing]"), landing.body());
            }
        } finally {
            server.stop();
        }
    }

    private static HttpResponse<String> planAsked(HttpClient client, int port, String history, String query)
            throws IOException, InterruptedException {
        String body = Json.toCompact(Map.of("model", text(history), "runtime", "t::On", "query",
                Json.parse(SpecParser.lambdaJson(query, false))));
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + LiteV1Planning.API + "query/plan"))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void planned(ModelContext ctx, String query) {
        Compiler.query(ctx, query).plan("t::On").sql();
    }

    /** The premise of each assertion below: {@code deployed-views} is thrown past every catch; {@code deephaven} is
     *  main's NotImplementedException (the coordinator's default of ruling 73; flipping it makes every Deephaven arm
     *  below hold the token too). */
    @Test
    void theAreasOnThesePathsAreThrownAsRuled() {
        assertEquals(List.of(true, false), List.of(LiteSwapRefusal.Area.DEPLOYED_VIEWS.pastEveryCatch(),
                LiteSwapRefusal.Area.DEEPHAVEN.pastEveryCatch()));
    }

    /** The shape no catch stands on (the tap's stacks of main's own tests): the access point read by the query itself.
     *  With NotImplementedException too it ended with its token. */
    @Test
    void aQueryThatReadsTheAccessPointItself() {
        HISTORIES.forEach((history, token) -> refusedWithItsToken(token, "the query reads it: " + history,
                () -> planned(model(history), "|#P{t::Desk.trades}#->select(~[ID])")));
    }

    /** {@code UserCallInliner.java:1049} ({@code catch (NotImplementedException)}: "the call stands" un-inlined).
     *  Measured with NotImplementedException, all three targets, both queries: {@code NotImplementedException: store
     *  resolution left user call 't::g' uninlined — the call shape is not supported by the resolver yet [at root]}
     *  ({@code StoreEscapees.check:90}), no token. Flag unset: {@code SELECT .. FROM t__desk.trades AS "t0"} on the
     *  server and the file. */
    @Test
    void aFunctionWhoseBodyReadsTheAccessPoint() {
        HISTORIES.forEach((history, token) -> {
            ModelContext ctx = model(history);
            refusedWithItsToken(token, "|t::g() on " + history, () -> planned(ctx, "|t::g()"));
            refusedWithItsToken(token, "|t::f() on " + history, () -> planned(ctx, "|t::f()"));
        });
    }

    /** {@code GraphEmission.java:1511} ({@code catch (RuntimeException)}: the implicit tree of a class-typed leaf
     *  "return null"). Measured with NotImplementedException, all three targets: {@code NotImplementedException: graph
     *  child 'row' of class 't::Holder' has no sub-tree — a class-typed leaf serializes nothing; list its properties},
     *  no token. Flag unset main refuses the query in other words ({@code MappingResolutionException: property 'row'
     *  of class 't::Holder' is not mapped in mapping 't::HeldRow'}). */
    @Test
    void aGraphLeafOfAClassMappedByAFunctionThatReadsTheAccessPoint() {
        HISTORIES.forEach((history, token) -> refusedWithItsToken(token, "the leaf row on " + history, () -> planned(
                model(history), "|t::Holder.all()->graphFetch(#{t::Holder{id, row}}#)->serialize(#{t::Holder{id, row}}#)"
                        + "->withMapping(t::HeldRow)")));
    }

    /** {@code ClassSources.java:1786} ({@code catch (RuntimeException)}: "a broken subclass mapping must not poison the
     *  parent source", {@code continue}). Measured with NotImplementedException: the subclass's refusal was dropped
     *  there and the query went on to another refusal, {@code HistoryPlanner.landing} ({@code
     *  ProductStatements.prepared:132}, which every statement planned on a deployment with a history target reaches):
     *  {@code [landing]} on the server and the file, {@code [deephaven]} on Deephaven. Flag unset: {@code SELECT ..
     *  FROM (VALUES (1)) ..} on the server and the file. Here the first refusal thrown is the one that arrives. */
    @Test
    void aSubclassMappedByAFunctionThatReadsTheAccessPoint() {
        HISTORIES.forEach((history, token) -> refusedWithItsToken(token, "the parent of t::SubTrade on " + history,
                () -> planned(model(history), "|t::Trade.all()->project(~[ID: r|$r.id])->withMapping(t::LitSub)")));
    }

    /** {@code PlanAllocations.java:363} ({@code catch (NotImplementedException)}: the column-lineage handle "has no
     *  rows"), at the test door, and {@code UserCallInliner.java:1049} there. Measured with NotImplementedException on
     *  the server and the file, both judges: the lineage body {@code NotImplementedException: class query under
     *  TypedMap is not resolvable yet (H2 vocabulary)}, the call {@code .. left user call 't::g' uninlined .. [at root
     *  > TypedNativeCall]}, no token. Flag unset: a test plan for each. On a Deephaven history target neither catch is
     *  reached under the swap: {@code TestPlanner.plan} asks {@code Databases.dialect} of the runtime first
     *  ({@code TestPlanner.java:52}), outside every catch. */
    @Test
    void theTestDoorsLineageScanAndItsCalls() {
        String lineage = "{| let p = {|t::Row.all()->project([r|$r.id], ['id'])}.expressionSequence->at(0)"
                + "->evaluateAndDeactivate()->meta::pure::lineage::scanProperties::scanProperties("
                + "^meta::pure::functions::collection::List<meta::pure::lineage::scanProperties::PropertyPathNode>(), [], []);"
                + " let tree = $p.result->meta::pure::lineage::scanProperties::propertyTree::buildPropertyTree();"
                + " let f = $tree->meta::pure::lineage::scanColumns::scanColumns(t::ViaFn)->removeDuplicates();"
                + " assertEquals(1, $f->size());}";
        for (PlanningOptions.JudgeMode judge : List.of(PlanningOptions.JudgeMode.HOST, PlanningOptions.JudgeMode.DATABASE)) {
            PlanningOptions options = ExecuteOptions.NONE.withJudgeMode(judge).planning();
            for (String history : List.of(SERVER, FILE)) {
                ModelContext ctx = model(history);
                refusedWithItsToken(DEPLOYED_VIEWS, "the lineage scan, " + judge + ", on " + history,
                        () -> TestPlanner.plan(Compiler.query(ctx, lineage), "t::On", options));
                refusedWithItsToken(DEPLOYED_VIEWS, "the call, " + judge + ", on " + history,
                        () -> TestPlanner.plan(Compiler.query(ctx, "{| assertEquals(1, t::g()->size());}"), "t::On", options));
            }
            ModelContext onDeephaven = model(DEEPHAVEN);
            refusedWithItsToken(OF_DEEPHAVEN, "the lineage scan, " + judge + ", on Deephaven",
                    () -> TestPlanner.plan(Compiler.query(onDeephaven, lineage), "t::On", options));
        }
    }
}
