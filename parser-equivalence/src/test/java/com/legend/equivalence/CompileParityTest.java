package com.legend.equivalence;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.edge.PureV1Routes;
import com.legend.server.LiteV1Api;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.finos.legend.engine.language.pure.compiler.Compiler;
import org.finos.legend.engine.language.pure.grammar.from.PureGrammarParser;
import org.finos.legend.engine.protocol.pure.v1.model.context.PureModelContextData;
import org.finos.legend.engine.shared.core.deployment.DeploymentMode;
import org.finos.legend.engine.shared.core.operational.errorManagement.EngineException;
import org.junit.jupiter.api.Test;

/**
 * COMPILE PARITY (2026-12-19): every model legend-engine's own compile tests compile, asked of lite's legend-engine
 * route, and the two verdicts compared.
 *
 * <p>The models are the fixture snapshot's rows a compile test gave ({@link Corpus#engineFixtureRows()}: the harvest
 * recorded each text {@code TestCompilationFromGrammar.test} was called with, some 960 of 24 test classes, 11 of them
 * with no test recorded). The referee is legend-engine itself, live, as in every parity class here: the text parsed
 * and compiled ({@code Compiler.compile}, as its compile route does). Its verdict is what it does, never what the
 * harvest's {@code kind} says: a test that catches its own error records {@code compile} for a model the engine
 * refuses. A text legend-engine's grammar does not read is no compile test and is left out. Lite's verdict is its
 * answer at {@code /api/pure/v1/compilation/compile}, the route Studio asks. Only the verdict is compared: whether
 * the two say the same sentence where both refuse is not judged here yet.
 *
 * <p>A difference is one of three kinds:
 * <ul>
 *   <li>{@code missing-check}: legend-engine refuses the model and lite compiles it;</li>
 *   <li>{@code turned-away}: legend-engine compiles the model and lite refuses it;</li>
 *   <li>{@code crash}: lite answers neither (a 5xx, or a throw), whatever legend-engine answers.</li>
 * </ul>
 * Every difference is a row of {@code docs/compile-parity-ledger.tsv} and the ledger holds nothing else, row for row
 * in the measure's order (by test, then id). A row is one of two things:
 * <ul>
 *   <li><b>a difference the user ruled</b>, which names its row of {@code docs/register/} in a fifth column (lite
 *       refuses a class's property declared twice where legend-engine warns: {@code S395}). It stays; if lite ever
 *       answers it as legend-engine does, the ruling has moved and the test fails, for the user. The name is read
 *       by people: no test reads a Markdown file ({@code //tools/guards:markdown_inputs_test});</li>
 *   <li><b>any other row</b>, which nobody has ruled: a defect to fix, or a difference still to bring to the user.
 *       A fix removes its rows (the test fails until it does: "parity reached").</li>
 * </ul>
 * A row that appears is a new difference from legend-engine, brought to the user unmerged (AGENTS.md, landing a
 * change): it is fixed, or the user rules it and it names its register row.
 *
 * <p>The four counts are pinned and only go down ({@code tools/guards/shrink_only.py} watches them): one raised needs
 * a dated note here naming the task, and a ruled row more is a ruling more. It runs in
 * {@code //parser-equivalence:parser_parity} with the other parity classes (gate 8 selects them by package): measured
 * alone, 30 s and a heap under 400 MB.
 */
final class CompileParityTest {

    /** Models legend-engine refuses and lite compiles, no ruling. Down-only. */
    // 145 -> 139 (2026-12-20): a table's milestoning names columns the table declares, the model's error as both
    // upstream compilers hold it (testMissingColumnOnMilestoning's six models)
    // 139 -> 131 (2026-12-22): every element's name takes its slot, whatever its kind (PARK-25's element kinds, the
    // user's word): eight models of two elements of one name, persistences and their contexts among them, are
    // "Duplicated element" as legend-engine answers them
    // 131 -> 113 (2026-12-20, legend-engine's checks on its edition, the first group): an element with no package
    // and a supertype named twice (legend-engine's own rules, held on its
    // edition and lite's); an association's ends classes and never Any; a model connection's class and a chain's
    // mappings; the annotations on a database's elements; a runtime's one connection a store; a relation found more
    // than once through a database's includes; a connection's generation features
    // 113 -> 106 (2026-12-20, the second group): a relational mapper's rules (no schema or table mapped twice in one
    // list, each database a database, each schema and table one it declares) and a connection's relational mappers
    // (none named twice, each a relational mapper); legend-pure has no such element, so held on every edition
    // 106 -> 69 (2026-12-20, the third group): a service's rules in legend-engine's order (owners, annotations, the
    // execution's mapping and runtime, a runtime written in place, a multi execution's keys, a legacy test against its
    // execution, test suites and their tests and assertions, a test's parameter values against the query's, post
    // validations) and an execution environment's (mapping, runtime or components, binding, class); legend-pure has
    // no service, so held on every edition
    // 69 -> 43 (2026-12-20, the fourth group, mappings): an M2M property's expression in the class hierarchy of the
    // type it maps to, its multiplicity subsumed (legend-engine's third pass; held on every edition but an enumeration
    // mapping's source values and a union's members, which legend-pure compiles); a mapping's tests (their queries
    // typed, an object input data's class, the suites' tests and assertions); a graph fetch tree's class; a
    // ModelJoin's parameters paired with the association's ends and its body a Boolean[1]; a relation-function set's
    // function (found, of no parameter, returning a Relation) and its primary key's columns
    // 43 -> 25 (2026-12-20, the fifth group, functions and persistence): a function's tests' parameter values typed
    // against the function's parameters; a persistence's service, its batch persister's model classes (a multi-flat
    // part's property of a class), sink, ingest mode's and target shape's fields; a persistence context's persistence
    // and connections (legend-engine's HelperPersistenceBuilder and HelperPersistenceContextBuilder; legend-pure has
    // neither element, so every edition holds them)
    // 25 -> 17 (2026-12-20, the sixth group, data): a data element's data (not both embedded and resolvers, no
    // reference to a data element, relation paths and CSV tables each once, a model store's classes found and its
    // instances of the class written for them) and a store's relation test data of the form schema.table
    // (legend-engine's DataElementCompilerExtension, EmbeddedDataCompilerHelper, RelationalEmbeddedDataCompiler)
    // 17 -> 13 (2026-12-20, the seventh group, relation-function sets): each property's expression of a
    // multiplicity the property's subsumes (legend-engine's MappingValidator, legend-pure's
    // RelationFunctionInstanceSetImplementationValidator), a column's row expression's names resolved in phase D
    // 13 -> 9 (2026-12-20, the eighth group, relation quantifiers): in() and the quantified comparisons over a relation
    // of one column, the value and the column of one type (legend-engine's Handlers.SingleColumnRelationInference, its
    // own: held on its edition and lite's)
    // 9 -> 6 (2026-12-20, the ninth group): a legacy mapping test's relational input names a store of the model; a
    // line read through a Binding is of a class its model unit holds (legend-engine's own, every edition)
    // 6 -> 2 (2026-12-20, the tenth group, aggregation-aware sets): a Pure main mapping's views carried and checked as
    // any set (their lines' names, their $src expressions' types) and every view's specification typed (its group-by
    // and map functions over $this, its aggregate functions over $mapped), as both upstreams compile them
    // 2 -> 1 (2026-12-20, the eleventh group): a milestoned association end read with no date where the association has
    // no other milestoned end (legend-engine's MilestoningDatePropagationHelper, its own: its edition and lite's). The
    // one left is concatenate's (lite's ruled rule unites two relations by position, 2026-09-05; both upstreams refuse
    // other column names), the user's to rule
    // 1 -> 0 (2026-12-20, a legacy TDS by edition, docs/designs/2026-12-20-legacy-tds-by-edition.md, the user that
    // day: "Concat yes", "Go ahead with both"): two Relations concatenate by name on legend-engine's and legend-pure's
    // editions (testConcatenateError). One row of testGroupByTDS is the design's limit, the user's ruling (RULED)
    private static final int MISSING_CHECKS = 0;

    /** Models legend-engine compiles and lite refuses, no ruling. Down-only. */
    // 64 -> 63 (2026-12-20): a Json model connection written in a runtime names its class through the section's
    // imports (testRuntimeWithImport)
    // 63 -> 59 (2026-12-20, a legacy TDS by edition): a column a legacy TDS call names by a string, which
    // legend-engine checks when the query runs, is no compile error on legend-engine's and legend-pure's editions
    // (testGroupByTDS 1, testOlapGroupByTDS 3)
    // 59 -> 47 (2026-12-20): a constructor sets a temporal class's generated dates, ^Classification(businessDate=$bd)
    // (TestMilestonedPropertyUsageInFunctionExpresions, 12 models)
    // 47 -> 45 (2026-12-20, the user: "Yes update project to do what they do in upstream editions"): a legacy project's
    // functions and names zip on the upstream editions (testProjectInferenceWithClass, and a milestoning test's project)
    // 45 -> 35 (2026-12-20): upstream's olapGroupBy forms (a window of the whole TDS, a row count as the operation, a
    // rank a model's function resolves to its modern namesake; testOlapGroupByTDS 9), and projectWithColumnSubset's
    // bare forms with its subset's check raised at run (testProjectWithSubsetColInferenceWithClass 1)
    // 35 -> 34 (2026-12-20): Binary is legend-engine's name for Byte (testCompilationOfBinaryType)
    // 34 -> 30 (2026-12-20): a graph-fetch tree written as a value is a RootGraphFetchTree, its root's subtype trees
    // under legend-engine's two rules (testCompilationForGraphFetchTreeWithSubTypeTreeAtRootLevel 3,
    // testGraphFetchTreeWithQualifierCompilation 1)
    // 30 -> 28 (2026-12-20): a constraint's message that does not compile is legend-pure's error alone, kept off
    // legend-engine's edition (testFunctionWithExpressionInParameter, testComplexConstraint; register
    // constraint-message-by-edition)
    // 28 -> 27 (2026-12-20): an association line's chain that does not start at its source set's table is legend-pure's
    // rule alone, kept off legend-engine's edition (testAssociationAndComplexPropertyCompilerErrors; register
    // association-chain-by-edition)
    // 27 -> 12 (2026-12-20, the user: "1 yes", to declaring the upstream functions lite lacks by their signatures,
    // their bodies withheld): the TDS extensions, the URL codec and the external format's internalize and externalize
    // are declared, refused where a query reaches one; a bare call finds legend-engine's compiler extensions' handlers
    // (the relational extension's columnValueDifference, ...), and a Binding element is a value
    // (TestRelationalFunctionHandler 8, testBindingServices 5, testCompilationOfNativeFunctions 2)
    // 12 -> 7 (2026-12-20, the user: "2 yes", to parking units as a known gap): a unit-typed property's five models
    // are ruled, register unit-typed-properties (RULED 4 -> 9)
    // 7 -> 6 (2026-12-20, the user: "Yes fail on duplicate derived properties everywhere"): a class's derived property
    // declared twice with one signature is refused on every edition in legend-pure's words, register S395
    // (testTDSContainsWithLambdaInferenceWithClass; RULED 9 -> 10)
    // 6 -> 5 (2026-12-21): a relation function's line read through a Binding is checked as legend-engine checks it
    // (the binding resolved, its class in its model unit, its column read with the property's multiplicity) and
    // never typed against the property, the set's function leaving it out (testValidRelationFunctionMappingWithBinding)
    // 5 -> 1 (2026-12-20, views follow the edition): a view lite cannot lift yet fails no build (the three
    // testArrayFilterLambdaOver... models, whose view writes a lambda over an array), and a view's filter taken from
    // another database compiles (testFilterFromNonIncludedDatabase)
    private static final int TURNED_AWAY = 1;

    /** Models lite answers with a 5xx or a throw. Down-only. */
    // 5 -> 3 (2026-12-19): an association of another number of properties than two is a compile error in
    // legend-engine's words (testFaultyAssociation's two models), no longer an IllegalStateException of the door
    // 3 -> 0 (2026-12-20, views follow the edition): a view that maps one column name twice compiles on
    // legend-engine's route, which reads the name's first mapping as legend-engine does (the three
    // ...DuplicateColumnMapping... models were an IllegalArgumentException of the view's signature)
    private static final int CRASHES = 0;

    /** Rows that are a difference the user ruled, each naming its register row. A row more is a ruling more. */
    // 3 -> 4 (2026-12-20): the limit of a legacy TDS by edition, signed off by the user that day ("Go ahead with
    // both", to a design that said: "in engine mode, once a function hits a legacy TDS column typo, the rest of that
    // function isn't checked at compile. A second error there ... shows up at the first query instead"):
    // testGroupByTDS's getwFloat after its unknown 'prodName', register legacy-tds-column-at-compile
    // 4 -> 9 (2026-12-20, the user: "2 yes", to parking units as a known gap): a property typed by a measure's unit
    // (testClassWithUnitTypeProperty, testClassWithNonConvertibleUnitTypeProperty,
    // testModelToModelMappingWithUnitTypeProperties 3), register unit-typed-properties
    // 9 -> 10 (2026-12-20, the user: "Yes fail on duplicate derived properties everywhere"): a class declaring its
    // derived property z twice with one signature (testTDSContainsWithLambdaInferenceWithClass), register S395
    private static final int RULED = 10;   // 3 -> 10 (2026-12-20): the notes above, each the user's word

    /** The fewest models judged: a harvest that lost its compile tests fails here, never reads as parity. */
    private static final int JUDGED_FLOOR = 900;

    private static final String LEDGER = "compile-parity-ledger";

    private static final LiteV1Api.Runner NO_RUN = (query, runtime, output) -> {
        throw new IllegalStateException("the compile route runs nothing");
    };

    /** A measured difference: the ledger's first four columns. */
    private record Difference(String id, String kind, String origin, String engine) {
        String row() {
            return id + "\t" + kind + "\t" + origin + "\t" + engine;
        }
    }

    /** A committed row: what it says is measured, and the register row that rules it, or none. */
    private record Row(String measured, String ruling) {
        String line() {
            return ruling.isEmpty() ? measured : measured + "\t" + ruling;
        }
    }

    @Test
    void liteAnswersLegendEnginesCompileTestsAsItDoes() throws Exception {
        PureGrammarParser referee = PureGrammarParser.newInstance();
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        List<Difference> measured = new ArrayList<>();
        int judged = 0;
        for (Corpus.Fixture f : Corpus.engineFixtureRows()) {
            if (!f.kind().startsWith("compile")) {
                continue;
            }
            PureModelContextData parsed;
            try {
                parsed = referee.parseModel(f.text());
            } catch (RuntimeException notAModel) {
                // a test of a parser error, or of another grammar: no compile to compare
                continue;
            }
            // any other throw of the referee's is its own failure, and fails this test as it stands
            String refusal = null;
            try {
                Compiler.compile(parsed, DeploymentMode.TEST, null);
            } catch (EngineException e) {
                refusal = oneLine(EngineException.buildPrettyErrorMessage(
                        e.getMessage(), e.getSourceInformation(), e.getErrorType()));
            }
            judged++;
            String lite = lite(json.createObjectNode().put("_type", "text").put("code", f.text()).toString());
            String kind = lite.equals("crash") ? "crash"
                    : refusal != null && lite.equals("compiles") ? "missing-check"
                    : refusal == null && lite.equals("refuses") ? "turned-away"
                    : null;
            if (kind != null) {
                measured.add(new Difference(f.id(), kind, origin(f.origin()), refusal == null ? "compiles" : refusal));
            }
        }
        measured.sort(Comparator.comparing(Difference::origin).thenComparing(Difference::id));

        Map<String, Row> committed = new LinkedHashMap<>();
        List<String> twice = new ArrayList<>();
        for (String line : Files.readAllLines(com.legend.testing.ProgramPaths.file("ledger." + LEDGER))) {
            if (!line.startsWith("#") && !line.isBlank()) {
                String[] columns = line.split("\t", -1);
                Row row = new Row(String.join("\t", List.of(columns).subList(0, Math.min(4, columns.length))),
                        columns.length > 4 ? columns[4] : "");
                if (committed.put(columns[0], row) != null) {
                    twice.add(columns[0]);
                }
            }
        }
        Map<String, Difference> now = new LinkedHashMap<>();
        measured.forEach(d -> now.put(d.id(), d));
        // the measured rows, each with the ruling its committed row names: the ledger's rows as they should stand
        Files.writeString(com.legend.testing.TestOutputs.file(LEDGER + ".tsv"),
                measured.stream().map(d -> new Row(d.row(), ruling(committed, d.id())).line())
                        .reduce("", (text, row) -> text + row + "\n"), StandardCharsets.UTF_8);

        List<String> appeared = now.keySet().stream().filter(id -> !committed.containsKey(id))
                .map(id -> now.get(id).row()).toList();
        List<String> fixed = committed.keySet().stream()
                .filter(id -> !now.containsKey(id) && committed.get(id).ruling().isEmpty())
                .map(id -> committed.get(id).line()).sorted().toList();
        List<String> ruledNoMore = committed.keySet().stream()
                .filter(id -> !now.containsKey(id) && !committed.get(id).ruling().isEmpty())
                .map(id -> committed.get(id).line()).sorted().toList();
        List<String> changed = now.keySet().stream()
                .filter(id -> committed.containsKey(id) && !committed.get(id).measured().equals(now.get(id).row()))
                .map(id -> now.get(id).row()).toList();
        List<Difference> unruled = measured.stream().filter(d -> ruling(committed, d.id()).isEmpty()).toList();
        int finalJudged = judged;
        assertAll(
                () -> assertTrue(finalJudged >= JUDGED_FLOOR, "only " + finalJudged + " compile tests judged: the"
                        + " fixture snapshot lost them"),
                () -> assertEquals(List.of(), twice, "ids with two rows in docs/" + LEDGER + ".tsv"),
                () -> assertEquals(List.of(), appeared, "new differences from legend-engine: fix them, or bring"
                        + " them to the user; one the user rules gets its row of docs/register/, named in a fifth"
                        + " column of its row of docs/" + LEDGER + ".tsv"),
                () -> assertEquals(List.of(), fixed, "parity reached: remove these rows from docs/" + LEDGER
                        + ".tsv and lower the pin"),
                () -> assertEquals(List.of(), ruledNoMore, "a difference the user ruled no longer holds (lite answers"
                        + " these models as legend-engine does): the register row each names has moved, which is"
                        + " the user's to say"),
                () -> assertEquals(List.of(), changed, "rows of docs/" + LEDGER + ".tsv that no longer say what is"
                        + " measured (the kind, the test or legend-engine's answer): rewrite them as below"),
                () -> assertEquals(new ArrayList<>(now.keySet()), new ArrayList<>(committed.keySet()), "the rows of"
                        + " docs/" + LEDGER + ".tsv in the measure's order (by test, then id): the test's output"
                        + " file has them so"),
                () -> assertEquals(MISSING_CHECKS, count(unruled, "missing-check"), "missing checks: re-pin (down"
                        + " only)"),
                () -> assertEquals(TURNED_AWAY, count(unruled, "turned-away"), "valid models turned away: re-pin"
                        + " (down only)"),
                () -> assertEquals(CRASHES, count(unruled, "crash"), "crashes: re-pin (down only)"),
                () -> assertEquals(RULED, measured.size() - unruled.size(), "ruled differences: a row more is a"
                        + " ruling more, the user's"));
    }

    /** The register row the committed ledger names for {@code id}, or none. */
    private static String ruling(Map<String, Row> committed, String id) {
        Row row = committed.get(id);
        return row == null ? "" : row.ruling();
    }

    /** Lite's verdict on a compile request: {@code compiles}, {@code refuses} or {@code crash}. */
    private static String lite(String body) {
        LiteV1Api.Answer answer;
        try {
            answer = PureV1Routes.route("/api/pure/v1/compilation/compile", null, body, NO_RUN);
        } catch (RuntimeException | StackOverflowError e) {
            return "crash";
        }
        return answer.status() == 200 ? "compiles" : answer.status() >= 500 ? "crash" : "refuses";
    }

    private static int count(List<Difference> differences, String kind) {
        return (int) differences.stream().filter(d -> d.kind().equals(kind)).count();
    }

    /** The engine test a fixture came from, as {@code Class#method} without its package. */
    private static String origin(String recorded) {
        int hash = recorded.indexOf('#');
        int dot = recorded.lastIndexOf('.', hash < 0 ? recorded.length() : hash);
        return recorded.substring(dot + 1);
    }

    private static String oneLine(String text) {
        return text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }
}
