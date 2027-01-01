// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.executionplan.DataRef;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.planner.DeploymentCommand;
import com.legend.planner.DeploymentCommand.DatasetFile;
import com.legend.result.Output;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testbackend.TestSessions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link HistoryLoads} on the Databricks account whose properties file the run names ({@code DatabricksBackend}), in
 *  ordinary tables: each test in schemas of its own, and its files in a folder of its own, all taken away after it. Only
 *  these tests load there: whoever asks for a load is refused ({@link #aLoadThereIsRefused}). */
class HistoryLoadsDatabricksTest extends HistoryLoads {

    private static final String FOLDER = "/FileStore/";
    private static final HttpClient FILES = HttpClient.newBuilder().proxy(java.net.ProxySelector.getDefault()).build();

    private final List<String> made = new ArrayList<>();

    @Override
    DatabaseType type() {
        return DatabaseType.Databricks;
    }

    @Override
    boolean tellsARow() {
        return false;
    }

    @Override
    Db database() {
        String own = OWN + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        made.add(own);
        account().execute("CREATE SCHEMA " + own);
        return new Db("type: Databricks;\n" + TestBackends.of(DatabaseType.Databricks).specificationAndAuth() + ";", own);
    }

    /** {@inheritDoc} Signed in by the tests. */
    @Override
    Supplier<Sessions.Session> signedIn() {
        return TestBackends.of(DatabaseType.Databricks)::openOwnSession;
    }

    /** The suite's session. */
    private static Fixture account() {
        return Fixture.on(TestBackends.of(DatabaseType.Databricks).openSession());
    }

    /** {@code sql}'s rows: its driver tells a SHOW's columns only once it has run. */
    private static List<List<String>> asked(Sessions.Session session, String sql) {
        return TestSessions.refereeTexts(session, sql);
    }

    /** {@inheritDoc} Its address: the test puts it there, as anybody puts one. */
    @Override
    DatasetFile given(Project p, Path file, DataRef ref) throws IOException {
        return DatasetFile.Located.of(put(p, file, file.getFileName().toString()), ref.digest(), false);
    }

    /** {@code file} put into {@code p}'s folder as {@code name}: its address. */
    private static String put(Project p, Path file, String name) throws IOException {
        String path = FOLDER + p.database.own() + "/" + name;
        dbfs("put", Map.of("path", path, "contents", Base64.getEncoder().encodeToString(Files.readAllBytes(file)),
                "overwrite", true));
        return "dbfs:" + path;
    }

    private static void dbfs(String does, Map<String, Object> asked) throws IOException {
        Properties p = TestBackends.cloudAccounts();
        try {
            HttpResponse<String> said = FILES.send(HttpRequest.newBuilder(URI.create("https://" + p.getProperty(
                    "databricks.hostname") + "/api/2.0/dbfs/" + does)).header("Authorization", "Bearer " + p.getProperty(
                            "databricks.property.PWD")).POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(asked)))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, said.statusCode(), "dbfs/" + does);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(stopped);
        }
    }

    @AfterEach
    void drop() throws IOException {
        for (String own : made) {
            for (List<String> schema : asked(TestBackends.of(DatabaseType.Databricks).openSession(), "SHOW SCHEMAS LIKE '"
                    + own.toLowerCase(Locale.ROOT) + "*'")) {
                account().execute("DROP SCHEMA " + schema.getFirst() + " CASCADE");
            }
            dbfs("delete", Map.of("path", FOLDER + own, "recursive", true));
        }
    }

    @Override
    Sessions.Session session(Project p, boolean toChange) {
        Sessions.Session held = TestBackends.of(DatabaseType.Databricks).openSession();
        Fixture.on(held).execute("USE SCHEMA " + p.database.own());
        return held;
    }

    /** {@inheritDoc} Its server signs in to no such database, so on the suite's session. */
    @Override
    void answer(Project p, String query, String runtime, Output output) throws IOException {
        try (Sessions.Session held = session(p, false)) {
            Execution.run(Compiler.query(p.ctx, query), runtime, SessionSource.given(held), PlanSessions.refusing("a read"),
                    ProductRun.Establish.AS_GIVEN, output);
        }
    }

    private static final Pattern ITS_OWN_WORDS = Pattern.compile("'[^']*'|\"([^\"]*)\"|\\bVARCHAR\\b");

    @Override
    boolean datesAClass() {
        return false;
    }

    /** {@inheritDoc} A name goes between backquotes. */
    @Override
    String asked(String sql) {
        return ITS_OWN_WORDS.matcher(sql.replace("current_schema()", "upper(current_schema())")).replaceAll((MatchResult m) -> m.group().equals("VARCHAR") ? "STRING"
                : Matcher.quoteReplacement(m.group(1) == null ? m.group() : "`" + m.group(1) + "`"));
    }

    /** {@inheritDoc} It has no list of its ordinary tables that a query reads. */
    @Override
    List<List<String>> texts(Sessions.Session session, String sql) {
        Matcher tables = Pattern.compile("SELECT .* FROM information_schema\\.tables WHERE table_schema LIKE '(\\w+)%'.*")
                .matcher(sql);
        if (!tables.matches()) {
            return asked(session, sql);
        }
        return asked(session, "SHOW SCHEMAS LIKE '" + tables.group(1).toLowerCase(Locale.ROOT) + "*'").stream().map(
                List::getFirst).sorted().flatMap(schema -> asked(session, "SHOW TABLES IN " + schema).stream().filter(t ->
                        schema.equals(t.getFirst())).map(t -> List.of(schema, t.get(1)))).toList();
    }

    @Override
    String member(String column, String... names) {
        return column + ":" + String.join(".", names) + "::STRING";
    }

    /** {@inheritDoc} A time ends in no zeros, and a file is told by its name. */
    @Override
    String cell(String text) {
        return said(text).replaceAll("(:\\d\\d(?:\\.\\d*[1-9])?)\\.?0+$", "$1");
    }

    /** {@inheritDoc} Not here so far. */
    @Override
    boolean namesOthersTables() {
        return false;
    }

    /** {@inheritDoc} A text's length is not asked for here. */
    @Override
    boolean tellsALongerTextApart() {
        return false;
    }

    /** {@inheritDoc} A table is asked for its columns once it is there, each in its turn. */
    @Override
    boolean refusesADeployFirst() {
        return false;
    }

    /** {@inheritDoc} A table once made stays, so a batch refused after leaves those it made, with no rows, and says of its
     *  ingest that no batch of it has landed. */
    @Override
    List<String> held(String table, List<String> rows) {
        List<String> landed = rows.stream().filter(r -> !table.contains("\"batch_lock_") || !r.equals("0")).toList();
        return landed.isEmpty() ? List.of() : super.held(table, landed);
    }

    /** {@inheritDoc} Each has a table of its own. */
    @Override
    List<String> last(Project p, String... ingests) {
        return p.rows(Arrays.stream(ingests).map(i -> "SELECT '" + i + "', batch_id FROM batch_lock_" + i.replace("::", "__"))
                .collect(Collectors.joining(" UNION ALL ")) + " ORDER BY 1");
    }

    @Override
    boolean landsViews() {
        return false;
    }

    /** {@inheritDoc} True again once its landing's {@code notWhole} is gone. */
    @Override
    boolean answersQueries() {
        return false;
    }

    @Override
    boolean leavesOutLines() {
        return false;
    }

    /** {@inheritDoc} Not yet: only a transaction would. */
    @Override
    boolean undoesABatch() {
        return false;
    }

    /** {@inheritDoc} Not yet: only a transaction gives each a turn. */
    @Override
    boolean landsAtOnce() {
        return false;
    }

    @Override
    void landed(int loads) {
        throw new IllegalStateException("no two loads at once");
    }

    @Override
    boolean holdsRowsToAKey() {
        return false;
    }

    @Override
    boolean holdsATableToItsKey() {
        return false;
    }

    /** {@inheritDoc} Fewer: each takes many seconds here. */
    @Override
    int sent(int random) {
        return Math.min(random / 5 + 2, 11);
    }

    @Override
    boolean readsPastAByteOrderMark() {
        return true;
    }

    @Override
    boolean keepsADocumentsText() {
        return false;
    }

    @Override
    boolean takesALooseDocument() {
        return false;
    }

    /** {@inheritDoc} Not here: it is read where it is, so nobody hands its bytes over. */
    @Override
    void aFileThatIsNotTheOnePlannedIsRefused() {
    }

    /** Whoever asks for a load there is refused, by the one door of the command line and of {@code deployment/plan}; and
     *  a load is given where its file is, never the file. */
    @Test
    void aLoadThereIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt ); ]");
        DatasetFile file = DatasetFile.Located.of("dbfs:/FileStore/none/t.csv", null, false);
        String said = refused("a load", () -> DeploymentCommand.plan(p.ctx, "t::Deployed", new DeploymentCommand.Load("t::One",
                Map.of("T", List.of(file)), Map.of(), Set.of(), "one", null)));
        assertEquals("the deployment t::Deployed cannot be landed: the deployment t::Deployed's history target t::History is a Databricks connection, on which lite keeps no"
                + " history yet: a load there cannot yet be undone when it breaks halfway", said);
        assertEquals(List.of(), p.everything());
    }

    /** A file is told from another by its checksum, so the same id lands nothing again, and is refused where the file at
     *  the address is another by then. */
    @Test
    void aFileIsReadWhereItIs() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: Varchar(9)[1], N: BigInt ); ]");
        String two = "ID,N\na,1\nb,2\n";
        String at = put(p, Files.writeString(dir.resolve("t.csv"), two), "t.csv");
        assertEquals(List.of("T,1,false,2,2,0,0"), p.loadAt("one", "T", at));
        assertEquals(List.of("T,1,true,2,2,0,0"), p.loadAt("one", "T", at));
        put(p, Files.writeString(dir.resolve("t.csv"), two + "c,3"), "t.csv");
        String said = refused("another file by then", () -> p.loadAt("one", "T", at));
        assertTrue(said.contains("the request one has landed with other files"), said);
        assertEquals(List.of("T,2,false,3,3,0,0"), p.loadAt("two", "T", at));
        said = refused("none is there", () -> p.loadAt("none", "T", at + "_none"));
        assertTrue(said.contains("t.csv_none"), said);
        assertEquals(List.of("a,1", "a,2", "b,1", "b,2", "c,2"), p.rows("SELECT id, lake_in_id FROM t ORDER BY 1, 2"));
    }

    /** A column's name may have a space or a comma, which only some tables take, and the same table is found as it was made. */
    @Test
    void aColumnsNameMayHaveACommaInIt() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( 'Last, First': Varchar(9)[1], PX: Decimal(10,2), F: Float4 ); ]");
        String file = "\"Last, First\",PX,F\na,1.5,0.1\n";
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load("1", "T", file));
        assertEquals(List.of("T,2,false,1,1,0,0"), p.load("2", "T", file));
        assertEquals(List.of("a,1.50,0.1,1", "a,1.50,0.1,2"), p.rows("SELECT \"Last, First\", px, f, lake_in_id FROM t ORDER BY"
                + " 4"));
    }

    /** Each file of the readers' own lands as it is written, or is refused by its name. */
    @Test
    void itsReaderLandsTheReadersOwnAsWrittenOrRefusesThem() throws Exception {
        Set<String> refused = Set.of("ID,N\na,1,\n", "ID,N\na,1.0\n");
        for (var file : READERS_OWN.entrySet()) {
            if (refused.contains(file.getKey())) {
                String said = refused(file.getKey(), () -> readersOwn(file.getKey()));
                assertTrue(names(said, "T"), said);
            } else {
                assertEquals(file.getValue(), readersOwn(file.getKey()), file.getKey());
            }
        }
    }
}
