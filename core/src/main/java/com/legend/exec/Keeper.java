// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.Nullable;
import com.legend.base.RunControl;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * THE ONE KEEPER (the serving path's step 6; D35, ruled 2026-12-13: "one keeper for files and in-memory databases";
 * its end-to-end design, docs/designs/2026-12-14-serving-path-end-to-end.md, "Keeping: one keeper, three small
 * policies"): what the process keeps open across requests, because opening it costs a request more than its query.
 *
 * <p><b>What every kept thing shares is here, once:</b> the limits ({@link Limits}); the idle close (D12, ruled
 * 2026-12-13, "1 - okay idle": "close those idle for 10 minutes, since the server can't know when a client is done");
 * the cap, at most {@link Limits#most} kept at once, the one unused longest closed first and one in use never; the one
 * sweep, every {@link #SWEEP}; and the wait: a request waits for a kept thing only in {@link Wait#until}, which reads
 * its run's control and ends got, busy, stopped or with the server's stop. Nothing here holds a lock of its own: each
 * kept thing's state is read and changed under its {@link Wait}'s guard, in a step that opens, closes and sends
 * nothing, and every open and close is made outside it.
 *
 * <p><b>What differs is a policy a kind</b> ({@link Kind}), each the way a database gives its sessions:
 * <ul>
 *   <li><b>A database file</b> ({@link #lease}; D27, ruled 2026-12-13: "a file kept open across requests, closed when
 *       idle, opened read-only where lite only reads"): held open by one connection of the keeper's, the file's
 *       HOLDER, beside which every session opens a connection of its own and closes it with the session. Until then
 *       the database was opened and closed once a request, and a short query could fail where requests overlapped
 *       ("Unique file handle conflict", HOMEWORK.md 15 (c)); with one connection to the file held, none did, and the
 *       queries ran 13 to 36% more a second (knee/runs.txt, run 5).</li>
 *   <li><b>An in-memory database</b> ({@link Databases#lend}): a project's, a plan's own or a named one, made once from
 *       its target's loads by the first request that needs it and lent to each after it; one closed is made again
 *       from the same loads by the next request that needs it (they are what its key names, so it holds what it held:
 *       PlanSessions.projectKey). A request on a kept in-memory database takes its turn on it ({@link Sessions#lent}),
 *       one at a time, and waits for it at most the wait its run's caller named, then is answered busy (D13:
 *       {@code RunControl.busyAfter}, which lite's own HTTP door says; a run that names none waits its turn).</li>
 *   <li><b>A server database's pool</b> ({@link #borrow}; docs/designs/2026-12-13-server-database-pool.md): its
 *       connections kept between requests, each set up once as it opens, lent to one request at a time, by the
 *       database's URL, the identity its connections open as and their setup.</li>
 * </ul>
 *
 * <p>Nothing here retries (invariant 4): an open the driver refuses is the run's failure, as it was. It opens and
 * closes connections and counts who uses them; it sends no statement, and no value is evaluated, produced or compared.
 */
final class Keeper {

    private Keeper() {
    }

    /**
     * What the keeper keeps and how long (the serving path's D12 and D13): {@code idle}, how long a thing kept waits
     * with no request using it before it is closed (D12, ruled at 10 minutes), a pooled connection too; {@code most}, how
     * many things it keeps at once, files and in-memory databases together, before it closes the one unused longest to
     * keep another (D12's cap: a count, since every in-memory DuckDB is an engine of its own); {@code connections},
     * how many connections a server database's pool holds at most, lent and idle together; {@code lifetime}, how
     * long a pooled connection serves at most (HikariCP's 30 minutes, read in its 7.0.2 sources, 2026-12-13; not its
     * random part of up to a quarter less, which spreads the reopening of connections opened together: exec draws no
     * random value, and a pool here opens a connection only for a request that finds none idle). How long a request
     * waits for a database other requests hold before it is answered busy (D13) is no limit of the keeper's: it is
     * the request's own, said by its door on its run's control ({@code RunControl.busyAfter}; ruled 2026-12-15).
     */
    record Limits(Duration idle, int most, int connections, Duration lifetime) {

        /** The limits unless the server's settings name others: 10 minutes, 64 things, 8 connections a server
         *  database, 30 minutes a connection. */
        static final Limits DEFAULT = new Limits(Duration.ofMinutes(10), 64, 8, Duration.ofMinutes(30));

        Limits {
            if (idle.isNegative() || most < 1 || connections < 1 || lifetime.isNegative()) {
                throw new IllegalArgumentException("the keeper's limits: an idle close and a connection's lifetime of"
                        + " no less than none, one thing kept and one connection a database at least; not "
                        + idle + ", " + most + ", " + connections + ", " + lifetime);
            }
        }
    }

    /** The limits in force: {@link Limits#DEFAULT} unless set ({@link #limits(Limits)}). */
    private static final AtomicReference<Limits> LIMITS = new AtomicReference<>(Limits.DEFAULT);

    /** The limits in force. */
    static Limits limits() {
        return LIMITS.get();
    }

    /** Sets the limits in force, from now on, and gives back those they replace. */
    static Limits limits(Limits next) {
        return LIMITS.getAndSet(java.util.Objects.requireNonNull(next, "next"));
    }

    /** The memory an in-process engine may take, in bytes: four fifths of the machine's memory (what DuckDB takes for
     *  one engine by default, measured 2026-12-13: 10.6 GiB of the 13,674 MiB a container had) shared
     *  {@link com.legend.base.EngineShare#ways} ways; 0 where nothing shares it (the database's own default). */
    static long engineMemory() {
        int engines = com.legend.base.EngineShare.ways();
        if (engines == 0) {
            return 0L;
        }
        long machine = ((com.sun.management.OperatingSystemMXBean)
                java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize();
        return machine / 5 * 4 / engines;
    }

    /** A folder of an in-process engine's own to spill to past its memory, so a load or a sort past it spills and does
     *  not fail (measured 2026-12-13: with none, a load past the limit was refused, "Out of Memory Error"; with one, it
     *  spilled and a full sort over it ended): under the system's temporary folder, never the process's working one
     *  (DuckDB's default, {@code .tmp}). The database makes it where it first spills, and removes it when it closes;
     *  the folder it sits in is made here (the database makes only the last). */
    static String spillFolder() {
        java.nio.file.Path parent = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "legend-lite-duckdb");
        try {
            java.nio.file.Files.createDirectories(parent);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("the folder in-process databases spill to: " + parent, e);
        }
        return parent.resolve(ProcessHandle.current().pid() + "-" + SPILLS.incrementAndGet()).toString();
    }

    /** The engines given a spill folder so far in this process: each folder's own number. */
    private static final AtomicLong SPILLS = new AtomicLong();

    // ------------------------------------------------------------------------- what every kept thing shares

    /** One way of keeping, as the sweep and the cap see it: a policy. */
    private interface Kind {

        /** How many of its things count toward {@link Limits#most}: an engine each (a pooled connection is none). */
        int kept();

        /** Its things no request uses, added to {@code into}: each with when it was last used and its close. */
        void idle(List<Idle> into);

        /** What it closes when idle outside the count; nothing, unless it keeps such a thing (a pool's connections). */
        default void swept(long idleNanos) {
        }
    }

    /** Something kept that no one uses: when it was last used, and its close where no one has used it for the
     *  nanoseconds given (true where it closed). */
    private record Idle(long since, LongPredicate close) {
    }

    /** Every policy, for the sweep and the count: the files' and the pools', and each kind of in-memory database as
     *  it is declared ({@link Databases}). */
    private static final CopyOnWriteArrayList<Kind> KINDS = new CopyOnWriteArrayList<>(
            List.of(new Files(), new Pools()));

    /** How often what is kept is looked over for something idle past {@link Limits#idle}, and the count past
     *  {@link Limits#most}. */
    private static final Duration SWEEP = Duration.ofMinutes(1);

    /** Whether the sweep's thread runs: started at the first thing kept. */
    private static final AtomicBoolean SWEEPING = new AtomicBoolean();

    /** The control of the request this thread serves, inside its run or before its run enters (the answer's session
     *  is opened before the plan's run: ProductRun sets it), so a wait here is stopped with the run; null for a
     *  caller with no run (a test, the library's door). */
    private static @Nullable RunControl control() {
        return com.legend.base.RunScope.waitControl();
    }

    /** How many things are kept: the in-memory databases made or being made, and the files with a holder open. */
    static int kept() {
        int count = 0;
        for (Kind kind : KINDS) {
            count += kind.kept();
        }
        return count;
    }

    /** Everything kept that no one uses, of every kind. */
    private static List<Idle> idle() {
        List<Idle> idle = new ArrayList<>();
        for (Kind kind : KINDS) {
            kind.idle(idle);
        }
        return idle;
    }

    /** While more than {@link Limits#most} things are kept, the one unused longest closed. Where every one is in use,
     *  more stay kept until they are not: a request is never refused for the count (the server's {@code --max-queries}
     *  bounds the requests that hold one). */
    static void capped() {
        int most = LIMITS.get().most();
        while (kept() > most) {
            List<Idle> idle = idle();
            boolean closed = false;
            // the one unused longest first; one taken again meanwhile (it does not close) passed over for the next
            while (!closed && !idle.isEmpty()) {
                int oldest = 0;
                for (int i = 1; i < idle.size(); i++) {
                    if (idle.get(i).since() - idle.get(oldest).since() < 0) {
                        oldest = i;
                    }
                }
                closed = idle.remove(oldest).close().test(0L);
            }
            if (!closed) {
                return;
            }
        }
    }

    /** Closes everything kept that no one has used for {@link Limits#idle}, then what is past {@link Limits#most}: the
     *  sweep's work, and a test's way to run it now. */
    static void sweep() {
        long idleNanos = LIMITS.get().idle().toNanos();
        for (Idle i : idle()) {
            i.close().test(idleNanos);
        }
        capped();
        // what is kept outside the count (a server database's pooled connections: a connection is no engine)
        for (Kind kind : KINDS) {
            kind.swept(idleNanos);
        }
    }

    /** Starts the sweep's one daemon thread at the first thing kept: every {@link #SWEEP}, {@link #sweep}. The thread
     *  is the keeper's own and serves no request: its sleep between sweeps is the one blocking call of this class
     *  ({@code OneWaitGuardTest}'s row). */
    private static void sweeping() {
        if (SWEEPING.getAndSet(true)) {
            return;
        }
        Thread.ofPlatform().daemon().name("legend-lite keeper").start(() -> {
            for (;;) {
                try {
                    Thread.sleep(SWEEP);
                } catch (InterruptedException e) {
                    return;
                }
                // a holder or a database that failed to close is dropped as one that closed: the product writes no log
                // of its own (the stderr census is frozen), and the next request that needs it opens it anew
                sweep();
            }
        });
    }

    // ------------------------------------------------------------------------- policy 1: a database file

    /** Each kept file by its path, as its connection names it: two spellings of one file (a relative path and an
     *  absolute one) are two entries on one database, and the database refuses the second's holder where its mode
     *  differs, the run's failure. An entry stays when its holder closes (an empty state): a file a server reads is one
     *  of the few its runtimes name (the round 9 audit's nits). */
    private static final ConcurrentHashMap<String, KeptFile> FILES = new ConcurrentHashMap<>();

    /** A file's state: its holder (null: none open), whether the holder is read-write, the sessions open on it or
     *  opening, when its last session closed (nanoseconds, {@link System#nanoTime}), and whether its holder is being
     *  opened or closed (outside the guard, by one thread: no other acts on the holder until it is done). */
    record State(@Nullable Holder holder, boolean writable, int sessions, long idleSince, boolean changing) {
        static final State NONE = new State(null, false, 0, 0L, false);

        State sessions(int delta) {
            int open = sessions + delta;
            return new State(holder, writable, open, open == 0 ? System.nanoTime() : idleSince, changing);
        }

        /** The holder now {@code holder}, its change done. */
        State held(@Nullable Holder holder, boolean writable) {
            return new State(holder, writable, sessions, System.nanoTime(), false);
        }

        /** The holder being opened or closed, outside the guard. */
        State beingChanged() {
            return new State(holder, writable, sessions, idleSince, true);
        }
    }

    /** One file: its state, read and changed only under its wait's guard; its waiters woken by every change. */
    private static final class KeptFile {
        final Wait waits = new Wait();
        final AtomicReference<State> state = new AtomicReference<>(State.NONE);

        /** The state changed by {@code step}, under the guard; the state it is now. */
        State update(UnaryOperator<State> step) {
            return waits.change(() -> state.updateAndGet(step));
        }
    }

    /** A session's place on a file, taken in its turn: the mode its connection opens in, and, where this session opens
     *  the file's holder first ({@code opens}), the holder it closes before that (one in the other mode that no
     *  session used), or null; where it joins a holder open already, that holder ({@code joined}), which stays open
     *  while the place is held. */
    private record Place(boolean writable, boolean opens, @Nullable Holder closing, @Nullable Holder joined) {
    }

    /** A kept file's holder (D27): the file opened in one mode by its connector ({@link DatabaseConnector#keepFile}),
     *  through its database's own library (the serving path's phase 6, 2026-12-15: DuckDB's, through its C library;
     *  until then a JDBC connection the driver's properties opened). Each session on the file is a session of its own
     *  beside it ({@link #connect}), sharing its engine; closing the holder lets the file go. A failure of either is a
     *  {@link com.legend.error.DataError}. */
    interface Holder {
        /** A session of its own on the held file, owned: closing it closes its connection alone. */
        Sessions.Session connect();

        /** The file let go (a database's close checkpoints it). */
        void close();
    }

    /** A session's own session on a kept file: closing it closes the session and returns its place (once). */
    static final class Lease implements AutoCloseable {
        private final KeptFile file;
        private final Sessions.Session session;
        private final AtomicBoolean open = new AtomicBoolean(true);

        private Lease(KeptFile file, Sessions.Session session) {
            this.file = file;
            this.session = session;
        }

        Sessions.Session session() {
            return session;
        }

        @Override
        public void close() {
            if (!open.compareAndSet(true, false)) {
                return;
            }
            try {
                session.close();
            } finally {
                file.update(s -> s.sessions(-1));
            }
        }
    }

    /**
     * A session of a request's own on the file {@code url} names (its path), held open by its holder. READ-ONLY WHERE LITE
     * ONLY READS: the holder is opened read-only for a session that reads, so another program may read the file while
     * it is kept and none may write it (HOMEWORK.md 23). A write's is read-write: it waits until no session reads the
     * file read-only (the database refuses a holder in a mode other than the one open). While the holder is
     * read-write and a session is open on it, a session that reads joins it; the first read to find no session open
     * on it opens the file read-only again. The holder in each mode is {@code connector}'s ({@link
     * DatabaseConnector#keepFile}).
     *
     * <p>The sessions take their places in the order they asked ({@link Wait#until}), so a read that comes while a
     * write waits is served after it, and the write is not passed by reads for ever. A place is taken under the file's
     * guard, in a step that opens nothing; the holder is opened and closed, and the session's own connection opened,
     * outside it (a close checkpoints the file, an open reads it), the state marked changing meanwhile, so no session
     * waits out a checkpoint holding the guard (the self-check before #276's fourth audit, 2026-12-13). The wait is
     * stopped with the request's run and is never refused as busy.
     */
    static Lease lease(String url, DatabaseConnector connector, boolean writes) {
        KeptFile file = FILES.computeIfAbsent(url, u -> new KeptFile());
        sweeping();
        Place place = file.waits.until(() -> {
            State s = file.state.get();
            if (s.changing()) {
                return null;   // another session opens or closes the holder: wait for it to be done
            }
            // a write joins a read-write holder; a read joins a read-only one, or a read-write one while a session
            // is open on it
            if (s.holder() != null && (s.writable() ? writes || s.sessions() > 0 : !writes)) {
                file.state.set(s.sessions(1));
                return new Place(s.writable(), false, null, s.holder());
            }
            // free to open in the mode asked: none held, or one in the other mode no session uses (a read-write holder
            // no session uses is opened again read-only for a read: the round 9 audit's should-fix 1)
            if (s.holder() == null || s.sessions() == 0) {
                file.state.set(s.sessions(1).beingChanged());
                return new Place(writes, true, s.holder(), null);
            }
            return null;   // a write waiting for the file's read-only sessions to close
        }, control(), null, "the database file " + url + " is open in other requests' sessions");
        boolean leased = false;
        try {
            Holder holder;
            if (place.opens()) {
                Holder held = null;
                try {
                    Holder closing = place.closing();
                    if (closing != null) {
                        closing.close();
                    }
                    held = connector.keepFile(url, place.writable());
                } finally {
                    // recorded whatever happened: the holder is the one opened, or none (the next session opens it)
                    Holder now = held;
                    file.update(s -> s.held(now, now != null && place.writable()));
                }
                holder = java.util.Objects.requireNonNull(held);
            } else {
                holder = java.util.Objects.requireNonNull(place.joined());
            }
            Lease lease = new Lease(file, holder.connect());
            leased = true;
            return lease;
        } finally {
            if (!leased) {
                file.update(s -> s.sessions(-1));
            }
            if (place.opens() && place.closing() == null) {
                // one more thing kept: the one unused longest closed where that is past the most kept
                capped();
            }
        }
    }

    /** Closes the holder of every kept file no session uses, now, so the files are free: for a caller that must have
     *  them free before they would be idle (a test that deletes its file). A file in use stays held until it is idle.
     *  A holder that failed to close is the caller's failure (each holder is dropped either way). */
    static void releaseIdle() {
        RuntimeException failed = null;
        for (KeptFile file : FILES.values()) {
            RuntimeException f = releaseFile(file, 0L);
            failed = failed == null ? f : failed;
        }
        if (failed != null) {
            throw failed;
        }
    }

    /** Closes {@code file}'s holder where no session has used it for {@code idleNanos}; the close's failure, or null.
     *  A holder is dropped whether or not its close succeeds: the next session opens the file anew. */
    private static @Nullable RuntimeException releaseFile(KeptFile file, long idleNanos) {
        // the state whose holder this closes, taken under the guard; NONE where the file is not idle that long
        State released = file.waits.change(() -> {
            State s = file.state.get();
            if (s.holder() == null || s.changing() || s.sessions() != 0
                    || System.nanoTime() - s.idleSince() < idleNanos) {
                return State.NONE;
            }
            file.state.set(s.beingChanged());
            return s;
        });
        Holder closing = released.holder();
        if (closing == null) {
            return null;
        }
        // outside the guard, the state marked changing: a close checkpoints the file
        try {
            closing.close();
            return null;
        } catch (com.legend.error.DataError e) {
            return e;
        } finally {
            file.update(s -> s.held(null, false));
        }
    }

    /** The files' policy, as the sweep and the cap see it. */
    private static final class Files implements Kind {

        @Override
        public int kept() {
            int count = 0;
            for (KeptFile file : FILES.values()) {
                if (file.state.get().holder() != null) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public void idle(List<Idle> into) {
            for (KeptFile file : FILES.values()) {
                State s = file.state.get();
                Holder holder = s.holder();
                if (holder != null && !s.changing() && s.sessions() == 0) {
                    // closed where this holder is the one gone (a failed close drops it as well: releaseFile)
                    into.add(new Idle(s.idleSince(), idleNanos -> {
                        releaseFile(file, idleNanos);
                        return file.state.get().holder() != holder;
                    }));
                }
            }
        }
    }

    // ------------------------------------------------------------------------- policy 2: an in-memory database

    /**
     * ONE KIND OF KEPT IN-MEMORY DATABASE (a project's, a plan's own, a named one), each by its key: made once by the
     * first request that needs it ({@link #lend}), lent to every request after it, closed by the keeper when idle past
     * {@link Limits#idle} or past {@link Limits#most} kept, and made again by the next request that needs it.
     * {@code dead} tells a database whose connection is gone (it is made again); {@code close} closes one.
     */
    static final class Databases<T> implements Kind {
        private final Predicate<T> dead;
        private final Consumer<T> close;
        /** Guards {@link #byKey} and each entry's loans: read and changed under it, and nothing waits on it. */
        private final Wait entries = new Wait();
        private final HashMap<String, Kept<T>> byKey = new HashMap<>();

        Databases(Predicate<T> dead, Consumer<T> close) {
            this.dead = dead;
            this.close = close;
            KINDS.add(this);
        }

        /**
         * A loan of the database {@code key} names, until the loan is closed: made by {@code make} where none is kept
         * (by this request: a later one for the same key waits for that make, stopped with its run, never held by a
         * make of another key and never refused as busy, a make being as long as its loads), else the one kept. A make
         * that fails is forgotten, and a request waiting for it makes it in its turn. While a loan is out the database
         * is never closed.
         */
        Loan<T> lend(com.legend.cache.Hash key, Supplier<T> make) {
            for (;;) {
                AtomicBoolean makes = new AtomicBoolean();
                Kept<T> k = entries.change(() -> {
                    Kept<T> found = byKey.get(key.hex());
                    if (found == null) {
                        found = new Kept<>(this, key.hex());
                        byKey.put(key.hex(), found);
                        makes.set(true);
                    }
                    found.loans++;
                    return found;
                });
                if (makes.get()) {
                    return made(k, make);
                }
                Made<T> made;
                boolean waited = false;
                try {
                    made = k.making.until(k.made::get, control(), null,
                            "the database this request reads is being made by another request");
                    waited = true;
                } finally {
                    if (!waited) {
                        giveBack(k);
                    }
                }
                T held = made.held();
                if (held == null) {
                    // its make failed and was forgotten: this request makes it in its turn
                    giveBack(k);
                    continue;
                }
                if (dead.test(held)) {
                    // its connection is gone: forgotten, and made again
                    entries.change(() -> byKey.remove(k.key, k));
                    giveBack(k);
                    continue;
                }
                return new Loan<>(k, held);
            }
        }

        private Loan<T> made(Kept<T> k, Supplier<T> make) {
            Made<T> made = new Made<>(null);
            try {
                // inside the try: whatever fails from here on, the make is settled and its waiters woken
                sweeping();
                made = new Made<>(make.get());
            } finally {
                settled(k, made);
            }
            Loan<T> loan = new Loan<>(k, java.util.Objects.requireNonNull(made.held(), "a make that made nothing"));
            // one more thing kept: the one unused longest closed where that is past the most kept
            capped();
            return loan;
        }

        /** {@code k}'s make ended, with {@code made}: where it made nothing (it failed), the entry forgotten and its
         *  maker's loan with it; either way its waiters woken, served the database or told to make it themselves. */
        private void settled(Kept<T> k, Made<T> made) {
            if (made.held() == null) {
                entries.change(() -> {
                    byKey.remove(k.key, k);
                    return --k.loans;
                });
            }
            k.making.change(() -> {
                k.made.set(made);
                return made;
            });
        }

        /** A loan of {@code k} back; the last one on a database no longer kept (spoiled, or found dead) closes it. */
        private void giveBack(Kept<T> k) {
            boolean closes = entries.change(() -> {
                boolean last = --k.loans == 0;
                if (last) {
                    k.idleSince = System.nanoTime();
                }
                return last && byKey.get(k.key) != k;
            });
            Made<T> made = k.made.get();
            T held = made == null ? null : made.held();
            if (closes && held != null) {
                closed(held);
            }
        }

        @Override
        public int kept() {
            return entries.read(byKey::size);
        }

        /** The made databases of this kind no loan holds, each with when its last loan came back. */
        @Override
        public void idle(List<Idle> into) {
            entries.read(() -> {
                for (Kept<T> k : byKey.values()) {
                    Made<T> made = k.made.get();
                    if (k.loans == 0 && made != null && made.held() != null) {
                        into.add(new Idle(k.idleSince, idleNanos -> closeIfIdle(k, idleNanos)));
                    }
                }
                return into;
            });
        }

        /** {@code k} closed where it is still kept and no loan has held it for {@code idleNanos}; whether it was. Its
         *  close's failure is dropped: the database is forgotten either way, and the next request that needs it makes
         *  it again. */
        private boolean closeIfIdle(Kept<T> k, long idleNanos) {
            boolean closes = entries.change(() -> {
                if (k.loans != 0 || byKey.get(k.key) != k || System.nanoTime() - k.idleSince < idleNanos) {
                    return false;
                }
                byKey.remove(k.key);
                return true;
            });
            Made<T> made = k.made.get();
            T held = made == null ? null : made.held();
            if (closes && held != null) {
                closed(held);
            }
            return closes;
        }

        /** {@code held} closed, its close's failure dropped as one that closed: the product writes no log of its own
         *  (the stderr census is frozen), and the next request that needs it makes it again. */
        private void closed(T held) {
            try {
                close.accept(held);
            } catch (com.legend.error.DataError e) {
                // dropped: see above
            }
        }
    }

    /** What a kept database's make made: the database, or none where the make failed. */
    private record Made<T>(@Nullable T held) {
    }

    /** A kept database of one kind: its make, waited for on {@link #making} by the requests that came while it was
     *  being made and set once ({@link #made}: null until then); the loans out on it (its maker's among them) and when
     *  its last loan came back ({@link System#nanoTime}), both guarded by its kind's entries. */
    private static final class Kept<T> {
        final Databases<T> kind;
        final String key;
        final Wait making = new Wait();
        final AtomicReference<@Nullable Made<T>> made = new AtomicReference<>();
        private int loans;
        private long idleSince = System.nanoTime();

        Kept(Databases<T> kind, String key) {
            this.kind = kind;
            this.key = key;
        }
    }

    /** A request's loan of a kept database: what is kept, until it is closed (once). */
    static final class Loan<T> implements AutoCloseable {
        private final Kept<T> kept;
        private final T held;
        private final AtomicBoolean out = new AtomicBoolean(true);

        private Loan(Kept<T> kept, T held) {
            this.kept = kept;
            this.held = held;
        }

        T held() {
            return held;
        }

        /** What is kept no longer lent: a request's load on it failed part-way (stopped, or refused), so it may not
         *  hold what its key names (step 3's deferral, a kept database stopped in the middle of a load; fixed
         *  2026-12-13, PR #276's step 6). Closed when its last loan comes back, and made again from its loads by the
         *  next request that needs it. */
        void spoil() {
            kept.kind.entries.change(() -> kept.kind.byKey.remove(kept.key, kept));
        }

        @Override
        public void close() {
            if (out.compareAndSet(true, false)) {
                kept.kind.giveBack(kept);
            }
        }
    }

    // ------------------------------------------------------------------------- policy 3: a server database's pool

    /**
     * Each server database's pool (the serving path's step 6, pooling; docs/designs/2026-12-13-server-database-pool.md),
     * by its {@link PoolKey}: the connections a server database a connection declares is reached by, kept open between
     * requests. Opening one costs a request about five round trips, seven with TLS, against one for a query on a
     * connection open already (HOMEWORK.md 26: 5.54 ms locally). A connection is set up once, as it is opened (its
     * target's session statements: PostgreSQL's time zone), and a request leaves nothing on it but what its
     * transaction held, which its end takes back: so one is given back as it was lent, and none is reset (the user,
     * 2026-12-13, "Yes", to the connection set up as it is opened and no reset). The rules are HikariCP's, read in its
     * 7.0.2 sources (2026-12-13), and the cases the pool trial ran against it (results/29): a connection idle more
     * than {@link #ALIVE_WITHOUT_CHECK} is asked whether it is alive before it is lent (the database restarted, the
     * connection killed: a dead one is closed and one opened in its place); one given back has had its transaction
     * ended by its session, and is closed where that failed (a dead one) or where the request sent SQL of its own (a
     * program's script); one past its {@link Limits#lifetime} is closed when it comes back; a request waits for one
     * while all of the pool's are lent, in the order it asked, at most the wait its run's caller named
     * ({@code RunControl.busyAfter}), then is answered busy, its wait stopped with its run as every wait here is; the sweep closes one idle past {@link Limits#idle}. No thread of its
     * own: the keeper's one sweep.
     */
    private static final ConcurrentHashMap<PoolKey, Pool> POOLS = new ConcurrentHashMap<>();

    /** A pool's key: the server database's URL, the identity its connections open as (who is asking: the end-to-end
     *  design's database contract) and the statements each of its connections ran as it was opened. Two targets that
     *  open a connection alike, as one identity, share a pool; any other two never lend each other's. */
    private record PoolKey(String url, String identity, List<String> opening) {
        PoolKey {
            java.util.Objects.requireNonNull(identity, "identity");
            opening = List.copyOf(opening);
        }
    }

    /** How a pool opens a connection: the borrowing session's, which sets it up as it opens it (the keeper sends no
     *  statement). A failure leaves no connection open. */
    @FunctionalInterface
    interface Opener {
        Connection open() throws SQLException;
    }

    /** How long a connection given back is lent again without asking whether it is alive (HikariCP's
     *  {@code aliveBypassWindowMs}: 500 ms): one just used is, and the ask costs a round trip. */
    private static final long ALIVE_WITHOUT_CHECK = TimeUnit.MILLISECONDS.toNanos(500);

    /** How long the ask whether a connection is alive waits for its answer, in seconds (JDBC's {@code isValid} counts in
     *  whole seconds): one that has not answered by then is dead, as on a network gone quiet. */
    private static final int ALIVE_CHECK_SECONDS = 1;

    /** One server database's pool: its connections idle, the most recently given back first (so the fewest are kept
     *  warm, and the sweep closes the others), and how many places are taken, by connections lent, idle and being
     *  opened together; both guarded by its wait, whose waiters every change wakes. */
    private static final class Pool {
        final Wait waits = new Wait();
        final ArrayDeque<Idled> idle = new ArrayDeque<>();
        private int open;

        /** One place fewer taken: its connection was closed, or its open failed. */
        void lost() {
            waits.change(() -> --open);
        }
    }

    /** A pooled connection: when it was opened and how long it may serve ({@link Limits#lifetime} as it stood then),
     *  in nanoseconds. */
    private record Pooled(Connection connection, long born, long lifetime) {
        boolean expired(long now) {
            return now - born >= lifetime;
        }
    }

    /** A pooled connection idle since {@code since} ({@link System#nanoTime}). */
    private record Idled(Pooled pooled, long since) {
    }

    /** A request's place in a pool, taken in its turn: with the idle connection it took, or with none, the request
     *  to open one. */
    private record Taken(@Nullable Idled idle) {
    }

    /** A request's connection from a server database's pool, given back once ({@link #giveBack}). The keeper sends no
     *  statement: the session that borrowed it ends its transaction first ({@code Sessions}, the seam that holds a
     *  session's connection). */
    static final class Borrowed {
        private final Pool pool;
        private final Pooled pooled;
        private final AtomicBoolean out = new AtomicBoolean(true);

        private Borrowed(Pool pool, Pooled pooled) {
            this.pool = pool;
            this.pooled = pooled;
        }

        Connection connection() {
            return pooled.connection();
        }

        /** The connection given back: kept idle for the next request where it is {@code reusable} (its transaction
         *  ended, and no SQL of the request's own sent on it) and its lifetime is not past; else closed, its place
         *  freed. Only the first give-back counts. */
        void giveBack(boolean reusable) {
            if (!out.compareAndSet(true, false)) {
                return;
            }
            if (reusable && !pooled.expired(System.nanoTime())) {
                pool.waits.change(() -> {
                    pool.idle.addFirst(new Idled(pooled, System.nanoTime()));
                    return pooled;
                });
                return;
            }
            closeQuietly(pooled.connection());
            pool.lost();
        }
    }

    /**
     * A connection to the server database {@code url} reaches, opened as {@code identity} and set up by
     * {@code opening}, from its pool ({@link PoolKey}; {@code Sessions} borrows, and ends the connection's transaction
     * before it is given back). The request takes a place of the pool's in the order it asked: an idle connection,
     * the one given back last, or, where fewer than {@link Limits#connections} places are taken, the right to open
     * one; else it waits for one to come back or be closed, at most the wait its run's caller named
     * ({@code RunControl.busyAfter}), then is answered busy, and with no such wait until one comes; its wait is
     * stopped with its run. An idle connection past its lifetime, or idle longer than
     * {@link #ALIVE_WITHOUT_CHECK} and not alive, is closed, and the request opens one in its place. A connection is
     * opened by {@code opener}, outside the pool's guard.
     */
    static Borrowed borrow(String url, String identity, List<String> opening, Opener opener) throws SQLException {
        Pool pool = POOLS.computeIfAbsent(new PoolKey(url, identity, opening), k -> new Pool());
        sweeping();
        Limits limits = LIMITS.get();
        RunControl control = control();
        Taken taken = pool.waits.until(() -> {
            Idled idle = pool.idle.pollFirst();
            if (idle != null) {
                return new Taken(idle);
            }
            if (pool.open < limits.connections()) {
                pool.open++;
                return new Taken(null);
            }
            return null;
        }, control, control == null ? null : control.busy(),
                "every connection of the database this request reads is in other requests' use ("
                        + limits.connections() + ")");
        Idled idle = taken.idle();
        if (idle != null) {
            long now = System.nanoTime();
            Pooled p = idle.pooled();
            if (!p.expired(now) && (now - idle.since() < ALIVE_WITHOUT_CHECK || alive(p.connection()))) {
                return new Borrowed(pool, p);
            }
            // dead or past its lifetime: closed, and another opened in its place, which is this request's still
            closeQuietly(p.connection());
        }
        boolean opened = false;
        try {
            Connection made = opener.open();
            opened = true;
            return new Borrowed(pool, new Pooled(made, System.nanoTime(), limits.lifetime().toNanos()));
        } finally {
            if (!opened) {
                pool.lost();
            }
        }
    }

    /** Whether {@code c} answers that it is alive within {@link #ALIVE_CHECK_SECONDS}; a failure of the ask is no. */
    private static boolean alive(Connection c) {
        try {
            return c.isValid(ALIVE_CHECK_SECONDS);
        } catch (SQLException e) {
            return false;
        }
    }

    /** {@code c} closed, its close's failure dropped as one that closed. */
    private static void closeQuietly(Connection c) {
        try {
            c.close();
        } catch (SQLException e) {
            // dropped: the connection is forgotten either way
        }
    }

    /** The pools' policy, as the sweep sees it: a pooled connection is no engine, so none counts toward the cap, and
     *  the idle ones are closed by {@link #swept}. */
    private static final class Pools implements Kind {

        @Override
        public int kept() {
            return 0;
        }

        @Override
        public void idle(List<Idle> into) {
            // none: a pool's idle connections are closed by swept, outside the count
        }

        /** Closes every pooled connection idle for {@code idleNanos} or longer, or past its lifetime. */
        @Override
        public void swept(long idleNanos) {
            for (Pool pool : POOLS.values()) {
                long now = System.nanoTime();
                List<Connection> closing = pool.waits.change(() -> {
                    List<Connection> gone = new ArrayList<>();
                    var each = pool.idle.iterator();
                    while (each.hasNext()) {
                        Idled i = each.next();
                        if (now - i.since() >= idleNanos || i.pooled().expired(now)) {
                            each.remove();
                            gone.add(i.pooled().connection());
                        }
                    }
                    return gone;
                });
                // outside the guard: a close may wait on the network
                for (Connection c : closing) {
                    closeQuietly(c);
                    pool.lost();
                }
            }
        }
    }

    /** The URLs of the server databases with a pool: a test's. */
    static java.util.Set<String> pooledUrls() {
        java.util.Set<String> urls = new java.util.TreeSet<>();
        for (PoolKey key : POOLS.keySet()) {
            urls.add(key.url());
        }
        return urls;
    }

    /** How many places the pools for {@code url} have taken, by connections lent and idle together, whoever they open
     *  as and however they are set up; 0 for none: a test's. */
    static int pooled(String url) {
        int open = 0;
        for (var e : POOLS.entrySet()) {
            if (e.getKey().url().equals(url)) {
                Pool pool = e.getValue();
                open += pool.waits.read(() -> pool.open);
            }
        }
        return open;
    }
}
