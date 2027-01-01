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
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A Pure list holds no empty: what a function answers nothing for is none of the elements another function reads. */
@DisplayName("A list holds no empty")
@ExtendWith(LaneFloor.class)
class ListWithoutEmptyIntegrationTest {

    private static final String MODEL = """
            ###Relational
            Database l::DB ( Table T ( ID INTEGER PRIMARY KEY, DOC SEMISTRUCTURED ) )
            ###Connection
            RelationalDatabaseConnection l::C { store: l::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime l::R { mappings: []; connections: [ l::DB: [ c: l::C ] ]; }
            """;

    /** The hops of a document's legs: [b, a] with an empty at the front, in the middle and at the end. */
    private static final String HOPS = "$d.DOC->get('legs')->toMany(@meta::pure::metamodel::variant::Variant)"
            + "->map(l|$l->get('hop')->to(@String))";

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of("T", List.of(
                    List.of("1", "{\"legs\": [{}, {\"hop\": \"b\"}, {}, {\"hop\": \"a\"}, {}]}"),
                    List.of("2", "{\"legs\": [{}]}"),
                    Arrays.asList("3", null))));
        }
    }

    @AfterEach
    void tearDown() {
        connection.close();
    }

    /** {@code expression} over the full document, the one whose every member is empty, and none. */
    private void answers(Object full, Object nothing, String expression) {
        assertEquals(Arrays.asList(full, nothing, nothing), Lean.run(MODEL, "|#>{l::DB.T}#->sort(ascending(~ID))"
                + "->project(~[v: d|" + expression + "])", "l::R", connection).rows().stream().map(r -> r.get(0))
                .toList(), expression);
    }

    @Test
    @DisplayName("first, last, and what is left without them")
    void ends() {
        answers("b", null, HOPS + "->first()");
        answers("a", null, HOPS + "->last()");
        answers("a", "", HOPS + "->tail()->joinStrings(',')");
        answers("b", "", HOPS + "->init()->joinStrings(',')");
        answers("a", null, HOPS + "->sort()->first()");
        answers("a", null, HOPS + "->reverse()->first()");
        answers("b", null, HOPS + "->concatenate(" + HOPS + ")->drop(2)->first()");
    }

    @Test
    @DisplayName("drop, take and slice count elements")
    void parts() {
        answers("a", "", HOPS + "->drop(1)->joinStrings(',')");
        answers("b", "", HOPS + "->take(1)->joinStrings(',')");
        answers("a", "", HOPS + "->slice(1, 2)->joinStrings(',')");
    }

    @Test
    @DisplayName("a list of empties alone is empty")
    void emptiness() {
        answers(false, true, HOPS + "->isEmpty()");
        answers(true, false, HOPS + "->isNotEmpty()");
        answers(2L, 0L, HOPS + "->size()");
    }

    @Test
    @DisplayName("a map that answers a list for each element leaves out the empties of each")
    void flattened() {
        String twice = "$d.DOC->get('legs')->toMany(@meta::pure::metamodel::variant::Variant)"
                + "->map(l|[1, 2]->map(i|$l->get('hop')->to(@String)))";
        answers("b", null, twice + "->first()");
        answers("a", null, twice + "->last()");
    }

    @Test
    @DisplayName("a list ordered by a key, thinned or added to keeps no empty")
    void orderedAndThinned() {
        answers("b", null, HOPS + "->sortBy(x|$x)->last()");
        answers("b", null, HOPS + "->sortByReversed(x|$x)->first()");
        answers("b", null, HOPS + "->removeDuplicates()->first()");
        answers("b", null, HOPS + "->distinct()->first()");
        answers("b", null, HOPS + "->removeDuplicatesBy(x|$x)->first()");
        answers("b", "z", HOPS + "->add('z')->first()");
        answers("a", "z", HOPS + "->add('z')->take(2)->last()");
    }

    @Test
    @DisplayName("a list of variants holds none for an absent member")
    void variants() {
        String members = "$d.DOC->get('legs')->toMany(@meta::pure::metamodel::variant::Variant)->map(l|$l->get('hop'))";
        answers("b", null, members + "->first()->to(@String)");
        answers("a", null, members + "->last()->to(@String)");
        answers(false, true, members + "->isEmpty()");
    }
}
