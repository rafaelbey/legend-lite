// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CatalogFeature;
import com.legend.error.LakehouseFeature;

/** POST-CONDITION (core/README rule 9): no {@code TypedGetAll} or
 * {@code TypedUserCall} survives store resolution — a RESOLVER-phase
 * gap named as such, with its ancestry path — and no
 * {@code TypedRefusal}: a mapping's refused property a query reads is
 * refused here, at use, and so is a call to a store view lite could not
 * lift yet. */
final class StoreEscapees {

    private StoreEscapees() {
    }

    static void check(TypedSpec n) {
        check(n, "root", TypedSpec.nodeSet());
    }

    private static void check(TypedSpec n, String path, java.util.Set<TypedSpec> seen) {
        if (!seen.add(n)) {
            return;
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedRefusal refused) {
            // a relational set's property the typer refused, which this query reads: its refusal, at use (the
            // normalizer on demand; a query that does not read it answers)
            throw refused.atUse();
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedGraphTreeValue tree) {
            // a graph-fetch tree written as a value, which this query needs: a gap of lite's, at use
            throw tree.gap();
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedNativeCall nc
                && (com.legend.compiler.element.type.PlatformTypes
                        .EXECUTION_PLAN.equals(nc.callee().qualifiedName())
                        || com.legend.compiler.element.type.PlatformTypes
                                .PREVAL.equals(nc.callee().qualifiedName()))) {
            // the PLAN HANDLE is opaque (#47): its query lambda is
            // compiled by the PLAN LANE at consumption (planToString /
            // plan walks) under the call's own mapping and plan
            // parameters — Phase-H resolution neither descends into it
            // nor demands a bound chain here (getAll-76 lane, §6.1)
            return;
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedSubQuery q) {
            throw new com.legend.error.NotImplementedException(
                    CatalogFeature.FUNCTION_OVER_A_LIST, "store resolution left a question about the objects of '"
                    + q.of() + "' unplanned — a question asked here is not supported by the resolver yet [at " + path
                    + "]");
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedJoinSlot js) {
            throw new com.legend.error.NotImplementedException(
                    "store resolution left join slot '" + js.alias()
                    + "' unmaterialized — a slot outside a class pipeline or a"
                    + " view body is a resolver gap [at " + path + "]");
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedAccessPointRead read) {
            throw new com.legend.error.NotImplementedException(LakehouseFeature.READS,
                    "store resolution left the read of the access point " + read.product() + "." + read.accessPoint()
                    + " uninlined — an access point read here, in the code of a mapping or a class, is not supported"
                    + " by the resolver yet [at " + path + "]");
        }
        if (n instanceof TypedGetAll ga) {
            throw new com.legend.error.NotImplementedException(
                    "store resolution left getAll(" + ga.classFqn()
                    + ") unresolved — the query shape around it is not"
                    + " supported by the resolver yet [at " + path + "]");
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedUserCall uc
                && com.legend.compiler.spec.typed.StoreElementIdentity.isIdentity(uc)) {
            // a store-element IDENTITY (db->schema('S')->table('T')) is a
            // value the structural natives consume — not an unresolved call
            return;
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedUserCall uc
                && com.legend.builtin.Subsumed.of(uc.callee().qualifiedName()).isPresent()) {
            // a SUBSUMED engine program (Subsumed.java): a typed opaque value
            // by decision, never an unresolved call
            return;
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedUserCall uc) {
            throw new com.legend.error.NotImplementedException(
                    "store resolution left user call '"
                    + uc.callee().qualifiedName()
                    + "' uninlined — the call shape is not supported by the"
                    + " resolver yet [at " + path + "]");
        }
        String next = path + " > " + n.getClass().getSimpleName();
        for (TypedSpec c : n.children()) {
            check(c, next, seen);
        }
    }
}
