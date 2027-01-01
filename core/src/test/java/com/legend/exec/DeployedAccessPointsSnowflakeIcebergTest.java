// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

/** {@link DeployedAccessPointsSnowflakeTest}, every table they read an Iceberg one. */
class DeployedAccessPointsSnowflakeIcebergTest extends DeployedAccessPointsSnowflakeTest {

    @Override
    String tables() {
        return " as Iceberg";
    }
}
