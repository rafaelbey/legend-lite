// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend;

import com.legend.testing.SourceFiles;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE JAVA TEST FIXTURES' WRITES, BOUNDED (B2c, 2026-11-11, docs/DATA_DELIVERY_DESIGN_2026_11_10.md §6's B2c, the
 * user's yes: bounded by their guard, not converted; census M15's fixture half). A test that sets up its database by
 * JDBC sends the statements itself -- a CREATE, an INSERT, a DROP written as a literal into an {@code execute},
 * {@code executeUpdate}, {@code addBatch}, {@code executeQuery} or {@code prepareStatement} call. Each file that does is
 * pinned with its count; a new file, or a count that changes, fails here until its pin moves with a dated note naming
 * why. The total has a ceiling that only falls. Reads stay free (the read register was deleted 2026-09-29 for making
 * every test file ask), and so does a statement held in a variable (a shared seeder's: counted where it is written, as
 * a literal). Measured 2026-11-11: 906 literal write sends in 116 files.
 */
@Tag("census")
class FixtureWriteCensusTest {

    /** The test sources a fixture lives in (the census target's declared files). */
    private static final List<String> ROOTS = List.of("core/src/test/java", "spec/src", "testing/src/main/java",
            "warehouse/src/test");

    /** A send whose text is a literal, and the literal's first word: a JDBC send's, or a test's own text typed for a
     *  session's statements ({@code testbackend.Unplanned.sql}: since the C checkpoint's MUST-FIX 1, 2026-11-12, a
     *  session takes a PlannedSql, and a test's literal written through it is a send all the same). */
    private static final Pattern SEND = Pattern.compile(
            "(?:\\.(execute|executeUpdate|executeLargeUpdate|addBatch|executeQuery|prepareStatement)\\s*\\(|Unplanned"
                    + "\\.sql\\()\\s*(\"\"\"|\")\\s*(\\w+)");

    /** The words that write. */
    private static final Set<String> WRITES = Set.of("CREATE", "INSERT", "DROP", "UPDATE", "DELETE", "ALTER", "COPY",
            "MERGE", "GRANT", "TRUNCATE");

    /** The total's ceiling: it only falls. 906 -> 910 (2026-11-11, the B2a audit's S3 and S4): the session table's
     *  drop-safety tests make the USER'S table of its name -- the one row no plan may hold, since the plan's own must
     *  never reach it -- on every in-process database that spells one (DataTableSessionTest, 2) and on Postgres
     *  (DataDeliveryMatrixPostgresTest, 2). 910 -> 912 (2026-11-11, B2d, the user's ruling 3, register S191): the
     *  generator's faithful-output case seeds a cell holding a line break (TestDataPlannerTest, 2), which the test-data
     *  reader cannot read until B2d.2 makes it quote-aware -- then those two become its CSV and the ceiling falls back.
     *  912 -> 911 (2026-11-11, B2d.2's audit, H2 and M4): those two are TestDataPlannerTest's CSV now (the reader
     *  quote-aware), and GeneratedTestDataProgramTest seeds one text cell holding the empty text (1), which no CSV can
     *  seed (the reader loads an empty cell as NULL), for the reload's empty-text-as-NULL case. 911 -> 907 (2026-11-11,
     *  the JSON pass merged: no session table remains, so its drop-safety tests went -- DataTableSessionTest deleted,
     *  DataDeliveryMatrixPostgresTest's user's table of the name with it, 4). 907 -> 908 (2026-11-12, the B checkpoint's
     *  G4, the orchestrator's go): the reload keeps a keyless table's ('', 1) and (NULL, 1) as two rows, as upstream
     *  inserts each text row -- TestDataPlannerTest seeds the empty text (1), which no CSV can seed (the reader loads an
     *  empty cell as NULL); the table and its NULL row are its CSV. 908 -> 909 (2026-11-12, the B2d.3 audit's M4): the
     *  seed's COLLATE "C" on Postgres is shown on a column collated otherwise (PostgresArmTest, 1: one ALTER, the
     *  column's own collation, which no model or CSV can declare -- the embedded server's initdb --no-locale makes the
     *  database's own binary); the table and its rows are its CSV. 909 -> 912 (2026-11-12, the C checkpoint's MUST-FIX
     *  1): a session's statements take a PlannedSql, a test's own text typed by {@code Unplanned.sql}, which this census
     *  counts as a send (CatalogTurnFailureTest's 6 kept); ProgramRunnerTest's savepoint stand-ins, three INSERTs a
     *  {@code Savepoint} record held as strings this census did not see, are counted now (3). 912 -> 917 (2026-11-12,
     *  the third re-audit's MUST-FIX 2): a DECLARED H2 database is the user's, made by its user -- its table and rows
     *  written by the test as the user would, which no plan may do (DatabaseSettingsH2Test, 2: the point is that lite
     *  leaves it as it found it); and H2's own keywords as columns on a bare session, which no model can declare and no
     *  plan's load may write bare (H2KeywordsTest, 3). 917 -> 918 (2026-11-12, the same item's Cypher store, located by the
     *  D worker): its property tables' row, written by the dialect's own spelling on a bare session (H2KeywordsTest, 1).
     *  918 -> 922 (2026-11-12, the final audit's item 2, a DataCube table Output as one plan): the box's own table, made
     *  and filled as a page's file or a person's table is (DuckDbOutputPlanTest, 2: the Output reads a table its host
     *  holds, never one a model declares), a table of every DuckDB type a source column can hold, which no model can
     *  declare (1), and today's CREATE of the rows' statement LIMIT 0, the form the plan replaces, measured beside it
     *  (1). 922 -> 923 (2026-11-12, E1 item 3, the orchestrator's ask; merged onto 922 on 2026-11-13): a read-only
     *  catalog source's zoned column is read through the product door from a user's own table holding a zoned value
     *  (CatalogModelTest, 1: one CREATE TABLE AS, as a catalog source finds a table; no plan's load makes a user's
     *  table). 922 -> 925 (2026-11-13, the ClickHouse identifier breakout, the user's ruling: every dialect's identifier
     *  escaped for its own lexer): DataSourceServersTest's own table on the pinned ClickHouse, its backslash-named
     *  columns in the server's own spelling -- made by the server's DDL, never by the dialect whose identifier writer it
     *  checks (3). 922 -> 947 (2026-11-13, main's #95 merged into the timeseries branch, measured by the census's run): the
     *  timeseries branch's twelve files, written before this census, each a fixture's own rows or a lane's own database
     *  set up as its user's -- the price, cash and adversarial tables the #TS tests read (TsIslandTest 4,
     *  TsScaleMeasureTest 5 at 10M rows, TimeseriesLibraryTest 2; the documents', the oracle's, the replay's and the
     *  spike's 1 each), the dialect tests' own tables (SelectLayersTest 2, SharedRelationsInPlaceTest 2) and the
     *  ClickHouse and Snowflake backends' schemas (2, 3); 25.
     *  923/947 -> 948 (2026-11-14, merged main 3a217086a (#81) into claude/total-wall-e, measured on the merged tree):
     *  E's side's one (CatalogModelTest) and main's twenty-five, joined. 925, 947 -> 950 (2026-11-14, merged main
     *  3a217086a (#81) into the separation stream, measured by the census's run on the merged tree): both sides' moves
     *  together. 948/950 -> 951 (2026-11-15, merged main cf865632c (#101) into claude/total-wall-e, measured by the
     *  census's run on the merged tree): E's 948 and C4's three (950 - 947), joined.
     *  951 -> 953 (2026-12-10, H2 writes time buckets and maxBy/minBy in its own form, PR #212; the user, 2026-12-10:
     *  "if they fix bugs or make things better we should just do them"): H2ArgExtremeAndTimeBucketTest's two, a bare H2
     *  session's own table of prices (CREATE, INSERT), the H2 dialect's SQL run on H2 itself. 953 held (2026-12-11,
     *  the Arrow data path's P0, docs/ARROW_DATA_PATH_PLAN_2026_12_06.md section 3, rebased onto main 0f0a4a12c9,
     *  measured by the census's run on the rebased tree): the Arrow scorecard's generated relation, 1,000,000 rows
     *  from DuckDB's range(), which no model's data can say (ArrowScorecardTest, 1); the system census's total 949
     *  with it (this file's 920 and SystemFixtureWriteCensusTest's 29), main's 948. 953 held (2026-12-13, the serving
     *  path's step 3): the stopped runs' generated table, 10,000,000 rows from DuckDB's range() (RunStopTest, 1); this
     *  file's 921. 953 held (2026-12-13, the serving path's step 4, PR #275): MariaDB's cursor test's generated table
     *  (DataSourceServersTest, 3 -> 4); this file's 922, the system census's 951. 953 held (2026-12-13, PR #278,
     *  the lean SQL's finishing plan, step 2): KnownConditionsTest's one INSERT, the island's EMP table on every
     *  in-process database. 953 -> 956 (2026-12-13, the serving path's step 4 and D29, PR #276, with main's #278
     *  merged in, measured by both censuses' runs on the merged tree): PostgreSQL's and H2's cursors shown through
     *  lite, each on a generated table of its database's own (DataSourceServersTest 4 -> 5, DatabaseSettingsH2Test
     *  2 -> 3), and legend-engine's door stopped at its deadline on a generated DuckDB table (EdgeRunStopTest, 1); none
     *  a model's data can say; this file's 927 (923 before #276's three, measured, where the notes above say 922, and
     *  #278's one), the system census's 956. 956 -> 958 (2026-12-13, the serving path's D27, ruled that day, PR #276):
     *  a database file kept open across requests shown on a file of its own, its table made and one row written through
     *  a session that writes, which no model's data can say (KeptDuckDbFilesTest, 2: a CREATE and an INSERT). 958 ->
     *  959 (2026-12-13, the serving path's step 6, PR #276: a budget per engine): a load past an engine's share of
     *  memory shown spilling to its folder, some 400 MB generated in the engine itself, which no model's data says
     *  (DuckDbEngineBudgetTest, 1: a CREATE ... AS SELECT from range); the system census's 959. 959 -> 962
     *  (2026-12-13, the serving path's step 6, PR #276: the pool for server databases): a pooled PostgreSQL connection
     *  shown given back as a fresh one's, on a database of its own (CREATE DATABASE), after a request left a temporary
     *  table with a row in it (CREATE TEMPORARY TABLE, INSERT), which no model's data can say: a load is the plan's,
     *  and what is shown is what the release takes away (ServerPoolPostgresTest, 3). 962 -> 963 (2026-12-13, the
     *  serving path's step 6, PR #276: the pool rebuilt on the user's "Yes", a connection set up once as it opens and
     *  no reset): the temporary table is gone (no reset takes it away), and three writes show what is left: a
     *  database of the test's own (CREATE DATABASE), a transaction left open on a connection given back (CREATE TABLE,
     *  INSERT), and the login role lite's own query on the backend's connection logs in as (CREATE ROLE, as
     *  PostgresArmTest's), which no model's data can say (ServerPoolPostgresTest, 3 -> 4). 963 -> 949 (2026-12-15,
     *  the serving path's phase 6 branch, phase 4 (PR #314) merged onto the stack: phase 4's fourteen went as its
     *  own notes say on its branch: eleven literal INSERTs, the #TS tests' seeds (10) and the IQ parity corpus's
     *  (1), each a typed fixture load on the test's session (testbackend.Fixture.load, the product's own row load);
     *  SqliteIsoCheckTest's one bound row, exec's own bind on the test's session (testbackend.Fixture.write); and
     *  FrameQuotedColumnTest's two statements, sent through its session's fixture (testbackend.Fixture.executeAll)).
     *  949 -> 950 (2026-12-18, phase 1 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, the lakehouse: an ingest's plans,
     *  the desk roadmap's C0, the user's go of 2026-11-14; on claude/deephaven-3-browser since 2026-11-14):
     *  DuckDbIngestPlansTest's one write is the host's part -- the batch it holds, made the relation the land plan
     *  attaches by name; the plans' own statements are the plan's. 950 -> 954 (2026-12-17, lite's ema, its design
     *  signed by the user 2026-12-18, docs/designs/2026-12-11-ema.md): EmaTest's four, two DuckDB sessions' own tables
     *  of prints the EMA's window folds (each a CREATE and an INSERT): the second's 3,000 rows generated in DuckDB from
     *  range(), a NaN, an infinity and 1e30 among them, which no model's data can say; the first's six rows written
     *  beside the query that reads them. 954 -> 972 (2026-12-22, requests sharing a DuckDB file, proposed on PR #412):
     *  one file read and written by many requests at once, and two of their writes meeting on one row, its tables made
     *  and its rows written through the very sessions the tests are about, which no model's data can say
     *  (SharedDuckDbFilesTest, 10; DuckDbClashedWritesTest, 8). 972 -> 973 (2026-12-23, the same proposal's read-only
     *  transactions): a request that reads shown refused a change to its file and still making a temporary table of its
     *  own, which no model's data can say (KeptDuckDbFilesTest, 1). 973 -> 976 (2026-12-23, history loads on
     *  Snowflake): each test's own schema on the account, made and dropped, and how the suite's session is sent its
     *  rows (an ALTER SESSION), none of them a row (HistoryLoadsSnowflakeTest, 3). 976 -> 977 (2026-12-23, those loads
     *  rebuilt with a lock for each ingest): the test that a load waits for its own ingest's alone holds that ingest's
     *  lock in a session of its own, by an UPDATE that changes nothing and is rolled back. 977 -> 975 (2026-12-23,
     *  the parity climb): NullSemanticsTest's table and rows are its model's, loaded by the product's own row load
     *  (testbackend.Fixture.seed), for the two tables its navigations read beside it. 975 -> 980 (2026-12-24, history
     *  loads on BigQuery): each test's own dataset on the account, made and dropped, the one the suite's session is in
     *  (a SET), and a dataset in another part of the world for the test of where a load runs, none of them a row
     *  (HistoryLoadsBigQueryTest, 5). 980 -> 987 (2026-12-24, access points deployed as views:
     *  docs/designs/2026-12-23-access-points-as-views.md; counted over main's 980 in the merge of 2026-12-25): what the
     *  readers of a deployed view need that no model's data says -- on DuckDB a schema of the reader's own with a table
     *  named as the view's (DeployedAccessPointsDuckDbTest, 2), on Postgres the readers' roles dropped
     *  (DeployedAccessPointsPostgresTest, 1), on Snowflake each test's schemas dropped and the suite's session sent its
     *  rows' format, a reader's time zone and first day of the week, and lite's own again
     *  (DeployedAccessPointsSnowflakeTest, 4). 987 -> 990 (2026-12-24, the same step, the rule its review asked for, that
     *  a view's text leans on nothing a session of lite's sets): the stranger who reads every function such a text may
     *  hold has every setting another way than lite's, which on Snowflake is the suite's one session set so, lite's own
     *  put back and its date forms taken off again (DeployedAccessPointsSnowflakeTest, 7). 990 -> 989 (2026-12-25, a
     *  Snowflake session of lite's names its date and time formats): the suite's session is given other settings and put
     *  back in one place, which sends lite's own setup as the dialect gives it and no copy of it
     *  (DeployedAccessPointsSnowflakeTest, 6). 989 -> 990 (2026-12-25, materialized views on Snowflake, step 4 (d) of
     *  docs/designs/2026-12-24-materialized-views-and-availability.md): the test that a load landed in the middle of a
     *  refresh is in the next one holds the refresh where it changes its first view's rows, in a session of its own, by
     *  an UPDATE that changes nothing and is rolled back (HistoryLoadsSnowflakeTest, 4 -> 5). 990 -> 992 (2026-12-25,
     *  history loads on Databricks, in lite's tests alone): each test's own schema on the account, made and dropped,
     *  none of them a row (HistoryLoadsDatabricksTest, 2). 992 -> 996 (2026-12-26, a page signed in to Snowflake by its
     *  person's Kerberos ticket, docs/designs/2026-12-24-server-auth-delegation.md, "Snowflake"): the test's own schema
     *  on the account, made and dropped, and in it the stage and the file the page's own load reads, which only that
     *  account can hold (SnowflakeExchangeLiveTest, 4). 996 -> 1008 (2026-12-26, whoever may write and make no table
     *  loads and refreshes, docs/designs/2026-12-25-load-and-refresh-from-anywhere.md): who that is and what they are
     *  granted, none of it a row and none of it a model's to say: on Postgres a role and its grants
     *  (HistoryLoadsPostgresTest, 3), on Snowflake what is made, a stage too, handed to a role of the database's own, which
     *  is dropped after (HistoryLoadsSnowflakeTest, 5 -> 14). 1008 -> 1009 (2026-12-27, a deployed view of a class as it was
     *  known on a day): when each batch ended is moved to a day the test names, which a load takes from the clock and no
     *  model's data says (DeployedAccessPoints, 1). 1009 -> 1010 (2026-12-28, access points deployed on a catalog's
     *  tables, docs/designs/2026-12-27-iceberg-tables.md, point 9): the reader of a deployed view opens the DuckDB file
     *  with a DuckDB of their own and signs in to the catalog there, which no model of theirs says
     *  (DeployedAccessPointsDuckDbIcebergTest, 1). 1010 -> 1011 (2026-12-29, a deployed data product only grows,
     *  docs/designs/2026-12-28-who-makes-and-who-loads.md): a deploy on Postgres is refused where everybody may call the
     *  functions that its account makes, which an administrator turns off once for the account and no model says
     *  (testbackend.TestBackends, 1, for the deploy tests and the shared deployment cases). 1011 -> 1016 (2026-12-30, the
     *  rights that lite prints, docs/designs/2026-12-28-who-makes-and-who-loads.md, point 6): they are proved by accounts
     *  that have nothing else, which an administrator makes on a database that gives everybody nothing, and by what each
     *  may still not do; no row of it, and no model says it (AccountRightsPostgresTest, 5). */
    private static final int CEILING = 1016;

    /** Each file's literal write sends (2026-11-11, B2c: the baseline as measured). */
    private static final Map<String, Integer> PINNED = Map.ofEntries(
            Map.entry("core/src/test/java/com/legend/KeyedPivotKeyRoundTripTest.java", 2),
            Map.entry("core/src/test/java/com/legend/StoreTypesDuckDbTest.java", 2),
            Map.entry("core/src/test/java/com/legend/TabularFunctionTest.java", 3),
            Map.entry("core/src/test/java/com/legend/compiler/spec/UserCallInlinerTest.java", 2),
            // 2026-12-30, the accounts of a deployment, each made with nothing (the CEILING's note)
            Map.entry("core/src/test/java/com/legend/exec/AccountRightsPostgresTest.java", 5),
            Map.entry("core/src/test/java/com/legend/exec/CatalogTurnFailureTest.java", 6),
            Map.entry("core/src/test/java/com/legend/exec/ContainsOverloadTest.java", 2),
            Map.entry("core/src/test/java/com/legend/exec/DataLoadsTest.java", 6),
            // 2026-11-13, the ClickHouse identifier breakout (the user's ruling: every dialect's identifier escaped for
            // its own lexer): the test's own table, its backslash-named columns in ClickHouse's own spelling -- made
            // by the server's DDL, never by the dialect whose identifier writer the test checks
            // 3 -> 4 (2026-12-13, the serving path's step 4, PR #275, its audit's should-fix 2): MariaDB's cursor shown
            // through lite, a generated table of 10,000 rows (one CREATE ... SELECT from MariaDB's seq_1_to_10000),
            // which no model's data says
            // 4 -> 5 (2026-12-13, the serving path's step 4, D10): PostgreSQL's cursor shown through lite, a session's
            // own temporary table of 10,000 generated rows (one CREATE ... AS SELECT from generate_series), which no
            // model's data says
            Map.entry("core/src/test/java/com/legend/exec/DataSourceServersTest.java", 5),
            // 2026-11-12, the third re-audit's MUST-FIX 2: a declared database's own table, made by its user (the
            // ceiling's note)
            // 2 -> 3 (2026-12-13, the serving path's step 4): H2's cursor shown through lite, 10,000 generated rows on
            // the platform's private in-memory H2 (one CREATE ... AS SELECT from SYSTEM_RANGE), which no model's data
            // says
            Map.entry("core/src/test/java/com/legend/exec/DatabaseSettingsH2Test.java", 3),
            // 2026-12-13, the serving path's step 6 (PR #276, a budget per engine): a load past an engine's share of
            // memory shown spilling to its folder needs some 400 MB generated in the engine itself (one CREATE ... AS
            // SELECT from range), which no model's data says
            // 2026-12-24, access points deployed as views: a reader's own schema, roles and session (the ceiling's note)
            // 2026-12-27: when each batch of a load ended (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/exec/DeployedAccessPoints.java", 1),
            // 2026-12-28: the reader's own sign-in to the catalog (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/exec/DeployedAccessPointsDuckDbIcebergTest.java", 1),
            Map.entry("core/src/test/java/com/legend/exec/DeployedAccessPointsDuckDbTest.java", 2),
            Map.entry("core/src/test/java/com/legend/exec/DeployedAccessPointsPostgresTest.java", 1),
            // 2026-12-24, the same step: 7 with the stranger's session, which sets what a session of lite's sets another
            // way, puts lite's own back and takes its date forms off again (the ceiling's note)
            // 7 -> 6 (2026-12-25, a Snowflake session of lite's names its date and time formats): other settings are
            // given and taken off in one place, and lite's own setup is the dialect's, sent and not copied
            Map.entry("core/src/test/java/com/legend/exec/DeployedAccessPointsSnowflakeTest.java", 6),
            Map.entry("core/src/test/java/com/legend/exec/DuckDbEngineBudgetTest.java", 1),
            // 2026-12-23, history loads on Snowflake: each test's own schema there, made and dropped, and its session's
            // formats (the ceiling's note)
            // 3 -> 4 (2026-12-23): an ingest's lock held by another session (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/exec/HistoryLoadsBigQueryTest.java", 5),
            Map.entry("core/src/test/java/com/legend/exec/HistoryLoadsDatabricksTest.java", 2),
            // 2026-12-26, whoever may write and make no table: the CEILING's note
            Map.entry("core/src/test/java/com/legend/exec/HistoryLoadsPostgresTest.java", 3),
            // 4 -> 5 (2026-12-25, a refresh held in its middle: the CEILING's note)
            // 5 -> 14 (2026-12-26, whoever may write and make no table: the CEILING's note)
            Map.entry("core/src/test/java/com/legend/exec/HistoryLoadsSnowflakeTest.java", 14),
            // 2026-11-12, the C checkpoint's MUST-FIX 1: the savepoint's three stand-in texts, typed by Unplanned.sql
            Map.entry("core/src/test/java/com/legend/exec/ProgramRunnerTest.java", 3),
            Map.entry("core/src/test/java/com/legend/exec/ExecutorTest.java", 4),
            // 2026-11-12, the final audit's item 2: the box's own table, every DuckDB type's, and today's CREATE beside
            // the Output's plan (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/planner/DuckDbOutputPlanTest.java", 4),
            // 2026-12-13, the serving path's D27 (ruled that day, PR #276): a kept database file shown needs a file of
            // its own with a table in it (one CREATE) and a write through a session that writes (one INSERT), which no
            // model's data can say; 2 -> 3 (2026-12-23): a temporary table a request that reads makes (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/exec/KeptDuckDbFilesTest.java", 3),
            // 2026-12-22, requests sharing a DuckDB file (proposed on PR #412; the ceiling's note)
            Map.entry("core/src/test/java/com/legend/exec/SharedDuckDbFilesTest.java", 10),
            Map.entry("core/src/test/java/com/legend/exec/DuckDbClashedWritesTest.java", 8),
            // 2026-12-13, the serving path's step 6 (PR #276): a pooled connection shown released after a request left
            // a temporary table with a row, on a database of the test's own (the ceiling's note)
            // 3 -> 4 (2026-12-13, the pool rebuilt: the CEILING's note)
            Map.entry("core/src/test/java/com/legend/exec/ServerPoolPostgresTest.java", 4),
            Map.entry("core/src/test/java/com/legend/exec/MissingValueInComputedColumnTest.java", 3),
            Map.entry("core/src/test/java/com/legend/exec/Phase1AuditTest.java", 1),
            Map.entry("core/src/test/java/com/legend/exec/PlanRunnerTest.java", 1),
            Map.entry("core/src/test/java/com/legend/exec/RowLoadH2Test.java", 1),
            Map.entry("core/src/test/java/com/legend/integration/AbstractDatabaseTest.java", 4),
            Map.entry("core/src/test/java/com/legend/integration/CypherIslandIntegrationTest.java", 9),
            Map.entry("core/src/test/java/com/legend/integration/DuckDBIntegrationTest.java", 247),
            Map.entry("core/src/test/java/com/legend/integration/EnumIntegrationTest.java", 16),
            Map.entry("core/src/test/java/com/legend/integration/GetCheckerTest.java", 4),
            Map.entry("core/src/test/java/com/legend/integration/GraphFetchCheckedIntegrationTest.java", 12),
            Map.entry("core/src/test/java/com/legend/integration/InheritanceIntegrationTest.java", 5),
            Map.entry("core/src/test/java/com/legend/integration/IsDistinctByTreeIntegrationTest.java", 4),
            Map.entry("core/src/test/java/com/legend/integration/JsonMappingIntegrationTest.java", 30),
            Map.entry("core/src/test/java/com/legend/integration/M2M2RTabularTest.java", 5),
            Map.entry("core/src/test/java/com/legend/integration/M2MChainIntegrationTest.java", 17),
            Map.entry("core/src/test/java/com/legend/integration/M2MIntegrationTest.java", 10),
            Map.entry("core/src/test/java/com/legend/integration/PivotJoinColumnTest.java", 2),
            Map.entry("core/src/test/java/com/legend/integration/PostgresRegressCorpusTest.java", 2),
            Map.entry("core/src/test/java/com/legend/integration/RelationApiIntegrationTest.java", 14),
            Map.entry("core/src/test/java/com/legend/integration/RelationMappingWindowSeamTest.java", 2),
            Map.entry("core/src/test/java/com/legend/integration/RenderCsvIntegrationTest.java", 2),
            Map.entry("core/src/test/java/com/legend/integration/SQLiteIntegrationTest.java", 4),
            Map.entry("core/src/test/java/com/legend/integration/SqlIslandIntegrationTest.java", 1),
            Map.entry("core/src/test/java/com/legend/integration/StreamingIntegrationTest.java", 2),
            Map.entry("core/src/test/java/com/legend/integration/UnionJoinMappedPropertyTest.java", 4),
            Map.entry("core/src/test/java/com/legend/integration/UnionTargetLeanJoinTest.java", 10),
            Map.entry("core/src/test/java/com/legend/integration/UserFunctionIntegrationTest.java", 7),
            Map.entry("core/src/test/java/com/legend/integration/VariantIntegrationTest.java", 4),
            Map.entry("core/src/test/java/com/legend/integration/WindowFunctionTest.java", 9),
            Map.entry("core/src/test/java/com/legend/integration/WriteCheckerTest.java", 2),
            Map.entry("core/src/test/java/com/legend/integration/WritePlansH2Test.java", 2),
            Map.entry("core/src/test/java/com/legend/lowering/AnyLiteralByteDecidabilityTest.java", 1),
            Map.entry("core/src/test/java/com/legend/lowering/CorrelatedComputedColumnTest.java", 1),
            Map.entry("core/src/test/java/com/legend/lowering/GroupByAverageMappingTest.java", 2),
            Map.entry("core/src/test/java/com/legend/lowering/JoinTortureTest.java", 8),
            // 2026-12-13, PR #278's audit (KnownConditions' bounds, the lean SQL's finishing plan, step 2): the island's
            // EMP table on every in-process database (one INSERT, as ScaleCostsDuckDbTest's), where an answer turned
            // into an error on one database only; it reuses the island's JDBC table, as ScaleCostsDuckDbTest does
            // (the note corrected after #278's third audit, 2026-12-13)
            Map.entry("core/src/test/java/com/legend/lowering/KnownConditionsTest.java", 1),
            Map.entry("core/src/test/java/com/legend/lowering/LowerRelationDuckDbTest.java", 20),
            Map.entry("core/src/test/java/com/legend/lowering/OptionalCollectionNullDropTest.java", 2),
            Map.entry("core/src/test/java/com/legend/lowering/QuotedColumnNameTest.java", 2),
            Map.entry("core/src/test/java/com/legend/lowering/ScaleCostsDuckDbTest.java", 1),
            Map.entry("core/src/test/java/com/legend/lowering/SqlCanonConformanceH2Test.java", 2),
            Map.entry("core/src/test/java/com/legend/normalizer/AssocSimpleNameProbeTest.java", 5),
            Map.entry("core/src/test/java/com/legend/normalizer/AssociationSetIdTest.java", 6),
            Map.entry("core/src/test/java/com/legend/normalizer/AssociationViewJoinTest.java", 8),
            Map.entry("core/src/test/java/com/legend/resolver/ChainTypeDispatchTest.java", 6),
            Map.entry("core/src/test/java/com/legend/resolver/NavPrefixCollisionTemporalTest.java", 4),
            Map.entry("core/src/test/java/com/legend/resolver/NavigationDepthTest.java", 10),
            Map.entry("core/src/test/java/com/legend/resolver/NestedExistsCorrelationStampTest.java", 6),
            Map.entry("core/src/test/java/com/legend/resolver/PivotOverClassQueryTest.java", 2),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveDeepEmptinessProbeTest.java", 6),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveDerivedLeafProbeTest.java", 4),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveFilterDemandTest.java", 10),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveGraphUnionProbeTest.java", 42),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveM2mTest.java", 6),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveNavigationTest.java", 6),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveNestedNavTest.java", 8),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveOtherwiseTest.java", 4),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveOuterDatedNavTest.java", 6),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveSerializeTest.java", 4),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveSimpleClassTest.java", 10),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveUnionChainTest.java", 7),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveUnionJtcProbeTest.java", 8),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveUnionMultiHopProbeTest.java", 8),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveUnionOuterDateProbeTest.java", 6),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveUnionSelfJoinProbeTest.java", 4),
            Map.entry("core/src/test/java/com/legend/resolver/ResolveUnionTest.java", 24),
            Map.entry("core/src/test/java/com/legend/resolver/RoutedChainKeyTest.java", 8),
            Map.entry("core/src/test/java/com/legend/resolver/RoutedEquiJoinTest.java", 4),
            Map.entry("core/src/test/java/com/legend/resolver/RoutedNavigateTest.java", 6),
            Map.entry("core/src/test/java/com/legend/resolver/RuntimeIfClassQueryTest.java", 2),
            Map.entry("core/src/test/java/com/legend/resolver/RuntimeTypeDispatchTest.java", 4),
            Map.entry("core/src/test/java/com/legend/resolver/StackDesignWitnessTest.java", 24),
            Map.entry("core/src/test/java/com/legend/resolver/StackRatchetWitnessTest.java", 18),
            Map.entry("core/src/test/java/com/legend/resolver/StackShapeWitnessTest.java", 14),
            Map.entry("core/src/test/java/com/legend/resolver/ValueMapPlacementTest.java", 2),
            // 2026-12-07, the Arrow data path's P0 (docs/ARROW_DATA_PATH_PLAN_2026_12_06.md section 3): the scorecard's
            // generated relation, 1,000,000 rows from DuckDB's range(), which no model's data can say (one CREATE)
            Map.entry("core/src/test/java/com/legend/server/ArrowScorecardTest.java", 1),
            Map.entry("core/src/test/java/com/legend/server/CypherParityPostgresTest.java", 3),
            Map.entry("core/src/test/java/com/legend/server/IqParityPostgresTest.java", 2),
            // 2026-11-12, the B2d.3 audit's M4: a column's own collation on Postgres (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/server/PostgresArmTest.java", 2),
            // 2026-12-13, the serving path's step 3 (docs/records/serving-path-2026-12-11/PLAN.md): the runs a server
            // stops need a query that runs for minutes and an answer larger than a connection holds, 10,000,000 rows
            // from DuckDB's range(), which no model's data can say (one CREATE)
            Map.entry("core/src/test/java/com/legend/server/RunStopTest.java", 1),
            // 2026-12-13, the serving path's D29: legend-engine's door stopped at its deadline needs a query that runs
            // for hours, 1,000,000 rows from DuckDB's range(), which no model's data can say (one CREATE)
            Map.entry("core/src/test/java/com/legend/server/EdgeRunStopTest.java", 1),
            // 2026-12-26, a page signed in to Snowflake by a Kerberos ticket: its schema there, and the file its load reads
            // (the CEILING's note)
            Map.entry("core/src/test/java/com/legend/server/SnowflakeExchangeLiveTest.java", 4),
            Map.entry("core/src/test/java/com/legend/server/SqlIslandPostgresTest.java", 4),
            Map.entry("core/src/test/java/com/legend/server/SqlParityPostgresTest.java", 2),
            Map.entry("core/src/test/java/com/legend/setup/RowLoadCellsTest.java", 2),
            Map.entry("core/src/test/java/com/legend/sql/DuckDbValidityTest.java", 6),
            Map.entry("core/src/test/java/com/legend/sql/dialect/CarrierDifferentialTest.java", 14),
            Map.entry("core/src/test/java/com/legend/sql/dialect/CatalogGridTest.java", 3),
            // 2 -> 3 (2026-11-12, E1 item 3, the orchestrator's ask: a read-only catalog source's zoned column read
            // through the product door needs a user's own table holding a zoned value, as a catalog source finds it:
            // one CREATE TABLE AS; aReadOnlySourcesZonedColumnAnswersItsUtcInstant; the ceiling's note)
            Map.entry("core/src/test/java/com/legend/sql/dialect/CatalogModelTest.java", 3),
            // 2026-12-10, PR #212: H2's maxBy/minBy and time buckets run on a bare H2 session (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/sql/dialect/H2ArgExtremeAndTimeBucketTest.java", 2),
            Map.entry("core/src/test/java/com/legend/sql/dialect/H2FirstInGroupTest.java", 2),
            // 2026-12-18, the lakehouse's ingest plans: the batch the host holds, attached by name (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/planner/DuckDbIngestPlansTest.java", 1),
            // 2026-12-17, lite's ema (register: ema-moving-average) on a DuckDB session's own table (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/sql/dialect/EmaTest.java", 4),
            // 2026-11-12, the third re-audit's MUST-FIX 2(c): H2's keywords as columns on a bare session (the ceiling's
            // note)
            Map.entry("core/src/test/java/com/legend/sql/dialect/H2KeywordsTest.java", 4),
            Map.entry("core/src/test/java/com/legend/sql/dialect/H2SplitPartTest.java", 2),
            Map.entry("core/src/test/java/com/legend/sql/dialect/HostOperationsTest.java", 3),
            Map.entry("core/src/test/java/com/legend/sql/dialect/SqlWriterTest.java", 2),
            Map.entry("core/src/test/java/com/legend/sql/dialect/TempTableAsTest.java", 2),
            Map.entry("core/src/test/java/com/legend/testbackend/PostgresBackend.java", 2),
            // 2026-12-29: who may call the functions that a deploy makes (the ceiling's note)
            Map.entry("core/src/test/java/com/legend/testbackend/TestBackends.java", 1),
            Map.entry("core/src/test/java/com/legend/testcases/CypherParity.java", 4),
            // (testcases/IqParity.java, 1: 0 since 2026-12-15, PR #314, the tests' contract -- the IQ corpus's seed is a
            // typed fixture load, as the #TS tests' are)
            // 2026-12-15, PR #314, the tests' contract: upstream's bound fill (one INSERT, each value bound as upstream's
            // SchemaManager binds it) moved here from testcases/SqlParity.java with its row, 4 + 1; SqlParity holds no
            // JDBC now, and the total is unchanged
            Map.entry("core/src/test/java/com/legend/testcases/PostgresSeed.java", 5),
            // 2026-11-12, the B checkpoint's G4: the reload keeps a keyless table's ('', 1) and (NULL, 1) as two rows;
            // its empty text, which no CSV can seed, written as it is (the table and its NULL row are its CSV)
            Map.entry("core/src/test/java/com/legend/testdatagen/TestDataPlannerTest.java", 1),
            // (spec/src/test/java/com/legend/harness/ReplayReferee.java, 7: 0 since 2026-12-06, the referee build of the
            // one-edition program's piece 3(b) -- the test-data generator's chained replay, goldenWithTemps, deleted on
            // the user's ruling: no caller)
            Map.entry("testing/src/main/java/com/legend/testing/EmbeddedPostgres.java", 1),
            // 12 -> 15, 2026-12-10, the heavy-failures program's A2 (the warehouse's JDBC driver binds a prepared
            // statement's parameters): the driver's write path is what its new tests check -- a table, a bound INSERT
            // into it (counted without running, then run twice rebound), and a GRANT's describe counting no parameters
            Map.entry("warehouse/src/test/java/com/legend/warehouse/WarehouseJdbcTest.java", 15),
            // 2026-11-13, main's #95 merged into the timeseries branch: the branch's own fixtures (the ceiling's note).
            // 2026-12-15, the serving path's phase 4 (the tests' contract, PR #314): the #TS tests' seven entries went
            // (TimeseriesLibraryTest 2, TsAdversarialTest 1, TsDocumentsTest 1, TsEwmaFormsTest 1, TsGsquantParityTest 1,
            // TsIslandTest 3, TsReplayTest 1): each seed is a typed fixture load on its session, the product's own row
            // load (testbackend.Fixture.load), no literal INSERT of the test's own
            Map.entry("core/src/test/java/com/legend/integration/TsScaleMeasureTest.java", 5),
            Map.entry("core/src/test/java/com/legend/sql/dialect/SelectLayersTest.java", 2),
            // (sql/dialect/SqliteIsoCheckTest.java, 1 since the setup-SQL build's part 10, 2026-12-06: 0 since
            // 2026-12-15, PR #314, the tests' contract -- its one row is bound by exec itself now, a typed fixture
            // write on the test's session, testbackend.Fixture.write)
            Map.entry("core/src/test/java/com/legend/sql/dialect/SharedRelationsInPlaceTest.java", 2),
            Map.entry("core/src/test/java/com/legend/testbackend/ClickHouseBackend.java", 2),
            Map.entry("core/src/test/java/com/legend/testbackend/SnowflakeBackend.java", 3));

    static int writes(String source) {
        int n = 0;
        Matcher m = SEND.matcher(source);
        while (m.find()) {
            if (WRITES.contains(m.group(3).toUpperCase(java.util.Locale.ROOT))) {
                n++;
            }
        }
        return n;
    }

    /** Each file's pinned literal write sends, as this run reads them: the core's (compatibility's guard target adds the
     *  test runner's and compatibility's test files: SystemFixtureWriteCensusTest, step 9's S6, count 8, 2026-11-30). */
    Map<String, Integer> pinned() {
        return PINNED;
    }

    @Test
    void theFixturesWritesAreBounded() throws IOException {
        Map<String, Integer> found = new TreeMap<>();
        for (String root : ROOTS) {
            List<Path> files = SourceFiles.underWithMoved(root);
            assertTrue(files.stream().anyMatch(f -> f.toString().endsWith(".java")), "the census read no Java under "
                    + root + ": declare it in the census target's files");
            for (Path f : files) {
                if (!f.toString().endsWith(".java") || f.getFileName().toString().equals("FixtureWriteCensusTest.java")) {
                    continue;
                }
                int n = writes(Files.readString(f, StandardCharsets.UTF_8));
                if (n > 0) {
                    found.put(SourceFiles.path(f), n);
                }
            }
        }
        assertEquals(new TreeMap<>(pinned()), found, "a test file's JDBC writes moved: a new file, or a count that"
                + " changed, moves its pin with a dated note naming why (fewer is the direction: the fixtures' data is"
                + " the plan's loads where a test can say it as a model)");
        int total = found.values().stream().mapToInt(Integer::intValue).sum();
        assertTrue(total <= CEILING, total + " literal write sends, above the ceiling " + CEILING);
    }

    @Test
    void theCountReadsALiteralWriteAndNoReadOrVariable() {
        assertEquals(3, writes("st.execute(\"CREATE TABLE T (ID INT)\"); st.executeUpdate(\n  \"insert into T values"
                + " (1)\"); c.prepareStatement(\"DROP TABLE T\");"));
        assertEquals(0, writes("st.executeQuery(\"SELECT 1\"); st.execute(sql); st.execute(\"SET x = 1\");"));
    }
}
