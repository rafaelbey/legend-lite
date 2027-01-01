// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.builtin.DynaFn;
import com.legend.compiler.spec.edition.Edition;
import com.legend.error.MappingResolutionException;
import com.legend.error.ModelException;
import com.legend.executionplan.ExecutionPlan;
import com.legend.model.RelationalOperation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ONE WALK DECIDES A SET AND BUILDS IT ({@link SetWalk}, {@link MappingNormalizer#relationCols}): what the load finds
 * good is built, so a mapping is refused by its load or by nothing, and a hop of a chain is the join it takes.
 */
class SetWalkTest {

    /** A set over {@code m::D0}'s table {@code T} whose lines besides {@code n} are {@code lines}, the tables and joins
     *  {@code more} beside the table, and {@code databases}. */
    private static String model(String more, String lines, String databases) {
        return """
                Class m::P { n: String[1]; a: String[0..1]; b: String[0..1]; }
                ###Relational
                Database m::D0
                (
                  Table T (ID INTEGER PRIMARY KEY, N VARCHAR(10), X INTEGER, Y INTEGER)
                )
                ###Mapping
                Mapping m::M ( *m::P: Relational { ~mainTable [m::D0] T  n: [m::D0] T.N } )
                """.replace("Y INTEGER)\n", "Y INTEGER)\n" + more).replace("T.N }", "T.N, " + lines + " }") + databases;
    }

    private static List<String> refusals(String model) {
        return Compiler.compileFailures(model, Edition.LITE).stream().map(RuntimeException::toString).toList();
    }

    private static String sql(String model) {
        return sql(model, "n: x|$x.n, a: x|$x.a, b: x|$x.b");
    }

    private static String sql(String model, String columns) {
        String runtime = """
                ###Connection
                RelationalDatabaseConnection m::C { store: m::D0; type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime m::RT
                {
                  mappings: [m::M];
                  connections: [ m::D0: [ c0: m::C ], m::D1: [ c1: m::C ], m::D2: [ c2: m::C ] ];
                }
                """;
        ExecutionPlan plan = Compiler.query(Compiler.compileModel(model + runtime),
                "|m::P.all()->project(~[" + columns + "])->from(m::M, m::RT)").executionPlan("m::RT");
        return ((ExecutionPlan.TdsResult) plan.root()).sql().statement().replaceAll("\\s+", " ");
    }

    private static final String D1 = """
            ###Relational
            Database m::D1
            (
              include m::D0
              Table T1 (ID INTEGER PRIMARY KEY, C VARCHAR(10))
              Join J(T.X = T1.ID)
            )
            """;

    @Test
    void joinsOfOneNameInTwoDatabasesAreTwoJoins() {
        String model = model("", "a: [m::D1] @J | T1.C, b: [m::D2] @J | T2.C", D1 + """
                ###Relational
                Database m::D2
                (
                  include m::D0
                  Table T2 (ID INTEGER PRIMARY KEY, C VARCHAR(10))
                  Join J(T.Y = T2.ID)
                )
                """);
        assertEquals(List.of(), refusals(model));
        assertEquals("SELECT t0.N AS n, t1.C AS a, t2.C AS b FROM T AS t0 LEFT OUTER JOIN T1 AS t1 ON t0.X = t1.ID"
                + " LEFT OUTER JOIN T2 AS t2 ON t0.Y = t2.ID", sql(model));
    }

    @Test
    void aChainGoesOnFromItsOwnFirstJoin() {
        String model = model("", "a: [m::D1] @J | T1.C, b: [m::D2] @J > @K | T3.C", D1 + """
                ###Relational
                Database m::D2
                (
                  include m::D0
                  Table T2 (ID INTEGER PRIMARY KEY, Z INTEGER)
                  Table T3 (ID INTEGER PRIMARY KEY, C VARCHAR(10))
                  Join J(T.Y = T2.ID)
                  Join K(T2.Z = T3.ID)
                )
                """);
        assertEquals(List.of(), refusals(model));
        assertEquals("SELECT t0.N AS n, t1.C AS a, t3.C AS b FROM T AS t0 LEFT OUTER JOIN T1 AS t1 ON t0.X = t1.ID"
                + " LEFT OUTER JOIN T2 AS t2 ON t0.Y = t2.ID LEFT OUTER JOIN T3 AS t3 ON t2.Z = t3.ID", sql(model));
    }

    @Test
    void aJoinTwoDatabasesIncludeIsOneJoin() {
        String model = model("Table T1 (ID INTEGER PRIMARY KEY, C VARCHAR(10), E VARCHAR(10)) Join J(T.X = T1.ID)\n",
                "a: [m::D1] @J | T1.C, b: [m::D2] @J | T1.E", """
                ###Relational
                Database m::D1 ( include m::D0 )
                Database m::D2 ( include m::D0 )
                """);
        assertEquals(List.of(), refusals(model));
        assertEquals("SELECT t0.N AS n, t1.C AS a, t1.E AS b FROM T AS t0 LEFT OUTER JOIN T1 AS t1 ON t0.X = t1.ID",
                sql(model));
    }

    /** {@code firm: @GF} starts at another table than the set's, which no rule refuses beside a line that names a
     *  set; the named line goes to a subclass's set and is never read. */
    /** The model's mapping under the filter {@code name} of {@code m::D1}, over a view whose columns join; a join of
     *  {@code m::D2} has the name of one of them. */
    private static String filtered(String name, String lines) {
        return model("", lines, """
                ###Relational
                Database m::D1
                (
                  include m::D0
                  Table T1 (ID INTEGER PRIMARY KEY, C VARCHAR(10), Z INTEGER)
                  Table T3 (ID INTEGER PRIMARY KEY, C VARCHAR(10))
                  Join J(T.X = T1.ID)
                  Join K(T1.Z = T3.ID)
                  View V ( id: T.ID PRIMARY KEY, c: @J | T1.C, d: @J > @K | T3.C )
                  View W ( id: V.id PRIMARY KEY, d: V.d )
                  Filter C(V.c = 'x')
                  Filter D(V.d = 'x')
                  Filter E(W.d = 'x')
                  Filter G(T.N = 'g')
                )
                Database m::D2
                (
                  include m::D0
                  Table T2 (ID INTEGER PRIMARY KEY, C VARCHAR(10))
                  Join J(T.Y = T2.ID)
                )
                """).replace("~mainTable", "~filter [m::D1] " + name + " ~mainTable");
    }

    @Test
    void aFilterReadsAViewsColumnThroughTheJoinsALineTakes() {
        String joined = " FROM T AS t0 LEFT OUTER JOIN T1 AS t1 ON t0.X = t1.ID";
        String both = joined + " LEFT OUTER JOIN T3 AS t2 ON t1.Z = t2.ID";
        assertEquals("SELECT t0.N AS n, t1.C AS a, t0.N AS b" + joined + " WHERE t1.C = 'x'",
                sql(filtered("C", "a: [m::D1] @J | T1.C, b: [m::D0] T.N")));
        assertEquals("SELECT t0.N AS n, t1.C AS a, t0.N AS b" + both + " WHERE t2.C = 'x'",
                sql(filtered("D", "a: [m::D1] @J | T1.C, b: [m::D0] T.N")));
        assertEquals("SELECT t0.N AS n, t2.C AS a, t0.N AS b" + both + " WHERE t1.C = 'x'",
                sql(filtered("C", "a: [m::D1] @J > @K | T3.C, b: [m::D0] T.N")));
        assertEquals("SELECT t0.N AS n, t2.C AS a, t0.N AS b" + both + " WHERE t2.C = 'x'",
                sql(filtered("E", "a: [m::D1] @J > @K | T3.C, b: [m::D0] T.N")));
    }

    @Test
    void aFilterTakesTheJoinsOfAViewsColumnThatNoLineTakes() {
        String lines = "a: [m::D0] T.N, b: [m::D0] T.N";
        String filtered = "SELECT t0.N AS n, t0.N AS a, t0.N AS b FROM T AS t0 LEFT OUTER JOIN T1 AS t1 ON t0.X = t1.ID"
                + " WHERE t1.C = 'x'";
        assertEquals(filtered, sql(filtered("C", lines)));
        // a set with no line of its own is read from the set it extends, but for a filter that joins
        assertEquals(filtered, sql(filtered("C", lines).replace("*m::P: Relational { ~filter [m::D1] C ~mainTable",
                "*m::P[q] extends [p]: Relational { ~filter [m::D1] C } m::P[p]: Relational { ~mainTable")));
    }

    /** A row of the table has no value in such a view: legend-engine writes the view's alias, which nothing joins. */
    @Test
    void aFilterOverAViewThatFiltersOrAggregatesIsAGapOfTheQueryAlone() {
        String lines = "a: [m::D1] @J | T1.C, b: [m::D0] T.N", plain = "( id: T.ID PRIMARY KEY, c: @J | T1.C,";
        for (List<String> view : List.of(
                List.of("( ~filter G id: T.ID PRIMARY KEY, c: @J | T1.C,", "has a ~filter of its own"),
                List.of("( ~groupBy (T.ID) id: T.ID PRIMARY KEY, c: max(@J | T1.C),", "aggregates it"),
                List.of("( ~groupBy (T.ID) id: T.ID PRIMARY KEY, c: concat(max(@J | T1.C), 'z'),", "aggregates it"),
                List.of("( ~groupBy (T.ID) id: T.ID PRIMARY KEY, c: joinStrings(@J | T1.C, ','),", "aggregates it"),
                List.of("( id: T.ID PRIMARY KEY, c: joinStrings([max(T.N), 'q'], ','),", "aggregates it"),
                List.of("( id: max(T.ID) PRIMARY KEY, c: max(@J | T1.C),", "aggregates it"),
                List.of("( ~groupBy (T.X) id: T.X PRIMARY KEY, c: @J | T1.C,", "groups by other columns"),
                List.of("( ~groupBy (T.X) id: T.X PRIMARY KEY, c: concat(T.X, T.N),", "groups by other columns"))) {
            String model = filtered("C", lines).replace(plain, view.get(0));
            assertEquals(List.of(), refusals(model));
            var refused = assertThrows(MappingResolutionException.class, () -> sql(model));
            assertTrue(refused.getMessage().contains("reads column 'c' of view 'V', which " + view.get(1)),
                    refused::getMessage);
        }
        assertThrows(MappingResolutionException.class, () -> sql(filtered("E", lines).replace(plain,
                "( ~filter G id: T.ID PRIMARY KEY, c: @J | T1.C,")));
    }

    @Test
    void aFilterReadsAViewsColumnThatIsARowsOwn() {
        String lines = "a: [m::D0] T.N, b: [m::D0] T.N", plain = "( id: T.ID PRIMARY KEY, c: @J | T1.C,";
        String from = "SELECT t0.N AS n, t0.N AS a, t0.N AS b FROM T AS t0", joined = from
                + " LEFT OUTER JOIN T1 AS t1 ON t0.X = t1.ID";
        for (List<String> view : List.of(
                List.of("( ~groupBy (T.N, T.X, T.Y) id: T.N PRIMARY KEY,"
                        + " c: case(and(isEmpty(T.N), equal(max(T.X, T.Y), 1)), 'x', 'y'),",
                        from + " WHERE CASE WHEN t0.N IS NULL AND greatest(t0.X, t0.Y) = 1 THEN 'x' ELSE 'y' END = 'x'"),
                List.of("( ~groupBy (T.N, @J | T1.C) id: T.N PRIMARY KEY, c: concat(@J | T1.C, 'z'),",
                        joined + " WHERE concat(t1.C, 'z') = 'x'"),
                List.of("( ~distinct id: T.ID PRIMARY KEY, c: @J | T1.C,", joined + " WHERE t1.C = 'x'"),
                List.of("( id: T.ID PRIMARY KEY, c: joinStrings([T.N, 'q'], ','),",
                        from + " WHERE coalesce(list_aggregate([t0.N, 'q'], 'string_agg', ','), '') = 'x'"))) {
            assertEquals(view.get(1), sql(filtered("C", lines).replace(plain, view.get(0))));
        }
    }

    /** Of the engine's functions whose Pure function takes a collection, the ones whose SQL reduces rows. */
    @Test
    void theCallsThatAggregate() {
        Set<String> aggregating = new TreeSet<>();
        for (DynaFn fn : DynaFn.values()) {
            if (GroupBySynthesis.aggregates(new RelationalOperation.FunctionCall("concat", List.of(
                    new RelationalOperation.FunctionCall(fn.dynaName(), List.of(
                            new RelationalOperation.ColumnRef(null, "T", "X"))))))) {
                aggregating.add(fn.dynaName());
            }
        }
        assertEquals("[average, corr, count, covarPopulation, covarSample, distinct, first, joinStrings, last, max,"
                + " maxBy, median, min, minBy, mode, percentile, size, stdDevPopulation, stdDevSample, sum, variance,"
                + " variancePopulation, varianceSample]", aggregating.toString());
    }

    @Test
    void aFilterTakesItsOwnDatabasesJoinBesideALinesOfTheSameName() {
        assertEquals("SELECT t0.N AS n, t1.C AS a, t0.N AS b FROM T AS t0 LEFT OUTER JOIN T2 AS t1 ON t0.Y = t1.ID"
                        + " LEFT OUTER JOIN T1 AS t2 ON t0.X = t2.ID WHERE t2.C = 'x'",
                sql(filtered("C", "a: [m::D2] @J | T2.C, b: [m::D0] T.N")));
    }

    @Test
    void aLineThatIsNeverReadStillRoutesItsProperty() {
        assertEquals(List.of(), refusals("""
                Class m::Firm { n: String[1]; }
                Class m::Bank extends m::Firm { b: String[0..1]; }
                Class m::P { n: String[1]; firm: m::Firm[*]; }
                ###Relational
                Database m::D0
                (
                  Table T (ID INTEGER PRIMARY KEY, N VARCHAR(10), X INTEGER)
                  Table F (ID INTEGER PRIMARY KEY, N VARCHAR(10))
                  Table G (ID INTEGER PRIMARY KEY, N VARCHAR(10), F INTEGER)
                  Join TG(T.X = G.ID)
                  Join GF(G.F = F.ID)
                )
                ###Mapping
                Mapping m::M
                (
                  *m::P[p]: Relational { ~mainTable [m::D0] T  n: [m::D0] T.N, firm: [m::D0] @GF, firm[g]: [m::D0] @TG }
                  *m::Firm[f]: Relational { ~mainTable [m::D0] F  n: [m::D0] F.N }
                  m::Bank[g]: Relational { ~mainTable [m::D0] G  n: [m::D0] G.N, b: [m::D0] G.N }
                )
                """));
    }

    /** {@code m::M} of {@code mapping}, over {@code m::Base}: it maps {@code m::Firm} by its subclasses' sets, and holds
     *  {@code included}. */
    private static String overAnIncludedHierarchy(String included, String mapping) {
        return """
                Class m::Firm { a: String[0..1]; }
                Class m::Bank extends m::Firm { b: String[0..1]; }
                Class m::Shop extends m::Firm { s: String[0..1]; }
                Class m::P { n: String[1]; firm: m::Firm[*]; }
                Class m::PS extends m::P { }
                ###Relational
                Database m::D0
                (
                  Table T (ID INTEGER PRIMARY KEY, N VARCHAR(10), X INTEGER, Y INTEGER)
                  Table B (ID INTEGER PRIMARY KEY, A VARCHAR(10))
                  Table S (ID INTEGER PRIMARY KEY, A VARCHAR(10))
                  Join TB(T.X = B.ID)
                  Join TS(T.Y = S.ID)
                )
                Database m::D1 ( include m::D0 )
                Database m::D2 ( include m::D0 )
                ###Mapping
                Mapping m::Base
                (
                  *m::Firm[f]: Operation
                  { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }
                  m::Bank[bk]: Relational { ~mainTable [m::D0] B  a: [m::D0] B.A }
                  m::Shop[sh]: Relational { ~mainTable [m::D0] S  a: [m::D0] S.A }
                )
                Mapping m::M
                (
                  include m::Base
                  *m::P[p]: Relational { ~mainTable [m::D0] T  n: [m::D0] T.N }
                )
                """.replace("S.A }\n", "S.A }\n" + included + "\n")
                .replace("*m::P[p]: Relational { ~mainTable [m::D0] T  n: [m::D0] T.N }", mapping);
    }

    private static final String TO_EACH_MEMBER =
            "~mainTable [m::D0] T  n: [m::D0] T.N, firm[bk]: [m::D0] @TB, firm[sh]: [m::D0] @TS";

    private static final String ROWS_OF_EACH_MEMBER = "SELECT t0.N AS n, t3.a AS a FROM T AS t0 LEFT OUTER JOIN ( SELECT"
            + " t1.A AS a, t1.ID AS __route0_0, CAST(NULL AS BIGINT) AS __route1_0 FROM B AS t1 UNION ALL SELECT t2.A AS"
            + " a, CAST(NULL AS BIGINT) AS __route0_0, t2.ID AS __route1_0 FROM S AS t2 ) AS t3 ON t0.X = t3.__route0_0"
            + " OR t0.Y = t3.__route1_0";

    @Test
    void aLineRoutedToAnIncludedInheritanceSetReadsItsMembers() {
        assertEquals(ROWS_OF_EACH_MEMBER, sql(overAnIncludedHierarchy("",
                "*m::P[p]: Relational { " + TO_EACH_MEMBER + " }"), "n: x|$x.n, a: x|$x.firm.a"));
    }

    @Test
    void anInheritanceSetsOnlyMemberReadsAnIncludedInheritanceSetsMembers() {
        String model = overAnIncludedHierarchy("m::PS[ps]: Relational { " + TO_EACH_MEMBER + " }",
                "*m::P[p]: Operation { meta::pure::router::operations::"
                        + "inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }");
        assertEquals(List.of(), refusals(model));
        assertEquals(ROWS_OF_EACH_MEMBER, sql(model, "n: x|$x.n, a: x|$x.firm.a"));
    }

    @Test
    void anAggregatesViewReadsAnIncludedInheritanceSetsMembers() {
        assertEquals(List.of(), refusals(overAnIncludedHierarchy("", """
                *m::P[p]: AggregationAware
                {
                  Views: [ ( ~modelOperation: { ~canAggregate true, ~groupByFunctions ( $this.n ),
                                                ~aggregateValues ( ( ~mapFn: $this.n, ~aggregateFn: $mapped->count() ) ) },
                             ~aggregateMapping: Relational { @LINES@ } ) ],
                  ~mainMapping: Relational { ~mainTable [m::D0] T  n: [m::D0] T.N }
                }
                """.replace("@LINES@", TO_EACH_MEMBER))));
    }

    @Test
    void aColumnOfAnInheritedPropertyAnAssociationsEndHidesIsReadAsThePropertyStoresIt() {
        assertEquals("SELECT t0.N AS n, t0.N AS a FROM T AS t0", sql("""
                Class m::Named { firm: String[1]; }
                Class m::P extends m::Named { n: String[1]; }
                Class m::Firm { a: String[1]; }
                Association m::Works { firm: m::Firm[0..1]; staff: m::P[*]; }
                ###Relational
                Database m::D0 ( Table T (ID INTEGER PRIMARY KEY, N VARCHAR(10)) )
                Database m::D1 ( include m::D0 )
                Database m::D2 ( include m::D0 )
                ###Mapping
                Mapping m::M ( *m::P: Relational { ~mainTable [m::D0] T  n: [m::D0] T.N, firm: [m::D0] T.N } )
                """, "n: x|$x.n, a: x|$x.firm"));
    }

    private static String overAFunction(String line) {
        return """
                Class m::P { n: String[0..1]; a: String[0..1]; b: String[0..1]; p: m::P[0..1]; q: m::Q[0..1]; }
                Class m::Q { a: String[1]; }
                function m::f(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::D0.T}#->select(~[ID, N]) }
                ###Relational
                Database m::D0 ( Table T (ID INTEGER PRIMARY KEY, N VARCHAR(10)) )
                Database m::D1 ( include m::D0 )
                Database m::D2 ( include m::D0 )
                ###ExternalFormat
                Binding m::Json { contentType: 'application/json'; modelIncludes: [ m::Q ]; }
                ###Mapping
                Mapping m::M ( *m::P[p]: Relation { ~func m::f():Relation<Any>[1]  n: N } )
                """.replace("n: N }", "n: N, " + line + " }");
    }

    @Test
    void anInlineThatReturnsToItsSetIsAGapOfTheQueryAlone() {
        String model = overAFunction("p () Inline[p]");
        assertEquals(List.of(), refusals(model));
        assertEquals("SELECT t0.N AS n, t0.N AS of FROM T AS t0", sql(model, "n: x|$x.n, of: x|$x.p.n"));
        RuntimeException refused = assertThrows(RuntimeException.class, () -> sql(model, "n: x|$x.p.p.n"));
        assertTrue(refused.getMessage().contains("returns to set 'p'"), refused::toString);
    }

    @Test
    void anUnknownEnumerationMappingIsRefusedAtLoadOnALineReadThroughABinding() {
        ModelException refused = assertThrows(ModelException.class, () -> Compiler.compileModel(
                overAFunction("q: EnumerationMapping KX : Binding m::Json : N")));
        assertTrue(refused.getMessage().contains("unknown enum mapping 'KX'"), refused::toString);
    }
}
