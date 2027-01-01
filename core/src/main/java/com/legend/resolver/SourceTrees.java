// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.resolver;

import com.legend.builtin.Pure;
import com.legend.compiler.element.HeldConstraint;
import com.legend.compiler.element.MilestoningStrategy;
import com.legend.compiler.element.Property;
import com.legend.compiler.element.TypedConstraint;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.ConstraintReads;
import com.legend.compiler.spec.typed.TypedCDate;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedGraphFetch;
import com.legend.compiler.spec.typed.TypedGraphTree;
import com.legend.compiler.spec.typed.TypedGraphTree.Place;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedSubst;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.compiler.spec.typed.VarUse;
import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;
import com.legend.resolver.SourceQueries.Cannot;
import com.legend.resolver.SourceQueries.Env;
import com.legend.resolver.SourceQueries.Mapped;
import com.legend.resolver.SourceQueries.NotHere;
import com.legend.resolver.SourceQueries.Plain;
import com.legend.resolver.SourceQueries.Val;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The tree of a graph fetch of a class mapped in Pure, written over the class its set maps from, as
 * {@link SourceQueries} writes the query around it: a node whose line passes on a property of the source is the
 * source's own node; any other holds the value its line is, objects as a serialize of their own.
 */
final class SourceTrees {

    private final SourceQueries queries;
    private final ClassSources sources;

    SourceTrees(SourceQueries queries, ClassSources sources) {
        this.queries = queries;
        this.sources = sources;
    }

    /** A tree written over a set's source, and the rules its objects are checked by, null for none. */
    private record Tree(List<TypedGraphTree> nodes, @com.legend.base.Nullable List<TypedGraphTree.Rule> rules) {}

    /** {@code s} over the source. */
    TypedSpec serialize(TypedSerialize s, Env env) {
        TypedGraphFetch fetch = s.source() instanceof TypedGraphFetch gf ? gf : null;
        Val of = queries.eval(StoreResolver.serializedChain(s), env);
        TypedSpec objects = SourceQueries.base(of);
        if (fetch == null && !(Type.asClassType(objects.info().type()) instanceof Type.ClassType)) {
            // a list of values an earlier layer wrote
            return new TypedSerialize(objects, s.tree(), s.config(), s.info(), s.readThroughExecuteValues());
        }
        boolean checked = fetch != null && fetch.checked();
        List<TypedGraphTree.Rule> given = fetch == null ? null : fetch.rules();
        if (checked && given == null && of instanceof Plain
                && queries.ofPure(() -> tree(s.tree(), of, null, null)) != null) {
            throw new NotHere();
        }
        Tree tree = tree(s.tree(), of, checked && of instanceof Mapped ? CheckedObject.root() : null, given);
        if (checked && given == null && of instanceof Mapped made) {
            tree = withSource(tree, made, filtered(StoreResolver.serializedChain(s), made));
        }
        String as = fetch != null && fetch.as() != null ? fetch.as() : of instanceof Mapped m ? m.set().classFqn() : null;
        return new TypedSerialize(new TypedGraphFetch(objects, tree.nodes(), objects.info(), checked, as, tree.rules()),
                tree.nodes(), s.config(), s.info(), s.readThroughExecuteValues());
    }

    /** The objects {@code m}, each written with the values its set gives one. */
    TypedSpec values(Mapped m) {
        Tree tree = tree(values(m.set()), m, null, null);
        TypedSpec objects = m.base();
        return new TypedSerialize(new TypedGraphFetch(objects, tree.nodes(), objects.info(), false, m.set().classFqn(),
                null), tree.nodes(), Optional.empty(), ExprType.one(Type.Primitive.STRING));
    }

    /** {@code nodes}, a tree of the objects {@code of}, written over the class they are read from. They are checked by
     *  {@code given}, the rules an earlier layer wrote, where there are any; else by {@code object}, the constraints of
     *  their class; by nothing where both are null. */
    private Tree tree(List<TypedGraphTree> nodes, Val of, @com.legend.base.Nullable CheckedObject object,
            @com.legend.base.Nullable List<TypedGraphTree.Rule> given) {
        if (of instanceof Plain p && p.by() == null) {
            return new Tree(nodes, given);
        }
        if (given != null || object == null || !(of instanceof Mapped m)) {
            return new Tree(nodes.stream().map(t -> t.value() != null ? again(t, of) : of instanceof Mapped set
                    ? node(t, set, null) : asItIs(t, (Plain) of)).toList(),
                    given == null ? null : given.stream().map(r -> again(r, of)).toList());
        }
        List<TypedGraphTree> out = new ArrayList<>();
        String cls = m.set().classFqn();
        CheckedObject.Checks checks = object.checks(cls, nodes, sources.ctx(), sources::constraintBodies);
        for (TypedGraphTree t : nodes) {
            if (t.value() != null) {
                out.add(again(t, of));
                continue;
            }
            CheckedObject below = object.child(cls, t.property(), true, checks.read(), sources.ctx());
            String target = ConstraintReads.targetOf(cls, t.property(), sources.ctx());
            out.add(node(t, m, below != null && target != null
                    && CheckedObject.constrained(target, below.added(), t.children(), sources.ctx()) ? below : null));
        }
        out.addAll(onlyChecked(nodes, m, object, checks));
        return new Tree(out, checks.own().stream().map(c -> rule(c, m)).toList());
    }

    /** What the filters of {@code objects}, the query's own, read of the objects {@code of}, written over what those
     *  are made of. Nothing where that is no record: legend-engine makes every object of a record before it filters
     *  them, and so reads what a filter reads of a record, and filters a table's rows where they are. */
    private List<TypedGraphTree> filtered(TypedSpec objects, Mapped of) {
        if (!isOfRecords(queries.rowsOf(of))) {
            return List.of();
        }
        Holder made = new Holder(queries.madeBy(of), true, of.set().classFqn(), of.set().mappingFqn());
        ConstraintReads reads = ConstraintReads.heldBy(held(made));
        for (TypedSpec at = objects; !at.children().isEmpty(); at = at.children().get(0)) {
            if (at instanceof TypedFilter f) {
                ConstraintReads.read(f.predicate().parameters().get(0), f.predicate().body().get(0), List.of(reads));
            }
        }
        return tree(asked(reads, of.set().classFqn(), made), of, null, null).nodes();
    }

    /** Whether the objects that {@code rows} hold are, under every set that makes them, records of a JSON
     *  connection. */
    private static boolean isOfRecords(@com.legend.base.Nullable SourceRows rows) {
        return rows instanceof SourceRows.Made made ? isOfRecords(made.from())
                : rows instanceof SourceRows.Together lists
                        ? !lists.lists().isEmpty() && lists.lists().stream().allMatch(SourceTrees::isOfRecords)
                : rows instanceof SourceRows.One one && JsonSourceFrame.ofADocument(one.rows().pipeline());
    }

    /** An object of a source: the rows that hold it, where they are told; whether a JSON record holds it; its class,
     *  where that is known; and the mapping it is read in. */
    private record Holder(@com.legend.base.Nullable SourceRows rows, boolean record,
            @com.legend.base.Nullable String classFqn, String mapping) {}

    /** What holds the objects that {@code property} leads to from the one {@code of} holds, read of it as
     *  {@code as}, which tells the class of a property that a class under the object's own adds. They are a JSON
     *  record's where a document in a column of a table's row holds them, where the rows that hold them are a
     *  document's, or, of rows that are not told, where their owner is a record that holds the property: not the
     *  rows a join leads to. The lines of a class do not tell what its rows have of a class under it. */
    private Holder behind(Holder of, String property, @com.legend.base.Nullable String as) {
        var ctx = sources.ctx();
        String own = of.classFqn();
        boolean ownHas = own != null && ctx.findProperty(own, property).isPresent();
        String cls = ownHas ? own : as != null && ctx.findProperty(as, property).isPresent() ? as : null;
        if (cls == null) {
            return new Holder(null, of.record(), null, of.mapping());
        }
        String target = ConstraintReads.targetOf(cls, property, ctx);
        SourceRows rows = ownHas ? of.rows() : null;
        SourceRows below = rows == null || target == null ? null : queries.behind(rows, property);
        boolean told = below != null && !(below instanceof SourceRows.NotTold);
        boolean record = isInAColumn(rows, property)
                || (told ? isOfRecords(below) : of.record() && JsonSourceFrame.holds(ctx, of.mapping(), cls, property));
        return new Holder(told ? below : null, record, target, of.mapping());
    }

    /** {@code of}, for what is read of its object. A line reads what a record holds along a path as one value of its
     *  own name. */
    private ConstraintReads.Held held(Holder of) {
        return new ConstraintReads.Held() {
            @Override public boolean aRecord() {
                return of.record();
            }

            @Override public ConstraintReads.Held behind(String name, @com.legend.base.Nullable String as) {
                List<RowReads.Step> path = RowReads.heldAt(name);
                List<String> steps = path == null || path.isEmpty() ? List.of(name)
                        : path.stream().map(RowReads.Step::property).toList();
                Holder at = of;
                for (int i = 0; i < steps.size(); i++) {
                    at = SourceTrees.this.behind(at, steps.get(i), i == 0 ? as : null);
                }
                return held(at);
            }
        };
    }

    /** {@code tree}, written over the objects a set makes its own of, with each one's source: the object it was made of,
     *  holding what the tree's nodes and rules read of it, what {@code more} reads and what the set's filter reads, by
     *  their names. It is not checked: nothing of its class's constraints is in it. */
    private Tree withSource(Tree tree, Mapped of, List<TypedGraphTree> more) {
        String from = of.set().from().fqn();
        SourceRows rows = queries.rowsOf(of);
        // a table's row shows its own class's values as they are read outside a match, and a record more
        Holder source = new Holder(rows, isOfRecords(rows), from, of.set().mappingFqn());
        ConstraintReads read = ConstraintReads.heldBy(held(source));
        read(tree.nodes(), tree.rules(), List.of(read));
        read(more, null, List.of(read));
        for (TypedSpec set = of.set().extent(); set instanceof TypedFilter f; set = f.source()) {
            ConstraintReads.read(f.predicate().parameters().get(0), f.predicate().body().get(0), List.of(read));
        }
        // a line reads what a record holds along a path as one value of its own name
        ConstraintReads reads = read.byProperties(name -> {
            List<RowReads.Step> path = RowReads.heldAt(name);
            return path == null ? List.of(name) : path.stream().map(RowReads.Step::property).toList();
        });
        TypedVariable v = one(of);
        List<TypedGraphTree> nodes = new ArrayList<>(tree.nodes());
        nodes.add(TypedGraphTree.of("source", over(v, v), null, asked(reads, from, source).stream()
                .map(t -> isInAColumn(rows, t.property()) ? ofAColumn(t, of) : t).toList())
                .written(null, null, Place.SOURCE));
        return new Tree(nodes, tree.rules());
    }

    /** Whether {@code rows}, a table's, hold what {@code property} of their objects leads to as a document in a
     *  column: a record's own rows hold all it has. */
    private static boolean isInAColumn(@com.legend.base.Nullable SourceRows rows, String property) {
        return rows instanceof SourceRows.One one && !JsonSourceFrame.ofADocument(one.rows().pipeline())
                && one.rows().bindings().containsKey(document(property));
    }

    private static String document(String property) {
        return RowReads.held(List.of(new RowReads.Step(property, false)));
    }

    /** {@code t}, a node of the objects {@code of} are made of, whose property a document in a column of their rows
     *  holds: the document's object is a step from the row, and the node holds the graph of what that step leads to. */
    private TypedGraphTree ofAColumn(TypedGraphTree t, Mapped of) {
        Property property = sources.ctx().findProperty(of.set().from().fqn(), t.property()).orElseThrow();
        TypedVariable v = one(of);
        TypedSpec objects = new TypedPropertyAccess(v, document(t.property()),
                new ExprType(property.type(), property.multiplicity()));
        return TypedGraphTree.of(t.property(), over(v, new TypedSerialize(new TypedGraphFetch(objects, t.children(),
                objects.info(), false, null, null), t.children(), Optional.empty(),
                new ExprType(Type.Primitive.STRING, property.multiplicity()))), null, List.of());
    }

    /** Record in each of {@code of} what {@code nodes} and {@code rules}, written over the objects they tell of, read
     *  of them. */
    private static void read(List<TypedGraphTree> nodes, @com.legend.base.Nullable List<TypedGraphTree.Rule> rules,
            List<ConstraintReads> of) {
        for (TypedGraphTree.Rule r : rules == null ? List.<TypedGraphTree.Rule>of() : rules) {
            read(r.predicate(), of);
            if (r.message() != null) {
                read(r.message(), of);
            }
        }
        for (TypedGraphTree t : nodes) {
            TypedLambda value = t.value();
            String as = t.subTypeFqn();
            if (as != null && value == null) {
                // a node of a class under its object's own is no step: the same object, read as that class
                for (TypedGraphTree held : t.children()) {
                    read(held.children(), held.rules(), of.stream().map(o -> o.childAs(held.property(), as)).toList());
                }
                continue;
            }
            if (t.place() == Place.SOURCE) {
                continue;
            }
            if (value == null) {
                read(t.children(), t.rules(), of.stream().map(o -> o.child(t.property())).toList());
            } else if (GraphEmission.ownObject(value)) {
                read(t.children(), t.rules(), of);
            } else if (value.body().get(0) instanceof TypedSerialize s && s.source() instanceof TypedGraphFetch f) {
                read(f.tree(), f.rules(), ConstraintReads.read(value.parameters().get(0), f.source(), of));
            } else {
                read(t.children(), t.rules(), read(value, of));
            }
        }
    }

    private static List<ConstraintReads> read(TypedLambda value, List<ConstraintReads> of) {
        return ConstraintReads.read(value.parameters().get(0), value.body().get(0), of);
    }

    /** What is read of an object of {@code classFqn}, as a tree of the properties it holds: {@code reads}, by their
     *  names. Of {@code records}, a JSON record's object, what the class does not hold, and a class under it that the
     *  object was read as does, is under that class's node, one of a source: a record shows it where it says it is of
     *  that class, as legend-engine's source does. A table's row has no such node. {@code of} holds the object. */
    private List<TypedGraphTree> asked(ConstraintReads reads, String classFqn, Holder of) {
        List<TypedGraphTree> out = new ArrayList<>();
        Map<String, Set<String>> under = new TreeMap<>();
        for (String property : reads.children().keySet()) {
            if (reads.dated(property)) {
                continue;
            }
            if (sources.ctx().findProperty(classFqn, property).isPresent()) {
                held(reads, classFqn, property, out, of);
                continue;
            }
            // a record's source that left out what was read of it would not say so
            if (of.record() && reads.readAs(property).stream()
                    .noneMatch(as -> sources.ctx().findProperty(as, property).isPresent())) {
                throw new Cannot("'" + property + "' of an object of '" + classFqn + "' that its checked source cannot"
                        + " show (no class it was read as has it)");
            }
            for (String as : of.record() ? reads.readAs(property) : Set.<String>of()) {
                if (sources.ctx().subtree(classFqn).contains(as)) {
                    under.computeIfAbsent(as, c -> new TreeSet<>()).add(property);
                }
            }
        }
        // an object of a class is of every class above it: the lowest class it is of says all it shows
        List<String> lowestFirst = under.keySet().stream().sorted(Comparator.comparingLong((String c) ->
                under.keySet().stream().filter(above -> sources.ctx().isSubtype(c, above)).count()).reversed()).toList();
        for (String as : lowestFirst) {
            List<TypedGraphTree> shown = new ArrayList<>();
            under.forEach((above, properties) -> {
                if (sources.ctx().isSubtype(as, above)) {
                    properties.forEach(property -> held(reads, as, property, shown, of));
                }
            });
            if (!shown.isEmpty()) {
                out.add(new TypedGraphTree("->subType", shown, null, List.of(), false, as, null, null, null,
                        Place.SOURCE));
            }
        }
        return out;
    }

    /** Adds to {@code out} the node of {@code property}, one that an object of {@code classFqn}, which {@code of}
     *  holds, holds. */
    private void held(ConstraintReads reads, String classFqn, String property, List<TypedGraphTree> out, Holder of) {
        if (!(sources.ctx().findProperty(classFqn, property).orElse(null) instanceof Property.Stored)) {
            return;
        }
        String target = ConstraintReads.targetOf(classFqn, property, sources.ctx());
        List<TypedGraphTree> below = target == null ? List.of()
                : asked(reads.childOrNone(property), target, behind(of, property, classFqn));
        // no fetch writes an object with nothing in it, as legend-engine writes one that nothing is read of
        if ((target == null || !below.isEmpty()) && out.stream().noneMatch(t -> t.property().equals(property))) {
            out.add(new TypedGraphTree(property, below));
        }
    }

    /** The objects only the constraints read: their defects are answered, their values are not. */
    private List<TypedGraphTree> onlyChecked(List<TypedGraphTree> nodes, Mapped of, CheckedObject object,
            CheckedObject.Checks checks) {
        ClassSources.PureSet set = of.set();
        List<TypedGraphTree> out = new ArrayList<>();
        for (var read : checks.read().children().entrySet()) {
            String property = read.getKey();
            CheckedObject child = nodes.stream().anyMatch(t -> t.property().equals(property)) ? null
                    : object.child(set.classFqn(), property, false, checks.read(), sources.ctx());
            String target = ConstraintReads.targetOf(set.classFqn(), property, sources.ctx());
            if (child == null || target == null
                    || !CheckedObject.constrained(target, read.getValue(), List.of(), sources.ctx())) {
                continue;
            }
            if (checks.read().dated(property)) {
                throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "a checked graph fetch of '"
                        + set.classFqn() + "' whose constraints read '" + property + "' at a date of their own");
            }
            TypedGraphTree built = node(new TypedGraphTree(property, List.of()), of, child);
            if (!ruled(built)) {
                continue;
            }
            if (child.shared()) {
                throw new NotImplementedException(CatalogFeature.GRAPH_FETCH,
                        "a checked graph fetch whose constraints read '" + property + "' of '" + set.classFqn()
                                + "', where two objects may have the same one");
            }
            out.add(built.written(built.valueClass(), built.rules(), Place.DEFECTS));
        }
        return out;
    }

    /** Whether a rule checks an object of {@code node}, or one below it: those a step leads to are in its value. */
    private static boolean ruled(TypedGraphTree node) {
        return ruled(node.rules(), node.children()) || node.value() != null
                && node.value().body().get(0) instanceof TypedSerialize s && s.source() instanceof TypedGraphFetch f
                && ruled(f.rules(), f.tree());
    }

    private static boolean ruled(@com.legend.base.Nullable List<TypedGraphTree.Rule> rules, List<TypedGraphTree> nodes) {
        return rules != null && !rules.isEmpty() || nodes.stream().anyMatch(SourceTrees::ruled);
    }

    /** One of the objects {@code of}, as a node's value or a rule reads it. */
    private TypedVariable one(Val of) {
        TypedVariable v = new TypedVariable(queries.unused(), ExprType.one(of instanceof Mapped m ? m.set().from()
                : SourceQueries.base(of).info().type()));
        queries.isOneOf(v, SourceQueries.base(of));
        return v;
    }

    private TypedGraphTree.Rule rule(HeldConstraint check, Mapped of) {
        TypedConstraint con = check.constraint();
        return new TypedGraphTree.Rule(con.name(), con.externalId().orElse(null),
                con.level() == TypedConstraint.EnforcementLevel.WARN ? "Warn" : "Error", check.definer(),
                rule(con.predicateFqn(), of), con.messageFqn().map(f -> rule(f, of)).orElse(null));
    }

    /** A constraint's function of an object a set makes, over the object it makes it of. The versions of a dated class
     *  are not all read at one date. */
    private TypedLambda rule(String constraint, Mapped of) {
        ClassSources.Derived d = sources.constraintBody(constraint);
        TypedVariable v = one(of);
        boolean versions = of.at() != null && of.at().isEmpty() && queries.datesOf(of.set().classFqn()) != null;
        return over(v, queries.plain(d.body(), Env.MAPPING.with(d.thisVar(),
                new Mapped(v, of.set(), versions ? null : of.at(), of.rows()))));
    }

    /** A rule an earlier layer wrote, read through the next mapping. */
    private TypedGraphTree.Rule again(TypedGraphTree.Rule r, Val of) {
        TypedLambda message = r.message();
        return new TypedGraphTree.Rule(r.id(), r.externalId(), r.level(), r.definer(), again(r.predicate(), of),
                message == null ? null : again(message, of));
    }

    private TypedLambda again(TypedLambda l, Val of) {
        TypedVariable v = one(of);
        return over(v, queries.plain(l.body().get(0), Env.LAYER.with(l.parameters().get(0), of.seen(v))));
    }

    /** A node an earlier layer wrote: its value, read through the next mapping. A source that this mapping makes is
     *  written as an object of its class is in a fetch that is not checked, and has a source of its own. */
    private TypedGraphTree again(TypedGraphTree t, Val of) {
        TypedLambda l = Objects.requireNonNull(t.value());
        TypedVariable v = one(of);
        Val value = queries.eval(l.body().get(0), Env.LAYER.with(l.parameters().get(0), of.seen(v)));
        Tree below = t.place() == Place.SOURCE && t.rules() == null && value instanceof Mapped made
                ? withSource(new Tree(tree(t.children(), made, null, null).nodes(), List.of()),
                        made, List.of())
                : tree(t.children(), value, null, t.rules());
        return written(t.property(), v, value, t.valueClass(), below, t.place(),
                l.functionType().result().multiplicity());
    }

    /** {@code t}, a node of a set's class, of the source's object. {@code under}: what its objects are checked as, null
     *  for nothing. */
    private TypedGraphTree node(TypedGraphTree t, Mapped of, @com.legend.base.Nullable CheckedObject under) {
        if (t.subTypeFqn() != null) {
            throw new Cannot("a subtype's tree");
        }
        TypedVariable v = one(of);
        List<TypedSpec> passed = isStated(t) ? List.of() : queries.passed(of.set(), of.at(), t.property());
        return held(t, v, property(t, of.seen(v), passed), of.set().classFqn(), passed, under);
    }

    /** {@code t}, a node of an object {@code of} that is read as it is: as it was, unless it leads to objects of a set
     *  mapped in Pure, or a node below it does. */
    private TypedGraphTree asItIs(TypedGraphTree t, Plain of) {
        TypedGraphTree led = queries.ofPure(() -> {
            TypedVariable v = one(of);
            String owner = ((Type.ClassType) Objects.requireNonNull(Type.asClassType(v.info().type()))).fqn();
            if (t.subTypeFqn() != null) {
                Tree below = tree(t.children(), of.seen(new TypedVariable(v.name(),
                        ExprType.one(new Type.ClassType(t.subTypeFqn())))), null, t.rules());
                return new TypedGraphTree(t.property(), below.nodes());
            }
            Val to = queries.linked(of.seen(v), t.property(), t.args(), t.sweep());
            ClassSources.Derived d = to != null ? null : sources.derived(owner, t.property(), t.args().size());
            Val value = d == null ? to : derived(d, t, of.seen(v));
            if (value != null) {
                return held(t, v, value, owner, isStated(t) ? List.of() : queries.passed(owner, t.property()), null);
            }
            Property own = sources.ctx().findProperty(owner, t.property()).orElse(null);
            if (own != null && queries.isAnothers(of.seen(v), t.property())) {
                return nothing(own, t.alias() != null ? t.alias() : key(owner, t, isStated(t) ? List.of()
                        : queries.passed(owner, t.property())), v);
            }
            List<TypedGraphTree> below = own == null ? t.children() : tree(t.children(), of.seen(new TypedPropertyAccess(v,
                    t.property(), new ExprType(own.type(), own.multiplicity()))), null, null).nodes();
            return new TypedGraphTree(t.property(), below, t.alias(), t.args(), t.sweep(), null, null, t.valueClass(),
                    t.rules(), t.place());
        });
        if (led != null && t.subTypeFqn() != null) {
            throw new Cannot("a subtype's tree");
        }
        return led != null ? led : t;
    }

    private static boolean isStated(TypedGraphTree t) {
        return !t.args().isEmpty() || t.sweep();
    }

    /** {@code t}, a node of {@code owner}'s, that holds {@code value}, an expression over {@code v}, the object it is
     *  of. */
    private TypedGraphTree held(TypedGraphTree t, TypedVariable v, Val value, String owner, List<TypedSpec> passed,
            @com.legend.base.Nullable CheckedObject under) {
        String key = t.alias() != null ? t.alias() : key(owner, t, passed);
        Property property = sources.ctx().findProperty(owner, t.property()).orElse(null);
        if (value instanceof Plain p && SourceQueries.empty(p.n()) && property != null) {
            return nothing(property, key, v);
        }
        // a property of many holds a list, whatever its line gives
        Multiplicity as = !isStated(t) && property != null ? property.multiplicity()
                : SourceQueries.base(value).info().multiplicity();
        if (SourceQueries.madeIn(SourceQueries.base(value)) instanceof SourceQueries.Made each) {
            if (under != null || t.rules() != null && !t.rules().isEmpty()) {
                throw new Cannot(CatalogFeature.M2M_TARGET_INSTANTIATION, "the rules of the object that the line of '"
                        + t.property() + "' makes");
            }
            return made(t, key, v, value, each, as);
        }
        if (SourceQueries.makes(SourceQueries.base(value))) {
            throw new Cannot(CatalogFeature.M2M_TARGET_INSTANTIATION, "the object that the line of '" + t.property()
                    + "' builds");
        }
        if (value instanceof Mapped own) {
            Mapped m = own.seen(queries.apart(own.base()));
            return written(key, v, m, t.valueClass() != null ? t.valueClass() : m.set().classFqn(),
                    tree(t.children().isEmpty() ? values(m.set()) : t.children(), m, under, t.rules()), t.place(), as);
        }
        TypedSpec n = SourceQueries.base(value);
        if (Type.asClassType(n.info().type()) instanceof Type.ClassType) {
            return written(key, v, value, t.valueClass(), tree(t.children(), value, null, t.rules()), t.place(), as);
        }
        if (!t.children().isEmpty()) {
            throw new Cannot("a tree below a value of no class");
        }
        return written(key, v, new Plain(ofNone(n)), t.valueClass(), new Tree(List.of(), t.rules()), t.place(), as);
    }

    /** {@code t}, the node of the objects a line makes in place, {@code each}: one of each object they are made of,
     *  holding what it was given, read through the set that maps from its class where {@code value} is seen through
     *  one, and as it is where no set maps its class. */
    private TypedGraphTree made(TypedGraphTree t, String key, TypedVariable v, Val value, SourceQueries.Made each,
            Multiplicity as) {
        TypedSpec objects = v;
        TypedVariable x = v;
        TypedSpec made = each.made();
        TypedSpec where = each.where();
        if (each.objects() != null) {
            if (VarUse.reads(made, v.name()) || where != null && VarUse.reads(where, v.name())) {
                // a list's own node reads the list's objects alone
                throw new Cannot(CatalogFeature.M2M_TARGET_INSTANTIATION, "the objects that the line of '"
                        + t.property() + "' makes of a list and of the list's owner together");
            }
            objects = each.objects();
            x = new TypedVariable(Objects.requireNonNull(each.x()), ExprType.one(objects.info().type()));
        } else if (where != null) {
            x = new TypedVariable(queries.unused(), v.info());
            made = TypedSubst.apply(made, Map.of(v.name(), x));
            where = TypedSubst.apply(where, Map.of(v.name(), x));
        }
        if (where != null) {
            objects = new TypedFilter(objects, over(x, where), new ExprType(objects.info().type(),
                    each.objects() == null ? Multiplicity.Bounded.ZERO_ONE : Multiplicity.Bounded.ZERO_MANY),
                    each.objects() == null ? TypedFilter.Stamp.OF_A_SET : TypedFilter.Stamp.NONE);
        }
        objects = queries.apart(objects);
        if (x != v) {
            queries.isOneOf(x, objects);
        }
        List<TypedGraphTree> kids = new ArrayList<>();
        String cls = t.valueClass();
        if (value instanceof Mapped own) {
            Mapped one = own.seen(made);
            cls = cls != null ? cls : own.set().classFqn();
            for (TypedGraphTree c : t.children().isEmpty() ? values(own.set())
                    : ofAKnownClass(t.children(), own.set().classFqn())) {
                List<TypedSpec> at = isStated(c) ? List.of() : queries.passed(own.set(), own.at(), c.property());
                kids.add(held(c, x, property(c, one, at), own.set().classFqn(), at, null));
            }
        } else {
            String of = ((Type.ClassType) Objects.requireNonNull(Type.asClassType(made.info().type()))).fqn();
            Plain one = new Plain(made);
            for (TypedGraphTree c : ofAKnownClass(t.children(), of)) {
                ClassSources.Derived computed = sources.derived(of, c.property(), c.args().size());
                Property declared = computed != null ? null
                        : sources.ctx().findProperty(of, c.property()).orElseThrow();
                kids.add(held(c, x, declared == null ? derived(Objects.requireNonNull(computed), c, one)
                        : queries.madeWith(one, new TypedPropertyAccess(made, c.property(),
                                new ExprType(declared.type(), declared.multiplicity()))), of, List.of(), null));
            }
        }
        if (each.objects() != null && !(Type.asClassType(objects.info().type()) instanceof Type.ClassType)) {
            // values of no class are written as they are below, which the objects made of them are not
            throw new Cannot(CatalogFeature.M2M_TARGET_INSTANTIATION, "the objects that the line of '" + t.property()
                    + "' makes of a list of values that are no objects");
        }
        return written(key, v, new Plain(objects), cls, new Tree(kids, null), t.place(), as);
    }

    /** {@code nodes}, of an object a line makes, which is of {@code classFqn} and no class under it: a node of a class
     *  it is of holds the object's own nodes, and a node of another class holds nothing of it. */
    private List<TypedGraphTree> ofAKnownClass(List<TypedGraphTree> nodes, String classFqn) {
        List<TypedGraphTree> out = new ArrayList<>();
        for (TypedGraphTree t : nodes) {
            if (t.subTypeFqn() == null) {
                out.add(t);
            } else if (sources.ctx().isSubtype(classFqn, t.subTypeFqn())) {
                for (TypedGraphTree held : ofAKnownClass(t.children(), classFqn)) {
                    if (out.stream().noneMatch(o -> o.subTypeFqn() == null && o.property().equals(held.property())
                            && Objects.equals(o.alias(), held.alias()))) {
                        out.add(held);
                    }
                }
            }
        }
        return out;
    }

    /** What the node {@code t} holds, of {@code of}, one object of its set's; where it names no date, at {@code passed},
     *  those handed down to it. */
    private Val property(TypedGraphTree t, Mapped of, List<TypedSpec> passed) {
        ClassSources.PureSet set = of.set();
        TypedSpec e = queries.mapped(of, t.property());
        if (e != null) {
            return isStated(t) ? queries.at(of, t.property(), t.args(), t.sweep(), false) : queries.read(of, t.property());
        }
        ClassSources.Derived d = sources.derived(set.classFqn(), t.property(), t.args().size());
        if (d != null) {
            return derived(d, t, of);
        }
        TypedSpec date = queries.ownDate(of, t.property(), ExprType.one(Type.Primitive.DATE));
        Val to = date != null ? new Plain(date)
                : queries.linked(of, t.property(), isStated(t) ? t.args() : passed, t.sweep());
        return to != null ? to : queries.unmapped(of, t.property());
    }

    /** The qualified property {@code d} of the object {@code of}, given what the node {@code t} gives it. */
    private Val derived(ClassSources.Derived d, TypedGraphTree t, Val of) {
        Env env = Env.MAPPING.with(d.thisVar(), of);
        for (int i = 0; i < t.args().size(); i++) {
            env = env.with(d.params().get(i), new Plain(t.args().get(i)));
        }
        return queries.eval(d.body(), env);
    }

    /** The key a node is written under: a dated property read at the date handed down to it, under that date, as the
     *  graph of a table's objects writes it. */
    private String key(String classFqn, TypedGraphTree t, List<TypedSpec> passed) {
        Property p = sources.ctx().findProperty(classFqn, t.property()).orElse(null);
        if (!passed.isEmpty() && p != null && Type.asClassType(p.type()) instanceof Type.ClassType c) {
            TypedSpec date = passed.get(passed.size() == 2 && queries.datesOf(c.fqn()) != MilestoningStrategy.PROCESSING
                    ? 1 : 0);
            if (date instanceof TypedCDate cd) {
                return t.property() + "(%" + cd.value().canonicalText() + ")";
            }
        }
        // a qualified property's value is written under its call; its objects under its name
        boolean call = p instanceof Property.Derived && !(Type.asClassType(p.type()) instanceof Type.ClassType);
        return call || !t.args().isEmpty() ? GraphEmission.callKey(t) : t.property();
    }

    /** The tree of a class-typed node written with none: the values its set maps. */
    List<TypedGraphTree> values(ClassSources.PureSet set) {
        List<TypedGraphTree> out = new ArrayList<>();
        set.ctor().properties().forEach((k, v) -> {
            if (!(Type.asClassType(v.info().type()) instanceof Type.ClassType)
                    && sources.ctx().findProperty(set.classFqn(), k).isPresent()) {
                out.add(new TypedGraphTree(k, List.of()));
            }
        });
        return out;
    }

    /** {@code n}, a value a fetched object holds: what a call answers of no values, where the database answers no
     *  value, is what Pure answers, but for a number, which is none, as legend-engine has it over tables. */
    private TypedSpec ofNone(TypedSpec n) {
        TypedSpec now = n.mapChildren(this::ofNone);
        if (!(now instanceof TypedNativeCall c) || c.args().isEmpty() || !(c.args().get(0).info().multiplicity()
                instanceof Multiplicity.Bounded given) || given.lower() > 0) {
            return now;
        }
        TypedSpec none = Questions.ofNoValues(c, sources.ctx());
        return none == null || none.info().type() instanceof Type.Primitive p && p.isNumeric() ? now
                : Questions.orOfNone(now, none, new Callees(sources.ctx()));
    }

    /** The node of {@code value}, an expression over {@code v}, the source's object: the source's own node where the
     *  value is one of its properties, declared alike, and all below it is read off the rows that property reaches; a
     *  node of the object itself; else one that holds the value. {@code as}: how many values the node is declared to
     *  hold. */
    private TypedGraphTree written(String key, TypedVariable v, Val value, @com.legend.base.Nullable String cls,
            Tree below, Place at, Multiplicity as) {
        TypedSpec n = SourceQueries.base(value);
        TypedSpec read = Pipelines.unwrapToOne(n);
        List<TypedGraphTree> kids = below.nodes();
        List<TypedGraphTree.Rule> rules = below.rules();
        boolean one = isOne(as);
        if (read instanceof TypedPropertyAccess pa && pa.source() == v && RowReads.heldAt(pa.property()) == null
                && queries.rowsName(v, pa.property()) && (rules == null || rules.isEmpty())
                && SourceQueries.toOne(n) == one && SourceQueries.toOne(read) == one && declaresOne(pa) == one
                && kids.stream().allMatch(k -> isReadOffItsRows(k, value instanceof Mapped m ? m.rows() : null))) {
            return new TypedGraphTree(pa.property(), kids, key, List.of(), false, null, null, cls, rules, at);
        }
        if (read == v) {
            return TypedGraphTree.of(key, over(v, v, as), cls, kids).written(cls, rules, at);
        }
        ExprType text = new ExprType(Type.Primitive.STRING, as);
        if (!(Type.asClassType(n.info().type()) instanceof Type.ClassType)) {
            // (an earlier layer has written a list as one already)
            TypedSpec held = one || SourceQueries.toOne(n) || n instanceof TypedSerialize ? n
                    : new TypedSerialize(n, List.of(), Optional.empty(), text);
            return TypedGraphTree.of(key, over(v, held, as), cls, kids).written(cls, rules, at);
        }
        TypedSpec objects = new TypedSerialize(new TypedGraphFetch(n, kids, n.info(), false, cls, rules), kids,
                Optional.empty(), text);
        return TypedGraphTree.of(key, over(v, objects), cls, List.of()).written(cls, null, at);
    }

    private static boolean isOne(Multiplicity m) {
        return m instanceof Multiplicity.Bounded b && b.isToOne();
    }

    private boolean declaresOne(TypedPropertyAccess read) {
        return !(Type.asClassType(read.source().info().type()) instanceof Type.ClassType of)
                || sources.ctx().findProperty(of.fqn(), read.property()).filter(p -> !isOne(p.multiplicity())).isEmpty();
    }

    /** Whether {@code node} is read off the rows its owner's property reaches, those {@code rows} tell of, with no value
     *  computed of them: a plain node, one that holds nothing, and an object written under a key whose own nodes all
     *  are. */
    private static boolean isReadOffItsRows(TypedGraphTree node, @com.legend.base.Nullable SourceRows rows) {
        TypedLambda value = node.value();
        if (value == null) {
            return rows == null || rows.reach(node.property());
        }
        return value.body().get(0) instanceof TypedCollection c && c.elements().isEmpty()
                || GraphEmission.ownObject(value) && (node.rules() == null || node.rules().isEmpty())
                && node.children().stream().allMatch(k -> isReadOffItsRows(k, rows));
    }

    /** The node of {@code property}, whose line is {@code []}: no value, and no object whatever its tree. */
    private static TypedGraphTree nothing(Property property, String key, TypedVariable v) {
        Type type = Type.asClassType(property.type()) instanceof Type.ClassType ? Type.Primitive.STRING
                : property.type();
        return TypedGraphTree.of(key, over(v, new TypedCollection(List.of(), new ExprType(type,
                isOne(property.multiplicity()) ? Multiplicity.Bounded.ZERO_ONE : Multiplicity.Bounded.ZERO_MANY))), null,
                List.of());
    }

    private static TypedLambda over(TypedVariable v, TypedSpec body) {
        return over(v, body, body.info().multiplicity());
    }

    /** {@code body} over {@code v}, declared to answer {@code values}. */
    private static TypedLambda over(TypedVariable v, TypedSpec body, Multiplicity values) {
        return new TypedLambda(List.of(v.name()), List.of(body), ExprType.one(new Type.FunctionType(
                List.of(new Type.Param(v.info().type(), v.info().multiplicity())),
                new Type.Param(body.info().type(), values))));
    }
}
