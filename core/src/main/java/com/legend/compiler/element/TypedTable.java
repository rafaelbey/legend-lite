package com.legend.compiler.element;

import com.legend.compiler.element.type.Type;
import com.legend.sql.SqlDdl;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A table of a database as a reference to it is typed, made once a table ({@link ModelContext#findTable}): the type
 * of its rows, and the facts of its declaration that a reference carries to the SQL.
 *
 * @param rows          its columns in declaration order, as Pure types: {@code [1]} where {@code NOT NULL} or
 *                      {@code PRIMARY KEY}, else {@code [0..1]}
 * @param quotedColumns the columns declared quoted, in declaration order
 * @param storedTypes   each column's declared store type, in declaration order: what the database holds, which the
 *                      row type (the value as read) does not say
 * @param function      a tabular function, read as a call
 * @param quoted        its name declared quoted
 * @param schemaQuoted  its schema's name declared quoted
 * @param key           its declared primary key, in declaration order
 */
public record TypedTable(Type.RelationType rows, Set<String> quotedColumns, Map<String, SqlDdl.ColumnType> storedTypes,
        boolean function, boolean quoted, boolean schemaQuoted, List<String> key) {
}
