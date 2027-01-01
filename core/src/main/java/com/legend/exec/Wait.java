// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.Nullable;
import com.legend.base.RunControl;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * THE ONE PLACE THAT WAITS (the serving path's end-to-end design, docs/designs/2026-12-14-serving-path-end-to-end.md,
 * "One place that waits"): every wait of a request for a thing it shares with other requests is a call of
 * {@link #until} -- a turn on a kept session or on the system catalog ({@link Turn}) here, and a kept file's holder, a
 * pooled connection and another request's build of the same database as keeping moves onto it. Every other blocking
 * primitive of exec, the server and its transport is a row of {@code OneWaitGuardTest}'s exact list, which says what
 * bounds it, or that nothing does yet.
 *
 * <p>A wait ends one of four ways, and no other:
 * <ol>
 *   <li><b>got</b>: what it waited for is its own ({@link #until} answers it);</li>
 *   <li><b>busy</b>: it was not free within the wait the caller allows ({@link com.legend.error.Busy}: the request is
 *       told to ask again; nothing ran for it);</li>
 *   <li><b>the run stopped</b>: its deadline passed or its client is gone ({@link RunControl.Stopped});</li>
 *   <li><b>the server stopping</b>: the same exception, its reason the server's stop.</li>
 * </ol>
 * The last two are read from the run's control every {@link #WAIT_MILLIS} while the thread waits, so a waiter leaves
 * within that of its run's stop, with one exception: while the run undoes its own work or makes the catalog
 * ({@code RunControl.undoing}) no stop is read, a wait's included. The stop is thrown once the wait's guard is left:
 * its exception reads the control's lock, which a slow cancel holds, and a waiter holding the guard meanwhile would
 * hold up the turn's holder and every other waiter (the audit of PR #305, should-fix 1). A caller with no run (a test,
 * the library's door) hands no control, and its wait ends only as got. The wait before busy is the run's caller's to
 * name on its control ({@code RunControl.busyAfter}: lite's own HTTP door says the server's {@code --busy-wait}); a run
 * that names none, legend-engine's door's among them, waits its turn (the user's ruling of 2026-12-15).
 *
 * <p><b>In the order asked.</b> Waiters are served first come, first served: a waiter keeps its place while it reads
 * its control, and one that leaves (busy, stopped) gives its place up and the next is served. A {@code lock()} nothing
 * stopped, and a loop of timed {@code tryLock}s stopped it and lost the order, each waiter that timed out joining the
 * queue again at its end (PR #276's round 11 audit, must-fix 1 and should-fix 1, 2026-12-13: six requests 20 ms apart,
 * each holding 300 ms, served as [2,3,4,1,0,5]).
 *
 * <p>An interrupt does not end a wait (it ended none of the {@code lock()}s this replaces); the thread's interrupt is
 * kept. It orders threads: it sends nothing, and no value is evaluated, produced or compared here.
 */
final class Wait {

    /** How often a waiter reads its run's control. */
    static final long WAIT_MILLIS = 100;

    private final ReentrantLock guard = new ReentrantLock();
    private final Condition changed = guard.newCondition();
    /** The waiters, in the order they asked. Guarded by {@link #guard}. */
    private final ArrayDeque<Thread> waiting = new ArrayDeque<>();

    /**
     * Waits until {@code ready} answers what this thread waits for (non-null), and answers it: got. {@code ready} is
     * asked under this wait's guard, only while this thread is the first of those waiting, so it may take what it
     * finds (mark a turn held, remove a connection from its pool); it must not block.
     *
     * <p>{@code control}, where given (the request's: {@code RunScope.waitControl}), is read every
     * {@link #WAIT_MILLIS}; its stop ends the wait ({@link RunControl.Stopped}: the run stopped, or the server
     * stopping). {@code busy}, where given, bounds the wait: a thread not served within it is refused
     * ({@link com.legend.error.Busy}, naming {@code what} it waited for), the client told to ask again after the same
     * time. With neither, the wait ends only when it is served.
     */
    <T> T until(Supplier<@Nullable T> ready, @Nullable RunControl control, @Nullable Duration busy, String what) {
        Thread me = Thread.currentThread();
        boolean interrupted = false;
        @Nullable RunControl stopped = null;
        long until = busy == null ? 0L : System.nanoTime() + busy.toNanos();
        guard.lock();
        try {
            waiting.addLast(me);
            try {
                while (true) {
                    if (waiting.peekFirst() == me) {
                        T got = ready.get();
                        if (got != null) {
                            return got;
                        }
                    }
                    long wait = TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
                    if (busy != null) {
                        long left = until - System.nanoTime();
                        if (left <= 0) {
                            throw new com.legend.error.Busy(what + ", and was not free within " + busy.toMillis()
                                    + " ms: ask again");
                        }
                        if (left < wait) {
                            wait = left;   // to the end of the wait, not past it
                        }
                    }
                    try {
                        changed.awaitNanos(wait);
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                    if (control != null && control.stopDue()) {
                        stopped = control;   // thrown below, the guard left
                        break;
                    }
                }
            } finally {
                // served, or its place given up: either way the next waiter may now be first, and may be ready
                waiting.remove(me);
                changed.signalAll();
            }
        } finally {
            guard.unlock();
            if (interrupted) {
                me.interrupt();
            }
        }
        if (stopped != null) {
            stopped.check();
        }
        throw new IllegalStateException("a wait left for its run's stop, and the run's control did not stop it");
    }

    /** Lets {@code time} pass, or less where {@code control}'s stop comes first, which ends it as it ends a wait
     *  ({@link RunControl.Stopped}). */
    static void pause(Duration time, RunControl control) {
        Wait nobodys = new Wait();
        boolean interrupted = false;
        long until = System.nanoTime() + time.toNanos();
        long read = TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
        nobodys.guard.lock();
        try {
            for (long left = time.toNanos(); left > 0 && !control.stopDue(); left = until - System.nanoTime()) {
                try {
                    nobodys.changed.awaitNanos(left < read ? left : read);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            nobodys.guard.unlock();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        control.check();
    }

    /** {@code change} made under this wait's guard, to what its waiters' {@code ready} reads; the waiters are woken to
     *  read it again. It must not block. */
    <T> T change(Supplier<T> change) {
        guard.lock();
        try {
            return change.get();
        } finally {
            changed.signalAll();
            guard.unlock();
        }
    }

    /** {@code read} answered under this wait's guard; no waiter is woken. It must not block. */
    <T> T read(Supplier<T> read) {
        guard.lock();
        try {
            return read.get();
        } finally {
            guard.unlock();
        }
    }

    /**
     * One request's turn at a time on a kept session ({@link Sessions#locked}) or on the system catalog
     * ({@code SystemDatabase}): the requests served in the order they asked, each wait a {@link Wait#until}. A thread
     * holding the turn takes it again at once (a request's nested views of its own session).
     */
    static final class Turn {

        private final Wait wait = new Wait();
        /** The thread whose turn it is, or null. Guarded by {@link #wait}. */
        private @Nullable Thread holder;
        /** How many times {@link #holder} took it without giving it back. Guarded by {@link #wait}. */
        private int holds;

        /** The turn taken by this thread, the wait stopped with {@code control} where it is given and never refused
         *  as busy. */
        void take(@Nullable RunControl control) {
            take(control, null);
        }

        /**
         * The turn taken by this thread: at once where it holds it already, else after every thread that asked before
         * it. {@code control} and {@code busy} are {@link Wait#until}'s: a stop ends the wait, and a thread not served
         * within {@code busy} is refused (the serving path's D13: a request of lite's own API finding its kept database
         * in another's use is told to come back, not held).
         */
        void take(@Nullable RunControl control, @Nullable Duration busy) {
            Thread me = Thread.currentThread();
            boolean again = wait.read(() -> {
                if (holder != me) {
                    return false;
                }
                holds++;
                return true;
            });
            if (again) {
                return;
            }
            wait.until(() -> {
                if (holder != null) {
                    return null;
                }
                holder = me;
                holds = 1;
                return me;
            }, control, busy, "the database this request reads is in another request's use");
        }

        /** The turn given back by the thread holding it, once for each {@link #take}; the next waiter is served after
         *  the last. Refused for a thread that does not hold it. */
        void give() {
            Thread me = Thread.currentThread();
            wait.change(() -> {
                if (holder != me) {
                    throw new IllegalStateException("a turn given back by a thread that does not hold it");
                }
                if (--holds == 0) {
                    holder = null;
                }
                return me;
            });
        }

        /** Whether this thread holds the turn. */
        boolean heldByCurrentThread() {
            Thread me = Thread.currentThread();
            return wait.read(() -> holder == me);
        }
    }
}
