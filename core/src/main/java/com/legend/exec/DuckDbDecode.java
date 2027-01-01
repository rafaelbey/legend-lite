// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.duckdb.Duck;
import com.legend.duckdb.DuckChunk;
import com.legend.duckdb.DuckResult;
import com.legend.duckdb.DuckType;
import com.legend.duckdb.DuckVector;
import com.legend.executionplan.ExecutionPlan;
import com.legend.result.Batch;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DUCKDB'S DECODE, READ THROUGH ITS C LIBRARY (the serving path's phase 6, ruling D16;
 * docs/records/serving-path-2026-12-14/PLAN.md 6.2; a structure's and a Variant's columns since phase 7,
 * docs/designs/2026-12-15-nested-columns-whole.md): a statement's rows read off DuckDB's chunks ({@link DuckChunk}:
 * one vector a column) into the batch ({@link Batch}) by the plan's columns, by {@link JdbcDecode.Reader}'s rules, so
 * a plan answers the same cells as it did through DuckDB's JDBC driver. How a column's cells reach the batch is
 * chosen once a statement, from its slot's kind and the type DuckDB answers ({@code Reader.plan}), one of two ways.
 *
 * <p>COPIED WHOLE, vector to buffer, no object a cell ({@link DuckVector#fixed} and its kin), where the batch holds
 * the column's kind in buffers and DuckDB holds the type in a layout they take: an Integer over an integer of up to
 * 64 bits, a Float over a DOUBLE, a Boolean, a text (a Variant under no slot is one), a decimal at its declared
 * scale, a timestamp in its type's own unit (ruling D20); a LIST (where each row's elements end, and the elements a
 * column of their own), a STRUCT (a column a field) and a MAP (where each row's entries end, and keys and values a
 * column each), each part chosen as a column is, so they nest; and a Variant under a JSON slot as DuckDB's text of
 * it, where every cell of the rows is a document lite's writer would write back byte for byte
 * ({@link com.legend.json.Json.CompactCheck}).
 *
 * <p>EACH CELL AS ITS CARRIER, every other column (a fixed-length ARRAY, an object carried as JSON text and a tagged
 * column among them), and the rows of a whole one its layout does not hold (a list whose elements DuckDB holds
 * apart, a null struct over a field that is not null, a Variant's rows with a document written another way, a
 * text's rows of more than a column's bytes): the cell is first the object DuckDB's JDBC driver handed for it
 * ({@link #object}: its {@code getObject}, a timestamp as the {@code java.time} the reader re-read it as, a JSON
 * cell as its text ({@link JdbcDecode.JsonText}), a list as its elements ({@link JdbcDecode.Items}), a struct as its
 * attributes, a map as its ordered entries) or, under a text slot, the text that driver's {@code getString} gave
 * ({@link #text}); then {@link JdbcDecode#decode} reads it to the carrier, nothing computed (Charter C1.2).
 *
 * <p>A type the driver's objects carry nothing for here is refused by name, never guessed (AGENTS.md invariant 4): a
 * UNION (its members' types are not read), and a list, an array, a struct, a map or a union under a text slot (the
 * driver wrote its own text for them, which no plan reads).
 */
final class DuckDbDecode {

    private DuckDbDecode() {
    }

    /**
     * One statement's read of its rows: how each column's cells reach the batch is chosen once, from its slot's kind
     * and the type the result answers, before the first row ({@link JdbcDecode.Reader}'s rule), then every chunk is
     * read by it, a batch a chunk (two or more where the chunk holds more rows than the batch's capacity).
     */
    static final class Reader {
        /** The batch's columns: the plan's. */
        private final List<ExecutionPlan.Column> held;
        /** The columns each cell is decoded by: the plan's, but a column whose kind is the wire's as its result
         *  reports it ({@code WireTypes.decodedAs}). */
        private final List<ExecutionPlan.Column> columns;
        private final List<DuckResult.Column> answered;
        private final DatabaseConnector.Decoding driver;
        /** How each column's cells reach the batch. */
        private final Plan[] plans;
        /** The physical column of each name, the first of it (JDBC's {@code findColumn}): a tagged column's slots. */
        private final Map<String, Integer> byName = new HashMap<>();
        /** The reader's check of a Variant's text ({@link Fill#VARIANT}): one reader is one thread's. */
        private final com.legend.json.Json.CompactCheck json = new com.legend.json.Json.CompactCheck();

        /** How a column's cells reach the batch: its vector copied whole into the column's buffers, or each cell as
         *  its carrier. */
        private enum Fill {
            /** Each cell decoded to its carrier ({@link JdbcDecode#decode}). */
            CARRIER,
            /** A tagged column: the tag and its slot's cell, read with the row. */
            TAGGED,
            /** A signed integer of 1, 2, 4 or 8 bytes, or an unsigned one of 1, 2 or 4, as the batch's int64. */
            LONG,
            DOUBLE, BOOLEAN, TEXT,
            /** A DECIMAL at the column's declared scale: its unscaled integers as the batch's 128-bit ones. */
            DECIMAL,
            /** A DECIMAL at another scale than the column declares: each cell its exact carrier, beside the buffer
             *  (as {@code JdbcDecode.Reader} holds a cell whose scale is not the column's). */
            DECIMAL_CELLS,
            TIMESTAMP,
            /** A LIST: where each row's elements end, and the elements a column of their own, filled as their own
             *  plan says ({@link Plan#parts}' one). */
            LIST,
            /** A STRUCT: a column a field, each filled as its own plan says. */
            STRUCT,
            /** A MAP: where each row's entries end, and the entries' keys and values a column each. */
            MAP,
            /** A Variant under a JSON slot, whose cell is its JSON text as lite's writer writes the document read
             *  from it ({@link JdbcDecode#decode}'s JSON arm): the text DuckDB holds, whole, where every cell of
             *  the rows is such a document already ({@link com.legend.json.Json.CompactCheck}: what DuckDB's own
             *  JSON functions write); else each cell read and written, as its carrier. */
            VARIANT
        }

        /** How one column's cells reach the batch: a batch's own column, or a structure's part (a list's element, a
         *  struct's field, a map's key or value), chosen once a statement. */
        private static final class Plan {
            final Fill fill;
            final ExecutionPlan.Column column;
            final JdbcDecode.Kind kind;
            /** Whether the column is a structure's part: its cell is then read as the object the structure holds
             *  ({@link #object}: what {@link JdbcDecode#decode} reads a structure's item from), whatever its slot. */
            final boolean part;
            /** How the batch holds the column; null where each cell is its carrier. */
            final Batch.@com.legend.base.Nullable Layout layout;
            /** A list's element; a struct's fields; a map's key and value. */
            final Plan[] parts;

            Plan(Fill fill, ExecutionPlan.Column column, JdbcDecode.Kind kind, boolean part,
                    Batch.@com.legend.base.Nullable Layout layout, Plan... parts) {
                this.fill = fill;
                this.column = column;
                this.kind = kind;
                this.part = part;
                this.layout = layout;
                this.parts = parts;
            }

            Batch.Layout layout() {
                return java.util.Objects.requireNonNull(layout, "a column filled whole has a layout");
            }
        }

        /** Where a column's cells go: the column is laid out when its fill has seen the rows it reads (a struct
         *  whose rows the batch's layout cannot hold is laid out as its carriers instead). */
        private interface Place {
            Batch.Whole as(Batch.Layout layout);

            /** As its carriers: a batch's own column as the batch lays one of its type out, a part as cells. */
            default Batch.Whole carried() {
                return as(Batch.Layout.CARRIED);
            }
        }

        /**
         * The read of a result that answers {@code answered}: {@code held} the batch's columns, {@code read} the
         * columns each cell is decoded by (the same list but for a column whose kind is the wire's).
         */
        Reader(List<ExecutionPlan.Column> held, List<ExecutionPlan.Column> read, List<DuckResult.Column> answered,
                DatabaseConnector.Decoding driver) {
            this.held = List.copyOf(held);
            this.columns = List.copyOf(read);
            this.answered = List.copyOf(answered);
            this.driver = driver;
            int n = columns.size();
            this.plans = new Plan[n];
            for (int i = 0; i < answered.size(); i++) {
                byName.putIfAbsent(answered.get(i).name().toLowerCase(java.util.Locale.ROOT), i);
            }
            // a tagged column's slots stand beside it: the i-th column is then not the i-th result column
            boolean plainColumns = com.legend.result.RowDecode.physicalColumns(columns) == n;
            int at = 0;   // the physical column
            for (int i = 0; i < n; i++) {
                ExecutionPlan.Column c = columns.get(i);
                JdbcDecode.Kind kind = JdbcDecode.Kind.of(com.legend.result.RowDecode.slotWord(c.slot()));
                DuckType t = answered.get(at).type();
                at += com.legend.result.RowDecode.physicalColumns(List.of(c));
                if (kind == JdbcDecode.Kind.TAGGED) {
                    plans[i] = new Plan(Fill.TAGGED, c, kind, false, null);
                } else if (!plainColumns || !c.equals(this.held.get(i))) {
                    // a column decoded by the wire's kind is its carrier
                    plans[i] = new Plan(Fill.CARRIER, c, kind, false, null);
                } else {
                    plans[i] = plan(c, t, false);
                }
            }
        }

        /** How {@code c}'s cells, which DuckDB answers as {@code t}, reach the batch: whole where the batch holds
         *  the column's kind in buffers and DuckDB holds the type in a layout they take, else each cell as its
         *  carrier. {@code part} for a structure's part. A list's, a struct's and a map's parts are each planned so
         *  in turn (the serving path's phase 7, 2026-12-15: until then every structure was a carrier a cell, a list
         *  of boxed elements). The slot and DuckDB's own type decide, never the column's multiplicity: a cell is
         *  read by its slot alone ({@link JdbcDecode#decode}), so a value's many elements, one a row under their
         *  own slot (a class's instances as structs, a property's values), are read whole as a relation's column
         *  is (until 2026-12-15 a many-valued column was a carrier a cell under every slot). */
        private Plan plan(ExecutionPlan.Column c, DuckType t, boolean part) {
            String word = com.legend.result.RowDecode.slotWord(c.slot());
            JdbcDecode.Kind kind = JdbcDecode.Kind.of(word);
            String type = c.type();
            switch (kind) {
                case ARRAY -> {
                    if (t.id() == Duck.LIST) {
                        return new Plan(Fill.LIST, c, kind, part, Batch.Layout.LIST, plan(
                                com.legend.result.RowDecode.element(c), java.util.Objects.requireNonNull(t.element()),
                                true));
                    }
                }
                case STRUCT -> {
                    List<ExecutionPlan.Column> fields = t.id() == Duck.STRUCT
                            ? com.legend.result.RowDecode.fields(c) : List.of();
                    if (!fields.isEmpty() && t.fields().size() == fields.size()) {
                        Plan[] parts = new Plan[fields.size()];
                        List<String> names = new ArrayList<>(parts.length);
                        for (int j = 0; j < parts.length; j++) {
                            parts[j] = plan(fields.get(j), t.fields().get(j).type(), true);
                            names.add(fields.get(j).name());
                        }
                        return new Plan(Fill.STRUCT, c, kind, part, Batch.Layout.struct(names), parts);
                    }
                }
                case MAP -> {
                    if (t.id() == Duck.MAP && t.fields().size() == 2) {
                        ExecutionPlan.Column[] kv = com.legend.result.RowDecode.mapSlots(c);
                        return new Plan(Fill.MAP, c, kind, part, Batch.Layout.MAP,
                                plan(kv[0], t.fields().get(0).type(), true), plan(kv[1], t.fields().get(1).type(), true));
                    }
                }
                case JSON -> {
                    if (type.equals(com.legend.result.RowDecode.VARIANT) && t.id() == Duck.VARCHAR) {
                        return new Plan(Fill.VARIANT, c, kind, part, Batch.Layout.UTF8);
                    }
                }
                case BY_PURE_TYPE -> {
                    // a Variant under no slot is its JSON text as the database holds it (JdbcDecode.byPureType)
                    if (type.equals(com.legend.result.RowDecode.VARIANT) && t.id() == Duck.VARCHAR) {
                        return new Plan(Fill.TEXT, c, kind, part, Batch.Layout.UTF8);
                    }
                }
                case INTEGRAL -> {
                    if (type.equals("Integer") && fitsALong(t.id())) {
                        return new Plan(Fill.LONG, c, kind, part, Batch.Layout.INT64);
                    }
                }
                case FLOATING -> {
                    if (type.equals("Float") && t.id() == Duck.DOUBLE) {
                        return new Plan(Fill.DOUBLE, c, kind, part, Batch.Layout.FLOAT64);
                    }
                }
                case BOOLEAN -> {
                    if (type.equals("Boolean") && t.id() == Duck.BOOLEAN) {
                        return new Plan(Fill.BOOLEAN, c, kind, part, Batch.Layout.BOOL);
                    }
                }
                case TEXT -> {
                    if (JdbcDecode.Reader.heldAsCells(type) && t.id() == Duck.VARCHAR && !t.json()) {
                        return new Plan(Fill.TEXT, c, kind, part, Batch.Layout.UTF8);
                    }
                }
                case DECIMAL -> {
                    int scale = JdbcDecode.declaredScale(c);
                    if (JdbcDecode.Reader.heldAsCells(type) && com.legend.result.RowDecode.numericPure(type)
                            && scale >= 0 && !driver.dropsDecimalZeros() && t.id() == Duck.DECIMAL_T) {
                        return new Plan(t.scale() == scale ? Fill.DECIMAL : Fill.DECIMAL_CELLS, c, kind, part,
                                Batch.Layout.decimal(scale));
                    }
                }
                case TEMPORAL -> {
                    Batch.Unit unit = word.equals("TIMESTAMP") && driver.javaTime() ? unitOf(t.id()) : null;
                    if (JdbcDecode.Reader.heldAsCells(type) && unit != null) {
                        return new Plan(Fill.TIMESTAMP, c, kind, part, Batch.Layout.timestamp(unit));
                    }
                }
                default -> { }
            }
            return new Plan(Fill.CARRIER, c, kind, part, null);
        }

        /** Whether DuckDB holds an integer of type {@code id} in a width a batch's 64-bit column holds exactly (a
         *  signed one to 64 bits, an unsigned one to 32): a UBIGINT and the 128-bit integers are their exact
         *  carriers. */
        private static boolean fitsALong(int id) {
            return id == Duck.TINYINT || id == Duck.UTINYINT || id == Duck.SMALLINT || id == Duck.USMALLINT
                    || id == Duck.INTEGER || id == Duck.UINTEGER || id == Duck.BIGINT;
        }

        /** The bytes DuckDB holds an integer of type {@code id} in ({@link #fitsALong}). */
        private static int integerBytes(int id) {
            return switch (id) {
                case Duck.TINYINT, Duck.UTINYINT -> 1;
                case Duck.SMALLINT, Duck.USMALLINT -> 2;
                case Duck.INTEGER, Duck.UINTEGER -> 4;
                case Duck.BIGINT -> 8;
                default -> throw new IllegalStateException("DuckDB's type " + id + " is no integer a batch's 64-bit"
                        + " column holds");
            };
        }

        private static boolean isUnsigned(int id) {
            return id == Duck.UTINYINT || id == Duck.USMALLINT || id == Duck.UINTEGER;
        }

        /** The unit DuckDB holds a timestamp of type {@code id} in, the column's own (ruling D20;
         *  {@code DuckDbConnector.timestampUnit} by the type's name); null for any other type. */
        private static Batch.@com.legend.base.Nullable Unit unitOf(int id) {
            return switch (id) {
                case Duck.TIMESTAMP -> Batch.Unit.MICROSECOND;
                case Duck.TIMESTAMP_NS -> Batch.Unit.NANOSECOND;
                case Duck.TIMESTAMP_MS -> Batch.Unit.MILLISECOND;
                case Duck.TIMESTAMP_S -> Batch.Unit.SECOND;
                default -> null;
            };
        }

        /** A batch of no rows: what an answer of none hands on, which says how its columns are held (D20). */
        Batch empty() {
            Batch.Builder b = Batch.builder(held, 1);
            for (int i = 0; i < plans.length; i++) {
                Batch.Layout layout = plans[i].layout;
                if (layout != null) {
                    b.whole(i, layout);
                }
            }
            return b.build();
        }

        /** {@code chunk}'s rows handed to {@code batches}, in order, as batches of up to {@code capacity} rows; the
         *  run's control checked before each batch (a stopped run reads no further). The count of rows handed. */
        int batches(DuckChunk chunk, int capacity, Statements.Batches batches, com.legend.base.RunControl control)
                throws java.io.IOException {
            int rows = chunk.size();
            if (rows == 0) {
                return 0;
            }
            Node[] nodes = new Node[answered.size()];
            for (int i = 0; i < nodes.length; i++) {
                nodes[i] = new Node(chunk.vector(i), answered.get(i).type());
            }
            for (int from = 0; from < rows; from += capacity) {
                control.check();
                int n = rows - from < capacity ? rows - from : capacity;
                Batch.Builder b = Batch.builder(held, n);
                int at = 0;   // the physical column
                for (int i = 0; i < plans.length; i++) {
                    Plan p = plans[i];
                    ExecutionPlan.Column c = columns.get(i);
                    int column = i;
                    try {
                        if (p.fill == Fill.TAGGED) {
                            Batch.Whole w = b.whole(i);
                            for (int r = 0; r < n; r++) {
                                w.setCellAt(r, tagged(nodes, at, from + r, c));
                            }
                        } else {
                            fill(new Place() {
                                @Override
                                public Batch.Whole as(Batch.Layout layout) {
                                    return b.whole(column, layout);
                                }

                                @Override
                                public Batch.Whole carried() {
                                    return b.whole(column);
                                }
                            }, p, nodes[at], from, n);
                        }
                    } catch (SQLException | java.time.DateTimeException e) {
                        throw new IllegalStateException("column '" + c.name() + "': DuckDB's "
                                + answered.get(at).type().sqlName() + " cell is not read: " + e.getMessage(), e);
                    }
                    at += com.legend.result.RowDecode.physicalColumns(List.of(c));
                }
                b.filled(n);
                batches.batch(b.build());
            }
            return rows;
        }

        /** The cells of rows {@code [from, from + n)} of {@code node}, read as {@code p} says, written as rows
         *  {@code [0, n)} of the column {@code place} lays out. */
        private void fill(Place place, Plan p, Node node, int from, int n) throws SQLException {
            DuckVector v = node.vector;
            switch (p.fill) {
                case LONG -> {
                    Batch.Whole w = place.as(p.layout());
                    int width = integerBytes(node.type.id());
                    if (width == 8) {
                        v.fixed(8, from, n, w.values());
                    } else {
                        v.widened(width, !isUnsigned(node.type.id()), from, n, w.values());
                    }
                    nulls(w, v, from, n);
                }
                case DOUBLE, TIMESTAMP -> {
                    Batch.Whole w = place.as(p.layout());
                    v.fixed(8, from, n, w.values());
                    nulls(w, v, from, n);
                }
                case BOOLEAN -> {
                    Batch.Whole w = place.as(p.layout());
                    v.bits(from, n, w.bits());
                    nulls(w, v, from, n);
                }
                case TEXT -> {
                    long bytes = v.textBytes(from, n);
                    if (bytes > Integer.MAX_VALUE - 16) {
                        // more text than a column's one buffer holds: each cell its carrier, as the driver's read
                        // held them and as a Variant's rows are (phase 6 refused such rows of a batch's own column
                        // by name; a part's, one list's elements among them, no smaller batch would have read)
                        carried(place.carried(), p, node, from, n);
                    } else {
                        Batch.Whole w = place.as(p.layout());
                        v.texts(from, n, w.ends(), w.text((int) bytes));
                        nulls(w, v, from, n);
                    }
                }
                case DECIMAL -> {
                    Batch.Whole w = place.as(p.layout());
                    switch (node.type.internal()) {
                        case Duck.SMALLINT -> v.widened128(2, from, n, w.values());
                        case Duck.INTEGER -> v.widened128(4, from, n, w.values());
                        case Duck.BIGINT -> v.widened128(8, from, n, w.values());
                        case Duck.HUGEINT_T -> wide(w, node, from, n);
                        default -> throw new IllegalStateException("DuckDB's " + node.type.sqlName() + " stored as"
                                + " type " + node.type.internal() + " is not read");
                    }
                    nulls(w, v, from, n);
                }
                case DECIMAL_CELLS -> {
                    Batch.Whole w = place.as(p.layout());
                    for (int r = 0; r < n; r++) {
                        w.setCellAt(r, v.valid(from + r) ? decimal(v, node.type, from + r) : null);
                    }
                }
                case LIST -> list(place, p, node, from, n);
                case STRUCT -> struct(place, p, node, from, n);
                case MAP -> map(place, p, node, from, n);
                case VARIANT -> variant(place, p, node, from, n);
                case CARRIER -> carried(place.carried(), p, node, from, n);
                case TAGGED -> throw new IllegalStateException("column '" + p.column.name() + "': a tagged cell is"
                        + " read with its row");
            }
        }

        /** Each cell of rows {@code [from, from + n)} as its carrier ({@link #carrier}). */
        private void carried(Batch.Whole w, Plan p, Node node, int from, int n) throws SQLException {
            for (int r = 0; r < n; r++) {
                w.setCellAt(r, carrier(node, from + r, p));
            }
        }

        /** Row {@code row} of {@code node} as the carrier of {@code p}'s column: the object DuckDB's JDBC driver
         *  handed for it (a text slot's own cell: the text it handed), decoded by the column's slot. */
        private @com.legend.base.Nullable Object carrier(Node node, int row, Plan p) throws SQLException {
            if (!node.vector.valid(row)) {
                return null;
            }
            return JdbcDecode.decode(p.part || p.kind.readsObject() ? object(node, row) : text(node, row), p.column,
                    p.kind, driver);
        }

        /** The most elements (a list's, a map's entries) a batch holds in one column of their own (a column's
         *  buffer is a byte array, sixteen bytes a decimal). */
        private static final long MOST_ELEMENTS = Integer.MAX_VALUE >> 5;

        /** Whether the lists (or the maps) of rows {@code [from, from + n)} hold their {@code elements}
         *  ({@code DuckVector.listElements}) so that a column of their own takes them whole: one after another in
         *  DuckDB's vector, and no more than {@link #MOST_ELEMENTS}. Rows that do not are read a cell at a time, as
         *  their carriers ({@link #carried}: the read of a column no layout holds). DuckDB's vector may hold lists
         *  apart; no statement tried handed one (2026-12-15: a constant's list, a join's, a filter's, an
         *  aggregate's and a sort's all arrive one after another, its results being copied chunk by chunk), so
         *  {@code DuckDbCarriedLayoutsTest} reads them from a chunk rewritten in place. */
        private static boolean standTogether(long elements) {
            return elements >= 0 && elements <= MOST_ELEMENTS;
        }

        /** Where the first of {@code count} elements stands in DuckDB's vector, as the row a fill reads from. */
        private static int firstOf(long first, int count, Plan p) {
            if (first > Integer.MAX_VALUE - count) {
                throw new IllegalStateException("column '" + p.column.name() + "': its elements stand past row "
                        + Integer.MAX_VALUE + " of DuckDB's vector, which is not read");
            }
            return (int) first;
        }

        /** A LIST column's rows {@code [from, from + n)}: where each row's elements end, and the elements -- which
         *  DuckDB holds in one vector of their own -- filled as their own plan says, whole where it says so. */
        private void list(Place place, Plan p, Node node, int from, int n) throws SQLException {
            DuckVector v = node.vector;
            long total = v.listElements(from, n);
            if (!standTogether(total)) {
                carried(place.carried(), p, node, from, n);
                return;
            }
            int count = (int) total;
            Batch.Whole w = place.as(p.layout());
            int first = firstOf(v.lists(from, n, w.ends()), count, p);
            nulls(w, v, from, n);
            Plan element = p.parts[0];
            fill(layout -> w.elements(element.column, layout, count), element, node.child(), first, count);
        }

        /** A STRUCT column's rows {@code [from, from + n)}: each field's vector filled as its own plan says. A
         *  struct DuckDB holds null over a field it does not (its vectors' rule is that a null struct's fields are
         *  null, and no statement tried handed another, 2026-12-15) is read a cell at a time, as its carriers: a
         *  field is never read where DuckDB says there is no struct ({@code DuckDbCarriedLayoutsTest}, from a chunk
         *  rewritten in place). */
        private void struct(Place place, Plan p, Node node, int from, int n) throws SQLException {
            DuckVector v = node.vector;
            int nulls = v.nulls(from, n);
            if (nulls != 0) {
                for (int r = 0; r < n; r++) {
                    int row = from + r;
                    if (v.valid(row)) {
                        continue;
                    }
                    for (int j = 0; j < p.parts.length; j++) {
                        if (node.field(j).vector.valid(row)) {
                            carried(place.carried(), p, node, from, n);
                            return;
                        }
                    }
                }
            }
            Batch.Whole w = place.as(p.layout());
            if (nulls != 0) {
                v.validity(from, n, w.validity(nulls));
            }
            for (int j = 0; j < p.parts.length; j++) {
                Plan field = p.parts[j];
                int index = j;
                fill(layout -> w.field(index, field.column, layout), field, node.field(j), from, n);
            }
        }

        /** A MAP column's rows {@code [from, from + n)}: where each row's entries end, and the entries' keys and
         *  values -- two vectors of DuckDB's own -- each filled as its own plan says. */
        private void map(Place place, Plan p, Node node, int from, int n) throws SQLException {
            DuckVector v = node.vector;
            long total = v.listElements(from, n);
            if (!standTogether(total)) {
                carried(place.carried(), p, node, from, n);
                return;
            }
            int count = (int) total;
            Batch.Whole w = place.as(p.layout());
            int first = firstOf(v.lists(from, n, w.ends()), count, p);
            nulls(w, v, from, n);
            Plan key = p.parts[0];
            Plan value = p.parts[1];
            fill(layout -> w.keys(key.column, layout, count), key, node.child().field(0), first, count);
            fill(layout -> w.mapValues(value.column, layout, count), value, node.child().field(1), first, count);
        }

        /** A Variant column's rows {@code [from, from + n)} under a JSON slot: DuckDB's text of them, whole, where
         *  every cell is a document lite's writer would write back as it stands; else each cell as its carrier,
         *  read and written ({@link Fill#VARIANT}). */
        private void variant(Place place, Plan p, Node node, int from, int n) throws SQLException {
            DuckVector v = node.vector;
            long bytes = v.textBytes(from, n);
            if (bytes <= Integer.MAX_VALUE - 16) {
                byte[] ends = new byte[(n + 1) << 2];
                byte[] text = new byte[(int) bytes];
                v.texts(from, n, ends, text);
                boolean nulls = v.nulls(from, n) != 0;
                boolean compact = true;
                int at = 0;
                for (int r = 0; r < n && compact; r++) {
                    int end = (ends[(r + 1) << 2] & 0xFF) | (ends[((r + 1) << 2) + 1] & 0xFF) << 8
                            | (ends[((r + 1) << 2) + 2] & 0xFF) << 16 | (ends[((r + 1) << 2) + 3] & 0xFF) << 24;
                    compact = nulls && !v.valid(from + r) || json.compact(text, at, end);
                    at = end;
                }
                if (compact) {
                    Batch.Whole w = place.as(p.layout());
                    w.texts(ends, text, (int) bytes);
                    nulls(w, v, from, n);
                    return;
                }
            }
            carried(place.carried(), p, node, from, n);
        }

        /** The column's validity written where rows {@code [from, from + n)} of {@code v} hold a null. */
        private static void nulls(Batch.Whole w, DuckVector v, int from, int n) {
            int nulls = v.nulls(from, n);
            if (nulls != 0) {
                v.validity(from, n, w.validity(nulls));
            }
        }

        /** A DECIMAL stored as a 128-bit integer (more than 18 digits declared): its values copied as they are
         *  stored, the batch's own layout; a value of more than 18 digits is held as its exact carrier beside the
         *  buffer, its bytes there zero (as {@code JdbcDecode.Reader} holds one: the batch's read of a decimal cell
         *  reads 64 bits). */
        private static void wide(Batch.Whole w, Node node, int from, int n) {
            DuckVector v = node.vector;
            byte[] values = w.values();
            v.fixed(16, from, n, values);
            for (int r = 0; r < n; r++) {
                int row = from + r;
                if (!v.valid(row)) {
                    continue;
                }
                long low = v.getLower(row);
                if (v.getUpper(row) != low >> 63 || low <= -EIGHTEEN_DIGITS || low >= EIGHTEEN_DIGITS) {
                    java.util.Arrays.fill(values, r << 4, (r + 1) << 4, (byte) 0);
                    w.setCellAt(r, decimal(v, node.type, row));
                }
            }
        }

        /** Ten to the eighteenth: an integer below it, either sign, has at most 18 digits. */
        private static final long EIGHTEEN_DIGITS = 1_000_000_000_000_000_000L;

        /** A tagged column (docs/RESULTS_AND_RENDERERS_2026_10_22.md §5a) at physical column {@code at}: its cell the
         *  tag, the slot's index; the value in that slot's column beside it, read with the slot's own type
         *  ({@code JdbcDecode.tagged}'s rule). */
        private @com.legend.base.Nullable Object tagged(Node[] nodes, int at, int row, ExecutionPlan.Column c)
                throws SQLException {
            Object tag = cell(nodes[at], row, com.legend.result.RowDecode.tagOf(c));
            if (tag == null) {
                return null;
            }
            int index = ((Number) tag).intValue();
            ExecutionPlan.Column slot = com.legend.result.RowDecode.taggedSlot(c, index);
            Integer slotAt = byName.get(slot.name().toLowerCase(java.util.Locale.ROOT));
            if (slotAt == null) {
                throw new IllegalStateException("the row's tagged column '" + c.name() + "' names slot " + slot.name()
                        + ", and the statement answers no column of that name");
            }
            Object value = cell(nodes[slotAt], row, slot);
            if (value == null) {
                throw new IllegalStateException("the row's tagged column '" + c.name() + "' names slot "
                        + slot.name() + ", and that slot's column is null");
            }
            return new com.legend.result.TaggedCell(index, java.util.Objects.requireNonNull(
                    com.legend.result.RowDecode.presented(value, slot)));
        }

        /** {@code node}'s cell at {@code row} as the cell of {@code c}, read by its own kind. */
        private @com.legend.base.Nullable Object cell(Node node, int row, ExecutionPlan.Column c) throws SQLException {
            if (!node.vector.valid(row)) {
                return null;
            }
            JdbcDecode.Kind kind = JdbcDecode.Kind.of(com.legend.result.RowDecode.slotWord(c.slot()));
            Object v = kind.readsObject() ? object(node, row) : text(node, row);
            return JdbcDecode.decode(v, c, kind, driver);
        }
    }

    /**
     * A vector and its type, with its children's vectors read once a chunk (a list's elements, a struct's fields, a
     * map's keys and values, an array's elements), as they are first needed.
     */
    static final class Node {
        final DuckVector vector;
        final DuckType type;
        /** A list's, an array's or a map's entries' vector, read with the node (null for any other type). */
        private final @com.legend.base.Nullable Node child;
        /** A struct's fields' vectors, each read when first needed (null until then). */
        private final Node[] fields;

        Node(DuckVector vector, DuckType type) {
            this.vector = vector;
            this.type = type;
            this.fields = new Node[type.fields().size()];
            this.child = switch (type.id()) {
                case Duck.LIST -> new Node(vector.listChild(), java.util.Objects.requireNonNull(type.element()));
                case Duck.ARRAY -> new Node(vector.arrayChild(), java.util.Objects.requireNonNull(type.element()));
                // a map is a list of (key, value) structs
                case Duck.MAP -> new Node(vector.listChild(), new DuckType(Duck.STRUCT, null, 0, 0, 0, List.of(), null,
                        0, type.fields()));
                default -> null;
            };
        }

        /** A list's, an array's or a map's entries' vector. */
        Node child() {
            Node c = child;
            if (c == null) {
                throw new IllegalStateException("DuckDB's " + type.sqlName() + " has no elements");
            }
            return c;
        }

        /** A struct's field {@code i}'s vector. */
        Node field(int i) {
            Node n = fields[i];
            if (n == null) {
                n = new Node(vector.structChild(i), type.fields().get(i).type());
                fields[i] = n;
            }
            return n;
        }
    }

    /**
     * Row {@code row} of {@code n} as DuckDB's JDBC driver's {@code getObject} answered it (1.5, measured
     * 2026-12-14; {@code JdbcDecodeDuckDbTest.theSessionsReadAnswersEveryCellAsTheDriversReadDoes} holds the two
     * reads equal, and names where they are not), null for SQL's null: a timestamp of any
     * precision as the {@link LocalDateTime} the reader re-read it as, a zoned one at UTC, a JSON cell as its text
     * ({@link JdbcDecode.JsonText}), a list or an array as its elements ({@link JdbcDecode.Items}), a struct as its
     * attributes, a map as its ordered entries, an interval as DuckDB's own text of it, a blob as its bytes
     * ({@link Blob}).
     */
    static @com.legend.base.Nullable Object object(Node n, int row) {
        DuckVector v = n.vector;
        if (!v.valid(row)) {
            return null;
        }
        DuckType t = n.type;
        return switch (t.id()) {
            case Duck.BOOLEAN -> v.getBoolean(row);
            case Duck.TINYINT -> v.getByte(row);
            case Duck.SMALLINT -> v.getShort(row);
            case Duck.INTEGER -> v.getInt(row);
            case Duck.BIGINT -> v.getLong(row);
            case Duck.UTINYINT -> (short) Byte.toUnsignedInt(v.getByte(row));
            case Duck.USMALLINT -> Short.toUnsignedInt(v.getShort(row));
            case Duck.UINTEGER -> Integer.toUnsignedLong(v.getInt(row));
            case Duck.UBIGINT -> unsigned(v.getLong(row));
            case Duck.HUGEINT_T -> BigInteger.valueOf(v.getUpper(row)).shiftLeft(64).add(unsigned(v.getLower(row)));
            case Duck.UHUGEINT -> unsigned(v.getUpper(row)).shiftLeft(64).add(unsigned(v.getLower(row)));
            case Duck.FLOAT -> v.getFloat(row);
            case Duck.DOUBLE -> v.getDouble(row);
            case Duck.DECIMAL_T -> decimal(v, t, row);
            case Duck.VARCHAR -> t.json() ? new JdbcDecode.JsonText(v.getString(row)) : v.getString(row);
            case Duck.DATE -> LocalDate.ofEpochDay(v.getInt(row));
            case Duck.TIME -> LocalTime.ofNanoOfDay(v.getLong(row) * 1_000L);
            case Duck.TIME_NS -> LocalTime.ofNanoOfDay(v.getLong(row));
            case Duck.BIGNUM -> bignum(v.getBytes(row));
            case Duck.TIMESTAMP -> micros(v.getLong(row));
            case Duck.TIMESTAMP_S -> LocalDateTime.ofEpochSecond(v.getLong(row), 0, ZoneOffset.UTC);
            case Duck.TIMESTAMP_MS -> nanos(Math.floorDiv(v.getLong(row), 1_000L),
                    Math.floorMod(v.getLong(row), 1_000L) * 1_000_000L);
            case Duck.TIMESTAMP_NS -> nanos(Math.floorDiv(v.getLong(row), 1_000_000_000L),
                    Math.floorMod(v.getLong(row), 1_000_000_000L));
            case Duck.TIMESTAMP_TZ -> OffsetDateTime.of(micros(v.getLong(row)), ZoneOffset.UTC);
            case Duck.TIME_TZ -> timeTz(v.getLong(row));
            case Duck.INTERVAL_T -> v.intervalText(row);
            case Duck.BLOB -> new Blob(v.getBytes(row));
            case Duck.UUID -> v.getUuid(row);
            case Duck.ENUM -> t.dictionary().get(switch (t.internal()) {
                case Duck.UTINYINT -> Byte.toUnsignedInt(v.getByte(row));
                case Duck.USMALLINT -> Short.toUnsignedInt(v.getShort(row));
                case Duck.UINTEGER -> v.getInt(row);
                default -> throw new IllegalStateException("DuckDB's ENUM is held as its type id " + t.internal()
                        + ", which is none of the three it holds one as");
            });
            case Duck.BIT -> bits(v.getBytes(row));
            case Duck.LIST -> {
                Node child = n.child();
                long offset = v.listOffset(row);
                int length = (int) v.listLength(row);
                List<Object> items = new ArrayList<>(length);
                for (int i = 0; i < length; i++) {
                    items.add(object(child, (int) (offset + i)));
                }
                yield new JdbcDecode.Items(items);
            }
            case Duck.ARRAY -> {
                Node child = n.child();
                int size = (int) t.size();
                List<Object> items = new ArrayList<>(size);
                for (int i = 0; i < size; i++) {
                    items.add(object(child, row * size + i));
                }
                yield new JdbcDecode.Items(items);
            }
            case Duck.STRUCT -> {
                List<Object> attributes = new ArrayList<>(t.fields().size());
                for (int i = 0; i < t.fields().size(); i++) {
                    attributes.add(object(n.field(i), row));
                }
                yield attributes.toArray();
            }
            case Duck.MAP -> {
                Node entries = n.child();
                Node keys = entries.field(0);
                Node values = entries.field(1);
                long offset = v.listOffset(row);
                int length = (int) v.listLength(row);
                Map<Object, Object> out = new LinkedHashMap<>();
                for (int i = 0; i < length; i++) {
                    out.put(object(keys, (int) (offset + i)), object(values, (int) (offset + i)));
                }
                yield out;
            }
            default -> throw new com.legend.error.NotImplementedException("DuckDB's " + t.sqlName() + " cell is not"
                    + " read: cast it in the SQL to a type the plan reads");
        };
    }

    /**
     * Row {@code row} of {@code n} as DuckDB's JDBC driver's {@code getString} answered it, null for SQL's null: the
     * text of the object it answered ({@link #object}), a timestamp's as {@link java.sql.Timestamp} wrote it, a
     * blob as DuckDB writes one as text ({@link Blob#text}). A list, an array, a struct, a map or a union is refused
     * by name: that driver wrote its own text for each, which a text slot never asks of DuckDB.
     */
    static @com.legend.base.Nullable String text(Node n, int row) {
        if (!n.vector.valid(row)) {
            return null;
        }
        return switch (n.type.id()) {
            case Duck.VARCHAR -> n.vector.getString(row);
            case Duck.TIMESTAMP, Duck.TIMESTAMP_S, Duck.TIMESTAMP_MS, Duck.TIMESTAMP_NS ->
                    java.sql.Timestamp.valueOf((LocalDateTime) java.util.Objects.requireNonNull(object(n, row)))
                            .toString();
            case Duck.LIST, Duck.ARRAY, Duck.STRUCT, Duck.MAP, Duck.UNION ->
                    throw new com.legend.error.NotImplementedException("DuckDB's " + n.type.sqlName() + " cell is"
                            + " not read as text: a text slot reads a scalar");
            default -> {
                Object o = object(n, row);
                yield o instanceof Blob b ? b.text() : o instanceof JdbcDecode.JsonText j ? j.text() : String.valueOf(o);
            }
        };
    }

    /** A blob's bytes, as no reader takes them: every slot refuses it but a text slot, which reads its text. */
    record Blob(byte[] bytes) {
        @Override
        public String toString() {
            return "BLOB of " + bytes.length + " bytes";
        }

        /** The blob as DuckDB writes one as text, which is what its JDBC driver's {@code getString} answered: a
         *  printable ASCII character but a backslash or a quote as itself, any other byte as {@code \xHH}
         *  ({@code JdbcDecodeDuckDbTest} holds it against the driver for every byte). */
        String text() {
            StringBuilder out = new StringBuilder(bytes.length);
            for (byte b : bytes) {
                // a backslash (0x5C), a single quote (0x27) and a double quote (0x22) are written as their bytes too
                if (b >= 32 && b <= 126 && b != 0x5C && b != 0x27 && b != 0x22) {
                    out.append((char) b);
                } else {
                    out.append("\\x").append(HEX.charAt((b >> 4) & 0xF)).append(HEX.charAt(b & 0xF));
                }
            }
            return out.toString();
        }

        private static final String HEX = "0123456789ABCDEF";
    }

    /** DuckDB's BIGNUM as the whole number it is, from the bytes its vector holds: three bytes of header (the first
     *  bit set for a number not negative, the rest the count of bytes that follow), then the magnitude's bytes, the
     *  most significant first; a negative number has every bit of both inverted (read from DuckDB 1.5.6's vectors,
     *  2026-12-15; {@code JdbcDecodeDuckDbTest} holds it against the driver's read). */
    private static BigInteger bignum(byte[] held) {
        if (held.length < 4) {
            throw new IllegalStateException("DuckDB's BIGNUM cell holds " + held.length + " bytes, fewer than its"
                    + " header and one byte of magnitude");
        }
        boolean negative = (held[0] & 0x80) == 0;
        byte[] magnitude = new byte[held.length - 3];
        for (int i = 0; i < magnitude.length; i++) {
            magnitude[i] = negative ? (byte) ~held[i + 3] : held[i + 3];
        }
        // (zero is held as a number not negative, so a negative sign never meets a magnitude of none)
        return new BigInteger(negative ? -1 : 1, magnitude);
    }

    /** The JDBC type a column of DuckDB's {@code type} reports as (DuckDB's JDBC driver's, 2.0.1): what the wire
     *  table reads ({@link WireTypes#sqlTypeOf}). */
    static int jdbcType(DuckType type) {
        return switch (type.id()) {
            case Duck.BOOLEAN -> java.sql.Types.BOOLEAN;
            case Duck.TINYINT -> java.sql.Types.TINYINT;
            case Duck.SMALLINT, Duck.UTINYINT -> java.sql.Types.SMALLINT;
            case Duck.INTEGER, Duck.USMALLINT -> java.sql.Types.INTEGER;
            case Duck.BIGINT, Duck.UINTEGER -> java.sql.Types.BIGINT;
            case Duck.FLOAT -> java.sql.Types.FLOAT;
            case Duck.DOUBLE -> java.sql.Types.DOUBLE;
            case Duck.DECIMAL_T -> java.sql.Types.DECIMAL;
            case Duck.VARCHAR -> type.json() ? java.sql.Types.OTHER : java.sql.Types.VARCHAR;
            case Duck.DATE -> java.sql.Types.DATE;
            case Duck.TIME -> java.sql.Types.TIME;
            case Duck.TIMESTAMP, Duck.TIMESTAMP_S, Duck.TIMESTAMP_MS, Duck.TIMESTAMP_NS -> java.sql.Types.TIMESTAMP;
            case Duck.TIMESTAMP_TZ -> java.sql.Types.TIMESTAMP_WITH_TIMEZONE;
            case Duck.TIME_TZ -> java.sql.Types.TIME_WITH_TIMEZONE;
            case Duck.BLOB -> java.sql.Types.BLOB;
            case Duck.LIST, Duck.ARRAY -> java.sql.Types.ARRAY;
            case Duck.STRUCT -> java.sql.Types.STRUCT;
            case Duck.BIT -> java.sql.Types.BIT;
            // the kinds that driver reported as OTHER, each by name: a kind this read does not know is refused, never
            // called OTHER (the audit of PR #316, 2026-12-15)
            case Duck.UBIGINT, Duck.HUGEINT_T, Duck.UHUGEINT, Duck.INTERVAL_T, Duck.ENUM, Duck.MAP, Duck.UUID,
                    Duck.UNION, Duck.BIGNUM, Duck.TIME_NS, Duck.GEOMETRY, Duck.VARIANT, Duck.TIMESTAMP_TZ_NS ->
                    java.sql.Types.OTHER;
            // DuckDB 2's all-NULL column, as its 2.0.1 driver reports it: a type no Pure type is named for, so a raw
            // grid's column of it is refused by name, as H2's NULL is (WireTypes.column); a plan's column of it is
            // read as the plan declares it, every cell null
            case Duck.SQLNULL -> java.sql.Types.OTHER;
            default -> throw new IllegalStateException("DuckDB's " + type.sqlName() + " (type id " + type.id()
                    + ") has no JDBC type named here: name it in DuckDbDecode.jdbcType");
        };
    }

    /** A column as it reports itself ({@link Statements.Reported}): its name, DuckDB's name for its type, the SQL
     *  vocabulary's type its JDBC type names, and nullable (DuckDB reports every column so). */
    static Statements.Reported reported(DuckResult.Column column) {
        DuckType t = column.type();
        return new Statements.Reported(column.name(), t.sqlName(),
                WireTypes.sqlTypeOf(jdbcType(t), t.id() == Duck.DECIMAL_T ? t.width() : 0, t.scale()), true);
    }

    private static LocalDateTime micros(long micros) {
        return nanos(Math.floorDiv(micros, 1_000_000L), Math.floorMod(micros, 1_000_000L) * 1_000L);
    }

    private static LocalDateTime nanos(long seconds, long nanos) {
        return LocalDateTime.ofEpochSecond(seconds, (int) nanos, ZoneOffset.UTC);
    }

    private static BigInteger unsigned(long bits) {
        BigInteger b = BigInteger.valueOf(bits & Long.MAX_VALUE);
        return bits < 0 ? b.setBit(63) : b;
    }

    /** A DECIMAL's value: its unscaled integer, stored at the width its precision takes, and its scale. */
    private static BigDecimal decimal(DuckVector v, DuckType t, int row) {
        return switch (t.internal()) {
            case Duck.SMALLINT -> BigDecimal.valueOf(v.getShort(row), t.scale());
            case Duck.INTEGER -> BigDecimal.valueOf(v.getInt(row), t.scale());
            case Duck.BIGINT -> BigDecimal.valueOf(v.getLong(row), t.scale());
            case Duck.HUGEINT_T -> new BigDecimal(BigInteger.valueOf(v.getUpper(row)).shiftLeft(64)
                    .add(unsigned(v.getLower(row))), t.scale());
            default -> throw new IllegalStateException("DuckDB's DECIMAL(" + t.width() + "," + t.scale()
                    + ") stored as type " + t.internal() + " is not read");
        };
    }

    /** A TIME WITH TIME ZONE: its microseconds of the day in the high 40 bits, and in the low 24 its offset, stored
     *  as 15:59:59 minus it (DuckDB's {@code dtime_tz_t}). */
    private static OffsetTime timeTz(long bits) {
        long micros = bits >>> 24;
        int offset = 57_599 - (int) (bits & 0xFF_FFFFL);
        return OffsetTime.of(LocalTime.ofNanoOfDay(micros * 1_000L), ZoneOffset.ofTotalSeconds(offset));
    }

    /** A BIT string's text: its first byte the count of padding bits before the first, the bits after it from the
     *  high bit down (DuckDB's {@code bitstring_t}). */
    private static String bits(byte[] bytes) {
        int padding = bytes[0];
        int count = (bytes.length - 1) * 8 - padding;
        StringBuilder out = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            int at = i + padding;
            out.append((bytes[1 + at / 8] >> (7 - at % 8) & 1) == 1 ? '1' : '0');
        }
        return out.toString();
    }
}
