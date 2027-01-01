// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.RunControl;
import com.legend.caller.SignIn;
import com.legend.duckdb.Duck;
import com.legend.duckdb.DuckException;
import com.legend.error.DataError;
import com.legend.executionplan.DataStores;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlannedSql;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.result.Output;
import com.legend.result.Unjoined;
import com.legend.testbackend.Fixture;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Two requests' writes meeting on one DuckDB file. DuckDB has no write wait for another: it refuses the later one,
 *  which exec runs again. What the other write does, and when, is decided by the statements this one sends, so no
 *  test here is a race. */
class DuckDbClashedWritesTest {

    private static final String MODEL = """
            ###Relational
            Database c::DB (
              Table T ( ID INTEGER PRIMARY KEY, N INTEGER NOT NULL )
              Table S ( ID INTEGER PRIMARY KEY, N INTEGER NOT NULL )
              Table LOG ( ID INTEGER, N INTEGER )
            )
            ###Connection
            RelationalDatabaseConnection c::Conn {
              store: c::DB; type: DuckDB; specification: DuckDB { path: '%s'; }; auth: Test;
            }
            ###Runtime
            Runtime c::RT { mappings: []; connections: [ c::DB: [ db: c::Conn ] ]; }
            """;

    private static final String ADD_ONE = "|#>{c::DB.T}#->update(r|$r.ID == 1, ~[N: r|$r.N + 1])";

    @TempDir
    Path dir;

    private Path file;
    private Sessions.Session other;
    /** The changes this write sent, in every one of its tries. */
    private final List<String> sent = new ArrayList<>();

    @BeforeEach
    void twoRequests() {
        file = dir.resolve("clash.duckdb");
        other = open();
        on(other).execute("CREATE TABLE T (ID INTEGER PRIMARY KEY, N INTEGER NOT NULL)");
        on(other).execute("CREATE TABLE S (ID INTEGER PRIMARY KEY, N INTEGER NOT NULL)");
        on(other).execute("CREATE TABLE LOG (ID INTEGER, N INTEGER)");
        on(other).execute("INSERT INTO T VALUES (1, 0), (2, 0)");
        on(other).execute("INSERT INTO S VALUES (5, 50)");
    }

    @AfterEach
    void letGo() {
        other.close();
        Sessions.releaseKeptFiles();
    }

    private Sessions.Session open() {
        return Sessions.open(new Sessions.Opening.Url(file.toString()), DuckDbConnector.INSTANCE, null, true, List.of());
    }

    private static Fixture on(Sessions.Session s) {
        return Fixture.on(s, DatabaseType.DuckDB);
    }

    /** The other request's change, made and not yet committed. */
    private void othersChange(String sql) {
        DuckDbTestSessions.begin(other);
        on(other).execute(sql);
    }

    private String table(String name) {
        return on(other).texts("SELECT * FROM " + name + " ORDER BY 1").toString();
    }

    private com.legend.executionplan.ExecutionPlan plan(String query) {
        return com.legend.Compiler.query(com.legend.Compiler.compileModel(MODEL.formatted(file.toString()
                .replace("\\", "/"))), query).executionPlan("c::RT");
    }

    /** {@code query}'s answer, run on {@code session} as a request's; {@code meanwhile} is told before each change it
     *  sends how many it had sent. */
    private String run(String query, Sessions.Session session, java.util.function.IntConsumer meanwhile)
            throws Exception {
        StringWriter answer = new StringWriter();
        Sessions.Session watched = DuckDbTestSessions.watching(session, new DuckDbTestSessions.Watch() {
            @Override
            public void sent(String text) {
                if (text.matches("(?s)(UPDATE|INSERT|MERGE|DELETE)\\b.*")) {
                    meanwhile.accept(sent.size());
                    sent.add(text);
                }
            }

            @Override
            public void fetched(int rows) {
            }
        }, false);
        ProductRun.run(plan(query), SessionSource.given(watched), PlanSessions.of(watched),
                ProductRun.Establish.DECLARED_SETUP, new Output.Csv(answer), 1024, UUID.randomUUID());
        return answer.toString();
    }

    private String run(String query, java.util.function.IntConsumer meanwhile) throws Exception {
        try (Sessions.Session session = open()) {
            return run(query, session, meanwhile);
        }
    }

    @Test
    void aWriteRefusedForAnothersGoesThroughOnceTheOtherEnds_andIsAppliedOnce() throws Exception {
        String unhindered = run(ADD_ONE, tried -> { });
        assertEquals("[[1, 1], [2, 0]]", table("T"));
        sent.clear();
        othersChange("UPDATE T SET N = N + 10 WHERE ID = 1");
        String answer = run(ADD_ONE, tried -> {
            if (tried == 2) {
                DuckDbTestSessions.commit(other);
            }
        });
        assertEquals(3, sent.size(), "refused twice");
        assertEquals("[[1, 12], [2, 0]]", table("T"), "both changes, each once");
        assertEquals(unhindered, answer);
    }

    /** What a refresh read of another team moved as it ran, which its own statement raises: taken back whole, it runs again. */
    @Test
    void whatReadsAnotherTeamsRowsRunsAgainWhereTheyMoved() throws Exception {
        DataError moved = new DataError(com.legend.error.ErrorRecord.of(com.legend.error.ErrorKind.PRODUCT_MOVED, List.of(
                "desk::Book.positions", "risk::Kept")));
        run(ADD_ONE, tried -> {
            if (tried < 2) {
                sent.add("refused");
                throw moved;
            }
        });
        assertEquals("[[1, 1], [2, 0]]", table("T"));
        assertEquals(3, sent.size(), "refused twice");
        sent.clear();
        assertThrows(RuntimeException.class, () -> run(ADD_ONE, tried -> {
            sent.add("refused");
            throw moved;
        }));
        assertEquals(7, sent.size(), "tried once, and six times again");
        assertEquals("[[1, 1], [2, 0]]", table("T"));
    }

    @Test
    void aWriteWhoseRowIsHeldThroughoutFailsInDuckDbsWords() {
        othersChange("UPDATE T SET N = N + 10 WHERE ID = 1");
        DataError refused = assertThrows(DataError.class, () -> run(ADD_ONE, tried -> { }));
        assertTrue(refused.getMessage().contains("Conflict on update"), refused.getMessage());
        assertEquals(7, sent.size(), "tried once, and six times again");
        DuckDbTestSessions.commit(other);
        assertEquals("[[1, 10], [2, 0]]", table("T"));
    }

    /** Refused as it commits, both its changes and the answer it held undone: the second try finds the other's row, and
     *  answers once. */
    @Test
    void aWriteRefusedAsItCommitsIsRunAgainFromItsStart() throws Exception {
        String program = "{|#>{c::DB.S}#->merge(#>{c::DB.T}#, ~[ID]); #>{c::DB.S}#->write(#>{c::DB.LOG}#);}";
        othersChange("INSERT INTO T VALUES (5, 7)");
        String answer = run(program, sentSoFar -> {
            if (sentSoFar == 1) {
                DuckDbTestSessions.commit(other);
            }
        });
        assertEquals(4, sent.size(), "two changes, twice");
        assertEquals("[[1, 0], [2, 0], [5, 50]]", table("T"), "merged into the other's row");
        assertEquals("[[5, 50]]", table("LOG"), "logged once");
        on(other).execute("DELETE FROM LOG");
        assertEquals(run(program, sentSoFar -> { }), answer);
    }

    @Test
    void anotherFailureIsNotRunAgain() {
        assertThrows(DataError.class, () -> run("|#>{c::DB.T}#->write(#>{c::DB.T}#)", tried -> { }));
        assertEquals(1, sent.size());
    }

    /** A COMMIT that fails for the disk carries the kind a clash does: DuckDB cannot open its write-ahead log, a folder
     *  being in its place. */
    @Test
    void aCommitThatFailsForAnotherReasonIsNotRunAgain() throws Exception {
        other.close();
        Sessions.releaseKeptFiles();
        other = open();
        Path log = Files.createDirectory(dir.resolve("clash.duckdb.wal"));
        DataError failed = assertThrows(DataError.class, () -> run(ADD_ONE, tried -> { }));
        assertTrue(failed.getMessage().contains("Failed to commit"), failed.getMessage());
        assertEquals(1, sent.size());
        Files.delete(log);
        assertEquals("[[1, 0], [2, 0]]", table("T"));
    }

    /** What a plan joins after its changes changes nothing of them: one that another transaction came before is left for the
     *  next time, one that fails otherwise is told, and the rest are sent. */
    @Test
    void whatFollowsAWriteUndoesNothingOfIt() throws Exception {
        ExecutionPlan write = plan("|#>{c::DB.S}#->write(#>{c::DB.LOG}#)");
        List<ExecutionPlan.Node> steps = ((ExecutionPlan.Sequence) write.root()).steps();
        ExecutionPlan.Target target = steps.stream().filter(ExecutionPlan.Update.class::isInstance).map(
                ExecutionPlan.Update.class::cast).findFirst().orElseThrow().sql().target();
        ExecutionPlan plan = ExecutionPlan.writing(write.parameters(), new ExecutionPlan.Sequence(List.of(), steps, Stream.of(
                "UPDATE T SET N = 5 WHERE ID = 1", "SELECT * FROM nowhere", "UPDATE S SET N = 51").map(sql ->
                        new ExecutionPlan.Sequence.Joining(sql, new ExecutionPlan.Effect(ExecutionPlan.Sql.of(sql, target), null)))
                .toList()));
        othersChange("UPDATE T SET N = N + 10 WHERE ID = 1");
        StringWriter answer = new StringWriter();
        List<Unjoined> unjoined = ProductRun.run(plan, DataStores.none(), new SignIn.Environment(
                Map.of()), new Output.Csv(answer), UUID.randomUUID(), new RunControl());
        DuckDbTestSessions.commit(other);
        assertEquals(1, unjoined.size(), unjoined.toString());
        assertTrue(unjoined.getFirst().table().equals("SELECT * FROM nowhere") && unjoined.getFirst().why().contains(
                "nowhere does not exist"), unjoined.toString());
        assertEquals("[[5, 50]]", table("LOG"));
        assertEquals("[[1, 10], [2, 0]]", table("T"));
        assertEquals("[[5, 51]]", table("S"));
    }

    /** Exec cannot run again what the caller did before it in the same transaction. */
    @Test
    void aWriteInTheCallersTransactionIsNotRunAgain() {
        othersChange("UPDATE T SET N = N + 10 WHERE ID = 1");
        try (Sessions.Session session = open()) {
            DuckDbTestSessions.begin(session);
            assertThrows(DataError.class, () -> run(ADD_ONE, session, tried -> { }));
            assertEquals(1, sent.size());
            DuckDbTestSessions.rollback(session);
        }
    }

    @Test
    void aRunStoppedBetweenItsTriesEndsThere() {
        com.legend.executionplan.ExecutionPlan plan = plan(ADD_ONE);
        othersChange("UPDATE T SET N = N + 10 WHERE ID = 1");
        RunControl control = new RunControl();
        control.bound(Duration.ofMillis(200));   // less than its pauses take at the least
        RunControl.Stopped stopped = assertThrows(RunControl.Stopped.class, () -> ProductRun.onProjectDatabases(plan,
                null, Map.of(), null, new Output.Csv(new StringWriter()), UUID.randomUUID(), control));
        assertEquals(RunControl.Reason.DEADLINE, stopped.reason());
    }

    private static Json.Obj shared() throws IOException {
        return Json.parseObject(Files.readString(Runfile.property("lite.clashes")));
    }

    /** What DuckDB refuses because of another transaction, as a statement runs or as it commits, and what it refuses
     *  for itself: the cases every runner is held to. */
    @Test
    void everyClashIsKnownForOne_andNoOtherFailureIs() throws IOException {
        Json.Obj meetings = shared().getObj("meetings");
        for (Json.Node n : meetings.getArr("each").items()) {
            Json.Obj m = (Json.Obj) n;
            for (String table : List.of("T", "S", "LOG", "X")) {
                on(other).execute("DROP TABLE IF EXISTS " + table);
            }
            meetings.getStringArray("tables").forEach(on(other)::execute);
            othersChange(m.getString("others"));
            try (Sessions.Session mine = open();
                    var run = com.legend.base.RunScope.enter(UUID.randomUUID())) {
                Statements st = mine.statements();
                DataError refused = assertThrows(DataError.class, () -> st.inTransaction(() -> {
                    st.execute(PlannedSql.fromPlan(m.getString("mine")));
                    DuckDbTestSessions.commit(other);
                    return null;
                }), m.toString());
                assertEquals(m.getBool("clash"), st.clashed(refused), m + ": " + refused.getMessage());
            } finally {
                if (DuckDbTestSessions.transactionOpen(other)) {
                    DuckDbTestSessions.rollback(other);
                }
            }
        }
    }

    /** How often a plan is sent whose statement the database refuses, in the words of a clash or of another failure: the
     *  cases every runner is held to. */
    @Test
    void aPlanIsSentAgainAsOftenAsByEveryRunner() throws Exception {
        for (Json.Node n : shared().getArr("runs").items()) {
            Json.Obj each = (Json.Obj) n;
            String words = shared().getObj("refusals").getString(each.getString("refused"));
            boolean reads = each.getString("kind").equals("read");
            on(other).execute("UPDATE T SET N = 0");
            List<String> tries = new ArrayList<>();
            try (Sessions.Session session = open()) {
                Sessions.Session refusing = DuckDbTestSessions.watching(session, new DuckDbTestSessions.Watch() {
                    @Override
                    public void sent(String text) {
                        if (text.startsWith(reads ? "SELECT" : "UPDATE")) {
                            tries.add(text);
                            if (tries.size() <= each.getInt("times")) {
                                throw new DataError(words, new DuckException(Duck.ERROR_TRANSACTION, words));
                            }
                        }
                    }

                    @Override
                    public void fetched(int rows) {
                    }
                }, false);
                if (each.getString("kind").equals("in the caller's transaction")) {
                    DuckDbTestSessions.begin(session);
                }
                org.junit.jupiter.api.function.Executable run = () -> ProductRun.run(
                        plan(reads ? "|#>{c::DB.T}#->select(~[ID])" : ADD_ONE), SessionSource.given(refusing),
                        PlanSessions.of(refusing), ProductRun.Establish.DECLARED_SETUP, new Output.Csv(new StringWriter()), 1024,
                        UUID.randomUUID());
                if (each.getBool("lands")) {
                    run.execute();
                } else {
                    assertEquals(words, assertThrows(DataError.class, run, each.toString()).getMessage());
                }
            } catch (Exception | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new AssertionError(each.toString(), t);
            }
            assertEquals(each.getInt("tries"), tries.size(), each.toString());
            assertEquals(each.getBool("lands") ? "[[1, 1], [2, 0]]" : "[[1, 0], [2, 0]]", table("T"), each.toString());
        }
    }
}
