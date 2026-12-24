// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.door.ModelFromText;
import com.legend.door.Parse;
import com.legend.ide.ModelOrchestrator;
import com.legend.json.Json;
import com.legend.parser.GqlParser;
import com.legend.parser.GrammarLevel;
import com.legend.testbackend.StorelessRuntime;
import com.legend.testing.Runfile;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * THE REACH GUARD (the Rust port's stage G, step G5, bar item 5; docs/rust-port/PARSER_ENTRY_POINTS.md): under
 * {@code --//core_rust:swap=//core_rust:parser} the product's parser-using paths reach NO class of main's parser
 * layer but the hand-off's own types. The test runs under the reach agent ({@link ReachAgent}), which records every
 * class of {@code com.legend.parser.**} / {@code com.legend.lexer.**} this JVM defines from main's jars and every
 * entry into one, with its caller:
 *
 * <ol>
 * <li>THE DOORS: the front oracle's questions (a fixed sample of //rust/oracles:front_questions, every model and
 *     query text main's suite asks the parser) through the product's text doors -- {@code door.Parse},
 *     {@code door.ModelFromText}, {@code Compiler.compileModel} -- and a model compiled and a query planned
 *     ({@code Compiler.query(...).executionPlan}). After it, every class of the layer this JVM holds must be one of
 *     the table's {@code shared} classes ({@code PARSER_REACH.tsv}: the exact list).</li>
 * <li>THE IDE PACKAGE, OUT OF SCOPE AND LISTED (ruling 64; the coordinator, 2026-12-22: {@code com.legend.ide} is the
 *     server stage's): the same model texts through {@code com.legend.ide.ModelOrchestrator} (main's incremental
 *     document parse). What it reaches of main's layer must be EXACTLY the list ({@code PARSER_IDE_REACH.tsv}, and
 *     {@code PARSER_REACH.tsv}'s {@code ide-server-stage} rows), both ways: (a) the classes beyond the shared ones are
 *     exactly the {@code ide-server-stage} rows; (b) every load of and entry into such a class, direct or through the
 *     layer, has one of the list's {@code com.legend.ide} classes as its origin -- any other caller, of the package
 *     or not, is red; (c) the methods of the layer entered directly from a {@code com.legend.ide} class are exactly
 *     the list's {@code enter} rows, caller by caller. (Method entry does not see a field read: the list's
 *     {@code link} rows are held by {@code ParserEntryPointsTest}, from the class files.)</li>
 * <li>NOT VACUOUS: one deliberate call into main's Java from this test ({@code GqlParser}, which nothing shadows) must
 *     be in the record, with this class as its origin.</li>
 * </ol>
 * With the flag unset (and under any layer that does not swap the parser) main's Java parser answers: the test
 * says so, holds only that the agent saw it answer, and passes.
 */
class ParserReachGuardTest {

    private static final int DOOR_SAMPLE = 8;
    private static final int COMPILE_SAMPLE = 100;
    private static final int IDE_SAMPLE = 8;
    /** The questions asked where the parser is not swapped: main's Java parser answers under the agent, slowly. */
    private static final int UNSWAPPED_QUESTIONS = 300;

    private static boolean namesNoParserLayer(String swap) {
        return !ReachLayer.PARSER.swappedUnder(swap);
    }

    private static Map<String, String> reachTable() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (String line : Files.readAllLines(Path.of(System.getProperty("parser.reach")), StandardCharsets.UTF_8)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                String[] f = line.split("\t", -1);
                out.put(f[0], f[2]);
            }
        }
        return out;
    }

    /** {@code PARSER_IDE_REACH.tsv}'s rows: the ide class, how, the layer's class, member, descriptor, its reach. */
    private static List<String[]> ideList() throws IOException {
        List<String[]> out = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(System.getProperty("parser.ide_reach")),
                StandardCharsets.UTF_8)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                out.add(line.split("\t", -1));
            }
        }
        return out;
    }

    private static void quietly(Runnable door) {
        try {
            door.run();
        } catch (RuntimeException | StackOverflowError refused) {
            // a question the door refuses is still a question it was asked
        }
    }

    private static Set<String> held() {
        return new TreeSet<>(ReachLog.layerClasses(ReachLayer.PARSER).keySet());
    }

    /** For each class, the first event that reached it from outside the layer: its origin and four frames. */
    private static String evidence(Set<String> classes) {
        StringBuilder out = new StringBuilder();
        Set<String> said = new TreeSet<>();
        for (ReachLog.Event e : ReachLog.events(ReachLayer.PARSER)) {
            if (classes.contains(e.className()) && (e.kind().equals("load") || e.direct())
                    && said.add(e.className())) {
                String[] frames = e.stack().split(" < ");
                out.append("\n  ").append(e.className()).append(": ").append(e.kind()).append(' ')
                        .append(e.member()).append(" from ").append(e.origin()).append(" (").append(e.originJar())
                        .append("): ").append(String.join(" < ", List.of(frames).subList(0, Math.min(4, frames.length))));
            }
        }
        return out.toString();
    }

    @Test
    void underTheSwapNoProductPathReachesMainsParserJava() throws IOException {
        String swap = Files.readString(Path.of(System.getProperty("core_rust.guard.swap"))).trim();
        assertTrue(ReachLog.active() && ReachLog.records(ReachLayer.PARSER),
                "the reach agent is not in this JVM (-javaagent), or does not record this layer: the guard would see"
                        + " nothing");
        Map<String, String> table = reachTable();

        // 1. THE DOORS
        List<String> models = new ArrayList<>();
        int questions = 0;
        int asked = 0;
        try (BufferedReader in = Files.newBufferedReader(Runfile.property("front.questions"),
                StandardCharsets.UTF_8)) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                if (namesNoParserLayer(swap) && questions >= UNSWAPPED_QUESTIONS) {
                    break;
                }
                if (questions++ % DOOR_SAMPLE != 0) {
                    continue;
                }
                Json.Obj o = (Json.Obj) Json.parse(line);
                String text = ((Json.Str) o.get("text")).value();
                boolean model = false;
                for (Json.Node a : ((Json.Arr) o.get("asks")).items()) {
                    List<Json.Node> pair = ((Json.Arr) a).items();
                    String door = ((Json.Str) pair.get(0)).value();
                    GrammarLevel dialect = GrammarLevel.valueOf(((Json.Str) pair.get(1)).value());
                    asked++;
                    switch (door) {
                        case "pmcd" -> {
                            model = true;
                            quietly(() -> ModelFromText.parse(text, dialect));
                        }
                        case "lambda" -> quietly(() -> Parse.lambdaJson(text, true));
                        default -> quietly(() -> Parse.query(text, dialect));
                    }
                }
                if (model) {
                    quietly(() -> Parse.documentJson(text, true));
                    quietly(() -> Parse.engineRecords(text));
                    if (models.size() % COMPILE_SAMPLE == 0) {
                        quietly(() -> Compiler.compileModel(text));
                    }
                    models.add(text);
                }
            }
        }
        assertTrue(namesNoParserLayer(swap) || asked > 5_000 && models.size() > 500,
                "the sample is too small to mean anything: " + asked + " asks, " + models.size() + " model texts");
        String planned = Compiler.query(Compiler.compileModel(StorelessRuntime.with("", Databases.PLATFORM)),
                "|[3, 1, 2]->meta::pure::functions::collection::sort()->meta::pure::functions::collection::at(0)")
                .executionPlan(StorelessRuntime.RUNTIME).answerSql().statement();
        assertTrue(!planned.isBlank(), "no plan");
        Set<String> afterDoors = held();
        Set<String> shared = new TreeSet<>();
        Set<String> product = new TreeSet<>();
        table.forEach((name, reach) -> {
            if (reach.equals("shared")) {
                shared.add(name);
            } else if (reach.equals("ide-server-stage")) {
                product.add(name);
            }
        });
        Set<String> beyond = new TreeSet<>(afterDoors);
        beyond.removeAll(shared);
        if (!namesNoParserLayer(swap) && !beyond.isEmpty()) {
            fail("under the swap the product's doors reached main's parser Java -- " + beyond.size() + " classes"
                    + " that are not the hand-off's own types (PARSER_REACH.tsv's `shared`):" + evidence(beyond));
        }

        // 2. THE IDE PACKAGE
        for (int i = 0; i < models.size(); i += IDE_SAMPLE) {
            String text = models.get(i);
            quietly(() -> {
                ModelOrchestrator document = new ModelOrchestrator(text);
                document.imports();
                document.resolveAll();
            });
        }
        Set<String> afterIde = held();
        List<ReachLog.Event> upToIde = ReachLog.events(ReachLayer.PARSER);

        // 3. NOT VACUOUS
        GqlParser.parseDocument("{ a }", 1, 1);
        boolean seen = false;
        for (ReachLog.Event e : ReachLog.events(ReachLayer.PARSER)) {
            seen |= e.kind().equals("enter") && e.className().equals("com.legend.parser.GqlParser")
                    && e.origin().equals(ParserReachGuardTest.class.getName());
        }
        assertTrue(seen, "the agent did not record this test's own call into main's GqlParser: its record is empty"
                + " or main's layer is no longer core/libparser.jar + core/liblexer.jar (ReachLayer.PARSER)");
        assertEquals(List.of(), ReachLog.failures(), "classes the agent could not instrument");
        String undeclared = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR");
        if (undeclared != null) {
            ReachLog.dump(Path.of(undeclared));   // for core_rust/swap/reach_report.py
        }

        boolean swapped = !afterDoors.contains("com.legend.parser.PmcdParser");
        System.out.println("ParserReachGuardTest: flag //core_rust:swap = " + swap + "; " + asked + " asks of "
                + questions + " questions, " + models.size() + " model texts; layer classes held after the doors "
                + afterDoors.size() + ", after the ide package " + afterIde.size());
        if (namesNoParserLayer(swap)) {
            assertTrue(!swapped, "the flag names no parser layer, yet main's PmcdParser did not answer the doors");
            System.out.println("ParserReachGuardTest: the parser is NOT swapped in this build: main's Java parser"
                    + " answered (the guard holds nothing here; it holds under --//core_rust:swap=//core_rust:parser)");
            return;
        }

        // (a) the classes
        Set<String> ide = new TreeSet<>(afterIde);
        ide.removeAll(shared);
        Set<String> more = new TreeSet<>(ide);
        more.removeAll(product);
        Set<String> fewer = new TreeSet<>(product);
        fewer.removeAll(ide);
        if (!more.isEmpty()) {
            fail("under the swap com.legend.ide reached classes of main's parser Java that PARSER_REACH.tsv does"
                    + " not list as ide-server-stage:" + evidence(more));
        }
        assertEquals(Set.of(), fewer, "PARSER_REACH.tsv lists these classes as reached from com.legend.ide"
                + " (ide-server-stage), and this run did not reach them: take the rows out (and regenerate the"
                + " tables)");

        // (b) the callers, (c) the members entered at the boundary
        Set<String> callers = new TreeSet<>();
        Set<String> listed = new TreeSet<>();
        for (String[] row : ideList()) {
            if (!row[5].equals("shared")) {
                callers.add(row[0]);
            }
            if (row[1].equals("enter")) {
                listed.add(row[0] + " -> " + row[2] + "#" + row[3] + row[4]);
            }
        }
        assertTrue(listed.size() > 5 && !callers.isEmpty(), "PARSER_IDE_REACH.tsv was not read");
        StringBuilder strangers = new StringBuilder();
        Set<String> entered = new TreeSet<>();
        for (ReachLog.Event e : upToIde) {
            if (!shared.contains(e.className()) && !callers.contains(e.origin())) {
                strangers.append("\n  ").append(e.kind()).append(' ').append(e.className()).append('#')
                        .append(e.member()).append(e.direct() ? " directly from " : " through the layer from ")
                        .append(e.origin()).append(" (").append(e.originJar()).append("): ").append(e.stack());
            }
            if (e.kind().equals("enter") && e.direct() && e.origin().startsWith("com.legend.ide.")) {
                entered.add(e.origin() + " -> " + e.className() + "#" + e.member());
            }
        }
        if (!strangers.isEmpty()) {
            fail("under the swap main's parser Java was reached by a caller PARSER_IDE_REACH.tsv does not list (the"
                    + " only product callers out of scope are com.legend.ide's listed classes: ruling 64):"
                    + strangers);
        }
        Set<String> unlisted = new TreeSet<>(entered);
        unlisted.removeAll(listed);
        Set<String> unreached = new TreeSet<>(listed);
        unreached.removeAll(entered);
        assertEquals("", String.join("\n", unlisted), "com.legend.ide entered members of main's parser layer that"
                + " PARSER_IDE_REACH.tsv does not list (`enter` rows): a new path of the package into main's Java");
        assertEquals("", String.join("\n", unreached), "PARSER_IDE_REACH.tsv lists these entries (`enter` rows) and"
                + " this run did not make them: take the rows out (and regenerate the tables)");
        System.out.println("ParserReachGuardTest: com.legend.ide (out of scope: ide, server stage) reached "
                + ide.size() + " classes of main's layer beyond the shared ones from " + callers.size()
                + " listed classes, " + entered.size() + " members entered directly: exactly the list");
    }
}
