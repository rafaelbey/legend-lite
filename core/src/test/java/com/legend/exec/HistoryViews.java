// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.error.DataError;
import com.legend.planner.DeploymentCommand;
import com.legend.server.CommandRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Materialized views landed by a refresh, on the history target {@link HistoryLoads} runs on
 *  (docs/designs/2026-12-24-materialized-views-and-availability.md, step 2): a view is a dataset whose rows the
 *  database computes, so a refresh lands what a load of a file of those rows would land. */
abstract class HistoryViews {

    private static final String FEED = "Snapshot<" + HistoryLoads.HEADED + "> writeMode=BatchMilestoned";
    private static final String OVERWRITE = " preprocessors=[ OverwriteOnSnapshot ]";
    private static final String OWN = "->select(~[P, ID, N, NAME, AT, PX])";

    private final HistoryLoads on;

    HistoryViews(HistoryLoads on) {
        this.on = on;
    }

    private HistoryLoads.Project project(String feed, String views) throws Exception {
        return on.new Project(on.database(), List.of(new HistoryLoads.Declared("t::Feed", FEED, feed),
                new HistoryLoads.Declared("t::Views", "", views)), "");
    }

    /** Whether views are landed on this database yet: where they are not, a refresh is refused by name. */
    private boolean lands(HistoryLoads.Project p) {
        return lands(p, "t::Views");
    }

    private boolean lands(HistoryLoads.Project p, String ingest) {
        if (on.landsViews()) {
            return true;
        }
        RuntimeException e = assertThrows(RuntimeException.class, () -> p.refresh(ingest));
        assertTrue(String.valueOf(e.getMessage()).contains("where a refresh does not land views yet"), e.getMessage());
        return false;
    }

    /** A view of a dataset's current rows, declared each way a snapshot's dataset can be, holds after every refresh what
     *  that dataset holds when it is sent the same rows as a file: every version, its digest and its batches, and the
     *  refresh says the counts the load said. */
    @Test
    void aViewLandsWhatAFileOfItsRowsWouldLand() throws Exception {
        String columns = HistorySnapshots.COLUMNS;
        String rows = "|#I{t::Feed.SRC}#->latest()" + OWN;
        List<String> kinds = List.of("COMPARED", "OVERWRITTEN", "PARTS", "PARTS_OVERWRITTEN");
        HistoryLoads.Project p = project("[ SRC" + columns + "; F_COMPARED" + columns + "; F_OVERWRITTEN" + columns + OVERWRITE
                + "; F_PARTS" + columns + HistorySnapshots.PARTITIONED + "; F_PARTS_OVERWRITTEN" + columns
                + HistorySnapshots.PARTITIONED + OVERWRITE + "; ]",
                "[ V_COMPARED( " + rows + " ) pk=[ P, ID ] writeMode=BatchMilestoned;"
                        + " V_OVERWRITTEN( " + rows + " ) pk=[ P, ID ] writeMode=BatchMilestoned" + OVERWRITE + ";"
                        + " V_PARTS( " + rows + " ) pk=[ P, ID ] writeMode=BatchMilestoned" + HistorySnapshots.PARTITIONED + ";"
                        + " V_PARTS_OVERWRITTEN( " + rows + " ) pk=[ P, ID ] writeMode=BatchMilestoned"
                        + HistorySnapshots.PARTITIONED + OVERWRITE + "; ]");
        if (!lands(p)) {
            return;
        }
        Random random = new Random(20261224);
        String[] views = kinds.stream().map(k -> "V_" + k).toArray(String[]::new);
        for (int batch = 1; batch <= on.sent(10); batch++) {
            String file = HistorySnapshots.csv(HistorySnapshots.snapshot(random));
            List<String> delivery = new ArrayList<>(List.of("SRC", file));
            kinds.forEach(k -> delivery.addAll(List.of("F_" + k, file)));
            List<String> loaded = p.loadOf("t::Feed", delivery.toArray(String[]::new));
            List<String> refreshed = p.refresh("t::Views", views);
            for (String kind : kinds) {
                String said = loaded.stream().filter(l -> l.startsWith("F_" + kind + ",")).findFirst().orElseThrow();
                assertEquals(List.of("V_" + said.substring(2) + ",t::Feed " + batch), refreshed.stream().filter(l ->
                        l.startsWith("V_" + kind + ",")).toList(), kind + " at batch " + batch);
                String kept = ", lake_digest, lake_in_id, lake_out_id";
                assertEquals(HistorySnapshots.sorted(p.rows(HistorySnapshots.rows("F_" + kind, kept, "true"))),
                        HistorySnapshots.sorted(p.rows(HistorySnapshots.rows("V_" + kind, kept, "true"))), kind
                                + " after batch " + batch);
            }
        }
    }

    /** The same refresh twice lands once, and is answered with the batch it was; a view's record says the function it was
     *  computed by and the batch read of each ingest; and a view reads another view of its refresh after that one has
     *  landed, whichever the model writes first. */
    @Test
    void aRefreshLandsOnceAndRecordsWhatItRead() throws Exception {
        HistoryLoads.Project p = project("[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]",
                "[ BIG( |#I{t::Views.DOUBLED}#->latest()->filter(r|$r.N2 > 2)->select(~[ID, N2]) ) pk=[ ID ]"
                        + " writeMode=BatchMilestoned;"
                        + " DOUBLED( |#I{t::Feed.T}#->latest()->extend(~N2: r | $r.N->toOne() * 2)->select(~[ID, N2]) )"
                        + " pk=[ ID ] writeMode=BatchMilestoned; ]");
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,N\na,1\nb,2\n");
        assertEquals(List.of("BIG,1,false,1,1,0,0,t::Views 1", "DOUBLED,1,false,2,2,0,0,t::Feed 1"), p.refresh("t::Views"));
        assertEquals(List.of("BIG,1,true,1,1,0,0,t::Views 1", "DOUBLED,1,true,2,2,0,0,t::Feed 1"), p.refresh("t::Views"));
        assertEquals(List.of("t::Feed,1", "t::Views,1"), on.last(p, "t::Feed", "t::Views"));
        p.loadOf("t::Feed", "T", "ID,N\na,1\nb,3\nc,4\n");
        assertEquals(List.of("BIG,2,false,2,1,1,0,t::Views 2", "DOUBLED,2,false,3,1,1,0,t::Feed 2"), p.refresh("t::Views"));
        assertEquals(List.of("a,2,1,999999999", "b,4,1,1", "b,6,2,999999999", "c,8,2,999999999"), p.rows(
                "SELECT id, n2, lake_in_id, lake_out_id FROM doubled ORDER BY id, lake_in_id"));
        assertEquals(List.of("b,4,1,1", "b,6,2,999999999", "c,8,2,999999999"), p.rows(
                "SELECT id, n2, lake_in_id, lake_out_id FROM big ORDER BY id, lake_in_id"));
        // the record: no request, the function by its digest, and the batch read of each ingest
        assertEquals(List.of("big,1,null,64,1,null", "big,2,null,64,2,null", "doubled,1,null,64,null,1",
                "doubled,2,null,64,null,2"), p.rows("SELECT table_name, table_batch_id, ingest_request_id, length("
                        + on.member("batch_source_info", "function") + "), " + on.member("batch_source_info", "read",
                                "t::Views") + ", " + on.member("batch_source_info", "read", "t::Feed")
                        + " FROM batch_metadata WHERE table_name IN ('" + p.recorded("big") + "', '"
                        + p.recorded("doubled") + "') ORDER BY 1, 2"));
        // a view is read as any dataset is: its current rows, its rows as of a batch, the record of its batches
        assertEquals(List.of("ID,N2", "b,6", "c,8"), p.query("|#I{t::Views.BIG}#->latest()->select(~[ID, N2])"
                + "->sort(~ID->ascending())"));
        assertEquals(List.of("ID,N2", "b,4"), p.query("|#I{t::Views.BIG}#" + HistoryLoads.at("t__Views", 1)
                + "->select(~[ID, N2])"));
        assertEquals(List.of("table_batch_id", "1", "2"), p.query("|#I{t::Views.BIG|metadata}#->select(~[table_batch_id])"
                + "->sort(~table_batch_id->ascending())"));
    }

    /** Loads and refreshes begun at once, where a load can land while a refresh runs: each batch of a view holds what
     *  its function answers as of the one batch its record names, no later record names an earlier batch, and a refresh
     *  after them all leaves the view what the dataset holds. */
    @Test
    void refreshesAmongLoadsEachReadOneBatch() throws Exception {
        HistoryLoads.Project p = project("[ T( ID: BigInt[1], N: BigInt[1] ) pk=[ ID ]; ]",
                "[ V( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]");
        if (!lands(p)) {
            return;
        }
        List<HistoryLoads.Planned> runs = new ArrayList<>();
        for (int sent = 0; sent <= 4; sent++) {
            // every row of a file has the file's number, so rows of two batches read as one would show two
            StringBuilder file = new StringBuilder("ID,N\n");
            for (int id = 0; id < 20_000; id++) {
                file.append(id).append(',').append(sent).append('\n');
            }
            if (sent == 0) {
                p.loadOf("t::Feed", "T", file.toString());
                p.refresh("t::Views");
            } else {
                runs.add(p.planned(null, "T", file.toString()));
                runs.add(p.refreshing("t::Views"));
            }
        }
        HistoryLoads.together(runs);
        String read = "CAST(" + on.member("m.batch_source_info", "read", "t::Feed") + " AS BIGINT)";
        String batches = "SELECT m.table_batch_id, count(*), min(x.n), max(x.n) FROM batch_metadata m JOIN %s x ON"
                + " x.lake_in_id <= %s AND x.lake_out_id >= %s WHERE m.table_name = '" + p.recorded("v") + "' GROUP BY 1 ORDER BY 1";
        List<String> kept = p.rows(batches.formatted("v", "m.table_batch_id", "m.table_batch_id"));
        assertEquals(p.rows(batches.formatted("t", read, read)), kept);
        assertTrue(kept.stream().allMatch(batch -> batch.matches("\\d+,20000,(\\d+),\\1")), kept.toString());
        List<String> places = p.rows("SELECT " + read + " FROM batch_metadata m WHERE m.table_name = '" + p.recorded("v") + "' ORDER BY"
                + " m.table_batch_id");
        assertEquals(places.stream().map(Long::valueOf).sorted().map(String::valueOf).toList(), places);
        p.refresh("t::Views");
        String current = "SELECT count(*), min(n), max(n) FROM %s WHERE lake_out_id = 999999999";
        assertEquals(p.rows(current.formatted("t")), p.rows(current.formatted("v")));
    }

    /** A view of a dataset its own ingest is delivered: a load and a refresh take the ingest's numbers in turn, and the
     *  same refresh again lands nothing, the view's own batch being no change to what it reads. */
    @Test
    void aViewOfItsOwnIngestsDatasetIsCurrentAfterItsRefresh() throws Exception {
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new HistoryLoads.Declared("t::Feed", FEED,
                "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; BIG( |#I{t::Feed.T}#->latest()->filter(r|$r.N > 1)"
                        + "->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]")), "");
        if (!lands(p, "t::Feed")) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,N\na,1\nb,2\n");
        assertEquals(List.of("BIG,2,false,1,1,0,0,t::Feed 2"), p.refresh("t::Feed"));
        assertEquals(List.of("BIG,2,true,1,1,0,0,t::Feed 2"), p.refresh("t::Feed"));
        p.loadOf("t::Feed", "T", "ID,N\na,3\nb,2\n");
        assertEquals(List.of("BIG,4,false,2,1,0,0,t::Feed 4"), p.refresh("t::Feed"));
        assertEquals(List.of("BIG,4,true,2,1,0,0,t::Feed 4"), p.refresh("t::Feed"));
        assertEquals(List.of("a,3,4,999999999", "b,2,2,999999999"), p.rows(
                "SELECT id, n, lake_in_id, lake_out_id FROM big ORDER BY id, lake_in_id"));
        assertEquals(List.of("t::Feed,4"), on.last(p, "t::Feed"));
    }

    /** A view keeps a document and a time as the dataset it reads keeps them, a time its function computes too: to the
     *  last digit of a second the database keeps, and under the digest a file of the same rows has. */
    @Test
    void aViewKeepsADocumentAndATimeAsItsDatasetDoes() throws Exception {
        HistoryLoads.Project p = project("[ T( ID: Varchar(4)[1], AT: Timestamp, DOC: Variant ) pk=[ ID ]; ]",
                "[ V( |#I{t::Feed.T}#->latest()->select(~[ID, AT, DOC]) ) pk=[ ID ] writeMode=BatchMilestoned;"
                        + " NEWEST( |#I{t::Feed.T}#->latest()->groupBy(~[ID], ~[LAST: r | $r.AT : y | $y->max()]) )"
                        + " pk=[ ID ] writeMode=BatchMilestoned; ]");
        if (!lands(p)) {
            return;
        }
        String at = "2026-12-22T09:30:00." + "123456789".substring(0, on.digits());
        p.loadOf("t::Feed", "T", "ID,AT,DOC\na," + at + ",\"{\"\"px\"\": 1.50, \"\"tags\"\": [\"\"x\"\"]}\"\nb,,\n");
        assertEquals(List.of("NEWEST,1,false,2,2,0,0,t::Feed 1", "V,1,false,2,2,0,0,t::Feed 1"), p.refresh("t::Views"));
        String kept = "SELECT x.id, x.at, x.doc, x.lake_digest FROM %s x ORDER BY 1";
        assertEquals(p.rows(kept.formatted("t")), p.rows(kept.formatted("v")));
        assertEquals(p.rows("SELECT x.id, x.at FROM t x ORDER BY 1"), p.rows("SELECT x.id, x.last FROM newest x ORDER BY 1"));
        assertEquals(List.of("NEWEST,1,true,2,2,0,0,t::Feed 1", "V,1,true,2,2,0,0,t::Feed 1"), p.refresh("t::Views"));
    }

    /** What a view's table was made with cannot change under it: a key the model has since changed is refused by name,
     *  and nothing lands. What a refresh alone reads applies from the next batch: a changed function lands one, though
     *  nothing the view reads has moved. */
    @Test
    void whatChangesUnderAViewIsRefusedOrLandsANewBatch() throws Exception {
        HistoryLoads.Db database = on.database();
        String feed = "[ T( ID: Varchar(4)[1], N: BigInt[1] ) pk=[ ID ]; ]";
        String rows = "|#I{t::Feed.T}#->latest()->filter(r|$r.N > %s)->select(~[ID, N])";
        java.util.function.BiFunction<String, String, HistoryLoads.Project> declared = (function, key) -> on.new Project(
                database, List.of(new HistoryLoads.Declared("t::Feed", FEED, feed), new HistoryLoads.Declared("t::Views",
                        "", "[ V( " + function + " ) pk=[ " + key + " ] writeMode=BatchMilestoned; ]")), "");
        HistoryLoads.Project p = declared.apply(rows.formatted(0), "ID");
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,N\na,1\nb,2\n");
        assertEquals(List.of("V,1,false,2,2,0,0,t::Feed 1"), p.refresh("t::Views"));
        HistoryLoads.Project filtered = declared.apply(rows.formatted(1), "ID");
        assertEquals(List.of("V,2,false,1,0,0,1,t::Feed 1"), filtered.refresh("t::Views"));
        assertEquals(List.of("V,2,true,1,0,0,1,t::Feed 1"), filtered.refresh("t::Views"));
        if (on.holdsATableToItsKey()) {
            HistoryLoads.Project keyed = declared.apply(rows.formatted(1), "ID, N");
            List<String> before = keyed.everything();
            String said = HistoryLoads.said(String.valueOf(assertThrows(RuntimeException.class, () -> keyed.refresh(
                    "t::Views")).getMessage()));
            assertTrue(said.contains("the table V has another key than ID, N, which the model declares"), said);
            assertEquals(before, keyed.everything());
        }
    }

    /** A column that a view's function gives now and its table lacks: a refresh says to deploy first, a deploy adds it, required
     *  or not, and says that the view is to be refreshed; the refresh works out every row, and a row closed before has nothing
     *  in it. What only takes what comes next keeps the rows it holds as they are. */
    @Test
    void aViewTakesTheColumnsThatItsFunctionAdds() throws Exception {
        HistoryLoads.Db database = on.database();
        String feed = "[ T( ID: Varchar(4)[1], DESK: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]";
        java.util.function.BiFunction<String, String, HistoryLoads.Project> declared = (columns, names) -> on.new Project(database,
                List.of(new HistoryLoads.Declared("t::Feed", FEED, feed), new HistoryLoads.Declared("t::Views", "",
                        "[ BY_DESK( |#I{t::Feed.T}#->latest()->groupBy(~[DESK], ~[" + columns + "N: x | $x.N : y | $y->sum()]) )"
                                + " pk=[ DESK ] writeMode=BatchMilestoned;"
                                + " NEW( |#I{t::Feed.T|incoming}#->select(~[" + names + "ID, N]) ) pk=[ ID ]"
                                + " writeMode=BatchMilestoned; ]")), "");
        HistoryLoads.Project p = declared.apply("", "");
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,DESK,N\na,x,1\nb,x,2\nc,y,5\n");
        p.refresh("t::Views");
        p.loadOf("t::Feed", "T", "ID,DESK,N\na,x,1\nb,x,4\nc,y,5\n");
        p.refresh("t::Views");
        HistoryLoads.Project more = declared.apply("CNT: x | $x.ID : y | $y->count(), ", "DESK, ").undeployed();
        List<String> before = p.everything();
        String said = HistoryLoads.refused("a refresh before the deploy", () -> more.refresh("t::Views"));
        assertTrue(said.contains("the table BY_DESK has no column CNT, which the model declares: deploy t::Deployed first"), said);
        assertEquals(before, p.everything());

        assertEquals(List.of(",t::Views.BY_DESK,to refresh: its definition has changed since its last refresh", ",t::Views.NEW,"
                + "\"to refresh: its definition has changed since its last refresh, and the rows it holds stay as they are, since it"
                + " reads only what comes next (|incoming)\""), more.deploy());
        String kept = "SELECT desk, cnt, n, lake_in_id, lake_out_id FROM by_desk ORDER BY desk, lake_in_id";
        assertEquals(List.of("x,null,3,1,1", "x,null,5,2,999999999", "y,null,5,1,999999999"), p.rows(kept));
        assertEquals(List.of("BY_DESK,3,false,2,0,2,0,t::Feed 2", "NEW,3,false,0,0,0,0,t::Feed 2"), more.refresh("t::Views"));
        assertEquals(List.of("x,null,3,1,1", "x,null,5,2,2", "x,2,5,3,999999999", "y,null,5,1,2", "y,1,5,3,999999999"),
                p.rows(kept));
        assertEquals(List.of("a,null,1,1", "b,null,2,1", "b,null,4,2", "c,null,5,1"), p.rows(
                "SELECT id, desk, n, lake_in_id FROM new ORDER BY id, lake_in_id"));
        assertEquals(List.of(), more.deploy());
        p.loadOf("t::Feed", "T", "ID,DESK,N\na,x,1\nb,x,4\nc,y,6\n");
        assertEquals(List.of("BY_DESK,4,false,2,0,1,0,t::Feed 3", "NEW,4,false,1,0,1,0,t::Feed 3"), more.refresh("t::Views"));
        assertEquals(List.of("DESK,CNT,N", "x,2,5", "y,1,6"), more.query("|#I{t::Views.BY_DESK}#->latest()->select(~[DESK, CNT,"
                + " N])->sort(~DESK->ascending())"));
        assertEquals(List.of("ID,DESK,N", "a,,1", "b,,4", "c,y,6"), more.query("|#I{t::Views.NEW}#->latest()->select(~[ID, DESK,"
                + " N])->sort(~ID->ascending())"));
    }

    /** A view's required column that no refresh has filled yet is read as empty, as an optional one is: nothing takes it for
     *  one that always has a value, in the rows there now, in those of an earlier batch, nor through a class whose property
     *  must have one. */
    @Test
    void aRequiredColumnThatIsStillEmptyIsReadAsEmpty() throws Exception {
        HistoryLoads.Db database = on.database();
        java.util.function.BiFunction<String, String, HistoryLoads.Project> declared = (columns, more) -> on.new Project(database,
                List.of(new HistoryLoads.Declared("t::Feed", FEED, "[ T( ID: Varchar(4)[1], DESK: Varchar(4)[1], N: BigInt )"
                        + " pk=[ ID ]; ]"), new HistoryLoads.Declared("t::Views", "", "[ BY_DESK( |#I{t::Feed.T}#->latest()"
                                + "->groupBy(~[DESK], ~[" + columns + "N: x | $x.N : y | $y->sum()]) ) pk=[ DESK ]"
                                + " writeMode=BatchMilestoned; ]")), more);
        HistoryLoads.Project p = declared.apply("", "");
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,DESK,N\na,x,1\nb,y,5\n");
        p.refresh("t::Views");
        HistoryLoads.Project more = declared.apply("CNT: x | $x.ID : y | $y->count(), ", """

                ###Pure
                Class t::Desk { name: String[1]; count: Integer[1]; }
                function t::desks(): Relation<Any>[1] { %s }
                ###Relational
                Database t::Store ( include Ingest t::Views )
                ###Mapping
                Mapping t::Desks ( t::Desk: Relation { ~func t::desks():Relation<Any>[1] name: DESK, count: CNT } )
                ###Runtime
                Runtime t::OnHistory { mappings: [ t::Desks ]; connections: [ t::Store: [ c: t::History ] ]; }
                """.formatted("#I{t::Views.BY_DESK}#->filter(r|$r.LAKE_IN_ID == 1)")).undeployed();
        more.deploy();
        for (boolean refreshed : List.of(false, true)) {
            String earlier = "|#I{t::Views.BY_DESK}#" + (refreshed ? "->forVectorJSON('{\"t__Views\": {\"batchId\": 1}}')"
                    : "->latest()");
            for (String empty : List.of("$x.CNT->isEmpty()", "$x.CNT != 2", "!($x.CNT == 2)", "$x.CNT == []", "$x.CNT->size() == 0",
                    "!($x.CNT->in([1, 2]))")) {
                assertEquals(List.of("DESK", "x", "y"), more.query(earlier + "->filter(x|" + empty + ")->select(~[DESK])"
                        + "->sort(~DESK->ascending())"), empty);
                ofAClass(more, List.of("name", "x", "y"), "|t::Desk.all()->filter(x|" + empty.replace("CNT", "count")
                        + ")->project(~[name: x|$x.name])->sort(~name->ascending())");
            }
            for (String filled : List.of("$x.CNT->isNotEmpty()", "$x.CNT == 2", "$x.CNT > 0", "$x.CNT->in([1, 2])")) {
                assertEquals(List.of("DESK"), more.query(earlier + "->filter(x|" + filled + ")->select(~[DESK])"), filled);
                ofAClass(more, List.of("name"), "|t::Desk.all()->filter(x|" + filled.replace("CNT", "count")
                        + ")->project(~[name: x|$x.name])");
            }
            assertEquals(List.of("S,C,M", ",0,"), more.query(earlier + "->aggregate(~[S: x|$x.CNT : y|$y->sum(), C: x|$x.CNT"
                    + " : y|$y->count(), M: x|$x.CNT : y|$y->max()])"));
            ofAClass(more, List.of("name,count,none", "x,,true", "y,,true"), "|t::Desk.all()->project(~[name: x|$x.name,"
                    + " count: x|$x.count, none: x|$x.count->isEmpty()])->sort(~name->ascending())");
            // what orders it says neither: as SQL has it, a row is in no answer to this one nor to its opposite
            assertEquals(List.of("DESK"), more.query(earlier + "->filter(x|!($x.CNT > 0))->select(~[DESK])"));
            more.refresh("t::Views");
        }
        assertEquals(List.of("DESK,CNT", "x,1", "y,1"), more.query("|#I{t::Views.BY_DESK}#->latest()->select(~[DESK, CNT])"
                + "->sort(~DESK->ascending())"));
    }

    /** {@code query}, one of a class, on the connection that its mapping's table is found by. */
    private void ofAClass(HistoryLoads.Project p, List<String> answers, String query) throws Exception {
        if (on.aConnectionFindsItsTables()) {
            assertEquals(answers, p.query(query, "t::OnHistory"), query);
        }
    }

    /** A view that groups: its whole-number sums are kept as a dataset's Integer is, one past its 64 bits refused, its
     *  decimals in their own scale, and a group that no longer has rows is closed. */
    @Test
    void aViewThatGroupsKeepsWhatItsFunctionAnswers() throws Exception {
        HistoryLoads.Project p = project("[ T( ID: Varchar(4)[1], DESK: Varchar(4)[1], N: BigInt, PX: Decimal(10,2) )"
                + " pk=[ ID ]; ]", "[ BY_DESK( |#I{t::Feed.T}#->latest()->groupBy(~[DESK], ~[CNT: x | $x.ID : y | $y->count(),"
                        + " N: x | $x.N : y | $y->sum(), TOP: x | $x.PX : y | $y->max()]) ) pk=[ DESK ]"
                        + " writeMode=BatchMilestoned; ]");
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,DESK,N,PX\na,x,1,1.50\nb,x,2,2.25\nc,y,5,0.10\n");
        assertEquals(List.of("BY_DESK,1,false,2,2,0,0,t::Feed 1"), p.refresh("t::Views"));
        p.loadOf("t::Feed", "T", "ID,DESK,N,PX\na,x,1,1.50\nb,x,4,2.25\n");
        assertEquals(List.of("BY_DESK,2,false,1,0,1,1,t::Feed 2"), p.refresh("t::Views"));
        assertEquals(List.of("x,2,3,2.25,1,1", "x,2,5,2.25,2,999999999", "y,1,5,0.10,1,1"), p.rows(
                "SELECT desk, cnt, n, top, lake_in_id, lake_out_id FROM by_desk ORDER BY desk, lake_in_id"));
        assertEquals(List.of("DESK,CNT,N,TOP", "x,2,5,2.25"), p.query("|#I{t::Views.BY_DESK}#->latest()->select(~[DESK, CNT,"
                + " N, TOP])"));
        // a sum past the 64 bits its column keeps: the database's own refusal, or lite's by name where the database
        // keeps a whole number of any size; nothing lands
        p.loadOf("t::Feed", "T", "ID,DESK,N,PX\na,x,9223372036854775807,1.50\nb,x,9223372036854775807,2.25\n");
        List<String> before = p.everything();
        String past = HistoryLoads.refused("a sum past 64 bits", () -> p.refresh("t::Views"));
        assertTrue(!on.keepsAWholeNumberOfAnySize() || past.contains("the view BY_DESK: its function gives a value in the"
                + " column N that its table, which keeps the column as BIGINT, would change"), past);
        assertEquals(before, p.everything());
    }

    /** A view's table keeps each value as its function answers it: rows and their totals, whichever comes first, a sum
     *  being wider than what it sums, and two columns put together of which one has more places; one that the function
     *  rounds is kept rounded. A total past the digits that any column keeps is the database's own refusal, and nothing
     *  of that batch lands. */
    @Test
    void aViewsTableKeepsWhatItsFunctionAnswersOrRefusesTheBatch() throws Exception {
        String rows = "#I{t::Feed.T}#->latest()";
        String feed = "[ T( ID: Varchar(4)[1], DESK: Varchar(4)[1], N: BigInt, PX: Decimal(10,2), Q: Decimal(10,4)[1],"
                + " D: Decimal(30,20) ) pk=[ ID ]; ]";
        String kept = " pk=[ ID ] writeMode=BatchMilestoned;";
        String totals = rows + "->groupBy(~[DESK], ~[N: x | $x.N : y | $y->sum(), PX: x | $x.PX : y | $y->sum()])"
                + "->rename(~DESK, ~ID)";
        String fine = rows + "->groupBy(~[DESK], ~[PX: x | $x.D : y | $y->sum()])->rename(~DESK, ~ID)";
        String each = rows + "->select(~[ID, D])->rename(~D, ~PX)";
        String rounded = "->extend(~R: r | $r.Q->round(2))->select(~[ID, R])->rename(~R, ~PX)";
        HistoryLoads.Project p = project(feed, "[ ROWS_FIRST( |" + rows + "->select(~[ID, N, PX])->concatenate(" + totals
                + ") )" + kept + " TOTALS_FIRST( |" + totals + "->concatenate(" + rows + "->select(~[ID, N, PX])) )" + kept
                + " ROUNDED( |" + rows + "->filter(r | $r.ID == 'a')->select(~[ID, PX])->concatenate(" + rows
                + "->filter(r | $r.ID != 'a')" + rounded + ") )" + kept
                + " FINE( |" + each + "->concatenate(" + fine + ") )" + kept + " ]");
        if (!lands(p)) {
            return;
        }
        String first = "ID,DESK,N,PX,Q,D\na,x,1,1.50,0.0001,1.12345678901234567891\nb,x,2,2.25,2.2567,"
                + "2.12345678901234567891\nc,y,5,0.10,7.0049,0.5\n";
        p.loadOf("t::Feed", "T", first);
        assertEquals(List.of("FINE,1,false,5,5,0,0,t::Feed 1", "ROUNDED,1,false,3,3,0,0,t::Feed 1",
                "ROWS_FIRST,1,false,5,5,0,0,t::Feed 1", "TOTALS_FIRST,1,false,5,5,0,0,t::Feed 1"), p.refresh("t::Views"));
        // a column is kept in the type its plan gives it, which is not everywhere the function's own: the numbers are
        for (String view : List.of("rows_first", "totals_first")) {
            assertEquals(List.of("a,1,1.50", "b,2,2.25", "c,5,0.10", "x,3,3.75", "y,5,0.10"), p.rows(
                    "SELECT id, n, CAST(px AS DECIMAL(10,2)) FROM " + view + " ORDER BY id"), view);
        }
        assertEquals(List.of("a,1.50", "b,2.26", "c,7.00"), p.rows("SELECT id, px FROM rounded ORDER BY id"));
        assertEquals(List.of("a,1.12345678901234567891", "b,2.12345678901234567891", "c,0.50000000000000000000",
                "x,3.24691357802469135782", "y,0.50000000000000000000"), p.rows("SELECT id, px FROM fine ORDER BY id"));
        // a total of more digits than the rows' own column has
        p.loadOf("t::Feed", "T", "ID,DESK,N,PX,Q,D\na,x,1,99999999.99,0.0001,1\nb,x,2,99999999.99,2.2567,1\n");
        p.refresh("t::Views");
        for (String view : List.of("rows_first", "totals_first")) {
            assertEquals(List.of("a,99999999.99", "b,99999999.99", "x,199999999.98"), p.rows("SELECT id, px FROM " + view
                    + " WHERE lake_out_id = 999999999 ORDER BY id"), view);
        }
        // the totals before rows of more places than they are told, and two columns of other places
        HistoryLoads.Project places = project(feed, "[ PLACES( |" + fine + "->concatenate(" + each + ") )" + kept + " SCALES( |"
                + rows + "->filter(r | $r.ID == 'a')->select(~[ID, PX])->concatenate(" + rows
                + "->filter(r | $r.ID != 'a')->select(~[ID, Q])->rename(~Q, ~PX)) )" + kept + " ]");
        places.loadOf("t::Feed", "T", first);
        assertEquals(List.of("PLACES,1,false,5,5,0,0,t::Feed 1", "SCALES,1,false,3,3,0,0,t::Feed 1"),
                places.refresh("t::Views"));
        assertEquals(p.rows("SELECT id, px FROM fine WHERE lake_in_id = 1 ORDER BY id"), places.rows(
                "SELECT id, px FROM places ORDER BY id"));
        assertEquals(List.of("a,1.5000", "b,2.2567", "c,7.0049"), places.rows("SELECT id, px FROM scales ORDER BY id"));
        HistoryLoads.Project most = project("[ T( ID: Varchar(4)[1], W: Decimal(38,2) ) pk=[ ID ]; ]", "[ MOST( |" + rows
                + "->groupBy(~[], ~[W: x | $x.W : y | $y->sum()])->extend(~ID: r | 'all')->select(~[ID, W]) )" + kept + " ]");
        most.loadOf("t::Feed", "T", "ID,W\na,1.50\n");
        most.refresh("t::Views");
        String large = "900000000000000000000000000000000000.00";
        most.loadOf("t::Feed", "T", "ID,W\na," + large + "\nb," + large + "\n");
        List<String> before = most.everything();
        assertThrows(RuntimeException.class, () -> most.refresh("t::Views"));
        assertEquals(before, most.everything());
    }

    /** A view's table that was made with fewer places than its function gives, as one is whose function read another table
     *  then: its refresh is refused by name and nothing lands, and once the column is widened by hand it lands. */
    @Test
    void aViewsTableOfFewerPlacesIsRefusedUntilItsColumnIsWidened() throws Exception {
        HistoryLoads.Db database = on.database();
        String feed = "[ T( ID: Varchar(4)[1], PX: Decimal(10,2), Q: Decimal(10,4) ) pk=[ ID ]; ]";
        String rows = "#I{t::Feed.T}#->latest()";
        java.util.function.Function<String, HistoryLoads.Project> declared = function -> on.new Project(database, List.of(
                new HistoryLoads.Declared("t::Feed", FEED, feed), new HistoryLoads.Declared("t::Views", "",
                        "[ V( |" + function + " ) pk=[ ID ] writeMode=BatchMilestoned; ]")), "");
        String own = rows + "->filter(r | $r.ID == 'a')->select(~[ID, PX])";
        HistoryLoads.Project one = declared.apply(own);
        if (!lands(one)) {
            return;
        }
        one.loadOf("t::Feed", "T", "ID,PX,Q\na,1.50,1\nb,2.25,2.2525\n");
        one.refresh("t::Views");
        HistoryLoads.Project two = declared.apply(own + "->concatenate(" + rows
                + "->filter(r | $r.ID != 'a')->select(~[ID, Q])->rename(~Q, ~PX))");
        List<String> before = two.everything();
        String said = HistoryLoads.refused("a column of fewer places", () -> two.refresh("t::Views"));
        assertTrue(said.contains("the table V has a column PX of another type than ") && said.contains(", which the model"
                + " declares"), said);
        assertEquals(before, two.everything());
        for (String statement : on.widens("v", "px", "DECIMAL(12,4)")) {
            two.change(statement);
        }
        two.refresh("t::Views");
        assertEquals(List.of("a,1.5000", "b,2.2525"), two.rows("SELECT id, px FROM v WHERE lake_out_id = 999999999"
                + " ORDER BY id"));
    }

    /** A view whose function gives no rows is refused unless the command says it may; one that gives a key twice is
     *  refused; and nothing of a refused refresh lands. */
    @Test
    void whatAFileIsRefusedForAViewIsRefusedFor() throws Exception {
        HistoryLoads.Project p = project("[ T( ID: Varchar(4)[1], N: BigInt[1] ) pk=[ ID, N ]; ]",
                "[ PAIRS( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID, N ] writeMode=BatchMilestoned;"
                        + " ONE( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]");
        if (!lands(p)) {
            return;
        }
        DataError empty = assertThrows(DataError.class, () -> p.refresh("t::Views"));
        assertTrue(HistoryLoads.said(String.valueOf(empty.getMessage())).contains("the snapshot of PAIRS is empty: say"
                + " that it may be (\"mayBeEmpty\": [\"PAIRS\"])"), empty.getMessage());
        assertEquals(List.of("ONE,1,false,0,0,0,0,t::Feed 0", "PAIRS,1,false,0,0,0,0,t::Feed 0"), p.refresh("t::Views",
                "PAIRS", "ONE"));
        // ONE's key is in two of its function's rows: the refresh lands nothing, PAIRS's rows among them
        p.loadOf("t::Feed", "T", "ID,N\na,1\na,2\n");
        List<String> before = p.everything();
        String twice = HistoryLoads.refused("a key twice", () -> p.refresh("t::Views"));
        // by the table its rows wait in, where the database holds one to its key; by name where it holds none
        assertTrue(on.holdsRowsToAKey() || twice.contains("the view ONE: two of its function's rows have the same ID"),
                twice);
        assertEquals(before, p.everything());
        assertEquals(List.of("0"), p.rows("SELECT count(*) FROM pairs"));
        assertEquals(List.of("t::Feed,1", "t::Views,1"), on.last(p, "t::Feed", "t::Views"));
        p.loadOf("t::Feed", "T", "ID,N\na,2\n");
        assertEquals(List.of("ONE,2,false,1,1,0,0,t::Feed 2", "PAIRS,2,false,1,1,0,0,t::Feed 2"), p.refresh("t::Views"));
    }

    /** The share an ingest keeps is of its views too: one that is said 0% is rightly empty, in a run too, where no command
     *  is there to say so; one that would leave less of its rows is refused, and none of its ingest's views lands; and one
     *  that reads only the batches it has not read yet is asked nothing. */
    @Test
    void aRefreshLeavesTheShareItsIngestKeeps() throws Exception {
        String row = "->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned;";
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new HistoryLoads.Declared("t::Feed", FEED,
                "[ T( ID: Varchar(4)[1], N: BigInt[1] ) pk=[ ID ]; ]"), new HistoryLoads.Declared("{lake::landing.keepAtLeast"
                        + " = '50%', lake::landing.keepAtLeast = 'BREACHES 0%'} ", "t::Views", "autoTrigger=true",
                        "[ BREACHES( |#I{t::Feed.T}#->latest()->filter(r | $r.N > 10)" + row + " COPY( |#I{t::Feed.T}#"
                                + "->latest()" + row + " NEW( |#I{t::Feed.T|incoming}#" + row + " ]")), HistoryLoads.LANDING);
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,N\na,1\nb,2\nc,3\n");
        assertEquals(List.of("t::Views: BREACHES,1,false,0,0,0,0,t::Feed 1", "t::Views: COPY,1,false,3,3,0,0,t::Feed 1",
                "t::Views: NEW,1,false,3,3,0,0,t::Feed 1"), goesOn(p));
        p.loadOf("t::Feed", "T", "ID,N\na,11\n");
        List<String> kept = p.everything();
        assertEquals(List.of(), goesOn(p, "t::Views"));
        String said = HistoryLoads.refused("a view that loses most of its rows", () -> p.refresh("t::Views"));
        assertTrue(said.contains("the snapshot of COPY would leave 1 of the 3 rows it has now, and its ingest keeps at least"
                + " 50%: say that it may (\"mayBeEmpty\": [\"COPY\"])"), said);
        assertEquals(kept, p.everything());
        assertEquals(List.of("BREACHES,2,false,1,1,0,0,t::Feed 2", "COPY,2,false,1,0,1,2,t::Feed 2",
                "NEW,2,false,1,0,1,0,t::Feed 2"), p.refresh("t::Views", "COPY"));
    }

    /** A refresh before the first load of what its views read finds the tables it reads where their ingest's dataset
     *  group puts them, and reads no rows of them. */
    @Test
    void aRefreshBeforeTheFirstLoadReadsNoRows() throws Exception {
        HistoryLoads.Project p = project("datasetGroup=feed [ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]",
                "datasetGroup=views [ V( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID ]"
                        + " writeMode=BatchMilestoned; ]");
        if (!lands(p)) {
            return;
        }
        assertEquals(List.of("V,1,false,0,0,0,0,t::Feed 0"), p.refresh("t::Views", "V"));
        p.loadOf("t::Feed", "T", "ID,N\na,1\n");
        assertEquals(List.of("V,2,false,1,1,0,0,t::Feed 1"), p.refresh("t::Views"));
        assertEquals(List.of("ID,N,LAKE_IN_ID", "a,1,2"), p.query("|#I{t::Views.V}#->latest()->select(~[ID, N,"
                + " LAKE_IN_ID])"));
    }

    /** A key of a view has a row for each of its versions, as a dataset's has: a count of a key's rows counts them. */
    @Test
    void aViewsKeyHasARowForEachVersion() throws Exception {
        HistoryLoads.Project p = project("[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]",
                "[ V( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]");
        if (!lands(p)) {
            return;
        }
        for (String file : List.of("ID,N\na,1\nb,5\n", "ID,N\na,2\nb,5\n")) {
            p.loadOf("t::Feed", "T", file);
            p.refresh("t::Views");
        }
        for (String read : List.of("t::Feed.T", "t::Views.V")) {
            assertEquals(List.of("ID,N,C", "a,1,2", "a,2,2", "b,5,1"), p.query("|#I{" + read + "}#->extend(over(~ID),"
                    + " ~C: {p,w,r|1}: y|$y->count())->select(~[ID, N, C])->sort([~ID->ascending(), ~N->ascending()])"),
                    read);
        }
    }

    /** A view reads a view of another ingest as it reads any dataset: as of that ingest's last batch, and no rows
     *  before that ingest's first refresh. */
    @Test
    void aViewReadsAnotherIngestsView() throws Exception {
        HistoryLoads.Project p = on.new Project(on.database(), List.of(
                new HistoryLoads.Declared("t::Feed", FEED, "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]"),
                new HistoryLoads.Declared("t::Views", "", "[ V( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID ]"
                        + " writeMode=BatchMilestoned; ]"),
                new HistoryLoads.Declared("t::More", "", "[ W( |#I{t::Views.V}#->latest()->filter(r|$r.N > 1)"
                        + "->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]")), "");
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,N\na,1\nb,2\n");
        assertEquals(List.of("W,1,false,0,0,0,0,t::Views 0"), p.refresh("t::More", "W"));
        assertEquals(List.of("V,1,false,2,2,0,0,t::Feed 1"), p.refresh("t::Views"));
        assertEquals(List.of("W,2,false,1,1,0,0,t::Views 1"), p.refresh("t::More"));
        assertEquals(List.of("W,2,true,1,1,0,0,t::Views 1"), p.refresh("t::More"));
        assertEquals(List.of("1,0", "2,1"), p.rows("SELECT table_batch_id, " + on.member("batch_source_info", "read",
                "t::Views") + " FROM batch_metadata WHERE table_name = '" + p.recorded("w") + "' ORDER BY 1"));
        assertEquals(List.of("ID,N", "b,2"), p.query("|#I{t::More.W}#->latest()->select(~[ID, N])"));
    }

    /** What a refresh is given to say of its batch is kept in each view's record; one that lands nothing keeps none. */
    @Test
    void aRefreshKeepsWhatItSaysOfItsBatch() throws Exception {
        HistoryLoads.Project p = on.new Project(on.database(), List.of(
                new HistoryLoads.Declared("t::Feed", FEED, "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]"),
                new HistoryLoads.Declared("t::Views", "batchAttributesType=t::Info", "[ V( |#I{t::Feed.T}#->latest()"
                        + "->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]")),
                "###Pure\nClass t::Info { day: StrictDate[1]; }\n");
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,N\na,1\n");
        assertEquals(List.of("V,1,false,1,1,0,0,t::Feed 1"), p.run(dated("2026-12-24")));
        assertEquals(List.of("V,1,true,1,1,0,0,t::Feed 1"), p.run(dated("2026-12-25")));
        assertEquals(List.of("table_batch_id,day", "1,2026-12-24"), p.query("|#I{t::Views.V|metadata}#->extend(~day:"
                + " r|$r.additional_metadata->get('batch_attributes')->to(@t::Info).day)->select(~[table_batch_id, day])"));
    }

    private static DeploymentCommand dated(String day) {
        return new DeploymentCommand.Refresh("t::Views", Set.of(), com.legend.json.Json.parseObject("{\"day\": \"" + day
                + "\"}"), DeploymentCommand.AtItsBarrier.REFUSED);
    }

    /** Every feed has a new batch that says its business date, and they all say the same one. */
    private static final String ONE_DAY = "{latest | $latest->filter(r | !$r.is_new || $r.batch_attributes->to(@t::Info)"
            + ".businessDate->isEmpty())->size() == 0 && $latest->extend(~DAY: r | $r.batch_attributes->to(@t::Info)"
            + ".businessDate)->distinct(~[DAY])->size() == 1}";

    /** An ingest's views land together over the newest batch of each ingest they read, or not at all: held until its
     *  barrier holds, though one of them reads one alone; one that is current is not asked; and one told to ignore its
     *  barrier lands, and its record says so. */
    @Test
    void anIngestsViewsWaitForItsBarrier() throws Exception {
        String lands = FEED + " batchAttributesType=t::Info";
        String rows = "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]";
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new HistoryLoads.Declared("t::Trades", lands, rows),
                new HistoryLoads.Declared("t::Prices", lands, "datasetGroup=prices " + rows),
                new HistoryLoads.Declared("t::Fallback", lands, "datasetGroup=fallback " + rows),
                new HistoryLoads.Declared("t::OneDay", "barrier=" + ONE_DAY, waiting("A", "Trades").replace("; ]", "; ")
                        + waiting("B", "Trades", "Prices").substring(2)),
                new HistoryLoads.Declared("t::Either", "barrier={latest | $latest->filter(r | $r.ingest_path == 't::Trades'"
                        + " && $r.is_new)->size() == 1 && ($latest->filter(r | $r.ingest_path->in(['t::Prices',"
                        + " 't::Fallback']) && $r.is_new)->size() > 0)}", waiting("C", "Trades", "Prices", "Fallback")),
                new HistoryLoads.Declared("t::Every", "barrier={latest | $latest->filter(r | !$r.is_new)->size() == 0}",
                        waiting("D", "Trades", "Prices", "Fallback"))),
                "###Pure\nClass t::Info { businessDate: StrictDate[1]; }\n");
        if (!lands(p, "t::OneDay")) {
            return;
        }
        String eve = "{\"businessDate\": \"2026-12-24\"}";
        String none = "t::Prices,whichhaslandednothing";
        String trades = "t::Trades1,new,saying{businessDate:2026-12-24}";
        p.saying("t::Trades", eve, "t1", "ID,N\na,1\n");
        List<String> landed = p.everything();
        assertEquals(List.of(none, trades), waits(p, "t::OneDay"));
        assertEquals(List.of("t::Fallback,whichhaslandednothing", none, trades), waits(p, "t::Either"));
        assertEquals(List.of("t::Fallback,whichhaslandednothing", none, trades), waits(p, "t::Every"));
        String said = HistoryLoads.refused("a refresh by hand", () -> p.refresh("t::OneDay"));
        assertTrue(said.contains("the views of t::OneDay wait, and none is refreshed: their barrier does not hold over"
                + " the last batches of t::Trades and t::Prices"), said);
        assertEquals(landed.stream().filter(l -> l.contains("a,1")).toList(), p.everything().stream().filter(l ->
                l.contains("a,1")).toList(), "nothing landed");

        p.saying("t::Prices", "{\"businessDate\": \"2026-12-25\"}", "p1", "ID,N\nx,1\n");
        assertEquals(List.of("t::Prices1,new,saying{businessDate:2026-12-25}", trades), waits(p, "t::OneDay"));
        assertEquals(List.of("C,1,false,2,2,0,0,t::Trades 1, t::Prices 1, t::Fallback 0,"), triggered(p, "t::Either"));
        assertEquals(3, waits(p, "t::Every").size());

        p.saying("t::Prices", eve, "p2", "ID,N\nx,2\n");
        assertEquals(List.of("A,1,false,1,1,0,0,t::Trades 1,", "B,1,false,2,2,0,0,t::Trades 1, t::Prices 2,"),
                triggered(p, "t::OneDay"));
        assertEquals(List.of("A,1,true,1,1,0,0,t::Trades 1,", "B,1,true,2,2,0,0,t::Trades 1, t::Prices 2,"),
                triggered(p, "t::OneDay"), "current, so its barrier, which holds no more, is not asked");
        assertEquals(2, p.refresh("t::OneDay").size(), "nor by hand");

        p.saying("t::Trades", null, "t2", "ID,N\na,5\n");
        assertEquals(List.of("t::Prices2,readalready,saying{businessDate:2026-12-24}", "t::Trades2,new"),
                waits(p, "t::OneDay"));
        assertEquals(List.of("A,2,false,1,0,1,0,t::Trades 2", "B,2,false,2,0,1,0,\"t::Trades 2, t::Prices 2\""),
                p.run(new DeploymentCommand.Refresh("t::OneDay", Set.of(), null, DeploymentCommand.AtItsBarrier.IGNORES)));
        assertEquals(List.of("table_batch_id,ignored", "1,", "2,true"), p.query("|#I{t::OneDay.B|metadata}#->extend(~ignored:"
                + " r|$r.batch_source_info->get('barrier_ignored')->to(@Boolean))->select(~[table_batch_id, ignored])"
                + "->sort(~table_batch_id->ascending())"));

        p.saying("t::Fallback", eve, "f1", "ID,N\nz,1\n");
        assertEquals(List.of("D,1,false,3,3,0,0,t::Trades 2, t::Prices 2, t::Fallback 1,"), triggered(p, "t::Every"));
    }

    /** What reads the views of an ingest that waits, and has landed none, waits too, through any number of others; and once
     *  that one has landed, is refreshed over what it left though it waits again. */
    @Test
    void whatReadsAnIngestThatWaitsWaitsUntilItHasLanded() throws Exception {
        String rows = "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]";
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new HistoryLoads.Declared("t::Trades", FEED, rows),
                new HistoryLoads.Declared("t::Prices", FEED, "datasetGroup=prices " + rows),
                new HistoryLoads.Declared("t::Views", "autoTrigger=true barrier={latest | $latest->filter(r | !$r.is_new)"
                        + "->size() == 0}", waiting("A", "Trades", "Prices")),
                new HistoryLoads.Declared("t::Next", "autoTrigger=true", "[ B( |#I{t::Views.A}#->latest()->select(~[ID, N]) )"
                        + " pk=[ ID ] writeMode=BatchMilestoned; ]"),
                new HistoryLoads.Declared("t::Last", "autoTrigger=true", "[ C( |#I{t::Next.B}#->latest()->select(~[ID, N]) )"
                        + " pk=[ ID ] writeMode=BatchMilestoned; ]")), "");
        if (!lands(p, "t::Views")) {
            return;
        }
        p.loadOf("t::Trades", "T", "ID,N\na,1\n");
        assertEquals(List.of("t::Views: t::Trades 1, new", "t::Views: t::Prices, which has landed nothing",
                "t::Next: t::Views.A, which has landed nothing", "t::Last: t::Next.B, which has landed nothing").stream().sorted()
                .toList(), followed(p, "t::Trades"));
        p.loadOf("t::Prices", "T", "ID,N\nx,1\n");
        assertEquals(List.of("t::Last: C,1,false,2,2,0,0,t::Next 1,", "t::Next: B,1,false,2,2,0,0,t::Views 1,",
                "t::Views: A,1,false,2,2,0,0,t::Trades 1, t::Prices 1,"), followed(p, "t::Prices"));
        p.loadOf("t::Trades", "T", "ID,N\na,2\n");
        assertEquals(List.of("t::Last: C,1,true,2,2,0,0,t::Next 1,", "t::Next: B,1,true,2,2,0,0,t::Views 1,",
                "t::Views: t::Prices 1, read already", "t::Views: t::Trades 2, new"), followed(p, "t::Trades"));
    }

    /** An ingest that waits may have landed files of its own: what reads its views waits for those, not for its files. */
    @Test
    void whatReadsAViewWaitsForItAndNotForItsIngestsFiles() throws Exception {
        String rows = "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ";
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new HistoryLoads.Declared("t::Prices", FEED,
                "datasetGroup=prices " + rows + "]"), new HistoryLoads.Declared("t::Mixed", FEED + " autoTrigger=true"
                        + " barrier={latest | $latest->filter(r | !$r.is_new)->size() == 0}", rows + waiting("A", "Mixed",
                                "Prices").substring(2)), new HistoryLoads.Declared("t::Next", "autoTrigger=true", "[ B("
                                        + " |#I{t::Mixed.A}#->latest()->select(~[ID, N]) ) pk=[ ID ]"
                                        + " writeMode=BatchMilestoned; ]")), "");
        if (!lands(p, "t::Mixed")) {
            return;
        }
        p.loadOf("t::Mixed", "T", "ID,N\na,1\n");
        assertEquals(List.of("t::Mixed: t::Prices, which has landed nothing", "t::Next: t::Mixed.A, which has landed nothing"),
                followed(p, "t::Mixed"));
        p.loadOf("t::Prices", "T", "ID,N\nx,1\n");
        assertEquals(List.of("t::Mixed: A,2,false,2,2,0,0,t::Mixed 2, t::Prices 1,",
                "t::Next: B,1,false,2,2,0,0,t::Mixed 2,"), followed(p, "t::Prices"));
    }

    /** What each command that follows a load of {@code ingest} answers, none failing: its lines, sorted. */
    static List<String> followed(HistoryLoads.Project p, String ingest) throws Exception {
        List<String> said = new ArrayList<>();
        for (DeploymentCommand.Follower f : DeploymentCommand.next(p.ctx, "t::Deployed", new DeploymentCommand.Load(ingest,
                Map.of(), Map.of(), Set.of(), null, null)).commands()) {
            p.run(f.command()).forEach(line -> said.add(f.name() + ": " + line.replace("\"", "").replaceFirst("^,{8}", "")));
        }
        return said.stream().sorted().toList();
    }

    /** A barrier the database cannot work out refuses a refresh that would land; one that would land nothing asks it
     *  nothing, so an ingest refreshed all the same is no trouble after. */
    @Test
    void aBarrierIsAskedOnlyWhereARefreshWouldLand() throws Exception {
        String rows = "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]";
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new HistoryLoads.Declared("t::Trades", FEED
                + " batchAttributesType=t::Info", rows), new HistoryLoads.Declared("t::Views", "barrier={latest | $latest"
                        + "->filter(r | $r.batch_attributes->get('businessDate')->to(@StrictDate)->toOne() == %2026-12-24)"
                        + "->size() == 1}",
                        waiting("A", "Trades"))), "###Pure\nClass t::Info { businessDate: StrictDate[0..1]; }\n");
        if (!lands(p)) {
            return;
        }
        p.saying("t::Trades", null, "t1", "ID,N\na,1\n");
        for (String said : List.of(HistoryLoads.refused("a day that is not said", () -> p.refresh("t::Views")),
                HistoryLoads.refused("in a run too", () -> triggered(p, "t::Views")))) {
            assertTrue(!said.contains("their barrier does not hold"), said);
        }
        assertEquals(List.of("A,1,false,1,1,0,0,t::Trades 1"), p.run(new DeploymentCommand.Refresh("t::Views", Set.of(), null,
                DeploymentCommand.AtItsBarrier.IGNORES)));
        assertEquals(List.of("A,1,true,1,1,0,0,t::Trades 1"), p.refresh("t::Views"));
        assertEquals(List.of("A,1,true,1,1,0,0,t::Trades 1,"), triggered(p, "t::Views"));
        p.saying("t::Trades", "{\"businessDate\": \"2026-12-24\"}", "t2", "ID,N\na,2\n");
        assertEquals(List.of("A,2,false,1,0,1,0,t::Trades 2,"), triggered(p, "t::Views"));
    }

    /** Whoever may make no table waits at a barrier as anyone does, and past it lands: what it asks of a feed is in tables they
     *  may read, as whoever refreshes a view of it may. {@code toThem} as {@link HistoryLoads#aWriterLandsInTheTablesThatStand}
     *  has it. */
    void aWriterWaitsAtABarrier(java.util.function.Function<HistoryLoads.Project, HistoryLoads.Db> toThem) throws Exception {
        String lands = FEED + " batchAttributesType=t::Info";
        String rows = "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]";
        List<HistoryLoads.Declared> ingests = List.of(new HistoryLoads.Declared("t::Trades", lands, rows),
                new HistoryLoads.Declared("t::Prices", lands, "datasetGroup=adds " + rows),
                new HistoryLoads.Declared("t::OneDay", "barrier=" + ONE_DAY, "datasetGroup=views "
                        + waiting("A", "Trades", "Prices")),
                new HistoryLoads.Declared("t::Next", "", "datasetGroup=views [ B( |#I{t::OneDay.A}#->latest()"
                        + "->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]"));
        String classes = "###Pure\nClass t::Info { businessDate: StrictDate[1]; }\n";
        String day = "{\"businessDate\": \"2026-12-%d\"}";
        HistoryLoads.Project p = on.new Project(on.database(), ingests, classes);
        p.saying("t::Trades", day.formatted(24), "t1", "ID,N\na,1\n");
        p.saying("t::Prices", day.formatted(24), "p1", "ID,N\nx,1\n");
        p.refresh("t::OneDay");
        p.refresh("t::Next");
        p.saying("t::Trades", day.formatted(25), "t2", "ID,N\nb,1\n");
        HistoryLoads.Project theirs = on.new Project(toThem.apply(p), ingests, classes).undeployed();
        assertEquals(List.of("t::Prices1,readalready,saying{businessDate:2026-12-24}",
                "t::Trades2,new,saying{businessDate:2026-12-25}"), waits(theirs, "t::OneDay"));
        String said = HistoryLoads.refused("a refresh by hand", () -> theirs.refresh("t::OneDay"));
        assertTrue(said.contains("their barrier does not hold"), said);
        assertEquals(List.of("B,1,true,2,2,0,0,t::OneDay 1,"), triggered(theirs, "t::Next"));
        theirs.saying("t::Prices", day.formatted(25), "p2", "ID,N\ny,1\n");
        assertEquals(List.of("A,2,false,2,2,0,2,t::Trades 2, t::Prices 2,"), triggered(theirs, "t::OneDay"));
        assertEquals(List.of("B,2,false,2,2,0,2,t::OneDay 2,"), triggered(theirs, "t::Next"));
    }

    /** An ingest's view of the rows of each of {@code feeds}. */
    static String waiting(String view, String... feeds) {
        String read = String.join("", java.util.stream.Stream.of(feeds).map(f -> "#I{t::" + f + ".T}#->latest()"
                + "->select(~[ID, N])").toList()).replace("])#", "])->concatenate(#");
        return "[ " + view + "( |" + read + ")".repeat(feeds.length - 1) + " ) pk=[ ID ] writeMode=BatchMilestoned; ]";
    }

    /** What a refresh that a run goes on to answers, in order: no quotes. */
    private static List<String> triggered(HistoryLoads.Project p, String ingest) throws Exception {
        return p.run(new DeploymentCommand.Refresh(ingest, Set.of(), null, DeploymentCommand.AtItsBarrier.WAITS)).stream()
                .map(line -> line.replace("\"", "")).toList();
    }

    /** The batches such a refresh of {@code ingest} waits for, without the spaces a database writes a document with. */
    private static List<String> waits(HistoryLoads.Project p, String ingest) throws Exception {
        return triggered(p, ingest).stream().map(line -> {
            assertTrue(line.startsWith(",,,,,,,,"), line);
            return line.substring(8).replace(" ", "");
        }).sorted().toList();
    }

    /** A load goes on to the marked ingests whose views read it: one whose view gives a key twice leaves nothing and undoes
     *  nothing, what reads its views is passed by, and the rest is refreshed; the next load brings both up. */
    @Test
    void aLoadGoesOnToTheMarkedIngestsThatReadIt() throws Exception {
        String row = "->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]";
        HistoryLoads.Project p = on.new Project(on.database(), List.of(
                new HistoryLoads.Declared("t::Feed", FEED, "[ T( ID: Varchar(4)[1], N: BigInt[1] ) pk=[ ID ]; ]"),
                new HistoryLoads.Declared("t::OnTwice", "autoTrigger=true", "[ X( |#I{t::Twice.V}#->latest()"
                        + "->select(~[N]) ) pk=[ N ] writeMode=BatchMilestoned; ]"),
                new HistoryLoads.Declared("t::Twice", "autoTrigger=true", "[ V( |#I{t::Feed.T}#->latest()"
                        + "->select(~[N]) ) pk=[ N ] writeMode=BatchMilestoned; ]"),
                new HistoryLoads.Declared("t::OnCopy", "autoTrigger=true", "[ W( |#I{t::Copy.C}#->latest()" + row),
                new HistoryLoads.Declared("t::Copy", "autoTrigger=true", "[ C( |#I{t::Feed.T}#->latest()" + row),
                new HistoryLoads.Declared("t::ByHand", "", "[ H( |#I{t::Feed.T}#->latest()" + row)), "");
        if (!lands(p, "t::Copy")) {
            return;
        }
        p.loadOf("t::Feed", "T", "ID,N\na,1\nb,1\n");
        assertEquals(List.of("t::Copy: C,1,false,2,2,0,0,t::Feed 1", "t::OnCopy: W,1,false,2,2,0,0,t::Copy 1"),
                goesOn(p, "t::Twice", "t::OnTwice"));
        p.loadOf("t::Feed", "T", "ID,N\na,1\nb,2\n");
        assertEquals(List.of("t::Twice: V,1,false,2,2,0,0,t::Feed 2", "t::Copy: C,2,false,2,0,1,0,t::Feed 2",
                "t::OnTwice: X,1,false,2,2,0,0,t::Twice 1", "t::OnCopy: W,2,false,2,0,1,0,t::Copy 2"), goesOn(p));
        assertEquals(List.of("H,1,false,2,2,0,0,t::Feed 2"), p.refresh("t::ByHand"), "one that is not marked is left");
    }

    /** What a run goes on to after a load of the feed, each refresh's line after its ingest's name; {@code failing}: one
     *  that fails, then what reads its views. */
    private static List<String> goesOn(HistoryLoads.Project p, String... failing) {
        List<String> said = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        DeploymentCommand.Next next = DeploymentCommand.next(p.ctx, "t::Deployed", new DeploymentCommand.Load("t::Feed",
                Map.of(), Map.of(), Set.of(), null, null));
        boolean landed = CommandRun.goOn(next.commands().stream().map(f -> new CommandRun.Follower(f.name(), f.after(),
                () -> p.refresh(f.command().ingest()).forEach(line -> said.add(f.name() + ": " + line)))).toList(),
                (name, why) -> {
                    failed.add(name);
                    assertTrue(failed.size() == 1 || why.message().contains(failed.getFirst()), why.message());
                });
        assertEquals(List.of(failing), failed);
        assertEquals(failing.length == 0, landed);
        return said;
    }

    private static final String TICKS = "Delta<" + HistoryLoads.HEADED + "> writeMode=AppendOnly";
    private static final String NEWEST = "->extend(over(~SYMBOL, [~SEQ->descending()]), ~N:{p,w,r|$p->rowNumber($r)})"
            + "->filter(r|$r.N == 1)";
    private static final String OPEN = " WHERE lake_out_id = 999999999 ORDER BY symbol";

    /** An incremental view reads the batches it has not read yet, every one the first time. One kept append only holds
     *  each incoming row once, with the batch it came in. One kept by key holds the current rows that the same function
     *  holds as a snapshot of every row, after each refresh, whether one batch came since the last or two; a key no
     *  batch brought is left as it was, and the same refresh again lands nothing. */
    @Test
    void anIncrementalViewLandsTheBatchesItHasNotRead() throws Exception {
        HistoryLoads.Project p = on.new Project(on.database(), List.of(
                new HistoryLoads.Declared("t::Ticks", TICKS, "[ QUOTE( SYMBOL: Varchar(12)[1], SEQ: BigInt[1],"
                        + " BID: Decimal(18,4)[1] ); ]"),
                new HistoryLoads.Declared("t::Views", "", "[ LOG( |#I{t::Ticks.QUOTE|incoming}#->select(~[SYMBOL, SEQ, BID,"
                        + " LAKE_BATCH_ID, LAKE_APPEND_TIME]) ) writeMode=AppendOnly;"
                        + " LAST( |#I{t::Ticks.QUOTE|incoming}#" + NEWEST + "->select(~[SYMBOL, SEQ, BID]) ) pk=[ SYMBOL ]"
                        + " writeMode=BatchMilestoned;"
                        + " LAST_SNAP( |#I{t::Ticks.QUOTE}#" + NEWEST + "->select(~[SYMBOL, SEQ, BID]) ) pk=[ SYMBOL ]"
                        + " writeMode=BatchMilestoned; ]"),
                // a view's own column of that name is its own, read as milestoned
                new HistoryLoads.Declared("t::More", "", "[ LOG_AGAIN( |#I{t::Views.LOG|incomingMilestoned}#->select(~[SYMBOL,"
                        + " SEQ, LAKE_BATCH_ID, LAKE_APPEND_TIME]) ) writeMode=AppendOnly; ]")), "");
        if (!lands(p)) {
            return;
        }
        String head = "SYMBOL,SEQ,BID\n";
        p.loadOf("t::Ticks", "QUOTE", head + "AAPL,1,190.1\nMSFT,1,410\n");
        assertEquals(List.of("LAST,1,false,2,2,0,0,t::Ticks 1", "LAST_SNAP,1,false,2,2,0,0,t::Ticks 1",
                "LOG,1,false,2,2,0,0,t::Ticks 1"), p.refresh("t::Views"));
        // two batches before the next refresh, which reads both and no row of the first
        p.loadOf("t::Ticks", "QUOTE", head + "AAPL,2,190.2\n");
        p.loadOf("t::Ticks", "QUOTE", head + "AAPL,3,190.4\nNVDA,3,131\n");
        List<String> second = List.of("LAST,2,false,2,1,1,0,t::Ticks 3", "LAST_SNAP,2,false,3,1,1,0,t::Ticks 3",
                "LOG,2,false,3,3,0,0,t::Ticks 3");
        assertEquals(second, p.refresh("t::Views"));
        assertEquals(second.stream().map(l -> l.replace(",false,", ",true,")).toList(), p.refresh("t::Views"));
        assertEquals(List.of("AAPL,1,190.1000,1,1,999999999", "AAPL,2,190.2000,2,2,999999999",
                "AAPL,3,190.4000,3,2,999999999", "MSFT,1,410.0000,1,1,999999999", "NVDA,3,131.0000,3,2,999999999"), p.rows(
                        "SELECT symbol, seq, bid, lake_batch_id, lake_in_id, lake_out_id FROM log ORDER BY symbol, seq"));
        assertEquals(List.of("AAPL,1,190.1000,1,1", "AAPL,3,190.4000,2,999999999", "MSFT,1,410.0000,1,999999999",
                "NVDA,3,131.0000,2,999999999"), p.rows("SELECT symbol, seq, bid, lake_in_id, lake_out_id FROM last"
                        + " ORDER BY symbol, lake_in_id"));
        assertEquals(List.of("SYMBOL,SEQ,BID,LAKE_BATCH_ID", "AAPL,3,190.4000,3"), p.query("|#I{t::Views.LOG}#"
                + "->filter(r | $r.SEQ == 3 && $r.SYMBOL == 'AAPL')->select(~[SYMBOL, SEQ, BID, LAKE_BATCH_ID])"));
        Random random = new Random(20261225);
        int seq = 3;
        int loaded = 5;
        for (int round = 0; round < on.sent(8); round++) {
            for (int batches = 1 + random.nextInt(2); batches > 0; batches--) {
                StringBuilder file = new StringBuilder(head);
                for (int rows = 1 + random.nextInt(4); rows > 0; rows--) {
                    file.append('S').append(random.nextInt(6)).append(',').append(++seq).append(',').append(
                            random.nextInt(1000)).append(".5\n");
                    loaded++;
                }
                p.loadOf("t::Ticks", "QUOTE", file.toString());
            }
            p.refresh("t::Views");
            assertEquals(p.rows("SELECT symbol, seq, bid FROM last_snap" + OPEN), p.rows("SELECT symbol, seq, bid FROM last"
                    + OPEN), "after round " + round);
            assertEquals(p.rows("SELECT symbol, seq, bid, lake_in_id FROM quote ORDER BY seq, symbol"), p.rows("SELECT symbol,"
                    + " seq, bid, lake_batch_id FROM log ORDER BY seq, symbol"), "after round " + round);
            assertEquals(List.of(String.valueOf(loaded)), p.rows("SELECT count(*) FROM log"));
            // each with the time of the batch it came in, as that batch's record has it
            assertEquals(List.of(String.valueOf(loaded)), p.rows("SELECT count(*) FROM log l JOIN batch_metadata m ON"
                    + " m.table_name = '" + p.recorded("quote") + "' AND m.table_batch_id = l.lake_batch_id AND m.batch_end_ts_utc ="
                    + " l.lake_append_time"));
            p.refresh("t::More");
            String logged = "SELECT symbol, seq, lake_batch_id, lake_append_time FROM ";
            assertEquals(p.rows(logged + "log ORDER BY seq, symbol"), p.rows(logged + "log_again ORDER BY seq,"
                    + " symbol"), "round " + round);
        }
    }

    /** A view whose function leaves an ingest and reads it again goes on from where it left that ingest: each incoming
     *  row lands once. */
    @Test
    void aViewThatReadsAnIngestAgainGoesOnFromWhereItLeftIt() throws Exception {
        HistoryLoads.Db database = on.database();
        java.util.function.Function<String, HistoryLoads.Project> declared = function -> on.new Project(database, List.of(
                new HistoryLoads.Declared("t::A", TICKS, "[ TA( ID: Varchar(4)[1] ); ]"),
                new HistoryLoads.Declared("t::B", TICKS, "[ TB( ID: Varchar(4)[1] ); ]"),
                new HistoryLoads.Declared("t::Views", "", "[ V( |" + function + " ) writeMode=AppendOnly; ]")), "");
        String a = "#I{t::A.TA|incoming}#->select(~[ID])";
        String both = a + "->concatenate(#I{t::B.TB|incoming}#->select(~[ID]))";
        HistoryLoads.Project p = declared.apply(both);
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::A", "TA", "ID\na1\n");
        p.loadOf("t::B", "TB", "ID\nb1\n");
        assertEquals(List.of("V,1,false,2,2,0,0,\"t::A 1, t::B 1\""), p.refresh("t::Views"));
        assertEquals(List.of("V,2,false,0,0,0,0,t::A 1"), declared.apply(a).refresh("t::Views"));
        p.loadOf("t::B", "TB", "ID\nb2\n");
        assertEquals(List.of("V,3,false,1,1,0,0,\"t::A 1, t::B 2\""), p.refresh("t::Views"));
        assertEquals(List.of("a1,1", "b1,1", "b2,3"), p.rows("SELECT id, lake_in_id FROM v ORDER BY id"));
    }

    /** A load that lands in the middle of a refresh is in the next one. What the refresh reads of the load's ingest is
     *  as it stood at the batch the refresh held, so a row that the load has closed since is still read as open. Run
     *  where the tests can hold a refresh where it lands its first view, one kept by key: every database waits to change
     *  the rows of a table another is changing, and not every one to add to them. */
    @Test
    void aLoadLandedInTheMiddleOfARefreshIsInTheNextOne() throws Exception {
        HistoryLoads.Project p = project("[ R( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]",
                "[ ADDED( |#I{t::Feed.R|incoming}#->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned;"
                        + " STILL_OPEN( |#I{t::Feed.R|incomingMilestoned}#->filter(r | $r.LAKE_OUT_ID == 999999999)"
                        + "->select(~[ID, N]) ) writeMode=AppendOnly; ]");
        if (!lands(p)) {
            return;
        }
        p.loadOf("t::Feed", "R", "ID,N\na,1\n");
        p.refresh("t::Views");
        p.loadOf("t::Feed", "R", "ID,N\na,1\nb,2\n");
        java.util.concurrent.Future<List<String>> refresh;
        try (java.util.concurrent.ExecutorService apart = java.util.concurrent.Executors.newSingleThreadExecutor();
                AutoCloseable held = on.holding(p, "added")) {
            if (held == null) {
                return;
            }
            refresh = apart.submit(() -> p.refresh("t::Views"));
            for (int tenths = 0; !on.waiting(p); tenths++) {
                assertTrue(tenths < 600, "the refresh never waited for the table it lands first");
                Thread.sleep(100);
            }
            // the refresh has read which batch to read, and waits: this batch closes b and adds c
            p.loadOf("t::Feed", "R", "ID,N\na,1\nc,3\n");
        }
        assertEquals(List.of("ADDED,2,false,1,1,0,0,t::Feed 2", "STILL_OPEN,2,false,1,1,0,0,t::Feed 2"), refresh.get());
        assertEquals(List.of("a,1", "b,2"), p.rows("SELECT id, n FROM still_open ORDER BY id"));
        assertEquals(List.of("ADDED,3,false,1,1,0,0,t::Feed 3", "STILL_OPEN,3,false,1,1,0,0,t::Feed 3"),
                p.refresh("t::Views"));
        for (String view : List.of("added", "still_open")) {
            assertEquals(List.of("a,1", "b,2", "c,3"), p.rows("SELECT id, n FROM " + view + " ORDER BY id"), view);
        }
    }

    /** What an incremental view lands beside the rows a batch adds. A row its ingest's delete mark names closes its key
     *  and adds none. A milestoned dataset's incoming rows are the versions its batches brought, a row a batch left as it
     *  was not among them, with the dataset's digest and the batch each came in, or as its milestoned rows are. A changed
     *  function lands what comes next, the rows before staying as they were. And what is asked wrongly of one is refused
     *  by name. */
    @Test
    void whatAnIncrementalViewLandsAndWhatIsRefusedOfOne() throws Exception {
        HistoryLoads.Db database = on.database();
        String mark = "Delta<" + HistoryLoads.HEADED + "> deleteIndicator=DeleteIndicator(deleteField='GONE',"
                + " deleteValues=['Y'])";
        String kept = " pk=[ SYMBOL ] writeMode=BatchMilestoned;";
        java.util.function.BiFunction<String, String, HistoryLoads.Project> declared = (last, more) -> on.new Project(
                database, List.of(new HistoryLoads.Declared("t::Ticks", TICKS, "[ QUOTE( SYMBOL: Varchar(12)[1],"
                        + " SEQ: BigInt[1], BID: Decimal(18,4)[1], GONE: Varchar(1) ); ]"),
                        new HistoryLoads.Declared("t::Ref", FEED, "[ R( SYMBOL: Varchar(12)[1], SECTOR: Varchar(8) )"
                                + " pk=[ SYMBOL ]; ]"),
                        new HistoryLoads.Declared("t::Views", mark, "[ LAST( |#I{t::Ticks.QUOTE|incoming}#" + last + " )"
                                + kept + " ]"),
                        new HistoryLoads.Declared("t::More", "", "[ " + more + " ]")), "");
        String all = NEWEST + "->select(~[SYMBOL, SEQ, BID, GONE])";
        String more = "CHANGES( |#I{t::Ref.R|incoming}#->select(~[SYMBOL, SECTOR, LAKE_DIGEST, LAKE_BATCH_ID]) )"
                + " writeMode=AppendOnly; MILESTONED( |#I{t::Ref.R|incomingMilestoned}#->select(~[SYMBOL, SECTOR,"
                + " LAKE_IN_ID])->rename(~LAKE_IN_ID, ~CAME_IN) ) writeMode=AppendOnly;";
        HistoryLoads.Project p = declared.apply(all, more);
        if (!lands(p)) {
            return;
        }
        String head = "SYMBOL,SEQ,BID,GONE\n";
        p.loadOf("t::Ticks", "QUOTE", head + "AAPL,1,190.1,\nMSFT,1,410,\n");
        p.loadOf("t::Ref", "R", "SYMBOL,SECTOR\nAAPL,tech\nMSFT,tech\n");
        assertEquals(List.of("LAST,1,false,2,2,0,0,t::Ticks 1"), p.refresh("t::Views"));
        assertEquals(List.of("CHANGES,1,false,2,2,0,0,t::Ref 1", "MILESTONED,1,false,2,2,0,0,t::Ref 1"),
                p.refresh("t::More"));
        // a row the delete mark names, and a snapshot that changes one row of two
        p.loadOf("t::Ticks", "QUOTE", head + "AAPL,2,0,Y\nNVDA,2,131,\n");
        p.loadOf("t::Ref", "R", "SYMBOL,SECTOR\nAAPL,phones\nMSFT,tech\n");
        assertEquals(List.of("LAST,2,false,2,1,0,1,t::Ticks 2"), p.refresh("t::Views"));
        assertEquals(List.of("CHANGES,2,false,1,1,0,0,t::Ref 2", "MILESTONED,2,false,1,1,0,0,t::Ref 2"),
                p.refresh("t::More"));
        String last = "SELECT symbol, seq, lake_in_id, lake_out_id FROM last ORDER BY symbol, lake_in_id";
        assertEquals(List.of("AAPL,1,1,1", "MSFT,1,1,999999999", "NVDA,2,2,999999999"), p.rows(last));
        assertEquals(List.of("AAPL,tech,1,1", "AAPL,phones,2,2", "MSFT,tech,1,1"), p.rows("SELECT symbol, sector,"
                + " lake_batch_id, lake_in_id FROM changes ORDER BY symbol, lake_batch_id"));
        assertEquals(p.rows("SELECT lake_digest FROM r ORDER BY symbol, lake_in_id"), p.rows("SELECT lake_digest FROM"
                + " changes ORDER BY symbol, lake_batch_id"));
        assertEquals(List.of("AAPL,tech,1", "AAPL,phones,2", "MSFT,tech,1"), p.rows("SELECT symbol, sector, came_in FROM"
                + " milestoned ORDER BY symbol, came_in"));
        assertEquals(List.of("1,1", "2,2"), p.rows("SELECT table_batch_id, " + on.member("batch_source_info", "read",
                "t::Ticks") + " FROM batch_metadata WHERE table_name = '" + p.recorded("last") + "' ORDER BY 1"));
        // a changed function is behind at once, and lands the batches that come next: none yet, then one
        HistoryLoads.Project changed = declared.apply("->filter(r | $r.SEQ > 0)" + all, more);
        assertEquals(List.of("LAST,3,false,0,0,0,0,t::Ticks 2"), changed.refresh("t::Views"));
        assertEquals(List.of("AAPL,1,1,1", "MSFT,1,1,999999999", "NVDA,2,2,999999999"), p.rows(last));
        p.loadOf("t::Ticks", "QUOTE", head + "MSFT,3,411,\n");
        assertEquals(List.of("LAST,4,false,1,0,1,0,t::Ticks 3"), changed.refresh("t::Views"));
        assertEquals(List.of("AAPL,1,1,1", "MSFT,1,1,3", "MSFT,3,4,999999999", "NVDA,2,2,999999999"), p.rows(last));
        // what is asked wrongly
        RuntimeException query = assertThrows(RuntimeException.class, () -> p.query("|#I{t::Ticks.QUOTE|incoming}#"));
        assertTrue(String.valueOf(query.getMessage()).contains("that a materialized view has not read yet (|incoming): only"
                + " a view's function reads them, as a refresh lands the view"), query.getMessage());
        // a share of such a view, by its name or as all its ingest has, would guard nothing
        java.util.function.Function<String, HistoryLoads.Project> keeping = share -> on.new Project(database, List.of(
                new HistoryLoads.Declared("t::Ref", FEED, "[ R( SYMBOL: Varchar(12)[1], SECTOR: Varchar(8) ) pk=[ SYMBOL ]; ]"),
                new HistoryLoads.Declared("{lake::landing.keepAtLeast = '" + share + "'} ", "t::Views", "", "[ NEW("
                        + " |#I{t::Ref.R|incoming}#->select(~[SYMBOL, SECTOR]) )" + kept + " ]")), HistoryLoads.LANDING);
        Map<HistoryLoads.Project, String> refused = new java.util.LinkedHashMap<>();
        refused.put(keeping.apply("NEW 50%"), "the ingest 't::Views' is tagged lake::landing.keepAtLeast = 'NEW 50%', and that"
                + " dataset is not given whole");
        refused.put(keeping.apply("50%"), "the ingest 't::Views' is tagged lake::landing.keepAtLeast = '50%', and none of its"
                + " datasets is given whole");
        refused.put(declared.apply(NEWEST + "->select(~[SYMBOL, SEQ, BID])", more), "the view t::Views.LAST has no column"
                + " 'GONE', the field its ingest's delete indicator reads: a view's function gives it among its rows");
        refused.put(declared.apply(all, "KEPT( |#I{t::Ref.R|incomingMilestoned}#->select(~[SYMBOL, LAKE_IN_ID]) )"
                + " writeMode=AppendOnly;"), "the view t::More.KEPT's function gives a column that is named LAKE_IN_ID, to a"
                        + " database the name of a column its history adds, whatever its letters' case");
        for (Map.Entry<HistoryLoads.Project, String> wrong : refused.entrySet()) {
            for (String ingest : List.of("t::Views", "t::More")) {
                if (wrong.getValue().contains(ingest)) {
                    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                            () -> wrong.getKey().refresh(ingest), wrong.getValue());
                    assertTrue(String.valueOf(e.getMessage()).contains(wrong.getValue()), e.getMessage());
                }
            }
        }
    }

    /** A view may read the record of a dataset's batches: another ingest's up to the batch it reads that ingest at, its own
     *  ingest's before the batch that it lands. */
    @Test
    void aViewReadsTheRecordOfBatches() throws Exception {
        HistoryLoads.Project p = project("[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]",
                "[ SEEN( |#I{t::Feed.T|metadata}#->select(~[table_name, table_batch_id]) ) pk=[ table_batch_id ]"
                        + " writeMode=BatchMilestoned; BEFORE( |#I{t::Views.SEEN|metadata}#->select(~[table_batch_id]) )"
                        + " pk=[ table_batch_id ] writeMode=BatchMilestoned; ]");
        if (!lands(p)) {
            return;
        }
        String table = on.cell(p.recorded("t"));
        List<String> batches = new ArrayList<>();
        List<String> own = new ArrayList<>();
        for (int batch = 1; batch <= 3; batch++) {
            p.load(null, "T", "ID,N\na," + batch + "\n");
            p.refresh("t::Views", "BEFORE");
            batches.add(table + "," + batch);
            assertEquals(batches, p.rows("SELECT table_name, table_batch_id FROM seen WHERE lake_out_id = 999999999 ORDER BY 2"));
            assertEquals(own, p.rows("SELECT table_batch_id FROM before WHERE lake_out_id = 999999999 ORDER BY 1"));
            own.add(String.valueOf(batch));
        }
        p.load(null, "T", "ID,N\na,4\n");
        assertEquals(batches, p.rows("SELECT table_name, table_batch_id FROM seen WHERE lake_out_id = 999999999 ORDER BY 2"),
                "until the next refresh");
    }

    /** What a refresh does not land is refused by name as its plan is made. */
    @Test
    void whatARefreshDoesNotLandIsRefusedByName() throws Exception {
        String t = "[ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]";
        String kept = ": a view's rows are computed once and kept, and a batch of them worked out again would be other rows";
        Map<String, String> refused = new java.util.LinkedHashMap<>();
        refused.put("[ V( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) writeMode=AppendOnly; ]",
                "the view t::Views.V gives a snapshot of its function's rows, each the whole set: a snapshot keeps its"
                        + " history in a view declared BatchMilestoned (writeMode=BatchMilestoned)");
        // the clock, however the function is written: what its statement asks of the database is what is refused
        Map<String, String> asks = Map.of(
                "now()", "reads the clock (its statement asks the database for the time)",
                "today()", "reads the clock (its statement asks the database for today's date)",
                "firstDayOfThisMonth()", "reads the clock (its statement asks the database for today's date)",
                "firstDayOfThisYear()", "reads the clock (its statement asks the database for today's date)",
                "mostRecentDayOfWeek(meta::pure::functions::date::DayOfWeek.Monday)",
                "reads the clock (its statement asks the database for today's date)",
                "previousDayOfWeek(meta::pure::functions::date::DayOfWeek.Monday)",
                "reads the clock (its statement asks the database for today's date)",
                "currentUserId()", "asks who is querying",
                "generateGuid()", "draws a value afresh at each run (a random number, a new identifier)",
                "random()", "draws a value afresh at each run (a random number, a new identifier)");
        asks.forEach((asked, words) -> refused.put("[ V( |#I{t::Feed.T}#->latest()->extend(~X: r | " + asked
                + ")->select(~[ID, X]) ) pk=[ ID ] writeMode=BatchMilestoned; ]", "the view t::Views.V's function " + words
                        + kept));
        for (Map.Entry<String, String> view : refused.entrySet()) {
            HistoryLoads.Project p = project(t, view.getKey());
            if (!lands(p)) {
                return;
            }
            RuntimeException e = assertThrows(RuntimeException.class, () -> p.refresh("t::Views"), view.getKey());
            assertTrue(String.valueOf(e.getMessage()).contains(view.getValue()), e.getMessage());
        }
        HistoryLoads.Project p = project(t, "[ V( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID ]"
                + " writeMode=BatchMilestoned; ]");
        assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> p.refresh("t::Feed")).getMessage())
                .contains("the deployment t::Deployed lands no materialized view of t::Feed: a refresh lands an ingest's"
                        + " views, and a load its other datasets"));
        assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> p.refresh("t::Views", "T"))
                .getMessage()).contains("a refresh of t::Views lands [V], and was told that [T] may be empty"));
    }
}
