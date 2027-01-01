// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import com.legend.compiler.element.ModelContext;
import java.util.List;
import java.util.Map;

/**
 * Java classes from a model's classes and enumerations, for a person's own Java project: plain source that needs no
 * library unless an option asks for one's annotations. It reads the compiled model's types and names and computes no
 * value; derived properties and constraints, which the model computes, are named in comments and not written.
 */
public final class JavaClassGenerator {

    private JavaClassGenerator() {
    }

    /** A class the generator cannot write as asked, each reason naming the class and the property. */
    public static final class Refused extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        private final transient List<String> reasons;

        Refused(List<String> reasons) {
            super(reasons.size() + " not written:\n  " + String.join("\n  ", reasons));
            this.reasons = List.copyOf(reasons);
        }

        public List<String> reasons() {
            return reasons;
        }
    }

    /**
     * The source of every class and enumeration of {@code model} that {@code options} select, by each file's path
     * under an output folder ({@code risk/Trade.java}), in the paths' order. Nothing is answered where anything is
     * refused.
     */
    public static Map<String, String> generate(ModelContext model, JavaClassOptions options) {
        JavaModel read = JavaModel.read(model, options);
        if (!read.refusals().isEmpty()) {
            throw new Refused(List.copyOf(read.refusals()));
        }
        return new JavaWriter(read, options).write();
    }
}
