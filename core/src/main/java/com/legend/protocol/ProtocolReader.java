// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.json.JsonCursor;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.AppliedProperty;
import com.legend.protocol.spec.CBoolean;
import com.legend.protocol.spec.CByteArray;
import com.legend.protocol.spec.CDate;
import com.legend.protocol.spec.CDecimal;
import com.legend.protocol.spec.CFloat;
import com.legend.protocol.spec.CInteger;
import com.legend.protocol.spec.CLatestDate;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.CTime;
import com.legend.protocol.spec.ColSpec;
import com.legend.protocol.spec.EnumValue;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.TypeAnnotation;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;
import com.legend.values.PureDateLiteral;
import com.legend.values.PureTimeLiteral;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Protocol JSON &rarr; the value-specification records the parser produces &mdash; the MIRROR of
 * {@link ProtocolEmitter}'s value-specification rules, so an upstream {@code pure/v1} request (a
 * {@code function} or {@code lambda} field) compiles exactly as the same query written in text
 * (docs/UPSTREAM_ENDPOINTS_DESIGN_2026_09_27.md, U1), and so every value specification inside a model
 * reads back to records that emit the same bytes ({@link ModelReader}, the protocol program's read leg).
 *
 * <p>Every wire quirk the emitter reproduces is undone here, rule for rule: an enum value arrives as a
 * {@code property} on a {@code packageableElementPtr}; a {@code receiver.name(args)} call as a
 * {@code property} with its arguments after the receiver; {@code ^X(k=v)} as a {@code func new} over a
 * {@code Class<X>} type instance; {@code #>{db.schema.T}#} as a {@code classInstance} of type {@code ">"}
 * with a path; the root package as a literal {@code null}. A {@code _type} (or {@code classInstance}
 * type) with no rule here is REFUSED, naming it &mdash; never skipped, never guessed; so is a field no
 * rule takes ({@link Fields}). Positions come from {@code sourceInformation} when the JSON carries it, and
 * are absent otherwise. Islands and literals with a shape of their own read in {@link SpecIslandReader}.
 *
 * <p>The JSON is read front to back, once, through the text's cursor ({@link JsonCursor}): each rule takes its
 * object's fields as they are written, in a switch on the key, and builds its record when the object ends
 * (2026-12-16, {@code docs/designs/2026-12-16-pmcd-one-pass-reader.md}, amended).
 */
public final class ProtocolReader {

    private ProtocolReader() {
    }

    /**
     * How deep a lambda's JSON may nest: a query built as protocol JSON nests a few levels per chained function, so the
     * JSON library's default (64, sized for configuration files) would refuse a long one; 1024 still bounds a hostile one.
     */
    private static final Json.Config DEPTH = new Json.Config(1024);

    /** {@code [1]}: what a single value is. */
    static final Multiplicity ONE = Multiplicity.Concrete.PURE_ONE;

    /** A {@code {"_type":"lambda",...}} object, as text, read at the lambda depth limit; another value refused at its
     *  place, as every refusal of a text names one (the third audit of PR #322, its nit 3, 2026-12-16). */
    public static LambdaFunction lambda(String json) {
        JsonCursor c = JsonCursor.of(json, DEPTH);
        if (c.kind() != JsonCursor.OBJECT) {
            throw new IllegalArgumentException("protocol JSON: a lambda is not a JSON object, at "
                    + c.place(c.offset()));
        }
        LambdaFunction out = lambda(c);
        c.end();
        return out;
    }

    /**
     * A {@code {"_type":"lambda",...}} object a caller already holds as a tree: written and read again (its places
     * are no text's, so a refusal names none). Older protocol shapes are read as upstream reads them, by the rules
     * that meet them ({@link #varType}, {@link OlderSpecReader#converted}).
     */
    public static LambdaFunction lambda(Json.Obj o) {
        return lambda(JsonCursor.of(o));
    }

    /**
     * The {@code {"_type":"lambda",...}} object at {@code offset} of {@code text}, read at the depth limit {@code limit}:
     * a request's lambda read where the request's one pass found it, at the request's limit, as deep as it was read
     * inside the request's tree (the edge's routes; the second audit of PR #322's must-fix 4, 2026-12-16).
     */
    public static LambdaFunction lambda(String text, int offset, Json.Config limit) {
        return lambda(JsonCursor.at(text, offset, limit));
    }

    /** The {@code {"_type":"lambda",...}} object the cursor is at, read; the cursor past it. */
    static LambdaFunction lambda(JsonCursor c) {
        Fields f = Fields.open(c, "lambda");
        String type = f.type();
        if (!"lambda".equals(type)) {
            throw f.refuseHere("expected a lambda, got _type '" + type + "'");
        }
        return f.read(ProtocolReader::readLambda);
    }

    /**
     * One value specification. An older shape legend-engine still reads is brought to today's record by the rule that
     * meets it ({@link OlderSpecReader}): a literal written as a {@code values} list, a single value's
     * {@code multiplicity}, and the older {@code _type}s.
     */
    public static ValueSpecification valueSpec(Json.Node json) {
        return valueSpec(JsonCursor.of(json));
    }

    /**
     * The let a request binds a lambda's parameter with, {@code let name = value;}: what this reader reads of
     * {@code {"_type":"func","function":"letFunction","parameters":[{"_type":"string","value":name}, value]}}, the
     * value at {@code offset} of {@code text}, read at the request's depth limit {@code limit} (legend-engine's execute
     * binds each parameter so: the edge's {@code ExecuteInputs}; until 2026-12-16 it wrote that JSON into the lambda's,
     * and read the lambda then).
     */
    public static ValueSpecification let(String name, String text, int offset, Json.Config limit) {
        return let(name, JsonCursor.at(text, offset, limit));
    }

    /** {@link #let(String, String, int, Json.Config)}, of a value a caller holds as a tree. */
    public static ValueSpecification let(String name, Json.Node value) {
        return let(name, JsonCursor.of(value));
    }

    /** As {@link #func} reads a let with no {@code sourceInformation}: its name a string with no span, its value a
     *  let's value. */
    private static ValueSpecification let(String name, JsonCursor value) {
        int at = value.offset();
        LetValue v = letValue(value);
        try {
            v.check(null);
        } catch (Refusal r) {
            // checked once the value is read, outside its object's rule: placed at the value
            throw r.at(value, at);
        }
        return new AppliedFunction("letFunction", List.of(new CString(name, null, false), v.value()), List.of(), null,
                false, false, false, false, null, null);
    }

    /** The value specification the cursor is at, read; the cursor past it. */
    static ValueSpecification valueSpec(JsonCursor c) {
        if (c.kind() == JsonCursor.NULL) {
            // the ROOT PACKAGE spelled '::' is a literal null on the wire
            c.nul();
            return new PackageableElementPtr("::");
        }
        int start = c.offset();
        Fields f = Fields.open(c, "value specification");
        String type = f.type();
        if (!"func".equals(type)) {
            // its table read here, not through valueSpec(f, type): a stack frame fewer a level of nesting (PR #322's
            // second audit, S1)
            return f.read(SPECS, type, "value specification");
        }
        // A FUNC, READ BY ITS RULE DIRECTLY: every chain of calls nests through funcs, so each level of a deep query
        // takes this method's frame and func's alone, where the table's read, the rule's one-value wrapper and their
        // two lambdas took six more frames, and a module in a browser, whose stack is the browser's, read half as deep
        // as main's reader did (2026-12-16). What the table's read does, done here: one value's multiplicity
        // (Fields.oneValue), and a refusal raised with no place given this object's (Fields.read).
        f.oneValue("func");
        try {
            return func(f);
        } catch (Refusal r) {
            throw r.at(c, start);
        }
    }

    /** The value specification {@code f}, of {@code _type} {@code type}, read by its type's rule. */
    static ValueSpecification valueSpec(Fields f, @com.legend.base.Nullable String type) {
        return f.read(SPECS, type, "value specification");
    }

    /** The reader rule for each value-specification {@code _type} on the wire: today's, then the older ones. */
    private static final Map<String, Function<Fields, ValueSpecification>> SPECS = OlderSpecReader.withOlder(
            Map.ofEntries(
                    Map.entry("lambda", ProtocolReader::readLambda),
                    Map.entry("var", ProtocolReader::variableRef),
                    Map.entry("func", ProtocolReader::func),
                    Map.entry("property", ProtocolReader::property),
                    Map.entry("collection", ProtocolReader::collection),
                    Map.entry("string", f -> literal(f, Literal.STRING)),
                    Map.entry("boolean", f -> literal(f, Literal.BOOLEAN)),
                    Map.entry("integer", f -> literal(f, Literal.INTEGER)),
                    Map.entry("float", f -> literal(f, Literal.FLOAT)),
                    Map.entry("decimal", f -> literal(f, Literal.DECIMAL)),
                    Map.entry("strictDate", f -> literal(f, Literal.STRICT_DATE)),
                    Map.entry("dateTime", f -> literal(f, Literal.DATE_TIME)),
                    Map.entry("latestDate", f -> literal(f, Literal.LATEST_DATE)),
                    Map.entry("strictTime", f -> text(f, "strictTime")),
                    Map.entry("byteArray", f -> text(f, "byteArray")),
                    Map.entry("packageableElementPtr", f -> pointer(f, false)),
                    Map.entry("unitType", f -> pointer(f, true)),
                    Map.entry("enumValue", ProtocolReader::enumValue),
                    Map.entry("classInstance", SpecIslandReader::classInstance),
                    Map.entry("genericTypeInstance", SpecIslandReader::typeInstance)));

    // ---------------------------------------------------------------------
    // Lambdas and variables
    // ---------------------------------------------------------------------

    private static LambdaFunction readLambda(Fields f) {
        List<Variable> params = null;
        List<ValueSpecification> body = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "parameters" -> params = f.objects("lambda parameter", ProtocolReader::lambdaParameter);
                case "body" -> body = f.list(ProtocolReader::valueSpec);
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        // parameters left out: none, as the engine's LambdaFunction starts them
        return new LambdaFunction(params == null ? List.of() : params, f.need(body, "body"), pos);
    }

    /**
     * A lambda parameter: an UNTYPED one is the bare {@code {"_type":"var","name":...}} (no span, no
     * multiplicity); a TYPED one carries its type, multiplicity and the span of its declaration.
     */
    private static Variable lambdaParameter(Fields f) {
        String kind = f.type();
        if (!"var".equals(kind)) {
            throw Fields.refuse("expected a var, got _type '" + kind + "'");
        }
        String name = null;
        TypeExpression generic = null;
        String named = null;
        Multiplicity m = null;
        SourceInfo pos = null;
        boolean spanned = false;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "name" -> name = f.str();
                case "genericType" -> generic = f.obj(g -> genericType(g, true));
                case "class" -> named = varClass(f);
                case "multiplicity" -> m = multiplicity(f.value());
                case "sourceInformation" -> {
                    pos = f.span();
                    spanned = true;
                }
                default -> throw f.unknown();
            }
        }
        String n = f.need(name, "name");
        TypeExpression type = varType(f, generic, named);
        if (type == null) {
            // a class constraint's $this: the engine's grammar writes its multiplicity and no type
            if (spanned) {
                throw f.refuseHere(f.where() + " has a sourceInformation and no type: an untyped parameter is"
                        + " written without one");
            }
            return m == null ? new Variable(n) : new Variable(n, null, m, null);
        }
        return new Variable(n, type, f.need(m, "multiplicity"), pos);
    }

    /**
     * A variable's {@code class}, the older protocol's name of its type ({@code Variable.VariableDeserializer},
     * "backward compatibility - old protocol"): a string, or no field a rule takes.
     */
    static String varClass(Fields f) {
        if (f.kind() != JsonCursor.STRING) {
            throw f.unknown();
        }
        return f.str();
    }

    /**
     * A variable's type, as legend-engine reads a {@code var}: its {@code genericType} ({@code generic}, read by
     * {@link #genericType(Fields, boolean)} as a variable's); or, in the older protocol, the type its {@code class}
     * ({@code named}) names when it has no {@code genericType}; and a {@code Result} with no type argument is
     * {@code Result<Any|1..*>} (the engine's protocol converter, {@code CorePureProtocolExtension}). {@code null} when
     * the variable has neither. (Until 2026-12-16 a walk of the whole JSON, {@code ProtocolUpgrade}, wrote both into
     * the JSON before it was read.)
     */
    static @com.legend.base.Nullable TypeExpression varType(Fields f, @com.legend.base.Nullable TypeExpression generic,
            @com.legend.base.Nullable String named) {
        if (generic != null) {
            if (named != null) {
                // the engine reads the genericType, and drops the class beside it
                throw f.refuseHere(f.where() + " has a field no reader rule takes: 'class'");
            }
            return generic;
        }
        if (named == null) {
            return null;
        }
        return isResult(named) ? resultOfAny(named, List.of(), null) : new TypeExpression.NameRef(named, null);
    }

    /** {@link #varType(Fields, TypeExpression, String)}, which a variable must have: refused, as a field it lacks, when
     *  it has none. */
    static TypeExpression varTypeOf(Fields f, @com.legend.base.Nullable TypeExpression generic,
            @com.legend.base.Nullable String named) {
        TypeExpression type = varType(f, generic, named);
        if (type == null) {
            throw f.refuseHere(f.where() + " has no 'genericType'");
        }
        return type;
    }

    private static boolean isResult(String path) {
        return "meta::pure::mapping::Result".equals(path) || "Result".equals(path);
    }

    /**
     * {@code Result<Any|1..*>} as the reader reads it: the grammar's bare {@code Result} when so named and with no
     * type-variable values, the generic type otherwise.
     */
    private static TypeExpression resultOfAny(String path, List<ValueSpecification> tvv,
            @com.legend.base.Nullable SourceInfo pos) {
        return "Result".equals(path) && tvv.isEmpty() ? new TypeExpression.NameRef(path, pos)
                : new TypeExpression.Generic(path, List.of(new TypeExpression.NameRef(ANY, null)), List.of("1..*"),
                        tvv, pos);
    }

    private static final String ANY = "meta::pure::metamodel::type::Any";

    /**
     * A variable REFERENCE ({@code $x}): name and span. Older JSON (the engine's Pure-side serializer) also writes
     * the variable's type and multiplicity on a reference; the engine then declares the variable with that type
     * ({@code ValueSpecificationBuilder.visit(Variable)}), so the record keeps both. One without the other the
     * engine reads and ignores: refused.
     */
    private static ValueSpecification variableRef(Fields f) {
        String name = null;
        TypeExpression generic = null;
        String named = null;
        Multiplicity m = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "name" -> name = f.str();
                case "genericType" -> generic = f.obj(g -> genericType(g, true));
                case "class" -> named = varClass(f);
                case "multiplicity" -> m = multiplicity(f.value());
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        String n = f.need(name, "name");
        TypeExpression type = varType(f, generic, named);
        if ((type == null) != (m == null)) {
            throw f.refuseHere("variable reference $" + n + " has a " + (type == null ? "multiplicity" : "type")
                    + " and no " + (type == null ? "type" : "multiplicity") + ": the engine ignores it alone");
        }
        return new Variable(n, type, m, pos);
    }

    // ---------------------------------------------------------------------
    // Applications
    // ---------------------------------------------------------------------

    /**
     * A {@code func}. Two spellings come back to the record the grammar builds: {@code ^X(...)} (a
     * {@code new} over a {@code Class<X>} type instance, {@link SpecIslandReader#newArgs}), and every
     * other call, kept as written ({@code let}'s name string, the caret specials {@code pair}/{@code col}
     * the engine desugars to, a table reference spelled as a call). An {@code fControl} (the overload's id,
     * written by the engine's Pure-side serializer and its {@code new} converter, which the engine only checks to
     * log a warning: {@code CompileContext.testFunction}) is kept on the record as a written detail and written back.
     * The parameters are read once the function is: after it, as Studio and legend-engine write them; written before
     * it, they are passed and read then ({@link Fields#hold}).
     */
    private static ValueSpecification func(Fields f) {
        String fControl = null;
        String function = null;
        SourceInfo pos = null;
        Args args = null;
        long held = Fields.NONE;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "fControl" -> fControl = f.str();
                case "function" -> function = f.str();
                case "parameters" -> {
                    if (function == null) {
                        held = f.hold();
                        args = null;
                    } else if (AppliedFunction.NEW.equals(function) || "letFunction".equals(function)) {
                        args = args(f, function);
                        held = Fields.NONE;
                    } else {
                        // a plain call's parameters read here, not through args: a stack frame fewer a level of
                        // nesting (valueSpec's func)
                        JsonCursor a = f.array();
                        List<ValueSpecification> params = new ArrayList<>(4);
                        while (a.nextItem()) {
                            params.add(valueSpec(a));
                        }
                        args = plain(params);
                        held = Fields.NONE;
                    }
                }
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        String fn = f.need(function, "function");
        if (held != Fields.NONE) {
            args = f.at(held, "parameters", c -> args(f, fn));
        }
        // parameters left out: none, as the engine's AppliedFunction starts them
        return (args == null ? plain(new ArrayList<>(0)) : args).call(fn, fControl, pos);
    }

    /** A func's parameters, the field's value, read for {@code function}: a new's and a let's, and a plain call's when
     *  they were written before its function and held ({@link #func} reads a plain call's written after it itself, the
     *  same loop as the last below, a stack frame fewer a level of nesting). */
    private static Args args(Fields f, String function) {
        if (AppliedFunction.NEW.equals(function)) {
            return SpecIslandReader.newArgs(f);
        }
        if ("letFunction".equals(function)) {
            // a let's value is read knowing it is one: a column spec there carries the let's span outside (the
            // let-value form), checked once the let's span is read
            JsonCursor c = f.array();
            List<ValueSpecification> params = new ArrayList<>(2);
            LetValue let = null;
            for (int i = 0; c.nextItem(); i++) {
                if (i == 1) {
                    let = letValue(c);
                    params.add(let.value());
                } else {
                    params.add(valueSpec(c));
                }
            }
            return new Plain(params, let);
        }
        // read here, not through Fields.list and a method reference: two stack frames fewer a level of nesting (PR
        // #322's second audit, S1)
        JsonCursor c = f.array();
        List<ValueSpecification> params = new ArrayList<>(4);
        while (c.nextItem()) {
            params.add(valueSpec(c));
        }
        return plain(params);
    }

    /** A func's parameters, read: the call they make, once the func's span and fControl are read (written before
     *  or after them). */
    @FunctionalInterface
    interface Args {
        ValueSpecification call(String function, @com.legend.base.Nullable String fControl,
                @com.legend.base.Nullable SourceInfo pos);
    }

    /** Parameters read as written: the call is the function over them. */
    static Args plain(List<ValueSpecification> params) {
        return new Plain(params, null);
    }

    private record Plain(List<ValueSpecification> params, @com.legend.base.Nullable LetValue let) implements Args {
        @Override
        public ValueSpecification call(String function, @com.legend.base.Nullable String fControl,
                @com.legend.base.Nullable SourceInfo pos) {
            LetValue l = let;
            if (l != null) {
                l.check(pos);
            }
            return new AppliedFunction(function, params, List.of(), pos, false, false, false, false, fControl, null);
        }
    }

    /**
     * A let's value: read as any value -- but a column spec's outer span is the let's and its value keeps its own (the
     * let-value form, as the engine writes it and the emitter writes it back from the let), so there the outer span
     * ({@code outer}) must be the let's exactly ({@link #check}).
     */
    record LetValue(ValueSpecification value, @com.legend.base.Nullable ColSpec colSpec,
            @com.legend.base.Nullable SourceInfo outer) {

        /** The let's span {@code letSpan} is a column spec's outer one. */
        void check(@com.legend.base.Nullable SourceInfo letSpan) {
            ColSpec cs = colSpec;
            if (cs != null) {
                SpecIslandReader.sameSpan(outer, letSpan, "colSpec " + cs.name() + " as a let's value: the let's span");
            }
        }
    }

    /** The let's value the cursor is at ({@link LetValue}). */
    static LetValue letValue(JsonCursor c) {
        if (c.kind() != JsonCursor.OBJECT) {
            return new LetValue(valueSpec(c), null, null);
        }
        Fields f = Fields.open(c, "value specification");
        String type = f.type();
        if ("classInstance".equals(type)) {
            f.oneValue("classInstance");
            return f.read(SpecIslandReader::letClassInstance);
        }
        return new LetValue(valueSpec(f, type), null, null);
    }

    /**
     * A {@code property} node is one of three things on the wire (the emitter's rules): an ENUM value
     * (one parameter, a {@code packageableElementPtr}), a {@code receiver.name(args)} call (arguments
     * after the receiver), or a plain property access. A {@code class} (the receiver's class, written by older
     * serializers, which no compile step of the engine's reads) is kept on the record as a written detail.
     */
    private static ValueSpecification property(Fields f) {
        List<ValueSpecification> params = null;
        String ownerClass = null;
        String name = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "parameters" -> params = f.list(ProtocolReader::valueSpec);
                case "class" -> ownerClass = f.str();
                case "property" -> name = f.str();
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        return propertyAccess(f.need(name, "property"), params == null ? List.of() : params, pos, ownerClass);
    }

    /** A property access {@code receiver.name} or {@code receiver.name(args)}, or an enum value, as the parser builds it. */
    static ValueSpecification propertyAccess(String name, List<ValueSpecification> params,
            @com.legend.base.Nullable SourceInfo pos, @com.legend.base.Nullable String ownerClass) {
        if (params.isEmpty()) {
            throw Fields.refuse("a property node has no receiver: " + name);
        }
        if (params.size() == 1 && params.get(0) instanceof PackageableElementPtr ptr) {
            if (ownerClass != null) {
                throw Fields.refuse("an enum value " + ptr.fullPath() + "." + name + " written with a class ('"
                        + ownerClass + "'): no record carries it");
            }
            return new EnumValue(ptr.fullPath(), name, ptr.pos(), pos, false);
        }
        if (params.size() > 1) {
            return new AppliedFunction(name, params, List.of(), pos, true, false, false, false, null, ownerClass);
        }
        return new AppliedProperty(params.get(0), name, pos, ownerClass);
    }

    /**
     * A collection: its values, and its multiplicity, which is its size, written twice; anything else has no record.
     * Older JSON may leave the values out (none, as the engine's Collection starts them) and then the multiplicity
     * too (the engine's [0..0]).
     */
    private static ValueSpecification collection(Fields f) {
        List<ValueSpecification> values = null;
        Multiplicity m = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "values" -> values = f.list(ProtocolReader::valueSpec);
                case "multiplicity" -> m = multiplicity(f.value());
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        int size = values == null ? 0 : values.size();
        if (m != null || size != 0) {
            multiplicityOfSize(f.need(m, "multiplicity"), size, "collection");
        }
        return new PureCollection(values == null ? List.of() : values, pos);
    }

    /** {@code {"lowerBound":n,"upperBound":n}} where {@code n} is a collection's size. */
    static void multiplicityOfSize(Multiplicity read, int size, String what) {
        if (!(read instanceof Multiplicity.Concrete c) || c.lowerBound() != size || c.upperBound() == null
                || c.upperBound() != size) {
            throw Fields.refuse(what + " multiplicity " + read + " is not its size " + size);
        }
    }

    // ---------------------------------------------------------------------
    // Literals
    // ---------------------------------------------------------------------

    /** The literals legend-engine reads through {@code PrimitiveValueSpecification.customParsePrimitive}: each may be
     *  written as a {@code values} list ({@link OlderSpecReader#valuesList}). */
    enum Literal {
        INTEGER("integer"), FLOAT("float"), DECIMAL("decimal"), BOOLEAN("boolean"), STRICT_DATE("strictDate"),
        DATE_TIME("dateTime"), LATEST_DATE("latestDate"), STRING("string");

        /** its {@code _type} */
        final String wire;

        Literal(String wire) {
            this.wire = wire;
        }
    }

    /**
     * A literal: its {@code value} and span (a string's {@code multiLine} too); or the older form, a {@code values}
     * list ({@link OlderSpecReader#valuesList}). A {@code multiplicity} on the one value, which the engine never reads,
     * must be {@code [1]}, what the value is.
     */
    private static ValueSpecification literal(Fields f, Literal kind) {
        Object value = null;
        List<Object> values = null;
        Written m = null;
        SourceInfo pos = null;
        Boolean multiLine = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "value" -> {
                    if (kind == Literal.LATEST_DATE) {
                        throw f.unknown();
                    }
                    value = literalValue(f, kind);
                }
                case "values" -> values = f.list(c -> literalValue(f, kind));
                case "multiplicity" -> m = Fields.open(f.value(), "multiplicity").read(ProtocolReader::written);
                case "sourceInformation" -> pos = f.span();
                case "multiLine" -> {
                    if (kind != Literal.STRING) {
                        throw f.unknown();
                    }
                    multiLine = f.bool();
                }
                default -> throw f.unknown();
            }
        }
        if (values != null) {
            return OlderSpecReader.valuesList(kind, values, value != null, m, pos, multiLine);
        }
        if (m != null && !m.multiplicity().equals(ONE)) {
            throw Fields.refuse("a " + kind.wire + " with multiplicity " + m.multiplicity()
                    + ": the engine ignores it, and the value is one");
        }
        if (kind == Literal.LATEST_DATE) {
            return new CLatestDate(pos);
        }
        return literalOf(kind, f.need(value, "value"), pos, multiLine);
    }

    /** A literal's value, the field's, as its kind reads it ({@link #literalOf}). */
    private static Object literalValue(Fields f, Literal kind) {
        return switch (kind) {
            case INTEGER, FLOAT, DECIMAL -> f.number();
            case BOOLEAN -> f.bool();
            case STRICT_DATE, DATE_TIME, STRING -> f.str();
            case LATEST_DATE -> throw f.refuseValue(f.where() + "." + f.key()
                    + " holds a value: a latestDate has none");
        };
    }

    /** The literal of {@code kind} whose value {@link #literalValue} read. */
    static ValueSpecification literalOf(Literal kind, Object value, @com.legend.base.Nullable SourceInfo pos,
            @com.legend.base.Nullable Boolean multiLine) {
        return switch (kind) {
            case INTEGER -> integer((Json.Num) value, pos);
            case FLOAT -> floating((Json.Num) value, pos);
            case DECIMAL -> new CDecimal(Fields.exact((Json.Num) value), pos);
            case BOOLEAN -> new CBoolean((Boolean) value, pos);
            case STRICT_DATE -> date((String) value, true, pos);
            case DATE_TIME -> date((String) value, false, pos);
            case STRING -> {
                if (multiLine != null && !multiLine) {
                    throw Fields.refuse("a string with multiLine:false -- the wire never spells it");
                }
                yield new CString((String) value, pos, multiLine != null);
            }
            case LATEST_DATE -> new CLatestDate(pos);
        };
    }

    static CInteger integer(Json.Num n, @com.legend.base.Nullable SourceInfo pos) {
        if (n.isInteger()) {
            return new CInteger(n.longValue(), pos);
        }
        BigDecimal d = Fields.exact(n);
        if (d.scale() > 0 && d.stripTrailingZeros().scale() > 0) {
            throw Fields.refuse("an integer literal whose value is not an integer: " + d);
        }
        BigInteger i = d.toBigIntegerExact();
        return i.bitLength() <= 63 ? new CInteger(i.longValue(), pos) : new CInteger(i, pos);
    }

    /**
     * A float literal: the double the wire carries, and its exact digits only where they do not survive the
     * double (the parser's rule, NumberLiterals.floating) -- never for JSON the emitter wrote, whose float is a
     * double's own spelling.
     */
    static CFloat floating(Json.Num n, @com.legend.base.Nullable SourceInfo pos) {
        // the parser's double, from the token: a decimal has no negative zero
        double d = n.doubleValue();
        BigDecimal exact = Fields.exact(n);
        return new CFloat(d, exact.compareTo(BigDecimal.valueOf(d)) != 0 ? exact : null, pos);
    }

    /**
     * A date literal. The wire carries the source spelling verbatim; a MONTH-precision value keeps a
     * leading {@code %} (the emitter's quirk), undone here. DAY precision is {@code strictDate}, every
     * other precision {@code dateTime}: a value on the other tag has no record that emits it.
     */
    private static ValueSpecification date(String written, boolean strict, @com.legend.base.Nullable SourceInfo pos) {
        String body = written.startsWith("%") ? written.substring(1) : written;
        PureDateLiteral value = PureDateLiteral.parse(body);
        boolean day = value.precision() == PureDateLiteral.Precision.DAY;
        boolean month = value.precision() == PureDateLiteral.Precision.MONTH;
        if (day != strict || month != written.startsWith("%")) {
            throw Fields.refuse("date literal '" + written + "' on the wrong tag for its precision");
        }
        return new CDate(value, body, pos);
    }

    /**
     * {@code strictTime} ({@code %10:10:10}: the value verbatim without the {@code %}; an out-of-range time keeps its
     * text) and {@code byteArray}: a value read field by field, which the engine never reads as a {@code values} list.
     */
    private static ValueSpecification text(Fields f, String type) {
        String value = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "value" -> value = f.str();
                case "sourceInformation" -> pos = f.span();
                case "values" -> throw f.refuseValue("a " + type + " written as a values list: the engine reads a "
                        + type + " field by field and drops the list");
                default -> throw f.unknown();
            }
        }
        String written = f.need(value, "value");
        return "strictTime".equals(type) ? new CTime(timeOrNull(written), written, pos)
                : new CByteArray(written, pos);
    }

    private static @com.legend.base.Nullable PureTimeLiteral timeOrNull(String written) {
        try {
            return PureTimeLiteral.parse(written);
        } catch (IllegalArgumentException outOfRange) {
            return null;
        }
    }

    /**
     * A {@code packageableElementPtr}, or a {@code unitType} -- the same pointer, a {@code ~} in its path. An older
     * {@code unitType} names its unit in a field of that name ({@code UnitType.UnitTypeDeserializer}).
     */
    static ValueSpecification pointer(Fields f, boolean unit) {
        String fullPath = null;
        String unitType = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "fullPath" -> fullPath = f.str();
                case "unitType" -> {
                    if (!unit) {
                        throw f.unknown();
                    }
                    unitType = f.str();
                }
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        String path = unit ? OlderSpecReader.oneOf(f, "unitType", unitType, "fullPath", fullPath)
                : f.need(fullPath, "fullPath");
        if ((path.indexOf('~') >= 0) != unit) {
            throw Fields.refuse("pointer '" + path + "' on the wrong tag (a unit path has '~' and only a unit has)");
        }
        return new PackageableElementPtr(path, pos);
    }

    private static ValueSpecification enumValue(Fields f) {
        String fullPath = null;
        String value = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "fullPath" -> fullPath = f.str();
                case "value" -> value = f.str();
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        return new EnumValue(f.need(fullPath, "fullPath"), f.need(value, "value"), null, pos, true);
    }

    // ---------------------------------------------------------------------
    // Types
    // ---------------------------------------------------------------------

    /**
     * The wire's {@code genericType}, the object the cursor is at: a named type, a generic application (type
     * arguments, multiplicity arguments, type-variable values), or a relation type. The engine's backward-compat
     * {@code Result} -- written {@code Result<Any|1..*>} with a span-less {@code Any} -- is the bare {@code Result}
     * the grammar parsed.
     */
    static TypeExpression genericType(JsonCursor c) {
        return Fields.open(c, "genericType").read(g -> genericType(g, false));
    }

    /**
     * A generic type; a variable's ({@code variable}) with the engine's {@code Result} rule ({@link #varType}): a
     * {@code Result} with no type argument (none written, a JSON {@code null}, or none listed) is
     * {@code Result<Any|1..*>}, its type and multiplicity arguments written over whatever was written
     * ({@code CorePureProtocolExtension}), so a variable's multiplicity arguments are read once the rest is.
     */
    static TypeExpression genericType(Fields gt, boolean variable) {
        List<String> mults = null;
        long heldMults = Fields.NONE;
        TypeExpression raw = null;
        List<TypeExpression> args = null;
        boolean argsNull = false;
        List<ValueSpecification> tvv = null;
        for (String k; (k = gt.next()) != null; ) {
            switch (k) {
                case "multiplicityArguments" -> {
                    if (variable) {
                        heldMults = gt.hold();
                    } else {
                        mults = gt.list(ProtocolReader::multiplicityText);
                    }
                }
                case "rawType" -> raw = gt.obj(ProtocolReader::rawType);
                case "typeArguments" -> {
                    argsNull = variable && gt.isNull();
                    if (argsNull) {
                        gt.value().nul();
                        args = null;
                    } else {
                        args = gt.list(ProtocolReader::genericType);
                    }
                }
                case "typeVariableValues" -> tvv = gt.list(ProtocolReader::valueSpec);
                default -> throw gt.unknown();
            }
        }
        TypeExpression r = gt.need(raw, "rawType");
        List<ValueSpecification> values = tvv == null ? List.of() : tvv;
        if (variable) {
            if (r instanceof TypeExpression.NameRef n && isResult(n.name()) && (args == null || args.isEmpty())) {
                return resultOfAny(n.name(), values, n.pos());
            }
            if (argsNull) {
                throw gt.refuseHere(gt.where() + ".typeArguments is not an array: null");
            }
            if (heldMults != Fields.NONE) {
                mults = gt.at(heldMults, "multiplicityArguments", c -> gt.list(ProtocolReader::multiplicityText));
            }
        }
        // a list older JSON leaves out is empty, as the engine's GenericType starts it
        List<TypeExpression> typeArgs = args == null ? List.of() : args;
        List<String> multArgs = mults == null ? List.of() : mults;
        if (r instanceof TypeExpression.RelationType rt) {
            if (!multArgs.isEmpty() || !typeArgs.isEmpty() || !values.isEmpty()) {
                throw Fields.refuse("a relation type with type, multiplicity or value arguments");
            }
            return rt;
        }
        TypeExpression.NameRef named = (TypeExpression.NameRef) r;
        if (isBareResult(named.name(), multArgs, typeArgs, values)) {
            return named;
        }
        return typeArgs.isEmpty() && multArgs.isEmpty() && values.isEmpty() ? named
                : new TypeExpression.Generic(named.name(), typeArgs, multArgs, values, named.pos());
    }

    /** A generic type's {@code rawType}: a packageable type, as its name and span, or a relation type. */
    private static TypeExpression rawType(Fields r) {
        String type = r.type();
        if ("relationType".equals(type)) {
            List<TypeExpression.Column> columns = null;
            for (String k; (k = r.next()) != null; ) {
                if (k.equals("columns")) {
                    columns = r.objects("relation column", ProtocolReader::column);
                } else {
                    throw r.unknown();
                }
            }
            return new TypeExpression.RelationType(r.need(columns, "columns"));
        }
        if (!"packageableType".equals(type)) {
            throw r.refuseHere("no reader rule for a generic type whose rawType is '" + type
                    + "' -- add the rule, do not drop it");
        }
        String path = null;
        SourceInfo pos = null;
        for (String k; (k = r.next()) != null; ) {
            switch (k) {
                case "fullPath" -> path = r.str();
                case "sourceInformation" -> pos = r.span();
                default -> throw r.unknown();
            }
        }
        return new TypeExpression.NameRef(r.need(path, "fullPath"), pos);
    }

    /** {@code Result} with exactly the engine's synthesized {@code <Any|1..*>} (a span-less Any). */
    private static boolean isBareResult(String path, List<String> multArgs, List<TypeExpression> typeArgs,
            List<ValueSpecification> tvv) {
        return "Result".equals(path) && multArgs.size() == 1 && typeArgs.size() == 1 && tvv.isEmpty()
                && multArgs.get(0).equals("1..*") && typeArgs.get(0) instanceof TypeExpression.NameRef n
                && n.name().equals(ANY) && n.pos() == null;
    }

    /** A relation-type column: always spelled with its multiplicity on the wire. */
    private static TypeExpression.Column column(Fields c) {
        String name = null;
        TypeExpression type = null;
        Multiplicity m = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "name" -> name = c.str();
                case "genericType" -> type = c.obj(g -> genericType(g, false));
                case "multiplicity" -> m = multiplicity(c.value());
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        return new TypeExpression.Column(c.need(name, "name"), c.need(type, "genericType"), c.need(m, "multiplicity"),
                pos);
    }

    /**
     * {@code {"lowerBound":n,"upperBound":m}}, the object the cursor is at; an absent upper bound is {@code *}, and so
     * are the older spellings of it, {@code null} and {@code 2147483647} ({@code Multiplicity.setUpperBound}).
     */
    static Multiplicity multiplicity(JsonCursor c) {
        return Fields.open(c, "multiplicity").read(ProtocolReader::multiplicity);
    }

    private static Multiplicity multiplicity(Fields m) {
        return written(m).multiplicity();
    }

    /** A multiplicity's bounds as written ({@link Written}); an object with no lower bound kept as a refusal names it,
     *  so that nothing holds its fields once it is read (the third audit of PR #322, its nit 5, 2026-12-16). */
    private static Written written(Fields m) {
        Integer lower = null;
        Integer upper = null;
        for (String k; (k = m.next()) != null; ) {
            switch (k) {
                case "lowerBound" -> lower = m.integer();
                case "upperBound" -> upper = m.intOrNull();
                default -> throw m.unknown();
            }
        }
        return new Written(lower, upper, lower == null ? m.named() : null);
    }

    /**
     * A multiplicity's bounds as written. Every multiplicity needs its lower bound but one: a literal's is read before
     * it is known whether the literal is a string's empty values list, whose "Fix Empty Set Bug" reads the upper bound
     * alone, as the engine does ({@link OlderSpecReader#valuesList}). {@code noLower} is the object as a refusal names
     * it when it has no lower bound; null when it has one.
     */
    record Written(@com.legend.base.Nullable Integer lower, @com.legend.base.Nullable Integer upper,
            Fields.@com.legend.base.Nullable Named noLower) {
        /** The multiplicity: refused, naming the field, at the object's place when it has no lower bound. */
        Multiplicity multiplicity() {
            if (lower == null) {
                throw java.util.Objects.requireNonNull(noLower, "lowerBound").lacking("lowerBound");
            }
            return new Multiplicity.Concrete(lower, upper == null || upper == Integer.MAX_VALUE ? null : upper);
        }
    }

    /** A multiplicity argument, the object the cursor is at, as the grammar spells it ({@link #multiplicityText}). */
    private static String multiplicityText(JsonCursor c) {
        return multiplicityText(multiplicity(c));
    }

    /** A multiplicity argument as the grammar spells it ({@code *}, {@code 1}, {@code 0..1}, {@code 1..*}). */
    static String multiplicityText(Multiplicity m) {
        Multiplicity.Concrete c = (Multiplicity.Concrete) m;
        if (c.upperBound() == null) {
            return c.lowerBound() == 0 ? "*" : c.lowerBound() + "..*";
        }
        return c.lowerBound() == c.upperBound() ? String.valueOf(c.lowerBound())
                : c.lowerBound() + ".." + c.upperBound();
    }

    /** A {@code @Type} annotation's record: a unit type keeps its name span on the annotation. */
    static TypeAnnotation.Named named(TypeExpression type, @com.legend.base.Nullable SourceInfo pos) {
        return new TypeAnnotation.Named(type, pos);
    }
}
