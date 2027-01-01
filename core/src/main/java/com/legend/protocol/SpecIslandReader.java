// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CDate;
import com.legend.protocol.spec.CInteger;
import com.legend.protocol.spec.CLatestDate;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.ColSpec;
import com.legend.protocol.spec.ColSpecArray;
import com.legend.protocol.spec.EnumValue;
import com.legend.protocol.spec.Gql;
import com.legend.protocol.spec.GqlIsland;
import com.legend.protocol.spec.GraphFetchLiteral;
import com.legend.protocol.spec.IslandLanguage;
import com.legend.protocol.spec.KeyExpression;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.NewInstance;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.PathLiteral;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.SqlIsland;
import com.legend.protocol.spec.TdsLiteral;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;
import com.legend.values.PureDateLiteral;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The value specifications with a wire shape of their own, read back -- part of {@link ProtocolReader}
 * (one reader), split by size: the {@code classInstance} islands ({@code #>{..}#}, graph fetch, column
 * specs, paths, SQL/GraphQL/TDS), the {@code genericTypeInstance} annotation and {@code ^X(...)}. Each
 * rule mirrors the {@link ProtocolEmitter} rule of the same name.
 */
final class SpecIslandReader {

    private SpecIslandReader() {
    }

    /** The {@code Class} type every {@code ^X(...)} instantiates on the wire. */
    private static final String CLASS = "meta::pure::metamodel::type::Class";

    /** A {@code classInstance}'s value, read: its record, made once the instance's span is read (written before or
     *  after the value). */
    @FunctionalInterface
    interface Spanned {
        ValueSpecification at(@com.legend.base.Nullable SourceInfo pos);
    }

    /** A {@code classInstance} kind's reader: the name a refusal gives its value, and the rule reading it. */
    record Kind(String where, Function<Fields, Spanned> rule) {
    }

    /** The reader for each {@code classInstance} {@code type} on the wire: today's islands, then the older kinds
     *  ({@link OlderSpecReader#KINDS}). */
    private static final Map<String, Kind> CLASS_INSTANCES = withOlderKinds(Map.of(
            ">", new Kind("table reference", SpecIslandReader::tableReference),
            "P", new Kind("data product accessor", SpecIslandReader::dataProductAccessor),
            "I", new Kind("ingest accessor", SpecIslandReader::ingestAccessor),
            "rootGraphFetchTree", new Kind("graph fetch tree", SpecIslandReader::graphFetchTree),
            "colSpec", new Kind("colSpec", SpecIslandReader::colSpec),
            "colSpecArray", new Kind("colSpecArray", SpecIslandReader::colSpecArray),
            "path", new Kind("path", SpecIslandReader::path),
            "GQL", new Kind("GraphQL document", SpecIslandReader::gql),
            "TDS", new Kind("TDS island", SpecIslandReader::tds)));

    private static Map<String, Kind> withOlderKinds(Map<String, Kind> islands) {
        Map<String, Kind> all = new java.util.LinkedHashMap<>(islands);
        for (IslandLanguage language : IslandLanguage.values()) {
            all.put(language.opener(), new Kind(language.opener() + " island", v -> queryIsland(language, v)));
        }
        all.putAll(OlderSpecReader.KINDS);
        return java.util.Collections.unmodifiableMap(all);
    }

    /** A query-text island of {@code language} ({@link IslandLanguage}): {@code {"<text key>": ...}}, and for a
     *  language that takes one, {@code "profile": ...} when the island names one, one of the language's closed set. */
    private static Spanned queryIsland(IslandLanguage language, Fields w) {
        String text = null;
        String profile = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals(language.textKey())) {
                text = w.str();
            } else if (language.profiled() && k.equals("profile")) {
                profile = w.str();
            } else {
                throw w.unknown();
            }
        }
        String t = w.need(text, language.textKey());
        String p = profile;
        if (p != null) {
            String unknown = language.unknownProfile(p);
            if (unknown != null) {
                throw Fields.refuse(unknown);
            }
        }
        return pos -> new SqlIsland(t, pos, language, p);
    }

    private static Spanned tds(Fields w) {
        String text = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals("tdsString")) {
                text = w.str();
            } else {
                throw w.unknown();
            }
        }
        String t = w.need(text, "tdsString");
        return pos -> TdsLiteral.of(t, pos);
    }

    private static Spanned gql(Fields w) {
        Gql.Document document = GqlReader.document(w);
        return pos -> new GqlIsland(document, pos);
    }

    private static Spanned path(Fields w) {
        ValueSpecification path = pathLiteral(w);
        return pos -> path;
    }

    /** {@code classInstance}: its {@code type} names the kind of its {@code value} ({@link #CLASS_INSTANCES}). */
    static ValueSpecification classInstance(Fields f) {
        Instance i = instance(f, false);
        return i.value().at(i.pos());
    }

    /**
     * A {@code classInstance} as a let's value ({@link ProtocolReader.LetValue}): a column spec's outer span is the
     * let's, its value keeping its own (the let-value form, as the engine writes it and the emitter writes it back
     * from the let); any other kind as anywhere.
     */
    static ProtocolReader.LetValue letClassInstance(Fields f) {
        Instance i = instance(f, true);
        ValueSpecification v = i.value().at(i.pos());
        return "colSpec".equals(i.type()) ? new ProtocolReader.LetValue(v, (ColSpec) v, i.pos())
                : new ProtocolReader.LetValue(v, null, null);
    }

    private record Instance(String type, @com.legend.base.Nullable SourceInfo pos, Spanned value) {
    }

    /** A {@code classInstance}'s fields: its value is read once its type is, after it as the wire writes it; written
     *  before it, the value is passed and read then ({@link Fields#hold}). */
    private static Instance instance(Fields f, boolean let) {
        String type = null;
        SourceInfo pos = null;
        Spanned value = null;
        long held = Fields.NONE;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "type" -> type = f.str();
                case "sourceInformation" -> pos = f.span();
                case "value" -> {
                    if (type != null) {
                        value = kind(f.value(), type, let);
                        held = Fields.NONE;
                    } else {
                        held = f.hold();
                        value = null;
                    }
                }
                default -> throw f.unknown();
            }
        }
        String t = f.need(type, "type");
        if (held != Fields.NONE) {
            value = f.at(held, "value", c -> kind(c, t, let));
        }
        return new Instance(t, pos, f.need(value, "value"));
    }

    /** A {@code classInstance}'s value of the kind {@code type} names, the cursor at it. */
    private static Spanned kind(JsonCursor c, String type, boolean let) {
        Kind kind = CLASS_INSTANCES.get(type);
        if (kind == null) {
            throw Fields.refuseAt(Fields.noRule("classInstance type", type), c, c.offset());
        }
        Fields v = Fields.open(c, kind.where());
        if (let && type.equals("colSpec")) {
            ColSpec cs = v.read(SpecIslandReader::colSpecValue);
            return pos -> cs;
        }
        return v.read(kind.rule());
    }

    /** An older {@code classInstance} kind written under its own {@code _type} ({@link OlderSpecReader}): the object,
     *  {@code f}, is its value; a graph fetch tree's {@code _type} is the one already read. */
    static Spanned wrappedKind(String kind, Fields f) {
        if (kind.equals("rootGraphFetchTree")) {
            return graphFetchTreeFields(f);
        }
        return java.util.Objects.requireNonNull(CLASS_INSTANCES.get(kind)).rule().apply(f);
    }

    /**
     * {@code #>{db.schema.T}#}: the database, then the rest of the path as the pos-less table-name
     * string the island parse synthesises (the emitter's discriminator); the store-only form has one
     * path element. Outer and inner spans are one span.
     */
    private static Spanned tableReference(Fields w) {
        List<String> path = null;
        SourceInfo own = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "path" -> path = w.strings();
                case "sourceInformation" -> own = w.span();
                default -> throw w.unknown();
            }
        }
        List<String> p = w.need(path, "path");
        if (p.isEmpty()) {
            throw Fields.refuse("a table reference with an empty path");
        }
        SourceInfo inner = own;
        return pos -> {
            sameSpan(pos, inner, "table reference");
            return AppliedFunction.tableReference(p.get(0), p.size() == 1 ? null
                    : String.join(".", p.subList(1, p.size())), pos);
        };
    }

    /**
     * {@code #P{product.accessPoint}#}: legend-studio's {@code V1_DataProductAccessor} ({@code
     * dataProductAccessorModelSchema}, read at {@code d0dd7ee}), its {@code path} the product's full name then the
     * access point's id, its {@code parameters} each value's text ({@link AccessPointValues}). The span is the
     * instance's alone.
     */
    private static Spanned dataProductAccessor(Fields w) {
        List<String> path = null;
        List<String> parameters = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "path" -> path = w.strings();
                case "parameters" -> parameters = w.strings();
                default -> throw w.unknown();
            }
        }
        List<String> p = w.need(path, "path");
        if (p.size() != 2) {
            throw Fields.refuse("a data product accessor's path is the product and the access point, not " + p);
        }
        List<ValueSpecification> values = new ArrayList<>();
        for (String text : w.need(parameters, "parameters")) {
            try {
                values.add(AccessPointValues.one(text));
            } catch (IllegalArgumentException e) {
                throw Fields.refuse("the access point read " + p + ": " + e.getMessage());
            }
        }
        return pos -> new com.legend.protocol.spec.DataProductAccessor(p.get(0), p.get(1), values, pos);
    }

    /**
     * {@code #I{ingest.DATASET}#}: legend-studio's {@code V1_IngestDefinitionAccessor} ({@code
     * ingestAccessorModelSchema}, read at {@code d0dd7ee}), its {@code path} the ingest's full name then the
     * dataset's. As Studio reads it, the {@code accessorQualifier} says what is read, and {@code metadata} only where
     * there is none (JSON written before the qualifier existed). The span is the instance's alone.
     */
    private static Spanned ingestAccessor(Fields w) {
        List<String> path = null;
        boolean metadata = false;
        String word = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "path" -> path = w.strings();
                case "metadata" -> metadata = w.bool();
                case "accessorQualifier" -> word = w.strOrNull();
                default -> throw w.unknown();
            }
        }
        List<String> p = w.need(path, "path");
        if (p.size() != 2) {
            throw Fields.refuse("an ingest accessor's path is the ingest and the dataset, not " + p);
        }
        com.legend.protocol.spec.IngestAccessor.Qualifier qualifier;
        try {
            qualifier = word != null ? com.legend.protocol.spec.IngestAccessor.Qualifier.of(word)
                    : metadata ? com.legend.protocol.spec.IngestAccessor.Qualifier.METADATA : null;
        } catch (IllegalArgumentException e) {
            throw Fields.refuse("the ingest accessor " + p + ": " + e.getMessage());
        }
        return pos -> new com.legend.protocol.spec.IngestAccessor(p.get(0), p.get(1), qualifier, pos);
    }

    static void sameSpan(@com.legend.base.Nullable SourceInfo outer, @com.legend.base.Nullable SourceInfo inner,
            String what) {
        if (!java.util.Objects.equals(outer, inner)) {
            throw Fields.refuse(what + ": the outer span " + outer + " is not the value's " + inner);
        }
    }

    // ---------------------------------------------------------------------
    // ^X(...)
    // ---------------------------------------------------------------------

    /**
     * A {@code new}'s parameters, the func's field (the cursor at them): {@code ^X<T|m>(k=v, ...)} on the wire is
     * {@code func new} over [a span-less {@code Class<X>} type instance (X's type and multiplicity arguments ride
     * inside), a span-less empty string, a span-less collection of {@code keyExpression}s], read back to the parser's
     * {@code new(X, NewInstance)}. Older JSON (the engine's Pure-side serializer) names the class with a pointer,
     * writes the name as a literal of any form, and a single key expression without its collection: the same
     * {@code ^X(...)}, which the engine compiles alike. A {@code new} of one of the classes the engine's converter
     * makes a call of is that call ({@link OlderSpecReader#converted}); a {@code new} of any other shape, or with
     * other than three parameters, is read as written. The class is peeked first; the keys are read as a new's
     * before the parameters' number is known, and read as written when it is not three.
     */
    static ProtocolReader.Args newArgs(Fields f) {
        JsonCursor c = f.array();
        if (!c.nextItem()) {
            return ProtocolReader.plain(new ArrayList<>(0));
        }
        int at0 = c.offset();
        long m0 = c.mark();
        String newType = OlderSpecReader.newType(c);
        String classKind = Fields.peekType(c);
        c.skip();
        if (newType != null && OlderSpecReader.CONVERTED.contains(newType)) {
            return OlderSpecReader.converted(f, newType, at0);
        }
        boolean ours = "genericTypeInstance".equals(classKind);
        boolean older = classKind != null && OLDER_CLASS_POINTERS.contains(classKind);
        if (!ours && !older) {
            return asWritten(f, c, true, m0);
        }
        if (!c.nextItem()) {
            return asWritten(f, c, false, m0);
        }
        long m1 = c.mark();
        c.skip();
        if (!c.nextItem()) {
            return asWritten(f, c, false, m0, m1);
        }
        long m2 = c.mark();
        List<NewInstance.KeyBinding> keys = null;
        IllegalArgumentException refused = null;
        try {
            String where = "new " + newType;
            keys = older && "keyExpression".equals(Fields.peekType(c))
                    ? List.of(Fields.open(c, "keyExpression").read(SpecIslandReader::keyBinding))
                    : keyBindings(c, where);
        } catch (IllegalArgumentException r) {
            // a new's keys, read before the parameters' number is known: their refusal kept for a new of three, else
            // passed, the keys then read as any value. Every refusal is caught, a fault of the JSON's own grammar too,
            // and that one is thrown again at once: the skip below reads the keys' value again from its start, checked
            // as Json.parse checks it (the third audit of PR #322, its nit 4, 2026-12-16)
            refused = r;
            c.reset(m2);
            c.skip();
        }
        if (c.nextItem()) {
            List<ValueSpecification> params = new ArrayList<>(4);
            params.add(f.at(m0, "parameters", ProtocolReader::valueSpec));
            params.add(f.at(m1, "parameters", ProtocolReader::valueSpec));
            params.add(f.at(m2, "parameters", ProtocolReader::valueSpec));
            do {
                params.add(ProtocolReader.valueSpec(c));
            } while (c.nextItem());
            return ProtocolReader.plain(params);
        }
        // a new of three: the class, the name, then the keys, each refused as the engine refuses it
        NewClass x;
        if (ours) {
            x = f.at(m0, "parameters", SpecIslandReader::newClass);
            f.at(m1, "parameters", n -> emptyName(n, ""));
        } else {
            if (!(f.at(m0, "parameters", ProtocolReader::valueSpec) instanceof PackageableElementPtr cls)
                    || cls.pos() != null || cls.fullPath().indexOf('~') >= 0) {
                throw Fields.refuseAt("an older new whose class is not a span-less class pointer", c, at0);
            }
            if (!(f.at(m1, "parameters", ProtocolReader::valueSpec) instanceof CString name)
                    || !name.value().isEmpty() || name.pos() != null) {
                throw Fields.refuseAt("an older new of " + cls.fullPath()
                        + " whose name is not a span-less empty string", c, at0);
            }
            x = new NewClass(cls.fullPath(), List.of(), List.of());
        }
        if (refused != null) {
            throw refused;
        }
        List<NewInstance.KeyBinding> k = java.util.Objects.requireNonNull(keys);
        return (fn, fControl, pos) -> new AppliedFunction(AppliedFunction.NEW, List.of(
                new PackageableElementPtr(x.name()), new NewInstance(x.name(), x.typeArgs(), x.mults(), k)),
                List.of(), pos).withWrittenDetails(fControl, null);
    }

    /** A {@code new}'s parameters read as written: those passed (at {@code passed}), then, when the array goes on
     *  ({@code more}), the rest. */
    private static ProtocolReader.Args asWritten(Fields f, JsonCursor c, boolean more, long... passed) {
        List<ValueSpecification> params = new ArrayList<>(passed.length + 2);
        for (long m : passed) {
            params.add(f.at(m, "parameters", ProtocolReader::valueSpec));
        }
        while (more && c.nextItem()) {
            params.add(ProtocolReader.valueSpec(c));
        }
        return ProtocolReader.plain(params);
    }

    /** The pointers an older {@code new} names its class with. */
    private static final java.util.Set<String> OLDER_CLASS_POINTERS = java.util.Set.of("packageableElementPtr", "class");

    /** {@code new}'s class: X, and X's type and multiplicity arguments. */
    private record NewClass(String name, List<TypeExpression> typeArgs, List<String> mults) {
    }

    /** {@code new}'s span-less {@code Class<X>} type instance, the cursor at it. */
    private static NewClass newClass(JsonCursor c) {
        return Fields.open(c, "new's class").read(ti -> {
            ti.type("genericTypeInstance");
            NewClass x = null;
            for (String k; (k = ti.next()) != null; ) {
                if (k.equals("genericType")) {
                    x = ti.obj(SpecIslandReader::classType);
                } else {
                    throw ti.unknown();
                }
            }
            return ti.need(x, "genericType");
        });
    }

    /** {@code Class<X>}: no multiplicity arguments or values, the {@code Class} raw type, X its one argument. */
    private static NewClass classType(Fields gt) {
        boolean multArgs = false;
        boolean values = false;
        boolean raw = false;
        NewClass x = null;
        for (String k; (k = gt.next()) != null; ) {
            switch (k) {
                case "multiplicityArguments" -> {
                    gt.emptyArray();
                    multArgs = true;
                }
                case "typeVariableValues" -> {
                    gt.emptyArray();
                    values = true;
                }
                case "rawType" -> {
                    gt.obj(r -> rawPath(r, CLASS));
                    raw = true;
                }
                case "typeArguments" -> {
                    List<NewClass> args = gt.objects("new's X", SpecIslandReader::classArgument);
                    if (args.size() != 1) {
                        throw Fields.refuse("new's Class<X> has " + args.size() + " type arguments");
                    }
                    x = args.get(0);
                }
                default -> throw gt.unknown();
            }
        }
        gt.need(multArgs, "multiplicityArguments");
        gt.need(values, "typeVariableValues");
        gt.need(raw, "rawType");
        return gt.need(x, "typeArguments");
    }

    /** {@code new}'s X: its raw type's path, its type and multiplicity arguments, no values. */
    private static NewClass classArgument(Fields inner) {
        List<String> mults = null;
        String name = null;
        List<TypeExpression> typeArgs = null;
        boolean values = false;
        for (String k; (k = inner.next()) != null; ) {
            switch (k) {
                case "multiplicityArguments" -> mults = inner.list(
                        c -> ProtocolReader.multiplicityText(ProtocolReader.multiplicity(c)));
                case "rawType" -> name = inner.obj(r -> rawPath(r, null));
                case "typeArguments" -> typeArgs = inner.list(ProtocolReader::genericType);
                case "typeVariableValues" -> {
                    inner.emptyArray();
                    values = true;
                }
                default -> throw inner.unknown();
            }
        }
        inner.need(values, "typeVariableValues");
        return new NewClass(inner.need(name, "rawType"), inner.need(typeArgs, "typeArguments"),
                inner.need(mults, "multiplicityArguments"));
    }

    /** A span-less {@code packageableType}'s path, {@code expected} when given. */
    private static String rawPath(Fields raw, @com.legend.base.Nullable String expected) {
        raw.type("packageableType");
        String path = null;
        for (String k; (k = raw.next()) != null; ) {
            if (!k.equals("fullPath")) {
                throw raw.unknown();
            }
            if (expected != null) {
                raw.constant(expected);
                path = expected;
            } else {
                path = raw.str();
            }
        }
        return raw.need(path, "fullPath");
    }

    /** {@code new}'s span-less name argument, the cursor at it: {@code ""} in ###Pure, {@code "dummy"} in model data. */
    static String emptyName(JsonCursor c, String expected) {
        return Fields.open(c, "new's name").read(s -> {
            boolean type = false;
            boolean value = false;
            for (String k; (k = s.next()) != null; ) {
                switch (k) {
                    case "_type" -> {
                        s.constant("string");
                        type = true;
                    }
                    case "value" -> {
                        s.constant(expected);
                        value = true;
                    }
                    default -> throw s.unknown();
                }
            }
            s.need(type, "_type");
            s.need(value, "value");
            return expected;
        });
    }

    /** {@code new}'s span-less collection of {@code keyExpression}s, the cursor at it. */
    static List<NewInstance.KeyBinding> keyBindings(JsonCursor c, String where) {
        return Fields.open(c, where + " key collection").read(k -> {
            boolean type = false;
            List<NewInstance.KeyBinding> out = null;
            Multiplicity m = null;
            for (String key; (key = k.next()) != null; ) {
                switch (key) {
                    case "_type" -> {
                        k.constant("collection");
                        type = true;
                    }
                    case "values" -> out = k.objects("keyExpression", SpecIslandReader::keyBinding);
                    case "multiplicity" -> m = ProtocolReader.multiplicity(k.value());
                    default -> throw k.unknown();
                }
            }
            k.need(type, "_type");
            List<NewInstance.KeyBinding> keys = k.need(out, "values");
            ProtocolReader.multiplicityOfSize(k.need(m, "multiplicity"), keys.size(), where + " keys");
            return keys;
        });
    }

    /**
     * {@code {"_type":"keyExpression","add":false,"expression":v,"key":{"_type":"string","value":k}}};
     * {@code add} is false on the JSON the engine's parser writes (its walker never sets it) and true for {@code +=}
     * at lite's dialect (S89), which the engine's compiler reads; an absent expression is {@code package=::}
     * (the root package, which the engine drops whole).
     */
    private static NewInstance.KeyBinding keyBinding(Fields k) {
        boolean type = false;
        Boolean add = null;
        Multiplicity m = null;
        ValueSpecification expression = null;
        ValueSpecification key = null;
        for (String f; (f = k.next()) != null; ) {
            switch (f) {
                case "_type" -> {
                    k.constant("keyExpression");
                    type = true;
                }
                case "add" -> add = k.bool();
                // older JSON: a [1] multiplicity the engine ignores, and the key written as a literal of any form
                case "multiplicity" -> m = ProtocolReader.multiplicity(k.value());
                case "expression" -> expression = ProtocolReader.valueSpec(k.value());
                case "key" -> key = ProtocolReader.valueSpec(k.value());
                default -> throw k.unknown();
            }
        }
        k.need(type, "_type");
        boolean isAdd = k.need(add, "add");
        if (m != null && !m.equals(ProtocolReader.ONE)) {
            throw Fields.refuse("a keyExpression with multiplicity " + m);
        }
        if (!(k.need(key, "key") instanceof CString name) || name.pos() != null || name.multiLine()) {
            throw Fields.refuse("a keyExpression whose key is not a span-less string");
        }
        ValueSpecification value = expression == null ? new PackageableElementPtr("::") : expression;
        return new NewInstance.KeyBinding(name.value(), new KeyExpression(value, isAdd, false));
    }

    // ---------------------------------------------------------------------
    // @Type
    // ---------------------------------------------------------------------

    /**
     * {@code @Type}: a {@code genericTypeInstance} spanning {@code @..type}. A UNIT type ({@code ~} in its
     * name) loses its rawType span on the wire and the annotation's span is the name's.
     */
    static ValueSpecification typeInstance(Fields w) {
        String fullPath = null;
        TypeExpression type = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "fullPath" -> fullPath = w.str();
                case "genericType" -> type = w.obj(g -> ProtocolReader.genericType(g, false));
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        if (fullPath != null) {
            // the older form, the type by name: the engine reads it first and drops a genericType beside it
            if (type != null) {
                throw Fields.refuse("a genericTypeInstance with both 'fullPath' and 'genericType': the engine reads"
                        + " 'fullPath' and drops the other");
            }
            return annotation(fullPath, pos);
        }
        TypeExpression t = w.need(type, "genericType");
        // a relation shape, as the parser reads its two spellings (leg 8 step 2): `@(x:String, ...)` is a bare
        // relationType rawType, the annotation's span the shape's too; `@Relation<(x:String, ...)>` (the name as
        // spelled, its simple name Relation) the packageable type over one relation type argument
        if (t instanceof TypeExpression.RelationType bare) {
            return new com.legend.protocol.spec.TypeAnnotation.RelationShape(shapeColumns(bare), null, pos, pos);
        }
        if (t instanceof TypeExpression.Generic g
                && com.legend.protocol.spec.TypeAnnotation.RelationShape.spelledRelation(g.name())
                && g.arguments().size() == 1
                && g.arguments().get(0) instanceof TypeExpression.RelationType rel
                && g.multiplicityArguments().isEmpty() && g.typeVariableValues().isEmpty()) {
            return new com.legend.protocol.spec.TypeAnnotation.RelationShape(shapeColumns(rel), g.name(), g.pos(),
                    pos);
        }
        if (t instanceof TypeExpression.NameRef n && n.name().indexOf('~') >= 0) {
            if (n.pos() != null) {
                throw Fields.refuse("a unit type annotation whose rawType carries a span: " + n.name());
            }
            return ProtocolReader.named(new TypeExpression.NameRef(n.name(), pos), pos);
        }
        return ProtocolReader.named(t, pos);
    }

    /** A relation type's columns as a shape's: each column's type the annotation the parser makes of it. */
    private static List<com.legend.protocol.spec.TypeAnnotation.RelationShape.Column> shapeColumns(
            TypeExpression.RelationType rel) {
        List<com.legend.protocol.spec.TypeAnnotation.RelationShape.Column> out = new ArrayList<>(rel.columns().size());
        for (TypeExpression.Column c : rel.columns()) {
            out.add(new com.legend.protocol.spec.TypeAnnotation.RelationShape.Column(c.name(),
                    new com.legend.protocol.spec.TypeAnnotation.Named(c.type()), c.multiplicity(), c.pos()));
        }
        return out;
    }

    /**
     * {@code @Type} named by its path alone, as the engine's older shapes give it ({@code hackedClass},
     * {@code hackedUnit}, a {@code genericTypeInstance} with a {@code fullPath}): the engine builds the annotation
     * with a span-less raw type, which is how a unit's always reads ({@link #typeInstance}).
     */
    static ValueSpecification annotation(String path, @com.legend.base.Nullable SourceInfo pos) {
        TypeExpression.NameRef name = new TypeExpression.NameRef(path, path.indexOf('~') >= 0 ? pos : null);
        return ProtocolReader.named(name, pos);
    }

    // ---------------------------------------------------------------------
    // Column specs
    // ---------------------------------------------------------------------

    /** {@code ~name}: the outer and value spans are one span -- except as a let's value ({@link #letClassInstance}). */
    private static Spanned colSpec(Fields v) {
        ColSpec cs = colSpecValue(v);
        return pos -> {
            sameSpan(pos, cs.pos(), "colSpec " + cs.name());
            return cs;
        };
    }

    private static Spanned colSpecArray(Fields w) {
        List<ColSpec> specs = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals("colSpecs")) {
                specs = w.objects("colSpec", SpecIslandReader::colSpecValue);
            } else {
                throw w.unknown();
            }
        }
        List<ColSpec> s = w.need(specs, "colSpecs");
        return pos -> new ColSpecArray(s, pos);
    }

    /** A column spec's value: its lambdas or its declared type, name, span, annotations. */
    private static ColSpec colSpecValue(Fields v) {
        LambdaFunction l1 = null;
        LambdaFunction l2 = null;
        TypeExpression gt = null;
        Multiplicity m = null;
        String name = null;
        SourceInfo pos = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "function1" -> l1 = ProtocolReader.lambda(v.value());
                case "function2" -> l2 = ProtocolReader.lambda(v.value());
                case "genericType" -> gt = v.obj(g -> ProtocolReader.genericType(g, false));
                case "multiplicity" -> m = ProtocolReader.multiplicity(v.value());
                case "name" -> name = v.str();
                case "sourceInformation" -> pos = v.span();
                case "stereotypes" -> stereotypes = v.objects("stereotype", DomainReader::stereotype);
                case "taggedValues" -> taggedValues = v.objects("tagged value", DomainReader::taggedValue);
                default -> throw v.unknown();
            }
        }
        if (m != null && gt == null) {
            throw Fields.refuse("a column spec with a multiplicity and no type");
        }
        return new ColSpec(v.need(name, "name"), l1, l2, null, List.of(), false, pos, gt, m,
                stereotypes == null ? List.of() : stereotypes, taggedValues == null ? List.of() : taggedValues);
    }

    // ---------------------------------------------------------------------
    // Graph fetch
    // ---------------------------------------------------------------------

    /**
     * {@code #{Root {a, k {b}}}#}: the value's span is the class-name token (the outer one may be a
     * let's); each property node spans its name token. The wire cannot tell {@code prop()} from
     * {@code prop} (both carry no parameters), so a node is parenthesized exactly when it has arguments. A list
     * the JSON leaves out is empty, as the engine's classes default it ({@code GraphFetchTree},
     * {@code PropertyGraphFetchTree}): older JSON writes only what is there.
     */
    private static Spanned graphFetchTree(Fields root) {
        root.type("rootGraphFetchTree");
        return graphFetchTreeFields(root);
    }

    private static Spanned graphFetchTreeFields(Fields root) {
        String cls = null;
        List<GraphFetchLiteral.Node> subTrees = null;
        List<GraphFetchLiteral.SubTypeNode> subTypes = null;
        SourceInfo pos = null;
        for (String k; (k = root.next()) != null; ) {
            switch (k) {
                case "class" -> cls = root.str();
                case "subTrees" -> subTrees = root.objects("graph fetch subtree", SpecIslandReader::graphNode);
                case "subTypeTrees" -> subTypes = root.objects("graph fetch subtype tree",
                        SpecIslandReader::graphSubType);
                case "sourceInformation" -> pos = root.span();
                default -> throw root.unknown();
            }
        }
        GraphFetchLiteral tree = new GraphFetchLiteral(root.need(cls, "class"),
                subTrees == null ? new ArrayList<>() : subTrees, subTypes == null ? new ArrayList<>() : subTypes, pos);
        // the value's span is its own: the outer one may be a let's
        return outer -> tree;
    }

    private static GraphFetchLiteral.Node graphNode(Fields n) {
        n.type("propertyGraphFetchTree");
        List<ValueSpecification> args = null;
        String property = null;
        SourceInfo pos = null;
        String alias = null;
        String subType = null;
        List<GraphFetchLiteral.Node> subTrees = null;
        for (String k; (k = n.next()) != null; ) {
            switch (k) {
                // the engine's grammar refuses ->subType below the root; so does lite's
                case "subTypeTrees" -> n.emptyArray();
                case "parameters" -> args = n.list(SpecIslandReader::graphArg);
                case "property" -> property = n.str();
                case "sourceInformation" -> pos = n.span();
                case "alias" -> alias = n.str();
                case "subType" -> subType = n.str();
                case "subTrees" -> subTrees = n.objects("graph fetch subtree", SpecIslandReader::graphNode);
                default -> throw n.unknown();
            }
        }
        return new GraphFetchLiteral.Node(n.need(property, "property"), pos, args == null ? List.of() : args, alias,
                subType, subTrees == null ? new ArrayList<>() : subTrees);
    }

    /** A level's {@code ->subType(@X){...}} entry. */
    private static GraphFetchLiteral.SubTypeNode graphSubType(Fields n) {
        n.type("subTypeGraphFetchTree");
        String subTypeClass = null;
        SourceInfo pos = null;
        List<GraphFetchLiteral.Node> subTrees = null;
        for (String k; (k = n.next()) != null; ) {
            switch (k) {
                case "subTypeTrees" -> n.emptyArray();
                case "subTypeClass" -> subTypeClass = n.str();
                case "sourceInformation" -> pos = n.span();
                case "subTrees" -> subTrees = n.objects("graph fetch subtree", SpecIslandReader::graphNode);
                default -> throw n.unknown();
            }
        }
        return new GraphFetchLiteral.SubTypeNode(n.need(subTypeClass, "subTypeClass"), pos,
                subTrees == null ? new ArrayList<>() : subTrees);
    }

    /**
     * A graph node's call argument, the cursor at it, back to the expression the grammar parses -- the mirror of the
     * emitter's {@code gftParam}: a date is always {@code dateTime} and keeps its {@code %}; an enum is
     * a real {@code enumValue} spanning the whole dotted path; a collection carries no span; a variable
     * spans its name without the dollar.
     */
    private static ValueSpecification graphArg(JsonCursor c) {
        Fields w = Fields.open(c, "graph-fetch argument");
        String type = w.type();
        if ("string".equals(type) || "integer".equals(type) || "boolean".equals(type) || "float".equals(type)) {
            return ProtocolReader.valueSpec(w, type);
        }
        return w.read(x -> graphArgOf(x, type));
    }

    private static ValueSpecification graphArgOf(Fields w, @com.legend.base.Nullable String type) {
        String value = null;
        String name = null;
        String fullPath = null;
        List<ValueSpecification> values = null;
        Multiplicity m = null;
        SourceInfo at = null;
        boolean date = "dateTime".equals(type);
        boolean enumValue = "enumValue".equals(type);
        boolean collection = "collection".equals(type);
        boolean variable = "var".equals(type);
        if (!date && !enumValue && !collection && !variable) {
            throw w.refuseHere("no reader rule for graph-fetch argument _type '" + type + "'");
        }
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "value" -> {
                    if (!date && !enumValue) {
                        throw w.unknown();
                    }
                    value = w.str();
                }
                case "fullPath" -> {
                    if (!enumValue) {
                        throw w.unknown();
                    }
                    fullPath = w.str();
                }
                case "name" -> {
                    if (!variable) {
                        throw w.unknown();
                    }
                    name = w.str();
                }
                case "values" -> {
                    if (!collection) {
                        throw w.unknown();
                    }
                    values = w.list(SpecIslandReader::graphArg);
                }
                case "multiplicity" -> {
                    if (!collection) {
                        throw w.unknown();
                    }
                    m = ProtocolReader.multiplicity(w.value());
                }
                case "sourceInformation" -> {
                    if (collection) {
                        throw w.unknown();
                    }
                    at = w.span();
                }
                default -> throw w.unknown();
            }
        }
        if (date) {
            String written = w.need(value, "value");
            if (!written.startsWith("%")) {
                throw Fields.refuse("a graph-fetch date argument without its '%': " + written);
            }
            String body = written.substring(1);
            return new CDate(PureDateLiteral.parse(body), body, at);
        }
        if (enumValue) {
            String path = w.need(fullPath, "fullPath");
            String v = w.need(value, "value");
            if (at == null) {
                return new EnumValue(path, v, null, null);
            }
            return new EnumValue(path, v,
                    new SourceInfo(at.sourceId(), at.startLine(), at.startColumn(),
                            at.startLine(), at.startColumn() + path.length() - 1),
                    new SourceInfo(at.sourceId(), at.endLine(),
                            at.endColumn() - v.length() + 1, at.endLine(), at.endColumn()));
        }
        if (collection) {
            List<ValueSpecification> vs = w.need(values, "values");
            ProtocolReader.multiplicityOfSize(w.need(m, "multiplicity"), vs.size(), "graph-fetch collection");
            return new PureCollection(vs);
        }
        String n = w.need(name, "name");
        return new Variable(n, null, null, at == null ? null
                : new SourceInfo(at.sourceId(), at.startLine(), at.startColumn() - 1, at.endLine(), at.endColumn()));
    }

    // ---------------------------------------------------------------------
    // Paths
    // ---------------------------------------------------------------------

    /** A path VALUE object alone (no classInstance wrapper), the cursor at it, as persistence's graphFetch slots embed
     *  it. */
    static ValueSpecification pathValue(JsonCursor c) {
        return Fields.open(c, "path").read(SpecIslandReader::pathLiteral);
    }

    /**
     * {@code #/Root/prop#}: every span on the wire is SHIFTED RIGHT by the literal's length (the
     * engine's island re-parse): for a literal at column {@code s} of length {@code len}, the value's
     * span is {@code [s+len, s+2*len+2]}, a segment's {@code [s+len+a-2, s+len+b-1]} over its 0-based
     * characters {@code [a, b]}, an argument's {@code [s+len+a-1, s+len+b-1]}. Read back here into the
     * literal's own column, length and offsets, and the desugared lambda the grammar builds. Without
     * spans the literal has no position (and every offset is 0). The segments are read once the span is.
     */
    private static ValueSpecification pathLiteral(Fields v) {
        String written = null;
        SourceInfo outer = null;
        String startType = null;
        long held = Fields.NONE;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "name" -> written = v.str();
                case "sourceInformation" -> outer = v.span();
                case "startType" -> startType = v.str();
                case "path" -> held = v.hold();
                default -> throw v.unknown();
            }
        }
        // an EMPTY name is no alias: older JSON writes it so, and the engine's library reads it so (tds.pure,
        // buildColumnNameOutOfPath: '' names the column by the last property); today's grammar leaves it out
        String alias = written == null || written.isEmpty() ? null : written;
        String start = v.need(startType, "startType");
        int len = 0;
        int base = 0;
        SourceInfo pos = null;
        if (outer != null) {
            if (outer.startLine() != outer.endLine()) {
                // the spans do not say where the literal's lines break: docs/PARKED_WORK_LEDGER.md PARK-22
                throw Fields.refuse("a multi-line path literal span " + outer);
            }
            len = outer.endColumn() - outer.startColumn() - 2;
            int s = outer.startColumn() - len;
            base = s + len;
            pos = new SourceInfo(outer.sourceId(), outer.startLine(), s, outer.startLine(), s + len - 1);
        }
        int at = base;
        boolean spanned = outer != null;
        // a list the JSON leaves out is empty, as the engine's Path and PropertyPathElement default it
        List<PathLiteral.Segment> segments = held == Fields.NONE ? List.of()
                : v.at(held, "path", c -> v.objects("path segment", s -> segment(s, at, spanned)));
        ValueSpecification body = new Variable("_path");
        boolean dated = false;
        for (PathLiteral.Segment seg : segments) {
            if (seg.args().isEmpty()) {
                body = new com.legend.protocol.spec.AppliedProperty(body, seg.name());
            } else {
                dated = true;
                List<ValueSpecification> args = new ArrayList<>();
                args.add(body);
                for (PathLiteral.PathArg a : seg.args()) {
                    args.add(argValue(a));
                }
                body = new AppliedFunction(seg.name(), args);
            }
        }
        LambdaFunction fn = new LambdaFunction(List.of(new Variable("_path",
                new TypeExpression.NameRef(start), null)), List.of(body));
        // one line: a multi-line span is refused above, and a literal without spans has no position
        return new PathLiteral(start, segments, fn, alias, dated, pos, len, List.of());
    }

    private static PathLiteral.Segment segment(Fields p, int base, boolean spanned) {
        p.type("propertyPath");
        List<PathLiteral.PathArg> args = null;
        SourceInfo s = null;
        String property = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "parameters" -> args = p.list(c -> pathArg(c, base, spanned));
                case "sourceInformation" -> s = p.span();
                case "property" -> property = p.str();
                default -> throw p.unknown();
            }
        }
        spanAsLiteral(s, spanned, "path segment");
        int innerStart = s == null ? 0 : s.startColumn() - base + 2;
        int innerEnd = s == null ? 0 : s.endColumn() - base + 1;
        return new PathLiteral.Segment(p.need(property, "property"), innerStart, innerEnd,
                args == null ? List.of() : args, false);
    }

    private static PathLiteral.PathArg pathArg(JsonCursor c, int base, boolean spanned) {
        Fields a = Fields.open(c, "path argument");
        String type = a.type();
        return a.read(x -> pathArgOf(x, type, base, spanned));
    }

    private static PathLiteral.PathArg pathArgOf(Fields a, @com.legend.base.Nullable String type, int base,
            boolean spanned) {
        if ("enumValue".equals(type)) {
            String fullPath = null;
            String value = null;
            for (String k; (k = a.next()) != null; ) {
                switch (k) {
                    case "fullPath" -> fullPath = a.str();
                    case "value" -> value = a.str();
                    default -> throw a.unknown();
                }
            }
            return new PathLiteral.PathArg.EnumArg(a.need(fullPath, "fullPath"), a.need(value, "value"));
        }
        if ("collection".equals(type)) {
            List<PathLiteral.PathArg> elements = null;
            Multiplicity m = null;
            for (String k; (k = a.next()) != null; ) {
                switch (k) {
                    case "values" -> elements = a.list(c -> pathArg(c, base, spanned));
                    case "multiplicity" -> m = ProtocolReader.multiplicity(a.value());
                    default -> throw a.unknown();
                }
            }
            List<PathLiteral.PathArg> es = a.need(elements, "values");
            ProtocolReader.multiplicityOfSize(a.need(m, "multiplicity"), es.size(), "path collection");
            return new PathLiteral.PathArg.CollectionArg(es);
        }
        boolean latest = "latestDate".equals(type);
        boolean integer = "integer".equals(type);
        if (!latest && !integer && !"dateTime".equals(type) && !"string".equals(type)) {
            throw a.refuseHere("no reader rule for a path argument of _type '" + type + "'");
        }
        String value = null;
        Long number = null;
        SourceInfo s = null;
        for (String k; (k = a.next()) != null; ) {
            switch (k) {
                case "value" -> {
                    if (latest) {
                        throw a.unknown();
                    }
                    if (integer) {
                        number = a.lng();
                    } else {
                        value = a.str();
                    }
                }
                case "sourceInformation" -> s = a.span();
                default -> throw a.unknown();
            }
        }
        spanAsLiteral(s, spanned, "path argument");
        int start = s == null ? 0 : s.startColumn() - base + 1;
        int end = s == null ? 0 : s.endColumn() - base + 1;
        if (latest) {
            return new PathLiteral.PathArg.Latest(start, end);
        }
        if (integer) {
            return new PathLiteral.PathArg.IntArg(a.need(number, "value"), start, end);
        }
        String v = a.need(value, "value");
        return "dateTime".equals(type) ? new PathLiteral.PathArg.DateArg(v, start, end)
                : new PathLiteral.PathArg.StrArg(v, start, end);
    }

    /**
     * A segment's or an argument's span, present exactly when its path literal's is: the record keeps
     * a part's position as an offset into the literal, so a part's span under a literal without one,
     * or none under a literal with one, cannot be written back as it came -- refused, never dropped.
     */
    private static void spanAsLiteral(@com.legend.base.Nullable SourceInfo s, boolean spanned, String what) {
        if ((s != null) != spanned) {
            throw Fields.refuse("a " + what + (s != null ? " with a span in a path literal without one"
                    : " without a span in a path literal with one"));
        }
    }

    /** A dated segment's argument as the expression the grammar parses it to. */
    private static ValueSpecification argValue(PathLiteral.PathArg a) {
        return switch (a) {
            case PathLiteral.PathArg.Latest l -> new CLatestDate();
            case PathLiteral.PathArg.DateArg d -> {
                String body = d.value().startsWith("%") ? d.value().substring(1) : d.value();
                yield new CDate(PureDateLiteral.parse(body), body, null);
            }
            case PathLiteral.PathArg.EnumArg e -> new EnumValue(e.fullPath(), e.value());
            case PathLiteral.PathArg.IntArg i -> new CInteger(i.value());
            case PathLiteral.PathArg.StrArg s -> new CString(s.value());
            case PathLiteral.PathArg.CollectionArg c -> {
                List<ValueSpecification> values = new ArrayList<>();
                for (PathLiteral.PathArg e : c.elements()) {
                    values.add(argValue(e));
                }
                yield new PureCollection(values);
            }
        };
    }
}
