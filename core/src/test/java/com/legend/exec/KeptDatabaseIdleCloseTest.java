// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.RunControl;
import com.legend.base.RunScope;
import com.legend.executionplan.ExecutionPlan;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A KEPT IN-MEMORY DATABASE CLOSED FOR BEING IDLE IS BUILT AGAIN WITH THE SAME ANSWERS (the serving path's phase 3,
 * its proof for kept databases; the audit of layer 4, 2026-12-15, found the idle close shown only on stand-ins and on
 * a server database's pool). A project's query on the server's road builds the project's own in-memory database from
 * the project's Data rows and keeps it; asked again it is the same database. Once nothing has used it for the
 * pool's idle time the pool's evictor closes it, and the same query asked after that builds it
 * again from the same rows and answers them. A request for it while another holds it waits its turn and is refused
 * busy past its door's wait.
 *
 * <p>What a connection's declared setup left on the database goes with it: a setup that adds its rows each time it
 * runs ({@code SetupAgainTest}'s, which legend-engine answered as lite does asked three times in a row) starts over on
 * the database built again. That is lite's answer; legend-engine was not run across such a close, and whether its
 * database outlives its pool's idle connections is not established (the audit of layer 4), so the case is put to the
 * user with the PR that builds keeping.
 */
class KeptDatabaseIdleCloseTest {

    private ConnectionPool was;
    private ConnectionPool pool;

    /** A pool of the test's own in the process's place: idle after a millisecond (none is the library's never),
     *  closed only when the test runs its evictor (no evictor thread). */
    @BeforeEach
    void pooled() {
        pool = new ConnectionPool(new ConnectionPool.Settings(ConnectionPool.Settings.DEFAULT.connections(),
                Duration.ofMillis(1), ConnectionPool.Settings.DEFAULT.lifetime(), Duration.ZERO,
                ConnectionPool.Settings.DEFAULT.most()));
        was = ConnectionPool.use(pool);
    }

    @AfterEach
    void poolBack() {
        pool.close();
        ConnectionPool.use(was);
    }

    private static final String PARTY = """
            Class kept::Party { id: Integer[1]; name: String[1]; }
            ###Relational
            Database kept::PartyDB ( Schema PARTY ( Table PARTY (ID INTEGER PRIMARY KEY, NAME VARCHAR(200)) ) )
            ###Mapping
            Mapping kept::PartyMapping
            (
              *kept::Party: Relational
              {
                ~primaryKey ([kept::PartyDB] PARTY.PARTY.ID)
                ~mainTable [kept::PartyDB] PARTY.PARTY
                id: [kept::PartyDB] PARTY.PARTY.ID,
                name: [kept::PartyDB] PARTY.PARTY.NAME
              }
            )
            ###Connection
            RelationalDatabaseConnection kept::Conn { store: kept::PartyDB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime kept::RT { mappings: [ kept::PartyMapping ]; connections: [ kept::PartyDB: [ db: kept::Conn ] ]; }
            ###Data
            Data kept::PartyData
            {
              Relational
              #{
                PARTY.PARTY:
                  'ID,NAME\\n1,Meridian Capital\\n2,Halberd Securities\\n';
              }#
            }
            """;

    private static final String QUERY = "|kept::Party.all()->project(~[name: p|$p.name])->sort(~name->ascending())";

    private static List<Object> names() {
        return Lean.service(PARTY, QUERY, "kept::RT").rows().stream().map(r -> r.get(0)).toList();
    }

    /** The project's kept database, as the server's road opens it for a request; the request's turn given back at
     *  once, so what is returned only names the database ({@link Sessions#closed} reads the kept one under it). */
    private static Sessions.Session kept(ExecutionPlan.Target target) {
        try (Sessions.Session turn = PlanSessions.PROJECT_DATABASES.open(target)) {
            return turn;
        }
    }

    /** The evictor's work, run now, with nothing kept having been used for the idle time (none, here). */
    private void closeIdle() throws Exception {
        Thread.sleep(10);   // idle longer than the idle time, measured by the library's clock
        pool.evict();
    }

    /** A setup that adds its rows again each time it runs on the same database. */
    private static final String ADDS = """
            Class idle2::P { id: Integer[1]; }
            ###Relational
            Database idle2::DB ( Table T (ID INTEGER PRIMARY KEY) )
            ###Mapping
            Mapping idle2::M ( idle2::P: Relational { ~mainTable [idle2::DB]T id: [idle2::DB]T.ID } )
            ###Connection
            RelationalDatabaseConnection idle2::C { store: idle2::DB; type: H2; specification: LocalH2 {
                testDataSetupSqls: ['CREATE TABLE IF NOT EXISTS T(ID INT)', 'INSERT INTO T VALUES (1)'];
            }; auth: DefaultH2; }
            ###Runtime
            Runtime idle2::RT { mappings: [idle2::M]; connections: [ idle2::DB: [ c: idle2::C ] ]; }
            """;

    private static List<List<Object>> added() {
        return Lean.service(ADDS, "|idle2::P.all()->project(~[id: p|$p.id])", "idle2::RT").rows();
    }

    @Test
    void whatASetupLeftIsGoneWithTheDatabaseClosedForBeingIdle() throws Exception {
        assertEquals(List.of(List.of(1L)), added());
        assertEquals(List.of(List.of(1L), List.of(1L)), added(), "the setup run again on the kept database");
        closeIdle();
        assertEquals(List.of(List.of(1L)), added(), "the database built again: the setup's rows once");
    }

    @Test
    void anIdleKeptDatabaseIsClosed_andBuiltAgainWithTheSameAnswers() throws Exception {
        ExecutionPlan.Target target = com.legend.planner.PlanMaker.runtimeTarget(
                com.legend.Compiler.compileModel(PARTY), "kept::RT");
        List<Object> first = names();
        assertEquals(List.of("Halberd Securities", "Meridian Capital"), first);
        Sessions.Session made = kept(target);
        assertFalse(Sessions.closed(made), "kept after the request that made it");
        assertEquals(first, names(), "asked again within the idle time");
        assertFalse(Sessions.closed(made), "the same database answered: it was not made again");

        closeIdle();
        assertTrue(Sessions.closed(made), "idle for the idle time: closed by the evictor");

        assertEquals(first, names(), "built again from the project's rows: the same answers");
        Sessions.Session again = kept(target);
        assertFalse(Sessions.closed(again), "the database built again is kept");
        assertTrue(Sessions.closed(made), "and is another: the one closed stays closed");
    }

    /** While one request holds the project's database, another waits its turn and is refused busy past its door's
     *  wait; once the first gives it back, the other is lent the same database. */
    @Test
    void aRequestForADatabaseAnotherHoldsIsRefusedBusyPastItsWait() throws Exception {
        ExecutionPlan.Target target = com.legend.planner.PlanMaker.runtimeTarget(
                com.legend.Compiler.compileModel(PARTY), "kept::RT");
        names();
        try (Sessions.Session held = PlanSessions.PROJECT_DATABASES.open(target)) {
            AtomicReference<Throwable> refused = new AtomicReference<>();
            Thread other = Thread.ofPlatform().start(() -> {
                try (var serving = RunScope.serving(new RunControl().busyAfter(Duration.ofMillis(200)));
                        Sessions.Session s = PlanSessions.PROJECT_DATABASES.open(target)) {
                    refused.set(new AssertionError("lent while another held it"));
                } catch (Throwable t) {
                    refused.set(t);
                }
            });
            other.join(10_000);
            assertTrue(refused.get() instanceof com.legend.error.Busy, String.valueOf(refused.get()));
            assertTrue(refused.get().getMessage().startsWith(
                    "the database this request reads is in another request's use"), refused.get().getMessage());
            Sessions.Session database = Sessions.root(held);
            held.close();
            assertSame(database, Sessions.root(kept(target)), "given back: lent to the next request");
        }
    }
}
