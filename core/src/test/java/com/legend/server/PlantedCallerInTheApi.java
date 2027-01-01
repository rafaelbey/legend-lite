// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

/** A class PLANTED beside the API the browser carries that reads who a run is for, for {@code ArchitectureTest}'s bite
 *  alone. */
public final class PlantedCallerInTheApi {

    private PlantedCallerInTheApi() {
    }

    static String planted(com.legend.caller.Caller caller) {
        return caller.user();
    }
}
