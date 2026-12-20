// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.probe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** The overlay probe as a build action (//core_rust:overlay_run, a java_run): {@code CLASSES OUT}. */
public final class OverlayProbeMain {

    private OverlayProbeMain() {
    }

    public static void main(String[] args) throws IOException {
        Files.writeString(Path.of(args[1]), OverlayProbe.report(OverlayProbe.rows(Path.of(args[0]))), StandardCharsets.UTF_8);
    }
}
