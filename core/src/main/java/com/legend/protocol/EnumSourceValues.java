// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.json.JsonCursor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * An enum value mapping's source values, in every format legend-engine 4.145.0 reads -- part of {@link MappingReader}.
 * The engine reads the older formats as plain values and makes sense of them only when it compiles
 * ({@code HelperMappingBuilder.convertSourceValues}); lite reads each, in the engine's order, straight to the typed
 * source value that compile makes of it (docs/PROTOCOL_PROGRAM_2026_10_05.md, leg 2 step 2):
 *
 * <ol>
 *   <li>today's typed values ({@code stringSourceValue}, {@code integerSourceValue}, {@code enumSourceValue}), when
 *       every value is one;</li>
 *   <li>protocol 1.5 and before: one object typed by a literal's {@code _type} ({@code string} or {@code integer}
 *       with {@code values}, an {@code enumValue}, or a {@code collection} of those);</li>
 *   <li>protocol 1.10: plain values read by the enumeration mapping's {@code sourceType} ({@code STRING},
 *       {@code INTEGER} -- a string spelling an integer is that integer -- or an enumeration's path);</li>
 *   <li>protocol 1.6 to 1.9: plain values, a string or an integer each.</li>
 * </ol>
 *
 * Today's format is read as it is met; the cursor goes back over the values only when one is not of it.
 */
final class EnumSourceValues {

    private EnumSourceValues() {
    }

    /** The source values read, and whether they read the enumeration mapping's {@code sourceType} (format 3 only). */
    record Read(List<Protocol.PEnumSourceValue> values, boolean readsSourceType) {
    }

    /** The field's value, the source values' array, read in the format they are written in. */
    static Read read(Fields w, @com.legend.base.Nullable String sourceType) {
        JsonCursor c = w.array();
        long items = c.mark();
        List<Protocol.PEnumSourceValue> out = new ArrayList<>(4);
        boolean typed = true;
        while (c.nextItem()) {
            if (!typed(Fields.peekType(c))) {
                typed = false;
                break;
            }
            out.add(MappingReader.sourceValue(c));
        }
        if (typed) {
            return new Read(out, false);
        }
        c.reset(items);
        out.clear();
        int n = 0;
        boolean firstIsObject = false;
        while (c.nextItem()) {
            if (n++ == 0) {
                firstIsObject = c.kind() == JsonCursor.OBJECT;
            }
            c.skip();
        }
        c.reset(items);
        if (n == 1 && firstIsObject) {
            c.nextItem();
            out.addAll(Fields.open(c, "enum source value (protocol 1.5)").read(EnumSourceValues::flagged));
            c.nextItem();
            return new Read(out, false);
        }
        while (c.nextItem()) {
            out.add(sourceType != null ? withSourceType(c, sourceType) : plain(c));
        }
        return new Read(out, true);
    }

    /** Today's typed source value: an object whose {@code _type} is one of the three. */
    private static boolean typed(@com.legend.base.Nullable String type) {
        return "stringSourceValue".equals(type) || "integerSourceValue".equals(type) || "enumSourceValue".equals(type);
    }

    /** {@code processSourceValuesWithTypeFlagOnEnumValueMapping}: a collection's members flattened, as Pure does. */
    private static List<Protocol.PEnumSourceValue> flagged(Fields w) {
        String type = w.type();
        boolean string = "string".equals(type);
        boolean integer = "integer".equals(type);
        boolean enumValue = "enumValue".equals(type);
        boolean collection = "collection".equals(type);
        if (!string && !integer && !enumValue && !collection) {
            throw w.refuseHere("an enum source value (protocol 1.5) of _type '" + type
                    + "': the engine reads string, integer, enumValue and collection");
        }
        List<Protocol.PEnumSourceValue> values = null;
        String fullPath = null;
        String value = null;
        for (String k; (k = w.next()) != null; ) {
            if (!enumValue && k.equals("values")) {
                List<Protocol.PEnumSourceValue> read = new ArrayList<>(4);
                JsonCursor c = w.array();
                while (c.nextItem()) {
                    if (string) {
                        read.add(new Protocol.PEnumSourceValue(null, string(w, c)));
                    } else if (integer) {
                        read.add(new Protocol.PEnumSourceValue(null, integer(c)));
                    } else {
                        read.addAll(Fields.open(c, "enum source value (protocol 1.5)").read(EnumSourceValues::flagged));
                    }
                }
                values = read;
            } else if (enumValue && k.equals("fullPath")) {
                fullPath = w.str();
            } else if (enumValue && k.equals("value")) {
                value = w.str();
            } else {
                throw w.unknown();
            }
        }
        if (enumValue) {
            return List.of(new Protocol.PEnumSourceValue(w.need(fullPath, "fullPath"), w.need(value, "value")));
        }
        return w.need(values, "values");
    }

    private static String string(Fields w, JsonCursor c) {
        if (c.kind() != JsonCursor.STRING) {
            int at = c.offset();
            throw Fields.refuseAt(w.where() + ".values[] is not a string: " + Fields.abbreviate(c), c, at);
        }
        return c.string();
    }

    /** {@code processSourceValuesWithSourceType}. */
    private static Protocol.PEnumSourceValue withSourceType(JsonCursor c, String sourceType) {
        String kind = sourceType.toUpperCase(Locale.ROOT);
        if (kind.equals("STRING")) {
            return plain(c);
        }
        if (kind.equals("INTEGER")) {
            if (c.kind() == JsonCursor.STRING) {
                int at = c.offset();
                String s = c.string();
                try {
                    return new Protocol.PEnumSourceValue(null, Long.parseLong(s));
                } catch (NumberFormatException e) {
                    throw Fields.refuseAt("an INTEGER enum source value '" + s + "' that is not an integer", c, at);
                }
            }
            return new Protocol.PEnumSourceValue(null, integer(c));
        }
        if (c.kind() != JsonCursor.STRING) {
            int at = c.offset();
            throw Fields.refuseAt("an enum source value of enumeration " + sourceType + " that is not a value name: "
                    + Fields.abbreviate(c), c, at);
        }
        return new Protocol.PEnumSourceValue(sourceType, c.string());
    }

    /** {@code processSimpleSourceValue}: a string stays a string, an integer is a long. */
    private static Protocol.PEnumSourceValue plain(JsonCursor c) {
        if (c.kind() == JsonCursor.STRING) {
            return new Protocol.PEnumSourceValue(null, c.string());
        }
        return new Protocol.PEnumSourceValue(null, integer(c));
    }

    private static long integer(JsonCursor c) {
        int at = c.offset();
        if (c.kind() == JsonCursor.NUMBER) {
            Json.Num n = c.number();
            if (n.isInteger()) {
                return n.longValue();
            }
            throw Fields.refuseAt("an enum source value that is neither a string nor an integer: "
                    + Json.toCompact(n), c, at);
        }
        throw Fields.refuseAt("an enum source value that is neither a string nor an integer: " + Fields.abbreviate(c),
                c, at);
    }
}
