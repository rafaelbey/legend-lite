// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.builtin.Comparisons;
import com.legend.builtin.Pure;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.Property;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCBoolean;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedEnumValue;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedRefusal;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedSubst;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.model.FunctionId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The sets of a union that map from one class and keep different objects of it, as the one set they are together: it
 * keeps what any of them keeps, and a property is the line of the one that keeps the object. An object a property leads
 * to is read through it as through any set.
 */
final class SetsApart {

    private SetsApart() {
    }

    /** {@code sets} as one; null where two of them may keep the same object, which is then two of the union's. */
    static ClassSources.@Nullable PureSet asOne(ModelContext ctx, List<ClassSources.PureSet> sets) {
        ClassSources.PureSet first = sets.get(0);
        if (sets.size() == 1) {
            return first;
        }
        if (!(first.extent() instanceof TypedFilter of)) {
            return null;
        }
        TypedVariable src = new TypedVariable(first.srcVar(), ExprType.one(first.from()));
        List<TypedSpec> keeps = new ArrayList<>();
        for (ClassSources.PureSet set : sets) {
            if (!(set.extent() instanceof TypedFilter f) || !f.source().equals(of.source())
                    || f.predicate().body().size() != 1) {
                return null;
            }
            TypedSpec kept = TypedSubst.apply(f.predicate().body().get(0),
                    Map.of(f.predicate().parameters().get(0), src));
            if (!keeps.stream().allMatch(k -> apart(k, kept))) {
                return null;
            }
            keeps.add(kept);
        }
        Map<String, TypedSpec> lines = new LinkedHashMap<>();
        Set<String> severally = new LinkedHashSet<>();
        Set<String> written = new LinkedHashSet<>();
        sets.forEach(set -> written.addAll(set.ctor().properties().keySet()));
        for (String property : written) {
            List<Optional<TypedSpec>> each = sets.stream().map(set -> Optional.ofNullable(
                    set.ctor().properties().get(property)).map(l -> TypedSubst.apply(l, Map.of(set.srcVar(), src))))
                    .toList();
            Property p = ctx.findProperty(first.classFqn(), property).orElse(null);
            boolean everywhere = each.stream().allMatch(Optional::isPresent);
            if (everywhere && each.stream().distinct().count() == 1) {
                lines.put(property, each.get(0).orElseThrow());
            } else if (p != null && each.stream().flatMap(Optional::stream).allMatch(l -> isOneValue(l, p))) {
                lines.put(property, ofWhoKeepsIt(each, keeps, p));
            } else {
                severally.add(property);
            }
        }
        TypedSpec any = keeps.stream().reduce((a, b) -> new TypedNativeCall(ctx.findFunction(
                "meta::pure::functions::boolean::or").stream().filter(f -> f.parameters().size() == 2).findFirst()
                .orElseThrow(), List.of(a, b), ExprType.one(Type.Primitive.BOOLEAN))).orElseThrow();
        return new ClassSources.PureSet(first.mappingFqn(), first.classFqn(), null, new TypedFilter(of.source(),
                new TypedLambda(List.of(first.srcVar()), List.of(any), of.predicate().info(), of.predicate().quoted()),
                of.info(), of.stamp()), first.srcVar(), new TypedNewInstance(first.ctor().classFqn(), lines,
                first.ctor().info(), first.ctor().evaluation()), first.from(), severally, List.of(), List.of());
    }

    private static boolean isOneValue(TypedSpec line, Property p) {
        return !(line instanceof TypedRefusal) && !(Type.asClassType(p.type()) instanceof Type.ClassType)
                && line.info().multiplicity() instanceof Multiplicity.Bounded b && b.isToOne();
    }

    /** The value of {@code p} by the one of {@code lines} whose set keeps the object. The last needs no asking: one of
     *  them keeps it. */
    private static TypedSpec ofWhoKeepsIt(List<Optional<TypedSpec>> lines, List<TypedSpec> keeps, Property p) {
        ExprType maybe = new ExprType(p.type(), Multiplicity.Bounded.ZERO_ONE);
        ExprType info = lines.stream().allMatch(l -> l.isPresent() && l.get().info().multiplicity()
                .equals(Multiplicity.Bounded.ONE)) ? ExprType.one(p.type()) : maybe;
        TypedSpec none = new TypedCollection(List.of(), maybe);
        TypedSpec out = lines.get(lines.size() - 1).orElse(none);
        for (int i = lines.size() - 2; i >= 0; i--) {
            out = new TypedIf(keeps.get(i), lines.get(i).orElse(none), Optional.of(out), info);
        }
        return out;
    }

    // ---- whether two conditions can both hold --------------------------------

    /** Whether no object can satisfy both: each asks one thing to be another literal, or the two ask of the same values
     *  what cannot hold together. */
    private static boolean apart(TypedSpec a, TypedSpec b) {
        return isNotOf(a, b) || isNotOf(b, a) || conjuncts(a).stream().anyMatch(x ->
                conjuncts(b).stream().anyMatch(y -> isNotOf(x, y) || isNotOf(y, x)
                        || x instanceof TypedNativeCall p && y instanceof TypedNativeCall q
                        && (anotherLiteral(p, q) || p.args().equals(q.args()) && (opposed(p, q) || opposed(q, p)))));
    }

    private static List<TypedSpec> conjuncts(TypedSpec n) {
        return n instanceof TypedNativeCall c && Pure.AT_BOOLEAN_AND.contains(c.callee().id())
                ? c.args().stream().flatMap(x -> conjuncts(x).stream()).toList() : List.of(n);
    }

    private static boolean isNotOf(TypedSpec n, TypedSpec what) {
        return n instanceof TypedNativeCall c && Pure.AT_BOOLEAN_NOT.contains(c.callee().id())
                && c.args().get(0).equals(what);
    }

    private static boolean anotherLiteral(TypedNativeCall p, TypedNativeCall q) {
        return Comparisons.EQUAL.contains(p.callee().id()) && p.callee().id().equals(q.callee().id())
                && p.args().size() == 2 && p.args().get(0).equals(q.args().get(0)) && isLiteral(p.args().get(1))
                && isLiteral(q.args().get(1)) && !p.args().get(1).equals(q.args().get(1));
    }

    private static boolean isLiteral(TypedSpec n) {
        return n instanceof TypedCString || n instanceof TypedCInteger || n instanceof TypedCBoolean
                || n instanceof TypedEnumValue;
    }

    /** Whether {@code one} and {@code other}, asked of the same values, cannot both hold. */
    private static boolean opposed(TypedNativeCall one, TypedNativeCall other) {
        FunctionId x = one.callee().id();
        FunctionId y = other.callee().id();
        return Comparisons.LESS_THAN.contains(x) && (Comparisons.GREATER_THAN_EQUAL.contains(y)
                        || Comparisons.GREATER_THAN.contains(y) || Comparisons.EQUAL.contains(y))
                || Comparisons.LESS_THAN_EQUAL.contains(x) && Comparisons.GREATER_THAN.contains(y)
                || Comparisons.GREATER_THAN.contains(x) && Comparisons.EQUAL.contains(y)
                || Pure.AT_COLLECTION_IS_EMPTY.contains(x) && Pure.AT_COLLECTION_IS_NOT_EMPTY.contains(y);
    }
}
