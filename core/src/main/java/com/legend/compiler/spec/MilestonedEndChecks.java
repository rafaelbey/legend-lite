package com.legend.compiler.spec;

import com.legend.compiler.ModelBuilder;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.AssociationDefinition;

import java.util.List;

/**
 * legend-engine's refusal of a milestoned association end read with no date where the association has no other
 * milestoned end (MilestoningDatePropagationHelper.getMilestonedPropertyOwningType at the pin: the date it would
 * propagate is found through the association's other milestoned end, and with none it raises, whatever the read's
 * context). legend-engine's own rule, read by the type-checker's compile check over typed bodies (an M2M property's
 * expression, a function's body) on its edition and lite's; lite's own reading of such an end in a query, by its
 * resolver's date propagation, is unchanged.
 */
final class MilestonedEndChecks {

    private final SpecCompiler specs;
    /** The model, or null where it has no class with a milestoning stereotype: no class is milestoned then (one is
     *  through its own stereotype or an ancestor's), and no read is the rule's, so no body is walked for it. */
    private final @com.legend.base.Nullable ModelBuilder model;
    /** Of each class a read here reached, whether it is milestoned: asked once a compile check, not once a read
     *  ({@link com.legend.compiler.element.Temporal#strategyOf} climbs the class's hierarchy). */
    private final java.util.Map<String, Boolean> milestoned = new java.util.HashMap<>();

    /** The rule as one compile check reads it, over {@code specs}' model. */
    MilestonedEndChecks(SpecCompiler specs) {
        this.specs = specs;
        ModelBuilder index = specs.ctx().index().orElse(null);
        this.model = index != null && index.classes().anyMatch(cd -> cd.stereotypes().stream().anyMatch(st ->
                com.legend.compiler.element.MilestoningStrategy.ofStereotypeOrNull(st.profileName(),
                        st.stereotypeName()) != null)) ? index : null;
    }

    /** Refuse the first read in {@code body} the rule refuses. */
    void check(List<TypedSpec> body) {
        if (model == null) {
            return;
        }
        for (TypedSpec spec : body) {
            walk(spec, model);
        }
    }

    /** Whether {@code spec} is a read the rule may be of, by its types alone: a class read through a property of a
     *  class. */
    static boolean reads(TypedSpec spec) {
        return spec instanceof TypedPropertyAccess access
                && access.source().info().type() instanceof Type.ClassType
                && access.info().type() instanceof Type.ClassType;
    }

    private void walk(TypedSpec spec, ModelBuilder model) {
        if (spec instanceof TypedPropertyAccess access
                && access.source().info().type() instanceof Type.ClassType owner
                && access.info().type() instanceof Type.ClassType target
                && milestoned(target.fqn())) {
            AssociationDefinition association = model.findAssociationOf(owner.fqn(), access.property()).orElse(null);
            if (association != null && !otherEndMilestoned(association, access.property())) {
                throw new ModelException(LegendCompileException.Phase.TYPE, CompileKind.MILESTONED_END_NO_DATE,
                        List.of(access.property()));
            }
        }
        for (TypedSpec child : spec.children()) {
            walk(child, model);
        }
    }

    private boolean milestoned(String classFqn) {
        return milestoned.computeIfAbsent(classFqn,
                fqn -> com.legend.compiler.element.Temporal.strategyOf(specs.ctx(), fqn) != null);
    }

    /** Whether {@code association} has a milestoned end other than {@code property}. */
    private boolean otherEndMilestoned(AssociationDefinition association, String property) {
        for (AssociationDefinition.AssociationEndDefinition end : List.of(association.property1(),
                association.property2())) {
            if (!end.propertyName().equals(property)
                    && end.targetClass() instanceof com.legend.protocol.TypeExpression.NameRef nr
                    && milestoned(nr.name())) {
                return true;
            }
        }
        return false;
    }
}
