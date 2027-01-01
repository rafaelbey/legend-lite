// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.database.Databases;
import com.legend.error.DataError;
import com.legend.executionplan.ExecutionPlan;
import com.legend.planner.ConnectionPlans;
import com.legend.planner.IngestPlanner;
import com.legend.planner.LoadPlanner;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The whole of a dataset delivered each time, on the history target {@link HistoryLoads} runs on: a version is closed
 *  where a snapshot no longer holds it as it was. */
abstract class HistorySnapshots {

    private static final String OVERWRITE = " preprocessors=[ OverwriteOnSnapshot ]";
    static final String PARTITIONED = " ingestPartitionColumns=[ P ]";
    private static final String SORTED = " storageLayoutClusterColumns=[ AT, ID ]";

    /** The columns of {@link #row}'s values. */
    static final String COLUMNS = "( P: Int[1], ID: Varchar(4)[1], N: BigInt, NAME: String, AT: Timestamp, PX: Double )"
            + " pk=[ P, ID ]";
    static final String HEADER = "P,ID,N,NAME,AT,PX";

    private final HistoryLoads on;

    HistorySnapshots(HistoryLoads on) {
        this.on = on;
    }

    private HistoryLoads.Project project(String datasets) throws Exception {
        return project(on.database(), datasets, "");
    }

    private HistoryLoads.Project project(HistoryLoads.Db database, String datasets, String more) {
        return on.new Project(database, "t::Snap", "Snapshot<" + HistoryLoads.HEADED + "> writeMode=BatchMilestoned", datasets, more);
    }

    // ---- legend-engine's own cases

    /** Its loader's {@code UnitemporalSnapshotWithBatchIdTest}: its files, a header written before each and the digest they
     *  carry left out; the rows it expects, every column but that digest; and its counts. Its third delivery is empty. */
    @Test
    void legendEnginesSnapshotCases() throws Exception {
        String people = "main( ID: Int[1], NAME: Varchar(64)[1], INCOME: BigInt, START_TIME: Timestamp[1],"
                + " EXPIRY_DATE: StrictDate ) pk=[ ID, START_TIME ]";
        String prices = "main( DATE: StrictDate[1], ENTITY: Varchar(64)[1], PRICE: Decimal(20,2), VOLUME: BigInt )"
                + " pk=[ DATE, ENTITY ] ingestPartitionColumns=[ DATE ]";
        String accounts = "main( DATE: StrictDate[1], ACCOUNT: Varchar(64)[1], DIMENSION: Varchar(64)[1], AMOUNT: BigInt )"
                + " pk=[ DATE, ACCOUNT, DIMENSION ] ingestPartitionColumns=[ DATE, ACCOUNT ]";
        legendEngines("without_partition", people, "ID,NAME,INCOME,START_TIME,EXPIRY_DATE", "3,3,0,0", "4,1,1,0",
                "0,0,0,4");
        legendEngines("without_partition_delete_all", people + OVERWRITE, "ID,NAME,INCOME,START_TIME,EXPIRY_DATE",
                "3,3,0,0", "3,1,2,1", "0,0,0,3");
        legendEngines("with_partition", prices, "DATE,ENTITY,PRICE,VOLUME", "6,6,0,0", "4,2,1,1", "0,0,0,0");
        // its third delivery names the partitions it removes, which lite's do not
        legendEngines("with_multi_values_partition", accounts, "DATE,ACCOUNT,DIMENSION,AMOUNT", "15,15,0,0", "5,2,2,3");
    }

    private void legendEngines(String name, String dataset, String header, String... counts) throws Exception {
        legendEngines(project("[ " + dataset + "; ]"), Runfile.property("legend.engine.snapshots"), name, header, "", counts);
    }

    /** The deliveries of a case of {@code file}'s suite landed in {@code p}'s dataset, which has {@code header}'s columns;
     *  its files bring {@code marked} after them. A row a file has twice is given once. */
    static void legendEngines(HistoryLoads.Project p, Path file, String name, String header, String marked, String... counts)
            throws Exception {
        Path data = file.getParent().getParent().getParent().getParent();
        for (int pass = 1; pass <= counts.length; pass++) {
            String rows = pass == 3 ? "" : lines(data.resolve("input/batch_id_based/" + name + "/staging_data_pass" + pass
                    + ".csv")).stream().map(l -> l.replaceFirst(",DIGEST\\w+", "") + "\n").distinct().collect(
                            Collectors.joining());
            assertEquals(List.of("main," + pass + ",false," + counts[pass - 1]), p.loadMaybeEmpty(null, "main",
                    header + marked + "\n" + rows), name + " " + pass);
            assertEquals(lines(data.resolve("expected/batch_id_based/" + name + "/expected_pass" + pass + ".csv")).stream()
                    .map(l -> p.written(asEachDriver(l.replaceFirst(",DIGEST\\w+", "")))).sorted().toList(), p.rows("SELECT "
                            + header + ", lake_in_id, lake_out_id FROM main").stream().map(l -> p.written(asEachDriver(l)))
                                    .sorted().toList(), name + " " + pass);
        }
    }

    /** A driver writes a time's seconds only where they are not zero; another always. */
    private static String asEachDriver(String line) {
        return line.replace(":00.0,", ":00,");
    }

    private static List<String> lines(Path file) throws IOException {
        return Files.readAllLines(file).stream().filter(l -> !l.isEmpty()).toList();
    }

    // ---- what a snapshot leaves

    /** Random snapshots of one dataset, landed each way it can be declared. After each its open rows are what the
     *  snapshots so far say, and what a tab keeps of them, its counts what they changed, and a row that is as it was
     *  keeps its version; at the end each batch still reads back as it was, in the table and by a query as of it. */
    @Test
    void eachBatchReadsBackAsItWas() throws Exception {
        HistoryLoads.Db database = on.database();
        String all = "[ COMPARED" + COLUMNS + "; OVERWRITTEN" + COLUMNS + OVERWRITE + "; PARTS" + COLUMNS + PARTITIONED
                + "; PARTS_OVERWRITTEN" + COLUMNS + PARTITIONED + OVERWRITE + "; PARTS_SORTED" + COLUMNS + PARTITIONED + SORTED
                + "; SORTED_OVERWRITTEN" + COLUMNS + SORTED + OVERWRITE + "; ]";
        HistoryLoads.Project p = project(database, all, "");
        List<String> datasets = List.of("COMPARED", "OVERWRITTEN", "PARTS", "PARTS_OVERWRITTEN", "PARTS_SORTED",
                "SORTED_OVERWRITTEN");
        Tab tab = new Tab(project(database.alone(), all, ""), "t::Snap", datasets, on.dir.resolve("tab.csv"), "");
        Random random = new Random(20261222);
        Map<String, Map<String, String>> open = new TreeMap<>();
        Map<String, Integer> versions = new TreeMap<>();
        datasets.forEach(d -> open.put(d, new TreeMap<>()));
        List<Map<String, List<String>>> was = new ArrayList<>();
        List<Map<String, List<String>>> answered = new ArrayList<>();
        for (int batch = 1; batch <= on.sent(12); batch++) {
            Map<String, String> snapshot = snapshot(random);
            String file = csv(snapshot);
            List<String> delivery = new ArrayList<>();
            List<String> said = new ArrayList<>();
            for (String d : datasets) {
                delivery.addAll(List.of(d, file));
                Map<String, String> held = open.get(d);
                Map<String, String> ended = new TreeMap<>(held);
                if (d.startsWith("PARTS")) {
                    ended.keySet().removeIf(k -> snapshot.keySet().stream().noneMatch(s -> s.charAt(0) == k.charAt(0)));
                }
                Map<String, String> brought = new TreeMap<>(snapshot);
                if (!d.endsWith("OVERWRITTEN")) {
                    ended.entrySet().removeIf(e -> e.getValue().equals(snapshot.get(e.getKey())));
                    brought.entrySet().removeIf(e -> e.getValue().equals(held.get(e.getKey())));
                }
                long updated = ended.keySet().stream().filter(brought::containsKey).count();
                said.add(String.join(",", d, String.valueOf(batch), "false", String.valueOf(snapshot.size()),
                        String.valueOf(brought.size() - updated), String.valueOf(updated), String.valueOf(ended.size()
                                - updated)));
                held.keySet().removeAll(ended.keySet());
                held.putAll(brought);
                versions.merge(d, brought.size(), Integer::sum);
            }
            assertEquals(said, p.loadMaybeEmpty("batch " + batch, delivery.toArray(String[]::new)));
            Map<String, List<String>> now = new TreeMap<>();
            for (String d : datasets) {
                now.put(d, sorted(p.rows(rows(d, OPEN))));
                assertEquals(open.get(d).values().stream().sorted().toList(), now.get(d), d + " after batch " + batch);
                tab.land(d, file);
                assertEquals(now.get(d), sorted(tab.rows(rows(d, OPEN))), d + " in a tab, batch " + batch);
            }
            was.add(now);
            Map<String, List<String>> current = new TreeMap<>();
            for (String d : on.answersQueries() ? datasets : List.<String>of()) {
                current.put(d, p.query(read(d, "->latest()")));
                assertEquals(now.get(d).size() + 1, current.get(d).size(), d + " queried after batch " + batch);
            }
            answered.add(current);
        }
        for (String d : datasets) {
            for (int batch = 1; batch <= was.size(); batch++) {
                assertEquals(was.get(batch - 1).get(d), sorted(p.rows(rows(d, "lake_in_id <= " + batch
                        + " AND lake_out_id >= " + batch))), d + " at batch " + batch);
                if (on.answersQueries()) {
                    assertEquals(answered.get(batch - 1).get(d), p.query(read(d, HistoryLoads.at("t__Snap", batch))),
                            d + " queried as of batch " + batch);
                }
            }
            assertEquals(List.of(String.valueOf(versions.get(d))), p.rows("SELECT count(*) FROM " + d));
        }
        assertTrue(versions.get("COMPARED") < versions.get("OVERWRITTEN"), versions.toString());
        tab.close();
    }

    /** A read as of a batch shows its rows as they stood then: each was open, whatever batch has closed it since. So the
     *  same read gives the same rows before and after a later batch, under latest() and under a filter written by hand. */
    @Test
    void aReadAsOfABatchShowsItsRowsAsOpenAsTheyWere() throws Exception {
        if (!on.answersQueries()) {
            return;
        }
        HistoryLoads.Project p = project("[ T( ID: BigInt[1], N: BigInt ) pk=[ ID ]; ]");
        p.load(null, "T", "ID,N\n1,10\n2,20\n");
        String at = "|#I{t::Snap.T}#" + HistoryLoads.at("t__Snap", 1);
        java.util.Map<String, List<String>> before = new java.util.LinkedHashMap<>();
        List<String> reads = List.of(at + "->latest()->select(~[ID, N])->sort(~ID->ascending())",
                "|#I{t::Snap.T}#->latest()" + HistoryLoads.at("t__Snap", 1) + "->select(~[ID, N])->sort(~ID->ascending())",
                at + "->filter(r|$r.LAKE_OUT_ID == 999999999)->select(~[ID, N])->sort(~ID->ascending())",
                at + "->select(~[ID, N, LAKE_IN_ID, LAKE_OUT_ID])->sort(~ID->ascending())");
        for (String read : reads) {
            before.put(read, p.query(read));
        }
        assertEquals(List.of("ID,N", "1,10", "2,20"), before.get(reads.get(0)));
        assertEquals(List.of("ID,N,LAKE_IN_ID,LAKE_OUT_ID", "1,10,1,999999999", "2,20,1,999999999"),
                before.get(reads.get(3)));
        p.load(null, "T", "ID,N\n1,11\n");
        for (String read : reads) {
            assertEquals(before.get(read), p.query(read), read + ", after a later batch");
        }
        assertEquals(List.of("ID,N,LAKE_IN_ID,LAKE_OUT_ID", "1,11,2,999999999"),
                p.query("|#I{t::Snap.T}#" + HistoryLoads.at("t__Snap", 2) + "->select(~[ID, N, LAKE_IN_ID, LAKE_OUT_ID])"));
        assertEquals(List.of("ID,LAKE_OUT_ID", "1,1", "1,999999999", "2,1"), p.query("|#I{t::Snap.T}#->select(~[ID,"
                + " LAKE_OUT_ID])->sort([~ID->ascending(), ~LAKE_OUT_ID->ascending()])"), "the plain read, every version");
    }

    static final String OPEN = "lake_out_id = 999999999";

    /** The query of a dataset's rows that {@code which} keeps, its own columns, in the order of its key. */
    private static String read(String dataset, String which) {
        return "|#I{t::Snap." + dataset + "}#" + which + "->select(~[P, ID, N, NAME, AT, PX])->sort([~P->ascending(),"
                + " ~ID->ascending()])";
    }

    /** The query of a dataset's rows, each as its file writes it. */
    static String rows(String dataset, String where) {
        return rows(dataset, "", where);
    }

    /** {@link #rows}, with the columns {@code more} after its own. */
    static String rows(String dataset, String more, String where) {
        return "SELECT p, id, n, CASE WHEN name LIKE '%,%' OR name LIKE '%\"%' THEN '\"' || replace(name, '\"', '\"\"')"
                + " || '\"' ELSE name END, CAST(" + dataset + ".at AS VARCHAR), px" + more + " FROM " + dataset + " WHERE "
                + where;
    }

    /** Several snapshots at once, the first ever among them: each replaces the one that landed before it, whichever that
     *  was, so a batch's rows are one file's and end where the next batch's begin. */
    @Test
    void snapshotsAtOnceFollowOneAnother() throws Exception {
        if (!on.landsAtOnce()) {
            return;
        }
        String columns = "( ID: BigInt[1], N: BigInt ) pk=[ ID ]";
        HistoryLoads.Project p = project("[ COMPARED" + columns + "; OVERWRITTEN" + columns + OVERWRITE + "; ]");
        List<HistoryLoads.Planned> loads = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            String file = "ID,N\n0," + i + "\n" + i + "," + i + "\n";
            loads.add(p.planned(null, "COMPARED", file, "OVERWRITTEN", file));
        }
        int landed = HistoryLoads.together(loads).size() / 2;
        on.landed(landed);
        List<String> batches = IntStream.rangeClosed(1, landed).mapToObj(b -> b + "," + (b < landed ? b : 999999999) + ",2,1,0,0")
                .toList();
        for (String d : List.of("compared", "overwritten")) {
            assertEquals(batches, p.rows("SELECT lake_in_id, lake_out_id, count(*), count(DISTINCT n), min(id), max(id) - max(n)"
                    + " FROM " + d + " GROUP BY lake_in_id, lake_out_id ORDER BY lake_in_id"), d);
        }
    }

    static List<String> sorted(List<String> rows) {
        return rows.stream().sorted().toList();
    }

    /** The same datasets on a browser tab's live target, which keeps no history: its plans run on the platform's own
     *  engine, as a tab's do. */
    static final class Tab implements AutoCloseable {
        private final Sessions.Session session = TestBackends.platform().openSession();
        private final Fixture database = Fixture.on(session);
        private final Map<String, IngestPlanner.Plans> plans = new TreeMap<>();
        private final Path file;
        private final String more;

        /** {@code more}: the types of the columns its files have after {@link #HEADER}'s. */
        Tab(HistoryLoads.Project p, String ingest, List<String> datasets, Path file, String more) throws Exception {
            this.file = file;
            this.more = more;
            for (String d : datasets) {
                plans.put(d, IngestPlanner.plans(Databases.dialect(Databases.PLATFORM), ConnectionPlans.type(
                        Databases.PLATFORM), new LoadPlanner.DeclaredTable(p.ctx, ingest, "default", d), "batch"));
                run(plans.get(d).make(), "");
            }
        }

        void land(String dataset, String delivered) throws Exception {
            String path = Files.writeString(file, delivered).toString().replace('\\', '/');
            run(plans.get(dataset).land(), "SELECT * FROM read_csv('" + path + "', header = true, columns = {'P': 'INTEGER',"
                    + " 'ID': 'VARCHAR', 'N': 'BIGINT', 'NAME': 'VARCHAR', 'AT': 'TIMESTAMP', 'PX': 'DOUBLE'" + more + "})");
        }

        List<String> rows(String sql) {
            return database.texts(sql).stream().map(r -> String.join(",", r.stream().map(String::valueOf).toList()))
                    .toList();
        }

        /** {@code plan}'s statements, the batch it lands being {@code batch}'s rows. */
        private void run(ExecutionPlan plan, String batch) throws Exception {
            ExecutionPlan.Load load = (ExecutionPlan.Load) plan.root();
            for (ExecutionPlan.LoadStep step : load.steps()) {
                switch (step) {
                    case ExecutionPlan.LoadStep.Statement s -> database.execute(s.sql());
                    case ExecutionPlan.LoadStep.Statements s -> {
                        for (var sql : load.plannedStatements(s)) {
                            database.execute(sql.text());
                        }
                    }
                    case ExecutionPlan.LoadStep.Attach a -> {
                        String attached = "CREATE TABLE \"" + a.as() + "\" AS " + batch;
                        database.execute(attached);
                    }
                    default -> throw new AssertionError(step);
                }
            }
        }

        @Override
        public void close() {
            session.close();
        }
    }

    /** Some keys of some partitions, each with a {@link #row}. */
    static Map<String, String> snapshot(Random random) {
        Map<String, String> rows = new TreeMap<>();
        for (int partition = 1; partition <= 3; partition++) {
            boolean delivered = random.nextInt(4) > 0;
            for (String id : List.of("a", "b", "c", "d")) {
                if (delivered && random.nextInt(3) > 0) {
                    rows.put(partition + id, row(random, partition, id));
                }
            }
        }
        return rows;
    }

    /** A key's row, of few values each, so that many a one comes again as it was. */
    static String row(Random random, int partition, String id) {
        String[][] values = {{"null", "0", "1"}, {"null", "a", "\"a,b\"", "\"\"\"q\"\"\"", "é"},
                {"null", "2026-12-22 09:00:00", "2026-12-22 09:00:00.5"}, {"null", "0.5", "-3.25"}};
        StringBuilder row = new StringBuilder(partition + "," + id);
        for (String[] of : values) {
            row.append(',').append(of[random.nextInt(3) == 0 ? random.nextInt(of.length) : 1]);
        }
        return row.toString();
    }

    static String csv(Map<String, String> snapshot) {
        return csv("", snapshot);
    }

    /** The file of {@code rows}, their columns {@link #HEADER}'s and {@code more}. */
    static String csv(String more, Map<String, String> rows) {
        return HEADER + more + "\n" + rows.values().stream().map(r -> r.replace("null", "") + "\n").collect(
                Collectors.joining());
    }

    /** A row's digest is one text's on every database, whatever its values and in whatever order the model has its columns;
     *  and a row that comes again is as it was. */
    @Test
    void aRowsDigestIsTheSameOnEveryDatabase() throws Exception {
        HistoryLoads.Db database = on.database();
        List<String> columns = List.of("ID: Varchar(20)[1]", "'Free Text': String", "N: BigInt", "I: Int", "S: SmallInt",
                "T: TinyInt", "F: Float4", "D: Double", "P: Decimal(10,2)", "Q: Numeric(12,3)", "AT: Timestamp",
                "DAY: StrictDate", "OK: Boolean");
        String every = "[ EVERY( %s ) pk=[ ID ]; ]";
        HistoryLoads.Project p = project(database, every.formatted(String.join(", ", columns)), "");
        List<String> file = List.of("ID,Free Text,N,I,S,T,F,D,P,Q,AT,DAY,OK",
                "a,\"says \"\"hi\"\" twice\",9223372036854775807,-2147483648,32767,1,1.5,0.1,12.3,1.125,"
                        + "2026-12-22T09:00:00.120,2026-12-22,true",
                "b,é ünï,-9223372036854775808,0,0,0,-0.0,-1e300,-0.01,0," + on.firstTime() + ",9999-12-31,false",
                "c,,,,,,,,,,,,", "d,,,,,,NaN,-Infinity,,,,,", "e,NULL,,,,,Infinity,5e-324,,,,,",
                "f,,,,,,0.1,,,,,,");
        // by name: AT, D, DAY, F, Free Text, I, ID, N, OK, P, Q, S, T
        List<String> lines = List.of("2026-12-22 09:00:00.12,1.0000000000000001e-01,2026-12-22,1.5000000000000000e+00,"
                        + "\"says \"\"hi\"\" twice\",-2147483648,\"a\",9223372036854775807,true,12.30,1.125,32767,1",
                on.firstTime() + ",-1.0000000000000001e+300,9999-12-31,0.0000000000000000e+00,\"é ünï\",0,\"b\","
                        + "-9223372036854775808,false,-0.01,0.000,0,0",
                ",,,,,,\"c\",,,,,,", ",-inf,,nan,,,\"d\",,,,,,", ",4.9406564584124654e-324,,inf,\"NULL\",,\"e\",,,,,,",
                ",,,1.0000000000000001e-01,,,\"f\",,,,,,");
        assertEquals(List.of("EVERY,1,false,6,6,0,0"), p.load(null, "EVERY", String.join("\n", file)));
        List<String> digests = new ArrayList<>();
        for (String line : lines) {
            digests.add(HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(line.getBytes(
                    StandardCharsets.UTF_8))) + ",1,999999999");
        }
        String kept = "SELECT lake_digest, lake_in_id, lake_out_id FROM every ORDER BY id";
        assertEquals(digests, p.rows(kept));
        assertEquals(List.of("EVERY,2,false,6,0,0,0"), p.load("again", "EVERY", String.join("\n", file)));
        assertEquals(List.of("EVERY,3,false,6,0,0,0"), project(database, every.formatted(String.join(", ",
                columns.reversed())), "").load("turned", "EVERY", file.stream().map(l -> String.join(",", List.of(
                        l.split(",", -1)).reversed()) + "\n").collect(Collectors.joining())));
        assertEquals(digests, p.rows(kept));
    }

    /** A dataset may go from one way to the other: its table is the same, and where every row was overwritten none has a
     *  digest, so the next snapshot that compares brings each again, once. */
    @Test
    void aDatasetMayChangeWhetherItCompares() throws Exception {
        HistoryLoads.Db database = on.database();
        String columns = "[ T( ID: BigInt[1], NAME: Varchar(9) ) pk=[ ID ]%s; ]";
        HistoryLoads.Project compares = project(database, columns.formatted(""), "");
        HistoryLoads.Project overwrites = project(database, columns.formatted(OVERWRITE), "");
        String file = "ID,NAME\n1,a\n2,b\n";
        assertEquals(List.of("T,1,false,2,2,0,0"), compares.load("1", "T", file));
        assertEquals(List.of("T,2,false,2,0,2,0"), overwrites.load("2", "T", file));
        assertEquals(List.of("T,3,false,2,0,2,0"), overwrites.load("3", "T", file));
        assertEquals(List.of("T,4,false,2,0,2,0"), compares.load("4", "T", file));
        assertEquals(List.of("T,5,false,2,0,0,0"), compares.load("5", "T", file));
        assertEquals(List.of("1,1,1,32", "1,2,2,0", "1,3,3,0", "1,4,999999999,32"), compares.rows(
                "SELECT id, lake_in_id, lake_out_id, length(lake_digest) FROM t WHERE id = 1 ORDER BY lake_in_id"));
    }

    /** A row of more columns than one expression may be deep. */
    @Test
    void aWideRowLands() throws Exception {
        List<String> names = IntStream.range(0, 700).mapToObj(i -> "C" + i).toList();
        HistoryLoads.Project p = project("[ T( " + String.join("[1], ", names.stream().map(n -> n + ": BigInt").toList())
                + "[1] ) pk=[ C0 ]; ]");
        String file = String.join(",", names) + "\n" + String.join(",", names.stream().map(n -> n.substring(1)).toList())
                + "\n";
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", file));
        assertEquals(List.of("T,2,false,1,0,1,0"), p.load(null, "T", file.replace(",699\n", ",7\n")));
    }

    // ---- what a snapshot is refused for

    @Test
    void anEmptySnapshotIsRefusedUnlessItMayBe() throws Exception {
        HistoryLoads.Project p = project("[ ALL_OF( DAY: StrictDate[1], ID: BigInt[1] ) pk=[ DAY, ID ]; PARTS( DAY:"
                + " StrictDate[1], ID: BigInt[1] ) pk=[ DAY, ID ] ingestPartitionColumns=[ DAY ]; ]");
        String none = "DAY,ID\n";
        String some = none + "2026-12-21,1\n2026-12-22,1\n";
        List<String> kept = List.of();
        for (int landed = 0; landed <= 1; landed++) {
            String all = HistoryLoads.refused("all", () -> p.load(null, "ALL_OF", none, "PARTS", some));
            assertTrue(all.contains("the file 'ALL_OF-") && all.contains(
                    ".csv' is empty: say that it may be (\"mayBeEmpty\": [\"ALL_OF\"])"), all);
            assertTrue(HistoryLoads.refused("parts", () -> p.load(null, "ALL_OF", some, "PARTS", none)).contains(
                    ".csv' is empty: say that it may be (\"mayBeEmpty\": [\"PARTS\"])"));
            assertEquals(kept, p.everything());
            p.load("day", "ALL_OF", some, "PARTS", some);
            kept = p.everything();
        }
        assertEquals(List.of("ALL_OF,2,false,0,0,0,2", "PARTS,2,false,0,0,0,0"), p.loadMaybeEmpty("none", "ALL_OF", none,
                "PARTS", none));
        // one that has landed says so, whether or not it is told again that it may be
        assertEquals(List.of("ALL_OF,2,true,0,0,0,2", "PARTS,2,true,0,0,0,0"), p.load("none", "ALL_OF", none, "PARTS", none));
    }

    /** An ingest says the least share of a table's rows a snapshot leaves, of every dataset or of one: with fewer it is
     *  refused, both counts said, and nothing lands; with as many it lands. Of a partitioned dataset the partitions it
     *  replaces alone are counted. One told that it may be empty leaves what it has. So whichever way its rows reach its
     *  table, straight or by way of the session, compared or not. */
    @Test
    void aSnapshotLeavesTheShareItsIngestKeeps() throws Exception {
        String columns = "( DAY: StrictDate[1], ID: BigInt[1] ) pk=[ DAY, ID ]";
        String parts = columns + " ingestPartitionColumns=[ DAY ]";
        HistoryLoads.Project p = on.new Project(on.database(), List.of(new HistoryLoads.Declared("{lake::landing.keepAtLeast"
                + " = '50%', lake::landing.keepAtLeast = 'FEW 0%'} ", "t::Snap", "Snapshot<" + HistoryLoads.HEADED
                + "> writeMode=BatchMilestoned", "[ ALL_OF" + columns + "; OVER" + columns + OVERWRITE + "; PARTS" + parts
                + "; PARTS_OVER" + parts + OVERWRITE + "; FEW" + columns + "; ]")), HistoryLoads.LANDING);
        String none = "DAY,ID\n";
        String six = none + "2026-12-21,1\n2026-12-21,2\n2026-12-21,3\n2026-12-22,1\n2026-12-22,2\n2026-12-22,3\n";
        String three = none + "2026-12-21,1\n2026-12-22,2\n2026-12-22,4\n";
        String two = none + "2026-12-21,1\n2026-12-22,2\n";
        // of the three rows of one partition, and none of the other
        String partsTwo = none + "2026-12-21,1\n2026-12-21,4\n";
        String partsOne = none + "2026-12-21,1\n";
        // a first one has no rows to keep, and an empty one is refused as one is where no share is said
        assertTrue(HistoryLoads.refused("empty", () -> p.load(null, "ALL_OF", none, "OVER", six, "PARTS", six, "PARTS_OVER",
                six, "FEW", none)).contains(".csv' is empty: say that it may be (\"mayBeEmpty\": [\"ALL_OF\"])"));
        p.load("first", "ALL_OF", six, "OVER", six, "PARTS", six, "PARTS_OVER", six, "FEW", six);
        List<String> kept = p.everything();
        Map<String, String> enough = Map.of("ALL_OF", three, "OVER", three, "PARTS", partsTwo, "PARTS_OVER", partsTwo, "FEW",
                none);
        String may = ", and its ingest keeps at least 50%: say that it may (\"mayBeEmpty\": [\"";
        Map<String, List<String>> refused = Map.of(
                "ALL_OF", List.of(two, "would leave 2 of the 6 rows it has now"),
                "OVER", List.of(two, "would leave 2 of the 6 rows it has now"),
                "PARTS", List.of(partsOne, "would leave 1 of the 3 rows that the partitions it replaces (by DAY) have now"),
                "PARTS_OVER", List.of(partsOne, "would leave 1 of the 3 rows that the partitions it replaces (by DAY) have"
                        + " now"));
        for (Map.Entry<String, List<String>> of : refused.entrySet()) {
            for (int i = 0; i < of.getValue().size(); i += 2) {
                Map<String, String> files = new java.util.HashMap<>(enough);
                files.put(of.getKey(), of.getValue().get(i));
                String said = HistoryLoads.refused(of.getKey(), () -> p.load(null, delivery(files)));
                assertTrue(said.contains("the snapshot of " + of.getKey() + " " + of.getValue().get(i + 1) + may + of.getKey()
                        + "\"])"), said);
            }
        }
        // one with no row at all is told as one is where no share is said
        assertTrue(HistoryLoads.refused("none", () -> p.load(null, "ALL_OF", none, "OVER", three, "PARTS", partsTwo,
                "PARTS_OVER", partsTwo, "FEW", none)).contains(".csv' is empty: say that it may be (\"mayBeEmpty\": [\"ALL_OF\"])"));
        assertEquals(kept, p.everything());
        // incoming, inserted, updated, terminated: half of a table's rows, and more than half of one partition's
        assertEquals(List.of("ALL_OF,2,false,3,1,0,4", "FEW,2,false,0,0,0,6", "OVER,2,false,3,1,2,4",
                "PARTS,2,false,2,1,0,2", "PARTS_OVER,2,false,2,1,1,2"), p.load("enough", delivery(enough)));
        // told of one, a load leaves what it has of that one; the share is still asked of the others
        assertEquals(List.of("ALL_OF,3,false,0,0,0,3", "FEW,3,false,0,0,0,0", "OVER,3,false,0,0,0,3",
                "PARTS,3,false,1,0,0,1", "PARTS_OVER,3,false,1,0,1,1"), p.loadMaybeEmpty("told", "ALL_OF", none, "OVER", none,
                        "PARTS", partsOne, "PARTS_OVER", partsOne, "FEW", none));
    }

    private static String[] delivery(Map<String, String> files) {
        return files.entrySet().stream().flatMap(f -> java.util.stream.Stream.of(f.getKey(), f.getValue())).toArray(
                String[]::new);
    }

    /** So is one that overwrites, whichever way its rows reach its table. */
    @Test
    void anEmptySnapshotThatOverwritesIsRefusedToo() throws Exception {
        HistoryLoads.Project p = project("[ PLAIN( ID: BigInt[1] ) pk=[ ID ]" + OVERWRITE + "; ORDERED( ID: BigInt[1] )"
                + " pk=[ ID ] storageLayoutClusterColumns=[ ID ]" + OVERWRITE + "; ]");
        p.load("day", "PLAIN", "ID\n1\n", "ORDERED", "ID\n1\n");
        List<String> kept = p.everything();
        assertTrue(HistoryLoads.refused("plain", () -> p.load(null, "PLAIN", "ID\n", "ORDERED", "ID\n2\n")).contains(
                ".csv' is empty: say that it may be (\"mayBeEmpty\": [\"PLAIN\"])"));
        assertTrue(HistoryLoads.refused("ordered", () -> p.load(null, "PLAIN", "ID\n2\n", "ORDERED", "ID\n")).contains(
                ".csv' is empty: say that it may be (\"mayBeEmpty\": [\"ORDERED\"])"));
        assertEquals(kept, p.everything());
    }

    /** A snapshot with no id that landed before is that one while the rows it left are as they were. Once a batch has
     *  changed them its file does not say whether it comes late or the data has gone back to it. */
    @Test
    void anOldSnapshotNeedsAnIdOnceItsRowsHaveChanged() throws Exception {
        needsAnIdOnceItsRowsHaveChanged("");
    }

    @Test
    void anOldSnapshotThatOverwritesNeedsAnIdOnceItsRowsHaveChanged() throws Exception {
        needsAnIdOnceItsRowsHaveChanged(OVERWRITE);
    }

    private void needsAnIdOnceItsRowsHaveChanged(String option) throws Exception {
        HistoryLoads.Project p = project("[ T( ID: BigInt[1], N: BigInt ) pk=[ ID ]" + option + "; ]");
        String none = "ID,N\n";
        String monday = none + "1,10\n2,10\n";
        String tuesday = none + "1,10\n";
        p.load(null, "T", monday);
        assertEquals(List.of("T,1,true,2,2,0,0"), p.load(null, "T", monday));
        p.load(null, "T", tuesday);
        refusesTheOld("T", p, "T", monday);
        assertEquals("T,2,true", p.load(null, "T", tuesday).getFirst().substring(0, 8));
        assertEquals("T,3,false", p.load("back to Monday's", "T", monday).getFirst().substring(0, 9));
        assertEquals("T,1,true", p.load(null, "T", monday).getFirst().substring(0, 8));
        assertEquals(List.of("1,10", "2,10"), p.rows("SELECT id, n FROM t WHERE lake_out_id = 999999999 ORDER BY id"));
        refusesTheOld("T", p, "T", tuesday);
        assertEquals(List.of("T,4,false,0,0,0,2"), p.loadMaybeEmpty(null, "T", none));
        assertEquals(List.of("T,4,true,0,0,0,2"), p.loadMaybeEmpty(null, "T", none));
        p.load("Tuesday's again", "T", tuesday);
        refusesTheOld("T", p, "T", none);
        // one with an id is that delivery whatever has landed since
        assertEquals("T,3,true", p.load("back to Monday's", "T", monday).getFirst().substring(0, 8));
        assertEquals(List.of("1,10"), p.rows("SELECT id, n FROM t WHERE lake_out_id = 999999999"));
    }

    /** Of a partitioned dataset, once its own partitions' rows have changed. */
    @Test
    void anOldPartitionNeedsAnIdOnceItsRowsHaveChanged() throws Exception {
        for (String option : List.of("", OVERWRITE)) {
            HistoryLoads.Project parts = project("[ T( DAY: Int[1], N: BigInt ) pk=[ DAY ] ingestPartitionColumns=[ DAY ]"
                    + option + "; ]");
            parts.load(null, "T", "DAY,N\n1,10\n");
            parts.load(null, "T", "DAY,N\n2,10\n");
            assertEquals(List.of("T,1,true,1,1,0,0"), parts.load(null, "T", "DAY,N\n1,10\n"));
            parts.load(null, "T", "DAY,N\n1,11\n");
            refusesTheOld("T", parts, "T", "DAY,N\n1,10\n");
            assertEquals(List.of("T,2,true,1,1,0,0"), parts.load(null, "T", "DAY,N\n2,10\n"));
        }
    }

    /** A partition its file says and the batch it landed in left as it was, since that one compared: its row has changed all
     *  the same, now that each batch overwrites. */
    @Test
    void anOldPartitionNeedsAnIdOnceItsDatasetOverwrites() throws Exception {
        HistoryLoads.Db database = on.database();
        String datasets = "[ T( DAY: Int[1], N: BigInt ) pk=[ DAY ] ingestPartitionColumns=[ DAY ]%s; U( ID: Int[1] ) pk=[ ID ]; ]";
        HistoryLoads.Project compares = project(database, datasets.formatted(""), "");
        HistoryLoads.Project overwrites = project(database, datasets.formatted(OVERWRITE), "");
        String old = "DAY,N\n1,10\n2,20\n";
        compares.load(null, "T", "DAY,N\n1,10\n2,10\n", "U", "ID\n1\n");
        assertEquals(List.of("T,2,false,2,0,1,0", "U,2,false,1,1,0,1"), compares.load(null, "T", old, "U", "ID\n2\n"));
        compares.load(null, "T", "DAY,N\n1,99\n", "U", "ID\n3\n");
        refusesTheOld("T", overwrites, "T", old, "U", "ID\n2\n");
        refusesTheOld("T", overwrites, "T", old, "U", "ID\n4\n");
        assertEquals(List.of("T,4,false,2,0,2,0", "U,4,false,1,1,0,1"), overwrites.load("again", "T", old, "U", "ID\n4\n"));
        assertEquals(List.of("T,5,false,2,0,2,0", "U,5,false,1,1,0,1"), overwrites.load(null, "T", old, "U", "ID\n5\n"));
    }

    /** Each file for itself, whatever it comes with and whether or not it had an id before. */
    @Test
    void anOldFileNeedsAnIdWhateverItComesWith() throws Exception {
        HistoryLoads.Project two = project("[ A( ID: BigInt[1] ) pk=[ ID ]; B( ID: BigInt[1] ) pk=[ ID ]; ]");
        two.load("Monday's", "A", "ID\n1\n", "B", "ID\n1\n");
        two.load(null, "A", "ID\n1\n", "B", "ID\n2\n");
        refusesTheOld("B", two, "A", "ID\n1\n", "B", "ID\n1\n");
        refusesTheOld("B", two, "A", "ID\n3\n", "B", "ID\n1\n");
        assertEquals(List.of("A,3,false,1,1,0,1", "B,3,false,1,0,0,0"), two.load(null, "A", "ID\n3\n", "B", "ID\n2\n"));
        refusesTheOld("A", two, "A", "ID\n1\n", "B", "ID\n4\n");
    }

    static void refusesTheOld(String dataset, HistoryLoads.Project p, String... delivery) {
        List<String> landed = p.everything();
        assertTrue(HistoryLoads.refused(dataset, () -> p.loadMaybeEmpty(null, delivery)).contains("the file for " + dataset
                + " landed before, and its rows or how it is read have changed since: to land it again, give it an id of its"
                + " own (\"request\")"));
        assertEquals(landed, p.everything());
    }

    /** Files with no id, most of them sent before: each is refused, or its table holds just the rows it has. */
    @Test
    void aFileThatIsNotRefusedIsWhatItsTableHolds() throws Exception {
        notRefusedIsWhatItHolds("");
    }

    @Test
    void aFileThatIsNotRefusedIsWhatItsOverwrittenTableHolds() throws Exception {
        notRefusedIsWhatItHolds(OVERWRITE);
    }

    @Test
    void aFileThatIsNotRefusedIsWhatItsPartitionsHold() throws Exception {
        notRefusedIsWhatItHolds(PARTITIONED);
    }

    @Test
    void aFileThatIsNotRefusedIsWhatItsOverwrittenPartitionsHold() throws Exception {
        notRefusedIsWhatItHolds(PARTITIONED + OVERWRITE);
    }

    private void notRefusedIsWhatItHolds(String options) throws Exception {
        Random random = new Random(20261223);
        HistoryLoads.Project p = project("[ T" + COLUMNS + options + "; ]");
        List<Map<String, String>> sent = new ArrayList<>();
        Map<String, String> open = new TreeMap<>();
        Map<String, Integer> answers = new TreeMap<>();
        for (int i = 0; i < on.sent(30); i++) {
            Map<String, String> file = i % 3 == 0 ? snapshot(random) : sent.get(random.nextInt(sent.size()));
            sent.add(file);
            String answer;
            try {
                answer = p.loadMaybeEmpty(null, "T", csv(file)).getFirst().split(",")[2];
                open.keySet().removeIf(k -> !options.startsWith(PARTITIONED) || file.keySet().stream().anyMatch(f ->
                        f.charAt(0) == k.charAt(0)));
                open.putAll(file);
            } catch (DataError e) {
                answer = "refused";
            }
            answers.merge(answer, 1, Integer::sum);
            assertEquals(open.values().stream().sorted().toList(), sorted(p.rows(rows("T", OPEN))), "after " + i + ", "
                    + answer);
        }
        assertEquals(List.of("false", "refused", "true"), List.copyOf(answers.keySet()), answers.toString());
    }

    /** A batch that breaks once another dataset's rows are closed and added leaves every row as it was. */
    @Test
    void aSnapshotThatBreaksLeavesNothing() throws Exception {
        whatBreaksLeavesNothing("", "0,0,0");
    }

    @Test
    void anOverwritingSnapshotThatBreaksLeavesNothing() throws Exception {
        whatBreaksLeavesNothing(OVERWRITE, "0,2,0");
    }

    private void whatBreaksLeavesNothing(String option, String again) throws Exception {
        String columns = "( ID: Varchar(8)[1], N: BigInt ) pk=[ ID ]" + option + "; ";
        HistoryLoads.Project p = project("[ FIRST" + columns + "SECOND" + columns + "]");
        String first = "ID,N\na,1\nb,1\n";
        p.load(null, "FIRST", first, "SECOND", first);
        List<String> landed = p.everything();
        for (String second : List.of("ID,N\n", "ID,N\na,1\na,2\n", "ID,N\n,1\n", "ID,N\na,x\n", "N\n1\n", "")) {
            HistoryLoads.refused(second, () -> p.load(null, "FIRST", "ID,N\na,2\nc,1\n", "SECOND", second));
            assertEquals(landed, p.everything(), second);
        }
        assertEquals(List.of("FIRST,2,false,2,1,1,1", "SECOND,2,false,2," + again), p.load(null, "FIRST",
                "ID,N\na,2\nc,1\n", "SECOND", first));
    }

    // ---- what reads it

    /** A key has a row for each of its versions, so a class read over them all gives each version its own total. */
    @Test
    void aClassOverEveryVersionTotalsEachAlone() throws Exception {
        if (!on.itsConnectionFindsThem()) {
            return;
        }
        HistoryLoads.Db database = on.database();
        HistoryLoads.Project p = project(database, "[ BOOKS( ID: BigInt[1], NAME: Varchar(20) ) pk=[ ID ]; LINES( ID:"
                + " BigInt[1], BOOK: BigInt, QTY: BigInt ) pk=[ ID ]; ]", """

                ###Pure
                Class t::Book { name: String[1]; from: Integer[1]; lines: t::Line[*]; }
                Class t::Line { qty: Integer[1]; }

                ###Relational
                Database t::Store
                (
                  include Ingest t::Snap
                  Join BookLines(BOOKS.ID = LINES.BOOK and LINES.LAKE_IN_ID <= BOOKS.LAKE_OUT_ID
                    and LINES.LAKE_OUT_ID >= BOOKS.LAKE_IN_ID)
                )

                ###Mapping
                Mapping t::Books
                (
                  t::Book: Relational { ~mainTable [t::Store] BOOKS name: BOOKS.NAME, from: BOOKS.LAKE_IN_ID,
                    lines: [t::Store] @BookLines }
                  t::Line: Relational { ~mainTable [t::Store] LINES qty: LINES.QTY }
                )

                ###Connection
                RelationalDatabaseConnection t::Kept { store: t::Store; %s }

                ###Runtime
                Runtime t::OnHistory { mappings: [ t::Books ]; connections: [ t::Store: [ kept: t::Kept ] ]; }
                """.formatted(database.body()).replace("BOOKS", database.table("BOOKS")).replace("LINES",
                        database.table("LINES")));
        String lines = "ID,BOOK,QTY\n1,1,10\n2,1,5\n3,2,7\n";
        p.load(null, "BOOKS", "ID,NAME\n1,rates\n2,fx\n", "LINES", lines);
        p.load(null, "BOOKS", "ID,NAME\n1,Rates\n2,fx\n", "LINES", lines);
        assertEquals(List.of("name,from,total", "Rates,2,15", "fx,1,7", "rates,1,15"), p.query("|t::Book.all()->project(~[name:"
                + " x|$x.name, from: x|$x.from, total: x|$x.lines.qty->sum()])->sort(~name->ascending())", "t::OnHistory"));
    }
}
