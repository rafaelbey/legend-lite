// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compat;

import com.legend.Compiler;
import com.legend.TypedQuery;
import com.legend.compiler.spec.edition.Edition;
import com.legend.testplan.TypedFactsLine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The typer's differential at the doors' editions (the owner's ruling 55, 2026-12-09; the typer slice's stage 1d, 1b):
 * its entry hands the doors' own admits, legend-engine's then legend-pure's, and the run that asks every ask again in
 * those editions writes lite's answers exactly as the test runner's lite-only entry writes them.
 */
class TypedEditionsLineTest {

    private static final String MODEL = "Class t::P\n{\n  name: String[1];\n  age: Integer[0..1];\n}\n";

    /** A query legend-engine's edition writes differently: its toOne is the database's (EngineEditionRows, #159). */
    private static final String QUERY = "|t::P.all()->map(p|$p.age->toOne())";

    @Test
    void theAdmitsAreTheDoorsInTheirOrder() {
        Map<Edition, UnaryOperator<TypedQuery>> admits = TypedEditionsLine.admits();
        assertEquals(List.of(Edition.ENGINE, Edition.PURE), List.copyOf(admits.keySet()));
        TypedQuery query = Compiler.query(Compiler.compileModel(MODEL), QUERY);
        admits.forEach((edition, admit) -> assertEquals(edition, admit.apply(query).specs().edition(),
                "the " + edition + " door's admit types the query in its own edition"));
    }

    @Test
    void theEditionsAsksLeaveLitesAnswersAsTheyAre(@TempDir Path dir) throws Exception {
        Path questions = dir.resolve("questions.jsonl");
        Files.writeString(questions, "{\"sha\":\"m1\",\"text\":" + json(MODEL) + ",\"asks\":[[\"pmcd\",\"LEGEND_LITE\"]],"
                + "\"queries\":[" + json(QUERY) + "]}\n", StandardCharsets.UTF_8);
        Path hits = Files.writeString(dir.resolve("hits.tsv"), "", StandardCharsets.UTF_8);
        String[] lite = {"answers", dir.resolve("lite").toString(), questions.toString(), hits.toString()};
        String[] both = {"answers", dir.resolve("both").toString(), questions.toString(), hits.toString()};
        TypedFactsLine.main(lite);
        TypedEditionsLine.main(both);
        for (String kind : List.of("models", "queries")) {
            List<String> liteLines = lines(dir.resolve("lite." + kind + ".tsv"));
            assertEquals(1, liteLines.size(), kind);
            assertEquals(liteLines, lines(dir.resolve("both." + kind + ".tsv")),
                    "lite's " + kind + " answers are the same whether or not the editions are asked too");
            String[] l = liteLines.get(0).split("\t");
            List<String> editions = lines(dir.resolve("both." + kind + ".editions.tsv"));
            assertEquals(2, editions.size(), kind + ": one line per edition");
            for (int i = 0; i < 2; i++) {
                String[] e = editions.get(i).split("\t");
                assertEquals(5, e.length, kind + ": the key, the edition and the hash");
                assertEquals(List.of(l[0], l[1], l[2]), List.of(e[0], e[1], e[2]), kind + ": lite's key");
                assertEquals(List.of("ENGINE", "PURE").get(i), e[3]);
            }
        }
        // the query's ENGINE answer is its own: legend-engine's toOne is the database's
        String liteHash = lines(dir.resolve("lite.queries.tsv")).get(0).split("\t")[3];
        assertNotEquals(liteHash, lines(dir.resolve("both.queries.editions.tsv")).get(0).split("\t")[4]);
    }

    private static List<String> lines(Path p) throws Exception {
        return Files.readAllLines(p, StandardCharsets.UTF_8);
    }

    private static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}
