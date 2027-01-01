// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.rcorpus;

import com.legend.Compiler;
import com.legend.parser.GrammarLevel;
import com.legend.test.PureTests;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The families of legend-engine's own Pure tests that the relational corpus does not hold, through lite, on DuckDB:
 * <pre>
 *   PureFamilies OUT.tsv semi-structured | mapping-feature | model-to-model graph-fetch
 * </pre>
 * {@code OUT.tsv} has a line a test: its family, its name, {@code pass}, {@code fail}, {@code skipped} or {@code notrun},
 * the reason, and what legend-engine does ({@code same} where upstream states an answer). Every test upstream runs has a line, one in a file lite does not parse too. No verdict fails the run:
 * {@code scripts/corpus/pure_tests.py} makes them rows.
 */
public final class PureFamilies {

    private static final String SEMI_STRUCTURED = "semi-structured";
    private static final String MAPPING_FEATURE = "mapping-feature";
    /** The families that are the corpus's tests in other folders. The model-to-model tests come first: a file belongs to
     *  the first family whose folder holds it. */
    private static final Map<String, Path> FOLDERS = folders();
    /** A test function's stereotypes and name, in a file's text without its Strings. */
    private static final Pattern TEST = Pattern.compile("\\bfunction\\s*<<([^>]*\\btest\\.Test\\b[^>]*)>>\\s*"
            + "(?:\\{[^{}]*\\}\\s*)?([\\w:]+)\\s*\\(");

    private PureFamilies() {
    }

    private static Map<String, Path> folders() {
        Map<String, Path> out = new LinkedHashMap<>();
        out.put("model-to-model", Corpus.M2M_TESTS);
        out.put("graph-fetch", Corpus.CORE_PURE.resolve("pure/graphFetch/tests"));
        return out;
    }

    public static void main(String[] args) throws IOException {
        List<String> asked = List.of(args).subList(1, args.length);
        List<String> lines = new ArrayList<>();
        if (asked.equals(List.of(SEMI_STRUCTURED))) {
            for (SemiStructuredTests.Outcome o : SemiStructuredTests.run()) {
                lines.add(line(SEMI_STRUCTURED, o.fqn(), o.status(), o.reason()));
            }
        } else if (asked.equals(List.of(MAPPING_FEATURE))) {
            for (MappingFeatureTests.Outcome o : MappingFeatureTests.run()) {
                lines.add(line(MAPPING_FEATURE, o.name(), o.status(), o.reason(), o.engine()));
            }
        } else if (asked.equals(List.copyOf(FOLDERS.keySet()))) {
            lines.addAll(corpusFamilies());
        } else {
            throw new IllegalArgumentException("the families of one run: " + SEMI_STRUCTURED + ", "
                    + MAPPING_FEATURE + ", or " + FOLDERS.keySet()
                    + "; asked " + asked);
        }
        Files.write(com.legend.testing.Programs.argument(args[0]), lines);
        System.out.println("[pure_families] " + lines.size() + " tests in " + args[0]);
        System.exit(0);
    }

    /** {@code text} without its Strings and comments: neither declares a test, whatever it holds. Read by a loop, for a
     *  pattern's match of a String is as deep as the String is long. One that is not closed is kept. */
    static String code(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            int end = -1;
            if (c == '\'') {
                int j = i + 1;
                while (j < n && text.charAt(j) != '\'') {
                    j += text.charAt(j) == '\\' ? 2 : 1;
                }
                end = j < n ? j + 1 : -1;
            } else if (c == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
                int close = text.indexOf("*/", i + 2);
                end = close < 0 ? -1 : close + 2;
            } else if (c == '/' && i + 1 < n && text.charAt(i + 1) == '/') {
                int line = text.indexOf('\n', i);
                end = line < 0 ? n : line;
            }
            if (end < 0) {
                out.append(c);
                i++;
            } else {
                i = end;
            }
        }
        return out.toString();
    }

    private static List<String> corpusFamilies() throws IOException {
        Map<String, String> familyOf = new LinkedHashMap<>();
        Map<String, String> unparsed = new LinkedHashMap<>();
        for (var family : FOLDERS.entrySet()) {
            for (Path f : MinimalCorpus.pureFiles(family.getValue())) {
                String text = Files.readString(f);
                List<String> walls = new ArrayList<>();
                Compiler.parseSources(List.of(new Compiler.ModelSource(f.getFileName().toString(), text)),
                        (name, err) -> walls.add(err), GrammarLevel.LEGEND_PLATFORM);
                Matcher m = TEST.matcher(code(text));
                while (m.find()) {
                    if (!m.group(1).contains("ToFix") && !m.group(1).contains("ExcludeAlloy")) {
                        familyOf.put(m.group(2), family.getKey());
                        if (!walls.isEmpty()) {
                            unparsed.put(m.group(2), f.getFileName() + " does not parse: " + walls.get(0));
                        }
                    }
                }
            }
        }
        MinimalCorpus corpus = new MinimalCorpus(List.copyOf(FOLDERS.values()));
        List<String> lines = new ArrayList<>();
        Set<String> run = new java.util.HashSet<>();
        for (PureTests.TestCase t : corpus.tests()) {
            String family = java.util.Objects.requireNonNull(familyOf.get(t.fqn()), t.fqn() + ": in no family's files");
            MinimalCorpus.Result r = corpus.run(t);
            run.add(t.fqn());
            lines.add(line(family, t.fqn(), r.status().name(), r.pass() ? "" : r.reason()));
        }
        corpus.endSession();
        for (var t : familyOf.entrySet()) {
            if (!run.contains(t.getKey())) {
                lines.add(line(t.getValue(), t.getKey(), "NOTRUN", java.util.Objects.requireNonNull(
                        unparsed.get(t.getKey()), t.getKey() + ": in a file that parses, and not discovered")));
            }
        }
        return lines;
    }

    private static String line(String family, String test, String status, String reason) {
        return line(family, test, status, reason, "same");
    }

    private static String line(String family, String test, String status, String reason, String engine) {
        return String.join("\t", family, test, status.toLowerCase(java.util.Locale.ROOT),
                reason.replaceAll("\\s+", " ").strip(), engine);
    }
}
