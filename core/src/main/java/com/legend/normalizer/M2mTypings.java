package com.legend.normalizer;

import com.legend.compiler.ModelBuilder;
import com.legend.model.AssociationDefinition;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.EnumerationMapping;
import com.legend.model.MappingExpansion.PropertyTyping;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.TypeExpression;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A mapping's M2M property mappings as legend-engine's third pass checks them (ClassMappingThirdPassBuilder's
 * PureInstanceClassMapping arm at the pin), over the mapping as it is written: for each property an M2M set of the
 * mapping maps, the types its expression must be in the class hierarchy of and the multiplicity that must subsume
 * its own. The type-checker types the expressions ({@code compiler.spec.M2mChecks}); this reads the mapping alone,
 * expanding nothing, so a set lite cannot expand (no source, an enumeration mapping's transform) is checked too.
 * Beside it, the programs of the record's other typed rules: a ModelJoin's (its parameters paired, its body over each
 * pair of sets), an AggregationAware view's specification, a relation-function set's properties. Each program is
 * built here, the normalizer's, and only typed by the type-checker
 * ({@code SystemArchitectureTest.protocolNodesAreConstructedOnlyByTheParserAndTheNormalizer}).
 */
final class M2mTypings {

    private M2mTypings() {
    }

    private static final Multiplicity ONE = new Multiplicity.Concrete(1, 1);
    private static final Multiplicity MANY = new Multiplicity.Concrete(0, null);

    /** {@code typedWithoutRefusal}: of a function's path, whether the compile check typed it and refused nothing in
     *  it; such a set is not listed, its values checked where they were typed ({@link
     *  com.legend.model.MappingExpansion#propertyTypings}). */
    static List<PropertyTyping> of(ResolvedMapping pp, ModelBuilder model,
            java.util.function.Predicate<String> typedWithoutRefusal) {
        List<PropertyTyping> out = new ArrayList<>();
        // each Pure set with the function the expansion writes it as, and the sets of each AggregationAware view whose
        // main mapping is Pure, which no function of their own is written for (legend-engine types a view's set as
        // it types any set)
        ResolvedMapping view = pp.expansionView();
        java.util.Map<String, Long> setsPerClass = MappingNormalizer.setsPerClass(view);
        List<SetWritten> sets = new ArrayList<>();
        for (ClassMapping cm : pp.classMappings()) {
            if (cm instanceof ClassMapping.Pure pcm) {
                sets.add(new SetWritten(pcm, MappingNormalizer.classFunctionFqn(view.qualifiedName(), pcm,
                        MappingNormalizer.setDiscriminated(setsPerClass, pcm))));
                pcm.aggregateViews().forEach(v -> sets.add(new SetWritten(v.set(), null)));
            }
        }
        for (SetWritten written : sets) {
            ClassMapping.Pure pcm = written.set();
            // a class the model lacks is refused by its name elsewhere: nothing to type beneath it
            ClassDefinition target = MissProbe.knownMiss(model.knowledge().hierarchyClass(pcm.className()));
            if (target == null) {
                continue;
            }
            // the set's function typed with no refusal: each value it takes was checked where it was typed, each it
            // hands on to another set at its cast (MappingNormalizer.m2mPropertyValue): one pass, nothing listed here
            if (written.function() != null && typedWithoutRefusal.test(written.function())) {
                continue;
            }
            for (ClassMapping.Pure.PropertyBinding pb : pcm.propertyBindings()) {
                if (pb.local()) {
                    continue;
                }
                TypeExpression type = model.knowledge().propertyType(target, pb.propertyName());
                if (type == null) {
                    // a property the class does not have: the record's own refusal
                    continue;
                }
                Multiplicity declared = multiplicity(target, pb.propertyName(), model);
                if (declared == null) {
                    continue;
                }
                String head = head(type);
                List<String> types = new ArrayList<>();
                boolean engineOnly = false;
                if (head != null && model.findClass(head).isPresent()) {
                    String id = M2mRouteGuards.handedTo(pb, head);
                    ClassMapping set = pp.set(id);
                    engineOnly = set instanceof ClassMapping.Union;
                    if (!pp.writes(id)) {
                        types.add(head);   // the object itself, passed through
                    }
                    sourceClasses(set, pp, types, new java.util.HashSet<>());
                } else if (pb.enumMappingId() != null) {
                    engineOnly = true;
                    String first = firstSourceValueType(pp, pb.enumMappingId());
                    if (first != null) {
                        types.add(first);
                    }
                } else if (head != null) {
                    types.add(head);
                }
                out.add(new PropertyTyping(pb.propertyName(), overSource(pcm.sourceClass(), pb.expression()), types,
                        pb.explode() ? MANY : declared, engineOnly));
            }
        }
        return out;
    }

    /** An M2M set and the path of the function the expansion writes it as; null for an AggregationAware view's set,
     *  which no function of its own is written for. */
    private record SetWritten(ClassMapping.Pure set, @com.legend.base.Nullable String function) {
    }

    /** {@code expression} over {@code $src}, of {@code source} (of no parameter where the set declares none). */
    private static com.legend.model.MappingExpansion.Program overSource(@com.legend.base.Nullable String source,
            ValueSpecification expression) {
        List<com.legend.model.FunctionDefinition.ParameterDefinition> src = source == null ? List.of()
                : List.of(new com.legend.model.FunctionDefinition.ParameterDefinition("src", new TypeExpression.NameRef(source), ONE));
        return new com.legend.model.MappingExpansion.Program(src, List.of(expression));
    }

    /** Each ModelJoin association mapping of the mapping, whose body legend-engine types for each pair of sets (the sets
     *  of each end's class or a subtype of it, the mapping's own then its includes', each with its local properties):
     *  the association's function is that typing where the sets are of the two classes themselves and their local
     *  properties those it reads; each other pair is a program of its own. */
    static List<com.legend.model.MappingExpansion.ModelJoinTyping> modelJoins(ResolvedMapping pp, ModelBuilder model) {
        List<com.legend.model.MappingExpansion.ModelJoinTyping> out = new ArrayList<>();
        java.util.Map<String, Set<JoinSet>> sets = null;
        Set<String> functions = new java.util.HashSet<>();
        for (int at = 0; at < pp.associationMappings().size(); at++) {
            if (!(pp.associationMappings().get(at) instanceof com.legend.model.AssociationMapping.ModelJoin mj)
                    || !(pp.resolvedAssociation(at) instanceof ResolvedAssociation.OfObjects join)) {
                // an association the model lacks is refused by its name elsewhere
                continue;
            }
            String function = com.legend.compiler.SynthFqn.mappingAssoc(pp.qualifiedName(), mj.associationName());
            // (of two mappings of one association, the function at the path is the first's)
            boolean its = functions.add(function);
            ResolvedAssociation.Condition condition = join.condition().value();
            if (condition == null) {
                // the function says what its parameters are refused for
                out.add(new com.legend.model.MappingExpansion.ModelJoinTyping(function, true, List.of()));
                continue;
            }
            if (sets == null) {
                sets = joinSets(pp, model);
            }
            AssociationDefinition ad = java.util.Objects.requireNonNull(pp.association(at), "a resolved association's");
            Set<JoinSet> firsts = setsRead(ad.property1(), condition.first(), condition.written(), sets);
            Set<JoinSet> seconds = setsRead(ad.property2(), condition.second(), condition.written(), sets);
            JoinSet first = read(ad.property1().targetClassFqn(), condition.first().own(), condition.first().variable(),
                    condition.written());
            JoinSet second = read(ad.property2().targetClassFqn(), condition.second().own(),
                    condition.second().variable(), condition.written());
            boolean itself = false;
            List<com.legend.model.MappingExpansion.Program> programs = new ArrayList<>();
            for (JoinSet b : seconds) {
                for (JoinSet a : firsts) {
                    if (its && a.equals(first) && b.equals(second)) {
                        itself = true;
                    } else {
                        programs.add(joinProgram(mj.lambda(), List.of(condition.second().variable(),
                                condition.first().variable()), b, a));
                    }
                }
            }
            out.add(new com.legend.model.MappingExpansion.ModelJoinTyping(function, itself, programs));
        }
        return out;
    }

    /** The sets an end goes to, each by what {@code condition} reads of it: one of those it reads alike. */
    private static Set<JoinSet> setsRead(AssociationDefinition.AssociationEndDefinition end,
            ResolvedAssociation.End object, ValueSpecification condition, java.util.Map<String, Set<JoinSet>> sets) {
        Set<JoinSet> out = new LinkedHashSet<>();
        String cls = head(end.targetClass());
        for (JoinSet set : cls == null ? Set.<JoinSet>of() : sets.getOrDefault(cls, Set.of())) {
            out.add(read(set.className(), set.locals(), object.variable(), condition));
        }
        return out;
    }

    /** A set of {@code className} by those of its local properties that {@code condition} reads of {@code variable}. */
    private static JoinSet read(String className, java.util.Map<String, ResolvedAssociation.Own> locals,
            String variable, ValueSpecification condition) {
        if (locals.isEmpty()) {
            return new JoinSet(className, locals);
        }
        java.util.Map<String, ResolvedAssociation.Own> read = new java.util.LinkedHashMap<>(locals);
        Set<String> names = new LinkedHashSet<>();
        propertiesOf(variable, condition, names);
        read.keySet().retainAll(names);
        return new JoinSet(className, read);
    }

    private static void propertiesOf(String variable, ValueSpecification condition, Set<String> into) {
        if (condition instanceof com.legend.protocol.spec.AppliedProperty ap && ap.receiver() instanceof Variable v
                && v.name().equals(variable)) {
            into.add(ap.property());
        }
        condition.children().forEach(c -> propertiesOf(variable, c, into));
    }

    /** The ModelJoin's body as a program over {@code source}'s class and {@code target}'s (the parameters named
     *  {@code names}, this end's first), each local property of either set that it reads ({@code $p.local}) a
     *  parameter of the property's declared type and multiplicity, which the end's view reads it as. */
    private static com.legend.model.MappingExpansion.Program joinProgram(LambdaFunction lambda, List<String> names,
            JoinSet source, JoinSet target) {
        java.util.Map<String, com.legend.model.FunctionDefinition.ParameterDefinition> locals = new java.util.LinkedHashMap<>();
        java.util.Map<String, JoinSet> byParam = new java.util.LinkedHashMap<>();
        byParam.put(names.get(0), source);
        byParam.put(names.get(1), target);
        lambda.body().forEach(vs -> localsRead(vs, byParam, locals));
        List<com.legend.model.FunctionDefinition.ParameterDefinition> parameters = new ArrayList<>();
        parameters.add(new com.legend.model.FunctionDefinition.ParameterDefinition(names.get(0), new TypeExpression.NameRef(source.className()), ONE));
        parameters.add(new com.legend.model.FunctionDefinition.ParameterDefinition(names.get(1), new TypeExpression.NameRef(target.className()), ONE));
        parameters.addAll(locals.values());
        // a local property of a parameter's set is the parameter that stands for it; any other is the class's own
        java.util.Map<String, java.util.Map<String, String>> reads = new java.util.LinkedHashMap<>();
        byParam.forEach((name, set) -> {
            java.util.Map<String, String> held = new java.util.LinkedHashMap<>();
            set.locals().keySet().forEach(local -> held.put(local, localName(name, local)));
            reads.put(name, held);
        });
        return new com.legend.model.MappingExpansion.Program(parameters, List.of(), reads, lambda.body());
    }

    /** The parameter a read of the local property {@code local} of the parameter {@code of} is. */
    private static String localName(String of, String local) {
        return "mj_" + of + "_" + local;
    }

    /** Each local property of a parameter's set that {@code vs} reads, added to {@code locals} as a parameter of
     *  the property's declared type and multiplicity. */
    private static void localsRead(ValueSpecification vs, java.util.Map<String, JoinSet> byParam,
            java.util.Map<String, com.legend.model.FunctionDefinition.ParameterDefinition> locals) {
        if (vs instanceof com.legend.protocol.spec.AppliedProperty ap && ap.receiver() instanceof Variable v
                && byParam.get(v.name()) != null) {
            ResolvedAssociation.Own local = byParam.get(v.name()).locals().get(ap.property());
            if (local != null) {
                String name = localName(v.name(), ap.property());
                locals.putIfAbsent(name, new com.legend.model.FunctionDefinition.ParameterDefinition(name,
                        local.type(), local.multiplicity()));
                return;
            }
        }
        vs.children().forEach(c -> localsRead(c, byParam, locals));
    }

    /** A set's class and its local properties' declared types, by name. */
    private record JoinSet(String className, java.util.Map<String, ResolvedAssociation.Own> locals) {
    }

    /** The mapping's sets, its own then its includes', with their local properties: each under its class and every
     *  class above it, and one of those a condition reads alike. */
    private static java.util.Map<String, Set<JoinSet>> joinSets(ResolvedMapping pp, ModelBuilder model) {
        java.util.Map<String, Set<JoinSet>> out = new java.util.HashMap<>();
        List<ClassMapping> sets = new ArrayList<>(pp.classMappings());
        sets.addAll(pp.includedSets().values());
        for (ClassMapping cm : sets) {
            JoinSet set = new JoinSet(cm.className(), AssociationConditions.ownOfPure(cm));
            for (String each : model.knowledge().selfAndSupertypes(cm.className())) {
                out.computeIfAbsent(each, k -> new LinkedHashSet<>()).add(set);
            }
        }
        return out;
    }

    /** The specifications of the mapping's AggregationAware views as programs (both upstreams type them): each
     *  group-by function and each map function over {@code $this}, the set's class; each aggregate function over its
     *  map function's values ({@code $mapped}: the map function's, over each of the class's rows). */
    static List<com.legend.model.MappingExpansion.Program> aggregateTypings(ResolvedMapping pp) {
        List<com.legend.model.MappingExpansion.Program> out = new ArrayList<>();
        for (ClassMapping cm : pp.classMappings()) {
            if (cm instanceof ClassMapping.Pure p) {
                for (ClassMapping.Pure.PureAggregateView v : p.aggregateViews()) {
                    specification(p.className(), v.groupByFunctions(), v.aggregateValues(), out);
                }
            } else if (cm instanceof ClassMapping.Relational r && r.aggregation() != null) {
                for (ClassMapping.AggregateView v : r.aggregation().views()) {
                    specification(r.className(), v.groupByFunctions(), v.aggregateValues(), out);
                }
            }
        }
        return out;
    }

    private static void specification(String className, List<ValueSpecification> groupBy,
            List<ClassMapping.AggregateValue> values, List<com.legend.model.MappingExpansion.Program> out) {
        List<com.legend.model.FunctionDefinition.ParameterDefinition> self = List.of(new com.legend.model.FunctionDefinition.ParameterDefinition("this", new TypeExpression.NameRef(className), ONE));
        for (ValueSpecification fn : groupBy) {
            out.add(new com.legend.model.MappingExpansion.Program(self, body(fn)));
        }
        for (ClassMapping.AggregateValue value : values) {
            com.legend.model.MappingExpansion.Program mapped = new com.legend.model.MappingExpansion.Program(self, body(value.mapFn()));
            out.add(mapped);
            out.add(new com.legend.model.MappingExpansion.Program(List.of(),
                    List.of(new com.legend.model.MappingExpansion.Derived("mapped", mapped)), java.util.Map.of(),
                    body(value.aggregateFn())));
        }
    }

    /** A specification's function as written: a lambda's body, or the expression itself. */
    private static List<ValueSpecification> body(ValueSpecification fn) {
        return fn instanceof LambdaFunction lf ? lf.body() : List.of(fn);
    }

    /** The path of the function each relation-function set of the mapping is written as. */
    static List<String> relationFunctions(ResolvedMapping pp) {
        List<String> out = new ArrayList<>();
        ResolvedMapping view = pp.expansionView();
        java.util.Map<String, Long> setsPerClass = MappingNormalizer.setsPerClass(view);
        for (ClassMapping cm : pp.classMappings()) {
            if (cm instanceof ClassMapping.RelationFunction rf) {
                out.add(MappingNormalizer.classFunctionFqn(view.qualifiedName(), rf,
                        MappingNormalizer.setDiscriminated(setsPerClass, rf)));
            }
        }
        return out;
    }

    /** The property's declared multiplicity: a stored property's (the class's or a supertype's), else an association
     *  end's that the class owns. */
    static @com.legend.base.Nullable Multiplicity multiplicity(ClassDefinition owner, String property,
            ModelBuilder model) {
        Multiplicity stored = model.knowledge().propertyMultiplicity(owner, property);
        if (stored != null) {
            return stored;
        }
        java.util.Set<String> classes = model.knowledge().ancestorsAndSelf(owner.qualifiedName());
        for (AssociationDefinition a : model.associations().toList()) {
            if (a.property1().propertyName().equals(property) && classes.contains(head(a.property2().targetClass()))) {
                return a.property1().multiplicity();
            }
            if (a.property2().propertyName().equals(property) && classes.contains(head(a.property1().targetClass()))) {
                return a.property2().multiplicity();
            }
        }
        return null;
    }

    /** The source classes of the M2M sets {@code set} resolves to: an M2M set's own, a union's members' (legend-engine
     *  reads each member's source class; a member of another kind has none). */
    static void sourceClasses(@com.legend.base.Nullable ClassMapping set, ResolvedMapping pp,
            List<String> out, java.util.Set<String> seen) {
        if (set == null || !seen.add(ResolvedMapping.idOf(set))) {
            return;
        }
        if (set instanceof ClassMapping.Pure p && p.sourceClass() != null) {
            out.add(p.sourceClass());
        } else if (set instanceof ClassMapping.Union u) {
            for (String member : u.memberSetIds()) {
                sourceClasses(pp.set(member), pp, out, seen);
            }
        }
    }

    /** The type of the first source value of the enumeration mapping {@code id}: String, Integer, or the
     *  enumeration a value of another enumeration names. */
    private static @com.legend.base.Nullable String firstSourceValueType(ResolvedMapping pp, String id) {
        for (EnumerationMapping em : pp.enumerationMappingsWithIncludes()) {
            String emId = em.mappingId() != null ? em.mappingId() : em.enumName().replace("::", "_");
            if (!emId.equals(id) || em.valueMappings().isEmpty()) {
                continue;
            }
            return switch (em.valueMappings().get(0).sourceValues().get(0)) {
                case EnumerationMapping.SourceValue.StringValue s -> "String";
                case EnumerationMapping.SourceValue.IntegerValue i -> "Integer";
                case EnumerationMapping.SourceValue.EnumRef r -> r.enumPath();
            };
        }
        return null;
    }

    private static @com.legend.base.Nullable String head(TypeExpression type) {
        return switch (type) {
            case TypeExpression.NameRef nr -> nr.name();
            case TypeExpression.Generic g -> g.name();
            default -> null;
        };
    }
}
