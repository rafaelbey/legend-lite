// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.NameResolver;
import com.legend.compiler.NameUniverse;
import com.legend.model.ImportScope;
import com.legend.model.PackageableElement;
import com.legend.model.ParsedModel;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * THE NAMES A BODY THIS PHASE WRITES IS WRITTEN WITH. A mapping's realizing function and a view's relation are born
 * resolved: a platform call carries its names from where it is built, and a type its full name
 * ({@code compiler.spec.Calls}). One call cannot know its names there: a function that a mapping's or a view's
 * relational text calls and the registry of database functions does not declare is a Pure function named in its
 * owner's section, so the owner's imports decide it, as they decide the owner's parsed text
 * ({@link NameResolver#writtenCallNames}). This is those imports, and the universe they are read over.
 *
 * <p>One per normalization: a mapping expanded when first needed (MappingExpansion) writes through the same universe
 * as the views phase E lifts at once. The universe is the platform's names and the model's elements', built once, when
 * the first such call is written (most models write none). The names of the functions an expansion writes are not in
 * it, and need not be: every name of theirs holds the reserved {@code $}, so no bare name resolves to one.
 */
final class SynthesizedNames {

    /** The parts of the parsed model it reads: each element's import scope, and the elements, whose names make the
     *  universe. Not the parsed model itself, whose source text a held model would keep alive for as long as a
     *  mapping's expansion waits. */
    private final Map<String, ImportScope> elementImports;
    private final List<PackageableElement> elements;
    private @com.legend.base.Nullable NameUniverse universe;

    SynthesizedNames(ParsedModel parsed) {
        this.elementImports = parsed.elementImports();
        this.elements = parsed.elements();
    }

    /** The section {@code ownerFqn}'s own text is written in (a mapping's, or a view's database's). */
    Section of(String ownerFqn) {
        return new Section(this, elementImports.getOrDefault(ownerFqn, NONE));
    }

    /** One owner's section: what a name its text spells means. */
    record Section(SynthesizedNames names, ImportScope imports) {

        /** The names of a call the owner's text spells {@code name} with {@code arity} arguments. */
        NameResolver.CallNames call(String name, int arity) {
            return NameResolver.writtenCallNames(name, arity, imports, names.universe());
        }
    }

    private NameUniverse universe() {
        NameUniverse u = universe;
        if (u == null) {
            Set<String> names = new HashSet<>();
            // which of them are functions (NameUniverse.isFunction)
            Set<String> functions = new HashSet<>();
            for (PackageableElement e : elements) {
                names.add(e.qualifiedName());
                if (e instanceof com.legend.model.Function) {
                    functions.add(e.qualifiedName());
                }
            }
            u = NameUniverse.union(NameResolver.platformUniverse(),
                    NameUniverse.indexed(Collections.unmodifiableSet(names), Collections.unmodifiableSet(functions)));
            universe = u;
        }
        return u;
    }

    private static final ImportScope NONE = new ImportScope.Builder().build();
}
