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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The server program's {@code rights}: its command line, that it prints a script and asks no database, and the code it ends
 *  with. What the lists hold is {@code planner.NeededRightsTest}'s. */
class RightsCommandTest {

    @TempDir
    Path dir;

    private String model;

    /** What one run of a command answered. */
    private record Answer(int code, String out, String err) {
    }

    private static Answer rights(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        List<String> line = new ArrayList<>(List.of("rights"));
        line.addAll(List.of(args));
        String[] all = line.toArray(String[]::new);
        assertTrue(RightsCommand.asked(all));
        assertFalse(DeployCommand.asked(all) || LoadCommand.asked(all));
        int code = RightsCommand.run(all, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true,
                StandardCharsets.UTF_8));
        return new Answer(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    @BeforeEach
    void aModelInAFolder() throws IOException {
        model = Files.createDirectory(dir.resolve("model")).toString();
        Files.writeString(dir.resolve("model/trades.pure"), """
                ###Lakehouse
                Ingest desk::Trades Delta<CSV> writeMode=AppendOnly [ TRADES( ID: Varchar(20)[1], QTY: BigInt ); ]
                Deployment desk::OnServer { deploys: [ desk::Trades ]; history: desk::Server; }
                Deployment desk::OnFile { deploys: [ desk::Trades ]; history: desk::File; }

                ###Relational
                Database desk::DB ( )

                ###Connection
                RelationalDatabaseConnection desk::Server { store: desk::DB; type: Postgres;
                  specification: Static { name: 'lake'; host: 'nowhere.invalid'; port: 5432; }; auth: Test; }
                RelationalDatabaseConnection desk::File { store: desk::DB; type: DuckDB;
                  specification: DuckDB { path: '%s'; }; auth: Test; }
                """.formatted(dir.resolve("desk.duckdb")));
    }

    @Test
    void theListsArePrintedAndNoDatabaseIsAsked() {
        Answer answer = rights("--model", model, "--deployment", "desk::OnServer");
        assertEquals(RightsCommand.LISTED, answer.code(), answer.err());
        assertEquals("", answer.err());
        assertTrue(answer.out().startsWith("-- The rights that the accounts of desk::OnServer need on the Postgres database lake."),
                answer.out());
        assertTrue(answer.out().contains("\nGRANT SELECT, INSERT ON public.trades TO <loads desk::Trades>;  -- what it lands\n"),
                answer.out());

        Answer file = rights("--deployment", "desk::OnFile", "--model", model);
        assertEquals(RightsCommand.LISTED, file.code(), file.err());
        assertEquals("-- DuckDB has no accounts: whoever may open its file may deploy, load and read, and there is no right to give.\n",
                file.out());
        assertFalse(Files.exists(dir.resolve("desk.duckdb")));
    }

    @Test
    void whatItDoesNotUnderstandIsRefused() {
        for (List<String> line : List.of(List.of("--model", model), List.of("--deployment", "desk::OnServer"), List.of("--model",
                model, "--deployment", "desk::OnServer", "--ingest", "desk::Trades"), List.of("--model"))) {
            Answer answer = rights(line.toArray(String[]::new));
            assertEquals(RightsCommand.NOT_UNDERSTOOD, answer.code(), line.toString());
            assertTrue(answer.err().startsWith("ERROR: ") && answer.err().contains("rights")
                    && answer.err().contains("(legend-lite rights --help)") || line.size() == 1, answer.err());
            assertEquals("", answer.out());
        }
        Answer missing = rights("--model", model, "--deployment", "desk::Off");
        assertEquals(RightsCommand.REFUSED, missing.code());
        assertEquals("ERROR: the model declares no Deployment desk::Off\n", missing.err().replace("\r\n", "\n"));
        Answer help = rights("--help");
        assertEquals(RightsCommand.LISTED, help.code());
        assertTrue(help.out().startsWith("legend-lite rights --model"), help.out());
    }
}
