// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.testing.EdgeDoors;
import com.legend.testing.Lean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@code bitShiftLeft} at legend-engine's door: the database's own shift, with no bound of Pure's checked. */
class EngineShiftTest {

    private static final String MODEL = """
            ###Relational
            Database s::DB ( Table T ( ID INTEGER PRIMARY KEY ) )
            ###Connection
            RelationalDatabaseConnection s::Conn { store: s::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime s::RT { mappings: []; connections: [ s::DB: [ c1: s::Conn ] ]; }
            """;

    private static String shifted(String rows) {
        return Lean.runAt(MODEL, "|#TDS\nk, v, n\n" + rows + "#->sort(ascending(~k))"
                + "->project(~[r: x|$x.v->toOne()->bitShiftLeft($x.n->toOne())])->from(s::RT)", "s::RT",
                com.legend.testbackend.TestBackends.platform(), EdgeDoors.ENGINE).rows().toString();
    }

    @Test
    @DisplayName("answers a negative number's shift, and of 0 it is 0 past 62 bits; of any other number that raises")
    void shifts() {
        assertEquals("[[0], [-12], [12], [-4611686018427387904]]",
                shifted("1, 0, 70\n2, -3, 2\n3, 3, 2\n4, -1, 62\n"));
        assertThrows(com.legend.error.DataError.class, () -> shifted("1, 3, 70\n"));
        assertThrows(com.legend.error.DataError.class, () -> shifted("1, -3, 70\n"));
    }
}
