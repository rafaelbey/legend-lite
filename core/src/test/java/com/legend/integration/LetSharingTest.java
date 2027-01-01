// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A RELATION READ MORE THAN ONCE IS WRITTEN ONCE (2026-11-04, {@code lowering.SharedRelations}): a let's value is
 * spliced at every read of its name, so a relation bound once and read twice is one node of the statement, and it
 * lowers to one common table expression the reads name. Before, its SQL was pasted at each read, and a let read twice
 * in a function called three deep was pasted eight times.
 */
class LetSharingTest extends AbstractDatabaseTest {

    /** A let read twice: the relation joined to itself (a 1:1 join on the key, so its rows are its own). */
    private static final String FUNCTIONS = """
            ###Pure
            function test::selfJoined(t: Relation<(ID:Integer, AGE_VAL:Integer)>[1]): Relation<(ID:Integer, AGE_VAL:Integer)>[1]
            {
              let base = $t->filter(r|$r.AGE_VAL > 0);
              $base->join($base->rename(~ID, ~ID2)->rename(~AGE_VAL, ~AGE2), meta::pure::functions::relation::JoinKind.INNER,
                          {a, b|$a.ID == $b.ID2})->select(~[ID, AGE_VAL]);
            }
            """;

    /** A let of a union read twice (2026-11-06), each member a filter of the same rows. */
    private static final String UNIONED = """
            ###Pure
            function test::unionJoined(t: Relation<(ID:Integer, AGE_VAL:Integer)>[1]): Relation<(ID:Integer, AGE_VAL:Integer)>[1]
            {
              let u = $t->filter(r|$r.AGE_VAL > 29)->concatenate($t->filter(r|$r.AGE_VAL < 29));
              $u->join($u->rename(~ID, ~ID2)->rename(~AGE_VAL, ~AGE2), meta::pure::functions::relation::JoinKind.INNER,
                       {a, b|$a.ID == $b.ID2})->select(~[ID, AGE_VAL]);
            }
            """;

    /** A function GENERIC over relations (its body typed into each call, Overloads' expansion) whose let is read
     *  twice: each row joined to its table's total (2026-12-12; the shape of the timeseries library's exponential
     *  average, whose block totals join back onto the rows they total). And one whose second let reads its first twice
     *  and is read twice: the total of its column's totals. */
    private static final String GENERIC = """
            ###Pure
            function test::withTotal<T,V,O>(t: Relation<T>[1], value: ColSpec<V⊆T>[1], out: ColSpec<O>[1]): Relation<T+O>[1]
            {
              let b = $t->extend(~[k:r|1, v:r|$r->read($value)]);
              $b->join($b->groupBy(~[k], ~tt:x|$x.v:y|$y->plus())->rename(~k, ~tk),
                       meta::pure::functions::relation::JoinKind.INNER, {a, c|$a.k == $c.tk})
                ->without(~[k, v, tk])->rename(~tt, $out);
            }
            function test::totalOfTotals<T,V>(t: Relation<T>[1], value: ColSpec<V⊆T>[1]): Relation<(tt:Integer)>[1]
            {
              let b = $t->extend(~[k:r|1, v:r|$r->read($value)]);
              let c = $b->join($b->groupBy(~[k], ~s:x|$x.v:y|$y->plus())->rename(~k, ~sk),
                               meta::pure::functions::relation::JoinKind.INNER, {a, d|$a.k == $d.sk});
              $c->join($c->groupBy(~[k], ~tt:x|$x.s:y|$y->plus())->rename(~k, ~tk),
                       meta::pure::functions::relation::JoinKind.INNER, {a, d|$a.k == $d.tk})->select(~[tt]);
            }
            """;

    /** A let compared as a Date, whose precision only the call tells, read twice. */
    private static final String DATED = """
            ###Pure
            function test::since(t: Relation<(ID:Integer, D:Date)>[1]): Relation<(ID:Integer, D:Date)>[1]
            {
              let late = $t->filter(r|$r.D > %2026-01-15);
              $late->join($late->rename(~ID, ~ID2)->select(~[ID2]), meta::pure::functions::relation::JoinKind.INNER,
                          {a, b|$a.ID == $b.ID2})->select(~[ID, D]);
            }
            """;

    /** The same class read from the same table under another mapping, a person's age its row's number there. */
    private static final String OTHER_MAPPING = """
            ###Mapping
            Mapping test::NumberedMapping
            (
              model::Person: Relational
              {
                ~mainTable [store::PersonDatabase] T_PERSON
                firstName: [store::PersonDatabase] T_PERSON.FIRST_NAME,
                lastName: [store::PersonDatabase] T_PERSON.LAST_NAME,
                age: [store::PersonDatabase] T_PERSON.ID
              }
            )
            ###Runtime
            Runtime test::NumberedRuntime
            {
              mappings: [ test::NumberedMapping ];
              connections: [ store::PersonDatabase: [ environment: store::TestConnection ] ];
            }
            """;

    /** The people as a class query's rows: an age is one person's alone. */
    private static final String CLASS_ROWS = "model::Person.all()->project(~[ID: p|$p.age, AGE_VAL: p|$p.age])";

    private static final String PEOPLE =
            "#>{store::PersonDatabase.T_PERSON}#->select(~[ID, AGE_VAL])";

    /** The table itself, a read never shared (SharedRelations: no larger than a reference to it). */
    private static final String TABLE = "#>{store::PersonDatabase.T_PERSON}#";

    @BeforeEach
    void setUp() {
        connection = backend().openSession();
        setupDatabase();
    }

    @AfterEach
    void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    @Override
    protected String getCompletePureModelWithRuntime() {
        return super.getCompletePureModelWithRuntime() + "\n" + OTHER_MAPPING
                + "\n" + FUNCTIONS + "\n" + UNIONED + "\n" + GENERIC + "\n" + DATED
                + "\n" + READ_TWICE.stream().flatMap(step -> java.util.stream.Stream.of(3, 40).map(depth ->
                        "function test::" + deep(step, depth) + "(t: Relation<(ID:Integer, AGE_VAL:Integer)>[1]):"
                                + " Relation<(ID:Integer, AGE_VAL:Integer)>[1]\n{\n" + lets("$t", step, depth) + "}\n"))
                        .collect(java.util.stream.Collectors.joining());
    }

    /** A shared relation's expression, which a dialect may ask its database to keep. */
    private static final String SHARED = "__let\\d+\\s+AS\\s*(?:MATERIALIZED\\s*)?\\(";

    private static int count(String sql, String pattern) {
        Matcher m = Pattern.compile(pattern).matcher(sql);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static int tableReads(String sql) {
        return count(sql, "(?i)\"?T_PERSON\"?\\s");
    }

    @Test
    @DisplayName("a let read twice is one common table expression: the table read once, the rows the same")
    void aLetReadTwiceIsWrittenOnce() {
        String q = "test::selfJoined(" + PEOPLE + ")->sort(ascending(~ID))->from(test::TestRuntime)";
        String sql = generateSql(q);
        assertEquals(1, tableReads(sql), sql);
        assertTrue(sql.contains("__let0"), sql);
        var result = executeRelation(q);
        assertEquals(List.of(List.of(1, 30), List.of(2, 28), List.of(3, 45)),
                result.rows().stream().map(r -> List.of(((Number) r.get(0)).intValue(),
                        ((Number) r.get(1)).intValue())).toList());
    }

    @Test
    @DisplayName("a let read twice inside a function called three deep: one table read, not eight")
    void nestedCallsStayLinear() {
        String q = "test::selfJoined(test::selfJoined(test::selfJoined(" + PEOPLE + ")))"
                + "->sort(ascending(~ID))->from(test::TestRuntime)";
        String sql = generateSql(q);
        assertEquals(1, tableReads(sql), sql);
        assertEquals(3, count(sql, SHARED), sql);
        var result = executeRelation(q);
        assertEquals(List.of(List.of(1, 30), List.of(2, 28), List.of(3, 45)),
                result.rows().stream().map(r -> List.of(((Number) r.get(0)).intValue(),
                        ((Number) r.get(1)).intValue())).toList());
    }

    @Test
    @DisplayName("a let read twice in a function generic over relations is one common table expression: its body is"
            + " typed into the call, the let bound once")
    void aGenericFunctionsLetReadTwiceIsWrittenOnce() {
        // until 2026-12-12 the expansion spliced the let's source at each read, so each read was typed, inlined and
        // written apart: the table read twice, no common table expression
        String q = "test::withTotal(" + TABLE + ", ~AGE_VAL, ~TOTAL)->select(~[ID, AGE_VAL, TOTAL])"
                + "->sort(ascending(~ID))->from(test::TestRuntime)";
        String sql = generateSql(q);
        assertEquals(1, tableReads(sql), sql);
        assertEquals(1, count(sql, SHARED), sql);
        var result = executeRelation(q);
        assertEquals(List.of(List.of(1, 30, 103), List.of(2, 28, 103), List.of(3, 45, 103)),
                result.rows().stream().map(r -> List.of(((Number) r.get(0)).intValue(),
                        ((Number) r.get(1)).intValue(), ((Number) r.get(2)).intValue())).toList());
    }

    @Test
    @DisplayName("a generic function's let that reads another let twice, read twice itself: each is one common table"
            + " expression")
    void aGenericFunctionsLetsThatReadLetsAreWrittenOnceEach() {
        String q = "test::totalOfTotals(" + TABLE + ", ~AGE_VAL)->from(test::TestRuntime)";
        String sql = generateSql(q);
        assertEquals(1, tableReads(sql), sql);
        assertEquals(2, count(sql, SHARED), sql);
        // the three ages come to 103, which each of the three rows then holds: 309
        assertEquals(List.of(309L, 309L, 309L), executeRelation(q).rows().stream()
                .map(r -> ((Number) r.get(0)).longValue()).toList());
    }

    @Test
    @DisplayName("a generic function's let read twice, the function called three deep: one table read, not eight")
    void aGenericFunctionsNestedCallsStayLinear() {
        String q = "test::withTotal(test::withTotal(test::withTotal(" + TABLE + ", ~AGE_VAL, ~T1), ~AGE_VAL, ~T2),"
                + " ~T1, ~T3)->select(~[ID, AGE_VAL, T1, T2, T3])->sort(ascending(~ID))->from(test::TestRuntime)";
        String sql = generateSql(q);
        assertEquals(1, tableReads(sql), sql);
        assertEquals(3, count(sql, SHARED), sql);
        var result = executeRelation(q);
        assertEquals(List.of(List.of(1, 30, 103, 103, 309), List.of(2, 28, 103, 103, 309),
                        List.of(3, 45, 103, 103, 309)),
                result.rows().stream().map(r -> List.of(((Number) r.get(0)).intValue(),
                        ((Number) r.get(1)).intValue(), ((Number) r.get(2)).intValue(),
                        ((Number) r.get(3)).intValue(), ((Number) r.get(4)).intValue())).toList());
    }

    @Test
    @DisplayName("a shared relation that binds a parameter: written once, or in place where the database loses the"
            + " value inside a WITH (SharedRelationsInPlaceTest), each copy binding it")
    void aSharedRelationThatBindsAParameter() {
        String sql = com.legend.Compiler.query(com.legend.Compiler.compileModel(getCompletePureModelWithRuntime()),
                        "{min: Integer[1] | test::selfJoined(" + PEOPLE + "->filter(r|$r.AGE_VAL > $min))}")
                .executionPlan("test::TestRuntime").answerSql().statement();
        int expressions = count(sql, SHARED);
        assertTrue(expressions == 1 && tableReads(sql) == 1 || expressions == 0 && tableReads(sql) == 2, sql);
        assertEquals(tableReads(sql), count(sql, "\\?"), sql);
    }

    @Test
    @DisplayName("a union read twice is written at each read, what its members read shared: a common table expression carries"
            + " no order, and a text joined over a concatenate keeps its members in theirs")
    void aUnionReadTwiceIsWrittenAtEachRead() {
        String q = "test::unionJoined(" + PEOPLE + ")->sort(ascending(~ID))->from(test::TestRuntime)";
        String sql = generateSql(q);
        assertEquals(2, count(sql, "UNION ALL"), sql);
        // what the members read is still written once: the table's one expression, read by each member
        assertEquals(1, count(sql, SHARED), sql);
        assertEquals(1, tableReads(sql), sql);
        var result = executeRelation(q);
        assertEquals(List.of(List.of(1, 30), List.of(2, 28), List.of(3, 45)),
                result.rows().stream().map(r -> List.of(((Number) r.get(0)).intValue(),
                        ((Number) r.get(1)).intValue())).toList());
    }

    /** Each a let's value that reads the let before it, {@code $P}, twice: joined, grouped, windowed, in a union. */
    private static final List<String> READ_TWICE = List.of(
            "$P->join($P->rename(~ID, ~ID2)->select(~[ID2]), INNER, {a, b|$a.ID == $b.ID2})->select(~[ID, AGE_VAL])",
            "$P->join($P->groupBy(~[ID], ~n:x|$x.AGE_VAL:y|$y->count())->rename(~ID, ~ID2), INNER,"
                    + " {a, b|$a.ID == $b.ID2})->select(~[ID, AGE_VAL])",
            "$P->extend(over(~ID), ~s:{p,w,r|$r.AGE_VAL}:y|$y->plus())->join($P->rename(~ID, ~ID2)->select(~[ID2]),"
                    + " INNER, {a, b|$a.ID == $b.ID2})->select(~[ID, AGE_VAL])",
            "$P->concatenate($P)->distinct()");

    /** {@code depth} lets over {@code start}, each {@code step} over the one before it; the last is the answer. */
    private static String lets(String start, String step, int depth) {
        StringBuilder q = new StringBuilder("let a0 = " + start + "->filter(r|$r.AGE_VAL > 0);\n");
        for (int i = 1; i <= depth; i++) {
            q.append("let a").append(i).append(" = ").append(step.replace("$P", "$a" + (i - 1))
                    .replace("INNER", "meta::pure::functions::relation::JoinKind.INNER")).append(";\n");
        }
        return q.append("$a").append(depth).append(";\n").toString();
    }

    /** The name of the function whose body is {@code depth} lets of {@code step}. */
    private static String deep(String step, int depth) {
        return "deep" + READ_TWICE.indexOf(step) + "_" + depth;
    }

    /** The same lets where a query can hold them, each with how often its SQL then reads the table: its own, a
     *  function's, a function's over written rows, and joined at the end to a class query. */
    private static java.util.Map<String, Integer> asked(String step, int depth) {
        String sorted = "->sort(ascending(~ID))";
        String own = lets(PEOPLE, step, depth);
        String last = "$a" + depth;
        String named = own.substring(0, own.length() - (last + ";\n").length());
        String call = "test::" + deep(step, depth) + "(";
        java.util.Map<String, Integer> asked = new java.util.LinkedHashMap<>();
        asked.put("{|" + named + last + sorted + ";}", 1);
        asked.put(call + PEOPLE + ")" + sorted, 1);
        asked.put(call + "#TDS{ID:Integer, AGE_VAL:Integer\n1, 30\n2, 28\n3, 45}#)" + sorted, 0);
        asked.put("{|" + named + last + "->join(model::Person.all()->project(~[age: p|$p.age]),"
                + " meta::pure::functions::relation::JoinKind.INNER, {a, b|$a.AGE_VAL == $b.age})"
                + "->select(~[ID, AGE_VAL])" + sorted + ";}", 2);
        return asked;
    }

    @Test
    @DisplayName("lets that read lets, each twice, are planned and written once each, forty deep: in the query, in a"
            + " function, and joined to a class query")
    void aDeepChainOfLetsIsPlannedOncePerLet() {
        for (String step : READ_TWICE) {
            asked(step, 40).forEach((query, reads) -> {
                // a planner pass that enters a let at each of its reads takes 2^40 steps here, so it never ends
                String sql = assertTimeoutPreemptively(Duration.ofSeconds(60), () -> generateSql(query),
                        "a planner pass walks a shared let again at each of its reads (TypedSpec.anyNode): " + query);
                assertEquals(reads, tableReads(sql), query);
                assertTrue(sql.length() < 40 * 500, query + ": " + sql.length() + " characters");
            });
            for (String query : asked(step, 3).keySet()) {
                assertEquals(List.of(List.of(1, 30), List.of(2, 28), List.of(3, 45)),
                        executeRelation(query).rows().stream().map(r -> List.of(((Number) r.get(0)).intValue(),
                                ((Number) r.get(1)).intValue())).toList(), query);
            }
        }
    }

    @Test
    @DisplayName("lets over a class query are written once each too, forty deep: the class's table is read once")
    void aClassQuerysLetsAreWrittenOnceEach() {
        String sorted = "->sort(ascending(~ID))";
        for (String step : READ_TWICE) {
            String own = lets(CLASS_ROWS, step, 40);
            for (String query : List.of("{|" + own.substring(0, own.length() - 2) + sorted + ";}",
                    "test::" + deep(step, 40) + "(" + CLASS_ROWS + ")" + sorted)) {
                String sql = assertTimeoutPreemptively(Duration.ofSeconds(60), () -> generateSql(query),
                        "a class query's let is resolved again at each of its reads (StoreResolver.resolved): " + query);
                assertEquals(1, tableReads(sql), query);
                assertTrue(sql.length() < 40 * 500, query + ": " + sql.length() + " characters");
            }
            assertEquals(List.of(List.of(28, 28), List.of(30, 30), List.of(45, 45)),
                    integers("test::" + deep(step, 3) + "(" + CLASS_ROWS + ")" + sorted), step);
        }
    }

    @Test
    @DisplayName("a class query's let read under two mappings is two relations, each its mapping's")
    void aClassQuerysLetReadUnderTwoMappingsIsTwo() {
        // each read is a step away from its from(), which copies the relation it stands on
        assertEquals(List.of(List.of(1, 30), List.of(2, 28), List.of(3, 45)), integers(
                "{|let people = model::Person.all()->project(~[name: p|$p.firstName, age: p|$p.age]);"
                        + " $people->rename(~age, ~years)->from(test::TestRuntime)"
                        + "->join($people->rename(~name, ~other)->rename(~age, ~number)->from(test::NumberedRuntime),"
                        + " meta::pure::functions::relation::JoinKind.INNER, {a, b|$a.name == $b.other})"
                        + "->select(~[number, years])->sort(ascending(~number));}"));
    }

    @Test
    @DisplayName("a lateral join over a let: its right side stays a query, though it only renames the let's columns")
    void aLateralOverALet() {
        for (String people : List.of(PEOPLE, CLASS_ROWS)) {
            List<Integer> ids = people.equals(PEOPLE) ? List.of(1, 2, 3) : List.of(28, 30, 45);
            assertEquals(ids.stream().flatMap(a -> ids.stream().map(b -> List.of(a, b))).toList(), integers(
                    "{|let p = " + people + "; $p->lateral(x|$p->rename(~ID, ~ID2)->select(~[ID2]))"
                            + "->select(~[ID, ID2])->sort([ascending(~ID), ascending(~ID2)]);}"), people);
        }
    }

    /** The answer's rows, each its two whole numbers. */
    private List<List<Integer>> integers(String query) {
        return executeRelation(query).rows().stream()
                .map(r -> List.of(((Number) r.get(0)).intValue(), ((Number) r.get(1)).intValue())).toList();
    }

    @Test
    @DisplayName("a query's parameter leaves each let written once, one named as a row the lets bind too")
    void aParameterLeavesEachLetWrittenOnce() {
        String own = lets(PEOPLE, READ_TWICE.get(0), 40);
        for (String name : List.of("min", "a")) {
            String query = "{" + name + ": Integer[1]|" + own.substring(0, own.length() - 2) + "->filter(r|$r.AGE_VAL > $"
                    + name + ")->sort(ascending(~ID));}";
            String sql = assertTimeoutPreemptively(Duration.ofSeconds(60), () -> com.legend.Compiler.query(
                            com.legend.Compiler.compileModel(getCompletePureModelWithRuntime()), query)
                    .executionPlan("test::TestRuntime").answerSql().statement(),
                    "a planner pass walks a shared let again at each of its reads (TypedSpec.rewriteNodes): " + query);
            assertEquals(1, tableReads(sql), name);
            assertTrue(sql.length() < 40 * 500, name + ": " + sql.length() + " characters");
        }
    }

    @Test
    @DisplayName("a function's let that compares a Date, read twice, is one common table expression: the comparison is"
            + " answered at the call, in the one let")
    void aLetThatComparesADateIsWrittenOnce() {
        String q = "test::since(#TDS{ID:Integer, D:Date\n1, 2026-01-01\n2, 2026-02-01\n3, 2026-03-01}#)"
                + "->sort(ascending(~ID))->from(test::TestRuntime)";
        String sql = generateSql(q);
        assertEquals(1, count(sql, SHARED), sql);
        assertEquals(List.of(2, 3), executeRelation(q).rows().stream().map(r -> ((Number) r.get(0)).intValue()).toList());
    }

    @Test
    @DisplayName("a relation read once is written where it stands: no common table expression")
    void aRelationReadOnceIsNotShared() {
        String sql = generateSql(PEOPLE + "->filter(r|$r.AGE_VAL > 0)->from(test::TestRuntime)");
        assertFalse(sql.contains("__let"), sql);
    }
}
