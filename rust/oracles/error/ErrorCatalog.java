// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.error.CompileKind;
import com.legend.error.ErrorCode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * THE ONE ERROR CATALOG'S COMPILE KINDS, AS JAVA HOLDS THEM (the Rust port's merge of main at 8d6bc27c5, 2026-11-30;
 * the owner's ruling 48: "lite-error gains ErrorRecord, ErrorCode and CompileKind ... each kind's code, operands and
 * sentence byte for byte"): every {@code com.legend.error.CompileKind}, in declaration order, for rust/lite-error's
 * differential ({@code tests/catalog_differential.rs}). The differentials of D, E and F reach the kinds their texts
 * raise; this file holds every kind, those no question reaches too. One line per kind:
 * <pre>
 *   name TAB qualified TAB COMPILING|RUNNING TAB arity TAB template TAB sample
 * </pre>
 * {@code qualified} is {@code ErrorCode.qualified()} (and {@code ErrorCode.named} answers the kind for it); the
 * template is the kind's sentence over the operands {@code %1$s .. %n$s} themselves (n its arity), which
 * {@code String.format} hands back as declared; the sample is the sentence over {@code <1> .. <n>} and one operand
 * more (a fact the sentence does not print). Both texts JSON strings. A first line {@code # N kinds}.
 *
 * <pre>
 *   java -cp <core's jars of //core:error> rust/oracles/error/ErrorCatalog.java rust/oracles/error/catalog.tsv
 * </pre>
 */
public final class ErrorCatalog {

    private ErrorCatalog() {
    }

    public static void main(String[] args) throws IOException {
        List<String> lines = new ArrayList<>();
        CompileKind[] kinds = CompileKind.values();
        lines.add("# " + kinds.length + " kinds");
        for (CompileKind k : kinds) {
            if (ErrorCode.named(k.qualified()) != k) {
                throw new IllegalStateException("ErrorCode.named does not answer " + k);
            }
            List<String> self = new ArrayList<>();
            List<String> sample = new ArrayList<>();
            for (int i = 1; i <= k.arity(); i++) {
                self.add("%" + i + "$s");
                sample.add("<" + i + ">");
            }
            sample.add("<unread>");
            lines.add(k.name() + "\t" + k.qualified() + "\t" + (k.atRun() ? "RUNNING" : "COMPILING") + "\t" + k.arity()
                    + "\t" + json(k.sentence(self)) + "\t" + json(k.sentence(sample)));
        }
        Files.write(Path.of(args[0]), lines, StandardCharsets.UTF_8);
        System.out.println("[error-catalog] " + kinds.length + " kinds");
    }

    /** A JSON string: quote, backslash and the controls escaped (the controls as their short escape or a u-escape). */
    private static String json(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || Character.isSurrogate(c)) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
