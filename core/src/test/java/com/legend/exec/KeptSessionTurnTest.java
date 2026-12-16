// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.RunControl;
import com.legend.base.RunScope;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A request's turn on a kept session ({@link Sessions#locked}, {@link Wait.Turn}): one request at a time, served in the
 *  order they asked, and a request waiting for its turn is stopped with its run. The wait was a {@code lock()} no
 *  deadline stopped, found by the serving path's D13 measure (2026-12-13, {@code HOMEWORK.md} 27); a loop of timed
 *  {@code tryLock}s, its first fix, lost the order (PR #276's round 11 audit, should-fix 1). */
class KeptSessionTurnTest {

    /** Waits until {@code t} waits for its turn (a waiter reads its run's control every 100 ms: a timed wait). */
    private static void awaitWaiting(Thread t) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (t.getState() != Thread.State.TIMED_WAITING) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(t.getName() + " never waited: " + t.getState());
            }
            Thread.sleep(1);
        }
    }

    /** Six requests asking one after another, each holding its turn longer than a waiter's 100 ms between reads of its
     *  control (which, with a timed {@code tryLock}, sent a waiter to the back each time it woke), are served in the
     *  order they asked. None names a wait before busy (D13: its door's to say), so each waits its turn. */
    @Test
    void requestsAreServedInTheOrderTheyAsked() throws Exception {
        try (Sessions.Session owner = TestBackends.platform().openSession()) {
            List<Integer> served = Collections.synchronizedList(new ArrayList<>());
            List<Thread> requests = new ArrayList<>();
            try (Sessions.Session first = Sessions.locked(owner)) {
                for (int i = 0; i < 6; i++) {
                    int n = i;
                    Thread t = new Thread(() -> {
                        try (Sessions.Session turn = Sessions.locked(owner)) {
                            served.add(n);
                            Thread.sleep(150);
                        } catch (InterruptedException e) {
                            throw new AssertionError(e);
                        }
                    }, "request-" + n);
                    t.start();
                    awaitWaiting(t);
                    requests.add(t);
                }
            }
            for (Thread t : requests) {
                t.join(10_000);
                assertFalse(t.isAlive(), t.getName() + " was served");
            }
            assertEquals(List.of(0, 1, 2, 3, 4, 5), served);
        }
    }

    /** A request that waits for its turn past the wait before busy its door named gives up its place and is answered
     *  busy, told to ask again after the same wait (the serving path's D13); the one behind it, whose door named
     *  none, keeps its place and waits past that long, and is served once the turn is let go. */
    @Test
    void aRequestWaitingPastTheBusyWaitIsAnsweredBusy_andTheNextKeepsItsPlace() throws Exception {
        java.time.Duration busy = java.time.Duration.ofMillis(300);
        try (Sessions.Session owner = TestBackends.platform().openSession()) {
            CompletableFuture<Throwable> refused;
            CompletableFuture<Throwable> next;
            try (Sessions.Session first = Sessions.locked(owner)) {
                long asked = System.nanoTime();
                refused = CompletableFuture.supplyAsync(() -> {
                    try (var serving = com.legend.base.RunScope.serving(
                            new com.legend.base.RunControl().busyAfter(busy));
                            Sessions.Session t = Sessions.locked(owner)) {
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                });
                Throwable met = refused.get(10, TimeUnit.SECONDS);
                long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked);
                assertTrue(met instanceof com.legend.error.Busy b && b.retryAfter().equals(busy), String.valueOf(met));
                assertTrue(waited >= busy.toMillis(), "refused once it had waited the wait before busy: " + waited);
                next = CompletableFuture.supplyAsync(() -> {
                    try (Sessions.Session t = Sessions.locked(owner)) {
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                });
                Thread.sleep(busy.toMillis() + 200);
                assertFalse(next.isDone(), "the next, naming no wait before busy, waits for the first's turn");
            }
            assertNull(next.get(10, TimeUnit.SECONDS), "served once the turn is let go");
        }
    }

    /** A waiter stopped with its run gives up its place, and the one behind it is served next. */
    @Test
    void aStoppedWaiterGivesUpItsPlace_andTheNextIsServed() throws Exception {
        Wait.Turn turn = new Wait.Turn();
        turn.take(null);
        RunControl control = new RunControl();
        Throwable[] met = new Throwable[1];
        Thread stopped = new Thread(() -> {
            try {
                turn.take(control);
                turn.give();
            } catch (Throwable t) {
                met[0] = t;
            }
        }, "stopped");
        stopped.start();
        awaitWaiting(stopped);
        boolean[] servedNext = new boolean[1];
        Thread next = new Thread(() -> {
            turn.take(null);
            servedNext[0] = true;
            turn.give();
        }, "next");
        next.start();
        awaitWaiting(next);
        control.stop(RunControl.Reason.GONE);
        stopped.join(10_000);
        assertTrue(met[0] instanceof RunControl.Stopped s && s.reason() == RunControl.Reason.GONE,
                String.valueOf(met[0]));
        turn.give();
        next.join(10_000);
        assertTrue(servedNext[0], "the waiter behind the stopped one is served");
    }

    /** A thread holding the turn takes it again at once, an interrupt pending or not, and its interrupt is kept (the
     *  round 11 audit's nit 2: a timed {@code tryLock} refused it with the turn held). */
    @Test
    void aThreadHoldingTheTurnTakesItAgainAtOnce_anInterruptKept() {
        Wait.Turn turn = new Wait.Turn();
        turn.take(null);
        Thread.currentThread().interrupt();
        turn.take(null);
        assertTrue(Thread.interrupted(), "the interrupt kept (and cleared here)");
        turn.give();
        assertTrue(turn.heldByCurrentThread(), "held until given back as often as taken");
        turn.give();
        assertFalse(turn.heldByCurrentThread());
    }

    @Test
    void aRequestWaitingForItsTurnIsStoppedWithItsRun_andTheTurnIsTheNextRequestsOnceLetGo() throws Exception {
        try (Sessions.Session owner = TestBackends.platform().openSession()) {
            RunControl control = new RunControl();
            CompletableFuture<Throwable> waiting;
            try (Sessions.Session turn = Sessions.locked(owner)) {
                try (Sessions.Session nested = Sessions.locked(owner)) {
                    // reentrant: the request's own nested view waits on nothing
                }
                waiting = CompletableFuture.supplyAsync(() -> {
                    try (var serving = RunScope.serving(control); Sessions.Session t = Sessions.locked(owner)) {
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                });
                Thread.sleep(200);
                assertFalse(waiting.isDone(), "the second request waits for the first's turn");
                control.stop(RunControl.Reason.DEADLINE);
                Throwable stopped = waiting.get(10, TimeUnit.SECONDS);
                assertTrue(stopped instanceof RunControl.Stopped s && s.reason() == RunControl.Reason.DEADLINE,
                        String.valueOf(stopped));
            }
            CompletableFuture<Throwable> next = CompletableFuture.supplyAsync(() -> {
                try (Sessions.Session t = Sessions.locked(owner)) {
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            assertNull(next.get(10, TimeUnit.SECONDS), "the turn is the next request's once the first let it go");
        }
    }
}
