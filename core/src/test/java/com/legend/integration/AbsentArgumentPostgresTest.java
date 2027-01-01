// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackends;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link AbsentArgumentIntegrationTest}'s answers on the embedded Postgres, whose concat and greatest skip a NULL as
 *  DuckDB's do. */
class AbsentArgumentPostgresTest {

    @Test
    void answered() {
        assertEquals(List.of("[alpha, ab, null, alpha]", "[xwaGE=, YWI, null, null]", "[=hello, Ihello, null, =hello]",
                "[64, 8, null, null]", "[waGE=, YWI, null, null]"), AbsentArgumentIntegrationTest.columns(TestBackends.of(DatabaseType.Postgres),
                "decoded", "tail", "after", "left", AbsentArgumentIntegrationTest.PURE_SUBSTRING));
    }
}
