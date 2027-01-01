// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testing;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.spec.typed.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Typed code as text, for a test that states what a function lite writes itself is made of. Each step stands on a line of
 * its own; a function is called by its own name, without its package.
 */
public final class TypedCode {

    private TypedCode() {
    }

    /** The body of the one function {@code fqn} of {@code model}, compiled. */
    public static String of(ModelContext model, String fqn) {
        List<TypedFunction> named = List.copyOf(model.findFunction(fqn));
        if (named.size() != 1) {
            throw new AssertionError(named.size() + " functions named " + fqn);
        }
        return new SpecCompiler(model).compile(named.get(0)).body().stream().map(TypedCode::of)
                .collect(Collectors.joining(";\n"));
    }

    /** What stops each function of {@code model} that lite writes itself and cannot write, by the function's name. */
    public static Map<String, String> unwritten(ModelContext model) {
        SpecCompiler compiler = new SpecCompiler(model);
        Map<String, String> reasons = new LinkedHashMap<>();
        for (String fqn : model.functionFqns()) {
            for (TypedFunction function : model.findFunction(fqn)) {
                RuntimeException stopped = compiler.unwritten(function);
                if (stopped != null) {
                    reasons.put(fqn, stopped.getMessage());
                }
            }
        }
        return reasons;
    }

    /** {@code code} as text. */
    public static String of(TypedSpec code) {
        return switch (code) {
            case TypedTableReference table -> "#>{" + table.store() + "." + table.table() + "}#";
            case TypedGetAll all -> all.classFqn() + ".all(" + all(all.milestoning()) + ")";
            case TypedFilter filter -> step(filter.source(), "filter", of(filter.predicate()));
            case TypedMap map -> step(map.source(), "map", of(map.mapper()));
            case TypedJoinSlot join -> step(join.source(), "join", join.alias() + ": " + of(join.target()),
                    of(join.condition()));
            case TypedNavigate to -> navigate(to);
            case TypedGroupBy group -> step(group.source(), "groupBy",
                    listed(group.keys().stream().map(key -> key.column()
                            + key.fn().map(fn -> ": " + of(fn)).orElse("")).toList()),
                    listed(group.aggs().stream().map(agg -> agg.name() + ": " + of(agg.map()) + ": "
                            + of(agg.reduce())).toList()));
            case TypedExtend extend -> step(extend.source(), "extend", columns(extend.columns()));
            case TypedProject project -> step(project.source(), "project", columns(project.columns()));
            case TypedSelect select -> step(select.source(), "select", listed(select.columns()));
            case TypedDistinct distinct -> step(distinct.source(), "distinct", listed(distinct.columns()));
            case TypedConcatenate both -> step(both.left(), "concatenate", of(both.right()));
            case TypedNewInstance made -> "^" + made.classFqn() + "(" + properties(made.properties()) + ")";
            case TypedNewInstanceCast cast -> "^" + cast.classFqn() + "(" + of(cast.source()) + ")";
            case TypedRefusal refusal -> "<not supported: " + refusal.error().getMessage() + ">";
            case TypedVariable variable -> "$" + variable.name();
            case TypedPropertyAccess read -> of(read.source()) + "." + read.property();
            case TypedNativeCall call -> call(call.callee(), call.args());
            case TypedUserCall call -> call.callee().qualifiedName() + "(" + all(call.args()) + ")";
            case TypedCast cast -> of(cast.source()) + "->cast(@" + cast.target().typeName() + ")";
            case TypedIf when -> "if(" + of(when.condition()) + ", " + of(when.thenBranch())
                    + when.elseBranch().map(other -> ", " + of(other)).orElse("") + ")";
            case TypedLambda lambda -> "{" + String.join(", ", lambda.parameters()) + "|" + all(lambda.body()) + "}";
            case TypedCollection many -> "[" + all(many.elements()) + "]";
            case TypedEnumValue value -> value.enumFqn() + "." + value.value();
            case TypedTypeRef type -> "@" + type.target().typeName();
            case TypedPackageableRef element -> element.fullPath();
            case TypedCString text -> "'" + text.value() + "'";
            case TypedCInteger whole -> String.valueOf(whole.value());
            case TypedCBoolean truth -> String.valueOf(truth.value());
            case TypedCFloat real -> String.valueOf(real.value());
            case TypedCDecimal exact -> exact.value() + "D";
            case TypedCDate date -> "%" + date.value();
            default -> throw new AssertionError("no text for " + code.getClass().getSimpleName());
        };
    }

    private static String navigate(TypedNavigate to) {
        List<String> parts = new ArrayList<>(List.of(to.alias().map(alias -> alias + ": ").orElse("") + of(to.target()),
                of(to.predicate())));
        to.pairedPredicate().ifPresent(paired -> parts.add(of(paired)));
        return step(to.source(), "navigate", parts.toArray(String[]::new));
    }

    private static String step(TypedSpec source, String name, String... parts) {
        return of(source) + "\n->" + name + "(" + String.join(", ", parts) + ")";
    }

    private static String call(TypedFunction callee, List<TypedSpec> args) {
        String fqn = callee.qualifiedName();
        return fqn.substring(fqn.lastIndexOf("::") + (fqn.contains("::") ? 2 : 1)) + "(" + all(args) + ")";
    }

    private static String columns(List<TypedFuncCol> columns) {
        return listed(columns.stream().map(column -> column.name() + ": " + of(column.fn())).toList());
    }

    private static String properties(Map<String, TypedSpec> properties) {
        return properties.entrySet().stream().map(bound -> bound.getKey() + " = " + of(bound.getValue()))
                .collect(Collectors.joining(", "));
    }

    private static String all(List<TypedSpec> codes) {
        return codes.stream().map(TypedCode::of).collect(Collectors.joining(", "));
    }

    private static String listed(List<String> parts) {
        return "[" + String.join(", ", parts) + "]";
    }
}
