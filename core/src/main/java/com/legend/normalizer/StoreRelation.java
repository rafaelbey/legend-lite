// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.error.ModelException;
import com.legend.model.DatabaseDefinition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.compiler.spec.typed.TypedSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A table or a view as a mapping names it, found in its database. {@code named}: as it is written; {@code table}:
 * its canonical name. {@code view}: the view of the name, whose rows the name reads; {@code found}: the table of the
 * name. {@code missing}: what the model lacks where there is neither.
 */
record StoreRelation(LegacyMappingDefinition.TableReference named, String table,
        DatabaseDefinition.@Nullable ViewDefinition view, DatabaseDefinition.@Nullable TableDefinition found,
        @Nullable ModelException missing) {

    static StoreRelation of(LegacyMappingDefinition.TableReference named, ModelBuilder model) {
        String db = named.database();
        String table = MappingNormalizer.canonicalTable(named.table());
        Optional<DatabaseDefinition.ViewDefinition> view = model.findView(db, table);
        Optional<DatabaseDefinition.TableDefinition> found = model.findTableDefinition(db, named.table());
        return new StoreRelation(named, table, view.isPresent() ? view.get() : null,
                found.isPresent() ? found.get() : null, view.isPresent() || found.isPresent() ? null
                : model.findDatabase(db).isEmpty() ? MappingReferences.unknown("database", db)
                : MappingReferences.unknown("table", named.table()));
    }

    String db() {
        return named.database();
    }

    /** Whether this is what {@code table} names in {@code db}. */
    boolean is(String db, String table) {
        return named.table().equals(table) && named.database().equals(db);
    }

    /** Whether {@code a} and {@code b}, either of which may be none, are named alike. */
    static boolean alike(@Nullable StoreRelation a, @Nullable StoreRelation b) {
        return a == b || a != null && b != null && a.named.equals(b.named);
    }

    /** {@code column} of this relation, null where it has none of the name: a view's declared column is found case
     *  aside, as the frame reads a view's row. */
    DatabaseDefinition.@Nullable RelationColumn column(String column) {
        if (view == null) {
            return tableColumn(column);
        }
        for (DatabaseDefinition.ViewDefinition.ViewColumnMapping vc : view.columnMappings()) {
            if (vc.name().equalsIgnoreCase(column)) {
                return vc;
            }
        }
        return null;
    }

    /** {@code column} of the table of the name. */
    DatabaseDefinition.@Nullable ColumnDefinition tableColumn(String column) {
        if (found != null) {
            List<DatabaseDefinition.ColumnDefinition> columns = found.columns();
            for (int i = 0, n = columns.size(); i < n; i++) {   // by its index: asked for each column of each line
                DatabaseDefinition.ColumnDefinition cd = columns.get(i);
                if (cd.name().equals(column)) {
                    return cd;
                }
            }
        }
        return null;
    }

    /** Why this relation has no {@code column}: what the model lacks of the relation, else the column. */
    ModelException lacks(String column) {
        return missing != null ? missing : MappingReferences.unknown("column", column);
    }

    /** The names of its columns, in the order it declares them; the refusal of a relation the model lacks, raised. */
    List<String> columns() {
        if (missing != null) {
            throw missing;
        }
        List<String> names = new ArrayList<>();
        if (view != null) {
            for (DatabaseDefinition.ViewDefinition.ViewColumnMapping vc : view.columnMappings()) {
                names.add(vc.name());
            }
        } else if (found != null) {
            for (DatabaseDefinition.ColumnDefinition cd : found.columns()) {
                names.add(cd.name());
            }
        }
        return names;
    }

    /** The table's PRIMARY KEY columns, in declaration order; none for a view. */
    List<String> primaryKey() {
        List<String> key = new ArrayList<>();
        if (found != null) {
            for (DatabaseDefinition.ColumnDefinition cd : found.columns()) {
                if (cd.primaryKey()) {
                    key.add(cd.name());
                }
            }
        }
        return key;
    }

    /** Whether the table of the name has {@code column}, case ignored. */
    boolean tableHas(String column) {
        if (found != null) {
            for (DatabaseDefinition.ColumnDefinition cd : found.columns()) {
                if (cd.name().equalsIgnoreCase(column)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether its rows have {@code column}, case ignored; the refusal of a relation the model lacks, raised. */
    boolean has(String column) {
        if (missing != null) {
            throw missing;
        }
        return view != null ? column(column) != null : tableHas(column);
    }

    /** The platform kind {@code column} holds: a table's by its type, a view's as the view was lifted; null where
     *  nothing stored is behind the name. */
    @Nullable String kind(String column, LiftedViews views) {
        DatabaseDefinition.ColumnDefinition cd = tableColumn(column);
        if (cd != null) {
            return DeclaredCoercions.kind(cd.dataType());
        }
        if (view != null) {
            for (DatabaseDefinition.ViewDefinition.ViewColumnMapping vc : view.columnMappings()) {
                if (vc.name().equals(column)) {
                    return views.kind(vc);
                }
            }
        }
        return null;
    }

    /** Its rows: the view's, else the table's. */
    TypedSpec rows(BodyBuilder b, LiftedViews views) {
        return view != null ? views.rows(b, view) : b.table(db(), table);
    }
}
