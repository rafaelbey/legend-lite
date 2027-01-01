// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.rcorpus;

import com.legend.Compiler;
import com.legend.base.Nullable;
import com.legend.compat.RawLedger;
import com.legend.compiler.element.PureModelContext;
import com.legend.model.DatabaseDefinition;
import com.legend.model.FunctionDefinition;
import com.legend.model.PackageableElement;
import com.legend.parser.GrammarLevel;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;
import com.legend.test.Audience;
import com.legend.test.PureTestRunner;
import com.legend.test.PureTests;
import com.legend.test.TestObserver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * legend-engine's semi-structured tests ({@code <<paramTest.Test>>} under {@code relational/tests/semistructured}) through
 * lite.
 *
 * <p>Each is a call, through helpers of literals, of {@code executeLegendFunction(connection, data, model file, function,
 * mapping, database, expected CSV)} ({@code planExecutionTestUtility.pure}), which compiles the model by reflection, runs
 * the function over the data and compares the two CSV texts with their rows sorted. Lite has no reflection, so the call's
 * arguments are read here and the same question is written as a relational test of the corpus: the model's own text, and a
 * body that executes the function over the data and compares the CSV's sorted lines. The product's test runner judges it.
 */
final class SemiStructuredTests {

    private static final String RUN = "executeLegendFunction";
    private static final Path TESTS = Corpus.RELATIONAL.resolve("tests/semistructured");

    /** A whole second as the plan's CSV writes it, {@code 01:00:00.0}: a relational test's CSV has no fraction there. */
    private static final Pattern SECONDS = Pattern.compile("(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d)\\.0(?!\\d)");

    /** One of a test's calls. */
    private record Call(List<String> data, String model, String function, String mapping, String database,
            String expected) {
    }

    /** One test, and the calls it makes: all of one model. */
    private record Case(String fqn, List<Call> calls) {
        String model() {
            return one(List.copyOf(calls.stream().map(Call::model).collect(Collectors.toSet())));
        }
    }

    record Outcome(String fqn, String status, String reason) {
    }

    private SemiStructuredTests() {
    }

    static List<Outcome> run() throws IOException {
        Map<String, List<Case>> byModel = new LinkedHashMap<>();
        for (Case c : cases()) {
            byModel.computeIfAbsent(c.model(), k -> new ArrayList<>()).add(c);
        }
        List<Outcome> out = new ArrayList<>();
        for (var e : byModel.entrySet()) {
            out.addAll(run(Corpus.RELATIONAL.getParent().getParent().resolve(e.getKey().substring(1)), e.getValue()));
        }
        return out;
    }

    // ---- the tests, read ----------------------------------------------------

    private static List<Case> cases() throws IOException {
        List<Compiler.ModelSource> sources = new ArrayList<>();
        for (Path f : MinimalCorpus.pureFiles(TESTS)) {
            sources.add(new Compiler.ModelSource(f.getFileName().toString(), Files.readString(f)));
        }
        Map<String, List<FunctionDefinition>> functions = new HashMap<>();
        List<FunctionDefinition> tests = new ArrayList<>();
        for (PackageableElement el : Compiler.parseSources(sources, (name, err) -> {
            throw new IllegalStateException(name + ": " + err);
        }, GrammarLevel.LEGEND_PLATFORM).model().elements()) {
            if (el instanceof FunctionDefinition f) {
                functions.computeIfAbsent(simple(f.qualifiedName()), k -> new ArrayList<>()).add(f);
                if (f.stereotypes().stream().anyMatch(s -> s.profileName().endsWith("paramTest")
                        && s.stereotypeName().equals("Test"))) {
                    tests.add(f);
                }
            }
        }
        List<Case> out = new ArrayList<>();
        for (FunctionDefinition t : tests) {
            out.add(new Case(t.qualifiedName(), calls(t, List.of(List.of()), functions).stream().map(a -> new Call(
                    a.get(1), one(a.get(2)), one(a.get(3)), one(a.get(4)), one(a.get(5)), one(a.get(6)))).toList()));
        }
        return out;
    }

    /** The arguments of each run {@code f}, called with {@code args}, makes: each statement of it is a let, a run, or a
     *  call of a helper that makes one. */
    private static List<List<List<String>>> calls(FunctionDefinition f, List<List<String>> args,
            Map<String, List<FunctionDefinition>> functions) {
        Map<String, List<String>> env = new HashMap<>();
        for (int i = 0; i < args.size(); i++) {
            env.put(f.parameters().get(i).name(), args.get(i));
        }
        List<List<List<String>>> out = new ArrayList<>();
        for (ValueSpecification s : f.statements()) {
            AppliedFunction statement = (AppliedFunction) s;
            List<List<String>> passed = statement.parameters().stream().map(p -> strings(p, env)).toList();
            String name = simple(statement.function());
            if (name.equals("letFunction")) {
                env.put(one(passed.get(0)), passed.get(1));
            } else if (name.equals(RUN)) {
                out.add(passed);
            } else {
                // a helper by its name and its number of parameters, the nearest package's of two that share them
                out.addAll(calls(functions.getOrDefault(name, List.of()).stream()
                        .filter(g -> g.parameters().size() == passed.size())
                        .max(java.util.Comparator.comparingInt(g -> shared(f.qualifiedName(), g.qualifiedName())))
                        .orElseThrow(() -> new IllegalStateException(f.qualifiedName() + " calls " + name)),
                        passed, functions));
            }
        }
        return out;
    }

    /** The Strings of an expression of literals, their {@code +}, lists of them, and names let before. The connection,
     *  which the caller of a test hands it, is the empty list. */
    private static List<String> strings(ValueSpecification v, Map<String, List<String>> env) {
        return switch (v) {
            case CString s -> List.of(s.value());
            case Variable x when env.containsKey(x.name()) -> env.get(x.name());
            case PureCollection c -> c.values().stream().flatMap(e -> strings(e, env).stream()).toList();
            case AppliedFunction f when simple(f.function()).equals("plus") -> List.of(f.parameters().stream()
                    .flatMap(p -> strings(p, env).stream()).collect(Collectors.joining()));
            default -> throw new IllegalStateException("not literal text: " + v);
        };
    }

    private static String one(List<String> strings) {
        if (strings.size() != 1) {
            throw new IllegalStateException("expected one String: " + strings);
        }
        return strings.get(0);
    }

    private static int shared(String a, String b) {
        String[] x = a.split("::");
        String[] y = b.split("::");
        int n = 0;
        while (n < x.length && n < y.length && x[n].equals(y[n])) {
            n++;
        }
        return n;
    }

    private static String simple(String fqn) {
        return fqn.substring(fqn.lastIndexOf(':') + 1);
    }

    // ---- the same question, as a relational test ------------------------------

    private static List<Outcome> run(Path model, List<Case> cases) throws IOException {
        String modelText = Files.readString(model);
        StringBuilder tests = new StringBuilder("\n###Pure\n");
        for (int i = 0; i < cases.size(); i++) {
            for (int j = 0; j < cases.get(i).calls().size(); j++) {
                tests.append(body(cases.get(i).calls().get(j), name(i, j)));
            }
        }
        PureModelContext ctx;
        PureTests.Discovery found;
        try {
            Compiler.ParsedModule parsed = Compiler.parseSources(
                    List.of(new Compiler.ModelSource(model.getFileName().toString(), modelText + tests)), (name, err) -> {
                        throw new IllegalStateException(err);
                    }, GrammarLevel.LEGEND_PLATFORM);
            ctx = (PureModelContext) Compiler.buildModel(parsed.model());
            Map<String, String> databases = new LinkedHashMap<>();
            for (PackageableElement el : parsed.model().elements()) {
                if (el instanceof DatabaseDefinition db) {
                    databases.put(db.qualifiedName(), MinimalCorpus.CONNECTION);
                }
            }
            ctx = MinimalCorpus.withCorpusRuntime(ctx, databases);
            found = PureTests.discover(parsed.model(), Set.of());
        } catch (RuntimeException e) {
            return cases.stream().map(c -> new Outcome(c.fqn(), "FAIL",
                    "compile: " + e.getClass().getSimpleName() + ": " + e.getMessage())).toList();
        }
        List<Outcome> out = new ArrayList<>();
        try (PureTestRunner runner = MinimalCorpus.familyRunner(ctx)) {
            for (int i = 0; i < cases.size(); i++) {
                // every call of a test must hold: the first that does not is its reason
                PureTestRunner.Result r = null;
                for (int j = 0; j < cases.get(i).calls().size() && (r == null || r.pass()); j++) {
                    String name = name(i, j);
                    r = runner.run(found.runnable().stream().filter(x -> x.fqn().equals(name)).findFirst()
                            .orElseThrow());
                }
                java.util.Objects.requireNonNull(r, cases.get(i).fqn());
                out.add(new Outcome(cases.get(i).fqn(), r.status().name(), r.pass() ? "" : r.reason()));
            }
        }
        return out;
    }

    private static String name(int test, int call) {
        return "semistructured::run::t" + test + "_" + call;
    }

    private static String body(Call c, String name) {
        String function = c.function().substring(0, c.function().indexOf("__"));
        // upstream sorts the rows and trims the header's names, on both sides
        String[] lines = SECONDS.matcher(c.expected()).replaceAll("$1").split("\n");
        lines[0] = Arrays.stream(lines[0].split(",")).map(String::trim).collect(Collectors.joining(","));
        String expected = Arrays.stream(lines).sorted().map(SemiStructuredTests::literal).collect(Collectors.joining(", "));
        // the data is on the runtime the query itself names, where a test body's data is read
        return "function <<meta::pure::profiles::test.Test>> " + name + "(): Boolean[1]\n{\n"
                + "  let runtime = ^meta::core::runtime::Runtime(connectionStores ="
                + " ^meta::core::runtime::ConnectionStore(element = " + c.database()
                + ", connection = ^meta::external::store::relational::runtime::TestDatabaseConnection("
                + "type = meta::relational::runtime::DatabaseType.H2, testDataSetupCsv = "
                + literal(String.join("-----\n", c.data())) + ")));\n"
                + "  let result = meta::pure::router::execute(|" + function + "()->from(" + c.mapping()
                + ", $runtime), " + c.mapping() + ", $runtime, []);\n"
                + "  meta::pure::functions::asserts::assertEquals([" + expected
                + "], $result.values->toOne()->meta::relational::tests::csv::toCSV()->split('\\n')->sort());\n}\n";
    }

    private static String literal(String text) {
        return "'" + text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'";
    }
}
