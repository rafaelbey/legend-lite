// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A derived property or a constraint over a class whose subclasses' sets make its objects reads what the sets it
 *  runs over map: a subtype's, the subtype's own. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class InheritanceSetsExpressionTest {

    private static final String MODEL = """
            ###Pure
            Class g::O { nid: String[1]; }
            Class g::R
            {
              k: String[1]; v: String[0..1]; o: g::O[0..1];
              rd() { $this.o.nid }: String[0..1];
              rv() { $this.v->isNotEmpty() }: Boolean[1];
            }
            Class g::X extends g::R { d() { $this.o.nid }: String[0..1]; }
            Class g::Y extends g::R { z: String[0..1]; }

            ###Relational
            Database g::DB
            (
              Table A (K VARCHAR(9) PRIMARY KEY, A VARCHAR(9), B VARCHAR(9))
              Table B (K VARCHAR(9) PRIMARY KEY, A VARCHAR(9), B VARCHAR(9))
              Table P (K VARCHAR(9) PRIMARY KEY)
              Join AP(A.K = P.K)
              Join BP(B.K = P.K)
            )

            ###Mapping
            Mapping g::M
            (
              *g::R: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }
              *g::X: Relational { ~mainTable [g::DB] A k: [g::DB] A.K, v: [g::DB] A.A, o: [g::DB] @AP }
              *g::Y: Relational { ~mainTable [g::DB] B k: [g::DB] B.K, z: [g::DB] B.B }
              *g::O: Relational { ~mainTable [g::DB] P nid: [g::DB] P.K }
            )

            ###Connection
            RelationalDatabaseConnection g::Conn { store: g::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime g::RT { mappings: [ g::M ]; connections: [ g::DB: [ c: g::Conn ] ]; }
            """;

    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "A", List.of(List.of("k1", "a1", "x"), Arrays.asList("k2", null, "x")),
            "B", List.of(List.of("k1", "y", "b1"), List.of("k3", "y", "b3")),
            "P", List.of(List.of("k1"), List.of("k4")));

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture s = Fixture.on(connection)) {
            s.seed(com.legend.Compiler.parseModel(MODEL).elements(), ROWS);
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    /** The objects of {@code tree} over {@code g::R}, each with its properties in their names' order, sorted. */
    private String objects(String model, String tree, boolean checked) {
        String json = Lean.run(model, "g::R.all()->graphFetch" + (checked ? "Checked" : "") + "(#{" + tree
                + "}#)->serialize(#{" + tree + "}#)", "g::RT", connection).json();
        List<String> out = new ArrayList<>();
        for (Object o : (List<?>) com.legend.sql.Json.parse(json)) {
            Map<?, ?> object = (Map<?, ?>) o;
            if (checked) {
                StringBuilder said = new StringBuilder().append(((Map<?, ?>) object.get("value")).get("k")).append(':');
                for (Object d : (List<?>) object.get("defects")) {
                    said.append(((Map<?, ?>) d).get("id"));
                }
                out.add(said.toString());
            } else {
                out.add(new TreeMap<Object, Object>(object).toString());
            }
        }
        Collections.sort(out);
        return String.join(" ", out);
    }

    private void leftOut(String model, String tree, boolean checked, String over, String property, String set) {
        String said = assertThrows(RuntimeException.class, () -> objects(model, tree, checked), tree).getMessage();
        assertTrue(said.contains("an expression over '" + over + "' reads '" + property + "', which its set '" + set
                + "' does not map"), tree + ": " + said);
    }

    private static String constrained(String constraint) {
        return MODEL.replace("Class g::R\n{", "Class g::R [ c: " + constraint + " ]\n{");
    }

    @Test
    @DisplayName("a subtype's derived property reads what the subtype's own set maps, as legend-engine does")
    void aSubtypesDerivedProperty() {
        assertEquals("{d()=k1, k=k1} {d()=null, k=k2} {k=k1} {k=k3}",
                objects(MODEL, "g::R{k,->subType(@g::X){d}}", false));
    }

    @Test
    @DisplayName("a subtype's derived property is refused where the subtype's own set leaves out what it reads")
    void aSubtypesDerivedPropertyOverWhatItsSetLeavesOut() {
        String model = MODEL.replace(", o: [g::DB] @AP }", " }")
                .replace("z: [g::DB] B.B }", "z: [g::DB] B.B, o: [g::DB] @BP }");
        leftOut(model, "g::R{k,->subType(@g::X){d}}", false, "g::X", "o", "g_X");
    }

    @Test
    @DisplayName("the class's own derived property and constraint are refused where a subclass's set leaves out what they read")
    void theClassesOwnExpressionOverWhatASubclassesSetLeavesOut() {
        leftOut(MODEL, "g::R{k,rd}", false, "g::R", "o", "g_Y");
        leftOut(MODEL, "g::R{k,rv}", false, "g::R", "v", "g_Y");
        leftOut(constrained("$this.v->isNotEmpty()"), "g::R{k}", true, "g::R", "v", "g_Y");
        leftOut(constrained("$this.o->isNotEmpty()"), "g::R{k}", true, "g::R", "o", "g_Y");
    }

    @Test
    @DisplayName("the class's own constraint over what every subclass's set maps is checked, as legend-engine does")
    void theClassesOwnConstraintOverWhatEverySetMaps() {
        assertEquals("k1: k1: k2:c k3:c", objects(constrained("$this.k == 'k1'"), "g::R{k}", true));
    }
}
