package com.legend.duckdb;

import com.legend.base.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/**
 * A statement's answer ({@code duckdb_result}): what kind it is (rows, a count of changed rows, nothing), its columns,
 * and its rows a chunk at a time ({@link #next}). A streamed answer is read as DuckDB produces it, and a failure DuckDB
 * meets after its first chunk is asked for when the chunks end ({@code duckdb_result_error}): the read then ends with
 * it, never as a whole answer. Closing it destroys it.
 */
public final class DuckResult implements AutoCloseable {

    /** A column: its name and type. */
    public record Column(String name, DuckType type) {
    }

    private final DuckConnection connection;
    private final Arena arena;
    private final MemorySegment result;
    private final boolean streamed;
    /** The statement a streamed answer is of; null for an answer held whole. */
    private final @Nullable DuckStatement statement;
    private @Nullable List<Column> columns;
    private boolean ended;
    private boolean closed;

    DuckResult(DuckConnection connection, Arena arena, MemorySegment result, @Nullable DuckStatement streamedOf) {
        this.connection = connection;
        this.arena = arena;
        this.result = result;
        this.streamed = streamedOf != null;
        this.statement = streamedOf;
    }

    /** Whether it answers rows (a query), not a count or nothing. */
    public boolean answersRows() {
        try {
            return (int) Duck.api().resultReturnType.invokeExact(result) == Duck.RESULT_QUERY;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** The rows the statement changed (an INSERT's, an UPDATE's, a DELETE's). */
    public long rowsChanged() {
        try {
            return (long) Duck.api().rowsChanged.invokeExact(result);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** Its columns, in order. */
    public List<Column> columns() {
        List<Column> known = columns;
        if (known != null) {
            return known;
        }
        Duck d = Duck.api();
        try {
            long n = (long) d.columnCount.invokeExact(result);
            List<Column> out = new ArrayList<>((int) n);
            for (long i = 0; i < n; i++) {
                String name = Duck.text((MemorySegment) d.columnName.invokeExact(result, i));
                MemorySegment type = (MemorySegment) d.columnLogicalType.invokeExact(result, i);
                try {
                    out.add(new Column(name == null ? "" : name, DuckType.read(type)));
                } finally {
                    DuckType.destroy(type);
                }
            }
            columns = List.copyOf(out);
            return columns;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** The next chunk of rows, the caller's to close before the next is asked for; null when the rows end. A failure
     *  DuckDB met while it produced them is thrown in place of the end. */
    public @Nullable DuckChunk next() throws DuckException {
        if (ended || closed) {
            return null;
        }
        Duck d = Duck.api();
        MemorySegment chunk;
        try {
            chunk = (MemorySegment) d.fetchChunk.invokeExact(result);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
        if (chunk.equals(MemorySegment.NULL)) {
            ended = true;
            DuckException failure = failureOrNull();
            if (failure != null) {
                // an interrupt no caller asked for is DuckDB's own, for a failure it does not hand on here
                throw statement != null && failure.interrupted() && !connection.interruptAsked()
                        ? statement.failureOfStreamedRun(this, failure) : failure;
            }
            return null;
        }
        return new DuckChunk(chunk);
    }

    /** The failure the result holds, or null. */
    private @Nullable DuckException failureOrNull() {
        try {
            String message = Duck.text((MemorySegment) Duck.api().resultError.invokeExact(result));
            if (message == null) {
                return null;
            }
            int kind = (int) Duck.api().resultErrorType.invokeExact(result);
            return new DuckException(kind, message);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** The failure the result holds; {@code otherwise} where DuckDB gave no message. */
    DuckException failure(String otherwise) {
        DuckException failure = failureOrNull();
        return failure != null ? failure : new DuckException(0, otherwise);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            Duck.api().destroyResult.invokeExact(result);
        } catch (Throwable t) {
            throw Duck.fail(t);
        } finally {
            if (streamed) {
                connection.streamClosed(this);
            }
            arena.close();
        }
    }
}
