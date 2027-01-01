// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.List;
import java.util.Objects;

/**
 * A graph-fetch tree {@code #{Class{…}}#} written as a VALUE, not as the tree argument of {@code graphFetch},
 * {@code graphFetchChecked}, {@code serialize} or {@code isDistinct} (a function that returns it, a collection or a
 * call that holds it). legend-engine types it {@code RootGraphFetchTree<T>[1]} and compiles such a model
 * (TestDomainCompilationFromGrammar#testCompilationForGraphFetchTreeWithSubTypeTreeAtRootLevel); lite types it the
 * same, its nodes validated against its root class as a tree argument's are. Lite reads a tree only where one of those
 * functions takes it: what needs this value meets a gap of lite's, refused where the query is resolved
 * ({@code resolver.StoreEscapees}), so it fails no compile (check what is asked, 2026-12-20).
 *
 * @param rootClass the tree's root class
 * @param tree      the validated property tree
 * @param info      {@code RootGraphFetchTree<rootClass>[1]}
 */
public record TypedGraphTreeValue(String rootClass, List<TypedGraphTree> tree, ExprType info) implements TypedSpec {

    public TypedGraphTreeValue {
        Objects.requireNonNull(rootClass, "rootClass");
        tree = List.copyOf(tree);
        Objects.requireNonNull(info, "info");
    }

    /** What a query that needs this value is refused with: a gap of lite's. */
    public com.legend.error.NotImplementedException gap() {
        return new com.legend.error.NotImplementedException("a graph-fetch tree #{" + rootClass
                + "{...}}# read as a value is not supported yet: lite reads a tree where graphFetch, graphFetchChecked,"
                + " serialize or isDistinct takes it");
    }

    @Override
    public List<TypedSpec> children() {
        return List.of();
    }

    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedGraphTreeValue(rootClass, tree, info);
    }

    @Override
    public TypedSpec withChildren(List<TypedSpec> children) {
        TypedSpec.expectChildren(children, 0, "TypedGraphTreeValue");
        return this;
    }
}
