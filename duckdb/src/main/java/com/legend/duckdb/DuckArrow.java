package com.legend.duckdb;

import com.legend.base.Nullable;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * A streamed result's chunks as DuckDB's own Arrow export, the Arrow C data interface walked with
 * {@code java.lang.foreign} alone: {@code duckdb_to_arrow_schema} once for the result's column formats, then
 * {@code duckdb_data_chunk_to_arrow} for each chunk, each column's buffers handed to the reader as read-only
 * little-endian views of DuckDB's own memory, valid while the reader runs. Nothing is copied here: the reader copies
 * what it keeps. No Arrow library, no reflection.
 *
 * <p>Phase 5.1's spike of lite's serving path (2026-12-16, never merged), added beside the owner's binding of the
 * serving path's step 8 (42690b86fc), whose decode and JDBC emulator it does not touch.
 */
public final class DuckArrow {

    // struct ArrowSchema (the Arrow C data interface)
    private static final long S_FORMAT = 0, S_N_CHILDREN = 32, S_CHILDREN = 40, S_RELEASE = 56;
    // struct ArrowArray
    private static final long A_LENGTH = 0, A_NULL_COUNT = 8, A_OFFSET = 16, A_N_BUFFERS = 24, A_N_CHILDREN = 32,
            A_BUFFERS = 40, A_DICTIONARY = 56, A_RELEASE = 64;

    private DuckArrow() {
    }

    /** What reads each chunk. */
    public interface Reader {
        void chunk(Chunk chunk) throws IOException;
    }

    /** One chunk's export: read inside {@link Reader#chunk} alone, released when it returns. */
    public static final class Chunk {
        private final int rows;
        private final MemorySegment[] columns;
        private final MemorySegment[] buffers;

        private Chunk(MemorySegment array) {
            long length = array.get(JAVA_LONG, A_LENGTH);
            long n = array.get(JAVA_LONG, A_N_CHILDREN);
            if (length > Integer.MAX_VALUE || n > Integer.MAX_VALUE) {
                throw new IllegalStateException("a chunk of " + length + " rows and " + n + " columns");
            }
            rows = (int) length;
            columns = new MemorySegment[(int) n];
            buffers = new MemorySegment[(int) n];
            MemorySegment children = array.get(ADDRESS, 48).reinterpret(8 * n);
            for (int i = 0; i < n; i++) {
                MemorySegment c = children.getAtIndex(ADDRESS, i).reinterpret(Duck.ARRAY_SIZE);
                if (c.get(JAVA_LONG, A_LENGTH) != length) {
                    throw new IllegalStateException("column " + i + " holds " + c.get(JAVA_LONG, A_LENGTH)
                            + " rows of a chunk of " + length);
                }
                if (c.get(JAVA_LONG, A_OFFSET) != 0) {
                    throw new IllegalStateException("column " + i + " starts at offset " + c.get(JAVA_LONG, A_OFFSET)
                            + " (DuckDB writes none)");
                }
                if (!c.get(ADDRESS, A_DICTIONARY).equals(MemorySegment.NULL)) {
                    throw new IllegalStateException("column " + i + " is dictionary-encoded");
                }
                columns[i] = c;
                buffers[i] = c.get(ADDRESS, A_BUFFERS).reinterpret(8 * c.get(JAVA_LONG, A_N_BUFFERS));
            }
        }

        /** How many rows it holds. */
        public int rows() {
            return rows;
        }

        /** How many columns. */
        public int width() {
            return columns.length;
        }

        /** How many of column {@code column}'s rows are null. */
        public long nullCount(int column) {
            return columns[column].get(JAVA_LONG, A_NULL_COUNT);
        }

        /** How many buffers column {@code column} has. */
        public int buffers(int column) {
            return (int) (buffers[column].byteSize() / 8);
        }

        /** Buffer {@code index} of column {@code column}, its first {@code length} bytes, as a read-only little-endian
         *  view of DuckDB's memory, valid until the reader returns; null where DuckDB wrote none (a validity bitmap
         *  where nothing is null). */
        public @Nullable ByteBuffer buffer(int column, int index, long length) {
            if (index >= buffers(column)) {
                throw new IllegalArgumentException("column " + column + " has " + buffers(column) + " buffers, not "
                        + (index + 1));
            }
            MemorySegment p = buffers[column].getAtIndex(ADDRESS, index);
            if (p.equals(MemorySegment.NULL)) {
                return null;
            }
            return p.reinterpret(length).asByteBuffer().asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
        }
    }

    /** The Arrow C format of each of {@code result}'s columns, as DuckDB's export writes them on its connection's
     *  options ("l", "i", "u", "d:18,2", "tsu:", ...): read once, before the first chunk. */
    public static List<String> formats(DuckResult result) throws DuckException {
        Duck d = Duck.api();
        MemorySegment r = result.handle();
        try (Arena a = Arena.ofConfined()) {
            long n = (long) d.columnCount.invokeExact(r);
            MemorySegment types = a.allocate(ADDRESS, Math.max(1, n));
            MemorySegment names = a.allocate(ADDRESS, Math.max(1, n));
            for (long i = 0; i < n; i++) {
                types.setAtIndex(ADDRESS, i, (MemorySegment) d.columnLogicalType.invokeExact(r, i));
                names.setAtIndex(ADDRESS, i, (MemorySegment) d.columnName.invokeExact(r, i));
            }
            MemorySegment optionsOut = a.allocate(ADDRESS);
            d.arrowOptions.invokeExact(result.connection().handle(), optionsOut);
            MemorySegment schema = a.allocate(Duck.SCHEMA_SIZE, 8);
            try {
                MemorySegment err = (MemorySegment) d.toArrowSchema.invokeExact(optionsOut.get(ADDRESS, 0), types,
                        names, n, schema);
                check(d, a, err, "could not write the result's Arrow schema");
                try {
                    long children = schema.get(JAVA_LONG, S_N_CHILDREN);
                    if (children != n) {
                        throw new IllegalStateException("an Arrow schema of " + children + " fields for " + n
                                + " columns");
                    }
                    MemorySegment fields = schema.get(ADDRESS, S_CHILDREN).reinterpret(8 * n);
                    List<String> formats = new ArrayList<>();
                    for (long i = 0; i < n; i++) {
                        MemorySegment field = fields.getAtIndex(ADDRESS, i).reinterpret(Duck.SCHEMA_SIZE);
                        String format = Duck.text(field.get(ADDRESS, S_FORMAT));
                        if (format == null) {
                            throw new IllegalStateException("column " + i + "'s Arrow field has no format");
                        }
                        formats.add(format);
                    }
                    return List.copyOf(formats);
                } finally {
                    MemorySegment release = schema.get(ADDRESS, S_RELEASE);
                    if (!release.equals(MemorySegment.NULL)) {
                        d.release.invokeExact(release, schema);
                    }
                }
            } finally {
                d.destroyArrowOptions.invokeExact(optionsOut);
                MemorySegment typeOut = a.allocate(ADDRESS);
                for (long i = 0; i < n; i++) {
                    typeOut.set(ADDRESS, 0, types.getAtIndex(ADDRESS, i));
                    d.destroyLogicalType.invokeExact(typeOut);
                }
            }
        } catch (DuckException | RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** Reads {@code result}'s chunks, in order, to {@code reader}: each exported, read, then released. */
    public static void read(DuckResult result, Reader reader) throws DuckException, IOException {
        Duck d = Duck.api();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment optionsOut = a.allocate(ADDRESS);
            d.arrowOptions.invokeExact(result.connection().handle(), optionsOut);
            try {
                MemorySegment options = optionsOut.get(ADDRESS, 0);
                MemorySegment array = a.allocate(Duck.ARRAY_SIZE, 8);
                while (true) {
                    DuckChunk chunk = result.next();
                    if (chunk == null) {
                        return;
                    }
                    try (chunk) {
                        MemorySegment err = (MemorySegment) d.chunkToArrow.invokeExact(options, chunk.handle(), array);
                        check(d, a, err, "could not convert a chunk to Arrow");
                        try {
                            reader.chunk(new Chunk(array));
                        } finally {
                            MemorySegment release = array.get(ADDRESS, A_RELEASE);
                            if (!release.equals(MemorySegment.NULL)) {
                                d.release.invokeExact(release, array);
                            }
                        }
                    }
                }
            } finally {
                d.destroyArrowOptions.invokeExact(optionsOut);
            }
        } catch (DuckException | IOException | RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** Throws DuckDB's error, if {@code err} holds one; destroys it either way. */
    private static void check(Duck d, Arena a, MemorySegment err, String what) throws Throwable {
        if (err.equals(MemorySegment.NULL)) {
            return;
        }
        boolean failed = (boolean) d.errorHas.invokeExact(err);
        String message = failed ? Duck.text((MemorySegment) d.errorMessage.invokeExact(err)) : null;
        MemorySegment p = a.allocate(ADDRESS);
        p.set(ADDRESS, 0, err);
        d.destroyError.invokeExact(p);
        if (failed) {
            throw new DuckException(-1, message == null ? what : what + ": " + message);
        }
    }
}
