// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * One protocol JSON object being READ (the model reader's cursor, {@link ModelReader}): every field
 * the reader takes is marked, and {@link #done} refuses the object when a field was left untaken --
 * naming it. A field the reader has no rule for is never dropped, and a value it cannot map is never
 * guessed: both are refused by name ({@link #refuse}). A field the emitter writes as a CONSTANT is
 * taken through {@link #constant}, which refuses any other value, because the record could not carry
 * it back to the wire.
 *
 * <p>Absent optional fields read as {@code null}; the caller maps them to the record's own absent
 * value. The reader is pure: no I/O, no regex.
 */
final class Wire {

    private final Json.Obj obj;
    /** Where the object is, as a refusal names it: given for an object read on its own; for a nested object, its
     *  parent's place and its key, written only when a refusal asks for it ({@link #where()}). */
    private final @com.legend.base.Nullable String where;
    private final @com.legend.base.Nullable Wire parent;
    private final @com.legend.base.Nullable String key;
    /** The keys taken, in the order taken, up to the first empty slot: a slot for each of the object's fields, as
     *  only a field is ever taken, and each once, so it never fills past them; an object of more than {@link #FEW}
     *  fields keeps a set instead. (Reading a model built a hash set per object, a measured share of reading a
     *  model's JSON in the browser's module, 2026-12-15.) */
    private final String[] taken;
    private final @com.legend.base.Nullable Set<String> takenSet;

    private static final String[] NONE = new String[0];
    private static final int FEW = 16;

    private Wire(Json.Obj obj, @com.legend.base.Nullable String where, @com.legend.base.Nullable Wire parent,
            @com.legend.base.Nullable String key) {
        this.obj = obj;
        this.where = where;
        this.parent = parent;
        this.key = key;
        int fields = obj.fields().size();
        if (fields > FEW) {
            this.taken = NONE;
            this.takenSet = new HashSet<>(fields * 4 / 3 + 1);
        } else {
            this.taken = fields == 0 ? NONE : new String[fields];
            this.takenSet = null;
        }
    }

    /** {@code node} as an object, refused when it is anything else. */
    static Wire of(Json.Node node, String where) {
        if (node instanceof Json.Obj o) {
            return new Wire(o, where, null, null);
        }
        throw refuse(where + " is not a JSON object: " + abbreviate(node));
    }

    /** {@code node}, this object's field {@code key}, as an object, refused when it is anything else -- {@link #of}
     *  at {@code where() + "." + key}, the place written only for a refusal. */
    private Wire child(Json.Node node, String key) {
        if (node instanceof Json.Obj o) {
            return new Wire(o, null, this, key);
        }
        throw refuse(where() + "." + key + " is not a JSON object: " + abbreviate(node));
    }

    /** The refusal every reader raises: a named reason, never a guess. */
    static IllegalArgumentException refuse(String why) {
        return new IllegalArgumentException("protocol JSON: " + why);
    }

    Json.Obj json() {
        return obj;
    }

    String where() {
        String w = where;
        return w != null ? w : java.util.Objects.requireNonNull(parent).where() + "." + key;
    }

    /** Marks {@code key}, one of the object's fields, taken; whether it was not taken before. */
    private boolean mark(String key) {
        Set<String> set = takenSet;
        if (set != null) {
            return set.add(key);
        }
        String[] t = taken;
        for (int i = 0; i < t.length; i++) {
            String k = t[i];
            if (k == null) {
                t[i] = key;
                return true;
            }
            if (k.equals(key)) {
                return false;
            }
        }
        // a slot for each field, each field marked once: full, every field is in a slot, and this key matched one
        throw new IllegalStateException("protocol JSON: " + where() + " marked '" + key + "', which it does not hold");
    }

    private boolean isTaken(String key) {
        Set<String> set = takenSet;
        if (set != null) {
            return set.contains(key);
        }
        for (String k : taken) {
            if (k == null) {
                return false;
            }
            if (k.equals(key)) {
                return true;
            }
        }
        return false;
    }

    private int takenSize() {
        Set<String> set = takenSet;
        if (set != null) {
            return set.size();
        }
        int n = 0;
        while (n < taken.length && taken[n] != null) {
            n++;
        }
        return n;
    }

    boolean has(String key) {
        return obj.fields().containsKey(key);
    }

    /**
     * The fields not yet taken, as an object, every one of them taken now: for a rule that reads the rest of
     * this object as another shape (an older spelling read through today's rule, which then refuses what it
     * does not take).
     */
    Json.Obj rest() {
        java.util.LinkedHashMap<String, Json.Node> out = new java.util.LinkedHashMap<>();
        obj.fields().forEach((k, v) -> {
            if (mark(k)) {
                out.put(k, v);
            }
        });
        return new Json.Obj(out);
    }

    /** The object's {@code _type}, taken; {@code null} when it has none. */
    @com.legend.base.Nullable String type() {
        return optStr("_type");
    }

    /** A required field, taken. */
    Json.Node take(String key) {
        Json.Node n = obj.fields().get(key);
        if (n == null) {
            throw refuse(where() + " has no '" + key + "'");
        }
        mark(key);
        return n;
    }

    /** An optional field, taken; {@code null} when absent (a JSON {@code null} is returned as itself). */
    @com.legend.base.Nullable Json.Node opt(String key) {
        Json.Node n = obj.fields().get(key);
        if (n != null) {
            mark(key);
        }
        return n;
    }

    String str(String key) {
        return asStr(take(key), key);
    }

    @com.legend.base.Nullable String optStr(String key) {
        Json.Node n = opt(key);
        return n == null ? null : asStr(n, key);
    }

    boolean bool(String key) {
        return asBool(take(key), key);
    }

    @com.legend.base.Nullable Boolean optBool(String key) {
        Json.Node n = opt(key);
        return n == null ? null : asBool(n, key);
    }

    long lng(String key) {
        return asLong(take(key), key);
    }

    @com.legend.base.Nullable Long optLong(String key) {
        Json.Node n = opt(key);
        return n == null ? null : asLong(n, key);
    }

    int integer(String key) {
        return Math.toIntExact(lng(key));
    }

    @com.legend.base.Nullable Integer optInt(String key) {
        Long v = optLong(key);
        return v == null ? null : Integer.valueOf(Math.toIntExact(v));
    }

    /** A number's exact value, as written (a decimal keeps its digits). */
    BigDecimal decimal(String key) {
        Json.Node v = take(key);
        return v instanceof Json.Num ? exact(v, "") : exact(v, where() + "." + key);
    }

    /** A number a record holds as a {@code double} (its sign kept, {@code -0.0} included). */
    double dbl(String key) {
        Json.Node v = take(key);
        return v instanceof Json.Num ? asDouble(v, "") : asDouble(v, where() + "." + key);
    }

    static double asDouble(Json.Node v, String what) {
        if (v instanceof Json.Num n) {
            // the token, not the BigDecimal: a decimal has no negative zero
            return n.token() != null ? Double.parseDouble(n.token()) : n.doubleValue();
        }
        throw refuse(what + " is not a number: " + abbreviate(v));
    }

    List<Json.Node> arr(String key) {
        return asArr(take(key), key);
    }

    @com.legend.base.Nullable List<Json.Node> optArr(String key) {
        Json.Node n = opt(key);
        return n == null ? null : asArr(n, key);
    }

    /** An optional array, read as empty when absent. */
    List<Json.Node> arrOrEmpty(String key) {
        List<Json.Node> a = optArr(key);
        return a == null ? List.of() : a;
    }

    List<String> strings(String key) {
        return strings(arr(key), key);
    }

    @com.legend.base.Nullable List<String> optStrings(String key) {
        List<Json.Node> a = optArr(key);
        return a == null ? null : strings(a, key);
    }

    private List<String> strings(List<Json.Node> a, String key) {
        List<String> out = new ArrayList<>(a.size());
        for (Json.Node n : a) {
            out.add(asStr(n, key + "[]"));
        }
        return out;
    }

    /** Each item of a required array, read by {@code read}. */
    <T> List<T> list(String key, Function<Json.Node, T> read) {
        List<Json.Node> a = arr(key);
        List<T> out = new ArrayList<>(a.size());
        for (Json.Node n : a) {
            out.add(read.apply(n));
        }
        return out;
    }

    /** Each item of an optional array; {@code null} when absent. */
    <T> @com.legend.base.Nullable List<T> optList(String key, Function<Json.Node, T> read) {
        List<Json.Node> a = optArr(key);
        if (a == null) {
            return null;
        }
        List<T> out = new ArrayList<>(a.size());
        for (Json.Node n : a) {
            out.add(read.apply(n));
        }
        return out;
    }

    /** Each item of an optional array, empty when absent. */
    <T> List<T> listOrEmpty(String key, Function<Json.Node, T> read) {
        List<T> l = optList(key, read);
        return l == null ? List.of() : l;
    }

    /** A nested object (the caller reads it and calls {@link #done}). */
    Wire obj(String key) {
        return child(take(key), key);
    }

    @com.legend.base.Nullable Wire optObj(String key) {
        Json.Node n = opt(key);
        return n == null ? null : child(n, key);
    }

    /** {@code sourceInformation}, or {@code null} when the JSON carries none. */
    @com.legend.base.Nullable SourceInfo span() {
        return span("sourceInformation");
    }

    /** A span-valued field, or {@code null} when absent -- or written as a JSON {@code null}, which the engine reads
     *  as none (older JSON writes it so). */
    @com.legend.base.Nullable SourceInfo span(String key) {
        Json.Node n = opt(key);
        return n == null || n instanceof Json.Null ? null : sourceInfo(child(n, key));
    }

    /** A field the emitter writes as a constant: taken, and refused when it holds anything else. */
    void constant(String key, String expected) {
        String v = str(key);
        if (!v.equals(expected)) {
            throw refuse(where() + "." + key + " is '" + v + "', the only readable value is '" + expected + "'");
        }
    }

    /** A boolean field the emitter writes as a constant. */
    void constant(String key, boolean expected) {
        if (bool(key) != expected) {
            throw refuse(where() + "." + key + " is " + !expected + ", the only readable value is " + expected);
        }
    }

    /** An array field the emitter always writes empty. */
    void emptyArray(String key) {
        if (!arr(key).isEmpty()) {
            throw refuse(where() + "." + key + " is not empty: no record carries it");
        }
    }

    /** An array field the emitter always writes empty, which older JSON may leave out (where the engine's class
     *  starts it empty). */
    void emptyOrAbsent(String key) {
        if (!arrOrEmpty(key).isEmpty()) {
            throw refuse(where() + "." + key + " is not empty: no record carries it");
        }
    }

    /** Every field taken, or the read is refused naming the first one left. */
    <T extends @com.legend.base.Nullable Object> T done(T result) {
        if (takenSize() != obj.fields().size()) {
            for (String k : obj.fields().keySet()) {
                if (!isTaken(k)) {
                    throw refuse(where() + " has a field no reader rule takes: '" + k + "'");
                }
            }
        }
        return result;
    }

    // ---------------------------------------------------------------------
    // Scalars
    // ---------------------------------------------------------------------

    String asStr(Json.Node n, String key) {
        if (n instanceof Json.Str s) {
            return s.value();
        }
        throw refuse(where() + "." + key + " is not a string: " + abbreviate(n));
    }

    private boolean asBool(Json.Node n, String key) {
        if (n instanceof Json.Bool b) {
            return b.value();
        }
        throw refuse(where() + "." + key + " is not a boolean: " + abbreviate(n));
    }

    private long asLong(Json.Node n, String key) {
        if (n instanceof Json.Num num && num.isInteger()) {
            return num.longValue();
        }
        throw refuse(where() + "." + key + " is not an integer: " + abbreviate(n));
    }

    private List<Json.Node> asArr(Json.Node n, String key) {
        if (n instanceof Json.Arr a) {
            return a.items();
        }
        throw refuse(where() + "." + key + " is not an array: " + abbreviate(n));
    }

    /** A number's exact value: the decimal token when the JSON parser kept one. */
    static BigDecimal exact(Json.Node v, String what) {
        if (!(v instanceof Json.Num n)) {
            throw refuse(what + " is not a number: " + abbreviate(v));
        }
        if (n.decimalValue() != null) {
            return n.decimalValue();
        }
        if (n.token() != null) {
            return new BigDecimal(n.token());
        }
        return n.isInteger() ? BigDecimal.valueOf(n.longValue())
                : BigDecimal.valueOf(n.doubleValue());
    }

    /** {@code {endColumn, endLine, sourceId, startColumn, startLine}}, every field required. */
    static SourceInfo sourceInfo(Json.Node node, String where) {
        return sourceInfo(of(node, where));
    }

    private static SourceInfo sourceInfo(Wire s) {
        SourceInfo out = new SourceInfo(s.str("sourceId"), s.integer("startLine"), s.integer("startColumn"),
                s.integer("endLine"), s.integer("endColumn"));
        return s.done(out);
    }

    static String abbreviate(@com.legend.base.Nullable Object n) {
        String s = n instanceof Json.Node node ? Json.toCompact(node) : String.valueOf(n);
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }

    /** The entries of a {@code _type}-dispatch table, looked up or refused by name. */
    static <V> V rule(Map<String, V> table, @com.legend.base.Nullable String type, String family) {
        V r = type == null ? null : table.get(type);
        if (r == null) {
            throw refuse("no reader rule for " + family + " _type '" + type + "' -- add the rule, do not drop it");
        }
        return r;
    }
}
