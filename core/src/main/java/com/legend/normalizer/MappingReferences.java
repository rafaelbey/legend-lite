// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.ModelBuilder;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.AssociationDefinition;
import com.legend.model.AssociationMapping;
import com.legend.model.AssociationPropertyMapping;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.FilterMapping;
import com.legend.model.JoinChainElement;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.PropertyMapping;
import com.legend.model.RelationalOperation;
import com.legend.protocol.TypeExpression;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * THE RECORD'S REFERENCE AND STRUCTURE CHECKS (the normalizer on demand, step 1:
 * {@code docs/designs/2026-12-16-normalizer-on-demand.md}; the census,
 * {@code docs/records/normalizer-on-demand-2026-12-16/ERRORS.md}).
 *
 * <p>Two kinds of check. A NAME is checked where the census found the expansion looking it up (a join, every join of
 * an association mapping's lines, a filter, an enumeration mapping, a class, a set id, a table, a column, the columns
 * of {@code ~groupBy} and {@code ~primaryKey} and a navigation's terminal among them), and where only typing the
 * class function found it (a written {@code ~mainTable}'s database and relation: 2026-12-17; the compile route types
 * no relational set since the design's amendment of 2026-12-18): legend-engine's compiler binds every one. An M2M
 * set's {@code ~src} is a type in the user's code, resolved by the typer as {@code $src}'s type, platform types
 * included (the first audit of PR #332, M1): the compile route types that code. A SHAPE is checked where the expansion
 * would meet it, stopping where the expansion stops at a gap of lite's ({@code UnsupportedMappingException}) first. A
 * join that names one table and no {@code {target}}, none, or more than two is the database's error, refused when the
 * database is checked
 * (phase F, {@code ModelIntegrity}, in legend-engine's words); in a mapping,
 * {@link MappingNormalizer#determineTargetTable}'s landing with no table but the source is a gap of lite's view
 * resolution, so the record's landing stops there and the database's check answers (the second audit of PR #323,
 * M1(a) and M3, 2026-12-17). A relational set with no main table to name or infer, where neither legend-engine nor
 * legend-pure finds one, is refused here in legend-pure's words.
 */
final class MappingReferences {

    private MappingReferences() {
    }

    /** The record's refusal: the site's words, the site's phase. */
    static ModelException refused(String message) {
        return new ModelException(LegendCompileException.Phase.NORMALIZE, message);
    }

    /** The record the expansion reads ({@code MappingNormalizer.normalizeMapping}'s first step): the multi-hop and
     *  routed association ends injected as class-typed join property mappings, included sets hoisted with them. */
    static ResolvedMapping expansionView(ResolvedMapping r, ModelBuilder model) {
        return r.withMapping(AssociationSynthesis.injectMultiHopAssociationPMs(r, model));
    }

    // ====================================================================
    // The record's refusals: one spelling each
    // ====================================================================

    static String joinNotFound(String join, String db, @com.legend.base.Nullable String property, String mapping) {
        return "Join '" + join + "' not found in db '" + db + "'; PM='" + property + "', mapping=" + mapping;
    }

    static String filterNotFound(String filter, @com.legend.base.Nullable String db, String className,
            String mapping) {
        return "~filter '" + filter + "' not found in db '" + db + "'; class=" + className + ", mapping=" + mapping;
    }

    static String innerMainTableNotFound(String table, String db, String className, String mapping) {
        return "main table '" + table + "' not found in db '" + db + "' for the (INNER) mapping ~filter of class '"
                + className + "', mapping=" + mapping;
    }

    static String embeddedUnknownOwner(String property, String owner, String mapping) {
        return "Embedded PM '" + property + "' on '" + owner + "' but owner class unknown; mapping=" + mapping;
    }

    static String embeddedNonClass(String property, String owner, String mapping) {
        return "Embedded PM '" + property + "' on '" + owner + "' has non-class property type; mapping=" + mapping;
    }

    // legend-pure's shape rules for a relational set's property mappings (RelationalInstanceSetImplementationValidator),
    // in lite's words. Until 2026-12-18 typing the set's function on the compile route found the first four (as a
    // value of another type than its property's); the last two lite compiled

    static String dataTypeMappedToJoin(String property, String owner, String mapping) {
        return "property '" + property + "' of '" + owner + "' returns a data type, but it is mapped to a join;"
                + " mapping=" + mapping;
    }

    static String classNotMappedToJoin(String property, String owner, String type, String mapping) {
        return "property '" + property + "' of '" + owner + "' is of the class '" + type
                + "', not a data type, but its mapping is not a join; mapping=" + mapping;
    }

    static String classMappedToJoinAndValue(String property, String owner, String type, String mapping) {
        return "property '" + property + "' of '" + owner + "' is of the class '" + type
                + "', not a data type, but it is mapped to a column or a function after its join; mapping=" + mapping;
    }

    static String enumPropertyNotEnumMapped(String property, String owner, String mapping) {
        return "Missing an EnumerationMapping for the enum property '" + property + "' of '" + owner
                + "': an enumeration property needs one to read its values from the store; mapping=" + mapping;
    }

    static String propertyMappedTwice(String property, String owner, @com.legend.base.Nullable String embeddedIn,
            String mapping) {
        return "Duplicate mappings found for the property '" + property + "'"
                + (embeddedIn == null ? "" : " in the embedded mapping for '" + embeddedIn + "'")
                + " in the mapping for class " + owner + ": the property should have one mapping; mapping=" + mapping;
    }

    static String joinNotFromTable(String join, String table, @com.legend.base.Nullable String property,
            String mapping) {
        // a chain in a filter, a function or a ~groupBy key is no property mapping's
        return "Mapping error: the join '" + join + "' does not join the table '" + table
                + "', which its chain has reached; " + (property == null ? "" : "PM='" + property + "', ")
                + "mapping=" + mapping;
    }

    static String inlineUnknownSet(String property, String setId, String mapping) {
        return "InlineEmbedded PM '" + property + "' references unknown setId '" + setId + "' in mapping=" + mapping;
    }

    static String inlineAmbiguousSet(String property, String setId, int matches, List<String> classes,
            String mapping) {
        return "InlineEmbedded PM '" + property + "' references setId '" + setId + "', which " + matches
                + " class mappings of the include closure declare (" + classes
                + "); the engine requires exactly one match. Mapping=" + mapping;
    }

    static String inlineNotSubtype(String property, String setId, String className, String declared,
            String mapping) {
        return "InlineEmbedded PM '" + property + "' references set '" + setId + "' of class '" + className
                + "', which is not '" + declared + "' or a subclass of it; mapping=" + mapping;
    }

    static String inlineCycle(String setId, String property, String owner, Set<String> chain, String mapping) {
        return "Cycle materializing Inline embedded set '" + setId + "' via '" + property + "' on '" + owner
                + "': the splice chain " + chain + " returns to it; mapping=" + mapping;
    }

    static String otherwiseUnknownOwner(String property, String owner, String mapping) {
        return "OtherwiseEmbedded PM '" + property + "': unknown owner class '" + owner + "'; mapping=" + mapping;
    }

    static String otherwiseNonClass(String property, String mapping) {
        return "OtherwiseEmbedded PM '" + property + "' has non-class property type; mapping=" + mapping;
    }

    static String relationInlineNotARelationSet(String property, String setId, String mapping) {
        return "inline-embedded property '" + property + "' names set '" + setId
                + "' which is not a Relation set of mapping " + mapping;
    }

    static String relationEmbeddedUnknownOwner(String property, String owner) {
        return "Relation mapping embedded property '" + property + "': unknown owner class '" + owner + "'";
    }

    static String relationEmbeddedNonClass(String property, String owner) {
        return "Relation mapping embedded property '" + property + "' of '" + owner
                + "' has non-class type — cannot embed";
    }

    static String m2mUndeclaredBinding(String property, String owner, String mapping) {
        return "M2M PropertyBinding '" + property + "' is not declared on class '" + owner + "'; mapping=" + mapping;
    }

    static String unionMemberUnrelated(String setId, String memberClass, String unionClass, String mapping) {
        return "Operation union member set '" + setId + "' maps '" + memberClass + "', which is not '" + unionClass
                + "' or a subclass; mapping=" + mapping;
    }

    static String targetOutsideJoin(String column) {
        return "TargetColumnRef {target}." + column + " outside a join condition context";
    }

    static String associationNoPropertyMappings(String association, String mapping) {
        return "AssociationMapping for '" + association + "' has no property mappings; mapping=" + mapping;
    }

    static String associationAnchorJoinNotFound(String join, String db, String mapping) {
        return "AssociationMapping join '" + join + "' not found in db '" + db + "'; mapping=" + mapping;
    }

    static String associationJoinNotFound(String join, String db, String association, String mapping) {
        return "AssociationMapping join '" + join + "' not found in db '" + db + "'; association='" + association
                + "', mapping=" + mapping;
    }

    static String xstoreNoLines(String association, String mapping) {
        return "XStore mapping for '" + association + "' has no property lines; mapping=" + mapping;
    }

    static String xstoreLineMatchesNeitherEnd(String line, String association, String mapping) {
        return "XStore line '" + line + "' matches neither end of association '" + association + "'; mapping="
                + mapping;
    }

    // ====================================================================
    // A set, as the expansion synthesizes it (MappingNormalizer.synthesizeClassMapping)
    // ====================================================================

    /**
     * LEGEND-PURE'S STRUCTURE RULES for a run of a relational set's lines, each line's shape against its property's
     * kind, as legend-pure's validator checks a set
     * ({@code RelationalInstanceSetImplementationValidator.validatePropertyMappings}, in its order): a property
     * mapped twice ({@link #once}); an enumeration property with no enumeration mapping; an embedded mapping on a
     * property that is not of a class; a data type mapped to a bare join; a class mapped to anything but a join, or
     * to a join and a value after it. They are no part of the model's build: legend-engine raises the class and
     * data-type shapes as warnings and compiles a property mapped twice, so the record answers them only where it
     * is asked ({@code MappingExpansion.structure}), and who asks is the type-checker's to say. The embedded rule
     * alone is both upstreams', and the build's ({@link #embedded}). A local property declares its own type and has
     * no rule; a property the class lacks is refused by its name, elsewhere; a property declared {@code Any} or of
     * the enumeration metaclass is no class a mapping maps; a value read through a Binding
     * ({@link PropertyMapping#binding()}, legend-engine's alone) is its property's instance, so a class needs no
     * join there. {@code declared}: what {@code owner} declares of the lines; {@code within}: the set or embedded
     * mapping they are the lines of; {@code embeddedIn}: the property whose embedded mapping they are, or null for
     * the set's own.
     */
    static void shapes(Declared declared, String owner, Within within,
            @com.legend.base.Nullable String embeddedIn, String mapping, ModelBuilder model) {
        Map<String, PropertyMapping> seen = new java.util.HashMap<>();
        List<PropertyMapping> pms = declared.lines();
        for (int i = 0; i < pms.size(); i++) {
            PropertyMapping pm = pms.get(i);
            if (!(pm instanceof PropertyMapping.LocalProperty)
                    && declared.type(i) instanceof TypeExpression.NameRef type) {
                shape(pm, type, declared.held(i), declared.block(i), owner, within, embeddedIn, mapping, model,
                        seen);
            }
        }
    }

    /** The class a run of lines maps, or null where the model has none of the name (refused by that name,
     *  elsewhere). */
    static @com.legend.base.Nullable ClassDefinition linesClass(String owner, ModelBuilder model) {
        return MissProbe.knownMiss(model.knowledge().hierarchyClass(owner));
    }

    /**
     * THE BUILD'S RULE of a line read through a Binding ({@link PropertyMapping#binding()}): legend-engine's
     * (HelperRelationalBuilder.buildSemiStructuredPropertyMapping at the pin), and legend-pure has no binding
     * transformer, so every edition holds it: the line's property is of a class, and the binding's model unit holds
     * that class ({@link ModelBuilder#bindingClasses}). A binding the model lacks is refused by its name, elsewhere.
     */
    static void binding(PropertyMapping pm, TypeExpression.NameRef type, String mapping, ModelBuilder model) {
        binding(pm.propertyName(), pm.binding(), type, mapping, model);
    }

    /** {@link #binding(PropertyMapping, TypeExpression.NameRef, String, ModelBuilder)} of a line of {@code property}
     *  read through {@code binding}, or none: a relational line's and a relation function set's alike
     *  (legend-engine's PropertyMappingBuilder holds the same rule of a relation function's line). */
    static void binding(String property, @com.legend.base.Nullable String binding, TypeExpression.NameRef type,
            String mapping, ModelBuilder model) {
        if (binding == null) {
            return;
        }
        if (!model.hasElement(binding)) {
            // legend-engine resolves the element first (context.resolvePackageableElement)
            throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.MISSING,
                    List.of("the packageable element", binding), mapping);
        }
        if (!model.isBinding(binding)) {
            // an element of another kind: legend-engine fails on both lines, a relational line's in these words
            // (HelperExternalFormat.getBinding), a relation function's casting it to a Binding with none (PR #407's
            // second audit, S-a: lite left the line as it is, so a query of the property was refused, "not mapped")
            throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.MISSING,
                    List.of("(external format) Binding", binding), mapping);
        }
        if (model.findClass(type.name()).isEmpty()) {
            throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.BINDING_TRANSFORMER_NOT_CLASS,
                    List.of(property, com.legend.protocol.Protocol.splitFqn(type.name())[1]), mapping);
        }
        if (!model.bindingClasses(binding).contains(type.name())) {
            throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.BINDING_TRANSFORMER_MODEL_UNIT,
                    List.of(type.name(), binding), mapping);
        }
    }

    /**
     * THE BUILD'S RULES of an embedded mapping, which both upstream compilers hold: an embedded mapping, or one
     * otherwise a join, is on a property of a class, itself and each one inside it; and every line inside it names
     * a property that class declares or inherits, or the edge point of one whose class is milestoned
     * ({@link #missingProperty}, {@link #edgePoint}). Every other shape rule is legend-pure's alone
     * ({@link #shapes}).
     */
    static void embedded(PropertyMapping pm, Held held, String owner, String mapping,
            ModelBuilder model, @com.legend.base.Nullable Declared block) {
        List<PropertyMapping> inside;
        if (pm instanceof PropertyMapping.Embedded emb) {
            inside = emb.propertyMappings();
        } else if (pm instanceof PropertyMapping.OtherwiseEmbedded oe) {
            inside = oe.embedded();
        } else {
            return;
        }
        if (!held.mappable()) {
            throw refused(pm instanceof PropertyMapping.Embedded
                    ? embeddedNonClass(pm.propertyName(), owner, mapping)
                    : otherwiseNonClass(pm.propertyName(), mapping));
        }
        // every line inside names a property the embedded class declares or inherits (legend-engine's "Can't find
        // property 'x' in [Person, Any]"); until 2026-12-19 the line compiled on the upstream editions, and lite's
        // own refused it where it typed the set (legend-engine's own compile tests, testFaultyRelationalMapping)
        if (block != null) {
            for (int i = 0; i < inside.size(); i++) {
                PropertyMapping line = inside.get(i);
                if (!(line instanceof PropertyMapping.LocalProperty) && block.type(i) == null
                        && !edgePoint(line.propertyName(), block.owner(), model)) {
                    throw missingProperty(line.propertyName(), block.owner(), mapping, model);
                }
            }
            embeddedEach(block, mapping, model);
        }
    }

    /** {@link #embedded} of each of a run of lines: {@code declared}, what their class declares of them. */
    static void embeddedEach(Declared declared, String mapping, ModelBuilder model) {
        List<PropertyMapping> pms = declared.lines();
        for (int i = 0; i < pms.size(); i++) {
            PropertyMapping pm = pms.get(i);
            if ((pm instanceof PropertyMapping.Embedded || pm instanceof PropertyMapping.OtherwiseEmbedded)
                    && declared.type(i) instanceof TypeExpression.NameRef) {
                embedded(pm, declared.held(i), declared.owner().qualifiedName(), mapping, model, declared.block(i));
            }
        }
    }

    /**
     * THE BUILD'S RULE of a line's join chain, which legend-engine holds when it compiles the set and legend-pure's
     * grammar holds by reading no join type there: a property's FIRST join is written with no join type
     * ({@code employees: (INNER) @Firm_Person}). The chain of a join, of a column or expression reached through
     * joins, of each join a function call's arguments navigate (never one inside another navigation's own
     * expression), of an otherwise mapping's join, and of each line inside an embedded mapping, as
     * {@code HelperRelationalBuilder.collectJoinTreeNodesFromPropertyMapping} walks them. Let through until
     * 2026-12-19 (legend-engine's own compile tests, testInnerJoinReferenceInRelationalMapping).
     */
    static void firstJoinUntyped(PropertyMapping pm, String mapping) {
        switch (pm) {
            case PropertyMapping.Join j -> firstJoinUntyped(j.joins(), pm.propertyName(), mapping);
            case PropertyMapping.JoinTerminalColumn j -> firstJoinUntyped(j.joins(), pm.propertyName(), mapping);
            case PropertyMapping.Expression e -> firstJoinUntyped(e.expression(), pm.propertyName(), mapping);
            case PropertyMapping.EnumeratedExpression e -> firstJoinUntyped(e.expression(), pm.propertyName(), mapping);
            case PropertyMapping.Embedded e -> e.propertyMappings().forEach(in -> firstJoinUntyped(in, mapping));
            case PropertyMapping.OtherwiseEmbedded o -> {
                o.embedded().forEach(in -> firstJoinUntyped(in, mapping));
                firstJoinUntyped(o.fallback(), mapping);
            }
            case PropertyMapping.LocalProperty l -> firstJoinUntyped(l.body(), mapping);
            case PropertyMapping.Column ignored -> { }
            case PropertyMapping.EnumeratedColumn ignored -> { }
            case PropertyMapping.InlineEmbedded ignored -> { }
        }
    }

    private static void firstJoinUntyped(RelationalOperation op, String property, String mapping) {
        if (op instanceof RelationalOperation.JoinNavigation nav) {
            firstJoinUntyped(nav.chain(), property, mapping);
        } else {
            for (RelationalOperation child : op.children()) {
                firstJoinUntyped(child, property, mapping);
            }
        }
    }

    private static void firstJoinUntyped(List<JoinChainElement> chain, String property, String mapping) {
        if (chain.get(0).joinType() != null) {
            throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.FIRST_JOIN_TYPED,
                    List.of(property, mapping), mapping);
        }
    }

    /** A mapping line naming a property its class neither declares nor inherits, in legend-engine's sentence: the
     *  property, then the class and its supertypes by name in legend-pure's resolution order, then {@code Any}
     *  ("Can't find property 'x' in [Firm, LegalEntity, Any]"). The one refusal of the rule, for a line of a set
     *  ({@code MappingValidation.validatePmNames}) and a line inside an embedded mapping ({@link #embedded}). */
    static ModelException missingProperty(String property, ClassDefinition cd, String mapping, ModelBuilder model) {
        StringBuilder names = new StringBuilder();
        for (ClassDefinition each : model.knowledge().resolutionOrder(cd.qualifiedName())) {
            names.append(MappingNormalizer.simpleTypeName(each.qualifiedName())).append(", ");
        }
        return new ModelException(LegendCompileException.Phase.MODEL, CompileKind.MISSING_PROPERTY_IN_HIERARCHY,
                List.of(property, names.append("Any").toString()), mapping);
    }

    /** Whether {@code name} is the edge point of a property of {@code cd} whose class is milestoned: legend-pure
     *  generates {@code <property>AllVersions} for one, and a mapping line may name it as it may name the property
     *  (legend-engine's {@code HelperModelBuilder.getPropertyOrResolvedEdgePointProperty}; run on the real engine,
     *  2026-12-19). */
    static boolean edgePoint(String name, ClassDefinition cd, ModelBuilder model) {
        return name.endsWith(MilestoningFacts.EDGE_POINT)
                && model.knowledge().propertyType(cd,
                        name.substring(0, name.length() - MilestoningFacts.EDGE_POINT.length()))
                        instanceof TypeExpression.NameRef type
                && milestoned(type.name(), model);
    }

    /** Whether {@code fqn} is a class of the model that is milestoned ({@link MilestoningFacts#isTemporal}, which
     *  is asked of classes alone: a property's type may be a primitive or an enumeration). */
    private static boolean milestoned(String fqn, ModelBuilder model) {
        return model.knowledge().hierarchyClass(fqn).isPresent() && MilestoningFacts.isTemporal(fqn, model);
    }

    /** {@link #shapes}'s rules for one property mapping, its property's declared type in hand and what it holds.
     *  {@code block}: what the class its property holds declares of the lines it holds, where it holds lines.
     *  {@code seen}: the set's
     *  or the embedded block's lines before it, by property, or null where {@code pm} is not a line of the set as
     *  written and {@link #once} is asked of the written lines apart (a set that extends another holds its
     *  parent's property mappings beside its own). */
    static void shape(PropertyMapping pm, TypeExpression.NameRef type, Held held,
            @com.legend.base.Nullable Declared block, String owner, Within within,
            @com.legend.base.Nullable String embeddedIn, String mapping, ModelBuilder model,
            @com.legend.base.Nullable Map<String, PropertyMapping> seen) {
        String name = pm.propertyName();
        boolean ofClass = held.mappable();
        if (seen != null) {
            once(pm, type.name(), ofClass, owner, within, embeddedIn, mapping, seen);
        }
        if (held.primitive()) {
            // by far the most lines: a primitive's line is refused in three shapes alone
            if (pm instanceof PropertyMapping.Join) {
                throw refused(dataTypeMappedToJoin(name, owner, mapping));
            }
            if (pm instanceof PropertyMapping.Embedded) {
                throw refused(embeddedNonClass(name, owner, mapping));
            }
            if (pm instanceof PropertyMapping.OtherwiseEmbedded) {
                throw refused(otherwiseNonClass(name, mapping));
            }
            return;
        }
        boolean enumMapped = switch (pm) {
            case PropertyMapping.EnumeratedColumn ec -> true;
            case PropertyMapping.EnumeratedExpression ee -> true;
            case PropertyMapping.JoinTerminalColumn jtc -> jtc.enumMapped();
            default -> false;
        };
        if (held.enumeration() && !enumMapped) {
            throw refused(enumPropertyNotEnumMapped(name, owner, mapping));
        }
        // a class's instance comes by a join, or out of the one value a Binding reads
        boolean needsJoin = ofClass && pm.binding() == null;
        switch (pm) {
            case PropertyMapping.Embedded emb -> {
                if (!ofClass) {
                    throw refused(embeddedNonClass(name, owner, mapping));
                }
                shapes(java.util.Objects.requireNonNull(block, "an embedded mapping's lines, resolved"),
                        type.name(), within.in(name), name, mapping, model);
            }
            case PropertyMapping.OtherwiseEmbedded oe -> {
                if (!ofClass) {
                    throw refused(otherwiseNonClass(name, mapping));
                }
                shapes(java.util.Objects.requireNonNull(block, "an embedded mapping's lines, resolved"),
                        type.name(), within.in(name), name, mapping, model);
            }
            case PropertyMapping.InlineEmbedded ignored -> {
            }
            case PropertyMapping.Join j -> {
                if (!ofClass) {
                    throw refused(dataTypeMappedToJoin(name, owner, mapping));
                }
            }
            case PropertyMapping.JoinTerminalColumn jtc -> {
                if (needsJoin) {
                    throw refused(classMappedToJoinAndValue(name, owner, type.name(), mapping));
                }
            }
            case PropertyMapping.Column c -> classNeedsJoin(needsJoin, name, owner, type.name(), mapping);
            case PropertyMapping.Expression e -> classNeedsJoin(needsJoin, name, owner, type.name(), mapping);
            case PropertyMapping.EnumeratedColumn ec ->
                    classNeedsJoin(ofClass, name, owner, type.name(), mapping);
            case PropertyMapping.EnumeratedExpression ee ->
                    classNeedsJoin(ofClass, name, owner, type.name(), mapping);
            case PropertyMapping.LocalProperty ignored -> {
            }
        }
    }

    private static void classNeedsJoin(boolean needsJoin, String property, String owner, String type,
            String mapping) {
        if (needsJoin) {
            throw refused(classNotMappedToJoin(property, owner, type, mapping));
        }
    }

    /** What a run of property mappings are the lines of: a set, or an embedded mapping in it ({@code path}: each
     *  embedding property from the set down, {@code _}-led; empty for the set's own). Its id, as legend-pure gives an
     *  embedded mapping one, is asked only where a property has two lines: this is made for every set the
     *  structure rules read ({@link #onceEach}), and a default id is a string to build. */
    record Within(ClassMapping set, String path) {
        String id() {
            return ResolvedMapping.idOf(set) + path;
        }

        /** The embedded mapping of {@code property} among these lines. */
        Within in(String property) {
            return new Within(set, path + "_" + property);
        }
    }

    /**
     * legend-pure's count of a property's mappings among the lines of one set or embedded mapping (its validator's
     * {@code properties} map): a second line of a property is refused when the line before it routes to no set (a
     * data type's) or to the same set. Each line routes to the set legend-pure gives it ({@link #targetSet}), so a
     * property may be embedded and joined ({@code classification(...), classification: @J}), or joined to its
     * class's default set and to another ({@code firm: @J, firm[f2]: @J}); two joins to one set, and any two lines
     * of a data type's property, are refused. {@code seen}: the lines before {@code pm}, by property.
     */
    private static void once(PropertyMapping pm, String type, boolean ofClass, String owner, Within within,
            @com.legend.base.Nullable String embeddedIn, String mapping, Map<String, PropertyMapping> seen) {
        PropertyMapping before = seen.put(pm.propertyName(), pm);
        if (before != null && countedTwice(before, pm, type, ofClass, within)) {
            throw refused(propertyMappedTwice(pm.propertyName(), owner, embeddedIn, mapping));
        }
    }

    /** The count itself, of two lines of one property, {@code before} and then {@code pm}: the second is one
     *  mapping too many when the first routes to no set (a data type's) or to the set the second routes to. */
    private static boolean countedTwice(PropertyMapping before, PropertyMapping pm, String type, boolean ofClass,
            Within within) {
        String first = targetSet(before, type, ofClass, within);
        return first.isEmpty() || first.equals(targetSet(pm, type, ofClass, within));
    }

    /**
     * Whether {@code pm} is a second line of a DATA TYPE'S property among {@code lines}, the lines of one set or
     * embedded mapping as the expansion synthesizes them, {@code pm} one of them. THE EXPANSION'S QUESTION, of a
     * line whose property a line before it has mapped: a data type's property is read through its binding and
     * nothing else, so no one of two lines is its value, whichever lines they are and wherever they stand
     * (legend-engine refuses a query that reads one: "DataType properties must have exactly one mapping per set").
     * It is not legend-pure's count ({@link #once}), which the compile check asks and which goes by the line of
     * the property just before: that one is legend-pure's verdict on the mapping, and this is whether lite can
     * read the property. A class's property with two lines is no part of it (a navigation, read through its join
     * and its routes besides its binding: the normalizer on demand, the record's section 12). {@code declared},
     * {@code at}: what the lines' class declares of {@code pm}, line {@code at} of them.
     */
    static boolean dataTypeMappedAgain(List<PropertyMapping> lines, PropertyMapping pm,
            @com.legend.base.Nullable Declared declared, int at) {
        if (pm instanceof PropertyMapping.LocalProperty || declared == null
                || !dataType(declared.type(at), declared.held(at))) {
            return false;
        }
        for (PropertyMapping line : lines) {
            if (line == pm) {
                return false;
            }
            if (!(line instanceof PropertyMapping.LocalProperty) && line.propertyName().equals(pm.propertyName())) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code property} of {@code owner} is a data type's: declared of a primitive, an enumeration, or a
     *  type no mapping maps as a class ({@link Held#mappable}). A property or a class the model lacks is none. */
    static boolean dataTypeProperty(String owner, String property, ModelBuilder model) {
        ClassDefinition oc = linesClass(owner, model);
        TypeExpression type = oc == null ? null : model.knowledge().propertyType(oc, property);
        return dataType(type, Held.of(type, model));
    }

    private static boolean dataType(@com.legend.base.Nullable TypeExpression type, Held held) {
        return type instanceof TypeExpression.NameRef && !held.mappable();
    }

    /** {@link #once} of each of a set's own lines ({@code written}: the set as written, before the record holds its
     *  parents' property mappings beside them; {@code declared}: what its class declares of the lines the record
     *  holds, the written ones among them). A property's type is asked only for its second line. */
    static void onceEach(List<PropertyMapping> written, Declared declared, String owner, Within within,
            String mapping) {
        Map<String, PropertyMapping> seen = new java.util.HashMap<>();
        for (PropertyMapping pm : written) {
            if (pm instanceof PropertyMapping.LocalProperty || seen.putIfAbsent(pm.propertyName(), pm) == null) {
                continue;
            }
            int at = declared.first(pm);
            if (declared.type(at) instanceof TypeExpression.NameRef type) {
                once(pm, type.name(), declared.held(at).mappable(), owner, within, null, mapping, seen);
            }
        }
    }

    /** The id of the set a property mapping routes its property to, as legend-pure holds it when its validator
     *  counts a property's mappings ({@code PropertyMappingProcessor.processPropertyMapping},
     *  {@code RelationalPropertyMappingProcessor}): an embedded mapping's own (the id of what it is a line of, and
     *  its property); the one written ({@code firm[s1]: @J}); else the default id of the property's class, and none
     *  for a data type's. */
    private static String targetSet(PropertyMapping pm, String type, boolean ofClass, Within within) {
        return switch (pm) {
            case PropertyMapping.Embedded e -> within.in(e.propertyName()).id();
            case PropertyMapping.OtherwiseEmbedded e -> within.in(e.propertyName()).id();
            case PropertyMapping.InlineEmbedded e -> within.in(e.propertyName()).id();
            case PropertyMapping.Join j when j.targetSetId() != null -> j.targetSetId();
            default -> ofClass ? com.legend.model.SetId.defaultFor(type) : "";
        };
    }

    /**
     * The first refusal of {@code cm} as the expansion over {@code md} would meet it. {@code mapped}: the classes
     * the mapping's closure maps (the ledger's fact, {@link MappingLedger#mappedInClosure}); {@code aggregateViews}:
     * whether the expansion synthesizes the set's AggregationAware views after it (a root or sole set's). The
     * set as it was resolved. {@code resolvedSets}: what {@code md} holds of the sets resolved so far, where the
     * sets {@code cm}'s function is written of beside its own are kept too: its views', and the sole member of an
     * inheritance. {@code columns}: where the set's first column its store lacks is kept,
     * by the set's id (its own, else the first of its views'): the record raises it after every set's other rules.
     */
    static Resolved checkSet(ClassMapping cm, ResolvedMapping md, ModelBuilder model,
            Set<String> mapped, boolean aggregateViews, Map<ClassMapping, Resolved> resolvedSets,
            Map<String, ModelException> columns) {
        switch (cm) {
            case ClassMapping.Relational rcm -> {
                String id = ResolvedMapping.idOf(cm);
                ResolvedSet resolved = relational(rcm, java.util.Objects.requireNonNull(md.frame(rcm),
                        "the frame of a relational set of the view"), md, model, mapped,
                        rcm.extendsSetId() != null && resolvedSets.get(md.set(rcm.extendsSetId()))
                                instanceof ResolvedSet parent ? parent : null, id, columns);
                if (aggregateViews && rcm.aggregation() != null) {
                    // AggregateViewLift: each view's set synthesizes after the main set's
                    for (ClassMapping.AggregateView view : rcm.aggregation().views()) {
                        Declared lines = md.declared(view.set(), model);
                        if (lines != null) {
                            embeddedEach(lines, md.qualifiedName(), model);
                        }
                        resolvedSets.put(view.set(), relational(view.set(), SetFrame.of(view.set(), md, model), md,
                                model, mapped, null, id, columns));
                    }
                }
                return resolved;
            }
            case ClassMapping.Pure pcm -> {
                ResolvedPure resolved = ResolvedPure.of(pcm, md, model);
                // an AggregationAware set's views, its main mapping Pure: each view's set is a Pure set of the class
                for (ClassMapping.Pure.PureAggregateView view : pcm.aggregateViews()) {
                    ResolvedPure.of(view.set(), md, model);
                }
                return resolved;
            }
            case ClassMapping.Union u -> {
                return UnionSynthesis.membersOf(md, u, model);
            }
            case ClassMapping.Inheritance ih -> {
                // UnionSynthesis.synthInheritance: a sole member's own synthesis is the operation's function
                UnionSynthesis.Members found = md.members(ih, model);
                if (found.sets().size() == 1) {
                    // the member is held here as its own set is; an included mapping's is resolved for this one
                    ClassMapping.Relational member = (ClassMapping.Relational) found.sets().get(0).set();
                    if (!resolvedSets.containsKey(member)) {
                        SetFrame own = md.frame(member);
                        resolvedSets.put(member, relational(member, own != null ? own
                                : SetFrame.of(member, md, model), md, model, mapped, null, null, null));
                    }
                }
                return found;
            }
            case ClassMapping.RelationFunction rf -> {
                return ResolvedRelation.of(rf, md, model);
            }
        }
    }

    /** Every enumeration mapping a Pure set's bindings name by id is one of the mapping or its includes:
     *  legend-engine's "Can't find enumeration mapping", by the mapping's id. */
    static void enumerationMappingsFound(ClassMapping.Pure pcm, ResolvedMapping md) {
        for (ClassMapping.Pure.PropertyBinding pb : pcm.propertyBindings()) {
            String id = pb.enumMappingId();
            if (id != null && md.enumerationMappingsWithIncludes().stream()
                    .noneMatch(em -> id.equals(com.legend.model.SetId.of(em.mappingId(), em.enumName())))) {
                throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.MISSING,
                        List.of("enumeration mapping", id), md.qualifiedName());
            }
        }
    }

    /**
     * Legend-pure's rule of an association mapping's line through joins, like {@link #filterJoinFromItsTable} a
     * structure rule legend-pure holds and legend-engine does not: the line's chain starts at its source set's table
     * (legend-pure's RelationalAssociationImplementationValidator and JoinTreeNodeValidation refuse the mapping;
     * legend-engine's RelationalValidator records a warning, "the join ... does not contain the source table", and
     * compiles it, testAssociationAndComplexPropertyCompilerErrors). The first refusal, with the class whose property
     * the line maps, or none. Asked with the structure rules ({@code MappingExpansion.structure}); the joins' names
     * are the record's, checked where the model is built.
     */
    static com.legend.model.MappingExpansion.@com.legend.base.Nullable Refusal associationChainsFromTheirTables(
            ResolvedMapping md, ModelBuilder model) {
        List<AssociationMapping> associations = md.associationMappings();
        for (int position = 0; position < associations.size(); position++) {
            for (AssociationLines.Line line : md.associationLines().own(position)) {
                if (line.chain() == null || !(md.set(line.source()) instanceof ClassMapping.Relational rcm)) {
                    continue;
                }
                // a set of an included mapping is no set of this record's: its table is found for this line
                SetFrame own = md.frame(rcm);
                StoreRelation main = (own != null ? own : SetFrame.of(rcm, md, model)).mainOrRefusal();
                try {
                    SetWalk.fromItsTable(line.chain(), line.property(), main, md, model);
                } catch (ModelException e) {
                    return new com.legend.model.MappingExpansion.Refusal(rcm.className(),
                            e.element() != null ? e : ModelException.attributed(e, md.qualifiedName()));
                }
            }
        }
        return null;
    }

    /** Legend-pure's rule of a set's filter, with {@link #shapes} the fifth of its structure rules: a filter through
     *  joins that does not start at the set's table is refused (legend-engine compiles it). Asked with them
     *  ({@code MappingExpansion.structure}); the chain's names are the record's, checked where the model is built. */
    static void filterJoinFromItsTable(ClassMapping.Relational rcm, ResolvedMapping md, ModelBuilder model) {
        if (!(rcm.filter() instanceof FilterMapping.JoinMediated jm) || jm.inner()) {
            return;
        }
        SetFrame frame = java.util.Objects.requireNonNull(md.frame(rcm), "the frame of a relational set of the mapping");
        SetWalk.fromItsTable(java.util.Objects.requireNonNull(frame.throughFilter()), null, frame.mainOrRefusal(), md,
                model);
    }

    /** MappingNormalizer.synthRelational: the set resolved, each of its rules held as far as its routes let the
     *  walk go (past a gap of lite's in them nothing is decided, and nothing is built). {@code parent}: the set it
     *  extends, resolved and held to each
     *  rule, where that is known: a set that reads as its parent does is held as its parent was, its own filter
     *  apart. {@code columns}: where the first column the set reads that its store lacks is kept under {@code id}
     *  once the set's rules hold, a gap of lite's among them; null where the set is checked for another's sake. */
    private static ResolvedSet relational(ClassMapping.Relational rcm, SetFrame frame,
            ResolvedMapping md, ModelBuilder model, Set<String> mapped,
            @com.legend.base.Nullable ResolvedSet parent, @com.legend.base.Nullable String id,
            @com.legend.base.Nullable Map<String, ModelException> columns) {
        // the table a set writes as the set it extends wrote it was found for that set
        StoreRelation main = parent != null && rcm.mainTable() != null
                && rcm.mainTable().equals(parent.set().mainTable()) ? parent.main()
                : SetWalk.mainTableOf(rcm, frame, model);
        ResolvedSet resolved = ResolvedSet.of(rcm, main, frame.throughFilter(), md, model, mapped, parent);
        if (parent != null && resolved.readsAs(parent)) {
            if (!java.util.Objects.equals(rcm.filter(), parent.set().filter())) {
                new SetWalk(resolved, md, mapped).decideFilter();
            }
        } else {
            new SetWalk(resolved, md, mapped).decide();
        }
        ModelException lacks = resolved.lacks();
        if (columns != null && id != null && lacks != null) {
            columns.putIfAbsent(id, lacks);
        }
        return resolved;
    }

    /** A written {@code ~mainTable}: its database, then the relation it names, as the expansion's accessor
     *  ({@code tableReference(db, table)}, the table's spelling canonical) reaches them when the class function is
     *  typed (TableReferenceChecker: the table through the database's includes, else a view so spelled). legend-engine
     *  refuses an unknown one when it compiles the mapping ("Can't find database", "Can't find table", a view's name
     *  included); until 2026-12-17 only typing the class function found it, on the compile route alone (research R2,
     *  2026-12-17: the reference probes main-table, main-db and view-main). An inferred main table is read off the
     *  columns, which the set's resolution finds ({@link ResolvedSet#lacks}). */
    static void mainTable(LegacyMappingDefinition.TableReference main, ModelBuilder model) {
        if (model.findDatabase(main.database()).isEmpty()) {
            throw unknown("database", main.database());
        }
        String table = MappingNormalizer.canonicalTable(main.table());
        if (model.knowledge().table(main.database(), table).isEmpty()
                && model.findView(main.database(), table).isEmpty()) {
            throw unknown("table", main.table());
        }
    }

    // ====================================================================
    // An association mapping, as AssociationSynthesis.synthesizeAssociationMapping reads it
    // ====================================================================

    /**
     * The first refusal of the association mapping at {@code position}: the model has its association, whichever
     * its kind, before the kind dispatch (the
     * pre-pass's own refusal of a Relational one, {@code ImplicitInheritance.implicitOpsForRoutedTargets}, in
     * legend-engine's words); then the kind's own steps.
     */
    static ResolvedAssociation checkAssociation(int position, ResolvedMapping md,
            ModelBuilder model) {
        AssociationMapping am = md.associationMappings().get(position);
        AssociationDefinition ad = md.association(position);
        if (ad == null) {
            throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.MISSING,
                    List.of("association", am.associationName()));
        }
        switch (am) {
            case AssociationMapping.Relational rel -> {
                return predicate(rel.associationName(), ad, md.associationLines().own(position), md, model);
            }
            case AssociationMapping.Cross xs -> {
                if (xs.propertyMappings2().isEmpty()) {
                    throw refused(xstoreNoLines(xs.associationName(), md.qualifiedName()));
                }
                boolean[] first = new boolean[xs.propertyMappings2().size()];
                for (int at = 0; at < first.length; at++) {
                    AssociationMapping.Cross.XStoreProperty line = xs.propertyMappings2().get(at);
                    first[at] = line.propertyName().equals(ad.property1().propertyName());
                    if (!first[at] && !line.propertyName().equals(ad.property2().propertyName())) {
                        throw refused(xstoreLineMatchesNeitherEnd(line.propertyName(), xs.associationName(),
                                md.qualifiedName()));
                    }
                    // a line that names its sets names class mappings of the mapping or its includes, the source's
                    // first (legend-engine's PropertyMappingBuilder, "Can't find class mapping"; legend-pure: "Unable
                    // to find source class mapping (id:p1)"). The sets as written, a ServiceStore's or a merge
                    // Operation's among them, which the model does not keep. Let through until 2026-12-19, the ids
                    // never read (legend-engine's own compile tests, testCrossStoreMappingWithLocalProperties)
                    for (String id : new String[] {line.sourceSetId(), line.targetSetId()}) {
                        if (id != null && !md.writes(id)) {
                            throw new ModelException(LegendCompileException.Phase.MAPPING,
                                    CompileKind.MISSING_CLASS_MAPPING, List.of(id, md.qualifiedName()),
                                    md.qualifiedName());
                        }
                    }
                }
                return AssociationConditions.crossStore(xs, ad, first, md);
            }
            case AssociationMapping.ModelJoin join -> {
                return AssociationConditions.modelJoin(join, ad, md, model);
            }
        }
    }

    /** Whether an association mapping's line names {@code end}: by its name, or by its edge point where the end's
     *  class is milestoned ({@code firmAllVersions}), as legend-engine finds it
     *  ({@code HelperRelationalBuilder.resolvePropertyForRelationalPropertyMapping}). */
    private static boolean namesEnd(String line, AssociationDefinition.AssociationEndDefinition end,
            ModelBuilder model) {
        if (line.equals(end.propertyName())) {
            return true;
        }
        String target = TypeExpression.rawClassName(end.targetClass());
        return target != null && line.equals(end.propertyName() + MilestoningFacts.EDGE_POINT)
                && milestoned(target, model);
    }

    /** The predicate path's steps over the FIRST line (a multi-hop or routed line's joins are the injected ends',
     *  checked on the sets that receive them), stopping where it withholds the predicate. */
    private static ResolvedAssociation.Predicate predicate(String name, AssociationDefinition ad,
            List<AssociationLines.Line> lines, ResolvedMapping md, ModelBuilder model) {
        if (lines.isEmpty()) {
            throw refused(associationNoPropertyMappings(name, md.qualifiedName()));
        }
        // every line names an end of the association (legend-engine's "Can't find property 'x' in association";
        // legend-pure: "The property 'x' is unknown in the Element"); let through until 2026-12-19, the line never
        // read (legend-engine's own compile tests, testFaultyRelationalMapping)
        for (AssociationLines.Line line : lines) {
            String property = line.property();
            if (!namesEnd(property, ad.property1(), model) && !namesEnd(property, ad.property2(), model)) {
                throw new ModelException(LegendCompileException.Phase.MAPPING,
                        CompileKind.MISSING_ASSOCIATION_PROPERTY, List.of(property, ad.qualifiedName()),
                        md.qualifiedName());
            }
        }
        ResolvedAssociation.Predicate resolved = firstLine(name, ad, lines, md, model);
        // every line's joins are names the mapping writes, each bound to its join as legend-engine binds them ("Can't
        // find join"), though the predicate reads the first line's alone (the audit of PR #323, M2)
        for (AssociationLines.Line line : lines) {
            if (line.chain() != null && line.chain().refusal() != null) {
                throw missing(line.chain(), name, md);
            }
        }
        return resolved;
    }

    /** The refusal of an association's line through {@code chain}, whose next join its database lacks. */
    private static ModelException missing(ResolvedSet.Chain chain, String association, ResolvedMapping md) {
        int at = chain.joins().size();
        return refused(associationJoinNotFound(chain.written().get(at).joinName(), chain.db(at), association,
                md.qualifiedName()));
    }

    /** The predicate's own steps over the line it is made of, the first between its classes' roots: what it reads, as
     *  far as it reads. */
    private static ResolvedAssociation.Predicate firstLine(String name, AssociationDefinition ad,
            List<AssociationLines.Line> lines, ResolvedMapping md, ModelBuilder model) {
        AssociationLines.Line line = null;
        for (int at = 0; line == null && at < lines.size(); at++) {
            line = lines.get(at).betweenRoots() ? lines.get(at) : null;
        }
        if (line == null) {
            return new ResolvedAssociation.Predicate(null, null, null, null);
        }
        AssociationPropertyMapping first = line.written();
        ResolvedSet.Chain chain = line.chain();
        if (chain == null || chain.written().size() >= 2) {
            return new ResolvedAssociation.Predicate(first, null, null, null);
        }
        String classA = ad.property1().targetClassFqn();
        String classB = ad.property2().targetClassFqn();
        AssociationSynthesis.OwnAnchors own = AssociationSynthesis.lineAnchors(md, ad, first, model);
        String tableless = own.a() != null && own.b() != null ? null
                : AssociationSynthesis.anchorOf(md, classA, model) == null ? classA : classB;
        if (own.a() == null && own.b() == null) {
            // withheld: neither end has a table to anchor on
            return new ResolvedAssociation.Predicate(first, null, null, tableless);
        }
        if (tableless == null && (md.unionOf(classA) != null || md.inheritanceOf(classA) != null
                || md.unionOf(classB) != null || md.inheritanceOf(classB) != null)) {
            // withheld: an operation-mapped end
            return new ResolvedAssociation.Predicate(first, Found.is(new AssociationSynthesis.EndAnchors(
                    java.util.Objects.requireNonNull(own.a()), java.util.Objects.requireNonNull(own.b()))), null, null);
        }
        if (chain.refusal() != null) {
            // the missing end's table is taken from the join
            throw tableless != null ? refused(associationAnchorJoinNotFound(chain.written().get(0).joinName(),
                    chain.db(0), md.qualifiedName())) : missing(chain, name, md);
        }
        ModelBuilder.IndexedJoin join = chain.joins().get(0);
        String db = java.util.Objects.requireNonNull(chain.db(0), "a chain whose join is found");
        Found<AssociationSynthesis.EndAnchors> anchors = Found.of(
                () -> AssociationSynthesis.endAnchors(own, db, join, model));
        AssociationSynthesis.EndAnchors ends = anchors.value();
        return new ResolvedAssociation.Predicate(first, anchors, ends == null ? null : Found.of(
                () -> AssociationSynthesis.landed(join, chain.written().get(0).joinName(), db, ends, name, ad, md,
                        model)),
                tableless);
    }

    /** A table or column the mapping reads that its store does not declare: the model's reference error, as an
     *  unknown property is ({@link MappingValidation}), a typed record in legend-engine's words ("Can't find column
     *  'X'", the record's probe unknown-column.pure), which the record's position places at the mapping. */
    static ModelException unknown(String noun, String name) {
        return new ModelException(LegendCompileException.Phase.MODEL, CompileKind.MISSING, List.of(noun, name));
    }
}
