// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.database.PlanStyle;
import com.legend.edge.PureText;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlanJson;
import com.legend.model.ConnectionDefinition.DatabaseType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE SPELLING HOOK (phase D's D1.0, the design the orchestrator approved 2026-11-12): a plan's dialect comes from the
 * door's {@link PlanStyle} -- the product's own ({@code Databases::dialect}) or the edge's ({@link PureText}).
 * Pinned here: a plan made through one door is never served to the other (the orchestrator's addition 1: a memo of
 * anything a dialect wrote keys on its dialect); the edge's dialects are the product's own, subclassed, overriding ONLY
 * the arms the pin names (addition 2: shrink-only toward the floor compatibility needs -- D1.2 to D1.5 grow it, each
 * arm by the move that brings it, with its date).
 */
class EdgeSpellingHookTest {

    private static final String MODEL = """
            Class s::Item { id: Integer[1]; name: String[0..1]; }
            ###Relational
            Database s::DB ( Table T ( ID INTEGER PRIMARY KEY, NAME VARCHAR(20) ) )
            ###Mapping
            Mapping s::M ( *s::Item: Relational { ~mainTable [s::DB] T id: [s::DB] T.ID, name: [s::DB] T.NAME } )
            ###Connection
            RelationalDatabaseConnection s::Conn
            {
                store: s::DB;
                type: DuckDB;
                specification: LocalH2 { testDataSetupCSV: 'default\\nT\\nID,NAME\\n1,a\\n'; };
                auth: DefaultH2;
            }
            ###Runtime
            Runtime s::RT { mappings: [ s::M ]; connections: [ s::DB: [ c: s::Conn ] ]; }
            """;

    private static final String QUERY = "s::Item.all()->project([x|$x.id, x|$x.name], ['id', 'name'])->from(s::M, s::RT)";

    /** A dialect source that spells differently from the product's, as the edge's will: a test's own, standing for the
     *  edge's once its arms move (its statements marked, so the two texts tell apart). On the Rust port (the merge of
     *  main at 8d6bc27c5, 2026-11-30) the product's DuckDb is the Rust library's final shim, whose labels no Java arm
     *  spells (main's test overrode {@code aliasIdent}): the product's DuckDb behind a proxy, each statement it writes
     *  marked {@code _edge} at its end. */
    static com.legend.sql.dialect.SqlDialect lower() {
        com.legend.sql.dialect.SqlDialect duck = new com.legend.sql.dialect.DuckDb();
        return (com.legend.sql.dialect.SqlDialect) java.lang.reflect.Proxy.newProxyInstance(
                EdgeSpellingHookTest.class.getClassLoader(), new Class<?>[] {com.legend.sql.dialect.SqlDialect.class},
                (proxy, method, args) -> {
                    Object answer;
                    try {
                        answer = method.invoke(duck, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                    if (answer instanceof com.legend.sql.dialect.RenderedStatement r
                            && method.getName().equals("renderStatement")) {
                        return new com.legend.sql.dialect.RenderedStatement(r.sql() + " /* _edge */", r.binds(),
                                r.regions(), r.sites());
                    }
                    return answer instanceof String t && method.getName().startsWith("render")
                            ? t + " /* _edge */" : answer;
                });
    }

    private static final PlanStyle LOWER = new PlanStyle() {
        @Override
        public com.legend.sql.dialect.SqlDialect dialect(DatabaseType type) {
            return type == DatabaseType.DuckDB ? lower() : Databases.dialect(type);
        }

        @Override
        public @com.legend.base.Nullable TraceCell traceCell() {
            return PlanStyle.PRODUCT.traceCell();
        }

        @Override
        public <F> F twoForm(Class<F> kind, F productForm) {
            return PlanStyle.PRODUCT.twoForm(kind, productForm);
        }


        @Override
        public String graphKeyDate(String written) {
            return PlanStyle.PRODUCT.graphKeyDate(written);
        }

        @Override
        public String graphKeyString(String value) {
            return PlanStyle.PRODUCT.graphKeyString(value);
        }

        @Override
        public boolean answers(Class<?> kind) {
            return PlanStyle.PRODUCT.answers(kind);
        }

        @Override
        public <F> F facet(Class<F> kind) {
            return PlanStyle.PRODUCT.facet(kind);
        }

        @Override
        public <F> F facet(Class<F> kind, java.util.function.Supplier<? extends RuntimeException> refusal) {
            return PlanStyle.PRODUCT.facet(kind, refusal);
        }
    };

    private static String sql(ExecutionPlan plan) {
        return ((ExecutionPlan.TdsResult) plan.root()).sql().statement();
    }

    @Test
    void aPlanMadeThroughOneDoorIsNeverServedToTheOther() {
        var typed = Compiler.query(Compiler.compileModel(MODEL), QUERY);
        String product = PlanJson.write(typed.executionPlan("s::RT"));
        String spelled = PlanJson.write(typed.executionPlan("s::RT", Set.of(), LOWER));
        String productAgain = PlanJson.write(typed.executionPlan("s::RT"));
        assertNotEquals(product, spelled, "the spelling source's plan is its own");
        assertEquals(product, productAgain, "the product door's plan, after the other door planned the same query");
        assertTrue(sql(typed.executionPlan("s::RT", Set.of(), LOWER)).contains("_edge"), spelled);
        assertTrue(!sql(typed.executionPlan("s::RT")).contains("_edge"), product);
        // the project's database (memoized on the compiled model, by its dialect): the same, both ways round
        String projectSpelled = PlanJson.write(typed.projectPlan("s::RT", LOWER));
        String project = PlanJson.write(typed.projectPlan("s::RT"));
        assertNotEquals(project, projectSpelled);
        assertEquals(projectSpelled, PlanJson.write(typed.projectPlan("s::RT", LOWER)));
        assertEquals(project, PlanJson.write(typed.projectPlan("s::RT")));
    }

    /** S309 (RULED by the user 2026-11-14, DE1 (a)): the product's style writes none of legend-engine's text -- its
     *  upstream plan facet refused by name; the edge's answers it (O3). Since Phase 6's A (2026-11-17) the style names
     *  no engine-text dialect at all: the printers were the edge's ({@code PureText}), reached through the facet, until
     *  A2 (2026-11-19) deleted them. */
    @Test
    void theProductRefusesEngineTextByNameAndTheEdgeAnswersIt() {
        var refused = org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.NotImplementedException.class,
                () -> PlanStyle.PRODUCT.facet(com.legend.planner.UpstreamPlans.class));
        assertTrue(refused.getMessage().contains("UpstreamPlans") && refused.getMessage().contains("compatibility edge's"),
                refused.getMessage());
        org.junit.jupiter.api.Assertions.assertNotNull(PureText.UPSTREAM.facet(com.legend.planner.UpstreamPlans.class));
        // (the edge's printers of legend-engine's text, PureText.engineText and enginePlanText, went 2026-11-19 with
        // that text: A2 of the compatibility program, CP-4; the facet answers lite's own SQL text since)
    }

    // (theEdgesDialectsAreTheProductsSubclassed, theEdgesDialectsOverrideSpellingOnly,
    // theSpellingOnlyRuleBitesAPlantedDecision and theEdgesDialectsOverrideOnlyThePinnedArms, with their tables of the
    // arms each edge dialect overrides: retired 2026-11-30 at the merge of main at 8d6bc27c5 into the Rust port. Their
    // subject, main's edge dialects as Java subclasses of its product dialects (edge.PureText's twelve), does not exist
    // there: the port's dialects are the Rust library's behind final shims, and the edge's spellings are the Rust
    // library's upstream style (the owner's ruling 48), held by its differential against main's PureText instead.
    // rust/RETIRED_TESTS.md.)
    // (theHarnessesDialectOfEachDatabaseIsTheEdgesOrItsSibling and theHarnessesDialectsOverrideOnlyThePinnedArms, with
    // HARNESS_OVERRIDES and their helpers: main's step 9, slice 2 and S11 (2026-11-26 to 2026-11-30), not taken at the
    // merge of main at f9d7c7c530 into the Rust port (stage C, 2026-12-02), for the same reason: their subject is
    // compat.HarnessText's DuckDb and Postgres as Java subclasses of the product's, and on the port the harness's
    // translation of legend-engine's H2 text is a style of the Rust library chosen by name (the owner's ruling 52; the
    // shims stay final, no Java dialect comes back), held by the style differential against main's HarnessText.
    // rust/RETIRED_TESTS.md.)
}
