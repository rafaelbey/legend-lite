// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Property mappings read back -- the mirror of {@link MappingEmitter#relPropertyMapping} (relational,
 * embedded, inline-embedded, otherwise-embedded) and of the pure and aggregation-aware property mapping
 * arms. The emitter writes several values twice (an embedded mapping's id as its class mapping's id and
 * its target, its span on both levels; an otherwise mapping's property on both levels): each pair must
 * agree, or there is no record that writes it. Each object is one switch over its fields ({@link Fields}).
 */
final class PropertyMappingReader {

    private PropertyMappingReader() {
    }

    /** {@code {[class,] property, sourceInformation}}: the property a mapping line names. */
    private record PropertyRef(@com.legend.base.Nullable String ownerClass, String property,
            @com.legend.base.Nullable SourceInfo span) {
    }

    private static PropertyRef property(Fields p) {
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
        return new PropertyRef(owner, p.need(property, "property"), pos);
    }

    /** {@code +prop: Type[m]} -- a mapping-local property: the field {@code localMappingProperty}'s object. */
    static Protocol.PLocalProp localProperty(Fields lp) {
        String type = null;
        Bounds bounds = null;
        SourceInfo pos = null;
        for (String k; (k = lp.next()) != null; ) {
            switch (k) {
                case "type" -> type = lp.str();
                case "multiplicity" -> bounds = lp.obj(PropertyMappingReader::bounds);
                case "sourceInformation" -> pos = lp.span();
                default -> throw lp.unknown();
            }
        }
        Bounds b = lp.need(bounds, "multiplicity");
        return new Protocol.PLocalProp(lp.need(type, "type"), b.lower(), b.upper(), pos);
    }

    /** A local property's multiplicity: its lower bound, and its upper bound when it has one. */
    private record Bounds(long lower, @com.legend.base.Nullable Long upper) {
    }

    private static Bounds bounds(Fields m) {
        Long lower = null;
        Long upper = null;
        for (String k; (k = m.next()) != null; ) {
            switch (k) {
                case "lowerBound" -> lower = m.lng();
                case "upperBound" -> upper = m.lng();
                default -> throw m.unknown();
            }
        }
        return new Bounds(m.need(lower, "lowerBound"), upper);
    }

    /** {@code "bindingTransformer":{"binding":fqn}}: the field's object. */
    static String bindingTransformer(Fields b) {
        String binding = null;
        for (String k; (k = b.next()) != null; ) {
            if (k.equals("binding")) {
                binding = b.str();
            } else {
                throw b.unknown();
            }
        }
        return b.need(binding, "binding");
    }

    // ---------------------------------------------------------------------
    // Relational
    // ---------------------------------------------------------------------

    /** The reader rule for each relational property-mapping {@code _type}. */
    private static final Map<String, Function<Fields, Protocol.PPropertyMapping>> RELATIONAL = Map.of(
            "relationalPropertyMapping", PropertyMappingReader::relationalLine,
            "embeddedPropertyMapping", PropertyMappingReader::embedded,
            "inlineEmbeddedPropertyMapping", PropertyMappingReader::inlineEmbedded,
            "otherwiseEmbeddedPropertyMapping", PropertyMappingReader::otherwiseEmbedded);

    /** A relational property mapping, the cursor at it. */
    static Protocol.PPropertyMapping relational(JsonCursor c) {
        Fields w = Fields.open(c, "relational property mapping");
        return w.read(RELATIONAL, w.type(), "relational property mapping");
    }

    private static Protocol.PPropertyMapping relationalLine(Fields w) {
        PropertyRef p = null;
        String binding = null;
        String enumMappingId = null;
        Protocol.PLocalProp local = null;
        Protocol.PRelOp op = null;
        String source = null;
        String target = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "property" -> p = w.obj(PropertyMappingReader::property);
                case "bindingTransformer" -> binding = w.obj(PropertyMappingReader::bindingTransformer);
                case "enumMappingId" -> enumMappingId = w.str();
                case "localMappingProperty" -> local = w.obj(PropertyMappingReader::localProperty);
                case "relationalOperation" -> op = StoreReader.relOp(w.value());
                case "source" -> source = w.str();
                case "target" -> target = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        PropertyRef prop = w.need(p, "property");
        return new Protocol.PRelPropertyMapping(prop.ownerClass(), binding, prop.property(), prop.span(),
                enumMappingId, local, w.need(op, "relationalOperation"), source, target, pos);
    }

    /** The {@code _type:"embedded"} class mapping an embedded line nests: id, primary key, lines, span. */
    private record Embedded(@com.legend.base.Nullable String id, List<Protocol.PRelOp> primaryKey,
            List<Protocol.PPropertyMapping> lines, @com.legend.base.Nullable SourceInfo span,
            @com.legend.base.Nullable String embeddedClass) {
    }

    /** Older JSON writes the embedded set's {@code class} (the engine's compiler maps the set to it): kept. */
    private static Embedded embeddedClassMapping(Fields c) {
        c.type("embedded");
        boolean root = false;
        String embeddedClass = null;
        String id = null;
        List<Protocol.PRelOp> primaryKey = null;
        List<Protocol.PPropertyMapping> lines = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "root" -> {
                    c.constant(false);
                    root = true;
                }
                case "class" -> embeddedClass = c.str();
                case "id" -> id = c.str();
                case "primaryKey" -> primaryKey = c.list(StoreReader::relOp);
                case "propertyMappings" -> lines = c.list(PropertyMappingReader::relational);
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        c.need(root, "root");
        return new Embedded(id, c.need(primaryKey, "primaryKey"), c.need(lines, "propertyMappings"), pos,
                embeddedClass);
    }

    /** {@code prop[k] ( lines )}: one id (class mapping id, line id, target) and one span on both levels. */
    private static Protocol.PPropertyMapping embedded(Fields w) {
        Embedded cm = null;
        String id = null;
        String target = null;
        PropertyRef p = null;
        SourceInfo span = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "classMapping" -> cm = w.obj(PropertyMappingReader::embeddedClassMapping);
                case "id" -> id = w.str();
                case "target" -> target = w.str();
                case "property" -> p = w.obj(PropertyMappingReader::property);
                case "sourceInformation" -> span = w.span();
                default -> throw w.unknown();
            }
        }
        Embedded e = w.need(cm, "classMapping");
        if (!java.util.Objects.equals(e.id(), id) || !java.util.Objects.equals(id, target)) {
            throw Fields.refuse("an embedded property mapping whose ids differ: " + e.id() + ", " + id + ", "
                    + target);
        }
        StoreReader.sameSpan(e.span(), span, "embedded property mapping");
        PropertyRef prop = w.need(p, "property");
        return new Protocol.PEmbeddedPropertyMapping(prop.ownerClass(), prop.property(), prop.span(), id,
                e.primaryKey(), e.lines(), span, e.embeddedClass());
    }

    private static Protocol.PPropertyMapping inlineEmbedded(Fields w) {
        PropertyRef p = null;
        String id = null;
        String set = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "property" -> p = w.obj(PropertyMappingReader::property);
                case "id" -> id = w.str();
                case "setImplementationId" -> set = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        PropertyRef prop = w.need(p, "property");
        return new Protocol.PInlineEmbeddedPropertyMapping(prop.ownerClass(), prop.property(), prop.span(), id,
                w.need(set, "setImplementationId"), pos);
    }

    /** An otherwise line: its property, its operation and its {@code [tgt]} id. */
    private record Otherwise(PropertyRef property, Protocol.PRelOp op, String target) {
    }

    /**
     * {@code prop ( .. ) Otherwise ( [tgt]:<op> )}: the otherwise line repeats the property and carries
     * its operation's span; its target is the {@code [tgt]} id.
     */
    private static Protocol.PPropertyMapping otherwiseEmbedded(Fields w) {
        Embedded cm = null;
        PropertyRef p = null;
        Otherwise o = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "classMapping" -> cm = w.obj(PropertyMappingReader::embeddedClassMapping);
                case "property" -> p = w.obj(PropertyMappingReader::property);
                case "otherwisePropertyMapping" -> o = w.obj(PropertyMappingReader::otherwise);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        Embedded e = w.need(cm, "classMapping");
        PropertyRef prop = w.need(p, "property");
        Otherwise other = w.need(o, "otherwisePropertyMapping");
        if (!other.property().equals(prop)) {
            throw Fields.refuse("an otherwise mapping whose two property references differ");
        }
        return new Protocol.POtherwiseEmbeddedPropertyMapping(prop.ownerClass(), prop.property(), prop.span(), e.id(),
                e.primaryKey(), e.lines(), other.op(), other.target(), e.span(), pos, e.embeddedClass());
    }

    private static Otherwise otherwise(Fields o) {
        o.type("relationalPropertyMapping");
        PropertyRef p = null;
        Protocol.PRelOp op = null;
        String target = null;
        SourceInfo pos = null;
        for (String k; (k = o.next()) != null; ) {
            switch (k) {
                case "property" -> p = o.obj(PropertyMappingReader::property);
                case "relationalOperation" -> op = StoreReader.relOp(o.value());
                case "target" -> target = o.str();
                case "sourceInformation" -> pos = o.span();
                default -> throw o.unknown();
            }
        }
        Protocol.PRelOp operation = o.need(op, "relationalOperation");
        StoreReader.sameSpan(operation.sourceInformation(), pos, "otherwise property mapping");
        return new Otherwise(o.need(p, "property"), operation, o.need(target, "target"));
    }

    // ---------------------------------------------------------------------
    // Pure and aggregation aware
    // ---------------------------------------------------------------------

    /**
     * A pure property mapping, the cursor at it: the transform is a span-less parameterless lambda. Older JSON leaves
     * out {@code explodeProperty} (the engine's null, read as false) and declares the transform's {@code $src}, which
     * the engine binds itself whatever is declared.
     */
    static Protocol.PPurePropertyMapping pure(JsonCursor c) {
        return Fields.open(c, "pure property mapping").read(w -> {
            w.type("purePropertyMapping");
            PropertyRef p = null;
            Boolean explode = null;
            String enumMappingId = null;
            Protocol.PLocalProp local = null;
            List<ValueSpecification> transform = null;
            String source = null;
            String target = null;
            SourceInfo pos = null;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "property" -> p = w.obj(PropertyMappingReader::property);
                    case "explodeProperty" -> explode = w.bool();
                    case "enumMappingId" -> enumMappingId = w.str();
                    case "localMappingProperty" -> local = w.obj(PropertyMappingReader::localProperty);
                    case "transform" -> transform = ClassMappingReader.bareLambda(w.value(), "pure transform", "src",
                            true);
                    case "source" -> source = w.str();
                    case "target" -> target = w.str();
                    case "sourceInformation" -> pos = w.span();
                    default -> throw w.unknown();
                }
            }
            PropertyRef prop = w.need(p, "property");
            return new Protocol.PPurePropertyMapping(prop.ownerClass(), prop.property(), prop.span(), enumMappingId,
                    explode != null && explode, local, w.need(transform, "transform"), source, target, pos);
        });
    }

    /**
     * An aggregation-aware mapping's copy of its pure main mapping's lines, the cursor at it: class, property, source
     * and target only (the transform is not on this wire).
     */
    static Protocol.PPurePropertyMapping aggregationAware(JsonCursor c) {
        return Fields.open(c, "aggregation-aware property mapping").read(w -> {
            w.type("AggregationAwarePropertyMapping");
            PropertyRef p = null;
            String source = null;
            String target = null;
            SourceInfo pos = null;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "property" -> p = w.obj(PropertyMappingReader::property);
                    case "source" -> source = w.str();
                    case "target" -> target = w.str();
                    case "sourceInformation" -> pos = w.span();
                    default -> throw w.unknown();
                }
            }
            PropertyRef prop = w.need(p, "property");
            if (prop.ownerClass() == null) {
                throw Fields.refuse("an aggregation-aware property mapping without its class");
            }
            return new Protocol.PPurePropertyMapping(prop.ownerClass(), prop.property(), prop.span(), null, false,
                    null, List.of(), source, target, pos);
        });
    }
}
