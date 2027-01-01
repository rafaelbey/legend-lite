// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

/** {@link DataQualityComparisonRunTest} on the embedded Postgres. */
class DataQualityComparisonRunPostgresTest {

    @Test
    void whatChangedIsShownBesideWhatItWas() {
        DataQualityComparisonRunTest.assertChanged(postgres());
    }

    @Test
    void aKeyMayBeMissing() {
        DataQualityComparisonRunTest.assertMissingKey(postgres());
    }

    @Test
    void whatOneSideHoldsMoreOftenIsABreak() {
        DataQualityComparisonRunTest.assertCounted(postgres());
    }

    @Test
    void equalAmountsAreEqualHoweverManyPlacesTheirColumnsHave() {
        DataQualityComparisonRunTest.assertAmounts(postgres());
    }

    @Test
    void aValueOfAnyTypeIsComparedAndShown() {
        DataQualityComparisonRunTest.assertTypes(postgres());
    }

    @Test
    void aDigestThatTheRuleNamesIsTakenAsItIs() {
        DataQualityComparisonRunTest.assertOwnDigest(postgres());
    }

    @Test
    void aDigestThatOneSideHasIsComparedWithOneThatIsWorkedOut() {
        DataQualityComparisonRunTest.assertOneDigest(postgres());
    }

    private static TestBackend postgres() {
        return TestBackends.of(DatabaseType.Postgres);
    }
}
