// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A question about other objects, asked inside a query of the row {@code of} stands for: {@code query} is a query of
 * its own over the objects the row leads to, and {@code reads} are what it reads of that row, each at the place its
 * name in {@code holes} marks. The enclosing query computes the reads and nothing else of it, so they are its children.
 *
 * <p>Lives within the resolver only: the enclosing query's row rewrite puts the reads in their places
 * ({@link #filled}).
 */
public record TypedSubQuery(String of, TypedSpec query, List<String> holes, List<TypedSpec> reads, ExprType info)
        implements TypedSpec {

    public TypedSubQuery {
        holes = List.copyOf(holes);
        reads = List.copyOf(reads);
        if (holes.size() != reads.size()) {
            throw new IllegalArgumentException("a sub-query has a read for each place: " + holes.size() + " places, "
                    + reads.size() + " reads");
        }
    }

    /** The query, each read in its place. */
    public TypedSpec filled() {
        Map<String, TypedSpec> places = new LinkedHashMap<>();
        for (int i = 0; i < holes.size(); i++) {
            places.put(holes.get(i), reads.get(i));
        }
        return places.isEmpty() ? query : TypedSubst.apply(query, places);
    }

    @Override
    public List<TypedSpec> children() {
        return reads;
    }

    @Override
    public TypedSpec withChildren(List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, reads.size(), "TypedSubQuery");
        return new TypedSubQuery(of, query, holes, kids, info);
    }

    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedSubQuery(of, query, holes, reads, info);
    }
}
