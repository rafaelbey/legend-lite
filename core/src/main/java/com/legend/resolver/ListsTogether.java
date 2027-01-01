// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.builtin.Pure;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedConcatenate;
import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedDrop;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedFrom;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedGraphFetch;
import com.legend.compiler.spec.typed.TypedGraphTree;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedJoin;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSelect;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSerializeGraph;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSort;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * A query over several lists of objects put together: two that the query joins into one itself, or the sets of a union
 * one of which is mapped in Pure. Each list answers it, and the answers are put together, the first list's and then the
 * next one's. A sort, a cut or a group is of all the objects: what it reads of one is a column of each list's answer
 * beside what the query asks, and it is done over the rows.
 */
final class ListsTogether {

    static final String CONCATENATE = "meta::pure::functions::collection::concatenate";

    /** The column that holds an object as its graph writes it. */
    private static final String OBJECT = "result";

    private static final String OF_A_CUT = "a list of the objects a cut leaves";

    private final ClassSources sources;
    private final BiFunction<StoreResolver.Context, String, String> dispatch;
    private final BiFunction<TypedFrom, StoreResolver.Context, StoreResolver.Context> fromContext;
    private final Predicate<TypedSpec> anchored;
    private final BiFunction<TypedSpec, StoreResolver.Context, TypedSpec> resolve;
    private final OfASet ofASet;
    private final IntSupplier fresh;

    /** Resolves a query over the objects of one of a union's sets. */
    interface OfASet {
        TypedSpec resolve(TypedSpec n, List<String> sets, StoreResolver.Context context);
    }

    ListsTogether(ClassSources sources, BiFunction<StoreResolver.Context, String, String> dispatch,
            BiFunction<TypedFrom, StoreResolver.Context, StoreResolver.Context> fromContext,
            Predicate<TypedSpec> anchored, BiFunction<TypedSpec, StoreResolver.Context, TypedSpec> resolve,
            OfASet ofASet, IntSupplier fresh) {
        this.sources = sources;
        this.dispatch = dispatch;
        this.fromContext = fromContext;
        this.anchored = anchored;
        this.resolve = resolve;
        this.ofASet = ofASet;
        this.fresh = fresh;
    }

    /** {@code lists} of objects, each with what is done to every one of its own, and what is done to all of them, from
     *  the first sort or cut on; the {@code union} whose sets they are, null for lists the query puts together. */
    private record Together(List<TypedSpec> lists, @Nullable Union union, List<TypedSpec> onAll) {

        TypedConcatenate.Of of() {
            return union == null ? TypedConcatenate.Of.COLLECTIONS : TypedConcatenate.Of.SETS;
        }
    }

    /** The union {@code classFqn} is mapped by in {@code mapping}, of {@code sets}. */
    private record Union(String mapping, String classFqn, List<String> sets) {}

    /** {@code n}'s answer, a query over several lists put together, or those objects; null where it is neither. */
    @Nullable TypedSpec of(TypedSpec n, StoreResolver.Context context) {
        boolean objects = objects(n);
        if (!objects && n.children().isEmpty()) {
            return null;
        }
        TypedSpec list = objects ? n : n instanceof TypedSerialize s ? StoreResolver.serializedChain(s)
                : n.children().get(0);
        Together t = together(list, RoutingContext.spineContext(n, context, fromContext));
        if (t == null) {
            requireNoneElsewhere(n, context);
            return null;
        }
        TypedSpec read = t.onAll().isEmpty() || objects || !objects(list) ? n : asColumn(n);
        String beyond = beyondColumns(read, t.onAll(), objects);
        if (beyond != null) {
            if (t.union() != null && isOfOneTable(read, t.union())) {
                return null;
            }
            throw refused(beyond);
        }
        if (objects) {
            requireOfEachObject(n, t, context);
            return inTurn(whole(t.lists().stream().map(l -> answer(l, t, context)).toList(), t), t, n.info());
        }
        return switch (read) {
            case TypedMap m -> values(m, t, context);
            case TypedPropertyAccess pa when objects(list) -> values(pa, t, context);
            case TypedProject p when objects(list) -> project(p, t, context);
            case TypedGroupBy g when objects(list) -> groupBy(g, t, context);
            case TypedSerialize s when objects(list) -> graph(s, t, context);
            case TypedNativeCall c when objects(list) -> asked(c, t, context);
            default -> null;
        };
    }

    /** Refuses {@code read}, the objects of {@code t} or what reads them, where it cannot be worked out of each object
     *  before what is done to all of them: where one of the lists, sorted and cut as all of them are, is refused it, since a
     *  fetch would be told its objects by a list that the query filters ({@link SyntheticHeads}), and where it reads a list
     *  of an object that a cut leaves, which would count each of its values. */
    private void requireOfEachObject(TypedSpec read, Together t, StoreResolver.Context context) {
        for (int done = 0; done < t.onAll().size(); done++) {
            if (FlattenOps.cuts(t.onAll().get(done))) {
                alone(read, new Together(t.lists(), t.union(), t.onAll().subList(0, done)), context);
            }
        }
        if (!(read instanceof TypedProject)) {
            TypedSpec objects = t.lists().get(0);
            alone(new TypedSerialize(new TypedGraphFetch(objects, List.of(), objects.info()), List.of(), Optional.empty(),
                    ExprType.one(Type.Primitive.STRING)), t, context);
        }
        if (!t.onAll().isEmpty()) {
            alone(read, t, context);
        }
    }

    /** The answer to {@code n} of one of {@code t}'s lists alone, sorted and cut as all of them are, each of which has a
     *  row for each object. The lists that it is itself put together of are each asked alone too, once. */
    private TypedSpec alone(TypedSpec n, Together t, StoreResolver.Context context) {
        TypedSpec told = null;
        for (TypedSpec list : t.lists()) {
            TypedSpec one = list;
            for (TypedSpec op : t.onAll()) {
                one = on(op, one);
            }
            told = answer(on(n, one), t, context.withAlone(true));
            requireOneRowEach(told);
        }
        return Objects.requireNonNull(told);
    }

    /** Refuses {@code rows} that may be several for one of the objects a cut leaves: a list is joined to them, or stands
     *  in one of their columns. */
    private static void requireOneRowEach(TypedSpec rows) {
        boolean listed = false;
        for (TypedSpec at = rows; !at.children().isEmpty(); at = at.children().get(0)) {
            listed |= at instanceof TypedJoin || at instanceof TypedProject p && p.columns().stream().anyMatch(c ->
                    c.fn().functionType().result().multiplicity().isMany());
            if (listed && FlattenOps.cuts(at)) {
                throw refused(OF_A_CUT);
            }
        }
    }

    private static boolean objects(TypedSpec n) {
        return n instanceof TypedMap m ? Anchors.givesObjects(m)
                : Type.asClassType(n.info().type()) instanceof Type.ClassType;
    }

    /** Refuses {@code n}, a function of lists the query puts together that is not asked of each or of all: what they
     *  resolve to is the text of their objects, and no list. */
    private void requireNoneElsewhere(TypedSpec n, StoreResolver.Context context) {
        if ((n instanceof TypedNativeCall || n instanceof com.legend.compiler.spec.typed.TypedRelationOp)
                && n.children().stream().filter(ListsTogether::objects).anyMatch(k -> together(k,
                        RoutingContext.spineContext(k, context, fromContext)) instanceof Together t
                        && t.union() == null)) {
            throw refused(n instanceof TypedNativeCall c ? "'" + c.callee().qualifiedName() + "'"
                    : n.getClass().getSimpleName());
        }
    }

    /** Whether {@code c} puts two lists together. */
    static boolean twoLists(TypedNativeCall c) {
        return c.args().size() == 2 && CONCATENATE.equals(c.callee().qualifiedName());
    }

    // ---- the lists -------------------------------------------------------

    /** The lists {@code list} is of, and what is done to them; null where it is one. */
    private @Nullable Together together(TypedSpec list, StoreResolver.Context spine) {
        List<TypedSpec> done = new ArrayList<>();
        TypedSpec at = list;
        List<TypedSpec> lists = lists(at, spine);
        while (lists == null) {
            TypedSpec from = at instanceof TypedFrom f ? f.source() : !objects(at) ? null
                    : at instanceof TypedNativeCall c && Anchors.isDeactivate(c) ? c.args().get(0)
                    : Questions.stepFrom(at);
            if (from == null) {
                return null;
            }
            done.add(at);
            at = from;
            lists = lists(at, spine);
        }
        Union union = at instanceof TypedGetAll g ? unionOf(g, spine) : null;
        List<TypedSpec> each = new ArrayList<>(lists);
        List<TypedSpec> onAll = new ArrayList<>();
        Collections.reverse(done);
        for (TypedSpec op : done) {
            if (ofEach(op, onAll, union != null)) {
                each.replaceAll(l -> on(op, l));
            } else {
                onAll.add(op instanceof TypedNativeCall c ? Objects.requireNonNullElse(ClassSorts.ofRows(c), c) : op);
            }
        }
        return new Together(each, union, onAll);
    }

    /** Whether {@code op}, done after {@code onAll}, is each list's own to do. */
    private static boolean ofEach(TypedSpec op, List<TypedSpec> onAll, boolean ofSets) {
        boolean sortedAtMost = onAll.stream().allMatch(TypedSortBy.class::isInstance);
        return switch (op) {
            case TypedFrom f -> true;
            case TypedNativeCall c when Anchors.isDeactivate(c) || StoreResolver.isClassToOne(c) -> true;
            // a sort leaves every object, and two sets hold none of each other's
            case TypedNativeCall c when Pipelines.isClassDistinct(c) -> sortedAtMost && ofSets;
            case TypedFilter f -> sortedAtMost;
            case TypedCast c -> sortedAtMost;
            case TypedMap m -> onAll.isEmpty();
            default -> onAll.isEmpty() && Questions.isRead(op);
        };
    }

    private @Nullable List<TypedSpec> lists(TypedSpec n, StoreResolver.Context spine) {
        if (n instanceof TypedNativeCall c && twoLists(c) && c.args().stream().allMatch(anchored)) {
            return c.args();
        }
        Union union = n instanceof TypedGetAll g ? unionOf(g, spine) : null;
        return union == null ? null : union.sets().stream().<TypedSpec>map(((TypedGetAll) n)::ofSet).toList();
    }

    /** The union with a set mapped in Pure whose objects {@code g} reads; null where it reads another's. */
    private @Nullable Union unionOf(TypedGetAll g, StoreResolver.Context spine) {
        String mapping = g.setId() == null ? SourceQueries.mappingOf(g.classFqn(), dispatch, spine) : null;
        if (mapping == null) {
            return null;
        }
        List<String> sets = sources.setsOfUnionWithPure(mapping, g.classFqn());
        return sets == null ? null : new Union(mapping, g.classFqn(), sets);
    }

    /** {@code n}, which reads a list, reading {@code list}. */
    private static TypedSpec on(TypedSpec n, TypedSpec list) {
        List<TypedSpec> parts = new ArrayList<>(n.children());
        parts.set(0, parts.get(0) instanceof TypedGraphFetch f ? on(f, list) : list);
        return n.withChildren(parts);
    }

    /** The answer to {@code n}, which asks one of the lists {@code t} is of. */
    private TypedSpec answer(TypedSpec n, Together t, StoreResolver.Context context) {
        return t.union() == null ? resolve.apply(n, context) : ofASet.resolve(n, t.union().sets(), context);
    }

    /** What {@code answer} gives of each list, put together. */
    private static TypedSpec each(Together t, ExprType info, UnaryOperator<TypedSpec> answer) {
        return t.lists().stream().map(answer).reduce((a, b) -> new TypedConcatenate(a, b, t.of(), info)).orElseThrow();
    }

    // ---- what a row of each does not hold ----------------------------------

    /** What {@code n}, the {@code objects} themselves or what reads them, asks of them after {@code onAll} that no column
     *  beside them holds; null where it asks nothing such. */
    private static @Nullable String beyondColumns(TypedSpec n, List<TypedSpec> onAll, boolean objects) {
        if (objects && !onAll.isEmpty()) {
            return "the objects themselves, sorted or cut and with no tree";
        }
        for (TypedSpec op : onAll) {
            switch (op) {
                case TypedSortBy s -> { }
                case TypedFilter f -> { }
                case TypedLimit l -> { }
                case TypedDrop d -> { }
                case TypedSlice s -> { }
                case TypedDistinct d -> {
                    return "each of their objects once";
                }
                case TypedNativeCall c -> {
                    return "'" + c.callee().qualifiedName() + "'";
                }
                default -> {
                    return Questions.isRead(op) ? "the objects that '" + Questions.propertyOf(op)
                            + "' leads to from sorted or cut ones" : op.getClass().getSimpleName();
                }
            }
        }
        return null;
    }

    /** Whether {@code n} is still read of {@code union}'s sets as one table of their rows: where it leads to no list and
     *  no other objects, or from sets that are all mapped in Pure to objects of tables alone. That table repeats what a
     *  set in tables leads to, and does not know the objects a line makes. */
    private boolean isOfOneTable(TypedSpec n, Union union) {
        Set<String> to = new HashSet<>();
        n.eachNode(k -> {
            if (Questions.isRead(k) && Type.asClassType(k.info().type()) instanceof Type.ClassType c
                    && !sources.ctx().isSubtype(c.fqn(), union.classFqn())) {
                to.add(c.fqn());
            }
        });
        return to.isEmpty() && !n.anyNode(ChainNormalizer::readsMany)
                || union.sets().stream().allMatch(id -> sources.pureSet(union.mapping(), union.classFqn(), id) != null)
                        && to.stream().noneMatch(c -> sources.hasPureSet(union.mapping(), c));
    }

    // ---- what is asked of them -------------------------------------------

    private @Nullable TypedSpec project(TypedProject p, Together t, StoreResolver.Context context) {
        if (context.alone()) {
            return alone(p, t, context);
        }
        if (t.onAll().isEmpty()) {
            TypedSpec rows = each(t, p.info(), l -> answer(on(p, l), t, context));
            return t.union() == null ? rows : named(rows);   // a union's is the table of one class
        }
        requireOfEachObject(p, t, context);
        OnRows on = onRows(t.onAll());
        List<TypedFuncCol> columns = new ArrayList<>(p.columns());
        columns.addAll(on.beside());
        List<Type.Column> row = new ArrayList<>(Type.requireRelationSchema(p.info().type()).columns());
        on.beside().forEach(k -> row.add(column(k)));
        ExprType info = rows(row);
        TypedSpec rows = on.done(each(t, info, l -> answer(new TypedProject(l, columns, info), t, context)));
        return new TypedSelect(rows, p.columns().stream().map(TypedFuncCol::name).toList(), p.info());
    }

    /** {@code n}, a value of each object. */
    private TypedSpec values(TypedSpec n, Together t, StoreResolver.Context context) {
        List<TypedSpec> each = t.lists().stream().map(l -> answer(on(n, l), t, context)).toList();
        List<TypedSpec> some = each.stream().filter(v -> !SourceQueries.empty(v)).toList();
        return named((some.isEmpty() ? each.subList(0, 1) : some).stream().reduce((a, b) -> new TypedConcatenate(a, b,
                t.of(), Type.isRelation(a.info().type()) && Type.isRelation(b.info().type())
                        ? TypedConcatenate.unionInfo(a, b, n.info().multiplicity()) : n.info())).orElseThrow());
    }

    /** {@code rows}, those of one column by its name: a count of them is of its values, as it is of one list's. */
    private static TypedSpec named(TypedSpec rows) {
        return rows instanceof TypedConcatenate && Type.relationSchema(rows.info().type()) instanceof Type.RelationType of
                && of.columns().size() == 1 ? new TypedSelect(rows, List.of(of.columns().get(0).name()), rows.info())
                : rows;
    }

    /** {@code n}, a value of each object, as the one column of a table; another as it is. */
    private TypedSpec asColumn(TypedSpec n) {
        TypedLambda of = n instanceof TypedMap m ? m.mapper() : n instanceof TypedPropertyAccess pa ? ofOne(pa) : null;
        return of == null ? n : ScalarValueReads.scalarMapAsProject(n.children().get(0), of, n.info().multiplicity());
    }

    /** {@code read}, a property of each of its objects, as a function of one. */
    private TypedLambda ofOne(TypedPropertyAccess read) {
        Type.ClassType of = (Type.ClassType) Objects.requireNonNull(Type.asClassType(read.source().info().type()));
        ExprType value = sources.ctx().findProperty(of.fqn(), read.property())
                .map(p -> new ExprType(read.info().type(), p.multiplicity())).orElse(read.info());
        TypedVariable x = variable(of);
        return over(x, new TypedPropertyAccess(x, read.property(), value));
    }

    private @Nullable TypedSpec groupBy(TypedGroupBy g, Together t, StoreResolver.Context context) {
        List<TypedFuncCol> read = new ArrayList<>();
        g.keys().forEach(k -> beside(read, k.fn().orElseThrow()));
        for (TypedAggCol a : g.aggs()) {
            beside(read, isTheObject(a.map()) ? counted(a) : a.map());
            a.order().forEach(o -> beside(read, o.key()));
        }
        ExprType info = rows(read.stream().map(ListsTogether::column).toList());
        TypedSpec rows = project(new TypedProject(t.lists().get(0), read, info), t, context);
        if (rows == null) {
            return null;
        }
        var at = read.iterator();
        java.util.function.Supplier<TypedLambda> next = () -> reading(rows, at.next().name());
        List<TypedGroupBy.GroupKey> keys = g.keys().stream()
                .map(k -> new TypedGroupBy.GroupKey(k.column(), Optional.of(next.get()))).toList();
        List<TypedAggCol> aggs = new ArrayList<>();
        for (TypedAggCol a : g.aggs()) {
            TypedLambda of = next.get();
            aggs.add(new TypedAggCol(a.name(), of, a.reduce(), a.order().stream().map(o ->
                    new TypedAggCol.AggOrder(next.get(), o.ascending(), o.nullOrder())).toList()));
        }
        return new TypedGroupBy(rows, keys, aggs, g.info());
    }

    private static boolean isTheObject(TypedLambda l) {
        return l.body().get(l.body().size() - 1) instanceof TypedVariable v && l.parameters().contains(v.name());
    }

    /** What {@code a}, which groups the objects themselves, counts them by. */
    private TypedLambda counted(TypedAggCol a) {
        if (!(a.reduce().body().get(a.reduce().body().size() - 1) instanceof TypedNativeCall c && counts(c)
                && c.args().get(0) instanceof TypedVariable)) {
            throw refused("a group of whole objects that '" + a.name() + "' does more than count");
        }
        return new TypedLambda(a.map().parameters(), List.of(number(1)), ExprType.one(new Type.FunctionType(
                a.map().functionType().params(), new Type.Param(Type.Primitive.INTEGER, Multiplicity.Bounded.ONE))));
    }

    private static boolean counts(TypedNativeCall c) {
        return c.args().size() == 1 && (Pure.AT_COLLECTION_SIZE.contains(c.callee().id())
                || Pure.AT_COLLECTION_COUNT.contains(c.callee().id()));
    }

    /** How many the objects are, or whether there are any: of the rows they are. */
    private @Nullable TypedSpec asked(TypedNativeCall c, Together t, StoreResolver.Context context) {
        TypedNativeCall ofRows = counts(c) ? Pipelines.classExtentCount(c, sources.ctx())
                : Pipelines.classEmptinessRewrite(c, l -> true);
        if (ofRows != c) {
            return ofRows.mapChildren(k -> resolve.apply(k, context));
        }
        if (t.of() == TypedConcatenate.Of.SETS) {
            return null;
        }
        throw refused("'" + c.callee().qualifiedName() + "'");
    }

    // ---- objects as they are written ---------------------------------------

    private @Nullable TypedSpec graph(TypedSerialize s, Together t, StoreResolver.Context context) {
        if (context.alone()) {
            return alone(s, t, context);
        }
        requireOfEachObject(s, t, context);
        if (t.onAll().isEmpty()) {
            return inTurn(t.lists().stream().map(l -> answer(on(s, l), t, context)).toList(), t, s.info());
        }
        OnRows on = onRows(t.onAll());
        List<TypedGraphTree> tree = new ArrayList<>(s.tree());
        on.beside().forEach(k -> tree.add(TypedGraphTree.of(k.name(), k.fn(), null, List.of())));
        TypedSerialize shown = s.source() instanceof TypedGraphFetch f ? new TypedSerialize(new TypedGraphFetch(
                f.source(), tree, f.info(), f.checked(), f.as(), f.rules()), tree, s.config(), s.info(),
                s.readThroughExecuteValues()) : new TypedSerialize(s.source(), tree, s.config(), s.info(),
                s.readThroughExecuteValues());
        List<TypedSerializeGraph> graphs = t.lists().stream().map(l -> (TypedSerializeGraph)
                answer(on(shown, l), t, context)).flatMap(g -> g.writers().stream()).toList();
        List<Type.Column> row = new ArrayList<>(List.of(new Type.Column(OBJECT,
                new Type.ClassType(PlatformTypes.VARIANT), Multiplicity.Bounded.ONE)));
        on.beside().forEach(k -> row.add(column(k)));
        ExprType info = rows(row);
        TypedSpec rows = on.done(graphs.stream().map(g -> objectRows(g, on.beside(), info)).reduce((a, b) ->
                new TypedConcatenate(a, b, t.of(), info)).orElseThrow());
        TypedLambda object = reading(rows, OBJECT);
        TypedSerializeGraph first = graphs.get(0);
        TypedSerializeGraph out = new TypedSerializeGraph(rows, object.parameters().get(0), List.of(
                new TypedFuncCol("value", object)), List.of(), true, true, first.classFqn(), first.info());
        return s.readThroughExecuteValues() ? out.readThroughExecute() : out;
    }

    /** {@code graphs}, each the whole objects of one list: those of a union's sets with the values that any of them maps,
     *  nothing where their own does not. */
    private List<TypedSpec> whole(List<TypedSpec> graphs, Together t) {
        Union union = t.union();
        if (union == null || !graphs.stream().allMatch(TypedSerializeGraph.class::isInstance)) {
            return graphs;
        }
        Map<String, Type> all = new LinkedHashMap<>();
        graphs.stream().map(TypedSerializeGraph.class::cast).forEach(g -> {
            g.leaves().forEach(l -> all.putIfAbsent(l.name(), l.fn().functionType().result().type()));
            g.nested().forEach(l -> all.putIfAbsent(l.property(), l.node().info().type()));
        });
        all.keySet().removeIf(name -> !SourceQueries.generatedDate(name)
                && sources.ctx().findProperty(union.classFqn(), name).isEmpty());   // a name of its set's own
        return graphs.stream().map(TypedSerializeGraph.class::cast).<TypedSpec>map(g -> {
            Map<String, TypedFuncCol> own = new HashMap<>();
            g.leaves().forEach(l -> own.put(l.name(), l));
            Set<String> lists = g.nested().stream().map(TypedSerializeGraph.Child::property).collect(Collectors.toSet());
            TypedVariable row = rowOf(g);
            return g.withLeaves(all.entrySet().stream().filter(e -> !lists.contains(e.getKey())).map(e ->
                    Objects.requireNonNullElseGet(own.get(e.getKey()), () -> new TypedFuncCol(e.getKey(), over(row,
                            new TypedCollection(List.of(), new ExprType(e.getValue(), sources.ctx().findProperty(
                                    union.classFqn(), e.getKey()).filter(p -> p.multiplicity().isMany()).isPresent()
                                    ? Multiplicity.Bounded.ZERO_MANY : Multiplicity.Bounded.ZERO_ONE)))))).toList());
        }).toList();
    }

    private static TypedVariable rowOf(TypedSerializeGraph g) {
        return new TypedVariable(g.rowVar(), ExprType.one(Type.requireRelationSchema(g.source().info().type())));
    }

    /** {@code graphs}' objects, the first's and then the next one's. */
    private static TypedSpec inTurn(List<TypedSpec> graphs, Together t, ExprType info) {
        return graphs.stream().reduce((a, b) -> a instanceof TypedSerializeGraph first
                && b instanceof TypedSerializeGraph next && Objects.equals(first.classFqn(), next.classFqn())
                ? TypedSerializeGraph.inTurn(first, next) : new TypedConcatenate(a, b, t.of(), info)).orElseThrow();
    }

    /** The objects {@code g} writes, a row each, and what of its nodes is {@code beside} them. */
    private TypedSpec objectRows(TypedSerializeGraph g, List<TypedFuncCol> beside, ExprType info) {
        List<String> names = beside.stream().map(TypedFuncCol::name).toList();
        List<TypedFuncCol> shown = g.leaves().stream().filter(l -> names.contains(l.name())).toList();
        if (shown.size() != names.size()) {
            throw refused("a sort or a cut of lists one of which is sorted or cut itself");
        }
        TypedVariable row = rowOf(g);
        List<TypedFuncCol> columns = new ArrayList<>(List.of(new TypedFuncCol(OBJECT, over(row, g.ofItsRow(row,
                g.leaves().stream().filter(l -> !names.contains(l.name())).toList())))));
        columns.addAll(shown);
        return new TypedProject(g.source(), columns, info);
    }

    // ---- what is done to all of them ---------------------------------------

    /** What is done to the rows, the first of it first, and the values it reads, a column each beside what is asked. */
    private record OnRows(List<TypedFuncCol> beside, List<UnaryOperator<TypedSpec>> steps) {
        TypedSpec done(TypedSpec rows) {
            TypedSpec out = rows;
            for (UnaryOperator<TypedSpec> step : steps) {
                out = step.apply(out);
            }
            return out;
        }
    }

    /** What {@code onAll} does to the objects, done to their rows. */
    private OnRows onRows(List<TypedSpec> onAll) {
        OnRows out = new OnRows(new ArrayList<>(), new ArrayList<>());
        for (TypedSpec op : onAll) {
            out.steps().add(switch (op) {
                case TypedSortBy s -> {
                    String by = beside(out.beside(), s.key());
                    yield r -> new TypedSort(r, List.of(new TypedSort.TypedSortKey(by, s.ascending(), null)), r.info());
                }
                case TypedFilter f -> {
                    String kept = beside(out.beside(), f.predicate());
                    yield r -> new TypedFilter(r, reading(r, kept), r.info(), TypedFilter.Stamp.NONE);
                }
                case TypedLimit l -> r -> new TypedLimit(r, l.count(), r.info());
                case TypedDrop d -> r -> new TypedDrop(r, d.count(), r.info());
                case TypedSlice s -> r -> new TypedSlice(r, s.start(), s.stop(), r.info(), s.function());
                default -> throw new IllegalStateException("resolver bug: no column holds what " + op.getClass()
                        .getSimpleName() + " asks of several lists put together");
            });
        }
        return out;
    }

    /** The name of the column of {@code columns} that {@code value} is now. */
    private String beside(List<TypedFuncCol> columns, TypedLambda value) {
        String name = "_k" + fresh.getAsInt();
        columns.add(new TypedFuncCol(name, value));
        return name;
    }

    private static NotImplementedException refused(String what) {
        return new NotImplementedException(CatalogFeature.SEVERAL_SETS, "a query over several lists of objects put"
                + " together reads " + what + ", which is not supported yet");
    }

    // ---- typed nodes ---------------------------------------------------------

    private static Type.Column column(TypedFuncCol c) {
        Type.Param value = c.fn().functionType().result();
        return new Type.Column(c.name(), value.type(), value.multiplicity().isMany() ? Multiplicity.Bounded.ZERO_ONE
                : value.multiplicity());
    }

    private static ExprType rows(List<Type.Column> columns) {
        return ExprType.one(Type.relation(new Type.RelationType(columns)));
    }

    private static TypedCInteger number(long n) {
        return new TypedCInteger(n, ExprType.one(Type.Primitive.INTEGER));
    }

    private TypedVariable variable(Type type) {
        return new TypedVariable("_l" + fresh.getAsInt(), ExprType.one(type));
    }

    /** The {@code column} of one of {@code rows}. */
    private TypedLambda reading(TypedSpec rows, String column) {
        Type.RelationType row = Type.requireRelationSchema(rows.info().type());
        Type.Column c = row.columns().stream().filter(k -> k.name().equals(column)).findFirst().orElseThrow();
        TypedVariable r = variable(row);
        return over(r, new TypedPropertyAccess(r, column, new ExprType(c.type(), c.multiplicity())));
    }

    private static TypedLambda over(TypedVariable v, TypedSpec body) {
        return new TypedLambda(List.of(v.name()), List.of(body), ExprType.one(new Type.FunctionType(
                List.of(new Type.Param(v.info().type(), v.info().multiplicity())),
                new Type.Param(body.info().type(), body.info().multiplicity()))));
    }
}
