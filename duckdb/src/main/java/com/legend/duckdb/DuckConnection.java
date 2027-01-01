package com.legend.duckdb;

import static java.lang.foreign.ValueLayout.ADDRESS;

import com.legend.base.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A connection to a DuckDB database ({@code duckdb_connection}): one caller's at a time, as DuckDB's connection is,
 * except {@link #interrupt}, which any thread may call to stop the statement it runs. A statement's text may hold
 * several: every one but the last runs as it is prepared, and the last is the statement (as DuckDB's JDBC driver ran
 * a script). A streamed result holds the connection until it is closed: a statement sent while one is open is refused
 * by name, never let close the open one silently. Its transactions are JDBC's shape, the binding being the driver: each
 * statement commits itself until {@link #setAutoCommit} turns that off; then a transaction begins with the next
 * statement sent and ends at {@link #commit} or {@link #rollback} (DuckDB's {@code BEGIN TRANSACTION}, {@code COMMIT},
 * {@code ROLLBACK}, sent here and nowhere else), and turning auto-commit back on commits an open one. On a read-only
 * connection every transaction is {@code READ ONLY}, a statement's in auto-commit too: begun for it alone, and ended
 * with its answer.
 */
public final class DuckConnection implements AutoCloseable {

    private final MemorySegment handle;
    private final String name;
    private final boolean readOnly;
    private final AtomicBoolean closed = new AtomicBoolean();
    /** The streamed result open on it, or null. */
    private final AtomicReference<@Nullable DuckResult> streaming = new AtomicReference<>();
    /** Whether {@link #interrupt} was asked since the statement now running on it began ({@link #starting}). */
    private final AtomicBoolean interruptAsked = new AtomicBoolean();
    /** Whether each statement commits itself (JDBC's auto-commit). One caller's at a time, as the connection is. */
    private boolean autoCommit = true;
    /** Whether a transaction this connection began is open: the caller's (auto-commit off, and a statement sent since
     *  the last end), or one statement's on a read-only connection in auto-commit. */
    private boolean inTransaction;
    /** What is told each statement's text as it runs ({@link #whenSent}). */
    private final java.util.List<java.util.function.Consumer<String>> whenSent =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    /** What runs once it is closed ({@link #whenClosed}). */
    private final java.util.List<Runnable> whenClosed = new java.util.concurrent.CopyOnWriteArrayList<>();

    DuckConnection(MemorySegment handle, String name, boolean readOnly) {
        this.handle = handle;
        this.name = name;
        this.readOnly = readOnly;
    }

    /** Its database's name: its file, or {@code :memory:}. */
    public String database() {
        return name;
    }

    /** Whether it is closed. */
    public boolean closed() {
        return closed.get();
    }

    /** Whether a streamed result is open on it: until it is closed, no other statement may be sent. */
    public boolean streaming() {
        return streaming.get() != null;
    }

    /** {@code sql} prepared: a script's statements before its last run first, each as it is prepared, the last the
     *  statement returned, the caller's to close. */
    public DuckStatement prepare(String sql) throws DuckException {
        open();
        Duck d = Duck.api();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment text = Duck.cString(a, "the statement's text", sql);
            MemorySegment extractedOut = a.allocate(ADDRESS);
            long count = (long) d.extract.invokeExact(handle, text, extractedOut);
            MemorySegment extracted = extractedOut.get(ADDRESS, 0);
            try {
                if (count == 0) {
                    String error = Duck.text((MemorySegment) d.extractError.invokeExact(extracted));
                    throw new DuckException(Duck.ERROR_PARSER, error == null ? "DuckDB found no statement" : error);
                }
                for (long i = 0; i < count; i++) {
                    MemorySegment statementOut = a.allocate(ADDRESS);
                    int state = (int) d.prepareExtracted.invokeExact(handle, extracted, i, statementOut);
                    MemorySegment prepared = statementOut.get(ADDRESS, 0);
                    if (state != 0) {
                        String error = Duck.text((MemorySegment) d.prepareError.invokeExact(prepared));
                        DuckStatement.destroy(prepared);
                        throw new DuckException(0, error == null ? "DuckDB could not prepare the statement" : error);
                    }
                    DuckStatement statement = new DuckStatement(this, prepared, i == count - 1 ? sql : null);
                    if (i == count - 1) {
                        return statement;
                    }
                    // a script's statement before its last: run, its answer let go
                    try (statement; DuckResult ran = statement.execute()) {
                        ran.rowsChanged();
                    }
                }
                throw new IllegalStateException("not reached: the last statement is returned");
            } finally {
                d.destroyExtracted.invokeExact(extractedOut);
            }
        } catch (DuckException | RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** {@code sql} run for its effect, its answer let go: whether it answered rows. */
    public boolean run(String sql) throws DuckException {
        try (DuckStatement statement = prepare(sql); DuckResult result = statement.execute()) {
            return result.answersRows();
        }
    }

    /** Stops the statement running on it, from any thread: it fails as interrupted, and the connection stays usable.
     *  Nothing on a closed connection. */
    public void interrupt() {
        if (closed.get()) {
            return;
        }
        interruptAsked.set(true);
        try {
            Duck.api().interrupt.invokeExact(handle);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** The connection closed ({@code duckdb_disconnect}): a streamed result still open on it closed first. Once. */
    @Override
    public void close() {
        DuckResult open = streaming.getAndSet(null);
        if (open != null) {
            open.close();
        }
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(ADDRESS);
            p.set(ADDRESS, 0, handle);
            Duck.api().disconnect.invokeExact(p);
        } catch (Throwable t) {
            throw Duck.fail(t);
        } finally {
            for (Runnable r : whenClosed) {
                // run by whoever takes it off the list: once, though a whenClosed may race the close
                if (whenClosed.remove(r)) {
                    r.run();
                }
            }
        }
    }

    /** {@code sent} told the text of each statement run on it from now, each time it runs: a prepared statement's whole
     *  text, a script's once (the statements before its last run as it is prepared, under it). What a driver's
     *  statement log is: a caller that must see every statement a connection runs, its own and its users', reads them
     *  here, where none goes past it. */
    public void whenSent(java.util.function.Consumer<String> sent) {
        whenSent.add(sent);
    }

    void sent(String text) {
        for (java.util.function.Consumer<String> s : whenSent) {
            s.accept(text);
        }
    }

    /** {@code then} run once the connection is closed, by whoever closes it (at once if it is closed already): what a
     *  holder of it must do then, such as closing what it was opened for. */
    public void whenClosed(Runnable then) {
        whenClosed.add(then);
        if (closed.get() && whenClosed.remove(then)) {
            then.run();
        }
    }

    MemorySegment handle() {
        return handle;
    }

    /** Whether each statement commits itself (JDBC's {@code getAutoCommit}). */
    public boolean autoCommit() {
        return autoCommit;
    }

    /** Each statement committing itself, or not (JDBC's {@code setAutoCommit}): turned off, a transaction begins with the
     *  next statement sent; turned back on, an open transaction is committed. */
    public void setAutoCommit(boolean on) throws DuckException {
        open();
        if (on == autoCommit) {
            return;
        }
        if (on && inTransaction) {
            inTransaction = false;
            control("COMMIT");
        }
        autoCommit = on;
    }

    /** The open transaction committed (JDBC's {@code commit}); nothing where no statement was sent since the last end.
     *  Refused in auto-commit, as JDBC refuses it. A COMMIT DuckDB refuses has ended the transaction too. */
    public void commit() throws DuckException {
        ending("commit");
        if (inTransaction) {
            inTransaction = false;
            control("COMMIT");
        }
    }

    /** The open transaction rolled back (JDBC's {@code rollback}); nothing where no statement was sent since the last
     *  end. Refused in auto-commit, as JDBC refuses it. */
    public void rollback() throws DuckException {
        ending("rollback");
        if (inTransaction) {
            inTransaction = false;
            control("ROLLBACK");
        }
    }

    private void ending(String what) throws DuckException {
        open();
        if (autoCommit) {
            throw new DuckException(0, "a " + what + " on a DuckDB connection in auto-commit: there is no transaction"
                    + " of the caller's to end");
        }
    }

    /** A transaction begun before a statement is sent, where none is open and the statement is not to commit itself:
     *  auto-commit is off, or the connection is read only. */
    void beginIfAsked() throws DuckException {
        if (!inTransaction && (readOnly || !autoCommit)) {
            control(readOnly ? "BEGIN TRANSACTION READ ONLY" : "BEGIN TRANSACTION");
            inTransaction = true;
        }
    }

    /** The transaction begun for one statement alone, if any, ended with it: committed (a temporary table it made
     *  stays), or rolled back where it failed, since DuckDB commits no failed transaction. */
    void statementEnded(boolean failed) throws DuckException {
        if (autoCommit && inTransaction) {
            inTransaction = false;
            control(failed ? "ROLLBACK" : "COMMIT");
        }
    }

    /** One of the transaction's own statements, sent as its text ({@code duckdb_query}), its answer let go. */
    private void control(String sql) throws DuckException {
        Duck d = Duck.api();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment result = a.allocate(Duck.RESULT);
            MemorySegment text = Duck.cString(a, "the statement's text", sql);
            int state = (int) d.query.invokeExact(handle, text, result);
            try {
                if (state != 0) {
                    String error = Duck.text((MemorySegment) d.resultError.invokeExact(result));
                    int kind = (int) d.resultErrorType.invokeExact(result);
                    throw new DuckException(kind, error == null ? "DuckDB refused " + sql : error);
                }
            } finally {
                d.destroyResult.invokeExact(result);
            }
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** Refused by name when closed, or while a streamed result holds it. */
    void open() throws DuckException {
        if (closed.get()) {
            throw new DuckException(0, "the connection to " + name + " is closed");
        }
        if (streaming.get() != null) {
            throw new IllegalStateException("a statement sent on a DuckDB connection whose streamed result is still"
                    + " open: one result at a time on a connection");
        }
    }

    /** A statement begins on it: an interrupt asked before now was an earlier statement's (DuckDB forgets one as a
     *  statement begins, too). */
    void starting() {
        interruptAsked.set(false);
    }

    /** Whether a caller asked to stop the statement now running ({@link #interrupt}). */
    boolean interruptAsked() {
        return interruptAsked.get();
    }

    /** Whether a transaction of its caller's is open. */
    boolean inCallersTransaction() {
        return inTransaction && !autoCommit;
    }

    void streamOpened(DuckResult result) {
        streaming.set(result);
    }

    /** The streamed result let go, and the transaction begun for its statement alone: rolled back, for a read has
     *  nothing to keep, and it may have failed unseen past the last chunk asked for. */
    void streamClosed(DuckResult result) {
        streaming.compareAndSet(result, null);
        try {
            statementEnded(true);
        } catch (DuckException stillOpen) {
            // the next statement is refused as it begins its own; the connection's close ends it
        }
    }
}
