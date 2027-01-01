package com.legend.duckdb;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import com.legend.base.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A prepared statement ({@code duckdb_prepared_statement}): its parameters bound, by index from 1, each as the value it
 * is (a whole number as {@code BIGINT}, a decimal as the {@code DECIMAL} of its own precision and scale, a day as a
 * {@code DATE}, a microsecond count as a {@code TIMESTAMP}, a list as a list of its element type); then run, its
 * answer whole ({@link #execute}) or streamed a chunk at a time ({@link #stream}); or described, run never
 * ({@link #columns}). Closing it destroys it.
 */
public final class DuckStatement implements AutoCloseable {

    private final DuckConnection connection;
    private final MemorySegment handle;
    /** The text its connection's statement log is told as it runs ({@link DuckConnection#whenSent}): the whole text it
     *  was prepared from; null for a script's statement before its last, which runs under it. */
    private final @Nullable String text;
    private boolean closed;

    DuckStatement(DuckConnection connection, MemorySegment handle, @Nullable String text) {
        this.connection = connection;
        this.handle = handle;
        this.text = text;
    }

    /** How many parameters it binds. */
    public int parameterCount() {
        try {
            return (int) (long) Duck.api().nparams.invokeExact(handle);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** DuckDB's kind of statement ({@code duckdb_statement_type}: 1 a SELECT). */
    public int statementType() {
        try {
            return (int) Duck.api().preparedType.invokeExact(handle);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** The columns it answers, as DuckDB describes them before it runs: each name and type. */
    public List<DuckResult.Column> columns() {
        Duck d = Duck.api();
        try {
            long n = (long) d.psColumnCount.invokeExact(handle);
            List<DuckResult.Column> out = new ArrayList<>((int) n);
            for (long i = 0; i < n; i++) {
                String name = Duck.text((MemorySegment) d.psColumnName.invokeExact(handle, i));
                MemorySegment type = (MemorySegment) d.psColumnLogicalType.invokeExact(handle, i);
                try {
                    out.add(new DuckResult.Column(name == null ? "" : name, DuckType.read(type)));
                } finally {
                    DuckType.destroy(type);
                }
            }
            return out;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    public void bindNull(int index) throws DuckException {
        try {
            check(index, (int) Duck.api().bindNull.invokeExact(handle, (long) index));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    public void bindBoolean(int index, boolean value) throws DuckException {
        try {
            check(index, (int) Duck.api().bindBoolean.invokeExact(handle, (long) index, value));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    public void bindLong(int index, long value) throws DuckException {
        try {
            check(index, (int) Duck.api().bindInt64.invokeExact(handle, (long) index, value));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    public void bindDouble(int index, double value) throws DuckException {
        try {
            check(index, (int) Duck.api().bindDouble.invokeExact(handle, (long) index, value));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    public void bindFloat(int index, float value) throws DuckException {
        try {
            check(index, (int) Duck.api().bindFloat.invokeExact(handle, (long) index, value));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /**
     * Binds a text by its length in bytes, so a text holding U+0000 arrives whole: the binding by a C string
     * ({@code duckdb_bind_varchar}) would end it at that character and say nothing.
     */
    public void bindText(int index, String value) throws DuckException {
        try (Arena a = Arena.ofConfined()) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            MemorySegment text = a.allocate(Math.max(1, bytes.length));
            MemorySegment.copy(bytes, 0, text, JAVA_BYTE, 0, bytes.length);
            check(index, (int) Duck.api().bindVarcharLength.invokeExact(handle, (long) index, text,
                    (long) bytes.length));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    public void bindBlob(int index, byte[] value) throws DuckException {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment bytes = a.allocate(Math.max(1, value.length));
            MemorySegment.copy(value, 0, bytes, JAVA_BYTE, 0, value.length);
            check(index, (int) Duck.api().bindBlob.invokeExact(handle, (long) index, bytes, (long) value.length));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** {@code value} as the {@code DECIMAL} of its own digits, at most 38; a negative scale is the whole number it is. The type
     *  has a digit before the point, where there is room for one: DuckDB writes 0.10 of a type that has none as .10. */
    public void bindDecimal(int index, BigDecimal value) throws DuckException {
        BigDecimal v = value.scale() < 0 ? value.setScale(0) : value;
        int digits = Math.max(v.precision(), v.scale());
        if (digits > 38) {
            throw new DuckException(0, "the decimal " + value + " has " + digits + " digits; DuckDB's DECIMAL holds 38");
        }
        int width = Math.min(Math.max(digits, v.scale() + 1), 38);
        try (Arena a = Arena.ofConfined()) {
            MemorySegment decimal = a.allocate(Duck.DECIMAL);
            decimal.set(JAVA_BYTE, 0, (byte) width);
            decimal.set(JAVA_BYTE, 1, (byte) v.scale());
            BigInteger unscaled = v.unscaledValue();
            decimal.set(JAVA_LONG, 8, unscaled.longValue());
            decimal.set(JAVA_LONG, 16, unscaled.shiftRight(64).longValue());
            check(index, (int) Duck.api().bindDecimal.invokeExact(handle, (long) index, decimal));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A {@code DATE}: {@code days} since 1970-01-01. */
    public void bindDate(int index, int days) throws DuckException {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment date = a.allocate(Duck.INT32);
            date.set(JAVA_INT, 0, days);
            check(index, (int) Duck.api().bindDate.invokeExact(handle, (long) index, date));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A {@code TIMESTAMP}: {@code micros} since 1970-01-01 00:00. */
    public void bindTimestamp(int index, long micros) throws DuckException {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment timestamp = a.allocate(Duck.INT64);
            timestamp.set(JAVA_LONG, 0, micros);
            check(index, (int) Duck.api().bindTimestamp.invokeExact(handle, (long) index, timestamp));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A {@code TIME}: {@code micros} since midnight. */
    public void bindTime(int index, long micros) throws DuckException {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment time = a.allocate(Duck.INT64);
            time.set(JAVA_LONG, 0, micros);
            check(index, (int) Duck.api().bindTime.invokeExact(handle, (long) index, time));
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A list of {@code element}'s type ({@link Duck}'s type id: BIGINT, VARCHAR, BOOLEAN, DOUBLE, DATE, TIMESTAMP),
     *  its items each a {@link Long}, {@link String}, {@link Boolean}, {@link Double}, a day count ({@link Integer})
     *  or a microsecond count ({@link Long}), as {@code element} says. */
    public void bindList(int index, int element, List<?> items) throws DuckException {
        Duck d = Duck.api();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment type = (MemorySegment) d.createLogicalType.invokeExact(element);
            MemorySegment values = a.allocate(ADDRESS, Math.max(1, items.size()));
            int made = 0;
            try {
                for (Object item : items) {
                    values.setAtIndex(ADDRESS, made, value(d, a, element, item));
                    made++;
                }
                MemorySegment list = (MemorySegment) d.createList.invokeExact(type, values, (long) items.size());
                try {
                    check(index, (int) d.bindValue.invokeExact(handle, (long) index, list));
                } finally {
                    destroyValue(d, a, list);
                }
            } finally {
                for (int i = 0; i < made; i++) {
                    destroyValue(d, a, values.getAtIndex(ADDRESS, i));
                }
                DuckType.destroy(type);
            }
        } catch (DuckException e) {
            throw e;
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    private static MemorySegment value(Duck d, Arena a, int element, Object item) throws Throwable {
        if (item == null) {
            return (MemorySegment) d.createNull.invokeExact();
        }
        return switch (element) {
            case Duck.BIGINT -> (MemorySegment) d.createInt64.invokeExact((long) (Long) item);
            case Duck.DOUBLE -> (MemorySegment) d.createDouble.invokeExact((double) (Double) item);
            case Duck.BOOLEAN -> (MemorySegment) d.createBool.invokeExact((boolean) (Boolean) item);
            case Duck.VARCHAR -> {
                byte[] bytes = ((String) item).getBytes(StandardCharsets.UTF_8);
                MemorySegment text = a.allocate(Math.max(1, bytes.length));
                MemorySegment.copy(bytes, 0, text, JAVA_BYTE, 0, bytes.length);
                yield (MemorySegment) d.createVarchar.invokeExact(text, (long) bytes.length);
            }
            case Duck.DATE -> {
                MemorySegment date = a.allocate(Duck.INT32);
                date.set(JAVA_INT, 0, (int) (Integer) item);
                yield (MemorySegment) d.createDate.invokeExact(date);
            }
            case Duck.TIMESTAMP -> {
                MemorySegment timestamp = a.allocate(Duck.INT64);
                timestamp.set(JAVA_LONG, 0, (long) (Long) item);
                yield (MemorySegment) d.createTimestamp.invokeExact(timestamp);
            }
            default -> throw new IllegalArgumentException("no list element of DuckDB type " + element + " is bound");
        };
    }

    private static void destroyValue(Duck d, Arena a, MemorySegment value) throws Throwable {
        MemorySegment p = a.allocate(ADDRESS);
        p.set(ADDRESS, 0, value);
        d.destroyValue.invokeExact(p);
    }

    /** Runs it, its answer whole: the caller's to close. */
    public DuckResult execute() throws DuckException {
        return run(false);
    }

    /** Runs it, its answer streamed a chunk at a time as it is read: the caller's to close, and the connection's one
     *  open result until it is. A failure DuckDB meets after the first chunk ends the read with it. */
    public DuckResult stream() throws DuckException {
        return run(true);
    }

    /**
     * The failure of a streamed run of it that DuckDB ended as interrupted though no caller asked it to. A part of
     * the statement failed on another thread, and DuckDB's streamed answer hands on the interrupt that failure
     * raised for the statement's other parts in place of the failure (DuckDB 1.5.5: the interrupt check of
     * {@code SimpleBufferedData::ExecuteTaskInternal} reads the flag {@code Executor::PushError} sets for a worker's
     * failure, and throws before the failure is asked for; measured 2026-12-15 under load: 68 of 1,500 streamed
     * runs, none of 1,500 run whole, none of 1,500 streamed on one thread). The streamed answer holds no other
     * message. A SELECT outside a transaction of the caller's is run again, whole, where DuckDB answers the failure
     * itself, and that failure is the statement's. Any other statement fails by name without DuckDB's message: one
     * that writes is never sent twice, and a transaction DuckDB ended for the failure answers nothing more.
     */
    DuckException failureOfStreamedRun(DuckResult streamed, DuckException interrupt) {
        if (statementType() == Duck.STATEMENT_SELECT && !connection.inCallersTransaction()) {
            streamed.close();
            try (DuckResult whole = execute()) {
                // it answers this time: what failed the first run is not known
            } catch (DuckException e) {
                // (a transaction begun by a statement's own text, which DuckDB ended for the failure, answers only
                // that it has ended)
                if (e.kind() != Duck.ERROR_TRANSACTION) {
                    return e;
                }
            }
        }
        return new DuckException(0, "DuckDB ended the statement because a part of it failed on another thread, and"
                + " its streamed answer holds no message for that failure, only: " + interrupt.getMessage());
    }

    private DuckResult run(boolean streamed) throws DuckException {
        connection.open();
        connection.starting();
        connection.beginIfAsked();
        if (text != null) {
            connection.sent(text);
        }
        Duck d = Duck.api();
        Arena arena = Arena.ofShared();
        MemorySegment result = arena.allocate(Duck.RESULT);
        int state;
        try {
            state = streamed ? (int) d.executeStreaming.invokeExact(handle, result)
                    : (int) d.executePrepared.invokeExact(handle, result);
        } catch (Throwable t) {
            arena.close();
            throw Duck.fail(t);
        }
        DuckResult answer = new DuckResult(connection, arena, result, streamed ? this : null);
        if (state != 0) {
            DuckException failure = answer.failure("DuckDB could not run the statement");
            answer.close();
            try {
                connection.statementEnded(true);
            } catch (DuckException e) {
                failure.addSuppressed(e);
            }
            throw failure;
        }
        if (streamed) {
            connection.streamOpened(answer);
            return answer;
        }
        try {
            connection.statementEnded(false);
        } catch (DuckException e) {
            answer.close();
            throw e;
        }
        return answer;
    }

    private void check(int index, int state) throws DuckException {
        if (state != 0) {
            throw new DuckException(0, "DuckDB refused parameter " + index + " of the statement");
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            destroy(handle);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    static void destroy(MemorySegment prepared) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(ADDRESS);
            p.set(ADDRESS, 0, prepared);
            Duck.api().destroyPrepare.invokeExact(p);
        }
    }
}
