// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package org.teavm.classlib.java.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The corrected distinct, run on the JVM (it is plain Java): each element once, however the elements come. */
class TDistinctStreamImplTest {

    @Test
    void anElementIsLetThroughOnce() {
        assertArrayEquals(new Object[] {"a", "b", "c"}, TStream.of("a", "b", "a", "c", "b").distinct().toArray());
        assertArrayEquals(new Object[] {"a", "b", "c"}, TStream.of(0, 1).flatMap(i -> i == 0 ? TStream.of("a", "b") : TStream.of("b",
                "a", "c")).distinct().toArray());
        assertArrayEquals(new Object[] {"a", "b", "c"}, TStream.concat(TStream.of("a", "b"), TStream.of("b", "c", "a")).distinct()
                .toArray());
        assertArrayEquals(new Object[] {"a", "a", "b", "b"}, TStream.of("a", "b", "a").distinct().flatMap(e -> TStream.of(e, e))
                .toArray());
        assertEquals(2, TStream.of(0, 1).flatMap(i -> TStream.of("a", "b")).distinct().count());
    }
}
