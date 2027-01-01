// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The typed tree is a graph: a let's value stands at each of its reads as the one node. The walks {@link TypedSpec}
 * gives every pass visit a node once, counted here on lets that read lets, where a walk of every read never ends.
 */
class SharedNodeWalksTest {

    private static final ExprType INT = ExprType.one(Type.Primitive.INTEGER);
    private static final TypedSpec X = new TypedVariable("x", INT);
    private static final TypedSpec Y = new TypedVariable("y", INT);
    private static final int LETS = 60;

    /** {@code $x}, then sixty values, each reading the one before it twice: 61 nodes, 2^60 readings of {@code $x}. */
    private static TypedSpec chain() {
        TypedSpec n = X;
        for (int i = 0; i < LETS; i++) {
            n = new TypedCollection(List.of(n, n), INT);
        }
        return n;
    }

    private static int nodes(TypedSpec root) {
        int[] met = {0};
        root.eachNode(n -> met[0]++);
        return met[0];
    }

    @Test
    void aVisitMeetsASharedNodeOnce() {
        assertEquals(LETS + 1, nodes(chain()));
    }

    @Test
    void aVisitMeetsANodeBeforeItsChildren() {
        TypedSpec pair = new TypedCollection(List.of(X, Y), INT);
        List<TypedSpec> met = new java.util.ArrayList<>();
        pair.eachNode(met::add);
        assertEquals(List.of(pair, X, Y), met);
    }

    @Test
    void aSearchAsksASharedNodeOnce() {
        int[] asked = {0};
        assertFalse(chain().anyNode(n -> {
            asked[0]++;
            return false;
        }));
        assertEquals(LETS + 1, asked[0]);
        assertTrue(chain().anyNode(n -> n == X));
    }

    @Test
    void aNodeRefusedIsPassedOverWithAllBeneathIt() {
        TypedSpec lambda = new TypedLambda(List.of("p"), List.of(X), INT);
        TypedSpec both = new TypedCollection(List.of(lambda, Y), INT);
        assertFalse(both.anyNode(n -> n != lambda, n -> n == X || n == lambda));
        List<TypedSpec> met = new java.util.ArrayList<>();
        both.eachNode(n -> n != lambda, met::add);
        assertEquals(List.of(both, Y), met);
    }

    @Test
    void aSharedNodeRewrittenIsSharedStill() {
        TypedSpec rewritten = chain().rewriteNodes(n -> true, n -> n == X ? Y : n);
        assertEquals(LETS + 1, nodes(rewritten));
        assertTrue(rewritten.anyNode(n -> n == Y));
        assertFalse(rewritten.anyNode(n -> n == X));
    }

    @Test
    void aRewriteThatChangesNothingIsTheSameNode() {
        TypedSpec chain = chain();
        assertTrue(chain.rewriteNodes(n -> true, n -> n) == chain);
    }

    @Test
    void aNodeNotEnteredKeepsItsChildren() {
        TypedSpec lambda = new TypedLambda(List.of("p"), List.of(X), INT);
        TypedSpec rewritten = new TypedCollection(List.of(lambda, X), INT)
                .rewriteNodes(n -> !(n instanceof TypedLambda), n -> n == X ? Y : n);
        assertTrue(rewritten.children().get(0) == lambda);
        assertTrue(rewritten.children().get(1) == Y);
    }
}
