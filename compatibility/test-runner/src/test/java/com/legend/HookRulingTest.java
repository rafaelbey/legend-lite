// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend;

import com.legend.model.ConnectionData;
import com.legend.error.NotImplementedException;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HOOKS ARE TERMINAL (the orchestrator's ruling of 2026-11-17, on the user's "the edge's typed extension point",
 * docs/PLAN_AS_DATA_2026_11_07.md, 2026-11-08). A product hook is the separation, not a leak, when ALL of these hold:
 * (a) an interface in the product, types and signatures only, no compatibility logic or text; (b) the PRODUCT style's
 * answer refuses it by name; (c) every non-refusing implementation lives in {@code com.legend.edge}; (d) a test pins
 * its implementers -- this one. Each hook listed here is {@code EdgeSeparationTest.HOOKS_RULED}'s, and stops counting
 * as an open line; a hook that fails a criterion stays open, the criterion named beside its entry there.
 */
@Tag("guardrail")
class HookRulingTest {

    /** The ruled hooks, each with the PRODUCT style's calls that would hand one out. */
    static final Map<Class<?>, List<Executable>> RULED = Map.ofEntries(
            // K2's server half, 2026-11-18 (the user's ruling: "Product root, edge opt-in"; the orchestrator's addition
            // (a)): the server's opt-in module, types only, implemented at the edge alone (edge.EngineMount). The
            // product hands none out: it has no implementation to refuse with, and an engine no module answers is
            // refused by name at boot (LegendHttpServer.configured, ServerBootTest) -- so no product call is listed
            Map.entry(com.legend.server.MountProvider.class, List.of()),
            // census C2, 2026-11-17 (the orchestrator's ruling that day: NoEdgeRun is the product's refusal, by name):
            // the edge's run hook, and the hearing it opens
            // (the product's run refused a plan naming an appeal by number as it opened: gone with the appeals by number,
            // the one-seam program's build 1, 2026-12-04 -- it opens the product's hearing, which refuses each member by
            // name, below; so no product call of the run itself is listed)
            Map.entry(com.legend.testexec.EdgeRun.class, List.of()),
            Map.entry(com.legend.testexec.EdgeHearing.class, List.of(
                    () -> productHearing().judged(null, List.of()),
                    // a side a door took a print off, printed by the edge from the side's typed rows (AGENTS.md, "the
                    // print rule"; the edition program's step 8): four members, one per answer the plan states for the
                    // side, each typed in and out. WIDENS A HOOK THE USER RULED, on the user's word of 2026-11-29, put
                    // to them as "the one new member on the ruled hook testexec/EdgeHearing (printed)": "A9 okay makes
                    // sense at least make it all strongly typed both ways in and out, yeah?" The print is the edge's typed
                    // record since 2026-11-30 (a text note until then; the user: "Have to fix this properly in A").
                    // The product refuses it. (2026-12-04, the one-seam program's build C: the four members, one per
                    // answer, are ONE, called once by the run -- still typed in and out, its answer a sealed type of
                    // the test plan's library, testexecutionplan.PrintedAnswer, one variant per answer, checked against
                    // the answer the plan states, so the run makes no switch. A re-typing of a ruled hook, RULED BY THE USER,
                    // 2026-12-04, put to them with its cost named (the compiler's guarantee of each answer's type
                    // becomes a check at the run, PrintedAnswer.stated): "Okay I'm good with C". Its history, step 8's burndown row A9 (2026-11-29): a closed
                    // type on one member was tried first and two hook guards refused it (a ruled hook declares no
                    // nested type; a product member only the edge calls needs a ruled pin), and the user then agreed
                    // to four typed members, "make it all strongly typed both ways in and out"; this build returns to
                    // ONE member with a closed type, now a sealed type of the test plan's own package, its variants
                    // made by the edge alone and pinned so (EdgeOnlyMembersTest, EdgeOnlyDataTest). The product refuses
                    // every printed side, an empty one too, through a run: UpstreamPrintsTest)
                    () -> productHearing().printed(anyPrint(),
                            com.legend.testexecutionplan.TestPlan.Side.Printed.Answers.TEXT, true, List.of(),
                            List.of()))),
                    // (rowAppealed, the database judge's row appeal: the member deleted with its path, NARROWS A HOOK
                    // THE USER RULED -- A4 of the compatibility program, stage A ratified by the user 2026-11-19; moved
                    // down by the user's ruling of 2026-11-19 ~20:45 ("Approved to move guards down"))
                    // (raisedWords, legend-pure's words of a planned raise site looked up in the plan's edge records,
                    // K10b of 2026-11-17: the member deleted 2026-11-20 with stage B's B1 -- the edge words a raise
                    // from its site's record after the run; NARROWS A HOOK, a down move, the user's ~20:45 ruling)
            // (com.legend.testexec.PureWords, C5's step B's hook: deleted 2026-11-18, census J29 -- the host judge's
            // words are the run's HostWords, lite's form the product's and legend-pure's the edge's, never refused)
            // census C1, 2026-11-17 (the orchestrator's ruling that day: the edge hook typed, the product's refusal
            // where a null selected lite's rules): the ledger's recorder, each ask refused by the product's NoEdge
            Map.entry(com.legend.testexecutionplan.Edge.class, List.of(
                    () -> com.legend.testexecutionplan.NoEdge.NONE.effect(List.of(), List.of()),
                    () -> com.legend.testexecutionplan.NoEdge.NONE.seed(List.of(), Map.of()),
                    () -> com.legend.testexecutionplan.NoEdge.NONE.seeded(List.of(), List.of()),
                    () -> com.legend.testexecutionplan.NoEdge.NONE.effectRan(List.of()))),
                    // (siteWords, a raise site's words planned by the edge, K10 of 2026-11-18: the member deleted
                    // 2026-11-20 with stage B's B1, NARROWS A HOOK, a down move)
            // census B3 and B1 (EngineTextDialect and PlanStyle's signatures naming it): CLOSED 2026-11-17 by Phase 6 --
            // the interface is com.legend.edge's and the style names no engine text; its entry gone
            // census B2, 2026-11-17 (Phase 6): upstream's plan text, the planner's facet planner.UpstreamPlans until
            // 2026-12-03 -- census C07a and C07b of the one-edition program (the user's "Yes to the first two", plan of
            // record item 35): the facet deleted, the plan texts answered after inlining through the core's one neutral
            // step, planner.AfterInlining, which only the doors that run legend-engine's and legend-pure's own tests install
            // (compat.HarnessDoor, compat.EngineProjectAudience), through testplan.UpstreamPlans. The product hands neither out: its options carry no step, and a call of one of
            // those functions where none is installed is refused by name (StepAfterInlining.refusal, EdgeSpellingHookTest;
            // onlyTheHarnessesDoorInstallsThePlanTexts below) -- so no product call is listed. (planner.AfterInlining
            // left this list 2026-12-04, deleted whole by build 3 of the one-edition program's commit Z: a deprecated
            // toDDL generator's text is answered at the compatibility door's input, compat.UpstreamDdlTexts, and every
            // plan-text function is refused by name on every door; NARROWS THE RULED HOOKS, a shrink)
            // (census B5, 2026-11-17 (Phase 6), lowering.ResultEnvelopes, legend-engine's result envelope composed at
            // lowering: gone 2026-11-30 with the facet, part B's B8a -- printed at the edge where a test reads it; a shrink)
            // (census B8 (i), 2026-11-17, lowering.PureOnlyTexts, the texts only legend-pure writes composed at
            // lowering through the style's facet: gone 2026-12-02 with the facet, L4 of the one-edition program, census
            // C08 -- reached in legend-pure's and legend-engine's editions, the core's lowering.PureTexts, and refused
            // by name in lite's at the type-checker, compiler.spec.edition.PureOnlyTexts; a shrink)
            // (census B17, 2026-11-17, lowering.RelationTexts: gone 2026-11-25 with the facet, stage B's B2b S5c; a shrink)
            // census C4, 2026-11-17: the engine-text assert's arm, and the hook only its answers hand out (the
            // collector): each reached through the facet the product refuses. (Since 2026-12-02, the one-edition
            // program's L8, census C09, the arm is installed in a run's options by the tests' harness's door and never
            // asked of a style; every style's facet refused it.) (The database judge's batch, BatchTexts,
            // the second such hook: deleted, NARROWS A HOOK THE USER RULED -- A4 of the compatibility program, stage A
            // ratified by the user 2026-11-19; moved down by the user's ruling of 2026-11-19 ~20:45 ("Approved to move
            // guards down"))
            // (each asked of the product's style, which refused it, until 2026-12-03: the style's facet deleted with
            // census C07a and C07b, no style answers a facet; the arm was the door's to install)
            // (testplan.EngineTestText and testplan.TextCollector: deleted 2026-12-04 with the old SQL-text arm, the
            // one-seam program's build 1 -- the corpus's door recognises such an assert; NARROWS THE RULED HOOKS, a
            // shrink)
            Map.entry(com.legend.testplan.UpstreamPlans.class, List.of()));

    // (onlyTheHarnessesDoorInstallsTheSqlTextArm -- C4's capability, census C09 since the one-edition program's L8: the
    // product's options carried the product's arm for legend-engine's SQL text, and a door installed the arm its own
    // parts named -- gone 2026-12-04 with the arm, the one-seam program's build 1: the corpus's door recognises such an
    // assert as it admits the body, Harness.CORPUS's marks)

    /** C07a AND C07b OF THE ONE-EDITION PROGRAM (2026-12-03, the user's "Yes to the first two", plan of record item
     *  35): the product's options carry the product's plan text, which refuses a call of legend-engine's plan-text
     *  functions by name ({@code testplan.NoUpstreamPlans}), and a door installs the plan text its own parts name
     *  ({@code HarnessDoor.Edge}): the product's, or the tests' harness's ({@code compat.EnginePlanTexts}, its step after
     *  inlining and the seed SQL texts). Until then the product's style refused a facet the edge's styles answered
     *  ({@code planner.UpstreamPlans}, {@code PlanStyle.facet}, deleted); until the program's audit of the same day, an
     *  absent hook chosen by the door's flag. No door is named here: each is held to its own parts. */
    @Test
    void onlyTheHarnessesDoorInstallsThePlanTexts() {
        assertSame(com.legend.testplan.NoUpstreamPlans.NONE,
                com.legend.testdoor.ExecuteOptions.NONE.planning().upstreamPlans());
        for (com.legend.compat.Harness harness : com.legend.compat.Harness.values()) {
            for (com.legend.compat.HarnessDoor door : harness.doors()) {
                com.legend.testplan.UpstreamPlans plans = door.dressed(com.legend.testdoor.ExecuteOptions.NONE.withJudgeMode(door.judge(null)), harness)
                        .planning().upstreamPlans();
                assertSame(door.edge().plans(), plans, harness + " at " + door.value() + "'s door");
                assertTrue(plans == com.legend.testplan.NoUpstreamPlans.NONE
                                || plans == com.legend.compat.EnginePlanTexts.INSTANCE,
                        harness + " at " + door.value() + "'s door: plan texts neither the product's nor the harness's");
            }
        }
    }

    /** RULE 4 OF THE COMPATIBILITY PROGRAM'S RULES OF RECORD, held where a judge is chosen (the user's words of
     *  2026-11-19: "Host judge is only judge in compatibility, database and host both in product with carve out that
     *  host is allowed to compare"; A4, ratified by the user the same day). Until the one-edition program's L8
     *  (2026-12-02, census C26: its link to the audience) the test planner held it by asking the run's style who it
     *  was; the doors' one definition holds it now: a door whose options record the compatibility edge judges by the
     *  host alone -- its {@code judge} refuses another by name, and the options it makes carry the judges it allows, so
     *  options asking another are refused wherever they are made, a test runner's own judge included (the independent
     *  audit of L8, finding 1: until the options carried them, a runner's judgedAs replaced the door's judge unchecked) --
     *  and lite's own door plans any. */
    @Test
    void theHostIsTheOnlyJudgeAtACompatibilityDoor() {
        for (com.legend.compat.HarnessDoor door : com.legend.compat.HarnessDoor.values()) {
            boolean compatibility = door.options(com.legend.compat.Harness.PCT_CASES,
                    new com.legend.compat.RawLedger.Recorder(), com.legend.executionplan.DataStores.none()).edge()
                    .records();
            for (com.legend.testplan.PlanningOptions.JudgeMode judge
                    : com.legend.testplan.PlanningOptions.JudgeMode.values()) {
                if (!compatibility) {
                    assertEquals(judge, door.judge(judge.name()), door.value() + "'s door plans every judge");
                } else if (judge == com.legend.testplan.PlanningOptions.JudgeMode.HOST) {
                    assertEquals(judge, door.judge(judge.name()));
                } else {
                    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                            () -> door.judge(judge.name()), door.value() + "'s door allowed the " + judge + " judge");
                    assertTrue(refused.getMessage().contains("the host judge is compatibility's only judge"),
                            refused.getMessage());
                }
            }
            if (compatibility) {
                assertEquals(com.legend.testplan.PlanningOptions.JudgeMode.HOST, door.judge(null),
                        door.value() + "'s door's own judge");
                // and the options the door makes refuse any other, however the judge is asked for afterwards -- a test
                // runner's own judge included (judgedAs; the independent audit of L8, finding 1)
                for (com.legend.compat.Harness harness : com.legend.compat.Harness.values()) {
                    com.legend.testdoor.ExecuteOptions options = door.dressed(com.legend.testdoor.ExecuteOptions.NONE.withJudgeMode(door.judge(null)),
                            harness);
                    for (com.legend.testplan.PlanningOptions.JudgeMode judge : java.util.List.of(
                            com.legend.testplan.PlanningOptions.JudgeMode.DATABASE,
                            com.legend.testplan.PlanningOptions.JudgeMode.BOTH)) {
                        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                () -> options.withJudgeMode(judge), door.value() + "'s options took the " + judge
                                        + " judge for " + harness);
                        assertTrue(refused.getMessage().contains("the host judge is compatibility's only judge"),
                                refused.getMessage());
                    }
                }
            }
        }
    }

    /** THE HOOK ENTRIES (the orchestrator's ruling of 2026-11-18, (6)): a product method that differs only by taking a
     *  hook type -- a PlanStyle or a facet -- and runs the product's own pipeline with it is the designed hook entry, not
     *  edge work in the product (EdgeOnlyMembersTest reads this list; its members are not counted). Each checked to hold
     *  no legend-engine logic in its body, and pinned with its reason. */
    static final Map<String, String> HOOK_ENTRIES = Map.ofEntries();
            // (Execution#runOnProjectDatabases and TypedQuery#projectPlan handed a PlanStyle, the two hook entries of the
            // orchestrator's ruling (6), 2026-11-18: deleted 2026-12-06 with PlanStyle -- a door hands its connection data
            // with its query, TypedQuery.withConnectionData; a down move)
            // (PlanStyle#withWriters(PlanStyle$Writers), the style's hook entry, grown with build 4 of the one-edition
            // program, 2026-12-04, pending the user's word: gone with the setup-SQL build, 2026-12-05, the writers deleted; a down move)
            // (PlanStyle$TraceCell's constructor, a hook's own result type: gone 2026-12-03 with the trace cell, C05 of
            // the one-edition program -- legend-engine's words are its edition's, the type-checker's)
            // (the ResultEnvelopes facet's argument types, lowering.EnvelopeParts and RelationParts, HOOK_ENTRIES by the
            // orchestrator's ruling of 2026-11-18: gone 2026-11-30 with the facet, part B's B8a; a shrink)
            // (lowering.ExistsSites#alias() and #keysWhere(), the argument type of the LoweringForms two-form kind's
            // existsJoin: deleted 2026-12-02, the one-edition program's L2, census C12e/C12f: every door writes the EXISTS as lowered and appends its conjuncts (S367 amended by the user's word); a down move)

    /** The hooks: the plan style's writers and the facet kinds. (build 4 of the one-edition program, 2026-12-04: the plan style itself until then, an interface
     *  each door implemented, and the two-form kinds, PlanStyleFacets.TWO_FORMS; the style is a record of connection
     *  data since, its one hook its writers, and the two-form kinds are gone with twoForm.) */
    static List<Class<?>> hooks() {
        // (the plan style's writers, PlanStyle.Writers, from build 4: gone with the setup-SQL build, 2026-12-05, the style a record of data alone)
        List<Class<?>> hooks = new java.util.ArrayList<>();
        // every facet kind, the tests' harness's SQL-text arm included (step 9's S3, 2026-11-30: off the shipped
        // edge's list, still a hook; SystemArchitectureTest.FACET_KINDS)
        hooks.addAll(SystemArchitectureTest.FACET_KINDS);
        return hooks;
    }

    /** A hook's ARGUMENT types declared beside it -- in the hook's own package -- and the types their methods return,
     *  also beside it (the orchestrator's ruling of 2026-11-18 on the ResultEnvelopes facet's parts, which went with the
     *  facet on 2026-11-30): the product fills
     *  them and hands them to the hook. A general type (Type, SqlExpr, String) is in another package and is none. */
    static Set<Class<?>> hookArgumentTypes(List<Class<?>> hooks) {
        Set<Class<?>> out = new java.util.HashSet<>();
        for (Class<?> h : hooks) {
            for (java.lang.reflect.Method m : h.getDeclaredMethods()) {
                for (Class<?> p : m.getParameterTypes()) {
                    if (p.getPackageName().equals(h.getPackageName()) && !hooks.contains(p)) {
                        out.add(p);
                        for (java.lang.reflect.Method pm : p.getMethods()) {
                            if (pm.getReturnType().getPackageName().equals(h.getPackageName())) {
                                out.add(pm.getReturnType());
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    /** The types a hook's method returns: PlanStyle's, the facet kinds' and the two-form kinds'. */
    static Set<Class<?>> hookResultTypes() {
        List<Class<?>> hooks = hooks();
        Set<Class<?>> out = new java.util.HashSet<>();
        for (Class<?> h : hooks) {
            for (java.lang.reflect.Method m : h.getMethods()) {
                out.add(m.getReturnType());
            }
        }
        return out;
    }

    /** Each hook entry takes a PlanStyle, or constructs a hook's own result type (the orchestrator's ruling on E-SQL's
     *  five, 2026-11-18: PlanStyle$TraceCell, gone 2026-12-03): it is a hook entry by its signature, not by its
     *  name. */
    @Test
    void eachHookEntryTakesAHookType() throws ClassNotFoundException {
        for (String entry : HOOK_ENTRIES.keySet()) {
            Class<?> owner = Class.forName(entry.substring(0, entry.indexOf('#')));
            String name = entry.substring(entry.indexOf('#') + 1, entry.indexOf('('));
            String params = entry.substring(entry.indexOf('(') + 1, entry.length() - 1);
            if (name.equals("<init>")) {
                boolean ctor = java.util.Arrays.stream(owner.getConstructors()).anyMatch(c -> java.util.Arrays
                        .stream(c.getParameterTypes()).map(Class::getName)
                        .collect(java.util.stream.Collectors.joining(", ")).equals(params));
                org.junit.jupiter.api.Assertions.assertTrue(ctor && hookResultTypes().contains(owner), entry
                        + " is a public constructor of a type a hook's method returns");
                continue;
            }
            boolean found = false;
            if (hookArgumentTypes(hooks()).contains(owner)) {
                found = java.util.Arrays.stream(owner.getMethods()).anyMatch(m -> m.getName().equals(name)
                        && java.util.Arrays.stream(m.getParameterTypes()).map(Class::getName)
                        .collect(java.util.stream.Collectors.joining(", ")).equals(params));
                org.junit.jupiter.api.Assertions.assertTrue(found, entry + " is a public method of a hook's argument"
                        + " type, declared beside the hook");
                continue;
            }
            for (java.lang.reflect.Method m : owner.getMethods()) {
                String sig = java.util.Arrays.stream(m.getParameterTypes()).map(Class::getName)
                        .collect(java.util.stream.Collectors.joining(", "));
                if (m.getName().equals(name) && sig.equals(params)) {
                    // a door's connection data (its writers too, from build 4 until the setup-SQL build, 2026-12-05 deleted them)
                    found = java.util.Arrays.asList(m.getParameterTypes()).contains(com.legend.model.ConnectionData.class);
                }
            }
            org.junit.jupiter.api.Assertions.assertTrue(found, entry + " is a public method taking a door.s connection data");
        }
    }

    /** The argument-type shape is tight: a general type in a hook's signature is not admitted (the forms' sites,
     *  lowering.ExistsSites, checked present here until 2026-12-02: deleted with existsJoin, the one-edition program's
     *  L2, so its check went with it; the result-envelope facet's parts: gone 2026-11-30 with the facet, part B's B8a). */
    @Test
    void aHooksArgumentTypesAreThoseBesideIt() {
        Set<Class<?>> args = hookArgumentTypes(hooks());
        org.junit.jupiter.api.Assertions.assertFalse(args.contains(com.legend.compiler.element.type.Type.class)
                || args.contains(String.class) || args.contains(com.legend.sql.SqlExpr.class), "a general type is no"
                + " hook argument type: " + args);
        Set<String> names = new java.util.TreeSet<>();
        args.forEach(c -> names.add(c.getName()));
        assertEquals(HOOK_ARGUMENT_TYPES, names, "a hook's argument types beside it moved: shrink-only, a new one is"
                + " seen (HookRulingTest.HOOK_ARGUMENT_TYPES)");
    }

    /** The hooks' argument types beside them, pinned exactly (the independent audit of the one-edition program's L2,
     *  its L1, 2026-12-02: until then the guard asserted only that no general type was one, after L2's first cut had
     *  asserted the set empty while ten stood). Shrink-only: a type leaves with the hook that takes it; a new one is
     *  seen here and needs its hook's ruling. */
    static final Set<String> HOOK_ARGUMENT_TYPES = new java.util.TreeSet<>(Set.of(
            // (com.legend.planner.Edition: gone build 4 of the one-edition program, 2026-12-04 with the interface, the door's edition the type-checker's alone; a
            // shrink)
            // (com.legend.planner.PlanEnv: no hook's argument since 2026-12-04, build 3 of the one-edition program's commit
            // Z, the user's ruling "Okay we can delete the second PlanGen" -- the step after inlining, planner.AfterInlining,
            // the last hook that took it, deleted whole; a shrink: the set is empty)
            // (com.legend.lowering.EditionTable: gone 2026-12-02 with the class, the one-edition program's L4; a shrink)
            // (com.legend.lowering.ListTexts, com.legend.lowering.DateTimeTexts and com.legend.lowering.Styled: gone
            // 2026-12-03 with the two kinds, the one-edition program's L7, census C10 and C11 -- a list's text is Pure's
            // in every edition, a written DateTime's legend-pure's a function its edition and legend-engine's write; a
            // shrink)
            // (com.legend.lowering.LoweringForms: gone 2026-12-03 with the kind, the one-edition program's L7, census
            // C12d -- an object reference's connection is the door's connection data; a shrink)
            // (com.legend.testdatagen.TestDataPlanner$NoRowIdentifiers: no hook's argument since 2026-12-03, the
            // one-edition program's L7, census C13 (i) -- Printing is no style's two-form kind; a shrink)
            // (com.legend.testplan.HostSides$Check and com.legend.testplan.TextAsk, the engine-text arm's arguments:
            // gone 2026-12-04 with the arm, the one-seam program's build 1; a shrink)
            // (2026-12-03, the one-edition program's L7, census C07a and C07b: the harness's plan texts,
            // testplan.UpstreamPlans, handed out the step after inlining, itself a ruled hook, planner.AfterInlining,
            // until build 3 of the one-edition program deleted it whole, its commit Z, 2026-12-04; a shrink)
            ));

    /** A ruled hook's static FORWARDERS (the orchestrator's facade rule, 2026-11-17): each forwards one call to a
     *  helper the product itself uses, and the set is pinned exactly -- shrink-only, a new one is seen. Every other
     *  method of a ruled hook is a bare signature. */
    static final Map<Class<?>, java.util.Set<String>> FACADES = Map.of(
            // (lowering.RelationTexts' pureToString and kindType: gone 2026-11-25 with the facet, stage B's B2b S5c; a
            // shrink -- its dateTimeText went 2026-11-17, census B9)
            );

    /** The product's refusals of a ruled hook (criterion (b)): its own implementations, which refuse by name, pinned. */
    static final java.util.Set<String> PRODUCT_REFUSALS = java.util.Set.of(
            "com.legend.testexec.NoEdgeRun", "com.legend.testexec.NoEdgeRun$Hearing",
            // census C1, 2026-11-17: the product's edge hook, which records no ledger
            "com.legend.testexecutionplan.NoEdge",
            // (com.legend.testplan.NoEngineTestText, the product's SQL-text arm: gone with the arm, the one-seam program's
            // build 1, 2026-12-04)
            // the product's plan text, which refuses each plan-text call by name (the one-seam audit, 2026-12-03, the user's "we can do A": the product's own object where an absent hook was checked at each reader -- INTERIM under the one-seam goal (AGENTS.md): still a hook, its call sites counted by OneSeamLedgerTest and to collapse to one)
            "com.legend.testplan.NoUpstreamPlans");

    // (planNaming, a test plan naming one appeal by its verdict's number, which the product's run refused to open: gone
    // with the appeals by number, the one-seam program's build 1, 2026-12-04)

    /** The product's hearing, opened on a plan. */
    private static com.legend.testexec.EdgeHearing productHearing() {
        return com.legend.testexec.NoEdgeRun.NONE.open(plan(), null);
    }

    private static com.legend.testexecutionplan.TestPlan plan() {
        var target = new com.legend.executionplan.ExecutionPlan.Target(
                new com.legend.executionplan.ExecutionPlan.Database.Platform(
                        com.legend.planner.ConnectionPlans.type(com.legend.database.Databases.PLATFORM), null),
                List.of(), List.of(), null, null, null);
        var verdict = new com.legend.testexecutionplan.TestPlan.Verdict(1, "assert", "assert", List.of(), null, null,
                false);
        var step = new com.legend.testexecutionplan.TestPlan.Verdicts(List.of(verdict), null, null);
        return new com.legend.testexecutionplan.TestPlan(List.of(), List.of(step),
                com.legend.testexecutionplan.TestPlan.Judge.HOST, Map.of(), false, target,
                new com.legend.testexecutionplan.BodyFacts(false, false, true, "A", "meta::pure::functions::boolean::equal_Any_MANY__Any_MANY__Boolean_1_"));
    }


    /** (a): an interface declaring signatures only -- no static method, no default method, no field. */
    @Test
    void eachRuledHookIsAnInterfaceOfSignaturesOnly() {
        for (Class<?> hook : RULED.keySet()) {
            assertTrue(hook.isInterface(), hook + " is no interface");
            java.util.Set<String> forwarders = new java.util.TreeSet<>();
            for (Method m : hook.getDeclaredMethods()) {
                if (m.isSynthetic()) {
                    continue;   // a lambda's body (a forwarder's style answering the edge's texts), no member
                }
                if (Modifier.isStatic(m.getModifiers())) {
                    forwarders.add(m.getName());
                    continue;
                }
                assertTrue(Modifier.isAbstract(m.getModifiers()) && !m.isDefault(),
                        hook.getSimpleName() + "." + m.getName() + " is not a bare signature");
            }
            assertEquals(new java.util.TreeSet<>(FACADES.getOrDefault(hook, java.util.Set.of())), forwarders,
                    hook.getSimpleName() + "'s static forwarders are not its pinned product-helper set");
            assertEquals(0, hook.getDeclaredFields().length, hook + " declares a field");
            assertEquals(0, hook.getDeclaredClasses().length, hook + " declares a nested type");
        }
    }

    /** Every facet kind is an interface (the orchestrator's ruling of 2026-11-17). (build 4 of the one-edition program, 2026-12-04: until then
     *  theFacetRegistryHoldsNothingButItsList, which also held the closed list's registry, edge.PlanStyleFacets, to a
     *  private constructor and its one list, TWO_FORMS, and each two-form kind to an interface: the registry and the
     *  kinds are gone with PlanStyle.twoForm.) */
    @Test
    void theFacetKindsAreInterfaces() {
        for (Class<?> kind : SystemArchitectureTest.FACET_KINDS) {
            assertTrue(kind.isInterface(), kind + " is no interface");
        }
    }

    /** A TWO-FORM HOOK (the orchestrator's ruling of 2026-11-17, B8 (ii)): the product's style answers its own lite
     *  form, holding no upstream knowledge; the upstream form is in the edge's override alone. An execution's trace
     *  text: the product's the id itself, the edge's legend-engine's comment around it. */
    @Test
    void theTwoFormHooksAnswerTheProductsOwnFormAndTheEdgesUpstreamOne() {
        // (the trace cell: gone 2026-12-03, C05 -- an activity's comment in legend-engine's words is its edition's,
        // compiler.spec.edition.TraceComments, EngineEditionRows.traceWords)
        // the raises a plan writes plain (B7, 2026-11-17; the door's edition's table from the edition program's step 3,
        // 2026-11-26, the two-form LoweringForms until then; since the one-edition program's L4, 2026-12-02, functions of
        // their own the type-checker writes for legend-engine's code, each lowered with no check, and given Pure's own
        // function outside a store query): the product's none (lite's code has no edition rows), PCT's and the corpus's
        // none (legend-pure keeps its guarded words), legend-engine's census class A (2026-11-26, the user's ruling of
        // 2026-11-25 on acos and asin, register S119 reopened: the product raises out of [-1, 1] as legend-pure does,
        // and legend-engine's SQL is the bare function). (CAST_IMPOSSIBLE: legend-engine's cast-as-the-database since
        // the one-edition proof's P1. TEXT_NOT_DATE was in the table's set and never asked of it: no parse of a date is
        // a row.)
        java.util.List<com.legend.model.FunctionId> classA = new java.util.ArrayList<>();
        classA.add(com.legend.model.FunctionId.of(com.legend.builtin.Pure.DIVIDE__NUMBER_1__NUMBER_1));
        classA.addAll(com.legend.builtin.Pure.AT_MATH_REM);
        classA.addAll(com.legend.builtin.Pure.AT_MATH_SQRT);
        classA.addAll(com.legend.builtin.Pure.AT_MATH_ASIN);
        classA.addAll(com.legend.builtin.Pure.AT_MATH_ACOS);
        classA.addAll(com.legend.builtin.Pure.AT_MATH_BIT_SHIFT_LEFT);
        classA.addAll(com.legend.builtin.Pure.AT_MATH_BIT_SHIFT_RIGHT);
        classA.add(com.legend.model.FunctionId.of(com.legend.builtin.Pure.RANGE__INTEGER_1__INTEGER_1__INTEGER_1));
        classA.add(com.legend.model.FunctionId.of(com.legend.builtin.Pure.SLICE__T_MANY__INTEGER_1__INTEGER_1));
        classA.addAll(com.legend.builtin.Pure.AT_STRING_PARSE_INTEGER);
        classA.addAll(com.legend.builtin.Pure.AT_STRING_PARSE_FLOAT);
        com.legend.compiler.spec.edition.EditionRows engines = new com.legend.edge.EngineEditionRows();
        com.legend.compiler.spec.edition.EditionRows pures = new com.legend.edge.PureEditionRows();
        for (com.legend.model.FunctionId f : classA) {
            assertTrue(engines.calledFunctions().containsKey(f), "legend-engine's " + f + " is its own function");
            assertFalse(pures.calledFunctions().containsKey(f) || pures.typedFunctions().containsKey(f),
                    "legend-pure's " + f + " keeps its check");
        }
        // toOne of an operand that holds no value or one, and of one always empty: no check (its SIZE_NOT_MULTIPLICITY)
        assertTrue(engines.typedFunctions().containsKey(com.legend.model.FunctionId.of(
                com.legend.builtin.Pure.TO_ONE__T_MANY)), "legend-engine's toOne is its own function where it holds one");
        assertFalse(pures.typedFunctions().containsKey(com.legend.model.FunctionId.of(
                com.legend.builtin.Pure.TO_ONE__T_MANY)), "legend-pure's toOne keeps its check");
    }

    // (theRaiseSitesWordsAreTheProductsNoneAndTheEdgesRecordersAlone, the product's and the edge's answers to
    // PlanStyle.siteWords and the edge's recorder: deleted 2026-11-20 with the hook, stage B's B1 -- no words are
    // recorded at planning; the edge words a raise after the run, PureMessagesWordedTest)

    /** The plan style's object reference's connection, the product's none and legend-engine's door its tests' declared
     *  one. (build 4 of the one-edition program, 2026-12-04: until then theTwoFormKindsAreAClosedListTheProductAnswersItsOwnForm, which also pinned the two-form
     *  kinds as an exact set -- its last kind the door's edition, com.legend.planner.Edition, gone with PlanStyle.twoForm,
     *  the edition the type-checker's alone -- and the product's and the edge's answers to twoForm. The record's own
     *  surface is PlanStyleSurfaceTest's.) */
    @Test
    void theObjectReferencesConnectionIsTheDoorsData() {
        // (every two-form kind's history, a closed list emptied kind by kind: DateTimeTexts, ListTexts, JsonGrammar,
        // CrossKindNumbers, VerdictNumbers, RenderedTextRule, DateLiteralTexts, GoldenNullWord, Printing,
        // ExecutedValues, RoutedQueries, ActivityTexts, LoweringForms, VerdictWords, DatabaseSettingsForm, and last
        // Edition, build 4 of the one-edition program, 2026-12-04)
        // (the routing activity's two forms, RoutedQueries: gone 2026-12-03, census C15 -- the product's fact at every
        // door, legend-engine's print at its door where a test reads it)
        // (a DateTime's text and a list's text, each the product's own on the product's style and the edge's on the
        // edge's: gone 2026-12-03 with the two kinds, census C10 and C11)
        // (Printing, the generator's text's form (J7/K12 of the edge audit, 2026-11-17): no style answered it since C13's
        // first half (2026-12-03) -- a generator's timestamp a fact of its code's edition, LitePrinting.of -- and the kind
        // is deleted since its second half the same day: the routes lay out the tables and rows the plan states,
        // edge.TestDataRoutes.routesText)
        // (a database's settings: the connection's data since P8 of the one-edition proof, 2026-12-02, no two-form kind;
        // the lowering's forms, LoweringForms, gone 2026-12-03 with the kind, census C12d -- an object reference's
        // connection is the door's connection data, the product's none and legend-engine's door its tests' declared one)
        // the product's object reference names its connection by its model name (2026-12-06, the user's ruling on S362)
        // (an element's path; a runtime's own connection where the runtime writes it, carried from its declaration)
        assertEquals("store::Conn", com.legend.model.ConnectionData.declared("store::Conn").objectReferenceName());
        assertEquals("app::RT[store::DB: c1]", com.legend.model.ConnectionDefinition.inRuntime("app::RT", "store::DB", "c1"));
        assertTrue(com.legend.edge.PureText.ENGINE_CONNECTION_DATA.objectReferenceName()
                        .startsWith("{\"_type\":\"RelationalDatabaseConnection\""),
                "legend-engine's door names its tests' declared connection: "
                        + com.legend.edge.PureText.ENGINE_CONNECTION_DATA.objectReferenceName());
        // (VerdictWords' two forms -- lite's for the product, legend-pure's for the edge, one name in the plan -- went
        // 2026-11-21, item 3's S3: one catalog words every assert failure, so the style answers no words)
        // census J29's reads() went with A4 of the compatibility program (stage A ratified by the user 2026-11-19;
        // moved down by the user's ruling of 2026-11-19 ~20:45 ("Approved to move guards down")): the database judge
        // plans for the product alone, so it reads each side WRITTEN, as lite's sentences do
        // (twoForm's pins, the product answering the caller's own form and the edge refusing an undeclared kind by
        // name: gone with twoForm, build 4 of the one-edition program, 2026-12-04)
    }

    /** The hooks' capabilities decide, never a null or the rules (census C1, the orchestrator's ruling of 2026-11-17):
     *  the product's edge hook records no ledger and the edge's does. */
    @Test
    void theHooksCapabilitiesAreTheProductsAndTheEdges() {
        assertFalse(com.legend.testexecutionplan.NoEdge.NONE.records(), "the product records no ledger");
        assertTrue(new com.legend.compat.CompatEdge(new com.legend.compat.RawLedger.Recorder(),
                com.legend.executionplan.DataStores.none()).records(), "the edge's recorder records the ledger");
        // (EdgeRun.wordsAlike, whose two answers -- lite's judges alike, the edge's words the host's alone -- were
        // asserted here: deleted, NARROWS A HOOK THE USER RULED, A4 of the compatibility program, stage A ratified by
        // the user 2026-11-19; moved down by the user's ruling of 2026-11-19 ~20:45 ("Approved to move guards down"):
        // the host judge is the only judge in compatibility, so no compatibility body runs both judges isolated)
        // (renderedTexts, lite's runs holding two differing strings as differing: the hook deleted 2026-11-24, B3 step
        // 2b -- the two texts are the verdict on every route)
        // (productHearing().hostForms() == LiteHostForms.STRICT: the hook type deleted 2026-12-03, the one-edition
        // program's L7, census C29b; lite's hearing words a caught error as its own message)
        assertEquals("raised", productHearing().caught(new IllegalStateException("raised")),
                "lite's runs word a caught error as its own message");
        assertTrue(com.legend.testdoor.ExecuteOptions.NONE.edge() == com.legend.testexecutionplan.NoEdge.NONE,
                "the product's options carry the product's edge hook, never a null");
    }

    // (noProductDoorIsPlannedInTheEdgesStyle, the product's one style and the derivations that kept it: deleted
    // 2026-12-06 with PlanStyle -- a door's connection data rides with its body's connections, TypedQuery.withConnectionData,
    // and the options carry none)

    /** (b): the product's style refuses each way of reaching the hook, by name, pointing to the edge. For a facet hook,
     *  one ask per hook stands for every way (J16 of the edge audit, 2026-11-18): each product way to one is a pinned
     *  ask of a style's facet ({@code HookLambdasTest.FACET_CALLERS}, {@code FACET_FORWARDERS}; no product class or
     *  lambda implements one, {@code CLASS_HOOKS}, {@code LAMBDA_HOOKS}), and the product's style refuses every facet
     *  ask alike ({@link #theProductStyleRefusesEveryFacetAsk}). */
    @Test
    void theProductRefusesEachRuledHookByName() {
        RULED.forEach((hook, calls) -> calls.forEach(call -> {
            NotImplementedException e = assertThrows(NotImplementedException.class, call, hook.getName());
            assertTrue(String.valueOf(e.getMessage()).contains("compatibility edge")
                    && e.getMessage().contains("com.legend.edge"),
                    hook + ": " + e.getMessage());
        }));
    }

    // ((b) for a facet hook, J16 of 2026-11-18, theProductStyleRefusesEveryFacetAsk: the product's style refused every
    // facet hook's ask by name. Gone 2026-12-03 with the style's facet, census C07a and C07b of the one-edition
    // program: no style answers a facet; each facet hook is the door's to install in a run's options, and the product's
    // options carry none, onlyTheHarnessesDoorInstallsThePlanTexts.)

    /** (c) and (d): every implementer of a ruled hook, in the product's and the edge's jars, is an edge class -- pinned
     *  by name, so a new one is seen. */
    @Test
    void everyImplementerOfARuledHookIsTheEdges() {
        JavaClasses all = classes("legend.product.jars", "legend.edge.jars");
        TreeSet<String> implementers = new TreeSet<>();
        for (Class<?> hook : RULED.keySet()) {
            for (JavaClass c : all) {
                if (!c.getName().equals(hook.getName()) && c.isAssignableTo(hook.getName())
                        && !PRODUCT_REFUSALS.contains(c.getName())) {
                    assertTrue(inEdge(c.getPackageName()),
                            c.getName() + " implements " + hook.getName() + " outside the edge");
                    implementers.add(hook.getSimpleName() + " <- " + c.getName());
                }
            }
        }
        assertEquals(new TreeSet<>(List.of(
                "EdgeHearing <- com.legend.compat.Appeals",
                "EdgeRun <- com.legend.compat.AppealRun",
                // a legend-engine project's own tests' run (the one-edition program's L8, defect F01, 2026-12-02): prints
                // a side at the edge, hears no appeal; until then lite's run, which refused every printed side
                "EdgeHearing <- com.legend.compat.ProjectRun$Hearing",
                "EdgeRun <- com.legend.compat.ProjectRun",
                "Edge <- com.legend.compat.CompatEdge",
                // (PureOnlyTexts <- com.legend.edge.EdgePureOnlyTexts: gone 2026-12-02 with the facet, L4 of the
                // one-edition program, census C08)
                // (ResultEnvelopes <- com.legend.edge.EngineResultEnvelopes: gone 2026-11-30, part B's B8a)
                // (UpstreamPlans <- com.legend.edge.EnginePlans$1, the planner's facet: deleted 2026-12-03, census C07a
                // and C07b; the step after inlining was a method reference of the edge's, EnginePlans.AFTER_INLINING,
                // no class, until build 3's commit Z deleted the step, 2026-12-04)
                "UpstreamPlans <- com.legend.compat.EnginePlanTexts",
                // (EngineTestText <- com.legend.compat.EdgeEngineTestText, and TextCollector <- SqlTextVerdicts$Deferring
                // and $Collecting: gone with the old SQL-text arm, the one-seam program's build 1, 2026-12-04; a shrink)
                // (SqlTextVerdicts' database-judge collector, a TextCollector and a BatchTexts: deleted with the hook,
                // NARROWS A HOOK THE USER RULED -- A4 of the compatibility program, stage A ratified by the user
                // 2026-11-19; moved down by the user's ruling of 2026-11-19 ~20:45 ("Approved to move guards down"))
                // K2's server half, 2026-11-18: legend-engine's opt-in module of the shipped server
                "MountProvider <- com.legend.edge.EngineMount")), implementers);
        assertFalse(implementers.isEmpty());
        // the product's refusals are the ones named, and each implements a ruled hook
        for (String refusal : PRODUCT_REFUSALS) {
            JavaClass c = all.get(refusal);
            assertTrue(RULED.keySet().stream().anyMatch(h -> c.isAssignableTo(h.getName())), refusal);
        }
    }

    /** THE RENDERER'S SPELLING HOOKS (census B9, ruling (d) of 2026-11-17): a product dialect's protected method the
     *  compatibility edge's dialects override to spell upstream's text, each declared once in the product
     *  ({@code com.legend.sql.dialect}) with lite's own default. A spelling hook is terminal when its product default is
     *  pinned ({@link #eachSpellingHooksProductDefault}) and every override outside its declaring class is an edge
     *  class ({@link #onlyTheEdgeOverridesASpellingHook}; on the Rust port, the upstream style's: 2026-11-30). Named by
     *  method. */
    // (spellingPasses: gone 2026-11-28, a shrink -- the edition program's step 8: its last overriders, the edge's
    // twelve dialects running legend-engine's TDSNull pass, are deleted with the pass, edge.PurePrintForms; the word
    // is a row of the doors' tables, written at lowering)
    // (scanOrderPasses, DuckDB's hook for legend-engine's H2 scan order on the corpus lanes, its one overrider the tests'
    // harness's DuckDB running StableScanOrder: 2026-11-30, step 8's part B's B9, carried by step 9 (the user: "okay lets fail that test - seems like a bad test to depend on without ordering"): the scan-order imitation deleted, the hook with it; a shrink)
    // ("raw", a raw statement's text, its one overrider the tests' harness's DuckDB and Postgres adapting legend-engine's
    // H2 text: a spelling hook no more with the setup-SQL build, 2026-12-05, a shrink -- the product's own DuckDB and Postgres
    // adapt text written for H2, an arm that differs by database, never by who asks; no edge or harness dialect is left)
    static final List<String> SPELLING_HOOKS = List.of("raiseMessage");
    // ("dateTimeFormat", MongoDB's $dateToString format of a date-time: a spelling hook no more, 2026-11-26, a shrink
    // -- the edge's MongoDB, its one overrider (legend-pure's +0000 text), no longer overrides it: the edition
    // program's step 8, the user's ruling of that day, "go with lite in the middle"; the product's format is a private
    // constant of its dialect)

    /** (c) for the spelling hooks: every override is the edge's. On main each hook is a {@code @SpellingArm} method of
     *  the Java dialects, overridden by the edge's twelve subclasses ({@code edge.PureText}) and, since step 9's slice 2,
     *  the tests' harness's two ({@code compat.HarnessText}: {@code raw}); on the Rust port (stage B's style replay,
     *  2026-11-30, the owner's ruling 48: main's hooks are the style's now) the dialects are the Rust library's, each
     *  hook one function of its style's module (since the merge of main at {@code f9d7c7c530}, 2026-12-02, ruling 52:
     *  {@code raw} is the harness style's, {@code rust/lite-dialect/src/raw_sql.rs}; the upstream style's module,
     *  {@code src/upstream.rs}, holds no spelling hook of main's list) answering the product's own form outside the
     *  style, and the guard reads the library's sources: each hook is its module's ({@link #RUST_SPELLING_HOOKS}), a
     *  product dialect calls it, and no other source reads a style -- the seam alone makes one from a spec.
     *  {@code raiseMessage} has no hook there: since K10 the edge raises as the product
     *  ({@link #theEdgesDialectsRaiseAsTheProductSinceK10}). Until 2026-11-30 this read the jars for
     *  {@code sql.dialect.SpellingArm} (deleted with this fit: the Java dialects are shims, and the port's edge has no
     *  Java dialect). Since the merge of main at {@code 2a35b99442} (stage D, 2026-12-08; the owner's ruling 54) the
     *  library has no style: main took {@code raw} off its hooks and deleted its edge's and its tests' harness's
     *  dialects (the setup-SQL build, #153), and the library deleted the styles' modules with them -- so the guard
     *  asserts both modules gone and no source, the seam's included, reading a style; no hook is left to place. */
    @Test
    void onlyTheEdgeOverridesASpellingHook() throws java.io.IOException {
        Map<String, String> sources = new java.util.TreeMap<>();
        for (java.nio.file.Path f : com.legend.testing.Runfile.listed("core.lite_dialect_sources")) {
            String path = f.toString().replace('\\', '/');
            int at = path.lastIndexOf("/rust/lite-dialect/");
            sources.put(at >= 0 ? path.substring(at + "/rust/lite-dialect/".length()) : path,
                    java.nio.file.Files.readString(f));
        }
        // the library's sources are read, and the styles' modules are gone (2026-12-08, ruling 54: until then both were
        // asserted read, and a hook gone from its module planted)
        assertTrue(sources.containsKey("src/seam.rs") && sources.containsKey("src/renderer.rs"),
                "the library's sources are read: " + sources.keySet());
        assertTrue(!sources.containsKey("src/upstream.rs") && !sources.containsKey("src/raw_sql.rs"),
                "a style's module is back: " + sources.keySet());
        assertEquals(List.of(), spellingHookProblems(sources), "a spelling hook outside its style");
        // the guard bites: a product source reading a style, the seam too (no source reads one since 2026-12-08)
        Map<String, String> planted = new java.util.TreeMap<>(sources);
        planted.put("src/planted.rs", "fn x(d: &D) -> bool { matches!(d.ansi_state().style.get(), "
                + "crate::upstream::Style::Harness) }");
        planted.put("src/seam.rs", sources.get("src/seam.rs")
                + "\nfn y(d: &D) -> Style { crate::upstream::style(d) }\n");
        assertEquals(List.of("src/planted.rs reads a style outside the styles' modules",
                "src/seam.rs reads a style outside the styles' modules"), spellingHookProblems(planted));
    }

    /** Main's spelling hooks ({@link #SPELLING_HOOKS} less {@code raiseMessage}), by method, and the style module's
     *  function answering each on the Rust port: {@code raw} the tests' harness style's (since 2026-12-02, ruling 52;
     *  until then the upstream style's, with {@code spellingPasses}, {@code scanOrderPasses} and {@code dateTimeFormat},
     *  which main's step 8 and B9 deleted -- shrinks). TEMPORARY at the merge of main at 2a35b99442 (stage D's D1,
     *  2026-12-08): main's setup-SQL build (2026-12-05) took {@code raw} off its list, the product's own DuckDB and
     *  Postgres adapting legend-engine's H2 text; its row here left with {@code raw_sql.rs} and the seam op in D2's
     *  lite-dialect deletions (the owner's ruling 54; the dialect helper's theme 9, 2026-12-08): none is left. */
    // ("raw" -> src/raw_sql.rs's raw: out 2026-12-08 at D2, the dialect helper's theme 9 -- main's SqlDialect.raw went
    // with #153, 85546560c6, and the library's op, raw_sql.rs and its eleven arms with it; the owner's ruling 54. A
    // shrink: no hook of main's is a style's, as main's SPELLING_HOOKS holds raiseMessage alone)
    static final Map<String, List<String>> RUST_SPELLING_HOOKS = Map.of();

    /** The library's sources that may read a style: none since 2026-12-08 (D2's theme 9, ruling 54: the styles'
     *  modules, src/upstream.rs and src/raw_sql.rs, deleted with main's edge and harness dialects, and the seam makes no
     *  dialect in a style -- a spec naming one is refused by name). Until then the two modules and the seam. */
    static final java.util.Set<String> STYLE_READERS = java.util.Set.of();

    /** What breaks the rule in the library's sources (path -> text; tests aside): a hook its style's module does not
     *  declare or no product dialect calls, and a source other than the styles' modules and the seam reading a
     *  style. */
    static List<String> spellingHookProblems(Map<String, String> sources) {
        List<String> out = new java.util.ArrayList<>();
        Map<String, String> product = new java.util.TreeMap<>();
        sources.forEach((path, text) -> {
            if (path.startsWith("src/") && !path.endsWith("tests.rs") && !path.contains("/tests/")) {
                // a source's own test module (Rust's convention: last, under #[cfg(test)]) is no product code
                int tests = text.indexOf("#[cfg(test)]\nmod tests {");
                product.put(path, tests >= 0 ? text.substring(0, tests) : text);
            }
        });
        for (Map.Entry<String, List<String>> h : new java.util.TreeMap<>(RUST_SPELLING_HOOKS).entrySet()) {
            String module = h.getValue().get(0);
            String fn = h.getValue().get(1);
            String mod = module.substring("src/".length(), module.length() - ".rs".length());
            String style = product.getOrDefault(module, "");
            if (!java.util.regex.Pattern.compile("\\bpub fn " + fn + "<").matcher(style).find()) {
                out.add(h.getKey() + ": " + module + " declares no " + fn);
            }
            java.util.regex.Pattern call = java.util.regex.Pattern.compile(mod + "::" + fn + "\\(");
            if (product.entrySet().stream().noneMatch(e -> !e.getKey().equals(module)
                    && call.matcher(e.getValue()).find())) {
                out.add(h.getKey() + ": no product dialect calls " + mod + "::" + fn);
            }
        }
        java.util.regex.Pattern reads = java.util.regex.Pattern.compile(
                "Style::Upstream|Style::Harness|\\.style\\.get\\(\\)|upstream::style\\(");
        product.forEach((path, text) -> {
            if (!STYLE_READERS.contains(path) && reads.matcher(text).find()) {
                out.add(path + " reads a style outside the styles' modules");
            }
        });
        return out;
    }

    /** THE PRODUCT'S DUCKDB AND POSTGRES ARE SUBCLASSED BY THE EDGE'S AND THE TESTS' HARNESS'S ALONE (2026-11-26, the
     *  edition program's step 9, slice 2; the outside audit's finding 2; step 9's S11, 2026-11-30, the user: "Can we put
     *  the dialect extensions in the test side instead and not make them public?"). The harness's two corpus dialects
     *  ({@code compat.HarnessText.DuckDb}, {@code .Postgres}) subclass the product's own, in the harness's own jar, and
     *  the core opens nothing for them: the edge's DuckDB and Postgres are final like its every other dialect (open to
     *  the harness's subclasses until this slice, which sharing the edge's package allowed, and a first cut of it gave
     *  the edge a public door for the hooks). Every class of the product's, the edge's and the harness's jars that
     *  extends one of the two is listed here with its jar -- a shipped class extending one fails here, where
     *  {@link #onlyTheEdgeOverridesASpellingHook} would pass it for its package. */
    @Test
    void theHarnesssTwoBaseDialectsAreSubclassedByTheEdgeAndTheHarnessAlone() throws ClassNotFoundException {
        List<String> opened = List.of("com.legend.sql.dialect.DuckDb", "com.legend.sql.dialect.Postgres");
        Map<String, String> subclasses = new java.util.TreeMap<>();
        for (JavaClass c : classes("legend.product.jars", "legend.edge.jars")) {
            String jar = c.getSource().map(x -> x.getUri().toString()).orElse("?");
            jar = jar.contains("!") ? jar.substring(0, jar.indexOf('!')) : jar;
            jar = jar.substring(jar.lastIndexOf('/') + 1);
            for (String open : opened) {
                if (!c.getName().equals(open) && c.isAssignableTo(open)) {
                    subclasses.put(c.getName(), open + " in " + jar);
                }
            }
        }
        // (the edge's own DuckDB and Postgres, PureText$DuckDb and $Postgres: deleted 2026-12-02, the one-edition
        // program's L2 -- empty since A2, the door plans both in the product's dialects)
        // (the tests' harness's DuckDB and Postgres, compat.HarnessText$DuckDb and $Postgres in libtest_harness.jar: deleted
        // with the setup-SQL build, 2026-12-05, the product's own raw adapting legend-engine's H2 text; none is left, which
        // ArchitectureTest.noDialectIsExtendedOutsideItsPackage holds over every module; a down move)
        assertEquals(Map.of(), subclasses, "a subclass of the product's DuckDB or Postgres outside its package");
        // on the Rust port the product's two are final shims over the Rust library, so nothing subclasses them (the
        // merge of main at f9d7c7c530, stage C, 2026-12-02, the owner's rulings 48 and 52; kept at the merge of main at
        // 2a35b99442, stage D, 2026-12-08, beside main's empty map above)
        for (String open : opened) {
            assertTrue(Modifier.isFinal(Class.forName(open).getModifiers()), open + " is final, a shim over the Rust"
                    + " library");
        }
    }

    /** Where a planned raise stands in a statement: the projection, a CASE's ELSE branch, an operand of AND (the review
     *  of dd5deb781f, 2026-11-18, SHOULD: the projection alone was pinned). A raise the renderer builds itself -- the
     *  guarded parseFloat's, written through raiseAs -- has no reference to swap in; named, not pinned. */
    enum RaisePosition { PROJECTION, CASE_BRANCH, AND_OPERAND }

    /** A statement raising {@code kind} at {@code at}, the raise's message {@code ERROR}'s first argument, as the
     *  lowering writes one. */
    private static com.legend.sql.SqlSelect raising(com.legend.sql.RaiseKind kind, RaisePosition at) {
        return raisingWith(new com.legend.sql.SqlExpr.RaiseText(kind, List.of()), at);
    }

    /** The same statement with {@code message} as the raise's first argument: with the site's bare token as a string
     *  literal it is the reference the product's raise must equal, character for character. */
    private static com.legend.sql.SqlSelect raisingWith(com.legend.sql.SqlExpr message, RaisePosition at) {
        com.legend.sql.OutputCol v = new com.legend.sql.OutputCol("v", at == RaisePosition.AND_OPERAND
                ? com.legend.sql.SqlType.Scalar.BOOLEAN : com.legend.sql.SqlType.Scalar.VARCHAR, true,
                com.legend.sql.OutputCol.Origin.DERIVED);
        com.legend.sql.SqlExpr raise = com.legend.sql.SqlExpr.Call.of(com.legend.sql.SqlFn.ERROR, message,
                new com.legend.sql.SqlExpr.StringLit("3:7"));
        com.legend.sql.SqlExpr placed = switch (at) {
            case PROJECTION -> raise;
            case CASE_BRANCH -> new com.legend.sql.SqlExpr.Case(List.of(new com.legend.sql.SqlExpr.Case.When(
                    new com.legend.sql.SqlExpr.BoolLit(false), new com.legend.sql.SqlExpr.StringLit("x"))), raise,
                    com.legend.sql.SqlExpr.Reason.USER);
            case AND_OPERAND -> com.legend.sql.SqlExpr.Call.of(com.legend.sql.SqlFn.AND,
                    new com.legend.sql.SqlExpr.BoolLit(true), raise);
        };
        return new com.legend.sql.SqlSelect(List.of(new com.legend.sql.SqlSelect.Projection(placed, "v", v)), false,
                new com.legend.sql.SqlSource.Dual(), null, List.of(), null, null, List.of(), null, null, List.of(v));
    }

    /** The token alone, quoted as a literal (a string's quotes, any of the dialects'): nothing else in the message. */
    private static final java.util.regex.Pattern QUOTED_TOKEN = java.util.regex.Pattern.compile("(['\"`])"
            // the token's mark as each dialect spells it inside a literal (raw, or its escape: BigQuery's \x1c)
            + "(?:" + java.util.regex.Pattern.quote(String.valueOf(com.legend.sql.RaiseKind.MARK))
            + "|\\\\x1[cC]|\\\\u001[cC]|\\\\034)" + java.util.regex.Pattern.quote("LG#1") + "\\1");

    /** What differs from the product's raise in {@code d}'s statement raising each kind but a user's fail (the edge
     *  audit's K16, 2026-11-17: raiseMessage was the one spelling hook whose product default no test pinned; the review of
     *  11de9ae229, 2026-11-18: every kind, the message exactly the token): the product writes its site's bare token
     *  ({@code LG#1}) as the whole literal, and words nothing upstream's way in its site ({@code upstream} null). A
     *  refusal is put to {@code refused} ("dialect kind"), never dropped. */
    static List<String> productRaiseDiffers(java.util.function.Supplier<com.legend.sql.dialect.SqlDialect> dialect,
            java.util.Set<String> refused) {
        java.util.Set<com.legend.sql.RaiseKind> kinds = java.util.EnumSet.allOf(com.legend.sql.RaiseKind.class);
        kinds.remove(com.legend.sql.RaiseKind.USER_FAIL);
        return productRaiseDiffers(dialect, refused, kinds);
    }

    /** {@link #productRaiseDiffers(java.util.function.Supplier, java.util.Set)} over {@code kinds}. Each statement is
     *  rendered on a fresh dialect: a dialect may number what it writes per instance (ClickHouse's {@code rand(n)}), so
     *  two renders on one instance differ by that number alone. */
    static List<String> productRaiseDiffers(java.util.function.Supplier<com.legend.sql.dialect.SqlDialect> dialect,
            java.util.Set<String> refused, java.util.Set<com.legend.sql.RaiseKind> kinds) {
        List<String> out = new java.util.ArrayList<>();
        for (com.legend.sql.RaiseKind kind : kinds) {
          for (RaisePosition at : RaisePosition.values()) {
            com.legend.sql.dialect.SqlDialect d = dialect.get();
            com.legend.sql.dialect.RenderedStatement s;
            try {
                s = d.renderStatement(raising(kind, at));
            } catch (com.legend.sql.DialectCapability | NotImplementedException | UnsupportedOperationException e) {
                refused.add(d.getClass().getName() + " " + kind + " " + at);
                continue;
            }
            // the statement exactly as with the site's bare token as a string literal (the review of 091b9bde36,
            // 2026-11-18, SHOULD-FIX 5: the token found somewhere passed concat(token, ' words') and a comment holding
            // it); the reference itself holds the quoted token, so it is no empty comparison
            com.legend.sql.dialect.RenderedStatement reference = dialect.get().renderStatement(raisingWith(
                    new com.legend.sql.SqlExpr.StringLit(com.legend.sql.RaiseKind.token(1)), at));
            if (!QUOTED_TOKEN.matcher(reference.sql()).find()) {
                throw new IllegalStateException(d.getClass().getName() + " writes the reference without its token: "
                        + reference.sql());
            }
            // the text, and what it binds (the review of dd5deb781f, 2026-11-18, MUST-FIX 4: words bound at a ? the
            // reference binds empty read as the bare token's)
            if (!s.sql().equals(reference.sql()) || !s.binds().equals(reference.binds())
                    || !s.regions().equals(reference.regions())) {
                out.add(d.getClass().getName() + " " + kind + " " + at + " writes " + s.sql() + " binding " + s.binds());
            // (a site's upstream words: gone from the plan with K10, 2026-11-18 -- the edge hook's records hold them)
            } else if (s.sites().size() != 1) {
                out.add(d.getClass().getName() + " " + kind + " " + at + " words its site " + s.sites());
            }
          }
        }
        return out;
    }

    /** The product's default of each spelling hook, pinned on every product dialect that has it: a raw statement as
     *  written (until the setup-SQL build, 2026-12-05, deleted the hook), no spelling pass, and a raise its site's bare token, worded nowhere upstream's way (raiseMessage: the
     *  edge audit's K16, 2026-11-17). (MongoDB's DateTime format was the fifth until 2026-11-26, and DuckDB's scan
     *  order, no scan-order pass, another until 2026-11-30: the notes at SPELLING_HOOKS.) */
    @Test
    void eachSpellingHooksProductDefault() throws Exception {
        for (com.legend.model.ConnectionDefinition.DatabaseType t : com.legend.database.Databases.implemented()) {
            com.legend.sql.dialect.SqlDialect d = com.legend.database.Databases.dialect(t);
            java.util.Set<String> refused = new java.util.TreeSet<>();
            assertEquals(List.of(), productRaiseDiffers(() -> com.legend.database.Databases.dialect(t), refused),
                    t + ": the product raises its site's token");
            // no product dialect refuses a raise today (measured 2026-11-18): one that does is pinned here, by kind
            assertEquals(java.util.Set.of(), refused, t + ": a product dialect refuses a raise");
            // (the pin that the product runs a raw statement as written, SqlDialect.raw: the hook deleted by the setup-SQL
            // build, 2026-12-05 -- a raw statement is sent as written where it stands, and a test's text written for H2 is
            // read into the tree by the test planner, testplan.ForeignSql)
            // (the pin that the product's scanOrderPasses adds none: 2026-11-30, step 8's part B's B9, carried by step 9, the scan-order
            // imitation deleted, the hook with it)
        }
    }

    // (theRaisePinBitesWordsBesideTheToken, the pin's bite on two planted product dialects -- sql.dialect's
    // PlantedWordedRaise and PlantedBoundRaise, DuckDb subclasses overriding the Java renderer's raiseMessage and expr --
    // retired 2026-11-30 at the merge of main at 8d6bc27c5 into the Rust port: the port's DuckDb is the Rust library's
    // final shim, with no Java arm to override; rust/RETIRED_TESTS.md)

    /** Since K10 the edge's dialects raise as the product does: no edge dialect words a raise upstream's way, in its SQL
     *  or its site -- legend-pure's words are the edge's recorder's own data (K10b of the edge audit, the orchestrator's
     *  ruling (A) of 2026-11-17). Until train 19 this test was the pin's bite on the real edge dialects (each named, at
     *  least three); K10 removed what it bit on, so it now holds K10's outcome, and the pin's bite is the planted
     *  dialects' (theRaisePinBitesWordsBesideTheToken). Re-cut 2026-11-18 for train 19 by the GUARD stream. */
    @Test
    void theEdgesDialectsRaiseAsTheProductSinceK10() {
        List<String> worded = new java.util.ArrayList<>();
        for (com.legend.model.ConnectionDefinition.DatabaseType t : com.legend.database.Databases.implemented()) {
            // a division by zero, which the edge worded without operands before K10 (its other kinds' sentences read theirs)
            worded.addAll(productRaiseDiffers(() -> com.legend.edge.PureText.dialect(t), new java.util.TreeSet<>(),
                    java.util.Set.of(com.legend.sql.RaiseKind.DIVIDE_BY_ZERO)));
        }
        assertEquals(List.of(), worded, "an edge dialect words a raise in its SQL or its site: K10 moved legend-pure's"
                + " words to the edge's recorder");
    }

    /** What {@code dialects} gives each database type that is not the product's own dialect for it: "type -> class"; a
     *  refusal by name holds (the product refuses the same type by name). */
    static List<String> notTheProducts(java.util.function.Function<com.legend.model.ConnectionDefinition.DatabaseType,
            com.legend.sql.dialect.SqlDialect> dialects) {
        List<String> out = new java.util.ArrayList<>();
        for (com.legend.model.ConnectionDefinition.DatabaseType t
                : com.legend.model.ConnectionDefinition.DatabaseType.values()) {
            com.legend.sql.dialect.SqlDialect d;
            try {
                d = dialects.apply(t);
            } catch (NotImplementedException refused) {
                continue;
            }
            if (d.getClass() != com.legend.database.Databases.dialect(t).getClass()) {
                out.add(t + " -> " + d.getClass().getName());
            }
        }
        return out;
    }

    /** EVERY DOOR PLANS WITH THE PRODUCT'S DIALECT (the one-edition program's L2, 2026-12-02; the user: "why would we not
     *  use product dialect that feels like a weird thing we put in - shouldn't they always use the product now"). The
     *  reverse of the edge audit's K16 (2026-11-17: the edge never planned with the product's dialect), which dated from
     *  when the edge's dialects printed legend-engine's SQL text; since A2 (2026-11-19, CP-4) every door prints lite's own.
     *  No exception is left: H2's subclass went with P8, ported in L3, 2026-12-02 (legend-engine's session settings are
     *  the connection's data, given to the product's own H2 dialect, census C03), and SQLite's, the last, with L4 the
     *  same day (census C02, defect F05: a Decimal's arithmetic exact or refused by name at every door, the user's
     *  "for sqlite try to be consistent with other dbs"). A new one fails. */
    @Test
    void everyDoorPlansWithTheProductsDialect() {
        assertEquals(List.of(),
                notTheProducts(com.legend.edge.PureText::dialect), "a door's dialect that is not the product's: a"
                        + " mechanism of its own, which goes to its home (the edition, connection data), never a dialect");
        // the check bites a source of dialects that is not the product's: a planted dialect of one database, a proxy of
        // the interface (the tests' harness's DuckDB and Postgres, which the check named, until the setup-SQL build, 2026-12-05 deleted them)
        // (the first database the product has a dialect for: a planted one stands in for the product's own)
        com.legend.model.ConnectionDefinition.DatabaseType first = java.util.Arrays.stream(
                com.legend.model.ConnectionDefinition.DatabaseType.values()).filter(t -> {
                    try {
                        com.legend.database.Databases.dialect(t);
                        return true;
                    } catch (NotImplementedException refused) {
                        return false;
                    }
                }).findFirst().orElseThrow();
        com.legend.sql.dialect.SqlDialect planted = (com.legend.sql.dialect.SqlDialect) java.lang.reflect.Proxy
                .newProxyInstance(getClass().getClassLoader(), new Class<?>[] {com.legend.sql.dialect.SqlDialect.class},
                        (proxy, method, args) -> null);
        List<String> named = notTheProducts(type -> type == first ? planted : com.legend.database.Databases.dialect(type));
        assertEquals(1, named.size(), named.toString());
        assertTrue(named.get(0).startsWith(first + " -> "), "the check bites: a planted dialect is named: " + named);
    }

    /** Whether {@code pkg} is the edge's package or one under it -- its prefix with its dot (the GUARD stream's C.14,
     *  2026-11-17: "com.legend.edgecase" is no edge). */
    /** The compatibility edge's packages: the edge's ({@code com.legend.edge}) and, since step 9's S11 (2026-11-30),
     *  compatibility's own ({@code com.legend.compat}: the tests' harness and legend-engine's test runner, the edge's
     *  package until then). */
    private static boolean inEdge(String pkg) {
        return pkg.equals("com.legend.edge") || pkg.startsWith("com.legend.edge.")
                || pkg.equals("com.legend.compat") || pkg.startsWith("com.legend.compat.");
    }

    private static JavaClasses classes(String... properties) {
        List<java.util.jar.JarFile> jars = new java.util.ArrayList<>();
        try {
            for (String property : properties) {
                for (java.nio.file.Path jar : com.legend.testing.Runfile.listed(property)) {
                    jars.add(new java.util.jar.JarFile(jar.toFile()));
                }
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return new ClassFileImporter().importJars(jars.toArray(new java.util.jar.JarFile[0]));
    }

    /** A print record for the product's hearing to refuse: it reads none, so none is given (a type of the test's own
     *  that implemented the plan's extension would be a type a plan could hold, PlanTypesAreDataTest). */
    private static com.legend.testexecutionplan.@com.legend.base.Nullable Extension anyPrint() {
        return null;
    }
}
