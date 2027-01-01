// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.BodyBuilder;
import com.legend.compiler.ModelBuilder;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import java.util.List;

/**
 * Audit-21a route guards for M2M (Pure) property bindings: the parsed
 * mappingLine heads are honored or poisoned by DESIGN — never dropped.
 */
final class M2mRouteGuards {

    /** The binding's storage key: the declared property's name, or for the synthetic milestoned sweep spelling
     *  ({@code <base>AllVersions} on a temporal class's end, which Pure generates) the base property's, which
     *  queries and fetch trees address. Null when the class declares neither. */
    static @com.legend.base.Nullable String declaredKey(ClassMapping.Pure.PropertyBinding pb,
            @com.legend.base.Nullable ClassDefinition tgt, java.util.function.Predicate<String> declared) {
        if (tgt == null || declared.test(pb.propertyName())) {
            return pb.propertyName();
        }
        if (pb.propertyName().endsWith(MilestoningFacts.EDGE_POINT)) {
            String base = pb.propertyName().substring(0,
                    pb.propertyName().length() - MilestoningFacts.EDGE_POINT.length());
            if (declared.test(base)) {
                return base;
            }
        }
        return null;
    }

    /** Why an M2M binding names no property of its class, null when it names one. */
    static @com.legend.base.Nullable String undeclaredBinding(ClassMapping.Pure.PropertyBinding pb,
            @com.legend.base.Nullable ClassDefinition tgt, ResolvedMapping md,
            java.util.function.Predicate<String> declared) {
        return tgt == null || declaredKey(pb, tgt, declared) != null ? null
                : MappingReferences.m2mUndeclaredBinding(pb.propertyName(), tgt.qualifiedName(), md.qualifiedName());
    }

    /** The id of the set an M2M line hands its value to: the one it writes, else {@code classFqn}'s default id, never
     *  the class's root's or its first set's. Where the mapping writes no set of that id, the value passes as written. */
    static String handedTo(ClassMapping.Pure.PropertyBinding pb, String classFqn) {
        return pb.targetSetId() != null ? pb.targetSetId() : com.legend.model.SetId.defaultFor(classFqn);
    }

    private M2mRouteGuards() {
    }

    /** An M2M line's {@code [source, target]} ids: the source is this very set (another is a model shape lite does not
     *  route), and an object's target is a set the mapping writes. */
    static void requireRoute(ClassMapping.Pure.PropertyBinding pb,
            ClassMapping.Pure pcm, @com.legend.base.Nullable ClassDefinition tgt,
            ResolvedMapping md, ModelBuilder model) {
        if (pb.sourceSetId() != null && !setIdMatches(pcm, pb.sourceSetId())) {
            throw new ModelException(LegendCompileException.Phase.NORMALIZE,
                    "M2M binding '" + pb.propertyName() + "[" + pb.sourceSetId()
                  + ", " + pb.targetSetId() + "]' names source set '"
                  + pb.sourceSetId() + "' but is declared inside set '"
                  + pcm.setId() + "'; mapping=" + md.qualifiedName());
        }
        if (pb.targetSetId() != null && !md.writes(pb.targetSetId())
                && MappingNormalizer.m2mTargetClass(pb, tgt, model) != null) {
            throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.MISSING_CLASS_MAPPING,
                    List.of(pb.targetSetId(), md.qualifiedName()), md.qualifiedName());
        }
    }

    /**
     * Whether {@code cm} answers to set id {@code id}. An unlabeled mapping's
     * engine-default id is the class FQN with '_' for '::' (short name
     * accepted too — includes-era corpora spell it either way).
     */
    private static boolean setIdMatches(ClassMapping cm, @com.legend.base.Nullable String id) {
        if (id == null) {
            return false;
        }
        if (cm.setId() != null) {
            return cm.setId().equals(id);
        }
        String fqn = cm.className();
        // audit 23: EXACT engine-default id only (FQN with '_' for '::');
        // the short-class-name acceptance let two same-named classes in
        // different packages match each other's routes
        return com.legend.model.SetId.isDefault(id, fqn);
    }

    /** Mapping-LOCAL property field (+prodId: String[1]: expr — engine
     * local-property semantics; the XStore assoc-key idiom): typed by its
     * own value as a local binding, composed as an extra
     * binding column. One of a declared property's name is a gap of lite's: the binding table is keyed by name and
     * cannot hold both, so the name is refused, whichever of the two is read. */
    static BodyBuilder.Field localField(BodyBuilder b,
            com.legend.model.ClassMapping.Pure.PropertyBinding pb,
            com.legend.model.@com.legend.base.Nullable ClassDefinition tgt,
            ResolvedMapping md, boolean collides, com.legend.compiler.spec.typed.TypedSpec row) {
        if (tgt != null && collides) {
            return b.refused(pb.propertyName(), false, new com.legend.error.UnsupportedMappingException(
                    "M2M local mapping property '+" + pb.propertyName()
                  + "' collides with a declared property of '"
                  + tgt.qualifiedName() + "' — locals are distinct (engine)"
                  + " and the shared binding table cannot hold both;"
                  + " mapping=" + md.qualifiedName()));
        }
        return b.fieldAsWritten(pb.propertyName(), true, null, pb.expression(), row);
    }
}
