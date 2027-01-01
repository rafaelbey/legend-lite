// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.exec.HistoryLoads.Declared;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static com.legend.exec.HistoryLoads.HEADED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** DATASETS WHOSE ROWS SAY THE DATES THEY HOLD FOR, landed and asked (docs/designs/2026-12-26-bitemporal-milestoning.md). */
abstract class HistoryBusinessDates {

    private final HistoryLoads on;

    HistoryBusinessDates(HistoryLoads on) {
        this.on = on;
    }

    private static final String MODE = " writeMode=BatchMilestonedBusinessTemporal";

    private static final String POSITION = "[ POSITION( ID: Varchar(8)[1], AS_OF: StrictDate[1], QTY: Int ) pk=[ ID ]; ]";

    private HistoryLoads.Project of(String says, String datasets, String more) throws Exception {
        return of("", "Delta", says, datasets, more);
    }

    private HistoryLoads.Project of(String tagged, String read, String says, String datasets, String more) throws Exception {
        return on.new Project(on.database(), List.of(new Declared(tagged, "t::Feed", read + "<" + HEADED + "> " + says + MODE,
                datasets)), more);
    }

    private static final String PERIODS = "|#I{t::Feed.POSITION}#->latest()->sort([~ID->ascending(), ~LAKE_FROM->ascending()])"
            + "->select(~[ID, QTY, LAKE_FROM, LAKE_THRU])";

    /** The periods known now, each {@code key,value,from,until}, a day without its month's zeros. */
    private static List<String> known(HistoryLoads.Project p) throws Exception {
        return days(p.query(PERIODS));
    }

    private static List<String> days(List<String> rows) {
        return rows.stream().skip(1).map(r -> r.replaceAll("T00:00:00[.0]*Z?", "").replaceAll("9999-12-31T23:59:59[.0]*Z?", "on"))
                .toList();
    }

    // ---- the page's example

    @Test
    void aCorrectionIsAskedOfADayAndOfWhatWasKnown() throws Exception {
        HistoryLoads.Project p = of("businessTemporalField=AS_OF", POSITION, """
                ###Pure
                Class <<temporal.businesstemporal>> t::True { id: String[1]; qty: Integer[0..1]; }
                Class <<temporal.processingtemporal>> t::Known { id: String[1]; qty: Integer[0..1]; }
                Class <<temporal.bitemporal>> t::Both { id: String[1]; qty: Integer[0..1]; }
                Class t::Every { id: String[1]; qty: Integer[0..1]; }
                ###Relational
                Database t::Lake ( include Ingest t::Feed )
                ###Runtime
                Runtime t::RT { mappings: [ t::M ]; connections: [ t::Lake: [ c: t::History ] ]; }
                ###Mapping
                Mapping t::M
                (
                  t::True: Relational { ~mainTable [t::Lake]TABLE id: [t::Lake]TABLE.ID, qty: [t::Lake]TABLE.QTY }
                  t::Known: Relational { ~mainTable [t::Lake]TABLE id: [t::Lake]TABLE.ID, qty: [t::Lake]TABLE.QTY }
                  t::Both: Relational { ~mainTable [t::Lake]TABLE id: [t::Lake]TABLE.ID, qty: [t::Lake]TABLE.QTY }
                  t::Every: Relational { ~mainTable [t::Lake]TABLE id: [t::Lake]TABLE.ID, qty: [t::Lake]TABLE.QTY }
                )
                """.replace("TABLE.", "POSITION.").replace("]TABLE", "]POSITION") + readsOfADay("Date") + readsOfADay("LatestDate"));
        assertEquals(List.of("POSITION,1,false,1,1,0,0"), p.load(null, "POSITION", "ID,AS_OF,QTY\nP1,2026-11-01,100\n"));
        assertEquals(List.of("POSITION,2,false,1,1,1,0"), p.load(null, "POSITION", "ID,AS_OF,QTY\nP1,2026-12-01,150\n"));
        assertEquals(List.of("POSITION,3,false,1,1,1,0"), p.load(null, "POSITION", "ID,AS_OF,QTY\nP1,2026-11-15,120\n"));
        assertEquals(List.of("P1,100,2026-11-01,2026-11-15", "P1,120,2026-11-15,2026-12-01", "P1,150,2026-12-01,on"), known(p));
        assertEquals(List.of("1,1,100", "2,2,100", "2,999999999,150", "3,999999999,100", "3,999999999,120"), p.rows(
                "SELECT lake_in_id, lake_out_id, qty FROM position ORDER BY 1, 2, 3"));

        String asked = "|#I{t::Feed.POSITION}#->asOf(%2026-11-25)";
        String batch2 = "->forVectorJSON('{\"t__Feed\": {\"batchId\": 2}}')";
        String shown = "->select(~[ID, QTY])";
        assertEquals(List.of("ID,QTY", "P1,120"), p.query(asked + shown));
        assertEquals(List.of("ID,QTY", "P1,100"), p.query(asked + batch2 + shown));
        assertEquals(List.of("ID,QTY"), p.query("|#I{t::Feed.POSITION}#->asOf(%2026-10-31)" + shown));
        assertEquals(List.of("ID,QTY", "P1,150"), p.query("|#I{t::Feed.POSITION}#->asOf(%2026-12-01)" + shown));
        String last = "|#I{t::Feed.POSITION}#->asOf(%latest)";
        assertEquals(List.of("ID,QTY", "P1,150"), p.query(last + shown));
        assertEquals(List.of("ID,QTY", "P1,150"), p.query(last + batch2 + shown));
        assertEquals(List.of("ID,QTY", "P1,100"), p.query(last + batch2.replace("2}", "1}") + shown));
        for (String given : List.of("t::onDate(%latest)", "t::onLatestDate(%latest)", "#P{t::OnDate.day(%latest)}#")) {
            assertEquals(List.of("ID,QTY", "P1,150"), p.query("|" + given), given);
        }
        assertEquals(List.of("ID,QTY", "P1,120"), p.query("|t::onDate(%2026-11-25)"));
        String month = String.valueOf(assertThrows(RuntimeException.class, () -> p.query("|#I{t::Feed.POSITION}#->asOf("
                + "%2026-11)")).getMessage());
        assertTrue(month.contains("%2026-11 names no day"), month);

        for (int i = 1; i < 4; i++) {
            p.change("UPDATE batch_metadata SET batch_end_ts_utc = TIMESTAMP '" + List.of("2026-11-02 09:00:00",
                    "2026-11-20 09:00:00", "2026-12-05 09:00:00").get(i - 1) + "' WHERE table_batch_id = " + i);
        }
        assertEquals(List.of("P1,120"), classed(p, "t::True.all(%2026-11-25)"));
        assertEquals(List.of("P1,150"), classed(p, "t::True.all(%latest)"));
        assertEquals(List.of("P1,100"), classed(p, "t::Both.all(%2026-12-01, %2026-11-25)"));
        assertEquals(List.of("P1,120"), classed(p, "t::Both.all(%latest, %2026-11-25)"));
        assertEquals(List.of("P1,150"), classed(p, "t::Both.all(%latest, %latest)"));
        assertEquals(List.of("P1,100", "P1,150"), classed(p, "t::Known.all(%2026-12-01)"));
        assertEquals(List.of("P1,100", "P1,120", "P1,150"), classed(p, "t::True.allVersions()"), "as known now");
        assertEquals(List.of("P1,100", "P1,120"), classed(p, "t::True.all(%2026-11-10, %2026-11-20)"));
        assertEquals(5, classed(p, "t::Both.allVersions()").size(), "every row ever known");
        assertEquals(5, classed(p, "t::Every.all()").size());
    }

    /** A function that reads the dataset at the day it is given, of {@code type}, and an access point where a database's
     *  function takes one of that type. */
    private static String readsOfADay(String type) {
        String read = "#I{t::Feed.POSITION}#->asOf($day)->select(~[ID, QTY])";
        String given = "day: " + type + "[1]";
        return "\n###Pure\nfunction t::on" + type + "(" + given + "): meta::pure::metamodel::relation::Relation<Any>[1] { " + read
                + " }\n" + (type.equals("LatestDate") ? "" : "###DataProduct\nDataProduct t::On" + type + " { accessPoints: [ Offers [ day: LH({" + given + "|" + read
                + "}) ] ] }\n");
    }

    private static List<String> classed(HistoryLoads.Project p, String asked) throws Exception {
        return p.query("|" + asked + "->project(~[id: x|$x.id, qty: x|$x.qty])->from(t::M, t::RT)")
                .stream().skip(1).sorted().toList();
    }

    private static String refused(HistoryLoads.Project p, String file) {
        return String.valueOf(assertThrows(RuntimeException.class, () -> p.load(null, "POSITION", file)).getMessage());
    }

    // ---- news in any order, against what is true worked out day by day

    private static final LocalDate FIRST = LocalDate.of(2026, 11, 1);

    private static String day(int n) {
        return FIRST.plusDays(n).toString();
    }

    /** A value as a file and an answer write it: 1 stands for one that is empty. */
    private static String written(int value) {
        return value == 1 ? "" : String.valueOf(value);
    }

    /** What was last said of each day of a key: a value, or null where the key was said to be gone. */
    private static final class Said {
        private final Map<String, TreeMap<Integer, Integer>> of = new TreeMap<>();

        void say(String key, int day, @com.legend.base.Nullable Integer value) {
            of.computeIfAbsent(key, k -> new TreeMap<>()).put(day, value);
        }

        List<String> periods(boolean joined) {
            List<String> all = new ArrayList<>();
            of.forEach((key, days) -> {
                TreeMap<Integer, Integer> turns = new TreeMap<>();
                Integer before = null;
                boolean none = true;
                for (Map.Entry<Integer, Integer> e : days.entrySet()) {
                    boolean same = java.util.Objects.equals(before, e.getValue());
                    if (none ? e.getValue() != null : !same || e.getValue() != null && !joined) {
                        turns.put(e.getKey(), e.getValue());
                    }
                    before = e.getValue();
                    none = before == null;
                }
                turns.forEach((day, value) -> {
                    if (value != null) {
                        Integer next = turns.higherKey(day);
                        all.add(key + "," + written(value) + "," + day(day) + "," + (next == null ? "on" : day(next)));
                    }
                });
            });
            return all;
        }
    }

    private void newsInAnyOrder(boolean joined, int seed) throws Exception {
        Random random = new Random(seed);
        String marks = "deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y'])";
        for (int run = 0; run < (on.batchesOfARun() < 8 ? 1 : 3); run++) {
            HistoryLoads.Project p = of(marks + " businessTemporalField=AS_OF" + (joined
                    ? " coalesceTimelineMode=CoalesceTimeline" : ""), POSITION, "");
            Said said = new Said();
            List<List<String>> was = new ArrayList<>();
            StringBuilder told = new StringBuilder();
            for (int batch = 1; batch <= on.batchesOfARun(); batch++) {
                Map<String, Integer> news = new LinkedHashMap<>();
                for (int i = 0; i < 1 + random.nextInt(5); i++) {
                    news.put((random.nextBoolean() ? "a," : "b,") + random.nextInt(joined ? 5 : 8), random.nextInt(joined ? 3 : 4));
                }
                StringBuilder file = new StringBuilder("ID,AS_OF,QTY,GONE\n");
                news.forEach((at, value) -> {
                    String[] of = at.split(",");
                    file.append(of[0]).append(',').append(day(Integer.parseInt(of[1]))).append(',').append(value == 0 ? ",Y"
                            : written(value) + ",N").append('\n');
                    said.say(of[0], Integer.parseInt(of[1]), value == 0 ? null : value);
                });
                told.append(file);
                String id = "r" + batch;
                p.load(id, "POSITION", file.toString());
                List<String> now = known(p);
                assertEquals(said.periods(joined), now, told + "of seed " + seed);
                long rows = Long.parseLong(p.rows("SELECT count(*) FROM position").getFirst());
                p.load(id + "-again", "POSITION", file.toString());
                assertEquals(rows, Long.parseLong(p.rows("SELECT count(*) FROM position").getFirst()), "said again, " + told);
                was.add(now);
                was.add(now);
            }
            for (int batch = 1; batch <= was.size(); batch += 3) {
                assertEquals(was.get(batch - 1), days(p.query(PERIODS.replace("->latest()", "->forVectorJSON('{\"t__Feed\":"
                        + " {\"batchId\": " + batch + "}}')"))), "as known at batch " + batch);
            }
        }
    }

    @Test
    void newsInAnyOrderLeavesWhatWasLastSaidOfEachDay() throws Exception {
        newsInAnyOrder(false, 1);
    }

    @Test
    void newsJoinedInAnyOrderLeavesWhatWasLastSaidOfEachDay() throws Exception {
        newsInAnyOrder(true, 2);
    }

    /** A key put back on the day it was said to be gone goes on as it was, and its period that had ended then is closed. */
    @Test
    void aKeyPutBackOnTheDayItEndedIsOnePeriodWhereDaysAreJoined() throws Exception {
        HistoryLoads.Project p = of("deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y'])"
                + " businessTemporalField=AS_OF coalesceTimelineMode=CoalesceTimeline", POSITION, "");
        p.load(null, "POSITION", "ID,AS_OF,QTY,GONE\na,2026-11-01,100,N\n");
        p.load(null, "POSITION", "ID,AS_OF,QTY,GONE\na,2026-11-05,,Y\n");
        assertEquals(List.of("a,100,2026-11-01,2026-11-05"), known(p));
        assertEquals(List.of("ID"), p.query("|#I{t::Feed.POSITION}#->asOf(%latest)->select(~ID)"), "gone");
        p.load(null, "POSITION", "ID,AS_OF,QTY,GONE\na,2026-11-05,100,N\n");
        assertEquals(List.of("a,100,2026-11-01,on"), known(p));
        // and so does one said to be another from that day on, and then to be as it was
        p.load(null, "POSITION", "ID,AS_OF,QTY,GONE\nb,2026-11-01,1,N\nb,2026-11-03,2,N\n");
        p.load(null, "POSITION", "ID,AS_OF,QTY,GONE\nb,2026-11-03,1,N\n");
        assertEquals(List.of("a,100,2026-11-01,on", "b,1,2026-11-01,on"), known(p));
    }

    /** Rows cleaned before they are read, the newest version of a day and one of each two alike, are put among those kept
     *  as a file of them would be. */
    @Test
    void aCleanedFileLandsAsItsRowsDo() throws Exception {
        HistoryLoads.Project p = of("businessTemporalField=AS_OF", "[ POSITION( ID: Varchar(8)[1], AS_OF: StrictDate[1], QTY:"
                + " Int, V: BigInt[1] ) pk=[ ID ] preprocessors=[ TakeMaxVersionFieldRecord(versionField='V'),"
                + " FilterOutExactDuplicateRecords ]; ]", "");
        String header = "ID,AS_OF,QTY,V\n";
        p.load(null, "POSITION", header + "a,2026-11-01,90,1\na,2026-11-01,100,2\na,2026-11-01,100,2\nb,2026-11-01,5,1\n");
        assertEquals(List.of("a,100,2026-11-01,on", "b,5,2026-11-01,on"), known(p));
        String late = header + "a,2026-11-10,110,1\na,2026-11-10,120,2\na,2026-11-20,150,1\na,2026-11-20,150,1\n";
        p.load(null, "POSITION", late);
        p.load(null, "POSITION", header + "a,2026-11-05,106,3\na,2026-11-05,105,2\n");
        assertEquals(List.of("a,100,2026-11-01,2026-11-05", "a,106,2026-11-05,2026-11-10", "a,120,2026-11-10,2026-11-20",
                "a,150,2026-11-20,on", "b,5,2026-11-01,on"), known(p));
    }

    /** A view that adds a dataset's incoming rows, by either name of them, has every row it ever brought. */
    @Test
    void aViewReadsTheRowsThatComeInOfADatasetThatKeepsDates() throws Exception {
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new Declared("t::Feed", "Delta<" + HEADED
                + "> businessTemporalField=AS_OF" + MODE, POSITION), new Declared("t::Views", "", "[ ROWS( |#I{t::Feed.POSITION"
                        + "|incoming}#->select(~[ID, QTY, LAKE_THRU])->rename(~LAKE_THRU, ~UNTIL) ) writeMode=AppendOnly;"
                        + " VERSIONS( |#I{t::Feed.POSITION|incomingMilestoned}#->select(~[ID, QTY, LAKE_THRU])->rename("
                        + "~LAKE_THRU, ~UNTIL) ) writeMode=AppendOnly; ]")), "");
        for (String row : List.of("2026-11-01,100", "2026-12-01,150", "2026-11-15,120")) {
            p.load(null, "POSITION", "ID,AS_OF,QTY\nP1," + row + "\n");
            p.refresh("t::Views");
        }
        for (String view : List.of("ROWS", "VERSIONS")) {
            assertEquals(List.of("100,2026-11-15", "100,2026-12-01", "100,on", "120,2026-12-01", "150,on"), days(p.query(
                    "|#I{t::Views." + view + "}#->select(~[QTY, UNTIL])->sort([~QTY->ascending(), ~UNTIL->ascending()])")), view);
        }
    }

    // ---- classes, beside the same classes over an ordinary table of the same rows

    /** A class over the dataset answers as over a table that keeps the same dates; one with a business date alone as over
     *  such a table's rows known now. */
    @Test
    void aClassAnswersAsOverATableOfTheSameDates() throws Exception {
        String classes = """
                ###Pure
                Class <<temporal.bitemporal>> t::Both { id: String[1]; qty: Integer[0..1]; }
                Class <<temporal.businesstemporal>> t::True { id: String[1]; qty: Integer[0..1]; }
                Class <<temporal.businesstemporal>> t::Given { id: String[1]; qty: Integer[0..1]; }
                Class t::Trade { id: String[1]; day: StrictDate[1]; }
                Association t::TradeBoth { both: t::Both[0..1]; its: t::Trade[*]; }
                Association t::TradeTrue { is: t::True[0..1]; of: t::Trade[*]; }
                """;
        String relation = "meta::pure::metamodel::relation::Relation<Any>[1]";
        String functions = "function t::now(): " + relation + " { #I{t::Feed.POSITION}#->latest() }\n"
                + "function t::plain(): " + relation + " { #>{t::Plain.PLAIN_NOW}# }\n";
        String dated = "milestoning( processing(PROCESSING_IN = KNOWN_FROM, PROCESSING_OUT = KNOWN_UNTIL, INFINITY_DATE ="
                + " %9999-12-31T00:00:00), business(BUS_FROM = LAKE_FROM, BUS_THRU = LAKE_THRU, INFINITY_DATE ="
                + " %9999-12-31T23:59:59) ) ";
        String its = "ID VARCHAR(8), QTY INT, LAKE_FROM TIMESTAMP, LAKE_THRU TIMESTAMP";
        String joins = "Join Both(TRADE.POS = [B].ID) Join True(TRADE.POS = [T].ID)";
        String trade = "Table TRADE(ID VARCHAR(8), POS VARCHAR(8), DAY DATE) ";
        String map = """
                  t::Both: Relational { ~mainTable [S][B] id: [S][B].ID, qty: [S][B].QTY }
                  t::True: Relational { ~mainTable [S][T] id: [S][T].ID, qty: [S][T].QTY }
                  *t::Given: Relation { ~func [F]():Relation<Any>[1] id: ID, qty: QTY }
                  t::Trade: Relational { ~mainTable [S]TRADE id: [S]TRADE.ID, day: [S]TRADE.DAY }
                  t::TradeBoth: Relational { AssociationMapping ( both: [S]@Both, its: [S]@Both ) }
                  t::TradeTrue: Relational { AssociationMapping ( is: [S]@True, of: [S]@True ) }
                """;
        java.util.function.UnaryOperator<String> lake = t -> t.replace("[S]", "[t::Lake]").replace("[B]", "POSITION")
                .replace("[T]", "POSITION").replace("[F]", "t::now");
        java.util.function.UnaryOperator<String> plain = t -> t.replace("[S]", "[t::Plain]").replace("[B]", "PLAIN_ALL")
                .replace("[T]", "PLAIN_NOW").replace("[F]", "t::plain");
        String runtime = "###Runtime\nRuntime t::RT { mappings: [ t::OverTable ]; connections: [ t::Plain: [ c: t::History ] ]; }\n";
        String stores = "###Relational\nDatabase t::Lake ( include Ingest t::Feed include Ingest t::Log " + lake.apply(joins)
                + " )\nDatabase t::Plain ( " + trade + "Table PLAIN_ALL(" + dated + its
                + ", KNOWN_FROM TIMESTAMP, KNOWN_UNTIL TIMESTAMP) Table PLAIN_NOW(" + dated.replaceAll(
                        "processing\\(.*?\\), business", "business") + its + ") " + plain.apply(joins) + " )\n";
        String mappings = "###Mapping\nMapping t::OverDataset ( " + lake.apply(map) + ")\nMapping t::OverTable ( "
                + plain.apply(map) + ")\n";
        List<String> days = List.of("%latest", "%2026-11-12", "%2026-11-01", "%2026-11-20", "%2026-11-25", "%2026-12-01T10:30:00",
                "%2026-10-01");
        List<String> asked = new ArrayList<>(List.of(
                "t::True.allVersions()->project(~[id: x|$x.id, qty: x|$x.qty])",
                "t::Both.allVersions()->project(~[id: x|$x.id, qty: x|$x.qty])",
                "t::True.allVersions()->project(~[id: x|$x.id, day: x|$x.businessDate, from: x|$x.milestoning.from])",
                "t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.is($x.day).qty])",
                "t::Trade.all()->filter(x|$x.is($x.day).qty > 110)->project(~[id: x|$x.id])",
                "t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.both(%2026-12-01, $x.day).qty])",
                "t::True.all(%2026-11-10, %2026-11-20)->project(~[id: x|$x.id, qty: x|$x.qty])",
                "t::Given.all(%2026-11-10, %2026-11-20)->project(~[id: x|$x.id, qty: x|$x.qty])"));
        for (String day : days) {
            for (String of : List.of("t::True.all(D)", "t::Given.all(D)", "t::Both.all(%latest, D)", "t::Both.all(%2026-12-01, D)",
                    "t::Both.all(%2026-11-20, D)", "t::Both.all(%2026-11-01, D)")) {
                asked.add(of.replace("D", day) + "->project(~[id: x|$x.id, qty: x|$x.qty])");
            }
            asked.add("t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.is(D).qty, was: x|$x.both(%2026-12-01, D).qty])"
                    .replace("D", day));
            asked.add("t::True.all(" + day + ")->project(~[id: x|$x.id, day: x|$x.businessDate])");
        }
        // no table keeps the day a query was asked as
        KeptQuestions kept = new KeptQuestions(asked.stream().filter(q -> !q.endsWith("businessDate])")).limit(24).toList(),
                "t::OverDataset, t::RT");
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new Declared("t::Feed", "Delta<" + HEADED
                + "> businessTemporalField=AS_OF deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y'])" + MODE,
                POSITION), new Declared("t::Log", "Delta<" + HEADED + "> writeMode=AppendOnly",
                        "[ TRADE( ID: Varchar(8), POS: Varchar(8), DAY: StrictDate ); ]"), kept.declared()),
                runtime + classes + functions + stores + mappings);
        String header = "ID,AS_OF,QTY,GONE\n";
        p.load(null, "POSITION", header + "a,2026-11-01,100,N\nb,2026-11-03,10,N\n");
        p.load(null, "POSITION", header + "a,2026-12-01,150,N\nb,2026-11-20,,Y\n");
        p.load(null, "POSITION", header + "a,2026-11-15,120,N\nb,2026-11-10,12,N\n");
        List<String> times = List.of("2026-11-02 09:00:00", "2026-11-20 00:00:00", "2026-12-05 09:00:00");
        for (int i = 1; i <= times.size(); i++) {
            p.change("UPDATE batch_metadata SET batch_end_ts_utc = TIMESTAMP '" + times.get(i - 1) + "' WHERE table_name = '"
                    + p.recorded("position") + "' AND table_batch_id = " + i);
        }
        p.loadOf("t::Log", "TRADE", "ID,POS,DAY\nt1,a,2026-11-25\nt2,a,2026-12-02\nt3,b,2026-11-21\nt4,c,2026-11-21\n");
        p.change("CREATE TABLE plain_all AS SELECT r.id, r.qty, r.lake_from, r.lake_thru, i.batch_end_ts_utc AS known_from,"
                + " COALESCE(o.batch_end_ts_utc, TIMESTAMP '9999-12-31 00:00:00') AS known_until FROM position r JOIN"
                + " batch_metadata i ON i.table_name = '" + p.recorded("position") + "' AND i.table_batch_id = r.lake_in_id LEFT JOIN batch_metadata"
                + " o ON o.table_name = '" + p.recorded("position") + "' AND o.table_batch_id = r.lake_out_id + 1");
        p.change("CREATE TABLE plain_now AS SELECT id, qty, lake_from, lake_thru FROM position WHERE lake_out_id = 999999999");
        List<String> wrong = new ArrayList<>();
        for (String q : asked) {
            List<String> over = answered(p, q, "t::OverDataset", "t::Deployed");
            List<String> as = answered(p, q, "t::OverTable", "t::RT");
            if (!over.equals(as)) {
                wrong.add(q + "\n  over the dataset: " + over + "\n  over the table: " + as);
            }
        }
        assertEquals("", String.join("\n", wrong));
        assertEquals(List.of("id,qty", "t1,120", "t2,150", "t3,", "t4,"), answered(p, asked.get(3), "t::OverDataset",
                "t::Deployed"), "and not both wrong alike");
        // %latest is what has no end, beside a date that is each row's own, whichever of the two it is
        String latest = "t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.both(DATES).qty])";
        for (List<String> on : List.of(List.of("t::OverDataset", "t::Deployed"), List.of("t::OverTable", "t::RT"))) {
            assertEquals(List.of("id,qty", "t1,120", "t2,150", "t3,", "t4,"), answered(p, latest.replace("DATES",
                    "%latest, $x.day"), on.get(0), on.get(1)), on.get(0));
        }
        assertEquals(List.of("id,qty", "t1,150", "t2,150", "t3,", "t4,"), answered(p, latest.replace("DATES",
                "$x.day, %latest"), "t::OverTable", "t::RT"));
        // each kept as a materialized view holds what it answers
        kept.holdTheirAnswers(p);
        assertEquals(List.of("id,qty", "t1,120", "t2,150"), kept.held(p, 3));
    }

    private static List<String> answered(HistoryLoads.Project p, String query, String mapping, String where) {
        try {
            return p.query("|" + query + "->from(" + mapping + ", t::RT)", where).stream().sorted().toList();
        } catch (Exception e) {
            return List.of("refused: " + String.valueOf(e.getMessage()).lines().findFirst().orElse(""));
        }
    }

    // ---- what the sender says

    @Test
    void bothDatesAreKeptAsTheyAreGiven() throws Exception {
        HistoryLoads.Project p = of("temporalPassThrough=TemporalPassThrough(lakeFrom='SINCE', lakeThru='UNTIL')",
                "[ POSITION( ID: Varchar(8)[1], SINCE: StrictDate[1], UNTIL: StrictDate, QTY: Int ) pk=[ ID ]; ]", "");
        String header = "ID,SINCE,UNTIL,QTY\n";
        p.load(null, "POSITION", header + "a,2026-11-01,,100\nb,2026-11-01,2026-11-10,5\nb,2026-11-20,9999-12-31,6\n");
        assertEquals(List.of("a,100,2026-11-01,on", "b,5,2026-11-01,2026-11-10", "b,6,2026-11-20,on"), known(p));
        String overlaps = refused(p, header + "a,2026-11-15,,120\n");
        assertTrue(overlaps.contains("two rows of one ID would hold on the same day"), overlaps);
        p.load(null, "POSITION", header + "a,2026-11-01,2026-11-15,100\na,2026-11-15,,120\n");
        assertEquals(List.of("a,100,2026-11-01,2026-11-15", "a,120,2026-11-15,on"), known(p).subList(0, 2));
        String backwards = refused(p, header + "c,2026-11-15,2026-11-15,1\n");
        assertTrue(backwards.contains("ends on the day it starts or before it"), backwards);
        String twice = refused(p, header + "c,2026-11-15,,1\nc,2026-11-15,2026-11-20,1\n");
        assertTrue(twice.contains("two of its rows have the same ID, SINCE") || on.holdsRowsToAKey() && twice.contains(
                "2026-11-15"), twice);
        assertEquals(4, known(p).size());
        p.load(null, "POSITION", header + "d,2026-11-01,2999-01-01,7\n");
        assertEquals(List.of("ID,QTY", "a,120", "b,6"), p.query("|#I{t::Feed.POSITION}#->asOf(%latest)->select(~[ID, QTY])"
                + "->sort(~ID->ascending())"), "an end that is known ahead is an end");
    }

    /** Sent again with no id, a file whose row has another end by now is refused, not taken for one that landed. The end
     *  tells no key from another, though the model's {@code pk} names it. */
    @Test
    void anEarlierFileOfBothDatesIsRefusedOnceItsEndHasChanged() throws Exception {
        HistoryLoads.Project p = of("temporalPassThrough=TemporalPassThrough(lakeFrom='SINCE', lakeThru='UNTIL')",
                "[ POSITION( ID: Varchar(8)[1], SINCE: StrictDate[1], UNTIL: StrictDate, QTY: Int ) pk=[ ID, SINCE, UNTIL ]; ]", "");
        String first = "ID,SINCE,UNTIL,QTY\na,2026-11-01,,100\n";
        assertEquals(List.of("POSITION,1,false,1,1,0,0"), p.load(null, "POSITION", first));
        assertEquals(List.of("POSITION,1,true,1,1,0,0"), p.load(null, "POSITION", first));
        assertEquals(List.of("POSITION,2,false,2,1,1,0"), p.load(null, "POSITION",
                "ID,SINCE,UNTIL,QTY\na,2026-11-01,2026-11-15,100\na,2026-11-15,,120\n"));
        String old = refused(p, first);
        assertTrue(old.contains("landed before, and its rows or how it is read have changed since"), old);
        assertEquals(List.of("a,100,2026-11-01,2026-11-15", "a,120,2026-11-15,on"), known(p));
    }

    /** A delete that was landed stays known once the model says no more what marks one. */
    @Test
    void aDeleteStaysKnownOnceTheModelMarksNone() throws Exception {
        HistoryLoads.Project p = of("deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y'])"
                + " businessTemporalField=AS_OF", POSITION, "");
        p.load(null, "POSITION", "ID,AS_OF,QTY,GONE\na,2026-11-05,,Y\n");
        HistoryLoads.Project after = on.new Project(p.database, List.of(new Declared("t::Feed", "Delta<" + HEADED
                + "> businessTemporalField=AS_OF" + MODE, POSITION)), "");
        after.load(null, "POSITION", "ID,AS_OF,QTY\na,2026-11-01,1\n");
        assertEquals(List.of("a,1,2026-11-01,2026-11-05"), known(after));
    }

    /** Periods landed one way are not gone on with another way: what they do not say would be lost without a word. */
    @Test
    void periodsAreGoneOnWithTheWayTheyWereLanded() throws Exception {
        HistoryLoads.Project p = of("businessTemporalField=AS_OF", POSITION, "");
        p.load(null, "POSITION", "ID,AS_OF,QTY\na,2026-11-02,100\na,2026-11-05,100\n");
        HistoryLoads.Project joined = on.new Project(p.database, List.of(new Declared("t::Feed", "Delta<" + HEADED
                + "> businessTemporalField=AS_OF coalesceTimelineMode=CoalesceTimeline" + MODE, POSITION)), "");
        String refused = refused(joined, "ID,AS_OF,QTY\na,2026-11-01,100\n");
        assertTrue(refused.contains("were landed while its model said their dates another way"), refused);
        p.load(null, "POSITION", "ID,AS_OF,QTY\na,2026-11-01,120\n");
        assertEquals("a,120,2026-11-01,2026-11-02", known(p).getFirst());
    }

    /** A dataset with no day of its own takes the delivery's, which is part of what tells one from another. */
    @Test
    void aDeliverySaysTheDayOfItsRows() throws Exception {
        HistoryLoads.Project p = of("batchAttributesType=t::Info businessTemporalField=businessDate",
                "[ POSITION( ID: Varchar(8)[1], QTY: Int ) pk=[ ID ]; ]",
                "###Pure\nClass t::Info { businessDate: StrictDate[1]; note: String[0..1]; }\n");
        String same = "ID,QTY\na,100\n";
        assertEquals(List.of("POSITION,1,false,1,1,0,0"), said(p, "2026-11-02", null, same));
        assertEquals(List.of("POSITION,1,true,1,1,0,0"), said(p, "2026-11-02", null, same));
        assertEquals(List.of("POSITION,2,false,1,1,1,0"), said(p, "2026-11-04", null, same), "the same file of another day");
        assertEquals(List.of("POSITION,3,false,1,1,1,0"), said(p, "2026-11-03", null, "ID,QTY\na,120\n"));
        assertEquals(List.of("a,100,2026-11-02,2026-11-03", "a,120,2026-11-03,2026-11-04", "a,100,2026-11-04,on"), known(p));
        String none = assertThrows(RuntimeException.class, () -> p.load(null, "POSITION", same)).getMessage();
        assertTrue(none.contains("a load of t::Feed says no day: the rows of POSITION are of the businessDate"), none);
        // an old file whose day says what it says still does nothing; one whose day has been put right since is refused
        assertEquals(List.of("POSITION,1,true,1,1,0,0"), said(p, "2026-11-02", null, same));
        said(p, "2026-11-02", null, "ID,QTY\na,99\n");
        String old = assertThrows(RuntimeException.class, () -> said(p, "2026-11-02", null, same)).getMessage();
        assertTrue(old.contains("landed before, and its rows or how it is read have changed since"), old);
    }

    private static List<String> said(HistoryLoads.Project p, String day, @com.legend.base.Nullable String request, String rows)
            throws Exception {
        return p.sayingOf("POSITION", "{\"businessDate\": \"" + day + "\"}", request, rows);
    }

    // ---- everything that holds on a day

    /** A file for an old day, sent again, changes that day alone; a key it has no row of ended that day. */
    @Test
    void aFileOfADayIsAllThatHoldsUntilTheNextDayLanded() throws Exception {
        HistoryLoads.Project p = of("", "Snapshot", "businessTemporalField=AS_OF", POSITION, "");
        String header = "ID,AS_OF,QTY\n";
        assertEquals(List.of("POSITION,1,false,2,2,0,0"), p.load(null, "POSITION", header + "A,2026-11-02,100\nB,2026-11-02,50\n"));
        assertEquals(List.of("A,100,2026-11-02,on", "B,50,2026-11-02,on"), known(p));
        assertEquals(List.of("POSITION,2,false,1,0,1,0"), p.load(null, "POSITION", header + "A,2026-11-03,100\n"));
        assertEquals(List.of("A,100,2026-11-02,on", "B,50,2026-11-02,2026-11-03"), known(p));
        p.load(null, "POSITION", header + "A,2026-11-02,120\nB,2026-11-02,50\n");
        assertEquals(List.of("A,120,2026-11-02,2026-11-03", "A,100,2026-11-03,on", "B,50,2026-11-02,2026-11-03"), known(p));
        String none = refused(p, header);
        assertTrue(none.contains("is empty, and only its rows say its day (AS_OF)"), none);
        assertEquals(3, known(p).size());
    }

    /** An empty Monday, a full Tuesday, an empty Wednesday, and Tuesday's bytes again on Thursday, none with an id. */
    @Test
    void aDayWithNothingInItLandsAsAnyOther() throws Exception {
        HistoryLoads.Project p = of("", "Snapshot", "batchAttributesType=t::Info businessTemporalField=businessDate",
                "[ POSITION( ID: Varchar(8)[1], QTY: Int ) pk=[ ID ]; ]",
                "###Pure\nClass t::Info { businessDate: StrictDate[1]; note: String[0..1]; }\n");
        String header = "ID,QTY\n";
        String full = header + "a,100\n";
        String empty = assertThrows(RuntimeException.class, () -> said(p, "2026-11-02", null, header)).getMessage();
        assertTrue(empty.contains("is empty: say that it may be"), empty);
        assertEquals(List.of("POSITION,1,false,0,0,0,0"), mayBeEmpty(p, "2026-11-02", header));
        assertEquals(List.of("POSITION,2,false,1,1,0,0"), said(p, "2026-11-03", null, full));
        assertEquals(List.of("POSITION,3,false,0,0,1,0"), mayBeEmpty(p, "2026-11-04", header));
        assertEquals(List.of("POSITION,4,false,1,1,0,0"), said(p, "2026-11-05", null, full));
        assertEquals(List.of("a,100,2026-11-03,2026-11-04", "a,100,2026-11-05,on"), known(p));
        assertEquals(List.of("POSITION,1,true,0,0,0,0"), mayBeEmpty(p, "2026-11-02", header), "Monday's again");
        assertEquals(List.of("POSITION,3,true,0,0,1,0"), mayBeEmpty(p, "2026-11-04", header), "Wednesday's again");
        said(p, "2026-11-02", null, header + "a,7\n");
        assertEquals(List.of("a,7,2026-11-02,2026-11-03", "a,100,2026-11-03,2026-11-04", "a,100,2026-11-05,on"), known(p));
        String old = assertThrows(RuntimeException.class, () -> mayBeEmpty(p, "2026-11-02", header)).getMessage();
        assertTrue(old.contains("landed before, and its rows or how it is read have changed since"), old);
    }

    private static List<String> mayBeEmpty(HistoryLoads.Project p, String day, String rows) throws Exception {
        return p.sayingOf("POSITION", "{\"businessDate\": \"" + day + "\"}", null, rows, "POSITION");
    }

    /** The least share to keep is asked of what was known of the file's day, not of any other. */
    @Test
    void theLeastShareToKeepIsAskedOfTheFilesDay() throws Exception {
        HistoryLoads.Project p = of("{ lake::landing.keepAtLeast = '50%' } ", "Snapshot", "businessTemporalField=AS_OF", POSITION,
                HistoryLoads.LANDING);
        String header = "ID,AS_OF,QTY\n";
        p.load(null, "POSITION", header + "A,2026-11-02,1\nB,2026-11-02,1\n");
        p.load(null, "POSITION", header + "A,2026-11-03,1\nB,2026-11-03,1\nC,2026-11-03,1\nD,2026-11-03,1\nE,2026-11-03,1\n");
        String small = refused(p, header + "A,2026-11-04,1\nB,2026-11-04,1\n");
        assertTrue(small.contains("would leave 2 of the 5 rows"), small);
        p.load(null, "POSITION", header + "A,2026-11-02,2\n");
        assertEquals(List.of("A,2,2026-11-02,2026-11-03", "A,1,2026-11-03,on", "B,1,2026-11-03,on"), known(p).subList(0, 3));
    }

    /** Of whole timelines it is asked of the periods they leave, which are fewer than the file's rows where days are
     *  joined. */
    @Test
    void theLeastShareToKeepIsAskedOfThePeriodsLeft() throws Exception {
        HistoryLoads.Project p = of("{ lake::landing.keepAtLeast = '50%' } ", "TemporalSnapshot",
                "businessTemporalField=AS_OF coalesceTimelineMode=CoalesceTimeline", POSITION, HistoryLoads.LANDING);
        StringBuilder all = new StringBuilder("ID,AS_OF,QTY\n");
        StringBuilder one = new StringBuilder(all);
        for (int d = 0; d < 4; d++) {
            one.append("a,").append(day(d)).append(",1\n");
            for (String key : List.of("a", "b", "c", "d")) {
                all.append(key).append(',').append(day(d)).append(",1\n");
            }
        }
        p.load(null, "POSITION", all.toString());
        assertEquals(4, known(p).size());
        String small = refused(p, one.toString());
        assertTrue(small.contains("would leave 1 of the 4 rows"), small);
        assertEquals(4, known(p).size());
    }

    /** What was last said of each day of a partition: every key that holds then, with its value. */
    private static final class Days {
        private final Map<String, TreeMap<Integer, TreeMap<String, Integer>>> of = new TreeMap<>();

        List<String> periods(boolean joined) {
            List<String> all = new ArrayList<>();
            of.values().forEach(days -> days.forEach((day, holds) -> holds.forEach((key, value) -> {
                Map.Entry<Integer, TreeMap<String, Integer>> before = days.lowerEntry(day);
                if (joined && before != null && value.equals(before.getValue().get(key))) {
                    return;
                }
                Integer next = days.higherKey(day);
                while (joined && next != null && value.equals(days.get(next).get(key))) {
                    next = days.higherKey(next);
                }
                all.add(key + "," + written(value) + "," + day(day) + "," + (next == null ? "on" : day(next)));
            })));
            all.sort(null);
            return all;
        }
    }

    private void filesOfDaysInAnyOrder(boolean joined, boolean parted, int seed) throws Exception {
        Random random = new Random(seed);
        for (int run = 0; run < (on.batchesOfARun() < 8 ? 1 : 2); run++) {
            HistoryLoads.Project p = of("", "Snapshot", "businessTemporalField=AS_OF"
                    + (joined ? "" : " coalesceTimelineMode=NonCoalesceTimeline"), PARTED.replace("PARTITION", parted
                            ? "ingestPartitionColumns=[ P ]" : ""), "");
            Days said = new Days();
            List<List<String>> was = new ArrayList<>();
            StringBuilder told = new StringBuilder();
            for (int batch = 1; batch <= on.batchesOfARun(); batch++) {
                StringBuilder file = new StringBuilder("P,ID,AS_OF,QTY\n");
                for (int i = 0; i < 1 + random.nextInt(2); i++) {
                    int day = random.nextInt(6);
                    String part = random.nextBoolean() ? "x" : "y";
                    TreeMap<Integer, TreeMap<String, Integer>> days = said.of.computeIfAbsent(parted ? part : "", k -> new TreeMap<>());
                    if (i == 1 && file.indexOf(day(day)) > 0) {
                        continue;
                    }
                    TreeMap<String, Integer> holds = new TreeMap<>();
                    for (String key : List.of(part + "a", part + "b", part + "c")) {
                        if (random.nextInt(3) > 0 || holds.isEmpty() && key.endsWith("c")) {
                            holds.put(key, 1 + random.nextInt(3));
                        }
                    }
                    days.put(day, holds);
                    holds.forEach((key, value) -> file.append(part).append(',').append(key).append(',').append(day(day)).append(
                            ',').append(written(value)).append('\n'));
                }
                told.append(file);
                landsAs(p, "r" + batch, file.toString(), said.periods(joined), was, told + "of seed " + seed);
            }
            asKnownThen(p, was);
        }
    }

    private static final String PARTED = "[ POSITION( P: Varchar(8)[1], ID: Varchar(8)[1], AS_OF: StrictDate[1], QTY: Int )"
            + " pk=[ P, ID ] PARTITION; ]";

    /** {@code file} leaves {@code periods}, and landed again under another id adds and closes none. */
    private static void landsAs(HistoryLoads.Project p, String id, String file, List<String> periods, List<List<String>> was,
            String told) throws Exception {
        p.load(id, "POSITION", file);
        List<String> now = known(p).stream().sorted().toList();
        assertEquals(periods, now, told);
        String rows = "SELECT count(*), max(lake_in_id), count(CASE WHEN lake_out_id = 999999999 THEN 1 END) FROM position";
        List<String> before = p.rows(rows);
        p.load(id + "-again", "POSITION", file);
        assertEquals(before, p.rows(rows), "said again, " + told);
        was.add(now);
        was.add(now);
    }

    private static void asKnownThen(HistoryLoads.Project p, List<List<String>> was) throws Exception {
        for (int batch = 1; batch <= was.size(); batch += 3) {
            assertEquals(was.get(batch - 1), days(p.query(PERIODS.replace("->latest()", "->forVectorJSON('{\"t__Feed\":"
                    + " {\"batchId\": " + batch + "}}')"))).stream().sorted().toList(), "as known at batch " + batch);
        }
    }

    @Test
    void filesOfDaysInAnyOrderLeaveWhatWasLastSaidOfEachDay() throws Exception {
        filesOfDaysInAnyOrder(true, false, 3);
        filesOfDaysInAnyOrder(true, true, 4);
        filesOfDaysInAnyOrder(false, true, 5);
    }

    // ---- everything, on every day

    /** A file of whole timelines is all there is of each partition it has a row of, or of the table. */
    private void wholeTimelines(String dates, boolean joined, boolean parted, int seed) throws Exception {
        Random random = new Random(seed);
        boolean written = !dates.startsWith("business");
        HistoryLoads.Project p = of("", "TemporalSnapshot", dates, PARTED.replace("PARTITION", parted
                ? "ingestPartitionColumns=[ P ]" : "").replace("AS_OF: StrictDate[1]", written
                        ? "AS_OF: StrictDate[1], UNTIL: StrictDate" : "AS_OF: StrictDate[1]"), "");
        Map<String, List<String>> kept = new TreeMap<>();
        List<List<String>> was = new ArrayList<>();
        StringBuilder told = new StringBuilder();
        for (int batch = 1; batch <= on.batchesOfARun(); batch++) {
            StringBuilder file = new StringBuilder(written ? "P,ID,AS_OF,UNTIL,QTY\n" : "P,ID,AS_OF,QTY\n");
            if (!parted) {
                kept.clear();
            }
            for (String part : random.nextInt(3) == 0 ? List.of("x", "y") : List.of(random.nextBoolean() ? "x" : "y")) {
                List<String> its = new ArrayList<>();
                for (String key : List.of(part + "a", part + "b")) {
                    TreeMap<Integer, Integer> starts = new TreeMap<>();
                    for (int i = 0; i < (key.endsWith("a") ? 1 : 0) + random.nextInt(3); i++) {
                        starts.put(random.nextInt(6), 1 + random.nextInt(3));
                    }
                    Integer last = null;
                    for (Map.Entry<Integer, Integer> e : starts.entrySet()) {
                        Integer next = starts.higherKey(e.getKey());
                        boolean open = written && random.nextInt(3) == 0;
                        Integer until = open && next == null ? null : written ? Integer.valueOf(e.getKey() + 1) : next;
                        file.append(part).append(',').append(key).append(',').append(day(e.getKey()));
                        if (written) {
                            file.append(',').append(until == null ? "" : day(until));
                        }
                        file.append(',').append(written(e.getValue())).append('\n');
                        if (!joined || !e.getValue().equals(last)) {
                            while (joined && until != null && e.getValue().equals(starts.get(until))) {
                                until = starts.higherKey(until);
                            }
                            its.add(key + "," + written(e.getValue()) + "," + day(e.getKey()) + "," + (until == null ? "on" : day(until)));
                        }
                        last = e.getValue();
                    }
                }
                kept.put(part, its);
            }
            told.append(file);
            landsAs(p, "r" + batch, file.toString(), kept.values().stream().flatMap(List::stream).sorted().toList(), was,
                    told + "of seed " + seed);
        }
        asKnownThen(p, was);
    }

    @Test
    void aFileOfWholeTimelinesIsAllThereIs() throws Exception {
        wholeTimelines("businessTemporalField=AS_OF", false, true, 6);
        wholeTimelines("businessTemporalField=AS_OF coalesceTimelineMode=CoalesceTimeline", true, false, 7);
        wholeTimelines("temporalPassThrough=TemporalPassThrough(lakeFrom='AS_OF', lakeThru='UNTIL')", false, true, 8);
        HistoryLoads.Project p = of("", "TemporalSnapshot", "businessTemporalField=AS_OF", POSITION, "");
        String file = "ID,AS_OF,QTY\na,2026-11-01,100\na,2026-11-05,120\n";
        assertEquals(List.of("POSITION,1,false,2,2,0,0"), p.load(null, "POSITION", file));
        assertEquals(List.of("POSITION,2,false,1,1,0,2"), p.load(null, "POSITION", "ID,AS_OF,QTY\nb,2026-11-03,5\n"));
        String old = refused(p, file);
        assertTrue(old.contains("landed before, and its rows or how it is read have changed since"), old);
        assertTrue(refused(p, "ID,AS_OF,QTY\n").contains("is empty: say that it may be"));
    }

    // ---- materialized views

    /** A view of a dataset's periods holds what the dataset holds, whether its rows give one date or both, and so does one
     *  that reads the news alone as it comes in. */
    @Test
    void aViewKeepsThePeriodsOfWhatItReads() throws Exception {
        HistoryLoads.Project p = on.new Project(on.database(), List.of(
                new Declared("t::Feed", "Delta<" + HEADED + "> businessTemporalField=AS_OF" + MODE, POSITION),
                new Declared("t::Log", "Delta<" + HEADED + "> writeMode=AppendOnly",
                        "[ NEWS( ID: Varchar(8)[1], AS_OF: StrictDate[1], QTY: Int ); ]"),
                new Declared("t::Views", MODE.strip(), "[ ONE( |#I{t::Feed.POSITION}#->latest()->project(~[ID: x|$x.ID, SINCE:"
                        + " x|$x.LAKE_FROM, QTY: x|$x.QTY]) ) pk=[ ID ] businessTemporalField=SINCE;"
                        + " TWO( |#I{t::Feed.POSITION}#->latest()->project(~[ID: x|$x.ID, SINCE: x|$x.LAKE_FROM, UNTIL:"
                        + " x|$x.LAKE_THRU, QTY: x|$x.QTY]) ) pk=[ ID ] temporalPassThrough=TemporalPassThrough("
                        + "lakeFrom='SINCE', lakeThru='UNTIL') writeMode=BatchMilestonedBusinessTemporal;"
                        + " NEW( |#I{t::Log.NEWS|incoming}#->select(~[ID, AS_OF, QTY]) ) pk=[ ID, AS_OF ]"
                        + " businessTemporalField=AS_OF; ]")), "");
        Random random = new Random(9);
        for (int batch = 1; batch <= on.batchesOfARun(); batch++) {
            Map<String, Integer> news = new LinkedHashMap<>();
            for (int i = 0; i < 1 + random.nextInt(4); i++) {
                news.put((random.nextBoolean() ? "a," : "b,") + day(random.nextInt(8)), random.nextInt(4));
            }
            StringBuilder file = new StringBuilder("ID,AS_OF,QTY\n");
            news.forEach((at, value) -> file.append(at).append(',').append(value).append('\n'));
            p.load("r" + batch, "POSITION", file.toString());
            p.loadOf("t::Log", "NEWS", file.toString());
            p.refresh("t::Views");
            List<String> now = known(p);
            for (String view : List.of("ONE", "TWO", "NEW")) {
                assertEquals(now, days(p.query(PERIODS.replace("t::Feed.POSITION", "t::Views." + view))), view + " after "
                        + file);
            }
            assertTrue(p.refresh("t::Views").stream().allMatch(l -> l.split(",")[2].equals("true")), "nothing new");
        }
        for (String day : List.of("%" + day(5), "%latest")) {
            String asked = "#->asOf(" + day + ")->sort([~ID->ascending()])->select(~[ID, QTY])";
            List<String> holds = p.query("|#I{t::Feed.POSITION}" + asked);
            assertTrue(holds.size() > 1, day);
            for (String view : List.of("ONE", "TWO", "NEW")) {
                assertEquals(holds, p.query("|#I{t::Views." + view + "}" + asked), view + " at " + day);
            }
        }
    }

    /** A class over a view is asked with its dates as one over what the view reads, a link to it of each row's own day too. */
    @Test
    void aClassOverAViewIsAskedWithItsDates() throws Exception {
        String relation = "meta::pure::metamodel::relation::Relation<Any>[1]";
        StringBuilder mappings = new StringBuilder("###Mapping\n");
        for (String over : List.of("Direct", "View")) {
            mappings.append("""
                    Mapping t::Over%1$s
                    (
                      *t::True[true]: Relation { ~func t::rows%1$s():Relation<Any>[1] id: ID, qty: QTY }
                      *t::Known[known]: Relation { ~func t::rows%1$s():Relation<Any>[1] id: ID, qty: QTY }
                      *t::Both[both]: Relation { ~func t::rows%1$s():Relation<Any>[1] id: ID, qty: QTY }
                      *t::Trade[trade]: Relation { ~func t::trades():Relation<Any>[1] id: ID, pos: POS, day: DAY }
                      t::TradeTrue: XStore { is[trade, true]: $this.pos == $that.id }
                      t::TradeBoth: XStore { both[trade, both]: $this.pos == $that.id }
                    )
                    """.formatted(over));
        }
        HistoryLoads.Project p = on.new Project(on.database(), List.of(
                new Declared("t::Feed", "Delta<" + HEADED + "> businessTemporalField=AS_OF deleteIndicator=DeleteIndicator("
                        + "deleteField='GONE', deleteValues=['Y'])" + MODE, POSITION),
                new Declared("t::Log", "Delta<" + HEADED + "> writeMode=AppendOnly",
                        "[ TRADE( ID: Varchar(8)[1], POS: Varchar(8)[1], DAY: StrictDate[1] ); ]"),
                new Declared("t::Views", MODE.strip(), "[ BOTH( |#I{t::Feed.POSITION}#->latest()->project(~[ID: x|$x.ID, SINCE:"
                        + " x|$x.LAKE_FROM, UNTIL: x|$x.LAKE_THRU, QTY: x|$x.QTY]) ) pk=[ ID ]"
                        + " temporalPassThrough=TemporalPassThrough(lakeFrom='SINCE', lakeThru='UNTIL')" + MODE + "; ]")), """
                ###Pure
                Class <<temporal.businesstemporal>> t::True { id: String[1]; qty: Integer[0..1]; }
                Class <<temporal.processingtemporal>> t::Known { id: String[1]; qty: Integer[0..1]; }
                Class <<temporal.bitemporal>> t::Both { id: String[1]; qty: Integer[0..1]; }
                Class t::Trade { id: String[1]; pos: String[1]; day: StrictDate[1]; }
                Association t::TradeTrue { is: t::True[0..1]; of: t::Trade[*]; }
                Association t::TradeBoth { both: t::Both[0..1]; its: t::Trade[*]; }
                ###Relational
                Database t::Lake ( include Ingest t::Feed include Ingest t::Log include Ingest t::Views )
                ###Runtime
                Runtime t::RT { mappings: [ t::OverView ]; connections: [ t::Lake: [ c: t::History ] ]; }
                ###Pure
                function t::rowsDirect(): RELATION { #I{t::Feed.POSITION}# }
                function t::rowsView(): RELATION { #I{t::Views.BOTH}# }
                function t::trades(): RELATION { #I{t::Log.TRADE}# }
                """.replace("RELATION", relation) + mappings);
        String header = "ID,AS_OF,QTY,GONE\n";
        List<String> files = List.of("a,2026-11-01,100,N\nb,2026-11-03,10,N\n", "a,2026-12-01,150,N\nb,2026-11-20,,Y\n",
                "a,2026-11-15,120,N\n");
        List<String> times = List.of("2026-11-02 09:00:00", "2026-11-20 00:00:00", "2026-12-05 09:00:00");
        for (int i = 1; i <= files.size(); i++) {
            p.load(null, "POSITION", header + files.get(i - 1));
            p.refresh("t::Views");
            for (String table : List.of("position", "both")) {
                p.change("UPDATE batch_metadata SET batch_end_ts_utc = TIMESTAMP '" + times.get(i - 1) + "' WHERE table_name = '"
                        + p.recorded(table) + "' AND table_batch_id = " + i);
            }
        }
        p.loadOf("t::Log", "TRADE", "ID,POS,DAY\nt1,a,2026-11-25\nt2,a,2026-12-02\nt3,b,2026-11-21\nt4,b,2026-11-04\n");
        String its = "->project(~[id: x|$x.id, qty: x|$x.qty])";
        List<String> asked = new ArrayList<>(List.of("t::True.allVersions()" + its, "t::True.all(%2026-11-10, %2026-11-20)" + its,
                "t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.is($x.day).qty])",
                "t::Trade.all()->filter(x|$x.is($x.day).qty > 110)->project(~[id: x|$x.id])",
                "t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.both(%latest, $x.day).qty])",
                "t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.both(%2026-12-01, $x.day).qty])",
                "t::Trade.all()->project(~[id: x|$x.id, qty: x|$x.is(%2026-11-25).qty])",
                "t::Known.all(%2026-12-01)" + its, "t::Known.all(%latest)" + its,
                "t::True.all(%2026-11-25)->project(~[id: x|$x.id, day: x|$x.businessDate, from: x|$x.milestoning.from])"));
        for (String day : List.of("%2026-11-01", "%2026-11-04", "%2026-11-25", "%2026-12-02", "%latest")) {
            asked.add("t::True.all(" + day + ")" + its);
            asked.add("t::Both.all(%latest, " + day + ")" + its);
            asked.add("t::Both.all(%2026-12-01, " + day + ")" + its);
        }
        List<String> wrong = new ArrayList<>();
        for (String q : asked) {
            List<String> direct = answered(p, q, "t::OverDirect", "t::Deployed");
            List<String> view = answered(p, q, "t::OverView", "t::Deployed");
            if (!direct.equals(view) || direct.toString().contains("refused")) {
                wrong.add(q + "\n  over the dataset: " + direct + "\n  over the view: " + view);
            }
        }
        assertEquals("", String.join("\n", wrong));
        assertEquals(List.of("a,120", "id,qty"), answered(p, "t::Both.all(%latest, %2026-11-25)" + its, "t::OverView",
                "t::Deployed"), "and not both wrong alike");
    }

    /** A view that names the start alone goes on with what it reads as ended, since nothing its rows say tells of the end;
     *  one that names both dates ends it. */
    @Test
    void aViewOfStartsAloneDoesNotKnowOfAnEnd() throws Exception {
        String rows = "|#I{t::Feed.POSITION}#->latest()->project(~[ID: x|$x.ID, SINCE: x|$x.LAKE_FROM, UNTIL: x|$x.LAKE_THRU,"
                + " QTY: x|$x.QTY])";
        HistoryLoads.Project p = on.new Project(on.database(), List.of(
                new Declared("t::Feed", "Delta<" + HEADED + "> businessTemporalField=AS_OF deleteIndicator=DeleteIndicator("
                        + "deleteField='GONE', deleteValues=['Y'])" + MODE, POSITION),
                new Declared("t::Views", MODE.strip(), "[ STARTS( " + rows + "->select(~[ID, SINCE, QTY]) ) pk=[ ID ]"
                        + " businessTemporalField=SINCE; BOTH( " + rows + " ) pk=[ ID ] temporalPassThrough=TemporalPassThrough("
                        + "lakeFrom='SINCE', lakeThru='UNTIL')" + MODE + "; ]")), "");
        p.load(null, "POSITION", "ID,AS_OF,QTY,GONE\na,2026-11-01,100,N\n");
        p.refresh("t::Views");
        p.load(null, "POSITION", "ID,AS_OF,QTY,GONE\na,2026-11-05,,Y\n");
        p.refresh("t::Views");
        List<String> ended = List.of("a,100,2026-11-01,2026-11-05");
        assertEquals(ended, known(p));
        assertEquals(ended, days(p.query(PERIODS.replace("t::Feed.POSITION", "t::Views.BOTH"))));
        assertEquals(List.of("a,100,2026-11-01,on"), days(p.query(PERIODS.replace("t::Feed.POSITION", "t::Views.STARTS"))));
    }
}
