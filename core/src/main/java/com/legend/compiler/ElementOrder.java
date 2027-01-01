// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import java.util.Arrays;
import java.util.stream.IntStream;

/** The elements of a model by their {@link SymbolTable} ids, each once, in the order they were registered. */
final class ElementOrder {
    private int[] ids = new int[256];
    /** By id: an element's place in the order, from 1; 0 for a name that is no element's. */
    private int[] places = new int[256];
    private int size;

    /** Registers {@code id} last; one that is registered keeps its place. */
    void add(int id) {
        if (contains(id)) {
            return;
        }
        if (size == ids.length) {
            ids = Arrays.copyOf(ids, size * 2);
        }
        if (id >= places.length) {
            places = Arrays.copyOf(places, Math.max(id + 1, places.length * 2));
        }
        ids[size++] = id;
        places[id] = size;
    }

    boolean contains(int id) {
        return id >= 0 && id < places.length && places[id] != 0;
    }

    /** Every element's id, in order. */
    IntStream ids() {
        return Arrays.stream(ids, 0, size);
    }

    /** The ids of {@code some} that are elements', in order. */
    IntStream inOrder(IntStream some) {
        return some.filter(this::contains).map(id -> places[id]).sorted().map(place -> ids[place - 1]);
    }
}
