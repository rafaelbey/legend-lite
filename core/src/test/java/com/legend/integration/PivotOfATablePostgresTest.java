// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

/** {@link PivotOfATableTest} on the embedded Postgres, which keeps a table's names in small letters. */
class PivotOfATablePostgresTest {

    @Test
    void itGroupsByWhatTheModelSays() throws Exception {
        PivotOfATableTest.assertAnswers(TestBackends.of(DatabaseType.Postgres));
    }
}
