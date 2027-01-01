// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testbackend;

import com.legend.base.RunScope;
import com.legend.exec.Sessions;
import com.legend.exec.Statements;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlannedSql;
import com.legend.model.ConnectionDefinition.DatabaseType;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A TEST'S OWN STATEMENTS ON ITS SESSION (the serving path's tests' contract, T:
 * docs/designs/2026-12-14-serving-path-end-to-end.md, phase 4). A test holds a product session, never a
 * {@code java.sql.Connection}: its tables and rows go in, and its own reads come back, through the session's
 * statements ({@link Sessions.Session#statements}), the seam every plan's statements are sent on. So what a test does
 * to its database is the same whatever sits beneath the session (JDBC today), and the session's own state sees it (a
 * statement sent behind the session's back on its connection was the trap of
 * docs/records/serving-path-2026-12-11/STEP8A_INVENTORY.md).
 *
 * <p>Each call is a run of its one statement (THE WALL's rule 3: a statement is sent only inside a run), so a fixture
 * is used outside a run, between the product's. The text is the test's own, typed by {@link Unplanned#sql}.
 *
 * <p>A fixture holds nothing of the session: closing it does nothing, and a test may hold one in a {@code try} as it
 * held a JDBC statement, or not at all ({@code Fixture.on(session).execute(...)}).
 */
public final class Fixture implements AutoCloseable {

    /** How many rows a read asks its session for at a time (the batcher's own). */
    private static final int CAPACITY = com.legend.result.Batcher.DEFAULT_CAPACITY;

    private final Sessions.Session session;
    private final DatabaseType type;

    private Fixture(Sessions.Session session, DatabaseType type) {
        this.session = session;
        this.type = type;
    }

    /** A test's statements on {@code session}, a session its backend opened ({@link TestBackend#openSession}): the
     *  backend's database type is the session's. A session no backend opened is refused by name. */
    public static Fixture on(Sessions.Session session) {
        return new Fixture(session, TestSessions.typeOf(session));
    }

    /** A test's statements on {@code session}, which is on a database of {@code type}: for a session the test made
     *  itself. */
    public static Fixture on(Sessions.Session session, DatabaseType type) {
        return new Fixture(session, type);
    }

    /** {@code sql} sent for its effect (a table made, rows written, a setting): a run of this one statement. A
     *  statement the database refuses is the product's error for it ({@code com.legend.error.DataError}). */
    public void execute(String sql) {
        try (var run = RunScope.enter()) {
            session.statements().execute(Unplanned.sql(sql));
        }
    }

    /**
     * A TABLE'S ROWS, loaded as the product loads model data ({@code setup.RowLoad}: multi-row inserts whose cells are
     * the dialect's own typed literals, each by the type its column declares), in order: a test's typed fixture, where
     * JDBC bound a prepared statement's values. Each insert is a run of its one statement.
     */
    public void load(com.legend.setup.RowLoad rows) {
        for (String statement : rows.statements(TestBackends.of(type).dialect())) {
            execute(statement);
        }
    }

    /** {@link #load(com.legend.setup.RowLoad)} of a declared table's rows, every column in declared order: each cell
     *  the text its value is written as ({@link #cells}), which the load writes as its column's typed literal. */
    public void load(com.legend.model.DatabaseDefinition.TableDefinition table, List<List<String>> rows) {
        load(com.legend.setup.Ddl.metamodelRows(table, null, rows));
    }

    /** The tables of the databases among {@code elements}, a model's, each made as it is declared and loaded with
     *  {@code rows}'s rows of its name ({@link #cells}). */
    public void seed(List<? extends com.legend.model.PackageableElement> elements,
            Map<String, List<List<String>>> rows) {
        for (com.legend.model.PackageableElement element : elements) {
            if (element instanceof com.legend.model.DatabaseDefinition database) {
                make(database.defaultSchemaTables(), null, rows);
                for (com.legend.model.DatabaseDefinition.SchemaDefinition schema : database.schemas()) {
                    execute(TestBackends.of(type).dialect().render(
                            new com.legend.sql.SqlDdl.CreateSchema(schema.name(), false)));
                    make(schema.tables(), schema.name(), rows);
                }
            }
        }
    }

    private void make(List<com.legend.model.DatabaseDefinition.TableDefinition> tables,
            @com.legend.base.Nullable String schema, Map<String, List<List<String>>> rows) {
        for (com.legend.model.DatabaseDefinition.TableDefinition table : tables) {
            execute(TestBackends.of(type).dialect().render(com.legend.setup.Ddl.createTable(table, schema)));
            load(com.legend.setup.Ddl.metamodelRows(table, schema,
                    Objects.requireNonNull(rows.get(table.name()), table.name())));
        }
    }

    /** A row's cells: each value the text it is written as (a number's digits, {@code true} or {@code false}, a
     *  date's or a date-time's ISO text, a text itself), no value a null. */
    public static List<String> cells(Object... values) {
        List<String> out = new ArrayList<>(values.length);
        for (Object value : values) {
            out.add(value == null ? null : value.toString());
        }
        return out;
    }

    /**
     * {@code sql}, a write, sent with one of {@code values} bound at each of its placeholders, in order, as exec binds
     * a plan's one value ({@link Statements#update}: a date or a date-time as the session's driver takes one): the
     * count of rows the database says it wrote. A typed fixture call, where JDBC prepared a statement and set its
     * values. A value is a whole number, a floating one, a decimal, a truth, a text, a date or a date-time; no value
     * is written NULL in the statement, never bound.
     */
    public long write(String sql, Object... values) {
        try (var run = RunScope.enter()) {
            Statements statements = session.statements();
            statements.check(target());
            return statements.update(Unplanned.sql(sql), slots(values), bound(values));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@link #read(String)} with one of {@code values} bound at each of {@code sql}'s placeholders, in order, as
     *  {@link #write} binds them. */
    public Read readBound(String sql, Object... values) {
        List<String> labels = new ArrayList<>();
        List<List<Object>> rows = new ArrayList<>();
        try (var run = RunScope.enter()) {
            Statements statements = session.statements();
            statements.check(target());
            statements.reportedBatches(Unplanned.sql(sql), slots(values), bound(values), columns -> {
                for (ExecutionPlan.Column column : columns) {
                    labels.add(column.name());
                }
            }, CAPACITY, batch -> rowsOf(batch, rows));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Read(sql, List.copyOf(labels), java.util.Collections.unmodifiableList(rows));
    }

    /** A placeholder for each of {@code values}, in order: one value bound as it is, its null type its kind's (never
     *  used: no value is bound absent). A kind no rule names is refused by name. */
    private static List<ExecutionPlan.Slot> slots(Object[] values) {
        List<ExecutionPlan.Slot> slots = new ArrayList<>(values.length);
        for (int i = 0; i < values.length; i++) {
            Object v = values[i];
            String kind;
            if (v instanceof Integer || v instanceof Long) {
                kind = "BIGINT";
            } else if (v instanceof Double) {
                kind = "DOUBLE";
            } else if (v instanceof java.math.BigDecimal) {
                kind = "DECIMAL";
            } else if (v instanceof Boolean) {
                kind = "BOOLEAN";
            } else if (v instanceof String) {
                kind = "VARCHAR";
            } else if (v instanceof java.time.LocalDate) {
                kind = "DATE";
            } else if (v instanceof java.time.LocalDateTime) {
                kind = "TIMESTAMP";
            } else {
                throw new IllegalArgumentException("a fixture binds a whole number, a floating one, a decimal, a truth,"
                        + " a text, a date or a date-time, never " + (v == null ? "no value (write NULL in the"
                        + " statement)" : "a " + v.getClass().getName()));
            }
            slots.add(new ExecutionPlan.Slot("p" + (i + 1), new ExecutionPlan.Binding.One(kind, null)));
        }
        return slots;
    }

    private static List<com.legend.exec.PlanParameters.Checked> bound(Object[] values) {
        List<com.legend.exec.PlanParameters.Checked> out = new ArrayList<>(values.length);
        for (Object v : values) {
            // a whole number is bound as a plan's parameter carries one (its slot says BIGINT)
            out.add(new com.legend.exec.PlanParameters.One(v instanceof Integer i ? (Object) i.longValue() : v));
        }
        return out;
    }

    /** {@link #execute(String)}, each of {@code statements} in order. */
    public void executeAll(String... statements) {
        for (String sql : statements) {
            execute(sql);
        }
    }

    /**
     * {@code sql}'s answer, read whole: its columns' labels and its rows, each row its typed cells in the result's own
     * columns ({@link Statements#reportedRows}: an integral column a {@code Long}, a floating one a {@code Double}, a
     * decimal an exact {@code BigDecimal}, a text a {@code String}, a date or timestamp a {@code PureDateLiteral}, a
     * null a null). A run of this one statement.
     */
    public Read read(String sql) {
        return read(Unplanned.sql(sql));
    }

    /** The labels of the columns {@code sql} would answer, in order, as the database describes the statement before
     *  running it ({@link Statements#describe}: nothing is read). For a read whose kinds are named by label
     *  ({@link #readAs}). */
    public List<String> labels(String sql) {
        List<String> labels = new ArrayList<>();
        try (var run = RunScope.enter()) {
            for (Statements.Reported column : session.statements().describe(Unplanned.sql(sql))) {
                labels.add(column.name());
            }
        }
        return labels;
    }

    /** The labels of the columns {@code sql} answers, in order, as the database reports them when it runs the
     *  statement ({@link Statements#columns}: no row read, no cell typed): for a statement the database names only
     *  when it runs it (a PIVOT's, on DuckDB 2), where {@link #labels} describes it before it runs. */
    public List<String> answeredLabels(String sql) {
        List<String> labels = new ArrayList<>();
        try (var run = RunScope.enter()) {
            Statements statements = session.statements();
            statements.check(target());
            for (Statements.Reported column : statements.columns(Unplanned.sql(sql))) {
                labels.add(column.name());
            }
        }
        return labels;
    }

    /** The type the database itself reports for each column {@code sql} would answer, by the column's label, in
     *  order ({@link Statements#describe}, as {@link #labels}): what a result's decoder sees. */
    public java.util.Map<String, String> reportedTypes(String sql) {
        java.util.Map<String, String> types = new java.util.LinkedHashMap<>();
        try (var run = RunScope.enter()) {
            for (Statements.Reported column : session.statements().describe(Unplanned.sql(sql))) {
                types.put(column.name(), column.driverType());
            }
        }
        return types;
    }

    /** {@link #read(String)} of a statement minted with its sites ({@link Unplanned#sql(String, List)}): a token it
     *  raises is read through them, as a plan's statement's is. */
    public Read read(PlannedSql statement) {
        String sql = statement.text();
        List<String> labels = new ArrayList<>();
        List<List<Object>> rows = new ArrayList<>();
        try (var run = RunScope.enter()) {
            Statements statements = session.statements();
            statements.check(target());
            statements.reportedBatches(statement, List.of(), List.of(), columns -> {
                for (ExecutionPlan.Column column : columns) {
                    labels.add(column.name());
                }
            }, CAPACITY, batch -> rowsOf(batch, rows));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Read(sql, List.copyOf(labels), java.util.Collections.unmodifiableList(rows));
    }

    /**
     * {@code sql}'s answer read by the kinds the test NAMES for its columns, in order: a typed fixture call
     * ({@link Statements#batches}, the read a plan's declared columns get). For an answer {@link #read(String)} refuses
     * by name because the database reports a column by a type the raw grid names no Pure type for (DuckDB's HUGEINT
     * under a SUM, SQLite's NUMERIC under an expression): the test knows what its own statement answers and says so.
     * A kind is a Pure primitive's name: {@code Integer}, {@code Float}, {@code String} or {@code Boolean}; any
     * other is refused by name. The columns are labelled by their place ({@code c1}, {@code c2}, ...).
     */
    public Read readAs(String sql, String... kinds) {
        return readBoundAs(sql, List.of(kinds));
    }

    /** {@link #readAs} with one of {@code values} bound at each of {@code sql}'s placeholders, in order, as
     *  {@link #write} binds them. */
    public Read readBoundAs(String sql, List<String> kindsNamed, Object... values) {
        String[] kinds = kindsNamed.toArray(new String[0]);
        List<ExecutionPlan.Column> declared = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            String slot = switch (kinds[i]) {
                case "Integer" -> "BIGINT";
                case "Float" -> "DOUBLE";
                case "String" -> "VARCHAR";
                case "Boolean" -> "BOOLEAN";
                default -> throw new IllegalArgumentException("a fixture's typed read names a column Integer, Float,"
                        + " String or Boolean, never '" + kinds[i] + "'");
            };
            labels.add("c" + (i + 1));
            declared.add(new ExecutionPlan.Column("c" + (i + 1), kinds[i], new ExecutionPlan.Multiplicity(0, 1), slot,
                    null, null));
        }
        List<List<Object>> rows = new ArrayList<>();
        try (var run = RunScope.enter()) {
            Statements statements = session.statements();
            statements.check(target());
            statements.batches(Unplanned.sql(sql), slots(values), bound(values), declared, CAPACITY,
                    batch -> rowsOf(batch, rows));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Read(sql, List.copyOf(labels), java.util.Collections.unmodifiableList(rows));
    }

    /**
     * {@code sql}'s answer AS THE DATABASE'S OWN TEXT: every row, each cell the text its driver gives for it (no value
     * a null), whatever its type. A typed fixture call that names every column a String ({@link #readAs}), its
     * columns counted from the statement as the database describes it ({@link #labels}: a statement with a
     * placeholder is not described whole before its values are bound, so this read binds none). For a test of the
     * SQL itself (a dialect's statement is valid on its engine and answers these rows), which reads a HUGEINT sum, a
     * list or a JSON as it is written and names no type for it.
     */
    public List<List<String>> texts(String sql) {
        List<ExecutionPlan.Column> declared = new ArrayList<>();
        List<String> reported = new ArrayList<>();
        try (var run = RunScope.enter()) {
            for (Statements.Reported column : session.statements().describe(Unplanned.sql(sql))) {
                declared.add(new ExecutionPlan.Column(column.name(), "String", new ExecutionPlan.Multiplicity(0, 1),
                        "VARCHAR", null, null));
                reported.add(String.valueOf(column.driverType()));
            }
        }
        // a session read through its database's own library hands no driver's text for a list or a struct (a text
        // slot reads a scalar): its backend says the statement that has the database write that text itself
        TestBackend.OwnSessions own = TestBackends.of(type).ownSessions();
        String asked = own != null && own.isOne(session) ? own.asTexts(sql, reported) : sql;
        List<List<String>> rows = new ArrayList<>();
        try (var run = RunScope.enter()) {
            Statements statements = session.statements();
            statements.check(target());
            statements.batches(Unplanned.sql(asked), List.of(), List.of(), declared, CAPACITY, batch -> {
                for (int r = 0; r < batch.size(); r++) {
                    List<String> row = new ArrayList<>(batch.width());
                    for (int c = 0; c < batch.width(); c++) {
                        row.add((String) batch.get(r, c));
                    }
                    rows.add(java.util.Collections.unmodifiableList(row));
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return java.util.Collections.unmodifiableList(rows);
    }

    /** {@code sql}'s rows ({@link #read}), each its typed cells. */
    public List<List<Object>> rows(String sql) {
        return read(sql).rows();
    }

    /** {@code sql}'s one value: the one cell of its one row ({@link #read}); any other shape is refused by name. */
    public Object value(String sql) {
        List<List<Object>> rows = rows(sql);
        if (rows.size() != 1 || rows.get(0).size() != 1) {
            throw new IllegalStateException("a fixture's value is the one cell of one row, and this statement answered "
                    + rows.size() + " row(s)" + (rows.isEmpty() ? "" : " of " + rows.get(0).size() + " cell(s)")
                    + ": " + sql);
        }
        return rows.get(0).get(0);
    }

    /**
     * A TEST'S READ OF ITS OWN ROWS: a statement's answer, already read whole ({@link Fixture#read}), walked a row at
     * a time. A column is named by its place, counted from 1 as SQL counts a result's columns, or by its label (any
     * case). Each accessor says the kind the test expects and converts nothing but a number's width: a cell of
     * another kind, a null where a number or a truth is asked, a column or a row that is not there, is refused by
     * name. Closing it does nothing: the rows are held, not a cursor of the database's.
     */
    public static final class Read implements AutoCloseable {
        private final String sql;
        private final List<String> columns;
        private final List<List<Object>> rows;
        private int at = -1;

        private Read(String sql, List<String> columns, List<List<Object>> rows) {
            this.sql = sql;
            this.columns = columns;
            this.rows = rows;
        }

        /** The columns' labels, in order. */
        public List<String> columns() {
            return columns;
        }

        /** Every row, each its typed cells. */
        public List<List<Object>> rows() {
            return rows;
        }

        /** Moves to the next row: whether there is one. */
        public boolean next() {
            if (at < rows.size()) {
                at++;
            }
            return at < rows.size();
        }

        /** The cell in column {@code column} (from 1) of the row this read is at, as it was read: null for a null. */
        public Object value(int column) {
            if (at < 0 || at >= rows.size()) {
                throw new IllegalStateException("a read is at no row (next() answers whether there is one): " + sql);
            }
            if (column < 1 || column > columns.size()) {
                throw new IllegalArgumentException("no column " + column + " in " + columns + ": " + sql);
            }
            return rows.get(at).get(column - 1);
        }

        /** {@link #value(int)} of the column labelled {@code label} (any case). */
        public Object value(String label) {
            return value(place(label));
        }

        /** Whether the cell is null. */
        public boolean isNull(int column) {
            return value(column) == null;
        }

        /** {@link #isNull(int)} by label. */
        public boolean isNull(String label) {
            return value(label) == null;
        }

        /** The cell as text: a text cell as it is, null for a null, any other cell as Java writes it
         *  ({@code String.valueOf}: a test that pins such a text pins the typed cell's own). */
        public String text(int column) {
            Object v = value(column);
            return v == null ? null : String.valueOf(v);
        }

        /** {@link #text(int)} by label. */
        public String text(String label) {
            return text(place(label));
        }

        /** A whole-number cell's value; a number of another width or family is narrowed as Java narrows it. */
        public long integer(int column) {
            return number(column, "a whole number").longValue();
        }

        /** {@link #integer(int)} by label. */
        public long integer(String label) {
            return integer(place(label));
        }

        /** A number cell's value as a double. */
        public double number(int column) {
            return number(column, "a number").doubleValue();
        }

        /** {@link #number(int)} by label. */
        public double number(String label) {
            return number(place(label));
        }

        /** A number cell's value, exact. */
        public java.math.BigDecimal decimal(int column) {
            Object v = value(column);
            if (v == null) {
                return null;
            }
            Number n = number(column, "a decimal");
            return n instanceof java.math.BigDecimal d ? d
                    : n instanceof java.math.BigInteger i ? new java.math.BigDecimal(i)
                    : n instanceof Double || n instanceof Float ? java.math.BigDecimal.valueOf(n.doubleValue())
                    : java.math.BigDecimal.valueOf(n.longValue());
        }

        /** {@link #decimal(int)} by label. */
        public java.math.BigDecimal decimal(String label) {
            return decimal(place(label));
        }

        /** A Boolean cell's value. */
        public boolean truth(int column) {
            Object v = value(column);
            if (v instanceof Boolean b) {
                return b;
            }
            throw new IllegalStateException("column " + column + " of " + columns + " holds " + described(v)
                    + ", not a truth: " + sql);
        }

        /** {@link #truth(int)} by label. */
        public boolean truth(String label) {
            return truth(place(label));
        }

        private Number number(int column, String asked) {
            Object v = value(column);
            if (v instanceof Number n) {
                return n;
            }
            throw new IllegalStateException("column " + column + " of " + columns + " holds " + described(v) + ", not "
                    + asked + ": " + sql);
        }

        private static String described(Object v) {
            return v == null ? "a null" : "a " + v.getClass().getSimpleName() + " (" + v + ")";
        }

        private int place(String label) {
            for (int i = 0; i < columns.size(); i++) {
                if (columns.get(i).equalsIgnoreCase(label)) {
                    return i + 1;
                }
            }
            throw new IllegalArgumentException("no column labelled '" + label + "' in " + columns + ": " + sql);
        }

        /** Nothing: the rows are held. */
        @Override
        public void close() {
        }
    }

    /** The target a typed read is checked against: this session's database as it is, nothing written and nothing
     *  read back (a database that takes settings, H2, declares its own: a test's read asks for no semantics). */
    /** {@code batch}'s rows added to {@code rows}, each its cells in column order. */
    private static void rowsOf(com.legend.result.Batch batch, List<List<Object>> rows) {
        for (int r = 0; r < batch.size(); r++) {
            rows.add(batch.row(r));
        }
    }

    private ExecutionPlan.Target target() {
        ExecutionPlan.DatabaseSettings settings = TestBackends.settings(type) == null ? null
                : ExecutionPlan.DatabaseSettings.THE_DATABASES_OWN;
        return new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(
                com.legend.planner.ConnectionPlans.type(type), null), List.of(), List.of(), null, settings, null);
    }

    /** Nothing: a fixture holds nothing of its session. */
    @Override
    public void close() {
    }
}
