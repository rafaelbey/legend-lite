// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.duckdb.DuckDatabase;
import com.legend.duckdb.DuckException;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A DATABASE FILE KEPT OPEN ACROSS REQUESTS (the serving path's D27, ruled 2026-12-13: "a file kept open across
 * requests, closed when idle, opened read-only where lite only reads"): {@link Keeper}'s files, through the sessions the
 * product opens on a declared DuckDB file by its URL ({@code Sessions.open}). Each test lets the kept files go at its
 * end ({@code Sessions.releaseKeptFiles}), so its folder can be deleted (a file held open cannot be, on Windows).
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

    private static Sessions.Session reading(Path f) {
        return Sessions.open(url(f), DuckDbConnector.INSTANCE, null, false, java.util.List.of());
    }

    private static Sessions.Session writing(Path f) {
        return Sessions.open(url(f), DuckDbConnector.INSTANCE, null, true, java.util.List.of());
    }

    private static long count(Sessions.Session s) {
        return Long.parseLong(on(s).texts("SELECT count(*) FROM T").get(0).get(0));
    }

    /** The mode the session's database was opened in, as DuckDB says it: {@code read_only} or {@code read_write}. */
    private static String mode(Sessions.Session s) {
        return on(s).texts("SELECT current_setting('access_mode')").get(0).get(0);
    }

    /** Whether an opening in no mode of the kept file's (DuckDB's default) is refused: the file is held. */
    private static boolean held(Path f) {
        DuckDbSessions.library();
        try (DuckDatabase d = DuckDatabase.file(f.toString(), java.util.Map.of())) {
            return false;
        } catch (DuckException refused) {
            assertTrue(String.valueOf(refused.getMessage()).contains("different configuration"), refused.getMessage());
            return true;
        }
    }

    @Test
    void aFileReadIsKeptOpenReadOnlyAfterItsSessionCloses_andLetGoWhenReleased() throws Exception {
        Path f = file("kept.duckdb");
        Sessions.Session session = reading(f);
        assertEquals(1000, count(session));
        assertEquals("read_only", mode(session), "a session that only reads opens the file read-only");
        session.close();
        assertTrue(Sessions.closed(session), "the session's own connection closes with it");
        assertTrue(held(f), "the file is held after its session closed: kept for the next");
        Sessions.releaseKeptFiles();
        assertFalse(held(f), "released: the file is free");
    }

    @Test
    void aWriteWaitsUntilNoSessionReadsTheFile_thenTakesItReadWrite_andReadsJoinIt() throws Exception {
        Path f = file("written.duckdb");
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Sessions.Session read = reading(f);
            Future<Sessions.Session> write = other.submit(() -> writing(f));
            assertThrows(TimeoutException.class, () -> write.get(300, TimeUnit.MILLISECONDS),
                    "a write waits while a session reads the file read-only");
            read.close();
            try (Sessions.Session w = write.get(10, TimeUnit.SECONDS)) {
                assertEquals("read_write", mode(w));
                on(w).execute("INSERT INTO T VALUES (1000)");
                // a read while the holder is read-write joins it
                try (Sessions.Session r = reading(f)) {
                    assertEquals("read_write", mode(r));
                    assertEquals(1001, count(r));
                }
            }
        } finally {
            other.shutdownNow();
        }
        // read again, no session open: the file opened again read-only, the write's row in it, and another program
        // may read it again (the round 9 audit's should-fix 1)
        try (Sessions.Session r = reading(f)) {
            assertEquals("read_only", mode(r));
            assertEquals(1001, count(r));
        }
    }

    /** The sessions on a file take their places in the order they asked (exec.Wait): a read that comes while a write
     *  waits for the file's read-only sessions is served after the write, on its read-write holder, never ahead of it
     *  on the read-only one, so a write is not passed by reads for ever. */
    @Test
    void aReadThatComesWhileAWriteWaitsIsServedAfterIt() throws Exception {
        Path f = file("ordered.duckdb");
        ExecutorService others = Executors.newFixedThreadPool(2);
        try {
            Sessions.Session first = reading(f);
            Future<Sessions.Session> write = others.submit(() -> writing(f));
            assertThrows(TimeoutException.class, () -> write.get(300, TimeUnit.MILLISECONDS),
                    "the write waits for the read");
            Future<Sessions.Session> late = others.submit(() -> reading(f));
            assertThrows(TimeoutException.class, () -> late.get(300, TimeUnit.MILLISECONDS),
                    "a read that comes while a write waits is not served ahead of it");
            first.close();
            try (Sessions.Session w = write.get(10, TimeUnit.SECONDS);
                    Sessions.Session r = late.get(10, TimeUnit.SECONDS)) {
                assertEquals("read_write", mode(w));
                assertEquals("read_write", mode(r), "served after the write, on its holder");
            }
        } finally {
            others.shutdownNow();
        }
    }

    /** A read waiting behind a waiting write, its request's control set before its run enters (ProductRun opens the
     *  answer's session so: {@code RunScope.serving}), is stopped with its request (the round 9 audit's must-fix 1). */
    @Test
    void aReadWaitingBeforeItsRunEntersIsStoppedWithItsRequest() throws Exception {
        Path f = file("served.duckdb");
        com.legend.base.RunControl control = new com.legend.base.RunControl();
        CompletableFuture<Throwable> write;
        try (Sessions.Session read = reading(f)) {
            write = CompletableFuture.supplyAsync(() -> {
                try (Sessions.Session w = writing(f)) {
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Thread.sleep(200);
            assertFalse(write.isDone(), "the write waits for the read");
            CompletableFuture<Throwable> waiting = CompletableFuture.supplyAsync(() -> {
                try (var serving = com.legend.base.RunScope.serving(control); Sessions.Session r = reading(f)) {
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Thread.sleep(200);
            assertFalse(waiting.isDone(), "the read waits behind the write");
            control.stop(com.legend.base.RunControl.Reason.DEADLINE);
            Throwable stopped = waiting.get(10, TimeUnit.SECONDS);
            assertTrue(stopped instanceof com.legend.base.RunControl.Stopped s
                    && s.reason() == com.legend.base.RunControl.Reason.DEADLINE, String.valueOf(stopped));
            assertFalse(write.isDone(), "the write still waits for the read");
        }
        assertNull(write.get(10, TimeUnit.SECONDS), "the write takes the file once the read closed");
    }

    @Test
    void aWriteWaitingForTheFileIsStoppedWithItsRun() throws Exception {
        Path f = file("stopped.duckdb");
        com.legend.base.RunControl control = new com.legend.base.RunControl();
        try (Sessions.Session read = reading(f)) {
            CompletableFuture<Throwable> waiting = CompletableFuture.supplyAsync(() -> {
                try (var run = com.legend.base.RunScope.enter(java.util.UUID.randomUUID(), control);
                        Sessions.Session w = writing(f)) {
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Thread.sleep(200);
            assertFalse(waiting.isDone(), "the write waits for the read");
            control.stop(com.legend.base.RunControl.Reason.DEADLINE);
            Throwable stopped = waiting.get(10, TimeUnit.SECONDS);
            assertTrue(stopped instanceof com.legend.base.RunControl.Stopped s
                    && s.reason() == com.legend.base.RunControl.Reason.DEADLINE, String.valueOf(stopped));
            assertEquals(1000, count(read), "the read goes on");
        }
    }

    @Test
    void aReadOfAFileThatIsNotThereIsRefused_andMakesNone() {
        Path missing = dir.resolve("missing.duckdb");
        RuntimeException refused = assertThrows(RuntimeException.class, () -> reading(missing).close());
        assertTrue(String.valueOf(refused.getMessage()).contains("does not exist"), refused.getMessage());
        assertFalse(Files.exists(missing), "a read makes no file (it did when a read opened the file read-write)");
    }

    /** Overlapping short reads on one file each answer, the file held throughout. HOMEWORK.md 15 (c) saw about 1 to 5
     *  in 100 refused through the server when the file was opened once a request; the driver alone never refused
     *  (probes/AttachRace.java), so this asks the keeper's own counting under overlap, not that refusal. */
    @Test
    void overlappingShortReadsEachAnswer() throws Exception {
        Path f = file("overlap.duckdb");
        ExecutorService readers = Executors.newFixedThreadPool(4);
        try {
            List<Future<Long>> answers = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                answers.add(readers.submit(() -> {
                    try (Sessions.Session s = reading(f)) {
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
        assertTrue(held(f), "held after the last read closed");
    }
}
