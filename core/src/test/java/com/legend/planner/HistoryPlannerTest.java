// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.executionplan.Connection;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlanJson;
import com.legend.planner.DeploymentCommand.DatasetFile;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a deployment's history target takes and refuses, by name, and the plan that lands a batch on one
 * ({@link HistoryPlanner}; docs/designs/2026-12-22-lakehouse-end-to-end.md, step 2). The batches themselves run in
 * {@code exec.HistoryLoads}, on each database.
 */
class HistoryPlannerTest {

    private static final String CONNECTIONS = """
            ###Relational
            Database t::DB ( )

            ###Connection
            RelationalDatabaseConnection t::File
            {
              store: t::DB; type: DuckDB; specification: DuckDB { path: 'history.duckdb'; }; auth: Test;
            }
            RelationalDatabaseConnection t::Server
            {
              store: t::DB; type: Postgres; specification: Static { name: 'lake'; host: 'lake.test'; port: 5432; };
              auth: Test;
            }
            RelationalDatabaseConnection t::Cloud
            {
              store: t::DB; type: Snowflake;
              specification: Snowflake { name: 'LAKE'; account: 'a'; warehouse: 'w'; region: 'r'; cloudType: 'aws'; };
              auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };
            }
            RelationalDatabaseConnection t::Billed
            {
              store: t::DB; type: BigQuery; specification: BigQuery { projectId: 'p'; defaultDataset: 'lake'; };
              auth: GCPApplicationDefaultCredentials;
            }
            RelationalDatabaseConnection t::InMemory
            {
              store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test;
            }
            RelationalDatabaseConnection t::NamedInMemory
            {
              store: t::DB; type: DuckDB; specification: DuckDB { path: ':memory:'; }; auth: Test;
            }
            RelationalDatabaseConnection t::NoPath
            {
              store: t::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test;
            }
            RelationalDatabaseConnection t::Bricks
            {
              store: t::DB; type: Databricks;
              specification: Databricks { hostname: 'bricks.test'; port: '443'; protocol: 'https'; httpPath: 'w'; };
              auth: ApiToken { apiToken: 'K'; };
            }
            RelationalDatabaseConnection t::H2
            {
              store: t::DB; type: H2; specification: LocalH2 { }; auth: DefaultH2;
            }
            """;

    /** A catalog of Iceberg tables: lite's own words, which legend-engine's grammar has none of. */
    private static final String LAKE = """
            ###Connection
            RelationalDatabaseConnection t::Lake
            {
              store: t::DB; type: Iceberg;
              specification: Iceberg { uri: 'https://catalog.test:8181/api/catalog/'; warehouse: 'desk\\'s'; };
              auth: UserNamePassword { userNameVaultReference: 'LAKE_ID'; passwordVaultReference: 'LAKE_SECRET'; };
            }
            """;

    private static final List<String> KEEPING = List.of("t::File", "t::Server", "t::Cloud", "t::Billed");

    private static final String TRADES = "TRADES( ID: Varchar(20)[1], QTY: BigInt ) pk=[ ID ];";

    private static ModelContext model(String ingests, String deploys, String history) {
        return Compiler.compileModel(CONNECTIONS + LAKE + "###Lakehouse\n" + ingests + "\nDeployment t::D { deploys: [ " + deploys
                + " ]; history: " + history + "; }");
    }

    private static String appended(String datasets) {
        return "Ingest t::Trades Delta<CSV> writeMode=AppendOnly [ " + datasets + " ]";
    }

    private static String snapshots(String datasets) {
        return "Ingest t::Trades Snapshot<CSV> writeMode=BatchMilestoned [ " + datasets + " ]";
    }

    private static String deltas(String datasets) {
        return "Ingest t::Trades Delta<CSV> deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y'])"
                + " writeMode=BatchMilestoned [ " + datasets + " ]";
    }

    private static List<String> problems(String ingest, String history) {
        return DeploymentPlanner.validate(model(ingest, "t::Trades", history), "t::D");
    }

    private static void refused(String ingest, String history, String words) {
        List<String> problems = problems(ingest, history);
        assertTrue(problems.stream().anyMatch(p -> p.contains(words)), words + " in: " + problems);
    }

    @Test
    void aHistoryTargetKeepsEveryRowOnADatabaseThatOutlastsItsProgram() {
        String trades = appended(TRADES);
        for (String on : KEEPING) {
            assertEquals(List.of(), problems(trades, on));
            assertEquals(List.of(), problems(trades, on + " keep [ appended: all, milestoned: versions ]"));
        }
        for (String on : List.of("t::InMemory", "t::NamedInMemory", "t::NoPath")) {
            refused(trades, on, "history target " + on + " is a database in the memory of the program that opens it");
        }
        refused(trades, "t::H2", "history target t::H2 is a H2 connection, on which lite keeps no history yet");
        refused(trades, "t::Nowhere", "history target t::Nowhere is no connection the model declares");
        for (String keep : List.of("appended: LastRows(10)", "milestoned: current", "appended: versions", "TRADES: all")) {
            refused(trades, "t::File keep [ " + keep + " ]", "history target keeps "
                    + keep.substring(0, keep.indexOf(':')) + " by a rule of its own");
        }
    }

    /** A Snowflake target may keep its tables as Iceberg ones, and no other database's: a deploy makes each table a load keeps
     *  so, its batches' record among them, and what a load keeps to itself is not. */
    @Test
    void whoKeepsIcebergTables() {
        String open = " as Iceberg";
        for (String on : List.of("t::File", "t::Server", "t::Billed", "t::Bricks")) {
            assertTrue(problems(appended(TRADES), on + open).stream().anyMatch(p -> p.contains("history target " + on
                    + " says as Iceberg, and is a ") && p.endsWith("lite keeps Iceberg tables on Snowflake alone so far")),
                    problems(appended(TRADES), on + open).toString());
        }
        String dated = "TRADES( ID: Varchar(20)[1], QTY: SmallInt, SEEN: Timestamp, UNTIL: DateTime, DOC: Variant ) pk=[ ID ];";
        assertEquals(List.of(), problems(appended(dated), "t::Cloud" + open));
        String made = "(ID VARCHAR NOT NULL, QTY INTEGER NULL, SEEN TIMESTAMP_NTZ(9) NULL, UNTIL TIMESTAMP_NTZ(6) NULL, DOC VARIANT"
                + " NULL, LAKE_IN_ID BIGINT NOT NULL, LAKE_OUT_ID BIGINT NOT NULL) CATALOG = 'SNOWFLAKE' ICEBERG_VERSION = 3";
        String kept = statements(AccessPointPlanner.deploy(model(appended(dated), "t::Trades", "t::Cloud" + open), "t::D")).replace(
                "\"", "");
        assertTrue(kept.contains("Create Iceberg Table if not exists TRADES" + made), kept);
        assertEquals(2, times("Create Iceberg Table ", kept), kept);
        assertTrue(kept.contains("Create Iceberg Table if not exists BATCH_METADATA("), kept);
        assertTrue(!statements(load(model(appended(dated), "t::Trades", "t::Cloud" + open), "a", Set.of())).contains("Iceberg"));
        assertTrue(!statements(AccessPointPlanner.deploy(model(appended(dated), "t::Trades", "t::Cloud"), "t::D")).contains(
                "Iceberg"));
    }

    /** A DuckDB target keeps its tables in a catalog it names, and no other database's does: each table is made before a
     *  deploy's transaction, by a commit of its own, the ingest's own lock and record among them, once each that is there is
     *  held to the model; and each plan says where the catalog is and what signs in, by names alone. */
    @Test
    void whoKeepsTablesInACatalog() {
        String in = " as Iceberg(catalog=t::Lake, namespace='trades')";
        String dated = "TRADES( ID: Varchar(20)[1], QTY: SmallInt, SEEN: Timestamp, DOC: Variant ) pk=[ ID ];";
        assertEquals(List.of(), problems(snapshots(dated), "t::File" + in));
        for (String on : List.of("t::Server", "t::Billed", "t::Bricks")) {
            refused(snapshots(TRADES), on + in, "history target " + on + " says as Iceberg(catalog=t::Lake), and is a ");
        }
        refused(snapshots(TRADES), "t::Cloud" + in, "it keeps Iceberg tables in its own catalog (as Iceberg, with no catalog"
                + " named)");
        refused(snapshots(TRADES), "t::File" + in.replace("Lake", "Cloud"), "t::Cloud is a Snowflake connection: its catalog takes"
                + " one table in a commit from a program outside it");
        refused(snapshots(TRADES), "t::File" + in.replace("Lake", "Server"), "t::Server is a Postgres connection, and no catalog"
                + " of tables (type: Iceberg)");
        refused(snapshots(TRADES), "t::File" + in.replace("Lake", "Nowhere"), "t::Nowhere is no connection the model declares");
        refused(snapshots(TRADES), "t::InMemory" + in, "is a database in the memory of the program that opens it");

        ModelContext lake = model(snapshots(dated), "t::Trades", "t::File" + in);
        ExecutionPlan.Sequence makes = (ExecutionPlan.Sequence) AccessPointPlanner.deploy(lake, "t::D").root();
        ExecutionPlan plan = load(lake, "a", Set.of());
        ExecutionPlan.Sequence steps = (ExecutionPlan.Sequence) plan.root();
        assertEquals(List.of(), steps.first());
        String at = "\"desk's at catalog.test:8181\".\"trades\".";
        String made = "CREATE TABLE IF NOT EXISTS " + at;
        String grow = "ALTER TABLE " + at + "\"trades\" ADD COLUMN IF NOT EXISTS ";
        assertEquals(List.of("CREATE OR REPLACE TEMPORARY TABLE __made", "SET VARIABLE legend_lite_asks = CASE WHEN EXISTS ",
                "FROM query", "Drop table if exists __made;", "SET VARIABLE legend_lite_asks = CASE WHEN EXISTS ", "FROM query",
                "Create Schema if not exists \"desk's at catalog.test:8181\".\"trades\";", made + "\"batch_lock_t__trades\"",
                made + "\"batch_metadata_t__trades\"", made + "\"trades\"", grow + "QTY INTEGER; " + grow + "SEEN TIMESTAMP; " + grow
                        + "DOC VARCHAR;"), makes.first().stream().map(e -> e.sql().statement().replaceAll("(?s)\\(.*", "")).toList());
        String trades = makes.first().stream().map(e -> e.sql().statement()).filter(s -> s.startsWith(made + "\"trades\""))
                .findFirst().orElseThrow();
        assertEquals(made + "\"trades\"(ID VARCHAR(20) NOT NULL, QTY INTEGER, SEEN TIMESTAMP, DOC VARCHAR,"
                + " LAKE_DIGEST VARCHAR(64) NOT NULL, LAKE_IN_ID BIGINT NOT NULL, LAKE_OUT_ID BIGINT NOT NULL)"
                + " WITH ('format-version' = '2');", trades);
        String sent = statements(plan);
        assertTrue(!sent.contains("CREATE TABLE") && sent.contains("INSERT INTO " + at + "\"trades\""), sent);

        String json = com.legend.executionplan.PlanJson.write(plan);
        assertEquals(plan, com.legend.executionplan.PlanJson.read(json));
        assertTrue(json.contains("\"catalogs\":[{\"name\":\"desk's at catalog.test:8181\"") && json.contains("LAKE_SECRET"), json);
        assertTrue(!sent.contains("LAKE_SECRET") && makes.first().stream().noneMatch(e -> e.sql().statement().contains(
                "LAKE_SECRET")), "a statement signs in");

        Connection.Catalog its = ((ExecutionPlan.Database.Declared) ((ExecutionPlan.Check) steps.steps().getFirst()).sql()
                .target().database()).connection().catalogs().getFirst();
        String secret = "CREATE OR REPLACE TEMPORARY SECRET \"desk's at catalog.test:8181\" (TYPE iceberg, ";
        assertEquals(List.of(new Connection.SignIn(secret + "CLIENT_ID ?, CLIENT_SECRET ?, OAUTH2_SERVER_URI"
                + " 'https://catalog.test:8181/api/catalog/v1/oauth/tokens', OAUTH2_SCOPE 'PRINCIPAL_ROLE:ALL')", List.of(
                        Connection.SignIn.Value.id, Connection.SignIn.Value.secret)), new Connection.SignIn(secret + "TOKEN ?)",
                                List.of(Connection.SignIn.Value.token))), its.signsIn());
        assertEquals("ATTACH OR REPLACE 'desk''s' AS \"desk's at catalog.test:8181\" (TYPE iceberg, SECRET"
                + " \"desk's at catalog.test:8181\", ENDPOINT 'https://catalog.test:8181/api/catalog',"
                + " REMOVE_FILES_ON_DELETE false)", its.attach());
    }

    /** A question over several tables of a catalog asks for the last batch of each ingest first, a view's before those of
     *  what the view reads, and reads each table as of it; one of a single table, or of a database's own, asks for none. */
    @Test
    void aQuestionOfACatalogsTablesAsksForTheirLastBatchesFirst() {
        String ingests = snapshots(TRADES) + "\nIngest t::Prices Delta<CSV> writeMode=AppendOnly [ PRICES( ID: Varchar(20)[1],"
                + " AT: BigInt ) pk=[ ID ]; ]\nIngest t::Views [ NEWEST( |#I{t::Trades.TRADES}#->latest()->select(~[ID]) ) pk=[ ID ]"
                + " writeMode=BatchMilestoned; ]";
        String deploys = "t::Trades, t::Prices, t::Views";
        ModelContext lake = model(ingests, deploys, "t::File as Iceberg(catalog=t::Lake, namespace='desk')");
        String joined = "->latest()->select(~[ID])->join(#I{%s}#->latest()->select(~[ID])->rename(~ID, ~ON), JoinKind.INNER,"
                + " {a, b|$a.ID == $b.ON})";
        String both = "|#I{t::Trades.TRADES}#" + joined.formatted("t::Views.NEWEST");
        ExecutionPlan plan = Compiler.query(lake, both).executionPlan("t::D");
        ExecutionPlan.Sql sent = ((ExecutionPlan.TdsResult) plan.root()).sql();
        String of = "SET VARIABLE lite_asked_%d = (SELECT l.batch_id AS batch_id FROM \"desk's at catalog.test:8181\".\"desk\"."
                + "\"batch_lock_t__%s\" AS l WHERE l.ingest = 't::%s')";
        assertEquals(List.of(of.formatted(1, "views", "Views"), of.formatted(2, "trades", "Trades")), sent.before().stream().map(
                s -> s.replaceAll("\\s+", " ")).toList());
        assertTrue(sent.statement().contains("getvariable('lite_asked_1')") && sent.statement().contains(
                "getvariable('lite_asked_2')"), sent.statement());
        assertEquals(plan, com.legend.executionplan.PlanJson.read(com.legend.executionplan.PlanJson.write(plan)));

        String twoSources = "|#I{t::Prices.PRICES}#->select(~[ID])->join(#I{t::Trades.TRADES}#->latest()->select(~[ID])"
                + "->rename(~ID, ~ON), JoinKind.INNER, {a, b|$a.ID == $b.ON})";
        assertEquals(2, before(lake, twoSources));
        assertEquals(1, before(lake, "|#I{t::Trades.TRADES}#->latest()->select(~[ID])->join(#I{t::Trades.TRADES|metadata}#"
                + "->select(~[batch_status]), JoinKind.INNER, {a, b|true})"));
        assertEquals(0, before(lake, "|#I{t::Trades.TRADES}#" + joined.formatted("t::Trades.TRADES")));
        assertEquals(0, before(model(ingests, deploys, "t::File"), both));
    }

    /** A deployed view of several tables of a catalog has the same lookups in its own text, and nothing a session has set;
     *  one of a single table, or of a database's own, has none. */
    @Test
    void aDeployedViewOfACatalogsTablesLooksTheirLastBatchesUp() {
        String ingests = snapshots(TRADES) + "\nIngest t::Prices Delta<CSV> writeMode=AppendOnly [ PRICES( ID: Varchar(20)[1],"
                + " AT: BigInt ) pk=[ ID ]; ]";
        String points = "\n###DataProduct\nDataProduct t::Desk { title: 'Desk' accessPoints: [ tables ('Tables') ["
                + " one: LH(|#I{t::Trades.TRADES}#->latest()->select(~[ID])), several: LH("
                + "|#I{t::Trades.TRADES}#->latest()->select(~[ID])->join(#I{t::Prices.PRICES}#->select(~[ID, AT])->rename(~ID, ~ON), JoinKind.INNER,"
                + " {a, b|$a.ID == $b.ON})) ] ] }\n###Lakehouse\n";
        String deploys = "t::Trades, t::Prices, t::Desk";
        ModelContext lake = model(ingests + points, deploys, "t::File as Iceberg(catalog=t::Lake, namespace='desk')");
        String several = view(lake, "several");
        for (String ingest : List.of("Trades", "Prices")) {
            String lookup = "(SELECT l.batch_id AS batch_id FROM \"desk's at catalog.test:8181\".\"desk\".\"batch_lock_t__"
                    + ingest.toLowerCase(java.util.Locale.ROOT) + "\" AS l WHERE l.ingest = 't::" + ingest + "')";
            assertTrue(several.contains(lookup), lookup + " in: " + several);
        }
        assertTrue(!several.contains("getvariable"), several);
        assertTrue(!view(lake, "one").contains("batch_lock"), view(lake, "one"));
        assertTrue(!view(model(ingests + points, deploys, "t::File"), "several").contains("batch_lock"));
    }

    /** The text of the view that the deployment t::D makes of the access point {@code point}. */
    private static String view(ModelContext ctx, String point) {
        return ((ExecutionPlan.Sequence) AccessPointPlanner.deploy(ctx, "t::D").root()).steps().stream().map(step ->
                step instanceof ExecutionPlan.Effect e ? e.sql().statement().replaceAll("\\s+", " ") : "").filter(s -> s.startsWith(
                        "CREATE OR REPLACE VIEW t__Desk." + point)).findFirst().orElseThrow();
    }

    private static int before(ModelContext ctx, String question) {
        return ((ExecutionPlan.TdsResult) Compiler.query(ctx, question).executionPlan("t::D").root()).sql().before().size();
    }

    /** A key's text is another's only where the two are one key: one name in either case, and in either order. */
    @Test
    void noTwoKeysHaveOneText() {
        List<List<String>> keys = List.of(List.of("a", "b"), List.of("a, b"), List.of("a\", \"b"), List.of("a\"", "b"), List.of(
                "a", "\"b"), List.of("a", "b "), List.of("a"), List.of("\"a\""), List.of("$a"), List.of("/a"), List.of("a,b"));
        Set<String> texts = new java.util.HashSet<>();
        for (List<String> key : keys) {
            assertTrue(texts.add(keyText(key)), key + " is " + keyText(key));
        }
        assertEquals("\"a\", \"b\"", keyText(List.of("B", "a")));
        assertEquals("\"a\"\", \"\"b\"", keyText(List.of("a\", \"b")));
    }

    private static String keyText(List<String> names) {
        return HistoryPlanner.Batch.keyText(names.stream().map(n -> new com.legend.sql.SqlDdl.Column(n, true,
                new com.legend.sql.SqlDdl.ColumnType.Plain(com.legend.sql.SqlDdl.ColumnType.Kind.VARCHAR), true, true)).toList());
    }

    /** A view keeps in nanoseconds the times it reads from a column kept so, whatever it does with them and through another
     *  view, and every other time, its rows' own dates among them, in the years a {@code DateTime} has. */
    @Test
    void aViewsTimesAreKeptAsWhatTheyAreReadFrom() {
        String ingests = appended("TRADES( ID: Varchar(20)[1], SEEN: Timestamp, UNTIL: DateTime ) pk=[ ID ];") + """

                Ingest t::Views
                [
                  NEWEST( |#I{t::Views.EACH}#->latest()->groupBy(~[ID], ~[LAST: r|$r.AT:y|$y->max(), ENDS: r|$r.UNTIL:y|$y->max()]) )
                    pk=[ ID ] writeMode=BatchMilestoned;
                  EACH( |#I{t::Trades.TRADES}#->join(#I{t::Trades.TRADES}#->select(~[ID, SEEN])->rename(~ID, ~TOLD)->rename(~SEEN, ~ALSO),
                      JoinKind.LEFT, {a, b|$a.ID == $b.TOLD && $a.UNTIL == $b.ALSO})->extend(~[AT: r|if($r.ALSO->isEmpty(), |$r.SEEN, |$r.ALSO->toOne()->adjust(1, DurationUnit.DAYS))])
                      ->select(~[ID, AT, UNTIL]) ) pk=[ ID ] writeMode=BatchMilestoned;
                  DATED( |#I{t::Trades.TRADES}#->select(~[ID, SEEN]) )
                    pk=[ ID ] businessTemporalField=SEEN writeMode=BatchMilestonedBusinessTemporal;
                  CHOSEN( |#I{t::Trades.TRADES}#->extend(over(~ID, ~SEEN->ascending()), ~[NEXT: {p,w,r|$p->lead($r).UNTIL}, SOON: {p,w,r|$p->lead($r).SEEN}])
                      ->extend(~[EITHER: r|if($r.SEEN->isEmpty(), |$r.UNTIL, |%9999-12-31T00:00:00),
                        LATER: r|[$r.SEEN->toOne(), $r.UNTIL->toOne()]->max(), KEPT: r|[$r.UNTIL->toOne(), %2026-01-01T00:00:00]->filter(t|$t != $r.SEEN)->max()]) )
                    pk=[ ID ] writeMode=BatchMilestoned;
                  LISTED( |#I{t::Trades.TRADES}#->extend(~[TOP: r|OF->sort(~UNTIL->descending())->map(x|$x.SEEN->toOne())->first(),
                      LOW: r|OF->map(x|$x.SEEN->toOne())->sort()->first(), NOT: r|OF->map(x|$x.SEEN->toOne())->filter(t|$t != $r.UNTIL)->max(),
                      ANY: r|OF->map(x|$x.SEEN->toOne())->concatenate([$r.UNTIL->toOne()])->max(),
                      ENDS: r|OF->sort(~SEEN->descending())->map(x|$x.UNTIL->toOne())->first(), SAID: r|$r.SEEN->toOne()->toString()])
                      ->select(~[ID, TOP, LOW, NOT, ANY, ENDS, SAID]) ) pk=[ ID ] writeMode=BatchMilestoned;
                  TURNED( |#I{t::Trades.TRADES}#->extend(~[K: r|if($r.ID == 'a', |'k', |'l'), DAY: r|if($r.ID->toOne() == 'a', |$r.UNTIL->toOne(),
                      |$r.SEEN->toOne()->datePart())])->select(~[ID, K, SEEN, UNTIL, DAY])->pivot(~K, ~[P: r|$r.SEEN:y|$y->max(), Q: r|$r.UNTIL:y|$y->max(),
                      D: r|$r.DAY:y|$y->max()])->cast(@Relation<(ID:String, 'k__|__P':DateTime, 'k__|__Q':DateTime, 'k__|__D':DateTime)>)
                      ->select(~[ID, 'k__|__P', 'k__|__Q', 'k__|__D'])->distinct()->rename(~'k__|__P', ~P)->rename(~'k__|__Q', ~Q)
                      ->rename(~'k__|__D', ~D) ) pk=[ ID ] writeMode=BatchMilestoned;
                  TWICE( |#I{t::Trades.TRADES}#->extend(~[K: r|if($r.ID == 'a', |'k', |'l'), L: r|'m'])->select(~[ID, K, L, SEEN, UNTIL])
                      ->pivot(~[K, L], ~[P: r|$r.SEEN:y|$y->max(), Q: r|$r.UNTIL:y|$y->max()])
                      ->cast(@Relation<(ID:String, 'k__|__m__|__P':DateTime, 'k__|__m__|__Q':DateTime)>)
                      ->rename(~'k__|__m__|__P', ~P)->rename(~'k__|__m__|__Q', ~Q)->select(~[ID, P, Q]) ) pk=[ ID ] writeMode=BatchMilestoned;
                ]""".replace("OF->", "#I{t::Trades.TRADES}#->filter(t|$t.ID == $r.ID)->");
        ModelContext iceberg = model(ingests, "t::Trades, t::Views", "t::Cloud as Iceberg");
        HistoryPlanner.refresh(iceberg, "t::D", "t::Views", Set.of());
        String kept = statements(AccessPointPlanner.deploy(iceberg, "t::D")).replace("\"", "");
        for (String table : List.of("EACH(ID VARCHAR NOT NULL, AT TIMESTAMP_NTZ(9) NULL, UNTIL TIMESTAMP_NTZ(6) NULL, ",
                "NEWEST(ID VARCHAR NOT NULL, LAST TIMESTAMP_NTZ(9) NULL, ENDS TIMESTAMP_NTZ(6) NULL, ",
                "DATED(ID VARCHAR NOT NULL, SEEN TIMESTAMP_NTZ(6)",
                "CHOSEN(ID VARCHAR NOT NULL, SEEN TIMESTAMP_NTZ(9) NULL, UNTIL TIMESTAMP_NTZ(6) NULL, NEXT TIMESTAMP_NTZ(6) NULL,"
                        + " SOON TIMESTAMP_NTZ(9) NULL, EITHER TIMESTAMP_NTZ(6) NULL, LATER TIMESTAMP_NTZ(9) NOT NULL, KEPT TIMESTAMP_NTZ(6) NULL, ",
                "LISTED(ID VARCHAR NOT NULL, TOP TIMESTAMP_NTZ(9) NULL, LOW TIMESTAMP_NTZ(9) NULL, NOT TIMESTAMP_NTZ(9) NULL,"
                        + " ANY TIMESTAMP_NTZ(9) NULL, ENDS TIMESTAMP_NTZ(6) NULL, SAID VARCHAR ",
                "TURNED(ID VARCHAR NOT NULL, P TIMESTAMP_NTZ(9) NULL, Q TIMESTAMP_NTZ(6) NULL, D TIMESTAMP_NTZ(6) NULL, ",
                "TWICE(ID VARCHAR NOT NULL, P TIMESTAMP_NTZ(9) NULL, Q TIMESTAMP_NTZ(6) NULL, ")) {
            assertTrue(kept.contains("Create Iceberg Table if not exists " + table), table + " in: " + kept.replaceAll("(?s)(Create Iceberg Table[^=]*)|.", "$1"));
        }
    }

    /** Rows that say the dates they hold for: on DuckDB, Postgres and Snowflake. */
    @Test
    void whoKeepsBusinessDates() {
        String dated = "Ingest t::Trades Delta<CSV> businessTemporalField=AS_OF writeMode=BatchMilestonedBusinessTemporal"
                + " [ TRADES( ID: Varchar(20)[1], AS_OF: StrictDate[1], QTY: BigInt ) pk=[ ID ]; ]";
        for (String on : List.of("t::File", "t::Server", "t::Cloud")) {
            for (String read : List.of("Delta", "Snapshot", "TemporalSnapshot")) {
                assertEquals(List.of(), problems(dated.replace("Delta", read), on));
            }
        }
        for (String on : List.of("t::File", "t::Cloud")) {
            assertEquals(List.of(new DeploymentPlanner.Table("t::Trades", "TRADES", false, false, true, List.of("t::D"), null)),
                    DeploymentPlanner.tables(model(dated, "t::Trades", on)), on);
        }
        refused(dated, "t::Bricks", "keeps business dates, which lite does not land on a Databricks database");
        List<String> billed = problems(dated, "t::Billed");
        assertTrue(billed.stream().anyMatch(p -> p.endsWith("which lite does not land on a BigQuery database")), billed.toString());
        String view = appended("TRADES( ID: Varchar(20)[1], AS_OF: StrictDate[1] );") + "\nIngest t::Views"
                + " [ V( |#I{t::Trades.TRADES}# ) pk=[ ID ] businessTemporalField=AS_OF writeMode=BatchMilestonedBusinessTemporal; ]";
        for (String on : List.of("t::File", "t::Server", "t::Cloud")) {
            assertEquals(List.of(), DeploymentPlanner.validate(model(view, "t::Trades, t::Views", on), "t::D"), on);
            assertTrue(DeploymentPlanner.tables(model(view, "t::Trades, t::Views", on)).contains(new DeploymentPlanner.Table(
                    "t::Views", "V", false, true, true, List.of("t::D"), null)), on);
        }
        for (String on : List.of("t::Bricks", "t::Billed")) {
            List<String> not = DeploymentPlanner.validate(model(view, "t::Trades, t::Views", on), "t::D");
            assertTrue(not.stream().anyMatch(p -> p.contains("V") && p.contains("keeps business dates, which lite does not land")),
                    not.toString());
        }
        // a key has one row at most on any one day, whatever its partition
        String outside = "is partitioned by [P] (ingestPartitionColumns), which its key [ID] does not hold";
        for (String read : List.of("Delta", "Snapshot", "TemporalSnapshot")) {
            refused(dated.replace("Delta", read).replace("QTY: BigInt", "P: Varchar(8)[1]").replace("pk=[ ID ]",
                    "pk=[ ID ] ingestPartitionColumns=[ P ]"), "t::File", outside);
        }
        List<String> said = DeploymentPlanner.validate(model(view.replace("AS_OF: StrictDate[1]", "AS_OF: StrictDate[1], P:"
                + " Varchar(8)[1]").replace("pk=[ ID ] businessTemporalField", "pk=[ ID ] ingestPartitionColumns=[ P ]"
                        + " businessTemporalField"), "t::Trades, t::Views", "t::File"), "t::D");
        assertTrue(said.stream().anyMatch(p -> p.contains("t::Views.V " + outside)), said.toString());
        // a view's rows are none of the ingest's files, however those are read
        assertEquals(List.of(), problems("Ingest t::Trades Snapshot<CSV> writeMode=BatchMilestoned [ TRADES( ID: Varchar(20)[1],"
                + " AS_OF: StrictDate[1], TILL: StrictDate ) pk=[ ID ]; V( |#I{t::Trades.TRADES}#->latest()->select(~[ID, AS_OF,"
                + " TILL]) ) pk=[ ID ] temporalPassThrough=TemporalPassThrough(lakeFrom='AS_OF', lakeThru='TILL')"
                + " writeMode=BatchMilestonedBusinessTemporal; ]", "t::File"));
        String version = "preprocessors=[ TakeMaxVersionFieldRecord(versionField='V', requireIncreasingVersion=true) ]";
        refused(dated.replace("QTY: BigInt", "V: BigInt[1]").replace("pk=[ ID ]", "pk=[ ID ] " + version), "t::File",
                "lite does not compare a version with those kept of a day yet");
    }

    @Test
    void whatNoHistoryTargetLandsYetIsRefusedByName() {
        String only = "is not one a history target lands so far: CSV, Parquet or JSON files (Delta<CSV>, Snapshot<Parquet>),"
                + " appended or milestoned (writeMode=AppendOnly, writeMode=BatchMilestoned), with its columns written out";
        refused(appended(TRADES).replace("<CSV>", "<Avro>"), "t::File", only);
        refused(snapshots(TRADES).replace("<CSV>", "<Avro>"), "t::File", only);
        for (String ingest : List.of(appended(TRADES), snapshots(TRADES))) {
            refused(ingest.replaceFirst("writeMode=\\w+", ""), "t::File", only);
        }
        refused(appended(TRADES).replace("Delta<CSV>", "Snapshot<CSV>"), "t::File",
                "a snapshot keeps its history in a dataset declared BatchMilestoned");
        String partitioned = TRADES.replace(";", " ingestPartitionColumns=[ QTY ];");
        for (String ingest : List.of(snapshots(partitioned), deltas(partitioned))) {
            refused(ingest, "t::File", "is partitioned by [QTY] (ingestPartitionColumns), which its key [ID] does not hold: a"
                    + " key could be current in two partitions at once (add it to pk)");
            for (String on : KEEPING) {
                assertEquals(List.of(), problems(ingest.replace("[ ID ]", "[ ID, QTY ]"), on));
            }
        }
        for (String on : KEEPING) {
            // a batch that is appended ends no row, whatever its partitions
            assertEquals(List.of(), problems(appended(partitioned), on));
        }
        for (String added : List.of("lake_in_id", "LAKE_OUT_ID")) {
            refused(appended(TRADES.replace("QTY", added)), "t::File",
                    "declares the column " + added + ", which its history adds");
            refused(deltas(TRADES).replace("GONE", added), "t::File",
                    "declares the column " + added + ", which its history adds");
        }
        for (String on : KEEPING) {
            refused(deltas(TRADES.replace("QTY", "'Gone'")), on, "has no column 'GONE', the field its ingest's delete indicator"
                    + " reads, but Gone, the same name to a database: write the field as the column is");
            assertEquals(List.of(), problems(deltas(TRADES.replace("QTY", "GONE")), on));
        }
        refused(appended(TRADES.replace("TRADES", "BATCH_DATES")), "t::File", "is named as a table of lite's own");
        for (String group : List.of("", " datasetGroup=main")) {
            refused(appended(TRADES.replace("TRADES", "BATCH_LOCK")).replace(" [", group + " ["), "t::File",
                    "is named as a table of lite's own");
            assertEquals(List.of("the deployment t::D keeps the datasets t::Trades.TRADES and t::Again.Trades in one"
                    + " table: put one in a dataset group of its own (datasetGroup=...)"), DeploymentPlanner.validate(model(
                            appended(TRADES) + "\n" + appended(TRADES).replace("t::Trades", "t::Again").replace("TRADES",
                                    "Trades").replace(" [", group + " ["), "t::Trades, t::Again", "t::File"), "t::D"));
        }
        assertEquals(List.of(), problems(appended(TRADES).replace(" [", " datasetGroup=main ["), "t::Server"));
        for (String ingest : List.of(appended(TRADES.replace("TRADES", "'" + "A".repeat(62) + "é'")),
                appended(TRADES.replace("QTY", "A".repeat(64))), deltas(TRADES).replace("GONE", "A".repeat(64)),
                appended(TRADES).replace(" [", " datasetGroup=" + "A".repeat(64) + " ["))) {
            refused(ingest, "t::Server", ", of which a Postgres database keeps the first 63 bytes");
            assertEquals(List.of(), problems(ingest, "t::File"));
        }
        assertEquals(List.of(), problems(appended(TRADES.replace("TRADES", "A".repeat(63))), "t::Server"));
    }

    /** What an ingest says of its files' dates and times that lite cannot follow, on each database alike, and what it can. */
    @Test
    void whatAFormatOfDatesCannotSayIsRefusedByName() {
        String trades = appended("TRADES( ID: BigInt, DAY: StrictDate, AT: Timestamp );");
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("dateFormat='dd/MM/yy'", "its dateFormat 'dd/MM/yy' says 'yy', and lite reads yyyy, MM, M, MMM, MMMM, dd,");
        refused.put("timestampFormat='yyyy-MM-dd HH:mm:ssXXX'", "says 'XXX', and lite reads");
        refused.put("timestampFormat='yyyy-MM-dd HH:mm:ss.SS'", "says 'SS', and lite reads");
        refused.put("dateFormat='yyyy年'", "says '年', and lite reads");
        refused.put("dateFormat='yyyy-MM'", "says no day");
        refused.put("dateFormat=''", "says no year");
        refused.put("dateFormat='MM/MMM/yyyy'", "says its month twice");
        refused.put("dateFormat='yyyy-MM-dd HH'", "says a time of day, and a StrictDate has none");
        refused.put("timestampFormat='yyyy-MM-dd hh:mm'", "an hour of twelve (h, hh) and its half of the day (a) together");
        refused.put("timestampFormat='yyyy-MM-dd HH:mm a'", "an hour of twelve (h, hh) and its half of the day (a) together");
        refused.put("timestampFormat='yyyy-MM-dd HH.ss'", "says a second and no minute");
        refused.put("dateFormat='dMyyyy'", "one text could be two dates");
        refused.put("dateFormat='yyyy-MM-dd\\'1\\''", "has a quote that is not closed, or holds more than letters");
        refused.put("timestampFormat='yyyy-MM-dd\\'T'", "has a quote that is not closed, or holds more than letters");
        refused.put("timeZone='EST'", "its timeZone 'EST' is neither UTC nor a region's name");
        refused.put("timeZone='+01:00'", "its timeZone '+01:00' is neither UTC nor a region's name");
        refused.put("columnOverrides=[ColumnOverride(column='day')]", "name the column day, which no dataset has");
        refused.put("columnOverrides=[ColumnOverride(column='DAY'), ColumnOverride(column='DAY')]", "the column DAY twice");
        refused.put("columnOverrides=[ColumnOverride(column='AT', dateFormat='yyyy-MM-dd')]", "it holds no StrictDate");
        refused.put("columnOverrides=[ColumnOverride(column='DAY', timeZone='UTC')]", "it holds no Timestamp");
        refused.put("columnOverrides=[ColumnOverride(column='DAY', dateFormat='yy')]", "its dateFormat 'yy' says 'yy'");
        refused.forEach((said, words) -> {
            for (String on : KEEPING) {
                refused(trades.replace("CSV", "CSV(" + said + ")"), on, words);
            }
        });
        for (String said : List.of("dateFormat='yyyyMMdd'", "dateFormat='MMMM d, yyyy'", "dateFormat='d MMM_yyyy'",
                "timestampFormat='yyyy-MM-dd'", "timestampFormat='yyyyMMdd\\'T\\'HHmmssSSS'", "timeZone='Europe/London'",
                "timestampFormat='M/d/yyyy h:mm a'", "timestampFormat='dd.MM.yyyy H:mm:ss.SSSSSS', timeZone='UTC'",
                "columnOverrides=[ColumnOverride(column='ID'), ColumnOverride(column='AT', timeZone='Asia/Tokyo')]")) {
            assertEquals(List.of(), problems(trades.replace("CSV", "CSV(" + said + ")"), "t::Server"), said);
        }
        // a time of nine digits lands where a column keeps them all, and is never cut
        for (String said : List.of("timestampFormat='yyyy-MM-dd HH:mm:ss.SSSSSSSSS'",
                "columnOverrides=[ColumnOverride(column='AT', timestampFormat='yyyy-MM-dd HH:mm:ss.SSSSSSSSS')]")) {
            String nine = trades.replace("CSV", "CSV(" + said + ")");
            assertEquals(List.of(), problems(nine, "t::Cloud"), said);
            for (String on : List.of("t::File", "t::Server")) {
                refused(nine, on, "says nine digits of a second, and its history target keeps six");
            }
        }
    }

    /** What a barrier may not be, by name: where the model is compiled, and where a refresh is planned; and a refresh told
     *  to ignore one that is not there. */
    @Test
    void aBarrierIsAFunctionOfTheBatchesItIsGiven() {
        String feeds = appended(TRADES) + "\nIngest t::Views%s [ V( |#I{t::Trades.TRADES}#->groupBy(~[ID], ~[N: x|$x.QTY :"
                + " y|$y->sum()]) ) pk=[ ID ] writeMode=BatchMilestoned; ]";
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("{latest | $latest->size()}", "the barrier of t::Views answers Integer, not one Boolean");
        refused.put("{latest | $latest->filter(r|$r.ready)->size() == 0}", "ready");
        refused.put("{| true}", "has a barrier of 0 parameters: it takes one, the newest batch of each ingest its views read");
        refused.put("{latest | $latest->filter(r|$r.ingest_completed_ts_utc < now())->size() == 0}",
                "the barrier of t::Views reads the clock");
        refused.put("{latest | $latest->filter(r|$r.batch_attributes->get('day')->to(@StrictDate) == today())->size() == 1}",
                "A day it waits for is one they say (attributes)");
        refused.put("{latest | #I{t::Trades.TRADES}#->size() == $latest->size()}", "reads the table 'TRADES' of t::Trades");
        refused.put("{latest | true}", "is not asked by one statement of the batches it is given");
        refused.forEach((barrier, words) -> {
            for (String on : List.of("t::File", "t::Server", "t::Cloud")) {
                String said = String.valueOf(assertThrows(RuntimeException.class, () -> HistoryPlanner.refresh(model(
                        feeds.formatted(" barrier=" + barrier), "t::Trades, t::Views", on), "t::D", "t::Views", Set.of()),
                        barrier).getMessage());
                assertTrue(said.contains(words), said);
            }
        });
        assertTrue(String.valueOf(assertThrows(RuntimeException.class, () -> model(appended(TRADES).replace(" [",
                " barrier={latest | $latest->size() == 1} ["), "t::Trades", "t::File")).getMessage()).contains(
                        "has a barrier, and no materialized view that waits for it"));
        assertEquals("a refresh of t::Views was told to ignore its barrier, and it has none",
                assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.refresh(model(feeds.formatted(""),
                        "t::Trades, t::Views", "t::File"), "t::D", "t::Views", Set.of(), null,
                        DeploymentCommand.AtItsBarrier.IGNORES)).getMessage());
        assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.refresh(model(
                appended(TRADES).replace(" [", " barrier={latest | $latest->size() == 0} [").replace("pk=[ ID ]; ]",
                        "pk=[ ID ]; V( |#I{t::Trades.TRADES}#->select(~[ID])->distinct() ) pk=[ ID ]"
                                + " writeMode=BatchMilestoned; ]"), "t::Trades", "t::File"), "t::D", "t::Trades", Set.of()))
                .getMessage()).contains("waits for no ingest: its views read none but their own"));
    }

    /** Whether a view that a refresh waits for has landed is asked by the batch the refresh holds, as its rows are read:
     *  another run may land it meanwhile. */
    @Test
    void aViewWaitedForIsAskedByTheBatchTheRefreshHolds() {
        String ingests = appended(TRADES) + "\nIngest t::Views autoTrigger=true barrier={latest | $latest->filter(r |"
                + " !$r.is_new)->size() == 0} [ FIRST( |#I{t::Trades.TRADES}#->select(~[ID, QTY]) ) pk=[ ID ]"
                + " writeMode=BatchMilestoned; ]\nIngest t::Next autoTrigger=true [ LAST("
                + " |#I{t::Views.FIRST}#->latest()->select(~[ID, QTY]) ) pk=[ ID ] writeMode=BatchMilestoned; ]";
        for (String on : List.of("t::File", "t::Server", "t::Cloud")) {
            String said = String.valueOf(HistoryPlanner.refresh(model(ingests, "t::Trades, t::Views, t::Next", on), "t::D",
                    "t::Next", Set.of(), null, DeploymentCommand.AtItsBarrier.WAITS).root());
            List<String> asked = java.util.regex.Pattern.compile("table_name\\W+= 'FIRST'.{0,60}",
                    java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL).matcher(said).results().map(
                            java.util.regex.MatchResult::group).toList();
            assertFalse(asked.isEmpty(), said);
            for (String a : asked) {
                assertTrue(a.toLowerCase(java.util.Locale.ROOT).matches("(?s).*and.*table_batch_id\\W+<=.*"), on + ": " + a);
            }
        }
    }

    /** What a batch says of itself is held to the class its ingest names, member by member, each refusal by its name; one
     *  document is one text, however its members are ordered; and an ingest that names no class takes none. */
    @Test
    void whatABatchSaysOfItselfIsOfItsIngestsClass() {
        String classes = """
                ###Pure
                Enum t::Session { OPEN, CLOSE }
                Class t::Source { system: String[1]; }
                Class t::Info
                {
                  day: StrictDate[1]; at: DateTime[0..1]; upTo: Date[0..1]; session: t::Session[0..1]; rows: Integer[0..1];
                  rate: Float[0..1]; fee: Decimal[0..1]; last: Boolean[0..1]; source: t::Source[0..1]; desks: String[*];
                  two: Integer[0..2]; time: StrictTime[0..1];
                }
                """;
        ModelContext ctx = model(classes + "###Lakehouse\n" + appended(TRADES).replace(" [", " batchAttributesType=t::Info ["),
                "t::Trades", "t::File");
        for (String fits : List.of("{'day': '2026-12-24'}", "{'day': '2026-12-24', 'at': null}",
                "{'at': '2026-12-24T17:30:00Z', 'day': '2026-12-24', 'upTo': '2026-12-24T17:30', 'session': 'CLOSE', 'rows': 7,"
                        + " 'rate': 1, 'fee': 0.10, 'last': true, 'source': {'system': 'x'}, 'desks': [], 'two': [1, 2]}")) {
            assertTrue(document(ctx, fits) != null, fits);
        }
        assertEquals("{\"day\":\"2026-12-24\",\"rows\":7}", document(ctx, "{'rows': 7, 'at': null, 'day': '2026-12-24'}").text());
        // one document is one text: whatever its members' order, in it or in its class, and however a value is written
        String one = "{'day': '2026-12-24', 'at': '2026-12-24T17:30:00Z', 'rate': 1.0, 'fee': 0.10, 'desks': []}";
        assertEquals("{\"at\":\"2026-12-24T17:30:00\",\"day\":\"2026-12-24\",\"fee\":0.1,\"rate\":1}", document(ctx, one)
                .text());
        ModelContext turned = model(classes.replace("day: StrictDate[1]; at: DateTime[0..1];", "at: DateTime[0..1]; day:"
                + " StrictDate[1];") + "###Lakehouse\n" + appended(TRADES).replace(" [", " batchAttributesType=t::Info ["),
                "t::Trades", "t::File");
        assertEquals(document(ctx, one), document(turned, "{'fee': 0.1, 'rate': 1, 'at': '2026-12-24T17:30',"
                + " 'day': '2026-12-24'}"));
        for (String[] number : new String[][] {{"100", "100"}, {"1e2", "100"}, {"0.0", "0"}, {"-2.50", "-2.5"}, {"1e19", "10000000000000000000"},
            {"12345678901234.56", "12345678901234.56"}}) {
            assertEquals("{\"day\":\"2026-12-24\",\"fee\":" + number[1] + "}", document(ctx, "{'day': '2026-12-24', 'fee': "
                    + number[0] + "}").text());
        }
        Map<String, String> refused = new LinkedHashMap<>();
        // what a database would not read back
        refused.put("{'day': '+12026-12-24'}", "which is no StrictDate");
        refused.put("{'day': '2026-12-24', 'at': '2026-12-24T17:30:00.123456789'}", "which is no DateTime");
        for (String more : List.of("1e400", "12345678901234567890", "12345678901234567.89", "123456789.123456789", "1e25",
                "1.5e-19")) {
            refused.put("{'day': '2026-12-24', 'fee': " + more + "}", "which is no Decimal a batch's record keeps (it has"
                    + " too many digits)");
        }
        refused.put("{}", "it says no day, which a t::Info always has");
        refused.put("{'day': null}", "it says no day, which a t::Info always has");
        refused.put("{'day': '2026-12-24', 'dya': 1}", "t::Info has no property dya (it has day, at, upTo, session,");
        refused.put("{'day': '24/12/2026'}", "day is \"24/12/2026\", which is no StrictDate (\"2026-12-24\")");
        refused.put("{'day': '2026-02-30'}", "day is \"2026-02-30\", which is no StrictDate");
        refused.put("{'day': 20261224}", "day is 20261224, which is no StrictDate");
        refused.put("{'day': '2026-12-24', 'at': '2026-12-24'}", "at is \"2026-12-24\", which is no DateTime");
        refused.put("{'day': '2026-12-24', 'session': 'NOON'}", "session is \"NOON\", which is no ");
        refused.put("{'day': '2026-12-24', 'rows': 1.5}", "rows is 1.5, which is no Integer");
        refused.put("{'day': '2026-12-24', 'rate': '1'}", "rate is \"1\", which is no Float");
        refused.put("{'day': '2026-12-24', 'last': 1}", "last is 1, which is no Boolean");
        refused.put("{'day': '2026-12-24', 'source': 'x'}", "source is \"x\", which is no t::Source");
        refused.put("{'day': '2026-12-24', 'source': {}}", "it says no source.system, which a t::Source always has");
        refused.put("{'day': '2026-12-24', 'desks': 'x'}", "desks is \"x\", which is no list of String");
        refused.put("{'day': '2026-12-24', 'two': [1, 2, 3]}", "two has 3 values, not 0 to 2");
        refused.put("{'day': '2026-12-24', 'time': '10:00:00'}", "time is of the type StrictTime, which no batch attribute is");
        refused.forEach((given, words) -> {
            String said = String.valueOf(assertThrows(IllegalArgumentException.class, () -> document(ctx, given), given)
                    .getMessage());
            assertTrue(said.startsWith("a load of t::Trades gives batch attributes that are no t::Info: ") && said.contains(
                    words), said);
        });
        assertEquals("a load of t::Trades gives its batch attributes, and the ingest names no class for them"
                + " (batchAttributesType=...)", assertThrows(IllegalArgumentException.class, () -> document(model(appended(
                        TRADES), "t::Trades", "t::File"), "{'day': '2026-12-24'}")).getMessage());
    }

    private static BatchDocument document(ModelContext ctx, String said) {
        return java.util.Objects.requireNonNull(BatchDocument.of(ctx, "t::Trades", com.legend.json.Json.parseObject(
                said.replace('\'', '"')), "a load"));
    }

    /** What an ingest says of its files' layout that lite cannot follow, on each database alike, what one database's reader
     *  cannot, and what all can. */
    @Test
    void whatAFormatOfALayoutCannotSayIsRefusedByName() {
        String trades = appended(TRADES);
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("fieldDelimiter='||'", "its fieldDelimiter \"||\" is not one ASCII character, a line's end aside");
        refused.put("fieldDelimiter=''", "its fieldDelimiter \"\" is not one ASCII character");
        refused.put("fieldDelimiter='¦'", "its fieldDelimiter \"¦\" is not one ASCII character");
        refused.put("fieldDelimiter='\\n'", "its fieldDelimiter \"\\n\" is not one ASCII character");
        refused.put("quoteCharacter='\"\"'", "its quoteCharacter \"\\\"\\\"\" is not one ASCII character");
        refused.put("escapeCharacter='\\\\'", "its escapeCharacter \"\\\\\" stands before a quote inside a value in quotes,"
                + " and it names no quoteCharacter");
        refused.put("fieldDelimiter=';', quoteCharacter=';'", "its fieldDelimiter \";\" is its quoteCharacter or its"
                + " escapeCharacter too");
        refused.put("quoteCharacter='\"', escapeCharacter=','", "its fieldDelimiter \",\" is its quoteCharacter or its"
                + " escapeCharacter too");
        refused.put("recordDelimiter='\\r\\n'", "its recordDelimiter \"\\r\\n\": lite reads lines that end in a new line");
        refused.put("recordDelimiter=';'", "its recordDelimiter \";\": lite reads lines that end in a new line");
        refused.put("replaceInvalidCharacters=true", "its replaceInvalidCharacters=true: a file with bytes that are no UTF-8"
                + " text is refused, and none of them is replaced");
        refused.put("parseHeader=true, headerRowsToSkipCount=2", "its parseHeader=true with headerRowsToSkipCount=2: which of"
                + " those lines names the columns is not public");
        refused.forEach((said, words) -> {
            for (String on : KEEPING) {
                refused(trades.replace("CSV", "CSV(" + said + ")"), on, words);
            }
        });
        for (String said : List.of("fieldDelimiter='|'", "fieldDelimiter='\\t', recordDelimiter='\\n'",
                "fieldDelimiter='\\u001f', headerRowsToSkipCount=0, parseHeader=false, replaceInvalidCharacters=false",
                "quoteCharacter='\"', escapeCharacter='\"'",
                "parseHeader=true", "parseHeader=true, headerRowsToSkipCount=1", "headerRowsToSkipCount=1")) {
            for (String on : KEEPING) {
                assertEquals(List.of(), problems(trades.replace("CSV", "CSV(" + said + ")"), on), said);
            }
        }
        String three = trades.replace("CSV", "CSV(headerRowsToSkipCount=3)");
        refused(three, "t::Server", "its headerRowsToSkipCount=3: a Postgres database's own reader leaves out 1 at most");
        String escaped = trades.replace("CSV", "CSV(quoteCharacter='\\'', escapeCharacter='\\\\')");
        refused(escaped, "t::Billed", "its escapeCharacter \"\\\\\": a BigQuery database's own reader reads none");
        for (String on : List.of("t::File", "t::Cloud")) {
            assertEquals(List.of(), problems(three, on));
            assertEquals(List.of(), problems(escaped, on));
        }
        assertEquals(List.of(), problems(three, "t::Billed"));
        assertEquals(List.of(), problems(escaped, "t::Server"));
    }

    /** What a format leaves out of its layout is legend-studio's own default, a format that says nothing among them: a
     *  comma, no line at the top that is no row, no header read, no quote. A layout is the same however it is said. */
    @Test
    void aFormatThatSaysNothingOfItsLayoutHasNoHeaderAndNoQuote() {
        Map<String, DatasetFile> files = Map.of("TRADES", file("a.csv", "a"));
        for (String on : KEEPING) {
            String plain = PlanJson.write(planned(model(snapshots(TRADES), "t::Trades", on), "t::D", "t::Trades",
                    files, Set.of(), null));
            assertTrue(plain.contains("\"format\":{\"_type\":\"csv\",\"delimiter\":\",\",\"header\":false}"), plain);
            assertEquals(plain, PlanJson.write(PlanJson.read(plain)));
            for (String said : List.of("CSV(fieldDelimiter=',')", "CSV(fieldDelimiter=',', recordDelimiter='\\n',"
                    + " headerRowsToSkipCount=0, parseHeader=false, replaceInvalidCharacters=false)")) {
                assertEquals(plain, PlanJson.write(planned(model(snapshots(TRADES).replace("CSV", said), "t::Trades",
                        on), "t::D", "t::Trades", files, Set.of(), null)), said);
            }
            String headed = PlanJson.write(planned(model(snapshots(TRADES).replace("CSV", "CSV(parseHeader=true,"
                    + " quoteCharacter='\"')"), "t::Trades", on), "t::D", "t::Trades", files, Set.of(), null));
            assertTrue(headed.contains("\"format\":{\"_type\":\"csv\",\"delimiter\":\",\",\"quote\":\"\\\"\",\"header\":true}"),
                    headed);
            assertEquals(headed, PlanJson.write(planned(model(snapshots(TRADES).replace("CSV", "CSV(fieldDelimiter=',',"
                    + " recordDelimiter='\\n', headerRowsToSkipCount=1, parseHeader=true, quoteCharacter='\"', escapeCharacter='\"')"),
                    "t::Trades", on), "t::D", "t::Trades", files, Set.of(), null)));
            String bars = PlanJson.write(planned(model(snapshots(TRADES).replace("CSV", "CSV(fieldDelimiter='|')"),
                    "t::Trades", on), "t::D", "t::Trades", files, Set.of(), null));
            assertTrue(bars.contains("\"format\":{\"_type\":\"csv\",\"delimiter\":\"|\",\"header\":false}"), bars);
            assertEquals(bars, PlanJson.write(PlanJson.read(bars)));
            if (on.equals("t::Billed")) {
                // its reader reads no escape character: whatAFormatOfALayoutCannotSayIsRefusedByName
                continue;
            }
            String escaped = PlanJson.write(planned(model(snapshots(TRADES).replace("CSV", "CSV(quoteCharacter='\\'',"
                    + " escapeCharacter='\\\\', headerRowsToSkipCount=1)"), "t::Trades", on), "t::D", "t::Trades", files, Set.of(),
                    null));
            assertTrue(escaped.contains("\"delimiter\":\",\",\"quote\":\"'\",\"escape\":\"\\\\\",\"header\":false,\"skipped\":1}"),
                    escaped);
            assertEquals(escaped, PlanJson.write(PlanJson.read(escaped)));
        }
    }

    /** The plan that lands one file for each dataset. */
    private static ExecutionPlan planned(ModelContext ctx, String deployment, String ingest, Map<String, DatasetFile> files,
            Set<String> mayBeEmpty, @com.legend.base.Nullable String request) {
        return HistoryPlanner.load(ctx, deployment, ingest, each(files), Map.of(), mayBeEmpty, request);
    }

    private static Map<String, List<DatasetFile>> each(Map<String, DatasetFile> files) {
        return files.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, f -> List.of(f.getValue())));
    }

    private static DatasetFile file(String name, String digest) {
        return handed(name, digest, DataRef.Csv.DEFAULT);
    }

    private static DatasetFile handed(String name, String digest, DataRef.Format format) {
        return new DatasetFile.Handed(new DataRef(DataRef.Namespace.HOST, name, digest.repeat(64), 1, format));
    }

    private static DatasetFile at(String address, String digest) {
        return DatasetFile.Located.of(address, digest, false);
    }

    /** A delivery is cleaned where its dataset's preprocessors can say how; what one cannot say is refused by name, by the
     *  model where it is the model's own, by the target where it is what lite does there. A view is no delivery, and one
     *  that names a cleaning setting is refused by name. */
    @Test
    void whatACleaningSettingCannotSayIsRefusedByName() {
        String versioned = "TRADES( ID: Varchar(20)[1], QTY: BigInt[1], NOTE: String, PX: Double[1], AT: Timestamp ) pk=[ ID ]";
        String highest = "TakeMaxVersionFieldRecord(versionField='QTY')";
        String every = " preprocessors=[ FilterOutExactDuplicateRecords, " + highest + ", TrimLeadingWhitespace,"
                + " TrimTrailingWhitespace ];";
        for (String on : List.of("t::File", "t::Server", "t::Cloud")) {
            for (String ingest : List.of(appended(versioned + every), snapshots(versioned + every), deltas(versioned + every),
                    deltas(versioned + every.replace("'QTY'", "'QTY', requireIncreasingVersion=true")))) {
                assertEquals(List.of(), problems(ingest, on), ingest);
            }
            String increasing = versioned + " preprocessors=[ " + highest.replace(")", ", requireIncreasingVersion=true)") + " ];";
            refused(appended(increasing), on, "says TakeMaxVersionFieldRecord with requireIncreasingVersion=true, which only an"
                    + " incremental dataset takes (Delta<...>, writeMode=BatchMilestoned): an appended one keeps every row");
            refused(snapshots(increasing), on, "which only an incremental dataset takes (Delta<...>,"
                    + " writeMode=BatchMilestoned): a snapshot is the whole set");
            refused(deltas(versioned + " preprocessors=[ TakeMaxVersionFieldRecord ];"), on, "says TakeMaxVersionFieldRecord"
                    + " and no versionField: which column says a row's version is not public");
            refused(appended(versioned.replace(" pk=[ ID ]", "") + " preprocessors=[ " + highest + " ];"), on,
                    "says TakeMaxVersionFieldRecord and names no key (pk=[ ... ]): the highest version is each key's");
        }
        for (String setting : List.of("TrimTrailingWhitespace", "TakeMaxVersionFieldRecord")) {
            refused(appended(versioned + " preprocessors=[ " + setting + " ];"), "t::Billed", "has its deliveries cleaned"
                    + " (preprocessors=[ ... ]), which lite does not do on a BigQuery database yet");
        }
        for (String[] wrong : new String[][] {
                {"'NOPE'", "'s version field 'NOPE' is not one of its columns"},
                {"'NOTE'", "'s version field 'NOTE' is typed VARCHAR"},
                {"'PX'", "'s version field 'PX' is typed DOUBLE: a version is a whole number, a decimal, a date or a time"},
                {"'AT'", "'s version field 'AT' may be empty: a row with no version has no place among its key's"}}) {
            String ingest = deltas(versioned + " preprocessors=[ " + highest.replace("'QTY'", wrong[0]) + " ];");
            String said = String.valueOf(assertThrows(RuntimeException.class, () -> model(ingest, "t::Trades", "t::File"),
                    ingest).getMessage());
            assertTrue(said.contains(wrong[1]), wrong[1] + " in: " + said);
        }
        String twice = String.valueOf(assertThrows(RuntimeException.class, () -> model(appended(versioned
                + " preprocessors=[ TrimLeadingWhitespace, TrimLeadingWhitespace ];"), "t::Trades", "t::File")).getMessage());
        assertTrue(twice.contains("names the preprocessor TrimLeadingWhitespace twice"), twice);
        // a view's rows are what its function gives: a refresh cleans none, and says so of any setting but its snapshot's
        for (String on : KEEPING) {
            java.util.function.Function<String, ModelContext> view = settings -> model(appended(TRADES)
                    + "\nIngest t::Views [ V( |#I{t::Trades.TRADES}# ) pk=[ ID ] writeMode=BatchMilestoned preprocessors=[ "
                    + settings + " ]; ]", "t::Trades, t::Views", on);
            String cleaned = "the deployment t::D's materialized view t::Views.V has its rows cleaned (preprocessors=[ ... ]),"
                    + " which a refresh does not do yet: a view's rows are what its function gives";
            // one that says too little to clean anything among them
            for (String setting : List.of("FilterOutExactDuplicateRecords", highest, "TrimLeadingWhitespace",
                    "OverwriteOnSnapshot, TrimTrailingWhitespace", "TakeMaxVersionFieldRecord", "TakeMaxVersionFieldRecord()",
                    "TakeMaxVersionFieldRecord(requireIncreasingVersion=true)")) {
                assertEquals(List.of(cleaned), DeploymentPlanner.validate(view.apply(setting), "t::D"), on + " " + setting);
                // and no refresh of it is planned
                assertTrue(String.valueOf(assertThrows(RuntimeException.class, () -> HistoryPlanner.refresh(view.apply(
                        setting), "t::D", "t::Views", Set.of())).getMessage()).contains(cleaned), on + " " + setting);
            }
            assertEquals(List.of(), DeploymentPlanner.validate(view.apply("OverwriteOnSnapshot"), "t::D"), on);
        }
    }

    /** A JSON file lands where lite reads one, whatever the ingest's read mode: a file handed to a load is a file. Its
     *  bytes are sent as lines, each whole. */
    @Test
    void aJsonFileLandsWhereLiteReadsOne() {
        for (String ingest : List.of(appended(TRADES), snapshots(TRADES), deltas(TRADES))) {
            String json = ingest.replace("<CSV>", "<JSON>");
            for (String on : List.of("t::File", "t::Server", "t::Cloud")) {
                assertEquals(List.of(), problems(json, on), on);
            }
            refused(json, "t::Billed", "is delivered as JSON files, which lite does not land on a BigQuery database yet");
        }
        ModelContext ctx = model(appended(TRADES).replace("<CSV>", "<JSON>"), "t::Trades", "t::File");
        refusedLoad(ctx, "t::Trades", Map.of("TRADES", handed("a.parquet", "a", DataRef.Parquet.PARQUET)), null,
                "the file a.parquet is Parquet: its ingest's files are JSON ones");
        ExecutionPlan plan = planned(ctx, "t::D", "t::Trades", Map.of("TRADES", file("a", "a")), Set.of(), null);
        assertTrue(PlanJson.write(plan).contains("\"format\":{\"_type\":\"csv\",\"delimiter\":\"\\u0001\",\"header\":false}"),
                "the file's bytes are sent as lines of one value");
    }

    /** A Parquet file is read by a database whose own reader reads one, the reader its ingest names where there are two. */
    @Test
    void aParquetFileLandsWhereItsDatabasesReaderReadsOne() {
        for (String ingest : List.of(appended(TRADES), snapshots(TRADES), deltas(TRADES))) {
            String parquet = ingest.replace("<CSV>", "<Parquet>");
            assertEquals(List.of(), problems(parquet, "t::File"));
            assertEquals(List.of(), problems(parquet, "t::Cloud"));
            refused(parquet, "t::Server", "is delivered as Parquet files, which a Postgres database's own reader does not"
                    + " read");
            refused(parquet, "t::Billed", "is delivered as Parquet files, which lite does not land on a BigQuery project yet");
        }
        for (String scanned : List.of("useVectorizedScanner=true", "useVectorizedScanner=false",
                "replaceInvalidCharacters=false")) {
            String ingest = appended(TRADES).replace("<CSV>", "<Parquet(" + scanned + ")>");
            assertEquals(List.of(), problems(ingest, "t::File"), scanned);
            assertEquals(List.of(), problems(ingest, "t::Cloud"), scanned);
        }
        for (String on : List.of("t::File", "t::Cloud")) {
            refused(appended(TRADES).replace("<CSV>", "<Parquet(replaceInvalidCharacters=true)>"), on,
                    "says replaceInvalidCharacters=true: a file with bytes that are no UTF-8 text is refused, and none of"
                            + " them is replaced");
        }
        for (DatasetFile file : List.of(handed("a.parquet", "a", DataRef.Parquet.PARQUET), file("a", "a"))) {
            ExecutionPlan plan = planned(model(appended(TRADES).replace("<CSV>", "<Parquet>"), "t::Trades",
                    "t::File"), "t::D", "t::Trades", Map.of("TRADES", file), Set.of(), null);
            assertTrue(PlanJson.write(plan).contains("\"format\":{\"_type\":\"parquet\"}"), "the file is read as its ingest"
                    + " says, whatever its reference calls it");
        }
    }

    private static void refusedLoad(ModelContext ctx, String ingest, Map<String, DatasetFile> files, String request,
            String words) {
        refusedLoad(ctx, ingest, files, Set.of(), request, words);
    }

    private static void refusedLoad(ModelContext ctx, String ingest, Map<String, DatasetFile> files, Set<String> mayBeEmpty,
            String request, String words) {
        String said = String.valueOf(assertThrows(IllegalArgumentException.class, () -> planned(ctx, "t::D",
                ingest, files, mayBeEmpty, request)).getMessage());
        assertTrue(said.contains(words), words + " in: " + said);
    }

    @Test
    void aLoadTakesAFileForEachDatasetItsDeploymentLands() {
        ModelContext ctx = model(appended(TRADES + " NOTES( ID: Varchar(20)[1] );"), "t::Trades", "t::File");
        DatasetFile a = file("a.csv", "a");
        Map<String, DatasetFile> both = Map.of("TRADES", a, "NOTES", file("b.csv", "b"));
        refusedLoad(ctx, "t::Trades", Map.of("TRADES", a), null,
                "a file, or more, for each dataset the deployment t::D lands of it, [TRADES, NOTES], and was given [TRADES]");
        refusedLoad(ctx, "t::Other", both, null, "the deployment t::D lands no dataset of t::Other");
        refusedLoad(ctx, "t::Trades", both, Set.of("NOTE"), null, "a load of t::Trades lands [TRADES, NOTES], and was told"
                + " that [NOTE] may be empty");
        refusedLoad(ctx, "t::Trades", both, " ", "a load's request id is 1 to 64 characters");
        refusedLoad(ctx, "t::Trades", both, "x".repeat(65), "a load's request id is 1 to 64 characters");
        refusedLoad(ctx, "t::Trades", Map.of("TRADES", a, "NOTES", handed("b.parquet", "b", DataRef.Parquet.PARQUET)), null,
                "the file b.parquet is Parquet");
        Map<String, List<DatasetFile>> three = Map.of("TRADES", List.of(a, file("c.csv", "c"), file("d.csv", "d")));
        ModelContext one = model(appended(TRADES), "t::Trades", "t::Billed");
        assertEquals("a load was given 3 files of TRADES, which lite does not land together on a BigQuery database yet: give it"
                + " one", assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.load(one, "t::D", "t::Trades", three,
                        Map.of(), Set.of(), null)).getMessage());
        assertEquals("a load of t::Trades lands [TRADES], and was told how many rows [NOTES] have", assertThrows(
                IllegalArgumentException.class, () -> HistoryPlanner.load(one, "t::D", "t::Trades", each(Map.of("TRADES", a)),
                        Map.of("NOTES", 3L), Set.of(), null)).getMessage());
        ModelContext parquet = model(appended(TRADES).replace("<CSV>", "<Parquet>"), "t::Trades", "t::File");
        refusedLoad(parquet, "t::Trades", Map.of("TRADES", new DatasetFile.Handed(new DataRef(DataRef.Namespace.HOST, "p.parquet",
                "a".repeat(64), 0, DataRef.Csv.DEFAULT))), Set.of("TRADES"), null, "the file 'p.parquet' is not a whole Parquet"
                        + " file: it has no bytes");
        ModelContext live = Compiler.compileModel(CONNECTIONS + "###Lakehouse\nIngest t::Trades Snapshot<CSV>"
                + " writeMode=BatchMilestoned [ " + TRADES + " ]\nDeployment t::D { deploys: [ t::Trades ];"
                + " live: t::InMemory keep [ milestoned: current ]; }");
        refusedLoad(live, "t::Trades", Map.of("TRADES", a), null, "the deployment t::D has no history target");
    }

    /** A delivery's id is made of all its files, in whatever order they are given, and one file's is what it was. */
    @Test
    void severalFilesMakeOneId() {
        DatasetFile a = file("a.csv", "a");
        DatasetFile b = file("b.csv", "b");
        for (String on : KEEPING) {
            ModelContext ctx = model(snapshots(TRADES), "t::Trades", on);
            if (on.equals("t::Billed")) {
                assertEquals("a load was given 2 files of TRADES, which lite does not land together on a BigQuery database yet:"
                        + " give it one", assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.load(ctx, "t::D",
                                "t::Trades", Map.of("TRADES", List.of(a, b)), Map.of(), Set.of(), null)).getMessage());
                continue;
            }
            java.util.function.Function<List<DatasetFile>, String> id = files -> {
                String text = statements(HistoryPlanner.load(ctx, "t::D", "t::Trades", Map.of("TRADES", files), Map.of(),
                        Set.of(), null));
                java.util.regex.Matcher said = Pattern.compile("ingest_request_id\"? = '([0-9a-f]{64})'",
                        Pattern.CASE_INSENSITIVE).matcher(text);
                assertTrue(said.find(), text);
                return said.group(1);
            };
            assertEquals(id.apply(List.of(a, b)), id.apply(List.of(b, a)));
            assertNotEquals(id.apply(List.of(a)), id.apply(List.of(a, b)));
            assertEquals(com.legend.cache.Hash.ofUtf8("a".repeat(64) + " trades").hex(), id.apply(List.of(a)));
        }
    }

    /** What a batch says of itself is read by its ingest, so once the ingest is known to be one that the deployment lands. */
    @Test
    void aLoadThatSaysSomethingOfItselfIsFirstOneOfWhatItsDeploymentLands() {
        ModelContext ctx = model(appended(TRADES) + "\nIngest t::Elsewhere Delta<CSV> writeMode=AppendOnly [ " + TRADES + " ]",
                "t::Trades", "t::File");
        for (String ingest : List.of("t::Other", "t::Elsewhere")) {
            assertEquals("the deployment t::D lands no dataset of " + ingest, assertThrows(IllegalArgumentException.class,
                    () -> HistoryPlanner.load(ctx, "t::D", new DeploymentCommand.Load(ingest, Map.of("TRADES", List.of(file("a.csv", "a"))),
                            Map.of(), Set.of(), null, com.legend.json.Json.parseObject("{\"day\": \"2026-12-24\"}")))).getMessage());
        }
    }

    /** The plan is data alone, the same for the same delivery, its files named by their digests: its request id, where
     *  the caller gives none, is theirs. */
    @Test
    void theSamePlanForTheSameDelivery() {
        String trades = TRADES.replace("QTY: BigInt", "DAY: StrictDate");
        for (String on : KEEPING) {
            for (String ingest : List.of(appended(trades), deltas(trades), snapshots(trades), snapshots(trades.replace(";",
                    " preprocessors=[ OverwriteOnSnapshot ];")))) {
                ModelContext ctx = model(ingest, "t::Trades", on);
                ExecutionPlan plan = load(ctx, "a", Set.of());
                PlanJson.requireRoundTrip(plan);
                assertTrue(plan.writes());
                assertEquals(plan, load(ctx, "a", Set.of()));
                assertNotEquals(plan, load(ctx, "b", Set.of()));
                // each asks whether its file is empty, but of one that may be
                assertNotEquals(plan, load(ctx, "a", Set.of("TRADES")), ingest);
                assertEquals(load(ctx, "a", Set.of("TRADES")), load(model(keeping("TRADES 0%", ingest), "t::Trades", on), "a",
                        Set.of()), ingest);
            }
        }
    }

    /** A file of no bytes is neither sent nor read, whatever its layout. */
    @Test
    void aFileOfNoBytesIsNotSent() {
        DataRef nothing = new DataRef(DataRef.Namespace.HOST, "a.csv", "a".repeat(64), 0, DataRef.Csv.DEFAULT);
        String headed = TRADES + " NOTES( ID: Varchar(20)[1] ) pk=[ ID ];";
        for (String on : KEEPING) {
            for (String ingest : List.of(appended(headed), snapshots(headed), deltas(headed).replace("<CSV>",
                    "<CSV(parseHeader=true)>"))) {
                String plan = PlanJson.write(planned(model(ingest, "t::Trades", on), "t::D", "t::Trades", Map.of(
                        "TRADES", new DatasetFile.Handed(nothing), "NOTES", file("b.csv", "b")), Set.of(), null));
                assertTrue(plan.contains("FILE_EMPTY"), plan);
                assertFalse(plan.contains("\"name\":\"a.csv\""), plan);
                assertTrue(plan.contains("\"name\":\"b.csv\""), plan);
            }
            // a delivery of nothing else sends no file at all
            String alone = PlanJson.write(planned(model(deltas(TRADES), "t::Trades", on), "t::D", "t::Trades", Map.of(
                    "TRADES", new DatasetFile.Handed(nothing)), Set.of("TRADES"), null));
            assertFalse(alone.contains("\"name\":\"a.csv\""), alone);
        }
    }

    /** The share an ingest keeps is asked by one statement more, each side counted once. A load that is told, and a share of
     *  nothing, are sent what a load with no tag is when it is told. */
    @Test
    void theShareAnIngestKeepsIsOneQuestionMore() {
        String parts = TRADES.replace("QTY: BigInt ) pk=[ ID ]", "DAY: StrictDate[1] ) pk=[ DAY, ID ]"
                + " ingestPartitionColumns=[ DAY ]");
        for (String on : KEEPING) {
            for (String dataset : List.of(TRADES, TRADES.replace(";", " preprocessors=[ OverwriteOnSnapshot ];"), parts)) {
                String ingest = snapshots(dataset);
                ModelContext plain = model(ingest, "t::Trades", on);
                ExecutionPlan told = load(plain, "a", Set.of("TRADES"));
                assertEquals(told, load(model(keeping("50%", ingest), "t::Trades", on), "a", Set.of("TRADES")), ingest);
                assertEquals(told, load(model(keeping("TRADES 0%", ingest), "t::Trades", on), "a", Set.of()), ingest);
                String asked = statements(load(model(keeping("50%", ingest), "t::Trades", on), "a", Set.of()));
                String before = statements(load(plain, "a", Set.of()));
                assertEquals(1, times(" * 100 < ", asked), asked);
                assertEquals(2, times("COUNT(*)", asked) - times("COUNT(*)", before), asked);
                assertEquals(0, times(" * 100 < ", before), before);
            }
        }
    }

    private static String keeping(String share, String ingest) {
        String profile = "###Pure\nProfile lake::landing { tags: [keepAtLeast]; }\n";
        return profile + "###Lakehouse\n" + ingest.replace("Ingest ", "Ingest {lake::landing.keepAtLeast = '" + share + "'} ");
    }

    private static int times(String words, String text) {
        return text.split(Pattern.quote(words), -1).length - 1;
    }

    private static String statements(ExecutionPlan plan) {
        ExecutionPlan.Sequence sequence = (ExecutionPlan.Sequence) plan.root();
        return Stream.concat(sequence.first().stream().map(e -> e.sql().statement()), sequence.steps().stream().flatMap(step ->
                switch (step) {
                    case ExecutionPlan.Check c -> Stream.of(c.sql().statement());
                    case ExecutionPlan.Update u -> Stream.of(u.sql().statement());
                    case ExecutionPlan.TdsResult r -> Stream.of(r.sql().statement());
                    default -> Stream.of();
                })).collect(Collectors.joining("\n"));
    }

    /** Where every statement costs a trip and holds back other loads, a batch is sent as few: one text that makes its files'
     *  places, each file, and one text that lands them all or none. A file whose rows are not compared with those kept is
     *  read straight into its table. */
    @Test
    void aBatchIsOneTextAfterItsFilesWhereEachStatementIsATrip() {
        String two = TRADES + " NOTES( ID: Varchar(20)[1] ) pk=[ ID ];";
        for (String ingest : List.of(appended(two), snapshots(two.replace(";", " preprocessors=[ OverwriteOnSnapshot ];")),
                snapshots(two), deltas(two))) {
            boolean compares = !ingest.contains("AppendOnly") && !ingest.contains("Overwrite");
            ExecutionPlan plan = planned(model(ingest, "t::Trades", "t::Cloud"), "t::D", "t::Trades", Map.of(
                    "TRADES", file("a.csv", "a"), "NOTES", file("b.csv", "b")), Set.of(), null);
            List<ExecutionPlan.Node> steps = ((ExecutionPlan.Sequence) plan.root()).steps();
            assertEquals(2, steps.size());
            assertEquals(List.of("Statement", "File", "File"), ((ExecutionPlan.Load) steps.get(0)).steps().stream().map(s ->
                    s.getClass().getSimpleName()).toList());
            String text = ((ExecutionPlan.TdsResult) steps.get(1)).sql().statement();
            assertEquals(1, text.split("BEGIN TRANSACTION;", -1).length - 1, ingest);
            for (String table : List.of("TRADES", "NOTES")) {
                assertEquals(compares ? 0 : 1, text.split("COPY INTO \"" + table + "\" ", -1).length - 1, ingest);
            }
            assertEquals(2, text.split("COPY INTO ", -1).length - 1, "each file is read once: " + ingest);
            // rows that are read straight into their table are asked of there: nothing else holds them
            assertEquals(compares, text.contains("FROM \"__LANDED_1\" AS "), ingest);
        }
    }

    /** Whether {@code batch} says {@code part}, itself or in the text of one of its lanes. */
    private static boolean says(String batch, String part) {
        return batch.contains(part) || batch.contains(part.replace("\\", "\\\\").replace("'", "''"));
    }

    /** Which row of a file is wrong is asked only once its load was refused: numbering the rows takes longer. Snowflake is asked it
     *  by the load's own text. */
    @Test
    void aRowsPlaceIsAskedOnceALoadIsRefused() {
        for (String history : List.of("t::Server", "t::Cloud")) {
            ModelContext ctx = model(snapshots(TRADES), "t::Trades", history);
            DeploymentCommand.Load load = new DeploymentCommand.Load("t::Trades", Map.of("TRADES", List.of(file("a.csv", "a"))),
                    Map.of(), Set.of(), null, null);
            boolean again = history.equals("t::Server");
            assertEquals(again, DeploymentCommand.toldByRow(ctx, "t::D", load).contains("FILE_NUMBER_NOT_WHOLE"));
            assertEquals(Set.of(), DeploymentCommand.toldByRow(ctx, "t::D", load.readByRow()));
            assertEquals(Set.of(), DeploymentCommand.toldByRow(ctx, "t::D", new DeploymentCommand.Deploy()));
            assertEquals(!again, PlanJson.write(DeploymentCommand.plan(ctx, "t::D", load)).contains("__line_number"));
            assertTrue(PlanJson.write(DeploymentCommand.plan(ctx, "t::D", load.readByRow())).contains("__line_number"));
        }
    }

    /** On Snowflake each dataset's part of a batch runs beside the others', no more than eight at once, and is waited for in the
     *  ingest's order; what they share is written once, after them; and a view waits for the ones it reads. */
    @Test
    void aBatchsDatasetsLandSideBySide() {
        List<String> names = java.util.stream.IntStream.range(0, 10).mapToObj(i -> "D" + i).toList();
        String ten = names.stream().map(n -> n + "( ID: Varchar(20)[1], N: BigInt ) pk=[ ID ]").collect(Collectors.joining("; "))
                + ";";
        ModelContext ctx = model(snapshots(ten), "t::Trades", "t::Cloud");
        String load = text(planned(ctx, "t::D", "t::Trades", names.stream().collect(Collectors.toMap(n -> n, n -> file(n + ".csv",
                n.substring(1)))), Set.of(), null));
        String landed = load.substring(load.indexOf("IF (n IS NOT NULL)"));
        assertEquals(10, times("ASYNC (", landed), landed);
        assertTrue(landed.indexOf("AWAIT landed0; ") < landed.indexOf("LET landed8 "), landed);
        assertTrue(landed.indexOf("LET landed7 ") < landed.indexOf("AWAIT landed0; "), landed);
        assertTrue(landed.indexOf("AWAIT landed9; ") < landed.indexOf("INSERT INTO \"BATCH_METADATA\""), landed);
        assertEquals(1, times("INSERT INTO \"BATCH_METADATA\"", load), load);

        String reads = "( |#I{%s}#->latest()->select(~[ID, QTY]) ) pk=[ ID ] writeMode=BatchMilestoned; ";
        String views = " Ingest t::Views [ A" + reads.formatted("t::Trades.TRADES") + "B" + reads.formatted("t::Views.C") + "C"
                + reads.formatted("t::Trades.TRADES") + "]";
        String refresh = text(HistoryPlanner.refresh(model(snapshots(TRADES) + views, "t::Trades, t::Views", "t::Cloud"), "t::D",
                "t::Views", Set.of()));
        // of A, C and B, the last reads the one before it
        assertTrue(refresh.indexOf("LET landed1 ") < refresh.indexOf("AWAIT landed0; AWAIT landed1; "), refresh);
        assertTrue(refresh.indexOf("AWAIT landed0; AWAIT landed1; ") < refresh.indexOf("LET landed2 "), refresh);
    }

    /** A dataset's files are read side by side there, by one statement for each place they are at. */
    @Test
    void severalFilesAreReadByOneStatementWhereEachIsATrip() {
        List<DatasetFile> sent = List.of(file("a.csv", "a"), file("b.csv", "b"), file("c.csv", "c"));
        List<DatasetFile> there = List.of(at("@LANDING/day/a.csv", null), at("@LANDING/day/b.csv", null), at("@OTHER/c.csv",
                null));
        for (String format : List.of("CSV(parseHeader=true)", "CSV", "JSON")) {
            ModelContext ctx = model(deltas(TRADES).replace("<CSV>", "<" + format + ">"), "t::Trades", "t::Cloud");
            String all = text(HistoryPlanner.load(ctx, "t::D", "t::Trades", Map.of("TRADES", sent), Map.of("TRADES", 3L), Set.of(),
                    null));
            assertEquals(1, times("COPY INTO ", all), format);
            // which row is wrong is asked of them where it failed alone
            assertTrue(all.indexOf("__line_number") > all.indexOf("COPY INTO "), all);
            String located = text(HistoryPlanner.load(ctx, "t::D", "t::Trades", Map.of("TRADES", there), Map.of(), Set.of(),
                    "day"));
            assertEquals(2, times("COPY INTO ", located), format);
            assertTrue(says(located, "FILES = ('a.csv', 'b.csv')"), located);
        }
    }

    /** On Databricks nothing undoes a statement when a later one fails: every command there is refused by its one door, by
     *  name. What a load would send, which lite's own tests do, reads each file and asks all that may refuse it before it
     *  changes a row, then changes each table by one statement, records them by one, and takes its number last. A deploy
     *  makes each table where it is missing. */
    @Test
    void aLoadThatNothingUndoesChangesEachTableByOneStatementAndIsRefusedToWhoeverAsks() {
        String two = TRADES + " NOTES( ID: Varchar(20)[1], NOTE: String ) pk=[ ID ];";
        Map<String, DatasetFile> files = Map.of("TRADES", at("dbfs:/landing/a.csv", "a".repeat(64)), "NOTES",
                at("dbfs:/landing/b.csv", "b".repeat(64)));
        for (String ingest : List.of(appended(two), snapshots(two), deltas(two), snapshots(two.replace(";",
                " preprocessors=[ OverwriteOnSnapshot ];")))) {
            ModelContext ctx = model(ingest, "t::Trades", "t::Bricks");
            for (DeploymentCommand asked : List.of(new DeploymentCommand.Load("t::Trades", each(files), Map.of(), Set.of(), null, null),
                    new DeploymentCommand.Refresh("t::Trades", Set.of(), null,
                            DeploymentCommand.AtItsBarrier.REFUSED), new DeploymentCommand.Deploy())) {
                assertEquals("the deployment t::D cannot be landed: the deployment t::D's history target t::Bricks is a Databricks connection, on which lite keeps no"
                        + " history yet: a load there cannot yet be undone when it breaks halfway", assertThrows(
                                IllegalArgumentException.class, () -> DeploymentCommand.plan(ctx, "t::D", asked)).getMessage());
            }
            assertEquals(List.of("the deployment t::D's history target t::Bricks is a Databricks connection, on which lite keeps no"
                    + " history yet: a load there cannot yet be undone when it breaks halfway"), DeploymentPlanner.validate(ctx,
                            "t::D"));
            String said = String.valueOf(assertThrows(com.legend.error.MappingResolutionException.class, () -> Compiler.query(ctx,
                    "|#I{t::Trades.TRADES}#").executionPlan("t::D")).getMessage());
            assertTrue(said.contains("on which lite keeps no history yet"), said);
            String text = text(planned(ctx, "t::D", "t::Trades", files, Set.of(), null));
            boolean appends = ingest.equals(appended(two));
            String trades = (appends ? "INSERT INTO `TRADES`" : "MERGE INTO `TRADES`");
            int last = -1;
            assertEquals(1, times("Create Table if not exists `TRADES`", statements(AccessPointPlanner.deploy(ctx, "t::D"))));
            assertFalse(text.contains("Create Table"), text);
            for (String next : List.of("CREATE OR REPLACE TEMPORARY TABLE `__landed_2`", "SET __n = ", trades,
                    trades.replace("TRADES", "NOTES"), "INSERT INTO `batch_metadata`",
                    "UPDATE `batch_lock_t__Trades`")) {
                assertEquals(2, text.split(Pattern.quote(next), -1).length, next + " once in: " + text);
                assertTrue(text.indexOf(next) > last, next + " in its turn in: " + text);
                last = text.indexOf(next);
            }
            assertEquals(4, text.split("INSERT INTO |MERGE INTO |(?<!THEN )UPDATE ", -1).length - 1, text);
        }
        refused(appended(TRADES).replace("<CSV>", "<Parquet>"), "t::Bricks", "is delivered as Parquet files, which lite does not"
                + " land on a Databricks database yet");
        refused(appended(TRADES.replace("QTY", "__n")), "t::Bricks", "declares the column __n, which a load's own statements on a"
                + " Databricks database would read for a name of theirs");
        ModelContext ctx = model(appended(TRADES), "t::Trades", "t::Bricks");
        refusedLoad(ctx, "t::Trades", Map.of("TRADES", file("a.csv", "a")), Set.of(), null, "the file a.csv is handed to the load:"
                + " Databricks reads one by its address, and lite sends it none");
        for (String no : List.of("dbfs:/landing/", "dbfs:/landing/*.csv", "s3://landing/a.csv")) {
            refusedLoad(ctx, "t::Trades", Map.of("TRADES", at(no, null)), Set.of(), "one", "a file is named by its path"
                    + " (dbfs:/landing/2026-12-22/fills.csv)");
        }
        refusedLoad(ctx, "t::Trades", Map.of("TRADES", DatasetFile.Located.of("dbfs:/landing/a.csv", "a".repeat(64), true)),
                Set.of(), null, "no load on a Databricks database takes its file away as it ends, so none is sent there for it"
                        + " alone");
    }

    /** Where a statement costs what it looks through, a partitioned table is kept sorted by its partitions, in the model's
     *  order, and in each by when its rows ended. A batch names its file's own partitions in what it closes and in what it
     *  compares a new row with, since its keys alone keep it from none of the others. */
    @Test
    void aBatchLooksThroughItsFilesPartitionsAlone() {
        String table = "PRICES( SERIES: Varchar(20)[1], DAY: StrictDate[1], DESK: Varchar(9)[1], PX: Double )"
                + " pk=[ SERIES, DAY, DESK ]";
        for (List<String> by : List.of(List.<String>of(), List.of("DAY"), List.of("DESK", "DAY"))) {
            String partitioned = by.isEmpty() ? table + ";" : table + " ingestPartitionColumns=[ " + String.join(", ", by) + " ];";
            for (String ingest : List.of(deltas(partitioned), snapshots(partitioned))) {
                ModelContext ctx = model(ingest, "t::Trades", "t::Cloud");
                String text = text(planned(ctx, "t::D", "t::Trades", Map.of("PRICES", file("a.csv", "a")), Set.of(),
                        null));
                String makes = statements(AccessPointPlanner.deploy(ctx, "t::D"));
                assertTrue(makes.contains(" CLUSTER BY (" + Stream.concat(by.stream(), Stream.of("LAKE_OUT_ID")).map(c -> "\"" + c
                        + "\"").collect(Collectors.joining(", ")) + ");"), makes);
                String own = by.stream().map(c -> " AND \"t\".\"" + c + "\" IN (SELECT \"s\".\"" + c + "\" AS \"" + c
                        + "\" FROM \"__LANDED_1\" AS \"s\")").collect(Collectors.joining());
                assertEquals(3, text.split(Pattern.quote("\"t\".\"LAKE_OUT_ID\" = 999999999" + own + " AND "), -1).length, text);
            }
        }
    }

    /** A table is kept sorted as its dataset says, a time by its day: its rows arrive in that order, and a batch looks through
     *  its file's own values of what it is sorted by, where every row it could change or be like has them. */
    @Test
    void aTableIsKeptSortedAsItsDatasetSays() {
        String table = "TICKS( TS: Timestamp[1], SYMBOL: Varchar(20)[1], DESK: Varchar(9)[1], PX: Double ) pk=[ TS, SYMBOL,"
                + " DESK ] storageLayoutClusterColumns=[ TS, SYMBOL ]";
        String day = " AND CAST(\"t\".\"TS\" AS DATE) IN (SELECT CAST(\"s\".\"TS\" AS DATE)";
        String symbol = " AND \"t\".\"SYMBOL\" IN (SELECT \"s\".\"SYMBOL\"";
        String desks = " ingestPartitionColumns=[ DESK ];";
        for (Map.Entry<String, List<Integer>> of : Map.of(
                // how often a batch names its file's days and its file's symbols
                appended(table + ";"), List.of(0, 0),
                snapshots(table + " preprocessors=[ OverwriteOnSnapshot ];"), List.of(0, 0),
                deltas(table + ";"), List.of(3, 3),
                // a key its file no longer has may be of any day, in its partition
                snapshots(table + desks), List.of(1, 1)).entrySet()) {
            ModelContext ctx = model(of.getKey(), "t::Trades", "t::Cloud");
            String text = text(planned(ctx, "t::D", "t::Trades", Map.of("TICKS", file("a.csv", "a")), Set.of(), null));
            String makes = statements(AccessPointPlanner.deploy(ctx, "t::D"));
            assertTrue(makes.contains(" CLUSTER BY (CAST(\"TS\" AS DATE), \"SYMBOL\");"), makes);
            assertTrue(text.contains("ORDER BY CAST(\"s\".\"TS\" AS DATE) NULLS LAST, \"s\".\"SYMBOL\" NULLS LAST, \"s\".\"TS\""
                    + " NULLS LAST;"), text);
            assertEquals(of.getValue(), Stream.of(day, symbol).map(n -> text.split(Pattern.quote(n), -1).length - 1).toList(), text);
        }
        for (String on : List.of("t::File", "t::Server")) {
            assertEquals(planned(model(deltas(table + ";"), "t::Trades", on), "t::D", "t::Trades", Map.of("TICKS",
                    file("a.csv", "a")), Set.of(), null), planned(model(deltas(table.replace(
                            " storageLayoutClusterColumns=[ TS, SYMBOL ]", "") + ";"), "t::Trades", on), "t::D", "t::Trades",
                    Map.of("TICKS", file("a.csv", "a")), Set.of(), null));
        }
    }

    /** Where a database reads no file straight into a table it keeps, and bills a statement for what it reads, every
     *  file's rows wait in its session, and nothing a batch asks reads them back from a table. A table that keeps a key's
     *  versions lies by its partitions and by when each row ended, and a batch says its file's own partitions as values
     *  its text has worked out, which is what lets the database leave the others unread. A table is made only where the
     *  catalog has none. */
    @Test
    void aBatchReadsItsFilesRowsInTheSessionWhereAStatementIsBilledForWhatItReads() {
        String table = "PRICES( SERIES: Varchar(20)[1], DAY: StrictDate[1], PX: Double ) pk=[ SERIES, DAY ]";
        String byDay = table + " ingestPartitionColumns=[ DAY ];";
        Map<String, String> lies = Map.of(appended(table + ";"), "", snapshots(table + ";"), " CLUSTER BY `LAKE_OUT_ID`;",
                snapshots(table + " preprocessors=[ OverwriteOnSnapshot ];"), " CLUSTER BY `LAKE_OUT_ID`;",
                snapshots(byDay), " CLUSTER BY `DAY`, `LAKE_OUT_ID`;", deltas(byDay), " CLUSTER BY `DAY`, `LAKE_OUT_ID`;");
        lies.forEach((ingest, by) -> {
            ModelContext ctx = model(ingest, "t::Trades", "t::Billed");
            ExecutionPlan plan = planned(ctx, "t::D", "t::Trades", Map.of("PRICES", file("a.csv", "a")), Set.of(), null);
            assertEquals(List.of("Statement", "File"), ((ExecutionPlan.Load) ((ExecutionPlan.Sequence) plan.root()).steps()
                    .get(0)).steps().stream().map(s -> s.getClass().getSimpleName()).toList());
            String text = text(plan);
            assertEquals(1, text.split("BEGIN TRANSACTION;", -1).length - 1, ingest);
            assertEquals(1, text.split("CREATE OR REPLACE TEMP TABLE `__landed_1` ", -1).length - 1, ingest);
            String makes = statements(AccessPointPlanner.deploy(ctx, "t::D"));
            assertTrue(makes.contains(" = 'PRICES' DESC) = 1) THEN CREATE TABLE IF NOT EXISTS `PRICES` "), makes);
            assertEquals(!by.isEmpty(), makes.contains(" CLUSTER BY "), makes);
            assertTrue(makes.contains(")" + by), makes);
            assertFalse(text.contains("`LAKE_IN_ID` = __n"), "nothing reads back what the batch wrote: " + text);
            boolean named = ingest.contains("ingestPartitionColumns") && !ingest.contains("Overwrite");
            // what says that a file's values are too many to list is a value of its own: a list that is none is read
            // back as one of no values, which no kept row is among
            assertEquals(named ? 1 : 0, text.split(Pattern.quote("DECLARE __among DEFAULT (SELECT AS STRUCT (SELECT AS STRUCT"
                    + " NOT (COUNT(DISTINCT `__s`.`DAY`) <= 2000 AND COUNT(DISTINCT `__s`.`DAY`) * (COALESCE(MAX(BYTE_LENGTH("
                    + "CAST(`__s`.`DAY` AS STRING))), 0) + 64) <= 524288) AS many, IF(COUNT(DISTINCT `__s`.`DAY`) <= 2000"),
                    -1).length - 1, text);
            assertEquals(named, text.contains("`__t`.`LAKE_OUT_ID` = 999999999 AND (__among.a1.many OR `__t`.`DAY` IN UNNEST("
                    + "__among.a1.few)) AND "), text);
            assertFalse(text.contains("__among.a1 IS NULL"), text);
        });
        // a header that is read is told by its values, its loader keeping no order of lines: found once, and left out of
        // the rows; a file with none has every line for a row
        String headed = text(planned(model(appended(table + ";").replace("CSV", "CSV(parseHeader=true)"),
                "t::Trades", "t::Billed"), "t::D", "t::Trades", Map.of("PRICES", file("a.csv", "a")), Set.of(), null));
        String every = text(planned(model(appended(table + ";"), "t::Trades", "t::Billed"), "t::D", "t::Trades",
                Map.of("PRICES", file("a.csv", "a")), Set.of(), null));
        String header = "`SERIES` = 'SERIES' AND `DAY` = 'DAY' AND `PX` = 'PX'";
        assertTrue(headed.contains("WHEN (SELECT COUNTIF(" + header + ") FROM "), headed);
        assertTrue(headed.contains(" WHERE NOT COALESCE(" + header + ", FALSE)) AS "), headed);
        assertFalse(every.contains("COUNTIF(") || every.contains("WHERE NOT COALESCE("), every);
        // a time's day by the first and the last of the file's, where the table lies by the time itself
        ModelContext sorted = model(deltas("TICKS( TS: Timestamp[1], SYMBOL: Varchar(20)[1], PX: Double )"
                + " pk=[ TS, SYMBOL ] storageLayoutClusterColumns=[ TS, SYMBOL ];"), "t::Trades", "t::Billed");
        String ticks = text(planned(sorted, "t::D", "t::Trades", Map.of("TICKS", file("a.csv", "a")), Set.of(), null));
        assertTrue(statements(AccessPointPlanner.deploy(sorted, "t::D")).contains(" CLUSTER BY `TS`, `SYMBOL`;"));
        assertTrue(ticks.contains("`__t`.`TS` BETWEEN __among.a1 AND __among.a2 AND (__among.a3.many OR `__t`.`SYMBOL` IN"
                + " UNNEST(__among.a3.few))"), ticks);
        assertFalse(ticks.contains(" ORDER BY `__s`"), "the table sorts what is written to it: " + ticks);
        // all a text's lists share the room one variable has, so that no file is refused for what is told of it
        String two = text(planned(model(deltas("POSITIONS( DAY: StrictDate[1], BOOK: Varchar(20)[1], QTY: BigInt )"
                + " pk=[ DAY, BOOK ] ingestPartitionColumns=[ DAY, BOOK ];"), "t::Trades", "t::Billed"), "t::D", "t::Trades",
                Map.of("POSITIONS", file("a.csv", "a")), Set.of(), null));
        assertEquals(2, two.split(Pattern.quote(" + 64) <= 262144) AS many"), -1).length - 1, two);
        // a name the text would read for one of its own
        refused(appended("TRADES( ID: Varchar(20)[1], __n: BigInt ) pk=[ ID ];"), "t::Billed", "declares the column __n, which a"
                + " load's own statements on a BigQuery database would read for a name of theirs");
        assertEquals(List.of(), problems(appended("TRADES( ID: Varchar(20)[1], __n: BigInt ) pk=[ ID ];"), "t::Cloud"));
    }

    /** A batch's digests are made of values written as text, so what a load or a refresh runs says how: on Postgres a
     *  server's, a role's or a database's own settings otherwise say. A query's plan says nothing of it. */
    @Test
    void aLoadsAndARefreshsPlanSayHowTheirDatabaseWritesAValueAsText() {
        ModelContext ctx = model(appended(TRADES) + "\nIngest t::Views [ V( |#I{t::Trades.TRADES}# ) pk=[ ID ]"
                + " writeMode=BatchMilestoned; ]", "t::Trades, t::Views", "t::Server");
        for (ExecutionPlan plan : List.of(load(ctx, "a", Set.of()), HistoryPlanner.refresh(ctx, "t::D", "t::Views",
                Set.of()))) {
            ExecutionPlan.Node first = ((ExecutionPlan.Sequence) plan.root()).steps().getFirst();
            ExecutionPlan.Target target = switch (first) {
                case ExecutionPlan.Load load -> load.target();
                case ExecutionPlan.Update update -> update.sql().target();
                case ExecutionPlan.Check check -> check.sql().target();
                case ExecutionPlan.Effect effect -> effect.sql().target();
                default -> throw new AssertionError("no first step of a batch's: " + first);
            };
            assertEquals(List.of("SET TimeZone='UTC'", "SET DateStyle='ISO'", "SET extra_float_digits=3"), target.session());
        }
        assertEquals(List.of("SET TimeZone='UTC'"), ((ExecutionPlan.TdsResult) Compiler.query(ctx, "|#I{t::Trades.TRADES}#")
                .executionPlan("t::D").root()).sql().target().session());
    }

    /** A file may be named by its address, which its database then reads by itself: on Snowflake, by a path on a stage or
     *  a public address of S3's, one file's; where lite checks none of its lines itself; and with an id of the load's own,
     *  since lite does not see it. */
    @Test
    void aFileIsNamedByItsAddressWhereItsDatabaseReadsItItself() {
        for (Map.Entry<String, String> on : Map.of("t::File", "DuckDB", "t::Server", "Postgres", "t::Billed", "BigQuery")
                .entrySet()) {
            refusedLoad(model(appended(TRADES), "t::Trades", on.getKey()), "t::Trades", Map.of("TRADES", at("@LANDING/a.csv",
                    null)), "eod", "the file of TRADES is at @LANDING/a.csv, and on a " + on.getValue() + " database a load reads"
                            + " no file by its address yet: it is given the file");
        }
        ModelContext ctx = model(appended(TRADES), "t::Trades", "t::Cloud");
        for (String address : List.of("https://lake.test/a.csv", "s3://bucket", "s3://bucket/", "s3://bucket/day/", "@LANDING",
                "@LANDING/day/", "a.csv")) {
            refusedLoad(ctx, "t::Trades", Map.of("TRADES", at(address, null)), "eod", "the file of TRADES is at " + address
                    + ", and on a Snowflake database a file is named by its path on a stage (@LANDING/2026-12-22/fills.csv) or"
                    + " by a public address of S3's (s3://bucket/2026-12-22/fills.csv)");
        }
        for (String address : List.of("@%SHELF/a.csv", "@OPS.%SHELF/day/a.csv", "@DB.\"an ops\".%\"a shelf\"/a.csv")) {
            refusedLoad(ctx, "t::Trades", Map.of("TRADES", at(address, null)), "eod", "the file of TRADES is at " + address
                    + ", and on a Snowflake database a table's own stage is read into that table alone: a file is named by"
                    + " its path on a stage (@LANDING/2026-12-22/fills.csv) or by a public address of S3's"
                    + " (s3://bucket/2026-12-22/fills.csv)");
        }
        refusedLoad(ctx, "t::Trades", Map.of("TRADES", at("@LANDING/a.csv", null)), null, "the file of TRADES is at"
                + " @LANDING/a.csv, which legend-lite does not read itself: the load needs an id of its own (request), since"
                + " nothing else tells one delivery from another");
        for (Map.Entry<String, String> layout : Map.of("quoteCharacter='\"', escapeCharacter='\\\\'",
                "names an escape character (escapeCharacter)", "headerRowsToSkipCount=2",
                "leaves out lines at its top (headerRowsToSkipCount)").entrySet()) {
            ModelContext unlike = model(appended(TRADES).replace("CSV", "CSV(" + layout.getKey() + ")"), "t::Trades", "t::Cloud");
            refusedLoad(unlike, "t::Trades", Map.of("TRADES", at("@LANDING/a.csv", "a".repeat(64))), "eod", ", and its format "
                    + layout.getValue() + ": legend-lite checks the lines of such a file itself, so the load is given the file,"
                    + " not its address");
            // whoever sent it for this load has checked its lines
            planned(unlike, "t::D", "t::Trades", Map.of("TRADES", DatasetFile.Located.of("@LANDING/a.csv",
                    "a".repeat(64), true)), Set.of(), null);
        }
    }

    /** A file its caller sent for one load is taken away as the load ends, landed, landed before or refused: it, and no
     *  other whose name begins as its own does. It is read as the bytes its caller has read, and another's file stays. */
    @Test
    void aFileSentForOneLoadIsTakenAwayAsTheLoadEnds() {
        ModelContext ctx = model(snapshots(TRADES), "t::Trades", "t::Cloud");
        String digest = "a".repeat(64);
        String sent = text(planned(ctx, "t::D", "t::Trades", Map.of("TRADES", DatasetFile.Located.of(
                "@LANDING/lite/3f/day's (1).csv", digest, true)), Set.of(), null));
        String gone = "BEGIN REMOVE '@LANDING/lite/3f/day''s (1).csv' PATTERN = '.*day.s..1..csv'; EXCEPTION WHEN OTHER THEN"
                + " NULL; END; ";
        assertTrue(sent.contains("COMMIT; ELSE ROLLBACK; END IF; " + gone + "answer := ("), sent);
        assertTrue(sent.endsWith(" EXCEPTION WHEN OTHER THEN ROLLBACK; " + gone + "RAISE; END"), sent);
        assertTrue(sent.contains("TYPE = CSV COMPRESSION = NONE "), sent);
        String there = text(planned(ctx, "t::D", "t::Trades", Map.of("TRADES", at("@LANDING/lite/3f/day's (1).csv",
                digest)), Set.of(), null));
        assertFalse(there.contains("REMOVE"), there);
        assertEquals("a file sent for one load names its digest: @LANDING/a.csv", assertThrows(IllegalArgumentException.class,
                () -> DatasetFile.Located.of("@LANDING/a.csv", null, true)).getMessage());
    }

    /** A file that a page sends as a statement's text is written into a folder of its own in the storage of whoever runs the
     *  load, read there as one sent for its load alone is, and known by its own name and its bytes, as any file a run is
     *  handed. What a page that was closed left there goes with a later load, once it is a day old. */
    @Test
    void aFileSentAsAStatementsTextIsReadWhereItIsWritten() {
        String folder = "0f8fad5b-d9cb-469f-a165-70867728950e";
        String its = "@~/legend-lite/" + folder + "/";
        for (String kind : List.of("CSV(parseHeader=true)", "JSON")) {
            ModelContext ctx = model(snapshots(TRADES).replace("CSV", kind), "t::Trades", "t::Cloud");
            ExecutionPlan plan = planned(ctx, "t::D", "t::Trades", Map.of("TRADES", asText("day's (1).csv", 2,
                    folder)), Set.of(), null);
            PlanJson.requireRoundTrip(plan);
            List<ExecutionPlan.LoadStep> steps = ((ExecutionPlan.Load) ((ExecutionPlan.Sequence) plan.root()).steps()
                    .getFirst()).steps();
            assertEquals(3, steps.size());
            assertEquals("BEGIN LIST '@~/legend-lite/'; LET old CURSOR FOR SELECT \"name\" AS name FROM TABLE(RESULT_SCAN("
                    + "LAST_QUERY_ID())) WHERE TO_TIMESTAMP_TZ(\"last_modified\", 'DY, DD MON YYYY HH24:MI:SS TZD') < DATEADD("
                    + "DAY, -1, CURRENT_TIMESTAMP()); FOR f IN old DO LET away VARCHAR := 'REMOVE ''@~/' || REPLACE(f.name, '''',"
                    + " '\\\\''') || ''''; EXECUTE IMMEDIATE :away; END FOR; EXCEPTION WHEN OTHER THEN NULL; END",
                    ((ExecutionPlan.LoadStep.Statement) steps.getFirst()).sql());
            ExecutionPlan.LoadStep.File sent = (ExecutionPlan.LoadStep.File) steps.getLast();
            assertEquals("day's (1).csv", sent.ref().name());
            assertEquals(kind.equals("JSON") ? DataRef.Json.RECORDS : new DataRef.Csv(',', null, null, true, 0),
                    sent.ref().format());
            assertEquals(new ExecutionPlan.LoadStep.Delivery.AsText("COPY INTO '" + its + "day_s (1).csv' FROM (SELECT ?) FILE_FORMAT ="
                    + " (TYPE = CSV COMPRESSION = NONE FIELD_DELIMITER = NONE RECORD_DELIMITER = NONE ESCAPE = NONE"
                    + " ESCAPE_UNENCLOSED_FIELD = NONE FIELD_OPTIONALLY_ENCLOSED_BY = NONE NULL_IF = () EMPTY_FIELD_AS_NULL ="
                    + " FALSE) SINGLE = TRUE OVERWRITE = TRUE MAX_FILE_SIZE = 1073741824", "REMOVE '" + its + "'"),
                    sent.delivery());
            String text = text(plan);
            assertTrue(says(text, " FROM '" + its + "') FILES = ('day_s (1).csv') FILE_FORMAT = ("), text);
            assertTrue(text.endsWith(" EXCEPTION WHEN OTHER THEN ROLLBACK; BEGIN REMOVE '" + its + "day_s (1).csv' PATTERN ="
                    + " '.*day_s..1..csv'; EXCEPTION WHEN OTHER THEN NULL; END; RAISE; END"), text);
            assertTrue(says(text, "'day''s (1).csv'") && text.contains("'file_digest', '" + "a".repeat(64) + "'"), text);
            // the load's id is made of its files and not of where they are written
            String id = text(planned(ctx, "t::D", "t::Trades", Map.of("TRADES", file("a.csv", "a")), Set.of(), null))
                    .replaceAll("(?s).*('[0-9a-f]{64}' AS \"ingest_request_id\").*", "$1");
            assertTrue(text.contains(id), id + " in: " + text);
        }
        ModelContext ctx = model(snapshots(TRADES), "t::Trades", "t::Cloud");
        String otherwise = ". Load it by the address Snowflake reads it at, from the command line or Python, or give the page a"
                + " link to send it by";
        for (Map.Entry<Long, String> size : Map.of(0L, "has 0 bytes, and Snowflake writes no file of a text of fewer than 2",
                1L, "has 1 byte, and Snowflake writes no file of a text of fewer than 2", 134_217_729L,
                "has 134217729 bytes, and Snowflake takes 134217728 (128 MB) at most as a text").entrySet()) {
            refusedLoad(ctx, "t::Trades", Map.of("TRADES", asText("a.csv", size.getKey(), folder)), null, "the file a.csv "
                    + size.getValue() + otherwise);
        }
        planned(ctx, "t::D", "t::Trades", Map.of("TRADES", asText("a.csv", 134_217_728L, folder)), Set.of(), null);
        refusedLoad(model(snapshots(TRADES).replace("CSV", "Parquet"), "t::Trades", "t::Cloud"), "t::Trades", Map.of("TRADES",
                asText("a.parquet", 9, folder)), null, "the file a.parquet is a Parquet file, whose bytes are no text" + otherwise);
        for (Map.Entry<String, String> on : Map.of("t::File", "DuckDB", "t::Server", "Postgres", "t::Billed", "BigQuery")
                .entrySet()) {
            refusedLoad(model(snapshots(TRADES), "t::Trades", on.getKey()), "t::Trades", Map.of("TRADES", asText("a.csv", 9,
                    folder)), null, "the file a.csv is sent as a statement's text, of which a " + on.getValue()
                            + " database writes no file");
        }
        for (String other : List.of("", "short", "../0f8fad5b-d9cb-469f", "0f8fad5b' OR '1'='1")) {
            assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> asText("a.csv", 9, other)).getMessage())
                    .startsWith("a file sent as a text is written into a folder of its own"), other);
        }
    }

    private static DatasetFile asText(String name, long size, String folder) {
        return new DatasetFile.AsText(new DataRef(DataRef.Namespace.HOST, name, "a".repeat(64), size, DataRef.Csv.DEFAULT), folder, null);
    }

    /** A file at its address is a step that nothing is sent for, and every read of it in the batch's text is held to the one
     *  file of its name, whose checksum is asked for before and once its rows are read. Its record says that checksum; where
     *  its caller says the file's SHA-256, its record says that, and the load's id is made of it as of a file the run is
     *  handed. */
    @Test
    void aFileAtItsAddressIsReadByItsNameAndItsChecksumAlone() {
        for (String kind : List.of("CSV(parseHeader=true)", "Parquet", "JSON")) {
            for (String ingest : List.of(appended(TRADES), snapshots(TRADES))) {
                for (String place : List.of("@LANDING/a day/", "s3://bucket/a day/")) {
                    ModelContext ctx = model(ingest.replace("CSV", kind), "t::Trades", "t::Cloud");
                    ExecutionPlan plan = planned(ctx, "t::D", "t::Trades", Map.of("TRADES", at(place + "x's.csv",
                            null)), Set.of(), "eod");
                    PlanJson.requireRoundTrip(plan);
                    List<ExecutionPlan.LoadStep> steps = ((ExecutionPlan.Load) ((ExecutionPlan.Sequence) plan.root()).steps()
                            .getFirst()).steps();
                    assertEquals(new ExecutionPlan.LoadStep.Located(place + "x's.csv", null, kind.equals("JSON")
                            ? DataRef.Json.RECORDS : kind.equals("Parquet") ? DataRef.Parquet.PARQUET
                                    : new DataRef.Csv(',', null, null, true, 0)), steps.getLast());
                    assertEquals(2, steps.size());
                    String entering = ((ExecutionPlan.LoadStep.Statement) steps.getFirst()).sql();
                    boolean onAStage = place.startsWith("@");
                    assertEquals(!onAStage, entering.contains("CREATE TEMPORARY STAGE \"__LANDED_1\" URL ="
                            + " 's3://bucket/a day/'; "), entering);
                    String text = text(plan);
                    String folder = onAStage ? place : "@\"__LANDED_1\"/";
                    String listed = "LIST '" + folder + "x''s.csv'; ";
                    String its = "(SELECT \"md5\" FROM TABLE(RESULT_SCAN(:SQLID)) WHERE \"name\" = 'x''s.csv' OR"
                            + " ENDSWITH(\"name\", '/x''s.csv') ORDER BY LENGTH(\"name\") LIMIT 1)";
                    assertTrue(says(text, listed + "__landed_1_checksum := " + its + "; "), text);
                    assertTrue(says(text, " FROM '" + folder + "') FILES = ('x''s.csv') FILE_FORMAT = ("), text);
                    assertTrue(says(text, " END IF; END; RAISE; END; " + listed + "SELECT CASE WHEN " + its + " IS DISTINCT FROM"
                            + " :__landed_1_checksum THEN "), text);
                    assertEquals(kind.startsWith("CSV"), says(text, " FROM '" + folder + "x''s.csv' (FILE_FORMAT =>"
                            + " '\"__LANDED_1\"') WHERE METADATA$FILE_ROW_NUMBER = 1 AND METADATA$FILE_CONTENT_KEY ="
                            + " :__landed_1_checksum LIMIT 1)"), text);
                    assertEquals(kind.equals("Parquet"), says(text, "INFER_SCHEMA(LOCATION => '" + folder + "', FILES =>"
                            + " ('x''s.csv'), "), text);
                    assertTrue(says(text, "'file_checksum', :__landed_1_checksum"), text);
                    assertFalse(text.contains("file_digest"), text);
                }
            }
        }
        ModelContext ctx = model(snapshots(TRADES), "t::Trades", "t::Cloud");
        String known = "a".repeat(64);
        String pinned = text(planned(ctx, "t::D", "t::Trades", Map.of("TRADES", at("@LANDING/a.csv", known)),
                Set.of(), null));
        assertTrue(pinned.contains("'file_digest', '" + known + "'"), pinned);
        assertFalse(pinned.contains("file_checksum"), pinned);
        String id = text(load(ctx, "a", Set.of())).replaceAll("(?s).*('[0-9a-f]{64}' AS \"ingest_request_id\").*", "$1");
        assertTrue(pinned.contains(id), id + " in: " + pinned);
    }

    /** The one text that lands a batch where each statement is a trip. */
    private static String text(ExecutionPlan plan) {
        return ((ExecutionPlan.TdsResult) ((ExecutionPlan.Sequence) plan.root()).steps().getLast()).sql().statement();
    }

    /** A materialized view is no delivery: a deployment's checks and a load pass it by, and the ingest's other datasets
     *  land as they did. A refresh lands it where a batch is sent a statement at a time, and a query reads it there; where
     *  no refresh lands one yet, both are refused by name. */
    @Test
    void aLoadPassesAViewByAndARefreshLandsIt() {
        String views = "Ingest t::Views [ BIG( |#I{t::Trades.TRADES}#->filter(r|$r.QTY > 100) ) pk=[ ID ]"
                + " writeMode=BatchMilestoned; EVERY( |#I{t::Trades.TRADES}# ) writeMode=AppendOnly; ]";
        String mixed = "Ingest t::Trades Delta<CSV> writeMode=AppendOnly [ " + TRADES
                + " TOTAL( |#I{t::Trades.TRADES}#->groupBy(~[ID], ~[ALL: x | $x.QTY : y | $y->sum()]) ) pk=[ ID ]"
                + " writeMode=BatchMilestoned; ]";
        // an ingest that says how its files write a time checks the columns of its files, which a view has none of
        String written = mixed.replace("Delta<CSV>", "Delta<CSV(timestampFormat='yyyy-MM-dd HH:mm:ss')>");
        for (String on : KEEPING) {
            ModelContext says = model(written + "\n" + views, "t::Trades, t::Views", on);
            assertEquals(List.of(), DeploymentPlanner.validate(says, "t::D"), on);
            planned(says, "t::D", "t::Trades", Map.of("TRADES", file("a.csv", "a")), Set.of(), null);
            ModelContext ctx = model(mixed + "\n" + views, "t::Trades, t::Views", on);
            assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::D"), on);
            planned(ctx, "t::D", "t::Trades", Map.of("TRADES", file("a.csv", "a")), Set.of(), null);
            refusedLoad(ctx, "t::Trades", Map.of("TRADES", file("a.csv", "a"), "TOTAL", file("b.csv", "b")), null,
                    "takes a file, or more, for each dataset the deployment t::D lands of it, [TRADES]");
            refusedLoad(ctx, "t::Views", Map.of("BIG", file("a.csv", "a")), null,
                    "the deployment t::D lands no dataset of t::Views");
            Compiler.query(ctx, "|#I{t::Trades.TRADES}#").executionPlan("t::D");
            // where no refresh lands a view yet, its database is named
            String unlanded = Map.of("t::Billed", "BigQuery").get(on);
            // a view's rows, its rows as of a batch and the record of its batches, a milestoned view's and an appended one's
            for (String view : List.of("t::Trades.TOTAL", "t::Views.BIG", "t::Views.EVERY")) {
                for (String read : List.of("|#I{" + view + "}#", "|#I{" + view + "}#" + at("{\"t__Trades\": {\"batchId\": 1},"
                        + " \"t__Views\": {\"batchId\": 1}}"), "|#I{" + view + "|metadata}#")) {
                    if (unlanded != null) {
                        assertTrue(String.valueOf(assertThrows(RuntimeException.class, () -> Compiler.query(ctx, read)
                                .executionPlan("t::D")).getMessage()).contains("the query reads the materialized view "
                                        + view + ", which a refresh does not land on " + unlanded + " yet: the deployment"
                                        + " t::D does not load it"), read);
                    } else {
                        Compiler.query(ctx, read).executionPlan("t::D");
                    }
                }
            }
            if (unlanded != null) {
                for (String ingest : List.of("t::Trades", "t::Views")) {
                    assertTrue(String.valueOf(assertThrows(RuntimeException.class, () -> HistoryPlanner.refresh(ctx, "t::D",
                            ingest, Set.of())).getMessage()).contains("the deployment t::D keeps its history on " + unlanded
                                    + ", where a refresh does not land views yet"), ingest);
                }
            } else {
                // a plan is its statements and nothing else: the same model plans the same refresh
                assertEquals(HistoryPlanner.refresh(ctx, "t::D", "t::Trades", Set.of()), HistoryPlanner.refresh(ctx, "t::D",
                        "t::Trades", Set.of()), on);
                // a snapshot kept append only is refused for a view as it is for a file
                assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.refresh(ctx,
                        "t::D", "t::Views", Set.of())).getMessage()).contains("the view t::Views.EVERY gives a snapshot of its"
                                + " function's rows"), on);
            }
            if (unlanded == null) {
                // a view reads what its deployment lands beside it
                assertTrue(String.valueOf(assertThrows(RuntimeException.class, () -> HistoryPlanner.refresh(model(mixed
                        + "\n" + views, "t::Views", on), "t::D", "t::Views", Set.of())).getMessage()).contains(
                                "reads the dataset t::Trades.TRADES: the deployment t::D does not load it"), on);
            }
            // a view's rows are its function's, and a file's are a load's
            assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.refresh(model(
                    appended(TRADES), "t::Trades", on), "t::D", "t::Trades", Set.of())).getMessage()).contains(
                            "the deployment t::D lands no materialized view of t::Trades"), on);
        }
    }

    /** Where a batch is one text, its session is in a schema, and a table whose name says none is read there. A refresh
     *  names other ingests' tables: its session is where such tables are kept, as each one's load is, whenever it names
     *  one, and in its own ingest's schema where every table it names says its own. */
    @Test
    void aRefreshInOneTextReadsATableWithNoSchemaWhereItsLoadKeepsIt() {
        String views = " [ BIG( |#I{t::Trades.TRADES}#->filter(r|$r.QTY > 100) ) pk=[ ID ] writeMode=BatchMilestoned;"
                + " EVERY( |#I{t::Trades.TRADES|incoming}#->select(~[ID, QTY]) ) writeMode=AppendOnly; ]";
        java.util.function.BiFunction<String, String, List<String>> texts = (feed, grouped) -> {
            ModelContext ctx = model(feed + "\nIngest t::Views" + grouped + views, "t::Trades, t::Views", "t::Cloud");
            ExecutionPlan plan = HistoryPlanner.refresh(ctx, "t::D", "t::Views", Set.of());
            return List.of(PlanJson.write(plan), text(plan), statements(AccessPointPlanner.deploy(ctx, "t::D")));
        };
        // the feed's load keeps its tables where a name with no schema is read
        assertTrue(PlanJson.write(planned(model(appended(TRADES), "t::Trades", "t::Cloud"), "t::D", "t::Trades",
                Map.of("TRADES", file("a.csv", "a")), Set.of(), null)).contains("BEGIN USE SCHEMA \\\"PUBLIC\\\";"));
        // the views in a dataset group of their own, the feed in none: the session is where the feed's tables are, which the
        // text names with no schema, as the deploy's is that makes them, and the views' schema with them
        List<String> mixed = texts.apply(appended(TRADES), " datasetGroup=views");
        // (whoever may make none is refused an IF NOT EXISTS too: each is asked for only where what it makes is missing)
        String entered = "BEGIN USE SCHEMA %1$s; EXCEPTION WHEN OTHER THEN CREATE SCHEMA IF NOT EXISTS %1$s; USE SCHEMA %1$s; END; ";
        assertTrue(mixed.getFirst().contains("BEGIN USE SCHEMA \\\"PUBLIC\\\"; END"), mixed.getFirst());
        assertTrue(mixed.getLast().contains("BEGIN " + entered.formatted("\"VIEWS\"") + "USE SCHEMA \"PUBLIC\"; "), mixed.getLast());
        String made = "BEGIN DESC TABLE %1$s; EXCEPTION WHEN OTHER THEN ";
        // one that may be given a column says how many of those it can be given it lacks
        String grown = "BEGIN LET ask VARCHAR := 'DESC TABLE %1$s'; LET found RESULTSET; LET lacks INTEGER := 1; BEGIN found :="
                + " (EXECUTE IMMEDIATE :ask); EXCEPTION WHEN OTHER THEN ";
        for (String table : List.of("\"TRADES\"", "\"BATCH_LOCK_T__TRADES\"", "\"VIEWS\".\"BATCH_METADATA\"", "\"VIEWS\".\"BIG\"")) {
            String making = (table.contains("BATCH_") ? made : grown).formatted(table) + (table.contains("LOCK") ? "BEGIN " : "")
                    + "Create Table if not exists " + table + "(";
            assertTrue(mixed.getLast().contains(making), making + " in " + mixed.getLast());
            assertTrue(mixed.get(1).contains(made.formatted(table) + "SELECT "), table + " asked for in " + mixed.get(1));
        }
        assertFalse(mixed.get(1).contains("Create Table"), mixed.get(1));
        for (String named : List.of("FROM \"BATCH_LOCK_T__TRADES\" AS \"l\"", "FROM \"TRADES\" AS ",
                "UPDATE \"VIEWS\".\"BATCH_LOCK_T__VIEWS\" AS ", "INSERT INTO \"VIEWS\".\"EVERY\" (")) {
            assertTrue(mixed.get(1).contains(named), named + " in " + mixed.get(1));
        }
        // each in a group of its own: every table says its schema, and the session is in the views' own
        List<String> apart = texts.apply(appended(TRADES).replace(" [", " datasetGroup=feed ["), " datasetGroup=views");
        assertTrue(apart.getLast().contains("BEGIN " + entered.formatted("\"FEED\"") + entered.formatted("\"VIEWS\"")),
                apart.getLast());
        assertTrue(apart.getFirst().contains("BEGIN BEGIN USE SCHEMA \\\"VIEWS\\\"; EXCEPTION WHEN OTHER THEN SELECT "),
                apart.getFirst());
        assertTrue(apart.get(1).contains("FROM \"FEED\".\"TRADES\" AS ") && !apart.get(1).contains("FROM \"TRADES\" AS "),
                apart.get(1));
        // neither in a group: the session is where both are
        List<String> bare = texts.apply(appended(TRADES), "");
        assertTrue(bare.getFirst().contains("BEGIN USE SCHEMA \\\"PUBLIC\\\"; END"), bare.getFirst());
    }

    /** A view's table is held to what a dataset's is, when its deployment is checked: a partition its key holds, a
     *  name the database keeps whole, a table of its own. And its function's columns are held to their names when a
     *  refresh is planned. */
    @Test
    void aViewsTableIsHeldAsADatasetsIs() {
        String trades = appended(TRADES);
        String rows = "|#I{t::Trades.TRADES}#->filter(r|$r.QTY > 100)";
        String longName = "V" + "x".repeat(63);
        for (String on : KEEPING) {
            java.util.function.Function<String, List<String>> problems = views -> DeploymentPlanner.validate(model(trades
                    + "\nIngest t::Views [ " + views + " ]", "t::Trades, t::Views", on), "t::D");
            assertEquals(List.of("the deployment t::D's materialized view t::Views.V is partitioned by [QTY]"
                    + " (ingestPartitionColumns), which its key [ID] does not hold: a key could be current in two partitions at"
                    + " once (add it to pk)"), problems.apply("V( " + rows + " ) pk=[ ID ] ingestPartitionColumns=[ QTY ]"
                            + " writeMode=BatchMilestoned;"), on);
            assertEquals(List.of("the deployment t::D keeps the datasets t::Views.V and t::Views.v in one table: put one in"
                    + " a dataset group of its own (datasetGroup=...)"), problems.apply("V( " + rows + " ) pk=[ ID ]"
                            + " writeMode=BatchMilestoned; v( " + rows + " ) pk=[ ID ] writeMode=BatchMilestoned;"), on);
            assertEquals(List.of("the deployment t::D keeps the datasets t::Trades.TRADES and t::Views.trades in one table:"
                    + " put one in a dataset group of its own (datasetGroup=...)"), problems.apply("trades( " + rows
                            + " ) pk=[ ID ] writeMode=BatchMilestoned;"), on);
            assertEquals(List.of("the deployment t::D's materialized view t::Views.batch_metadata is named as a table of"
                    + " lite's own on a history target"), problems.apply("batch_metadata( " + rows + " ) pk=[ ID ]"
                            + " writeMode=BatchMilestoned;"), on);
            if (!on.equals("t::Billed")) {
                // a column its function names as one its history adds, in other letters
                assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.refresh(model(
                        trades + "\nIngest t::Views [ V( " + rows + "->rename(~QTY, ~Lake_In_Id) ) pk=[ ID ]"
                                + " writeMode=BatchMilestoned; ]", "t::Trades, t::Views", on), "t::D", "t::Views", Set.of()))
                        .getMessage()).contains("the view t::Views.V's function gives a column that is named Lake_In_Id,"
                                + " to a database the name of a column its history adds, whatever its letters' case"), on);
            }
            List<String> cut = problems.apply(longName + "( " + rows + " ) pk=[ ID ] writeMode=BatchMilestoned;");
            if (on.equals("t::Server")) {
                assertEquals(List.of("the deployment t::D's materialized view t::Views." + longName + " has the name "
                        + longName + ", of which a Postgres database keeps the first 63 bytes: two such names could be one"
                        + " there"), cut, on);
                // a column its function names, held when the refresh is planned
                String column = "C" + "x".repeat(63);
                assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.refresh(model(
                        trades + "\nIngest t::Views [ V( " + rows + "->extend(~" + column + ": r | $r.QTY) ) pk=[ ID ]"
                                + " writeMode=BatchMilestoned; ]", "t::Trades, t::Views", on), "t::D", "t::Views", Set.of()))
                        .getMessage()).contains("the view t::Views.V's function gives a column that has the name " + column
                                + ", of which a Postgres database keeps the first 63 bytes"), on);
            } else {
                assertEquals(List.of(), cut, on);
            }
        }
    }

    private static ExecutionPlan load(ModelContext ctx, String digest, Set<String> mayBeEmpty) {
        return planned(ctx, "t::D", "t::Trades", Map.of("TRADES", file("a.csv", digest)), mayBeEmpty, null);
    }

    private static final String KEPT = "Ingest t::Log Delta<CSV> writeMode=AppendOnly [ LOG( ID: BigInt[1], NOTE: Varchar(8) )"
            + " pk=[ ID ]; ]\n" + snapshots(TRADES);

    private static String sql(ModelContext ctx, String query) {
        return ((ExecutionPlan.TdsResult) Compiler.query(ctx, query).executionPlan("t::D").root()).sql().statement();
    }

    private static String at(String vector) {
        return "->forVectorJSON('" + vector + "')";
    }

    private static final String AT = at("{\"t__Trades\": {\"batchId\": 102}, \"t__Log\": {\"batchId\": 7}}");

    /** A read as of a batch is the filter on the two columns a batch writes, the same on a milestoned table and on an
     *  appended one, whose read shows neither column; each ingest is read at its own batch. */
    @Test
    void aReadAsOfABatchIsAFilterOnTheColumnsABatchWrites() {
        for (String on : KEEPING) {
            ModelContext ctx = model(KEPT, "t::Log, t::Trades", on);
            String trades = "|#I{t::Trades.TRADES}#";
            assertEquals("select t0.id as id, t0.qty as qty, t0.lake_digest as lake_digest, t0.lake_in_id as lake_in_id,"
                    + " 999999999 as lake_out_id\nfrom trades as t0\nwhere t0.lake_in_id <= 102 and t0.lake_out_id >= 102",
                    sql(ctx, trades + AT).toLowerCase(java.util.Locale.ROOT).replace("\"", "").replace("`", ""), on);
            assertEquals(sql(ctx, trades + AT), sql(ctx, "|#>{t::Trades.TRADES}#" + AT), on);
            assertEquals(sql(ctx, trades + AT), sql(ctx, "|meta::lakehouse::forVectorJSON(#I{t::Trades.TRADES}#,"
                    + " '{\"t__Trades\": {\"batchId\": 102}}')"), on);
            String log = sql(ctx, "|#I{t::Log.LOG}#" + AT).toLowerCase(java.util.Locale.ROOT).replace("\"", "").replace("`", "");
            assertEquals("select t0.id as id, t0.note as note\nfrom log as t0\nwhere t0.lake_in_id <= 7 and t0.lake_out_id"
                    + " >= 7", log, on);
            String both = sql(ctx, trades + "->join(#I{t::Log.LOG}#->rename(~ID, ~LOG), JoinKind.INNER, {a, b|$a.QTY =="
                    + " $b.LOG})" + AT).toLowerCase(java.util.Locale.ROOT).replace("\"", "").replace("`", "");
            assertTrue(both.contains("where t0.lake_in_id <= 102 and t0.lake_out_id >= 102") && both.contains(
                    "where t2.lake_in_id <= 7 and t2.lake_out_id >= 7"), both);
        }
    }

    /** A history target keeps an appended dataset's table with no key, since a later batch may bring one again: a count
     *  of the rows of one key is counted there, never written as 1. A milestoned table's key, with the batch a row came
     *  in, holds. */
    @Test
    void anAppendedDatasetsKeyIsNoKeyOfTheTableAHistoryTargetKeeps() {
        for (String on : KEEPING) {
            ModelContext ctx = model(KEPT, "t::Log, t::Trades", on);
            String counted = "->extend(over(~%s), ~n:{p,w,r|1}:y|$y->count())";
            assertTrue(sql(ctx, "|#I{t::Log.LOG}#" + counted.formatted("ID")).contains("COUNT(*) OVER (PARTITION BY"), on);
            assertTrue(sql(ctx, "|#>{t::Log.LOG}#" + counted.formatted("ID")).contains("COUNT(*) OVER (PARTITION BY"), on);
            assertTrue(sql(ctx, "|#I{t::Trades.TRADES}#" + counted.formatted("ID")).contains("COUNT(*) OVER (PARTITION BY"),
                    on);
            assertTrue(sql(ctx, "|#I{t::Trades.TRADES}#" + counted.formatted("[ID, LAKE_IN_ID]")).contains(" 1 AS "), on);
        }
    }

    /** The record of a dataset's batches is its rows of the table beside the dataset's, nine columns none of which is
     *  sure to hold a value, as legend-studio types them. */
    @Test
    void aDatasetsBatchesAreItsRowsOfTheRecordBesideItsTable() {
        ModelContext ctx = model(KEPT.replace("Snapshot<CSV>", "Snapshot<CSV> datasetGroup=desk"), "t::Log, t::Trades",
                "t::File");
        ExecutionPlan.TdsResult read = (ExecutionPlan.TdsResult) Compiler.query(ctx, "|#I{t::Trades.TRADES|metadata}#")
                .executionPlan("t::D").root();
        assertEquals(List.of("table_name String", "batch_start_ts_utc DateTime", "batch_end_ts_utc DateTime",
                "batch_status String", "table_batch_id Integer", "ingest_request_id String", "batch_source_info Variant",
                "additional_metadata Variant", "batch_statistics Variant"), read.columns().stream().map(c -> c.name() + " "
                        + c.type().substring(c.type().lastIndexOf(':') + 1)).toList());
        assertTrue(read.columns().stream().allMatch(c -> c.multiplicity().toString().contains("0")), read.columns()
                .toString());
        assertTrue(read.sql().statement().contains("FROM \"desk\".\"batch_metadata\" AS t0\nWHERE CAST((t0.additional_metadata ->>"
                + " 'ingest') AS VARCHAR) = 't::Trades' AND CAST((t0.additional_metadata ->> 'dataset') AS VARCHAR) ="
                + " 'TRADES'"), read.sql().statement());
        assertTrue(sql(ctx, "|#I{t::Log.LOG|metadata}#").contains("FROM batch_metadata AS t0\n"));
    }

    /** A read as of a batch reads no variable made outside its relation, whatever it holds and whatever it is named: its
     *  rows, or the value worked out of them, were not read as of the batch. A variable made inside is read. (A
     *  function's, a class's and a plain table's: parser.IngestAccessorTest.) */
    @Test
    void aReadAsOfABatchReadsNoVariableMadeOutsideItsRelation() {
        ModelContext ctx = model(KEPT, "t::Log, t::Trades", "t::File");
        String log = "#I{t::Log.LOG}#";
        String outside = "was made outside it, and what it holds was not read as of the batch";
        // a relation, under the name a lambda inside gives its row, and under a join's
        refusedRead(ctx, "{|let rows = " + log + "->filter(r|$r.ID > 1); $rows" + AT + ";}", "$rows " + outside);
        refusedRead(ctx, "{|let r = " + log + "; $r" + AT + ";}", "$r " + outside);
        refusedRead(ctx, "{|let r = " + log + "; $r->filter(r|$r.ID > 1)" + AT + ";}", "$r " + outside);
        refusedRead(ctx, "{|let r = #I{t::Trades.TRADES}#; $r->filter(r|$r.QTY > 1)" + AT + ";}", "$r " + outside);
        refusedRead(ctx, "{|let a = " + log + "; $a->join(#I{t::Trades.TRADES}#->rename(~ID, ~X), JoinKind.INNER,"
                + " {a, b|$a.ID == $b.QTY})" + AT + ";}", "$a " + outside);
        // a value worked out of rows read as they are now, and one the query is given
        refusedRead(ctx, "{|let n = " + log + "->size(); " + log + "->filter(x|$x.ID < $n)" + AT + ";}", "$n " + outside);
        refusedRead(ctx, "{n: Integer[1]|" + log + "->filter(x|$x.ID < $n)" + AT + "}", "$n " + outside,
                "apply forVectorJSON to the dataset's read itself, and write the rest after it");
        // written after the call, either is read; and so is every variable made inside the relation
        String at = "\nWHERE t0.LAKE_IN_ID <= 7 AND t0.LAKE_OUT_ID >= 7";
        assertTrue(sql(ctx, "{n: Integer[1]|" + log + AT + "->filter(x|$x.ID < $n)}").contains(at));
        assertTrue(sql(ctx, "{|let n = " + log + "->size(); " + log + AT + "->filter(x|$x.ID < $n);}").contains(at));
        assertTrue(sql(ctx, "|" + log + "->filter(r|$r.ID > 1)->extend(~NEXT: r|$r.ID + 1)->filter(x|let k = $x.NEXT + 1;"
                + " $k > 3;)" + AT).contains(at));
        // a match's branch names its value itself, with an argument beside it or without
        for (String matched : List.of("->filter(x|$x.ID->match([i:Integer[1]|$i > 1]))",
                "->filter(x|$x.ID->match([s:String[1]|false, i:Integer[1]|$i > 1]))",
                "->filter(x|$x.ID->match([{i:Integer[1], k:Integer[1]|$i > $k}], 3))",
                "->extend(~N: x|$x.NOTE->match([s:String[1]|$s, a:Any[*]|'none']))")) {
            assertTrue(sql(ctx, "|" + log + matched + AT).contains(at), matched);
        }
    }

    private static void refusedRead(ModelContext ctx, String query, String... words) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> sql(ctx, query), query);
        for (String word : words) {
            assertTrue(String.valueOf(e.getMessage()).contains(word), word + " in: " + e.getMessage());
        }
    }

    @Test
    void aVectorThatDoesNotGiveEachIngestReadItsBatchIsRefusedByName() {
        ModelContext ctx = model(KEPT, "t::Log, t::Trades", "t::File");
        String log = "|#I{t::Log.LOG}#";
        String shape = "forVectorJSON's vector is a JSON object that gives each ingest its batch";
        refusedRead(ctx, log + at("{\"t__Trades\": {\"batchId\": 102}}"), "names no batch of the ingest t::Log",
                "[t__Trades]", "\"t__Log\"");
        refusedRead(ctx, log + at("{\"t::Log\": {\"batchId\": 1}}"), "names no batch of the ingest t::Log");
        refusedRead(ctx, log + at("t__Log"), shape, "is not JSON");
        refusedRead(ctx, log + at("[1]"), shape, "is no object");
        for (String given : List.of("7", "{\"batchId\": \"7\"}", "{\"batchId\": 7.5}", "{\"batch\": 7}", "{}",
                "{\"batchId\": 7, \"watermark\": 1}", "null")) {
            refusedRead(ctx, log + at("{\"t__Log\": " + given + "}"), shape, "what it gives \"t__Log\" is not");
        }
        refusedRead(ctx, log + at("{\"t__Log\": {\"batchId\": 0}}"), "the batch 0", "numbered from 1");
        refusedRead(ctx, log + at("{\"t__Log\": {\"batchId\": 999999999}}"), "the batch 999999999", "no batch has closed");
        refusedRead(ctx, "{v: String[1]|#I{t::Log.LOG}#->forVectorJSON($v)}", "where they are written", "in a variable");
        refusedRead(ctx, log + AT + AT, "is a dataset's history already");
        refusedRead(ctx, "|#I{t::Log.LOG|metadata}#" + AT, "is a dataset's history already");
        // a vector may name ingests the relation does not read
        assertEquals(sql(ctx, log + at("{\"t__Log\": {\"batchId\": 7}}")), sql(ctx, log + AT));
    }

    /** A query on a deployment with a history target alone runs there; a page opens its tables on Postgres, and on a
     *  database it has no road to lists them with why it opens none. */
    @Test
    void aQueryOnADeploymentThatKeepsHistoryAloneRunsOnIt() {
        ModelContext ctx = model(appended(TRADES), "t::Trades", "t::Server");
        ExecutionPlan plan = Compiler.query(ctx, "|#I{t::Trades.TRADES}#").executionPlan("t::D");
        ExecutionPlan.Database on = ((ExecutionPlan.TdsResult) plan.root()).sql().target().database();
        assertEquals("t::Server", ((ExecutionPlan.Database.Declared) on).connection().qualifiedName());
        assertEquals(List.of(new DeploymentPlanner.Table("t::Trades", "TRADES", false, false, false, List.of("t::D"), null)),
                DeploymentPlanner.tables(ctx));
        assertEquals(List.of(new DeploymentPlanner.Table("t::Trades", "TRADES", false, false, false, List.of(),
                "the deployment t::D keeps its history alone, with no live tables to open")),
                DeploymentPlanner.tables(model(appended(TRADES), "t::Trades", "t::Billed")));
        assertEquals(List.of(), DeploymentPlanner.onConnect(ctx, "t::D"));
        assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> DeploymentPlanner.deephaven(ctx,
                "t::D")).getMessage()).contains("the deployment t::D has no live target"));
    }

    /** A deployment that keeps its history alone, on a database a page has one of its own of, is a place a page opens its
     *  datasets and its views. */
    @Test
    void aPageOpensTheTablesOfAHistoryItsOwnDatabaseKeeps() {
        ModelContext ctx = model(appended(TRADES) + "\nIngest t::Views [ BIG( |#I{t::Trades.TRADES}#->filter(r|$r.QTY > 100) )"
                + " pk=[ ID ] writeMode=BatchMilestoned; ]", "t::Trades, t::Views", "t::File");
        assertEquals(List.of(new DeploymentPlanner.Table("t::Trades", "TRADES", false, false, false, List.of("t::D"), null),
                new DeploymentPlanner.Table("t::Views", "BIG", false, true, false, List.of("t::D"), null)), DeploymentPlanner.tables(ctx));
        assertEquals(java.util.Set.of("t::D"), DeploymentPlanner.histories(ctx).keySet());
        assertEquals(java.util.Map.of(), DeploymentPlanner.histories(model(appended(TRADES), "t::Trades", "t::Server")));
    }
}
