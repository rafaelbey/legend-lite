package s6;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_INT_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * S6's FFM binding of an ADBC driver, driver-agnostic: a shared library and its init entry (the ADBC standard's
 * {@code AdbcDriverInit(int version, struct AdbcDriver *driver, struct AdbcError *error)}), asked for ADBC 1.1.0. Every
 * other call goes through the driver table the entry fills, so a second driver is a second library path, not a second
 * binding (the user's word, 2026-12-08: "we should only use adbc in a way we can switch things").
 *
 * <p>The same shape as S1's binding of DuckDB's built-in driver ({@code spikes/arrow-p1/s1-s5/src/spike/Adbc.java} on
 * {@code claude/arrow-p1-s1-s5}), with two differences: the library is opened by path with
 * {@link SymbolLookup#libraryLookup(Path, Arena)} in the global arena (a Go shared library cannot be unloaded: its
 * runtime's threads keep running), and nothing here checks a column's format (the stream's formats are recorded, raw).
 *
 * <p>Layouts are upstream {@code adbc.h} (ADBC 1.1.0) and the Arrow C data interface: {@code AdbcStatusCode} is
 * {@code uint8_t}; {@code AdbcError} is {message, vendor_code, sqlstate[5], release, private_data, private_driver}, 48
 * bytes; {@code AdbcDatabase}/{@code Connection}/{@code Statement} are {private_data, private_driver}, 16 bytes;
 * {@code AdbcDriver} is 3 header slots and 55 function pointers, 464 bytes.
 */
public final class AdbcFfm {

    static final Linker L = Linker.nativeLinker();
    public static final int VERSION_1_1_0 = 1_001_000;

    /** The AdbcDriver's slots in declaration order (upstream adbc.h, ADBC 1.1.0). */
    static final String[] SLOTS = {
        "private_data", "private_manager", "release",
        "DatabaseInit", "DatabaseNew", "DatabaseSetOption", "DatabaseRelease",
        "ConnectionCommit", "ConnectionGetInfo", "ConnectionGetObjects", "ConnectionGetTableSchema",
        "ConnectionGetTableTypes", "ConnectionInit", "ConnectionNew", "ConnectionSetOption", "ConnectionReadPartition",
        "ConnectionRelease", "ConnectionRollback",
        "StatementBind", "StatementBindStream", "StatementExecuteQuery", "StatementExecutePartitions",
        "StatementGetParameterSchema", "StatementNew", "StatementPrepare", "StatementRelease", "StatementSetOption",
        "StatementSetSqlQuery", "StatementSetSubstraitPlan",
        "ErrorGetDetailCount", "ErrorGetDetail", "ErrorFromArrayStream",
        "DatabaseGetOption", "DatabaseGetOptionBytes", "DatabaseGetOptionDouble", "DatabaseGetOptionInt",
        "DatabaseSetOptionBytes", "DatabaseSetOptionDouble", "DatabaseSetOptionInt",
        "ConnectionCancel", "ConnectionGetOption", "ConnectionGetOptionBytes", "ConnectionGetOptionDouble",
        "ConnectionGetOptionInt", "ConnectionGetStatistics", "ConnectionGetStatisticNames", "ConnectionSetOptionBytes",
        "ConnectionSetOptionDouble", "ConnectionSetOptionInt",
        "StatementCancel", "StatementExecuteSchema", "StatementGetOption", "StatementGetOptionBytes",
        "StatementGetOptionDouble", "StatementGetOptionInt", "StatementSetOptionBytes", "StatementSetOptionDouble",
        "StatementSetOptionInt",
    };
    static final long DRIVER_SIZE = SLOTS.length * 8L;
    static final long ERROR_SIZE = 48, ERROR_MESSAGE = 0, ERROR_RELEASE = 24, HANDLE_SIZE = 16;

    // the Arrow C data interface
    static final long STREAM_SIZE = 40, STREAM_GET_SCHEMA = 0, STREAM_GET_NEXT = 8, STREAM_GET_LAST_ERROR = 16,
            STREAM_RELEASE = 24;
    static final long SCHEMA_SIZE = 72, S_FORMAT = 0, S_NAME = 8, S_METADATA = 16, S_FLAGS = 24, S_N_CHILDREN = 32,
            S_CHILDREN = 40, S_RELEASE = 56;
    static final long ARRAY_SIZE = 80, A_LENGTH = 0, A_NULL_COUNT = 8, A_OFFSET = 16, A_N_BUFFERS = 24,
            A_N_CHILDREN = 32, A_BUFFERS = 40, A_CHILDREN = 48, A_RELEASE = 64;

    static final MethodHandle ST2 = L.downcallHandle(FunctionDescriptor.of(JAVA_BYTE, ADDRESS, ADDRESS));
    static final MethodHandle ST3 = L.downcallHandle(FunctionDescriptor.of(JAVA_BYTE, ADDRESS, ADDRESS, ADDRESS));
    static final MethodHandle ST4 = L.downcallHandle(FunctionDescriptor.of(JAVA_BYTE, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    static final MethodHandle VOID1 = L.downcallHandle(FunctionDescriptor.ofVoid(ADDRESS));
    static final MethodHandle INT2 = L.downcallHandle(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle PTR1 = L.downcallHandle(FunctionDescriptor.of(ADDRESS, ADDRESS));

    /** Every release this process made, counted: each obtained struct released exactly once. */
    public static final class Counts {
        public long streamsOpened, streamsReleased, schemasObtained, schemasReleased, arraysObtained, arraysReleased,
                releaseNotCleared;
        /** Which structs' release callbacks left their release pointer set (the C data interface says it is cleared). */
        public final java.util.Map<String, Long> notClearedBy = new java.util.TreeMap<>();

        /** Every struct obtained was released, once (a second release finds NULL and throws). The producer's clearing of
         *  the release pointer is reported beside it, not folded in: Snowflake's driver leaves a stream's set. */
        public boolean balanced() {
            return streamsOpened == streamsReleased && schemasObtained == schemasReleased
                    && arraysObtained == arraysReleased;
        }

        public String toString() {
            return "streams " + streamsOpened + "/" + streamsReleased + ", schemas " + schemasObtained + "/"
                    + schemasReleased + ", arrays " + arraysObtained + "/" + arraysReleased
                    + "; the producer left the release pointer set after release: " + releaseNotCleared
                    + (notClearedBy.isEmpty() ? "" : " " + notClearedBy);
        }
    }

    public static final Counts COUNTS = new Counts();

    static void releaseAt(MemorySegment struct, long releaseOffset, String kind) {
        MemorySegment fn = struct.get(ADDRESS, releaseOffset);
        if (fn.equals(MemorySegment.NULL)) throw new IllegalStateException("released twice: release is NULL");
        try {
            VOID1.invokeExact(fn, struct);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
        if (!struct.get(ADDRESS, releaseOffset).equals(MemorySegment.NULL)) {
            COUNTS.releaseNotCleared++;
            COUNTS.notClearedBy.merge(kind, 1L, Long::sum);
        }
    }

    static String text(MemorySegment p) {
        return p.equals(MemorySegment.NULL) ? null : p.reinterpret(Long.MAX_VALUE).getString(0);
    }

    public static final class AdbcException extends RuntimeException {
        AdbcException(String call, int status, String message) {
            super(call + " -> ADBC status " + status + ": " + message);
        }
    }

    /** The driver: its library opened, its table filled once by the init entry. */
    public static final class Driver {
        final MemorySegment table = Arena.global().allocate(DRIVER_SIZE, 8);   // zeroed
        final MemorySegment error = Arena.global().allocate(ERROR_SIZE, 8);
        public final long loadNanos, initNanos;

        public Driver(Path library, String initSymbol) {
            long t0 = System.nanoTime();
            SymbolLookup lookup = SymbolLookup.libraryLookup(library, Arena.global());
            MemorySegment initAddress = lookup.find(initSymbol)
                    .orElseThrow(() -> new IllegalStateException(initSymbol + " is not exported by " + library));
            long t1 = System.nanoTime();
            MethodHandle init = L.downcallHandle(initAddress, FunctionDescriptor.of(JAVA_BYTE, JAVA_INT, ADDRESS, ADDRESS));
            byte st;
            try {
                st = (byte) init.invokeExact(VERSION_1_1_0, table, error);
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
            check(initSymbol + "(ADBC 1.1.0)", st);
            loadNanos = t1 - t0;
            initNanos = System.nanoTime() - t1;
        }

        /** How many of the table's 55 function slots the driver filled. */
        public int filledSlots() {
            int n = 0;
            for (int i = 3; i < SLOTS.length; i++) if (!table.getAtIndex(ADDRESS, i).equals(MemorySegment.NULL)) n++;
            return n;
        }

        MemorySegment fn(String name) {
            for (int i = 0; i < SLOTS.length; i++) {
                if (SLOTS[i].equals(name)) {
                    MemorySegment p = table.getAtIndex(ADDRESS, i);
                    if (p.equals(MemorySegment.NULL)) throw new IllegalStateException("the driver left " + name + " NULL");
                    return p;
                }
            }
            throw new IllegalArgumentException(name);
        }

        void check(String call, byte status) {
            int s = status & 0xFF;
            String message = null;
            if (!error.get(ADDRESS, ERROR_RELEASE).equals(MemorySegment.NULL)) {
                message = text(error.get(ADDRESS, ERROR_MESSAGE));
                releaseAt(error, ERROR_RELEASE, "error");
            }
            error.fill((byte) 0);
            if (s != 0) throw new AdbcException(call, s, message == null ? "(no message)" : message);
        }

        void call(String name, MethodHandle shape, MemorySegment... args) {
            byte st;
            try {
                st = switch (args.length) {
                    case 1 -> (byte) shape.invokeExact(fn(name), args[0], error);
                    case 2 -> (byte) shape.invokeExact(fn(name), args[0], args[1], error);
                    case 3 -> (byte) shape.invokeExact(fn(name), args[0], args[1], args[2], error);
                    default -> throw new IllegalArgumentException();
                };
            } catch (RuntimeException e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
            check(name, st);
        }

        /** A database with {@code options} (name, value pairs; a value is never printed). */
        public MemorySegment database(Arena arena, Map<String, String> options) {
            MemorySegment db = arena.allocate(HANDLE_SIZE, 8);
            call("DatabaseNew", ST2, db);
            for (Map.Entry<String, String> o : options.entrySet()) {
                call("DatabaseSetOption", ST4, db, arena.allocateFrom(o.getKey()), arena.allocateFrom(o.getValue()));
            }
            call("DatabaseInit", ST2, db);
            return db;
        }

        public MemorySegment connect(Arena arena, MemorySegment db) {
            MemorySegment c = arena.allocate(HANDLE_SIZE, 8);
            call("ConnectionNew", ST2, c);
            call("ConnectionInit", ST3, c, db);
            return c;
        }

        public MemorySegment statement(Arena arena, MemorySegment connection, String sql) {
            MemorySegment s = arena.allocate(HANDLE_SIZE, 8);
            call("StatementNew", ST3, connection, s);
            call("StatementSetSqlQuery", ST3, s, arena.allocateFrom(sql));
            return s;
        }

        /** StatementExecuteQuery into {@code stream}, a zeroed 40-byte ArrowArrayStream. */
        public void execute(Arena arena, MemorySegment statement, MemorySegment stream) {
            call("StatementExecuteQuery", ST4, statement, stream, arena.allocate(JAVA_LONG));
            if (!stream.get(ADDRESS, STREAM_RELEASE).equals(MemorySegment.NULL)) COUNTS.streamsOpened++;
        }

        public void releaseStatement(MemorySegment s) {
            call("StatementRelease", ST2, s);
        }

        public void releaseConnection(MemorySegment c) {
            call("ConnectionRelease", ST2, c);
        }

        public void releaseDatabase(MemorySegment db) {
            call("DatabaseRelease", ST2, db);
        }
    }

    /** One column as the stream's schema states it: its format string and its field metadata, raw. */
    public record Column(String name, String format, boolean nullable, Map<String, String> metadata) {
    }

    /** The stream's schema, read and released. */
    public static List<Column> schema(MemorySegment stream, Arena arena) {
        MemorySegment schema = arena.allocate(SCHEMA_SIZE, 8);
        int rc;
        try {
            rc = (int) INT2.invokeExact(stream.get(ADDRESS, STREAM_GET_SCHEMA), stream, schema);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
        if (rc != 0) throw new IllegalStateException("get_schema returned " + rc + ": " + lastError(stream));
        COUNTS.schemasObtained++;
        long n = schema.get(JAVA_LONG, S_N_CHILDREN);
        MemorySegment kids = schema.get(ADDRESS, S_CHILDREN).reinterpret(8 * n);
        List<Column> cols = new ArrayList<>();
        for (long i = 0; i < n; i++) {
            MemorySegment c = kids.getAtIndex(ADDRESS, i).reinterpret(SCHEMA_SIZE);
            cols.add(new Column(text(c.get(ADDRESS, S_NAME)), text(c.get(ADDRESS, S_FORMAT)),
                    (c.get(JAVA_LONG, S_FLAGS) & 2) != 0, metadata(c.get(ADDRESS, S_METADATA))));
        }
        releaseAt(schema, S_RELEASE, "schema");
        COUNTS.schemasReleased++;
        return cols;
    }

    /** The C data interface's metadata encoding: int32 n, then n times (int32 length, key, int32 length, value). */
    static Map<String, String> metadata(MemorySegment p) {
        Map<String, String> out = new LinkedHashMap<>();
        if (p.equals(MemorySegment.NULL)) return out;
        MemorySegment m = p.reinterpret(Long.MAX_VALUE);
        int n = m.get(JAVA_INT_UNALIGNED, 0);
        long at = 4;
        for (int i = 0; i < n; i++) {
            int kl = m.get(JAVA_INT_UNALIGNED, at);
            String k = new String(m.asSlice(at + 4, kl).toArray(JAVA_BYTE), StandardCharsets.UTF_8);
            at += 4 + kl;
            int vl = m.get(JAVA_INT_UNALIGNED, at);
            String v = new String(m.asSlice(at + 4, vl).toArray(JAVA_BYTE), StandardCharsets.UTF_8);
            at += 4 + vl;
            out.put(k, v);
        }
        return out;
    }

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

    /** get_next into {@code array}: its row count, or -1 at the end. */
    public static long next(MemorySegment stream, MemorySegment array) {
        int rc;
        try {
            rc = (int) INT2.invokeExact(stream.get(ADDRESS, STREAM_GET_NEXT), stream, array);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
        if (rc != 0) throw new IllegalStateException("get_next returned " + rc + ": " + lastError(stream));
        if (array.get(ADDRESS, A_RELEASE).equals(MemorySegment.NULL)) return -1;
        COUNTS.arraysObtained++;
        return array.get(JAVA_LONG, A_LENGTH);
    }

    public static void releaseArray(MemorySegment array) {
        releaseAt(array, A_RELEASE, "array");
        COUNTS.arraysReleased++;
    }

    public static void releaseStream(MemorySegment stream) {
        releaseAt(stream, STREAM_RELEASE, "stream");
        COUNTS.streamsReleased++;
    }

    /** Child {@code i} of a batch's root struct array. */
    public static MemorySegment child(MemorySegment top, int i) {
        long n = top.get(JAVA_LONG, A_N_CHILDREN);
        return top.get(ADDRESS, A_CHILDREN).reinterpret(8 * n).getAtIndex(ADDRESS, i).reinterpret(ARRAY_SIZE);
    }

    /**
     * The sum of an integer column's values in one batch, read from its data buffer: {@code l} (int64), {@code i},
     * {@code s}, {@code c}, or {@code d:p,s} (decimal128, its low 64 bits: every value here is below 2^63). Nulls are
     * skipped by the validity bitmap.
     */
    public static long sum(MemorySegment a, String format) {
        long len = a.get(JAVA_LONG, A_LENGTH), off = a.get(JAVA_LONG, A_OFFSET);
        long nb = a.get(JAVA_LONG, A_N_BUFFERS);
        MemorySegment bufs = a.get(ADDRESS, A_BUFFERS).reinterpret(8 * nb);
        MemorySegment validity = bufs.getAtIndex(ADDRESS, 0);
        MemorySegment data = bufs.getAtIndex(ADDRESS, 1).reinterpret(Long.MAX_VALUE);
        MemorySegment v = validity.equals(MemorySegment.NULL) ? null : validity.reinterpret(Long.MAX_VALUE);
        int width = switch (format.startsWith("d:") ? "d" : format) {
            case "l" -> 8;
            case "i" -> 4;
            case "s" -> 2;
            case "c" -> 1;
            case "d" -> 16;
            default -> throw new IllegalStateException("no integer read for format '" + format + "'");
        };
        long s = 0;
        for (long i = off; i < off + len; i++) {
            if (v != null && (v.get(JAVA_BYTE, i >>> 3) & (1 << (i & 7))) == 0) continue;
            s += switch (width) {
                case 8, 16 -> data.get(JAVA_LONG, i * width);
                case 4 -> data.get(JAVA_INT, i * 4);
                case 2 -> data.get(java.lang.foreign.ValueLayout.JAVA_SHORT, i * 2);
                default -> data.get(JAVA_BYTE, i);
            };
        }
        return s;
    }

    /** A column's nulls in one batch: its null_count, or the bitmap counted when the producer left it -1. */
    public static long nulls(MemorySegment a) {
        long nc = a.get(JAVA_LONG, A_NULL_COUNT);
        if (nc >= 0) return nc;
        long len = a.get(JAVA_LONG, A_LENGTH), off = a.get(JAVA_LONG, A_OFFSET);
        MemorySegment validity = a.get(ADDRESS, A_BUFFERS).reinterpret(8).getAtIndex(ADDRESS, 0);
        if (validity.equals(MemorySegment.NULL)) return 0;
        MemorySegment v = validity.reinterpret(Long.MAX_VALUE);
        long n = 0;
        for (long i = off; i < off + len; i++) if ((v.get(JAVA_BYTE, i >>> 3) & (1 << (i & 7))) == 0) n++;
        return n;
    }
}
