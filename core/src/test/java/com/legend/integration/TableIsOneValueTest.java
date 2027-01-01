// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A table is one value, in Pure and on legend-engine: what picks one value of it picks the table. What reads its rows,
 *  or cuts them, reads and cuts rows. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class TableIsOneValueTest {

    private static final String MODEL = """
            ###Pure
            Class nd::Deal { k: String[1]; }
            ###Relational
            Database nd::DB ( Table T ( K VARCHAR(8) PRIMARY KEY ) )
            ###Mapping
            Mapping nd::M ( nd::Deal: Relational { ~mainTable [nd::DB]T k: [nd::DB]T.K } )
            ###Connection
            RelationalDatabaseConnection nd::Conn { store: nd::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime nd::RT { mappings: [ nd::M ]; connections: [ nd::DB: [ env: nd::Conn ] ]; }
            """;

    /** The legacy table and the relation. */
    private static final List<String> TABLES = List.of("nd::Deal.all()->project([d|$d.k], ['k'])",
            "nd::Deal.all()->project(~[k: d|$d.k])");

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture s = Fixture.on(connection)) {
            s.seed(com.legend.Compiler.parseModel(MODEL).elements(),
                    Map.of("T", List.of(List.of("a"), List.of("b"), List.of("c"))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    /** Functions apart from the model: legend-engine's grammar reads no type parameter on a function. */
    private static final String GENERIC = """
            ###Pure
            function nd::pick<T>(x: T[*]): T[0..1] { $x->first() }
            function nd::pick2<T>(x: T[*]): T[0..1] { $x->nd::pick() }
            function nd::cnt<T>(x: T[*]): Integer[1] { $x->first()->size() }
            function nd::one<T>(x: T[*]): T[1] { $x->toOne() }
            function nd::rowsof(x: meta::pure::tds::TabularDataSet[1]): meta::pure::tds::TDSRow[*] { $x.rows }
            function nd::row(): meta::pure::tds::TDSRow[1] { nd::Deal.all()->project([d|$d.k], ['k']).rows->toOne() }
            function nd::query(): meta::pure::metamodel::function::FunctionDefinition<{->Any[*]}>[1]
            { {|nd::Deal.all()->project([d|$d.k], ['k']).rows->toOne()} }
            """;

    private String rows(String query) {
        return rows(MODEL, query);
    }

    private String rows(String model, String query) {
        return Lean.run(model, query, "nd::RT", connection).rows().toString();
    }

    @Test
    void itsFirstIsTheTable() {
        for (String table : TABLES) {
            for (String pick : List.of("first()", "head()", "last()", "at(0)", "first()->first()")) {
                assertEquals("[[a], [b], [c]]", rows(table + "->" + pick), table + "->" + pick);
            }
            assertEquals("[[b], [c]]", rows(table.replace("all()", "all()->filter(d|$d.k != 'a')") + "->first()"));
        }
    }

    @Test
    void itsRowsAreManyAndTheirFirstIsOne() {
        assertEquals("[[a]]", rows(TABLES.get(0) + ".rows->first()"));
        for (String table : TABLES) {
            assertEquals("[[a]]", rows(table + "->take(1)"));
            assertEquals("[[3]]", rows(table + "->size()"));
        }
        assertEquals("[[a]]", rows("nd::Deal.all()->sortBy(d|$d.k)->first()->project([d|$d.k], ['k'])"));
    }

    /** One table is one: its {@code toOne()} is the table, whatever its rows, and its rows' is one row. */
    @Test
    void itsToOneIsTheTable() {
        for (String table : TABLES) {
            for (String one : List.of("toOne()", "toOne('a table')", "first()->toOne()", "toOne()->toOne()", "nd::one()")) {
                assertEquals("[[a], [b], [c]]", rows(MODEL + GENERIC, table + "->" + one), table + "->" + one);
            }
            assertEquals("[[a], [b], [c]]", rows("{|let t = " + table + "->toOne(); $t;}"), table);
            assertEquals("[]", rows(table.replace("all()", "all()->filter(d|$d.k == 'none')") + "->toOne()"), table);
            assertEquals("[[3]]", rows(table + "->toOne()->size()"), table);
            for (String several : List.of(table + ".rows->toOne()", table + ".rows->toOne()->toOne()", table + "->toOne().rows->toOne()",
                    table + ".rows->nd::one()", "{|let r = " + table + ".rows; $r->toOne();}")) {
                RuntimeException raised = assertThrows(RuntimeException.class, () -> rows(MODEL + GENERIC, several), several);
                assertTrue(raised.getMessage().contains("to multiplicity [1]"), raised.getMessage());
            }
            assertEquals("[[b]]", rows(table.replace("all()", "all()->filter(d|$d.k == 'b')") + ".rows->toOne()"), table);
        }
    }

    /** A query an {@code execute} runs is inlined by itself and again where it stands: its rows are rows in both. */
    @Test
    void itsRowsPicksStayRowsInAQueryThatIsExecuted() {
        String model = MODEL + GENERIC;
        String run = ", nd::M, nd::RT.runtimeValue, []).values";
        for (String table : TABLES) {
            for (String several : List.of("execute(|" + table + ".rows->toOne()" + run, "execute(|" + table + ".rows->nd::one()" + run,
                    "{|let r = execute(|" + table + ".rows->toOne()" + run + "; $r;}", "execute(|nd::row()" + run,
                    "execute(nd::query()" + run, "execute(|" + table + ".rows" + run + "->nd::one()",
                    "execute(|" + table + ".rows" + run + "->toOne()",
                    "{|let r = execute(|" + table + ".rows" + run + "; $r->nd::one();}",
                    "{|let r = execute(|" + table + ".rows" + run + "; $r->toOne();}")) {
                RuntimeException raised = assertThrows(RuntimeException.class, () -> rows(model, several), several);
                assertTrue(raised.getMessage().contains("to multiplicity [1]"), raised.getMessage());
            }
            assertEquals("[[a], [b], [c]]", rows(model, "execute(|" + table + "->toOne()" + run), table);
            assertThrows(com.legend.error.NotImplementedException.class,
                    () -> rows(model, "execute(|" + table + ".rows->last()" + run), table);
            assertEquals("[[b]]", rows(model, "execute(|" + table + ".rows->at(1)" + run), table);
            for (String executed : List.of("{|execute(|" + table + ".rows" + run,
                    "{|let r = execute(|" + table + ".rows" + run + "; $r")) {
                assertEquals("[[a], [b], [c]]", rows(model, executed + ";}"), executed);
                assertEquals("[[a]]", rows(model, executed + "->first();}"), executed);
                assertEquals("[[a]]", rows(model, executed + "->nd::pick();}"), executed);
                assertEquals("[[b]]", rows(model, executed + "->at(1);}"), executed);
            }
            assertEquals("[[a], [b], [c]]", rows(model, "execute(|" + table + run + "->toOne()"), table);
        }
    }

    /** The call reads the same wherever its table and its place become known: written in a generic function, or with
     *  the place held in a let. */
    @Test
    void itIsTheTableHoweverTheCallIsReached() {
        for (String table : TABLES) {
            assertEquals("[[a], [b], [c]]", rows(MODEL + GENERIC, table + "->nd::pick()"), table);
            assertEquals("[[a], [b], [c]]", rows("{|let i = 0; " + table + "->at($i);}"), table);
            assertEquals("[[a], [b], [c]]", rows("{|let t = " + table + "; $t->first();}"), table);
        }
        // and its rows' first is one row, reached the same ways
        assertEquals("[[a]]", rows("{|let r = " + TABLES.get(0) + ".rows; $r->first();}"));
        assertEquals("[[b]]", rows("{|let i = 1; " + TABLES.get(0) + ".rows->at($i);}"));
    }

    /** One value has one place: any other is out of range, as legend-pure raises and legend-engine refuses. */
    @Test
    void noOtherPlaceOfItIsInRange() {
        for (String table : TABLES) {
            for (String query : List.of(table + "->at(1)", "{|let i = 2; " + table + "->at($i);}")) {
                RuntimeException refused = assertThrows(RuntimeException.class, () -> rows(query), query);
                assertTrue(refused.getMessage().contains("a table is one value"), refused.getMessage());
            }
            assertEquals("[[b]]", rows(table + "->slice(1, 2)"));
        }
    }

    /** A table's rows are many however they are handed on: a pick of theirs is one row, and its size is one. */
    @Test
    void itsRowsStayRowsHoweverTheyAreHandedOn() {
        for (String table : TABLES) {
            for (String row : List.of(table + ".rows->nd::pick()", "{|let r = " + table + ".rows; $r->nd::pick();}",
                    table + ".rows->nd::pick2()")) {
                assertEquals("[[a]]", rows(MODEL + GENERIC, row), row);
            }
            assertEquals("[[a], [b], [c]]", rows(MODEL + GENERIC, table + "->nd::pick2()"), table);
            for (String one : List.of(".rows->nd::cnt()", ".rows->nd::pick()->size()", ".rows->first()->size()",
                    ".rows->at(1)->size()")) {
                assertEquals("[[1]]", rows(MODEL + GENERIC, table + one), table + one);
            }
            assertEquals("[[false]]", rows(table + ".rows->first()->isEmpty()"), table);
            assertEquals("[[b]]", rows(table + ".rows->filter(r|$r.k != 'a')->first()"), table);
            assertEquals("[[3]]", rows(table + ".rows->distinct()->size()"), table);
        }
        String handedOn = TABLES.get(0) + "->nd::rowsof()";
        assertEquals("[[a]]", rows(MODEL + GENERIC, "{|let r = " + handedOn + "; $r->nd::pick();}"));
        assertEquals("[[1]]", rows(MODEL + GENERIC, handedOn + "->nd::cnt()"));
    }

    /** A mapping's function is code too: the class it maps has the whole table's rows. */
    @Test
    void itIsTheTableInAMappingsFunction() {
        String model = MODEL + """
                ###Pure
                Class nd::Rel { k: String[1]; }
                function nd::whole(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{nd::DB.T}#->select(~[K])->first()->toOne() }
                ###Mapping
                Mapping nd::OfAFunction ( nd::Rel: Relation { ~func nd::whole():Relation<Any>[1] k: K } )
                ###Runtime
                Runtime nd::RelRT { mappings: [ nd::OfAFunction ]; connections: [ nd::DB: [ env: nd::Conn ] ]; }
                """;
        assertEquals("[[a], [b], [c]]", Lean.run(model, "nd::Rel.all()->project([d|$d.k], ['k'])", "nd::RelRT", connection)
                .rows().toString());
        assertEquals("[[3]]", Lean.run(model, "nd::Rel.all()->size()", "nd::RelRT", connection).rows().toString());
    }
}
