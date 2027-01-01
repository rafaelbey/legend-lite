// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.ArrayList;
import java.util.List;

/**
 * A data product's access point read as a relation, {@code #P{product.accessPoint}#}, typed
 * (docs/designs/2026-12-18-querying-data-products.md, item 1): the access point's function applied to the values the
 * read gives its parameters, its relation the read's.
 * Phase G&frac12; inlines the read as it inlines any call, into its relation, but only in an inliner that says who
 * serves it ({@code UserCallInliner}): the planner's, which serves an access point with a target only on a runtime of
 * that engine. In any other inliner the read stands. No node of this kind is lowered.
 *
 * @param product     the product's full name
 * @param accessPoint the access point's id
 * @param target      the engine the access point is served on, as written ({@code LH(Target, |...)}); null: wherever
 *                    the query runs
 * @param function    the access point's function, which reads nothing of the query around the read
 * @param values      a value for each of the function's parameters, in their order
 * @param info        the function's relation type
 */
public record TypedAccessPointRead(String product, String accessPoint, @com.legend.base.Nullable String target,
        TypedLambda function, List<TypedSpec> values, ExprType info) implements TypedSpec {

    public TypedAccessPointRead {
        values = List.copyOf(values);
    }

    /** The error a phase after G&frac12; raises where this node reaches it: an inliner's gap, never the user's. */
    public IllegalStateException escaped() {
        return new IllegalStateException("the access point read #P{" + product + "." + accessPoint + "}# reached a"
                + " phase after G½, which inlines it");
    }

    /** The function, then the values. */
    @Override
    public List<TypedSpec> children() {
        List<TypedSpec> kids = new ArrayList<>(values.size() + 1);
        kids.add(function);
        kids.addAll(values);
        return kids;
    }

    @Override
    public TypedSpec withChildren(List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, values.size() + 1, "TypedAccessPointRead");
        return new TypedAccessPointRead(product, accessPoint, target, (TypedLambda) kids.get(0),
                kids.subList(1, kids.size()), info);
    }

    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedAccessPointRead(product, accessPoint, target, function, values, info);
    }
}
