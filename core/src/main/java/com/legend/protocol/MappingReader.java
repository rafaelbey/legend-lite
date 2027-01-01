// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * The {@code ###Mapping} element read back -- the mirror of {@link MappingEmitter#mapping}: the envelope,
 * association mappings, includes, enumeration mappings, the legacy {@code tests} and the
 * {@code testSuites} ({@link MappingTestReader}); class mappings read in {@link ClassMappingReader}. Each object is
 * one switch over its fields ({@link Fields}).
 *
 * <p>Not on the wire, so absent on read: the substitutions of an include with more than one {@code src->tgt} pair (the engine records neither path
 * then); a single pair is its own substitution.
 */
final class MappingReader {

    private MappingReader() {
    }

    /** A list older JSON leaves out is empty where the engine's {@code Mapping} starts it empty (all but
     *  {@code classMappings}). */
    static Protocol.Element mapping(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PAssociationMapping> associations = null;
        List<Protocol.PClassMapping> classMappings = null;
        List<Protocol.PEnumerationMapping> enumerations = null;
        List<Protocol.PMappingInclude> includes = null;
        List<Protocol.PMappingTestSuite> suites = null;
        List<Protocol.PLegacyMappingTest> tests = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "associationMappings" -> associations = w.list(MappingReader::associationMapping);
                case "classMappings" -> classMappings = w.list(ClassMappingReader::classMapping);
                case "enumerationMappings" -> enumerations = w.objects("enumeration mapping",
                        MappingReader::enumerationMapping);
                case "includedMappings" -> includes = w.objects("mapping include", MappingReader::include);
                case "testSuites" -> suites = w.nonEmpty(w.list(MappingTestReader::suite));
                case "tests" -> tests = w.list(MappingTestReader::legacyTest);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PMapping(w.need(pkg, "package"), w.need(name, "name"), orEmpty(associations),
                w.need(classMappings, "classMappings"), orEmpty(enumerations), orEmpty(includes), orEmpty(suites),
                orEmpty(tests), pos);
    }

    // ---------------------------------------------------------------------
    // Association mappings
    // ---------------------------------------------------------------------

    /** The reader rule for each association-mapping {@code _type}. */
    private static final Map<String, Function<Fields, Protocol.PAssociationMapping>> ASSOCIATIONS = Map.of(
            "functionAssociation", MappingReader::functionAssociation,
            "relational", MappingReader::relationalAssociation,
            "xStore", w -> storelessAssociation(w, true),
            "modelJoin", w -> storelessAssociation(w, false));

    private static Protocol.PAssociationMapping associationMapping(JsonCursor c) {
        Fields w = Fields.open(c, "association mapping");
        return w.read(ASSOCIATIONS, w.type(), "association mapping");
    }

    /** An association mapping's association: the bare path in older JSON. */
    private static Protocol.PPointer association(Fields w) {
        return DomainReader.pointer(w.value(), "ASSOCIATION");
    }

    private static Protocol.PAssociationMapping functionAssociation(Fields w) {
        Protocol.PPointer association = null;
        LambdaFunction lambda = null;
        PackageableElementPtr ptr = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "association" -> association = association(w);
                case "bodyLambda" -> lambda = ProtocolReader.lambda(w.value());
                case "function" -> ptr = elementPointer(w, "a function association");
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        if ((ptr == null) == (lambda == null)) {
            throw Fields.refuse("a function association is EITHER a function or a body lambda");
        }
        return new Protocol.PFunctionAssociationMapping(w.need(association, "association"), ptr, lambda, pos);
    }

    /** The field's value, a value specification that must be an element pointer ({@code what}'s function). */
    static PackageableElementPtr elementPointer(Fields w, String what) {
        if (ProtocolReader.valueSpec(w.value()) instanceof PackageableElementPtr p) {
            return p;
        }
        throw Fields.refuse(what + " whose function is not an element pointer");
    }

    private static Protocol.PAssociationMapping relationalAssociation(Fields w) {
        Protocol.PPointer association = null;
        String id = null;
        List<Protocol.PRelAssocPropertyMapping> lines = null;
        List<String> stores = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "association" -> association = association(w);
                case "id" -> id = w.str();
                case "propertyMappings" -> lines = w.objects("relational association property mapping",
                        MappingReader::relAssocProperty);
                // none when older JSON leaves them out, as the engine's AssociationMapping
                case "stores" -> stores = w.strings();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PRelAssociationMapping(w.need(association, "association"), id,
                w.need(lines, "propertyMappings"), orEmpty(stores), pos);
    }

    /** An xStore association mapping (its property mappings) or a model join (its join condition): no stores. */
    private static Protocol.PAssociationMapping storelessAssociation(Fields w, boolean xStore) {
        Protocol.PPointer association = null;
        String id = null;
        boolean stores = false;
        List<Protocol.PXStorePropertyMapping> lines = null;
        ValueSpecification join = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "association" -> association = association(w);
                case "id" -> id = w.str();
                case "stores" -> {
                    w.emptyArray();
                    stores = true;
                }
                case "propertyMappings" -> {
                    if (!xStore) {
                        throw w.unknown();
                    }
                    lines = w.objects("xStore property mapping", MappingReader::xStoreProperty);
                }
                case "joinCondition" -> {
                    if (xStore) {
                        throw w.unknown();
                    }
                    join = ProtocolReader.valueSpec(w.value());
                }
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(stores, "stores");
        Protocol.PPointer a = w.need(association, "association");
        return xStore ? new Protocol.PXStoreAssociationMapping(a, id, w.need(lines, "propertyMappings"), pos)
                : new Protocol.PModelJoinAssociationMapping(a, id, w.need(join, "joinCondition"), pos);
    }

    /** {@code {[class,] property, sourceInformation}}: the property an association line names. */
    private record Property(@com.legend.base.Nullable String owner, String property,
            @com.legend.base.Nullable SourceInfo span) {
    }

    private static Property property(Fields p) {
        String owner = null;
        String property = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "class" -> owner = p.str();
                case "property" -> property = p.str();
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new Property(owner, p.need(property, "property"), pos);
    }

    /**
     * A relational association side: the property carries no class on the grammar's wire; older JSON writes the
     * property's owner class, which the engine's compiler resolves the property on -- kept.
     */
    private static Protocol.PRelAssocPropertyMapping relAssocProperty(Fields w) {
        w.type("relationalPropertyMapping");
        Property p = null;
        Protocol.PRelOp op = null;
        String source = null;
        String target = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "property" -> p = w.obj(MappingReader::property);
                case "relationalOperation" -> op = StoreReader.relOp(w.value());
                case "source" -> source = w.str();
                case "target" -> target = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        Property prop = w.need(p, "property");
        return new Protocol.PRelAssocPropertyMapping(prop.property(), prop.span(),
                w.need(op, "relationalOperation"), source, target, pos, prop.owner());
    }

    /** An xStore side: its cross expression is a span-less parameterless lambda. */
    private static Protocol.PXStorePropertyMapping xStoreProperty(Fields w) {
        w.type("xStorePropertyMapping");
        Property p = null;
        List<ValueSpecification> cross = null;
        String source = null;
        String target = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "property" -> p = w.obj(MappingReader::property);
                case "crossExpression" -> cross = ClassMappingReader.bareLambda(w.value(), "xStore cross expression");
                case "source" -> source = w.str();
                case "target" -> target = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        Property prop = w.need(p, "property");
        if (prop.owner() == null) {
            throw w.refuseHere(w.where() + ".property has no 'class'");
        }
        return new Protocol.PXStorePropertyMapping(prop.owner(), prop.property(), prop.span(),
                w.need(cross, "crossExpression"), w.need(source, "source"), w.need(target, "target"), pos);
    }

    // ---------------------------------------------------------------------
    // Includes and enumeration mappings
    // ---------------------------------------------------------------------

    /**
     * An include. Older JSON leaves the {@code _type} out (the engine's {@code MappingInclude} defaults it to a
     * mapping include) and names the included mapping by package and name ({@code MappingIncludeMapping}'s
     * deprecated {@code includedMappingPackage}/{@code includedMappingName}, joined by its getter); the engine
     * discards a {@code createdFromExplicitType}, so it is refused.
     */
    private static Protocol.PMappingInclude include(Fields w) {
        String type = w.type();
        boolean dataSpace = "mappingIncludeDataSpace".equals(type);
        if (!dataSpace && type != null && !"mappingIncludeMapping".equals(type)) {
            throw w.refuseHere("no reader rule for mapping include _type '" + type + "'");
        }
        String includedDataSpace = null;
        String path = null;
        String pkg = null;
        String name = null;
        String src = null;
        String tgt = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals("sourceInformation")) {
                pos = w.span();
            } else if (dataSpace) {
                if (!k.equals("includedDataSpace")) {
                    throw w.unknown();
                }
                includedDataSpace = w.str();
            } else {
                switch (k) {
                    case "includedMapping" -> path = w.str();
                    case "includedMappingPackage" -> pkg = w.str();
                    case "includedMappingName" -> name = w.str();
                    case "sourceDatabasePath" -> src = w.str();
                    case "targetDatabasePath" -> tgt = w.str();
                    default -> throw w.unknown();
                }
            }
        }
        if (dataSpace) {
            return new Protocol.PMappingInclude(null, w.need(includedDataSpace, "includedDataSpace"), null, null,
                    List.of(), pos);
        }
        List<Protocol.PStoreSubstitution> subs = src != null && tgt != null
                ? List.of(new Protocol.PStoreSubstitution(src, tgt)) : List.of();
        return new Protocol.PMappingInclude(includedMapping(w, path, pkg, name), null, src, tgt, subs, pos);
    }

    private static String includedMapping(Fields w, @com.legend.base.Nullable String path,
            @com.legend.base.Nullable String pkg, @com.legend.base.Nullable String name) {
        if (pkg == null && name == null) {
            return w.need(path, "includedMapping");
        }
        if (path != null || pkg == null || name == null) {
            throw Fields.refuse("a mapping include with " + (path != null ? "both its path and the older package and"
                    + " name: the engine reads the path and drops the others" : "half of the older package and name"));
        }
        return pkg + "::" + name;
    }

    /** An enum value mapping read, and whether its source values read the mapping's {@code sourceType}. */
    private record ValueMapping(Protocol.PEnumValueMapping mapping, boolean readsSourceType) {
    }

    /**
     * An enumeration mapping. Older JSON writes the enumeration as a bare path, and (protocol 1.10) a
     * {@code sourceType} that says how to read the source values ({@code EnumerationMapping}'s deprecated,
     * read-only field); written after the values, they are read again by it.
     */
    private static Protocol.PEnumerationMapping enumerationMapping(Fields w) {
        String id = null;
        Protocol.PPointer enumeration = null;
        String sourceType = null;
        List<ValueMapping> values = null;
        long valuesAt = Fields.NONE;
        String readBy = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "id" -> id = w.str();
                case "enumeration" -> enumeration = DomainReader.pointer(w.value(), "ENUMERATION");
                case "sourceType" -> sourceType = w.str();
                case "enumValueMappings" -> {
                    valuesAt = w.value().mark();
                    readBy = sourceType;
                    values = valueMappings(w, sourceType);
                }
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        if (valuesAt != Fields.NONE && !java.util.Objects.equals(readBy, sourceType)) {
            // the sourceType written after the values: they are read again by it
            String type = sourceType;
            values = w.at(valuesAt, "enumValueMappings", c -> valueMappings(w, type));
        }
        List<ValueMapping> read = w.need(values, "enumValueMappings");
        List<Protocol.PEnumValueMapping> mappings = new ArrayList<>(read.size());
        boolean readsSourceType = false;
        for (ValueMapping v : read) {
            mappings.add(v.mapping());
            readsSourceType |= v.readsSourceType();
        }
        if (sourceType != null && !readsSourceType) {
            // no value mapping reads it: the engine drops it (decision C refuses that)
            throw Fields.refuse("an enumeration mapping's sourceType '" + sourceType + "' that none of its values"
                    + " reads: the engine drops it");
        }
        return new Protocol.PEnumerationMapping(id, w.need(enumeration, "enumeration"), mappings, pos);
    }

    private static List<ValueMapping> valueMappings(Fields w, @com.legend.base.Nullable String sourceType) {
        return w.objects("enum value mapping", v -> enumValueMapping(v, sourceType));
    }

    private static ValueMapping enumValueMapping(Fields w, @com.legend.base.Nullable String sourceType) {
        String value = null;
        EnumSourceValues.Read sources = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "enumValue" -> value = w.str();
                case "sourceValues" -> sources = EnumSourceValues.read(w, sourceType);
                default -> throw w.unknown();
            }
        }
        EnumSourceValues.Read s = w.need(sources, "sourceValues");
        return new ValueMapping(new Protocol.PEnumValueMapping(w.need(value, "enumValue"), s.values()),
                s.readsSourceType());
    }

    /** A source value: a string, an integer (a long, as the parser holds it), or an enum value reference. */
    static Protocol.PEnumSourceValue sourceValue(JsonCursor c) {
        Fields w = Fields.open(c, "enum source value");
        String type = w.type();
        boolean string = "stringSourceValue".equals(type);
        boolean integer = "integerSourceValue".equals(type);
        boolean enumValue = "enumSourceValue".equals(type);
        if (!string && !integer && !enumValue) {
            throw w.refuseHere("no reader rule for enum source value _type '" + type + "'");
        }
        return w.read(x -> {
            String enumeration = null;
            Object value = null;
            for (String k; (k = x.next()) != null; ) {
                if (k.equals("value")) {
                    value = integer ? (Object) x.lng() : x.str();
                } else if (enumValue && k.equals("enumeration")) {
                    enumeration = x.str();
                } else {
                    throw x.unknown();
                }
            }
            Object v = x.need(value, "value");
            return new Protocol.PEnumSourceValue(enumValue ? x.need(enumeration, "enumeration") : null, v);
        });
    }
}
