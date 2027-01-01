// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.builtin.Pure;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.ResolvedNames;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.compiler.spec.RowView;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.AssociationDefinition;
import com.legend.model.AssociationMapping;
import com.legend.model.ClassMapping;
import com.legend.model.MappingDefinition.AssociationBinding.Ends;
import com.legend.model.PropertyMapping;
import com.legend.normalizer.ResolvedAssociation.Condition;
import com.legend.normalizer.ResolvedAssociation.End;
import com.legend.normalizer.ResolvedAssociation.Own;
import com.legend.protocol.Protocol;
import com.legend.protocol.TypeExpression;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.AppliedProperty;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * An association mapping whose condition a person wrote in Pure: a cross-store one, and a model join. Its function is
 * that condition over an object of each of the association's two classes, as a class's constraint is Pure over an
 * object of the class. It names no set and no column: a query puts what each set it reads maps in place of the
 * properties ({@code resolver.AssociationJoins}), so one condition holds for every set of a class.
 */
final class AssociationConditions {

    private AssociationConditions() {
    }

    /** The function's names for its two objects: none that the condition, or what a query puts into it, can bind. */
    static final String FIRST = RowView.own("a");
    static final String SECOND = RowView.own("b");

    /** {@code condition} over the function's two objects. */
    static TypedSpec written(BodyBuilder b, Condition condition) {
        return b.written(condition.written(), objects(b, condition));
    }

    /** {@link #written} of a model join, which legend-engine compiles as a function that gives a Boolean[1]. */
    static TypedSpec writtenModelJoin(BodyBuilder b, Condition condition, String mapping) {
        return b.condition(condition.written(), objects(b, condition), () -> new ModelException(
                LegendCompileException.Phase.MAPPING, CompileKind.MODEL_JOIN_BOOLEAN, List.of(), mapping));
    }

    private static Map<String, RowView> objects(BodyBuilder b, Condition condition) {
        Map<String, RowView> objects = new LinkedHashMap<>();
        objects.put(condition.first().variable(), view(b, FIRST, condition.first()));
        objects.put(condition.second().variable(), view(b, SECOND, condition.second()));
        return objects;
    }

    private static RowView view(BodyBuilder b, String object, End end) {
        TypedSpec of = b.parameter(object);
        Map<String, Supplier<TypedSpec>> own = new LinkedHashMap<>();
        end.own().forEach((property, declared) ->
                own.put(property, () -> b.ownRead(of, property, declared.type(), declared.multiplicity())));
        return RowView.of(of, own);
    }

    // ---- a cross-store association mapping ----------------------------------------------------------------------

    /** What the load step finds of a cross-store association mapping, {@code first} telling for each of its lines
     *  whether it maps the association's first property. */
    static ResolvedAssociation.OfObjects crossStore(AssociationMapping.Cross xs, AssociationDefinition ad,
            boolean[] first, ResolvedMapping md) {
        List<Ends> between = between(xs, ad, first, md);
        return new ResolvedAssociation.OfObjects(between, Found.of(() -> {
            String classA = ad.property1().targetClassFqn();
            String classB = ad.property2().targetClassFqn();
            List<ClassMapping> setsA = named(between.stream().map(Ends::first).toList(), classA, xs, md);
            List<ClassMapping> setsB = named(between.stream().map(Ends::second).toList(), classB, xs, md);
            Map<String, Own> ownA = own(setsA);
            Map<String, Own> ownB = own(setsB);
            // between two classes the function's first object is one of the first property's class; between two of one
            // class it is the object the first property is read of
            boolean self = classA.equals(classB);
            AssociationLines.End endA = AssociationLines.End.of(ad.property1().targetClass(), md);
            AssociationLines.End endB = AssociationLines.End.of(ad.property2().targetClass(), md);
            List<Line> lines = new ArrayList<>(first.length);
            for (int at = 0; at < first.length; at++) {
                End read = new End("this", first[at] ? ownB : ownA);
                End to = new End("that", first[at] ? ownA : ownB);
                AssociationMapping.Cross.XStoreProperty line = xs.propertyMappings2().get(at);
                Set<String> ofRead = withItsSets(md, first[at] ? endB : endA, line.sourceSetId());
                Set<String> ofTo = withItsSets(md, first[at] ? endA : endB, line.targetSetId());
                lines.add(first[at] != self ? new Line(new Condition(line.expression(), to, read), List.of(ofTo, ofRead))
                        : new Line(new Condition(line.expression(), read, to), List.of(ofRead, ofTo)));
            }
            return one(lines, xs.associationName(), md);
        }));
    }

    /** The sets the lines of {@code xs} go between: a line of a union is one of each of its sets, and lines of every set
     *  of a union are one of the union. */
    private static List<Ends> between(AssociationMapping.Cross xs, AssociationDefinition ad, boolean[] first,
            ResolvedMapping md) {
        AssociationLines.End endA = AssociationLines.End.of(ad.property1().targetClass(), md);
        AssociationLines.End endB = AssociationLines.End.of(ad.property2().targetClass(), md);
        Set<Ends> out = new LinkedHashSet<>();
        for (int at = 0; at < first.length; at++) {
            AssociationMapping.Cross.XStoreProperty line = xs.propertyMappings2().get(at);
            for (String a : withItsSets(md, endA, first[at] ? line.targetSetId() : line.sourceSetId())) {
                for (String b : withItsSets(md, endB, first[at] ? line.sourceSetId() : line.targetSetId())) {
                    out.add(new Ends(a, b));
                }
            }
        }
        for (ClassMapping.Union u : unionsOf(md, endA)) {
            for (String b : out.stream().map(Ends::second).distinct().toList()) {
                if (u.memberSetIds().stream().allMatch(a -> out.contains(new Ends(a, b)))) {
                    out.add(new Ends(ResolvedMapping.idOf(u), b));
                }
            }
        }
        for (ClassMapping.Union u : unionsOf(md, endB)) {
            for (String a : out.stream().map(Ends::first).distinct().toList()) {
                if (u.memberSetIds().stream().allMatch(b -> out.contains(new Ends(a, b)))) {
                    out.add(new Ends(a, ResolvedMapping.idOf(u)));
                }
            }
        }
        return List.copyOf(out);
    }

    /** The unions of the end's class, each by the id the mapping sees it by. */
    private static List<ClassMapping.Union> unionsOf(ResolvedMapping md, AssociationLines.End end) {
        return end.cls() == null ? List.of() : md.sets(end.cls()).stream()
                .filter(set -> md.set(ResolvedMapping.idOf(set)) == set)
                .filter(ClassMapping.Union.class::isInstance).map(ClassMapping.Union.class::cast).toList();
    }

    /** The id of the set a line names, or of the one of {@code end} it means where it names none, and of a union those of
     *  its sets. None where the mapping has no set of the end's class. */
    private static Set<String> withItsSets(ResolvedMapping md, AssociationLines.End end, @Nullable String setId) {
        Set<String> out = new LinkedHashSet<>();
        String id = setId != null ? setId : end.id();
        if (id != null) {
            addWithItsSets(md, id, out);
        }
        return out;
    }

    private static void addWithItsSets(ResolvedMapping md, String id, Set<String> out) {
        if (out.add(id) && md.set(id) instanceof ClassMapping.Union u) {
            u.memberSetIds().forEach(m -> addWithItsSets(md, m, out));
        }
    }

    /** The sets the lines of {@code xs} name for its end of class {@code classFqn}, the class's own where they name
     *  none. */
    private static List<ClassMapping> named(List<String> ids, String classFqn, AssociationMapping.Cross xs,
            ResolvedMapping md) {
        List<ClassMapping> out = new ArrayList<>();
        for (String id : new LinkedHashSet<>(ids)) {
            ClassMapping set = md.set(id);
            if (set == null || !set.className().equals(classFqn)) {
                // a set of a class below the end's, among them: a query of the end's class reads the class's own sets
                throw new UnsupportedMappingException("XStore association '" + xs.associationName()
                        + "' names the set '" + id + "' for its end of class '" + classFqn
                        + "', which is no set of that class in '" + md.qualifiedName() + "': that is not supported yet");
            }
            out.add(set);
        }
        return out.isEmpty() ? md.sets(classFqn) : out;
    }

    // ---- a model join -------------------------------------------------------------------------------------------

    /** What the load step finds of a model join: its parameters paired with the association's ends. It goes between
     *  every set of the two classes. */
    static ResolvedAssociation.OfObjects modelJoin(AssociationMapping.ModelJoin mj, AssociationDefinition ad,
            ResolvedMapping md, ModelBuilder model) {
        return new ResolvedAssociation.OfObjects(List.of(), Found.of(() -> {
            LambdaFunction lambda = mj.lambda();
            if (lambda.parameters().size() != 2) {
                throw refused(md, CompileKind.MODEL_JOIN_TWO_PARAMETERS);
            }
            // legend-engine pairs them for the property each direction maps: the first end's, then the second's
            List<String> names = pair(lambda, ad.property2(), ad.property1(), md, model);
            pair(lambda, ad.property1(), ad.property2(), md, model);
            return new Condition(lambda.body().get(lambda.body().size() - 1),
                    new End(names.get(1), own(setsBelow(ad.property1().targetClassFqn(), md, model))),
                    new End(names.get(0), own(setsBelow(ad.property2().targetClassFqn(), md, model))));
        }));
    }

    /** The sets of {@code classFqn}, those of the classes below it where it has none of its own. */
    private static List<ClassMapping> setsBelow(String classFqn, ResolvedMapping md, ModelBuilder model) {
        List<ClassMapping> own = md.sets(classFqn);
        if (!own.isEmpty()) {
            return own;
        }
        List<ClassMapping> out = new ArrayList<>(md.classMappings());
        out.addAll(md.includedSets().values());
        out.removeIf(set -> !model.knowledge().isSubtype(set.className(), classFqn));
        return out;
    }

    /** The names of the lambda's parameters that stand for {@code thisEnd} and {@code thatEnd} (legend-engine's
     *  resolveLambdaParamNames): by type where both are typed and the ends are of two classes, else by name. */
    private static List<String> pair(LambdaFunction lambda, AssociationDefinition.AssociationEndDefinition thisEnd,
            AssociationDefinition.AssociationEndDefinition thatEnd, ResolvedMapping md, ModelBuilder model) {
        Variable p0 = lambda.parameters().get(0);
        Variable p1 = lambda.parameters().get(1);
        String thisType = TypeExpression.rawClassName(thisEnd.targetClass());
        String thatType = TypeExpression.rawClassName(thatEnd.targetClass());
        boolean self = thisType != null && thisType.equals(thatType);
        String t0 = p0.type() == null ? null : TypeExpression.rawClassName(p0.type());
        String t1 = p1.type() == null ? null : TypeExpression.rawClassName(p1.type());
        String srcName = thisEnd.propertyName();
        String tgtName = thatEnd.propertyName();
        if (!self && t0 != null && t1 != null) {
            if (isA(thisType, t0, model) && isA(thatType, t1, model)) {
                return List.of(p0.name(), p1.name());
            }
            if (isA(thatType, t0, model) && isA(thisType, t1, model)) {
                return List.of(p1.name(), p0.name());
            }
            throw refused(md, CompileKind.MODEL_JOIN_PARAMETER_TYPES, simple(thisType), simple(thatType),
                    p0.name(), t0, p1.name(), t1);
        }
        if (p0.name().equals(srcName) && p1.name().equals(tgtName)) {
            return List.of(p0.name(), p1.name());
        }
        if (p0.name().equals(tgtName) && p1.name().equals(srcName)) {
            return List.of(p1.name(), p0.name());
        }
        throw self ? refused(md, CompileKind.MODEL_JOIN_SELF_NAMES, srcName, tgtName, p0.name(), p1.name())
                : refused(md, CompileKind.MODEL_JOIN_UNPAIRED, p0.name(), p1.name(), srcName, tgtName,
                        simple(thisType), simple(thatType));
    }

    private static ModelException refused(ResolvedMapping md, CompileKind kind, String... operands) {
        return new ModelException(LegendCompileException.Phase.MAPPING, kind, List.of(operands), md.qualifiedName());
    }

    /** Whether {@code child} is {@code parent} or a subtype of it (Pure's Type.subTypeOf). */
    private static boolean isA(@Nullable String child, String parent, ModelBuilder model) {
        return child != null && (child.equals(parent) || model.knowledge().isSubtype(child, parent));
    }

    /** A class by its name alone, as legend-engine's getTypeNameOrPlaceholder writes an end's type. */
    private static String simple(@Nullable String path) {
        return path == null ? "Type" : Protocol.splitFqn(path)[1];
    }

    // ---- what the sets map ---------------------------------------------------------------------------------------

    /** The properties {@code sets} map for themselves alone, by what the first that maps each declares it as. */
    private static Map<String, Own> own(List<ClassMapping> sets) {
        Map<String, Own> out = new LinkedHashMap<>();
        for (ClassMapping set : sets) {
            if (set instanceof ClassMapping.Relational r) {
                for (PropertyMapping line : r.propertyMappings()) {
                    if (line instanceof PropertyMapping.LocalProperty local) {
                        out.putIfAbsent(local.propertyName(), new Own(local.type(), local.multiplicity()));
                    }
                }
            } else {
                ownOfPure(set).forEach(out::putIfAbsent);
            }
        }
        return out;
    }

    /** {@link #own} of a set mapped in Pure: a model-to-model one, or one over a relation's function. */
    static Map<String, Own> ownOfPure(ClassMapping set) {
        Map<String, Own> out = new LinkedHashMap<>();
        if (set instanceof ClassMapping.Pure p) {
            for (ClassMapping.Pure.PropertyBinding line : p.propertyBindings()) {
                if (line.local() && line.localType() != null) {
                    out.putIfAbsent(line.propertyName(), Own.of(line.localType()));
                }
            }
        } else if (set instanceof ClassMapping.RelationFunction rf) {
            for (ClassMapping.RelationFunction.Col line : rf.columns()) {
                if (line.local() && line.localType() != null) {
                    out.putIfAbsent(line.property(), Own.of(line.localType()));
                }
            }
        }
        return out;
    }

    /** A line's condition, and the sets it goes between, by the condition's objects. */
    private record Line(Condition condition, List<Set<String>> sets) {
    }

    /** Whether two properties are one column in each of {@code sets}, and in each set that extends one and so has its
     *  lines. */
    private static boolean oneColumn(String a, String b, Set<String> sets, ResolvedMapping md) {
        List<String> named = List.copyOf(sets);
        List<Map<String, String>> columns = java.util.stream.Stream.concat(md.classMappings().stream(),
                md.includedSets().values().stream()).filter(set -> !(set instanceof ClassMapping.Union)
                        && (sets.contains(ResolvedMapping.idOf(set))
                                || md.extendedMember(named, ResolvedMapping.idOf(set)) >= 0))
                .map(AssociationConditions::columns).toList();
        return !columns.isEmpty() && columns.stream().allMatch(of -> of.get(a) != null && of.get(a).equals(of.get(b)));
    }

    private static Map<String, String> columns(ClassMapping set) {
        Map<String, String> out = new HashMap<>();
        if (set instanceof ClassMapping.Relational r) {
            for (PropertyMapping line : r.propertyMappings()) {
                PropertyMapping body = line instanceof PropertyMapping.LocalProperty local ? local.body() : line;
                if (body instanceof PropertyMapping.Column column) {
                    out.putIfAbsent(line.propertyName(), column.column());
                }
            }
        } else if (set instanceof ClassMapping.RelationFunction rf) {
            for (ClassMapping.RelationFunction.Col line : rf.columns()) {
                if (line.column() != null) {
                    out.putIfAbsent(line.property(), line.column());
                }
            }
        }
        return out;
    }

    // ---- the lines of one association state one condition --------------------------------------------------------

    /** The condition of a cross-store association, its function being one for both directions: that of its lines which is
     *  every other's too over the sets the other names. It stays as its line writes it, its operands in the author's order. */
    private static Condition one(List<Line> lines, String association, ResolvedMapping md) {
        return lines.stream().map(Line::condition).filter(c -> lines.stream().allMatch(line -> same(
                line.condition().written(), line.condition(), c.written(), c, line.sets(), md))).findFirst()
                .orElseThrow(() -> new UnsupportedMappingException("XStore association '" + association
                        + "' has direction-specific conditions; a single shared predicate is required for now (mapping="
                        + md.qualifiedName() + ")"));
    }

    /** Which object of {@code condition} {@code value} is, 0 or 1; -1 where it is neither. */
    private static int object(ValueSpecification value, Condition condition) {
        return !(value instanceof Variable v) ? -1 : v.name().equals(condition.first().variable()) ? 0
                : v.name().equals(condition.second().variable()) ? 1 : -1;
    }

    /** Whether {@code a} and {@code b} are one condition: the same expression over the same objects, but for the order of
     *  the operands of an equality, a conjunction or a disjunction, which commute (the two lines write one predicate
     *  with {@code $this} and {@code $that} exchanged, {@code $this.id == $that.firmId} and {@code $this.firmId ==
     *  $that.id}, and may order its conjuncts differently). Two properties of an object that are one
     *  column in every one of its {@code sets} are one. */
    private static boolean same(ValueSpecification a, Condition ofA, ValueSpecification b, Condition ofB,
            List<Set<String>> sets, ResolvedMapping md) {
        if (a instanceof Variable va && b instanceof Variable vb) {
            int object = object(va, ofA);
            return object == object(vb, ofB) && (object >= 0 || va.name().equals(vb.name()));
        }
        if (a instanceof AppliedProperty pa && b instanceof AppliedProperty pb) {
            int object = object(pa.receiver(), ofA);
            return same(pa.receiver(), ofA, pb.receiver(), ofB, sets, md) && (pa.property().equals(pb.property())
                    || object >= 0 && oneColumn(pa.property(), pb.property(), sets.get(object), md));
        }
        if (a instanceof AppliedFunction fa && b instanceof AppliedFunction fb) {
            List<ValueSpecification> pa = fa.parameters();
            List<ValueSpecification> pb = fb.parameters();
            if (!fa.function().equals(fb.function()) || pa.size() != pb.size()) {
                return false;
            }
            return each(pa, ofA, pb, ofB, sets, md) || pa.size() == 2 && commutes(fa)
                    && same(pa.get(0), ofA, pb.get(1), ofB, sets, md) && same(pa.get(1), ofA, pb.get(0), ofB, sets, md);
        }
        if (a instanceof PureCollection ca && b instanceof PureCollection cb) {
            return each(ca.values(), ofA, cb.values(), ofB, sets, md);
        }
        if (a instanceof LambdaFunction la && b instanceof LambdaFunction lb) {
            return la.parameters().equals(lb.parameters()) && each(la.body(), ofA, lb.body(), ofB, sets, md);
        }
        return a.equals(b);
    }

    private static boolean commutes(AppliedFunction call) {
        return ResolvedNames.names(call, Pure.EQUAL__ANY_MANY__ANY_MANY.qualifiedName())
                || ResolvedNames.names(call, Pure.AND__BOOLEAN_1__BOOLEAN_1.qualifiedName())
                || ResolvedNames.names(call, Pure.OR__BOOLEAN_1__BOOLEAN_1.qualifiedName());
    }

    private static boolean each(List<ValueSpecification> a, Condition ofA, List<ValueSpecification> b, Condition ofB,
            List<Set<String>> sets, ResolvedMapping md) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!same(a.get(i), ofA, b.get(i), ofB, sets, md)) {
                return false;
            }
        }
        return true;
    }
}
