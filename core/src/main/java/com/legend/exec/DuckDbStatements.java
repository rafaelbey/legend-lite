// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.duckdb.Duck;
import com.legend.duckdb.DuckChunk;
import com.legend.duckdb.DuckConnection;
import com.legend.duckdb.DuckException;
import com.legend.duckdb.DuckResult;
import com.legend.duckdb.DuckStatement;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlannedSql;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * A DuckDB session's {@link Statements}, read through DuckDB's C library ({@code //duckdb}; the serving path's phase
 * 6, ruling D16: docs/records/serving-path-2026-12-14/PLAN.md 6.2): {@link JdbcStatements}' acts, rule for rule, over
 * the binding's connection -- the statement prepared, each slot bound as the slot says, and its rows read into the
 * batch by the plan's columns ({@link DuckDbDecode}) -- with two differences the binding makes: a query's rows are
 * STREAMED, a chunk at a time as DuckDB produces them, so an answer is never held whole (DuckDB's JDBC driver built it
 * whole in native memory), and a failure DuckDB meets after the first chunk ends the read with it; and a stop
 * interrupts the connection ({@code duckdb_interrupt}), DuckDB's cancel.
 */
final class DuckDbStatements implements Statements {

    private final DuckConnection c;
    /** The session's state (its memo of the session statements run, cleared by a rollback: D66), the owning
     *  session's. */
    private final SessionState state;
    /** The driver's facts the typed rows are read by, known once {@link #check} has checked the target; null before. */
    private DatabaseConnector.@com.legend.base.Nullable Decoding driver;
    /** The connector of the target's database, known once {@link #check} has checked it; null before. */
    private @com.legend.base.Nullable DatabaseConnector declared;

    DuckDbStatements(DuckConnection c, SessionState state) {
        this.c = c;
        this.state = state;
    }

    /** One act of this session's: a run's (THE WALL's rule 3), on a session that holds no raise its reset failed to
     *  clear ({@link SessionState#refuseIfRaiseHeld}). */
    private void act() {
        com.legend.base.RunScope.statement("a statement");
        state.refuseIfRaiseHeld();
    }

    /** A failed statement's error, a token it raised read through {@code sites} (DuckDB holds no raise in its session:
     *  its errors carry their text), the turn rolled back first where one is open. */
    private com.legend.error.DataError failed(DuckException e, List<ExecutionPlan.Site> sites) {
        return turned(RaisedErrors.dataError(String.valueOf(e.getMessage()), e, sites));
    }

    private com.legend.error.DataError failed(DuckException e) {
        return failed(e, List.of());
    }

    /** {@code failure}, the turn rolled back first: DuckDB aborts a transaction on a failed statement and refuses
     *  every statement after it until a rollback ({@code JdbcStatements.turned}'s rule). */
    private com.legend.error.DataError turned(com.legend.error.DataError failure) {
        if (state.inTurn()) {
            if (declared == null) {
                throw new IllegalStateException("a statement failed inside a run's turn on a session no plan target"
                        + " checked: which database aborts its transaction is the target's to say");
            }
            if (declared.abortsTransactionOnError()) {
                state.rolledBack();
                try {
                    c.rollback();
                } catch (DuckException rollback) {
                    failure.addSuppressed(rollback);
                }
            }
        }
        return failure;
    }

    /** {@code failure}, a statement binding a {@code data:} payload, told under the payload's label
     *  ({@code JdbcStatements.naming}'s rule). */
    private static com.legend.error.DataError naming(DuckException e, com.legend.error.DataError failure,
            List<ExecutionPlan.Slot> slots) {
        if (failure.getCause() instanceof RaisedErrors.Raised) {
            return failure;
        }
        for (ExecutionPlan.Slot slot : slots) {
            if (slot.binding() instanceof ExecutionPlan.Binding.Payload payload) {
                Throwable cause = failure.getCause() != null ? failure.getCause() : e;
                String message = com.legend.error.ErrorKind.PAYLOAD_REFUSED.sentence(List.of(
                        payload.digest().substring(0, 16), Integer.toString(payload.characters()),
                        String.valueOf(failure.getMessage())));
                com.legend.error.DataError named = failure.kind() != null && failure.kind().isDatabases()
                        ? com.legend.error.DataError.database(failure.kind(), failure.sqlState(),
                                java.util.Objects.requireNonNull(failure.databaseMessage()), message, cause)
                        : new com.legend.error.DataError(message, cause);
                for (Throwable suppressed : failure.getSuppressed()) {
                    named.addSuppressed(suppressed);
                }
                return named;
            }
        }
        return failure;
    }

    @Override
    public void check(ExecutionPlan.Target target) {
        act();   // THE WALL's rule 3, per act
        Sessions.checkProduct(DuckDbConnector.INSTANCE.jdbcProduct(), target.database().type());
        declared = Connectors.of(target.database().type());
        driver = declared.decoding();
        // DuckDB's errors carry their raise's text: a target that declares a read-back of one is a planner defect
        if (target.raiseReadBack() != null) {
            throw new IllegalStateException("a DuckDB target declares an error read-back: its errors carry their"
                    + " text, and none is read back");
        }
        ExecutionPlan.DatabaseSettings settings = target.settings();
        if (declared.takesSettings() != (settings != null)) {
            throw new com.legend.error.NotImplementedException("a plan's target on " + target.database().type()
                    + (settings == null ? " declares the settings its database must have, and this one declares none"
                            : " declares no settings, and this one declares " + settings.required())
                    + ": never run on other semantics");
        }
        if (settings != null && !settings.theDatabasesOwn() && !state.holdsSettings(settings)) {
            throw new IllegalStateException("a DuckDB target declares settings to read back: DuckDB takes none");
        }
    }

    @Override
    public boolean execute(PlannedSql statement) {
        act();
        try {
            return send(statement, Bind.NOTHING, Send.EXECUTE, r -> r.answersRows());
        } catch (DuckException e) {
            throw failed(e, statement.sites());
        }
    }

    /** Signs the session in to {@code catalog} by the plan's statements, its values bound: in the run that opens it, or in one
     *  of their own where none runs ({@link JdbcStatements#setUp}'s rule). */
    void signsIn(DatabaseConnector.Catalog catalog) throws DuckException {
        if (com.legend.base.RunScope.running()) {
            signsInNow(catalog);
        } else {
            try (var run = com.legend.base.RunScope.enter()) {
                signsInNow(catalog);
            }
        }
    }

    private void signsInNow(DatabaseConnector.Catalog catalog) throws DuckException {
        act();
        send(catalog.way().planned(), st -> {
            for (int i = 0; i < catalog.values().size(); i++) {
                st.bindText(i + 1, catalog.values().get(i));
            }
        }, Send.EXECUTE, DuckResult::answersRows);
        send(catalog.at().attached(), Bind.NOTHING, Send.EXECUTE, DuckResult::answersRows);
    }

    @Override
    public long update(PlannedSql statement, List<ExecutionPlan.Slot> slots, List<PlanParameters.Checked> values)
            throws IOException {
        act();
        try {
            return send(statement, st -> bindAll(st, slots, values), Send.EXECUTE, DuckResult::rowsChanged);
        } catch (DuckException e) {
            throw naming(e, failed(e, statement.sites()), slots);
        }
    }

    @Override
    public List<Reported> columns(PlannedSql statement) {
        act();
        try {
            return send(statement, Bind.NOTHING, Send.EXECUTE, r -> {
                List<Reported> out = new ArrayList<>();
                for (DuckResult.Column column : rowsOf(r).columns()) {
                    out.add(DuckDbDecode.reported(column));
                }
                return out;
            });
        } catch (DuckException e) {
            throw failed(e, statement.sites());
        }
    }

    @Override
    public List<Reported> describe(PlannedSql statement) {
        act();
        try {
            return this.<List<Reported>, RuntimeException>send(statement, Bind.NOTHING, Send.DESCRIBE, null);
        } catch (DuckException e) {
            throw failed(e, statement.sites());
        }
    }

    @Override
    public void readsFile(PlannedSql statement, String path) {
        act();
        try {
            com.legend.diagnostics.Census.inc(com.legend.diagnostics.Census.Key.SQL_ROUND_TRIPS);
            send(statement, st -> {
                if (st.parameterCount() == 1) {
                    st.bindText(1, path);
                }
            }, Send.EXECUTE, DuckResult::answersRows);
        } catch (DuckException e) {
            throw failed(e, statement.sites());
        }
    }

    @Override
    public <T> T inTransaction(java.util.function.Supplier<T> work) {
        com.legend.base.RunScope.opening("a transaction bracket");   // the owner's act: refused while planning
        return inTransaction(c, state, work);
    }

    /** {@code work} in one transaction of {@code c} ({@code Sessions.inTransaction}'s rule): auto-commit off, the
     *  work's statements committed together, rolled back on any failure, auto-commit restored either way; a
     *  transaction the caller holds (auto-commit off) joined, neither committed nor rolled back here. */
    static <T> T inTransaction(DuckConnection c, SessionState state, java.util.function.Supplier<T> work) {
        if (!c.autoCommit()) {
            return work.get();
        }
        try {
            c.setAutoCommit(false);
        } catch (DuckException e) {
            throw RaisedErrors.dataError(String.valueOf(e.getMessage()), e, List.of());
        }
        T out;
        state.ownTransactionBegan();
        try {
            out = work.get();
            c.commit();
        } catch (RuntimeException | Error failure) {
            unwind(c, state, failure);
            throw failure;
        } catch (DuckException e) {
            com.legend.error.DataError failure = RaisedErrors.dataError(String.valueOf(e.getMessage()), e, List.of());
            unwind(c, state, failure);
            throw failure;
        } finally {
            state.ownTransactionEnded();
        }
        try {
            c.setAutoCommit(true);
        } catch (DuckException e) {
            throw RaisedErrors.dataError(String.valueOf(e.getMessage()), e, List.of());
        }
        return out;
    }

    /** The transaction rolled back and auto-commit restored after {@code failure}, a failure of either suppressed
     *  into it. */
    private static void unwind(DuckConnection c, SessionState state, Throwable failure) {
        state.rolledBack();
        try {
            c.rollback();
        } catch (DuckException e) {
            failure.addSuppressed(e);
        }
        try {
            c.setAutoCommit(true);
        } catch (DuckException e) {
            failure.addSuppressed(e);
        }
    }

    /** {@inheritDoc} DuckDB has no write wait for another: the later of two on one row fails, as it runs or as it
     *  commits ({@link DuckException#clash}). */
    @Override
    public boolean clashed(com.legend.error.DataError failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof DuckException e) {
                return e.clash();
            }
        }
        return false;
    }

    @Override
    public boolean ownsTransaction() {
        com.legend.base.RunScope.opening("a transaction bracket");   // the owner's act: refused while planning
        return c.autoCommit();
    }

    @Override
    public void query(PlannedSql statement, List<ExecutionPlan.Slot> slots, List<PlanParameters.Checked> values,
            Rows rows) throws IOException {
        act();
        try {
            send(statement, st -> bindAll(st, slots, values), Send.STREAM, r -> {
                DuckResult answer = rowsOf(r);
                com.legend.base.RunControl control = com.legend.base.RunScope.control();
                for (DuckChunk next; (next = answer.next()) != null; ) {
                    try (DuckChunk chunk = next) {
                        DuckDbDecode.Node first = new DuckDbDecode.Node(chunk.vector(0), answer.columns().get(0).type());
                        for (int row = 0; row < chunk.size(); row++) {
                            control.check();   // a stopped run reads no further row (the serving path's step 3)
                            rows.row(DuckDbDecode.text(first, row));
                        }
                    }
                }
                return Boolean.TRUE;
            });
        } catch (DuckException e) {
            throw naming(e, failed(e, statement.sites()), slots);
        }
    }

    /** {@inheritDoc} Each chunk's rows read into a batch by the plan's columns ({@link DuckDbDecode.Reader}: a
     *  column's vector copied whole into its buffer), the i-th column from the i-th result column; a statement
     *  answering another number of columns than the plan declares is refused by name before a row is read. */
    @Override
    public void batches(PlannedSql statement, List<ExecutionPlan.Slot> slots, List<PlanParameters.Checked> values,
            List<ExecutionPlan.Column> columns, int capacity, Batches batches) throws IOException {
        typed(statement, slots, values, capacity, batches, answered -> {
            int declaredColumns = com.legend.result.RowDecode.physicalColumns(columns);
            if (answered.size() != declaredColumns) {
                throw new IllegalStateException("the statement answers " + answered.size() + " columns, and the"
                        + " plan declares " + declaredColumns + " " + columns.stream()
                                .map(ExecutionPlan.Column::name).toList()
                        + ": a typed-rows statement answers the plan's columns in their order"
                        + (declaredColumns == columns.size() ? "" : " (a tagged column's slots beside it)"));
            }
            // a column whose kind is the wire's (a raw grid's, read by name) is read as its result reports it
            List<ExecutionPlan.Column> read = columns;
            if (columns.stream().anyMatch(col -> col.slot() == null
                    && com.legend.result.RowDecode.ANY.equals(col.type()))) {
                read = new ArrayList<>(columns.size());
                int at = 0;   // the physical column (a tagged column answers its slots beside it)
                for (ExecutionPlan.Column col : columns) {
                    read.add(WireTypes.decodedAs(col, DuckDbDecode.reported(answered.get(at))));
                    at += com.legend.result.RowDecode.physicalColumns(List.of(col));
                }
            }
            return new Read(columns, read);
        });
    }

    /** {@inheritDoc} Each reported column named by the wire table ({@link WireTypes#column}). */
    @Override
    public void reportedBatches(PlannedSql statement, List<ExecutionPlan.Slot> slots,
            List<PlanParameters.Checked> values, ReportedColumns columns, int capacity, Batches batches)
            throws IOException {
        typed(statement, slots, values, capacity, batches, answered -> {
            List<ExecutionPlan.Column> reported = new ArrayList<>();
            for (DuckResult.Column column : answered) {
                reported.add(WireTypes.column(DuckDbDecode.reported(column)));
            }
            columns.columns(reported);
            return new Read(reported, reported);
        });
    }

    /** The columns a typed read's batches hold, and the columns each cell is decoded by. */
    private record Read(List<ExecutionPlan.Column> held, List<ExecutionPlan.Column> decodedBy) { }

    /** A typed read's columns, decided from the columns the statement answers, once it has. */
    @FunctionalInterface
    private interface Columns {
        Read of(List<DuckResult.Column> answered) throws IOException;
    }

    /** The one typed read ({@code JdbcStatements.typed}'s rule): the statement sent, its columns decided by
     *  {@code columns}, then every chunk DuckDB hands read into batches of up to {@code capacity} rows, each handed
     *  on before the next chunk is asked for; an answer of no rows is one batch of none, which says how its columns
     *  are held (a timestamp column's unit: ruling D20). */
    private void typed(PlannedSql statement, List<ExecutionPlan.Slot> slots, List<PlanParameters.Checked> values,
            int capacity, Batches batches, Columns columns) throws IOException {
        act();
        DatabaseConnector.Decoding driver = checked();
        if (capacity < 1) {
            throw new IllegalArgumentException("a batch holds at least one row: capacity " + capacity);
        }
        try {
            send(statement, st -> bindAll(st, slots, values), Send.STREAM, r -> {
                DuckResult answer = rowsOf(r);
                List<DuckResult.Column> answered = answer.columns();
                Read read = columns.of(answered);
                DuckDbDecode.Reader reader = new DuckDbDecode.Reader(read.held(), read.decodedBy(), answered, driver);
                com.legend.base.RunControl control = com.legend.base.RunScope.control();
                long handed = 0;
                for (DuckChunk next; (next = answer.next()) != null; ) {
                    try (DuckChunk chunk = next) {
                        handed += reader.batches(chunk, capacity, batches, control);
                    }
                }
                if (handed == 0) {
                    batches.batch(reader.empty());
                }
                return Boolean.TRUE;
            });
        } catch (DuckException e) {
            throw naming(e, failed(e, statement.sites()), slots);
        }
    }

    /** The decode facts of the target {@link #check} checked; refused by name before one is. */
    private DatabaseConnector.Decoding checked() {
        DatabaseConnector.Decoding d = driver;
        if (d == null || declared == null) {
            throw new IllegalStateException("typed rows read on a session no plan target was checked against:"
                    + " how its driver answers is its database's fact");
        }
        return d;
    }

    /** {@inheritDoc} DuckDB's own transaction (DuckDB keeps no other isolation: a snapshot is its transaction's):
     *  auto-commit off for the work, committed after it, rolled back if it fails, auto-commit set back. A
     *  transaction a caller holds is joined as it is, and is the snapshot then. */
    @Override
    public void inSnapshot(ExecutionPlan.Keyed.Snapshot snapshot, Work work) throws IOException {
        act();
        if (snapshot == ExecutionPlan.Keyed.Snapshot.NONE || !ownsTransaction()) {
            work.run();
            return;
        }
        if (snapshot != ExecutionPlan.Keyed.Snapshot.TRANSACTION) {
            throw new IllegalStateException("a DuckDB snapshot at " + snapshot + ": DuckDB's snapshot is its"
                    + " transaction's (TRANSACTION), and a plan for it asks no other");
        }
        try {
            c.setAutoCommit(false);
        } catch (DuckException e) {
            throw failed(e);
        }
        state.ownTransactionBegan();
        try {
            try {
                work.run();
                c.commit();
            } catch (IOException | RuntimeException | Error e) {
                try {
                    restore(true);
                } catch (DuckException restore) {
                    e.addSuppressed(restore);
                }
                throw e;
            } catch (DuckException e) {
                RuntimeException failure = failed(e);
                try {
                    restore(true);
                } catch (DuckException restore) {
                    failure.addSuppressed(restore);
                }
                throw failure;
            }
            try {
                restore(false);
            } catch (DuckException e) {
                throw failed(e);
            }
        } finally {
            state.ownTransactionEnded();
        }
    }

    /** The connection set back after a snapshot: rolled back first when the work failed, auto-commit on again. */
    private void restore(boolean rollback) throws DuckException {
        if (rollback) {
            state.rolledBack();
            c.rollback();
        }
        c.setAutoCommit(true);
    }

    /** How {@link #send} runs a statement: its answer whole (a count, whether it answered rows), streamed a chunk at
     *  a time (a query's rows), or only described (prepared, never run). */
    private enum Send { EXECUTE, STREAM, DESCRIBE }

    /** A prepared statement's slots bound: binds only, nothing sent. */
    @FunctionalInterface
    private interface Bind {
        void bind(DuckStatement st) throws DuckException;

        /** Binds nothing. */
        Bind NOTHING = st -> { };
    }

    /** What an act reads of a statement's answer while it is open. */
    @FunctionalInterface
    private interface Answer<T, X extends Exception> {
        T of(DuckResult answer) throws DuckException, X;
    }

    /**
     * THE ONE PLACE A DUCKDB SESSION IS SENT A STATEMENT ({@code JdbcStatements.send}'s rule): the plan's statement as
     * the plan holds it ({@link PlannedSql}), prepared (a script's statements before its last run as it is prepared,
     * as DuckDB's JDBC driver ran one), bound by {@code bind}, run as {@code how} says and its answer read by
     * {@code answer} while it is open. Watched by the run's control while it is open: a stop interrupts the connection,
     * which only signals DuckDB, and nothing else; a stopped run sends nothing further, and a stop that came while the
     * statement was prepared and bound is read just before it runs. A description ({@link Send#DESCRIBE}) answers the
     * prepared statement's columns, {@code answer} unread.
     */
    @SuppressWarnings("unchecked")
    private <T, X extends Exception> T send(PlannedSql statement, Bind bind, Send how,
            @com.legend.base.Nullable Answer<T, X> answer) throws DuckException, X {
        com.legend.base.RunControl control = com.legend.base.RunScope.control();
        try (var watched = control.watch(c::interrupt); DuckStatement st = c.prepare(statement.text())) {
            if (how == Send.DESCRIBE) {
                List<Reported> out = new ArrayList<>();
                for (DuckResult.Column column : st.columns()) {
                    if (column.type().id() == com.legend.duckdb.Duck.INVALID) {
                        // DuckDB 2 types a PIVOT's columns only when it runs it (2.0.1, measured 2026-12-20: prepared,
                        // a PIVOT answers one column of no type; 1.5 ran its keys while preparing it)
                        throw new com.legend.error.NotImplementedException("DuckDB names this statement's columns"
                                + " only when it runs it (a PIVOT's, since DuckDB 2): read them by running it"
                                + " (Statements.columns), not by describing it");
                    }
                    out.add(DuckDbDecode.reported(column));
                }
                return (T) out;
            }
            bind.bind(st);
            control.check();   // a stop that came while the statement was prepared and bound: it is not run
            try (DuckResult result = how == Send.STREAM ? st.stream() : st.execute()) {
                return java.util.Objects.requireNonNull(answer).of(result);
            }
        }
    }

    /** A query's answer; a statement that answered no rows is refused by name, as JDBC's {@code executeQuery}
     *  refuses it. */
    private static DuckResult rowsOf(DuckResult r) throws DuckException {
        if (!r.answersRows()) {
            throw new DuckException(0, "the statement answered no rows, and a query's rows were asked for");
        }
        return r;
    }

    /** Every slot bound to its value, in order. */
    private void bindAll(DuckStatement st, List<ExecutionPlan.Slot> slots, List<PlanParameters.Checked> values)
            throws DuckException {
        for (int i = 0; i < slots.size(); i++) {
            bind(st, i + 1, slots.get(i), values.get(i));
        }
    }

    /** Slot {@code index} bound to its parameter's checked value, as the slot says ({@code JdbcStatements.bind}'s
     *  rules, each value bound as DuckDB's JDBC driver's {@code setObject} bound it). */
    private void bind(DuckStatement st, int index, ExecutionPlan.Slot slot, PlanParameters.Checked value)
            throws DuckException {
        switch (slot.binding()) {
            case ExecutionPlan.Binding.Array array -> {
                List<Object> items = switch (value) {
                    case PlanParameters.Many many -> many.values();
                    case PlanParameters.None none -> List.of();
                    case PlanParameters.One one -> List.of(one.value());
                };
                Integer kept = array.fraction();
                if (kept != null) {
                    // an element finer than its database keeps is refused, never cut (S181)
                    for (Object item : items) {
                        if (item instanceof LocalDateTime t && t.getNano() % divisor(9 - kept) != 0) {
                            throw new com.legend.error.DataError("the list parameter '" + slot.parameter() + "' holds "
                                    + t + ", which has more fraction digits than its database keeps (" + kept
                                    + "): refused, never cut (S181)");
                        }
                    }
                }
                bindList(st, index, slot, array.elementSqlType(), items);
            }
            case ExecutionPlan.Binding.One one -> {
                switch (value) {
                    case PlanParameters.One v -> {
                        ExecutionPlan.AsText asText = one.asText();
                        if (asText != null && v.value() instanceof LocalDateTime t) {
                            st.bindText(index, PlanRunner.dateTimeText(t));
                        } else if (asText != null && v.value() instanceof LocalDate d) {
                            st.bindText(index, d.toString());
                        } else if (asText != null) {
                            throw new IllegalStateException("slot " + index + " of '" + slot.parameter() + "' binds a"
                                    + " date or a date-time as its text, given a " + v.value().getClass().getSimpleName());
                        } else {
                            bindOne(st, index, slot, v.value());
                        }
                    }
                    case PlanParameters.None none -> {
                        JdbcStatements.nullType(one, slot);   // the plan's null type checked, as every session does
                        st.bindNull(index);
                    }
                    case PlanParameters.Many many -> throw new IllegalStateException("slot " + index + " binds one"
                            + " value of '" + slot.parameter() + "', given a list");
                }
            }
            case ExecutionPlan.Binding.Key key -> {
                if (!(value instanceof PlanParameters.One one && one.value() instanceof String text)) {
                    throw new IllegalStateException("slot " + index + " binds a key's cell given no key's text");
                }
                st.bindText(index, text);
            }
            case ExecutionPlan.Binding.Payload payload -> {
                if (!(value instanceof PlanParameters.One one && one.value() instanceof String text)) {
                    throw new IllegalStateException("slot " + index + " binds the payload " + payload.digest()
                            + " given no text");
                }
                st.bindText(index, text);
            }
            case ExecutionPlan.Binding.Source src -> {
                if (!(value instanceof PlanParameters.One one && one.value() instanceof String path)) {
                    throw new IllegalStateException("slot " + index + " reads the source '" + src.location()
                            + "' given no admitted path");
                }
                st.bindText(index, path);
            }
        }
    }

    /** One value, of the kinds a plan's parameter carries ({@link PlanParameters}): an Integer a BIGINT, a Float a
     *  DOUBLE, a Decimal the DECIMAL of its own digits, a Boolean, a String a VARCHAR, a date a DATE and a date-time a
     *  TIMESTAMP (to the microsecond, DuckDB's). Anything else is refused by name. */
    private static void bindOne(DuckStatement st, int index, ExecutionPlan.Slot slot, Object v) throws DuckException {
        switch (v) {
            case Long l -> st.bindLong(index, l);
            case Double d -> st.bindDouble(index, d);
            case BigDecimal d -> st.bindDecimal(index, d);
            case Boolean b -> st.bindBoolean(index, b);
            case String s -> st.bindText(index, s);
            case LocalDate d -> st.bindDate(index, Math.toIntExact(d.toEpochDay()));
            case LocalDateTime t -> st.bindTimestamp(index, micros(t));
            default -> throw new IllegalStateException("slot " + index + " of '" + slot.parameter() + "' is given a "
                    + v.getClass().getSimpleName() + ", which no plan's parameter carries");
        }
    }

    /** A list's elements bound as one LIST of the element type the plan names ({@code elementSqlType}, the SQL
     *  vocabulary's scalar), each as its kind is held: an integer's a BIGINT, a text's a VARCHAR, a date's a DATE, a
     *  date-time's a TIMESTAMP. An element type no plan binds a list of on DuckDB is refused by name. */
    private static void bindList(DuckStatement st, int index, ExecutionPlan.Slot slot, String elementSqlType,
            List<Object> items) throws DuckException {
        int element = switch (elementSqlType) {
            case "BIGINT", "INTEGER", "HUGEINT" -> Duck.BIGINT;
            case "DOUBLE" -> Duck.DOUBLE;
            case "BOOLEAN" -> Duck.BOOLEAN;
            case "VARCHAR", "JSON" -> Duck.VARCHAR;
            case "DATE" -> Duck.DATE;
            case "TIMESTAMP" -> Duck.TIMESTAMP;
            default -> throw new IllegalStateException("the list parameter '" + slot.parameter() + "' is a list of "
                    + elementSqlType + ", which DuckDB's session binds no list of");
        };
        List<Object> held = new ArrayList<>(items.size());
        for (Object item : items) {
            held.add(switch (item) {
                case Long l when element == Duck.BIGINT -> l;
                case Double d when element == Duck.DOUBLE -> d;
                case Boolean b when element == Duck.BOOLEAN -> b;
                case String s when element == Duck.VARCHAR -> s;
                case LocalDate d when element == Duck.DATE -> Math.toIntExact(d.toEpochDay());
                case LocalDateTime t when element == Duck.TIMESTAMP -> micros(t);
                case LocalDate d when element == Duck.TIMESTAMP -> micros(d.atStartOfDay());
                default -> throw new IllegalStateException("the list parameter '" + slot.parameter() + "' of "
                        + elementSqlType + " holds a " + item.getClass().getSimpleName()
                        + ", which is not bound as one");
            });
        }
        st.bindList(index, element, held);
    }

    /** A date-time's microseconds since 1970-01-01 00:00, a finer digit cut (DuckDB keeps six). */
    private static long micros(LocalDateTime t) {
        long seconds = t.toEpochSecond(ZoneOffset.UTC);
        return Math.addExact(Math.multiplyExact(seconds, 1_000_000L), t.getNano() / 1_000L);
    }

    /** Ten to the power {@code digits}. */
    private static int divisor(int digits) {
        int d = 1;
        for (int i = 0; i < digits; i++) {
            d *= 10;
        }
        return d;
    }
}
