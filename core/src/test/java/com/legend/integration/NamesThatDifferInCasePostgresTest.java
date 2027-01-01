// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

/** {@link NamesThatDifferInCaseTest} on the embedded Postgres, which tells such names apart by itself. */
class NamesThatDifferInCasePostgresTest {

    @Test
    void eachIsReadByItsOwnName() {
        NamesThatDifferInCaseTest.assertApart(TestBackends.of(DatabaseType.Postgres));
    }
}
