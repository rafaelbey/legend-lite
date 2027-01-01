// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.exec.HistoryLoads.Declared;
import com.legend.result.Output;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import static com.legend.exec.HistoryLoads.HEADED;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** CLASSES ASKED AS KNOWN ON A DATE over what an ingest landed (docs/designs/2026-12-26-bitemporal-milestoning.md, "A
 *  class"): each question answered as by the same class over an ordinary table that keeps the same rows by times. */
abstract class HistoryDates {

    private final HistoryLoads on;

    HistoryDates(HistoryLoads on) {
        this.on = on;
    }

    private static final String CLASSES = """
            ###Pure
            Class <<temporal.processingtemporal>> t::Position { id: String[1]; qty: Integer[0..1]; }
            Class <<temporal.processingtemporal>> t::Desk { name: String[1]; head: String[0..1]; }
            Class <<temporal.processingtemporal>> t::Note { id: String[1]; text: String[0..1]; }
            Class <<temporal.processingtemporal>> t::Held { id: String[1]; qty: Integer[0..1]; }
            Class <<temporal.processingtemporal>> t::Offered { id: String[1]; qty: Integer[0..1]; }
            Class <<temporal.processingtemporal>> t::Paired { id: String[1]; qty: Integer[0..1]; head: String[0..1]; }
            Class <<temporal.processingtemporal>> t::PairOffered { id: String[1]; head: String[0..1]; }
            Class t::Trade { id: String[1]; booked: DateTime[1]; }
            Association t::PositionDesk { desk: t::Desk[0..1]; positions: t::Position[*]; }
            Association t::TradePosition { position: t::Position[0..1]; trades: t::Trade[*]; }
            """;

    /** The two mappings, one over the datasets and one over tables of the same rows, {@code %s} the schema's prefix. */
    private static String over(String own) {
        String at = own == null ? "" : own + ".";
        String known = "KNOWN_FROM TIMESTAMP, KNOWN_UNTIL TIMESTAMP)\n";
        String dated = "milestoning( processing(PROCESSING_IN = KNOWN_FROM, PROCESSING_OUT = KNOWN_UNTIL,"
                + " INFINITY_DATE = %9999-12-31T00:00:00) ) ";
        String tables = "Table PLAIN_POSITION(" + dated + "ID VARCHAR(8), DESK VARCHAR(8), QTY INT, " + known
                + "Table PLAIN_DESK(" + dated + "NAME VARCHAR(8), HEAD VARCHAR(8), " + known
                + "Table PLAIN_NOTE(" + dated + "ID VARCHAR(8), TEXT VARCHAR(8), " + known
                + "Table PLAIN_TRADE(ID VARCHAR(8), POS VARCHAR(8), BOOKED TIMESTAMP)\n";
        String map = """
                  t::Position: Relational { ~mainTable [S]POSITION id: [S]POSITION.ID, qty: [S]POSITION.QTY }
                  t::Desk: Relational { ~mainTable [S]DESK name: [S]DESK.NAME, head: [S]DESK.HEAD }
                  t::Note: Relational { ~mainTable [S]NOTE id: [S]NOTE.ID, text: [S]NOTE.TEXT }
                  t::Trade: Relational { ~mainTable [S]TRADE id: [S]TRADE.ID, booked: [S]TRADE.BOOKED }
                  *t::Held: Relation { ~func t::NOW():Relation<Any>[1] id: ID, qty: QTY }
                  *t::Offered: Relation { ~func t::POINT():Relation<Any>[1] id: ID, qty: QTY }
                  *t::Paired: Relation { ~func t::BOTH():Relation<Any>[1] id: ID, qty: QTY, head: HEAD }
                  *t::PairOffered: Relation { ~func t::PAIR():Relation<Any>[1] id: ID, head: HEAD }
                  t::PositionDesk: Relational { AssociationMapping ( desk: [S]@PositionDesk, positions: [S]@PositionDesk ) }
                  t::TradePosition: Relational { AssociationMapping ( position: [S]@TradePosition, trades: [S]@TradePosition ) }
                """;
        String joins = """
                  Join PositionDesk(POSITION.DESK = DESK.NAME)
                  Join TradePosition(TRADE.POS = POSITION.ID)
                """;
        String relation = "meta::pure::metamodel::relation::Relation<Any>[1]";
        return "###Runtime\nRuntime t::OfTables { mappings: [ t::OverTables ]; connections: [ t::Plain: [ c: t::History ] ];"
                + " }\n" + CLASSES + "function t::now(): " + relation + " { #I{t::Feed.POSITION}#->latest() }\n"
                + "function t::point(): " + relation + " { #P{t::Product.positions}# }\n"
                + "function t::plain(): " + relation + " { #>{t::Plain." + at + "PLAIN_POSITION}# }\n"
                + "function t::plainOffered(): " + relation + " { #>{t::Plain." + at
                + "PLAIN_POSITION}#->filter(r|$r.QTY > 50) }\n"
                + "function t::both(): " + relation + " { " + pair("#I{t::Feed.POSITION}#->latest()", "#I{t::Desks.DESK}#->latest()")
                + " }\nfunction t::pair(): " + relation + " { #P{t::Product.pairs}# }\n"
                + "function t::plainBoth(): " + relation + " { " + pair("#>{t::Plain." + at + "PLAIN_POSITION}#",
                        "#>{t::Plain." + at + "PLAIN_DESK}#") + " }\n"
                + "###DataProduct\nDataProduct t::Product { accessPoints: [ Offers [ positions: LH("
                + "|#I{t::Feed.POSITION}#->latest()->filter(r|$r.QTY > 50)), pairs: LH(|"
                + pair("#I{t::Feed.POSITION}#", "#I{t::Desks.DESK}#") + ") ] ] }\n"
                + "###Relational\nDatabase t::Lake\n( include Ingest t::Feed include Ingest t::Desks include Ingest t::Log\n"
                + placed(joins, at) + ")\n"
                + "Database t::Plain\n(\n" + (own == null ? tables : "Schema " + own + "(\n" + tables + ")\n")
                + placed(joins, at + "PLAIN_") + ")\n"
                + "###Mapping\nMapping t::OverDatasets\n(\n" + placed(map.replace("[S]@", "[t::Lake]@"), "[t::Lake]" + at)
                        .replace("NOW()", "now()").replace("POINT()", "point()")
                        .replace("BOTH()", "both()").replace("PAIR()", "pair()") + ")\n"
                + "Mapping t::OverTables\n(\n" + placed(map.replace("[S]@", "[t::Plain]@"), "[t::Plain]" + at + "PLAIN_")
                        .replace("NOW()", "plain()").replace("POINT()", "plainOffered()")
                        .replace("BOTH()", "plainBoth()").replace("PAIR()", "plainBoth()") + ")\n";
    }

    /** A function's own join of {@code positions} to {@code desks}. */
    private static String pair(String positions, String desks) {
        return positions + "->select(~[ID, DESK, QTY])->join(" + desks + "->select(~[NAME, HEAD]), JoinKind.INNER,"
                + " {a, b|$a.DESK == $b.NAME})";
    }

    private static String placed(String text, String at) {
        return text.replace("[S]", "").replaceAll("(?<![@\\w.])(POSITION|DESK|NOTE|TRADE)\\b(?=[ .\\n])", at.replace("$",
                "\\$") + "$1");
    }

    private HistoryLoads.Project project(List<Declared> more) throws Exception {
        HistoryLoads.Db database = on.database();
        List<Declared> ingests = new ArrayList<>(List.of(
                new Declared("t::Feed", "Snapshot<" + HEADED + "> writeMode=BatchMilestoned",
                        "[ POSITION( ID: Varchar(8)[1], DESK: Varchar(8), QTY: Int ) pk=[ ID ]; ]"),
                new Declared("t::Desks", "Delta<" + HEADED + "> writeMode=BatchMilestoned",
                        "[ DESK( NAME: Varchar(8)[1], HEAD: Varchar(8) ) pk=[ NAME ]; ]"),
                new Declared("t::Log", "Delta<" + HEADED + "> writeMode=AppendOnly",
                        "[ NOTE( ID: Varchar(8), TEXT: Varchar(8) ); TRADE( ID: Varchar(8), POS: Varchar(8), BOOKED: Timestamp ); ]")));
        ingests.addAll(more);
        return on.new Project(database, ingests, over(database.own()));
    }

    /** Every table of the project landed three times or twice, and when each batch was. */
    private HistoryLoads.Project landed(Declared... more) throws Exception {
        HistoryLoads.Project p = project(List.of(more));
        p.load(null, "POSITION", "ID,DESK,QTY\na,x,100\nb,y,10\n");
        p.load(null, "POSITION", "ID,DESK,QTY\na,x,150\nb,y,10\nc,x,70\n");
        p.load(null, "POSITION", "ID,DESK,QTY\na,x,150\nc,y,75\n");
        p.loadOf("t::Desks", "DESK", "NAME,HEAD\nx,Ann\n");
        p.loadOf("t::Desks", "DESK", "NAME,HEAD\ny,Bob\n");
        p.loadOf("t::Desks", "DESK", "NAME,HEAD\nx,Eve\n");
        p.loadOf("t::Log", "NOTE", "ID,TEXT\na,one\n", "TRADE", "ID,POS,BOOKED\n1,a,2026-12-03T00:00:00\n"
                + "2,b,2026-12-01T00:00:00\n");
        p.loadOf("t::Log", "NOTE", "ID,TEXT\na,two\n", "TRADE", "ID,POS,BOOKED\n");
        // one at a midnight, and no two ingests' batches of one number at one time
        was(p, "position", "2026-12-01 09:00:00", "2026-12-03 00:00:00", "2026-12-05 10:00:00");
        was(p, "desk", "2026-12-01 08:00:00", "2026-12-02 12:00:00", "2026-12-04 00:00:00");
        was(p, "note", "2026-12-01 10:00:00", "2026-12-04 06:00:00");
        was(p, "trade", "2026-12-01 10:00:00", "2026-12-04 06:00:00");
        byTimes(p, "position", "id, r.desk, r.qty");
        byTimes(p, "desk", "name, r.head");
        byTimes(p, "note", "id, r.text");
        p.change("CREATE TABLE plain_trade AS SELECT id, pos, booked FROM trade");
        return p;
    }

    private static void was(HistoryLoads.Project p, String table, String... times) {
        for (int i = 0; i < times.length; i++) {
            p.change("UPDATE batch_metadata SET batch_end_ts_utc = TIMESTAMP '" + times[i] + "' WHERE table_name = '"
                    + p.recorded(table) + "' AND table_batch_id = " + (i + 1));
        }
    }

    /** {@code table}'s rows in a table of their own, each with the times it was known from and until. */
    private static void byTimes(HistoryLoads.Project p, String table, String columns) {
        p.change("CREATE TABLE plain_" + table + " AS SELECT r." + columns + ", i.batch_end_ts_utc AS known_from,"
                + " COALESCE(o.batch_end_ts_utc, TIMESTAMP '9999-12-31 00:00:00') AS known_until FROM " + table + " r JOIN"
                + " batch_metadata i ON i.table_name = '" + p.recorded(table) + "' AND i.table_batch_id = r.lake_in_id"
                + " LEFT JOIN batch_metadata o ON o.table_name = '" + p.recorded(table) + "' AND o.table_batch_id ="
                + " r.lake_out_id + 1");
    }

    private static final List<String> DATES = List.of("%2026-12-03", "%latest", "%2026-12-04", "$moved", "%2026-11-30",
            "%2026-12-01", "%2026-12-01T09:00:00", "%2026-12-02", "%2026-12-05T09:59:59", "%2026-12-06");

    private static final List<String> ASKED = List.of(
            "t::Position.all(D)->project(~[id: x|$x.id, qty: x|$x.qty])",
            "t::Position.all(D)->project(~[id: x|$x.id, head: x|$x.desk.head])",
            "t::Position.all(D)->filter(x|$x.desk.head == 'Eve')->project(~[id: x|$x.id])",
            "t::Position.all(D)->graphFetch(#{t::Position{id, qty, desk{name, head}}}#)->serialize(#{t::Position{id, qty,"
                    + " desk{name, head}}}#)",
            "t::Desk.all(D)->project(~[name: x|$x.name, of: x|$x.positions.id])",
            "t::Desk.all(D)->filter(x|$x.positions->exists(y|$y.qty > 80))->project(~[name: x|$x.name])",
            "t::Note.all(D)->project(~[id: x|$x.id, text: x|$x.text])",
            "t::Held.all(D)->project(~[id: x|$x.id, qty: x|$x.qty])",
            "t::Offered.all(D)->project(~[id: x|$x.id, qty: x|$x.qty])",
            "t::Paired.all(D)->project(~[id: x|$x.id, qty: x|$x.qty, head: x|$x.head])",
            "t::PairOffered.all(D)->project(~[id: x|$x.id, head: x|$x.head])",
            "t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.position(D).qty, head: x|$x.position(D).desk.head])");

    private static final List<String> OF_VERSIONS = List.of(
            "t::Position.allVersions()->project(~[id: x|$x.id, qty: x|$x.qty])",
            "t::Note.allVersions()->project(~[id: x|$x.id, text: x|$x.text])",
            "t::Position.all(%2026-12-02, %2026-12-04)->project(~[id: x|$x.id, head: x|$x.desk.head])",
            "t::Position.allVersions()->project(~[id: x|$x.id, head: x|$x.desk(%2026-12-02).head])");

    /** Two dates: before the first batch, around one, from one's midnight, and past the last. */
    private static final List<String> RANGES = List.of("%2026-12-02, %2026-12-04", "%2026-11-01, %2026-12-02",
            "%2026-12-04, %2026-12-31", "%2026-12-03, %2026-12-04", "%2026-10-01, %2026-11-01");

    private static final List<String> BETWEEN = List.of("t::Position", "t::Note", "t::Held", "t::Offered", "t::Paired",
            "t::PairOffered");

    private static String between(String of, String range) {
        return of + ".all(" + range + ")->project(~[id: x|$x.id, " + (of.equals("t::Note") ? "text: x|$x.text"
                : of.equals("t::PairOffered") ? "head: x|$x.head" : "qty: x|$x.qty") + "])";
    }

    @Test
    void aClassAnswersAsOverATableOfTimes() throws Exception {
        if (!on.datesAClass()) {
            return;
        }
        HistoryLoads.Project p = landed();
        List<String> asked = new ArrayList<>(OF_VERSIONS);
        for (String date : DATES.subList(0, on.sent(DATES.size()))) {
            ASKED.forEach(q -> asked.add(q.replace("(D)", "(" + date + ")")));
        }
        for (String range : RANGES.subList(0, on.sent(RANGES.size()))) {
            BETWEEN.forEach(c -> asked.add(between(c, range)));
        }
        List<String> wrong = new ArrayList<>();
        for (String q : asked) {
            List<String> over = answered(p, q, "t::OverDatasets", "t::Deployed");
            List<String> as = answered(p, q, "t::OverTables", "t::OfTables");
            if (!over.equals(as)) {
                wrong.add(q + "\n  over the dataset: " + over + "\n  over the table: " + as);
            }
        }
        assertEquals(List.of(), wrong, String.join("\n", wrong));
        // and so that the two are not wrong alike
        String positions = "t::Position.all(%s)->project(~[id: x|$x.id, qty: x|$x.qty, head: x|$x.desk.head])";
        assertEquals(List.of("a,100,Ann", "b,10,", "id,qty,head"), answered(p, positions.formatted("%2026-12-02"),
                "t::OverDatasets", "t::Deployed"));
        assertEquals(List.of("a,150,Eve", "c,75,Bob", "id,qty,head"), answered(p, positions.formatted("%latest"),
                "t::OverDatasets", "t::Deployed"));
        assertEquals(List.of("a,150", "c,70", "id,qty"), answered(p, "t::Offered.all(%2026-12-04)->project(~[id: x|$x.id,"
                + " qty: x|$x.qty])", "t::OverDatasets", "t::Deployed"), "a function's latest() is of the date asked");
        assertEquals(List.of("a,100", "a,150", "b,10", "c,70", "id,qty"), answered(p, "t::Held.all(%2026-12-02,"
                + " %2026-12-04)->project(~[id: x|$x.id, qty: x|$x.qty])", "t::OverDatasets", "t::Deployed"),
                "and between two dates, of each time between them");
        // a question asked again after a later batch
        List<String> before = answered(p, positions.formatted("%2026-12-06"), "t::OverDatasets", "t::Deployed");
        p.load(null, "POSITION", "ID,DESK,QTY\nz,x,1\n");
        assertEquals(before, answered(p, positions.formatted("%2026-12-06"), "t::OverDatasets", "t::Deployed"));
    }

    /** Each question kept as a materialized view: once refreshed it holds what the question answers. */
    @Test
    void aViewHoldsWhatItsClassAnswers() throws Exception {
        if (!on.datesAClass()) {
            return;
        }
        List<String> asked = new ArrayList<>(OF_VERSIONS);
        for (String date : List.of("%2026-12-04", "%latest", "%2026-12-02").subList(0, on.sent(3))) {
            ASKED.stream().filter(q -> !q.contains("graphFetch")).forEach(q -> asked.add(q.replace("(D)", "(" + date + ")")));
        }
        BETWEEN.forEach(c -> asked.add(between(c, RANGES.getFirst())));
        KeptQuestions kept = new KeptQuestions(asked, "t::OverDatasets, t::OfTables");
        HistoryLoads.Project p = landed(kept.declared());
        kept.holdTheirAnswers(p);
        assertEquals(List.of("a,100", "a,150", "b,10", "c,70", "c,75", "id,qty"), kept.held(p, 0), "and not both wrong alike");
        p.load(null, "POSITION", "ID,DESK,QTY\na,y,150\nz,x,90\n");
        p.loadOf("t::Desks", "DESK", "NAME,HEAD\ny,Zoe\n");
        kept.holdTheirAnswers(p);
        assertEquals(List.of("a,100", "a,150", "b,10", "c,70", "c,75", "id,qty", "z,90"), kept.held(p, 0));
    }

    /** {@code query}'s answer; of a class over a data product, what a refresh reads for it, since no past date is asked of a
     *  deployed one. */
    private List<String> answered(HistoryLoads.Project of, String query, String mapping, String where) throws Exception {
        HistoryLoads.Project p = query.contains("Offered") ? of.ofItsTables() : of;
        try {
            String asked = "|" + (query.contains("$moved") ? "let moved = %2026-12-03->adjust(3, DurationUnit.DAYS); "
                    : "") + query + "->from(" + mapping + ", t::OfTables)"
                    + (query.contains("$moved") ? ";" : "");
            if (query.contains("graphFetch")) {
                StringWriter out = new StringWriter();
                on.answer(p, asked, where, new Output.JsonRows(out));
                return List.of(out.toString().split("(?<=\\}),(?=\\{)|[\\[\\]]")).stream().sorted().toList();
            }
            return p.query(asked, where).stream().sorted().toList();
        } catch (RuntimeException e) {
            throw new AssertionError(query + " on " + mapping + ": " + e.getMessage(), e);
        }
    }
}
