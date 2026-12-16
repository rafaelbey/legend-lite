// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE SERVER'S JAR, STARTED FROM THE FOLDER IT SHIPS IN, READS DUCKDB WITH NO LIBRARY NAMED (the serving path's D18:
 * the server's jar ships with DuckDB's C library beside it; the audit of PR #316, 2026-12-15, found that no rule put
 * it there and no test started the jar). {@code //core:server_folder} is that folder. The jar is started as a user
 * starts it, {@code java -jar}, with no {@code --duckdb-library} and no property naming the library, and is asked a
 * query on an in-memory DuckDB database made from the project's own rows: answered, so the server found the library
 * beside its jar ({@code DuckDbConnector.besideTheJar}).
 */
final class ServerFolderDuckDbTest {

    private static final String MODEL = """
            Class folder::Party { id: Integer[1]; name: String[1]; }
            ###Relational
            Database folder::PartyDB ( Schema PARTY ( Table PARTY (ID INTEGER PRIMARY KEY, NAME VARCHAR(200)) ) )
            ###Mapping
            Mapping folder::PartyMapping
            (
              *folder::Party: Relational
              {
                ~primaryKey ([folder::PartyDB] PARTY.PARTY.ID)
                ~mainTable [folder::PartyDB] PARTY.PARTY
                id: [folder::PartyDB] PARTY.PARTY.ID,
                name: [folder::PartyDB] PARTY.PARTY.NAME
              }
            )
            ###Connection
            RelationalDatabaseConnection folder::Conn { store: folder::PartyDB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime folder::RT { mappings: [ folder::PartyMapping ]; connections: [ folder::PartyDB: [ db: folder::Conn ] ]; }
            ###Data
            Data folder::PartyData
            {
              Relational
              #{
                PARTY.PARTY:
                  'ID,NAME\\n1,Meridian Capital\\n2,Halberd Securities\\n';
              }#
            }
            """;

    /** Far above one query, far below a test's patience. (The server's start has no bound of the test's own: a read
     *  of its output ends when it says its port or when it ends, and the test target's timeout bounds the rest.) */
    private static final Duration BOUND = Duration.ofSeconds(120);

    private static final Pattern STARTED = Pattern.compile("Legend HTTP server started on port (\\d+)");

    @Test
    void theJarStartedFromItsFolderReadsDuckDb_withNoLibraryNamed() throws Exception {
        Path jar = com.legend.testing.Runfile.property("core.server.folder.jar").toAbsolutePath();
        Path library = jar.resolveSibling(com.legend.duckdb.DuckLibrary.resourceName());
        assertTrue(Files.isRegularFile(library), "DuckDB's library is beside the jar under its platform's name: "
                + library);
        Path launcher = Path.of(System.getProperty("java.home"), "bin", "java");
        // port 0: any free port, which the server says as it starts; no flag and no property names the library
        ProcessBuilder command = new ProcessBuilder(launcher.toString(), "-jar", jar.toString(), "0");
        command.redirectErrorStream(true);
        Process server = command.start();
        StringBuilder said = new StringBuilder();
        BufferedReader out = server.inputReader(java.nio.charset.StandardCharsets.UTF_8);
        Thread drain = null;
        try {
            int port = -1;
            for (String line = out.readLine(); line != null; line = out.readLine()) {
                said.append(line).append('\n');
                Matcher m = STARTED.matcher(line);
                if (m.find()) {
                    port = Integer.parseInt(m.group(1));
                    break;
                }
            }
            assertTrue(port > 0, "the server ended before it started:\n" + said);
            // what it says from here on is read and dropped, so a full pipe never holds it
            drain = new Thread(() -> {
                try {
                    while (out.readLine() != null) {
                        Thread.onSpinWait();
                    }
                } catch (java.io.IOException closed) {
                    // the server stopped: nothing more to read
                }
            }, "server-output");
            drain.setDaemon(true);
            drain.start();
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("model", MODEL);
            request.put("query", Json.parse(com.legend.door.Parse.lambdaJson(
                    "|folder::Party.all()->project(~[name: p|$p.name])->sort(~name->ascending())", false)));
            request.put("runtime", "folder::RT");
            request.put("format", "json");
            try (HttpClient client = HttpClient.newHttpClient()) {
                HttpResponse<String> answer = client.send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + LiteV1Planning.API + "query/run"))
                        .timeout(BOUND)
                        .POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(request))).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, answer.statusCode(), answer.body() + "\n" + said);
                assertTrue(answer.body().contains("Halberd Securities") && answer.body().contains("Meridian Capital"),
                        answer.body());
            }
        } finally {
            // the server first, so its output ends and the thread reading it does: closing the reader while that
            // thread waits in a read would wait on it for ever
            server.destroy();
            if (!server.waitFor(30, TimeUnit.SECONDS)) {
                server.destroyForcibly();
                server.waitFor(30, TimeUnit.SECONDS);
            }
            if (drain != null) {
                drain.join(TimeUnit.SECONDS.toMillis(30));
            }
            out.close();
        }
    }
}
