package com.legend.resolver;

import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;

import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M-H4a &mdash; the GRAPH-serialize envelope (SNAPSHOT): implicit serialize
 * for bare class roots (leaf-only scalar tree, plan &sect;E10) and explicit
 * {@code graphFetch(...)->serialize(...)} with nested to-one / to-many
 * children as correlated JSON subqueries. Executed end to end &mdash; the
 * pins are on the JSON payload, DuckDB-produced.
 */
class ResolveSerializeTest {

    private static final String MODEL = """
            Class m::Person { name: String[1]; age: Integer[1]; }
            Class m::Firm { legal: String[1]; }
            Association m::Emp { employer: m::Firm[0..1]; staff: m::Person[*]; }
            Class m::Office { legal: String[1]; staff: m::Person[*]; hasAnn: Boolean[1]; }
            ###Relational
            Database s::DB (
              Table P (NAME VARCHAR(50), AGE INTEGER, FID INTEGER)
              Table F (ID INTEGER, LEGAL VARCHAR(50))
              Join PF (P.FID = F.ID)
            )
            ###Mapping
            Mapping m::M (
              *m::Person: Relational { ~mainTable [s::DB] P
                name: P.NAME, age: P.AGE }
              *m::Firm: Relational { ~mainTable [s::DB] F legal: F.LEGAL }
              m::Emp: Relational { AssociationMapping ( employer: [s::DB] @PF, staff: [s::DB] @PF ) }
              *m::Office: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(acme, others) }
              m::Office[acme]: Pure { ~src m::Firm ~filter $src.legal == 'ACME'
                legal: $src.legal, staff: $src.staff, hasAnn: $src.staff->filter(p|$p.age > 28).name == 'Ann' }
              m::Office[others]: Pure { ~src m::Firm ~filter $src.legal != 'ACME'
                legal: $src.legal, staff: $src.staff, hasAnn: $src.staff->filter(p|$p.age > 28).name == 'Ann' }
            )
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
            st.execute("CREATE TABLE P (NAME VARCHAR, AGE INTEGER, FID INTEGER)");
            st.execute("INSERT INTO P VALUES ('Ann', 30, 1), ('Bob', 40, NULL),"
                    + " ('Cat', 25, 1)");
            st.execute("CREATE TABLE F (ID INTEGER, LEGAL VARCHAR)");
            // the NULL-key firm: SQL join semantics say a NULL FK never
            // matches a NULL key — the null-safe filter-equal arm would
            // pair Bob (FID NULL) with it (the dormant correlation bug)
            st.execute("INSERT INTO F VALUES (1, 'ACME'), (2, 'Empty Corp'),"
                    + " (NULL, 'Ghost')");
        }
    }

    @AfterAll
    static void tearDown() {
        conn.close();
    }

    private String graph(String query) {
        return graph(MODEL, query);
    }

    private String graph(String model, String query) {
        Lean.Result r = Lean.run(model, query, "m::RT", conn);
        assertEquals(com.legend.executionplan.ExecutionPlan.TdsResult.Shape.OBJECTS, r.shape(),
                "a serialize/bare-class root must produce the GRAPH shape");
        return r.json();
    }

    @Test
    @DisplayName("27: BARE class root — implicit serialize, scalar leaves only")
    void bareRootImplicitSerialize() {
        String json = graph("m::Person.all()");
        assertTrue(json.contains("\"name\":\"Ann\"") && json.contains("\"age\":30"), json);
        assertTrue(json.startsWith("[") && json.endsWith("]"),
                "SNAPSHOT aggregates all rows into ONE JSON array: " + json);
        assertTrue(json.contains("Bob") && json.contains("Cat"), json);
    }

    @Test
    @DisplayName("28: explicit serialize with a leaf subset — pruned by construction")
    void explicitSerializeLeafSubset() {
        String json = graph("m::Person.all()->sortBy(p|$p.name)"
                + "->graphFetch(#{m::Person{name}}#)->serialize(#{m::Person{name}}#)"
                + "");
        assertEquals("[{\"name\":\"Ann\"},{\"name\":\"Bob\"},{\"name\":\"Cat\"}]", json);
        assertFalse(json.contains("age"), "un-fetched leaves must not serialize: " + json);
    }

    @Test
    @DisplayName("29: to-ONE child — nested object; NULL FK serializes null")
    void toOneChild() {
        String json = graph("m::Person.all()->sortBy(p|$p.name)"
                + "->graphFetch(#{m::Person{name, employer{legal}}}#)"
                + "->serialize(#{m::Person{name, employer{legal}}}#)");
        assertTrue(json.contains("\"employer\":{\"legal\":\"ACME\"}"), json);
        assertTrue(json.contains("\"name\":\"Bob\",\"employer\":null"),
                "no-employer row serializes null, not a missing key: " + json);
    }

    @Test
    @DisplayName("30: to-MANY child — nested array; empty collection is [], not null")
    void toManyChild() {
        String json = graph("m::Firm.all()->sortBy(f|$f.legal)"
                + "->graphFetch(#{m::Firm{legal, staff{name}}}#)"
                + "->serialize(#{m::Firm{legal, staff{name}}}#)");
        assertTrue(json.contains("\"legal\":\"ACME\""), json);
        assertTrue(json.contains("{\"name\":\"Ann\"}") && json.contains("{\"name\":\"Cat\"}"),
                "ACME's two staff serialize as array elements: " + json);
        assertTrue(json.contains("\"legal\":\"Empty Corp\",\"staff\":[]"),
                "an empty to-many is the EMPTY ARRAY, never null: " + json);
        assertTrue(json.contains("\"legal\":\"Ghost\",\"staff\":[]"),
                "a NULL-keyed row must not acquire NULL-FK children"
                        + " (SQL join semantics — toOneJoinEquals): " + json);
    }

    @Test
    @DisplayName("31: filter below the fetch — the resolver machinery composes")
    void filterThenSerialize() {
        String json = graph("m::Person.all()->filter(p|$p.age > 28)"
                + "->sortBy(p|$p.name)"
                + "->graphFetch(#{m::Person{name}}#)->serialize(#{m::Person{name}}#)"
                + "");
        assertEquals("[{\"name\":\"Ann\"},{\"name\":\"Bob\"}]", json);
    }

    @Test
    @DisplayName("a list the query filters, below the fetch: a question about it is answered, rows it tells are refused")
    void aFilteredListBelowTheFetch() {
        String staff = "$f.staff->filter(p|$p.age > 28)";
        String one = "filter(f|" + staff + "->size() == 1)";
        // a test of a list of which nothing is kept is nothing, not false: it would leave out a firm that is to be kept
        String ann = "(" + staff + ".name == 'Ann')";
        List<String> tellings = List.of("filter(f|" + ann + ")", "filter(f|!" + ann + ")", "filter(f|" + staff + ".name != 'Ann')",
                "filter(f|" + ann + " == false)", "filter(f|false == " + ann + ")", "filter(f|eq(" + ann + ", false))",
                "filter(f|" + ann + "->in([false]))", "filter(f|" + ann + "->toString() == 'false')",
                "filter(f|" + ann + " == ($f.legal == 'ACME'))", "filter(f|xor(" + ann + ", true))", "sortBy(f|" + ann + ")");
        String acme = "{\"legal\":\"ACME\"}";
        // one list, two put together, and a class merged from two sets, whose tree may read a line that is worked out
        for (List<String> asked : List.of(List.of("m::Firm.all()", "m::Firm{legal}", acme),
                List.of("m::Firm.all()->concatenate(m::Firm.all())", "m::Firm{legal}", acme + "," + acme),
                List.of("m::Office.all()", "m::Office{legal}", acme),
                List.of("m::Office.all()", "m::Office{legal,hasAnn}", "{\"legal\":\"ACME\",\"hasAnn\":true}"))) {
            String tree = "(#{" + asked.get(1) + "}#)";
            for (String fetch : List.of("->graphFetch" + tree + "->serialize" + tree, "->serialize" + tree)) {
                for (String place : List.of("->%s", "->%s->sortBy(f|$f.legal)", "->sortBy(f|$f.legal)->%s->take(9)",
                        "->sortBy(f|$f.legal)->take(9)->%s")) {
                    String kept = asked.get(0) + place.formatted(one) + fetch;
                    if (tree.contains("hasAnn") && place.contains("take")) {
                        assertRefused(kept);   // the line reads a list as a value, of the objects a cut leaves
                    } else {
                        assertEquals("[" + asked.get(2) + "]", graph(kept), kept);
                    }
                    tellings.forEach(told -> assertRefused(asked.get(0) + place.formatted(told) + fetch));
                }
                if (asked.get(0).startsWith("m::Office")) {
                    for (String told : List.of("filter(f|$f.hasAnn == false)", "filter(f|!$f.hasAnn)", "sortBy(f|$f.hasAnn)")) {
                        assertRefused(asked.get(0) + "->" + told + fetch);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("a class merged from two sets of a class that is merged itself, eight deep: each layer's lists are asked once")
    void mergedClassesOnTopOfEachOther() {
        StringBuilder classes = new StringBuilder();
        StringBuilder sets = new StringBuilder();
        String from = "m::Firm";
        for (int i = 1; i <= 8; i++) {
            String layer = "m::Layer" + i;
            classes.append("Class ").append(layer).append(" { legal: String[1]; }\n");
            sets.append("*").append(layer).append(": Operation { meta::pure::router::operations::"
                    + "union_OperationSetImplementation_1__SetImplementation_MANY_(acme" + i + ", others" + i + ") }\n");
            for (List<String> set : List.of(List.of("acme", "=="), List.of("others", "!="))) {
                sets.append(layer).append("[").append(set.get(0)).append(i).append("]: Pure { ~src ").append(from)
                        .append(" ~filter $src.legal ").append(set.get(1)).append(" 'ACME' legal: $src.legal }\n");
            }
            from = layer;
        }
        String model = MODEL.replace("Class m::Office", classes + "Class m::Office")
                .replace("*m::Office:", sets + "*m::Office:");
        String query = "m::Layer8.all()->sortBy(f|$f.legal)->take(2)->serialize(#{m::Layer8{legal}}#)";
        // a check that asks every layer more than once asks the lowest tens of thousands of times here
        assertEquals("[{\"legal\":\"ACME\"},{\"legal\":\"Empty Corp\"}]",
                assertTimeoutPreemptively(Duration.ofSeconds(60), () -> graph(model, query)));
    }

    private void assertRefused(String query) {
        assertThrows(NotImplementedException.class, () -> graph(query), query);
    }
}
