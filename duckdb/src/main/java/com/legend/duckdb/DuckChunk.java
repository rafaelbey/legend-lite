package com.legend.duckdb;

import static java.lang.foreign.ValueLayout.ADDRESS;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/** A chunk of a result's rows ({@code duckdb_data_chunk}, at most 2,048): its size and each column's vector, read in
 *  place. Its vectors are valid until it is closed; closing it destroys it. */
public final class DuckChunk implements AutoCloseable {

    private final MemorySegment handle;
    private final int size;
    private boolean closed;

    DuckChunk(MemorySegment handle) {
        this.handle = handle;
        try {
            this.size = (int) (long) Duck.api().chunkSize.invokeExact(handle);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** The {@code duckdb_data_chunk} itself, for DuckArrow's export of it (phase 5.1's spike). */
    MemorySegment handle() {
        return handle;
    }

    /** How many rows it holds. */
    public int size() {
        return size;
    }

    /** Column {@code column}'s vector (from 0). */
    public DuckVector vector(int column) {
        try {
            return new DuckVector((MemorySegment) Duck.api().chunkVector.invokeExact(handle, (long) column));
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(ADDRESS);
            p.set(ADDRESS, 0, handle);
            Duck.api().destroyChunk.invokeExact(p);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }
}
