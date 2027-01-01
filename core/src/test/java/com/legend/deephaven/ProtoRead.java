// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.deephaven;

import com.legend.deephaven.DeephavenMessages.Card;
import com.legend.deephaven.DeephavenMessages.Field;
import com.legend.deephaven.DeephavenMessages.Kind;
import com.legend.deephaven.DeephavenMessages.Message;
import com.legend.json.Json;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * THE TESTS' DECODER: protobuf's bytes of a Deephaven message read back to its JSON form, by the product's field table
 * ({@link DeephavenMessages}: what the planner writes) and by {@link #SESSION}, the messages a session writes and reads
 * itself. The product writes requests and reads no answer in Java, so this half lives with the tests that check the
 * written bytes (docs/designs/2026-12-18-deephaven-landing-phase-2.md, the user's answer 3: "10 okay", asked "the six
 * stay removed, and those two move to the tests' side": this decoder and the server's answer message). A field neither
 * table lists is skipped by its wire type, as every protobuf reader skips a field it does not know.
 */
final class ProtoRead {

    private ProtoRead() {
    }

    private static final int VARINT = 0;
    private static final int FIXED64 = 1;
    private static final int LENGTH = 2;
    private static final int FIXED32 = 5;

    /** The messages a Deephaven session writes and reads itself, by hand: its protocol's own, which decide no answer
     *  (docs/designs/2026-12-17-deephaven-statement-request.md, amended 2026-12-18). Not the product's table, which
     *  holds what the planner writes; held to Deephaven's definitions with it ({@code DeephavenMessagesTest}), so a
     *  field number the tab's session writes or reads by hand in Deephaven's own messages has a checked record
     *  (engine-client/src/deephaven.ts, deephaven-requests.ts). The server's answer to a batch, one for each operation:
     *  the table made (its export's ticket, or its place in the batch), whether it was made, why not, and its columns,
     *  Arrow's schema message (DH16: checked against the store's declaration). And an export let go: the release of its
     *  ticket; and, since phase 3's first unit (2026-12-18, the live reader), an export published under a shared name:
     *  its ticket, and the shared ticket of the name. Not the ticket a read of rows names (DoGet): that is Arrow
     *  Flight's {@code Ticket}, whose definition is not in Deephaven's protocol jar, which
     *  {@code DeephavenMessagesTest} reads, so no record checks it. Only the session's test holds it
     *  (engine-client/test/deephaven-session.test.ts: the bytes the driver sends), written as Deephaven's
     *  {@code Ticket}, which has the same shape (its {@code ticket}, field 1, the bytes). */
    static final List<Message> SESSION = List.of(
            new Message("ExportedTableCreationResponse", fields(
                    new Field("resultId", 1, Kind.MESSAGE, "TableReference", Card.SINGLE),
                    new Field("success", 2, Kind.BOOL, null, Card.SINGLE),
                    new Field("errorInfo", 3, Kind.STRING, null, Card.SINGLE),
                    new Field("schemaHeader", 4, Kind.BYTES, null, Card.SINGLE),
                    new Field("isStatic", 5, Kind.BOOL, null, Card.SINGLE),
                    new Field("size", 6, Kind.SINT64, null, Card.SINGLE))),
            new Message("ReleaseRequest", fields(
                    new Field("id", 1, Kind.MESSAGE, "Ticket", Card.SINGLE))),
            new Message("PublishRequest", fields(
                    new Field("sourceId", 1, Kind.MESSAGE, "Ticket", Card.SINGLE),
                    new Field("resultId", 2, Kind.MESSAGE, "Ticket", Card.SINGLE))));

    /** {@code bytes}, a {@code type} in its protobuf form, in its JSON form. */
    static Json.Obj read(String type, byte[] bytes) {
        Message m = message(type);
        Map<Integer, Field> byNumber = new LinkedHashMap<>();
        for (Field f : m.fields().values()) {
            byNumber.put(f.number(), f);
        }
        Map<String, Json.Node> out = new LinkedHashMap<>();
        Map<String, List<Json.Node>> lists = new LinkedHashMap<>();
        int[] at = {0};
        while (at[0] < bytes.length) {
            long key = varint(bytes, at);
            int number = (int) (key >>> 3);
            int wire = (int) (key & 7);
            Field f = byNumber.get(number);
            if (f == null) {
                skip(bytes, at, wire, m);
                continue;
            }
            Json.Node v = value(m, f, wire, bytes, at);
            if (f.card() == Card.REPEATED) {
                lists.computeIfAbsent(f.json(), k -> new ArrayList<>()).add(v);
            } else {
                out.put(f.json(), v);
            }
        }
        lists.forEach((k, items) -> out.put(k, new Json.Arr(items)));
        return new Json.Obj(new LinkedHashMap<>(out));
    }

    private static Message message(String type) {
        for (Message own : SESSION) {
            if (own.name().equals(type)) {
                return own;
            }
        }
        return DeephavenMessages.message(type);
    }

    private static Json.Node value(Message m, Field f, int wire, byte[] bytes, int[] at) {
        int expected = switch (f.kind()) {
            case MESSAGE, STRING, BYTES -> LENGTH;
            case DOUBLE -> FIXED64;
            case BOOL, INT32, INT64, UINT32, UINT64, SINT32, SINT64, ENUM -> VARINT;
        };
        if (wire != expected) {
            throw new IllegalArgumentException("Deephaven field " + m.name() + "." + f.json() + " came as wire type "
                    + wire + ", not " + expected);
        }
        return switch (f.kind()) {
            case MESSAGE -> read(typeOf(f), delimited(bytes, at));
            case STRING -> new Json.Str(new String(delimited(bytes, at), StandardCharsets.UTF_8));
            case BYTES -> new Json.Str(Base64.getEncoder().encodeToString(delimited(bytes, at)));
            case BOOL -> new Json.Bool(varint(bytes, at) != 0);
            case INT32 -> Json.Num.ofLong((int) varint(bytes, at));
            case ENUM -> new Json.Str(enumName(typeOf(f), (int) varint(bytes, at)));
            case INT64, UINT32, UINT64 -> Json.Num.ofLong(varint(bytes, at));
            case SINT32, SINT64 -> {
                long z = varint(bytes, at);
                yield Json.Num.ofLong((z >>> 1) ^ -(z & 1));
            }
            case DOUBLE -> {
                long bits = 0;
                for (int i = 0; i < 8; i++) {
                    bits |= (long) (bytes[at[0] + i] & 0xFF) << (8 * i);
                }
                at[0] += 8;
                yield Json.Num.ofDouble(Double.longBitsToDouble(bits));
            }
        };
    }

    /** The name of {@code number} in the enum {@code type}, by the product's table; a number the enum does not have
     *  is refused by name. */
    private static String enumName(String type, int number) {
        Map<String, Integer> values = DeephavenMessages.enums().get(type);
        if (values == null) {
            throw new IllegalArgumentException("Deephaven enum '" + type + "' is not one lite writes");
        }
        for (Map.Entry<String, Integer> v : values.entrySet()) {
            if (v.getValue() == number) {
                return v.getKey();
            }
        }
        throw new IllegalArgumentException("Deephaven enum " + type + " has no value numbered " + number);
    }

    private static String typeOf(Field f) {
        String type = f.type();
        if (type == null) {
            throw new IllegalStateException("Deephaven field " + f.json() + " names no type");
        }
        return type;
    }

    private static void skip(byte[] bytes, int[] at, int wire, Message m) {
        switch (wire) {
            case VARINT -> varint(bytes, at);
            case FIXED64 -> at[0] += 8;
            case LENGTH -> delimited(bytes, at);
            case FIXED32 -> at[0] += 4;
            default -> throw new IllegalArgumentException("Deephaven message " + m.name() + " came with wire type "
                    + wire + ", which no message lite reads uses");
        }
    }

    private static byte[] delimited(byte[] bytes, int[] at) {
        int n = (int) varint(bytes, at);
        if (n < 0 || at[0] + n > bytes.length) {
            throw new IllegalArgumentException("a Deephaven message ended inside a field");
        }
        byte[] b = Arrays.copyOfRange(bytes, at[0], at[0] + n);
        at[0] += n;
        return b;
    }

    private static long varint(byte[] bytes, int[] at) {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (at[0] >= bytes.length) {
                throw new IllegalArgumentException("a Deephaven message ended inside a number");
            }
            int b = bytes[at[0]++] & 0xFF;
            v |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return v;
            }
        }
        throw new IllegalArgumentException("a Deephaven message holds a number longer than 64 bits");
    }

    private static Map<String, Field> fields(Field... fields) {
        Map<String, Field> byName = new LinkedHashMap<>();
        for (Field field : fields) {
            byName.put(field.json(), field);
        }
        return java.util.Collections.unmodifiableMap(byName);
    }
}
