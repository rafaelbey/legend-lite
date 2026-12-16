// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;

import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * COMPILER_SHORTCUT_AUDIT_2026_08_21 §5 — the null-drop lives in the
 * LOWERER, not at egress. Pure's rule "a collection holds no empties"
 * means an optional-property collection read ({@code P.all().nick} over
 * a NULL-holding column) is the null-free collection IN SQL, so every
 * operation the compiler lowers into SQL ({@code size}, {@code at},
 * {@code indexOf}, {@code toOne}) sees the same collection the user
 * sees. Before this slice the rule was one Java line at egress
 * (Executor {@code if (v != null)}) and the SQL collection had three
 * more elements than the pure one: {@code size()} said 2 while
 * {@code toOne()} raised "size 3" in the same query.
 */
class OptionalCollectionNullDropTest {

    private static final String MODEL = """
            Class m::P { id: Integer[1]; nick: String[0..1]; }
            ###Relational
            Database s::DB ( Table P (ID INTEGER, NICK VARCHAR(50)) )
            ###Mapping
            Mapping m::M ( *m::P: Relational { ~mainTable [s::DB] P
                id: P.ID, nick: P.NICK } )
            ###Connection
            RelationalDatabaseConnection s::DBDuckDB { store: s::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime m::RT { mappings: [m::M]; connections: [ s::DB: [ c0: s::DBDuckDB ] ]; }
            """;

    private static Sessions.Session conn;

    @BeforeAll
    static void setUp() {
        conn = TestBackends.platform().openSession();
        try (Fixture st = Fixture.on(conn)) {
            st.execute("CREATE TABLE P (ID INTEGER, NICK VARCHAR)");
            st.execute("INSERT INTO P VALUES (1,NULL),(2,'Al'),(3,'Cee')");
        }
    }

    @AfterAll
    static void tearDown() {
        conn.close();
    }

    private static Object run(String query) {
        Lean.Result r = Lean.run(MODEL, query, "m::RT", conn);
        return r.value();
    }

    /** {@code query}'s size error at the edge, in its formatter's words after the run (stage B's B1, 2026-11-20): a
     *  size only the database counted prints {@code <computed>} (D1, register S389; until B1 the edge's SQL wrote the
     *  size the database counted, the D part 1 audit's S5, 2026-11-15). */
    private static void edgeSize(String query) {
        var ex = assertThrows(Exception.class, () -> Lean.runAt(MODEL, query, "m::RT", conn,com.legend.testing.EdgeDoors.PURE));
        String words = com.legend.edge.PureMessages.compile(ex);
        assertTrue(words.contains("Cannot cast a collection of size " + com.legend.result.RaiseWords.COMPUTED + " to"),
                "expected pure's cast error at the edge, got: " + words);
    }

    @Test
    @DisplayName("the collection itself: [Al, Cee] — no empties")
    void collectionHoldsNoEmpties() {
        assertEquals(List.of("Al", "Cee"),
                ((List<?>) run("{| m::P.all().nick->sort();}")));
    }

    @Test
    @DisplayName("size() agrees with the collection: 2")
    void sizeSeesTheDroppedNull() {
        assertEquals(2L,
                ((Number) run("{| m::P.all().nick->size();}")).longValue());
    }

    @Test
    @DisplayName("at(0)/at(1) index the null-free collection")
    void atIndexesNullFree() {
        assertEquals("Al", run("{| m::P.all().nick->sort()->at(0);}"));
        assertEquals("Cee", run("{| m::P.all().nick->sort()->at(1);}"));
    }

    @Test
    @DisplayName("indexOf works over the null-free collection")
    void indexOfNullFree() {
        assertEquals(1L, ((Number)
                run("{| m::P.all().nick->sort()->indexOf('Cee');}"))
                .longValue());
    }

    @Test
    @DisplayName("toOne() counts the pure collection: size 2, not 3")
    void toOneCountsPureCollection() {
        var ex = assertThrows(Exception.class,
                () -> run("{| m::P.all().nick->toOne();}"));
        assertTrue(ex.getMessage().contains("Cannot cast a collection of size"),
                "expected pure's size-2 cast error, got: " + ex.getMessage());
        edgeSize("{| m::P.all().nick->toOne();}");
    }

    @Test
    @DisplayName("relation lane: map over a nullable column is the null-free collection")
    void relationLaneMapDropsEmpties() {
        assertEquals(List.of("Al", "Cee"),
                ((List<?>) run("{| #>{s::DB.P}#->map(r|$r.NICK)->sort();}")));
        assertEquals(2L, ((Number)
                run("{| #>{s::DB.P}#->map(r|$r.NICK)->size();}")).longValue());
    }

    @Test
    @DisplayName("relation lane: toOne() counts the null-free collection")
    void relationLaneToOneCountsPure() {
        var ex = assertThrows(Exception.class,
                () -> run("{| #>{s::DB.P}#->map(r|$r.NICK)->toOne();}"));
        assertTrue(ex.getMessage().contains("Cannot cast a collection of size"),
                "expected pure's size-2 cast error, got: " + ex.getMessage());
        edgeSize("{| #>{s::DB.P}#->map(r|$r.NICK)->toOne();}");
    }

    @Test
    @DisplayName("a [1] property projection stays unfiltered (no SQL noise)")
    void requiredPropertyProjectionUnchanged() {
        assertEquals(3L, ((Number)
                run("{| m::P.all().id->size();}")).longValue());
    }

    @Test
    @DisplayName("DEEP_AUDIT R2: a flowed toOne'd cell drops like the engine's SQLNull->[]")
    void flowedToOneCellDrops() {
        // pure-stamps [1] via the toOne wrap, but the engine lane emits
        // no guard (§7b witness) and drops the NULL client-side — the
        // cell mult tells the carrier's truth and the egress filter
        // fires; this hit the §5 WALL before the audit round
        assertEquals(List.of("Al", "Cee"), ((List<?>)
                run("{| m::P.all()->map(p|$p.nick->toOne())->sort();}")));
    }
}
