// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A DATABASE FILE KEPT OPEN ACROSS REQUESTS (the serving path's D27, ruled 2026-12-13: "a file kept open across
 * requests, closed when idle"), through the sessions the product opens on a declared DuckDB file by its URL
 * ({@code Sessions.open}): the file open once, read-write, in the process's pool, each request's session a connection of
 * its own on it. Many at once: {@link SharedDuckDbFilesTest}. Each test lets the kept files go at its end
 * ({@code Sessions.releaseKeptFiles}), so its folder can be deleted (a file held open cannot be, on Windows).
 */
class KeptDuckDbFilesTest {

    @TempDir
    Path dir;

    @AfterEach
    void letGo() {
        Sessions.releaseKeptFiles();
    }

    /** A DuckDB file of {@code T(N)}, 1,000 rows, made and closed before any session opens it. */
    private Path file(String name) {
        Path f = dir.resolve(name);
        try (Sessions.Session c = com.legend.testbackend.TestBackends.platformFileSession(f)) {
            Fixture.on(c).execute("CREATE TABLE T AS SELECT range AS N FROM range(1000)");
        }
        return f;
    }

    /** The file by its path: DuckDB is read through its C library, by no JDBC URL (the serving path's phase 6). */
    private static Sessions.Opening.Url url(Path f) {
        return new Sessions.Opening.Url(f.toString());
    }

    /** The test's own statements on {@code s}, sent through the session's statements. */
    private static Fixture on(Sessions.Session s) {
        return Fixture.on(s, DatabaseType.DuckDB);
    }

    /** A request's session on the file {@code f}. */
    private static Sessions.Session open(Path f) {
        return open(f, java.util.List.of());
    }

    /** The session of a request that writes the file {@code f}. */
    private static Sessions.Session write(Path f) {
        return Sessions.open(url(f), DuckDbConnector.INSTANCE, null, true, List.of());
    }

    /** A request's session on the file {@code f}, its target's session statements {@code session}. */
    private static Sessions.Session open(Path f, List<String> session) {
        return Sessions.open(url(f), DuckDbConnector.INSTANCE, null, false,
                com.legend.executionplan.PlannedSql.allFromPlan(session));
    }

    private static long count(Sessions.Session s) {
        return Long.parseLong(on(s).texts("SELECT count(*) FROM T").get(0).get(0));
    }

    /** The mode the session's database was opened in, as DuckDB says it: {@code automatic} (its default, which opens
     *  read-write), {@code read_only} or {@code read_write}. */
    private static String mode(Sessions.Session s) {
        return on(s).texts("SELECT current_setting('access_mode')").get(0).get(0);
    }

    /** How many times the pool holds the file {@code f} open. */
    private static int kept(Path f) {
        return ConnectionPool.inUse().open(Sessions.KEPT_FILES, f.toString());
    }

    @Test
    void aFileIsKeptOpenReadWriteAfterItsRequestEnds_andLetGoWhenReleased() {
        Path f = file("kept.duckdb");
        try (Sessions.Session session = open(f)) {
            assertEquals(1000, count(session));
            assertEquals("automatic", mode(session),
                    "opened in DuckDB's default mode, read-write: never read-only (a write in it: the next test)");
        }
        assertEquals(1, kept(f), "the file is open after its request ended: kept for the next");
        try (Sessions.Session again = open(f)) {
            assertEquals(1000, count(again));
        }
        assertEquals(1, kept(f), "open once");
        Sessions.releaseKeptFiles();
        assertEquals(0, kept(f), "released: the file is free");
    }

    /** A second request is on the file beside the first, and reads what the first committed. */
    @Test
    void aSecondRequestOnAFileDoesNotWaitForTheFirst_andSeesItsWrite() {
        Path f = file("written.duckdb");
        try (Sessions.Session first = write(f); Sessions.Session second = open(f)) {
            on(first).execute("INSERT INTO T VALUES (1000)");
            assertEquals(1001, count(second), "the first's row in it");
        }
        Sessions.releaseKeptFiles();
        try (Sessions.Session s = open(f)) {
            assertEquals(1001, count(s), "written to the file: there when it is opened again");
        }
    }

    /** A session that reads is refused a change to the file, though the file is open to write; what else a read may send
     *  is its own: a setting, a temporary table, a pivot's keys, a function DuckDB loads as it is first used. */
    @Test
    void aSessionThatReadsCannotChangeTheFile() {
        Path f = file("locked.duckdb");
        try (Sessions.Session s = open(f)) {
            for (String change : List.of("DELETE FROM T", "DROP TABLE T", "CREATE VIEW V AS FROM T")) {
                com.legend.error.DataError refused = assertThrows(com.legend.error.DataError.class,
                        () -> on(s).execute(change));
                assertTrue(refused.getMessage().contains("read-only mode"), refused.getMessage());
            }
            on(s).execute("SET TimeZone = 'America/New_York'");
            on(s).execute("CREATE TEMP TABLE MINE AS SELECT N, N % 2 AS ODD FROM T");
            assertEquals("500", on(s).texts("SELECT count(*) FROM MINE WHERE ODD = 1").get(0).get(0));
            on(s).execute("PIVOT MINE ON ODD USING count(*)");
            assertEquals("[[8, 2]]", on(s).texts("SELECT hour(TIMESTAMPTZ '2026-01-01 13:00:00+00'),"
                    + " json_extract('{\"a\": 2}', '$.a')").toString());
            assertEquals(1000, count(s));
        }
    }

    /** One open file, whatever the target's session statements (the key is the file alone). */
    @Test
    void oneOpenFile_whateverTheTargetsSessionStatements() {
        Path f = file("one.duckdb");
        try (Sessions.Session first = open(f, List.of("SET threads = 2"));
                Sessions.Session other = open(f, List.of("SET threads = 3"))) {
            assertEquals(1000, count(first));
            assertEquals(1000, count(other));
            assertEquals(1, kept(f));
        }
    }

    /** A file this process may not write is opened read-only, as it is opened, and read (opened read-write, DuckDB
     *  refuses it: "Permission denied"). */
    @Test
    void aFileThatMayNotBeWrittenIsOpenedReadOnly_andRead() {
        Path f = file("read-only.duckdb");
        assertTrue(f.toFile().setReadOnly());
        try {
            try (Sessions.Session s = open(f)) {
                assertEquals(1000, count(s));
                assertEquals("read_only", mode(s));
            }
            assertEquals(1, kept(f));
        } finally {
            Sessions.releaseKeptFiles();
            assertTrue(f.toFile().setWritable(true));
        }
    }

    @Test
    void aFileThatIsNotThereIsRefused_andMakesNone() {
        Path missing = dir.resolve("missing.duckdb");
        RuntimeException refused = assertThrows(RuntimeException.class, () -> open(missing).close());
        assertTrue(String.valueOf(refused.getMessage()).contains("does not exist"), refused.getMessage());
        assertFalse(Files.exists(missing), "no file made (read-write, DuckDB would make one)");
        assertEquals(0, kept(missing));
    }

    /** Overlapping short requests on one file each answer, the file held open throughout. HOMEWORK.md 15 (c)
     *  saw about 1 to 5 in 100 refused through the server when the file was opened once a request; the driver alone
     *  never refused (probes/AttachRace.java), so this asks the pool under overlap, not that refusal. */
    @Test
    void overlappingShortRequestsEachAnswer() throws Exception {
        Path f = file("overlap.duckdb");
        ExecutorService readers = Executors.newFixedThreadPool(4);
        try {
            List<Future<Long>> answers = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                answers.add(readers.submit(() -> {
                    try (Sessions.Session s = open(f)) {
                        return count(s);
                    }
                }));
            }
            for (Future<Long> a : answers) {
                assertEquals(1000L, a.get(30, TimeUnit.SECONDS));
            }
        } finally {
            readers.shutdownNow();
        }
        assertEquals(1, kept(f), "open once, after the last request");
    }
}
