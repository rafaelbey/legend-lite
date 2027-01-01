// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.sql.dialect.DeephavenLoad;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A DEPLOYMENT, CHECKED AND RENDERED (docs/DEPLOYMENT_DESIGN_2026_11_14.md §8 and §9, steps 1, 3 and 5; its grammar
 * and JSON: {@code parser.LakehouseDeploymentTest}): its checks, each refused by name, on its two kinds of live target.
 * A tab's own DuckDB lands from the world simulated in it, keeping what its deployment says of each dataset. A
 * Deephaven server lands by its plan -- data for lite's fixed loader, never code: each landing table its topic and
 * the brokers its source binds, or its delivered file at its drop location; its columns with the Java types a
 * Deephaven column holds them as; and what it keeps (an appended table its latest rows or all of them; a milestoned
 * table its current version a key, its milestoning columns named, its delete indicator's values) -- and a runtime that
 * connects to it is told every table its deployments land there.
 */
class DeploymentPlannerTest {

    private static final String STORES = """
            ###Relational
            Database t::Topics
            (
                Table "tp.trades.v1" (ID VARCHAR(20) PRIMARY KEY, AT TIMESTAMP, PX DOUBLE, DAY DATE)
                Table "tp.quotes.v1" (SYM VARCHAR(8) PRIMARY KEY, BID DOUBLE)
                Table "tp.books.v1" (BOOK VARCHAR(8) PRIMARY KEY, OWNER VARCHAR(20), OP VARCHAR(1))
                Table "tp.news.v1" (STORY VARCHAR(20) PRIMARY KEY, TEXT VARCHAR(200))
            )
            Database t::Ref
            (
                Table SECURITY (SYM VARCHAR(8) PRIMARY KEY, NAME VARCHAR(80))
            )

            ###Lakehouse
            Ingest t::Feed Delta<JSON>
            [
              TRADES( |#>{t::Topics."tp.trades.v1"}# ) pk=[ ID ] writeMode=AppendOnly;
              QUOTES( |#>{t::Topics."tp.quotes.v1"}# ) pk=[ SYM ] writeMode=BatchMilestoned;
            ]
            Ingest t::Books Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='OP', deleteValues=['D', 'X'])
            [
              BOOKS( |#>{t::Topics."tp.books.v1"}# ) pk=[ BOOK ] writeMode=BatchMilestoned;
            ]
            Ingest t::News Delta<JSON>
            [
              NEWS( |#>{t::Topics."tp.news.v1"}# ) pk=[ STORY ] writeMode=AppendOnly;
            ]
            Ingest t::RefLoad Snapshot writeMode=BatchMilestoned schedule=Daily('06:00', 'America/New_York')
            [
              SECURITY( |#>{t::Ref.SECURITY}# ) pk=[ SYM ];
            ]

            ###Relational
            Database t::DB
            (
              include Ingest t::Feed
              include Ingest t::Books
              include Ingest t::News
            )

            ###Connection
            RelationalDatabaseConnection t::Server
            {
              store: t::DB;
              type: Deephaven;
              specification: Deephaven { host: 'localhost'; port: 10000; useTls: false; };
              auth: PreSharedKey { keyVaultReference: 'dh.psk'; };
            }
            RelationalDatabaseConnection t::InTab
            {
              store: t::DB;
              type: DuckDB;
              specification: DuckDB { };
              auth: Test;
            }
            RelationalDatabaseConnection t::Brokers
            {
              store: t::Topics;
              type: Kafka;
              specification: Kafka { bootstrapServers: '127.0.0.1:19092'; };
              auth: Test;
            }
            RelationalDatabaseConnection t::World
            {
              store: t::Topics;
              type: Simulated;
              specification: Simulated { world: 'market'; };
              auth: Test;
            }
            """;


    private static final String DEPLOYMENT = """
            ###Lakehouse
            Deployment t::InTabDeployment
            {
              deploys: [ t::Feed, t::News ];
              sources: [ t::World: [ t::Topics ] ];
              live: t::InTab keep [ appended: LastRows(500), milestoned: current, NEWS: LastRows(40) ];
            }
            """;

    @Test
    void aTabKeepsWhatItsDeploymentSays() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT);
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::InTabDeployment"));
        com.legend.model.IngestDefinition feed = ctx.findIngest("t::Feed").orElseThrow();
        // an appended dataset its scope's rule, a named one its own, a milestoned one its current version (no rows)
        assertEquals(500L, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment", feed, "TRADES"));
        assertEquals(40L, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment",
                ctx.findIngest("t::News").orElseThrow(), "NEWS"));
        assertEquals(null, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment", feed, "QUOTES"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.keptRows(ctx,
                "t::InTabDeployment", ctx.findIngest("t::Books").orElseThrow(), "BOOKS")).getMessage()
                .contains("lands no dataset BOOKS of t::Books"));
        // a Deephaven server's plan is not the tab's road
        assertTrue(assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.deephaven(ctx,
                "t::InTabDeployment")).getMessage().contains("lands by its ingests' plans"));
    }

    /** A live target lands a materialized view, a database lite runs a host's loads on and a server whose tables are
     *  made at its start alike: beside a topic's datasets or in an ingest of views alone, it needs no keep, a page
     *  lists it where its deployment holds it, and a query reads it. */
    @Test
    void aLiveTargetLandsAView() {
        String views = """
                Ingest t::Seen Delta<JSON>
                [
                  TRADES( |#>{t::Topics."tp.trades.v1"}# ) pk=[ ID ] writeMode=AppendOnly;
                  DEAR( |#I{t::Seen.TRADES}#->filter(r|$r.PX > 100.0) ) writeMode=AppendOnly;
                ]
                Ingest t::Views
                [
                  CHEAP( |#I{t::Seen.TRADES}#->filter(r|$r.PX < 1.0) ) writeMode=AppendOnly;
                ]
                Ingest t::Parted
                [
                  BY_DAY( |#I{t::Seen.TRADES}#->select(~[ID, DAY, PX]) ) pk=[ ID ] ingestPartitionColumns=[ DAY ]
                    writeMode=BatchMilestoned;
                ]
                Ingest t::Cleaned
                [
                  ONCE( |#I{t::Seen.TRADES}#->select(~[ID, PX]) ) writeMode=AppendOnly
                    preprocessors=[ FilterOutExactDuplicateRecords ];
                ]
                """;
        String sources = "sources: [ t::World: [ t::Topics ] ]; ";
        String inTab = sources + "live: t::InTab keep [ appended: LastRows(500) ];";
        String onServer = "sources: [ t::Brokers: [ t::Topics ] ]; live: t::Server keep [ appended: LastRows(500) ];";
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + "###Lakehouse\n" + views
                + "Deployment t::InTabDeployment { deploys: [ t::Seen ]; " + inTab + " }\n"
                + "Deployment t::OfViews { deploys: [ t::Seen, t::Views ]; " + inTab + " }\n"
                + "Deployment t::OfParts { deploys: [ t::Seen, t::Parted ]; " + inTab + " }\n"
                + "Deployment t::OfCleaned { deploys: [ t::Seen, t::Cleaned ]; " + inTab + " }\n"
                + "Deployment t::Served { deploys: [ t::Seen ]; " + onServer + " }\n"
                + "Deployment t::ServedViews { deploys: [ t::Seen, t::Views ]; " + onServer + " }\n");
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::InTabDeployment"));
        assertEquals(500L, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment", ctx.findIngest("t::Seen").orElseThrow(),
                "TRADES"));
        // a view keeps what its function answers: no rule of the deployment's says how many rows
        assertTrue(assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.keptRows(ctx,
                "t::InTabDeployment", ctx.findIngest("t::Seen").orElseThrow(), "DEAR")).getMessage()
                .contains("lands no dataset DEAR of t::Seen"));
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::OfViews"));
        DeploymentPlanner.Table dear = DeploymentPlanner.tables(ctx).stream().filter(t -> t.name().equals("DEAR"))
                .findFirst().orElseThrow();
        assertTrue(dear.on().containsAll(List.of("t::InTabDeployment", "t::OfViews")), dear.toString());
        Compiler.query(ctx, "|#I{t::Seen.DEAR}#").executionPlan("t::InTabDeployment");
        Compiler.query(ctx, "|#I{t::Views.CHEAP}#").executionPlan("t::OfViews");
        // a view's partitions are of its key, there as on a history target
        List<String> ofParts = DeploymentPlanner.validate(ctx, "t::OfParts");
        assertTrue(ofParts.stream().anyMatch(p -> p.contains("the deployment t::OfParts's ingest t::Parted's materialized"
                + " view BY_DAY is partitioned by [DAY] (ingestPartitionColumns), which its key [ID] does not hold")),
                ofParts.toString());
        // and its rows are what its function gives: a setting that cleans a delivery's is refused by name
        assertEquals(List.of("the deployment t::OfCleaned's ingest t::Cleaned's materialized view ONCE has its rows cleaned"
                + " (preprocessors=[ ... ]), which a live target does not do: a view's rows are what its function gives"),
                DeploymentPlanner.validate(ctx, "t::OfCleaned"));
        // a server whose tables are made at its start makes each view after them
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::Served"));
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::ServedViews"));
        assertTrue(dear.on().containsAll(List.of("t::Served", "t::ServedViews")), dear.toString());
        Compiler.query(ctx, "|#I{t::Seen.DEAR}#").executionPlan("t::Served");
        Compiler.query(ctx, "|#I{t::Views.CHEAP}#").executionPlan("t::ServedViews");
        assertEquals(List.of("DEAR", "CHEAP"), DeploymentPlanner.deephaven(ctx, "t::ServedViews").views().stream()
                .map(DeephavenLoad.View::name).toList());
    }

    /** A data product over the stores: its model group's mapping maps classes onto QUOTES and NEWS; its access point
     *  reads TRADES. Deployed, it lands exactly those three datasets -- upstream's dependencyDatasets. */
    private static final String PRODUCT = """
            ###Pure
            Class t::Quote { sym: String[1]; }
            Class t::Story { id: String[1]; }

            ###Mapping
            Mapping t::M
            (
              t::Quote: Relational { ~mainTable [t::DB] QUOTES sym: [t::DB] QUOTES.SYM }
              t::Story: Relational { ~mainTable [t::DB] NEWS id: [t::DB] NEWS.STORY }
            )

            ###DataProduct
            DataProduct t::Product
            {
              accessPoints: [
                model ('The classes') Model { mapping: t::M; } [
                  tape: LH(|#>{t::DB.TRADES}#)
                ]
              ]
            }
            """;

    private static String deploysTheProduct() {
        return """
                ###Lakehouse
                Deployment t::InTabDeployment
                {
                  deploys: [ t::Product ];
                  sources: [ t::World: [ t::Topics ] ];
                  live: t::InTab keep [ appended: LastRows(500), milestoned: current ];
                }
                """;
    }

    @Test
    void aDeployedDataProductLandsTheDatasetsItReads() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + PRODUCT + deploysTheProduct());
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::InTabDeployment"));
        // TRADES (its access point), QUOTES and NEWS (its mapping's main tables) are landed; BOOKS is not read
        assertEquals(500L, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment",
                ctx.findIngest("t::Feed").orElseThrow(), "TRADES"));
        assertEquals(null, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment",
                ctx.findIngest("t::Feed").orElseThrow(), "QUOTES"));
        assertEquals(500L, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment",
                ctx.findIngest("t::News").orElseThrow(), "NEWS"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.keptRows(ctx,
                "t::InTabDeployment", ctx.findIngest("t::Books").orElseThrow(), "BOOKS")).getMessage()
                .contains("lands no dataset BOOKS of t::Books"));
        // a table the product reads that no ingest makes is named: nothing would land it
        List<String> found = DeploymentPlanner.validate(Compiler.compileModel(STORES + PRODUCT.replace(
                "LH(|#>{t::DB.TRADES}#)", "LH(|#>{t::Ref.SECURITY}#)") + deploysTheProduct()), "t::InTabDeployment");
        assertTrue(found.stream().anyMatch(p -> p.contains("data product t::Product reads the table SECURITY of t::Ref,"
                + " which no ingest makes")), found.toString());
        // wherever the read is written: in a column's lambda, and in a function of the model the access point calls
        for (String func : List.of("LH(|#>{t::DB.TRADES}#->extend(~n: r|#>{t::Ref.SECURITY}#->size()))",
                "LH(|t::securities())")) {
            List<String> named = DeploymentPlanner.validate(Compiler.compileModel(STORES + SECURITIES + PRODUCT.replace(
                    "LH(|#>{t::DB.TRADES}#)", func) + deploysTheProduct()), "t::InTabDeployment");
            assertTrue(named.stream().anyMatch(p -> p.contains("data product t::Product reads the table SECURITY of"
                    + " t::Ref, which no ingest makes")), func + " -> " + named);
        }
    }

    /** An access point read inside another's function ({@code #P{product.accessPoint}#}, docs/designs/
     *  2026-12-18-querying-data-products.md) reads what that one's function reads: a table an ingest makes is landed,
     *  one no ingest makes is named, as when the read is written directly; an access point the model lacks is named. */
    @Test
    void aDeployedDataProductLandsWhatItReadsThroughAnotherAccessPoint() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + OTHER + PRODUCT.replace(
                "LH(|#>{t::DB.TRADES}#)", "LH(|#P{t::Other.trades}#)") + deploysTheProduct());
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::InTabDeployment"));
        assertEquals(500L, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment",
                ctx.findIngest("t::Feed").orElseThrow(), "TRADES"));
        List<String> named = DeploymentPlanner.validate(Compiler.compileModel(STORES + OTHER + PRODUCT.replace(
                "LH(|#>{t::DB.TRADES}#)", "LH(|#P{t::Other.sec}#)") + deploysTheProduct()), "t::InTabDeployment");
        assertTrue(named.stream().anyMatch(p -> p.contains("data product t::Product reads the table SECURITY of t::Ref,"
                + " which no ingest makes")), named.toString());
        List<String> missing = DeploymentPlanner.validate(Compiler.compileModel(STORES + OTHER + PRODUCT.replace(
                "LH(|#>{t::DB.TRADES}#)", "LH(|#P{t::Other.nope}#)") + deploysTheProduct()), "t::InTabDeployment");
        assertTrue(missing.stream().anyMatch(p -> p.contains("data product t::Product reads #P{t::Other.nope}#,"
                + " refused: the data product t::Other has no access point 'nope'")), missing.toString());
        // one read with values lands what the function reads; another read of it with too few is named beside it
        com.legend.compiler.element.ModelContext given = Compiler.compileModel(STORES + OTHER + PRODUCT.replace(
                "LH(|#>{t::DB.TRADES}#)", "LH(|#P{t::Other.above(1.5)}#)") + deploysTheProduct());
        assertEquals(List.of(), DeploymentPlanner.validate(given, "t::InTabDeployment"));
        assertEquals(500L, DeploymentPlanner.keptRows(given, "t::InTabDeployment",
                given.findIngest("t::Feed").orElseThrow(), "TRADES"));
        List<String> few = DeploymentPlanner.validate(Compiler.compileModel(STORES + OTHER + PRODUCT.replace(
                "LH(|#>{t::DB.TRADES}#)", "LH(|#P{t::Other.above(1.5)}#->concatenate(#P{t::Other.above}#))")
                + deploysTheProduct()), "t::InTabDeployment");
        assertTrue(few.stream().anyMatch(p -> p.contains("data product t::Product reads #P{t::Other.above}#, refused:"
                + " the access point t::Other.above takes 1 value (px), and it is read with no values")),
                few.toString());
    }

    /** An access point that names the ingest itself ({@code #I{ingest.DATASET}#}) reads that dataset, as one that reads
     *  its table through a store does. */
    @Test
    void aDeployedDataProductLandsTheDatasetsItReadsByName() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + PRODUCT.replace(
                "LH(|#>{t::DB.TRADES}#)", "LH(|#I{t::Feed.TRADES}#)") + deploysTheProduct());
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::InTabDeployment"));
        assertEquals(500L, DeploymentPlanner.keptRows(ctx, "t::InTabDeployment",
                ctx.findIngest("t::Feed").orElseThrow(), "TRADES"));
        List<String> missing = DeploymentPlanner.validate(Compiler.compileModel(STORES + PRODUCT.replace(
                "LH(|#>{t::DB.TRADES}#)", "LH(|#I{t::Feed.NOPE}#)") + deploysTheProduct()), "t::InTabDeployment");
        assertTrue(missing.stream().anyMatch(p -> p.contains("the table NOPE of t::Feed, which no ingest makes")),
                missing.toString());
    }

    /** A product the deployment does not deploy, whose access points another's functions read. */
    private static final String OTHER = """
            ###DataProduct
            DataProduct t::Other
            {
              accessPoints: [
                g [
                  trades: LH(|#>{t::DB.TRADES}#),
                  above: LH(px: Float[1]|#>{t::DB.TRADES}#->filter(t|$t.PX > $px)),
                  sec: LH(|#>{t::Ref.SECURITY}#)
                ]
              ]
            }
            """;

    /** A function of the model that reads a table no ingest makes: an access point that calls it reads that table. */
    private static final String SECURITIES = """
            ###Pure
            function t::securities(): meta::pure::metamodel::relation::Relation<Any>[1]
            {
              #>{t::Ref.SECURITY}#
            }
            """;

    private static List<String> problems(String deployment) {
        return DeploymentPlanner.validate(Compiler.compileModel(STORES + deployment), "t::InTabDeployment");
    }

    private static void refused(String body, String message) {
        String deployment = "###Lakehouse\nDeployment t::InTabDeployment\n{\n" + body + "\n}\n";
        List<String> found = problems(deployment);
        assertTrue(found.stream().anyMatch(p -> p.contains(message)), body + " -> " + found);
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + deployment);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.keptRows(ctx,
                "t::InTabDeployment", ctx.findIngest("t::Feed").orElseThrow(), "TRADES"));
        assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    /** A partitioned dataset lands in a tab, where a milestoned one's partitions are part of its key, and on no Deephaven
     *  server; a deployment that lands none of what it cannot is not refused. */
    @Test
    void aPartitionedDatasetIsRefusedWhereItCannotLand() {
        String partitions = "'s ingest t::Feed's dataset %s is partitioned by [%s] (ingestPartitionColumns), ";
        String trades = STORES.replace("pk=[ ID ] writeMode=AppendOnly;",
                "pk=[ ID ] writeMode=AppendOnly ingestPartitionColumns=[ DAY ];");
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(trades + DEPLOYMENT + ON_DEEPHAVEN);
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::InTabDeployment"));
        assertEquals(List.of("the deployment t::OnDeephaven" + partitions.formatted("TRADES", "DAY")
                + "and a Deephaven server's loader lands no dataset by partition"), DeploymentPlanner.validate(ctx,
                        "t::OnDeephaven"));
        String quotes = STORES.replace("pk=[ SYM ] writeMode=BatchMilestoned;",
                "pk=[ SYM ] writeMode=BatchMilestoned ingestPartitionColumns=[ BID ];");
        assertEquals(List.of("the deployment t::InTabDeployment" + partitions.formatted("QUOTES", "BID") + "which its key"
                + " [SYM] does not hold: a key could be current in two partitions at once (add it to pk)"),
                DeploymentPlanner.validate(Compiler.compileModel(quotes + DEPLOYMENT), "t::InTabDeployment"));
        assertEquals(List.of(), DeploymentPlanner.validate(Compiler.compileModel(quotes + PRODUCT.replace(
                "  t::Quote: Relational { ~mainTable [t::DB] QUOTES sym: [t::DB] QUOTES.SYM }\n", "")
                + deploysTheProduct()), "t::InTabDeployment"));
    }

    /** A source is read by its specification and a target by its type: a connection written with one kind's type and
     *  another's specification is named, as a runtime's is (database.Databases). */
    @Test
    void aSourceOrATargetOfTwoKindsIsNamed() {
        List<String> source = DeploymentPlanner.validate(Compiler.compileModel(
                STORES.replace("type: Simulated;", "type: DuckDB;") + DEPLOYMENT), "t::InTabDeployment");
        assertTrue(source.stream().anyMatch(p -> p.contains("'s source: ") && p.contains("connection 't::World' is"
                + " declared 'type: DuckDB' with a Simulated specification")), source.toString());
        List<String> target = DeploymentPlanner.validate(Compiler.compileModel(
                STORES.replace("specification: DuckDB { };", "specification: Simulated { world: 'market'; };")
                        + DEPLOYMENT), "t::InTabDeployment");
        assertTrue(target.stream().anyMatch(p -> p.contains("'s live target: ") && p.contains("connection 't::InTab' is"
                + " declared 'type: DuckDB' with a Simulated specification")), target.toString());
    }

    @Test
    void eachCheckIsRefusedByName() {
        String sources = "sources: [ t::World: [ t::Topics ] ];";
        String keep = "live: t::InTab keep [ appended: LastRows(500), milestoned: current ];";
        refused("deploys: [ t::Feed, t::DB ]; " + sources + keep, "deploys t::DB, which is no Ingest or DataProduct");
        // a tab's own DuckDB lands from the world simulated in it: its sources Simulated, never a cluster's brokers
        refused("deploys: [ t::Feed ]; " + keep,
                "bind to no Simulated connection: a tab lands from the world simulated in it");
        refused("deploys: [ t::Feed ]; sources: [ t::Brokers: [ t::Topics ] ]; " + keep,
                "bind to no Simulated connection: a tab lands from the world simulated in it");
        refused("deploys: [ t::Feed ]; sources: [ t::World: [ t::Topics ], t::World: [ t::Topics ] ]; " + keep,
                "2 Simulated connections");
        refused("deploys: [ t::Feed ]; sources: [ t::Nope: [ t::Topics ] ]; " + keep,
                "source t::Nope is no connection");
        refused("deploys: [ t::Feed ]; sources: [ t::World: [ t::Nowhere ] ]; " + keep,
                "feeds t::Nowhere, which is no Database or Ingest");
        refused("deploys: [ t::Feed ]; " + sources + " live: t::InTab keep [ milestoned: current ];",
                "TRADES keeps nothing on the live target");
        refused("deploys: [ t::Feed ]; " + sources + " live: t::InTab keep [ appended: all ];",
                "QUOTES keeps nothing on the live target");
        refused("deploys: [ t::Feed ]; " + sources + " live: t::InTab keep [ appended: all, QUOTES: LastRows(9) ];",
                "QUOTES is milestoned and keeps LastRows(9)");
        refused("deploys: [ t::Feed ]; " + sources + " live: t::InTab keep [ appended: all, TRADES: current,"
                + " milestoned: current ];", "TRADES is appended and keeps current");
        refused("deploys: [ t::Feed ]; " + sources + " live: t::InTab keep [ appended: all, milestoned: versions ];",
                "every version is the history tier's");
        refused("deploys: [ t::Feed ]; " + sources + " live: t::InTab keep [ appended: Last('PT8H'),"
                + " milestoned: current ];", "a span of time is not kept on a live target yet");
        refused("deploys: [ t::Feed ]; " + sources + " live: t::InTab keep [ appended: current, milestoned: current ];",
                "keeps appended datasets by a rule of the other write mode");
        refused("deploys: [ t::Feed ]; " + sources + " live: t::InTab keep [ appended: all, milestoned: current,"
                + " ELSEWHERE: all ];", "keeps ELSEWHERE, which is no dataset of an ingest it deploys");
        refused("deploys: [ t::Feed ]; " + sources + " " + keep + " history: t::InTab keep [ appended: all ];",
                "history target t::InTab is a database in the memory of the program that opens it");
        refused("deploys: [ t::Feed ]; " + sources + " " + keep.replace("InTab", "InTab as Iceberg"),
                "live target t::InTab says as Iceberg: a live target keeps what is asked now in tables of its own");
        // a live target is a database lite runs a host's loads on: a topic store's brokers are none
        refused("deploys: [ t::Feed ]; " + sources + " live: t::Brokers keep [ appended: all, milestoned: current ];",
                "live target t::Brokers is a Kafka connection");
        refused("deploys: [ t::Feed, t::RefLoad ]; sources: [ t::World: [ t::Topics, t::Ref ] ]; " + keep,
                "lands by Snapshot on a schedule, which a live target does not land yet");
        assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.validate(Compiler.compileModel(STORES),
                "t::Missing"));
    }

    // ---- a Deephaven server: its plan for lite's loader, and what a runtime that connects to it must find there

    private static final String ON_DEEPHAVEN = """
            ###Lakehouse
            Deployment t::OnDeephaven
            {
              deploys: [ t::Feed, t::Books, t::News ];
              sources: [ t::Brokers: [ t::Topics ] ];
              live: t::Server keep [ appended: LastRows(500), milestoned: current, NEWS: all ];
            }
            """;

    private static DeephavenLoad.Plan plan(String deployment) {
        return DeploymentPlanner.deephaven(Compiler.compileModel(STORES + deployment), "t::OnDeephaven");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> table(Map<String, Object> plan, String name) {
        for (Object t : (List<Object>) plan.get("tables")) {
            if (((Map<String, Object>) t).get("name").equals(name)) {
                return (Map<String, Object>) t;
            }
        }
        throw new AssertionError("no table " + name + " in " + plan);
    }

    @Test
    void eachLandingTableIsDataForTheLoader() {
        Map<String, Object> data = plan(ON_DEEPHAVEN).data();
        assertEquals("legend.deephaven.load", data.get("kind"));
        assertEquals(DeephavenLoad.VERSION, data.get("version"));
        assertEquals("t::OnDeephaven", data.get("deployment"));
        assertEquals(Map.of("name", "TRADES", "source", Map.of("kind", "topic", "topic", "tp.trades.v1",
                "brokers", "127.0.0.1:19092"), "format", "JSON",
                "columns", List.of(Map.of("name", "ID", "type", "java.lang.String"),
                        Map.of("name", "AT", "type", "java.time.Instant"), Map.of("name", "PX", "type", "double"),
                        Map.of("name", "DAY", "type", "java.time.LocalDate")),
                "keep", Map.of("kind", "rows", "rows", 500L)), table(data, "TRADES"));
        // a milestoned dataset: its current version a key, its milestoning columns named, the delete indicator's values
        Map<String, Object> milestones = Map.of("digest", "LAKE_DIGEST", "batchIn", "LAKE_IN_ID",
                "batchOut", "LAKE_OUT_ID", "openBatch", 999_999_999L, "partitionPrefix", 1_000_000_000_000L);
        Map<String, Object> quotes = table(data, "QUOTES");
        assertEquals(List.of(Map.of("name", "SYM", "type", "java.lang.String"), Map.of("name", "BID", "type", "double")),
                quotes.get("columns"), "the record's columns alone");
        assertEquals(Map.of("kind", "current", "key", List.of("SYM"), "milestones", milestones), quotes.get("keep"));
        assertEquals(Map.of("kind", "current", "key", List.of("BOOK"), "milestones", milestones,
                "delete", Map.of("field", "OP", "values", List.of("D", "X"))), table(data, "BOOKS").get("keep"));
        // a dataset's own rule over its write mode's
        assertEquals(Map.of("kind", "all"), table(data, "NEWS").get("keep"));
        assertEquals(List.of("TRADES", "QUOTES", "BOOKS", "NEWS"), ((List<?>) data.get("tables")).stream()
                .map(t -> ((Map<?, ?>) t).get("name")).toList(), "the deploys' order, each ingest's datasets in its");
        assertEquals(List.of(), DeploymentPlanner.validate(Compiler.compileModel(STORES + ON_DEEPHAVEN),
                "t::OnDeephaven"));
    }

    private static final String SERVED_VIEWS = """
            ###Lakehouse
            Ingest t::Seen Delta<JSON>
            [
              TRADES( |#>{t::Topics."tp.trades.v1"}# ) pk=[ ID ] writeMode=AppendOnly;
              DEAR( |#I{t::Seen.TRADES}#->filter(r|$r.PX > 100.0)->select(~[ID, PX]) ) writeMode=AppendOnly;
            ]
            Ingest t::Views
            [
              BUSY( |#I{t::Views.BY_DAY}#->filter(r|$r.N > 1)->select(~[DAY, N]) ) writeMode=AppendOnly;
              BY_DAY( |#I{t::Seen.TRADES}#->groupBy(~[DAY], ~[N: x | $x.ID : y | $y->count()]) ) pk=[ DAY ]
                writeMode=BatchMilestoned;
            ]
            Ingest t::Unmade
            [
              LATE( |#I{t::Seen.TRADES|incoming}#->select(~[ID, PX]) ) writeMode=AppendOnly;
              OVER_LATE( |#I{t::Unmade.LATE}#->select(~[ID]) ) writeMode=AppendOnly;
              TIMED( |#I{t::Seen.TRADES}#->filter(r|$r.AT < now())->select(~[ID]) ) writeMode=AppendOnly;
              ASKED( |#I{t::Seen.TRADES}#->filter(r|$r.ID == currentUserId())->select(~[ID]) ) writeMode=AppendOnly;
              DRAWN( |#I{t::Seen.TRADES}#->filter(r|$r.PX > random())->select(~[ID]) ) writeMode=AppendOnly;
              SPACED( |#I{t::Seen.TRADES}#->select(~[ID])->extend(~'Trade Date': r|1) ) writeMode=AppendOnly;
              WORDED( |#I{t::Seen.TRADES}#->select(~[ID])->extend(~class: r|1) ) writeMode=AppendOnly;
              HELPED( |#I{t::Seen.TRADES}#->select(~[ID])->extend(~__c1: r|1) ) writeMode=AppendOnly;
              double( |#I{t::Seen.TRADES}#->select(~[ID]) ) writeMode=AppendOnly;
              ROUND( |t::round() ) writeMode=AppendOnly;
            ]
            Ingest t::Grouped datasetGroup=desk
            [
              G( |#I{t::Seen.TRADES}#->select(~[ID]) ) writeMode=AppendOnly;
            ]
            Ingest t::Elsewhere
            [
              NOWHERE( |#I{t::Seen.TRADES}#->select(~[ID]) ) writeMode=AppendOnly;
            ]
            Deployment t::Served
            {
              deploys: [ t::Seen, t::Views, t::Unmade, t::Grouped ]; sources: [ t::Brokers: [ t::Topics ] ];
              live: t::Server keep [ appended: LastRows(500) ];
            }

            ###Relational
            Database t::Lake
            (
              include Ingest t::Seen
              include Ingest t::Views
              include Ingest t::Unmade
              include Ingest t::Elsewhere
            )

            ###Runtime
            Runtime t::LakeOnServer
            {
              mappings: [ ];
              connections: [ t::Lake: [ live: t::Server ] ];
            }

            ###Pure
            function t::round(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            { #I{t::Unmade.ROUND}#->select(~[ID]) }
            """;

    /** A server whose tables are made at its start makes each materialized view from its plan: the request the
     *  planner wrote for the view's function, where the loader writes its own ids, the view's columns as the server
     *  holds them, the views it reads, each before it, and for a view kept by key the milestoning columns the loader
     *  fills. A view its plans refuse is left out and said of that view alone; what a view declares is the
     *  deployment's to check. */
    @Test
    @SuppressWarnings("unchecked")
    void aServerMakesEachViewFromItsPlan() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + SERVED_VIEWS);
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::Served"));
        Map<String, Object> data = DeploymentPlanner.deephaven(ctx, "t::Served").data();
        assertEquals(List.of("TRADES"), ((List<Map<String, Object>>) data.get("tables")).stream().map(t -> t.get("name"))
                .toList());
        List<Map<String, Object>> views = (List<Map<String, Object>>) data.get("views");
        assertEquals(List.of("DEAR", "BY_DAY", "BUSY"), views.stream().map(v -> v.get("name")).toList(),
                "a view after the views it reads, whatever their order in the model");
        Map<String, Object> dear = views.get(0);
        assertEquals(List.of(Map.of("name", "ID", "type", "java.lang.String"), Map.of("name", "PX", "type", "double")),
                dear.get("columns"));
        assertEquals(List.of(), dear.get("reads"));
        assertTrue(!dear.containsKey("milestones"), dear.toString());
        // its request is the wire's bytes of its function as a query on the deployment, an id's place for each table it
        // exports: the store's table it reads, then the view
        byte[] bytes = java.util.Base64.getDecoder().decode((String) dear.get("request"));
        assertTrue(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).contains("s/TRADES"));
        List<Integer> ids = (List<Integer>) dear.get("ids");
        assertEquals(2, ids.size());
        assertTrue(ids.stream().allMatch(at -> at >= 1 && at + 4 <= bytes.length), ids.toString());
        assertEquals(java.util.Objects.requireNonNull(Compiler.query(ctx, "|#I{t::Seen.TRADES}#->filter(r|$r.PX > 100.0)"
                + "->select(~[ID, PX])").plan("t::Served").statement().request()).bytes(), dear.get("request"));
        // a view kept by key: its own columns, and the three the loader fills as it fills a milestoned table's
        Map<String, Object> byDay = views.get(1);
        assertEquals(List.of(Map.of("name", "DAY", "type", "java.time.LocalDate"), Map.of("name", "N", "type", "long")),
                byDay.get("columns"));
        assertEquals(Map.of("digest", "LAKE_DIGEST", "batchIn", "LAKE_IN_ID", "batchOut", "LAKE_OUT_ID",
                "openBatch", 999_999_999L, "delivery", 1), byDay.get("milestones"));
        Map<String, Object> busy = views.get(2);
        assertEquals(List.of("BY_DAY"), busy.get("reads"));
        assertTrue(new String(java.util.Base64.getDecoder().decode((String) busy.get("request")),
                java.nio.charset.StandardCharsets.ISO_8859_1).contains("s/BY_DAY"));

        // a view the server's plan cannot make is said of that view, and of what reads it, by the list of tables
        Map<String, String> why = new java.util.LinkedHashMap<>();
        Map<String, List<String>> on = new java.util.LinkedHashMap<>();
        for (DeploymentPlanner.Table t : DeploymentPlanner.tables(ctx)) {
            why.put(t.name(), String.valueOf(t.why()));
            on.put(t.name(), t.on());
        }
        for (String made : List.of("TRADES", "DEAR", "BY_DAY", "BUSY")) {
            assertEquals(List.of("t::Served"), on.get(made), made);
        }
        String cannot = "the deployment t::Served's live target cannot land it: ";
        assertEquals(cannot + "the view t::Unmade.LATE reads the batches it has not read yet (|incoming): a live target"
                + " keeps no batches, so an incremental view is for a history target", why.get("LATE"));
        assertTrue(why.get("OVER_LATE").startsWith(cannot + "the query reads the materialized view t::Unmade.LATE, which"
                + " its live target cannot land ("), why.get("OVER_LATE"));
        // the clock, who is querying and a value drawn afresh: the server's dialect writes none of them, and says so
        // before the view's own check, which stands behind it, is reached
        assertTrue(why.get("TIMED").startsWith(cannot + "the time now (NOW) reached Deephaven"), why.get("TIMED"));
        assertEquals(cannot + "function CURRENT_USER_FN reached Deephaven: no shape yet", why.get("ASKED"));
        assertEquals(cannot + "function RANDOM reached Deephaven: no shape yet", why.get("DRAWN"));
        // a name the server does not take, or that the request would answer under another: the view's own fact too
        for (Map.Entry<String, String> named : Map.of("SPACED", "SPACED's column: 'Trade Date'", "WORDED",
                "WORDED's column: 'class'", "HELPED", "HELPED's column: '__c1'", "double", "double: 'double'").entrySet()) {
            assertEquals(cannot + "the view " + named.getValue() + " is no name a Deephaven table or column takes here",
                    why.get(named.getKey()));
        }
        assertEquals(cannot + "the view t::Grouped.G is in the dataset group desk: a server whose tables are made at"
                + " its start has one namespace of tables", why.get("G"));
        assertEquals(cannot + "the view t::Unmade.ROUND reads itself (t::Unmade.ROUND -> t::Unmade.ROUND): a view's function"
                + " cannot read its own view", why.get("ROUND"));
        assertEquals("no deployment loads it", why.get("NOWHERE"));

        // the check on connect asks for the tables alone: a view not made refuses the queries that read it
        for (String runs : List.of("t::Served", "t::LakeOnServer")) {
            assertEquals(List.of("TRADES"), DeploymentPlanner.onConnect(ctx, runs).stream()
                    .map(DeploymentPlanner.Held::table).toList(), runs);
        }
        // a read of a view is checked against what the plan makes it: each column in the type the server holds it in
        for (String runs : List.of("t::Served", "t::LakeOnServer")) {
            com.legend.executionplan.ExecutionPlan.Request.Declared read = java.util.Objects.requireNonNull(Compiler.query(
                    ctx, runs.equals("t::Served") ? "|#>{t::Views.BY_DAY}#" : "|#>{t::Lake.BY_DAY}#").plan(runs).statement()
                    .request()).exports().stream().map(com.legend.executionplan.ExecutionPlan.Request.Export::declared)
                    .filter(java.util.Objects::nonNull).findFirst().orElseThrow();
            assertEquals("BY_DAY", read.table(), runs);
            assertEquals(List.of("DAY java.time.LocalDate", "N long", "LAKE_DIGEST java.lang.String", "LAKE_IN_ID long",
                    "LAKE_OUT_ID long"), read.columns().stream().map(c -> c.column() + " " + c.type()).toList(), runs);
        }
        // a query on the deployment that reads a view the plan leaves out is refused by name; on a runtime bound to
        // the server, where nothing else says what the server holds, so is a view no deployment lands there
        refusedOn(ctx, "t::Served", "|#I{t::Unmade.LATE}#", "the query reads the materialized view t::Unmade.LATE, which"
                + " its live target cannot land (the view t::Unmade.LATE reads the batches it has not read yet");
        refusedOn(ctx, "t::LakeOnServer", "|#>{t::Lake.LATE}#", "the query reads the materialized view t::Unmade.LATE on"
                + " the connection t::Server, a server whose tables are made at its start: the deployment t::Served's"
                + " live target cannot land it (the view t::Unmade.LATE reads the batches it has not read yet");
        refusedOn(ctx, "t::LakeOnServer", "|#>{t::Lake.NOWHERE}#", "the query reads the materialized view"
                + " t::Elsewhere.NOWHERE on the connection t::Server, a server whose tables are made at its start: no"
                + " deployment lands it there");

        // two views of one name would be one table on the server: refused by name, never one of them left out
        String twice = SERVED_VIEWS.replace("Ingest t::Grouped datasetGroup=desk\n[\n  G(", "Ingest t::Grouped\n[\n  DEAR(");
        assertTrue(!twice.equals(SERVED_VIEWS));
        assertTrue(assertThrows(RuntimeException.class, () -> DeploymentPlanner.deephaven(Compiler.compileModel(STORES
                + twice), "t::Served")).getMessage().contains("the view DEAR is landed twice on one Deephaven server"));

        // what a view declares is the deployment's to check: a server's loader lands nothing by partition, and a
        // view's rows are cleaned by nothing
        String declared = STORES + SERVED_VIEWS.replace("pk=[ DAY ]\n", "pk=[ DAY ] ingestPartitionColumns=[ DAY ]\n")
                .replace("$r.PX > 100.0)->select(~[ID, PX]) ) writeMode=AppendOnly;", "$r.PX > 100.0)->select(~[ID, PX]) )"
                        + " writeMode=AppendOnly preprocessors=[ FilterOutExactDuplicateRecords ];");
        assertEquals(List.of("the deployment t::Served's ingest t::Seen's materialized view DEAR has its rows cleaned"
                + " (preprocessors=[ ... ]), which a live target does not do: a view's rows are what its function gives",
                "the deployment t::Served's ingest t::Views's materialized view BY_DAY is partitioned by [DAY]"
                        + " (ingestPartitionColumns), and a Deephaven server's loader lands nothing by partition"),
                DeploymentPlanner.validate(Compiler.compileModel(declared), "t::Served"));
    }

    /** A server whose tables are made at its start makes each access point of the data products deployed on it, as it
     *  makes a view: named for its product and itself, its request the one lite's own read of it is planned with, its
     *  columns as the server holds them. One it cannot make is said in the plan, with why. */
    @Test
    @SuppressWarnings("unchecked")
    void aServerMakesTheAccessPointsOfItsDataProducts() {
        String product = """
                ###DataProduct
                DataProduct t::shop::Desk
                {
                  accessPoints: [
                    tables ('What the desk reads') [
                      dear ('The dear trades'): LH(|#I{t::Seen.TRADES}#->filter(r|$r.PX > 100.0)->select(~[ID, PX, DAY])),
                      busy ('The busy days'): LH(|#I{t::Views.BUSY}#->filter(r|$r.N > 2)),
                      days ('A day and its trades'): LH(|#I{t::Views.BY_DAY}#->latest()->extend(~TWICE: r|$r.N * 2.5)),
                      of_day ('One day'): LH(day: StrictDate[1]|#I{t::Seen.TRADES}#->filter(r|$r.DAY == $day)),
                      elsewhere ('For another'): LH(Snowflake, |#I{t::Seen.TRADES}#),
                      mine ('Its reader\\'s own'): LH(|#I{t::Seen.TRADES}#->filter(r|$r.ID == currentUserId())),
                      late ('Of a view not made'): LH(|#I{t::Unmade.LATE}#->select(~[ID])),
                      spaced ('A name no server takes'): LH(|#I{t::Seen.TRADES}#->select(~[ID])->rename(~ID, ~'Trade Id'))
                    ]
                  ]
                }
                """;
        String deploys = "deploys: [ t::Seen, t::Views, t::Unmade, t::Grouped ]";
        assertTrue(SERVED_VIEWS.contains(deploys));
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + SERVED_VIEWS.replace(deploys,
                "deploys: [ t::Seen, t::Views, t::Unmade, t::Grouped, t::shop::Desk ]") + product);
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::Served"));
        Map<String, Object> data = DeploymentPlanner.deephaven(ctx, "t::Served").data();
        List<Map<String, Object>> views = (List<Map<String, Object>>) data.get("views");
        assertEquals(List.of("DEAR", "BY_DAY", "BUSY", "t__shop__Desk__dear", "t__shop__Desk__busy", "t__shop__Desk__days"),
                views.stream().map(v -> v.get("name")).toList(), "the access points after the views they read");
        Map<String, Object> dear = views.get(3);
        assertEquals(java.util.Objects.requireNonNull(Compiler.query(ctx, "|#P{t::shop::Desk.dear}#").plan("t::Served")
                .statement().request()).bytes(), dear.get("request"));
        assertEquals(List.of(Map.of("name", "ID", "type", "java.lang.String"), Map.of("name", "PX", "type", "double"),
                Map.of("name", "DAY", "type", "java.time.LocalDate")), dear.get("columns"));
        assertEquals(List.of(), dear.get("reads"));
        assertEquals(List.of("BUSY"), views.get(4).get("reads"));
        Map<String, Object> days = views.get(5);
        assertEquals(List.of("BY_DAY"), days.get("reads"));
        assertEquals(List.of("DAY java.time.LocalDate", "N long", "LAKE_DIGEST java.lang.String", "LAKE_IN_ID long",
                "LAKE_OUT_ID long", "TWICE double"), ((List<Map<String, Object>>) days.get("columns")).stream().map(c ->
                        c.get("name") + " " + c.get("type")).toList());
        assertTrue(!days.containsKey("milestones"), "read from the view, not filled by the loader");

        Map<Object, Object> why = new java.util.LinkedHashMap<>();
        ((List<Map<String, Object>>) data.get("unmade")).forEach(u -> why.put(u.get("accessPoint"), u.get("why")));
        assertEquals(List.of("of_day", "elsewhere", "mine", "late", "spaced"), why.keySet().stream().map(k ->
                ((String) k).substring("t::shop::Desk.".length())).toList());
        assertEquals("it takes parameters, and a table on a Deephaven server takes none: lite's own read of it gives them",
                why.get("t::shop::Desk.of_day"));
        assertEquals("its target is Snowflake", why.get("t::shop::Desk.elsewhere"));
        assertEquals("function CURRENT_USER_FN reached Deephaven: no shape yet", why.get("t::shop::Desk.mine"));
        assertTrue(((String) why.get("t::shop::Desk.late")).startsWith("the query reads the materialized view"
                + " t::Unmade.LATE, which its live target cannot land ("), (String) why.get("t::shop::Desk.late"));
        assertEquals("the view t__shop__Desk__spaced's column: 'Trade Id' is no name a Deephaven table or column takes"
                + " here", why.get("t::shop::Desk.spaced"));
    }

    /** A column type no Deephaven column holds (a VARBINARY) is a server's refusal alone: a tab's own DuckDB holds
     *  every declared type, so the tab's deployment of the same ingest validates and keeps its rows as before, and the
     *  server's names the column (PR #356's first audit, M2). */
    @Test
    void aTypeNoDeephavenColumnHoldsIsTheServersRefusalAlone() {
        String stores = STORES.replace("PX DOUBLE, DAY DATE)", "PX DOUBLE, DAY DATE, B VARBINARY(16))");
        assertTrue(stores.contains("DAY DATE, B VARBINARY(16))"));
        com.legend.compiler.element.ModelContext tab = Compiler.compileModel(stores + DEPLOYMENT);
        assertEquals(List.of(), DeploymentPlanner.validate(tab, "t::InTabDeployment"));
        assertEquals(500L, DeploymentPlanner.keptRows(tab, "t::InTabDeployment",
                tab.findIngest("t::Feed").orElseThrow(), "TRADES"));
        com.legend.compiler.element.ModelContext server = Compiler.compileModel(stores + ON_DEEPHAVEN);
        assertEquals(List.of("the deployment t::OnDeephaven's ingest t::Feed: column TRADES.B is VARBINARY(16), which"
                + " no Deephaven column holds yet"), DeploymentPlanner.validate(server, "t::OnDeephaven"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.deephaven(server,
                "t::OnDeephaven")).getMessage().contains("column TRADES.B is VARBINARY(16)"));
    }

    @Test
    void aDataProductDeployedToAServerLandsTheDatasetsItReads() {
        Map<String, Object> data = DeploymentPlanner.deephaven(Compiler.compileModel(STORES + PRODUCT + """
                ###Lakehouse
                Deployment t::OnDeephaven
                {
                  deploys: [ t::Product ];
                  sources: [ t::Brokers: [ t::Topics ] ];
                  live: t::Server keep [ appended: LastRows(500), milestoned: current ];
                }
                """), "t::OnDeephaven").data();
        assertEquals(List.of("TRADES", "QUOTES", "NEWS"), ((List<?>) data.get("tables")).stream()
                .map(t -> ((Map<?, ?>) t).get("name")).toList(), "BOOKS is not read: not landed");
    }

    /** A delivered ingest's files: read at its source's drop location, one a dataset, its rows the first delivery. */
    @Test
    void aDeliveredIngestsFilesAreReadAtItsDropLocation() {
        String drops = """
                ###Lakehouse
                Ingest t::Drops Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned
                [
                  POS( ID: Varchar(20)[1], QTY: Double ) pk=[ ID ];
                ]

                ###Connection
                RelationalDatabaseConnection t::Drop
                {
                  type: Files;
                  specification: Files { location: 'file:///tmp/t/drop/'; };
                  auth: Test;
                }
                """;
        String deployment = """
                ###Lakehouse
                Deployment t::OnDeephaven
                {
                  deploys: [ t::Drops ];
                  sources: [ t::Drop: [ t::Drops ] ];
                  live: t::Server keep [ milestoned: current ];
                }
                """;
        Map<String, Object> pos = table(DeploymentPlanner.deephaven(Compiler.compileModel(STORES + drops + deployment),
                "t::OnDeephaven").data(), "POS");
        assertEquals(Map.of("kind", "file", "url", "file:///tmp/t/drop/POS.csv"), pos.get("source"));
        assertEquals("CSV", pos.get("format"));
        assertEquals(Map.of("kind", "current", "key", List.of("ID"), "milestones", Map.of("digest", "LAKE_DIGEST",
                "batchIn", "LAKE_IN_ID", "batchOut", "LAKE_OUT_ID", "openBatch", 999_999_999L, "delivery", 1)),
                pos.get("keep"));
        List<String> found = DeploymentPlanner.validate(Compiler.compileModel(STORES + drops
                + deployment.replace("sources: [ t::Drop: [ t::Drops ] ];", "")), "t::OnDeephaven");
        assertTrue(found.stream().anyMatch(p -> p.contains("POS is delivered to t::Drops as files, which the"
                + " deployment's sources bind to no Files connection")), found.toString());
        RuntimeException parquet = assertThrows(RuntimeException.class, () -> DeploymentPlanner
                .deephaven(Compiler.compileModel(STORES + drops.replace("Snapshot<" + HEADED + ">", "Snapshot<Parquet>")
                        + deployment), "t::OnDeephaven"));
        assertTrue(parquet.getMessage().contains("only a CSV file is landed on Deephaven yet"), parquet.getMessage());
        List<String> written = DeploymentPlanner.validate(Compiler.compileModel(STORES + drops.replace(HEADED,
                HEADED.replace(")", ", timeZone='Asia/Tokyo')")) + deployment), "t::OnDeephaven");
        assertTrue(written.stream().anyMatch(p -> p.contains("says how its files write their dates and times")),
                written.toString());
        List<String> cleaned = DeploymentPlanner.validate(Compiler.compileModel(STORES + drops.replace("pk=[ ID ];",
                "pk=[ ID ] preprocessors=[ FilterOutExactDuplicateRecords ];") + deployment), "t::OnDeephaven");
        assertTrue(cleaned.stream().anyMatch(p -> p.contains("t::Drops.POS has its deliveries cleaned (preprocessors=[ ... ]),"
                + " which a live target does not do yet")), cleaned.toString());
        // a live target's readers read one layout: any other is refused, the one of a format that says nothing among them
        for (String other : List.of("CSV", "CSV(fieldDelimiter='|', parseHeader=true, quoteCharacter='\"')",
                "CSV(headerRowsToSkipCount=1, quoteCharacter='\"')")) {
            List<String> laidOut = DeploymentPlanner.validate(Compiler.compileModel(STORES + drops.replace(HEADED, other)
                    + deployment), "t::OnDeephaven");
            assertTrue(laidOut.stream().anyMatch(p -> p.contains("lays its files out otherwise than a live target reads them"
                    + " yet: with a comma between values, a double quote around one and a first line of the columns' names"
                    + " (CSV(parseHeader=true, quoteCharacter='\"'))")), other + ": " + laidOut);
        }
        // the same layout said in full is the same layout
        assertEquals(List.of(), DeploymentPlanner.validate(Compiler.compileModel(STORES + drops.replace(HEADED,
                "CSV(fieldDelimiter=',', recordDelimiter='\\n', headerRowsToSkipCount=1, parseHeader=true, quoteCharacter='\"',"
                        + " escapeCharacter='\"')") + deployment), "t::OnDeephaven"));
    }

    private static final String HEADED = "CSV(parseHeader=true, quoteCharacter='\"')";

    /** A field that marks a row deleted and is no column of its dataset: a live target reads the columns alone. */
    @Test
    void aFieldThatIsNoColumnMarksNoRowOnALiveTarget() {
        for (String live : List.of("t::InTab", "t::Server")) {
            List<String> found = DeploymentPlanner.validate(Compiler.compileModel(STORES + """
                    ###Lakehouse
                    Ingest t::Marked Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='OP', deleteValues=['D'])
                      writeMode=BatchMilestoned [ M( ID: Varchar(8)[1] ) pk=[ ID ]; ]
                    Deployment t::Live
                    {
                      deploys: [ t::Marked ];
                      sources: [ t::World: [ t::Topics ] ];
                      live: %s keep [ milestoned: current ];
                    }
                    """.formatted(live)), "t::Live");
            assertTrue(found.stream().anyMatch(p -> p.contains("ingest t::Marked: the ingest t::Marked's dataset M has no"
                    + " column 'OP', the field its ingest's delete indicator reads")), found.toString());
        }
    }

    /** A server's own checks (its sources a topic's brokers or a drop location, never the world in a tab), each
     *  refused by name by its validation and by its plan; the checks every live target shares are the tab's, above. */
    private static void refusedOnTheServer(String body, String message) {
        String deployment = "###Lakehouse\nDeployment t::OnDeephaven\n{\n" + body + "\n}\n";
        List<String> found = DeploymentPlanner.validate(Compiler.compileModel(STORES + deployment), "t::OnDeephaven");
        assertTrue(found.stream().anyMatch(p -> p.contains(message)), body + " -> " + found);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> plan(deployment));
        assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    @Test
    void eachOfAServersChecksIsRefusedByName() {
        String keep = "live: t::Server keep [ appended: LastRows(500), milestoned: current ];";
        refusedOnTheServer("deploys: [ t::Feed ]; " + keep, "which the deployment's sources bind to no Kafka connection");
        refusedOnTheServer("deploys: [ t::Feed ]; sources: [ t::Brokers: [ t::Topics ], t::Brokers: [ t::Topics ] ]; "
                + keep, "2 Kafka connections: a topic's brokers are one Kafka connection");
        // a server reads no world simulated in a tab
        refusedOnTheServer("deploys: [ t::Feed ]; sources: [ t::World: [ t::Topics ] ]; " + keep,
                "which the deployment's sources bind to no Kafka connection");
        refusedOnTheServer("deploys: [ t::Feed ]; sources: [ t::Brokers: [ t::Topics ] ]; live: t::Server keep"
                + " [ appended: Last('PT8H'), milestoned: current ];", "a span of time is not kept on a live target yet");
        refusedOnTheServer("deploys: [ t::RefLoad ]; sources: [ t::Brokers: [ t::Ref ] ]; " + keep,
                "lands by Snapshot on a schedule, which a live target does not land yet");
        // the server's type with a source's specification: named, as on a tab
        List<String> unpaired = DeploymentPlanner.validate(Compiler.compileModel(STORES.replace(
                "specification: Deephaven { host: 'localhost'; port: 10000; useTls: false; };",
                "specification: Files { location: 'file:///tmp/t/'; };") + ON_DEEPHAVEN), "t::OnDeephaven");
        assertTrue(unpaired.stream().anyMatch(p -> p.contains("'s live target: ") && p.contains("connection 't::Server'"
                + " is declared 'type: Deephaven' with a Files specification")), unpaired.toString());
    }

    private static final String RUNTIMES = """
            ###Pure
            Class t::Row { id: String[1]; }

            ###Connection
            JsonModelConnection t::Rows
            {
              class: t::Row;
              url: 'data:application/json,[]';
            }

            ###Runtime
            Runtime t::OnServer
            {
              mappings: [ ];
              connections: [ t::DB: [ live: t::Server ] ];
            }
            Runtime t::OnTab
            {
              mappings: [ ];
              connections: [ t::DB: [ live: t::InTab ] ];
            }
            Runtime t::OnServerBesideAModel
            {
              mappings: [ ];
              connections: [ t::DB: [ live: t::Server ], ModelStore: [ json: t::Rows ] ];
            }
            """;

    @Test
    void onConnectAServerMustHoldWhatItsDeploymentLands() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + ON_DEEPHAVEN + RUNTIMES);
        List<DeploymentPlanner.Held> held = DeploymentPlanner.onConnect(ctx, "t::OnServer");
        assertEquals(List.of("TRADES", "QUOTES", "BOOKS", "NEWS"), held.stream().map(DeploymentPlanner.Held::table)
                .toList(), "every table the deployment lands on the runtime's server, read through its store");
        assertEquals(new DeploymentPlanner.Held("t::Server", "t::OnDeephaven", "t::DB", "TRADES"), held.get(0));
        assertEquals("|#>{t::DB.TRADES}#", held.get(0).query());
        // each one's plan reads the table on the server, sent as its request, its columns declared to be checked
        // against the server's (DH16)
        com.legend.executionplan.ExecutionPlan.Request request = java.util.Objects.requireNonNull(
                Compiler.query(ctx, held.get(0).query()).plan("t::OnServer").statement().request());
        assertTrue(request.exports().stream().anyMatch(e -> e.declared() != null
                && e.declared().table().equals("TRADES")), request.toString());
        // a model connection bound beside the server, by its name, is a binding with no database's connection (the
        // compiler refuses one to a connection the model does not hold: ModelIntegrity): it is passed over, and the
        // server is asked for the same tables
        assertEquals(held, DeploymentPlanner.onConnect(ctx, "t::OnServerBesideAModel"));
        // a tab makes its own tables: nothing to ask of a server
        assertEquals(List.of(), DeploymentPlanner.onConnect(ctx, "t::OnTab"));
        assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.onConnect(ctx, "t::Nowhere"));
    }

    // ------------------------------------------------------------------------ a query on a deployment

    /** Two deployments, one in a tab and one on a server, beside a runtime that binds the tab's connection. */
    private static final String QUERIED = OTHER.replace("sec: LH(", "onTheServer: LH(Deephaven, |#>{t::DB.TRADES}#),"
            + " books: LH(|#I{t::Books.BOOKS}#), both: LH(|#>{t::DB.TRADES}#->join(#>{t::DB.NEWS}#, JoinKind.INNER,"
            + " {t, n|$t.ID == $n.STORY})), sec: LH(") + """
            ###Connection
            RelationalDatabaseConnection t::Lake
            {
              store: t::DB; type: DuckDB; specification: DuckDB { path: 'lake.duckdb'; }; auth: Test;
            }

            ###Lakehouse
            Deployment t::TapeOnServer
            {
              deploys: [ t::Feed ];
              sources: [ t::Brokers: [ t::Topics ] ];
              live: t::Server keep [ appended: LastRows(500), milestoned: current ];
            }
            Deployment t::Archive { deploys: [ t::Feed ]; sources: [ t::World: [ t::Topics ] ]; history: t::Lake; }

            ###Pure
            Class t::Quote { sym: String[1]; }

            ###Runtime
            Runtime t::OnTab { mappings: [ ]; connections: [ t::DB: [ live: t::InTab ] ]; }
            Runtime t::OnLake { mappings: [ ]; connections: [ t::DB: [ kept: t::Lake ] ]; }
            """;

    private static String planOn(com.legend.compiler.element.ModelContext ctx, String query, String on) {
        return com.legend.executionplan.PlanJson.write(Compiler.query(ctx, query).executionPlan(on));
    }

    private static void refusedOn(com.legend.compiler.element.ModelContext ctx, String on, String query, String words) {
        RuntimeException e = assertThrows(com.legend.error.LegendCompileException.class, () -> planOn(ctx, query, on));
        assertTrue(String.valueOf(e.getMessage()).contains(words), words + " in: " + e.getMessage());
    }

    @Test
    void aQueryOnADeploymentRunsOnItsLiveTargetOverTheDatasetsItLoadsAlone() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT + QUERIED);
        for (String read : List.of("|#>{t::DB.TRADES}#", "|#I{t::Feed.QUOTES}#->latest()", "|#P{t::Other.trades}#",
                "|#P{t::Other.above(1.5)}#", "|#P{t::Other.both}#->size()", "|1 + 1")) {
            assertEquals(planOn(ctx, read, "t::OnTab"), planOn(ctx, read, "t::InTabDeployment"), read);
        }
        refusedOn(ctx, "t::InTabDeployment", "|#I{t::Books.BOOKS}#", "the query reads the dataset t::Books.BOOKS: the"
                + " deployment t::InTabDeployment does not load it");
        refusedOn(ctx, "t::InTabDeployment", "|#P{t::Other.sec}#", "the query reads the table SECURITY of t::Ref, which no"
                + " ingest makes: the deployment t::InTabDeployment does not load it");
        refusedOn(ctx, "t::InTabDeployment", "|#P{t::Other.onTheServer}#", "is served on Deephaven (its target), and"
                + " deployment 't::InTabDeployment' runs on DuckDB");
        refusedOn(ctx, "t::InTabDeployment", "|t::Quote.all()->project(~[sym: q|$q.sym])", "the class 't::Quote' is read"
                + " through a mapping, and the query names none: the deployment 't::InTabDeployment' holds tables");
        refusedOn(ctx, "t::Archive", "|#I{t::Feed.TRADES}#", "the deployment t::Archive's dataset t::Feed.TRADES is not"
                + " one a history target lands so far");
        refusedOn(ctx, "t::Nowhere", "|#I{t::Feed.TRADES}#", "runtime 't::Nowhere' is not defined");
        refusedOn(Compiler.compileModel(STORES + DEPLOYMENT.replace("appended: LastRows(500), ", "") + QUERIED),
                "t::InTabDeployment", "|#I{t::Feed.QUOTES}#", "the query runs on the deployment t::InTabDeployment, which"
                + " cannot be landed: the deployment t::InTabDeployment's ingest t::Feed's dataset TRADES keeps nothing");
    }

    /** A live target keeps the current rows alone, so a read of a dataset's history is refused by name there, in a tab
     *  and on a Deephaven server alike, and on a runtime, of which lite cannot tell what it keeps. */
    @Test
    void whatOnlyAHistoryTargetKeepsIsRefusedByNameElsewhere() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT + QUERIED);
        String at = "->forVectorJSON('{\"t__Feed\": {\"batchId\": 2}}')";
        Map<String, String> reads = new java.util.LinkedHashMap<>();
        reads.put("|#I{t::Feed.QUOTES}#" + at, "the query reads the table QUOTES of t::Feed as it was at a batch");
        reads.put("|#I{t::Feed.TRADES}#" + at + "->filter(r|$r.PX > 1.0)", "the table TRADES of t::Feed as it was at a"
                + " batch");
        reads.put("|#>{t::DB.QUOTES}#" + at, "the table QUOTES of t::DB as it was at a batch");
        reads.put("|#I{t::Feed.QUOTES|metadata}#", "the query reads the record of the batches of the table QUOTES of t::Feed");
        for (Map.Entry<String, String> read : reads.entrySet()) {
            for (String on : List.of("t::InTabDeployment", "t::TapeOnServer")) {
                refusedOn(ctx, on, read.getKey(), read.getValue() + ", which a history target keeps: a query on the"
                        + " deployment " + on + " runs on its live target");
                refusedOn(ctx, on, read.getKey(), "which keeps the current rows alone");
            }
            refusedOn(ctx, "t::OnTab", read.getKey(), read.getValue() + ", which a deployment's history target keeps:"
                    + " runtime 't::OnTab' is no deployment, and lite cannot tell that its database keeps batches");
        }
        refusedOn(ctx, "t::InTabDeployment", "|#I{t::Books.BOOKS|metadata}#", "the query reads the dataset t::Books.BOOKS:"
                + " the deployment t::InTabDeployment does not load it");
    }

    /** A table's key is a fact of the table as its target keeps it. A tab's table of an appended dataset is made with
     *  the dataset's key, so a count of the rows of one key is 1 there and is written so. A Deephaven server's table
     *  holds each row as it came, a key twice where it came twice: there the rows are counted. */
    @Test
    void anAppendedDatasetsKeyHoldsOnlyWhereItsTableIsMadeWithIt() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT + QUERIED
                + RUNTIMES.substring(RUNTIMES.indexOf("Runtime t::OnServer\n"), RUNTIMES.indexOf("Runtime t::OnTab")));
        String counted = "|#I{t::Feed.TRADES}#->extend(over(~ID), ~n:{p,w,r|1}:y|$y->count())";
        for (String on : List.of("t::InTabDeployment", "t::OnTab")) {
            assertTrue(planOn(ctx, counted, on).contains("t0.DAY AS DAY, 1 AS n\\nFROM TRADES AS t0"), on);
        }
        for (String on : List.of("t::TapeOnServer", "t::OnServer")) {
            String plan = planOn(ctx, counted, on);
            assertTrue(plan.contains("aggregations") && plan.contains("groupByColumns"), on + ": " + plan);
        }
        // a runtime on the connection a deployment names as its history target reads the table that target keeps
        assertTrue(planOn(ctx, counted, "t::OnLake").contains("COUNT(*) OVER (PARTITION BY t0.ID) AS n"));
    }

    /** What an execute() records as the SQL it ran is the SQL that runs: where the key does not hold, both count. */
    @Test
    void anExecutesRecordedSqlCountsWhereTheStatementDoes() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT + QUERIED + """
                ###Mapping
                Mapping t::Mp ( )
                """);
        String plan = planOn(ctx, "|meta::pure::router::execute(|#I{t::Feed.TRADES}#->extend(over(~ID),"
                + " ~n:{p,w,r|1}:y|$y->count()), t::Mp, t::OnLake.runtimeValue, [])", "t::OnLake");
        assertTrue(plan.contains("COUNT(*) OVER (PARTITION BY t0.ID) AS n"), plan);
        assertTrue(!plan.contains("1 AS n"), plan);
    }

    /** A history target's table is the same table through any connection to its database: one that names the same
     *  file, however its path is written, the same account and database with a warehouse of the reader's own, or the
     *  same project with a default dataset of the reader's own. */
    @Test
    void anAppendedDatasetsKeyIsNoKeyOnAnyConnectionToAHistoryTargetsDatabase() {
        String lake = "type: DuckDB; specification: DuckDB { path: 'lake.duckdb'; }; auth: Test;";
        assertTrue(QUERIED.contains(lake), "the history target's connection is written so");
        String cloud = "type: Snowflake; specification: Snowflake { name: 'LAKE'; account: 'a'; warehouse: '%s';"
                + " region: 'r'; cloudType: 'aws'; }; auth: SnowflakePublic { publicUserName: 'u';"
                + " privateKeyVaultReference: 'k'; passPhraseVaultReference: 'p'; };";
        String project = "type: BigQuery; specification: BigQuery { projectId: 'p'; defaultDataset: '%s'; };"
                + " auth: GCPApplicationDefaultCredentials;";
        String reader = """
                ###Runtime
                Runtime t::OnReader { mappings: [ ]; connections: [ t::DB: [ kept: t::Reader ] ]; }
                """;
        String[][] kept = {{lake, lake}, {lake, lake.replace("'lake", "'./lake")},
                {cloud.formatted("w"), cloud.formatted("w")}, {cloud.formatted("w"), cloud.formatted("query_wh")},
                {project.formatted("lake"), project.formatted("desk")}};
        for (String[] k : kept) {
            com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT
                    + QUERIED.replace(lake, k[0]) + reader
                    + "###Connection\nRelationalDatabaseConnection t::Reader { store: t::DB; " + k[1] + " }\n");
            assertTrue(planOn(ctx, "|#I{t::Feed.TRADES}#->extend(over(~ID), ~n:{p,w,r|1}:y|$y->count())", "t::OnReader")
                    .contains("COUNT(*) OVER (PARTITION BY"), k[1]);
        }
    }

    /** A mapping whose store is substituted by the deployment's reads the datasets the deployment loads. */
    @Test
    void aSubstitutedStoresTablesAreTheDeploymentsDatasets() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT + QUERIED + """
                ###Relational
                Database t::Own ( Table QUOTES (SYM VARCHAR(8) PRIMARY KEY) Table BOOKS (BOOK VARCHAR(8) PRIMARY KEY) )
                ###Pure
                Class t::Book { book: String[1]; }
                ###Mapping
                Mapping t::OverOwn
                (
                  t::Quote: Relational { ~mainTable [t::Own] QUOTES sym: [t::Own] QUOTES.SYM }
                  t::Book: Relational { ~mainTable [t::Own] BOOKS book: [t::Own] BOOKS.BOOK }
                )
                Mapping t::OverTape ( include t::OverOwn[t::Own->t::DB] )
                """);
        String quotes = "|t::Quote.all()->project(~[sym: q|$q.sym])->from(%s, t::OnTab)";
        assertTrue(planOn(ctx, quotes.formatted("t::OverTape"), "t::InTabDeployment").contains("QUOTES"));
        // or by its mapping alone, the place being its caller's to name
        assertEquals(planOn(ctx, quotes.formatted("t::OverTape"), "t::InTabDeployment"), planOn(ctx,
                "|t::Quote.all()->project(~[sym: q|$q.sym])->withMapping(t::OverTape)", "t::InTabDeployment"));
        refusedOn(ctx, "t::InTabDeployment", quotes.formatted("t::OverOwn"), "the query reads the table QUOTES of"
                + " t::Own, which no ingest makes: the deployment t::InTabDeployment does not load it");
        refusedOn(ctx, "t::InTabDeployment", "|t::Book.all()->project(~[b: q|$q.book])->from(t::OverTape,"
                + " t::OnTab)", "the query reads the dataset t::Books.BOOKS: the deployment t::InTabDeployment does not load it");
    }

    /** Every dataset and access point, with the deployments a query on it runs on, or why there is none. */
    @Test
    void theTablesAQueryOpensAndWhere() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT + QUERIED);
        List<DeploymentPlanner.Table> tables = DeploymentPlanner.tables(ctx);
        assertEquals(List.of(
                "t::Feed.TRADES [t::InTabDeployment, t::TapeOnServer]",
                "t::Feed.QUOTES [t::InTabDeployment, t::TapeOnServer]",
                "t::Books.BOOKS no deployment loads it",
                "t::News.NEWS [t::InTabDeployment]",
                "t::RefLoad.SECURITY no deployment loads it",
                "t::Other#trades [t::InTabDeployment, t::TapeOnServer]",
                "t::Other#above [t::InTabDeployment, t::TapeOnServer]",
                "t::Other#onTheServer [t::TapeOnServer]",
                "t::Other#books no deployment loads all it reads: t::Books.BOOKS",
                "t::Other#both [t::InTabDeployment]",
                "t::Other#sec it reads the table SECURITY of t::Ref, which no ingest makes"),
                tables.stream().map(t -> t.of() + (t.accessPoint() ? "#" : ".") + t.name() + " "
                        + (t.why() == null ? t.on() : t.why())).toList());
        // what is offered is what plans
        for (DeploymentPlanner.Table t : tables) {
            String read = t.accessPoint() ? "|#P{" + t.of() + "." + t.name() + (t.name().equals("above") ? "(1.5)" : "")
                    + "}#" : "|#I{" + t.of() + "." + t.name() + "}#";
            t.on().forEach(on -> planOn(ctx, read, on));
        }
        // a deployment that cannot be landed loads nothing: why is its every reason
        com.legend.compiler.element.ModelContext alone = Compiler.compileModel(STORES + QUERIED);
        DeploymentPlanner.Table news = DeploymentPlanner.tables(alone).get(3);
        assertEquals("no deployment loads it", news.why());
        com.legend.compiler.element.ModelContext archived = Compiler.compileModel(STORES + QUERIED.replace(
                "deploys: [ t::Feed ]; sources", "deploys: [ t::News ]; sources"));
        String why = String.valueOf(DeploymentPlanner.tables(archived).get(3).why());
        assertTrue(why.startsWith("the deployment t::Archive cannot be landed: the deployment t::Archive's dataset"
                + " t::News.NEWS is not one a history target lands so far"), why);
        // nor does one whose live connection maps its tables, where no query runs: the others' tables are listed still
        List<DeploymentPlanner.Table> beside = DeploymentPlanner.tables(Compiler.compileModel(STORES + DEPLOYMENT
                + QUERIED + """
                ###Connection
                RelationalDatabaseConnection t::Mapped
                {
                  store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test;
                  postProcessors: [ mapper { mappers: [ table { from: 'BOOKS'; to: 'OLD_BOOKS'; schemaFrom: 'default';
                    schemaTo: 'default'; } ]; } ];
                }

                ###Lakehouse
                Deployment t::OnMapped { deploys: [ t::Books ]; sources: [ t::World: [ t::Topics ] ]; live: t::Mapped; }
                """));
        assertEquals(List.of("t::InTabDeployment", "t::TapeOnServer"), beside.get(0).on());
        String renamed = String.valueOf(beside.get(2).why());
        assertTrue(renamed.startsWith("the deployment t::OnMapped cannot be landed: the deployment t::OnMapped's live"
                + " target: connection 't::Mapped'") && renamed.contains("map its tables"), renamed);
        // a deployed product's model: its mapping is expanded as the listing asks what the deployment loads
        assertEquals(List.of("t::Feed.TRADES", "t::Feed.QUOTES", "t::News.NEWS", "t::Product.tape"),
                DeploymentPlanner.tables(Compiler.compileModel(STORES + PRODUCT + deploysTheProduct())).stream()
                        .filter(t -> t.on().contains("t::InTabDeployment")).map(t -> t.of() + "." + t.name()).toList());
    }

    /** A page that connects to a deployment asks its server for the deployment's own tables, each read by its ingest. */
    @Test
    void onConnectADeploymentsServerMustHoldItsTables() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(STORES + DEPLOYMENT + QUERIED);
        List<DeploymentPlanner.Held> held = DeploymentPlanner.onConnect(ctx, "t::TapeOnServer");
        assertEquals(List.of(new DeploymentPlanner.Held("t::Server", "t::TapeOnServer", "t::Feed", "TRADES"),
                new DeploymentPlanner.Held("t::Server", "t::TapeOnServer", "t::Feed", "QUOTES")), held);
        assertTrue(Compiler.query(ctx, held.get(0).query()).plan("t::TapeOnServer").statement().request() != null);
        assertEquals(List.of(), DeploymentPlanner.onConnect(ctx, "t::InTabDeployment"), "a tab makes its own tables");
    }
}
