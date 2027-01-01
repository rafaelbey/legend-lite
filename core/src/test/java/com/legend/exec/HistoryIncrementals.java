// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.error.DataError;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.IntStream;

import static com.legend.exec.HistorySnapshots.COLUMNS;
import static com.legend.exec.HistorySnapshots.OPEN;
import static com.legend.exec.HistorySnapshots.PARTITIONED;
import static com.legend.exec.HistorySnapshots.refusesTheOld;
import static com.legend.exec.HistorySnapshots.sorted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What changed in a dataset delivered each time, on the history target {@link HistoryLoads} runs on: a version is closed
 *  where a delta has another of its key or marks it deleted, and no other key is touched. */
abstract class HistoryIncrementals {

    private static final String DELETES = " deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y', 'y'])";

    private final HistoryLoads on;

    HistoryIncrementals(HistoryLoads on) {
        this.on = on;
    }

    private HistoryLoads.Project project(String deletes, String datasets) throws Exception {
        return project(on.database(), deletes, datasets);
    }

    private HistoryLoads.Project project(HistoryLoads.Db database, String deletes, String datasets) {
        return on.new Project(database, "t::Delta", "Delta<" + HistoryLoads.HEADED + ">" + deletes + " writeMode=BatchMilestoned", datasets, "");
    }

    /** legend-engine's own cases, its loader's {@code UnitemporalDeltaWithBatchIdTest}: the rows and counts it expects,
     *  every column but the digest its files carry. Its third delivery is empty. */
    @Test
    void legendEnginesIncrementalCases() throws Exception {
        String dataset = "[ main( ID: Int[1], NAME: Varchar(64)[1], INCOME: BigInt, START_TIME: Timestamp[1], EXPIRY_DATE:"
                + " StrictDate ) pk=[ ID, START_TIME ]; ]";
        String header = "ID,NAME,INCOME,START_TIME,EXPIRY_DATE";
        Path cases = Runfile.property("legend.engine.incrementals");
        HistorySnapshots.legendEngines(project("", dataset), cases, "without_delete_ind", header, "", "3,3,0,0", "3,1,1,0",
                "0,0,0,0");
        HistorySnapshots.legendEngines(project(" deleteIndicator=DeleteIndicator(deleteField='delete_indicator',"
                + " deleteValues=['yes', '1', 'true'])", dataset), cases, "with_delete_ind", header, ",delete_indicator",
                "4,4,0,0", "5,1,1,2", "0,0,0,0");
    }

    // ---- what a delta leaves

    private static final String MARKED = COLUMNS.replace(" )", ", GONE: Varchar(1) )");

    /** Random deltas of one dataset, their deletes marked in a column it declares and in a field it does not. After each its
     *  open rows are what the deltas so far say, and what a tab keeps of them, its counts what they changed, and a row
     *  that is as it was keeps its version; at the end each batch still reads back as it was. */
    @Test
    void eachBatchReadsBackAsItWas() throws Exception {
        HistoryLoads.Db database = on.database();
        // the last kept sorted by a column that changes, before one of its key
        String all = "[ DECLARED" + MARKED + "; PARTS" + MARKED + PARTITIONED + "; UNDECLARED" + COLUMNS
                + " storageLayoutClusterColumns=[ NAME, P ]; ]";
        HistoryLoads.Project p = project(database, DELETES, all);
        List<String> datasets = List.of("DECLARED", "PARTS", "UNDECLARED");
        HistorySnapshots.Tab tab = new HistorySnapshots.Tab(project(database.alone(), DELETES, all), "t::Delta",
                datasets.subList(0, 2), on.dir.resolve("tab.csv"), ", 'GONE': 'VARCHAR'");
        Random random = new Random(20261223);
        Map<String, Map<String, String>> open = new TreeMap<>();
        Map<String, Integer> versions = new TreeMap<>();
        datasets.forEach(d -> open.put(d, new TreeMap<>()));
        List<Map<String, List<String>>> was = new ArrayList<>();
        int delivered = 0;
        int ended = 0;
        for (int batch = 1; batch <= on.sent(12); batch++) {
            Map<String, String> delta = delta(random);
            delivered += delta.size();
            String file = HistorySnapshots.csv(",GONE", delta);
            List<String> delivery = new ArrayList<>();
            List<String> said = new ArrayList<>();
            for (String d : datasets) {
                delivery.addAll(List.of(d, file));
                int[] changed = apply(delta, open.get(d), d.equals("UNDECLARED"));
                said.add(d + "," + batch + ",false," + delta.size() + "," + changed[0] + "," + changed[1] + "," + changed[2]);
                versions.merge(d, changed[0] + changed[1], Integer::sum);
                ended += changed[2];
            }
            assertEquals(said, p.load("batch " + batch, delivery.toArray(String[]::new)));
            Map<String, List<String>> now = new TreeMap<>();
            for (String d : datasets) {
                now.put(d, sorted(p.rows(rows(d, OPEN))));
                assertEquals(open.get(d).values().stream().sorted().toList(), now.get(d), d + " after batch " + batch);
                if (!d.equals("UNDECLARED")) {
                    tab.land(d, file);
                    assertEquals(now.get(d), sorted(tab.rows(rows(d, OPEN))), d + " in a tab, batch " + batch);
                }
            }
            was.add(now);
        }
        for (String d : datasets) {
            for (int batch = 1; batch <= was.size(); batch++) {
                assertEquals(was.get(batch - 1).get(d), sorted(p.rows(rows(d, "lake_in_id <= " + batch
                        + " AND lake_out_id >= " + batch))), d + " at batch " + batch);
            }
            assertEquals(List.of(String.valueOf(versions.get(d))), p.rows("SELECT count(*) FROM " + d));
        }
        assertTrue(ended > 0 && versions.get("UNDECLARED") + ended / 3 < delivered, ended + " ended of " + delivered + ", "
                + versions);
        tab.close();
    }

    private static String rows(String dataset, String where) {
        return HistorySnapshots.rows(dataset, dataset.equals("UNDECLARED") ? "" : ", gone", where);
    }

    /** Some keys, each with a row that is marked deleted now and then. */
    private static Map<String, String> delta(Random random) {
        Map<String, String> rows = new TreeMap<>();
        for (int partition = 1; partition <= 3; partition++) {
            for (String id : List.of("a", "b", "c", "d")) {
                if (random.nextBoolean()) {
                    rows.put(partition + id, HistorySnapshots.row(random, partition, id) + "," + List.of("null", "null",
                            "null", "N", "Y", "y").get(random.nextInt(6)));
                }
            }
        }
        return rows;
    }

    /** {@code delta} put into the {@code open} rows, without its mark where {@code bare}: how many it adds, changes and
     *  ends. */
    private static int[] apply(Map<String, String> delta, Map<String, String> open, boolean bare) {
        int[] changed = new int[3];
        delta.forEach((key, marked) -> {
            String row = bare ? marked.substring(0, marked.lastIndexOf(',')) : marked;
            if (marked.toUpperCase(java.util.Locale.ROOT).endsWith(",Y")) {
                changed[2] += open.remove(key) == null ? 0 : 1;
            } else {
                String before = open.put(key, row);
                changed[before == null ? 0 : 1] += row.equals(before) ? 0 : 1;
            }
        });
        return changed;
    }

    /** Several deltas at once, the first ever among them: each changes what the one that landed before it left. */
    @Test
    void deltasAtOnceFollowOneAnother() throws Exception {
        if (!on.landsAtOnce()) {
            return;
        }
        HistoryLoads.Project p = project("", "[ T( ID: BigInt[1], N: BigInt ) pk=[ ID ]; ]");
        List<HistoryLoads.Planned> loads = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            loads.add(p.planned(null, "T", "ID,N\n0," + i + "\n" + i + "," + i + "\n"));
        }
        int landed = HistoryLoads.together(loads).size();
        on.landed(landed);
        assertEquals(IntStream.rangeClosed(1, landed).mapToObj(b -> b + "," + (b < landed ? b : 999999999)).toList(),
                p.rows("SELECT lake_in_id, lake_out_id FROM t WHERE id = 0 ORDER BY lake_in_id"));
        assertEquals(IntStream.rangeClosed(1, landed).mapToObj(b -> b + ",999999999,1").toList(), p.rows("SELECT o.lake_in_id,"
                + " o.lake_out_id, count(*) FROM t o JOIN t z ON z.id = 0 AND z.n = o.id AND z.lake_in_id = o.lake_in_id"
                + " WHERE o.id > 0 GROUP BY o.lake_in_id, o.lake_out_id ORDER BY 1"));
    }

    /** An ingest may go from snapshots to deltas and back, its table the same. A row no batch compared has no digest, so
     *  the first that does brings it again, once. */
    @Test
    void anIngestMayGoFromSnapshotsToDeltasAndBack() throws Exception {
        HistoryLoads.Db database = on.database();
        String t = "[ T( ID: BigInt[1], NAME: Varchar(9) ) pk=[ ID ]%s; ]";
        String snapshots = "Snapshot<" + HistoryLoads.HEADED + "> writeMode=BatchMilestoned";
        HistoryLoads.Project deltas = project(database, DELETES, t.formatted(""));
        assertEquals(List.of("T,1,false,3,3,0,0"), on.new Project(database, "t::Delta", snapshots, t.formatted(
                " preprocessors=[ OverwriteOnSnapshot ]"), "").load("1", "T", "ID,NAME\n1,a\n2,b\n3,c\n"));
        assertEquals(List.of("T,2,false,3,0,2,1"), deltas.load("2", "T", "ID,NAME,GONE\n1,a,\n2,B,\n3,,Y\n"));
        assertEquals(List.of("T,3,false,2,0,0,0"), deltas.load("3", "T", "ID,NAME,GONE\n1,a,\n2,B,\n"));
        assertEquals(List.of("T,4,false,2,1,0,1"), on.new Project(database, "t::Delta", snapshots, t.formatted(""), "").load(
                "4", "T", "ID,NAME\n1,a\n3,c\n"));
        assertEquals(List.of("1,a,1,1", "1,a,2,999999999", "2,B,2,3", "2,b,1,1", "3,c,1,1", "3,c,4,999999999"), deltas.rows(
                "SELECT id, name, lake_in_id, lake_out_id FROM t").stream().sorted().toList());
    }

    // ---- deletes

    /** A mark is one of the delete values, each read as one of its field's type; a field with no value marks nothing. */
    @Test
    void aMarkIsReadAsTrueOrFalse() throws Exception {
        marksAreReadAs("Boolean", "'Y', 'true'", "true,1,t", "false,0,");
    }

    @Test
    void aMarkIsReadAsAWholeNumber() throws Exception {
        marksAreReadAs("BigInt", "'1', '-01'", "1,-1", "0,11,");
    }

    @Test
    void aMarkIsReadAsAText() throws Exception {
        marksAreReadAs("Varchar(3)", "'Y', 'yes'", "Y,yes", "y,N,");
    }

    /** Of {@code type}, each of {@code marks} is one of {@code values} and none of {@code others} is. */
    private void marksAreReadAs(String type, String values, String marks, String others) throws Exception {
        HistoryLoads.Project p = project(" deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=[" + values + "])",
                "[ T( ID: BigInt[1], GONE: " + type + " ) pk=[ ID ]; ]");
        for (String marking : List.of(marks, others)) {
            String[] each = marking.split(",", -1);
            String keys = "";
            String marked = "";
            for (int i = 0; i < each.length; i++) {
                keys += i + ",\n";
                marked += i + "," + each[i] + "\n";
            }
            p.load("every key, before " + marking, "T", "ID,GONE\n" + keys);
            p.load(marking, "T", "ID,GONE\n" + marked);
            assertEquals(List.of(String.valueOf(marking.equals(marks) ? 0 : each.length)), p.rows("SELECT count(*) FROM t WHERE "
                    + OPEN), marking);
        }
    }

    /** A row marked deleted may bring its key alone; any other brings what its columns require. */
    @Test
    void aRowMarkedDeletedNeedsItsKeyAlone() throws Exception {
        HistoryLoads.Project p = project(DELETES, "[ T( ID: BigInt[1], NAME: Varchar(9)[1] ) pk=[ ID ]; ]");
        p.load(null, "T", "ID,NAME,GONE\n1,a,\n2,b,\n");
        assertEquals(List.of("T,2,false,2,0,0,1"), p.load(null, "T", "ID,NAME,GONE\n1,,Y\n9,,y\n"));
        List<String> landed = p.everything();
        for (String without : List.of("2,,\n", "3,,\n", "1,,N\n", ",,Y\n")) {
            String said = HistoryLoads.refused(without, () -> p.load(null, "T", "ID,NAME,GONE\n4,d,\n" + without));
            assertTrue(said.toUpperCase(java.util.Locale.ROOT).contains(without.startsWith(",") ? "ID" : "NAME"), said);
            assertEquals(landed, p.everything(), without);
        }
        assertEquals(List.of("2,b"), p.rows("SELECT id, name FROM t WHERE " + OPEN));
    }

    /** A field its dataset does not declare is one its files bring, last, and its table has no column for: what it says of
     *  a row it does not mark is no change of that row, as it is where a column keeps it. */
    @Test
    void aFieldNoColumnKeepsIsTheFilesLast() throws Exception {
        String t = "[ T( ID: BigInt[1], N: BigInt%s ) pk=[ ID ]; ]";
        HistoryLoads.Project p = project(DELETES, t.formatted(""));
        p.load(null, "T", "ID,N,GONE\n1,1,\n2,1,N\n");
        assertEquals(List.of("T,2,false,2,0,0,1"), p.load(null, "T", "ID,N,GONE\n1,1,anything\n2,1,Y\n"));
        if (on.readsByName()) {
            assertEquals(List.of("T,3,false,1,0,1,0"), p.load(null, "T", "GONE,ID,N\n,1,2\n"));
            assertEquals(List.of("T,4,false,1,0,1,0"), p.load(null, "T", "ID,N,GONE\n1,1,\n"));
        }
        for (String header : List.of("ID,N", "ID,N,gone")) {
            assertTrue(HistoryLoads.names(HistoryLoads.refused(header, () -> p.load(null, "T", header + "\n7,7"
                    + (header.length() > 4 ? ",7" : "") + "\n")), "T"), header);
        }
        assertEquals(on.readsByName() ? List.of("1,1,1,2", "1,2,3,3", "1,1,4,999999999", "2,1,1,1") : List.of(
                "1,1,1,999999999", "2,1,1,1"), p.rows("SELECT id, n, lake_in_id, lake_out_id FROM t ORDER BY id, lake_in_id"));
        // its own two columns and its history's three
        assertEquals(5, p.rows("SELECT * FROM t").getFirst().split(",").length);
        HistoryLoads.Project declared = project(DELETES, t.formatted(", GONE: String"));
        declared.load(null, "T", "ID,N,GONE\n1,1,\n2,1,N\n");
        assertEquals(List.of("T,2,false,2,0,1,1"), declared.load(null, "T", "ID,N,GONE\n1,1,anything\n2,1,Y\n"));
        assertEquals(List.of("1,1,anything"), declared.rows("SELECT id, n, gone FROM t WHERE " + OPEN));
    }

    /** A document is compared as its database keeps it. Snowflake and Postgres keep what it says, so its members in another
     *  order, or spaces between them, are no change; DuckDB keeps its text, and has no function that puts a document's
     *  members in order without rounding its numbers, so there any other text is a change. A number corrected past the
     *  digits a double keeps is a change, or, where the database keeps a document's numbers as doubles, is refused. An
     *  empty cell is no document, and one that says null is; a text that is none is refused, but for what a database's own
     *  reader takes. */
    @Test
    void aDocumentIsComparedAsItsDatabaseKeepsIt() throws Exception {
        HistoryLoads.Project p = project("", "[ T( ID: BigInt[1], DATA: Variant ) pk=[ ID ]; ]");
        p.load(null, "T", "ID,DATA\n1,\"{\"\"px\"\":2.5,\"\"lots\"\":[1,2]}\"\n2,null\n3,\n4,\"\"\"a\"\"\"\n");
        assertEquals(List.of("T,2,false,4,0," + (on.keepsADocumentsText() ? 2 : 0) + ",0"), p.load(null, "T", "ID,DATA\n"
                + "1,\"{ \"\"lots\"\": [1, 2], \"\"px\"\": 2.5 }\"\n2, null \n3,\n4,\"\"\"a\"\"\"\n"));
        assertEquals(List.of("T,3,false,3,0,3,0"), p.load(null, "T", "ID,DATA\n1,\"{\"\"px\"\":2.5,\"\"lots\"\":[2,1]}\"\n2,\n"
                + "3,null\n"));
        if (on.answersQueries()) {
            assertEquals(List.of("ID,px,first", "1,2.5,2", "2,,", "3,,", "4,,"), p.query("|#I{t::Delta.T}#->latest()->extend(~["
                    + "px:x|$x.DATA->get('px')->to(@Float), first:x|$x.DATA->get('lots')->get(0)->to(@Integer)])->select(~[ID, px,"
                    + " first])->sort(~ID->ascending())"));
        }
        String finer = "ID,DATA\n4,\"{\"\"n\"\":1234567890123456.78}\"\n";
        if (on.keepsADocumentsEveryDigit()) {
            p.load(null, "T", finer);
            assertEquals(List.of("T,5,false,1,0,1,0"), p.load(null, "T", finer.replace(".78", ".79")));
        } else {
            String said = HistoryLoads.refused(finer, () -> p.load(null, "T", finer));
            assertTrue(HistoryLoads.names(said, "T") && said.contains("DATA"), said);
        }
        List<String> landed = p.everything();
        for (String none : List.of("{", "\"{\"\"px\"\":}\"", "nope")) {
            String said = HistoryLoads.refused(none, () -> p.load(null, "T", "ID,DATA\n8,{}\n9," + none + "\n"));
            assertTrue(HistoryLoads.names(said, "T") && said.contains("DATA"), said);
            assertEquals(landed, p.everything(), none);
        }
        int batch = on.keepsADocumentsEveryDigit() ? 5 : 3;
        for (String loose : List.of("\"[1,2,]\"", "\"{\"\"a\"\":NaN}\"", "\"{\"\"a\"\":Infinity}\"")) {
            String file = "ID,DATA\n9," + loose + "\n";
            if (on.takesALooseDocument()) {
                assertEquals(List.of("T," + ++batch + ",false,1," + (batch == 6 ? "1,0" : "0,1") + ",0"), p.load(null, "T", file),
                        loose);
            } else {
                String said = HistoryLoads.refused(loose, () -> p.load(null, "T", file));
                assertTrue(HistoryLoads.names(said, "T") && said.contains("DATA"), said);
                assertEquals(landed, p.everything(), loose);
            }
        }
    }

    // ---- what a delta is refused for, and what it is not

    @Test
    void anEmptyFileOfChangesIsRefusedUnlessItMayBe() throws Exception {
        aFileOfNoRowsIsRefusedUnlessItMayBe("BatchMilestoned", "");
    }

    @Test
    void anEmptyFileOfAddedRowsIsRefusedUnlessItMayBe() throws Exception {
        aFileOfNoRowsIsRefusedUnlessItMayBe("AppendOnly", "");
    }

    @Test
    void anEmptyFileOfRowsAddedInOrderIsRefusedUnlessItMayBe() throws Exception {
        aFileOfNoRowsIsRefusedUnlessItMayBe("AppendOnly", " storageLayoutClusterColumns=[ ID ]");
    }

    /** So is one of JSON lines, of no bytes or of an empty line. */
    @Test
    void anEmptyJsonFileIsRefusedUnlessItMayBe() throws Exception {
        if (!on.readsJson()) {
            return;
        }
        HistoryLoads.Project p = on.new Project(on.database(), "t::Delta", "Delta<JSON> writeMode=BatchMilestoned",
                "[ T( ID: BigInt[1] ) pk=[ ID ]; ]", "");
        p.load(null, "T", "{\"ID\":1}\n");
        for (String none : List.of("", "\n")) {
            assertTrue(HistoryLoads.refused("json", () -> p.load(null, "T", none)).contains(
                    "is empty: say that it may be (\"mayBeEmpty\": [\"T\"])"));
        }
        assertEquals(List.of("T,2,false,0,0,0,0"), p.loadMaybeEmpty(null, "T", ""));
        assertEquals(List.of("1,1,999999999"), p.rows("SELECT id, lake_in_id, lake_out_id FROM t"));
    }

    /** A file of no rows is refused by its name, whatever its rows do to their table and whichever way they reach it, and
     *  the other dataset's do not land; one that may be empty changes nothing, and an ingest may say so for good. */
    private void aFileOfNoRowsIsRefusedUnlessItMayBe(String mode, String order) throws Exception {
        String some = "ID\n1\n";
        String more = "ID\n2\n";
        String none = "ID\n";
        HistoryLoads.Db database = on.database();
        String datasets = "[ T( ID: BigInt[1] ) pk=[ ID ]; U( ID: BigInt[1] ) pk=[ ID ]" + order + "; ]";
        String read = "Delta<" + HistoryLoads.HEADED + "> writeMode=" + mode;
        HistoryLoads.Project p = on.new Project(database, "t::Delta", read, datasets, "");
        String first = HistoryLoads.refused(mode, () -> p.load(null, "T", some, "U", none));
        assertTrue(first.contains("the file 'U-") && first.contains(
                ".csv' is empty: say that it may be (\"mayBeEmpty\": [\"U\"])"), first);
        p.load(null, "T", some, "U", some);
        List<String> kept = p.everything();
        assertTrue(HistoryLoads.refused(mode, () -> p.load(null, "T", none, "U", more)).contains(
                "is empty: say that it may be (\"mayBeEmpty\": [\"T\"])"));
        assertTrue(HistoryLoads.refused(mode, () -> p.load(null, "T", more, "U", "")).contains(
                "is empty: say that it may be (\"mayBeEmpty\": [\"U\"])"), "a file of no bytes has no header to be wrong");
        assertEquals(kept, p.everything(), mode);
        assertEquals(List.of("T,2,false,0,0,0,0", "U,2,false,0,0,0,0"), p.loadMaybeEmpty("none", "T", none, "U", ""));
        assertEquals(List.of("T,2,true,0,0,0,0", "U,2,true,0,0,0,0"), p.load("none", "T", none, "U", ""),
                "one that has landed is not asked again");
        HistoryLoads.Project tagged = on.new Project(database, List.of(new HistoryLoads.Declared(
                "{lake::landing.keepAtLeast = 'U 0%'} ", "t::Delta", read, datasets)), HistoryLoads.LANDING);
        assertEquals(List.of("T,3,false,1,1,0,0", "U,3,false,0,0,0,0"), tagged.load(null, "T", more, "U", none));
        assertTrue(HistoryLoads.refused(mode, () -> tagged.load(null, "T", none, "U", none)).contains("mayBeEmpty\": [\"T\"])"));
        assertEquals(List.of("1", "2"), p.rows("SELECT id FROM t ORDER BY id"), mode);
    }

    // ---- a delivery of several files

    private static final String REGIONS = "ID,DESK,QTY\n";
    private static final String TRADES = "[ T( ID: Varchar(8)[1], DESK: Varchar(8), QTY: BigInt[1] ) pk=[ ID ]%s; ]";

    /** A dataset's files are one batch, however its rows reach its table: its rows are all of theirs, and its record has one
     *  row, which names each. The same files in another order have landed; an earlier one among others is that one still. A
     *  database where lite lands one file at a time refuses several by name. */
    @Test
    void severalFilesAreOneBatch() throws Exception {
        if (!on.cleans()) {
            HistoryLoads.Project p = project("", TRADES.formatted(""));
            String several = HistoryLoads.refused("several", () -> p.load(null, "T", REGIONS + "a,x,1\n", "T", REGIONS + "b,x,1\n"));
            assertTrue(several.contains("a load was given 2 files of T, which lite does not land together on a "), several);
            return;
        }
        String emea = REGIONS + "e1,x,1\ne2,x,2\n";
        String amer = REGIONS + "a1,y,3\n";
        String apac = REGIONS + "p1,z,4\n";
        for (String read : List.of("Delta", "Snapshot", "Delta appended")) {
            boolean appended = read.endsWith("appended");
            HistoryLoads.Project p = on.new Project(on.database(), "t::Delta", read.split(" ")[0] + "<" + HistoryLoads.HEADED
                    + "> writeMode=" + (appended ? "AppendOnly" : "BatchMilestoned"), TRADES.formatted(""), "");
            assertEquals(List.of("T,1,false,4,4,0,0"), p.loadSent(Map.of("T", 4L), null, "T", emea, "T", amer, "T", apac), read);
            assertEquals(List.of("a1,3", "e1,1", "e2,2", "p1,4"), p.rows("SELECT id, qty FROM t ORDER BY id"), read);
            assertEquals(List.of("T,1,true,4,4,0,0"), p.load(null, "T", apac, "T", emea, "T", amer), read);
            assertEquals(List.of("1"), p.rows("SELECT count(*) FROM batch_metadata"), read);
            // a file that landed among others, sent among others again
            String later = REGIONS + "a2,y,9\n";
            if (appended) {
                String twice = HistoryLoads.refused(read, () -> p.load(null, "T", emea, "T", later));
                assertTrue(twice.contains("landed before, and T only grows, so its rows would be there twice: to land it again,"
                        + " give it an id of its own (\"request\")"), twice);
                assertEquals(List.of("T,2,false,3,3,0,0"), p.load("again", "T", emea, "T", later));
                continue;
            }
            p.load(null, "T", REGIONS + "e1,x,7\n", "T", later);
            assertTrue(HistoryLoads.refused(read, () -> p.load(null, "T", emea, "T", REGIONS + "a3,y,5\n")).contains(
                    "landed before, and its rows or how it is read have changed since"), read);
            assertEquals(List.of("e1,7"), p.rows("SELECT id, qty FROM t WHERE lake_out_id = 999999999 AND id = 'e1'"), read);
        }
    }

    /** Nothing of a delivery lands where one of its files is not what it should be, and it is told which. */
    @Test
    void aFileAmongSeveralChangesIsToldFromTheOthers() throws Exception {
        toldFromTheOthers("BatchMilestoned");
    }

    @Test
    void aFileAmongSeveralAppendedIsToldFromTheOthers() throws Exception {
        toldFromTheOthers("AppendOnly");
    }

    private void toldFromTheOthers(String mode) throws Exception {
        if (!on.cleans()) {
            return;
        }
        String emea = REGIONS + "e1,x,1\ne2,x,2\n";
        String amer = REGIONS + "a1,y,3\n";
        HistoryLoads.Project p = on.new Project(on.database(), "t::Delta", "Delta<" + HistoryLoads.HEADED + "> writeMode="
                + mode, TRADES.formatted(""), "");
        p.deploy();
        List<String> none = p.everything();
        String empty = HistoryLoads.refused(mode, () -> p.load(null, "T", emea, "T", REGIONS, "T", amer));
        assertTrue(empty.contains("the file 'T-2.csv' is empty: say that it may be (\"mayBeEmpty\": [\"T\"])"), empty);
        String shared = HistoryLoads.refused(mode, () -> p.load(null, "T", amer, "T", emea, "T", REGIONS + "e2,z,8\n"));
        assertTrue(shared.contains("the files 'T-5.csv' and 'T-6.csv' have rows with the same ID"), shared);
        String own = HistoryLoads.refused(mode, () -> p.load(null, "T", amer, "T", REGIONS + "e1,x,1\ne1,x,2\n"));
        assertTrue(own.contains("the file 'T-8.csv': two of its rows have the same ID"), own);
        String given = HistoryLoads.refused(mode, () -> p.load(null, "T", amer, "T", emea, "T", amer));
        assertTrue(given.contains("the files 'T-9.csv' and 'T-11.csv' of T are the same file: give it once"), given);
        String few = HistoryLoads.refused(mode, () -> p.loadSent(Map.of("T", 240L), null, "T", amer, "T", emea));
        assertTrue(few.contains("the files of T have 3 rows, and 240 were sent"), few);
        String one = HistoryLoads.refused(mode, () -> p.loadSent(Map.of("T", 3L), null, "T", emea));
        assertTrue(one.contains("the files of T have 2 rows, and 3 were sent"), one);
        String bad = HistoryLoads.refused(mode, () -> p.load(null, "T", amer, "T", REGIONS + "e1,x,many\n"));
        assertTrue(bad.contains("T-16.csv"), bad);
        assertEquals(none, p.everything(), mode);
        // two that are rightly empty are the same file, and land
        assertEquals(List.of("T,1,false,1,1,0,0"), p.loadMaybeEmpty(null, "T", REGIONS, "T", amer, "T", REGIONS));
    }

    /** The cleaning settings are of all a delivery's rows: one that is in two of its files is one, and of a key's versions the
     *  highest is taken whichever file has it; two of the same version are told by the files they are in. */
    @Test
    void severalFilesAreCleanedAsOne() throws Exception {
        if (!on.cleans()) {
            return;
        }
        String clean = " preprocessors=[ FilterOutExactDuplicateRecords, TakeMaxVersionFieldRecord(versionField='QTY') ]";
        HistoryLoads.Project p = project("", TRADES.formatted(clean));
        assertEquals(List.of("T,1,false,5,2,0,0"), p.loadSent(Map.of("T", 5L), null, "T", REGIONS + "a,x,1\nb,x,1\n", "T", REGIONS
                + "a,x,3\nb,x,1\n", "T", REGIONS + "a,x,2\n"));
        assertEquals(List.of("a,3", "b,1"), p.rows("SELECT id, qty FROM t ORDER BY id"));
        String same = HistoryLoads.refused("a version", () -> p.load(null, "T", REGIONS + "c,x,4\n", "T", REGIONS + "c,y,4\n"));
        assertTrue(same.contains("the files 'T-4.csv' and 'T-5.csv' have rows with the same ID"), same);
        String own = HistoryLoads.refused("a file's own", () -> p.load(null, "T", REGIONS + "d,x,4\n", "T", REGIONS
                + "c,x,4\nc,y,4\n"));
        assertTrue(own.contains("the file 'T-7.csv': two of its rows have the same ID"), own);
    }

    /** A delta with no id that landed before is that one while the keys it has are as it left them. Once a batch has changed
     *  one, its file does not say whether it comes late or the data has gone back to it. */
    @Test
    void anOldDeltaNeedsAnIdOnceItsKeysHaveChanged() throws Exception {
        HistoryLoads.Project p = project(DELETES, "[ T( ID: BigInt[1], N: BigInt ) pk=[ ID ]; ]");
        String monday = "ID,N,GONE\n1,10,\n2,10,\n";
        String tuesday = "ID,N,GONE\n2,11,\n";
        p.load(null, "T", monday);
        assertEquals(List.of("T,1,true,2,2,0,0"), p.load(null, "T", monday));
        p.load(null, "T", tuesday);
        refusesTheOld("T", p, "T", monday);
        // another key's change is no change of this one's
        p.load(null, "T", "ID,N,GONE\n1,12,\n3,10,\n");
        assertEquals(List.of("T,2,true,1,0,1,0"), p.load(null, "T", tuesday));
        assertEquals(List.of("T,4,false,2,0,2,0"), p.load("Monday's again", "T", monday));
        assertEquals(List.of("T,1,true,2,2,0,0"), p.load(null, "T", monday));
        refusesTheOld("T", p, "T", tuesday);
        assertEquals(List.of("1,10", "2,10", "3,10"), p.rows("SELECT id, n FROM t WHERE " + OPEN + " ORDER BY id"));
    }

    @Test
    void anOldDeleteNeedsAnIdOnceItsKeyIsBack() throws Exception {
        HistoryLoads.Project p = project(DELETES, "[ T( ID: BigInt[1], N: BigInt ) pk=[ ID ]; ]");
        p.load(null, "T", "ID,N,GONE\n1,10,\n2,10,\n");
        String deleted = "ID,N,GONE\n2,,Y\n";
        assertEquals(List.of("T,2,false,1,0,0,1"), p.load(null, "T", deleted));
        assertEquals(List.of("T,2,true,1,0,0,1"), p.load(null, "T", deleted));
        p.load(null, "T", "ID,N,GONE\n2,10,\n");
        refusesTheOld("T", p, "T", deleted);
        assertEquals(List.of("1,10", "2,10"), p.rows("SELECT id, n FROM t WHERE " + OPEN + " ORDER BY id"));
    }

    /** A file with no id that landed before lands nothing, so it is refused where the model read it otherwise then: what marks
     *  a row deleted, how its times are written or what it is the whole of put right, only an id puts its rows right. */
    @Test
    void aFileWhoseDeletesTheModelReadsOtherwiseSinceNeedsAnId() throws Exception {
        eachReadingSinceNeedsAnId(List.of("Delta<" + HistoryLoads.HEADED + ">" + MARK.formatted("Y"), "2,0,0", "1,9", "2,null", "3,null"),
                List.of("Delta<" + HistoryLoads.HEADED + ">" + MARK.formatted("D"), "0,0,1", "2,null", "3,null"),
                List.of("Delta<" + HistoryLoads.HEADED + ">", "1,0,0", "1,9", "2,null", "3,null"));
    }

    @Test
    void aFileTheModelReadsOtherwiseSinceNeedsAnId() throws Exception {
        eachReadingSinceNeedsAnId(List.of("Delta<" + HistoryLoads.HEADED + ">", "2,0,0", "1,9", "2,null", "3,null"),
                List.of("Delta<" + HistoryLoads.headed("CSV(timeZone='America/New_York')") + ">", "0,1,0", "1,14", "2,null", "3,null"),
                // the first again: the last to land read the file otherwise
                List.of("Delta<" + HistoryLoads.HEADED + ">", "0,1,0", "1,9", "2,null", "3,null"));
    }

    /** Laid out otherwise: a header that was read and is now only left out, in a file that then has no quote. */
    @Test
    void aFileTheModelLaysOutOtherwiseSinceNeedsAnId() throws Exception {
        if (!on.leavesOutLines()) {
            return;
        }
        eachReadingSinceNeedsAnId(List.of("Delta<" + HistoryLoads.HEADED + ">", "2,0,0", "1,9", "2,null", "3,null"),
                List.of("Delta<CSV(headerRowsToSkipCount=1)>", "0,0,0", "1,9", "2,null", "3,null"),
                // the first again, said otherwise
                List.of("Delta<CSV(fieldDelimiter=',', headerRowsToSkipCount=1, parseHeader=true, quoteCharacter='\"',"
                        + " escapeCharacter='\"')>", "0,0,0", "1,9", "2,null", "3,null"));
    }

    /** All there is, no longer some keys' rows: that alone is another reading. */
    @Test
    void aFileThatIsAllThereIsSinceNeedsAnId() throws Exception {
        eachReadingSinceNeedsAnId(List.of("Delta<" + HistoryLoads.HEADED + ">", "2,0,0", "1,9", "2,null", "3,null"),
                List.of("Snapshot<" + HistoryLoads.HEADED + ">", "0,0,1", "1,9", "2,null"));
    }

    private static final String MARK = " deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['%s'])";

    /** {@code readings}: how the model reads one file, the counts it then lands with, and the rows it leaves. */
    @SafeVarargs
    private void eachReadingSinceNeedsAnId(List<String>... readings) throws Exception {
        HistoryLoads.Db database = on.database();
        String t = "[ T( ID: BigInt[1], SEEN: Timestamp, GONE: Varchar(1) ) pk=[ ID ]; ]";
        String file = "ID,SEEN,GONE\n1,2026-12-23 09:00:00,D\n2,,\n";
        for (int batch = 1; batch <= readings.length; batch++) {
            List<String> reading = readings[batch - 1];
            HistoryLoads.Project p = on.new Project(database, "t::Delta", reading.get(0) + " writeMode=BatchMilestoned", t, "");
            if (batch == 1) {
                p.load("another file", "T", "ID,SEEN,GONE\n3,,\n");
            } else {
                refusesTheOld("T", p, "T", file);
            }
            assertEquals(List.of("T," + (batch + 1) + ",false,2," + reading.get(1)), p.load(batch == 1 ? null : "read again, "
                    + batch, "T", file));
            assertEquals(List.of("T,2,true,2,2,0,0"), p.load(null, "T", file), reading.get(0));
            assertEquals(reading.subList(2, reading.size()), p.rows("SELECT id, extract(hour FROM seen) FROM t WHERE " + OPEN
                    + " ORDER BY id"), reading.get(0));
        }
    }

    /** What the model says otherwise since that is no other reading of the file asks for no id, nor does a delivery that is
     *  new for another dataset's file: that one lands, and puts the rows right. */
    @Test
    void aFileThatWouldLandAsItIsReadNeedsNone() throws Exception {
        HistoryLoads.Db database = on.database();
        String two = "[ A( ID: BigInt[1], GONE: Varchar(1) ) pk=[ ID ]%1$s; B( ID: BigInt[1], GONE: Varchar(1) ) pk=[ ID ]%1$s; ]";
        String file = "ID,GONE\n1,D\n2,\n";
        String mark = "Delta<" + HistoryLoads.HEADED + "> deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['%s'])"
                + " writeMode=BatchMilestoned";
        on.new Project(database, "t::Two", mark.formatted("Y"), two.formatted(""), "").load(null, "A", file, "B", file);
        HistoryLoads.Project corrected = on.new Project(database, "t::Two", mark.formatted("D"), two.formatted(""), "");
        assertEquals(List.of("A,2,false,2,0,0,1", "B,2,false,0,0,0,0"), corrected.loadMaybeEmpty(null, "A", file, "B",
                "ID,GONE\n"));

        String snapshots = "Snapshot<" + HistoryLoads.HEADED + "> writeMode=BatchMilestoned";
        HistoryLoads.Db again = on.database();
        on.new Project(again, "t::Two", snapshots, two.formatted(""), "").load(null, "A", file, "B", file);
        assertEquals(List.of("A,1,true,2,2,0,0", "B,1,true,2,2,0,0"), on.new Project(again, "t::Two", snapshots, two.formatted(
                " preprocessors=[ OverwriteOnSnapshot ]"), "").load(null, "A", file, "B", file));
    }

    /** Files with no id, most of them sent before: each is refused, or its keys hold just the rows it has. */
    @Test
    void aFileThatIsNotRefusedIsWhatItsKeysHold() throws Exception {
        Random random = new Random(20261224);
        HistoryLoads.Project p = project(DELETES, "[ T" + COLUMNS + PARTITIONED + "; ]");
        List<Map<String, String>> sent = new ArrayList<>();
        Map<String, String> open = new TreeMap<>();
        Map<String, Integer> answers = new TreeMap<>();
        for (int i = 0; i < on.sent(60); i++) {
            Map<String, String> file = i % 3 == 0 ? delta(random) : sent.get(random.nextInt(sent.size()));
            file.keySet().removeIf(k -> file.size() > 3);
            sent.add(file);
            String answer;
            try {
                answer = p.load(null, "T", HistorySnapshots.csv(",GONE", file)).getFirst().split(",")[2];
                apply(file, open, true);
            } catch (DataError e) {
                answer = "refused";
            }
            answers.merge(answer, 1, Integer::sum);
            assertEquals(open.values().stream().sorted().toList(), sorted(p.rows(HistorySnapshots.rows("T", OPEN))), i + ", "
                    + answer);
        }
        assertEquals(List.of("false", "refused", "true"), List.copyOf(answers.keySet()), answers.toString());
    }

    /** A batch that breaks once another dataset's rows are closed and added leaves every row as it was. */
    @Test
    void aDeltaThatBreaksLeavesNothing() throws Exception {
        whatBreaksLeavesNothing("ID,N,GONE\na,1,\na,2,Y\n", "ID,N,GONE\n,1,\n", "ID,N,GONE\na,x,\n", "ID,N\na,1\n", "");
    }

    /** One whose file is a good one, and whose rows no longer are once they meet the table's. */
    @Test
    void aDeltaThatBreaksAsItsRowsChangeLeavesNothing() throws Exception {
        if (!on.undoesABatch()) {
            return;
        }
        whatBreaksLeavesNothing("ID,N,GONE\na,3,\nc,,\n", "ID,N,GONE\na,1,\nb,1,\n");
    }

    private void whatBreaksLeavesNothing(String... broken) throws Exception {
        String columns = "( ID: Varchar(8)[1], N: BigInt[1] ) pk=[ ID ]; ";
        HistoryLoads.Project p = project(DELETES, "[ FIRST" + columns + "SECOND" + columns + "]");
        String first = "ID,N,GONE\na,1,\nb,1,\n";
        p.load(null, "FIRST", first, "SECOND", first);
        p.load(null, "FIRST", first, "SECOND", "ID,N,GONE\na,2,\n");
        List<String> landed = p.everything();
        String changes = "ID,N,GONE\na,2,\nb,,Y\nc,1,\n";
        for (String second : broken) {
            HistoryLoads.refused(second, () -> p.load(null, "FIRST", changes, "SECOND", second));
            assertEquals(landed, p.everything(), second);
        }
        assertEquals(List.of("FIRST,3,false,3,1,1,1", "SECOND,3,false,2,0,1,0"), p.load(null, "FIRST", changes, "SECOND",
                "ID,N,GONE\na,3,\nb,1,\n"));
    }
}
