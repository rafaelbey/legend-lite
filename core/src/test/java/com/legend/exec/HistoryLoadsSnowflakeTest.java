// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.RunControl;
import com.legend.error.DataError;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.DataStores;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlanJson;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.result.Output;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link HistoryLoads} on the Snowflake account whose properties file the run names ({@code SnowflakeBackend}): one
 *  database for every test, each in schemas of its own. A load signs in by itself; the test asks what it left on the
 *  suite's one session. */
class HistoryLoadsSnowflakeTest extends HistoryLoads {

    private final List<String> made = new ArrayList<>();

    @Override
    DatabaseType type() {
        return DatabaseType.Snowflake;
    }

    @Override
    Db database() {
        String own = OWN + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        made.add(own);
        account().execute("CREATE SCHEMA " + own);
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
                address.group(2), address.group(3), address.group(4), p.getProperty("snowflake.property.user")), own);
    }

    @Override
    Map<String, String> environment() throws IOException {
        Properties p = TestBackends.cloudAccounts();
        return Map.of("KEY", Files.readString(Path.of(p.getProperty("snowflake.property.private_key_file"))), "PHRASE",
                p.getProperty("snowflake.property.private_key_file_pwd"));
    }

    @Override
    List<String> lasting(Project p) {
        return tablesAndSchemas(p);
    }

    @Test
    void whoeverMayMakeNoTableLandsInThoseThatStand() throws Exception {
        aWriterLandsInTheTablesThatStand(this::toAWriter);
    }

    @Test
    void whoeverMayMakeNoTableWaitsAtABarrier() throws Exception {
        new Views().aWriterWaitsAtABarrier(this::toAWriter);
    }

    /** What Snowflake calls each kind of table a load has here, the kind it keeps rows in the last. */
    List<String> kinds() {
        return List.of("TABLE");
    }

    /** The account's one role: what is made is a role's of the database's own from then on, until that one is dropped
     *  ({@link #drop}). */
    private Db toAWriter(Project p) {
        String own = String.valueOf(p.database.own());
        String owner = own + "_OWNER";
        String role = account().texts("SELECT CURRENT_ROLE()").getFirst().getFirst();
        account().execute("CREATE DATABASE ROLE " + owner);
        account().execute("GRANT DATABASE ROLE " + owner + " TO ROLE " + role);
        for (String schema : schemas(own)) {
            for (String kind : kinds()) {
                account().execute("GRANT OWNERSHIP ON ALL " + kind + "S IN SCHEMA " + schema + " TO DATABASE ROLE " + owner);
            }
            account().execute("GRANT OWNERSHIP ON ALL STAGES IN SCHEMA " + schema + " TO DATABASE ROLE " + owner);
            account().execute("GRANT OWNERSHIP ON SCHEMA " + schema + " TO DATABASE ROLE " + owner);
            account().execute("GRANT USAGE ON SCHEMA " + schema + " TO ROLE " + role);
            account().execute("GRANT READ ON ALL STAGES IN SCHEMA " + schema + " TO ROLE " + role);
            for (String kind : kinds()) {
                account().execute("GRANT " + MAY.get(schema.equals(own) ? "" : schema.substring(own.length() + 1)
                        .toLowerCase(Locale.ROOT)) + " ON ALL " + kind + "S IN SCHEMA " + schema + " TO ROLE " + role);
            }
        }
        account().execute("REVOKE DATABASE ROLE " + owner + " FROM ROLE " + role);
        return p.database;
    }

    /** The suite's session. */
    private static Fixture account() {
        return direct(Fixture.on(TestBackends.of(DatabaseType.Snowflake).openSession()));
    }

    /** {@code asked}, for a read of these tests' own: its rows come as JSON, which the driver reads in any Java, and a
     *  time to its last digit, where a session of lite's writes a time's text to its thousandths. */
    private static Fixture direct(Fixture asked) {
        asked.execute("ALTER SESSION SET JDBC_QUERY_RESULT_FORMAT = 'JSON', TIMESTAMP_NTZ_OUTPUT_FORMAT ="
                + " 'YYYY-MM-DD HH24:MI:SS.FF9'");
        return asked;
    }

    @Override
    List<List<String>> texts(Sessions.Session session, String sql) {
        return direct(Fixture.on(session, type())).texts(sql);
    }

    @AfterEach
    void drop() {
        for (String own : made) {
            account().execute("DROP DATABASE ROLE IF EXISTS " + own + "_OWNER");
            for (String schema : schemas(own)) {
                account().execute("DROP SCHEMA " + schema);
            }
        }
    }

    /** The schemas of the test whose own is {@code own}. */
    private static List<String> schemas(String own) {
        return account().texts("SHOW TERSE SCHEMAS LIKE '" + own + "%' ->> SELECT \"name\" FROM $1").stream().map(List::getFirst)
                .toList();
    }

    @Override
    Sessions.Session session(Project p, boolean toChange) {
        Sessions.Session held = TestBackends.of(DatabaseType.Snowflake).openSession();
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

    @Override
    String member(String column, String... names) {
        return column + Arrays.stream(names).map(name -> ":\"" + name + "\"").collect(Collectors.joining()) + "::VARCHAR";
    }

    /** {@inheritDoc} A time ends in no zeros. */
    @Override
    String cell(String text) {
        return said(text).replaceAll("(:\\d\\d(?:\\.\\d*[1-9])?)\\.?0+$", "$1");
    }

    /** {@inheritDoc} A table once made stays, so a batch refused after leaves those it made, with no rows, and says of its
     *  ingest that no batch of it has landed. */
    @Override
    List<String> held(String table, List<String> rows) {
        List<String> landed = rows.stream().filter(r -> !table.contains("\"BATCH_LOCK_") || !r.equals("0")).toList();
        return landed.isEmpty() ? List.of() : super.held(table, landed);
    }

    /** {@inheritDoc} What the server cannot read as its column's type it refuses itself, by the file, its line and the
     *  column. */
    @Override
    boolean says(String said, String words) {
        Matcher column = Pattern.compile("its column (\\w+) ").matcher(words);
        return super.says(said, words) || Pattern.compile("File 'T-\\d+\\.csv', line 2, character \\d+\\s+Row 1, column"
                + " \"T\"\\[\"" + (column.find() ? column.group(1) : "\\w+") + "\":\\d+\\]").matcher(said).find();
    }

    /** {@inheritDoc} Each has a table of its own. */
    @Override
    List<String> last(Project p, String... ingests) {
        return p.rows(Arrays.stream(ingests).map(i -> "SELECT '" + i + "', batch_id FROM batch_lock_" + i.replace("::", "__"))
                .collect(Collectors.joining(" UNION ALL ")) + " ORDER BY 1");
    }

    /** {@inheritDoc} Its session changes the table's rows in a transaction it leaves open: a change of them waits for
     *  it. */
    @Override
    AutoCloseable holding(Project p, String table) {
        Fixture held = account();
        held.execute("BEGIN");
        held.execute("UPDATE " + p.database.own() + "." + table + " SET lake_out_id = lake_out_id");
        return () -> held.execute("ROLLBACK");
    }

    /** The session {@link #waiting} asks on, made when it first asks. */
    private Fixture asking;

    @Override
    boolean waiting(Project p) {
        if (asking == null) {
            asking = account();
        }
        return asking.texts("SHOW LOCKS").stream().anyMatch(lock -> lock.getFirst().contains("." + p.database.own() + ".")
                && lock.contains("WAITING"));
    }

    @Override
    boolean keepsAWholeNumberOfAnySize() {
        return true;
    }

    @Override
    boolean holdsRowsToAKey() {
        return false;
    }

    /** {@inheritDoc} Not here: the description a load reads says a table's columns, and its key is not read from it. */
    @Override
    boolean holdsATableToItsKey() {
        return false;
    }

    /** {@inheritDoc} Fewer: each takes seconds here. */
    @Override
    int sent(int random) {
        return Math.min(random / 5 + 2, 11);
    }

    @Override
    void landed(int loads) {
        assertEquals(6, loads, "each waited for the one before it");
    }

    @Override
    boolean readsPastAByteOrderMark() {
        return true;
    }

    /** {@inheritDoc} Snowflake changes no column's places: its values go into another, which takes its name. */
    @Override
    List<String> widens(String table, String column, String type) {
        String change = "ALTER " + kinds().getLast() + " " + table;
        return List.of(change + " ADD COLUMN wider " + type, "UPDATE " + table + " SET wider = " + column,
                change + " DROP COLUMN " + column, change + " RENAME COLUMN wider TO " + column);
    }

    @Override
    boolean keepsADocumentsText() {
        return false;
    }

    @Override
    boolean takesALooseDocument() {
        return true;
    }

    /** Each file of the readers' own lands as it is written, or is refused by its name. */
    @Test
    void itsReaderLandsTheReadersOwnAsWrittenOrRefusesThem() throws Exception {
        Set<String> refused = Set.of("ID,N\n\na,1\n", "ID,N\na,1,\n", "ID,N\na,1.0\n");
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

    /** Its reader of JSON takes each file of the JSON readers' own: it reads a file's documents one after another,
     *  wherever its lines end. A line with a name twice, its own or one inside a member, it refuses itself, in its own
     *  words. A number written with an exponent is a double to it: a whole one is refused above what a double holds
     *  exactly, and a decimal is refused. */
    @Test
    void itsReaderTakesTheJsonReadersOwn() throws Exception {
        for (var file : JSON_READERS_OWN.entrySet()) {
            assertEquals(file.getValue(), jsonReadersOwn(file.getKey()), file.getKey());
        }
        for (String file : Stream.concat(JSON_NAMES_TWICE.stream(), Stream.of(JSON_NAME_TWICE_WITHIN)).toList()) {
            String said = String.valueOf(assertThrows(DataError.class, () -> jsonReadersOwn(file), file).getMessage());
            assertTrue(said.contains("duplicate object attribute") && said.contains("/T-"), said);
        }
        for (String file : List.of(JSON_EXPONENT, JSON_FRACTION)) {
            String said = String.valueOf(assertThrows(DataError.class, () -> jsonReadersOwn(file), file).getMessage());
            assertTrue(withoutItsRow(said).contains(": a value in its column N is not a whole number the column holds"), said);
        }
        // a number nearer nothing than any a double holds is nothing to its reader
        for (String file : JSON_TINY) {
            assertEquals(List.of("a,0"), jsonReadersOwn(file), file);
        }
        // written with an exponent, a fraction no double keeps is not seen
        assertEquals(List.of("a,1"), jsonReadersOwn(JSON_FRACTION_WITH_EXPONENT));
        // a decimal it has kept as a double has not its digits: none lands, a whole one neither
        for (String file : JSON_DECIMALS_NO_DOUBLE_KEEPS.keySet()) {
            String said = String.valueOf(assertThrows(DataError.class, () -> jsonDecimals(file), file).getMessage());
            assertTrue(withoutItsRow(said).matches("(?s).*: a value in its column [PM] is not written as a number the column holds.*"), said);
        }
        assertEquals(1, jsonReadersOwn(JSON_NOTHING_IN_A_TEXT).size());
    }

    /** Its reader of Parquet files takes a column by its name exactly: a column more whose name differs from a dataset's
     *  column's only in its case is not read, wherever it stands. */
    @Test
    void aParquetColumnNamedInAnotherCaseIsNotRead() throws Exception {
        assertEquals(List.of("3,2,a,c"), aColumnsNameInAnotherCaseBeforeIt());
    }

    /** Its reader's schema of a Parquet file names once a column the file has twice, and its rows hold one of the two:
     *  lite cannot tell such a file from another. Its vectorized scanner reads the first of the two, its other reader
     *  the last. */
    @Test
    void aParquetColumnsNameTwiceIsItsReadersOwn() throws Exception {
        Db database = database();
        assertEquals(List.of("3,2,9223372036854775807"), aColumnsNameTwice(database, 0, "Parquet(useVectorizedScanner=true)",
                "twice"));
        assertEquals(List.of("3,3,3"), aColumnsNameTwice(database, 1, "Parquet(useVectorizedScanner=false)", "twice"));
        // no name of its reader's own making: the column the dataset names is not in the file
        String said = refused("a name another reader gives", this::aColumnNamedAsAReaderNamesAnother);
        assertTrue(said.contains("the file 'renamed.parquet' has no column n_1: say that it may be missing"), said);
    }

    /** A table its owner has given a cluster key takes what another does, and refuses what it does. */
    @Test
    void aTableWithAClusterKeyIsLoaded() throws Exception {
        Project p = new Project(database(), "t::One", headed("CSV(columnOverrides=[ColumnOverride(column='HERE',"
                + " timestampFormat='dd-MMM-yyyy hh:mm:ss a', timeZone='America/New_York')])"), "[ T( ID: Varchar(9)[1], N: BigInt,"
                + " PX: Decimal(10,2), D: Double, AT: Timestamp, HERE: Timestamp, DAY: StrictDate, OK: Boolean ); ]");
        String file = "ID,N,PX,D,AT,HERE,DAY,OK\na,7,1.50,0.1,2026-12-22T09:00:00.5Z,04-Jul-2026 01:05:09 PM,2026-12-22,true\n"
                + "b,,,,,,,\n";
        assertEquals(List.of("T,1,false,2,2,0,0"), p.load("1", "T", file));
        p.change("ALTER " + kinds().getLast() + " t CLUSTER BY (day)");
        assertEquals(List.of("T,2,false,2,2,0,0"), p.load("2", "T", file));
        String said = refused("clustered", () -> p.load("3", "T", file.replace(",7,", ",1.7,")));
        assertTrue(withoutItsRow(said).contains("a value in its column N is not a whole number"), said);
        assertEquals(List.of("a,7,1.50,0.1,2026-12-22 09:00:00.5,2026-07-04 17:05:09,2026-12-22,TRUE,2"), p.rows("SELECT id, n, px, d, at,"
                + " here, day, ok, count(*) FROM t WHERE id = 'a' GROUP BY ALL"));
    }

    /** A file sent in parts lands as the one it is, and is refused by the line it has in it. */
    @Test
    void aFileOfSeveralPartsIsOneFile() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt[1], NAME: String ); ]");
        StringBuilder file = new StringBuilder("ID,NAME\n");
        int rows = 0;
        for (; file.length() < 17_000_000; rows++) {
            file.append(rows).append(rows % 2 == 0 ? ",\"two\nlines, a comma and a \"\"quote\"\"\"\n" : ",one line of about as many letters\n");
        }
        assertEquals(List.of("T,1,false," + rows + "," + rows + ",0,0"), p.load(null, "T", file.toString()));
        assertEquals(List.of(rows + "," + rows + ",0," + (rows - 1) + "," + (rows + 1) / 2), p.rows("SELECT count(*), count(DISTINCT id),"
                + " min(id), max(id), count(CASE WHEN name = 'two\nlines, a comma and a \"quote\"' THEN 1 END) FROM t"));
        String last = "the file 'T-%d.csv', line " + (file.chars().filter(c -> c == '\n').count() + 1) + ": ";
        String said = refused("its last line", () -> p.load(null, "T", file + "1.5,x\n"));
        assertTrue(said.contains(last.formatted(2) + "its column ID is not a whole number the column holds"), said);
        said = refused("its last line", () -> p.load(null, "T", file + ",x\n"));
        assertTrue(said.contains(last.formatted(3) + "it has no value in its column ID, which must have one"), said);
        assertEquals(List.of("1"), p.rows("SELECT DISTINCT lake_in_id FROM t"));
    }

    /** {@code file} put into {@code folder} on a stage of {@code p}'s database under its own name, as anybody puts one
     *  there: its address. */
    private String put(Project p, Path file, String folder) {
        p.change("CREATE STAGE IF NOT EXISTS landing");
        return put(p, file, "@LANDING/", folder);
    }

    private String put(Project p, Path file, String stage, String folder) {
        p.change("PUT 'file://" + file + "' '" + stage + folder.replace("'", "''") + "' AUTO_COMPRESS = FALSE OVERWRITE = TRUE");
        return stage + folder + file.getFileName();
    }

    /** A file named by its path on a stage is read where it is, and it alone: another's name may begin with all of its own. It
     *  is told from another by its checksum, so the same id lands nothing again, and is refused where the file at the path is
     *  another by then. */
    @Test
    void aFileIsReadWhereItIs() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: Varchar(9)[1], N: BigInt ); ]");
        String two = "ID,N\na,1\nb,2\n";
        String at = put(p, Files.writeString(dir.resolve("t.csv"), two), "day/");
        put(p, Files.writeString(dir.resolve("t.csv_old"), "OTHER,N\nz,9\n"), "day/");
        assertEquals(List.of("T,1,false,2,2,0,0"), p.loadAt("one", "T", at));
        assertEquals(List.of("T,1,true,2,2,0,0"), p.loadAt("one", "T", at));
        assertEquals(List.of("@LANDING/day/t.csv,TRUE,TRUE"), p.rows("SELECT batch_source_info:file_paths[0]::VARCHAR,"
                + " LENGTH(batch_source_info:file_checksum::VARCHAR) = 32, batch_source_info:file_digest IS NULL FROM batch_metadata"));
        put(p, Files.writeString(dir.resolve("t.csv"), two + "c,3"), "day/");
        String said = refused("another file by then", () -> p.loadAt("one", "T", at));
        assertTrue(said.contains("the request one has landed with other files"), said);
        assertEquals(List.of("T,2,false,3,3,0,0"), p.loadAt("two", "T", at.replace("@", "@" + p.database.own() + ".")));
        said = refused("none is there", () -> p.loadAt("none", "T", "@LANDING/day/t"));
        assertTrue(said.contains("there is no file at '@LANDING/day/t'"), said);
        said = refused("another's header", () -> p.loadAt("old", "T", at + "_old"));
        assertTrue(said.contains("the file '@LANDING/day/t.csv_old': its header is not the columns the model declares, in order:"
                + " ID, N"), said);
        put(p, Files.writeString(dir.resolve("t.csv"), "ID,N\nd,1.7\n"), "day/");
        said = refused("no whole number", () -> p.loadAt("three", "T", at));
        assertTrue(withoutItsRow(said).contains("the file '@LANDING/day/t.csv': a value in its column N is not a whole number the column holds"),
                said);
        assertEquals(List.of("a,1", "a,2", "b,1", "b,2", "c,2"), p.rows("SELECT id, lake_in_id FROM t ORDER BY 1, 2"));
        // at the root of the user's own stage the database lists a file by its name alone
        String mine = put(p, Files.writeString(dir.resolve(p.database.own() + ".csv"), "ID,N\ne,5\n"), "@~/", "");
        try {
            assertEquals(List.of("T,3,false,1,1,0,0"), p.loadAt("mine", "T", mine));
        } finally {
            p.change("REMOVE '" + mine + "'");
        }
    }

    /** One replaced after it was found and before its rows are read is refused and nothing of it lands, whether the other has
     *  rows or none: the plan of the load, sent with the replacing as its one change. */
    @Test
    void aFileReplacedWhileItIsReadIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: Varchar(9)[1], N: BigInt ); ]");
        String first = "ID,N\na,1\n";
        String at = put(p, Files.writeString(dir.resolve("t.csv"), first), "day/");
        assertEquals(List.of("T,1,false,1,1,0,0"), p.loadAt("one", "T", at));
        for (String other : List.of("ID,N\nb,2\n", "ID,N\n")) {
            put(p, Files.writeString(dir.resolve("t.csv"), other), "other/");
            Planned load = p.plannedAt("two", "T", put(p, Files.writeString(dir.resolve("t.csv"), first), "day/"));
            String plan = PlanJson.write(load.plan());
            int copy = plan.indexOf("COPY INTO ");
            ExecutionPlan replacing = PlanJson.read(plan.substring(0, copy) + "COPY FILES INTO '@LANDING/day/' FROM"
                    + " '@LANDING/other/' FILES = ('t.csv'); " + plan.substring(copy));
            String said = refused(other, () -> new Planned(replacing, Map.of(), load.environment()).run(new RunControl()));
            assertTrue(said.contains("the file '@LANDING/day/t.csv' was replaced while it was read: load it again"), said);
        }
        assertEquals(List.of("a,1"), p.rows("SELECT id, lake_in_id FROM t"));
        assertEquals(List.of("one"), p.rows("SELECT ingest_request_id FROM batch_metadata"));
    }

    /** So is a compressed one, a JSON one and a Parquet one, whose rows wait to be compared with those kept, in a folder of
     *  somebody's as lite's server names it, and in one whose name has a space and a quote in it. */
    @Test
    void aFileOfAnyKindIsReadWhereItIs() throws Exception {
        Db database = database();
        Path packed = dir.resolve("t.csv.gz");
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(packed))) {
            out.write("ID,N\n1,10\n2,20\n".getBytes(StandardCharsets.UTF_8));
        }
        Map<Path, String> files = Map.of(packed, HEADED, Files.writeString(dir.resolve("t.json"),
                "{\"ID\": 1, \"N\": 10}\n{\"N\": \"20\", \"ID\": 2}\n"), "JSON", parquet("comma"), "Parquet");
        for (Map.Entry<Path, String> file : files.entrySet()) {
            String kind = file.getValue().replaceAll("\\W.*", "").toUpperCase(Locale.ROOT);
            // the Parquet file's other column has a comma in its name, which a table keeps in capitals
            String n = kind.equals("PARQUET") ? "Last, First" : "N";
            Project p = new Project(database, "t::" + kind, "Snapshot<" + file.getValue() + "> writeMode=BatchMilestoned", "[ T_"
                    + kind + "( ID: BigInt[1], '" + n + "': BigInt ) pk=[ ID ]; ]", "");
            // and it has one more, which the load says it does not read
            String unread = kind.equals("PARQUET") ? ",\"ID, x\"" : "";
            String at = put(p, file.getKey(), "alice=40LITE.TEST/a day's/");
            assertEquals(List.of("T_" + kind + ",1,false,2,2,0,0" + unread), p.loadAt("one", "T_" + kind, at), at);
            assertEquals(List.of("T_" + kind + ",2,false,2,0,0,0" + unread), p.loadAt("two", "T_" + kind, at), at);
            assertEquals(List.of("1,10,1", "2,20,1"), p.rows("SELECT id, \"" + n.toUpperCase(Locale.ROOT)
                    + "\", lake_in_id FROM t_" + kind + " ORDER BY 1"), at);
            if (kind.equals("PARQUET")) {
                byte[] whole = Files.readAllBytes(file.getKey());
                String cut = put(p, Files.write(dir.resolve("cut.parquet"), Arrays.copyOf(whole, whole.length / 2)), "");
                String said = refused("cut short", () -> p.loadAt("cut", "T_" + kind, cut));
                assertTrue(said.contains("cut.parquet' is not a whole Parquet file"), said);
            }
        }
    }

    /** Whoever may make no table lands a file they may read there too, its rows compared by a double's digits: the format its
     *  header or its columns are read in, and the function that writes the digits, are their session's own. */
    @Test
    void whoeverMayMakeNoTableLandsAFileOnAStage() throws Exception {
        Db database = database();
        String lands = "> writeMode=BatchMilestoned";
        Project parquet = new Project(database, "t::P", "Snapshot<Parquet" + lands, "datasetGroup=adds [ P( ID: BigInt[1],"
                + " 'Last, First': BigInt ) pk=[ ID ]; ]", "");
        Project csv = new Project(database, "t::C", "Snapshot<" + HEADED + lands, "datasetGroup=adds [ C( ID: BigInt[1],"
                + " N: Double ) pk=[ ID ]; ]", "");
        put(parquet, parquet("comma"), "day/");
        put(csv, Files.writeString(dir.resolve("one.csv"), "ID,N\n1,0.1\n2,0.3\n"), "day/");
        put(csv, Files.writeString(dir.resolve("two.csv"), "ID,N\n1,0.1\n2,0.30000000000000004\n"), "day/");
        // in the test's own schema, which is not the tables'
        String day = "@" + database.own() + ".LANDING/day/";
        parquet.loadAt("one", "P", day + "comma.parquet");
        csv.loadAt("one", "C", day + "one.csv");
        toAWriter(parquet);
        assertEquals(List.of("P,2,false,2,0,0,0,\"ID, x\""), parquet.loadAt("two", "P", day + "comma.parquet"));
        assertEquals(List.of("C,2,false,2,0,1,0"), csv.loadAt("two", "C", day + "two.csv"));
    }

    /** A load waits for one of its own ingest that is landing, and for no other's, whatever schema they share. */
    @Test
    void aLoadWaitsForItsOwnIngestAlone() throws Exception {
        Db database = database();
        Project one = new Project(database, "t::One", "[ A( ID: BigInt ); ]");
        Project other = new Project(database, "t::Other", "[ B( ID: BigInt ); ]");
        assertEquals(List.of("A,1,false,1,1,0,0"), one.load(null, "A", "ID\n1\n"));
        other.deploy();
        Planned second = one.planned(null, "A", "ID\n2\n");
        Fixture landing = landing(database);
        CompletableFuture<List<String>> waits = CompletableFuture.supplyAsync(() -> {
            try {
                return second.run(new RunControl());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        untilOneWaits(landing, database);
        assertEquals(List.of("B,1,false,1,1,0,0"), other.load(null, "B", "ID\n9\n"));
        assertFalse(waits.isDone());
        landing.execute("ROLLBACK");
        assertEquals(List.of("A,2,false,1,1,0,0"), waits.get(60, TimeUnit.SECONDS));
    }

    /** A load whose program dies once its batch is sent is the server's to finish: it holds back no other, and its rows are
     *  there whole. */
    @Test
    void aLoadWhoseProgramIsKilledLands() throws Exception {
        Db database = database();
        Project p = new Project(database, "t::One", "[ T( ID: BigInt ); ]");
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "ID\n1\n"));
        Planned load = p.planned(null, "T", "ID\n2\n3\n");
        ProcessBuilder program = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx192m", "-cp", System.getProperty("java.class.path"), Loads.class.getName(), Files.writeString(
                        dir.resolve("plan.json"), PlanJson.write(load.plan())).toString(),
                load.files().values().iterator().next().toString()).inheritIO();
        program.environment().putAll(load.environment());
        Fixture landing = landing(database);
        Process loading = program.start();
        try {
            untilOneWaits(landing, database);
        } finally {
            loading.destroyForcibly().waitFor();
        }
        landing.execute("ROLLBACK");
        assertEquals(List.of("T,3,false,1,1,0,0"), p.load(null, "T", "ID\n4\n"));
        assertEquals(List.of("1,1", "2,2", "3,2", "4,3"), p.rows("SELECT id, lake_in_id FROM t ORDER BY id"));
    }

    /** A load whose text is ended while its datasets land side by side leaves nothing of any, and the next run lands it. */
    @Test
    void aLoadEndedWhileItsDatasetsLandLeavesNothing() throws Exception {
        List<String> names = List.of("D0", "D1", "D2", "D3");
        Project p = many("Delta", names);
        String[] first = many(names, "ID,N\na,1\n", names);
        String[] second = many(names, "ID,N\na,2\n", names);
        p.load(null, first);
        Planned load = p.planned(null, second);
        List<String> before = p.everything();
        Fixture holds = holding(p.database.own() + ".d2", "n");
        CompletableFuture<List<String>> running = CompletableFuture.supplyAsync(() -> {
            try {
                return load.run(new RunControl());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        String transaction = untilOneWaits(holds, p.database);
        Fixture ends = account();
        String session = ends.texts("SHOW TRANSACTIONS").stream().filter(t -> t.contains(transaction)).findFirst().orElseThrow()
                .get(2);
        ends.texts("SELECT SYSTEM$CANCEL_ALL_QUERIES(" + session + ")");
        assertThrows(ExecutionException.class, () -> running.get(60, TimeUnit.SECONDS));
        holds.execute("ROLLBACK");
        assertEquals(before, p.everything());
        assertEquals(names.stream().map(n -> n + ",2,false,1,0,1,0").toList(), p.load(null, second));
    }

    /** A program that runs the plan its first argument's file holds, of the file its second names. */
    static final class Loads {
        public static void main(String[] args) throws IOException {
            Path file = Path.of(args[1]);
            new Planned(PlanJson.read(Files.readString(Path.of(args[0]))), Map.of(DataStores.reference(file, DataRef.Csv.DEFAULT)
                    .digest(), file), System.getenv()).run(new RunControl());
        }
    }

    /** The suite's session, in the middle of a batch of the ingest t::One. */
    private static Fixture landing(Db database) {
        return holding(database.own() + ".batch_lock_t__one", "batch_id");
    }

    /** The suite's session, in a transaction that has written {@code table}'s rows as they are. */
    private static Fixture holding(String table, String column) {
        Fixture holds = account();
        holds.execute("BEGIN");
        holds.execute("UPDATE " + table + " SET " + column + " = " + column);
        return holds;
    }

    /** The transaction of the first load of {@code database}'s that waits for another. */
    private static String untilOneWaits(Fixture landing, Db database) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (true) {
            for (List<String> lock : landing.texts("SHOW LOCKS")) {
                if (lock.getFirst().contains("." + database.own() + ".") && lock.contains("WAITING")) {
                    return lock.get(2);
                }
            }
            assertTrue(System.nanoTime() < limit, "no load waits");
            Thread.sleep(200);
        }
    }

    /** A run stopped while its file is sent: the sending ends, nothing is left, and the next load lands. */
    @Test
    void aLoadStoppedWhileItsFileIsSentLeavesNothing() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt, NAME: String ); ]");
        // sized once: a builder that grows holds the file twice over, more than a case's heap has beside another's
        StringBuilder rows = new StringBuilder(42_000_000).append("ID,NAME\n");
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
        while (!running.isDone() && !beingSent(rows.length())) {
            Thread.onSpinWait();
        }
        control.stop(RunControl.Reason.GONE);
        assertInstanceOf(RunControl.Stopped.class, assertThrows(ExecutionException.class, () -> running.get(20,
                TimeUnit.SECONDS)).getCause());
        assertEquals(List.of(), p.everything());
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "ID,NAME\n1,\n"));
    }

    /** The driver is handed a copy of the file, whole: one of {@code size} stands in the machine's temporary folder. */
    private static boolean beingSent(long size) {
        File[] copies = new File(System.getProperty("java.io.tmpdir")).listFiles((folder, name) -> name.startsWith(
                "legend-load-"));
        return copies != null && Arrays.stream(copies).anyMatch(f -> f.length() == size);
    }

    @Override
    int batchesOfARun() {
        return 4;
    }

    @Nested
    @Tag("milestoned")
    class BusinessDates extends HistoryBusinessDates {
        BusinessDates() {
            super(HistoryLoadsSnowflakeTest.this);
        }
    }

    @Nested
    @Tag("desk")
    class Desk extends HistoryDesk {
        Desk() {
            super(HistoryLoadsSnowflakeTest.this, 0);
        }
    }
}
