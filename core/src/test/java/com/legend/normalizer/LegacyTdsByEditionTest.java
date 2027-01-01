// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A LEGACY TDS BY EDITION ({@code docs/designs/2026-12-20-legacy-tds-by-edition.md}; the principle,
 * {@code docs/decisions/check-what-is-asked.md}). A column a legacy TDS call names by a string, which legend-engine
 * checks only when the query runs, is a compile error in lite's edition alone; the others compile the model and refuse
 * the function where a query reaches it. Two Relations concatenate by name on legend-engine's and legend-pure's
 * editions and by position on lite's; a legacy TDS concatenates by position on every edition. An edge's test: the two
 * upstream editions are installed with the edge.
 */
class LegacyTdsByEditionTest {

    private static final String CLASS = "###Pure\nClass t::A { name: String[1]; }\n";

    /** A legacy TDS {@code groupBy} naming a column the table lacks (testGroupByTDS's shape). */
    private static final String GROUP_BY_UNKNOWN = CLASS + """
            function t::f(): meta::pure::tds::TabularDataSet[1]
            {
              t::A.all()->project([col(a|$a.name, 'Account_No')])->groupBy('prodName',
                  agg('n', x|$x.getString('Account_No'), y|$y->count()))
            }
            """;

    /** A row getter naming a column the table lacks, in an aggregate's map over the table's rows (a filter's row is
     *  an erased TDSRow, whose getters are typed by their declaration in every edition, as legend-engine types them). */
    private static final String GETTER_UNKNOWN = CLASS + """
            function t::g(): meta::pure::tds::TabularDataSet[1]
            {
              t::A.all()->project([col(a|$a.name, 'Account_No')])->groupBy('Account_No',
                  agg('n', x|$x.getString('missing'), y|$y->count()))
            }
            """;

    /** Two Relations whose columns differ by name (testConcatenateError's shape). */
    private static final String RELATIONS_BY_NAME = """
            ###Relational
            Database t::DB ( Table T1 (id INTEGER) Table T2 (other INTEGER) )
            ###Pure
            function t::h(): Any[*]
            {
              #>{t::DB.T1}#->concatenate(#>{t::DB.T2}#)
            }
            """;

    /** Two legacy TDS whose columns differ by name (testTableToTdsWithConcatenate's shape). */
    private static final String LEGACY_BY_POSITION = CLASS + """
            function t::k(): meta::pure::tds::TabularDataSet[1]
            {
              t::A.all()->project([col(a|$a.name, 'x')])->concatenate(t::A.all()->project([col(a|$a.name, 'y')]))
            }
            """;

    private static final List<Edition> UPSTREAMS = List.of(Edition.ENGINE, Edition.PURE);

    @Test
    @DisplayName("a legacy TDS's unknown column is a compile error in lite's edition alone")
    void aLegacyColumnIsLitesCompileError() {
        for (String model : List.of(GROUP_BY_UNKNOWN, GETTER_UNKNOWN)) {
            List<String> lites = MappingCheckedAsPureTest.compileRoute(model, Edition.LITE);
            assertEquals(1, lites.size(), lites.toString());
            assertTrue(lites.get(0).contains("unknown column '"), lites.toString());
            for (Edition edition : UPSTREAMS) {
                assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition + ": " + model);
            }
        }
    }

    @Test
    @DisplayName("a project's or an extend's getter naming a column the table lacks: lite's compile error alone, raised "
            + "at run on the upstreams' editions")
    void aProjectsGetterOfAMissingColumnIsALegacyColumn() {
        StringBuilder functions = new StringBuilder();
        int k = 0;
        for (String source : List.of("t::src1()", "tableToTDS(tableReference(t::DB, 'default', 'T1'))")) {
            for (String form : List.of(
                    "->project([col(r:meta::pure::tds::TDSRow[1]|$r.getString('nope'), 'a')])",
                    "->project([col(r:meta::pure::tds::TDSRow[1]|$r.get('nope'), 'a')])",
                    "->extend([col(r:meta::pure::tds::TDSRow[1]|$r.getInteger('nope') + 1, 'a')])",
                    "->extend([col(r:meta::pure::tds::TDSRow[1]|$r.isNull('nope'), 'a')])")) {
                functions.append("function t::p").append(k++).append("(): meta::pure::tds::TabularDataSet[1] { ")
                        .append(source).append(form).append(" }\n");
            }
        }
        String model = SOURCES + TABLE + functions;
        for (Edition edition : UPSTREAMS) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
        List<String> lite = MappingCheckedAsPureTest.compileRoute(model, Edition.LITE);
        assertEquals(k, lite.size(), lite.toString());
        assertTrue(lite.stream().allMatch(f -> f.contains("unknown column 'nope'")), lite.toString());
        ModelContext ctx = com.legend.Compiler.compileModel(model);
        for (int f = 0; f < k; f++) {
            String name = "t::p" + f;
            LegendCompileException e = assertThrows(LegendCompileException.class,
                    () -> new SpecCompiler(ctx, Edition.ENGINE).compile(ctx.findFunction(name).get(0)), name);
            assertEquals(CompileKind.LEGACY_TDS_COLUMN, e.record().code(), name + ": " + e.getMessage());
        }
    }

    @Test
    @DisplayName("a getter over a Relation, of a whole table, or of a TDS's rows outside a legacy call, naming a column "
            + "it lacks is a compile error on every edition")
    void aGetterOfATablesMissingColumnIsNoLegacyColumn() {
        String model = SOURCES + TABLE + """
                function t::w1(): Any[*] { t::src1().getString('nope') }
                function t::w2(): Any[*] { t::src1()->map(r|$r.getString('nope')) }
                function t::w3(): Any[*] { #>{t::DB.T1}#.getString('nope') }
                function t::w4(): Any[*] { #>{t::DB.T1}#->map(r|$r.getString('nope')) }
                function t::w5(): Any[*]
                { #>{t::DB.T1}#->project([col(r:meta::pure::tds::TDSRow[1]|$r.getString('nope'), 'a')]) }
                function t::w6(): Any[*] { t::src1().rows->map(r|$r.getString('nope')) }
                function t::w7(): Any[*] { t::src1().rows->at(0).get('nope') }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertEquals(7, failures.size(), edition + ": " + failures);
            assertTrue(failures.stream().allMatch(f -> f.contains("relation has no column 'nope'")),
                    edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("on legend-engine's edition the function is refused where a query reaches it, raised at run")
    void theFirstQueryRefusesIt() {
        ModelContext ctx = com.legend.Compiler.compileModel(GROUP_BY_UNKNOWN);
        LegendCompileException e = assertThrows(LegendCompileException.class,
                () -> new SpecCompiler(ctx, Edition.ENGINE).compile(ctx.findFunction("t::f").get(0)));
        assertEquals(CompileKind.LEGACY_TDS_COLUMN, e.record().code(), e.getMessage());
        assertTrue(CompileKind.LEGACY_TDS_COLUMN.atRun());
    }

    @Test
    @DisplayName("two Relations concatenate by name on the upstreams' editions, by position on lite's")
    void relationsConcatenateByEdition() {
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(RELATIONS_BY_NAME, Edition.LITE));
        for (Edition edition : UPSTREAMS) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(RELATIONS_BY_NAME, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("differ by name"), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("a legacy TDS concatenates by position on every edition")
    void aLegacyTdsConcatenatesByPosition() {
        for (Edition edition : List.of(Edition.ENGINE, Edition.PURE, Edition.LITE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(LEGACY_BY_POSITION, edition),
                    edition.toString());
        }
    }

    /** A legacy project of one function and two names (legend-engine's testProjectInferenceWithClass's shape). */
    private static final String PROJECT_NAMES = CLASS + """
            function t::two(): meta::pure::tds::TabularDataSet[1]
            {
              t::A.all()->project([a|$a.name], ['a', 'b'])
            }
            function t::one(): meta::pure::tds::TabularDataSet[1]
            {
              t::A.all()->project([a|$a.name, a|$a.name], ['a'])
            }
            """;

    @Test
    @DisplayName("a legacy project's functions and names: one each on lite's edition, zipped on the upstreams' as "
            + "legend-engine's tds.pure zips them")
    void aLegacyProjectsNamesFollowTheEdition() {
        List<String> lite = MappingCheckedAsPureTest.compileRoute(PROJECT_NAMES, Edition.LITE);
        assertEquals(2, lite.size(), lite.toString());
        assertTrue(lite.stream().anyMatch(f -> f.contains("project has 1 column expression(s) but 2 name(s)")),
                lite.toString());
        assertTrue(lite.stream().anyMatch(f -> f.contains("project has 2 column expression(s) but 1 name(s)")),
                lite.toString());
        for (Edition edition : UPSTREAMS) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(PROJECT_NAMES, edition), edition.toString());
            // as many columns as the shorter list holds, the rest of the longer dropped
            ModelContext ctx = com.legend.Compiler.compileModel(PROJECT_NAMES);
            for (String fn : List.of("t::two", "t::one")) {
                var compiled = new SpecCompiler(ctx, edition).compile(ctx.findFunction(fn).get(0));
                var columns = com.legend.compiler.element.type.Type.relationSchema(compiled.result().info().type());
                assertEquals(List.of("a"), java.util.Objects.requireNonNull(columns, fn).columns().stream()
                        .map(com.legend.compiler.element.type.Type.Column::name).toList(), edition + " " + fn);
            }
        }
    }

    /** A store, a mapping and a runtime for legacy TDS queries that plan. */
    private static final String STORE = """
            ###Pure
            Class t::P { name: String[1]; age: Integer[1]; }
            ###Relational
            Database t::DB ( Table P (NAME VARCHAR(20), AGE INTEGER) )
            ###Mapping
            Mapping t::M ( t::P: Relational { ~mainTable [t::DB]P name: [t::DB]P.NAME, age: [t::DB]P.AGE } )
            ###Connection
            RelationalDatabaseConnection t::Conn { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [t::M]; connections: [ t::DB: [ c0: t::Conn ] ]; }
            """;

    private static final String TDS = "t::P.all()->project([p|$p.name, p|$p.age], ['name', 'age'])";

    /** Upstream's olapGroupBy forms lite had no rewrite for (legend-engine's testOlapGroupByTDS): a window of the
     *  whole TDS, and a row count as the operation, bare or in func(...). */
    private static final List<String> OLAP_FORMS = List.of(
            "->olapGroupBy(y|$y->count(), 'c')",
            "->olapGroupBy(func(y|$y->count()), 'c')",
            "->olapGroupBy(func('age', y|$y->min()), 'c')",
            "->olapGroupBy(asc('age'), y|$y->count(), 'c')",
            "->olapGroupBy(['name'], desc('age'), y|$y->count(), 'c')",
            "->olapGroupBy(['name'], desc('age'), func(y|$y->count()), 'c')",
            "->olapGroupBy(['name'], y|$y->rank(), 'c')",
            "->olapGroupBy(desc('age'), func(y|$y->denseRank()), 'c')");

    @Test
    @DisplayName("upstream's olapGroupBy forms compile on every edition and plan a window")
    void olapGroupByForms() {
        StringBuilder functions = new StringBuilder();
        for (int k = 0; k < OLAP_FORMS.size(); k++) {
            functions.append("function t::o").append(k).append("(): meta::pure::tds::TabularDataSet[1] { ")
                    .append(TDS).append(OLAP_FORMS.get(k)).append(" }\n");
        }
        String model = STORE + "###Pure\n" + functions;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
        ModelContext ctx = com.legend.Compiler.compileModel(STORE);
        String whole = com.legend.Compiler.query(ctx, "|" + TDS + OLAP_FORMS.get(0) + "->from(t::M, t::RT)")
                .plan("t::RT").sql().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        assertTrue(whole.contains("count(") && whole.contains("over ()"), whole);
        String partitioned = com.legend.Compiler.query(ctx, "|" + TDS + OLAP_FORMS.get(5) + "->from(t::M, t::RT)")
                .plan("t::RT").sql().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        assertTrue(partitioned.contains("count(") && partitioned.contains("partition by")
                && partitioned.contains("order by"), partitioned);
    }

    /** projectWithColumnSubset whose subset names a column the projection has not (legend-engine's
     *  testProjectWithSubsetColInferenceWithClass), in upstream's four spellings. */
    private static final String SUBSET = CLASS + """
            function t::s1(): meta::pure::tds::TabularDataSet[1]
            { t::A.all()->projectWithColumnSubset([col(a|$a.name, 'a')], ['a', 'b']) }
            function t::s2(): meta::pure::tds::TabularDataSet[1]
            { t::A.all()->projectWithColumnSubset(col(a|$a.name, 'a'), ['a', 'b']) }
            function t::s3(): meta::pure::tds::TabularDataSet[1]
            { t::A.all()->projectWithColumnSubset([a|$a.name], 'a', ['a', 'b']) }
            function t::s4(): meta::pure::tds::TabularDataSet[1]
            { t::A.all()->projectWithColumnSubset(a|$a.name, 'a', ['a', 'b']) }
            function t::ok(): meta::pure::tds::TabularDataSet[1]
            { t::A.all()->projectWithColumnSubset(a|$a.name, 'a', ['a']) }
            """;

    @Test
    @DisplayName("a subset column the projection has not is refused at compile on lite's edition, at the first query "
            + "on the upstreams' (legend-engine asserts it when the query runs); the projection's own errors first")
    void aSubsetColumnTheProjectionHasNotIsRaisedAtRun() {
        List<String> lite = MappingCheckedAsPureTest.compileRoute(SUBSET, Edition.LITE);
        assertEquals(4, lite.size(), lite.toString());
        assertTrue(lite.stream().allMatch(f -> f.contains("unknown column 'b'")), lite.toString());
        for (Edition edition : UPSTREAMS) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(SUBSET, edition), edition.toString());
        }
        ModelContext ctx = com.legend.Compiler.compileModel(SUBSET);
        LegendCompileException refused = assertThrows(LegendCompileException.class,
                () -> new SpecCompiler(ctx, Edition.ENGINE).compile(ctx.findFunction("t::s4").get(0)));
        assertTrue(refused.record() != null && refused.record().code() == CompileKind.LEGACY_TDS_COLUMN,
                refused.getMessage());
        // a projected function reading a property its class has not: legend-engine's compile error, on every edition,
        // found before the subset's (testProjectWithSubsetColInferenceWithClass's refused models)
        String unknownProperty = CLASS + """
                function t::u(): meta::pure::tds::TabularDataSet[1]
                { t::A.all()->projectWithColumnSubset(a|$a.xname, 'a', ['a', 'b']) }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(unknownProperty, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("xname"), edition + ": " + failures);
        }
    }
    @Test
    @DisplayName("a TDS a function or a parameter is declared to return concatenates by position on every edition")
    void aDeclaredTdsConcatenatesByPosition() {
        // the design: "a legacy TDS call, or a function or parameter declared TabularDataSet, is a TDS" (PR #407's
        // first audit, M3: a user function's TDS was taken for a Relation, refused by name on the upstream editions)
        // (a parameter declared TabularDataSet is lite's TabularDataSet class, no Relation, on main as here: it never
        // meets the rule of two Relations, and concatenating it with a legacy TDS value is a gap of its own)
        String model = CLASS + """
                function t::src1(): meta::pure::tds::TabularDataSet[1] { t::A.all()->project([col(a|$a.name, 'x')]) }
                function t::src2(): meta::pure::tds::TabularDataSet[1] { t::A.all()->project([col(a|$a.name, 'y')]) }
                function t::k(): meta::pure::tds::TabularDataSet[1] { t::src1()->concatenate(t::src2()) }
                function t::i(b: Boolean[1]): meta::pure::tds::TabularDataSet[1]
                { if($b, |t::src1(), |t::src2())->concatenate(t::src2()) }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
        // two Relations still meet by name on the upstream editions
        for (Edition edition : UPSTREAMS) {
            assertEquals(1, MappingCheckedAsPureTest.compileRoute(RELATIONS_BY_NAME, edition).size(), edition + "");
        }
    }

    @Test
    @DisplayName("a TDS reached through any other call is a TDS: it concatenates by position on every edition")
    void aWrappedTdsConcatenatesByPosition() {
        // PR #407's second audit, its must-fix C: the TDS was told by walking the operand as written, which a
        // collection, a lambda, an element or a let ended; its type carries it now (Type.isLegacyTds), set
        // where a TDS is made and carried through every generic function
        String model = CLASS + """
                function t::src1(): meta::pure::tds::TabularDataSet[1] { t::A.all()->project([col(a|$a.name, 'x')]) }
                function t::src2(): meta::pure::tds::TabularDataSet[1] { t::A.all()->project([col(a|$a.name, 'y')]) }
                function t::w1(): meta::pure::tds::TabularDataSet[1] { [t::src1()]->toOne()->concatenate(t::src2()) }
                function t::w2(): meta::pure::tds::TabularDataSet[1] { {|t::src1()}->eval()->concatenate(t::src2()) }
                function t::w3(): meta::pure::tds::TabularDataSet[1]
                { [t::src1(), t::src2()]->at(0)->concatenate(t::src2()) }
                function t::w4(): meta::pure::tds::TabularDataSet[1]
                { let s = t::src1(); $s->concatenate(t::src2()); }
                function t::w5(): meta::pure::tds::TabularDataSet[1]
                { t::src1()->filter(r|$r.getString('x') == 'a')->concatenate(t::src2()) }
                function t::w6(): meta::pure::tds::TabularDataSet[1]
                { t::A.all()->project([col(a|$a.name, 'x')])->concatenate(t::src2()) }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
        // a Relation wrapped the same ways is still a Relation: by name on the upstream editions
        String relations = """
                ###Relational
                Database t::DB ( Table T1 (id INTEGER) Table T2 (other INTEGER) )
                ###Pure
                function t::r1(): Any[*] { [#>{t::DB.T1}#]->toOne()->concatenate(#>{t::DB.T2}#) }
                function t::r2(): Any[*] { let s = #>{t::DB.T1}#->limit(10); $s->concatenate(#>{t::DB.T2}#); }
                function t::r3(): Any[*] { #>{t::DB.T1}#->filter(r|$r.id > 0)->concatenate(#>{t::DB.T2}#) }
                """;
        for (Edition edition : UPSTREAMS) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(relations, edition);
            assertEquals(3, failures.size(), edition + ": " + failures);
            assertTrue(failures.stream().allMatch(f -> f.contains("differ by name")), edition + ": " + failures);
        }
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(relations, Edition.LITE));
    }

    /** Three legacy TDS sources of different column names: x and i, y and j, z. */
    private static final String SOURCES = CLASS + """
            function t::src1(): meta::pure::tds::TabularDataSet[1]
            { t::A.all()->project([col(a|$a.name, 'x'), col(a|$a.name->length(), 'i')]) }
            function t::src2(): meta::pure::tds::TabularDataSet[1]
            { t::A.all()->project([col(a|$a.name, 'y'), col(a|$a.name->length(), 'j')]) }
            function t::src3(): meta::pure::tds::TabularDataSet[1] { t::A.all()->project([col(a|$a.name, 'z')]) }
            """;

    @Test
    @DisplayName("a legacy TDS's concatenate is a TDS: chained, n-ary, let-bound, filtered or after a union, the next "
            + "concatenate unites by position on every edition")
    void aConcatenatesResultIsATds() {
        // PR #407's third audit, its must-fix C: the union of two TDS dropped the mark (TypedConcatenate.unionInfo), so
        // the next concatenate read two Relations and refused them by name on the upstream editions
        String model = SOURCES + """
                function t::c1(): meta::pure::tds::TabularDataSet[1]
                { t::src1()->concatenate(t::src2())->concatenate(t::src3()) }
                function t::c2(): meta::pure::tds::TabularDataSet[1]
                {
                  t::A.all()->project([col(a|$a.name, 'x')])->concatenate(t::A.all()->project([col(a|$a.name, 'y')]))
                      ->concatenate(t::A.all()->project([col(a|$a.name, 'z')]))
                }
                function t::c3(): meta::pure::tds::TabularDataSet[1]
                { t::src1()->concatenate([t::src2()])->concatenate(t::src3()) }
                function t::c4(): meta::pure::tds::TabularDataSet[1]
                { let c = t::src1()->concatenate(t::src2()); $c->concatenate(t::src3()); }
                function t::c5(): meta::pure::tds::TabularDataSet[1]
                { t::src1()->concatenate(t::src2())->filter(r|true)->concatenate(t::src3()) }
                function t::c6(): meta::pure::tds::TabularDataSet[1]
                { t::src1()->union(t::src2())->concatenate(t::src3()) }
                function t::c7(): meta::pure::tds::TabularDataSet[1]
                { t::src1()->concatenate([t::src2(), t::src3()])->concatenate(t::src2()) }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
    }

    /** Every legacy TDS function lite types, by its name in legend-engine's registry, each form a TDS it returns: over
     *  {@code t::src1()} (x, i) or over the class. */
    private static final java.util.Map<String, List<String>> TDS_FUNCTIONS = java.util.Map.ofEntries(
            java.util.Map.entry("concatenate", List.of("t::src1()->concatenate(t::src1())")),
            java.util.Map.entry("distinct", List.of("t::src1()->distinct()")),
            java.util.Map.entry("drop", List.of("t::src1()->drop(1)")),
            java.util.Map.entry("extend",
                    List.of("t::src1()->extend([col(r:meta::pure::tds::TDSRow[1]|$r.getString('x'), 'e')])")),
            java.util.Map.entry("filter", List.of("t::src1()->filter(r|$r.getString('x') == 'a')")),
            java.util.Map.entry("groupBy", List.of(
                    "t::src1()->groupBy(['x'], [agg('c', r|$r.getInteger('i'), y|$y->count())])",
                    "t::A.all()->groupBy([a|$a.name], [agg(a|$a.name, y|$y->count())], ['x', 'c'])")),
            java.util.Map.entry("join", List.of(
                    "t::src1()->join(t::src3()->renameColumns(pair('z', 'x')),"
                            + " meta::relational::metamodel::join::JoinType.INNER, ['x'])")),
            java.util.Map.entry("limit", List.of("t::src1()->limit(1)")),
            java.util.Map.entry("olapGroupBy", List.of("t::src1()->olapGroupBy(['x'], desc('i'), y|$y->count(), 'c')")),
            java.util.Map.entry("paginated", List.of("t::src1()->paginated(1, 1)")),
            java.util.Map.entry("project", List.of(
                    "t::A.all()->project([col(a|$a.name, 'x')])",
                    "t::A.all()->project([a|$a.name], ['x'])",
                    "t::src1()->project([col(r:meta::pure::tds::TDSRow[1]|$r.getString('x'), 'p')])")),
            java.util.Map.entry("projectWithColumnSubset",
                    List.of("t::A.all()->projectWithColumnSubset(a|$a.name, 'x', ['x'])")),
            java.util.Map.entry("renameColumns", List.of("t::src1()->renameColumns(pair('x', 'q'))")),
            java.util.Map.entry("restrict", List.of("t::src1()->restrict(['x'])")),
            java.util.Map.entry("restrictDistinct", List.of("t::src1()->restrictDistinct(['x'])")),
            java.util.Map.entry("slice", List.of("t::src1()->slice(0, 1)")),
            java.util.Map.entry("sort", List.of("t::src1()->sort('x')", "t::src1()->sort(['x'])",
                    "t::src1()->sort([asc('x')])")),
            java.util.Map.entry("tableToTDS", List.of("tableToTDS(tableReference(t::DB, 'default', 'T1'))")),
            java.util.Map.entry("take", List.of("t::src1()->take(1)")));

    /** legend-engine's TDS functions the grid leaves out, each with why. */
    private static final java.util.Map<String, String> NOT_IN_THE_GRID = java.util.Map.of(
            "from", "binds a query to a mapping and a runtime, a generic function, which keeps its argument's type",
            "groupByWithWindowSubset", "lite does not carry it (EngineHandlers.undeclaredIds)",
            "indexToTDS", "Elasticsearch's, which lite does not carry",
            "columnValueDifference", "declared with its body withheld: a TDS of no columns lite knows (a follow-up)",
            "rowValueDifference", "declared with its body withheld: a TDS of no columns lite knows (a follow-up)",
            "zScore", "declared with its body withheld: a TDS of no columns lite knows (a follow-up)",
            "iqrClassify", "declared with its body withheld: a TDS of no columns lite knows (a follow-up)",
            "extendWithDigestOnColumns", "declared with its body withheld: a TDS of no columns lite knows (a follow-up)",
            "viewToTDS", "lite does not carry it (EngineHandlers.undeclaredExtensionIds)");

    @Test
    @DisplayName("every legacy TDS function lite types returns a TDS: a concatenate after it unites by position on "
            + "every edition")
    void everyTdsFunctionReturnsATds() {
        // the rule a TDS's type carries (TabularDataSet<schema>, Type.isLegacyTds): what a TDS function returns is a
        // TDS, as legend-engine declares each; a form that returned a Relation would be refused by name on the upstream
        // editions
        StringBuilder functions = new StringBuilder();
        int k = 0;
        for (var entry : new java.util.TreeMap<>(TDS_FUNCTIONS).entrySet()) {
            for (String form : entry.getValue()) {
                functions.append("function t::g").append(k++).append("(): meta::pure::tds::TabularDataSet[1] { ")
                        .append(form).append("->concatenate(t::src2()) }\n");
            }
        }
        String model = SOURCES + TABLE + functions;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
    }

    @Test
    @DisplayName("a Relation cast to a TabularDataSet is a TDS: a concatenate after it unites by position on every "
            + "edition")
    void aRelationCastToATdsIsATds() {
        // PR #407's seventh audit, its must-fix M1: cast(@TabularDataSet) over a Relation left it a Relation, so the
        // next concatenate was refused by name on the upstream editions; a TDS is TabularDataSet<schema> since
        // 2026-12-21 (docs/designs/2026-12-21-legacy-tds-a-real-type.md), the cast's class
        String model = SOURCES + TABLE + """
                function t::k1(): meta::pure::tds::TabularDataSet[1]
                { #>{t::DB.T1}#->cast(@meta::pure::tds::TabularDataSet)->concatenate(t::src2()) }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
    }

    /** A table for {@code tableToTDS}: NAME and ID, a String and an Integer as the grid's sources are (a concatenate
     *  on lite's edition unites by position, its types agreeing). */
    private static final String TABLE = """
            ###Relational
            Database t::DB ( Table T1 (NAME VARCHAR(20), ID INTEGER) )
            ###Pure
            """;

    /** legend-engine's TabularDataSet and the classes that extend it (core_relational's TableTDS, the mapping's
     *  TabularDataSetImplementation, Elasticsearch's IndexTDS), as the registry's ids spell a return: by simple name. */
    private static final java.util.Set<String> TDS_TYPES =
            java.util.Set.of("TabularDataSet", "TabularDataSetImplementation", "TableTDS", "IndexTDS");

    @Test
    @DisplayName("the grid names every TDS function legend-engine registers, or says why it leaves it out")
    void theGridIsLegendEnginesTdsFunctions() throws java.io.IOException {
        java.util.Set<String> registered = new java.util.TreeSet<>();
        try (java.io.InputStream in = com.legend.builtin.EngineHandlers.class
                .getResourceAsStream("/com/legend/builtin/engine-handlers.tsv")) {
            for (String line : new String(java.util.Objects.requireNonNull(in).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                String[] c = line.split("\t", -1);
                // what a function returns, after its id's last "__": its type's simple name, then its multiplicity
                // (PR #407's sixth audit, M1: the grid read TabularDataSet returns alone, so tableToTDS's TableTDS was
                // in no grid and lost its mark unseen)
                String returned = c.length == 3 ? c[1].substring(c[1].lastIndexOf("__") + 2) : "";
                if (TDS_TYPES.contains(returned.substring(0, Math.max(0, returned.indexOf('_'))))) {
                    registered.add(c[0]);
                }
            }
        }
        java.util.Set<String> named = new java.util.TreeSet<>(TDS_FUNCTIONS.keySet());
        named.addAll(NOT_IN_THE_GRID.keySet());
        assertEquals(registered, named);
    }

    @Test
    @DisplayName("a legacy join's key either source lacks is a legacy TDS's column: lite's compile error, raised at run "
            + "on the upstream editions")
    void aJoinsKeyEitherSourceLacksIsALegacyColumn() {
        // PR #407's third audit, its must-fix B': whose a missing key was asked of the left source alone, so a key the
        // right lacks was refused at compile on every edition
        String model = SOURCES + """
                function t::j1(): meta::pure::tds::TabularDataSet[1]
                { t::src1()->join(t::src2(), meta::relational::metamodel::join::JoinType.INNER, ['x']) }
                function t::j2(): meta::pure::tds::TabularDataSet[1]
                { t::src2()->join(t::src1(), meta::relational::metamodel::join::JoinType.INNER, ['x']) }
                function t::j3(): meta::pure::tds::TabularDataSet[1]
                { t::src1()->join(t::src2(), meta::relational::metamodel::join::JoinType.INNER, ['x', 'y']) }
                """;
        for (Edition edition : UPSTREAMS) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
        List<String> lite = MappingCheckedAsPureTest.compileRoute(model, Edition.LITE);
        assertEquals(3, lite.size(), lite.toString());
        assertTrue(lite.stream().allMatch(f -> f.contains("unknown column '")), lite.toString());
        ModelContext ctx = com.legend.Compiler.compileModel(model);
        for (String f : List.of("t::j1", "t::j2", "t::j3")) {
            LegendCompileException e = assertThrows(LegendCompileException.class,
                    () -> new SpecCompiler(ctx, Edition.ENGINE).compile(ctx.findFunction(f).get(0)), f);
            assertEquals(CompileKind.LEGACY_TDS_COLUMN, e.record().code(), f + ": " + e.getMessage());
        }
    }

    @Test
    @DisplayName("a legacy call types its source once, so thirty of them in a chain cost thirty typings, on the "
            + "refusal's way and the answer's")
    void aChainOfLegacyCallsTypesEachSourceOnce() {
        // PR #407's third audit, its should-fix S1: each call typed its source again on a refusal's way, and each of
        // the calls below it did the same, 2^n typings under n calls (a second at fourteen)
        String model = SOURCES + """
                ###Relational
                Database t::DB ( Table T1 (id INTEGER, name VARCHAR(20)) )
                ###Pure
                function t::deepRefused(): Any[*]
                { #>{t::DB.T1}#->filter(r|$r.nope == 'a')->restrict(['nope', 'id']) }
                function t::deepAnswered(): Any[*] { t::src1()->restrict(['x', 'i']) }
                """.replace("->restrict(['nope', 'id'])", "->restrict(['nope', 'id'])".repeat(30))
                .replace("->restrict(['x', 'i'])", "->restrict(['x', 'i'])".repeat(30));
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(60), () -> {
            for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
                List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
                assertEquals(1, failures.size(), edition + ": " + failures);
                assertTrue(failures.get(0).contains("nope"), edition + ": " + failures);
            }
        });
    }

    @Test
    @DisplayName("a legacy call's source's own error is the source's: only the call's own names are a legacy column")
    void aSourcesErrorIsTheSources() {
        // PR #407's second audit, its must-fix B: a missing column the source raised was taken for the legacy call's
        // where the call wrote the same name as a string; whose it is is now asked of the call's own source
        String model = CLASS + """
                ###Relational
                Database t::DB ( Table T1 (id INTEGER, name VARCHAR(20)) )
                ###Pure
                function t::b1(): Any[*]
                { #>{t::DB.T1}#->filter(r|$r.status == 'x')->union(#>{t::DB.T1}#->filter(r|$r.name == 'status')) }
                function t::b2(): Any[*] { #>{t::DB.T1}#->filter(r|$r.nope == 'a')->restrict(['nope']) }
                function t::b3(): Any[*] { #>{t::DB.T1}#->filter(r|$r.nope == 'a')->restrict(['nope'])->sort('nope') }
                function t::b4(): Any[*]
                {
                  #>{t::DB.T1}#->filter(r|$r.nope == 'a')->restrict(['nope'])
                      ->groupBy(['nope'], [agg('n', x|$x.getString('nope'), y|$y->count())])
                }
                function t::b5(): Any[*] { #>{t::DB.T1}#->select(~[id, nope])->restrict(['nope']) }
                function t::b6(): Any[*] { #>{t::DB.T1}#->extend(~z: r|$r.nope)->renameColumns(pair('nope', 'q')) }
                function t::b7(): Any[*]
                { t::A.all()->project([col(a|$a.name, 'n')])->filter(r|$r.zz == 'a')->restrict(['zz']) }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertEquals(7, failures.size(), edition + ": " + failures);
            for (String column : List.of("status", "nope", "zz")) {
                assertTrue(failures.stream().anyMatch(f -> f.contains("'" + column + "'")), edition + ": " + failures);
            }
        }
    }

    @Test
    @DisplayName("a Relation's unknown column is a compile error on every edition, beside any legacy call")
    void aRelationsUnknownColumnIsNoLegacyColumn() {
        // PR #407's first audit, M4: the legacy conversion read the strings of a call's source, so a source's
        // $r.nope == 'nope' became a legacy TDS column (raised at run) under union and paginated
        String model = """
                ###Relational
                Database t::DB ( Table T1 (id INTEGER, name VARCHAR(20)) )
                ###Pure
                function t::u(): Any[*] { #>{t::DB.T1}#->filter(r|$r.nope == 'nope')->union(#>{t::DB.T1}#) }
                function t::g(): Any[*] { #>{t::DB.T1}#->filter(r|$r.nope == 'nope')->paginated(1, 2) }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertEquals(2, failures.size(), edition + ": " + failures);
            assertTrue(failures.stream().allMatch(f -> f.contains("nope")), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("a legacy call over a Relation names a column the Relation lacks: the model's error on every edition")
    void aLegacyCallOverARelationIsNoLegacyColumn() {
        // PR #407's fourth audit, S3: the call's own name was relabeled as a legacy TDS's column wherever its source
        // lacked it, a Relation's too, so these compiled on the upstream editions; legend-engine has no such call over
        // a Relation, and main refused them on every edition. A legacy TDS's column alone is relabeled
        String model = """
                ###Relational
                Database t::DB ( Table T1 (id INTEGER, name VARCHAR(20)) Table T2 (id INTEGER, other VARCHAR(20)) )
                ###Pure
                function t::r1(): Any[*] { #>{t::DB.T1}#->restrict(['nope']) }
                function t::r2(): Any[*]
                { #>{t::DB.T1}#->join(#>{t::DB.T2}#, meta::relational::metamodel::join::JoinType.INNER, ['nope']) }
                function t::r3(): Any[*] { #>{t::DB.T1}#->restrict(['id', 'name'])->restrict(['nope']) }
                function t::r4(): Any[*] { #>{t::DB.T1}#->sort('id')->restrict(['nope']) }
                function t::r5(): Any[*]
                {
                  #>{t::DB.T1}#->restrict(['id'])
                      ->join(#>{t::DB.T2}#, meta::relational::metamodel::join::JoinType.INNER, ['nope'])
                }
                function t::r6(): Any[*] { #>{t::DB.T1}#->renameColumns(pair('id', 'k'))->restrict(['nope']) }
                """;
        // a legacy call over a Relation makes a Relation, so the next one's missing column is the model's error too
        // (the fifth audit, S1: the mark set over a Relation made it a legacy TDS's)
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertEquals(6, failures.size(), edition + ": " + failures);
            assertTrue(failures.stream().allMatch(f -> f.contains("nope")), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("tableToTDS makes a legacy TDS, as legend-engine declares it (a TableTDS): a TDS concatenate after a "
            + "legacy call over it unites by position, and a column it lacks is raised at run on the upstream editions")
    void aTableToTdsIsALegacyTds() {
        // PR #407's sixth audit, M1: tableToTDS's table reference was left unmarked, so a legacy call over it made a
        // Relation and the TDS concatenate after it was refused by name on the upstream editions (legend-engine's
        // scanRelationsTests testTableToTdsWithConcatenate, whose shape t1 is)
        String model = CLASS + TABLE + """
                function t::t1(): Any[*]
                {
                  tableToTDS(tableReference(t::DB, 'default', 'T1'))
                      ->project([col(r:meta::pure::tds::TDSRow[1]|$r.getString('NAME'), 'firstName')])
                      ->concatenate(t::A.all()->project([col(p|$p.name, 'lastName')]))
                }
                function t::t2(): Any[*]
                {
                  tableToTDS(tableReference(t::DB, 'default', 'T1'))->restrict(['NAME'])
                      ->concatenate(t::A.all()->project([col(p|$p.name, 'lastName')]))
                }
                function t::t5(): Any[*]
                {
                  t::A.all()->project([col(p|$p.name, 'lastName')])->concatenate(
                      tableToTDS(tableReference(t::DB, 'default', 'T1'))
                          ->project([col(r:meta::pure::tds::TDSRow[1]|$r.getString('NAME'), 'firstName')]))
                }
                function t::t3(): Any[*]
                {
                  tableToTDS(tableReference(t::DB, 'default', 'T1'))
                      ->project([col(r:meta::pure::tds::TDSRow[1]|$r.getString('NAME'), 'firstName')])
                      ->restrict(['zz'])
                }
                function t::t4(): Any[*] { tableToTDS(tableReference(t::DB, 'default', 'T1'))->restrict(['zz']) }
                """;
        for (Edition edition : UPSTREAMS) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
        List<String> lite = MappingCheckedAsPureTest.compileRoute(model, Edition.LITE);
        assertEquals(2, lite.size(), lite.toString());
        assertTrue(lite.stream().allMatch(f -> f.contains("'zz'")), lite.toString());
        ModelContext ctx = com.legend.Compiler.compileModel(model);
        for (String f : List.of("t::t3", "t::t4")) {
            LegendCompileException e = assertThrows(LegendCompileException.class,
                    () -> new SpecCompiler(ctx, Edition.ENGINE).compile(ctx.findFunction(f).get(0)), f);
            assertEquals(CompileKind.LEGACY_TDS_COLUMN, e.record().code(), f + ": " + e.getMessage());
        }
    }

    @Test
    @DisplayName("a legacy TDS handed on (let, if, toOne, at, cast) is a legacy TDS: a legacy call over it makes one, "
            + "and a TDS concatenate after that unites by position on every edition")
    void aTdsHandedOnIsATds() {
        // PR #407's sixth audit, M1: a legacy call over a relation that is no legacy TDS makes a Relation, so whatever
        // hands a TDS on must keep its mark, or the concatenate after the call is refused by name upstream
        String model = SOURCES + """
                function t::h1(): Any[*]
                { let s = t::src1(); $s->restrict(['x'])->concatenate(t::src3()); }
                function t::h2(): Any[*]
                { if(true, |t::src1(), |t::src2())->restrict(['x'])->concatenate(t::src3()) }
                function t::h3(): Any[*] { t::src1()->toOne()->restrict(['x'])->concatenate(t::src3()) }
                function t::h4(): Any[*] { [t::src1(), t::src1()]->at(0)->restrict(['x'])->concatenate(t::src3()) }
                function t::h5(): Any[*]
                {
                  t::src1()->cast(@meta::pure::tds::TabularDataSet)->restrict(['x'])->concatenate(t::src3())
                }
                """;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
    }
}
