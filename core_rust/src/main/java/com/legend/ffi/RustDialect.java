// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.base.Nullable;
import com.legend.executionplan.MirJson;
import com.legend.executionplan.SeamMirJson;
import com.legend.json.Json;
import com.legend.sql.DialectCapability;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlType;
import com.legend.sql.dialect.CatalogModel;
import com.legend.sql.dialect.CatalogType;
import com.legend.sql.dialect.HostOperation;
import com.legend.sql.dialect.HostOperations;
import com.legend.sql.dialect.RaiseSite;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.RustDialects;
import com.legend.sql.dialect.SqlDialect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A dialect the Rust library answers (docs/rust-port/PHASE1.md; rust/lite-dialect/SEAM.md): each {@link SqlDialect}
 * method is one {@link Lite#dialect} call, its arguments and answer JSON -- the SQL tree as {@link MirJson} writes it,
 * a statement, a catalog column, a host operation in the seam's forms -- and a refusal is rethrown as the Java exception
 * the dialect threw (SEAM.md §5). The Rust dialect is made fresh for each call, so this object holds no dialect state;
 * the answers that take no argument (the facts) and the wire names are read once per dialect object and kept.
 */
public final class RustDialect implements SqlDialect {

    private final String name;
    /** The spec's further fields, asked at each call (SEAM.md §2): none for the product's dialects; H2's settings, its
     *  connection's data, for an H2 made with settings not the product's ({@link RustDialects#dialect(String,
     *  java.util.function.Supplier)}; the merge of main at 2a35b99442: until then also the compatibility edge's
     *  style, deleted with main's edge dialects, the owner's ruling 54). */
    private final java.util.function.Supplier<Map<String, Object>> fields;

    /** The facts, read once by this dialect object. */
    private volatile Json.@Nullable Obj factsRead;
    /** The wire names asked of this dialect object, by driver type name, each asked once. */
    private final Map<String, String> wireNames = new ConcurrentHashMap<>();
    private final Map<String, Json.Node> typingWireNames = new ConcurrentHashMap<>();

    /** The dialect Rust names {@code name} (Java's simple class name: {@code DuckDb}, {@code H2}). */
    public RustDialect(String name) {
        this(name, Map::of);
    }

    /** The dialect Rust names {@code name}, its spec's further fields {@code fields}'s at each call. */
    public RustDialect(String name, java.util.function.Supplier<Map<String, Object>> fields) {
        this.name = name;
        this.fields = fields;
    }

    // ---- the hand-off of a deep tree (stage S, step S3: the swapped product answers wherever main answers)

    /** The levels of JSON an answer is parsed to: the seam's own limit in all ({@code lite_sql::MAX_JSON_DEPTH},
     *  2^20: the library refuses a deeper tree before it answers), with room for the answer's own wrapping. (Until
     *  stage S step S3: {@code PlanJson.MAX_DEPTH}, 4,096, when the seam read no deeper tree.) */
    static final int ANSWER_DEPTH = (1 << 20) + 64;

    /** The stack of the thread a deep hand-off is made on again ({@link #handed}): 2 GiB of address space, touched
     *  only as deep as the tree is. MEASURED (docs/rust-port/sql-fuzz/depth-main.tsv, JDK 25.0.4, aarch64): on the
     *  default 2 MB thread the writer's recursion ends between 12,361 and 61,831 levels of JSON warmed and from 2,947
     *  in the interpreter alone -- at most 712 bytes a level; the seam's limits are 65,536 levels outside types and
     *  2^20 in all, 0.8 GiB at that worst rate. */
    static final long DEEP_STACK_BYTES = 2L << 30;

    /** Whether the {@link StackOverflowError} just thrown on this thread is the library's own refusal (a tree nested
     *  past the seam's limit: SEAM.md §5's {@code STACK_OVERFLOW}), not the hand-off's own recursion. */
    private static final ThreadLocal<Boolean> LIBRARY_OVERFLOW = ThreadLocal.withInitial(() -> false);

    private static final java.util.concurrent.atomic.AtomicLong DEEP_HAND_OFFS =
            new java.util.concurrent.atomic.AtomicLong();

    /** The hand-offs made again on a deep stack since the class was loaded (a test reads it: a shallow tree's
     *  hand-off is never made again). */
    public static long deepHandOffs() {
        return DEEP_HAND_OFFS.get();
    }

    /**
     * {@code body} -- one hand-off: the tree written as JSON ({@link SeamMirJson}, {@link Json#toCompact}), the
     * library's call, the answer parsed and read -- on the calling thread; and where the hand-off's OWN recursion
     * overflows that thread's stack, once more on a thread of {@link #DEEP_STACK_BYTES}, its answer or its exception
     * the caller's. Main's Java holds the tree and never writes it: its renderers answer trees the writer's recursion
     * cannot cross on the same thread (MEASURED: groups nested 24,647 levels answered by main, the writer overflowing
     * from 15,431; in a cold JVM from 3,743), so without this the swapped product would end in
     * {@code StackOverflowError} where main answers. The body is a pure function of its tree (the Rust dialect is
     * made fresh for each call), so asking twice gives the first answer. A {@code StackOverflowError} that is the
     * library's refusal is not asked again: it is the answer.
     */
    static <T> T handed(java.util.function.Supplier<T> handOff) {
        // each attempt writes into, and reads from, a type table of its own (SeamMirJson.TypeTable: a type that
        // holds types is written once and referred to; without it a nest of typed literals is text as long as the
        // square of its depth), open on the thread the attempt runs on
        java.util.function.Supplier<T> body = () -> {
            try (SeamMirJson.TypeTable ignored = SeamMirJson.typeTable()) {
                return handOff.get();
            }
        };
        LIBRARY_OVERFLOW.set(false);
        try {
            return body.get();
        } catch (StackOverflowError overflow) {
            if (LIBRARY_OVERFLOW.get()) {
                LIBRARY_OVERFLOW.set(false);
                throw overflow;
            }
        }
        Object[] out = new Object[2];
        Thread deep = new Thread(null, () -> {
            try {
                out[0] = body.get();
            } catch (Throwable t) {
                out[1] = t;
            }
        }, "lite-deep-hand-off", DEEP_STACK_BYTES);
        deep.setDaemon(true);
        DEEP_HAND_OFFS.incrementAndGet();
        deep.start();
        boolean interrupted = false;
        while (true) {
            try {
                deep.join();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        if (out[1] instanceof RuntimeException e) {
            throw e;
        }
        if (out[1] instanceof Error e) {
            throw e;
        }
        if (out[1] != null) {
            throw new IllegalStateException((Throwable) out[1]);
        }
        @SuppressWarnings("unchecked")
        T answer = (T) out[0];
        return answer;
    }

    // ---- the call

    private String spec() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("dialect", name);
        // asked at each call, as main's dialects read their fields at each render
        s.putAll(fields.get());
        return Json.toCompact(s);
    }

    /** The op's answer, parsed; a refusal rethrown as the dialect threw it. */
    private Json.Node call(String op, Map<String, Object> args) {
        return call(spec(), op, args);
    }

    /** The same of the spec {@code spec}: a deep hand-off ({@link #handed}) reads the spec's fields on the caller's
     *  thread (a supplier of H2's settings is the caller's, and may be bound to its thread), not on the deep one. */
    private static Json.Node call(String spec, String op, Map<String, Object> args) {
        return asked(spec, op, args);
    }

    /** The op's answer over args MADE FOR THE CALL ({@link #asked(String, String, java.util.function.Supplier)}):
     *  the ops that answer SQL text, whose answer is read with nothing of the request left in the heap. */
    private static Json.Node call(String spec, String op, java.util.function.Supplier<Map<String, Object>> args) {
        return asked(spec, op, args);
    }

    /** {@link #asked(String, String, java.util.function.Supplier)} of args already made (they stay their maker's). */
    static Json.Node asked(String spec, String op, Map<String, Object> args) {
        return asked(spec, op, () -> args);
    }

    /**
     * One call of the library, its answer parsed; a refusal rethrown as the dialect threw it. Inside a hand-off
     * ({@link #handed}: its type table is open on this thread) the args carry the table's entries as {@code types}
     * -- written by {@link SeamMirJson} while the args were made -- and the library answers
     * {@code {"types": [...], "answer": ...}}: the answer's entries are read into the table, and what is returned is
     * the answer itself, its type references read by {@link SeamMirJson}'s readers until the hand-off ends. Outside
     * one, the args and the answer are as they always were.
     *
     * <p>THE HEAP WHILE THE ANSWER IS READ (stage S, step S4: the swapped product answers wherever main's Java
     * answers at the suite's own heaps). {@code args} makes the request's maps; they and the request's text are
     * {@link #written}'s and {@link Lite#dialectAnswer}'s alone -- garbage, with the request's native copy freed,
     * before the answer is read -- and the answer is read where the library left it ({@link RustDialectAnswer}): its
     * SQL text enters the heap once, at its own length, as main's own text does, never as a {@code String} of the
     * whole JSON besides.
     */
    static Json.Node asked(String spec, String op, java.util.function.Supplier<Map<String, Object>> args) {
        SeamMirJson.TypeTable types = SeamMirJson.typeTableOpen();
        Json.Node parsed;
        try (Lite.Answer answer = Lite.shared().dialectAnswer(spec, op, written(args, types))) {
            // an answer is as deep as the query it answers (a statement's raise sites carry their operands as MIR, a
            // wide sum's nesting: //core:iq_parity_test, stage B, 2026-12-01): read at the seam's own depth
            parsed = RustDialectAnswer.read(answer.bytes(), answer.from(), answer.to(), ANSWER_DEPTH);
        } catch (LiteRefusal refusal) {
            throw rethrown(refusal.kind(), String.valueOf(refusal.getMessage()));
        }
        if (types == null) {
            return parsed;
        }
        Json.Obj tabled = (Json.Obj) parsed;
        types.read(tabled.getArr("types"));
        Json.Node own = tabled.getOr("answer", Json.Null.INSTANCE);
        return own == null ? Json.Null.INSTANCE : own;
    }

    /** The request's text: the args made, a hand-off's table entries beside them ({@code types}: read after the
     *  args are made, which is when {@link SeamMirJson} writes them). The maps are this frame's alone. */
    private static String written(java.util.function.Supplier<Map<String, Object>> args,
            SeamMirJson.@Nullable TypeTable types) {
        Map<String, Object> sent = args.get();
        if (types != null) {
            sent = new LinkedHashMap<>(sent);
            sent.put("types", types.written());
        }
        return Json.toCompact(sent);
    }

    private Json.Node call(String op) {
        return call(op, Map.of());
    }

    /** SEAM.md §5: the kind a refusal crosses as, back to the Java class the dialect threw. A
     *  {@code STACK_OVERFLOW} is main's {@link StackOverflowError}, an {@code Error}: thrown here, not returned. It
     *  and a {@code NO_SUCH_ELEMENT} of no message are thrown with none (main's is {@code null}: the JVM's own
     *  overflow, {@code ArrayDeque.getFirst}'s {@code new NoSuchElementException()}). An {@code OUT_OF_MEMORY} is
     *  main's {@link OutOfMemoryError} at its {@code StringBuilder}'s limit, thrown likewise, with the seam's words. */
    static RuntimeException rethrown(String kind, String message) {
        // a placed refusal of the Rust reader's (the census token in its text): the class its area is thrown as
        // (ruling 73), whatever kind it crossed with
        RuntimeException placed = LiteSwapRefusal.crossing(message);
        if (placed != null) {
            return placed;
        }
        return switch (kind) {
            case "DIALECT_CAPABILITY" -> new DialectCapability(message);
            case "ILLEGAL_STATE" -> new IllegalStateException(message);
            case "ILLEGAL_ARGUMENT" -> new IllegalArgumentException(message);
            case "UNSUPPORTED_OPERATION" -> new UnsupportedOperationException(message);
            case "NOT_IMPLEMENTED" -> new com.legend.error.NotImplementedException(message);
            case "NULL_POINTER" -> new NullPointerException(message);
            case "CLASS_CAST" -> new ClassCastException(message);
            case "INDEX_OUT_OF_BOUNDS" -> new IndexOutOfBoundsException(message);
            case "NUMBER_FORMAT" -> new NumberFormatException(message);
            case "STACK_OVERFLOW" -> {
                // the library's answer, not the hand-off's own recursion: never asked again (handed)
                LIBRARY_OVERFLOW.set(true);
                throw message.isEmpty() ? new StackOverflowError() : new StackOverflowError(message);
            }
            case "STRING_INDEX_OUT_OF_BOUNDS" -> new StringIndexOutOfBoundsException(message);
            case "ARITHMETIC" -> new ArithmeticException(message);
            case "NO_SUCH_ELEMENT" -> message.isEmpty()
                    ? new java.util.NoSuchElementException() : new java.util.NoSuchElementException(message);
            // main's own OutOfMemoryError where its StringBuilder could hold no more SQL text (an Error: thrown)
            case "OUT_OF_MEMORY" -> throw new OutOfMemoryError(message);
            default -> new IllegalStateException(kind + ": " + message);
        };
    }

    /** An op's args: field, value, field, value, ... -- a value may be null, which the seam reads as JSON null. */
    private static Map<String, Object> args(@Nullable Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return m;
    }

    /** The library's facts object, read once (named apart from main's {@code SqlDialect.facts()}, a default of
     *  e1ec68ff6f that composes {@link #floatLiteralKind} and {@link #hasErf} into what the planner tells the
     *  lowering: written out at this class's end, as every default of the interface is). */
    private Json.Obj factsObject() {
        Json.Obj f = factsRead;
        if (f == null) {
            f = (Json.Obj) call("facts");
            factsRead = f;
        }
        return f;
    }

    private static String string(Json.Node n) {
        return ((Json.Str) n).value();
    }

    private static @Nullable String stringOrNull(Json.Node n) {
        return n instanceof Json.Null ? null : string(n);
    }

    private static List<String> strings(Json.Node n) {
        List<String> out = new ArrayList<>();
        for (Json.Node item : ((Json.Arr) n).items()) {
            out.add(string(item));
        }
        return out;
    }

    private static boolean bool(Json.Node n) {
        return ((Json.Bool) n).value();
    }

    /** A fact that may be refused ({@code {"refused": {"kind", "message"}}}): its value, or the refusal thrown. */
    private Json.Node factOrRefusal(String fact) {
        Json.Node n = factsObject().getOr(fact, Json.Null.INSTANCE);
        if (n instanceof Json.Obj o && o.getOr("refused", null) instanceof Json.Obj r) {
            throw rethrown(r.getString("kind"), r.getString("message"));
        }
        return n == null ? Json.Null.INSTANCE : n;
    }

    // ---- rendering

    @Override
    public String render(SqlQuery query) {
        com.legend.base.RunScope.planning("render a query");
        String spec = spec();
        return handed(() -> string(call(spec, "query.render", () -> args("query", SeamMirJson.query(query)))));
    }

    @Override
    public String renderInline(SqlQuery query) {
        com.legend.base.RunScope.planning("render a query");
        String spec = spec();
        return handed(() -> string(call(spec, "query.renderInline", () -> args("query", SeamMirJson.query(query)))));
    }

    /** The seam's {@code passed} (main's {@code AnsiSqlRenderer.passed}): {@code query} after this dialect's render
     *  passes, read back as the library writes it, nested as deep as a plan's MirJson is read. */
    public SqlQuery passed(SqlQuery query) {
        String spec = spec();
        return handed(() -> SeamMirJson.readQuery(
                (Json.Obj) asked(spec, "passed", args("query", SeamMirJson.query(query)))));
    }

    @Override
    public RenderedStatement renderStatement(SqlQuery query) {
        com.legend.base.RunScope.planning("render a query");
        String spec = spec();
        return handed(() -> statement(
                (Json.Obj) call(spec, "query.renderStatement", () -> args("query", SeamMirJson.query(query)))));
    }

    /** main's {@code renderAlone} of e1ec68ff6f (stage R, T4; the owner's ruling 72: ported): the seam's
     *  {@code query.renderAlone} -- the library's statement, written to go alone where its dialect has such a form
     *  (Snowflake's: {@code alone} beside it), for every dialect the library's answer and never main's default's. */
    @Override
    public RenderedStatement renderAlone(SqlQuery query) {
        com.legend.base.RunScope.planning("render a query");
        String spec = spec();
        return handed(() -> statement(
                (Json.Obj) call(spec, "query.renderAlone", () -> args("query", SeamMirJson.query(query)))));
    }

    @Override
    public String render(SqlDdl ddl) {
        com.legend.base.RunScope.planning("render a statement");
        String spec = spec();
        return handed(() -> string(call(spec, "ddl.render", () -> args("ddl", SeamMirJson.ddl(ddl)))));
    }

    @Override
    public String render(SqlDml dml) {
        com.legend.base.RunScope.planning("render a statement");
        String spec = spec();
        return handed(() -> string(call(spec, "dml.render", () -> args("dml", SeamMirJson.dml(dml)))));
    }

    @Override
    public RenderedStatement renderStatement(SqlDml dml) {
        com.legend.base.RunScope.planning("render a statement");
        String spec = spec();
        return handed(() -> statement(
                (Json.Obj) call(spec, "dml.renderStatement", () -> args("dml", SeamMirJson.dml(dml)))));
    }

    @Override
    public CsvLoad csvLoad(SqlDml.LoadCsv load) {
        // main's CsvLoad (merged 2026-11-23, 4dfbb5b76): the database's reader, its statements and those that undo it
        String spec = spec();
        return handed(() -> {
            Json.Obj o = (Json.Obj) call(spec, "csvLoad", args("load", SeamMirJson.dml(load)));
            // its raise sites (main's raises as sites at 8d6bc27c5, merged 2026-11-30): its statements' one site table
            return new CsvLoad(strings(o.getArr("statements")), strings(o.getArr("after")), sites(o.getArr("sites")));
        });
    }

    @Override
    public com.legend.sql.SqlSource deliver(DataPayload payload) {
        // main's deliver (merged 2026-11-23, 4dfbb5b76): the source a statement reads a data: payload from
        com.legend.base.RunScope.planning("render a statement");
        String spec = spec();
        return handed(() -> {
            Map<String, Object> p = args("source", SeamMirJson.source(payload.source()), "elements",
                    payload.elements(), "boundBefore", payload.boundBefore(), "runValues", payload.runValues());
            return SeamMirJson.readSource((Json.Obj) call(spec, "deliver", args("payload", p)));
        });
    }

    /** The seam's {@code inlineRows}: main's interface default, answered by the library as every method is (stage S,
     *  2026-12-23: main's default method's body is not run on the swapped path). */
    @Override
    public com.legend.sql.SqlSource inlineRows(DataPayload payload) {
        String spec = spec();
        return handed(() -> {
            Map<String, Object> p = args("source", SeamMirJson.source(payload.source()), "elements",
                    payload.elements(), "boundBefore", payload.boundBefore(), "runValues", payload.runValues());
            return SeamMirJson.readSource((Json.Obj) call(spec, "inlineRows", args("payload", p)));
        });
    }

    /** SEAM.md §4's STATEMENT, through the records' own constructors. */
    static RenderedStatement statement(Json.Obj o) {
        List<RenderedStatement.Bind> binds = new ArrayList<>();
        for (Json.Node n : o.getArr("binds").items()) {
            Json.Obj b = (Json.Obj) n;
            binds.add(new RenderedStatement.Bind(b.getString("parameter"), binding(b.getObj("binding"))));
        }
        List<RenderedStatement.Region> regions = new ArrayList<>();
        for (Json.Node n : o.getArr("regions").items()) {
            Json.Obj r = (Json.Obj) n;
            List<Integer> counters = new ArrayList<>();
            for (Json.Node c : r.getArr("counters").items()) {
                counters.add((int) ((Json.Num) c).longValue());
            }
            regions.add(new RenderedStatement.Region(r.getInt("start"), r.getInt("end"), r.getString("lead"),
                    r.getString("separator"), r.getStringOr("empty", null), r.getInt("firstBind"),
                    r.getInt("bindCount"), counters));
        }
        return new RenderedStatement(o.getString("sql"), binds, regions, sites(o.getArr("sites")), alone(o), null);
    }

    /** SEAM.md §4's {@code alone} (main's {@code RenderedStatement.alone}, e1ec68ff6f; stage R, T4): the settings a
     *  statement that goes alone is sent beside, each by name, in the library's order; null where the statement
     *  carries none (it does not go alone). */
    private static @Nullable Map<String, String> alone(Json.Obj o) {
        Json.Node n = o.getOr("alone", Json.Null.INSTANCE);
        if (n == null || n instanceof Json.Null) {
            return null;
        }
        Map<String, String> beside = new LinkedHashMap<>();
        for (Map.Entry<String, Json.Node> setting : ((Json.Obj) n).fields().entrySet()) {
            beside.put(setting.getKey(), string(setting.getValue()));
        }
        return beside;
    }

    /** SEAM.md §4's RAISE SITES (main's raises as sites at 8d6bc27c5, merged 2026-11-30), read strictly through
     *  {@link RaiseSite}'s constructor: each exactly {@code n}, {@code kind} (a {@link com.legend.sql.RaiseKind}'s name)
     *  and {@code operands} (MirJson expressions), and -- main's two components of e1ec68ff6f (stage R, T5), each
     *  written only where it holds something -- {@code among} ({@code [{"operand", "texts"}]}, what an operand is one
     *  of) and {@code codes}. */
    private static List<RaiseSite> sites(Json.Arr a) {
        List<RaiseSite> sites = new ArrayList<>();
        for (Json.Node n : a.items()) {
            Json.Obj s = (Json.Obj) n;
            components(s, List.of("n", "kind", "operands"), "among", "codes");
            List<SqlExpr> operands = new ArrayList<>();
            for (Json.Node e : s.getArr("operands").items()) {
                operands.add(SeamMirJson.readExpr((Json.Obj) e));
            }
            Map<Integer, List<String>> among = new LinkedHashMap<>();
            if (s.has("among")) {
                for (Json.Node e : s.getArr("among").items()) {
                    Json.Obj one = (Json.Obj) e;
                    components(one, "operand", "texts");
                    among.put(one.getInt("operand"), strings(one.getArr("texts")));
                }
            }
            sites.add(new RaiseSite(s.getInt("n"), com.legend.sql.RaiseKind.valueOf(s.getString("kind")), operands,
                    among, s.has("codes") ? strings(s.getArr("codes")) : List.of()));
        }
        return sites;
    }

    private static List<String> strings(Json.Arr a) {
        List<String> out = new ArrayList<>();
        for (Json.Node n : a.items()) {
            out.add(string(n));
        }
        return out;
    }

    /** SEAM.md §4's BINDING, read strictly: exactly its record's components, each present (main's bindings at
     *  4dfbb5b76: the type hole gone with P4, so a {@code hole} is no binding's; the dialect replay, 2026-11-23). */
    private static RenderedStatement.Binding binding(Json.Obj o) {
        String tag = o.getString("_type");
        // one switch over the seam's tags: each arm checks its record's components, then builds it
        return switch (tag) {
            case "one" -> {
                // declared: main's component of e1ec68ff6f (stage R, T5), written only where the parameter has a
                // declared kind
                components(o, List.of("_type", "nullType", "asText"), "declared");
                yield new RenderedStatement.Binding.One(o.getString("nullType"), asText(o.get("asText")),
                        o.has("declared") ? com.legend.sql.DeclaredKind.valueOf(o.getString("declared")) : null);
            }
            case "array" -> {
                components(o, "_type", "elementSqlType", "fraction");
                yield new RenderedStatement.Binding.Array(o.getString("elementSqlType"),
                        nullableInt(o.get("fraction")));
            }
            case "key" -> {
                components(o, "_type", "cell");
                yield new RenderedStatement.Binding.Key(o.getInt("cell"));
            }
            case "source" -> {
                components(o, "_type", "location");
                yield new RenderedStatement.Binding.Source(o.getString("location"));
            }
            case "payload" -> {
                components(o, "_type", "json");
                yield new RenderedStatement.Binding.Payload(o.getString("json"));
            }
            default -> throw new IllegalStateException("not a binding of the seam: " + tag);
        };
    }

    /** {@code o} holds exactly {@code names}, its record's components (SEAM.md §4: every component written). */
    private static void components(Json.Obj o, String... names) {
        if (!o.fields().keySet().equals(java.util.Set.of(names))) {
            throw new IllegalStateException("a seam record of the components " + List.of(names) + " has "
                    + o.fields().keySet());
        }
    }

    /** {@code o} holds exactly {@code names}, and any of {@code whereSet} (SEAM.md §4: a component of main's
     *  e1ec68ff6f that the library writes only where it holds something). */
    private static void components(Json.Obj o, List<String> names, String... whereSet) {
        java.util.Set<String> has = new java.util.LinkedHashSet<>(o.fields().keySet());
        has.removeAll(java.util.Set.of(whereSet));
        if (!has.equals(java.util.Set.copyOf(names))) {
            throw new IllegalStateException("a seam record of the components " + names + " (and, where set, "
                    + List.of(whereSet) + ") has " + o.fields().keySet());
        }
    }

    /** An {@code asText}: null, or {@code {"fraction": n | null}}. */
    private static RenderedStatement.@Nullable AsText asText(Json.Node n) {
        if (n instanceof Json.Null) {
            return null;
        }
        Json.Obj t = (Json.Obj) n;
        components(t, "fraction");
        return new RenderedStatement.AsText(nullableInt(t.get("fraction")));
    }

    /** A number, or JSON null. */
    private static @Nullable Integer nullableInt(Json.Node n) {
        return n instanceof Json.Null ? null : (int) ((Json.Num) n).longValue();
    }

    // ---- the facts

    @Override
    public List<String> sessionSetup() {
        return strings(factsObject().getArr("sessionSetup"));
    }

    /** main's 2026-11-19 fact (G10; merged 2026-11-30 at {@code 8d6bc27c5}). */
    @Override
    public List<String> repeatableSessionSetup() {
        return strings(factsObject().getArr("testSessionSetup"));
    }

    /** main's S20 fact (2026-11-17; merged 2026-11-30 at {@code 8d6bc27c5}): a Float literal's kind, by name. */
    @Override
    public SqlExpr.FloatLit.Kind floatLiteralKind() {
        return SqlExpr.FloatLit.Kind.valueOf(factsObject().getString("floatLiteralKind"));
    }

    /** main's fact of e1ec68ff6f (abstract on {@code SqlDialect}; stage R, the resync): whether the database writes
     *  {@code erf} itself, read from the facts as every fact is (a library without it is refused by name, "Missing
     *  required field"). */
    @Override
    public boolean hasErf() {
        return factsObject().getBool("hasErf");
    }

    /** main's fact of e1ec68ff6f ({@code Postgres.landingSessionSetup}; read for every host plan,
     *  {@code planner.HostPlans}, and by {@code planner.Targets}): the library's, as {@link #sessionSetup}. */
    @Override
    public List<String> landingSessionSetup() {
        return strings(factsObject().getArr("landingSessionSetup"));
    }

    @Override
    public int timestampColumnDigits() {
        return (int) ((Json.Num) factsObject().get("timestampColumnDigits")).longValue();
    }

    /** main's fact (#153 8395af6895, ruling 7 of its setup-SQL build, 2026-12-05): the digits of a second the database's
     *  finest date-time keeps ({@code SqlDdl.ColumnType.Kind.TIMESTAMP_FINEST}), read from the facts as
     *  {@link #timestampColumnDigits} is (stage D, ruling 54; a library without the fact is refused by name, "Missing
     *  required field"). */
    @Override
    public int finestTimestampDigits() {
        return (int) ((Json.Num) factsObject().get("finestTimestampDigits")).longValue();
    }

    @Override
    public @Nullable RaiseReadBack raiseReadBack() {
        Json.Node v = factsObject().get("raiseReadBack");
        if (v instanceof Json.Obj o) {
            return new RaiseReadBack(o.getString("read"), o.getString("reset"));
        }
        return null;
    }

    @Override
    public @Nullable DatabaseSettings databaseSettings() {
        Json.Node v = factsObject().get("databaseSettings");
        if (v instanceof Json.Obj o) {
            List<Setting> required = new ArrayList<>();
            for (Json.Node n : o.getArr("required").items()) {
                Json.Obj r = (Json.Obj) n;
                required.add(new Setting(r.getString("name"), r.getString("value")));
            }
            return new DatabaseSettings(required, o.getString("readBack"));
        }
        return null;
    }

    @Override
    public boolean writesEachReadOfAWithAgain() {
        return factsObject().getBool("writesEachReadOfAWithAgain");
    }

    @Override
    public boolean stagesSharedRelations() {
        return factsObject().getBool("stagesSharedRelations");
    }

    @Override
    public @Nullable Savepoint failureSavepoint() {
        Json.Node v = factsObject().getOr("verdictSavepoint", Json.Null.INSTANCE);
        if (v instanceof Json.Obj o) {
            return new Savepoint(o.getString("set"), o.getString("rollbackTo"), o.getString("release"));
        }
        return null;
    }

    @Override
    public int statementCharacterBudget() {
        return (int) ((Json.Num) factsObject().get("fusedStatementBudget")).longValue();
    }

    /** main's 2026-11-22 fact (item 3's S4; merged 2026-11-30 at {@code 8d6bc27c5}). */
    @Override
    public int unionMemberBudget() {
        return (int) ((Json.Num) factsObject().get("fusedMembers")).longValue();
    }

    @Override
    public boolean relational() {
        return factsObject().getBool("relational");
    }

    @Override
    public boolean inProcess() {
        return factsObject().getBool("inProcess");
    }

    @Override
    public boolean dropsStagedTablesWithTheirTransaction() {
        return factsObject().getBool("dropsStagedTablesWithTheirTransaction");
    }

    @Override
    public boolean needsStaticPivot() {
        return factsObject().getBool("needsStaticPivot");
    }

    @Override
    public KeysSnapshot keysSnapshot() {
        return KeysSnapshot.valueOf(string(factOrRefusal("keysSnapshot")));
    }

    @Override
    public @Nullable Integer resultColumnLimit() {
        Json.Node n = factOrRefusal("resultColumnLimit");
        return n instanceof Json.Num num ? (int) num.longValue() : null;
    }

    @Override
    public @Nullable String inMemoryPath() {
        return factsObject().getStringOr("inMemoryPath", null);
    }

    @Override
    public @Nullable String scriptAbort() {
        return factsObject().getStringOr("scriptAbort", null);
    }

    // ---- names and text

    @Override
    public String physicalName(String n) {
        return string(call("physicalName", args("name", n)));
    }

    @Override
    public String storedName(String n, boolean declaredQuoted) {
        return string(call("storedName", args("name", n, "declaredQuoted", declaredQuoted)));
    }

    @Override
    public String insertColumnName(String n, boolean declaredQuoted) {
        return string(call("insertColumnName", args("name", n, "declaredQuoted", declaredQuoted)));
    }

    // (raw(statement, writtenFor), the seam op "raw": gone with main's SqlDialect.raw, #153 85546560c6, 2026-12-05 -- a
    // test's setup text is read by testplan.ForeignSql and written by the dialect's own render; the owner's ruling 54,
    // stage D, 2026-12-07; the library's op, raw_sql.rs and its eleven arms leave in the replay, D2)

    @Override
    public String wireTypeName(@Nullable String driverTypeName) {
        return wireNames.computeIfAbsent(String.valueOf(driverTypeName),
                k -> string(call("wireTypeName", args("driverTypeName", driverTypeName))));
    }

    @Override
    public @Nullable String typingWireName(@Nullable String driverTypeName) {
        return stringOrNull(typingWireNames.computeIfAbsent(String.valueOf(driverTypeName),
                k -> call("typingWireName", args("driverTypeName", driverTypeName))));
    }

    @Override
    public boolean deliversOwn(SqlType label, String wire) {
        return bool(call("deliversOwn", args("label", MirJson.type(label), "wire", wire)));
    }

    @Override
    public String script(List<String> statements) {
        return string(call("script", args("statements", statements)));
    }

    // ---- the catalog

    private static Map<String, Object> column(CatalogModel.Column column) {
        return args("name", column.name(), "dataType", column.dataType(), "logicalType",
                column.logicalType(), "precision", column.precision(), "scale", column.scale(), "notNull",
                column.notNull());
    }

    private static List<Object> columns(List<CatalogModel.Column> columns) {
        List<Object> out = new ArrayList<>();
        for (CatalogModel.Column c : columns) {
            out.add(column(c));
        }
        return out;
    }

    private static List<CatalogModel.Conversion> conversions(Json.Node answered) {
        List<CatalogModel.Conversion> out = new ArrayList<>();
        for (Json.Node n : ((Json.Arr) answered).items()) {
            Json.Obj c = (Json.Obj) n;
            out.add(new CatalogModel.Conversion(c.getString("column"), c.getString("sql")));
        }
        return List.copyOf(out);
    }

    /** One table's reading of the seam's ({@code accessor}, {@code conversions}, {@code excluded}) under the
     *  Database's {@code text}. */
    private static CatalogModel.Database database(String text, Json.Obj t) {
        return new CatalogModel.Database(text, t.getString("accessor"), conversions(t.getArr("conversions")),
                List.copyOf(strings(t.getArr("excluded"))));
    }

    // ---- CatalogModel's statics, which the overlay's shadow of the class asks (stage S step S4, 2026-12-29)

    /** The seam's {@code catalogModel.database}: main's {@code CatalogModel.database} of one table. */
    CatalogModel.Database catalogDatabase(String path, @Nullable String schema, String table,
            List<CatalogModel.Column> columns, boolean convertible) {
        Json.Obj db = (Json.Obj) call("catalogModel.database", args("path", path, "schema", schema, "table", table,
                "columns", columns(columns), "convertible", convertible));
        return database(db.getString("text"), db);
    }

    /** The seam's {@code catalogModel.several}: main's {@code CatalogModel.database} of several tables, each table's
     *  text the whole Database's. */
    CatalogModel.Several catalogSeveral(String path, List<CatalogModel.Table> tables) {
        List<Object> ts = new ArrayList<>();
        for (CatalogModel.Table t : tables) {
            ts.add(args("schema", t.schema(), "table", t.name(), "columns", columns(t.columns()), "convertible",
                    t.convertible()));
        }
        Json.Obj answered = (Json.Obj) call("catalogModel.several", args("path", path, "tables", ts));
        String text = answered.getString("text");
        List<CatalogModel.Database> each = new ArrayList<>();
        for (Json.Node n : answered.getArr("tables").items()) {
            each.add(database(text, (Json.Obj) n));
        }
        return new CatalogModel.Several(text, List.copyOf(each));
    }

    /** The seam's {@code catalogModel.copyConversions}. */
    List<CatalogModel.Conversion> catalogCopyConversions(List<CatalogModel.Column> columns) {
        return conversions(call("catalogModel.copyConversions", args("columns", columns(columns))));
    }

    /** The seam's {@code catalogModel.ident}. */
    String catalogIdent(String name) {
        return string(call("catalogModel.ident", args("name", name)));
    }

    @Override
    public CatalogType catalogType(CatalogModel.Column column) {
        Map<String, Object> c = column(column);
        Json.Obj t = (Json.Obj) call("catalogType", args("column", c));
        return new CatalogType(CatalogType.Read.valueOf(t.getString("read")), t.getStringOr("declared", null),
                t.getStringOr("conversion", null), t.getStringOr("reason", null));
    }

    @Override
    public String catalogColumnsQuery(String schema, String table) {
        return string(call("catalogColumnsQuery", args("schema", schema, "table", table)));
    }

    @Override
    public boolean bareNameReaches(String catalogName) {
        return bool(call("bareNameReaches", args("catalogName", catalogName)));
    }

    @Override
    public String copySelectList(List<CatalogModel.Conversion> conversions) {
        List<Object> cs = new ArrayList<>();
        for (CatalogModel.Conversion c : conversions) {
            cs.add(args("column", c.column(), "sql", c.sql()));
        }
        return string(call("copySelectList", args("conversions", cs)));
    }

    // ---- the host's operations

    @Override
    public HostOperations hostOperations() {
        return new HostOperations() {
            @Override
            public List<String> openDatabase(String database) {
                return strings(call("host.openDatabase", args("name", database)));
            }

            @Override
            public List<String> useDatabase(String database) {
                return strings(call("host.useDatabase", args("name", database)));
            }

            @Override
            public List<String> closeDatabase(String database) {
                return strings(call("host.closeDatabase", args("name", database)));
            }

            @Override
            public List<String> statements(HostOperation operation) {
                return strings(call("host.statements", args("operation", RustDialectJson.operation(operation))));
            }

            // main's transaction statements (merged 2026-11-23, 4dfbb5b76): null where no host runs a plan here
            @Override
            public @Nullable TransactionStatements transaction() {
                Json.Node t = call("host.transaction");
                if (t instanceof Json.Obj o) {
                    return new TransactionStatements(strings(o.getArr("begin")), strings(o.getArr("commit")),
                            strings(o.getArr("rollback")));
                }
                return null;
            }
        };
    }

    /** The name the library knows it by (Java's simple class name). The overlay's own: main's SqlDialect has no such
     *  member (the port's hunk in it went with main's Java back, stage O step O3). */
    public String dialectName() {
        return name;
    }

    @Override
    public String toString() {
        return name + " (Rust)";
    }

    // ---- main's defaults of SqlDialect, written out (stage R, step R3; //core_rust:sql_entry_points_test holds that no
    // method of the interface is left to it): each of the fourteen below is a `default` of main's SqlDialect at
    // e1ec68ff6f whose body is the answer of every dialect that does not override it, copied here word for word so
    // that WHERE the dialect behind the shadows answers is read in this class and no Java of main's answers through the swap. Where main's own class
    // of a dialect overrides one, that dialect's shadow declares it (ported, or the placed refusal of its area).

    /** Main's default: no rights an account is to be given are stated. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable AccountRights accountRights() {
        return null;
    }

    /** Main's default: this dialect lands no batch. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable BatchLanding batchLanding() {
        return null;
    }

    /** Main's default: this dialect keeps no deployed views. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable DeployedViews deployedViews() {
        return null;
    }

    /** Main's default: what the planner tells the lowering of this dialect's database, of its two facts. */
    @Override
    public com.legend.sql.TargetFacts facts() {
        return new com.legend.sql.TargetFacts(floatLiteralKind(), hasErf());
    }

    /** Main's default: the database has accounts. */
    @Override
    public boolean hasAccounts() {
        return true;
    }

    /** Main's default: this dialect lands no batch in Iceberg tables. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable BatchLanding icebergLanding() {
        return null;
    }

    /** Main's default: a relation a let names is not kept by the session. */
    @Override
    public boolean keepsRelationLets() {
        return false;
    }

    /** Main's default: this dialect lands no batch in a catalog. */
    @Override
    public java.util.function.@com.legend.base.Nullable Function<com.legend.sql.NameQuoting.Catalog,
            com.legend.sql.dialect.BatchLanding> landingInACatalog() {
        return null;
    }

    /** Main's default: a function's body is written by this dialect itself. */
    @Override
    public com.legend.sql.dialect.SqlDialect ofAFunction() {
        return this;
    }

    /** Main's default: this dialect names no value of a query's statement. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable RenderedStatement renderNamed(
            com.legend.sql.SqlQuery query) {
        return null;
    }

    /** Main's default: this dialect names no value of a write's statement. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable RenderedStatement renderNamed(com.legend.sql.SqlDml dml) {
        return null;
    }

    /** Main's default: this dialect signs in to no catalog. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable CatalogSignIn signsIn(String name, String uri,
            String warehouse) {
        return null;
    }

    /** Main's default: no table is made when the database starts. */
    @Override
    public boolean tablesMadeAtStartup() {
        return false;
    }

    /** Main's default: a table's operations are not written. */
    @Override
    public boolean writesTableOperations() {
        return false;
    }
}
