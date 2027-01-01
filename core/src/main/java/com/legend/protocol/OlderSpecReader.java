// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.json.JsonCursor;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The OLDER value-specification shapes legend-engine 4.145.0 still reads, each read as the record that means what
 * the engine makes of it -- part of {@link ProtocolReader} (one reader), apart because the emitter writes none of
 * them (docs/PROTOCOL_PROGRAM_2026_10_05.md, leg 2 step 2: the table of rules and the engine code each follows).
 * Three kinds:
 *
 * <ul>
 *   <li>what the engine's reader turns into today's object: the {@code class}, {@code enum},
 *       {@code mappingInstance}, {@code databaseInstance} and {@code primitiveType} pointers, the
 *       {@code hackedClass}/{@code hackedUnit} type annotations, a literal written as a {@code values} list, and the
 *       {@code classInstance} kinds written under their own {@code _type};</li>
 *   <li>what the engine keeps and compiles to the object a library function builds: a {@code qualifiedProperty} is
 *       a property access with arguments, an {@code aggregateValue} is {@code agg(...)}, a {@code tdsOlapRank} is
 *       {@code tds::func(...)}, and so on -- read as that call;</li>
 *   <li>what no Pure text means ({@code runtimeInstance}, {@code executionContextInstance},
 *       {@code alloySerializationConfig}, {@code whatever}, {@code unknownFunc}): refused by name.</li>
 * </ul>
 */
final class OlderSpecReader {

    private OlderSpecReader() {
    }

    private static final String PAIR = "meta::pure::functions::collection::pair";
    private static final String AGG = "meta::pure::functions::collection::agg";
    private static final String TDS_AGG = "meta::pure::tds::agg";
    private static final String TDS_COL = "meta::pure::tds::col";
    private static final String TDS_FUNC = "meta::pure::tds::func";
    private static final String NEW_UNIT = "newUnit";

    /** The {@code classInstance} kinds the engine also reads under their own {@code _type} ({@code ValueSpecification}'s
     *  subtypes for {@code ClassInstanceWrapper}). */
    private static final Set<String> WRAPPED = Set.of("path", "rootGraphFetchTree", "listInstance", "pair",
            "aggregateValue", "tdsAggregateValue", "tdsColumnInformation", "tdsSortInformation", "tdsOlapRank",
            "tdsOlapAggregation", "runtimeInstance", "executionContextInstance", "alloySerializationConfig");

    /** The literals the engine reads through {@code PrimitiveValueSpecification.customParsePrimitive}: each may be
     *  written as a {@code values} list, and its rule reads its {@code multiplicity} ({@link #valuesList}). */
    private static final Set<String> VALUES_LISTS = Set.of("integer", "float", "decimal", "boolean", "dateTime",
            "strictDate", "latestDate", "string");

    /** The value specifications whose {@code multiplicity} is their own (a variable's, a collection's size). */
    private static final Set<String> OWN_MULTIPLICITY = Set.of("var", "collection");

    /**
     * Today's rules and the older {@code _type}s' together, one table. Every one but those whose multiplicity is their
     * own, a literal's (read with its list), and a {@code classInstance} kind's under its own {@code _type} (read by a
     * strict class, which refuses one; so does this reader, through that kind's rule) is read as ONE value: a
     * {@code multiplicity} on it, which the engine reads and never uses, is accepted when it is {@code [1]}
     * ({@link Fields#oneValue}).
     */
    static Map<String, Function<Fields, ValueSpecification>> withOlder(
            Map<String, Function<Fields, ValueSpecification>> current) {
        Map<String, Function<Fields, ValueSpecification>> all = new LinkedHashMap<>(current);
        all.put("class", f -> ProtocolReader.pointer(f, false));
        all.put("enum", f -> ProtocolReader.pointer(f, false));
        all.put("mappingInstance", f -> ProtocolReader.pointer(f, false));
        all.put("databaseInstance", f -> ProtocolReader.pointer(f, false));
        all.put("primitiveType", OlderSpecReader::primitiveType);
        all.put("hackedClass", f -> hacked(f, false));
        all.put("hackedUnit", f -> hacked(f, true));
        all.put("qualifiedProperty", OlderSpecReader::qualifiedProperty);
        all.put("unitInstance", OlderSpecReader::unitInstance);
        all.put("whatever", f -> {
            throw noText("whatever", "the engine marks it 'should not be coming to the system'");
        });
        all.put("unknownFunc", f -> {
            throw noText("unknownFunc", "the engine marks it 'should not be coming to the system'");
        });
        for (String kind : WRAPPED) {
            all.put(kind, OlderSpecReader::wrapped);
        }
        for (Map.Entry<String, Function<Fields, ValueSpecification>> e : all.entrySet()) {
            String type = e.getKey();
            if (!OWN_MULTIPLICITY.contains(type) && !WRAPPED.contains(type) && !VALUES_LISTS.contains(type)) {
                Function<Fields, ValueSpecification> rule = e.getValue();
                e.setValue(f -> {
                    f.oneValue(type);
                    return rule.apply(f);
                });
            }
        }
        return java.util.Collections.unmodifiableMap(all);
    }

    // ---------------------------------------------------------------------
    // A literal written as a values list
    // ---------------------------------------------------------------------

    /**
     * {@code {"_type":"integer","values":[...]}}, the engine's older literal ({@code customParsePrimitive}): none is
     * an empty collection (with no position, as the engine makes it), one is the literal, more a collection of
     * position-free literals. Its {@code multiplicity}, which the engine never reads, must be the list's size. Before
     * all of it, a string's "Fix Empty Set Bug" ({@code CString.CStringDeserializer}): an empty list under an upper
     * bound of one is the empty string, with no position; it reads the upper bound alone, the lower may be missing.
     * {@code values} are read as the literal reads its value ({@code ProtocolReader.literalValue}); {@code hasValue},
     * whether a {@code value} was written beside them; {@code written}, the multiplicity's bounds as written.
     */
    static ValueSpecification valuesList(ProtocolReader.Literal kind, List<Object> values, boolean hasValue,
            ProtocolReader.@com.legend.base.Nullable Written written, @com.legend.base.Nullable SourceInfo pos,
            @com.legend.base.Nullable Boolean multiLine) {
        if (kind == ProtocolReader.Literal.STRING && values.isEmpty() && written != null && written.upper() != null
                && written.upper() == 1) {
            if (hasValue || multiLine != null) {
                throw Fields.refuse("an empty string written as an empty values list, with a '"
                        + (hasValue ? "value" : "multiLine") + "' beside it: no record carries it");
            }
            return new CString("");
        }
        if (hasValue) {
            throw Fields.refuse("a " + kind.wire + " with both 'value' and 'values': the engine reads 'values' alone");
        }
        Multiplicity m = written == null ? null : written.multiplicity();
        if (m != null && !m.equals(new Multiplicity.Concrete(values.size(), values.size()))) {
            throw Fields.refuse("a " + kind.wire + " list of " + values.size() + " with multiplicity " + m
                    + ": the engine ignores it, and the value is the list");
        }
        if (values.size() == 1) {
            // the one literal, with the rest of the object (its position; a string's multiLine) as written
            return ProtocolReader.literalOf(kind, values.get(0), pos, multiLine);
        }
        if (multiLine != null) {
            throw Fields.refuse("a string list of " + values.size() + " with a 'multiLine': no record carries it");
        }
        List<ValueSpecification> literals = new ArrayList<>(values.size());
        for (Object v : values) {
            literals.add(ProtocolReader.literalOf(kind, v, null, null));
        }
        return new PureCollection(literals, values.isEmpty() ? null : pos);
    }

    // ---------------------------------------------------------------------
    // A new of a class the engine's converter makes a call of
    // ---------------------------------------------------------------------

    /**
     * {@code ^BasicColumnSpecification(...)} as {@code col(...)}, {@code ^TdsOlapRank(...)} as {@code func(...)},
     * {@code ^AggregateValue(...)} as {@code agg(...)} and {@code ^Pair(...)} as {@code pair(...)}: the engine's
     * protocol converters ({@code CorePureProtocolExtension.getProtocolConverters}, ported, the reference checkout as
     * spec; backwards compatibility only, the user, 2026-09-27: old TDS is accepted, lite's own clients build with
     * the Relation API). The cursor is in the {@code new}'s parameters, past the first, the class (at {@code at0} in
     * the text), whose type {@code type} is one of these ({@link #CONVERTED}); the rest are read here, the call keeping
     * the {@code new}'s span. The converter reads the keys alone: the name and any parameter after the keys are passed.
     * (Until 2026-12-16 a walk of the whole JSON, {@code ProtocolUpgrade}, wrote the call into the JSON before it was
     * read.)
     */
    static ProtocolReader.Args converted(Fields f, String type, int at0) {
        JsonCursor c = f.value();
        boolean named = c.nextItem();
        if (named) {
            c.skip();
        }
        if (!named || !c.nextItem() || !"collection".equals(Fields.peekType(c))) {
            // the engine's converter casts the third argument to a collection (CorePureProtocolExtension) and fails
            throw Fields.refuseAt("a new of " + type + " whose keys are not a collection: the engine cannot read it",
                    c, at0);
        }
        Map<String, Long> keys = converterKeys(c);
        while (c.nextItem()) {
            c.skip();
        }
        return switch (type) {
            case "meta::pure::tds::BasicColumnSpecification", "BasicColumnSpecification" -> {
                List<ValueSpecification> ps = read(f, keyed(c, keys, "func", "lambda"),
                        keyed(c, keys, "name", "string"), keyed(c, keys, "documentation", "string"));
                String fControl = ps.size() == 3 ? "col_Function_1__String_1__String_1__BasicColumnSpecification_1_"
                        : "col_Function_1__String_1__BasicColumnSpecification_1_";
                yield (fn, ignored, pos) -> call(TDS_COL, fControl, ps, pos);
            }
            case "meta::pure::tds::TdsOlapRank", "TdsOlapRank" -> {
                List<ValueSpecification> ps = read(f, keyed(c, keys, "func", "lambda"));
                yield (fn, ignored, pos) -> call(TDS_FUNC, "func_FunctionDefinition_1__TdsOlapRank_1_", ps, pos);
            }
            case "meta::pure::functions::collection::AggregateValue", "AggregateValue" -> {
                List<ValueSpecification> ps = read(f, keyed(c, keys, "name", "string"),
                        keyed(c, keys, "mapFn", "lambda"), keyed(c, keys, "aggregateFn", "lambda"));
                if (ps.size() == 3) {
                    yield (fn, ignored, pos) -> call(TDS_AGG,
                            "agg_String_1__FunctionDefinition_1__FunctionDefinition_1__AggregateValue_1_", ps, pos);
                } else if (ps.size() == 2) {
                    yield (fn, ignored, pos) -> call(AGG,
                            "agg_FunctionDefinition_1__FunctionDefinition_1__AggregateValue_1_", ps, pos);
                }
                // the engine's converter's words, placed at the new's class as every refusal is placed (PR #322's
                // second audit, nit 1)
                throw Fields.refuseAt("Unexpected number of parameters values for AggregateValue, got " + ps.size(),
                        c, at0);
            }
            default -> {
                // Pair: an argument left out is an empty collection
                Long first = keys.get("first");
                Long second = keys.get("second");
                ValueSpecification a = first == null || first == Fields.NONE ? emptyCollection()
                        : f.at(first, "parameters", ProtocolReader::valueSpec);
                ValueSpecification b = second == null || second == Fields.NONE ? emptyCollection()
                        : f.at(second, "parameters", ProtocolReader::valueSpec);
                yield (fn, ignored, pos) -> new AppliedFunction(PAIR, List.of(a, b), List.of(), pos, false, false,
                        false, false, "pair_U_1__V_1__Pair_1_", null);
            }
        };
    }

    /** The classes the engine's converter turns a {@code new} of into a call. */
    static final Set<String> CONVERTED = Set.of("meta::pure::tds::BasicColumnSpecification",
            "BasicColumnSpecification", "meta::pure::tds::TdsOlapRank", "TdsOlapRank",
            "meta::pure::functions::collection::AggregateValue", "AggregateValue",
            "meta::pure::functions::collection::Pair", "Pair");

    /** The older pointers the engine reads as a {@code PackageableElementPtr} before its converter runs. */
    private static final Set<String> CONVERTER_POINTERS = Set.of("class", "enum", "mappingInstance",
            "databaseInstance");

    /**
     * {@code new}'s type, its first parameter, the value the cursor is at, peeked (the cursor back where it was): a
     * generic type's first argument, or a packageable element -- today's pointer or an older one ({@code class},
     * {@code enum}, ...; {@code primitiveType}'s {@code name} first), as the engine's readers make each a pointer
     * before the converter sees it.
     */
    static @com.legend.base.Nullable String newType(JsonCursor c) {
        String t = Fields.peekType(c);
        if (t == null) {
            return null;
        }
        if (CONVERTER_POINTERS.contains(t) || "packageableElementPtr".equals(t)) {
            return Fields.peek(c, "fullPath");
        }
        if ("primitiveType".equals(t)) {
            String name = Fields.peek(c, "name");
            return name != null ? name : Fields.peek(c, "fullPath");
        }
        if (!"genericTypeInstance".equals(t)) {
            return null;
        }
        // genericType.typeArguments[0].rawType, a packageableType: its fullPath
        long here = c.mark();
        String out = null;
        if (field(c, "genericType") && field(c, "typeArguments") && c.kind() == JsonCursor.ARRAY) {
            c.enterArray();
            if (c.nextItem() && field(c, "rawType") && "packageableType".equals(Fields.peekType(c))) {
                out = Fields.peek(c, "fullPath");
            }
        }
        c.reset(here);
        return out;
    }

    /** The cursor, at an object, moved to its field {@code key}'s value: false when it is no object or has no such
     *  field (the cursor then inside it, for the caller to reset). */
    private static boolean field(JsonCursor c, String key) {
        if (c.kind() != JsonCursor.OBJECT) {
            return false;
        }
        c.enterObject();
        for (String k; (k = c.nextKey()) != null; c.skip()) {
            if (k.equals(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The converter's keys, the collection the cursor is at, read: each key's name and where its expression is
     * ({@link Fields#NONE} when written as none), the first of a name winning, as the converter finds it. An item
     * that is no key expression is passed, as the converter passes it.
     */
    private static Map<String, Long> converterKeys(JsonCursor c) {
        Map<String, Long> out = new HashMap<>();
        c.enterObject();
        for (String k; (k = c.nextKey()) != null; ) {
            if (!k.equals("values") || c.kind() != JsonCursor.ARRAY) {
                c.skip();
                continue;
            }
            out.clear();
            c.enterArray();
            while (c.nextItem()) {
                if (c.kind() != JsonCursor.OBJECT) {
                    c.skip();
                    continue;
                }
                c.enterObject();
                String name = null;
                long expression = Fields.NONE;
                for (String f; (f = c.nextKey()) != null; ) {
                    if (f.equals("key")) {
                        name = c.kind() == JsonCursor.OBJECT ? keyName(c) : skipped(c);
                    } else if (f.equals("expression") && c.kind() != JsonCursor.NULL) {
                        expression = c.mark();
                        c.skip();
                    } else {
                        if (f.equals("expression")) {
                            expression = Fields.NONE;
                        }
                        c.skip();
                    }
                }
                if (name != null) {
                    out.putIfAbsent(name, expression);
                }
            }
        }
        return out;
    }

    /** A key's name, the object the cursor is at: a string literal's value, or the older literal's one-item
     *  {@code values}; null for any other. */
    private static @com.legend.base.Nullable String keyName(JsonCursor c) {
        String value = null;
        String values = null;
        c.enterObject();
        for (String k; (k = c.nextKey()) != null; ) {
            if (k.equals("value")) {
                value = c.kind() == JsonCursor.STRING ? c.string() : skipped(c);
            } else if (k.equals("values") && c.kind() == JsonCursor.ARRAY) {
                values = null;
                c.enterArray();
                for (int i = 0; c.nextItem(); i++) {
                    String one = c.kind() == JsonCursor.STRING ? c.string() : skipped(c);
                    values = i == 0 ? one : null;
                }
            } else {
                if (k.equals("values")) {
                    values = null;
                }
                c.skip();
            }
        }
        return value != null ? value : values;
    }

    private static @com.legend.base.Nullable String skipped(JsonCursor c) {
        c.skip();
        return null;
    }

    /** Where the expression under key {@code key} is, when of {@code _type} {@code type}; {@link Fields#NONE} when
     *  it is not, or there is none. */
    private static long keyed(JsonCursor c, Map<String, Long> keys, String key, String type) {
        Long at = keys.get(key);
        if (at == null || at == Fields.NONE) {
            return Fields.NONE;
        }
        long here = c.mark();
        c.reset(at);
        String t = Fields.peekType(c);
        c.reset(here);
        return type.equals(t) ? at : Fields.NONE;
    }

    /** The expressions at {@code at}, those there are, each read as any value. */
    private static List<ValueSpecification> read(Fields f, long... at) {
        List<ValueSpecification> out = new ArrayList<>(at.length);
        for (long a : at) {
            if (a != Fields.NONE) {
                out.add(f.at(a, "parameters", ProtocolReader::valueSpec));
            }
        }
        return out;
    }

    /** The converter's call of {@code function}. */
    private static AppliedFunction call(String function, String fControl, List<ValueSpecification> params,
            @com.legend.base.Nullable SourceInfo pos) {
        return new AppliedFunction(function, params, List.of(), pos, false, false, false, false, fControl, null);
    }

    /** {@code {"_type":"collection","values":[]}}, the converter's empty argument, as the reader reads it. */
    private static ValueSpecification emptyCollection() {
        return new PureCollection(new ArrayList<>(), null);
    }

    /** Whether the {@code func} the cursor is at is a {@code new} of a type the engine's converter makes a call of
     *  ({@link #CONVERTED}), its first parameter peeked; the cursor back where it was. */
    static boolean isConverted(JsonCursor c) {
        long here = c.mark();
        String type = null;
        if (field(c, "parameters") && c.kind() == JsonCursor.ARRAY) {
            c.enterArray();
            if (c.nextItem()) {
                type = newType(c);
            }
        }
        c.reset(here);
        return type != null && CONVERTED.contains(type);
    }

    // ---------------------------------------------------------------------
    // Pointers and properties
    // ---------------------------------------------------------------------

    /**
     * Exactly one of two string fields ({@code a} and {@code b}, read), the engine's older and current names for one
     * thing; with both, the engine reads the first and drops the second, so both is refused.
     */
    static String oneOf(Fields f, String first, @com.legend.base.Nullable String a, String second,
            @com.legend.base.Nullable String b) {
        if (a != null) {
            if (b != null) {
                throw Fields.refuse(f.where() + " has both '" + first + "' and '" + second
                        + "': the engine reads '" + first + "' and drops the other");
            }
            return a;
        }
        if (b == null) {
            throw Fields.refuse(f.where() + " has no '" + second + "'");
        }
        return b;
    }

    /** {@code primitiveType}: a pointer to the type its {@code name} (older) or {@code fullPath} names. */
    private static ValueSpecification primitiveType(Fields f) {
        String name = null;
        String fullPath = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "name" -> name = f.str();
                case "fullPath" -> fullPath = f.str();
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        return new PackageableElementPtr(oneOf(f, "name", name, "fullPath", fullPath), pos);
    }

    /** {@code hackedClass} ({@code fullPath}) and {@code hackedUnit} ({@code unitType}, older, or {@code fullPath}):
     *  the {@code @Type} annotation they name ({@link SpecIslandReader#annotation}). */
    private static ValueSpecification hacked(Fields f, boolean unit) {
        String unitType = null;
        String fullPath = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "unitType" -> {
                    if (!unit) {
                        throw f.unknown();
                    }
                    unitType = f.str();
                }
                case "fullPath" -> fullPath = f.str();
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        String path = unit ? oneOf(f, "unitType", unitType, "fullPath", fullPath) : f.need(fullPath, "fullPath");
        return SpecIslandReader.annotation(path, pos);
    }

    /**
     * {@code qualifiedProperty}: the engine compiles it exactly as a property access with arguments
     * ({@code ValueSpecificationBuilder.visit(AppliedQualifiedProperty)}, {@code processProperty}); its
     * {@code class} (the receiver's class) is kept, as a property's is.
     */
    private static ValueSpecification qualifiedProperty(Fields f) {
        String ownerClass = null;
        List<ValueSpecification> params = null;
        String name = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "class" -> ownerClass = f.str();
                case "parameters" -> params = f.list(ProtocolReader::valueSpec);
                case "qualifiedProperty" -> name = f.str();
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        return ProtocolReader.propertyAccess(f.need(name, "qualifiedProperty"), f.need(params, "parameters"), pos,
                ownerClass);
    }

    /**
     * {@code unitInstance}, a quantity of a unit: what the grammar spells {@code 5 Mass~Kilogram} and parses to its
     * constructor {@code newUnit(Mass~Kilogram, 5)} (SpecParser's unit literal); the number is a position-free
     * integer or float literal, as it is written.
     */
    private static ValueSpecification unitInstance(Fields f) {
        String unit = null;
        Json.Num value = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "unitType" -> unit = f.str();
                case "unitValue" -> {
                    if (f.kind() != JsonCursor.NUMBER) {
                        int at = f.value().offset();
                        throw Fields.refuseAt("a unitInstance whose unitValue is not a number: "
                                + Fields.abbreviate(f.value()), f.value(), at);
                    }
                    value = f.number();
                }
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        String u = f.need(unit, "unitType");
        if (u.indexOf('~') < 0) {
            throw Fields.refuse("a unitInstance whose unitType '" + u + "' names no unit (no '~')");
        }
        Json.Num n = f.need(value, "unitValue");
        ValueSpecification number = n.isInteger() ? ProtocolReader.integer(n, null) : ProtocolReader.floating(n, null);
        return new AppliedFunction(NEW_UNIT, List.of(new PackageableElementPtr(u), number), List.of(), pos);
    }

    // ---------------------------------------------------------------------
    // classInstance kinds
    // ---------------------------------------------------------------------

    /**
     * A {@code classInstance} kind written under its own {@code _type} ({@code ClassInstanceWrapper}). The engine
     * never sees that {@code _type} (Jackson takes it to pick the reader), so the kind is the first of its field
     * tests, in its order; the rest of the object is that kind's value, and its span the instance's.
     */
    private static ValueSpecification wrapped(Fields f) {
        String kind = kindOf(f.keysAhead());
        SourceInfo pos = f.spanAhead();
        return SpecIslandReader.wrappedKind(kind, f).at(pos);
    }

    /** {@code ClassInstanceWrapper.ClassInstanceWrapperDeserializer}'s field tests, first match wins. */
    private static String kindOf(Set<String> f) {
        if (f.contains("path")) {
            return "path";
        }
        if (f.contains("class")) {
            return "rootGraphFetchTree";
        }
        if (f.contains("values") || f.isEmpty() || (f.size() == 1 && f.contains("sourceInformation"))) {
            return "listInstance";
        }
        if (f.contains("first")) {
            return "pair";
        }
        if (f.contains("mapFn")) {
            return f.contains("name") ? "tdsAggregateValue" : "aggregateValue";
        }
        if (f.contains("columnFn")) {
            return "tdsColumnInformation";
        }
        if (f.contains("direction")) {
            return "tdsSortInformation";
        }
        if (f.contains("function")) {
            return f.contains("columnName") ? "tdsOlapAggregation" : "tdsOlapRank";
        }
        if (f.contains("runtime")) {
            return "runtimeInstance";
        }
        if (f.contains("executionContext")) {
            return "executionContextInstance";
        }
        if (f.contains("typeKeyName")) {
            return "alloySerializationConfig";
        }
        throw Fields.refuse("an older classInstance none of whose fields names its kind (the engine: NOT SUPPORTED): "
                + f);
    }

    /** The value of each older {@code classInstance} kind, read as the call that builds the same object. */
    static final Map<String, SpecIslandReader.Kind> KINDS = Map.ofEntries(
            Map.entry("listInstance", new SpecIslandReader.Kind("listInstance", OlderSpecReader::listInstance)),
            Map.entry("pair", new SpecIslandReader.Kind("pair", OlderSpecReader::pair)),
            Map.entry("aggregateValue", new SpecIslandReader.Kind("aggregateValue", v -> aggregate(v, false))),
            Map.entry("tdsAggregateValue", new SpecIslandReader.Kind("tdsAggregateValue", v -> aggregate(v, true))),
            Map.entry("tdsColumnInformation",
                    new SpecIslandReader.Kind("tdsColumnInformation", OlderSpecReader::columnInformation)),
            Map.entry("tdsSortInformation",
                    new SpecIslandReader.Kind("tdsSortInformation", OlderSpecReader::sortInformation)),
            Map.entry("tdsOlapRank", new SpecIslandReader.Kind("tdsOlapRank", v -> olap(v, false))),
            Map.entry("tdsOlapAggregation", new SpecIslandReader.Kind("tdsOlapAggregation", v -> olap(v, true))),
            Map.entry("runtimeInstance", new SpecIslandReader.Kind("runtimeInstance", v -> {
                throw noText("runtimeInstance", "the engine's printers write nothing for it");
            })),
            Map.entry("executionContextInstance", new SpecIslandReader.Kind("executionContextInstance", v -> {
                throw noText("executionContextInstance", "the engine's printers write nothing for it");
            })),
            Map.entry("alloySerializationConfig", new SpecIslandReader.Kind("alloySerializationConfig", v -> {
                throw noText("alloySerializationConfig", "the engine's printers cannot write it");
            })));

    /** {@code PureList}: {@code list([...])}, the {@code List} the library's {@code list} builds. */
    private static SpecIslandReader.Spanned listInstance(Fields v) {
        List<ValueSpecification> values = null;
        SourceInfo own = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "values" -> values = v.list(ProtocolReader::valueSpec);
                case "sourceInformation" -> own = v.span();
                default -> throw v.unknown();
            }
        }
        List<ValueSpecification> vs = values == null ? List.of() : values;
        SourceInfo inner = own;
        return pos -> {
            StoreReader.sameSpan(pos, inner, "listInstance");
            return AppliedFunction.list(new PureCollection(vs), pos);
        };
    }

    /** {@code Pair}: {@code pair(first, second)} (the engine's own {@code ^Pair(...)} converter's call). */
    private static SpecIslandReader.Spanned pair(Fields v) {
        ValueSpecification first = null;
        ValueSpecification second = null;
        SourceInfo own = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "first" -> first = ProtocolReader.valueSpec(v.value());
                case "second" -> second = ProtocolReader.valueSpec(v.value());
                case "sourceInformation" -> own = v.span();
                default -> throw v.unknown();
            }
        }
        ValueSpecification a = v.need(first, "first");
        ValueSpecification b = v.need(second, "second");
        SourceInfo inner = own;
        return pos -> {
            StoreReader.sameSpan(pos, inner, "pair");
            return call(PAIR, pos, a, b);
        };
    }

    /** {@code AggregateValue}: {@code agg(mapFn, aggregateFn)}; {@code TDSAggregateValue}: {@code tds::agg(name, ...)}. */
    private static SpecIslandReader.Spanned aggregate(Fields v, boolean tds) {
        String name = null;
        LambdaFunction map = null;
        LambdaFunction agg = null;
        SourceInfo own = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "name" -> {
                    if (!tds) {
                        throw v.unknown();
                    }
                    name = v.str();
                }
                case "mapFn" -> map = ProtocolReader.lambda(v.value());
                case "aggregateFn" -> agg = ProtocolReader.lambda(v.value());
                case "sourceInformation" -> own = v.span();
                default -> throw v.unknown();
            }
        }
        String n = tds ? v.need(name, "name") : null;
        LambdaFunction m = v.need(map, "mapFn");
        LambdaFunction a = v.need(agg, "aggregateFn");
        SourceInfo inner = own;
        String what = v.where();
        return pos -> {
            StoreReader.sameSpan(pos, inner, what);
            return n == null ? call(AGG, pos, m, a) : call(TDS_AGG, pos, new CString(n), m, a);
        };
    }

    /** {@code TDSColumnInformation}: {@code tds::col(columnFn, name)}, the {@code BasicColumnSpecification} it builds. */
    private static SpecIslandReader.Spanned columnInformation(Fields v) {
        String name = null;
        LambdaFunction fn = null;
        SourceInfo own = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "name" -> name = v.str();
                case "columnFn" -> fn = ProtocolReader.lambda(v.value());
                case "sourceInformation" -> own = v.span();
                default -> throw v.unknown();
            }
        }
        String n = v.need(name, "name");
        LambdaFunction f = v.need(fn, "columnFn");
        SourceInfo inner = own;
        return pos -> {
            StoreReader.sameSpan(pos, inner, "tdsColumnInformation");
            return call(TDS_COL, pos, f, new CString(n));
        };
    }

    /** {@code TDSSortInformation}: {@code tds::asc(column)} or {@code tds::desc(column)}, by its direction. */
    private static SpecIslandReader.Spanned sortInformation(Fields v) {
        String column = null;
        String direction = null;
        SourceInfo own = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "column" -> column = v.str();
                case "direction" -> direction = v.str();
                case "sourceInformation" -> own = v.span();
                default -> throw v.unknown();
            }
        }
        String col = v.need(column, "column");
        String dir = v.need(direction, "direction");
        String function = switch (dir) {
            case "ASC" -> "meta::pure::tds::asc";
            case "DESC" -> "meta::pure::tds::desc";
            default -> throw Fields.refuse("a tdsSortInformation direction '" + dir
                    + "': SortDirection has ASC and DESC");
        };
        SourceInfo inner = own;
        return pos -> {
            StoreReader.sameSpan(pos, inner, "tdsSortInformation");
            return call(function, pos, new CString(col));
        };
    }

    /** {@code TdsOlapRank}: {@code tds::func(function)}; {@code TdsOlapAggregation}: {@code tds::func(columnName, function)}. */
    private static SpecIslandReader.Spanned olap(Fields v, boolean aggregation) {
        String column = null;
        LambdaFunction fn = null;
        SourceInfo own = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "columnName" -> {
                    if (!aggregation) {
                        throw v.unknown();
                    }
                    column = v.str();
                }
                case "function" -> fn = ProtocolReader.lambda(v.value());
                case "sourceInformation" -> own = v.span();
                default -> throw v.unknown();
            }
        }
        String col = aggregation ? v.need(column, "columnName") : null;
        LambdaFunction f = v.need(fn, "function");
        SourceInfo inner = own;
        String what = v.where();
        return pos -> {
            StoreReader.sameSpan(pos, inner, what);
            return col == null ? call(TDS_FUNC, pos, f) : call(TDS_FUNC, pos, new CString(col), f);
        };
    }

    private static AppliedFunction call(String function, @com.legend.base.Nullable SourceInfo pos,
            ValueSpecification... params) {
        return new AppliedFunction(function, List.of(params), List.of(), pos);
    }

    private static IllegalArgumentException noText(String kind, String why) {
        return Fields.refuse("an older '" + kind + "' value specification: no Pure text means it (" + why
                + "), so lite has no record for it");
    }
}
