// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A model-to-model set that maps a property by two lines: legend-engine answers both lines' objects, which lite does
 *  not do, so a query that reads the property is refused by its name and any other answers. One line's value alone is
 *  never the answer. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class M2MPropertyMappedTwiceTest {

    private static final String MODEL = """
            ###Pure
            Class model::Raw { name: String[1]; nick: String[0..1]; }
            Class model::Root { name: String[1]; label: String[0..1]; children: model::Child[*]; }
            Class model::Child { text: String[1]; }

            Class <<temporal.businesstemporal>> model::Dated { text: String[1]; }
            Class model::Swept { name: String[1]; kids: model::Dated[*]; }
            Class model::Mixed { name: String[1]; kids: model::Dated[*]; }

            ###Relational
            Database store::DB ( Table RAW (NAME VARCHAR(100) PRIMARY KEY, NICK VARCHAR(100)) )

            ###Mapping
            Mapping model::Base
            (
                model::Raw: Relational { name: [store::DB] RAW.NAME, nick: [store::DB] RAW.NICK }
                *model::Root[root]: Pure
                {
                    ~src model::Raw
                    name: $src.name,
                    label: $src.name,
                    label: $src.nick,
                    children[a]: $src,
                    children[b]: $src
                }
                *model::Child[a]: Pure { ~src model::Raw text: $src.name + '_a' }
                model::Child[b]: Pure { ~src model::Raw text: $src.name + '_b' }
                model::Swept: Pure
                {
                    ~src model::Raw
                    name: $src.name,
                    kidsAllVersions[k1]: $src,
                    kidsAllVersions[k2]: $src
                }
                model::Mixed: Pure
                {
                    ~src model::Raw
                    name: $src.name,
                    kids[k1]: $src,
                    kidsAllVersions[k2]: $src
                }
                *model::Dated[k1]: Pure { ~src model::Raw text: $src.name + '_k1' }
                model::Dated[k2]: Pure { ~src model::Raw text: $src.name + '_k2' }
            )
            Mapping model::Including ( include model::Base )

            ###Connection
            RelationalDatabaseConnection store::Connection
            {
                type: DuckDB;
                specification: DuckDB { };
                auth: Test;
            }

            ###Runtime
            Runtime test::Base { mappings: [ model::Base ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            Runtime test::Including
            {
                mappings: [ model::Including ];
                connections: [ store::DB: [ c: store::Connection ] ];
            }
            """;

    private static final List<String> RUNTIMES = List.of("test::Base", "test::Including");

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture stmt = Fixture.on(connection)) {
            stmt.seed(Compiler.parseModel(MODEL).elements(), Map.of("RAW", List.of(Fixture.cells("Ann", "ann"))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    private static String fetch(String tree) {
        String t = "#{ model::Root { " + tree + " } }#";
        return "model::Root.all()->graphFetch(" + t + ")->serialize(" + t + ")";
    }

    private void refused(String query, String property) {
        refused(query, property, "model::Root");
    }

    private void refused(String query, String property, String owner) {
        for (String runtime : RUNTIMES) {
            NotImplementedException e = assertThrows(NotImplementedException.class,
                    () -> Lean.run(MODEL, query, runtime, connection), query + " over " + runtime);
            assertTrue(e.getMessage().contains("property '" + property + "' of '" + owner + "' is not supported")
                    && e.getMessage().contains("by more than one line"), query + ": " + e.getMessage());
            assertEquals(com.legend.error.CatalogFeature.M2M_TRANSFORM, NotImplementedException.featureOf(e), query);
        }
    }

    @Test
    void aQueryThatDoesNotReadItAnswers() {
        for (String runtime : RUNTIMES) {
            assertEquals("Ann", Lean.run(MODEL, "model::Root.all()->project(~[n: x | $x.name])", runtime, connection)
                    .rows().get(0).get(0));
            String json = Lean.run(MODEL, fetch("name"), runtime, connection).json();
            assertTrue(json.contains("\"name\":\"Ann\""), json);
        }
    }

    @Test
    void anObjectsPropertyIsRefusedWhereAQueryReadsIt() {
        refused(fetch("name, children { text }"), "children");
        refused("model::Root.all()->project(~[t: x | $x.children.text])", "children");
        refused("model::Root.all()->filter(x | $x.children->exists(c | $c.text == 'Ann_b'))"
                + "->project(~[n: x | $x.name])", "children");
    }

    @Test
    void soIsADataTypesProperty() {
        refused(fetch("name, label"), "label");
        refused("model::Root.all()->project(~[l: x | $x.label])", "label");
        refused("model::Root.all()->filter(x | $x.label == 'ann')->project(~[n: x | $x.name])", "label");
    }

    /** A milestoned property's lines, under its all-versions name or one under each, are one property's. */
    @Test
    void soIsAMilestonedPropertysAllVersions() {
        for (String owner : List.of("model::Swept", "model::Mixed")) {
            assertEquals("Ann", Lean.run(MODEL, owner + ".all()->project(~[n: x | $x.name])", "test::Base", connection)
                    .rows().get(0).get(0));
            refused(owner + ".all()->project(~[t: x | $x.kidsAllVersions.text])", "kids", owner);
        }
    }
}
