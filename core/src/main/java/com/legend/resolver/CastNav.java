// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.compiler.spec.typed.TypedNewInstanceCast;
import com.legend.compiler.spec.typed.TypedSpec;

/**
 * H5c cast navigation, whole-source form: a class-typed MODEL-TO-MODEL
 * binding {@code ^Target($src)} reads the parent's own source through
 * another set. (A cast of a slot read, {@code ^Target($src.slot)}, is a
 * navigation: {@link ClassSources#navTarget}.)
 */
final class CastNav {

    private CastNav() {
    }

    /** The CLASS at hop {@code upto} of a navigation path (declared
     * property walk) — null when a hop is not class-typed. (Relocated
     * from StoreResolver, shared path utility.) */
    static @com.legend.base.Nullable String classAtHop(com.legend.compiler.element.ModelContext ctx,
            ClassSource cs, java.util.List<String> path, int upto) {
        String cur = cs.classFqn();
        for (int i = 0; i < upto; i++) {
            var pr = ctx.findProperty(cur,
                    SyntheticHeads.realHead(path.get(i))).orElse(null);
            if (pr == null || !(pr.type()
                    instanceof com.legend.compiler.element.type.Type
                            .ClassType ct)) {
                return null;
            }
            cur = ct.fqn();
        }
        return cur;
    }

    /** WHOLE-SOURCE M2M cast heads (details : $src — H5c): the set the cast
     * goes to is read over the very source the parent is composed over, so
     * its leaves dispatch as a SAME-ROW AssocSub — empty prefix, shared row
     * var; slot-read casts keep their own registration route. A set with a
     * filter of its own has not every row of that source: its loud wall
     * stands. Returns {@code assocs} unchanged when nothing registers. */
    static java.util.Map<String, Substitution.AssocSub> withWholeSourceCasts(
            ClassSources sources, ClassSource cs,
            java.util.Map<String, Substitution.AssocSub> assocs) {
        ClassSource value = cs.over();
        if (value == null) {
            return assocs;
        }
        java.util.Map<String, Substitution.AssocSub> out = assocs;
        for (var e : cs.bindings().entrySet()) {
            if (out.containsKey(e.getKey())) {
                continue;
            }
            if (Pipelines.unwrapToOne(e.getValue())
                    instanceof TypedNewInstanceCast nic
                    && Pipelines.unwrapToOne(nic.source())
                            instanceof com.legend.compiler.spec.typed
                                    .TypedVariable sv
                    && sv.name().equals(cs.rowVar())) {
                ClassSource child = sources.handedOn(cs, nic, value);
                if (!hasEveryRowOf(value, child)) {
                    continue;
                }
                if (out == assocs) {
                    out = new java.util.LinkedHashMap<>(assocs);
                }
                out.put(e.getKey(), new Substitution.AssocSub(
                        "", child.rowVar(), child.bindings(),
                        nic.classFqn(),
                        Pipelines.slotAliases(child.pipeline())));
            }
        }
        return out;
    }

    /** Whether {@code child} is composed over {@code value} with no filter between: its own steps add no row and drop
     * none. */
    private static boolean hasEveryRowOf(ClassSource value, ClassSource child) {
        TypedSpec at = child.pipeline();
        while (at != value.pipeline() && at instanceof com.legend.compiler.spec.typed.TypedNavigate step) {
            at = step.source();
        }
        return child.over() == value && at == value.pipeline();
    }
}
