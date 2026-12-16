import static java.lang.foreign.ValueLayout.*;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

/**
 * Step 8a's spike, D20 and A6 (serving path, 2026-12-13): DuckDB's C API on the pinned library (the driver jar's
 * libduckdb_java.so, 1.5.6.0), called through FFM. Never committed as product code: a probe.
 *  1. which Arrow format DuckDB's export gives each timestamp type, and the first value's unit;
 *  2. a streamed read whose query fails late: does fetch_chunk end with NULL and result_error carry the message;
 *  3. duckdb_interrupt from another thread during a streamed read;
 *  4. the time to read N rows streamed, chunk by chunk, each chunk converted to Arrow and its buffers touched;
 *     4b. the same with every cell decoded into a Java value (HOMEWORK.md 25 has the runs; JProbe.java the JDBC side).
 * Run: java --enable-native-access=ALL-UNNAMED CProbe.java LIBDUCKDB [ROWS], LIBDUCKDB being
 * libduckdb_java.so_linux_amd64 unzipped from duckdb_jdbc-1.5.6.0.jar.
 */
public final class CProbe {
    static final Linker L = Linker.nativeLinker();
    static SymbolLookup lib;
    static final StructLayout RESULT = MemoryLayout.structLayout(JAVA_LONG, JAVA_LONG, JAVA_LONG, ADDRESS, ADDRESS, ADDRESS);

    static MethodHandle fn(String name, FunctionDescriptor d) {
        return L.downcallHandle(lib.find(name).orElseThrow(() -> new IllegalStateException("no " + name)), d);
    }

    static MethodHandle openExt, connect, prepare, prepareError, execStreaming, execPrepared, fetchChunk, resultError,
            resultErrorType, destroyResult, chunkSize, destroyChunk, arrowOptions, chunkToArrow, toArrowSchema,
            columnCount, columnType, columnName, interrupt, errHas, errMsg, errDestroy, destroyPrepare, release,
            disconnect, close, isStreaming;

    static void bind() {
        openExt = fn("duckdb_open_ext", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        connect = fn("duckdb_connect", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        disconnect = fn("duckdb_disconnect", FunctionDescriptor.ofVoid(ADDRESS));
        close = fn("duckdb_close", FunctionDescriptor.ofVoid(ADDRESS));
        prepare = fn("duckdb_prepare", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        prepareError = fn("duckdb_prepare_error", FunctionDescriptor.of(ADDRESS, ADDRESS));
        destroyPrepare = fn("duckdb_destroy_prepare", FunctionDescriptor.ofVoid(ADDRESS));
        execStreaming = fn("duckdb_execute_prepared_streaming", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        execPrepared = fn("duckdb_execute_prepared", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        isStreaming = fn("duckdb_result_is_streaming", FunctionDescriptor.of(JAVA_BOOLEAN, RESULT));
        fetchChunk = fn("duckdb_fetch_chunk", FunctionDescriptor.of(ADDRESS, RESULT));
        resultError = fn("duckdb_result_error", FunctionDescriptor.of(ADDRESS, ADDRESS));
        resultErrorType = fn("duckdb_result_error_type", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        destroyResult = fn("duckdb_destroy_result", FunctionDescriptor.ofVoid(ADDRESS));
        chunkSize = fn("duckdb_data_chunk_get_size", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
        destroyChunk = fn("duckdb_destroy_data_chunk", FunctionDescriptor.ofVoid(ADDRESS));
        arrowOptions = fn("duckdb_connection_get_arrow_options", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
        chunkToArrow = fn("duckdb_data_chunk_to_arrow", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        toArrowSchema = fn("duckdb_to_arrow_schema",
                FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS));
        columnCount = fn("duckdb_column_count", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
        columnType = fn("duckdb_column_logical_type", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_LONG));
        columnName = fn("duckdb_column_name", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_LONG));
        interrupt = fn("duckdb_interrupt", FunctionDescriptor.ofVoid(ADDRESS));
        errHas = fn("duckdb_error_data_has_error", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS));
        errMsg = fn("duckdb_error_data_message", FunctionDescriptor.of(ADDRESS, ADDRESS));
        errDestroy = fn("duckdb_destroy_error_data", FunctionDescriptor.ofVoid(ADDRESS));
        release = L.downcallHandle(FunctionDescriptor.ofVoid(ADDRESS));
    }

    static String str(MemorySegment p) {
        return p.equals(MemorySegment.NULL) ? null : p.reinterpret(Long.MAX_VALUE).getString(0);
    }

    static MemorySegment db, con, opts;

    static void open() throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment pdb = a.allocate(ADDRESS), err = a.allocate(ADDRESS), pcon = a.allocate(ADDRESS);
            int s = (int) openExt.invokeExact(MemorySegment.NULL, pdb, MemorySegment.NULL, err);
            if (s != 0) throw new IllegalStateException("open: " + str(err.get(ADDRESS, 0)));
            db = pdb.get(ADDRESS, 0);
            if ((int) connect.invokeExact(db, pcon) != 0) throw new IllegalStateException("connect");
            con = pcon.get(ADDRESS, 0);
            MemorySegment po = a.allocate(ADDRESS);
            arrowOptions.invokeExact(con, po);
            opts = po.get(ADDRESS, 0);
        }
    }

    /** Runs one statement, streamed; returns the result segment (caller destroys). */
    static MemorySegment run(Arena a, String sql, boolean streamed) throws Throwable {
        MemorySegment pps = a.allocate(ADDRESS);
        int s = (int) prepare.invokeExact(con, a.allocateFrom(sql), pps);
        MemorySegment ps = pps.get(ADDRESS, 0);
        if (s != 0) throw new IllegalStateException("prepare: " + str((MemorySegment) prepareError.invokeExact(ps)));
        MemorySegment res = a.allocate(RESULT);
        s = streamed ? (int) execStreaming.invokeExact(ps, res) : (int) execPrepared.invokeExact(ps, res);
        destroyPrepare.invokeExact(pps);
        if (s != 0) {
            String m = str((MemorySegment) resultError.invokeExact(res));
            destroyResult.invokeExact(res);
            throw new IllegalStateException("execute: " + m);
        }
        return res;
    }

    static void exec(String sql) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment res = run(a, sql, false);
            destroyResult.invokeExact(res);
        }
    }

    // ArrowSchema: format@0 name@8 metadata@16 flags@24 n_children@32 children@40 dictionary@48 release@56 private@64
    // ArrowArray: length@0 null_count@8 offset@16 n_buffers@24 n_children@32 buffers@40 children@48 dict@56 release@64
    static void timestamps() throws Throwable {
        System.out.println("== 1. timestamp formats in DuckDB's Arrow export (pinned library) ==");
        exec("SET TimeZone='UTC'");
        formats("SELECT TIMESTAMP '2024-01-02 03:04:05.123456' AS ts, "
                + "TIMESTAMP_NS '2024-01-02 03:04:05.123456789' AS ts_ns, "
                + "TIMESTAMP_MS '2024-01-02 03:04:05.123' AS ts_ms, "
                + "TIMESTAMP_S '2024-01-02 03:04:05' AS ts_s, "
                + "TIMESTAMPTZ '2024-01-02 03:04:05.123456+00' AS ts_tz, "
                + "DATE '2024-01-02' AS d, TIME '03:04:05.123456' AS t, 1.25::DECIMAL(4,2) AS dec4, "
                + "1.25::DECIMAL(18,2) AS dec18, 1.25::DECIMAL(38,2) AS dec38, 'x'::VARCHAR AS v, "
                + "123::HUGEINT AS h, [1,2]::INTEGER[] AS l");
        System.out.println("== 1b. the other types lite answers or may meet ==");
        formats("SELECT INTERVAL 3 DAY AS iv, uuid() AS u, 'ab'::BLOB AS b, 'x'::ENUM_T AS e, "
                + "{'a': 1} AS st, MAP {'k': 1} AS m, 18446744073709551615::UBIGINT AS ub, "
                + "'{\"a\":1}'::JSON AS j, TIMETZ '03:04:05+01' AS ttz, 1.5::FLOAT AS f, 2::TINYINT AS ti");
        for (String h : new String[] {"170141183460469231731687303715884105727::HUGEINT",
                "99999999999999999999999999999999999999::HUGEINT", "100000000000000000000000000000000000000::HUGEINT",
                "340282366920938463463374607431768211455::UHUGEINT"}) {
            try {
                formats("SELECT " + h + " AS big");
            } catch (IllegalStateException e) {
                System.out.println("  " + h + ": " + e.getMessage());
            }
        }
    }

    static void formats(String sql) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment res = run(a, sql, true);
            long n = (long) columnCount.invokeExact(res);
            MemorySegment types = a.allocate(ADDRESS, n), names = a.allocate(ADDRESS, n);
            for (long i = 0; i < n; i++) {
                types.setAtIndex(ADDRESS, i, (MemorySegment) columnType.invokeExact(res, i));
                names.setAtIndex(ADDRESS, i, (MemorySegment) columnName.invokeExact(res, i));
            }
            MemorySegment schema = a.allocate(72);
            MemorySegment err = (MemorySegment) toArrowSchema.invokeExact(opts, types, names, n, schema);
            if (!err.equals(MemorySegment.NULL) && (boolean) errHas.invokeExact(err))
                throw new IllegalStateException("schema: " + str((MemorySegment) errMsg.invokeExact(err)));
            MemorySegment chunk = (MemorySegment) fetchChunk.invokeExact(res);
            MemorySegment arr = a.allocate(80);
            err = (MemorySegment) chunkToArrow.invokeExact(opts, chunk, arr);
            if (!err.equals(MemorySegment.NULL) && (boolean) errHas.invokeExact(err))
                throw new IllegalStateException("to arrow: " + str((MemorySegment) errMsg.invokeExact(err)));
            MemorySegment children = schema.get(ADDRESS, 40).reinterpret(8 * n);
            MemorySegment achildren = arr.get(ADDRESS, 48).reinterpret(8 * n);
            for (long i = 0; i < n; i++) {
                MemorySegment c = children.getAtIndex(ADDRESS, i).reinterpret(72);
                MemorySegment ac = achildren.getAtIndex(ADDRESS, i).reinterpret(80);
                long nbuf = ac.get(JAVA_LONG, 24);
                MemorySegment bufs = ac.get(ADDRESS, 40).reinterpret(8 * nbuf);
                String fmt = str(c.get(ADDRESS, 0));
                String first = "";
                if (nbuf >= 2 && fmt.startsWith("ts") || fmt.equals("tdD") || fmt.startsWith("ttu") || fmt.equals("l")) {
                    MemorySegment data = bufs.getAtIndex(ADDRESS, 1).reinterpret(16);
                    first = fmt.equals("tdD") ? " first=" + data.get(JAVA_INT, 0) : " first=" + data.get(JAVA_LONG, 0);
                } else if (fmt.startsWith("d:")) {
                    MemorySegment data = bufs.getAtIndex(ADDRESS, 1).reinterpret(16);
                    first = " first=" + java.math.BigInteger.valueOf(data.get(JAVA_LONG, 8)).shiftLeft(64)
                            .add(new java.math.BigInteger(Long.toUnsignedString(data.get(JAVA_LONG, 0))));
                }
                System.out.printf("  %-6s format=%-10s buffers=%d%s%n", str(c.get(ADDRESS, 8)), fmt, nbuf, first);
            }
            MemorySegment rel = arr.get(ADDRESS, 64);
            if (!rel.equals(MemorySegment.NULL)) release.invokeExact(rel, arr);
            rel = schema.get(ADDRESS, 56);
            if (!rel.equals(MemorySegment.NULL)) release.invokeExact(rel, schema);
            MemorySegment pc = a.allocate(ADDRESS);
            pc.set(ADDRESS, 0, chunk);
            destroyChunk.invokeExact(pc);
            destroyResult.invokeExact(res);
        }
    }

    /** Reads every chunk of a streamed result; returns {rows, chunks}; prints how it ended. */
    static long[] drain(Arena a, MemorySegment res, boolean toArrow, String label) throws Throwable {
        long rows = 0, chunks = 0, touch = 0;
        MemorySegment arr = a.allocate(80), pc = a.allocate(ADDRESS);
        while (true) {
            MemorySegment chunk = (MemorySegment) fetchChunk.invokeExact(res);
            if (chunk.equals(MemorySegment.NULL)) break;
            long size = (long) chunkSize.invokeExact(chunk);
            if (size == 0) {
                pc.set(ADDRESS, 0, chunk);
                destroyChunk.invokeExact(pc);
                break;
            }
            if (toArrow) {
                MemorySegment err = (MemorySegment) chunkToArrow.invokeExact(opts, chunk, arr);
                if (!err.equals(MemorySegment.NULL) && (boolean) errHas.invokeExact(err))
                    throw new IllegalStateException("to arrow: " + str((MemorySegment) errMsg.invokeExact(err)));
                long nc = arr.get(JAVA_LONG, 32);
                MemorySegment ch = arr.get(ADDRESS, 48).reinterpret(8 * nc);
                if (EVERY_CELL && nc == 4) {
                    touch += everyCell(ch, size);
                } else for (long c = 0; c < nc; c++) {
                    MemorySegment ac = ch.getAtIndex(ADDRESS, c).reinterpret(80);
                    MemorySegment bufs = ac.get(ADDRESS, 40).reinterpret(8 * ac.get(JAVA_LONG, 24));
                    MemorySegment data = bufs.getAtIndex(ADDRESS, 1).reinterpret(8 * size);
                    touch += data.get(JAVA_LONG, 8 * (size - 1)); // the last cell of each column, through its buffer
                }
                MemorySegment rel = arr.get(ADDRESS, 64);
                if (!rel.equals(MemorySegment.NULL)) release.invokeExact(rel, arr);
            }
            rows += size;
            chunks++;
            pc.set(ADDRESS, 0, chunk);
            destroyChunk.invokeExact(pc);
        }
        String e = str((MemorySegment) resultError.invokeExact(res));
        int et = (int) resultErrorType.invokeExact(res);
        System.out.printf("  %s: rows=%d chunks=%d error_type=%d error=%s%n", label, rows, chunks, et, e);
        return new long[] {rows, chunks, touch};
    }

    static boolean EVERY_CELL;

    /** Decodes every cell of the timing query's four columns into Java values, as a writer of text would need. */
    static long everyCell(MemorySegment ch, long size) {
        long touch = 0;
        MemorySegment[] data = new MemorySegment[4];
        MemorySegment offs = null, bytes = null;
        for (int c = 0; c < 4; c++) {
            MemorySegment ac = ch.getAtIndex(ADDRESS, c).reinterpret(80);
            MemorySegment bufs = ac.get(ADDRESS, 40).reinterpret(8 * ac.get(JAVA_LONG, 24));
            if (c == 2) {
                offs = bufs.getAtIndex(ADDRESS, 1).reinterpret(4 * (size + 1));
                int end = offs.getAtIndex(JAVA_INT, size);
                bytes = bufs.getAtIndex(ADDRESS, 2).reinterpret(end);
            } else {
                data[c] = bufs.getAtIndex(ADDRESS, 1).reinterpret(8 * size);
            }
        }
        byte[] scratch = new byte[256];
        for (long r = 0; r < size; r++) {
            touch += data[0].getAtIndex(JAVA_LONG, r);
            touch += (long) data[1].getAtIndex(JAVA_DOUBLE, r);
            int from = offs.getAtIndex(JAVA_INT, r), to = offs.getAtIndex(JAVA_INT, r + 1);
            MemorySegment.copy(bytes, JAVA_BYTE, from, scratch, 0, to - from);
            touch += new String(scratch, 0, to - from, java.nio.charset.StandardCharsets.UTF_8).length();
            long micros = data[3].getAtIndex(JAVA_LONG, r);
            touch += java.time.LocalDateTime.ofEpochSecond(Math.floorDiv(micros, 1_000_000L),
                    (int) Math.floorMod(micros, 1_000_000L) * 1000, java.time.ZoneOffset.UTC).getNano();
        }
        return touch;
    }

    static void lateFailure() throws Throwable {
        System.out.println("== 2. a streamed read whose query fails late ==");
        String sql = "SELECT i, CASE WHEN i < 1500000 THEN i ELSE error('failed late at ' || i) END AS v FROM range(3000000) t(i)";
        try (Arena a = Arena.ofConfined()) {
            MemorySegment res = run(a, sql, true);
            System.out.println("  is_streaming=" + (boolean) isStreaming.invokeExact(res));
            drain(a, res, true, "streamed");
            destroyResult.invokeExact(res);
        }
        try (Arena a = Arena.ofConfined()) {
            MemorySegment res = run(a, sql, false);
            System.out.println("  materialized: execute succeeded (unexpected)");
            destroyResult.invokeExact(res);
        } catch (IllegalStateException e) {
            System.out.println("  materialized: " + e.getMessage());
        }
    }

    static void interruptMidStream() throws Throwable {
        System.out.println("== 3. duckdb_interrupt from another thread during a streamed read ==");
        String sql = "SELECT a.i, b.i AS j FROM range(100000) a(i), range(100000) b(i)";
        try (Arena a = Arena.ofConfined()) {
            MemorySegment res = run(a, sql, true);
            Thread t = Thread.ofPlatform().start(() -> {
                try {
                    Thread.sleep(300);
                    interrupt.invokeExact(con);
                } catch (Throwable x) {
                    throw new RuntimeException(x);
                }
            });
            long t0 = System.nanoTime();
            drain(a, res, false, "interrupted");
            System.out.printf("  stopped after %d ms%n", (System.nanoTime() - t0) / 1_000_000);
            t.join();
            destroyResult.invokeExact(res);
        }
        exec("SELECT 1"); // the connection is usable after an interrupt
        System.out.println("  the connection answers again after the interrupt");
    }

    static void timing(long n) throws Throwable {
        System.out.println("== 4. a streamed read of " + n + " rows, four columns, through the Arrow export ==");
        String sql = "SELECT i, i * 1.5 AS d, 'row ' || i AS s, TIMESTAMP '2024-01-01' + to_microseconds(i) AS ts FROM range("
                + n + ") t(i)";
        for (int round = 0; round < 4; round++) {
            try (Arena a = Arena.ofConfined()) {
                long t0 = System.nanoTime();
                MemorySegment res = run(a, sql, true);
                long[] r = drain(a, res, true, "round " + round);
                destroyResult.invokeExact(res);
                System.out.printf("  round %d: %d ms (%d rows)%n", round, (System.nanoTime() - t0) / 1_000_000, r[0]);
            }
        }
    }

    public static void main(String[] args) throws Throwable {
        lib = SymbolLookup.libraryLookup(Path.of(args[0]), Arena.global());
        bind();
        open();
        exec("CREATE TYPE ENUM_T AS ENUM ('x', 'y')");
        timestamps();
        lateFailure();
        interruptMidStream();
        timing(Long.parseLong(args.length > 1 ? args[1] : "10000000"));
        EVERY_CELL = true;
        System.out.println("== 4b. the same, every cell decoded into a Java value (a long, a double, a String, a LocalDateTime) ==");
        timing(Long.parseLong(args.length > 1 ? args[1] : "10000000"));
    }
}
