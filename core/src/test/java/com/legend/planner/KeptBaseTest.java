// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.executionplan.ExecutionPlan;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE KEPT BASE, PLANNED (docs/designs/2026-12-18-deephaven-landing-phase-5.md, its gate, phase 5's first commit): a
 * grid's base -- its source and its leaf-level calculated columns, DataCube's {@code query.ts sourceWithDerived} --
 * written as a {@code let}, {@code {| let base = <the base>; <the query reading $base>; }}, is planned on Deephaven as
 * a step of its own before the answer, planned alone: from the {@code let}'s value, never from what reads it. So every
 * query a grid asks over one base -- the cube lane's shapes, each in the Pure form DataCube writes it (query.ts
 * levelRelation, pivotValuesLambda, columnValuesLambda, countLambda; chart-spec.ts chartQuery) -- plans the same base
 * step, by its identity; two grids over one base plan one; a base with one more calculated column plans another.
 */
class KeptBaseTest {

    private static final String MODEL = """
            ###Relational
            Database risk::Ref
            (
              Table trades (id INTEGER PRIMARY KEY, region VARCHAR(16), desk VARCHAR(16) NOT NULL, qty BIGINT,
                            notional DOUBLE, instrument VARCHAR(16))
              Table instrument (iid VARCHAR(16) PRIMARY KEY, sector VARCHAR(16), ccy VARCHAR(3) NOT NULL)
            )
            ###Connection
            RelationalDatabaseConnection risk::Conn
            {
              store: risk::Ref;
              type: Deephaven;
              specification: Deephaven { host: 'localhost'; port: 8443; useTls: true; };
              auth: PreSharedKey { keyVaultReference: 'deephaven.psk'; };
            }
            ###Runtime
            Runtime risk::RT
            {
              mappings: [];
              connections: [ risk::Ref: [ c: risk::Conn ] ];
            }
            """;

    private static final ModelContext CTX = Compiler.compileModel(MODEL);

    /** {@link #MODEL} on DuckDB: a database whose table made from a query is a copy, frozen, and never kept. */
    private static final ModelContext SPLICED = Compiler.compileModel(MODEL
            .replace("type: Deephaven;", "type: DuckDB;")
            .replace("specification: Deephaven { host: 'localhost'; port: 8443; useTls: true; };",
                    "specification: DuckDB { };")
            .replace("auth: PreSharedKey { keyVaultReference: 'deephaven.psk'; };", "auth: Test;"));

    /** The grid's base: each trade with its instrument, valued (the cube lane's source: its tables joined, a calculated
     *  column beside them). */
    private static final String BASE = "#>{risk::Ref.trades}#->join(#>{risk::Ref.instrument}#,"
            + " meta::pure::functions::relation::JoinKind.LEFT, {t, i | $t.instrument == $i.iid})"
            + "->extend(~[mv:x|$x.notional->toOne() * 2.0])";

    /** {@link #BASE} with one more calculated column (the cube lane's calc: the market value in thousands). */
    private static final String WIDER = BASE + "->extend(~[mvk:x|$x.mv / 1000.0])";

    /** The cube lane's query shapes over {@code $base}, each in the Pure form DataCube writes it, by what it asks. */
    private static final Map<String, String> SHAPES = new LinkedHashMap<>();

    static {
        // the tree's levels: the grand total, the desks, a desk opened
        SHAPES.put("the grand total", "$base->select(~[desk, sector, notional, mv])->extend(~[__root__:x|'[ROOT]'])"
                + "->groupBy(~[__root__], ~[notional:x|$x.notional:y|$y->sum(), mv:x|$x.mv:y|$y->sum()])");
        SHAPES.put("the desks", "$base->select(~[desk, sector, notional, mv])"
                + "->groupBy(~[desk], ~[notional:x|$x.notional:y|$y->sum(), mv:x|$x.mv:y|$y->sum()])"
                + "->sort([~desk->ascending()])->limit(1001)");
        SHAPES.put("a desk opened", "$base->filter(x|$x.desk == 'FX')->select(~[desk, sector, notional, mv])"
                + "->groupBy(~[desk, sector], ~[notional:x|$x.notional:y|$y->sum(), mv:x|$x.mv:y|$y->sum()])"
                + "->sort([~desk->ascending(), ~sector->ascending()])->limit(1001)");
        // a pivot's two queries: its values, then the level with a column for each
        SHAPES.put("a pivot's values", "$base->select(~[region])->distinct()->sort([~region->ascending()])->limit(501)");
        SHAPES.put("a pivot's level", "$base->select(~[desk, region, mv])"
                + "->groupBy(~[desk], ~['EMEA__|__mv':x|if($x.region == 'EMEA', |$x.mv, |[]):y|$y->sum(),"
                + " 'AMER__|__mv':x|if($x.region == 'AMER', |$x.mv, |[]):y|$y->sum()])"
                + "->sort([~desk->ascending()])->limit(1001)");
        // a filter's values: a column's values, each once with how many rows have it, one past the cap
        SHAPES.put("a filter's values", "$base->select(~[sector])"
                + "->groupBy(~[sector], ~[__rows__:x|1:y|$y->count()])->sort([~sector->ascending()])->limit(1001)");
        // the row count under the grid's filter
        SHAPES.put("the row count", "$base->filter(x|$x.desk == 'FX')->extend(~[__root__:x|'[ROOT]'])"
                + "->groupBy(~[__root__], ~[__rows__:x|1:y|$y->count()])");
        // a window: the rows a flat grid shows, scrolled
        SHAPES.put("a window", "$base->select(~[id, desk, sector, mv])->sort([~id->ascending()])->slice(100, 200)");
        // a chart: a measure by a column, capped at the most it draws
        SHAPES.put("a chart", "$base->select(~[sector, mv])->groupBy(~[sector], ~[mv:x|$x.mv:y|$y->sum()])"
                + "->sort([~sector->ascending()])->limit(50)");
        // a page filter: the grid's rows as the page's filter lets them through, then its level
        SHAPES.put("a page filter", "$base->filter(x|$x.region == 'EMEA')->select(~[desk, mv])"
                + "->groupBy(~[desk], ~[mv:x|$x.mv:y|$y->sum()])->sort([~desk->ascending()])->limit(1001)");
    }

    /** {@code reader}, a query over {@code $base}, planned on Deephaven with {@code base} written as its {@code let}. */
    private static ExecutionPlan planned(String base, String reader) {
        return Compiler.query(CTX, "{| let base = " + base + "; " + reader + "; }").executionPlan("risk::RT");
    }

    /** The plan's base step, made before the answer: a Deephaven statement with its request, its identity. The answer
     *  after it reads the base by that identity: each of its request's {@code reads} names it. */
    private static String baseOf(ExecutionPlan plan, String what) {
        ExecutionPlan.Sequence steps = assertInstanceOf(ExecutionPlan.Sequence.class, plan.root(),
                what + ": the base a step of its own before the answer");
        assertEquals(2, steps.steps().size(), what + ": the base, then the answer");
        ExecutionPlan.Effect made = assertInstanceOf(ExecutionPlan.Effect.class, steps.steps().get(0),
                what + ": the base made first, its rows read by the answer, never answered");
        assertNotNull(made.sql().request(), what + ": the base a Deephaven statement with its request");
        String identity = made.sql().request().identity();
        assertTrue(made.sql().request().reads().isEmpty(), what + ": the base reads no held table");
        ExecutionPlan.Request answer = answerOf(plan, what);
        assertFalse(answer.reads().isEmpty(), what + ": the answer reads the base the session holds");
        for (ExecutionPlan.Request.Read read : answer.reads()) {
            assertEquals(identity, read.identity(), what + ": the answer reads the base by its identity");
        }
        return identity;
    }

    /** The plan's answer, its last step: a Deephaven statement's request. */
    private static ExecutionPlan.Request answerOf(ExecutionPlan plan, String what) {
        ExecutionPlan.Sequence steps = assertInstanceOf(ExecutionPlan.Sequence.class, plan.root(), what);
        ExecutionPlan.TdsResult answer = assertInstanceOf(ExecutionPlan.TdsResult.class,
                steps.steps().get(steps.steps().size() - 1), what + ": the answer last");
        assertNotNull(answer.sql().request(), what + ": the answer a Deephaven statement with its request");
        return answer.sql().request();
    }

    @Test
    void theBaseIsOneIdentityInEveryShape() {
        String first = null;
        for (Map.Entry<String, String> shape : SHAPES.entrySet()) {
            String base = baseOf(planned(BASE, shape.getValue()), shape.getKey());
            if (first == null) {
                first = base;
            }
            assertEquals(first, base, shape.getKey() + " plans another base");
        }
    }

    /** Two grids over one base -- another grouping, another pivot -- plan one base, whatever the grids name it. */
    @Test
    void twoGridsOverOneBasePlanOneIdentity() {
        String grid = baseOf(planned(BASE, SHAPES.get("the desks")), "a grid by desk");
        String other = baseOf(Compiler.query(CTX, "{| let positions = " + BASE + "; $positions->select(~[sector, mv])"
                + "->groupBy(~[sector], ~[mv:x|$x.mv:y|$y->sum()])->sort([~sector->ascending()])->limit(1001); }")
                .executionPlan("risk::RT"), "another grid, by sector");
        assertEquals(grid, other);
    }

    /** Two bases of one shape -- the same columns, one calculated otherwise -- are two tables: each read by its own
     *  identity, so the answers over them, whose bytes are the same, are two answers too (the design's point 4: a
     *  statement's identity is its bytes, places zeroed, followed by the identities of the tables it reads). */
    @Test
    void anAnswerIsNamedByTheBaseItReads() {
        String doubled = BASE;
        String tripled = BASE.replace("* 2.0", "* 3.0");
        for (Map.Entry<String, String> shape : SHAPES.entrySet()) {
            ExecutionPlan overDoubled = planned(doubled, shape.getValue());
            ExecutionPlan overTripled = planned(tripled, shape.getValue());
            assertNotEquals(baseOf(overDoubled, shape.getKey()), baseOf(overTripled, shape.getKey()), shape.getKey());
            ExecutionPlan.Request a = answerOf(overDoubled, shape.getKey());
            ExecutionPlan.Request b = answerOf(overTripled, shape.getKey());
            assertEquals(a.bytes(), b.bytes(), shape.getKey() + ": one reader, the same operations");
            assertNotEquals(a.identity(), b.identity(), shape.getKey() + ": over two bases, two answers");
        }
    }

    /** On a database whose table made from a query is a copy (DuckDB's), the base is spliced into its reader as before:
     *  one statement, the SQL of the query with its base written in place. */
    @Test
    void onADatabaseThatKeepsNoMadeTableTheBaseIsSplicedAsBefore() {
        for (Map.Entry<String, String> shape : SHAPES.entrySet()) {
            ExecutionPlan let = Compiler.query(SPLICED, "{| let base = " + BASE + "; " + shape.getValue() + "; }")
                    .executionPlan("risk::RT");
            ExecutionPlan inline = Compiler.query(SPLICED, shape.getValue().replace("$base", BASE))
                    .executionPlan("risk::RT");
            ExecutionPlan.TdsResult answer = assertInstanceOf(ExecutionPlan.TdsResult.class, let.root(),
                    shape.getKey() + ": one statement");
            assertNull(answer.sql().request(), shape.getKey());
            assertEquals(assertInstanceOf(ExecutionPlan.TdsResult.class, inline.root()).sql().statement(),
                    answer.sql().statement(), shape.getKey());
        }
    }

    /** A base with one more calculated column is another base: its own identity, in every shape. */
    @Test
    void aBaseWithOneMoreCalculatedColumnIsAnother() {
        for (Map.Entry<String, String> shape : SHAPES.entrySet()) {
            assertNotEquals(baseOf(planned(BASE, shape.getValue()), shape.getKey()),
                    baseOf(planned(WIDER, shape.getValue()), shape.getKey() + ", one more calculated column"),
                    shape.getKey());
        }
    }

    /** A kept let read by another kept let is two steps, chained: the base made first, then the let over it, which
     *  reads the base by its identity, then the answer, which reads the let over the base by its own. The base is the
     *  table every query over it makes: planned alone, from its value (PR #377's audit's probe, 2026-12-19, pinned). */
    @Test
    void aKeptLetReadByAnotherKeptLetIsTwoStepsChained() {
        ExecutionPlan plan = Compiler.query(CTX, "{| let base = " + BASE + "; let wide = $base->extend(~[mvk:x|$x.mv"
                + " / 1000.0]); $wide->select(~[desk, mvk])->groupBy(~[desk], ~[mvk:x|$x.mvk:y|$y->sum()])"
                + "->sort([~desk->ascending()])->limit(1001); }").executionPlan("risk::RT");
        ExecutionPlan.Sequence steps = assertInstanceOf(ExecutionPlan.Sequence.class, plan.root());
        assertEquals(3, steps.steps().size(), "the base, the let over it, then the answer");
        ExecutionPlan.Request base = assertInstanceOf(ExecutionPlan.Effect.class, steps.steps().get(0)).sql().request();
        ExecutionPlan.Request wide = assertInstanceOf(ExecutionPlan.Effect.class, steps.steps().get(1)).sql().request();
        assertNotNull(base, "the base a Deephaven statement with its request");
        assertNotNull(wide, "the let over the base a Deephaven statement with its request");
        assertTrue(base.reads().isEmpty(), "the base reads no held table");
        assertEquals(List.of(base.identity()), identities(wide),
                "the let over the base reads the base, by its identity");
        assertEquals(List.of(wide.identity()), identities(answerOf(plan, "the chain")),
                "the answer reads the let over the base, by its identity, and never the base");
        assertNotEquals(base.identity(), wide.identity(), "two tables, two identities");
        assertEquals(baseOf(planned(BASE, SHAPES.get("the desks")), "the desks"), base.identity(),
                "the base the table a query reading it alone makes");
    }

    /** A base read twice -- a self-join -- is made once and read twice: the answer's request holds two reads, at two
     *  places, of one identity, the base's (PR #377's audit's probe, 2026-12-19, pinned). */
    @Test
    void aBaseReadTwiceIsMadeOnceAndReadTwice() {
        ExecutionPlan plan = planned(BASE, "$base->select(~[id, desk])->join($base->select(~[qty, mv]),"
                + " meta::pure::functions::relation::JoinKind.INNER, {a, b | $a.id == $b.qty})");
        String base = baseOf(plan, "a self-join");
        ExecutionPlan.Request answer = answerOf(plan, "a self-join");
        assertEquals(List.of(base, base), identities(answer), "two reads of the one base");
        assertNotEquals(answer.reads().get(0).at(), answer.reads().get(1).at(), "each read a place of its own");
        assertEquals(baseOf(planned(BASE, SHAPES.get("the desks")), "the desks"), base,
                "the base the table a query reading it once makes");
    }

    /** A query reading a kept base plans as steps, so it has no text plan: refused by name for its own reason, a
     *  relation let kept as a table of its own, never a write or shared relations its query does not have (PR #377's
     *  audit's should-fix 2, 2026-12-19). */
    @Test
    void aQueryReadingAKeptBaseIsNoTextPlanForItsOwnReason() {
        var refused = assertThrows(com.legend.error.NotImplementedException.class, () -> Compiler.query(CTX,
                "{| let base = " + BASE + "; " + SHAPES.get("the desks") + "; }").plan("risk::RT"));
        assertTrue(refused.getMessage().contains("is a program of steps (a write, a statement's shared relations"
                + " made as tables ahead of it, or a relation let kept as a table of its own on a database whose made"
                + " tables keep themselves current): run the execution plan"), refused.getMessage());
    }

    /** The identities of the held tables {@code request} reads, in the order its places stand. */
    private static List<String> identities(ExecutionPlan.Request request) {
        return request.reads().stream().map(ExecutionPlan.Request.Read::identity).toList();
    }
}
