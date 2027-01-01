// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.DataRef;
import com.legend.executionplan.PlannedSql;
import org.postgresql.PGConnection;
import org.postgresql.util.PGobject;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Postgres's driver hands a {@code json} or {@code jsonb} cell back as a {@link PGobject} whose value is the JSON
 * text (a struct, a map's entry, a variant); every other PGobject (an interval, a geometry) is not JSON and is left
 * to the decode's own arms. Found by channel B on Postgres (the plan path program's step 9, 2026-10-19): the typed
 * rows refused every instance, pair and map cell, "the driver's value, a org.postgresql.util.PGobject {...}, is not
 * of that kind". And its {@code COPY}, which takes a file's bytes after its statement.
 */
public final class PostgresCells implements DriverCells {

    @Override
    public @com.legend.base.Nullable String jsonText(Object cell) {
        if (cell instanceof PGobject p && ("jsonb".equals(p.getType()) || "json".equals(p.getType()))) {
            return p.getValue();
        }
        return null;
    }

    @Override
    public @com.legend.base.Nullable Copying copying(Connection c) throws SQLException {
        return c.isWrapperFor(PGConnection.class) ? new Copy(c.unwrap(PGConnection.class)) : null;
    }

    /** The driver's copy: where reading the bytes fails, the driver tells the server to give the copy up. */
    private record Copy(PGConnection c) implements Copying {
        /** Bytes sent at a time. */
        private static final int BUFFER = 1 << 16;

        @Override
        public void send(PlannedSql statement, DataRef file, InputStream bytes) throws SQLException, IOException {
            c.getCopyAPI().copyIn(statement.text(), bytes, BUFFER);
        }

        @Override
        public void cancel() throws SQLException {
            c.cancelQuery();
        }
    }
}
