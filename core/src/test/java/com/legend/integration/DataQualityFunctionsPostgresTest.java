// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

/** {@link DataQualityFunctionsTest}'s questions on the embedded Postgres. */
class DataQualityFunctionsPostgresTest {

    @Test
    void theyAnswerAsTheCallsTheyStandFor() {
        DataQualityFunctionsTest.assertAnswers(TestBackends.of(DatabaseType.Postgres));
    }
}
