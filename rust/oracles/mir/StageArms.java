// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.DatePart;
import com.legend.sql.DeclaredKind;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlTyping;
import com.legend.sql.TypeFact;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The arms of stage A's replay (the merge of main at 4dfbb5b76, the owner's ruling 46; docs/rust-port/PHASE3_SHIM_DESIGN.md
 * section 10): inputs main's Java constructors make at 4dfbb5b76, written as MirJson, READ BACK, and answered by a FRESH
 * main dialect of each of the fifteen classes, in the dumps' line format
 * ({@code {"dialect","config","fresh","op","kind","mir","answer"}}), so that every arm main added or changed is held
 * even where no frozen input reaches it. One theme per run, each the file {@code mir/stage-<theme>-arms.jsonl.zst}
 * (mir/MANIFEST.tsv):
 * <ul>
 *   <li>part 0, the SQL tree's own ({@code constructed}): every node kind and field main's SqlExpr, SqlSource, SqlDml and
 *       SqlDdl gained (the SQL replay's, made first by its MirOracle);</li>
 *   <li>part 1, the statements, the delivery and the setup ({@code t1}, {@code t2}, {@code t3}, {@code t5});</li>
 *   <li>part 2, the result labels, the select passes, the carriers, the frames and the base renderer's conditions
 *       ({@code labels}, {@code selects}, {@code carrier}, {@code frames}, {@code ansi});</li>
 *   <li>part 3, each dialect's own spellings ({@code clickhouse}, {@code temporal}, {@code owns}).</li>
 * </ul>
 * Every projection is aliased and every FROM flat, so the answers hold the theme's arms and not the result labels or
 * the select passes. Two answers are no line: an engine-text dialect's refusal whose message embeds its call's argument
 * records (the port writes each record's simple name: rust/lite-dialect/PARITY.md, the engine-text dialects' "not
 * exact" list) and a ClassCastException naming the JVM's class loader (DialectArms.java's rule). Run on the tree's
 * built jars with the build's JDK, from the tree's root (stage A: the throwaway checkout of main at 4dfbb5b76, the
 * port's merged MirJson.java in place):
 * <pre>
 *   bazel build //core:sql_dialect //core:execution_plan //core:model //core:protocol //core:values //core:error //json //base
 *   for t in constructed t1 t2 t3 t5 labels selects carrier frames ansi clickhouse temporal owns; do
 *     $(bazel info output_base)/external/rules_java++toolchains+remotejdk25_&lt;os&gt;_&lt;arch&gt;/bin/java -Xss64m \
 *       -cp bazel-bin/core/libsql_dialect.jar:bazel-bin/core/libsql.jar:bazel-bin/core/libexecution_plan.jar:\
 *   bazel-bin/core/libmodel.jar:bazel-bin/core/libprotocol.jar:bazel-bin/core/libvalues.jar:bazel-bin/core/liberror.jar:\
 *   bazel-bin/json/libjson.jar:bazel-bin/base/libbase.jar \
 *       rust/oracles/mir/StageArms.java $t stage-$t-arms.jsonl
 *   done
 * </pre>
 */
public final class StageArms {

    private StageArms() {
    }

    static final List<String> DIALECTS = List.of("DuckDb", "H2", "EngineStyleH2", "EngineStyleDB2",
            "EngineStyleComposite", "Postgres", "SQLite", "Trino", "Databricks", "ClickHouse", "BigQuery", "Snowflake",
            "MariaDb", "MySql", "MongoDb");

    private static final List<String> LINES = new ArrayList<>();
    private static final Set<String> SEEN = new HashSet<>();
    private static final Map<String, Integer> PER_DIALECT = new LinkedHashMap<>();
    private static int inputs;
    private static final Json.Config DEEP = new Json.Config(1 << 20);

    static final SqlType BIGINT = SqlType.Scalar.BIGINT;
    static final SqlType VARCHAR = SqlType.Scalar.VARCHAR;
    static final SqlType DOUBLE = SqlType.Scalar.DOUBLE;
    static final SqlType DATE = SqlType.Scalar.DATE;
    static final SqlType TIMESTAMP = SqlType.Scalar.TIMESTAMP;

    static final List<OutputCol> COLUMNS = List.of(oc("s", VARCHAR), oc("n", BIGINT), oc("d", DOUBLE), oc("dt", DATE),
            oc("ts", TIMESTAMP));

    static OutputCol oc(String name, SqlType type) {
        return new OutputCol(name, type, true, OutputCol.Origin.PHYSICAL);
    }

    static SqlSource t() {
        return new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE);
    }

    static SqlExpr c(String name) {
        return SqlExpr.Column.of("t0", COLUMNS, name);
    }

    static SqlExpr call(SqlFn fn, SqlExpr... args) {
        return SqlExpr.Call.of(fn, args);
    }

    static SqlSelect.Projection p(SqlExpr e, String alias) {
        return e.type() instanceof TypeFact.Typed t
                ? new SqlSelect.Projection(e, alias, new OutputCol(alias, t.type(), true))
                : new SqlSelect.Projection(e, alias, null);
    }

    static SqlSelect select(SqlSource from, List<SqlSelect.Projection> ps, SqlExpr where) {
        return new SqlSelect(ps, false, from, where, List.of(), null, null, List.of(), null, null, List.of());
    }

    /** One expression projected as {@code v} over the table: as a statement and as text. */
    static void e(SqlExpr x) {
        add("query.renderStatement", select(t(), List.of(p(x, "v")), null));
        add("query.render", select(t(), List.of(p(x, "v")), null));
    }

    /** {@code n} under a condition: as a statement and as text. */
    static void where(SqlExpr condition) {
        add("query.renderStatement", select(t(), List.of(p(c("n"), "n")), condition));
        add("query.render", select(t(), List.of(p(c("n"), "n")), condition));
    }

    public static void main(String[] args) throws IOException {
        switch (args[0]) {
            case "constructed" -> constructed();
            case "t1" -> t1();
            case "t2" -> t2();
            case "t3" -> t3();
            case "t5" -> t5();
            case "labels" -> labels();
            case "selects" -> merge();
            case "carrier" -> carrier();
            case "frames" -> frames();
            case "ansi" -> ansi();
            case "clickhouse" -> clickhouse();
            case "temporal" -> temporal();
            case "owns" -> owns();
            default -> throw new IllegalArgumentException("no theme " + args[0]);
        }
        Files.writeString(Path.of(args[1]), String.join("", LINES), StandardCharsets.UTF_8);
        System.out.println(args[0] + ": " + inputs + " inputs, " + LINES.size() + " lines " + PER_DIALECT + " (java "
                + Runtime.version() + ")");
    }

    // ---- part 0 (the SQL helper's, helpers/sql/MirOracle.java): the SQL tree's own -- every node kind and field main's
    // SqlExpr, SqlSource, SqlDml and SqlDdl gained at 4dfbb5b76, built with main's constructors (each query and DML as
    // a text and as a statement, each DDL as a text)

    static void constructed() {
        SqlExpr x = new SqlExpr.Column("t", "x");
        SqlExpr n = new SqlExpr.PlanParam("n", SqlExpr.PlanParam.Kind.OTHER, false, null, SqlTyping.typed(BIGINT), null);
        // every new SqlFn (DECIMAL_TO_TEXT a58084cd9, BINARY_COLLATE d8276418e)
        both(dual(new SqlExpr.Call(SqlFn.BINARY_COLLATE, List.of(new SqlExpr.StringLit("b"))), "c"));
        both(dual(new SqlExpr.Call(SqlFn.DECIMAL_TO_TEXT, List.of(new SqlExpr.DecimalLit(new java.math.BigDecimal(
                "1.50")))), "c"));
        // a parameter's DeclaredKind, each constant (P4 4793298ba)
        for (DeclaredKind k : DeclaredKind.values()) {
            TypeFact f = k == DeclaredKind.DATE_TIME ? SqlTyping.typed(TIMESTAMP) : SqlTyping.UNKNOWN;
            SqlExpr.PlanParam.Kind kind = switch (k) {
                case FLOAT, DECIMAL, NUMBER -> SqlExpr.PlanParam.Kind.FLOAT;
                case DATE -> SqlExpr.PlanParam.Kind.DATE;
                case DATE_TIME -> SqlExpr.PlanParam.Kind.DATETIME;
            };
            both(dual(new SqlExpr.PlanParam("p", kind, k == DeclaredKind.NUMBER, null, f, k), "c"));
        }
        // the computed frame bounds and the checked frame (fa9ecbe27; FrameGuard's checked)
        com.legend.sql.SqlAgg sum = new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.SUM, List.of(x), false,
                List.of());
        List<SqlSelect.SortKey> by = List.of(SqlSelect.SortKey.asc(new SqlExpr.Column("t", "o")));
        SqlExpr.WindowCall.Frame.Bound cur = new SqlExpr.WindowCall.Frame.Bound.CurrentRow();
        SqlExpr.WindowCall.Frame.Bound pre = new SqlExpr.WindowCall.Frame.Bound.ComputedPreceding(n);
        SqlExpr.WindowCall.Frame.Bound fol = new SqlExpr.WindowCall.Frame.Bound.ComputedFollowing(
                new SqlExpr.Call(SqlFn.PLUS, List.of(n, new SqlExpr.IntLit(1))));
        both(dual(new SqlExpr.WindowCall(sum, List.of(), by,
                new SqlExpr.WindowCall.Frame(SqlExpr.WindowCall.Frame.Kind.ROWS, pre, cur)), "w"));
        both(dual(new SqlExpr.WindowCall(sum, List.of(new SqlExpr.Column("t", "k")), by,
                new SqlExpr.WindowCall.Frame(SqlExpr.WindowCall.Frame.Kind.RANGE, cur, fol)), "w"));
        both(dual(new SqlExpr.WindowCall(new com.legend.sql.SqlAgg.RankingFn(com.legend.sql.SqlAgg.Fn.ROW_NUMBER,
                List.of()), List.of(), by, new SqlExpr.WindowCall.Frame(SqlExpr.WindowCall.Frame.Kind.ROWS, pre, fol)
                .asChecked()), "w"));
        both(dual(new SqlExpr.WindowCall(sum, List.of(), by, new SqlExpr.WindowCall.Frame(
                SqlExpr.WindowCall.Frame.Kind.ROWS, new SqlExpr.WindowCall.Frame.Bound.UnboundedPreceding(), cur, true)),
                "w"));
        // a source's form (2f164ec44) and a payload's rows (b1f4359b8)
        OutputCol data = new OutputCol("data", SqlType.Scalar.JSON, true);
        OutputCol place = new OutputCol(SqlSource.SourceUrl.PLACE, BIGINT, false);
        for (SqlSource.SourceUrl.Form form : SqlSource.SourceUrl.Form.values()) {
            List<OutputCol> outs = form == SqlSource.SourceUrl.Form.RECORDS ? List.of(data, place) : List.of(data);
            both(from(new SqlSource.SourceUrl("data:application/json,[1,2]", "u", outs, form),
                    new SqlExpr.Column("u", "data"), "data"));
        }
        SqlSource.SourceUrl named = new SqlSource.SourceUrl(SqlSource.SourceUrl.byDigest("ab12"), "u", List.of(data),
                SqlSource.SourceUrl.Form.ELEMENTS);
        both(from(new SqlSource.Values(List.of(List.of(new SqlExpr.StringLit("1")), List.of(new SqlExpr.StringLit("2"))),
                List.of("data"), "v", List.of(data), named), new SqlExpr.Column("v", "data"), "data"));
        both(from(new SqlSource.Values(List.of(List.of(new SqlExpr.IntLit(1))), List.of("a"), "v",
                List.of(new OutputCol("a", BIGINT, false))), new SqlExpr.Column("v", "a"), "a"));
        // the DML: CreateTableAs (8e28de26d) and LoadCsv's types and format (eb5ff81fd, 3322efce2, b68870762)
        SqlQuery q = dual(new SqlExpr.IntLit(1), "a");
        dml(new SqlDml.CreateTableAs(null, "snap", q));
        dml(new SqlDml.CreateTableAs("S", "T x", q));
        dml(new SqlDml.LoadCsv(null, "t", NameQuoting.BARE, List.of("a", "B", "c"), Set.of("B"), List.of(
                new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.INTEGER), new SqlDdl.ColumnType.Sized("VARCHAR", 10),
                new SqlDdl.ColumnType.Scaled("DECIMAL", 10, 2)), ',', '"', 100));
        dml(new SqlDml.LoadCsv("s", "T", new NameQuoting(true, true), List.of("a"), Set.of(), List.of(
                new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.TIMESTAMP_NS)), '\t', '\'', 1));
        dml(new SqlDml.LoadCsv(null, "t", NameQuoting.BARE, List.of("a", "b"), Set.of(), List.of(
                new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.VARCHAR),
                new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.JSON)), '§', '\\', 2048));
        // the DDL: a DropTable's temporary (b820ed841; on the seam since the lead's f77087f58)
        add("ddl.render", new SqlDdl.DropTable(null, "t", NameQuoting.BARE, true));
        add("ddl.render", new SqlDdl.DropTable("s", "t", NameQuoting.BARE, false));
    }

    /** One expression projected as {@code alias} from no table (MirOracle's select). */
    static SqlSelect dual(SqlExpr e, String alias) {
        return from(new SqlSource.Dual(), e, alias);
    }

    static SqlSelect from(SqlSource source, SqlExpr e, String alias) {
        return select(source, List.of(new SqlSelect.Projection(e, alias, null)), null);
    }

    /** A DML statement as a text and as a statement. */
    static void dml(SqlDml d) {
        add("dml.render", d);
        add("dml.renderStatement", d);
    }

    // ---- theme 1: the statement -- a declared parameter's placeholder, a list's fraction, S181's literals

    static SqlExpr.PlanParam declared(String name, DeclaredKind k, TypeFact type) {
        SqlExpr.PlanParam.Kind kind = switch (k) {
            case FLOAT, DECIMAL, NUMBER -> SqlExpr.PlanParam.Kind.FLOAT;
            case DATE -> SqlExpr.PlanParam.Kind.DATE;
            case DATE_TIME -> SqlExpr.PlanParam.Kind.DATETIME;
        };
        return new SqlExpr.PlanParam(name, kind, false, null, type, k);
    }

    static void t1() {
        TypeFact timestamp = new TypeFact.Typed(TIMESTAMP, true);
        for (DeclaredKind k : DeclaredKind.values()) {
            SqlExpr.PlanParam unknown = declared("p", k, SqlTyping.UNKNOWN);
            e(unknown);
            // a DateTime's fact is TIMESTAMP (the lowering's)
            if (k == DeclaredKind.DATE_TIME) {
                e(declared("p", k, timestamp));
            }
            // compared with a column, the column's own kind
            SqlExpr column = switch (k) {
                case FLOAT, DECIMAL, NUMBER -> c("d");
                case DATE -> c("dt");
                case DATE_TIME -> c("ts");
            };
            where(call(SqlFn.GREATER, column, unknown));
            // twice in one statement: each placeholder its own, in order
            where(call(SqlFn.AND, call(SqlFn.GREATER, column, unknown), call(SqlFn.LESS, column,
                    declared("q", k, SqlTyping.UNKNOWN))));
            // optional
            e(new SqlExpr.PlanParam("o", SqlExpr.PlanParam.Kind.DATETIME, true, null, SqlTyping.UNKNOWN, k));
            // what one value cannot carry, refused in its order: a RAW splice, an enumeration's mapping function
            e(new SqlExpr.PlanParam("r", SqlExpr.PlanParam.Kind.RAW, false, null, SqlTyping.UNKNOWN, k));
            e(new SqlExpr.PlanParam("m", SqlExpr.PlanParam.Kind.ENUM, false, "f", SqlTyping.UNKNOWN, k));
            // inside a per-key region (a dynamic pivot's projection run)
            SqlExpr.PlanParam pk = declared("k", k, SqlTyping.UNKNOWN);
            List<SqlSelect.Projection> keyed = List.of(p(c("n"), "n"), new SqlSelect.Projection(pk, "pk",
                    new OutputCol("pk", k == DeclaredKind.DATE_TIME || k == DeclaredKind.DATE ? TIMESTAMP : DOUBLE,
                            true, OutputCol.Origin.PER_KEY)));
            add("query.renderStatement", select(t(), keyed, null));
        }
        // a typed parameter beside the declared ones (no declared kind)
        e(new SqlExpr.PlanParam("ty", SqlExpr.PlanParam.Kind.DATETIME, false, null, timestamp, null));
        e(new SqlExpr.PlanParam("tb", SqlExpr.PlanParam.Kind.OTHER, false, null, new TypeFact.Typed(BIGINT, true), null));
        // a list parameter bound whole: a date's and a date-time's elements carry the digits their database keeps
        for (SqlType element : List.of(TIMESTAMP, DATE, BIGINT, VARCHAR)) {
            SqlExpr.PlanParam list = new SqlExpr.PlanParam("xs", SqlExpr.PlanParam.Kind.OTHER, false, null,
                    new TypeFact.Typed(new SqlType.Array(element), true), null);
            SqlExpr needle = element == TIMESTAMP ? c("ts") : element == DATE ? c("dt") : element == BIGINT ? c("n")
                    : c("s");
            where(new SqlExpr.Membership(needle, list, SqlTyping.UNKNOWN));
        }
        // date-time literals: the digits each database's literal keeps (S181: refused, never cut; zeros no digit)
        for (String iso : List.of("2024-01-02T03:04:05", "2024-01-02T03:04:05.1", "2024-01-02T03:04:05.123",
                "2024-01-02T03:04:05.1230", "2024-01-02T03:04:05.1239", "2024-01-02T03:04:05.120000",
                "2024-01-02T03:04:05.123456", "2024-01-02T03:04:05.1234567", "2024-01-02T03:04:05.123456000",
                "2024-01-02T03:04:05.123456789", "2024-01-02T03:04:05.000000000", "9999-12-31T23:59:59.999999999",
                "9999-12-31T23:59:59.999999", "2262-04-12T00:00:00.000000001", "2262-04-11T00:00:00.000000001",
                "2024-01-02T03:04:05.1234567+01:00", "2024-01-02T03:04:05.123+0000", "2024-01-02")) {
            e(new SqlExpr.TimestampLit(iso));
        }
        // DuckDB's date arithmetic and its cast to TIMESTAMP keep microseconds (S181: a finer literal refused there)
        for (String iso : List.of("2024-01-02T03:04:05.123456789", "2024-01-02T03:04:05.123456")) {
            e(call(SqlFn.ADD_INTERVAL, new SqlExpr.DatePartLit(DatePart.DAY), new SqlExpr.IntLit(1),
                    new SqlExpr.TimestampLit(iso)));
            e(new SqlExpr.Cast(new SqlExpr.TimestampLit(iso), TIMESTAMP));
        }
        // a literal compared, under the column
        where(call(SqlFn.LESS, c("ts"), new SqlExpr.TimestampLit("9999-12-31T23:59:59.999999999")));
    }

    // ---- theme 2: data delivery -- each dialect's deliver, the source it answers rendered, a data: or file: source read

    /** A payload's request, as the seam's deliver op and the differential read it. */
    record Deliver(SqlDialect.DataPayload payload) {
    }

    static final SqlType JSONT = SqlType.Scalar.JSON;

    static SqlSource.SourceUrl url(String url, String alias, SqlSource.SourceUrl.Form form, boolean placed,
            OutputCol.Origin origin) {
        List<OutputCol> outs = new ArrayList<>(List.of(new OutputCol("data", JSONT, true, origin)));
        if (placed) {
            outs.add(new OutputCol(SqlSource.SourceUrl.PLACE, BIGINT, false, origin));
        }
        return new SqlSource.SourceUrl(url, alias, outs, form);
    }

    /** {@code SELECT a.data AS data[, a.u_frame_ord__ AS u_frame_ord__] FROM src}: as a statement and as text. */
    static void readAll(SqlSource src) {
        List<SqlSelect.Projection> ps = new ArrayList<>();
        for (OutputCol o : src.outputs()) {
            ps.add(p(SqlExpr.Column.of(src.alias(), src.outputs(), o.name()), o.name()));
        }
        add("query.renderStatement", select(src, ps, null));
        add("query.render", select(src, ps, null));
    }

    static void t2() {
        List<List<String>> payloads = List.of(List.of(), List.of("1", "\"a\"", "{\"k\":[1,2]}", "null", "true"),
                List.of("\"it's \\\"q\\\"\\nline\"", "1.50"));
        for (boolean placed : List.of(false, true)) {
            for (SqlSource.SourceUrl.Form form : SqlSource.SourceUrl.Form.values()) {
                for (OutputCol.Origin origin : List.of(OutputCol.Origin.PHYSICAL, OutputCol.Origin.DERIVED)) {
                    SqlSource.SourceUrl from = url("data:application/json,[]", "u0", form, placed, origin);
                    for (List<String> elements : payloads) {
                        SqlDialect.DataPayload payload = new SqlDialect.DataPayload(from, elements, 0, false);
                        add("deliver", new Deliver(payload));
                        // the source each dialect answers, read: a bound payload split, or the statement's own rows
                        for (String name : DIALECTS) {
                            SqlSource delivered;
                            try {
                                delivered = fresh(name).deliver(payload);
                            } catch (RuntimeException e) {
                                continue;
                            }
                            readAll(delivered);
                        }
                    }
                }
            }
        }
        // Databricks' limit: the payloads bound before, a value only the run knows
        SqlSource.SourceUrl from = url("data:application/json,[]", "u0", SqlSource.SourceUrl.Form.ELEMENTS, false,
                OutputCol.Origin.PHYSICAL);
        for (long before : List.of(0L, 1_048_000L, 1_048_570L, 1_048_571L)) {
            for (boolean runValues : List.of(false, true)) {
                add("deliver", new Deliver(new SqlDialect.DataPayload(from, List.of("1", "2"), before, runValues)));
            }
        }
        // a data: source no dialect delivered reaching a render: refused as unread (a long one shown cut at 120)
        readAll(url("data:application/json,[1,2]", "u0", SqlSource.SourceUrl.Form.ELEMENTS, false,
                OutputCol.Origin.PHYSICAL));
        readAll(url("data:application/json,[" + "1,".repeat(80) + "1]", "u0", SqlSource.SourceUrl.Form.ELEMENTS,
                false, OutputCol.Origin.PHYSICAL));
        // a payload named by its digest: never rendered again (its statement was written at planning)
        readAll(url(SqlSource.SourceUrl.byDigest("ab12"), "u0", SqlSource.SourceUrl.Form.ELEMENTS, false,
                OutputCol.Origin.PHYSICAL));
        // a live source's file: a bound pointer (DuckDB's read_json_objects), any other scheme refused
        readAll(url("file:///tmp/a%20b/x.json", "u0", SqlSource.SourceUrl.Form.RECORDS, false, OutputCol.Origin.PHYSICAL));
        readAll(url("http://example.com/x.json", "u0", SqlSource.SourceUrl.Form.RECORDS, false,
                OutputCol.Origin.PHYSICAL));
        // a negative count bound before: refused by the record's constructor (the seam's)
    }

    // ---- theme 3: a CSV file's load -- each dialect's reader, or its refusal by name

    static SqlDdl.ColumnType plain(SqlDdl.ColumnType.Kind k) {
        return new SqlDdl.ColumnType.Plain(k);
    }

    static void load(SqlDml.LoadCsv l) {
        add("csvLoad", l);
        add("dml.render", l);
        add("dml.renderStatement", l);
    }

    static void t3() {
        SqlDdl.ColumnType bigint = plain(SqlDdl.ColumnType.Kind.BIGINT);
        SqlDdl.ColumnType varchar = new SqlDdl.ColumnType.Sized("VARCHAR", 10);
        SqlDdl.ColumnType decimal = new SqlDdl.ColumnType.Scaled("DECIMAL", 10, 2);
        SqlDdl.ColumnType date = plain(SqlDdl.ColumnType.Kind.DATE);
        load(new SqlDml.LoadCsv(null, "T", NameQuoting.BARE, List.of("a", "b"), Set.of(), List.of(bigint, varchar), ',',
                '"', 500));
        load(new SqlDml.LoadCsv("S", "T", new NameQuoting(true, true), List.of("a", "B"), Set.of("B"),
                List.of(bigint, varchar), ';', '\'', 2));
        load(new SqlDml.LoadCsv(null, "one", NameQuoting.BARE, List.of("x"), Set.of(), List.of(decimal), '|', '"', 1));
        load(new SqlDml.LoadCsv("sch", "Wide", new NameQuoting(false, true), List.of("a", "b", "c"), Set.of(),
                List.of(bigint, date, decimal), ',', '"', 2048));
        // white space as the delimiter or the quote: H2's CSVREAD takes none in its options
        load(new SqlDml.LoadCsv(null, "T", NameQuoting.BARE, List.of("a"), Set.of(), List.of(bigint), '\t', '"', 500));
        load(new SqlDml.LoadCsv(null, "T", NameQuoting.BARE, List.of("a"), Set.of(), List.of(bigint), ',', ' ', 500));
        load(new SqlDml.LoadCsv(null, "T", NameQuoting.BARE, List.of("a"), Set.of(), List.of(bigint), ' ', '"',
                500));
        // a delimiter past ASCII, a name holding a quote
        load(new SqlDml.LoadCsv(null, "T", NameQuoting.BARE, List.of("a\"b", "c"), Set.of("a\"b"),
                List.of(varchar, varchar), 'é', '"', 16));
        // a reserved word as a column, a table named as one
        load(new SqlDml.LoadCsv(null, "order", NameQuoting.BARE, List.of("select", "key"), Set.of(),
                List.of(bigint, varchar), ',', '"', 500));
    }

    // ---- theme 5: tables and sessions -- a host's copy, a session's table and its drop, H2's freed words

    static SqlDdl.Column col(String name, boolean quoted, SqlDdl.ColumnType t, boolean pk) {
        return new SqlDdl.Column(name, quoted, t, pk, pk);
    }

    static void t5() {
        SqlDdl.ColumnType bigint = plain(SqlDdl.ColumnType.Kind.BIGINT);
        SqlDdl.ColumnType varchar = new SqlDdl.ColumnType.Sized("VARCHAR", 10);
        // a snapshot's copy: CREATE TABLE ... AS, each name delimited (every projection aliased: the labels are
        // another theme's)
        SqlQuery q = select(t(), List.of(p(c("n"), "n"), p(c("s"), "s")), call(SqlFn.GREATER, c("n"),
                new SqlExpr.IntLit(1)));
        SqlQuery qp = select(t(), List.of(p(c("n"), "n")), call(SqlFn.GREATER, c("n"), new SqlExpr.PlanParam("lo",
                SqlExpr.PlanParam.Kind.OTHER, false, null, new TypeFact.Typed(BIGINT, true), null)));
        for (SqlQuery query : List.of(q, qp)) {
            for (String schema : java.util.Arrays.asList(null, "snap", "s\"x")) {
                SqlDml.CreateTableAs ct = new SqlDml.CreateTableAs(schema, "copy\"1", query);
                add("dml.render", ct);
                add("dml.renderStatement", ct);
            }
        }
        // a temporary table from a query (ClickHouse's a Memory table of the session)
        for (List<String> cols : List.of(List.<String>of(), List.of("n", "s"))) {
            SqlDml.CreateTempTableAs tt = new SqlDml.CreateTempTableAs("legend_stage_x", q, cols, true);
            add("dml.render", tt);
            add("dml.renderStatement", tt);
        }
        // a table: temporary or the database's own, keyed or not (ClickHouse's MergeTree sorted by its key)
        for (boolean temporary : List.of(false, true)) {
            add("ddl.render", new SqlDdl.CreateTable(null, "T", NameQuoting.BARE, List.of(col("ID", false, bigint, true),
                    col("name", true, varchar, false)), temporary));
            add("ddl.render", new SqlDdl.CreateTable("S", "T", NameQuoting.BARE, List.of(col("a", false, bigint, true),
                    col("b", false, bigint, true), col("c", false, varchar, false)), temporary));
            add("ddl.render", new SqlDdl.CreateTable(null, "T", NameQuoting.BARE, List.of(col("x", false, varchar, false)),
                    temporary));
            // a session's own table's drop (ClickHouse names it), and the database's
            add("ddl.render", new SqlDdl.DropTable(null, "legend_stage_x", NameQuoting.BARE, temporary));
            add("ddl.render", new SqlDdl.DropTable("S", "T", new NameQuoting(true, true), temporary));
        }
        // H2's own keywords the engine's session frees: a column, an alias, a table, a DDL column named so
        List<OutputCol> freed = List.of(oc("key", VARCHAR), oc("value", BIGINT), oc("YEAR", BIGINT), oc("Day", DATE),
                oc("over", VARCHAR), oc("a\"b", VARCHAR), oc("\"date\"", VARCHAR), oc("\"a\"b\"", VARCHAR));
        SqlSource ft = new SqlSource.Table("user", "t0", freed, false, Map.of(), NameQuoting.BARE);
        List<SqlSelect.Projection> ps = new ArrayList<>();
        for (OutputCol o : freed) {
            ps.add(p(SqlExpr.Column.of("t0", freed, o.name()), o.name()));
        }
        ps.add(p(new SqlExpr.IntLit(1), "end"));
        add("query.render", select(ft, ps, null));
        add("query.renderStatement", select(ft, ps, null));
        add("ddl.render", new SqlDdl.CreateTable(null, "value", NameQuoting.BARE, List.of(col("key", false, bigint, true),
                col("set", false, varchar, false), col("over", false, varchar, false)), false));
        add("dml.render", new SqlDml.InsertValues(null, "key", NameQuoting.BARE, List.of("key", "year"), Set.of(),
                List.of(List.of(new SqlExpr.IntLit(1), new SqlExpr.IntLit(2)))));
    }

    // ---- part 2, theme 1: the result labels -- each column the root answers labeled, a root star spelled

    static final List<OutputCol> U_COLUMNS = List.of(new OutputCol("k", BIGINT, false, OutputCol.Origin.PHYSICAL),
            new OutputCol("Name", VARCHAR, true, OutputCol.Origin.PHYSICAL_QUOTED), oc("year", BIGINT));

    static SqlSource u(String alias) {
        return new SqlSource.Table("u", alias, U_COLUMNS, false, Map.of(), NameQuoting.BARE);
    }

    static SqlSelect.Projection bare(SqlExpr e) {
        return new SqlSelect.Projection(e, null, e.type() instanceof TypeFact.Typed t
                ? new OutputCol(e instanceof SqlExpr.Column c ? c.name() : "x", t.type(), true) : null);
    }

    static void both(SqlQuery q) {
        add("query.render", q);
        add("query.renderStatement", q);
    }

    static SqlSelect sel(SqlSource from, List<SqlSelect.Projection> ps) {
        return new SqlSelect(ps, false, from, null, List.of(), null, null, List.of(), null, null, List.of());
    }

    static void labels() {
        SqlExpr n = c("n");
        // a star at the root: the bare select, a table's star, a star with exceptions
        both(SqlSelect.starOf(t()));
        both(sel(t(), List.of(new SqlSelect.Projection(new SqlExpr.Star("t0"), null, null))));
        both(sel(t(), List.of(new SqlSelect.Projection(new SqlExpr.StarExcept("t0", List.of("n", "d")), null, null),
                p(call(SqlFn.PLUS, n, new SqlExpr.IntLit(1)), "n1"))));
        both(sel(t(), List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null), bare(c("s")))));
        // columns projected under their own names, beside an aliased one and a computed one of no name
        both(sel(t(), List.of(bare(c("s")), bare(n), p(c("d"), "dd"), new SqlSelect.Projection(
                call(SqlFn.PLUS, n, new SqlExpr.IntLit(1)), null, null))));
        // a join's stars: each side in turn, a padded side's columns nullable; one side's star alone
        for (SqlSource.Join.Kind kind : List.of(SqlSource.Join.Kind.INNER, SqlSource.Join.Kind.LEFT,
                SqlSource.Join.Kind.RIGHT, SqlSource.Join.Kind.FULL)) {
            SqlSource j = new SqlSource.Join(t(), u("t1"), kind, call(SqlFn.EQUAL, n,
                    SqlExpr.Column.of("t1", U_COLUMNS, "k")));
            both(SqlSelect.starOf(j));
            both(sel(j, List.of(new SqlSelect.Projection(new SqlExpr.Star("t1"), null, null), bare(c("s")))));
            both(sel(j, List.of(new SqlSelect.Projection(new SqlExpr.StarExcept(null, List.of("year", "ts")), null,
                    null))));
        }
        SqlSource cross = new SqlSource.Join(t(), u("t1"), SqlSource.Join.Kind.CROSS, null);
        both(SqlSelect.starOf(cross));
        // a source that declares no columns (a person's raw SQL): its star kept whole, the other columns labeled
        SqlSource raw = new SqlSource.RawSql("select 1 as \"a\"", "r0", List.of(), "DuckDb");
        both(SqlSelect.starOf(raw));
        SqlSource rawJoin = new SqlSource.Join(t(), raw, SqlSource.Join.Kind.CROSS, null);
        both(sel(rawJoin, List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null), bare(c("s")))));
        both(sel(rawJoin, List.of(new SqlSelect.Projection(new SqlExpr.Star("t0"), null, null),
                new SqlSelect.Projection(new SqlExpr.Star("r0"), null, null))));
        SqlSource rawCols = new SqlSource.RawSql("select 1 as \"a\"", "r0", List.of(oc("a", BIGINT)), "DuckDb");
        both(SqlSelect.starOf(rawCols));
        // a union's branches and a WITH's body, each labeled; a CTE's star
        SqlSelect b1 = sel(t(), List.of(bare(c("s")), bare(n)));
        SqlSelect b2 = sel(t(), List.of(bare(c("s")), p(call(SqlFn.PLUS, n, new SqlExpr.IntLit(1)), "n")));
        both(new com.legend.sql.SqlUnion(List.of(b1, b2), true, b1.outputs()));
        both(new com.legend.sql.SqlUnion(List.of(SqlSelect.starOf(t()), SqlSelect.starOf(t())), false, COLUMNS));
        com.legend.sql.SqlWith.Cte cte = new com.legend.sql.SqlWith.Cte("c0", sel(t(), List.of(bare(c("s")), bare(n))),
                false);
        SqlSource cr = new SqlSource.Cte("c0", "c1", List.of(oc("s", VARCHAR), oc("n", BIGINT)));
        both(new com.legend.sql.SqlWith(List.of(cte), SqlSelect.starOf(cr), false));
        both(new com.legend.sql.SqlWith(List.of(cte), sel(cr, List.of(bare(SqlExpr.Column.of("c1",
                List.of(oc("s", VARCHAR)), "s")))), false));
        // a literal relation's star
        SqlSource values = new SqlSource.Values(List.of(List.of(new SqlExpr.IntLit(1), new SqlExpr.StringLit("a"))),
                List.of("x", "y"), "v0", List.of(oc("x", BIGINT), oc("y", VARCHAR)));
        both(SqlSelect.starOf(values));
        // a stored read under its column's name (a JSON column, read as text where the dialect reads it so)
        SqlSource stored = new SqlSource.Table("t", "t0", COLUMNS, false,
                Map.of("s", new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.JSON)), NameQuoting.BARE);
        both(sel(stored, List.of(bare(c("s")), bare(n))));
        both(SqlSelect.starOf(stored));
        // a name the database stores in another case, a quoted declaration, a reserved word
        both(sel(u("t1"), List.of(bare(SqlExpr.Column.of("t1", U_COLUMNS, "k")), bare(SqlExpr.Column.of("t1",
                U_COLUMNS, "Name")), bare(SqlExpr.Column.of("t1", U_COLUMNS, "year")))));
        // a snapshot's copy of a star, labeled as the query's own root
        for (SqlQuery q : List.<SqlQuery>of(SqlSelect.starOf(t()), b1)) {
            SqlDml.CreateTableAs ct = new SqlDml.CreateTableAs(null, "copy", q);
            add("dml.render", ct);
            add("dml.renderStatement", ct);
        }
        // a session's table from a query and an insert's select: no labels (only a query's root and a copy's)
        add("dml.render", new SqlDml.CreateTempTableAs("legend_stage_x", SqlSelect.starOf(t()), List.of(), true));
    }

    // ---- part 2, theme 2: the select passes -- SelectMerge, ProjectionWrapsFold, SelectLayers, SharedRelationsInPlace

    static SqlSource below(SqlSelect inner, String alias) {
        return new SqlSource.Subselect(inner, alias, null);
    }

    /** A column of the subselect {@code alias} over {@code inner}, stamped by its outputs (the lowering's door). */
    static SqlExpr sc(String alias, SqlSelect inner, String name) {
        return SqlExpr.Column.of(alias, inner.outputs(), name);
    }

    static SqlSelect over(SqlSource from, SqlSelect.Projection... ps) {
        return sel(from, List.of(ps));
    }

    static SqlSelect with(SqlSelect s, SqlExpr where, List<SqlExpr> groupBy, SqlExpr having, List<SqlSelect.SortKey> orderBy,
            Long limit, Long offset, boolean distinct) {
        return new SqlSelect(s.projections(), distinct, s.from(), where, groupBy, having, null, orderBy, limit, offset,
                List.of());
    }

    static SqlSelect.SortKey asc(SqlExpr e) {
        return new SqlSelect.SortKey(e, true, null, null);
    }

    static SqlExpr win(SqlAggLike fn, List<SqlExpr> partition, List<SqlSelect.SortKey> order) {
        return new SqlExpr.WindowCall(fn.agg(), partition, order, null);
    }

    interface SqlAggLike {
        com.legend.sql.SqlAgg agg();
    }

    static SqlAggLike avg(SqlExpr x) {
        return () -> new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.AVG, List.of(x), false, List.of());
    }

    static SqlAggLike sum(SqlExpr x) {
        return () -> new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.SUM, List.of(x), false, List.of());
    }

    static SqlAggLike rowNumber() {
        return () -> new com.legend.sql.SqlAgg.RankingFn(com.legend.sql.SqlAgg.Fn.ROW_NUMBER, List.of());
    }

    static SqlAggLike lag(SqlExpr x) {
        return () -> new com.legend.sql.SqlAgg.RankingFn(com.legend.sql.SqlAgg.Fn.LAG, List.of(x, new SqlExpr.IntLit(1)));
    }

    static void merge() {
        SqlExpr n = c("n");
        SqlExpr one = new SqlExpr.IntLit(1);
        SqlExpr plus1 = call(SqlFn.PLUS, n, one);
        // SelectMerge: a rename over a computed value; a star over the subselect; three levels merged in turn
        SqlSelect in1 = over(t(), p(c("s"), "s"), p(plus1, "m"), p(c("d"), "d"));
        both(over(below(in1, "q1"), p(sc("q1", in1, "s"), "s"), p(sc("q1", in1, "m"), "m2")));
        both(SqlSelect.starOf(below(in1, "q1")));
        SqlSelect in2 = over(below(in1, "q1"), p(sc("q1", in1, "s"), "s"), p(call(SqlFn.TIMES, sc("q1", in1, "m"),
                new SqlExpr.IntLit(2)), "mm"));
        both(over(below(in2, "q2"), p(sc("q2", in2, "mm"), "mm"), p(sc("q2", in2, "s"), "x")));
        // a table column under its own name: its alias kept where the database labels the bare name otherwise
        SqlSelect named = over(t(), p(c("s"), "s"), p(c("n"), "N"));
        both(over(below(named, "q1"), p(sc("q1", named, "s"), "s"), p(sc("q1", named, "N"), "N")));
        SqlSelect quoted = over(u("t1"), p(SqlExpr.Column.of("t1", U_COLUMNS, "Name"), "Name"),
                p(SqlExpr.Column.of("t1", U_COLUMNS, "k"), "k"));
        both(over(below(quoted, "q1"), p(sc("q1", quoted, "Name"), "Name"), p(sc("q1", quoted, "k"), "k")));
        // what keeps a level: DISTINCT, ORDER BY, LIMIT, OFFSET inside
        both(over(below(with(in1, null, List.of(), null, List.of(), null, null, true), "q1"), p(sc("q1", in1, "s"), "s")));
        both(over(below(with(in1, null, List.of(), null, List.of(asc(c("n"))), null, null, false), "q1"),
                p(sc("q1", in1, "s"), "s")));
        both(over(below(with(in1, null, List.of(), null, List.of(), 5L, null, false), "q1"), p(sc("q1", in1, "s"), "s")));
        both(over(below(with(in1, null, List.of(), null, List.of(), 5L, 2L, false), "q1"), p(sc("q1", in1, "s"), "s")));
        // the filters joined: both raise nothing; the outer's raises
        SqlSelect filtered = with(in1, call(SqlFn.GREATER, n, one), List.of(), null, List.of(), null, null, false);
        SqlSelect outerF = over(below(filtered, "q1"), p(sc("q1", in1, "s"), "s"), p(sc("q1", in1, "m"), "m"));
        both(with(outerF, call(SqlFn.LESS, sc("q1", in1, "m"), new SqlExpr.IntLit(9)), List.of(), null, List.of(), null,
                null, false));
        both(with(outerF, call(SqlFn.EQUAL, call(SqlFn.PARSE_INT, sc("q1", in1, "s")), one), List.of(), null, List.of(),
                null, null, false));
        // the outer orders, limits, is DISTINCT
        both(with(outerF, null, List.of(), null, List.of(asc(sc("q1", in1, "m"))), 3L, 1L, true));
        // a grouped subselect: under an outer that projects or orders by its keys; not under a filter, nor an order by
        // its aggregate
        SqlSelect grouped = new SqlSelect(List.of(p(c("s"), "s"), p(new com.legend.sql.SqlAgg.Reducer(
                com.legend.sql.SqlAgg.Fn.SUM, List.of(n), false, List.of()), "total")), false, t(), null, List.of(c("s")),
                null, null, List.of(), null, null, List.of());
        SqlSelect overG = over(below(grouped, "g"), p(sc("g", grouped, "s"), "s"), p(sc("g", grouped, "total"), "t"));
        both(overG);
        both(with(overG, null, List.of(), null, List.of(asc(sc("g", grouped, "s"))), 10L, null, false));
        both(with(overG, null, List.of(), null, List.of(asc(sc("g", grouped, "total"))), null, null, false));
        both(with(overG, call(SqlFn.GREATER, sc("g", grouped, "total"), one), List.of(), null, List.of(), null, null,
                false));
        // a windowed subselect: the outer's windows beside its own unless they read its window values
        SqlSelect windowed = over(t(), p(c("s"), "s"), p(n, "n"), p(win(rowNumber(), List.of(c("s")), List.of(asc(n))),
                "rn"));
        both(over(below(windowed, "w"), p(sc("w", windowed, "s"), "s"), p(sc("w", windowed, "rn"), "rn"),
                p(win(sum(sc("w", windowed, "n")), List.of(sc("w", windowed, "s")), List.of()), "tot")));
        both(over(below(windowed, "w"), p(sc("w", windowed, "s"), "s"),
                p(win(sum(sc("w", windowed, "rn")), List.of(sc("w", windowed, "s")), List.of()), "tot")));
        both(with(over(below(windowed, "w"), p(sc("w", windowed, "s"), "s")), call(SqlFn.GREATER,
                sc("w", windowed, "rn"), one), List.of(), null, List.of(), null, null, false));
        // a computed value read twice; a plain column read twice
        both(over(below(in1, "q1"), p(sc("q1", in1, "m"), "a"), p(sc("q1", in1, "m"), "b")));
        both(over(below(in1, "q1"), p(sc("q1", in1, "s"), "a"), p(sc("q1", in1, "s"), "b")));
        // a value that may raise: read once as its own projection; read in an expression; unread; under a limit
        SqlSelect raising = over(t(), p(c("s"), "s"), p(call(SqlFn.PARSE_INT, c("s")), "i"), p(new SqlExpr.Cast(c("s"),
                BIGINT), "c"));
        both(over(below(raising, "r"), p(sc("r", raising, "i"), "i"), p(sc("r", raising, "c"), "c")));
        both(over(below(raising, "r"), p(call(SqlFn.PLUS, sc("r", raising, "i"), one), "i1"), p(sc("r", raising, "c"),
                "c")));
        both(over(below(raising, "r"), p(sc("r", raising, "s"), "s")));
        both(with(over(below(raising, "r"), p(sc("r", raising, "i"), "i"), p(sc("r", raising, "c"), "c")), null,
                List.of(), null, List.of(), 4L, null, false));
        // an unread plain value dropped
        both(over(below(in1, "q1"), p(sc("q1", in1, "s"), "s")));
        // reads the pass does not follow: an unqualified name, a subquery
        both(over(below(in1, "q1"), p(new SqlExpr.Column(null, "s"), "s")));
        both(over(below(in1, "q1"), p(sc("q1", in1, "s"), "s"), p(new SqlExpr.ScalarSubquery(over(t(), p(n, "n"))),
                "x")));
        // a constant key never made: GROUP BY or ORDER BY a constant column
        SqlSelect constant = over(t(), p(c("s"), "s"), p(new SqlExpr.IntLit(7), "k"));
        both(new SqlSelect(List.of(p(sc("q1", constant, "k"), "k")), false, below(constant, "q1"), null,
                List.of(sc("q1", constant, "k")), null, null, List.of(), null, null, List.of()));
        both(with(over(below(constant, "q1"), p(sc("q1", constant, "s"), "s")), null, List.of(), null,
                List.of(asc(sc("q1", constant, "k"))), null, null, false));
        // the outer groups a plain subselect
        both(new SqlSelect(List.of(p(sc("q1", in1, "s"), "s"), p(new com.legend.sql.SqlAgg.Reducer(
                com.legend.sql.SqlAgg.Fn.SUM, List.of(sc("q1", in1, "m")), false, List.of()), "total")), false,
                below(in1, "q1"), null, List.of(sc("q1", in1, "s")), null, null, List.of(), null, null, List.of()));
        // a random draw read twice
        SqlSelect draws = over(t(), p(c("s"), "s"), p(call(SqlFn.RANDOM), "r"));
        both(over(below(draws, "q1"), p(sc("q1", draws, "r"), "a"), p(sc("q1", draws, "r"), "b")));
        both(over(below(draws, "q1"), p(sc("q1", draws, "r"), "a")));

        // ProjectionWrapsFold (H2's): a wrap that names or narrows a filtered subselect's columns
        SqlSelect pinner = with(over(t(), p(c("s"), "SYMBOL"), p(c("d"), "CLOSE"), p(call(SqlFn.UNNEST, new SqlExpr
                .ArrayLit(List.of(one))), "u")), call(SqlFn.GREATER, c("d"), c("d")), List.of(), null, List.of(), null, null,
                false);
        both(over(below(pinner, "t1"), p(sc("t1", pinner, "SYMBOL"), "S"), p(sc("t1", pinner, "CLOSE"), "CLOSE"),
                p(sc("t1", pinner, "u"), "u")));
        both(over(below(pinner, "t1"), p(sc("t1", pinner, "SYMBOL"), "S")));
        SqlSelect pplain = with(over(t(), p(c("s"), "SYMBOL"), p(plus1, "m")), call(SqlFn.GREATER, c("d"), c("d")),
                List.of(), null, List.of(), null, null, false);
        both(over(below(pplain, "t1"), p(sc("t1", pplain, "SYMBOL"), "S"), p(sc("t1", pplain, "m"), "m")));
        both(over(below(pplain, "t1"), p(sc("t1", pplain, "m"), "a"), p(sc("t1", pplain, "m"), "b")));
        both(over(below(with(pplain, pplain.where(), List.of(), null, List.of(), null, null, true), "t1"),
                p(sc("t1", pplain, "SYMBOL"), "S")));

        // SelectLayers: SelectLayersTest's chains over PRICES (untyped columns) and over the typed table
        SqlSource prices = new SqlSource.Table("PRICES", "t0", List.of(), false, Map.of(), NameQuoting.BARE);
        java.util.function.BiFunction<String, String, SqlExpr> col = (table, name) -> "t0".equals(table)
                ? SqlExpr.Column.physical(table, name) : SqlExpr.Column.derived(table, name);
        java.util.function.BiFunction<String, SqlAggLike, SqlExpr> ov = (table, fn) -> win(fn, List.of(col.apply(table,
                "SYMBOL")), List.of(asc(col.apply(table, "DAY"))));
        java.util.function.BiFunction<SqlExpr, String, SqlSelect.Projection> as = (e, nm) -> new SqlSelect.Projection(e,
                nm, null);
        SqlSelect l1 = SqlSelect.starOf(prices).withProjections(List.of(as.apply(col.apply("t0", "SYMBOL"), "SYMBOL"),
                as.apply(col.apply("t0", "DAY"), "DAY"), as.apply(col.apply("t0", "CLOSE"), "CLOSE"),
                as.apply(ov.apply("t0", avg(col.apply("t0", "CLOSE"))), "a")));
        SqlSelect l2 = SqlSelect.starOf(below(l1, "t1")).withProjections(List.of(as.apply(col.apply("t1", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t1", "DAY"), "DAY"), as.apply(col.apply("t1", "CLOSE"), "CLOSE"),
                as.apply(call(SqlFn.TIMES, col.apply("t1", "a"), new SqlExpr.IntLit(2)), "b")));
        SqlSelect twoWords = SqlSelect.starOf(below(l2, "t2")).withProjections(List.of(as.apply(col.apply("t2",
                "SYMBOL"), "SYMBOL"), as.apply(col.apply("t2", "DAY"), "DAY"), as.apply(col.apply("t2", "b"), "b"),
                as.apply(ov.apply("t2", avg(col.apply("t2", "CLOSE"))), "c")));
        both(twoWords);
        SqlSelect r1 = SqlSelect.starOf(prices).withProjections(List.of(as.apply(col.apply("t0", "SYMBOL"), "SYMBOL"),
                as.apply(col.apply("t0", "DAY"), "DAY"), as.apply(ov.apply("t0", avg(col.apply("t0", "CLOSE"))), "a")));
        SqlSelect r2 = SqlSelect.starOf(below(r1, "t1")).withProjections(List.of(as.apply(col.apply("t1", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t1", "DAY"), "DAY"), as.apply(call(SqlFn.TIMES, col.apply("t1", "a"),
                new SqlExpr.IntLit(2)), "b")));
        SqlSelect r3 = SqlSelect.starOf(below(r2, "t2")).withProjections(List.of(as.apply(col.apply("t2", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t2", "DAY"), "DAY"), as.apply(ov.apply("t2", lag(col.apply("t2", "b"))),
                "l")));
        SqlSelect r4 = SqlSelect.starOf(below(r3, "t3")).withProjections(List.of(as.apply(col.apply("t3", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t3", "DAY"), "DAY"), as.apply(call(SqlFn.PLUS, col.apply("t3", "l"), one),
                "m")));
        both(r4);
        SqlSelect z1 = SqlSelect.starOf(prices).withProjections(List.of(as.apply(col.apply("t0", "SYMBOL"), "SYMBOL"),
                as.apply(col.apply("t0", "DAY"), "DAY"), as.apply(call(SqlFn.MINUS, col.apply("t0", "CLOSE"),
                        ov.apply("t0", avg(col.apply("t0", "CLOSE")))), "z")));
        SqlSelect z2 = SqlSelect.starOf(below(z1, "t1")).withProjections(List.of(as.apply(col.apply("t1", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t1", "DAY"), "DAY"), as.apply(ov.apply("t1", avg(col.apply("t1", "z"))),
                "zz")));
        SqlSelect z3 = SqlSelect.starOf(below(z2, "t2")).withProjections(List.of(as.apply(col.apply("t2", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t2", "DAY"), "DAY"), as.apply(call(SqlFn.PLUS, col.apply("t2", "zz"), one),
                "r")));
        SqlSelect z4 = SqlSelect.starOf(below(z3, "t3")).withProjections(List.of(as.apply(col.apply("t3", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t3", "DAY"), "DAY"), as.apply(col.apply("t3", "r"), "r")));
        both(z4);
        // a chain of row values alone; a LIMIT and a filter end the chain; a draw a value of its own level
        SqlSelect v1 = SqlSelect.starOf(prices).withProjections(List.of(as.apply(col.apply("t0", "SYMBOL"), "SYMBOL"),
                as.apply(call(SqlFn.PLUS, col.apply("t0", "CLOSE"), col.apply("t0", "CLOSE")), "x")));
        both(SqlSelect.starOf(below(v1, "t1")).withProjections(List.of(as.apply(col.apply("t1", "SYMBOL"), "SYMBOL"),
                as.apply(call(SqlFn.PLUS, col.apply("t1", "x"), col.apply("t1", "x")), "y"))));
        SqlSelect cut = new SqlSelect(r1.projections(), false, prices, null, List.of(), null, null, List.of(), 5L, null,
                List.of());
        both(SqlSelect.starOf(below(cut, "t1")).withProjections(List.of(as.apply(col.apply("t1", "SYMBOL"), "SYMBOL"),
                as.apply(ov.apply("t1", avg(col.apply("t1", "a"))), "aa"))));
        both(SqlSelect.starOf(below(r1, "t1")).withProjections(List.of(as.apply(col.apply("t1", "SYMBOL"), "SYMBOL"),
                as.apply(ov.apply("t1", avg(col.apply("t1", "a"))), "aa"))).withWhere(call(SqlFn.GREATER,
                col.apply("t1", "a"), one)));
        for (SqlFn draw : List.of(SqlFn.RANDOM, SqlFn.GUID)) {
            SqlSelect d1 = SqlSelect.starOf(prices).withProjections(List.of(as.apply(col.apply("t0", "SYMBOL"),
                    "SYMBOL"), as.apply(col.apply("t0", "DAY"), "DAY"), as.apply(call(draw), "r"), as.apply(col.apply("t0",
                    "CLOSE"), "CLOSE")));
            both(SqlSelect.starOf(below(d1, "t1")).withProjections(List.of(as.apply(col.apply("t1", "r"), "a"),
                    as.apply(col.apply("t1", "r"), "b"), as.apply(ov.apply("t1", avg(col.apply("t1", "CLOSE"))), "s"))));
        }
        // a window read twice by a large expression (the inline budget), a raising value below the top, a level whose
        // value names an upper level's column (a fresh lv_ name), a typed chain over the table
        SqlExpr big = call(SqlFn.PLUS, call(SqlFn.TIMES, col.apply("t1", "a"), col.apply("t1", "a")), call(SqlFn.TIMES,
                call(SqlFn.MINUS, col.apply("t1", "a"), one), call(SqlFn.PLUS, col.apply("t1", "a"), one)));
        SqlSelect b2 = SqlSelect.starOf(below(r1, "t1")).withProjections(List.of(as.apply(col.apply("t1", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t1", "DAY"), "DAY"), as.apply(big, "big")));
        SqlSelect b3 = SqlSelect.starOf(below(b2, "t2")).withProjections(List.of(as.apply(col.apply("t2", "SYMBOL"),
                "SYMBOL"), as.apply(call(SqlFn.PLUS, col.apply("t2", "big"), col.apply("t2", "big")), "x"),
                as.apply(call(SqlFn.MINUS, col.apply("t2", "big"), col.apply("t2", "big")), "y"),
                as.apply(ov.apply("t2", avg(col.apply("t2", "big"))), "w")));
        both(b3);
        SqlSelect e2 = SqlSelect.starOf(below(r1, "t1")).withProjections(List.of(as.apply(col.apply("t1", "SYMBOL"),
                "SYMBOL"), as.apply(col.apply("t1", "DAY"), "DAY"), as.apply(call(SqlFn.PARSE_INT, col.apply("t1",
                "SYMBOL")), "p"), as.apply(col.apply("t1", "a"), "a")));
        SqlSelect e3 = SqlSelect.starOf(below(e2, "t2")).withProjections(List.of(as.apply(col.apply("t2", "SYMBOL"),
                "SYMBOL"), as.apply(ov.apply("t2", avg(col.apply("t2", "a"))), "aa")));
        both(e3);
        SqlSelect tw1 = over(t(), p(c("s"), "s"), p(n, "n"), p(win(avg(c("d")), List.of(c("s")), List.of(asc(n))), "a"));
        SqlSelect tw2 = over(below(tw1, "q1"), p(sc("q1", tw1, "s"), "s"), p(sc("q1", tw1, "n"), "n"),
                p(call(SqlFn.TIMES, sc("q1", tw1, "a"), new SqlExpr.FloatLit(2.0)), "b"), p(sc("q1", tw1, "a"), "a"));
        SqlSelect tw3 = over(below(tw2, "q2"), p(sc("q2", tw2, "s"), "s"), p(sc("q2", tw2, "b"), "b"),
                p(win(avg(sc("q2", tw2, "a")), List.of(sc("q2", tw2, "s")), List.of(asc(sc("q2", tw2, "n")))), "c"));
        both(tw3);

        // SharedRelationsInPlace: a relation read twice (WITH __let0), one read by another, a CTE of the statement's own
        SqlSelect shared = over(t(), p(c("s"), "s"), p(n, "n"));
        List<OutputCol> sharedOut = shared.outputs();
        SqlSource r0 = new SqlSource.Cte("__let0", "a", sharedOut);
        SqlSource r1s = new SqlSource.Cte("__let0", "b", sharedOut);
        SqlSource joined = new SqlSource.Join(r0, r1s, SqlSource.Join.Kind.INNER, call(SqlFn.EQUAL,
                SqlExpr.Column.of("a", sharedOut, "n"), SqlExpr.Column.of("b", sharedOut, "n")));
        SqlQuery twice = new com.legend.sql.SqlWith(List.of(new com.legend.sql.SqlWith.Cte("__let0", shared, false)),
                over(joined, p(SqlExpr.Column.of("a", sharedOut, "s"), "s"), p(SqlExpr.Column.of("b", sharedOut, "n"),
                        "n")), false);
        SqlSelect second = over(new SqlSource.Cte("__let0", "x", sharedOut), p(SqlExpr.Column.of("x", sharedOut, "s"),
                "s"));
        SqlQuery chained = new com.legend.sql.SqlWith(List.of(new com.legend.sql.SqlWith.Cte("__let0", shared, false),
                new com.legend.sql.SqlWith.Cte("__let1", second, false), new com.legend.sql.SqlWith.Cte("own",
                        SqlSelect.starOf(new SqlSource.Cte("__let1", "y", second.outputs())), true)),
                SqlSelect.starOf(new SqlSource.Cte("own", "z", second.outputs())), false);
        SqlQuery none = new com.legend.sql.SqlWith(List.of(new com.legend.sql.SqlWith.Cte("own", shared, false)),
                SqlSelect.starOf(new SqlSource.Cte("own", "z", sharedOut)), false);
        for (SqlQuery q : List.of(twice, chained, none)) {
            both(q);
            addOne("DuckDb", "sharedRelationsInPlace", q);
        }
    }

    // ---- part 2, theme 3: CarrierStrategies -- an as-of join as one window pass, a star over it spelled

    static final List<OutputCol> EV = List.of(oc("id", BIGINT), oc("k", VARCHAR), oc("et", BIGINT), oc("active", BIGINT));
    static final List<OutputCol> TK = List.of(oc("k2", VARCHAR), oc("ts", BIGINT), oc("value", DOUBLE));

    static SqlSource ev(String alias) {
        return new SqlSource.Table("events", alias, EV, false, Map.of(), NameQuoting.BARE);
    }

    static SqlSource tk(String alias) {
        return new SqlSource.Table("ticks", alias, TK, false, Map.of(), NameQuoting.BARE);
    }

    static SqlExpr e(String name) {
        return SqlExpr.Column.of("l", EV, name);
    }

    static SqlExpr r(String name) {
        return SqlExpr.Column.of("r", TK, name);
    }

    static SqlSource asOf(SqlSource left, SqlSource right, SqlExpr on) {
        return new SqlSource.Join(left, right, SqlSource.Join.Kind.ASOF_LEFT, on);
    }

    static SqlExpr and(SqlExpr a, SqlExpr b) {
        return call(SqlFn.AND, a, b);
    }

    static void carrier() {
        SqlExpr keys = call(SqlFn.EQUAL, e("k"), r("k2"));
        List<SqlExpr> ons = new ArrayList<>();
        for (SqlFn op : List.of(SqlFn.GREATER_EQUAL, SqlFn.GREATER, SqlFn.LESS_EQUAL, SqlFn.LESS)) {
            ons.add(call(op, e("et"), r("ts")));
            ons.add(and(keys, call(op, e("et"), r("ts"))));
            // the right's column first: the inequality read flipped
            ons.add(and(call(SqlFn.EQUAL, r("k2"), e("k")), call(op, r("ts"), e("et"))));
        }
        // a right-only and a left-only condition, a parenthesized conjunction, two keys
        ons.add(and(and(keys, call(SqlFn.GREATER_EQUAL, e("et"), r("ts"))), call(SqlFn.GREATER, r("value"),
                new SqlExpr.FloatLit(0.0))));
        ons.add(and(call(SqlFn.EQUAL, e("active"), new SqlExpr.IntLit(1)), call(SqlFn.GREATER_EQUAL, e("et"), r("ts"))));
        ons.add(and(keys, new SqlExpr.Group(and(call(SqlFn.IS_NOT_NULL, r("ts")), call(SqlFn.GREATER_EQUAL, e("et"),
                r("ts"))))));
        ons.add(and(and(keys, call(SqlFn.EQUAL, e("id"), r("ts"))), call(SqlFn.GREATER_EQUAL, e("et"), r("ts"))));
        // the shapes it does not read (the correlated MAX): two inequalities, a computed side, a constant ON
        ons.add(and(call(SqlFn.GREATER_EQUAL, e("et"), r("ts")), call(SqlFn.LESS, e("id"), r("ts"))));
        ons.add(call(SqlFn.GREATER_EQUAL, e("et"), call(SqlFn.PLUS, r("ts"), new SqlExpr.IntLit(1))));
        ons.add(and(keys, call(SqlFn.GREATER_EQUAL, call(SqlFn.PLUS, e("et"), new SqlExpr.IntLit(0)), r("ts"))));
        for (SqlExpr on : ons) {
            SqlSource j = asOf(ev("l"), tk("r"), on);
            both(SqlSelect.starOf(j));
            both(sel(j, List.of(new SqlSelect.Projection(new SqlExpr.Star("l"), null, null), p(r("value"), "v"))));
        }
        SqlExpr on = and(keys, call(SqlFn.GREATER_EQUAL, e("et"), r("ts")));
        SqlSource j = asOf(ev("l"), tk("r"), on);
        // the stars over it: the right's alone, exceptions, explicit columns
        both(sel(j, List.of(new SqlSelect.Projection(new SqlExpr.Star("r"), null, null))));
        both(sel(j, List.of(new SqlSelect.Projection(new SqlExpr.StarExcept(null, List.of("et", "value")), null, null))));
        both(sel(j, List.of(p(e("id"), "id"), p(r("value"), "v"))));
        // the as-of join padded by an outer join around it; beside another source
        SqlSource outer = new SqlSource.Join(tk("o"), j, SqlSource.Join.Kind.RIGHT, call(SqlFn.EQUAL,
                SqlExpr.Column.of("o", TK, "k2"), e("k")));
        both(SqlSelect.starOf(outer));
        both(sel(outer, List.of(new SqlSelect.Projection(new SqlExpr.Star("l"), null, null))));
        // a left side of literal rows, a subselect, a JSON column (no NULL of its type), a joined left side
        SqlSource values = new SqlSource.Values(List.of(List.of(new SqlExpr.IntLit(1), new SqlExpr.StringLit("a"),
                new SqlExpr.IntLit(10), new SqlExpr.IntLit(1))), List.of("id", "k", "et", "active"), "l", EV);
        both(SqlSelect.starOf(asOf(values, tk("r"), on)));
        SqlSelect inner = over(ev("e0"), p(SqlExpr.Column.of("e0", EV, "id"), "id"), p(SqlExpr.Column.of("e0", EV, "k"),
                "k"), p(SqlExpr.Column.of("e0", EV, "et"), "et"), p(SqlExpr.Column.of("e0", EV, "active"), "active"));
        both(SqlSelect.starOf(asOf(new SqlSource.Subselect(inner, "l", null), tk("r"), on)));
        List<OutputCol> jsonCols = List.of(oc("id", BIGINT), oc("k", VARCHAR), oc("et", BIGINT), oc("doc", JSONT));
        SqlSource jl = new SqlSource.Table("jevents", "l", jsonCols, false, Map.of(), NameQuoting.BARE);
        both(SqlSelect.starOf(asOf(jl, tk("r"), and(call(SqlFn.EQUAL, SqlExpr.Column.of("l", jsonCols, "k"),
                r("k2")), call(SqlFn.GREATER_EQUAL, SqlExpr.Column.of("l", jsonCols, "et"), r("ts"))))));
        SqlSource joinedLeft = new SqlSource.Join(ev("l"), tk("o"), SqlSource.Join.Kind.INNER, call(SqlFn.EQUAL,
                e("k"), SqlExpr.Column.of("o", TK, "k2")));
        both(SqlSelect.starOf(asOf(joinedLeft, tk("r"), on)));
        // under a filter, an order and a limit
        both(new SqlSelect(List.of(), false, j, call(SqlFn.GREATER, e("id"), new SqlExpr.IntLit(0)), List.of(), null,
                null, List.of(asc(e("id"))), 5L, null, SqlSelect.starOf(j).outputs()));
    }

    // ---- part 2, theme 4: the frames -- a bound the database computes, inside its check; Snowflake's long ROWS frames

    static SqlExpr.WindowCall.Frame frame(SqlExpr.WindowCall.Frame.Kind kind, SqlExpr.WindowCall.Frame.Bound from,
            SqlExpr.WindowCall.Frame.Bound to) {
        return new SqlExpr.WindowCall.Frame(kind, from, to);
    }

    static SqlExpr.WindowCall.Frame.Bound cp(SqlExpr e) {
        return new SqlExpr.WindowCall.Frame.Bound.ComputedPreceding(e);
    }

    static SqlExpr.WindowCall.Frame.Bound cf(SqlExpr e) {
        return new SqlExpr.WindowCall.Frame.Bound.ComputedFollowing(e);
    }

    static SqlExpr.WindowCall.Frame.Bound pre(Number n) {
        return SqlExpr.WindowCall.Frame.Bound.Preceding.of(n);
    }

    static SqlExpr.WindowCall.Frame.Bound fol(Number n) {
        return SqlExpr.WindowCall.Frame.Bound.Following.of(n);
    }

    static final SqlExpr.WindowCall.Frame.Bound CUR = new SqlExpr.WindowCall.Frame.Bound.CurrentRow();
    static final SqlExpr.WindowCall.Frame.Bound UP = new SqlExpr.WindowCall.Frame.Bound.UnboundedPreceding();
    static final SqlExpr.WindowCall.Frame.Bound UF = new SqlExpr.WindowCall.Frame.Bound.UnboundedFollowing();

    static SqlExpr framed(com.legend.sql.SqlAgg fn, SqlExpr.WindowCall.Frame f) {
        return new SqlExpr.WindowCall(fn, List.of(c("s")), List.of(asc(c("n"))), f);
    }

    static void frames() {
        SqlExpr.PlanParam w = new SqlExpr.PlanParam("w", SqlExpr.PlanParam.Kind.OTHER, false, null,
                new TypeFact.Typed(BIGINT, false), null);
        SqlExpr back = call(SqlFn.MINUS, w, new SqlExpr.IntLit(1));
        SqlExpr lit = call(SqlFn.PLUS, new SqlExpr.IntLit(1), new SqlExpr.IntLit(2));
        com.legend.sql.SqlAgg sumD = sum(c("d")).agg();
        com.legend.sql.SqlAgg avgD = avg(c("d")).agg();
        SqlExpr.WindowCall.Frame.Kind rows = SqlExpr.WindowCall.Frame.Kind.ROWS;
        SqlExpr.WindowCall.Frame.Kind range = SqlExpr.WindowCall.Frame.Kind.RANGE;
        List<SqlExpr.WindowCall.Frame> fs = List.of(
                frame(rows, cp(w), CUR), frame(rows, cp(back), CUR), frame(rows, UP, cf(w)), frame(rows, cp(lit), fol(2L)),
                frame(rows, pre(3L), cf(back)), frame(rows, cp(w), cf(lit)), frame(rows, cf(w), cf(back)),
                frame(rows, cp(w), cp(back)), frame(rows, cp(w), UF), frame(range, cp(w), CUR), frame(range, UP, cf(lit)),
                frame(range, pre(new java.math.BigDecimal("2.5")), cf(w)), frame(range, pre(1.5), cf(w)),
                new SqlExpr.WindowCall.Frame(rows, cp(w), CUR, true));
        for (SqlExpr.WindowCall.Frame f : fs) {
            e(framed(sumD, f));
        }
        // other window functions over one, a window inside an expression, a ranking function's frame
        SqlExpr.WindowCall.Frame f = frame(rows, cp(w), CUR);
        e(framed(avgD, f));
        e(call(SqlFn.PLUS, framed(sumD, f), new SqlExpr.IntLit(1)));
        e(framed(new com.legend.sql.SqlAgg.ValueFn(com.legend.sql.SqlAgg.Fn.FIRST_VALUE, List.of(c("d"))), f));
        e(framed(new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.COUNT, List.of(), false, List.of()), f));
        both(over(t(), p(c("s"), "s"), p(framed(sumD, f), "a"), p(framed(avgD, frame(rows, cp(back), cf(w))), "b")));

        // LongRowsFramesAsRanges (Snowflake's): ROWS frames past 1000 rows, by their offsets or their span
        List<SqlExpr.WindowCall.Frame> longs = List.of(frame(rows, pre(249999L), CUR), frame(rows, CUR, fol(2000L)),
                frame(rows, pre(600L), fol(600L)), frame(rows, pre(1000L), CUR), frame(rows, pre(999L), CUR),
                frame(rows, UP, fol(1001L)), frame(rows, pre(1001L), UF));
        for (SqlExpr.WindowCall.Frame lf : longs) {
            e(framed(sumD, lf));
        }
        SqlExpr.WindowCall.Frame lf = frame(rows, pre(2000L), CUR);
        // two windows of one partition and order: one number; another order: another number; beside a star
        both(over(t(), p(framed(sumD, lf), "a"), p(framed(avgD, lf), "b"),
                p(new SqlExpr.WindowCall(sumD, List.of(c("s")), List.of(asc(c("d"))), lf), "c")));
        both(sel(t(), List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null), p(framed(sumD, lf), "a"))));
        both(with(over(t(), p(c("s"), "s"), p(framed(avgD, lf), "a")), call(SqlFn.GREATER, c("n"),
                new SqlExpr.IntLit(0)), List.of(), null, List.of(asc(framed(sumD, lf))), 10L, null, false));
        // refused by name: an aggregate not written over numbers, a ranking function, grouped and joined rows
        e(framed(new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.MEDIAN, List.of(c("d")), false, List.of()),
                lf));
        e(framed(new com.legend.sql.SqlAgg.RankingFn(com.legend.sql.SqlAgg.Fn.ROW_NUMBER, List.of()), lf));
        both(new SqlSelect(List.of(p(c("s"), "s"), p(framed(sumD, lf), "a")), false, t(), null, List.of(c("s")), null,
                null, List.of(), null, null, List.of()));
        SqlSource j = new SqlSource.Join(t(), u("t1"), SqlSource.Join.Kind.INNER, call(SqlFn.EQUAL, c("n"),
                SqlExpr.Column.of("t1", U_COLUMNS, "k")));
        both(over(j, p(framed(sumD, lf), "a")));
    }

    // ---- part 2, theme 5: the base renderer's conditions -- WHERE, HAVING, ON, WHEN, AND/OR/NOT operands

    static void ansi() {
        SqlExpr n = c("n");
        SqlExpr gt = call(SqlFn.GREATER, n, new SqlExpr.IntLit(1));
        SqlExpr lt = call(SqlFn.LESS, c("d"), new SqlExpr.FloatLit(2.5));
        SqlExpr isNull = call(SqlFn.IS_NULL, c("s"));
        SqlExpr boolCol = new SqlExpr.Cast(c("s"), SqlType.Scalar.BOOLEAN);
        SqlExpr raise = call(SqlFn.ERROR, new SqlExpr.StringLit("no"));
        List<SqlExpr> conditions = List.of(gt, call(SqlFn.AND, gt, lt), call(SqlFn.OR, gt, call(SqlFn.AND, lt, isNull)),
                call(SqlFn.NOT, gt), call(SqlFn.NOT, call(SqlFn.OR, gt, lt)), call(SqlFn.AND, call(SqlFn.NOT, isNull),
                        call(SqlFn.OR, gt, lt)), boolCol, call(SqlFn.AND, boolCol, gt), call(SqlFn.NOT, boolCol),
                new SqlExpr.Group(call(SqlFn.OR, gt, lt)), new SqlExpr.BoolLit(true));
        for (SqlExpr cond : conditions) {
            where(cond);
            e(new SqlExpr.Case(List.of(new SqlExpr.Case.When(cond, new SqlExpr.IntLit(1))), new SqlExpr.IntLit(0)));
        }
        // a HAVING and a join's ON
        both(new SqlSelect(List.of(p(c("s"), "s"), p(new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.SUM,
                List.of(n), false, List.of()), "t")), false, t(), gt, List.of(c("s")), call(SqlFn.GREATER,
                new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.COUNT, List.of(), false, List.of()),
                new SqlExpr.IntLit(2)), null, List.of(), null, null, List.of()));
        SqlSource j = new SqlSource.Join(t(), u("t1"), SqlSource.Join.Kind.LEFT, call(SqlFn.AND, call(SqlFn.EQUAL, n,
                SqlExpr.Column.of("t1", U_COLUMNS, "k")), call(SqlFn.NOT, call(SqlFn.IS_NULL,
                SqlExpr.Column.of("t1", U_COLUMNS, "Name")))));
        both(over(j, p(c("s"), "s"), p(SqlExpr.Column.of("t1", U_COLUMNS, "k"), "k")));
        // a raise where a boolean is required (Postgres writes one there its own way)
        where(call(SqlFn.AND, gt, new SqlExpr.Cast(raise, SqlType.Scalar.BOOLEAN)));
        // an update's and a delete's condition
        add("dml.render", new SqlDml.Update(null, "t", NameQuoting.BARE, "t0", Map.of(), List.of(
                new SqlDml.Update.Assignment("n", false, new SqlExpr.IntLit(5))), call(SqlFn.AND, gt, call(SqlFn.NOT,
                isNull))));
        add("dml.render", new SqlDml.DeleteWhere(null, "t", NameQuoting.BARE, "t0", Map.of(), call(SqlFn.OR, gt, lt)));
    }

    // ---- part 3 (dialect3), ClickHouse's own: SETTINGS, numbered raises, the identifier's backslash escape
    // (delimitedBody, BigQuery's too), TIMEZONE's two meanings, lag/lead of any sign, CASE branch promotion, a star over
    // an ARRAY JOIN in the join's order, the GROUP BY keys by their names

    static final SqlType DEC = new SqlType.Decimal(10, 2);
    static final SqlType TSTZ = SqlType.Scalar.TIMESTAMPTZ;
    static final SqlType INTS = new SqlType.Array(BIGINT);
    static final List<OutputCol> W_COLUMNS = List.of(oc("s", VARCHAR), oc("n", BIGINT), oc("d", DOUBLE), oc("dt", DATE),
            oc("ts", TIMESTAMP), oc("dec", DEC), oc("tz", TSTZ), oc("xs", INTS), oc("k", BIGINT), oc("b", SqlType.Scalar.BOOLEAN));

    static SqlSource w0() {
        return new SqlSource.Table("w", "t0", W_COLUMNS, false, Map.of(), NameQuoting.BARE);
    }

    static SqlExpr wc(String name) {
        return SqlExpr.Column.of("t0", W_COLUMNS, name);
    }

    /** One expression projected as {@code v} over {@code w}: as a statement and as text. */
    static void we(SqlExpr x) {
        both(sel(w0(), List.of(p(x, "v"))));
    }

    static SqlExpr raise(String m) {
        return call(SqlFn.ERROR, new SqlExpr.StringLit(m));
    }

    static SqlExpr when(SqlExpr cond, SqlExpr then, SqlExpr otherwise) {
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(cond, then)), otherwise);
    }

    static SqlExpr valueFn(com.legend.sql.SqlAgg.Fn fn, SqlExpr... args) {
        return new SqlExpr.WindowCall(new com.legend.sql.SqlAgg.ValueFn(fn, List.of(args)), List.of(wc("s")),
                List.of(asc(wc("n"))), null);
    }

    static void clickhouse() {
        SqlExpr n = wc("n");
        SqlExpr gt = call(SqlFn.GREATER, n, new SqlExpr.IntLit(1));
        SqlExpr isNull = call(SqlFn.IS_NULL, wc("s"));
        // SETTINGS on every root (and on a correlated one), none inside
        both(sel(w0(), List.of(p(n, "n"))));
        both(new com.legend.sql.SqlUnion(List.of(sel(w0(), List.of(p(n, "n"))), sel(w0(), List.of(p(wc("k"), "n")))),
                false, List.of(oc("n", BIGINT))));
        // numbered raises: one, two in one projection, one in WHERE and one projected, nested, with a code, in a group key
        we(raise("a"));
        we(when(gt, raise("a"), when(isNull, raise("b"), new SqlExpr.IntLit(0))));
        both(select(w0(), List.of(p(when(gt, raise("a"), n), "v")), call(SqlFn.EQUAL, when(isNull, raise("b"),
                n), new SqlExpr.IntLit(2))));
        we(call(SqlFn.ERROR, new SqlExpr.StringLit("it's"), new SqlExpr.StringLit("CODE")));
        we(call(SqlFn.ERROR, call(SqlFn.CONCAT, new SqlExpr.StringLit("x"), wc("s"))));
        we(when(gt, call(SqlFn.ERROR, when(isNull, raise("inner"), wc("s"))), n));
        SqlExpr later = call(SqlFn.ADD_INTERVAL, new SqlExpr.DatePartLit(DatePart.DAY), new SqlExpr.IntLit(1), wc("dt"));
        both(new SqlSelect(List.of(p(later, "d2"), p(wc("dt"), "dt")), false, w0(), null, List.of(later, wc("dt")), null,
                null, List.of(), null, null, List.of()));
        SqlExpr guarded = when(gt, raise("g"), n);
        both(new SqlSelect(List.of(p(guarded, "g"), p(new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.COUNT,
                List.of(), false, List.of()), "c")), false, w0(), null, List.of(guarded), null, null, List.of(), null,
                null, List.of()));
        // a group key projected twice (the first name), a key not projected, a per-key projection of it, a column key
        SqlExpr plus = call(SqlFn.PLUS, n, new SqlExpr.IntLit(1));
        both(new SqlSelect(List.of(p(plus, "a"), p(plus, "b")), false, w0(), null, List.of(plus), null, null,
                List.of(), null, null, List.of()));
        both(new SqlSelect(List.of(p(new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.COUNT, List.of(), false,
                List.of()), "c")), false, w0(), null, List.of(plus, wc("s")), null, null, List.of(), null, null,
                List.of()));
        add("query.renderStatement", new SqlSelect(List.of(p(new com.legend.sql.SqlAgg.Reducer(
                com.legend.sql.SqlAgg.Fn.COUNT, List.of(), false, List.of()), "c"), new SqlSelect.Projection(plus, "pk",
                new OutputCol("pk", BIGINT, true, OutputCol.Origin.PER_KEY))), false, w0(), null, List.of(plus), null,
                null, List.of(), null, null, List.of()));
        both(new SqlSelect(List.of(p(wc("s"), "s2")), false, w0(), null, List.of(wc("s")), null, null, List.of(), null,
                null, List.of()));
        // a declared date parameter's guards, numbered after the projection's raise
        SqlExpr.PlanParam pd = declared("p", DeclaredKind.DATE_TIME, SqlTyping.UNKNOWN);
        both(select(w0(), List.of(p(when(gt, raise("a"), n), "v")), call(SqlFn.GREATER, wc("ts"), pd)));
        // the identifier's escapes: a quote, a backslash, both, a pre-quoted name, a quote left open, a per-key name
        for (String name : List.of("a\"b", "a\\b", "a\\\"b", "\"a\"\"b\"", "\"a\"b\"", "\"a\\\"", "a`b",
                "a\\`b", "\"\"", "\\")) {
            both(sel(w0(), List.of(p(n, name))));
            List<OutputCol> qcols = List.of(new OutputCol(name, BIGINT, true, OutputCol.Origin.PHYSICAL_QUOTED),
                    new OutputCol("m", BIGINT, true, OutputCol.Origin.PHYSICAL));
            SqlSource q = new SqlSource.Table(name, "t0", qcols, false, Map.of(), NameQuoting.BARE);
            both(sel(q, List.of(p(SqlExpr.Column.of("t0", qcols, name), "v"), p(SqlExpr.Column.of("t0", qcols, "m"),
                    name))));
            add("query.renderStatement", sel(w0(), List.of(p(n, "n"), new SqlSelect.Projection(plus, name,
                    new OutputCol(name, BIGINT, true, OutputCol.Origin.PER_KEY)))));
        }
        // TIMEZONE: a plain value read in the zone, an instant (a zoned column, a timezone() of a plain one), a zone column
        SqlExpr ny = new SqlExpr.StringLit("America/New_York");
        we(call(SqlFn.TIMEZONE, ny, wc("ts")));
        we(call(SqlFn.TIMEZONE, ny, wc("tz")));
        we(call(SqlFn.TIMEZONE, wc("s"), wc("ts")));
        we(call(SqlFn.TIMEZONE, new SqlExpr.StringLit("UTC"), call(SqlFn.TIMEZONE, ny, wc("ts"))));
        we(call(SqlFn.TIMEZONE, ny, call(SqlFn.TIMEZONE, new SqlExpr.StringLit("UTC"), call(SqlFn.TIMEZONE, ny,
                wc("ts")))));
        we(call(SqlFn.TIMEZONE, ny, new SqlExpr.TimestampLit("2024-03-10T02:30:00")));
        // lag/lead: no offset, a positive literal, under a cast, zero, a negative one, a column, a default
        com.legend.sql.SqlAgg.Fn lag = com.legend.sql.SqlAgg.Fn.LAG;
        com.legend.sql.SqlAgg.Fn lead = com.legend.sql.SqlAgg.Fn.LEAD;
        for (com.legend.sql.SqlAgg.Fn f : List.of(lag, lead)) {
            we(valueFn(f, n));
            we(valueFn(f, n, new SqlExpr.IntLit(1)));
            we(valueFn(f, n, new SqlExpr.IntLit(3)));
            we(valueFn(f, n, new SqlExpr.Cast(new SqlExpr.IntLit(2), BIGINT)));
            we(valueFn(f, n, new SqlExpr.IntLit(0)));
            we(valueFn(f, n, new SqlExpr.IntLit(-1)));
            we(valueFn(f, n, wc("k")));
            we(valueFn(f, n, call(SqlFn.MINUS, wc("k"), new SqlExpr.IntLit(1))));
            we(valueFn(f, n, wc("k"), new SqlExpr.IntLit(7)));
            we(valueFn(f, n, new SqlExpr.IntLit(-2), new SqlExpr.IntLit(7)));
            we(new SqlExpr.WindowCall(new com.legend.sql.SqlAgg.ValueFn(f, List.of(n, wc("k"))), List.of(),
                    List.of(asc(wc("n"))), null));
        }
        // CASE branches: an integer, a Decimal and a Double; a raise among them; a list of them
        SqlExpr b = wc("b");
        we(when(b, n, wc("d")));
        we(when(b, wc("d"), n));
        we(when(b, wc("dec"), wc("d")));
        we(when(b, n, wc("dec")));
        we(when(b, new SqlExpr.IntLit(2), wc("d")));
        we(when(b, new SqlExpr.FloatLit(1.5), new SqlExpr.IntLit(2)));
        we(when(b, new SqlExpr.FloatLit(1.5), wc("d")));
        we(when(b, n, when(isNull, raise("no"), wc("d"))));
        we(new SqlExpr.Case(List.of(new SqlExpr.Case.When(b, wc("d")), new SqlExpr.Case.When(isNull, wc("dec"))),
                raise("no")));
        we(new SqlExpr.Case(List.of(new SqlExpr.Case.When(b, wc("d"))), null));
        we(new SqlExpr.ArrayLit(List.of(n, wc("d"))));
        we(new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(1), wc("d"), wc("dec"))));
        we(new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(1), wc("dec"))));
        // a star over an ARRAY JOIN: each source's star in the join's order, the explosion's columns in its place
        SqlType ints = INTS;
        SqlSource.Table people = new SqlSource.Table("people", "t0", List.of(new OutputCol("id", BIGINT, true),
                new OutputCol("xs", ints, true)), false, Map.of(), NameQuoting.BARE);
        SqlSelect marker = new SqlSelect(List.of(new SqlSelect.Projection(new SqlExpr.Call(SqlFn.UNNEST,
                List.of(SqlExpr.Column.of("t0", "xs", ints, true, OutputCol.Origin.PHYSICAL))), "x", null)), false,
                new SqlSource.Dual(), null, List.of(), null, null, List.of(), null, null, List.of());
        SqlSource towns = new SqlSource.Table("towns", "t2", List.of(new OutputCol("town", VARCHAR, true)), false,
                Map.of(), NameQuoting.BARE);
        for (SqlSource.Join.Kind kind : List.of(SqlSource.Join.Kind.CROSS_LATERAL, SqlSource.Join.Kind.LEFT_LATERAL)) {
            SqlSource exploded = new SqlSource.Join(people, new SqlSource.Subselect(marker, "t1", null), kind,
                    kind == SqlSource.Join.Kind.LEFT_LATERAL ? new SqlExpr.BoolLit(true) : null);
            both(sel(exploded, List.of()));
            both(sel(exploded, List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null))));
            both(sel(exploded, List.of(new SqlSelect.Projection(new SqlExpr.Star("t1"), null, null),
                    p(SqlExpr.Column.of("t0", "id", BIGINT, true, OutputCol.Origin.PHYSICAL), "id"))));
            SqlSource after = new SqlSource.Join(exploded, towns, SqlSource.Join.Kind.CROSS, null);
            both(sel(after, List.of()));
            both(sel(after, List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null))));
            SqlSource before = new SqlSource.Join(new SqlSource.Join(towns, people, SqlSource.Join.Kind.CROSS, null),
                    new SqlSource.Subselect(marker, "t1", null), kind, kind == SqlSource.Join.Kind.LEFT_LATERAL
                            ? new SqlExpr.BoolLit(true) : null);
            both(sel(before, List.of()));
            both(sel(before, List.of(new SqlSelect.Projection(new SqlExpr.StarExcept(null, List.of("id")), null,
                    null))));
        }
    }

    // ---- part 3 (dialect3), the date-times: Trino's nine digits, Databricks' and Trino's exact floor divisions, every
    // dialect's TIMEZONE of its two meanings, H2's zoned type, the binary collation and a Decimal's text

    static SqlExpr dp(DatePart part) {
        return new SqlExpr.DatePartLit(part);
    }

    static void temporal() {
        SqlExpr ts = wc("ts");
        SqlExpr dt = wc("dt");
        SqlExpr tz = wc("tz");
        SqlExpr lit = new SqlExpr.TimestampLit("2024-01-02T03:04:05.123456789");
        List<DatePart> parts = List.of(DatePart.YEAR, DatePart.QUARTER, DatePart.MONTH, DatePart.WEEK, DatePart.DAY,
                DatePart.HOUR, DatePart.MINUTE, DatePart.SECOND, DatePart.MILLISECOND, DatePart.MICROSECOND,
                DatePart.NANOSECOND);
        for (DatePart part : parts) {
            we(call(SqlFn.DATE_DIFF, dp(part), ts, lit));
            we(call(SqlFn.DATE_TRUNC, dp(part), ts));
            we(call(SqlFn.ADD_INTERVAL, dp(part), wc("k"), ts));
            we(call(SqlFn.ADD_INTERVAL, dp(part), new SqlExpr.IntLit(-3), lit));
            we(call(SqlFn.TIME_BUCKET, dp(part), new SqlExpr.IntLit(2), ts));
        }
        we(call(SqlFn.DATE_DIFF, dp(DatePart.DAY), dt, ts));
        we(call(SqlFn.DATE_TRUNC, dp(DatePart.MICROSECOND), lit));
        we(call(SqlFn.TIME_BUCKET, dp(DatePart.WEEK), wc("k"), lit));
        we(call(SqlFn.ADD_INTERVAL_TEMPORAL, dp(DatePart.MICROSECOND), new SqlExpr.IntLit(5), ts));
        // the zone: a plain value read in it, an instant shown in it, nested, a date, a literal of nine digits
        SqlExpr ny = new SqlExpr.StringLit("America/New_York");
        we(call(SqlFn.TIMEZONE, ny, ts));
        we(call(SqlFn.TIMEZONE, ny, tz));
        we(call(SqlFn.TIMEZONE, ny, dt));
        we(call(SqlFn.TIMEZONE, ny, lit));
        we(call(SqlFn.TIMEZONE, new SqlExpr.StringLit("UTC"), call(SqlFn.TIMEZONE, ny, ts)));
        we(call(SqlFn.TIMEZONE, wc("s"), call(SqlFn.TIMEZONE, new SqlExpr.StringLit("UTC"), ts)));
        we(call(SqlFn.TIMEZONE, ny, new SqlExpr.Cast(new SqlExpr.StringLit("2014-02-27T10:01:35.231+0000"), TSTZ)));
        we(new SqlExpr.Cast(wc("s"), TSTZ));
        we(new SqlExpr.Cast(wc("s"), TIMESTAMP));
        we(new SqlExpr.Cast(dt, TIMESTAMP));
        // formats: a microsecond's and a nanosecond's digits, a parse of them refused where it keeps milliseconds
        for (List<com.legend.sql.DateFmt> f : List.of(com.legend.sql.DateFmt.ISO_LOCAL, com.legend.sql.DateFmt.ISO_MICRO,
                com.legend.sql.DateFmt.ISO_NANO, com.legend.sql.DateFmt.DATE)) {
            we(call(SqlFn.STRFTIME, ts, new SqlExpr.FormatLit(f)));
            we(call(SqlFn.STRFTIME, lit, new SqlExpr.FormatLit(f)));
            we(call(SqlFn.STRPTIME, wc("s"), new SqlExpr.FormatLit(f)));
        }
        we(call(SqlFn.PARSE_DATE, wc("s")));
        we(call(SqlFn.PARSE_DATE, new SqlExpr.StringLit("2024-01-02T03:04:05.123456789+0000")));
        we(call(SqlFn.DATE_AT_TIME, dt, new SqlExpr.TimeLit("10:11:12.123456789")));
        we(call(SqlFn.NOW));
        we(call(SqlFn.EPOCH_NS, ts));
        we(call(SqlFn.FROM_EPOCH_NS, n()));
        we(call(SqlFn.EPOCH_SECONDS, ts));
        we(call(SqlFn.EPOCH_MS, lit));
        we(call(SqlFn.FROM_EPOCH_SECONDS, wc("k")));
        we(call(SqlFn.MAKE_TIMESTAMP, new SqlExpr.IntLit(2024), new SqlExpr.IntLit(1), new SqlExpr.IntLit(2),
                new SqlExpr.IntLit(3), new SqlExpr.IntLit(4), wc("d")));
        // a raise in a date-time slot, cast to its type
        we(when(wc("b"), ts, raise("no")));
        we(when(wc("b"), tz, raise("no")));
        // a date-time parameter's placeholder
        both(select(w0(), List.of(p(wc("n"), "n")), call(SqlFn.GREATER, ts, declared("p", DeclaredKind.DATE_TIME,
                SqlTyping.UNKNOWN))));
        both(select(w0(), List.of(p(wc("n"), "n")), call(SqlFn.GREATER, dt, declared("p", DeclaredKind.DATE,
                SqlTyping.UNKNOWN))));
        // the binary collation, a Decimal's text
        both(new SqlSelect(List.of(p(wc("s"), "s")), false, w0(), null, List.of(), null, null,
                List.of(asc(call(SqlFn.BINARY_COLLATE, wc("s")))), null, null, List.of()));
        we(call(SqlFn.DECIMAL_TO_TEXT, wc("dec")));
        we(call(SqlFn.CONCAT, new SqlExpr.StringLit("x"), call(SqlFn.DECIMAL_TO_TEXT, wc("dec"))));
        // a pre-quoted identifier, and one that is not
        for (String name : List.of("\"date\"", "\"a\"b\"", "\"a\"\"b\"")) {
            both(sel(w0(), List.of(p(wc("n"), name))));
        }
    }

    static SqlExpr n() {
        return wc("n");
    }

    // ---- part 3 (dialect3), the other dialects' own: SQLite's sample statistics of under two values, Snowflake's pair
    // moments over an ordered window, its group quantile of a level that is no literal, its as-of join's right-only
    // condition and equalities-only ON, MongoDB's insert of a parameter, Postgres's raise where a boolean is required

    static com.legend.sql.SqlAgg.Reducer red(com.legend.sql.SqlAgg.Fn fn, SqlExpr... args) {
        return new com.legend.sql.SqlAgg.Reducer(fn, List.of(args), false, List.of());
    }

    static void owns() {
        SqlExpr n = wc("n");
        SqlExpr d = wc("d");
        com.legend.sql.SqlAgg.Fn[] stats = {com.legend.sql.SqlAgg.Fn.STDDEV_SAMP, com.legend.sql.SqlAgg.Fn.STDDEV,
                com.legend.sql.SqlAgg.Fn.VAR_SAMP, com.legend.sql.SqlAgg.Fn.VARIANCE, com.legend.sql.SqlAgg.Fn.STDDEV_POP,
                com.legend.sql.SqlAgg.Fn.VAR_POP};
        for (com.legend.sql.SqlAgg.Fn f : stats) {
            // grouped, whole, over a window, of a distinct
            both(new SqlSelect(List.of(p(wc("s"), "s"), p(red(f, d), "v")), false, w0(), null, List.of(wc("s")), null,
                    null, List.of(), null, null, List.of()));
            both(sel(w0(), List.of(p(red(f, n), "v"))));
            we(new SqlExpr.WindowCall(red(f, d), List.of(wc("s")), List.of(), null));
            we(new SqlExpr.WindowCall(red(f, d), List.of(wc("s")), List.of(asc(n)), null));
            both(sel(w0(), List.of(p(new com.legend.sql.SqlAgg.Reducer(f, List.of(d), true, List.of()), "v"))));
        }
        // the pair moments: grouped, over a whole partition, over an ordered window and frames
        SqlExpr.WindowCall.Frame.Kind rows = SqlExpr.WindowCall.Frame.Kind.ROWS;
        SqlExpr.WindowCall.Frame.Kind range = SqlExpr.WindowCall.Frame.Kind.RANGE;
        for (com.legend.sql.SqlAgg.Fn f : List.of(com.legend.sql.SqlAgg.Fn.CORR, com.legend.sql.SqlAgg.Fn.COVAR_SAMP,
                com.legend.sql.SqlAgg.Fn.COVAR_POP)) {
            com.legend.sql.SqlAgg.Reducer r = red(f, d, n);
            both(new SqlSelect(List.of(p(wc("s"), "s"), p(r, "v")), false, w0(), null, List.of(wc("s")), null, null,
                    List.of(), null, null, List.of()));
            we(new SqlExpr.WindowCall(r, List.of(wc("s")), List.of(), null));
            we(new SqlExpr.WindowCall(r, List.of(wc("s")), List.of(asc(wc("k"))), null));
            we(new SqlExpr.WindowCall(r, List.of(), List.of(asc(wc("k"))), frame(rows, pre(2L), CUR)));
            we(new SqlExpr.WindowCall(r, List.of(wc("s")), List.of(asc(wc("k"))), frame(range, pre(6L), CUR)));
            we(new SqlExpr.WindowCall(r, List.of(wc("s")), List.of(asc(wc("k"))), frame(rows, UP, UF)));
            we(new SqlExpr.WindowCall(red(f, n, wc("k")), List.of(wc("s")), List.of(asc(wc("k"))), null));
            we(new SqlExpr.WindowCall(new com.legend.sql.SqlAgg.Reducer(f, List.of(d, n), true, List.of()),
                    List.of(wc("s")), List.of(asc(wc("k"))), null));
        }
        // a group's quantile: of a literal level, a computed one, a cast one, a parameter
        SqlExpr computed = call(SqlFn.DIVIDE, new SqlExpr.Cast(new SqlExpr.DecimalLit(new java.math.BigDecimal("50.0")),
                new SqlType.Decimal(3, 1)), new SqlExpr.IntLit(100));
        for (com.legend.sql.SqlAgg.Fn f : List.of(com.legend.sql.SqlAgg.Fn.QUANTILE_CONT,
                com.legend.sql.SqlAgg.Fn.QUANTILE_DISC)) {
            for (SqlExpr level : List.<SqlExpr>of(new SqlExpr.FloatLit(0.5), new SqlExpr.Group(new SqlExpr.FloatLit(0.25)),
                    new SqlExpr.Cast(new SqlExpr.IntLit(1), DOUBLE), computed, d)) {
                both(new SqlSelect(List.of(p(wc("s"), "s"), p(red(f, d, level), "p")), false, w0(), null,
                        List.of(wc("s")), null, null, List.of(), null, null, List.of()));
            }
            both(new SqlSelect(List.of(p(new com.legend.sql.SqlAgg.Reducer(f, List.of(d, computed), false,
                    List.of(new SqlSelect.SortKey(d, false, null, null))), "p")), false, w0(), null, List.of(), null,
                    null, List.of(), null, null, List.of()));
        }
        // the as-of join: a right-only condition (one, two, parenthesized), a left-only one, an ON beyond equalities
        SqlExpr keys = call(SqlFn.EQUAL, e("k"), r("k2"));
        SqlExpr ge = call(SqlFn.GREATER_EQUAL, e("et"), r("ts"));
        List<SqlExpr> ons = List.of(and(and(keys, ge), call(SqlFn.IS_NOT_NULL, r("value"))),
                and(and(keys, ge), and(call(SqlFn.IS_NOT_NULL, r("value")), call(SqlFn.GREATER, r("value"),
                        new SqlExpr.FloatLit(1.5)))),
                and(ge, new SqlExpr.Group(and(call(SqlFn.IS_NOT_NULL, r("value")), keys))),
                and(and(keys, ge), call(SqlFn.LESS, r("ts"), new SqlExpr.IntLit(100))),
                and(and(keys, ge), call(SqlFn.EQUAL, e("active"), new SqlExpr.IntLit(1))),
                and(and(keys, ge), call(SqlFn.NOT_EQUAL, e("k"), r("k2"))),
                and(call(SqlFn.IS_NOT_NULL, r("value")), call(SqlFn.LESS, r("ts"), new SqlExpr.IntLit(5))),
                and(and(keys, ge), call(SqlFn.EQUAL, r("k2"), new SqlExpr.StringLit("x"))));
        for (SqlExpr on : ons) {
            SqlSource j = asOf(ev("l"), tk("r"), on);
            both(sel(j, List.of(p(e("id"), "id"), p(r("value"), "v"))));
        }
        // MongoDB's insert of a parameter, a call, a cast literal
        for (SqlExpr cell : List.<SqlExpr>of(new SqlExpr.PlanParam("p", SqlExpr.PlanParam.Kind.OTHER, false, null,
                new TypeFact.Typed(BIGINT, true), null), declared("q", DeclaredKind.DATE, SqlTyping.UNKNOWN),
                call(SqlFn.PLUS, new SqlExpr.IntLit(1), new SqlExpr.IntLit(2)), new SqlExpr.Cast(new SqlExpr.IntLit(3),
                        BIGINT))) {
            SqlDml.InsertValues iv = new SqlDml.InsertValues(null, "t", NameQuoting.BARE, List.of("n"), Set.of(),
                    List.of(List.of(cell)));
            add("dml.render", iv);
            add("dml.renderStatement", iv);
        }
        // a raise where a boolean is required: a WHERE, an AND's and an OR's operand, NOT's, a CASE's WHEN, a HAVING, an ON
        SqlExpr raise = raise("no");
        SqlExpr gt = call(SqlFn.GREATER, n, new SqlExpr.IntLit(1));
        for (SqlExpr cond : List.of(raise, call(SqlFn.AND, gt, raise), call(SqlFn.OR, raise, gt), call(SqlFn.NOT, raise),
                call(SqlFn.AND, gt, call(SqlFn.ERROR, new SqlExpr.StringLit("x"), new SqlExpr.StringLit("1:30"))),
                new SqlExpr.Group(raise))) {
            both(select(w0(), List.of(p(n, "n")), cond));
            we(when(cond, new SqlExpr.IntLit(1), new SqlExpr.IntLit(0)));
        }
        both(new SqlSelect(List.of(p(wc("s"), "s")), false, w0(), null, List.of(wc("s")), raise, null, List.of(), null,
                null, List.of()));
        SqlSource jr = new SqlSource.Join(w0(), u("t1"), SqlSource.Join.Kind.INNER, call(SqlFn.AND, call(SqlFn.EQUAL, n,
                SqlExpr.Column.of("t1", U_COLUMNS, "k")), raise));
        both(sel(jr, List.of(p(n, "n"))));
        // ClickHouse's GREATEST and LEAST of an integer, a Decimal and a Float64 (unified as a list's members)
        we(call(SqlFn.GREATEST, n, d));
        we(call(SqlFn.LEAST, new SqlExpr.IntLit(1), d, wc("dec")));
        we(call(SqlFn.GREATEST, n, wc("k")));
        we(call(SqlFn.LEAST, wc("dec"), d));
        // MongoDB's subselect inside a lookup: its own sources wrapped under their aliases, one named as the lookup's
        // flat side included (main's enterSubselect)
        SqlSelect inner = over(tk("r"), p(SqlExpr.Column.of("r", TK, "k2"), "k2"), p(SqlExpr.Column.of("r", TK, "ts"),
                "ts"), p(SqlExpr.Column.of("r", TK, "value"), "value"));
        SqlSelect filtered = new SqlSelect(inner.projections(), false, tk("r"), call(SqlFn.GREATER,
                SqlExpr.Column.of("r", TK, "value"), new SqlExpr.FloatLit(0.5)), List.of(), null, null, List.of(), null,
                null, List.of());
        for (SqlSelect side : List.of(inner, filtered)) {
            SqlSource sub = new SqlSource.Subselect(side, "r", null);
            for (SqlSource.Join.Kind kind : List.of(SqlSource.Join.Kind.INNER, SqlSource.Join.Kind.LEFT)) {
                SqlSource jj = new SqlSource.Join(ev("l"), sub, kind, call(SqlFn.EQUAL, e("k"),
                        SqlExpr.Column.of("r", side.outputs(), "k2")));
                both(sel(jj, List.of(p(e("id"), "id"), p(SqlExpr.Column.of("r", side.outputs(), "value"), "v"))));
            }
            SqlSource renamed = new SqlSource.Subselect(side, "q", null);
            both(sel(new SqlSource.Join(ev("l"), renamed, SqlSource.Join.Kind.INNER, call(SqlFn.EQUAL, e("k"),
                    SqlExpr.Column.of("q", side.outputs(), "k2"))), List.of(p(e("id"), "id"), p(SqlExpr.Column.of("q",
                    side.outputs(), "value"), "v"))));
        }
        SqlSelect nested = over(new SqlSource.Subselect(inner, "r", null), p(SqlExpr.Column.of("r", inner.outputs(),
                "k2"), "k2"), p(SqlExpr.Column.of("r", inner.outputs(), "value"), "value"));
        both(sel(new SqlSource.Join(ev("l"), new SqlSource.Subselect(nested, "r", null), SqlSource.Join.Kind.INNER,
                call(SqlFn.EQUAL, e("k"), SqlExpr.Column.of("r", nested.outputs(), "k2"))), List.of(p(e("id"), "id"),
                p(SqlExpr.Column.of("r", nested.outputs(), "value"), "v"))));
    }

    // ---- the line

    static void add(String op, Object input) {
        add(op, input, DIALECTS);
    }

    /** {@code input} answered by the one dialect {@code name}. */
    static void addOne(String name, String op, Object input) {
        add(op, input, List.of(name));
    }

    static void add(String op, Object input, List<String> dialects) {
        inputs++;
        String mir;
        try {
            mir = mirOf(input);
            input = readBack(input, mir);
        } catch (RuntimeException e) {
            System.out.println("  refused by MirJson: " + op + " " + e);
            return;
        }
        String kind = input.getClass().getSimpleName();
        for (String name : dialects) {
            if (!SEEN.add(name + '\u0000' + op + '\u0000' + mir)) {
                continue;
            }
            String out;
            try {
                out = "{\"ok\":" + answerOf(fresh(name), op, input) + "}";
            } catch (RuntimeException e) {
                out = "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":" + quote(String.valueOf(e.getMessage()))
                        + "}";
            }
            if (name.startsWith("EngineStyle") && out.startsWith("{\"throws\":\"java.lang.IllegalStateException\"")
                    && out.contains(" spelling yet: [")) {
                // an engine-text dialect's refusal embedding its call's argument records: the port writes each record's
                // simple name (rust/lite-dialect/PARITY.md, the engine-text dialects' "not exact" list), not main's
                System.out.println("  engine-text record list (no line): " + name + " " + op);
                continue;
            }
            if (out.startsWith("{\"throws\":\"java.lang.ClassCastException\"")) {
                // Java's own defect, whose message names the JVM's class loader: no line (DialectArms.java's rule)
                System.out.println("  defect (no line): " + name + " " + op + ": " + out);
                continue;
            }
            LINES.add("{\"dialect\":" + quote(name) + ",\"config\":null,\"fresh\":true,\"op\":" + quote(op) + ",\"kind\":"
                    + quote(kind) + ",\"mir\":" + mir + ",\"answer\":" + out + "}\n");
            PER_DIALECT.merge(name, 1, Integer::sum);
        }
    }

    static SqlDialect fresh(String name) {
        try {
            return (SqlDialect) Class.forName("com.legend.sql.dialect." + name).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name, e);
        }
    }

    static String mirOf(Object input) {
        if (input instanceof Deliver d) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", MirJson.source(d.payload().source()));
            m.put("elements", d.payload().elements());
            m.put("boundBefore", d.payload().boundBefore());
            m.put("runValues", d.payload().runValues());
            return Json.toCompact(m);
        }
        Object tree = switch (input) {
            case SqlQuery q -> MirJson.query(q);
            case SqlDml d -> MirJson.dml(d);
            case SqlDdl d -> MirJson.ddl(d);
            default -> throw new IllegalStateException("no MirJson for " + input.getClass());
        };
        return Json.toCompact(tree);
    }

    static Object readBack(Object input, String mir) {
        Json.Obj o = (Json.Obj) Json.parse(mir, DEEP);
        if (input instanceof Deliver) {
            List<String> elements = new ArrayList<>();
            for (Json.Node n : o.getArr("elements").items()) {
                elements.add(((Json.Str) n).value());
            }
            Object back = new Deliver(new SqlDialect.DataPayload((SqlSource.SourceUrl) MirJson.readSource(o.getObj("source")),
                    elements, o.getLong("boundBefore"), o.getBool("runValues")));
            if (!mirOf(back).equals(mir)) {
                throw new IllegalStateException("MirJson does not write the read-back payload as it read it");
            }
            return back;
        }
        Object back = switch (input) {
            case SqlQuery q -> MirJson.readQuery(o);
            case SqlDml d -> MirJson.readDml(o);
            case SqlDdl d -> MirJson.readDdl(o);
            default -> throw new IllegalStateException("no MirJson for " + input.getClass());
        };
        if (!mirOf(back).equals(mir)) {
            throw new IllegalStateException("MirJson does not write the read-back tree as it read it");
        }
        return back;
    }

    static String answerOf(SqlDialect d, String op, Object input) {
        return switch (op) {
            case "query.render" -> quote(d.render((SqlQuery) input));
            case "query.renderStatement" -> statement(d.renderStatement((SqlQuery) input));
            case "dml.render" -> quote(d.render((SqlDml) input));
            case "dml.renderStatement" -> statement(d.renderStatement((SqlDml) input));
            case "ddl.render" -> quote(d.render((SqlDdl) input));
            case "deliver" -> quote(Json.toCompact(MirJson.source(d.deliver(((Deliver) input).payload()))));
            case "csvLoad" -> quote(String.valueOf(d.csvLoad((SqlDml.LoadCsv) input)));
            // every dialect's (the provider asks DuckDb's): the rewritten query, as MirJson writes it
            case "sharedRelationsInPlace" -> quote(Json.toCompact(MirJson.query(
                    com.legend.sql.dialect.SharedRelationsInPlace.all().rewriteRoot((SqlQuery) input))));
            default -> throw new IllegalStateException(op);
        };
    }

    static String statement(RenderedStatement s) {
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
