// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.edition.Edition;
import com.legend.error.CompileKind;
import com.legend.error.MappingResolutionException;
import com.legend.error.ModelException;
import com.legend.error.NotImplementedException;
import com.legend.error.TypeInferenceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A STORE VIEW IS CHECKED AS ITS EDITION CHECKS ONE (views follow the edition: the user, 2026-12-19, "I think views
 * and everything else should follow it's edition just like everything else"; the design's amendment of that day).
 * Both upstream compilers were asked, on 65 views
 * ({@code docs/records/normalizer-on-demand-2026-12-16/probes/engine-compile-tests/view-rules.tsv}; the homework's
 * section 5): both check a view's names, its filter and its one root table, neither looks inside a column's
 * expression, and legend-pure alone refuses a column name mapped twice and a column that names a table of another
 * database, or none.
 * <ul>
 *   <li>Every edition: the view's record ({@code compiler.element.ViewRecord}), whether a mapping reads the view or
 *       not, and whatever else the view writes: no shape lite cannot write hides it.</li>
 *   <li>legend-pure's edition and lite's: a column name is mapped once, and a column's tables are the view's
 *       database's. legend-engine's compiles both.</li>
 *   <li>Lite's alone: a column's expression typed at compile. On the two upstream editions the query that reads the
 *       view is refused.</li>
 *   <li>No edition: a view lite cannot lift yet fails no build (until then the ruling of 2026-09-22 made it fail
 *       every one). The query or the mapping that reads it meets the gap.</li>
 * </ul>
 * An edge's test: the two upstream editions are installed with the edge.
 */
class ViewsByEditionTest {

    private static final String MODEL = """
            ###Pure
            Class model::A
            {
               id: Integer[0..1];
               name: String[0..1];
            }
            function model::byName(): Any[*]
            {
               #>{model::DB.V}#->select(~[x])
            }
            function model::byClass(): Any[*]
            {
               model::A.all()->project(~[n: a|$a.name])->from(model::M, model::RT)
            }
            ###Relational
            Database model::Other
            (
               Table OT
               (
                   ID INTEGER PRIMARY KEY
               )
               Filter OF(OT.ID > 0)
            )
            ###Relational
            Database model::DB
            (
               Schema S
               (
                  Table T
                  (
                      ID INTEGER PRIMARY KEY,
                      NAME VARCHAR(20)
                  )
               )
               Table T
               (
                   ID INTEGER PRIMARY KEY,
                   NAME VARCHAR(20),
                   OTHER_ID INTEGER,
                   DOC SEMISTRUCTURED
               )
               Table T2
               (
                   ID INTEGER PRIMARY KEY,
                   LABEL VARCHAR(20)
               )
               Table T3
               (
                   ID INTEGER PRIMARY KEY,
                   LABEL VARCHAR(20)
               )
               Join T_T2(T.OTHER_ID = T2.ID)
               Join T2_T(T2.ID = T.OTHER_ID)
               Join T2_T3(T2.ID = T3.ID)
               Join TT(T.OTHER_ID = {target}.ID)
               Filter F(T.ID > 0)
               Filter F2(T2.LABEL = 'a')
               View W
               (
                  id: T.ID PRIMARY KEY,
                  wname: T.NAME
               )
               View V
               (
                  id: T.ID PRIMARY KEY,
                  x: T.NAME
               )
            )
            ###Mapping
            Mapping model::M
            (
              model::A: Relational
              {
                ~mainTable [model::DB]V
                id: [model::DB]V.id,
                name: [model::DB]V.x
              }
            )
            ###Connection
            RelationalDatabaseConnection model::Conn
            {
              store: model::DB;
              type: DuckDB;
              specification: DuckDB { };
              auth: Test;
            }
            ###Runtime
            Runtime model::RT
            {
              mappings: [model::M];
              connections: [ model::DB: [ c0: model::Conn ] ];
            }
            """;

    private static final String COLUMN_X = "      x: T.NAME\n";

    /** The model whose view {@code V}, which the mapping reads, maps {@code columns} after its {@code id}. */
    private static String view(String columns) {
        assertTrue(MODEL.contains(COLUMN_X), "the model has no " + COLUMN_X);
        return MODEL.replace(COLUMN_X, columns + "\n");
    }

    /** The model with a second view, which nothing reads, mapping {@code columns} after its {@code id}. */
    private static String unreadView(String columns) {
        String closeOfV = COLUMN_X + "   )\n";
        assertTrue(MODEL.contains(closeOfV), "the model has no " + closeOfV);
        return MODEL.replace(closeOfV, closeOfV + "   View U\n   (\n      id: T.ID PRIMARY KEY,\n" + columns
                + "\n   )\n");
    }

    /** The model with a second view, which nothing reads, written as {@code body}: its clauses and its columns. */
    private static String unread(String body) {
        String closeOfV = COLUMN_X + "   )\n";
        assertTrue(MODEL.contains(closeOfV), "the model has no " + closeOfV);
        return MODEL.replace(closeOfV, closeOfV + "   View U\n   (\n" + body + "\n   )\n");
    }

    /** The model whose view {@code V}, which the mapping reads, writes {@code clause} before its columns. */
    private static String viewWith(String clause) {
        String openOfV = "   View V\n   (\n";
        assertTrue(MODEL.contains(openOfV), "the model has no " + openOfV);
        return MODEL.replace(openOfV, openOfV + clause + "\n");
    }

    private static List<String> check(String model, Edition edition) {
        return MappingCheckedAsPureTest.compileRoute(model, edition);
    }

    private static final String THE_CLASS = "|model::A.all()->project(~[n: a|$a.name])->from(model::M, model::RT)";
    private static final String THE_VIEW = "|#>{model::DB.V}#->select(~[x])->from(model::RT)";

    private static String sql(String model, String query) {
        ModelContext ctx = Compiler.compileModel(model);
        return Compiler.query(ctx, query).plan("model::RT").sql();
    }

    @Test
    @DisplayName("the clean model compiles on every edition, and its view answers a query by the class and by name")
    void theCleanModel() {
        for (Edition edition : Edition.values()) {
            assertEquals(List.of(), check(MODEL, edition), edition.toString());
        }
        assertTrue(sql(MODEL, THE_CLASS).contains("NAME"));
        assertTrue(sql(MODEL, THE_VIEW).contains("NAME"));
    }

    // ---- a view lite cannot lift yet

    /** A function with no lowering yet; legend-engine and legend-pure compile the view. */
    private static final String GAP = "      x: array_first(T.DOC)";

    @Test
    @DisplayName("a view lite cannot lift yet fails no build, on any edition, read by a mapping or by nothing")
    void aViewLiteCannotLiftFailsNoBuild() {
        for (String model : List.of(view(GAP), unreadView(GAP))) {
            assertDoesNotThrow(() -> Compiler.compileModel(model));
            for (Edition edition : Edition.values()) {
                assertEquals(List.of(), check(model, edition), edition.toString());
            }
        }
    }

    @Test
    @DisplayName("a function that names such a view compiles on every edition, as legend-engine compiles it: the "
            + "view has its declared columns, and only what needs its rows meets the gap")
    void aFunctionThatNamesItCompiles() {
        // the model's two functions: one names the view, one reads it through the mapping
        assertTrue(MODEL.contains("#>{model::DB.V}#->select(~[x])"));
        assertTrue(MODEL.contains("model::A.all()->project(~[n: a|$a.name])->from(model::M, model::RT)"));
        String model = view(GAP);
        assertDoesNotThrow(() -> Compiler.compileModel(model));
        for (Edition edition : Edition.values()) {
            assertEquals(List.of(), check(model, edition), edition.toString());
        }
    }

    @Test
    @DisplayName("the query that reads such a view is refused with the gap: through its mapping, and by its name")
    void theQueryThatReadsItMeetsTheGap() {
        MappingResolutionException byClass =
                assertThrows(MappingResolutionException.class, () -> sql(view(GAP), THE_CLASS));
        assertTrue(byClass.getMessage().contains("'array_first' is not supported by this platform yet"),
                byClass.getMessage());
        NotImplementedException byName = assertThrows(NotImplementedException.class, () -> sql(view(GAP), THE_VIEW));
        assertTrue(byName.getMessage().startsWith("the view 'V' of model::DB is not supported: "),
                byName.getMessage());
        assertTrue(byName.getMessage().contains("'array_first' is not supported by this platform yet"),
                byName.getMessage());
        // a view the mapping does not read leaves its queries alone
        assertTrue(sql(unreadView(GAP), THE_CLASS).contains("NAME"));
    }

    @Test
    @DisplayName("a lambda over an array and an extraction written with two arguments are gaps too: each was a "
            + "failure inside lite, which failed the whole model")
    void aLambdaAndAnOddExtractionAreGaps() {
        for (String column : List.of(
                "      x: array_reduce(T.DOC, (d, acc | plus($acc, 1)), 0)",
                "      x: extractFromSemiStructured(T.DOC, 'a')")) {
            assertDoesNotThrow(() -> Compiler.compileModel(unreadView(column)), column);
            assertEquals(List.of(), check(unreadView(column), Edition.ENGINE), column);
        }
    }

    // ---- a view's names, and legend-engine's rules of an array operation: the model's, on every edition

    @Test
    @DisplayName("a view's column naming a column its table has not is the model's error, read or not, and so is "
            + "the second mapping of a name")
    void aViewsNamesAreTheModels() {
        for (String model : List.of(view("      x: T.NOPE"), unreadView("      x: T.NOPE"),
                unreadView("      x: T.NAME,\n      x: T.NOPE"))) {
            ModelException e = assertThrows(ModelException.class, () -> Compiler.compileModel(model));
            assertEquals(CompileKind.MISSING_STORE_COLUMN, e.kind(), e.getMessage());
            assertEquals(List.of("NOPE", "T"), e.operands(), e.getMessage());
            for (Edition edition : Edition.values()) {
                assertEquals(1, check(model, edition).size(), edition.toString());
            }
        }
    }

    @Test
    @DisplayName("a view's column naming a table no database has is refused for the table (until 2026-12-20 the "
            + "root-table rule met it first, in lite's words)")
    void aViewsUnknownTableIsRefusedForTheTable() {
        ModelException e = assertThrows(ModelException.class,
                () -> Compiler.compileModel(unreadView("      x: NOPE.NAME")));
        assertEquals(CompileKind.MISSING_STORE_TABLE, e.kind(), e.getMessage());
        assertEquals(List.of("NOPE", "default", "DB"), e.operands(), e.getMessage());
    }

    @Test
    @DisplayName("a view's lambda over a column that is no document is refused in legend-engine's sentence, as its "
            + "own compile test testArrayFilterLambdaRejectsNonSemiStructuredColumn expects")
    void aViewsArrayLambdaIsHeldToTheRules() {
        String lambda = "d | extractFromSemiStructured($d, 'n', 'INTEGER')";
        ModelException e = assertThrows(ModelException.class, () -> Compiler.compileModel(
                unreadView("      x: array_size(array_filter(T.NAME, " + lambda + "))")));
        assertEquals(CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, e.kind(), e.getMessage());
        // and over a document it compiles: the three testArrayFilterLambdaOver... models
        assertDoesNotThrow(() -> Compiler.compileModel(
                unreadView("      x: array_size(array_filter(T.DOC, " + lambda + "))")));
    }

    // ---- a column name mapped twice: legend-pure's rule

    private static final String TWICE = "      x: T.NAME,\n      x: T.OTHER_ID";

    @Test
    @DisplayName("a column name mapped twice compiles on legend-engine's edition and is refused on legend-pure's "
            + "and lite's, in legend-pure's sentence")
    void aColumnNameMappedTwiceFollowsTheEdition() {
        String sentence = CompileKind.VIEW_COLUMN_REPEATED.sentence(List.of("x", "V"));
        assertEquals("Multiple columns named 'x' found in view V", sentence);
        assertEquals(List.of(), check(view(TWICE), Edition.ENGINE));
        for (Edition edition : List.of(Edition.PURE, Edition.LITE)) {
            List<String> failures = check(view(TWICE), edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains(sentence), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("a name's second mapping is still read by the root-table rule, as legend-engine reads it: one that "
            + "reads another table makes a view of two root tables")
    void aRepeatedMappingOfAnotherTableIsTwoRootTables() {
        ModelException e = assertThrows(ModelException.class,
                () -> Compiler.compileModel(unreadView("      x: T.NAME,\n      x: T2.LABEL")));
        assertEquals(CompileKind.VIEW_MAIN_TABLES, e.kind(), e.getMessage());
        assertEquals(List.of("U", "T,T2"), e.operands(), e.getMessage());
    }

    @Test
    @DisplayName("the name's first mapping is the view's column, as legend-engine reads it (until 2026-12-20 such a "
            + "view was a failure inside lite)")
    void theFirstMappingIsTheColumn() {
        for (String query : List.of(THE_CLASS, THE_VIEW)) {
            String sql = sql(view(TWICE), query);
            assertTrue(sql.contains("NAME"), sql);
            assertFalse(sql.contains("OTHER_ID"), sql);
        }
    }

    // ---- the view's record: what both upstream compilers refuse, on every edition

    /** The model's error {@code model} is refused with, on every edition's compile check too. */
    private static ModelException refused(String model, String name) {
        ModelException e = assertThrows(ModelException.class, () -> Compiler.compileModel(model), name);
        CompileKind kind = java.util.Objects.requireNonNull(e.kind(), name + ": " + e.getMessage());
        for (Edition edition : Edition.values()) {
            List<String> failures = check(model, edition);
            assertEquals(1, failures.size(), name + ", " + edition + ": " + failures);
            assertTrue(failures.get(0).contains(kind.sentence(e.operands())), name + ", " + edition + ": "
                    + failures);
        }
        return e;
    }

    private static void refused(String model, String name, CompileKind kind, List<String> operands) {
        ModelException e = refused(model, name);
        assertEquals(kind, e.kind(), name + ": " + e.getMessage());
        assertEquals(operands, e.operands(), name + ": " + e.getMessage());
    }

    private static void compilesOnEveryEdition(String model, String name) {
        assertDoesNotThrow(() -> Compiler.compileModel(model), name);
        for (Edition edition : Edition.values()) {
            assertEquals(List.of(), check(model, edition), name + ", " + edition);
        }
    }

    private static final String ID = "      id: T.ID PRIMARY KEY";

    @Test
    @DisplayName("a view's filter no database declares is the model's error, in legend-pure's sentence: named "
            + "directly, in another database, and through joins, which nothing checked")
    void aViewsFilterIsDeclared() {
        refused(unread("      ~filter NOPE\n" + ID), "direct", CompileKind.VIEW_FILTER_MISSING,
                List.of("NOPE", "DB"));
        refused(viewWith("      ~filter NOPE"), "direct, read by the mapping", CompileKind.VIEW_FILTER_MISSING,
                List.of("NOPE", "DB"));
        refused(unread("      ~filter [model::Other]NOPE\n" + ID), "in another database",
                CompileKind.VIEW_FILTER_MISSING, List.of("NOPE", "Other"));
        refused(unread("      ~filter [model::DB]@T_T2 | [model::DB]NOPE\n" + ID), "through a join",
                CompileKind.VIEW_FILTER_MISSING, List.of("NOPE", "DB"));
        assertEquals("The filter 'NOPE' has not been found.",
                CompileKind.VIEW_FILTER_MISSING.sentence(List.of("NOPE", "DB")));
    }

    @Test
    @DisplayName("a join a view navigates that no database declares is the model's error: in a column, in the "
            + "column of another database's join, and on the way to the filter")
    void aViewsJoinsAreDeclared() {
        refused(unreadView("      x: @NoJoin | T2.LABEL"), "a column", CompileKind.VIEW_JOIN_MISSING,
                List.of("NoJoin", "DB"));
        refused(unreadView("      x: [model::Other]@NoJoin | T2.LABEL"), "another database's",
                CompileKind.VIEW_JOIN_MISSING, List.of("NoJoin", "Other"));
        refused(unread("      ~filter [model::DB]@NOPEJ | [model::DB]F2\n" + ID), "the filter's",
                CompileKind.VIEW_JOIN_MISSING, List.of("NOPEJ", "DB"));
        assertEquals("The join 'NoJoin' has not been found in the database 'DB'",
                CompileKind.VIEW_JOIN_MISSING.sentence(List.of("NoJoin", "DB")));
    }

    @Test
    @DisplayName("a group-by key naming a column its table has not is the model's error")
    void aViewsGroupByKeysAreDeclared() {
        refused(unread("      ~groupBy (T.NOPE)\n" + ID), "a group-by key", CompileKind.MISSING_STORE_COLUMN,
                List.of("NOPE", "T"));
    }

    @Test
    @DisplayName("no shape lite cannot write hides the view's own error: the record reads the view as written, "
            + "before anything is translated (until 2026-12-20 the first gap ended the lift, and the view compiled)")
    void aGapHidesNoError() {
        String gap = ID + ",\n      g: array_first(T.DOC),\n";
        refused(unread(gap + "      y: T.NOPE"), "an unknown column", CompileKind.MISSING_STORE_COLUMN,
                List.of("NOPE", "T"));
        refused(unread(gap + "      y: @NoJoin | T2.LABEL"), "an unknown join", CompileKind.VIEW_JOIN_MISSING,
                List.of("NoJoin", "DB"));
        refused(unread(gap + "      y: T2.LABEL"), "two root tables", CompileKind.VIEW_MAIN_TABLES,
                List.of("U", "T,T2"));
        refused(unread("      ~filter NOPE\n" + gap + "      y: T.NAME"), "an unknown filter",
                CompileKind.VIEW_FILTER_MISSING, List.of("NOPE", "DB"));
        refused(unread("      ~filter [model::DB]@NOPEJ | [model::DB]NOPE\n" + ID), "both missing",
                CompileKind.VIEW_FILTER_MISSING, List.of("NOPE", "DB"));
    }

    @Test
    @DisplayName("the first error is legend-engine's first: a column's names, the root table, a group-by key, the "
            + "filter")
    void theRecordsOrderIsLegendEngines() {
        refused(unread("      ~filter NOPE\n" + ID + ",\n      x: @NoJoin | T2.LABEL"), "a join before the filter",
                CompileKind.VIEW_JOIN_MISSING, List.of("NoJoin", "DB"));
        refused(unread("      ~filter NOPE\n" + ID + ",\n      x: T2.LABEL"), "the root before the filter",
                CompileKind.VIEW_MAIN_TABLES, List.of("U", "T,T2"));
        refused(unread("      ~groupBy (T.NOPE)\n" + ID + ",\n      x: T2.LABEL"), "the root before a group-by key",
                CompileKind.VIEW_MAIN_TABLES, List.of("U", "T,T2"));
    }

    // ---- the one root table: both upstream compilers' rule

    /** A view written as {@code body}; the root tables lite finds by the upstream compilers' rule: one (it compiles),
     *  none, or the names the refusal lists; and {@code run}, the probe of {@code view-rules.tsv} (the homework's
     *  folder) that asked both upstream compilers this view, null where that file holds no such run, so the row is
     *  their rule as lite reads it. */
    record Rooted(String name, String body, @com.legend.base.Nullable String tables,
            @com.legend.base.Nullable String run) {
        @Override
        public String toString() {
            return name + (run != null ? " (run through both: view-rules.tsv " + run + ")"
                    : " (not in view-rules.tsv: their rule, as lite reads it)");
        }
    }

    private static final String ONE_ROOT = "one";

    static java.util.stream.Stream<Rooted> roots() {
        return java.util.stream.Stream.of(
                new Rooted("two columns of two tables", ID + ",\n      x: T2.LABEL", "T,T2", "v15_two_tables_no_join"),
                new Rooted("a join column whose chain does not start at the root",
                        ID + ",\n      x: @T2_T3 | T3.LABEL", "T,T2", "f13_join_not_from_the_root"),
                new Rooted("a chain written out of order", ID + ",\n      x: @T2_T3 > @T_T2 | T2.LABEL", "T,T2",
                        "g16_join_chain_out_of_order"),
                new Rooted("two tables of one name, in two schemas", ID + ",\n      x: S.T.NAME", "T,T",
                        "g17_two_tables_of_one_name"),
                new Rooted("a view and a table", "      id: W.id,\n      x: T.NAME", "T,W", "g18_a_view_and_a_table"),
                new Rooted("a column of another database beside a root", ID + ",\n      x: [model::Other]OT.ID",
                        "OT,T", "g05_column_of_another_database"),
                new Rooted("only a literal", "      x: 'abc'", null, "g03_only_a_literal"),
                new Rooted("one column of two tables, alone", "      x: concat(T.NAME, T2.LABEL)", null,
                        "g04_one_column_two_tables_alone"),
                new Rooted("a function of one table's two columns, alone", "      x: concat(T.NAME, T.NAME)", null,
                        "g10_function_of_one_table_twice_alone"),
                new Rooted("only a join's target", "      x: {target}.NAME", null, "g13_only_a_target"),
                new Rooted("one column of two tables beside a root", ID + ",\n      x: concat(T.NAME, T2.LABEL)",
                        ONE_ROOT, null),
                new Rooted("a function of one column, alone", "      x: toUpper(T.NAME)", ONE_ROOT,
                        "g09_function_of_one_table_alone"),
                new Rooted("a function of a function of one column, alone", "      x: concat(toUpper(T.NAME), 'a')",
                        ONE_ROOT, "g23_nested_function_one_table"),
                new Rooted("a join column from the root", ID + ",\n      x: @T_T2 | T2.LABEL", ONE_ROOT, "v11_join_ok"),
                new Rooted("a join column alone: the root is the table its chain starts from",
                        "      x: @T_T2 | T2.LABEL", ONE_ROOT, "g21_join_alone"),
                new Rooted("a join whose condition names the other table first", ID + ",\n      x: @T2_T | T2.LABEL",
                        ONE_ROOT, "g19_join_written_target_first"),
                new Rooted("a chain in order", ID + ",\n      x: @T_T2 > @T2_T3 | T3.LABEL", ONE_ROOT,
                        "g15_join_chain_in_order"),
                new Rooted("a self join alone", "      x: @TT | T.NAME", ONE_ROOT, "g12_self_join_alone"),
                new Rooted("a join column naming a table its join does not reach",
                        ID + ",\n      x: @T_T2 | T3.LABEL", ONE_ROOT, null),
                new Rooted("a join column that names no column, alone: the table its chain starts from",
                        "      x: @T_T2", ONE_ROOT, null),
                new Rooted("a view on a view", "      id: W.id,\n      x: W.wname", ONE_ROOT, "f14_view_on_view"),
                new Rooted("a literal beside a root", ID + ",\n      x: 'abc'", ONE_ROOT, "g08_literal_beside_a_root"));
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.MethodSource("roots")
    @DisplayName("a view's root table, by the rule both upstream compilers share: a row run through both names its "
            + "probe in view-rules.tsv, and a row that names none is their rule as lite reads it, not run on them")
    void aViewsRootTable(Rooted probe) {
        String model = unread(probe.body());
        if (ONE_ROOT.equals(probe.tables())) {
            assertDoesNotThrow(() -> Compiler.compileModel(model), probe.name());
            assertEquals(List.of(), check(model, Edition.ENGINE), probe.name());
        } else if (probe.tables() == null) {
            refused(model, probe.name(), CompileKind.VIEW_NO_MAIN_TABLE, List.of("U"));
        } else {
            refused(model, probe.name(), CompileKind.VIEW_MAIN_TABLES, List.of("U", probe.tables()));
        }
    }

    @Test
    @DisplayName("the two root-table sentences are the upstream compilers', which share them")
    void theRootTableSentences() {
        assertEquals("Unable to determine mainTable for View: U",
                CompileKind.VIEW_NO_MAIN_TABLE.sentence(List.of("U")));
        assertEquals("View: U contains multiple main tables: [T,T2] there should be only one root Table for Views",
                CompileKind.VIEW_MAIN_TABLES.sentence(List.of("U", "T,T2")));
    }

    @Test
    @DisplayName("a join column answers through its join, and a view on a view through the inner view")
    void aRootedViewAnswers() {
        String joined = sql(view("      x: @T_T2 | T2.LABEL"), THE_VIEW);
        assertTrue(joined.contains("LABEL") && joined.toUpperCase(java.util.Locale.ROOT).contains("JOIN"), joined);
        String onAView = sql(view("      x: T.NAME").replace("      id: T.ID PRIMARY KEY,\n      x: T.NAME",
                "      id: W.id,\n      x: W.wname"), THE_VIEW);
        assertTrue(onAView.contains("NAME"), onAView);
    }

    @Test
    @DisplayName("one column that reads two tables no join of the view connects compiles, as both upstream compilers "
            + "compile it, and the query that reads the view meets the gap (until 2026-12-20 lite refused the model)")
    void oneColumnOfTwoTablesIsAGap() {
        String model = view("      x: concat(T.NAME, T2.LABEL)");
        compilesOnTheUpstreamEditions(model, "one column of two tables");
        NotImplementedException byName = assertThrows(NotImplementedException.class, () -> sql(model, THE_VIEW));
        assertTrue(byName.getMessage().startsWith("the view 'V' of model::DB is not supported: "),
                byName.getMessage());
        assertTrue(byName.getMessage().contains("'T2' not in scope"), byName.getMessage());
    }

    private static void compilesOnTheUpstreamEditions(String model, String name) {
        assertDoesNotThrow(() -> Compiler.compileModel(model), name);
        assertEquals(List.of(), check(model, Edition.ENGINE), name);
        assertEquals(List.of(), check(model, Edition.PURE), name);
    }

    // ---- a view's filter

    @Test
    @DisplayName("a view's filter is read by the query, and a filter of another database is found there")
    void aViewsFilter() {
        compilesOnEveryEdition(viewWith("      ~filter F"), "a direct filter");
        String filtered = sql(viewWith("      ~filter F"), THE_VIEW);
        assertTrue(filtered.contains("> 0"), filtered);
        assertDoesNotThrow(() -> Compiler.compileModel(viewWith("      ~filter [model::Other]OF")));
        assertEquals(List.of(), check(viewWith("      ~filter [model::Other]OF"), Edition.ENGINE));
    }

    @Test
    @DisplayName("a filter reached through joins reads the table they end at; one that reads another, the view's root "
            + "among them, is the model's error, raised at run")
    void aFilterThroughJoinsReadsTheTableTheyEndAt() {
        String kept = viewWith("      ~filter [model::DB]@T_T2 | [model::DB]F2");
        compilesOnEveryEdition(kept, "on T2");
        for (String query : List.of(THE_VIEW, THE_CLASS)) {
            String sql = sql(kept, query);
            assertTrue(sql.contains("LABEL = 'a'"), sql);
        }
        String onTheRoot = viewWith("      ~filter [model::DB]@T_T2 | [model::DB]F");
        String sentence = "The view V reads the table 'T' in its filter, whose joins end at the table 'T2'";
        compilesOnTheUpstreamEditions(onTheRoot, "on T");
        List<String> lite = check(onTheRoot, Edition.LITE);
        assertEquals(1, lite.size(), lite.toString());
        assertTrue(lite.get(0).contains(sentence), lite.toString());
        ModelException byName = assertThrows(ModelException.class, () -> sql(onTheRoot, THE_VIEW));
        assertTrue(byName.getMessage().contains(sentence), byName.getMessage());
        assertTrue(CompileKind.raisedAtRun(byName), byName.getMessage());
    }

    @Test
    @DisplayName("a filter through joins of a view whose table is another database's is a gap: the model compiles as "
            + "legend-engine's, and only a query that reads the view is refused")
    void aFilterThroughJoinsOfAnotherDatabasesTableIsAGap() {
        for (String type : List.of("", "(INNER) ", "(OUTER) ")) {
            String body = "      ~filter [model::Other]" + type + "@OSELF | [model::Other]OF\n      id: [model::Other]OT.ID PRIMARY KEY";
            String model = unread(body).replace("   Filter OF(", "   Join OSELF(OT.ID = {target}.ID)\n   Filter OF(");
            assertEquals(List.of(), check(model, Edition.ENGINE), type);
            assertTrue(sql(model, THE_CLASS).contains("NAME"), type);
            NotImplementedException byName = assertThrows(NotImplementedException.class,
                    () -> sql(model, "|#>{model::DB.U}#->select(~[id])->from(model::RT)"), type);
            assertTrue(byName.getMessage().startsWith("the view 'U' of model::DB is not supported: "), byName.getMessage());
        }
    }

    @Test
    @DisplayName("a filter that reads a table the view does not join is the model's error, raised at run: both "
            + "upstream compilers compile it and every query on it fails in legend-engine, so lite's edition refuses "
            + "it at compile and every edition at the first query that reads the view (check what is asked)")
    void aFilterReadingATableTheViewDoesNotJoinIsRaisedAtRun() {
        String model = viewWith("      ~filter F2");
        String sentence = CompileKind.VIEW_TABLE_NOT_JOINED.sentence(List.of("V", "T2", "T"));
        assertEquals("The view V reads the table 'T2' in its filter, which it does not join: its root table is 'T'",
                sentence);
        compilesOnTheUpstreamEditions(model, "a filter reading T2");
        List<String> lite = check(model, Edition.LITE);
        assertEquals(1, lite.size(), lite.toString());
        assertTrue(lite.get(0).contains(sentence), lite.toString());
        // the query that reads the view, by its name and through the mapping, on every edition
        ModelException byName = assertThrows(ModelException.class, () -> sql(model, THE_VIEW));
        assertTrue(byName.getMessage().contains(sentence), byName.getMessage());
        assertTrue(CompileKind.raisedAtRun(byName), byName.getMessage());
        MappingResolutionException byClass =
                assertThrows(MappingResolutionException.class, () -> sql(model, THE_CLASS));
        assertTrue(byClass.getMessage().contains(sentence), byClass.getMessage());
        // the same filter where a column joins the table it reads: the view joins T2, and the query reads it
        String joined = sql(viewWith("      ~filter F2").replace("      x: T.NAME\n", "      x: @T_T2 | T2.LABEL\n"),
                THE_VIEW);
        assertTrue(joined.contains("LABEL"), joined);
        for (Edition edition : Edition.values()) {
            assertEquals(List.of(), check(viewWith("      ~filter F2").replace("      x: T.NAME\n",
                    "      x: @T_T2 | T2.LABEL\n"), edition), edition.toString());
        }
    }

    /** {@code model} with a view G that lite cannot lift yet (its column {@code g} calls a function with no lowering)
     *  and a join from T to it: a view whose column navigates {@code @T_G} meets G's gap where its lift writes the
     *  join, before its own filter. */
    private static String withAViewLiteCannotLift(String model) {
        String join = "   Join T_T2(T.OTHER_ID = T2.ID)\n";
        String firstView = "   View W\n";
        assertTrue(model.contains(join) && model.contains(firstView), "the model has no " + join + " or " + firstView);
        return model.replace(join, join + "   Join T_G(T.OTHER_ID = G.id)\n")
                .replace(firstView, "   View G\n   (\n      id: T.ID PRIMARY KEY,\n      gname: T.NAME,\n"
                        + "      g: array_first(T.DOC)\n   )\n" + firstView);
    }

    @Test
    @DisplayName("a filter that reads a table the view does not join is found before the lift, so a gap the lift "
            + "meets first hides it on no edition and on no route: a column's join to a view lite cannot lift yet "
            + "(until 2026-12-21 the lift found it after writing the columns' joins, and lite's edition compiled the "
            + "model; the third audit of PR #386, S1)")
    void aGapHidesNoFilterReadingATableTheViewDoesNotJoin() {
        record Written(String view, String model) {
        }
        String unread = withAViewLiteCannotLift(unread("      ~filter F2\n" + ID + ",\n      x: @T_G | G.gname"));
        String read = withAViewLiteCannotLift(viewWith("      ~filter F2")
                .replace(COLUMN_X, "      x: @T_G | G.gname\n"));
        for (Written written : List.of(new Written("U", unread), new Written("V", read))) {
            String view = written.view();
            String sentence = CompileKind.VIEW_TABLE_NOT_JOINED.sentence(List.of(view, "T2", "T"));
            compilesOnTheUpstreamEditions(written.model(), view);
            List<String> lite = check(written.model(), Edition.LITE);
            assertEquals(1, lite.size(), view + ": " + lite);
            assertTrue(lite.get(0).contains(sentence), view + ": " + lite);
            // the query that names the view meets the model's error, not the gap of the view its join reaches
            ModelException byName = assertThrows(ModelException.class,
                    () -> sql(written.model(), "|#>{model::DB." + view + "}#->select(~[x])->from(model::RT)"), view);
            assertTrue(byName.getMessage().contains(sentence), byName.getMessage());
            assertTrue(CompileKind.raisedAtRun(byName), byName.getMessage());
        }
        // through the mapping that reads it
        MappingResolutionException byClass = assertThrows(MappingResolutionException.class, () -> sql(read, THE_CLASS));
        assertTrue(byClass.getMessage().contains(CompileKind.VIEW_TABLE_NOT_JOINED.sentence(List.of("V", "T2", "T"))),
                byClass.getMessage());
        // and G is the gap it was, where a query needs its rows
        NotImplementedException ofG = assertThrows(NotImplementedException.class,
                () -> sql(unread, "|#>{model::DB.G}#->select(~[gname])->from(model::RT)"));
        assertTrue(ofG.getMessage().startsWith("the view 'G' of model::DB is not supported: "), ofG.getMessage());
    }

    @Test
    @DisplayName("a view joins every table one of its joins reaches, from its root: a filter on T2 reads a table the "
            + "view joins through a join column's function, a join inside a function, and a group-by key's join")
    void aViewJoinsWhatItsJoinsReach() {
        record Joined(String body, String column) {
        }
        for (Joined joined : List.of(
                new Joined("      ~filter F2\n" + ID + ",\n      x: @T_T2 | concat(T2.LABEL, T2.LABEL)", "x"),
                new Joined("      ~filter F2\n" + ID + ",\n      x: concat(T.NAME, @T_T2 | T2.LABEL)", "x"),
                new Joined("      ~filter F2\n      ~groupBy (@T_T2 | T2.LABEL)\n" + ID + ",\n      x: T.NAME",
                        "id"))) {
            String model = unread(joined.body());
            assertDoesNotThrow(() -> Compiler.compileModel(model), joined.body());
            assertEquals(List.of(), check(model, Edition.ENGINE), joined.body());
            for (Edition edition : Edition.values()) {
                assertTrue(check(model, edition).stream().noneMatch(f -> f.contains("which it does not join")),
                        joined.body() + ", " + edition);
            }
            String sql = sql(model, "|#>{model::DB.U}#->select(~[" + joined.column() + "])->from(model::RT)");
            assertTrue(sql.contains("LABEL = 'a'"), joined.body() + ": " + sql);
        }
    }

    /** The model with a table Q that only the schema S declares, two filters, on {@code S.Q} and on {@code S.T} (the
     *  schema's table T, another table than the top level's of the same plain name), and a view U written as
     *  {@code body}. */
    private static String withASchemasTables(String body) {
        String schemasT = "      Table T\n      (\n          ID INTEGER PRIMARY KEY,\n          NAME VARCHAR(20)\n"
                + "      )\n   )\n";
        assertTrue(MODEL.contains(schemasT), "the model has no " + schemasT);
        return unread(body).replace(schemasT, schemasT.replace("      )\n   )\n", "      )\n      Table Q\n      (\n"
                + "          ID INTEGER PRIMARY KEY,\n          NAME VARCHAR(20)\n      )\n   )\n"
                + "   Filter FQ(S.Q.ID > 0)\n   Filter FST(S.T.ID > 0)\n"));
    }

    /** {@code model} with a table T of model::Other's own, which has an ID and no NAME, and a filter of model::Other's
     *  on it, OFT. */
    private static String withAnotherDatabasesT(String model) {
        String othersFilter = "   Filter OF(OT.ID > 0)\n";
        assertTrue(model.contains(othersFilter), "the model has no " + othersFilter);
        return model.replace(othersFilter, "   Table T\n   (\n       ID INTEGER PRIMARY KEY\n   )\n" + othersFilter
                + "   Filter OFT(T.ID > 0)\n");
    }

    @Test
    @DisplayName("a table a view's filter reads is named by its plain name, as legend-engine reads a view's filter "
            + "on its root: a filter on S.Q over a view on Q (a table only the schema S declares), on S.T over a view "
            + "on the top level's T, and on another database's T, compiles on every edition and is read on the root, "
            + "by name and through a mapping (until 2026-12-21 lite compared the tables themselves, refused the last "
            + "two, and could not read the first: the fourth audit of PR #386, M1)")
    void aFiltersTableIsNamedByItsPlainName() {
        record Read(String name, String model) {
        }
        String byU = "|#>{model::DB.U}#->select(~[x])->from(model::RT)";
        for (Read read : List.of(
                new Read("S.Q over Q",
                        withASchemasTables("      ~filter FQ\n      id: Q.ID PRIMARY KEY,\n      x: Q.NAME")),
                new Read("S.T over T", withASchemasTables("      ~filter FST\n" + ID + ",\n      x: T.NAME")),
                new Read("another database's T over T", withAnotherDatabasesT(
                        unread("      ~filter [model::Other]OFT\n" + ID + ",\n      x: T.NAME"))))) {
            compilesOnEveryEdition(read.model(), read.name());
            String sql = sql(read.model(), byU);
            assertTrue(sql.contains("NAME") && sql.contains("ID > 0"), read.name() + ": " + sql);
        }
        // another database's T over T, on the view the mapping reads: by the class and by the view's name
        String mapped = withAnotherDatabasesT(viewWith("      ~filter [model::Other]OFT"));
        compilesOnEveryEdition(mapped, "another database's T over T, read by the mapping");
        for (String query : List.of(THE_CLASS, THE_VIEW)) {
            String sql = sql(mapped, query);
            assertTrue(sql.contains("ID > 0"), query + ": " + sql);
        }
    }

    /** The model with a table T4 no join reaches, and two filters: F3 on T3, F4 on T4. */
    private static String withT4(String model) {
        String filter = "   Filter F2(T2.LABEL = 'a')\n";
        assertTrue(model.contains(filter), "the model has no " + filter);
        return model.replace(filter, filter + "   Filter F3(T3.LABEL = 'a')\n   Table T4\n   (\n"
                + "       ID INTEGER PRIMARY KEY\n   )\n   Filter F4(T4.ID > 0)\n");
    }

    private static final String NESTED = "@T_T2 | concat(T2.LABEL, @T2_T3 | T3.LABEL)";

    @Test
    @DisplayName("a navigation inside another navigation's terminal starts where the outer chain ends: T3 of " + NESTED
            + " is a table the view joins, so a filter on it is no error (the query meets the lift's gap for the "
            + "shape), and a filter on T4, which no join reaches, is still the model's error, through a column and "
            + "through a group-by key (until 2026-12-21 the record walked the inner join from the root, the fourth "
            + "audit of PR #386, S1, then left such a view's filter unchecked, the fifth audit, M1)")
    void aNavigationInsideATerminalStartsWhereItsChainEnds() {
        String byU = "|#>{model::DB.U}#->select(~[id])->from(model::RT)";
        // a filter on T3, which the inner join reaches from T2: no edition calls it a table the view does not join
        String onT3 = withT4(unread("      ~filter F3\n" + ID + ",\n      x: " + NESTED));
        assertDoesNotThrow(() -> Compiler.compileModel(onT3));
        assertEquals(List.of(), check(onT3, Edition.ENGINE));
        for (Edition edition : Edition.values()) {
            assertTrue(check(onT3, edition).stream().noneMatch(f -> f.contains("which it does not join")),
                    edition.toString());
        }
        NotImplementedException gap = assertThrows(NotImplementedException.class, () -> sql(onT3, byU));
        assertTrue(gap.getMessage().startsWith("the view 'U' of model::DB is not supported: "), gap.getMessage());
        assertFalse(gap.getMessage().contains("which it does not join"), gap.getMessage());
        // a filter on T4, through a group-by key and through a column that nest the same navigation
        String sentence = CompileKind.VIEW_TABLE_NOT_JOINED.sentence(List.of("U", "T4", "T"));
        String byKey = withT4(unread("      ~filter F4\n      ~groupBy (" + NESTED + ")\n" + ID + ",\n      x: T.NAME"));
        String byColumn = withT4(unread("      ~filter F4\n" + ID + ",\n      x: " + NESTED));
        compilesOnTheUpstreamEditions(byKey, "a group-by key");
        List<String> lite = check(byKey, Edition.LITE);
        assertEquals(1, lite.size(), lite.toString());
        assertTrue(lite.get(0).contains(sentence), lite.toString());
        assertDoesNotThrow(() -> Compiler.compileModel(byColumn));
        assertEquals(List.of(), check(byColumn, Edition.ENGINE));
        for (String model : List.of(byKey, byColumn)) {
            ModelException byName = assertThrows(ModelException.class, () -> sql(model, byU));
            assertTrue(byName.getMessage().contains(sentence), byName.getMessage());
            assertTrue(CompileKind.raisedAtRun(byName), byName.getMessage());
        }
    }

    // ---- a column's tables: legend-pure's rule

    @Test
    @DisplayName("a column that names a table of a database the view's own does not include, or a join's {target}, "
            + "or through a join no table at all, compiles on legend-engine's edition and is refused on "
            + "legend-pure's and lite's, in legend-pure's sentence")
    void aColumnsTablesFollowTheEdition() {
        record Probe(String body, String table) {
        }
        for (Probe probe : List.of(
                new Probe(ID + ",\n      x: {target}.NAME", "null"),
                new Probe(ID + ",\n      g: array_first(T.DOC),\n      x: {target}.NAME", "null"),
                new Probe("      x: [model::Other]OT.ID", "OT"),
                new Probe(ID + ",\n      x: @T_T2 | concat(T2.LABEL, T2.LABEL)", "null"),
                new Probe(ID + ",\n      x: @T_T2", "null"))) {
            String model = unread(probe.body());
            assertDoesNotThrow(() -> Compiler.compileModel(model), probe.body());
            assertEquals(List.of(), check(model, Edition.ENGINE), probe.body());
            String sentence = CompileKind.VIEW_TABLE_OF_ANOTHER_DATABASE.sentence(
                    List.of("U", "model::DB", probe.table()));
            for (Edition edition : List.of(Edition.PURE, Edition.LITE)) {
                List<String> failures = check(model, edition);
                assertEquals(1, failures.size(), probe.body() + ", " + edition + ": " + failures);
                assertTrue(failures.get(0).contains(sentence), probe.body() + ", " + edition + ": " + failures);
            }
        }
        assertEquals("All tables referenced in View: U should come from the View's owning or included DB: "
                + "'model::DB', table: 'null' does not",
                CompileKind.VIEW_TABLE_OF_ANOTHER_DATABASE.sentence(List.of("U", "model::DB", "null")));
    }

    @Test
    @DisplayName("on legend-engine's edition the query that reads a view with a {target} column meets the gap")
    void aTargetColumnIsAGapOfTheLift() {
        NotImplementedException byName = assertThrows(NotImplementedException.class,
                () -> sql(view("      x: {target}.NAME"), THE_VIEW));
        assertTrue(byName.getMessage().contains("{target}.NAME outside a join condition"), byName.getMessage());
    }

    // ---- a join navigation that reads no column

    private static final String NO_COLUMN = "a join navigation that reads no column at its end (@T_T2) is not "
            + "supported by this platform yet";

    @Test
    @DisplayName("a view's column that navigates a join and reads no column compiles on legend-engine's edition, its "
            + "root the table the join starts from, and a query on it is refused as a gap naming the view, by its name "
            + "and through a mapping (until 2026-12-21 the query failed inside lite; the third audit of PR #386, S2)")
    void aJoinThatReadsNoColumnIsAGap() {
        for (String body : List.of("      x: @T_T2", ID + ",\n      x: @T_T2")) {
            String model = unread(body);
            assertDoesNotThrow(() -> Compiler.compileModel(model), body);
            assertEquals(List.of(), check(model, Edition.ENGINE), body);
            NotImplementedException byName = assertThrows(NotImplementedException.class,
                    () -> sql(model, "|#>{model::DB.U}#->select(~[x])->from(model::RT)"), body);
            assertTrue(byName.getMessage().startsWith("the view 'U' of model::DB is not supported: "),
                    byName.getMessage());
            assertTrue(byName.getMessage().contains(NO_COLUMN), byName.getMessage());
        }
        String read = view("      x: @T_T2");
        assertEquals(List.of(), check(read, Edition.ENGINE));
        NotImplementedException byName = assertThrows(NotImplementedException.class, () -> sql(read, THE_VIEW));
        assertTrue(byName.getMessage().startsWith("the view 'V' of model::DB is not supported: "), byName.getMessage());
        assertTrue(byName.getMessage().contains(NO_COLUMN), byName.getMessage());
        MappingResolutionException byClass = assertThrows(MappingResolutionException.class, () -> sql(read, THE_CLASS));
        assertTrue(byClass.getMessage().contains(NO_COLUMN), byClass.getMessage());
    }

    @Test
    @DisplayName("the same navigation written as a value anywhere else is the same gap, where the first query failed "
            + "inside lite: a function's argument in a view's column, a view's filter, a view's group-by key, and a "
            + "mapping's property, whose expression the same translator writes")
    void aJoinThatReadsNoColumnIsAGapWhereverItIsAValue() {
        String filter = "   Filter F2(T2.LABEL = 'a')\n";
        String mapping = "~mainTable [model::DB]V\n    id: [model::DB]V.id,\n    name: [model::DB]V.x\n";
        assertTrue(MODEL.contains(filter) && MODEL.contains(mapping), "the model has no " + filter + " or " + mapping);
        record Written(String name, String model, String query) {
        }
        String byU = "|#>{model::DB.U}#->select(~[x])->from(model::RT)";
        for (Written written : List.of(
                new Written("a function's argument", unread(ID + ",\n      x: isNotNull(@T_T2)"), byU),
                new Written("a filter", unread("      ~filter FJ\n" + ID + ",\n      x: T.NAME")
                        .replace(filter, filter + "   Filter FJ(isNotNull(@T_T2))\n"), byU),
                new Written("a group-by key", unread("      ~groupBy (@T_T2)\n" + ID + ",\n      x: T.NAME"),
                        "|#>{model::DB.U}#->select(~[id])->from(model::RT)"),
                new Written("a mapping's property", MODEL.replace(mapping, "~mainTable [model::DB]T\n"
                        + "    id: [model::DB]T.ID,\n    name: concat([model::DB]@T_T2, 'a')\n"), THE_CLASS))) {
            compilesOnEveryEdition(written.model(), written.name());
            NotImplementedException refused = assertThrows(NotImplementedException.class,
                    () -> sql(written.model(), written.query()), written.name());
            assertTrue(refused.getMessage().contains(NO_COLUMN), written.name() + ": " + refused.getMessage());
        }
    }

    // ---- a column's expression: typed at compile on lite's edition alone

    @Test
    @DisplayName("a column the typer refuses compiles on the two upstream editions, is refused at compile on "
            + "lite's, and on every edition by the query that reads the view")
    void aColumnsExpressionIsTypedAtCompileOnLitesEditionAlone() {
        for (String column : List.of("      x: madeUp(T.NAME)", "      x: parseInteger(T.ID)")) {
            String model = view(column);
            assertDoesNotThrow(() -> Compiler.compileModel(model), column);
            assertEquals(List.of(), check(model, Edition.ENGINE), column);
            assertEquals(List.of(), check(model, Edition.PURE), column);
            List<String> typed = check(model, Edition.LITE);
            assertFalse(typed.isEmpty(), column);
            assertTrue(typed.get(0).contains("in function 'model::DB$view$V'"), typed.toString());
            assertThrows(TypeInferenceException.class, () -> sql(model, THE_VIEW), column);
            assertThrows(RuntimeException.class, () -> sql(model, THE_CLASS), column);
        }
    }
}
