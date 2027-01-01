// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the server program's {@code load} and {@code refresh} print, and end with, where other ingests follow them. The
 *  run itself is held by the shared cases (engine-client/test/fixtures/deployment-cases.json). */
class CommandRunTest {

    private static final String LOADED = "dataset,batch,already_landed,incoming,inserted,updated,terminated\r\n";
    private static final String REFRESHED = LOADED.replace("\r\n", ",read\r\n");
    private static final String BY_VENUE = "groupBy(~[VENUE], ~[QTY: t | $t.QTY : q | $q->sum()])";

    @TempDir
    Path dir;

    private record Answer(int code, String out, String err) {
    }

    private interface Command {
        int run(String[] args, Map<String, String> environment, PrintStream out, PrintStream err);
    }

    private static Answer run(Command command, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = command.run(args, Map.of(), new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err,
                true, StandardCharsets.UTF_8));
        return new Answer(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8).replace(
                System.lineSeparator(), "\n"));
    }

    /** The model, its views of each venue made by {@code byVenue}, and {@code more} ingests deployed after them. */
    private void model(String byVenue, String more, String deployed) throws IOException {
        Files.writeString(dir.resolve("model.pure"), """
                ###Lakehouse
                Ingest desk::Trades Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly
                [ TRADES( ID: Varchar(20)[1], VENUE: Varchar(8)[1], QTY: BigInt[1] ) pk=[ ID ]; ]
                Ingest desk::Views autoTrigger=true
                [ BY_VENUE( |#I{desk::Trades.TRADES}#->%s ) pk=[ VENUE ] writeMode=BatchMilestoned; ]
                Ingest desk::Large autoTrigger=true
                [ LARGE( |#I{desk::Views.BY_VENUE}#->latest()->filter(v|$v.QTY > 4)->select(~[VENUE]) ) pk=[ VENUE ]
                    writeMode=BatchMilestoned; ]
                Ingest desk::Aside autoTrigger=true
                [ IDS( |#I{desk::Trades.TRADES}#->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
                %s
                Deployment desk::OnFile
                { deploys: [ desk::Trades, desk::Views, desk::Large, desk::Aside%s ]; history: desk::File; }

                ###Relational
                Database desk::DB ( )

                ###Connection
                RelationalDatabaseConnection desk::File
                { store: desk::DB; type: DuckDB; specification: DuckDB { path: '%s'; }; auth: Test; }
                """.formatted(byVenue, more, deployed, dir.resolve("history.duckdb").toString().replace('\\', '/')));
    }

    private void deployed() {
        DeployCommandTest.deployed(dir.resolve("model.pure"), "desk::OnFile");
    }

    private Answer load(String rows) throws IOException {
        Path trades = Files.writeString(dir.resolve("trades.csv"), "ID,VENUE,QTY\n" + rows);
        return run(LoadCommand::run, "load", "--model", dir.resolve("model.pure").toString(), "--deployment",
                "desk::OnFile", "--ingest", "desk::Trades", "--file", "TRADES=" + trades);
    }

    private Answer refresh(String ingest, String... more) {
        return run(RefreshCommand::run, java.util.stream.Stream.concat(java.util.stream.Stream.of("refresh", "--model",
                dir.resolve("model.pure").toString(), "--deployment", "desk::OnFile", "--ingest", ingest),
                java.util.stream.Stream.of(more)).toArray(String[]::new));
    }

    /** One that fails leaves the load landed and the program ending with 1, and names what reads it. Once its function is
     *  put right, the same command lands nothing of its own, brings both up, and ends with 0. */
    @Test
    void whatFollowsALoadIsPrintedAfterIt() throws Exception {
        String rows = "a,XLON,1\nb,XLON,4\nc,XNYS,2\n";
        model("select(~[VENUE, QTY])", "", "");
        deployed();
        Answer first = load(rows);
        assertEquals(LOADED + "TRADES,1,false,3,3,0,0\r\n" + REFRESHED
                + "IDS,1,false,3,3,0,0,desk::Trades 1\r\n", first.out());
        List<String> said = first.err().lines().toList();
        assertEquals(2, said.size(), first.err());
        assertEquals("ERROR: desk::Views is not refreshed: ", said.get(0).substring(0, 37));
        assertEquals("ERROR: desk::Large is not refreshed: it reads the views of desk::Views, not refreshed",
                said.get(1));
        assertEquals(LoadCommand.REFUSED, first.code());

        model(BY_VENUE, "", "");
        assertEquals(new Answer(LoadCommand.LANDED, LOADED + "TRADES,1,true,3,3,0,0\r\n" + REFRESHED
                + "BY_VENUE,1,false,2,2,0,0,desk::Trades 1\r\n" + REFRESHED + "IDS,1,true,3,3,0,0,desk::Trades 1\r\n"
                + REFRESHED + "LARGE,1,false,1,1,0,0,desk::Views 1\r\n", ""), load(rows));
        assertEquals(new Answer(RefreshCommand.LANDED, REFRESHED + "BY_VENUE,1,true,2,2,0,0,desk::Trades 1\r\n"
                + REFRESHED + "LARGE,1,true,1,1,0,0,desk::Views 1\r\n", ""), refresh("desk::Views"));
    }

    /** One that waits for its barrier says so and is no failure; by hand it is refused, and lands where it is told to. */
    @Test
    void oneThatWaitsIsNoFailure() throws Exception {
        model(BY_VENUE, """
                Ingest desk::Never autoTrigger=true barrier={latest | $latest->filter(r|$r.is_new)->size() == 2}
                [ N( |#I{desk::Trades.TRADES}#->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
                """, ", desk::Never");
        deployed();
        Answer load = load("a,XLON,5\n");
        assertEquals(LoadCommand.LANDED, load.code(), load.err());
        assertTrue(load.out().contains(REFRESHED.replace(",read\r\n", ",read,waits_for\r\n")
                + ",,,,,,,,\"desk::Trades 1, new\"\r\n"), load.out());
        assertEquals(new Answer(RefreshCommand.REFUSED, "", "ERROR: the views of desk::Never wait, and none is refreshed: their"
                + " barrier does not hold over the last batches of desk::Trades (--ignore-barrier refreshes them all the same)\n"),
                refresh("desk::Never"));
        assertEquals(new Answer(RefreshCommand.LANDED, REFRESHED + "N,1,false,1,1,0,0,desk::Trades 1\r\n", ""),
                refresh("desk::Never", RefreshCommand.IGNORE_BARRIER));
    }

    /** One whose view lite refuses before anything runs, its SQL or its typing, fails as any other does: the load is
     *  landed, and what does not read it is refreshed. */
    @Test
    void oneThatIsNotPlannedIsNamedAndTheRestAreRefreshed() throws Exception {
        String landed = LOADED + "TRADES,1,%s,1,1,0,0\r\n" + REFRESHED + "IDS,1,%s,1,1,0,0,desk::Trades 1\r\n";
        // the view is edited after its deployment was deployed, which would be refused with it
        model(BY_VENUE, "", "");
        deployed();
        model(BY_VENUE + "->extend(~TO: v|$v.VENUE->regexpReplace('X', 'Y', $v.QTY > 1))", "", "");
        assertEquals(new Answer(DeployCommand.REFUSED, "", "ERROR: the view desk::Views.BY_VENUE is not landed on DuckDB:"
                + " regexpReplace replaceAll must be literal\n"), run(DeployCommand::run, "deploy", "--model", dir.resolve(
                        "model.pure").toString(), "--deployment", "desk::OnFile"));
        assertEquals(new Answer(LoadCommand.REFUSED, landed.replace("%s", "false"), "ERROR: desk::Views is not refreshed:"
                + " IllegalStateException: regexpReplace replaceAll must be literal\nERROR: desk::Large is not"
                + " refreshed: it reads the views of desk::Views, not refreshed\n"), load("a,XLON,1\n"));
        model("select(~[VENUES])", "", "");
        String unknown = "in call to 'meta::pure::functions::relation::select', argument 2: unknown column 'VENUES' in"
                + " (ID:String[1], VENUE:String[1], QTY:Integer[1])\n";
        assertEquals(new Answer(LoadCommand.REFUSED, landed.replace("%s", "true"), "ERROR: desk::Views is not refreshed: "
                + unknown + "ERROR: desk::Large is not refreshed: in the view 'desk::Views.BY_VENUE': " + unknown),
                load("a,XLON,1\n"));
    }

    @Test
    void ingestsThatReadEachOtherAreNamedAndTheLoadStays() throws Exception {
        model(BY_VENUE, """
                Ingest desk::Left autoTrigger=true
                [
                  L( |#I{desk::Trades.TRADES}#->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned;
                  M( |#I{desk::Right.R}#->latest()->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned;
                ]
                Ingest desk::Right autoTrigger=true
                [ R( |#I{desk::Left.L}#->latest()->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
                """, ", desk::Left, desk::Right");
        deployed();
        assertEquals(new Answer(LoadCommand.REFUSED, LOADED + "TRADES,1,false,1,1,0,0\r\n", "ERROR: the ingests"
                + " desk::Left and desk::Right are marked autoTrigger=true and read each other, so each one's refresh puts another"
                + " behind: nothing that follows is refreshed. Take the mark off one of them, and refresh that one by"
                + " hand\n"), load("a,XLON,1\n"));
    }
}
