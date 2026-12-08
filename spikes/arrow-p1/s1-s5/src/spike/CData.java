package spike;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import com.legend.arrowipc.ArrowType;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;

/**
 * The Arrow C data and C stream interfaces, as a consumer reads them (adbc.h v1.5.6's guarded copies:
 * ArrowSchema 72 bytes, ArrowArray 80 bytes, ArrowArrayStream 40 bytes). Only the layouts S1's table needs are read;
 * anything else is refused by name (a format, a non-zero offset, a dictionary).
 */
public final class CData {

    public static final long STREAM_SIZE = 40, STREAM_GET_SCHEMA = 0, STREAM_GET_NEXT = 8, STREAM_GET_LAST_ERROR = 16,
            STREAM_RELEASE = 24;
    public static final long SCHEMA_SIZE = 72, S_FORMAT = 0, S_NAME = 8, S_FLAGS = 24, S_N_CHILDREN = 32,
            S_CHILDREN = 40, S_DICTIONARY = 48, S_RELEASE = 56;
    public static final long ARRAY_SIZE = 80, A_LENGTH = 0, A_NULL_COUNT = 8, A_OFFSET = 16, A_N_BUFFERS = 24,
            A_N_CHILDREN = 32, A_BUFFERS = 40, A_CHILDREN = 48, A_DICTIONARY = 56, A_RELEASE = 64;
    static final long FLAG_NULLABLE = 2;

    static final MethodHandle INT2 = Adbc.L.downcallHandle(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle PTR1 = Adbc.L.downcallHandle(FunctionDescriptor.of(ADDRESS, ADDRESS));

    public enum Kind { FIXED, UTF8 }

    /** One column as the stream's schema states it. */
    public record Column(String name, String format, boolean nullable, Kind kind, int width, ArrowType type) {
    }

    static String text(MemorySegment p) {
        return p.equals(MemorySegment.NULL) ? null : p.reinterpret(Long.MAX_VALUE).getString(0);
    }

    /** The stream's schema (get_schema), read and released. */
    public static List<Column> schema(MemorySegment stream, Arena arena) {
        MemorySegment schema = arena.allocate(SCHEMA_SIZE, 8);
        int rc;
        try {
            rc = (int) INT2.invokeExact(stream.get(ADDRESS, STREAM_GET_SCHEMA), stream, schema);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
        if (rc != 0) throw new IllegalStateException("get_schema returned " + rc + ": " + lastError(stream));
        Adbc.COUNTS.schemasObtained++;
        String root = text(schema.get(ADDRESS, S_FORMAT));
        if (!"+s".equals(root)) throw new IllegalStateException("the stream's root is '" + root + "', not a struct");
        long n = schema.get(JAVA_LONG, S_N_CHILDREN);
        MemorySegment kids = schema.get(ADDRESS, S_CHILDREN).reinterpret(8 * n);
        List<Column> cols = new ArrayList<>();
        for (long i = 0; i < n; i++) {
            MemorySegment c = kids.getAtIndex(ADDRESS, i).reinterpret(SCHEMA_SIZE);
            if (!c.get(ADDRESS, S_DICTIONARY).equals(MemorySegment.NULL)) {
                throw new IllegalStateException("column " + i + " is dictionary-encoded: not handled");
            }
            if (c.get(JAVA_LONG, S_N_CHILDREN) != 0) throw new IllegalStateException("column " + i + " is nested");
            cols.add(column(text(c.get(ADDRESS, S_NAME)), text(c.get(ADDRESS, S_FORMAT)),
                    (c.get(JAVA_LONG, S_FLAGS) & FLAG_NULLABLE) != 0));
        }
        Adbc.releaseAt(schema, S_RELEASE);
        Adbc.COUNTS.schemasReleased++;
        return cols;
    }

    /** A column of {@code format} (the C data interface's format strings), or refused by name. */
    static Column column(String name, String format, boolean nullable) {
        if (format.equals("l")) return new Column(name, format, nullable, Kind.FIXED, 8, new ArrowType.Int(64, true));
        if (format.equals("i")) return new Column(name, format, nullable, Kind.FIXED, 4, new ArrowType.Int(32, true));
        if (format.equals("u")) return new Column(name, format, nullable, Kind.UTF8, 0, new ArrowType.Utf8());
        if (format.startsWith("d:")) {
            String[] p = format.substring(2).split(",");
            int bits = p.length > 2 ? Integer.parseInt(p[2]) : 128;
            return new Column(name, format, nullable, Kind.FIXED, bits / 8,
                    new ArrowType.Decimal(Integer.parseInt(p[0]), Integer.parseInt(p[1]), bits));
        }
        if (format.startsWith("ts") && format.length() >= 4 && format.charAt(3) == ':') {
            ArrowType.TimeUnit unit = switch (format.charAt(2)) {
                case 's' -> ArrowType.TimeUnit.SECOND;
                case 'm' -> ArrowType.TimeUnit.MILLISECOND;
                case 'u' -> ArrowType.TimeUnit.MICROSECOND;
                case 'n' -> ArrowType.TimeUnit.NANOSECOND;
                default -> throw new IllegalStateException("timestamp format '" + format + "' of " + name);
            };
            String tz = format.substring(4);
            return new Column(name, format, nullable, Kind.FIXED, 8, new ArrowType.Timestamp(unit, tz.isEmpty() ? null : tz));
        }
        throw new IllegalStateException("Arrow format '" + format + "' of column " + name + " is not handled by the spike");
    }

    /** The stream's last error text, or a note that it has none. */
    static String lastError(MemorySegment stream) {
        try {
            MemorySegment fn = stream.get(ADDRESS, STREAM_GET_LAST_ERROR);
            if (fn.equals(MemorySegment.NULL)) return "(no get_last_error)";
            String t = text((MemorySegment) PTR1.invokeExact(fn, stream));
            return t == null ? "(no message)" : t;
        } catch (Throwable t) {
            return "(get_last_error failed: " + t + ")";
        }
    }

    /** get_next into {@code array}: its row count, or -1 at the end (release left NULL). */
    public static long next(MemorySegment stream, MemorySegment array) {
        int rc;
        try {
            rc = (int) INT2.invokeExact(stream.get(ADDRESS, STREAM_GET_NEXT), stream, array);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
        if (rc != 0) throw new IllegalStateException("get_next returned " + rc + ": " + lastError(stream));
        if (array.get(ADDRESS, A_RELEASE).equals(MemorySegment.NULL)) return -1;
        Adbc.COUNTS.arraysObtained++;
        return array.get(JAVA_LONG, A_LENGTH);
    }

    public static void releaseArray(MemorySegment array) {
        Adbc.releaseAt(array, A_RELEASE);
        Adbc.COUNTS.arraysReleased++;
    }

    /** Releases a stream the caller allocated (its struct outlives the release, so the cleared pointer is checked). */
    public static void releaseStream(MemorySegment stream) {
        Adbc.releaseAt(stream, STREAM_RELEASE);
        Adbc.COUNTS.streamsReleased++;
    }

    /** Releases a stream whose struct the producer owns and frees in its release (JDBC's Arrow export): not read after. */
    public static void releaseOwnedStream(MemorySegment stream) {
        MemorySegment fn = stream.get(ADDRESS, STREAM_RELEASE);
        try {
            Adbc.VOID1.invokeExact(fn, stream);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
        Adbc.COUNTS.streamsReleased++;
    }

    /** One column of one batch: its node and its buffers, each a segment of exactly its length. */
    public record ColumnBuffers(long length, long nulls, MemorySegment[] buffers) {
    }

    static final MemorySegment EMPTY = MemorySegment.NULL;   // a zero-length segment

    /** A batch's columns, checked against {@code cols}: offsets zero, buffer counts as the formats say. */
    public static ColumnBuffers[] columns(MemorySegment top, List<Column> cols) {
        long n = top.get(JAVA_LONG, A_LENGTH);
        if (top.get(JAVA_LONG, A_OFFSET) != 0 || top.get(JAVA_LONG, A_NULL_COUNT) != 0) {
            throw new IllegalStateException("the batch's root has an offset or nulls");
        }
        if (top.get(JAVA_LONG, A_N_CHILDREN) != cols.size()) throw new IllegalStateException("children != columns");
        MemorySegment kids = top.get(ADDRESS, A_CHILDREN).reinterpret(8L * cols.size());
        ColumnBuffers[] out = new ColumnBuffers[cols.size()];
        for (int i = 0; i < out.length; i++) {
            Column col = cols.get(i);
            MemorySegment a = kids.getAtIndex(ADDRESS, i).reinterpret(ARRAY_SIZE);
            long len = a.get(JAVA_LONG, A_LENGTH), nulls = a.get(JAVA_LONG, A_NULL_COUNT);
            if (len != n) throw new IllegalStateException(col.name() + ": length " + len + " in a batch of " + n);
            if (a.get(JAVA_LONG, A_OFFSET) != 0) throw new IllegalStateException(col.name() + ": a non-zero offset");
            if (!a.get(ADDRESS, A_DICTIONARY).equals(MemorySegment.NULL)) throw new IllegalStateException(col.name() + ": dictionary");
            long nb = a.get(JAVA_LONG, A_N_BUFFERS);
            long want = col.kind() == Kind.UTF8 ? 3 : 2;
            if (nb != want) throw new IllegalStateException(col.name() + ": " + nb + " buffers, " + want + " expected");
            MemorySegment bufs = a.get(ADDRESS, A_BUFFERS).reinterpret(8 * nb);
            MemorySegment validity;
            if (nulls == 0) {
                validity = EMPTY;
            } else {
                MemorySegment v = bufs.getAtIndex(ADDRESS, 0);
                if (v.equals(MemorySegment.NULL)) throw new IllegalStateException(col.name() + ": nulls, no validity");
                validity = v.reinterpret((len + 7) / 8);
            }
            if (col.kind() == Kind.FIXED) {
                out[i] = new ColumnBuffers(len, nulls,
                        new MemorySegment[] {validity, bufs.getAtIndex(ADDRESS, 1).reinterpret(col.width() * len)});
            } else {
                MemorySegment offs = bufs.getAtIndex(ADDRESS, 1).reinterpret(4 * (len + 1));
                if (offs.get(JAVA_INT, 0) != 0) throw new IllegalStateException(col.name() + ": offsets start past 0");
                int end = offs.getAtIndex(JAVA_INT, len);
                MemorySegment data = end == 0 ? EMPTY : bufs.getAtIndex(ADDRESS, 2).reinterpret(end);
                out[i] = new ColumnBuffers(len, nulls, new MemorySegment[] {validity, offs, data});
            }
        }
        return out;
    }
}
