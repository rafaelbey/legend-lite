// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The normalizer on demand, step 2's fidelity (docs/records/normalizer-on-demand-2026-12-16/STEP2.md, step 3), on the
 * integration path: each model mapped, queried and answered. Its one row is the connection's declared test data, which
 * the plan loads when it acquires the session ({@link Lean#established}); the test writes nothing itself.
 *
 * <p>An extension-test host (OwnDialectCensusTest): its user-primitive model declares {@code Primitive}, legend-pure's
 * grammar, which legend-engine's model grammar refuses. Legend-engine's own core_relational Pure, which legend-pure
 * compiles, maps an INT column to such a property ({@code Interaction_ExtendedPrimitives.id : ExtendedString[1]},
 * relationalSetUp.pure:885).
 */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class MappingFidelityIntegrationTest {

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    /** The runtime, its connection's declared test data the one row of the table {@code T} both models declare. The
     *  text spells the platform's database, so the reference parser reads it whole; {@link #run} names the lane's. */
    private static final String RUNTIME = """

            ###Connection
            RelationalDatabaseConnection w::C
            {
              store: w::DB;
              type: DuckDB;
              specification: LocalH2 { testDataSetupCSV: 'default\\nT\\nID,S,D,U\\n1,12,2024-03-05,d\\n'; };
              auth: DefaultH2;
            }
            ###Runtime
            Runtime w::RT { mappings: [ w::M ]; connections: [ w::DB: [ environment: w::C ] ]; }
            """;

    /** {@code query} over {@code model} on the lane's database, the connection's test data loaded by the plan. */
    private Lean.Result run(String model, String query) {
        return Lean.established(model.replace("type: DuckDB;", "type: " + LaneFloor.backend().type() + ";"), query,
                "w::RT", connection);
    }

    @Test
    @DisplayName("a property of a user-declared primitive reads its column as the primitive's base does")
    void aUserDeclaredPrimitivesPropertyReadsAsItsBase() {
        // each declared primitive's property beside its base's, over the same column: the answers are the base's
        String model = """
                Primitive w::ExtendedString extends String
                Primitive w::Wide extends w::ExtendedString
                Primitive w::ExtInt extends Integer
                Primitive w::ExtDT extends DateTime
                Class w::I
                {
                  id: w::ExtendedString[1];
                  wide: w::Wide[1];
                  idText: String[1];
                  n: w::ExtInt[1];
                  nBase: Integer[1];
                  at: w::ExtDT[1];
                  atBase: DateTime[1];
                  next: w::ExtInt[1];
                  nextBase: Integer[1];
                }
                ###Relational
                Database w::DB ( Table T (ID INTEGER PRIMARY KEY, S VARCHAR(10), D DATE, U VARCHAR(10)) )
                ###Mapping
                Mapping w::M (
                  *w::I[i] : Relational
                  {
                    ~mainTable [w::DB] T
                    id: [w::DB] T.ID,
                    wide: [w::DB] T.ID,
                    idText: [w::DB] T.ID,
                    n: [w::DB] T.S,
                    nBase: [w::DB] T.S,
                    at: [w::DB] T.D,
                    atBase: [w::DB] T.D,
                    next: plus([w::DB] T.ID, 1),
                    nextBase: plus([w::DB] T.ID, 1)
                  }
                )
                """ + RUNTIME;
        var r = run(model, """
                |w::I.all()->project(~[id: x|$x.id, wide: x|$x.wide, idText: x|$x.idText, n: x|$x.n, nBase: x|$x.nBase,
                    at: x|$x.at, atBase: x|$x.atBase, next: x|$x.next, nextBase: x|$x.nextBase])
                """);
        assertEquals(1, r.rows().size(), r.text());
        List<Object> row = r.rows().get(0);
        // a String's: the INT column's text
        assertEquals("1", String.valueOf(row.get(0)));
        assertEquals("1", String.valueOf(row.get(1)));
        assertEquals("1", String.valueOf(row.get(2)));
        // an Integer's: the VARCHAR '12' read as the number 12, as the base's property reads it
        assertEquals(12L, ((Number) row.get(3)).longValue());
        assertEquals(12L, ((Number) row.get(4)).longValue());
        // a DateTime's over a DATE column: the day's midnight, as the base's property reads it
        assertEquals("2024-03-05T00:00:00.000000000", String.valueOf(row.get(5)));
        assertEquals("2024-03-05T00:00:00.000000000", String.valueOf(row.get(6)));
        // an expression's: the base's, 1 + 1
        assertEquals(2L, ((Number) row.get(7)).longValue());
        assertEquals(2L, ((Number) row.get(8)).longValue());
    }

    @Test
    @DisplayName("a platform enumeration of the prelude, mapped and queried, by its full name and by its bare one")
    void aPreludeEnumerationMappedAndQueried() {
        // the prelude's enumerations join the index only at phase F's gate; the record reads them from the prelude
        // (PR #333's first audit, M3: they were refused, where main and legend-engine compile them); the bare name
        // resolves through the platform's imports
        String model = """
                Class w::P
                {
                  name: String[1];
                  day: meta::pure::functions::date::DayOfWeek[0..1];
                  unit: meta::pure::functions::date::DurationUnit[0..1];
                }
                ###Relational
                Database w::DB ( Table T (ID INTEGER PRIMARY KEY, S VARCHAR(10), D DATE, U VARCHAR(10)) )
                ###Mapping
                Mapping w::M (
                  meta::pure::functions::date::DayOfWeek : EnumerationMapping DW { Monday: '12' }
                  DurationUnit : EnumerationMapping DU { DAYS: 'd' }
                  *w::P[p] : Relational
                  {
                    ~mainTable [w::DB] T
                    name: [w::DB] T.S,
                    day: EnumerationMapping DW: [w::DB] T.S,
                    unit: EnumerationMapping DU: [w::DB] T.U
                  }
                )
                """ + RUNTIME;
        var r = run(model, "|w::P.all()->project(~[d: x|$x.day, u: x|$x.unit])");
        assertEquals(List.of(List.of("Monday", "DAYS")), r.rows());
    }
}
