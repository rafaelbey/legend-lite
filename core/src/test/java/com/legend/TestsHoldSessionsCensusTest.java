// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend;

import com.legend.testing.SourceFiles;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE TESTS THAT STILL HOLD JDBC, COUNTED (the serving path's tests' contract, T:
 * docs/designs/2026-12-14-serving-path-end-to-end.md, "A test holds a product session, never a
 * {@code java.sql.Connection} ... The tests move a helper at a time behind a count that only falls"; phase 4.2 of
 * docs/records/serving-path-2026-12-14/PLAN.md). A test's own statements and reads go through its session
 * ({@code testbackend.Fixture}); a test file that still names a JDBC type that holds a database (a connection, a
 * statement, a result set, the driver manager) is counted here, by test tree, and each tree's count is pinned at what
 * it is: a file moved onto sessions lowers its tree's pin in the same change, and a pin never rises
 * (tools/guards/shrink_only.py watches {@code HOLDING}).
 *
 * <p>THE NAMED LISTS (phase 4.4, 2026-12-15): the files that hold JDBC by design are named, each under the reason it
 * holds it ({@link #IMPLEMENTATION}, {@link #REFEREES}), and the pins count what is OUTSIDE the lists: the tests still
 * to move, to 0. A named file that no longer holds JDBC leaves its list in the same change (the guard says which); a
 * list grows only with a dated note naming the new file's reason.
 *
 * <p>What is counted is the file's text: an import of the type, {@code java.sql.*}, or its qualified name; a reach
 * for the connection beneath a session ({@code TestSessions.connectionOf}); and a connection, or an opener of one,
 * handed to the product without its type named (2026-12-15, the audit of PR #314, M1): a connection a test wraps as
 * a session itself ({@code TestSessions.owning} or {@code over}), or a source of connections it wraps as the
 * product's opener ({@code TestSessions.opening}). Since phase 6 (PR #316) exec's own opener answers a session, never
 * a connection, so a call of {@code SessionSource.Fresh}, {@code Sessions.open} or {@code PlanSessions.lane} hands
 * over none and is no longer read. {@code java.sql.SQLException} and the value types
 * ({@code Timestamp}, {@code Date}, {@code Types}) hold nothing and are not counted. The test backends themselves
 * ({@code testbackend/}: where a session is opened over the driver's connection) are the JDBC side by construction,
 * and are not counted either.
 *
 * <p>NOT READ, said plainly: the warehouse's tests ({@code warehouse/src/test}: the warehouse's own JDBC driver is
 * their subject) and compatibility's harness ({@code compatibility/test-harness}: its backends and legend-engine's
 * H2 referee, the JDBC side as {@code testbackend/} is). And a test that reads what a run sent holds a session and a
 * list and is not counted: the recording beneath is its backend's ({@code TestSessions.recording}), on the driver's
 * connection until exec keeps a record of a run itself.
 */
@Tag("census")
class TestsHoldSessionsCensusTest {

    /** A JDBC type that holds a database, named: imported, or written out. */
    private static final Pattern HOLDS = Pattern.compile("java\\.sql\\.(?:Connection|Statement|PreparedStatement"
            + "|CallableStatement|ResultSet|ResultSetMetaData|DatabaseMetaData|DriverManager|Savepoint|\\*)(?![\\w])"
            // a file that reaches the connection beneath its session holds it too, whatever type it names
            + "|TestSessions\\.connectionOf\\("
            // and so does a file that hands the product a connection, or a source of them, without naming its type (a
            // method reference, a lambda): a connection a test wraps as a session itself, or a source it wraps as
            // the product's opener (2026-12-15, the audit of PR #314, M1: the count read 0 while seven files did
            // this). 2026-12-15, phase 6 (PR #316): exec's opener answers a session, so SessionSource.Fresh,
            // Sessions.open and PlanSessions.lane take no connection here and left this pattern; the test backend's
            // wrap of a source of connections, TestSessions.opening, joined it.
            + "|TestSessions\\.(?:owning|over|opening)\\(");

    /** The tests' backends: where the driver's connection becomes a session. */
    private static final String BACKENDS = "/testbackend/";

    /**
     * THE JDBC IMPLEMENTATION'S OWN TESTS (the design's "Only the JDBC implementation's own tests hold JDBC, a named
     * list"): a test whose subject is the JDBC side itself, so it holds the driver's types to say what it tests.
     * The decoder's (a cell read off a driver's result set); exec's one sender, its read of a raise and a turn, and
     * the guards' planted violations; the seam's benchmark, whose baseline is the driver alone; the settings, the
     * catalog and the connectors as a driver's connection shows them; the architecture rules, which name the types
     * they forbid; the Arrow scorecard's timing, whose baseline is a raw JDBC read. 2026-12-15, the serving path's
     * phase 6 branch, where phase 3's tests (PR #311) first meet this census (PR #314): the pool of a server
     * database's JDBC connections, whose two tests hold the connection the pool lends to say what it is (the one
     * lent before, another identity's, a dead one's replacement): {@code KeeperTest}, {@code ServerPoolPostgresTest}.
     * The stack's other tests that held one moved onto their sessions in the same change. The same day, PR #316:
     * three leave the list, holding sessions now -- {@code CatalogTurnFailureTest}, {@code PlanRunnerDuckDbTest} and
     * {@code TaggedSelectionTest} tested the JDBC implementation over DuckDB's driver, a path the product no longer
     * takes (it reads DuckDB through its C library), so they run on the session's own statements. The same day,
     * where layer 5's audit fix (PR #315) meets this census: {@code JdbcDecodeSqliteTest}, the decoder's test on
     * SQLite's driver (a column's cells typed one by one), joins its siblings here.
     */
    private static final java.util.Set<String> IMPLEMENTATION = java.util.Set.of(
            "core/src/test/java/com/legend/ArchitectureTest.java",
            "core/src/test/java/com/legend/exec/ConnectorsTest.java",
            "core/src/test/java/com/legend/exec/DataLoadsTest.java",
            "core/src/test/java/com/legend/exec/DatabaseSettingsH2Test.java",
            "core/src/test/java/com/legend/exec/JdbcDecodeCases.java",
            "core/src/test/java/com/legend/exec/JdbcDecodeDuckDbTest.java",
            "core/src/test/java/com/legend/exec/JdbcDecodeH2Test.java",
            "core/src/test/java/com/legend/exec/JdbcDecodeSqliteTest.java",
            // (KeeperTest.java left 2026-12-20: its pool cases, its only JDBC, moved to CommonsConnectionPoolTest)
            // 2026-12-20 (docs/designs/2026-12-20-commons-pool.md): KeeperTest's
            // pool cases, moved with the pool they test to exec's, Commons Pool's
            "core/src/test/java/com/legend/exec/CommonsConnectionPoolTest.java",
            "core/src/test/java/com/legend/exec/PlantedJdbcSend.java",
            "core/src/test/java/com/legend/exec/PlantedMethodReference.java",
            "core/src/test/java/com/legend/exec/RaiseReadBackTest.java",
            "core/src/test/java/com/legend/exec/SeamBenchmark.java",
            "core/src/test/java/com/legend/exec/SeamBenchmarkDuckDbTest.java",
            "core/src/test/java/com/legend/exec/SeamBenchmarkH2Test.java",
            "core/src/test/java/com/legend/exec/ServerPoolPostgresTest.java",
            "core/src/test/java/com/legend/exec/SnapshotRestoreH2Test.java",
            "core/src/test/java/com/legend/server/ArrowScorecardTimingTest.java",
            // 2026-12-26 (docs/designs/2026-12-26-query-from-anywhere.md, step 6): what Snowflake's driver is given to sign a
            // person in with, heard by a stand-in for that driver
            "core/src/test/java/com/legend/server/SnowflakeTokenTest.java",
            // 2026-12-30 (docs/designs/2026-12-29-getting-data-in.md; the review of PR #770): a file's upload by
            // Snowflake's own driver, ended where its run stops, on a stand-in for that driver
            "core/src/test/java/com/legend/exec/SnowflakeUploadTest.java",
            "core/src/test/java/com/legend/sql/dialect/CatalogGridTest.java",
            "core/src/test/java/com/legend/sql/dialect/H2SettingsReadBackTest.java");

    /**
     * THE REFEREES: a database answering for itself, by its own driver. A referee's answer is what lite is judged by,
     * so it is never read through lite: Postgres's own answers and upstream's fixture on it, the psql replay and its
     * regress corpus, the differential tests (one statement asked of two engines by their drivers), and the corpus's
     * referee and its replay. The design's sentence names the implementation's tests alone; this second heading
     * was brought to the user with PR #314 and ruled as built (the user, 2026-12-15: "Everything else is fine"; the
     * serving path's plan, section 4b, "T: the referees"). One thing under this heading is not a referee's answer, said so here (the audit of PR #314,
     * S2): the corpus's replay referee also brackets the body's attempt in a transaction on the body's own session
     * ({@code ReplayReferee.beginAttempt}, {@code commitAttempt}, {@code rollbackAttempt}: the connection beneath it,
     * asked of {@code TestSessions.connectionOf}). That is the case's transaction, JDBC's flag as
     * {@code TestSessions.begin} is, and it leaves with it when the contract has a transaction verb (the plan's 2.1).
     */
    private static final java.util.Set<String> REFEREES = java.util.Set.of(
            "core/src/test/java/com/legend/integration/CorpusDifferentialTest.java",
            "core/src/test/java/com/legend/integration/PostgresRegressCorpusTest.java",
            "core/src/test/java/com/legend/sql/dialect/CarrierDifferentialTest.java",
            "core/src/test/java/com/legend/testcases/PostgresReferee.java",
            "core/src/test/java/com/legend/testcases/PostgresSeed.java",
            "core/src/test/java/com/legend/testcases/Psql.java",
            "spec/src/test/java/com/legend/harness/RefereeVerify.java",
            "spec/src/test/java/com/legend/harness/ReplayReferee.java");

    /** Each test tree's files that still hold JDBC OUTSIDE THE NAMED LISTS: the tests still to move. Only falls, to 0.
     *  Measured 2026-12-15 with the first move (the files that only handed their connection to the product, sent
     *  fixture statements and read their own rows): the core's 273 to 29, PCT's 2, the corpus's 3. With the lists
     *  named (phase 4.4, the same day) the pins count what is outside them: the core's 3 (the Cypher native lane's
     *  read of its store, the streaming test's row counter, the cloud identifier probe), PCT's 0 (its lane backend
     *  and channel B hold sessions), the corpus's 1 (the harness that hands the body's connection to the referee).
     *  2026-12-15, the twelfth move: the core's 3 to 1 (the Cypher native lane reads its store by the session's typed
     *  read, its dates, times and JSON as the database's text; the cloud identifier probe reads the answer's labels
     *  from the session), the corpus's 1 to 0 (the referee opens its own mirror and brackets the attempt on the
     *  body's session). What is left is the recorders, which wait on exec's record of a run.
     *  2026-12-15, the thirteenth move: the core's 1 to 0 (the streaming test's row counter is the test backend's,
     *  {@code TestSessions.countingRows}).
     *  2026-12-15, the audit of PR #314 (M1): the count also reads a connection, or an opener of one, handed to the
     *  product without its type named, which it had missed. Measured so: PCT's 0 to 1 (its lane backend,
     *  {@code PctBackend}: a fresh session a query from the backend's JDBC opener). The corpus's stays 0 (its
     *  workspace is opened as a session, {@code TestBackend.openWorkspaceSession}, in the same change). PCT's one
     *  moves where exec's opener answers a session, not a connection (phase 6, PR #316).
     *  2026-12-15, phase 6 (PR #316): exec's opener answers a session, and the count reads the wrap that makes one
     *  from a test's own connections instead ({@code TestSessions.opening}). PCT's stays 1: on a server lane its
     *  backend still wraps the lane's system connections that way ({@code PctBackend}), the one left to move. */
    private static final Map<String, Integer> HOLDING = Map.of(
            "core/src/test/java", 0,
            "pct/src/test", 1,
            "spec/src", 0);

    /** The files named as holding JDBC by design, as this run reads them: the implementation's tests and the
     *  referees of the trees this guard counts (compatibility's guard target adds the test runner's). */
    java.util.Set<String> named() {
        java.util.Set<String> all = new java.util.TreeSet<>(IMPLEMENTATION);
        all.addAll(REFEREES);
        return all;
    }

    /** Each counted tree's pin, as this run reads them: the core's, PCT's and the corpus's (compatibility's guard
     *  target adds the test runner's and compatibility's: SystemTestsHoldSessionsCensusTest). */
    Map<String, Integer> holding() {
        return HOLDING;
    }

    @Test
    void theTestsThatHoldJdbcOnlyFall() throws IOException {
        Map<String, Integer> found = new TreeMap<>();
        Map<String, List<String>> files = new TreeMap<>();
        java.util.Set<String> named = named();
        java.util.Set<String> stillNamed = new java.util.TreeSet<>();
        for (String root : holding().keySet()) {
            List<Path> declared = SourceFiles.under(root);
            assertTrue(declared.stream().anyMatch(f -> f.toString().endsWith(".java")), "the census read no Java"
                    + " under " + root + ": declare it in the census target's files");
            List<String> holders = new java.util.ArrayList<>();
            for (Path f : declared) {
                String path = SourceFiles.path(f);
                if (!path.endsWith(".java") || path.contains(BACKENDS) || path.contains("/src/main/")
                        || path.endsWith("TestsHoldSessionsCensusTest.java")) {
                    continue;
                }
                if (holds(Files.readString(f, StandardCharsets.UTF_8))) {
                    // a file a list names is named there; the pin counts the rest
                    String listed = named.stream().filter(path::endsWith).findFirst().orElse(null);
                    if (listed != null) {
                        stillNamed.add(listed);
                    } else {
                        holders.add(path);
                    }
                }
            }
            found.put(root, holders.size());
            files.put(root, holders);
        }
        assertEquals(new TreeMap<>(holding()), found, "the test files that hold a JDBC type, or hand the product a"
                + " connection, outside the named lists"
                + " moved: one moved onto its session (testbackend.Fixture) lowers its tree's pin here, in the same"
                + " change; a new test holds a session, never a java.sql.Connection (the tests' contract). The"
                + " holders: " + files);
        assertEquals(named, stillNamed, "a file named as holding JDBC by design (the implementation's tests, the"
                + " referees) holds none now, or is gone: it leaves its list in the same change");
    }

    /** Whether {@code source} names a JDBC type that holds a database. */
    static boolean holds(String source) {
        return HOLDS.matcher(source).find();
    }

    @Test
    void theCountReadsAHoldingTypeAndNoValueType() {
        assertTrue(holds("A.java: import java.sql.Connection;"));
        assertTrue(holds("A.java: import java.sql.*;"));
        assertTrue(holds("try (java.sql.Statement st = c.createStatement()) {"));
        assertTrue(holds("java.sql.DriverManager.getConnection(url)"));
        assertTrue(holds("SqlParity.seed(backend, TestSessions.connectionOf(session), tables)"));
        assertTrue(!holds("A.java: import java.sql.SQLException; import java.sql.Timestamp; import java.sql.Types;"));
        assertTrue(!holds("A.java: import com.legend.exec.Sessions;"));
    }

    @Test
    void theCountReadsAConnectionHandedToTheProductWithoutItsTypeNamed() {
        assertTrue(holds("return TestSessions.owning(backend.open(style));"));
        assertTrue(holds("Sessions.Session session = TestSessions.over(c);"));
        assertTrue(holds("PlanSessions.lane(held, TestSessions.opening(backend::openSystem))"));
        // exec's opener answers a session since phase 6: these hand over no connection
        assertTrue(!holds("new com.legend.exec.SessionSource.Fresh(backend::openSession)"));
        assertTrue(!holds("d -> com.legend.exec.Sessions.open(TestBackends.of(d)::openSession)"));
        assertTrue(!holds("return com.legend.exec.PlanSessions.lane(held(backend), backend::openSystemSession);"));
        // a session the backend opened, and the test side's own calls, hand over no connection
        assertTrue(!holds("Sessions.Session c = backend.openSession(style); Fixture st = Fixture.on(c);"));
        assertTrue(!holds("TestSessions.opened(session, type); TestSessions.open(x); TestSessions.begin(session);"));
    }
}
