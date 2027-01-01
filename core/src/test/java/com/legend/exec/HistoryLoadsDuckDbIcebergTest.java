// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.RunControl;
import com.legend.caller.SignIn;
import com.legend.duckdb.DuckConnection;
import com.legend.duckdb.DuckDatabase;
import com.legend.duckdb.DuckException;
import com.legend.executionplan.Connection;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlanJson;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.result.Output;
import com.legend.testbackend.Fixture;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link HistoryLoads} by DuckDB, into Iceberg tables in a Polaris catalog of this machine's ({@link Polaris}). */
class HistoryLoadsDuckDbIcebergTest extends HistoryLoads {

    static {
        DuckDbExtensions.given();
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    /** A name that follows one of these words is a table's. */
    private static final Pattern TABLES = Pattern.compile("(?i)\\b(FROM|JOIN|INTO|UPDATE|TABLE) +(\\w+)");

    private final Map<Db, String> warehouses = new ConcurrentHashMap<>();
    /** The address of a database's catalog, where it is not Polaris's own. */
    private final Map<Db, String> addresses = new ConcurrentHashMap<>();
    /** The session a question by hand is asked on. */
    private final ThreadLocal<Fixture> asking = new ThreadLocal<>();
    /** The file's own name there. */
    private final ThreadLocal<String> file = new ThreadLocal<>();

    @Override
    DatabaseType type() {
        return DatabaseType.DuckDB;
    }

    /** {@inheritDoc} A file, and a catalog of its own. */
    @Override
    Db database() throws Exception {
        String its = "history-" + (warehouses.size() + 1);
        Db database = new Db("type: DuckDB; specification: DuckDB { path: '" + dir.resolve(its + ".duckdb").toString()
                .replace('\\', '/') + "'; }; auth: Test;", null);
        warehouses.put(database, Polaris.warehouse(dir.resolve(its)));
        return database;
    }

    @Override
    String tables() {
        return " as Iceberg(catalog=t::InCatalog, namespace='main')";
    }

    @Override
    String beside(Db database) {
        return Polaris.connection("t::InCatalog", Objects.requireNonNull(warehouses.get(database)), addresses.getOrDefault(
                database, Polaris.uri()));
    }

    @Override
    List<String> lasting(Project p) {
        return tablesAndSchemas(p);
    }

    /** {@inheritDoc} A text's column has no length here. */
    @Override
    boolean tellsALongerTextApart() {
        return false;
    }

    /** {@inheritDoc} They are in the catalog beside it. */
    @Override
    boolean aConnectionFindsItsTables() {
        return false;
    }

    @Override
    Map<String, String> environment() {
        return Polaris.environment();
    }

    @Override
    void answer(Project p, String query, String runtime, Output output) throws IOException {
        Execution.runOnProjectDatabases(Compiler.query(p.ctx, query), runtime, null, Map.of(), new SignIn.Environment(
                environment()), output, new RunControl());
    }

    /** {@inheritDoc} In the catalog, where a name that says no more is one of its own. */
    @Override
    Sessions.Session session(Project p, boolean toChange) {
        PlanSessions.Source all = PlanSessions.shared(new SignIn.Environment(environment()));
        Sessions.Session session = toChange ? all.openToChange(p.target) : all.open(p.target);
        String name = ((ExecutionPlan.Database.Declared) p.target.database()).connection().catalogs().getFirst().name();
        Fixture own = Fixture.on(session, type());
        file.set(own.texts("SELECT current_database()").getFirst().getFirst());
        asking.set(own);
        own.texts("SELECT schema_name FROM information_schema.schemata WHERE catalog_name = '" + name + "' ORDER BY"
                + " schema_name <> 'main' LIMIT 1").forEach(schema -> own.execute("USE \"" + name + "\"." + schema.getFirst()));
        return session;
    }

    /** {@inheritDoc} Its names are in lower case and are found in no other, and each ingest has a record of its own. A plain
     *  table to compare with is in the file, which the connection finds by itself. */
    @Override
    String asked(String sql) {
        // the records of its ingests, which these tests' own words call one
        List<String> its = !sql.contains("batch_metadata") ? List.of() : asking.get().texts("SELECT table_name FROM"
                + " information_schema.tables WHERE table_schema = 'main' AND table_name LIKE 'batch_metadata_%' ORDER BY 1")
                .stream().map(List::getFirst).toList();
        if (sql.startsWith("UPDATE batch_metadata ")) {
            return its.stream().map(r -> sql.replaceFirst("batch_metadata", r)).collect(Collectors.joining("; "));
        }
        return TABLES.matcher(sql).replaceAll(m -> m.group(1) + " " + (!m.group(2).equalsIgnoreCase("batch_metadata")
                ? (m.group(2).startsWith("plain_") ? "\"" + file.get() + "\".main." : "") + m.group(2).toLowerCase(Locale.ROOT)
                : its.size() == 1 ? its.getFirst()
                        : its.stream().map(r -> "SELECT * FROM " + r).collect(Collectors.joining(" UNION ALL ", "(", ")"))));
    }

    /** {@inheritDoc} An ingest's record is its own, and says nothing of whose the rows are that it did not bring. */
    @Override
    String anothers(String table) {
        return "the table " + table + " holds rows that no batch in ";
    }

    @Override
    String record(String ingest) {
        return "batch_metadata_" + ingest.replace("::", "__").toLowerCase(Locale.ROOT);
    }

    /** {@inheritDoc} Iceberg changes no column's places: its values go into another, which takes its name. */
    @Override
    List<String> widens(String table, String column, String type) {
        String change = "ALTER TABLE " + table;
        String written = column.toUpperCase(Locale.ROOT);
        return List.of(change + " ADD COLUMN wider " + type, "UPDATE " + table + " SET wider = " + written,
                change + " DROP COLUMN " + written, change + " RENAME COLUMN wider TO " + written);
    }

    /** Whoever runs a load signs in, by the names the model says: a plan has no secret, nor has a refusal or what DuckDB says
     *  of those it was told; and lite's server, which answers whoever asks, signs in to no catalog yet. */
    @Test
    void nothingSaysASecret() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt ) pk=[ ID ]; ]");
        Planned load = p.planned(null, "T", "ID\n1\n");
        String plan = PlanJson.write(load.plan());
        assertTrue(plan.contains("LAKE_SECRET") && plan.contains("CLIENT_SECRET ?") && !plan.contains(Polaris.SECRET), plan);
        assertEquals("connection 't::InCatalog' signs in with the environment variable LAKE_SECRET, which is not set",
                refused("no secret", () -> load.run(new RunControl(), Map.of("LAKE_ID", Polaris.ID))));
        // the deploy signed the file in: let go, and nothing asked of it before, so that the catalog itself is asked
        ConnectionPool.inUse().closeIdle(Sessions.KEPT_FILES);
        Planned alone = new Planned(load.plan(), load.files(), load.environment());
        String wrong = refused("a wrong one", () -> alone.run(new RunControl(), Map.of("LAKE_ID", Polaris.ID, "LAKE_SECRET",
                "of-somebody-else")));
        assertTrue(wrong.contains(Polaris.uri()) && !wrong.contains("of-somebody-else"), wrong);
        assertEquals(List.of("T,1,false,1,1,0,0"), load.run(new RunControl()));
        String told = String.join("\n", p.rows("SELECT secret_string FROM duckdb_secrets()"));
        assertTrue(told.contains("client_secret=redacted") && !told.contains(Polaris.SECRET), told);
        String asked = refused("lite's server", () -> {
            super.answer(p, "|#I{t::One.T}#", "t::Deployed", new Output.Csv(new StringWriter()));
            return null;
        });
        assertTrue(asked.contains("the catalog t::InCatalog") && asked.contains("lite's server does not yet"), asked);
    }

    /** The plan's other way in is by a token, which is no more told than a secret, and which another may follow. */
    @Test
    void aSessionSignsInByAToken() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt ) pk=[ ID ]; ]");
        p.load(null, "T", "ID\n1\n");
        Connection.Catalog at = ((ExecutionPlan.Database.Declared) p.target.database()).connection().catalogs().getFirst();
        Connection.SignIn way = at.signsIn().stream().filter(s -> s.values().equals(List.of(Connection.SignIn.Value.token)))
                .findFirst().orElseThrow();
        try (DuckDatabase database = DuckDatabase.memory(Map.of()); DuckConnection connection = database.connect();
                Sessions.Session session = DuckDbSessions.owned(database.connect())) {
            DuckDbStatements its = new DuckDbStatements(connection, new SessionState());
            String wrong = String.valueOf(assertThrows(DuckException.class, () -> its.signsIn(new DatabaseConnector.Catalog(at, way,
                    List.of("of-somebody-else")))).getMessage());
            assertTrue(wrong.contains("Unauthorized") && !wrong.contains("of-somebody-else"), wrong);
            for (String token : List.of(Polaris.token(), Polaris.token())) {
                its.signsIn(new DatabaseConnector.Catalog(at, way, List.of(token)));
                assertEquals(List.of(List.of("1")), texts(session, "SELECT id FROM \"" + at.name() + "\".main.t"));
            }
        }
    }

    /** A catalog may make a commit whose answer never comes. The load is told as landed, once, and every table still reads. */
    @Test
    void aLoadWhoseCommitsAnswerIsLostHasLanded() throws Exception {
        AtomicInteger losing = new AtomicInteger();
        HttpServer between = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        between.createContext("/", exchange -> {
            HttpResponse<byte[]> said = passedOn(exchange);
            if (exchange.getRequestURI().getPath().endsWith("/transactions/commit") && losing.getAndUpdate(n -> Math.max(0, n - 1))
                    > 0) {
                assertEquals(204, said.statusCode(), "the catalog made it");
                exchange.close();
                return;
            }
            said.headers().firstValue("Content-Type").ifPresent(t -> exchange.getResponseHeaders().add("Content-Type", t));
            exchange.sendResponseHeaders(said.statusCode(), said.body().length == 0 ? -1 : said.body().length);
            exchange.getResponseBody().write(said.body());
            exchange.close();
        });
        between.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        between.start();
        try {
            Db database = database();
            addresses.put(database, Polaris.uri().replaceFirst("//[^/]+", "//127.0.0.1:" + between.getAddress().getPort()));
            Project p = new Project(database, "t::One", "[ T( ID: BigInt ) pk=[ ID ]; ]");
            assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "ID\n1\n"));
            losing.set(1);
            assertEquals(List.of("T,2,true,1,1,0,0"), p.load(null, "T", "ID\n2\n"));
            assertEquals(0, losing.get());
            assertEquals(List.of("T,3,false,1,1,0,0"), p.load(null, "T", "ID\n3\n"));
            assertEquals(List.of("ID", "1", "2", "3"), p.query("|#I{t::One.T}#->sort(~ID->ascending())"));
        } finally {
            between.stop(0);
        }
    }

    /** What Polaris says to a request made of {@code exchange}'s server. */
    private static HttpResponse<byte[]> passedOn(HttpExchange exchange) throws IOException {
        HttpRequest.Builder asked = HttpRequest.newBuilder(URI.create(Polaris.uri()).resolve(exchange.getRequestURI())).method(
                exchange.getRequestMethod(), HttpRequest.BodyPublishers.ofByteArray(exchange.getRequestBody().readAllBytes()));
        for (String header : List.of("Authorization", "Content-Type", "Accept", "X-Iceberg-Access-Delegation")) {
            Optional.ofNullable(exchange.getRequestHeaders().getFirst(header)).ifPresent(v -> asked.header(header, v));
        }
        try {
            return HTTP.send(asked.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }

    /** A question's tables are read as of the batches it asked for first: a load that lands between the two is in none. */
    @Test
    void aLoadThatLandsWhileAQuestionIsAskedIsInNoneOfItsTables() throws Exception {
        Project p = new Project(database(), "t::Two", "Snapshot<" + HEADED + "> writeMode=BatchMilestoned", "[ A( ID: BigInt[1], N: BigInt )"
                + " pk=[ ID ]; B( ID: BigInt[1], N: BigInt ) pk=[ ID ]; ]", "");
        p.load(null, "A", "ID,N\n1,1\n", "B", "ID,N\n1,1\n2,1\n");
        String question = "|#I{t::Two.A}#->concatenate(#I{t::Two.B}#)->select(~[ID, N])->sort([ascending(~N), ascending(~ID)])";
        ExecutionPlan.Sql sent = ((ExecutionPlan.TdsResult) Compiler.query(p.ctx, question).executionPlan("t::Deployed").root())
                .sql();
        try (Sessions.Session asks = session(p, false)) {
            Fixture its = asking.get();
            sent.before().forEach(its::execute);
            p.load(null, "A", "ID,N\n1,2\n", "B", "ID,N\n1,2\n");
            assertEquals(List.of(List.of("1", "1"), List.of("1", "1"), List.of("2", "1")), texts(asks, sent.statement()));
        }
        assertEquals(List.of("ID,N", "1,2", "1,2"), p.query(question));
    }

    /** A load adds a file or two to each table it changes. They are joined once twenty have gathered, so a table that takes a
     *  hundred loads has few, and the rows it had. */
    @Test
    void aHundredLoadsLeaveEachTableWithFewFiles() throws Exception {
        Project p = new Project(database(), "t::One", "Delta<" + HEADED + "> writeMode=BatchMilestoned", "[ T( ID: BigInt[1],"
                + " N: BigInt ) pk=[ ID ]; ]", "");
        for (int i = 1; i <= 100; i++) {
            assertEquals(List.of("T," + i + ",false,2," + (i == 1 ? "2,0,0" : "1,1,0")), p.load(null, "T", "ID,N\n0," + i + "\n"
                    + i + ",0\n"));
        }
        assertEquals(List.of("101,100,0", "99,0,0"), p.rows("SELECT count(*), sum(n), min(id) FROM t WHERE lake_out_id = 999999999"
                + " UNION ALL SELECT count(*), 0, min(id) FROM t WHERE lake_out_id <> 999999999 ORDER BY 1 DESC"));
        for (String table : List.of("t", "batch_metadata_t__one", "batch_lock_t__one")) {
            int files = Integer.parseInt(p.rows("SELECT count(*) FROM iceberg_files('" + table + "')").getFirst());
            assertTrue(files <= 40, table + " has " + files);
        }
    }

    /** A whole number past its column's range is refused, though an Iceberg table's column holds a wider one. */
    @Test
    void aWholeNumberPastItsColumnsRangeIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt, S: SmallInt, B: TinyInt ); ]");
        Map.of("S", "1,32768,1", "B", "1,1,128").forEach((column, past) -> {
            String why = refused(past, () -> p.load(null, "T", "ID,S,B\n" + past + "\n"));
            assertTrue(why.contains("line 2: its column " + column + " is not a whole number the column holds"), why);
        });
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "ID,S,B\n1,32767,-128\n"));
        assertEquals(List.of("ID,S,B", "1,32767,-128"), p.query("|#I{t::One.T}#"));
    }

    @Test
    void aTablesKeyIsToldByItsColumnsNames() throws Exception {
        aKeyIsToldByItsColumnsNames();
    }

    @Test
    void everyReadOfADocumentReadsItsJson() throws Exception {
        Project p = aDocumentIsReadAsItsJson();
        String texts = "->filter(r|$r.V->get(0)->isNotEmpty())->extend(~[A: r|$r.V->toMany(@String)->joinStrings('|')])";
        for (String made : List.of("->pivot(~K, ~[N: x|$x.ID: y|$y->sum()])", "->groupBy(~[V], ~[N: x|$x.ID: y|$y->sum()])")) {
            assertEquals(List.of("A", "caf\u00e9|a\tb"), p.query("|#I{t::Added.A}#" + made + texts + "->select(~[A])"), made);
        }
        assertEquals(List.of("K,1__|__N,2__|__N,3__|__N,4__|__N", "b,,\"x\"\"y\",,", "a,,,,"), p.query("|#I{t::Added.A}#->pivot("
                + "~ID, ~[N: x|$x.V->get('l')->get(0)->to(@String): y|$y->joinStrings('')])->sort(~K->descending())"));
    }

    @Override
    boolean itsConnectionFindsThem() {
        return false;
    }

    @Override
    void landed(int loads) {
        assertTrue(loads >= 1, "one of them at least");
    }

    @Override
    boolean readsPastAByteOrderMark() {
        return true;
    }

    @Override
    boolean keepsADocumentsText() {
        return true;
    }

    @Override
    boolean takesALooseDocument() {
        return true;
    }

    @Override
    boolean holdsRowsToAKey() {
        return false;
    }

    @Override
    List<String> last(Project p, String... ingests) {
        return Arrays.stream(ingests).sorted().flatMap(i -> p.rows("SELECT ingest, batch_id FROM batch_lock_"
                + i.replace("::", "__")).stream()).toList();
    }
}
