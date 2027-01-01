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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The set a mapping's line goes to, on the database: the one it names, else its class's of the default id, whichever
 * set is starred and whichever mapping of the closure writes it (legend-engine's and legend-pure's rule, for a join
 * line, an association's and a model-to-model one alike). A mapping with further sets is asked what the same mapping
 * without them is asked, and must answer the same.
 */
@DisplayName("a line is read through the set it goes to: the one it names, else its class's of the default id")
@ExtendWith(LaneFloor.class)
class LineSetRowsTest {

    /** {@code S} holds the {@code T}s, {@code P} the {@code E}s and {@code Q} the {@code G}s, one join a property. */
    private static final String STORE = """
            ###Relational
            Database t::DB
            (
              Table S (K INTEGER PRIMARY KEY, PID INTEGER NOT NULL)
              Table P (ID INTEGER PRIMARY KEY, NAME VARCHAR(20) NOT NULL, SK INTEGER NOT NULL, GID INTEGER NOT NULL)
              Table Q (ID INTEGER PRIMARY KEY, TITLE VARCHAR(20) NOT NULL)
              Join SP (S.PID = P.ID)
              Join SPS (S.K = P.SK)
              Join PQ (P.GID = Q.ID)
            )
            """;

    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "S", List.of(Fixture.cells(1, 1), Fixture.cells(2, 2), Fixture.cells(3, 2)),
            "P", List.of(Fixture.cells(1, "a", 1, 1), Fixture.cells(2, "c", 1, 2), Fixture.cells(3, "d", 2, 1)),
            "Q", List.of(Fixture.cells(1, "b"), Fixture.cells(2, "f")));

    /** One kind of line: the model around the mappings, and the sets of T, E and G as it writes them. {@code mark} is
     *  what a set's text begins with; {@code e} and {@code g} are the ids the lines name, null for none. */
    private interface Kind {
        String model();

        /** The set of T, and the lines that are written outside the sets. */
        String t(String e, String g);

        String e(String head, String mark, String g);

        String g(String head, String mark);

        static String named(String id) {
            return id == null ? "" : "[" + id + "]";
        }
    }

    private static final String CLASSES = """
            ###Pure
            Class t::T { k: Integer[1]; e: t::E[1]; es: t::E[*]; }
            Class t::E { id: String[1]; g: t::G[1]; }
            Class t::G { label: String[1]; }
            """;

    private static final class Join implements Kind {
        @Override
        public String model() {
            return CLASSES + STORE + "###Mapping\n";
        }

        @Override
        public String t(String e, String g) {
            return "*t::T: Relational { ~mainTable [t::DB]S k: [t::DB]S.K, e" + Kind.named(e) + ": [t::DB]@SP, es"
                    + Kind.named(e) + ": [t::DB]@SPS }\n";
        }

        @Override
        public String e(String head, String mark, String g) {
            return head + ": Relational { ~mainTable [t::DB]P id: concat('" + mark + ":', [t::DB]P.NAME), g"
                    + Kind.named(g) + ": [t::DB]@PQ }\n";
        }

        @Override
        public String g(String head, String mark) {
            return head + ": Relational { ~mainTable [t::DB]Q label: concat('" + mark + ":', [t::DB]Q.TITLE) }\n";
        }
    }

    private static final class Association implements Kind {
        @Override
        public String model() {
            return """
                    ###Pure
                    Class t::T { k: Integer[1]; }
                    Class t::E { id: String[1]; }
                    Class t::G { label: String[1]; }
                    Association t::TE { e: t::E[1]; te: t::T[*]; }
                    Association t::TES { es: t::E[*]; tes: t::T[1]; }
                    Association t::EG { g: t::G[1]; eg: t::E[*]; }
                    """ + STORE + "###Mapping\n";
        }

        private static String pair(String source, String target) {
            return target == null ? "" : "[" + source + ", " + target + "]";
        }

        @Override
        public String t(String e, String g) {
            String back = e == null ? null : "t_T";
            return "*t::T: Relational { ~mainTable [t::DB]S k: [t::DB]S.K }\n"
                    + "t::TE: Relational { AssociationMapping ( e" + pair("t_T", e) + ": [t::DB]@SP, te" + pair(e, back)
                    + ": [t::DB]@SP ) }\n"
                    + "t::TES: Relational { AssociationMapping ( es" + pair("t_T", e) + ": [t::DB]@SPS, tes"
                    + pair(e, back) + ": [t::DB]@SPS ) }\n"
                    + "t::EG: Relational { AssociationMapping ( g" + pair(e, g) + ": [t::DB]@PQ, eg"
                    + pair(g, e) + ": [t::DB]@PQ ) }\n";
        }

        @Override
        public String e(String head, String mark, String g) {
            return head + ": Relational { ~mainTable [t::DB]P id: concat('" + mark + ":', [t::DB]P.NAME) }\n";
        }

        @Override
        public String g(String head, String mark) {
            return new Join().g(head, mark);
        }
    }

    private static final class ModelToModel implements Kind {
        @Override
        public String model() {
            return CLASSES + """
                    Class t::ST { k: Integer[1]; p: t::SE[1]; ps: t::SE[*]; }
                    Class t::SE { name: String[1]; q: t::SG[1]; }
                    Class t::SG { title: String[1]; }
                    """ + STORE + "###Mapping\n";
        }

        @Override
        public String t(String e, String g) {
            return """
                    *t::ST: Relational { ~mainTable [t::DB]S k: [t::DB]S.K, p: [t::DB]@SP, ps: [t::DB]@SPS }
                    *t::SE: Relational { ~mainTable [t::DB]P name: [t::DB]P.NAME, q: [t::DB]@PQ }
                    *t::SG: Relational { ~mainTable [t::DB]Q title: [t::DB]Q.TITLE }
                    """ + "*t::T: Pure { ~src t::ST k: $src.k, e" + Kind.named(e) + ": $src.p, es" + Kind.named(e)
                    + ": $src.ps }\n";
        }

        @Override
        public String e(String head, String mark, String g) {
            return head + ": Pure { ~src t::SE id: '" + mark + ":' + $src.name, g" + Kind.named(g) + ": $src.q }\n";
        }

        @Override
        public String g(String head, String mark) {
            return head + ": Pure { ~src t::SG label: '" + mark + ":' + $src.title }\n";
        }
    }

    /** The mappings asked, each by what it holds beside the sets its lines go to: those begin their text with {@code own}. */
    private static Map<String, String> mappings(Kind k) {
        Map<String, String> out = new LinkedHashMap<>();
        String lines = k.t(null, null);
        String own = k.e("t::E", "own", null) + k.g("t::G", "own");
        String alone = own.replace("t::E:", "*t::E:").replace("t::G:", "*t::G:");
        String starred = k.e("*t::E[e_starred]", "starred", null) + k.g("*t::G[g_starred]", "starred");
        out.put("nothing", mapping("M", "", lines + alone));
        out.put("a starred set", mapping("M", "", lines + own + starred));
        out.put("a starred set written first", mapping("M", "", starred + lines + own));
        out.put("a starred set of the mapping that includes it",
                mapping("Base", "", lines + alone) + mapping("M", "t::Base", starred));
        out.put("a starred set of a mapping included beside it", mapping("Base", "", lines + alone)
                + mapping("Beside", "", starred) + mapping("M", "t::Base, t::Beside", ""));
        String byName = k.t("e_own", "g_own") + k.e("t::E[e_own]", "own", "g_own") + k.g("t::G[g_own]", "own");
        String byDefault = k.e("t::E", "default", null) + k.g("t::G", "default");
        out.put("a starred set and the default id's, its lines naming theirs",
                mapping("M", "", byName + starred + byDefault));
        String byNameStarred = byName.replace("t::E[", "*t::E[").replace("t::G[", "*t::G[");
        out.put("the default id's, its lines naming theirs, starred", mapping("M", "", byNameStarred + byDefault));
        out.put("the default id's, starred, of the mapping that includes it, its lines naming theirs",
                mapping("Base", "", byNameStarred) + mapping("M", "t::Base",
                        byDefault.replace("t::E:", "*t::E:").replace("t::G:", "*t::G:")));
        return out;
    }

    private static String mapping(String name, String includes, String sets) {
        StringBuilder out = new StringBuilder("Mapping t::" + name + "\n(\n");
        for (String i : includes.isEmpty() ? new String[0] : includes.split(", ")) {
            out.append("include mapping ").append(i).append('\n');
        }
        return out.append(sets).append(")\n").toString();
    }

    /** Each query and its answer: {@code S} 1, 2, 3 have the {@code P}s a, c, c; the {@code P}s a, c and d the {@code Q}s
     *  b, f and b. */
    private static final Map<String, String> ANSWERS = new LinkedHashMap<>();

    /** What lite does not answer over a model-to-model line: a projection through two of them, and the value of one
     *  asked for whole. */
    private static final Map<String, String> TWO_HOPS = new LinkedHashMap<>();

    static {
        ANSWERS.put("t::T.all()->project(~[k: x|$x.k, id: x|$x.e.id])->sort(~k->ascending())",
                "[[1, own:a], [2, own:c], [3, own:c]]");
        ANSWERS.put("t::T.all()->filter(x|$x.k < 3)->project(~[k: x|$x.k, id: x|$x.es.id])"
                + "->sort([~k->ascending(), ~id->ascending()])", "[[1, own:a], [1, own:c], [2, own:d]]");
        ANSWERS.put("t::T.all()->filter(x|$x.e.id == 'own:a')->project(~[k: x|$x.k])", "[[1]]");
        ANSWERS.put("t::T.all()->groupBy([x|$x.e.id], [agg(x|$x.k, y|$y->sum())], ['id', 'n'])->sort('id')",
                "[[own:a, 1], [own:c, 5]]");
        ANSWERS.put("t::T.all()->sortBy(x|$x.e.id)->project(~[id: x|$x.e.id])", "[[own:a], [own:c], [own:c]]");
        ANSWERS.put("t::T.all()->filter(x|$x.k == 1)->graphFetch(#{t::T{k,e{id,g{label}}}}#)"
                + "->serialize(#{t::T{k,e{id,g{label}}}}#)",
                "[[{\"k\":1,\"e\":{\"id\":\"own:a\",\"g\":{\"label\":\"own:b\"}}}]]");
        ANSWERS.put("t::T.all()->filter(x|$x.k == 2)->graphFetch(#{t::T{k,es{id,g{label}}}}#)"
                + "->serialize(#{t::T{k,es{id,g{label}}}}#)",
                "[[{\"k\":2,\"es\":[{\"id\":\"own:d\",\"g\":{\"label\":\"own:b\"}}]}]]");
        ANSWERS.put("t::T.all()->filter(x|$x.e.id == 'own:a')->graphFetch(#{t::T{e{id}}}#)->serialize(#{t::T{e{id}}}#)",
                "[[{\"e\":{\"id\":\"own:a\"}}]]");
        TWO_HOPS.put("t::T.all()->project(~[k: x|$x.k, l: x|$x.e.g.label])->sort(~k->ascending())",
                "[[1, own:b], [2, own:f], [3, own:f]]");
        TWO_HOPS.put("t::T.all()->filter(x|$x.k < 3)->project(~[k: x|$x.k, id: x|$x.es.id, l: x|$x.es.g.label])"
                + "->sort([~k->ascending(), ~id->ascending()])",
                "[[1, own:a, own:b], [1, own:c, own:f], [2, own:d, own:b]]");
        TWO_HOPS.put("t::T.all()->filter(x|$x.e.g.label == 'own:f')->project(~[k: x|$x.k])->sort(~k->ascending())",
                "[[2], [3]]");
        TWO_HOPS.put("t::T.all()->filter(x|$x.es->exists(y|$y.id == 'own:c'))->project(~[k: x|$x.k])", "[[1]]");
        TWO_HOPS.put("t::T.all()->filter(x|$x.es->exists(y|$y.g.label == 'own:b'))->project(~[k: x|$x.k])"
                + "->sort(~k->ascending())", "[[1], [2]]");
        TWO_HOPS.put("t::T.all()->filter(x|$x.es->isEmpty())->project(~[k: x|$x.k])", "[[3]]");
        TWO_HOPS.put("t::T.all()->project(~[k: x|$x.k, n: x|$x.es->size()])->sort(~k->ascending())",
                "[[1, 2], [2, 1], [3, 0]]");
        TWO_HOPS.put("t::T.all()->map(x|$x.e)->project(~[id: x|$x.id])->sort(~id->ascending())",
                "[[own:a], [own:c], [own:c]]");
    }

    private static final String RUNTIME = """
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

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

    private String answer(String model, String query) {
        try {
            return String.valueOf(Lean.run(model, query, "t::RT", conn).rows());
        } catch (RuntimeException refused) {
            return refused.getClass().getSimpleName() + ": " + String.valueOf(refused.getMessage()).split("\n")[0];
        }
    }

    @Test
    @DisplayName("whichever sets stand beside it, and whichever mapping writes them")
    void aLineGoesToItsOwnSet() {
        StringBuilder wrong = new StringBuilder();
        Map<String, Kind> kinds = new LinkedHashMap<>();
        kinds.put("a join's line", new Join());
        kinds.put("an association's", new Association());
        kinds.put("a model-to-model line", new ModelToModel());
        kinds.forEach((kindName, kind) -> mappings(kind).forEach((beside, mapping) -> {
            Map<String, String> asked = new LinkedHashMap<>(ANSWERS);
            if (!(kind instanceof ModelToModel)) {
                asked.putAll(TWO_HOPS);
            }
            asked.forEach((query, expected) -> {
                String answer = answer(kind.model() + mapping + RUNTIME, query);
                if (!expected.equals(answer)) {
                    wrong.append(kindName).append(", beside ").append(beside).append(": ").append(query)
                            .append("\n  answers  ").append(answer).append("\n  expected ").append(expected).append('\n');
                }
            });
        }));
        assertEquals("", wrong.toString());
    }

    private void answers(String expected, String model, String query) {
        assertEquals(expected, answer(model + RUNTIME, query), query);
    }

    private void refuses(String said, String model, String query) {
        String answer = answer(model + RUNTIME, query);
        assertTrue(answer.contains(said), query + ": " + answer);
    }

    @Test
    @DisplayName("a default set that is a union is read whole, a starred union beside a default set not at all")
    void aUnionIsASetToo() {
        Join k = new Join();
        String members = k.e("t::E[one]", "one", null) + k.e("t::E[two]", "two", null) + "*" + k.g("t::G", "own");
        String union = ": Operation { meta::pure::router::operations::"
                + "union_OperationSetImplementation_1__SetImplementation_MANY_(one, two) }\n";
        String ids = "t::T.all()->filter(x|$x.k == 1)->project(~[id: x|$x.es.id])->sort(~id->ascending())";
        answers("[[one:a], [one:c], [two:a], [two:c]]", k.model() + mapping("M", "",
                k.t(null, null) + members + "t::E" + union + k.e("*t::E[starred]", "starred", null)), ids);
        answers("[[own:a], [own:c]]", k.model() + mapping("M", "",
                k.t(null, null) + members + "*t::E[both]" + union + k.e("t::E", "own", null)), ids);
        // the set of the default id a member of the starred union
        answers("[[own:a], [own:c]]", k.model() + mapping("M", "", k.t(null, null) + members.replace("t::E[two]", "t::E[spare]")
                + "*t::E[both]" + union.replace("(one, two)", "(one, t_E)") + k.e("t::E", "own", null)), ids);
    }

    @Test
    @DisplayName("several lines of a property reach the class's root: a line that names no set is one to the default "
            + "id's, a set that extends a member of the root counts as the member")
    void severalLinesReachTheRoot() {
        Join k = new Join();
        String sets = k.e("t::E[one]", "one", null) + k.e("t::E[two]", "two", null) + "*" + k.g("t::G", "own");
        String union = "*t::E[both]: Operation { meta::pure::router::operations::"
                + "union_OperationSetImplementation_1__SetImplementation_MANY_(%s) }\n";
        String ids = "t::T.all()->filter(x|$x.k == 1)->project(~[id: x|$x.es.id])->sort(~id->ascending())";
        String tree = "t::T.all()->filter(x|$x.k == 3)->graphFetch(#{t::T{es{id}}}#)->serialize(#{t::T{es{id}}}#)";

        String unnamed = twoLines("es", "es[two]") + sets + k.e("t::E", "own", null);
        answers("[[own:a], [two:a], [two:c]]", k.model() + mapping("M", "", unnamed + union.formatted("t_E, two")), ids);
        answers("[[{\"es\":[{\"id\":\"own:c\"}]}]]", k.model() + mapping("M", "",
                unnamed + union.formatted("t_E, two")), tree);
        answers("[[own:a]]", k.model() + mapping("M", "", unnamed.replace("t::E:", "*t::E:")), ids);

        String extending = twoLines("es[first]", "es[second]") + sets + "t::E[first] extends [one]: Relational { }\n"
                + "t::E[second] extends [two]: Relational { }\n" + union.formatted("one, two");
        answers("[[one:a], [two:a], [two:c]]", k.model() + mapping("M", "", extending), ids);

        String outside = twoLines("es[one]", "es[two]") + sets + k.e("t::E[third]", "third", null)
                + k.e("t::E[fourth]", "fourth", null) + union.formatted("third, fourth");
        refuses("pins a set outside the class's root", k.model() + mapping("M", "", outside), ids);
        refuses("pins a set outside the class's root", k.model() + mapping("M", "", outside), tree);
    }

    /** The set of T whose {@code es} has two lines, the {@code P} it points to and those that point to it. */
    private static String twoLines(String first, String second) {
        return "*t::T: Relational { ~mainTable [t::DB]S k: [t::DB]S.K, e: [t::DB]@SP, " + first + ": [t::DB]@SP, "
                + second + ": [t::DB]@SPS }\n";
    }

    @Test
    @DisplayName("a value is read from its own row: a subclass's, handed to a set of its superclass")
    void aSubclassesValueIsItsOwnRow() {
        for (String superclass : List.of("*t::Up: Relational { ~mainTable [t::DB]P name: [t::DB]P.NAME }\n", "")) {
            handedOn("""
                    *t::Src: Relational { ~mainTable [t::DB]P k: [t::DB]P.ID, q: [t::DB]@PQ }
                    *t::Down: Relational { ~mainTable [t::DB]Q name: [t::DB]Q.TITLE }
                    """ + superclass, "own:b", "own:f", "q");
        }
    }

    @Test
    @DisplayName("a value is read from the set its line names, also where lite does not realize the starred one")
    void aValueNeedsNoStarredSet() {
        handedOn("""
                *t::Src: Relational { ~mainTable [t::DB]P k: [t::DB]P.ID, u[two]: [t::DB]@PQ }
                *t::Up[merged]: Operation { meta::pure::router::operations::merge_OperationSetImplementation_1__SetImplementation_MANY_([one, two], {a: t::Up[1], b: t::Up[1]|true}) }
                t::Up[one]: Relational { ~mainTable [t::DB]Q name: concat('one:', [t::DB]Q.TITLE) }
                t::Up[two]: Relational { ~mainTable [t::DB]Q name: concat('two:', [t::DB]Q.TITLE) }
                """, "own:two:b", "own:two:f", "u");
    }

    /** Asks for the object each {@code P} hands on through {@code property}: {@code b}, {@code f} and {@code b}. */
    private void handedOn(String sets, String b, String f, String property) {
        String model = CLASSES + """
                Class t::Up { name: String[1]; }
                Class t::Down extends t::Up { }
                Class t::Src { k: Integer[1]; q: t::Down[1]; u: t::Up[1]; }
                """ + STORE + "###Mapping\n" + mapping("M", "", sets + "*t::T: Pure { ~src t::Src k: $src.k, e: $src."
                + property + " }\n*t::E: Pure { ~src t::Up id: 'own:' + $src.name }\n");
        answers("[[1, " + b + "], [2, " + f + "], [3, " + b + "]]", model,
                "t::T.all()->project(~[k: x|$x.k, id: x|$x.e.id])->sort(~k->ascending())");
        answers("[[{\"e\":{\"id\":\"" + f + "\"}}]]", model,
                "t::T.all()->filter(x|$x.k == 2)->graphFetch(#{t::T{e{id}}}#)->serialize(#{t::T{e{id}}}#)");
    }

    @Test
    @DisplayName("a value is read from its own row: the source itself, handed to a set of its superclass")
    void theSourceItselfIsItsOwnRow() {
        String model = CLASSES + """
                Class t::Up { name: String[1]; }
                Class t::Down extends t::Up { k: Integer[1]; }
                """ + STORE + "###Mapping\n" + mapping("M", "", """
                *t::Up: Relational { ~mainTable [t::DB]P name: [t::DB]P.NAME }
                *t::Down: Relational { ~mainTable [t::DB]Q k: [t::DB]Q.ID, name: [t::DB]Q.TITLE }
                *t::T: Pure { ~src t::Down k: $src.k, e: $src }
                *t::E: Pure { ~src t::Up id: 'own:' + $src.name }
                """);
        String ids = "t::T.all()->project(~[k: x|$x.k, id: x|$x.e.id])->sort(~k->ascending())";
        answers("[[1, own:b], [2, own:f]]", model, ids);
        answers("[[2]]", model, "t::T.all()->filter(x|$x.e.id == 'own:f')->project(~[k: x|$x.k])");
        // a set with a filter of its own has not every row
        answers("[[1, own:b], [2, null]]",
                model.replace("~src t::Up id", "~src t::Up ~filter $src.name == 'b' id"), ids);
    }

    @Test
    @DisplayName("a line to a set lite does not realize is refused, never read from the starred one")
    void anUnrealizedSetIsRefused() {
        ModelToModel k = new ModelToModel();
        String merge = "t::E: Operation { meta::pure::router::operations::"
                + "merge_OperationSetImplementation_1__SetImplementation_MANY_([one, two], {a: t::SE[1], b: t::SE[1]|true}) }\n";
        String model = k.model() + mapping("M", "", k.t(null, null) + merge + k.e("t::E[one]", "one", null)
                + k.e("t::E[two]", "two", null) + k.e("*t::E[starred]", "starred", null) + "*" + k.g("t::G", "own"));
        refuses("set 't_E' is not mapped", model, "t::T.all()->project(~[id: x|$x.e.id])");
        refuses("set 't_E' is not mapped", model, "t::T.all()->graphFetch(#{t::T{e{id}}}#)->serialize(#{t::T{e{id}}}#)");
    }

    @Test
    @DisplayName("a union's members each lead to the set their own line names, in a table as in a graph fetch")
    void aUnionsMembersRouteApart() {
        ModelToModel k = new ModelToModel();
        String one = k.t("e_one", null), two = k.t("e_two", null);
        String model = k.model() + mapping("M", "", one.replace("*t::T: ", "t::T[one]: ")
                + two.substring(two.indexOf("*t::T: ")).replace("*t::T: ", "t::T[two]: ")
                + "*t::T: Operation { meta::pure::router::operations::"
                + "union_OperationSetImplementation_1__SetImplementation_MANY_(one, two) }\n"
                + k.e("t::E[e_one]", "one", null) + k.e("*t::E[e_two]", "two", null) + "*" + k.g("t::G", "own"));
        answers("[[1, one:a], [1, two:a], [2, one:c], [2, two:c], [3, one:c], [3, two:c]]", model,
                "t::T.all()->project(~[k: x|$x.k, id: x|$x.e.id])->sort([~k->ascending(), ~id->ascending()])");
        answers("[[{\"e\":{\"id\":\"one:a\"}}], [{\"e\":{\"id\":\"two:a\"}}]]", model,
                "t::T.all()->filter(x|$x.k == 1)->sortBy(x|$x.e.id->toOne())"
                        + "->graphFetch(#{t::T{e{id}}}#)->serialize(#{t::T{e{id}}}#)");
    }
}
