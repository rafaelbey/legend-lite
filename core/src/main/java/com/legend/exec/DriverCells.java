// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.DataRef;
import com.legend.executionplan.PlannedSql;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * A JDBC driver's own cell types, joined through {@code ServiceLoader} (as DuckDB's bulk load was until A2): core compiles
 * against no driver, so what only a driver's classes can recognise lives beside that driver and is found at run
 * time (C3c, docs/PLAN_EXECUTION_SPLIT_AND_DATABASE_OWNER_2026_10_03.md). A driver with no such types registers
 * nothing. The one call of a driver's that JDBC has none for is here too: a file's bytes sent to its database's own
 * reader ({@link Copying}).
 */
public interface DriverCells {

    /** {@code cell} as JSON text when it is this driver's own JSON node object, else null. */
    @com.legend.base.Nullable String jsonText(Object cell);

    /** This driver's sending of a file's bytes on {@code c}, else null: another driver's connection, or a database that
     *  reads none from its session. */
    default @com.legend.base.Nullable Copying copying(Connection c) throws SQLException {
        return null;
    }

    /** A plan's statement and the bytes after it, sent on one connection. */
    interface Copying {
        /** {@code statement}, then {@code file}'s {@code bytes} to their end; a failure of either leaves nothing of
         *  them. Where the database would read one of the file's lines as another, the file is refused by name. */
        void send(PlannedSql statement, DataRef file, InputStream bytes) throws SQLException, IOException;

        /** What {@link #send} left to go by itself is there, or will not be; asked again, nothing is left of it. */
        default void ended() throws SQLException, IOException {
        }

        /** The driver signalled to stop, from another thread. */
        void cancel() throws SQLException, IOException;
    }

    /** {@code c}'s own driver's {@link #copying}; refused by name where no joined driver has one for it. */
    static Copying copyingOn(Connection c) throws SQLException {
        for (DriverCells d : JOINED) {
            Copying copying = d.copying(c);
            if (copying != null) {
                return copying;
            }
        }
        throw new com.legend.error.NotImplementedException("a file's bytes sent to a session whose database reads none"
                + " from it");
    }

    /** The drivers' cell readers joined to this JVM, found once (the plan path program's step 7, 2026-10-18: the
     *  typed seam reads a JSON cell beside its driver as the legacy executor did). */
    List<DriverCells> JOINED = java.util.stream.StreamSupport.stream(
            java.util.ServiceLoader.load(DriverCells.class).spliterator(), false).toList();

    /** {@code cell} as JSON text when it is some joined driver's own JSON node object, else null. */
    static @com.legend.base.Nullable String jsonTextOf(Object cell) {
        for (DriverCells d : JOINED) {
            String s = d.jsonText(cell);
            if (s != null) {
                return s;
            }
        }
        return null;
    }
}
