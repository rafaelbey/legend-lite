// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.resolver;

import com.legend.compiler.spec.typed.TypedJoinSlot;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedSpec;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * FIRST-READ ORDER of a class pipeline's step joins (corpus-zero program,
 * cluster B, 2026-09-12). The resolver mints a class source's steps in
 * PHASE order — a nav-date chain registers first and sinks deepest
 * ({@link Pipelines#sinkNavSteps}), a demand-pass slot lands above — while
 * the engine attaches root-anchored joins in the order the query first
 * reads them (filter paths, then the terminal's columns: group keys
 * before aggregates, projection columns left to right). The two orders
 * agree on rows and differ on text, and the plan-text goldens are text.
 *
 * <p>{@link #byFirstRead} re-sequences the maximal run of consecutive
 * steps at the top of a pipeline — {@link TypedNavigate} steps with an
 * alias and {@link TypedJoinSlot}s — so that steps appear in
 * {@code order}, keeping every step AFTER the steps it depends on: the
 * sibling aliases its own predicate reads (a nested navigation's parent)
 * and {@code mustFollow} (a milestoned head's window reads a nav-date
 * step's composed column, stamped later in the walk — the sink's
 * invariant, preserved). Steps absent from {@code order} keep their
 * relative order at the end (the walk cancels undemanded ones). Any
 * other node kind bounds the run; nothing crosses it. A LEFT-join chain
 * whose conditions read only the root and earlier steps is
 * order-independent on rows, so this is a spelling decision made once,
 * here, and never in the lowering.
 */
final class SlotOrder {

    private SlotOrder() {
    }

    static TypedSpec byFirstRead(TypedSpec pipeline, List<String> order,
            Map<String, Set<String>> mustFollow) {
        if (order.isEmpty()) {
            return pipeline;
        }
        List<TypedSpec> topDown = new ArrayList<>();
        TypedSpec base = pipeline;
        while (Pipelines.stepAlias(base) != null) {
            topDown.add(base);
            base = Pipelines.stepSource(base);
        }
        if (topDown.size() < 2) {
            return pipeline;
        }
        List<TypedSpec> original = new ArrayList<>(topDown);
        java.util.Collections.reverse(original);   // bottom-up: chain order
        // each step read ONCE, before the placement (until 2026-11-29 every round of it re-read every pending step,
        // one walk of its condition per sibling alias): its alias, the sibling steps it must follow (its own
        // condition's, and mustFollow's) and its place in the first-read order
        int n = original.size();
        List<String> names = new ArrayList<>(n);
        for (TypedSpec s : original) {
            names.add(java.util.Objects.requireNonNull(Pipelines.stepAlias(s)));
        }
        Set<String> aliases = new LinkedHashSet<>(names);
        List<Set<String>> needs = new ArrayList<>(n);
        int[] rank = new int[n];
        for (int i = 0; i < n; i++) {
            Set<String> deps = dependencies(original.get(i), aliases);
            deps.addAll(mustFollow.getOrDefault(names.get(i), Set.of()));
            deps.retainAll(aliases);
            needs.add(deps);
            int r = order.indexOf(names.get(i));
            rank[i] = r < 0 ? Integer.MAX_VALUE - 1 : r;
        }
        // the placement: of the steps whose dependencies are all placed, the one the query reads first comes next
        // (a step the order does not name after every one it names, in chain order)
        List<TypedSpec> placed = new ArrayList<>(n);
        Set<String> placedAliases = new LinkedHashSet<>();
        boolean[] done = new boolean[n];
        boolean moved = false;
        while (placed.size() < n) {
            int pick = -1;
            for (int i = 0; i < n; i++) {
                if (!done[i] && placedAliases.containsAll(needs.get(i)) && (pick < 0 || rank[i] < rank[pick])) {
                    pick = i;
                }
            }
            if (pick < 0) {
                throw new IllegalStateException("resolver bug: step dependencies form a cycle among "
                        + aliases);
            }
            moved |= pick != placed.size();
            done[pick] = true;
            placed.add(original.get(pick));
            placedAliases.add(names.get(pick));
        }
        if (!moved) {
            return pipeline;
        }
        return Pipelines.stepsOver(base, placed.reversed());
    }

    /** The sibling steps {@code step}'s own condition reads on its left row: one walk of the condition. */
    private static Set<String> dependencies(TypedSpec step, Set<String> aliases) {
        TypedLambda cond = Pipelines.stepCondition(step);
        Set<String> deps = new LinkedHashSet<>();
        if (cond.parameters().isEmpty()) {
            return deps;
        }
        String leftParam = cond.parameters().get(0);
        for (TypedSpec b : cond.body()) {
            Pipelines.aliasesReadOn(b, leftParam, aliases, deps);
        }
        deps.remove(Pipelines.stepAlias(step));
        return deps;
    }
}
