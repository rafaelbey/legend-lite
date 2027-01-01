// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.rcorpus;

import com.legend.Compiler;
import com.legend.compiler.element.PureModelContext;
import com.legend.model.DatabaseDefinition;
import com.legend.model.FunctionDefinition;
import com.legend.model.PackageableElement;
import com.legend.parser.GrammarLevel;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CDate;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.NewInstance;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.test.PureTestRunner;
import com.legend.test.PureTests;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * legend-engine's mapping feature tests ({@code MFT}, {@code core/pure/test/mft.pure}) through lite: the collections over a
 * relational store ({@code relational/tests/mft}) and the model-to-model ones ({@code store/m2m/tests/mft}).
 *
 * <p>A collection is a function of literals: a mapping, its data (a CSV file a database, or a
 * class's instances), and assertions, each a list of the shared
 * queries ({@code core/pure/test/mft/collectionTests.pure}) and what each answers, the error it raises, or why
 * legend-engine leaves it out. Upstream's adapter runs them by reflection. Here each pair of a collection and a query is
 * written as a relational test of the corpus, by upstream's own comparison: a table's header, then its rows in any order; a
 * graph's JSON text, its objects in their order. The product's test runner judges it.
 */
final class MappingFeatureTests {

    private static final Path TESTS = Corpus.RELATIONAL.resolve("tests/mft");
    private static final Path QUERIES = Corpus.CORE_PURE.resolve("pure/test/mft/collectionTests.pure");
    private static final Path MODEL_TO_MODEL = Corpus.M2M_TESTS.resolve("mft");

    /** A harness function: a stereotyped one whose body ends at a brace in a line of its own. */
    private static final Pattern HARNESS = Pattern.compile(
            "(?m)^function\\s*<<[^>]*\\bMFT\\.(?:testCollection|feature)\\b.*?\\n *\\}[ \\t]*$", Pattern.DOTALL);
    private static final Pattern QUERY = Pattern.compile("([\\w:]+)\\(\\):[^\\n]*\\n.*?\\{\\|(.*)\\};", Pattern.DOTALL);
    private static final Pattern IMPORT = Pattern.compile("(?m)^import ([\\w:]+)::\\*;");
    private static final Pattern TREE = Pattern.compile("graphFetch\\((#\\{.*\\}#)\\)", Pattern.DOTALL);

    /** What upstream's collection says of a query: {@code expected} its answer, or null where legend-engine raises
     *  ({@code REFUSED}) or leaves it out ({@code LEFT_OUT}). */
    private record Case(String collection, String query, List<String> mappings, List<String> stores, String engine,
            @com.legend.base.Nullable String kind, @com.legend.base.Nullable String expected) {
        String name() {
            return collection + "::" + query.substring(query.lastIndexOf(':') + 1);
        }
    }

    /** One pair's outcome: {@code engine} is {@code same}, {@code refused} or {@code left out}. */
    record Outcome(String name, String engine, String status, String reason) {
    }

    private MappingFeatureTests() {
    }

    static List<Outcome> run() throws IOException {
        Map<String, String> queries = new LinkedHashMap<>();
        String shared = Files.readString(QUERIES);
        Matcher h = HARNESS.matcher(shared);
        while (h.find()) {
            Matcher q = QUERY.matcher(h.group());
            if (!q.find()) {
                throw new IllegalStateException("not a query: " + h.group());
            }
            queries.put(q.group(1), q.group(2).strip());
        }
        List<Case> cases = new ArrayList<>();
        List<Compiler.ModelSource> sources = new ArrayList<>();
        for (Path folder : List.of(TESTS, MODEL_TO_MODEL)) {
            for (Path f : MinimalCorpus.pureFiles(folder)) {
                String text = Files.readString(f);
                String named = folder.getParent().getParent().getFileName() + "/" + f.getFileName();
                cases.addAll(cases(named, text));
                sources.add(new Compiler.ModelSource(named, HARNESS.matcher(text).replaceAll("")));
            }
        }
        sources.add(new Compiler.ModelSource(QUERIES.getFileName().toString(), HARNESS.matcher(shared).replaceAll("")));
        // the class of a model chain's store, which lite's platform does not declare
        StringBuilder tests = new StringBuilder("###Pure\n"
                + "Class meta::external::store::model::ModelStore extends meta::pure::store::Store {}\n"
                + "###Pure\nimport meta::pure::mapping::*;\n"
                + "import meta::pure::graphFetch::execution::*;\nimport meta::pure::mft::tests::collection::*;\n");
        for (int i = 0; i < cases.size(); i++) {
            Case c = cases.get(i);
            tests.append(body(c, java.util.Objects.requireNonNull(queries.get(c.query()), c.query()), name(i)));
        }
        sources.add(new Compiler.ModelSource("mappingFeatureTests.pure", tests.toString()));
        return run(sources, cases);
    }

    private static List<Outcome> run(List<Compiler.ModelSource> sources, List<Case> cases) {
        Compiler.ParsedModule parsed = Compiler.parseSources(sources, (name, err) -> {
            throw new IllegalStateException(name + ": " + err);
        }, GrammarLevel.LEGEND_PLATFORM);
        Map<String, String> databases = new LinkedHashMap<>();
        for (PackageableElement el : parsed.model().elements()) {
            if (el instanceof DatabaseDefinition db) {
                databases.put(db.qualifiedName(), MinimalCorpus.CONNECTION);
            }
        }
        PureModelContext ctx = MinimalCorpus.withCorpusRuntime(
                (PureModelContext) Compiler.buildModule(parsed.model()).context(), databases);
        Map<String, PureTests.TestCase> found = PureTests.discover(parsed.model(), Set.of()).runnable().stream()
                .collect(Collectors.toMap(PureTests.TestCase::fqn, t -> t));
        List<Outcome> out = new ArrayList<>();
        try (PureTestRunner runner = MinimalCorpus.familyRunner(ctx)) {
            for (int i = 0; i < cases.size(); i++) {
                PureTestRunner.Result r = runner.run(java.util.Objects.requireNonNull(found.get(name(i))));
                out.add(new Outcome(cases.get(i).name(), cases.get(i).engine(), r.status().name(),
                        r.pass() ? "" : r.reason()));
            }
        }
        return out;
    }

    private static String name(int i) {
        return "mappingFeature::run::t" + i;
    }

    // ---- the collections, read ----------------------------------------------

    private static List<Case> cases(String file, String text) throws IOException {
        List<Case> out = new ArrayList<>();
        List<PackageableElement> elements = Compiler.parseSources(List.of(new Compiler.ModelSource(file, text)),
                (name, err) -> {
                    throw new IllegalStateException(name + ": " + err);
                }, GrammarLevel.LEGEND_PLATFORM).model().elements();
        for (PackageableElement el : elements) {
            if (!(el instanceof FunctionDefinition f)) {
                continue;
            }
            NewInstance test = instance(f.statements().get(0));
            List<String> stores = new ArrayList<>();
            for (ValueSpecification d : values(test, "setupData")) {
                NewInstance data = instance(d);
                stores.add(simple(data.className()).equals("InstanceSetupData") ? models(data, text)
                        : database(pointer(values(data, "database").get(0)), text(values(data, "path").get(0))));
            }
            List<String> mappings = values(test, "mapping").stream().map(MappingFeatureTests::pointer).toList();
            // the mappings after the first are the model connections' of the chain
            if (mappings.size() > 1) {
                stores.add(store("^meta::external::store::model::ModelStore()", "^meta::external::store::model::"
                        + "ModelChainConnection(mappings = [" + String.join(", ", mappings.subList(1, mappings.size()))
                        + "])"));
            }
            for (ValueSpecification a : values(test, "assertions")) {
                NewInstance assertion = instance(a);
                String kind = simple(assertion.className());
                if (kind.equals("TestAssertion") && values(assertion, "expectedExecutionResult").isEmpty()) {
                    continue;   // of the lineage alone
                }
                for (ValueSpecification t : values(assertion, "tests")) {
                    String query = pointer(t);
                    query = query.substring(0, query.indexOf("__"));
                    if (kind.equals("TestAssertion")) {
                        NewInstance expected = instance(values(assertion, "expectedExecutionResult").get(0));
                        out.add(new Case(f.qualifiedName(), query, mappings, stores, "same",
                                simple(expected.className()), text(values(expected, "value").get(0))));
                    } else if (kind.equals("TestErrorAssertion") || kind.equals("IgnoreExecutionTest")) {
                        out.add(new Case(f.qualifiedName(), query, mappings, stores,
                                kind.equals("TestErrorAssertion") ? "refused" : "left out", null, null));
                    } else {
                        throw new IllegalStateException(f.qualifiedName() + ": an assertion of " + kind);
                    }
                }
            }
        }
        return out;
    }

    private static String store(String element, String connection) {
        return "^meta::core::runtime::ConnectionStore(element = " + element + ", connection = " + connection + ")";
    }

    private static String database(String database, String path) throws IOException {
        return store(database, "^meta::external::store::relational::runtime::TestDatabaseConnection("
                + "type = meta::relational::runtime::DatabaseType.H2, testDataSetupCsv = "
                + literal(csv(Files.readAllLines(Corpus.RELATIONAL.getParent().getParent().resolve(path.substring(1)))))
                + ")");
    }

    /** {@code pair(class, list(instances))} as upstream's adapter hands it to the query: the instances as JSON. */
    private static String models(NewInstance data, String text) throws IOException {
        List<ValueSpecification> pair = ((AppliedFunction) ((AppliedFunction) values(data, "instance").get(0))
                .parameters().get(0)).parameters();
        String name = pointer(pair.get(0));
        // the class by its file's imports: the one of them that a collection declares it in
        StringBuilder declared = new StringBuilder();
        for (Path f : MinimalCorpus.pureFiles(MODEL_TO_MODEL)) {
            declared.append(Files.readString(f));
        }
        Matcher m = IMPORT.matcher(text);
        Set<String> found = new java.util.LinkedHashSet<>();
        while (m.find()) {
            if (declared.indexOf("Class " + m.group(1) + "::" + name + "\n") >= 0) {
                found.add(m.group(1) + "::" + name);
            }
        }
        if (found.size() != 1) {
            throw new IllegalStateException("the class " + name + ": " + found);
        }
        return store("^meta::external::store::model::ModelStore()", "^meta::external::store::model::JsonModelConnection("
                + "class = " + found.iterator().next() + ", url = " + literal("data:application/json,"
                + json(((AppliedFunction) pair.get(1)).parameters().get(0))) + ")");
    }

    private static String json(ValueSpecification v) {
        return switch (v) {
            case PureCollection c -> c.values().stream().map(MappingFeatureTests::json)
                    .collect(Collectors.joining(",", "[", "]"));
            case CString s -> "\"" + s.value() + "\"";
            case CDate d -> "\"" + java.util.Objects.requireNonNull(d.written()) + "\"";
            default -> {
                List<String> keys = new ArrayList<>();
                instance(v).properties().forEach(kb ->
                        keys.add("\"" + kb.key() + "\":" + json(kb.expression().value())));
                yield "{" + String.join(",", keys) + "}";
            }
        };
    }

    private static NewInstance instance(ValueSpecification v) {
        return v instanceof NewInstance n ? n
                : (NewInstance) ((AppliedFunction) v).parameters().stream().filter(NewInstance.class::isInstance)
                        .findFirst().orElseThrow(() -> new IllegalStateException("not an instance: " + v));
    }

    private static List<ValueSpecification> values(NewInstance n, String property) {
        List<ValueSpecification> out = new ArrayList<>();
        n.properties().forEach(kb -> {
            if (kb.key().equals(property)) {
                out.addAll(kb.expression().value() instanceof PureCollection c ? c.values()
                        : List.of(kb.expression().value()));
            }
        });
        return out;
    }

    private static String pointer(ValueSpecification v) {
        return ((PackageableElementPtr) v).fullPath();
    }

    private static String text(ValueSpecification v) {
        return ((CString) v).value();
    }

    private static String simple(String fqn) {
        return fqn.substring(fqn.lastIndexOf(':') + 1);
    }

    // ---- the same question, as a relational test ------------------------------

    private static String body(Case c, String query, String name) {
        String mapping = c.mappings().get(0);
        Matcher tree = TREE.matcher(query);
        // upstream writes the serialize after the from; lite reads it before alone, so every graph would show that
        String asked = query + (tree.find() ? "->serialize(" + tree.group(1) + ")" : "") + "->from(" + mapping
                + ", $runtime)";
        String assertion;
        if (c.expected() == null) {
            // any answer: whether lite has one is what the row says
            assertion = "assert($result.values->size() >= 0)";
        } else if (java.util.Objects.equals(c.kind(), "TDSResult")) {
            // each line after the first is marked, on both sides: Pure's split drops an empty text, and a row whose one
            // cell is empty is an empty line
            // a null cell is TDSNull in upstream's text here, and empty in a relational test's
            String table = c.expected().replace("TDSNull", "");
            String[] lines = (table.endsWith("\n") ? table : table + "\n").split("\n", -1);
            for (int i = 1; i < lines.length; i++) {
                lines[i] = "|" + lines[i];
            }
            assertion = "meta::pure::functions::asserts::assertEquals([" + Arrays.stream(lines).sorted()
                    .map(MappingFeatureTests::literal).collect(Collectors.joining(", "))
                    + "], $result.values->toOne()->meta::relational::tests::csv::toCSV()->replace('\\n', '\\n|')"
                    + "->split('\\n')->sort())";
        } else {
            String envelope = "{\"builder\":{\"_type\":\"json\"},\"values\":";
            String json = c.expected();
            if (!json.startsWith(envelope) || !json.endsWith("}")) {
                throw new IllegalStateException(c.name() + ": not a graph's answer: " + json);
            }
            // the JSON's assert says what differs; upstream compares the text, so the order of the objects counts too
            String values = literal(json.substring(envelope.length(), json.length() - 1));
            assertion = "assertJsonStringsEqual(" + values + ", $result.values->toOne());\n"
                    + "  meta::pure::functions::asserts::assertEquals(" + values + ", $result.values->toOne())";
        }
        return "function <<meta::pure::profiles::test.Test>> " + name + "(): Boolean[1]\n{\n"
                + "  let runtime = ^meta::core::runtime::Runtime(connectionStores = ["
                + String.join(", ", c.stores()) + "]);\n"
                + "  let result = meta::pure::router::execute(|" + asked + ", " + mapping + ", $runtime, []);\n"
                + "  " + assertion + ";\n}\n";
    }

    /** A setup file's tables as lite reads them, a line of dashes between two: upstream's adapter ends a table at a blank
     *  line, and trims each line. */
    private static String csv(List<String> lines) {
        return lines.stream().map(String::strip).map(l -> l.isEmpty() ? "-----" : l).collect(Collectors.joining("\n"))
                + "\n";
    }

    private static String literal(String text) {
        return "'" + text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'";
    }
}
