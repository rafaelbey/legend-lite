// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.error.NotImplementedException;
import com.legend.error.TypeInferenceException;
import com.legend.executionplan.ExecutionPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The plan that deploys a deployment's tables and its access points: what each database's text says for itself, and what is
 *  refused by name. What a deploy does on a database is {@code exec.DeployedAccessPoints}' and {@code exec.HistoryLoads}'. */
class AccessPointPlannerTest {

    private static final String FILE = "type: DuckDB; specification: DuckDB { path: '/tmp/x.duckdb'; }; auth: Test;";
    private static final String SERVER = "type: Postgres; specification: Static { name: 'lake'; host: '127.0.0.1'; port: 1; };"
            + " auth: Test;";
    private static final String ACCOUNT = "type: Snowflake; specification: Snowflake { name: 'LAKE'; account: 'acme';"
            + " warehouse: 'WH'; region: 'us-east-2'; }; auth: Test;";
    private static final String BILLED = "type: BigQuery; specification: BigQuery { projectId: 'p'; defaultDataset: 'lake'; };"
            + " auth: GCPApplicationDefaultCredentials;";

    private static final String POINTS = """
            trades ('Every trade\\'s row'): LH(|#I{t::Trades.TRADE}#->latest()->select(~[ID, VENUE, DAY])
              ->extend(~[TODAY: t|today(), NOW: t|now(), MONDAY: t|$t.DAY->toOne()->firstDayOfWeek()])),
            at: LH({VENUE: String[0..1], since: StrictDate[1], n: Integer[1], from: DateTime[1]|
              #I{t::Trades.TRADE}#->latest()->filter(t|($t.VENUE == $VENUE) && ($t.DAY >= $since) && ($t.SEEN >= $from))
                ->extend(~[SHARE: t|$t.ID / $n])->select(~[ID, SHARE])})
            """;

    private static final String LIVE = "deploys: [ t::Desk ]; sources: [ t::World: [ t::Trades ] ];"
            + " live: t::Tab keep [ appended: all, milestoned: current ];";

    private static ModelContext model(String history, String points) {
        return model(history, points, "deploys: [ t::Desk ]; history: t::History keep [ appended: all, milestoned: versions ];");
    }

    private static ModelContext model(String history, String points, String deployment) {
        return Compiler.compileModel("""
                ###Lakehouse
                Ingest t::Trades Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned
                [ TRADE( ID: BigInt[1], VENUE: Varchar(8), QTY: Double, DAY: StrictDate, SEEN: Timestamp ) pk=[ ID ]; ]
                Deployment t::On { %s }

                ###DataProduct
                DataProduct t::Desk
                {
                  title: 'Desk'
                  accessPoints: [
                    tables ('Its tables') [
                      %s
                    ]
                  ]
                }

                ###Pure
                Enum t::Side { BUY, SELL }
                Class t::Trade { id: Integer[1]; venue: String[0..1]; qty: Float[0..1]; }

                ###Mapping
                Mapping t::OfTrades ( *t::Trade: Relational { ~mainTable [t::Own]TRADE id: [t::Own]TRADE.ID, venue: [t::Own]TRADE.VENUE, qty: [t::Own]TRADE.QTY } )

                ###Relational
                Database t::DB ( )
                Database t::Own ( include Ingest t::Trades )

                ###Connection
                RelationalDatabaseConnection t::History { store: t::DB; %s }
                RelationalDatabaseConnection t::Tab { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                RelationalDatabaseConnection t::World { type: Simulated; specification: Simulated { world: 'desk'; }; auth: Test; }
                RelationalDatabaseConnection t::Lake { store: t::DB; type: Iceberg; specification: Iceberg {
                  uri: 'https://catalog.test:8181/api/catalog/'; warehouse: 'desk'; };
                  auth: UserNamePassword { userNameVaultReference: 'LAKE_ID'; passwordVaultReference: 'LAKE_SECRET'; }; }
                """.formatted(deployment, points.strip(), history));
    }

    /** Each statement the plan sends, in order; the text that a block makes a view or a function by as its database is given it,
     *  each quote and each backslash once. */
    private static List<String> statements(ExecutionPlan plan) {
        return ((ExecutionPlan.Sequence) plan.root()).all().stream().map(step -> switch (step) {
            case ExecutionPlan.Effect e -> e.sql().statement();
            case ExecutionPlan.Check c -> c.sql().statement();
            case ExecutionPlan.TdsResult r -> r.sql().statement();
            case ExecutionPlan.Update u -> throw new IllegalStateException("a deploy updates no table");
            case ExecutionPlan.Keyed k -> throw new IllegalStateException("a deploy reads no keys");
            case ExecutionPlan.Load l -> throw new IllegalStateException("a deploy loads nothing");
            case ExecutionPlan.Constant c -> throw new IllegalStateException("a deploy answers what the database holds");
            case ExecutionPlan.Sequence s -> throw new IllegalStateException("a sequence inside a sequence");
        }).map(s -> s.contains("DECLARE ") && s.contains("CREATE OR REPLACE ") ? s.replace("''", "'").replace("\\\\\\\\", "\\\\") : s).toList();
    }

    private static String made(String history, String begins) {
        List<String> made = statements(AccessPointPlanner.deploy(model(history, POINTS), "t::On")).stream().filter(s ->
                s.contains(begins) && !s.contains("_refreshed")).toList();
        assertEquals(1, made.size(), begins);
        return made.getFirst();
    }

    /** What lite sends for {@code query}, each access point read by its function: as a deploy reads its own. */
    private static String ofItsTables(ModelContext ctx, String query) {
        return java.util.Objects.requireNonNull(Compiler.query(ctx.onHistoryOf("t::On"), query).plan("t::On").sql());
    }

    private static void says(String text, String... words) {
        for (String word : words) {
            assertTrue(text.contains(word), word + " in: " + text);
        }
    }

    private static void saysNo(String text, String... words) {
        for (String word : words) {
            assertFalse(text.contains(word), word + " in: " + text);
        }
    }

    /** A view's text says the schema of a table that a statement names in none, today and now in UTC, and the comment
     *  that marks it as lite's; a function's reads each argument where lite's own statement binds a value, and says a
     *  raise's words where lite's own names a site. */
    @Test
    void aTextSaysWhatASessionOfLitesSets_onAFile() {
        String view = made(FILE, "CREATE OR REPLACE VIEW t__Desk.trades");
        says(view, "VIEW t__Desk.trades (ID, VENUE, DAY, TODAY, NOW, MONDAY) AS SELECT", "FROM \"main\".\"TRADE\" AS",
                "CAST(make_timestamp(epoch_us(now())) AS DATE) AS TODAY", "make_timestamp(epoch_us(now())) AS NOW");
        saysNo(view, "current_date", "CAST(now()");
        String function = made(FILE, "CREATE OR REPLACE MACRO");
        says(function, "MACRO t__Desk.\"at\"(VENUE, since, n, \"from\") AS TABLE SELECT * FROM (SELECT",
                "IS NOT DISTINCT FROM CAST(VENUE AS VARCHAR)", ">= CASE WHEN CAST(since AS DATE) IS NULL THEN error(chr(31) ||"
                        + " ('no value is given for since, which takes one') || chr(31)) ELSE CAST(since AS DATE) END",
                "ELSE CAST(\"from\" AS TIMESTAMP) END", "CASE WHEN CAST(n AS BIGINT) IS NULL THEN", "ELSE CAST(n AS BIGINT) END = 0 THEN error(chr(31) || ('Division by zero') || chr(31))", ") AS \"of\" (ID, SHARE)");
        saysNo(function, "?", "LG#");
        says(made(FILE, "COMMENT ON VIEW t__Desk.trades"), "IS 'Every trade''s row (access point t::Desk.trades, deployed by legend-lite)'");
        says(made(FILE, "COMMENT ON MACRO TABLE"), "t__Desk.\"at\" IS '(access point t::Desk.at, deployed by legend-lite)'");
    }

    @Test
    void aTextSaysWhatASessionOfLitesSets_onAServer() {
        String view = made(SERVER, "COMMENT ON VIEW t__desk.trades");
        says(view, "t__desk.trades IS 'Every trade''s row (access point t::Desk.trades, deployed by legend-lite)'");
        String made = made(SERVER, "CREATE OR REPLACE VIEW t__desk.trades");
        // each column in the place that it has in the one that is there, by its name
        says(made, "unnest(ARRAY['id', 'venue', 'day', 'today', 'now', 'monday']) WITH ORDINALITY", "'CREATE OR REPLACE VIEW"
                + " t__desk.trades (' || its || ') AS ' || CASE WHEN its = own THEN", "FROM trade AS",
                "CAST((now() AT TIME ZONE 'UTC') AS DATE) AS \"TODAY\"", "EXCEPTION WHEN invalid_table_definition THEN CREATE"
                        + " VIEW t__desk.\"legend_lite as it would be\" (id, venue, day, today, now, monday) AS SELECT", "RAISE; END");
        saysNo(made, "current_date");
        String function = made(SERVER, "CREATE OR REPLACE FUNCTION");
        says(function, "FUNCTION t__desk.at(\"venue\" VARCHAR, \"since\" DATE, \"n\" BIGINT, \"from\" TIMESTAMP) RETURNS SETOF"
                + " t__desk.at LANGUAGE sql STABLE SECURITY DEFINER BEGIN ATOMIC ' || CASE", "IS NOT DISTINCT FROM $1",
                ">= CASE WHEN $2 IS NULL THEN CAST(",
                "ELSE $2 END", "ELSE $3 END = 0 THEN", "('Division by zero')", "ELSE $4 END'", "|| '; END'");
        saysNo(function, "?", "LG#");
        // its columns are a type's, which takes a new last one in place
        says(function, "IF to_regtype('t__desk.at') IS NULL THEN CREATE TYPE t__desk.at AS (id BIGINT, share DOUBLE PRECISION); END IF;",
                "'ALTER TYPE t__desk.at ' || more");
    }

    @Test
    void aTextSaysWhatASessionOfLitesSets_onAnAccount() {
        String view = made(ACCOUNT, "Every trade");
        says(view, "own ARRAY DEFAULT ['\"ID\"', '\"VENUE\"', '\"DAY\"', '\"TODAY\"', '\"NOW\"', '\"MONDAY\"']", "VIEW \"T__DESK\""
                + ".\"TRADES\" (' || ARRAY_TO_STRING(its, ', ') || ') COPY GRANTS COMMENT = 'Every trade''s row (access point"
                + " t::Desk.trades, deployed by legend-lite)' AS ' || query",
                "FROM \"PUBLIC\".\"TRADE\" AS", "CAST(SYSDATE() AS DATE) AS \"TODAY\"", "SYSDATE() AS \"NOW\"",
                "CAST(DATEADD(DAY, 1 - DAYOFWEEKISO(\"t0\".\"DAY\"), \"t0\".\"DAY\") AS DATE) AS \"MONDAY\"");
        saysNo(view, "current_date", "CURRENT_TIMESTAMP", "DATE_TRUNC");
        String function = made(ACCOUNT, "CREATE OR REPLACE FUNCTION");
        says(function, "FUNCTION \"T__DESK\".\"AT\"(\"VENUE\" VARCHAR, \"SINCE\" DATE, \"N\" BIGINT, \"FROM\" TIMESTAMP_NTZ) COPY"
                + " GRANTS RETURNS TABLE(' || ARRAY_TO_STRING(its, ', ') || ') LANGUAGE SQL COMMENT = '(access point t::Desk.at,"
                + " deployed by legend-lite)' AS $$ ' || query || ' $$'", "its ARRAY DEFAULT ['\"ID\" BIGINT', '\"SHARE\" DOUBLE']", "IS NOT DISTINCT FROM \"VENUE\"", ">= CASE WHEN \"SINCE\" IS NULL THEN CAST(",
                "ELSE \"SINCE\" END", "ELSE \"N\" END = 0 THEN",
                "('Division by zero')", "ELSE \"FROM\" END'; BEGIN");
        saysNo(function, "?", "LG#");
        // the catalog's own views take seconds to answer
        List<String> all = statements(AccessPointPlanner.deploy(model(ACCOUNT, POINTS), "t::On"));
        all.forEach(statement -> saysNo(statement, "INFORMATION_SCHEMA"));
        says(all.getFirst(), "'SHOW VIEWS IN SCHEMA ' ||", "'SHOW USER FUNCTIONS IN SCHEMA ' ||", "IF (n >= 10000) THEN");
        says(all.getLast(), "[['T__DESK', '\"T__DESK\"', true], ['PUBLIC', '\"PUBLIC\"', false]]", "'SHOW VIEWS IN SCHEMA ' ||",
                "'SHOW USER FUNCTIONS IN SCHEMA ' ||", "'SHOW TABLES IN SCHEMA ' ||", "IF (n >= 10000) THEN");
    }

    /** A deploy changes nothing of lite's own read: its statement binds its values and leaves the day to its session. */
    @Test
    void litesOwnReadIsAsItWas() {
        ModelContext ctx = model(FILE, POINTS);
        AccessPointPlanner.deploy(ctx, "t::On");
        String read = ofItsTables(ctx, "|#P{t::Desk.trades}#");
        says(read, "current_date AS TODAY", "CAST(now() AS TIMESTAMP) AS NOW", "FROM TRADE AS");
        says(ofItsTables(ctx, "{n: Integer[1]|#P{t::Desk.at('XLON', %2026-01-01, $n, %2026-01-01T00:00:00)}#}"), "WHEN ? = 0 THEN error(chr(31) || ('" + com.legend.sql.RaiseKind.token(1) + "') || chr(31))");
    }

    /** Lite's own read of a deployed access point names what is deployed for it and nothing behind it, so that a right on it
     *  is enough. A deploy's own text of a product that reads another of its own reads the tables. */
    @Test
    void liteReadsWhatIsDeployed() {
        String at = "{n: Integer[1]|#P{t::Desk.at([], %2026-01-01, $n, %2026-01-01T00:00:00)}#->filter(t|$t.SHARE > 1.0)}";
        java.util.function.BiFunction<String, String, String> read = (history, query) -> java.util.Objects.requireNonNull(
                Compiler.query(model(history, POINTS), query).plan("t::On").sql()).replaceAll("\\s+", " ");
        assertEquals("SELECT \"t0\".id AS \"ID\" FROM t__desk.trades AS \"t0\"", read.apply(SERVER, "|#P{t::Desk.trades}#->select(~[ID])"));
        assertEquals("SELECT \"t0\".\"ID\" AS \"ID\" FROM \"T__DESK\".\"TRADES\" AS \"t0\"", read.apply(ACCOUNT, "|#P{t::Desk.trades}#->select(~[ID])"));
        assertEquals("SELECT \"t0\".id AS \"ID\", \"t0\".share AS \"SHARE\" FROM t__desk.at(CAST(NULL AS VARCHAR), CAST(DATE '2026-01-01' AS DATE),"
                + " CAST(? AS BIGINT), CAST(TIMESTAMP '2026-01-01T00:00:00' AS TIMESTAMP)) AS \"t0\" WHERE \"t0\".share > 1.0::float8", read.apply(SERVER, at));
        assertEquals("SELECT \"t0\".\"ID\" AS \"ID\", \"t0\".\"SHARE\" AS \"SHARE\" FROM TABLE(\"T__DESK\".\"AT\"(CAST(NULL AS VARCHAR), CAST(DATE '2026-01-01'"
                + " AS DATE), ?, CAST(TIMESTAMP '2026-01-01T00:00:00' AS TIMESTAMP_NTZ))) AS \"t0\" WHERE \"t0\".\"SHARE\" >"
                + " CAST(1.0 AS NUMBER(2,1))", read.apply(ACCOUNT, at));
        assertEquals("SELECT t0.ID AS ID FROM t__Desk.trades AS t0", read.apply(FILE, "|#P{t::Desk.trades}#->select(~[ID])"));
        String others = POINTS + ", again: LH(|#P{t::Desk.trades}#->select(~[ID]))";
        for (String history : List.of(FILE, SERVER, ACCOUNT)) {
            saysNo(statements(AccessPointPlanner.deploy(model(history, others), "t::On")).stream().filter(s -> s.contains("CREATE OR REPLACE")
                    && s.toLowerCase(java.util.Locale.ROOT).contains("again")).findFirst().orElseThrow().toLowerCase(java.util.Locale.ROOT)
                    .replace("\"", ""), "from t__desk.trades");
        }
    }

    /** A date's text is the same whoever reads it: a view's text writes its digits where a reader's session could write
     *  them another way. Lite's own read is as it was, and on Snowflake as the view's, where it needs no session of lite's. */
    @Test
    void aDatesTextIsWrittenTheSameWhoeverReads() {
        String points = "days: LH(|#I{t::Trades.TRADE}#->latest()->select(~[ID, DAY, SEEN])"
                + "->extend(~[TEXT: t|$t.DAY->toOne()->toString(),"
                + " LATER: t|$t.SEEN->toOne()->adjust(1, DurationUnit.DAYS)->toString()]))";
        java.util.function.Function<String, String> view = history -> statements(AccessPointPlanner.deploy(model(history,
                points), "t::On")).stream().filter(s -> s.contains("CREATE OR REPLACE VIEW")).findFirst().orElseThrow();
        says(view.apply(SERVER), "to_char(CAST(\"t0\".day AS TIMESTAMP), 'YYYY-MM-DD') AS \"TEXT\"",
                "rtrim(rtrim(to_char(\"t0\".seen + 1 * INTERVAL '1 day', 'YYYY-MM-DD HH24:MI:SS.US'), '0'), '.') AS \"LATER\"");
        says(view.apply(ACCOUNT), "TO_CHAR(\"t0\".\"DAY\", 'YYYY-MM-DD') AS \"TEXT\"", "'YYYY-MM-DD HH24:MI:SS.FF9'), '\\\\.?0+$', '')"
                + " AS \"LATER\"");
        says(view.apply(FILE), "CAST(t0.DAY AS VARCHAR) AS TEXT", "CAST(t0.SEEN + to_days(1) AS VARCHAR) AS LATER");
        says(ofItsTables(model(SERVER, points), "|#P{t::Desk.days}#"),
                "CAST(\"t0\".day AS VARCHAR) AS \"TEXT\"");
        says(ofItsTables(model(ACCOUNT, points), "|#P{t::Desk.days}#"),
                "TO_CHAR(\"t0\".\"DAY\", 'YYYY-MM-DD') AS \"TEXT\"");
        says(ofItsTables(model(SERVER, points), "|#P{t::Desk.days}#"),
                "CAST(\"t0\".seen + 1 * INTERVAL '1 day' AS VARCHAR) AS \"LATER\"");
    }

    /** A view's text holds whatever lite runs: a list sorted, a text read as a date, a time bucket of weeks, any aggregate
     *  and any window among them. On Snowflake a date-time's type is named outright, where a reader's session may map
     *  TIMESTAMP to another. */
    @Test
    void whateverLiteRunsIsWrittenIntoAView() {
        String rows = "#I{t::Trades.TRADE}#->latest()->select(~[ID, VENUE, DAY, SEEN])";
        for (String history : List.of(FILE, SERVER, ACCOUNT)) {
            for (String any : List.of("->extend(~[X: t|[$t.ID->toOne(), 3, 1]->median()])", "->extend(~[X: t|[$t.ID->toOne(), 3, 1]->sort()->at(0)])",
                    "->extend(~[X: t|$t.SEEN->toOne()->convertTimeZone('EST', 'yyyy-MM-dd')])", "->groupBy(~[VENUE], ~[X: t|$t.ID : v|$v->first()])",
                    "->extend(over(~VENUE), ~X: {p,w,r|$r.ID > 1} : v|$v->and())",
                    "->extend(over(~VENUE, ascending(~DAY), _range(-1, DurationUnit.MONTHS, 1, DurationUnit.DAYS)), ~X: {p,w,r|$r.ID} : v|$v->sum())",
                    "->filter(t|$t.VENUE->in(" + rows + ".VENUE))", "->extend(~[X: t|$t.SEEN->toOne()->timeBucket(2, DurationUnit.WEEKS)])",
                    "->extend(~[X: t|parseDate($t.VENUE->toOne())])", "->extend(~[X: t|format('%.2f', [$t.ID->toOne()->toFloat()])])",
                    "->extend(~[X: t|hashCode($t.ID->toOne()->toFloat())])")) {
                assertTrue(statements(AccessPointPlanner.deploy(model(history, "p: LH(|" + rows + any + ")"), "t::On")).stream()
                        .anyMatch(s -> s.contains("VIEW")), any);
            }
        }
        String everyday = "p: LH(|" + rows + "->filter(t|($t.SEEN > %2026-12-20T09:00:00.5) && ($t.DAY >= %2026-12-10))"
                + "->extend(~[AT: t|date($t.ID->toOne() + 2000, 1, 2, 3, 4, 5), HOURS: t|dateDiff($t.SEEN->toOne(),"
                + " %2026-12-31T00:00:00, DurationUnit.HOURS), WEEK: t|$t.DAY->toOne()->weekOfYear()]))";
        String view = statements(AccessPointPlanner.deploy(model(ACCOUNT, everyday), "t::On")).stream().filter(s ->
                s.contains("CREATE OR REPLACE VIEW")).findFirst().orElseThrow();
        // a date and a date-time written in the model say their format, which a reader's session would otherwise choose
        says(view, "> TO_TIMESTAMP_NTZ('2026-12-20 09:00:00.500000000', 'YYYY-MM-DD HH24:MI:SS.FF9')", "TIMESTAMP_NTZ_FROM_PARTS(",
                "WEEKISO(", "DATE_PART(EPOCH_MICROSECOND, TO_TIMESTAMP_NTZ('2026-12-31 00:00:00', 'YYYY-MM-DD HH24:MI:SS'))",
                ">= TO_DATE('2026-12-10', 'YYYY-MM-DD')");
        saysNo(view, "TIMESTAMP '", "TIMESTAMP_FROM_PARTS(", "DATE '", "CAST('");
        // lite's own read says them so too, where it needs no session of lite's; one that is handed a value needs one
        says(ofItsTables(model(ACCOUNT, everyday), "|#P{t::Desk.p}#"),
                "> TO_TIMESTAMP_NTZ('2026-12-20 09:00:00.500000000',", "TIMESTAMP_NTZ_FROM_PARTS(",
                ">= TO_DATE('2026-12-10', 'YYYY-MM-DD')");
        says(ofItsTables(model(ACCOUNT, everyday), "{n: Integer[1]|#P{t::Desk.p}#->filter(t|$t.ID > $n)}"), "> TIMESTAMP '2026-12-20T09:00:00.5'", "TIMESTAMP_FROM_PARTS(", ">= DATE '2026-12-10'");
    }

    /** The user a query is run by is its session's: lite's own for a read of lite's, its reader's in a view and a
     *  function, which the text asks the database for and never holds. One that asks is made as the kind its database
     *  lets no reader see behind, and no other is. Where a database may tell a view no user, the deploy asks first. */
    @Test
    void aTextThatAsksWhoReadsItIsMadeAsTheProtectedKind() {
        String rows = "#I{t::Trades.TRADE}#->latest()";
        String every = "every: LH(|" + rows + "->select(~[ID])), every_up_to: LH(n: Integer[1]|" + rows
                + "->filter(t|$t.ID <= $n)->select(~[ID]))";
        String points = "mine: LH(|" + rows + "->filter(t|$t.VENUE == currentUserId())->select(~[ID])),"
                + " mine_up_to: LH(n: Integer[1]|" + rows + "->filter(t|($t.VENUE == currentUserId()) && ($t.ID <= $n))"
                + "->select(~[ID])), " + every;
        java.util.function.BiFunction<String, String, String> made = (history, begins) -> statements(
                AccessPointPlanner.deploy(model(history, points), "t::On")).stream().filter(s -> s.contains(begins))
                .findFirst().orElseThrow(() -> new AssertionError(begins));
        String acting = "COALESCE(NULLIF(current_setting('role'), 'none'), session_user)";
        says(made.apply(SERVER, "VIEW t__desk.mine "), "CREATE OR REPLACE VIEW t__desk.mine (' || its || ') WITH (security_barrier)"
                + " AS '", "= " + acting);
        says(made.apply(SERVER, "FUNCTION t__desk.mine_up_to("), "SECURITY DEFINER BEGIN ATOMIC", "= " + acting);
        saysNo(made.apply(SERVER, "VIEW t__desk.every "), "security_barrier", "session_user");
        String own = ofItsTables(model(SERVER, points), "|#P{t::Desk.mine}#");
        says(own, "= current_user");
        saysNo(own, "session_user");
        // as legend-engine asks Snowflake for it, in lite's own read as in a view
        String principal = "COALESCE(SYS_CONTEXT('SNOWFLAKE$ORGANIZATION_SESSION','PRINCIPAL_NAME'),"
                + " SYS_CONTEXT('SNOWFLAKE$SESSION','PRINCIPAL_NAME'))";
        says(made.apply(ACCOUNT, "VIEW \"T__DESK\".\"MINE\" "), "CREATE OR REPLACE SECURE VIEW \"T__DESK\".\"MINE\" ("
                + "' || ARRAY_TO_STRING(its, ', ') || ') COPY GRANTS", "= " + principal);
        says(made.apply(ACCOUNT, "FUNCTION \"T__DESK\".\"MINE_UP_TO\"("), "CREATE OR REPLACE SECURE FUNCTION", "= " + principal);
        saysNo(made.apply(ACCOUNT, "VIEW \"T__DESK\".\"EVERY\" "), "SECURE");
        saysNo(made.apply(ACCOUNT, "FUNCTION \"T__DESK\".\"EVERY_UP_TO\"("), "SECURE");
        says(ofItsTables(model(ACCOUNT, points), "|#P{t::Desk.mine}#"), "= " + principal);
        says(made.apply(FILE, "VIEW t__Desk.mine "), "= current_user");
        says(made.apply(FILE, "MACRO t__Desk.mine_up_to("), "= current_user");
        // Snowflake is asked, before any is made, whether it tells a view a user: a view of the session's own made, read
        // and dropped, and only then the answer judged; all one statement, as a page's one request takes it
        List<String> sent = statements(AccessPointPlanner.deploy(model(ACCOUNT, points), "t::On"));
        String probe = "\"T__DESK\".\"LEGEND_LITE$READER\"";
        String asked = "EXECUTE IMMEDIATE $$ CREATE OR REPLACE SECURE TEMPORARY VIEW " + probe + " AS SELECT " + principal
                + " AS \"WHO\" ->> SELECT \"WHO\" FROM " + probe + " ->> DROP VIEW " + probe
                + " ->> SELECT CASE WHEN \"WHO\" IS NULL THEN ";
        List<String> probes = sent.stream().filter(s -> s.startsWith(asked)).toList();
        assertEquals(1, probes.size(), sent.toString());
        assertTrue(probes.getFirst().endsWith(" ELSE NULL END FROM $2 $$"), probes.getFirst());
        assertTrue(sent.stream().allMatch(s -> !s.contains("->>") || s.startsWith("EXECUTE IMMEDIATE $$ ")), sent.toString());
        assertTrue(sent.indexOf(probes.getFirst()) < sent.indexOf(made.apply(ACCOUNT, "VIEW \"T__DESK\".\"EVERY\" ")), sent.toString());
        for (String history : List.of(FILE, SERVER)) {
            assertTrue(statements(AccessPointPlanner.deploy(model(history, points), "t::On")).stream().noneMatch(s ->
                    s.contains("READER")), history);
        }
        assertTrue(statements(AccessPointPlanner.deploy(model(ACCOUNT, every), "t::On")).stream().noneMatch(s ->
                s.contains("READER")), "nothing asks, so nothing is asked");
    }

    /** A function's list and its Decimal are declared as each database takes one: a list's elements are of the parameter's
     *  type but on Snowflake, whose lists are of none, and a Decimal has room for its digits. */
    @Test
    void aListAndADecimalAreDeclaredAsEachDatabaseTakesThem() {
        String points = "p: LH({venues: String[*], above: Decimal[1]|#I{t::Trades.TRADE}#->latest()->filter(t|"
                + "$t.VENUE->in($venues) && ($t.ID > $above))->select(~[ID])})";
        java.util.function.BiFunction<String, String, String> made = (history, begins) -> statements(AccessPointPlanner.deploy(
                model(history, points), "t::On")).stream().filter(s -> s.contains(begins)).findFirst().orElseThrow();
        says(made.apply(FILE, "CREATE OR REPLACE MACRO"), "p(venues, above)", "list_contains((SELECT CAST(venues AS VARCHAR[])), t__Desk_p_t0.VENUE)",
                "ELSE (above + CAST(0 AS DECIMAL(1, 0))) END");
        says(made.apply(SERVER, "CREATE OR REPLACE FUNCTION"), "p(\"venues\" VARCHAR[], \"above\" NUMERIC)", "venue = ANY($1)", "ELSE $2 END");
        says(made.apply(ACCOUNT, "CREATE OR REPLACE FUNCTION"), "(\"VENUES\" ARRAY, \"ABOVE\" DECIMAL(38, 18))",
                "IS NULL THEN NULL ELSE ARRAY_CONTAINS(TO_VARIANT(\"t0\".\"VENUE\"), \"VENUES\") END)", "ELSE \"ABOVE\" END");
        // lite's own query is handed no list on Snowflake, as before
        assertTrue(String.valueOf(assertThrows(RuntimeException.class, () -> Compiler.query(model(ACCOUNT, points),
                "{v: String[*]|#I{t::Trades.TRADE}#->latest()->filter(t|$t.VENUE->in($v))->select(~[ID])}").plan("t::On").sql())
                .getMessage()).contains("which binds no array"));
    }

    /** A function counts the list it is given; lite's own query on Snowflake, which is handed no list, does not. */
    @Test
    void aFunctionCountsItsListInEachDatabasesWords() {
        String points = "p: LH({venues: String[*]|#I{t::Trades.TRADE}#->latest()->filter(t|$venues->isEmpty() ||"
                + " $t.VENUE->in($venues))->select(~[ID])})";
        java.util.function.Function<String, String> made = history -> statements(AccessPointPlanner.deploy(
                model(history, points), "t::On")).stream().filter(s -> s.contains("CREATE OR REPLACE MACRO")
                || s.contains("CREATE OR REPLACE FUNCTION")).findFirst().orElseThrow();
        says(made.apply(FILE), "len((SELECT CAST(venues AS VARCHAR[])))");
        says(made.apply(SERVER), "cardinality($1)");
        says(made.apply(ACCOUNT), "ARRAY_SIZE(\"VENUES\")");
        assertThrows(RuntimeException.class, () -> Compiler.query(model(ACCOUNT, points),
                "{v: String[*]|#I{t::Trades.TRADE}#->latest()->filter(t|$v->isEmpty())->select(~[ID])}").plan("t::On").sql());
    }

    /** On DuckDB a function's argument beside a group is a query of its own, but in an aggregate; lite's own read binds it
     *  as it did. */
    @Test
    void anArgumentBesideAGroupIsAQueryOfItsOwnOnAFile() {
        String points = "p: LH(n: Integer[1]|#I{t::Trades.TRADE}#->latest()->filter(t|$t.ID > $n)->groupBy(~[VENUE],"
                + " ~[X: t|$t.ID->toOne() + $n : v|$v->sum()])->filter(t|$t.X > $n))";
        String macro = statements(AccessPointPlanner.deploy(model(FILE, points), "t::On")).stream().filter(s ->
                s.contains("CREATE OR REPLACE MACRO")).findFirst().orElseThrow();
        says(macro, "ID > CASE WHEN CAST(n AS BIGINT) IS NULL THEN", "HAVING SUM(", "> (SELECT CASE WHEN CAST(n AS BIGINT) IS NULL THEN");
        saysNo(Compiler.query(model(FILE, points), "{n: Integer[1]|#P{t::Desk.p($n)}#}").plan("t::On").sql(), "(SELECT ?");
    }

    /** A text that asks who reads it only in a query inside another is the protected kind too. */
    @Test
    void aTextThatAsksInAnInnerQueryIsMadeAsTheProtectedKind() {
        String rows = "#I{t::Trades.TRADE}#->latest()";
        String mine = rows + "->filter(u|($u.VENUE == currentUserId()) && ($u.ID == $t.ID))";
        for (String filter : List.of(mine + "->size() > 0", mine + "->isEmpty()", "$t.ID->in(" + rows
                + "->filter(u|$u.VENUE == currentUserId())->select(~[ID]))")) {
            String points = "mine: LH(|" + rows + "->filter(t|" + filter + ")->select(~[ID])), mine_up_to: LH(n: Integer[1]|"
                    + rows + "->filter(t|(" + filter + ") && ($t.ID <= $n))->select(~[ID]))";
            List<String> server = statements(AccessPointPlanner.deploy(model(SERVER, points), "t::On"));
            assertTrue(server.stream().anyMatch(s -> s.contains("VIEW t__desk.mine (' || its || ') WITH (security_barrier) AS")), filter);
            List<String> account = statements(AccessPointPlanner.deploy(model(ACCOUNT, points), "t::On"));
            assertTrue(account.stream().anyMatch(s -> s.contains("SECURE VIEW \"T__DESK\".\"MINE\" ")), filter);
            assertTrue(account.stream().anyMatch(s -> s.contains("SECURE FUNCTION \"T__DESK\".\"MINE_UP_TO\"(")), filter);
        }
    }

    /** Whether a query asks who is querying is told of what it reads too: an access point that asks, and no other. */
    @Test
    void whetherAQueryAsksWhoIsQueryingIsToldOfWhatItReads() {
        String rows = "#I{t::Trades.TRADE}#->latest()";
        String points = "mine: LH(|" + rows + "->filter(t|$t.VENUE == currentUserId())->select(~[ID])), every: LH(|" + rows
                + "->select(~[ID]))";
        java.util.function.Predicate<String> asks = query -> AsksWho.of(Compiler.query(model(SERVER, points), query), "t::On");
        assertTrue(asks.test("|#P{t::Desk.mine}#->limit(5)"));
        assertTrue(asks.test("|" + rows + "->extend(~WHO: t|currentUserId())"));
        assertTrue(asks.test("|#P{t::Desk.every}#->join(#P{t::Desk.mine}#->rename(~ID, ~KEY), JoinKind.INNER,"
                + " {e, m|$e.ID == $m.KEY})"));
        assertFalse(asks.test("|#P{t::Desk.every}#->filter(t|$t.ID > 3)"));
        assertFalse(asks.test("|" + rows));
    }

    /** The shapes of the demos' access points are deployed on each database: two tables joined on a renamed key, a
     *  filter on a number, a table's history filtered by a function's argument, and a table read whole. */
    @Test
    void theDemosShapesAreDeployed() {
        String trades = "#I{t::Trades.TRADE}#";
        String shapes = "quotes: LH(|" + trades + "->latest()->select(~[ID, QTY])->join(" + trades + "->latest()"
                + "->select(~[ID, VENUE])->rename(~ID, ~KEY), JoinKind.INNER, {q, i|$q.ID == $i.KEY})->select(~[VENUE, QTY])),"
                + " working: LH(|" + trades + "->latest()->filter(o|$o.QTY > 0.0)->select(~[ID, VENUE, QTY])),"
                + " trades_at: LH(venue: String[1]|" + trades + "->filter(t|$t.VENUE == $venue)),"
                + " versions: LH(|" + trades + "->latest())";
        for (String history : List.of(FILE, SERVER, ACCOUNT)) {
            List<String> sent = statements(AccessPointPlanner.deploy(model(history, shapes), "t::On"));
            for (String name : List.of("quotes", "working", "trades_at", "versions")) {
                assertTrue(sent.stream().anyMatch(s -> s.toLowerCase(java.util.Locale.ROOT).contains("." + name + " (")
                        || s.toLowerCase(java.util.Locale.ROOT).contains("." + name + "(")
                        || s.toLowerCase(java.util.Locale.ROOT).contains(".\"" + name + "\"")), name + " on " + history);
            }
        }
    }

    /** A sort in a view's text says its direction, which a reader's session may otherwise choose; lite's own does not. */
    @Test
    void aSortInAViewsTextSaysItsDirection() {
        String sorted = "p: LH(|#I{t::Trades.TRADE}#->latest()->sort(ascending(~DAY))->limit(1)->select(~[ID]))";
        for (String history : List.of(FILE, SERVER, ACCOUNT)) {
            String view = statements(AccessPointPlanner.deploy(model(history, sorted), "t::On")).stream().filter(s ->
                    s.contains("CREATE OR REPLACE VIEW") && s.contains("ORDER BY")).findFirst().orElseThrow();
            says(view, " ASC NULLS LAST");
            saysNo(ofItsTables(model(history, sorted), "|#P{t::Desk.p}#"), " ASC");
        }
    }

    /** The plan makes each table where it is missing before it makes any view, and asks each that is there for its columns
     *  alone: no statement of it reads a row of an ingest's table, but for the view's own text, which its readers send. */
    @Test
    void aDeployMakesEachTableFirstAndReadsNoRow() {
        for (String history : List.of(FILE, SERVER, ACCOUNT, BILLED)) {
            String deploys = "deploys: [ %s ]; history: t::History keep [ appended: all, milestoned: versions ];";
            List<String> sent = statements(AccessPointPlanner.deploy(model(history, POINTS, deploys.formatted("t::Trades")), "t::On"));
            assertTrue(sent.stream().anyMatch(s -> TRADES_MAKING.matcher(s).find()), history + ": " + sent);
            for (String s : sent) {
                assertFalse(READS_TRADES.matcher(s).find(), history + ": " + s);
            }
            if (!history.equals(BILLED)) {
                List<String> whole = statements(AccessPointPlanner.deploy(model(history, POINTS), "t::On"));
                List<String> tables = sent.subList(0, sent.size() - 1);
                int last = whole.indexOf(tables.getLast());
                assertEquals(tables, whole.stream().filter(tables::contains).toList(), history);
                assertTrue(whole.stream().skip(last + 1).noneMatch(s -> TRADES_MAKING.matcher(s).find()), history);
                if (history.equals(ACCOUNT)) {
                    // Snowflake undoes none, so all is asked before anything is made: a refused table or access point leaves none
                    List<String> asked = whole.subList(0, 3);
                    assertTrue(asked.stream().noneMatch(s -> s.matches("(?is).*\\b(IF NOT EXISTS|ALTER TABLE)\\b.*")), asked.toString());
                    says(asked.get(0), "'(access point t::Desk.trades, deployed by legend-lite)'");
                    assertEquals(tables.getFirst(), asked.get(1));
                    says(asked.get(2), "{'TRADES': 0, 'TRADES_REFRESHED': 1, 'AT_REFRESHED': 2, 'REFRESHED': 3, 'REFRESHED_FROM': 4}");
                    says(whole.get(3), "CREATE SCHEMA IF NOT EXISTS \"T__DESK\"");
                    assertEquals(tables.subList(1, tables.size()), whole.subList(4, last + 1));
                } else {
                    assertEquals(tables.size() - 1, last, history);
                }
            }
        }
    }

    private static final java.util.regex.Pattern TRADES_MAKING = java.util.regex.Pattern.compile(
            "(?i)CREATE TABLE (IF NOT EXISTS )?[^( ]*\\bTRADE\\b");

    /** A read of the table's rows: DuckDB describes a table by a statement that begins so too. */
    private static final java.util.regex.Pattern READS_TRADES = java.util.regex.Pattern.compile(
            "(?i)\\b(FROM|JOIN|INTO|UPDATE|USING) (\\S+\\.)?[\"`]?TRADE\\b");

    /** The plan holds what is deployed to the model before it makes any schema, view or function, holds each again once all
     *  are made, and answers last: what is made, what is left out, and what an earlier deploy left that the model no longer
     *  has. */
    @Test
    void theOrderOfADeploy() {
        List<String> sent = statements(AccessPointPlanner.deploy(model(FILE, POINTS + ", gone: LH(Deephaven, |"
                + "#I{t::Trades.TRADE}#->latest())"), "t::On"));
        int schema = sent.indexOf("Create Schema if not exists t__Desk;");
        assertTrue(sent.subList(0, schema).stream().noneMatch(s -> s.contains("CREATE OR REPLACE")), sent.toString());
        says(sent.get(schema - 3), "SET VARIABLE legend_lite_asking");
        says(sent.get(schema - 2), "SET VARIABLE legend_lite_before");
        says(sent.get(schema - 1), "THEN error(", "'t__Desk.trades', 'view', '(access point t::Desk.trades, deployed by"
                + " legend-lite)', CAST(NULL AS VARCHAR[]), ['ID', 'VENUE', 'DAY', 'TODAY', 'NOW', 'MONDAY']",
                "'t__Desk.at', 'function', '(access point t::Desk.at, deployed by legend-lite)', ['VENUE', 'since', 'n', 'from'],"
                        + " ['ID', 'SHARE']");
        saysNo(sent.get(schema - 1), "gone");
        List<String> begins = List.of("CREATE OR REPLACE VIEW t__Desk.trades ", "COMMENT ON VIEW t__Desk.trades IS",
                "CREATE OR REPLACE MACRO t__Desk.\"at\"", "COMMENT ON MACRO TABLE t__Desk.\"at\" IS",
                "CREATE OR REPLACE VIEW t__Desk.trades_refreshed ", "COMMENT ON VIEW t__Desk.trades_refreshed IS",
                "CREATE OR REPLACE VIEW t__Desk.at_refreshed ", "COMMENT ON VIEW t__Desk.at_refreshed IS",
                "CREATE OR REPLACE VIEW t__Desk.refreshed ", "COMMENT ON VIEW t__Desk.refreshed IS",
                "CREATE OR REPLACE VIEW t__Desk.refreshed_from ", "COMMENT ON VIEW t__Desk.refreshed_from IS",
                "SET VARIABLE legend_lite_asking", "SET VARIABLE legend_lite_after", "SELECT CASE f.which ");
        assertEquals(schema + 2 + begins.size(), sent.size(), sent.toString());
        for (int i = 0; i < begins.size(); i++) {
            assertTrue(sent.get(schema + 1 + i).startsWith(begins.get(i)), begins.get(i) + " in: " + sent.get(schema + 1 + i));
        }
        says(sent.getLast(), "SELECT 0 AS ord, 't::Desk.trades' AS access_point, 't__Desk.trades' AS name, 'view' AS kind",
                "SELECT 1 AS ord, 't::Desk.at' AS access_point, 't__Desk.at' AS name, 'function' AS kind",
                "SELECT 2 AS ord, 't::Desk.refreshed' AS access_point, 't__Desk.refreshed' AS name, 'view' AS kind",
                "SELECT 4 AS ord, 't::Desk.gone' AS access_point, NULL AS name, 'left out: its target is Deephaven' AS kind",
                "'left over ' || o.k", "NOT IN ('t::Desk.trades', 't::Desk.at', 't::Desk.trades_refreshed', 't::Desk.at_refreshed',"
                        + " 't::Desk.refreshed', 't::Desk.refreshed_from')");
    }

    /** A deployment's query runs on its live target where it has one; its access points are deployed where its history
     *  is, in that database's words. */
    @Test
    void aDeploymentWithALiveTargetIsDeployedOnItsHistory() {
        ModelContext ctx = model(SERVER, POINTS, LIVE + " history: t::History keep [ appended: all, milestoned: versions ];");
        says(Compiler.query(ctx, "|#P{t::Desk.trades}#").plan("t::On").sql(), "current_date AS TODAY", "FROM TRADE AS t0");
        List<String> sent = statements(AccessPointPlanner.deploy(ctx, "t::On"));
        assertEquals("SELECT pg_advisory_xact_lock(7417001)", sent.getFirst());
        int schema = IntStream.range(0, sent.size()).filter(i -> sent.get(i).contains("Create Schema if not exists t__desk;"))
                .findFirst().orElseThrow();
        says(sent.get(schema + 1), "CREATE OR REPLACE VIEW t__desk.trades (' || its || ') AS '", "FROM trade AS \"t0\"");
        says(Compiler.query(ctx, "|#P{t::Desk.trades}#").plan("t::On").sql(), "FROM TRADE AS t0");
    }

    private static void refused(Class<? extends RuntimeException> as, String words, String points) {
        String said = String.valueOf(assertThrows(as, () -> AccessPointPlanner.deploy(model(FILE, points), "t::On"))
                .getMessage());
        assertTrue(said.contains(words), words + " in: " + said);
    }

    private static final java.util.regex.Pattern ACCESS = java.util.regex.Pattern.compile(
            "(?i)\\b(GRANT|REVOKE|DEFAULT PRIVILEGES|OWNERSHIP|OWNER TO)\\b");

    private static final java.util.regex.Pattern DROPS = java.util.regex.Pattern.compile(
            "(?i)\\bDROP (?!VIEW \\S*\"LEGEND_LITE\\$|TABLE IF EXISTS \"?__)");

    /** Who may read what is the entitlements service's alone to say, and what people read stays: on every database lite
     *  deploys on, no statement gives, takes or restores access, and none drops anything but what its session alone sees. */
    @Test
    void noStatementOfADeployGivesOrTakesAccessNorDropsWhatPeopleRead() {
        String rows = "#I{t::Trades.TRADE}#->latest()->select(~[ID, VENUE])";
        String points = POINTS.strip() + ", mine: LH(|" + rows + "->filter(t|$t.VENUE == currentUserId())), mine_up_to: LH("
                + "n: Integer[1]|" + rows + "->filter(t|($t.VENUE == currentUserId()) && ($t.ID <= $n)))";
        String keeps = "deploys: [ t::Desk ]; history: t::History%s keep [ appended: all, milestoned: versions ];";
        java.util.Set<String> deployed = new java.util.TreeSet<>();
        for (List<String> on : List.of(List.of(FILE, ""), List.of(FILE, " as Iceberg(catalog=t::Lake, namespace='desk')"), List.of(
                SERVER, ""), List.of(ACCOUNT, ""), List.of(ACCOUNT, " as Iceberg"), List.of(BILLED, ""))) {
            deployed.add(on.getFirst().substring("type: ".length(), on.getFirst().indexOf(';')));
            ExecutionPlan.Sequence plan = (ExecutionPlan.Sequence) AccessPointPlanner.deploy(model(on.getFirst(),
                    points, keeps.formatted(on.getLast())), "t::On").root();
            List<String> sent = new java.util.ArrayList<>(plan.first().stream().map(e -> e.sql().statement()).toList());
            sent.addAll(statements(ExecutionPlan.writing(List.of(), plan)));
            for (String s : sent) {
                assertFalse(ACCESS.matcher(s).find(), on + ": " + s);
                assertFalse(DROPS.matcher(s).find(), on + ": " + s);
            }
        }
        // Databricks lands no batch of a deployment's yet, so none is deployed on it
        java.util.Set<String> lands = new java.util.TreeSet<>(java.util.Set.of("Databricks"));
        lands.addAll(deployed);
        assertEquals(lands, new java.util.TreeSet<>(com.legend.database.Databases.implemented().stream().filter(
                HistoryPlanner::landsOn).map(Enum::name).toList()), "a database that takes a deploy is held here too");
    }

    /** Its tables alone where none of its access points is its history's to serve, or lite deploys none there so far: each
     *  is said to be left out, and why. */
    @Test
    void aDeployThatServesNoAccessPointMakesItsTables() {
        List<String> live = statements(AccessPointPlanner.deploy(model(FILE,
                "p: LH(Deephaven, |#I{t::Trades.TRADE}#->latest())"), "t::On"));
        assertTrue(live.stream().anyMatch(s -> s.startsWith("CREATE TABLE IF NOT EXISTS TRADE(")), live.toString());
        says(live.getLast(), "'t::Desk.p'", "'left out: its target is Deephaven'");
        saysNo(String.join("\n", live), "CREATE OR REPLACE", "t__Desk");

        List<String> elsewhere = statements(AccessPointPlanner.deploy(model(BILLED, POINTS), "t::On"));
        says(String.join("\n", elsewhere), "CREATE TABLE IF NOT EXISTS `TRADE`");
        says(elsewhere.getLast(), "'t::Desk.trades'", "'t::Desk.at'",
                "'left out: access points are not deployed as views on BigQuery so far'");
        saysNo(String.join("\n", elsewhere), "CREATE OR REPLACE VIEW", "t__Desk");

        // and with no data product at all, an answer of the same columns and no row
        List<String> alone = statements(AccessPointPlanner.deploy(model("type: BigQuery; specification: BigQuery {"
                + " projectId: 'p'; defaultDataset: 'lake'; }; auth: GCPApplicationDefaultCredentials;", POINTS,
                "deploys: [ t::Trades ]; history: t::History keep [ appended: all, milestoned: versions ];"), "t::On"));
        says(String.join("\n", alone), "CREATE TABLE IF NOT EXISTS `TRADE`");
        assertTrue(alone.getLast().startsWith("SELECT `r`.`access_point` AS `access_point`, `r`.`name` AS `name`, `r`.`kind` AS"
                + " `kind`\nFROM "), alone.getLast());
    }

    /** A read of the product says by which of its database's codes it is told that the product is not there, or may not be
     *  read: on Snowflake a view's reader who may not use its database is told that their session has none. */
    @Test
    void aReadOfTheProductSaysTheCodesItIsRefusedBy() {
        String points = "all: LH(|#I{t::Trades.TRADE}#->latest()), p: LH(n: Integer[1]|#I{t::Trades.TRADE}#->latest()->filter(t|$t.ID == $n))";
        java.util.function.BiFunction<String, String, List<List<String>>> codes = (history, point) -> Compiler.query(model(history,
                points), "|#P{t::Desk." + point + "}#").plan("t::On").plan().answerSql().sites().stream().map(
                        com.legend.executionplan.ExecutionPlan.Site::codes).toList();
        assertEquals(List.of(List.of("2003", "90105"), List.of("904")), codes.apply(ACCOUNT, "all"));
        assertEquals(List.of(List.of("2143"), List.of("904")), codes.apply(ACCOUNT, "p(1)"));
        assertEquals(List.of(List.of("42P01", "42703"), List.of("42501")), codes.apply(SERVER, "all"));
        assertEquals(List.of(List.of("42883", "3F000", "42703"), List.of("42501")), codes.apply(SERVER, "p(1)"));
        // DuckDB tells no code, so by how its words begin
        List<String> column = List.of("Binder Error: Table \"", "Binder Error: Values list \"", "Binder Error: Referenced column \"");
        assertEquals(List.of(List.of("Catalog Error: Table with name all does not exist",
                "Catalog Error: Table with name \"t__Desk.all\" does not exist"), column), codes.apply(FILE, "all"));
        assertEquals(List.of(List.of("Catalog Error: Table Function with name p does not exist",
                "Binder Error: Macro p() does not support the supplied arguments"), column), codes.apply(FILE, "p(1)"));
    }

    /** A view keeps no order, so what is sorted by a value that it does not show, or that is not carried to its column as it
     *  is, can neither be deployed nor read: nobody could ask for its rows in that order. */
    @Test
    void anAccessPointSortedByWhatItDoesNotShowIsRefused() {
        String hidden = ", which it does not show, and a view keeps no order, so nobody could ask for its rows in that one."
                + " Show it, sort after the select by what it shows, or take the sort away";
        String lost = " before its rows are made distinct or grouped, and a view keeps no order, so nobody could ask for its rows"
                + " in that one. Sort it after that by what it shows, or take the sort away";
        Map<String, String> refused = new java.util.LinkedHashMap<>();
        refused.put(BY_QTY + "->select(~[ID])", "QTY" + hidden);
        refused.put(BY_QTY + "->limit(3)->select(~[ID])", "QTY" + hidden);
        refused.put(BY_QTY + "->limit(9)->sort(~ID->ascending())->select(~[ID, VENUE])", "QTY" + hidden);
        refused.put("->sort([~VENUE->ascending(), ~QTY->descending()])->select(~[ID, VENUE])", "QTY" + hidden);
        refused.put(BY_QTY + "->project(~[QTY: t|$t.ID])", "QTY" + hidden);
        refused.put(BY_QTY + "->limit(3)->project(~[QTY: t|$t.QTY->toOne() + 1])", "QTY" + hidden);
        refused.put("->extend(~[K: t|$t.VENUE->toOne()->toLower()])->sort(~K->ascending())->select(~[VENUE])", "K" + hidden);
        refused.put("->groupBy(~[VENUE], ~[N: t|$t.ID : y|$y->count()])->sort(~N->descending())->select(~[VENUE])", "N" + hidden);
        refused.put(BY_QTY + "->limit(3)->select(~[ID, QTY])->distinct()", "QTY" + lost);
        refused.put(BY_QTY + "->select(~[VENUE])->distinct()", "QTY" + lost);
        refused.put("let first = #I{t::Trades.TRADE}#->latest()" + BY_QTY + "->limit(5)->select(~[ID]); $first->filter(t|$first->filter(y|"
                + "$y.ID > $t.ID)->size() > 1);", "QTY" + hidden);
        refused.put("t::Trade.all()->sortBy(t|$t.venue->toOne()->toLower())->project(~[ID: t|$t.id])->withMapping(t::OfTrades)",
                "a value made of VENUE" + hidden);
        refused.forEach((point, words) -> {
            for (String history : List.of(FILE, SERVER, ACCOUNT)) {
                ModelContext ctx = model(history, sorted(point));
                String said = "the access point t::Desk.p is not deployed on " + (history.equals(FILE) ? "DuckDB"
                        : history.equals(SERVER) ? "Postgres" : "Snowflake")
                        + ": it is sorted by " + words;
                assertEquals(said, assertThrows(NotImplementedException.class, () -> AccessPointPlanner.deploy(ctx, "t::On"), point)
                        .getMessage());
                assertEquals(said, assertThrows(NotImplementedException.class, () -> Compiler.query(ctx, "|#P{t::Desk.p}#")
                        .plan("t::On"), point).getMessage());
            }
        });
    }

    /** The order of an access point is asked for again by the column that shows it, whatever name that has and however far
     *  the sort is from it. */
    @Test
    void theOrderOfAnAccessPointIsAskedByTheColumnThatShowsIt() {
        Map<String, String> asked = new java.util.LinkedHashMap<>();
        asked.put(BY_QTY, "QTY DESC");
        asked.put(BY_QTY + "->limit(5)->select(~[ID, QTY])", "QTY DESC");
        asked.put(BY_QTY + "->drop(2)->filter(t|$t.ID > 1)->limit(3)", "QTY DESC");
        asked.put(BY_QTY + "->rename(~QTY, ~Q)", "Q DESC");
        asked.put(BY_QTY + "->limit(5)->rename(~QTY, ~Q)->rename(~ID, ~QTY)", "Q DESC");
        asked.put(BY_QTY + "->project(~[QTY: t|$t.ID, Q: t|$t.QTY])", "Q DESC");
        asked.put(BY_QTY + "->limit(9)->select(~[ID, VENUE])->sort(~ID->ascending())", "ID");
        asked.put("->sort([~VENUE->ascending(), ~QTY->descending()])->limit(5)->select(~[QTY, VENUE])", "VENUE, QTY DESC");
        asked.put("->extend(over(~VENUE, ~QTY->descending()), ~[R: {p,w,r|$p->rowNumber($r)}])->sort(~R->ascending())->limit(5)"
                + "->select(~[ID, R])", "R");
        asked.put("t::Trade.all()->sortByReversed(t|$t.qty)->limit(5)->project(~[ID: t|$t.id, Q: t|$t.qty])->withMapping(t::OfTrades)",
                "Q DESC");
        asked.put("->select(~[VENUE, QTY, ID])->pivot(~VENUE, ['A'], ~Q: t|$t.QTY : y|$y->sum())->sort(~'A__|__Q'->ascending())->limit(5)"
                + "->select(~[ID, 'A__|__Q'])", "A__|__Q");
        // one row is in every order
        asked.put(BY_QTY + "->limit(1)->select(~[ID])", "");
        asked.put(BY_QTY + "->groupBy(~[VENUE], ~[N: t|$t.ID : y|$y->count()])", "");
        asked.forEach((point, order) -> {
            for (String history : List.of(SERVER, ACCOUNT)) {
                ModelContext ctx = model(history, sorted(point));
                AccessPointPlanner.deploy(ctx, "t::On");
                String sql = Compiler.query(ctx, "|#P{t::Desk.p}#").plan("t::On").sql();
                assertEquals(order, sql.contains("ORDER BY") ? sql.replaceAll("(?s).*ORDER BY", "").replaceAll("\"?\\w+\"?\\.", "")
                        .replaceAll("\"| NULLS (FIRST|LAST)", "").toUpperCase(java.util.Locale.ROOT).strip() : "", point + ": " + sql);
            }
        });
    }

    private static final String BY_QTY = "->sort(~QTY->descending())";

    /** The access point p of the rows {@code of} makes, of the trades where it names no others. */
    private static String sorted(String of) {
        return "p: LH({|" + (of.startsWith("->") ? "#I{t::Trades.TRADE}#->latest()" : "") + of + "})";
    }

    @Test
    void whatIsRefusedByName() {
        String rows = "#I{t::Trades.TRADE}#->latest()";
        String parameter = "a function's parameter is one value or none of a String, an Integer, a Float, a Decimal, a Number,"
                + " a Boolean, a StrictDate, a DateTime, a Date or an enumeration, or a list of String, Integer, StrictDate or an enumeration";
        refused(NotImplementedException.class, "the access point t::Desk.p takes xs: Boolean[*], and " + parameter,
                "p: LH(xs: Boolean[*]|" + rows + "->filter(t|($t.ID > 1)->in($xs)))");
        refused(TypeInferenceException.class, "in the access point 't::Desk.p': its function returns Integer, not a relation",
                "p: LH(|1 + 1)");
        refused(TypeInferenceException.class, "the access point t::Desk.p has two columns that are one name to a database, ID"
                + " and id", "p: LH(|" + rows + "->select(~[ID])->extend(~[id: t|$t.ID]))");
        refused(IllegalArgumentException.class, "the access points t::Desk.p and t::Desk.P would be deployed under one name,"
                + " t__Desk.P", "p: LH(|" + rows + "), P: LH(|" + rows + ")");
        // a full join on a parameter alone, which Postgres would make and never read
        String joined = "p: LH(n: Integer[1]|" + rows + "->join(" + rows + "->select(~[ID])->rename(~ID, ~KEY), JoinKind.FULL,"
                + " {a, b|$n == 1})->select(~[ID, KEY]))";
        says(String.valueOf(assertThrows(NotImplementedException.class, () -> AccessPointPlanner.deploy(model(SERVER, joined),
                "t::On")).getMessage()), "the access point t::Desk.p is not deployed on ", "a full join on no equality of its two"
                        + " sides reached Postgres");
        String said = String.valueOf(assertThrows(IllegalArgumentException.class, () -> AccessPointPlanner.deploy(model(FILE,
                POINTS, LIVE), "t::On")).getMessage());
        assertTrue(said.contains("the deployment t::On has no history target"), said);

        assertTrue(String.valueOf(assertThrows(IllegalArgumentException.class, () -> AccessPointPlanner.deploy(model(FILE,
                POINTS), "t::Nowhere")).getMessage()).contains("t::Nowhere"));
    }
}
