// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

/** {@link DataQualityClassRuleRunTest} on the embedded Postgres. */
class DataQualityClassRuleRunPostgresTest {

    @Test
    void everyConstraintOfTheNameIsHeld() {
        DataQualityClassRuleRunTest.assertOneName(postgres());
    }

    private static TestBackend postgres() {
        return TestBackends.of(DatabaseType.Postgres);
    }

    @Test
    void anObjectShowsWhatItsConstraintsReadAndEveryDefect() {
        DataQualityClassRuleRunTest.assertObjects(postgres());
    }

    @Test
    void aConstraintOnAListIsNamedToo() {
        DataQualityClassRuleRunTest.assertLists(postgres());
    }

    @Test
    void anObjectsDefectsAreThoseOfWhatItHoldsToo() {
        DataQualityClassRuleRunTest.assertHeld(postgres());
    }

    @Test
    void aMissingValueBreaksAConstraintAndStopsNoRun() {
        DataQualityClassRuleRunTest.assertMissing(postgres());
    }

    @Test
    void twoObjectsWhereOneMayBeAreAnError() {
        DataQualityClassRuleRunTest.assertTwice(postgres());
    }
}
