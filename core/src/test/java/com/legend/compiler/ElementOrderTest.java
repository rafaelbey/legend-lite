// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ElementOrderTest {

    private static ElementOrder of(int... ids) {
        ElementOrder order = new ElementOrder();
        for (int id : ids) {
            order.add(id);
        }
        return order;
    }

    @Test
    void anElementKeepsThePlaceItWasFirstRegisteredAt() {
        assertArrayEquals(new int[] {900, 3, 700, 0}, of(900, 3, 700, 3, 0, 900).ids().toArray());
    }

    @Test
    void someIdsComeInTheModelsOrderAndOnlyItsElements() {
        ElementOrder order = of(900, 3, 700, 0);
        assertArrayEquals(new int[] {900, 700, 0}, order.inOrder(IntStream.of(0, 5, 700, -1, 5000, 900)).toArray());
        assertTrue(order.contains(0));
        assertFalse(order.contains(5));
        assertFalse(order.contains(-1));
        assertFalse(order.contains(5000));
    }

    @Test
    void aLargeModelsElementsKeepTheirOrder() {
        int[] falling = IntStream.iterate(5000, id -> id - 1).limit(5000).toArray();
        ElementOrder order = of(falling);
        assertArrayEquals(falling, order.ids().toArray());
        assertArrayEquals(new int[] {4999, 17, 1}, order.inOrder(IntStream.of(1, 17, 4999)).toArray());
    }
}
