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

/** The server program's {@code deploy}: its command line, what it prints and the code it ends with. What a deploy does
 *  in a database is {@code exec.DeployedAccessPoints}'. */
class DeployCommandTest {

    @TempDir
    Path dir;

    private Path model;

    /** What one run of a command answered. */
    private record Answer(int code, String out, String err) {
    }

    private static Answer deploy(Map<String, String> environment, List<String> args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        List<String> line = new ArrayList<>(List.of("deploy"));
        line.addAll(args);
        assertTrue(DeployCommand.asked(line.toArray(String[]::new)));
        assertFalse(LoadCommand.asked(line.toArray(String[]::new)));
        int code = DeployCommand.run(line.toArray(String[]::new), environment, new PrintStream(out, true,
                StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** {@code deployment} of {@code model} deployed, for a test of another command: a load and a refresh land in the tables a
     *  deploy made. */
    static void deployed(Path model, String deployment) {
        Answer answer = deploy(Map.of(), List.of("--model", model.toString(), "--deployment", deployment));
        assertEquals(DeployCommand.DEPLOYED, answer.code(), answer.err());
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
                Deployment desk::OnFile { deploys: [ desk::Desk ]; history: desk::File; }
                Deployment desk::OnServer { deploys: [ desk::Desk ]; history: desk::Server; }

                ###DataProduct
                DataProduct desk::Desk
                {
                  title: 'Desk'
                  accessPoints: [
                    tables ('Its tables') [
                      trades ('Every trade'): LH(|#I{desk::Trades.TRADES}#),
                      trades_at ('The trades of a venue'): LH(venue: String[1]|#I{desk::Trades.TRADES}#->filter(t|$t.VENUE == $venue)),
                      ticking ('Served elsewhere'): LH(Deephaven, |#I{desk::Trades.TRADES}#)
                    ]
                  ]
                }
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

    private List<String> args(String deployment) {
        return new ArrayList<>(List.of("--model", model.toString(), "--deployment", deployment));
    }

    private void refused(int code, String words, Map<String, String> environment, List<String> args) {
        Answer answer = deploy(environment, args);
        assertEquals(code, answer.code(), answer.err());
        assertEquals("", answer.out());
        assertTrue(answer.err().startsWith("ERROR: ") && answer.err().contains(words), words + " in: " + answer.err());
    }

    /** Each access point is deployed and said: before any load, which lands in the tables the first of them made, and again
     *  and again after one. */
    @Test
    void aDeploySaysWhatItMade() throws Exception {
        String said = "access_point,name,kind\r\ndesk::Desk.trades,desk__Desk.trades,view\r\n"
                + "desk::Desk.trades_at,desk__Desk.trades_at,function\r\n"
                + "desk::Desk.refreshed,desk__Desk.refreshed,view\r\n"
                + "desk::Desk.refreshed_from,desk__Desk.refreshed_from,view\r\n"
                + "desk::Desk.ticking,,left out: its target is Deephaven\r\n";
        assertEquals(new Answer(DeployCommand.DEPLOYED, said, ""), deploy(Map.of(), args("desk::OnFile")));
        Path trades = file("trades.csv", "ID,VENUE,QTY\na,XLON,1\nb,XNYS,2\n");
        ByteArrayOutputStream nowhere = new ByteArrayOutputStream();
        assertEquals(LoadCommand.LANDED, LoadCommand.run(new String[] {"load", "--model", model.toString(), "--deployment",
            "desk::OnFile", "--ingest", "desk::Trades", "--file", "TRADES=" + trades}, Map.of(), new PrintStream(nowhere, true,
                    StandardCharsets.UTF_8), new PrintStream(nowhere, true, StandardCharsets.UTF_8)), nowhere.toString(
                            StandardCharsets.UTF_8));
        assertEquals(new Answer(DeployCommand.DEPLOYED, said, ""), deploy(Map.of(), args("desk::OnFile")));
        assertEquals(new Answer(DeployCommand.DEPLOYED, said, ""), deploy(Map.of(), args("desk::OnFile")));
    }

    @Test
    void whyADeployMakesNothing() throws Exception {
        refused(DeployCommand.REFUSED, "desk::Nowhere", Map.of(), args("desk::Nowhere"));
        assertFalse(Files.exists(dir.resolve("history.duckdb")), "no session was opened");
        List<String> missing = args("desk::OnFile");
        missing.set(1, dir.resolve("nowhere").toString());
        refused(DeployCommand.REFUSED, "--model " + dir.resolve("nowhere") + ": no ", Map.of(), missing);
        // the user and the password are the values of the variables the model names
        refused(DeployCommand.REFUSED, "connection 'desk::Server' signs in with the environment variable LAKE_USER, which is"
                + " not set", Map.of(), args("desk::OnServer"));
        // what the database does not hold, in words that name the access point
        file("model/desk/own.pure", """
                ###Lakehouse
                Deployment desk::OwnOnFile { deploys: [ desk::Own ]; history: desk::File; }

                ###DataProduct
                DataProduct desk::Own
                {
                  title: 'Own'
                  accessPoints: [
                    tables ('Its tables') [ mine: LH(|#I{desk::Trades.TRADES}#->extend(~X: t|%2026-12-01T10:00:00.1234567->adjust(1, DurationUnit.HOURS))) ]
                  ]
                }
                """);
        refused(DeployCommand.REFUSED, "the access point desk::Own.mine is not deployed on DuckDB: the date-time"
                + " 2026-12-01T10:00:00.1234567 has a digit past the microsecond", Map.of(),
                args("desk::OwnOnFile"));
    }

    @Test
    void aWrongCommandLineSaysWhatIsWrong() {
        for (String[] wrong : new String[][] {{"--ingest", "deploy takes no --ingest"}, {"8080", "deploy takes no 8080"},
                {"--deployment", "--deployment names nothing"}}) {
            List<String> args = args("desk::OnFile");
            args.add(wrong[0]);
            refused(DeployCommand.NOT_UNDERSTOOD, wrong[1], Map.of(), args);
        }
        List<String> twice = args("desk::OnFile");
        twice.addAll(List.of("--deployment", "desk::OnServer"));
        refused(DeployCommand.NOT_UNDERSTOOD, "deploy takes one --deployment", Map.of(), twice);
        refused(DeployCommand.NOT_UNDERSTOOD, "deploy needs a --model", Map.of(), List.of("--deployment", "desk::OnFile"));
        refused(DeployCommand.NOT_UNDERSTOOD, "deploy needs --deployment", Map.of(), List.of("--model", model.toString()));
        Answer help = deploy(Map.of(), List.of("--help"));
        assertEquals(new Answer(DeployCommand.DEPLOYED, DeployCommand.USAGE + System.lineSeparator(), ""), help);
    }

    @Test
    void aServersCommandLineAsksForNoDeploy() {
        for (String line : List.of("", "8080", "--help", "-h", "--query-store deploy", "8080 --engine deploy",
                "--duckdb-library lib.so 8080", "load --model m --deployment deploy")) {
            assertFalse(DeployCommand.asked(line.isEmpty() ? new String[0] : line.split(" ")), line);
        }
        assertTrue(DeployCommand.asked(new String[] {"--duckdb-library", "lib.so", "deploy", "--help"}));
    }
}
