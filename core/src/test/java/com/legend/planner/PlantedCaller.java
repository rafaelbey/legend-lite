// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

/** A class PLANTED in the planner's package that reads who a run is for, for {@code ArchitectureTest}'s bite alone. */
public final class PlantedCaller {

    private PlantedCaller() {
    }

    static String planted(com.legend.caller.Caller caller) {
        return caller.user();
    }
}
