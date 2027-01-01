// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedFrom;
import com.legend.compiler.spec.typed.TypedGraphFetch;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSpec;

/**
 * Call-site routing context (slice-1 job 1): the helpers that thread a
 * query's OWN mapping/chain context to every consumption point — the
 * spine fold for pre-walk consumers and the execute()/executionPlan()
 * argument context for the generic walk. Extracted from StoreResolver
 * (file-size guardrail); the semantics live with the resolver.
 */
final class RoutingContext {

    private RoutingContext() {
    }

    /** The mapping REF of an execute()/executionPlan() call, or null
     * when the node is not one (or its mapping argument is not a plain
     * reference — those keep the outer context). */
    static com.legend.compiler.spec.typed.@com.legend.base.Nullable
            TypedPackageableRef routedEntryMapping(TypedNativeCall nc0,
            java.util.function.UnaryOperator<TypedSpec> bind) {
        TypedNativeCall nc = entryCall(nc0, bind);
        boolean routed = com.legend.builtin.NativeFn.Handle.isExecute(nc.callee().id());
        return routed && nc.args().size() >= 2
                && nc.args().get(1) instanceof com.legend.compiler.spec
                        .typed.TypedPackageableRef mr ? mr : null;
    }

    /** The call whose mapping and runtime arguments NAME the routing: an
     * execute / executionPlan call itself, or the executionPlan BUILD a
     * plan-execute peels to ({@code $plan->execute(values, ext)} where
     * {@code $plan} is let-bound to {@code executionPlan(f, m, rt, ext)}) —
     * a plan execution re-evaluated as a value routes exactly as the plan
     * statement did. */
    static TypedNativeCall entryCall(TypedNativeCall nc,
            java.util.function.UnaryOperator<TypedSpec> bind) {
        if (com.legend.compiler.element.type.PlatformTypes.EXECUTION_PLAN_EXECUTE
                        .equals(nc.callee().qualifiedName())
                && !nc.args().isEmpty()
                && bind.apply(nc.args().get(0)) instanceof TypedNativeCall pb
                && com.legend.compiler.element.type.PlatformTypes.EXECUTION_PLAN
                        .equals(pb.callee().qualifiedName())) {
            return pb;
        }
        return nc;
    }

    static StoreResolver.Context routedContext(TypedNativeCall nc0,
            StoreResolver.Context outer,
            com.legend.compiler.spec.SpecCompiler specs,
            java.util.List<TypedSpec> lets) {
        java.util.function.UnaryOperator<TypedSpec> bind =
                v -> com.legend.compiler.spec.typed.Lets.bound(v, lets);
        TypedNativeCall nc = entryCall(nc0, bind);
        var mr = java.util.Objects.requireNonNull(routedEntryMapping(nc, bind));
        var bound = com.legend.compiler.spec.ExecuteChainAssembly.runtimeContext(nc, lets, specs)
                .withOptions(com.legend.compiler.spec.ExecuteChainAssembly
                        .executionContextArg(nc), bind);
        return new StoreResolver.Context(mr.fullPath(),
                bound.runtime().isPresent() ? bound.runtime().get().fullPath() : outer.runtimeFqn(),
                bound.chainMappings(), bound.jsonSources(), null);
    }

    /** The context in effect at the chain's getAll: fold every in-chain
     * from() met on the source spine (deepest wins by composition) —
     * the SAME folding the collect walk applies at 'in-chain from()
     * re-scopes BOTH locals'. Pre-walk consumers (the synthetic-head
     * canonicalizer) must dispatch under THIS context, not the entry
     * context: an entry-captured context re-derives at consumption what
     * the query's own from() already decided (slice-1 job 1 — the
     * runtime-fallback firings were all such stale captures). */
    static StoreResolver.Context spineContext(TypedSpec top,
            StoreResolver.Context outer,
            java.util.function.BiFunction<TypedFrom, StoreResolver.Context,
                    StoreResolver.Context> fromContext) {
        StoreResolver.Context c = outer;
        TypedSpec cur = top;
        while (true) {
            if (cur instanceof TypedFrom fr) {
                c = fromContext.apply(fr, c);
                cur = fr.source();
            } else if (cur instanceof TypedSerialize sz) {
                cur = sz.source() instanceof TypedGraphFetch gf
                        ? gf.source() : sz.source();
            } else if (cur instanceof TypedProject n) {
                cur = n.source();
            } else if (cur instanceof TypedGroupBy n) {
                cur = n.source();
            } else if (cur instanceof TypedFilter n) {
                cur = n.source();
            } else if (cur instanceof TypedDistinct n) {
                cur = n.source();
            } else if (cur instanceof TypedLimit n) {
                cur = n.source();
            } else if (cur instanceof TypedSlice n) {
                cur = n.source();
            } else if (cur instanceof TypedSortBy n) {
                cur = n.source();
            } else if (cur instanceof TypedMap n) {
                cur = n.source();
            } else if (cur instanceof com.legend.compiler.spec.typed
                    .TypedPropertyAccess n) {
                cur = n.source();
            } else if (cur instanceof com.legend.compiler.spec.typed.TypedMilestonedAccess n) {
                cur = n.source();
            } else if (cur instanceof TypedNativeCall n
                    && !n.args().isEmpty()) {
                cur = n.args().get(0);
            } else {
                break;
            }
        }
        return c;
    }

}
