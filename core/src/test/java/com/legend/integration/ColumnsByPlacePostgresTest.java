// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackends;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** {@link ColumnsByPlaceTest} on the embedded Postgres. */
class ColumnsByPlacePostgresTest {

    @Test
    void twoTablesArePutTogether() {
        Map<String, List<List<String>>> asked = new HashMap<>(ColumnsByPlaceTest.PUT_TOGETHER);
        asked.putAll(ColumnsByPlaceTest.NAMES_APART_IN_CASE);
        asked.putAll(ColumnsByPlaceTest.FOUND);
        ColumnsByPlaceTest.assertAnswers(TestBackends.of(DatabaseType.Postgres), asked);
    }
}
