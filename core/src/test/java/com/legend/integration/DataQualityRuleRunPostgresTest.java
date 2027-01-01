// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

/** {@link DataQualityRuleRunTest}'s rows and ids on the embedded Postgres. */
class DataQualityRuleRunPostgresTest {

    @Test
    void theRowsAskedForComeWithTheirCountAndAnIdOfTheirOwn() {
        DataQualityRuleRunTest.assertRows(TestBackends.of(DatabaseType.Postgres));
    }

    @Test
    void aValueIsDigestedByItsText() {
        DataQualityRuleRunTest.assertTexts(TestBackends.of(DatabaseType.Postgres));
    }

    @Test
    void aRowThatDoesNotSayYesBreaksTheRule() {
        DataQualityRuleRunTest.assertNoYes(TestBackends.of(DatabaseType.Postgres));
    }

    @Test
    void aFloatIsDigestedByItsDigits() {
        DataQualityRuleRunTest.assertFloats(TestBackends.of(DatabaseType.Postgres));
    }
}
