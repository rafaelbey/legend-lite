// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FrameCtesTest {

    private static final SqlSelect ROWS = SqlSelect.starOf(new SqlSource.Table("T", "t", List.of(), false, Map.of(), NameQuoting.BARE));

    private static SqlSelect read(String name) {
        return SqlSelect.starOf(new SqlSource.Cte(name, "r", List.of()));
    }

    @Test
    void aStatementsOwnExpressionsAreNotFramesItLacks() {
        SqlQuery own = new SqlWith(List.of(new SqlWith.Cte("__let0", read("frame_a"))), read("__let0"));
        assertEquals(new SqlWith(List.of(new SqlWith.Cte("frame_a", ROWS, true), new SqlWith.Cte("__let0", read("frame_a"))), read("__let0")),
                FrameCtes.attach(own, Map.of("frame_a", ROWS)));
    }

    @Test
    void aFrameThatIsNotDefinedIsNamed() {
        assertEquals("frame 'frame_b' is referenced but not defined", assertThrows(IllegalStateException.class,
                () -> FrameCtes.attach(new SqlWith(List.of(new SqlWith.Cte("__let0", ROWS)), read("frame_b")), Map.of("frame_a", ROWS))).getMessage());
    }
}
