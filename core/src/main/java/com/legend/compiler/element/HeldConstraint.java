// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.element;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A constraint an object must hold, and the class that declares it: its own, or one above it. */
public record HeldConstraint(TypedConstraint constraint, String definer) {

    /** The constraints an object of {@code classFqn} must hold: those of the classes above it, then its own. */
    public static List<HeldConstraint> of(String classFqn, ModelContext model) {
        List<HeldConstraint> above = new ArrayList<>();
        List<HeldConstraint> own = new ArrayList<>();
        ArrayDeque<String> work = new ArrayDeque<>(List.of(classFqn));
        Set<String> seen = new HashSet<>();
        while (!work.isEmpty()) {
            String fqn = work.poll();
            TypedClass c = seen.add(fqn) ? model.findClass(fqn).orElse(null) : null;
            if (c != null) {
                c.constraints().forEach(k -> (fqn.equals(classFqn) ? own : above).add(new HeldConstraint(k, fqn)));
                work.addAll(c.superClassFqns());
            }
        }
        above.addAll(own);
        return above;
    }
}
