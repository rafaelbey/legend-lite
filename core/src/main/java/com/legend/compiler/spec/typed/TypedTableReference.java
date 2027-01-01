package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.List;

/**
 * A type-checked relational table reference (engine {@code TypedTableReference})
 * &mdash; the {@code #>{db.TABLE}#} source. Its {@link #info()} is a bare
 * {@link com.legend.compiler.element.type.Type.RelationType} carrying the table's
 * column schema at multiplicity {@code [1]} (one relation value), per the G-&alpha;
 * relation-representation discipline (PHASE_G_SPEC_COMPILER.md &sect;G-&alpha;): a
 * computed relation value is a row-struct, so downstream relation operators
 * ({@code filter}, {@code sort}, {@code rename}, &hellip;) read columns directly
 * off the type.
 *
 * @param store the resolved database FQN (e.g. {@code "store::PersonDatabase"})
 * @param table the physical table name (e.g. {@code "T_PERSON"})
 * @param info  the relation type ({@link com.legend.compiler.element.type.Type.RelationType}) at {@code [1]}
 * @param quotedColumns the columns the table's DDL declared QUOTED, by their
 *              (bare) names: the relation type names every column bare, and the
 *              lowering spells these delimited (a rendering fact, not identity)
 * @param call  the named relation is a TABULAR FUNCTION: the lowering reads it
 *              as a call ({@code FROM fn()}), not a table reference
 * @param storedTypes the columns' DECLARED store types, by bare name
 *              (StoreCompiler.declaredType): what the database holds, which the
 *              relation type -- the value as read -- does not say; the lowering
 *              stamps them on the scan (docs/STORE_TYPES_HOMEWORK_2026_10_02.md)
 * @param quotedTable  the table's name was declared QUOTED ({@code Table "Orders"}): the scan carries it as data
 *              ({@code com.legend.sql.NameQuoting}); {@code table} stays bare, the identity every lookup spells
 * @param quotedSchema the same for its schema's name
 * @param connectedStore the store whose connection the rows are read on: {@code store}, which declares the table, or
 *              the one the query's mapping substitutes for it ({@code include m[store->connectedStore]}; Pure's
 *              {@code Mapping.resolveStore}, which legend-engine asks for a query's connection and nothing else)
 * @param historyOf the dataset's table, named as {@code table} is, whose history this reads: the dataset's rows by the
 *              batch columns a history target keeps, or the record of its batches, which sits beside it; null for any
 *              other read. Only a history target holds what such a read names
 * @param incoming how this read shows the rows of the batches of its dataset that a materialized view has not read
 *              yet, or null for any other read
 * @param versions which of the versions its dataset keeps a class asked this read for, or null for a read no class
 *              asks so
 * @param in    the catalog beside the connection's own database that the table is kept in, or null
 */
public record TypedTableReference(String store, String table, ExprType info,
                                  boolean accessor, @com.legend.base.Nullable String frame,
                                  java.util.Set<String> quotedColumns, boolean call,
                                  java.util.Map<String, com.legend.sql.SqlDdl.ColumnType> storedTypes,
                                  boolean quotedTable, boolean quotedSchema, List<String> key,
                                  String connectedStore, @com.legend.base.Nullable String historyOf,
                                  @com.legend.base.Nullable Incoming incoming,
                                  @com.legend.base.Nullable Versions versions,
                                  com.legend.sql.NameQuoting.@com.legend.base.Nullable Catalog in)
        implements TypedSpec {
    /** How a read of the batches a materialized view has not read yet shows their rows: as they were appended, with the
     *  batch each came in and its time after the dataset's own columns; or as a plain read of the dataset shows rows. */
    public enum Incoming { APPENDED, MILESTONED }

    /** Which versions of its rows a class asks a dataset for: those no batch has closed; those of a date it is asked
     *  with, which its batches' times say; or every one, which is all the table holds. */
    public enum Versions { NOW, AT_A_DATE, EVERY }

    public TypedTableReference {
        // a table's own facts, and a reference's already frozen here, are kept: every reference to a table, and every
        // copy of one, took its own copy of the table's columns
        if (quotedColumns.getClass() != FROZEN_SET) {
            quotedColumns = java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(quotedColumns));
        }
        if (storedTypes.getClass() != FROZEN_MAP) {
            storedTypes = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(storedTypes));
        }
        key = List.copyOf(key);
    }

    private static final Class<?> FROZEN_SET =
            java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>()).getClass();
    private static final Class<?> FROZEN_MAP =
            java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>()).getClass();

    public TypedTableReference(String store, String table, ExprType info, boolean accessor,
            @com.legend.base.Nullable String frame, java.util.Set<String> quotedColumns, boolean call,
            java.util.Map<String, com.legend.sql.SqlDdl.ColumnType> storedTypes, boolean quotedTable,
            boolean quotedSchema, List<String> key, String connectedStore) {
        this(store, table, info, accessor, frame, quotedColumns, call, storedTypes, quotedTable, quotedSchema, key,
                connectedStore, null, null, null, null);
    }

    public TypedTableReference(String store, String table, ExprType info, boolean accessor,
            @com.legend.base.Nullable String frame, java.util.Set<String> quotedColumns, boolean call,
            java.util.Map<String, com.legend.sql.SqlDdl.ColumnType> storedTypes, boolean quotedTable,
            boolean quotedSchema, List<String> key, String connectedStore, @com.legend.base.Nullable String historyOf) {
        this(store, table, info, accessor, frame, quotedColumns, call, storedTypes, quotedTable, quotedSchema, key,
                connectedStore, historyOf, null, null, null);
    }

    /** {@code key}: the table's declared primary key, its columns in declaration order (none: no key declared) -- a
     *  fact of the store the lowering reads where a count of rows the key makes one is 1 (KeyedCounts, 2026-11-04). */
    public TypedTableReference(String store, String table, ExprType info, boolean accessor,
            @com.legend.base.Nullable String frame, java.util.Set<String> quotedColumns, boolean call,
            java.util.Map<String, com.legend.sql.SqlDdl.ColumnType> storedTypes, boolean quotedTable,
            boolean quotedSchema) {
        this(store, table, info, accessor, frame, quotedColumns, call, storedTypes, quotedTable, quotedSchema,
                List.of(), store);
    }

    public TypedTableReference(String store, String table, ExprType info, boolean accessor,
            @com.legend.base.Nullable String frame) {
        this(store, table, info, accessor, frame, java.util.Set.of(), false, java.util.Map.of(), false, false);
    }

    /** {@code frame}: the rows of this table identity are a PLANNED
     * frame's (a class-rooted let executed once as a CTE — lean ladder rung
     * 12): the lowering reads the CTE by name where the store table stood;
     * every mapping fact of the class (columns, filters, joins) applies to
     * those rows exactly as to the table's. */
    public TypedTableReference(String store, String table, ExprType info, boolean accessor) {
        this(store, table, info, accessor, null);
    }

    public TypedTableReference withFrame(String frame) {
        return new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call, storedTypes,
                quotedTable, quotedSchema, key, connectedStore, historyOf, incoming, versions, in);
    }

    /** The same table, its rows read on {@code other}'s connection. */
    public TypedTableReference onConnectionOf(String other) {
        return new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call, storedTypes,
                quotedTable, quotedSchema, key, other, historyOf, incoming, versions, in);
    }

    /** The same read of a table kept with no key: no two of its rows are known to differ by one. */
    public TypedTableReference withoutKey() {
        return key.isEmpty() ? this : new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call,
                storedTypes, quotedTable, quotedSchema, List.of(), connectedStore, historyOf, incoming, versions, in);
    }

    /** The same read, each column in the type {@code held} says its table holds it in: a table the model keeps none
     *  for, made by a plan that says its columns. */
    public TypedTableReference heldAs(java.util.Map<String, com.legend.sql.SqlDdl.ColumnType> held) {
        return new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call, held, quotedTable,
                quotedSchema, key, connectedStore, historyOf, incoming, versions, in);
    }

    /** This read, with the row {@code info} says, as one of the rows of the batches of its dataset that a
     *  materialized view has not read yet ({@link #incoming}): which batches those are is the refresh's to say, and no
     *  other plan reads one. */
    public TypedTableReference readingIncoming(ExprType info, Incoming shown) {
        return new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call, storedTypes,
                quotedTable, quotedSchema, key, connectedStore, historyOf, shown, versions, in);
    }

    /** This read as one of the history of {@code dataset}'s table ({@link #historyOf}). */
    public TypedTableReference readingHistoryOf(String dataset) {
        return new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call, storedTypes,
                quotedTable, quotedSchema, key, connectedStore, dataset, incoming, versions, in);
    }

    /** This read as one a class asks for {@code versions} of its dataset. */
    public TypedTableReference asking(Versions versions) {
        return new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call, storedTypes,
                quotedTable, quotedSchema, key, connectedStore, historyOf, incoming, versions, in);
    }

    /** This read of {@code table}, as its dataset's table or the record of its batches is named where {@code catalog}
     *  keeps it. */
    public TypedTableReference keptIn(com.legend.sql.NameQuoting.Catalog catalog, String table) {
        return new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call, storedTypes,
                quotedTable, quotedSchema, key, connectedStore, historyOf, incoming, versions, catalog);
    }

    /** Whether this reads a dataset's history for a date a class is asked with, {@code %latest} among them. */
    public boolean dated() {
        return versions == Versions.NOW || versions == Versions.AT_A_DATE;
    }

    /** {@code accessor}: the {@code #>{db.TABLE}#} relation-accessor
     * spelling (engine: columns typed as precisePrimitives from the
     * DDL) versus {@code tableReference(db, schema, table)} (the Table
     * value tableToTDS wraps — base pure types). */
    public TypedTableReference(String store, String table, ExprType info) {
        this(store, table, info, false);
    }

    /** The record's text, {@code connectedStore} in it only where another store stands for {@code store}, {@code
     *  historyOf} only where it reads history and {@code versions} only where a class asks for some: a call's id is
     *  made of its text ({@code PlanRows.scopeId}), and a query with none of them keeps its own. */
    @Override
    public String toString() {
        return "TypedTableReference[store=" + store + ", table=" + table + ", info=" + info + ", accessor=" + accessor
                + ", frame=" + frame + ", quotedColumns=" + quotedColumns + ", call=" + call + ", storedTypes="
                + storedTypes + ", quotedTable=" + quotedTable + ", quotedSchema=" + quotedSchema + ", key=" + key
                + (connectedStore.equals(store) ? "" : ", connectedStore=" + connectedStore)
                + (historyOf == null ? "" : ", historyOf=" + historyOf)
                + (incoming == null ? "" : ", incoming=" + incoming) + (versions == null ? "" : ", versions=" + versions)
                + (in == null ? "" : ", in=" + in) + "]";
    }

    @Override
    public List<TypedSpec> children() {
        return List.of();
    }

    @Override
    public TypedSpec withChildren(java.util.List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, 0, "TypedTableReference");
        return this;
    }
    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedTableReference(store, table, info, accessor, frame, quotedColumns, call, storedTypes,
                quotedTable, quotedSchema, key, connectedStore, historyOf, incoming, versions, in);
    }
}
