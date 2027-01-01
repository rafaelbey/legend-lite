// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A mapping's {@code and}, {@code or}, {@code case} and {@code indexOf} take a value that may be null, as its other
 *  functions do. */
@ExtendWith(LaneFloor.class)
class NullableColumnInAMappingIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class c::R
            {
               id: Integer[1];
               both: Boolean[0..1];
               either: Boolean[0..1];
               three: Boolean[0..1];
               named: String[0..1];
               at: Integer[0..1];
               joined: Boolean[0..1];
               grouped: Boolean[0..1];
               asked: String[0..1];
            }
            ###Relational
            Database c::DB ( Table T ( ID INTEGER PRIMARY KEY, A BIT, B BIT, S VARCHAR(20) ) Join Next(T.ID = {target}.ID) )
            ###Mapping
            Mapping c::M
            (
               *c::R: Relational
               {
                  ~mainTable [c::DB]T
                  id: [c::DB]T.ID,
                  both: and([c::DB]T.A, [c::DB]T.B),
                  either: or([c::DB]T.A, equal([c::DB]T.S, 'xyz')),
                  three: or([c::DB]T.A, [c::DB]T.B, equal([c::DB]T.S, 'xyz')),
                  named: case(and([c::DB]T.A, [c::DB]T.B), 'yes', 'no'),
                  at: indexOf([c::DB]T.S, 'y'),
                  joined: and([c::DB]@Next | T.A, [c::DB]T.B),
                  grouped: or(group([c::DB]T.A), [c::DB]T.B),
                  asked: case([c::DB]T.A, 'yes', 'no')
               }
            )
            ###Connection
            RelationalDatabaseConnection c::C { store: c::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime c::RT { mappings: [ c::M ]; connections: [ c::DB: [ c: c::C ] ]; }
            """;

    @Test
    @DisplayName("a null is SQL's: unknown where the other operand does not decide")
    void nulls() {
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of("T", List.of(
                    List.of("1", "true", "true", "xyz"), Arrays.asList("2", null, "true", "xyz"),
                    Arrays.asList("3", null, "false", null), Arrays.asList("4", "false", null, "abc"))));
            assertEquals("[[true, true, true, yes, 2], [null, true, true, no, 2], [false, null, null, no, null],"
                            + " [false, false, null, no, 0]]",
                    Lean.run(MODEL, "|c::R.all()->sortBy(r|$r.id)->project(~[b: r|$r.both, e: r|$r.either,"
                            + " t: r|$r.three, n: r|$r.named, a: r|$r.at])", "c::RT", connection).rows().toString());
            assertEquals("[[true, true, yes], [null, true, no], [false, null, no], [false, null, no]]",
                    Lean.run(MODEL, "|c::R.all()->sortBy(r|$r.id)->project(~[j: r|$r.joined, g: r|$r.grouped,"
                            + " a: r|$r.asked])", "c::RT", connection).rows().toString());
        }
    }
}
