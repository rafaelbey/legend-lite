// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One DuckDB file and many requests, through the process's one pool: all of them on it at once, and nothing one
 *  leaves on its connection reaching the next. Two writes that clash: {@link DuckDbClashedWritesTest}. */
class SharedDuckDbFilesTest {

    @TempDir
    Path dir;

    private ConnectionPool was;
    private ConnectionPool pool;
    private final ExecutorService others = Executors.newCachedThreadPool();

    /** Idle after a millisecond; its evictor runs only where the test runs it. */
    @BeforeEach
    void pooled() {
        pool = new ConnectionPool(new ConnectionPool.Settings(100, Duration.ofMillis(1), Duration.ofMinutes(30),
                Duration.ZERO, 64));
        was = ConnectionPool.use(pool);
    }

    @AfterEach
    void poolBack() {
        others.shutdownNow();
        Sessions.releaseKeptFiles();
        pool.close();
        ConnectionPool.use(was);
    }

    private Path file(String name) {
        Path f = dir.resolve(name);
        try (Sessions.Session c = com.legend.testbackend.TestBackends.platformFileSession(f)) {
            on(c).execute("CREATE TABLE T AS SELECT range AS N FROM range(1000)");
        }
        return f;
    }

    private static Fixture on(Sessions.Session s) {
        return Fixture.on(s, DatabaseType.DuckDB);
    }

    private static Sessions.Session open(Path f, boolean writes) {
        return Sessions.open(new Sessions.Opening.Url(f.toString()), DuckDbConnector.INSTANCE, null, writes, List.of());
    }

    private static String one(Sessions.Session s, String sql) {
        return on(s).texts(sql).get(0).get(0);
    }

    private int open(Path f) {
        return pool.open(Sessions.KEPT_FILES, f.toString());
    }

    @Test
    void readsOfOneFileRunAtOnce_onOneOpenFile() throws Exception {
        Path f = file("shared.duckdb");
        CyclicBarrier allIn = new CyclicBarrier(8);
        List<Future<String>> reads = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            reads.add(others.submit(() -> {
                try (Sessions.Session s = open(f, false)) {
                    allIn.await(10, TimeUnit.SECONDS);   // passed only once all eight hold a session on the file
                    return one(s, "SELECT count(*) FROM T");
                }
            }));
        }
        for (Future<String> r : reads) {
            assertEquals("1000", r.get(20, TimeUnit.SECONDS));
        }
        assertEquals(1, open(f), "the file is open once");
    }

    @Test
    void aReadRunsBesideAWrite_andReadsWhatIsCommitted() {
        Path f = file("beside.duckdb");
        try (Sessions.Session write = open(f, true); Sessions.Session read = open(f, false)) {
            on(write).execute("BEGIN");
            on(write).execute("DELETE FROM T");
            assertEquals("1000", one(read, "SELECT count(*) FROM T"), "not the write's own rows before it commits");
            on(write).execute("COMMIT");
            assertEquals("0", one(read, "SELECT count(*) FROM T"));
        }
    }

    @Test
    void aRequestGoesOnWhenThePoolLetsGoOfItsFile() {
        Path f = file("used.duckdb");
        try (Sessions.Session s = open(f, false)) {
            Sessions.releaseKeptFiles();
            assertEquals(0, open(f));
            assertEquals("1000", one(s, "SELECT count(*) FROM T"));
            try (Sessions.Session next = open(f, true)) {
                on(next).execute("DELETE FROM T");
                assertEquals("0", one(s, "SELECT count(*) FROM T"), "both on the one open file");
            }
        }
    }

    @Test
    void writesOfDifferentRowsRunAtOnce() {
        Path f = file("writes.duckdb");
        try (Sessions.Session one = open(f, true); Sessions.Session two = open(f, true)) {
            on(one).execute("BEGIN");
            on(two).execute("BEGIN");
            on(one).execute("UPDATE T SET N = -1 WHERE N = 1");
            on(two).execute("UPDATE T SET N = -2 WHERE N = 2");
            on(two).execute("COMMIT");
            on(one).execute("COMMIT");
            assertEquals("-3", one(one, "SELECT sum(N) FROM T WHERE N < 0"));
        }
    }

    @Test
    void nothingOnOneRequestsConnectionReachesTheNext() {
        Path f = file("own.duckdb");
        try (Sessions.Session s = open(f, false)) {
            on(s).execute("SET VARIABLE v = 7");
            on(s).execute("CREATE TEMP TABLE mine AS SELECT 1 AS X");
            assertEquals("7", one(s, "SELECT getvariable('v')"));
        }
        try (Sessions.Session s = open(f, false)) {
            assertNull(one(s, "SELECT getvariable('v')"));
            assertThrows(RuntimeException.class, () -> one(s, "SELECT X FROM mine"));
        }
    }

    /** Reads, and writes that add rows, on two files from sixteen threads, the evictor closing whatever is idle for
     *  a millisecond all the while: no request is refused, no write is lost, and no read sees half of one. */
    @Test
    void readsWritesAndTheEvictorAtOnce() throws Exception {
        Path[] files = {file("a.duckdb"), file("b.duckdb")};
        for (Path f : files) {
            try (Sessions.Session s = open(f, true)) {
                on(s).execute("CREATE TABLE L (N BIGINT)");
                on(s).execute("CREATE TABLE R (N BIGINT)");
            }
        }
        AtomicLong[] written = {new AtomicLong(), new AtomicLong()};
        AtomicLong reads = new AtomicLong();
        ConcurrentLinkedQueue<Throwable> failed = new ConcurrentLinkedQueue<>();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        List<Future<?>> all = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            all.add(others.submit(() -> {
                while (System.nanoTime() < end) {
                    int which = ThreadLocalRandom.current().nextInt(2);
                    boolean writes = ThreadLocalRandom.current().nextInt(10) == 0;
                    try (Sessions.Session s = open(files[which], writes)) {
                        if (writes) {
                            on(s).execute("BEGIN");
                            on(s).execute("INSERT INTO L VALUES (1)");
                            on(s).execute("INSERT INTO R VALUES (1)");
                            on(s).execute("COMMIT");
                            written[which].incrementAndGet();
                        } else {
                            assertEquals("0", one(s, "SELECT (SELECT count(*) FROM L) - (SELECT count(*) FROM R)"));
                            reads.incrementAndGet();
                        }
                    } catch (Throwable t) {
                        failed.add(t);
                    }
                }
            }));
        }
        while (System.nanoTime() < end) {
            pool.evict();
            Thread.sleep(2);
        }
        for (Future<?> f : all) {
            f.get(30, TimeUnit.SECONDS);
        }
        assertEquals(List.of(), failed.stream().map(String::valueOf).distinct().toList());
        for (int i = 0; i < 2; i++) {
            try (Sessions.Session s = open(files[i], false)) {
                assertEquals(String.valueOf(written[i].get()), one(s, "SELECT count(*) FROM L"), "every write is there");
            }
        }
        assertTrue(reads.get() > 100 && written[0].get() > 10, reads + " reads, " + written[0] + " writes");
    }
}
