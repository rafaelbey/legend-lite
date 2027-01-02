// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.dialect.AnsiSqlRenderer;
import com.legend.sql.dialect.CatalogModel;
import com.legend.sql.dialect.CatalogType;
import com.legend.sql.dialect.DdlSpelling;
import com.legend.sql.dialect.HostOperation;
import com.legend.sql.dialect.HostOperations;
import com.legend.sql.dialect.Lexicon;
import com.legend.sql.dialect.SqlDialect;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * THE OPS WITH NO ORACLE (2026-12-23, the SQL generation gate, stage S step S2, bar item 1: "every SqlDialect instance
 * method and every seam op held to main's Java"). The frozen mir oracles hold ten ops (the renders, `passed`,
 * `deliver`, `csvLoad`, `sharedRelationsInPlace`, the arms' `facts` text); this maker holds the rest of
 * {@code com.legend.sql.dialect.SqlDialect}'s 41 instance methods and of the seam's ops (rust/lite-dialect/SEAM.md
 * section 3) to MAIN'S JAVA: the whole {@code facts} object as the seam writes it (20 of the 41 methods), the names
 * ({@code physicalName}, {@code storedName}, {@code insertColumnName}, the renderer's protected {@code tableName}), the
 * wire names ({@code wireTypeName}, {@code typingWireName}, {@code deliversOwn}), {@code script}, the catalog
 * ({@code catalogType}, {@code catalogColumnsQuery}, {@code bareNameReaches}, {@code copySelectList}, the public tables
 * {@code CATALOG_TYPES} and {@code CATALOG_REFUSED}), each dialect's lexicon (the one its renderer was made with),
 * the renderer's protected {@code readsStored}, {@code HostOperations} ({@code openDatabase}, {@code useDatabase},
 * {@code closeDatabase}, {@code statements} over every {@code HostOperation} record kind, {@code transaction}),
 * {@code DdlSpelling}'s public members ({@code engineText}, {@code sized}, {@code scaled}, {@code unspelled}), the
 * members main keeps to its package that the overlay's shadows answer by the seam (the static
 * {@code AnsiSqlRenderer.quotedIdentifier}, {@code Postgres.OPERANDS_IN_A_QUERY} and SQLite's,
 * {@code H2.settings} and {@code H2.FREED_BY_THE_ENGINE}), and -- derived from the frozen files' own inputs --
 * {@code inlineRows} (over every frozen {@code deliver} payload), DuckDB's protected {@code joinCondition} (over every
 * join of every frozen query) and {@code renderInline} (over every frozen {@code query.render} input, as hashes).
 *
 * <p>Each line is the dumps' ({@code {"dialect","config","fresh":true,"op","kind","mir","answer"}}): {@code mir} is the
 * op's argument in the form rust/oracles/mir/ReAnswer.java's side ops read (a string, or an object of the arguments),
 * so ReAnswer re-answers the lines of the ops it knows; {@code answer} is {@code {"ok": <the seam's JSON value>}} or
 * {@code {"throws": class, "message"}}. Every answer is a FRESH dialect's of main's class (config null: its no-argument
 * constructor; H2 with a settings list: {@code new H2(List<Setting>)}).
 *
 * <p>Modes:
 * <pre>
 *   OpsArms.java make OUT.jsonl                 the constructed inputs, answered (prints the count per op, and the
 *                                               method table: main's 41 SqlDialect methods, each mapped to its op or
 *                                               fact -- a method this file does not map is an error)
 *   OpsArms.java answer IN.jsonl OUT.jsonl      each line answered again (a fixed point of `make`; and the suite's
 *                                               side calls, port-scratch/mergeE/helpers/inputs/suite-5947f98e7b.side.jsonl)
 *   OpsArms.java derive INLINE.tsv ROWS.jsonl IN.jsonl...
 *                                               over the frozen files: each distinct query.render input's renderInline
 *                                               as a row `dialect, config, fnv(mir), kind, fnv(answer), class` (the
 *                                               64-bit FNV-1a hashes the dialect differential computes: the input's
 *                                               MirJson text as frozen, the answer `text\0<sql>` or
 *                                               `throws\0<class>\0<message>`), and each distinct deliver payload's
 *                                               inlineRows as a line
 *   OpsArms.java alone ALONE.tsv IN.jsonl...    (stage R, T4; main at e1ec68ff6f) over the frozen files: main's
 *                                               renderAlone of each distinct query input (a query.render,
 *                                               query.renderStatement or query.renderAlone line's MirJson, by
 *                                               dialect and configuration), asked of every one of the twelve
 *                                               dialects (main calls it for every planned statement,
 *                                               planner/PlanMaker.java:1543; only Snowflake overrides), as a row
 *                                               `dialect, config, fnv(mir), statement|throws, fnv(answer), class,
 *                                               alone, fnv(sql)`: the answer `statement\0<sql>\0<binds>\0<regions>
 *                                               \0<sites>` (the three lists' Java text, as the frozen statements
 *                                               hold them) and, ONLY where the statement goes alone,
 *                                               `\0alone\0<the settings map's Java text>`; or `throws\0<class>
 *                                               \0<message>`. `alone` is that map's text (`{TIMEZONE=UTC}`) or `-`;
 *                                               fnv(sql) the statement's text alone, `-` of a refusal.
 *                                               RenderedStatement.named is NOT held (named rendering is refused
 *                                               under the swap, ruling 72).
 *   OpsArms.java hostops IN.jsonl OUT.jsonl     the suite's host operations, which its probe saved as the records' text
 *                                               (`RelationExists[name=Name[...]]`: port-scratch/mergeE/helpers/inputs/
 *                                               suite-5947f98e7b.hostops.unanswered.jsonl), read back into main's
 *                                               records -- held by the record's own toString being the saved text --
 *                                               and answered; one line per distinct (dialect, operation); an
 *                                               operation naming a path of the machine that ran the suite is left out
 *   OpsArms.java catalog OUT.jsonl [SUITE.jsonl] main's CatalogModel statics (stage S step S4: the seam's catalogModel.*
 *                                               ops, which the overlay's shadow of the class asks): constructed inputs
 *                                               per configuration, then SUITE's distinct lines {"dialect","op","mir"}
 *                                               (the suite's own calls, captured under main's Java) that no
 *                                               constructed line is; ops-catalog.jsonl
 *   OpsArms.java size IN.jsonl N                main's render of a query whose one projection is a string literal of N
 *                                               CJK characters (3 UTF-8 bytes each): past N = 357,913,941 the seam's
 *                                               answer is over the 1,073,741,823 bytes a JVM takes of a wide answer
 *                                               (the listed-differences note; run with -Xmx6g)
 *   OpsArms.java depth IN.jsonl                 main's render of a query nested past MirJson's depth limit (4,096),
 *                                               on a thread of the JVM's default stack (the listed-differences note;
 *                                               run without -Xss)
 * </pre>
 * Run on MAIN'S JARS, THE BUILD FLAG //core_rust:swap UNSET, taken by cquery (the transitive runtime jars of
 * //core:sql_dialect, //core:execution_plan and //core:database; port-scratch/stageG/tools/jars.sh's way, never `ls
 * bazel-bin`), with the build's JDK and the source launcher, the file copied alone into its own directory:
 * <pre>
 *   java -Xss512m -cp &lt;the jars&gt; OpsArms.java make ops-arms.jsonl
 * </pre>
 * MEASURED at 967de67d8c (2026-12-23; port-scratch/stageS/s2/diff/jars/head.txt): the code source of
 * com.legend.sql.dialect.DuckDb, H2, Postgres and SqlDialect is core_libsql_dialect.jar; com.legend.ffi.Lite,
 * com.legend.ffi.RustDialect and com.legend.sql.dialect.RustDialects are ABSENT; no core_rust jar on the class path, no
 * -Dlegend.lite.library. No overlay class is read: a host operation's JSON (SEAM.md section 4, the encoding
 * core_rust's RustDialectJson writes) is read here, by {@link #operation}.
 */
public final class OpsArms {

    private OpsArms() {
    }

    static final List<String> DIALECTS = List.of("DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks",
            "ClickHouse", "BigQuery", "Snowflake", "MariaDb", "MySql", "MongoDb");

    /** legend-engine's door's H2 (main's edge.PureText.ENGINE_CONNECTION_DATA, as ReAnswer.java's ENGINE_SETTINGS). */
    static final String ENGINE = "{\"settings\":[[\"MODE\",\"LEGACY\"],[\"DEFAULT_NULL_ORDERING\",\"HIGH\"]]}";

    private static final Json.Config DEEP = new Json.Config(1 << 20);

    // ==================================================================
    // main's 41 SqlDialect methods, each by the seam op or the fact that answers it
    // ==================================================================

    /** {@code name(parameter types)} -> the op (or {@code fact <name>}) that holds it to main's Java. */
    static final Map<String, String> METHODS = new TreeMap<>();

    static {
        METHODS.put("floatLiteralKind()", "fact floatLiteralKind");
        METHODS.put("render(SqlQuery)", "query.render (the frozen files)");
        METHODS.put("renderInline(SqlQuery)", "query.renderInline (inline-answers.tsv)");
        // main's at e1ec68ff6f (stage R, T4): mode `alone`
        METHODS.put("renderAlone(SqlQuery)", "query.renderAlone (alone-answers.tsv)");
        METHODS.put("renderStatement(SqlQuery)", "query.renderStatement (the frozen files)");
        METHODS.put("sessionSetup()", "fact sessionSetup");
        METHODS.put("repeatableSessionSetup()", "fact testSessionSetup");
        METHODS.put("timestampColumnDigits()", "fact timestampColumnDigits");
        METHODS.put("finestTimestampDigits()", "fact finestTimestampDigits");
        METHODS.put("raiseReadBack()", "fact raiseReadBack");
        METHODS.put("databaseSettings()", "fact databaseSettings");
        METHODS.put("deliver(DataPayload)", "deliver (the frozen files)");
        METHODS.put("inlineRows(DataPayload)", "inlineRows");
        METHODS.put("physicalName(String)", "physicalName");
        METHODS.put("storedName(String,boolean)", "storedName");
        METHODS.put("csvLoad(LoadCsv)", "csvLoad (the frozen files)");
        METHODS.put("relational()", "fact relational");
        METHODS.put("inProcess()", "fact inProcess");
        METHODS.put("dropsStagedTablesWithTheirTransaction()", "fact dropsStagedTablesWithTheirTransaction");
        METHODS.put("writesEachReadOfAWithAgain()", "fact writesEachReadOfAWithAgain");
        METHODS.put("stagesSharedRelations()", "fact stagesSharedRelations");
        METHODS.put("wireTypeName(String)", "wireTypeName");
        METHODS.put("typingWireName(String)", "typingWireName");
        METHODS.put("deliversOwn(SqlType,String)", "deliversOwn");
        METHODS.put("keysSnapshot()", "fact keysSnapshot");
        METHODS.put("resultColumnLimit()", "fact resultColumnLimit");
        METHODS.put("needsStaticPivot()", "fact needsStaticPivot");
        METHODS.put("inMemoryPath()", "fact inMemoryPath");
        METHODS.put("hostOperations()", "host.openDatabase, host.useDatabase, host.closeDatabase, host.statements, "
                + "host.transaction");
        METHODS.put("script(List)", "script");
        METHODS.put("scriptAbort()", "fact scriptAbort");
        METHODS.put("failureSavepoint()", "fact verdictSavepoint");
        METHODS.put("statementCharacterBudget()", "fact fusedStatementBudget");
        METHODS.put("unionMemberBudget()", "fact fusedMembers");
        METHODS.put("render(SqlDdl)", "ddl.render (the frozen files)");
        METHODS.put("render(SqlDml)", "dml.render (the frozen files)");
        METHODS.put("renderStatement(SqlDml)", "dml.renderStatement (the frozen files)");
        METHODS.put("insertColumnName(String,boolean)", "insertColumnName");
        METHODS.put("catalogType(Column)", "catalogType");
        METHODS.put("catalogColumnsQuery(String,String)", "catalogColumnsQuery");
        METHODS.put("bareNameReaches(String)", "bareNameReaches");
        METHODS.put("copySelectList(List)", "copySelectList");
    }

    /** main's SqlDialect's instance methods are exactly the table's: a method main adds is an error here. */
    static void checkMethods() {
        Set<String> mains = new TreeSet<>();
        for (Method m : SqlDialect.class.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.isSynthetic() || !Modifier.isPublic(m.getModifiers())) {
                continue;
            }
            List<String> ps = new ArrayList<>();
            for (Class<?> p : m.getParameterTypes()) {
                ps.add(p.getSimpleName());
            }
            mains.add(m.getName() + "(" + String.join(",", ps) + ")");
        }
        if (!mains.equals(METHODS.keySet())) {
            Set<String> unmapped = new TreeSet<>(mains);
            unmapped.removeAll(METHODS.keySet());
            Set<String> gone = new TreeSet<>(METHODS.keySet());
            gone.removeAll(mains);
            String text = "main's SqlDialect is not the table's: unmapped " + unmapped + ", gone " + gone;
            // STAGE R (the resync with main at e1ec68ff6f, R3): before the re-freeze maps main's new members, the
            // frozen lines are answered again with -Dopsarms.unmapped=report, which prints the list and goes on. Never
            // for `make`: the table is what `make` writes lines for.
            if ("report".equals(System.getProperty("opsarms.unmapped"))) {
                System.err.println("REPORT (not an error, -Dopsarms.unmapped=report): " + text);
                return;
            }
            throw new IllegalStateException(text);
        }
    }

    // ==================================================================
    // main
    // ==================================================================

    public static void main(String[] args) throws Exception {
        if (args[0].equals("make") && System.getProperty("opsarms.unmapped") != null) {
            throw new IllegalArgumentException("make writes the table's lines: it takes no -Dopsarms.unmapped");
        }
        checkMethods();
        switch (args[0]) {
            case "make" -> make(Path.of(args[1]));
            case "answer" -> answerAgain(Path.of(args[1]), Path.of(args[2]));
            case "derive" -> derive(Path.of(args[1]), Path.of(args[2]), Arrays.asList(args).subList(3, args.length));
            case "alone" -> alone(Path.of(args[1]), Arrays.asList(args).subList(2, args.length));
            case "depth" -> depth(Path.of(args[1]));
            case "hostops" -> hostops(Path.of(args[1]), Path.of(args[2]));
            case "catalog" -> catalog(Path.of(args[1]), args.length > 2 ? Path.of(args[2]) : null);
            case "size" -> size(Path.of(args[1]), Integer.parseInt(args[2]));
            default -> throw new IllegalArgumentException("make, answer, derive, alone, catalog or depth, not " + args[0]);
        }
    }

    private static final Map<String, Integer> PER_OP = new TreeMap<>();
    private static final Map<String, Integer> INPUTS_PER_OP = new TreeMap<>();
    private static final Set<String> SEEN = new HashSet<>();

    static void make(Path out) throws IOException {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, List<Object>> e : inputs().entrySet()) {
            String op = e.getKey();
            INPUTS_PER_OP.put(op, e.getValue().size());
            for (String config : configs(op)) {
                String dialect = config.substring(0, config.indexOf('\t'));
                String c = config.substring(config.indexOf('\t') + 1);
                if (!ofDialect(op, dialect)) {
                    continue;
                }
                for (Object mir : e.getValue()) {
                    String text = Json.toCompact(mir);
                    if (!SEEN.add(dialect + "\t" + c + "\t" + op + "\t" + text)) {
                        throw new IllegalStateException("an input twice: " + op + " " + text);
                    }
                    lines.add(line(dialect, c, op, Json.parse(text, DEEP), text));
                    PER_OP.merge(op, 1, Integer::sum);
                }
            }
        }
        Files.write(out, lines, StandardCharsets.UTF_8);
        System.out.println("OpsArms make: " + lines.size() + " lines");
        for (Map.Entry<String, Integer> e : PER_OP.entrySet()) {
            System.out.println("  op " + e.getKey() + ": " + INPUTS_PER_OP.get(e.getKey()) + " inputs, " + e.getValue()
                    + " lines");
        }
        for (Map.Entry<String, String> e : METHODS.entrySet()) {
            System.out.println("  method " + e.getKey() + " -> " + e.getValue());
        }
    }

    /** The (dialect, config) pairs an op is asked of: every product dialect, and H2 with legend-engine's settings;
     *  the facts also of H2 made with other settings lists (and the empty one, which main's constructor refuses). */
    static List<String> configs(String op) {
        List<String> out = new ArrayList<>();
        for (String d : DIALECTS) {
            out.add(d + "\tnull");
            if (d.equals("H2") && !op.startsWith("h2.")) {
                out.add(d + "\t" + ENGINE);
                if (op.equals("seamFacts") || op.equals("lexicon")) {
                    out.add(d + "\t{\"settings\":[[\"MODE\",\"REGULAR\"],[\"DEFAULT_NULL_ORDERING\",\"LOW\"]]}");
                    out.add(d + "\t{\"settings\":[[\"MODE\",\"REGULAR\"]]}");
                    out.add(d + "\t{\"settings\":[[\"MODE\",\"LEGACY\"]]}");
                    out.add(d + "\t{\"settings\":[[\"DEFAULT_NULL_ORDERING\",\"HIGH\"]]}");
                    out.add(d + "\t{\"settings\":[[\"MODE\",\"PostgreSQL\"],[\"DATABASE_TO_UPPER\",\"FALSE\"]]}");
                    out.add(d + "\t{\"settings\":[]}");
                }
            }
        }
        return out;
    }

    /** The ops of one class's own tables are asked of that class alone. */
    static boolean ofDialect(String op, String dialect) {
        return switch (op) {
            case "duckdb.tables", "catalogRefused" -> dialect.equals("DuckDb");
            case "catalogTypes" -> dialect.equals("DuckDb") || dialect.equals("Postgres");
            // DdlSpelling's members are static: asked once, under DuckDb's name
            case "ddlSpelling.engineText", "ddlSpelling.sized", "ddlSpelling.scaled", "ddlSpelling.unspelled",
                    "quotedIdentifier" -> dialect.equals("DuckDb");
            case "operandsInAQuery" -> dialect.equals("Postgres") || dialect.equals("SQLite");
            case "h2.settings", "h2.freedByTheEngine" -> dialect.equals("H2");
            case "duckdb.joinCondition" -> dialect.equals("DuckDb");
            // CatalogModel.sqlIdent takes no dialect: asked once, under DuckDb's name
            case "catalogModel.sqlIdent" -> dialect.equals("DuckDb");
            default -> true;
        };
    }

    static void answerAgain(Path in, Path out) throws IOException {
        int n = 0;
        int same = 0;
        int unaskable = 0;
        BufferedWriter u = null;
        try (BufferedReader r = Files.newBufferedReader(in, StandardCharsets.UTF_8);
                BufferedWriter w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            for (String l = r.readLine(); l != null; l = r.readLine()) {
                Json.Obj o = (Json.Obj) Json.parse(l, DEEP);
                String why = unaskable(o.getString("op"), o.get("mir"));
                if (why != null) {
                    if (u == null) {
                        u = Files.newBufferedWriter(Path.of(out + ".unaskable.jsonl"), StandardCharsets.UTF_8);
                    }
                    u.write("{\"reason\":" + Json.toCompact(why) + ",\"line\":" + l + "}\n");
                    unaskable++;
                    continue;
                }
                String again = line(o.getString("dialect"), Json.toCompact(o.get("config")), o.getString("op"),
                        o.get("mir"), rawMir(l));
                w.write(again);
                w.write('\n');
                n++;
                if (again.equals(l)) {
                    same++;
                }
            }
        }
        if (u != null) {
            u.close();
        }
        System.out.println("OpsArms answer: " + n + " lines, " + same + " as they were, " + (n - same) + " moved"
                + (unaskable == 0 ? "" : "; " + unaskable + " NOT ASKABLE of this main, left out (" + out
                        + ".unaskable.jsonl)"));
    }

    /** STAGE R (R3): why this main cannot be asked {@code op} of {@code mir}, or null. A member whose parameters are not
     *  the frozen input's has NO answer of main's for it: such a line is left out of an answered file and written beside
     *  it ({@code OUT.unaskable.jsonl}) -- the dumper's own "X has no readsStored" was frozen as main's refusal
     *  otherwise (at e1ec68ff6f {@code readsStored} takes {@code (NameQuoting named, ColumnType t)}; the frozen inputs
     *  are a column type alone). */
    static String unaskable(String op, Json.Node mir) {
        if (op.equals("readsStored") && !(mir instanceof Json.Obj o && o.getOr("named", null) != null)
                && !declares(com.legend.sql.dialect.AnsiSqlRenderer.class, "readsStored", SqlDdl.ColumnType.class)) {
            return "readsStored takes (NameQuoting, ColumnType) at this main: an input with no `named` cannot be asked";
        }
        return null;
    }

    static boolean declares(Class<?> c, String name, Class<?>... types) {
        try {
            c.getDeclaredMethod(name, types);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    static String line(String dialect, String config, String op, Json.Node mir, String mirText) {
        return "{\"dialect\":" + Json.toCompact(dialect) + ",\"config\":" + config + ",\"fresh\":true,\"op\":"
                + Json.toCompact(op) + ",\"kind\":" + Json.toCompact(kindOf(op, mir)) + ",\"mir\":" + mirText
                + ",\"answer\":" + answer(dialect, config, op, mir) + "}";
    }

    static String kindOf(String op, Json.Node mir) {
        if (mir instanceof Json.Str) {
            return "String";
        }
        return switch (op) {
            case "seamFacts", "lexicon", "catalogTypes", "catalogRefused", "duckdb.tables", "host.transaction",
                    "finestTimestampDigits", "operandsInAQuery", "h2.freedByTheEngine" -> op;
            case "inlineRows" -> "Deliver";
            case "query.renderInline" -> "SqlSelect";
            default -> "Args";
        };
    }

    // ==================================================================
    // the answer of a fresh dialect of main's class
    // ==================================================================

    static String answer(String dialect, String config, String op, Json.Node mir) {
        try {
            SqlDialect d = fresh(dialect, config);
            return "{\"ok\":" + Json.toCompact(answerOf(d, op, mir)) + "}";
        } catch (RuntimeException e) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("throws", e.getClass().getName());
            m.put("message", String.valueOf(e.getMessage()));
            return Json.toCompact(m);
        }
    }

    static SqlDialect fresh(String dialect, String config) {
        if (!config.equals("null")) {
            if (!dialect.equals("H2")) {
                throw new IllegalStateException("a settings configuration for " + dialect + ": only H2 takes settings");
            }
            List<SqlDialect.Setting> settings = new ArrayList<>();
            Json.Obj o = (Json.Obj) Json.parse(config, DEEP);
            if (!o.fields().keySet().equals(Set.of("settings"))) {
                throw new IllegalStateException("a configuration's keys " + o.fields().keySet() + ": only settings");
            }
            for (Json.Node n : o.getArr("settings").items()) {
                List<Json.Node> pair = ((Json.Arr) n).items();
                settings.add(new SqlDialect.Setting(((Json.Str) pair.get(0)).value(), ((Json.Str) pair.get(1)).value()));
            }
            return new com.legend.sql.dialect.H2(settings);
        }
        try {
            Class<?> c = Class.forName("com.legend.sql.dialect." + dialect);
            return (SqlDialect) c.getDeclaredConstructor().newInstance();
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException re ? re : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("no fresh " + dialect + ": " + e, e);
        }
    }

    /** The op's answer as the seam's JSON value (SEAM.md section 3). */
    static Object answerOf(SqlDialect d, String op, Json.Node mir) {
        return switch (op) {
            case "seamFacts" -> facts(d);
            case "finestTimestampDigits" -> d.finestTimestampDigits();
            case "physicalName" -> d.physicalName(string(mir));
            case "storedName" -> d.storedName(obj(mir).getString("name"), obj(mir).getBool("declaredQuoted"));
            case "insertColumnName" -> d.insertColumnName(obj(mir).getString("name"),
                    obj(mir).getBool("declaredQuoted"));
            case "tableName" -> {
                Json.Obj q = obj(mir).getObj("quoting");
                yield protectedCall(d, "tableName", new Class<?>[] {String.class, NameQuoting.class},
                        obj(mir).getString("name"), new NameQuoting(q.getBool("schema"), q.getBool("table")));
            }
            case "wireTypeName" -> d.wireTypeName(stringOrNull(mir));
            case "typingWireName" -> d.typingWireName(stringOrNull(mir));
            case "deliversOwn" -> d.deliversOwn(MirJson.readType(obj(mir).getObj("label")), obj(mir).getString("wire"));
            case "script" -> d.script(strings(mir));
            case "catalogType" -> catalogTypeJson(d.catalogType(column(obj(mir))));
            case "catalogColumnsQuery" -> d.catalogColumnsQuery(obj(mir).getString("schema"),
                    obj(mir).getString("table"));
            case "bareNameReaches" -> d.bareNameReaches(string(mir));
            case "copySelectList" -> {
                List<CatalogModel.Conversion> cs = new ArrayList<>();
                for (Json.Node n : ((Json.Arr) mir).items()) {
                    cs.add(new CatalogModel.Conversion(obj(n).getString("column"), obj(n).getString("sql")));
                }
                yield d.copySelectList(cs);
            }
            case "readsStored" -> {
                if (obj(mir).getOr("named", null) == null) {
                    yield protectedCall(d, "readsStored", new Class<?>[] {SqlDdl.ColumnType.class},
                            MirJson.readColumnType(obj(mir)));
                }
                // main at e1ec68ff6f: (NameQuoting named, ColumnType t); the input {"named":{schema,table[,in]},"type":..}
                Json.Obj q = obj(mir).getObj("named");
                Json.Node in = q.getOr("in", null);
                yield protectedCall(d, "readsStored", new Class<?>[] {NameQuoting.class, SqlDdl.ColumnType.class},
                        new NameQuoting(q.getBool("schema"), q.getBool("table"), in instanceof Json.Obj io
                                ? new NameQuoting.Catalog(io.getString("name"), io.getString("schema")) : null),
                        MirJson.readColumnType(obj(mir).getObj("type")));
            }
            case "host.openDatabase" -> d.hostOperations().openDatabase(string(mir));
            case "host.useDatabase" -> d.hostOperations().useDatabase(string(mir));
            case "host.closeDatabase" -> d.hostOperations().closeDatabase(string(mir));
            case "host.statements" -> d.hostOperations().statements(operation(obj(mir)));
            case "host.transaction" -> {
                HostOperations.TransactionStatements t = d.hostOperations().transaction();
                yield t == null ? null : map("begin", t.begin(), "commit", t.commit(), "rollback", t.rollback());
            }
            case "lexicon" -> lexiconJson(lexiconOf(d));
            case "catalogTypes" -> catalogTypes(staticField(d, "CATALOG_TYPES"));
            case "catalogRefused" -> new LinkedHashMap<>((Map<?, ?>) staticField(d, "CATALOG_REFUSED"));
            case "duckdb.tables" -> map("lexicon", lexiconJson((Lexicon) staticField(d, "LEXICON")), "catalogTypes",
                    catalogTypes(staticField(d, "CATALOG_TYPES")), "catalogRefused",
                    new LinkedHashMap<>((Map<?, ?>) staticField(d, "CATALOG_REFUSED")));
            case "ddlSpelling.engineText" -> DdlSpelling.engineText(MirJson.readColumnType(obj(mir)));
            case "ddlSpelling.sized" -> DdlSpelling.sized((SqlDdl.ColumnType.Sized) MirJson.readColumnType(obj(mir)));
            case "ddlSpelling.scaled" -> DdlSpelling.scaled((SqlDdl.ColumnType.Scaled) MirJson.readColumnType(obj(mir)));
            case "inlineRows" -> MirJson.source(d.inlineRows(payload(obj(mir))));
            case "quotedIdentifier" -> {
                String quote = obj(mir).getString("quote");
                yield staticCall(AnsiSqlRenderer.class, "quotedIdentifier", new Class<?>[] {String.class, char.class},
                        obj(mir).getString("name"), quote.charAt(0));
            }
            case "operandsInAQuery" -> {
                List<String> names = new ArrayList<>();
                for (Object fn : (Set<?>) declaredStatic(d.getClass(), "OPERANDS_IN_A_QUERY")) {
                    names.add(((Enum<?>) fn).name());
                }
                yield names;
            }
            case "ddlSpelling.unspelled" -> DdlSpelling.unspelled(SqlDdl.ColumnType.Kind.valueOf(
                    obj(mir).getString("kind"))).getMessage();
            case "h2.settings" -> {
                List<SqlDialect.Setting> required = new ArrayList<>();
                for (Json.Node n : obj(mir).getArr("settings").items()) {
                    List<Json.Node> pair = ((Json.Arr) n).items();
                    required.add(new SqlDialect.Setting(string(pair.get(0)), string(pair.get(1))));
                }
                yield databaseSettings(com.legend.sql.dialect.H2.settings(required));
            }
            case "h2.freedByTheEngine" -> {
                Set<String> words = new TreeSet<>();
                for (Object w : (Set<?>) declaredStatic(d.getClass(), "FREED_BY_THE_ENGINE")) {
                    words.add((String) w);
                }
                yield new ArrayList<>(words);
            }
            case "duckdb.joinCondition" -> {
                com.legend.sql.SqlExpr on = MirJson.readExpr(obj(mir).getObj("on"));
                Object out = protectedCall(d, "joinCondition", new Class<?>[] {SqlSource.Join.Kind.class,
                        com.legend.sql.SqlExpr.class}, SqlSource.Join.Kind.valueOf(obj(mir).getString("kind")), on);
                // the same object: the ON kept as it came
                yield out == on ? map("kept", true) : map("kept", false, "on", MirJson.expr((com.legend.sql.SqlExpr) out));
            }
            case "query.renderInline" -> d.renderInline(MirJson.readQuery(obj(mir)));
            // CatalogModel's statics (stage S step S4, the coordinator's call 4): the seam's catalogModel.* ops
            case "catalogModel.sqlIdent" -> staticCall(CatalogModel.class, "sqlIdent", new Class<?>[] {String.class},
                    string(mir));
            case "catalogModel.ident" -> staticCall(CatalogModel.class, "ident",
                    new Class<?>[] {String.class, SqlDialect.class}, string(mir), d);
            case "catalogModel.copyConversions" -> conversionsJson(CatalogModel.copyConversions(
                    columns(obj(mir).getArr("columns")), d));
            case "catalogModel.database" -> {
                Json.Obj o = obj(mir);
                yield databaseJson(CatalogModel.database(o.getString("path"), stringOrNull(o.get("schema")),
                        o.getString("table"), columns(o.getArr("columns")), d, o.getBool("convertible")), null);
            }
            case "catalogModel.several" -> {
                Json.Obj o = obj(mir);
                List<CatalogModel.Table> tables = new ArrayList<>();
                for (Json.Node n : o.getArr("tables").items()) {
                    Json.Obj t = obj(n);
                    tables.add(new CatalogModel.Table(stringOrNull(t.get("schema")), t.getString("table"),
                            columns(t.getArr("columns")), t.getBool("convertible")));
                }
                CatalogModel.Several several = CatalogModel.database(o.getString("path"), tables, d);
                List<Object> each = new ArrayList<>();
                for (CatalogModel.Database db : several.tables()) {
                    // the seam writes the whole Database's text once: each table's `text` IS it (held here)
                    each.add(databaseJson(db, several.text()));
                }
                yield map("text", several.text(), "tables", each);
            }
            default -> throw new IllegalStateException("no op " + op);
        };
    }

    static Map<String, Object> databaseSettings(SqlDialect.DatabaseSettings ds) {
        List<Object> required = new ArrayList<>();
        for (SqlDialect.Setting x : ds.required()) {
            required.add(map("name", x.name(), "value", x.value()));
        }
        return map("required", required, "readBack", ds.readBack());
    }

    /** A static member main keeps to its package (a same-package test's, which the overlay's shadow answers by the
     *  seam). */
    static Object declaredStatic(Class<?> c, String name) {
        try {
            java.lang.reflect.Field f = c.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(c.getSimpleName() + " has no " + name, e);
        }
    }

    static Object staticCall(Class<?> c, String name, Class<?>[] types, Object... args) {
        try {
            Method m = c.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m.invoke(null, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(c.getSimpleName() + " has no " + name, e);
        }
    }

    /** The facts object, as rust/lite-dialect/src/seam.rs's `facts` writes it, each from main's method. */
    static Map<String, Object> facts(SqlDialect d) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("relational", d.relational());
        f.put("inProcess", d.inProcess());
        f.put("dropsStagedTablesWithTheirTransaction", d.dropsStagedTablesWithTheirTransaction());
        f.put("needsStaticPivot", d.needsStaticPivot());
        f.put("inMemoryPath", d.inMemoryPath());
        f.put("scriptAbort", d.scriptAbort());
        f.put("sessionSetup", d.sessionSetup());
        f.put("keysSnapshot", refusedOr(() -> d.keysSnapshot().name()));
        f.put("resultColumnLimit", refusedOr(d::resultColumnLimit));
        SqlDialect.Savepoint s = d.failureSavepoint();
        f.put("verdictSavepoint", s == null ? null
                : map("set", s.set(), "rollbackTo", s.rollbackTo(), "release", s.release()));
        f.put("fusedStatementBudget", d.statementCharacterBudget());
        f.put("timestampColumnDigits", d.timestampColumnDigits());
        f.put("finestTimestampDigits", d.finestTimestampDigits());
        SqlDialect.RaiseReadBack r = d.raiseReadBack();
        f.put("raiseReadBack", r == null ? null : map("read", r.read(), "reset", r.reset()));
        SqlDialect.DatabaseSettings ds = d.databaseSettings();
        f.put("databaseSettings", ds == null ? null : databaseSettings(ds));
        f.put("writesEachReadOfAWithAgain", d.writesEachReadOfAWithAgain());
        f.put("stagesSharedRelations", d.stagesSharedRelations());
        f.put("testSessionSetup", d.repeatableSessionSetup());
        f.put("floatLiteralKind", d.floatLiteralKind().name());
        f.put("fusedMembers", d.unionMemberBudget());
        return f;
    }

    /** A fact a dialect refuses: {@code {"refused": {"kind", "message"}}}, the kind the seam's (SEAM.md section 5). */
    static Object refusedOr(java.util.function.Supplier<Object> fact) {
        try {
            return fact.get();
        } catch (RuntimeException e) {
            String kind = switch (e.getClass().getName()) {
                case "com.legend.sql.DialectCapability" -> "DIALECT_CAPABILITY";
                case "java.lang.IllegalStateException" -> "ILLEGAL_STATE";
                case "java.lang.IllegalArgumentException" -> "ILLEGAL_ARGUMENT";
                case "java.lang.UnsupportedOperationException" -> "UNSUPPORTED_OPERATION";
                case "com.legend.error.NotImplementedException" -> "NOT_IMPLEMENTED";
                case "java.lang.NullPointerException" -> "NULL_POINTER";
                case "java.lang.ClassCastException" -> "CLASS_CAST";
                case "java.lang.IndexOutOfBoundsException" -> "INDEX_OUT_OF_BOUNDS";
                case "java.lang.NumberFormatException" -> "NUMBER_FORMAT";
                case "java.lang.StringIndexOutOfBoundsException" -> "STRING_INDEX_OUT_OF_BOUNDS";
                case "java.lang.ArithmeticException" -> "ARITHMETIC";
                case "java.util.NoSuchElementException" -> "NO_SUCH_ELEMENT";
                default -> "INTERNAL";
            };
            String message = kind.equals("INTERNAL") ? e.getClass().getName() + ": " + e.getMessage()
                    : String.valueOf(e.getMessage());
            return map("refused", map("kind", kind, "message", message));
        }
    }

    static Map<String, Object> catalogTypeJson(CatalogType t) {
        return map("read", t.read().name(), "declared", t.declared(), "conversion", t.conversion(), "reason",
                t.reason());
    }

    static Map<String, Object> catalogTypes(Object table) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : ((Map<?, ?>) table).entrySet()) {
            out.put((String) e.getKey(), catalogTypeJson((CatalogType) e.getValue()));
        }
        return out;
    }

    static Map<String, Object> lexiconJson(Lexicon l) {
        return map("quoteChar", String.valueOf(l.quoteChar()), "reservedWords",
                new ArrayList<>(new TreeSet<>(l.reservedWords())));
    }

    /** The lexicon the dialect's renderer was made with (AnsiSqlRenderer's private field). */
    static Lexicon lexiconOf(SqlDialect d) {
        try {
            java.lang.reflect.Field f = AnsiSqlRenderer.class.getDeclaredField("lexicon");
            f.setAccessible(true);
            return (Lexicon) f.get(d);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static Object staticField(SqlDialect d, String name) {
        try {
            return d.getClass().getField(name).get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(d.getClass().getSimpleName() + " has no " + name, e);
        }
    }

    /** A protected method of the dialect's renderer (AnsiSqlRenderer's), as the seam's provider-level ops ask it. */
    static Object protectedCall(SqlDialect d, String name, Class<?>[] types, Object... args) {
        for (Class<?> c = d.getClass(); c != null; c = c.getSuperclass()) {
            Method m;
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

    static List<CatalogModel.Column> columns(Json.Arr a) {
        List<CatalogModel.Column> out = new ArrayList<>();
        for (Json.Node n : a.items()) {
            out.add(column(obj(n)));
        }
        return out;
    }

    static List<Object> conversionsJson(List<CatalogModel.Conversion> conversions) {
        List<Object> out = new ArrayList<>();
        for (CatalogModel.Conversion c : conversions) {
            out.add(map("column", c.column(), "sql", c.sql()));
        }
        return out;
    }

    /** A table's reading as the seam writes it; {@code whole} (a table of several) is the text it must carry, which
     *  the seam then writes once beside the list. */
    static Map<String, Object> databaseJson(CatalogModel.Database db, String whole) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (whole == null) {
            out.put("text", db.text());
        } else if (!whole.equals(db.text())) {
            throw new IllegalStateException("a table of several whose text is not the whole Database's");
        }
        out.put("accessor", db.accessor());
        out.put("conversions", conversionsJson(db.conversions()));
        out.put("excluded", new ArrayList<>(db.excluded()));
        return out;
    }

    // ==================================================================
    // CatalogModel's Database writer (stage S step S4): constructed inputs reaching every arm, and the suite's calls
    // ==================================================================

    static Map<String, Object> col(String name, Json.Obj like, boolean notNull) {
        return map("name", name, "dataType", like.getString("dataType"), "logicalType",
                stringOrNull(like.get("logicalType")), "precision", intOrNull(like.get("precision")), "scale",
                intOrNull(like.get("scale")), "notNull", notNull);
    }

    /** {@code catalog OUT [SUITE]}: per configuration, main's own {@code catalogType} answers over the catalog inputs
     *  of ops-arms pick the columns (one per distinct reading, and the first refused ones); the inputs are those
     *  columns alone and together, both sources, NOT NULL, every name shape as a column / table / schema, every
     *  refusal of the writer in each order two can meet, Databases of several tables; then SUITE's lines (the suite's
     *  own calls, saved by the capture as {@code {"dialect","op","mir"}}), distinct, answered by a fresh dialect. */
    static void catalog(Path out, Path suite) throws IOException {
        List<String> lines = new ArrayList<>();
        List<String> shapes = new ArrayList<>(shapes());
        shapes.addAll(List.of("", "a(b", "a)b", "a{b", "a}b", "a|b", "a;b", "a=b", "a\rb", "Orders", "orders",
                "Order Items", "my schema", "total \"pnl\" 2024", "a\\b", "%s", "x%sy"));
        for (String name : shapes) {
            add(lines, "DuckDb", "null", "catalogModel.sqlIdent", name);
        }
        List<Object> catalog = catalogColumns();
        for (String config : configs("catalogModel.database")) {
            String dialect = config.substring(0, config.indexOf('\t'));
            String c = config.substring(config.indexOf('\t') + 1);
            SqlDialect d = fresh(dialect, c);
            // the columns: one per distinct reading main's dialect gives, and the first refused ones
            Map<String, Json.Obj> readings = new LinkedHashMap<>();
            List<Json.Obj> refused = new ArrayList<>();
            for (Object column : catalog) {
                Json.Obj o = obj(Json.parse(Json.toCompact(column), DEEP));
                try {
                    CatalogType t = d.catalogType(column(o));
                    readings.putIfAbsent(t.read() + "|" + t.declared() + "|" + t.conversion(), o);
                } catch (RuntimeException e) {
                    if (refused.size() < 6) {
                        refused.add(o);
                    }
                }
            }
            List<Json.Obj> read = new ArrayList<>(readings.values());
            List<Json.Obj> every = new ArrayList<>(read);
            every.addAll(refused);
            for (String name : shapes) {
                add(lines, dialect, c, "catalogModel.ident", name);
            }
            Json.Obj plain = read.isEmpty() ? every.get(0) : read.get(0);
            for (Json.Obj o : every) {
                for (boolean notNull : new boolean[] {false, true}) {
                    List<Object> one = List.of(col("c", o, notNull));
                    add(lines, dialect, c, "catalogModel.copyConversions", map("columns", one));
                    for (boolean convertible : new boolean[] {false, true}) {
                        add(lines, dialect, c, "catalogModel.database", map("path", "t::DB", "schema", null, "table",
                                "T", "columns", one, "convertible", convertible));
                    }
                }
            }
            // every reading together, in both orders, under names that need the conversion's own quoting
            List<Object> together = new ArrayList<>();
            List<Object> named = new ArrayList<>();
            for (int i = 0; i < read.size(); i++) {
                together.add(col("c" + i, read.get(i), i % 2 == 0));
                named.add(col(shapes.get((i * 7) % shapes.size()) + " " + i, read.get(i), false));
            }
            List<Object> reversed = new ArrayList<>(together);
            java.util.Collections.reverse(reversed);
            List<List<Object>> sets = new ArrayList<>(List.of(together, reversed, named, List.of()));
            // refusals, in each order two can meet: a name twice (by case) before and after a refused column; a
            // refused column before and after a second one
            Map<String, Object> a = col("a", plain, false);
            Map<String, Object> upper = col("A", plain, true);
            sets.add(List.of(a, upper));
            sets.add(List.of(a, col("b", plain, false), a));
            sets.add(List.of(col("\u0130", plain, false), col("i\u0307", plain, false)));
            sets.add(List.of(col("STRASSE", plain, false), col("stra\u00dfe", plain, false)));
            sets.add(List.of(col("\u03a3", plain, false), col("\u03c2", plain, false), col("\u03c3", plain, false)));
            sets.add(List.of(col("\u038c\u03a3\u039f\u03a3", plain, false), col("\u03cc\u03c3\u03bf\u03c2", plain,
                    false)));
            if (!refused.isEmpty()) {
                Map<String, Object> bad = col("bad", refused.get(0), false);
                sets.add(List.of(a, bad, a));
                sets.add(List.of(a, a, bad));
                sets.add(List.of(bad, col("worse", refused.get(refused.size() - 1), false)));
                sets.add(List.of(a, bad));
            }
            for (Json.Obj o : read) {
                // each reading with a plain column beside it (a left-out column alone is the writer's own refusal)
                sets.add(List.of(col("x y", o, false), a));
                sets.add(List.of(col("x\"y", o, true), col("z%s", o, false)));
            }
            for (List<Object> columns : sets) {
                add(lines, dialect, c, "catalogModel.copyConversions", map("columns", columns));
                for (boolean convertible : new boolean[] {false, true}) {
                    for (String schema : Arrays.asList(null, "sales", "my schema", "Sales")) {
                        add(lines, dialect, c, "catalogModel.database", map("path", "t::DB", "schema", schema,
                                "table", "orders", "columns", columns, "convertible", convertible));
                    }
                }
            }
            // every name shape as a column's, a table's and a schema's name; other paths
            List<Object> two = List.of(a, col("b", plain, true));
            for (String name : shapes) {
                add(lines, dialect, c, "catalogModel.copyConversions", map("columns", List.of(col(name, plain, false))));
                add(lines, dialect, c, "catalogModel.database", map("path", "t::DB", "schema", null, "table", "T",
                        "columns", List.of(col(name, read.isEmpty() ? plain : read.get(read.size() - 1), false),
                                col("k k", plain, false)), "convertible", true));
                add(lines, dialect, c, "catalogModel.database", map("path", "t::DB", "schema", null, "table", name,
                        "columns", two, "convertible", true));
                add(lines, dialect, c, "catalogModel.database", map("path", "t::DB", "schema", name, "table", "T",
                        "columns", two, "convertible", false));
                add(lines, dialect, c, "catalogModel.database", map("path", "t::DB", "schema", name, "table", name,
                        "columns", List.of(), "convertible", false));
                add(lines, dialect, c, "catalogModel.several", map("path", "local::DB", "tables", List.of(map("schema",
                        name, "table", "T", "columns", two, "convertible", true), map("schema", null, "table", name,
                                "columns", two, "convertible", false), map("schema", name, "table", name, "columns",
                                        two, "convertible", true))));
            }
            for (String path : List.of("local::DB", "DB", "", "a::b::C", "x y", "t::\u00e9")) {
                add(lines, dialect, c, "catalogModel.database", map("path", path, "schema", "s", "table", "T",
                        "columns", two, "convertible", true));
            }
            // Databases of several tables: none; the default schema's tables first, then each schema's in the order
            // its first table came; a table twice (with and without a schema; a schema and a name that join to
            // another table's name); a later table's own refusal after and before a table given twice
            java.util.function.BiFunction<String, String, Map<String, Object>> t = (schema, name) -> map("schema",
                    schema, "table", name, "columns", together.isEmpty() ? two : together, "convertible",
                    name.length() % 2 == 0);
            Map<String, Object> none = map("schema", null, "table", "empty", "columns", List.of(), "convertible", true);
            List<List<Object>> several = new ArrayList<>();
            several.add(List.of());
            several.add(List.of(t.apply(null, "one")));
            several.add(List.of(t.apply("s1", "t1"), t.apply(null, "t2"), t.apply("s2", "t3"), t.apply("s1", "t4"),
                    t.apply(null, "t5"), t.apply("S1", "t1")));
            several.add(List.of(t.apply(null, "t"), t.apply(null, "t")));
            several.add(List.of(t.apply("s", "t"), t.apply(null, "u"), t.apply("s", "t")));
            several.add(List.of(t.apply("a", "b"), t.apply(null, "a.b")));
            several.add(List.of(t.apply(null, "a.b"), t.apply("a", "b")));
            several.add(List.of(t.apply(null, "t"), t.apply(null, "T")));
            several.add(List.of(t.apply(null, "t"), none, t.apply(null, "t")));
            several.add(List.of(t.apply(null, "t"), t.apply(null, "t"), none));
            several.add(List.of(t.apply("my schema", "Order Items"), t.apply("my schema", "x\"y"), t.apply("x\\y",
                    "select")));
            several.add(List.of(map("schema", null, "table", "r", "columns", reversed.isEmpty() ? two : reversed,
                    "convertible", false), map("schema", "s", "table", "n", "columns", named.isEmpty() ? two : named,
                            "convertible", true)));
            for (List<Object> tables : several) {
                add(lines, dialect, c, "catalogModel.several", map("path", "local::DB", "tables", tables));
            }
        }
        int constructed = lines.size();
        if (suite != null) {
            for (String l : new LinkedHashSet<>(Files.readAllLines(suite, StandardCharsets.UTF_8))) {
                Json.Obj o = obj(Json.parse(l, DEEP));
                String text = Json.toCompact(o.get("mir"));
                if (SEEN.add(o.getString("dialect") + "\tnull\t" + o.getString("op") + "\t" + text)) {
                    lines.add(line(o.getString("dialect"), "null", o.getString("op"), o.get("mir"), text));
                    PER_OP.merge(o.getString("op") + " (suite)", 1, Integer::sum);
                }
            }
        }
        Files.write(out, lines, StandardCharsets.UTF_8);
        System.out.println("OpsArms catalog: " + lines.size() + " lines (" + constructed + " constructed, "
                + (lines.size() - constructed) + " of the suite's that no constructed line is)");
        for (Map.Entry<String, Integer> e : PER_OP.entrySet()) {
            System.out.println("  op " + e.getKey() + ": " + e.getValue() + " lines");
        }
    }

    private static void add(List<String> lines, String dialect, String config, String op, Object mir) {
        if (!ofDialect(op, dialect)) {
            return;
        }
        String text = Json.toCompact(mir);
        if (SEEN.add(dialect + "\t" + config + "\t" + op + "\t" + text)) {
            lines.add(line(dialect, config, op, Json.parse(text, DEEP), text));
            PER_OP.merge(op, 1, Integer::sum);
        }
    }

    static CatalogModel.Column column(Json.Obj c) {
        return new CatalogModel.Column(c.getString("name"), c.getString("dataType"), stringOrNull(c.get("logicalType")),
                intOrNull(c.get("precision")), intOrNull(c.get("scale")), c.getBool("notNull"));
    }

    static SqlDialect.DataPayload payload(Json.Obj o) {
        SqlSource s = MirJson.readSource(o.getObj("source"));
        if (!(s instanceof SqlSource.SourceUrl u)) {
            throw new IllegalArgumentException("a payload's source is a sourceUrl, not " + s.getClass().getSimpleName());
        }
        return new SqlDialect.DataPayload(u, strings(o.get("elements")), o.getLong("boundBefore"), o.getBool("runValues"));
    }

    // ==================================================================
    // a host operation read from its JSON (SEAM.md section 4): main's records, made by their constructors
    // ==================================================================

    static HostOperation operation(Json.Obj o) {
        String op = o.getString("op");
        return switch (op) {
            case "relation" -> {
                List<CatalogModel.Column> convert = new ArrayList<>();
                if (o.getOr("convert", null) instanceof Json.Arr a) {
                    for (Json.Node n : a.items()) {
                        convert.add(column(obj(n)));
                    }
                }
                yield new HostOperation.MakeRelation(kind(o.getString("kind")), name(o.getObj("target")),
                        o.getOr("replace", null) instanceof Json.Bool b && b.value(), convert, source(o.getObj("from")));
            }
            case "insert" -> {
                List<HostOperation.Column> columns = new ArrayList<>();
                for (Json.Node n : o.getArr("columns").items()) {
                    columns.add(new HostOperation.Column(obj(n).getString("target"), obj(n).getString("from")));
                }
                yield new HostOperation.Insert(name(o.getObj("target")), columns, source(o.getObj("from")));
            }
            case "synthesize" -> {
                List<HostOperation.Formula> columns = new ArrayList<>();
                for (Json.Node n : o.getArr("columns").items()) {
                    columns.add(formula(obj(n)));
                }
                yield new HostOperation.Synthesize(name(o.getObj("target")), o.getLong("count"), columns);
            }
            case "drop" -> new HostOperation.Drop(kind(o.getString("kind")), name(o.getObj("target")));
            case "schema" -> new HostOperation.MakeSchema(stringOrNull(o.getOr("database", null)), o.getString("name"));
            case "dropSchema" -> new HostOperation.DropSchema(stringOrNull(o.getOr("database", null)),
                    o.getString("name"));
            case "count" -> new HostOperation.Count(source(o.getObj("from")));
            case "secret" -> new HostOperation.Secret(o.getString("name"), o.getString("scope"),
                    strings(o.get("fields")));
            case "setVariable" -> new HostOperation.SetVariable(o.getString("held"));
            case "resetVariable" -> new HostOperation.ResetVariable(o.getString("held"));
            case "dropSecret" -> new HostOperation.DropSecret(o.getString("name"));
            case "extensions" -> new HostOperation.Extensions(strings(o.get("names")));
            case "extensionRepository" -> new HostOperation.ExtensionRepository(o.getString("url"));
            case "extensionDirectory" -> new HostOperation.ExtensionDirectory(o.getString("folder"));
            case "fileSearchPath" -> new HostOperation.FileSearchPath(o.getString("folder"));
            case "transaction" -> new HostOperation.Transaction(switch (o.getString("step")) {
                case "begin" -> HostOperation.Transaction.Step.BEGIN;
                case "commit" -> HostOperation.Transaction.Step.COMMIT;
                case "rollback" -> HostOperation.Transaction.Step.ROLLBACK;
                default -> throw new IllegalStateException("a step " + o.getString("step"));
            });
            case "nameTaken" -> new HostOperation.NameTaken(o.getString("name"));
            case "relationExists" -> new HostOperation.RelationExists(name(o.getObj("name")));
            case "tablesIn" -> new HostOperation.TablesIn(stringOrNull(o.getOr("database", null)),
                    o.getString("schema"));
            case "schemaExists" -> new HostOperation.SchemaExists(stringOrNull(o.getOr("database", null)),
                    o.getString("schema"));
            case "currentDatabase" -> new HostOperation.CurrentDatabase();
            case "platform" -> new HostOperation.Platform();
            case "icebergManifestLists" -> new HostOperation.IcebergManifestLists(o.getString("url"));
            case "icebergManifests" -> new HostOperation.IcebergManifests(strings(o.get("lists")));
            case "icebergDataFiles" -> new HostOperation.IcebergDataFiles(o.getString("url"));
            default -> throw new IllegalStateException("no host operation " + op);
        };
    }

    static HostOperation.Kind kind(String k) {
        return switch (k) {
            case "table" -> HostOperation.Kind.TABLE;
            case "view" -> HostOperation.Kind.VIEW;
            default -> throw new IllegalStateException("a kind " + k);
        };
    }

    static HostOperation.Name name(Json.Obj n) {
        return new HostOperation.Name(stringOrNull(n.getOr("database", null)), stringOrNull(n.getOr("schema", null)),
                n.getString("name"), n.getOr("declared", null) instanceof Json.Bool b && b.value());
    }

    static HostOperation.Source source(Json.Obj s) {
        if (s.getOr("relation", null) instanceof Json.Obj r) {
            return new HostOperation.Source.Relation(name(r));
        }
        if (s.getOr("hostFile", null) instanceof Json.Obj f) {
            return new HostOperation.Source.HostFile(switch (f.getString("format")) {
                case "csv" -> HostOperation.FileFormat.CSV;
                case "csvText" -> HostOperation.FileFormat.CSV_TEXT;
                case "parquet" -> HostOperation.FileFormat.PARQUET;
                case "json" -> HostOperation.FileFormat.JSON;
                default -> throw new IllegalStateException("a format " + f.getString("format"));
            });
        }
        Json.Obj r = s.getObj("remote");
        Json.Obj l = r.getObj("location");
        HostOperation.Location location = l.getOr("url", null) instanceof Json.Str u
                ? new HostOperation.Location.Url(u.value()) : new HostOperation.Location.Variable(l.getString("variable"));
        return new HostOperation.Source.Remote(location, switch (r.getString("format")) {
            case "csv" -> HostOperation.RemoteFormat.CSV;
            case "parquet" -> HostOperation.RemoteFormat.PARQUET;
            case "iceberg" -> HostOperation.RemoteFormat.ICEBERG;
            default -> throw new IllegalStateException("a format " + r.getString("format"));
        });
    }

    static HostOperation.Formula formula(Json.Obj f) {
        String column = f.getString("column");
        return switch (f.getString("_type")) {
            case "cycle" -> {
                List<HostOperation.Literal> values = new ArrayList<>();
                for (Json.Node n : f.getArr("values").items()) {
                    values.add(new HostOperation.Literal(obj(n).getString("text"), obj(n).getBool("number")));
                }
                yield new HostOperation.Formula.Cycle(column, values, f.getLong("every"));
            }
            case "numbered" -> new HostOperation.Formula.Numbered(column, f.getString("prefix"), f.getInt("k"),
                    f.getLong("every"));
            case "spread" -> new HostOperation.Formula.Spread(column, new java.math.BigDecimal(f.getString("lo")),
                    new java.math.BigDecimal(f.getString("hi")), f.getInt("scale"), f.getLong("multiplier"));
            case "days" -> new HostOperation.Formula.Days(column, f.getString("from"), f.getString("to"),
                    f.getBool("seconds"), f.getLong("multiplier"));
            case "alternate" -> new HostOperation.Formula.Alternate(column, f.getLong("every"));
            default -> throw new IllegalStateException("a formula " + f.getString("_type"));
        };
    }

    // ==================================================================
    // the constructed inputs, by op
    // ==================================================================

    static Map<String, List<Object>> inputs() {
        Map<String, List<Object>> in = new LinkedHashMap<>();
        in.put("seamFacts", List.of(map()));
        in.put("lexicon", List.of(map()));
        in.put("catalogTypes", List.of(map()));
        in.put("catalogRefused", List.of(map()));
        in.put("duckdb.tables", List.of(map()));
        in.put("host.transaction", List.of(map()));
        in.put("operandsInAQuery", List.of(map()));
        in.put("h2.freedByTheEngine", List.of(map()));
        List<Object> quoted = new ArrayList<>();
        for (String name : shapes()) {
            for (String quote : List.of("\"", "`", "'", "[")) {
                quoted.add(map("name", name, "quote", quote));
            }
        }
        in.put("quotedIdentifier", quoted);
        List<Object> kinds = new ArrayList<>();
        for (SqlDdl.ColumnType.Kind k : SqlDdl.ColumnType.Kind.values()) {
            kinds.add(map("kind", k.name()));
        }
        in.put("ddlSpelling.unspelled", kinds);
        // H2.settings(required): one setting, two, a quote in a value, a name it does not report (the empty list is
        // `new H2(List.of())`'s refusal, the facts lines': main's method builds a statement the record then refuses)
        in.put("h2.settings", List.of(map("settings", List.of(List.of("MODE", "LEGACY"), List.of(
                "DEFAULT_NULL_ORDERING", "HIGH"))), map("settings", List.of(List.of("MODE", "REGULAR"), List.of(
                        "DEFAULT_NULL_ORDERING", "LOW"))), map("settings", List.of(List.of("MODE", "REGULAR"))),
                map("settings", List.of(List.of("MODE", "O'Brien"))), map("settings", List.of(List.of("m\u00e9",
                        "\u00fc"))), map("settings", List.of(List.of("", ""))), map("settings", List.of(List.of("A",
                                "1"), List.of("B", "2"), List.of("C", "3")))));

        List<String> names = names();
        in.put("physicalName", new ArrayList<>(names));
        List<Object> declared = new ArrayList<>();
        for (String n : names) {
            declared.add(map("name", n, "declaredQuoted", false));
            declared.add(map("name", n, "declaredQuoted", true));
        }
        in.put("storedName", declared);
        in.put("insertColumnName", declared);
        List<Object> tables = new ArrayList<>();
        for (String n : shapes()) {
            for (boolean schema : new boolean[] {false, true}) {
                for (boolean table : new boolean[] {false, true}) {
                    tables.add(map("name", n, "quoting", map("schema", schema, "table", table)));
                }
            }
        }
        in.put("tableName", tables);
        in.put("bareNameReaches", new ArrayList<>(shapes()));

        List<Object> wires = new ArrayList<>(wireNames());
        wires.add(null);
        in.put("wireTypeName", wires);
        in.put("typingWireName", wires);
        List<Object> owns = new ArrayList<>();
        for (SqlType label : labels()) {
            for (String wire : ownWires()) {
                owns.add(map("label", MirJson.type(label), "wire", wire));
            }
        }
        in.put("deliversOwn", owns);

        in.put("script", List.of(List.of(), List.of(""), List.of("SELECT 1"), List.of("SELECT 1", "SELECT 2"),
                List.of("SELECT 1;", "SELECT 2"), List.of("CREATE TABLE t (a INT)", "INSERT INTO t VALUES (1)",
                        "DROP TABLE t"), List.of("SELECT 'a;b'\nFROM t", ""), List.of(" ", ";"),
                List.of("SELECT '\u00e9\ud83d\ude00'")));

        in.put("catalogType", catalogColumns());
        List<Object> questions = new ArrayList<>();
        for (String schema : List.of("main", "Sales", "s'x", "a\"b", "", "\u00e9 x")) {
            for (String table : List.of("trades", "Order Items", "t'x", "a\"b", "", "T")) {
                questions.add(map("schema", schema, "table", table));
            }
        }
        in.put("catalogColumnsQuery", questions);
        in.put("copySelectList", List.of(List.of(), List.of(map("column", "at", "sql",
                "CAST(timezone('UTC', \"at\") AS TIMESTAMP)")), List.of(map("column", "at", "sql",
                "CAST(timezone('UTC', \"at\") AS TIMESTAMP)"), map("column", "big", "sql",
                "CAST(\"big\" AS DECIMAL(20,0))")), List.of(map("column", "a\"b", "sql", "x")),
                List.of(map("column", "", "sql", "")), List.of(map("column", "Order Items", "sql", "\"Order Items\"::TEXT"),
                        map("column", "Order Items", "sql", "1"))));

        List<Object> columnTypes = columnTypes();
        in.put("readsStored", columnTypes);
        in.put("ddlSpelling.engineText", columnTypes);
        List<Object> sized = new ArrayList<>();
        List<Object> scaled = new ArrayList<>();
        for (Object t : columnTypes) {
            String tag = (String) ((Map<?, ?>) t).get("_type");
            if (tag.equals("sized")) {
                sized.add(t);
            } else if (tag.equals("scaled")) {
                scaled.add(t);
            }
        }
        in.put("ddlSpelling.sized", sized);
        in.put("ddlSpelling.scaled", scaled);

        List<Object> databases = new ArrayList<>(List.of("db", "__project_6a7204567792bacd", "My Db", "a\"b", "a'b",
                "", "main", "memory", "select", "\u00e9", "x.y", "a`b", "a\\b", "UPPER", "1db"));
        in.put("host.openDatabase", databases);
        in.put("host.useDatabase", databases);
        in.put("host.closeDatabase", databases);
        in.put("host.statements", operations());
        return in;
    }

    /** The names' shapes: plain, folded, reserved, pre-quoted, quote-bearing, dotted, non-ASCII (the foldings SEAM.md
     *  section 6 says are each side's own Unicode: sharp s, final sigma, the dotted I), blank and control characters. */
    static List<String> shapes() {
        return List.of("a", "A", "abc", "Abc", "ABC", "_x", "x_1", "X_1", "1x", "x$y", "$x", "x y", "x.y", "S.T",
                "s.t.u", ".x", "x.", ".", "\"x\"", "\"X\"", "\"X y\"", "\"a\"\"b\"", "\"\"", "\"", "\"x", "x\"",
                "x\"y", "\"x\".\"y\"", "\"S.T\"", "`x`", "`a``b`", "x`y", "`", "[x]", "x'y", "'x'", "x\\y", "\"x\\y\"",
                "x\\\"y", "\u00e9", "\u00c9", "stra\u00dfe", "STRASSE", "Stra\u00dfe", "\u01c5", "\u038c\u03a3\u039f\u03a3",
                "\u03cc\u03c3\u03bf\u03c2", "\u0130", "\u0131", "I", "i", "\uff41", "x\ty", " x", "x ", " ", "\u0001x",
                "x\ny", "\ud83d\ude00", "\u540d\u524d", "x".repeat(300), "select", "Select", "SELECT", "date", "Date",
                "\"date\"", "\"select\"", "key", "order", "right", "RIGHT", "default", "main.t", "legend_stage_rowsA",
                "Sales.Order Items", "sales.orders", "SALES.ORDERS", "a.b.c", "x-y", "x/y", "x#y", "x@y", "x:y", "0",
                "9z", "_", "__b1", "t0", "T0", "true", "null", "NULL", "user", "table", "column", "value", "values",
                "\u00df", "\u1e9e", "\u01c4", "\u01c6", "\ufb01", "\u212a", "\u2126");
    }

    /** The shapes, and every reserved word of every dialect's lexicon (main's own tables, read here), as written, in
     *  upper case and capitalized. */
    static List<String> names() {
        Set<String> out = new LinkedHashSet<>(shapes());
        Set<String> words = new TreeSet<>();
        for (String d : DIALECTS) {
            words.addAll(lexiconOf(fresh(d, "null")).reservedWords());
        }
        words.addAll(lexiconOf(fresh("H2", ENGINE)).reservedWords());
        for (String w : words) {
            out.add(w);
            out.add(w.toUpperCase(java.util.Locale.ROOT));
            if (!w.isEmpty()) {
                out.add(w.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + w.substring(1));
            }
        }
        return new ArrayList<>(out);
    }

    /** Driver type names: each dialect's own spellings (the ones its wireTypeName folds), wrappers, cases, blanks. */
    static List<String> wireNames() {
        return List.of("", " ", "VARCHAR", "varchar", "Varchar", "VARCHAR(20)", "CHARACTER VARYING", "CHAR", "TEXT",
                "TINYTEXT", "MEDIUMTEXT", "LONGTEXT", "UUID", "uuid", "STRING", "String", "BOOLEAN", "BOOL", "bool",
                "BIT", "TINYINT", "SMALLINT", "INTEGER", "INT", "int4", "int8", "BIGINT", "BIGINT UNSIGNED", "HUGEINT",
                "INT64", "Int64", "Int32", "Int16", "Int8", "Int128", "UInt8", "UInt16", "UInt32", "UInt64", "Int256",
                "FLOAT", "float", "REAL", "DOUBLE", "DOUBLE PRECISION", "float8", "FLOAT64", "Float64", "Float32",
                "NUMERIC", "numeric", "NUMBER", "number", " NUMBER ", "Number", "DECIMAL", "DECIMAL(10,2)",
                "DECIMAL(38,0)", "Decimal(38, 10)", "Decimal64(4)", "BIGNUMERIC", "DECFLOAT", "DATE", "Date", "Date32",
                "TIME", "TIMESTAMP", "TIMESTAMP WITH TIME ZONE", "TIMESTAMP_NTZ", "TIMESTAMP_LTZ", "TIMESTAMPTZ",
                "DATETIME", "datetime", "DateTime", "DateTime64(6, 'UTC')", "DateTime64(9)", "JSON", "json", "JSONB",
                "VARIANT", "OBJECT", "ARRAY", "array", "MAP", "STRUCT", "ROW", "ROW(a bigint)", "Tuple(a Int64)",
                "Tuple(Int64, String)", "Nothing", "Nullable(Nothing)", "Nullable(Int64)", " Nullable(Int64) ",
                "Nullable( Int64 )", "Nullable(Nullable(Int64))", "Nullable(String)", "Nullable(DateTime64(6, 'UTC'))",
                "Nullable(Decimal(38, 10))", "Nullable(Tuple(a Int64))", "Nullable(", "Nullable()",
                "LowCardinality(String)", "Array(Nullable(Int64))", "Array(Int64)", "Map(String, Int64)",
                "ARRAY<INT64>", "STRUCT<a INT64>", "BYTES", "BLOB", "BINARY", "VARBINARY", "NULL", "null", "Null",
                "INTERVAL", "GEOGRAPHY", "ENUM", "OTHER", "stra\u00dfe", "\u00df", "\u0131nt", "\u0130NT", "i\u0307nt",
                "\ufb01xed", "TIMESTAMP(6)", "TIME(6)", "DATETIME(6)", "NUMBER(38,0)", "VARCHAR\t", "\tVARCHAR",
                "\u0001INT", "INT\u0000", "\u00a0INT", "INT8", "INT2", "INT4", "FLOAT4", "FLOAT8", "TEXT[]", "_int4",
                "character varying", "timestamp without time zone", "double precision", "MEDIUMINT", "YEAR", "SET");
    }

    static List<SqlType> labels() {
        List<SqlType> out = new ArrayList<>(Arrays.asList(SqlType.Scalar.values()));
        out.add(new SqlType.Decimal(10, 2));
        out.add(new SqlType.Decimal(38, 0));
        out.add(new SqlType.Decimal(38, 38));
        out.add(new SqlType.Decimal(39, 0));
        out.add(new SqlType.Decimal(76, 38));
        out.add(new SqlType.Decimal(77, 38));
        out.add(new SqlType.Decimal(18, 6));
        out.add(new SqlType.Array(SqlType.Scalar.BIGINT));
        out.add(new SqlType.Array(SqlType.Scalar.JSON));
        out.add(new SqlType.Array(new SqlType.Array(SqlType.Scalar.VARCHAR)));
        out.add(new SqlType.Map(SqlType.Scalar.VARCHAR, SqlType.Scalar.BIGINT));
        out.add(new SqlType.Struct(List.of(new SqlType.Struct.Field("a", SqlType.Scalar.BIGINT),
                new SqlType.Struct.Field("b", SqlType.Scalar.VARCHAR))));
        out.add(new SqlType.Struct(List.of()));
        out.add(new SqlType.Array(new SqlType.Struct(List.of(new SqlType.Struct.Field("a", SqlType.Scalar.BIGINT)))));
        return out;
    }

    /** The wires deliversOwn is asked at: the folded names each dialect's rule reads, and near misses. */
    static List<String> ownWires() {
        return List.of("", "NULL", "INTEGER", "BIGINT", "TINYINT", "SMALLINT", "HUGEINT", "BIGINT UNSIGNED", "DOUBLE",
                "FLOAT", "VARCHAR", "DATE", "TIMESTAMP", "TIME", "BOOLEAN", "JSON", "ARRAY", "OBJECT", "STRUCT", "MAP",
                "VARIANT", "DECIMAL", "DECIMAL(38,0)", "DECIMAL(10,0)", "DECIMAL(10,2)", "DECIMAL(18,6)",
                "DECIMAL(38,38)", "DECIMAL(39,0)", "DECIMAL(76,38)", "DECIMAL(10, 2)", "DECIMAL(,0)", "DECIMAL(10,)",
                "DECIMAL(x,0)", "DECIMAL(", "BIGNUMERIC", "NUMERIC", "null", "json", "Array", "decimal(10,0)",
                "DECIMAL(10,0) ", "TEXT", "BLOB");
    }

    /** Catalog columns: every canonical type of DuckDB's and Postgres's tables, of DuckDB's refused ones and of each
     *  rule table's aliases (read from main's own statics), in upper and lower case, with the logical types and the
     *  precisions and scales the rules read; types no table names; DECIMAL with and without its numbers. */
    static List<Object> catalogColumns() {
        Set<String> types = new LinkedHashSet<>();
        for (String d : List.of("DuckDb", "Postgres")) {
            SqlDialect dialect = fresh(d, "null");
            types.addAll(((Map<?, ?>) staticField(dialect, "CATALOG_TYPES")).keySet().stream().map(String::valueOf)
                    .toList());
            Object rules = staticField(dialect, "CATALOG_RULES");
            try {
                for (String component : List.of("types", "aliases", "refused")) {
                    try {
                        Object table = rules.getClass().getMethod(component).invoke(rules);
                        if (table instanceof Map<?, ?> m) {
                            types.addAll(m.keySet().stream().map(String::valueOf).toList());
                        }
                    } catch (NoSuchMethodException e) {
                        // the record names its components otherwise: the tables above hold the types
                    }
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        types.addAll(((Map<?, ?>) staticField(fresh("DuckDb", "null"), "CATALOG_REFUSED")).keySet().stream()
                .map(String::valueOf).toList());
        types.addAll(List.of("DECIMAL", "DECIMAL(10,2)", "DECIMAL(18,3)", "NUMERIC", "numeric", "NUMERIC(10,2)",
                "FROB", "", " ", "INTEGER[]", "VARCHAR[]", "STRUCT(a INTEGER)", "MAP(VARCHAR, INTEGER)",
                "UNION(a INTEGER, b VARCHAR)", "ENUM('a', 'b')", "ENUM", "USER-DEFINED", "ARRAY", "COMPOSITE", "RANGE",
                "int4", "bool", "text", "timestamptz", "timestamp", "json", "jsonb", "bytea", "_int4", "citext",
                "TIMESTAMP WITH TIME ZONE", "timestamp with time zone", "stra\u00dfe", "\u0131nteger", "i\u0307nteger",
                "\ufb01", "varchar", "Varchar", " VARCHAR ", "VARCHAR(20)"));
        Set<String> all = new LinkedHashSet<>();
        for (String t : types) {
            all.add(t);
            all.add(t.toLowerCase(java.util.Locale.ROOT));
            all.add(t.toUpperCase(java.util.Locale.ROOT));
        }
        List<Object> out = new ArrayList<>();
        for (String t : all) {
            for (String logical : new LinkedHashSet<>(Arrays.asList(null, t, "DECIMAL", "ENUM", "LIST", "STRUCT",
                    "VARCHAR"))) {
                for (Integer[] ps : new Integer[][] {{null, null}, {10, 2}, {38, 0}, {18, null}, {null, 2}, {39, 0},
                        {0, 0}}) {
                    // the whole grid for a type's own logical type and none; the other logical types at one corner
                    if (logical != null && !logical.equals(t) && ps[0] != null) {
                        continue;
                    }
                    out.add(map("name", "c", "dataType", t, "logicalType", logical, "precision", ps[0], "scale", ps[1],
                            "notNull", ps[0] != null && ps[0] == 10));
                }
            }
        }
        out.add(map("name", "Order Items", "dataType", "TIMESTAMP WITH TIME ZONE", "logicalType",
                "TIMESTAMP WITH TIME ZONE", "precision", null, "scale", null, "notNull", true));
        out.add(map("name", "a\"b", "dataType", "timestamptz", "logicalType", null, "precision", null, "scale", null,
                "notNull", false));
        out.add(map("name", "big", "dataType", "DECIMAL", "logicalType", "DECIMAL", "precision", 2147483647, "scale",
                -1, "notNull", false));
        return out;
    }

    /** Every declared column type: each plain kind, the sized and the scaled ones (the kinds the grammar names, and
     *  ones it does not). */
    static List<Object> columnTypes() {
        List<Object> out = new ArrayList<>();
        for (SqlDdl.ColumnType.Kind k : SqlDdl.ColumnType.Kind.values()) {
            out.add(MirJson.columnType(new SqlDdl.ColumnType.Plain(k)));
        }
        for (String kind : List.of("VARCHAR", "CHAR", "BINARY", "VARBINARY", "varchar", "FROB")) {
            for (int size : new int[] {0, 1, 20, 4096, 2147483647}) {
                out.add(MirJson.columnType(new SqlDdl.ColumnType.Sized(kind, size)));
            }
        }
        for (String kind : List.of("DECIMAL", "NUMERIC", "decimal", "FROB")) {
            for (int[] ps : new int[][] {{10, 2}, {38, 0}, {38, 38}, {39, 0}, {1, 0}, {0, 0}, {76, 38}}) {
                out.add(MirJson.columnType(new SqlDdl.ColumnType.Scaled(kind, ps[0], ps[1])));
            }
        }
        return out;
    }

    // ---- the host operations: every record kind, every source, every formula, each optional field both ways

    static List<Object> operations() {
        List<Object> names = List.of(hostName(null, null, "trades", false), hostName(null, "main", "trades", false),
                hostName("db1", "s", "t", false), hostName(null, "default", "Orders", true),
                hostName(null, "Sales", "Order Items", true), hostName(null, null, "a\"b", false),
                hostName("__project_6a72", "main", "x", false), hostName(null, null, "select", false),
                hostName("My Db", "My Schema", "My Table", true), hostName(null, "default", "t", false),
                hostName(null, null, "", false), hostName(null, null, "a'b", true));
        List<Object> sources = new ArrayList<>();
        sources.add(map("relation", hostName(null, null, "src", false)));
        sources.add(map("relation", hostName("db1", "s", "Src Table", true)));
        for (String f : List.of("csv", "csvText", "parquet", "json")) {
            sources.add(map("hostFile", map("format", f)));
        }
        for (String f : List.of("csv", "parquet", "iceberg")) {
            sources.add(map("remote", map("location", map("url", "https://data.example/files/f." + f), "format", f)));
            sources.add(map("remote", map("location", map("url", "s3://bucket/it's/key"), "format", f)));
            sources.add(map("remote", map("location", map("variable", "tok_1"), "format", f)));
        }
        // refused by main's records: a query string, a user in the authority, a held name that is no word
        sources.add(map("remote", map("location", map("url", "https://data.example/f.csv?token=x"), "format", "csv")));
        sources.add(map("remote", map("location", map("url", "https://user:pw@data.example/f.csv"), "format", "csv")));
        sources.add(map("remote", map("location", map("variable", "bad-name"), "format", "csv")));

        List<Object> converts = new ArrayList<>();
        converts.add(List.of());
        converts.add(List.of(catalogColumn("id", "INTEGER", "INTEGER", null, null, true),
                catalogColumn("at", "TIMESTAMP WITH TIME ZONE", "TIMESTAMP WITH TIME ZONE", null, null, false),
                catalogColumn("big", "UBIGINT", "UBIGINT", null, null, false),
                catalogColumn("amount", "DECIMAL(18,3)", "DECIMAL", 18, 3, false),
                catalogColumn("Order Items", "VARCHAR", "VARCHAR", null, null, false)));
        converts.add(List.of(catalogColumn("h", "HUGEINT", "HUGEINT", null, null, false),
                catalogColumn("u", "UHUGEINT", "UHUGEINT", null, null, false),
                catalogColumn("e", "ENUM('a', 'b')", "ENUM", null, null, false),
                catalogColumn("l", "INTEGER[]", "LIST", null, null, false),
                catalogColumn("tz", "TIME WITH TIME ZONE", "TIME WITH TIME ZONE", null, null, false)));
        converts.add(List.of(catalogColumn("x", "FROB", "FROB", null, null, false)));
        converts.add(List.of(catalogColumn("d", "DECIMAL", "DECIMAL", null, null, false)));
        converts.add(List.of(catalogColumn("a", "INTEGER", "INTEGER", null, null, false),
                catalogColumn("a", "VARCHAR", "VARCHAR", null, null, false)));
        converts.add(List.of(catalogColumn("a\"b", "TIMESTAMP WITH TIME ZONE", null, null, null, false)));

        List<Object> out = new ArrayList<>();
        // a relation: each kind, replaced or not, each target, each source; each convert over a table from a relation,
        // a host's file and a remote one
        for (String kind : List.of("table", "view")) {
            for (boolean replace : new boolean[] {false, true}) {
                for (Object source : sources) {
                    out.add(map("op", "relation", "kind", kind, "target", names.get(1), "replace", replace, "convert",
                            List.of(), "from", source));
                }
                for (Object target : names) {
                    out.add(map("op", "relation", "kind", kind, "target", target, "replace", replace, "convert",
                            converts.get(1), "from", sources.get(0)));
                }
            }
            for (Object convert : converts) {
                for (int s : new int[] {1, 2, 4, 6, 8}) {
                    out.add(map("op", "relation", "kind", kind, "target", names.get(2), "replace", true, "convert",
                            convert, "from", sources.get(s)));
                }
            }
        }
        List<Object> columns = List.of(map("target", "a", "from", "a"), map("target", "Order Items", "from", "B c"),
                map("target", "select", "from", "a\"b"));
        for (Object source : sources) {
            out.add(map("op", "insert", "target", names.get(1), "columns", columns, "from", source));
            out.add(map("op", "count", "from", source));
        }
        for (Object target : names) {
            out.add(map("op", "insert", "target", target, "columns", List.of(), "from", sources.get(0)));
            out.add(map("op", "insert", "target", target, "columns", columns.subList(0, 1), "from", sources.get(2)));
            for (String kind : List.of("table", "view")) {
                out.add(map("op", "drop", "kind", kind, "target", target));
            }
            out.add(map("op", "relationExists", "name", target));
        }
        List<Object> formulas = List.of(
                map("_type", "cycle", "column", "desk", "values", List.of(map("text", "A", "number", false),
                        map("text", "it's", "number", false), map("text", "3", "number", true)), "every", 1L),
                map("_type", "cycle", "column", "one", "values", List.of(map("text", "1.50", "number", true)), "every",
                        7L),
                map("_type", "numbered", "column", "id", "prefix", "T", "k", 6, "every", 1L),
                map("_type", "numbered", "column", "Order Id", "prefix", "it's-", "k", 0, "every", 1000L),
                map("_type", "spread", "column", "px", "lo", "0", "hi", "100", "scale", 2, "multiplier", 16807L),
                map("_type", "spread", "column", "qty", "lo", "-5.5", "hi", "1000000000000.25", "scale", 0,
                        "multiplier", 48271L),
                map("_type", "days", "column", "d", "from", "2020-01-01", "to", "2020-12-31", "seconds", false,
                        "multiplier", 16807L),
                map("_type", "days", "column", "at", "from", "2020-01-01", "to", "2021-01-01", "seconds", true,
                        "multiplier", 69621L),
                map("_type", "alternate", "column", "flag", "every", 2L),
                map("_type", "alternate", "column", "Flag 2", "every", 1L));
        for (long count : new long[] {0L, 1L, 10L, 1000000L, 4294967296L, 4294967297L, -1L}) {
            out.add(map("op", "synthesize", "target", names.get(1), "count", count, "columns", formulas));
        }
        for (Object formula : formulas) {
            out.add(map("op", "synthesize", "target", names.get(4), "count", 100L, "columns", List.of(formula)));
        }
        out.add(map("op", "synthesize", "target", names.get(0), "count", 5L, "columns", List.of()));
        out.add(map("op", "synthesize", "target", names.get(0), "count", 5L, "columns", List.of(map("_type", "cycle",
                "column", "none", "values", List.of(), "every", 1L))));
        for (String database : Arrays.asList(null, "db", "My Db", "a\"b")) {
            for (String schema : List.of("s", "My Schema", "a\"b", "a'b", "main", "", "select")) {
                out.add(map("op", "schema", "database", database, "name", schema));
                out.add(map("op", "dropSchema", "database", database, "name", schema));
                out.add(map("op", "tablesIn", "database", database, "schema", schema));
                out.add(map("op", "schemaExists", "database", database, "schema", schema));
            }
        }
        for (List<String> fields : List.of(List.<String>of(), List.of("KEY_ID", "SECRET"), List.of("ENDPOINT",
                "KEY_ID", "REGION", "SECRET", "SESSION_TOKEN", "URL_STYLE", "USE_SSL"), List.of("USE_SSL"),
                List.of("BOGUS"), List.of("key_id"), List.of("KEY_ID", "KEY_ID"), List.of("SECRET", "BOGUS"))) {
            out.add(map("op", "secret", "name", "s1", "scope", "s3://bucket", "fields", fields));
            out.add(map("op", "secret", "name", "My Secret", "scope", "it's", "fields", fields));
        }
        for (String held : List.of("tok_1", "A9", "_", "bad-name", "", "a b", "\u00e9")) {
            out.add(map("op", "setVariable", "held", held));
            out.add(map("op", "resetVariable", "held", held));
        }
        for (String name : List.of("s1", "My Secret", "a\"b", "a'b", "", "select")) {
            out.add(map("op", "dropSecret", "name", name));
            out.add(map("op", "nameTaken", "name", name));
        }
        for (List<String> ext : List.of(List.<String>of(), List.of("httpfs"), List.of("httpfs", "iceberg", "json"),
                List.of("Bad-Name"), List.of("a b"), List.of("httpfs", "a'b"), List.of(""), List.of("x_1", "2x"))) {
            out.add(map("op", "extensions", "names", ext));
        }
        for (String text : List.of("https://ext.example/repo", "it's", "", "/opt/ext dir", "s3://b/t/metadata/v1.metadata.json",
                "a\\b", "\u00e9")) {
            out.add(map("op", "extensionRepository", "url", text));
            out.add(map("op", "extensionDirectory", "folder", text));
            out.add(map("op", "fileSearchPath", "folder", text));
            out.add(map("op", "icebergManifestLists", "url", text));
            out.add(map("op", "icebergDataFiles", "url", text));
        }
        for (List<String> lists : List.of(List.<String>of(), List.of("s3://b/t/metadata/snap-1.avro"),
                List.of("s3://b/t/metadata/snap-1.avro", "it's.avro", ""))) {
            out.add(map("op", "icebergManifests", "lists", lists));
        }
        for (String step : List.of("begin", "commit", "rollback")) {
            out.add(map("op", "transaction", "step", step));
        }
        out.add(map("op", "currentDatabase"));
        out.add(map("op", "platform"));
        return out;
    }

    static Map<String, Object> hostName(String database, String schema, String name, boolean declared) {
        return map("database", database, "schema", schema, "name", name, "declared", declared);
    }

    static Map<String, Object> catalogColumn(String name, String dataType, String logicalType, Integer precision,
            Integer scale, boolean notNull) {
        return map("name", name, "dataType", dataType, "logicalType", logicalType, "precision", precision, "scale",
                scale, "notNull", notNull);
    }

    // ==================================================================
    // the suite's host operations, saved as record text, read back
    // ==================================================================

    /** A record's components, in order, each {@code name:type}: s a string, n a string or null, b a boolean, l a long,
     *  i an int, ni an int or null, d a decimal, e an enum constant, R:X the record X, U:X the sealed type X (the
     *  record's own name says which), L:t a list of t. `Column` is two records: the catalog's and the insert's. */
    static final Map<String, String[]> RECORDS = new LinkedHashMap<>();

    static {
        RECORDS.put("Name", new String[] {"database:n", "schema:n", "name:s", "declared:b"});
        RECORDS.put("Relation", new String[] {"name:R:Name"});
        RECORDS.put("HostFile", new String[] {"format:e"});
        RECORDS.put("Remote", new String[] {"location:U:Location", "format:e"});
        RECORDS.put("Url", new String[] {"url:s"});
        RECORDS.put("Variable", new String[] {"held:s"});
        RECORDS.put("CatalogColumn", new String[] {"name:s", "dataType:s", "logicalType:n", "precision:ni", "scale:ni",
                "notNull:b"});
        RECORDS.put("InsertColumn", new String[] {"target:s", "from:s"});
        RECORDS.put("Literal", new String[] {"text:s", "number:b"});
        RECORDS.put("Cycle", new String[] {"column:s", "values:L:R:Literal", "every:l"});
        RECORDS.put("Numbered", new String[] {"column:s", "prefix:s", "k:i", "every:l"});
        RECORDS.put("Spread", new String[] {"column:s", "lo:d", "hi:d", "scale:i", "multiplier:l"});
        RECORDS.put("Days", new String[] {"column:s", "from:s", "to:s", "seconds:b", "multiplier:l"});
        RECORDS.put("Alternate", new String[] {"column:s", "every:l"});
        RECORDS.put("MakeRelation", new String[] {"kind:e", "target:R:Name", "replace:b", "convert:L:R:CatalogColumn",
                "from:U:Source"});
        RECORDS.put("Insert", new String[] {"target:R:Name", "columns:L:R:InsertColumn", "from:U:Source"});
        RECORDS.put("Synthesize", new String[] {"target:R:Name", "count:l", "columns:L:U:Formula"});
        RECORDS.put("Drop", new String[] {"kind:e", "target:R:Name"});
        RECORDS.put("MakeSchema", new String[] {"database:n", "name:s"});
        RECORDS.put("DropSchema", new String[] {"database:n", "name:s"});
        RECORDS.put("Count", new String[] {"from:U:Source"});
        RECORDS.put("Secret", new String[] {"name:s", "scope:s", "fields:L:s"});
        RECORDS.put("SetVariable", new String[] {"held:s"});
        RECORDS.put("ResetVariable", new String[] {"held:s"});
        RECORDS.put("DropSecret", new String[] {"name:s"});
        RECORDS.put("Extensions", new String[] {"names:L:s"});
        RECORDS.put("ExtensionRepository", new String[] {"url:s"});
        RECORDS.put("ExtensionDirectory", new String[] {"folder:s"});
        RECORDS.put("FileSearchPath", new String[] {"folder:s"});
        RECORDS.put("Transaction", new String[] {"step:e"});
        RECORDS.put("NameTaken", new String[] {"name:s"});
        RECORDS.put("RelationExists", new String[] {"name:R:Name"});
        RECORDS.put("TablesIn", new String[] {"database:n", "schema:s"});
        RECORDS.put("SchemaExists", new String[] {"database:n", "schema:s"});
        RECORDS.put("CurrentDatabase", new String[] {});
        RECORDS.put("Platform", new String[] {});
        RECORDS.put("IcebergManifestLists", new String[] {"url:s"});
        RECORDS.put("IcebergManifests", new String[] {"lists:L:s"});
        RECORDS.put("IcebergDataFiles", new String[] {"url:s"});
    }

    static final Map<String, List<String>> SEALED = Map.of("Source", List.of("Relation", "HostFile", "Remote"),
            "Location", List.of("Url", "Variable"), "Formula", List.of("Cycle", "Numbered", "Spread", "Days",
                    "Alternate"));

    /** One reading of a text from a position: the value, and where it ends. */
    record Reading(Object value, int end) {
    }

    /** Every reading of a value of {@code type} at {@code pos} (a string's end is wherever the text allows one: the
     *  caller keeps the readings its own continuation accepts). */
    static List<Reading> readings(String type, String t, int pos, String next) {
        List<Reading> out = new ArrayList<>();
        if (type.startsWith("R:") || type.startsWith("U:")) {
            List<String> names = type.startsWith("R:") ? List.of(type.substring(2)) : SEALED.get(type.substring(2));
            for (String name : names) {
                String printed = name.endsWith("Column") ? "Column" : name;
                if (t.startsWith(printed + "[", pos)) {
                    Map<String, Object> rec = new LinkedHashMap<>();
                    rec.put("_rec", name);
                    out.addAll(fields(RECORDS.get(name), 0, t, pos + printed.length() + 1, rec));
                }
            }
            return out;
        }
        if (type.startsWith("L:")) {
            if (!t.startsWith("[", pos)) {
                return out;
            }
            String of = type.substring(2);
            if (of.equals("s")) {
                // a list of strings: its end any `]`; its elements parted at `, ` (an element holding `, ` is read as
                // two, but one ending in a blank before a comma -- the suite's marker name -- is kept whole)
                for (int q = t.indexOf(']', pos); q >= 0; q = t.indexOf(']', q + 1)) {
                    List<Object> items = new ArrayList<>();
                    String body = t.substring(pos + 1, q);
                    if (!body.isEmpty()) {
                        StringBuilder item = new StringBuilder();
                        for (String piece : body.split(", ", -1)) {
                            if (item.length() > 0 && item.charAt(item.length() - 1) == ' ') {
                                item.append(", ").append(piece);
                            } else {
                                if (item.length() > 0) {
                                    items.add(item.toString());
                                }
                                item = new StringBuilder(piece);
                                if (piece.isEmpty()) {
                                    item.append("");
                                }
                            }
                        }
                        items.add(item.toString());
                    }
                    out.add(new Reading(items, q + 1));
                }
                return out;
            }
            if (t.startsWith("]", pos + 1)) {
                out.add(new Reading(new ArrayList<>(), pos + 2));
                return out;
            }
            elements(of, t, pos + 1, new ArrayList<>(), out);
            return out;
        }
        // a leaf: it ends where the next field starts (`, next=`), or -- the last -- at any `]`
        String stop = next == null ? "]" : ", " + next + "=";
        for (int q = t.indexOf(stop, pos); q >= 0; q = t.indexOf(stop, q + 1)) {
            String text = t.substring(pos, q);
            Object v;
            switch (type) {
                case "s", "e", "d" -> v = text;
                case "n" -> v = text.equals("null") ? null : text;
                case "b" -> {
                    if (!text.equals("true") && !text.equals("false")) {
                        continue;
                    }
                    v = text.equals("true");
                }
                case "l", "i", "ni" -> {
                    if (type.equals("ni") && text.equals("null")) {
                        v = null;
                    } else if (text.matches("-?[0-9]+")) {
                        v = Long.parseLong(text);
                    } else {
                        continue;
                    }
                }
                default -> throw new IllegalStateException(type);
            }
            out.add(new Reading(v, q));
        }
        return out;
    }

    static void elements(String of, String t, int pos, List<Object> so, List<Reading> out) {
        for (Reading r : readings(of, t, pos, null)) {
            List<Object> more = new ArrayList<>(so);
            more.add(r.value());
            if (t.startsWith("]", r.end())) {
                out.add(new Reading(more, r.end() + 1));
            }
            if (t.startsWith(", ", r.end())) {
                elements(of, t, r.end() + 2, more, out);
            }
        }
    }

    /** Every reading of a record's fields from the i-th, at pos (after `Name[` or the last field's `, `). */
    static List<Reading> fields(String[] fs, int i, String t, int pos, Map<String, Object> rec) {
        List<Reading> out = new ArrayList<>();
        if (fs.length == 0) {
            if (t.startsWith("]", pos)) {
                out.add(new Reading(rec, pos + 1));
            }
            return out;
        }
        String name = fs[i].substring(0, fs[i].indexOf(':'));
        String type = fs[i].substring(fs[i].indexOf(':') + 1);
        if (!t.startsWith(name + "=", pos)) {
            return out;
        }
        boolean last = i == fs.length - 1;
        String next = last ? null : fs[i + 1].substring(0, fs[i + 1].indexOf(':'));
        for (Reading r : readings(type, t, pos + name.length() + 1, next)) {
            Map<String, Object> more = new LinkedHashMap<>(rec);
            more.put(name, r.value());
            if (last) {
                if (t.startsWith("]", r.end())) {
                    out.add(new Reading(more, r.end() + 1));
                }
            } else if (t.startsWith(", " + next + "=", r.end())) {
                out.addAll(fields(fs, i + 1, t, r.end() + 2, more));
            }
        }
        return out;
    }

    /** A read record as the seam's JSON (SEAM.md section 4; what {@link #operation} reads). */
    @SuppressWarnings("unchecked")
    static Object recordJson(Object v) {
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object x : l) {
                out.add(recordJson(x));
            }
            return out;
        }
        if (!(v instanceof Map<?, ?>)) {
            return v;
        }
        Map<String, Object> r = (Map<String, Object>) v;
        java.util.function.Function<String, Object> f = k -> recordJson(r.get(k));
        String rec = (String) r.get("_rec");
        return switch (rec) {
            case "Name" -> map("database", f.apply("database"), "schema", f.apply("schema"), "name", f.apply("name"),
                    "declared", f.apply("declared"));
            case "Relation" -> map("relation", f.apply("name"));
            case "HostFile" -> map("hostFile", map("format", constant((String) r.get("format"))));
            case "Remote" -> map("remote", map("location", f.apply("location"), "format",
                    constant((String) r.get("format"))));
            case "Url" -> map("url", f.apply("url"));
            case "Variable" -> map("variable", f.apply("held"));
            case "CatalogColumn" -> map("name", f.apply("name"), "dataType", f.apply("dataType"), "logicalType",
                    f.apply("logicalType"), "precision", f.apply("precision"), "scale", f.apply("scale"), "notNull",
                    f.apply("notNull"));
            case "InsertColumn" -> map("target", f.apply("target"), "from", f.apply("from"));
            case "Literal" -> map("text", f.apply("text"), "number", f.apply("number"));
            case "Cycle" -> map("_type", "cycle", "column", f.apply("column"), "values", f.apply("values"), "every",
                    f.apply("every"));
            case "Numbered" -> map("_type", "numbered", "column", f.apply("column"), "prefix", f.apply("prefix"), "k",
                    f.apply("k"), "every", f.apply("every"));
            case "Spread" -> map("_type", "spread", "column", f.apply("column"), "lo", f.apply("lo"), "hi",
                    f.apply("hi"), "scale", f.apply("scale"), "multiplier", f.apply("multiplier"));
            case "Days" -> map("_type", "days", "column", f.apply("column"), "from", f.apply("from"), "to",
                    f.apply("to"), "seconds", f.apply("seconds"), "multiplier", f.apply("multiplier"));
            case "Alternate" -> map("_type", "alternate", "column", f.apply("column"), "every", f.apply("every"));
            case "MakeRelation" -> map("op", "relation", "kind", constant((String) r.get("kind")), "target",
                    f.apply("target"), "replace", f.apply("replace"), "convert", f.apply("convert"), "from",
                    f.apply("from"));
            case "Insert" -> map("op", "insert", "target", f.apply("target"), "columns", f.apply("columns"), "from",
                    f.apply("from"));
            case "Synthesize" -> map("op", "synthesize", "target", f.apply("target"), "count", f.apply("count"),
                    "columns", f.apply("columns"));
            case "Drop" -> map("op", "drop", "kind", constant((String) r.get("kind")), "target", f.apply("target"));
            case "MakeSchema" -> map("op", "schema", "database", f.apply("database"), "name", f.apply("name"));
            case "DropSchema" -> map("op", "dropSchema", "database", f.apply("database"), "name", f.apply("name"));
            case "Count" -> map("op", "count", "from", f.apply("from"));
            case "Secret" -> map("op", "secret", "name", f.apply("name"), "scope", f.apply("scope"), "fields",
                    f.apply("fields"));
            case "SetVariable" -> map("op", "setVariable", "held", f.apply("held"));
            case "ResetVariable" -> map("op", "resetVariable", "held", f.apply("held"));
            case "DropSecret" -> map("op", "dropSecret", "name", f.apply("name"));
            case "Extensions" -> map("op", "extensions", "names", f.apply("names"));
            case "ExtensionRepository" -> map("op", "extensionRepository", "url", f.apply("url"));
            case "ExtensionDirectory" -> map("op", "extensionDirectory", "folder", f.apply("folder"));
            case "FileSearchPath" -> map("op", "fileSearchPath", "folder", f.apply("folder"));
            case "Transaction" -> map("op", "transaction", "step", constant((String) r.get("step")));
            case "NameTaken" -> map("op", "nameTaken", "name", f.apply("name"));
            case "RelationExists" -> map("op", "relationExists", "name", f.apply("name"));
            case "TablesIn" -> map("op", "tablesIn", "database", f.apply("database"), "schema", f.apply("schema"));
            case "SchemaExists" -> map("op", "schemaExists", "database", f.apply("database"), "schema",
                    f.apply("schema"));
            case "CurrentDatabase" -> map("op", "currentDatabase");
            case "Platform" -> map("op", "platform");
            case "IcebergManifestLists" -> map("op", "icebergManifestLists", "url", f.apply("url"));
            case "IcebergManifests" -> map("op", "icebergManifests", "lists", f.apply("lists"));
            case "IcebergDataFiles" -> map("op", "icebergDataFiles", "url", f.apply("url"));
            default -> throw new IllegalStateException("no record " + rec);
        };
    }

    /** An enum constant as the seam's JSON names it: lower camel case (CSV_TEXT: csvText). */
    static String constant(String name) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char c : name.toCharArray()) {
            if (c == '_') {
                up = true;
            } else {
                sb.append(up ? c : Character.toLowerCase(c));
                up = false;
            }
        }
        return sb.toString();
    }

    static void hostops(Path in, Path out) throws IOException {
        Set<String> seen = new LinkedHashSet<>();
        Map<String, Integer> kinds = new TreeMap<>();
        int n = 0;
        int local = 0;
        int unread = 0;
        int twoReadings = 0;
        int repeated = 0;
        List<String> lines = new ArrayList<>();
        try (BufferedReader r = Files.newBufferedReader(in, StandardCharsets.UTF_8)) {
            for (String l = r.readLine(); l != null; l = r.readLine()) {
                n++;
                Json.Obj o = (Json.Obj) Json.parse(l, DEEP);
                String dialect = o.getString("dialect");
                String config = Json.toCompact(o.get("config"));
                String text = o.getString("mir");
                if (text.contains("/Users/") || text.contains("/private/") || text.contains("/var/folders/")
                        || text.contains("/tmp/") || text.contains("/home/")) {
                    local++;
                    continue;
                }
                // every reading of the whole text whose record, made again, prints the saved text
                Set<String> jsons = new LinkedHashSet<>();
                String kind = text.substring(0, text.indexOf('['));
                if (RECORDS.containsKey(kind)) {
                    for (Reading reading : readings("R:" + kind, text, 0, null)) {
                        if (reading.end() != text.length()) {
                            continue;
                        }
                        String json = Json.toCompact(recordJson(reading.value()));
                        try {
                            if (operation((Json.Obj) Json.parse(json, DEEP)).toString().equals(text)) {
                                jsons.add(json);
                            }
                        } catch (RuntimeException e) {
                            // not this reading
                        }
                    }
                }
                if (jsons.isEmpty()) {
                    unread++;
                    System.out.println("  unread: " + text.substring(0, Math.min(200, text.length())));
                    continue;
                }
                if (jsons.size() > 1) {
                    twoReadings++;
                    if (System.getenv("OPS_SHOW") != null) {
                        System.out.println("  two readings: " + jsons);
                    }
                }
                String json = jsons.iterator().next();
                if (!seen.add(dialect + "\t" + config + "\t" + json)) {
                    repeated++;
                    continue;
                }
                kinds.merge(kind, 1, Integer::sum);
                lines.add(line(dialect, config, "host.statements", Json.parse(json, DEEP), json));
            }
        }
        Files.write(out, lines, StandardCharsets.UTF_8);
        System.out.println("OpsArms hostops: " + n + " saved operations; " + local + " name a path of the suite's"
                + " machine (left out), " + unread + " unread, " + repeated + " repeated, " + lines.size()
                + " distinct answered (" + twoReadings + " of the saved texts have two readings: the first taken)");
        for (Map.Entry<String, Integer> e : kinds.entrySet()) {
            System.out.println("  kind " + e.getKey() + ": " + e.getValue());
        }
    }

    // ==================================================================
    // derived from the frozen files: renderInline (hashes) and inlineRows
    // ==================================================================

    static void derive(Path inlineOut, Path rowsOut, List<String> files) throws IOException {
        Set<String> seen = new HashSet<>();
        int inline = 0;
        int rows = 0;
        int joins = 0;
        int unreadable = 0;
        Map<String, Integer> kinds = new TreeMap<>();
        Map<String, Integer> unread = new TreeMap<>();
        try (BufferedWriter iw = Files.newBufferedWriter(inlineOut, StandardCharsets.UTF_8);
                BufferedWriter rw = Files.newBufferedWriter(rowsOut, StandardCharsets.UTF_8)) {
            for (String file : files) {
                try (BufferedReader r = Files.newBufferedReader(Path.of(file), StandardCharsets.UTF_8)) {
                    for (String l = r.readLine(); l != null; l = r.readLine()) {
                        boolean render = l.contains(",\"op\":\"query.render\",");
                        boolean deliver = l.contains(",\"op\":\"deliver\",");
                        if (!render && !deliver) {
                            continue;
                        }
                        int d0 = "{\"dialect\":\"".length();
                        String dialect = l.substring(d0, l.indexOf('"', d0));
                        if (!DIALECTS.contains(dialect)) {
                            continue; // a constructed line: no dialect's answer
                        }
                        String config = field(l, "config", ",\"fresh\":");
                        String mir = rawMir(l);
                        String op = render ? "query.renderInline" : "inlineRows";
                        if (!seen.add(dialect + "\t" + config + "\t" + op + "\t" + fnv(mir))) {
                            continue;
                        }
                        if (deliver) {
                            rw.write(line(dialect, config, "inlineRows", Json.parse(mir, DEEP), mir));
                            rw.write('\n');
                            rows++;
                            continue;
                        }
                        com.legend.sql.SqlQuery q;
                        try {
                            Json.Node tree = Json.parse(mir, DEEP);
                            q = MirJson.readQuery((Json.Obj) tree);
                            // every join of the query: its kind and its ON, asked of DuckDb's joinCondition once
                            List<String> found = new ArrayList<>();
                            joinsOf(tree, found);
                            for (String join : found) {
                                if (seen.add("join\t" + join)) {
                                    rw.write(line("DuckDb", "null", "duckdb.joinCondition", Json.parse(join, DEEP), join));
                                    rw.write('\n');
                                    joins++;
                                }
                            }
                        } catch (RuntimeException e) {
                            // the seam's own form (a tagged value): main's MirJson reads none
                            unreadable++;
                            unread.merge(file.substring(file.lastIndexOf('/') + 1) + "\t" + dialect + "\t"
                                    + String.valueOf(e.getMessage()).replaceAll("[0-9]+", "N"), 1, Integer::sum);
                            continue;
                        }
                        String kind;
                        String hash;
                        String cls = "-";
                        try {
                            String sql = fresh(dialect, config).renderInline(q);
                            kind = "text";
                            hash = hex(fnv("text\0" + sql));
                        } catch (RuntimeException e) {
                            kind = "throws";
                            cls = e.getClass().getName();
                            hash = hex(fnv("throws\0" + cls + "\0" + e.getMessage()));
                        }
                        kinds.merge(dialect + " " + kind, 1, Integer::sum);
                        iw.write(dialect + "\t" + config + "\t" + hex(fnv(mir)) + "\t" + kind + "\t" + hash + "\t" + cls
                                + "\n");
                        inline++;
                    }
                }
            }
        }
        System.out.println("OpsArms derive: " + files.size() + " files, renderInline " + inline + " rows (" + unreadable
                + " inputs main's MirJson does not read left out), inlineRows " + rows + " lines,"
                + " duckdb.joinCondition " + joins + " lines");
        for (Map.Entry<String, Integer> e : kinds.entrySet()) {
            System.out.println("  inline " + e.getKey() + ": " + e.getValue());
        }
        for (Map.Entry<String, Integer> e : unread.entrySet()) {
            System.out.println("  unread " + e.getKey() + ": " + e.getValue());
        }
    }

    // ==================================================================
    // derived from the frozen files: renderAlone (hashes; stage R, T4)
    // ==================================================================

    static void alone(Path out, List<String> files) throws IOException {
        Set<String> seen = new HashSet<>();
        int rows = 0;
        int unreadable = 0;
        Map<String, Integer> kinds = new TreeMap<>();
        Map<String, Integer> unread = new TreeMap<>();
        try (BufferedWriter w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            for (String file : files) {
                try (BufferedReader r = Files.newBufferedReader(Path.of(file), StandardCharsets.UTF_8)) {
                    for (String l = r.readLine(); l != null; l = r.readLine()) {
                        if (!l.contains(",\"op\":\"query.render\",") && !l.contains(",\"op\":\"query.renderStatement\",")
                                && !l.contains(",\"op\":\"query.renderAlone\",")) {
                            continue;
                        }
                        int d0 = "{\"dialect\":\"".length();
                        String dialect = l.substring(d0, l.indexOf('"', d0));
                        if (!DIALECTS.contains(dialect)) {
                            continue; // a constructed line: no dialect's answer
                        }
                        String config = field(l, "config", ",\"fresh\":");
                        String mir = rawMir(l);
                        if (!seen.add(dialect + "\t" + config + "\t" + fnv(mir))) {
                            continue;
                        }
                        com.legend.sql.SqlQuery q;
                        try {
                            q = MirJson.readQuery((Json.Obj) Json.parse(mir, DEEP));
                        } catch (RuntimeException e) {
                            // the seam's own form (a tagged value): main's MirJson reads none
                            unreadable++;
                            unread.merge(file.substring(file.lastIndexOf('/') + 1) + "\t" + dialect + "\t"
                                    + String.valueOf(e.getMessage()).replaceAll("[0-9]+", "N"), 1, Integer::sum);
                            continue;
                        }
                        String kind;
                        String hash;
                        String cls = "-";
                        String beside = "-";
                        String sqlHash = "-";
                        try {
                            com.legend.sql.dialect.RenderedStatement s = fresh(dialect, config).renderAlone(q);
                            kind = "statement";
                            String text = "statement\0" + s.sql() + "\0" + s.binds() + "\0" + s.regions() + "\0" + s.sites();
                            if (s.alone() != null) {
                                beside = String.valueOf(s.alone());
                                text += "\0alone\0" + beside;
                            }
                            hash = hex(fnv(text));
                            sqlHash = hex(fnv(s.sql()));
                        } catch (RuntimeException e) {
                            kind = "throws";
                            cls = e.getClass().getName();
                            hash = hex(fnv("throws\0" + cls + "\0" + e.getMessage()));
                        }
                        kinds.merge(dialect + " " + kind + (beside.equals("-") ? "" : " alone " + beside), 1, Integer::sum);
                        w.write(dialect + "\t" + config + "\t" + hex(fnv(mir)) + "\t" + kind + "\t" + hash + "\t" + cls
                                + "\t" + beside + "\t" + sqlHash + "\n");
                        rows++;
                    }
                }
            }
        }
        System.out.println("OpsArms alone: " + files.size() + " files, renderAlone " + rows + " rows (" + unreadable
                + " inputs main's MirJson does not read left out)");
        for (Map.Entry<String, Integer> e : kinds.entrySet()) {
            System.out.println("  alone " + e.getKey() + ": " + e.getValue());
        }
        for (Map.Entry<String, Integer> e : unread.entrySet()) {
            System.out.println("  unread " + e.getKey() + ": " + e.getValue());
        }
    }

    /** Every join under a MirJson node whose ON is an expression: {@code {"kind", "on"}}, compact (walked on the
     *  JSON: a join is a source tagged {@code join}). */
    static void joinsOf(Json.Node n, List<String> out) {
        if (n instanceof Json.Arr a) {
            for (Json.Node item : a.items()) {
                joinsOf(item, out);
            }
        } else if (n instanceof Json.Obj o) {
            if (o.getOr("_type", null) instanceof Json.Str t && t.value().equals("join")
                    && o.getOr("kind", null) instanceof Json.Str kind && o.getOr("on", null) instanceof Json.Obj on
                    && o.fields().containsKey("left")) {
                out.add("{\"kind\":" + Json.toCompact(kind.value()) + ",\"on\":" + Json.toCompact(on) + "}");
            }
            for (Json.Node v : o.fields().values()) {
                joinsOf(v, out);
            }
        }
    }

    /** The text of a line's MirJson, as frozen (between {@code "mir":} and the last {@code ,"answer":}), as the
     *  differential's raw_mir reads it. */
    static String rawMir(String line) {
        return line.substring(line.indexOf(",\"mir\":") + 7, line.lastIndexOf(",\"answer\":"));
    }

    static String field(String line, String name, String end) {
        String key = ",\"" + name + "\":";
        int at = line.indexOf(key);
        if (at < 0 || at > line.indexOf(",\"mir\":")) {
            return "null"; // the first dump's lines name no configuration
        }
        int start = at + key.length();
        return line.substring(start, line.indexOf(end, start));
    }

    /** 64-bit FNV-1a of a text's UTF-8 bytes (the differential's `fnv`). */
    static long fnv(String text) {
        long h = 0xcbf29ce484222325L;
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            h ^= b & 0xff;
            h *= 0x100000001b3L;
        }
        return h;
    }

    static String hex(long h) {
        return String.format(java.util.Locale.ROOT, "%016x", h);
    }

    // ==================================================================
    // main's render past MirJson's depth limit
    // ==================================================================

    /** A query whose one projection nests {@code depth} parenthesized groups around a literal (the first frozen
     *  query.render line of FILE that main reads as a SqlSelect gives the frame), rendered by each of main's dialects
     *  on a thread of the JVM's default stack size (run WITHOUT -Xss: the product's threads' unless it sets one): does
     *  main ANSWER where the seam's MirJson (at most 4,096 levels) refuses? Prints one line per dialect and depth. */
    static void depth(Path file) throws Exception {
        com.legend.sql.SqlSelect frame = null;
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String l = r.readLine(); l != null && frame == null; l = r.readLine()) {
                if (l.contains(",\"op\":\"query.render\",") && l.contains(",\"answer\":{\"ok\":")) {
                    try {
                        if (MirJson.readQuery((Json.Obj) Json.parse(rawMir(l), DEEP)) instanceof com.legend.sql.SqlSelect s
                                && s.projections().size() == 1 && s.groupBy().isEmpty() && s.orderBy().isEmpty()) {
                            frame = s;
                        }
                    } catch (RuntimeException e) {
                        // not main's form
                    }
                }
            }
        }
        if (frame == null) {
            throw new IllegalStateException("no SqlSelect of one projection in " + file);
        }
        com.legend.sql.SqlSelect f = frame;
        System.out.println("frame (two groups): " + Json.toCompact(MirJson.query(f.withProjections(List.of(
                new com.legend.sql.SqlSelect.Projection(new com.legend.sql.SqlExpr.Group(new com.legend.sql.SqlExpr.Group(
                        new com.legend.sql.SqlExpr.IntLit(1))), "x", null))))));
        for (int depth : new int[] {500, 1000, 2000, 4090, 4091, 5000, 10000, 20000, 50000}) {
            com.legend.sql.SqlQuery[] q = new com.legend.sql.SqlQuery[1];
            int[] levels = {-1};
            // made, and its MirJson's levels counted, on a deep stack of its own: only the render is on a default one
            Thread make = new Thread(null, () -> {
                com.legend.sql.SqlExpr e = new com.legend.sql.SqlExpr.IntLit(1);
                for (int i = 0; i < depth; i++) {
                    e = new com.legend.sql.SqlExpr.Group(e);
                }
                q[0] = f.withProjections(List.of(new com.legend.sql.SqlSelect.Projection(e, "x", null)));
                try {
                    levels[0] = depthOf(MirJson.query(q[0]));
                } catch (RuntimeException | StackOverflowError x) {
                    levels[0] = -1;
                }
            }, "make", 1L << 30);
            make.start();
            make.join();
            for (String dialect : DIALECTS) {
                String[] result = new String[1];
                Thread t = new Thread(() -> {
                    try {
                        String sql = fresh(dialect, "null").render(q[0]);
                        result[0] = "ANSWERS " + sql.length() + " chars";
                    } catch (StackOverflowError e) {
                        result[0] = "StackOverflowError";
                    } catch (RuntimeException e) {
                        String m = String.valueOf(e.getMessage());
                        result[0] = "REFUSES " + e.getClass().getName() + ": " + m.substring(0, Math.min(120, m.length()));
                    }
                });
                t.start();
                t.join();
                System.out.println("depth " + depth + "\tMirJson levels " + levels[0] + "\t" + dialect + "\t" + result[0]);
            }
        }
    }

    /** main's DuckDb renders a query of one string literal of n CJK characters: the SQL's length in chars, and in
     *  UTF-8 bytes (3 a CJK character, counted, not encoded). */
    static void size(Path file, int n) throws Exception {
        com.legend.sql.SqlSelect frame = null;
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String l = r.readLine(); l != null && frame == null; l = r.readLine()) {
                if (l.contains(",\"op\":\"query.render\",") && l.contains(",\"answer\":{\"ok\":")) {
                    try {
                        if (MirJson.readQuery((Json.Obj) Json.parse(rawMir(l), DEEP)) instanceof com.legend.sql.SqlSelect s
                                && s.projections().size() == 1 && s.groupBy().isEmpty() && s.orderBy().isEmpty()) {
                            frame = s;
                        }
                    } catch (RuntimeException e) {
                        // not main's form
                    }
                }
            }
        }
        String text = "\u4e2d".repeat(n);
        com.legend.sql.SqlQuery q = frame.withProjections(List.of(new com.legend.sql.SqlSelect.Projection(
                new com.legend.sql.SqlExpr.StringLit(text), "x", null)));
        text = null;
        try {
            String sql = fresh("DuckDb", "null").render(q);
            long wide = 0;
            for (int i = 0; i < sql.length(); i++) {
                if (sql.charAt(i) > 0xff) {
                    wide++;
                }
            }
            System.out.println("size " + n + "\tDuckDb ANSWERS " + sql.length() + " chars, " + wide
                    + " above U+00FF: " + (sql.length() + 2 * wide) + " UTF-8 bytes at least (the seam's wide limit"
                    + " 1073741823)");
        } catch (RuntimeException | OutOfMemoryError e) {
            System.out.println("size " + n + "\tDuckDb " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static int depthOf(Object v) {
        int deepest = 0;
        if (v instanceof Map<?, ?> m) {
            for (Object c : m.values()) {
                deepest = Math.max(deepest, depthOf(c));
            }
            return deepest + 1;
        }
        if (v instanceof List<?> l) {
            for (Object c : l) {
                deepest = Math.max(deepest, depthOf(c));
            }
            return deepest + 1;
        }
        return 0;
    }

    // ==================================================================
    // JSON's small parts
    // ==================================================================

    static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    static Json.Obj obj(Json.Node n) {
        return (Json.Obj) n;
    }

    static String string(Json.Node n) {
        return ((Json.Str) n).value();
    }

    static String stringOrNull(Json.Node n) {
        return n instanceof Json.Str s ? s.value() : null;
    }

    static Integer intOrNull(Json.Node n) {
        return n instanceof Json.Num num ? (int) num.longValue() : null;
    }

    static List<String> strings(Json.Node n) {
        List<String> out = new ArrayList<>();
        for (Json.Node item : ((Json.Arr) n).items()) {
            out.add(string(item));
        }
        return out;
    }
}
