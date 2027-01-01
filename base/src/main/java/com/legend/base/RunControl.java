package com.legend.base;

/**
 * A RUN'S CONTROL (the serving path's step 3, 2026-12-12; docs/designs/2026-12-11-serving-path.md, D7 and D21 of its
 * plan, docs/records/serving-path-2026-12-11/PLAN.md): what a run's caller hands its entry beside its data, so that the
 * run can be told to stop, with the reason, by a thread that is not the run's: the transport's when the run's deadline
 * passes, when its client is gone, or when the server stops. It is data the caller sets and the run reads; it decides
 * no value.
 *
 * <p><b>The second thread only signals</b> (D21, ruled by the user 2026-12-13: an exception named in the
 * plan-and-result model's Q4, "one thread of control", and outside {@link RunScope}'s rule 3, a thread's own
 * scope). {@link #stop} carries no row and
 * sends no statement: it marks the run stopped ({@link #mark}) and calls each {@link Cancel} the run's thread
 * registered for the statements it has open ({@link #cancelOpen}), which only signal the driver (JDBC's
 * {@code Statement.cancel}).
 * The two are apart so that a transport marks a stop on its own thread at once and sends the cancels from another: a
 * driver's cancel can open a connection of its own (MariaDB's sends {@code KILL QUERY}), which no transport thread
 * waits on (the audit of PR #274, should-fix a). The run's
 * own thread still does every read and write: it reads the mark between rows ({@link #check}), so a read the driver's
 * cancel does not end (PostgreSQL's by cursor, between two fetches: the plan's homework, HOMEWORK.md 18) ends at the
 * next row, and a failure it meets once stopped is the stop's ({@link #stoppedBy}): why a run stopped comes from its
 * control, never from the failure (a driver's cancel and its timeout fail alike).
 *
 * <p>A run outside a server (a test, the library's door) is given a control its caller keeps no reference to, so
 * no other thread stops it: an ordinary control, no flag (the audit of PR #274, should-fix g: until then a flag made it
 * a control that refused a stop and watched nothing). What differs is only how a bound is kept (below): a control made
 * without a {@link Timer} reads the clock itself.
 *
 * <p>What undoes the run's own work on its session (a file load's reset, a script's abort, a savepoint's rollback, a
 * raise's read-back and reset) is sent inside {@link #undoing}: neither refused nor cancelled, so a stopped run still
 * leaves its session as it found it (the audit of PR #274, should-fix c). So is the one thing a run makes for the whole
 * process, the system catalog's first make (its ONCE loads), which a stop would leave half made for every later run:
 * the run's stop is read once it is made (PR #276's round 12 audit, must-fix 1).
 *
 * <p><b>A bound</b> ({@link #bound}): a connection the run reaches may declare a {@code queryTimeOutInSeconds}, and the
 * run is then stopped at its deadline or at that time from the control's making, whichever comes first, for its
 * DEADLINE (the serving path's follow-up, ruled by the user 2026-12-13: "1 - B yes"; register row
 * {@code connection-query-timeout-bounds-the-run}). A control its caller made with a {@link Timer} (the server's
 * transport's) hands the bound to the timer, which stops the run, its statement cancelled, as at the deadline; one
 * made without (a test, the library's door, where nothing else stops a run) reads the clock itself, between rows and
 * before each statement, and so does not cancel a statement the database is working on.
 *
 * <p>JDK-only, as base is, and within what the WebAssembly planner's class library has (no planner path reaches it).
 */
public final class RunControl {

    /** Why a run was stopped. */
    public enum Reason {
        /** Its deadline passed ({@code --run-deadline}): the answer was not whole by then. */
        DEADLINE("it ran past its deadline"),
        /** The server is stopping, and its wait for the requests inside ran out ({@code --stop-wait}). */
        STOPPING("the server is stopping"),
        /** Its client is gone: the connection was closed before the answer was whole. */
        GONE("its client is gone");

        private final String said;

        Reason(String said) {
            this.said = said;
        }

        /** The reason in words: "it ran past its deadline". */
        public String said() {
            return said;
        }
    }

    /** What signals the driver to stop the statement the run's thread has open: called once, from the stopping
     *  thread. */
    @FunctionalInterface
    public interface Cancel {
        void cancel() throws Exception;
    }

    /** A statement's registration ({@link #watch}), ended when the statement closes. */
    public interface Watch extends AutoCloseable {
        @Override
        void close();
    }

    /** A run stopped by its control: the reason, and the failure the run met where it met one. */
    public static final class Stopped extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final Reason reason;

        Stopped(Reason reason, @Nullable Throwable met) {
            super("the run was stopped: " + reason.said(), met);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** What stops a run at its deadline, of the control's maker's (the server's transport): told when a bound makes
     *  the deadline earlier. */
    @FunctionalInterface
    public interface Timer {
        /** {@code run} is to be stopped, for its deadline ({@link Reason#DEADLINE}), {@code left} from now at the
         *  latest: never later than the timer would stop it already. The control calls it on the run's thread. */
        void stopIn(RunControl run, java.time.Duration left);
    }

    private static final Watch UNWATCHED = () -> { };

    /** Why the run was stopped, or null while it was not; read on the run's thread between rows, without a lock. */
    private final java.util.concurrent.atomic.AtomicReference<@Nullable Reason> reason =
            new java.util.concurrent.atomic.AtomicReference<>();
    /** The cancels of the run's open statements, in the order they opened (one, unless a statement is sent while
     *  another's rows are read); guarded by this. */
    private final java.util.ArrayList<Cancel> open = new java.util.ArrayList<>(2);
    /** A cancel that failed, kept for the run's stop to carry; guarded by this. */
    private @Nullable Exception cancelFailed;
    /** How deep the run's thread is in {@link #undoing}: read and written by the run's thread alone. */
    private int undoing;
    /** When the control was made ({@link System#nanoTime}): a bound counts from it. */
    private final long made = System.nanoTime();
    /** The run's bound, a {@link System#nanoTime} instant, or null while it has none ({@link #bound}). */
    private final java.util.concurrent.atomic.AtomicReference<@Nullable Long> boundAt =
            new java.util.concurrent.atomic.AtomicReference<>();
    /** What stops the run at its deadline, of the control's maker's, or null where nothing does but the control. */
    private final @Nullable Timer timer;
    /** How long the run waits for a database other runs hold before it is refused as busy, or null while its caller
     *  named no such wait ({@link #busyAfter}). */
    private volatile java.time.@Nullable Duration busy;

    /** A control: stopped by whoever holds it ({@link #stop}, or {@link #mark} and {@link #cancelOpen}); a bound read
     *  from the clock by the run's thread ({@link #bound}). */
    public RunControl() {
        this.timer = null;
    }

    /** A control whose maker stops the run at its deadline with {@code timer}, which is told a bound
     *  ({@link #bound}). */
    public RunControl(Timer timer) {
        this.timer = java.util.Objects.requireNonNull(timer, "timer");
    }

    /**
     * The run refused as busy once it has waited {@code wait} for a database other runs hold (a kept in-memory
     * database in another's turn, a server database's pool with every connection lent): its caller's to say, as its
     * deadline is, data the run reads and no value. Lite's own HTTP door says the server's {@code --busy-wait}; a
     * caller that says none (legend-engine's door, the library's, a test's) waits its turn until its run is stopped
     * (the serving path's D13, ruled by the user 2026-12-15). Answers this control.
     */
    public RunControl busyAfter(java.time.Duration wait) {
        if (wait.isNegative()) {
            throw new IllegalArgumentException("a run's wait before busy is no less than none: " + wait);
        }
        this.busy = wait;
        return this;
    }

    /** {@link #busyAfter}'s wait, or null: the run waits its turn. */
    public java.time.@Nullable Duration busy() {
        return busy;
    }

    /** How long until the run's bound stops it where only the run's thread reads the clock (a control with no timer, a
     *  bound set: {@link #bound}), none where it has passed; null where a timer stops the run or no bound is set. For a
     *  wait that reads no clock of its own (a pooling library's), so it ends at the bound as one that reads
     *  {@link #stopDue} would. */
    public java.time.@Nullable Duration untilBound() {
        return timer == null ? left() : null;
    }

    /** How long until the run's timer stops it and its open statement is cancelled, none where that has passed; null
     *  where no timer does. For a wait that a cancel may never end: a read on a network that lost the database. */
    public java.time.@Nullable Duration untilCancelled() {
        return timer == null ? null : left();
    }

    private java.time.@Nullable Duration left() {
        Long at = boundAt.get();
        return at == null ? null : java.time.Duration.ofNanos(Math.max(0L, at - System.nanoTime()));
    }

    /**
     * The run bounded to {@code within} from the control's making (its maker's deadline, a connection's
     * {@code queryTimeOutInSeconds}): from then on it is stopped, for its deadline, at the bound where that comes before
     * the deadline it has. A later bound only ever makes it earlier. On the run's thread: the control's timer is told, or,
     * where it has none, the run's thread stops at its next row or statement once the bound has passed ({@link #check}).
     */
    public void bound(java.time.Duration within) {
        if (within.isNegative()) {
            throw new IllegalArgumentException("a run's bound is a time to come: " + within);
        }
        long at = made + within.toNanos();
        Long was = boundAt.getAndAccumulate(at, (old, now) -> old == null || now - old < 0 ? now : old);
        if (was != null && at - was >= 0) {
            return;
        }
        if (timer != null) {
            timer.stopIn(this, java.time.Duration.ofNanos(Math.max(0, at - System.nanoTime())));
        }
    }

    /**
     * Tells the run to stop, for {@code why}, and cancels its open statements here: {@link #mark}, then
     * {@link #cancelOpen}, on the calling thread. From any thread; a second stop is a no-op, the first reason the
     * run's.
     */
    public void stop(Reason why) {
        if (mark(why)) {
            cancelOpen();
        }
    }

    /**
     * Marks the run stopped, for {@code why}, and sends nothing: from here on the run's thread stops at its next row or
     * statement, and a failure it meets is the stop's ({@link #stoppedBy}). True for the first mark; a later one is a
     * no-op, answering false.
     */
    public boolean mark(Reason why) {
        return reason.compareAndSet(null, why);
    }

    /**
     * The run's open statements cancelled, the last opened first, once the run is marked stopped; a cancel that fails
     * is kept, and the run still stops at its next row or statement. Under this control's lock, so no statement is
     * closed while it is cancelled: its watch's close waits, and a driver's cancel never reaches the session after its
     * statement closed (MariaDB's {@code KILL QUERY} would end whatever ran there next). Sent again by a transport
     * while a statement stays open (a cancel that reached a statement before its driver began to run it is lost: the
     * audit of PR #274, should-fix b). Answers whether any statement was open.
     */
    public boolean cancelOpen() {
        if (reason.get() == null) {
            throw new IllegalStateException("statements cancelled on a run that was not stopped");
        }
        synchronized (this) {
            for (int i = open.size() - 1; i >= 0; i--) {
                try {
                    open.get(i).cancel();
                } catch (Exception failed) {
                    if (cancelFailed == null) {
                        cancelFailed = failed;
                    } else {
                        cancelFailed.addSuppressed(failed);
                    }
                }
            }
            return !open.isEmpty();
        }
    }

    /** Why the run was stopped, or null while it was not. */
    public @Nullable Reason reason() {
        return reason.get();
    }

    /**
     * The run's thread opens a statement: {@code cancel} is what a stop calls while it is open. Refused by the run's
     * stop ({@link Stopped}) where the run was stopped already: a stopped run sends no further statement, but what
     * undoes its own work ({@link #undoing}), which is neither refused nor watched.
     */
    public Watch watch(Cancel cancel) {
        if (undoing > 0) {
            return UNWATCHED;
        }
        passed();
        synchronized (this) {
            if (reason.get() != null) {
                throw stopped(null);
            }
            open.add(cancel);
        }
        return () -> {
            synchronized (this) {
                open.remove(cancel);
            }
        };
    }

    /** The run's thread, between rows and before it sends a statement: its stop ({@link Stopped}) once it was told
     *  to stop, but inside {@link #undoing}. */
    public void check() {
        if (undoing == 0) {
            passed();
            if (reason.get() != null) {
                throw stopped(null);
            }
        }
    }

    /** Whether {@link #check} would stop the run now, read without this control's lock: for the run's thread while it
     *  holds a lock of its own ({@code exec.Wait}'s waiter, under the wait's guard), which leaves that lock and then
     *  calls {@link #check}. The stop's exception reads this control's lock, which {@link #cancelOpen} holds across the
     *  drivers' cancels (the audit of PR #305, should-fix 1, 2026-12-15). */
    public boolean stopDue() {
        if (undoing != 0) {
            return false;
        }
        passed();
        return reason.get() != null;
    }

    /** Where the control has no timer and its bound has passed, the run marked stopped for its deadline: read from
     *  the clock by the run's thread, only where a bound was set. */
    private void passed() {
        if (timer == null && reason.get() == null) {
            Long at = boundAt.get();
            if (at != null && System.nanoTime() - at >= 0) {
                mark(Reason.DEADLINE);
            }
        }
    }

    /** While what this hands back is open, the run's thread sends what undoes its own work on its session: its
     *  statements neither refused nor watched, its rows read to their end. On the run's thread alone. */
    public Undoing undoing() {
        undoing++;
        return () -> undoing--;
    }

    /** What {@link #undoing} hands back. */
    public interface Undoing extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * {@code met}, a failure the run's thread met, as the run's stop where the run was stopped ({@link Stopped},
     * {@code met} its cause), or null where it was not: the stop is why the run ended, whatever the driver said.
     */
    public @Nullable Stopped stoppedBy(Throwable met) {
        if (met instanceof Stopped already) {
            return already;
        }
        passed();
        return reason.get() == null ? null : stopped(met);
    }

    private Stopped stopped(@Nullable Throwable met) {
        Reason why = java.util.Objects.requireNonNull(reason.get(), "stopped with no reason");
        Stopped s = new Stopped(why, met);
        Exception failed;
        synchronized (this) {
            failed = cancelFailed;
        }
        if (failed != null) {
            s.addSuppressed(failed);
        }
        return s;
    }
}
