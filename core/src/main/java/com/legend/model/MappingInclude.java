package com.legend.model;

import java.util.List;
import java.util.Objects;

/**
 * A mapping {@code include} clause &mdash; a structural concept shared by both
 * the legacy ({@link LegacyMappingDefinition}) and canonical
 * ({@link MappingDefinition}) mapping forms (it survives the legacy&rarr;canonical
 * rewrite unchanged), so it lives as one top-level record rather than a nested
 * copy on each.
 *
 * <pre>
 *   include other::BaseMapping
 *   include other::BaseMapping [oldStore -&gt; newStore, oldStore2 -&gt; newStore2]
 *   include dataspace other::Space
 * </pre>
 *
 * @param mappingPath     fully-qualified path of the included mapping; of an include that names a data space, the
 *                        data space's path as written
 * @param substitutions   store substitutions applied during inclusion;
 *                        empty list when none were written
 * @param namesDataSpace  whether the include names a data space ({@code include dataspace}), which includes the
 *                        mapping of the data space's default execution context (legend-engine's
 *                        DataSpaceIncludedMappingHandler). Only a parsed model holds one:
 *                        {@code compiler.DataSpaceIncludes} replaces each by an include of that mapping before the
 *                        model is indexed, and the index refuses one left
 */
public record MappingInclude(String mappingPath, List<StoreSubstitution> substitutions, boolean namesDataSpace) {
    public MappingInclude {
        Objects.requireNonNull(mappingPath, "Mapping path cannot be null");
        substitutions = substitutions == null ? List.of() : List.copyOf(substitutions);
        if (namesDataSpace && !substitutions.isEmpty()) {
            // the grammar writes none: `include dataspace x::Space` takes no bracket list
            throw new IllegalArgumentException("an include of a data space takes no store substitutions");
        }
    }

    /** An include of a mapping. */
    public MappingInclude(String mappingPath, List<StoreSubstitution> substitutions) {
        this(mappingPath, substitutions, false);
    }

    /** {@code include dataspace dataSpacePath}, its path as written. */
    public static MappingInclude ofDataSpace(String dataSpacePath) {
        return new MappingInclude(dataSpacePath, List.of(), true);
    }

    /** A single {@code oldStore -> newStore} pair inside an include's bracket list. */
    public record StoreSubstitution(String originalStore, String replacementStore) {
        public StoreSubstitution {
            Objects.requireNonNull(originalStore, "Original store cannot be null");
            Objects.requireNonNull(replacementStore, "Replacement store cannot be null");
        }
    }
}
