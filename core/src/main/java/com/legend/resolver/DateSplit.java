// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSpec;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The TWO-DATES-PER-HEAD date splitter (StoreResolver PHASE 1b,
 * extracted at the file-size guardrail) — see
 * {@link #splitDatedHeads}. */
final class DateSplit {

    private DateSplit() {
    }

    /** PHASE 1b — TWO-DATES-PER-HEAD (engine keys separate joins by
     * date): when ONE chain is navigated with DIFFERENT temporal
     * arguments, each distinct date-set beyond the first renames to a
     * date-fingerprinted synthetic head ('product#d1') — a separate join
     * identity carrying its own spec; SyntheticHeads.realHead() keeps every model lookup
     * transparent. Same-date accesses keep sharing one join
     * (merge-by-identity). Runs BEFORE spec collection so the conflict
     * throw never fires for split chains. Mutates {@code ops} in place;
     * returns the (possibly rewritten) terminal. */
    static TypedSpec splitDatedHeads(List<TypedSpec> ops, TypedSpec top,
            TemporalFrame temporal, SyntheticHeads synthetics) {
        return split(ops, top, null, temporal, synthetics);
    }

    /** {@link #splitDatedHeads} of what {@code ops} read of the objects that {@code step} is taken from: the name of its
     *  hop is the step's own, at the date it is taken at. */
    static void splitBelow(List<TypedSpec> ops, TypedSpec step, TemporalFrame temporal, SyntheticHeads synthetics) {
        split(ops, step, step, temporal, synthetics);
    }

    private static TypedSpec split(List<TypedSpec> ops, TypedSpec top, @Nullable TypedSpec step,
            TemporalFrame temporal, SyntheticHeads synthetics) {
        Map<String, List<com.legend.compiler.spec.typed
                .TypedMilestonedAccess>> datedByChain =
                new LinkedHashMap<>();
        Set<String> plainChains = new LinkedHashSet<>();
        TemporalFrame.HopVisitor byChain = (chain, hop) -> {
            if (chain != null && hop instanceof TypedMilestonedAccess dated) {
                datedByChain.computeIfAbsent(chain, k -> new ArrayList<>()).add(dated);
            } else if (chain != null) {
                // PLAIN reads ($p.classification.type — no date args): the
                // splitter reserves the BASE join identity for these, so a
                // foreign-dated access on the same chain must mint its own
                plainChains.add(chain);
            }
        };
        if (step != null) {
            byChain.hop(Questions.propertyOf(step), step);
        }
        for (TypedSpec op : ops) {
            if (op instanceof TypedFilter f) {
                TemporalFrame.hops(f.predicate(), byChain);
            }
            if (op instanceof TypedSortBy sb) {
                TemporalFrame.hops(sb.key(), byChain);
            }
        }
        if (top instanceof TypedProject || top instanceof TypedGroupBy) {
            for (TypedLambda fn : terminalLambdas(top)) {
                TemporalFrame.hops(fn, byChain);
            }
        }
        IdentityHashMap<TypedSpec, String> dateRenames =
                new IdentityHashMap<>();
        IdentityHashMap<TypedSpec, Boolean> ctxStrips =
                new IdentityHashMap<>();
        for (var chainDates : datedByChain.entrySet()) {
            // BASE identity is RESERVED for the propagation whenever a
            // plain access coexists — including one created by STRIPPING
            // an explicit context-equal date (that access IS the
            // propagation, engine merge-by-identity) — so a foreign date
            // never shares the propagated join
            // (testMilestoneDatePropogationThru*IsIndenpendent...)
            List<com.legend.compiler.spec.typed.TypedMilestonedAccess>
                    foreign = new ArrayList<>();
            List<com.legend.compiler.spec.typed.TypedMilestonedAccess>
                    ctxEqual = new ArrayList<>();
            // a hop that states a date hands it on, and the context goes no further
            boolean underADate = datedByChain.keySet().stream().anyMatch(c -> chainDates.getKey().startsWith(c + "."));
            for (var ma : chainDates.getValue()) {
                TemporalFrame.TemporalSpec ctx = underADate ? null : temporal.contextSpec(ma.info().type() instanceof
                        com.legend.compiler.element.type.Type.ClassType ct
                        ? ct.fqn() : null);
                (temporal.statedBy(ma).equals(ctx) ? ctxEqual : foreign).add(ma);
            }
            // ctx-equal dates STRIP only when a FOREIGN date coexists on
            // the chain (the collision case) — an all-context chain keeps
            // its dated channel (embedded multi-hop heads have no plain
            // route yet: testConstraintUsageOfThisMilestoningContext1)
            if (foreign.isEmpty()) {
                continue;
            }
            boolean named = step instanceof TypedMilestonedAccess dated && foreign.contains(dated);
            if (named) {
                foreign.addAll(ctxEqual);
                ctxEqual.clear();
            }
            for (var ma : ctxEqual) {
                ctxStrips.put(ma, Boolean.TRUE);
            }
            boolean baseTaken = !named && (!ctxEqual.isEmpty() || plainChains.contains(chainDates.getKey()));
            Map<TemporalFrame.TemporalSpec, String> byArgs =
                    new LinkedHashMap<>();
            for (var ma : foreign) {
                TemporalFrame.TemporalSpec spec = temporal.statedBy(ma);
                String name = byArgs.get(spec);
                if (name == null) {
                    name = byArgs.isEmpty() && !baseTaken ? ma.property()
                            : synthetics.mintDateName(ma.property());
                    byArgs.put(spec, name);
                }
                if (!name.equals(ma.property())) {
                    dateRenames.put(ma, name);
                }
            }
        }
        if (!ctxStrips.isEmpty() || !dateRenames.isEmpty()) {
            for (int i = 0; i < ops.size(); i++) {
                ops.set(i, synthetics.replaceDatedNodes(ops.get(i),
                        dateRenames, ctxStrips));
            }
            top = step != null ? step : synthetics.replaceDatedNodes(top, dateRenames, ctxStrips);
        }
        return top;
    }

    private static List<TypedLambda> terminalLambdas(TypedSpec top) {
        return StoreResolver.terminalLambdas(top);
    }
}
