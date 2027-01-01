// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.generators;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GENERATES engine-handlers.tsv — THE ENGINE SURFACE BY BARE NAME, from the
 * pinned engine's own registry alone (untangle step 4b; the build rebuild's
 * Phase 2). Legend-engine resolves a query's function by its bare name against
 * its handler registry FIRST, and only then through the import group
 * ({@code CompileContext.resolveFunctionBuilder}); every handler entry names the
 * exact signature ids it stands for ({@code h("<id>", "<name>", ...)}). That
 * registry is {@code Handlers.java}'s map and, added to it when the compiler
 * loads, the entries every compiler extension on legend-engine's classpath
 * registers ({@code getExtraFunctionExpressionBuilderRegistrationInfoCollectors},
 * {@code getExtraFunctionHandlerRegistrationInfoCollectors}: the relational
 * extension's {@code columnValueDifference}, the external format's
 * {@code internalize}, ...). This table is that registry, verbatim from the
 * pinned text: each bare name with its ids and the file that registers each,
 * names sorted, ids in the registry's order (Handlers.java's, then each
 * extension's in the order given).
 *
 * <p>It reads those files and nothing of ours, so only an upgrade moves it.
 * {@code EngineHandlers} joins it with the platform's declarations when it loads
 * (an id's FQN, or none) and appends the platform's own surface.
 *
 * <p>Columns: {@code name \t id \t source} (the source: {@code Handlers}, or the
 * extension's class name).
 */
public final class EngineHandlersGenerator {

    private EngineHandlersGenerator() {
    }

    /** {@code h("<id>", "<name>"} inside a group, or a direct {@code register("<id>", "<name>", ...)}: the two entry forms. */
    private static final Pattern ENTRY = Pattern.compile("\\b(?:h|register)\\(\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]+)\"");

    /** The source column of Handlers.java's own entries. */
    public static final String CORE = "Handlers";

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "usage: EngineHandlersGenerator <Handlers.java> [<extension>.java ...] <output>");
        }
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put(CORE, Files.readString(Path.of(args[0]), StandardCharsets.UTF_8));
        for (int i = 1; i < args.length - 1; i++) {
            String file = Path.of(args[i]).getFileName().toString();
            if (!file.endsWith(".java")) {
                throw new IllegalArgumentException("an extension is a .java file: " + args[i]);
            }
            sources.put(file.substring(0, file.length() - ".java".length()),
                    Files.readString(Path.of(args[i]), StandardCharsets.UTF_8));
        }
        String text = generate(sources);
        Files.writeString(Path.of(args[args.length - 1]), text, StandardCharsets.UTF_8);
        System.out.println("[engine-handlers] generated " + (text.split("\n").length - 2) + " rows");
    }

    /** The engine's (name, id) pairs of one file, in the registry's order, deduplicated; a file with none is an
     *  upstream that moved its entries, and throws. */
    public static Map<String, List<String>> entries(String java) {
        Map<String, List<String>> byName = new LinkedHashMap<>();
        Matcher m = ENTRY.matcher(java);
        while (m.find()) {
            List<String> ids = byName.computeIfAbsent(m.group(2), k -> new ArrayList<>());
            if (!ids.contains(m.group(1))) {
                ids.add(m.group(1));
            }
        }
        if (byName.isEmpty()) {
            throw new IllegalStateException("a registry file carries no h(\"id\", \"name\") entries — upstream moved them");
        }
        return byName;
    }

    /** The table of {@code sources} (a source's name to its text, Handlers.java's first): per name, sorted, each
     *  source's ids in the given order, an id a name already has from an earlier source not repeated. */
    static String generate(Map<String, String> sources) {
        Map<String, Map<String, String>> byName = new TreeMap<>();
        sources.forEach((source, java) -> entries(java).forEach((name, ids) -> {
            Map<String, String> at = byName.computeIfAbsent(name, k -> new LinkedHashMap<>());
            ids.forEach(id -> at.putIfAbsent(id, source));
        }));
        StringBuilder sb = new StringBuilder();
        sb.append("# engine-handlers.tsv — THE ENGINE SURFACE BY BARE NAME: legend-engine's handler registry")
          .append(" (pinned): Handlers.java's and its compiler extensions', each bare name with the signature ids it")
          .append(" stands for and the file that registers each, in the registry's order. Upstream only:")
          .append(" EngineHandlers joins it with the platform's declarations when it loads. Generated by")
          .append(" EngineHandlersGenerator; regenerate: bazel run //:update_generated.\n");
        sb.append("name\tid\tsource\n");
        byName.forEach((name, ids) -> ids.forEach((id, source) ->
                sb.append(name).append('\t').append(id).append('\t').append(source).append('\n')));
        return sb.toString();
    }
}
