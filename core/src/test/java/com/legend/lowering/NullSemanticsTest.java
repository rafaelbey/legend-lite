// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.Compiler;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * COMPARISON-SITE null tolerance (audit 20a H2): the pure {@code [0..1]}
 * comparison overloads' bodies ({@code $x->isNotEmpty() && ...} —
 * legend-pure inequality/greaterThan.pure, engine stringExtension.pure)
 * inline as {@code X IS NOT NULL AND <cmp>} at the comparison itself, so
 * the semantics hold in EVERY context — negated, value position,
 * composed — not just the corpus's directly-pinned spellings. The
 * not-rule stays the engine's processNot: bare, with only the equal/in
 * arms (dbExtension.pure).
 */
class NullSemanticsTest {

    private static final String MODEL = """
            Class m::A { name: String[1]; street: String[0..1]; n: Integer[0..1]; town: m::Town[0..1]; }
            Class m::Town { size: Integer[1]; region: m::Region[0..1]; }
            Class m::Region { size: Integer[1]; }
            ###Relational
            Database s::DB ( Table A (NAME VARCHAR(50), STREET VARCHAR(50), N INTEGER, TOWN INTEGER)
                Table TOWN (ID INTEGER PRIMARY KEY, SIZE INTEGER NOT NULL, REGION INTEGER)
                Table REGION (ID INTEGER PRIMARY KEY, SIZE INTEGER NOT NULL)
                Join A_TOWN (A.TOWN = TOWN.ID)
                Join TOWN_REGION (TOWN.REGION = REGION.ID) )
            ###Mapping
            Mapping m::M ( *m::A: Relational { ~mainTable [s::DB] A
                name: A.NAME, street: A.STREET, n: A.N, town: @A_TOWN }
                *m::Town: Relational { ~mainTable [s::DB] TOWN size: TOWN.SIZE, region: @TOWN_REGION }
                *m::Region: Relational { ~mainTable [s::DB] REGION size: REGION.SIZE } )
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
            st.seed(Compiler.parseModel(MODEL).elements(), java.util.Map.of(
                    "A", List.of(Fixture.cells("a", "Loop", 5, 1), Fixture.cells("b", "Main", null, 2),
                            Fixture.cells("c", null, 30, null)),
                    "TOWN", List.of(Fixture.cells(1, 5, null), Fixture.cells(2, 50, 1)),
                    "REGION", List.of(Fixture.cells(1, 500))));
        }
    }

    @AfterAll
    static void tearDown() {
        conn.close();
    }

    private static List<String> names(String query) {
        Lean.Result r = Lean.run(MODEL, query, "m::RT", conn);
        // F6.2: the map-binder channel is a VALUE COLLECTION (nulls are
        // pure empties and never arrive)
        if (r.shape() == com.legend.executionplan.ExecutionPlan.TdsResult.Shape.VALUE) {
            return r.values().stream().map(String::valueOf).sorted().toList();
        }
        return r.rows().stream()
                .map(row -> String.valueOf(row.get(0))).sorted().toList();
    }

    @Test
    @DisplayName("col-vs-col == is NULL-SAFE: both-null rows are EQUAL (pure empty==empty)")
    void colToColEqualNullSafe() {
        // FAILS-BEFORE (functions/tests testConsistencyWithNulls
        // col-to-col): SQL 'street = street' yields NULL for the
        // null-street row and DROPS it; pure empty==empty is TRUE —
        // engine isEqualsFromFilter emits 'a = b OR (a is null AND
        // b is null)' (dbExtension.pure:926/:947). All 3 rows satisfy
        // street == street.
        assertEquals(List.of("a", "b", "c"),
                names("|m::A.all()->filter(a|$a.street == $a.street)"
                        + "->project([a|$a.name], ['name'])"));
        // and the partition contract holds: == plus != covers all rows
        assertEquals(List.of(),
                names("|m::A.all()->filter(a|$a.street != $a.street)"
                        + "->project([a|$a.name], ['name'])"));
    }

    @Test
    @DisplayName("an empty column == is the absence test, and two empty columns are EQUAL (pure [] == [] is true)")
    void emptyColumnsAreEqual() {
        // FAILS-BEFORE (#SQL's SELECT NULL INTERSECT SELECT NULL, 2026-10-14): an empty constant column inlines as a
        // NULL literal, and '=' with a NULL is never TRUE -- two empty columns compared NULL = NULL kept no row
        assertEquals(List.of("a", "b", "c"),
                names("#>{s::DB.A}#->extend(~[e:r|[], f:r|[]])->filter(r|$r.e == $r.f)->select(~[NAME])"));
        // x == [] is the absence test: only the null-street row
        assertEquals(List.of("c"),
                names("#>{s::DB.A}#->extend(~[e:r|[]])->filter(r|$r.STREET == $r.e)->select(~[NAME])"));
    }

    @Test
    @DisplayName("partition contract: pred + notPred == all (null operands land on the NOT side)")
    void partitionContract() {
        assertEquals(List.of("c"),
                names("{| m::A.all()->filter(x|$x.n > 10)->map(x|$x.name);}"));
        assertEquals(List.of("a", "b"),
                names("{| m::A.all()->filter(x|!($x.n > 10))->map(x|$x.name);}"),
                "null n: guard makes the comparison FALSE, so not() admits");
    }

    /** The column a navigation ends in holds a value on every row of its own table; a row that reaches none has no
     *  value there. */
    @Test
    @DisplayName("partition contract through an optional navigation: a row that reaches nothing lands on the NOT side")
    void partitionContractThroughANavigation() {
        for (String read : List.of("$x.town.size > 10", "10 < $x.town.size", "$x.town.region.size >= 10")) {
            assertEquals(List.of("b"), names("{| m::A.all()->filter(x|" + read + ")->map(x|$x.name);}"), read);
            assertEquals(List.of("a", "c"), names("{| m::A.all()->filter(x|!(" + read + "))->map(x|$x.name);}"), read);
            assertEquals(List.of("[a, false]", "[b, true]", "[c, false]"), Lean.run(MODEL,
                    "m::A.all()->project([x|$x.name, x|" + read + "], ['name', 'is'])", "m::RT", conn)
                    .rows().stream().map(String::valueOf).sorted().toList(), read);
        }
    }

    /** A row that reaches nothing and a comparison that is false are one answer in a filter, so its SQL has no test of
     *  the row's being there; a negation's has. */
    @Test
    void aFilterThroughANavigationHasNoNullTest() {
        String kept = sql("m::A.all()->filter(x|($x.town.size > 10) || ($x.name == 'a'))");
        assertFalse(kept.contains("IS NOT NULL"), kept);
        String negated = sql("m::A.all()->filter(x|!($x.town.size > 10))");
        assertTrue(negated.contains("IS NOT NULL"), negated);
    }

    private static String sql(String query) {
        return Compiler.query(Compiler.compileModel(MODEL), query + "->project([x|$x.name], ['name'])")
                .executionPlan("m::RT").answerSql().statement();
    }

    @Test
    void twoNavigationsThatReachNothingAreEqual() {
        assertEquals(List.of("c"), names("{| m::A.all()->filter(x|$x.town.size == $x.town.region.size)"
                + "->map(x|$x.name);}"));
    }

    /** An empty is in no list, also where the list's own query has rows with none. */
    @Test
    void anEmptyIsInNoList() {
        assertEquals(List.of("a", "b"), names("{| m::A.all()->filter(x|$x.street->in(m::A.all().street))"
                + "->map(x|$x.name);}"));
        assertEquals(List.of("a", "b"), names("{| m::A.all()->filter(x|$x.town.size->in(m::A.all().town.size))"
                + "->map(x|$x.name);}"));
        assertEquals(List.of("c"), names("{| m::A.all()->filter(x|!($x.street->in(m::A.all().street)))"
                + "->map(x|$x.name);}"));
    }

    @Test
    @DisplayName("COMPOSED negation: !(startsWith || cmp) — the wrap-at-not layer got this wrong")
    void composedNegation() {
        // a: F||F -> admitted; b: startsWith('Main') true -> dropped;
        // c: null street guard FALSE, but 30>10 -> dropped
        assertEquals(List.of("a"), names(
                "{| m::A.all()->filter(x|!($x.street->startsWith('Main')"
                        + " || ($x.n > 10)))->map(x|$x.name);}"));
    }

    @Test
    @DisplayName("VALUE position: a [0..1] comparison yields pure's false, never SQL NULL")
    void valuePosition() {
        Lean.Result r = Lean.run(MODEL,
                "{| m::A.all()->project([x|$x.street->endsWith('p'), x|$x.name],"
                        + " ['e','nm']);}", "m::RT", conn);
        var rows = r.rows();
        assertEquals(3, rows.size());
        for (var row : rows) {
            if ("c".equals(row.get(1))) {
                assertEquals(false, row.get(0),
                        "null street: the guard folds to FALSE, not NULL");
            }
        }
    }
}
