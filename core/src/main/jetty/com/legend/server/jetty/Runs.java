// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server.jetty;

import com.legend.base.RunControl;
import org.eclipse.jetty.io.EndPoint;
import org.eclipse.jetty.io.SelectableChannelEndPoint;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.thread.Scheduler;

import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.ClosedSelectorException;
import java.nio.channels.SelectableChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.time.Duration;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * THE RUNS THE TRANSPORT STOPS (the serving path's step 3, 2026-12-12; docs/designs/2026-12-11-serving-path.md, and D6,
 * D8 and D21 of its plan, docs/records/serving-path-2026-12-11/PLAN.md, each ruled by the user 2026-12-13). Each
 * request's run control ({@code Exchange.runControl}) is made the first time its route asks for it, and is stopped,
 * with its reason, by one of three things, each on a thread of the transport's and never the request's:
 * <ul>
 *   <li><b>Its deadline</b> ({@code --run-deadline}, D6): Jetty's scheduler stops the run that long after its route
 *       asked, and where its answer has begun the connection is closed too, which fails a write the run's thread is
 *       waiting in: the deadline runs to the answer's last byte, so it also ends a reader that is slow but never stops,
 *       which no setting of Jetty's does. A connection the run reaches that declares a {@code queryTimeOutInSeconds}
 *       makes the deadline earlier where that time from the route's asking comes first, never later (the run's
 *       bound, {@link RunControl#bound}: the serving path's follow-up, ruled by the user 2026-12-13, "1 - B
 *       yes").</li>
 *   <li><b>Its client gone</b> (D8): over HTTP/1.1 Jetty reads nothing from a connection while its handler has not
 *       asked for more, so it does not learn that a client left until the handler writes (the homework's section 8).
 *       A watch of the connection's channel of the transport's own, one thread for every connection, registered for
 *       reading while the answer is owed: readable then means the client closed, half-closed, or sent a second request
 *       before its answer (which no client of ours does), each a client gone. So is a client that sends a stray line
 *       end after its request's body (which HTTP/1.1 lets a server ignore, and no client of ours sends).</li>
 *   <li><b>The server's stop</b>: when the stop's wait for the requests inside ran out ({@code --stop-wait}), the
 *       moment Jetty stops its connector, every run still inside is stopped, before the connections close and before
 *       a thread still inside is interrupted.</li>
 * </ul>
 * The stopping thread only signals: it marks the run stopped at once ({@link RunControl#mark}), and the run's open
 * statements' cancels are sent from a thread of their own ({@link #stop}), so no transport thread waits on a driver's
 * cancel (MariaDB's opens a connection of its own to send {@code KILL QUERY}; the audit of PR #274, should-fix a). It
 * carries no row and sends no statement of the run's.
 */
final class Runs {

    private final Duration deadline;
    private final Scheduler scheduler;
    private final Set<RunControl> inside = ConcurrentHashMap.newKeySet();
    /** Set by the server's stop ({@link #stopping}), before it walks the runs inside: a run begun after it is stopped
     *  as it begins. */
    private volatile boolean stopped;
    private final Gone gone;

    Runs(Duration deadline, Scheduler scheduler) throws IOException {
        this.deadline = deadline;
        this.scheduler = scheduler;
        this.gone = new Gone();
    }

    /** The watch's thread started, with the server. */
    void start() {
        gone.start();
    }

    /** The watch's thread ended, once the server has stopped. */
    void close() {
        gone.close();
    }

    /** The server stops, its wait for the requests inside run out: every run still inside is stopped, and so is one
     *  that begins from here on ({@link #begin}: a request that was still planning as the server stopped; the audit of
     *  PR #298, should-fix 5, 2026-12-15: it was handed a control nothing stopped, and ran to its end). */
    void stopping() {
        stopped = true;
        for (RunControl run : inside) {
            stop(run, RunControl.Reason.STOPPING);
        }
    }

    /** A cancel that took longer than this was answered by nothing. The run's thread waits for a cancel under way
     *  before it ends its statement, so another over the same network would only hold up a read that has ended. */
    static final Duration ANSWERED = Duration.ofSeconds(1);

    /**
     * {@code run} marked stopped, for {@code why}, on the calling thread, and its open statements' cancels sent from a
     * thread of their own, then sent again while a statement stays open, after waits of 50, 100, 200 and 400 ms (at
     * 50, 150, 350 and 750 ms): a cancel that reached a statement before its driver began to run it is lost (DuckDB's
     * and MariaDB's return when no query runs; the audit of PR #274, should-fix b), and the next reaches it running.
     * One that nothing answered ({@link #ANSWERED}) is not sent again. A second stop of the same run is a no-op.
     */
    static void stop(RunControl run, RunControl.Reason why) {
        if (!run.mark(why)) {
            return;
        }
        Thread.ofVirtual().name("legend-run-stop").start(() -> {
            long again = 50;
            long sent = System.nanoTime();
            while (run.cancelOpen() && again <= 400 && System.nanoTime() - sent < ANSWERED.toNanos()) {
                try {
                    Thread.sleep(again);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                again *= 2;
                sent = System.nanoTime();
            }
        });
    }

    /** How many runs are inside now: those asked for and not yet ended. */
    int inside() {
        return inside.size();
    }

    /** {@code request}'s run begun, its answer {@code response}: its control, stopped from here on as this class
     *  says, until {@link Run#close}. */
    Run begin(Request request, Response response) {
        EndPoint endPoint = request.getConnectionMetaData().getConnection().getEndPoint();
        if (!(endPoint instanceof SelectableChannelEndPoint channelled)) {
            // the transport serves plain HTTP/1.1 over sockets alone: another end point is a transport defect
            throw new IllegalStateException("a run's connection is watched through its channel, and this one has"
                    + " none: " + endPoint.getClass().getName());
        }
        Expiry expiry = new Expiry(scheduler, () -> {
            if (response.isCommitted()) {
                // the answer has begun: its write, where the run's thread waits in one, fails with the connection
                endPoint.close(new TimeoutException("the run passed its deadline"));
            }
        });
        RunControl control = new RunControl(expiry);
        inside.add(control);
        if (stopped) {
            // read after the run is among those inside: the stop's walk saw it there, or this reads the stop's mark
            stop(control, RunControl.Reason.STOPPING);
        }
        control.bound(deadline);
        Runnable unwatched = gone.watch(channelled.getChannel(), control);
        return new Run(control, () -> {
            expiry.end();
            unwatched.run();
            inside.remove(control);
        });
    }

    /**
     * A run's deadline on Jetty's scheduler: set at the server's {@code --run-deadline} when the run begins, and made
     * earlier by the run's bound ({@link RunControl#bound}, a connection's {@code queryTimeOutInSeconds}), never later.
     * At its time the run is stopped for its deadline, marked before the connection's close ({@code cut}) so the write
     * that close fails is the deadline's. Once the request is over ({@link #end}) nothing is scheduled again, so no
     * deadline of a run that ended cuts the connection's next request.
     */
    private static final class Expiry implements RunControl.Timer {
        private final Scheduler scheduler;
        private final Runnable cut;
        /** The scheduled stop, its time ({@link System#nanoTime}), and whether the request is over: guarded by this. */
        private Scheduler.@com.legend.base.Nullable Task task;
        private long at;
        private boolean ended;

        Expiry(Scheduler scheduler, Runnable cut) {
            this.scheduler = scheduler;
            this.cut = cut;
        }

        @Override
        public synchronized void stopIn(RunControl run, Duration left) {
            long when = System.nanoTime() + left.toNanos();
            if (ended || (task != null && when - at >= 0)) {
                return;
            }
            if (task != null) {
                task.cancel();
            }
            at = when;
            task = scheduler.schedule(() -> expire(run), left.toNanos(), TimeUnit.NANOSECONDS);
        }

        private void expire(RunControl run) {
            synchronized (this) {
                if (ended) {
                    return;
                }
            }
            stop(run, RunControl.Reason.DEADLINE);
            cut.run();
        }

        /** The request is over: its scheduled stop cancelled, and none scheduled again. */
        synchronized void end() {
            ended = true;
            if (task != null) {
                task.cancel();
            }
        }
    }

    /** One request's run: its control, and its end. */
    static final class Run implements AutoCloseable {
        private final RunControl control;
        private final Runnable ended;

        private Run(RunControl control, Runnable ended) {
            this.control = control;
            this.ended = ended;
        }

        RunControl control() {
            return control;
        }

        /** The request is over: its deadline, its watch and its place among the runs inside, ended. */
        @Override
        public void close() {
            ended.run();
        }
    }

    /**
     * THE WATCH OF THE CLIENTS (the homework's section 8: Jetty's failure listener never fired for a client that left
     * while its handler computed; this did, at once): one selector of the transport's own, on a thread of its own,
     * each watched connection's channel registered on it for reading. A channel can be registered with more than one
     * selector, and Jetty's own reads nothing from it while the handler runs. Every change is made on the watch's
     * thread (a registration and its end are queued, and the selector woken), so no registration waits for a select.
     * The thread outlives whatever one change or one stop throws: it is logged, and every other run is still watched
     * (the audit of PR #274, must-fix 2: a registration that threw ended the thread, and no client gone was seen
     * again).
     */
    private static final class Gone implements Runnable {
        private final Selector selector;
        private final ConcurrentLinkedQueue<Runnable> changes = new ConcurrentLinkedQueue<>();
        private final Thread thread;
        private final System.Logger log = System.getLogger(Runs.class.getName());
        private volatile boolean open = true;

        Gone() throws IOException {
            this.selector = Selector.open();
            this.thread = new Thread(this, "legend-http-gone");
            this.thread.setDaemon(true);
        }

        void start() {
            thread.start();
        }

        void close() {
            open = false;
            selector.wakeup();
            try {
                thread.join(TimeUnit.SECONDS.toMillis(5));
                selector.close();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException ignoredOnClose) {
                // the selector's own close: nothing is watched any more, and nothing waits on it
            }
        }

        /** {@code channel} watched for {@code run}'s client: readable, the run is stopped as its client's gone. What
         *  is handed back ends the watch. */
        Runnable watch(SelectableChannel channel, RunControl run) {
            SelectionKey[] key = {null};
            changes.add(() -> {
                try {
                    SelectionKey last = channel.keyFor(selector);
                    if (last != null && !last.isValid()) {
                        // the same connection's last watch, cancelled and not yet deregistered (a keep-alive
                        // connection's next request): a registration throws until a select deregisters it
                        selector.selectNow();
                    }
                    key[0] = channel.register(selector, SelectionKey.OP_READ, run);
                } catch (ClosedChannelException closed) {
                    // closed before the watch began: the connection is gone with its client
                    stop(run, RunControl.Reason.GONE);
                } catch (IOException failed) {
                    throw new java.io.UncheckedIOException("the watch's selector failed", failed);
                }
            });
            selector.wakeup();
            return () -> {
                changes.add(() -> {
                    if (key[0] != null) {
                        key[0].cancel();
                    }
                });
                selector.wakeup();
            };
        }

        @Override
        public void run() {
            while (open) {
                try {
                    selector.select();
                } catch (IOException | ClosedSelectorException failed) {
                    return;
                }
                for (Runnable change = changes.poll(); change != null; change = changes.poll()) {
                    try {
                        change.run();
                    } catch (RuntimeException defect) {
                        log.log(System.Logger.Level.ERROR, "a run's client watch was not changed", defect);
                    }
                }
                for (Iterator<SelectionKey> it = selector.selectedKeys().iterator(); it.hasNext(); ) {
                    SelectionKey k = it.next();
                    it.remove();
                    boolean readable = k.isValid() && k.isReadable();
                    k.cancel();
                    if (readable) {
                        try {
                            stop((RunControl) k.attachment(), RunControl.Reason.GONE);
                        } catch (RuntimeException defect) {
                            log.log(System.Logger.Level.ERROR, "a run whose client is gone was not stopped", defect);
                        }
                    }
                }
            }
        }
    }
}
