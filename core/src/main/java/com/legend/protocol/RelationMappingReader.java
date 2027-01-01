// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;

/**
 * A {@code _type:"relation"} class mapping read back -- the mirror of {@link MappingEmitter}'s relation
 * arm, {@code relationFnLine} and {@code relationFnPm}: the {@code ~func} descriptor pointer or the
 * {@code ~src} source lambda, and the column bindings (plain, nested-embedded, inline-embedded). Each object is one
 * switch over its fields ({@link Fields}).
 */
final class RelationMappingReader {

    private RelationMappingReader() {
    }

    /** {@code ~func}: the descriptor's function path and span. */
    private record RelationFunction(String path, @com.legend.base.Nullable SourceInfo span) {
    }

    static Protocol.PClassMapping relation(Fields w) {
        RelationFunction fn = null;
        Protocol.PRelationSrcLambda src = null;
        String cls = null;
        String id = null;
        String extendsId = null;
        List<String> primaryKey = null;
        List<Protocol.PRelationFnPropertyMapping> lines = null;
        Boolean root = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "relationFunction" -> fn = w.obj(RelationMappingReader::relationFunction);
                case "sourceLambda" -> src = sourceLambda(w.value());
                case "class" -> cls = w.str();
                case "id" -> id = w.str();
                case "extendsClassMappingId" -> extendsId = w.str();
                case "primaryKey" -> primaryKey = w.strings();
                case "propertyMappings" -> lines = w.list(RelationMappingReader::propertyMapping);
                case "root" -> root = w.bool();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PClassMappingRelation(w.need(cls, "class"), id, extendsId,
                w.need(primaryKey, "primaryKey"), w.need(lines, "propertyMappings"), fn == null ? null : fn.path(),
                fn == null ? null : fn.span(), src, w.need(root, "root"), pos);
    }

    private static RelationFunction relationFunction(Fields rf) {
        boolean type = false;
        String path = null;
        SourceInfo pos = null;
        for (String k; (k = rf.next()) != null; ) {
            switch (k) {
                case "type" -> {
                    rf.constant("FUNCTION");
                    type = true;
                }
                case "path" -> path = rf.str();
                case "sourceInformation" -> pos = rf.span();
                default -> throw rf.unknown();
            }
        }
        rf.need(type, "type");
        return new RelationFunction(rf.need(path, "path"), pos);
    }

    /** A source lambda's one statement: a parameterless function's name and span, or an expression. */
    private record Statement(@com.legend.base.Nullable String function, @com.legend.base.Nullable SourceInfo span,
            @com.legend.base.Nullable ValueSpecification expr) {
    }

    /**
     * {@code ~src}: a parameterless lambda over one statement -- the bare {@code fn()} spelled as a
     * parameterless {@code func} (the function form), or any other expression.
     */
    private static Protocol.PRelationSrcLambda sourceLambda(JsonCursor c) {
        return Fields.open(c, "relation source lambda").read(l -> {
            l.type("lambda");
            boolean parameters = false;
            Statement body = null;
            SourceInfo span = null;
            for (String k; (k = l.next()) != null; ) {
                switch (k) {
                    case "parameters" -> {
                        l.emptyArray();
                        parameters = true;
                    }
                    case "body" -> {
                        int n = l.count();
                        if (n != 1) {
                            throw Fields.refuse("a relation source lambda with " + n + " statements");
                        }
                        JsonCursor a = l.array();
                        a.nextItem();
                        body = statement(a);
                        a.nextItem();
                    }
                    case "sourceInformation" -> span = l.span();
                    default -> throw l.unknown();
                }
            }
            l.need(parameters, "parameters");
            Statement s = l.need(body, "body");
            return new Protocol.PRelationSrcLambda(s.function(), s.span(), s.expr(), span);
        });
    }

    private static Statement statement(JsonCursor c) {
        if ("func".equals(Fields.peekType(c))) {
            if (!Fields.has(c, "parameters")) {
                // a source function writes its parameters, none for the function form, as main's reader required: read
                // as an expression, it was emitted as that form and read back as it (PR #322's second audit, S2)
                throw Fields.refuseAt("relation source function has no 'parameters'", c, c.offset());
            }
            if (noParameters(c)) {
                return Fields.open(c, "relation source function").read(RelationMappingReader::parameterless);
            }
        }
        return new Statement(null, null, ProtocolReader.valueSpec(c));
    }

    /** Whether the object the cursor is at has a {@code parameters} array and it is empty; the cursor back. */
    private static boolean noParameters(JsonCursor c) {
        long here = c.mark();
        c.enterObject();
        boolean none = false;
        for (String k; (k = c.nextKey()) != null; c.skip()) {
            if (k.equals("parameters")) {
                if (c.kind() == JsonCursor.ARRAY) {
                    c.enterArray();
                    none = !c.nextItem();
                }
                break;
            }
        }
        c.reset(here);
        return none;
    }

    private static Statement parameterless(Fields f) {
        f.type();
        String name = null;
        boolean parameters = false;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "function" -> name = f.str();
                case "parameters" -> {
                    f.emptyArray();
                    parameters = true;
                }
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        f.need(parameters, "parameters");
        return new Statement(f.need(name, "function"), pos, null);
    }

    /** A binding: inline-embedded ({@code prop () Inline[set]}, an {@code id}), nested-embedded, or plain. */
    private static Protocol.PRelationFnPropertyMapping propertyMapping(JsonCursor c) {
        Fields w = Fields.open(c, "relation property mapping");
        String type = w.type();
        if ("relationFunctionPropertyMapping".equals(type)) {
            return w.read(RelationMappingReader::plain);
        }
        if (!"relationFunctionEmbeddedPropertyMapping".equals(type)) {
            throw w.refuseHere("no reader rule for relation property mapping _type '" + type + "'");
        }
        return w.read(RelationMappingReader::embedded);
    }

    /** {@code {class, property, sourceInformation}}: the property a binding names. */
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

    private static Protocol.PRelationFnPropertyMapping embedded(Fields w) {
        Property p = null;
        String inline = null;
        List<Protocol.PRelationFnPropertyMapping> nested = null;
        String source = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "property" -> p = w.obj(RelationMappingReader::property);
                case "id" -> inline = w.str();
                case "propertyMappings" -> nested = w.list(RelationMappingReader::propertyMapping);
                case "source" -> source = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        Property prop = w.need(p, "property");
        List<Protocol.PRelationFnPropertyMapping> lines = w.need(nested, "propertyMappings");
        if (inline != null && !lines.isEmpty()) {
            throw w.refuseHere(w.where() + ".propertyMappings is not empty: no record carries it");
        }
        return new Protocol.PRelationFnPropertyMapping(prop.owner(), null, prop.property(), prop.span(), null, inline,
                inline != null ? null : lines, null, source, null, null, null, pos);
    }

    /** {@code relationFunctionPropertyMapping}: a column, or a value lambda ({@code valueFn}) with its span. */
    private static Protocol.PRelationFnPropertyMapping plain(Fields w) {
        Property p = null;
        String binding = null;
        String column = null;
        Protocol.PLocalProp local = null;
        String source = null;
        String enumMappingId = null;
        ValueFn valueFn = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "property" -> p = w.obj(RelationMappingReader::property);
                case "bindingTransformer" -> binding = w.obj(PropertyMappingReader::bindingTransformer);
                case "column" -> column = w.str();
                case "localMappingProperty" -> local = w.obj(PropertyMappingReader::localProperty);
                case "source" -> source = w.str();
                case "enumMappingId" -> enumMappingId = w.str();
                case "valueFn" -> valueFn = w.obj(RelationMappingReader::valueFn);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        Property prop = w.need(p, "property");
        return new Protocol.PRelationFnPropertyMapping(prop.owner(), binding, prop.property(), prop.span(), column,
                null, null, local, source, enumMappingId, valueFn == null ? null : valueFn.expr(),
                valueFn == null ? null : valueFn.span(), pos);
    }

    /** A value lambda: its one statement and its span. */
    private record ValueFn(ValueSpecification expr, @com.legend.base.Nullable SourceInfo span) {
    }

    private static ValueFn valueFn(Fields v) {
        v.type("lambda");
        boolean parameters = false;
        List<ValueSpecification> body = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "parameters" -> {
                    v.emptyArray();
                    parameters = true;
                }
                case "body" -> body = v.list(ProtocolReader::valueSpec);
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        v.need(parameters, "parameters");
        List<ValueSpecification> b = v.need(body, "body");
        if (b.size() != 1) {
            throw Fields.refuse("a relation valueFn with " + b.size() + " statements");
        }
        return new ValueFn(b.get(0), pos);
    }
}
