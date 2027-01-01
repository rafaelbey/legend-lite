package com.legend.resolver;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.model.AssociationDefinition;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The associations between two sets, one at least mapped in Pure, that a query follows, each as an association between
 * the classes the objects of the two are read from. {@link #model} has them beside its own, so that a query over those
 * classes is planned as any other is.
 */
final class SourceLinks {

    /** {@code condition}: the mapping's own, of an object of the class the association starts from and one of the class
     *  it leads to. Those are the objects of the class's set {@code setId} of {@code mapping}, its root where null, read
     *  in {@code context}. */
    record Link(AssociationDefinition association, TypedLambda condition, String mapping,
            @com.legend.base.Nullable String setId, StoreResolver.Context context) {

        String property() {
            return association.property1().propertyName();
        }

        AssociationJoins.PredMaterial material() {
            return new AssociationJoins.PredMaterial(condition, false, true, setId);
        }
    }

    private final ModelContext own;
    private final ModelContext model;
    private final Map<List<Object>, Link> links = new LinkedHashMap<>();

    SourceLinks(ModelContext own) {
        this.own = own;
        this.model = own.withAssociations(this::find);
    }

    /** The model, the links beside its own associations. */
    ModelContext model() {
        return model;
    }

    boolean none() {
        return links.isEmpty();
    }

    /** The link {@code asked} for, made once: {@code property}, an end of {@code association}, from {@code owner} to
     *  {@code target}, under a name no property of {@code owner} has. */
    Link between(List<Object> asked, AssociationDefinition association, String property, String owner, String target,
            Supplier<TypedLambda> condition, String mapping, @com.legend.base.Nullable String setId,
            StoreResolver.Context context) {
        Link made = links.get(asked);
        if (made != null) {
            return made;
        }
        TypedLambda over = condition.get();
        String name = property;
        for (int n = 0; isTaken(owner, name); n++) {
            name = property + "_" + n;
        }
        Link link = new Link(association.between(property, name, owner, target), over, mapping, setId, context);
        links.put(asked, link);
        return link;
    }

    private boolean isTaken(String owner, String name) {
        return own.findProperty(owner, name).isPresent()
                || links.values().stream().anyMatch(l -> l.property().equals(name));
    }

    private Optional<AssociationDefinition> find(String classFqn, String property) {
        return links.values().stream().filter(l -> l.property().equals(property)
                && own.isSubtype(classFqn, l.association().property2().targetClassFqn()))
                .map(Link::association).findFirst();
    }

    /** The link {@code association} is; null where it is the model's own. */
    @com.legend.base.Nullable Link of(AssociationDefinition association) {
        return links.values().stream().filter(l -> l.association() == association).findFirst().orElse(null);
    }
}
