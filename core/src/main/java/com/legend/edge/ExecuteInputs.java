// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.edge;

import com.legend.json.Json;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.ProtocolReader;
import com.legend.protocol.TypeExpression;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.TypeAnnotation;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * LEGEND-ENGINE'S EXECUTE INPUT, READ AT THE EDGE (B7 of the separation census, 2026-11-17, D's split by content: a
 * piece whose shape upstream's protocol defines is the edge's): an {@code ExecuteInput}'s {@code parameterValues}
 * bound to its lambda's parameters, for the pure/v1 routes ({@link PureV1Routes}, {@link HostAnswers}, the test-data
 * routes). Moved unchanged from the product's API kit ({@code server.LiteV1Api}).
 */
public final class ExecuteInputs {

    private ExecuteInputs() {
    }

    /**
     * {@code ExecuteInput.parameterValues} ({@code [{name, value}]}, each value a protocol value
     * specification -- a literal, a collection, an enum value, a call such as {@code today()})
     * bound to the lambda's parameters: each becomes {@code let name = value;} ahead of the
     * body, in the lambda's declared order, and the lambda takes no parameters. The database
     * still computes every value; this only rearranges the query's shape. As legend-engine
     * 4.145.0 answers (measured 2026-09-30): a parameter that must have a value and has none is
     * refused, named with its type and multiplicity; a value for no parameter of the lambda is
     * ignored, and never read. A parameter that may be empty and has no value is empty, of its
     * declared type: legend-engine's plan refuses only a lower bound above zero. {@code values}: each name's let ({@link #parameterValues}, or a request's read in
     * one pass, {@code EngineRequest.getParameterValues}), read when a parameter takes it. (Until
     * 2026-12-16 this wrote the lets into the lambda's JSON, which was read then: the request's
     * lambda went through a tree; now it is read from its place in the request's text, and bound
     * here.)
     */
    public static LambdaFunction boundParameters(LambdaFunction function,
            Map<String, Supplier<ValueSpecification>> values) {
        if (function.parameters().isEmpty() && values.isEmpty()) {
            return function;
        }
        List<String> missing = new ArrayList<>();
        List<Supplier<ValueSpecification>> lets = new ArrayList<>();
        for (Variable p : function.parameters()) {
            Supplier<ValueSpecification> let = values.get(p.name());
            TypeExpression type = p.type();
            if (let != null) {
                lets.add(let);
            } else if (type != null && p.multiplicity() instanceof Multiplicity.Concrete m && m.lowerBound() == 0) {
                lets.add(() -> empty(p.name(), type));
            } else {
                missing.add(p.name() + ":" + signature(p));
            }
        }
        if (!missing.isEmpty()) {
            throw new com.legend.error.MissingParameters(missing, null);
        }
        List<ValueSpecification> body = new ArrayList<>(lets.size() + function.body().size());
        for (Supplier<ValueSpecification> let : lets) {
            body.add(let.get());
        }
        body.addAll(function.body());
        return new LambdaFunction(List.of(), body, function.pos());
    }

    /** {@code function} as the lambda it is, for values to be bound to its parameters as a lambda's are. */
    public static LambdaFunction lambda(com.legend.model.FunctionDefinition function) {
        return new LambdaFunction(function.parameters().stream()
                .map(p -> new Variable(p.name(), p.type(), p.multiplicity())).toList(), function.statements());
    }

    /** {@code let name = []->cast(@Type);}: the empty value keeps the parameter's declared type. */
    private static ValueSpecification empty(String name, TypeExpression type) {
        return new AppliedFunction("letFunction", List.of(new CString(name),
                new AppliedFunction("cast", List.of(new PureCollection(List.of(), null),
                        new TypeAnnotation.Named(type)))));
    }

    /** A request's {@code parameterValues} held as a tree ({@code [{name, value}]}; absent or null, none): each name's
     *  let ({@link ProtocolReader#let(String, Json.Node)}), read when a parameter takes it; a name given twice, its
     *  last. */
    public static Map<String, Supplier<ValueSpecification>> parameterValues(@com.legend.base.Nullable Json.Arr values) {
        Map<String, Supplier<ValueSpecification>> byName = new LinkedHashMap<>();
        if (values != null) {
            for (Json.Node n : values.items()) {
                Json.Obj pv = (Json.Obj) n;
                String name = pv.getString("name");
                Json.Node value = pv.get("value");
                byName.put(name, () -> ProtocolReader.let(name, value));
            }
        }
        return byName;
    }

    /** A lambda parameter's {@code Type[m]}, as the engine's refusal spells it: its type's path, its multiplicity. */
    private static String signature(Variable parameter) {
        TypeExpression type = parameter.type();
        String path = type instanceof TypeExpression.NameRef n ? n.name()
                : type instanceof TypeExpression.Generic g ? g.name() : null;
        if (path == null) {
            // a type no path names (a relation's, a function's) or none: the engine's refusal names its rawType's path
            throw new IllegalArgumentException("no value for the parameter " + parameter.name()
                    + ", whose type has no path to name it by");
        }
        String mult;
        if (parameter.multiplicity() instanceof Multiplicity.Concrete m) {
            int lower = m.lowerBound();
            Integer upper = m.upperBound();
            mult = upper == null ? (lower == 0 ? "*" : lower + "..*")
                    : lower == upper ? String.valueOf(lower) : lower + ".." + upper;
        } else if (parameter.multiplicity() instanceof Multiplicity.Parameter m) {
            mult = m.name();
        } else {
            throw new IllegalArgumentException("no value for the parameter " + parameter.name()
                    + ", which has no multiplicity");
        }
        return path + "[" + mult + "]";
    }

    /** The runtime of an upstream ExecuteInput (moved from server.LiteV1Api, J40 of the edge audit, 2026-11-18: its
     *  callers are the edge's pure/v1 routes and host answers): the request's own, else the one the query's {@code ->from}s bind -- every door's one rule
     *  ({@link com.legend.TypedQuery#runtime}: several refused by name; the checkpoint tenets audit's 1, 2026-11-10:
     *  until then this door kept the first from()'s and ran the rest on it). */
    public static String runtimeOf(Json.Obj request, com.legend.TypedQuery query) {
        Json.Obj rt = request.getObjOr("runtime", null);
        if (rt != null && !rt.has("runtime")) {
            // a runtime written out in full (upstream's ExecuteInput.runtime: an engineRuntime, a legacyRuntime) is
            // refused by name, never dropped for the query's own ->from runtime (register S301, the user's ruling of
            // 2026-11-12: "It can also go to follow up"; until then this door read it as no runtime at all)
            throw new com.legend.error.NotImplementedException("a runtime written out in the request ("
                    + rt.getStringOr("_type", "?") + "): not planned; name a runtime (runtimePointer), register S301");
        }
        String runtime = query.runtime(rt != null ? rt.getString("runtime") : null);
        if (runtime == null) {
            throw new IllegalArgumentException(
                    "no runtime: the request names none and the query has no ->from(runtime)");
        }
        return runtime;
    }
}
