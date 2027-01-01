// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The server program's {@code refresh}: its command line, what it prints and the code it ends with. What a refresh
 *  lands in a database is {@code exec.HistoryViews}'. */
class RefreshCommandTest {

    @TempDir
    Path dir;

    private Path model;

    /** What one run of a command answered. */
    private record Answer(int code, String out, String err) {
    }

    private static Answer refresh(Map<String, String> environment, List<String> args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        List<String> line = new ArrayList<>(List.of("refresh"));
        line.addAll(args);
        assertTrue(RefreshCommand.asked(line.toArray(String[]::new)));
        assertFalse(LoadCommand.asked(line.toArray(String[]::new)));
        assertFalse(DeployCommand.asked(line.toArray(String[]::new)));
        int code = RefreshCommand.run(line.toArray(String[]::new), environment, new PrintStream(out, true,
                StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private Path file(String name, String text) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }

    @BeforeEach
    void aModelInAFolder() throws IOException {
        model = dir.resolve("model");
        file("model/desk/trades.pure", """
                ###Lakehouse
                Ingest desk::Trades Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly
                [ TRADES( ID: Varchar(20)[1], VENUE: Varchar(8), QTY: BigInt ) pk=[ ID ]; ]
                Ingest desk::Views Snapshot<CSV>
                [ BY_VENUE( |#I{desk::Trades.TRADES}#->groupBy(~VENUE, ~QTY: t | $t.QTY : q | $q->sum()) ) pk=[ VENUE ]
                    writeMode=BatchMilestoned; ]
                Deployment desk::OnFile { deploys: [ desk::Trades, desk::Views ]; history: desk::File; }
                Deployment desk::OnServer { deploys: [ desk::Trades, desk::Views ]; history: desk::Server; }
                """);
        file("model/history.pure", """
                ###Relational
                Database desk::DB ( )

                ###Connection
                RelationalDatabaseConnection desk::File
                {
                  store: desk::DB; type: DuckDB; specification: DuckDB { path: '%s'; }; auth: Test;
                }
                RelationalDatabaseConnection desk::Server
                {
                  store: desk::DB; type: Postgres; specification: Static { name: 'lake'; host: '127.0.0.1'; port: 1; };
                  auth: UserNamePassword
                  {
                    baseVaultReference: 'LAKE_'; userNameVaultReference: 'USER'; passwordVaultReference: 'PASSWORD';
                  };
                }
                """.formatted(dir.resolve("history.duckdb").toString().replace('\\', '/')));
    }

    private List<String> args(String deployment, String ingest) {
        return new ArrayList<>(List.of("--model", model.toString(), "--deployment", deployment, "--ingest", ingest));
    }

    private void refused(int code, String words, Map<String, String> environment, List<String> args) {
        Answer answer = refresh(environment, args);
        assertEquals(code, answer.code(), answer.err());
        assertEquals("", answer.out());
        assertTrue(answer.err().startsWith("ERROR: ") && answer.err().contains(words), words + " in: " + answer.err());
    }

    private void load(String rows) throws IOException {
        Path trades = file("trades.csv", rows);
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        assertEquals(LoadCommand.LANDED, LoadCommand.run(new String[] {"load", "--model", model.toString(), "--deployment",
            "desk::OnFile", "--ingest", "desk::Trades", "--file", "TRADES=" + trades, "--may-be-empty", "TRADES"}, Map.of(), new PrintStream(said, true,
                    StandardCharsets.UTF_8), new PrintStream(said, true, StandardCharsets.UTF_8)), said.toString(
                            StandardCharsets.UTF_8));
    }

    /** A refresh says each view's batch; run again it lands nothing and says the batch the view was left at; after a
     *  load of what the view reads it lands the next. */
    @Test
    void aRefreshSaysWhatItLanded() throws Exception {
        DeployCommandTest.deployed(model, "desk::OnFile");
        load("ID,VENUE,QTY\na,XLON,1\nb,XNYS,2\n");
        String head = "dataset,batch,already_landed,incoming,inserted,updated,terminated,read\r\n";
        List<String> views = args("desk::OnFile", "desk::Views");
        assertEquals(new Answer(RefreshCommand.LANDED, head + "BY_VENUE,1,false,2,2,0,0,desk::Trades 1\r\n", ""),
                refresh(Map.of(), views));
        assertEquals(new Answer(RefreshCommand.LANDED, head + "BY_VENUE,1,true,2,2,0,0,desk::Trades 1\r\n", ""),
                refresh(Map.of(), views));
        load("ID,VENUE,QTY\nc,XLON,5\n");
        assertEquals(new Answer(RefreshCommand.LANDED, head + "BY_VENUE,2,false,2,0,1,0,desk::Trades 2\r\n", ""),
                refresh(Map.of(), views));
    }

    /** What the batch says of itself is the command's {@code --attributes}, held to the class the views' ingest names. */
    @Test
    void aRefreshSaysWhatItsBatchIs() throws Exception {
        file("model/info.pure", "Class desk::Info { day: StrictDate[1]; }");
        file("model/noted.pure", """
                ###Lakehouse
                Ingest desk::Noted batchAttributesType=desk::Info
                [ SEEN( |#I{desk::Trades.TRADES}#->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
                Deployment desk::NotedOnFile { deploys: [ desk::Trades, desk::Noted ]; history: desk::File; }
                """);
        DeployCommandTest.deployed(model, "desk::NotedOnFile");
        load("ID,VENUE,QTY\na,XLON,1\n");
        List<String> none = args("desk::NotedOnFile", "desk::Noted");
        none.addAll(List.of("--attributes", "{\"day\": \"24/12/2026\"}"));
        refused(RefreshCommand.REFUSED, "day is \"24/12/2026\", which is no StrictDate", Map.of(), none);
        List<String> text = args("desk::NotedOnFile", "desk::Noted");
        text.addAll(List.of("--attributes", "monday"));
        refused(RefreshCommand.NOT_UNDERSTOOD, "--attributes monday is no JSON", Map.of(), text);
        List<String> monday = args("desk::NotedOnFile", "desk::Noted");
        monday.addAll(List.of("--attributes", "{\"day\": \"2026-12-24\"}"));
        assertEquals(new Answer(RefreshCommand.LANDED, "dataset,batch,already_landed,incoming,inserted,updated,terminated,"
                + "read\r\nSEEN,1,false,1,1,0,0,desk::Trades 1\r\n", ""), refresh(Map.of(), monday));
    }

    /** Views whose barrier does not hold are refused, and landed by {@code --ignore-barrier}, which takes no value. */
    @Test
    void aRefreshIsRefusedByItsBarrierUnlessToldToIgnoreIt() throws Exception {
        file("model/held.pure", """
                ###Lakehouse
                Ingest desk::Held barrier={latest | $latest->filter(r | $r.batch_id->toOne() < 2)->size() == 0}
                [ SEEN( |#I{desk::Trades.TRADES}#->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
                Deployment desk::HeldOnFile { deploys: [ desk::Trades, desk::Held ]; history: desk::File; }
                """);
        DeployCommandTest.deployed(model, "desk::HeldOnFile");
        load("ID,VENUE,QTY\na,XLON,1\n");
        List<String> held = args("desk::HeldOnFile", "desk::Held");
        refused(RefreshCommand.REFUSED, "the views of desk::Held wait, and none is refreshed", Map.of(), held);
        held.add(0, "--ignore-barrier");
        assertEquals(new Answer(RefreshCommand.LANDED, "dataset,batch,already_landed,incoming,inserted,updated,terminated,"
                + "read\r\nSEEN,1,false,1,1,0,0,desk::Trades 1\r\n", ""), refresh(Map.of(), held));
        List<String> none = args("desk::OnFile", "desk::Views");
        none.add("--ignore-barrier");
        refused(RefreshCommand.REFUSED, "was told to ignore its barrier, and it has none", Map.of(), none);
    }

    @Test
    void whyARefreshLandsNothing() throws Exception {
        refused(RefreshCommand.REFUSED, "desk::Nowhere", Map.of(), args("desk::Nowhere", "desk::Views"));
        assertFalse(Files.exists(dir.resolve("history.duckdb")), "no session was opened");
        refused(RefreshCommand.REFUSED, "the deployment desk::OnFile lands no materialized view of desk::Trades", Map.of(),
                args("desk::OnFile", "desk::Trades"));
        List<String> notAView = args("desk::OnFile", "desk::Views");
        notAView.addAll(List.of("--may-be-empty", "TRADES"));
        refused(RefreshCommand.REFUSED, "TRADES", Map.of(), notAView);
        List<String> missing = args("desk::OnFile", "desk::Views");
        missing.set(1, dir.resolve("nowhere").toString());
        refused(RefreshCommand.REFUSED, "--model " + dir.resolve("nowhere") + ": no ", Map.of(), missing);
        // the user and the password are the values of the variables the model names
        refused(RefreshCommand.REFUSED, "connection 'desk::Server' signs in with the environment variable LAKE_USER, which"
                + " is not set", Map.of(), args("desk::OnServer", "desk::Views"));
        refused(RefreshCommand.REFUSED, "desk::Views has no table BY_VENUE yet: deploy desk::OnFile first", Map.of(),
                args("desk::OnFile", "desk::Views"));
        DeployCommandTest.deployed(model, "desk::OnFile");
        // a view that gives no rows is refused unless the command line says it may
        load("ID,VENUE,QTY\n");
        refused(RefreshCommand.REFUSED, "BY_VENUE", Map.of(), args("desk::OnFile", "desk::Views"));
        List<String> empty = args("desk::OnFile", "desk::Views");
        empty.addAll(List.of("--may-be-empty", "BY_VENUE"));
        assertEquals(RefreshCommand.LANDED, refresh(Map.of(), empty).code());
    }

    @Test
    void aWrongCommandLineSaysWhatIsWrong() {
        for (String[] wrong : new String[][] {{"--file", "refresh takes no --file"}, {"8080", "refresh takes no 8080"},
                {"--deployment", "--deployment names nothing"}}) {
            List<String> args = args("desk::OnFile", "desk::Views");
            args.add(wrong[0]);
            refused(RefreshCommand.NOT_UNDERSTOOD, wrong[1], Map.of(), args);
        }
        List<String> twice = args("desk::OnFile", "desk::Views");
        twice.addAll(List.of("--ingest", "desk::Trades"));
        refused(RefreshCommand.NOT_UNDERSTOOD, "refresh takes one --ingest", Map.of(), twice);
        refused(RefreshCommand.NOT_UNDERSTOOD, "refresh needs a --model", Map.of(), List.of("--deployment", "desk::OnFile",
                "--ingest", "desk::Views"));
        refused(RefreshCommand.NOT_UNDERSTOOD, "refresh needs --deployment", Map.of(), List.of("--model", model.toString(),
                "--ingest", "desk::Views"));
        refused(RefreshCommand.NOT_UNDERSTOOD, "refresh needs --ingest", Map.of(), List.of("--model", model.toString(),
                "--deployment", "desk::OnFile"));
        Answer help = refresh(Map.of(), List.of("--help"));
        assertEquals(new Answer(RefreshCommand.LANDED, RefreshCommand.USAGE + System.lineSeparator(), ""), help);
    }

    @Test
    void aServersCommandLineAsksForNoRefresh() {
        for (String line : List.of("", "8080", "--help", "-h", "--query-store refresh", "8080 --engine refresh",
                "--duckdb-library lib.so 8080", "load --model m --deployment refresh")) {
            assertFalse(RefreshCommand.asked(line.isEmpty() ? new String[0] : line.split(" ")), line);
        }
        assertTrue(RefreshCommand.asked(new String[] {"--duckdb-library", "lib.so", "refresh", "--help"}));
    }
}
