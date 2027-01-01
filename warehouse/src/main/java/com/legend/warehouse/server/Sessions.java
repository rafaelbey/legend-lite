package com.legend.warehouse.server;

import com.legend.base.Nullable;
import com.legend.warehouse.server.duck.Conn;
import com.legend.duckdb.DuckException;
import com.legend.duckdb.DuckLibrary;
import com.legend.warehouse.sqlapi.SqlApi;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Sessions: a connection PINNED to one user and one catalog, so what a
 * statement leaves behind -- {@code USE}, {@code SET}, temp tables, an open
 * transaction -- is there for the next one. A session's statements run one
 * at a time, in the order they were submitted (its lock is fair).
 *
 * <p>A file sent for a session is its statements' to read, and is gone when the session is.
 *
 * <p>The session's connection belongs to its user from the moment it opens:
 * {@code system.main.authenticated_user()} answers with it, from outside SQL,
 * and no statement on the session can change it.
 */
public final class Sessions implements AutoCloseable {

    /** One session. */
    public static final class Session {
        final String id = UUID.randomUUID().toString();
        final String principal;
        final String catalog;
        final Conn connection;
        final Duration idle;
        final ReentrantLock lock = new ReentrantLock(true);
        /** The statements sent for it that have not ended, one that waits for its turn among them: it is in use while
         *  there is any. */
        final AtomicInteger unended = new AtomicInteger();
        volatile Instant lastUsed;

        Session(String principal, String catalog, Conn connection, Duration idle, Instant now) {
            this.principal = principal;
            this.catalog = catalog;
            this.connection = connection;
            this.idle = idle;
            this.lastUsed = now;
        }

        /** The session as the API reports it: its engine is the warehouse's own DuckDB, at the library's version. A
         *  session is only ever on a native catalog: one attached to another database is refused one
         *  ({@code WarehouseServer.openSession}; the dialect program's defects 7 and 8). */
        public SqlApi.Session api() {
            return new SqlApi.Session(id, catalog, DuckLibrary.NAME, DuckLibrary.version());
        }

        public String id() {
            return id;
        }

        public String catalog() {
            return catalog;
        }
    }

    private final Catalogs catalogs;
    private final Duration idle;
    private final Clock clock;
    private final Map<String, Session> open = new ConcurrentHashMap<>();

    /** None yet; and no session outlives its process, so what any was sent goes too. */
    public Sessions(Catalogs catalogs, Duration idle, Clock clock) throws IOException {
        this.catalogs = catalogs;
        this.idle = idle;
        this.clock = clock;
        WarehouseServer.deleteTree(catalogs.sentDir());
        Files.createDirectories(catalogs.sentDir());
    }

    /** A new session on the catalog, or null when there is no such catalog. {@code idle}: how long it is kept unused,
     *  never longer than any is; null as long as any is. */
    public @Nullable Session open(String principal, String catalog, @Nullable Duration idle) throws DuckException {
        Conn c = catalogs.connect(catalog, principal);
        if (c == null) return null;
        Session s = new Session(principal, catalog, c, idle == null || idle.compareTo(this.idle) > 0 ? this.idle : idle,
                clock.instant());
        open.put(s.id, s);
        return s;
    }

    /** {@code bytes} kept for {@code s}'s statements to read, and where they are; null where they are not those of the
     *  SHA-256 {@code digest}, or the session has ended, and nothing is kept. */
    public @Nullable Path keep(Session s, String digest, InputStream bytes) throws IOException {
        s.lock.lock();   // in use, so not closed as idle however long the bytes take
        try {
            if (open.get(s.id) != s) return null;
            Path file = Files.createDirectories(catalogs.sentDir().resolve(s.id)).resolve(digest);
            MessageDigest read = sha256();
            Files.copy(new DigestInputStream(bytes, read), file, StandardCopyOption.REPLACE_EXISTING);
            if (HexFormat.of().formatHex(read.digest()).equals(digest)) return file;
            Files.delete(file);
            return null;
        } finally {
            s.lastUsed = clock.instant();
            s.lock.unlock();
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException everyJavaHasIt) {
            throw new IllegalStateException(everyJavaHasIt);
        }
    }

    /** The session, if it exists and belongs to this principal. Others' sessions do not exist to you. */
    public @Nullable Session find(String principal, String id) {
        Session s = open.get(id);
        return s != null && s.principal.equals(principal) ? s : null;
    }

    public void close(Session s) {
        open.remove(s.id);
        s.lock.lock();
        try {
            s.connection.close();
            // after the connection, which may have one of them open
            WarehouseServer.deleteTree(catalogs.sentDir().resolve(s.id));
        } finally {
            s.lock.unlock();
        }
    }

    /** Close the sessions idle longer than theirs may be and not in use. */
    void closeIdle() {
        for (Session s : open.values()) {
            Instant cutoff = clock.instant().minus(s.idle);
            if (idleSince(s, cutoff) && s.lock.tryLock()) {
                try {
                    if (idleSince(s, cutoff)) close(s);
                } finally {
                    s.lock.unlock();
                }
            }
        }
    }

    private static boolean idleSince(Session s, Instant cutoff) {
        return s.unended.get() == 0 && s.lastUsed.isBefore(cutoff);
    }

    public int count() {
        return open.size();
    }

    @Override
    public void close() {
        for (Session s : open.values()) close(s);
    }
}
