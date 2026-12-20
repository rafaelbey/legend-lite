// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.probe;

import com.legend.model.SetId;
import com.legend.protocol.SetIds;

/**
 * What the swap probe reports from inside a JVM: the jar {@code com.legend.protocol.SetIds} was loaded from, the jar
 * its caller in core ({@code com.legend.model.SetId}) was loaded from, and what that caller answers. Three lines.
 */
public final class ShadowProbe {

    private ShadowProbe() {
    }

    /** The report: {@code SetIds=<jar>}, {@code SetId=<jar>}, {@code defaultFor=<core's caller's answer>}. */
    public static String report() {
        return "SetIds=" + jar(SetIds.class) + "\nSetId=" + jar(SetId.class) + "\ndefaultFor=" + SetId.defaultFor("a::B") + "\n";
    }

    /** The report expected when the build flag names the overlay target {@code swap}: the shadow under {@code probe};
     *  main's class under {@code none} and under every layer (no layer's overlay holds this class). */
    public static String expected(String swap) {
        return swap.equals("probe")
                ? "SetIds=libprobe_shadow.jar\nSetId=libmodel.jar\ndefaultFor=core_rust-probe:a_B\n"
                : "SetIds=libprotocol.jar\nSetId=libmodel.jar\ndefaultFor=a_B\n";
    }

    /** The file name of the jar (or directory) {@code c} was loaded from. */
    private static String jar(Class<?> c) {
        String path = c.getProtectionDomain().getCodeSource().getLocation().getPath();
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
