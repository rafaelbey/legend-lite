// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.cache.Hash;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.Property;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.json.Json;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeMap;

/**
 * WHAT A BATCH SAYS OF ITSELF beside its rows, its business date say
 * (docs/designs/2026-12-24-materialized-views-and-availability.md, step 4): one document of the class its ingest names
 * ({@code batchAttributesType}), given with the command that lands the batch and kept in its record. {@code text} is its
 * JSON, one text for one document, however it was given and wherever its class declares a property: its members sorted by
 * their names, none that holds nothing, and each number, date and time written one way.
 */
record BatchDocument(String text) {

    /** The document {@code given} with {@code what}, "a load" say, of {@code ingest}, or null where none is; one that does
     *  not fit the ingest's class, or comes where it names none, is refused by name. */
    static @Nullable BatchDocument of(ModelContext ctx, String ingest, Json.@Nullable Obj given, String what) {
        if (given == null) {
            return null;
        }
        String type = ctx.findIngest(ingest).orElseThrow().ingest().batchAttributesType();
        if (type == null) {
            throw new IllegalArgumentException(what + " of " + ingest + " gives its batch attributes, and the ingest names"
                    + " no class for them (batchAttributesType=...)");
        }
        return new BatchDocument(Json.toCompact(new Reading(ctx, what + " of " + ingest + " gives batch attributes that are"
                + " no " + type + ": ").object(type, "", given)));
    }

    String digest() {
        return Hash.ofUtf8(text).hex();
    }

    /** A document read by the model's classes. {@code refused}: how a refusal of it begins. */
    private record Reading(ModelContext ctx, String refused) {

        Json.Obj object(String type, String at, Json.Node given) {
            if (!(given instanceof Json.Obj o)) {
                throw no(at, given, type);
            }
            List<Property.Stored> properties = ctx.storedProperties(type);
            for (String member : o.fields().keySet()) {
                if (properties.stream().noneMatch(p -> p.name().equals(member))) {
                    throw new IllegalArgumentException(refused + type + " has no property " + member + " (it has "
                            + String.join(", ", properties.stream().map(Property.Stored::name).toList()) + ")");
                }
            }
            TreeMap<String, Json.Node> read = new TreeMap<>();
            for (Property.Stored p : properties) {
                Json.Node value = o.has(p.name()) ? o.get(p.name()) : Json.Null.INSTANCE;
                String named = at.isEmpty() ? p.name() : at + "." + p.name();
                Multiplicity.Bounded many = (Multiplicity.Bounded) p.multiplicity();
                if (value instanceof Json.Null) {
                    if (many.lower() > 0) {
                        throw new IllegalArgumentException(refused + "it says no " + named + ", which a " + type
                                + " always has");
                    }
                } else if (Integer.valueOf(1).equals(many.upper())) {
                    read.put(p.name(), value(p.type(), named, value));
                } else {
                    Json.Arr values = list(p.type(), many, named, value);
                    if (!values.items().isEmpty()) {
                        read.put(p.name(), values);
                    }
                }
            }
            return new Json.Obj(new LinkedHashMap<>(read));
        }

        private Json.Arr list(Type type, Multiplicity.Bounded many, String at, Json.Node given) {
            if (!(given instanceof Json.Arr list)) {
                throw no(at, given, "list of " + type.typeName());
            }
            Integer upper = many.upper();
            if (list.items().size() < many.lower() || upper != null && list.items().size() > upper) {
                throw new IllegalArgumentException(refused + at + " has " + list.items().size() + " values, not "
                        + many.lower() + (upper == null ? " or more" : " to " + upper));
            }
            List<Json.Node> read = new ArrayList<>();
            for (Json.Node item : list.items()) {
                read.add(value(type, at, item));
            }
            return new Json.Arr(read);
        }

        private Json.Node value(Type type, String at, Json.Node given) {
            Json.Node read = switch (type) {
                case Type.ClassType c -> {
                    if (ctx.findClass(c.fqn()).orElseThrow().isNative()) {
                        throw unread(type, at);
                    }
                    yield object(c.fqn(), at, given);
                }
                case Type.EnumType e -> given instanceof Json.Str s
                        && ctx.findEnum(e.fqn()).orElseThrow().values().contains(s.value()) ? s : null;
                case Type.Primitive p -> switch (p) {
                    case STRING -> given instanceof Json.Str ? given : null;
                    case BOOLEAN -> given instanceof Json.Bool ? given : null;
                    case INTEGER -> given instanceof Json.Num n && n.isInteger() ? n : null;
                    case FLOAT, NUMBER -> given instanceof Json.Num n ? number(n) : null;
                    // a Decimal is read back in 38 digits, 18 of them after its point
                    case DECIMAL -> given instanceof Json.Num n && number(n) instanceof Json.Num kept && inPlaces(
                            new BigDecimal(Json.toCompact(kept))) ? kept : null;
                    case STRICT_DATE -> given instanceof Json.Str s ? day(s.value()) : null;
                    case DATE_TIME -> given instanceof Json.Str s ? time(s.value()) : null;
                    case DATE -> !(given instanceof Json.Str s) ? null : s.value().contains("T") ? time(s.value())
                            : day(s.value());
                    case BYTE, LATEST_DATE, STRICT_TIME -> throw unread(type, at);
                };
                default -> throw unread(type, at);
            };
            if (read == null) {
                throw no(at, given, type.typeName());
            }
            return read;
        }

        private IllegalArgumentException no(String at, Json.Node given, String type) {
            return new IllegalArgumentException(refused + at + " is " + Json.toCompact(given) + ", which is no " + type
                    + (given instanceof Json.Num && List.of("Float", "Decimal", "Number").contains(type)
                            ? " a batch's record keeps (it has too many digits)" : type.equals("StrictDate") ? " (\"2026-12-24\")" : type.equals("DateTime")
                            ? " (\"2026-12-24T17:30:00\", in UTC)" : ""));
        }

        private IllegalArgumentException unread(Type type, String at) {
            return new IllegalArgumentException(refused + at + " is of the type " + type.typeName() + ", which no batch"
                    + " attribute is so far");
        }

        /** {@code n} as the decimal a double says for it, or null where that is another number: a database reads a
         *  document's number by its double, so one of more digits would be read back as another. */
        private static Json.@Nullable Node number(Json.Num n) {
            if (!Double.isFinite(n.doubleValue())) {
                return null;
            }
            BigDecimal given = n.decimalValue() != null ? n.decimalValue() : new BigDecimal(n.token() != null ? n.token()
                    : Json.toCompact(n));
            BigDecimal kept = BigDecimal.valueOf(n.doubleValue()).stripTrailingZeros();
            return kept.compareTo(given) != 0 ? null : Json.Num.ofDecimal(kept.scale() < 0 ? kept.setScale(0) : kept);
        }

        private static boolean inPlaces(BigDecimal decimal) {
            return decimal.scale() <= 18 && decimal.precision() - decimal.scale() <= 20;
        }

        private static Json.@Nullable Node day(String text) {
            try {
                LocalDate day = LocalDate.parse(text);
                return inYears(day) ? Json.str(day.toString()) : null;
            } catch (DateTimeException e) {
                return null;
            }
        }

        /** A time in UTC to the microsecond, which every history target keeps, its seconds always written. */
        private static Json.@Nullable Node time(String text) {
            try {
                LocalDateTime time = LocalDateTime.parse(text.endsWith("Z") ? text.substring(0, text.length() - 1) : text);
                return inYears(time.toLocalDate()) && time.getNano() % 1000 == 0 ? Json.str(
                        DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(time)) : null;
            } catch (DateTimeException e) {
                return null;
            }
        }

        private static boolean inYears(LocalDate day) {
            return day.getYear() >= 1 && day.getYear() <= 9999;
        }
    }
}
