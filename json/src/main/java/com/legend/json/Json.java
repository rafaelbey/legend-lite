package com.legend.json;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Canonical zero-dependency JSON utility for legend-lite.
 *
 * <p><b>Two-parser adjudication (Pile-1 audit, 2026-08-18):</b> this is
 * the STRICT RFC 8259 boundary parser (Node AST, depth limits, the
 * rejection set its tests pin) — {@code com.legend.sql.Json} is the
 * deliberately LENIENT data-bridge decoder (plain Java values, the
 * leading-zero/trailing-dot leniencies TdsChecker's validator depends
 * on, audit-18 BigDecimal exactness). Two contracts, each behavior-
 * pinned; registered as distinct owners on purpose — a merge would need
 * a mode flag and would move corpus classifications. Keep the two docs
 * cross-referenced; grammar fixes must consider both.
 *
 * <h2>Design</h2>
 * <ul>
 *   <li><b>Zero external deps</b> — GraalVM native-image friendly.</li>
 *   <li><b>Streaming Writer</b> — backed by any {@link Appendable} so output can flow
 *       directly to an {@code OutputStream}, {@code Writer}, or an {@code HttpExchange}
 *       response body without materializing the result in memory. A {@link StringBuilder}-backed
 *       variant is provided for convenience.</li>
 *   <li><b>Sealed Node tree</b> for parsed JSON — type-safe, JIT-friendly pattern matching,
 *       zero reflection, zero casting at call sites.</li>
 *   <li><b>Deterministic output</b> — {@link Obj} uses {@link LinkedHashMap} so field
 *       emission order is preserved. Required for golden byte-equality tests.</li>
 *   <li><b>Pretty or compact output</b> — pretty mode uses 2-space indentation and
 *       newlines; compact mode emits no whitespace (wire-efficient).</li>
 *   <li><b>Strict parser</b> — RFC 8259 compliant, fails fast on malformed input
 *       with line/column position, rejects trailing content, rejects unescaped
 *       control characters in strings.</li>
 *   <li><b>Configurable depth limit</b> (default 64) — prevents stack overflow from
 *       malicious deeply-nested input.</li>
 *   <li><b>Public escape/unescape</b> — the JSON escape TABLE lives once, here
 *       ({@link #escapeTo(Appendable, String, boolean)}, F3.1c); the protocol
 *       emitter uses it with Jackson's uppercase hex. The strict READER here is the documented
 *       HTTP-boundary exemption to the platform's one reader
 *       ({@code sql/Json}) — different policy on purpose (fail-fast with
 *       positions vs lenient wire reading).</li>
 * </ul>
 *
 * <h2>Typical usage</h2>
 *
 * <h3>Streaming output (query results, HTTP responses)</h3>
 * <pre>
 * try (var resp = new OutputStreamWriter(exchange.getResponseBody(), UTF_8)) {
 *     Json.Writer w = Json.writer(resp);   // streaming, pretty
 *     w.beginArray();
 *     while (resultSet.next()) {
 *         w.beginObject();
 *         w.field("id", resultSet.getLong("id"));
 *         w.field("name", resultSet.getString("name"));
 *         w.endObject();
 *     }
 *     w.endArray();
 * }  // no materialization — bytes flow to client as written
 * </pre>
 *
 * <h3>Ad-hoc serialization</h3>
 * <pre>
 * Map&lt;String, Object&gt; payload = Map.of("id", 42, "name", "test");
 * String json = Json.toCompact(payload);
 * </pre>
 *
 * <h3>Parsing</h3>
 * <pre>
 * Json.Obj root = Json.parseObject(text);
 * String name = root.getString("name");
 * long id = root.getLong("id");
 * </pre>
 */
public final class Json {

    private Json() {}

    /** Default maximum nesting depth for parsing. */
    public static final int DEFAULT_MAX_DEPTH = 64;

    // ==================== Config ====================

    /**
     * Parser configuration.
     *
     * @param maxDepth Maximum nesting depth. Inputs exceeding this throw
     *                 {@link IllegalArgumentException}. Default: {@link #DEFAULT_MAX_DEPTH}.
     * @param names    The most distinct short strings read as one {@code String} each (a repeated string past that
     *                 many is a new {@code String} each time, equal to the others). Default: {@link #FEW_NAMES}.
     */
    public record Config(int maxDepth, int names) {
        public static final Config DEFAULT = new Config(DEFAULT_MAX_DEPTH);

        /** The distinct short strings a document's table keeps unless its reader says otherwise: enough for a
         *  document's keys and kinds, and bounded for one whose strings are its data. */
        public static final int FEW_NAMES = 4096;

        /** Every distinct short string kept: for a document whose strings are names, each repeated many times, such
         *  as a model's (its elements' paths, its properties, tables and columns), which its reader holds anyway. */
        public static final int EVERY_NAME = Integer.MAX_VALUE;

        public Config {
            if (maxDepth < 1) throw new IllegalArgumentException("maxDepth must be >= 1");
            if (names < 0) throw new IllegalArgumentException("names must be >= 0");
        }

        public Config(int maxDepth) {
            this(maxDepth, FEW_NAMES);
        }
    }

    // ==================== Tree model ====================

    /** Sealed JSON tree node. */
    public sealed interface Node permits Obj, Arr, Str, Num, Bool, Null {}

    /** Object node — insertion-ordered for deterministic output. */
    public record Obj(LinkedHashMap<String, Node> fields) implements Node {
        public Obj { fields = Parsed.adopt(fields); }

        public boolean has(String key) { return fields.containsKey(key); }

        public Node get(String key) {
            Node n = fields.get(key);
            if (n == null) throw new IllegalArgumentException("Missing required field: " + key);
            return n;
        }

        /**
         * Return the value for {@code key}, or {@code def} if the field is missing
         * <em>or</em> present with a JSON null value. Consistent with the typed
         * {@code *Or} variants (getStringOr, getIntOr, ...) which all treat
         * both cases as "use the default".
         */
        public @com.legend.base.Nullable Node getOr(String key, @com.legend.base.Nullable Node def) {
            Node n = fields.get(key);
            return (n == null || n instanceof Null) ? def : n;
        }

        public String getString(String key) { return ((Str) get(key)).value(); }

        public @com.legend.base.Nullable String getStringOr(String key, @com.legend.base.Nullable String def) {
            Node n = fields.get(key);
            return n == null || n instanceof Null ? def : ((Str) n).value();
        }

        public int getInt(String key) { return (int) ((Num) get(key)).longValue(); }

        public int getIntOr(String key, int def) {
            Node n = fields.get(key);
            return n == null || n instanceof Null ? def : (int) ((Num) n).longValue();
        }

        public long getLong(String key) { return ((Num) get(key)).longValue(); }

        public long getLongOr(String key, long def) {
            Node n = fields.get(key);
            return n == null || n instanceof Null ? def : ((Num) n).longValue();
        }

        public double getDouble(String key) { return ((Num) get(key)).doubleValue(); }

        public boolean getBool(String key) { return ((Bool) get(key)).value(); }

        public boolean getBoolOr(String key, boolean def) {
            Node n = fields.get(key);
            return n == null || n instanceof Null ? def : ((Bool) n).value();
        }

        public Obj getObj(String key) { return (Obj) get(key); }

        public @com.legend.base.Nullable Obj getObjOr(String key, @com.legend.base.Nullable Obj def) {
            Node n = fields.get(key);
            return n == null || n instanceof Null ? def : (Obj) n;
        }

        public Arr getArr(String key) { return (Arr) get(key); }

        public @com.legend.base.Nullable Arr getArrOr(String key, @com.legend.base.Nullable Arr def) {
            Node n = fields.get(key);
            return n == null || n instanceof Null ? def : (Arr) n;
        }

        public List<String> getStringArray(String key) {
            Arr a = getArr(key);
            List<String> out = new ArrayList<>(a.items().size());
            for (Node n : a.items()) out.add(((Str) n).value());
            return out;
        }

        public List<String> getStringArrayOr(String key, List<String> def) {
            Node n = fields.get(key);
            if (n == null || n instanceof Null) return def;
            return getStringArray(key);
        }
    }

    /**
     * An object's fields as the parser filled them, handed to the {@link Obj} it builds without the copy every other
     * caller's map is given -- once: the parser holds no reference to the map after, so the object is its only owner. A
     * second {@code new Obj(parsed.fields())} copies, as for any map, so two objects never share one. (The copy was
     * the parser's second build of every object's map: a measured share of reading a model's JSON in the browser's
     * module, 2026-12-15.)
     */
    private static final class Parsed extends LinkedHashMap<String, Node> {
        private static final long serialVersionUID = 1L;

        private transient boolean adopted;

        /** A map sized for {@code fields} entries, put without a rehash (a table of the default 16 for a field or two
         *  was most of an object's bytes). */
        Parsed(int fields) {
            super(Math.max(1, (int) Math.ceil(fields / 0.75)));
        }

        /** {@code fields} as an object's own: the parser's map, the first time it is handed over; else a copy. */
        static LinkedHashMap<String, Node> adopt(LinkedHashMap<String, Node> fields) {
            if (fields instanceof Parsed p && !p.adopted) {
                p.adopted = true;
                return p;
            }
            return new LinkedHashMap<>(fields);
        }
    }

    /** Array node. */
    public record Arr(List<Node> items) implements Node {
        public Arr { items = List.copyOf(items); }
    }

    /** String node. */
    public record Str(String value) implements Node {
        public Str { Objects.requireNonNull(value, "String node value cannot be null"); }
    }

    /**
     * Number node — stored as long if integral, else double; a fraction or exponent read from text
     * also keeps its exact value ({@code decimalValue}) and the TOKEN it was written as, so reading
     * and writing a document changes no byte of it ({@code 1.0E10} stays {@code 1.0E10}, not
     * {@code 1.0E+10}). The token is spelling, not value: it takes no part in equality.
     */
    public record Num(long longValue, double doubleValue, boolean isInteger,
            java.math.@com.legend.base.Nullable BigDecimal decimalValue,
            @com.legend.base.Nullable String token) implements Node {
        /** Pre-F3.1a arity — no exact decimal available. */
        public Num(long longValue, double doubleValue, boolean isInteger) {
            this(longValue, doubleValue, isInteger, null, null);
        }
        public Num(long longValue, double doubleValue, boolean isInteger,
                java.math.@com.legend.base.Nullable BigDecimal decimalValue) {
            this(longValue, doubleValue, isInteger, decimalValue, null);
        }
        @Override
        public boolean equals(Object o) {
            return o instanceof Num n && n.longValue == longValue
                    && Double.compare(n.doubleValue, doubleValue) == 0 && n.isInteger == isInteger
                    && Objects.equals(n.decimalValue, decimalValue);
        }
        @Override
        public int hashCode() {
            return Objects.hash(longValue, doubleValue, isInteger, decimalValue);
        }
        public static Num ofLong(long v) { return new Num(v, (double) v, true); }
        public static Num ofDouble(double v) {
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                throw new IllegalArgumentException("JSON cannot represent NaN or Infinity");
            }
            return new Num((long) v, v, false);
        }
        /** F3.1a (audit A15/audit 18): the EXACT decimal token — two
         * distinct Decimals beyond 17 significant digits round to the
         * SAME double, so the double channel alone corrupts round trips.
         * doubleValue stays populated for the informational getters. */
        public static Num ofDecimal(java.math.BigDecimal v) {
            return new Num(v.longValue(), v.doubleValue(), false, v);
        }
        /** A number written as {@code token}, its exact value {@code value} beside it (moved from the result
         *  library's {@code CellText.number}, J36 of the edge audit, 2026-11-18: lite's cells and the edge's
         *  legend-engine cells both write one). The writer writes an integer number's {@code long} and any other
         *  number's token, so a whole number past a {@code long} (a HUGEINT's {@code 18446744073709551614}) is
         *  marked a non-integer and written by its token, never wrapped. */
        public static Num ofToken(String token, java.math.BigDecimal value) {
            boolean integral = token.chars().allMatch(ch -> ch == '-' || Character.isDigit(ch))
                    && value.toBigInteger().bitLength() < 64;
            return new Num(value.longValue(), value.doubleValue(), integral, value, token);
        }
    }

    /** Boolean node. */
    public record Bool(boolean value) implements Node {}

    /** Null node (singleton). */
    public record Null() implements Node {
        public static final Null INSTANCE = new Null();
    }

    // ==================== Node construction ====================

    public static Obj obj() { return new Obj(new LinkedHashMap<>()); }

    public static Arr arr() { return new Arr(List.of()); }

    public static Str str(String v) { return new Str(v); }

    public static Num num(long v) { return Num.ofLong(v); }

    public static Num num(double v) { return Num.ofDouble(v); }

    public static Bool bool(boolean v) { return new Bool(v); }

    public static Null nil() { return Null.INSTANCE; }

    /**
     * Coerce an arbitrary value into a {@link Node} tree.
     *
     * <p>Dispatch rules:
     * <ul>
     *   <li>{@code null} → {@link Null#INSTANCE}</li>
     *   <li>{@link Node} → returned as-is</li>
     *   <li>{@link String} → {@link Str}</li>
     *   <li>{@link Number} → {@link Num} (long for integral types, double otherwise)</li>
     *   <li>{@link Boolean} → {@link Bool}</li>
     *   <li>{@link Map} (String keys) → {@link Obj}</li>
     *   <li>{@link Collection} or array → {@link Arr}</li>
     * </ul>
     *
     * @throws IllegalArgumentException if the value or any nested element is unsupported.
     */
    public static Node of(Object v) {
        if (v == null) return Null.INSTANCE;
        if (v instanceof Node n) return n;
        if (v instanceof String s) return new Str(s);
        if (v instanceof Boolean b) return new Bool(b);
        if (v instanceof Number num) {
            if (num instanceof Long || num instanceof Integer || num instanceof Short || num instanceof Byte) {
                return Num.ofLong(num.longValue());
            }
            if (num instanceof java.math.BigDecimal bd) {
                return Num.ofDecimal(bd);   // F3.1a: never through double
            }
            if (num instanceof java.math.BigInteger bi) {
                return Num.ofDecimal(new java.math.BigDecimal(bi));
            }
            return Num.ofDouble(num.doubleValue());
        }
        if (v instanceof Map<?, ?> m) {
            LinkedHashMap<String, Node> fields = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("JSON object keys must be strings, got "
                            + (e.getKey() == null ? "null" : e.getKey().getClass().getSimpleName()));
                }
                fields.put(key, of(e.getValue()));
            }
            return new Obj(fields);
        }
        if (v instanceof Collection<?> c) {
            List<Node> items = new ArrayList<>(c.size());
            for (Object item : c) items.add(of(item));
            return new Arr(items);
        }
        if (v instanceof Object[] arr) {
            List<Node> items = new ArrayList<>(arr.length);
            for (Object item : arr) items.add(of(item));
            return new Arr(items);
        }
        if (v instanceof int[] || v instanceof long[] || v instanceof double[] || v instanceof boolean[]) {
            List<Node> items = new ArrayList<>();
            for (Object item : boxed(v)) items.add(of(item));
            return new Arr(items);
        }
        throw new IllegalArgumentException("Cannot coerce to JSON node: " + v.getClass().getName());
    }

    // ==================== Serialization ====================

    /** Serialize any supported value to compact JSON (no whitespace). */
    public static String toCompact(Object value) {
        Writer w = compactWriter();
        writeValue(w, value);
        return w.toString();
    }

    /** Serialize any supported value to pretty-printed JSON (2-space indent). */
    public static String toPretty(Object value) {
        Writer w = writer();
        writeValue(w, value);
        return w.toString();
    }

    /** Stream any supported value into an existing Writer. */
    public static void write(Writer out, Object value) {
        writeValue(out, value);
    }

    /** Emits a value. Accepts Node | Map | Collection | array | String | Number | Boolean | null. */
    private static void writeValue(Writer w, Object v) {
        if (v == null) { w.writeNull(); return; }
        if (v instanceof Node n) { writeNode(w, n); return; }
        if (v instanceof String s) { w.writeString(s); return; }
        if (v instanceof Boolean b) { w.writeBool(b); return; }
        if (v instanceof Number num) {
            if (num instanceof Long || num instanceof Integer || num instanceof Short || num instanceof Byte) {
                w.writeLong(num.longValue());
            } else if (num instanceof java.math.BigDecimal bd) {
                w.writeDecimal(bd);   // F3.1a: never through double
            } else if (num instanceof java.math.BigInteger bi) {
                w.writeDecimal(new java.math.BigDecimal(bi));
            } else {
                w.writeDouble(num.doubleValue());
            }
            return;
        }
        if (v instanceof Map<?, ?> m) {
            w.beginObject();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("JSON object keys must be strings, got "
                            + (e.getKey() == null ? "null" : e.getKey().getClass().getSimpleName()));
                }
                w.name(key);
                writeValue(w, e.getValue());
            }
            w.endObject();
            return;
        }
        if (v instanceof Collection<?> c) {
            w.beginArray();
            for (Object item : c) writeValue(w, item);
            w.endArray();
            return;
        }
        if (v instanceof Object[] arr) {
            w.beginArray();
            for (Object item : arr) writeValue(w, item);
            w.endArray();
            return;
        }
        if (v instanceof int[] || v instanceof long[] || v instanceof double[] || v instanceof boolean[]) {
            w.beginArray();
            for (Object item : boxed(v)) writeValue(w, item);
            w.endArray();
            return;
        }
        throw new IllegalArgumentException("Cannot serialize to JSON: " + v.getClass().getName());
    }

    /** The primitive array kinds this serializer accepts, boxed — named
     * one by one; no reflective array access (the architecture bans
     * java.lang.reflect in the product). */
    private static List<Object> boxed(Object primitiveArray) {
        List<Object> out = new ArrayList<>();
        switch (primitiveArray) {
            case int[] a -> { for (int x : a) out.add(x); }
            case long[] a -> { for (long x : a) out.add(x); }
            case double[] a -> { for (double x : a) out.add(x); }
            case boolean[] a -> { for (boolean x : a) out.add(x); }
            default -> throw new IllegalArgumentException(
                    "Cannot serialize to JSON: " + primitiveArray.getClass().getName());
        }
        return out;
    }

    private static void writeNode(Writer w, Node n) {
        switch (n) {
            case Obj o -> {
                w.beginObject();
                for (Map.Entry<String, Node> e : o.fields().entrySet()) {
                    w.name(e.getKey());
                    writeNode(w, e.getValue());
                }
                w.endObject();
            }
            case Arr a -> {
                w.beginArray();
                for (Node item : a.items()) writeNode(w, item);
                w.endArray();
            }
            case Str s -> w.writeString(s.value());
            case Num num -> {
                if (num.isInteger()) w.writeLong(num.longValue());
                else if (num.token() != null) {
                    w.writeToken(num.token());   // as it was read: a JSON number lexeme, byte for byte
                } else if (num.decimalValue() != null) {
                    w.writeDecimal(num.decimalValue());
                } else {
                    w.writeDouble(num.doubleValue());
                }
            }
            case Bool b -> w.writeBool(b.value());
            case Null ignored -> w.writeNull();
        }
    }

    // ==================== Writer factories ====================

    /** New pretty-print writer backed by a StringBuilder; call {@link Writer#toString()} for the result. */
    public static Writer writer() { return new Writer(new StringBuilder(256), true); }

    /** New pretty-print writer streaming into the given Appendable. */
    public static Writer writer(Appendable out) {
        Objects.requireNonNull(out);
        return new Writer(out, true);
    }

    /** New compact (no whitespace) writer backed by a StringBuilder. */
    public static Writer compactWriter() { return new Writer(new StringBuilder(256), false); }

    /** New compact writer streaming into the given Appendable. */
    public static Writer compactWriter(Appendable out) {
        Objects.requireNonNull(out);
        return new Writer(out, false);
    }

    // ==================== Writer ====================

    /**
     * Streaming JSON writer. Stateful — callers must balance begin/end calls.
     *
     * <p>Backed by any {@link Appendable}; IOExceptions are wrapped in
     * {@link UncheckedIOException}. A {@link StringBuilder}-backed variant is
     * exposed via {@link Json#writer()} / {@link Json#compactWriter()} and
     * supports {@link #toString()} to retrieve the final text.
     */
    public static final class Writer {
        private final Appendable out;
        private final boolean pretty;
        private final ArrayDeque<Frame> stack = new ArrayDeque<>();
        private boolean awaitingFieldValue = false;

        private enum Kind { OBJECT, ARRAY }

        private static final class Frame {
            final Kind kind;
            int count = 0;
            Frame(Kind k) { this.kind = k; }
        }

        private Writer(Appendable out, boolean pretty) {
            this.out = out;
            this.pretty = pretty;
        }

        public Writer beginObject() {
            preWrite();
            append('{');
            stack.push(new Frame(Kind.OBJECT));
            return this;
        }

        public Writer endObject() {
            Frame f = stack.pop();
            if (f.kind != Kind.OBJECT) throw new IllegalStateException("endObject without matching beginObject");
            if (f.count > 0 && pretty) {
                append('\n');
                indent();
            }
            append('}');
            return this;
        }

        public Writer beginArray() {
            preWrite();
            append('[');
            stack.push(new Frame(Kind.ARRAY));
            return this;
        }

        public Writer endArray() {
            Frame f = stack.pop();
            if (f.kind != Kind.ARRAY) throw new IllegalStateException("endArray without matching beginArray");
            if (f.count > 0 && pretty) {
                append('\n');
                indent();
            }
            append(']');
            return this;
        }

        /** Emits a field name followed by {@code : }; caller must emit the value next. */
        public Writer name(String n) {
            Frame f = stack.peek();
            if (f == null || f.kind != Kind.OBJECT) throw new IllegalStateException("name() only valid inside an object");
            if (f.count > 0) append(',');
            if (pretty) {
                append('\n');
                f.count++;
                indent();
            } else {
                f.count++;
            }
            append('"');
            escapeTo(out, n);
            append('"');
            append(':');
            if (pretty) append(' ');
            awaitingFieldValue = true;
            return this;
        }

        // --- convenience field emitters (object context only) ---

        public Writer field(String n, String value) {
            name(n);
            if (value == null) writeNull(); else writeString(value);
            return this;
        }

        public Writer field(String n, long value) { name(n); writeLong(value); return this; }
        public Writer field(String n, double value) { name(n); writeDouble(value); return this; }
        public Writer field(String n, boolean value) { name(n); writeBool(value); return this; }
        public Writer fieldNull(String n) { name(n); writeNull(); return this; }

        public Writer fieldStringArray(String n, Iterable<String> values) {
            name(n);
            beginArray();
            for (String v : values) writeString(v);
            endArray();
            return this;
        }

        // --- scalar value emitters ---

        public Writer writeString(String v) {
            preWrite();
            if (v == null) {
                append("null");
            } else {
                append('"');
                escapeTo(out, v);
                append('"');
            }
            return this;
        }

        public Writer writeLong(long v) { preWrite(); append(Long.toString(v)); return this; }

        /** F3.1a: the exact decimal token — BigDecimal.toString is a
         * valid JSON number (may carry an exponent), and NEVER rounds. */
        public Writer writeDecimal(java.math.BigDecimal v) {
            preWrite();
            append(v.toString());
            return this;
        }

        /** A number token already in JSON's number grammar (one this library parsed), written as is. */
        public Writer writeToken(String token) {
            preWrite();
            append(token);
            return this;
        }

        public Writer writeDouble(double v) {
            preWrite();
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                throw new IllegalArgumentException("JSON cannot represent NaN or Infinity");
            }
            if (v == Math.floor(v) && !Double.isInfinite(v) && Math.abs(v) < 1e19) {
                append(Long.toString((long) v));
            } else {
                append(Double.toString(v));
            }
            return this;
        }

        public Writer writeBool(boolean v) { preWrite(); append(v ? "true" : "false"); return this; }

        public Writer writeNull() { preWrite(); append("null"); return this; }

        /**
         * Returns the accumulated JSON text. Only supported when the Writer was constructed
         * with a {@link StringBuilder} backing (via {@link Json#writer()} or
         * {@link Json#compactWriter()}). For Appendable-backed writers, output goes
         * directly to the target; {@link #toString()} throws.
         */
        @Override
        public String toString() {
            if (!stack.isEmpty()) throw new IllegalStateException("JSON writer has unclosed containers: " + stack.size());
            if (out instanceof StringBuilder sb) return sb.toString();
            throw new IllegalStateException("toString() only supported for StringBuilder-backed Writers");
        }

        // --- internal ---

        private void preWrite() {
            if (awaitingFieldValue) { awaitingFieldValue = false; return; }
            Frame f = stack.peek();
            if (f == null) return; // root scalar
            if (f.kind == Kind.ARRAY) {
                if (f.count > 0) append(',');
                if (pretty) {
                    append('\n');
                    f.count++;
                    indent();
                } else {
                    f.count++;
                }
            }
            // OBJECT values without a name() call are caught by name() itself.
        }

        private void indent() {
            for (int i = 0; i < stack.size(); i++) append("  ");
        }

        private void append(char c) {
            try {
                out.append(c);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void append(CharSequence s) {
            try {
                out.append(s);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    // ==================== Escape primitives (public) ====================

    /**
     * Escape a string for use as a JSON string value (between the surrounding quotes).
     * Escapes control characters (0x00-0x1F), quotes, and backslashes per RFC 8259.
     * Does NOT include the surrounding double-quotes.
     *
     * <p>This is the <b>single source of truth</b> for JSON string escaping across the
     * legend-lite codebase. Other implementations are being migrated away.
     */
    public static String escape(@com.legend.base.Nullable String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        escapeTo(out, s);
        return out.toString();
    }

    /** Streaming escape — emits escaped characters directly to an
     *  Appendable, with lowercase hex (the server and result writers'
     *  spelling). */
    public static void escapeTo(Appendable out, String s) {
        if (s == null) return;
        try {
            escapeTo(out, s, false);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** THE JSON string-escape WRITE table (F3.1c) — RFC-8259, matching
     *  Jackson's default output: quote/backslash and the named controls
     *  ({@code \b \f \n \r \t}), every other control as {@code \-uXXXX}.
     *  The ONE knob is hex case: Jackson writes UPPERCASE hex, and the
     *  protocol emitter's byte-parity goldens pin that; the server and
     *  result writers historically emit lowercase. Before F3.1c this
     *  table was spelled three times, differing ONLY in hex case; it lived
     *  in protocol.Escapes until 2026-09-26, when JSON's own module took it. */
    public static void escapeTo(Appendable out, String s, boolean upperHex) throws IOException {
        // the run that needs no escape (most of every text: no quote, backslash or control) appended whole, not a
        // character at a time (the payoff measurement, 2026-11-01: a tenth of the JSON writer's time)
        int plain = 0;
        while (plain < s.length()) {
            char c = s.charAt(plain);
            if (c < 0x20 || c == '"' || c == '\\') {
                break;
            }
            plain++;
        }
        out.append(s, 0, plain);
        for (int i = plain; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        String hex = Integer.toHexString(c);
                        out.append("\\u");
                        for (int p = hex.length(); p < 4; p++) {
                            out.append('0');
                        }
                        out.append(upperHex ? hex.toUpperCase(java.util.Locale.ROOT) : hex);
                    } else {
                        out.append(c);
                    }
                }
            }
        }
    }

    /** Reverse of {@link #escape} — decodes escape sequences in a JSON-string payload. */
    public static @com.legend.base.Nullable String unescape(@com.legend.base.Nullable String s) {
        if (s == null) return null;
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c != '\\') { out.append(c); continue; }
            if (i >= s.length()) throw new IllegalArgumentException("Bad escape at end of string");
            char e = s.charAt(i++);
            switch (e) {
                case '"'  -> out.append('"');
                case '\\' -> out.append('\\');
                case '/'  -> out.append('/');
                case 'n'  -> out.append('\n');
                case 'r'  -> out.append('\r');
                case 't'  -> out.append('\t');
                case 'b'  -> out.append('\b');
                case 'f'  -> out.append('\f');
                case 'u'  -> {
                    if (i + 4 > s.length()) throw new IllegalArgumentException("Bad unicode escape");
                    out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                    i += 4;
                }
                default -> throw new IllegalArgumentException("Invalid escape: \\" + e);
            }
        }
        return out.toString();
    }

    // ==================== Parser ====================

    /** Parse a JSON string. Equivalent to {@code parse(text, Config.DEFAULT)}. */
    public static Node parse(String text) { return parse(text, Config.DEFAULT); }

    /** Parse a JSON string with custom config. */
    public static Node parse(String text, Config config) {
        Parser p = new Parser(text, config);
        p.skipWs();
        Node n = p.parseValue();
        p.skipWs();
        if (p.pos < p.src.length()) {
            throw p.error("Unexpected trailing content");
        }
        return n;
    }

    /** Parse from a Reader (slurps to String; streaming parse is not yet supported). */
    public static Node parse(Reader reader) { return parse(slurp(reader), Config.DEFAULT); }

    /** Parse from a Reader with custom config. */
    public static Node parse(Reader reader, Config config) { return parse(slurp(reader), config); }

    /** Parse and require top-level object. */
    public static Obj parseObject(String text) {
        Node n = parse(text);
        if (!(n instanceof Obj o)) {
            throw new IllegalArgumentException("Expected top-level JSON object, got " + n.getClass().getSimpleName());
        }
        return o;
    }

    /** Parse from a Reader and require top-level object. */
    public static Obj parseObject(Reader reader) {
        Node n = parse(reader);
        if (!(n instanceof Obj o)) {
            throw new IllegalArgumentException("Expected top-level JSON object, got " + n.getClass().getSimpleName());
        }
        return o;
    }

    private static String slurp(Reader reader) {
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[4096];
        try {
            int n;
            while ((n = reader.read(buf)) >= 0) sb.append(buf, 0, n);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return sb.toString();
    }

    // ==================== A document already compact ====================

    /**
     * Whether a JSON document held as UTF-8 bytes is exactly what {@link #toCompact} writes of the document
     * {@link #parse} reads from it, so that reading and writing it would change no byte: no white space, each
     * string escape the writer's own, no {@code -0}, no object that names a member twice (its last value would be
     * written at its first place), no deeper than {@link #DEFAULT_MAX_DEPTH}. A TRUE IS NEVER WRONG. A false may be:
     * a whole number of eighteen digits or more, a number whose exponent is written in ten digits or more (or
     * whose fraction in more than {@value #MOST_FRACTION_DIGITS}), an object of more than {@value #MOST_MEMBERS}
     * members and two member names of one hash are answered false unread; and false is the answer for bytes
     * {@code parse} refuses, a number whose exponent the reader's exact decimal does not hold among them
     * ({@code 1e99999999999}). The caller then reads the document and writes it, or is refused, as it would have
     * been.
     *
     * <p>For a reader that holds a database's JSON text as bytes and hands a compact document on unread (the serving
     * path's phase 7, 2026-12-15: a Variant cell was a string made, a tree parsed and a string written, each cell).
     * One check reads many documents and is one thread's: it keeps the open objects' member names between calls,
     * so a document allocates nothing.
     */
    public static final class CompactCheck {
        /** The most members of one object whose names are compared for one written twice. */
        public static final int MOST_MEMBERS = 256;
        /** The most digits of an exponent that is read: the reader's exact decimal ({@code java.math.BigDecimal})
         *  refuses an exponent that takes its scale, the fraction's digits less the exponent, out of an
         *  {@code int}, and nine digits under a fraction of at most {@link #MOST_FRACTION_DIGITS} never do. */
        static final int MOST_EXPONENT_DIGITS = 9;
        /** The most digits of a fraction that is read beside an exponent ({@link #MOST_EXPONENT_DIGITS}). */
        public static final int MOST_FRACTION_DIGITS = 1_000_000_000;

        private byte[] s = new byte[0];
        private int at;
        private int end;
        /** The hashes of the member names of the objects open at {@code at}, an object's after its parent's. */
        private long[] names = new long[64];
        private int held;
        /** The hash of the string {@link #string} last read. */
        private long hash;

        /** Whether bytes {@code [from, to)} of {@code utf8} are such a document. */
        public boolean compact(byte[] utf8, int from, int to) {
            s = utf8;
            at = from;
            end = to;
            held = 0;
            return value(0) && at == end;
        }

        private boolean value(int depth) {
            if (at >= end) {
                return false;
            }
            return switch (s[at]) {
                case '{' -> object(depth + 1);
                case '[' -> array(depth + 1);
                case '"' -> {
                    at++;
                    yield string();
                }
                case 't' -> literal('r', 'u', 'e');
                case 'n' -> literal('u', 'l', 'l');
                case 'f' -> at + 5 <= end && s[at + 1] == 'a' && s[at + 2] == 'l' && s[at + 3] == 's'
                        && s[at + 4] == 'e' && step(5);
                default -> number();
            };
        }

        private boolean step(int bytes) {
            at += bytes;
            return true;
        }

        private boolean literal(char second, char third, char fourth) {
            return at + 4 <= end && s[at + 1] == second && s[at + 2] == third && s[at + 3] == fourth && step(4);
        }

        private boolean object(int depth) {
            if (depth > DEFAULT_MAX_DEPTH) {
                return false;
            }
            at++;
            if (at < end && s[at] == '}') {
                at++;
                return true;
            }
            int first = held;
            while (true) {
                if (at >= end || s[at] != '"') {
                    return false;
                }
                at++;
                if (!string()) {
                    return false;
                }
                long name = hash;
                for (int i = first; i < held; i++) {
                    if (names[i] == name) {
                        return false;
                    }
                }
                if (held - first == MOST_MEMBERS) {
                    return false;
                }
                if (held == names.length) {
                    names = java.util.Arrays.copyOf(names, held << 1);
                }
                names[held++] = name;
                if (at >= end || s[at] != ':') {
                    return false;
                }
                at++;
                if (!value(depth) || at >= end) {
                    return false;
                }
                byte b = s[at++];
                if (b == '}') {
                    held = first;
                    return true;
                }
                if (b != ',') {
                    return false;
                }
            }
        }

        private boolean array(int depth) {
            if (depth > DEFAULT_MAX_DEPTH) {
                return false;
            }
            at++;
            if (at < end && s[at] == ']') {
                at++;
                return true;
            }
            while (true) {
                if (!value(depth) || at >= end) {
                    return false;
                }
                byte b = s[at++];
                if (b == ']') {
                    return true;
                }
                if (b != ',') {
                    return false;
                }
            }
        }

        /** A string from after its opening quote to after its closing one, each character written as
         *  {@link #escapeTo} writes it: {@link #hash} is then its bytes' (two strings are one where their bytes
         *  are, each character having one spelling). */
        private boolean string() {
            long h = 0xcbf29ce484222325L;
            while (at < end) {
                byte b = s[at++];
                if (b == '"') {
                    hash = h;
                    return true;
                }
                if (b == '\\') {
                    if (at >= end) {
                        return false;
                    }
                    byte e = s[at++];
                    h = (h ^ '\\') * 0x100000001b3L;
                    switch (e) {
                        case '"', '\\', 'n', 'r', 't', 'b', 'f' -> h = (h ^ e) * 0x100000001b3L;
                        case 'u' -> {
                            // the writer's own: a control it has no letter for, as a backslash, u, 00 and two lowercase digits
                            if (end - at < 4 || s[at] != '0' || s[at + 1] != '0') {
                                return false;
                            }
                            byte high = s[at + 2];
                            byte low = s[at + 3];
                            boolean digit = low >= '0' && low <= '9';
                            if (high != '0' && high != '1' || !digit && (low < 'a' || low > 'f')) {
                                return false;
                            }
                            if (high == '0' && (low == '8' || low == '9' || low == 'a' || low == 'c' || low == 'd')) {
                                return false;   // \b, \t, \n, \f and \r are written by their letters
                            }
                            h = (((h ^ 'u') * 0x100000001b3L ^ high) * 0x100000001b3L ^ low) * 0x100000001b3L;
                            at += 4;
                        }
                        default -> {
                            return false;   // \/ is written /, and parse refuses any other
                        }
                    }
                } else if (b >= 0x20) {
                    h = (h ^ b) * 0x100000001b3L;
                } else if (b >= 0) {
                    return false;   // a control character: parse refuses it bare
                } else {
                    // a character past ASCII: well-formed UTF-8 is read and written as the same bytes
                    int more = wellFormed(b);
                    if (more == 0) {
                        return false;
                    }
                    h = (h ^ b) * 0x100000001b3L;
                    for (int i = 0; i < more; i++) {
                        h = (h ^ s[at++]) * 0x100000001b3L;
                    }
                }
            }
            return false;
        }

        /** How many bytes follow lead byte {@code b} of a well-formed UTF-8 character at {@code at - 1} (Unicode's
         *  table 3-7: no overlong form, no surrogate, nothing past U+10FFFF), 0 where it is none. */
        private int wellFormed(byte b) {
            int lead = b & 0xFF;
            int more = lead >= 0xC2 && lead <= 0xDF ? 1 : lead >= 0xE0 && lead <= 0xEF ? 2
                    : lead >= 0xF0 && lead <= 0xF4 ? 3 : 0;
            if (more == 0 || end - at < more) {
                return 0;
            }
            int second = s[at] & 0xFF;
            int low = lead == 0xE0 ? 0xA0 : lead == 0xF0 ? 0x90 : 0x80;
            int high = lead == 0xED ? 0x9F : lead == 0xF4 ? 0x8F : 0xBF;
            if (second < low || second > high) {
                return 0;
            }
            for (int i = 1; i < more; i++) {
                if ((s[at + i] & 0xC0) != 0x80) {
                    return 0;
                }
            }
            return more;
        }

        /** A number in JSON's grammar that the reader reads and the writer writes as it stands: one with a fraction
         *  or an exponent (its token is kept) whose exponent the reader's exact decimal holds
         *  ({@link #MOST_EXPONENT_DIGITS}: the reader refuses {@code 1e99999999999}, so it is no compact document),
         *  and a whole one of at most seventeen digits other than {@code -0}. */
        private boolean number() {
            int start = at;
            boolean negative = s[at] == '-';
            if (negative) {
                at++;
            }
            if (at >= end) {
                return false;
            }
            if (s[at] == '0') {
                at++;
            } else if (s[at] >= '1' && s[at] <= '9') {
                at = digits(at + 1);
            } else {
                return false;
            }
            boolean whole = true;
            int fraction = 0;
            if (at < end && s[at] == '.') {
                whole = false;
                int after = digits(at + 1);
                if (after == at + 1) {
                    return false;
                }
                fraction = after - (at + 1);
                at = after;
            }
            if (at < end && (s[at] == 'e' || s[at] == 'E')) {
                whole = false;
                at++;
                if (at < end && (s[at] == '+' || s[at] == '-')) {
                    at++;
                }
                int after = digits(at);
                if (after == at || after - at > MOST_EXPONENT_DIGITS || fraction > MOST_FRACTION_DIGITS) {
                    return false;
                }
                at = after;
            }
            if (whole) {
                int digits = at - start - (negative ? 1 : 0);
                return digits < 18 && !(negative && digits == 1 && s[start + 1] == '0');
            }
            return true;
        }

        /** The place after the digits at {@code from}. */
        private int digits(int from) {
            int i = from;
            while (i < end && s[i] >= '0' && s[i] <= '9') {
                i++;
            }
            return i;
        }
    }

    /**
     * The strict parser. Takes a string with no escape as one {@code substring} of the text, never a character at a
     * time through a builder (TeaVM's builder appends a character through a general insert); reads a short string
     * repeated through the document (a model's keys, its {@code _type}s, its types' and stores' names) as one
     * {@code String}, its hash computed once, and as a value as one {@link Str} (a node is a value, and nothing asks
     * which node: {@code true} and {@code false} are one node each, as {@code null} was); and builds each array and
     * object at its close at its exact size (an empty array, most of a model's, holds no list of its own). Every
     * answer and every refusal, its message and its position, is the character-at-a-time reader's (2026-12-15: a
     * 9.5 MB model's JSON parsed in about half the time in the browser's module; the measurements in
     * {@code docs/records/pmcd-json-speed-2026-12-15/}).
     */
    static final class Parser {
        /** The most places of the table a string is looked for in, or placed in: strings that share a hash fill one
         *  run of places, and a document can spell as many as it likes. */
        private static final int PROBES = 64;
        /** The longest string the table holds: a repeated string is a name, a key or a kind. */
        private static final int SHORT = 64;

        final String src;
        private final int end;
        final Config config;
        int pos;
        int depth = 0;
        /** the short strings read so far, by their characters' hash (open addressing, at most half full) */
        private String[] strings = new String[64];
        /** each kept string's node as a value, made the first time it is one (beside it, at its place) */
        private Str[] nodes = new Str[64];
        private int stringCount;
        /** where the string {@link #parseString} last answered is kept, -1 when it is not */
        private int lastSlot = -1;
        /** a document's true and false: values, shared like its strings' nodes */
        private static final Bool TRUE = new Bool(true);
        private static final Bool FALSE = new Bool(false);
        /** the open containers' items read so far (an object's as key, value pairs), a container's above its
         *  parent's: each container built at its close at its exact size, never grown */
        private Object[] stack = new Object[64];
        private int top;

        Parser(String src, Config config) {
            this.src = src;
            this.end = src.length();
            this.config = config;
            this.pos = 0;
        }

        Node parseValue() {
            skipWs();
            if (pos >= end) throw error("Unexpected end of input");
            char c = src.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> strNode(parseString());
                case 't', 'f' -> parseBool();
                case 'n' -> parseNull();
                default -> parseNumber();
            };
        }

        Obj parseObject() {
            expect('{');
            enterContainer();
            skipWs();
            if (peek() == '}') { pos++; leaveContainer(); return new Obj(new Parsed(0)); }
            int base = top;
            while (true) {
                skipWs();
                String key = parseString();
                skipWs();
                expect(':');
                push(key);
                push(parseValue());
                skipWs();
                char c = next();
                if (c == ',') continue;
                if (c == '}') {
                    leaveContainer();
                    // put in the order read: a repeated key keeps its first place and its last value, as before
                    Parsed fields = new Parsed((top - base) / 2);
                    for (int i = base; i < top; i += 2) {
                        fields.put((String) stack[i], (Node) stack[i + 1]);
                    }
                    pop(base);
                    return new Obj(fields);
                }
                throw error("Expected ',' or '}' in object");
            }
        }

        Arr parseArray() {
            expect('[');
            enterContainer();
            skipWs();
            if (peek() == ']') { pos++; leaveContainer(); return new Arr(List.of()); }
            int base = top;
            while (true) {
                push(parseValue());
                skipWs();
                char c = next();
                if (c == ',') continue;
                if (c == ']') {
                    leaveContainer();
                    List<Node> items = items(base);
                    pop(base);
                    return new Arr(items);
                }
                throw error("Expected ',' or ']' in array");
            }
        }

        private void push(Object item) {
            if (top == stack.length) {
                stack = java.util.Arrays.copyOf(stack, top * 2);
            }
            stack[top++] = item;
        }

        /** The stack back to {@code base}, its slots cleared (a parsed node held by the parser no longer). */
        private void pop(int base) {
            java.util.Arrays.fill(stack, base, top, null);
            top = base;
        }

        /** The items from {@code base} to the top, as the immutable list an {@link Arr} holds: up to three with no
         *  array at all, more as one array of their number. */
        private List<Node> items(int base) {
            return switch (top - base) {
                case 1 -> List.of((Node) stack[base]);
                case 2 -> List.of((Node) stack[base], (Node) stack[base + 1]);
                case 3 -> List.of((Node) stack[base], (Node) stack[base + 1], (Node) stack[base + 2]);
                default -> {
                    Node[] items = new Node[top - base];
                    System.arraycopy(stack, base, items, 0, items.length);
                    yield List.of(items);
                }
            };
        }

        void enterContainer() {
            depth++;
            if (depth > config.maxDepth()) {
                throw error("Nesting depth exceeds limit of " + config.maxDepth());
            }
        }

        void leaveContainer() { depth--; }

        /**
         * A string (an object's key, or a value): its characters up to the closing quote taken at once when none is an
         * escape, and a short one the one {@code String} of those characters this document has read before, else a new
         * one, kept for the next time ({@link #canonical}).
         */
        String parseString() {
            expect('"');
            int start = pos;
            int h = 0;
            while (pos < end) {
                char c = src.charAt(pos);
                if (c == '"') {
                    int len = pos - start;
                    String s;
                    if (len <= SHORT) {
                        s = canonical(start, len, h);
                    } else {
                        s = src.substring(start, start + len);
                        lastSlot = -1;
                    }
                    pos++;
                    return s;
                }
                if (c == '\\' || c < 0x20) {
                    break;
                }
                // String.hashCode's own sum, so a kept string's cached hash is compared, never recomputed
                h = 31 * h + c;
                pos++;
            }
            lastSlot = -1;
            return finishString(start);
        }

        /** {@code s}, the string just read, as a value: a kept string's one node, made the first time (a node is a
         *  value: its string is all it holds), else a new one. */
        private Str strNode(String s) {
            int slot = lastSlot;
            if (slot < 0 || strings[slot] != s) {
                return new Str(s);
            }
            Str node = nodes[slot];
            if (node == null) {
                node = new Str(s);
                nodes[slot] = node;
            }
            return node;
        }

        /**
         * The string of the {@code len} characters at {@code start}, whose {@code String.hashCode} is {@code h}: the
         * one read before, else a new one, kept. A model's JSON repeats a few names thousands of times (its keys, its
         * {@code _type}s, its types and stores: in a 9.5 MB model, 436 thousand keys spelling 108 names and 241
         * thousand string values spelling 17 thousand), and each was a {@code String} and an array of its own.
         */
        private String canonical(int start, int len, int h) {
            String[] table = strings;
            int mask = table.length - 1;
            int i = slot(h, mask);
            for (int probes = 0; probes < PROBES; probes++) {
                String k = table[i];
                if (k == null) {
                    String string = src.substring(start, start + len);
                    if (stringCount < config.names()) {
                        table[i] = string;
                        lastSlot = i;
                        if (++stringCount * 2 > table.length) {
                            grow();
                        }
                    } else {
                        lastSlot = -1;
                    }
                    return string;
                }
                if (k.length() == len && k.hashCode() == h && sameChars(k, start, len)) {
                    lastSlot = i;
                    return k;
                }
                i = (i + 1) & mask;
            }
            // no place within the probes a lookup makes (strings that share a hash fill one run of the table): read
            // new and not kept, so a string costs a bounded number of comparisons whatever the document spells
            lastSlot = -1;
            return src.substring(start, start + len);
        }

        /** Where a string of hash {@code h} is first looked for in a table of {@code mask + 1} places: the hash
         *  multiplied through, its high bits taken, so that names whose hashes run in sequence ({@code COL_1},
         *  {@code COL_2}, ...) are spread over the table and do not fill one run of it. */
        private static int slot(int h, int mask) {
            return (h * 0x9E3779B9) >>> Integer.numberOfLeadingZeros(mask);
        }

        private boolean sameChars(String k, int start, int len) {
            for (int j = 0; j < len; j++) {
                if (k.charAt(j) != src.charAt(start + j)) {
                    return false;
                }
            }
            return true;
        }

        /** The table at twice its size, each string placed again with its node ({@link #lastSlot} following its
         *  string). */
        private void grow() {
            String[] old = strings;
            Str[] oldNodes = nodes;
            String[] table = new String[old.length * 2];
            Str[] tableNodes = new Str[table.length];
            int mask = table.length - 1;
            int last = lastSlot;
            for (int j = 0; j < old.length; j++) {
                String k = old[j];
                if (k != null) {
                    int h = k.hashCode();
                    int i = slot(h, mask);
                    int probes = 0;
                    while (table[i] != null && ++probes < PROBES) {
                        i = (i + 1) & mask;
                    }
                    if (table[i] != null) {
                        // no place within a lookup's probes in the new table: kept no longer (read new the next time)
                        stringCount--;
                        if (j == last) {
                            lastSlot = -1;
                        }
                        continue;
                    }
                    table[i] = k;
                    tableNodes[i] = oldNodes[j];
                    if (j == last) {
                        lastSlot = i;
                    }
                }
            }
            strings = table;
            nodes = tableNodes;
        }

        /**
         * The rest of a string whose characters from {@code start} to {@code pos} are plain: from {@code pos}, escapes
         * decoded, a control character or the text's end refused, each at its place. The closing quote is found
         * first, then the characters between escapes are copied a run at a time into an array of the string's size.
         */
        private String finishString(int start) {
            int firstEscape = pos;
            int escaped = 0;
            boolean closed = false;
            while (pos < end) {
                char c = src.charAt(pos++);
                if (c == '"') {
                    closed = true;
                    break;
                }
                if (c == '\\') {
                    if (pos >= end) throw error("Bad escape at end of string");
                    char e = src.charAt(pos++);
                    switch (e) {
                        case '"', '\\', '/', 'n', 'r', 't', 'b', 'f' -> escaped++;
                        case 'u' -> {
                            if (pos + 4 > end) throw error("Bad unicode escape");
                            Integer.parseInt(src.substring(pos, pos + 4), 16);
                            pos += 4;
                            escaped += 5;
                        }
                        default -> throw error("Invalid escape: \\" + e);
                    }
                } else if (c < 0x20) {
                    throw error("Unescaped control character in string: 0x" + Integer.toHexString(c));
                }
            }
            if (!closed) {
                throw error("Unterminated string");
            }
            int close = pos - 1;
            char[] out = new char[close - start - escaped];
            src.getChars(start, firstEscape, out, 0);
            int n = firstEscape - start;
            int at = firstEscape;
            while (at < close) {
                // every character from here to the quote was checked above: a backslash starts a whole escape
                int e = at + 1;
                switch (src.charAt(e)) {
                    case '"'  -> out[n++] = '"';
                    case '\\' -> out[n++] = '\\';
                    case '/'  -> out[n++] = '/';
                    case 'n'  -> out[n++] = '\n';
                    case 'r'  -> out[n++] = '\r';
                    case 't'  -> out[n++] = '\t';
                    case 'b'  -> out[n++] = '\b';
                    case 'f'  -> out[n++] = '\f';
                    default -> {
                        out[n++] = (char) Integer.parseInt(src.substring(e + 1, e + 5), 16);
                        e += 4;
                    }
                }
                at = e + 1;
                int next = src.indexOf('\\', at);
                if (next < 0 || next > close) {
                    next = close;
                }
                src.getChars(at, next, out, n);
                n += next - at;
                at = next;
            }
            return new String(out);
        }

        /** Past a string, checked as {@link #parseString} checks it (each refusal its message at its place), nothing
         *  kept ({@link JsonCursor#skip}). */
        void skipString() {
            expect('"');
            while (pos < end) {
                char c = src.charAt(pos++);
                if (c == '"') return;
                if (c == '\\') {
                    if (pos >= end) throw error("Bad escape at end of string");
                    char e = src.charAt(pos++);
                    switch (e) {
                        case '"', '\\', '/', 'n', 'r', 't', 'b', 'f' -> { }
                        case 'u' -> {
                            if (pos + 4 > end) throw error("Bad unicode escape");
                            Integer.parseInt(src.substring(pos, pos + 4), 16);
                            pos += 4;
                        }
                        default -> throw error("Invalid escape: \\" + e);
                    }
                } else if (c < 0x20) {
                    throw error("Unescaped control character in string: 0x" + Integer.toHexString(c));
                }
            }
            throw error("Unterminated string");
        }

        Bool parseBool() {
            if (src.startsWith("true", pos)) { pos += 4; return TRUE; }
            if (src.startsWith("false", pos)) { pos += 5; return FALSE; }
            throw error("Expected boolean literal");
        }

        Null parseNull() {
            if (src.startsWith("null", pos)) { pos += 4; return Null.INSTANCE; }
            throw error("Expected null literal");
        }

        /** {@link Character#isDigit}, an ASCII character answered without the Unicode table. */
        private static boolean digit(char c) {
            return c >= '0' && c <= '9' || c >= 0x80 && Character.isDigit(c);
        }

        Num parseNumber() {
            int start = pos;
            int kind = scanNumber();
            return numberOf(src, start, pos, (kind & FLOAT) != 0, (kind & ASCII) != 0);
        }

        /** {@link #scanNumber}'s answer: the number has a fraction or an exponent. */
        static final int FLOAT = 1;
        /** {@link #scanNumber}'s answer: every digit of the number is ASCII. */
        static final int ASCII = 2;
        /**
         * {@link #scanNumber}'s answer: {@link #numberOf} may refuse the number, which the grammar passed. It may
         * refuse a digit that is not ASCII ({@code Double.parseDouble} reads none), and an exponent of more than
         * {@link CompactCheck#MOST_EXPONENT_DIGITS} digits, or one beside a fraction of more than
         * {@link CompactCheck#MOST_FRACTION_DIGITS}: the exact decimal refuses an exponent or a scale out of an
         * {@code int} ({@code 1e99999999999}). It refuses no other number.
         */
        static final int UNSURE = 4;

        /**
         * The number at {@code pos}, checked against the grammar (each refusal its message at its place) and passed:
         * {@link #FLOAT}, {@link #ASCII} and {@link #UNSURE} as they hold of it. Its value is {@link #numberOf}'s, read
         * when it is asked for; a number {@link JsonCursor} passes is read only when it is {@link #UNSURE}, so that it
         * is refused as {@link Json#parse} refuses it (the second audit of PR #324, 2026-12-16: a skip passed
         * {@code 1e99999999999}, and lite's request check with it).
         */
        int scanNumber() {
            // RFC 8259 §6 grammar:
            //   number = [ "-" ] int [ frac ] [ exp ]
            //   int    = "0" / ( digit1-9 *DIGIT )             -- no leading zeros
            //   frac   = "." 1*DIGIT                            -- requires digits after "."
            //   exp    = ("e"|"E") [ "+"|"-" ] 1*DIGIT          -- requires digits after "e"
            if (peek() == '-') pos++;

            // Integer part: "0" or digit1-9 followed by any digits.
            if (pos >= end) throw error("Invalid number: expected digit");
            char first = src.charAt(pos);
            // whether every digit is ASCII (Character.isDigit takes other scripts' digits too, which Long.parseLong
            // reads): only then is a whole number's value summed here, and only then is a float sure to be read
            boolean ascii = true;
            if (first == '0') {
                pos++;
                // After leading zero, next character cannot be another digit.
                if (pos < end && digit(src.charAt(pos))) {
                    throw error("Leading zeros are not permitted in JSON numbers");
                }
            } else if (first >= '1' && first <= '9') {
                pos++;
                while (pos < end && digit(src.charAt(pos))) {
                    ascii &= src.charAt(pos) <= '9';
                    pos++;
                }
            } else {
                throw error("Invalid number: expected digit, got '" + first + "'");
            }

            boolean isFloat = false;
            boolean wide = false;
            int fraction = 0;

            // Optional fraction.
            if (pos < end && src.charAt(pos) == '.') {
                isFloat = true;
                pos++;
                if (pos >= end || !digit(src.charAt(pos))) {
                    throw error("Number fraction requires at least one digit after '.'");
                }
                int from = pos;
                while (pos < end && digit(src.charAt(pos))) {
                    ascii &= src.charAt(pos) <= '9';
                    pos++;
                }
                fraction = pos - from;
            }

            // Optional exponent.
            if (pos < end && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
                isFloat = true;
                pos++;
                if (pos < end && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
                if (pos >= end || !digit(src.charAt(pos))) {
                    throw error("Number exponent requires at least one digit");
                }
                int from = pos;
                while (pos < end && digit(src.charAt(pos))) {
                    ascii &= src.charAt(pos) <= '9';
                    pos++;
                }
                wide = pos - from > CompactCheck.MOST_EXPONENT_DIGITS || fraction > CompactCheck.MOST_FRACTION_DIGITS;
            }
            return (isFloat ? FLOAT : 0) | (ascii ? ASCII : 0) | (wide || !ascii ? UNSURE : 0);
        }

        /** The value of the number at {@code start} to {@code end}, which the grammar passed. */
        static Num numberOf(String src, int start, int pos, boolean isFloat, boolean ascii) {
            if (!isFloat && ascii && pos - start < 19) {
                // a whole number of at most 18 digits, summed as Long.parseLong reads it (no overflow, no substring)
                int i = start;
                boolean negative = src.charAt(i) == '-';
                if (negative) i++;
                long value = 0;
                for (; i < pos; i++) {
                    value = value * 10 + (src.charAt(i) - '0');
                }
                return Num.ofLong(negative ? -value : value);
            }
            String num = src.substring(start, pos);
            if (isFloat) {
                java.math.BigDecimal exact = new java.math.BigDecimal(num);
                // the double from the TOKEN: a BigDecimal has no negative zero, and "-0.0" is one (2026-10-29, the
                // Cypher parity lanes on the twin's reader: Neo4j's -0.0 read back as 0.0)
                return new Num(exact.longValue(), Double.parseDouble(num), false, exact, num);
            }
            // an integer past a long (DuckDB writes UINT64's max) is still a JSON number: kept exact
            if (num.length() >= 19) {
                java.math.BigInteger big = new java.math.BigInteger(num);
                if (big.bitLength() > 63) return Num.ofDecimal(new java.math.BigDecimal(big));
            }
            return Num.ofLong(Long.parseLong(num));
        }

        void expect(char c) {
            if (pos >= end || src.charAt(pos) != c) throw error("Expected '" + c + "'");
            pos++;
        }

        char next() {
            if (pos >= end) throw error("Unexpected end of input");
            return src.charAt(pos++);
        }

        char peek() {
            return pos < end ? src.charAt(pos) : '\0';
        }

        void skipWs() {
            while (pos < end) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        IllegalArgumentException error(String msg) {
            int line = 1, col = 1;
            for (int i = 0; i < pos && i < src.length(); i++) {
                if (src.charAt(i) == '\n') { line++; col = 1; } else col++;
            }
            return new IllegalArgumentException(msg + " at line " + line + " col " + col);
        }
    }
}
