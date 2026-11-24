// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSource;
import com.legend.sql.dialect.CatalogModel;
import com.legend.sql.dialect.CatalogType;
import com.legend.sql.dialect.EngineTextDialect;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The golden dumps re-answered by a later tree's Java dialects (docs/rust-port/PHASE2.md §4, the merge of `main` at
 * `c4a39e06d`, 2026-11-10; again at the merge of `main` at `4dfbb5b76`, stage A, 2026-11-23): every line of a frozen dump
 * ({@code rust/oracles/mir/*.jsonl}, the line format {@code {"dialect","config","fresh","op","kind","mir","answer"}}) is
 * read back -- its MirJson by the tree's {@code MirJson} (the port's, with its DDL and DML codec), its string op's input
 * as written -- and answered again on a FRESH dialect of its class, made with its configuration, the answer written in
 * the dumps' own form (the probes' {@code MirDumpProbe.answerOf}: a text, a statement's SQL with its binds and regions
 * as the records print them, or a refusal's class and message). The input is the frozen one, byte for byte, so the new
 * file differs from the old in answers alone: each answer that moved is a change of the tree's dialects, which the Rust
 * replay must explain. A dialect the tree no longer has is re-asked of the one that absorbed it, named in
 * {@link #FOLDED} ({@code H2Modern}, folded into {@code H2} on `main` 2026-11-05): its line is written under the new
 * name, and dropped when that name already holds the same op and input (counted).
 *
 * <p>Extended at stage A (2026-11-24; its answers to the frozen dumps' ops byte for byte the original's):
 * <ul>
 *   <li>the ops of main's at 4dfbb5b76 that carry inputs of their own: {@code deliver}, {@code csvLoad} and
 *       {@code sharedRelationsInPlace} (as rust/oracles/mir/StageArms.java answers them: the delivered source and the
 *       rewritten query as compact MirJson, the CsvLoad record's text), and, for a side file the differential does not
 *       read, the seam's other ops that take an input (renderInline, raw, the names, the wire names, deliversOwn,
 *       script, the catalog, the host's databases, readsStored, tableName), each answered as the seam's JSON value
 *       ({@code {"ok": value}} or the refusal's class and message);</li>
 *   <li>a DuckDb line of the configuration {@code {"engineScanOrder": true}} (the corpus lanes' JVM property
 *       {@code legend.exec.engineScanOrder}, which main's DuckDb reads when it lists its passes) answered with the
 *       property set;</li>
 *   <li>a line whose {@code kind} is {@code "?"} gets the read-back input's simple class name (the probes' kind);</li>
 *   <li>every MIR input read back and written again by MirJson, the text compared with the line's (counted; a line whose
 *       text MirJson does not write back is reported on stderr);</li>
 *   <li>{@code --refreeze}: the re-freeze of a frozen dump whose inputs the tree's MirJson no longer reads as written --
 *       a line it cannot read at all (a frozen sourceUrl with no form, a loadCsv with no types) is dropped, counted by
 *       its reason and listed in the changes file ({@code {"at","dialect","op","kind","dropped"}}); a line it reads but
 *       writes otherwise (a planParam's {@code byValue}, a frame bound's {@code Integer} offset) keeps its frozen text
 *       as {@code "input"} before the tree's text as {@code "mir"}, which rust/lite-sql/tests/mir_round_trip.rs holds
 *       Rust's read of the input to, and which the dialect differential reads;</li>
 *   <li>{@code --canon OUT FILE...}: each line's input key in the dialect differential's terms (dialect, configuration
 *       with an engine-text dialect's default as null, op) with its MIR read and written again by this tree's MirJson,
 *       SHA-256 hex, one per line, so an input the suite sends in this MirJson's text is matched with a frozen one
 *       written by an older MirJson; a line MirJson cannot read is keyed by its raw text and counted.</li>
 * </ul>
 * Streams its input. Run on the tree's built jars with the build's JDK, from the tree's root (stage A: the throwaway
 * checkout of main at 4dfbb5b76, the port's merged MirJson.java in place):
 * <pre>
 *   bazel build //core:sql_dialect //core:execution_plan //core:model //core:protocol //core:values //core:error //json //base
 *   $(bazel info output_base)/external/rules_java++toolchains+remotejdk25_&lt;os&gt;_&lt;arch&gt;/bin/java -Xss64m -Xmx20g \
 *     -cp bazel-bin/core/libsql_dialect.jar:bazel-bin/core/libsql.jar:bazel-bin/core/libexecution_plan.jar:\
 *   bazel-bin/core/libmodel.jar:bazel-bin/core/libprotocol.jar:bazel-bin/core/libvalues.jar:bazel-bin/core/liberror.jar:\
 *   bazel-bin/json/libjson.jar:bazel-bin/base/libbase.jar \
 *     rust/oracles/mir/ReAnswer.java [--refreeze] old.jsonl new.jsonl changes.jsonl
 * </pre>
 * {@code changes.jsonl} gets one line per moved answer: {@code {"at","dialect","op","kind","old","new"}}.
 */
public final class ReAnswer {

    private ReAnswer() {
    }

    /** A dialect the tree folded into another, re-asked of that one. */
    static final Map<String, String> FOLDED = Map.of("H2Modern", "H2");

    /** A MirJson text read back with no nesting limit but the stack's. */
    private static final Json.Config DEEP = new Json.Config(1 << 20);

    static final String DEFAULT_ENGINE_CONFIG = "{\"quoteIdentifiers\":false,\"timeZone\":null}";

    static int roundTrips;
    static int roundTripDiffers;

    /** {@code --refreeze}: a line main's MirJson cannot read is dropped, one it writes otherwise carries its input. */
    static boolean refreeze;

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--canon")) {
            canon(args);
            return;
        }
        if (args[0].equals("--refreeze")) {
            refreeze = true;
            args = java.util.Arrays.copyOfRange(args, 1, args.length);
        }
        Set<String> keys = new HashSet<>();
        boolean anyFolded = false;
        try (BufferedReader r = Files.newBufferedReader(Path.of(args[0]), StandardCharsets.UTF_8)) {
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                anyFolded |= FOLDED.containsKey(dialectOf(line));
            }
        }
        if (anyFolded) {
            try (BufferedReader r = Files.newBufferedReader(Path.of(args[0]), StandardCharsets.UTF_8)) {
                for (String line = r.readLine(); line != null; line = r.readLine()) {
                    Json.Obj o = (Json.Obj) Json.parse(line, DEEP);
                    keys.add(key(o.getString("dialect"), o));
                }
            }
        }
        Map<String, int[]> perDialect = new TreeMap<>();
        int folded = 0;
        int foldedDuplicates = 0;
        int kept = 0;
        int lines = 0;
        int out = 0;
        int rewritten = 0;
        Map<String, Integer> dropped = new TreeMap<>();
        try (BufferedReader r = Files.newBufferedReader(Path.of(args[0]), StandardCharsets.UTF_8);
             BufferedWriter w = Files.newBufferedWriter(Path.of(args[1]), StandardCharsets.UTF_8);
             BufferedWriter changes = Files.newBufferedWriter(Path.of(args[2]), StandardCharsets.UTF_8)) {
            int n = 0;
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                n++;
                lines++;
                Json.Obj o = (Json.Obj) Json.parse(line, DEEP);
                String dialect = o.getString("dialect");
                String asked = FOLDED.getOrDefault(dialect, dialect);
                if (!asked.equals(dialect)) {
                    folded++;
                    if (!keys.add(key(asked, o))) {
                        foldedDuplicates++;
                        continue;
                    }
                }
                String op = o.getString("op");
                Json.Node config = o.getOr("config", Json.Null.INSTANCE);
                if (refreeze && !(o.get("mir") instanceof Json.Str)) {
                    // the input as main's MirJson reads it: a line it cannot read is dropped (counted by its reason), and
                    // one it writes otherwise keeps its frozen text as "input" before main's text as "mir" (the MIR's
                    // round trip reads the input and holds its write to the mir; the differential reads the mir)
                    int at = line.indexOf(",\"mir\":");
                    String raw = line.substring(at + ",\"mir\":".length(), line.lastIndexOf(",\"answer\":"));
                    String again;
                    try {
                        again = written(op, o.get("mir"));
                    } catch (RuntimeException e) {
                        String why = e.getClass().getName() + ": " + e.getMessage();
                        dropped.merge(why, 1, Integer::sum);
                        Map<String, Object> c = new LinkedHashMap<>();
                        c.put("at", n);
                        c.put("dialect", dialect);
                        c.put("op", op);
                        c.put("kind", o.get("kind"));
                        c.put("dropped", why);
                        changes.write(Json.toCompact(c) + "\n");
                        continue;
                    }
                    if (!again.equals(raw)) {
                        rewritten++;
                        line = line.substring(0, at) + ",\"input\":" + raw + ",\"mir\":" + again
                                + line.substring(line.lastIndexOf(",\"answer\":"));
                    }
                }
                if (!isDialect(asked)) {
                    kept++;
                    out++;
                    w.write(line + "\n");
                    continue;
                }
                int cut = line.lastIndexOf(",\"answer\":");
                String head = line.substring(0, cut);
                String oldAnswer = line.substring(cut + ",\"answer\":".length(), line.length() - 1);
                String oldHead = "{\"dialect\":" + quote(dialect) + ",";
                if (!head.startsWith(oldHead)) {
                    throw new IllegalStateException("line " + n + " does not start with its dialect");
                }
                String rawMir = head.substring(head.indexOf(",\"mir\":") + ",\"mir\":".length());
                roundTrip(n, op, o.get("mir"), rawMir);
                String answer = answer(asked, config, op, o.get("mir"));
                if (!asked.equals(dialect)) {
                    head = "{\"dialect\":" + quote(asked) + "," + head.substring(oldHead.length());
                }
                if (head.contains(",\"kind\":\"?\",")) {
                    head = head.replace(",\"kind\":\"?\",", ",\"kind\":" + quote(kindOf(op, o.get("mir"))) + ",");
                }
                if (!answer.equals(oldAnswer) && isJson(oldAnswer)
                        && Json.parse(answer, DEEP).equals(Json.parse(oldAnswer, DEEP))) {
                    answer = oldAnswer;
                }
                int[] tally = perDialect.computeIfAbsent(asked, k -> new int[3]);
                tally[0]++;
                if (answer.startsWith("{\"throws\":")) {
                    tally[2]++;
                }
                out++;
                w.write(head + ",\"answer\":" + answer + "}\n");
                if (!answer.equals(oldAnswer) || !asked.equals(dialect)) {
                    tally[1]++;
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("at", n);
                    c.put("dialect", dialect + (asked.equals(dialect) ? "" : " -> " + asked));
                    c.put("op", op);
                    c.put("kind", o.get("kind"));
                    String ch = Json.toCompact(c);
                    changes.write(ch.substring(0, ch.length() - 1) + ",\"old\":" + oldAnswer + ",\"new\":" + answer
                            + "}\n");
                }
            }
        }
        StringBuilder s = new StringBuilder();
        perDialect.forEach((d, t) -> s.append(' ').append(d).append(' ').append(t[0]).append('/').append(t[1])
                .append('/').append(t[2]));
        System.out.println(lines + " lines in, " + out + " out (dialect lines/moved/refused:" + s + "); " + folded
                + " folded, " + foldedDuplicates + " of them dropped as duplicates; " + kept
                + " kept as frozen, no dialect class; MirJson round trips " + roundTrips + ", " + roundTripDiffers
                + " written back otherwise" + (refreeze ? "; refrozen: " + rewritten + " lines carry their input, dropped "
                + dropped : "") + " (java " + Runtime.version() + ")");
    }

    private static String dialectOf(String line) {
        int start = "{\"dialect\":\"".length();
        return line.substring(start, line.indexOf('"', start));
    }

    private static boolean isJson(String s) {
        try {
            Json.parse(s, DEEP);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- --canon

    /** Each line's input key, its MIR as this tree's MirJson writes it back (SHA-256 hex); counts to stdout. */
    private static void canon(String[] args) throws Exception {
        int lines = 0;
        int unreadable = 0;
        try (BufferedWriter w = Files.newBufferedWriter(Path.of(args[1]), StandardCharsets.UTF_8)) {
            for (int i = 2; i < args.length; i++) {
                int fileLines = 0;
                int fileUnreadable = 0;
                try (BufferedReader r = Files.newBufferedReader(Path.of(args[i]), StandardCharsets.UTF_8)) {
                    for (String line = r.readLine(); line != null; line = r.readLine()) {
                        fileLines++;
                        Json.Obj o = (Json.Obj) Json.parse(line, DEEP);
                        String dialect = FOLDED.getOrDefault(o.getString("dialect"), o.getString("dialect"));
                        String op = o.getString("op");
                        String config = Json.toCompact(o.getOr("config", Json.Null.INSTANCE));
                        if (config.equals(DEFAULT_ENGINE_CONFIG)) {
                            config = "null";
                        }
                        int at = line.indexOf(",\"mir\":");
                        int end = line.lastIndexOf(",\"answer\":");
                        String raw = line.substring(at + ",\"mir\":".length(), end);
                        String mir;
                        try {
                            mir = written(op, o.get("mir"));
                        } catch (RuntimeException e) {
                            fileUnreadable++;
                            mir = raw;
                        }
                        w.write(sha(dialect + '\u0000' + config + '\u0000' + op + '\u0000' + mir) + "\n");
                    }
                }
                System.out.println(args[i] + ": " + fileLines + " lines, " + fileUnreadable + " unreadable by MirJson");
                lines += fileLines;
                unreadable += fileUnreadable;
            }
        }
        System.out.println("canon: " + lines + " lines, " + unreadable + " keyed by their raw text");
    }

    private static String sha(String s) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    /** The op's input as this tree's MirJson writes it back (a string op's input as written). */
    static String written(String op, Json.Node mir) {
        return switch (op) {
            case "query.render", "query.renderInline", "query.renderStatement", "engine.renderAsAliased",
                 "engine.selectList", "sharedRelationsInPlace" -> Json.toCompact(MirJson.query(query(mir)));
            case "ddl.render" -> Json.toCompact(MirJson.ddl(MirJson.readDdl((Json.Obj) mir)));
            case "dml.render", "dml.renderStatement", "csvLoad" -> Json.toCompact(MirJson.dml(MirJson.readDml((Json.Obj) mir)));
            case "engine.collectionSplice" -> Json.toCompact(MirJson.expr(MirJson.readExpr((Json.Obj) mir)));
            case "deliver" -> payloadText(payload(mir));
            default -> Json.toCompact(mir);
        };
    }

    private static void roundTrip(int n, String op, Json.Node mir, String raw) {
        if (mir instanceof Json.Str) {
            return;
        }
        String again;
        try {
            again = written(op, mir);
        } catch (RuntimeException e) {
            // its answer below carries the refusal; counted as written back otherwise
            again = "<unreadable: " + e + ">";
        }
        roundTrips++;
        if (!again.equals(raw)) {
            roundTripDiffers++;
            if (roundTripDiffers <= 20) {
                System.err.println("line " + n + " " + op + ": MirJson writes the input back otherwise: "
                        + again.substring(0, Math.min(200, again.length())));
            }
        }
    }

    // ---- the original's helpers

    private static boolean isDialect(String dialect) {
        try {
            return SqlDialect.class.isAssignableFrom(Class.forName("com.legend.sql.dialect." + dialect));
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private static String key(String dialect, Json.Obj o) {
        return dialect + '\u0000' + Json.toCompact(o.getOr("config", Json.Null.INSTANCE)) + '\u0000' + o.getString("op") + '\u0000'
                + Json.toCompact(o.get("mir"));
    }

    /** The answer of a fresh {@code dialect} made with {@code config}, in the probes' form. */
    private static String answer(String dialect, Json.Node config, String op, Json.Node mir) {
        boolean scanOrder = config instanceof Json.Obj c && c.getOr("engineScanOrder", null) instanceof Json.Bool b
                && b.value();
        if (scanOrder) {
            // main's DuckDb reads the corpus lanes' property when it lists its passes (DuckDb.java: StableScanOrder)
            System.setProperty("legend.exec.engineScanOrder", "true");
        }
        try {
            SqlDialect d = fresh(dialect, config);
            return "{\"ok\":" + answerOf(d, op, mir) + "}";
        } catch (RuntimeException e) {
            return "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":" + quote(String.valueOf(e.getMessage()))
                    + "}";
        } finally {
            if (scanOrder) {
                System.clearProperty("legend.exec.engineScanOrder");
            }
        }
    }

    private static SqlDialect fresh(String dialect, Json.Node config) {
        try {
            Class<?> cls = Class.forName("com.legend.sql.dialect." + dialect);
            if (config instanceof Json.Obj c && c.getOr("quoteIdentifiers", null) != null) {
                boolean quote = c.getBool("quoteIdentifiers");
                Json.Node zone = c.get("timeZone");
                String timeZone = zone instanceof Json.Str z ? z.value() : null;
                if (dialect.equals("EngineStyleComposite")) {
                    return (SqlDialect) cls.getDeclaredConstructor().newInstance();
                }
                return (SqlDialect) cls.getDeclaredConstructor(boolean.class, String.class).newInstance(quote, timeZone);
            }
            return (SqlDialect) cls.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("no dialect " + dialect + ": " + e, e);
        }
    }

    private static String answerOf(SqlDialect d, String op, Json.Node mir) {
        return switch (op) {
            case "query.render" -> quote(d.render(query(mir)));
            case "query.renderStatement" -> statement(d.renderStatement(query(mir)));
            case "ddl.render" -> quote(d.render(MirJson.readDdl((Json.Obj) mir)));
            case "dml.render" -> quote(d.render(MirJson.readDml((Json.Obj) mir)));
            case "dml.renderStatement" -> statement(d.renderStatement(MirJson.readDml((Json.Obj) mir)));
            case "fromEngineText" -> quote(d.fromEngineText(((Json.Str) mir).value()));
            case "engine.renderAsAliased" -> quote(engine(d).renderAsAliased(query(mir)));
            case "engine.selectList" -> {
                String list = engine(d).selectList(query(mir));
                yield list == null ? "null" : quote(list);
            }
            case "engine.collectionSplice" -> quote(engine(d).collectionSplice(
                    (SqlExpr.PlanParam) MirJson.readExpr((Json.Obj) mir)));
            case "engine.renderedAlias" -> mir instanceof Json.Str alias ? quote(engine(d).renderedAlias(alias.value()))
                    : side(d, op, mir);
            case "engine.inTempTableSelect" -> quote(engine(d).inTempTableSelect(((Json.Str) mir).value()));
            // stage A's (StageArms.answerOf): the delivered source and the rewritten query as compact MirJson, the
            // CsvLoad record's text
            case "deliver" -> quote(Json.toCompact(MirJson.source(d.deliver(payload(mir)))));
            case "csvLoad" -> quote(String.valueOf(d.csvLoad((SqlDml.LoadCsv) MirJson.readDml((Json.Obj) mir))));
            case "sharedRelationsInPlace" -> quote(Json.toCompact(MirJson.query(
                    com.legend.sql.dialect.SharedRelationsInPlace.all().rewriteRoot(query(mir)))));
            default -> side(d, op, mir);
        };
    }

    /** The seam's other ops that take an input (rust/lite-dialect/SEAM.md §3), each answer the seam's JSON value. */
    private static String side(SqlDialect d, String op, Json.Node mir) {
        return switch (op) {
            case "query.renderInline" -> quote(d.renderInline(query(mir)));
            // the seam's {"alias", "rendered"}: the alias on a dialect whose last render was render(rendered)
            case "engine.renderedAlias" -> {
                Json.Obj a = (Json.Obj) mir;
                if (a.getOr("rendered", null) instanceof Json.Obj rendered) {
                    d.render(query(rendered));
                }
                yield quote(engine(d).renderedAlias(a.getString("alias")));
            }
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
            case "readsStored", "duckdb.readsStored" -> String.valueOf(protectedCall(d, "readsStored",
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
        return new SqlDialect.DataPayload((SqlSource.SourceUrl) MirJson.readSource(o.getObj("source")),
                strings(o.get("elements")), o.getLong("boundBefore"), o.getBool("runValues"));
    }

    static String payloadText(SqlDialect.DataPayload p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", MirJson.source(p.source()));
        m.put("elements", p.elements());
        m.put("boundBefore", p.boundBefore());
        m.put("runValues", p.runValues());
        return Json.toCompact(m);
    }

    /** The probes' kind: the input's simple class name ("Deliver" for a payload, as StageArms names it). */
    static String kindOf(String op, Json.Node mir) {
        if (mir instanceof Json.Str) {
            return "String";
        }
        try {
            return switch (op) {
                case "query.render", "query.renderInline", "query.renderStatement", "engine.renderAsAliased",
                     "engine.selectList", "sharedRelationsInPlace" -> query(mir).getClass().getSimpleName();
                case "ddl.render" -> MirJson.readDdl((Json.Obj) mir).getClass().getSimpleName();
                case "dml.render", "dml.renderStatement", "csvLoad" ->
                        MirJson.readDml((Json.Obj) mir).getClass().getSimpleName();
                case "engine.collectionSplice" -> MirJson.readExpr((Json.Obj) mir).getClass().getSimpleName();
                case "deliver" -> "Deliver";
                default -> "Args";
            };
        } catch (RuntimeException e) {
            return "Unreadable";
        }
    }

    private static SqlQuery query(Json.Node mir) {
        return MirJson.readQuery((Json.Obj) mir);
    }

    private static EngineTextDialect engine(SqlDialect d) {
        return (EngineTextDialect) d;
    }

    private static String statement(RenderedStatement s) {
        return "{\"sql\":" + quote(s.sql()) + ",\"binds\":" + quote(String.valueOf(s.binds())) + ",\"regions\":"
                + quote(String.valueOf(s.regions())) + "}";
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
