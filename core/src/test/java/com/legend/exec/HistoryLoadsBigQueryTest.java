// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.RunControl;
import com.legend.error.DataError;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.result.Output;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testbackend.TestSessions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link HistoryLoads} on the BigQuery project whose properties file the run names ({@code BigQueryBackend}): each test
 *  in datasets of its own. A load signs in by itself, with the credentials the environment names; the test asks what it
 *  left on the suite's one session. */
class HistoryLoadsBigQueryTest extends HistoryLoads {

    /** The dataset the suite's session is in. */
    private static String in = "";

    private final List<String> made = new ArrayList<>();

    @Override
    DatabaseType type() {
        return DatabaseType.BigQuery;
    }

    /** {@inheritDoc} A dataset of the test's own, the one its connection names: the tests spell its tables' names as they
     *  like. */
    @Override
    boolean tellsARow() {
        return false;
    }

    @Override
    Db database() {
        String own = OWN + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        made.add(own);
        sentInItsRate(() -> account().execute("CREATE SCHEMA " + own + " OPTIONS (is_case_insensitive = TRUE)"));
        return new Db(connection(own), own);
    }

    private static String connection(String dataset) {
        return """
                type: BigQuery;
                specification: BigQuery { projectId: '%s'; defaultDataset: '%s'; };
                auth: GCPApplicationDefaultCredentials;
                """.formatted(TestBackends.cloudAccounts().getProperty("bigquery.projectId"), dataset);
    }

    /** The suite's session: one in which a setting lasts from one statement to the next. */
    private static Sessions.Session held() {
        return TestBackends.heldSystem(DatabaseType.BigQuery);
    }

    private static Fixture account() {
        return Fixture.on(held(), DatabaseType.BigQuery);
    }

    /** {@code asked}'s answer, asked again while BigQuery refuses it as one request too many of its user in a second:
     *  every BigQuery suite of CI's signs in as the one user, many tests of each at once. */
    private static <T> T inItsRate(Supplier<T> asked) {
        for (int left = 30;; left--) {
            try {
                return asked.get();
            } catch (RuntimeException refused) {
                if (left == 0 || !words(refused).contains("too many api requests")) {
                    throw refused;
                }
            }
            try {
                Thread.sleep(1000 + System.nanoTime() % 1000);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(stopped);
            }
        }
    }

    private static void sentInItsRate(Runnable sent) {
        inItsRate(() -> {
            sent.run();
            return true;
        });
    }

    private static String words(Throwable refused) {
        return refused == null ? "" : refused.getMessage() + " " + words(refused.getCause());
    }

    @AfterEach
    void drop() {
        for (String own : made) {
            for (List<String> dataset : texts(held(), "SELECT schema_name FROM INFORMATION_SCHEMA.SCHEMATA WHERE"
                    + " STARTS_WITH(schema_name, '" + own + "')")) {
                sentInItsRate(() -> account().execute("DROP SCHEMA " + dataset.getFirst() + " CASCADE"));
            }
        }
    }

    @Override
    Sessions.Session session(Project p, boolean toChange) {
        String own = Objects.requireNonNull(p.database.own());
        if (!in.equals(own)) {
            sentInItsRate(() -> account().execute("SET @@dataset_id = '" + own + "'"));
            in = own;
        }
        return held();
    }

    /** {@inheritDoc} Its server signs in to no such database, so on the suite's session. */
    @Override
    void answer(Project p, String query, String runtime, Output output) throws IOException {
        try (Sessions.Session held = session(p, false)) {
            Execution.run(Compiler.query(p.ctx, query), runtime, SessionSource.given(held), PlanSessions.refusing("a read"),
                    ProductRun.Establish.AS_GIVEN, output);
        }
    }

    private static final Pattern ITS_OWN_WORDS = Pattern.compile("'[^']*'|\"([^\"]*)\"|\\bVARCHAR\\b|information_schema\\.tables"
            + "|current_schema\\(\\)");

    @Override
    boolean datesAClass() {
        return false;
    }

    /** {@inheritDoc} A name goes between backquotes, and every change says which rows. */
    @Override
    String asked(String sql) {
        String asked = ITS_OWN_WORDS.matcher(sql).replaceAll((MatchResult m) -> switch (m.group()) {
            case "VARCHAR" -> "STRING";
            case "information_schema.tables" -> "`region-us`.INFORMATION_SCHEMA.TABLES";
            case "current_schema()" -> "@@dataset_id";
            default -> Matcher.quoteReplacement(m.group(1) == null ? m.group() : "`" + m.group(1) + "`");
        });
        return asked.matches("(UPDATE|DELETE) .*") && !asked.contains(" WHERE ") ? asked + " WHERE TRUE" : asked;
    }

    /** {@inheritDoc} Its driver tells a statement's columns only once it has run. */
    @Override
    List<List<String>> texts(Sessions.Session session, String sql) {
        return inItsRate(() -> TestSessions.refereeTexts(session, sql));
    }

    @Override
    String member(String column, String... names) {
        String path = "'$." + String.join(".", names) + "'";
        return "COALESCE(JSON_VALUE(" + column + ", " + path + "), TO_JSON_STRING(JSON_QUERY(" + column + ", " + path + ")))";
    }

    /** {@inheritDoc} A time ends in no zeros. */
    @Override
    String cell(String text) {
        return said(text).replaceAll("(:\\d\\d(?:\\.\\d*[1-9])?)\\.?0+$", "$1");
    }

    /** {@inheritDoc} Not here so far. */
    @Override
    boolean namesOthersTables() {
        return false;
    }

    /** {@inheritDoc} A table once made stays, so a batch refused after leaves those it made, with no rows, and says of its
     *  ingest that no batch of it has landed. */
    @Override
    List<String> held(String table, List<String> rows) {
        List<String> landed = rows.stream().filter(r -> !table.toLowerCase(Locale.ROOT).contains("\"batch_lock_")
                || !r.equals("0")).toList();
        return landed.isEmpty() ? List.of() : super.held(table, landed);
    }

    /** {@inheritDoc} Each has a table of its own. */
    @Override
    List<String> last(Project p, String... ingests) {
        return p.rows(Arrays.stream(ingests).map(i -> "SELECT '" + i + "', batch_id FROM batch_lock_" + i.replace("::", "__"))
                .collect(Collectors.joining(" UNION ALL ")) + " ORDER BY 1");
    }

    /** {@inheritDoc} A text's column has no length here. */
    @Override
    boolean tellsALongerTextApart() {
        return false;
    }

    /** {@inheritDoc} Not yet: a batch is one text here, and a view's has not been written. */
    @Override
    boolean landsViews() {
        return false;
    }

        @Override
    boolean holdsRowsToAKey() {
        return false;
    }

/** {@inheritDoc} Not here: a table's key is not read from what a load asks of its table. */
    @Override
    boolean holdsATableToItsKey() {
        return false;
    }

    /** {@inheritDoc} Fewer: each takes many seconds here, and the longest case is to end within CI's time for a job. */
    @Override
    int sent(int random) {
        return Math.min((random + 3) / 4, 11);
    }

    @Override
    void landed(int loads) {
        assertEquals(6, loads, "each was sent again until its turn came");
    }

    /** {@inheritDoc} A decimal's last digits only where they are not zero. */
    @Override
    String asItsDriverWrites(String line) {
        return line.replaceAll("\\.0+(?=,|$)", "");
    }

    /** {@inheritDoc} BigQuery's loader takes it for text of the first value, and that value's quotes with it. */
    @Override
    boolean readsPastAByteOrderMark() {
        return false;
    }

    /** {@inheritDoc} BigQuery's loader makes every line's end a line feed, inside a value in quotes too. */
    @Override
    boolean keepsACarriageReturnInAValue() {
        return false;
    }

    @Override
    boolean keepsADocumentsText() {
        return false;
    }

    @Override
    boolean takesALooseDocument() {
        return false;
    }

    /** {@inheritDoc} No: a number is a whole one of 64 bits, or a double. */
    @Override
    boolean keepsADocumentsEveryDigit() {
        return false;
    }

    /** Each file of the readers' own lands as it is written, or is refused by its name. */
    @Test
    void itsReaderLandsTheReadersOwnAsWrittenOrRefusesThem() throws Exception {
        // the last two are a quote that is not a value's first or last character, and a blank after one: its loader
        // reads each its own way, so lite gives it only files written by the rule
        Set<String> refused = Set.of("\uFEFFID,N\na,1\n", "ID,N\n\na,1\n", "ID,N\na,1,\n", "ID,N\na,1.0\n",
                "ID,N\n5\",1\n6\",2\n", "ID,N\n\"a\" ,1\n");
        for (var file : READERS_OWN.entrySet()) {
            if (refused.contains(file.getKey())) {
                String said = String.valueOf(assertThrows(DataError.class, () -> readersOwn(file.getKey()), file.getKey())
                        .getMessage());
                assertTrue(names(said, "T"), said);
            } else {
                assertEquals(file.getValue(), readersOwn(file.getKey()), file.getKey());
            }
        }
    }

    /** A file in another encoding than UTF-8 is refused by its name, and none of its letters read as others. */
    @Test
    void aFileIsInUtf8() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( NAME: String ); ]");
        encoding = StandardCharsets.ISO_8859_1;
        String said = String.valueOf(assertThrows(DataError.class, () -> p.load(null, "T", "NAME\nJos\u00e9\n")).getMessage());
        assertTrue(names(said, "T"), said);
        assertEquals(List.of(), p.everything());
    }

    /** A load is in the part of the world its connection's dataset is in, where an ingest of no dataset group lands. The
     *  suite's own session is in another, so one that is in none asks. */
    @Test
    void aDatasetIsLoadedWhereItIs() throws Exception {
        Sessions.Session anywhere = TestBackends.of(type()).openSession();
        Fixture account = Fixture.on(anywhere, type());
        String own = OWN + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        account.execute("CREATE SCHEMA " + own + " OPTIONS (location = 'EU')");
        try {
            Project p = new Project(new Db(connection(own), null), "t::There", "datasetGroup=" + own + "_more [ T( ID: Varchar(3),"
                    + " N: BigInt ); ]");
            assertEquals(List.of("T,1,false,2,2,0,0"), p.load(null, "T", "ID,N\na,1\nb,2\n"));
            assertEquals(List.of(List.of("a", "1", "1"), List.of("b", "2", "1")), texts(anywhere, "SELECT ID, N, LAKE_IN_ID"
                    + " FROM " + own + "_more.T ORDER BY ID"));
        } finally {
            account.execute("DROP SCHEMA IF EXISTS " + own + "_more CASCADE");
            account.execute("DROP SCHEMA " + own + " CASCADE");
        }
    }

    /** A table that keeps a key's versions lies by its partitions, then by when each row ended; and a load names its own
     *  days to BigQuery, which then reads those alone. */
    @Test
    void aMilestonedTableLiesByItsPartitions() throws Exception {
        Project p = new Project(database(), "t::Days", "Delta<" + HEADED + "> writeMode=BatchMilestoned", "[ T( DAY: StrictDate[1], ID:"
                + " BigInt[1], N: BigInt ) pk=[ DAY, ID ] ingestPartitionColumns=[ DAY ]; ]", "");
        assertEquals(List.of("T,1,false,3,3,0,0"), p.load(null, "T", "DAY,ID,N\n2026-12-21,1,1\n2026-12-21,2,1\n2026-12-22,1,1\n"));
        assertEquals(List.of("T,2,false,2,1,1,0"), p.load(null, "T", "DAY,ID,N\n2026-12-22,1,2\n2026-12-23,1,1\n"));
        assertEquals(List.of("DAY,1", "LAKE_OUT_ID,2"), p.rows("SELECT column_name, clustering_ordinal_position FROM"
                + " INFORMATION_SCHEMA.COLUMNS WHERE table_name = 'T' AND clustering_ordinal_position IS NOT NULL ORDER BY 2"));
        assertEquals(List.of("2026-12-21,1,1,1,999999999", "2026-12-21,2,1,1,999999999", "2026-12-22,1,1,1,1",
                "2026-12-22,1,2,2,999999999", "2026-12-23,1,1,2,999999999"), p.rows("SELECT day, id, n, lake_in_id, lake_out_id"
                        + " FROM t ORDER BY 1, 2, 4"));
    }

    /** A file with more values of the column its table lies by than a statement is told, or with one too long to tell,
     *  is compared with all its table keeps: it closes what it changed and adds nothing twice. */
    @Test
    void aFileOfMoreValuesThanAStatementIsToldIsComparedWithAllItsTableKeeps() throws Exception {
        Db database = database();
        Project p = new Project(database, "t::Many", "Delta<" + HEADED + "> writeMode=BatchMilestoned", "[ T( ID: BigInt[1], N: BigInt )"
                + " pk=[ ID ] storageLayoutClusterColumns=[ ID ]; ]", "");
        StringBuilder first = new StringBuilder("ID,N\n");
        StringBuilder second = new StringBuilder("ID,N\n");
        for (int id = 1; id <= 2500; id++) {
            first.append(id).append(",1\n");
            second.append(id).append(id <= 3 ? ",2\n" : ",1\n");
        }
        assertEquals(List.of("T,1,false,2500,2500,0,0"), p.load(null, "T", first.toString()));
        assertEquals(List.of("T,2,false,2500,0,3,0"), p.load(null, "T", second.toString()));
        assertEquals(List.of("2503,2500,2500"), p.rows("SELECT count(*), count(DISTINCT id), sum(CASE WHEN lake_out_id ="
                + " 999999999 THEN 1 ELSE 0 END) FROM t"));
        Project q = new Project(database, "t::Long", "Delta<" + HEADED + "> writeMode=BatchMilestoned", "[ U( ID: Varchar(300)[1], N:"
                + " BigInt ) pk=[ ID ] storageLayoutClusterColumns=[ ID ]; ]", "");
        String longer = "k".repeat(260);
        assertEquals(List.of("U,1,false,2,2,0,0"), q.load(null, "U", "ID,N\n" + longer + ",1\nb,1\n"));
        assertEquals(List.of("U,2,false,2,0,1,0"), q.load(null, "U", "ID,N\n" + longer + ",2\nb,1\n"));
        assertEquals(List.of("3,2,2"), q.rows("SELECT count(*), count(DISTINCT id), sum(CASE WHEN lake_out_id = 999999999"
                + " THEN 1 ELSE 0 END) FROM u"));
    }

    /** The lists a batch's statements are told share one room, whatever its files hold: a list at the room's edge is
     *  told, and lists that together would pass it are left out, their file landing all the same. */
    @Test
    void theListsABatchIsToldShareOneRoom() throws Exception {
        Db database = database();
        Project one = new Project(database, "t::Edge", "Delta<" + HEADED + "> writeMode=BatchMilestoned", "[ X( ID: Varchar(200)[1], N:"
                + " BigInt ) pk=[ ID ] storageLayoutClusterColumns=[ ID ]; ]", "");
        Project three = new Project(database, "t::Wide", "Delta<" + HEADED + "> writeMode=BatchMilestoned", "[ W( A: Varchar(250)[1], B:"
                + " Varchar(250)[1], C: Varchar(250)[1], N: BigInt ) pk=[ A, B, C ] storageLayoutClusterColumns=[ A, B, C ]; ]",
                "");
        StringBuilder edge = new StringBuilder("ID,N\n");
        StringBuilder wide = new StringBuilder("A,B,C,N\n");
        for (int i = 0; i < 2000; i++) {
            String id = String.format(Locale.ROOT, "%06d", i);
            edge.append("x".repeat(184)).append(id).append(",1\n");
            wide.append("a".repeat(235)).append(id).append(',').append("b".repeat(235)).append(id).append(',')
                    .append("c".repeat(235)).append(id).append(",1\n");
        }
        assertEquals(List.of("X,1,false,2000,2000,0,0"), one.load(null, "X", edge.toString()));
        assertEquals(List.of("X,2,false,2000,0,1,0"), one.load(null, "X", edge.toString().replace("000007,1\n", "000007,2\n")));
        assertEquals(List.of("2001,2000,2000"), one.rows("SELECT count(*), count(DISTINCT id), sum(CASE WHEN lake_out_id ="
                + " 999999999 THEN 1 ELSE 0 END) FROM x"));
        assertEquals(List.of("W,1,false,2000,2000,0,0"), three.load(null, "W", wide.toString()));
        assertEquals(List.of("W,2,false,2000,0,1,0"), three.load(null, "W", wide.toString().replace("000007,1\n",
                "000007,2\n")));
        assertEquals(List.of("2001,2000"), three.rows("SELECT count(*), sum(CASE WHEN lake_out_id = 999999999 THEN 1 ELSE 0"
                + " END) FROM w"));
    }

    /** A run stopped while its batch's text runs: BigQuery is not told to stop it, since a text stopped inside its
     *  transaction keeps its tables. The batch lands whole, and the next load is not kept waiting. */
    @Test
    void aLoadStoppedWhileItsBatchRunsLandsAndHoldsNothing() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt ); ]");
        Planned load = p.planned(null, "T", "ID\n1\n2\n");
        RunControl control = new RunControl();
        CompletableFuture<List<String>> running = CompletableFuture.supplyAsync(() -> {
            try {
                return load.run(control);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        while (!running.isDone() && !at("com.legend.exec.BigQueryCells", null)) {
            Thread.onSpinWait();
        }
        while (!running.isDone() && (at("com.legend.exec.BigQueryCells", null) || !at("com.legend.exec.JdbcStatements",
                "send"))) {
            Thread.onSpinWait();
        }
        // its text takes some nine seconds: its transaction is open about now
        Thread.sleep(5000);
        control.stop(RunControl.Reason.GONE);
        try {
            running.get(120, TimeUnit.SECONDS);
        } catch (ExecutionException stopped) {
            assertInstanceOf(RunControl.Stopped.class, stopped.getCause());
        }
        assertEquals(List.of("2"), p.rows("SELECT count(*) FROM t WHERE lake_in_id = 1"));
        CompletableFuture<List<String>> next = CompletableFuture.supplyAsync(() -> {
            try {
                return p.load(null, "T", "ID\n3\n");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertEquals(List.of("T,2,false,1,1,0,0"), next.get(90, TimeUnit.SECONDS));
    }

    /** Whether a thread is in a method of {@code type}, {@code method} where one is named. */
    private static boolean at(String type, String method) {
        return Thread.getAllStackTraces().values().stream().flatMap(Arrays::stream).anyMatch(at -> at.getClassName()
                .startsWith(type) && (method == null || at.getMethodName().equals(method)));
    }

    /** A run stopped while its file is sent: the sending ends, nothing is left, and the next load lands. */
    @Test
    void aLoadStoppedWhileItsFileIsSentLeavesNothing() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt, NAME: String ); ]");
        StringBuilder rows = new StringBuilder("ID,NAME\n");
        for (int i = 0; i < 1_000_000; i++) {
            rows.append(i).append(",a name long enough to take a while\n");
        }
        Planned load = p.planned(null, "T", rows.toString());
        RunControl control = new RunControl();
        CompletableFuture<List<String>> running = CompletableFuture.supplyAsync(() -> {
            try {
                return load.run(control);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        while (!running.isDone() && !beingSent()) {
            Thread.onSpinWait();
        }
        control.stop(RunControl.Reason.GONE);
        assertInstanceOf(RunControl.Stopped.class, assertThrows(ExecutionException.class, () -> running.get(20,
                TimeUnit.SECONDS)).getCause());
        assertEquals(List.of(), p.everything());
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "ID,NAME\n1,\n"));
    }

    /** Whether a thread is handing a file's bytes to the driver's client. */
    private static boolean beingSent() {
        return Thread.getAllStackTraces().values().stream().flatMap(Arrays::stream).anyMatch(at -> at.getClassName().equals(
                "com.legend.exec.BigQueryCells"));
    }
}
