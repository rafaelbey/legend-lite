// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The golden dumps re-answered by a later tree's Java dialects: at the merge of `main` at `c4a39e06d` (2026-11-10,
 * docs/rust-port/PHASE2.md section 4), at `4dfbb5b76` (stage A, 2026-11-23) and at `8d6bc27c5` (stage B, part B3,
 * 2026-12-01: this version, the stage B inputs helper's ReAnswer8 adapted to main's API at `8d6bc27c5`, with the dialect
 * seam's form as an option). Each line {@code {"dialect","config","fresh","op","kind","mir","answer"}} of IN is:
 * <ul>
 *   <li>LISTED, not answered ({@code OUT.listed.jsonl}, with its reason), when main has no Java to answer it: a dialect
 *       of the engine-text family ({@code EngineStyleH2}, {@code EngineStyleDB2}, {@code EngineStyleComposite}: gone on
 *       main with {@code EngineTextDialect}), an op of that family ({@code engine.*}, {@code fromEngineText}: gone on
 *       main, whose raw statements go through {@code raw(statement, writtenFor)}), a dialect main's jars have no class of
 *       (a test's own, as {@code Portable}), an op this program does not know, or a configuration it does not know;</li>
 *   <li>UNREADABLE ({@code OUT.unreadable.jsonl}, with the exception main's MirJson throws), when the MirJson on the
 *       class path does not read its input;</li>
 *   <li>else re-written: its input read by that MirJson and written again (the text is checked a fixed point: read and
 *       written once more, the same bytes), its kind the read value's simple class name, and answered by a FRESH Java
 *       dialect of its class made with its configuration ({@code OUT.jsonl}, line for line in IN's order).</li>
 * </ul>
 *
 * <p>{@code --seam} (stage B, 2026-12-01): a query, a source and a DML are read and written by MirJson's seam entries
 * ({@code readSeamQuery}, {@code seamQuery}, {@code readSeamSource}, {@code seamSource}, {@code seamDml}: the port's
 * {@code com.legend.ffi.RustDialect} sends the Rust seam its input so), so a tagged value or list (main's
 * {@code SqlExpr.Tagged}, {@code SqlExpr.TaggedList}, which a plan's writer refuses) is read, answered by main's
 * renderer as it answers it, and written in its seam form: the suite's tagged calls (mir/suite-8d6bc27c5-tagged). Every
 * other input is the same text either way; without the flag main's own entries read and write it.
 *
 * <p>The configurations (main's dialects take none: each is its class): {@code null} is the product's dialect
 * ({@code com.legend.sql.dialect.<dialect>}); {@code {"style":"upstream"}} is the edge's
 * ({@code com.legend.edge.PureText$<dialect>}, the class every edge style (UPSTREAM, PURE_V1, ENGINE_TESTS, ENGINE_PCT)
 * hands the planner); {@code {"style":"upstream","engineScanOrder":true}} the edge's DuckDb with the corpus lanes'
 * property {@code legend.exec.engineScanOrder} set (main reads it in {@code PureText.DuckDb.scanOrderPasses} alone since
 * W6, 2026-11-16). A frozen line of the old configuration {@code {"engineScanOrder":true}} (DuckDb's, the corpus lanes')
 * is answered so and written with the new one (counted: "scan to edge").
 *
 * <p>Answers in the probes' form: {@code {"ok": value}} or {@code {"throws": class, "message": text}}; a statement
 * {@code {"sql","binds","regions","sites"}}, each but sql the record's text ({@code sites}: main's RaiseSite list, new on
 * main's RenderedStatement); a CsvLoad its record's text (its {@code sites} inside); a delivered source and a rewritten
 * query their compact MirJson. Main's CommonSubexpressions binds the first of two equal-size repeated nodes its
 * IdentityHashMap iterates (register S1113), so six SQLite answers follow the JVM's identity-hash stream: the same IN,
 * whole and in its order, answers them the same way run after run; a recomposed IN may not, nor may another text of
 * this file (the source launcher compiles it in the same JVM first, which moves the stream). The committed answers are
 * this text's, two runs byte-identical.
 *
 * <p>Run from the tree's root on its built jars with the build's JDK (stage B: the throwaway checkout of main at
 * 8d6bc27c5, the head's MirJson.java in place, {@code //core:execution_plan} rebuilt, with main's other jars):
 * <pre>
 *   $(bazel info output_base)/external/rules_java++toolchains+remotejdk25_&lt;os&gt;_&lt;arch&gt;/bin/java -Xss1g -Xmx12g \
 *     -cp bazel-bin/core/libexecution_plan.jar:&lt;main's other jars&gt; rust/oracles/mir/ReAnswer.java [--seam] IN OUTPREFIX
 * </pre>
 * (OUTPREFIX.jsonl, .unreadable.jsonl, .listed.jsonl, .counts.txt).
 */
public final class ReAnswer {

    private ReAnswer() {
    }

    private static final Json.Config DEEP = new Json.Config(1 << 20);
    private static final String SCAN = "legend.exec.engineScanOrder";
    static final String UPSTREAM = "{\"style\":\"upstream\"}";
    static final String UPSTREAM_SCAN = "{\"style\":\"upstream\",\"engineScanOrder\":true}";
    static final String OLD_SCAN = "{\"engineScanOrder\":true}";

    /** The ops whose input is MIR (or a payload holding MIR), read and written again. */
    static final Set<String> QUERY_OPS = Set.of("query.render", "query.renderInline", "query.renderStatement",
            "sharedRelationsInPlace");

    /** Every op answered here. */
    static final Set<String> OPS = Set.of("query.render", "query.renderInline", "query.renderStatement", "ddl.render",
            "dml.render", "dml.renderStatement", "csvLoad", "deliver", "sharedRelationsInPlace", "physicalName",
            "storedName", "insertColumnName", "raw", "wireTypeName", "typingWireName", "deliversOwn", "script",
            "catalogType", "catalogColumnsQuery", "bareNameReaches", "copySelectList", "host.openDatabase",
            "host.useDatabase", "host.closeDatabase", "readsStored", "tableName");

    // ---- counts
    static final Map<String, Integer> COUNTS = new TreeMap<>();
    static final Map<String, Integer> UNREADABLE = new TreeMap<>();
    static final Map<String, Integer> LISTED = new TreeMap<>();
    static final Map<String, int[]> PER = new TreeMap<>();

    static void count(Map<String, Integer> m, String k) {
        m.merge(k, 1, Integer::sum);
    }

    /** {@code --seam}: every query, source and DML read and written in the dialect seam's form (the class doc). */
    static boolean SEAM;

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--seam")) {
            SEAM = true;
            args = java.util.Arrays.copyOfRange(args, 1, args.length);
        }
        Path in = Path.of(args[0]);
        String out = args[1];
        Set<String> keys = new HashSet<>();
        long started = System.nanoTime();
        try (BufferedReader r = Files.newBufferedReader(in, StandardCharsets.UTF_8);
             BufferedWriter w = Files.newBufferedWriter(Path.of(out + ".jsonl"), StandardCharsets.UTF_8);
             BufferedWriter unreadable = Files.newBufferedWriter(Path.of(out + ".unreadable.jsonl"), StandardCharsets.UTF_8);
             BufferedWriter listed = Files.newBufferedWriter(Path.of(out + ".listed.jsonl"), StandardCharsets.UTF_8)) {
            int n = 0;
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
                String why = listedWhy(dialect, config, op);
                if (why != null) {
                    count(LISTED, why);
                    count(COUNTS, "listed");
                    listed.write("{\"at\":" + n + ",\"reason\":" + quote(why) + ",\"line\":" + line + "}\n");
                    continue;
                }
                if (config.equals(OLD_SCAN)) {
                    count(COUNTS, "scan to edge (old {engineScanOrder:true} answered on PureText$DuckDb)");
                    config = UPSTREAM_SCAN;
                }
                String text;
                String kind;
                try {
                    text = written(op, mir);
                    kind = kindOf(op, mir);
                } catch (RuntimeException | StackOverflowError e) {
                    String reason = e.getClass().getSimpleName() + ": " + firstLine(e.getMessage());
                    count(UNREADABLE, reason.replaceAll("\\d+", "N"));
                    count(COUNTS, "unreadable");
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
                if (!keys.add(dialect + '\u0000' + config + '\u0000' + op + '\u0000' + text)) {
                    count(COUNTS, "duplicate key after re-writing (kept, line for line)");
                }
                String answer;
                try {
                    answer = answer(dialect, config, op, again);
                } catch (Throwable t) {
                    // an Error from a dialect (not the probes' RuntimeException refusal): listed, never an answer
                    String reason = "the answer threw " + t;
                    count(LISTED, "answer threw " + t.getClass().getSimpleName());
                    count(COUNTS, "listed");
                    listed.write("{\"at\":" + n + ",\"reason\":" + quote(reason) + ",\"line\":" + line + "}\n");
                    continue;
                }
                int[] t = PER.computeIfAbsent(dialect + " " + config + " " + op, k -> new int[3]);
                t[0]++;
                if (answer.startsWith("{\"throws\":")) {
                    t[1]++;
                    count(COUNTS, "answered: refused");
                } else {
                    count(COUNTS, "answered: ok");
                }
                Json.Node old = o.getOr("answer", Json.Null.INSTANCE);
                if (old instanceof Json.Obj oldObj && oldObj.getOr("pending", null) == null) {
                    boolean same = Json.parse(answer, DEEP).equals(withSites(old));
                    if (same) {
                        t[2]++;
                    }
                    count(COUNTS, same ? "answer as frozen (a statement of no sites read as sites [])" : "answer moved");
                }
                w.write("{\"dialect\":" + quote(dialect) + ",\"config\":" + config + ",\"fresh\":true,\"op\":"
                        + quote(op) + ",\"kind\":" + quote(kind) + ",\"mir\":" + text + ",\"answer\":" + answer + "}\n");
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
        System.out.print(s);
    }

    private static String firstLine(String m) {
        String s = String.valueOf(m);
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    /** Why main has no Java to answer this line, or null. */
    static String listedWhy(String dialect, String config, String op) {
        if (dialect.startsWith("EngineStyle")) {
            return "an engine-text dialect (" + dialect + "): EngineTextDialect and the EngineStyle classes are gone on main";
        }
        if (op.equals("fromEngineText") || op.startsWith("engine.")) {
            return "an engine-text op (" + op + "): gone on main with EngineTextDialect (raw statements: raw(statement, writtenFor))";
        }
        if (!OPS.contains(op)) {
            return "an op this program does not answer (" + op + ")";
        }
        if (!config.equals("null") && !config.equals(UPSTREAM) && !config.equals(UPSTREAM_SCAN) && !config.equals(OLD_SCAN)) {
            return "a configuration main's dialects have no form of (" + config + ")";
        }
        if (config.equals(OLD_SCAN) && !dialect.equals("DuckDb")) {
            return "the corpus lanes' scan order on " + dialect + " (main's PureText.DuckDb alone reads it)";
        }
        if (dialectClass(dialect, config) == null) {
            return "no dialect class " + className(dialect, config) + " on main's jars";
        }
        return null;
    }

    static String className(String dialect, String config) {
        return config.equals("null") ? "com.legend.sql.dialect." + dialect : "com.legend.edge.PureText$" + dialect;
    }

    static Class<?> dialectClass(String dialect, String config) {
        try {
            Class<?> c = Class.forName(className(dialect, config));
            if (!SqlDialect.class.isAssignableFrom(c) || Modifier.isAbstract(c.getModifiers())) {
                return null;
            }
            return c;
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    // ---- the input, as main's MirJson writes it

    /** The op's input as main's MirJson writes it back (a string op's input, and a side op's arguments, as written but
     *  for the MIR they hold). */
    static String written(String op, Json.Node mir) {
        if (QUERY_OPS.contains(op)) {
            return Json.toCompact(writeQuery(query(mir)));
        }
        return switch (op) {
            case "ddl.render" -> Json.toCompact(MirJson.ddl(MirJson.readDdl((Json.Obj) mir)));
            case "dml.render", "dml.renderStatement", "csvLoad" -> Json.toCompact(SEAM
                    ? MirJson.seamDml(MirJson.readDml((Json.Obj) mir)) : MirJson.dml(MirJson.readDml((Json.Obj) mir)));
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
        if (QUERY_OPS.contains(op)) {
            return query(mir).getClass().getSimpleName();
        }
        return switch (op) {
            case "ddl.render" -> MirJson.readDdl((Json.Obj) mir).getClass().getSimpleName();
            case "dml.render", "dml.renderStatement", "csvLoad" -> MirJson.readDml((Json.Obj) mir).getClass().getSimpleName();
            case "deliver" -> "Deliver";
            default -> "Args";
        };
    }

    // ---- the answer of a fresh dialect

    static String answer(String dialect, String config, String op, Json.Node mir) {
        boolean scan = config.equals(UPSTREAM_SCAN);
        if (scan) {
            System.setProperty(SCAN, "true");
        }
        try {
            SqlDialect d = fresh(dialect, config);
            return "{\"ok\":" + answerOf(d, op, mir) + "}";
        } catch (RuntimeException e) {
            return "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":" + quote(String.valueOf(e.getMessage()))
                    + "}";
        } finally {
            if (scan) {
                System.clearProperty(SCAN);
            }
        }
    }

    static SqlDialect fresh(String dialect, String config) {
        Class<?> c = dialectClass(dialect, config);
        if (c == null) {
            throw new IllegalStateException("no dialect " + className(dialect, config));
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
            case "ddl.render" -> quote(d.render(MirJson.readDdl((Json.Obj) mir)));
            case "dml.render" -> quote(d.render(MirJson.readDml((Json.Obj) mir)));
            case "dml.renderStatement" -> statement(d.renderStatement(MirJson.readDml((Json.Obj) mir)));
            case "deliver" -> quote(Json.toCompact(writeSource(d.deliver(payload(mir)))));
            case "csvLoad" -> quote(String.valueOf(d.csvLoad((SqlDml.LoadCsv) MirJson.readDml((Json.Obj) mir))));
            case "sharedRelationsInPlace" -> quote(Json.toCompact(writeQuery(
                    com.legend.sql.dialect.SharedRelationsInPlace.all().rewriteRoot(query(mir)))));
            default -> side(d, op, mir);
        };
    }

    /** The other ops that take an input, each answer the seam's JSON value (rust/lite-dialect/SEAM.md §3). */
    static String side(SqlDialect d, String op, Json.Node mir) {
        return switch (op) {
            case "raw" -> {
                Json.Obj a = (Json.Obj) mir;
                yield quote(d.raw(a.getString("statement"), stringOrNull(a.get("writtenFor"))));
            }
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

    /** deliver's input, the seam's payload ({@code {"source", "elements", "boundBefore", "runValues"}}). */
    static SqlDialect.DataPayload payload(Json.Node mir) {
        Json.Obj o = (Json.Obj) mir;
        SqlSource s = SEAM ? MirJson.readSeamSource(o.getObj("source")) : MirJson.readSource(o.getObj("source"));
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
        return SEAM ? MirJson.readSeamQuery((Json.Obj) mir) : MirJson.readQuery((Json.Obj) mir);
    }

    private static Map<String, Object> writeQuery(SqlQuery q) {
        return SEAM ? MirJson.seamQuery(q) : MirJson.query(q);
    }

    private static Map<String, Object> writeSource(SqlSource s) {
        return SEAM ? MirJson.seamSource(s) : MirJson.source(s);
    }

    static String statement(RenderedStatement s) {
        return "{\"sql\":" + quote(s.sql()) + ",\"binds\":" + quote(String.valueOf(s.binds())) + ",\"regions\":"
                + quote(String.valueOf(s.regions())) + ",\"sites\":" + quote(String.valueOf(s.sites())) + "}";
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
