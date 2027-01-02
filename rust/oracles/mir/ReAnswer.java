// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.executionplan.SeamMirJson;
import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSource;
import com.legend.sql.dialect.CatalogModel;
import com.legend.sql.dialect.CatalogType;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * STAGE E (the merge of main at 5947f98e7b, part E3, 2026-12-20: the stage E inputs helper's ReAnswerE.java of
 * 2026-12-16, committed here as the re-freeze's program, its logic the helper's byte for byte; the helper's text): the port
 * head's rust/oracles/mir/ReAnswer.java at cf6b8993d8 (stage D's ReAnswerD, committed at D3) run on main at 5947f98e7b
 * (the inputs helper's MAINE JARS SNAPSHOT: main's jars, the merged head's MirJson.java: jars/head.txt). Its one change:
 * NO RE-KEY. Every frozen configuration at cf6b8993d8 is null (the product's class, made without arguments) or an H2
 * settings list ({@code new H2(List<Setting>)}); a {@code {"style":...}} configuration (none is left, ruling 54) is
 * LISTED like any configuration main has no class of, and the parallel .rekeyed.keys output is gone. Stage D's text
 * follows, unchanged.
 *
 * STAGE D (the merge of main at 2a35b99442, the owner's ruling 54; part D3, 2026-12-08): the stage D inputs helper's
 * ReAnswerD.java (2026-12-08), the port head's ReAnswer.java at 6656ce87ac (stage C's) adapted to main at 2a35b99442,
 * committed here as the re-freeze's program (its logic the helper's, byte for byte). Its changes, by the stage's
 * contract between its helpers (port-scratch/mergeD/helpers/COMMON.md):
 * (1) THE CONFIGURATIONS, RE-KEYED: {@code null} is the product's class ({@code com.legend.sql.dialect.<D>}, made
 *     without arguments); a frozen {@code {"style":"upstream"}} line of H2 is answered and written with the settings
 *     configuration {@code {"settings":[["MODE","LEGACY"],["DEFAULT_NULL_ORDERING","HIGH"]]}} (main's engine connection
 *     data, {@code edge.PureText.ENGINE_CONNECTION_DATA}, made into {@code new H2(List<Setting>)} as main's
 *     {@code Databases.dialect(H2, settings)} makes it; the text is built from that data at start and must equal
 *     COMMON's byte for byte, else the run STOPS), of every other dialect with {@code null}; a frozen
 *     {@code {"style":"harness"}} line with {@code null}; a {@code {"settings":[[name, value], ...]}} line of H2 (the
 *     suite's) with its own list; any other configuration (an {@code engineScanOrder} one) is LISTED (no class of main's).
 *     The ORIGINAL key of each re-keyed line goes to the parallel OUTPREFIX.rekeyed.keys ({"at": IN's line, "out":
 *     OUT's line, "dialect", "op", "config": the frozen one, "rekeyed": the new one}); the answered line's format is
 *     the dumps' line format unchanged.
 * (2) op {@code raw} LISTED, never answered (main deleted {@code SqlDialect.raw}, #153 {@code 85546560c6}; the mir
 *     re-freeze deletes those lines): counted per dialect and frozen configuration. The harness's second answer of the
 *     upstream raw lines (stage C's OUTPREFIX.harness.jsonl) is gone with it.
 * (3) main's API at 2a35b99442: no {@code raw}; the {@code facts} text kept in the head's three-part form (the Rust
 *     differential's {@code facts_text}; {@code finestTimestampDigits}, main's new member, is not in it: op finestTimestampDigits, (3b), asks
 *     it per dialect and configuration); createSchema's {@code ifNotExists} read and written in COMMON's form by the
 *     snapshot's MirJson; the script, createSchema/dropSchema hooks answered as main's Java answers them.
 * (3b) op {@code finestTimestampDigits} (new here, no frozen line holds it): main's new member asked as a fact, its
 *     input {@code {}}, its answer the number ({@code {"ok":9}}); the suite's probe records each dialect's call.
 * (4) an answer naming a {@code java.lang.} exception class (a JDK crash, not a refusal) is counted per file.
 * Everything else is the head's ReAnswer.java: the constructed lines, {@code --seam}, the fixed-point check, the
 * moved answers (OUTPREFIX.moved.jsonl: the frozen answer under the frozen key against main's under the new one).
 *
 * <p>Run on main's built jars with the build's JDK (stage D: a throwaway checkout of main at 2a35b99442, the merged
 * head's MirJson.java with the ifNotExists form in place, its library targets built, their runtime jars snapshot with
 * {@code //core:execution_plan} first), one JVM per frozen file, each file whole and un-split:
 * <pre>
 *   $(bazel info output_base)/external/rules_java++toolchains+remotejdk25_&lt;os&gt;_&lt;arch&gt;/bin/java -Xss1g -Xmx12g \
 *     -cp &lt;execution_plan's jar, then main's other jars&gt; rust/oracles/mir/ReAnswer.java [--seam] IN OUTPREFIX
 * </pre>
 * (OUTPREFIX.jsonl, .rekeyed.keys, .unreadable.jsonl, .listed.jsonl, .moved.jsonl, .counts.txt, .counts.tsv).
 */
public final class ReAnswer {

    private ReAnswer() {
    }

    private static final Json.Config DEEP = new Json.Config(1 << 20);
    static final String UPSTREAM = "{\"style\":\"upstream\"}";
    static final String HARNESS = "{\"style\":\"harness\"}";
    /** COMMON's text of legend-engine's H2 settings configuration (checked against main's data at start). */
    static final String ENGINE_SETTINGS = "{\"settings\":[[\"MODE\",\"LEGACY\"],[\"DEFAULT_NULL_ORDERING\",\"HIGH\"]]}";
    static final String PRODUCT_SETTINGS_TEXT = "{\"settings\":[[\"MODE\",\"REGULAR\"],[\"DEFAULT_NULL_ORDERING\",\"LOW\"]]}";
    static final String CONSTRUCTED = "(constructed)";
    static final String RAW_WHY = "op raw: main deleted SqlDialect.raw (#153, 85546560c6); the mir re-freeze deletes the line";

    /** The ops whose input is MIR (or a payload holding MIR), read and written again. */
    static final Set<String> QUERY_OPS = Set.of("query.render", "query.renderInline", "query.renderStatement",
            "query.renderAlone", "sharedRelationsInPlace", "passed");

    /** Every op answered here (raw: listed before this set is asked). */
    static final Set<String> OPS = Set.of("query.render", "query.renderInline", "query.renderStatement",
            "query.renderAlone", "ddl.render",
            "dml.render", "dml.renderStatement", "csvLoad", "deliver", "sharedRelationsInPlace", "physicalName",
            "storedName", "insertColumnName", "wireTypeName", "typingWireName", "deliversOwn", "script",
            "catalogType", "catalogColumnsQuery", "bareNameReaches", "copySelectList", "host.openDatabase",
            "host.useDatabase", "host.closeDatabase", "readsStored", "tableName", "passed", "facts",
            "finestTimestampDigits");

    // ---- counts
    static final Map<String, Integer> COUNTS = new TreeMap<>();
    static final Map<String, Integer> UNREADABLE = new TreeMap<>();
    static final Map<String, Integer> LISTED = new TreeMap<>();
    static final Map<String, int[]> PER = new TreeMap<>();
    /** counts.tsv: dialect TAB frozen config TAB new config TAB op TAB category -> n */
    static final Map<String, Integer> TSV = new TreeMap<>();

    static void count(Map<String, Integer> m, String k) {
        m.merge(k, 1, Integer::sum);
    }

    static void tsv(String dialect, String config, String newConfig, String op, String category) {
        count(TSV, dialect + '\t' + config + '\t' + newConfig + '\t' + op + '\t' + category);
    }

    /** {@code --seam}: every query, source and DML read and written in the dialect seam's form (the class doc). */
    static boolean SEAM;

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--seam")) {
            SEAM = true;
            args = java.util.Arrays.copyOfRange(args, 1, args.length);
        }
        String engine = engineSettingsText();
        if (!engine.equals(ENGINE_SETTINGS)) {
            System.err.println("STOP: main's ENGINE_CONNECTION_DATA settings read " + engine + ", not COMMON's " + ENGINE_SETTINGS);
            System.exit(3);
        }
        Path in = Path.of(args[0]);
        String out = args[1];
        Map<String, Boolean> keys = new java.util.HashMap<>();
        long started = System.nanoTime();
        try (BufferedReader r = Files.newBufferedReader(in, StandardCharsets.UTF_8);
             BufferedWriter w = Files.newBufferedWriter(Path.of(out + ".jsonl"), StandardCharsets.UTF_8);
             BufferedWriter unreadable = Files.newBufferedWriter(Path.of(out + ".unreadable.jsonl"), StandardCharsets.UTF_8);
             BufferedWriter listed = Files.newBufferedWriter(Path.of(out + ".listed.jsonl"), StandardCharsets.UTF_8);
             BufferedWriter moved = Files.newBufferedWriter(Path.of(out + ".moved.jsonl"), StandardCharsets.UTF_8)) {
            int n = 0;
            int outLine = 0;
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                if (line.isBlank()) {
                    continue;
                }
                n++;
                count(COUNTS, "lines");
                Json.Obj o = (Json.Obj) Json.parse(line, DEEP);
                String dialect = o.getString("dialect");
                String op = o.getString("op");
                Json.Node configNode = o.getOr("config", Json.Null.INSTANCE);
                String config = Json.toCompact(configNode);
                Json.Node mir = o.get("mir");
                if (dialect.equals(CONSTRUCTED)) {
                    if (constructed(n, line, o, op, mir, w, unreadable)) {
                        outLine++;
                    }
                    tsv(dialect, "-", "-", op, "constructed");
                    continue;
                }
                if (op.equals("raw")) {
                    count(LISTED, "raw " + dialect + " " + config);
                    count(COUNTS, "listed");
                    count(COUNTS, "listed: raw");
                    tsv(dialect, config, "-", op, "listed raw");
                    listed.write("{\"at\":" + n + ",\"reason\":" + quote(RAW_WHY) + ",\"line\":" + line + "}\n");
                    continue;
                }
                String why = listedWhy(dialect, config, op);
                if (why != null) {
                    count(LISTED, why);
                    count(COUNTS, "listed");
                    count(COUNTS, "listed: other");
                    tsv(dialect, config, "-", op, "listed other");
                    listed.write("{\"at\":" + n + ",\"reason\":" + quote(why) + ",\"line\":" + line + "}\n");
                    continue;
                }
                String newConfig = rekey(dialect, config);
                String rekeyKind = newConfig.equals(config) ? null : rekeyKind(dialect, config);
                String text;
                String kind;
                try {
                    text = written(op, mir);
                    kind = kindOf(op, mir);
                } catch (RuntimeException | StackOverflowError e) {
                    String reason = e.getClass().getSimpleName() + ": " + firstLine(e.getMessage());
                    count(UNREADABLE, reason.replaceAll("\\d+", "N"));
                    count(COUNTS, "unreadable");
                    tsv(dialect, config, newConfig, op, "unreadable: " + reason.replaceAll("\\d+", "N"));
                    unreadable.write("{\"at\":" + n + ",\"reason\":" + quote(reason) + ",\"line\":" + line + "}\n");
                    continue;
                }
                // the re-written text is a fixed point of main's MirJson
                Json.Node again = Json.parse(text, DEEP);
                String twice = written(op, again);
                if (!twice.equals(text)) {
                    count(COUNTS, "NOT A FIXED POINT");
                    System.err.println("line " + n + " " + op + ": main's MirJson writes its own text back otherwise");
                }
                String rawMir = line.substring(line.indexOf(",\"mir\":") + 7, line.lastIndexOf(",\"answer\":"));
                count(COUNTS, text.equals(rawMir) ? "input same text" : "input re-written");
                if (!kind.equals(o.getString("kind")) && !o.getString("kind").equals("?")) {
                    count(COUNTS, "kind changed " + o.getString("kind") + " -> " + kind);
                }
                Boolean holder = keys.putIfAbsent(dialect + '\u0000' + newConfig + '\u0000' + op + '\u0000' + text,
                        rekeyKind != null);
                if (holder != null) {
                    count(COUNTS, rekeyKind != null || holder
                            ? "duplicate key made by re-keying (this line or the earlier one holding its key re-keyed; kept, line for line)"
                            : "duplicate key after re-writing (kept, line for line)");
                }
                String answer;
                try {
                    answer = answer(dialect, newConfig, op, again);
                } catch (Throwable t) {
                    // an Error from a dialect (not the probes' RuntimeException refusal): listed, never an answer
                    String reason = "the answer threw " + t;
                    count(LISTED, "answer threw " + t.getClass().getSimpleName());
                    count(COUNTS, "listed");
                    count(COUNTS, "listed: other");
                    tsv(dialect, config, newConfig, op, "listed other");
                    listed.write("{\"at\":" + n + ",\"reason\":" + quote(reason) + ",\"line\":" + line + "}\n");
                    continue;
                }
                int[] t = PER.computeIfAbsent(dialect + " " + newConfig + " " + op, k -> new int[3]);
                t[0]++;
                if (answer.startsWith("{\"throws\":")) {
                    t[1]++;
                    count(COUNTS, "answered: refused");
                    boolean jdk = answer.startsWith("{\"throws\":\"java.lang.");
                    if (jdk) {
                        count(COUNTS, "answered: a JDK crash (java.lang.*)");
                    }
                    tsv(dialect, config, newConfig, op, jdk ? "refused (java.lang)" : "refused");
                } else {
                    count(COUNTS, "answered: ok");
                    tsv(dialect, config, newConfig, op, "ok");
                }
                if (rekeyKind != null) {
                    count(COUNTS, "re-keyed: " + rekeyKind);
                }
                Json.Node old = o.getOr("answer", Json.Null.INSTANCE);
                if (old instanceof Json.Obj oldObj && oldObj.getOr("pending", null) == null) {
                    boolean same = Json.parse(answer, DEEP).equals(withSites(old));
                    if (same) {
                        t[2]++;
                    }
                    count(COUNTS, same ? "answer as frozen (a statement of no sites read as sites [])" : "answer moved");
                    if (!same) {
                        tsv(dialect, config, newConfig, op, "moved");
                        moved.write("{\"at\":" + n + ",\"dialect\":" + quote(dialect) + ",\"config\":" + config
                                + ",\"rekeyed\":" + newConfig + ",\"op\":" + quote(op) + ",\"old\":" + Json.toCompact(old)
                                + ",\"new\":" + answer + "}\n");
                    }
                }
                w.write("{\"dialect\":" + quote(dialect) + ",\"config\":" + newConfig + ",\"fresh\":true,\"op\":"
                        + quote(op) + ",\"kind\":" + quote(kind) + ",\"mir\":" + text + ",\"answer\":" + answer + "}\n");
                outLine++;
            }
        }
        StringBuilder s = new StringBuilder();
        s.append("== ").append(in.getFileName()).append(" (").append((System.nanoTime() - started) / 1_000_000_000L)
                .append(" s, java ").append(Runtime.version()).append(")\n");
        COUNTS.forEach((k, v) -> s.append("  ").append(v).append("  ").append(k).append('\n'));
        UNREADABLE.forEach((k, v) -> s.append("  unreadable ").append(v).append("  ").append(k).append('\n'));
        LISTED.forEach((k, v) -> s.append("  listed ").append(v).append("  ").append(k).append('\n'));
        PER.forEach((k, v) -> s.append("  answered ").append(v[0]).append(" refused ").append(v[1])
                .append(" as-frozen ").append(v[2]).append("  ").append(k).append('\n'));
        Files.writeString(Path.of(out + ".counts.txt"), s.toString(), StandardCharsets.UTF_8);
        StringBuilder ts = new StringBuilder("dialect\tconfig\trekeyed\top\tcategory\tlines\n");
        TSV.forEach((k, v) -> ts.append(k).append('\t').append(v).append('\n'));
        Files.writeString(Path.of(out + ".counts.tsv"), ts.toString(), StandardCharsets.UTF_8);
        System.out.print(s);
    }

    /** legend-engine's H2 settings as COMMON's configuration text, built from main's data
     *  ({@code Databases.settings(PureText.ENGINE_CONNECTION_DATA.sessionSettings())}). */
    static String engineSettingsText() {
        return settingsText(com.legend.database.Databases.settings(
                com.legend.edge.PureText.ENGINE_CONNECTION_DATA.sessionSettings()));
    }

    static String settingsText(List<SqlDialect.Setting> settings) {
        StringBuilder b = new StringBuilder("{\"settings\":[");
        for (int i = 0; i < settings.size(); i++) {
            b.append(i > 0 ? "," : "").append('[').append(quote(settings.get(i).name())).append(',')
                    .append(quote(settings.get(i).value())).append(']');
        }
        return b.append("]}").toString();
    }

    /** A settings configuration's list ({@code {"settings":[[name, value], ...]}}; any other key refused by name). */
    static List<SqlDialect.Setting> settingsOf(String config) {
        Json.Obj o = (Json.Obj) Json.parse(config, DEEP);
        for (String k : o.fields().keySet()) {
            if (!k.equals("settings")) {
                throw new IllegalStateException("a configuration's key " + k + ": only settings");
            }
        }
        List<SqlDialect.Setting> out = new ArrayList<>();
        for (Json.Node n : ((Json.Arr) o.get("settings")).items()) {
            List<Json.Node> pair = ((Json.Arr) n).items();
            if (pair.size() != 2) {
                throw new IllegalStateException("a setting is [name, value]: " + Json.toCompact(n));
            }
            out.add(new SqlDialect.Setting(((Json.Str) pair.get(0)).value(), ((Json.Str) pair.get(1)).value()));
        }
        return out;
    }

    /** COMMON's re-key: upstream H2 -> legend-engine's settings, upstream other -> null, harness -> null. */
    static String rekey(String dialect, String config) {
        // STAGE E: no re-key (a style configuration is listed by listedWhy before this is asked)
        return config;
    }

    static String rekeyKind(String dialect, String config) {
        if (config.equals(UPSTREAM)) {
            return dialect.equals("H2") ? "upstream -> settings (H2, legend-engine's)" : "upstream -> null";
        }
        return "harness -> null";
    }

    /** Why main has no Java to answer this line, or null (raw is listed before this is asked). */
    static String listedWhy(String dialect, String config, String op) {
        if (dialect.startsWith("EngineStyle")) {
            return "an engine-text dialect (" + dialect + "): EngineTextDialect and the EngineStyle classes are gone on main";
        }
        if (op.equals("fromEngineText") || op.startsWith("engine.")) {
            return "an engine-text op (" + op + "): gone on main with EngineTextDialect";
        }
        if (!OPS.contains(op)) {
            return "an op this program does not answer (" + op + ")";
        }
        if (config.contains("engineScanOrder")) {
            return "the corpus lanes' scan order (" + config + "): no class of main's (step 8's B9; register S446)";
        }
        if (config.startsWith("{\"settings\":")) {
            if (!dialect.equals("H2")) {
                return "a settings configuration of " + dialect + " (" + config + "): only main's H2 takes settings";
            }
            try {
                settingsOf(config);
            } catch (RuntimeException e) {
                return "a settings configuration main's H2 cannot take (" + config + "): " + e.getMessage();
            }
            return null;
        }
        if (!config.equals("null")) {
            return "a configuration main's dialects have no form of (" + config + ")";
        }
        if (dialectClass(dialect) == null) {
            return "no dialect class " + className(dialect) + " on main's jars";
        }
        return null;
    }

    static String className(String dialect) {
        return "com.legend.sql.dialect." + dialect;
    }

    static Class<?> dialectClass(String dialect) {
        try {
            Class<?> c = Class.forName(className(dialect));
            if (!SqlDialect.class.isAssignableFrom(c) || Modifier.isAbstract(c.getModifiers())) {
                return null;
            }
            return c;
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    private static String firstLine(String m) {
        String s = String.valueOf(m);
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    // ---- the input, as main's MirJson writes it

    /** The op's input as main's MirJson writes it back (a string op's input, and a side op's arguments, as written but
     *  for the MIR they hold). */
    static String written(String op, Json.Node mir) {
        if (QUERY_OPS.contains(op)) {
            return Json.toCompact(writeQuery(query(mir)));
        }
        return switch (op) {
            case "ddl.render" -> Json.toCompact(SeamMirJson.ddl(SeamMirJson.readDdl((Json.Obj) mir)));
            case "dml.render", "dml.renderStatement", "csvLoad" -> Json.toCompact(SEAM
                    ? SeamMirJson.dml(SeamMirJson.readDml((Json.Obj) mir)) : SeamMirJson.dml(SeamMirJson.readDml((Json.Obj) mir)));
            case "deliver" -> payloadText(payload(mir));
            case "deliversOwn" -> {
                Json.Obj a = (Json.Obj) mir;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("label", MirJson.type(MirJson.readType(a.getObj("label"))));
                m.put("wire", a.getString("wire"));
                yield Json.toCompact(m);
            }
            case "readsStored" -> Json.toCompact(MirJson.columnType(MirJson.readColumnType((Json.Obj) mir)));
            default -> Json.toCompact(mir);
        };
    }

    /** The probes' kind: the input's simple class name ("Deliver" for a payload, "Args" for a side op's arguments). */
    static String kindOf(String op, Json.Node mir) {
        if (mir instanceof Json.Str) {
            return "String";
        }
        if (op.equals("facts") || op.equals("finestTimestampDigits")) {
            return op;
        }
        if (QUERY_OPS.contains(op)) {
            return query(mir).getClass().getSimpleName();
        }
        return switch (op) {
            case "ddl.render" -> SeamMirJson.readDdl((Json.Obj) mir).getClass().getSimpleName();
            case "dml.render", "dml.renderStatement", "csvLoad" -> SeamMirJson.readDml((Json.Obj) mir).getClass().getSimpleName();
            case "deliver" -> "Deliver";
            default -> "Args";
        };
    }

    // ---- the answer of a fresh dialect

    static String answer(String dialect, String config, String op, Json.Node mir) {
        try {
            SqlDialect d = fresh(dialect, config);
            return "{\"ok\":" + answerOf(d, op, mir) + "}";
        } catch (RuntimeException e) {
            return "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":" + quote(String.valueOf(e.getMessage()))
                    + "}";
        }
    }

    /** A FRESH dialect of main's class for (dialect, config): config null the product's class made without arguments;
     *  a settings config H2 made with that list ({@code new H2(List<Setting>)}, main's Databases.dialect(H2, settings)). */
    static SqlDialect fresh(String dialect, String config) {
        if (!config.equals("null")) {
            if (!dialect.equals("H2")) {
                throw new IllegalStateException("a settings configuration for " + dialect + ": only H2 takes settings");
            }
            return new com.legend.sql.dialect.H2(settingsOf(config));
        }
        Class<?> c = dialectClass(dialect);
        if (c == null) {
            throw new IllegalStateException("no dialect " + className(dialect));
        }
        try {
            return (SqlDialect) c.getDeclaredConstructor().newInstance();
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException re ? re : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("no fresh " + c.getName() + ": " + e, e);
        }
    }

    static String answerOf(SqlDialect d, String op, Json.Node mir) {
        return switch (op) {
            case "query.render" -> quote(d.render(query(mir)));
            case "query.renderInline" -> quote(d.renderInline(query(mir)));
            case "query.renderStatement" -> statement(d.renderStatement(query(mir)));
            // main's at e1ec68ff6f (stage R, T4): a query that is the whole of what a plan sends, asked of every
            // dialect (planner/PlanMaker.java:1543; only Snowflake overrides); the answer carries "alone" where the
            // statement goes alone
            case "query.renderAlone" -> statement(d.renderAlone(query(mir)));
            case "ddl.render" -> quote(d.render(SeamMirJson.readDdl((Json.Obj) mir)));
            case "dml.render" -> quote(d.render(SeamMirJson.readDml((Json.Obj) mir)));
            case "dml.renderStatement" -> statement(d.renderStatement(SeamMirJson.readDml((Json.Obj) mir)));
            case "deliver" -> quote(Json.toCompact(writeSource(d.deliver(payload(mir)))));
            case "csvLoad" -> quote(String.valueOf(d.csvLoad((SqlDml.LoadCsv) SeamMirJson.readDml((Json.Obj) mir))));
            case "passed" -> quote(Json.toCompact(writeQuery(com.legend.sql.dialect.PassedTrees.passed(d, query(mir)))));
            case "facts" -> quote(factsText(d));
            // main's new member (2a35b99442): a fact of the dialect, no input (the suite's probe records each call)
            case "finestTimestampDigits" -> String.valueOf(d.finestTimestampDigits());
            case "sharedRelationsInPlace" -> quote(Json.toCompact(writeQuery(
                    com.legend.sql.dialect.SharedRelationsInPlace.all().rewriteRoot(query(mir)))));
            default -> side(d, op, mir);
        };
    }

    /** The other ops that take an input, each answer the seam's JSON value (rust/lite-dialect/SEAM.md §3). */
    static String side(SqlDialect d, String op, Json.Node mir) {
        return switch (op) {
            case "physicalName" -> quote(d.physicalName(((Json.Str) mir).value()));
            case "storedName" -> quote(d.storedName(((Json.Obj) mir).getString("name"),
                    ((Json.Obj) mir).getBool("declaredQuoted")));
            case "insertColumnName" -> quote(d.insertColumnName(((Json.Obj) mir).getString("name"),
                    ((Json.Obj) mir).getBool("declaredQuoted")));
            case "wireTypeName" -> quote(d.wireTypeName(stringOrNull(mir)));
            case "typingWireName" -> {
                String t = d.typingWireName(stringOrNull(mir));
                yield t == null ? "null" : quote(t);
            }
            case "deliversOwn" -> String.valueOf(d.deliversOwn(MirJson.readType(((Json.Obj) mir).getObj("label")),
                    ((Json.Obj) mir).getString("wire")));
            case "script" -> quote(d.script(strings(mir)));
            case "catalogType" -> {
                Json.Obj c = (Json.Obj) mir;
                CatalogType t = d.catalogType(new CatalogModel.Column(c.getString("name"), c.getString("dataType"),
                        stringOrNull(c.get("logicalType")), intOrNull(c.get("precision")), intOrNull(c.get("scale")),
                        c.getBool("notNull")));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("read", t.read().name());
                m.put("declared", t.declared());
                m.put("conversion", t.conversion());
                m.put("reason", t.reason());
                yield Json.toCompact(m);
            }
            case "catalogColumnsQuery" -> quote(d.catalogColumnsQuery(((Json.Obj) mir).getString("schema"),
                    ((Json.Obj) mir).getString("table")));
            case "bareNameReaches" -> String.valueOf(d.bareNameReaches(((Json.Str) mir).value()));
            case "copySelectList" -> {
                List<CatalogModel.Conversion> cs = new ArrayList<>();
                for (Json.Node n : ((Json.Arr) mir).items()) {
                    cs.add(new CatalogModel.Conversion(((Json.Obj) n).getString("column"), ((Json.Obj) n).getString("sql")));
                }
                yield quote(d.copySelectList(cs));
            }
            case "host.openDatabase" -> Json.toCompact(d.hostOperations().openDatabase(((Json.Str) mir).value()));
            case "host.useDatabase" -> Json.toCompact(d.hostOperations().useDatabase(((Json.Str) mir).value()));
            case "host.closeDatabase" -> Json.toCompact(d.hostOperations().closeDatabase(((Json.Str) mir).value()));
            case "readsStored" -> String.valueOf(protectedCall(d, "readsStored",
                    new Class<?>[] {SqlDdl.ColumnType.class}, MirJson.readColumnType((Json.Obj) mir)));
            case "tableName" -> {
                Json.Obj a = (Json.Obj) mir;
                Json.Obj q = a.getObj("quoting");
                yield quote(String.valueOf(protectedCall(d, "tableName", new Class<?>[] {String.class, NameQuoting.class},
                        a.getString("name"), new NameQuoting(q.getBool("schema"), q.getBool("table")))));
            }
            default -> throw new IllegalStateException("no op " + op);
        };
    }

    /** A protected method of the dialect's renderer (AnsiSqlRenderer's), as the seam's provider-level ops ask it. */
    private static Object protectedCall(SqlDialect d, String name, Class<?>[] types, Object... args) {
        for (Class<?> c = d.getClass(); c != null; c = c.getSuperclass()) {
            java.lang.reflect.Method m;
            try {
                m = c.getDeclaredMethod(name, types);
            } catch (NoSuchMethodException e) {
                continue;
            }
            m.setAccessible(true);
            try {
                return m.invoke(d, args);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException(d.getClass().getSimpleName() + " has no " + name);
    }

    private static String stringOrNull(Json.Node n) {
        return n instanceof Json.Str s ? s.value() : null;
    }

    private static Integer intOrNull(Json.Node n) {
        return n instanceof Json.Num num ? (int) num.longValue() : null;
    }

    private static List<String> strings(Json.Node n) {
        List<String> out = new ArrayList<>();
        for (Json.Node item : ((Json.Arr) n).items()) {
            out.add(((Json.Str) item).value());
        }
        return out;
    }

    /** A constructed line of the MIR's round trip (MirOracle.java's: {"dialect":"(constructed)","op","kind","at",
     *  ["input",]"mir","answer":null}): its mir read and written again (a fixed point), an "input" read and written as
     *  its mir; no dialect answers it. Written in its own form, the mir main's text. */
    static boolean constructed(int n, String line, Json.Obj o, String op, Json.Node mir, BufferedWriter w,
            BufferedWriter unreadable) throws java.io.IOException {
        String text;
        String inputText = null;
        try {
            text = written(op, mir);
            if (o.getOr("input", null) != null) {
                inputText = written(op, o.get("input"));
            }
        } catch (RuntimeException | StackOverflowError e) {
            String reason = e.getClass().getSimpleName() + ": " + firstLine(e.getMessage());
            count(UNREADABLE, reason.replaceAll("\\d+", "N"));
            count(COUNTS, "unreadable");
            unreadable.write("{\"at\":" + n + ",\"reason\":" + quote(reason) + ",\"line\":" + line + "}\n");
            return false;
        }
        count(COUNTS, "constructed (no dialect): re-written");
        if (!written(op, Json.parse(text, DEEP)).equals(text)) {
            count(COUNTS, "NOT A FIXED POINT");
        }
        String rawMir = line.substring(line.indexOf(",\"mir\":") + 7, line.lastIndexOf(",\"answer\":"));
        count(COUNTS, text.equals(rawMir) ? "input same text" : "input re-written");
        if (inputText != null) {
            count(COUNTS, inputText.equals(text) ? "constructed: its input reads as its mir" : "constructed: its input reads OTHERWISE");
        }
        StringBuilder b = new StringBuilder("{\"dialect\":").append(quote(CONSTRUCTED)).append(",\"op\":").append(quote(op))
                .append(",\"kind\":").append(quote(o.getString("kind"))).append(",\"at\":")
                .append(Json.toCompact(o.get("at")));
        if (o.getOr("input", null) != null) {
            b.append(",\"input\":").append(Json.toCompact(o.get("input")));
        }
        b.append(",\"mir\":").append(text).append(",\"answer\":null}\n");
        w.write(b.toString());
        return true;
    }

    /** The facts a style may move, in rust/oracles/mir/ArmsStyle.java's text at 19e4976495 (its labels kept). */
    static String factsText(SqlDialect d) {
        StringBuilder b = new StringBuilder("databaseSettings=");
        SqlDialect.DatabaseSettings s = d.databaseSettings();
        if (s == null) {
            b.append("null");
        } else {
            b.append("{required=[");
            for (int k = 0; k < s.required().size(); k++) {
                b.append(k > 0 ? ", " : "").append(s.required().get(k).name()).append('=')
                        .append(s.required().get(k).value());
            }
            b.append("], readBack=").append(s.readBack()).append('}');
        }
        b.append("; sessionSetup=").append(d.sessionSetup());
        b.append("; testSessionSetup=").append(d.repeatableSessionSetup());
        return b.toString();
    }

    /** deliver's input, the seam's payload ({@code {"source", "elements", "boundBefore", "runValues"}}). */
    static SqlDialect.DataPayload payload(Json.Node mir) {
        Json.Obj o = (Json.Obj) mir;
        SqlSource s = SEAM ? SeamMirJson.readSource(o.getObj("source")) : MirJson.readSource(o.getObj("source"));
        if (!(s instanceof SqlSource.SourceUrl u)) {
            throw new IllegalArgumentException("deliver's payload source is a sourceUrl, not " + s.getClass().getSimpleName());
        }
        return new SqlDialect.DataPayload(u, strings(o.get("elements")), o.getLong("boundBefore"), o.getBool("runValues"));
    }

    static String payloadText(SqlDialect.DataPayload p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", writeSource(p.source()));
        m.put("elements", p.elements());
        m.put("boundBefore", p.boundBefore());
        m.put("runValues", p.runValues());
        return Json.toCompact(m);
    }

    private static SqlQuery query(Json.Node mir) {
        return SEAM ? SeamMirJson.readQuery((Json.Obj) mir) : MirJson.readQuery((Json.Obj) mir);
    }

    private static Map<String, Object> writeQuery(SqlQuery q) {
        return SEAM ? SeamMirJson.query(q) : MirJson.query(q);
    }

    private static Map<String, Object> writeSource(SqlSource s) {
        return SEAM ? SeamMirJson.source(s) : MirJson.source(s);
    }

    /** A statement's answer. STAGE R (main at e1ec68ff6f, T4): {@code "alone"}, the settings a statement that goes
     *  alone is sent beside (the map's Java text, as the three lists are), is written ONLY where main's statement holds
     *  one ({@code SqlDialect.renderAlone}, Snowflake's), so every other statement's answer is byte for byte what it
     *  was. {@code RenderedStatement.named} is not held (named rendering is refused under the swap, ruling 72). */
    static String statement(RenderedStatement s) {
        return "{\"sql\":" + quote(s.sql()) + ",\"binds\":" + quote(String.valueOf(s.binds())) + ",\"regions\":"
                + quote(String.valueOf(s.regions())) + ",\"sites\":" + quote(String.valueOf(s.sites()))
                + (s.alone() == null ? "" : ",\"alone\":" + quote(String.valueOf(s.alone()))) + "}";
    }

    /** A frozen answer as the dialect differential reads it: a statement frozen before main's raise sites holds none
     *  ({@code "sites":"[]"}), so an answer that gained sites counts as moved. */
    static Json.Node withSites(Json.Node answer) {
        if (answer instanceof Json.Obj a && a.getOr("ok", null) instanceof Json.Obj ok && ok.getOr("sites", null) == null
                && ok.getOr("sql", null) != null) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sql", ok.get("sql"));
            m.put("binds", ok.get("binds"));
            m.put("regions", ok.get("regions"));
            m.put("sites", "[]");
            return Json.parse("{\"ok\":" + Json.toCompact(m) + "}", DEEP);
        }
        return answer;
    }

    /** The probes' own quoting ({@code MirDumpProbe.quote}). */
    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.append('"').toString();
    }
}
