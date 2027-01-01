// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.Protocol.PStereotype;
import com.legend.protocol.Protocol.PTaggedValue;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.List;

/**
 * The domain elements read back -- the mirror of {@link ProtocolEmitter}'s {@code class},
 * {@code Enumeration}, {@code association}, {@code profile}, {@code function} and {@code measure}
 * rules, and of the annotations, properties, constraints and type pointers every family shares. Each object is one
 * switch over its fields ({@link Fields}).
 *
 * <p>What the wire does not carry comes back as the record's absent value, as the parser produces it
 * for text without the clause: a class's type parameters and type variables (the emitter writes
 * neither) and a function's pre-constraints (always written empty). A realization is told from its body
 * as the parser tells it ({@link Realization#of}: the wire carries only the body).
 *
 * <p>Older JSON reads as the engine reads it (docs/PROTOCOL_PROGRAM_2026_10_05.md, leg 2 step 2): a list it
 * leaves out is empty wherever the engine's class starts it empty ({@code Class}, {@code Association},
 * {@code Profile}, {@code EnumValue}, and {@code ProcessHelper.processMany} for the function, property and qualified
 * property readers); a property's type named in {@code type}, and a function's or qualified property's return type
 * in {@code returnType}, is that type ("backward compatibility" in each engine reader); a super type or a profile
 * entry written as a bare name is that name.
 */
final class DomainReader {

    private DomainReader() {
    }

    /** Older JSON's milestoned properties written out are kept: the engine's compiler reads and merges them. */
    static Protocol.Element pclass(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PSuperType> superTypes = null;
        List<Protocol.PProperty> properties = null;
        List<DerivedPropertyDefinition> qualified = null;
        List<ConstraintDefinition> constraints = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        List<Protocol.PProperty> milestoned = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "superTypes" -> superTypes = w.list(DomainReader::superType);
                case "properties" -> properties = w.objects("property", DomainReader::property);
                case "qualifiedProperties" -> qualified = w.objects("qualified property",
                        DomainReader::qualifiedProperty);
                case "constraints" -> constraints = w.objects("constraint", DomainReader::constraint);
                case "stereotypes" -> stereotypes = stereotypes(w);
                case "taggedValues" -> taggedValues = taggedValues(w);
                case "originalMilestonedProperties" -> milestoned = w.objects("property", DomainReader::property);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PClass(w.need(pkg, "package"), w.need(name, "name"), List.of(), List.of(),
                orEmpty(superTypes), orEmpty(properties), orEmpty(qualified), orEmpty(constraints),
                orEmpty(stereotypes), orEmpty(taggedValues), false, pos, orEmpty(milestoned));
    }

    static Protocol.Element association(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PProperty> properties = null;
        List<DerivedPropertyDefinition> qualified = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        List<Protocol.PProperty> milestoned = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "properties" -> properties = w.objects("property", DomainReader::property);
                case "qualifiedProperties" -> qualified = w.objects("qualified property",
                        DomainReader::qualifiedProperty);
                case "stereotypes" -> stereotypes = stereotypes(w);
                case "taggedValues" -> taggedValues = taggedValues(w);
                case "originalMilestonedProperties" -> milestoned = w.objects("property", DomainReader::property);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PAssociation(w.need(pkg, "package"), w.need(name, "name"), orEmpty(properties),
                orEmpty(qualified), orEmpty(stereotypes), orEmpty(taggedValues), pos, orEmpty(milestoned));
    }

    static Protocol.Element profile(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PProfileEntry> stereotypes = null;
        List<Protocol.PProfileEntry> tags = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = w.list(DomainReader::profileEntry);
                case "tags" -> tags = w.list(DomainReader::profileEntry);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PProfile(w.need(pkg, "package"), w.need(name, "name"), orEmpty(stereotypes),
                orEmpty(tags), pos);
    }

    /** {@code {"value":..}}, or the older bare name ({@code ProfileStereotype}/{@code ProfileTag}'s string creator). */
    private static Protocol.PProfileEntry profileEntry(JsonCursor c) {
        if (c.kind() == JsonCursor.STRING) {
            return new Protocol.PProfileEntry(c.string(), null);
        }
        return Fields.open(c, "profile entry").read(e -> {
            String value = null;
            SourceInfo pos = null;
            for (String k; (k = e.next()) != null; ) {
                switch (k) {
                    case "value" -> value = e.str();
                    case "sourceInformation" -> pos = e.span();
                    default -> throw e.unknown();
                }
            }
            return new Protocol.PProfileEntry(e.need(value, "value"), pos);
        });
    }

    static Protocol.Element enumeration(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PEnumValue> values = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "values" -> values = w.objects("enum value", DomainReader::enumValue);
                case "stereotypes" -> stereotypes = stereotypes(w);
                case "taggedValues" -> taggedValues = taggedValues(w);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        // values: the engine's Enumeration starts it null, so it stays required
        return new Protocol.PEnumeration(w.need(pkg, "package"), w.need(name, "name"), w.need(values, "values"),
                orEmpty(stereotypes), orEmpty(taggedValues), pos);
    }

    private static Protocol.PEnumValue enumValue(Fields v) {
        String value = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "value" -> value = v.str();
                case "stereotypes" -> stereotypes = stereotypes(v);
                case "taggedValues" -> taggedValues = taggedValues(v);
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        return new Protocol.PEnumValue(v.need(value, "value"), orEmpty(stereotypes), orEmpty(taggedValues), pos);
    }

    /** The field's value, an element's or a member's stereotypes. */
    static List<PStereotype> stereotypes(Fields w) {
        return w.objects("stereotype", DomainReader::stereotype);
    }

    /** The field's value, an element's or a member's tagged values. */
    static List<PTaggedValue> taggedValues(Fields w) {
        return w.objects("tagged value", DomainReader::taggedValue);
    }

    /** A list left out: empty. */
    static <T> List<T> orEmpty(@com.legend.base.Nullable List<T> read) {
        return read == null ? List.of() : read;
    }

    /**
     * A type: today's generic type ({@code generic}, read from {@code key}), or the older name ({@code older}, read
     * from {@code olderKey}; the engine reads the name after the generic type, so it wins: both at once is refused),
     * its span ({@code olderSpan}) read where the older name is ({@code olderSpanKey} written, {@code olderSpanSeen}).
     */
    private static TypeExpression typeOrName(Fields w, @com.legend.base.Nullable TypeExpression generic, String key,
            @com.legend.base.Nullable String older, String olderKey, @com.legend.base.Nullable SourceInfo olderSpan,
            @com.legend.base.Nullable String olderSpanKey, boolean olderSpanSeen) {
        if (older == null) {
            if (generic == null) {
                throw Fields.refuse(w.where() + " has no '" + key + "'");
            }
            if (olderSpanSeen) {
                // the older name's span with no older name: no rule takes it
                throw Fields.refuse(w.where() + " has a field no reader rule takes: '" + olderSpanKey + "'");
            }
            return generic;
        }
        if (generic != null) {
            throw Fields.refuse(w.where() + " has both '" + key + "' and '" + olderKey + "': the engine reads '"
                    + olderKey + "' and drops the other");
        }
        return new TypeExpression.NameRef(older, olderSpan);
    }

    /** A variable declaration's fields, read: what a parameter, or a variable the engine binds itself, is made of. */
    private record Var(@com.legend.base.Nullable String name, @com.legend.base.Nullable TypeExpression generic,
            @com.legend.base.Nullable String named, @com.legend.base.Nullable Multiplicity multiplicity,
            @com.legend.base.Nullable SourceInfo pos) {
    }

    /** A {@code var}'s fields: its {@code _type} read and checked. */
    private static Var var(Fields v) {
        v.type("var");
        String name = null;
        TypeExpression generic = null;
        String named = null;
        Multiplicity m = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "name" -> name = v.str();
                case "genericType" -> generic = v.obj(g -> ProtocolReader.genericType(g, true));
                case "class" -> named = ProtocolReader.varClass(v);
                case "multiplicity" -> m = ProtocolReader.multiplicity(v.value());
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        return new Var(name, generic, named, m, pos);
    }

    /**
     * A parameter older JSON declares that the engine binds itself ({@code bound}: a transform's {@code $src}, a
     * class's {@code $this}), the cursor at it, read as the engine's reader reads a variable -- so a malformed one is
     * refused -- and not kept. Where the engine ignores the whole declaration ({@code typeIgnored}) any type and
     * multiplicity pass; an untyped {@code $this} must say {@code [1]} if it says anything (a typed one the engine would
     * declare: refused).
     */
    static void engineBound(JsonCursor c, String where, String bound, boolean typeIgnored) {
        Fields.open(c, where + " parameter").read(v -> bound(v, var(v), where, bound, typeIgnored));
    }

    private static Var bound(Fields v, Var d, String where, String bound, boolean typeIgnored) {
        String name = v.need(d.name(), "name");
        if (!name.equals(bound)) {
            throw v.refuseHere(v.where() + ".name is '" + name + "', the only readable value is '" + bound + "'");
        }
        if (ProtocolReader.varType(v, d.generic(), d.named()) != null && !typeIgnored) {
            throw Fields.refuse(where + "'s $" + bound + " declared with a type: the engine would use it");
        }
        Multiplicity m = d.multiplicity();
        if (m != null && !typeIgnored && !m.equals(ProtocolReader.ONE)) {
            throw Fields.refuse(where + "'s $" + bound + " with multiplicity " + m + ": the engine binds [1]");
        }
        return d;
    }

    /**
     * {@code _type:"function"}: the wire name is SIGNATURE-MANGLED ({@link Protocol.PFunction#mangledName});
     * the declared name is what remains once the signature's mangling is taken off the end. Older JSON writes the
     * name without it: the engine compiles that function under the mangled name all the same
     * ({@code HelperModelBuilder.getSignature} strips the mangling only where the name ends in it, then appends it),
     * so the wire name is then the declared name. A condition is read over the parameters: written before them, it is
     * passed and read then ({@link Fields#hold}).
     */
    static Protocol.Element function(Fields w) {
        List<ParameterDefinition> params = null;
        TypeExpression generic = null;
        String returnType = null;
        Multiplicity returnMult = null;
        long heldPre = Fields.NONE;
        long heldPost = Fields.NONE;
        List<ConstraintDefinition> pre = null;
        List<ConstraintDefinition> post = null;
        String pkg = null;
        String wireName = null;
        List<ValueSpecification> body = null;
        List<Protocol.PTestSuite> tests = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "parameters" -> params = w.list(DomainReader::parameter);
                case "returnGenericType" -> generic = w.obj(g -> ProtocolReader.genericType(g, false));
                case "returnType" -> returnType = w.str();
                case "returnMultiplicity" -> returnMult = ProtocolReader.multiplicity(w.value());
                case "preConstraints" -> {
                    if (params != null) {
                        pre = conditions(w, names(params, false));
                        heldPre = Fields.NONE;
                    } else {
                        heldPre = w.hold();
                        pre = null;
                    }
                }
                case "postConstraints" -> {
                    if (params != null) {
                        post = conditions(w, names(params, true));
                        heldPost = Fields.NONE;
                    } else {
                        heldPost = w.hold();
                        post = null;
                    }
                }
                case "package" -> pkg = w.str();
                case "name" -> wireName = w.str();
                case "body" -> body = w.list(ProtocolReader::valueSpec);
                case "tests" -> tests = w.list(FunctionTestReader::testSuite);
                case "stereotypes" -> stereotypes = stereotypes(w);
                case "taggedValues" -> taggedValues = taggedValues(w);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        // parameters left out: none (ProcessHelper.processMany)
        List<ParameterDefinition> ps = orEmpty(params);
        if (heldPre != Fields.NONE) {
            List<String> names = names(ps, false);
            pre = w.at(heldPre, "preConstraints", c -> conditions(w, names));
        }
        if (heldPost != Fields.NONE) {
            List<String> names = names(ps, true);
            post = w.at(heldPost, "postConstraints", c -> conditions(w, names));
        }
        TypeExpression type = typeOrName(w, generic, "returnGenericType", returnType, "returnType", null, null,
                false);
        Multiplicity mult = w.need(returnMult, "returnMultiplicity");
        String p = w.need(pkg, "package");
        String name = w.need(wireName, "name");
        List<ValueSpecification> b = orEmpty(body);
        List<Protocol.PTestSuite> t = orEmpty(tests);
        List<PStereotype> st = orEmpty(stereotypes);
        List<PTaggedValue> tv = orEmpty(taggedValues);
        String mangling = new Protocol.PFunction(p, "", List.of(), List.of(), ps, type, mult, b, List.of(), List.of(),
                t, st, tv, null).mangledName();
        if (name.equals(mangling)) {
            throw Fields.refuse("function name '" + name + "' is its signature's mangling alone");
        }
        String declared = name.endsWith(mangling) ? name.substring(0, name.length() - mangling.length()) : name;
        return new Protocol.PFunction(p, declared, List.of(), List.of(), ps, type, mult, b, orEmpty(pre),
                orEmpty(post), t, st, tv, pos);
    }

    /**
     * A function's parameters' names, a condition's lambda's (a post-condition's over {@code return} too): as
     * legend-engine's compiler reads them (HelperModelBuilder.processConstraints), each predicate's lambda is over the
     * function's parameters, as legend-pure builds it, or over none (lite's JSON before 2026-10-21).
     */
    private static List<String> names(List<ParameterDefinition> params, boolean post) {
        List<String> out = new ArrayList<>(params.size() + 1);
        for (ParameterDefinition p : params) {
            out.add(p.name());
        }
        if (post) {
            out.add(ConstraintDefinition.RETURN);
        }
        return out;
    }

    private static List<ConstraintDefinition> conditions(Fields w, List<String> names) {
        return w.objects("function constraint", c -> condition(c, names));
    }

    /** {@code _type:"measure"}: units with a span-less arrow-lambda conversion. */
    static Protocol.Element measure(Fields w) {
        String pkg = null;
        String name = null;
        Protocol.PUnit canonical = null;
        List<Protocol.PUnit> others = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "canonicalUnit" -> canonical = Fields.open(w.value(), "unit").read(DomainReader::unit);
                case "nonCanonicalUnits" -> others = w.objects("unit", DomainReader::unit);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PMeasure(w.need(pkg, "package"), w.need(name, "name"), canonical,
                w.need(others, "nonCanonicalUnits"), pos);
    }

    private static Protocol.PUnit unit(Fields u) {
        String name = null;
        String measure = null;
        Conversion conversion = null;
        SourceInfo pos = null;
        for (String k; (k = u.next()) != null; ) {
            switch (k) {
                case "name" -> name = u.str();
                case "measure" -> measure = u.str();
                case "conversionFunction" -> conversion = u.obj(DomainReader::conversion);
                case "sourceInformation" -> pos = u.span();
                default -> throw u.unknown();
            }
        }
        return new Protocol.PUnit(u.need(name, "name"), u.need(measure, "measure"),
                conversion == null ? null : conversion.param(), conversion == null ? null : conversion.body(), pos);
    }

    /** A unit's conversion: its one parameter's name and its one statement. */
    private record Conversion(String param, ValueSpecification body) {
    }

    private static Conversion conversion(Fields fn) {
        fn.type("lambda");
        List<ValueSpecification> statements = null;
        List<String> params = null;
        for (String k; (k = fn.next()) != null; ) {
            switch (k) {
                case "body" -> statements = fn.list(ProtocolReader::valueSpec);
                case "parameters" -> params = fn.objects("unit conversion parameter", DomainReader::conversionParameter);
                default -> throw fn.unknown();
            }
        }
        List<ValueSpecification> b = fn.need(statements, "body");
        List<String> p = fn.need(params, "parameters");
        if (b.size() != 1 || p.size() != 1) {
            throw Fields.refuse("a unit conversion is one parameter and one statement");
        }
        return new Conversion(p.get(0), b.get(0));
    }

    private static String conversionParameter(Fields p) {
        p.type("var");
        String name = null;
        for (String k; (k = p.next()) != null; ) {
            if (k.equals("name")) {
                name = p.str();
            } else {
                throw p.unknown();
            }
        }
        return p.need(name, "name");
    }

    // ---------------------------------------------------------------------
    // Members
    // ---------------------------------------------------------------------

    /**
     * A simple property; the default value's outer span covers the whole expression. Older JSON names the type in
     * {@code type} with its span in {@code propertyTypeSourceInformation}, and may write the default value as a JSON
     * {@code null}: none ({@code Property.PropertyDeserializer}).
     */
    static Protocol.PProperty property(Fields p) {
        Protocol.PDefaultValue dv = null;
        String name = null;
        TypeExpression generic = null;
        String older = null;
        SourceInfo olderSpan = null;
        boolean olderSpanSeen = false;
        Multiplicity m = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        String aggregation = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "defaultValue" -> dv = p.nullValue() ? null : p.obj(DomainReader::defaultValue);
                case "name" -> name = p.str();
                case "genericType" -> generic = p.obj(g -> ProtocolReader.genericType(g, false));
                case "type" -> older = p.str();
                case "propertyTypeSourceInformation" -> {
                    olderSpan = p.span();
                    olderSpanSeen = true;
                }
                case "multiplicity" -> m = ProtocolReader.multiplicity(p.value());
                case "stereotypes" -> stereotypes = stereotypes(p);
                case "taggedValues" -> taggedValues = taggedValues(p);
                case "sourceInformation" -> pos = p.span();
                case "aggregation" -> aggregation = p.str();
                default -> throw p.unknown();
            }
        }
        String n = p.need(name, "name");
        TypeExpression type = typeOrName(p, generic, "genericType", older, "type", olderSpan,
                "propertyTypeSourceInformation", olderSpanSeen);
        return new Protocol.PProperty(n, type, p.need(m, "multiplicity"), orEmpty(stereotypes), orEmpty(taggedValues),
                pos, dv, aggregation);
    }

    private static Protocol.PDefaultValue defaultValue(Fields d) {
        ValueSpecification value = null;
        SourceInfo pos = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "value" -> value = ProtocolReader.valueSpec(d.value());
                case "sourceInformation" -> pos = d.span();
                default -> throw d.unknown();
            }
        }
        return new Protocol.PDefaultValue(d.need(value, "value"), pos);
    }

    /**
     * A qualified (derived) property: the body is the bare statement list, the parameters typed vars. Older JSON
     * declares the receiver as a leading {@code this} parameter, which the engine's compiler removes before it reads
     * the rest ({@code HelperModelBuilder}: "this" first is dropped): read without it.
     */
    static DerivedPropertyDefinition qualifiedProperty(Fields q) {
        List<ParameterDefinition> declared = null;
        String name = null;
        List<ValueSpecification> body = null;
        TypeExpression generic = null;
        String returnType = null;
        Multiplicity m = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = q.next()) != null; ) {
            switch (k) {
                case "parameters" -> {
                    JsonCursor c = q.array();
                    declared = new ArrayList<>(2);
                    for (int i = 0; c.nextItem(); i++) {
                        if (i == 0 && "var".equals(Fields.peekType(c)) && "this".equals(Fields.peek(c, "name"))) {
                            engineBound(c, "qualified property", "this", true);
                        } else {
                            declared.add(parameter(c));
                        }
                    }
                }
                case "name" -> name = q.str();
                case "body" -> body = q.list(ProtocolReader::valueSpec);
                case "returnGenericType" -> generic = q.obj(g -> ProtocolReader.genericType(g, false));
                case "returnType" -> returnType = q.str();
                case "returnMultiplicity" -> m = ProtocolReader.multiplicity(q.value());
                case "stereotypes" -> stereotypes = stereotypes(q);
                case "taggedValues" -> taggedValues = taggedValues(q);
                case "sourceInformation" -> pos = q.span();
                default -> throw q.unknown();
            }
        }
        String n = q.need(name, "name");
        TypeExpression type = typeOrName(q, generic, "returnGenericType", returnType, "returnType", null, null, false);
        return new DerivedPropertyDefinition(n, orEmpty(declared), Realization.of(orEmpty(body)), type,
                q.need(m, "returnMultiplicity"), orEmpty(stereotypes), orEmpty(taggedValues), pos);
    }

    /** A typed parameter, the cursor at it: {@code {"_type":"var","genericType":..,"multiplicity":..,"name":..,
     *  "sourceInformation":..}}. */
    static ParameterDefinition parameter(JsonCursor c) {
        return Fields.open(c, "parameter").read(v -> {
            Var d = var(v);
            return new ParameterDefinition(v.need(d.name(), "name"),
                    ProtocolReader.varTypeOf(v, d.generic(), d.named()), v.need(d.multiplicity(), "multiplicity"),
                    d.pos());
        });
    }

    /**
     * A class constraint: the predicate (and the {@code ~message}) wrapped in the engine's lambda whose
     * synthesised {@code $this} parameter carries {@code [1]} and no span.
     */
    static ConstraintDefinition constraint(Fields c) {
        return constraintOf(c, "constraint", DomainReader::thisLambda, DomainReader::thisLambda);
    }

    /** A function's condition: its predicate's lambda over {@code parameters} (by name, in order) or over none, its
     *  message's over none (legend-pure's transfer removes them) -- never over a {@code $this} (2026-10-21, the
     *  independent audit: a class constraint's lambda was read here, and legend-pure's own refused). */
    private static ConstraintDefinition condition(Fields c, List<String> parameters) {
        return constraintOf(c, "function constraint", l -> conditionLambda(l, parameters),
                l -> conditionLambda(l, List.of()));
    }

    private static ConstraintDefinition constraintOf(Fields c, String what,
            java.util.function.Function<JsonCursor, List<ValueSpecification>> predicate,
            java.util.function.Function<JsonCursor, List<ValueSpecification>> messageLambda) {
        List<ValueSpecification> body = null;
        ValueSpecification message = null;
        String name = null;
        String enforcementLevel = null;
        String externalId = null;
        String owner = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "functionDefinition" -> body = predicate.apply(c.value());
                case "messageFunction" -> {
                    List<ValueSpecification> m = messageLambda.apply(c.value());
                    if (m.size() != 1) {
                        throw Fields.refuse("a constraint message of " + m.size() + " statements");
                    }
                    message = m.get(0);
                }
                case "name" -> name = c.str();
                case "enforcementLevel" -> enforcementLevel = c.str();
                case "externalId" -> externalId = c.str();
                case "owner" -> owner = c.str();
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        List<ValueSpecification> b = c.need(body, "functionDefinition");
        return new ConstraintDefinition(c.need(name, "name"), Realization.of(b), message, enforcementLevel,
                externalId, owner, pos);
    }

    private static List<ValueSpecification> conditionLambda(JsonCursor c, List<String> parameters) {
        return Fields.open(c, "function constraint lambda").read(l -> {
            l.type("lambda");
            List<ValueSpecification> body = null;
            for (String k; (k = l.next()) != null; ) {
                switch (k) {
                    case "body" -> body = l.list(ProtocolReader::valueSpec);
                    case "parameters" -> {
                        int n = l.count();
                        if (n != 0 && n != parameters.size()) {
                            throw Fields.refuse("a function constraint lambda over " + n + " parameters, where the"
                                    + " function's condition has " + parameters.size());
                        }
                        JsonCursor ps = l.array();
                        for (int i = 0; ps.nextItem(); i++) {
                            String expected = parameters.get(i);
                            Fields.open(ps, "function constraint parameter").read(p -> conditionParameter(p, expected));
                        }
                    }
                    default -> throw l.unknown();
                }
            }
            return l.need(body, "body");
        });
    }

    /** A condition's lambda's parameter: its name the function's; its type the function's own, taken as written and
     *  never trusted over it; its multiplicity, any. */
    private static String conditionParameter(Fields p, String expected) {
        p.type("var");
        boolean named = false;
        boolean generic = false;
        String older = null;
        boolean multiplicity = false;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "name" -> {
                    p.constant(expected);
                    named = true;
                }
                case "genericType" -> {
                    p.skip();
                    generic = true;
                }
                case "class" -> older = ProtocolReader.varClass(p);
                case "multiplicity" -> {
                    p.skip();
                    multiplicity = true;
                }
                default -> throw p.unknown();
            }
        }
        p.need(named, "name");
        if (generic && older != null) {
            throw p.refuseHere(p.where() + " has a field no reader rule takes: 'class'");
        }
        p.need(generic || older != null, "genericType");
        p.need(multiplicity, "multiplicity");
        return expected;
    }

    private static List<ValueSpecification> thisLambda(JsonCursor c) {
        return Fields.open(c, "constraint lambda").read(l -> {
            l.type("lambda");
            List<ValueSpecification> body = null;
            for (String k; (k = l.next()) != null; ) {
                switch (k) {
                    case "body" -> body = l.list(ProtocolReader::valueSpec);
                    case "parameters" -> {
                        int n = l.count();
                        // older JSON declares no $this: the engine binds it from the class either way
                        // (HelperModelBuilder.processConstraints compiles the lambda in the class's context)
                        if (n > 1) {
                            throw Fields.refuse("a constraint lambda with " + n + " parameters");
                        }
                        l.objects("constraint $this", DomainReader::thisParameter);
                    }
                    default -> throw l.unknown();
                }
            }
            return l.need(body, "body");
        });
    }

    /** A constraint's {@code $this}: older JSON (the engine's Pure-side serializer) leaves the multiplicity out: the
     *  engine compiles the class's own $this, [1], either way (ValueSpecificationBuilder.visit(Variable) declares only
     *  a typed one). */
    private static Multiplicity thisParameter(Fields p) {
        p.type("var");
        boolean named = false;
        Multiplicity m = ProtocolReader.ONE;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "name" -> {
                    p.constant("this");
                    named = true;
                }
                case "multiplicity" -> m = ProtocolReader.multiplicity(p.value());
                default -> throw p.unknown();
            }
        }
        p.need(named, "name");
        if (!m.equals(ProtocolReader.ONE)) {
            throw Fields.refuse("a constraint $this of multiplicity " + m);
        }
        return m;
    }

    /**
     * {@code {"path":..,"sourceInformation":..,"type":"CLASS"}}: the type arguments are not on the wire. Older JSON
     * writes the bare path ({@code PackageableElementPointer}'s string creator), or the object without its type: the
     * same super type, written back with its type.
     */
    private static Protocol.PSuperType superType(JsonCursor c) {
        if (c.kind() == JsonCursor.STRING) {
            return new Protocol.PSuperType(new TypeExpression.NameRef(c.string(), null), null);
        }
        return Fields.open(c, "super type").read(s -> {
            String type = null;
            String path = null;
            SourceInfo span = null;
            for (String k; (k = s.next()) != null; ) {
                switch (k) {
                    case "type" -> type = s.str();
                    case "path" -> path = s.str();
                    case "sourceInformation" -> span = s.span();
                    default -> throw s.unknown();
                }
            }
            if (type != null && !type.equals("CLASS")) {
                throw Fields.refuse("a super type of type '" + type + "': only a class is one");
            }
            return new Protocol.PSuperType(new TypeExpression.NameRef(s.need(path, "path"), span), span);
        });
    }

    // ---------------------------------------------------------------------
    // Annotations and pointers (every family)
    // ---------------------------------------------------------------------

    /** A stereotype, its object open ({@link Fields}). */
    static PStereotype stereotype(Fields s) {
        String profile = null;
        String value = null;
        SourceInfo profilePos = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "profile" -> profile = s.str();
                case "value" -> value = s.str();
                case "profileSourceInformation" -> profilePos = s.span();
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new PStereotype(s.need(profile, "profile"), s.need(value, "value"), profilePos, pos);
    }

    /** A tagged value, its object open ({@link Fields}): a bare string, or the {@code multiLine} string object a
     *  {@code '''} block writes. */
    static PTaggedValue taggedValue(Fields t) {
        Protocol.PTag tag = null;
        String value = null;
        boolean multiLine = false;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "tag" -> tag = t.obj(DomainReader::tag);
                case "value" -> {
                    multiLine = t.kind() == JsonCursor.OBJECT;
                    value = multiLine ? t.obj(DomainReader::multiLineString) : t.str();
                }
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        return new PTaggedValue(t.need(tag, "tag"), t.need(value, "value"), multiLine, pos);
    }

    private static Protocol.PTag tag(Fields tag) {
        String profile = null;
        String value = null;
        SourceInfo profilePos = null;
        SourceInfo pos = null;
        for (String k; (k = tag.next()) != null; ) {
            switch (k) {
                case "profile" -> profile = tag.str();
                case "value" -> value = tag.str();
                case "profileSourceInformation" -> profilePos = tag.span();
                case "sourceInformation" -> pos = tag.span();
                default -> throw tag.unknown();
            }
        }
        return new Protocol.PTag(tag.need(profile, "profile"), tag.need(value, "value"), profilePos, pos);
    }

    /** A tagged value's {@code '''} string: {@code {"_type":"string","multiLine":true,"value":..}}. */
    private static String multiLineString(Fields s) {
        boolean type = false;
        boolean multiLine = false;
        String value = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "_type" -> {
                    s.constant("string");
                    type = true;
                }
                case "multiLine" -> {
                    s.constant(true);
                    multiLine = true;
                }
                case "value" -> value = s.str();
                default -> throw s.unknown();
            }
        }
        s.need(type, "_type");
        s.need(multiLine, "multiLine");
        return s.need(value, "value");
    }

    /** A typed packageable-element pointer {@code {"path":..,"sourceInformation":..,"type":..}}, the cursor at it. */
    static Protocol.PPointer pointer(JsonCursor c) {
        return Fields.open(c, "pointer").read(p -> {
            String type = null;
            String path = null;
            SourceInfo pos = null;
            for (String k; (k = p.next()) != null; ) {
                switch (k) {
                    case "type" -> type = p.str();
                    case "path" -> path = p.str();
                    case "sourceInformation" -> pos = p.span();
                    default -> throw p.unknown();
                }
            }
            return new Protocol.PPointer(p.need(type, "type"), p.need(path, "path"), pos);
        });
    }

    /**
     * A pointer in a slot that only ever points at one kind of element ({@code slotType}), the cursor at it: older JSON
     * writes the bare path there ({@code PackageableElementPointer}'s string creator), or the object without its type
     * -- the same pointer, written back with the slot's type.
     */
    static Protocol.PPointer pointer(JsonCursor c, String slotType) {
        if (c.kind() == JsonCursor.STRING) {
            return new Protocol.PPointer(slotType, c.string(), null);
        }
        return Fields.open(c, "pointer").read(p -> {
            String type = null;
            String path = null;
            SourceInfo pos = null;
            for (String k; (k = p.next()) != null; ) {
                switch (k) {
                    case "type" -> type = p.str();
                    case "path" -> path = p.str();
                    case "sourceInformation" -> pos = p.span();
                    default -> throw p.unknown();
                }
            }
            if (type != null && !type.equals(slotType)) {
                throw Fields.refuse("a pointer of type '" + type + "' where only " + slotType + " is one");
            }
            return new Protocol.PPointer(slotType, p.need(path, "path"), pos);
        });
    }
}
