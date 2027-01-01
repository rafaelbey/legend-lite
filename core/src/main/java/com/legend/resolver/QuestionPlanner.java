// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.builtin.Comparisons;
import com.legend.builtin.Pure;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedGraphFetch;
import com.legend.compiler.spec.typed.TypedGraphTree;
import com.legend.compiler.spec.typed.TypedJoinSlot;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSerializeGraph;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedSubQuery;
import com.legend.compiler.spec.typed.TypedSubst;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;
import com.legend.model.ClassMapping;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.UnaryOperator;

/**
 * Plans the questions a query asks about other objects ({@link Questions}), each as a query of its own over the rows
 * its first step leads to from the row it is asked of. The resolver resolves that query as it does any; what it reads
 * of the row around is left as values to be filled in ({@link TypedSubQuery}).
 */
final class QuestionPlanner {

    /** What a row that holds one value of a list is asked for it by. */
    private static final String VALUE = "$value";
    /** What the name begins with that a question's own objects are read by. */
    private static final String EXTENT = "$extent:";

    private final ModelContext ctx;
    private final ClassSources sources;
    private final AssociationJoins joins;
    private final Callees callees;
    private final IntSupplier fresh;
    private final BiFunction<TypedSpec, StoreResolver.Context, TypedSpec> resolved;
    private final BiFunction<TypedSpec, StoreResolver.Context, TypedSpec> onTheRow;
    private final Questions questions;
    /** The rows each question is over, by the name its extent carries. */
    private final Map<String, Rows> extents = new HashMap<>();
    /** Those of a question with one answer whatever their order. */
    private final Set<String> inAnyOrder = new LinkedHashSet<>();
    /** The enclosing queries' rows, by the variable each is read by. */
    private final Map<String, Place> enclosing = new LinkedHashMap<>();
    /** The names of the places in the questions around the one being planned. */
    private final Set<String> placesAround = new LinkedHashSet<>();

    /** {@code resolved}: a query, resolved in a context; {@code onTheRow}: an expression as the row that holds every
     *  object it reads works it out. */
    QuestionPlanner(ModelContext ctx, ClassSources sources, AssociationJoins joins, Callees callees, IntSupplier fresh,
            BiFunction<TypedSpec, StoreResolver.Context, TypedSpec> resolved,
            BiFunction<TypedSpec, StoreResolver.Context, TypedSpec> onTheRow) {
        this.ctx = ctx;
        this.sources = sources;
        this.joins = joins;
        this.callees = callees;
        this.fresh = fresh;
        this.resolved = resolved;
        this.onTheRow = onTheRow;
        this.questions = new Questions(ctx, callees, placesAround);
    }

    /** A class's rows, with the dates its navigations are read at. */
    record Rows(ClassSource of, TemporalFrame dates) {}

    /** {@code chain} with the questions its lambdas ask taken out of them. */
    TypedSpec taken(TypedSpec chain) {
        return questions.taken(chain, enclosing.keySet());
    }

    /** The rows of the question whose objects {@code all} are; null where they are a class's own. */
    @Nullable Rows extent(TypedGetAll all) {
        return all.setId() == null ? null : extents.get(all.setId());
    }

    /** Whether {@code all} are the objects a question asks about, read by the name they are given here. */
    static boolean holds(TypedGetAll all) {
        return all.setId() != null && all.setId().startsWith(EXTENT);
    }

    /** Whether the question whose objects {@code all} are has one answer whatever their order. */
    boolean isInAnyOrder(TypedGetAll all) {
        return inAnyOrder.contains(Objects.requireNonNull(all.setId()));
    }

    /** {@code ops} over {@code rows} with every question in their lambdas planned. */
    List<TypedSpec> planned(List<TypedSpec> ops, ClassSource rows, TemporalFrame dates, StoreResolver.Context context) {
        return ops.stream().map(op -> planned(op, rows, dates, context)).toList();
    }

    TypedSpec planned(TypedSpec op, ClassSource rows, TemporalFrame dates, StoreResolver.Context context) {
        return op.mapChildren(c -> c instanceof TypedLambda l && l.parameters().size() == 1
                ? planned(l, new Rows(rows, dates), context) : c);
    }

    /** Refuses a value fetched objects hold, one of the planned {@code values}, made of a list other rows hold that no
     *  question asks for: joined to those rows, an object would be as many as its list is long. */
    void requireAskedLists(TypedSpec values, ClassSource rows, TemporalFrame dates, StoreResolver.Context context) {
        for (TypedSpec c : values.children()) {
            if (c instanceof TypedLambda l && l.parameters().size() == 1) {
                Place own = new Place(new TypedVariable(l.parameters().get(0),
                        ExprType.one(l.functionType().params().get(0).type())), new Rows(rows, dates), null, false);
                l.body().forEach(b -> requireAskedLists(b, Map.of(l.parameters().get(0), own), false, context));
            }
        }
    }

    /** {@code ofItsRows}: {@code n} stands in a list, or in what a value is mapped to. A list told to be one value is
     *  read as that value. */
    private void requireAskedLists(TypedSpec n, Map<String, Place> row, boolean ofItsRows,
            StoreResolver.Context context) {
        if (n instanceof TypedSubQuery) {
            return;
        }
        if (ofItsRows && Questions.isRead(n) && n.info().multiplicity().isMany()
                && at(Questions.readOf(n), row, context) instanceof Place from && leads(from.of(), n, context) != null) {
            throw new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a value a fetched object holds,"
                    + " worked out of its list '" + Questions.propertyOf(n) + "' and of a value of its own, is not"
                    + " supported yet");
        }
        boolean below = (ofItsRows || n instanceof TypedSerialize)
                && !(n instanceof TypedNativeCall c && Pure.isToOneCall(c.callee().qualifiedName()));
        n.children().forEach(c -> requireAskedLists(c, row, below || n instanceof TypedMap m && c == m.mapper(),
                context));
    }

    /** The projection {@code top} of rows whose object, which {@code last} leads to, may not be there: each value a
     *  function of it where it is. */
    TypedSpec whereThere(TypedSpec top, LastStep last) {
        Leads leads = Objects.requireNonNull(leads(last.from(), last.step(), last.context()));
        return top.mapChildren(c -> c instanceof TypedLambda l && l.parameters().size() == 1
                && Type.asClassType(l.functionType().params().get(0).type()) instanceof Type.ClassType of
                        ? l.mapChildren(b -> isOf(b, l.parameters().get(0)) ? b : questions.whereThere(
                                isThere(new TypedVariable(l.parameters().get(0), ExprType.one(of)), leads), b)) : c);
    }

    /** Whether {@code n} is the object {@code var} itself, or a plain read of it: nothing where that is not there. */
    private static boolean isOf(TypedSpec n, String var) {
        return Substitution.pathOf(n, var) != null || Type.asClassType(n.info().type()) instanceof Type.ClassType;
    }

    /** The step that leads to the objects a query's rows end at, and the rows it leaves. */
    record LastStep(Rows from, TypedSpec step, StoreResolver.Context context) {

        /** {@code read}, the step a query takes from {@code rows}. */
        static LastStep of(ClassSource rows, TemporalFrame dates, TypedSpec read, StoreResolver.Context context) {
            return new LastStep(new Rows(rows, dates), Questions.replaced(read, Questions.readOf(read),
                    new TypedVariable("_from", ExprType.one(new Type.ClassType(rows.classFqn())))), context);
        }
    }

    /** An object a query reads: {@code of} is what it is read through, {@code row} names the row its columns are in,
     *  and {@code there} is true where that row is there; null where it always is. {@code whole}: the row has every
     *  table it will have joined to it, so nothing is read of the objects it leads to. */
    private record Place(TypedSpec row, Rows of, @Nullable TypedSpec there, boolean whole) {}

    /** {@code condition} on {@code rows}, and on the row {@code around} their list is read of, with every question it asks
     *  planned. */
    TypedLambda planned(TypedLambda condition, ClassSource rows, TemporalFrame dates,
            @Nullable ClassSource around, TemporalFrame aroundDates) {
        Map<String, Place> row = new LinkedHashMap<>();
        if (around != null) {
            Rows of = new Rows(around, aroundDates);
            Questions.objectsRead(condition).stream().filter(v -> !enclosing.containsKey(v.name()))
                    .forEach(v -> row.put(v.name(), new Place(v, of, null, true)));
        }
        String each = condition.parameters().get(0);
        row.put(each, new Place(new TypedVariable(each, ExprType.one(condition.functionType().params().get(0).type())),
                new Rows(rows, dates), null, true));
        return (TypedLambda) condition.mapChildren(b -> planned(b, row, rows.context()));
    }

    /** {@code l}, a function of each of {@code rows}, with every question it asks planned. */
    private TypedLambda planned(TypedLambda l, Rows rows, StoreResolver.Context context) {
        String each = l.parameters().get(0);
        return (TypedLambda) l.mapChildren(b -> planned(b, Map.of(each, new Place(
                new TypedVariable(each, ExprType.one(l.functionType().params().get(0).type())), rows, null, false)),
                context));
    }

    /** {@code row}: what each variable of the query's own row is read through. */
    private TypedSpec planned(TypedSpec n, Map<String, Place> row, StoreResolver.Context context) {
        if (n instanceof TypedMap m && Questions.ofEachObject(m)
                && Questions.hopOf(m.source(), row.keySet()) != null) {
            Place each = at(m.source(), row, context);
            if (each != null) {
                Map<String, Place> joined = new LinkedHashMap<>(row);
                String param = m.mapper().parameters().get(0);
                joined.put(param, each);
                TypedSpec source = planned(m.source(), row, context);
                TypedSpec value = Substitution.inlineParam(planned(m.mapper().body().get(0), joined, context), param,
                        source);
                if (Substitution.readOf(m.mapper())) {
                    // a read of an object that may not be there may hold nothing, whatever the property says
                    return value.withInfo(m.info());
                }
                return each.there() == null || Type.asClassType(value.info().type()) instanceof Type.ClassType
                        || Multiplicity.Bounded.ONE.equals(m.source().info().multiplicity())
                        ? value : questions.whereThere(each.there(), value);
            }
        }
        Map<String, Place> seen = new LinkedHashMap<>(row);
        if (n instanceof TypedLambda l) {
            l.parameters().forEach(seen::remove);
        }
        TypedSpec inside = n.mapChildren(c -> planned(c, seen, context));
        return inside instanceof TypedSubQuery q ? answered(q, row, context) : inside;
    }

    /** The object, or the objects, a plain path from the row leads to; null where {@code path} is no such path. */
    private @Nullable Place at(TypedSpec path, Map<String, Place> row, StoreResolver.Context context) {
        TypedSpec cur = path;
        while (cur instanceof TypedNativeCall c && StoreResolver.isClassToOne(c)) {
            cur = c.args().get(0);
        }
        if (cur instanceof TypedVariable v) {
            return row.get(v.name());
        }
        if (cur instanceof TypedMap m && Questions.ofEachObject(m)) {
            return at(Questions.applied(m.mapper(), m.source()), row, context);
        }
        Place from = Questions.isRead(cur) ? at(Questions.readOf(cur), row, context) : null;
        return from == null ? null : next(from, cur, context);
    }

    /** What the read {@code step} of the object {@code from} leads to; null where it leads to no object the mapping
     *  gives rows of its own or keeps in this one. */
    private @Nullable Place next(Place from, TypedSpec step, StoreResolver.Context context) {
        Leads leads = leads(from.of(), step, context);
        if (leads != null) {
            return new Place(step, leads.to(), isThere(step, leads), from.whole());
        }
        ClassSource rows = from.of().of();
        String prop = Questions.propertyOf(step);
        return rows.over() == null && Pipelines.unwrapToOne(rows.bindings().getOrDefault(SyntheticHeads.realHead(prop),
                step)) instanceof TypedNewInstance inPlace
                ? new Place(from.row(), new Rows(rows.withLines(inPlace.classFqn(), inPlace.properties()),
                        stated(from.of().dates(), step).nestedFrame(inPlace.classFqn(), prop)), from.there(),
                        from.whole())
                : null;
    }

    /** {@code dates}, with the date the read {@code step} states and no other. */
    private static TemporalFrame stated(TemporalFrame dates, TypedSpec step) {
        return dates.withSpecs(step instanceof TypedMilestonedAccess ma
                ? Map.of(ma.property(), dates.statedBy(ma)) : Map.of());
    }

    /** The step of a list that a question about it starts from: the rows it leads to are the question's, and the object
     *  it is a read of is the row's. */
    private record Hop(Place from, TypedSpec step, Leads leads) {}

    /** Where a question about {@code list}, of the row {@code of}, starts: at the first step to a list, where the steps
     *  before it lead to one object each, which the row reads; else at the first that leads to rows of its own. Null
     *  where none does. */
    private @Nullable Hop hopOf(TypedSpec list, @Nullable Place row, String of, StoreResolver.Context context) {
        Hop first = null;
        Place from = row;
        for (TypedSpec step : Questions.stepsOf(list, of)) {
            if (step instanceof TypedNativeCall c && StoreResolver.isClassToOne(c)) {
                continue;
            }
            if (from == null || !Questions.isRead(step)) {
                break;
            }
            Leads leads = leads(from.of(), step, context);
            if (leads == null) {
                from = next(from, step, context);
                continue;
            }
            if (first == null || step.info().multiplicity().isMany()) {
                first = new Hop(from, step, leads);
            }
            if (from.whole() || step.info().multiplicity().isMany()) {
                break;
            }
            from = new Place(step, leads.to(), null, false);
        }
        return first;
    }

    /** {@code q} planned as a query of its own over the objects it asks about; worked out on the row where they are in
     *  the row itself. */
    private TypedSpec answered(TypedSubQuery q, Map<String, Place> row, StoreResolver.Context context) {
        Questions.Places places = Questions.Places.of(q, placesAround);
        List<TypedSpec> ofTheRows = new ArrayList<>(places.reads());
        TypedSpec over = q.query();
        List<TypedSpec> lists = Questions.sources(Questions.listOf(over));
        boolean ofADocument = false;
        if (lists.size() > 1 && Type.asClassType(lists.get(0).info().type()) instanceof Type.ClassType) {
            throw new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a question about the objects of"
                    + " several lists joined into one, told apart, sorted or cut together, is not supported yet");
        }
        for (TypedSpec list : lists) {
            Hop hop = hopOf(list, row.containsKey(q.of()) ? row.get(q.of()) : enclosing.get(q.of()), q.of(), context);
            // (an object made of another's values: a question about its objects is still asked of the row)
            if (hop == null || sources.asMapped(hop.from().of().of()).over() != null) {
                return q.filled() instanceof TypedSerialize graph ? held(graph, q.of(), row, context)
                        : onTheRow.apply(q.filled(), context);
            }
            Rows extent = extentOf(hop.from(), hop.leads(), places);
            ofADocument |= JsonSourceFrame.ofADocument(extent.of().pipeline());
            String id = EXTENT + fresh.getAsInt();
            extents.put(id, extent);
            if (q.query() instanceof TypedNativeCall c && Questions.inAnyOrder(c)) {
                inAnyOrder.add(id);
            }
            over = Questions.replaced(over, hop.step(), all(extent.of(), hop.step(), id));
        }
        int keys = places.reads().size();
        over = questions.asClassQuery(over);
        Map<String, Place> before = new LinkedHashMap<>(enclosing);
        Set<String> placesBefore = new LinkedHashSet<>(placesAround);
        enclosing.putAll(row);
        placesAround.addAll(places.names());
        TypedSpec answered;
        try {
            answered = resolved.apply(over, context.ofSources());
        } finally {
            enclosing.clear();
            enclosing.putAll(before);
            placesAround.clear();
            placesAround.addAll(placesBefore);
        }
        if (answered instanceof TypedSerializeGraph graph && !q.info().multiplicity().isMany()) {
            answered = graph.ofOne();
        }
        TypedSpec closed = questions.closed(Questions.keptAbove(answered), row.keySet(), places);
        // what ties the question's own list to the row is the row's; what its functions read is asked about here
        ofTheRows.addAll(places.reads().subList(keys, places.reads().size()));
        if (q.query() instanceof TypedNativeCall && !Questions.isWhether(q.query())
                && ofTheRows.stream().anyMatch(r -> isOnceForEach(r, row, context))) {
            // the question would be answered of each of those rows, and not of the list
            throw new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a question about a list (its size, a"
                    + " sum, its values joined) whose function reads a list of the object it is asked of, that one"
                    + " again or another, is not supported yet");
        }
        TypedSpec question = places.question(q.of(), Questions.reduced(closed), q.info());
        // over tables no value, as legend-engine has it
        return ofADocument && q.query() instanceof TypedNativeCall c && !CorrelatedSubselects.isCountFamily(c)
                ? Questions.orOfNone(question, Questions.ofNoValues(c, ctx), callees) : question;
    }

    /** Whether the row is there once for each value of a list that {@code n} reads of it: the list has rows of its
     *  own, joined to the row. A list the row holds itself is one value of the row. */
    private boolean isOnceForEach(TypedSpec n, Map<String, Place> row, StoreResolver.Context context) {
        if (n instanceof TypedSubQuery) {
            return false;
        }
        TypedSpec of = Questions.isThroughAList(n) ? n : null;
        while (of != null && !(of instanceof TypedVariable)) {
            of = Questions.stepFrom(of);
        }
        Place from = of instanceof TypedVariable v ? row.containsKey(v.name()) ? row.get(v.name())
                : enclosing.get(v.name()) : null;
        if (!(of instanceof TypedVariable read) || from == null) {
            return n.children().stream().anyMatch(c -> isOnceForEach(c, row, context));
        }
        for (TypedSpec step : Questions.stepsOf(n, read.name())) {
            if (step instanceof TypedNativeCall c && StoreResolver.isClassToOne(c)) {
                continue;
            }
            Leads leads = Questions.isRead(step) ? leads(from.of(), step, context) : null;
            if (leads != null && step.info().multiplicity().isMany()) {
                return true;
            }
            from = leads != null ? new Place(step, leads.to(), null, false)
                    : Questions.isRead(step) ? next(from, step, context) : null;
            if (from == null) {
                break;
            }
        }
        return false;
    }

    /** {@code graph}, of what the row {@code of} holds itself: an object's nodes are the row's own, each read through
     *  the object, and a list of values is the row's. */
    private TypedSpec held(TypedSerialize graph, String of, Map<String, Place> row, StoreResolver.Context context) {
        if (!(graph.source() instanceof TypedGraphFetch fetch)) {
            return graph.withChildren(List.of(onTheRow.apply(graph.source(), context)));
        }
        Place own = row.get(of);
        Place object = at(fetch.source(), row, context);
        if (own == null || object == null || object.row() != own.row()) {
            throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "a graph child whose objects its owner's own"
                    + " record holds is not supported yet");
        }
        TypedVariable v = (TypedVariable) own.row();
        UnaryOperator<TypedLambda> planned = f -> planned((TypedLambda) onTheRow.apply(
                questions.ofEach(f, enclosing.keySet()), context), own.of(), context);
        GraphValues values = new GraphValues(fetch.tree().stream().map(t -> through(t, fetch.source(), v)).toList(),
                fetch.rules() == null ? null : fetch.rules().stream().map(r -> through(r, fetch.source(), v)).toList())
                .with(planned);
        return new TypedSerialize(new TypedGraphFetch(v, values.tree(), v.info(), false, fetch.as(), values.rules()),
                values.tree(), Optional.empty(), graph.info());
    }

    /** {@code node} of the tree of {@code object}, as a node of the object {@code v} it is read of. */
    private TypedGraphTree through(TypedGraphTree node, TypedSpec object, TypedVariable v) {
        TypedLambda f = node.value();
        if (f != null) {
            boolean own = GraphEmission.ownObject(f);
            return node.holding(own ? of(v, v) : through(f, object, v),
                    own ? node.children().stream().map(t -> through(t, object, v)).toList() : node.children(),
                    !own || node.rules() == null ? node.rules()
                            : node.rules().stream().map(r -> through(r, object, v)).toList());
        }
        if (node.subTypeFqn() != null) {
            throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "a graph child whose objects its owner's own"
                    + " record holds, read as '" + node.subTypeFqn() + "', a class under their own, is not supported"
                    + " yet");
        }
        String property = node.property();
        var declared = ctx.findProperty(((Type.ClassType) Objects.requireNonNull(Type.asClassType(object.info().type())))
                .fqn(), property).orElseThrow();
        ExprType info = new ExprType(declared.type(), node.sweep() ? Multiplicity.Bounded.ZERO_MANY
                : declared.multiplicity());
        TypedSpec read = node.args().isEmpty() && !node.sweep() ? new TypedPropertyAccess(object, property, info)
                : new TypedMilestonedAccess(object, property, node.args(), node.sweep(), info);
        boolean objects = Type.asClassType(info.type()) instanceof Type.ClassType;
        return TypedGraphTree.of(node.alias() != null ? node.alias() : property, of(v, !objects ? read
                : new TypedSerialize(new TypedGraphFetch(read, node.children(), info), node.children(),
                        Optional.empty(), new ExprType(Type.Primitive.STRING, info.multiplicity()))), null, List.of());
    }

    private static TypedGraphTree.Rule through(TypedGraphTree.Rule r, TypedSpec object, TypedVariable v) {
        TypedLambda message = r.message();
        return new TypedGraphTree.Rule(r.id(), r.externalId(), r.level(), r.definer(), through(r.predicate(), object, v),
                message == null ? null : through(message, object, v));
    }

    private static TypedLambda through(TypedLambda f, TypedSpec object, TypedVariable v) {
        return of(v, Substitution.inlineParam(f.body().get(0), f.parameters().get(0), object));
    }

    /** The function of {@code v} that {@code body} is. */
    private static TypedLambda of(TypedVariable v, TypedSpec body) {
        return new TypedLambda(List.of(v.name()), List.of(body), ExprType.one(new Type.FunctionType(
                List.of(new Type.Param(v.info().type(), v.info().multiplicity())),
                new Type.Param(body.info().type(), body.info().multiplicity()))));
    }

    /** What {@code hop} reads, the objects or the values, of all of {@code rows}. */
    private static TypedSpec all(ClassSource rows, TypedSpec hop, String id) {
        if (!rows.bindings().containsKey(VALUE)) {
            return new TypedGetAll(rows.classFqn(), List.of(), false, false, hop.info(), id);
        }
        Type of = new Type.ClassType(rows.classFqn());
        TypedVariable each = new TypedVariable("_row", ExprType.one(of));
        ExprType value = new ExprType(hop.info().type(), Multiplicity.Bounded.ZERO_ONE);
        return new TypedMap(new TypedGetAll(rows.classFqn(), List.of(), false, false,
                new ExprType(of, Multiplicity.Bounded.ZERO_MANY), id), new TypedLambda(List.of(each.name()),
                        List.of(new TypedPropertyAccess(each, VALUE, value)), ExprType.one(new Type.FunctionType(
                                List.of(new Type.Param(of, Multiplicity.Bounded.ONE)),
                                new Type.Param(value.type(), value.multiplicity())))), hop.info());
    }

    /** The condition the rows a step leads to meet, and those rows; {@code mapped} is the condition as the mapping
     *  joins them, before the tables between are theirs. */
    private record Leads(TypedLambda on, Rows to, TypedLambda mapped) {}

    private @Nullable Leads leads(Rows from, TypedSpec step, StoreResolver.Context context) {
        ClassSource rows = from.of();
        TemporalFrame dates = stated(from.dates(), step);
        String prop = Questions.propertyOf(step);
        String real = SyntheticHeads.realHead(prop);
        ClassSource own = sources.asMapped(rows);
        var steps = Pipelines.navSteps(own.pipeline());
        TypedSpec binding = own.bindings().get(real);
        String alias = binding == null ? null : InnerDemand.navSlotAlias(binding, own.rowVar(), steps.keySet());
        ClassSource target;
        TypedLambda on;
        if (alias != null && steps.get(alias) instanceof TypedNavigate nav && nav.target() instanceof TypedGetAll to) {
            target = sources.navTarget(own, to.classFqn(), nav, prop);
            on = nav.predicate();
        } else if (binding == null && ctx.findAssociationOf(own.classFqn(), real).isPresent()) {
            AssociationJoins.AssocJoin aj = joins.associationJoin(dates, own, real, context, true, Set.of());
            target = aj.target();
            on = ofItsTables(ofItsTables(Objects.requireNonNull(aj.condition()), 1, target, aj.targetSlotPrefixes()::get),
                    0, own, table -> Pipelines.tablePrefix(own.pipeline(), table).orElse(null));
        } else {
            return binding == null || !step.info().multiplicity().isMany()
                    || Type.asClassType(step.info().type()) instanceof Type.ClassType ? null
                    : valuesOf(own, binding, dates);
        }
        Set<String> read = new LinkedHashSet<>();
        on.body().forEach(b -> Pipelines.collectVarReads(b, on.parameters().get(1), read));
        TypedSpec pipe = StackBuilder.demandBelow(StackBuilder.demandForKeys(
                dates.temporalTargetPipe(own, target, prop, target.pipeline()), read), read);
        Type.requireRelationSchema(pipe.info().type()).columns().forEach(c -> read.remove(c.name()));
        if (!read.isEmpty()) {
            throw new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a question about the objects of '"
                    + real + "', which are found by what further objects of theirs hold, is not supported yet");
        }
        return throughItsTables(new Leads(on, new Rows(over(target, pipe), dates.nestedFrame(target.classFqn(), prop)), on),
                Pipelines.joinSlots(own.pipeline()),
                JoinDates.between(dates, own, null, dates.root(), prop, target.classFqn()));
    }

    /** {@code on} with each column of a table joined to the rows of its {@code side}, {@code of}'s, read of that table:
     *  {@code prefix} is what a table's columns are called by in the row they were joined in. */
    private static TypedLambda ofItsTables(TypedLambda on, int side, ClassSource of,
            Function<String, @Nullable String> prefix) {
        Map<String, TypedJoinSlot> tables = Pipelines.joinSlots(of.pipeline());
        if (tables.isEmpty()) {
            return on;
        }
        TypedVariable row = new TypedVariable(on.parameters().get(side), ExprType.one(of.rowType()));
        List<Type.Param> rows = new ArrayList<>(on.functionType().params());
        rows.set(side, new Type.Param(of.rowType(), Multiplicity.Bounded.ONE));
        return new TypedLambda(on.parameters(), on.body().stream().map(b -> ofItsTables(b, row, prefix, tables))
                .toList(), ExprType.one(new Type.FunctionType(rows, on.functionType().result())));
    }

    private static TypedSpec ofItsTables(TypedSpec n, TypedVariable row, Function<String, @Nullable String> prefixes,
            Map<String, TypedJoinSlot> tables) {
        if (n instanceof TypedPropertyAccess pa && pa.source() instanceof TypedVariable v && v.name().equals(row.name())) {
            for (var table : tables.entrySet()) {
                String prefix = pa.property().startsWith(table.getKey()) ? prefixes.apply(table.getKey()) : null;
                if (prefix != null && pa.property().startsWith(prefix)) {
                    Type.RelationType of = Type.requireRelationSchema(table.getValue().target().info().type());
                    String column = pa.property().substring(prefix.length());
                    if (of.columns().stream().anyMatch(c -> c.name().equals(column))) {
                        return new TypedPropertyAccess(new TypedPropertyAccess(row, table.getKey(), ExprType.one(of)),
                                column, pa.info());
                    }
                }
            }
            return new TypedPropertyAccess(row, pa.property(), pa.info());
        }
        return n.mapChildren(c -> ofItsTables(c, row, prefixes, tables));
    }

    /** The rows the list {@code values} is read of, a value a row, where the mapping of {@code own} reads it through a
     *  join; null where the row itself holds the list. */
    private @Nullable Leads valuesOf(ClassSource own, TypedSpec values, TemporalFrame dates) {
        Map<String, TypedJoinSlot> tables = Pipelines.joinSlots(own.pipeline());
        for (var table : tables.entrySet()) {
            if (!Pipelines.referencesAliasOn(values, own.rowVar(), Set.of(table.getKey()))) {
                continue;
            }
            TypedLambda on = table.getValue().condition();
            UnaryOperator<TypedSpec> dated = t -> dates.stampByOwnBlocks(t, dates.root(), "join target");
            TypedSpec rows = dated.apply(table.getValue().target());
            Type.RelationType row = Type.requireRelationSchema(rows.info().type());
            String mine = on.parameters().get(0);
            TypedSpec value = Questions.ofRead(TypedSubst.apply(values, Map.of(own.rowVar(),
                    new TypedVariable(mine, ExprType.one(on.functionType().params().get(0).type())))),
                    mine, table.getKey(), new TypedVariable("_of", ExprType.one(row)));
            Leads leads = throughItsTables(new Leads(on, new Rows(new ClassSource(own.mappingFqn(), own.classFqn(), null,
                    rows, "_of", Map.of(VALUE, value), row, false, own.context()), dates), on), tables, dated);
            if (Pipelines.referencesAliasOn(Objects.requireNonNull(leads.to().of().bindings().get(VALUE)), mine,
                    tables.keySet())) {
                throw new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a question about a list of"
                        + " values of '" + own.classFqn() + "' each worked out from rows of several joins is not"
                        + " supported yet");
            }
            return leads;
        }
        return null;
    }

    /** {@code leads}, each table the mapping reaches the objects through joined to them and not to the row: the
     *  condition left reads the row's own columns alone. {@code tables}: the row's, the last joined first;
     *  {@code dated}: the rows of one that are valid at its date. */
    private Leads throughItsTables(Leads leads, Map<String, TypedJoinSlot> tables, UnaryOperator<TypedSpec> dated) {
        Leads out = leads;
        for (var table : tables.entrySet()) {
            String mine = out.on().parameters().get(0);
            if (out.on().body().stream().anyMatch(b ->
                    Pipelines.referencesAliasOn(b, mine, Set.of(table.getKey())))) {
                out = through(out, table.getKey(), table.getValue(), dated);
            }
        }
        return out;
    }

    private Leads through(Leads leads, String alias, TypedJoinSlot table, UnaryOperator<TypedSpec> dated) {
        String mine = leads.on().parameters().get(0);
        String theirs = leads.on().parameters().get(1);
        ClassSource to = leads.to().of();
        Type.RelationType tableRow = Type.requireRelationSchema(table.target().info().type());
        String name = "$via" + fresh.getAsInt();
        List<Type.Column> columns = new ArrayList<>(to.rowType().columns());
        columns.add(new Type.Column(name, tableRow, Multiplicity.Bounded.ONE));
        Type.RelationType joined = new Type.RelationType(columns);
        TypedSpec there = new TypedPropertyAccess(new TypedVariable(theirs, ExprType.one(joined)), name,
                ExprType.one(tableRow));
        List<TypedSpec> joins = new ArrayList<>();
        List<TypedSpec> left = new ArrayList<>();
        for (TypedSpec b : leads.on().body()) {
            for (TypedSpec c : Questions.conjuncts(b)) {
                TypedSpec ofTheTable = Questions.ofRead(c, mine, alias, new TypedVariable("_via",
                        ExprType.one(tableRow)));
                if (ofTheTable != c && !Questions.readsVar(ofTheTable, mine)) {
                    joins.add(ofTheTable);
                } else {
                    left.add(Questions.ofRead(c, mine, alias, there));
                }
            }
        }
        if (joins.isEmpty()) {
            throw new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a question about the objects of '"
                    + to.classFqn() + "', which its mapping joins to the tables between by a condition on several of"
                    + " them, is not supported yet");
        }
        TypedLambda own = table.condition();
        own.body().forEach(b -> left.add(TypedSubst.apply(b, Map.of(
                own.parameters().get(0), new TypedVariable(mine, ExprType.one(own.functionType().params().get(0).type())),
                own.parameters().get(1), there))));
        TypedSpec pipe = new TypedJoinSlot(to.pipeline(), name, dated.apply(table.target()),
                pair(theirs, to.rowType(), "_via", tableRow, joins), table.frameName(),
                new ExprType(Type.relation(joined), to.pipeline().info().multiplicity()));
        ClassSource widened = over(to, pipe);
        return new Leads(pair(mine, own.functionType().params().get(0).type(), theirs, joined, left),
                new Rows(ofValue(widened, v -> Questions.ofRead(v, mine, alias, new TypedPropertyAccess(
                        new TypedVariable(widened.rowVar(), ExprType.one(joined)), name, ExprType.one(tableRow)))),
                        leads.to().dates().settling(Set.of(Optional.of(name + "_")))), leads.mapped());
    }

    /** The condition of two rows that {@code all} hold. */
    private TypedLambda pair(String a, Type ofA, String b, Type ofB, List<TypedSpec> all) {
        var one = Multiplicity.Bounded.ONE;
        return new TypedLambda(List.of(a, b), List.of(all.stream().reduce((x, y) -> new TypedNativeCall(callees.and(),
                List.of(x, y), ExprType.one(Type.Primitive.BOOLEAN))).orElseThrow()), ExprType.one(new Type.FunctionType(
                        List.of(new Type.Param(ofA, one), new Type.Param(ofB, one)),
                        new Type.Param(Type.Primitive.BOOLEAN, one))));
    }

    private static ClassSource over(ClassSource target, TypedSpec pipe) {
        return new ClassSource(target.mappingFqn(), target.classFqn(), target.setId(), pipe, target.rowVar(),
                target.bindings(), Type.requireRelationSchema(pipe.info().type()), target.over(),
                target.composedPrefix(), target.castGate(), target.merged(), target.context());
    }

    /** The objects a step leads to from the one row {@code from} is in, the row's own values its condition reads left
     *  as places to be filled. */
    private Rows extentOf(Place from, Leads leads, Questions.Places places) {
        String mine = leads.on().parameters().get(0);
        TypedSpec body = leads.on().body().stream().map(b -> readThrough(b, mine, from.row(), places))
                .reduce((a, b) -> new TypedNativeCall(callees.and(), List.of(a, b),
                        ExprType.one(Type.Primitive.BOOLEAN))).orElseThrow();
        ClassSource to = leads.to().of();
        TypedLambda kept = new TypedLambda(List.of(leads.on().parameters().get(1)), List.of(body),
                ExprType.one(new Type.FunctionType(
                        List.of(new Type.Param(to.rowType(), Multiplicity.Bounded.ONE)),
                        new Type.Param(Type.Primitive.BOOLEAN,
                                Multiplicity.Bounded.ONE))));
        return new Rows(ofValue(over(to, new TypedFilter(to.pipeline(), kept, to.pipeline().info(),
                TypedFilter.Stamp.CORRELATION)), v -> readThrough(v, mine, from.row(), places)), leads.to().dates());
    }

    /** {@code rows}, the value each holds, where it holds one, as {@code read} has it. */
    private static ClassSource ofValue(ClassSource rows, UnaryOperator<TypedSpec> read) {
        TypedSpec value = rows.bindings().get(VALUE);
        return value == null ? rows : new ClassSource(rows.mappingFqn(), rows.classFqn(), rows.setId(), rows.pipeline(),
                rows.rowVar(), Map.of(VALUE, read.apply(value)), rows.rowType(), rows.merged(), rows.context());
    }

    /** {@code n}, a join's condition, each column it reads of the row {@code mine} read of {@code row} instead. */
    private TypedSpec readThrough(TypedSpec n, String mine, TypedSpec row, Questions.Places places) {
        List<String> path = n instanceof TypedPropertyAccess ? Substitution.pathOf(n, mine) : null;
        return path != null
                ? places.of(new TypedPropertyAccess(row, RowReads.name(path), n.info()))
                : n.mapChildren(c -> readThrough(c, mine, row, places));
    }

    /** What is true where {@code object}, which {@code leads} leads to, is there: a column the join compares holds a
     *  value in every row it joins, and so does a key. */
    private TypedSpec isThere(TypedSpec object, Leads leads) {
        String theirs = leads.mapped().parameters().get(1);
        TypedSpec joined = leads.mapped().body().stream().map(b -> compared(b, theirs, object)).filter(Objects::nonNull)
                .findFirst().orElse(null);
        if (joined != null) {
            return joined;
        }
        return leads.to().of().bindings().entrySet().stream()
                .filter(b -> ClassMapping.isPrimaryKeyBinding(b.getKey())).findFirst()
                .map(key -> questions.held(new TypedPropertyAccess(object, key.getKey(),
                        new ExprType(key.getValue().info().type(),
                                Multiplicity.Bounded.ZERO_ONE))))
                .orElseThrow(() -> new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a function of '"
                        + leads.to().of().classFqn() + "', whose table has no primary key and which no column joins,"
                        + " applied where it may not be there: not supported yet"));
    }

    /** What is true of the columns of {@code object} the condition {@code n} compares in every row it holds of; null
     *  where it compares none of them in some. */
    private @Nullable TypedSpec compared(TypedSpec n, String theirs, TypedSpec object) {
        if (!(n instanceof TypedNativeCall c)) {
            return null;
        }
        var id = c.callee().id();
        if (Comparisons.EQUAL.contains(id)) {
            return c.args().stream().filter(a -> a instanceof TypedPropertyAccess
                    && Substitution.pathOf(a, theirs) != null).findFirst()
                    .map(a -> questions.held(new TypedPropertyAccess(object,
                            RowReads.name(Objects.requireNonNull(Substitution.pathOf(a, theirs))), new ExprType(
                                    a.info().type(), Multiplicity.Bounded.ZERO_ONE))))
                    .orElse(null);
        }
        List<TypedSpec> each = c.args().stream().map(a -> compared(a, theirs, object)).toList();
        if (Pure.AT_BOOLEAN_AND.contains(id)) {
            return each.stream().filter(Objects::nonNull).findFirst().orElse(null);
        }
        return Pure.AT_BOOLEAN_OR.contains(id) && each.stream().allMatch(Objects::nonNull)
                ? each.stream().distinct().reduce((a, b) -> new TypedNativeCall(c.callee(), List.of(a, b), c.info()))
                        .orElse(null) : null;
    }
}
