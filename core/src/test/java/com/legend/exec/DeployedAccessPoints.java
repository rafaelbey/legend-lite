// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.RunControl;
import com.legend.caller.SignIn;
import com.legend.compiler.element.ModelContext;
import com.legend.error.DataError;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.DataStores;
import com.legend.executionplan.ExecutionPlan;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.planner.AccessPointPlanner;
import com.legend.planner.DeploymentCommand;
import com.legend.planner.HistoryPlanner;
import com.legend.result.Output;
import com.legend.testbackend.Fixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A DEPLOYMENT'S ACCESS POINTS DEPLOYED AS VIEWS AND FUNCTIONS on its history target, each run as the server's command
 * runs one and then read as any tool reads a database, by a session that is none of lite's
 * (docs/designs/2026-12-23-access-points-as-views.md): the same cases on each database lite deploys them on.
 */
abstract class DeployedAccessPoints {

    @TempDir
    Path dir;

    private int files;

    abstract DatabaseType type();

    /** What a deployment says of how its history target's tables are kept: nothing, so in the database's own way. */
    String tables() {
        return "";
    }

    /** What a model says beside {@code database}, for {@link #tables} to name: nothing. */
    String beside(Db database) {
        return "";
    }

    /** The table that records the batches of {@code table}'s ingest, as {@link #session} names it. */
    String record(Project p, String table) {
        return (p.database.group() == null ? "" : p.database.group() + ".") + "batch_metadata";
    }

    /** A new, empty database of the test's own. */
    abstract Db database() throws Exception;

    /** A database, which a connection's {@code body} in the model says; {@code own}: the package of the test's model,
     *  which no other test has where all are on one database; {@code group}: the schema its tables are in, or null for
     *  the database's own. */
    record Db(String body, String own, @com.legend.base.Nullable String group) {
    }

    /** What a deploy's environment holds. */
    Map<String, String> environment() throws IOException {
        return Map.of();
    }

    /** {@code query} answered on the {@code deployment}, as a server answers it. */
    void answer(Project p, ModelContext model, String deployment, String query, Output output) throws IOException {
        Execution.runOnProjectDatabases(Compiler.query(model, query), deployment, output);
    }

    /** Whether a view and a function deployed again keep each column where it was, whatever order the model gives. */
    boolean keepsPlaces() {
        return true;
    }

    /** Whether the rows of a class with dates are read here from a product as it is deployed, and not from its tables. */
    boolean datedClassesReadWhatIsDeployed() {
        return true;
    }

    /** The whole number {@code value} as lite writes it where a deployed function works it out from a Decimal it is given. */
    String worked(String value) {
        return value;
    }

    /** A session on {@code p}'s database, to change it by hand. */
    Sessions.Session session(Project p) {
        return PlanSessions.shared().openToChange(p.target);
    }

    /** {@code sql}'s rows, their cells joined by commas, read by a session of its own whose time zone is {@code zone}
     *  and which begins a week on a Sunday, where a session says such a thing. */
    abstract List<String> read(Project p, String zone, String sql);

    /** A read of the function {@code name} with {@code arguments} in their order, each written as its database writes a
     *  value. */
    String called(String name, String... arguments) {
        return name + "(" + String.join(", ", arguments) + ")";
    }

    /** The argument {@code value} given for the parameter {@code name}. */
    abstract String named(String name, String value);

    /** A Float, and no value where a text may be, as an argument. */
    String floating(String digits) {
        return digits;
    }

    String noText() {
        return "NULL";
    }

    /** A list, one of nothing, and no list where one may be, each as an argument. */
    abstract String list(String... values);

    abstract String emptyList();

    String noList() {
        return "NULL";
    }

    /** A day as an argument, whatever format its reader's session reads one by. */
    String day(String iso) {
        return "DATE '" + iso + "'";
    }

    /** A Decimal as an argument. */
    String decimal(String digits) {
        return digits;
    }

    /** {@code columns} of {@code from}, each a text, in the order of the first, read by the stranger: a session that has
     *  every one of {@link #strangers} as it says. */
    abstract List<String> readAsAStranger(Project p, String zone, List<String> columns, String from);

    /** What the stranger's session has set, each setting by its database's name for it with the value it is given:
     *  another than a session of lite's has, and than a session that sets nothing has. */
    abstract Map<String, String> strangers(String zone);

    /** A reader's own text of the time {@code column} with every digit its database keeps. */
    String everyDigit(String column) {
        return column;
    }

    /** Whether this database takes a constant alone as how many rows a window goes back or forward. */
    boolean offsetsAreConstants() {
        return false;
    }

    /** Whether a comparison that groups are made by can be read again beside them, in lite's own query as in a view's. */
    boolean readsAComparedKeyAgain() {
        return true;
    }

    /** Whether a deploy that breaks leaves nothing. */
    boolean whole() {
        return true;
    }

    @AfterEach
    void letGo() {
        Sessions.releaseKeptFiles();
    }

    static final String UTC = "UTC";
    /** Two zones, one of which is always on another day than UTC. */
    static final List<String> ZONES = List.of("Pacific/Kiritimati", "Etc/GMT+12");

    // ---- a project whose data product is deployed on a database

    /** The access points of the first deploy: a view over each kind of column, a function whose parameter is named as
     *  a column of the table it filters, one of every type a parameter takes, one the model later drops, one that later
     *  has other logic, and one served by another engine. */
    static final String FIRST = """
            trades ('Every trade, as it is now'): LH(|#I{%1$s::Trades.TRADE}#->latest()
              ->select(~[ID, VENUE, QTY, DAY, PX, SEEN, OK])
              ->extend(~[TODAY: t|today(), MONDAY: t|$t.DAY->toOne()->firstDayOfWeek(),
                DAYTEXT: t|$t.DAY->toOne()->toString()])),
            at ('The trades of a venue since a day'): LH({VENUE: String[0..1], since: StrictDate[1]|
              #I{%1$s::Trades.TRADE}#->latest()->filter(t|($t.VENUE == $VENUE) && ($t.DAY >= $since))
                ->select(~[ID, VENUE, DAY])}),
            every ('A parameter of each type'): LH({n: Integer[1], f: Float[1], ok: Boolean[1], from: DateTime[1]|
              #I{%1$s::Trades.TRADE}#->latest()
                ->filter(t|($t.ID >= $n) && ($t.QTY > $f) && ($t.OK == $ok) && ($t.SEEN >= $from))
                ->extend(~[SHARE: t|$t.ID / $n])->select(~[ID, SHARE])}),
            old ('One the model drops'): LH(|#I{%1$s::Trades.TRADE}#->latest()->select(~[ID])),
            plain ('One of other logic later'): LH(|#I{%1$s::Trades.TRADE}#->latest()->select(~[ID, VENUE])),
            ticking ('Served by another engine'): LH(Deephaven, |#I{%1$s::Trades.TRADE}#->latest()->select(~[ID]))
            """;

    /** The second deploy's: a view and a function of one more column, a function of another filter, and one fewer view. */
    static final String SECOND = """
            trades ('Every trade, as it is now'): LH(|#I{%1$s::Trades.TRADE}#->latest()
              ->select(~[ID, VENUE, QTY, DAY, PX, SEEN, OK])
              ->extend(~[TODAY: t|today(), MONDAY: t|$t.DAY->toOne()->firstDayOfWeek(),
                DAYTEXT: t|$t.DAY->toOne()->toString(), TWICE: t|$t.QTY->toOne() * 2])),
            at ('The trades of a venue since a day'): LH({VENUE: String[0..1], since: StrictDate[1]|
              #I{%1$s::Trades.TRADE}#->latest()->filter(t|($t.VENUE == $VENUE) && ($t.DAY > $since))
                ->select(~[ID, VENUE, DAY, QTY])}),
            every ('A parameter of each type'): LH({n: Integer[1], f: Float[1], ok: Boolean[1], from: DateTime[1]|
              #I{%1$s::Trades.TRADE}#->latest()
                ->filter(t|($t.ID >= $n) && ($t.QTY > $f) && ($t.OK == $ok) && ($t.SEEN >= $from))
                ->extend(~[SHARE: t|$t.ID / $n])->select(~[ID, SHARE])}),
            plain ('One of other logic now'): LH(|#I{%1$s::Trades.TRADE}#->latest()->filter(t|$t.VENUE->isEmpty())
              ->select(~[ID, VENUE])),
            ticking ('Served by another engine'): LH(Deephaven, |#I{%1$s::Trades.TRADE}#->latest()->select(~[ID]))
            """;

    static final String TRADES = """
            ID,VENUE,QTY,DAY,PX,SEEN,OK
            1,XLON,2.5,2026-12-24,1.5,2026-12-24 10:00:00,true
            2,XNYS,3.5,2026-12-23,2.25,2026-12-23 11:30:00,false
            3,,4.5,2026-12-20,3,2026-12-20 09:00:00,true
            """;

    /** What a person asks of {@link #FIRST}'s data product through lite, and each answer over {@link #TRADES}: each kind of
     *  access point as it is, and with whatever a query does round one. */
    static Map<String, List<String>> ofTheProduct(String own) {
        String trades = "#P{%1$s::Desk.trades}#";
        Map<String, List<String>> asked = new java.util.LinkedHashMap<>();
        asked.put("|" + trades + "->select(~[ID, VENUE, QTY, DAY, PX, OK, DAYTEXT])->sort(ascending(~ID))", List.of(
                "1,XLON,2.5,2026-12-24,1.5000,true,2026-12-24", "2,XNYS,3.5,2026-12-23,2.2500,false,2026-12-23",
                "3,,4.5,2026-12-20,3.0000,true,2026-12-20"));
        asked.put("|" + trades + "->filter(t|($t.QTY > 3) && ($t.DAY >= %%2026-12-21))->select(~[ID])", List.of("2"));
        asked.put("|" + trades + "->groupBy(~[OK], ~[N: t|$t.ID : y|$y->count(), TOTAL: t|$t.QTY : y|$y->sum()])"
                + "->sort(ascending(~OK))", List.of("false,1,3.5", "true,2,7.0"));
        asked.put("|" + trades + "->size()", List.of("3"));
        asked.put("|#P{%1$s::Desk.at('XLON', %%2026-01-01)}#", List.of("1,XLON,2026-12-24"));
        asked.put("|#P{%1$s::Desk.at([], %%2026-01-01)}#->select(~[ID])", List.of("3"));
        asked.put("|#P{%1$s::Desk.at('XNYS', %%2026-01-01)}#->filter(t|$t.DAY > %%2026-12-01)->groupBy(~[VENUE], ~[N: t|$t.ID :"
                + " y|$y->count()])", List.of("XNYS,1"));
        asked.put("|#P{%1$s::Desk.every(1, 3.0, true, %%2026-12-20T09:00:00)}#", List.of("3,3.0"));
        asked.put("|" + trades + "->select(~[ID, QTY])->join(#P{%1$s::Desk.at('XLON', %%2026-01-01)}#->select(~[ID, DAY])"
                + "->rename(~ID, ~ITS), JoinKind.INNER, {a, b|$a.ID == $b.ITS})->select(~[ID, QTY, DAY])",
                List.of("1,2.5,2026-12-24"));
        asked.put("|%1$s::Shown.all()->filter(x|$x.id > 1)->project(~[id: x|$x.id, venue: x|$x.venue])->sort(ascending(~id))"
                + "->withMapping(%1$s::OfProduct)", List.of("2,XNYS", "3,"));
        asked.put("|%1$s::ShownOn.all(%%latest)->filter(x|$x.id > 1)->project(~[id: x|$x.id, venue: x|$x.venue])"
                + "->sort(ascending(~id))->withMapping(%1$s::OfProduct)", List.of("2,XNYS", "3,"));
        Map<String, List<String>> its = new java.util.LinkedHashMap<>();
        asked.forEach((query, rows) -> its.put(query.formatted(own), rows));
        return its;
    }

    /** A model whose data product has {@code points}, deployed on {@code database}, and what a deploy of it does. */
    final class Project {
        final ModelContext ctx;
        final Db database;
        final ExecutionPlan.Target target;

        /** The ingests that {@link #deployment} lands, each with its one dataset. */
        private final List<String> ingests;

        /** Whether the tables that a load lands in are made. */
        private boolean tables;

        Project(Db database, String points) {
            this(database, points, null);
        }

        /** {@code side}: the access points of a second data product the deployment deploys, or null for none. */
        Project(Db database, String points, @com.legend.base.Nullable String side) {
            this(database, points, side, model -> model);
        }

        /** {@code edits}: what is changed in the model's text. */
        Project(Db database, String points, @com.legend.base.Nullable String side, java.util.function.UnaryOperator<String> edits) {
            ingests = List.of("Trades", "Ticks", "Positions", "Every", "Sums", "Fills", "Marks").stream().filter(i -> i.equals("Fills")
                    || i.equals("Marks") || (points + side).contains("::" + i + ".")).toList();
            ctx = Compiler.compileModel(edits.apply("""
                    ###Lakehouse
                    Ingest %1$s::Trades Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned %2$s
                    [ TRADE( ID: BigInt[1], VENUE: Varchar(8), QTY: Double, DAY: StrictDate, PX: Decimal(18,4), SEEN: Timestamp,
                        OK: Boolean ) pk=[ ID ]; ]
                    Ingest %1$s::Ticks Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned %2$s
                    [ TICK( TS: Timestamp[1], SYMBOL: Varchar(8)[1], DATA: Variant ) pk=[ TS, SYMBOL ]; ]
                    Ingest %1$s::Positions Delta<CSV(parseHeader=true, quoteCharacter='"')> businessTemporalField=AS_OF
                      writeMode=BatchMilestonedBusinessTemporal %2$s
                    [ POSITION( ID: Varchar(12)[1], AS_OF: StrictDate[1], QTY: Int ) pk=[ ID ]; ]
                    Ingest %1$s::Every Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned %2$s
                    [ EVERY( ID: Varchar(20)[1], 'Free Text': String, N: BigInt, I: Int, S: SmallInt, T: TinyInt, F: Float4,
                        D: Double, P: Decimal(10,2), Q: Numeric(12,3), AT: Timestamp, DAY: StrictDate, OK: Boolean, DOC: Variant )
                      pk=[ ID ]; ]
                    Ingest %1$s::Sums writeMode=BatchMilestoned %2$s
                    [ SUM( |#I{%1$s::Trades.TRADE}#->latest()
                        ->groupBy(~[ID], ~[MOST: t|$t.QTY : y|$y->max(), DAYS: t|$t.DAY : y|$y->count()]) ) pk=[ ID ]; ]
                    Ingest %1$s::Fills Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned %2$s
                    [ FILL( ID: BigInt[1], DESK: Varchar(8)[1], SYMBOL: Varchar(8), DAY: StrictDate, QTY: BigInt,
                        PX: Decimal(12,4), FEE: Double, LOT: Varchar(12), RATE: Varchar(12) ) pk=[ ID ]; ]
                    Ingest %1$s::Marks Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned %2$s
                    [ MARK( NO: BigInt[1], KEY: Varchar(20), MARKED: StrictDate, PRICE: Decimal(12,4), SECTOR: Varchar(20) )
                      pk=[ NO ]; ]
                    Deployment %1$s::On
                    { deploys: [ %1$s::Desk, %1$s::Fills, %1$s::Marks%5$s ]; history: %1$s::History%8$s keep [ appended: all, milestoned: versions ]; }
                    Deployment %1$s::Tables
                    { deploys: [ %10$s ]; history: %1$s::History%8$s keep [ appended: all, milestoned: versions ]; }

                    ###DataProduct
                    DataProduct %1$s::Desk
                    {
                      title: 'Desk'
                      accessPoints: [
                        tables ('Its tables') [
                          %3$s
                        ]
                      ]
                    }
                    %6$s

                    ###Relational
                    Database %1$s::DB
                    ( include Ingest %1$s::Fills include Ingest %1$s::Marks Join Marked( %7$sFILL.SYMBOL = %7$sMARK.KEY ) )

                    ###Pure
                    Class <<temporal.processingtemporal>> %1$s::Fill { id: Integer[1]; desk: String[1]; qty: Integer[0..1]; }
                    Class <<temporal.processingtemporal>> %1$s::Mark { no: Integer[1]; price: Decimal[0..1]; }
                    Enum %1$s::Term { SHORT, LONG }
                    Class %1$s::Lot { id: Integer[1]; term: %1$s::Term[0..1]; size: %1$s::Term[0..1]; }
                    Association %1$s::FillMarks { fills: %1$s::Fill[*]; marks: %1$s::Mark[*]; }
                    Class %1$s::Shown { id: Integer[1]; venue: String[0..1]; }
                    Class <<temporal.processingtemporal>> %1$s::ShownOn { id: Integer[1]; venue: String[0..1]; }
                    Class <<temporal.processingtemporal>> %1$s::VersionOn { id: Integer[1]; venue: String[0..1]; }
                    Class <<temporal.processingtemporal>> %1$s::Held { key: String[1]; }
                    Class <<temporal.processingtemporal>> %1$s::Part { id: Integer[1]; symbol: String[0..1]; qty: Integer[0..1]; }
                    Association %1$s::Parts { held: %1$s::Held[0..1]; parts: %1$s::Part[*]; }
                    function %1$s::heldNow(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{%1$s::Desk.held}# }
                    function %1$s::partsNow(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{%1$s::Desk.parts}# }
                    function %1$s::heldRows(): meta::pure::metamodel::relation::Relation<Any>[1] { #I{%1$s::Marks.MARK}# }
                    function %1$s::partRows(): meta::pure::metamodel::relation::Relation<Any>[1] { #I{%1$s::Fills.FILL}# }
                    function %1$s::versions(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{%1$s::Desk.versions}# }
                    function %1$s::shown(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{%1$s::Desk.trades}# }

                    ###Mapping
                    Mapping %1$s::Dated
                    (
                      %1$s::Fill: Relational { ~mainTable [%1$s::DB]%7$sFILL id: [%1$s::DB]%7$sFILL.ID,
                        desk: [%1$s::DB]%7$sFILL.DESK, qty: [%1$s::DB]%7$sFILL.QTY }
                      %1$s::Term: EnumerationMapping Terms { SHORT: ['A'], LONG: ['B', 'C'] }
                      %1$s::Term: EnumerationMapping Sizes { SHORT: [10], LONG: [7, 3] }
                      %1$s::Lot: Relational { ~mainTable [%1$s::DB]%7$sFILL id: [%1$s::DB]%7$sFILL.ID,
                        term: EnumerationMapping Terms: [%1$s::DB]%7$sFILL.DESK,
                        size: EnumerationMapping Sizes: [%1$s::DB]%7$sFILL.QTY }
                      %1$s::Mark: Relational { ~mainTable [%1$s::DB]%7$sMARK no: [%1$s::DB]%7$sMARK.NO,
                        price: [%1$s::DB]%7$sMARK.PRICE }
                      %1$s::FillMarks: Relational { AssociationMapping ( fills: [%1$s::DB]@Marked, marks: [%1$s::DB]@Marked ) }
                    )

                    Mapping %1$s::OfProduct
                    (
                      *%1$s::Shown: Relation { ~func %1$s::shown():Relation<Any>[1] id: ID, venue: VENUE }
                      *%1$s::ShownOn: Relation { ~func %1$s::shown():Relation<Any>[1] id: ID, venue: VENUE }
                      *%1$s::VersionOn: Relation { ~func %1$s::versions():Relation<Any>[1] id: ID, venue: VENUE }
                    )

                    Mapping %1$s::PartsOfProducts
                    (
                      *%1$s::Held: Relation { ~func %1$s::heldNow():Relation<Any>[1] key: KEY }
                      *%1$s::Part: Relation { ~func %1$s::partsNow():Relation<Any>[1] id: ID, symbol: SYMBOL, qty: QTY }
                      %1$s::Parts: XStore { parts[%1$s_Held, %1$s_Part]: $this.key == $that.symbol }
                    )

                    Mapping %1$s::PartsOfRows
                    (
                      *%1$s::Held: Relation { ~func %1$s::heldRows():Relation<Any>[1] key: KEY }
                      *%1$s::Part: Relation { ~func %1$s::partRows():Relation<Any>[1] id: ID, symbol: SYMBOL, qty: QTY }
                      %1$s::Parts: XStore { parts[%1$s_Held, %1$s_Part]: $this.key == $that.symbol }
                    )

                    ###Runtime
                    Runtime %1$s::RT { mappings: [ %1$s::Dated ]; connections: [ %1$s::DB: [ db: %1$s::History ] ]; }

                    ###DataQualityValidation
                    DataQualityRelationValidation %1$s::Rules
                    {
                      query: |#P{%1$s::Desk.trades}#->select(~[ID, QTY]);
                      validations: [ { name: 'more than three'; assertion: row|$row.QTY > 3; type: ROW_LEVEL; } ];
                    }

                    ###Connection
                    RelationalDatabaseConnection %1$s::History { store: %1$s::DB; %4$s }
                    %9$s
                    """.formatted(database.own(), database.group() == null ? "" : "datasetGroup=" + database.group(),
                    points.formatted(database.own()).strip(), database.body(), side == null ? "" : ", " + database.own()
                            + "::Side", side == null ? "" : "DataProduct " + database.own() + "::Side { title: 'Side'"
                            + " accessPoints: [ tables ('Its tables') [ " + side.formatted(database.own()).strip()
                            + " ] ] }", database.group() == null ? "" : database.group() + ".", tables(), beside(database), ingests.stream()
                            .map(i -> database.own() + "::" + i).collect(java.util.stream.Collectors.joining(", ")))));
            this.database = database;
            target = ((ExecutionPlan.TdsResult) Compiler.query(ctx, "|1 + 1").executionPlan(deployment()).root()).sql()
                    .target();
        }

        String deployment() {
            return database.own() + "::On";
        }

        /** The access point {@code id}, as a query names it. */
        String point(String id) {
            return database.own() + "::Desk." + id;
        }

        /** The view or the function of the access point {@code id}, as any reader names it. */
        String deployed(String id) {
            return database.own() + "__desk." + id;
        }

        /** The trades landed as the ingest's next batch. */
        void load(String trades) throws IOException {
            load("Trades", "TRADE", trades);
        }

        /** {@code rows} landed as the next batch of {@code ingest}, whose one dataset is {@code dataset}. */
        void load(String ingest, String dataset, String rows) throws IOException {
            if (!tables) {
                deploy(database.own() + "::Tables");
                tables = true;
            }
            Path file = Files.writeString(dir.resolve(dataset + "-" + ++files + ".csv"), rows);
            DataRef ref = DataStores.reference(file, DataRef.Csv.DEFAULT);
            ProductRun.run(HistoryPlanner.load(ctx, deployment(), database.own() + "::" + ingest, Map.of(dataset,
                    List.of(new DeploymentCommand.DatasetFile.Handed(ref))), Map.of(), Set.of(), null), DataStores.files(Map.of(ref.digest(), file)),
                    new SignIn.Environment(environment()), new Output.Csv(new StringWriter()), UUID.randomUUID(), new RunControl());
        }

        /** The sums worked out again of the trades landed. */
        void refresh() throws IOException {
            ProductRun.run(HistoryPlanner.refresh(ctx, deployment(), database.own() + "::Sums", Set.of()), DataStores.none(),
                    new SignIn.Environment(environment()), new Output.Csv(new StringWriter()), UUID.randomUUID(), new RunControl());
        }

        /** When each batch of {@code table} ended, in their order. */
        void ended(String table, String... times) {
            try (Sessions.Session session = session(this)) {
                for (int i = 0; i < times.length; i++) {
                    Fixture.on(session, type()).execute("UPDATE " + record(this, table) + " SET batch_end_ts_utc = TIMESTAMP '" + times[i] + "' WHERE UPPER(table_name) LIKE '%" + table
                            + "' AND table_batch_id = " + (i + 1));
                }
            }
        }

        /** What the deploy says it did, a line for each access point, any name in small letters. */
        List<String> deploy() throws IOException {
            return deploy(deployment());
        }

        private List<String> deploy(String deployment) throws IOException {
            StringWriter out = new StringWriter();
            ProductRun.run(AccessPointPlanner.deploy(ctx, deployment), DataStores.none(),
                    new SignIn.Environment(environment()), new Output.Csv(out), UUID.randomUUID(), new RunControl());
            return out.toString().lines().skip(1).map(l -> l.toLowerCase(Locale.ROOT)).toList();
        }

        /** {@code query}'s rows, as lite answers it on the deployment: of a product, what the product's own query answers on
         *  the same tables. */
        List<String> query(String query) throws IOException {
            List<String> rows = query(deployment(), query);
            if (query.contains("#P{")) {
                assertEquals(numbers(onItsTables(query)), numbers(rows), query);
            }
            return rows;
        }

        /** {@code query}'s rows worked out from the tables, each access point it reads by its function: as a deploy reads. */
        List<String> onItsTables(String query) throws IOException {
            return query(ctx.onHistoryOf(deployment()), deployment(), query);
        }

        /** {@code rows} in one order, no number with its last noughts: how many digits a Decimal is worked out to is the
         *  database's, and is another where a digit's place is a function's argument and where it is written. */
        private static List<String> numbers(List<String> rows) {
            return inOrder(rows.stream().map(r -> r.replaceAll("(\\.\\d*?)0+(?=,|$)", "$1").replaceAll("\\.(?=,|$)", "")).toList());
        }

        private List<String> query(String deployment, String query) throws IOException {
            return query(ctx, deployment, query);
        }

        private List<String> query(ModelContext model, String deployment, String query) throws IOException {
            StringWriter out = new StringWriter();
            answer(this, model, deployment, query, new Output.Csv(out));
            return out.toString().lines().skip(1).toList();
        }

        /** The database changed by hand. */
        void change(String... statements) {
            try (Sessions.Session session = session(this)) {
                for (String sql : statements) {
                    Fixture.on(session, type()).execute(sql);
                }
            }
        }

        /** {@code columns} of {@code from}, a view or a call of a function, as a reader in {@code zone} reads them: each
         *  as a text, in the order of the first. */
        List<String> read(String zone, String columns, String from) {
            return DeployedAccessPoints.this.read(this, zone, "SELECT " + String.join(", ", List.of(columns.split(", "))
                    .stream().map(c -> "COALESCE(CAST(" + c + " AS VARCHAR), '')").toList()) + " FROM " + from + " ORDER BY 1");
        }

        /** The rows of {@code from} with every column in its place, in the order of the first. */
        List<List<String>> byPlace(String from) {
            try (Sessions.Session session = session(this)) {
                return Fixture.on(session, type()).texts("SELECT * FROM " + from + " ORDER BY 1");
            }
        }

        /** {@code columns} of {@code from}, each a text, on a session set as lite sets its own. */
        List<String> readAsLite(String columns, String from) {
            try (Sessions.Session session = session(this)) {
                return Fixture.on(session, type()).texts("SELECT " + columns + " FROM " + from).stream().map(r -> String.join(",", r)).toList();
            }
        }

        List<String> lines(String... deployed) {
            return List.of(deployed).stream().map(l -> l.formatted(database.own()).toLowerCase(Locale.ROOT)).toList();
        }
    }

    /** The views that say when each access point of a product was refreshed, and from what. */
    static final int RECORDS = 2;

    /** What a deploy says of one of them. */
    static String record(String id) {
        return "%1$s::desk." + id + ",%1$s__desk." + id + ",view";
    }

    static final String[] FIRST_SAID = {"%1$s::desk.trades,%1$s__desk.trades,view", "%1$s::desk.at,%1$s__desk.at,function",
        "%1$s::desk.every,%1$s__desk.every,function", "%1$s::desk.old,%1$s__desk.old,view",
        "%1$s::desk.plain,%1$s__desk.plain,view", record("refreshed"), record("refreshed_from"),
        "%1$s::desk.ticking,,left out: its target is deephaven"};

    // ---- the cases

    /** Each kind of access point gives a reader the rows lite gives, whatever the reader's time zone, the schema it is in
     *  and the day its weeks begin on. */
    @Test
    void aReaderInAnyZoneReadsTheRowsLiteAnswers() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        assertEquals(p.lines(FIRST_SAID), p.deploy());
        String columns = "ID, VENUE, DAY, TODAY, MONDAY, DAYTEXT";
        List<String> lites = p.query("|#P{" + p.point("trades") + "}#->select(~[" + columns + "])->sort(ascending(~ID))");
        assertEquals(3, lites.size());
        String today = lites.getFirst().split(",")[3];
        assertEquals("1,XLON,2026-12-24," + today + ",2026-12-21,2026-12-24", lites.getFirst());
        boolean anotherDay = false;
        for (String zone : ZONES) {
            assertEquals(lites, p.read(zone, columns, p.deployed("trades")), zone);
            anotherDay |= !read(p, zone, "SELECT CAST(CURRENT_DATE AS VARCHAR)").equals(List.of(today));
        }
        assertTrue(anotherDay, "one of the readers is on another day than UTC");
        // every column of the view, of each kind of type, is there to read
        assertEquals(List.of("3"), read(p, UTC, "SELECT CAST(COUNT(*) AS VARCHAR) FROM " + p.deployed("trades")
                + " WHERE QTY > 2 AND PX > 1 AND SEEN IS NOT NULL AND OK IS NOT NULL"));
    }

    /** A parameter named as a column of the table it filters is the argument, called by place and by name; one that
     *  may have no value takes none. */
    @Test
    void aFunctionTakesItsArgumentsByPlaceAndByName() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        p.deploy();
        String at = p.deployed("at");
        List<String> xlon = p.query("|#P{" + p.point("at") + "('XLON', %2026-01-01)}#->sort(ascending(~ID))");
        assertEquals(List.of("1,XLON,2026-12-24"), xlon);
        for (String zone : ZONES) {
            assertEquals(xlon, p.read(zone, "ID, VENUE, DAY", called(at, "'XLON'", "DATE '2026-01-01'")));
        }
        assertEquals(xlon, p.read(UTC, "ID, VENUE, DAY", called(at, named("since", "DATE '2026-01-01'"),
                named("VENUE", "'XLON'"))));
        assertEquals(List.of(), p.read(UTC, "ID, VENUE, DAY", called(at, "'XLON'", "DATE '2026-12-25'")));
        assertEquals(p.query("|#P{" + p.point("at") + "([], %2026-01-01)}#"), p.read(UTC, "ID, VENUE, DAY", called(at,
                noText(), "DATE '2026-01-01'")));
        // a parameter of each type
        String every = p.deployed("every");
        assertEquals(p.query("|#P{" + p.point("every") + "(1, 3.0, true, %2026-12-20T09:00:00)}#->select(~[ID])"),
                p.read(UTC, "ID", called(every, "1", floating("3.0"), "TRUE", "TIMESTAMP '2026-12-20 09:00:00'")));
        assertEquals(List.of("3"), p.read(UTC, "ID", called(every, "1", floating("3.0"), "TRUE",
                "TIMESTAMP '2026-12-20 09:00:00'") + " WHERE SHARE = 3"));
    }

    /** A function that takes the day gives any reader what was true on it, as lite answers it. */
    @Test
    void aFunctionGivesWhatWasTrueOnADay() throws Exception {
        Project p = new Project(database(),
                "positionsOn: LH({day: StrictDate[1]|#I{%1$s::Positions.POSITION}#->asOf($day)})");
        for (String told : List.of("2026-11-01,100", "2026-12-01,150", "2026-11-15,120")) {
            p.load("Positions", "POSITION", "ID,AS_OF,QTY\nP1," + told + "\n");
        }
        assertEquals(p.lines("%1$s::desk.positionson,%1$s__desk.positionson,function", record("refreshed"), record("refreshed_from")),
                p.deploy());
        Map<String, List<String>> held = Map.of("2026-10-31", List.of(), "2026-11-10", List.of("P1,100"), "2026-11-15",
                List.of("P1,120"), "2026-11-25", List.of("P1,120"), "2026-12-01", List.of("P1,150"));
        held.forEach((day, rows) -> {
            for (String zone : ZONES) {
                assertEquals(rows, p.read(zone, "ID, QTY", called(p.deployed("positionsOn"), "DATE '" + day + "'")), day);
            }
        });
        for (String day : List.of("2026-11-10", "2026-11-25")) {
            assertEquals(held.get(day), p.query("|#P{" + p.point("positionsOn") + "(%" + day + ")}#->select(~[ID, QTY])"), day);
        }
    }

    /** A view's reader has no plan to read a raise's number in: the text says lite's own words. */
    @Test
    void aRaiseSaysItsWordsToAnyReader() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        p.deploy();
        String lites = String.valueOf(assertThrows(DataError.class, () -> p.query("|#P{" + p.point("every")
                + "(0, 3.0, true, %2026-12-20T09:00:00)}#")).getMessage());
        String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID, SHARE", called(p.deployed("every"),
                "0", floating("3.0"), "TRUE", "TIMESTAMP '2026-12-20 09:00:00'"))).getMessage());
        assertTrue(!lites.isBlank() && said.contains(lites), said + " says " + lites);
    }

    /** A function's argument is read beside a group, in what is kept of the groups and in what is answered of them, and
     *  beside a window: groups over a number, and the first so many of each. */
    @Test
    void aFunctionsArgumentIsReadBesideAGroupAndAWindow() throws Exception {
        Project p = new Project(database(), "over: LH(above: Integer[1]|" + FILL + "->groupBy(~[DESK], ~[TOTAL: x|$x.QTY : y|$y->sum()])"
                + "->filter(x|$x.TOTAL > $above)->extend(~[BEYOND: x|$x.TOTAL->toOne() - $above])), all_over: LH(above: Integer[1]|" + FILL
                + "->groupBy(~[], ~[TOTAL: x|$x.QTY : y|$y->sum()])->extend(~[BEYOND: x|$x.TOTAL->toOne() - $above])), firsts: LH("
                + "up_to: Integer[1]|" + FILL + "->extend(over(~DESK, [descending(~QTY), ascending(~ID)]), ~[N: {p,w,r|$p->rowNumber($r)}])"
                + "->filter(x|$x.N <= $up_to)->select(~[ID, N]))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        assertEquals(List.of("A,16,4"), p.query("|#P{" + p.point("over") + "(12)}#"));
        assertEquals(List.of("A,16,4"), p.read(UTC, "DESK, TOTAL, BEYOND", called(p.deployed("over"), "12")));
        assertEquals(List.of("26,14"), p.query("|#P{" + p.point("all_over") + "(12)}#"));
        assertEquals(List.of("26,14"), p.read(UTC, "TOTAL, BEYOND", called(p.deployed("all_over"), "12")));
        assertEquals(inOrder(p.query("|#P{" + p.point("firsts") + "(2)}#")), p.read(UTC, "ID, N", called(p.deployed("firsts"), "2")));
    }

    /** A function takes a list, which may be empty, not there, or hold no value: a row of no value is in none of them, and
     *  lite's own read of the same list answers the same, whatever its reader's session has set. */
    @Test
    void aFunctionTakesAList() throws Exception {
        Project p = new Project(database(), "any_of: LH(desks: String[*]|" + FILL + "->filter(x|$x.SYMBOL->in($desks))->select(~[ID])),"
                + " none_of: LH(desks: String[*]|" + FILL + "->filter(x|!($x.SYMBOL->in($desks)))->select(~[ID])),"
                + " held: LH({ns: Integer[*], ds: StrictDate[*]|" + FILL + "->filter(x|$x.QTY->in($ns) || $x.DAY->in($ds))"
                + "->select(~[ID])}), grouped: LH(desks: String[*]|" + FILL + "->groupBy(~[SYMBOL], ~[N: x|$x.ID : y|$y->count()])"
                + "->extend(~[ASKED: x|$x.SYMBOL->in($desks)->toString()])->filter(x|$x.N > 1)->select(~[SYMBOL, ASKED])), keyed: LH(desks: String[*]|" + FILL + "->extend(~[ASKED: x|"
                + "$x.SYMBOL->in($desks)])->groupBy(~[ASKED], ~[N: x|$x.ID : y|$y->count()]))");
        p.load("Fills", "FILL", FILLS);
        assertEquals(5 + RECORDS, p.deploy().size());
        String two = list("'IBM'", "'AAPL'");
        List<String> ibm = List.of("1", "2", "5");
        List<String> all = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9");
        assertEquals(List.of("1", "2", "5", "6", "7"), inOrder(p.query("|#P{" + p.point("any_of") + "(['IBM', 'AAPL'])}#")));
        assertEquals(List.of(), p.query("|#P{" + p.point("any_of") + "([])}#"));
        assertEquals(List.of("3", "4", "8", "9"), inOrder(p.query("|#P{" + p.point("none_of") + "(['IBM', 'AAPL'])}#")));
        assertEquals(all, inOrder(p.query("|#P{" + p.point("none_of") + "([])}#")));
        String anyOf = p.deployed("any_of");
        String noneOf = p.deployed("none_of");
        assertEquals(List.of("1", "2", "5", "6", "7"), p.read(UTC, "ID", called(anyOf, two)));
        assertEquals(ibm, p.read(UTC, "ID", called(anyOf, list("'IBM'", noText()))));
        assertEquals(List.of(), p.read(UTC, "ID", called(anyOf, emptyList())));
        assertEquals(List.of(), p.read(UTC, "ID", called(anyOf, noList())));
        assertEquals(List.of("3", "4", "8", "9"), p.read(UTC, "ID", called(noneOf, two)));
        assertEquals(List.of("3", "4", "6", "7", "8", "9"), p.read(UTC, "ID", called(noneOf, list("'IBM'", noText()))));
        assertEquals(all, p.read(UTC, "ID", called(noneOf, emptyList())));
        assertEquals(all, p.read(UTC, "ID", called(noneOf, noList())));
        List<String> held = List.of("1", "2", "5", "6");
        assertEquals(held, inOrder(p.query("|#P{" + p.point("held") + "([10], [%2026-12-03, %2026-12-09])}#")));
        for (String zone : ZONES) {
            assertEquals(held, inOrder(readAsAStranger(p, zone, List.of("CAST(ID AS VARCHAR)"), called(p.deployed("held"), list("10"),
                    list(day("2026-12-03"), day("2026-12-09"))))), zone);
        }
        assertEquals(List.of(",false", "AAPL,true", "IBM,true", "MSFT,false"), inOrder(p.read(UTC, "SYMBOL, ASKED", called(
                p.deployed("grouped"), two))));
        assertEquals(List.of("5", "4"), p.read(UTC, "N", called(p.deployed("keyed"), two)).reversed());
    }

    /** What a desk's screen asks of a list: none means all, some means those, and how many there are; asked beside a group
     *  too. No list at all is none. */
    @Test
    void aFunctionAsksWhetherItsListIsEmpty() throws Exception {
        Project p = new Project(database(), "chosen: LH(desks: String[*]|" + FILL + "->filter(x|$desks->isEmpty() || $x.SYMBOL->in($desks))"
                + "->select(~[ID])), marked: LH(ns: Integer[*]|" + FILL + "->filter(x|$ns->isNotEmpty() && $x.QTY->in($ns))->select(~[ID])),"
                + " several: LH(days: StrictDate[*]|" + FILL + "->filter(x|$days->size() > 1)->select(~[ID])), beside: LH(desks: String[*]|"
                + FILL + "->groupBy(~[DESK], ~[N: x|$x.ID : y|$y->count()])->filter(x|$desks->isEmpty() || $x.DESK->in($desks))"
                + "->extend(~[ASKED: x|$desks->size()]))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        List<String> all = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9");
        String chosen = p.deployed("chosen");
        assertEquals(all, inOrder(p.query("|#P{" + p.point("chosen") + "([])}#")));
        assertEquals(all, p.read(UTC, "ID", called(chosen, emptyList())));
        assertEquals(all, p.read(UTC, "ID", called(chosen, noList())));
        assertEquals(List.of("1", "2", "5"), inOrder(p.query("|#P{" + p.point("chosen") + "(['IBM'])}#")));
        assertEquals(List.of("1", "2", "5"), p.read(UTC, "ID", called(chosen, list("'IBM'"))));
        assertEquals(List.of(), p.read(UTC, "ID", called(chosen, list("'NONE'"))));
        assertEquals(List.of(), p.read(UTC, "ID", called(p.deployed("marked"), emptyList())));
        assertEquals(List.of("1", "2"), p.read(UTC, "ID", called(p.deployed("marked"), list("10"))));
        assertEquals(List.of(), p.read(UTC, "ID", called(p.deployed("several"), list(day("2026-12-03")))));
        assertEquals(all, p.read(UTC, "ID", called(p.deployed("several"), list(day("2026-12-03"), day("2026-12-09")))));
        assertEquals(List.of("A,4,0", "B,4,0", "C,1,0"), p.read(UTC, "DESK, N, ASKED", called(p.deployed("beside"), emptyList())));
        assertEquals(List.of("B,4,2"), p.read(UTC, "DESK, N, ASKED", called(p.deployed("beside"), list("'B'", "'X'"))));
        assertEquals(List.of("A,4,0", "B,4,0", "C,1,0"), p.read(UTC, "DESK, N, ASKED", called(p.deployed("beside"), noList())));
        // a missing value in a list is a value given: the list is not empty, and matches no row by it
        assertEquals(List.of(), p.read(UTC, "ID", called(chosen, list(noText()))));
        assertEquals(List.of("1", "2", "5"), p.read(UTC, "ID", called(chosen, list("'IBM'", noText()))));
        assertEquals(List.of("B,4,2"), p.read(UTC, "DESK, N, ASKED", called(p.deployed("beside"), list("'B'", noText()))));
        for (String zone : ZONES) {
            assertEquals(all, inOrder(readAsAStranger(p, zone, List.of("ID"), called(chosen, emptyList()))), zone);
            assertEquals(all, inOrder(readAsAStranger(p, zone, List.of("ID"), called(chosen, noList()))), zone);
            assertEquals(List.of("1", "2", "5"), inOrder(readAsAStranger(p, zone, List.of("ID"), called(chosen, list("'IBM'",
                    noText())))), zone);
            assertEquals(all, inOrder(readAsAStranger(p, zone, List.of("ID"), called(p.deployed("several"),
                    list(day("2026-12-03"), day("2026-12-09"))))), zone);
        }
    }

    /** A number and an id drawn at random are drawn for each row and at each reading, by any reader, from a view and from a
     *  function; two readings of one function in one statement as well. */
    @Test
    void whatIsDrawnAtRandomIsDrawnAfreshAtEachReading() throws Exception {
        String drawn = FILL + "->extend(~[R: x|random(), G: x|generateGuid()])->extend(~[IN_IT: x|($x.R >= 0) && ($x.R < 1)])";
        Project p = new Project(database(), "drawn: LH(|" + drawn + "), drawn_to: LH(n: Integer[1]|" + drawn + "->filter(x|$x.ID <= $n))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        String view = p.deployed("drawn");
        String function = called(p.deployed("drawn_to"), "9");
        for (String from : List.of(view, function)) {
            java.util.Set<String> numbers = new java.util.HashSet<>();
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (String zone : ZONES) {
                numbers.addAll(readAsAStranger(p, zone, List.of("R"), from));
                ids.addAll(readAsAStranger(p, zone, List.of("G"), from));
                assertEquals(List.of("9"), readAsAStranger(p, zone, List.of("COUNT(*)"), from + " WHERE IN_IT"), from);
            }
            assertEquals(9 * ZONES.size(), numbers.size(), from);
            assertEquals(9 * ZONES.size(), ids.size(), from);
            assertEquals(List.of("0"), p.read(UTC, "COUNT(*)", "(SELECT G FROM " + from + ") a INNER JOIN (SELECT G FROM " + from
                    + ") b ON a.G = b.G"), from);
        }
    }

    /** A function takes a value of an enumeration by its name, compared with a column's text and with one a mapping gives
     *  its codes, and refuses a text that is none of them, and none at all. */
    @Test
    void aFunctionTakesAnEnumerationsValue() throws Exception {
        Project p = new Project(database(), "mapped: LH(term: %1$s::Term[1]|%1$s::Lot.all()->filter(x|$x.term == $term)"
                + "->project(~[ID: x|$x.id])->from(%1$s::Dated, %1$s::RT)), sized: LH(term: %1$s::Term[1]|%1$s::Lot.all()->filter(x|$x.size == $term)"
                + "->project(~[ID: x|$x.id])->from(%1$s::Dated, %1$s::RT)), plainly: LH(term: %1$s::Term[1]|" + FILL
                + "->filter(x|$x.SYMBOL == $term->toString())->select(~[ID])), either: LH(term: %1$s::Term[1]|" + FILL
                + "->filter(x|if($term == %1$s::Term.SHORT, |$x.QTY < 5, |$x.QTY > 5))->extend(~[TERM: x|$term->toString()])"
                + "->select(~[ID, TERM])), shared: LH(n: Integer[1]|" + FILL + "->filter(x|$x.FEE > 12.0 / $n)->select(~[ID]))");
        p.load("Fills", "FILL", FILLS.replace("MSFT", "LONG"));
        p.deploy();
        // a guard of an argument alone, in a filter: raised for zero, and for no other
        assertEquals(List.of("5", "8"), p.read(UTC, "ID", called(p.deployed("shared"), "4")));
        String lites = String.valueOf(assertThrows(DataError.class, () -> p.query("|#P{" + p.point("shared") + "(0)}#")).getMessage());
        String zero = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID", called(p.deployed("shared"), "0"))).getMessage());
        assertTrue(zero.contains(lites), zero + " says " + lites);
        Map<String, List<String>> shorts = Map.of("mapped", List.of("1", "2", "3", "4"), "sized", List.of("1", "2"), "plainly", List.of(), "either",
                List.of("3,SHORT", "7,SHORT", "8,SHORT"));
        Map<String, List<String>> longs = Map.of("mapped", List.of("5", "6", "7", "8", "9"), "sized", List.of("5", "7"), "plainly", List.of("3", "9"),
                "either", List.of("1,LONG", "2,LONG", "5,LONG"));
        for (String point : shorts.keySet()) {
            String columns = point.equals("either") ? "ID, TERM" : "ID";
            for (Map.Entry<String, List<String>> term : Map.of("SHORT", shorts.get(point), "LONG", longs.get(point)).entrySet()) {
                assertEquals(term.getValue(), inOrder(p.query("|#P{" + p.point(point) + "(" + p.database.own() + "::Term."
                        + term.getKey() + ")}#")), point);
                assertEquals(term.getValue(), p.read(UTC, columns, called(p.deployed(point), "'" + term.getKey() + "'")), point);
            }
            for (String none : List.of("'short'", "'A'", noText())) {
                String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, columns, called(p.deployed(point), none)),
                        point + " of " + none).getMessage());
                assertTrue(said.contains("what is given for term is not a value of " + p.database.own() + "::Term [SHORT, LONG]"), said);
            }
        }
    }

    /** A parameter that takes one value refuses none, whatever its type and wherever it is read, as lite's own query does; one
     *  that takes one or none is given none. */
    @Test
    void aParameterThatTakesOneValueRefusesNone() throws Exception {
        String trades = "#I{%1$s::Trades.TRADE}#->latest()->filter(t|";
        Map<String, String> filters = new java.util.LinkedHashMap<>(Map.of("String", "$t.VENUE != $v", "Integer", "$t.ID > $v",
                "Float", "$t.QTY > $v", "Boolean", "$t.OK == $v", "StrictDate", "$t.DAY >= $v", "DateTime", "$t.SEEN >= $v",
                "Decimal", "$t.PX > $v", "Number", "$t.PX > $v", "Date", "$t.SEEN >= $v"));
        Map<String, String> given = Map.of("String", "'XLON'", "Integer", "1", "Float", floating("2.6"), "Boolean", "TRUE", "StrictDate",
                day("2026-12-21"), "DateTime", "TIMESTAMP '2026-12-21 00:00:00'", "Decimal", decimal("1.6"), "Number", decimal("1.6"),
                "Date", "TIMESTAMP '2026-12-21 00:00:00'");
        Map<String, List<String>> rows = Map.of("String", List.of("2", "3"), "Integer", List.of("2", "3"), "Float", List.of("2", "3"),
                "Boolean", List.of("1", "3"), "StrictDate", List.of("1", "2"), "DateTime", List.of("1", "2"), "Decimal",
                List.of("2", "3"), "Number", List.of("2", "3"), "Date", List.of("1", "2"));
        List<String> points = new java.util.ArrayList<>();
        filters.forEach((type, filter) -> {
            points.add("one_" + type + ": LH(v: " + type + "[1]|" + trades + filter + ")->select(~[ID]))");
            points.add("maybe_" + type + ": LH(v: " + type + "[0..1]|" + trades + "$v->isEmpty() || (" + filter.replace("$v", "$v->toOne()")
                    + "))->select(~[ID]))");
        });
        points.add("beside: LH(n: Integer[1]|#I{%1$s::Trades.TRADE}#->latest()->groupBy(~[OK], ~[S: t|$t.ID->toOne() + $n : y|$y->sum()])"
                + "->extend(~[N: x|$n * 2]))");
        Project p = new Project(database(), String.join(", ", points));
        p.load(TRADES);
        p.deploy();
        for (String type : filters.keySet()) {
            String one = p.deployed("one_" + type);
            String maybe = p.deployed("maybe_" + type);
            String none = "CAST(NULL AS " + noneOf(type) + ")";
            assertEquals(rows.get(type), p.read(UTC, "ID", called(one, given.get(type))), type);
            assertEquals(rows.get(type), p.read(UTC, "ID", called(maybe, given.get(type))), type);
            assertEquals(List.of("1", "2", "3"), p.read(UTC, "ID", called(maybe, none)), type);
            String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID", called(one, none)), type).getMessage());
            assertTrue(said.contains("no value is given for v, which takes one"), type + ": " + said);
        }
        assertEquals(List.of("FALSE,12,20", "TRUE,24,20"), p.read(UTC, "OK, S, N", called(p.deployed("beside"), "10")).stream().map(r ->
                r.toUpperCase(Locale.ROOT)).toList());
        assertThrows(DataError.class, () -> p.read(UTC, "OK, S", called(p.deployed("beside"), "CAST(NULL AS " + noneOf("Integer") + ")")));
        assertThrows(DataError.class, () -> p.read(UTC, "OK, N", called(p.deployed("beside"), "CAST(NULL AS " + noneOf("Integer") + ")")));
        assertThrows(RuntimeException.class, () -> p.query("|#P{" + p.point("one_String") + "([])}#"));
    }

    /** An argument is checked in each place a function takes it, some of which a database may take a constant alone in: with a
     *  value it answers what lite's own read does. */
    @Test
    void anArgumentIsCheckedWhereverAFunctionTakesIt() throws Exception {
        String each = "->extend(~[A: x|";
        Map<String, String> ofNumbers = Map.of("bucketed", each + "%%2026-12-21T10:11:12->timeBucket($v, DurationUnit.HOURS)])",
                "padded", each + "lpad($x.DESK, $v, '0')])", "cut", each + "'abcdef'->substring(0, $v)])", "moved", each
                        + "%%2026-12-21->adjust($v, DurationUnit.DAYS)])", "rounded", each + "round(1.2345D, $v)])");
        Map<String, String> ofTexts = Map.of("begun", each + "$x.DESK->startsWith($v)])", "swapped", each
                + "$x.DESK->replace($v, 'z')])", "found", each + "$x.DESK->contains($v)])");
        List<String> points = new java.util.ArrayList<>(List.of("placed: LH(v: Float[1]|" + FILL
                + "->groupBy(~[ID], ~[A: x|$x.QTY : y|$y->percentile($v)]))"));
        ofNumbers.forEach((name, query) -> points.add(name + ": LH(v: Integer[1]|" + FILL + query + "->select(~[ID, A]))"));
        ofTexts.forEach((name, query) -> points.add(name + ": LH(v: String[1]|" + FILL + query + "->select(~[ID, A]))"));
        Project p = new Project(database(), String.join(", ", points));
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        Map<String, List<String>> given = new java.util.LinkedHashMap<>(Map.of("placed", List.of("0.5", floating("0.5"), "Float")));
        ofNumbers.keySet().forEach(name -> given.put(name, List.of("3", "3", "Integer")));
        ofTexts.keySet().forEach(name -> given.put(name, List.of("'A'", "'A'", "String")));
        for (Map.Entry<String, List<String>> point : given.entrySet()) {
            String its = p.deployed(point.getKey());
            // a number's and a second's last noughts, a Boolean and a time are read as each database writes them
            java.util.function.Function<List<String>, List<String>> written = rows -> inOrder(rows).stream().map(r ->
                    r.toLowerCase(Locale.ROOT).replaceAll("(?<=\\d)[t ](?=\\d)", " ")
                    .replaceAll("(\\.\\d*?)0*z?$", "$1").replaceAll("\\.$", "")).toList();
            assertEquals(written.apply(p.query("|#P{" + p.point(point.getKey()) + "(" + point.getValue().get(0) + ")}#")),
                    written.apply(p.read(UTC, "ID, A", called(its, point.getValue().get(1)))), point.getKey());
            String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID, A", called(its, "CAST(NULL AS "
                    + noneOf(point.getValue().get(2)) + ")")), point.getKey()).getMessage());
            assertTrue(said.contains("no value is given for v, which takes one") || point.getKey().equals("rounded")
                    && said.contains("must not be NULL"), point.getKey() + ": " + said);
        }
    }

    /** The database's type of an argument for a parameter of the Pure type {@code type}. */
    private static String noneOf(String type) {
        return switch (type) {
            case "String" -> "VARCHAR";
            case "Integer" -> "BIGINT";
            case "Float" -> "DOUBLE PRECISION";
            case "Boolean" -> "BOOLEAN";
            case "StrictDate" -> "DATE";
            case "Decimal", "Number" -> "NUMERIC(38, 18)";
            default -> "TIMESTAMP";
        };
    }

    /** A class with a date over a data product is answered at {@code %latest} where the product gives what is known now, a
     *  row that a later batch closed or changed among those it leaves out; and refused over one that gives every version. */
    @Test
    void aClassAskedAtTheLatestDateReadsAProductThatGivesWhatIsKnownNow() throws Exception {
        Project p = new Project(database(), FIRST + ", versions: LH(|#I{%1$s::Trades.TRADE}#->select(~[ID, VENUE]))");
        p.load(TRADES);
        p.load(TRADES.replace("1,XLON", "1,XPAR").replaceAll("(?m)^3,.*\n", ""));
        p.deploy();
        String own = p.database.own();
        String asked = ")->project(~[id: x|$x.id, venue: x|$x.venue])->withMapping(" + own + "::OfProduct)";
        String now = "|" + own + "::ShownOn.all(%latest" + asked;
        assertEquals(List.of("1,XPAR", "2,XNYS"), inOrder(p.query(now)));
        assertEquals(List.of("1,XPAR", "2,XNYS"), inOrder(p.onItsTables(now)));
        String versions = "|" + own + "::VersionOn.all(%latest" + asked;
        assertEquals(List.of("1,XPAR", "2,XNYS"), inOrder(p.onItsTables(versions)));
        if (!datedClassesReadWhatIsDeployed()) {
            assertEquals(List.of("1,XPAR", "2,XNYS"), inOrder(p.query(versions)));
            assertEquals(List.of(), p.query(now.replace("%latest", "%2026-12-01")));
            return;
        }
        for (String refused : List.of(versions, now.replace("%latest", "%2026-12-24"), now.replace("%latest", "%2026-12-01, %2026-12-24"))) {
            String said = String.valueOf(assertThrows(com.legend.error.NotImplementedException.class, () -> p.query(refused), refused)
                    .getMessage());
            assertTrue(said.startsWith("a class with a date is not read yet from " + own + "::Desk."), said);
        }
    }

    /** What a dated class's row asks of the dated rows it leads to is asked of those of the date it is read at, a row that a
     *  later batch corrected, moved or deleted not among them: of datasets, and of data products that give what is known now,
     *  where a view is asked. Every version of a product's rows is still refused. */
    @Test
    void whatADatedRowAsksOfOthersIsAskedOfThoseOfItsDate() throws Exception {
        Project p = new Project(database(), "held: LH(|#I{%1$s::Marks.MARK}#->latest()->select(~[KEY])),"
                + " parts: LH(|#I{%1$s::Fills.FILL}#->latest()->select(~[ID, SYMBOL, QTY]))");
        String marks = "NO,KEY,MARKED,PRICE,SECTOR\n1,AAA,2026-01-05,1,x\n2,BBB,2026-01-05,1,x\n3,CCC,2026-01-05,1,x\n";
        String fills = "ID,DESK,SYMBOL,DAY,QTY,PX,FEE,LOT,RATE\n%s";
        String row = ",A,%s,2026-01-05,%s,1,1,l,r\n";
        p.load("Marks", "MARK", marks);
        p.load("Fills", "FILL", fills.formatted("1" + row.formatted("AAA", "10") + "2" + row.formatted("AAA", "20") + "3"
                + row.formatted("BBB", "5") + "4" + row.formatted("CCC", "7")));
        // the first corrected, the third deleted, the fourth another's
        p.load("Fills", "FILL", fills.formatted("1" + row.formatted("AAA", "11") + "2" + row.formatted("AAA", "20") + "4"
                + row.formatted("AAA", "7")));
        p.deploy();
        String own = p.database.own();
        Map<String, List<String>> asked = new java.util.LinkedHashMap<>();
        for (String parts : List.of("$x.parts", "$x.parts(%latest)")) {
            asked.put("->filter(x|" + parts + "->exists(y|$y.qty == 10))->project(~[key: x|$x.key])", List.of());
            asked.put("->filter(x|" + parts + "->exists(y|$y.qty == 11))->project(~[key: x|$x.key])", List.of("AAA"));
            asked.put("->filter(x|" + parts + "->isEmpty())->project(~[key: x|$x.key])", List.of("BBB", "CCC"));
            asked.put("->filter(x|" + parts + "->isNotEmpty())->project(~[key: x|$x.key])", List.of("AAA"));
            asked.put("->project(~[key: x|$x.key, n: x|" + parts + "->size()])", List.of("AAA,3", "BBB,0", "CCC,0"));
            asked.put("->project(~[key: x|$x.key, n: x|" + parts + ".id->count()])", List.of("AAA,3", "BBB,0", "CCC,0"));
            asked.put("->filter(x|" + parts + ".qty->sum() > 30)->project(~[key: x|$x.key])", List.of("AAA"));
        }
        asked.put("->filter(x|$x.parts->exists(y|$y.held->exists(z|$z.parts->exists(w|$w.qty == 11))))->project(~[key: x|$x.key])",
                List.of("AAA"));
        asked.put("->project(~[key: x|$x.key, n: x|$x.parts->filter(y|$y.held.parts->size() > 2)->size()])", List.of("AAA,3", "BBB,0", "CCC,0"));
        asked.put("->limit(3)->project(~[key: x|$x.key, n: x|$x.parts->size()])", List.of("AAA,3", "BBB,0", "CCC,0"));
        asked.put("->map(x|$x.parts)->project(~[id: x|$x.id, qty: x|$x.qty])", List.of(",", ",", "1,11", "2,20", "4,7"));
        asked.put("->limit(3)->map(x|$x.parts)->project(~[id: x|$x.id, qty: x|$x.qty])", List.of(",", ",", "1,11", "2,20", "4,7"));
        asked.put("->project(~[key: x|$x.key, qty: x|$x.parts.qty])", List.of("AAA,11", "AAA,20", "AAA,7", "BBB,", "CCC,"));
        List<String> wrong = new java.util.ArrayList<>();
        asked.forEach((query, rows) -> {
            for (String[] over : new String[][] {{"PartsOfRows", "On"}, {"PartsOfProducts", "Tables"}, {"PartsOfProducts", "On"}}) {
                String read = "|" + own + "::Held.all(%latest)" + query + "->withMapping(" + own + "::" + over[0] + ")";
                String got;
                try {
                    got = inOrder(p.query(own + "::" + over[1], read)).toString();
                } catch (Exception e) {
                    got = String.valueOf(e.getMessage());
                }
                if (!got.equals(rows.toString())) {
                    wrong.add(over[0] + " on " + over[1] + " " + query + "\n  is " + got + "\n  not " + rows);
                }
            }
        });
        assertEquals("", String.join("\n", wrong));
        if (!datedClassesReadWhatIsDeployed()) {
            return;
        }
        for (String every : List.of("allVersions()->project(~[key: x|$x.key])",
                "all(%latest)->project(~[key: x|$x.key, qty: x|$x.partsAllVersions.qty])",
                "all(%latest)->filter(x|$x.partsAllVersions->exists(y|$y.qty == 10))->project(~[key: x|$x.key])",
                "all(%latest)->filter(x|$x.partsAllVersions->isEmpty())->project(~[key: x|$x.key])",
                "all(%latest)->project(~[key: x|$x.key, n: x|$x.partsAllVersions->size()])",
                "all(%latest)->limit(3)->map(x|$x.partsAllVersions)->project(~[qty: x|$x.qty])",
                "all(%latest)->filter(x|$x.parts(%2026-12-24)->isEmpty())->project(~[key: x|$x.key])")) {
            String said = String.valueOf(assertThrows(com.legend.error.NotImplementedException.class, () -> p.query("|" + own
                    + "::Held." + every + "->withMapping(" + own + "::PartsOfProducts)"), every).getMessage());
            assertTrue(said.startsWith("a class with a date is not read yet from " + own + "::Desk."), said);
        }
    }

    /** An error that an access point's own text raises is told in the words the product's own query tells it in. */
    @Test
    void whatAnAccessPointRaisesIsToldInItsQuerysWords() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        p.deploy();
        String every = "|#P{" + p.point("every") + "(0, 3.0, true, %2026-12-20T09:00:00)}#";
        DataError deployed = assertThrows(DataError.class, () -> p.query(every));
        DataError worked = assertThrows(DataError.class, () -> p.onItsTables(every));
        assertEquals(List.of("Division by zero", "Division by zero"), List.of(String.valueOf(worked.getMessage()),
                String.valueOf(deployed.getMessage())));
    }

    /** The rows of an access point that is sorted come in its order, and its first ones are the first of it: a view orders
     *  nothing outside it, so a read asks for the order again. */
    @Test
    void aSortedAccessPointIsReadInItsOrder() throws Exception {
        String sorted = FILL + "->select(~[ID, DESK, QTY])->sort([~QTY->descending(), ~ID->ascending()])";
        String first = FILL + "->sort([~QTY->descending(), ~ID->ascending()])->limit(4)";
        Project p = new Project(database(), "ranked: LH(|" + sorted + "), since: LH({least: Integer[1]|" + sorted
                + "->filter(x|$x.ID >= $least)}), best: LH(|" + first + "->select(~[ID, DESK, QTY])), swapped: LH(|" + first
                + "->project(~[QTY: x|$x.ID, DESK: x|$x.DESK, OF: x|$x.QTY])), one: LH(|" + first + "->limit(1)->select(~[ID])), listed:"
                + " LH(|" + first + "->select(~[ID])->sort(~ID->ascending()))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        List<String> ranked = p.query("|" + sorted.formatted(p.database.own()));
        Map<String, List<String>> asked = new java.util.LinkedHashMap<>();
        asked.put("ranked}#", ranked);
        asked.put("ranked}#->filter(x|$x.ID > 0)", ranked);
        asked.put("since(1)}#", ranked);
        asked.put("ranked}#->limit(3)", ranked.subList(0, 3));
        asked.put("best}#", ranked.subList(0, 4));
        asked.put("best}#->slice(1, 3)", ranked.subList(1, 3));
        asked.put("swapped}#", ranked.subList(0, 4));
        asked.put("listed}#->limit(2)", inOrder(ranked.subList(0, 4).stream().map(r -> r.replaceAll(",.*", "")).toList()).subList(0, 2));
        for (Map.Entry<String, List<String>> of : asked.entrySet()) {
            String each = "|#P{" + p.database.own() + "::Desk." + of.getKey();
            assertEquals(of.getValue(), p.query(each), each);
            String sent = ((ExecutionPlan.TdsResult) Compiler.query(p.ctx, each).plan(p.deployment()).plan().root()).sql()
                    .statement();
            assertTrue(sent.contains("ORDER BY"), sent);
        }
        assertEquals(List.of(ranked.getFirst().replaceAll(",.*", "")), p.query("|#P{" + p.point("one") + "}#"));
    }

    /** A view and a function keep no order, so an access point that is sorted by what it does not show is not deployed, nor
     *  is anything of its deployment. */
    @Test
    void anAccessPointSortedByWhatItDoesNotShowIsNotDeployed() throws Exception {
        Project p = new Project(database(), "all: LH(|" + FILL + "), hidden: LH(|" + FILL + "->sort(~QTY->descending())->select(~[ID]))");
        String asked = "|#P{" + p.database.own() + "::Desk.hidden}#";
        for (org.junit.jupiter.api.function.Executable refused : List.<org.junit.jupiter.api.function.Executable>of(p::deploy, () -> p.query(asked))) {
            String said = String.valueOf(assertThrows(com.legend.error.NotImplementedException.class, refused).getMessage());
            assertTrue(said.startsWith("the access point " + p.database.own() + "::Desk.hidden is not deployed on ") && said.contains(
                    ": it is sorted by QTY, which it does not show"), said);
        }
    }

    /** An access point, its parameters and its columns named by words that a database keeps for its own use. */
    @Test
    void aDatabasesOwnWordsNameAnAccessPointsParametersAndColumns() throws Exception {
        List<String> words = List.of("least", "time", "position", "values", "interval", "row", "between", "left", "user", "table");
        String columns = FILL + "->filter(x|$x.ID <= 2)->extend(~[" + words.stream().map(w -> w + ": x|$x.ID + " + words.indexOf(w))
                .collect(java.util.stream.Collectors.joining(", ")) + "])->select(~[" + String.join(", ", words) + "])";
        String sum = words.stream().map(w -> "$" + w).collect(java.util.stream.Collectors.joining(" + "));
        Project p = new Project(database(), "left: LH(|" + columns + "), least: LH({" + words.stream().map(w -> w + ": Integer[1]")
                .collect(java.util.stream.Collectors.joining(", ")) + "|" + columns + "->extend(~SUM: x|" + sum + ")})");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        List<String> rows = List.of("1,2,3,4,5,6,7,8,9,10", "2,3,4,5,6,7,8,9,10,11");
        assertEquals(rows, inOrder(p.query("|#P{" + p.point("left") + "}#")));
        assertEquals(rows.stream().map(r -> r + ",55").toList(), inOrder(p.query("|#P{" + p.point("least")
                + "(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)}#")));
        assertEquals(List.of("1", "2"), inOrder(p.query("|#P{" + p.point("least")
                + "(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)}#->filter(x|$x.time > $x.least)->groupBy(~[least], ~[values: x|$x.position :"
                + " y|$y->sum()])->select(~[least])")));
    }

    /** A function takes a list of an enumeration's values, none of them meaning all where it asks, and refuses one that holds
     *  a text that is none of them, or a missing one, wherever it stands in the list. */
    @Test
    void aFunctionTakesAListOfAnEnumerationsValues() throws Exception {
        Project p = new Project(database(), "mapped: LH(terms: %1$s::Term[*]|%1$s::Lot.all()->filter(x|$terms->isEmpty() ||"
                + " $x.term->in($terms))->project(~[ID: x|$x.id])->from(%1$s::Dated, %1$s::RT)), sized: LH(terms: %1$s::Term[1..*]|"
                + "%1$s::Lot.all()->filter(x|$x.size->in($terms))->project(~[ID: x|$x.id])->from(%1$s::Dated, %1$s::RT)),"
                + " beside: LH(terms: %1$s::Term[*]|" + FILL + "->groupBy(~[DESK], ~[N: x|$x.ID : y|$y->count()])"
                + "->extend(~[ASKED: x|$terms->size()]))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        List<String> every = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9");
        String mapped = p.deployed("mapped");
        String sized = p.deployed("sized");
        Map<String, List<String>> lists = Map.of("[]", every, "['SHORT']", List.of("1", "2", "3", "4"), "['LONG']",
                List.of("5", "6", "7", "8", "9"), "['SHORT', 'LONG', 'LONG']", every);
        for (Map.Entry<String, List<String>> given : lists.entrySet()) {
            String[] names = given.getKey().replaceAll("[\\[\\] ]", "").split(",");
            String listed = given.getKey().equals("[]") ? emptyList() : list(names);
            assertEquals(given.getValue(), inOrder(p.query("|#P{" + p.point("mapped") + "(" + given.getKey().replaceAll("'(\\w+)'",
                    p.database.own() + "::Term.$1") + ")}#")), given.getKey());
            for (String zone : ZONES) {
                assertEquals(given.getValue(), inOrder(readAsAStranger(p, zone, List.of("ID"), called(mapped, listed))), given.getKey());
            }
        }
        assertEquals(every, p.read(UTC, "ID", called(mapped, noList())));
        assertEquals(List.of("1", "2", "5", "7"), p.read(UTC, "ID", called(sized, list("'LONG'", "'SHORT'"))));
        assertEquals(List.of("A,4,2", "B,4,2", "C,1,2"), p.read(UTC, "DESK, N, ASKED", called(p.deployed("beside"),
                list("'LONG'", "'SHORT'"))));
        for (String point : List.of(mapped, sized, p.deployed("beside"))) {
            for (String other : List.of(list("'x'"), list("'SHORT'", "'x'"), list("'short'", "'LONG'"), list("'SHORT'", noText()),
                    list(noText()))) {
                String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, point.endsWith("beside") ? "ASKED" : "ID", called(point, other)),
                        point + " of " + other).getMessage());
                assertTrue(said.contains("what is given for terms is not a value of " + p.database.own() + "::Term [SHORT, LONG]"), said);
            }
        }
        assertTrue(String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID", called(sized, emptyList()))).getMessage())
                .contains("too few values are given for terms, which takes at least 1"));
    }

    /** A list that takes at least so many values refuses one of fewer, and none, wherever it is read, as lite's own query does. */
    @Test
    void aFunctionsListRefusesFewerValuesThanItTakes() throws Exception {
        Project p = new Project(database(), "within: LH(desks: String[1..*]|" + FILL + "->filter(x|$x.SYMBOL->in($desks))"
                + "->select(~[ID])), without: LH(desks: String[1..*]|" + FILL + "->filter(x|!($x.SYMBOL->in($desks)))->select(~[ID])),"
                + " longer: LH(desks: String[1..*]|" + FILL + "->filter(x|$desks->size() > 1)->select(~[ID])), two: LH(desks: String[2..*]|" + FILL
                + "->filter(x|$x.SYMBOL->in($desks))->select(~[ID]))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        Map<String, List<String>> answers = Map.of("within", List.of("1", "2", "5"), "without", List.of("3", "4", "6", "7", "8", "9"),
                "longer", List.of());
        for (Map.Entry<String, List<String>> point : answers.entrySet()) {
            String function = p.deployed(point.getKey());
            assertEquals(point.getValue(), inOrder(p.query("|#P{" + p.point(point.getKey()) + "(['IBM'])}#")), point.getKey());
            assertEquals(point.getValue(), p.read(UTC, "ID", called(function, list("'IBM'"))), point.getKey());
            assertThrows(RuntimeException.class, () -> p.query("|#P{" + p.point(point.getKey()) + "([])}#"), point.getKey());
            for (String empty : List.of(emptyList(), noList())) {
                String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID", called(function, empty)),
                        point.getKey() + " of " + empty).getMessage());
                assertTrue(said.contains("too few values are given for desks, which takes at least 1"), said);
            }
        }
        String two = p.deployed("two");
        assertEquals(List.of("1", "2", "3", "5", "9"), p.read(UTC, "ID", called(two, list("'IBM'", "'MSFT'"))));
        for (String few : List.of(list("'IBM'"), emptyList(), noList())) {
            String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID", called(two, few)), few).getMessage());
            assertTrue(said.contains("too few values are given for desks, which takes at least 2"), said);
        }
    }

    /** A view and a function read a class as it was known on a day: the rows of the last batch that had ended by then, each
     *  ingest's its own, and none before the first. */
    @Test
    void aClassIsReadAsKnownOnADay() throws Exception {
        String known = "->from(%1$s::Dated, %1$s::RT)";
        Project p = new Project(database(), "early: LH(|%1$s::Fill.all(%%2026-12-02)->project(~[ID: x|$x.id, QTY: x|$x.qty])" + known
                + "), known: LH(day: StrictDate[1]|%1$s::Fill.all($day)->project(~[ID: x|$x.id, QTY: x|$x.qty])" + known
                + "), known_at: LH(at: DateTime[1]|%1$s::Fill.all($at)->project(~[ID: x|$x.id, NO: x|$x.marks.no])" + known
                + "), desks: LH(day: StrictDate[1]|%1$s::Fill.all($day)->project(~[DESK: x|$x.desk, QTY: x|$x.qty])" + known
                + "->groupBy(~[DESK], ~[TOTAL: x|$x.QTY : y|$y->sum()])->filter(x|$x.TOTAL > 1))");
        String fills = "ID,DESK,SYMBOL,DAY,QTY,PX,FEE,LOT,RATE\n";
        p.load("Fills", "FILL", fills + "1,A,IBM,,10,,,,\n2,B,,,1,,,,\n");
        p.load("Fills", "FILL", fills + "1,A,IBM,,15,,,,\n3,B,,,2,,,,\n");
        p.load("Marks", "MARK", "NO,KEY,MARKED,PRICE,SECTOR\n1,IBM,,,\n");
        p.load("Marks", "MARK", "NO,KEY,MARKED,PRICE,SECTOR\n2,IBM,,,\n");
        p.deploy();
        p.ended("FILL", "2026-12-01 09:00:00", "2026-12-03 00:00:00");
        p.ended("MARK", "2026-12-01 12:00:00", "2026-12-04 12:00:00");
        assertEquals(List.of("1,10", "2,1"), p.read(UTC, "ID, QTY", p.deployed("early")));
        Map<String, List<String>> days = Map.of("2026-12-01", List.of(), "2026-12-02", List.of("1,10", "2,1"), "2026-12-03",
                List.of("1,15", "3,2"), "2026-12-31", List.of("1,15", "3,2"));
        for (Map.Entry<String, List<String>> day : days.entrySet()) {
            assertEquals(day.getValue(), inOrder(p.query("|#P{" + p.point("known") + "(%" + day.getKey() + ")}#")), day.getKey());
            assertEquals(day.getValue(), p.read(UTC, "ID, QTY", called(p.deployed("known"), day(day.getKey()))), day.getKey());
        }
        Map<String, List<String>> times = Map.of("2026-12-01 09:00:00", List.of("1,", "2,"), "2026-12-01 12:00:00", List.of("1,1", "2,"),
                "2026-12-04 11:59:59", List.of("1,1", "3,"), "2026-12-04 12:00:00", List.of("1,2", "3,"));
        for (Map.Entry<String, List<String>> at : times.entrySet()) {
            assertEquals(at.getValue(), inOrder(p.query("|#P{" + p.point("known_at") + "(%" + at.getKey().replace(' ', 'T') + ")}#")),
                    at.getKey());
            assertEquals(at.getValue(), p.read(UTC, "ID, NO", called(p.deployed("known_at"),
                    "TIMESTAMP '" + at.getKey() + "'")), at.getKey());
        }
        assertEquals(List.of("A,10"), p.read(UTC, "DESK, TOTAL", called(p.deployed("desks"), day("2026-12-02"))));
        assertEquals(List.of("A,15", "B,2"), p.read(UTC, "DESK, TOTAL", called(p.deployed("desks"), day("2026-12-03"))));
    }

    /** A function takes a Decimal, every digit of it: 1.005 is not 1. */
    @Test
    void aFunctionTakesADecimal() throws Exception {
        Project p = new Project(database(), "over: LH(d: Decimal[1]|#I{%1$s::Trades.TRADE}#->latest()->filter(t|$t.PX > $d)"
                + "->select(~[ID])), exactly: LH(d: Decimal[0..1]|#I{%1$s::Trades.TRADE}#->latest()->filter(t|$t.PX == $d)"
                + "->select(~[ID])), scaled: LH(d: Decimal[1]|#I{%1$s::Trades.TRADE}#->latest()->filter(t|$t.PX->isNotEmpty())"
                + "->extend(~[MORE: t|$d + 0.5D, OVER: t|$t.PX->toOne() / $d])->select(~[ID, MORE, OVER]))");
        p.load("ID,VENUE,QTY,DAY,PX,SEEN,OK\n1,,,,1.005,,\n2,,,,1,,\n3,,,,2,,\n4,,,,,,\n5,,,,-1.0051,,\n");
        assertEquals(3 + RECORDS, p.deploy().size());
        assertEquals(List.of("1", "3"), inOrder(p.query("|#P{" + p.point("over") + "(1.0049D)}#")));
        assertEquals(List.of("1", "3"), p.read(UTC, "ID", called(p.deployed("over"), decimal("1.0049"))));
        assertEquals(List.of("3"), p.read(UTC, "ID", called(p.deployed("over"), decimal("1.005"))));
        assertEquals(List.of("3"), p.read(UTC, "ID", called(p.deployed("over"), decimal("1.005000000000000001"))));
        assertEquals(List.of("1", "2", "3"), p.read(UTC, "ID", called(p.deployed("over"), decimal("-1.0051"))));
        assertEquals(List.of("1"), p.read(UTC, "ID", called(p.deployed("exactly"), decimal("1.005"))));
        assertEquals(p.query("|#P{" + p.point("exactly") + "([])}#"), p.read(UTC, "ID", called(p.deployed("exactly"), decimal("NULL"))));
        assertEquals(List.of("3"), p.read(UTC, "ID", called(p.deployed("scaled"), decimal("1.005")) + " WHERE MORE = 1.505 AND OVER > 1.99"));
        String lites = String.valueOf(assertThrows(DataError.class, () -> p.query("|#P{" + p.point("scaled") + "(0D)}#")).getMessage());
        String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID, OVER", called(p.deployed("scaled"),
                decimal("0")))).getMessage());
        assertTrue(said.contains(lites), said + " says " + lites);
        // a number written without a point is a Decimal too, in arithmetic past what a small integer holds
        Project large = new Project(database(), "large: LH(d: Decimal[1]|" + FILL + "->filter(x|$x.ID == 1)->extend(~[A: x|$d * 1000000,"
                + " B: x|$d * $x.QTY->toOne() * 1000000, C: x|$d * $d])->select(~[A, B, C]))");
        large.load("Fills", "FILL", FILLS);
        large.deploy();
        assertEquals(List.of(String.join(",", worked("5000000000"), worked("50000000000"), worked("25000000"))), large.query(
                "|#P{" + large.point("large") + "(5000D)}#"));
        assertEquals(List.of("1"), large.read(UTC, "1", called(large.deployed("large"), decimal("5000"))
                + " WHERE A = 5000000000 AND B = 50000000000 AND C = 25000000"));
        // one whose parameter is a whole number instead is another function to its reader
        Project whole = new Project(p.database, "over: LH(d: Integer[1]|#I{%1$s::Trades.TRADE}#->latest()->filter(t|$t.ID > $d)"
                + "->select(~[ID]))");
        String other = String.valueOf(assertThrows(DataError.class, whole::deploy).getMessage()).toLowerCase(Locale.ROOT);
        assertTrue(other.startsWith(("the access point " + p.point("over") + " is deployed as " + p.deployed("over")
                + " with other parameters: ").toLowerCase(Locale.ROOT)), other);
        assertEquals(List.of("3"), p.read(UTC, "ID", called(p.deployed("over"), decimal("1.5"))));
    }

    /** A function takes a Number as it takes a Decimal, and a Date as a time: a day is its first moment. */
    @Test
    void aFunctionTakesANumberAndADate() throws Exception {
        String trades = "|#I{%1$s::Trades.TRADE}#->latest()->filter(t|";
        Project p = new Project(database(), "over: LH(n: Number[1]" + trades + "$t.PX >= $n)->select(~[ID])), since: LH(d: Date[1]"
                + trades + "$t.SEEN >= $d)->select(~[ID])), settled: LH(d: Date[1]" + trades + "$t.DAY >= $d)->select(~[ID]))");
        p.load(TRADES);
        p.deploy();
        assertEquals(List.of("2", "3"), inOrder(p.query("|#P{" + p.point("over") + "(2.25D)}#")));
        assertEquals(List.of("2", "3"), p.read(UTC, "ID", called(p.deployed("over"), decimal("2.25"))));
        assertEquals(List.of("1"), inOrder(p.query("|#P{" + p.point("since") + "(%2026-12-23T11:30:01)}#")));
        assertEquals(List.of("1"), p.read(UTC, "ID", called(p.deployed("since"), "TIMESTAMP '2026-12-23 11:30:01'")));
        assertEquals(List.of("1", "2"), inOrder(p.query("|#P{" + p.point("since") + "(%2026-12-23)}#")));
        assertEquals(List.of("1", "2"), p.read(UTC, "ID", called(p.deployed("since"), "TIMESTAMP '2026-12-23 00:00:00'")));
        assertEquals(List.of("1", "2"), inOrder(p.query("|#P{" + p.point("settled") + "(%2026-12-23)}#")));
        for (String zone : ZONES) {
            assertEquals(List.of("1", "2"), p.read(zone, "ID", called(p.deployed("settled"), "TIMESTAMP '2026-12-23 00:00:00'")), zone);
        }
    }

    /** A function's argument is read where a group and a window take one: in a group's key and in what is made of the key, as
     *  the text between joined names, as how many tiles, which row back or forward and which row of all, and as the places
     *  of a rounding. Where a row back or forward must be a constant, it is refused by name. */
    @Test
    void aFunctionsArgumentIsReadInAKeyAndAsAWindowsOffset() throws Exception {
        String key = "->extend(~[K: x|$x.ID > $n])->groupBy(~[K], ~[T: x|$x.QTY : y|$y->sum()])";
        String window = "->extend(over(~DESK, ascending(~ID)), ~[";
        Map<String, String> points = new java.util.LinkedHashMap<>(Map.of(
                "summed", "->extend(~[K: x|$x.ID + $n])->groupBy(~[K], ~[T: x|$x.QTY : y|$y->sum()])->extend(~[A: x|$x.K->toOne() * 2])"
                        + "->select(~[K, T, A])",
                "halves", window + "A: {p,w,r|$p->ntile($r, $n)}])->select(~[ID, A])",
                "nths", window + "A: {p,w,r|$p->nth($w, $r, $n).PX}])->select(~[ID, A])",
                "places", "->filter(x|$x.PX->isNotEmpty())->extend(~[A: x|round($x.PX->toOne()->toFloat(), $n)])->select(~[ID, A])"));
        Map<String, String> compared = Map.of("worded", key + "->extend(~[A: x|if($x.K->toOne(), |'big', |'small')])->select(~[A, T])",
                "kept", key + "->filter(x|$x.K->toOne())->select(~[T])");
        Map<String, String> offsets = Map.of("back", window + "A: {p,w,r|$p->lag($r, $n).ID}])->select(~[ID, A])", "forward",
                window + "A: {p,w,r|$p->lead($r, $n).ID}])->select(~[ID, A])");
        if (offsetsAreConstants()) {
            for (String query : offsets.values()) {
                Project refused = new Project(database(), "p: LH(n: Integer[1]|" + FILL + query + ")");
                String said = String.valueOf(assertThrows(com.legend.error.NotImplementedException.class, refused::deploy).getMessage());
                assertTrue(said.contains("which takes a constant there"), said);
            }
        } else {
            points.putAll(offsets);
        }
        if (readsAComparedKeyAgain()) {
            points.putAll(compared);
        }
        Project p = new Project(database(), String.join(", ", points.entrySet().stream().map(e -> e.getKey()
                + ": LH(n: Integer[1]|" + FILL + e.getValue() + ")").toList()) + ", joined: LH(by: String[1]|" + FILL
                + "->groupBy(~[SYMBOL], ~[A: x|$x.SYMBOL : y|$y->joinStrings($by)])), joined_so_far: LH(by: String[1]|" + FILL + window
                + "A: {p,w,r|$r.SYMBOL} : y|$y->joinStrings($by)])->select(~[ID, A])), joined_over: LH(by: String[1]|" + FILL
                + "->extend(over(~SYMBOL), ~[A: {p,w,r|$r.SYMBOL} : y|$y->joinStrings($by)])->select(~[ID, A])), joined_in_groups:"
                + " LH(by: String[1]|" + FILL + "->groupBy(~[DESK, SYMBOL], ~[N: x|$x.ID : y|$y->count()])->extend(over(~SYMBOL),"
                + " ~[A: {p,w,r|$r.SYMBOL} : y|$y->joinStrings($by)])->select(~[DESK, SYMBOL, A]))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        for (String point : points.keySet()) {
            List<String> lites = inOrder(p.query("|#P{" + p.point(point) + "(2)}#"));
            assertEquals(lites, inOrder(read(p, UTC, "SELECT * FROM " + called(p.deployed(point), "2")).stream()
                    .map(r -> r.replace("null", "")).toList()), point);
        }
        if (points.containsKey("back")) {
            assertEquals(List.of("1,", "2,", "3,1", "4,2", "5,", "6,", "7,5", "8,6", "9,"), inOrder(p.query("|#P{" + p.point("back")
                    + "(2)}#")));
        }
        assertEquals(inOrder(p.query("|#P{" + p.point("joined") + "('/')}#")), inOrder(p.read(UTC, "SYMBOL, A", called(
                p.deployed("joined"), "'/'"))));
        for (String over : List.of("joined_so_far", "joined_over", "joined_in_groups")) {
            String its = over.equals("joined_in_groups") ? "DESK, SYMBOL, A" : "ID, A";
            assertEquals(inOrder(p.query("|#P{" + p.point(over) + "('/')}#")), inOrder(p.read(UTC, its, called(p.deployed(over),
                    "'/'"))), over);
            assertTrue(String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, its, called(p.deployed(over),
                    "CAST(NULL AS VARCHAR)"))).getMessage()).contains("no value is given for by, which takes one"), over);
        }
        // none given where a database takes a constant or a number of its own kind is refused as anywhere else
        for (String point : points.keySet()) {
            assertThrows(DataError.class, () -> read(p, UTC, "SELECT * FROM " + called(p.deployed(point), "CAST(NULL AS "
                    + noneOf("Integer") + ")")), point);
        }
        assertTrue(String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "SYMBOL, A", called(p.deployed("joined"),
                "CAST(NULL AS VARCHAR)"))).getMessage()).contains("no value is given for by, which takes one"));
    }

    /** A function's argument stands where a form of a text takes one, as lite's own read has it, and none given is refused. */
    @Test
    void aFunctionsArgumentIsReadInAFormOfATexts() throws Exception {
        Map<String, String> made = ordered(
                "formatted", "format('%%s: %%s', [$t, $x.QTY->toOne()])",
                "how_far", "levenshteinDistance($x.S, $t)->toString()",
                "how_near", "round(jaroWinklerSimilarity($t, $x.S), 9)->toString()",
                "whole", "$x.S->matches($t)->toString()",
                "part", "regexpLike($x.S, $t)->toString()",
                "put_in", "regexpReplace($x.S, '[A-M]', $t, true)",
                "taken_out", "regexpReplace($x.S, $t, '-', false)",
                "hashed", "hash($t + $x.S, meta::pure::functions::hash::HashType.SHA256)",
                "cut_in", "$x.S->split($t)->size()->toString()",
                "first_part", "'-' + ($x.S + $t + 'end')->split($t)->at(1)",
                "among", "$x.S->split('M')->contains($t)->toString()",
                "how_often", "regexpCount($x.S, $t)->toString()",
                "found_at", "regexpIndexOf($x.S, $t)->toString()",
                "put_between", "joinStrings([$x.S, 'and', $x.S], $t)",
                "one_of", "joinStrings([$x.S, $t], '/')");
        Map<String, String> forms = new java.util.LinkedHashMap<>();
        made.forEach((point, form) -> forms.put(point, "->filter(x|$x.SYMBOL->isNotEmpty() && $x.QTY->isNotEmpty())->extend(~[S: x|"
                + "$x.SYMBOL->toOne()])->extend(~[A: x|" + form + "])"));
        Project p = new Project(database(), String.join(", ", forms.entrySet().stream().map(e -> e.getKey() + ": LH(t: String[1]|" + FILL
                + e.getValue() + "->select(~[ID, A]))").toList()));
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        for (String point : forms.keySet()) {
            for (String given : List.of("IBM", "[A-M]", "é")) {
                assertEquals(inOrder(p.query("|#P{" + p.point(point) + "('" + given + "')}#")), inOrder(p.read(UTC, "ID, A", called(
                        p.deployed(point), "'" + given + "'"))), point + " of " + given);
            }
            assertTrue(String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "ID, A", called(p.deployed(point),
                    "CAST(NULL AS VARCHAR)"))).getMessage()).contains("no value is given for t, which takes one"), point);
        }
    }

    /** Lite's own query finds a text by a pattern its row makes, which no statement writes out. */
    @Test
    void aTextIsFoundByAPatternOfItsRow() throws Exception {
        Project p = new Project(database(), "p: LH(|" + FILL + "->select(~[ID]))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        assertEquals(List.of("1,2,-1", "3,3,-1", "7,3,-1"), inOrder(p.query("|" + FILL.formatted(p.database.own()) + "->filter(x|$x.ID->in([1, 3, 7]))"
                + "->extend(~[S: x|$x.SYMBOL->toOne()])->extend(~[AT: x|regexpIndexOf($x.S, '[' + $x.S->right(1) + ']'), NONE: x|"
                + "regexpIndexOf($x.S, '[' + $x.S->right(1) + ']Q')])->select(~[ID, AT, NONE])")));
    }

    /** A text that is no number, and a remainder by zero, raise in a view what they raise in lite's own read. */
    @Test
    void whatIsNoNumberRaisesLitesWordsToAnyReader() throws Exception {
        Project p = new Project(database(), "misread: LH(|" + FILL + "->filter(x|$x.ID == 1)->extend(~[N: x|parseInteger("
                + "$x.SYMBOL->toOne())])->select(~[N])), misread_too: LH(|" + FILL + "->filter(x|$x.ID == 1)->extend(~[N: x|"
                + "parseFloat($x.SYMBOL->toOne())])->select(~[N]))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        for (String point : List.of("misread", "misread_too")) {
            String lites = String.valueOf(assertThrows(DataError.class, () -> p.query("|#P{" + p.point(point) + "}#")).getMessage());
            String said = String.valueOf(assertThrows(DataError.class, () -> p.read(UTC, "N", p.deployed(point))).getMessage());
            assertTrue(!lites.isBlank() && said.contains(lites), said + " says " + lites);
        }
    }

    /** Deployed twice, and changed: each is replaced where it is, one of other logic and one of a new last column, a view and
     *  a function, and one the model no longer has stays, and is listed. */
    @Test
    void deployedAgainEachIsReplaced_andOneTakenOutIsListed() throws Exception {
        Db database = database();
        Project first = new Project(database, FIRST);
        first.load(TRADES);
        assertEquals(first.lines(FIRST_SAID), first.deploy());
        assertEquals(first.lines(FIRST_SAID), first.deploy());
        assertEquals(List.of("1,XLON"), first.read(UTC, "ID, VENUE", first.deployed("trades") + " WHERE ID = 1"));
        String at = first.deployed("at");
        assertEquals(List.of("1,XLON"), first.read(UTC, "ID, VENUE", called(at, "'XLON'", "DATE '2026-12-24'")));

        Project p = new Project(database, SECOND);
        assertEquals(p.lines("%1$s::desk.trades,%1$s__desk.trades,view", "%1$s::desk.at,%1$s__desk.at,function",
                "%1$s::desk.every,%1$s__desk.every,function", "%1$s::desk.plain,%1$s__desk.plain,view",
                record("refreshed"), record("refreshed_from"), "%1$s::desk.ticking,,left out: its target is deephaven",
                "%1$s::desk.old,%1$s__desk.old,left over view", "%1$s::desk.old_refreshed,%1$s__desk.old_refreshed,left over view"),
                p.deploy());
        // a view of one more column
        assertEquals(List.of("1,XLON,1"), p.read(UTC, "ID, VENUE, CASE WHEN TWICE = 5 THEN 1 END", p.deployed("trades")
                + " WHERE ID = 1"));
        // a function of another filter and one more column
        assertEquals(List.of(), p.read(UTC, "ID, VENUE", called(at, "'XLON'", "DATE '2026-12-24'")));
        assertEquals(List.of("1,XLON,2026-12-24,1"), p.read(UTC, "ID, VENUE, DAY, CASE WHEN QTY = 2.5 THEN 1 END", called(at,
                "'XLON'", "DATE '2026-01-01'")));
        // a view of other logic
        assertEquals(List.of("3,"), p.read(UTC, "ID, VENUE", p.deployed("plain")));
        // the one taken out is as it was
        assertEquals(List.of("1", "2", "3"), p.read(UTC, "ID", p.deployed("old")));
        assertEquals(p.deploy(), p.deploy());
    }

    /** Deployed again with nothing changed, nothing is refused: a view and a function of each type a column of an ingest
     *  has, and a view of each an expression gives. */
    @Test
    void deployedAgainAsItWasNothingIsRefused() throws Exception {
        String every = "#I{%1$s::Every.EVERY}#->latest()";
        Project p = new Project(database(), points() + ", every_type: LH(|" + every + "), every_type_to: LH(n: Integer[1]|"
                + every + "->filter(t|$t.N <= $n))");
        List<String> said = p.deploy();
        assertEquals(said, p.deploy());
        // and as another program finds it, which opens a file anew
        letGo();
        assertEquals(said, p.deploy());
    }

    private static final String TRADE = "#I{%1$s::Trades.TRADE}#->latest()";

    private static final String KEPT = "v: LH(|" + TRADE + "->select(~[ID, VENUE, PX]))";

    private static final String CALLED = "f: LH({n: Integer[1], since: StrictDate[1]|" + TRADE
            + "->filter(t|($t.ID <= $n) && ($t.DAY >= $since))->select(~[ID, VENUE, PX])})";

    /** A change that takes away, renames or makes another of what a reader of a view or a function has is refused by name, and
     *  leaves each as it was and nothing new. */
    @Test
    void aChangeThatWouldBreakAReaderIsRefused_andAllIsAsItWas() throws Exception {
        Db database = database();
        Project p = new Project(database, KEPT + ", " + CALLED);
        p.load(TRADES);
        p.deploy();
        String wide = "#I{%1$s::Fills.FILL}#->latest()";
        String filtered = "f: LH({n: Integer[1], since: StrictDate[1]|" + TRADE + "->filter(t|($t.ID <= $n) && ($t.DAY >= $since))";
        String lost = " with a column that the model does not give any more (it gives %s)";
        String other = ", where PX has another type";
        Map<String, String> changes = ordered(
                "v: LH(|" + TRADE + "->select(~[ID, VENUE]))", lost.formatted("ID, VENUE"),
                "v: LH(|" + TRADE + "->select(~[ID, PX]))", lost.formatted("ID, PX"),
                "v: LH(|" + TRADE + "->select(~[ID, VENUE, PX])->rename(~VENUE, ~PLACE))", lost.formatted("ID, PLACE, PX"),
                "v: LH(|" + TRADE + "->extend(~[P: t|$t.PX->toOne()->toFloat()])->select(~[ID, VENUE, P])->rename(~P, ~PX))",
                        other,
                // a decimal of fewer digits
                "v: LH(|" + wide + "->select(~[ID, SYMBOL, PX])->rename(~SYMBOL, ~VENUE))", other,
                "v: LH(n: Integer[1]|" + TRADE + "->filter(t|$t.ID <= $n)->select(~[ID, VENUE, PX]))",
                        ", a view, and would be a function",
                filtered + "->select(~[ID, VENUE])})", lost.formatted("ID, VENUE"),
                filtered + "->extend(~[P: t|$t.PX->toOne()->toFloat()])->select(~[ID, VENUE, P])->rename(~P, ~PX)})",
                        other,
                CALLED.replace("n: Integer[1]", "m: Integer[1]").replace("$n", "$m"), " with other parameters",
                CALLED.replace("n: Integer[1]", "n: Float[1]").replace("$t.ID <= $n", "$t.QTY <= $n"), " with other parameters",
                CALLED.replace("n: Integer[1], since: StrictDate[1]", "since: StrictDate[1], n: Integer[1]"), " with other parameters",
                CALLED.replace("n: Integer[1], ", "n: Integer[1], most: Integer[1], "), " with other parameters",
                "f: LH(|" + TRADE + "->select(~[ID, VENUE, PX]))", ", a function, and would be a view");
        for (Map.Entry<String, String> change : changes.entrySet()) {
            String its = change.getKey().substring(0, 1);
            Project changed = new Project(database, "before: LH(|" + TRADE + "->select(~[ID])), " + (its.equals("v")
                    ? change.getKey() + ", " + CALLED : KEPT + ", " + change.getKey()));
            String said = String.valueOf(assertThrows(DataError.class, changed::deploy, change.getKey()).getMessage());
            assertEquals(("the access point " + p.point(its) + " is deployed as " + p.deployed(its) + change.getValue()
                    + ": a deployed data product only gains columns, so leave this one as it is and make the change in a new"
                    + " access point beside it, or, if nobody uses it yet, have " + droppedBy(said) + " run and deploy again:"
                    + " whoever reads it loses it").toLowerCase(Locale.ROOT), said.toLowerCase(Locale.ROOT), change.getKey());
            assertEquals(List.of("1,XLON,1.5000", "2,XNYS,2.2500", "3,,3.0000"), p.read(UTC, "ID, VENUE, PX", p.deployed("v")));
            assertEquals(List.of("1,XLON,1.5000"), p.read(UTC, "ID, VENUE, PX", called(p.deployed("f"), "1",
                    "DATE '2026-01-01'")));
            assertThrows(DataError.class, () -> p.read(UTC, "ID", p.deployed("before")), change.getKey());
        }
    }

    /** The statements that a refused change says to have run. */
    static String droppedBy(String refusal) {
        String from = refusal.substring(refusal.indexOf(", have ") + ", have ".length());
        return from.substring(0, from.indexOf(" run and deploy again"));
    }

    /** What nobody uses yet is made anew by what its refusal says: that run as it is written, a deploy makes the model's. Only
     *  where a function there takes other parameters does one who runs it look up theirs, on a database that asks for them. */
    @Test
    void whatNobodyUsesIsTakenAwayAsTheRefusalSays_andDeployedAnew() throws Exception {
        Db database = database();
        String filtered = "LH({n: Integer[1], since: StrictDate[1]|" + TRADE + "->filter(t|($t.ID <= $n) && ($t.DAY >= $since))";
        String view = "LH(|" + TRADE + "->select(~[ID, VENUE, PX]))";
        String function = filtered + "->select(~[ID, VENUE, PX])})";
        Project p = new Project(database, "fewer: " + view + ", moved: " + view + ", moved_called: " + function + ", to_function: " + view + ", fewer_called: "
                + function + ", other_called: " + function + ", to_view: " + function);
        p.load(TRADES);
        p.deploy();
        String less = "LH(|" + TRADE + "->select(~[ID, VENUE]))";
        Project changed = new Project(database, "fewer: " + less + ", moved: LH(|" + TRADE + "->select(~[VENUE, ID, PX])), moved_called: "
                + filtered + "->select(~[PX, VENUE, ID])}), to_function: " + function + ", fewer_called: " + filtered + "->select(~[ID, VENUE])}), other_called: LH(n: Integer[1]|" + TRADE
                + "->filter(t|$t.ID <= $n)->select(~[ID, VENUE, PX])), to_view: " + less);
        List<String> refused = new ArrayList<>();
        for (String point : List.of("fewer", "to_function", "fewer_called", "other_called", "to_view")) {
            String said = String.valueOf(assertThrows(DataError.class, changed::deploy, point).getMessage());
            assertTrue(said.contains(p.point(point) + " is deployed as "), point + " in: " + said);
            refused.add(droppedBy(said));
            changed.change(droppedBy(said).replaceAll("<.*>", "NUMBER, DATE").split("; "));
        }
        assertEquals(7 + RECORDS, changed.deploy().size(), refused.toString());
        assertEquals(List.of("1,XLON", "2,XNYS", "3,"), p.read(UTC, "ID, VENUE", p.deployed("fewer")));
        // a column that the model has moved is no change: nobody is asked to take anything away
        for (String moved : List.of(p.deployed("moved"), called(p.deployed("moved_called"), "3", "DATE '2026-01-01'"))) {
            assertEquals(List.of("1,XLON,1.5000", "2,XNYS,2.2500", "3,,3.0000"), p.read(UTC, "ID, VENUE, PX", moved));
            assertEquals(keepsPlaces() ? "1" : moved.equals(p.deployed("moved")) ? "XLON" : "1.5000", p.byPlace(moved).stream()
                    .filter(r -> r.contains("XLON")).findFirst().orElseThrow().getFirst());
        }
        assertEquals(List.of("1,XLON"), p.read(UTC, "ID, VENUE", called(p.deployed("to_function"), "1", "DATE '2026-01-01'")));
        assertEquals(List.of("1,XLON"), p.read(UTC, "ID, VENUE", called(p.deployed("fewer_called"), "1", "DATE '2026-01-01'")));
        assertEquals(List.of("1,XLON"), p.read(UTC, "ID, VENUE", called(p.deployed("other_called"), "1")));
        assertEquals(List.of("1,XLON", "2,XNYS", "3,"), p.read(UTC, "ID, VENUE", p.deployed("to_view")));
    }

    /** A table that holds rows is given a new column with the view and the function that read it, whoever reads them still
     *  can, and the rows there have nothing in it. Where one of those would no longer have what its readers have, no table is
     *  given anything: a load of the model as it was lands still. */
    @Test
    void aTableGrowsWithWhatReadsIt_orNothingChanges() throws Exception {
        Db database = database();
        Project p = new Project(database, KEPT + ", " + CALLED);
        p.load(TRADES);
        p.deploy();
        java.util.function.UnaryOperator<String> more = model -> model.replace("OK: Boolean )", "OK: Boolean, DESK: Varchar(4), RATE: Double )");
        for (String broken : List.of("->select(~[ID, DESK, PX]))", "->select(~[ID, VENUE, RATE])->rename(~RATE, ~PX))")) {
            Project refused = new Project(database, "v: LH(|" + TRADE + broken + ", " + CALLED, null, more);
            assertTrue(String.valueOf(assertThrows(DataError.class, refused::deploy, broken).getMessage()).contains(
                    ": a deployed data product only gains columns, so leave this one"), broken);
            p.load(TRADES);
        }
        Project grown = new Project(database, KEPT.replace("PX]", "PX, DESK, RATE]") + ", " + CALLED.replace("PX]", "PX, DESK]"),
                null, more);
        assertEquals(p.deploy(), grown.deploy());
        assertEquals(List.of("1,1.5000,,", "2,2.2500,,", "3,3.0000,,"), grown.read(UTC, "ID, PX, DESK, RATE", p.deployed("v")));
        assertEquals(List.of("1,XLON,"), grown.read(UTC, "ID, VENUE, DESK", called(p.deployed("f"), "1", "DATE '2026-01-01'")));
        grown.load(TRADES.replace(",OK\n", ",OK,DESK,RATE\n").replace("true\n", "true,FX,1.5\n").replace("false\n", "false,,\n"));
        assertEquals(List.of("1,1.5000,FX", "2,2.2500,", "3,3.0000,FX"), grown.read(UTC, "ID, PX, DESK", p.deployed("v")));
        assertEquals(List.of("1,XLON,FX"), grown.read(UTC, "ID, VENUE, DESK", called(p.deployed("f"), "1", "DATE '2026-01-01'")));
        assertEquals(grown.deploy(), grown.deploy());
    }

    /** Access points that show all of a dataset and of a materialized view: alone, with a column more, two of them joined, and
     *  a function over each. */
    static final String WHOLE = String.join(", ", List.of("trades: LH(|" + TRADE + ")", "sums: LH(|#I{%1$s::Sums.SUM}#->latest())",
            "more: LH(|" + TRADE + "->extend(~[TWICE: t|$t.QTY->toOne() * 2]))", "both: LH(|" + both() + ")",
            "trades_to: LH(n: Integer[1]|" + TRADE + "->filter(t|$t.ID <= $n))",
            "sums_to: LH(n: Integer[1]|#I{%1$s::Sums.SUM}#->latest()->filter(t|$t.ID <= $n))",
            "more_to: LH(n: Integer[1]|" + TRADE + "->extend(~[TWICE: t|$t.QTY->toOne() * 2])->filter(t|$t.ID <= $n))",
            "both_to: LH(n: Integer[1]|" + both() + "->filter(t|$t.ID <= $n))"));

    private static String both() {
        return TRADE + "->join(#I{%1$s::Sums.SUM}#->latest()->rename(~ID, ~OF)->rename(~LAKE_IN_ID, ~ITS_IN)->rename(~LAKE_OUT_ID, ~ITS_OUT)"
                + "->rename(~LAKE_DIGEST, ~ITS_DIGEST), JoinKind.INNER, {t, s|$t.ID == $s.OF})";
    }

    /** What changes in turn in the model of {@link #WHOLE}, and its product's text never: a column at the end of a dataset and
     *  of a view, one in the middle of each, and one of each moved. */
    static final List<Map<String, String>> GROWN = List.of(
            Map.of("OK: Boolean )", "OK: Boolean, DESK: Varchar(4) )", "y|$y->count()])", "y|$y->count(), LEAST: t|$t.QTY : y|$y->min()])"),
            Map.of("ID: BigInt[1], VENUE: Varchar(8), QTY", "ID: BigInt[1], BOOK: Varchar(4), VENUE: Varchar(8), QTY",
                    "~[MOST: t", "~[FIRST: t|$t.DAY : y|$y->min(), MOST: t"),
            Map.of("BOOK: Varchar(4), VENUE: Varchar(8), QTY: Double", "BOOK: Varchar(4), QTY: Double, VENUE: Varchar(8)",
                    "MOST: t|$t.QTY : y|$y->max(), DAYS: t|$t.DAY : y|$y->count()",
                    "DAYS: t|$t.DAY : y|$y->count(), MOST: t|$t.QTY : y|$y->max()"));

    /** The models of {@link #WHOLE}, each with one more of {@link #GROWN}. */
    List<Project> grown(Db database) {
        List<Project> all = new ArrayList<>(List.of(new Project(database, WHOLE)));
        for (int i = 1; i <= GROWN.size(); i++) {
            List<Map<String, String>> changes = GROWN.subList(0, i);
            all.add(new Project(database, WHOLE, null, model -> {
                String its = model;
                for (Map<String, String> change : changes) {
                    for (Map.Entry<String, String> one : change.entrySet()) {
                        assertTrue(its.contains(one.getKey()), one.getKey() + " in: " + its);
                        its = its.replace(one.getKey(), one.getValue());
                    }
                }
                return its;
            }));
        }
        return all;
    }

    /** Each access point of {@link #WHOLE}, as {@code p}'s query names it, by what a reader's own SQL calls what is deployed. */
    Map<String, String> whole(Project p) {
        Map<String, String> asked = new java.util.LinkedHashMap<>();
        for (String id : List.of("trades", "sums", "more", "both")) {
            asked.put(p.deployed(id), "#P{" + p.point(id) + "}#");
            asked.put(called(p.deployed(id + "_to"), "2"), "#P{" + p.point(id) + "_to(2)}#");
        }
        return asked;
    }

    /** A product that shows a dataset or a materialized view whole grows with it, whatever its text: each column its readers have
     *  keeps its name and its type, and its place where the database can keep it, one it gains comes after them, and one that
     *  is moved in the model is moved nowhere. Lite reads it by the names, with the model before and the one after. */
    @Test
    void whatAProductShowsWholeGrowsWithIt() throws Exception {
        Db database = database();
        List<Project> models = grown(database);
        Project first = models.getFirst();
        first.load(TRADES);
        first.deploy();
        first.refresh();
        List<String> loaded = List.of("ID,VENUE,QTY,DAY,PX,SEEN,OK,DESK\n1,XLON,2.5,2026-12-24,1.5,2026-12-24 10:00:00,true,FX\n"
                + "2,XNYS,3.5,2026-12-23,2.25,2026-12-23 11:30:00,false,FX\n3,,4.5,2026-12-20,3,2026-12-20 09:00:00,true,\n",
                "ID,BOOK,VENUE,QTY,DAY,PX,SEEN,OK,DESK\n1,B,XLON,2.5,2026-12-24,1.5,2026-12-24 10:00:00,true,FX\n"
                + "2,,XNYS,3.5,2026-12-23,2.25,2026-12-23 11:30:00,false,FX\n3,,,4.5,2026-12-20,3,2026-12-20 09:00:00,true,\n",
                "ID,BOOK,QTY,VENUE,DAY,PX,SEEN,OK,DESK\n1,B,2.5,XLON,2026-12-24,1.5,2026-12-24 10:00:00,true,FX\n"
                + "2,C,3.5,XNYS,2026-12-23,2.25,2026-12-23 11:30:00,false,FX\n3,,4.5,,2026-12-20,3,2026-12-20 09:00:00,true,\n");
        for (int i = 1; i < models.size(); i++) {
            Project before = models.get(i - 1);
            Project after = models.get(i);
            Map<String, List<List<String>>> had = new java.util.LinkedHashMap<>();
            Map<String, List<String>> named = new java.util.LinkedHashMap<>();
            for (Map.Entry<String, String> point : whole(before).entrySet()) {
                had.put(point.getKey(), before.byPlace(point.getKey()));
                named.put(point.getValue(), inOrder(before.query("|" + point.getValue())));
            }
            assertEquals(before.deploy(), after.deploy().stream().filter(l -> !l.contains(",to refresh")).toList());
            boolean moved = i == models.size() - 1;
            for (Map.Entry<String, String> point : whole(after).entrySet()) {
                List<List<String>> has = after.byPlace(point.getKey());
                List<List<String>> theirs = had.get(point.getKey());
                if (keepsPlaces()) {
                    int places = theirs.getFirst().size();
                    assertEquals(theirs, has.stream().map(r -> r.subList(0, places)).toList(), i + " " + point);
                    assertTrue(moved ? has.getFirst().size() == places : has.getFirst().size() > places, i + " " + point);
                }
                assertEquals(named.get(point.getValue()), inOrder(before.query("|" + point.getValue())), i + " " + point);
            }
            assertEquals(after.deploy(), after.deploy());
            after.load(loaded.get(i - 1));
            after.refresh();
            for (String point : whole(after).values()) {
                assertEquals(named.get(point).size(), after.query("|" + point).size(), i + " " + point);
                assertEquals(named.get(point).size(), before.query("|" + point).size(), i + " " + point);
            }
            assertEquals(List.of("1,XLON,2.5,FX", "2,XNYS,3.5,FX"), after.query("|#P{" + after.point("trades_to(2)}#")
                    + "->select(~[ID, VENUE, QTY, DESK])->sort(ascending(~ID))"));
            assertEquals(List.of("1,XLON,2.5,2.5,1", "2,XNYS,3.5,3.5,1", "3,,4.5,4.5,1"), after.query("|#P{" + after.point("both}#")
                    + "->select(~[ID, VENUE, QTY, MOST, DAYS])->sort(ascending(~ID))"));
        }
    }

    /** A model newer than the deploy, whose product reads a column that is not there yet, is told which access point that is of
     *  and what to deploy, with the database's own words; and nothing of it where the column is not asked for. */
    @Test
    void aModelNewerThanTheDeployIsToldToDeploy() throws Exception {
        List<Project> models = grown(database());
        models.getFirst().load(TRADES);
        models.getFirst().deploy();
        Project newer = models.get(1);
        for (String point : List.of("trades}#", "trades_to(2)}#")) {
            String asked = "|#P{" + newer.point(point);
            String said = String.valueOf(assertThrows(com.legend.error.DataError.class, () -> newer.query(newer.deployment(), asked
                    + "->select(~[ID, DESK])")).getMessage());
            assertTrue(said.startsWith(newer.point(point.replaceAll("[(}].*", " "))
                    .strip() + " (") && said.contains(" is not there as this model has it: deploy "
                            + newer.deployment() + " first. The database says: ") && said.toUpperCase(Locale.ROOT).contains("DESK"), said);
            assertEquals(point.startsWith("trades}") ? 3 : 2, newer.query(newer.deployment(), asked + "->select(~[ID])").size());
        }
        newer.deploy();
        assertEquals(List.of("1,", "2,"), newer.query("|#P{" + newer.point("trades_to(2)}#") + "->select(~[ID, DESK])->sort(ascending(~ID))"));
    }

    /** What an earlier deploy made for a product whose access points are all left out now is listed too, and a product
     *  that never had one made here has no schema to look in. */
    @Test
    void whatAProductNoLongerMakesHereIsListed() throws Exception {
        String one = "one: LH(|#I{%1$s::Trades.TRADE}#->latest()->select(~[ID]))";
        Db database = database();
        Project first = new Project(database, one, "only: LH(|#I{%1$s::Trades.TRADE}#->latest()->select(~[ID, VENUE]))");
        first.load(TRADES);
        assertEquals(first.lines("%1$s::desk.one,%1$s__desk.one,view", record("refreshed"), record("refreshed_from"),
                "%1$s::side.only,%1$s__side.only,view", record("refreshed").replace("desk", "side"), record("refreshed_from").replace(
                        "desk", "side")), first.deploy());
        String elsewhere = "only: LH(Deephaven, |#I{%1$s::Trades.TRADE}#->latest()->select(~[ID, VENUE]))";
        Project p = new Project(database, one, elsewhere);
        assertEquals(p.lines("%1$s::desk.one,%1$s__desk.one,view", record("refreshed"), record("refreshed_from"),
                "%1$s::side.only,,left out: its target is deephaven", "%1$s::side.only,%1$s__side.only,left over view",
                "%1$s::side.only_refreshed,%1$s__side.only_refreshed,left over view",
                "%1$s::side.refreshed,%1$s__side.refreshed,left over view",
                "%1$s::side.refreshed_from,%1$s__side.refreshed_from,left over view"), p.deploy());
        assertEquals(List.of("1,XLON"), p.read(UTC, "ID, VENUE", database.own() + "__side.only WHERE ID = 1"));

        Project never = new Project(database(), one, elsewhere);
        never.load(TRADES);
        assertEquals(never.lines("%1$s::desk.one,%1$s__desk.one,view", record("refreshed"), record("refreshed_from"),
                "%1$s::side.only,,left out: its target is deephaven"), never.deploy());
    }

    /** A document and a time of every digit its database keeps are read through a view and a function as lite answers
     *  them. */
    @Test
    void aDocumentAndATimeOfEveryDigitAreRead() throws Exception {
        int digits = com.legend.database.Databases.dialect(type()).timestampColumnDigits();
        String at = "2026-12-22 09:30:00." + "123456789".substring(0, digits - 1) + "1";
        String later = "2026-12-22 09:30:00." + "123456789".substring(0, digits - 1) + "2";
        Project p = new Project(database(), """
                ticks: LH(|#I{%1$s::Ticks.TICK}#->latest()->select(~[TS, SYMBOL, DATA])
                  ->extend(~[PX: t|$t.DATA->get('px')->to(@Float)])),
                since: LH(from: DateTime[1]|#I{%1$s::Ticks.TICK}#->latest()->filter(t|$t.TS >= $from)
                  ->select(~[TS, SYMBOL, DATA]))
                """);
        p.load("Ticks", "TICK", "TS,SYMBOL,DATA\n" + at + ",AB,\"{\"\"name\"\":\"\"a name\"\",\"\"o\"\":{\"\"b\"\":1,\"\"a\"\":[1.50,null]},\"\"l\"\":[\"\"x y\"\",{\"\"c\"\":true}],\"\"px\"\":1.5}\"\n" + later + ",CD,\"{\"\"name\"\":\"\"a name\"\",\"\"o\"\":{\"\"b\"\":1,\"\"a\"\":[1.50,null]},\"\"l\"\":[\"\"x y\"\",{\"\"c\"\":true}],\"\"px\"\":2.5}\"\n");
        p.deploy();
        List<String> lites = p.query("|#P{" + p.point("ticks") + "}#->select(~[TS, SYMBOL, PX])->sort(ascending(~TS))");
        assertEquals(List.of(at.replace(' ', 'T') + "0".repeat(9 - digits) + "Z,AB,1.5", later.replace(' ', 'T')
                + "0".repeat(9 - digits) + "Z,CD,2.5"), lites);
        for (String zone : ZONES) {
            assertEquals(List.of(at + ",AB,1.5", later + ",CD,2.5"), p.read(zone, everyDigit("TS") + ", SYMBOL, PX",
                    p.deployed("ticks")), zone);
        }
        assertEquals(List.of("2"), read(p, UTC, "SELECT CAST(COUNT(*) AS VARCHAR) FROM " + p.deployed("ticks")
                + " WHERE DATA IS NOT NULL"));
        // a function's argument is a time of the digits its database keeps: the later tick alone is at or after it
        assertEquals(List.of(later + ",CD"), p.read(UTC, everyDigit("TS") + ", SYMBOL", called(p.deployed("since"),
                "TIMESTAMP '" + later + "'")));
        assertEquals(2, p.read(UTC, "TS, SYMBOL", called(p.deployed("since"), "TIMESTAMP '" + at + "'")).size());
    }

    /** The columns the stranger reads of the trades, by name: each a text made inside the view, so that a reader's own
     *  writing of a value decides nothing. What a view's text may hold is what these, and the access points of
     *  {@link #read}, hold. */
    private static Map<String, String> columns() {
        String day = "$t.DAY->toOne()";
        String seen = "$t.SEEN->toOne()";
        String venue = "$t.VENUE->toOne()";
        String qty = "$t.QTY->toOne()";
        String id = "$t.ID->toOne()";
        String px = "$t.PX->toOne()";
        String ok = "$t.OK->toOne()";
        return ordered(
                // the clock, a date's parts, its arithmetic and its text
                "TODAY_TEXT", "today()->toString()",
                "NOW_IS_TODAY", "dateDiff(now()->datePart(), today(), DurationUnit.DAYS)->toString()",
                "Y", day + "->year()->toString()", "MO", day + "->monthNumber()->toString()",
                "D", day + "->dayOfMonth()->toString()", "H", seen + "->hour()->toString()",
                "MI", seen + "->minute()->toString()", "S", seen + "->second()->toString()",
                "W", day + "->weekOfYear()->toString()", "DOW", day + "->dayOfWeekNumber()->toString()",
                "Q", day + "->quarterNumber()->toString()", "DOY", day + "->dayOfYear()->toString()",
                "ON_DAY", seen + "->datePart()->toString()", "MONTH_1", day + "->firstDayOfMonth()->toString()",
                "YEAR_1", day + "->firstDayOfYear()->toString()", "QUARTER_1", day + "->firstDayOfQuarter()->toString()",
                "WEEK_1", day + "->firstDayOfWeek()->toString()", "HOUR_0", seen + "->firstHourOfDay()->toString()",
                "PLUS_DAY", day + "->adjust(1, DurationUnit.DAYS)->toString()",
                "PLUS_HOUR", seen + "->adjust(1, DurationUnit.HOURS)->toString()",
                "PLUS_WEEK", day + "->adjust(1, DurationUnit.WEEKS)->toString()",
                "PLUS_MONTH", day + "->adjust(1, DurationUnit.MONTHS)->toString()",
                "PLUS_YEAR", day + "->adjust(1, DurationUnit.YEARS)->toString()",
                "PLUS_MINUTE", seen + "->adjust(1, DurationUnit.MINUTES)->toString()",
                "PLUS_SECOND", seen + "->adjust(1, DurationUnit.SECONDS)->toString()",
                "DAYS_TO", "dateDiff(" + day + ", %2026-12-31, DurationUnit.DAYS)->toString()",
                "WEEKS_TO", "dateDiff(" + day + ", %2026-12-31, DurationUnit.WEEKS)->toString()",
                "MONTHS_TO", "dateDiff(" + day + ", %2026-12-31, DurationUnit.MONTHS)->toString()",
                "HOURS_TO", "dateDiff(" + seen + ", %2026-12-31T00:00:00, DurationUnit.HOURS)->toString()",
                "YEARS_TO", "dateDiff(" + day + ", %2028-01-01, DurationUnit.YEARS)->toString()",
                "MINUTES_TO", "dateDiff(" + seen + ", %2026-12-31T00:00:00, DurationUnit.MINUTES)->toString()",
                "SECONDS_TO", "dateDiff(" + seen + ", %2026-12-31T00:00:00, DurationUnit.SECONDS)->toString()",
                "SINCE_1970", seen + "->toEpochValue()->toString()",
                "IN_2_DAYS", seen + "->timeBucket(2, DurationUnit.DAYS)->toString()",
                "IN_2_HOURS", seen + "->timeBucket(2, DurationUnit.HOURS)->toString()",
                "IN_30_MINUTES", seen + "->timeBucket(30, DurationUnit.MINUTES)->toString()",
                "MADE", "date(" + id + " + 2000, 1, 2)->toString()",
                "MADE_AT", "date(" + id + " + 2000, 1, 2, 3, 4, 5)->toString()",
                "SEEN_TEXT", seen + "->toString()", "DAY_NAME", day + "->dayOfWeek()->toString()",
                "MONTH_NAME", day + "->month()->toString()", "DAY_TEXT", day + "->toString()",
                "AFTER", "(" + seen + " > %2026-12-20T09:00:00.5)->toString()",
                "FROM_DAY", "(" + day + " >= %2026-12-23)->toString()",
                // a text
                "UPPER_V", venue + "->toUpper()", "LOWER_V", venue + "->toLower()", "LEN_V", venue + "->length()->toString()",
                "SUB_V", venue + "->substring(0, 2)", "TRIMMED_V", venue + "->trim()", "REPLACED_V", venue + "->replace('X', 'Y')",
                "STARTS_X", "(" + venue + "->startsWith('X'))->toString()", "ENDS_N", "(" + venue + "->endsWith('N'))->toString()",
                "HOLDS_LO", "(" + venue + "->contains('LO'))->toString()", "JOINED_V", venue + " + '-' + " + venue,
                "AT_L", venue + "->indexOf('L')->toString()", "BACK_V", venue + "->reverseString()",
                "LEFT_PAD", venue + "->lpad(6, '*')", "RIGHT_PAD", venue + "->rpad(6, '*')",
                "OR_X", venue + "->coalesce('x')", "IS_LON", "(" + venue + " == 'XLON')->toString()",
                "PAST_XM", "(" + venue + " > 'XM')->toString()", "ONE_OF", "(" + venue + "->in(['XLON', 'XPAR']))->toString()",
                "SAME_VENUE", "($t.VENUE == $t.VENUE)->toString()", "NO_VENUE", "$t.VENUE->isEmpty()->toString()", "A_VENUE", "$t.VENUE->isNotEmpty()->toString()",
                "WHICH_V", "if($t.VENUE->isEmpty(), |'none', |" + venue + ")",
                // a number and a truth
                "QTY_TEXT", qty + "->toString()", "ID_TEXT", id + "->toString()", "PX_TEXT", px + "->toString()",
                "OK_TEXT", ok + "->toString()", "ABS_QTY", "(" + qty + "->abs())->toString()",
                "ROUNDED_QTY", "(" + qty + "->round())->toString()", "CEIL_QTY", "(" + qty + "->ceiling())->toString()",
                "FLOOR_QTY", "(" + qty + "->floor())->toString()", "ROOT_QTY", "(" + qty + "->sqrt())->toString()",
                "SQUARED_QTY", "(" + qty + "->pow(2))->toString()", "EXP_QTY", "(" + qty + "->exp())->toString()",
                "LN_QTY", "(" + qty + "->log())->toString()", "LOG10_QTY", "(" + qty + "->log10())->toString()",
                "SIGN_QTY", "(" + qty + "->sign())->toString()", "MOD_2", "(" + id + "->mod(2))->toString()",
                "REM_2", "(" + id + "->rem(2))->toString()", "PLUS_1", "(" + id + " + 1)->toString()",
                "LESS_1", "(" + id + " - 1)->toString()", "TWICE_ID", "(" + id + " * 2)->toString()",
                "HALF_ID", "(" + id + " / 2)->toString()", "THIRD_QTY", "(" + qty + " / 3)->toString()",
                "NEGATED_ID", "(-" + id + ")->toString()", "AS_FLOAT", id + "->toFloat()->toString()",
                "PX_TWICE", "(" + px + " * 2)->toString()", "PX_PLUS", "(" + px + " + 1.5)->toString()",
                "OVER_1", "(" + id + " > 1)->toString()", "FROM_1", "(" + id + " >= 1)->toString()",
                "UNDER_2", "(" + id + " < 2)->toString()", "TO_2", "(" + id + " <= 2)->toString()",
                "IS_2", "(" + id + " == 2)->toString()", "NOT_2", "(" + id + " != 2)->toString()",
                "BIG_QTY", "(" + qty + " > 3.0)->toString()", "BOTH_SO", "((" + id + " > 1) && " + ok + ")->toString()",
                "EITHER_SO", "((" + id + " > 1) || " + ok + ")->toString()", "NOT_OK", "(!" + ok + ")->toString()",
                "SIZE_WORD", "if(" + id + " > 1, |'big', |'small')");
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put(pairs[i], pairs[i + 1]);
        }
        return out;
    }

    /** The access points the stranger reads, each with the columns it reads of it: every trade with every column of
     *  {@link #columns}; groups with a count, a sum, an average, the least and the most; the trades told apart; a sort
     *  with a limit, by a day and by a venue that one trade has none of; a function of one argument; a member of a
     *  document a column holds; every column of a table with one more, none of them named; two tables joined; and each of
     *  {@link #SHAPES}. */
    static Map<String, List<String>> read() {
        Map<String, List<String>> out = new java.util.LinkedHashMap<>();
        out.put("each", new java.util.ArrayList<>(columns().keySet()));
        out.put("grouped", List.of("OK_TEXT", "N_TEXT", "SUM_TEXT", "MEAN_TEXT", "LEAST_TEXT", "MOST_TEXT"));
        out.put("apart", List.of("OK_TEXT"));
        out.put("earliest", List.of("ID_TEXT"));
        out.put("first_venue", List.of("ID_TEXT"));
        out.put("up_to", List.of("ID_TEXT", "PLUS_N"));
        out.put("picked", List.of("SYMBOL", "PX_TEXT"));
        out.put("whole", List.of("ID_TEXT"));
        out.put("joined", List.of("PAIR"));
        SHAPES.forEach((point, shape) -> out.put(point, List.of("ROW_TEXT")));
        return out;
    }

    /** Fills of three desks: a symbol, a day, a quantity, a price and a fee that some have none of, two quantities and two
     *  days that are the same, halves to round either way, numbers below zero, and a desk whose one fill has nothing. */
    static final String FILLS = """
            ID,DESK,SYMBOL,DAY,QTY,PX,FEE,LOT,RATE
            1,A,IBM,2026-12-01,10,1.25,0.5,12,12.345
            2,A,IBM,2026-12-02,10,1.35,1.5,-7,-0.5
            3,A,MSFT,2026-12-02,-4,2.5,,+3,1.005
            4,A,,,,3.5,2.5,,
            5,B,IBM,2026-12-03,7,0.75,3.5,0,7
            6,B,AAPL,2026-12-09,,-1.25,-1.5,5,0.25
            7,B,AAPL,,3,2.25,0.25,,
            8,B,,2026-12-05,0,-0.5,4.5,8,
            9,C,MSFT,,,,,,
            """;

    /** Marks of some of their symbols: two days of one, one with no symbol, one no fill has, one with no day. */
    static final String MARKS = """
            NO,KEY,MARKED,PRICE,SECTOR
            1,IBM,2026-11-30,100.5,Tech
            2,IBM,2026-12-02,101.5,Tech
            3,AAPL,2026-12-01,50.25,
            4,,2026-12-01,1,None
            5,NFLX,2026-12-01,9,Media
            6,IBM,,102.5,Tech
            """;

    static final String FILL = "#I{%1$s::Fills.FILL}#->latest()->select(~[ID, DESK, SYMBOL, DAY, QTY, PX, FEE, LOT, RATE])";
    static final String MARK = "#I{%1$s::Marks.MARK}#->latest()->select(~[NO, KEY, MARKED, PRICE, SECTOR])";

    /** What a person writes every day, each a query and the columns of its rows that the stranger reads, joined into one
     *  text inside the view. */
    record Shape(String query, List<String> columns) {
        String point(String name) {
            return name + ": LH(|" + query + "->extend(~[ROW_TEXT: x|" + String.join(" + ':' + ", columns.stream().map(c ->
                    "if($x." + c + "->isEmpty(), |'none', |$x." + c + "->toOne()->toString())").toList()) + "])->select(~[ROW_TEXT]))";
        }
    }

    private static Shape shape(String query, String... columns) {
        return new Shape(query, List.of(columns));
    }

    private static final Map<String, Shape> SHAPES = shapes();

    /** Sorted rows and windows meet a missing value and two that are the same; where a window numbers its rows or counts
     *  them, the fill's number settles which of two comes first. */
    static Map<String, Shape> shapes() {
        Map<String, Shape> out = new java.util.LinkedHashMap<>();
        // rows with no partner on either side, and a key missing on both: the same to ==, and no match once toOne says it is
        // there
        for (String kind : List.of("LEFT", "RIGHT", "FULL")) {
            out.put("join_" + kind.toLowerCase(Locale.ROOT), shape(FILL + "->join(" + MARK + ", JoinKind." + kind
                    + ", {f, m|$f.SYMBOL == $m.KEY})", "ID", "SYMBOL", "NO", "KEY", "PRICE"));
        }
        out.put("join_numbers", shape(FILL + "->join(" + MARK + ", JoinKind.FULL, {f, m|$f.QTY == $m.PRICE})", "ID", "NO"));
        out.put("join_beside", shape(FILL + "->join(" + MARK + ", JoinKind.FULL, {f, m|($f.SYMBOL == $m.KEY) && ($m.NO == 1)})",
                "ID", "NO"));
        out.put("join_every", shape(FILL + "->join(" + MARK + ", JoinKind.FULL, {f, m|true})", "ID", "NO"));
        out.put("as_of", shape(FILL + "->asOfJoin(" + MARK + ", {f, m|$f.DAY->toOne() > $m.MARKED->toOne()},"
                + " {f, m|$f.SYMBOL->toOne() == $m.KEY->toOne()})", "ID", "NO", "MARKED", "PRICE"));
        out.put("on_or_after", shape(FILL + "->asOfJoin(" + MARK + ", {f, m|$f.DAY->toOne() <= $m.MARKED->toOne()},"
                + " {f, m|$f.SYMBOL->toOne() == $m.KEY->toOne()})", "ID", "NO", "MARKED"));
        // a group's aggregates, over values some of which are missing, and over none
        String moment = "x|rowMapper($x.QTY, $x.FEE) : y|$y->";
        out.put("measured", shape(FILL + "->groupBy(~[DESK], ~[QTY_SUM: x|$x.QTY : y|$y->sum(), QTY_MID: x|$x.QTY : y|$y->median(),"
                + " FEE_MID: x|$x.FEE : y|$y->median(), PX_MID: x|$x.PX : y|$y->median(), P95: x|$x.QTY : y|$y->percentile(0.95),"
                + " P25: x|$x.FEE : y|$y->percentile(0.25), DOWN: x|$x.FEE : y|$y->percentile(0.25, false, true),"
                + " HELD: x|$x.FEE : y|$y->percentile(0.6, true, false), HELD_QTY: x|$x.QTY : y|$y->percentile(0.6, true, false),"
                + " TOP: x|rowMapper($x.SYMBOL, $x.PX) : y|$y->maxBy(), LOW: x|rowMapper($x.SYMBOL, $x.PX) : y|$y->minBy(),"
                + " TOP_FEE: x|rowMapper($x.ID, $x.FEE) : y|$y->maxBy(), LOW_FEE: x|rowMapper($x.ID, $x.FEE) : y|$y->minBy()])"
                + "->extend(~[PX_HIGH: x|$x.PX_MID > 1.925])", "DESK", "QTY_SUM", "QTY_MID", "FEE_MID", "PX_HIGH", "P95", "P25", "DOWN", "HELD", "HELD_QTY", "TOP", "LOW",
                "TOP_FEE", "LOW_FEE"));
        out.put("spread", shape(FILL + "->groupBy(~[DESK], ~[A: x|$x.QTY : y|$y->stdDevSample(), B: x|$x.FEE : y|$y->stdDevPopulation(),"
                + " C: x|$x.PX : y|$y->varianceSample(), D: x|$x.QTY : y|$y->variancePopulation(), E: " + moment + "corr(), F: "
                + moment + "covarSample(), G: " + moment + "covarPopulation()])->extend(~[" + String.join(", ", List.of("A", "B",
                        "C", "D", "E", "F", "G").stream().map(c -> c + "_6: x|if($x." + c + "->isEmpty(), |[], |round($x." + c
                                + "->toOne()->toFloat(), 6))").toList()) + "])", "DESK", "A_6", "B_6", "C_6", "D_6", "E_6", "F_6",
                "G_6"));
        // texts joined in no order lite says: each group's are the same, or none
        out.put("names", shape(FILL + "->groupBy(~[SYMBOL], ~[NAMES: x|$x.SYMBOL : y|$y->joinStrings('/')])", "SYMBOL", "NAMES"));
        out.put("busy", shape(FILL + "->groupBy(~[DESK], ~[TOTAL: x|$x.QTY : y|$y->sum()])->filter(x|$x.TOTAL > 12)", "DESK", "TOTAL"));
        out.put("within", shape(FILL + "->filter(x|$x.QTY->between(0, 8))->extend(~[SMALL: x|$x.PX->between(0, 1)])", "ID", "SMALL"));
        // a window sorted by a day and a quantity that some have none of and some share
        out.put("running", shape(FILL + "->extend(over(~DESK, ascending(~DAY)), ~[SOFAR: {p,w,r|$r.QTY} : y|$y->sum(),"
                + " COUNTED: {p,w,r|$r.QTY} : y|$y->count(), MEAN: {p,w,r|$r.QTY} : y|$y->average(), LEAST: {p,w,r|$r.PX} : y|$y->min(),"
                + " MOST: {p,w,r|$r.PX} : y|$y->max()])", "ID", "SOFAR", "COUNTED", "MEAN", "LEAST", "MOST"));
        out.put("falling", shape(FILL + "->extend(over(~DESK, descending(~QTY)), ~[SOFAR: {p,w,r|$r.FEE} : y|$y->sum()])", "ID", "SOFAR"));
        out.put("last_two", shape(FILL + "->extend(over(~DESK, [ascending(~DAY), ascending(~ID)], rows(-1, 0)),"
                + " ~[MEAN: {p,w,r|$r.FEE} : y|$y->average()])->extend(over(~DESK, [ascending(~DAY), ascending(~ID)],"
                + " rows(unbounded(), 0)), ~[SOFAR: {p,w,r|$r.FEE} : y|$y->sum()])", "ID", "MEAN", "SOFAR"));
        out.put("nearby", shape(FILL + "->extend(over(~DESK, ascending(~QTY), _range(-5, 1)), ~[NEAR: {p,w,r|$r.FEE} : y|$y->sum()])"
                + "->extend(over(~DESK, ascending(~DAY), _range(-2, DurationUnit.DAYS, 0, DurationUnit.DAYS)),"
                + " ~[DAYS_2: {p,w,r|$r.FEE} : y|$y->sum()])", "ID", "NEAR", "DAYS_2"));
        // the same spreads over a desk's fills and over those up to each; its days in weeks, months and years
        Map<String, String> spreads = ordered("A", "{p,w,r|$r.QTY} : y|$y->stdDevSample()", "B", "{p,w,r|$r.FEE} : y|$y->stdDevPopulation()",
                "C", "{p,w,r|$r.PX} : y|$y->varianceSample()", "D", "{p,w,r|$r.QTY} : y|$y->variancePopulation()",
                "E", "{p,w,r|rowMapper($r.QTY, $r.FEE)} : y|$y->corr()", "F", "{p,w,r|rowMapper($r.QTY, $r.FEE)} : y|$y->covarSample()",
                "G", "{p,w,r|rowMapper($r.QTY, $r.FEE)} : y|$y->covarPopulation()");
        ordered("spread_over", "over(~DESK)", "spread_so_far", "over(~DESK, [ascending(~DAY), ascending(~ID)])").forEach((point, over) ->
                out.put(point, shape(FILL + "->extend(" + over + ", ~[" + String.join(", ", spreads.entrySet().stream().map(e ->
                        e.getKey() + ": " + e.getValue()).toList()) + "])->extend(~[" + String.join(", ", spreads.keySet().stream().map(c ->
                        c + "_6: x|if($x." + c + "->isEmpty(), |[], |round($x." + c + "->toOne()->toFloat(), 6))").toList()) + "])",
                        "ID", "A_6", "B_6", "C_6", "D_6", "E_6", "F_6", "G_6")));
        // a desk's middle, its symbols' most frequent length, which no two share, and its percentiles, beside each of its fills
        String lengths = "->extend(~[LONG: x|if($x.SYMBOL->isEmpty(), |[], |$x.SYMBOL->toOne()->length())])";
        out.put("middles", shape(FILL + lengths + "->extend(over(~DESK), ~[MIDDLE: {p,w,r|$r.QTY} : y|$y->median(),"
                + " FEE_MID: {p,w,r|$r.FEE} : y|$y->median(), OFTEN: {p,w,r|$r.LONG} : y|$y->mode(),"
                + " P75: {p,w,r|$r.QTY} : y|$y->percentile(0.75), HELD: {p,w,r|$r.QTY} : y|$y->percentile(0.6, true, false)])",
                "ID", "MIDDLE", "FEE_MID", "OFTEN", "P75", "HELD"));
        out.put("often", shape(FILL + lengths + "->groupBy(~[DESK], ~[OFTEN: x|$x.LONG : y|$y->mode()])", "DESK", "OFTEN"));
        out.put("names_so_far", shape(FILL + "->extend(over(~DESK, ascending(~ID)), ~[NAMES: {p,w,r|$r.SYMBOL} : y|$y->joinStrings('/')])",
                "ID", "NAMES"));
        // days some weeks apart: three weeks, a month and a year before each hold other rows
        ordered("WEEKS", "3", "MONTHS", "1", "YEARS", "1").forEach((unit, back) -> out.put("last_" + unit.toLowerCase(Locale.ROOT),
                shape(FILL + "->filter(x|$x.DAY->isNotEmpty())->extend(~[SPACED: x|$x.DAY->toOne()->adjust($x.ID * 17, DurationUnit.DAYS)])"
                        + "->extend(over(ascending(~SPACED), _range(-" + back + ", DurationUnit." + unit + ", 0, DurationUnit." + unit
                        + ")), ~[SUM: {p,w,r|$r.ID} : y|$y->sum()])", "ID", "SUM")));
        out.put("ranked", shape(FILL + "->extend(over(~DESK, descending(~QTY)), ~[RANKED: {p,w,r|$p->rank($w, $r)},"
                + " DENSE: {p,w,r|$p->denseRank($w, $r)}, PCT: {p,w,r|$p->percentRank($w, $r)},"
                + " DIST: {p,w,r|$p->cumulativeDistribution($w, $r)}])->extend(over(~DESK, [ascending(~QTY), ascending(~ID)]),"
                + " ~[HALF: {p,w,r|$p->ntile($r, 2)}])", "ID", "RANKED", "DENSE", "PCT", "DIST", "HALF"));
        out.put("top", shape(FILL + "->extend(over(~DESK, [descending(~QTY), ascending(~ID)]), ~[N: {p,w,r|$p->rowNumber($r)}])"
                + "->filter(x|$x.N <= 2)", "ID", "N"));
        out.put("neighbours", shape(FILL + "->extend(over(~DESK, [ascending(~DAY), ascending(~ID)]), ~[WAS: {p,w,r|$p->lag($r).PX},"
                + " NEXT: {p,w,r|$p->lead($r, 2).SYMBOL}, OPENED: {p,w,r|$p->first($w, $r).PX}, CLOSED: {p,w,r|$p->last($w, $r).PX},"
                + " SECOND: {p,w,r|$p->nth($w, $r, 2).PX}])", "ID", "WAS", "NEXT", "OPENED", "CLOSED", "SECOND"));
        out.put("share", shape(FILL + "->extend(over(~DESK), ~TOTAL: {p,w,r|$r.QTY} : y|$y->sum())->filter(x|$x.TOTAL->isNotEmpty())"
                + "->extend(~[SHARE: x|$x.QTY->toOne() / $x.TOTAL->toOne()])", "ID", "TOTAL", "SHARE"));
        // a whole number over a decimal, and a short text over a long one; the same row twice
        out.put("both", shape(FILL + "->extend(~[V: x|$x.QTY])->select(~[ID, V])->concatenate(" + FILL
                + "->extend(~[V: x|$x.PX])->select(~[ID, V]))", "ID", "V"));
        out.put("one_after_another", shape(FILL + "->extend(~[NAME: x|$x.SYMBOL])->select(~[NAME])->concatenate(" + MARK
                + "->extend(~[NAME: x|$x.SECTOR])->select(~[NAME]))", "NAME"));
        out.put("pivoted", shape(FILL + "->select(~[DESK, SYMBOL, QTY])->pivot(~SYMBOL, ['IBM', 'AAPL'], ~Q: x|$x.QTY : y|$y->sum())",
                "DESK", "'IBM__|__Q'", "'AAPL__|__Q'"));
        // rows cut in an order, which none of them keeps after
        out.put("page", shape(FILL + "->sort([descending(~QTY), ascending(~ID)])->slice(1, 4)->groupBy(~[ID], ~[N: x|$x.QTY : y|$y->count()])", "ID"));
        out.put("but_first", shape(FILL + "->sort([ascending(~DAY), ascending(~ID)])->drop(6)->groupBy(~[ID], ~[N: x|$x.QTY : y|$y->count()])", "ID"));
        // halves, numbers below zero, and texts read as numbers
        out.put("numbers", shape(FILL + "->filter(x|$x.LOT->isNotEmpty() && $x.PX->isNotEmpty())->extend(~[R1: x|round($x.PX->toOne(), 1),"
                + " R0: x|round($x.PX->toOne()), FLOATED: x|round($x.PX->toOne()->toFloat(), 1), LOT_N: x|parseInteger($x.LOT->toOne()),"
                + " LOT_F: x|parseFloat($x.LOT->toOne()), MADE: x|$x.ID->toDecimal(), M: x|mod($x.QTY->toOne(), 3),"
                + " R: x|rem($x.QTY->toOne(), 3), QUARTER: x|$x.QTY->toOne() / 4])", "ID", "R1", "R0", "FLOATED", "LOT_N", "LOT_F",
                "MADE", "M", "R", "QUARTER"));
        out.put("rates", shape(FILL + "->filter(x|$x.RATE->isNotEmpty())->extend(~[AS_F: x|parseFloat($x.RATE->toOne()),"
                + " AS_D: x|parseDecimal($x.RATE->toOne()), AS_2: x|parseDecimal($x.RATE->toOne(), 12, 2)])", "ID", "AS_F", "AS_D",
                "AS_2"));
        out.put("fees", shape(FILL + "->filter(x|$x.FEE->isNotEmpty())->extend(~[AS_D: x|$x.FEE->toOne()->toDecimal()])", "ID", "AS_D"));
        out.put("maybe", shape(FILL + "->extend(~[WORD: x|if($x.QTY > 5, |$x.SYMBOL, |[]), BIG: x|if($x.QTY > 5, |$x.QTY, |[])])", "ID",
                "WORD", "BIG"));
        // another table's rows: one, none, and a column of it that has no value in one
        String marks = MARK + "->filter(m|$m.KEY == $x.SYMBOL)";
        out.put("marked", shape(FILL + "->filter(x|" + marks + "->size() > 0)", "ID"));
        out.put("marked_too", shape(FILL + "->filter(x|" + MARK + "->exists(m|$m.KEY == $x.SYMBOL))", "ID"));
        out.put("unmarked", shape(FILL + "->filter(x|" + marks + "->isEmpty())", "ID"));
        out.put("in_marks", shape(FILL + "->filter(x|$x.SYMBOL->in(" + MARK + "->select(~[KEY])))", "ID"));
        // a class as known on a day, its batch looked up once, beside another ingest's; and as texts a document, and its members of each kind
        String known = "->from(%1$s::Dated, %1$s::RT)";
        out.put("known", shape("%1$s::Fill.all(%%2100-01-01)->project(~[ID: x|$x.id, QTY: x|$x.qty])" + known, "ID", "QTY"));
        out.put("known_both", shape("%1$s::Fill.all(%%2100-01-01)->project(~[ID: x|$x.id, NO: x|$x.marks.no])" + known, "ID", "NO"));
        out.put("coded", shape("%1$s::Lot.all()->filter(x|$x.term == %1$s::Term.LONG)->project(~[ID: x|$x.id, TERM: x|$x.term->toOne()"
                + "->toString()])" + known, "ID", "TERM"));
        // functions of a text, a number and a day that make no list, over texts of other alphabets, numbers below zero and zero
        out.put("texts", shape(FILL + "->filter(x|$x.SYMBOL->isNotEmpty())->extend(~[T: x|'  ' + $x.SYMBOL->toOne() + '.éß.' + $x.DESK + ' '])"
                + "->extend(~[TRIMMED: x|'<' + $x.T->ltrim() + '>', STARTS: x|$x.T->left(4), ENDS: x|$x.T->right(3), SECOND: x|$x.T->splitPart('.', 1),"
                + " TWICE: x|repeatString($x.T, 2), UP: x|toUpperFirstCharacter('é' + $x.T), LOW: x|toLowerFirstCharacter($x.SYMBOL->toOne()),"
                + " CODE: x|ascii($x.SYMBOL->toOne()), LETTER: x|char($x.ID + 64), CODED: x|encodeBase64($x.T),"
                + " BACK: x|decodeBase64(encodeBase64($x.T))])", "ID", "TRIMMED", "STARTS", "ENDS", "SECOND", "TWICE", "UP", "LOW",
                "CODE", "LETTER", "CODED", "BACK"));
        // a text made of a pattern: a text, whole numbers and numbers below zero, a day and a moment by their patterns and by
        // none, a half that is rounded, a sign that is kept; a truth read from a text; how near two texts are
        out.put("formats", shape(FILL + "->filter(x|$x.QTY->isNotEmpty() && $x.PX->isNotEmpty() && $x.DAY->isNotEmpty())->extend(~["
                + "ITS: x|format('%%s of %%s is 100%%%%; %%d', [$x.DESK, $x.QTY->toOne(), $x.ID]), PRICE: x|format('%%.1f; %%.0f', [$x.PX->toOne(),"
                + " $x.PX->toOne()]), DAY_1: x|format('%%s', [$x.DAY->toOne()]), DAY_2: x|format('%%t{dd/MM/yyyy}', [$x.DAY->toOne()]),"
                + " AT: x|format('%%s', [$x.DAY->toOne()->adjust(5, DurationUnit.HOURS)]), FEE_1: x|format('%%s', [$x.QTY->toOne()->divide(7)]),"
                + " SO: x|parseBoolean(if($x.QTY > 7, |'true', |'false'))])", "ID", "ITS", "PRICE", "DAY_1", "DAY_2", "AT", "FEE_1", "SO"));
        out.put("nearness", shape(FILL + "->filter(x|$x.SYMBOL->isNotEmpty())->extend(~[FAR: x|levenshteinDistance($x.SYMBOL->toOne(), 'IBé'),"
                + " NEAR_9: x|round(jaroWinklerSimilarity($x.SYMBOL->toOne(), 'MAPL'), 9)])", "ID", "FAR", "NEAR_9"));
        // a text by a pattern, in capitals or not, with a letter outside ASCII, and what is matched put back; a value's hashes
        String odd = "->filter(x|$x.SYMBOL->isNotEmpty())->extend(~[T: x|$x.SYMBOL->toOne() + ' é.' + $x.DESK->toOne()])";
        out.put("patterns", shape(FILL + odd + "->filter(x|regexpLike($x.T, '^(IBM|A{2}P).*[.]'))->extend(~[WHOLE: x|$x.T->matches('[A-Z]+ .[.][AB]'),"
                + " PART: x|$x.T->matches('IBM'), SMALL: x|regexpLike($x.T, 'ibm', RegexpParameter.CASE_INSENSITIVE),"
                + " EVERY: x|regexpReplace($x.T, '[AM]', '<é>', true), FIRST: x|regexpReplace($x.T, '([AM])', '<\\\\1\\\\1>', false)])",
                "ID", "WHOLE", "PART", "SMALL", "EVERY", "FIRST"));
        String hash = "meta::pure::functions::hash::HashType.";
        out.put("hashes", shape(FILL + odd + "->filter(x|$x.QTY->isNotEmpty() && $x.PX->isNotEmpty() && $x.DAY->isNotEmpty())->extend(~[M: x|hash($x.T, "
                + hash + "MD5), S1: x|hash($x.T, " + hash + "SHA1), S256: x|hash($x.T, " + hash + "SHA256), H_T: x|hashCode($x.T),"
                + " H_Q: x|hashCode($x.QTY->toOne()), H_P: x|hashCode($x.PX->toOne()), H_D: x|hashCode($x.DAY->toOne()),"
                + " H_AT: x|hashCode($x.DAY->toOne()->adjust(5, DurationUnit.HOURS))])", "ID", "M", "S1", "S256", "H_T", "H_Q", "H_P", "H_D", "H_AT"));
        // a text cut in parts, one of them and how many; the least, greatest, sum and mean of some numbers, and texts joined
        out.put("parts", shape(FILL + odd + "->extend(~[PIECES: x|$x.T->replace(' ', '.')->split('.')->size(), SECOND: x|$x.T->replace(' ', '.')->split('.')->at(1),"
                + " HAS: x|$x.T->split('.')->contains('A'), VOWELS: x|regexpCount($x.T, '[AIé]'), AT: x|regexpIndexOf($x.T, '[Lé]'),"
                + " FOUND: x|regexpExtract($x.T, '([A-Z])(.)', false, 2)->toOne(), JOINED: x|joinStrings([$x.T, 'é', $x.T], '/')])",
                "ID", "PIECES", "SECOND", "HAS", "VOWELS", "AT", "FOUND", "JOINED"));
        out.put("some_numbers", shape(FILL + "->filter(x|$x.QTY->isNotEmpty())->extend(~[LOW: x|[$x.QTY->toOne(), 3, $x.ID]->min(),"
                + " HIGH: x|[$x.QTY->toOne(), 3, $x.ID]->max(), ALL: x|[$x.QTY->toOne(), 3, $x.ID]->sum(),"
                + " MEAN_9: x|round([$x.QTY->toOne(), 3, $x.ID]->average(), 9)])", "ID", "LOW", "HIGH", "ALL", "MEAN_9"));
        List<String> angles = List.of("sin", "cos", "tan", "atan", "sinh", "cosh", "tanh", "cbrt", "toDegrees", "toRadians");
        out.put("angles", shape(FILL + "->filter(x|$x.FEE->isNotEmpty())->extend(~[" + String.join(", ", angles.stream().map(fn -> fn
                + "_9: x|round(" + fn + "($x.FEE->toOne()), 9)").toList()) + ", COT_9: x|round(cot($x.FEE->toOne()), 9), TWO_9: x|round(atan2("
                + "$x.FEE->toOne(), 2), 9), PI_9: x|round(pi() * $x.FEE->toOne(), 9), ASIN_9: x|round(asin($x.FEE->toOne() / 10), 9),"
                + " ACOS_9: x|round(acos($x.FEE->toOne() / 10), 9)])", java.util.stream.Stream.concat(java.util.stream.Stream.of("ID",
                        "COT_9", "TWO_9", "PI_9", "ASIN_9", "ACOS_9"), angles.stream().map(fn -> fn + "_9")).toArray(String[]::new)));
        out.put("bits", shape(FILL + "->filter(x|$x.QTY->isNotEmpty())->extend(~[BOTH: x|bitAnd($x.QTY->toOne(), 6), EITHER: x|bitOr($x.QTY->toOne(), 6),"
                + " ONE: x|bitXor($x.QTY->toOne(), 6), NONE: x|bitNot($x.QTY->toOne()), UP: x|bitShiftLeft($x.QTY->toOne(), 2),"
                + " DOWN: x|bitShiftRight($x.QTY->toOne(), 2), MORE: x|max($x.QTY->toOne(), 5), FEWER: x|min($x.QTY->toOne(), 5)])", "ID",
                "BOTH", "EITHER", "ONE", "NONE", "UP", "DOWN", "MORE", "FEWER"));
        out.put("days", shape(FILL + "->filter(x|$x.DAY->isNotEmpty())->extend(~[FRIDAY: x|$x.DAY->toOne()->previousDayOfWeek(DayOfWeek.Friday),"
                + " LATELY: x|$x.DAY->toOne()->mostRecentDayOfWeek(DayOfWeek.Tuesday), MONTH: x|$x.DAY->toOne()->month(),"
                + " SECONDS: x|$x.DAY->toOne()->toEpochValue(), THEN: x|fromEpochValue($x.ID * 86400),"
                + " THEN_MS: x|fromEpochValue($x.ID * 1500, DurationUnit.MILLISECONDS)])", "ID", "FRIDAY", "LATELY", "MONTH", "SECONDS", "THEN",
                "THEN_MS"));
        // a table a person writes in the query, of texts and whole numbers
        out.put("written", shape(FILL + "->join(#TDS{CODE:String, RANKED:Integer, NAME:String\nIBM,-7,a's\nAAPL,9007199254740993,Ž %% \\ b}#, JoinKind.INNER,"
                + " {f, m|$f.SYMBOL == $m.CODE})", "ID", "NAME", "RANKED"));
        out.put("documents", shape("#I{%1$s::Ticks.TICK}#->latest()->extend(~[NAME: x|$x.DATA->get('name')->to(@String),"
                + " PX: x|$x.DATA->get('px')->to(@String), NONE: x|$x.DATA->get('none')->to(@String), OBJECT: x|$x.DATA->get('o')->to(@String),"
                + " LISTED: x|$x.DATA->get('l')->to(@String), WHOLE: x|$x.DATA->to(@String)])", "SYMBOL", "NAME", "PX", "NONE", "OBJECT",
                "LISTED", "WHOLE"));
        return out;
    }

    static String points() {
        String trades = "#I{%1$s::Trades.TRADE}#->latest()";
        String text = "->extend(~[ID_TEXT: t|$t.ID->toOne()->toString()])->select(~[ID_TEXT])";
        return ("each: LH(|" + trades + "->select(~[ID, VENUE, QTY, DAY, PX, SEEN, OK])->extend(~["
                // a date written in the model begins with the sign a model's own package is put in by
                + String.join(", ", columns().entrySet().stream().map(c -> c.getKey() + ": t|" + c.getValue()).toList())
                        .replace("%", "%%") + "])->select(~[" + String.join(", ", columns().keySet()) + "])),"
                + " grouped: LH(|" + trades + "->groupBy(~[OK], ~[COUNTED: t|$t.ID : y|$y->count(), SUMMED: t|$t.QTY : y|$y->sum(),"
                + " AVERAGED: t|$t.QTY : y|$y->average(), LOWEST: t|$t.QTY : y|$y->min(), HIGHEST: t|$t.QTY : y|$y->max()])"
                + "->extend(~[OK_TEXT: g|$g.OK->toOne()->toString(), N_TEXT: g|$g.COUNTED->toOne()->toString(),"
                + " SUM_TEXT: g|$g.SUMMED->toOne()->toString(), MEAN_TEXT: g|$g.AVERAGED->toOne()->toString(),"
                + " LEAST_TEXT: g|$g.LOWEST->toOne()->toString(), MOST_TEXT: g|$g.HIGHEST->toOne()->toString()])"
                + "->select(~[OK_TEXT, N_TEXT, SUM_TEXT, MEAN_TEXT, LEAST_TEXT, MOST_TEXT])),"
                + " apart: LH(|" + trades + "->select(~[OK])->distinct()->extend(~[OK_TEXT: t|$t.OK->toOne()->toString()])"
                + "->select(~[OK_TEXT])),"
                + " earliest: LH(|" + trades + "->sort(ascending(~DAY))->limit(1)" + text + "),"
                + " first_venue: LH(|" + trades + "->sort(ascending(~VENUE))->limit(1)" + text + "),"
                + " up_to: LH(n: Integer[1]|" + trades + "->filter(t|$t.ID <= $n)->extend(~[ID_TEXT: t|$t.ID->toOne()->toString(),"
                + " PLUS_N: t|($t.ID->toOne() + $n)->toString()])->select(~[ID_TEXT, PLUS_N])),"
                + " picked: LH(|#I{%1$s::Ticks.TICK}#->latest()->extend(~[PX_TEXT: t|$t.DATA->get('px')->to(@Float)->toOne()"
                + "->toString()])->select(~[SYMBOL, PX_TEXT])),"
                + " whole: LH(|" + trades + "->extend(~[ID_TEXT: t|$t.ID->toOne()->toString()])),"
                + " joined: LH(|" + trades + "->select(~[ID, VENUE])->join(" + trades + "->select(~[ID, QTY])->rename(~ID, ~ID2),"
                + " JoinKind.INNER, {a, b|$a.ID == $b.ID2})->extend(~[PAIR: t|$t.VENUE->toOne() + ':' + $t.QTY->toOne()"
                + "->toString()])->select(~[PAIR])), " + String.join(", ", SHAPES.entrySet().stream().map(s ->
                        s.getValue().point(s.getKey())).toList()));
    }

    /** The rows that {@link #points} reads. */
    void loadPoints(Project p, String ticks) throws IOException {
        p.load(TRADES);
        p.load("Ticks", "TICK", ticks);
        p.load("Fills", "FILL", FILLS);
        p.load("Marks", "MARK", MARKS);
    }

    /** A function given a value of the row beside it answers for that row, whatever its own text calls its tables. */
    @Test
    void aFunctionIsGivenAValueOfTheRowBesideIt() throws Exception {
        Db database = database();
        String alike = "###Pure\nfunction " + database.own() + "::alike(symbol: String[1]): Integer[1] { #P{" + database.own()
                + "::Desk.of($symbol)}#->size() }\n";
        Project p = new Project(database, "rows: LH(|" + FILL + "->filter(x|$x.SYMBOL->isNotEmpty())->select(~[ID, SYMBOL])),"
                + " of: LH(symbol: String[1]|" + FILL + "->filter(x|$x.SYMBOL == $symbol)->select(~[ID]))", null, model -> model + alike);
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        String rows = "|#P{" + p.point("rows") + "}#";
        List<String> symbols = p.query(rows + "->select(~[SYMBOL])");
        assertEquals(inOrder(symbols.stream().map(s -> s + "," + java.util.Collections.frequency(symbols, s)).toList()), inOrder(
                p.query(rows + "->extend(~[N: x|" + database.own() + "::alike($x.SYMBOL->toOne())])->select(~[SYMBOL, N])")));
        assertTrue(java.util.Collections.frequency(symbols, symbols.getFirst()) < symbols.size(), symbols.toString());
    }

    /** A function given a column that a group or a window made answers for each row, as one given a column of the row does. */
    @Test
    void aFunctionIsGivenAColumnThatAGroupOrAWindowMade() throws Exception {
        Db database = database();
        String past = "###Pure\nfunction " + database.own() + "::past(n: Integer[1]): Integer[1] { #P{" + database.own()
                + "::Desk.after($n)}#->size() }\n";
        Project p = new Project(database, "rows: LH(|" + FILL + "->filter(x|$x.SYMBOL->isNotEmpty())->select(~[ID, SYMBOL])),"
                + " after: LH(n: Integer[1]|" + FILL + "->filter(x|$x.SYMBOL->isNotEmpty() && ($x.ID > $n))->select(~[ID]))", null,
                model -> model + past);
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        String rows = "|#P{" + p.point("rows") + "}#";
        List<String> said = p.query(rows + "->select(~[SYMBOL, ID])");
        java.util.function.Function<String, String> symbol = row -> row.substring(0, row.indexOf(','));
        java.util.function.ToIntFunction<String> id = row -> Integer.parseInt(row.substring(row.indexOf(',') + 1));
        // the rows whose id is past the largest of this row's symbol
        java.util.function.ToLongFunction<String> pastItsLast = row -> {
            int last = said.stream().filter(r -> symbol.apply(r).equals(symbol.apply(row))).mapToInt(id).max().orElseThrow();
            return said.stream().mapToInt(id).filter(i -> i > last).count();
        };
        String given = "->extend(~[N: x|" + database.own() + "::past($x.LAST->toOne())])";
        List<String> grouped = inOrder(said.stream().map(r -> symbol.apply(r) + "," + pastItsLast.applyAsLong(r)).distinct().toList());
        assertTrue(grouped.stream().map(r -> r.substring(r.indexOf(',') + 1)).distinct().count() > 1, grouped.toString());
        assertEquals(grouped, inOrder(p.query(rows + "->groupBy(~[SYMBOL], ~[LAST: x|$x.ID:y|$y->max()])" + given
                + "->select(~[SYMBOL, N])")));
        assertEquals(inOrder(said.stream().map(r -> id.applyAsInt(r) + "," + pastItsLast.applyAsLong(r)).toList()), inOrder(p.query(
                rows + "->extend(over(~SYMBOL), ~[LAST: {p,w,r|$r.ID}:y|$y->max()])" + given + "->select(~[ID, N])")));
    }

    /** A class's own filter and columns read a product as a query's do: its rows, and a function given a value of the class's
     *  row. */
    @Test
    void aProductIsReadBesideEachRowOfAClass() throws Exception {
        Db database = database();
        String own = database.own() + "::";
        String of = "function " + own;
        // no choice of columns: a class's own filter takes none yet, where a product's function is inlined
        String fills = "#I{%1$s::Fills.FILL}#->latest()";
        Project p = new Project(database, "rows: LH(|" + fills + "->filter(x|$x.SYMBOL->isNotEmpty())), of: LH(symbol:"
                + " String[1]|" + fills + "->filter(x|$x.SYMBOL == $symbol))", null, model -> model
                + "###Pure\nClass " + own + "Owned { id: Integer[1]; symbol: String[1]; }\n" + of + "owned():"
                + " meta::pure::metamodel::relation::Relation<Any>[1] { #P{" + own + "Desk.rows}# }\n" + of
                + "alike(symbol: String[1]): Integer[1] { #P{" + own + "Desk.of($symbol)}#->size() }\n###Mapping\nMapping " + own
                + "Owns ( *" + own + "Owned: Relation { ~func " + own + "owned():Relation<Any>[1] id: ID, symbol: SYMBOL } )\n");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        List<String> symbols = p.query("|#P{" + p.point("rows") + "}#->select(~[SYMBOL])");
        List<String> counted = inOrder(symbols.stream().map(s -> s + "," + java.util.Collections.frequency(symbols, s)).toList());
        List<String> several = counted.stream().filter(row -> !row.endsWith(",2")).toList();
        assertTrue(!several.isEmpty() && several.size() < counted.size(), counted.toString());
        String rows = "#P{" + p.point("rows") + "}#->filter(x|$x.SYMBOL == $h.symbol)->size()";
        for (String each : List.of(rows, own + "alike($h.symbol)")) {
            String shown = "->project(~[SYMBOL: h|$h.symbol, N: h|" + each + "])->withMapping(" + own + "Owns)";
            assertEquals(counted, inOrder(p.query("|" + own + "Owned.all()" + shown)), each);
            assertEquals(several, inOrder(p.query("|" + own + "Owned.all()->filter(h|" + each + " > 2)" + shown)), each);
        }
    }

    /** A product is read alike on the deployment that deploys it and on another of the same database, which names it nowhere. */
    @Test
    void anotherDeploymentReadsAProductAsItIsDeployed() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        p.deploy();
        for (Map.Entry<String, List<String>> asked : ofTheProduct(p.database.own()).entrySet()) {
            assertEquals(asked.getValue(), p.query(asked.getKey()), asked.getKey());
            assertEquals(asked.getValue(), p.query(p.database.own() + "::Tables", asked.getKey()), asked.getKey());
        }
    }

    /** Every access point of {@link #read}, deployed, answers a session of any settings ({@link #strangers}) as lite's own
     *  read of it does. */
    @Test
    void whatIsDeployedIsReadAsLiteAnswersIt() throws Exception {
        Project p = new Project(database(), points());
        loadPoints(p, "TS,SYMBOL,DATA\n2026-12-22 09:30:00,AB,\"{\"\"name\"\":\"\"a name\"\",\"\"o\"\":{\"\"b\"\":1,\"\"a\"\":[1.50,null]},\"\"l\"\":[\"\"x y\"\",{\"\"c\"\":true}],\"\"px\"\":1.5}\"\n2026-12-22 09:31:00,CD,"
                + "\"{\"\"name\"\":\"\"a name\"\",\"\"o\"\":{\"\"b\"\":1,\"\"a\"\":[1.50,null]},\"\"l\"\":[\"\"x y\"\",{\"\"c\"\":true}],\"\"px\"\":0.8333333333333334}\"\n");
        p.deploy();
        List<String> shapes = new java.util.ArrayList<>();
        List<String> theirs = new java.util.ArrayList<>();
        for (Map.Entry<String, List<String>> point : read().entrySet()) {
            boolean function = point.getKey().equals("up_to");
            String its = "|#P{" + p.point(point.getKey()) + (function ? "(2)" : "") + "}#";
            List<String> lites = inOrder(p.query(its + "->select(~[" + String.join(", ", point.getValue()) + "])"));
            assertTrue(!lites.isEmpty(), point.getKey());
            if (SHAPES.containsKey(point.getKey())) {
                // a text with a quote or a comma in it is quoted in lite's answer, a file of rows
                lites.forEach(row -> shapes.add(point.getKey() + "," + (row.startsWith("\"") ? row.substring(1, row.length() - 1)
                        .replace("\"\"", "\"") : row)));
                theirs.add("SELECT '" + point.getKey() + "' AS SHAPE, ROW_TEXT FROM " + p.deployed(point.getKey()));
                continue;
            }
            String from = function ? called(p.deployed(point.getKey()), "2") : p.deployed(point.getKey());
            for (String zone : ZONES) {
                assertEquals(lites, inOrder(readAsAStranger(p, zone, point.getValue().stream().map(n -> "COALESCE(CAST(" + n
                        + " AS VARCHAR), '')").toList(), from)), point.getKey() + " in " + zone);
            }
        }
        for (String zone : ZONES) {
            assertEquals(inOrder(shapes), inOrder(readAsAStranger(p, zone, List.of("SHAPE", "ROW_TEXT"), "(" + String.join(
                    " UNION ALL ", theirs) + ") AS every_shape")), zone);
        }
        // lite's own answer, of the first trade: a Thursday in the last week of 2026, seen at ten
        String first = p.query("|#P{" + p.point("each") + "}#->filter(t|$t.ID_TEXT == '1')").getFirst();
        for (String expected : List.of(",2026,12,24,10,0,0,52,4,4,358,2026-12-24,2026-12-01,2026-01-01,2026-10-01,2026-12-21,",
                ",2026-12-25,", ",7,1,0,", ",2001-01-02,", ",Thursday,December,2026-12-24,true,true,XLON,xlon,4,XL,")) {
            assertTrue(first.contains(expected), expected + " in " + first);
        }
    }

    /** A query a view holds is any that lite runs: lists, aggregates and windows of every kind, texts read as dates and
     *  numbers written by a pattern among them. Read on a session set as lite sets its own, each answers what lite does. */
    @Test
    void whatLiteRunsAViewHolds() throws Exception {
        String full = FILL + "->filter(x|$x.SYMBOL->isNotEmpty() && $x.QTY->isNotEmpty() && $x.PX->isNotEmpty() && $x.DAY->isNotEmpty())";
        Map<String, Shape> made = new java.util.LinkedHashMap<>();
        made.put("lists", shape(full + "->extend(~[MIDDLE: x|[$x.QTY->toOne(), 3, 1]->median(), LEAST: x|[$x.QTY->toOne(), 3, 1]->sort()->at(0)])",
                "ID", "MIDDLE", "LEAST"));
        made.put("among", shape(FILL + "->filter(x|$x.SYMBOL->in(" + MARK + ".KEY))", "ID", "SYMBOL"));
        made.put("any_of_one", shape(full + "->filter(x|$x.ID == 1)->groupBy(~[DESK], ~[ONE: x|$x.ID : y|$y->first()])", "DESK", "ONE"));
        made.put("every", shape(full + "->extend(over(~DESK), ~MANY: {p,w,r|$r.QTY > 0} : y|$y->and())", "ID", "MANY"));
        made.put("months", shape(full + "->extend(over(~DESK, ascending(~DAY), _range(-1, DurationUnit.MONTHS, 1, DurationUnit.DAYS)),"
                + " ~NEAR: {p,w,r|$r.ID} : y|$y->sum())", "ID", "NEAR"));
        made.put("weeks", shape(full + "->extend(~[WEEKS: x|$x.DAY->toOne()->timeBucket(2, DurationUnit.WEEKS)])", "ID", "WEEKS"));
        made.put("written_out", shape(full + "->extend(~[PRICE: x|format('%%.2f', [$x.PX->toOne()->toFloat()]), HASHED: x|hashCode($x.PX->toOne()"
                + "->toFloat())])", "ID", "PRICE", "HASHED"));
        made.put("read_as_dates", shape(full + "->extend(~[A: x|parseDate($x.DAY->toOne()->toString()), B: x|parseDate($x.DAY->toOne()->toString()"
                + " + 'T10:11:12')])", "ID", "A", "B"));
        made.put("elsewhere", shape("#I{%1$s::Trades.TRADE}#->latest()->filter(x|$x.SEEN->isNotEmpty())->extend(~[THERE: x|$x.SEEN->toOne()"
                + "->convertTimeZone('EST', 'yyyy-MM-dd')])", "ID", "THERE"));
        Project p = new Project(database(), String.join(", ", made.entrySet().stream().map(e -> e.getValue().point(e.getKey())).toList()));
        p.load(TRADES);
        p.load("Fills", "FILL", FILLS);
        p.load("Marks", "MARK", MARKS);
        p.deploy();
        for (String point : made.keySet()) {
            List<String> lites = inOrder(p.query("|#P{" + p.point(point) + "}#"));
            assertTrue(!lites.isEmpty(), point);
            assertEquals(lites, inOrder(p.readAsLite("ROW_TEXT", p.deployed(point))), point);
        }
    }

    /** A list written in a function and filtered by its argument holds what the filter keeps and nothing in the place of the
     *  rest: the query written out, lite's own read of the function and the deployed function answer the same. */
    @Test
    void aWrittenListFilteredByAnArgumentHoldsOnlyWhatIsKept() throws Exception {
        Map<String, String> ends = ordered("how_many", "size()", "the_first", "first()", "the_last", "last()", "none", "isEmpty()",
                "less_one", "tail()->size()", "in_texts", "map(z|$z->toString())->joinStrings('<', '/', '>')");
        Map<String, String> queries = new java.util.LinkedHashMap<>();
        ends.forEach((point, end) -> queries.put(point, FILL + "->filter(x|$x.ID->in([1, 3, 9]))->extend(~[A: x|[1, 5, $x.ID]->filter(z|"
                + "$z > $n)->" + end + "])->select(~[ID, A])"));
        Project p = new Project(database(), String.join(", ", queries.entrySet().stream().map(e -> e.getKey() + ": LH(n: Integer[1]|"
                + e.getValue() + ")").toList()));
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        for (String given : List.of("2", "5")) {
            for (String point : queries.keySet()) {
                List<String> lites = inOrder(p.query("|" + queries.get(point).replace("$n", given).formatted(p.database.own())));
                assertEquals(lites, inOrder(p.query("|#P{" + p.point(point) + "(" + given + ")}#")), point + " of " + given);
                assertEquals(lites, inOrder(p.read(UTC, "ID, A", called(p.deployed(point), given))), point + " deployed, of " + given);
            }
        }
        assertEquals(List.of("1,1", "3,2", "9,2"), inOrder(p.query("|#P{" + p.point("how_many") + "(2)}#")));
        assertEquals(List.of("1,", "3,", "9,9"), inOrder(p.query("|#P{" + p.point("the_first") + "(5)}#")));
    }

    /** So does one in a window's column, in a group's, and where a value is looked for in it. */
    @Test
    void aWrittenListFilteredByAnArgumentHoldsOnlyWhatIsKeptWhereverItIs() throws Exception {
        String some = FILL + "->filter(x|$x.ID->in([1, 3, 9]))";
        String window = some + "->extend(~ONE: x|1)->extend(over(~ONE, ascending(~ID)), ~[A: {p,w,r|[1, 5, $r.ID]->filter(z|$z >"
                + " $n)->END}])->select(~[ID, A])";
        String group = some + "->groupBy(~[ID], ~[A: x|$x.ID : y|[1, 5, $y->sum()]->filter(z|$z > $n)->END])";
        Map<String, String> queries = ordered("window_size", window.replace("END", "size()"),
                "group_size", group.replace("END", "size()"), "group_first", group.replace("END", "first()"),
                "is_in", some + "->extend(~[A: x|$x.ID->in([1, 5, $x.ID]->filter(z|$z > $n))])->select(~[ID, A])",
                "is_not_in", some + "->extend(~[A: x|!$x.ID->in([1, 5, 7]->filter(z|$z > $n))])->select(~[ID, A])",
                "is_five", some + "->extend(~[A: x|[1, 5, $x.ID]->filter(z|$z > $n) == [5]])->select(~[ID, A])");
        Project p = new Project(database(), String.join(", ", queries.entrySet().stream().map(e -> e.getKey() + ": LH(n: Integer[1]|"
                + e.getValue() + ")").toList()));
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        List<String> sizes = List.of("1,1", "3,2", "9,2");
        List<String> firsts = List.of("1,5", "3,5", "9,5");
        Map<String, List<String>> kept = Map.of("window_size", sizes, "group_size", sizes, "group_first",
                firsts, "is_in", List.of("1,false", "3,true", "9,true"), "is_not_in", List.of("1,true", "3,true", "9,true"),
                "is_five", List.of("1,true", "3,false", "9,false"));
        for (String point : queries.keySet()) {
            assertEquals(kept.get(point), inOrder(p.query("|" + queries.get(point).replace("$n", "2").formatted(p.database.own()))),
                    point);
            assertEquals(kept.get(point), inOrder(p.query("|#P{" + p.point(point) + "(2)}#")), point + " as a product");
            assertEquals(kept.get(point), inOrder(p.read(UTC, "ID, A", called(p.deployed(point), "2"))), point + " deployed");
        }
    }

    /** A text's places are filled by a filtered list's values where it has one for each: where the filter keeps fewer, the
     *  text is none, and never one of what it left out. A list of more values than places is refused, for which value then
     *  takes which place is not known until it runs. */
    @Test
    void aTextOfAFilteredListHasEachValueInItsPlace() throws Exception {
        String some = FILL + "->filter(x|$x.ID->in([1, 3, 9]))";
        Map<String, String> roads = ordered("row", some + "->extend(~[A: x|TEXT])->select(~[ID, A])",
                "window", some + "->extend(~ONE: x|1)->extend(over(~ONE, ascending(~ID)), ~[A: {p,w,r|TEXT}])->select(~[ID, A])",
                "group", some + "->groupBy(~[ID], ~[A: x|$x.ID : y|TEXT])");
        Map<String, String> value = Map.of("row", "$x.ID", "window", "$r.ID", "group", "$y->sum()");
        Map<String, String> texts = ordered("text", "format('%%s', [if(VALUE > $n, |'a', |[])])", "number",
                "format('%%d', [if(VALUE > $n, |7, |[])])", "two", "format('%%s-%%s', [5, VALUE]->filter(z|$z > $n))");
        Map<String, List<String>> kept = Map.of("text", List.of("1,", "3,a", "9,a"), "number", List.of("1,", "3,7", "9,7"), "two",
                List.of("1,", "3,5-3", "9,5-9"));
        Map<String, String> queries = new java.util.LinkedHashMap<>();
        roads.forEach((road, query) -> texts.forEach((text, call) -> queries.put(road + "_" + text, query.replace("TEXT",
                call.replace("VALUE", value.get(road))))));
        Project p = new Project(database(), queries.entrySet().stream().map(e -> e.getKey() + ": LH(n: Integer[1]|" + e.getValue()
                + ")").collect(java.util.stream.Collectors.joining(", ")));
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        for (String point : queries.keySet()) {
            List<String> right = kept.get(point.substring(point.indexOf('_') + 1));
            if (!point.endsWith("_two")) {
                assertEquals(right, inOrder(p.query("|" + queries.get(point).replace("$n", "2").formatted(p.database.own()))),
                        point + " asked");
            }
            assertEquals(right, inOrder(p.query("|#P{" + p.point(point) + "(2)}#")), point + " as a product");
            assertEquals(right, inOrder(p.read(UTC, "ID, A", called(p.deployed(point), "2"))), point + " deployed");
        }
        for (String road : roads.keySet()) {
            Project more = new Project(p.database, "more: LH(n: Integer[1]|" + roads.get(road).replace("TEXT",
                    "format('%%s-%%s', [1, 5, " + value.get(road) + "]->filter(z|$z > $n))") + ")");
            String said = String.valueOf(assertThrows(com.legend.error.NotImplementedException.class, more::deploy).getMessage());
            assertTrue(said.contains("format of a filtered list of more values than it has places for"), road + ": " + said);
        }
    }

    /** So does one of pairs of different types, each rebuilt as the type they share. */
    @Test
    void aWrittenListOfPairsFilteredByAnArgumentHoldsOnlyWhatIsKept() throws Exception {
        Map<String, String> ends = ordered("how_many", "[pair(1, 'a'), pair(3, $x.ID)]->filter(z|$z.first > $n)->size()",
                "the_first", "[pair(1, 'a'), pair(3, $x.ID)]->filter(z|$z.first > $n)->map(z|$z.first)->first()",
                "of_numbers", "[pair(1, 1.5), pair($x.ID, 2)]->filter(z|$z.first > $n)->size()",
                "none", "[pair(1, 'a'), pair('q', $x.ID)]->filter(z|$x.ID > $n)->isEmpty()");
        if (!keepsPairsOfTwoKindsOfNumber()) {
            ends.remove("of_numbers");
        }
        Map<String, String> queries = new java.util.LinkedHashMap<>();
        ends.forEach((point, end) -> queries.put(point, FILL + "->filter(x|$x.ID->in([1, 3, 9]))->extend(~[A: x|" + end
                + "])->select(~[ID, A])"));
        Project p = new Project(database(), String.join(", ", queries.entrySet().stream().map(e -> e.getKey() + ": LH(n: Integer[1]|"
                + e.getValue() + ")").toList()));
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        Map<String, List<String>> kept = Map.of("how_many", List.of("1,1", "3,1", "9,1"), "the_first", List.of("1,3", "3,3", "9,3"),
                "of_numbers", List.of("1,0", "3,1", "9,1"), "none", List.of("1,true", "3,false", "9,false"));
        for (String point : queries.keySet()) {
            assertEquals(kept.get(point), inOrder(p.query("|" + queries.get(point).replace("$n", "2").formatted(p.database.own()))),
                    point);
            assertEquals(kept.get(point), inOrder(p.query("|#P{" + p.point(point) + "(2)}#")), point + " as a product");
            assertEquals(kept.get(point), inOrder(p.read(UTC, "ID, A", called(p.deployed(point), "2"))), point + " deployed");
        }
    }

    /** Whether a list may hold pairs of two kinds of number: where it has one type for all of them, it is refused by name. */
    boolean keepsPairsOfTwoKindsOfNumber() {
        return true;
    }

    /** Each form of {@code forms}. */
    static Set<Object> all(com.legend.sql.dialect.StatementForms forms) {
        Set<Object> out = new java.util.LinkedHashSet<>(forms.functions());
        out.addAll(forms.aggregates());
        out.addAll(forms.kinds());
        out.addAll(forms.casts());
        out.addAll(forms.units());
        out.addAll(forms.shapes());
        return out;
    }

    static List<String> inOrder(List<String> rows) {
        List<String> out = new java.util.ArrayList<>(rows);
        java.util.Collections.sort(out);
        return out;
    }

    static <T> Set<T> difference(Set<T> of, Set<T> less) {
        Set<T> out = new java.util.LinkedHashSet<>(of);
        out.removeAll(less);
        return out;
    }

    /** The access points that ask who is querying: every row with its reader, and the rows whose venue is the reader's
     *  name, each as a view and as a function. */
    static final String ASKING = """
            who: LH(|#I{%1$s::Trades.TRADE}#->latest()->select(~[ID])->extend(~[WHO: t|currentUserId()])),
            who_up_to: LH(n: Integer[1]|#I{%1$s::Trades.TRADE}#->latest()->filter(t|$t.ID <= $n)->select(~[ID])
              ->extend(~[WHO: t|currentUserId()])),
            mine: LH(|#I{%1$s::Trades.TRADE}#->latest()->filter(t|$t.VENUE == currentUserId())->select(~[ID, VENUE])),
            mine_up_to: LH(n: Integer[1]|#I{%1$s::Trades.TRADE}#->latest()
              ->filter(t|($t.VENUE == currentUserId()) && ($t.ID <= $n))->select(~[ID, VENUE]))
            """;

    /** The user a query is run by is its session's: on one connection, lite's own read of an access point, its view and
     *  its function all answer that connection's user. */
    @Test
    void aReadAViewAndAFunctionAnswerTheUserWhoIsQuerying() throws Exception {
        Project p = new Project(database(), ASKING);
        p.load(TRADES);
        p.deploy();
        com.legend.plan.QueryPlan lites = Compiler.query(p.ctx, "|#P{" + p.point("who") + "}#").plan(p.deployment());
        try (Sessions.Session one = session(p)) {
            Fixture asked = Fixture.on(one, type());
            List<List<String>> read = asked.texts(lites.sql());
            assertEquals(3, read.size());
            String user = read.getFirst().get(1);
            assertTrue(!user.isBlank() && read.stream().allMatch(r -> r.get(1).equals(user)), read.toString());
            assertEquals(List.of(List.of(user)), asked.texts("SELECT DISTINCT CAST(WHO AS VARCHAR) FROM " + p.deployed("who")));
            assertEquals(List.of(List.of(user)), asked.texts("SELECT DISTINCT CAST(WHO AS VARCHAR) FROM " + called(
                    p.deployed("who_up_to"), "3")));
        }
    }

    /** A view of an access point's name that lite did not deploy is somebody else's: refused by name, and as it was. */
    @Test
    void somebodyElsesViewIsRefused_andIsAsItWas() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        p.change("CREATE SCHEMA " + p.database.own() + "__desk", "CREATE VIEW " + p.deployed("plain") + " AS SELECT 7 AS x");
        String said = String.valueOf(assertThrows(DataError.class, p::deploy).getMessage()).toLowerCase(Locale.ROOT);
        assertEquals(("the access point " + p.point("plain") + " is deployed as " + p.deployed("plain") + ", and something of that"
                + " name is there that legend-lite did not deploy for it: it is left as it was")
                .toLowerCase(Locale.ROOT), said);
        assertEquals(List.of("7"), p.read(UTC, "x", p.deployed("plain")));
        assertThrows(DataError.class, () -> p.read(UTC, "ID", p.deployed("trades")));
        // and so is a function: one of lite's own name, with no word of lite's on it
        Project again = new Project(p.database, SECOND);
        p.change("DROP VIEW " + p.deployed("plain"));
        p.deploy();
        p.change(unmarked(p.deployed("at")));
        assertTrue(String.valueOf(assertThrows(DataError.class, again::deploy).getMessage()).toLowerCase(Locale.ROOT)
                .startsWith("the access point " + p.point("at").toLowerCase(Locale.ROOT) + " is deployed as "));
        assertEquals(List.of("1,XLON"), p.read(UTC, "ID, VENUE", p.deployed("plain") + " WHERE ID = 1"));
    }

    /** The statement that takes lite's comment off the function {@code name}, of a text and a date. */
    abstract String unmarked(String name);

    /** A deploy the database refuses part of the way leaves nothing where the database undoes it, and what was made
     *  before it where each statement stands by itself: running it again finishes it. */
    @Test
    void aDeployThatBreaksLeavesNothing_orWhatWasMadeBeforeIt() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        p.change("CREATE SCHEMA " + p.database.own() + "__desk", "CREATE TABLE " + p.deployed("old") + " (x INTEGER)");
        assertThrows(DataError.class, p::deploy);
        if (whole()) {
            assertThrows(DataError.class, () -> p.read(UTC, "ID", p.deployed("trades")));
        } else {
            assertEquals(List.of("1", "2", "3"), p.read(UTC, "ID", p.deployed("trades")));
            assertThrows(DataError.class, () -> p.read(UTC, "ID, VENUE", p.deployed("plain")));
        }
        p.change("DROP TABLE " + p.deployed("old"));
        assertEquals(p.lines(FIRST_SAID), p.deploy());
        assertNotEquals(List.of(), p.read(UTC, "ID, VENUE", p.deployed("plain")));
    }
}
