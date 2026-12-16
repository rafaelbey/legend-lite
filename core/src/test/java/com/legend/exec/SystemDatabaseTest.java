// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.database.Databases;
import com.legend.executionplan.ExecutionPlan;
import com.legend.testbackend.TestBackends;
import com.legend.testbackend.TestSessions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The process's CATALOG's leases (B4, 2026-11-11): what a target may hold, and how a run's turns end. */
class SystemDatabaseTest {

    /** A run stopped as it makes the catalog does not leave it half made: the make is the process's, run where a stop
     *  cannot land, and the stop is read once it is made, so the next run's turn is taken (PR #276's round 12 audit,
     *  must-fix 1, 2026-12-13: a stop inside the make left it refused to every later run, "the system catalog's loads
     *  failed when it was made", until the process ended). On a catalog of the test's own, opened as the process's is:
     *  the process's may have been made by another class in this JVM, and a made catalog meets no make. */
    @Test
    void aRunStoppedAsTheCatalogIsMadeLeavesItMadeForTheNext() {
        ExecutionPlan.Target catalog = com.legend.planner.SystemCatalog.target(com.legend.Compiler.compileModel(""),
                com.legend.planner.ConnectionPlans.type(Databases.PLATFORM));
        com.legend.executionplan.DatabaseType engine = com.legend.planner.ConnectionPlans.type(Databases.PLATFORM);
        try (Sessions.Session own = Sessions.lazy(() -> Sessions.openPrivate(engine, catalog.settings()))) {
            SystemDatabase.Held held = new SystemDatabase.Held("the test's own", own);
            com.legend.base.RunControl stopped = new com.legend.base.RunControl();
            stopped.stop(com.legend.base.RunControl.Reason.GONE);
            try (var run = com.legend.base.RunScope.enter(java.util.UUID.randomUUID(), stopped);
                    SystemDatabase.Leases leases = SystemDatabase.leases()) {
                var failed = assertThrows(com.legend.base.RunControl.Stopped.class, () -> leases.take(held, catalog));
                assertSame(com.legend.base.RunControl.Reason.GONE, failed.reason());
            }
            assertTrue(held.made && !held.broken, "the catalog made, not broken, by the stopped run");
            assertFalse(held.turn.heldByCurrentThread(), "the stopped run's turn given back");
            try (var run = com.legend.base.RunScope.enter(java.util.UUID.randomUUID(),
                    new com.legend.base.RunControl());
                    SystemDatabase.Leases leases = SystemDatabase.leases()) {
                leases.take(held, catalog);
                assertTrue(held.turn.heldByCurrentThread(), "the next run's turn taken");
            }
        }
    }

    /** A host's own load never reaches the catalog's target (the B checkpoint's tenets audit, LOW 3, 2026-11-11): a
     *  target holds its ONCE loads, then its PER_ACQUISITION ones, and refuses any other by name -- so the catalog's
     *  switch over a load's cadence (made an expression, javac holding it to every cadence, with a throwing arm for a
     *  host's own load, which a statement with no arm passed in silence) meets none. */
    @Test
    void aHostsOwnLoadIsNoTargetsLoad() {
        ExecutionPlan.Target catalog = com.legend.planner.SystemCatalog.target(com.legend.Compiler.compileModel(""),
                com.legend.planner.ConnectionPlans.type(Databases.PLATFORM));
        List<ExecutionPlan.LoadStep> steps = List.of(new ExecutionPlan.LoadStep.Statement("SELECT 1"));
        ExecutionPlan.Load host = new ExecutionPlan.Load(ExecutionPlan.Load.IDENTITY_PREFIX
                + com.legend.cache.Hash.ofUtf8(ExecutionPlan.Load.canonical(ExecutionPlan.Load.Cadence.HOST_SESSION,
                        steps)).hex(), ExecutionPlan.Load.Cadence.HOST_SESSION, steps, catalog, java.util.Map.of());
        List<ExecutionPlan.Load> loads = new ArrayList<>(catalog.loads());
        loads.add(host);
        var refused = assertThrows(IllegalArgumentException.class,
                () -> new ExecutionPlan.Target(catalog.database(), catalog.session(), loads, catalog.raiseReadBack(),
                        catalog.settings(), catalog.transaction()));
        assertTrue(refused.getMessage().contains("HOST_SESSION"), refused.getMessage());
    }

    /** A run waiting for the catalog's turn is stopped with its run, and the turn is the next run's once the first
     *  ends (PR #276's round 11 audit, must-fix 1, 2026-12-13: a {@code lock()} its deadline, its client gone and the
     *  server's stop did not end; a metamodel query holds the turn until its answer is written). */
    @Test
    void aRunWaitingForTheCatalogsTurnIsStoppedWithItsRun() throws Exception {
        ExecutionPlan.Target catalog = com.legend.planner.SystemCatalog.target(com.legend.Compiler.compileModel(""),
                com.legend.planner.ConnectionPlans.type(Databases.PLATFORM));
        com.legend.base.RunControl control = new com.legend.base.RunControl();
        // the first run inside a run of its own: where the catalog is not made yet in this JVM, it is made here, and a
        // make sends statements only inside a plan's run (THE WALL; PR #276's round 12 audit, must-fix 2: outside a
        // run this test passed only after another class had made the catalog)
        try (var run = com.legend.base.RunScope.enter(java.util.UUID.randomUUID(), new com.legend.base.RunControl());
                SystemDatabase.Leases first = SystemDatabase.leases()) {
            first.sessionFor(catalog);
            CompletableFuture<Throwable> waiting = CompletableFuture.supplyAsync(() -> {
                try (var serving = com.legend.base.RunScope.serving(control);
                        SystemDatabase.Leases second = SystemDatabase.leases()) {
                    second.sessionFor(catalog);
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Thread.sleep(200);
            assertFalse(waiting.isDone(), "the second run waits for the first's turn");
            control.stop(com.legend.base.RunControl.Reason.DEADLINE);
            Throwable stopped = waiting.get(10, TimeUnit.SECONDS);
            assertTrue(stopped instanceof com.legend.base.RunControl.Stopped s
                    && s.reason() == com.legend.base.RunControl.Reason.DEADLINE, String.valueOf(stopped));
        }
        CompletableFuture<Throwable> next = CompletableFuture.supplyAsync(() -> {
            try (SystemDatabase.Leases again = SystemDatabase.leases()) {
                again.sessionFor(catalog);
                return null;
            } catch (Throwable t) {
                return t;
            }
        });
        assertEquals(null, next.get(10, TimeUnit.SECONDS), "the turn is the next run's once the first ended");
    }

    /**
     * Every turn ends and is released whatever its end throws (the B checkpoint's correctness audit, C8, 2026-11-11:
     * only a {@code DataError} was caught, so any other failure left the turns after it locked, the run's list
     * uncleared and the catalog not marked broken): each turn whose end failed marks its catalog broken, the first
     * failure is thrown with the later ones suppressed into it.
     */
    @Test
    void everyTurnEndsWhateverItsEndThrows() throws Exception {
        try (Sessions.Session a = TestBackends.platform().openSession(); Sessions.Session b = TestBackends.platform().openSession();
             Sessions.Session c = TestBackends.platform().openSession()) {
            SystemDatabase.Held first = new SystemDatabase.Held("a", a);
            SystemDatabase.Held second = new SystemDatabase.Held("b", b);
            SystemDatabase.Held third = new SystemDatabase.Held("c", c);
            List<SystemDatabase.Held> turns = new ArrayList<>(List.of(first, second, third));
            turns.forEach(h -> h.turn.take(null));
            IllegalStateException notData = new IllegalStateException("not a DataError");
            com.legend.error.DataError data = new com.legend.error.DataError("the rollback failed", null);
            List<Sessions.Session> ended = new ArrayList<>();
            var thrown = assertThrows(IllegalStateException.class, () -> SystemDatabase.endTurns(turns, session -> {
                ended.add(session);
                if (session == first.session) {
                    throw notData;
                }
                if (session == third.session) {
                    throw data;
                }
            }));
            assertSame(notData, thrown, "the first failure");
            assertEquals(List.of(data), List.of(thrown.getSuppressed()), "the later one suppressed into it");
            assertEquals(3, ended.size(), "every turn's end tried");
            for (SystemDatabase.Held h : List.of(first, second, third)) {
                assertFalse(h.turn.heldByCurrentThread(), h.key + " released");
            }
            assertTrue(first.broken && third.broken, "a turn whose end failed: its catalog broken");
            assertFalse(second.broken, "a turn that ended: its catalog as it was");
            assertTrue(turns.isEmpty(), "the run's turns cleared");
        }
    }
}
