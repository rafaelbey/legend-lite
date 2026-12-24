// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.SqlDdl.ColumnType;

/**
 * THE SQL LAYER'S SHADOW OF main's {@code DdlSpelling} (stage S, 2026-12-23: the SQL generation gate, the
 * coordinator's call 1). main's {@code setup.Ddl} writes a store's engine-text DDL with {@link #engineText}, so with
 * the layer swapped and no shadow of this class, main's Java spelled type text on the swapped path. Every public
 * member main's class has is here, each answered by the Rust library (rust/lite-dialect src/ddl_spelling.rs; the
 * seam's {@code ddlSpelling.engineText} and {@code ddlSpelling.unspelled}).
 */
public final class DdlSpelling {

    private DdlSpelling() {
    }

    /** A sized declared type as the store wrote it: {@code VARCHAR(20)}. */
    public static String sized(ColumnType.Sized z) {
        return RustDialects.provider().engineText(z);
    }

    /** A scaled declared type as the store wrote it: {@code DECIMAL(10, 2)}. */
    public static String scaled(ColumnType.Scaled c) {
        return RustDialects.provider().engineText(c);
    }

    /** A declared column type no DDL can create (Other, Distinct, Array, Object where a database has none). */
    public static IllegalStateException unspelled(ColumnType.Kind kind) {
        return new IllegalStateException(RustDialects.provider().unspelledMessage(kind));
    }

    /** THE engine {@code dataTypeToSqlText} spelling: the library's table; a plain Distinct, Array or Object refused
     *  as main's is ({@link IllegalStateException}, the seam's refusal rethrown). */
    public static String engineText(ColumnType t) {
        return RustDialects.provider().engineText(t);
    }
}
