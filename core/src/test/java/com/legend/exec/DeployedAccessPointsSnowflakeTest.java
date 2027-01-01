// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.caller.SignIn;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.result.Output;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.AfterEach;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link DeployedAccessPoints} on the Snowflake account whose properties file the run names ({@code SnowflakeBackend}):
 *  one database for every test, each in schemas of its own. A deploy signs in by itself; a reader is the suite's one
 *  session, its settings put back after each read. */
class DeployedAccessPointsSnowflakeTest extends DeployedAccessPoints {

    private final List<String> made = new ArrayList<>();

    @Override
    DatabaseType type() {
        return DatabaseType.Snowflake;
    }

    @Override
    Db database() {
        String own = "lite_ap_" + UUID.randomUUID().toString().substring(0, 8);
        made.add(own.toUpperCase(Locale.ROOT));
        Properties p = TestBackends.cloudAccounts();
        // the account's name, its region and its cloud
        Matcher address = Pattern.compile("//([^.]+)\\.([^.]+)\\.([^.]+)\\.snowflakecomputing\\.com/.*[?&]role=([^&]+)").matcher(
                p.getProperty("snowflake.url"));
        assertTrue(address.find(), "the account's address says its region, its cloud and a role");
        return new Db("""
                type: Snowflake;
                specification: Snowflake { name: '%s'; account: '%s'; warehouse: '%s'; region: '%s'; cloudType: '%s'; role: '%s'; };
                auth: SnowflakePublic { publicUserName: '%s'; privateKeyVaultReference: 'KEY'; passPhraseVaultReference: 'PHRASE'; };
                """.formatted(p.getProperty("snowflake.database"), address.group(1), p.getProperty("snowflake.warehouse"),
                address.group(2), address.group(3), address.group(4), p.getProperty("snowflake.property.user")), own,
                own.toUpperCase(Locale.ROOT));
    }

    @Override
    Map<String, String> environment() throws IOException {
        Properties p = TestBackends.cloudAccounts();
        return Map.of("KEY", Files.readString(Path.of(p.getProperty("snowflake.property.private_key_file"))), "PHRASE",
                p.getProperty("snowflake.property.private_key_file_pwd"));
    }

    @Override
    boolean offsetsAreConstants() {
        return true;
    }

    @Override
    boolean readsAComparedKeyAgain() {
        return false;
    }

    /** The suite's session. Its rows come as JSON, which the driver reads in any Java. */
    private static Fixture account() {
        Fixture account = Fixture.on(TestBackends.of(DatabaseType.Snowflake).openSession());
        account.execute("ALTER SESSION SET JDBC_QUERY_RESULT_FORMAT = 'JSON'");
        return account;
    }

    @AfterEach
    void drop() {
        for (String own : made) {
            for (List<String> schema : account().texts("SHOW TERSE SCHEMAS LIKE '" + own + "%' ->> SELECT \"name\" FROM $1")) {
                account().execute("DROP SCHEMA " + schema.getFirst());
            }
        }
    }


    @Override
    Sessions.Session session(Project p) {
        account();
        return TestBackends.of(DatabaseType.Snowflake).openSession();
    }

    /** {@inheritDoc} Its server signs in to no such database, so on the suite's session. */
    @Override
    void answer(Project p, com.legend.compiler.element.ModelContext model, String deployment, String query,
            Output output) throws IOException {
        account();
        try (Sessions.Session held = session(p)) {
            Execution.run(Compiler.query(model, query), deployment, SessionSource.given(held), PlanSessions.refusing("a read"),
                    ProductRun.Establish.AS_GIVEN, output);
        }
    }

    /** {@inheritDoc} A function's Decimal has eighteen digits after its point here, and so has what is worked out from it. */
    @Override
    String worked(String value) {
        return value + "." + "0".repeat(18);
    }

    /** A value handed to a query is handed on to the function, a constant to it where one alone is taken. */
    @org.junit.jupiter.api.Test
    void aQuerysOwnParameterIsGivenToTheFunction() throws Exception {
        Project p = new Project(database(), FIRST + ", nth: LH(n: Integer[1]|#I{%1$s::Trades.TRADE}#->latest()->extend(over("
                + "ascending(~ID)), ~[A: {p,w,r|$p->nth($w, $r, $n).VENUE}])->select(~[ID, A]))");
        p.load(TRADES);
        p.deploy();
        assertEquals(List.of("2,XNYS"), given(p, "{venue: String[1], since: StrictDate[1]|#P{" + p.point("at") + "($venue, $since)}#"
                + "->select(~[ID, VENUE])}", Map.of("venue", "XNYS", "since", java.time.LocalDate.of(2026, 1, 1))));
        assertEquals(List.of("1,", "2,XNYS", "3,XNYS"), inOrder(given(p, "{n: Integer[1]|#P{" + p.point("nth") + "($n)}#}",
                Map.of("n", 2L))));
    }

    private List<String> given(Project p, String query, Map<String, ?> values) throws IOException {
        java.io.StringWriter out = new java.io.StringWriter();
        try (Sessions.Session held = session(p)) {
            ProductRun.run(Compiler.query(p.ctx, query).executionPlan(p.deployment()), SessionSource.given(held), PlanSessions.refusing(
                    "a read"), ProductRun.Establish.AS_GIVEN, values, new Output.Csv(out), com.legend.result.Batcher.DEFAULT_CAPACITY,
                    UUID.randomUUID());
        }
        return out.toString().lines().skip(1).toList();
    }

    @Override
    List<String> read(Project p, String zone, String sql) {
        Fixture asked = account();
        asked.execute("ALTER SESSION SET TIMEZONE = '" + zone + "', WEEK_START = 7");
        try {
            return asked.texts(sql).stream().map(r -> String.join(",", r)).toList();
        } finally {
            asked.execute("ALTER SESSION SET TIMEZONE = 'UTC', WEEK_START = 1");
        }
    }

    /** {@inheritDoc} The suite's session, given each setting and put back as it was. */
    @Override
    List<String> readAsAStranger(Project p, String zone, List<String> columns, String from) {
        return otherwise(strangers(zone), false, () -> account().texts("SELECT " + String.join(", ", columns) + " FROM "
                + from + " ORDER BY 1").stream().map(r -> String.join(",", r)).toList());
    }

    /** {@code read}'s answer in the suite's session given each of {@code others} first, and after them lite's own setup
     *  where {@code thenLitesSetup}; the session is lite's own again afterwards. */
    private static <T extends @com.legend.base.Nullable Object> T otherwise(Map<String, String> others, boolean thenLitesSetup, java.util.function.Supplier<T> read) {
        Fixture asked = account();
        asked.execute("ALTER SESSION SET " + String.join(", ", others.entrySet().stream().map(e -> e.getKey() + " = "
                + e.getValue()).toList()));
        try {
            if (thenLitesSetup) {
                litesOwnSetup().forEach(asked::execute);
            }
            return read.get();
        } finally {
            asked.execute("ALTER SESSION UNSET " + String.join(", ", others.keySet()));
            litesOwnSetup().forEach(asked::execute);
        }
    }

    /** What a session of lite's is given when it opens. */
    private static List<String> litesOwnSetup() {
        return java.util.Objects.requireNonNull(com.legend.database.Databases.dialect(DatabaseType.Snowflake)).sessionSetup();
    }

    /** A session that had other formats for a date, a time of day and a date-time before lite set it up, as an account,
     *  a user or a role can give one, answers lite's own queries as a default session does: lite's setup names the
     *  formats its statements are written for. The second set reads a written date as another date and says nothing,
     *  where the first refuses it. */
    @org.junit.jupiter.api.Test
    void litesOwnQueriesAnswerTheSameWhateverFormatsTheirSessionHad() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        String rows = "|#I{" + p.database.own() + "::Trades.TRADE}#->latest()";
        Map<String, String> queries = new java.util.LinkedHashMap<>();
        queries.put("a written date", rows + "->filter(t|$t.DAY >= %2026-12-22)->select(~[ID])");
        queries.put("a written date-time", rows + "->filter(t|$t.SEEN > %2026-12-22T09:30:00)->select(~[ID])");
        queries.put("days to a written date", rows + "->extend(~[N: t|dateDiff($t.DAY->toOne(), %2026-12-10,"
                + " DurationUnit.DAYS)])->select(~[ID, N])");
        queries.put("a written time of day", rows + "->extend(~[T: t|if($t.ID > 1, |%10:30:00, |%11:00:00)->toString()])"
                + "->select(~[ID, T])");
        queries.put("a date's and a time of day's text", rows + "->extend(~[D: t|$t.DAY->toOne()->toString(),"
                + " T: t|$t.SEEN->toOne()->cast(@StrictTime)->toString()])->select(~[ID, D, T])");
        queries.put("a text read as a date", rows + "->extend(~[P: t|'2026-12-10'->parseDate()->toString()])->select(~[ID, P])");
        queries.put("a date-time made into a document", rows + "->extend(~[V: t|$t.SEEN->toOne()->toVariant(),"
                + " S: t|$t.SEEN->toOne()->toVariant()->to(@String)])->select(~[ID, V, S])");
        // each in the order of its trades
        queries.replaceAll((name, query) -> query + "->sort(ascending(~ID))");
        Map<String, List<String>> plain = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, String> q : queries.entrySet()) {
            plain.put(q.getKey(), p.query(q.getValue()));
        }
        assertEquals(List.of("1,-14", "2,-13", "3,-10"), plain.get("days to a written date"));
        assertEquals(List.of("1,11:00:00", "2,10:30:00", "3,10:30:00"), plain.get("a written time of day"));
        assertEquals(List.of("1,2026-12-24,10:00:00", "2,2026-12-23,11:30:00", "3,2026-12-20,09:00:00"),
                plain.get("a date's and a time of day's text"));
        assertEquals(List.of("1,\"\"\"2026-12-24 10:00:00.000\"\"\",2026-12-24 10:00:00.000",
                "2,\"\"\"2026-12-23 11:30:00.000\"\"\",2026-12-23 11:30:00.000",
                "3,\"\"\"2026-12-20 09:00:00.000\"\"\",2026-12-20 09:00:00.000"), plain.get("a date-time made into a document"));
        Map<String, String> refusing = new java.util.LinkedHashMap<>();
        refusing.put("DATE_INPUT_FORMAT", "'DD/MM/YYYY'");
        refusing.put("TIME_INPUT_FORMAT", "'HH12:MI:SS AM'");
        refusing.put("TIMESTAMP_INPUT_FORMAT", "'DD/MM/YYYY HH24:MI:SS'");
        refusing.put("DATE_OUTPUT_FORMAT", "'DD/MM/YYYY'");
        refusing.put("TIME_OUTPUT_FORMAT", "'HH12:MI AM'");
        refusing.put("TIMESTAMP_NTZ_OUTPUT_FORMAT", "'DD/MM/YYYY HH24:MI'");
        Map<String, String> misreading = new java.util.LinkedHashMap<>();
        misreading.put("DATE_INPUT_FORMAT", "'YYYY-DD-MM'");
        misreading.put("TIMESTAMP_INPUT_FORMAT", "'YYYY-DD-MM\"T\"HH24:MI:SS'");
        for (Map<String, String> others : List.of(refusing, misreading)) {
            for (Map.Entry<String, String> q : queries.entrySet()) {
                assertEquals(plain.get(q.getKey()), otherwise(others, true, () -> {
                    try {
                        return p.query(q.getValue());
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }), q.getKey() + " after " + others);
            }
        }
    }

    /** A statement that a page sends alone ({@code sql.dialect.SnowflakeLoneStatements}) asks nothing of its session: each
     *  of these, in a session that has every one of {@link #strangers} and was never set up by lite, answers what a session
     *  of lite's does. Between them they hold every form that such a statement may hold. */
    @org.junit.jupiter.api.Test
    void aStatementThatGoesAloneAnswersTheSameWhateverItsSessionIsSetTo() throws Exception {
        Project p = new Project(database(), points());
        loadPoints(p, "TS,SYMBOL,DATA\n2026-12-22 09:30:00,XLON,\"{\"\"name\"\":\"\"a name\"\",\"\"o\"\":{\"\"b\"\":1,\"\"a\"\":[1.50,null]},\"\"l\"\":[\"\"x y\"\",{\"\"c\"\":true}],\"\"px\"\":1.5}\"\n2026-12-22 09:31:00,CD,"
                + "\"{\"\"name\"\":\"\"a name\"\",\"\"o\"\":{\"\"b\"\":1,\"\"a\"\":[1.50,null]},\"\"l\"\":[\"\"x y\"\",{\"\"c\"\":true}],\"\"px\"\":2.5}\"\n");
        p.deploy();
        com.legend.compiler.element.ModelContext classes = classes(p.database);
        // of a product what is deployed, and, as a deploy reads it, what its own query asks of the tables
        String asDeployed = "as it is deployed ";
        java.util.function.Function<String, com.legend.executionplan.ExecutionPlan.Sql> planned = query ->
                query.startsWith(asDeployed) ? sql(p, p.deployment(), query.substring(asDeployed.length())) : query.contains(".all()")
                        ? ((com.legend.executionplan.ExecutionPlan.TdsResult) Compiler.query(classes, query).plan(p.database.own()
                                + "::Classes").plan().root()).sql() : sql(p.ctx.onHistoryOf(p.deployment()), p.deployment(), query);
        List<String> asked = new java.util.ArrayList<>();
        // one that holds a table written in it is sent after its session's settings, as before
        read().entrySet().stream().filter(e -> !e.getKey().equals("written")).forEach(e -> asked.add("|#P{" + p.point(e.getKey()) + (e.getKey().equals("up_to") ? "(2)" : "") + "}#->select(~["
                + String.join(", ", e.getValue()) + "])"));
        asked.add("|#P{" + p.point("whole") + "}#");
        aGridsQueries().forEach(query -> asked.add(query.formatted(p.database.own())));
        for (String query : List.of("->filter(t|$t.qty > 1)->project(~[id: t|$t.id, word: t|$t.word, day: t|$t.day])",
                "->filter(t|$t.ticks->exists(k|$k.symbol == 'XLON'))->project(~[id: t|$t.id, n: t|$t.ticks.symbol->count()])")) {
            asked.add("|" + p.database.own() + "::Trade.all()" + query);
        }
        asked.addAll(List.copyOf(asked).stream().filter(query -> query.startsWith("|#P{")).map(asDeployed::concat).toList());
        com.legend.sql.dialect.SqlDialect dialect = com.legend.database.Databases.dialect(type());
        java.util.Set<Object> read = new java.util.LinkedHashSet<>();
        Map<String, List<List<String>>> lites = new java.util.LinkedHashMap<>();
        Map<String, String> sent = new java.util.LinkedHashMap<>();
        asked.forEach(query -> {
            com.legend.executionplan.ExecutionPlan.Sql sql = planned.apply(query);
            assertEquals(Map.of("TIMEZONE", "UTC"), sql.alone(), query);
            // every value of its rows and their number, whichever way the session would show them
            String rows = "SELECT CAST(COUNT(*) AS VARCHAR), CAST(HASH_AGG(*) AS VARCHAR) FROM (" + sql.statement() + ")";
            sent.put(query, rows);
            lites.put(query, account().texts(rows));
            assertTrue(!lites.get(query).getFirst().getFirst().equals("0"), query);
            read.addAll(all(com.legend.sql.dialect.StatementForms.of(com.legend.sql.dialect.PassedTrees.passed(dialect,
                    java.util.Objects.requireNonNull(sql.tree())))));
        });
        for (String zone : ZONES) {
            otherwise(strangers(zone), false, () -> {
                Fixture stranger = Fixture.on(TestBackends.of(DatabaseType.Snowflake).openSession());
                sent.forEach((query, rows) -> assertEquals(lites.get(query), stranger.texts(rows), query + " in " + zone));
                return null;
            });
        }
        // a value handed to a statement keeps it from going alone, a date-time's text is written as a format's, and a pivot
        // as groups
        read.addAll(List.of(com.legend.sql.SqlExpr.PlanParam.class, com.legend.sql.SqlFn.DATETIME_TO_TEXT, "a Pivot",
                "a given list counted", "a given list held to written texts", "a table of written texts and whole numbers"));
        // what is drawn is another at each reading: whatIsDrawnAtRandomIsDrawnAfreshAtEachReading's strangers read both
        read.addAll(List.of(com.legend.sql.SqlFn.RANDOM, com.legend.sql.SqlFn.GUID));
        assertEquals(java.util.Set.of(), difference(all(com.legend.sql.dialect.PassedTrees.goingAlone()), read),
                "a form that a statement may hold and go alone, which none here holds");
    }

    private static com.legend.executionplan.ExecutionPlan.Sql sql(Project p, String deployment, String query) {
        return sql(p.ctx, deployment, query);
    }

    private static com.legend.executionplan.ExecutionPlan.Sql sql(com.legend.compiler.element.ModelContext model, String deployment,
            String query) {
        return ((com.legend.executionplan.ExecutionPlan.TdsResult) Compiler.query(model, query).plan(deployment).plan().root())
                .sql();
    }

    /** What lite sends for a product names what is deployed for it and none of its tables, nor the record of their batches: a
     *  right on the product is enough, which one user cannot show. Before it is deployed it is refused by its name, of a
     *  reader who has the tables. */
    @org.junit.jupiter.api.Test
    void aProductIsReadByWhatIsDeployedForItAlone() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        String own = p.database.own();
        String desk = own.toUpperCase(Locale.ROOT) + "__DESK.";
        for (Map.Entry<String, String> one : Map.of("trades}#", own + "::Desk.trades (" + desk + "TRADES)", "at('XLON', %2026-01-01)}#",
                own + "::Desk.at (" + desk + "AT(VARCHAR, DATE))").entrySet()) {
            String said = String.valueOf(org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.DataError.class, () ->
                    p.query("|#P{" + own + "::Desk." + one.getKey())).getMessage());
            assertTrue(said.startsWith(one.getValue() + " is not there as this model has it, or this account may not read it: deploy "
                    + p.deployment() + " first, or ask for access to it. The database says: SQL compilation error:"), said);
        }
        p.deploy();
        ofTheProduct(own).forEach((query, rows) -> {
            String sent = sql(p, p.deployment(), query).statement().toUpperCase(Locale.ROOT).replace("\"", "");
            assertTrue(sent.contains(desk), sent);
            // its tables are in the schema named as the test's own package
            assertTrue(!sent.replace(desk, "").contains(own.toUpperCase(Locale.ROOT)) && !sent.contains("BATCH_METADATA"), sent);
            try {
                assertEquals(rows, p.query(query), query);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    /** Whoever may not use the database the product is in is told the product's name all the same: here a session of the one
     *  user's without their roles. */
    @org.junit.jupiter.api.Test
    void aReaderWhoMayNotUseTheDatabaseIsToldTheProductsName() throws Exception {
        Project p = new Project(database(), FIRST);
        p.load(TRADES);
        p.deploy();
        String own = p.database.own();
        account();
        try (Sessions.Session held = session(p)) {
            Fixture theirs = Fixture.on(held);
            String role = theirs.texts("SELECT CURRENT_ROLE()").getFirst().getFirst();
            theirs.executeAll("USE ROLE PUBLIC", "USE SECONDARY ROLES NONE");
            try {
                for (String read : List.of("trades", "at('XLON', %2026-01-01)")) {
                    String said = String.valueOf(org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.DataError.class, () ->
                            Execution.run(Compiler.query(p.ctx, "|#P{" + own + "::Desk." + read + "}#"), p.deployment(),
                                    SessionSource.given(held), PlanSessions.refusing("a read"), ProductRun.Establish.AS_GIVEN,
                                    new Output.Csv(new java.io.StringWriter()))).getMessage());
                    assertTrue(said.startsWith(own + "::Desk." + read.replaceAll("\\(.*", "") + " (" + own.toUpperCase(Locale.ROOT)
                            + "__DESK.") && said.contains("or this account may not read it: deploy " + p.deployment()
                            + " first, or ask for access to it. The database says: "), said);
                }
            } finally {
                theirs.executeAll("USE ROLE " + role, "USE SECONDARY ROLES ALL");
            }
        }
    }

    /** What a grid asks of the trades: its rows, its groups by each of its aggregates, and its window columns. */
    private static List<String> aGridsQueries() {
        String trades = "|#I{%1$s::Trades.TRADE}#->latest()->select(~[ID, VENUE, QTY, DAY, PX, SEEN, OK])";
        String byOk = "->extend(over(~OK, ascending(~ID)), ~[r: {p,w,r|";
        return List.of(trades + "->select(~[ID])->extend(~[WHO: t|currentUserId()])", trades + "->sort(ascending(~DAY))->limit(2)", trades + "->sort(descending(~VENUE))->slice(1, 3)",
                trades + "->concatenate(" + trades.substring(1) + "->filter(t|$t.DAY == %%2026-12-23))",
                trades + "->join(" + trades.substring(1) + "->select(~[ID, PX])->filter(t|$t.ID > 1)->rename(~ID, ~other)->rename(~PX, ~its),"
                        + " JoinKind.LEFT, {a, b|$a.ID == $b.other})",
                trades + "->groupBy(~[OK], ~[ids: x|$x.ID : y|$y->sum(), px: x|$x.PX : y|$y->sum(), one: x|$x.VENUE : y|$y->uniqueValueOnly(),"
                        + " mid: x|$x.PX : y|$y->median(), q1: x|$x.QTY : y|$y->percentile(0.25), all: x|$x.VENUE : y|$y->joinStrings(',')])",
                trades + "->groupBy(~[OK], ~[a: x|$x.ID : y|$y->average(), b: x|$x.PX : y|$y->average(), c: x|$x.QTY : y|$y->average()])",
                trades + "->groupBy(~[OK], ~[a: x|$x.QTY : y|$y->stdDevSample(), b: x|$x.QTY : y|$y->stdDevPopulation(),"
                        + " c: x|$x.QTY : y|$y->varianceSample(), d: x|$x.QTY : y|$y->variancePopulation()])",
                trades + "->groupBy(~[OK], ~[a: x|rowMapper($x.QTY, $x.ID) : y|$y->corr(), b: x|rowMapper($x.QTY, $x.ID) : y|$y->covarSample(),"
                        + " c: x|rowMapper($x.QTY, $x.ID) : y|$y->covarPopulation(), d: x|rowMapper($x.ID, $x.QTY) : y|$y->maxBy(),"
                        + " e: x|rowMapper($x.ID, $x.QTY) : y|$y->minBy()])",
                trades + "->groupBy(~[OK], ~[n: x|$x.ID : y|$y->count()])->filter(g|$g.n > 1)",
                trades + byOk + "$p->rowNumber($r)}])->filter(x|$x.r <= 1)", trades + byOk + "$p->rank($w, $r)}])",
                trades + byOk + "$p->denseRank($w, $r)}])", trades + byOk + "$p->percentRank($w, $r)}])",
                trades + byOk + "$p->cumulativeDistribution($w, $r)}])", trades + byOk + "$p->ntile($r, 2)}])",
                trades + byOk + "$p->lag($r).QTY}])", trades + byOk + "$p->lead($r).DAY}])",
                trades + byOk + "$p->first($w, $r).QTY}])", trades + byOk + "$p->last($w, $r).QTY}])",
                trades + "->extend(over(~OK, ascending(~ID), rows(-1, 0)), ~[r: {p,w,r|$r.QTY} : y|$y->average()])");
    }

    /** The tables of {@code database} as any other store's, and classes over them: a trade's word for whether it is OK, and
     *  the ticks of its venue. */
    private static com.legend.compiler.element.ModelContext classes(Db database) {
        return Compiler.compileModel("""
                ###Relational
                Database %1$s::Tables
                (
                  Schema %2$s
                  (
                    Table TRADE ( ID BIGINT PRIMARY KEY, VENUE VARCHAR(8), QTY DOUBLE, DAY DATE )
                    Table TICK ( TS TIMESTAMP PRIMARY KEY, SYMBOL VARCHAR(8) PRIMARY KEY )
                  )
                  Join Ticks ( %2$s.TRADE.VENUE = %2$s.TICK.SYMBOL )
                )
                ###Pure
                Enum %1$s::Word { LONDON, ELSEWHERE }
                Class %1$s::Tick { symbol: String[1]; }
                Class %1$s::Trade { id: Integer[1]; qty: Float[0..1]; day: StrictDate[0..1]; word: %1$s::Word[0..1]; }
                Association %1$s::Ticks { trade: %1$s::Trade[*]; ticks: %1$s::Tick[*]; }
                ###Mapping
                Mapping %1$s::Mapped
                (
                  *%1$s::Trade: Relational
                  {
                    ~primaryKey ( [%1$s::Tables]%2$s.TRADE.ID )
                    ~mainTable [%1$s::Tables]%2$s.TRADE
                    id: [%1$s::Tables]%2$s.TRADE.ID, qty: [%1$s::Tables]%2$s.TRADE.QTY, day: [%1$s::Tables]%2$s.TRADE.DAY,
                    word: EnumerationMapping Words: [%1$s::Tables]%2$s.TRADE.VENUE
                  }
                  *%1$s::Tick: Relational
                  {
                    ~primaryKey ( [%1$s::Tables]%2$s.TICK.TS, [%1$s::Tables]%2$s.TICK.SYMBOL )
                    ~mainTable [%1$s::Tables]%2$s.TICK
                    symbol: [%1$s::Tables]%2$s.TICK.SYMBOL
                  }
                  %1$s::Ticks: Relational { AssociationMapping ( trade: [%1$s::Tables]@Ticks, ticks: [%1$s::Tables]@Ticks ) }
                  %1$s::Word: EnumerationMapping Words { LONDON: ['XLON'], ELSEWHERE: ['XNYS'] }
                )
                ###Connection
                RelationalDatabaseConnection %1$s::There { store: %1$s::Tables; %3$s }
                ###Runtime
                Runtime %1$s::Classes { mappings: [ %1$s::Mapped ]; connections: [ %1$s::Tables: [ db: %1$s::There ] ]; }
                """.formatted(database.own(), database.group(), database.body()));
    }

    /** A view and a function that ask who reads them are secure ones, which show a reader nothing of what is behind
     *  them, and no other is. */
    @org.junit.jupiter.api.Test
    void whatAsksWhoReadsItIsSecure() throws Exception {
        Project p = new Project(database(), ASKING + ", every: LH(|#I{%1$s::Trades.TRADE}#->latest()->select(~[ID]))");
        p.load(TRADES);
        p.deploy();
        String schema = p.database.own().toUpperCase(Locale.ROOT) + "__DESK";
        assertEquals(List.of(List.of("EVERY", "NO"), List.of("EVERY_REFRESHED", "NO"), List.of("MINE", "YES"), List.of("MINE_REFRESHED", "NO"),
                List.of("MINE_UP_TO_REFRESHED", "NO"), List.of("REFRESHED", "NO"), List.of("REFRESHED_FROM", "NO"), List.of("WHO", "YES"),
                List.of("WHO_REFRESHED", "NO"), List.of("WHO_UP_TO_REFRESHED", "NO")), account().texts(
                "SELECT TABLE_NAME, IS_SECURE FROM INFORMATION_SCHEMA.VIEWS WHERE TABLE_SCHEMA = '" + schema + "' ORDER BY 1"));
        assertEquals(List.of(List.of("MINE_UP_TO", "YES"), List.of("WHO_UP_TO", "YES")), account().texts(
                "SELECT FUNCTION_NAME, IS_SECURE FROM INFORMATION_SCHEMA.FUNCTIONS WHERE FUNCTION_SCHEMA = '" + schema
                        + "' ORDER BY 1"));
    }

    /** Where Snowflake tells a view no user, a deploy of access points that ask who reads them stops before any is made
     *  and names them: the plan's own check, sent with its view answering no user as the one change. */
    @org.junit.jupiter.api.Test
    void whereAViewIsToldNoUserNoneIsDeployed() throws Exception {
        Project p = new Project(database(), ASKING);
        p.load(TRADES);
        String plan = com.legend.executionplan.PlanJson.write(com.legend.planner.AccessPointPlanner.deploy(p.ctx, p.deployment()));
        String asked = "COALESCE(SYS_CONTEXT('SNOWFLAKE$ORGANIZATION_SESSION','PRINCIPAL_NAME'),"
                + " SYS_CONTEXT('SNOWFLAKE$SESSION','PRINCIPAL_NAME'))";
        int view = plan.indexOf("LEGEND_LITE$READER");
        int question = plan.indexOf(asked, view);
        assertTrue(view > 0 && question > view && question - view < 40, "the check's view is the first text that asks");
        com.legend.executionplan.ExecutionPlan untold = com.legend.executionplan.PlanJson.read(plan.substring(0, question)
                + "CAST(NULL AS VARCHAR)" + plan.substring(question + asked.length()));
        String said = String.valueOf(org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.DataError.class, () ->
                ProductRun.run(untold, com.legend.executionplan.DataStores.none(), new SignIn.Environment(environment()),
                        new Output.Csv(new java.io.StringWriter()), UUID.randomUUID(), new com.legend.base.RunControl()))
                .getMessage());
        assertEquals("the database tells a view no user here, so an access point that asks who reads it would answer"
                + " nobody's rows (" + p.point("who") + ", " + p.point("who_up_to") + ", " + p.point("mine") + ", "
                + p.point("mine_up_to") + "): none is deployed", said);
        String schema = p.database.own().toUpperCase(Locale.ROOT) + "__DESK";
        assertEquals(List.of(List.of("0", "0")), account().texts("SELECT CAST((SELECT COUNT(*) FROM INFORMATION_SCHEMA.VIEWS"
                + " WHERE TABLE_SCHEMA = '" + schema + "') AS VARCHAR), CAST((SELECT COUNT(*) FROM"
                + " INFORMATION_SCHEMA.FUNCTIONS WHERE FUNCTION_SCHEMA = '" + schema + "') AS VARCHAR)"));
    }

    @Override
    Map<String, String> strangers(String zone) {
        Map<String, String> set = new java.util.LinkedHashMap<>();
        set.put("TIMEZONE", "'" + zone + "'");
        set.put("WEEK_START", "7");
        set.put("WEEK_OF_YEAR_POLICY", "0");
        set.put("TIMESTAMP_TYPE_MAPPING", "'TIMESTAMP_LTZ'");
        set.put("TIMESTAMP_DAY_IS_ALWAYS_24H", "TRUE");
        set.put("QUOTED_IDENTIFIERS_IGNORE_CASE", "TRUE");
        set.put("DEFAULT_NULL_ORDERING", "'FIRST'");
        set.put("JSON_INDENT", "2");
        set.put("STRICT_JSON_OUTPUT", "FALSE");
        // how a session reads a date's, a time's and a document's text, and writes one
        set.put("DATE_INPUT_FORMAT", "'YYYY-DD-MM'");
        set.put("TIME_INPUT_FORMAT", "'HH12:MI:SS AM'");
        set.put("TIMESTAMP_INPUT_FORMAT", "'YYYY-DD-MM\"T\"HH24:MI:SS'");
        set.put("TWO_DIGIT_CENTURY_START", "2000");
        set.put("DATE_OUTPUT_FORMAT", "'DD/MM/YYYY'");
        set.put("TIME_OUTPUT_FORMAT", "'HH12:MI AM'");
        set.put("TIMESTAMP_OUTPUT_FORMAT", "'DD/MM/YYYY HH24:MI'");
        set.put("TIMESTAMP_NTZ_OUTPUT_FORMAT", "'DD/MM/YYYY HH24:MI'");
        set.put("TIMESTAMP_LTZ_OUTPUT_FORMAT", "'DD/MM/YYYY HH24:MI'");
        set.put("TIMESTAMP_TZ_OUTPUT_FORMAT", "'DD/MM/YYYY HH24:MI'");
        set.put("BINARY_INPUT_FORMAT", "'BASE64'");
        set.put("BINARY_OUTPUT_FORMAT", "'BASE64'");
        return set;
    }

    /** The session parameters of Snowflake's reference page (docs.snowflake.com, sql-reference/parameters), all 71. An
     *  account lists others the page does not document, which come and go with Snowflake's releases (drivers' result
     *  formats, switches of its tools and previews): those are not held here. */
    private static final List<String> DOCUMENTED = List.of("""
            ABORT_DETACHED_QUERY ACTIVE_PYTHON_PROFILER AUTOCOMMIT BINARY_INPUT_FORMAT BINARY_OUTPUT_FORMAT
            CLIENT_ENABLE_LOG_INFO_STATEMENT_PARAMETERS CLIENT_MEMORY_LIMIT CLIENT_METADATA_REQUEST_USE_CONNECTION_CTX
            CLIENT_METADATA_USE_SESSION_DATABASE CLIENT_PREFETCH_THREADS CLIENT_RESULT_CHUNK_SIZE
            CLIENT_RESULT_COLUMN_CASE_INSENSITIVE CLIENT_SESSION_KEEP_ALIVE CLIENT_SESSION_KEEP_ALIVE_HEARTBEAT_FREQUENCY
            CLIENT_TIMESTAMP_TYPE_MAPPING CSV_TIMESTAMP_FORMAT DATE_INPUT_FORMAT DATE_OUTPUT_FORMAT DEFAULT_NULL_ORDERING
            ENABLE_GET_DDL_USE_DATA_TYPE_ALIAS ENABLE_UNHANDLED_EXCEPTIONS_REPORTING ENABLE_UNLOAD_PHYSICAL_TYPE_OPTIMIZATION
            ERROR_ON_NONDETERMINISTIC_MERGE ERROR_ON_NONDETERMINISTIC_UPDATE GEOGRAPHY_OUTPUT_FORMAT GEOMETRY_OUTPUT_FORMAT
            HYBRID_TABLE_LOCK_TIMEOUT ICEBERG_TIMESTAMP_DEFAULT_PRECISION JDBC_ENABLE_PUT_GET JDBC_TREAT_DECIMAL_AS_INT
            JDBC_TREAT_TIMESTAMP_NTZ_AS_UTC JDBC_USE_SESSION_TIMEZONE JSON_INDENT JS_TREAT_INTEGER_AS_BIGINT LOCK_TIMEOUT
            LOG_LEVEL LOG_EVENT_LEVEL METRIC_LEVEL MULTI_STATEMENT_COUNT NOORDER_SEQUENCE_AS_DEFAULT ODBC_TREAT_DECIMAL_AS_INT
            OPT_OUT_ERROR_LOGGING PYTHON_PROFILER_TARGET_STAGE PYTHON_PROFILER_MODULES QUERY_TAG
            QUOTED_IDENTIFIERS_IGNORE_CASE ROWS_PER_RESULTSET S3_STAGE_VPCE_DNS_NAME SEARCH_PATH
            SIMULATED_DATA_SHARING_CONSUMER STATEMENT_QUEUED_TIMEOUT_IN_SECONDS STATEMENT_TIMEOUT_IN_SECONDS
            STRICT_JSON_OUTPUT TIMESTAMP_DAY_IS_ALWAYS_24H TIMESTAMP_INPUT_FORMAT TIMESTAMP_LTZ_OUTPUT_FORMAT
            TIMESTAMP_NTZ_OUTPUT_FORMAT TIMESTAMP_OUTPUT_FORMAT TIMESTAMP_TYPE_MAPPING TIMESTAMP_TZ_OUTPUT_FORMAT TIMEZONE
            TIME_INPUT_FORMAT TIME_OUTPUT_FORMAT TRACE_LEVEL TRANSACTION_ABORT_ON_ERROR TRANSACTION_DEFAULT_ISOLATION_LEVEL
            TWO_DIGIT_CENTURY_START UNSUPPORTED_DDL_ACTION USE_CACHED_RESULT WEEK_OF_YEAR_POLICY WEEK_START
            """.strip().split("\\s+"));

    /** Every setting Snowflake documents is one that {@link #strangers} has another way, so that a statement which goes alone is
     *  seen to answer the same under it, or one that changes no answer. */
    @org.junit.jupiter.api.Test
    void everySettingAStatementThatGoesAloneCanMeetIsAccountedFor() {
        List<String> said = new java.util.ArrayList<>(strangers(UTC).keySet());
        CHANGE_NO_ANSWER.values().forEach(said::addAll);
        assertEquals(DOCUMENTED.stream().sorted().toList(), said.stream().sorted().toList());
    }

    /** The settings that change no answer of a statement lite writes: each list of names under why. */
    private static final Map<String, List<String>> CHANGE_NO_ANSWER = Map.of(
                "what a client's driver does with rows, bound values and files, how many rows it is sent, and how its"
                        + " session is kept", List.of(
                        "CLIENT_ENABLE_LOG_INFO_STATEMENT_PARAMETERS", "CLIENT_MEMORY_LIMIT",
                        "CLIENT_METADATA_REQUEST_USE_CONNECTION_CTX", "CLIENT_METADATA_USE_SESSION_DATABASE",
                        "CLIENT_PREFETCH_THREADS", "CLIENT_RESULT_CHUNK_SIZE", "CLIENT_RESULT_COLUMN_CASE_INSENSITIVE",
                        "CLIENT_SESSION_KEEP_ALIVE", "CLIENT_SESSION_KEEP_ALIVE_HEARTBEAT_FREQUENCY",
                        "CLIENT_TIMESTAMP_TYPE_MAPPING", "JDBC_ENABLE_PUT_GET", "JDBC_TREAT_DECIMAL_AS_INT",
                        "JDBC_TREAT_TIMESTAMP_NTZ_AS_UTC", "JDBC_USE_SESSION_TIMEZONE", "JS_TREAT_INTEGER_AS_BIGINT",
                        "ODBC_TREAT_DECIMAL_AS_INT", "CSV_TIMESTAMP_FORMAT", "ROWS_PER_RESULTSET", "MULTI_STATEMENT_COUNT",
                        "S3_STAGE_VPCE_DNS_NAME"),
                "what a statement that changes data or makes an object does: a read does neither", List.of(
                        "AUTOCOMMIT", "ERROR_ON_NONDETERMINISTIC_MERGE", "ERROR_ON_NONDETERMINISTIC_UPDATE",
                        "NOORDER_SEQUENCE_AS_DEFAULT", "OPT_OUT_ERROR_LOGGING", "TRANSACTION_ABORT_ON_ERROR",
                        "TRANSACTION_DEFAULT_ISOLATION_LEVEL", "UNSUPPORTED_DDL_ACTION", "ICEBERG_TIMESTAMP_DEFAULT_PRECISION",
                        "ENABLE_UNLOAD_PHYSICAL_TYPE_OPTIMIZATION", "ENABLE_GET_DDL_USE_DATA_TYPE_ALIAS"),
                "whether and how long a statement runs, and what is logged or kept of it: a read answers the same or fails",
                List.of("ABORT_DETACHED_QUERY", "HYBRID_TABLE_LOCK_TIMEOUT", "LOCK_TIMEOUT",
                        "STATEMENT_QUEUED_TIMEOUT_IN_SECONDS", "STATEMENT_TIMEOUT_IN_SECONDS", "USE_CACHED_RESULT", "QUERY_TAG",
                        "LOG_LEVEL", "LOG_EVENT_LEVEL", "METRIC_LEVEL", "TRACE_LEVEL", "ENABLE_UNHANDLED_EXCEPTIONS_REPORTING",
                        "ACTIVE_PYTHON_PROFILER", "PYTHON_PROFILER_TARGET_STAGE", "PYTHON_PROFILER_MODULES"),
                "a text lite writes holds no geography and no geometry", List.of("GEOGRAPHY_OUTPUT_FORMAT",
                        "GEOMETRY_OUTPUT_FORMAT"),
                "a view's text names the schema of all it reads", List.of("SEARCH_PATH"),
                "the account a shared view is read from, which a text lite writes does not ask", List.of(
                        "SIMULATED_DATA_SHARING_CONSUMER"));

    @Override
    String called(String name, String... arguments) {
        return "TABLE(" + super.called(name, arguments) + ")";
    }

    @Override
    String named(String name, String value) {
        return name + " => " + value;
    }

    /** {@inheritDoc} A function's argument is of its parameter's own type. */
    @Override
    String floating(String digits) {
        return digits + "::FLOAT";
    }

    @Override
    String noText() {
        return "NULL::VARCHAR";
    }

    /** {@inheritDoc} A session's own text of a time stops at the millisecond unless it is asked for more. */
    @Override
    String everyDigit(String column) {
        return "TO_CHAR(" + column + ",'YYYY-MM-DD HH24:MI:SS.FF9')";
    }

    @Override
    boolean whole() {
        return false;
    }

    @Override
    String list(String... values) {
        return "[" + String.join(", ", values) + "]";
    }

    @Override
    String emptyList() {
        return "[]";
    }

    @Override
    String noList() {
        return "NULL::ARRAY";
    }

    @Override
    String day(String iso) {
        return "TO_DATE('" + iso + "', 'YYYY-MM-DD')";
    }

    /** {@inheritDoc} Snowflake takes one of the parameter's own type alone. */
    @Override
    String decimal(String digits) {
        return digits + "::NUMBER(38,18)";
    }

    @Override
    String unmarked(String name) {
        return "COMMENT ON FUNCTION " + name + "(VARCHAR, DATE) IS 'somebody else''s'";
    }
}
