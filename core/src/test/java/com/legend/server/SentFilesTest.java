// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.caller.Caller;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.DataStores;
import com.legend.planner.DeploymentCommand;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How long the server keeps a file sent for a load, and whose it is. */
class SentFilesTest {

    private static final Caller ALICE = Caller.unproven("alice@A.TEST", "it was not handed on");
    private static final Caller HER_NAMESAKE = Caller.unproven("alice@B.TEST", "it was not handed on");

    private static String keep(SentFiles files, Caller who, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        String digest = HexFormat.of().formatHex(DataStores.sha256().digest(bytes));
        assertTrue(files.keep(who, digest, new ByteArrayInputStream(bytes)));
        return digest;
    }

    private static DeploymentCommand load(String digest) {
        return new DeploymentCommand.Load("t::I", Map.of("D", List.of(new DeploymentCommand.DatasetFile.Handed(
                new DataRef(DataRef.Namespace.HOST, "d.csv", digest, 1, DataRef.Csv.DEFAULT)))), Map.of(), Set.of(), null, null);
    }

    @Test
    void aFileIsItsSendersUntilItsRunEnds() throws Exception {
        SentFiles files = new SentFiles(Duration.ofHours(1));
        String one = keep(files, ALICE, "one");
        assertThrows(LiteV1Api.MalformedRequest.class, () -> files.take(HER_NAMESAKE, load(one)));
        Path at;
        try (SentFiles.Taken taken = files.take(ALICE, load(one))) {
            at = taken.files().get(one);
            assertEquals("one", Files.readString(at));
            // sent again while the first is read: another copy, for another run
            assertEquals(one, keep(files, ALICE, "one"));
            assertEquals("one", Files.readString(at));
        }
        assertFalse(Files.exists(at), "the run has ended");
        try (SentFiles.Taken taken = files.take(ALICE, load(one))) {
            assertNotEquals(at, taken.files().get(one));
        }
        String last = "sent after " + at;
        keep(files, ALICE, last);
        assertEquals(1, holding(at.getParent(), last));
        files.close();
        assertEquals(0, holding(at.getParent(), last), "nothing outlives the server");
    }

    /** The server is sent a file's bytes, so a load that says a page sends it otherwise is refused. */
    @Test
    void aFileThatAPageSendsItsDatabaseItselfIsRefusedByName() {
        DeploymentCommand load = new DeploymentCommand.Load("t::I", Map.of("D", List.of(new DeploymentCommand.DatasetFile.AsText(
                new DataRef(DataRef.Namespace.HOST, "d.csv", "a".repeat(64), 1, DataRef.Csv.DEFAULT),
                "0f8fad5b-d9cb-469f-a165-70867728950e", null))), Map.of(), Set.of(), null, null);
        assertEquals("the file d.csv of D names a folder, which one that a page sends its database itself does: this server is"
                + " sent its bytes", assertThrows(LiteV1Api.MalformedRequest.class, () -> new SentFiles(Duration.ofHours(1)).take(
                        ALICE, load)).getMessage());
    }

    /** With no other sent, and none asked for. */
    @Test
    void aFileNoRunTakesIsGoneByItself() throws Exception {
        SentFiles files = new SentFiles(Duration.ofMillis(300));
        Path temporary = Files.createTempFile("its-folder", null);
        Files.delete(temporary);
        String text = "kept for a moment, beside " + temporary;
        String digest = keep(files, ALICE, text);
        for (int i = 0; i < 400 && holding(temporary.getParent(), text) > 0; i++) {
            Thread.sleep(25);
        }
        assertEquals(0, holding(temporary.getParent(), text));
        assertThrows(LiteV1Api.MalformedRequest.class, () -> files.take(ALICE, load(digest)));
        // past its time and not deleted yet, it is refused as well
        SentFiles atOnce = new SentFiles(Duration.ofMillis(-1));
        assertThrows(LiteV1Api.MalformedRequest.class, () -> atOnce.take(ALICE, load(keep(atOnce, ALICE, "one"))));
        atOnce.close();
    }

    private static int holding(Path folder, String text) throws IOException {
        int found = 0;
        try (DirectoryStream<Path> each = Files.newDirectoryStream(folder, "legend-lite-sent*")) {
            for (Path file : each) {
                found += Files.readString(file).equals(text) ? 1 : 0;
            }
        }
        return found;
    }
}
