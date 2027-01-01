// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCopyInstance;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedUserCall;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * What a set that extends another is written as, compared with what it would be alone: every function a model's
 * mappings are written as, compiled as the type-checker compiles it (a set takes the parts its parent's writing left,
 * {@link BodyWriter#after}) and compiled with no parent to take from. The two are the same tree, node for node, the
 * identities of one standing one to one for the identities of the other; and a set that extends another shares no
 * identity with its parent. A test of a model asks for {@link #of} and reads what differs.
 */
public final class ExtendedSetTypings {

    /** What the comparison of a model found; {@code takingNothing}: the sets that map rows of their parent's type and
     *  take no part of its typing. */
    public record Found(int functions, int extending, int takingFromParent, List<String> takingNothing,
            List<String> differences) {
    }

    private ExtendedSetTypings() {
    }

    /** {@code ctx}'s generated functions compared, every mapping expanded. */
    public static Found of(ModelContext ctx) {
        SpecCompiler compiler = new SpecCompiler(ctx);
        SpecCompiler alone = new SpecCompiler(ctx);
        List<String> takingNothing = new ArrayList<>();
        List<String> differences = new ArrayList<>();
        int functions = 0;
        int extending = 0;
        int taking = 0;
        for (String fqn : new TreeSet<>(ctx.functionFqns())) {
            if (!fqn.contains("$")) {
                continue;
            }
            for (TypedFunction fn : ctx.findFunction(fqn)) {
                functions++;
                Object a = compiled(alone, alone(fn));
                Object b = compiled(compiler, fn);
                String at = difference(a instanceof CompiledFunction x ? x.body() : a,
                        b instanceof CompiledFunction y ? y.body() : b, "body", new IdentityHashMap<>(), new IdentityHashMap<>());
                if (at != null) {
                    differences.add(fqn + ": " + at);
                }
                TypedFunction parent = parentOf(fn, ctx);
                if (parent == null) {
                    continue;
                }
                extending++;
                if (!(b instanceof CompiledFunction child)
                        || !(compiled(compiler, parent) instanceof CompiledFunction typedParent)) {
                    continue;
                }
                IdentityHashMap<Object, Boolean> parentNodes = new IdentityHashMap<>();
                IdentityHashMap<Object, Boolean> parentIdentities = new IdentityHashMap<>();
                typedParent.body().forEach(s -> collect(s, parentNodes, parentIdentities));
                IdentityHashMap<Object, Boolean> nodes = new IdentityHashMap<>();
                IdentityHashMap<Object, Boolean> identities = new IdentityHashMap<>();
                child.body().forEach(s -> collect(s, nodes, identities));
                if (nodes.keySet().stream().anyMatch(parentNodes::containsKey)) {
                    taking++;
                } else if (sameRows(child, typedParent)) {
                    takingNothing.add(fqn);
                }
                if (identities.keySet().stream().anyMatch(parentIdentities::containsKey)) {
                    differences.add(fqn + ": shares an identity with its parent " + parent.qualifiedName());
                }
            }
        }
        return new Found(functions, extending, taking, takingNothing, differences);
    }

    /** {@code fn} compiled, or what it raises. */
    private static Object compiled(SpecCompiler compiler, TypedFunction fn) {
        try {
            return compiler.compile(fn);
        } catch (RuntimeException e) {
            return e;
        }
    }

    /** {@code fn} with its body written after no other. */
    private static TypedFunction alone(TypedFunction fn) {
        if (!(fn.body().orElse(null) instanceof BodyWriter writer)) {
            return fn;
        }
        BodyWriter byItself = writer::write;
        return new TypedFunction(fn.qualifiedName(), fn.typeParameters(), fn.multiplicityParameters(), fn.parameters(),
                fn.returnType(), fn.returnMultiplicity(), Optional.of(byItself), fn.isNative(), fn.definition(),
                fn.id());
    }

    /** The function of the set {@code fn}'s set extends; null where it extends none. */
    private static @com.legend.base.Nullable TypedFunction parentOf(TypedFunction fn, ModelContext ctx) {
        String name = fn.body().orElse(null) instanceof BodyWriter writer ? writer.after() : null;
        List<TypedFunction> named = name == null ? List.of() : List.copyOf(ctx.findFunction(name));
        return named.size() == 1 ? named.get(0) : null;
    }

    /** Whether the two sets map rows of one type: the same one, not two that read alike. */
    private static boolean sameRows(CompiledFunction a, CompiledFunction b) {
        return a.body().get(0) instanceof TypedMap x && b.body().get(0) instanceof TypedMap y
                && InferenceKernel.rowOf(x.source()) == InferenceKernel.rowOf(y.source());
    }

    /** Every node of {@code tree}, and every identity a node of it carries. */
    private static void collect(TypedSpec tree, IdentityHashMap<Object, Boolean> nodes,
            IdentityHashMap<Object, Boolean> identities) {
        if (nodes.put(tree, true) != null) {
            return;
        }
        if (tree instanceof TypedNewInstance made) {
            identities.put(made.evaluation().origin(), true);
        }
        if (tree instanceof TypedCopyInstance copy) {
            identities.put(copy.evaluation().origin(), true);
        }
        // a call that answers a plain value lets none of what it builds out
        if (tree instanceof TypedUserCall call && call.origin() != null
                && Type.asClassType(call.info().type()) instanceof Type.ClassType) {
            identities.put(call.origin(), true);
        }
        if (tree instanceof TypedNavigate step) {
            collect(step.target(), nodes, identities);
        }
        tree.children().forEach(c -> collect(c, nodes, identities));
    }

    /**
     * Where {@code a} and {@code b} first differ, or null where they are the same: records component by component,
     * lists and maps element by element in order, an error by its message. An identity ({@code origin}) of one stands
     * for one identity of the other throughout.
     */
    static @com.legend.base.Nullable String difference(@com.legend.base.Nullable Object a,
            @com.legend.base.Nullable Object b, String path, IdentityHashMap<Object, Object> aToB,
            IdentityHashMap<Object, Object> bToA) {
        if (a == b) {
            return null;
        }
        if (a == null || b == null || a.getClass() != b.getClass()) {
            return path + ": " + brief(a) + " against " + brief(b);
        }
        if (a instanceof Throwable x && b instanceof Throwable y) {
            return String.valueOf(x.getMessage()).equals(String.valueOf(y.getMessage())) ? null
                    : path + ": " + brief(x.getMessage()) + " against " + brief(y.getMessage());
        }
        if (a.getClass().isRecord()) {
            for (RecordComponent component : a.getClass().getRecordComponents()) {
                Object x;
                Object y;
                try {
                    component.getAccessor().setAccessible(true);
                    x = component.getAccessor().invoke(a);
                    y = component.getAccessor().invoke(b);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
                String at = path + "." + component.getName();
                if (component.getName().equals("origin") && x != null && y != null) {
                    Object stood = aToB.putIfAbsent(x, y);
                    Object back = bToA.putIfAbsent(y, x);
                    if (stood != null && stood != y || back != null && back != x) {
                        return at + ": the identities of the two do not stand one to one";
                    }
                    continue;
                }
                String inner = difference(x, y, at, aToB, bToA);
                if (inner != null) {
                    return inner;
                }
            }
            return null;
        }
        if (a instanceof List<?> x && b instanceof List<?> y) {
            if (x.size() != y.size()) {
                return path + ": " + x.size() + " against " + y.size() + " elements";
            }
            for (int i = 0; i < x.size(); i++) {
                String inner = difference(x.get(i), y.get(i), path + "[" + i + "]", aToB, bToA);
                if (inner != null) {
                    return inner;
                }
            }
            return null;
        }
        if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) {
            if (!new ArrayList<>(x.keySet()).equals(new ArrayList<>(y.keySet()))) {
                return path + ": keys " + x.keySet() + " against " + y.keySet();
            }
            for (Object key : x.keySet()) {
                String inner = difference(x.get(key), y.get(key), path + "{" + key + "}", aToB, bToA);
                if (inner != null) {
                    return inner;
                }
            }
            return null;
        }
        if (a instanceof Optional<?> x && b instanceof Optional<?> y) {
            return difference(x.orElse(null), y.orElse(null), path, aToB, bToA);
        }
        return a.equals(b) ? null : path + ": " + brief(a) + " against " + brief(b);
    }

    private static String brief(@com.legend.base.Nullable Object o) {
        String text = String.valueOf(o);
        return text.length() > 160 ? text.substring(0, 160) + "..." : text;
    }
}
