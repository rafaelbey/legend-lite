// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.json.JsonCursor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * One protocol JSON object being READ, front to back, through the text's cursor ({@link JsonCursor}): a rule takes its
 * fields in the order written ({@link #next}), each with a switch on its key, reads each value as the record's part
 * ({@link #str}, {@link #list}, {@link #obj}, ...) and builds its record when the object ends. A field no rule reads is
 * refused where it is written ({@link #unknown}); a field a rule needs and lacks, at its object's end ({@link #need}).
 * Nothing is dropped and nothing guessed: a value a record cannot carry is refused by name. A field the emitter writes
 * as a CONSTANT is read through {@link #constant}, which refuses any other value.
 *
 * <p>A refusal names the line and the column of what it refuses: of the value refused where a rule holds it, else of
 * the innermost object a rule was reading ({@link #read}). The object's {@code _type} is read first ({@link #type}):
 * Studio and legend-engine write it first; where it is written later, the cursor looks ahead for it and comes back.
 * (2026-12-16, {@code docs/designs/2026-12-16-pmcd-one-pass-reader.md}, amended: an index of the text was read before,
 * a field found among its object's and marked taken.)
 */
final class Fields {

    final JsonCursor c;
    /** Where the object is, as a refusal names it: given for an object read on its own; for a nested object, its
     *  parent's place and its key, written only when a refusal asks for it ({@link #where()}). */
    private final @com.legend.base.Nullable String name;
    private final @com.legend.base.Nullable Fields parent;
    private final @com.legend.base.Nullable String parentKey;
    /** the object's place in the text */
    final int start;
    /** the field being read */
    private @com.legend.base.Nullable String key;
    /** the {@code _type}, once asked ({@link #type}) */
    private @com.legend.base.Nullable String type;
    private boolean typed;
    /** A value specification read as one value ({@link #oneValue}): its {@code _type}, else null. */
    private @com.legend.base.Nullable String one;

    private Fields(JsonCursor c, @com.legend.base.Nullable String name, @com.legend.base.Nullable Fields parent,
            @com.legend.base.Nullable String parentKey, int start) {
        this.c = c;
        this.name = name;
        this.parent = parent;
        this.parentKey = parentKey;
        this.start = start;
    }

    /** The object that is the cursor's next value, opened, as {@code where}; refused when it is anything else. */
    static Fields open(JsonCursor c, String where) {
        int at = c.offset();
        if (c.kind() != JsonCursor.OBJECT) {
            throw refuseAt(where + " is not a JSON object: " + abbreviate(c), c, at);
        }
        c.enterObject();
        return new Fields(c, where, null, null, at);
    }

    String where() {
        String n = name;
        return n != null ? n : java.util.Objects.requireNonNull(parent).where() + "." + parentKey;
    }

    /** The field being read: its key. */
    String key() {
        return java.util.Objects.requireNonNull(key);
    }

    // ---------------------------------------------------------------------
    // The object's fields
    // ---------------------------------------------------------------------

    /** The next field's key, the cursor at its value, which the rule reads before it asks again; null at the
     *  object's end. A {@code _type} met once the object's is read ({@link #type}) is passed, and so is a one value's
     *  {@code multiplicity} ({@link #oneValue}). */
    @com.legend.base.Nullable String next() {
        for (;;) {
            String k = c.nextKey();
            key = k;
            if (k == null) {
                return null;
            }
            if (typed && k.equals("_type")) {
                sameType();
            } else if (one != null && k.equals("multiplicity")) {
                oneMultiplicity(one);
            } else {
                return k;
            }
        }
    }

    /**
     * This object is a value specification of {@code type} read as ONE value ({@code ProtocolReader.valueSpec}): a
     * {@code multiplicity} on it, which the engine's reader takes and never uses ({@code One}'s write-only field), is
     * taken in passing ({@link #next}), accepted when it is {@code [1]}, what the value already is, and refused
     * otherwise, never dropped.
     */
    void oneValue(String type) {
        one = type;
    }

    private void oneMultiplicity(String type) {
        Multiplicity m = ProtocolReader.multiplicity(c);
        if (!m.equals(ProtocolReader.ONE)) {
            throw refuse("a " + type + " with multiplicity " + m + ": the engine ignores it, and the value is one");
        }
    }

    /** The object's {@code _type}, read before its other fields (asked before the first {@link #next}); null when it
     *  has none. Written first, it is read in passing; written later, it is looked for, and passed when met. */
    @com.legend.base.Nullable String type() {
        if (typed) {
            return type;
        }
        typed = true;
        type = lookForType();
        return type;
    }

    private @com.legend.base.Nullable String lookForType() {
        long first = c.mark();
        String k = c.nextKey();
        if (k == null) {
            c.reset(first);
            return null;
        }
        if (k.equals("_type")) {
            key = k;
            return typeString();
        }
        for (c.skip(); (k = c.nextKey()) != null; c.skip()) {
            if (k.equals("_type")) {
                key = k;
                String type = typeString();
                c.reset(first);
                return type;
            }
        }
        c.reset(first);
        return null;
    }

    /** A {@code _type} met once the object's is read: passed when it is the same (legend-engine writes a graph fetch
     *  tree's twice, and the emitter as it does), refused when it is another, never one of two picked. */
    private void sameType() {
        int at = c.offset();
        String t = typeString();
        if (!t.equals(type)) {
            throw refuseAt(where() + " has two '_type's: '" + type + "' and '" + t + "'", c, at);
        }
    }

    private String typeString() {
        if (c.kind() != JsonCursor.STRING) {
            throw notA("a string");
        }
        return c.string();
    }

    // ---------------------------------------------------------------------
    // The field's value
    // ---------------------------------------------------------------------

    /** The cursor at the field's value, for a rule that reads a value (it reads exactly one). */
    JsonCursor value() {
        return c;
    }

    int kind() {
        return c.kind();
    }

    boolean isNull() {
        return c.kind() == JsonCursor.NULL;
    }

    String str() {
        if (c.kind() != JsonCursor.STRING) {
            throw notA("a string");
        }
        return c.string();
    }

    /** A string, or a JSON {@code null} read as {@code null}. */
    @com.legend.base.Nullable String strOrNull() {
        if (c.kind() == JsonCursor.NULL) {
            c.nul();
            return null;
        }
        return str();
    }

    boolean bool() {
        int k = c.kind();
        if (k != JsonCursor.TRUE && k != JsonCursor.FALSE) {
            throw notA("a boolean");
        }
        return c.bool();
    }

    long lng() {
        int at = c.offset();
        if (c.kind() == JsonCursor.NUMBER) {
            Json.Num n = c.number();
            if (n.isInteger()) {
                return n.longValue();
            }
            throw refuseAt(where() + "." + key + " is not an integer: " + Json.toCompact(n), c, at);
        }
        throw notA("an integer");
    }

    int integer() {
        int at = c.offset();
        long v = lng();
        if (v != (int) v) {
            throw refuseAt(where() + "." + key + " is out of an int's range: " + v, c, at);
        }
        return (int) v;
    }

    /** A number's exact value, as written (a decimal keeps its digits). */
    BigDecimal decimal() {
        return exact(number());
    }

    /** A number a record holds as a {@code double} (its sign kept, {@code -0.0} included). */
    double dbl() {
        Json.Num n = number();
        // the token, not the BigDecimal: a decimal has no negative zero
        return n.token() != null ? Double.parseDouble(n.token()) : n.doubleValue();
    }

    Json.Num number() {
        if (c.kind() != JsonCursor.NUMBER) {
            throw notA("a number");
        }
        return c.number();
    }

    /** A number's exact value: the decimal token when the JSON parser kept one. */
    static BigDecimal exact(Json.Num n) {
        if (n.decimalValue() != null) {
            return n.decimalValue();
        }
        if (n.token() != null) {
            return new BigDecimal(n.token());
        }
        return n.isInteger() ? BigDecimal.valueOf(n.longValue()) : BigDecimal.valueOf(n.doubleValue());
    }

    /** An array of strings. */
    List<String> strings() {
        enterArray();
        List<String> out = new ArrayList<>(4);
        while (c.nextItem()) {
            if (c.kind() != JsonCursor.STRING) {
                int at = c.offset();
                throw refuseAt(where() + "." + key + "[] is not a string: " + abbreviate(c), c, at);
            }
            out.add(c.string());
        }
        return out;
    }

    /** An array, each item read by {@code item} (the cursor at it, which it reads). */
    <T> List<T> list(Function<JsonCursor, ? extends T> item) {
        enterArray();
        if (!c.nextItem()) {
            return new ArrayList<>(0);
        }
        List<T> out = new ArrayList<>(4);
        do {
            out.add(item.apply(c));
        } while (c.nextItem());
        return out;
    }

    /** An array of objects, each read by {@code rule} as {@code where} ({@link #read}). */
    <T> List<T> objects(String where, Function<Fields, ? extends T> rule) {
        enterArray();
        if (!c.nextItem()) {
            return new ArrayList<>(0);
        }
        List<T> out = new ArrayList<>(4);
        do {
            out.add(open(c, where).read(rule));
        } while (c.nextItem());
        return out;
    }

    private void enterArray() {
        if (c.kind() != JsonCursor.ARRAY) {
            throw notA("an array");
        }
        c.enterArray();
    }

    /** The value as an object, its place this object's and its key; the caller reads its fields. */
    Fields obj() {
        int at = c.offset();
        if (c.kind() != JsonCursor.OBJECT) {
            throw refuseAt(where() + "." + key + " is not a JSON object: " + abbreviate(c), c, at);
        }
        c.enterObject();
        return new Fields(c, null, this, key, at);
    }

    /** The value as an object, read by {@code rule} ({@link #read}). */
    <T> T obj(Function<Fields, ? extends T> rule) {
        return obj().read(rule);
    }

    /** Past the value (a field read as nothing, by design). */
    void skip() {
        c.skip();
    }

    /** Into the value, an array: its items are then the cursor's ({@link JsonCursor#nextItem}). */
    JsonCursor array() {
        enterArray();
        return c;
    }

    /** The value is a JSON {@code null}: read, and true; anything else is left to read, and false. */
    boolean nullValue() {
        if (c.kind() == JsonCursor.NULL) {
            c.nul();
            return true;
        }
        return false;
    }

    /** A list the emitter writes only when it has items, {@code read} from this field: written empty, refused (left
     *  out, it reads as empty). */
    <T> List<T> nonEmpty(List<T> read) {
        if (read.isEmpty()) {
            throw refuse(where() + "." + key + " is written empty (the wire omits an empty one)");
        }
        return read;
    }

    /** The items of the value, an array: counted, the cursor back where it was. */
    int count() {
        if (c.kind() != JsonCursor.ARRAY) {
            throw notA("an array");
        }
        long here = c.mark();
        c.enterArray();
        int n = 0;
        while (c.nextItem()) {
            c.skip();
            n++;
        }
        c.reset(here);
        return n;
    }

    /** A {@code long}, or a JSON {@code null} read as {@code null}. */
    @com.legend.base.Nullable Long lngOrNull() {
        if (c.kind() == JsonCursor.NULL) {
            c.nul();
            return null;
        }
        return lng();
    }

    /** An {@code int}, or a JSON {@code null} read as {@code null}. */
    @com.legend.base.Nullable Integer intOrNull() {
        if (c.kind() == JsonCursor.NULL) {
            c.nul();
            return null;
        }
        return integer();
    }

    /** The {@code _type} a rule's object must have: refused when it has none or another. */
    void type(String expected) {
        String t = type();
        if (t == null) {
            throw refuseHere(where() + " has no '_type'");
        }
        if (!t.equals(expected)) {
            throw refuseHere(where() + "._type is '" + t + "', the only readable value is '" + expected + "'");
        }
    }

    /** A field the record needs, which the rule saw ({@code seen}) or not: refused, naming it, when not. */
    void need(boolean seen, String field) {
        if (!seen) {
            throw refuseHere(where() + " has no '" + field + "'");
        }
    }

    /** The keys of the fields still ahead, but a {@code _type}, in the order written; the cursor back where it was
     *  (an older shape whose kind is told by which fields it has). */
    java.util.Set<String> keysAhead() {
        long here = c.mark();
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (String k; (k = c.nextKey()) != null; c.skip()) {
            if (!k.equals("_type")) {
                out.add(k);
            }
        }
        c.reset(here);
        return out;
    }

    /** The {@code sourceInformation} still ahead, read and passed again; null when none is. */
    @com.legend.base.Nullable SourceInfo spanAhead() {
        long here = c.mark();
        SourceInfo out = null;
        for (String k; (k = c.nextKey()) != null; ) {
            if (k.equals("sourceInformation")) {
                key = k;
                out = span();
            } else {
                c.skip();
            }
        }
        c.reset(here);
        key = null;
        return out;
    }

    /** {@code sourceInformation}'s value: its five fields, each required; a JSON {@code null} is none, as the engine
     *  reads it (older JSON writes it so). */
    @com.legend.base.Nullable SourceInfo span() {
        int k = c.kind();
        if (k == JsonCursor.NULL) {
            c.nul();
            return null;
        }
        if (c.shaped(ENGINE_SPAN)) {
            return new SourceInfo("", c.shapedNumber(3), c.shapedNumber(2), c.shapedNumber(1), c.shapedNumber(0));
        }
        return obj(Fields::sourceInfo);
    }

    /** A span as the engine's writer spells it, and lite's after it, in a document with no source id: half the
     *  characters of a model's JSON written with its spans. */
    private static final String ENGINE_SPAN =
            "{\"endColumn\":#,\"endLine\":#,\"sourceId\":\"\",\"startColumn\":#,\"startLine\":#}";

    /** {@code {endColumn, endLine, sourceId, startColumn, startLine}}, every field required. */
    static SourceInfo sourceInfo(Fields s) {
        String sourceId = null;
        int startLine = 0;
        int startColumn = 0;
        int endLine = 0;
        int endColumn = 0;
        int seen = 0;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "sourceId" -> {
                    sourceId = s.str();
                    seen |= 1;
                }
                case "startLine" -> {
                    startLine = s.integer();
                    seen |= 2;
                }
                case "startColumn" -> {
                    startColumn = s.integer();
                    seen |= 4;
                }
                case "endLine" -> {
                    endLine = s.integer();
                    seen |= 8;
                }
                case "endColumn" -> {
                    endColumn = s.integer();
                    seen |= 16;
                }
                default -> throw s.unknown();
            }
        }
        if (seen != 31) {
            String missing = (seen & 1) == 0 ? "sourceId" : (seen & 2) == 0 ? "startLine"
                    : (seen & 4) == 0 ? "startColumn" : (seen & 8) == 0 ? "endLine" : "endColumn";
            throw s.refuseHere(s.where() + " has no '" + missing + "'");
        }
        return new SourceInfo(java.util.Objects.requireNonNull(sourceId), startLine, startColumn, endLine, endColumn);
    }

    /** A field the emitter writes as a constant: refused when it holds anything else. */
    void constant(String expected) {
        int at = c.offset();
        String v = str();
        if (!v.equals(expected)) {
            throw refuseAt(where() + "." + key + " is '" + v + "', the only readable value is '" + expected + "'", c,
                    at);
        }
    }

    /** A boolean field the emitter writes as a constant. */
    void constant(boolean expected) {
        int at = c.offset();
        if (bool() != expected) {
            throw refuseAt(where() + "." + key + " is " + !expected + ", the only readable value is " + expected, c, at);
        }
    }

    /** An array field the emitter always writes empty. */
    void emptyArray() {
        int at = c.offset();
        enterArray();
        if (c.nextItem()) {
            throw refuseAt(where() + "." + key + " is not empty: no record carries it", c, at);
        }
    }

    /** This value's place, passed: read later by {@link #at}, once the field it depends on is read. */
    long hold() {
        long m = c.mark();
        c.skip();
        return m;
    }

    /** The value {@link #hold} passed, the field {@code key}'s, read by {@code read}; the cursor back where it was. */
    <T> T at(long held, String key, Function<JsonCursor, T> read) {
        long here = c.mark();
        String was = this.key;
        c.reset(held);
        this.key = key;
        T out = read.apply(c);
        this.key = was;
        c.reset(here);
        return out;
    }

    /** No value held ({@link #hold}): a mark is never negative. */
    static final long NONE = -1L;

    // ---------------------------------------------------------------------
    // Reading the object by a rule
    // ---------------------------------------------------------------------

    /** This object read by {@code rule}, which reads its fields to its end; a refusal it raises naming no place
     *  ({@link Refusal}: a check over values already read, a record's own rule) given this object's. */
    <V> V read(Function<Fields, ? extends V> rule) {
        try {
            return rule.apply(this);
        } catch (Refusal r) {
            throw r.at(c, start);
        }
    }

    /** This object read by the rule its {@code _type}, {@code type}, names in {@code table} ({@link #read(Function)});
     *  refused at this object's place when none does. */
    <V> V read(Map<String, ? extends Function<Fields, ? extends V>> table, @com.legend.base.Nullable String type,
            String family) {
        Function<Fields, ? extends V> rule = type == null ? null : table.get(type);
        if (rule == null) {
            throw refuseHere(noRule(family, type));
        }
        // read(rule), written out: a stack frame fewer a level of nesting (PR #322's second audit, S1)
        try {
            return rule.apply(this);
        } catch (Refusal r) {
            throw r.at(c, start);
        }
    }

    static String noRule(String family, @com.legend.base.Nullable String type) {
        return "no reader rule for " + family + " _type '" + type + "' -- add the rule, do not drop it";
    }

    // ---------------------------------------------------------------------
    // Refusals
    // ---------------------------------------------------------------------

    /** The field being read, which no rule of this object reads: refused at its value. */
    IllegalArgumentException unknown() {
        return refuseAt(where() + " has a field no reader rule takes: '" + key + "'", c, c.offset());
    }

    /** A field the record needs: refused, naming it, at this object's place when the object lacked it. */
    <T> T need(@com.legend.base.Nullable T value, String field) {
        if (value == null) {
            throw refuseHere(where() + " has no '" + field + "'");
        }
        return value;
    }

    /** This object as a refusal names it, its name and its place, for a record that learns only after the object is
     *  read whether it lacks a field it needs ({@link Named#lacking}): it holds no Fields once its object is read. */
    Named named() {
        return new Named(c, start, where());
    }

    /**
     * An object read, as a refusal names it ({@link #named}): its place in the cursor's text written only when a
     * refusal is made, as every place is (a refusal made while the object was read, and never raised, cost a scan of
     * the text before it: PR #324's audit, M1, 2026-12-16).
     */
    record Named(JsonCursor c, int start, String where) {
        /** The refusal of the object for lacking {@code field}, in {@link #need}'s words. */
        IllegalArgumentException lacking(String field) {
            return refuseAt(where + " has no '" + field + "'", c, start);
        }
    }

    // Every refusal leaves the readers a plain IllegalArgumentException naming its place (the doors' name of a refusal
    // of the JSON); one raised where no place is known is a Refusal until the rule reading its object places it (read).

    /** A refusal ending with the place of this object in the text. */
    IllegalArgumentException refuseHere(String why) {
        return new IllegalArgumentException("protocol JSON: " + why + at(start));
    }

    /** A refusal ending with the place of the value the cursor is at. */
    IllegalArgumentException refuseValue(String why) {
        return refuseAt(why, c, c.offset());
    }

    /** The refusal every reader raises: a named reason, never a guess; the place, of the innermost object a rule is
     *  reading, added by that rule ({@link #read}). */
    static Refusal refuse(String why) {
        return new Refusal("protocol JSON: " + why);
    }

    /** A refusal ending with the place {@code at} of the cursor's text. */
    static IllegalArgumentException refuseAt(String why, JsonCursor c, int at) {
        String p = c.place(at);
        return new IllegalArgumentException("protocol JSON: " + why + (p == null ? "" : ", at " + p));
    }

    /** A refusal of JSON a caller holds as a tree, which has no places ({@link ModelReader#elementNodes}). */
    static IllegalArgumentException refuseTree(String why) {
        return new IllegalArgumentException("protocol JSON: " + why);
    }

    private IllegalArgumentException notA(String what) {
        int at = c.offset();
        return refuseAt(where() + "." + key + " is not " + what + ": " + abbreviate(c), c, at);
    }

    private String at(int offset) {
        String p = c.place(offset);
        return p == null ? "" : ", at " + p;
    }

    /** The {@code _type} of the value the cursor is at, the cursor back where it was: null when the value is no
     *  object or has no string {@code _type} (a shape told by its kind before it is read). */
    static @com.legend.base.Nullable String peekType(JsonCursor c) {
        return peek(c, "_type");
    }

    /** The string field {@code key} of the value the cursor is at, the cursor back where it was: null when the value is
     *  no object, or has no such field or another kind of value there. */
    static @com.legend.base.Nullable String peek(JsonCursor c, String key) {
        if (c.kind() != JsonCursor.OBJECT) {
            return null;
        }
        long here = c.mark();
        String out = null;
        c.enterObject();
        for (String k; (k = c.nextKey()) != null; c.skip()) {
            if (k.equals(key) && c.kind() == JsonCursor.STRING) {
                out = c.string();
                break;
            }
        }
        c.reset(here);
        return out;
    }

    /** Whether the value the cursor is at is an object with a field {@code key} (of any value, a JSON {@code null}
     *  included), the cursor back where it was. */
    static boolean has(JsonCursor c, String key) {
        return fieldKind(c, key) >= 0;
    }

    /** The kind ({@link JsonCursor#kind}) of the field {@code key} of the value the cursor is at, the cursor back
     *  where it was: -1 when the value is no object or has no such field. */
    static int fieldKind(JsonCursor c, String key) {
        if (c.kind() != JsonCursor.OBJECT) {
            return -1;
        }
        long here = c.mark();
        int out = -1;
        c.enterObject();
        for (String k; (k = c.nextKey()) != null; c.skip()) {
            if (k.equals(key)) {
                out = c.kind();
                break;
            }
        }
        c.reset(here);
        return out;
    }

    /** The value at the cursor, as compact JSON, cut at 160 characters: what a refusal shows of it (read now). */
    static String abbreviate(JsonCursor c) {
        String s;
        try {
            s = Json.toCompact(c.tree());
        } catch (IllegalArgumentException e) {
            return "(not JSON: " + e.getMessage() + ")";
        }
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }
}
