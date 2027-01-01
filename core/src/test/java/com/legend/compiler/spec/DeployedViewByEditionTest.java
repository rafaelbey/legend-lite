// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.planner.AccessPointPlanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A materialized view that no database could land is an error at compile in lite's edition once a deployment that keeps
 * history lands it. The same model of another edition compiles, and its deploy refuses the same in the same words. What only
 * its database refuses is no error of the model's, and the deploy says it.
 */
class DeployedViewByEditionTest {

    private static final String LATEST = "|#I{t::Feed.T}#->latest()->select(~[ID, N])";
    private static final String KEPT = " pk=[ ID ] writeMode=BatchMilestoned;";
    private static final String INCOMING = "|#I{t::Feed.T|incoming}#->select(~[ID, N])";
    private static final String HISTORY = "history: t::History;";
    private static final String LIVE = "live: t::Tab;";

    private static final String CLOCK = "[ V( |t::seen() )" + KEPT + " ]";

    /** Why no database lands each of the views {@code V}, by how the ingest {@code t::Views} declares it. */
    private static final Map<String, String> WRONG = new LinkedHashMap<>();

    static {
        String again = ": a view's rows are computed once and kept, and a batch of them worked out again would be other rows";
        WRONG.put("[ V( " + LATEST + " ) writeMode=AppendOnly; ]", "the view t::Views.V gives a snapshot of its function's rows,"
                + " each the whole set: a snapshot keeps its history in a view declared BatchMilestoned"
                + " (writeMode=BatchMilestoned)");
        WRONG.put("[ V( " + LATEST + " ); ]", "the view t::Views.V gives a snapshot of its function's rows, each the whole set");
        WRONG.put("[ V( " + INCOMING + " ) pk=[ ID ]; ]", "the view t::Views.V reads the batches it has not read yet"
                + " (|incoming), which are added to a view declared AppendOnly or matched by key in one declared"
                + " BatchMilestoned: it declares no write mode");
        WRONG.put("[ V( |assert(1 == 1, |'no'); #I{t::Feed.T}#->latest()->select(~[ID, N]); )" + KEPT + " ]", "the view"
                + " t::Views.V's function does something besides giving its rows: only let statements stand before its last expression");
        String today = "reads the clock (its statement asks the database for today's date)";
        String monday = "meta::pure::functions::date::DayOfWeek.Monday";
        Map.of("now()", "reads the clock (its statement asks the database for the time)", "today()", today,
                "firstDayOfThisMonth()", today, "firstDayOfThisQuarter()", today, "firstDayOfThisYear()", today,
                "mostRecentDayOfWeek(" + monday + ")", today, "previousDayOfWeek(" + monday + ")", today,
                "currentUserId()", "asks who is querying").forEach((asks, words) -> WRONG.put("[ V( |#I{t::Feed.T}#->latest()"
                        + "->extend(~X: r | " + asks + ")->select(~[ID, X]) )" + KEPT + " ]", "the view t::Views.V's function "
                                + words + again));
        for (String draw : List.of("generateGuid()", "random()")) {
            WRONG.put("[ V( |#I{t::Feed.T}#->latest()->extend(~X: r | " + draw + ")->select(~[ID, X]) )" + KEPT + " ]", "the view"
                    + " t::Views.V's function draws a value afresh at each run (a random number, a new identifier)" + again);
        }
        // through a function, whose call is inlined, and through what its rows are told apart, ordered or chosen by; in a let;
        // and through a class, of which only its mapping says it
        for (String asks : List.of("t::seen()", "t::seen()->distinct()->select(~[ID])", "t::seen()->sort(~X->ascending())->select(~[ID])",
                "#I{t::Feed.T}#->latest()->filter(r | if(true, |today() > %2026-01-01, |$r.N > 0))->select(~[ID, N])",
                "let day = today(); #I{t::Feed.T}#->latest()->filter(r | $day > %2026-01-01)->select(~[ID, N]);",
                "let rows = #I{t::Feed.T}#->latest()->extend(~X: r | today()); $rows->select(~[ID, X]);",
                "t::Seen.all()->project(~[ID: s | $s.id, X: s | $s.on])->from(t::OfSeen, t::Run)")) {
            WRONG.put("[ V( |" + asks + " )" + KEPT + " ]", "the view t::Views.V's function " + today + again);
        }
        WRONG.put("[ V( |#I{t::Feed.T}#->latest()->select(~[ID])->extend(~[id: r | $r.ID]) )" + KEPT + " ]", "the view"
                + " t::Views.V's function gives a column that is the name id twice to a database, whatever its letters' case");
        WRONG.put("[ V( |#I{t::Feed.T}#->latest()->select(~[ID, N])->rename(~N, ~lake_in_id) )" + KEPT + " ]", "the view"
                + " t::Views.V's function gives a column that is named lake_in_id, to a database the name of a column its history"
                + " adds, whatever its letters' case");
        WRONG.put("[ V( |#I{t::Feed.T}#->latest()->extend(~X: r | %09:30:00)->select(~[ID, X]) )" + KEPT + " ]", "the view"
                + " t::Views.V's column 'X' is a TIME, which no dataset's table keeps so far");
        WRONG.put("[ V( |t::rowsOfV() )" + KEPT + " ]", "the view t::Views.V reads itself (t::Views.V -> t::Views.V): a view's"
                + " function cannot read its own view");
        WRONG.put("[ V( |#I{t::Views.W}#->latest()->select(~[ID]) )" + KEPT + " W( |t::rowsOfV() )" + KEPT + " ]", "the view"
                + " t::Views.V reads itself (t::Views.V -> t::Views.W -> t::Views.V)");
    }

    /** Functions that ask for as much, of whose rows none needs it: the statement that lands them asks for nothing. */
    private static final List<String> UNASKED = List.of("t::seen()->select(~[ID])",
            "#I{t::Feed.T}#->latest()->extend(~X: r | now())->select(~[ID, N])",
            "#I{t::Feed.T}#->latest()->extend(~X: r | random())->select(~[ID, N])",
            "#I{t::Feed.T}#->latest()->extend(~X: r | generateGuid())->select(~[ID, N])",
            "#I{t::Feed.T}#->latest()->extend(~X: r | currentUserId())->select(~[ID, N])",
            "#I{t::Feed.T}#->latest()->filter(r | if(true, |$r.N > 0, |today() > %2026-01-01))->select(~[ID, N])",
            "let day = today(); #I{t::Feed.T}#->latest()->select(~[ID, N]);",
            "let day = today(); #I{t::Feed.T}#->latest()->extend(~X: r | $day)->select(~[ID, N]);",
            "let rows = #I{t::Feed.T}#->latest()->extend(~X: r | today()); $rows->select(~[ID, N]);",
            "t::Seen.all()->project(~[ID: s | $s.id])->from(t::OfSeen, t::Run)");

    /** What a delivery's reader says of its rows, and what is wrong of a view then. */
    private static final Map<String, String> OF_WHAT_IS_NEW = Map.of(
            "Ingest t::Views Delta<CSV> deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y'])",
            "the view t::Views.V has no column 'GONE', the field its ingest's delete indicator reads: a view's function gives it"
                    + " among its rows",
            "Ingest {lake::landing.keepAtLeast = 'V 50%'} t::Views", "the ingest 't::Views' is tagged lake::landing.keepAtLeast ="
                    + " 'V 50%', and that dataset is not given whole");

    /** The model whose ingest {@code t::Views} is {@code views}; deployed by {@code t::On} on {@code on}, empty where nothing
     *  deploys it. */
    private static String model(String declared, String views, String on, String database) {
        return """
                ###Lakehouse
                Ingest t::Feed Delta<CSV> writeMode=BatchMilestoned [ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]
                %s %s
                %s
                ###Pure
                Profile lake::landing { tags: [ keepAtLeast ]; }
                Class t::Seen { id: String[1]; on: StrictDate[1]; }
                function t::seen(): meta::pure::metamodel::relation::Relation<(ID: String[1], X: StrictDate[1])>[1]
                { #I{t::Feed.T}#->latest()->extend(~X: r | today())->select(~[ID, X]) }
                function t::checked(): meta::pure::metamodel::relation::Relation<(ID: String[1], N: Integer[0..1])>[1]
                { assert(1 == 1, |'no'); #I{t::Feed.T}#->latest()->select(~[ID, N]); }
                function t::rowsOfV(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1] { #I{t::Views.V}#->select(~[ID]) }
                ###Mapping
                Mapping t::OfSeen
                ( *t::Seen: Relation { ~func t::seen():Relation<(ID: String[1], X: StrictDate[1])>[1] id: ID, on: X } )
                ###Relational
                Database t::DB ( )
                ###Runtime
                Runtime t::Run { mappings: [ t::OfSeen ]; connections: [ t::DB: [ c: t::History ] ]; }
                ###Connection
                RelationalDatabaseConnection t::History { store: t::DB; %s }
                RelationalDatabaseConnection t::Tab { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                """.formatted(declared, views, on.isEmpty() ? "" : "Deployment t::On { deploys: [ t::Feed, t::Views ]; " + on + " }",
                        database);
    }

    private static final String ANY_NAME = "type: DuckDB; specification: DuckDB { path: '/tmp/x.duckdb'; }; auth: Test;";
    private static final String SHORT_NAMES = "type: Postgres; specification: Static { name: 'd'; host: 'h'; port: 5432; }; auth:"
            + " Test;";

    private static List<String> errors(String model, Edition edition) {
        return Compiler.compileFailures(model, edition).stream().map(e -> String.valueOf(e.getMessage())).toList();
    }

    private static String deployed(String model) {
        return String.valueOf(assertThrows(RuntimeException.class, () -> AccessPointPlanner.deploy(Compiler.compileModel(model),
                "t::On"), model).getMessage());
    }

    /** {@code model}, whose view {@code V} no database lands: refused by a compile in lite's edition alone, and by a deploy. */
    private static void refused(String model, String words) {
        for (Edition edition : Edition.values()) {
            List<String> found = errors(model, edition);
            assertEquals(edition == Edition.LITE, !found.isEmpty(), edition + ": " + found + "\n" + model);
            assertTrue(edition != Edition.LITE || found.getFirst().contains(words), words + "\nin " + found);
            assertTrue(edition != Edition.LITE || words.contains(" reads itself ") || found.getFirst().endsWith(
                    " (the deployment t::On lands it)"), found.toString());
        }
        String said = deployed(model);
        assertTrue(said.contains(words), words + "\nin " + said);
    }

    @Test
    void whatNoDatabaseLandsIsAnErrorOnceItIsDeployed() {
        List<Executable> all = new ArrayList<>();
        WRONG.forEach((views, words) -> all.add(() -> refused(model("Ingest t::Views", views, HISTORY, ANY_NAME), words)));
        OF_WHAT_IS_NEW.forEach((declared, words) -> all.add(() -> refused(model(declared, "[ V( " + INCOMING + " )" + KEPT + " ]",
                HISTORY, ANY_NAME), words)));
        assertAll(all);
    }

    /** What the statement that lands a view leaves out is none of its rows' asking: it compiles, and is deployed. */
    @Test
    void whatItsRowsDoNotNeedIsNoMatter() {
        assertAll(UNASKED.stream().map(asks -> () -> {
            String model = model("Ingest t::Views", "[ V( |" + asks + " )" + KEPT + " ]", HISTORY, ANY_NAME);
            assertEquals(List.of(), errors(model, Edition.LITE), asks);
            AccessPointPlanner.deploy(Compiler.compileModel(model), "t::On");
        }));
    }

    /** A view that keeps today's date, on a deployment that is {@code on}: an error at compile. The deploy says {@code fault}
     *  of the deployment, and nothing of the view. */
    private static void toldBeside(String on, String fault) {
        String model = model("Ingest t::Views", CLOCK, on, ANY_NAME);
        List<String> found = errors(model, Edition.LITE);
        assertEquals(1, found.size(), found.toString());
        assertTrue(found.getFirst().contains(WRONG.get(CLOCK)), found.toString());
        String said = deployed(model);
        assertTrue(said.contains(fault) && !said.contains("reads the clock"), said);
    }

    @Test
    void aSourceThatIsNoConnectionHidesNoViewsError() {
        toldBeside("sources: [ t::Nowhere: [ t::Feed ] ]; " + HISTORY, "source t::Nowhere is no connection the model declares");
    }

    @Test
    void aLiveTargetThatIsNoConnectionHidesNoViewsError() {
        toldBeside("live: t::Nowhere; " + HISTORY, "live target t::Nowhere is no connection the model declares");
    }

    @Test
    void aRuleTheHistoryDoesNotKeepByHidesNoViewsError() {
        toldBeside("history: t::History keep [ appended: versions ];", "history target keeps appended by a rule of its own");
    }

    /** What a view asks of its database is told where its history target keeps a history, and is the deploy's to say elsewhere. */
    @Test
    void whatAViewAsksIsTheDeploysToSayWhereItsTargetKeepsNoHistory() {
        String model = model("Ingest t::Views", CLOCK, "history: t::Tab;", ANY_NAME);
        assertEquals(List.of(), errors(model, Edition.LITE));
        assertTrue(deployed(model).contains("history target t::Tab is a database in the memory of the program that opens it"));
    }

    /** None is an error where no deployment keeps its history: a query over it is what refuses it, if one is asked. */
    @Test
    void whatNothingLandsCompiles() {
        List<Executable> all = new ArrayList<>();
        for (String on : List.of("", LIVE)) {
            WRONG.forEach((views, words) -> all.add(() -> assertEquals(List.of(), errors(model("Ingest t::Views", views, on, ANY_NAME),
                    Edition.LITE), views)));
            OF_WHAT_IS_NEW.forEach((declared, words) -> all.add(() -> assertEquals(List.of(), errors(model(declared, "[ V( "
                    + INCOMING + " )" + KEPT + " ]", on, ANY_NAME), Edition.LITE), declared)));
        }
        assertAll(all);
    }

    /** A view that a deployed data product reads is landed with it, whoever deploys its ingest. */
    @Test
    void whatADeployedProductReadsIsLanded() {
        String product = """

                ###DataProduct
                DataProduct t::Desk { title: 'Desk' accessPoints: [ tables ('Its tables') [ p: LH(|#I{t::Views.V}#->select(~[ID, N])) ] ] }
                """;
        String views = "[ V( " + LATEST + " ) writeMode=AppendOnly; ]";
        String model = model("Ingest t::Views", views, HISTORY, ANY_NAME).replace("t::Feed, t::Views ]", "t::Desk, t::Feed ]")
                + product;
        List<String> found = errors(model, Edition.LITE);
        assertEquals(1, found.size(), found.toString());
        assertTrue(found.getFirst().contains("the view t::Views.V gives a snapshot"), found.toString());
        assertTrue(deployed(model).contains("the view t::Views.V gives a snapshot"));
    }

    /** An assert that a view's function calls is told as the view is planned. */
    @Test
    void anAssertThatIsCalledIsTheDeploysToSay() {
        String model = model("Ingest t::Views", "[ V( |t::checked() )" + KEPT + " ]", HISTORY, ANY_NAME);
        assertEquals(List.of(), errors(model, Edition.LITE));
        String said = deployed(model);
        assertTrue(said.contains("the view t::Views.V is not landed on DuckDB: ") && said.contains("an assert in a query"), said);
    }

    /** A name longer than Postgres keeps is told by its bytes, and another database keeps it. */
    @Test
    void whatOnlyItsDatabaseRefusesIsTheDeploysToSay() {
        String views = "[ V( |#I{t::Feed.T}#->latest()->select(~[ID, N])->rename(~N, ~" + "N".repeat(70) + ") )" + KEPT + " ]";
        assertEquals(List.of(), errors(model("Ingest t::Views", views, HISTORY, SHORT_NAMES), Edition.LITE));
        assertTrue(deployed(model("Ingest t::Views", views, HISTORY, SHORT_NAMES)).contains("the view t::Views.V is not landed on"
                + " Postgres: the view t::Views.V's function gives a column that "));
        AccessPointPlanner.deploy(Compiler.compileModel(model("Ingest t::Views", views, HISTORY, ANY_NAME)), "t::On");
    }
}
