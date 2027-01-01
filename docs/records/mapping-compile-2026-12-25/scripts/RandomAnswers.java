// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.Compiler;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * {@code RandomAnswers <models> <answers>}: what a build answers of each model of a file {@code random-models.py} wrote:
 * its failures at every edition, what its mappings say and its functions typed, the SQL of its queries.
 */
public final class RandomAnswers {
    public static void main(String[] a) throws Exception {
        String[] models = Files.readString(Path.of(a[0])).split("(?m)^=== ");
        int from = a.length > 2 ? Integer.parseInt(a[2]) : 0, of = a.length > 3 ? Integer.parseInt(a[3]) : 1;
        Thread t = new Thread(null, () -> {
            try (PrintStream to = new PrintStream(Files.newOutputStream(Path.of(a[1])), false, StandardCharsets.UTF_8)) {
                for (int i = from; i < models.length; i += of) {
                    if (!models[i].isBlank()) {
                        one(models[i], to);
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }, "w", 128L << 20);
        t.start();
        t.join();
        System.exit(0);
    }

    private static void one(String part, PrintStream to) {
        int nl = part.indexOf('\n');
        List<String> queries = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (String line : part.substring(nl + 1).split("\n")) {
            if (line.startsWith("#Q ")) {
                queries.add(line.substring(3));
            } else {
                text.append(line).append('\n');
            }
        }
        to.println("== " + part.substring(0, nl).strip());
        String model = text.toString();
        try {
            Fingerprint.answer(model, to);
            List<String> mappings = new ArrayList<>();
            for (String m : List.of("r::M0", "r::M1", "r::M")) {
                if (model.contains("Mapping " + m + "\n")) {
                    mappings.add(m);
                }
            }
            Fingerprint.functions(model, "r::", mappings, to);
        } catch (Throwable e) {
            to.println("  THREW " + Fingerprint.said(e) + at(e));
        }
        com.legend.compiler.element.ModelContext ctx = null;
        try {
            ctx = Compiler.compileModel(model);
        } catch (Throwable e) {
            return;
        }
        for (String q : queries) {
            String got;
            try {
                var plan = Compiler.query(ctx, q).executionPlan("r::RT");
                String sql = String.valueOf(((com.legend.executionplan.ExecutionPlan.TdsResult) plan.root()).sql());
                int end = sql.indexOf(", slots=");
                got = end < 0 ? sql : sql.substring(0, end);
            } catch (Throwable e) {
                got = Fingerprint.said(e) + (e instanceof NullPointerException || e instanceof IllegalStateException ? at(e) : "");
            }
            to.println("  Q " + q + "\t" + got.replace('\n', ' '));
        }
    }

    private static String at(Throwable e) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < Math.min(4, e.getStackTrace().length); i++) {
            s.append(" <- ").append(e.getStackTrace()[i].getClassName().replaceAll(".*\\.", "")).append('.').append(e.getStackTrace()[i].getMethodName());
        }
        return s.toString();
    }
}
