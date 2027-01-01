// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.base.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * THE TAP ON THE PLACED REFUSALS (stage R, step R3 step 0; docs/rust-port/PHASE3_SHIM_DESIGN.md ruling 73: "a refusal
 * never ends as an answer"). A refusal under the swap is an exception main's own Java may catch on its way out, and a
 * catch that drops the message turns the refusal into an answer with no token. Reading main's catches says which
 * COULD take it; this tap says which stacks the suite actually throws one on, so that each stack can be laid over
 * main's {@code try} blocks ({@code port-scratch/stageR/tools/catchwalk.py}).
 *
 * <p>Inert unless the process has BOTH {@code LITE_SWAP_TRACE} set (non-empty) and Bazel's
 * {@code TEST_UNDECLARED_OUTPUTS_DIR}: then every refusal whose text holds the census token is recorded once per
 * distinct (token, exception class, {@code com.legend} frames) with its count, in
 * {@code $TEST_UNDECLARED_OUTPUTS_DIR/swap_refusals.<pid>.tsv} (rewritten at each new stack, and at the JVM's end
 * for the counts). No effect on what is thrown. No native call: the class loads without the Rust library.
 */
public final class LiteSwapTrace {

    private static final String TOKEN = "refused under the swap [";
    private static final @Nullable Path OUT = out();
    private static final Map<String, int[]> SEEN = new LinkedHashMap<>();

    private LiteSwapTrace() {
    }

    private static @Nullable Path out() {
        String on = System.getenv("LITE_SWAP_TRACE");
        String dir = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR");
        if (on == null || on.isEmpty() || dir == null || dir.isEmpty()) {
            return null;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(LiteSwapTrace::write, "lite-swap-trace"));
        return Path.of(dir, "swap_refusals." + ProcessHandle.current().pid() + ".tsv");
    }

    /** Records {@code message}'s refusal, thrown as {@code thrownAs}, on the calling thread's stack; nothing when
     *  the tap is off or the text holds no census token. */
    public static void seen(String thrownAs, @Nullable String message) {
        if (OUT == null || message == null) {
            return;
        }
        int at = message.indexOf(TOKEN);
        if (at < 0) {
            return;
        }
        int end = message.indexOf(']', at);
        String token = end < 0 ? "?" : message.substring(at + TOKEN.length(), end);
        StringBuilder frames = new StringBuilder();
        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
            String c = f.getClassName();
            if (!c.startsWith("com.legend.") || c.equals(LiteSwapTrace.class.getName())) {
                continue;
            }
            if (frames.length() > 0) {
                frames.append(" < ");
            }
            frames.append(c).append('#').append(f.getMethodName()).append('@').append(f.getFileName()).append(':')
                    .append(f.getLineNumber());
        }
        String key = token + "\t" + thrownAs + "\t" + frames;
        synchronized (SEEN) {
            int[] n = SEEN.get(key);
            if (n != null) {
                n[0]++;
                return;
            }
            SEEN.put(key, new int[] {1});
        }
        write();
    }

    private static void write() {
        Path to = OUT;
        if (to == null) {
            return;
        }
        StringBuilder text = new StringBuilder();
        synchronized (SEEN) {
            for (Map.Entry<String, int[]> e : SEEN.entrySet()) {
                text.append(e.getValue()[0]).append('\t').append(e.getKey()).append('\n');
            }
        }
        try {
            Files.writeString(to, text, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException dropped) {
            // a tap: what it cannot write changes nothing of the run
        }
    }
}
