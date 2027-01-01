// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * An association mapping's lines, on the database, over every way of writing them between two sets of a class and one of
 * the other: each is its source set's, with its own join, to the set it names (legend-engine's and legend-pure's rule,
 * run on legend-engine over the same mappings). A set of the class no line touches has no such property.
 */
@DisplayName("an association's line is its source set's, with its own join, to the set it names")
@ExtendWith(LaneFloor.class)
class AssociationLinesTest {

    private static final String STORE = """
            ###Relational
            Database t::DB
            (
              Table ONE (ID INTEGER PRIMARY KEY, NAME VARCHAR(20) NOT NULL, FID INTEGER NOT NULL, BOSS INTEGER)
              Table TWO (NO INTEGER PRIMARY KEY, NAME VARCHAR(20) NOT NULL, FIRM INTEGER NOT NULL)
              Table F (ID INTEGER PRIMARY KEY, TITLE VARCHAR(20) NOT NULL)
              Join ONE_F (ONE.FID = F.ID)
              Join TWO_F (TWO.FIRM = F.ID)
              Join Boss (ONE.BOSS = {target}.ID)
            )
            """;

    private static final String MODEL = """
            ###Pure
            Class t::Person { name: String[1]; }
            Class t::Firm { title: String[1]; }
            Association t::PF { firm: t::Firm[0..1]; people: t::Person[*]; }
            Association t::PP { boss: t::Person[0..1]; reports: t::Person[*]; }
            """ + STORE + "###Mapping\n";

    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "ONE", List.of(Fixture.cells(1, "Ann", 1, 2), Fixture.cells(2, "Cat", 2, null)),
            "TWO", List.of(Fixture.cells(1, "Bob", 2), Fixture.cells(2, "Dan", 1)),
            "F", List.of(Fixture.cells(1, "x"), Fixture.cells(2, "y")));

    private static final String RUNTIME = """
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    private static final String FIRMS_OF_PEOPLE = "t::Person.all()->project(~[a: x|$x.name, b: x|$x.firm.title])";
    private static final String PEOPLE_OF_FIRMS = "t::Firm.all()->project(~[a: x|$x.title, b: x|$x.people.name])";
    private static final String AND_BACK = "t::Firm.all()->project(~[a: x|$x.people.name, b: x|$x.people.firm.title])";
    private static final String TREE = "t::Firm.all()->filter(x|$x.title == 'x')->graphFetch(#{t::Firm{people{name}}}#)"
            + "->serialize(#{t::Firm{people{name}}}#)";

    /** A set of the people: its id, null for the one of the default id, its table, and whether it is the starred one. */
    private record People(String id, String table, boolean starred) {
        String text() {
            return (starred ? "*" : "") + "t::Person" + (id == null ? "" : "[" + id + "]") + ": Relational { ~mainTable"
                    + " [t::DB]" + table + " name: concat('" + mark() + ":', [t::DB]" + table + ".NAME) }\n";
        }

        String mark() {
            return id == null ? "own" : id;
        }

        /** Its two lines, which name no set where its id is the default one. */
        String firm() {
            return "firm" + (id == null ? "" : "[" + id + ", t_Firm]") + ": [t::DB]@" + table + "_F";
        }

        String people() {
            return "people" + (id == null ? "" : "[t_Firm, " + id + "]") + ": [t::DB]@" + table + "_F";
        }

        /** Its rows, by name, each with its firm's title. */
        String[][] rows() {
            return table.equals("ONE") ? new String[][] {{mark() + ":Ann", "x"}, {mark() + ":Cat", "y"}}
                    : new String[][] {{mark() + ":Bob", "y"}, {mark() + ":Dan", "x"}};
        }
    }

    /** The lines of a mapping: the sets each property has one for, in the order they are written. */
    private record Lines(List<People> firm, List<People> people) {
        String text() {
            List<String> all = new ArrayList<>();
            firm.forEach(s -> all.add(s.firm()));
            people.forEach(s -> all.add(s.people()));
            return all.isEmpty() ? "" : "t::PF: Relational { AssociationMapping ( " + String.join(", ", all) + " ) }\n";
        }

        /** Whether the people of {@code set}, {@code root} their class's, have a firm. The one line between the two
         *  classes' roots is read both ways: lite's own, both upstreams have the property only where a line maps it. */
        boolean hasFirm(People set, People root) {
            return firm.contains(set) || set.equals(root) && people.contains(root);
        }

        /** The people a firm has: those of its one line's set, or the root's where it has several. */
        People reached(People root) {
            return people.size() == 1 ? people.get(0) : people.contains(root) || firm.contains(root) ? root : null;
        }
    }

    private static final String FIRM = "*t::Firm: Relational { ~mainTable [t::DB]F title: [t::DB]F.TITLE }\n";

    private Sessions.Session conn;

    @BeforeEach
    void setUp() {
        conn = LaneFloor.backend().openSession();
        try (Fixture s = Fixture.on(conn)) {
            s.seed(Compiler.parseModel(STORE).elements(), ROWS);
        }
    }

    @AfterEach
    void tearDown() {
        if (conn != null && !Sessions.closed(conn)) {
            conn.close();
        }
    }

    private final StringBuilder wrong = new StringBuilder();

    private void asks(String mappings, String query, String expected) {
        String answer;
        try {
            answer = String.valueOf(Lean.run(MODEL + mappings + RUNTIME, query, "t::RT", conn).rows().stream()
                    .map(String::valueOf).sorted().toList());
        } catch (com.legend.error.MappingResolutionException refused) {
            answer = "refused";
        }
        if (!expected.equals(answer)) {
            wrong.append(mappings).append(query).append("\n  answers  ").append(answer).append("\n  expected ")
                    .append(expected).append('\n');
        }
    }

    /** Asks {@code mappings} the four queries: {@code root} the class's root, {@code lines} those of both properties. */
    private void asksAll(String mappings, People root, Lines lines) {
        asks(mappings, FIRMS_OF_PEOPLE, lines.hasFirm(root, root) ? pairs(root, false) : "refused");
        People reached = lines.reached(root);
        asks(mappings, PEOPLE_OF_FIRMS, reached == null ? "refused" : pairs(reached, true));
        asks(mappings, AND_BACK, reached == null || !lines.hasFirm(reached, root) ? "refused" : pairs(reached, false));
        asks(mappings, TREE, reached == null ? "refused" : "[[{\"people\":[{\"name\":\""
                + (reached.rows()[0][1].equals("x") ? reached.rows()[0][0] : reached.rows()[1][0]) + "\"}]}]]");
    }

    private static String pairs(People set, boolean titleFirst) {
        return String.valueOf(java.util.Arrays.stream(set.rows())
                .map(r -> titleFirst ? "[" + r[1] + ", " + r[0] + "]" : "[" + r[0] + ", " + r[1] + "]").sorted().toList());
    }

    private static String mapping(String name, String include, String text) {
        return "Mapping t::" + name + "\n(\n" + include + text + ")\n";
    }

    private static List<List<People>> orders(People one, People two, boolean both) {
        List<List<People>> out = new ArrayList<>(List.of(List.of(), List.of(one), List.of(two), List.of(one, two)));
        if (both) {
            out.add(List.of(two, one));
        }
        return out;
    }

    @Test
    @DisplayName("every way of writing them: two sets of a class over one table or two, one of them the default id's or "
            + "not, either starred, any of their lines")
    void everyWayOfWritingThem() {
        for (String table : List.of("ONE", "TWO")) {
            for (String id : new String[] {"one", null}) {
                for (boolean firstStarred : new boolean[] {true, false}) {
                    People one = new People(id, "ONE", firstStarred), two = new People("two", table, !firstStarred);
                    for (List<People> firm : orders(one, two, true)) {
                        for (List<People> people : orders(one, two, false)) {
                            Lines lines = new Lines(firm, people);
                            asksAll(mapping("M", "", one.text() + two.text() + FIRM + lines.text()),
                                    firstStarred ? one : two, lines);
                        }
                    }
                }
            }
        }
        assertEquals("", wrong.toString());
    }

    @Test
    @DisplayName("whichever mapping of the closure writes the sets, and whichever the lines")
    void whicheverMappingWritesThem() {
        for (boolean firstStarred : new boolean[] {true, false}) {
            People one = new People("one", "ONE", firstStarred), two = new People("two", "TWO", !firstStarred);
            for (Lines lines : List.of(new Lines(List.of(one, two), List.of(one, two)),
                    new Lines(List.of(one), List.of(one)), new Lines(List.of(two), List.of(two)))) {
                People root = firstStarred ? one : two;
                asksAll(mapping("Sets", "", one.text() + two.text() + FIRM)
                        + mapping("M", "include mapping t::Sets\n", lines.text()), root, lines);
                asksAll(mapping("Sets", "", one.text() + two.text())
                        + mapping("M", "include mapping t::Sets\n", FIRM + lines.text()), root, lines);
                // the including mapping's one set of a class is its root, starred or not
                asksAll(mapping("Sets", "", one.text() + FIRM)
                        + mapping("M", "include mapping t::Sets\n", two.text() + lines.text()), two, lines);
                asksAll(mapping("Sets", "", one.text() + FIRM
                        + new Lines(lines.firm().contains(one) ? List.of(one) : List.of(),
                                lines.people().contains(one) ? List.of(one) : List.of()).text())
                        + mapping("M", "include mapping t::Sets\n", two.text()
                        + new Lines(lines.firm().contains(two) ? List.of(two) : List.of(),
                                lines.people().contains(two) ? List.of(two) : List.of()).text()), two, lines);
            }
        }
        assertEquals("", wrong.toString());
    }

    /** Ann's boss is Cat, who has none. */
    private static String followed(String set) {
        return "[[two:Ann, " + set + ":Cat], [two:Cat, " + set + ":]]";
    }

    @Test
    @DisplayName("a self-association's line goes from the set it is written for to the one it names, as written")
    void aSelfAssociations() {
        People one = new People("one", "ONE", false), two = new People("two", "ONE", true);
        String boss = "t::Person.all()->project(~[a: x|$x.name, b: x|$x.boss.name])";
        String reports = boss.replace("boss", "reports");
        for (String[] c : new String[][] {
                {"boss[one, two]", "reports[two, two]", null, "two"},
                {"boss[two, one]", "reports[one, two]", "one", "refused"},
                {"boss[two, one]", "reports[two, two]", "one", "two"},
                {"boss[one, two]", "reports[two, one]", "refused", "one"},
                {"boss[one, two]", "reports[one, one]", "refused", "refused"}}) {
            for (boolean bossFirst : new boolean[] {true, false}) {
                String mappings = mapping("M", "", one.text() + two.text() + "t::PP: Relational { AssociationMapping ( "
                        + (bossFirst ? c[0] : c[1]) + ": [t::DB]@Boss, " + (bossFirst ? c[1] : c[0])
                        + ": [t::DB]@Boss ) }\n");
                if (c[2] != null) {
                    asks(mappings, boss, c[2].equals("refused") ? c[2] : followed(c[2]));
                }
                asks(mappings, reports, c[3].equals("refused") ? c[3] : followed(c[3]));
            }
        }
        assertEquals("", wrong.toString());
    }
}
