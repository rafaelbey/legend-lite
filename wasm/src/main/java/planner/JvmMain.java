package planner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The JVM half of a differential: runs the tab's own exports' composition (lite API v1: a text query's
 * {@code queryParseOrError}, then {@code queryPlanOrError}, each {@code Folded.of} of the {@link Boundary} member), over a query
 * list and writes the answers for the WASM half to compare against. Same source,
 * same inputs — only the backend differs. A BUILD ACTION (wasm/BUILD.bazel,
 * jvm_answers): the answers are a function of the planner's source and the
 * queries, so Bazel caches them and re-plans only when either changes.
 *
 * <p>Usage: {@code JvmMain <model-file> <queries-tsv> <runtime> <out-file> [json]}. Each
 * TSV line is {@code name<TAB>query}: Pure text, or with {@code json} the lambda's
 * protocol JSON ({@code queryPlanOrError} alone, over {@link Boundary#queryPlan}). Or {@code JvmMain commands
 * <model-file> <commands-tsv> <out-file>}, each line's rest a {@code deployment/plan} request but its model
 * ({@code deploymentPlanOrError}); or {@code JvmMain files <files-tsv> <out-file>}, each line's rest a file's name and
 * format and, after another tab, the file's text as JSON ({@code fileLinesOrError}). The output is one block per line,
 * {@code <<<name>>>\n<answer>\n<<<END>>>\n}, in the TSV's order.
 *
 * <p>It does not time anything. A build action shares its machine with every
 * other action Bazel is running, so a latency measured here would be noise
 * presented as a number; {@code startup.mjs} measures the module, by hand, on an
 * idle machine.
 */
public final class JvmMain {

    private JvmMain() {
    }

    public static void main(String[] args) throws IOException {
        if ("commands".equals(args[0])) {
            String model = Files.readString(Path.of(args[1]), StandardCharsets.UTF_8);
            answer(args[2], args[3], command -> command(model, command));
            return;
        }
        if ("files".equals(args[0])) {
            answer(args[1], args[2], JvmMain::file);
            return;
        }
        String model = Files.readString(Path.of(args[0]), StandardCharsets.UTF_8);
        String runtime = args[2];
        boolean json = args.length > 4 && "json".equals(args[4]);
        answer(args[1], args[3], query -> json ? planned(model, query, runtime) : parsedThenPlanned(model, query, runtime));
    }

    /** Each line of the TSV {@code lines} answered by {@code answer}, one block a line in {@code file}. */
    private static void answer(String lines, String file, java.util.function.UnaryOperator<String> answer)
            throws IOException {
        StringBuilder out = new StringBuilder();
        for (String line : Files.readAllLines(Path.of(lines), StandardCharsets.UTF_8)) {
            if (line.isEmpty()) {
                continue;
            }
            // The TSV escapes nothing but the separator itself, so a name never
            // contains a tab and the rest of the line is what is asked.
            int tab = line.indexOf('\t');
            out.append("<<<").append(line, 0, tab).append(">>>\n").append(answer.apply(line.substring(tab + 1)))
                    .append('\n').append("<<<END>>>\n");
        }
        Files.writeString(Path.of(file), out.toString(), StandardCharsets.UTF_8);
    }

    /** {@code deploymentPlanOrError} of {@code request}, the operation's but its model. */
    static String command(String model, String request) {
        return Folded.of(() -> Boundary.deploymentPlan("{\"model\":" + com.legend.json.Json.toCompact(model) + ","
                + request.substring(1)));
    }

    /** {@code fileLinesOrError} of a file's name and format, and its text. */
    static String file(String asked) {
        int tab = asked.indexOf('\t');
        byte[] bytes = com.legend.json.Json.parseObject("{\"text\":" + asked.substring(tab + 1) + "}").getString("text")
                .getBytes(StandardCharsets.UTF_8);
        return Folded.of(() -> Boundary.fileLines(asked.substring(0, tab), new java.io.ByteArrayInputStream(bytes)));
    }

    /** {@code queryPlanOrError} of a query's tree. */
    static String planned(String model, String queryJson, String runtime) {
        return Folded.of(() -> Boundary.queryPlan("{\"model\":" + com.legend.json.Json.toCompact(model) + ",\"query\":"
                + queryJson + ",\"runtime\":" + com.legend.json.Json.toCompact(runtime) + "}"));
    }

    /** A text query as the tab composes it: {@code queryParseOrError}, then -- parsed -- {@code queryPlanOrError} of its
     *  tree; a refusal of either its answer. */
    static String parsedThenPlanned(String model, String text, String runtime) {
        String parsed = Folded.of(() -> Boundary.queryParse("{\"text\":" + com.legend.json.Json.toCompact(text) + "}"));
        if (!parsed.startsWith("OK\n")) {
            return parsed;
        }
        return planned(model, com.legend.json.Json.toCompact(com.legend.json.Json.parseObject(
                parsed.substring("OK\n".length())).get("query")), runtime);
    }
}
