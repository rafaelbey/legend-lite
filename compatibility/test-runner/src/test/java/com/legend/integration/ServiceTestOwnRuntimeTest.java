// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compat.ServiceTestRunner;
import com.legend.compiler.spec.edition.Edition;
import com.legend.testing.LaneFloor;
import com.legend.testing.Own;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A service that leaves its runtime to its query: {@code ->from(mapping, runtime)}, or an execution environment's by
 *  key. The answers are legend-engine's, run 2026-12-24, but for the grouped keys, which its own test runner fails on. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ServiceTestOwnRuntimeTest {

    private static final String MODEL = """
            ###Pure
            Class ex::P { name: String[0..1]; }
            ###Relational
            Database ex::DB ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) )
            ###Mapping
            Mapping ex::Plain ( *ex::P: Relational { ~mainTable [ex::DB] T name: [ex::DB] T.NAME } )
            Mapping ex::Upper ( *ex::P: Relational { ~mainTable [ex::DB] T name: toUpper([ex::DB] T.NAME) } )
            ###Connection
            RelationalDatabaseConnection ex::C { store: ex::DB; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            RelationalDatabaseConnection ex::S { store: ex::DB; type: H2; specification: LocalH2 { testDataSetupCSV: 'default\\nT\\nID,NAME\\n1,Cy\\n'; }; auth: DefaultH2; }
            ###Runtime
            Runtime ex::PlainRT { mappings: [ ex::Plain ]; connections: [ ex::DB: [ c: ex::C ] ]; }
            Runtime ex::UpperRT { mappings: [ ex::Upper ]; connections: [ ex::DB: [ c: ex::C ] ]; }
            Runtime ex::SeededRT { mappings: [ ex::Plain ]; connections: [ ex::DB: [ c: ex::S ] ]; }
            ###Service
            ExecutionEnvironment ex::Env { executions: [ QA: { mapping: ex::Plain; runtime: ex::PlainRT; }, UAT: { mapping: ex::Upper; runtime: ex::UpperRT; } ]; }
            ExecutionEnvironment ex::Grouped { executions: [ QA: [ one: { mapping: ex::Plain; runtime: ex::PlainRT; }, two: { mapping: ex::Upper; runtime: ex::UpperRT; } ] ]; }
            """;

    private static final String ROWS = "->project(~[n: x|$x.name])->sort(~n->ascending())";

    private static String service(String name, String execution, String parameters) {
        return "Service ex::" + name + " { pattern: '/" + name + "'; documentation: ''; execution: " + execution
                + " testSuites: [ s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ]"
                + " tests: [ t: { serializationFormat: PURE_TDSOBJECT; " + parameters + " asserts: [ a: EqualToJson #{ expected:"
                + " ExternalFormat #{ contentType: 'application/json'; data: '[{\"n\":\"ANN\"},{\"n\":\"BOB\"}]'; }#; }# ] } ] } ] }\n";
    }

    private static String single(String name, String from) {
        return service(name, "Single { query: |ex::P.all()" + ROWS + from + "; }", "");
    }

    private static String byKey(String name, String key, String from) {
        return service(name, "Multi { query: env: String[1]|ex::P.all()" + ROWS + from + "; }",
                "parameters: [ env = '" + key + "' ]");
    }

    private static String multi(String query) {
        return service("Multi", "Multi { query: " + query + "; }", query.contains("env:") ? "parameters: [ env = 'UAT' ]" : "");
    }

    private static List<String> verdicts(String services) {
        String model = MODEL.replace("type: H2;", "type: " + LaneFloor.backend().type() + ";") + services;
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(model),
                () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.SHARED,
                LaneFloor.backend().type())) {
            return Own.model(model).elements().stream().flatMap(e -> runner.run(e).stream())
                    .map(r -> r.testable() + (r.pass() ? "" : ": " + r.reason())).toList();
        }
    }

    @Test
    void aQuerysOwnRuntimeIsRunOverTheSuitesData() {
        assertEquals(List.of("ex::Pair", "ex::Alone", "ex::Before"), verdicts(
                single("Pair", "->from(ex::Upper, ex::UpperRT)") + single("Alone", "->from(ex::UpperRT)")
                        + service("Before", "Single { query: |ex::P.all()->project(~[n: x|$x.name])"
                        + "->from(ex::Upper, ex::UpperRT)->sort(~n->ascending()); }", "")));
    }

    @Test
    void anEnvironmentsKeyChoosesTheMappingAndTheRuntime() {
        assertEquals(List.of("ex::Written", "ex::ByKey", "ex::Pair", "ex::PairByKey", "ex::MasterByKey",
                "ex::WrittenInMulti"), verdicts(
                single("Written", "->from(ex::Env->get('UAT'))") + byKey("ByKey", "UAT", "->from(ex::Env->get($env))")
                        + single("Pair", "->from(ex::Grouped->get('QA', 'two'))")
                        + byKey("PairByKey", "two", "->from(ex::Grouped->get('QA', $env))")
                        + byKey("MasterByKey", "QA", "->from(ex::Grouped->get($env, 'two'))")
                        + byKey("WrittenInMulti", "UAT", "->from(ex::Env->get('UAT'))")));
        assertTrue(verdicts(byKey("Other", "QA", "->from(ex::Env->get($env))")).get(0).startsWith(
                "ex::Other: a: $[0] expected {n=ANN}"));
    }

    @Test
    void whatNamesNoExecutionIsRefused() {
        List<String> refused = verdicts(byKey("Missing", "DEV", "->from(ex::Env->get($env))")
                + single("NoSubkey", "->from(ex::Grouped->get('QA'))")
                + single("NoGroup", "->from(ex::Env->get('QA', 'one'))")
                + single("NoMaster", "->from(ex::Grouped->get('DEV', 'one'))")
                + single("Seeded", "->from(ex::Plain, ex::SeededRT)") + single("None", ""));
        List<String> words = List.of("The key value provided is not present in the execution environment",
                "Please provide the subkey using function ->get(masterKey,subKey)", "Please use the function ->get(key)",
                "The master key value provided is not present in the execution environment",
                "a connection of the service's runtime ex::SeededRT declares test data of its own",
                "service names no runtime");
        for (int i = 0; i < words.size(); i++) {
            assertTrue(refused.get(i).contains(words.get(i)), refused.get(i));
        }
        assertEquals(words.size(), refused.size());
    }

    /** What lite does not read of an environment yet is refused where a query reads it, as the catalog's feature. */
    @Test
    void whatIsNotReadOfAnEnvironmentYetIsRefusedByItsFeature() {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(MODEL + "ExecutionEnvironment ex::InPlace"
                + " { executions: [ QA: { mapping: ex::Plain; runtime: #{ mappings: [ ex::Plain ]; connections:"
                + " [ ex::DB: [ c: ex::C ] ]; }#; } ]; }\n");
        java.util.Map<String, String> refusals = new java.util.LinkedHashMap<>();
        refusals.put("if(true, |ex::Env, |ex::Env)->get('QA')",
                "an execution environment that is not named where it is read is not supported yet");
        refusals.put("ex::InPlace->get('QA')", "the execution environment ex::InPlace gives 'QA' its runtime in place"
                + " or by components, which is not supported yet");
        refusals.put("ex::Env->get('Q' + 'A')", "the execution environment ex::Env is read by a key that is not a"
                + " written String, which is not supported yet");
        refusals.forEach((from, words) -> {
            com.legend.error.NotImplementedException refused = org.junit.jupiter.api.Assertions.assertThrows(
                    com.legend.error.NotImplementedException.class,
                    () -> Compiler.query(ctx, "|ex::P.all()" + ROWS + "->from(" + from + ")").body(), from);
            assertEquals(com.legend.error.CatalogFeature.EXECUTION_ENVIRONMENT,
                    com.legend.error.NotImplementedException.featureOf(refused), from);
            assertTrue(String.valueOf(refused.getMessage()).contains(words), refused.getMessage());
        });
    }

    /** A multi execution's key is the variable its query reads the environment by, in legend-engine's code alone: its
     *  compile refuses any other, where lite's own code answers (register: multi-execution-written-environment-key). */
    @Test
    void aMultiExecutionsKeyIsAVariableInLegendEnginesCode() {
        String rows = "ex::P.all()" + ROWS;
        // legend-engine 4.145.0 compiles none of these
        for (String query : List.of("|" + rows + "->from(ex::Env->get('UAT'))", "{|" + rows + "->from(ex::Env->get('UAT'))}",
                rows + "->from(ex::Env->get('UAT'))", "env: String[1]|" + rows + "->from(ex::Env->get('UAT'))",
                "env: String[1]|" + rows + "->from(ex::Grouped->get('QA', $env))",
                "env: String[1]|" + rows + "->from(ex::Env->get('U' + 'AT'))",
                "env: String[1]|" + rows + "->from(ex::Env->get($env + ''))",
                "env: String[1]|ex::P.all()->project(~[n: x|$x.name])->from(ex::Env->get('UAT'))->sort(~n->ascending())",
                "{|let e = ex::Env; " + rows + "->from($e->get('UAT'));}",
                "{env: String[1]|let e = ex::Env; let f = $e; " + rows + "->from($f->get('UAT'));}",
                "{env: String[1]|let r = ex::Env->get('UAT'); " + rows + "->from($r);}",
                "{env: String[1]|let u = ex::Env->get('UAT'); " + rows + "->from(ex::Env->get($env));}",
                "env: String[1]|" + rows + "->from(ex::Env->toOne()->get('UAT'))",
                "env: String[1]|" + rows + "->from([ex::Env]->get('UAT'))")) {
            String multi = MODEL + multi(query);
            List<RuntimeException> refused = Compiler.compileFailures(multi, Edition.ENGINE);
            assertEquals(1, refused.size(), query + refused);
            assertTrue(refused.get(0).getMessage().contains("the key is not a variable"), refused.get(0).getMessage());
            assertEquals(List.of(), Compiler.compileFailures(multi, Edition.LITE), query);
            assertEquals(List.of(), Compiler.compileFailures(multi, Edition.PURE), query);
        }
        // and it compiles these
        for (String query : List.of("env: String[1]|" + rows + "->from(ex::Env->get($env))",
                "env: String[1]|" + rows + "->from(ex::Grouped->get($env, 'two'))",
                "{|let k = 'UAT'; " + rows + "->from(ex::Env->get($k));}",
                "{env: String[1]|let e = ex::Env; " + rows + "->from($e->get($env));}",
                "{env: String[1]|let m = newMap([pair('k', 'QA')]); let k = $m->get('k'); " + rows
                        + "->from(ex::Env->get($env));}")) {
            assertEquals(List.of(), Compiler.compileFailures(MODEL + multi(query), Edition.ENGINE), query);
        }
        // a single execution names its key as it likes
        assertEquals(List.of(), Compiler.compileFailures(MODEL + single("Single", "->from(ex::Env->get('UAT'))"),
                Edition.ENGINE));
    }

    @Test
    void aKeyKnownOnlyWhenTheServiceRunsIsNoCompileError() {
        for (Edition edition : Edition.values()) {
            assertEquals(List.of(), Compiler.compileFailures(MODEL
                    + byKey("ByKey", "UAT", "->from(ex::Env->get($env))"), edition));
        }
    }

    /** legend-engine's {@code get} asserts its key when it is evaluated: its compile accepts any. */
    @Test
    void aKeyThatNamesNoExecutionIsAnErrorOfTheRunButToLite() {
        for (String from : List.of("ex::Env->get('DEV')", "ex::Env->get('QA', 'one')", "ex::Grouped->get('QA')",
                "ex::Grouped->get('DEV', 'one')", "ex::Grouped->get('QA', 'three')")) {
            String model = MODEL + single("Wrong", "->from(" + from + ")");
            assertEquals(List.of(), Compiler.compileFailures(model, Edition.ENGINE), from);
            assertEquals(List.of(), Compiler.compileFailures(model, Edition.PURE), from);
            assertEquals(1, Compiler.compileFailures(model, Edition.LITE).size(), from);
        }
    }
}
