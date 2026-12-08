package spike;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

/**
 * S1's FFM binding of DuckDB's built-in ADBC driver (DuckDB 1.5.6, the pinned duckdb_jdbc 1.5.6.0's native library).
 * The library exports no {@code Adbc*} symbol: {@code duckdb_adbc_init(int version, void *driver, AdbcError *error)}
 * fills a {@code struct AdbcDriver} of function pointers, and every other call goes through that table.
 *
 * <p>Layouts are read from DuckDB's vendored {@code src/include/duckdb/common/adbc/adbc.h} at tag v1.5.6 (commit
 * 069cc9f9b5): {@code AdbcStatusCode} is {@code uint8_t}; {@code AdbcError} is {message, vendor_code, sqlstate[5],
 * release, private_data, private_driver} (48 bytes); {@code AdbcDatabase}/{@code Connection}/{@code Statement} are
 * {private_data, private_driver} (16 bytes); {@code AdbcDriver} is 3 header slots, 26 ADBC 1.0.0 function pointers, 29
 * ADBC 1.1.0 ones (58 slots, 464 bytes; ADBC_DRIVER_1_0_0_SIZE = offsetof(ErrorGetDetailCount) = 232).
 *
 * <p>The binding: the init entry plus 11 driver functions (12 ADBC functions), and the C data interface's callbacks
 * the consumer must call (stream get_schema, get_next, release; array release; schema release) plus two error-path
 * ones (stream get_last_error, AdbcError.release).
 */
public final class Adbc {

    static final Linker L = Linker.nativeLinker();
    public static final int VERSION_1_0_0 = 1_000_000;

    /** The AdbcDriver's slots in declaration order (adbc.h v1.5.6). */
    public static final String[] SLOTS = {
        "private_data", "private_manager", "release",
        "DatabaseInit", "DatabaseNew", "DatabaseSetOption", "DatabaseRelease",
        "ConnectionCommit", "ConnectionGetInfo", "ConnectionGetObjects", "ConnectionGetTableSchema",
        "ConnectionGetTableTypes", "ConnectionInit", "ConnectionNew", "ConnectionSetOption", "ConnectionReadPartition",
        "ConnectionRelease", "ConnectionRollback",
        "StatementBind", "StatementBindStream", "StatementExecuteQuery", "StatementExecutePartitions",
        "StatementGetParameterSchema", "StatementNew", "StatementPrepare", "StatementRelease", "StatementSetOption",
        "StatementSetSqlQuery", "StatementSetSubstraitPlan",
        // ADBC 1.1.0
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
    public static final long DRIVER_SIZE = SLOTS.length * 8L;          // 464: ADBC 1.1.0's size, allocated zeroed
    public static final int SLOTS_1_0_0 = 29;                          // ADBC_DRIVER_1_0_0_SIZE / 8

    static int slot(String name) {
        for (int i = 0; i < SLOTS.length; i++) if (SLOTS[i].equals(name)) return i;
        throw new IllegalArgumentException(name);
    }

    static final long ERROR_SIZE = 48, ERROR_MESSAGE = 0, ERROR_RELEASE = 24;
    static final long HANDLE_SIZE = 16;

    // call shapes: (fn, args...) -> uint8 AdbcStatusCode
    static final MethodHandle ST2 = L.downcallHandle(FunctionDescriptor.of(JAVA_BYTE, ADDRESS, ADDRESS));
    static final MethodHandle ST3 = L.downcallHandle(FunctionDescriptor.of(JAVA_BYTE, ADDRESS, ADDRESS, ADDRESS));
    static final MethodHandle ST4 = L.downcallHandle(FunctionDescriptor.of(JAVA_BYTE, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    static final MethodHandle VOID1 = L.downcallHandle(FunctionDescriptor.ofVoid(ADDRESS));

    /** Every release this process made, counted (S1's exactly-once witness). */
    public static final class Counts {
        public long streamsOpened, streamsReleased, schemasObtained, schemasReleased, arraysObtained, arraysReleased,
                errorsReleased, releaseNotCleared;

        public String toString() {
            return "streams " + streamsOpened + "/" + streamsReleased + ", schemas " + schemasObtained + "/"
                    + schemasReleased + ", arrays " + arraysObtained + "/" + arraysReleased + ", errors released "
                    + errorsReleased + ", release pointer not cleared after release " + releaseNotCleared;
        }

        public boolean balanced() {
            return streamsOpened == streamsReleased && schemasObtained == schemasReleased
                    && arraysObtained == arraysReleased && releaseNotCleared == 0;
        }
    }

    public static final Counts COUNTS = new Counts();

    /** Calls a release callback held at {@code releaseOffset} of {@code struct}, then checks the producer cleared it. */
    static void releaseAt(MemorySegment struct, long releaseOffset) {
        MemorySegment fn = struct.get(ADDRESS, releaseOffset);
        if (fn.equals(MemorySegment.NULL)) throw new IllegalStateException("released twice: release is NULL");
        try {
            VOID1.invokeExact(fn, struct);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
        if (!struct.get(ADDRESS, releaseOffset).equals(MemorySegment.NULL)) COUNTS.releaseNotCleared++;
    }

    public static final class AdbcException extends RuntimeException {
        public final int status;

        AdbcException(String call, int status, String message) {
            super(call + " -> ADBC status " + status + ": " + message);
            this.status = status;
        }
    }

    /** The driver table, filled once by duckdb_adbc_init. */
    public static final class Driver {
        final MemorySegment table;
        final MemorySegment error;
        final MemorySegment databaseNew, databaseSetOption, databaseInit, databaseRelease, connectionNew,
                connectionInit, connectionRelease, statementNew, statementSetSqlQuery, statementExecuteQuery,
                statementRelease;
        public final MemorySegment initAddress;

        public Driver(SymbolLookup lookup) {
            initAddress = lookup.find("duckdb_adbc_init")
                    .orElseThrow(() -> new IllegalStateException("duckdb_adbc_init is not exported"));
            MethodHandle init = L.downcallHandle(initAddress, FunctionDescriptor.of(JAVA_BYTE, JAVA_INT, ADDRESS, ADDRESS));
            table = Arena.global().allocate(DRIVER_SIZE, 8);     // zeroed
            error = Arena.global().allocate(ERROR_SIZE, 8);
            byte st;
            try {
                st = (byte) init.invokeExact(VERSION_1_0_0, table, error);
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
            check("duckdb_adbc_init", st);
            databaseNew = fn("DatabaseNew");
            databaseSetOption = fn("DatabaseSetOption");
            databaseInit = fn("DatabaseInit");
            databaseRelease = fn("DatabaseRelease");
            connectionNew = fn("ConnectionNew");
            connectionInit = fn("ConnectionInit");
            connectionRelease = fn("ConnectionRelease");
            statementNew = fn("StatementNew");
            statementSetSqlQuery = fn("StatementSetSqlQuery");
            statementExecuteQuery = fn("StatementExecuteQuery");
            statementRelease = fn("StatementRelease");
        }

        MemorySegment fn(String name) {
            MemorySegment p = table.getAtIndex(ADDRESS, slot(name));
            if (p.equals(MemorySegment.NULL)) throw new IllegalStateException("the driver left " + name + " NULL");
            return p;
        }

        /** Slot i's pointer, for the table check. */
        public MemorySegment slotPointer(int i) {
            return table.getAtIndex(ADDRESS, i);
        }

        /** Throws with the driver's message on a status other than OK, releasing the error. */
        void check(String call, byte status) {
            int s = status & 0xFF;
            String message = null;
            MemorySegment release = error.get(ADDRESS, ERROR_RELEASE);
            if (!release.equals(MemorySegment.NULL)) {
                MemorySegment m = error.get(ADDRESS, ERROR_MESSAGE);
                message = m.equals(MemorySegment.NULL) ? "(no message)" : m.reinterpret(Long.MAX_VALUE).getString(0);
                releaseAt(error, ERROR_RELEASE);
                COUNTS.errorsReleased++;
            }
            error.fill((byte) 0);
            if (s != 0) throw new AdbcException(call, s, message);
        }

        public Database database(Arena arena, String... options) {
            MemorySegment db = arena.allocate(HANDLE_SIZE, 8);
            call2("DatabaseNew", databaseNew, db);
            for (int i = 0; i < options.length; i += 2) {
                byte st;
                try {
                    st = (byte) ST4.invokeExact(databaseSetOption, db, arena.allocateFrom(options[i]),
                            arena.allocateFrom(options[i + 1]), error);
                } catch (Throwable t) {
                    throw new IllegalStateException(t);
                }
                check("DatabaseSetOption(" + options[i] + ")", st);
            }
            call2("DatabaseInit", databaseInit, db);
            return new Database(this, db);
        }

        void call2(String name, MemorySegment fn, MemorySegment handle) {
            byte st;
            try {
                st = (byte) ST2.invokeExact(fn, handle, error);
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
            check(name, st);
        }

        void call3(String name, MemorySegment fn, MemorySegment a, MemorySegment b) {
            byte st;
            try {
                st = (byte) ST3.invokeExact(fn, a, b, error);
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
            check(name, st);
        }
    }

    public record Database(Driver d, MemorySegment handle) implements AutoCloseable {
        public Connection connect(Arena arena) {
            MemorySegment c = arena.allocate(HANDLE_SIZE, 8);
            d.call2("ConnectionNew", d.connectionNew, c);
            d.call3("ConnectionInit", d.connectionInit, c, handle);
            return new Connection(d, c);
        }

        public void close() {
            d.call2("DatabaseRelease", d.databaseRelease, handle);
        }
    }

    public record Connection(Driver d, MemorySegment handle) implements AutoCloseable {
        /** A statement of {@code sql}, executed: the stream (and the statement, released by the caller after it). */
        public Statement statement(Arena arena, String sql) {
            MemorySegment s = arena.allocate(HANDLE_SIZE, 8);
            d.call3("StatementNew", d.statementNew, handle, s);
            d.call3("StatementSetSqlQuery", d.statementSetSqlQuery, s, arena.allocateFrom(sql));
            return new Statement(d, s);
        }

        public void close() {
            d.call2("ConnectionRelease", d.connectionRelease, handle);
        }
    }

    public record Statement(Driver d, MemorySegment handle) implements AutoCloseable {
        /** StatementExecuteQuery into {@code stream} (a zeroed 40-byte ArrowArrayStream); rows affected returned. */
        public long execute(Arena arena, MemorySegment stream) {
            MemorySegment rows = arena.allocate(JAVA_LONG);
            byte st;
            try {
                st = (byte) ST4.invokeExact(d.statementExecuteQuery, handle, stream, rows, d.error);
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
            d.check("StatementExecuteQuery", st);
            if (!stream.get(ADDRESS, CData.STREAM_RELEASE).equals(MemorySegment.NULL)) COUNTS.streamsOpened++;
            return rows.get(JAVA_LONG, 0);
        }

        public void close() {
            d.call2("StatementRelease", d.statementRelease, handle);
        }
    }
}
