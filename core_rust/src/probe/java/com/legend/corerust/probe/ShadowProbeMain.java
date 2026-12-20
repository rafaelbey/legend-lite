// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.probe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** The swap probe as a build action (//core_rust:probe_run, a java_run): writes {@link ShadowProbe#report()} to the file named. */
public final class ShadowProbeMain {

    private ShadowProbeMain() {
    }

    public static void main(String[] args) throws IOException {
        Files.writeString(Path.of(args[0]), ShadowProbe.report(), StandardCharsets.UTF_8);
    }
}
