// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.error.CompileKind;
import com.legend.error.ModelException;
import com.legend.error.NotImplementedException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE RULES OF AN ARRAY OPERATION IN THE RELATIONAL LANGUAGE, AS LEGEND-ENGINE HOLDS THEM
 * ({@link com.legend.compiler.RelationalArrayRules}): a lambda over an array, a lambda's parameter, a {@code [*]} path.
 * Each probe below went through the real engine (4.145.0, the pin) on 2026-12-19, in the model it is tested in here:
 * what compiles there compiles here, and what is refused there is refused here, in the engine's sentence. Four are
 * refused by the engine with no sentence (a lambda where its compiler expects none: an "Error in" the element), and
 * by lite in its own ({@link CompileKind#LAMBDA_OUT_OF_PLACE}). legend-pure has no such grammar.
 *
 * <p>Read where the engine reads a relational operation: a mapping's line, a set's {@code ~groupBy} and
 * {@code ~primaryKey}, a database's join, filter and view. Until 2026-12-19 lite read none of it: every model here
 * that names a mapping compiled. Each edition's compile check is {@link EngineArrayRulesByEditionTest}'s.
 */
class EngineArrayRulesTest {

    /** A model both upstreams compile; each probe is it with one thing written into it. */
    private static final String MODEL = """
            ###Pure
            Class model::A
            {
               id: Integer[0..1];
               n: Integer[0..1];
            }
            ###Relational
            Database model::DB
            (
               Table T
               (
                   ID INTEGER PRIMARY KEY,
                   NAME VARCHAR(20),
                   DOC SEMISTRUCTURED,
                   DOCJ JSON
               )
               Table T2
               (
                   ID INTEGER PRIMARY KEY,
                   DOC2 SEMISTRUCTURED
               )
               View W
               (
                  ID: T.ID PRIMARY KEY,
                  WDOC: T.DOC,
                  WNAME: T.NAME
               )
               Join J(T.ID = T2.ID)
            )
            ###Mapping
            Mapping model::M
            (
              model::A: Relational
              {
                ~mainTable [model::DB]T
                id: [model::DB]T.ID,
                n: [model::DB]T.ID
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

    private static final String LAST_JOIN = "   Join J(T.ID = T2.ID)\n";
    private static final String MAIN_TABLE = "    ~mainTable [model::DB]T\n";
    private static final String LINE_OF_N = "    n: [model::DB]T.ID\n";

    /** The lambda most probes filter by: a document's whole number. */
    static final String HEADCOUNT = "d | extractFromSemiStructured($d, 'headcount', 'INTEGER')";

    /** {@link #MODEL} with {@code written} in place of {@code marker}, which is in it. */
    private static String with(String marker, String written) {
        assertTrue(MODEL.contains(marker), "the model has no " + marker);
        return MODEL.replace(marker, written);
    }

    /** The model with {@code more} declared in its database. */
    private static String database(String more) {
        return with(LAST_JOIN, LAST_JOIN + more + "\n");
    }

    /** The model whose set writes {@code clause} and maps {@code n} to {@code line}. */
    static String mapping(String clause, String line) {
        assertTrue(MODEL.contains(LINE_OF_N), "the model has no " + LINE_OF_N);
        return with(MAIN_TABLE, "    " + clause + "\n" + MAIN_TABLE).replace(LINE_OF_N, "    n: " + line + "\n");
    }

    /** One model: what it writes, and legend-engine's answer to it (no kind where it compiles). */
    record Probe(String name, String text, @com.legend.base.Nullable CompileKind kind, List<String> operands) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Probe compiles(String name, String text) {
        return new Probe(name, text, null, List.of());
    }

    private static Probe refused(String name, String text, CompileKind kind, String... operands) {
        return new Probe(name, text, kind, List.of(operands));
    }

    private static void judge(Probe probe, String model) {
        if (probe.kind() == null) {
            assertDoesNotThrow(() -> Compiler.compileModel(model), probe.name());
            return;
        }
        ModelException e = assertThrows(ModelException.class, () -> Compiler.compileModel(model), probe.name());
        assertEquals(probe.kind(), e.kind(), e.getMessage());
        assertEquals(probe.operands(), e.operands(), e.getMessage());
        assertTrue(e.getMessage().contains(probe.kind().sentence(probe.operands())), e.getMessage());
    }

    // ---- a mapping's line

    static List<Probe> lines() {
        return List.of(
                compiles("filter over column",
                        "array_size(array_filter([model::DB]T.DOC, " + HEADCOUNT + "))"),
                refused("column not semistructured",
                        "array_size(array_filter([model::DB]T.NAME, " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "NAME"),
                refused("extract scalar",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'divisions', "
                                + "'INTEGER'), " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_NOT_A_COLLECTION, "INTEGER"),
                compiles("extract array type",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'divisions', "
                                + "'INTEGER[]'), " + HEADCOUNT + "))"),
                compiles("extract array type lower case",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'divisions', "
                                + "'integer[]'), " + HEADCOUNT + "))"),
                refused("extract unknown array type",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'divisions', "
                                + "'Foo[]'), " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_TYPE, "FOO"),
                refused("filter two parameters",
                        "array_size(array_filter([model::DB]T.DOC, (d, e | extractFromSemiStructured($d, "
                                + "'headcount', 'INTEGER'))))",
                        CompileKind.ARRAY_LAMBDA_PARAMETERS, "array_filter", "1", "2"),
                compiles("reduce ok",
                        "array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), 0)"),
                refused("reduce one parameter",
                        "array_reduce([model::DB]T.DOC, d | plus($d, 1), 0)",
                        CompileKind.ARRAY_LAMBDA_PARAMETERS, "array_reduce", "2", "1"),
                refused("reduce no seed",
                        "array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)))",
                        CompileKind.ARRAY_REDUCE_ARGUMENTS),
                refused("reduce seed a column",
                        "array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), [model::DB]T.ID)",
                        CompileKind.ARRAY_REDUCE_STARTING_VALUE),
                compiles("filter over filter",
                        "array_size(array_filter(array_filter([model::DB]T.DOC, " + HEADCOUNT + "), " + HEADCOUNT
                                + "))"),
                compiles("filter over transform extract",
                        "array_size(array_filter(array_transform([model::DB]T.DOC, d | "
                                + "extractFromSemiStructured($d, 'x', 'INTEGER')), d | equal($d, 1)))"),
                refused("filter over transform other",
                        "array_size(array_filter(array_transform([model::DB]T.DOC, d | plus($d, 1)), d | "
                                + "equal($d, 1)))",
                        CompileKind.ARRAY_LAMBDA_TRANSFORM_ELEMENT),
                refused("filter over function",
                        "array_size(array_filter(concat([model::DB]T.NAME, 'x'), " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                refused("unbound parameter",
                        "array_size(array_filter([model::DB]T.DOC, d | extractFromSemiStructured($z, "
                                + "'headcount', 'INTEGER')))",
                        CompileKind.LAMBDA_PARAMETER_NOT_IN_SCOPE, "z"),
                refused("parameter outside a lambda",
                        "plus($d, 1)",
                        CompileKind.LAMBDA_PARAMETER_NOT_IN_SCOPE, "d"),
                compiles("second argument no lambda",
                        "array_size(array_filter([model::DB]T.DOC, 1))"),
                compiles("transform alone",
                        "array_transform([model::DB]T.DOC, d | extractFromSemiStructured($d, 'x', 'INTEGER'))"),
                refused("lambda of another function",
                        "madeUp([model::DB]T.DOC, " + HEADCOUNT + ")",
                        CompileKind.LAMBDA_OUT_OF_PLACE),
                compiles("filter over flatten transform",
                        "array_size(array_filter(array_flatten(array_transform([model::DB]T.DOC, d | "
                                + "extractFromSemiStructured($d, 'xs', 'INTEGER[]'))), d | equal($d, 1)))"),
                compiles("filter over flatten of a column",
                        "array_size(array_filter(array_flatten([model::DB]T.DOC), " + HEADCOUNT + "))"),
                compiles("filter over other tables column",
                        "array_size(array_filter([model::DB]T2.DOC2, " + HEADCOUNT + "))"),
                compiles("extract semistructured",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'divisions', "
                                + "'SEMISTRUCTURED'), " + HEADCOUNT + "))"),
                compiles("reduce seed string",
                        "array_reduce([model::DB]T.DOC, (d, acc | concat($acc, 'x')), '')"),
                compiles("filter three arguments",
                        "array_size(array_filter([model::DB]T.DOC, " + HEADCOUNT + ", 1))"),
                refused("json column",
                        "array_size(array_filter([model::DB]T.DOCJ, " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "DOCJ"),
                refused("view column semistructured",
                        "array_size(array_filter([model::DB]W.WDOC, " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "WDOC"),
                refused("view column varchar",
                        "array_size(array_filter([model::DB]W.WNAME, " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "WNAME"),
                refused("join collection",
                        "array_size(array_filter([model::DB]@J | [model::DB]T2.DOC2, " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                compiles("third argument unbound",
                        "array_size(array_filter([model::DB]T.DOC, " + HEADCOUNT + ", $z))"),
                refused("lambda as collection",
                        "array_size(array_filter(" + HEADCOUNT + ", " + HEADCOUNT + "))",
                        CompileKind.LAMBDA_OUT_OF_PLACE),
                compiles("nested scope",
                        "array_size(array_filter([model::DB]T.DOC, d | "
                                + "array_size(array_filter(extractFromSemiStructured($d, 'xs', 'INTEGER[]'), e | "
                                + "equal($e, extractFromSemiStructured($d, 'n', 'INTEGER'))))))"),
                refused("parameter as collection",
                        "array_size(array_filter([model::DB]T.DOC, d | array_size(array_filter($d, e | "
                                + "equal($e, 1)))))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                refused("reduce as collection",
                        "array_size(array_filter(array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), 0)," + " "
                                + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                refused("group collection",
                        "array_size(array_filter(([model::DB]T.DOC), " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                refused("extract two arguments",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a'), " + HEADCOUNT
                                + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                refused("extract type a number",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a', 1), " + HEADCOUNT
                                + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                refused("mixed case name",
                        "array_size(Array_Filter([model::DB]T.DOC, " + HEADCOUNT + "))",
                        CompileKind.LAMBDA_OUT_OF_PLACE),
                refused("reduce four arguments",
                        "array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), 0, 1)",
                        CompileKind.ARRAY_REDUCE_ARGUMENTS),
                compiles("reduce same parameter twice",
                        "array_reduce([model::DB]T.DOC, (d, d | plus($d, 1)), 0)"),
                refused("reduce seed decimal",
                        "array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), 0.5)",
                        CompileKind.ARRAY_REDUCE_STARTING_VALUE),
                refused("reduce seed reads parameter",
                        "array_size(array_filter([model::DB]T.DOC, d | array_reduce([model::DB]T.DOC, (e, "
                                + "acc | plus($acc, 1)), $d)))",
                        CompileKind.ARRAY_REDUCE_STARTING_VALUE),
                compiles("extract lower semistructured",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a', "
                                + "'semistructured'), " + HEADCOUNT + "))"),
                refused("extract array of arrays",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a', "
                                + "'INTEGER[][]'), " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_TYPE, "INTEGER[]"),
                refused("extract just brackets",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a', '[]'), "
                                + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_TYPE, ""),
                refused("flatten two arguments",
                        "array_size(array_filter(array_flatten([model::DB]T.DOC, 1), " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                compiles("transform body extract array",
                        "array_size(array_filter(array_transform([model::DB]T.DOC, d | "
                                + "extractFromSemiStructured($d, 'x', 'INTEGER[]')), d | equal($d, 1)))"),
                refused("transform body extract bad type",
                        "array_size(array_filter(array_transform([model::DB]T.DOC, d | "
                                + "extractFromSemiStructured($d, 'x', 'FOO')), d | equal($d, 1)))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_TYPE, "FOO"),
                refused("transform body extract two arguments",
                        "array_size(array_filter(array_transform([model::DB]T.DOC, d | "
                                + "extractFromSemiStructured($d, 'x')), d | equal($d, 1)))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                compiles("reduce seed negative",
                        "array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), -1)"),
                compiles("join terminal lambda ok",
                        "[model::DB]@J | array_size(array_filter([model::DB]T2.DOC2, " + HEADCOUNT + "))"),
                refused("join terminal lambda bad",
                        "[model::DB]@J | array_size(array_filter([model::DB]T2.ID, " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "ID"),
                refused("reduce seed group",
                        "array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), (0))",
                        CompileKind.ARRAY_REDUCE_STARTING_VALUE),
                compiles("list argument lambda",
                        "madeUp([[model::DB]T.DOC, " + HEADCOUNT + "])"),
                refused("lambda the only argument",
                        "array_size(array_filter(" + HEADCOUNT + "))",
                        CompileKind.LAMBDA_OUT_OF_PLACE),
                compiles("outer parameter in inner body",
                        "array_size(array_filter([model::DB]T.DOC, d | array_reduce([model::DB]T.DOC, (e, "
                                + "acc | plus($acc, $d)), 0)))"),
                refused("seed reads own parameter",
                        "array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), $acc)",
                        CompileKind.LAMBDA_PARAMETER_NOT_IN_SCOPE, "acc"),
                compiles("transform body semistructured",
                        "array_size(array_filter(array_transform([model::DB]T.DOC, d | "
                                + "extractFromSemiStructured($d, 'x', 'SEMISTRUCTURED')), d | equal($d, 1)))"),
                compiles("filter over flatten of filter",
                        "array_size(array_filter(array_flatten(array_filter([model::DB]T.DOC, " + HEADCOUNT + ")), "
                                + HEADCOUNT + "))"),
                refused("transform two parameters",
                        "array_transform([model::DB]T.DOC, (d, e | plus($d, 1)))",
                        CompileKind.ARRAY_LAMBDA_PARAMETERS, "array_transform", "1", "2"),
                refused("filter collection error before count",
                        "array_size(array_filter([model::DB]T.NAME, (d, e | extractFromSemiStructured($d, "
                                + "'headcount', 'INTEGER'))))",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "NAME"),
                refused("reduce count before arguments",
                        "array_reduce([model::DB]T.DOC, d | plus($d, 1))",
                        CompileKind.ARRAY_LAMBDA_PARAMETERS, "array_reduce", "2", "1"),
                refused("comparison collection",
                        "array_size(array_filter([model::DB]T.ID = 1, " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                refused("literal collection",
                        "array_size(array_filter('x', " + HEADCOUNT + "))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN),
                refused("is null inside body",
                        "array_size(array_filter([model::DB]T.DOC, d | $z is null))",
                        CompileKind.LAMBDA_PARAMETER_NOT_IN_SCOPE, "z"),
                refused("transform body wildcard",
                        "array_size(array_filter(array_transform([model::DB]T.DOC, d | "
                                + "extractFromSemiStructured($d, 'a[*].b', 'INTEGER[]')), d | equal($d, 1)))",
                        CompileKind.ARRAY_LAMBDA_TRANSFORM_ELEMENT),
                compiles("transform body wildcard trailing",
                        "array_size(array_filter(array_transform([model::DB]T.DOC, d | "
                                + "extractFromSemiStructured($d, 'a[*]', 'INTEGER[]')), d | equal($d, 1)))"),
                compiles("wildcard ok",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', 'INTEGER[]')"),
                refused("wildcard no suffix",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', 'INTEGER')",
                        CompileKind.WILDCARD_EXTRACTION_NOT_AN_ARRAY, "INTEGER"),
                refused("wildcard empty segment",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*][*]', 'INTEGER[]')",
                        CompileKind.WILDCARD_EXTRACTION_EMPTY_SEGMENT, "a[*][*]"),
                refused("wildcard leading",
                        "extractFromSemiStructured([model::DB]T.DOC, '[*].b', 'INTEGER[]')",
                        CompileKind.WILDCARD_EXTRACTION_EMPTY_SEGMENT, "[*].b"),
                refused("wildcard type a column",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', [model::DB]T.NAME)",
                        CompileKind.WILDCARD_EXTRACTION_TYPE),
                compiles("wildcard trailing",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*]', 'INTEGER[]')"),
                compiles("wildcard two levels",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b[*].c', 'VARCHAR[]')"),
                compiles("wildcard unknown leaf",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', 'FOO[]')"),
                compiles("wildcard lower case",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', 'integer[]')"),
                compiles("wildcard as collection",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', "
                                + "'INTEGER[]'), d | equal($d, 1)))"),
                refused("wildcard unknown leaf as collection",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', "
                                + "'FOO[]'), d | equal($d, 1)))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_TYPE, "FOO"),
                compiles("wildcard trailing as collection",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a[*].b[*]', "
                                + "'INTEGER[]'), d | equal($d, 1)))"),
                compiles("wildcard on varchar column",
                        "extractFromSemiStructured([model::DB]T.NAME, 'a[*].b', 'INTEGER[]')"),
                refused("wildcard type a number",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', 1)",
                        CompileKind.WILDCARD_EXTRACTION_TYPE),
                compiles("wildcard two arguments",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b')"),
                refused("wildcard only",
                        "extractFromSemiStructured([model::DB]T.DOC, '[*]', 'INTEGER[]')",
                        CompileKind.WILDCARD_EXTRACTION_EMPTY_SEGMENT, "[*]"),
                compiles("wildcard dot after",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].', 'INTEGER[]')"),
                compiles("wildcard three levels as collection",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, "
                                + "'a[*].b[*].c[*].d', 'INTEGER[]'), d | equal($d, 1)))"),
                refused("wildcard first argument unbound",
                        "extractFromSemiStructured($q, 'a[*].b', 'INTEGER[]')",
                        CompileKind.LAMBDA_PARAMETER_NOT_IN_SCOPE, "q"),
                refused("wildcard bad before argument",
                        "extractFromSemiStructured($q, 'a[*].b', 'INTEGER')",
                        CompileKind.WILDCARD_EXTRACTION_NOT_AN_ARRAY, "INTEGER"),
                refused("wildcard trailing unknown leaf as collection",
                        "array_size(array_filter(extractFromSemiStructured([model::DB]T.DOC, 'a[*]', "
                                + "'FOO[]'), d | equal($d, 1)))",
                        CompileKind.ARRAY_LAMBDA_ELEMENT_TYPE, "FOO"),
                compiles("wildcard path brackets only type",
                        "extractFromSemiStructured([model::DB]T.DOC, 'a[*].b', '[]')"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lines")
    @DisplayName("a mapping's line")
    void aMappingsLine(Probe probe) {
        judge(probe, mapping("", probe.text()));
    }

    // ---- a set's clauses

    static List<Probe> clauses() {
        return List.of(
                refused("group by bad",
                        "~groupBy(array_size(array_filter([model::DB]T.NAME, " + HEADCOUNT + ")))",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "NAME"),
                refused("primary key bad",
                        "~primaryKey(array_size(array_filter([model::DB]T.NAME, " + HEADCOUNT + ")))",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "NAME"),
                compiles("group by ok",
                        "~groupBy(array_size(array_filter([model::DB]T.DOC, " + HEADCOUNT + ")))"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clauses")
    @DisplayName("a set's ~groupBy and ~primaryKey")
    void aSetsClause(Probe probe) {
        judge(probe, mapping(probe.text(), "[model::DB]T.ID"));
    }

    // ---- a database's join, filter and view

    static List<Probe> databases() {
        return List.of(
                refused("join bad",
                        "Join K(T.ID = T2.ID and array_size(array_filter(T.NAME, " + HEADCOUNT + ")) > 0)",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "NAME"),
                compiles("join ok",
                        "Join K(T.ID = T2.ID and array_size(array_filter(T.DOC, " + HEADCOUNT + ")) > 0)"),
                refused("join target collection",
                        "Join K(T.ID = {target}.ID and array_size(array_filter({target}.DOC, " + HEADCOUNT
                                + ")) > 0)",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "?"),
                refused("filter bad",
                        "Filter F(array_size(array_filter(T.NAME, " + HEADCOUNT + ")) > 0)",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "NAME"),
                compiles("filter ok",
                        "Filter F(array_size(array_filter(T.DOC, " + HEADCOUNT + ")) > 0)"),
                refused("filter parameter unbound",
                        "Filter F(plus($q, 1) > 0)",
                        CompileKind.LAMBDA_PARAMETER_NOT_IN_SCOPE, "q"),
                refused("filter wildcard no suffix",
                        "Filter F(extractFromSemiStructured(T.DOC, 'a[*].b', 'INTEGER') > 0)",
                        CompileKind.WILDCARD_EXTRACTION_NOT_AN_ARRAY, "INTEGER"),
                refused("multigrain filter bad",
                        "MultiGrainFilter G(array_size(array_filter(T.NAME, " + HEADCOUNT + ")) > 0)",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "NAME"),
                refused("view wildcard no suffix",
                        "View V\n(\n   ID: T.ID PRIMARY KEY,\n   N: extractFromSemiStructured(T.DOC, 'a[*].b', "
                                + "'INTEGER')\n)",
                        CompileKind.WILDCARD_EXTRACTION_NOT_AN_ARRAY, "INTEGER"),
                refused("view group by wildcard no suffix",
                        "View V\n(\n   ~groupBy(extractFromSemiStructured(T.DOC, 'a[*].b', 'INTEGER'))\n   ID: "
                                + "T.ID PRIMARY KEY,\n   N: T.NAME\n)",
                        CompileKind.WILDCARD_EXTRACTION_NOT_AN_ARRAY, "INTEGER"),
                refused("join other database column",
                        "Join K(T.ID = T2.ID and array_size(array_filter(T.DOCJ, " + HEADCOUNT + ")) > 0)",
                        CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "DOCJ"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    @DisplayName("a database's join, filter and view")
    void aDatabasesOperation(Probe probe) {
        judge(probe, database(probe.text()));
    }

    // ---- a line the rules pass, read by a query: lite writes no lambda yet

    /** The refusal a query reading {@code n} meets where the mapping maps it to {@code line}: the gap's reason. */
    private static NotImplementedException gapAtTheQuery(String line) {
        ModelContext ctx = Compiler.compileModel(mapping("", line));
        return assertThrows(NotImplementedException.class, () -> Compiler.query(ctx,
                "|model::A.all()->project(~[n: x|$x.n])->from(model::M, model::RT)").plan("model::RT"));
    }

    @Test
    @DisplayName("a reduce the rules pass is a gap of lite's at the query that reads it (until 2026-12-19 its lambda "
            + "fell through the translator: a failure inside lite)")
    void aReducesLambdaIsAGapAtTheQuery() {
        NotImplementedException gap =
                gapAtTheQuery("array_reduce([model::DB]T.DOC, (d, acc | plus($acc, 1)), 0)");
        assertTrue(gap.getMessage().contains("a lambda over an array"), gap.getMessage());
    }

    @Test
    @DisplayName("a lambda's parameter the rules pass is a gap at the query too")
    void aTransformsLambdaIsAGapAtTheQuery() {
        NotImplementedException gap = gapAtTheQuery(
                "array_transform([model::DB]T.DOC, d | extractFromSemiStructured($d, 'x', 'INTEGER'))");
        assertTrue(gap.getMessage().contains("not supported by this platform yet"), gap.getMessage());
    }

    // ---- the column type the column rule reads

    @Test
    @DisplayName("a column declared JSON is the model's own type, apart from SEMISTRUCTURED: the column rule reads "
            + "what was declared, and a query reads both as a document")
    void aJsonColumnIsATypeOfItsOwn() {
        ModelContext ctx = Compiler.compileModel(database(""));
        var columns = ctx.findTableDefinition("model::DB", "T").orElseThrow().columns();
        assertEquals(new com.legend.model.RelationalDataType.SemiStructured(), columns.get(2).dataType());
        assertEquals(new com.legend.model.RelationalDataType.Json(), columns.get(3).dataType());
    }
}
