package com.legend.model;

import java.util.List;
import java.util.Objects;

/**
 * A parsed Pure {@code Database} declaration &mdash; the relational store.
 *
 * <p>Pure syntax:
 * <pre>
 *   Database package::DatabaseName
 *   (
 *     include other::Database
 *     Schema S ( Table T ( COL TYPE PRIMARY KEY, ... ) View V ( ... ) )
 *     Table T ( COL TYPE NOT NULL, ... )
 *     View V ( ~filter F ~groupBy(...) ~distinct  col: expr PRIMARY KEY, ... )
 *     Join JoinName(T1.A = T2.A and T1.B = T2.B)
 *     Filter F(T.col = 'x')
 *     MultiGrainFilter MGF(...)
 *   )
 * </pre>
 *
 * <p>Mirrors engine's {@code com.gs.legend.model.def.DatabaseDefinition}
 * minus {@code simpleName()} / {@code packagePath()} / convenience finders
 * (drop-for-clarity policy &mdash; see {@link PackageableElement}).
 *
 * <h2>View filter encoding</h2>
 * {@link ViewDefinition#filter()} is a sealed {@link FilterMapping} carrying
 * the parsed shape of the view's {@code ~filter ...} clause. See that type
 * for the rationale; the short version is that the four legal grammar forms
 * collapse onto two sealed pairs ({@link FilterPointer.Local} vs
 * {@link FilterPointer.Cross}; {@link FilterMapping.Direct} vs
 * {@link FilterMapping.JoinMediated}) so every consumer dispatches via
 * pattern match instead of inspecting nullable fields.
 */
public record DatabaseDefinition(
        String qualifiedName,
        List<String> includes,
        List<SchemaDefinition> schemas,
        List<TableDefinition> tables,
        List<ViewDefinition> views,
        List<TableDefinition> tabularFunctions,
        List<JoinDefinition> joins,
        List<FilterDefinition> filters,
        List<FilterDefinition> multiGrainFilters,
        List<StoreAnnotation> annotations) implements PackageableElement {

    /** A database whose store elements carry no stereotype or tagged value. */
    public DatabaseDefinition(String qualifiedName, List<String> includes, List<SchemaDefinition> schemas,
            List<TableDefinition> tables, List<ViewDefinition> views, List<TableDefinition> tabularFunctions,
            List<JoinDefinition> joins, List<FilterDefinition> filters, List<FilterDefinition> multiGrainFilters) {
        this(qualifiedName, includes, schemas, tables, views, tabularFunctions, joins, filters, multiGrainFilters,
                List.of());
    }

    /** The stereotypes and tagged values written on a database's elements, as legend-engine reads them when it
     *  compiles the database (RelationalCompilerExtension and HelperRelationalBuilder at the pin): the database's
     *  stereotypes (not its tagged values), each schema's, each table's and each of its columns' (the first column of
     *  a name; a later one is dropped with a warning), each view's; never a tabular function's, a join's or a
     *  filter's. In that order, an element written with none left out. Lite reads them for the model's check alone. */
    public record StoreAnnotation(Site site, String name, List<StereotypeApplication> stereotypes,
            List<TaggedValue> taggedValues) {
        public StoreAnnotation {
            Objects.requireNonNull(site, "site");
            Objects.requireNonNull(name, "name");
            stereotypes = List.copyOf(stereotypes);
            taggedValues = List.copyOf(taggedValues);
        }

        /** What a store annotation is written on. */
        public enum Site { DATABASE, SCHEMA, TABLE, COLUMN, VIEW }
    }

    public DatabaseDefinition {
        Objects.requireNonNull(qualifiedName, "Qualified name cannot be null");
        includes          = includes          == null ? List.of() : List.copyOf(includes);
        schemas           = schemas           == null ? List.of() : List.copyOf(schemas);
        tables            = tables            == null ? List.of() : List.copyOf(tables);
        views             = views             == null ? List.of() : List.copyOf(views);
        tabularFunctions  = tabularFunctions  == null ? List.of() : List.copyOf(tabularFunctions);
        joins             = joins             == null ? List.of() : List.copyOf(joins);
        filters           = filters           == null ? List.of() : List.copyOf(filters);
        multiGrainFilters = multiGrainFilters == null ? List.of() : List.copyOf(multiGrainFilters);
        annotations       = annotations       == null ? List.of() : List.copyOf(annotations);
    }

    /** The tables of the synthetic {@code default} schema. The flat
     * {@link #tables()} list is the BARE-NAME lookup mirror of EVERY
     * schema's tables (FromProtocol), and {@link #schemas()} holds the
     * named ones — so a default-schema table is a flat entry no named
     * schema owns, by IDENTITY (two schemas may declare same-named, even
     * value-equal, tables). Every walk that pairs a table with its schema
     * reads here; pairing the flat list with "default" registered each
     * named-schema table twice (metamodel duplicate-key witness
     * 2026-09-16: DB2's E.AltID_View and ViewSchema.AltID_View collapsed
     * onto one "default" id). */
    public List<TableDefinition> defaultSchemaTables() {
        java.util.Set<Object> owned = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (SchemaDefinition s : schemas) {
            owned.addAll(s.tables());
        }
        List<TableDefinition> out = new java.util.ArrayList<>();
        for (TableDefinition t : tables) {
            if (!owned.contains(t)) {
                out.add(t);
            }
        }
        return List.copyOf(out);
    }

    /** The views of the synthetic {@code default} schema — see
     * {@link #defaultSchemaTables()}. */
    public List<ViewDefinition> defaultSchemaViews() {
        java.util.Set<Object> owned = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (SchemaDefinition s : schemas) {
            owned.addAll(s.views());
        }
        List<ViewDefinition> out = new java.util.ArrayList<>();
        for (ViewDefinition v : views) {
            if (!owned.contains(v)) {
                out.add(v);
            }
        }
        return List.copyOf(out);
    }

    /** The tabular functions declared outside every schema block (the "default" schema's), as
     *  {@link #defaultSchemaTables()} reads its tables. */
    public List<TableDefinition> defaultSchemaFunctions() {
        java.util.Set<Object> owned = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (SchemaDefinition s : schemas) {
            owned.addAll(s.tabularFunctions());
        }
        List<TableDefinition> out = new java.util.ArrayList<>();
        for (TableDefinition f : tabularFunctions) {
            if (!owned.contains(f)) {
                out.add(f);
            }
        }
        return List.copyOf(out);
    }

    /** Whether this database declares a schema {@code schema} itself: a schema block of that name, or "default" where
     *  it declares a relation outside every schema block (legend-engine's parser makes the default schema only then,
     *  RelationalParseTreeWalker at the pin). */
    public boolean declaresSchema(String schema) {
        for (SchemaDefinition s : schemas) {
            if (s.name().equals(schema)) {
                return true;
            }
        }
        return "default".equals(schema) && !(defaultSchemaTables().isEmpty() && defaultSchemaViews().isEmpty()
                && defaultSchemaFunctions().isEmpty());
    }

    /** A named schema containing tables and views. */
    public record SchemaDefinition(
            String name,
            List<TableDefinition> tables,
            List<ViewDefinition> views,
            List<TableDefinition> tabularFunctions) {
        public SchemaDefinition {
            Objects.requireNonNull(name, "Schema name cannot be null");
            tables = tables == null ? List.of() : List.copyOf(tables);
            views  = views  == null ? List.of() : List.copyOf(views);
            tabularFunctions = tabularFunctions == null ? List.of() : List.copyOf(tabularFunctions);
        }
    }

    /** A table with ordered column declarations &mdash; or a TABULAR FUNCTION
     *  ({@code function}): a named relation that is a CALL, with declared
     *  columns and no arguments (upstream {@code TabularFunction extends
     *  NamedRelation} beside {@code Table}; its grammar declares columns only).
     *  Looked up like a table; kept out of {@link DatabaseDefinition#tables()},
     *  so nothing that walks tables (DDL, seeds) mistakes it for one.
     *  {@code quoted} and {@code schemaQuoted}: the store declared the table's
     *  name, and the name of the schema it is in, QUOTED ({@code Schema "Sales"
     *  ( Table "Orders" ... )}) -- a spelling the SQL keeps, as a quoted column's
     *  ({@link ColumnDefinition#quoted}); {@code name} stays bare, the identity
     *  every lookup spells. */
    public record TableDefinition(String name, List<ColumnDefinition> columns,
            @com.legend.base.Nullable Milestoning milestoning, boolean function, boolean quoted,
            boolean schemaQuoted) {

        /** A table without a milestoning block. */
        public TableDefinition(String name, List<ColumnDefinition> columns) {
            this(name, columns, null, false, false, false);
        }

        /** A table whose names were declared bare. */
        public TableDefinition(String name, List<ColumnDefinition> columns,
                @com.legend.base.Nullable Milestoning milestoning, boolean function) {
            this(name, columns, milestoning, function, false, false);
        }

        public TableDefinition {
            Objects.requireNonNull(name, "Table name cannot be null");
            Objects.requireNonNull(columns, "Columns cannot be null");
            columns = List.copyOf(columns);
        }

        /**
         * The table's {@code milestoning(...)} block &mdash; per-dimension
         * temporal declarations mirroring the engine's
         * {@code BusinessMilestoning} / {@code ProcessingMilestoning} /
         * {@code TemporalSnapshotMilestoning}. Either dimension may be
         * absent; each carries its own inclusivity flag and (optional)
         * declared infinity date — the engine REQUIRES the latter for
         * {@code %latest} fetches (milestoning.pure getInfinityDate assert),
         * so it must be captured, never defaulted.
         *
         * @param columns every column the clauses name, in the order written (a clause's own: from then thru, in
         *                then out, a snapshot's date). The table must declare each, and both upstream compilers
         *                check them in this order; the two slots alone lose it, and lose a dimension written twice.
         *                The check that the table declares each reads these; what plans a temporal query, and
         *                lite's date rule on it, read the two slots, which hold a dimension's last clause
         */
        public record Milestoning(@com.legend.base.Nullable Business business,
                @com.legend.base.Nullable Processing processing, @com.legend.base.Nullable Batches batches,
                List<String> columns) {

            public Milestoning {
                columns = List.copyOf(columns);
            }

            /** What a table of a {@code Database} declares, whose processing dates are times. */
            public Milestoning(@com.legend.base.Nullable Business business,
                    @com.legend.base.Nullable Processing processing, List<String> columns) {
                this(business, processing, null, columns);
            }

            /** The processing dates of a table an ingest makes: not times but the numbers of its batches, the one a row
             *  came {@code in} with and the last it stood at. When a batch was, its record says. */
            public record Batches(String in, String out) {
            }

            /** {@code business(BUS_FROM=.., BUS_THRU=.. [,THRU_IS_INCLUSIVE=..][,INFINITY_DATE=..])} or {@code business(BUS_SNAPSHOT_DATE=..)}. */
            public record Business(@com.legend.base.Nullable String from, @com.legend.base.Nullable String thru,
                    boolean thruIsInclusive, @com.legend.base.Nullable String snapshotDate,
                    @com.legend.base.Nullable String infinityDate) {
            }

            /** {@code processing(PROCESSING_IN=.., PROCESSING_OUT=.. [,OUT_IS_INCLUSIVE=..][,INFINITY_DATE=..])} or {@code processing(PROCESSING_SNAPSHOT_DATE=..)}. */
            public record Processing(@com.legend.base.Nullable String in, @com.legend.base.Nullable String out,
                    boolean outIsInclusive, @com.legend.base.Nullable String snapshotDate,
                    @com.legend.base.Nullable String infinityDate) {
            }
        }
    }

    /**
     * A column declaration.
     *
     * @param name       column name as written (post-quote-strip)
     * @param dataType   canonical {@link RelationalDataType} parsed from the SQL
     *                   type spec &mdash; one of the closed variants
     *                   (e.g. {@link RelationalDataType.Integer_},
     *                   {@link RelationalDataType.Varchar}, {@link RelationalDataType.Decimal}).
     *                   Unknown spellings throw at parse time per AGENTS.md
     *                   invariant 4 (no fallbacks).
     * @param primaryKey {@code true} if {@code PRIMARY KEY} appeared
     * @param notNull    {@code true} if {@code NOT NULL} appeared
     *                   (implied by {@code PRIMARY KEY} in engine; we
     *                   preserve the same semantics)
     */
    public record ColumnDefinition(String name, RelationalDataType dataType, boolean primaryKey, boolean notNull,
                                   boolean quoted) implements RelationColumn {
        public ColumnDefinition {
            Objects.requireNonNull(name, "Column name cannot be null");
            Objects.requireNonNull(dataType, "Data type cannot be null");
        }

        /** Unquoted-declaration compatibility constructor. */
        public ColumnDefinition(String name, RelationalDataType dataType,
                boolean primaryKey, boolean notNull) {
            this(name, dataType, primaryKey, notNull, false);
        }
    }

    /**
     * A view definition &mdash; a named relational expression usable like
     * a table in mappings.
     *
     * @param name           view name
     * @param filter         parsed {@code ~filter ...} clause, or {@code null}
     *                       when no {@code ~filter} was written. When
     *                       present, the sealed {@link FilterMapping}
     *                       distinguishes direct vs join-mediated forms.
     * @param groupByColumns optional {@code ~groupBy} expressions
     * @param distinct       whether {@code ~distinct} was written
     * @param columnMappings the view's projected columns in declaration order: the first mapping of each name,
     *                       which is the one legend-engine reads where a name is mapped twice (its lookup of a
     *                       view's column takes the first of that name)
     * @param repeated       the mappings of a name the view had already mapped, in the order written: read by
     *                       nothing that reads the view's rows, and kept for what checks the view as written (its
     *                       names; legend-pure's rule that a view maps a name once, its edition's and lite's)
     */
    public record ViewDefinition(
            String name,
            @com.legend.base.Nullable FilterMapping filter,
            List<RelationalOperation> groupByColumns,
            boolean distinct,
            List<ViewColumnMapping> columnMappings,
            List<ViewColumnMapping> repeated) {
        public ViewDefinition {
            Objects.requireNonNull(name, "View name cannot be null");
            // filter intentionally nullable: absence of any ~filter clause
            // is a meaningful state (most views don't have one).
            groupByColumns = groupByColumns == null ? List.of() : List.copyOf(groupByColumns);
            columnMappings = columnMappings == null ? List.of() : List.copyOf(columnMappings);
            repeated = List.copyOf(repeated);
        }

        /**
         * One projected column of a view.
         *
         * @param name        column name
         * @param targetSetId optional {@code [id]} bracket marker; {@code null} if absent
         * @param expression  the value expression
         * @param primaryKey  whether trailing {@code PRIMARY KEY} marker was written
         */
        public record ViewColumnMapping(
                String name,
                @com.legend.base.Nullable String targetSetId,
                RelationalOperation expression,
                boolean primaryKey) implements RelationColumn {
            public ViewColumnMapping {
                Objects.requireNonNull(name, "Column name cannot be null");
                Objects.requireNonNull(expression, "Expression cannot be null");
            }
        }
    }

    /** A column of a relation a mapping's line reads: a table's, or a view's projected one. */
    public sealed interface RelationColumn permits ColumnDefinition, ViewDefinition.ViewColumnMapping {
        String name();
    }

    /**
     * A named join definition. The {@code operation} is the full relational
     * expression tree forming the join condition.
     */
    public record JoinDefinition(String name, RelationalOperation operation) {
        public JoinDefinition {
            Objects.requireNonNull(name, "Join name cannot be null");
            Objects.requireNonNull(operation, "Operation cannot be null");
        }
    }

    /**
     * A named filter definition. Also used to model {@code MultiGrainFilter}
     * since the shapes are structurally identical.
     */
    public record FilterDefinition(String name, RelationalOperation condition) {
        public FilterDefinition {
            Objects.requireNonNull(name, "Filter name cannot be null");
            Objects.requireNonNull(condition, "Condition cannot be null");
        }
    }
}
