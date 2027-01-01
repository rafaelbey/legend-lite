// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A MATERIALIZED VIEW AND A DATA PRODUCT READ WHAT LITE LOADS, AND NOTHING ELSE, whichever way their function comes to a
 *  table: one that no ingest of the model makes is refused by name, and the same function over one that an ingest makes is
 *  not. */
class OnlyLoadedTablesTest {

    /** Each way to come to the table {@code [T]}, as a function of one column. */
    private static final Map<String, String> WAYS = new LinkedHashMap<>();

    static {
        WAYS.put("written", "|#>{t::Store.[T]}#->select(~[ID])");
        WAYS.put("a view of the store", "|#>{t::Store.[T]_SEEN}#->select(~[ID])");
        WAYS.put("SQL", "|#SQL{select \"ID\" from tb('t::Store.[T]')}#");
        WAYS.put("a function", "|t::rowsOf[T]()");
        WAYS.put("another access point", "|#P{t::Desk.more}#");
        WAYS.put("a class", "|t::Of[T].all()->project(~[ID: x|$x.id])->from(t::Map, t::RT)");
        WAYS.put("a class, its mapping named alone", "|t::Of[T].all()->project(~[ID: x|$x.id])->withMapping(t::Map)");
        WAYS.put("a class of a function's rows", "|t::Rows[T].all()->project(~[ID: x|$x.id])->from(t::Map, t::RT)");
        WAYS.put("a link", "|t::Head.all()->filter(x|$x.of[T].id == 'a')->project(~[ID: x|$x.id])->from(t::Map, t::RT)");
        WAYS.put("a function that reads a class", "|t::classOf[T]()");
    }

    private static final String LOADED = "TRADE";
    private static final String LOOSE = "BOOK";

    /** An ingest makes {@code TRADE}, and {@code BOOK} is the store's own; {@code |t::way()} stands for one of {@link #WAYS}. */
    private static final String MODEL = """
            ###Lakehouse
            Ingest t::Feed Delta<CSV> writeMode=BatchMilestoned
            [ TRADE( ID: Varchar(12)[1] ) pk=[ ID ]; HEAD( ID: Varchar(12)[1] ) pk=[ ID ]; ]
            Ingest t::Views
            [
              V( |t::way() ) pk=[ ID ] writeMode=BatchMilestoned;
              BESIDE( |#I{t::Views.V}#->latest()->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned;
            ]
            Ingest t::After
            [ BEHIND( |#I{t::Views.V}#->latest()->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
            Deployment t::Products { deploys: [ t::Desk ]; history: t::Lake; }
            Deployment t::Kept { deploys: [ t::Feed, t::Views, t::After, t::Desk ]; history: t::Lake; }
            Deployment t::Open { deploys: [ t::Views, t::After ]; live: t::Tab; }
            ###DataProduct
            DataProduct t::Desk { accessPoints: [ Its [ it: LH(|t::way()), more: LH(|#>{t::Store.MORE}#->select(~[ID])) ] ] }
            ###Relational
            Database t::Store
            (
              include Ingest t::Feed
              Table BOOK(ID VARCHAR(12) PRIMARY KEY)
              View TRADE_SEEN(ID: TRADE.ID PRIMARY KEY)
              View BOOK_SEEN(ID: BOOK.ID PRIMARY KEY)
              Join HeadTRADE(HEAD.ID = TRADE.ID)
              Join HeadBOOK(HEAD.ID = BOOK.ID)
            )
            ###Pure
            Class t::Head { id: String[1]; }
            Class t::OfTRADE { id: String[1]; }
            Class t::OfBOOK { id: String[1]; }
            Class t::RowsTRADE { id: String[1]; }
            Class t::RowsBOOK { id: String[1]; }
            Class t::RowsV { id: String[1]; }
            Class t::RowsBESIDE { id: String[1]; }
            Class t::RowsBEHIND { id: String[1]; }
            Association t::HeadTRADE { ofTRADE: t::OfTRADE[0..1]; headsTRADE: t::Head[0..1]; }
            Association t::HeadBOOK { ofBOOK: t::OfBOOK[0..1]; headsBOOK: t::Head[0..1]; }
            function t::rowsOfTRADE(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            { #>{t::Store.TRADE}#->select(~[ID]) }
            function t::rowsOfBOOK(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            { #>{t::Store.BOOK}#->select(~[ID]) }
            function t::rowsOfV(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            { #I{t::Views.V}#->latest()->select(~[ID]) }
            function t::rowsOfBESIDE(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            { #I{t::Views.BESIDE}#->latest()->select(~[ID]) }
            function t::rowsOfBEHIND(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            { #I{t::After.BEHIND}#->latest()->select(~[ID]) }
            function t::known(id: String[1]): Boolean[1] { $id != 'none' }
            function t::known(at: Integer[1]): Boolean[1] { #>{t::Store.BOOK}#->size() > $at }
            function t::classOfTRADE(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            { t::OfTRADE.all()->project(~[ID: x|$x.id])->from(t::Map, t::RT) }
            function t::classOfBOOK(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            { t::OfBOOK.all()->project(~[ID: x|$x.id])->from(t::Map, t::RT) }
            ###Mapping
            Mapping t::Map
            (
              *t::Head: Relational { ~mainTable [t::Store]HEAD id: [t::Store]HEAD.ID }
              *t::OfTRADE: Relational { ~mainTable [t::Store]TRADE id: [t::Store]TRADE.ID }
              *t::OfBOOK: Relational { ~mainTable [t::Store]BOOK id: [t::Store]BOOK.ID }
              *t::RowsTRADE: Relation { ~func t::rowsOfTRADE():Relation<Any>[1] id: ID }
              *t::RowsBOOK: Relation { ~func t::rowsOfBOOK():Relation<Any>[1] id: ID }
              *t::RowsV: Relation { ~func t::rowsOfV():Relation<Any>[1] id: ID }
              *t::RowsBESIDE: Relation { ~func t::rowsOfBESIDE():Relation<Any>[1] id: ID }
              *t::RowsBEHIND: Relation { ~func t::rowsOfBEHIND():Relation<Any>[1] id: ID }
              t::HeadTRADE: Relational { AssociationMapping ( ofTRADE: [t::Store]@HeadTRADE, headsTRADE: [t::Store]@HeadTRADE ) }
              t::HeadBOOK: Relational { AssociationMapping ( ofBOOK: [t::Store]@HeadBOOK, headsBOOK: [t::Store]@HeadBOOK ) }
            )
            ###Runtime
            Runtime t::RT { mappings: [ t::Map ]; connections: [ t::Store: [ c: t::Lake ] ]; }
            ###Connection
            RelationalDatabaseConnection t::Lake
            { store: t::Store; type: DuckDB; specification: DuckDB { path: 'lake.duckdb'; }; auth: Test; }
            RelationalDatabaseConnection t::Tab { store: t::Store; type: DuckDB; specification: DuckDB { }; auth: Test; }
            """;

    /** {@link #MODEL}, its view and its data product coming to {@code table} by {@code way}. */
    private static ModelContext reading(String way, String table) {
        return Compiler.compileModel(MODEL.replace("|t::way()", way.replace("[T]", table)).replace("MORE", table.equals(LOOSE)
                ? LOOSE : LOADED));
    }

    /** What is asked of a data product and of a view, by the words it is told in. */
    private static Map<String, Executable> asked(ModelContext ctx) {
        Map<String, Executable> asked = new LinkedHashMap<>();
        asked.put("the data product read", () -> Compiler.query(ctx, "|#P{t::Desk.it}#").plan("t::Products").sql());
        asked.put("the data product deployed", () -> AccessPointPlanner.deploy(ctx, "t::Products"));
        asked.put("the view read", () -> Compiler.query(ctx, "|#I{t::Views.V}#->latest()").plan("t::Kept").sql());
        asked.put("the view refreshed", () -> HistoryPlanner.refresh(ctx, "t::Kept", "t::Views", Set.of()));
        return asked;
    }

    @Test
    void aTableThatNoIngestMakesIsRefusedHoweverItIsReached() {
        for (Map.Entry<String, String> way : WAYS.entrySet()) {
            ModelContext ctx = reading(way.getValue(), LOOSE);
            assertEquals(List.of("the deployment t::Products's data product t::Desk reads the table BOOK of t::Store, which no"
                    + " ingest makes"), DeploymentPlanner.validate(ctx, "t::Products"), way.getKey());
            asked(ctx).forEach((what, ask) -> {
                String said = String.valueOf(assertThrows(RuntimeException.class, ask, way.getKey() + ": " + what)
                        .getMessage());
                assertTrue(said.replace("'", "").contains("the table BOOK of t::Store, which no ingest makes"),
                        way.getKey() + ": " + what + ": " + said);
            });
        }
    }

    /** And it is the table that is refused, never the way: a deployment that names the data product alone loads what the
     *  same functions read of an ingest. */
    @Test
    void aTableThatAnIngestMakesIsReadHoweverItIsReached() throws Throwable {
        for (Map.Entry<String, String> way : WAYS.entrySet()) {
            read(way.getKey(), reading(way.getValue(), LOADED));
        }
    }

    /** What is read is what runs: of two functions of one name, the one that is not called may read any table. */
    @Test
    void aTableThatOnlyAnotherFunctionOfTheNameReadsIsNotRead() throws Throwable {
        for (String way : List.of("written", "a class")) {
            read(way, reading(WAYS.get(way) + "->filter(r|t::known($r.ID))", LOADED));
        }
    }

    private static void read(String way, ModelContext ctx) throws Throwable {
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::Products"), way);
        for (Map.Entry<String, Executable> ask : asked(ctx).entrySet()) {
            try {
                ask.getValue().execute();
            } catch (RuntimeException e) {
                throw new AssertionError(way + ": " + ask.getKey(), e);
            }
        }
    }

    /** A view is loaded by its refresh, so one that comes to its own rows never is: refused with the way round. */
    @Test
    void aViewThatReadsItselfIsRefusedHoweverItComesRound() {
        for (Map.Entry<String, String> round : Map.of("V", "", "BESIDE", "t::Views.BESIDE -> ", "BEHIND",
                "t::After.BEHIND -> ").entrySet()) {
            for (String way : List.of("a function", "a class of a function's rows")) {
                ModelContext ctx = reading(WAYS.get(way), round.getKey());
                String refused = "the view t::Views.V reads itself (t::Views.V -> " + round.getValue() + "t::Views.V): a"
                        + " view's function cannot read its own view";
                assertEquals(refused, assertThrows(IllegalArgumentException.class, () ->
                        HistoryPlanner.refresh(ctx, "t::Kept", "t::Views", Set.of())).getMessage(), way);
                String live = String.valueOf(assertThrows(RuntimeException.class, () ->
                        Compiler.query(ctx, "|#I{t::Views.V}#").plan("t::Open").sql(), way).getMessage());
                assertTrue(live.contains(refused), way + ": " + live);
            }
        }
    }

    /** A class of a function's rows that comes to its own is refused by the way round, whoever asks for it, and what is
     *  beside it is listed still. */
    @Test
    void aClassThatReadsItselfIsRefusedHoweverItComesRound() {
        String own = "t::RowsV.all()->project(~[ID: x|$x.id])->from(t::Map, t::RT)";
        for (Map.Entry<String, String> round : Map.of(own, "t::RowsV -> t::RowsV",
                own.replace("RowsV", "RowsBESIDE"), "t::RowsV -> t::RowsBESIDE -> t::RowsV",
                "#P{t::Desk.more}#", "t::RowsV -> t::RowsV").entrySet()) {
            ModelContext ctx = Compiler.compileModel(MODEL.replace("|t::way()", "|" + own)
                    .replace("more: LH(|#>{t::Store.MORE}#->select(~[ID]))", "more: LH(|" + own + ")")
                    .replace("{ #I{t::Views.V}#->latest()->select(~[ID]) }", "{ " + round.getKey() + " }")
                    .replace("{ #I{t::Views.BESIDE}#->latest()->select(~[ID]) }", "{ " + own + " }"));
            String refused = "the class t::RowsV reads itself in the mapping t::Map (" + round.getValue()
                    + "): a class's rows cannot be computed from its own";
            Map<String, Executable> asks = asked(ctx);
            asks.remove("the view read");
            asks.put("the class queried", () -> Compiler.query(ctx, "|" + own).plan("t::RT").sql());
            asks.put("the view read live", () -> Compiler.query(ctx, "|#I{t::Views.V}#").plan("t::Open").sql());
            asks.forEach((what, ask) -> {
                String said = String.valueOf(assertThrows(RuntimeException.class, ask, what).getMessage());
                assertTrue(said.contains(refused), what + ": " + said);
            });
            assertEquals(List.of("TRADE", "HEAD", "V", "BESIDE", "BEHIND", "it no deployment runs its function: " + refused,
                    "more no deployment runs its function: " + refused), DeploymentPlanner.tables(ctx).stream()
                            .map(t -> t.name() + (t.why() == null ? "" : " " + t.why())).toList());
        }
    }

    /** Where lite does not plan a function, that is what is said, and nothing of a table that only a function it does not
     *  run reads. */
    @Test
    void aFunctionThatLiteDoesNotPlanIsRefusedForThatAlone() {
        ModelContext ctx = reading("|t::Of[T].all()->project(~[ID: x|$x.id])->withMapping(t::Map)"
                + "->filter(r|t::known($r.ID))", LOADED);
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::Products"));
        Map<String, Executable> asks = asked(ctx);
        asks.remove("the view read");
        asks.put("the view read live", () -> Compiler.query(ctx, "|#I{t::Views.V}#").plan("t::Open").sql());
        asks.forEach((what, ask) -> {
            String said = String.valueOf(assertThrows(RuntimeException.class, ask, what).getMessage());
            assertTrue(said.contains("the class 't::OfTRADE' is read through a mapping, and the query names none"),
                    what + ": " + said);
        });
        String why = String.valueOf(DeploymentPlanner.tables(ctx).stream().filter(t -> t.name().equals("it")).findFirst()
                .orElseThrow().why());
        assertTrue(why.startsWith("no deployment runs its function: ") && !why.contains("BOOK"), why);
    }
}
