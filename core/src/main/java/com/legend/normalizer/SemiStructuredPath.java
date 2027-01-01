// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;


import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.BodyBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The path of an {@code extractFromSemiStructured}, as legend-engine reads it
 * ({@code parseSemiStructuredPathNavigation}, {@code dbExtension.pure}): a member's name, {@code .name},
 * {@code ["any name"]} and {@code [0]}, in any order.
 */
final class SemiStructuredPath {

    private static final Pattern STEP = Pattern.compile(
            "\\G(?:(?:^(?=[^.\\[])|\\.)(?<name>[^.\\[]*)|\\[\"(?<quoted>.*?)\"]|\\[(?<element>[0-9]{1,18})])",
            Pattern.DOTALL);

    private SemiStructuredPath() {
    }

    /** {@code document}'s value at {@code path}, as Pure's {@code get}s. */
    static TypedSpec read(BodyBuilder b, TypedSpec document, String path) {
        TypedSpec value = document;
        for (TypedSpec step : steps(b, path)) {
            value = b.call("get", value, step);
        }
        return value;
    }

    /** The keys {@code path} steps through, in order: a String each member, an Integer each element. */
    private static List<TypedSpec> steps(BodyBuilder b, String path) {
        List<TypedSpec> steps = new ArrayList<>();
        Matcher step = STEP.matcher(path);
        int read = 0;
        while (read < path.length()) {
            if (!step.find()) {
                throw RelOpTranslator.gap("the path '" + path + "' of an extractFromSemiStructured cannot be read at '"
                        + path.substring(read) + "'");
            }
            String element = step.group("element");
            String name = step.group("name");
            steps.add(element != null ? b.whole(Long.parseLong(element))
                    : b.text(name != null ? name : step.group("quoted")));
            read = step.end();
        }
        return steps;
    }
}
