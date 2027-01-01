// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.model.KeyThread;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingDefinition;
import com.legend.model.Withheld;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase E's per-MAPPING ledger: what the synthesis of ONE mapping learns
 * and records on the way &mdash; poisons, mixed-kind unions, union key
 * threads, the nullable census &mdash; stamped onto the compiled
 * {@link MappingDefinition} as {@link MappingDefinition.NormalizationFacts}
 * when the mapping's normalization completes (T4.1 step 2). Before, these
 * were five write channels into the shared model index, copied across the
 * E&rarr;F gate; now the artifact carries them and nothing is copied.
 *
 * <p>Rides the {@link Pipeline} so the deep emission sites reach it
 * without a parameter sweep; the closure-local mapped fact
 * rides along (read-only).
 */
final class MappingLedger {

    /** {@link com.legend.model.PoisonKey} &rarr; the reason the binding is
     * withheld (loud at use). Written ONLY through {@link #poison}: every
     * reason is kept (a second reason for one key appends), never
     * first-wins or last-wins (audit 2026-09-15 P1-1: three policies on
     * one map masked real causes behind the generic multi-set text). */
    final Map<com.legend.model.PoisonKey, Withheld> poisons = new LinkedHashMap<>();

    /** Record {@code reason} against {@code key}; a prior reason is kept
     * and this one appended. */
    void poison(com.legend.model.PoisonKey key, String reason) {
        poison(key, new Withheld(reason, null));
    }

    /** As {@link #poison(com.legend.model.PoisonKey, String)}, with the feature {@code withheld} names; of two, the
     *  first. */
    void poison(com.legend.model.PoisonKey key, Withheld withheld) {
        poisons.merge(key, withheld, Withheld::and);
    }

    /** The classes {@link #withhold} was told of. */
    private final Set<String> withheld = new java.util.HashSet<>();

    /** {@code set}, the one its class is read through (its root or its only one), has no binding, for {@code why}. A
     *  union of mixed kinds by its own id is still a set: the resolver makes its rows of its members'. */
    void withhold(com.legend.model.ClassMapping set, Withheld why) {
        poison(new com.legend.model.PoisonKey.ForClass(set.className()), why);
        withheld.add(set.className());
        if (!mixedUnions.containsKey(set.className())) {
            poison(new com.legend.model.PoisonKey.ForSet(set.className(), ResolvedMapping.idOf(set)), why);
        }
    }

    /** class &rarr; member set ids of a MIXED-KIND Operation union. */
    final Map<String, List<String>> mixedUnions = new LinkedHashMap<>();
    /** class &rarr; the primary-key threads of an Operation union's row. */
    final Map<String, List<KeyThread>> unionKeyThreads = new LinkedHashMap<>();
    /** The classes MAPPED for this mapping (engine R1: a set in the queried
     * mapping's closure — own pre-passed record and the included mappings'
     * pre-passed records, implicit operation sets included). Never a
     * graph-wide fact: a class another mapping happens to map is not
     * navigable here. */
    private final Set<String> mappedInClosure;

    MappingLedger(Set<String> mappedInClosure) {
        this.mappedInClosure = mappedInClosure;
    }

    /** The classes with a set in this mapping's closure. */
    Set<String> mapped() {
        return mappedInClosure;
    }

    /** The mapped classes of {@code md}'s pre-passed closure. */
    static Set<String> mappedInClosure(ResolvedMapping md, Map<String, ResolvedMapping> resolved) {
        Set<String> out = new java.util.HashSet<>();
        for (com.legend.model.LegacyMappingDefinition m : UnionSynthesis.prePassedClosure(md, resolved)) {
            for (com.legend.model.ClassMapping cm : m.classMappings()) {
                out.add(cm.className());
            }
        }
        return java.util.Collections.unmodifiableSet(out);
    }

    /** The compiled mapping's facts: what this synthesis recorded, plus
     * the SURFACE facts Phase F reads off the artifact (T4.1 step 4b). */
    MappingDefinition.NormalizationFacts facts(LegacyMappingDefinition surface) {
        return new MappingDefinition.NormalizationFacts(
                poisons, withheld, mixedUnions, unionKeyThreads,
                MappingFacts.unionMembers(surface), MappingFacts.routedTargetClasses(surface));
    }
}
