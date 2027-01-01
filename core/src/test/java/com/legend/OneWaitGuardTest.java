// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend;

import com.legend.testing.SourceFiles;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ONE PLACE THAT WAITS, HELD (the serving path's end-to-end design, docs/designs/2026-12-14-serving-path-end-to-end.md,
 * "One place that waits"; its plan's phase 2.2): a request's wait for a thing it shares with other requests is a call of
 * {@code exec.Wait}, which reads the run's control while it waits and ends one of four ways. Until this guard a wait
 * was found one at a time, by an audit, after it had hung a request no deadline stopped (PR #276's audits, rounds 9
 * to 12: the kept session's {@code lock()}, the catalog's, a kept file's holder, the keyed store's build).
 *
 * <p>The measure: every source file of exec, the server and its transport, comments stripped, read for the spellings
 * of a blocking primitive ({@link #PRIMITIVES}: a synchronizer's type, a call that parks the thread, a monitor, and a
 * call of another package that waits inside it). A file that spells one has a row of {@link #REGISTER} naming exactly
 * which, with what bounds it: {@code exec/Wait.java} is the one that waits for a shared thing, and every other row
 * says what its own is (a critical section and what it calls, a thread of the server's own idling, or a request's
 * wait that nothing bounds yet, which its row says in capitals). A spelling in a file with no row, a row's file
 * spelling another primitive, and a row whose file no longer spells what it names each fail.
 *
 * <p>Its limits, said: it reads spellings, not bytecode, so a blocking call it does not name is not seen (a
 * {@code Future.get()} is caught by the type's name in the file, a queue's {@code put} likewise; a call into another
 * package that waits there is seen only where its name is a spelling here, as the keyed store's build is since the
 * audit of PR #305); and it does not prove a critical section short, which its row's reason says and its reviewer
 * reads. A statement the database is working on is not a wait of this kind: the run's cancel bounds it
 * ({@code base.RunControl}). An open is bounded only where its connector says so: PostgreSQL's by its login timeout
 * (10 s, since keeping); no other connector sets one yet, so another database that never answers its open holds the
 * request.
 */
@Tag("census")
class OneWaitGuardTest {

    /** The source roots read: core's product sources (declared to this test as the census's are). */
    private static final String ROOT = "core/src";

    /** Which of the root's files are measured: exec, the server and its transport (the server's packages hold the
     *  transport's module too), in every source set that carries one. */
    private static boolean measured(String path) {
        return path.startsWith("core/src/main/") && path.endsWith(".java")
                && (path.contains("/com/legend/exec/") || path.contains("/com/legend/server/"));
    }

    /** The spellings of a blocking primitive, each with the name a row calls it by. */
    private static final Map<String, Pattern> PRIMITIVES = primitives();

    private static Map<String, Pattern> primitives() {
        Map<String, Pattern> p = new LinkedHashMap<>();
        // a monitor: entered by waiting for whoever holds it, with no bound
        p.put("synchronized", Pattern.compile("\\bsynchronized\\b"));
        // the synchronizers, by type: a file that names one can wait on it (a lock's lock(), a condition's await, a
        // future's get(), a queue's take() or put(), a latch's await)
        for (String type : List.of("ReentrantLock", "ReentrantReadWriteLock", "StampedLock", "Condition", "LockSupport",
                "Semaphore", "CountDownLatch", "CyclicBarrier", "Phaser", "Exchanger", "BlockingQueue", "BlockingDeque",
                "LinkedBlockingQueue", "LinkedBlockingDeque", "ArrayBlockingQueue", "SynchronousQueue",
                "LinkedTransferQueue", "PriorityBlockingQueue", "DelayQueue", "Future", "CompletableFuture",
                "FutureTask", "ForkJoinTask")) {
            p.put(type, Pattern.compile("\\b" + type + "\\b"));
        }
        // the calls that park the calling thread whatever they are called on
        p.put("Thread.sleep", Pattern.compile("\\bThread\\s*\\.\\s*sleep\\s*\\("));
        p.put("wait()", Pattern.compile("\\.\\s*wait\\s*\\("));
        p.put("join()", Pattern.compile("(?<!String)\\s*\\.\\s*join\\s*\\("));
        p.put("await", Pattern.compile("\\.\\s*await\\w*\\s*\\("));
        p.put("lock()", Pattern.compile("\\.\\s*(lock|lockInterruptibly|tryLock)\\s*\\("));
        p.put("acquire()", Pattern.compile("\\.\\s*(acquire|acquireUninterruptibly|tryAcquire)\\s*\\("));
        p.put("invokeAll()", Pattern.compile("\\.\\s*(invokeAll|invokeAny)\\s*\\("));
        // 2026-12-15, the audit of PR #305, must-fix 1: a call of another package that waits inside it. The keyed
        // store's slow open (cache.HandleStore) made a later caller for a key wait for the first's open in a
        // CompletableFuture.join(), in a file this guard does not read, so its call is a spelling here. Keeping
        // (phase 3) deleted the store and its call; the spelling stays, so the call cannot come back unseen.
        p.put("the keyed store's build", Pattern.compile("\\.\\s*getOrOpenSlowly\\s*\\("));
        return p;
    }

    /** A file's row: the primitives it spells, and what bounds each. */
    private record Row(Set<String> primitives, String why) {
    }

    private static Row row(String why, String... primitives) {
        return new Row(new TreeSet<>(List.of(primitives)), why);
    }

    /**
     * THE REGISTER, exact: every measured file that spells a blocking primitive, the primitives it spells, and what
     * bounds them. A row is added, or gains a primitive, only with a dated note saying why the wait is not a request's
     * wait for a shared thing (which is {@code exec.Wait}'s alone) and what bounds it.
     */
    static final Map<String, Row> REGISTER = register();

    private static Map<String, Row> register() {
        Map<String, Row> r = new TreeMap<>();
        // 2026-12-26 (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, step 10): a file sent for a load that no
        // run took is deleted by itself, an hour after it came: a task handed to the JDK's own delay, which nothing waits
        // for and which outlives no file
        r.put("core/src/main/java/com/legend/server/SentFiles.java", row("no wait: one deletion, an hour later",
                "CompletableFuture"));
        // 2026-12-15, the serving path's phase 2.2: THE ONE PLACE THAT WAITS. Its guard and condition are its own;
        // a waiter reads its run's control every 100 ms and ends got, busy, stopped or with the server's stop.
        r.put("core/src/main/java/com/legend/exec/Wait.java", row("the one place that waits",
                "ReentrantLock", "Condition", "await", "lock()"));
        // (Keeper.java's row, the keeper's sweep thread, the serving path's phase 3: left 2026-12-20 with the keeper,
        // docs/designs/2026-12-20-commons-pool.md; the idle close is Commons
        // Pool's evictor, a daemon thread of the library's, and a wait for a kept file or database is the pool's)
        // The rows below are 2026-12-15's too, the guard's first measure: what stood in exec, the server and the
        // transport when the kept session's and the catalog's turns moved onto exec.Wait. One is a request's wait
        // with NO BOUND, and says so: LegendHttpServer's (the language server's). PlanSessions' second, another
        // request's build of the same database in the keyed store (the audit of PR #305, must-fix 1), left this
        // row on 2026-12-15 with keeping: the make is the keeper's, a wait of exec.Wait, and the call is deleted.
        r.put("core/src/main/java/com/legend/exec/PlanSessions.java", row("a run's own session's loads, once, under a"
                + " monitor: the object is made for one run (ProductRun, PlanSessions.acquired) and no other request"
                + " reaches it", "synchronized"));
        r.put("core/src/main/java/com/legend/exec/SessionState.java", row("a session's notes, read and written: field"
                + " reads and writes, nothing called that blocks", "synchronized"));
        r.put("core/src/main/java/com/legend/exec/Sessions.java", row("a session's first open and its close: entered"
                + " by the run that holds the session (the kept session's by its turn's holder, which waited in"
                + " exec.Wait); the open beneath runs under the monitor, bounded where its connector says so"
                + " (PostgreSQL's login timeout, 10 s) and by nothing for the others yet", "synchronized"));
        r.put("core/src/main/java/com/legend/exec/SystemDatabase.java", row("the process's catalog, registered: a"
                + " map read and written, the session made lazily and opened outside it, in the catalog's turn"
                + " (exec.Wait)", "synchronized"));
        // 2026-12-26, the Kerberos page's restricted kind (docs/designs/2026-12-24-server-auth-delegation.md): the server's
        // own account is kept signed in off every request's path.
        r.put("core/src/main/java/com/legend/server/KerberosKey.java", row("the server's own thread that keeps its account"
                + " signed in, idling a minute at most between looks; no request waits on it, and the server's stop ends"
                + " it", "Thread.sleep"));
        // A KNOWN WAIT WITH NO BOUND, named: an IDE's message waits for the one before it, and a message can compile.
        // It is the language server's door, no query's run. No phase of the plan moves it yet: it is a follow-up
        // named to the user with this PR, to give it a turn of exec.Wait or to say on its own page why not.
        r.put("core/src/main/java/com/legend/server/LegendHttpServer.java", row("the language server, one message at"
                + " a time: UNBOUNDED, the IDE door's, no run's control reaches it", "synchronized"));
        r.put("core/src/main/java/com/legend/server/QueryLog.java", row("the log's own writer thread takes lines from"
                + " its queue (no request's thread); sync() is a test's and the capture's, bounded at a minute; close()"
                + " joins the writer at the server's stop", "LinkedBlockingQueue", "CountDownLatch", "await", "join()"));
        // 2026-12-20 (docs/designs/2026-12-20-commons-pool.md): a request's wait for
        // a pooled thing is the library's (Commons Pool's borrowObject, bounded by the run's busy wait and bound and
        // ended by its stop's interrupt, confined to the wait), the design's departure (c) from exec.Wait; the one
        // primitive here is the Waiter's lock, held to set or read two flags, never across a wait or a driver call
        // (the server's module until 2026-12-20, exec's since: one pool for every process that runs exec)
        r.put("core/src/main/java/com/legend/exec/ConnectionPool.java", row("a borrow's waiter: whether"
                + " its thread is in a driver, and whether its run's stop came; held for a flag, never across a wait",
                "synchronized"));
        r.put("core/src/main/jetty/com/legend/server/jetty/Runs.java", row("a run's stop: the scheduled stop's own"
                + " fields under a monitor that calls nothing blocking; a virtual thread of the server's that asks the"
                + " database to cancel again, at most four times; the scheduler's thread joined for 5 s at the"
                + " server's stop", "synchronized", "Thread.sleep", "join()"));
        // 2026-12-23, history loads on Snowflake (docs/designs/2026-12-22-lakehouse-end-to-end.md, step 2): a load's own
        // thread waits for the threads that send its file's parts, which no other run shares or waits for; its run's stop
        // closes what they read, which ends them.
        r.put("core/src/main/snowflake/com/legend/exec/SnowflakeCells.java", row("a load waits for its own file's parts,"
                + " sent on its own threads; its run's stop ends their reading", "Future"));
        return r;
    }

    /** {@code source} with its comments and the text of its string and character literals taken out, read as Java
     *  reads them: a {@code //} inside a string is no comment and hides nothing after it, and a primitive's name
     *  inside a string is no spelling (the audit of PR #305, a nit: the two regular expressions this replaces cut a
     *  line at a {@code //} wherever it stood). */
    static String code(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        int n = source.length();
        while (i < n) {
            char c = source.charAt(i);
            if (source.startsWith("//", i)) {
                int end = source.indexOf('\n', i);
                i = end < 0 ? n : end;
            } else if (source.startsWith("/*", i)) {
                int end = source.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                out.append(' ');
            } else if (source.startsWith("\"\"\"", i)) {
                int end = source.indexOf("\"\"\"", i + 3);
                i = end < 0 ? n : end + 3;
                out.append("\"\"");
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n && source.charAt(j) != c && source.charAt(j) != '\n') {
                    j += source.charAt(j) == '\\' ? 2 : 1;
                }
                i = Math.min(n, j + 1);
                out.append(c).append(c);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    @Test
    void theMeasureReadsCodeAndNeitherCommentsNorStrings() {
        assertEquals("a(\"\"); b.lock(); \n c = '';   d();\n",
                code("a(\"see // here\"); b.lock(); // lock()\n c = '\\''; /* x.join( */ d();\n"));
        assertEquals("t = \"\"; e();", code("t = \"\"\"\n  // .join(\n  \"\"\"; e();"));
    }

    @Test
    void everyBlockingPrimitiveOfExecAndTheServerIsARowOfTheRegister() throws IOException {
        Map<String, Set<String>> measured = new TreeMap<>();
        int files = 0;
        for (Path p : SourceFiles.underWithMoved(ROOT)) {
            String path = SourceFiles.path(p);
            if (!measured(path)) {
                continue;
            }
            files++;
            String source = code(Files.readString(p));
            Set<String> spelled = new TreeSet<>();
            for (Map.Entry<String, Pattern> e : PRIMITIVES.entrySet()) {
                Matcher m = e.getValue().matcher(source);
                if (m.find()) {
                    spelled.add(e.getKey());
                }
            }
            if (!spelled.isEmpty()) {
                measured.put(path, spelled);
            }
        }
        assertTrue(files >= 50, "the guard read " + files + " files of exec and the server: a source root moved, and it"
                + " guards nothing until it is pointed at them again");
        Map<String, Set<String>> registered = new TreeMap<>();
        REGISTER.forEach((file, row) -> registered.put(file, row.primitives()));
        StringBuilder said = new StringBuilder();
        measured.forEach((file, spelled) -> said.append("\n        r.put(\"").append(file).append("\", row(\"\", ")
                .append(String.join(", ", spelled.stream().map(s -> '"' + s + '"').toList())).append("));"));
        assertEquals(registered, measured, "a blocking primitive of exec, the server or the transport outside its row:"
                + " a request's wait for a shared thing is exec.Wait's (it reads the run's control and ends one of four"
                + " ways); any other use is a row here, with what bounds it. Measured:" + said);
    }
}
