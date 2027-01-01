package com.legend.compiler.spec;

import com.legend.compiler.spec.typed.TypedDrop;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.platform.CoreFn;
import com.legend.protocol.spec.AppliedFunction;

/**
 * The slicing family (engine {@code SlicingChecker}): {@code limit}/{@code take}
 * (SQL {@code LIMIT}), {@code drop} (SQL {@code OFFSET}), {@code slice}
 * ({@code LIMIT}+{@code OFFSET} over {@code [start, stop)}) &mdash; all fully
 * generic (schema-preserving {@code Relation<T>}/{@code T[*]} signatures); this
 * class only emits the construct nodes.
 */
final class SlicingChecker {

    private SlicingChecker() {
    }

    static TypedSpec limit(Typer t, AppliedFunction af, Env env) {
        // limit(rel, []) — the OPTIONAL bound (Integer[0..1]) absent: the
        // engine's optional-limit spelling is the identity, no LIMIT emitted
        if (af.parameters().size() == 2
                && af.parameters().get(1)
                        instanceof com.legend.protocol.spec.PureCollection pc
                && pc.values().isEmpty()) {
            return t.synth(af.parameters().get(0), env);
        }
        return of(t, CoreFn.LIMIT, t.checkGeneric(af, env));
    }

    static TypedSpec drop(Typer t, AppliedFunction af, Env env) {
        return of(t, CoreFn.DROP, t.checkGeneric(af, env));
    }

    static TypedSpec slice(Typer t, AppliedFunction af, Env env) {
        return of(t, CoreFn.SLICE, t.checkGeneric(af, env));
    }

    /** A limit or a take, a drop or a slice ({@code form}), applied as {@code a}. */
    static TypedSpec of(Typer t, CoreFn form, Application a) {
        return switch (form) {
            case LIMIT, TAKE -> new TypedLimit(a.args().get(0), a.args().get(1), a.out());
            case DROP -> new TypedDrop(a.args().get(0), a.args().get(1), a.out());
            case SLICE -> sliced(t, a);
            default -> throw new IllegalStateException("no slice of a list: " + form);
        };
    }

    private static TypedSpec sliced(Typer t, Application a) {
        // the slice function the edition means, chosen as any edition's function is (L4 of the one-edition program,
        // 2026-12-02: legend-engine's slice of a list writes no check of inverted bounds inside a store query)
        TypedSpec own = t.doorsOwn(new com.legend.compiler.spec.typed.TypedNativeCall(a.chosen(), a.args(), a.out()));
        com.legend.model.FunctionId function = own instanceof com.legend.compiler.spec.typed.TypedNativeCall c
                ? c.callee().id() : a.chosen().id();
        return new TypedSlice(a.args().get(0), a.args().get(1), a.args().get(2), a.out(), function);
    }
}
