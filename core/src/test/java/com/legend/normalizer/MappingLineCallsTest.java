// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.error.LegendError;
import com.legend.executionplan.ExecutionPlan;
import com.legend.platform.CoreFn;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WHAT A MAPPING'S LINE CALLS AND READS, whatever it names: a line may call any function there is, in any shape, and
 * read a column of any name; each is typed as that call or that read, or refused as it, and no line ends in an error
 * of lite's own, which would hide every other error of the model.
 */
class MappingLineCallsTest {

    /** A mapping of {@code p}, of {@code type}, by {@code line}, beside a function that is wrong on its own. */
    private static String model(String type, String line) {
        return """
                ###Pure
                Class m::P { p: Any[*]; }
                function <<meta::pure::profiles::functionType.NormalizeRequiredFunction>> m::same(s: String[1]): String[1] { $s }
                ###Relational
                Database m::DB
                (
                  Table T (ID INTEGER PRIMARY KEY, A VARCHAR(20), B INTEGER, C VARCHAR(20), FK INTEGER)
                  Table U (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))
                  Join columns(T.FK = U.ID)
                )
                ###Mapping
                import m::*;
                Mapping m::M ( *m::P: Relational { ~mainTable [m::DB] T  p: [m::DB] T.A } )
                ###Connection
                RelationalDatabaseConnection m::Conn { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime m::RT { mappings: [m::M]; connections: [ m::DB: [ c0: m::Conn ] ]; }
                """.replace("p: Any[*]", "p: " + type).replace("p: [m::DB] T.A", "p: " + line);
    }

    private static String sql(String model) {
        ExecutionPlan plan = Compiler.query(Compiler.compileModel(model),
                "|m::P.all()->project(~[p: x|$x.p])->from(m::M, m::RT)").executionPlan("m::RT");
        return String.valueOf(((ExecutionPlan.TdsResult) plan.root()).sql()).replaceAll("\\s+", " ");
    }

    private static List<String> refusals(String model) {
        return Compiler.compileFailures(model, Edition.LITE).stream()
                .map(e -> e.getClass().getSimpleName() + ": " + e.getMessage()).toList();
    }

    @Test
    void aCallIsPlannedAsItsFunctions() {
        String[][] lines = {
            {"format('%s-%s', [T.A, T.C])", "printf('%s-%s', t0.A, t0.C)"},
            {"format('%s', [])", "printf('%s', NULL)"},
            {"limit([T.A, T.C], 1)", "array_slice([t0.A, t0.C], 1, 1)"},
            {"take(T.B, 1)", "array_slice(t0.B, 1, 1)"},
            {"limit(T.A, [])", "SELECT t0.A AS p"},
            {"union(T.A, T.C)", "list_concat("},
            // a function whose body is typed into its call
            {"same(T.A)", "SELECT t0.A AS p"},
        };
        for (String[] line : lines) {
            String sql = sql(model("Any[*]", line[0]));
            assertTrue(sql.contains(line[1]), line[0] + " -> " + sql);
        }
    }

    @Test
    void aCallItsFunctionDoesNotTakeIsRefusedInItsWordsAndHidesNoOtherError() {
        String[][] lines = {
            {"cast(T.A, T.C)", "expects (source, @Type)"},
            {"letFunction(T.A, T.C)", "malformed let: the variable name must be a string literal"},
            {"letFunction(T.A)", "malformed let: expected (name, value), got 1 argument(s)"},
            {"asc(T.A)", "expected a single ~column argument"},
            {"sourceUrl(T.A)", "sourceUrl expects a string-literal URL"},
            {"sortBy(T.A, [])", "expects a lambda argument in position 1"},
            {"take(T.A, 'x')", "expected Integer, got String"},
            {"slice(T.A, 1)", "no overload of 'meta::pure::functions::collection::slice' accepts 2 argument(s)"},
            {"tableReference(T.A, 'x')", "accepts 2 argument(s)"},
            {"filter(T.A, 1)", "filter"},
            {"eval(T.A)", "eval"},
        };
        String wrong = "\nfunction m::wrong(): Integer[1] { 'a' }\n";
        for (String[] line : lines) {
            List<String> refusals = refusals(model("Any[*]", line[0]).replaceFirst("\n###Relational", wrong + "###Relational"));
            assertEquals(2, refusals.size(), line[0] + " -> " + refusals);
            assertTrue(refusals.stream().anyMatch(r -> r.contains("m::M$class$m::P") && r.contains(line[1])),
                    line[0] + " -> " + refusals);
            assertTrue(refusals.stream().anyMatch(r -> r.contains("m::wrong")), line[0] + " -> " + refusals);
        }
    }

    @Test
    void everyFormInEveryShapeIsTypedOrRefused() {
        String[] shapes = {"", "T.A", "T.B, 1", "T.A, 'x'", "'x', T.A", "[T.A, T.C]", "[T.A, T.C], 1, 2", "T.A, []",
            "1 = 1, 'a', 'b'", "@columns | U.NAME, 1"};
        List<String> internal = new ArrayList<>();
        // (an if is the relational language's own, written by its translator)
        for (CoreFn form : EnumSet.complementOf(EnumSet.of(CoreFn.IF))) {
            for (String shape : shapes) {
                String line = form.parseName() + "(" + shape + ")";
                try {
                    Compiler.compileFailures(model("Any[*]", line), Edition.LITE).stream()
                            .filter(e -> !(e instanceof LegendError)).forEach(e -> internal.add(line + " -> " + e));
                } catch (RuntimeException thrown) {
                    internal.add(line + " threw " + thrown);
                }
            }
        }
        assertEquals(List.of(), internal);
    }

    @Test
    void aColumnNamedAsAMemberOfARowIsAColumn() {
        for (String name : List.of("rows", "columns", "values", "columnNames", "name", "type", "documentation",
                "keyValuePairs")) {
            String declares = """
                    Class m::P { p: String[0..1]; }
                    function m::rows(): meta::pure::metamodel::relation::Relation<(COLUMN:String, id:Integer)>[1]
                    { #>{m::DB.T}#->rename(~A, ~COLUMN)->rename(~ID, ~id)->select(~[COLUMN, id]) }
                    ###Relational
                    Database m::DB ( Table T (ID INTEGER PRIMARY KEY, A VARCHAR(10)) )
                    ###Mapping
                    Mapping m::M ( *m::P: Relation { ~func m::rows():Relation<Any>[1]  p: NAME } )
                    """.replace("NAME", name);
            assertEquals(List.of(), refusals(declares.replace("COLUMN", name)), name);
            List<String> missing = refusals(declares.replace("COLUMN", "other"));
            assertEquals(1, missing.size(), name + " -> " + missing);
            assertTrue(missing.get(0).contains("relation has no column '" + name + "'"), name + " -> " + missing);
        }
    }

    @Test
    void aJoinNamedAsAMemberOfARowIsItsJoin() {
        String sql = sql(model("String[0..1]", "[m::DB] @columns | U.NAME"));
        assertTrue(sql.contains("SELECT t1.NAME AS p FROM T AS t0 LEFT OUTER JOIN U AS t1 ON t0.FK = t1.ID"), sql);
    }

    @Test
    void aLetOfAModelFilterIsItsOwnWhateverItsName() {
        String model = """
                ###Pure
                Class m::P { p: String[0..1]; }
                Class m::S { v: String[0..1]; n: Integer[0..1]; }
                ###Relational
                Database m::DB ( Table T (ID INTEGER PRIMARY KEY, A VARCHAR(20), B INTEGER) )
                ###Mapping
                Mapping m::M
                (
                  *m::S: Relational { ~mainTable [m::DB] T  v: [m::DB] T.A, n: [m::DB] T.B }
                  *m::P: Pure { ~src m::S  ~filter if($src.n == 1, |let k = 2; $k == 3;, |true)  p: $src.v }
                )
                ###Connection
                RelationalDatabaseConnection m::Conn { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime m::RT { mappings: [m::M]; connections: [ m::DB: [ c0: m::Conn ] ]; }
                """;
        String sql = sql(model);
        assertTrue(sql.contains("WHERE CASE WHEN t0.B = 1 THEN 2 = 3 ELSE TRUE END"), sql);
        for (String own : List.of("src", "row", "r", "x")) {
            assertEquals(sql, sql(model.replace("let k", "let " + own).replace("$k", "$" + own)), own);
        }
    }

    @Test
    void aSetOfAJsonArrayIsTyped() {
        assertEquals(List.of(), refusals("""
                Class m::S { v: String[1]; }
                ###Mapping
                Mapping m::M
                ( *meta::json::JSONArray: Pure { ~src m::S  values: ^meta::json::JSONString(value = $src.v) } )
                """));
    }
}
