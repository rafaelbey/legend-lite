// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

/** The stress corpus's model text, for a test of another package. */
public final class StressCorpusText {

    private StressCorpusText() {
    }

    public static String model() throws Exception {
        return StressCorpus.model();
    }
}
