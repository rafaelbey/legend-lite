// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.PlanJson;
import com.legend.planner.DeploymentCommand.DatasetFile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The lists of the rights that a deployment's accounts need, as an administrator is shown them on each database. That they are
 *  what is needed, and no more, is asked of a server (AccountRightsPostgresTest). */
class NeededRightsTest {

    private static final String DESK = """
            ###Lakehouse
            Ingest desk::Trades Delta<CSV(parseHeader=true)> writeMode=AppendOnly datasetGroup=desk
            [ TRADE( ID: Varchar(8)[1], BOOK: Varchar(8), QTY: BigInt ); ]
            Ingest desk::Views datasetGroup=desk
            [ HELD( |#I{desk::Trades.TRADE}#->groupBy(~[BOOK], ~[QTY: x|$x.QTY : y|$y->sum()]) ) pk=[ BOOK ]
              writeMode=BatchMilestoned; ]
            Deployment desk::On
            { deploys: [ desk::Trades, desk::Views, desk::Book ]; history: desk::Lake%s keep [ appended: all, milestoned: versions ]; }

            ###DataProduct
            DataProduct desk::Book
            { title: 'Book' accessPoints: [ g ('What each book holds') [
              held: LH(|#I{desk::Views.HELD}#->latest()->select(~[BOOK, QTY])),
              of: LH({book: String[1]|#I{desk::Views.HELD}#->latest()->filter(x|$x.BOOK == $book)->select(~[BOOK, QTY])})%s
            ] ] }

            ###Relational
            Database desk::DB ( )

            ###Connection
            RelationalDatabaseConnection desk::Lake { store: desk::DB; %s }
            """;

    private static final String ACCOUNT = "type: Snowflake; specification: Snowflake { name: 'lake'; account: 'acme'; warehouse:"
            + " 'desk_wh'; region: 'us-east-1'; }; auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K';"
            + " passPhraseVaultReference: 'P'; };";

    private static final String SERVER = "type: Postgres; specification: Static { name: 'lake'; host: 'nowhere'; port: 1; };"
            + " auth: Test;";

    private static final String MINE = ",\n mine: LH(|#I{desk::Views.HELD}#->latest()->filter(x|$x.BOOK == currentUserId())"
            + "->select(~[BOOK, QTY]))";

    private static NeededRights rights(String as, String more, String connection) {
        return NeededRights.of(model(as, more, connection), "desk::On");
    }

    private static ModelContext model(String as, String more, String connection) {
        return Compiler.compileModel(DESK.formatted(as, more, connection));
    }

    /** Each account, whether its list is for before the first deploy, and its statements. */
    private static String listed(NeededRights rights) {
        return rights.accounts().stream().map(a -> a.does() + ", by " + a.by() + ", " + a.when().substring(0, a.when().indexOf(' '))
                + "\n" + a.rights().stream().map(r -> "  " + r.statement() + "\n").collect(Collectors.joining())).collect(
                        Collectors.joining());
    }

    @Test
    void onAServerWhoseOwnersGiveTheRights() {
        NeededRights rights = rights("", "", SERVER);
        assertEquals("""
                gives rights on desk::On, by an administrator of the database, before
                  GRANT CONNECT ON DATABASE lake TO <gives rights on desk::On> WITH GRANT OPTION
                  GRANT TEMPORARY ON DATABASE lake TO <gives rights on desk::On> WITH GRANT OPTION
                  ALTER DEFAULT PRIVILEGES FOR ROLE <deploys desk::On> GRANT USAGE ON SCHEMAS TO <gives rights on desk::On> WITH GRANT OPTION
                  ALTER DEFAULT PRIVILEGES FOR ROLE <deploys desk::On> GRANT SELECT, INSERT, UPDATE ON TABLES TO <gives rights on desk::On> WITH GRANT OPTION
                  ALTER DEFAULT PRIVILEGES FOR ROLE <deploys desk::On> GRANT EXECUTE ON FUNCTIONS TO <gives rights on desk::On> WITH GRANT OPTION
                deploys desk::On, by an administrator of the database, before
                  GRANT CONNECT ON DATABASE lake TO <deploys desk::On>
                  GRANT CREATE ON DATABASE lake TO <deploys desk::On>
                  GRANT TEMPORARY ON DATABASE lake TO <deploys desk::On>
                  ALTER DEFAULT PRIVILEGES FOR ROLE <deploys desk::On> REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC
                loads desk::Trades, by gives rights on desk::On, after
                  GRANT CONNECT ON DATABASE lake TO <loads desk::Trades>
                  GRANT TEMPORARY ON DATABASE lake TO <loads desk::Trades>
                  GRANT USAGE ON SCHEMA desk TO <loads desk::Trades>
                  GRANT SELECT, INSERT ON desk.trade TO <loads desk::Trades>
                  GRANT SELECT, INSERT, UPDATE ON desk.batch_lock TO <loads desk::Trades>
                  GRANT SELECT, INSERT ON desk.batch_metadata TO <loads desk::Trades>
                refreshes desk::Views, by gives rights on desk::On, after
                  GRANT CONNECT ON DATABASE lake TO <refreshes desk::Views>
                  GRANT TEMPORARY ON DATABASE lake TO <refreshes desk::Views>
                  GRANT USAGE ON SCHEMA desk TO <refreshes desk::Views>
                  GRANT SELECT, INSERT, UPDATE ON desk.held TO <refreshes desk::Views>
                  GRANT SELECT ON desk.trade TO <refreshes desk::Views>
                  GRANT SELECT, INSERT, UPDATE ON desk.batch_lock TO <refreshes desk::Views>
                  GRANT SELECT, INSERT ON desk.batch_metadata TO <refreshes desk::Views>
                reads desk::Book, by gives rights on desk::On, after
                  GRANT CONNECT ON DATABASE lake TO <reads desk::Book>
                  GRANT USAGE ON SCHEMA desk__book TO <reads desk::Book>
                  GRANT SELECT ON desk__book.held TO <reads desk::Book>
                  GRANT EXECUTE ON FUNCTION desk__book.of(VARCHAR) TO <reads desk::Book>
                  GRANT SELECT ON desk__book.held_refreshed TO <reads desk::Book>
                  GRANT SELECT ON desk__book.of_refreshed TO <reads desk::Book>
                  GRANT SELECT ON desk__book.refreshed TO <reads desk::Book>
                  GRANT SELECT ON desk__book.refreshed_from TO <reads desk::Book>
                """, listed(rights));
        assertTrue(rights.says().startsWith("The rights that the accounts of desk::On need on the Postgres database lake."
                + " legend-lite gives nobody a right: it runs none of these statements"), rights.says());
    }

    /** As a role is given rights there: in schemas that whoever gives them makes and owns, so that who deploys gives none. */
    @Test
    void onAnAccountOfRoles() {
        NeededRights rights = rights("", MINE, ACCOUNT);
        String expected = """
                gives rights on desk::On, by an administrator of the database, before
                  GRANT USAGE ON WAREHOUSE "DESK_WH" TO ROLE <gives rights on desk::On> WITH GRANT OPTION
                  GRANT USAGE ON DATABASE "LAKE" TO ROLE <gives rights on desk::On> WITH GRANT OPTION
                  GRANT CREATE SCHEMA ON DATABASE "LAKE" TO ROLE <gives rights on desk::On>
                deploys desk::On, by gives rights on desk::On, before
                  GRANT USAGE ON WAREHOUSE "DESK_WH" TO ROLE <deploys desk::On>
                  GRANT USAGE ON DATABASE "LAKE" TO ROLE <deploys desk::On>
                  CREATE SCHEMA IF NOT EXISTS "LAKE"."DESK" WITH MANAGED ACCESS
                  CREATE SCHEMA IF NOT EXISTS "LAKE"."DESK__BOOK" WITH MANAGED ACCESS
                  GRANT USAGE, CREATE TABLE ON SCHEMA "LAKE"."DESK" TO ROLE <deploys desk::On>
                  GRANT USAGE, CREATE VIEW, CREATE FUNCTION ON SCHEMA "LAKE"."DESK__BOOK" TO ROLE <deploys desk::On>
                loads desk::Trades, by gives rights on desk::On, after
                  GRANT USAGE ON WAREHOUSE "DESK_WH" TO ROLE <loads desk::Trades>
                  GRANT USAGE ON DATABASE "LAKE" TO ROLE <loads desk::Trades>
                  GRANT USAGE ON SCHEMA "LAKE"."DESK" TO ROLE <loads desk::Trades>
                  GRANT SELECT, INSERT ON TABLE "LAKE"."DESK"."TRADE" TO ROLE <loads desk::Trades>
                  GRANT SELECT, UPDATE ON TABLE "LAKE"."DESK"."BATCH_LOCK_DESK__TRADES" TO ROLE <loads desk::Trades>
                  GRANT SELECT, INSERT ON TABLE "LAKE"."DESK"."BATCH_METADATA" TO ROLE <loads desk::Trades>
                refreshes desk::Views, by gives rights on desk::On, after
                  GRANT USAGE ON WAREHOUSE "DESK_WH" TO ROLE <refreshes desk::Views>
                  GRANT USAGE ON DATABASE "LAKE" TO ROLE <refreshes desk::Views>
                  GRANT USAGE ON SCHEMA "LAKE"."DESK" TO ROLE <refreshes desk::Views>
                  GRANT SELECT, INSERT, UPDATE ON TABLE "LAKE"."DESK"."HELD" TO ROLE <refreshes desk::Views>
                  GRANT SELECT ON TABLE "LAKE"."DESK"."TRADE" TO ROLE <refreshes desk::Views>
                  GRANT SELECT, UPDATE ON TABLE "LAKE"."DESK"."BATCH_LOCK_DESK__VIEWS" TO ROLE <refreshes desk::Views>
                  GRANT SELECT, INSERT ON TABLE "LAKE"."DESK"."BATCH_METADATA" TO ROLE <refreshes desk::Views>
                  GRANT SELECT ON TABLE "LAKE"."DESK"."BATCH_LOCK_DESK__TRADES" TO ROLE <refreshes desk::Views>
                reads desk::Book, by gives rights on desk::On, after
                  GRANT USAGE ON WAREHOUSE "DESK_WH" TO ROLE <reads desk::Book>
                  GRANT USAGE ON DATABASE "LAKE" TO ROLE <reads desk::Book>
                  GRANT USAGE ON SCHEMA "LAKE"."DESK__BOOK" TO ROLE <reads desk::Book>
                  GRANT SELECT ON VIEW "LAKE"."DESK__BOOK"."HELD" TO ROLE <reads desk::Book>
                  GRANT USAGE ON FUNCTION "LAKE"."DESK__BOOK"."OF"(VARCHAR) TO ROLE <reads desk::Book>
                  GRANT SELECT ON VIEW "LAKE"."DESK__BOOK"."MINE" TO ROLE <reads desk::Book>
                  GRANT SELECT ON VIEW "LAKE"."DESK__BOOK"."HELD_REFRESHED" TO ROLE <reads desk::Book>
                  GRANT SELECT ON VIEW "LAKE"."DESK__BOOK"."OF_REFRESHED" TO ROLE <reads desk::Book>
                  GRANT SELECT ON VIEW "LAKE"."DESK__BOOK"."MINE_REFRESHED" TO ROLE <reads desk::Book>
                  GRANT SELECT ON VIEW "LAKE"."DESK__BOOK"."REFRESHED" TO ROLE <reads desk::Book>
                  GRANT SELECT ON VIEW "LAKE"."DESK__BOOK"."REFRESHED_FROM" TO ROLE <reads desk::Book>
                """;
        assertEquals(expected, listed(rights));
        // what a table is there is said of each, and what its loads take their turns at is an ordinary one
        assertEquals(expected.replaceAll("ON TABLE (\"LAKE\".\"DESK\".\"(TRADE|HELD|BATCH_METADATA)\")", "ON ICEBERG TABLE $1")
                .replace("USAGE, CREATE TABLE ON", "USAGE, CREATE ICEBERG TABLE, CREATE TABLE ON"), listed(rights(" as Iceberg",
                        MINE, ACCOUNT)));
        // the account's own switch is told of where a view asks who reads it, as a deploy says that it is off, and is no line
        String told = "Where a deploy is refused with \"the database tells a view no user here, so an access point that asks who reads"
                + " it would answer nobody's rows (desk::Book.mine): none is deployed\"";
        assertTrue(rights.accounts().get(1).notes().stream().anyMatch(n -> n.startsWith(told)), rights.script());
        assertFalse(rights("", "", ACCOUNT).script().contains("READ SESSION"));
    }

    /** What an ingest lands may be refreshed from by the same account, which needs that list too: it is told so. */
    @Test
    void whatIsRefreshedAfterALoadNeedsItsOwnList() {
        NeededRights rights = NeededRights.of(Compiler.compileModel(DESK.replace("desk::Views datasetGroup", "desk::Views"
                + " autoTrigger=true datasetGroup").formatted("", "", SERVER)), "desk::On");
        assertEquals(List.of("What it lands is followed by a refresh of desk::Views, as the same account (autoTrigger=true): it needs"
                + " the list of whoever refreshes that too, or the refresh is refused and what it landed stays"), rights.accounts()
                        .get(2).notes());
        assertEquals(List.of(), rights.accounts().get(3).notes());
        assertEquals(List.of(), rights("", "", SERVER).accounts().get(2).notes());
    }

    /** Whichever files a feed takes, a load of one that has rows needs the same of its tables. */
    @Test
    void theKindOfItsFilesChangesNothing() {
        for (String format : List.of("Parquet", "JSON")) {
            assertEquals(listed(rights("", "", ACCOUNT)), listed(NeededRights.of(Compiler.compileModel(DESK.replace(
                    "CSV(parseHeader=true)", format).formatted("", "", ACCOUNT)), "desk::On")), format);
        }
    }

    /** A file's address is no part of the model, so what reading it there takes is said and is no line. */
    @Test
    void whoeverLoadsIsToldWhatAFileOnAStageTakes() {
        NeededRights rights = rights("", "", ACCOUNT);
        assertEquals(List.of("A load that is told where a file is (--address, addresses= in Python, a page's link) has Snowflake"
                + " read it there as this account. Where that is on a stage, whoever gives rights on the stage gives this account"
                + " USAGE on an external one or READ on an internal one, and USAGE on its schema and its database where they are"
                + " not those below"), rights.accounts().get(2).notes());
        assertEquals(List.of(), rights.accounts().get(3).notes(), "a refresh reads no file");
    }

    /** One text is a script: every line of it a comment or a statement with why it is needed. */
    @Test
    void asAScript() {
        List<String> lines = rights("", MINE, ACCOUNT).script().lines().toList();
        for (String line : lines) {
            assertTrue(line.isEmpty() || line.startsWith("-- ") && line.length() <= 120 || line.matches("(GRANT|CREATE SCHEMA|ALTER"
                    + " DEFAULT PRIVILEGES) [^;]*;  -- \\S.*"), line);
        }
        assertTrue(lines.contains("GRANT SELECT, INSERT ON TABLE \"LAKE\".\"DESK\".\"TRADE\" TO ROLE <loads desk::Trades>;  -- what"
                + " it lands"), String.join("\n", lines));
    }

    @Test
    void whereThereIsNothingToList() {
        String file = "type: DuckDB; specification: DuckDB { path: '/nowhere/desk.duckdb'; }; auth: Test;";
        assertEquals("DuckDB has no accounts: whoever may open its file may deploy, load and read, and there is no right to give.",
                rights("", "", file).says());
        assertEquals("legend-lite does not list the rights that accounts need on BigQuery yet.", rights("", "", "type: BigQuery;"
                + " specification: BigQuery { projectId: 'p'; defaultDataset: 'lake'; }; auth:"
                + " GCPApplicationDefaultCredentials;").says());
        assertEquals("legend-lite does not list the rights that accounts need on Databricks yet.", rights("", "", "type: Databricks;"
                + " specification: Databricks { hostname: 'h'; port: '443'; protocol: 'https'; httpPath: 'p'; }; auth: ApiToken {"
                + " apiToken: 'T'; };").says());
        assertEquals(List.of(), rights("", "", file).accounts());
        assertThrows(IllegalArgumentException.class, () -> NeededRights.of(model("", "", SERVER), "desk::Off"));
    }

    /** Nothing that lands gives or takes a right, as nothing of a deploy does (AccessPointPlannerTest). */
    @Test
    void noStatementOfALoadOrARefreshGivesOrTakesAccess() {
        DatasetFile file = new DatasetFile.Handed(new DataRef(DataRef.Namespace.HOST, "trades.csv", "0".repeat(64), 1, DataRef.Csv
                .DEFAULT));
        for (String on : List.of(SERVER, ACCOUNT)) {
            ModelContext model = model("", "", on);
            for (DeploymentCommand command : List.of(new DeploymentCommand.Load("desk::Trades", Map.of("TRADE", List.of(file)), Map.of(), Set.of(), null,
                    null), new DeploymentCommand.Refresh("desk::Views", Set.of(), null, DeploymentCommand.AtItsBarrier.REFUSED))) {
                String plan = PlanJson.write(DeploymentCommand.plan(model, "desk::On", command));
                assertFalse(Pattern.compile("(?i)\\b(GRANT|REVOKE|DEFAULT PRIVILEGES|OWNERSHIP|OWNER TO)\\b").matcher(plan).find(),
                        plan);
            }
        }
    }
}
