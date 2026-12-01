// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.DatePart;
import com.legend.sql.DeclaredKind;
import com.legend.sql.OutputCol;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlTyping;
import com.legend.sql.TypeFact;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Stage B (ruling 46, pinned by ruling 48), helper sql: the MIR oracle of main's MirJson at 8d6bc27c5 (the merged
 * head's codec, placed over main's in mainB, on mainB's jars). Two outputs, each line
 * {@code {"dialect","op","kind","at",["input",]"mir","answer":null}} for rust/lite-sql/tests/mir_round_trip.rs:
 * <ul>
 * <li>(a) {@code constructed.jsonl}: every new node kind and field, built with main's constructors and written by main's
 *     MirJson; plus the inputs main's reader normalizes ({@code input} the probe, {@code mir} main's text of it);</li>
 * <li>(b) {@code frozen.jsonl}: every distinct MIR input of the frozen oracle files main's Java still reads, RE-WRITTEN
 *     by main's MirJson -- main's text is the round trip's input and its expected output.</li>
 * </ul>
 * The inputs main's Java cannot read go to {@code unreadable.jsonl} with the reason ({@code input} last on the line), a
 * summary to {@code summary.txt}. Usage: {@code java -Xss64m -cp JARS MirOracle.java OUT_DIR old1.jsonl ...}
 */
public final class MirOracle {

    private MirOracle() {
    }

    private static final Json.Config DEEP = new Json.Config(1 << 20);

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        Files.createDirectories(out);
        StringBuilder summary = new StringBuilder();
        try (BufferedWriter bad = Files.newBufferedWriter(out.resolve("unreadable.jsonl"), StandardCharsets.UTF_8)) {
            try (BufferedWriter mir = Files.newBufferedWriter(out.resolve("constructed.jsonl"), StandardCharsets.UTF_8)) {
                summary.append(constructed(mir, bad)).append('\n');
            }
            try (BufferedWriter mir = Files.newBufferedWriter(out.resolve("frozen.jsonl"), StandardCharsets.UTF_8)) {
                summary.append(frozen(mir, bad, java.util.Arrays.copyOfRange(args, 1, args.length)));
            }
        }
        summary.append("java ").append(Runtime.version()).append('\n');
        Files.writeString(out.resolve("summary.txt"), summary.toString(), StandardCharsets.UTF_8);
        System.out.print(summary);
    }

    // ------------------------------------------------------------------ (b) the frozen inputs

    static String frozen(BufferedWriter mir, BufferedWriter bad, String[] files) throws Exception {
        Set<String> seen = new HashSet<>();
        Map<String, Integer> unreadableWhy = new TreeMap<>();
        Map<String, int[]> perFile = new TreeMap<>();
        int lines = 0;
        int strings = 0;
        int repeated = 0;
        int distinct = 0;
        int same = 0;
        int moved = 0;
        int unreadable = 0;
        int notFixpoint = 0;
        for (String f : files) {
            Path in = Path.of(f);
            String file = in.getFileName().toString();
            int[] tally = perFile.computeIfAbsent(file, k -> new int[5]);
            try (BufferedReader r = Files.newBufferedReader(in, StandardCharsets.UTF_8)) {
                String line;
                int n = 0;
                while ((line = r.readLine()) != null) {
                    n++;
                    if (line.isBlank()) {
                        continue;
                    }
                    lines++;
                    tally[0]++;
                    String raw = rawMir(line);
                    if (raw == null) {
                        throw new IllegalStateException(file + ":" + n + ": no mir");
                    }
                    if (raw.startsWith("\"")) {
                        strings++;
                        continue;
                    }
                    Json.Obj o = (Json.Obj) Json.parse(line, DEEP);
                    String op = o.getString("op");
                    if (!seen.add(digest(reader(op) + "|" + raw))) {
                        repeated++;
                        continue;
                    }
                    distinct++;
                    tally[1]++;
                    String head = head(o, file + ":" + n);
                    String written;
                    try {
                        written = rewrite(op, (Json.Obj) Json.parse(raw, DEEP));
                    } catch (RuntimeException e) {
                        unreadable++;
                        tally[2]++;
                        String why = e.getClass().getSimpleName() + ": "
                                + String.valueOf(e.getMessage()).lines().findFirst().orElse("");
                        unreadableWhy.merge(why.replaceAll("\\d+", "N"), 1, Integer::sum);
                        bad.write(head + ",\"reason\":" + quote(why) + ",\"input\":" + raw + "}\n");
                        continue;
                    }
                    String again = rewrite(op, (Json.Obj) Json.parse(written, DEEP));
                    if (!again.equals(written)) {
                        notFixpoint++;
                        tally[4]++;
                        bad.write(head + ",\"reason\":\"main's text is not a fixpoint of main's codec\",\"input\":"
                                + raw + "}\n");
                        continue;
                    }
                    if (written.equals(raw)) {
                        same++;
                    } else {
                        moved++;
                        tally[3]++;
                    }
                    mir.write(head + ",\"mir\":" + written + ",\"answer\":null}\n");
                }
            }
        }
        StringBuilder s = new StringBuilder("(b) frozen: ").append(lines).append(" lines, ").append(strings)
                .append(" string inputs skipped, ").append(repeated).append(" repeated, ").append(distinct)
                .append(" distinct MIR inputs: ").append(same + moved).append(" read by main (").append(same)
                .append(" written back as given, ").append(moved).append(" in main's new form), ").append(unreadable)
                .append(" unreadable, ").append(notFixpoint).append(" not a fixpoint\n  unreadable by reason:\n");
        unreadableWhy.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue())
                .forEach(e -> s.append("    ").append(e.getValue()).append("  ").append(e.getKey()).append('\n'));
        s.append("  per file [lines, distinct, unreadable, moved, not fixpoint]:\n");
        perFile.forEach((f, t) -> s.append("    ").append(f).append(' ').append(java.util.Arrays.toString(t))
                .append('\n'));
        return s.toString();
    }

    /** The MirJson text as the probe wrote it, between {@code "mir":} and {@code ,"answer":}. */
    static String rawMir(String line) {
        int start = line.indexOf(",\"mir\":");
        int end = line.lastIndexOf(",\"answer\":");
        return start < 0 || end < 0 ? null : line.substring(start + 7, end);
    }

    static String head(Json.Obj o, String at) {
        return "{\"dialect\":" + Json.toCompact(o.getOr("dialect", Json.Null.INSTANCE)) + ",\"op\":"
                + quote(o.getString("op")) + ",\"kind\":" + Json.toCompact(o.getOr("kind", Json.Null.INSTANCE))
                + ",\"at\":" + quote(at);
    }

    /** The reader an op's MIR goes through, as mir_round_trip.rs dispatches it. */
    static String reader(String op) {
        int dot = op.indexOf('.');
        String prefix = dot < 0 ? op : op.substring(0, dot);
        return switch (prefix) {
            case "query", "sharedRelationsInPlace" -> "query";
            case "ddl" -> "ddl";
            case "dml", "csvLoad" -> "dml";
            case "engine" -> "engine";
            case "deliver" -> "deliver";
            default -> throw new IllegalStateException("unknown op " + op);
        };
    }

    /** Main's Java read and write of {@code o}, by its op's reader. */
    static String rewrite(String op, Json.Obj o) {
        return switch (reader(op)) {
            case "query" -> Json.toCompact(MirJson.query(MirJson.readQuery(o)));
            case "ddl" -> Json.toCompact(MirJson.ddl(MirJson.readDdl(o)));
            case "dml" -> Json.toCompact(MirJson.dml(MirJson.readDml(o)));
            case "engine" -> switch (o.getString("_type")) {
                case "select", "union", "with" -> Json.toCompact(MirJson.query(MirJson.readQuery(o)));
                default -> Json.toCompact(MirJson.expr(MirJson.readExpr(o)));
            };
            // the seam's payload: its source read and written by the codec, every other field as given
            case "deliver" -> {
                Map<String, Object> p = new LinkedHashMap<>();
                for (Map.Entry<String, Json.Node> e : o.fields().entrySet()) {
                    p.put(e.getKey(), e.getKey().equals("source")
                            ? MirJson.source(MirJson.readSource((Json.Obj) e.getValue())) : e.getValue());
                }
                yield Json.toCompact(p);
            }
            default -> throw new IllegalStateException(op);
        };
    }

    static String digest(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return java.util.HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    static String quote(String s) {
        return Json.toCompact(s);
    }

    // ------------------------------------------------------------------ (a) the constructed inputs

    static final TypeFact UNKNOWN = SqlTyping.UNKNOWN;

    record Case(String kind, SqlQuery query) {
    }

    static String constructed(BufferedWriter mir, BufferedWriter bad) throws IOException {
        List<Case> cases = new ArrayList<>();
        SqlExpr t = new SqlExpr.Column("t", "s", SqlTyping.typed(SqlType.Scalar.VARCHAR), OutputCol.Origin.PHYSICAL);
        SqlExpr d = new SqlExpr.Column("t", "d", SqlTyping.typed(SqlType.Scalar.DOUBLE), OutputCol.Origin.PHYSICAL);
        SqlExpr ts = new SqlExpr.Column("t", "ts", SqlTyping.typed(SqlType.Scalar.TIMESTAMP),
                OutputCol.Origin.PHYSICAL);
        SqlExpr x = new SqlExpr.Column("t", "x");
        SqlExpr one = new SqlExpr.IntLit(1);
        SqlExpr two = new SqlExpr.IntLit(2);
        SqlQuery rows = select(List.of(proj(x, "__o")));
        // every new SqlFn, and the renamed one
        Map<SqlFn, List<SqlExpr>> fns = new LinkedHashMap<>();
        fns.put(SqlFn.CAST_INT, List.of(t));
        fns.put(SqlFn.CAST_FLOAT, List.of(t));
        fns.put(SqlFn.CONCAT_WS, List.of(new SqlExpr.StringLit(","), t, x));
        fns.put(SqlFn.ACOS_IN_DOMAIN, List.of(d));
        fns.put(SqlFn.ASIN_IN_DOMAIN, List.of(d));
        fns.put(SqlFn.IS_NUMERIC, List.of(t));
        fns.put(SqlFn.SUBSTRING_AS_GIVEN, List.of(t, one, two));
        fns.put(SqlFn.SAME_IN_ORDER, List.of(x, x, new SqlExpr.ScalarSubquery(rows), new SqlExpr.ScalarSubquery(rows)));
        fns.put(SqlFn.SAME_IN_ANY_ORDER, List.of(x, x, new SqlExpr.ScalarSubquery(rows),
                new SqlExpr.ScalarSubquery(rows)));
        fns.put(SqlFn.ROUND_RAW, List.of(d, two));
        fns.put(SqlFn.DECIMAL_RAW, List.of(d));
        fns.put(SqlFn.FLOAT_SHORTEST_TEXT, List.of(d));
        fns.put(SqlFn.FLOAT_TO_TEXT, List.of(d));
        fns.put(SqlFn.FLOAT_FULL_TEXT, List.of(d));
        fns.put(SqlFn.DATETIME_TO_TEXT, List.of(ts));
        fns.put(SqlFn.DATETIME_CANON_TEXT, List.of(ts));
        fns.put(SqlFn.CELL_TEXT, List.of(t));
        fns.forEach((fn, as) -> cases.add(new Case("the SqlFn " + fn, select(List.of(proj(new SqlExpr.Call(fn, as),
                "c"))))));
        // a truncation to a day-grained part is a DATE (main's SqlTyping), to an hour a TIMESTAMP
        for (DatePart p : List.of(DatePart.YEAR, DatePart.WEEK, DatePart.HOUR)) {
            cases.add(new Case("DATE_TRUNC to " + p, select(List.of(proj(new SqlExpr.Call(SqlFn.DATE_TRUNC,
                    List.of(new SqlExpr.DatePartLit(p), ts)), "c")))));
        }
        // a cast's and a case's every reason
        for (SqlExpr.Reason r : SqlExpr.Reason.values()) {
            cases.add(new Case("a cast for the reason " + r, select(List.of(proj(new SqlExpr.Cast(t,
                    SqlType.Scalar.BIGINT, r), "c")))));
            cases.add(new Case("a case for the reason " + r, select(List.of(proj(new SqlExpr.Case(List.of(
                    new SqlExpr.Case.When(new SqlExpr.BoolLit(true), one)), r == SqlExpr.Reason.SLOT ? null : two, r),
                    "c")))));
        }
        // a raise's text: every kind placed by one fact, one with operands, one with none, inside its ERROR call
        for (RaiseKind k : RaiseKind.values()) {
            cases.add(new Case("a raise of " + k, select(List.of(proj(new SqlExpr.Call(SqlFn.ERROR,
                    List.of(SqlExpr.RaiseText.placed(k, "f"))), "c")))));
        }
        cases.add(new Case("a raise text of two operands", select(List.of(proj(new SqlExpr.RaiseText(
                RaiseKind.SUBSTRING_OUT_OF_RANGE, List.of(one, x)), "c")))));
        cases.add(new Case("a raise text of no operand", select(List.of(proj(new SqlExpr.RaiseText(
                RaiseKind.ASSERT_TRUE, List.of()), "c")))));
        // a membership with its rows and without
        cases.add(new Case("a membership with its rows", select(List.of(proj(new SqlExpr.Membership(x,
                new SqlExpr.ArrayLit(List.of(one, two)), new SqlExpr.ScalarSubquery(rows)), "c")))));
        cases.add(new Case("a membership with no rows", select(List.of(proj(new SqlExpr.Membership(x,
                new SqlExpr.ArrayLit(List.of(one, two))), "c")))));
        // a checked one with its stated size and without
        cases.add(new Case("a checked one of a stated size", select(List.of(proj(new SqlExpr.CheckedOne(
                new SqlExpr.ArrayLit(List.of(one, two)), false, false, 2), "c")))));
        cases.add(new Case("a checked one of no stated size", select(List.of(proj(new SqlExpr.CheckedOne(
                new SqlExpr.ArrayLit(List.of(one)), true, true, null), "c")))));
        // a Float literal of each kind, and negated
        for (SqlExpr.FloatLit.Kind k : SqlExpr.FloatLit.Kind.values()) {
            cases.add(new Case("a Float literal of kind " + k, select(List.of(proj(SqlExpr.FloatLit.of(19.75, k),
                    "c"), proj(SqlExpr.FloatLit.of(1.0E10, k).negated(), "n")))));
        }
        cases.add(new Case("a DOUBLE Float literal NaN", select(List.of(proj(SqlExpr.FloatLit.of(Double.NaN,
                SqlExpr.FloatLit.Kind.DOUBLE), "c")))));
        // a parameter of every value type
        for (SqlExpr.PlanParam.ValueType v : SqlExpr.PlanParam.ValueType.values()) {
            cases.add(new Case("a parameter of value type " + v, select(List.of(proj(new SqlExpr.PlanParam("p", v,
                    v == SqlExpr.PlanParam.ValueType.STRING, UNKNOWN, v == SqlExpr.PlanParam.ValueType.FLOAT
                            ? DeclaredKind.FLOAT : null), "c")))));
        }
        // a select's HAVING, QUALIFY and OFFSET, each written only when set
        SqlAgg sum = new SqlAgg.Reducer(SqlAgg.Fn.SUM, List.of(x), false, List.of());
        cases.add(new Case("a select with HAVING, QUALIFY and OFFSET", new SqlSelect(List.of(proj((SqlExpr) sum,
                "s")), false, new SqlSource.Dual(), null, List.of(x), new SqlExpr.BoolLit(true),
                new SqlExpr.BoolLit(false), List.of(), 5L, 2L, List.of())));
        cases.add(new Case("a select with OFFSET alone", new SqlSelect(List.of(proj(x, "x")), false,
                new SqlSource.Dual(), null, List.of(), null, null, List.of(), null, 3L, List.of())));
        int written = 0;
        int lossy = 0;
        for (Case c : cases) {
            String text = Json.toCompact(MirJson.query(c.query()));
            SqlQuery back = MirJson.readQuery((Json.Obj) Json.parse(text, DEEP));
            String head = "{\"dialect\":\"(constructed)\",\"op\":\"query.render\",\"kind\":" + quote(c.kind())
                    + ",\"at\":\"MirOracle.java\"";
            if (!back.equals(c.query())) {
                lossy++;
                bad.write(head + ",\"reason\":" + quote("main's MirJson does not carry it: read back unequal")
                        + ",\"input\":" + text + "}\n");
            }
            if (!rewrite("query.render", (Json.Obj) Json.parse(text, DEEP)).equals(text)) {
                throw new IllegalStateException(c.kind() + ": not a fixpoint");
            }
            written++;
            mir.write(head + ",\"mir\":" + text + ",\"answer\":null}\n");
        }
        // the inputs main's reader normalizes: {input, main's text}; or refuses
        int normalized = 0;
        int refused = 0;
        String fl = Json.toCompact(MirJson.query(select(List.of(proj(SqlExpr.FloatLit.of(19.75,
                SqlExpr.FloatLit.Kind.DOUBLE), "c")))));
        String dbl = "{\"_type\":\"typed\",\"sqlType\":{\"_type\":\"scalar\",\"name\":\"DOUBLE\"},\"nullable\":false}";
        String rt = Json.toCompact(MirJson.query(select(List.of(proj(new SqlExpr.RaiseText(RaiseKind.USER_FAIL,
                List.of(new SqlExpr.StringLit("boom"))), "c")))));
        String vc = "{\"_type\":\"typed\",\"sqlType\":{\"_type\":\"scalar\",\"name\":\"VARCHAR\"},\"nullable\":false}";
        String unknown = "{\"_type\":\"unknown\"}";
        String nullableDouble = dbl.replace("\"nullable\":false", "\"nullable\":true");
        Map<String, String> probes = new LinkedHashMap<>();
        probes.put("a Float literal of no fact: the DECIMAL of its digits", once(fl, dbl, unknown));
        probes.put("a Float literal of a nullable DOUBLE fact: the DECIMAL of its digits", once(fl, dbl,
                nullableDouble));
        probes.put("a Float literal of a BIGINT fact: the DECIMAL of its digits", once(fl, dbl,
                "{\"_type\":\"typed\",\"sqlType\":{\"_type\":\"scalar\",\"name\":\"BIGINT\"},\"nullable\":false}"));
        probes.put("a Float literal NaN of no fact: refused", once(fl, dbl, unknown).replace("\"19.75\"", "\"NaN\""));
        probes.put("a Float literal Infinity of a nullable DOUBLE fact: refused", once(fl, dbl, nullableDouble)
                .replace("\"19.75\"", "\"Infinity\""));
        probes.put("a raise text of no fact: VARCHAR", rt.replaceFirst(java.util.regex.Pattern.quote(
                "{\"_type\":\"raiseText\",\"type\":" + vc), java.util.regex.Matcher.quoteReplacement(
                "{\"_type\":\"raiseText\",\"type\":" + unknown)));
        probes.put("a select's absent HAVING, QUALIFY and OFFSET written as null: not written", Json.toCompact(
                MirJson.query(select(List.of(proj(one, "c"))))).replace("\"groupBy\":[],\"orderBy\"",
                "\"groupBy\":[],\"having\":null,\"qualify\":null,\"orderBy\"").replace("\"limit\":null,",
                "\"limit\":null,\"offset\":null,"));
        probes.put("a parameter's enumMapFn: not read", Json.toCompact(MirJson.query(select(List.of(proj(
                new SqlExpr.PlanParam("p", SqlExpr.PlanParam.ValueType.ENUM, false, UNKNOWN, null), "c")))))
                .replace("\"optional\":false,", "\"optional\":false,\"enumMapFn\":\"f\","));
        probes.put("a checked one's stated size not a number: none", Json.toCompact(MirJson.query(select(List.of(
                proj(new SqlExpr.CheckedOne(new SqlExpr.ArrayLit(List.of(one)), false, false, null), "c")))))
                .replace("\"atLeastOnly\":false}", "\"atLeastOnly\":false,\"statedSize\":\"2\"}"));
        for (Map.Entry<String, String> p : probes.entrySet()) {
            String head = "{\"dialect\":\"(constructed)\",\"op\":\"query.render\",\"kind\":" + quote(p.getKey())
                    + ",\"at\":\"MirOracle.java\"";
            if (p.getValue().equals(fl) || p.getValue().equals(rt)) {
                throw new IllegalStateException(p.getKey() + ": the probe's text was not changed");
            }
            String text;
            try {
                text = rewrite("query.render", (Json.Obj) Json.parse(p.getValue(), DEEP));
            } catch (RuntimeException e) {
                refused++;
                bad.write(head + ",\"reason\":" + quote(e.getClass().getSimpleName() + ": " + e.getMessage())
                        + ",\"input\":" + p.getValue() + "}\n");
                continue;
            }
            normalized++;
            mir.write(head + ",\"input\":" + p.getValue() + ",\"mir\":" + text + ",\"answer\":null}\n");
        }
        return "(a) constructed: " + written + " written (" + lossy + " lossy), " + normalized
                + " normalized by main's reader, " + refused + " refused by it";
    }

    /** {@code s} with its one {@code from} replaced by {@code to}. */
    static String once(String s, String from, String to) {
        int i = s.indexOf(from);
        if (i < 0 || s.indexOf(from, i + 1) >= 0) {
            throw new IllegalStateException("not once: " + from + " in " + s);
        }
        return s.substring(0, i) + to + s.substring(i + from.length());
    }

    static SqlSelect.Projection proj(SqlExpr e, String alias) {
        return new SqlSelect.Projection(e, alias, null);
    }

    static SqlSelect select(List<SqlSelect.Projection> ps) {
        return new SqlSelect(ps, false, new SqlSource.Dual(), null, List.of(), null, null, List.of(), null, null,
                List.of());
    }
}
