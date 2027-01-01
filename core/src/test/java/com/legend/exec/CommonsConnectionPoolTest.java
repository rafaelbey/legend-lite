// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.RunControl;
import com.legend.base.RunScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EXEC'S POOL (docs/designs/2026-12-20-commons-pool.md): Commons
 * Pool's keyed pool ({@link ConnectionPool}), which knows no JDBC, on three kinds:
 * <ul>
 *   <li>a server database's JDBC connections ({@link Sessions#SERVER_CONNECTIONS}), on the in-process database its
 *       JDBC driver reads ({@code TestBackends.byDriver}): the keeper pool's cases, moved from KeeperTest;</li>
 *   <li>a source of no JDBC at all ({@link Handle}), as connections: the pool reuses, checks and closes it by its kind
 *       alone;</li>
 *   <li>the same source as in-memory databases (one a key, lent one request at a time): the keeper's in-memory cases,
 *       as the pool keeps them, and one that does not fit its borrower (a file held in the other access mode) opened
 *       again in its place.</li>
 * </ul>
 * Its connection cases on a server database: ServerPoolPostgresTest.
 */
class CommonsConnectionPoolTest {

    private ConnectionPool was;
    private ConnectionPool pool;

    @BeforeEach
    void pooled() {
        pool = new ConnectionPool(settings(ConnectionPool.Settings.DEFAULT.connections(),
                ConnectionPool.Settings.DEFAULT.idle()));
        was = ConnectionPool.use(pool);
    }

    @AfterEach
    void poolBack() {
        pool.close();
        ConnectionPool.use(was);
    }

    private static ConnectionPool.Settings settings(int connections, Duration idle) {
        return settings(connections, idle, ConnectionPool.Settings.DEFAULT.most());
    }

    private static ConnectionPool.Settings settings(int connections, Duration idle, int most) {
        return new ConnectionPool.Settings(connections, idle, ConnectionPool.Settings.DEFAULT.lifetime(),
                Duration.ZERO, most);
    }

    private void repooled(ConnectionPool.Settings settings) {
        pool.close();
        pool = new ConnectionPool(settings);
        ConnectionPool.use(pool);
    }

    /** A pool's name no other test's pool has: the pool reads a URL only as a key (the opener opens). */
    private static String poolUrl(String name) {
        return "CommonsConnectionPoolTest's pool " + name + " " + System.nanoTime();
    }

    private static ConnectionPool.Key key(String url, String identity, List<String> opening) {
        List<String> rest = new ArrayList<>();
        rest.add(identity);
        rest.addAll(opening);
        return ConnectionPool.Key.of(url, rest);
    }

    private static final ConnectionPool.Kind<Connection> JDBC = Sessions.SERVER_CONNECTIONS;

    private static final ConnectionPool.Opener<Connection, SQLException> IN_PROCESS =
            () -> com.legend.testbackend.TestBackends.byDriver().open();

    // ------------------------------------------------------------------------- a server database's JDBC connections

    /** A pool is its database's URL, the identity its connections open as and their setup: a connection opened as
     *  one identity is never lent to another (the end-to-end design's database contract, "who is asking"), each is
     *  lent its own again, and a different setup is a different pool too. */
    @Test
    void aConnectionOfOneIdentityIsNeverLentToAnother() throws Exception {
        String url = poolUrl("identity");
        ConnectionPool.Lent<Connection> alice = pool.borrow(JDBC, key(url, "alice", List.of()), IN_PROCESS,
                RunScope.waitControl());
        Connection alices = alice.held();
        alice.giveBack(true);
        ConnectionPool.Lent<Connection> bob = pool.borrow(JDBC, key(url, "bob", List.of()), IN_PROCESS, RunScope.waitControl());
        try {
            assertNotSame(alices, bob.held(), "bob is not lent the connection alice's request opened");
            assertEquals(2, pool.open(JDBC, url), "a pool an identity");
            ConnectionPool.Lent<Connection> again = pool.borrow(JDBC, key(url, "alice", List.of()), IN_PROCESS,
                    RunScope.waitControl());
            try {
                assertSame(alices, again.held(), "alice is lent her own again");
                ConnectionPool.Lent<Connection> other = pool.borrow(JDBC, key(url, "alice", List.of("SELECT 1")), IN_PROCESS,
                        RunScope.waitControl());
                try {
                    assertNotSame(alices, other.held());
                    assertEquals(3, pool.open(JDBC, url), "and a pool a setup");
                } finally {
                    other.giveBack(false);
                }
            } finally {
                again.giveBack(false);
            }
        } finally {
            bob.giveBack(false);
        }
        assertEquals(0, pool.open(JDBC, url), "each given back to be closed: no place taken");
        assertTrue(alices.isClosed());
    }

    /** An idle connection found dead is closed, and the request opens one in its place: the place stays the
     *  request's, so it waits for no other and the pool holds one connection still. */
    @Test
    void aDeadIdleConnectionIsReplacedInItsPlace() throws Exception {
        String url = poolUrl("dead");
        ConnectionPool.Lent<Connection> first = pool.borrow(JDBC, key(url, "", List.of()), IN_PROCESS, RunScope.waitControl());
        Connection dead = first.held();
        first.giveBack(true);
        dead.close();              // behind the pool's back: a database restarted, a connection killed
        Thread.sleep(600);         // past the half second a connection just given back is lent unasked
        ConnectionPool.Lent<Connection> next = pool.borrow(JDBC, key(url, "", List.of()), IN_PROCESS, RunScope.waitControl());
        try {
            assertNotSame(dead, next.held());
            assertFalse(next.held().isClosed());
            assertEquals(1, pool.open(JDBC, url), "the dead one's place is the new one's");
        } finally {
            next.giveBack(false);
        }
        assertEquals(0, pool.open(JDBC, url));
    }

    /** While every place of a pool is taken, the requests that wait are served in the order they asked, each as a
     *  connection comes back (none names a wait before busy, so each waits its turn); one whose door named such a
     *  wait is refused past it and gives its place up. */
    @Test
    void aFullPoolServesItsWaitersInTheOrderTheyAsked_andRefusesOnePastTheBusyWait() throws Exception {
        String url = poolUrl("full");
        repooled(settings(1, ConnectionPool.Settings.DEFAULT.idle()));
        ConnectionPool.Lent<Connection> held = pool.borrow(JDBC, key(url, "", List.of()), IN_PROCESS, RunScope.waitControl());
        List<Integer> served = Collections.synchronizedList(new ArrayList<>());
        List<Thread> waiters = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            int n = i;
            Thread t = Thread.ofPlatform().start(() -> {
                try {
                    ConnectionPool.Lent<Connection> b = pool.borrow(JDBC, key(url, "", List.of()), IN_PROCESS,
                            RunScope.waitControl());
                    served.add(n);
                    Thread.sleep(50);
                    b.giveBack(true);
                } catch (Exception e) {
                    served.add(-1);
                }
            });
            waiters.add(t);
            awaitWaiting(t);   // each asks once the one before it waits, so the order asked is 0, 1, 2, 3
        }
        assertTrue(served.isEmpty(), "none is served while the one connection is lent: " + served);
        held.giveBack(true);
        for (Thread t : waiters) {
            t.join(10_000);
        }
        assertEquals(List.of(0, 1, 2, 3), served, "served in the order they asked");
        ConnectionPool.Lent<Connection> lent = pool.borrow(JDBC, key(url, "", List.of()), IN_PROCESS, RunScope.waitControl());
        try (var serving = RunScope.serving(new RunControl().busyAfter(Duration.ofMillis(200)))) {
            com.legend.error.Busy busy = assertThrows(com.legend.error.Busy.class,
                    () -> pool.borrow(JDBC, key(url, "", List.of()), IN_PROCESS, RunScope.waitControl()));
            assertTrue(busy.getMessage().contains("in other requests' use (1)"), busy.getMessage());
        } finally {
            lent.giveBack(false);
        }
        assertEquals(0, pool.open(JDBC, url));
    }

    /** A run's stop that comes while the borrow is in a driver's alive check (which then finds the idle connection
     *  dead) ends the borrow with the run's stop: no connection is opened after the stop, and the thread carries no
     *  interrupt out (the stop's interrupt is held off while the thread is in a driver, and sent as it leaves, so the
     *  borrow waits no more). */
    @Test
    void aStopDuringAnAliveCheckEndsTheBorrowWithoutOpeningAnother() throws Exception {
        String url = poolUrl("stop-in-check");
        AtomicInteger opens = new AtomicInteger();
        ConnectionPool.Opener<Connection, SQLException> opener = () -> {
            opens.incrementAndGet();
            return slowDeadCheck(com.legend.testbackend.TestBackends.byDriver().open());
        };
        ConnectionPool.Key key = key(url, "", List.of());
        pool.borrow(JDBC, key, opener, null).giveBack(true);
        Thread.sleep(600);   // past the half second a connection given back is lent unasked
        RunControl control = new RunControl();
        Thread stopper = stopsAfter(control, 100);
        assertThrows(RunControl.Stopped.class, () -> pool.borrow(JDBC, key, opener, control));
        stopper.join();
        assertEquals(1, opens.get(), "no connection opened after the stop");
        assertFalse(Thread.currentThread().isInterrupted(), "no interrupt carried out of the borrow");
        assertEquals(0, pool.open(JDBC, url), "the dead one closed");
    }

    /** A connection closed as it is given back while another request waits for its key: the waiter is lent the
     *  emptied place and opens a connection into it on its own thread; the library opens nothing on the thread giving
     *  back (no {@code invalidateObject}, no capacity reused on return). */
    @Test
    void aConnectionClosedWhileAnotherWaitsIsOpenedAgainByTheWaiterOnItsOwnThread() throws Exception {
        repooled(settings(1, ConnectionPool.Settings.DEFAULT.idle()));
        String url = poolUrl("replaced");
        List<Thread> openedOn = Collections.synchronizedList(new ArrayList<>());
        ConnectionPool.Opener<Connection, SQLException> opener = () -> {
            openedOn.add(Thread.currentThread());
            return com.legend.testbackend.TestBackends.byDriver().open();
        };
        ConnectionPool.Key key = key(url, "", List.of());
        ConnectionPool.Lent<Connection> held = pool.borrow(JDBC, key, opener, null);
        AtomicReference<Thread> waiterThread = new AtomicReference<>();
        Thread waiter = Thread.ofPlatform().start(() -> {
            waiterThread.set(Thread.currentThread());
            try {
                ConnectionPool.Lent<Connection> b = pool.borrow(JDBC, key, opener, null);
                b.giveBack(false);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        awaitWaiting(waiter);
        held.giveBack(false);
        waiter.join(10_000);
        assertEquals(2, openedOn.size());
        assertSame(waiterThread.get(), openedOn.get(1), "the waiter opened its own connection");
        assertEquals(0, pool.open(JDBC, url));
    }

    // ------------------------------------------------------------------------- a source of no JDBC

    /** A thing of a source that is not JDBC: open until closed, alive until killed; who opened it and on what
     *  thread. */
    static final class Handle {
        final int number;
        final Thread openedOn = Thread.currentThread();
        volatile boolean closed;
        volatile boolean killed;

        Handle(int number) {
            this.number = number;
        }
    }

    /** Opens numbered handles, counting them. */
    static final class Handles implements ConnectionPool.Opener<Handle, RuntimeException> {
        final AtomicInteger opened = new AtomicInteger();

        @Override
        public Handle open() {
            return new Handle(opened.incrementAndGet());
        }
    }

    private static final ConnectionPool.Kind<Handle> HANDLES = new ConnectionPool.Kind<>("handle",
            ConnectionPool.Shape.CONNECTIONS, h -> !h.killed && !h.closed, h -> h.closed = true);

    /** The pool keeps a source it knows only by its kind: a handle given back is lent again, one given back not to be
     *  kept is closed, one found dead is closed and its borrower opens another, and the evictor closes one idle past
     *  the idle close. */
    @Test
    void aSourceThatIsNotJdbcIsKeptByItsKindAlone() throws Exception {
        repooled(settings(8, Duration.ofMillis(300)));
        Handles handles = new Handles();
        ConnectionPool.Key key = ConnectionPool.Key.of("handles", List.of());
        ConnectionPool.Lent<Handle> first = pool.borrow(HANDLES, key, handles, null);
        Handle one = first.held();
        first.giveBack(true);
        ConnectionPool.Lent<Handle> again = pool.borrow(HANDLES, key, handles, null);
        assertSame(one, again.held(), "a handle given back is lent again");
        again.giveBack(false);
        assertTrue(one.closed, "given back not to be kept: closed");
        ConnectionPool.Lent<Handle> second = pool.borrow(HANDLES, key, handles, null);
        Handle two = second.held();
        assertEquals(2, two.number, "its place opened again by the borrower");
        second.giveBack(true);
        two.killed = true;
        Thread.sleep(600);   // past the half second a thing given back is lent unasked
        ConnectionPool.Lent<Handle> third = pool.borrow(HANDLES, key, handles, null);
        assertTrue(two.closed, "found dead: closed");
        assertEquals(3, third.held().number);
        Handle three = third.held();
        third.giveBack(true);
        assertEquals(1, pool.open(HANDLES, "handles"));
        Thread.sleep(400);   // past the idle close
        pool.evict();
        assertTrue(three.closed, "idle past the idle close: closed by the evictor");
        assertEquals(0, pool.open(HANDLES, "handles"));
    }

    // ------------------------------------------------------------------------- in-memory databases, a pool of one

    private static final ConnectionPool.Kind<Handle> DATABASES = new ConnectionPool.Kind<>("database",
            ConnectionPool.Shape.DATABASE, h -> !h.killed && !h.closed, h -> h.closed = true);

    /** A database is made once, by the first request, on its thread; a request that comes while it is made, or while
     *  it is lent, waits its turn and is lent the same one (the borrow is the turn: one request at a time); another
     *  key's request is not held up. */
    @Test
    void aDatabaseIsMadeOnceAndLentOneRequestAtATime() throws Exception {
        java.util.concurrent.CountDownLatch making = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        AtomicInteger makes = new AtomicInteger();
        ConnectionPool.Opener<Handle, RuntimeException> slowMake = () -> {
            making.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return new Handle(makes.incrementAndGet());
        };
        ConnectionPool.Key key = ConnectionPool.Key.of("db", List.of());
        AtomicReference<Handle> firsts = new AtomicReference<>();
        Thread maker = Thread.ofPlatform().start(() -> {
            ConnectionPool.Lent<Handle> lent = pool.borrow(DATABASES, key, slowMake, null);
            firsts.set(lent.held());
            lent.giveBack(true);
        });
        making.await();
        AtomicReference<Handle> seconds = new AtomicReference<>();
        Thread second = Thread.ofPlatform().start(() -> {
            ConnectionPool.Lent<Handle> lent = pool.borrow(DATABASES, key, slowMake, null);
            seconds.set(lent.held());
            lent.giveBack(true);
        });
        awaitWaiting(second);
        // another key is made and lent meanwhile
        ConnectionPool.Lent<Handle> other = pool.borrow(DATABASES, ConnectionPool.Key.of("other", List.of()),
                new Handles(), null);
        other.giveBack(true);
        release.countDown();
        maker.join(10_000);
        second.join(10_000);
        assertEquals(1, makes.get(), "made once");
        assertSame(firsts.get(), seconds.get(), "the waiter lent the one made");
        assertEquals(firsts.get().openedOn, maker, "made on its first request's thread");
    }

    /** A make that fails leaves no database: the request that waited makes it in its turn, on its own thread. */
    @Test
    void aMakeThatFailsIsItsMakers_andTheRequestThatWaitedMakesItInItsTurn() throws Exception {
        java.util.concurrent.CountDownLatch making = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch fail = new java.util.concurrent.CountDownLatch(1);
        ConnectionPool.Key key = ConnectionPool.Key.of("failing", List.of());
        Thread maker = Thread.ofPlatform().start(() -> assertThrows(IllegalStateException.class,
                () -> pool.borrow(DATABASES, key, () -> {
                    making.countDown();
                    fail.await();
                    throw new IllegalStateException("a load refused");
                }, null)));
        making.await();
        AtomicReference<Handle> made = new AtomicReference<>();
        Thread waiter = Thread.ofPlatform().start(() -> {
            ConnectionPool.Lent<Handle> lent = pool.borrow(DATABASES, key, new Handles(), null);
            made.set(lent.held());
            lent.giveBack(true);
        });
        awaitWaiting(waiter);
        fail.countDown();
        maker.join(10_000);
        waiter.join(10_000);
        assertEquals(waiter, made.get().openedOn, "the waiter made it, on its own thread");
        assertEquals(1, pool.open(DATABASES, "failing"));
    }

    /** A database given back spoiled (a load stopped part-way) is closed, and the next request makes it again; one
     *  found dead is closed and made again; one idle past the idle close is closed by the evictor, and one lent never
     *  is. */
    @Test
    void aSpoiledOrDeadDatabaseIsMadeAgain_anIdleOneClosed_aLentOneNever() throws Exception {
        repooled(settings(8, Duration.ofMillis(300)));
        Handles handles = new Handles();
        ConnectionPool.Key key = ConnectionPool.Key.of("kept", List.of());
        ConnectionPool.Lent<Handle> first = pool.borrow(DATABASES, key, handles, null);
        Handle one = first.held();
        first.giveBack(false);
        assertTrue(one.closed, "spoiled: closed as it is given back");
        ConnectionPool.Lent<Handle> second = pool.borrow(DATABASES, key, handles, null);
        Handle two = second.held();
        assertEquals(2, two.number, "made again");
        second.giveBack(true);
        two.killed = true;
        ConnectionPool.Lent<Handle> third = pool.borrow(DATABASES, key, handles, null);
        Handle three = third.held();
        assertTrue(two.closed, "found dead: closed");
        assertEquals(3, three.number, "and made again");
        Thread.sleep(400);   // lent past the idle close
        pool.evict();
        assertFalse(three.closed, "a lent one is never closed");
        third.giveBack(true);
        Thread.sleep(400);   // idle past the idle close
        pool.evict();
        assertTrue(three.closed, "an idle one is closed by the evictor");
        assertEquals(0, pool.open(DATABASES, "kept"));
    }

    /** A request for a database another request holds is refused busy past its door's wait, in the keeper's words; a
     *  request whose run is stopped while it waits ends with its stop and carries no interrupt out. */
    @Test
    void aWaitForADatabaseEndsBusyOrStopped() throws Exception {
        ConnectionPool.Key key = ConnectionPool.Key.of("held", List.of());
        ConnectionPool.Lent<Handle> held = heldElsewhere(key);
        try {
            try (var serving = RunScope.serving(new RunControl().busyAfter(Duration.ofMillis(200)))) {
                com.legend.error.Busy busy = assertThrows(com.legend.error.Busy.class,
                        () -> pool.borrow(DATABASES, key, new Handles(), RunScope.waitControl()));
                assertTrue(busy.getMessage().startsWith("the database this request reads is in another request's use"),
                        busy.getMessage());
            }
            RunControl control = new RunControl();
            Thread stopper = stopsAfter(control, 200);
            long started = System.nanoTime();
            assertThrows(RunControl.Stopped.class, () -> pool.borrow(DATABASES, key, new Handles(), control));
            stopper.join();
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5), "ended by the stop");
            assertFalse(Thread.currentThread().isInterrupted(), "no interrupt carried out of the borrow");
        } finally {
            held.giveBack(true);
        }
    }

    /** A database joined is lent for the moment of joining alone: any number are on it at once, it is made once, and
     *  one who comes while it is made waits for it past its busy wait, or until its run is stopped. */
    @Test
    void aDatabaseJoinedIsHeldByNobody_andWaitedForOnlyWhileItIsMade() throws Exception {
        java.util.concurrent.CountDownLatch making = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        AtomicInteger makes = new AtomicInteger();
        ConnectionPool.Opener<Handle, IllegalStateException> slowMake = () -> {
            making.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return new Handle(makes.incrementAndGet());
        };
        ConnectionPool.Key key = ConnectionPool.Key.of("joined", List.of());
        AtomicReference<Handle> makers = new AtomicReference<>();
        Thread maker = Thread.ofPlatform().start(() -> makers.set(pool.join(DATABASES, key, slowMake, h -> h, null)));
        making.await();
        RunControl stopped = new RunControl();
        Thread stopper = stopsAfter(stopped, 200);
        assertThrows(RunControl.Stopped.class, () -> pool.join(DATABASES, key, slowMake, h -> h, stopped));
        stopper.join();
        AtomicReference<Handle> waiters = new AtomicReference<>();
        Thread waiter = Thread.ofPlatform().start(() -> waiters.set(pool.join(DATABASES, key, slowMake, h -> h,
                new RunControl().busyAfter(Duration.ZERO))));
        awaitWaiting(waiter);
        release.countDown();
        maker.join(10_000);
        waiter.join(10_000);
        assertEquals(1, makes.get(), "made once");
        assertSame(makers.get(), waiters.get());
        assertSame(makers.get(), pool.join(DATABASES, key, slowMake, h -> h, null), "and nobody holds it");
    }

    /** A run stopped before it asks is refused at once, with its stop, though it names no wait before busy; and a run
     *  whose control no timer stops ends its wait at its bound (a connection's query timeout), with its stop for the
     *  deadline, as a wait that reads its control would: the library's one wait is bounded by the time left. */
    @Test
    void aStopBeforeTheBorrowOrABoundPassingInTheWaitEndsIt() throws Exception {
        ConnectionPool.Key key = ConnectionPool.Key.of("bounded", List.of());
        ConnectionPool.Lent<Handle> held = heldElsewhere(key);
        try {
            RunControl stopped = new RunControl();
            stopped.stop(RunControl.Reason.GONE);
            RunControl.Stopped before = assertThrows(RunControl.Stopped.class,
                    () -> pool.borrow(DATABASES, key, new Handles(), stopped));
            assertEquals(RunControl.Reason.GONE, before.reason());
            RunControl bounded = new RunControl();
            bounded.bound(Duration.ofMillis(300));
            long started = System.nanoTime();
            RunControl.Stopped atBound = assertThrows(RunControl.Stopped.class,
                    () -> pool.borrow(DATABASES, key, new Handles(), bounded));
            long took = System.nanoTime() - started;
            assertEquals(RunControl.Reason.DEADLINE, atBound.reason());
            assertTrue(took < TimeUnit.SECONDS.toNanos(5), "ended at the bound: " + took / 1_000_000 + " ms");
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            held.giveBack(true);
        }
    }

    /** Two keys are two databases; the idle ones are closed on demand (a test that deletes the file it read), and a
     *  lent one is not. */
    @Test
    void idleKeptDatabasesCloseOnDemand_andALentOneDoesNot() {
        Handles handles = new Handles();
        ConnectionPool.Key key = ConnectionPool.Key.of("file", List.of());
        ConnectionPool.Lent<Handle> first = pool.borrow(DATABASES, key, handles, null);
        Handle one = first.held();
        first.giveBack(true);
        ConnectionPool.Lent<Handle> other = pool.borrow(DATABASES, key, handles, null);
        Handle two = other.held();
        assertSame(one, two, "kept: lent again as it is");
        assertEquals(1, pool.open(DATABASES, "file"), "one a key");
        ConnectionPool.Lent<Handle> another = pool.borrow(DATABASES, ConnectionPool.Key.of("another file", List.of()),
                handles, null);
        assertNotSame(two, another.held(), "a key is a database's identity: no two keys share one");
        other.giveBack(true);
        pool.closeIdle(DATABASES);
        assertTrue(two.closed, "idle: closed on demand");
        assertFalse(another.held().closed, "lent: not closed");
        another.giveBack(true);
        assertEquals(0, pool.open(DATABASES, "file"));
    }

    /** A place whose thing is not kept (a failed open's, a spoiled one's) goes back to the key's idle places, empty,
     *  never dropped: a place coming back is what wakes the key's waiter, parked or about to park. Dropped
     *  ({@code invalidateObject}), the library made a place again only for a borrower already parked, and one between
     *  its refused make and its park waited with no place coming (the Fable review of 2026-12-21, must-fix 1). */
    @Test
    void aFailedOpensOrASpoiledThingsPlaceIsGivenBackEmpty_neverDropped() {
        ConnectionPool.Key failed = ConnectionPool.Key.of("failed open", List.of());
        assertThrows(IllegalStateException.class, () -> pool.<Handle, RuntimeException>borrow(DATABASES, failed, () -> {
            throw new IllegalStateException("the open failed");
        }, null));
        assertEquals(1, pool.idlePlaces(DATABASES, failed), "the failed open's place, back and empty");
        assertEquals(0, pool.open(DATABASES, "failed open"));
        ConnectionPool.Key spoiled = ConnectionPool.Key.of("spoiled", List.of());
        ConnectionPool.Lent<Handle> lent = pool.borrow(DATABASES, spoiled, new Handles(), null);
        lent.giveBack(false);
        assertTrue(lent.held().closed, "a spoiled one closed");
        assertEquals(1, pool.idlePlaces(DATABASES, spoiled), "its place, back and empty");
        assertEquals(0, pool.open(DATABASES, "spoiled"));
    }

    /** The same, end to end: two requests for one key nobody holds, each open failing, are each answered their own
     *  open's failure at once, never busy (with the place dropped, 20 of 20,000 such trials were answered busy). */
    @Test
    void twoFailedOpensOnAKeyNobodyHeldAreEachAnsweredTheirFailure_neverBusy() throws Exception {
        java.util.concurrent.ExecutorService two = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            int busy = 0;
            for (int trial = 0; trial < 2_000; trial++) {
                ConnectionPool.Key key = ConnectionPool.Key.of("failing " + trial, List.of());
                java.util.concurrent.CyclicBarrier together = new java.util.concurrent.CyclicBarrier(2);
                List<java.util.concurrent.Future<Boolean>> answers = new ArrayList<>();
                for (int t = 0; t < 2; t++) {
                    answers.add(two.submit(() -> {
                        together.await();
                        try {
                            pool.<Handle, RuntimeException>borrow(DATABASES, key, () -> {
                                throw new IllegalStateException("the open failed");
                            }, new RunControl().busyAfter(Duration.ofMillis(300)));
                            throw new AssertionError("an open that fails lent a database");
                        } catch (com.legend.error.Busy e) {
                            return true;
                        } catch (IllegalStateException e) {
                            assertEquals("the open failed", e.getMessage());
                            return false;
                        }
                    }));
                }
                for (java.util.concurrent.Future<Boolean> answer : answers) {
                    if (answer.get(60, TimeUnit.SECONDS)) {
                        busy++;
                    }
                }
            }
            assertEquals(0, busy, "requests on a key nobody held answered busy, not their open's failure");
        } finally {
            two.shutdownNow();
        }
    }

    /** Past the most kept (D12's 64, here 2), the idle one unused longest is closed to keep another, its place given
     *  back empty, and one lent is never closed: the count runs over until one is free (main's KeeperTest case,
     *  restored with the bound, the Fable review of 2026-12-21, must-fix 2). */
    @Test
    void pastTheMostKept_theOneUnusedLongestIsClosed() throws Exception {
        repooled(settings(8, Duration.ofHours(1), 2));
        Handles handles = new Handles();
        List<Handle> made = new ArrayList<>();
        for (String name : List.of("a", "b")) {
            ConnectionPool.Lent<Handle> lent = pool.borrow(DATABASES, ConnectionPool.Key.of(name, List.of()), handles,
                    null);
            made.add(lent.held());
            lent.giveBack(true);
            Thread.sleep(5);
        }
        ConnectionPool.Lent<Handle> c = pool.borrow(DATABASES, ConnectionPool.Key.of("c", List.of()), handles, null);
        assertTrue(made.get(0).closed, "past the most kept: the one unused longest closed");
        assertFalse(made.get(1).closed, "only as many as the count is over");
        ConnectionPool.Lent<Handle> d = pool.borrow(DATABASES, ConnectionPool.Key.of("d", List.of()), handles, null);
        assertTrue(made.get(1).closed, "the next unused one closed for the next kept");
        ConnectionPool.Lent<Handle> e = pool.borrow(DATABASES, ConnectionPool.Key.of("e", List.of()), handles, null);
        assertFalse(c.held().closed || d.held().closed || e.held().closed,
                "every one lent: none closed, the count over the most until one is free");
        e.giveBack(true);
        Thread.sleep(5);
        d.giveBack(true);
        Thread.sleep(5);
        c.giveBack(true);
        assertEquals(3, pool.open(DATABASES, "c") + pool.open(DATABASES, "d") + pool.open(DATABASES, "e"),
                "given back: kept over the most until another is kept");
        ConnectionPool.Lent<Handle> a = pool.borrow(DATABASES, ConnectionPool.Key.of("a", List.of()), handles, null);
        assertNotSame(made.get(0), a.held(), "a closed one is made again by its next request");
        assertTrue(e.held().closed && d.held().closed, "the idle ones unused longest closed, down to the most");
        assertFalse(c.held().closed, "the one used last kept");
        a.giveBack(true);
        assertEquals(2, pool.open(DATABASES, "a") + pool.open(DATABASES, "c"));
    }

    /** While many requests open new databases at once, no more than the most are kept beside those being opened and
     *  closed, though a close takes longer than an open. */
    @Test
    void whileManyOpenAtOnce_noMoreThanTheMostAreKept() throws Exception {
        int threads = 8;
        int most = 32;
        repooled(settings(8, Duration.ofHours(1), most));
        AtomicInteger live = new AtomicInteger();
        AtomicInteger worst = new AtomicInteger();
        ConnectionPool.Kind<Object> slow = new ConnectionPool.Kind<>("slow database", ConnectionPool.Shape.DATABASE,
                held -> true, held -> {
                    Thread.sleep(4);
                    live.decrementAndGet();
                });
        java.util.concurrent.ExecutorService many = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            List<java.util.concurrent.Future<?>> done = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                String thread = "slow " + t + " ";
                done.add(many.submit(() -> {
                    for (int i = 0; i < 100; i++) {
                        pool.borrow(slow, ConnectionPool.Key.of(thread + i, List.of()), () -> {
                            Thread.sleep(1);
                            worst.accumulateAndGet(live.incrementAndGet(), Math::max);
                            return new Object();
                        }, null).giveBack(true);
                    }
                    return null;
                }));
            }
            for (java.util.concurrent.Future<?> f : done) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            many.shutdownNow();
        }
        // each request opens one at a time, and closes as many as were over when it looked: those of the others that
        // had opened and not looked yet, and its own
        int mostAtOnce = most + threads + threads * (threads + 1) / 2;
        assertTrue(worst.get() <= mostAtOnce, worst.get() + " open at once of 800, the most kept " + most);
        pool.closeIdle(slow);
        assertEquals(0, live.get(), "each one kept is known to be idle, and closed");
    }

    /** Many requests opening more databases than the most, at once: once every one is given back, the next open closes
     *  down to the most. */
    @Test
    void manyRequestsPastTheMostAtOnce_theCountComesBackToTheMost() throws Exception {
        repooled(settings(8, Duration.ofHours(1), 8));
        int keys = 200;
        java.util.concurrent.ExecutorService many = java.util.concurrent.Executors.newFixedThreadPool(16);
        try {
            List<java.util.concurrent.Future<?>> done = new ArrayList<>();
            for (int t = 0; t < 16; t++) {
                done.add(many.submit(() -> {
                    java.util.concurrent.ThreadLocalRandom random = java.util.concurrent.ThreadLocalRandom.current();
                    for (int i = 0; i < 500; i++) {
                        pool.borrow(DATABASES, ConnectionPool.Key.of("many " + random.nextInt(keys), List.of()),
                                new Handles(), null).giveBack(true);
                    }
                    return null;
                }));
            }
            for (java.util.concurrent.Future<?> f : done) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            many.shutdownNow();
        }
        pool.borrow(DATABASES, ConnectionPool.Key.of("one more", List.of()), new Handles(), null).giveBack(true);
        int kept = pool.open(DATABASES, "one more");
        for (int k = 0; k < keys; k++) {
            kept += pool.open(DATABASES, "many " + k);
        }
        assertEquals(8, kept, "every one given back: the next open closes down to the most");
    }

    /** A thread that asks for a database it holds would wait for itself (one a key, lent one request at a time): it
     *  is refused at once, a defect. Given back, on any thread, the database is lent to it again (the Fable review of
     *  2026-12-21, should-fix 6). */
    @Test
    void aThreadAskingAgainForADatabaseItHoldsIsRefusedAtOnce() throws Exception {
        ConnectionPool.Key key = ConnectionPool.Key.of("held twice", List.of());
        ConnectionPool.Lent<Handle> held = pool.borrow(DATABASES, key, new Handles(), null);
        try {
            IllegalStateException twice = assertThrows(IllegalStateException.class,
                    () -> pool.borrow(DATABASES, key, new Handles(), null));
            assertTrue(twice.getMessage().startsWith("a defect: this thread already holds the database"),
                    twice.getMessage());
        } finally {
            Thread other = Thread.ofPlatform().start(() -> held.giveBack(true));
            other.join(10_000);
        }
        ConnectionPool.Lent<Handle> again = pool.borrow(DATABASES, key, new Handles(), null);
        assertSame(held.held(), again.held(), "given back on another thread: lent to this one again");
        again.giveBack(true);
    }

    // ------------------------------------------------------------------------- helpers

    /** {@code key}'s database, lent to another thread: another request's, which this thread then waits for (a thread
     *  asking again for one it holds is refused at once). */
    private ConnectionPool.Lent<Handle> heldElsewhere(ConnectionPool.Key key) throws InterruptedException {
        AtomicReference<ConnectionPool.Lent<Handle>> lent = new AtomicReference<>();
        Thread other = Thread.ofPlatform().start(() -> lent.set(pool.borrow(DATABASES, key, new Handles(), null)));
        other.join(10_000);
        return java.util.Objects.requireNonNull(lent.get(), "the other request's borrow");
    }

    private static Thread stopsAfter(RunControl control, long millis) {
        return Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                return;
            }
            control.stop(RunControl.Reason.GONE);
        });
    }

    /** Waits until {@code t} waits in the library (untimed with no busy wait: WAITING). */
    private static void awaitWaiting(Thread t) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (t.getState() != Thread.State.WAITING && t.getState() != Thread.State.TIMED_WAITING) {
            assertTrue(System.nanoTime() < deadline, t.getName() + " never waited: " + t.getState());
            Thread.sleep(1);
        }
    }

    /** {@code real}, whose alive check takes 300 ms and answers dead: a connection gone quiet. */
    private static Connection slowDeadCheck(Connection real) {
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                CommonsConnectionPoolTest.class.getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("isValid")) {
                        Thread.sleep(300);   // fails on an interrupt: none may reach it
                        return false;
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
