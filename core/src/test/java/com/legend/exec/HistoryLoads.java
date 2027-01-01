// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.RunControl;
import com.legend.caller.SignIn;
import com.legend.compiler.element.ModelContext;
import com.legend.database.Databases;
import com.legend.error.DataError;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.DataStores;
import com.legend.executionplan.ExecutionPlan;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.planner.AccessPointPlanner;
import com.legend.planner.DeploymentCommand;
import com.legend.planner.DeploymentCommand.DatasetFile;
import com.legend.planner.HistoryPlanner;
import com.legend.result.Batcher;
import com.legend.result.Output;
import com.legend.testbackend.Fixture;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DELIVERIES LANDED AS BATCHES on a history target, each run as a server runs one, over a model that keeps every row it
 * is given (docs/designs/2026-12-22-lakehouse-end-to-end.md, step 2): the same cases on each database lite keeps history
 * on. Each model is deployed before its first load or refresh, and every load and refresh makes nothing that lasts: by
 * the statements of its plan, by what the database holds after it ({@link #lasting}), and by who sends them where the
 * database has accounts ({@link #loading}).
 */
abstract class HistoryLoads {

    @TempDir
    Path dir;

    int files;

    /** How the files a test delivers are written. */
    Charset encoding = StandardCharsets.UTF_8;

    abstract DatabaseType type();

    /** A new, empty database of the test's own. */
    abstract Db database() throws Exception;

    /** A database, which a connection's {@code body} in the model says. {@code own}: where every test is on one database,
     *  the schema that stands for this one's default one, and begins each other's name; else null. */
    record Db(String body, @com.legend.base.Nullable String own) {

        /** {@code datasets}, an ingest's, in this database's schemas. */
        String placed(String datasets) {
            String group = "datasetGroup=";
            if (own == null || datasets.startsWith(group + own)) {
                return datasets;
            }
            return datasets.startsWith(group) ? group + own + "_" + datasets.substring(group.length())
                    : group + own + " " + datasets;
        }

        /** {@code table}, of its default schema, as a store names it. */
        String table(String table) {
            return own == null ? table : own + "." + table;
        }

        /** This one as it would be where every test has a database of its own. */
        Db alone() {
            return new Db(body, null);
        }
    }

    /** An ingest of a model: how it is tagged, its name, how it lands, and its datasets. */
    record Declared(String tagged, String name, String lands, String datasets) {
        Declared(String name, String lands, String datasets) {
            this("", name, lands, datasets);
        }
    }

    /** The profile an ingest's tag {@code lake::landing.keepAtLeast} is of, which is the model's own. */
    static final String LANDING = "###Pure\nProfile lake::landing { tags: [keepAtLeast]; }\n";

    /** How a schema of a test's own begins ({@link Db#own}); its number follows, in hexadecimal. */
    static final String OWN = "LITE_HL_";

    /** {@code said} of a table in a schema of a test's own as it is said of one in a database of its own. */
    static String said(String said) {
        return said.replaceAll("dbfs:/FileStore/" + OWN + "\\w+/", "").replaceAll("(?i)" + OWN + "[0-9a-f]+[._]", "");
    }

    /** What a deployment says of how its history target's tables are kept: nothing, so in the database's own way. */
    String tables() {
        return "";
    }

    /** What a model says beside {@code database}, for {@link #tables} to name: nothing. */
    String beside(Db database) {
        return "";
    }

    /** The table that records {@code ingest}'s batches. */
    String record(String ingest) {
        return "batch_metadata";
    }

    /** How a table that holds rows of another ingest's is refused by its name. */
    String anothers(String table) {
        return "the table " + table + " holds another ingest's rows";
    }

    @AfterEach
    void letGo() {
        Sessions.releaseKeptFiles();
    }

    /** A CSV file as most of these cases write theirs: a first line of the columns' names, and a double quote around a
     *  value. A format says so: one that says nothing has neither. */
    static final String HEADED = "CSV(parseHeader=true, quoteCharacter='\"')";

    /** {@code format}, a CSV format with settings of its own, of such a file. */
    static String headed(String format) {
        return HEADED.substring(0, HEADED.length() - 1) + ", " + format.strip().substring("CSV(".length());
    }

    // ---- a project whose ingest lands on a database

    private static final java.util.regex.Pattern PRODUCT = java.util.regex.Pattern.compile("DataProduct (\\S+)");

    /** A model with one ingest of {@code datasets}, landing as {@code lands} says, deployed on {@code database}, and what
     *  a load of it does there. */
    final class Project {
        final ModelContext ctx;
        final Db database;
        final ExecutionPlan.Target target;

        Project(Db database, String ingest, String datasets) {
            this(database, ingest, HEADED, datasets);
        }

        Project(Db database, String ingest, String format, String datasets) {
            this(database, ingest, "Delta<" + format + "> writeMode=AppendOnly", datasets, "");
        }

        Project(Db database, String ingest, String lands, String datasets, String more) {
            this(database, List.of(new Declared(ingest, lands, datasets)), more);
        }

        /** A model of several {@code ingests}, all deployed on {@code database}, with the data products {@code more} declares: a
         *  load is of the first, unless it says. */
        Project(Db database, List<Declared> ingests, String more) {
            products = PRODUCT.matcher(more).results().map(m -> m.group(1)).toList();
            ctx = model(database, ingests, more);
            Db theirs = loading(database);
            loads = theirs.equals(database) ? ctx : model(theirs, ingests, more);
            this.database = database;
            this.ingest = ingests.getFirst().name();
            target = ((ExecutionPlan.TdsResult) Compiler.query(ctx, "|1 + 1").executionPlan("t::Deployed").root()).sql()
                    .target();
        }

        /** {@code its} project, each data product that a query reads worked out from the tables, as a refresh works it out. */
        private Project(Project its) {
            products = its.products;
            ctx = its.ctx.onHistoryOf("t::Deployed");
            loads = its.loads;
            database = its.database;
            ingest = its.ingest;
            target = its.target;
            deployed = true;
        }

        Project ofItsTables() {
            return new Project(this);
        }

        /** The data products of the model, as a test names them. */
        private final List<String> products;

        /** {@code text}, each data product it names in a package of the test's own where the tests share one database: what is
         *  deployed is in a schema by the product's name. */
        private String owned(Db database, String text) {
            String its = text;
            for (String product : database.own() == null ? List.<String>of() : products) {
                its = its.replaceAll(product + "\\b", database.own() + product.substring(product.indexOf("::")));
            }
            return its;
        }

        private ModelContext model(Db database, List<Declared> ingests, String more) {
            return Compiler.compileModel("""
                    ###Lakehouse
                    %s
                    Deployment t::Deployed
                    { deploys: [ %s ]; history: t::History%s keep [ appended: all, milestoned: versions ]; }

                    ###Relational
                    Database t::DB ( )

                    ###Connection
                    RelationalDatabaseConnection t::History { store: t::DB; %s }
                    %s
                    """.formatted(ingests.stream().map(i -> "Ingest " + i.tagged() + i.name() + " " + i.lands() + " " + database.placed(
                            i.datasets())).collect(Collectors.joining("\n")), Stream.concat(ingests.stream().map(Declared::name),
                                    products.stream().map(p -> owned(database, p))).collect(Collectors.joining(", ")), tables(), database.body(), beside(database) + owned(database, more)));
        }

        private final String ingest;

        /** The model as whoever loads and refreshes signs in to its database. */
        private final ModelContext loads;

        private boolean deployed;

        /** What a deploy of the model says it did, a line for each of what it names. */
        List<String> deploy() throws IOException {
            List<String> said = new Planned(AccessPointPlanner.deploy(ctx, "t::Deployed"), Map.of(),
                    environment(), signedIn()).run(new RunControl());
            deployed = true;
            deployed(this);
            return said;
        }

        /** This project as it is where nobody has deployed it, or whoever did had another model. */
        Project undeployed() {
            deployed = true;
            return this;
        }

        /** {@code plan}, a load's or a refresh's of {@link #loads}, once the model is deployed. */
        private Planned toLand(java.util.function.Function<ModelContext, ExecutionPlan> plan, Map<String, Path> files)
                throws IOException {
            if (!deployed) {
                deploy();
            }
            ExecutionPlan planned = plan.apply(loads);
            assertEquals(List.of(), MAKES_WHAT_LASTS.matcher(com.legend.executionplan.PlanJson.write(planned)).results().map(
                    java.util.regex.MatchResult::group).toList());
            return new Planned(planned, files, environment(), signedIn(), () -> lasting(this));
        }

        /** {@code delivery}'s plan: a dataset's name and its file's text, in turn. */
        Planned planned(@com.legend.base.Nullable String request, String... delivery) throws IOException {
            return allowing(Set.of(), request, delivery);
        }

        private Planned allowing(Set<String> mayBeEmpty, @com.legend.base.Nullable String request, String... delivery)
                throws IOException {
            return allowing(ingest, mayBeEmpty, request, delivery);
        }

        private Planned allowing(String ingest, Set<String> mayBeEmpty, @com.legend.base.Nullable String request,
                String... delivery) throws IOException {
            return allowing(ingest, Map.of(), mayBeEmpty, request, delivery);
        }

        /** The same, a dataset named again with another file of its own; {@code rows}: how many they were sent with. */
        private Planned allowing(String ingest, Map<String, Long> rows, Set<String> mayBeEmpty,
                @com.legend.base.Nullable String request, String... delivery) throws IOException {
            return allowing(ingest, rows, mayBeEmpty, Set.of(), request, delivery);
        }

        private Planned allowing(String ingest, Map<String, Long> rows, Set<String> mayBeEmpty, Set<String> mayBeMissing,
                @com.legend.base.Nullable String request, String... delivery) throws IOException {
            Map<String, List<DatasetFile>> named = new HashMap<>();
            Map<String, Path> delivered = new HashMap<>();
            for (int i = 0; i < delivery.length; i += 2) {
                Path file = Files.writeString(dir.resolve(delivery[i] + "-" + ++files + ".csv"), delivery[i + 1], encoding);
                DataRef ref = DataStores.reference(file, DataRef.Csv.DEFAULT);
                named.computeIfAbsent(delivery[i], d -> new ArrayList<>()).add(given(this, file, ref));
                delivered.put(ref.digest(), file);
            }
            DeploymentCommand.Load load = new DeploymentCommand.Load(ingest, named, rows, mayBeEmpty, mayBeMissing, request, null);
            return ofLoad(load, delivered);
        }

        private Planned ofLoad(DeploymentCommand.Load load, Map<String, Path> delivered) throws IOException {
            Planned planned = toLand(ctx -> DeploymentCommand.plan(ctx, "t::Deployed", load), delivered);
            return DeploymentCommand.toldByRow(loads, "t::Deployed", load).isEmpty() ? planned : planned.toldBy(toLand(ctx ->
                    DeploymentCommand.plan(ctx, "t::Deployed", load.readByRow()), delivered));
        }

        /** {@link #load}, whose files may lack {@code columns}. */
        List<String> loadLacking(Set<String> columns, @com.legend.base.Nullable String request, String... delivery)
                throws IOException {
            return allowing(ingest, Map.of(), Set.of(), columns, request, delivery).run(new RunControl());
        }

        /** The plan of {@code file}, delivered as it is for {@code dataset}. */
        Planned plannedFile(String dataset, Path file) throws IOException {
            return plannedFile(dataset, file, Set.of());
        }

        private Planned plannedFile(String dataset, Path file, Set<String> mayBeMissing) throws IOException {
            DataRef ref = DataStores.reference(file, DataRef.Csv.DEFAULT);
            DatasetFile given = given(this, file, ref);
            return ofLoad(new DeploymentCommand.Load(ingest, Map.of(dataset, List.of(given)), Map.of(), Set.of(), mayBeMissing, null, null),
                    Map.of(ref.digest(), file));
        }

        /** What the load {@code request} of the file at {@code address} for {@code dataset}, which its database reads by
         *  itself, says it did. */
        List<String> loadAt(String request, String dataset, String address) throws IOException {
            return plannedAt(request, dataset, address).run(new RunControl());
        }

        /** The plan of {@link #loadAt}. */
        Planned plannedAt(String request, String dataset, String address) throws IOException {
            return toLand(ctx -> HistoryPlanner.load(ctx, "t::Deployed", ingest, Map.of(dataset, List.of(DatasetFile.Located.of(
                    address, null, false))), Map.of(), Set.of(), request), Map.of());
        }

        /** What the load of {@code file}, delivered as it is for {@code dataset}, says it did. */
        List<String> loadFile(String dataset, Path file) throws IOException {
            // what of a Parquet file is not read is told where anything is
            return plannedFile(dataset, file).run(new RunControl()).stream().map(row -> row.replaceFirst(",$", "")).toList();
        }

        /** {@link #load}, its datasets' files sent with {@code rows}. */
        List<String> loadSent(Map<String, Long> rows, @com.legend.base.Nullable String request, String... delivery)
                throws IOException {
            return allowing(ingest, rows, Set.of(), request, delivery).run(new RunControl());
        }

        /** What the load of {@code delivery} says it did, a line for each dataset. */
        List<String> load(@com.legend.base.Nullable String request, String... delivery) throws IOException {
            return planned(request, delivery).run(new RunControl());
        }

        /** {@link #load}, of a delivery of {@code ingest}, each of its datasets one that may be empty. */
        List<String> loadOf(String ingest, String... delivery) throws IOException {
            Set<String> datasets = new HashSet<>();
            for (int i = 0; i < delivery.length; i += 2) {
                datasets.add(delivery[i]);
            }
            return allowing(ingest, datasets, null, delivery).run(new RunControl());
        }

        /** The plan that lands {@code ingest}'s views; {@code mayBeEmpty}: those that may have no rows. */
        Planned refreshing(String ingest, String... mayBeEmpty) throws IOException {
            return toLand(ctx -> HistoryPlanner.refresh(ctx, "t::Deployed", ingest, Set.of(mayBeEmpty)), Map.of());
        }

        /** What {@code command}, a refresh, says it did. */
        List<String> run(DeploymentCommand command) throws IOException {
            return toLand(ctx -> DeploymentCommand.plan(ctx, "t::Deployed", command), Map.of()).run(new RunControl());
        }

        /** {@link #load}, of {@code rows} for the dataset T, its batch saying {@code attributes} of itself, or nothing. */
        List<String> saying(@com.legend.base.Nullable String attributes, String request, String rows) throws IOException {
            return saying(ingest, attributes, request, rows);
        }

        List<String> saying(String ingest, @com.legend.base.Nullable String attributes, String request, String rows)
                throws IOException {
            return sayingFor(ingest, "T", attributes, request, rows);
        }

        /** {@link #saying}, of {@code rows} for {@code dataset} of the project's first ingest. */
        List<String> sayingOf(String dataset, @com.legend.base.Nullable String attributes,
                @com.legend.base.Nullable String request, String rows, String... mayBeEmpty) throws IOException {
            return sayingFor(ingest, dataset, attributes, request, rows, mayBeEmpty);
        }

        private List<String> sayingFor(String ingest, String dataset, @com.legend.base.Nullable String attributes,
                @com.legend.base.Nullable String request, String rows, String... mayBeEmpty) throws IOException {
            Path file = Files.writeString(dir.resolve(dataset + "-" + ++files + ".csv"), rows, encoding);
            DataRef ref = DataStores.reference(file, DataRef.Csv.DEFAULT);
            DatasetFile given = given(this, file, ref);
            return ofLoad(new DeploymentCommand.Load(ingest, Map.of(dataset, List.of(given)), Map.of(), Set.of(mayBeEmpty), request,
                    attributes == null ? null : com.legend.json.Json.parseObject(attributes)), Map.of(ref.digest(), file)).run(
                            new RunControl());
        }

        /** What a refresh of {@code ingest}'s views says it did, a line for each view. */
        List<String> refresh(String ingest, String... mayBeEmpty) throws IOException {
            return refreshing(ingest, mayBeEmpty).run(new RunControl());
        }

        /** {@link #load}, each of its datasets one that may be empty. */
        List<String> loadMaybeEmpty(@com.legend.base.Nullable String request, String... delivery) throws IOException {
            Set<String> datasets = new HashSet<>();
            for (int i = 0; i < delivery.length; i += 2) {
                datasets.add(delivery[i]);
            }
            return allowing(datasets, request, delivery).run(new RunControl());
        }

        /** {@code query}'s rows, as a server answers it on the deployment. */
        List<String> query(String query) throws IOException {
            return query(query, "t::Deployed");
        }

        /** {@code query}'s rows, as a server answers it in {@code runtime}. */
        List<String> query(String query, String runtime) throws IOException {
            StringWriter out = new StringWriter();
            answer(this, owned(database, query), runtime, new Output.Csv(out));
            return out.toString().lines().toList();
        }

        /** {@code line}, a row of legend-engine's own files or of this database, as the database's driver writes it. */
        String written(String line) {
            return asItsDriverWrites(line);
        }

        /** The database asked directly: {@code sql}'s rows, their cells joined by commas. */
        List<String> rows(String sql) {
            return texts(sql).stream().map(r -> String.join(",", r.stream().map(c -> cell(String.valueOf(c))).toList()))
                    .toList();
        }

        /** {@code sql}'s rows as the database writes them. */
        private List<List<String>> texts(String sql) {
            try (Sessions.Session session = session(this, false)) {
                return HistoryLoads.this.texts(session, asked(sql));
            }
        }

        /** The name the batch records have for {@code table}, one of the default schema. */
        String recorded(String table) {
            return database.table(table).toLowerCase(java.util.Locale.ROOT);
        }

        /** The database changed by hand. */
        void change(String sql) {
            try (Sessions.Session session = session(this, true)) {
                Fixture.on(session, type()).execute(asked(sql));
            }
        }

        /** Every table the database holds, with its every row. */
        List<String> everything() {
            List<String> all = new ArrayList<>();
            for (List<String> table : texts("SELECT table_schema, table_name FROM information_schema.tables WHERE "
                    + (database.own() == null ? "table_schema NOT IN ('information_schema', 'pg_catalog')"
                            : "table_schema LIKE '" + database.own() + "%'") + " ORDER BY 1, 2")) {
                String named = "\"" + String.join("\".\"", table) + "\"";
                all.addAll(held(named, rows("SELECT * FROM " + named).stream().sorted().toList()));
            }
            return all;
        }
    }

    // ---- what a database does its own way

    /** The making of anything in a statement that lasts longer than its session. */
    static final java.util.regex.Pattern MAKES_WHAT_LASTS = java.util.regex.Pattern.compile("CREATE (OR REPLACE )?(?!OR REPLACE"
            + "|(LOCAL )?TEMP)[A-Z]+ [^ ]+( [^ ]+)?");

    /** {@code database}, as whoever loads and refreshes signs in to it: who may make nothing that lasts, where it has
     *  accounts of its own. */
    Db loading(Db database) {
        return database;
    }

    /** Done once {@code p} is deployed: what whoever loads and refreshes it is granted. */
    void deployed(Project p) throws IOException {
    }

    /** All that {@code p}'s database holds that lasts, but for rows; empty where the test does not ask. */
    List<String> lasting(Project p) {
        return List.of();
    }

    /** {@link #lasting} as far as any database's own list of its tables and schemas tells it. */
    static List<String> tablesAndSchemas(Project p) {
        String own = p.database.own();
        return p.rows("SELECT table_schema, table_name FROM information_schema.tables" + (own == null ? "" : " WHERE table_schema"
                + " LIKE '" + own + "%'") + " UNION ALL SELECT schema_name, '' FROM information_schema.schemata" + (own == null
                        ? "" : " WHERE schema_name LIKE '" + own + "%'") + " ORDER BY 1, 2");
    }

    /** Whether a deploy names the tables that none of its ingests has. */
    boolean namesOthersTables() {
        return true;
    }

    /** Whether a deploy that is refused has made nothing by then. */
    boolean refusesADeployFirst() {
        return true;
    }

    /** A lock on {@code table}, held in a session of its own until it is closed, that a refresh waits for where it lands
     *  the table's rows; null where these tests hold none. */
    @com.legend.base.Nullable AutoCloseable holding(Project p, String table) {
        return null;
    }

    /** Whether a statement waits for a lock that {@link #holding} holds. */
    boolean waiting(Project p) {
        return false;
    }

    /** {@code file}, one {@code p} is delivered, as its load is given it. */
    DatasetFile given(Project p, Path file, DataRef ref) throws IOException {
        return new DatasetFile.Handed(ref, DataStores.firstLine(file));
    }

    /** What opens a load a session of its own where no program of lite's signs in to the database; else null. */
    @com.legend.base.Nullable Supplier<Sessions.Session> signedIn() {
        return null;
    }

    /** What a load's environment holds. */
    Map<String, String> environment() throws IOException {
        return Map.of();
    }

    /** What a person who loads and refreshes is granted on every table of a schema, by the schema, the default one's name empty:
     *  what a page of ours says they need (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, "What a person is
     *  granted"). */
    static final Map<String, String> MAY = Map.of("", "SELECT", "adds", "SELECT, INSERT, UPDATE", "views",
            "SELECT, INSERT, UPDATE");

    /** The ordinary case, for a database whose tests have a person who may make no table: whoever runs the lakehouse has
     *  deployed it, and that person may write to those they load and read those a view reads. Their loads land, and their
     *  refresh; an ingest that nobody has deployed yet is refused by name, and leaves nothing. {@code toThem}: a project's
     *  database as they sign in to it, who from then on may do in each schema of it what {@link #MAY} says and may make
     *  nothing. */
    void aWriterLandsInTheTablesThatStand(Function<Project, Db> toThem) throws Exception {
        String delta = "Delta<" + HEADED + "> writeMode=";
        String keyed = "( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]";
        List<Declared> ingests = List.of(new Declared("t::Feed", delta + "BatchMilestoned", "[ T" + keyed),
                new Declared("t::Adds", delta + "AppendOnly", "datasetGroup=adds [ A" + keyed),
                new Declared("t::Keeps", delta + "BatchMilestoned", "datasetGroup=adds [ K" + keyed),
                new Declared("t::Views", "", "datasetGroup=views [ V( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID ]"
                        + " writeMode=BatchMilestoned; ]"),
                new Declared("t::New", delta + "AppendOnly", "datasetGroup=adds [ W" + keyed));
        Project p = new Project(database(), ingests.subList(0, 4), "");
        p.load(null, "T", "ID,N\na,1\n");
        p.refresh("t::Views");
        p.load(null, "T", "ID,N\na,2\nb,3\n");
        p.loadOf("t::Adds", "A", "ID,N\na,1\n");
        p.loadOf("t::Keeps", "K", "ID,N\na,1\n");
        Project theirs = new Project(toThem.apply(p), ingests, "").undeployed();
        assertEquals(List.of("V,2,false,2,1,1,0,t::Feed 2"), theirs.refresh("t::Views"));
        assertEquals(List.of("A,2,false,1,1,0,0"), theirs.loadOf("t::Adds", "A", "ID,N\nb,1\n"));
        assertEquals(List.of("K,2,false,2,1,1,0"), theirs.loadOf("t::Keeps", "K", "ID,N\na,2\nb,3\n"));
        List<String> before = p.everything();
        String said = String.valueOf(assertThrows(DataError.class, () -> theirs.loadOf("t::New", "W", "ID,N\nx,1\n"))
                .getMessage());
        assertTrue(said(said).contains("t::New has no table adds.W yet: deploy t::Deployed first"), said);
        assertEquals(before, p.everything());
    }

    /** {@code query} answered in {@code runtime}, as a server answers it. */
    void answer(Project p, String query, String runtime, Output output) throws IOException {
        Execution.runOnProjectDatabases(Compiler.query(p.ctx, query), runtime, output);
    }

    /** A session on {@code p}'s database, to ask it or {@code toChange} it by hand. */
    Sessions.Session session(Project p, boolean toChange) {
        return toChange ? PlanSessions.shared().openToChange(p.target) : PlanSessions.shared().open(p.target);
    }

    /** The rows {@code sql} answers on {@code session}, each cell as the database writes it. */
    List<List<String>> texts(Sessions.Session session, String sql) {
        return Fixture.on(session, type()).texts(sql);
    }

    /** {@code sql}, a statement of these tests' own, as the database takes it. */
    String asked(String sql) {
        return sql;
    }

    /** The member of {@code column}, which holds an object, that {@code names} lead to, each a member of the one
     *  before, as a text. */
    String member(String column, String... names) {
        StringBuilder member = new StringBuilder(column);
        for (int i = 0; i < names.length; i++) {
            member.append(i < names.length - 1 ? " -> '" : " ->> '").append(names[i]).append('\'');
        }
        return member.toString();
    }

    /** {@code text}, a cell as the database writes it, as every other writes it. */
    String cell(String text) {
        return text;
    }

    /** {@code line}, a row's cells between commas, as the database's driver writes them. */
    String asItsDriverWrites(String line) {
        return line;
    }

    /** {@code table} and its {@code rows}, as they count among what the database holds: a deploy makes each before a row of
     *  it lands, so one of none does not. */
    List<String> held(String table, List<String> rows) {
        return rows.isEmpty() ? List.of() : Stream.concat(Stream.of(table), rows.stream()).toList();
    }

    /** Whether {@code said} refuses {@code words}, which name a column, of the one row of a file of the dataset T. */
    boolean says(String said, String words) {
        return said.contains("the file 'T-") && withoutItsRow(said).contains(words);
    }

    /** {@code said} of a row of a file as it is said where the row is not told ({@link #tellsARow}). */
    static String withoutItsRow(String said) {
        return said.replaceAll("', (?:line|row) \\d+: its column", "': a value in its column").replaceAll("', (?:line|row) \\d+: the text in", "': a text in")
                .replaceAll("', (?:line|row) \\d+: it (has no value|is not one JSON)", "': one of its lines $1").replaceAll(
                        "', (?:line|row) \\d+: it has more values than the header", "': one of its rows has more values than its header");
    }

    /** Whether a number or a truth that is none is refused by its row in lite's words, and not in the database's own. */
    boolean tellsANumbersRow() {
        return true;
    }

    /** Whether {@code said} is how the database itself refuses a row of another width in a file with no header. */
    boolean saysAWidth(String said, int line) {
        return false;
    }

    /** Whether the database tells which row of a file a refusal is about. */
    boolean tellsARow() {
        return true;
    }

    /** Each of {@code ingests}, all that landed in {@code p}'s default schema, and its last batch's number. */
    List<String> last(Project p, String... ingests) {
        return p.rows("SELECT ingest, batch_id FROM batch_lock ORDER BY 1");
    }

    /** How many of {@code random} deliveries a case sends. */
    int sent(int random) {
        return random;
    }

    /** A load's plan, and what it runs with. {@code own}: what opens it a session of its own, where no program of lite's
     *  signs in to the database; else null. {@code lasting}: what the database holds that the plan makes nothing more of. */
    record Planned(ExecutionPlan plan, Map<String, Path> files, Map<String, String> environment,
            @com.legend.base.Nullable Supplier<Sessions.Session> own, Supplier<List<String>> lasting,
            @com.legend.base.Nullable Planned byRow) {

        Planned(ExecutionPlan plan, Map<String, Path> files, Map<String, String> environment,
                @com.legend.base.Nullable Supplier<Sessions.Session> own, Supplier<List<String>> lasting) {
            this(plan, files, environment, own, lasting, null);
        }

        /** This one; and where it is refused, {@code byRow} asked which row it is, as a command's run does. */
        Planned toldBy(Planned byRow) {
            return new Planned(plan, files, environment, own, lasting, byRow);
        }

        Planned(ExecutionPlan plan, Map<String, Path> files, Map<String, String> environment,
                @com.legend.base.Nullable Supplier<Sessions.Session> own) {
            this(plan, files, environment, own, List::of);
        }

        Planned(ExecutionPlan plan, Map<String, Path> files, Map<String, String> environment) {
            this(plan, files, environment, null);
        }

        /** This one where a deploy may make or change what lasts meanwhile. */
        Planned besideADeploy() {
            return new Planned(plan, files, environment, own, List::of, byRow == null ? null : byRow.besideADeploy());
        }

        List<String> run(RunControl control) throws IOException {
            return run(control, environment);
        }

        List<String> run(RunControl control, Map<String, String> environment) throws IOException {
            List<String> before = lasting.get();
            try {
                return sent(control, environment);
            } catch (com.legend.error.DataError refused) {
                if (byRow != null) {
                    try {
                        return byRow.sent(control, environment);
                    } catch (com.legend.error.DataError told) {
                        if (told.kind() != null && Arrays.stream(com.legend.sql.RaiseKind.values()).anyMatch(k -> k.ofARow()
                                && k.name().equals(told.kind().name()))) {
                            throw told;
                        }
                    }
                }
                throw refused;
            } finally {
                assertEquals(before, lasting.get());
            }
        }

        private List<String> sent(RunControl control, Map<String, String> environment) throws IOException {
            StringWriter out = new StringWriter();
            if (own == null) {
                ProductRun.run(plan, DataStores.files(files), new SignIn.Environment(environment), new Output.Csv(out),
                        UUID.randomUUID(), control);
            } else {
                Output written = new Output.Csv(out);
                UUID run = UUID.randomUUID();
                try (Sessions.Session session = own.get()) {
                    PlanRunner.stream(plan, Map.of(), PlanSessions.of(session), DataStores.files(files), written.writerFor(plan,
                            run), Batcher.DEFAULT_CAPACITY, run, control);
                }
            }
            return out.toString().lines().skip(1).toList();
        }
    }

    // ---- the cases

    @Nested
    @Tag("milestoned")
    class Snapshots extends HistorySnapshots {
        Snapshots() {
            super(HistoryLoads.this);
        }
    }

    @Nested
    @Tag("milestoned")
    class Incrementals extends HistoryIncrementals {
        Incrementals() {
            super(HistoryLoads.this);
        }
    }

    @Nested
    @Tag("milestoned")
    class Views extends HistoryViews {
        Views() {
            super(HistoryLoads.this);
        }
    }

    @Nested
    @Tag("milestoned")
    class Dates extends HistoryDates {
        Dates() {
            super(HistoryLoads.this);
        }
    }

    /** How many batches in turn a case of random files lands: fewer where each is a wait for a database far away. */
    int batchesOfARun() {
        return 8;
    }

    /** Whether the database's reader ends a line at a carriage return alone. */
    boolean endsLinesByAReturn() {
        return true;
    }

    /** Whether the database's reader reads a header that has a line break of another kind than its file's lines end in. */
    boolean readsAnyHeader() {
        return true;
    }

    /** Within how many milliseconds a load that is stopped on its way is stopped: about as long as one takes. */
    int stopsWithin() {
        return 60;
    }

    /** Whether a refresh lands views on this database yet. */
    boolean landsViews() {
        return true;
    }

    /** Whether the history target's connection finds the tables of history by itself, with no deployment. */
    boolean itsConnectionFindsThem() {
        return true;
    }

    /** Whether a class over what is landed here is asked as known on a date. */
    boolean datesAClass() {
        return true;
    }

    /** Whether a query runs on a deployment that keeps its history on this database: not where lite keeps none for
     *  whoever asks. */
    boolean answersQueries() {
        return true;
    }

    /** Whether a file may have lines at its top that are left out: not where the database reads it by itself, since lite
     *  then checks none of them. */
    boolean leavesOutLines() {
        return true;
    }

    /** Whether a batch that breaks once it has changed a table is undone. */
    boolean undoesABatch() {
        return true;
    }

    /** Whether loads of one ingest may be sent at once: each waits for another's turn, or is refused. */
    boolean landsAtOnce() {
        return true;
    }

    /** Whether the database keeps a whole number of any size in a column of whole numbers. */
    boolean keepsAWholeNumberOfAnySize() {
        return false;
    }

    /** Whether the database refuses a second row with a key that a table of its own has. */
    boolean holdsRowsToAKey() {
        return true;
    }

    /** Whether a column of texts of another length is one of another type. */
    boolean tellsALongerTextApart() {
        return true;
    }

    /** Whether a connection by itself, with no deployment, finds the tables of a history. */
    boolean aConnectionFindsItsTables() {
        return true;
    }

    /** Whether a table is held to its key as it is to its columns. */
    boolean holdsATableToItsKey() {
        return true;
    }

    // ---- what a deploy makes, and what is refused before it

    private static final String MILESTONED = "Delta<" + HEADED + "> writeMode=BatchMilestoned";

    private static final String KEYED = "[ T( ID: Varchar(8)[1], P: Varchar(8)[1], N: BigInt ) pk=[ ID ]; ]";

    /** An ingest, one of another schema, and, where a refresh lands them, one of views of the first. */
    private List<Declared> several() {
        List<Declared> all = new ArrayList<>(List.of(new Declared("t::Feed", MILESTONED, KEYED), new Declared("t::Adds", "Delta<"
                + HEADED + "> writeMode=AppendOnly", "datasetGroup=adds [ A( ID: BigInt ); ]")));
        if (landsViews()) {
            all.add(new Declared("t::Views", "", "[ V( |#I{t::Feed.T}#->latest()->select(~[ID, N]) ) pk=[ ID ]"
                    + " writeMode=BatchMilestoned; ]"));
        }
        return all;
    }

    /** Before any deploy a load and a refresh are refused, each by the table it would land in and what makes it, and leave
     *  nothing at all; and so is one whose table has gone since. */
    @Test
    void whatLandsBeforeADeployIsRefusedByName() throws Exception {
        Project p = new Project(database(), several(), "").undeployed();
        // a database that is there and holds nothing: a read of a file makes none
        p.change("SELECT 1");
        List<String> lasting = lasting(p);
        String said = refused("a load", () -> p.load(null, "T", "ID,P,N\na,x,1\n"));
        assertTrue(said.contains("t::Feed has no table T yet: deploy t::Deployed first"), said);
        // one whose schema is not there either
        said = refused("a load", () -> p.loadOf("t::Adds", "A", "ID\n1\n"));
        assertTrue(said.matches("(?s).*t::Adds has no table \\S+\\.A yet: deploy t::Deployed first.*"), said);
        if (landsViews()) {
            said = refused("a refresh", () -> p.refresh("t::Views"));
            assertTrue(said.contains("t::Views has no table V yet: deploy t::Deployed first"), said);
        }
        assertEquals(List.of(), p.everything());
        assertEquals(lasting, lasting(p));
        p.deploy();
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "ID,P,N\na,x,1\n"));
        p.change("DROP TABLE t");
        List<String> before = p.everything();
        for (String one : landsViews() ? List.of("a load", "a refresh") : List.of("a load")) {
            said = refused(one, () -> one.equals("a load") ? p.load(null, "T", "ID,P,N\nb,x,1\n") : p.refresh("t::Views"));
            assertTrue(said.contains("t::Feed has no table T yet: deploy t::Deployed first"), said);
        }
        assertEquals(before, p.everything());
    }

    /** A deploy again leaves every table as it is, and every row. */
    @Test
    void aDeployAgainChangesNothing() throws Exception {
        Project p = new Project(database(), several(), "");
        p.load(null, "T", "ID,P,N\na,x,1\nb,x,2\n");
        p.load(null, "T", "ID,P,N\na,x,3\n");
        p.loadOf("t::Adds", "A", "ID\n1\n");
        if (landsViews()) {
            p.refresh("t::Views");
        }
        List<String> rows = p.everything();
        List<String> lasting = lasting(p);
        assertEquals(List.of(), p.deploy());
        assertEquals(List.of(), new Project(p.database, several(), "").deploy());
        assertEquals(rows, p.everything());
        assertEquals(lasting, lasting(p));
        assertEquals(List.of("T,3,false,1,0,1,0"), p.load(null, "T", "ID,P,N\nb,x,4\n"));
    }

    /** A table that is there with a column of another type than its model's, or one its model has not, or another key, refuses
     *  the deploy, in the words a load is refused in, and stays as it is. */
    @Test
    void aDeployOverATableOfOtherColumnsOrAnotherKeyIsRefused() throws Exception {
        Db database = database();
        Project p = new Project(database, "t::Feed", MILESTONED, KEYED, "");
        p.load(null, "T", "ID,P,N\na,x,1\n");
        List<String> rows = p.everything();
        List<String> lasting = lasting(p);
        Map<String, String> others = new java.util.LinkedHashMap<>(Map.of(KEYED.replace("N: BigInt", "N: Double"),
                "ID,P,N\na,x,1\n", KEYED.replace("N: BigInt", "M: BigInt"), "ID,P,M\na,x,2\n"));
        if (holdsATableToItsKey()) {
            others.put(KEYED.replace("pk=[ ID ]", "pk=[ ID, P ]"), "ID,P,N\na,x,1\n");
        }
        java.util.regex.Pattern words = java.util.regex.Pattern.compile("the table T has (a column|another"
                + " key) [^:]*: a (table|column) keeps [^,]*, so declare [^,]*, or [a-z ,]*");
        for (Map.Entry<String, String> other : others.entrySet()) {
            Project its = new Project(database, "t::Feed", MILESTONED, other.getKey(), "");
            String load = refused("a load of " + other.getKey(), () -> its.undeployed().load(null, "T", other.getValue()));
            java.util.regex.Matcher said = words.matcher(load);
            assertTrue(said.find(), load);
            // beside a table that is missing
            Project more = new Project(database, "t::Feed", MILESTONED, other.getKey().replace("; ]", "; NEW( ID: BigInt[1] )"
                    + " pk=[ ID ]; ]"), "");
            String deploy = refused("a deploy of " + other.getKey(), more::deploy);
            assertTrue(deploy.contains(said.group()), said.group() + " in: " + deploy);
            assertEquals(rows, p.everything());
            if (refusesADeployFirst()) {
                assertEquals(lasting, lasting(p));
            }
        }
        assertEquals(List.of("T,2,false,1,1,0,0"), p.load(null, "T", "ID,P,N\nb,x,1\n"));
    }

    /** A column that the model declares and a table that holds rows lacks: a load says to deploy first and changes nothing, a
     *  deploy adds it wherever the model writes it, and the rows that were there have nothing in it, whatever kind they are of.
     *  A load of the model before that is refused from then on. */
    @Test
    void aDeployAddsTheColumnsThatATableLacks() throws Exception {
        Db database = database();
        String adds = "Delta<" + HEADED + "> writeMode=AppendOnly";
        Project p = new Project(database, List.of(new Declared("t::Feed", MILESTONED, KEYED), new Declared("t::Adds", adds,
                "datasetGroup=adds [ A( ID: BigInt[1] ); ]")), "");
        p.load(null, "T", "ID,P,N\na,x,1\nb,y,2\n");
        p.load(null, "T", "ID,P,N\nb,y,3\n");
        p.loadOf("t::Adds", "A", "ID\n1\n");
        Project more = new Project(database, List.of(new Declared("t::Feed", MILESTONED, "[ T( 'A-Note': Varchar(10), ID: Varchar(8)[1],"
                + " DAY: StrictDate, P: Varchar(8)[1], PX: Decimal(10,2), N: BigInt, SEEN: Timestamp, OK: Boolean, D: Double, LONGER:"
                + " String, SMALL: SmallInt ) pk=[ ID ]; ]"), new Declared("t::Adds", adds,
                        "datasetGroup=adds [ A( VENUE: Varchar(10), ID: BigInt[1] ); ]")), "").undeployed();
        String header = "A-Note,ID,DAY,P,PX,N,SEEN,OK,D,LONGER,SMALL\n";
        String file = header + "new,a,2026-12-29,x,1.50,1,2026-12-29 10:00:00,true,0.5,long,7\n";
        List<String> before = p.everything();
        List<String> lasting = lasting(p);
        String said = refused("a load before the deploy", () -> more.load(null, "T", file));
        assertTrue(said.contains("the table T has no column A-Note, which the model declares: deploy t::Deployed first"), said);
        said = refused("a load before the deploy", () -> more.loadOf("t::Adds", "A", "VENUE,ID\nXLON,2\n"));
        assertTrue(said.contains("A has no column VENUE, which the model declares: deploy t::Deployed first"), said);
        assertEquals(before, p.everything());
        assertEquals(lasting, lasting(p));

        assertEquals(List.of(), more.deploy());
        String others = "day, px, seen, ok, d, longer, small";
        String kept = "SELECT id, p, n, lake_in_id, lake_out_id FROM t ORDER BY id, lake_in_id";
        assertEquals(List.of("a,x,1,1,999999999", "b,y,2,1,1", "b,y,3,2,999999999"), p.rows(kept));
        assertEquals(List.of("3,0,0,0,0,0,0,0"), p.rows("SELECT count(*), " + java.util.Arrays.stream(others.split(", ")).map(c ->
                "count(" + c + ")").collect(Collectors.joining(", ")) + " FROM t"));
        List<String> deployed = lasting(p);
        for (Map.Entry<String, Callable<?>> older : Map.<String, Callable<?>>of("T", () -> p.load(null, "T", "ID,P,N\nc,x,1\n"), "A",
                () -> p.loadOf("t::Adds", "A", "ID\n2\n")).entrySet()) {
            said = refused("a load of the model before", older.getValue());
            assertTrue(said.contains(older.getKey() + " has a column the model does not declare"), said);
        }
        assertEquals(List.of(), more.deploy());
        assertEquals(deployed, lasting(p));

        assertEquals(List.of("T,3,false,1,0,1,0"), more.load(null, "T", file));
        assertEquals(List.of("A,2,false,1,1,0,0"), more.loadOf("t::Adds", "A", "VENUE,ID\nXLON,2\n"));
        assertEquals(List.of("a,x,1,1,2", "a,x,1,3,999999999", "b,y,2,1,1", "b,y,3,2,999999999"), p.rows(kept));
        assertEquals(List.of("4,1,1,1,1,1,1,1"), p.rows("SELECT count(*), " + java.util.Arrays.stream(others.split(", ")).map(c ->
                "count(" + c + ")").collect(Collectors.joining(", ")) + " FROM t"));
        if (answersQueries()) {
            assertEquals(List.of("ID,A-Note,SMALL,PX", "a,new,7,1.50", "b,,,"), more.query("|#I{t::Feed.T}#->latest()"
                    + "->select(~[ID, 'A-Note', SMALL, PX])->sort(~ID->ascending())"));
            assertEquals(List.of("ID,VENUE", "1,", "2,XLON"), more.query("|#I{t::Adds.A}#->select(~[ID, VENUE])"
                    + "->sort(~ID->ascending())"));
        }
    }

    /** What a table that holds rows cannot take refuses the whole deploy, in words that say what the model declares and what
     *  to do, before it has added a column or made a table for anything beside it; a load is refused in the same words. */
    @Test
    void aDeployThatIsRefusedHasAddedNothing() throws Exception {
        Db database = database();
        String appended = "Delta<" + HEADED + "> writeMode=AppendOnly";
        String table = "[ T( ID: Varchar(8)[1], SYMBOL: %s, N: BigInt%s )%s; ]";
        Declared other = new Declared("t::Other", MILESTONED, KEYED.replace("T(", "OTHER("));
        Project p = new Project(database, List.of(other, new Declared("t::Feed", MILESTONED, table.formatted("Varchar(8)", "",
                " pk=[ ID ]"))), "");
        p.loadOf("t::Other", "OTHER", "ID,P,N\na,x,1\n");
        p.loadOf("t::Feed", "T", "ID,SYMBOL,N\na,IBM,1\n");
        List<String> rows = p.everything();
        List<String> lasting = lasting(p);
        String another = ", or give the dataset another name, which makes a new table";
        Map<Declared, String> cases = new java.util.LinkedHashMap<>();
        cases.put(new Declared("t::Feed", MILESTONED, table.formatted("Varchar(8)", ", VENUE: Varchar(4)[1]", " pk=[ ID ]")),
                "the table T has no column VENUE, which the model declares required: declare it optional ([0..1]), since the"
                        + " rows already there have nothing in it");
        cases.put(new Declared("t::Feed", MILESTONED, "[ T( ID: Varchar(8)[1], SYMBOL: Varchar(8), VENUE: Varchar(4) ) pk=[ ID ]; ]"),
                "the table T has a column the model does not declare: a table keeps every column, so declare it again" + another);
        cases.put(new Declared("t::Feed", MILESTONED, table.formatted("BigInt", ", VENUE: Varchar(4)", " pk=[ ID ]")),
                "the table T has a column SYMBOL of another type than %s, which the model declares: a column keeps its type, so"
                        + " declare that one, or a new column");
        if (tellsALongerTextApart()) {
            cases.put(new Declared("t::Feed", MILESTONED, table.formatted("Varchar(40)", "", " pk=[ ID ]")), "the table T has a"
                    + " column SYMBOL of another type than %s, which the model declares: a column keeps its type");
        }
        if (holdsATableToItsKey()) {
            cases.put(new Declared("t::Feed", MILESTONED, table.formatted("Varchar(8)[1]", ", VENUE: Varchar(4)",
                    " pk=[ ID, SYMBOL ]")), "the table T has another key than ID, SYMBOL, which the model declares: a table keeps"
                            + " its key, so declare that one" + another);
        }
        cases.put(new Declared("t::Feed", appended, table.formatted("Varchar(8)", ", VENUE: Varchar(4)", "")), "the table T is kept"
                + " by another write mode than the one the model declares: a table keeps its write mode, so declare that one"
                + another);
        for (Map.Entry<Declared, String> one : cases.entrySet()) {
            // a table that would take a column, and one that is missing, each before and after it
            Project its = new Project(database, List.of(new Declared("t::Other", MILESTONED, KEYED.replace("T( ID", "OTHER( NEW:"
                    + " BigInt, ID")), one.getKey(), new Declared("t::New", appended, "[ NEW( ID: BigInt ); ]")), "");
            java.util.regex.Pattern words = java.util.regex.Pattern.compile(java.util.Arrays.stream(one.getValue().split("%s", -1))
                    .map(java.util.regex.Pattern::quote).collect(Collectors.joining("[A-Za-z0-9() ]+")));
            String deploy = refused("a deploy of " + one.getKey(), its::deploy);
            assertTrue(words.matcher(deploy).find(), words + " in: " + deploy);
            if (refusesADeployFirst()) {
                assertEquals(lasting, lasting(p), one.getValue());
            }
            String header = one.getKey().datasets().replaceAll("(?s)^.*?\\( | \\).*$", "").replaceAll(": [^,]*(,\\d+\\))?", "");
            String load = refused("a load of " + one.getKey(), () -> its.undeployed().loadOf("t::Feed", "T", header.replace(" ", "")
                    + "\n"));
            assertTrue(words.matcher(load).find(), words + " in: " + load);
            assertEquals(rows, p.everything());
        }
        assertEquals(List.of("OTHER,2,false,1,1,0,0"), p.undeployed().loadOf("t::Other", "OTHER", "ID,P,N\nb,x,1\n"));
    }

    /** Loads under way while a deploy adds a column to their table: each lands whole or is refused by name, and nothing of one
     *  that is refused is there. */
    @Test
    void aLoadUnderWayAsAColumnIsAddedLandsWholeOrNotAtAll() throws Exception {
        if (!landsAtOnce()) {
            return;
        }
        Db database = database();
        Project p = new Project(database, "t::Feed", MILESTONED, KEYED, "");
        p.deploy();
        Project more = new Project(database, "t::Feed", MILESTONED, KEYED.replace("N: BigInt", "N: BigInt, M: BigInt"), "");
        int rows = 500;
        java.util.function.IntFunction<String> file = batch -> "ID,P,N\n" + java.util.stream.IntStream.range(0, rows).mapToObj(i ->
                batch + "-" + i + ",x," + i + "\n").collect(Collectors.joining());
        java.util.concurrent.CountDownLatch landed = new java.util.concurrent.CountDownLatch(1);
        CompletableFuture<Integer> loads = CompletableFuture.supplyAsync(() -> {
            for (int batch = 0; ; batch++) {
                int its = batch;
                try {
                    p.planned(null, "T", file.apply(its)).besideADeploy().run(new RunControl());
                    landed.countDown();
                } catch (IOException | RuntimeException e) {
                    landed.countDown();
                    assertTrue(said(String.valueOf(e.getMessage())).contains("the table T has a column the model does not declare"),
                            String.valueOf(e.getMessage()));
                    return its;
                }
            }
        });
        landed.await();
        more.deploy();
        int whole = loads.get(5, java.util.concurrent.TimeUnit.MINUTES);
        assertTrue(whole > 0);
        assertEquals(List.of(whole * rows + "," + whole + "," + whole), p.rows("SELECT count(*), max(lake_in_id), count(DISTINCT"
                + " lake_in_id) FROM t"));
        assertEquals(List.of("T," + (whole + 1) + ",false,1,1,0,0"), more.load(null, "T", "ID,P,N,M\nlast,x,1,2\n"));
    }

    /** A table in a schema that a deploy lands in, and that none of its ingests has, is named, and stays; one in another schema
     *  is not its to name. */
    @Test
    void aDeployNamesATableThatNoneOfItsIngestsHas() throws Exception {
        Db database = database();
        Declared feed = new Declared("t::Feed", MILESTONED, KEYED);
        Project all = new Project(database, List.of(feed, new Declared("t::Gone", MILESTONED, KEYED.replace("T(", "GONE(")),
                new Declared("t::Adds", MILESTONED, "datasetGroup=adds " + KEYED)), "");
        assertEquals(List.of(), all.deploy());
        all.loadOf("t::Gone", "GONE", "ID,P,N\na,x,1\n");
        List<String> rows = all.everything();
        List<String> lasting = lasting(all);
        List<String> said = new Project(database, List.of(feed), "").deploy().stream().map(l -> l.toLowerCase(
                java.util.Locale.ROOT)).filter(l -> !l.contains(".batch_")).toList();
        assertEquals(namesOthersTables() ? 1 : 0, said.size(), said.toString());
        assertTrue(said.stream().allMatch(l -> l.startsWith(",") && l.endsWith(".gone,table of no ingest it deploys")),
                said.toString());
        assertEquals(rows, all.everything());
        assertEquals(lasting, lasting(all));
    }

    /** legend-engine's own append-only case (its loader's {@code AppendOnlyTest}): its files, a header written before
     *  each, and the rows and batches it expects. */
    @Test
    void legendEnginesAppendedCase() throws Exception {
        Project p = new Project(database(), "t::Main", "[ main( NAME: Varchar(64)[1], INCOME: BigInt,"
                + " EXPIRY_DATE: StrictDate ); ]");
        Path cases = Runfile.property("legend.engine.appended").getParent().getParent().getParent();
        for (int pass = 1; pass <= 2; pass++) {
            assertEquals(List.of("main," + pass + ",false,3,3,0,0"), p.load(null, "main", "NAME,INCOME,EXPIRY_DATE\n"
                    + Files.readString(cases.resolve("input/vanilla_case/data_pass" + pass + ".csv"))));
            assertEquals(Files.readAllLines(cases.resolve("expected/vanilla_case/expected_pass" + pass + ".csv")),
                    p.rows("SELECT name, income, expiry_date, lake_in_id FROM main ORDER BY lake_in_id, income"));
        }
    }

    @Test
    void everyTypeLandsAndReadsBackTheSame() throws Exception {
        Project p = new Project(database(), "t::Every", """
                datasetGroup=desk
                [
                  EVERY( ID: Varchar(20)[1], 'Free Text': String, N: BigInt, I: Int, S: SmallInt, T: TinyInt, F: Float4,
                    D: Double, P: Decimal(10,2), Q: Numeric(12,3), AT: Timestamp, DAY: StrictDate, OK: Boolean ) pk=[ ID ];
                ]
                """);
        String header = "ID,Free Text,N,I,S,T,F,D,P,Q,AT,DAY,OK";
        assertEquals(List.of("EVERY,1,false,3,3,0,0"), p.load(null, "EVERY", header + "\n"
                + "a,\"says \"\"hi\"\", twice\",9223372036854775807,-2147483648,32767,1,1.5,0.1,12.30,1.125,"
                + "2026-12-22 09:00:00.123456,2026-12-22,true\n"
                + "b,é ünï,-9223372036854775808, 0 ,0,0,-0.25,1e3,-0.01, 0,2026-12-22T09:00:00-05:00,2026-02-28,false\n"
                + "c,,,,,,,,,,,,\n"));
        if (!answersQueries()) {
            return;
        }
        assertEquals(List.of(header,
                "a,\"says \"\"hi\"\", twice\",9223372036854775807,-2147483648,32767,1,1.5,0.1,12.30,1.125,"
                        + "2026-12-22T09:00:00.123456000Z,2026-12-22,true",
                "b,é ünï,-9223372036854775808,0,0,0,-0.25,1000.0,-0.01,0.000,2026-12-22T14:00:00.000000000Z,"
                        + "2026-02-28,false",
                "c,,,,,,,,,,,,"), p.query("|#I{t::Every.EVERY}#->sort(~ID->ascending())"));
        assertEquals(p.query("|#I{t::Every.EVERY}#->sort(~ID->ascending())"), p.query("|#I{t::Every.EVERY}#"
                + at("t__Every", 1) + "->sort(~ID->ascending())"), "as of its batch");
        assertEquals(List.of("EVERY,2,false,0,0,0,0"), p.loadMaybeEmpty(null, "EVERY", header + "\n"), "a file of no rows");
    }

    /** What a batch says of itself, and that each ingest's batches are numbered by themselves. */
    @Test
    void aBatchIsRecorded() throws Exception {
        Db database = database();
        Project p = new Project(database, "t::Two", "[ A( ID: BigInt ); B( ID: BigInt ); ]");
        Project other = new Project(database, "t::Other", "[ C( ID: BigInt ); ]");
        assertEquals(List.of("A,1,false,2,2,0,0", "B,1,false,1,1,0,0"), p.load("eod-1", "A", "ID\n1\n2\n", "B", "ID\n3\n"));
        assertEquals(List.of("C,1,false,1,1,0,0"), other.load(null, "C", "ID\n9\n"));
        assertEquals(List.of("A,2,false,1,1,0,0", "B,2,false,0,0,0,0"), p.loadMaybeEmpty(null, "A", "ID\n1\n", "B",
                "ID\n"));
        assertEquals(List.of("t::Other,1", "t::Two,2"), last(p, "t::Two", "t::Other"));
        assertEquals(List.of("a,1,DONE,eod-1,t::Two,A", "a,2,DONE,64,t::Two,A", "b,1,DONE,eod-1,t::Two,B",
                        "b,2,DONE,64,t::Two,B", "c,1,DONE,64,t::Other,C"),
                p.rows("SELECT table_name, table_batch_id, batch_status, CASE WHEN length(ingest_request_id) = 64 THEN '64'"
                        + " ELSE ingest_request_id END, " + members("additional_metadata", "ingest", "dataset")
                        + " FROM batch_metadata ORDER BY 1, 2"));
        assertEquals(List.of("[\"A-1.csv\"],2,2,0,0,0"), p.rows("SELECT " + members("batch_source_info", "file_paths") + ", "
                + members("batch_statistics", "incomingRecordCount", "rowsInserted", "rowsUpdated", "rowsDeleted",
                        "rowsTerminated") + " FROM batch_metadata WHERE " + members("additional_metadata", "dataset")
                + " = 'A' AND table_batch_id = 1"));
        assertEquals(List.of("0"), p.rows("SELECT count(*) FROM batch_metadata WHERE batch_start_ts_utc IS NULL OR"
                + " batch_start_ts_utc <> batch_end_ts_utc"));
    }

    /** The {@code names} of a column that holds an object, each as a text. */
    private String members(String column, String... names) {
        return Stream.of(names).map(n -> member(column, n)).collect(Collectors.joining(", "));
    }

    /** An appended row says the batch it came in and stays open, whatever its key, so the rule that reads a milestoned
     *  table as of a batch reads this one; a plain read shows neither column. */
    @Test
    void anAppendedTableReadsAsOfABatch() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt ) pk=[ ID ]; ]");
        p.load(null, "T", "ID\n1\n2\n");
        p.load(null, "T", "ID\n1\n");
        p.load(null, "T", "ID\n3\n");
        assertEquals(List.of("1,1,999999999", "2,1,999999999", "1,2,999999999", "3,3,999999999"),
                p.rows("SELECT id, lake_in_id, lake_out_id FROM t ORDER BY 2, 1"));
        List<List<String>> asOf = List.of(List.of("1", "2"), List.of("1", "1", "2"), List.of("1", "1", "2", "3"));
        for (int batch = 1; batch <= asOf.size(); batch++) {
            assertEquals(asOf.get(batch - 1), p.rows("SELECT id FROM t WHERE lake_in_id <= " + batch + " AND lake_out_id >= "
                    + batch + " ORDER BY 1"));
        }
        if (!answersQueries()) {
            return;
        }
        assertEquals(List.of("ID", "1", "1", "2", "3"), p.query("|#I{t::One.T}#->sort(~ID->ascending())"));
        for (int batch = 1; batch <= asOf.size(); batch++) {
            assertEquals(Stream.concat(Stream.of("ID"), asOf.get(batch - 1).stream()).toList(),
                    p.query("|#I{t::One.T}#" + at("t__One", batch) + "->sort(~ID->ascending())"), "at batch " + batch);
        }
        assertEquals(List.of("ID", "1", "1", "2", "3"), p.query("|#I{t::One.T}#" + at("t__One", 9)
                + "->sort(~ID->ascending())"), "a batch that has not landed yet: the rows there are now");
        assertEquals(List.of("ID", "2"), p.query("|#I{t::One.T}#->filter(r|$r.ID > 1)" + at("t__One", 2)), "under a filter");
        String counted = "->extend(over(~ID), ~n:{p,w,r|1}:y|$y->count())->sort(~ID->ascending())";
        assertEquals(List.of("ID,n", "1,2", "1,2", "2,1", "3,1"), p.query("|#I{t::One.T}#" + at("t__One", 3) + counted),
                "a key a later batch brought again is counted twice");
        assertEquals(List.of("ID,n", "1,2", "1,2", "2,1", "3,1"), p.query("|#I{t::One.T}#" + counted),
                "and in a plain read: the dataset's key is no key of the table a history target keeps");
    }

    /** The call that reads a relation's datasets as they were at {@code batch} of the ingest a vector writes
     *  {@code ingest}. */
    static String at(String ingest, int batch) {
        return "->forVectorJSON('{\"" + ingest + "\": {\"batchId\": " + batch + "}}')";
    }

    /** The record of a dataset's batches read as a relation: a row for each batch the dataset was sent in, none of
     *  another dataset's or another ingest's, whose members are read as any document's are. */
    @Test
    void aDatasetsBatchesAreReadAsARelation() throws Exception {
        if (!answersQueries()) {
            return;
        }
        Db database = database();
        Project p = new Project(database, "t::Two", "datasetGroup=desk [ A( ID: BigInt ); B( ID: BigInt ); ]");
        Project other = new Project(database, "t::Other", "datasetGroup=desk [ C( ID: BigInt ); ]");
        p.load("eod-1", "A", "ID\n1\n2\n", "B", "ID\n3\n");
        other.load("eod-1", "C", "ID\n9\n");
        p.loadMaybeEmpty("eod-2", "A", "ID\n1\n", "B", "ID\n");
        String read = "->extend(~[rows: r|$r.batch_statistics->get('rowsInserted')->to(@Integer), dataset:"
                + " r|$r.additional_metadata->get('dataset')->to(@String), at_once: r|$r.batch_start_ts_utc =="
                + " $r.batch_end_ts_utc])->select(~[table_batch_id, batch_status, ingest_request_id, rows, dataset, at_once])"
                + "->sort(~table_batch_id->ascending())";
        String header = "table_batch_id,batch_status,ingest_request_id,rows,dataset,at_once";
        assertEquals(List.of(header, "1,DONE,eod-1,2,A,true", "2,DONE,eod-2,1,A,true"),
                p.query("|#I{t::Two.A|metadata}#" + read));
        assertEquals(List.of(header, "1,DONE,eod-1,1,B,true", "2,DONE,eod-2,0,B,true"),
                p.query("|#I{t::Two.B|metadata}#" + read));
        assertEquals(List.of(header, "1,DONE,eod-1,1,C,true"), other.query("|#I{t::Other.C|metadata}#" + read));
        assertEquals(List.of("table_name,files", "desk.a,1", "desk.a,1"), p.query("|#I{t::Two.A|metadata}#->extend(~files:"
                + " r|$r.batch_source_info->get('file_paths')->toMany(@String)->size())->select(~[table_name, files])")
                .stream().map(HistoryLoads::said).toList());
        assertEquals(List.of("n", "2"), p.query("|#I{t::Two.A}#" + at("t__Two", 1)
                + "->join(#I{t::Two.A|metadata}#, JoinKind.INNER, {a, b|$a.ID == $b.table_batch_id})"
                + "->groupBy(~[], ~n: r|$r.ID: y|$y->count())"), "beside the dataset's rows");
    }

    /** What a batch says of itself is kept in its record as it was given, and read there as its class. The same delivery
     *  again must say the same, in whatever order; and a batch may say nothing. */
    @Test
    void aBatchKeepsWhatItSaysOfItself() throws Exception {
        if (!answersQueries()) {
            return;
        }
        Db database = database();
        String lands = "Delta<" + HEADED + "> writeMode=AppendOnly batchAttributesType=t::Info";
        String classes = """
                ###Pure
                Class t::Source { system: String[1]; }
                Class t::Info
                { day: StrictDate[1]; at: DateTime[0..1]; rows: Integer[0..1]; fee: Decimal[0..1]; note: String[0..1];
                  source: t::Source[0..1]; }
                """;
        Project p = new Project(database, "t::One", lands, "[ T( ID: BigInt ); ]", classes);
        String full = "{\"day\": \"2026-12-24\", \"at\": \"2026-12-24T17:30:00Z\", \"rows\": 9007199254740993, \"fee\": 0.10,"
                + " \"note\": \"it's $$ \\\\ \\\"é\\\"\", \"source\": {\"system\": \"eod\"}}";
        assertEquals(List.of("T,1,false,1,1,0,0"), p.saying(full, "one", "ID\n1\n"));
        assertEquals(List.of("T,2,false,1,1,0,0"), p.saying("{\"note\": null, \"day\": \"2026-12-25\"}", "two", "ID\n2\n"));
        assertEquals(List.of("T,3,false,1,1,0,0"), p.saying(null, "three", "ID\n3\n"));
        String read = "|#I{t::One.T|metadata}#->extend(~[day: r|$r.additional_metadata->get('batch_attributes')->to(@t::Info)"
                + ".day, rows: r|$r.additional_metadata->get('batch_attributes')->to(@t::Info).rows, note: r|$r"
                + ".additional_metadata->get('batch_attributes')->to(@t::Info).note, system: r|$r.additional_metadata"
                + "->get('batch_attributes')->get('source')->get('system')->to(@String)])"
                + "->select(~[table_batch_id, day, rows, note, system])->sort(~table_batch_id->ascending())";
        List<String> kept = p.query(read);
        assertEquals(List.of("table_batch_id,day,rows,note,system", "1,2026-12-24,9007199254740993,\"it's $$ \\ \"\"é\"\"\",eod",
                "2,2026-12-25,,,", "3,,,,"), kept);
        // each number as it was given, a decimal of as many digits as a document's keeps and one that ends in zeros
        Project fees = new Project(database(), "t::One", lands, "[ T( ID: BigInt ); ]", classes);
        for (String fee : List.of("12345678901234.56", "100", "900719925474099000", "-0.000125")) {
            fees.saying("{\"day\": \"2026-12-24\", \"fee\": " + fee + "}", fee, "ID\n1\n");
        }
        assertEquals(List.of("table_batch_id,same", "1,true", "2,true", "3,true", "4,true"), fees.query("|#I{t::One.T|metadata}#"
                + "->extend(~same: r|$r.additional_metadata->get('batch_attributes')->to(@t::Info).fee =="
                + " $r.ingest_request_id->toOne()->parseDecimal())->select(~[table_batch_id, same])"
                + "->sort(~table_batch_id->ascending())"));
        List<String> landed = p.everything();
        assertEquals(List.of("T,1,true,1,1,0,0"), p.saying(full, "one", "ID\n1\n"));
        assertEquals(List.of("T,2,true,1,1,0,0"), p.saying("{\"day\": \"2026-12-25\"}", "two", "ID\n2\n"));
        assertEquals(List.of("T,1,true,1,1,0,0"), new Project(database, "t::One", lands, "[ T( ID: BigInt ); ]",
                classes.replace("day: StrictDate[1]; at: DateTime[0..1];", "at: DateTime[0..1]; day: StrictDate[1];"))
                .saying(full, "one", "ID\n1\n"), "its class's properties in another order");
        String words = "has landed with other batch attributes";
        for (String other : Arrays.asList(full.replace("0.10", "0.11"), null)) {
            assertTrue(refused("another document", () -> p.saying(other, "one", "ID\n1\n")).contains("the request one "
                    + words));
        }
        assertTrue(refused("one where it said none", () -> p.saying(full, "three", "ID\n3\n")).contains(words));
        assertEquals(landed, p.everything());
        assertEquals(List.of("T,4,false,1,1,0,0"), p.saying(full, "one, corrected", "ID\n1\n"));
    }

    /** A table of ticks only grows: a correction is another row, of a later update. Its data product shows each tick as it
     *  was updated last, in whatever order its versions came, to the last digit of a second its column keeps. */
    @Test
    void theLastVersionOfATickIsRead() throws Exception {
        Project p = new Project(database(), "t::Ticks", "Delta<" + HEADED + "> writeMode=AppendOnly", "[ TICKS( TS: Timestamp[1], SYMBOL:"
                + " Varchar(64)[1], SEQ: Int[1], UPDATED_AT: Timestamp, DATA: Variant ) pk=[ TS, SYMBOL, SEQ ]"
                + " storageLayoutClusterColumns=[ TS, SYMBOL ]; ]", """
                ###DataProduct
                DataProduct t::Market
                {
                  title: 'Ticks'
                  description: 'Each tick as it was updated last'
                  accessPoints:
                  [
                    ticks ('ticks')
                    [
                      last ('each tick as it was updated last'): LH(|#I{t::Ticks.TICKS}#->extend(over(~[TS, SYMBOL, SEQ],
                        ~UPDATED_AT->descending()), ~version:{p,w,r|$p->rowNumber($r)})->filter(t|$t.version == 1)->select(~[TS,
                        SYMBOL, SEQ, DATA]))
                    ]
                  ]
                }
                """);
        String at = "2026-12-22T09:30:00." + "123456788".substring(0, digits());
        String next = "2026-12-22T09:30:00." + "123457789".substring(0, digits());
        String header = "TS,SYMBOL,SEQ,UPDATED_AT,DATA\n";
        String row = "%s,%s,%s,2026-12-22T%s,\"{\"\"px\"\":%s}\"\n";
        assertEquals(List.of("TICKS,1,false,4,4,0,0"), p.load(null, "TICKS", header + row.formatted(next, "AB", 0, "10:00", 3)
                + row.formatted(at, "AB", 1, "10:00", 2) + row.formatted(at, "AB", 0, "10:00", 1)
                + row.formatted("2026-12-21", "CD", 0, "10:00", 4)));
        // a correction, a late tick of a day that had landed, and a version older than one that has
        assertEquals(List.of("TICKS,2,false,3,3,0,0"), p.load(null, "TICKS", header + row.formatted(at, "AB", 1, "11:00", 2.5)
                + row.formatted("2026-12-21", "AB", 0, "11:00", 5) + row.formatted("2026-12-21", "CD", 0, "09:00", 6)));
        if (!answersQueries()) {
            return;
        }
        assertEquals(List.of("TS,SYMBOL,SEQ,px", at + "0".repeat(9 - digits()) + "Z,AB,0,1.0", at + "0".repeat(9 - digits())
                + "Z,AB,1,2.5"), p.query("|#P{t::Market.last}#->filter(t|$t.SYMBOL == 'AB')->extend(~px:t|$t.DATA->get('px')"
                        + "->to(@Float))->select(~[TS, SYMBOL, SEQ, px])->sort([~TS->ascending(), ~SEQ->ascending()])->slice(1, 3)"));
        assertEquals(List.of("5,4.0"), p.query("|#P{t::Market.last}#->extend(~px:t|$t.DATA->get('px')->to(@Float))->groupBy(~[],"
                + " ~[n:t|$t.SEQ:y|$y->count(), cd:t|if($t.SYMBOL == 'CD', |$t.px, |0.0):y|$y->sum()])").subList(1, 2));
    }

    /** A delivery that comes again, by its caller's id or by its files, lands nothing and is answered with the batch it
     *  was, whatever has landed since. */
    @Test
    void theSameDeliveryLandsOnce() throws Exception {
        Project p = new Project(database(), "t::Two", "datasetGroup=desk [ A( ID: BigInt ); B( ID: BigInt ); ]");
        String[] named = {"A", "ID\n1\n2\n", "B", "ID\n3\n"};
        String[] unnamed = {"A", "ID\n4\n", "B", "ID\n"};
        assertEquals(List.of("A,1,false,2,2,0,0", "B,1,false,1,1,0,0"), p.load("eod's", named));
        assertEquals(List.of("A,2,false,1,1,0,0", "B,2,false,0,0,0,0"), p.loadMaybeEmpty(null, unnamed));
        List<String> landed = p.everything();
        for (int again = 1; again <= 2; again++) {
            assertEquals(List.of("A,1,true,2,2,0,0", "B,1,true,1,1,0,0"), p.load("eod's", named));
            assertEquals(List.of("A,2,true,1,1,0,0", "B,2,true,0,0,0,0"), p.load(null, unnamed));
        }
        assertEquals(landed, p.everything());
    }

    @Test
    void anotherDeliveryOfTheSameFilesOrTheSameIdLands() throws Exception {
        Db database = database();
        Project p = new Project(database, "t::One", "[ A( ID: BigInt ); ]");
        p.load("eod's", "A", "ID\n4\n");
        assertEquals(List.of("A,2,false,1,1,0,0"), p.load("the same files, delivered again", "A", "ID\n4\n"));
        assertEquals(List.of("C,1,false,1,1,0,0"), new Project(database, "t::Other", "[ C( ID: BigInt ); ]").load("eod's", "C",
                "ID\n4\n"), "another ingest's");
    }

    /** Given no id, a delivery is each file with the dataset it is for, in whatever order the model or the caller names
     *  them. */
    @Test
    void aDeliveryIsEachFileWithItsDataset() throws Exception {
        Db database = database();
        assertEquals(List.of("A,1,false,1,1,0,0", "B,1,false,2,2,0,0"), new Project(database, "t::Two",
                "[ A( ID: BigInt ); B( ID: BigInt ); ]").load(null, "A", "ID\n1\n", "B", "ID\n2\n3\n"));
        Project turned = new Project(database, "t::Two", "[ B( ID: BigInt ); A( ID: BigInt ); ]");
        assertEquals(List.of("A,1,true,1,1,0,0", "B,1,true,2,2,0,0"), turned.load(null, "B", "ID\n2\n3\n", "A", "ID\n1\n"));
        assertEquals(List.of("A,2,false,2,2,0,0", "B,2,false,1,1,0,0"), turned.load(null, "A", "ID\n2\n3\n", "B", "ID\n1\n"),
                "each other's files");
    }

    @Test
    void anIdThatLandedWithOtherFilesIsRefused() throws Exception {
        Db database = database();
        Project p = new Project(database, "t::Two", "[ A( ID: BigInt ); B( ID: BigInt ); ]");
        p.load("eod", "A", "ID\n1\n", "B", "ID\n2\n");
        List<String> landed = p.everything();
        String words = "the request eod has landed with other files";
        assertTrue(refused("another file", () -> p.load("eod", "A", "ID\n1\n", "B", "ID\n3\n")).contains(words));
        assertTrue(refused("each other's", () -> p.load("eod", "A", "ID\n2\n", "B", "ID\n1\n")).contains(words));
        Project more = new Project(database, "t::Two", "[ A( ID: BigInt ); B( ID: BigInt ); C( ID: BigInt ); ]");
        assertTrue(refused("one more", () -> more.load("eod", "A", "ID\n1\n", "B", "ID\n2\n", "C", "ID\n9\n"))
                .contains(words));
        assertEquals(landed, p.everything());
        assertEquals(List.of("A,2,false,1,1,0,0", "B,2,false,1,1,0,0"), p.load("eod-2", "A", "ID\n1\n", "B", "ID\n3\n"));
    }

    /** A batch that breaks leaves nothing, whichever step breaks it: here its second file does, after the first one's rows
     *  were added. */
    @Test
    void aFirstBatchThatBreaksLeavesNothing() throws Exception {
        whatBreaksLeaves(List.of(), new Project(database(), "t::Two", TWO));
    }

    @Test
    void aBatchThatBreaksLeavesNothing() throws Exception {
        Project p = new Project(database(), "t::Two", TWO);
        p.load(null, "FIRST", "ID\n7\n", "SECOND", "ID,N,AT\na,1,2026-12-22 09:00:00\n");
        whatBreaksLeaves(p.everything(), p);
        // and none of them took a number
        assertEquals(List.of("FIRST,2,false,1,1,0,0", "SECOND,2,false,0,0,0,0"), p.loadMaybeEmpty(null, "FIRST", "ID\n2\n", "SECOND",
                "ID,N,AT\n"));
    }

    private static final String TWO = "datasetGroup=desk [ FIRST( ID: BigInt ); SECOND( ID: Varchar(8)[1], N: BigInt, AT:"
            + " Timestamp ) pk=[ ID ]; ]";

    private static void whatBreaksLeaves(List<String> landed, Project p) {
        for (String second : List.of("N,AT\n1,\n", "ID,N\na,1\n", "", "ID,N,AT\na,1\n", "ID,N,AT\na,1,,x\n",
                "ID,N,AT\na,x,\n", "ID,N,AT\na,1.7,\n", "ID,N,AT\na,9223372036854775808,\n", "ID,N,AT\na,1,2026-02-30\n",
                "ID,N,AT\n,1,\n", "ID,N,AT\na,1,\na,2,\n")) {
            String said = refused(second, () -> p.load(null, "FIRST", "ID\n1\n", "SECOND", second));
            assertTrue(names(said, "SECOND"), said);
            assertEquals(landed, p.everything(), second);
        }
    }

    /** Ten datasets land in one batch or none does, however many of them a database lands at a time: where two are wrong the
     *  first of the ingest's is told, and those before and after it leave nothing. */
    @Test
    void ofManyDatasetsTheFirstThatIsWrongIsTold() throws Exception {
        List<String> names = java.util.stream.IntStream.range(0, 10).mapToObj(i -> "D" + i).toList();
        for (String mode : List.of("AppendOnly", "BatchMilestoned")) {
            Project p = new Project(database(), "t::Many", "Delta<" + HEADED + "> writeMode=" + mode, "[ " + names.stream().map(n ->
                    n + "( ID: Varchar(8)[1], N: BigInt ) pk=[ ID ]").collect(java.util.stream.Collectors.joining("; ")) + "; ]", "");
            String twice = "ID,N\na,1\na,2\n";
            for (String wrong : List.of(twice, "ID,N\na,x\n", "ID,N\n")) {
                String said = refused(wrong, () -> p.load(null, many(names, wrong, List.of("D3", "D8"))));
                assertTrue(names(said, "D3") && !names(said, "D8"), said);
                assertEquals(List.of(), p.everything(), wrong);
            }
            for (int batch = 1; batch <= 2; batch++) {
                int its = batch;
                assertEquals(names.stream().map(n -> n + "," + its + ",false,1," + (its == 2 && mode.equals("BatchMilestoned")
                        ? "0,1,0" : "1,0,0")).toList(), p.load(null, many(names, "ID,N\na," + its + "\n", names)));
            }
            assertEquals(List.of("2"), p.rows("SELECT MAX(n) FROM d9"));
        }
    }

    static String[] many(List<String> names, String some, java.util.Collection<String> of) {
        return names.stream().flatMap(n -> java.util.stream.Stream.of(n, of.contains(n) ? some
                : "ID,N\na,1\n")).toArray(String[]::new);
    }

    /** A header whose names have line breaks, commas and quotes in them is read whole, and the lines after it counted from its end:
     *  a column of the dataset's among them, and one that is not read. */
    @Test
    void aHeaderMayTakeSeveralLines() throws Exception {
        if (!readsByName()) {
            return;
        }
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt[1], 'MY\nN': BigInt ); ]");
        String header = "\"a \"\"note\"\",\nin two lines\",ID,\"MY\nN\",it's\n";
        assertEquals(List.of("T,1,false,2,2,0,0"), p.load(null, "T", header + "x,1,10,\ny,2,20,\n").stream().filter(r -> r.startsWith(
                "T,")).map(r -> r.substring(0, 17)).toList());
        // whichever case the table keeps its name in
        assertEquals(List.of("1,10", "2,20"), p.rows("SELECT * FROM t ORDER BY id").stream().map(r -> r.substring(0, 4)).toList());
        if (tellsARow()) {
            String said = refused("its fourth line", () -> p.load(null, "T", header + "x,1,z,\n"));
            assertTrue(said.contains("', line 4: its column MY\nN is not a whole number"), said);
        }
    }

    /** A column that has no name, as a program writes that numbers its rows, is one more that is not read. */
    @Test
    void aColumnWithNoNameIsNotRead() throws Exception {
        if (!readsByName()) {
            return;
        }
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt[1], N: BigInt ); ]");
        assertEquals(List.of("T,1,false,2,2,0,0,(no name)"), p.load(null, "T", ",ID,N\n0,1,10\n1,2,20\n"));
        assertEquals(List.of("T,2,false,1,1,0,0,(no name)"), p.load(null, "T", "N,\"\",ID,\n30,0,3,x\n"));
        assertEquals(List.of("1,10", "2,20", "3,30"), p.rows("SELECT id, n FROM t ORDER BY id"));
    }

    /** A column that may be missing is missing where a Parquet file has one of its name in another case alone, which is one more
     *  that is not read. */
    @Test
    void aParquetColumnInAnotherCaseIsNoColumnOfTheDatasets() throws Exception {
        if (!readsParquet()) {
            return;
        }
        Project p = new Project(database(), "t::One", "Parquet", "[ T( ID: BigInt[1], 'LAST, FIRST': BigInt ); ]");
        assertEquals(List.of("T,1,false,2,2,0,0,\"ID, x, Last, First\""), p.plannedFile("T", parquet("comma"), Set.of("LAST, FIRST"))
                .run(new RunControl()).stream().map(r -> r.replace("Last, First, ID, x", "ID, x, Last, First")).toList());
        assertEquals(List.of("1,null", "2,null"), p.rows("SELECT id, \"LAST, FIRST\" FROM t ORDER BY id"));
    }

    /** A file with a header is read by its columns' names: whatever their order, one that its dataset has not is not read,
     *  which the load says, and one that the file has not is refused, but where it may be missing. */
    @Test
    void aFileIsReadByItsColumnsNames() throws Exception {
        if (!readsByName()) {
            return;
        }
        String columns = "( ID: Varchar(8)[1], BOOK: Varchar(8), QTY: BigInt[1] ) pk=[ ID ]; ]";
        String mode = "Delta<" + HEADED + "> writeMode=BatchMilestoned";
        Db database = database();
        Project p = new Project(database, "t::Trades", mode, "[ TRADE" + columns, "");
        assertEquals(List.of("TRADE,1,false,2,2,0,0"), p.load(null, "TRADE", "QTY,ID,BOOK\n5,a,x\n6,b,y\n"));
        String more = "VENUE,QTY,ID,\"A \"\"note\"\", so\",BOOK\nXNYS,5,a,\"n,1\",x\nXLON,7,b,,z\n";
        assertEquals(List.of("TRADE,2,false,2,0,1,0,\"VENUE, A \"\"note\"\", so\""), p.load(null, "TRADE", more));
        assertEquals(List.of("TRADE,2,true,2,0,1,0,\"VENUE, A \"\"note\"\", so\""), p.load(null, "TRADE", more));
        assertEquals(List.of("a,x,5", "b,z,7"), p.rows("SELECT id, book, qty FROM trade WHERE " + HistorySnapshots.OPEN + " ORDER BY id"));
        String lacks = "ID,QTY\na,5\n";
        List<String> landed = p.everything();
        String said = refused("no BOOK", () -> p.load(null, "TRADE", lacks));
        assertTrue(said.contains(".csv' has no column BOOK: say that it may be missing (\"mayBeMissing\": [\"BOOK\"])"), said);
        said = refused("no QTY", () -> p.loadLacking(Set.of("BOOK"), null, "TRADE", "ID,VENUE\na,X\n"));
        assertTrue(said.contains(".csv' has no column QTY, which the model says every row has"), said);
        said = refused("twice", () -> p.load(null, "TRADE", "ID,QTY,BOOK,ID\na,5,x,b\n"));
        assertTrue(said.contains(".csv' names its column ID twice"), said);
        said = refused("a line of too few", () -> p.load(null, "TRADE", "ID,QTY,VENUE,BOOK\na,5,x\n"));
        assertTrue(names(said, "TRADE"), said);
        assertTrue(refused("QTY", () -> p.loadLacking(Set.of("QTY"), null, "TRADE", lacks)).contains(
                "was told that the column QTY may be missing, and the model says that every row has it"));
        assertTrue(refused("NONE", () -> p.loadLacking(Set.of("NONE"), null, "TRADE", lacks)).contains(
                "was told that the column NONE may be missing, and none of its datasets has it"));
        assertEquals(landed, p.everything());
        assertEquals(List.of("TRADE,3,false,1,0,1,0"), p.loadLacking(Set.of("BOOK"), null, "TRADE", lacks));
        assertEquals(List.of("a,null,5", "b,z,7"), p.rows("SELECT id, book, qty FROM trade WHERE " + HistorySnapshots.OPEN + " ORDER BY id"));
    }

    /** A column that a dataset gains is read of the files that had it all along, sent again. */
    @Test
    void aColumnGainedLaterIsReadOfTheSameFiles() throws Exception {
        if (!readsByName()) {
            return;
        }
        String columns = "( ID: Varchar(8)[1], QTY: BigInt[1]%s ) pk=[ ID ]; ]";
        String mode = "Delta<" + HEADED + "> writeMode=BatchMilestoned";
        Db database = database();
        Project before = new Project(database, "t::Trades", mode, "[ TRADE" + columns.formatted(""), "");
        String file = "ID,QTY,VENUE\na,5,XNYS\n";
        String another = "ID,QTY,VENUE\nb,6,XLON\n";
        assertEquals(List.of("TRADE,1,false,1,1,0,0,VENUE"), before.load(null, "TRADE", file));
        assertEquals(List.of("TRADE,2,false,1,1,0,0,VENUE"), before.load("eve", "TRADE", another));
        Project p = new Project(database, "t::Trades", mode, "[ TRADE" + columns.formatted(", VENUE: Varchar(4)"), "");
        assertEquals(List.of("TRADE,3,false,1,0,1,0"), p.load(null, "TRADE", file));
        String said = refused("eve", () -> p.load("eve", "TRADE", another));
        assertTrue(said.contains("the request eve has landed, and the model reads more of its files' columns now: to land them"
                + " again, give them an id of their own (\"request\")"), said);
        assertEquals(List.of("TRADE,4,false,1,0,1,0"), p.load("eve again", "TRADE", another));
        assertEquals(List.of("a,5,XNYS", "b,6,XLON"), p.rows("SELECT id, qty, venue FROM trade WHERE " + HistorySnapshots.OPEN + " ORDER BY id"));
    }

    /** Several files, each with its own columns in its own order. */
    @Test
    void severalFilesAreEachReadByTheirOwnNames() throws Exception {
        if (!readsByName()) {
            return;
        }
        Project p = new Project(database(), "t::Trades", "Delta<" + HEADED + "> writeMode=BatchMilestoned",
                "[ TRADE( ID: Varchar(8)[1], BOOK: Varchar(8), QTY: BigInt[1] ) pk=[ ID ]; ]", "");
        String[] files = {"TRADE", "ID,BOOK,QTY\na,x,1\n", "TRADE", "QTY,ID,VENUE,BOOK\n2,b,XNYS,y\n", "TRADE",
                "ID,BOOK,QTY\nc,z,3\n", "TRADE", "ID,QTY,DESK\nd,4,rates\n"};
        String said = refused("the last has no BOOK", () -> p.load(null, files));
        assertTrue(said.contains("has no column BOOK"), said);
        said = refused("two have no BOOK", () -> p.load(null, "TRADE", "ID,QTY\na,1\n", "TRADE", files[1], "TRADE", "ID,QTY\nc,3\n"));
        assertTrue(said.contains("the files 'TRADE-") && said.contains("' and 'TRADE-") && said.contains("' have no column BOOK:"),
                said);
        assertEquals(List.of("TRADE,1,false,4,4,0,0,\"VENUE, DESK\""), p.loadLacking(Set.of("BOOK"), null, files));
        assertEquals(List.of("a,x,1", "b,y,2", "c,z,3", "d,null,4"), p.rows("SELECT id, book, qty FROM trade ORDER BY id"));
        files[3] = "QTY,ID,VENUE,BOOK\n2,b,XNYS,y\nx,e,XNYS,y\n";
        said = refused("no number", () -> p.loadLacking(Set.of("BOOK"), null, files));
        assertTrue(names(said, "TRADE"), said);
    }

    /** A table holds one ingest's rows, however another spells its name. */
    @Test
    void aTableIsOneIngests() throws Exception {
        Db database = database();
        String columns = "( ID: BigInt ); ]";
        Project first = new Project(database, "t::First", "[ Trades" + columns);
        first.load(null, "Trades", "ID\n1\n");
        first.load(null, "Trades", "ID\n2\n");
        String schema = first.rows("SELECT current_schema()").getFirst();
        List<String> landed = first.everything();
        for (String datasets : List.of("[ Trades", "[ TRADES", "datasetGroup=" + schema + " [ trades",
                "datasetGroup=" + schema.toUpperCase(java.util.Locale.ROOT) + " [ 'TRADES'")) {
            Project other = new Project(database, "t::Other", datasets + columns);
            String name = datasets.replaceAll(".*\\[ |'", "");
            // a file of its own, and one the first ingest has landed, whose request has the same id
            for (String file : List.of("ID\n3\n", "ID\n2\n")) {
                assertTrue(refused(datasets, () -> other.load(null, name, file)).contains(anothers("trades")), datasets);
                assertEquals(landed, first.everything(), datasets);
            }
        }
    }

    /** One that takes a dataset of that name later is refused, whatever its own batches' numbers are. */
    @Test
    void aTableIsOneIngestsWhenAnotherTakesItsName() throws Exception {
        Db database = database();
        String columns = "( ID: BigInt ); ]";
        Project first = new Project(database, "t::First", "[ Trades" + columns);
        first.load(null, "Trades", "ID\n1\n");
        first.load(null, "Trades", "ID\n2\n");
        new Project(database, "t::Other", "[ Orders" + columns).load(null, "Orders", "ID\n3\n");
        Project added = new Project(database, "t::Other", "[ Orders( ID: BigInt ); Trades" + columns);
        List<String> before = first.everything();
        for (int batch = 2; batch <= 4; batch++) {
            assertTrue(refused("added", () -> added.load(null, "Orders", "ID\n", "Trades", "ID\n3\n")).contains(
                    anothers("trades")));
            assertEquals(before, first.everything());
            new Project(database, "t::Other", "[ Orders" + columns).load(null, "Orders", "ID\n" + batch + "\n");
            before = first.everything();
        }
        assertEquals(List.of("Trades,1,false,1,1,0,0"), new Project(database, "t::Other2", "datasetGroup=other [ Trades" + columns)
                .load(null, "Trades", "ID\n3\n"));
        assertEquals(List.of("t::First,2", "t::Other,3"), last(first, "t::First", "t::Other"),
                "each schema keeps its own ingests' numbers");
    }

    /** A table whose batches do not say whose they are is nobody's: another program left it, or lost them. */
    @Test
    void aTableWhoseBatchesSayNothingOfItIsNobodys() throws Exception {
        Project first = new Project(database(), "t::First", "[ Trades( ID: BigInt ); ]");
        first.load(null, "Trades", "ID\n1\n");
        first.change("UPDATE batch_metadata SET additional_metadata = NULL");
        assertTrue(refused("nobody's", () -> first.load(null, "Trades", "ID\n9\n")).contains(
                "the table trades holds another ingest's rows"));
        // rows no batch says anything of: numbered from 1 again, a delivery that landed would land twice
        first.change("DELETE FROM batch_metadata");
        List<String> before = first.rows("SELECT * FROM Trades ORDER BY 1");
        for (String file : List.of("ID\n1\n", "ID\n9\n")) {
            assertTrue(refused("unrecorded", () -> first.load(null, "Trades", file)).contains(
                    "the table trades holds rows that no batch in " + record("t::First") + " brought"));
            assertEquals(before, first.rows("SELECT * FROM Trades ORDER BY 1"));
        }
    }

    /** Where its ingest says nothing of it, a date or a time is written as ISO 8601 has it: every other way is refused,
     *  for one database reads it as a day another does not. A time finer than its column keeps is refused too, never cut
     *  or rounded into the next day. */
    @Test
    void aDateSaysOneDayOnEveryDatabase() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt, DAY: StrictDate, AT: Timestamp ); ]");
        Map<String, String> otherwise = new HashMap<>();
        for (String when : List.of("24/01/02", "24-01-02", "01/02/24", "20261222", "2026/12/22", "2026-1-2", "today", "now",
                "epoch", "infinity", " 2026-12-22", "2026-12-22 ", "2026-12-22 BC", "Dec 22 2026", "20018-01-01")) {
            otherwise.put("1," + when + ",", "a value in its column DAY is not written as yyyy-MM-dd");
            otherwise.put("1,," + when, "a value in its column AT is not written as yyyy-MM-dd HH:mm:ss");
        }
        for (String time : List.of("09:00:00 CST", "09:00:00 UTC", "09:00:00 +01:00", "09:00:00+15", "24:00:00", "23:59:60",
                "9:00", "09", "09:00 AM", "09:00:00 BC", "09:00:00.", "09:00:00." + "1234567891".substring(0, digits() + 1),
                "23:59:59.9999999999")) {
            otherwise.put("1,,2026-12-22 " + time, "a value in its column AT is not written as yyyy-MM-dd HH:mm:ss");
        }
        for (String never : List.of("2026-02-30", "0000-12-31")) {
            otherwise.put("1," + never + ",", "a value in its column DAY is not written as yyyy-MM-dd");
            otherwise.put("1,," + never, "a value in its column AT is not written as yyyy-MM-dd HH:mm:ss");
        }
        refused(p, "ID,DAY,AT", otherwise);
        assertEquals(List.of(), p.everything());
        assertEquals(List.of("T,1,false,7,7,0,0"), p.load(null, "T", "ID,DAY,AT\n"
                + "1,2026-12-22,2026-12-22\n"
                + "2,2026-12-22,2026-12-22 09:00:00.123456000\n"
                + "3,2026-01-02,2026-12-22T09:00:00.5-05:00\n"
                + "4,9999-12-31," + lastTime() + "\n"
                + "5,0001-01-01,2026-12-22 09:00:00Z\n"
                + "6,2026-12-22,2026-12-22 09:00+0530\n"
                + "7,2026-12-22,2026-12-22T09:00:01+01\n"));
        assertEquals(List.of("1,2026-12-22,2026-12-22 00:00:00", "2,2026-12-22,2026-12-22 09:00:00.123456",
                "3,2026-01-02,2026-12-22 14:00:00.5", "4,9999-12-31," + lastTime(),
                "5,0001-01-01,2026-12-22 09:00:00", "6,2026-12-22,2026-12-22 03:30:00", "7,2026-12-22,2026-12-22 08:00:01"),
                p.rows(DATED));
        // a key is the time it says, not the text that says it
        refused(new Project(database(), "t::One", "[ T( AT: Timestamp ) pk=[ AT ]; ]"), "AT",
                Map.of("2026-12-22\n2026-12-22T00:00Z", ""));
    }

    /** How many digits of a second a time keeps here. */
    int digits() {
        return Databases.dialect(type()).timestampColumnDigits();
    }

    /** The first time a {@code Timestamp} column keeps here. */
    String firstTime() {
        return "0001-01-01 00:00:00";
    }

    /** The last time a {@code Timestamp} column keeps here. */
    String lastTime() {
        return "9999-12-31 23:59:59." + "9".repeat(digits());
    }

    /** What a {@code Timestamp} column keeps, as a refusal of any other time says it. */
    String timesKept() {
        return "a time of the years 1 to 9999";
    }

    /** The type of a column that keeps a time of every year from 1 to 9999. */
    String ofEveryYear() {
        return "Timestamp";
    }

    private static final String DATED = "SELECT id, CAST(t.day AS VARCHAR), CAST(t.at AS VARCHAR) FROM t ORDER BY id";

    /** Each column as its ingest says its files write it, for the file or for the column alone, a time by the clock of the
     *  zone it names; a value written any other way is refused. */
    @Test
    void aFileIsReadAsItsIngestSaysItIsWritten() throws Exception {
        Project p = new Project(database(), "t::One", headed("""
                CSV(dateFormat='M/d/yyyy', timestampFormat='dd-MMM-yyyy hh:mm:ss a', timeZone='America/New_York',
                  columnOverrides=[ ColumnOverride(column='BOOKED', dateFormat='yyyyMMdd'), ColumnOverride(column='ID'),
                    ColumnOverride(column='SEEN', timestampFormat='yyyy-MM-dd\\'T\\'H:mm:ss.SSS', timeZone='UTC') ])"""),
                "[ T( ID: BigInt, DAY: StrictDate, BOOKED: StrictDate, AT: Timestamp, SEEN: Timestamp ) pk=[ ID ]; ]");
        String header = "ID,DAY,BOOKED,AT,SEEN";
        Map<String, String> otherwise = new HashMap<>(Map.of(
                "1,07/04/2026,,,", "a value in its column DAY is not written as M/d/yyyy",
                "1,,2026074,,", "a value in its column BOOKED is not written as yyyyMMdd",
                "1,,,04-Jul-2026 1:05:09 PM,", "a value in its column AT is not written as dd-MMM-yyyy hh:mm:ss a",
                "1,,,,2026-07-04 13:05:09.120", "a value in its column SEEN is not written as yyyy-MM-dd'T'H:mm:ss.SSS"));
        List<String> dated = List.of("DAY", "BOOKED", "AT", "SEEN");
        for (String row : List.of("7/4/26,,,", "2026-07-04,,,", " 7/4/2026,,,", "7/4/2026 ,,,", "7/4/20260,,,", "0/4/2026,,,",
                "2/30/2026,,,", "13/1/2026,,,", ",2026-07-04,,", ",202607040,,", ",260704,,", ",20261301,,",
                ",,4-Jul-2026 01:05:09 PM,", ",,04-July-2026 01:05:09 PM,", ",,04-Jul-2026 01:05:09,",
                ",,04-Jul-2026 01:05:09 PM EST,", ",,04-Jul-2026 13:00:00 PM,", ",,31-Jun-2026 01:00:00 AM,",
                ",,,2026-07-04T13:05:09", ",,,2026-07-04T13:05:09.1201", ",,,2026-07-04T13:05:09.120Z",
                ",,,2026-07-04T24:00:00.000")) {
            otherwise.put("1," + row, "a value in its column " + dated.get(row.length() - row.replaceAll("^,+", "").length())
                    + " is not written as ");
        }
        refused(p, header, otherwise);
        assertEquals(List.of(), p.everything());
        p.load(null, "T", header + "\n"
                + "1,7/4/2026,20260704,04-Jul-2026 01:05:09 PM,2026-07-04T3:05:09.120\n"
                + "2,12/22/2026,00010101,22-DEC-2026 12:00:00 am,2026-12-22T0:00:00.001\n"
                // an hour New York's clocks skip, and one they repeat
                + "3,,,08-Mar-2026 02:30:00 AM,\n"
                + "4,,,01-Nov-2026 01:30:00 AM,\n");
        assertEquals(List.of("1,2026-07-04,2026-07-04,2026-07-04 17:05:09,2026-07-04 03:05:09.12",
                "2,2026-12-22,0001-01-01,2026-12-22 05:00:00,2026-12-22 00:00:00.001",
                "3,null,null,2026-03-08 07:30:00,null", "4,null,null,2026-11-01 06:30:00,null"),
                p.rows("SELECT id, CAST(t.day AS VARCHAR), CAST(booked AS VARCHAR), CAST(t.at AS VARCHAR), CAST(seen AS"
                        + " VARCHAR) FROM t ORDER BY id"));
    }

    /** A format may write every digit of a second its database keeps: such a time is read whole, and one written a digit
     *  short is refused. */
    @Test
    void aFormatWritesEveryDigitItsDatabaseKeeps() throws Exception {
        String format = "yyyy-MM-dd HH:mm:ss." + "S".repeat(digits());
        Project p = new Project(database(), "t::One", headed("CSV(timestampFormat='" + format + "')"),
                "[ T( ID: BigInt, AT: Timestamp ) pk=[ ID ]; ]");
        String at = "2026-12-22 09:30:00." + "123456789".substring(0, digits());
        refused(p, "ID,AT", Map.of("1," + at.substring(0, at.length() - 1), "a value in its column AT is not written as "
                + format));
        p.load(null, "T", "ID,AT\n1," + at + "\n");
        assertEquals(List.of("1," + at), p.rows("SELECT id, CAST(t.at AS VARCHAR) FROM t"));
    }

    /** A file laid out as its ingest says: what parts its values, what encloses one, and the lines at its top that are no
     *  rows. What a format leaves out is legend-studio's own default: a comma, no header, and no quote. */
    @Test
    void aFileIsLaidOutAsItsIngestSays() throws Exception {
        Db database = database();
        // as legend-studio's own samples have one: a bar between values, no header, no quote
        Project bars = new Project(database, "t::Bars", "CSV(fieldDelimiter='|', headerRowsToSkipCount=0,"
                + " recordDelimiter='\\n', replaceInvalidCharacters=false)", "[ BARS( ID: BigInt, NAME: String ); ]");
        assertEquals(List.of("BARS,1,false,4,4,0,0"), bars.load(null, "BARS", "1|a,b\n2|5\" pipe\n3|\"quoted\"\n4|\n"));
        assertEquals(List.of("1,a,b", "2,5\" pipe", "3,\"quoted\"", "4,null"), bars.rows("SELECT id, name FROM bars ORDER BY"
                + " id"));
        assertEquals(List.of("BARS,2,false,0,0,0,0"), bars.loadMaybeEmpty(null, "BARS", ""), "a file of no rows has no line");

        // a format that says nothing: a comma, no header and no quote
        Project commas = new Project(database, "t::Commas", "CSV", "[ COMMAS( ID: BigInt, NAME: String ); ]");
        commas.load(null, "COMMAS", "1,\"a\"\n");
        assertEquals(List.of("1,\"a\""), commas.rows("SELECT id, name FROM commas"));

        // a character no text holds parts the values, as another loader's files have it
        Project marks = new Project(database, "t::Marks", "CSV(fieldDelimiter='\u0001')", "[ MARKS( ID: BigInt, NAME: String ); ]");
        marks.load(null, "MARKS", "1\u0001a,b\n2\u0001\"c\"\n");
        assertEquals(List.of("1,a,b", "2,\"c\""), marks.rows("SELECT id, name FROM marks ORDER BY id"));
        if (!leavesOutLines()) {
            return;
        }
        int skipped = Math.min(2, mostHeaderLines());
        Project tabs = new Project(database, "t::Tabs", "CSV(fieldDelimiter='\\t', quoteCharacter='\\'', headerRowsToSkipCount="
                + skipped + ")", "[ TABS( ID: BigInt, NAME: String ); ]");
        assertEquals(List.of("TABS,1,false,3,3,0,0"), tabs.load(null, "TABS", "any text, of any width\n".repeat(skipped)
                + "1\t'it''s'\n2\t'a\tb'\n3\t\"c\"\n"));
        assertEquals(List.of("1,it's", "2,a\tb", "3,\"c\""), tabs.rows("SELECT id, name FROM tabs ORDER BY id"));

    }

    /** The most lines at a file's top that this database's own reader leaves out. */
    private int mostHeaderLines() {
        return java.util.Objects.requireNonNull(Databases.dialect(type()).batchLanding()).mostHeaderLines();
    }

    /** Whether this database's own reader reads an escape character. */
    private boolean readsAnEscape() {
        return java.util.Objects.requireNonNull(Databases.dialect(type()).batchLanding()).readsAnEscape();
    }

    /** A header that is read is the columns' names in their order; one that is only left out is not read at all. More
     *  lines than a database's reader leaves out are refused by name. */
    @Test
    void aHeaderIsReadOrLeftOut() throws Exception {
        Db database = database();
        String seen = "[ SEEN( ID: BigInt, NAME: String ); ]";
        for (String header : List.of("parseHeader=true", "parseHeader=true, headerRowsToSkipCount=1")) {
            Project read = new Project(database, "t::Seen", "CSV(fieldDelimiter=';', " + header + ")", seen);
            assertTrue(names(refused(header, () -> read.load(null, "SEEN", "NAME;ID\n1;a\n")), "SEEN"), header);
            assertTrue(names(refused(header, () -> read.load(null, "SEEN", "1;a\n")), "SEEN"), header);
            read.load(header, "SEEN", "ID;NAME\n1;a\n");
        }
        if (!leavesOutLines()) {
            return;
        }
        Project left = new Project(database, "t::Left", "CSV(headerRowsToSkipCount=1)", "[ LEFT_OUT( ID: BigInt, NAME: String ); ]");
        left.load(null, "LEFT_OUT", "NAME,ID,and whatever else\n2,b\n");
        assertEquals(List.of("1,a", "1,a"), left.rows("SELECT id, name FROM seen"));
        assertEquals(List.of("2,b"), left.rows("SELECT id, name FROM left_out"));
        // a line left out ends where every database ends it: one with a line's end inside quotes, or a quote that neither
        // opens nor closes a value, ends at another byte to each, which would take the rows after it for its own text
        Project titled = new Project(database, "t::Titled", "CSV(quoteCharacter='\"'" + (readsAnEscape()
                ? ", escapeCharacter='\\\\'" : "") + ", headerRowsToSkipCount=1)", "[ TITLED( ID: BigInt, NAME: String ); ]");
        Map<String, String> open = Map.of("\"Report\n", "line 1 is left out, and has a line's end inside quotes",
                "\"Rep\rort\",z\n", "line 1 is left out, and has a line's end inside quotes",
                "Rep\rort\n", "line 1 is left out, and has a carriage return that no line feed follows",
                "Rep\"ort\n", "line 1 is left out, and has a quote that does not open a value",
                "\"a\"b\"c\"\n", "line 1 is left out, and has a quote that does not open a value");
        for (Map.Entry<String, String> top : open.entrySet()) {
            String said = refused(top.getKey(), () -> titled.load(null, "TITLED", top.getKey() + "1,a\n2,b\n"));
            assertTrue(said.contains("the file 'TITLED-") && said.contains(top.getValue()), said);
        }
        // one database takes a byte-order mark for text of such a line's first value, and that value's quotes with it
        String marked = refused("a mark", () -> titled.load(null, "TITLED", "\uFEFF\"NAME,\",\"N\"\n1,a\n"));
        assertTrue(marked.contains("line 1 is left out, and its first value, after the file's byte-order mark, holds between"
                + " its quotes the character that parts values"), marked);
        // what else the line holds is its own, a byte-order mark before its text too: it is not read
        titled.load(null, "TITLED", "\"C:\\temp\",\"made " + (readsAnEscape() ? "\\\"by\\\"" : "\"\"by\"\"")
                + "\",and whatever else\n1,a\n2,b\n");
        titled.load(null, "TITLED", "\uFEFFNAME,N\n3,c\n");
        titled.load(null, "TITLED", "\uFEFF\"NAME\",\"N, in full\"\n4,d\n");
        assertEquals(List.of("1,a", "2,b", "3,c", "4,d"), titled.rows("SELECT id, name FROM titled ORDER BY id"));
        // a header that is read is its database's to read, in quotes or not
        Project quoted = new Project(database, "t::Quoted", "CSV(quoteCharacter='\"', parseHeader=true)",
                "[ QUOTED( ID: BigInt, NAME: String ); ]");
        quoted.load(null, "QUOTED", "\"ID\",NAME\n1,a\n");
        assertEquals(List.of("1,a"), quoted.rows("SELECT id, name FROM quoted"));
        if (mostHeaderLines() < 2) {
            Project more = new Project(database, "t::More", "CSV(headerRowsToSkipCount=2)", "[ MORE( ID: BigInt ); ]");
            String said = refused("two lines", () -> more.load(null, "MORE", "a\nb\n1\n"));
            assertTrue(said.contains("its headerRowsToSkipCount=2: a " + type() + " database's own reader leaves out 1 at most"),
                    said);
        }
    }

    /** With an escape character a quote inside a value is written after it, and it before itself. Before any other
     *  character one database keeps it and another drops it, and a quote written twice is read three ways: both refused. */
    @Test
    void anEscapeCharacterComesBeforeAQuoteOrItself() throws Exception {
        Project p = new Project(database(), "t::One", "CSV(quoteCharacter='\"', escapeCharacter='\\\\', parseHeader=true)",
                "[ T( ID: BigInt, NAME: String ); ]");
        String header = "ID,NAME\n";
        if (!readsAnEscape()) {
            String said = refused("an escape character", () -> p.load(null, "T", header + "1,a\n"));
            assertTrue(said.contains("its escapeCharacter \"\\\\\": a " + type() + " database's own reader reads none"),
                    said);
            // a quote inside a value is written twice there, and nothing else is written before it
            Project twice = new Project(database(), "t::Twice", "CSV(quoteCharacter='\"', parseHeader=true)",
                    "[ U( ID: BigInt, NAME: String ); ]");
            twice.load(null, "U", header + "1,\"a\"\"b\"\n2,c\\d\n");
            assertEquals(List.of("1,a\"b", "2,c\\d"), twice.rows("SELECT id, name FROM u ORDER BY id"));
            return;
        }
        Map<String, String> otherwise = Map.of("1,\"a\\xb\"\n", "line 2 has its escape character before a character that is"
                + " neither a quote nor itself", "1,ok\n2,\"a\"\"b\"\n", "line 3 has a quote written twice inside a value");
        for (Map.Entry<String, String> file : otherwise.entrySet()) {
            String said = refused(file.getKey(), () -> p.load(null, "T", header + file.getKey()));
            assertTrue(says(said, file.getValue()), said);
        }
        assertEquals(List.of(), p.everything());
        p.load(null, "T", header + "1,\"a\\\"b\"\n2,\"c\\\\d\"\n3,e\\f\n4,\"g,\nh\"\n");
        assertEquals(List.of("1,a\"b", "2,c\\d", "3,e\\f", "4,g,\nh"), p.rows("SELECT id, name FROM t ORDER BY id"));

        // in a value that is not in quotes it is a character, before whatever it stands: twice, before the character that
        // parts the values, and at the line's end
        Project bare = new Project(database(), "t::Bare", "CSV(quoteCharacter='\"', escapeCharacter='\\\\')",
                "[ BARE( A: String, B: String ); ]");
        bare.load(null, "BARE", "a\\\\b,1\nc\\,d\ne,f\\\n");
        assertEquals(List.of("a\\\\b,1", "c\\,d", "e,f\\"), bare.rows("SELECT a, b FROM bare ORDER BY a"));
    }

    /** A byte-order mark at a file's start is read past by one database's reader, and is text of the first value to
     *  another's. Where the first line is a row the file lands without the mark or is refused by name, never with it. */
    @Test
    void aByteOrderMarkIsNoTextOfAFilesFirstValue() throws Exception {
        Project p = new Project(database(), "t::One", "CSV(quoteCharacter='\"')", "[ T( ID: String, N: BigInt ); ]");
        String file = "\uFEFF\"a\",1\nb,2\n";
        if (readsPastAByteOrderMark()) {
            p.load(null, "T", file);
            assertEquals(List.of("a,1,1", "b,2,1"), p.rows("SELECT id, n, length(id) FROM t ORDER BY id"));
        } else {
            String said = refused("a mark", () -> p.load(null, "T", file));
            assertTrue(says(said, "line 1 starts with a byte-order mark"), said);
            assertEquals(List.of(), p.everything());
        }
    }

    /** A carriage return inside a value in quotes is text of the value. One database's reader would land a line feed in
     *  its place, and take one that no line feed follows for a line's end: there the file is refused by name, and never
     *  lands as another text. */
    @Test
    void aCarriageReturnInAValueLandsAsWrittenOrIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "CSV(quoteCharacter='\"')", "[ T( ID: BigInt, NAME: String ); ]");
        String file = "1,\"c\r\nd\"\r\n2,b\r\n";
        if (keepsACarriageReturnInAValue()) {
            p.load(null, "T", file);
            assertEquals(List.of("1,4", "2,1"), p.rows("SELECT id, length(name) FROM t ORDER BY id"));
        } else {
            String inside = refused("inside quotes", () -> p.load(null, "T", file));
            assertTrue(says(inside, "line 1 has a carriage return inside a value in quotes"), inside);
            String alone = refused("alone", () -> p.load(null, "T", "1,a\r2,b\n"));
            assertTrue(says(alone, "line 1 has a carriage return that no line feed follows"), alone);
            assertEquals(List.of(), p.everything());
            p.load(null, "T", "1,\"c\nd\"\r\n2,b\r\n");
            assertEquals(List.of("1,3", "2,1"), p.rows("SELECT id, length(name) FROM t ORDER BY id"));
        }
    }

    /** A zone alone: the standard form is that zone's own clock, so a time that says another is refused. */
    @Test
    void aTimeIsItsZones() throws Exception {
        Project p = new Project(database(), "t::One", headed("CSV(timeZone='Asia/Tokyo')"),
                "[ T( ID: BigInt, DAY: StrictDate, AT: Timestamp ); ]");
        String words = "a value in its column AT is not written as yyyy-MM-dd HH:mm:ss";
        refused(p, "ID,DAY,AT", Map.of("1,,2026-12-22 09:00:00Z", words, "1,,2026-12-22T09:00:00+09:00", words,
                // the year before the first, once it is told in UTC
                "1,,0001-01-01 00:00:00", words));
        p.load(null, "T", "ID,DAY,AT\n1,2026-12-22,2026-12-22\n2,,2026-12-22T09:00:00.123456\n");
        assertEquals(List.of("1,2026-12-22,2026-12-21 15:00:00", "2,null,2026-12-22 00:00:00.123456"), p.rows(DATED));
    }

    /** A name the database's list has not is refused before a file is read, and never taken for a zone of its letters and
     *  the number after them. */
    @Test
    void aZoneIsOneTheDatabaseHas() throws Exception {
        Db database = database();
        for (String zone : List.of("Europe/London+1", "America/New_York5", "Etc/GMT+15", "Nowhere/Land")) {
            for (String format : List.of("timeZone='" + zone + "'", "timeZone='UTC', columnOverrides=[ ColumnOverride("
                    + "column='AT', timeZone='" + zone + "') ]")) {
                Project p = new Project(database, "t::One", headed("CSV(" + format + ")"), "[ T( AT: Timestamp ); ]");
                String said = refused(zone, () -> p.load(null, "T", "AT\n"));
                assertTrue(said.contains("the database has no time zone named " + zone), said);
                assertEquals(List.of(), p.everything());
            }
        }
        Project p = new Project(database, "t::One", headed("CSV(timeZone='Etc/GMT+5')"), "[ T( AT: Timestamp ); ]");
        p.load(null, "T", "AT\n2026-07-04 12:00\n");
        assertEquals(List.of("2026-07-04 17:00:00"), p.rows("SELECT CAST(t.at AS VARCHAR) FROM t"));
    }

    /** One database keeps a text whole that is longer than its column, another cuts the spaces past its end. */
    @Test
    void aTextLongerThanItsColumnIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: Varchar(3) ) pk=[ ID ]; ]");
        if (!holdsATextToItsLength()) {
            p.load(null, "T", "ID\nabcd\nabc   \n");
            assertEquals(List.of("abc   ,6", "abcd,4"), p.rows("SELECT id, length(id) FROM t").stream().sorted().toList());
            return;
        }
        refused(p, "ID", List.of("abcd", "abc ", "abc   ", "éèêë").stream().collect(Collectors.toMap(text -> text, text ->
                "a text in its column ID has more than 3 characters")));
        p.load(null, "T", "ID\nabc\néèê\nab \n");
        assertEquals(List.of("ab ,3", "abc,3", "éèê,3"), p.rows("SELECT id, length(id) FROM t").stream().sorted().toList());
    }

    /** Each of {@code rows} refused with its words, alone in a file: some at once, for a file refused waits for no other. */
    private void refused(Project p, String header, Map<String, String> rows) throws Exception {
        Map<String, Future<List<String>>> loads = new LinkedHashMap<>();
        try (ExecutorService several = Executors.newFixedThreadPool(8)) {
            for (String row : rows.keySet()) {
                Planned load = p.planned(null, "T", header + "\n" + row + "\n");
                loads.put(row, several.submit(() -> load.run(new RunControl())));
            }
        }
        loads.forEach((row, load) -> {
            String words = String.valueOf(rows.get(row));
            String said = said(String.valueOf(assertThrows(ExecutionException.class, load::get, row).getCause().getMessage()));
            assertTrue(says(said, words), words + " of " + row + " in: " + said);
        });
    }

    // ---- Parquet files

    private static final String EVERY = "[ EVERY( ID: Varchar(20)[1], 'Free Text': String, N: BigInt, I: Int,"
            + " S: SmallInt, T: TinyInt, F: Float4, D: Double, P: Decimal(10,2), Q: Numeric(12,3), AT: Timestamp, SEEN: Timestamp,"
            + " DAY: StrictDate, OK: Boolean, DOC: Variant ) pk=[ ID ]; ]";

    /** A Parquet file of these cases' own, which {@code make.py} beside it writes. */
    static Path parquet(String name) {
        return Runfile.property("lite.parquet.cases").resolveSibling(name + ".parquet");
    }

    private boolean readsParquet() {
        return java.util.Objects.requireNonNull(Databases.dialect(type()).batchLanding()).noParquet() == null;
    }

    /** A value that its column does not hold is refused by the line its row begins on, as an editor numbers it, whatever lines
     *  the cells before it take; and, of several files, by the file it is in. */
    @Test
    void aRowThatIsWrongIsToldByItsPlaceInItsFile() throws Exception {
        if (!tellsARow()) {
            return;
        }
        String columns = "ID: Varchar(3)[1], N: BigInt, DAY: StrictDate, PX: Decimal(8,2), D: Double, OK: Boolean";
        Map<String, String> wrong = new java.util.LinkedHashMap<>();
        wrong.put(",1,2026-12-22,,,", "it has no value in its column ID, which must have one");
        if (holdsATextToItsLength()) {
            wrong.put("abcd,1,,,,", "the text in its column ID has more than 3 characters");
        }
        if (tellsANumbersRow()) {
            wrong.put("c,1.5,,,,", "its column N is not a whole number the column holds");
            wrong.put("c,x,,,,", "its column N is not a whole number the column holds");
            wrong.put("c,1,,1.5.2,,", "its column PX is not written as a number the column holds");
            wrong.put("c,1,,12345678,,", "its column PX is not written as a number the column holds");
            wrong.put("c,1,,,x,", "its column D is not written as a number the column holds");
            wrong.put("c,1,,,,maybe", "its column OK is not written as true or false");
        }
        wrong.put("c,1,22/12/2026,,,", "its column DAY is not written as yyyy-MM-dd");
        wrong.put("c,1,2026-02-30,,,", "its column DAY is not written as yyyy-MM-dd");
        wrong.put("c,1", "it has more values than the header, or fewer");
        wrong.put("c,1,,,,,7", "it has more values than the header, or fewer");
        // rows read straight into their table, and rows that wait to be compared; and lines that end as Windows ends them, but
        // for the one inside a value
        for (Map.Entry<String, String> how : Map.of("AppendOnly", "CSV", "BatchMilestoned", HEADED).entrySet()) {
            boolean named = !how.getValue().equals("CSV");
            Project p = new Project(database(), "t::One", "Delta<" + how.getValue() + "> writeMode=" + how.getKey(), "[ T( "
                    + columns + " ) pk=[ ID ]; ]", "");
            String top = named ? "ID,N,DAY,PX,D,OK\n" : "";
            String good = (named ? "\"a|1\"" : "a1") + ",1,2026-12-22,1.25,1e3,true\nb,,,,,\n";
            for (String end : List.of("\n", "\r\n")) {
                java.util.function.UnaryOperator<String> file = row -> (top + good + row + "\nd,1,,,,\n").replace("\n", end)
                        .replace("|", "\n");
                for (Map.Entry<String, String> row : wrong.entrySet()) {
                    String said = refused(row.getKey(), () -> p.load(null, "T", file.apply(row.getKey())));
                    int line = named ? 5 : 3;
                    assertTrue(said.contains("the file 'T-" + files + ".csv', line " + line + ": " + row.getValue()) || !named
                            && row.getValue().startsWith("it has more values") && saysAWidth(said, line), said);
                }
            }
            String said = refused("in the second file", () -> p.load(null, "T", (top + good).replace("|", "\n"), "T", top + "e,1,,,,\nc,1,22/12/2026,,,\n"));
            assertTrue(said.contains("the file 'T-" + files + ".csv', line " + (named ? 3 : 2) + ": its column DAY is not written as yyyy-MM-dd"), said);
            assertEquals(List.of(), p.everything());
        }
        if (readsParquet()) {
            // which has no lines, and no header
            Project parquet = new Project(database(), "t::Every", "Parquet", EVERY);
            String said = refused("too large", () -> parquet.loadFile("EVERY", parquet("too-large")));
            assertTrue(said.contains("the file 'too-large.parquet', row 1: its column I is not a whole number"), said);
        }
        Project json = new Project(database(), "t::One", "Delta<JSON> writeMode=BatchMilestoned",
                "[ T( ID: Varchar(3)[1], N: BigInt, DAY: StrictDate ) pk=[ ID ]; ]", "");
        wrong.clear();
        wrong.put("{\"N\": 1}", "it has no value in its column ID, which must have one");
        wrong.put("{\"ID\": \"c\", \"N\": 1.5}", "its column N is not a whole number the column holds");
        wrong.put("{\"ID\": \"c\", \"DAY\": \"2026-02-30\"}", "its column DAY is not written as yyyy-MM-dd");
        wrong.put("[1]", "it is not one JSON object, or has a name twice");
        for (Map.Entry<String, String> row : wrong.entrySet()) {
            String said = refused(row.getKey(), () -> json.load(null, "T", "{\"ID\": \"a\", \"N\": 1, \"DAY\": null}\n"
                    + "{\"ID\": \"b\"}\n" + row.getKey() + "\n"));
            assertTrue(said.contains("', line 3: " + row.getValue()), said);
        }
    }

    /** A Parquet file that was cut short, or is another kind of file, is called that, and lands nothing. */
    @Test
    void aParquetFileThatIsCutShortIsCalledThat() throws Exception {
        if (!readsParquet()) {
            return;
        }
        Project p = new Project(database(), "t::Every", "Parquet", EVERY);
        byte[] whole = Files.readAllBytes(parquet("every"));
        for (int length : new int[] {3, whole.length / 2, whole.length - 1}) {
            Path cut = Files.write(dir.resolve("cut " + length + ".parquet"), java.util.Arrays.copyOf(whole, length));
            String said = refused("cut short", () -> p.loadFile("EVERY", cut));
            assertTrue(said.contains("the file 'cut " + length + ".parquet' is not a whole Parquet file"), said);
        }
        Path text = Files.writeString(dir.resolve("text.parquet"), "ID,N\na,1\n");
        String said = refused("a text", () -> p.loadFile("EVERY", text));
        assertTrue(said.contains("the file 'text.parquet' is not a whole Parquet file"), said);
        assertEquals(List.of(), p.everything());
    }

    /** A Parquet file has its dataset's columns by their names, in any order, and each value lands as its column's: a
     *  time that says its zone in UTC, one that says none as UTC's, a whole number in a decimal's column, a text in a
     *  document's. A decimal's digits past its column's are rounded, as a CSV file's are. A column the dataset has not is
     *  not read. A database whose own reader reads no such file refuses the ingest by name. */
    @Test
    void aParquetFileLandsByItsColumnsNames() throws Exception {
        if (!readsParquet()) {
            String said = refused("a Parquet file", () -> new Project(database(), "t::Every", "Parquet", EVERY).loadFile("EVERY",
                    parquet("every")));
            assertTrue(said.contains("is delivered as Parquet files, which "), said);
            return;
        }
        Db database = database();
        // each of a database's readers of such a file, and the one it reads with where the ingest names none
        String[] formats = {"Parquet", "Parquet(useVectorizedScanner=true)", "Parquet(useVectorizedScanner=false)"};
        for (int i = 0; i < formats.length; i++) {
            String ingest = "t::Every" + i;
            Project p = new Project(database, ingest, formats[i], EVERY.replace("EVERY", "EVERY" + i));
            // the second says that its documents' text is JSON
            for (String file : List.of("every", "json-typed")) {
                p.loadFile("EVERY" + i, parquet(file));
            }
            String rows = "|#I{" + ingest + ".EVERY" + i + "}#%s->extend(~px:x|$x.DOC->get('px')->to(@Float))->select(~[ID,"
                    + " 'Free Text', N, I, S, T, F, D, P, Q, AT, SEEN, DAY, OK, px])->sort(~ID->ascending())";
            List<String> read = p.query(rows.formatted(at(ingest.replace("::", "__"), 1)));
            assertEquals(List.of("ID,Free Text,N,I,S,T,F,D,P,Q,AT,SEEN,DAY,OK,px",
                    "a,\"says \"\"hi\"\", twice\",9223372036854775807,-2147483648,32767,1,1.5,0.1,12.30,1125.000,"
                            + "2026-12-22T09:00:00.123456000Z,2026-12-22T09:00:00.120000000Z,2026-12-22,true,1.5",
                    "b,é ünï,-9223372036854775808,0,0,0,-0.25,1000.0,-0.01,0.000,2026-12-22T14:00:00.000000000Z,,2026-02-28,"
                            + "false,",
                    "c,,,,,,,,,,,,,,"), read, formats[i]);
            assertEquals(Stream.concat(read.stream().limit(1), read.stream().skip(1).flatMap(r -> Stream.of(r, r))).toList(),
                    p.query(rows.formatted("")), formats[i] + ", both files");
        }
        Project p = new Project(database, "t::Every", "Parquet", EVERY);
        assertEquals(List.of("EVERY,1,false,3,3,0,0"), p.loadFile("EVERY", parquet("finer-decimal")));
        assertEquals(List.of("-0.02", "12.35"), p.rows("SELECT p FROM every WHERE p IS NOT NULL ORDER BY p"));
        // a column of no values that its file gives no type, where the dataset has a decimal
        assertEquals(List.of("EVERY,2,false,3,3,0,0"), p.loadFile("EVERY", parquet("no-type")));
        assertEquals(List.of("3,0"), p.rows("SELECT count(*), count(q) FROM every WHERE lake_in_id = 2"));
        // columns the dataset has not, of a whole number and of a structure, and one named as a column of its is in
        // another case, after that column: none is read
        String landed = "SELECT count(*), count(n), min(id), max(id), max(i) FROM every WHERE lake_in_id = %d";
        assertEquals(List.of("EVERY,3,false,3,3,0,0,EXTRA"), p.loadFile("EVERY", parquet("more")));
        assertEquals(List.of("3,2,a,c,0"), p.rows(landed.formatted(3)));
        assertEquals(List.of("EVERY,4,false,3,3,0,0,EXTRA"), p.loadFile("EVERY", parquet("more-nested")));
        assertEquals(List.of("3,2,a,c,0"), p.rows(landed.formatted(4)));
        assertEquals(List.of("EVERY,5,false,3,3,0,0,id"), p.loadFile("EVERY", parquet("other-case-after")));
        assertEquals(List.of("3,2,a,c,0"), p.rows(landed.formatted(5)));
        // a column's name with a comma and a space in it, beside a column more whose name begins as another's does
        Project named = new Project(database, "t::Named", "Parquet", "[ NAMED( ID: BigInt[1], 'Last, First': BigInt ); ]");
        assertEquals(List.of("NAMED,1,false,2,2,0,0,\"ID, x\""), named.loadFile("NAMED", parquet("comma")));
        assertEquals(List.of("1,10", "2,20"), named.query("|#I{t::Named.NAMED}#->select(~[ID, 'Last, First'])"
                + "->sort(~ID->ascending())").stream().skip(1).toList());

        // a time in each unit a file keeps one in, with its zone and without, at the ends of what the unit holds or of
        // the years a column keeps; and a whole number written as a decimal of no digits past the point
        Project times = new Project(database, "t::Times", "Parquet", "[ TIMES( ID: BigInt[1], N: BigInt, MS: %1$s,"
                .formatted(ofEveryYear()) + " US: %1$s, NS: Timestamp, USZ: %1$s, NSZ: Timestamp ); ]".formatted(ofEveryYear()));
        assertEquals(List.of("TIMES,1,false,3,3,0,0"), times.loadFile("TIMES", parquet("times")));
        assertEquals(List.of("1,100000000000000000,9999-12-31 23:59:59.999,9999-12-31 23:59:59.999999,"
                + "2262-04-11 23:47:16.854775,9999-12-31 23:59:59.999999,2262-04-11 23:47:16.854775",
                "2,-1,0001-01-01 00:00:00,0001-01-01 00:00:00.000001,1677-09-21 00:12:43.145225,0001-01-01 00:00:00,"
                        + "1677-09-21 00:12:43.145225"), times.rows("SELECT id, n, CAST(ms AS VARCHAR), CAST(us AS VARCHAR),"
                                + " CAST(ns AS VARCHAR), CAST(usz AS VARCHAR), CAST(nsz AS VARCHAR) FROM times WHERE id < 3"
                                + " ORDER BY id"));
        assertEquals(List.of("3"), times.rows("SELECT id FROM times WHERE n IS NULL AND ms IS NULL AND us IS NULL AND ns IS NULL"
                + " AND usz IS NULL AND nsz IS NULL"));
    }

    /** A Parquet file that has not each of its dataset's columns by its name and kind, or that holds a value its column
     *  does not, is refused by its name and the column's, and leaves nothing: a column under a misspelt name is one the
     *  file has not. A time finer than the database keeps is refused, never cut. */
    @Test
    void aParquetFileThatIsNotAsItsDatasetIsRefused() throws Exception {
        if (!readsParquet()) {
            return;
        }
        Project p = new Project(database(), "t::Every", "Parquet", EVERY);
        Map<String, String> files = new LinkedHashMap<>();
        files.put("missing", " has no column DAY: say that it may be missing (\"mayBeMissing\": [\"DAY\"])");
        files.put("misspelt", " has no column DAY: say that it may be missing (\"mayBeMissing\": [\"DAY\"])");
        files.put("another-kind", " has no column N that holds a whole number, which the model declares");
        files.put("raw-bytes", " has no column ID that holds a text, which the model declares");
        files.put("no-type-text", " has no column DOC that holds a text, which the model declares");
        files.put("too-large", ": a value in its column I is not a whole number the column holds");
        if (holdsATextToItsLength()) {
            files.put("too-long", ": a text in its column ID has more than 20 characters");
        }
        files.put("no-document", ": a value in its column DOC is not written as a JSON document");
        files.put("year-10000", ": a value in its column DAY is not written as a date of the years 1 to 9999");
        files.put("time-10000", ": a value in its column SEEN is not written as " + timesKept());
        if (digits() < 9) {
            files.put("nanoseconds", ": a value in its column SEEN is not written as a time of at most six digits of a second");
            files.put("nanoseconds-utc", ": a value in its column AT is not written as a time of at most six digits of a second");
        }
        Map<String, Future<List<String>>> loads = new LinkedHashMap<>();
        try (ExecutorService several = Executors.newFixedThreadPool(8)) {
            for (String file : files.keySet()) {
                Planned load = p.plannedFile("EVERY", parquet(file));
                loads.put(file, several.submit(() -> load.run(new RunControl())));
            }
        }
        loads.forEach((file, load) -> {
            String words = "the file '" + file + ".parquet'" + files.get(file);
            String said = String.valueOf(assertThrows(ExecutionException.class, load::get, file).getCause().getMessage());
            assertTrue(withoutItsRow(said).contains(words), words + " in: " + said);
        });
        assertEquals(List.of(), p.everything());
        if (digits() == 9) {
            // the first has such a time that says no zone, the second one that says UTC
            p.loadFile("EVERY", parquet("nanoseconds"));
            p.loadFile("EVERY", parquet("nanoseconds-utc"));
            assertEquals(List.of("2026-12-22T09:00:00.120000000Z,2026-12-22T09:00:00.123456789Z",
                    "2026-12-22T09:00:00.123456789Z,2026-12-22T09:00:00.123456000Z"), p.query("|#I{t::Every.EVERY}#"
                            + "->filter(x|$x.ID == 'a')->select(~[SEEN, AT])").stream().skip(1).sorted().toList());
        }
    }

    /** A snapshot of Parquet files closes what it no longer holds as it was, read by the reader its ingest names; a delta
     *  of them ends the rows it marks deleted, by a field its files have beside the dataset's columns. */
    @Test
    void parquetFilesAreMilestonedAsAnyOther() throws Exception {
        if (!readsParquet()) {
            return;
        }
        Db database = database();
        String kept = "SELECT id, n, lake_in_id, lake_out_id FROM %s ORDER BY id, lake_in_id";
        Project snapshots = new Project(database, "t::Snap", "Snapshot<Parquet(useVectorizedScanner=true)>"
                + " writeMode=BatchMilestoned", "[ WHOLE( ID: BigInt[1], N: BigInt ) pk=[ ID ]; ]", "");
        assertEquals(List.of("WHOLE,1,false,2,2,0,0"), snapshots.loadFile("WHOLE", parquet("monday")));
        assertEquals(List.of("WHOLE,2,false,3,1,1,0"), snapshots.loadFile("WHOLE", parquet("tuesday")));
        assertEquals(List.of("1,10,1,999999999", "2,10,1,1", "2,20,2,999999999", "3,30,2,999999999"),
                snapshots.rows(kept.formatted("whole")));
        assertEquals(List.of("WHOLE,2,true,3,1,1,0"), snapshots.loadFile("WHOLE", parquet("tuesday")), "the same file again");

        Project deltas = new Project(database, "t::Delta", "Delta<Parquet> deleteIndicator=DeleteIndicator(deleteField='GONE',"
                + " deleteValues=['Y']) writeMode=BatchMilestoned", "[ CHANGED( ID: BigInt[1], N: BigInt ) pk=[ ID ]; ]", "");
        assertEquals(List.of("CHANGED,1,false,2,2,0,0"), deltas.loadFile("CHANGED", parquet("delta-first")));
        assertEquals(List.of("CHANGED,2,false,3,1,1,1"), deltas.loadFile("CHANGED", parquet("delta-next")));
        List<String> ended = List.of("1,10,1,1", "2,10,1,1", "2,20,2,999999999", "3,30,2,999999999");
        assertEquals(ended, deltas.rows(kept.formatted("changed")));
        // the field that marks a row deleted under another name is a column the file has not
        String said = refused("a mark under another name", () -> deltas.loadFile("CHANGED", parquet("delta-misspelt")));
        assertTrue(said.contains("the file 'delta-misspelt.parquet' has no column GONE: say that it may be missing"), said);
        assertEquals(ended, deltas.rows(kept.formatted("changed")));
    }

    /** A Parquet {@code file} with a column of its dataset's name twice, read into the {@code i}th dataset by the reader
     *  {@code format} names: what landed, which each test class asserts of its own database. */
    final List<String> aColumnsNameTwice(Db database, int i, String format, String file) throws Exception {
        Project p = new Project(database, "t::Every" + i, format, EVERY.replace("EVERY", "EVERY" + i));
        p.loadFile("EVERY" + i, parquet(file));
        return p.rows("SELECT count(*), count(n), max(n) FROM every" + i);
    }

    /** A Parquet file with the columns ID, N and n, read into a dataset of the columns ID, N and n_1: what landed. */
    final List<String> aColumnNamedAsAReaderNamesAnother() throws Exception {
        Project p = new Project(database(), "t::Renamed", "Parquet", "[ T( ID: BigInt[1], N: BigInt, n_1: BigInt ); ]");
        p.loadFile("T", parquet("renamed"));
        return p.rows("SELECT id, n, n_1 FROM t ORDER BY id");
    }

    /** A Parquet file with a column more, named as a column of its dataset is in another case and before it: the row
     *  each test class asserts of its own database, whose reader takes columns' names its own way. */
    final List<String> aColumnsNameInAnotherCaseBeforeIt() throws Exception {
        Project p = new Project(database(), "t::Every", "Parquet", EVERY);
        p.loadFile("EVERY", parquet("other-case-before"));
        return p.rows("SELECT count(*), count(n), min(id), max(id) FROM every");
    }

    // ---- JSON files

    boolean readsByName() {
        return java.util.Objects.requireNonNull(Databases.dialect(type()).batchLanding()).readsByName();
    }

    boolean readsJson() {
        return java.util.Objects.requireNonNull(Databases.dialect(type()).batchLanding()).readsJson();
    }

    /** A JSON file is one object a line, whose members are its dataset's columns by their names, in any order: a member
     *  it has not, or has as null, is no value, and one of no column's name is not read; a number is its value however it
     *  is written, in quotes too; a date and a time are texts as ISO 8601 has them, a time that says no offset UTC's; a
     *  document is a value of any kind. A line of nothing is no row. A database where lite lands no JSON file yet refuses
     *  the ingest by name. */
    @Test
    void aJsonFileLandsByItsMembersNames() throws Exception {
        String a = "{\"ID\":\"a\",\"Free Text\":\"says \\\"hi\\\", twice\",\"N\":9223372036854775807,\"I\":-2147483648,"
                + "\"S\":32767,\"T\":1,\"F\":1.5,\"D\":0.1,\"P\":12.3,\"Q\":1125,\"AT\":\"2026-12-22T09:00:00.123456Z\","
                + "\"SEEN\":\"2026-12-22 09:00:00.12\",\"DAY\":\"2026-12-22\",\"OK\":true,\"DOC\":{\"px\":1.5}}";
        // its members the other way round, numbers written with a point and with an exponent, and a time with an offset
        String b = "{\"DOC\":[1,\"x\"],\"OK\":false,\"DAY\":\"2026-02-28\",\"SEEN\":null,\"AT\":\"2026-12-22T15:00:00+01:00\","
                + "\"Q\":0,\"P\":-0.014,\"D\":1e3,\"F\":-0.25,\"T\":0.0,\"S\":0e0,\"I\":0,\"N\":-9223372036854775808,"
                + "\"Free Text\":\"\\u00e9 \\u00fcn\\u00ef\",\"ID\":\"b\"}";
        // numbers and a boolean in quotes, and members of no column's name: one differs from a column's only in its case
        String q = "{\"MORE\":{\"deep\":[1,2]},\"ID\":\"q\",\"id\":\"other\",\"N\":\"-9223372036854775808\","
                + "\"I\":\"2147483647\",\"S\":\"1e3\",\"T\":\"1.0\",\"F\":\"0.5\",\"D\":\"1e3\",\"P\":\"12.345\","
                + "\"Q\":\"-0.0005\",\"day\":\"2026-01-01\",\"OK\":\"false\",\"more\":null}";
        String file = a + "\n\n" + b + "\n   \n{\"ID\":\"c\"}\n" + q + "\n";
        if (!readsJson()) {
            String said = refused("a JSON file", () -> new Project(database(), "t::Every", "JSON", EVERY).load(null, "EVERY",
                    file));
            assertTrue(said.contains("is delivered as JSON files, which lite does not land on a "), said);
            return;
        }
        Project p = new Project(database(), "t::Every", "JSON", EVERY);
        assertEquals(List.of("EVERY,1,false,4,4,0,0"), p.load(null, "EVERY", file));
        assertEquals(List.of("ID,Free Text,N,I,S,T,F,D,P,Q,AT,SEEN,DAY,OK,px",
                "a,\"says \"\"hi\"\", twice\",9223372036854775807,-2147483648,32767,1,1.5,0.1,12.30,1125.000,"
                        + "2026-12-22T09:00:00.123456000Z,2026-12-22T09:00:00.120000000Z,2026-12-22,true,1.5",
                "b,é ünï,-9223372036854775808,0,0,0,-0.25,1000.0,-0.01,0.000,2026-12-22T14:00:00.000000000Z,,2026-02-28,"
                        + "false,",
                "c,,,,,,,,,,,,,,", "q,,-9223372036854775808,2147483647,1000,1,0.5,1000.0,12.35,-0.001,,,,false,"), p.query("|#I{t::Every.EVERY}#->extend(~px:x|$x.DOC->get('px')->to(@Float))->select(~[ID,"
                        + " 'Free Text', N, I, S, T, F, D, P, Q, AT, SEEN, DAY, OK, px])->sort(~ID->ascending())"));
        // lines that end as Windows ends them
        assertEquals(List.of("EVERY,2,false,2,2,0,0"), p.load(null, "EVERY", NAMED + "\r\n{\"ID\":\"e\"}\r\n"));
        // a document of each kind; one written as null is none
        Project documents = new Project(database(), "t::Documents", "JSON", "[ DOCUMENTS( ID: BigInt[1], DOC: Variant ); ]");
        assertEquals(List.of("DOCUMENTS,1,false,6,6,0,0"), documents.load(null, "DOCUMENTS", "{\"ID\":1,\"DOC\":7}\n"
                + "{\"ID\":2,\"DOC\":\"t\"}\n{\"ID\":3,\"DOC\":true}\n{\"ID\":4,\"DOC\":null}\n{\"ID\":5,\"DOC\":{\"a\":null}}\n"
                + "{\"ID\":6,\"DOC\":{\"y\":12345678901234567.89,\"t\":\"a 1.50 \\\"b\\\"\",\"l\":[1,2.5]}}\n"));
        assertEquals(List.of("4"), documents.rows("SELECT id FROM documents WHERE doc IS NULL"));
        // a document's number keeps the digits its file writes, past those a double holds
        String kept = String.join("", documents.rows("SELECT CAST(doc AS VARCHAR) FROM documents WHERE id = 6")).replace(" ", "");
        assertTrue(kept.contains("\"y\":12345678901234567.89") && kept.contains("2.5") && kept.contains("a1.50"), kept);
        // a decimal keeps the digits its file writes, more of them than a double holds: in quotes however it is
        // written, an exponent too, and out of them as every reader keeps one
        Project decimals = new Project(database(), "t::Decimals", "JSON", DECIMALS);
        assertEquals(List.of("DECIMALS,1,false,5,5,0,0"), decimals.load(null, "DECIMALS", "{\"ID\":\"a\",\"P\":\"1.005e0\","
                + "\"M\":\"1.1e0\"}\n{\"ID\":\"b\",\"P\":\"1234567890123456789e-2\",\"M\":\"1e-20\"}\n"
                + "{\"ID\":\"c\",\"P\":\"123456789012345678901.1234567890123456789\",\"M\":\"-2.5E-19\"}\n"
                + "{\"ID\":\"d\",\"P\":123456789012345678901.125,\"M\":0.00000000000000000001}\n"
                + "{\"ID\":\"e\",\"P\":\"2.675E0\",\"M\":-2.675}\n"));
        assertEquals(List.of("a,1.01,1.10000000000000000000", "b,12345678901234567.89,0.00000000000000000001",
                "c,123456789012345678901.12,-0.00000000000000000025", "d,123456789012345678901.13,0.00000000000000000001",
                "e,2.68,-2.67500000000000000000"), decimals(decimals));
    }

    /** A line that names every column of {@link #EVERY}, and has a value of one. */
    private static final String NAMED = "{\"ID\":\"z\"" + Stream.of("Free Text", "N", "I", "S", "T", "F", "D", "P", "Q", "AT", "SEEN",
            "DAY", "OK", "DOC").map(c -> ",\"" + c + "\":null").collect(java.util.stream.Collectors.joining()) + "}";

    private static final String DECIMALS = "[ DECIMALS( ID: Varchar(3)[1], P: Decimal(38,2), M: Decimal(38,20) ); ]";

    private static List<String> decimals(Project p) throws Exception {
        return p.rows("SELECT id, CAST(p AS VARCHAR), CAST(m AS VARCHAR) FROM decimals ORDER BY id");
    }

    /** A JSON file with a line that is no object, or a value that is not of its column's kind or that its column does
     *  not hold, is refused by its name, and leaves nothing: a text is a number only where it is exactly one as JSON
     *  writes it, and a boolean only as {@code true} or {@code false}; a number is no text. A member whose name is not
     *  its column's is not read, so a column that must have a value is refused for having none, by its name. */
    @Test
    void aJsonFileThatIsNotAsItsDatasetIsRefused() throws Exception {
        if (!readsJson()) {
            return;
        }
        Project p = new Project(database(), "t::Every", "JSON", EVERY);
        Map<String, String> files = new LinkedHashMap<>();
        files.put("{\"id\":\"a\"}", ": one of its lines has no value in its column ID, which must have one");
        files.put("{\"ID\":null,\"N\":1}", ": one of its lines has no value in its column ID, which must have one");
        files.put("[1, 2]", ": one of its lines is not one JSON object");
        files.put("\"a\"", ": one of its lines is not one JSON object");
        for (String text : List.of("1.5", " 1", "1 ", "", "+1", "01", "1_000", "0x1F", "1e-20", "9223372036854775808", "one")) {
            files.put("{\"ID\":\"a\",\"N\":\"" + text + "\"}", ": a value in its column N is not a whole number the column holds");
        }
        files.put("{\"ID\":\"a\",\"I\":\"2147483648\"}", ": a value in its column I is not a whole number the column holds");
        files.put("{\"ID\":\"a\",\"N\":1.5}", ": a value in its column N is not a whole number the column holds");
        files.put("{\"ID\":\"a\",\"N\":9223372036854775808}", ": a value in its column N is not a whole number the column holds");
        files.put("{\"ID\":\"a\",\"I\":2147483648}", ": a value in its column I is not a whole number the column holds");
        files.put("{\"ID\":\"a\",\"N\":1e-20}", ": a value in its column N is not a whole number the column holds");
        for (String text : List.of("NaN", "inf", "-Infinity", ".5", "1.", "1e", "0,1", "")) {
            files.put("{\"ID\":\"a\",\"D\":\"" + text + "\"}", ": a value in its column D is not written as a number the column"
                    + " holds");
            files.put("{\"ID\":\"a\",\"P\":\"" + text + "\"}", ": a value in its column P is not written as a number the column"
                    + " holds");
        }
        files.put("{\"ID\":\"a\",\"P\":true}", ": a value in its column P is not written as a number the column holds");
        for (String value : List.of("1", "\"1\"", "\"yes\"", "\"TRUE\"", "\"t\"", "\"\"")) {
            files.put("{\"ID\":\"a\",\"OK\":" + value + "}", ": a value in its column OK is not written as true or false");
        }
        files.put("{\"ID\":\"a\",\"Free Text\":5}", ": a value in its column Free Text is not written as a text in quotes");
        files.put("{\"ID\":\"a\",\"Free Text\":true}", ": a value in its column Free Text is not written as a text in quotes");
        files.put("{\"ID\":5}", ": a value in its column ID is not written as a text in quotes");
        if (holdsATextToItsLength()) {
            files.put("{\"ID\":\"" + "a".repeat(21) + "\"}", ": a text in its column ID has more than 20 characters");
        }
        files.put("{\"ID\":\"a\",\"DAY\":\"22/12/2026\"}", ": a value in its column DAY is not written as yyyy-MM-dd");
        files.put("{\"ID\":\"a\",\"DAY\":20261222}", ": a value in its column DAY is not written as yyyy-MM-dd");
        files.put("{\"ID\":\"a\",\"AT\":1798000000}", ": a value in its column AT is not written as yyyy-MM-dd HH:mm:ss, with");
        Map<String, Future<List<String>>> loads = new LinkedHashMap<>();
        try (ExecutorService several = Executors.newFixedThreadPool(8)) {
            for (String file : files.keySet()) {
                // after a line that is as its dataset is
                Planned load = p.planned(null, "EVERY", NAMED + "\n" + file + "\n");
                loads.put(file, several.submit(() -> load.run(new RunControl())));
            }
        }
        loads.forEach((file, load) -> {
            String said = String.valueOf(assertThrows(ExecutionException.class, load::get, file).getCause().getMessage());
            assertTrue(said.startsWith("the file 'EVERY-") && withoutItsRow(said).contains(files.get(file)), files.get(file) + " in: " + said);
        });
        assertEquals(List.of(), p.everything());
    }

    /** A snapshot of JSON files closes what it no longer holds as it was; a delta of them ends the rows it marks deleted,
     *  by a member its objects have beside the dataset's columns, and cleans a delivery as its dataset says. A mark
     *  under another name is not read, as any member of no column's name: its row is no delete, and lands as a change
     *  that empties what it leaves out, or is refused by its table where that must have a value. */
    @Test
    void jsonFilesAreMilestonedAsAnyOther() throws Exception {
        if (!readsJson()) {
            return;
        }
        Db database = database();
        Project snapshots = new Project(database, "t::Whole", "Snapshot<JSON> writeMode=BatchMilestoned",
                "[ WHOLE( ID: BigInt[1], NAME: String ) pk=[ ID ]; ]", "");
        assertEquals(List.of("WHOLE,1,false,2,2,0,0"), snapshots.load(null, "WHOLE", "{\"ID\":1,\"NAME\":\"a\"}\n"
                + "{\"ID\":2,\"NAME\":\"b\"}\n"));
        assertEquals(List.of("WHOLE,2,false,2,1,1,1"), snapshots.load(null, "WHOLE", "{\"ID\":1,\"NAME\":\"A\"}\n"
                + "{\"NAME\":\"c\",\"ID\":3}\n"));
        assertEquals(List.of("1,A", "3,c"), snapshots.rows("SELECT id, name FROM whole WHERE lake_out_id = 999999999 ORDER BY id"));
        Project deltas = new Project(database, "t::Delta", "Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='GONE',"
                + " deleteValues=['Y']) writeMode=BatchMilestoned", "[ DELTA( ID: BigInt[1], NAME: String, V: BigInt[1] )"
                        + " pk=[ ID ]" + (cleans() ? " preprocessors=[ TakeMaxVersionFieldRecord(versionField='V'),"
                                + " TrimTrailingWhitespace ]" : "") + "; ]", "");
        assertEquals(List.of("DELTA,1,false,2,2,0,0,"), deltas.load(null, "DELTA", "{\"ID\":1,\"NAME\":\"a \",\"V\":1}\n"
                + "{\"ID\":2,\"NAME\":\"b\",\"V\":1,\"GONE\":null}\n"));
        assertEquals(List.of("DELTA,2,false,2,0,1,1,"), deltas.load(null, "DELTA", "{\"ID\":1,\"V\":2,\"GONE\":\"Y\"}\n"
                + "{\"ID\":2,\"NAME\":\"B\",\"V\":2,\"GONE\":\"N\"}\n"));
        assertEquals(List.of("2,[B]"), deltas.rows("SELECT id, '[' || name || ']' FROM delta WHERE lake_out_id = 999999999"));
        assertEquals(List.of("1,[a],1,1", "2,[B],2,999999999", "2,[b],1,1"), deltas.rows("SELECT id, '[' || name || ']',"
                + " lake_in_id, lake_out_id FROM delta ORDER BY id, name"));
        String renamed = "{\"ID\":2,\"V\":3,\"gone\":\"Y\"}\n";
        assertTrue(refused("a mark under another name", () -> deltas.load(null, "DELTA", renamed)).contains("has no column NAME:"));
        assertEquals(List.of("DELTA,3,false,1,0,1,0,the file 'DELTA has no field GONE"), numberless(deltas.loadLacking(
                Set.of("NAME"), null, "DELTA", renamed)));
        assertEquals(List.of("2,none,3"), deltas.rows("SELECT id, COALESCE(name, 'none'), v FROM delta WHERE lake_out_id ="
                + " 999999999"));
        Project required = new Project(database, "t::Marked", "Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='GONE',"
                + " deleteValues=['Y']) writeMode=BatchMilestoned", "[ MARKED( ID: BigInt[1], NAME: String[1] ) pk=[ ID ]; ]", "");
        assertEquals(List.of("MARKED,1,false,2,2,0,0,the file 'MARKED has no field GONE"), numberless(required.load(null,
                "MARKED", "{\"ID\":1,\"NAME\":\"a\"}\n{\"ID\":2,\"NAME\":\"b\"}\n")));
        // a row marked deleted alone may leave out a column that must have a value: its table refuses any other
        refused("a mark under another name", () -> required.load(null, "MARKED", "{\"ID\":1,\"gone\":\"Y\"}\n"));
        refused("a row with no mark and no name", () -> required.load(null, "MARKED", "{\"ID\":3}\n"));
        assertEquals(List.of("1,a", "2,b"), required.rows("SELECT id, name FROM marked WHERE lake_out_id = 999999999 ORDER BY id"));
        assertEquals(List.of("MARKED,2,false,1,0,0,1,"), required.load(null, "MARKED", "{\"ID\":1,\"GONE\":\"Y\"}\n"));
        // of several files, those that mark none are told, each by its name
        assertEquals(List.of("MARKED,3,false,3,3,0,0,the file 'MARKED has no field GONE; the file 'MARKED has no field GONE"),
                numberless(required.load(null, "MARKED", "{\"ID\":5,\"NAME\":\"e\"}\n", "MARKED",
                        "{\"ID\":6,\"NAME\":\"f\",\"GONE\":\"N\"}\n", "MARKED", "{\"ID\":7,\"NAME\":\"g\"}\n")));
        assertEquals(List.of("2,b", "5,e", "6,f", "7,g"), required.rows("SELECT id, name FROM marked WHERE lake_out_id = 999999999"
                + " ORDER BY id"));
    }

    /** {@code rows}, the files they name without the number that each delivery has of its own. */
    private static List<String> numberless(List<String> rows) {
        return rows.stream().map(row -> row.replaceAll("-\\d+\\.csv'", "")).toList();
    }

    /** What a database's own reader of JSON takes that is no line of one object as the standard writes one, each with what
     *  it lands as where it lands: a comma after an object's last member, names and texts in single quotes, two objects
     *  on a line, an object over two lines, and a byte-order mark. A model cannot turn any off (the register's
     *  ingest-json-files). */
    static final Map<String, List<String>> JSON_READERS_OWN = Map.of("{\"ID\":\"a\",\"N\":1,}\n", List.of("a,1"),
            "{'ID':'a','N':1}\n", List.of("a,1"), "{\"ID\":\"a\",\"N\":1} {\"ID\":\"b\",\"N\":2}\n", List.of("a,1", "b,2"),
            "{\"ID\":\"a\",\n \"N\":1}\n", List.of("a,1"), "\uFEFF{\"ID\":\"a\",\"N\":1}\n", List.of("a,1"));

    /** Lines with two members of one name, a column's and no column's: a reader that would take one of the two is not
     *  asked, and one that refuses such a line says so in its own words. */
    static final List<String> JSON_NAMES_TWICE = List.of("{\"ID\":\"a\",\"N\":1,\"N\":2}\n",
            "{\"ID\":\"a\",\"N\":1,\"MORE\":1,\"MORE\":1}\n");

    /** A line whose own names are each once, with a name twice inside a member that is not read: a reader of the whole
     *  line refuses it, and one that is asked the line's own names lands it. */
    static final String JSON_NAME_TWICE_WITHIN = "{\"ID\":\"a\",\"N\":1,\"MORE\":{\"x\":1,\"x\":2}}\n";

    /** A whole number written with an exponent, above what a double holds exactly: a reader that keeps such a number as a
     *  double cannot tell it from its neighbours, and refuses it. */
    static final String JSON_EXPONENT = "{\"ID\":\"a\",\"N\":1e16}\n";

    /** A number with a fraction past its nineteenth digit, which a double does not keep either. */
    static final String JSON_FRACTION = "{\"ID\":\"a\",\"N\":1.00000000000000000001}\n";

    /** That number written with an exponent: a reader that keeps a number written so as a double reads it as one too. */
    static final String JSON_FRACTION_WITH_EXPONENT = "{\"ID\":\"a\",\"N\":1.00000000000000000001e0}\n";

    /** A number nearer nothing than any a double holds, out of quotes and in them. */
    static final List<String> JSON_TINY = List.of("{\"ID\":\"a\",\"N\":1e-400}\n", "{\"ID\":\"a\",\"N\":\"1e-400\"}\n");

    /** Decimals out of quotes that a double does not keep, each with the row it is by its digits: written with an
     *  exponent, or with more digits than thirty-eight. A reader that keeps such a number as a double has not its
     *  digits, and refuses it. */
    static final Map<String, String> JSON_DECIMALS_NO_DOUBLE_KEEPS = Map.of(
            "{\"ID\":\"a\",\"P\":1.005e0,\"M\":1.1e0}\n", "a,1.01,1.10000000000000000000",
            "{\"ID\":\"a\",\"P\":1234567890123456789e-2,\"M\":2.5e-19}\n", "a,12345678901234567.89,0.00000000000000000025",
            "{\"ID\":\"a\",\"P\":123456789012345678901.1234567890123456789,\"M\":1.00000000000000000001e0}\n",
            "a,123456789012345678901.12,1.00000000000000000001", "{\"ID\":\"a\",\"P\":1e3,\"M\":-25E-1}\n",
            "a,1000.00,-2.50000000000000000000");

    final List<String> jsonDecimals(String file) throws Exception {
        Project p = new Project(database(), "t::Decimals", "JSON", DECIMALS);
        p.load(null, "DECIMALS", file);
        return decimals(p);
    }

    /** A text that holds the character of code nothing, which one database keeps in no text. */
    static final String JSON_NOTHING_IN_A_TEXT = "{\"ID\":\"a\\u0000b\",\"N\":1}\n";

    final List<String> jsonReadersOwn(String file) throws Exception {
        Project p = new Project(database(), "t::One", "JSON", "[ T( ID: Varchar(3), N: BigInt ); ]");
        p.load(null, "T", file);
        return p.rows("SELECT id, n FROM t").stream().sorted().toList();
    }

    // ---- a document read

    /** Every read of a document reads its JSON, whichever table keeps it: one brought by a file, one a view keeps, one whose
     *  days a later batch cut. Its texts have what JSON writes with a backslash. Answers the project, whose T, A, KEPT and D
     *  hold them. */
    final Project aDocumentIsReadAsItsJson() throws Exception {
        String columns = "K: Varchar(4), V: Variant ) pk=[ ID ]; ]";
        String texts = "$r.V->toMany(@String)->joinStrings('|')";
        Project p = new Project(database(), List.of(
                new Declared("t::Feed", "Delta<" + HEADED + "> writeMode=BatchMilestoned", "[ T( ID: BigInt[1], " + columns),
                new Declared("t::Added", "Delta<" + HEADED + "> writeMode=AppendOnly", "[ A( ID: BigInt[1], " + columns),
                new Declared("t::Dated", "Delta<" + HEADED + "> businessTemporalField=AS_OF"
                        + " writeMode=BatchMilestonedBusinessTemporal", "[ D( ID: BigInt[1], AS_OF: StrictDate[1], " + columns),
                new Declared("t::Kept", "", "[ KEPT( |#I{t::Feed.T}#->latest()->extend(~[TEXTS: r|if($r.ID == 1, |" + texts
                        + ", |'none')])->select(~[ID, K, V, TEXTS]) ) pk=[ ID ] writeMode=BatchMilestoned; ]")), "");
        String documents = "1,a,\"[\"\"caf\\u00e9\"\",\"\"a\\tb\"\"]\"\n2,b,\"{\"\"l\"\":[\"\"x\\\"\"y\"\"],\"\"n\"\":[1,2]}\"\n"
                + "3,b,\"\"\"caf\\u00e9\"\"\"\n4,b,\n";
        p.loadOf("t::Feed", "T", "ID,K,V\n" + documents);
        p.loadOf("t::Added", "A", "ID,K,V\n" + documents);
        p.loadOf("t::Dated", "D", "ID,AS_OF,K,V\n" + documents.replaceAll("(?m)^(\\d),", "$1,2026-11-01,"));
        p.loadOf("t::Dated", "D", "ID,AS_OF,K,V\n1,2026-12-01,c,[]\n");
        p.refresh("t::Kept");
        Map<String, List<String>> answers = new java.util.LinkedHashMap<>();
        answers.put("->filter(r|$r.ID == 1)->extend(~[A: r|" + texts + ", B: r|$r.V->toMany(@String)->at(0), C: r|$r.V->get(0)"
                + "->to(@String)])->select(~[A, B, C])", List.of("A,B,C", "caf\u00e9|a\tb,caf\u00e9,caf\u00e9"));
        answers.put("->filter(r|$r.ID == 2)->extend(~[A: r|$r.V->get('l')->toMany(@String)->joinStrings('|'), B: r|$r.V"
                + "->get('n')->toMany(@Integer)->sum()])->select(~[A, B])", List.of("A,B", "\"x\"\"y\",3"));
        answers.put("->filter(r|$r.ID == 3)->filter(r|$r.V->to(@String) == 'caf\u00e9')->select(~[ID])", List.of("ID", "3"));
        answers.put("->select(~[ID, K, V])->filter(r|$r.V->isEmpty())", List.of("ID,K,V", "4,b,"));
        answers.put("->filter(r|$r.ID == 1)->select(~[ID, K, V])->pivot(~K, ~[N: x|$x.ID: y|$y->sum()])->extend(~[A: r|" + texts
                + "])->select(~[A])", List.of("A", "caf\u00e9|a\tb"));
        for (String from : List.of("#I{t::Feed.T}#->latest()", "#I{t::Added.A}#", "#I{t::Kept.KEPT}#->latest()",
                "#I{t::Dated.D}#->asOf(%2026-11-15)")) {
            for (Map.Entry<String, List<String>> asked : answers.entrySet()) {
                assertEquals(asked.getValue(), p.query("|" + from + asked.getKey()), from + asked.getKey());
            }
        }
        assertEquals(List.of("TEXTS", "caf\u00e9|a\tb", "none"), p.query("|#I{t::Kept.KEPT}#->latest()->select(~[TEXTS])"
                + "->distinct()->sort(~TEXTS->ascending())"));
        return p;
    }

    // ---- a delivery cleaned as it lands

    /** Whether the database cleans a delivery, and so lands several files of a dataset as one. */
    boolean cleans() {
        return java.util.Objects.requireNonNull(Databases.dialect(type()).batchLanding()).cleansADelivery();
    }

    private static String cleaned(String dataset, String preprocessors) {
        return "[ " + dataset + " preprocessors=[ " + preprocessors + " ]; ]";
    }

    /** Rows of one delivery that are the same in every column are one row, a document among the columns; rows already
     *  kept are not looked at. What the file brought is every row of it. A database where lite cleans no delivery yet
     *  refuses the dataset by name. */
    @Test
    void rowsTheSameInEveryColumnAreOneRow() throws Exception {
        String dataset = cleaned("SAME( ID: BigInt, NAME: String, DOC: Variant )", "FilterOutExactDuplicateRecords");
        if (!cleans()) {
            String said = refused("a cleaned delivery", () -> new Project(database(), "t::Same", dataset).load(null, "SAME",
                    "ID,NAME,DOC\n1,a,\n"));
            assertTrue(said.contains("has its deliveries cleaned (preprocessors=[ ... ]), which lite does not do on a "), said);
            return;
        }
        Project p = new Project(database(), "t::Same", dataset);
        String file = "ID,NAME,DOC\n1,a,\"{\"\"x\"\":1}\"\n1,a,\"{\"\"x\"\":1}\"\n1,b,\n2,,\n2,,\n1,a,\"{\"\"x\"\":2}\"\n";
        assertEquals(List.of("SAME,1,false,6,4,0,0"), p.load("first", "SAME", file));
        assertEquals(List.of("1,a,1", "1,a,2", "1,b,-", "2,-,-"), p.rows("SELECT id, COALESCE(name, '-'), COALESCE("
                + member("doc", "x") + ", '-') FROM same ORDER BY 1, 2, 3"));
        assertEquals(List.of("SAME,2,false,6,4,0,0"), p.load("again", "SAME", file), "the rows kept are not looked at");
        assertEquals(List.of("8"), p.rows("SELECT count(*) FROM same"));
    }

    /** Of a delivery's rows with one key, the one of the highest version is taken. Where the version must increase, a row
     *  whose key's kept row has one as high is left out: a late older correction loses. Two rows of a key with the same
     *  highest version are refused as any key twice is, unless they are the same row and such rows are one. */
    @Test
    void theHighestVersionOfAKeysRowsIsTaken() throws Exception {
        if (!cleans()) {
            return;
        }
        Project p = new Project(database(), "t::Versions", "Delta<" + HEADED + "> writeMode=BatchMilestoned", cleaned(
                "VERSIONS( ID: BigInt[1], NAME: String, V: BigInt[1] ) pk=[ ID ]", "TakeMaxVersionFieldRecord(versionField='V',"
                        + " requireIncreasingVersion=true), FilterOutExactDuplicateRecords"), "");
        String header = "ID,NAME,V\n";
        assertEquals(List.of("VERSIONS,1,false,5,2,0,0"), p.load(null, "VERSIONS", header
                + "1,old,1\n1,new,3\n1,mid,2\n2,only,7\n2,only,7\n"));
        String current = "SELECT id, name, v FROM versions WHERE lake_out_id = 999999999 ORDER BY id";
        assertEquals(List.of("1,new,3", "2,only,7"), p.rows(current));
        // a version lower than the kept one, one as high, a higher one, and a new key
        assertEquals(List.of("VERSIONS,2,false,5,1,1,0"), p.load(null, "VERSIONS", header
                + "1,late,2\n2,again,7\n2,newer,8\n2,older,6\n3,first,1\n"));
        assertEquals(List.of("1,new,3", "2,newer,8", "3,first,1"), p.rows(current));
        assertEquals(List.of("1,new,3,1,999999999", "2,newer,8,2,999999999", "2,only,7,1,1", "3,first,1,2,999999999"),
                p.rows("SELECT id, name, v, lake_in_id, lake_out_id FROM versions ORDER BY id, name"));
        List<String> landed = p.everything();
        String said = refused("a version twice", () -> p.load(null, "VERSIONS", header + "5,a,9\n5,b,9\n5,c,8\n"));
        assertTrue(said.contains("two of its rows have the same ID"), said);
        assertEquals(landed, p.everything());
        // a file of older versions alone is no file without rows, and changes nothing
        assertEquals(List.of("VERSIONS,3,false,1,0,0,0"), p.load(null, "VERSIONS", header + "1,late,2\n"));
        assertEquals(List.of("1,new,3", "2,newer,8", "3,first,1"), p.rows(current));
        assertEquals(List.of("VERSIONS,4,false,2,1,0,0"), p.load(null, "VERSIONS", header + "2,late,1\n", "VERSIONS", header
                + "4,first,1\n"), "one file among several");
        assertTrue(refused("no rows", () -> p.load(null, "VERSIONS", header)).contains(
                "is empty: say that it may be (\"mayBeEmpty\": [\"VERSIONS\"])"));

        // with no word of increasing, the highest of a delivery lands whatever the table keeps
        Project any = new Project(database(), "t::Latest", "Snapshot<" + HEADED + "> writeMode=BatchMilestoned", cleaned(
                "LATEST( ID: BigInt[1], NAME: String, V: BigInt[1] ) pk=[ ID ]", "TakeMaxVersionFieldRecord(versionField='V')"), "");
        assertEquals(List.of("LATEST,1,false,2,1,0,0"), any.load(null, "LATEST", header + "1,b,2\n1,a,1\n"));
        assertEquals(List.of("LATEST,2,false,2,0,1,0"), any.load(null, "LATEST", header + "1,d,1\n1,c,0\n"));
        assertEquals(List.of("1,d,1"), any.rows("SELECT id, name, v FROM latest WHERE lake_out_id = 999999999"));
    }

    /** A row marked deleted is one of a delivery's rows as any other: of its key's the highest version is taken, and one
     *  with no version, which could not be told from the others, is refused. Against the row its key keeps it is not asked
     *  its version: it ends that row whatever version it has, where any other row no higher is left out. Its mark is read
     *  without the whitespace its dataset trims off a text. */
    @Test
    void aRowMarkedDeletedHasAVersionAsAnyOther() throws Exception {
        if (!cleans()) {
            return;
        }
        Project p = new Project(database(), "t::Marked", "Delta<" + HEADED + "> deleteIndicator=DeleteIndicator("
                + "deleteField='GONE', deleteValues=['Y']) writeMode=BatchMilestoned", cleaned("MARKED( ID: BigInt[1],"
                        + " NAME: String, V: BigInt[1] ) pk=[ ID ]", "TakeMaxVersionFieldRecord(versionField='V',"
                                + " requireIncreasingVersion=true), TrimTrailingWhitespace"), "");
        String header = "ID,NAME,V,GONE\n";
        assertEquals(List.of("MARKED,1,false,5,5,0,0"), p.load(null, "MARKED", header
                + "1,a,5,\n2,b,5,\n3,c,5,\n4,d,5,\n5,e,5,\n"));
        // key 1 is deleted at a higher version than it is written at; key 2 at a lower one than it is kept at, key 3 at
        // the same; key 4 is written at a higher version than it is deleted at; key 5 is written at a lower one than kept
        assertEquals(List.of("MARKED,2,false,7,0,1,3"), p.load(null, "MARKED", header
                + "1,,9,Y \n1,new,8,\n2,,4,Y\n3,,5,Y\n4,,6,Y\n4,newer,7,\n5,stale,4,\n"));
        String current = "SELECT id, name, v FROM marked WHERE lake_out_id = 999999999 ORDER BY id";
        assertEquals(List.of("4,newer,7", "5,e,5"), p.rows(current));
        List<String> landed = p.everything();
        // in the database's own words, which name the file and the column
        for (String file : List.of("2,,,Y\n", "2,,,Y\n2,newest,9,\n")) {
            String said = refused("a row marked deleted with no version", () -> p.load(null, "MARKED", header + file));
            assertTrue(names(said, "MARKED") && said.contains("V"), said);
        }
        assertEquals(landed, p.everything());
    }

    /** A text is read without the whitespace its dataset trims off it, before its first other character or after its
     *  last: a space, a tab, a line's end. What is left is what its column's size is asked of, and nothing left is no
     *  value. No other column's value is touched. */
    @Test
    void aTextIsReadWithoutTheWhitespaceAtItsEnds() throws Exception {
        if (!cleans()) {
            return;
        }
        Db database = database();
        String file = "ID,NAME,N\n ab , x y\t,1\nabc   ,\"  \n \",2\n";
        String rows = "SELECT '[' || id || ']', '[' || COALESCE(name, '-') || ']', n FROM %s ORDER BY n";
        Project both = new Project(database, "t::Ends", cleaned("ENDS( ID: Varchar(3)[1], NAME: String, N: BigInt )",
                "TrimLeadingWhitespace, TrimTrailingWhitespace"));
        assertEquals(List.of("ENDS,1,false,2,2,0,0"), both.load(null, "ENDS", file));
        assertEquals(List.of("[ab],[x y],1", "[abc],[-],2"), both.rows(rows.formatted("ends")));
        Project trailing = new Project(database, "t::Tails", cleaned("TAILS( ID: Varchar(3)[1], NAME: String, N: BigInt )",
                "TrimTrailingWhitespace"));
        assertEquals(List.of("TAILS,1,false,2,2,0,0"), trailing.load(null, "TAILS", file.replace(" ab ", "ab ")));
        assertEquals(List.of("[ab],[ x y],1", "[abc],[-],2"), trailing.rows(rows.formatted("tails")));
        Project leading = new Project(database, "t::Heads", cleaned("HEADS( ID: Varchar(3)[1], NAME: String, N: BigInt )",
                "TrimLeadingWhitespace"));
        assertEquals(List.of("HEADS,1,false,2,2,0,0"), leading.load(null, "HEADS", file.replace(" ab ", " ab")
                .replace("abc   ", "  abc")));
        assertEquals(List.of("[ab],[x y\t],1", "[abc],[-],2"), leading.rows(rows.formatted("heads")));
        if (holdsATextToItsLength()) {
            String said = refused("a text too long once trimmed", () -> both.load(null, "ENDS", "ID,NAME,N\n abcd ,x,3\n"));
            assertTrue(names(said, "ENDS") && said.contains("ID"), said);
        }
        if (readsParquet()) {
            Project typed = new Project(database, "t::Typed", "Parquet", cleaned("TYPED( ID: Varchar(3)[1], NAME: String,"
                    + " N: BigInt )", "TrimLeadingWhitespace, TrimTrailingWhitespace"));
            assertEquals(List.of("TYPED,1,false,2,2,0,0"), typed.loadFile("TYPED", parquet("padded")));
            assertEquals(List.of("[ab],[x y],1", "[abc],[-],2"), typed.rows(rows.formatted("typed")));
        }
    }

    /** {@code said} names the file delivered for {@code dataset}, in lite's words or its database's. */
    static boolean names(String said, String dataset) {
        return said.toUpperCase(java.util.Locale.ROOT).contains("FILE '" + dataset + "-");
    }

    static String refused(String what, Callable<?> load) {
        return said(String.valueOf(assertThrows(RuntimeException.class, load::call, what).getMessage()));
    }

    /** Two tables put together whose columns are kept otherwise, decimals of other places and whole numbers beside decimals: a
     *  query sums, sorts and finds them as the same SQL by hand does. */
    @Test
    void twoTablesOfOtherColumnTypesArePutTogetherAsTheyAre() throws Exception {
        if (!answersQueries()) {
            return;
        }
        Project p = new Project(database(), "t::One", "[ A( ID: Varchar(4), PX: Decimal(10,2), N: BigInt );"
                + " B( ID: Varchar(4), PX: Decimal(10,4), N: Decimal(38,1) ); ]");
        p.load(null, "A", "ID,PX,N\na,1.50,5\nb,2.25,8\n", "B", "ID,PX,N\nc,2.2525,7\nd,0.0001,6.5\n");
        String both = "|#I{t::One.A}#->select(~[ID, PX, N])->concatenate(#I{t::One.B}#->select(~[ID, PX, N]))";
        String byHand = " FROM (SELECT id, px, n FROM a UNION ALL SELECT id, px, n FROM b) t";
        Map<String, String> asked = Map.of(
                "->groupBy(~[], ~[P: r|$r.PX : v|$v->sum(), N: r|$r.N : v|$v->sum()])", "SELECT sum(px), sum(n)" + byHand,
                "->sort(~PX->descending())->select(~[ID, PX])", "SELECT id, px" + byHand + " ORDER BY px DESC",
                "->sort(~N->ascending())->select(~[ID, N])", "SELECT id, n" + byHand + " ORDER BY n",
                "->filter(r|$r.PX > 2.25D)->select(~[ID, PX])", "SELECT id, px" + byHand + " WHERE px > 2.25",
                "->filter(r|$r.N > 6)->select(~[ID])->sort(~ID->ascending())", "SELECT id" + byHand + " WHERE n > 6 ORDER BY id",
                "->extend(~M: r|$r.PX->toOne() + 1D)->select(~[ID, M])->sort(~ID->ascending())",
                "SELECT id, px + 1" + byHand + " ORDER BY id");
        for (Map.Entry<String, String> one : asked.entrySet()) {
            List<String> said = p.query(both + one.getKey());
            assertEquals(numbers(p.rows(one.getValue())), numbers(said.subList(1, said.size())), one.getKey());
        }
    }

    /** {@code rows} with no zero at the end of a decimal: how many a database writes is its own. */
    private static List<String> numbers(List<String> rows) {
        return rows.stream().map(r -> java.util.Arrays.stream(r.split(",")).map(c -> c.matches("-?\\d+\\.\\d+")
                ? new java.math.BigDecimal(c).stripTrailingZeros().toPlainString() : c).collect(
                        java.util.stream.Collectors.joining(","))).toList();
    }

    @Test
    void aTableWhoseColumnsAreNotTheModelsIsRefused() throws Exception {
        Db database = database();
        new Project(database, "t::One", "[ T( ID: BigInt, name: Varchar(20) ); ]").load(null, "T", "ID,name\n1,a\n");
        Map<String, String> changed = Map.of(
                "ID: BigInt", "the table T has a column the model does not declare",
                "ID: BigInt, name: Varchar(20), QTY: Double", "the table T has no column QTY, which the model declares: deploy"
                        + " t::Deployed first",
                "ID: BigInt, TITLE: Varchar(20)", "the table T has a column the model does not declare",
                "ID: Double, name: Varchar(20)", "the table T has a column ID of another type than ");
        changed.forEach((columns, words) -> {
            Project p = new Project(database, "t::One", "[ T( " + columns + " ); ]").undeployed();
            List<String> before = p.everything();
            String said = refused(columns, () -> p.load(null, "T", columns.replaceAll(": *[A-Za-z]+(\\(\\d+\\))?", "")
                    .replace(" ", "") + "\n"));
            assertTrue(said.contains(words), words + " in: " + said);
            assertEquals(before, p.everything());
        });
    }

    /** A table is made once, with its key: a dataset whose key the model has since changed is refused by name, as one
     *  whose columns it has changed is, and nothing lands. */
    @Test
    void aTableWhoseKeyIsNotTheModelsIsRefused() throws Exception {
        if (!holdsATableToItsKey()) {
            return;
        }
        Db database = database();
        String kept = "Snapshot<" + HEADED + "> writeMode=BatchMilestoned";
        new Project(database, "t::Snap", kept, "[ T( ID: BigInt[1], N: BigInt[1] ) pk=[ ID ]; ]", "").load(null, "T",
                "ID,N\n1,1\n");
        Map<String, String> changed = Map.of(
                "pk=[ ID, N ]", "the table T has another key than ID, N",
                "pk=[ N ]", "the table T has another key than N");
        for (Map.Entry<String, String> key : changed.entrySet()) {
            Project p = new Project(database, "t::Snap", kept, "[ T( ID: BigInt[1], N: BigInt[1] ) " + key.getKey() + "; ]",
                    "");
            List<String> before = p.everything();
            String said = refused(key.getKey(), () -> p.load(null, "T", "ID,N\n1,2\n"));
            assertTrue(said.contains(key.getValue()) && said.contains(", which the model declares"), said);
            assertEquals(before, p.everything());
        }
    }

    /** A key is told by its columns' names, whatever is in them and in either case, as its database holds a name: the model
     *  may write one another way, and no two keys are taken for one. */
    final void aKeyIsToldByItsColumnsNames() throws Exception {
        String kept = "Delta<" + HEADED + "> writeMode=BatchMilestoned";
        Db database = database();
        List<List<String>> spelled = List.of(List.of("T( ID: BigInt[1], Day: BigInt[1], N: BigInt ) pk=[ ID, Day ];", "ID,Day,N"),
                List.of("T( id: BigInt[1], DAY: BigInt[1], N: BigInt ) pk=[ DAY, id ];", "id,DAY,N"),
                List.of("T( DAY: BigInt[1], Id: BigInt[1], N: BigInt ) pk=[ Id, DAY ];", "DAY,Id,N"));
        for (int i = 0; i < spelled.size(); i++) {
            assertEquals(List.of("T," + (i + 1) + ",false,1," + (i == 0 ? "1,0,0" : "0,1,0")), new Project(database, "t::Said",
                    kept, "[ " + spelled.get(i).get(0) + " ]", "").load(null, "T", spelled.get(i).get(1) + "\n1,1," + i + "\n"),
                    spelled.get(i).get(0));
        }
        String columns = "'/x': BigInt[1], '$a': BigInt[1], 'a, b': BigInt[1], a: BigInt[1], b: BigInt[1],"
                + " '$v': BigInt";
        String header = "/x,$a,\"a, b\",a,b,$v\n";
        int tables = 0;
        for (String key : List.of("'/x'", "'$a'", "'a, b'", "a, b")) {
            String table = "T" + ++tables;
            for (int i = 0; i < 2; i++) {
                assertEquals(List.of(table + "," + (i + 1) + ",false,1," + (i == 0 ? "1,0,0" : "0,1,0")), new Project(database,
                        "t::Named" + table, kept, "[ " + table + "( " + columns + " ) pk=[ " + key + " ]; ]", "").load(null, table,
                        header + "1,1,1,1,1," + i + "\n"), key);
            }
        }
        // each key, and another's near it
        for (List<String> other : List.of(List.of("T3", "a, b"), List.of("T3", "'a, b', b"), List.of("T4", "'a, b'"),
                List.of("T4", "b"), List.of("T1", "'/x', '$a'"))) {
            Project p = new Project(database, "t::Named" + other.get(0), kept, "[ " + other.get(0) + "( " + columns + " ) pk=[ "
                    + other.get(1) + " ]; ]", "");
            List<String> before = p.everything();
            String said = refused(other.get(1), () -> p.load(null, other.get(0), header + "1,1,1,1,1,2\n"));
            assertTrue(said.contains("the table " + other.get(0) + " has another key than " + other.get(1).replace("'", "")
                    + ", which the model declares"), said);
            assertEquals(before, p.everything());
        }
    }

    @Test
    void aFileThatIsNotTheOnePlannedIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt ); ]");
        Planned planned = p.planned(null, "T", "ID\n1\n");
        Files.writeString(planned.files().values().iterator().next(), "ID\n2\n");
        assertTrue(refused("another file", () -> planned.run(new RunControl())).contains("T-1.csv"));
        assertEquals(List.of(), p.everything());
    }

    /** A file whose every line each database reads as it is written. */
    @Test
    void aFileLandsAsItIsWritten() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( NAME: String ); ]");
        String[][] files = {
                {"NAME\r\na\r\nb\r\n", "a", "b"},
                {"NAME\na\n\"\\.\"\nb\n", "a", "\\.", "b"},
                {"NAME\n \\.\n\\.x\nb\\.\n\\\\.\n", " \\.", "\\.x", "b\\.", "\\\\."},
                {"NAME\n\"a\n\\.\nb\"\nc\n", "a\n\\.\nb", "c"},
                {"NAME\na\n\\.", "a", "\\."},
                {"NAME\n\"5\"\" pipe\"\n\"\"\"\"\n\"a,b\"\n", "5\" pipe", "\"", "a,b"}};
        for (int i = 0; i < files.length; i++) {
            p.load(null, "T", files[i][0]);
            assertEquals(List.of(files[i]).subList(1, files[i].length).stream().sorted().toList(), p.rows("SELECT name FROM"
                    + " t WHERE lake_in_id = " + (i + 1)).stream().sorted().toList(), files[i][0]);
        }
    }

    /** A file one database's own reader takes and the other's refuses, and the rows where it is taken: a mark before the
     *  header, an empty line, an empty value past the last column, a whole number written another way, a line that is only
     *  {@code \.}, a quote inside a value that is not in quotes, a space past one's closing quote. No file lands otherwise
     *  than it is written (the register's history-target). */
    static final Map<String, List<String>> READERS_OWN = Map.of("\uFEFFID,N\na,1\n", List.of("a,1"),
            "ID,N\n\na,1\n", List.of("a,1"), "ID,N\na,1,\n", List.of("a,1"), "ID,N\na,1.0\n", List.of("a,1"),
            "ID\na\n\\.\nb\n", List.of("\\.", "a", "b"),
            "ID\r\n\\.\r\nb\r\n", List.of("\\.", "b"), "ID,N\n5\",1\n6\",2\n", List.of("5\",1", "6\",2"),
            "ID,N\n\"a\" ,1\n", List.of("a,1"));

    final List<String> readersOwn(String file) throws Exception {
        boolean two = file.contains(",");
        Project p = new Project(database(), "t::One", two ? "[ T( ID: Varchar(3), N: BigInt ); ]" : "[ T( ID: Varchar(3) ); ]");
        p.load(null, "T", file);
        return p.rows(two ? "SELECT id, n FROM t" : "SELECT id FROM t").stream().sorted().toList();
    }

    /** Several loads at once, the first ever among them: each lands whole under a number of its own or is refused and
     *  leaves nothing. */
    @Test
    void loadsAtOnceNeverMix() throws Exception {
        if (!landsAtOnce()) {
            return;
        }
        Project p = new Project(database(), "t::One", "[ T( LOADED: BigInt ); ]");
        List<Planned> loads = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            loads.add(p.planned(null, "T", "LOADED\n" + (i + "\n").repeat(i)));
        }
        List<String> landed = together(loads);
        landed(landed.size());
        // the batches are 1 to n, each the rows of one load
        assertEquals(landed, p.rows("SELECT 'T,' || lake_in_id || ',false,' || count(*) || ',' || count(*) || ',0,0' FROM t GROUP"
                + " BY lake_in_id HAVING count(DISTINCT loaded) = 1 AND min(loaded) = count(*) ORDER BY 1"));
        assertEquals(List.of(landed.size() + "," + landed.size()), p.rows("SELECT max(table_batch_id), count(*) FROM"
                + " batch_metadata"));
        // and each was recorded after the one before it, however long it had waited
        assertEquals(List.of("0"), p.rows("SELECT count(*) FROM batch_metadata a JOIN batch_metadata b ON a.table_batch_id <"
                + " b.table_batch_id WHERE a.batch_end_ts_utc > b.batch_end_ts_utc"));
    }

    /** So does each of many datasets, whose parts a database may land side by side: every dataset has every batch. */
    @Test
    void loadsOfManyDatasetsAtOnceNeverMix() throws Exception {
        if (!landsAtOnce()) {
            return;
        }
        List<String> names = List.of("D0", "D1", "D2", "D3", "D4", "D5");
        Project p = many("Delta", names);
        List<Planned> loads = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            loads.add(p.planned(null, many(names, "ID,N\na," + i + "\n", names)));
        }
        int landed = together(loads).size() / names.size();
        landed(landed);
        for (String name : names) {
            assertEquals(List.of(landed + "," + landed + ",1"), p.rows("SELECT count(*), max(lake_in_id), count(CASE WHEN "
                    + HistorySnapshots.OPEN + " THEN 1 END) FROM " + name));
            // of one load, the same rows in every dataset
            assertEquals(p.rows("SELECT lake_in_id, n FROM d0 ORDER BY 1"), p.rows("SELECT lake_in_id, n FROM " + name
                    + " ORDER BY 1"), name);
        }
        assertEquals(List.of(landed + "," + landed * names.size()), p.rows("SELECT max(table_batch_id), count(*) FROM"
                + " batch_metadata"));
    }

    /** An ingest of the datasets {@code names}, each its history by ID. */
    final Project many(String kind, List<String> names) throws Exception {
        return new Project(database(), "t::Many", kind + "<" + HEADED + "> writeMode=BatchMilestoned", "[ " + String.join("; ",
                names.stream().map(n -> n + "( ID: Varchar(8)[1], N: BigInt ) pk=[ ID ]").toList()) + "; ]", "");
    }

    /** The same delivery sent several times at once lands once, and each sending that is not refused is answered with
     *  its one batch. */
    @Test
    void theSameDeliveryAtOnceLandsOnce() throws Exception {
        if (!landsAtOnce()) {
            return;
        }
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt ); ]");
        List<String> answers = together(Collections.nCopies(6, p.planned("eod", "T", "ID\n1\n")));
        landed(answers.size());
        assertEquals("T,1,false,1,1,0,0", answers.getFirst());
        assertEquals(Collections.nCopies(answers.size() - 1, "T,1,true,1,1,0,0"), answers.subList(1, answers.size()));
        assertEquals(List.of("1,1"), p.rows("SELECT count(*), max(lake_in_id) FROM t"));
    }

    /** What {@code loads}, begun at once, each say they did, in order: nothing of one that is refused. */
    static List<String> together(List<Planned> loads) throws Exception {
        List<Callable<List<String>>> runs = new ArrayList<>();
        for (Planned load : loads) {
            runs.add(() -> {
                try {
                    return load.run(new RunControl());
                } catch (RuntimeException refused) {
                    return List.of();
                }
            });
        }
        List<String> landed = new ArrayList<>();
        try (ExecutorService together = Executors.newFixedThreadPool(runs.size())) {
            for (var run : together.invokeAll(runs)) {
                landed.addAll(run.get());
            }
        }
        landed.sort(null);
        return landed;
    }

    /** How many of several loads at once were answered: every one where a load waits for the one before it. */
    abstract void landed(int loads);

    /** Whether a document is kept as its text, so that one written another way is another version. */
    abstract boolean keepsADocumentsText();

    /** Whether the reader takes a document that is no JSON: a comma after a list's last element, NaN, Infinity. */
    abstract boolean takesALooseDocument();

    /** Whether a document's number keeps every digit it is written with: where not, one of more than a double keeps is
     *  refused. */
    boolean keepsADocumentsEveryDigit() {
        return true;
    }

    /** Whether the reader reads past a byte-order mark at a file's start, so that it is no text of the first value. */
    abstract boolean readsPastAByteOrderMark();

    /** Whether the reader lands a carriage return inside a value in quotes as it is written. */
    boolean keepsACarriageReturnInAValue() {
        return true;
    }

    /** Whether a text longer than its column says is refused as it loads: a table that gives a text no length takes it. */
    boolean holdsATextToItsLength() {
        return true;
    }

    /** What a person sends to give a table's column more decimal places, so that it is a {@code type}. */
    List<String> widens(String table, String column, String type) {
        return List.of("ALTER TABLE " + table + " ALTER COLUMN " + column + " TYPE " + type);
    }
}
