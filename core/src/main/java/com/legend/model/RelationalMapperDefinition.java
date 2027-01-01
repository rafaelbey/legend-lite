package com.legend.model;

import java.util.List;
import java.util.Objects;

/**
 * A {@code RelationalMapper} of the {@code ###QueryPostProcessor} section: the schemas and tables a connection's
 * {@code relationalMapper} post-processor renames, each named by a pointer. Lite renames nothing yet (a query on a
 * connection that names a post-processor which maps its tables is refused, {@code Compiler.executesOn}); the model's
 * check holds legend-engine's rules of one ({@code ModelIntegrity}). legend-pure has no such element.
 *
 * @param databaseMappers each database mapper's schemas, in the order written
 * @param schemaMappers   each schema mapper's schema
 * @param tableMappers    each table mapper's table
 */
public record RelationalMapperDefinition(String qualifiedName, List<List<SchemaPointer>> databaseMappers,
        List<SchemaPointer> schemaMappers, List<TablePointer> tableMappers) implements PackageableElement {

    public RelationalMapperDefinition {
        Objects.requireNonNull(qualifiedName, "qualifiedName");
        databaseMappers = databaseMappers.stream().map(List::copyOf).toList();
        schemaMappers = List.copyOf(schemaMappers);
        tableMappers = List.copyOf(tableMappers);
    }

    /** A schema of a database: the database's path as written (legend-engine finds two mappers of one schema by the
     *  written text, so {@code DB.S} and {@code a::DB.S} are two under an import), the path it names (phase D), the
     *  schema. */
    public record SchemaPointer(String written, String database, String schema) {
        public SchemaPointer {
            Objects.requireNonNull(written, "written");
            Objects.requireNonNull(database, "database");
            Objects.requireNonNull(schema, "schema");
        }

        /** The key legend-engine finds two mappers of one schema by: {@code database.schema} as written. */
        public String key() {
            return written + "." + schema;
        }
    }

    /** A table of a schema of a database, as {@link SchemaPointer} names a schema. */
    public record TablePointer(String written, String database, String schema, String table) {
        public TablePointer {
            Objects.requireNonNull(written, "written");
            Objects.requireNonNull(database, "database");
            Objects.requireNonNull(schema, "schema");
            Objects.requireNonNull(table, "table");
        }

        /** The key legend-engine finds two mappers of one table by: {@code database.schema.table} as written. */
        public String key() {
            return written + "." + schema + "." + table;
        }
    }

    /** A relational mapper a connection's {@code relationalMapper} post-processor names: as written (legend-engine
     *  finds a mapper named twice by the written text) and the path it names (phase D). */
    public record Ref(String written, String path) {
        public Ref {
            Objects.requireNonNull(written, "written");
            Objects.requireNonNull(path, "path");
        }
    }

    /** This mapper with each pointer's database resolved by {@code resolve} (phase D). */
    public RelationalMapperDefinition withDatabases(java.util.function.UnaryOperator<String> resolve) {
        return new RelationalMapperDefinition(qualifiedName,
                databaseMappers.stream().map(m -> m.stream()
                        .map(p -> new SchemaPointer(p.written(), resolve.apply(p.written()), p.schema())).toList())
                        .toList(),
                schemaMappers.stream().map(p -> new SchemaPointer(p.written(), resolve.apply(p.written()), p.schema()))
                        .toList(),
                tableMappers.stream().map(p -> new TablePointer(p.written(), resolve.apply(p.written()), p.schema(),
                        p.table())).toList());
    }
}
