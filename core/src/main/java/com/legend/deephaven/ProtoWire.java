// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.deephaven;

import com.legend.deephaven.DeephavenMessages.Card;
import com.legend.deephaven.DeephavenMessages.Field;
import com.legend.deephaven.DeephavenMessages.Message;
import com.legend.json.Json;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Protobuf's wire form of a message written in its JSON form, by {@link DeephavenMessages}' table
 * (docs/DEEPHAVEN_PLAN_2026_10_22.md DH11, DH22): the planner writes Deephaven's JSON form of a statement's operations,
 * and this is the one place that turns it into the bytes a server reads. It writes and never reads: the answers are the
 * tab's session's to read, and the tests' decoder that reads written bytes back is theirs (ProtoRead, the user's answer
 * 3 of docs/designs/2026-12-18-deephaven-landing-phase-2.md). Fields are written in number order and a field without
 * presence is left out at its type's default, so the bytes are protobuf's canonical form of the message. A key the
 * table does not know, or a value of the wrong kind, is refused by name: the target and the table disagree.
 */
final class ProtoWire {

    private ProtoWire() {
    }

    private static final int VARINT = 0;
    private static final int FIXED64 = 1;
    private static final int LENGTH = 2;

    /** {@code value}, a {@code type} in its JSON form, as protobuf's bytes. */
    static byte[] write(String type, Json.Obj value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        message(out, DeephavenMessages.message(type), value);
        return out.toByteArray();
    }

    /** Each table reference {@code value}, a {@code type} in its JSON form, holds -- every field the table types
     *  {@code TableReference}, at any depth -- handed to {@code reference} in the order the bytes write them: how a
     *  statement's operations are checked to read only operations before them before they are written (the parser's
     *  walk until PR #347, restored as a visit on its audit's should-fix 2, 2026-12-19). A key the table does not know,
     *  or a value of the wrong kind, is refused by name, as {@link #write} refuses it. */
    static void references(String type, Json.Obj value, Consumer<Json.Obj> reference) {
        Message m = DeephavenMessages.message(type);
        known(m, value);
        for (Field f : m.fields().values()) {
            Json.Node v = value.fields().get(f.json());
            if (v == null || f.kind() != DeephavenMessages.Kind.MESSAGE) {
                continue;
            }
            if (f.card() == Card.REPEATED) {
                if (!(v instanceof Json.Arr items)) {
                    throw kind(m, f, v);
                }
                for (Json.Node item : items.items()) {
                    referencesIn(m, f, item, reference);
                }
            } else {
                referencesIn(m, f, v, reference);
            }
        }
    }

    /** {@code value}, a {@code type} in its JSON form, with each table reference it holds ({@link #references}' walk)
     *  replaced by what {@code reference} makes of it, before that reference is checked: how a read of a table the
     *  sending session holds, the dialect's own key, becomes the protocol's reference ({@link DeephavenRequests}). A
     *  key the table does not know elsewhere, or a value of the wrong kind, is refused by name, as {@link #write}
     *  refuses it. */
    static Json.Obj withReferences(String type, Json.Obj value, UnaryOperator<Json.Obj> reference) {
        Message m = DeephavenMessages.message(type);
        known(m, value);
        LinkedHashMap<String, Json.Node> out = new LinkedHashMap<>(value.fields());
        for (Field f : m.fields().values()) {
            Json.Node v = value.fields().get(f.json());
            if (v == null || f.kind() != DeephavenMessages.Kind.MESSAGE) {
                continue;
            }
            if (f.card() == Card.REPEATED) {
                if (!(v instanceof Json.Arr items)) {
                    throw kind(m, f, v);
                }
                List<Json.Node> replaced = new ArrayList<>();
                for (Json.Node item : items.items()) {
                    replaced.add(withReferencesIn(m, f, item, reference));
                }
                out.put(f.json(), new Json.Arr(replaced));
            } else {
                out.put(f.json(), withReferencesIn(m, f, v, reference));
            }
        }
        return new Json.Obj(out);
    }

    private static Json.Obj withReferencesIn(Message m, Field f, Json.Node v, UnaryOperator<Json.Obj> reference) {
        if (!(v instanceof Json.Obj obj)) {
            throw kind(m, f, v);
        }
        return typeOf(f).equals("TableReference") ? reference.apply(obj)
                : withReferences(typeOf(f), obj, reference);
    }

    private static void referencesIn(Message m, Field f, Json.Node v, Consumer<Json.Obj> reference) {
        if (!(v instanceof Json.Obj obj)) {
            throw kind(m, f, v);
        }
        if (typeOf(f).equals("TableReference")) {
            known(DeephavenMessages.message("TableReference"), obj);
            reference.accept(obj);
            return;
        }
        references(typeOf(f), obj, reference);
    }

    private static void known(Message m, Json.Obj value) {
        for (String key : value.fields().keySet()) {
            if (!m.fields().containsKey(key)) {
                throw new IllegalArgumentException("Deephaven message " + m.name() + " has no field '" + key
                        + "' lite writes (it writes " + m.fields().keySet() + ")");
            }
        }
    }

    private static void message(ByteArrayOutputStream out, Message m, Json.Obj value) {
        known(m, value);
        for (Field f : m.fields().values()) {
            Json.Node v = value.fields().get(f.json());
            if (v == null) {
                continue;
            }
            if (f.card() == Card.REPEATED) {
                if (!(v instanceof Json.Arr items)) {
                    throw kind(m, f, v);
                }
                for (Json.Node item : items.items()) {
                    one(out, m, f, item, true);
                }
            } else {
                one(out, m, f, v, f.card() == Card.PRESENT);
            }
        }
    }

    /** One value of {@code f}; {@code always}: written even at its type's default (a oneof's member, an element). */
    private static void one(ByteArrayOutputStream out, Message m, Field f, Json.Node v, boolean always) {
        if (f.card() == Card.REPEATED && f.kind() != DeephavenMessages.Kind.MESSAGE
                && f.kind() != DeephavenMessages.Kind.STRING && f.kind() != DeephavenMessages.Kind.BYTES) {
            // proto3 packs a repeated number into one length-delimited run; no such field is in the table
            throw new IllegalStateException("Deephaven field " + m.name() + "." + f.json()
                    + " is a repeated number, which lite does not write");
        }
        switch (f.kind()) {
            case MESSAGE -> {
                if (!(v instanceof Json.Obj obj)) {
                    throw kind(m, f, v);
                }
                ByteArrayOutputStream inner = new ByteArrayOutputStream();
                message(inner, DeephavenMessages.message(typeOf(f)), obj);
                delimited(out, f.number(), inner.toByteArray());
            }
            case STRING -> {
                String s = string(m, f, v);
                if (always || !s.isEmpty()) {
                    delimited(out, f.number(), s.getBytes(StandardCharsets.UTF_8));
                }
            }
            case BYTES -> {
                byte[] b = Base64.getDecoder().decode(string(m, f, v));
                if (always || b.length > 0) {
                    delimited(out, f.number(), b);
                }
            }
            case BOOL -> {
                if (!(v instanceof Json.Bool bool)) {
                    throw kind(m, f, v);
                }
                if (always || bool.value()) {
                    tag(out, f.number(), VARINT);
                    varint(out, bool.value() ? 1 : 0);
                }
            }
            case INT32, INT64, UINT32, UINT64, SINT32, SINT64 -> {
                long n = integer(m, f, v);
                if (always || n != 0) {
                    tag(out, f.number(), VARINT);
                    varint(out, switch (f.kind()) {
                        case SINT32 -> (n << 1) ^ (n >> 31);
                        case SINT64 -> (n << 1) ^ (n >> 63);
                        case INT32, INT64, UINT32, UINT64 -> n;
                        case MESSAGE, STRING, BYTES, BOOL, DOUBLE, ENUM -> throw kind(m, f, v);
                    });
                }
            }
            case DOUBLE -> {
                if (!(v instanceof Json.Num num)) {
                    throw kind(m, f, v);
                }
                if (always || num.doubleValue() != 0.0) {
                    tag(out, f.number(), FIXED64);
                    long bits = Double.doubleToLongBits(num.doubleValue());
                    for (int i = 0; i < 8; i++) {
                        out.write((int) (bits >>> (8 * i)) & 0xFF);
                    }
                }
            }
            case ENUM -> {
                int n = DeephavenMessages.enumNumber(typeOf(f), string(m, f, v));
                if (always || n != 0) {
                    tag(out, f.number(), VARINT);
                    varint(out, n);
                }
            }
        }
    }

    /** An integer field's value: a JSON number, or a string of one (the JSON form's 64-bit integers), in range. */
    private static long integer(Message m, Field f, Json.Node v) {
        long n;
        if (v instanceof Json.Num num && num.isInteger()) {
            n = num.longValue();
        } else if (v instanceof Json.Str s && s.value().matches("-?[0-9]{1,19}")) {
            n = Long.parseLong(s.value());
        } else {
            throw kind(m, f, v);
        }
        boolean in = switch (f.kind()) {
            case INT32, SINT32 -> n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE;
            case UINT32 -> n >= 0 && n <= 0xFFFFFFFFL;
            case UINT64 -> n >= 0;
            case INT64, SINT64 -> true;
            case MESSAGE, STRING, BYTES, BOOL, DOUBLE, ENUM -> throw kind(m, f, v);
        };
        if (!in) {
            throw new IllegalArgumentException("Deephaven field " + m.name() + "." + f.json() + " cannot hold " + n);
        }
        return n;
    }

    private static String string(Message m, Field f, Json.Node v) {
        if (!(v instanceof Json.Str s)) {
            throw kind(m, f, v);
        }
        return s.value();
    }

    private static String typeOf(Field f) {
        String type = f.type();
        if (type == null) {
            throw new IllegalStateException("Deephaven field " + f.json() + " names no type");
        }
        return type;
    }

    private static IllegalArgumentException kind(Message m, Field f, Json.Node v) {
        return new IllegalArgumentException("Deephaven field " + m.name() + "." + f.json() + " is a " + f.kind()
                + (f.card() == Card.REPEATED ? " list" : "") + ", not " + v);
    }

    private static void delimited(ByteArrayOutputStream out, int number, byte[] b) {
        tag(out, number, LENGTH);
        varint(out, b.length);
        out.write(b, 0, b.length);
    }

    private static void tag(ByteArrayOutputStream out, int number, int wire) {
        varint(out, ((long) number << 3) | wire);
    }

    /** A base-128 varint; a negative int32 or enum is written as its 64-bit two's complement, as protobuf does. */
    private static void varint(ByteArrayOutputStream out, long v) {
        while ((v & ~0x7FL) != 0) {
            out.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        out.write((int) v);
    }
}
