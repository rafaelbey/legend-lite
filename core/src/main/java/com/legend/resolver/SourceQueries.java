// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.builtin.Pure;
import com.legend.compiler.element.MilestoningStrategy;
import com.legend.compiler.element.Temporal;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedCBoolean;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedCopyInstance;
import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedDrop;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedFrom;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedNewInstanceCast;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedRefusal;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedSubst;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.compiler.spec.typed.VarUse;
import com.legend.error.CatalogFeature;
import com.legend.error.MappingResolutionException;
import com.legend.error.NotImplementedException;
import com.legend.model.FunctionId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.stream.Stream;

/** A query over a class mapped in Pure, written as the same query over the class it maps from: each read of a
 *  property is the set's own line for it, over the source. It only writes: whether an object is there, how many rows a
 *  join gives and what a function of a list answers are the planner's, of this query as of any ({@link Questions}). */
final class SourceQueries {

    /** What this cannot write over the source: a refusal, once a class mapped in Pure is known to be read. */
    static final class Cannot extends RuntimeException {
        private final CatalogFeature feature;
        private final String what;

        Cannot(String what) {
            this(CatalogFeature.M2M_TRANSFORM, what);
        }

        Cannot(CatalogFeature feature, String what) {
            super(what, null, false, false);
            this.feature = feature;
            this.what = what;
        }
    }

    /** What is read as it was, each until its own step of the design
     *  (docs/designs/2026-12-24-model-to-model-whole.md, "Tier and landing"): a property several lines map; a union that
     *  {@link ListsTogether} does not take apart; what leads to a union whose sets may keep the same object, or are not
     *  all mapped in Pure; a dated class made of one that keeps no dates; and, of the objects of a set in tables, a
     *  question about another class's extent and a checked fetch. */
    static final class NotHere extends RuntimeException {
        NotHere() {
            super(null, null, false, false);
        }
    }

    /** What some code over a mapped class comes to over its source. */
    sealed interface Val permits Plain, Mapped {
        /** {@code other} objects, seen as these are. */
        Val seen(TypedSpec other);
    }

    /** A value as it is, or objects that are read as they are. {@code by}: what the query reads the objects by; null for
     *  objects of a source's own, which are asked of when the query over the source is. */
    record Plain(TypedSpec n, @com.legend.base.Nullable By by) implements Val {
        Plain(TypedSpec n) {
            this(n, null);
        }

        @Override public Plain seen(TypedSpec other) {
            return new Plain(other, by);
        }

        /** {@code to}, what a property of these leads to. */
        Plain leading(TypedSpec to) {
            return new Plain(to, by == null ? null : new By(by.mapping(), null, by.context()));
        }
    }

    /** What the objects of a class are read by. {@code of}: the set they are of; null where the query does not say. */
    record By(String mapping, @com.legend.base.Nullable OfSet of, StoreResolver.Context context) {}

    /** The set {@code setId} of {@code classFqn}, its root where null, and the sets of the union it is read as one of. */
    record OfSet(String classFqn, @com.legend.base.Nullable String setId, List<String> among) {}

    /** Objects of the class a set maps from, each seen through the set. {@code at}: the dates in force at them, which
     *  a dated property of theirs is read at where it names none: those the way to them states, else those they were
     *  themselves asked for at. Empty where there are none, null where they are not all read at one. {@code rows}: what
     *  holds them in tables, where a line led to them; null for those of the set's own extent, and where the class it
     *  maps from is in none. */
    record Mapped(TypedSpec base, ClassSources.PureSet set, @com.legend.base.Nullable List<TypedSpec> at,
            @com.legend.base.Nullable SourceRows rows) implements Val {
        @Override public Mapped seen(TypedSpec other) {
            return new Mapped(other, set, at, rows);
        }
    }

    /** Who wrote some code: the query; a mapping or its class, of the source's objects, which are given it; a set, of
     *  its own extent; or an earlier layer, into a graph's tree. */
    enum Code { QUERY, MAPPING, EXTENT, LAYER }

    /** What the variables of some code stand for. */
    record Env(Map<String, Val> vars, Code code) {
        static final Env QUERY = new Env(Map.of(), Code.QUERY);
        static final Env SOURCE = new Env(Map.of(), Code.EXTENT);
        static final Env MAPPING = new Env(Map.of(), Code.MAPPING);
        static final Env LAYER = new Env(Map.of(), Code.LAYER);

        /** Whether no query wrote the code: its lambdas' parameters are named afresh, so that none is read as a variable
         *  of the query around it. */
        boolean ofAMapping() {
            return code != Code.QUERY;
        }

        /** Whether a class the code reads is the source's own. */
        boolean ofTheSource() {
            return code == Code.EXTENT;
        }

        /** Whether the code says itself what it reads of a record: a query's reads, and those a layer handed on, are of
         *  rows. */
        boolean ofALine() {
            return code == Code.MAPPING || code == Code.EXTENT;
        }

        Env with(String name, Val value) {
            Map<String, Val> all = new HashMap<>(vars);
            all.put(name, value);
            return new Env(all, code);
        }

        Val of(TypedVariable v) {
            return vars.getOrDefault(v.name(), new Plain(v));
        }
    }

    record Written(TypedSpec query, StoreResolver.Context context) {}

    private final ClassSources sources;
    private final AssociationJoins joins;
    private final IntSupplier fresh;
    private final BiFunction<StoreResolver.Context, String, String> dispatch;
    private final StoreResolver.Context context;
    /** What the classes the sets map from are read in. */
    private final StoreResolver.Context sourceContext;
    /** The variables the query calls its own. */
    private final Set<String> named = new java.util.LinkedHashSet<>();
    /** The reads that lead to objects of another set of the mapping. */
    private final Set<TypedSpec> toAnother = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** The variables that stand for one object of an extent of the source's, and that extent. */
    private final Map<TypedSpec, TypedGetAll> rows = new java.util.IdentityHashMap<>();
    /** The variables that stand for one of some objects, and those objects. */
    private final Map<TypedSpec, TypedSpec> ones = new java.util.IdentityHashMap<>();
    /** The reads that are the column of the query's own being evaluated: a list that one gives is a row for each of
     *  its values. */
    private final Set<TypedSpec> asRows = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** The dates the query's root class is read at. */
    private final List<TypedSpec> rootDates;
    /** The sets of the union whose one the query is of. */
    private final List<String> among;
    /** Whether the query's root class is mapped in Pure. */
    private final boolean fromPure;
    /** A column of a table of the query's mapping may hold a document, so a read of the query's own is asked whether
     *  it goes into one, as a line's is. */
    private final boolean columns;
    /** What the query reads that is not in tables as it stands: classes mapped in Pure, and properties that only another
     *  of the sets it is {@link #among} maps. */
    private final List<String> notInTables = new ArrayList<>();
    private static final java.util.function.Predicate<TypedSpec> IS_HELD = c -> c instanceof TypedPropertyAccess read
            && RowReads.heldAt(read.property()) != null;
    private final SourceTrees trees;

    private SourceQueries(TypedSpec query, TypedGetAll root, ClassSources sources, AssociationJoins joins,
            IntSupplier fresh,
            BiFunction<StoreResolver.Context, String, String> dispatch, StoreResolver.Context context,
            StoreResolver.Context sourceContext, boolean fromPure, List<String> among, boolean columns) {
        Questions.Places.variables(query, named);
        this.among = among;
        this.columns = columns;
        this.context = context;
        this.joins = joins;
        this.dispatch = dispatch;
        this.sources = sources;
        this.fresh = fresh;
        this.sourceContext = sourceContext;
        this.rootDates = root.milestoning();
        this.fromPure = fromPure;
        if (fromPure) {
            notInTables.add(root.classFqn());
        }
        this.trees = new SourceTrees(this, sources);
    }

    /** {@code n}, a query, over the source of the set its root class is mapped by: the objects it ends in, where it
     *  ends in some, are written with the values their set gives one. Of a root class in tables, only what leads to
     *  objects of a set mapped in Pure is written over that set's source. Of one of the sets {@code among}, a union's,
     *  what only another of them maps is nothing. Null where the query reads no set mapped in Pure, or one read as it
     *  was. */
    static @com.legend.base.Nullable Written of(TypedSpec n, List<String> among, ClassSources sources,
            AssociationJoins joins, IntSupplier fresh, BiFunction<StoreResolver.Context, String, String> dispatch,
            StoreResolver.Context context) {
        TypedGetAll root = root(n);
        if (root == null || QuestionPlanner.holds(root) || JsonSourceFrame.mappingOf(root.setId()) != null) {
            return null;
        }
        String mapping = mappingOf(root.classFqn(), dispatch, context);
        ClassSources.PureSet set = mapping == null ? null : sources.pureSet(mapping, root.classFqn(), root.setId());
        // a query that reads a record already has been written here: its reads are not asked again
        boolean columns = mapping != null && sources.mayHoldDocuments(mapping) && !n.anyNode(IS_HELD);
        StoreResolver.Context in = set != null ? sources.contextOf(set, context)
                : mapping != null && (!among.isEmpty() || !sources.links().none() || sources.mayLeadToPure(mapping)
                        || columns) ? context : null;
        if (in == null) {
            return null;
        }
        SourceQueries queries = new SourceQueries(n, root, sources, joins, fresh, dispatch, context, in, set != null,
                among, columns);
        try {
            Val over = queries.eval(n, Env.QUERY);
            TypedSpec step = queries.stepOf(n);
            if (step != null) {
                throw new Cannot(CatalogFeature.M2M_NESTED_SET, "the objects that '" + Questions.propertyOf(step)
                        + "' leads to as its rows");
            }
            if (!queries.notInTables.isEmpty()) {
                return new Written(over instanceof Mapped m ? queries.trees.values(m) : base(over), in);
            }
            // all in tables: written only where a read of its own takes a record of a column's document
            return columns && base(over).anyNode(IS_HELD) ? new Written(base(over), in) : null;
        } catch (NotHere | Cannot not) {
            if (not instanceof Cannot why && !queries.notInTables.isEmpty()) {
                throw new NotImplementedException(why.feature, "a query over " + (set != null ? "a class mapped in Pure, '"
                        + root.classFqn() + "'" : "'" + root.classFqn() + "', whose associations lead to a class mapped in"
                        + " Pure") + ", reads " + why.what + ", which is not supported yet");
            }
        }
        return stepByStep(n, sources, context);
    }

    /** {@code n} with no value read as a record holds it ({@link #asHeld}); null where it reads none so. */
    private static @com.legend.base.Nullable Written stepByStep(TypedSpec n, ClassSources sources,
            StoreResolver.Context context) {
        return !n.anyNode(c -> c instanceof TypedPropertyAccess pa && RowReads.heldAt(pa.property()) != null) ? null
                : new Written(n.rewriteNodes(c -> true, c -> c instanceof TypedPropertyAccess pa
                        && RowReads.heldAt(pa.property()) instanceof List<RowReads.Step> path
                                ? walked(sources.ctx(), pa.source(), path) : c), context);
    }

    /** What {@code path} leads to from {@code object}. */
    static TypedSpec walked(com.legend.compiler.element.ModelContext ctx, TypedSpec object, List<RowReads.Step> path) {
        TypedSpec n = object;
        for (RowReads.Step step : path) {
            var p = ctx.findProperty(((Type.ClassType) java.util.Objects.requireNonNull(
                    Type.asClassType(n.info().type()))).fqn(), step.property()).orElseThrow();
            n = new TypedPropertyAccess(n, step.property(), through(n, new ExprType(p.type(), p.multiplicity())));
            n = step.one() ? JsonSourceFrame.one(ctx, n) : n;
        }
        return n;
    }

    /** The step by which the query {@code n} comes to ask of the objects of another set than its root's, as
     *  {@code people} in {@code Firm.all().people->filter(...)}; null where none does. A path to a value is read of the
     *  objects it starts from, but for what leads to the last list of it, where those are cut. */
    private @com.legend.base.Nullable TypedSpec stepOf(TypedSpec n) {
        if (Type.asClassType(n.info().type()) instanceof Type.ClassType) {
            return stepAmong(n);
        }
        TypedSpec from = n instanceof TypedSerialize ? StoreResolver.serializedChain(n) : n.children().get(0);
        if (n instanceof TypedPropertyAccess) {
            TypedSpec start = from;
            while (Questions.isRead(start)) {
                start = Questions.readOf(start);
            }
            boolean cut = FlattenOps.rowCountOpBelow(start);
            while (from != start && !(cut && from.info().multiplicity().isMany())) {
                from = Questions.readOf(from);
            }
        }
        return stepAmong(from);
    }

    private @com.legend.base.Nullable TypedSpec stepAmong(@com.legend.base.Nullable TypedSpec objects) {
        TypedSpec cur = objects;
        while (cur != null && !toAnother.contains(cur)) {
            TypedSpec each = cur instanceof TypedMap m ? stepAmong(m.mapper().body().get(0)) : null;
            if (each != null) {
                return each;
            }
            cur = cur instanceof TypedFrom f ? f.source() : Questions.stepFrom(cur);
        }
        return cur;
    }

    /** Whether {@code objects} are a table's that the query itself reads, a column of which may hold a document: what
     *  it reads of them is asked whether it goes into one, as a line's read is. */
    private boolean ofItsOwn(Val objects) {
        return columns && objects instanceof Plain p && p.by() != null;
    }

    /** {@code to}, which {@code read} gives of the {@code property} of {@code of}. */
    private Val led(TypedSpec read, Val of, String property, Val to) {
        TypedSpec line = of instanceof Mapped m ? m.set().ctor().properties().get(property) : null;
        if (to instanceof Mapped || line != null && Pipelines.unwrapToOne(line) instanceof TypedNewInstanceCast) {
            toAnother.add(read);
        }
        return to;
    }

    /** What {@code written} writes, where that reads what is {@link #notInTables}; null where it reads none. */
    <T> @com.legend.base.Nullable T ofPure(java.util.function.Supplier<T> written) {
        int before = notInTables.size();
        T out = written.get();
        return notInTables.size() > before ? out : null;
    }

    private static NotImplementedException refused(ClassSources.PureSet set, String property, Cannot why) {
        return new NotImplementedException(why.feature, "property '" + property + "' of '" + set.classFqn()
                + "' is not supported: its transform in '" + set.mappingFqn() + "' reads " + why.what);
    }

    /** The line of {@code property} for the objects {@code m}; null where there is none, or it only passes on a property
     *  those they are read from do not have, and is as unmapped. One that computes with such a property is refused. */
    @com.legend.base.Nullable TypedSpec mapped(Mapped m, String property) {
        ClassSources.PureSet set = m.set();
        TypedSpec e = set.ctor().properties().get(property);
        String out = e == null || madeIn(m.base()) != null ? null : sources.leftOut(set, m.rows(), e, context);
        if (out == null) {
            return e;
        }
        if (e instanceof TypedPropertyAccess) {
            return null;
        }
        throw refused(set, property, new Cannot("'$" + set.srcVar() + "." + out + "', a property of source class '"
                + set.from().fqn() + "' its own mapping leaves out"));
    }

    private static @com.legend.base.Nullable TypedGetAll root(TypedSpec n) {
        TypedSpec cur = n;
        while (true) {
            if (cur instanceof TypedGetAll g) {
                return g;
            }
            if (cur.children().isEmpty()) {
                return null;
            }
            cur = cur.children().get(0);
        }
    }

    // ---- values ----------------------------------------------------------

    static TypedSpec base(Val v) {
        return v instanceof Mapped m ? m.base() : ((Plain) v).n();
    }

    TypedSpec plain(TypedSpec n, Env env) {
        Val v = eval(n, env);
        if (v instanceof Mapped m) {
            throw new Cannot("a whole object of " + m.set().classFqn() + " in " + n.getClass().getSimpleName());
        }
        return base(v);
    }

    Val eval(TypedSpec n, Env env) {
        return switch (n) {
            case TypedVariable v -> env.of(v);
            case TypedGetAll g -> env.ofTheSource() ? new Plain(g)
                    : extent((TypedGetAll) g.mapChildren(k -> plain(k, env)));
            case TypedFrom f when Type.asClassType(f.info().type()) instanceof Type.ClassType -> eval(f.source(), env);
            case TypedFrom f -> throw new Cannot("a from() inside");
            case TypedFilter f -> {
                Val s = eval(f.source(), env);
                yield over(s, b -> new TypedFilter(b, lambda(s instanceof Mapped && !env.ofAMapping()
                        ? sources.placed(f.predicate()) : f.predicate(), s, b, env), some(b), f.stamp()));
            }
            case TypedSortBy sb -> {
                Val s = eval(sb.source(), env);
                yield over(s, b -> new TypedSortBy(b, lambda(sb.key(), s, b, env), sb.ascending(), sb.keyAlias(),
                        b.info()));
            }
            case TypedLimit l -> over(eval(l.source(), env), b -> new TypedLimit(b, l.count(), at(b, l.info())));
            case TypedDrop d -> over(eval(d.source(), env), b -> new TypedDrop(b, d.count(), at(b, d.info())));
            case TypedSlice s -> over(eval(s.source(), env), b -> new TypedSlice(b, s.start(), s.stop(),
                    at(b, s.info()), s.function()));
            case TypedDistinct d -> over(eval(d.source(), env), b -> new TypedDistinct(b, d.columns(), at(b, d.info())));
            case TypedMap m -> map(eval(m.source(), env), m, env);
            case TypedProject p -> {
                Val s = eval(p.source(), env);
                TypedSpec base = base(s);
                List<TypedFuncCol> columns = new ArrayList<>();
                for (TypedFuncCol c : p.columns()) {
                    List<TypedSpec> path = new ArrayList<>();
                    TypedSpec read = env.ofALine() ? null : c.fn().body().get(c.fn().body().size() - 1);
                    for (; read instanceof TypedPropertyAccess of; read = of.source()) {
                        path.add(read);
                    }
                    asRows.addAll(path);
                    try {
                        columns.add(new TypedFuncCol(c.name(), lambda(c.fn(), s, base, env), c.documentation()));
                    } finally {
                        path.forEach(asRows::remove);
                    }
                }
                yield new Plain(new TypedProject(base, columns, p.info()));
            }
            case TypedGroupBy g -> {
                Val s = eval(g.source(), env);
                TypedSpec base = base(s);
                List<TypedGroupBy.GroupKey> keys = g.keys().stream().map(k -> new TypedGroupBy.GroupKey(k.column(),
                        k.fn().map(fn -> lambda(fn, s, base, env)))).toList();
                List<TypedAggCol> aggs = g.aggs().stream().map(a -> new TypedAggCol(a.name(),
                        lambda(a.map(), s, base, env, true), a.reduce(), a.order().stream().map(o ->
                        new TypedAggCol.AggOrder(lambda(o.key(), s, base, env), o.ascending(), o.nullOrder())).toList()))
                        .toList();
                yield new Plain(new TypedGroupBy(base, keys, aggs, g.info()));
            }
            case TypedSerialize s -> new Plain(trees.serialize(s, env));
            case TypedPropertyAccess pa -> {
                Val of = eval(pa.source(), env);
                if (of instanceof Plain objects && !asRows.contains(pa)) {
                    notAListBehindAJoin(objects.n(), pa.property(), env.ofALine());
                }
                Val value = read(of, pa);
                yield env.ofAMapping() && RowReads.isNone(base(value)) ? nothing(base(value).info().type())
                        : led(pa, of, pa.property(), env.ofALine() || ofItsOwn(of)
                                ? asHeld(pa, env, value) : value);
            }
            case TypedMilestonedAccess ma -> {
                List<TypedSpec> dates = ma.dates().stream().map(d -> plain(d, env)).toList();
                Val of = eval(ma.source(), env);
                yield led(ma, of, ma.property(), read(of, ma, dates));
            }
            case TypedNewInstanceCast c when c.source() instanceof TypedNewInstance made ->
                    new Plain(c.withChildren(List.of(made.mapChildren(k -> plain(k, env)))));
            case TypedNewInstanceCast c -> throw new Cannot("a cast outside a transform");
            case TypedRefusal r -> throw r.atUse();
            case TypedIf i -> choice(i, env);
            case TypedNativeCall c -> {
                Val value = call(c, env);
                yield Pipelines.isHeldToOne(c) && (env.ofALine() || ofItsOwn(value)) ? asHeld(c, env, value) : value;
            }
            case TypedLambda l -> new Plain(inner(l, env, null));
            default -> {
                List<TypedSpec> parts = new ArrayList<>();
                yield new Plain(n.mapChildren(k -> {
                    parts.add(k instanceof TypedLambda l && !parts.isEmpty() ? inner(l, env, parts.get(0)) : plain(k, env));
                    return parts.get(parts.size() - 1);
                }));
            }
        };
    }

    /** {@code info}, a property's, read of {@code source}: it may lack what its source may, and be as many. */
    static ExprType through(TypedSpec source, ExprType info) {
        if (!(source.info().multiplicity() instanceof Multiplicity.Bounded s)
                || !(info.multiplicity() instanceof Multiplicity.Bounded p) || s.isToOne() && s.lower() > 0) {
            return info;
        }
        return new ExprType(info.type(), s.isToOne() && p.isToOne() ? Multiplicity.Bounded.ZERO_ONE
                : Multiplicity.Bounded.ZERO_MANY);
    }

    private static ExprType at(TypedSpec base, ExprType info) {
        return new ExprType(base.info().type(), info.multiplicity());
    }

    /** The type of some of {@code objects}, or of none. */
    private static ExprType some(TypedSpec objects) {
        return new ExprType(objects.info().type(), toOne(objects) ? Multiplicity.Bounded.ZERO_ONE
                : Multiplicity.Bounded.ZERO_MANY);
    }

    /** {@code v} of other objects of its own: what {@code f} makes of those it has. */
    private static Val over(Val v, java.util.function.UnaryOperator<TypedSpec> f) {
        return v.seen(f.apply(base(v)));
    }

    private Val map(Val of, TypedMap m, Env env) {
        TypedLambda l = m.mapper();
        if (l.parameters().size() != 1 || l.body().size() != 1) {
            throw new Cannot("a mapper of several statements");
        }
        String p = l.parameters().get(0);
        return each(base(of), name(p, of, env), v -> eval(l.body().get(0), env.with(p, of.seen(v))));
    }

    /** What a lambda's parameter {@code p}, one of {@code of} where it is given objects, is called: as the query calls
     *  it, unless a date some object here is read at reads another variable of that name. */
    private String name(String p, @com.legend.base.Nullable Val of, Env env) {
        return env.ofAMapping() || env.vars().containsKey(p) || of != null && datedBy(of, p)
                || env.vars().values().stream().anyMatch(v -> datedBy(v, p)) ? unused() : p;
    }

    /** A name for a variable that neither the query nor anything written here uses. */
    String unused() {
        String name = "_s" + fresh.getAsInt();
        return named.contains(name) ? unused() : name;
    }

    private static boolean datedBy(Val v, String name) {
        return v instanceof Mapped m && m.at() != null && m.at().stream().anyMatch(d -> VarUse.reads(d, name));
    }

    /** {@code objects}, where they are the first of a list that a row leads to and that may hold several; else null.
     *  A reader of rows passes over that first, which a graph and a question of the whole list do not. */
    private static @com.legend.base.Nullable TypedNativeCall firstOfAList(TypedSpec objects) {
        TypedSpec first = objects;
        while (Pipelines.unwrapToOne(first) != first) {
            first = Pipelines.unwrapToOne(first);
        }
        if (!(first instanceof TypedNativeCall c && ClassSorts.isFirstLike(c)
                && Type.asClassType(c.info().type()) instanceof Type.ClassType)) {
            return null;
        }
        TypedSpec list = c.args().get(0);
        while (list instanceof TypedFilter f) {   // what a filter keeps of one object is one at most
            list = f.source();
        }
        TypedSpec from = list;
        while (Questions.stepFrom(from) instanceof TypedSpec before) {
            from = before;
        }
        return !toOne(list) && from instanceof TypedVariable ? c : null;
    }

    /** Refuses {@code objects}, each to be read as {@code what} says, where they are {@link #firstOfAList}. */
    private static void apiece(TypedSpec objects, String what) {
        if (firstOfAList(objects) != null) {
            throw new Cannot(what + " of the first of a list of objects");
        }
    }

    /** {@code pa} of the {@code first} of a list, with or without a {@code toOne()} around it: the first of the values
     *  that the list's objects have, where each has one. An object that the first holds is not read on: its values
     *  would be taken of rows chosen apart from the first's own. */
    private TypedSpec ofTheFirst(TypedNativeCall first, TypedPropertyAccess pa) {
        boolean each = Type.asClassType(first.info().type()) instanceof Type.ClassType owner
                && sources.ctx().findProperty(owner.fqn(), pa.property()).filter(p -> p.multiplicity()
                        instanceof Multiplicity.Bounded b && b.isToOne() && b.lower() > 0).isPresent();
        if (!each || Type.asClassType(pa.info().type()) instanceof Type.ClassType) {
            throw new Cannot("'" + pa.property() + "' of the first of a list of objects");
        }
        TypedSpec list = apart(first.args().get(0));
        return first.withChildren(List.of(new TypedPropertyAccess(list, pa.property(),
                new ExprType(pa.info().type(), Multiplicity.Bounded.ZERO_MANY)))).withInfo(pa.info());
    }

    /** What {@code value} gives of each of {@code objects}, one of them called {@code each}. */
    private Val each(TypedSpec objects, String each, Function<TypedVariable, Val> value) {
        apiece(objects, "a function");
        TypedVariable v = new TypedVariable(each, ExprType.one(objects.info().type()));
        ones.put(v, objects);
        return over(value.apply(v), n -> {
            TypedSpec path = Type.asClassType(n.info().type()) instanceof Type.ClassType ? walkedOn(n, each, objects) : null;
            return path != null ? path : new TypedMap(objects, over(v, n), of(objects, n.info()));
        });
    }

    /** {@code to}, which only walks on from the object {@code each}, as the path it is from {@code objects}:
     *  {@code $x.boss->map(b|$b.next)} is {@code $x.boss.next}. Null where it does more. */
    private @com.legend.base.Nullable TypedSpec walkedOn(TypedSpec to, String each, TypedSpec objects) {
        if (to instanceof TypedVariable v) {
            return v.name().equals(each) ? objects : null;
        }
        if (!Questions.isRead(to) && !(to instanceof TypedFilter)) {
            return null;
        }
        List<TypedSpec> parts = new ArrayList<>(to.children());
        TypedSpec from = walkedOn(parts.get(0), each, objects);
        if (from == null || !toOne(objects) && parts.stream().skip(1).anyMatch(p -> VarUse.reads(p, each))) {
            return null;
        }
        parts.replaceAll(p -> TypedSubst.apply(p, Map.of(each, objects)));
        parts.set(0, from);
        return to.withChildren(parts).withInfo(to instanceof TypedFilter ? some(from) : of(from, to.info()));
    }

    /** {@code info}, a property's, read of {@code objects} ({@link #through}): no list, where they are one object that
     *  the row holds itself and its set's own filter may leave out, or what is read behind it. */
    private ExprType of(TypedSpec objects, ExprType info) {
        if (info.multiplicity().isMany() && toOne(objects)
                && isLeftOut(objects, f -> toOne(f.source()) && inTheRow(f.source()))) {
            throw new Cannot("a list of an object that its set's filter may leave out");
        }
        return through(objects, info);
    }

    /** Whether {@code object} is the row's own, or one that a property leads to within its owner's row. */
    private boolean inTheRow(TypedSpec object) {
        TypedSpec of = Pipelines.unwrapToOne(object);
        if (!Questions.isRead(of) || RowReads.held(List.of()).equals(Questions.propertyOf(of))) {
            return of instanceof TypedVariable;
        }
        String owner = ((Type.ClassType) java.util.Objects.requireNonNull(
                Type.asClassType(Questions.readOf(of).info().type()))).fqn();
        String mapping = mappingOf(owner, dispatch, sourceContext);
        return mapping == null || sources.embeds(mapping, owner, Questions.propertyOf(of), sourceContext);
    }

    /** Whether {@code objects} are what {@code such} a filter of a set's own leaves, or are read behind that. */
    private boolean isLeftOut(TypedSpec objects, java.util.function.Predicate<TypedFilter> such) {
        return objects instanceof TypedFilter f && f.stamp() == TypedFilter.Stamp.OF_A_SET && such.test(f)
                || !objects.children().isEmpty() && isLeftOut(objects.children().get(0), such);
    }

    /** {@code l}, of one of {@code of}, over one of {@code base}, the source's objects those are now. */
    private TypedLambda lambda(TypedLambda l, Val of, TypedSpec base, Env env) {
        return lambda(l, of, base, env, false);
    }

    /** {@code whole}: it may give the object itself. */
    private TypedLambda lambda(TypedLambda l, Val of, TypedSpec base, Env env, boolean whole) {
        return lambda(l, of, base, env, whole, false);
    }

    /** {@code asked}: it is part of a question of the objects as a whole. */
    private TypedLambda lambda(TypedLambda l, Val of, TypedSpec base, Env env, boolean whole, boolean asked) {
        if (!asked) {
            apiece(base, "a function");
        }
        if (l.parameters().size() != 1) {
            throw new Cannot("a lambda of " + l.parameters().size() + " parameters");
        }
        String p = l.parameters().get(0);
        TypedVariable v = new TypedVariable(name(p, of, env), ExprType.one(base.info().type()));
        isOneOf(v, base);
        Env in = env.with(p, of.seen(v));
        List<TypedSpec> body = new ArrayList<>();
        for (TypedSpec b : l.body()) {
            Val value = eval(b, in);
            if (value instanceof Mapped m && !(whole && m.base() == v)) {
                throw new Cannot("a whole object of " + m.set().classFqn() + " from a lambda");
            }
            body.add(base(value));
        }
        return new TypedLambda(List.of(v.name()), body, ExprType.one(new Type.FunctionType(
                List.of(new Type.Param(v.info().type(), Multiplicity.Bounded.ONE)),
                new Type.Param(body.get(body.size() - 1).info().type(), l.functionType().result().multiplicity()))),
                l.quoted());
    }

    /** {@code l}, whose parameters are given it by no objects of a chain here; its one parameter is one of
     *  {@code objects}, where they are of its class. */
    private TypedLambda inner(TypedLambda l, Env env, @com.legend.base.Nullable TypedSpec objects) {
        Env in = env;
        List<String> params = new ArrayList<>();
        for (int i = 0; i < l.parameters().size(); i++) {
            var p = l.functionType().params().get(i);
            TypedVariable v = new TypedVariable(name(l.parameters().get(i), null, env),
                    new ExprType(p.type(), p.multiplicity()));
            params.add(v.name());
            if (objects != null && l.parameters().size() == 1 && Type.asClassType(p.type()) instanceof Type.ClassType of
                    && of.equals(Type.asClassType(objects.info().type()))) {
                ones.put(v, objects);
            }
            in = in.with(l.parameters().get(i), new Plain(v));
        }
        Env body = in;
        return new TypedLambda(params, l.body().stream().map(b -> plain(b, body)).toList(), l.info(), l.quoted());
    }

    static List<TypedSpec> branches(TypedIf i) {
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(i.thenBranch()), i.elseBranch().stream())
                .map(LiteralFolds::unthunk).toList();
    }

    private Val choice(TypedIf i, Env env) {
        List<Val> branches = branches(i).stream().map(b -> eval(b, env)).toList();
        if (branches.stream().anyMatch(Mapped.class::isInstance)) {
            throw new Cannot("an object chosen by an if");
        }
        return new Plain(new TypedIf(plain(i.condition(), env), rethunk(i.thenBranch(), base(branches.get(0))),
                i.elseBranch().map(b -> rethunk(b, base(branches.get(1)))), i.info()));
    }

    private static TypedSpec rethunk(TypedSpec was, TypedSpec now) {
        return was instanceof TypedLambda l && l.parameters().isEmpty()
                ? new TypedLambda(List.of(), List.of(now), l.info(), l.quoted()) : now;
    }

    /** The natives that hand on the objects they are given: some of them, or all in another order. */
    private static final Set<FunctionId> KEEPS = ids(Pure.AT_COLLECTION_FIRST, Pure.AT_COLLECTION_HEAD,
            Pure.AT_COLLECTION_LAST, Pure.AT_COLLECTION_AT, Pure.AT_MULTIPLICITY_TO_ONE,
            Pure.AT_MULTIPLICITY_TO_ONE_MANY, Pure.AT_COLLECTION_TAKE, Pure.AT_COLLECTION_DROP,
            Pure.AT_COLLECTION_SLICE, Pure.AT_COLLECTION_LIMIT, Pure.AT_COLLECTION_INIT, Pure.AT_COLLECTION_TAIL,
            Pure.AT_COLLECTION_REVERSE, Pure.AT_COLLECTION_REMOVE_DUPLICATES, Pure.AT_COLLECTION_DISTINCT,
            Pure.AT_COLLECTION_SORT, Pure.AT_COLLECTION_SORT_BY);
    /** The natives that answer one value of the objects they are given. */
    private static final Set<FunctionId> SUMS = ids(Pure.AT_COLLECTION_SIZE, Pure.AT_COLLECTION_COUNT,
            Pure.AT_COLLECTION_IS_EMPTY, Pure.AT_COLLECTION_IS_NOT_EMPTY, Pure.AT_COLLECTION_EXISTS,
            Pure.AT_COLLECTION_FOR_ALL);

    @SafeVarargs
    private static Set<FunctionId> ids(List<FunctionId>... natives) {
        Set<FunctionId> out = new java.util.LinkedHashSet<>();
        for (List<FunctionId> n : natives) {
            out.addAll(n);
        }
        return java.util.Collections.unmodifiableSet(out);
    }

    private Val call(TypedNativeCall c, Env env) {
        if (c.args().isEmpty()) {
            return new Plain(c);
        }
        Val head = eval(c.args().get(0), env);
        FunctionId id = c.callee().id();
        if (Pure.AT_COLLECTION_CONCATENATE.contains(id) && c.args().size() == 2) {
            Val next = eval(c.args().get(1), env);
            if (!(head instanceof Plain && next instanceof Plain)) {
                return together(head, next, c);
            }
            return new Plain(c.withChildren(List.of(base(head), base(next))),
                    java.util.Objects.equals(((Plain) head).by(), ((Plain) next).by()) ? ((Plain) head).by() : null);
        }
        if (head instanceof Plain p) {
            List<TypedSpec> args = new ArrayList<>(List.of(p.n()));
            c.args().stream().skip(1).forEach(a -> args.add(p.by() != null && a instanceof TypedLambda l
                    && l.parameters().size() == 1 ? lambda(l, p, p.n(), env, false, SUMS.contains(id))
                    : a instanceof TypedLambda l ? inner(l, env, p.n()) : plain(a, env)));
            return new Plain(c.withChildren(args), p.by());
        }
        Mapped m = (Mapped) head;
        String name = c.callee().qualifiedName();
        boolean keeps = KEEPS.contains(id) || Pure.isToOneCall(name);
        if (!keeps && !SUMS.contains(id)) {
            throw new Cannot("an object of " + m.set().classFqn() + " given to " + name);
        }
        if (!keeps && !Questions.isOfTheRow(m.base()) && isLeftOut(m.base(), f -> f.source() instanceof TypedVariable)) {
            throw new Cannot("whether what the row's own object leads to is there, or how many are, where its set's"
                    + " filter may leave that object out");
        }
        List<TypedSpec> args = new ArrayList<>(List.of(m.base()));
        c.args().stream().skip(1).forEach(a -> args.add(a instanceof TypedLambda l
                ? lambda(l, m, m.base(), env, false, !keeps) : plain(a, env)));
        TypedSpec out = c.withChildren(args);
        return keeps ? m.seen(out.withInfo(at(m.base(), c.info()))) : new Plain(out);
    }

    /** {@code c}, two lists of objects joined together, one of them at least of a set's. */
    private Val together(Val a, Val b, TypedNativeCall c) {
        if (a instanceof Mapped m && b instanceof Mapped o && m.set().isSameAs(o.set())
                && java.util.Objects.equals(m.at(), o.at())) {
            SourceRows rows = m.rows() == null && o.rows() == null ? null
                    : new SourceRows.Together(java.util.stream.Stream.of(m, o).map(this::rowsOf)
                            .map(r -> r == null ? SourceRows.NOT_TOLD : r).toList());
            return new Mapped(c.withChildren(List.of(m.base(), o.base())).withInfo(at(m.base(), c.info())),
                    m.set().equals(o.set()) ? m.set() : sources.regiven(m.set(), rows, context), m.at(), rows);
        }
        if (a instanceof Plain p && empty(p.n())) {
            return b;
        }
        if (b instanceof Plain p && empty(p.n())) {
            return a;
        }
        throw new Cannot("objects of two sources joined into one list");
    }

    // ---- what is read ------------------------------------------------------

    /** Whether the rows of the objects that {@code v} is one of have {@code property} under its own name: not where the
     *  objects are read as a class under their rows' own, and that class adds it. */
    boolean rowsName(TypedVariable v, String property) {
        for (TypedSpec from = ones.get(v); from != null && !Questions.isRead(from); from = Questions.stepFrom(from)) {
            TypedSpec read = Questions.stepFrom(from);
            if (read != null && Type.asClassType(read.info().type()) instanceof Type.ClassType rows
                    && Type.asClassType(from.info().type()) instanceof Type.ClassType as && !as.equals(rows)
                    && sources.ctx().isSubtype(as.fqn(), rows.fqn())
                    && sources.ctx().findProperty(rows.fqn(), property).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** Says that {@code v} stands for one of {@code objects}. */
    void isOneOf(TypedVariable v, TypedSpec objects) {
        ones.put(v, objects);
        TypedSpec from = objects;
        while (from != null && !Questions.isRead(from) && !(from instanceof TypedMap)) {
            if (from instanceof TypedGetAll extent) {
                rows.put(v, extent);
            }
            from = Questions.stepFrom(from);
        }
    }

    /** {@code value}, what {@code read} of a line comes to: where it is a path into a JSON record, its plain values are
     *  the record's own, one list as it holds them, where a path of the query's has a row for each object on the way, as
     *  one over tables does; and what its {@code toOne()} is of is one value, or an error. */
    private Val asHeld(TypedSpec read, Env env, Val value) {
        TypedSpec object = read;
        while (Questions.stepFrom(object) instanceof TypedSpec from) {
            object = from;
        }
        if (!(object instanceof TypedVariable v) || !toOne(base(env.of(v)))) {
            return value;
        }
        TypedSpec n = base(value);
        List<RowReads.Step> path = new ArrayList<>();
        TypedVariable row = walk(n, path);
        TypedGetAll extent = rows.get(row);
        boolean objects = Type.asClassType(n.info().type()) instanceof Type.ClassType;
        InColumn in = extent == null ? null : columnAt(extent, path);
        if (extent != null && in != null) {
            Val held = ofColumn(value, n, java.util.Objects.requireNonNull(row), extent.classFqn(), path, in,
                    !env.ofALine());
            // a read of the query's own that takes no record of the document stays as the program wrote it
            return env.ofALine() || base(held).anyNode(IS_HELD) || n.anyNode(IS_HELD) ? held : value;
        }
        if (!env.ofALine()) {
            return value;
        }
        // one value behind more than three objects has a row for each, where none of them is held to one
        boolean far = !objects && toOne(n) && path.size() > 4
                && path.subList(0, path.size() - 1).stream().noneMatch(RowReads.Step::one);
        if (far || path.stream().noneMatch(RowReads.Step::one) && (objects || path.size() < 2) || !isHeld(extent, path)) {
            return value;
        }
        if (!objects || JsonSourceFrame.mappingOf(java.util.Objects.requireNonNull(extent).setId()) == null) {
            return value.seen(new TypedPropertyAccess(java.util.Objects.requireNonNull(row), RowReads.held(path), n.info()));
        }
        // the one object of a step of its own, from the one before it
        if (!(Pipelines.isHeldToOne(n) && Pipelines.unwrapToOne(n) instanceof TypedPropertyAccess step)) {
            return value;
        }
        if (!toOne(step.source())) {
            throw new Cannot(CatalogFeature.M2M_TRANSFORM_OVER_TO_MANY, "toOne() of the '" + step.property()
                    + "' of several objects of a JSON document");
        }
        return value.seen(new TypedPropertyAccess(step.source(), RowReads.held(List.of(
                new RowReads.Step(step.property(), true))), n.info()));
    }

    /** A step {@code at} of a path that leads to a JSON document in a column of the rows the path has come to;
     *  {@code line}: what the rows' own set writes of the document, an object of the single plain values it reads. */
    private record InColumn(int at, @com.legend.base.Nullable TypedSpec line) {
        /** Whether the set's own object has the single value that {@code path} leads to behind the document. */
        boolean reads(List<RowReads.Step> path) {
            TypedSpec made = line;
            for (RowReads.Step step : path.subList(at + 1, path.size())) {
                made = made != null && Pipelines.unwrapToOne(made) instanceof TypedNewInstance object
                        ? object.properties().get(step.property()) : null;
            }
            return made != null;
        }
    }

    /** The step of {@code path} that leads to a JSON document in a column of the rows the path has come to, from those
     *  of {@code extent}, a table's; null where none does. */
    private @com.legend.base.Nullable InColumn columnAt(TypedGetAll extent, List<RowReads.Step> path) {
        String mapping = JsonSourceFrame.mappingOf(extent.setId()) != null ? null
                : mappingOf(extent.classFqn(), dispatch, sourceContext);
        if (mapping == null || sources.pureSet(mapping, extent.classFqn(), extent.setId()) != null) {
            return null;
        }
        SourceRows at = new SourceRows.One(sources.get(mapping, extent.classFqn(), extent.setId(), sourceContext));
        for (int i = 0; i < path.size(); i++) {
            String step = path.get(i).property();
            if (at instanceof SourceRows.One one && one.rows().bindings().containsKey(RowReads.held(List.of(
                    new RowReads.Step(step, false))))) {
                return new InColumn(i, one.rows().bindings().get(step));
            }
            at = at.behind(step, sources, joins);
        }
        return null;
    }

    /** {@code value}, what the read {@code n} of a line comes to, where {@code path} leads from {@code row}, of
     *  {@code classFqn}, at its step {@code column} into the document that a column of a table holds. The document's
     *  object is a step from the row that holds it, and so are the objects it holds; one plain value behind single
     *  objects is read as the program wrote it, of the column, where the rows' own set reads it so; any other plain
     *  value, a list of them, and what lies behind a list, is the document's own, read in place, but where the read is
     *  the query's own ({@code each}), which has a row for each object on the way. */
    private Val ofColumn(Val value, TypedSpec n, TypedVariable row, String classFqn, List<RowReads.Step> path,
            InColumn in, boolean each) {
        int column = in.at();
        if (Type.asClassType(n.info().type()) instanceof Type.ClassType) {
            return column < path.size() - 1 || !(Pipelines.unwrapToOne(n) instanceof TypedPropertyAccess step) ? value
                    : value.seen(new TypedPropertyAccess(step.source(), RowReads.held(List.of(new RowReads.Step(
                            path.get(column).property(), false))), n.info()));
        }
        String at = classFqn;
        boolean before = false;
        boolean within = false;
        for (int i = 0; i < path.size(); i++) {
            var p = sources.ctx().findProperty(at, path.get(i).property()).orElseThrow();
            before |= i < column && p.multiplicity().isMany();
            within |= i >= column && p.multiplicity().isMany();
            at = Type.asClassType(p.type()) instanceof Type.ClassType of ? of.fqn() : at;
        }
        boolean asWritten = !within && in.reads(path);
        return before || !asWritten && each ? value
                : value.seen(asWritten ? walked(sources.ctx(), row, path) : new TypedPropertyAccess(
                walked(sources.ctx(), row, path.subList(0, column)), RowReads.held(path.subList(column, path.size())),
                n.info()));
    }

    /** Refuses a read of {@code property}, a list, of {@code objects} that a JSON document holds in a column of rows
     *  a join leads to, however a line or a function of the query's own comes to them: such a list is read as rows
     *  that say nothing of where its values stand in the document. A column of the query's own is those rows, and is
     *  not asked. A list behind another has been asked where the first was read. */
    private void notAListBehindAJoin(TypedSpec objects, String property, boolean ofALine) {
        if (!(Type.asClassType(objects.info().type()) instanceof Type.ClassType of) || !sources.ctx()
                .findProperty(of.fqn(), property).map(p -> p.multiplicity().isMany()).orElse(false)) {
            return;
        }
        for (Way way : ways(objects, Map.of())) {
            TypedGetAll extent = rows.get(way.from());
            List<RowReads.Step> path = new ArrayList<>(way.path());
            path.add(new RowReads.Step(property, false));
            InColumn in = extent == null ? null : columnAt(extent, path);
            if (in != null && in.at() > 0) {
                String what = "a list of a JSON document that a join leads to";
                throw ofALine ? new Cannot(CatalogFeature.M2M_TRANSFORM_OVER_TO_MANY, what)
                        : new NotImplementedException(CatalogFeature.BINDING, "'" + property + "', " + what
                                + ", is read only as a column of its own: any other use is not supported yet");
            }
        }
    }

    /** A way to what a read gives: the variable its path starts from, and the steps it takes. */
    private record Way(TypedVariable from, List<RowReads.Step> path) {}

    /** The ways to the objects {@code n} gives. A variable that is one of the objects a read gives is reached as they
     *  are, what a {@code map} makes as its function's answer is, and what hands on objects of its own class as those
     *  it is given are: a filter, a first, either side of an {@code if}. {@code given}: the ways to what a parameter
     *  is one of. */
    private List<Way> ways(TypedSpec n, Map<String, List<Way>> given) {
        if (n instanceof TypedVariable v) {
            TypedSpec objects = ones.get(v);
            List<Way> of = objects != null ? ways(objects, Map.of()) : given.get(v.name());
            // one of an extent's, or of what no path here leads to, starts a way of its own
            return of == null || of.isEmpty() ? List.of(new Way(v, List.of())) : of;
        }
        if (n instanceof TypedPropertyAccess read) {
            List<RowReads.Step> held = RowReads.heldAt(read.property());
            List<RowReads.Step> steps = held != null ? held : List.of(new RowReads.Step(read.property(), false));
            return Substitution.isNameOfAValue(read) ? List.of() : ways(read.source(), given).stream().map(w ->
                    new Way(w.from(), Stream.concat(w.path().stream(), steps.stream()).toList())).toList();
        }
        if (n instanceof TypedMap m && m.mapper().parameters().size() == 1) {
            Map<String, List<Way>> in = new HashMap<>(given);
            in.put(m.mapper().parameters().get(0), ways(m.source(), given));
            return ways(m.mapper().body().get(m.mapper().body().size() - 1), in);
        }
        if (n instanceof TypedLambda made) {
            return made.parameters().isEmpty() ? ways(made.body().get(made.body().size() - 1), given) : List.of();
        }
        Type.ClassType of = Type.asClassType(n.info().type());
        Stream<TypedSpec> handed = n instanceof TypedIf i ? Stream.concat(Stream.of(i.thenBranch()), i.elseBranch().stream())
                : n.children().stream().filter(k -> of != null && of.equals(Type.asClassType(k.info().type())));
        return handed.flatMap(k -> ways(k, given).stream()).toList();
    }

    /** The variable that the path {@code n} starts from, the steps it takes put into {@code path}; null where it is no
     *  path. */
    private static @com.legend.base.Nullable TypedVariable walk(TypedSpec n, List<RowReads.Step> path) {
        if (n instanceof TypedVariable v) {
            return v;
        }
        if (n instanceof TypedMap m && m.mapper().parameters().size() == 1 && m.mapper().body().size() == 1) {
            TypedVariable from = walk(m.source(), path);
            TypedVariable each = from == null ? null : walk(m.mapper().body().get(0), path);
            return each != null && each.name().equals(m.mapper().parameters().get(0)) ? from : null;
        }
        TypedSpec of = Pipelines.unwrapToOne(n);
        if (of != n) {
            TypedVariable from = walk(of, path);
            if (from != null && Pipelines.isHeldToOne(n) && !path.isEmpty()) {
                path.set(path.size() - 1, new RowReads.Step(path.get(path.size() - 1).property(), true));
            }
            return from;
        }
        if (!(n instanceof TypedPropertyAccess read) || Substitution.isNameOfAValue(read)) {
            return null;
        }
        TypedVariable from = walk(read.source(), path);
        List<RowReads.Step> held = RowReads.heldAt(read.property());
        path.addAll(held != null ? held : List.of(new RowReads.Step(read.property(), false)));
        return from;
    }

    /** Whether the record of each object of {@code extent} holds what {@code path} leads through; the set a source is
     *  itself mapped by says so of its own source in its turn. */
    private boolean isHeld(@com.legend.base.Nullable TypedGetAll extent, List<RowReads.Step> path) {
        if (extent == null) {
            return false;
        }
        String document = JsonSourceFrame.mappingOf(extent.setId());
        if (document != null) {
            return !path.isEmpty() ? JsonSourceFrame.holds(sources.ctx(), document, extent.classFqn(), path)
                    : sources.get(document, extent.classFqn(), extent.setId(), context).bindings()
                            .containsKey(RowReads.held(path));
        }
        String mapping = mappingOf(extent.classFqn(), dispatch, sourceContext);
        return mapping != null && sources.pureSet(mapping, extent.classFqn(), extent.setId()) != null;
    }

    /** Objects a line makes in place, each a new one or a copy: {@code made}, one of each of {@code objects}, which
     *  it calls {@code x}; one of the line's own object where {@code objects} is null. {@code where}: the condition one
     *  is made under; null for always. */
    record Made(@com.legend.base.Nullable TypedSpec objects, @com.legend.base.Nullable String x,
            @com.legend.base.Nullable TypedSpec where, TypedSpec made) {}

    /** {@code n}, what a line gives, as the objects it makes in place; null where it makes none, or in a way that is
     *  not read yet. */
    static @com.legend.base.Nullable Made madeIn(TypedSpec n) {
        TypedSpec of = Pipelines.unwrapToOne(n);
        if (of instanceof TypedNewInstanceCast c) {
            of = Pipelines.unwrapToOne(c.source());
        }
        if (of instanceof TypedNewInstance || of instanceof TypedCopyInstance) {
            return new Made(null, null, null, of);
        }
        if (of instanceof TypedIf i && i.elseBranch().isPresent()) {
            List<TypedSpec> sides = branches(i);
            if (madeIn(sides.get(0)) instanceof Made then && madeIn(sides.get(1)) instanceof Made other
                    && either(i.condition(), then, other) instanceof TypedSpec one) {
                return new Made(null, null, null, one);
            }
            for (int made = 0; made < 2; made++) {
                Made one = madeIn(sides.get(made));
                if (one != null && one.objects() == null && one.where() == null && empty(sides.get(1 - made))) {
                    return new Made(null, null, made == 0 ? i.condition() : otherwise(i.condition()), one.made());
                }
            }
            return null;
        }
        if (of instanceof TypedMap each && each.mapper().parameters().size() == 1 && each.mapper().body().size() == 1) {
            Made one = madeIn(each.mapper().body().get(0));
            return one == null || one.objects() != null ? null
                    : new Made(each.source(), each.mapper().parameters().get(0), one.where(), one.made());
        }
        return null;
    }

    /** The one object that is {@code then} where {@code condition} holds and {@code other} where not: each value it is
     *  given is the one or the other's; null where they are not two new objects of one class, each always made. */
    private static @com.legend.base.Nullable TypedSpec either(TypedSpec condition, Made then, Made other) {
        if (then.objects() != null || then.where() != null || other.objects() != null || other.where() != null
                || !(then.made() instanceof TypedNewInstance a) || !(other.made() instanceof TypedNewInstance b)
                || !a.classFqn().equals(b.classFqn())) {
            return null;
        }
        Map<String, TypedSpec> given = new java.util.LinkedHashMap<>();
        Set<String> names = new java.util.LinkedHashSet<>(a.properties().keySet());
        names.addAll(b.properties().keySet());
        for (String name : names) {
            TypedSpec of = a.properties().get(name);
            TypedSpec or = b.properties().get(name);
            TypedSpec typed = java.util.Objects.requireNonNull(of != null && !empty(of) || or == null ? of : or);
            ExprType info = new ExprType(typed.info().type(), of != null && or != null && toOne(of) && toOne(or)
                    && !empty(of) && !empty(or) ? typed.info().multiplicity() : some(typed).multiplicity());
            given.put(name, new TypedIf(condition, of != null ? of : nothing(info.type()).n(),
                    Optional.of(or != null ? or : nothing(info.type()).n()), info));
        }
        return a.withProperties(given);
    }

    /** Whether {@code n} makes an object in place, anywhere in it. */
    static boolean makes(TypedSpec n) {
        return n instanceof TypedNewInstance || n instanceof TypedCopyInstance
                || n.children().stream().anyMatch(SourceQueries::makes);
    }

    private static TypedSpec otherwise(TypedSpec condition) {
        ExprType flag = ExprType.one(Type.Primitive.BOOLEAN);
        return new TypedIf(condition, new TypedCBoolean(false, flag), Optional.of(new TypedCBoolean(true, flag)), flag);
    }

    /** What the property {@code pa} reads of {@code made}, an object made in place: what it was given, and of a copy
     *  with none of its own what its original has. */
    Val madeWith(Plain made, TypedPropertyAccess pa) {
        if (Pipelines.unwrapToOne(made.n()) instanceof TypedNewInstanceCast c) {
            return madeWith(made.seen(c.source()), pa);
        }
        if (Pipelines.unwrapToOne(made.n()) instanceof TypedCopyInstance copy) {
            TypedSpec own = copy.overrides().get(pa.property());
            return own != null ? new Plain(own) : read(made.seen(copy.source()), pa);
        }
        TypedSpec own = ((TypedNewInstance) Pipelines.unwrapToOne(made.n())).properties().get(pa.property());
        return own == null ? nothing(pa.info().type()) : new Plain(own);
    }

    private Val read(Val of, TypedPropertyAccess pa) {
        if (of instanceof Plain p && madeIn(p.n()) instanceof Made each) {
            return ofMade(each, made -> madeWith(p.seen(made), pa));
        }
        if (of instanceof Mapped m && RowReads.heldAt(pa.property()) instanceof List<RowReads.Step> path) {
            if (path.isEmpty()) {
                return m.seen(itself(m.base()));
            }
            TypedVariable object = new TypedVariable(unused(), ExprType.one(new Type.ClassType(m.set().classFqn())));
            return eval(walked(sources.ctx(), object, path), Env.MAPPING.with(object.name(), m));
        }
        if (of instanceof Mapped m) {
            if (com.legend.model.ClassMapping.isPrimaryKeyBinding(pa.property()) || RowReads.isNone(pa)) {
                return new Plain(new TypedPropertyAccess(m.base(), pa.property(), pa.info()));
            }
            TypedSpec date = ownDate(m, pa.property(), pa.info());
            return date != null ? new Plain(date) : read(m, pa.property());
        }
        TypedSpec objects = base(of);
        if (empty(objects)) {   // a property of nothing is nothing
            return nothing(pa.info().type());
        }
        Val to = linked(of, pa.property(), List.of(), false);
        if (to != null || isAnothers((Plain) of, pa.property())) {
            return to != null ? to : absent(objects, pa.info());
        }
        if (firstOfAList(objects) instanceof TypedNativeCall first) {
            return ((Plain) of).leading(ofTheFirst(first, pa));
        }
        TypedSpec from = pa.info().multiplicity().isMany() ? apart(objects) : objects;
        return ((Plain) of).leading(new TypedPropertyAccess(from, pa.property(), of(from, pa.info())));
    }

    private Val read(Val of, TypedMilestonedAccess ma, List<TypedSpec> dates) {
        if (of instanceof Mapped m) {
            return read(m, ma.property(), dates, ma.sweep());
        }
        Val to = linked(of, ma.property(), dates, ma.sweep());
        if (to == null) {
            apiece(base(of), "'" + ma.property() + "'");
        }
        return to != null ? to : isAnothers((Plain) of, ma.property()) ? nothing(ma.info().type())
                : ((Plain) of).leading(new TypedMilestonedAccess(base(of), ma.property(), dates, ma.sweep(),
                        of(base(of), ma.info())));
    }

    private static Plain nothing(Type type) {
        return new Plain(new TypedCollection(List.of(), new ExprType(type, Multiplicity.Bounded.ZERO_ONE)));
    }

    /** What {@code objects}, of a set of a union, have for a property {@code of} the type that only another of its sets
     *  maps: a row's cell with no value in it, where it is one value of one object. */
    private Plain absent(TypedSpec objects, ExprType of) {
        ExprType info = of(objects, of);
        return Type.asClassType(info.type()) instanceof Type.ClassType || info.multiplicity().isMany()
                ? nothing(info.type()) : new Plain(new TypedPropertyAccess(objects, RowReads.none(info.type()), info));
    }

    /** Whether {@code property} of the objects {@code of} is one that their set, read as one of a union's, leaves out and
     *  another of the union's maps. */
    boolean isAnothers(Plain of, String property) {
        By by = of.by();
        if (by == null || by.of() == null || !(Type.asClassType(of.n().info().type()) instanceof Type.ClassType c)
                || !c.fqn().equals(by.of().classFqn()) || !isAnothers(by.mapping(), by.of(), property)) {
            return false;
        }
        notInTables.add(property);
        return true;
    }

    private boolean isAnothers(String mapping, OfSet of, String property) {
        // a dated class has its dates, whatever its set maps
        return !of.among().isEmpty() && sources.ctx().findProperty(of.classFqn(), property).isPresent()
                && !(generatedDate(property) && datesOf(of.classFqn()) != null)
                && !maps(mapping, of.classFqn(), of.setId(), property)
                && of.among().stream().anyMatch(other -> maps(mapping, of.classFqn(), other, property));
    }

    private boolean maps(String mapping, String classFqn, @com.legend.base.Nullable String setId, String property) {
        return joins.hasLine(mapping, classFqn, sources.setsOf(mapping, classFqn, setId), property)
                || sources.hasLine(mapping, classFqn, setId, property, context);
    }

    /** The dated {@code property} of the objects {@code m}, read at {@code dates} or for every version. */
    Val read(Mapped m, String property, List<TypedSpec> dates, boolean sweep) {
        if (m.set().ctor().properties().containsKey(property)) {
            return at(m, property, dates, sweep, false);
        }
        Val to = linked(m, property, dates, sweep);
        return to != null ? to : unmapped(m, property);
    }

    Val read(Mapped m, String property) {
        if (m.set().severally().contains(property)) {
            throw new NotHere();
        }
        TypedSpec e = m.set().ctor().properties().get(property);
        List<TypedSpec> passed = passed(m.set(), m.at(), property);
        if (e == null) {
            Val to = linked(m, property, passed, false);
            return to != null ? to : unmapped(m, property);
        }
        if (!passed.isEmpty() && passesOnADatedProperty(m.set(), e)) {
            return at(m, property, passed, false, datesOf(m.set().from().fqn()) == datesOf(m.set().classFqn()));
        }
        if (mapped(m, property) == null) {
            throw noBinding(m.set(), property, ": its line passes on a property that its source's own mapping"
                    + " leaves out");
        }
        try {
            return read(m, e, passed);
        } catch (Cannot why) {
            throw refused(m.set(), property, why);
        }
    }

    /** What the line {@code e} of their set gives of the objects {@code m}, a dated property's at {@code at}: read off
     *  them as they are where it is a path from its object, else worked out of each. */
    private Val read(Mapped m, TypedSpec e, List<TypedSpec> at) {
        if (madeIn(m.base()) instanceof Made each) {
            return ofMade(each, made -> line(e, m.seen(made), at));
        }
        if (!(m.base() instanceof TypedVariable) && !path(e, m.set().srcVar())) {
            return each(m.base(), unused(), v -> line(e, m.seen(v), at));
        }
        return line(e, m, at);
    }

    /** What {@code value} gives of each object that {@code each} makes, and nothing where it makes none. */
    private Val ofMade(Made each, Function<TypedSpec, Val> value) {
        TypedSpec where = each.where();
        if (each.objects() == null) {
            Val one = value.apply(each.made());
            return where == null ? one : over(one, n -> new TypedIf(where, n,
                    Optional.of(nothing(n.info().type()).n()), some(n)));
        }
        String name = java.util.Objects.requireNonNull(each.x());
        TypedVariable x = new TypedVariable(name, ExprType.one(each.objects().info().type()));
        TypedSpec objects = where == null ? each.objects() : new TypedFilter(each.objects(),
                over(x, where),
                some(each.objects()), TypedFilter.Stamp.NONE);
        // a function of plain values in one list is worked out on the list where it is: no row is an item
        boolean onItsRows = !inOneList(each.objects());
        if (onItsRows && where != null) {
            ofItsItem(where, Set.of(name), false);
        }
        return each(objects, name, v -> {
            Val of = value.apply(each.made());
            if (onItsRows) {
                ofItsItem(base(of), Set.of(name), false);
            }
            return of;
        });
    }

    /** Whether {@code objects} are plain values in one list: one written or worked out in place, or one a JSON record
     *  holds, read by a path into the record or as a property of the document's own row. */
    private boolean inOneList(TypedSpec objects) {
        if (Type.asClassType(objects.info().type()) instanceof Type.ClassType) {
            return false;
        }
        if (!(ledFrom(objects) instanceof TypedVariable)) {
            return true;
        }
        return objects instanceof TypedPropertyAccess read && (RowReads.heldAt(read.property()) != null
                || read.source() instanceof TypedVariable row && rows.get(row) instanceof TypedGetAll record
                        && JsonSourceFrame.mappingOf(record.setId()) != null);
    }

    /** Refuses {@code value}, one read of an object made for each item of a list, unless every list in it is its
     *  item's own, or one written in place that a question is about: {@code items} names the item, and what the
     *  functions around a part of {@code value} are of; {@code asked}, that {@code value} is the list of such a
     *  question. Written on the item's rows, any other list would be read a row an item, or held whole in each row.
     *  What else it holds is one value of the list's owner, or a question about a list of the owner's, which is
     *  answered apart from the rows. */
    private static void ofItsItem(TypedSpec value, Set<String> items, boolean asked) {
        TypedSpec list = Questions.asks(value) ? Questions.listOf(value) : null;
        if (list != null && ledFrom(list) instanceof TypedVariable owner && !items.contains(owner.name())) {
            return;
        }
        if (value.info().multiplicity().isMany()) {
            TypedSpec from = ledFrom(value);
            if (!(from instanceof TypedVariable item ? items.contains(item.name())
                    : asked && from instanceof TypedCollection)) {
                throw new Cannot(CatalogFeature.M2M_TARGET_INSTANTIATION, "a value of an object made for each item"
                        + " of a list that holds or reads a list other than the item's own, outside a question about"
                        + " it (its size, a sum, whether one is there)");
            }
        }
        if (value instanceof TypedLambda l && !l.parameters().isEmpty()) {
            Set<String> inside = new java.util.LinkedHashSet<>(items);
            inside.addAll(l.parameters());
            l.body().forEach(b -> ofItsItem(b, inside, false));
            return;
        }
        TypedSpec led = list != null ? list : asked ? Questions.stepFrom(value) : null;
        value.children().forEach(c -> ofItsItem(c, items, c == led));
    }

    /** What the steps of {@code list} lead from. */
    private static TypedSpec ledFrom(TypedSpec list) {
        TypedSpec from = list;
        while (Questions.stepFrom(from) instanceof TypedSpec before) {
            from = before;
        }
        return from;
    }

    /** {@code e}, a line of the set of the object {@code m}, of it: objects it gives another set are seen through
     *  that. */
    private Val line(TypedSpec e, Mapped m, List<TypedSpec> at) {
        ClassSources.PureSet set = m.set();
        Env env = Env.MAPPING.with(set.srcVar(), new Plain(m.base()));
        if (!(Pipelines.unwrapToOne(e) instanceof TypedNewInstanceCast cast)) {
            return eval(e, env);
        }
        if (cast.source() instanceof TypedNewInstance made) {
            return given(made.mapChildren(k -> plain(k, env)), null, cast, set.mappingFqn(), at);
        }
        Led led = inForce(plain(cast.source(), env), at, cast.classFqn());
        return given(led.objects(), behind(cast.source(), m), cast, set.mappingFqn(), led.at());
    }

    /** Objects a line leads to, and the dates in force at them ({@link Mapped#at}). */
    private record Led(TypedSpec objects, @com.legend.base.Nullable List<TypedSpec> at) {}

    /** {@code objects}, what the line of a property of {@code classFqn}'s read at {@code at} leads to: of several
     *  versions the one in force then. What the line states itself is as it states it. */
    private Led inForce(TypedSpec objects, List<TypedSpec> at, String classFqn) {
        if (objects instanceof TypedMilestonedAccess ma) {
            boolean itsDates = Type.asClassType(ma.info().type()) instanceof Type.ClassType source
                    && datesOf(source.fqn()) == datesOf(classFqn);
            if (!ma.sweep()) {
                return new Led(ma, itsDates ? ma.dates() : null);
            }
            if (at.isEmpty()) {
                return new Led(ma, at);
            }
            if (!ma.dates().isEmpty()) {
                throw new Cannot("the versions of a range of dates at one date");
            }
            if (!itsDates) {
                throw new Cannot(OTHER_DATES);
            }
            return new Led(new TypedMilestonedAccess(ma.source(), ma.property(), at, false, ma.info()), at);
        }
        TypedSpec of = objects instanceof TypedMap ? null : Questions.stepFrom(objects);
        if (of == null) {
            if (!at.isEmpty() && objects.anyNode(n -> n instanceof TypedMilestonedAccess ma && ma.sweep())) {
                throw new Cannot("versions that no one step leads to at one date");
            }
            return new Led(objects, objects.anyNode(TypedMilestonedAccess.class::isInstance) ? null : at);
        }
        if (objects instanceof TypedPropertyAccess) {
            List<TypedSpec> stated = inForce(of, List.of(), classFqn).at();
            return new Led(objects, stated != null && stated.isEmpty() ? at : stated);
        }
        Led from = inForce(of, at, classFqn);
        if (from.objects() == of) {
            return new Led(objects, from.at());
        }
        if (!(objects instanceof TypedFilter) && !(objects instanceof TypedSortBy)) {
            throw new Cannot("some of an object's versions at one date");
        }
        List<TypedSpec> kids = new ArrayList<>(objects.children());
        kids.set(0, from.objects());
        return new Led(objects.withChildren(kids), from.at());
    }

    private static final String OTHER_DATES = "a source that keeps other dates than its class";

    /** What holds the objects {@code m} are read from; null where that is not one set's, or a document's. */
    @com.legend.base.Nullable SourceRows rowsOf(Mapped m) {
        return m.rows() != null ? m.rows() : madeIn(m.base()) != null ? null : sources.rowsOf(m.set(), context);
    }

    /** What holds the objects that {@code m}'s set makes; null where what holds those it makes them of is not told. */
    @com.legend.base.Nullable SourceRows madeBy(Mapped m) {
        SourceRows from = rowsOf(m);
        return from == null ? null : new SourceRows.Made(m.set(), from, context);
    }

    /** What holds the objects that {@code property} of those {@code rows} hold leads to. */
    SourceRows behind(SourceRows rows, String property) {
        return rows.behind(property, sources, joins);
    }

    /** What holds the objects that {@code line}, of the set of {@code m}, leads to from those; null where what holds
     *  those is not told. */
    private @com.legend.base.Nullable SourceRows behind(TypedSpec line, Mapped m) {
        SourceRows from = rowsOf(m);
        return from == null ? null : SourceRows.of(line, Map.of(m.set().srcVar(), from), sources, joins);
    }

    /** {@code values}, the source's read at the dates {@code at}, which {@code rows} hold, given to the set that maps
     *  {@code cast}'s class: seen through it. */
    private Val given(TypedSpec values, @com.legend.base.Nullable SourceRows rows, TypedNewInstanceCast cast,
            String mapping, @com.legend.base.Nullable List<TypedSpec> at) {
        ClassSources.PureSet to = sources.givenTo(cast, mapping, rows, context);
        Type.ClassType of = Type.asClassType(values.info().type()) instanceof Type.ClassType c ? c : null;
        if (to == null) {
            if (sources.unionWithPure(mapping, cast.classFqn())) {
                throw new NotHere();
            }
            if (of != null && sources.ctx().isSubtype(of.fqn(), cast.classFqn())) {
                return new Plain(values);   // the source's own objects, passed on as they are
            }
            throw new Cannot(CatalogFeature.M2M_NESTED_SET, "a target set that is not mapped in Pure: "
                    + cast.classFqn());
        }
        if (of != null && !sources.ctx().isSubtype(of.fqn(), to.from().fqn())) {
            throw new Cannot("a value of " + of.fqn() + " for a set from " + to.from().fqn());
        }
        return new Mapped(kept(values, to.extent()), to, at, rows);
    }

    /** {@code objects}; where they are what filters keep of a JSON document's record that is the row itself, of what the
     *  step from it to itself leads to, as the objects it holds are reached. */
    TypedSpec apart(TypedSpec objects) {
        if (!isLeftOut(objects, f -> f.source() instanceof TypedVariable)) {
            return objects;
        }
        TypedSpec from = objects.children().get(0);
        TypedSpec of = from instanceof TypedVariable v ? itself(v) : apart(from);
        return of == from ? objects : Questions.replaced(objects, from, of);
    }

    private TypedSpec itself(TypedSpec object) {
        return object instanceof TypedVariable v && isHeld(rows.get(v), List.of())
                ? new TypedPropertyAccess(v, RowReads.held(List.of()), v.info()) : object;
    }

    /** {@code values} that the filters of {@code extent}, a set's own, keep. */
    private TypedSpec kept(TypedSpec values, TypedSpec extent) {
        if (extent instanceof TypedGetAll) {
            return values;
        }
        if (!(extent instanceof TypedFilter f)) {
            throw new Cannot("a target set over " + extent.getClass().getSimpleName());
        }
        TypedSpec of = kept(values, f.source());
        return new TypedFilter(of, lambda(f.predicate(), new Plain(of), of, Env.MAPPING), some(of), f.stamp());
    }

    // ---- the mapping -----------------------------------------------------

    /** The mapping {@code classFqn} is read by; null where no one mapping is the class's here, which whatever reads
     *  it there says. */
    static @com.legend.base.Nullable String mappingOf(String classFqn,
            BiFunction<StoreResolver.Context, String, String> dispatch, StoreResolver.Context context) {
        if (context.isNone()) {
            return null;
        }
        try {
            return dispatch.apply(context, classFqn);
        } catch (MappingResolutionException unmapped) {
            return null;
        }
    }

    private Val extent(TypedGetAll g) {
        if (QuestionPlanner.holds(g)) {
            return new Plain(g);
        }
        String mapping = mappingOf(g.classFqn(), dispatch, context);
        if (mapping == null) {
            return new Plain(g);
        }
        ClassSources.PureSet set = sources.pureSet(mapping, g.classFqn(), g.setId());
        if (set == null) {
            if (g.setId() == null && sources.unionWithPure(mapping, g.classFqn())) {
                throw new NotHere();
            }
            return new Plain(g, context.equals(sourceContext) ? new By(mapping, new OfSet(g.classFqn(), g.setId(),
                    among(g)), context) : null);
        }
        if (!fromPure) {
            throw new NotHere();
        }
        if (!sources.contextOf(set, context).equals(sourceContext)) {
            throw new Cannot("two contexts");
        }
        TypedSpec extent = set.extent();
        String document = sources.documentOf(set, context);
        if (document != null) {
            extent = named(extent, document);
        }
        boolean datedClass = datesOf(g.classFqn()) != null;
        if (!g.milestoning().isEmpty() || g.versionSweep() || g.forEachDate()) {
            extent = dated(extent, g);
        } else if (!datedClass) {
            extent = everyVersion(extent);
        }
        return new Mapped(plain(extent, Env.SOURCE), sources.taking(set, null, context).among(among(g)), datedClass
                && !g.versionSweep() && !g.forEachDate() ? g.milestoning() : List.of(), null);
    }

    /** The sets of the union that {@code g} reads one of. */
    private List<String> among(TypedGetAll g) {
        return g.setId() == null ? List.of() : among;
    }

    /** {@code extent}, a set's own, its objects the rows {@code id} names. */
    private static TypedSpec named(TypedSpec extent, String id) {
        return extent instanceof TypedGetAll g ? new TypedGetAll(g.classFqn(), g.milestoning(), g.versionSweep(),
                g.forEachDate(), g.info(), id) : extent.mapChildren(k -> named(k, id));
    }

    /** {@code extent}, the source's, read by a class that keeps no dates: every version of a source that does. */
    private TypedSpec everyVersion(TypedSpec extent) {
        return switch (extent) {
            case TypedGetAll s when s.milestoning().isEmpty() && !s.versionSweep() && !s.forEachDate()
                    && datesOf(s.classFqn()) != null ->
                    new TypedGetAll(s.classFqn(), List.of(), true, false, s.info(), s.setId());
            case TypedFilter f -> new TypedFilter(everyVersion(f.source()), f.predicate(), f.info(), f.stamp());
            default -> extent;
        };
    }

    /** {@code extent}, the source's, read at the dates {@code g} reads the class at; a source that keeps no dates
     *  has the one version, whatever the date. */
    private TypedSpec dated(TypedSpec extent, TypedGetAll g) {
        return switch (extent) {
            case TypedGetAll s -> {
                var kept = datesOf(s.classFqn());
                if (kept == null) {
                    yield s;
                }
                if (kept != datesOf(g.classFqn())) {
                    throw new Cannot(OTHER_DATES);
                }
                yield new TypedGetAll(s.classFqn(), g.milestoning(), g.versionSweep(), g.forEachDate(), s.info(),
                        s.setId());
            }
            case TypedFilter f -> new TypedFilter(dated(f.source(), g), f.predicate(), f.info(), f.stamp());
            default -> throw new Cannot("a dated extent over " + extent.getClass().getSimpleName());
        };
    }

    /** The dated {@code property} of the objects {@code m}, a dated property of the source passed on, at {@code dates},
     *  written over the source already, or for every version. {@code handedDown}: the source's objects, read at these
     *  dates themselves, hand them on. */
    Val at(Mapped m, String property, List<TypedSpec> dates, boolean sweep, boolean handedDown) {
        ClassSources.PureSet set = m.set();
        TypedSpec e = set.ctor().properties().get(property);
        if (e instanceof TypedRefusal r) {
            throw r.atUse();
        }
        if (!(e instanceof TypedNewInstanceCast cast)) {
            throw new Cannot("a dated read of a property that is not the source's own, passed on");
        }
        TypedSpec from = cast.source();
        boolean versions = from instanceof TypedMilestonedAccess ma && ma.sweep() && ma.dates().isEmpty();
        TypedSpec of = from instanceof TypedPropertyAccess pa ? pa.source()
                : versions ? ((TypedMilestonedAccess) from).source() : from;
        if (of == from || !(of instanceof TypedVariable v) || !v.name().equals(set.srcVar())) {
            throw new Cannot("a dated read of a property that is not the source's own, passed on");
        }
        Type.ClassType source = (Type.ClassType) java.util.Objects.requireNonNull(Type.asClassType(from.info().type()));
        if (datesOf(source.fqn()) == null) {
            throw new NotHere();
        }
        String named = from instanceof TypedPropertyAccess pa ? pa.property() : ((TypedMilestonedAccess) from).property();
        // every version of an object is behind the dates its owner is
        List<TypedSpec> in = !sweep ? dates : dates.isEmpty() && m.at() != null ? passed(set, m.at(), property) : null;
        Function<TypedSpec, Val> read = objects -> {
            ExprType info = of(objects, from.info());
            return given(handedDown ? new TypedPropertyAccess(objects, named, info)
                    : new TypedMilestonedAccess(objects, named, dates, sweep, info), behind(from, m), cast,
                    set.mappingFqn(), in);
        };
        return isPath(m.base()) ? read.apply(m.base()) : each(m.base(), unused(), read::apply);
    }

    /** Whether {@code objects} are a variable's, or what properties lead to from one. */
    private static boolean isPath(TypedSpec objects) {
        TypedSpec of = Pipelines.unwrapToOne(objects);
        return of instanceof TypedVariable || Questions.isRead(of) && isPath(Questions.readOf(of));
    }

    /** A property {@code set} gives no line is nothing, where it may be: one its class requires is refused, and so is
     *  an end of an association the mapping has no line for; not so of one that another set of its union maps. */
    Val unmapped(Mapped of, String property) {
        ClassSources.PureSet set = of.set();
        if (set.severally().contains(property)) {
            throw new NotHere();
        }
        if (isAnothers(set.mappingFqn(), new OfSet(set.classFqn(), set.setId(), set.among()), property)) {
            var p = sources.ctx().findProperty(set.classFqn(), property).orElseThrow();
            return absent(of.base(), new ExprType(p.type(), p.multiplicity()));
        }
        var association = sources.ctx().findAssociationOf(set.classFqn(), property).orElse(null);
        if (association != null) {
            throw joins.notMapped(set.mappingFqn(), set.classFqn(), set.setId() == null ? "its root set"
                    : "set '" + set.setId() + "'", association, property);
        }
        var p = sources.ctx().findProperty(set.classFqn(), property).orElse(null);
        if (p == null) {
            throw new MappingResolutionException("property '" + property + "' of class '" + set.classFqn()
                    + "' is not mapped in mapping '" + set.mappingFqn() + "'", set.classFqn());
        }
        if (p.multiplicity() instanceof Multiplicity.Bounded b && b.lower() > 0) {
            throw noBinding(set, property, ": its class requires it, and its set gives it no line");
        }
        return nothing(p.type());
    }

    private static MappingResolutionException noBinding(ClassSources.PureSet set, String property, String why) {
        return new MappingResolutionException("property '" + property + "' of class '" + set.classFqn()
                + "' has no binding in mapping '" + set.mappingFqn() + "'" + why, set.classFqn());
    }

    /** The dates a dated property of the objects {@code set} makes, read at {@code at}, is read at where it names
     *  none: theirs, where its class keeps the same dates. */
    List<TypedSpec> passed(ClassSources.PureSet set, @com.legend.base.Nullable List<TypedSpec> at, String property) {
        return passed(set.classFqn(), at, property);
    }

    /** The dates a dated property of the objects of {@code owner}, read as they are, is read at where it names none,
     *  as the graph of a table's objects writes them: the query's own. */
    List<TypedSpec> passed(String owner, String property) {
        return passed(owner, rootDates, property);
    }

    private List<TypedSpec> passed(String owner, @com.legend.base.Nullable List<TypedSpec> at, String property) {
        if (at != null && at.isEmpty()) {
            return List.of();
        }
        var p = sources.ctx().findProperty(owner, property).orElse(null);
        if (p == null || !(Type.asClassType(p.type()) instanceof Type.ClassType c)) {
            return List.of();
        }
        var target = datesOf(c.fqn());
        var own = datesOf(owner);
        if (target == null || own == null) {
            return List.of();
        }
        if (at == null) {
            throw new Cannot(CatalogFeature.DATED_NAVIGATION, "'" + property + "' of objects that are not all read at one"
                    + " date");
        }
        if (target == own) {
            return at;
        }
        if (own == MilestoningStrategy.BITEMPORAL && at.size() == 2) {
            return List.of(at.get(target == MilestoningStrategy.PROCESSING ? 0 : 1));
        }
        return List.of();
    }

    /** Whether {@code e} passes on a dated property of the source, every version of it or as the source reads it. */
    private static boolean passesOnADatedProperty(ClassSources.PureSet set, @com.legend.base.Nullable TypedSpec e) {
        if (!(e instanceof TypedNewInstanceCast cast)) {
            return false;
        }
        TypedSpec from = cast.source();
        TypedSpec of = from instanceof TypedPropertyAccess pa ? pa.source()
                : from instanceof TypedMilestonedAccess ma && ma.sweep() && ma.dates().isEmpty() ? ma.source() : null;
        return of instanceof TypedVariable v && v.name().equals(set.srcVar());
    }

    /** Which dates the objects of a class keep; null where none. */
    @com.legend.base.Nullable MilestoningStrategy datesOf(String classFqn) {
        return Temporal.strategyOf(sources.ctx(), classFqn);
    }

    static boolean generatedDate(String property) {
        return property.equals("businessDate") || property.equals("processingDate");
    }

    /** The date {@code property}, one a dated class has of itself, is for the objects {@code m}; null where it is
     *  not such a property of theirs. */
    @com.legend.base.Nullable TypedSpec ownDate(Mapped m, String property, ExprType info) {
        var own = datesOf(m.set().classFqn());
        if (!generatedDate(property) || own == null || m.set().ctor().properties().containsKey(property)) {
            return null;
        }
        if (datesOf(m.set().from().fqn()) == own) {
            return new TypedPropertyAccess(m.base(), property, through(m.base(), info));
        }
        if (m.at() == null) {
            throw new Cannot(CatalogFeature.DATED_NAVIGATION, "the date of objects that are not all read at one");
        }
        if (m.at().isEmpty()) {
            return null;
        }
        boolean processing = property.equals("processingDate");
        return m.at().size() == 2 ? m.at().get(processing ? 0 : 1)
                : processing == (own == MilestoningStrategy.PROCESSING) ? m.at().get(0)
                : null;
    }

    // ---- an association between two sets -----------------------------------

    /** What {@code property} of the objects {@code of} leads to at {@code dates}, where it is an end of an association
     *  their mapping states over the properties of two classes, one of them at least mapped in Pure: the objects the
     *  same association leads to between the classes the two are read from ({@link SourceLinks}). Null where it is no
     *  such end. */
    @com.legend.base.Nullable Val linked(Val of, String property, List<TypedSpec> dates, boolean sweep) {
        ClassSources.PureSet from = of instanceof Mapped m ? m.set() : null;
        By by = from != null ? new By(from.mappingFqn(), new OfSet(from.classFqn(), from.setId(), from.among()), context)
                : ((Plain) of).by();
        TypedSpec objects = base(of);
        if (by == null || !(Type.asClassType(objects.info().type()) instanceof Type.ClassType read)) {
            return null;
        }
        String owner = from != null ? from.classFqn() : read.fqn();
        var association = sources.ctx().findAssociationOf(owner, property).orElse(null);
        if (association == null) {
            return null;
        }
        var end = association.property1().propertyName().equals(property) ? association.property1()
                : association.property2();
        String to = end.targetClassFqn();
        // a link an earlier layer made is read through this one as the mapping's own associations are
        SourceLinks.Link known = sources.links().of(association);
        AssociationJoins.PredMaterial stated = known != null ? known.material()
                : joins.propertyMaterial(by.mapping(), owner, by.of() == null || !by.of().classFqn().equals(owner)
                        ? any -> true : sources.setsOf(by.mapping(), owner, by.of().setId()), association, property, to);
        if (stated == null) {
            return null;
        }
        By there = new By(known != null ? known.mapping() : by.mapping(), new OfSet(to, stated.targetSetId(), List.of()),
                known != null ? known.context() : by.context());
        ClassSources.PureSet set = targetSet(there.mapping(), to, stated.targetSetId());
        Multiplicity many = sources.ctx().findProperty(owner, property).orElseThrow().multiplicity();
        if (from == null && set == null) {
            return known == null ? null : new Plain(step(objects, property, dates, sweep, to, many), there);
        }
        notInTables.add(to);
        StoreResolver.Context in = set == null ? there.context() : sources.contextOf(set, there.context());
        String target = set == null ? to : set.from().fqn();
        MilestoningStrategy keeps = datesOf(to);
        MilestoningStrategy kept = datesOf(target);
        if (in == null || keeps != null && kept == null || set != null && !there.context().equals(context)) {
            throw new NotHere();
        }
        if (keeps != null && kept != keeps) {
            throw new Cannot(OTHER_DATES);
        }
        SourceRows rows = of instanceof Mapped m ? m.rows() : null;
        SourceLinks.Link link = sources.links().between(List.of(by.mapping(), by.context(), owner, from == null ? ""
                : String.valueOf(from.setId()), rows == null ? "" : rows, property, read,
                String.valueOf(stated.targetSetId())), association, property, read.fqn(), target,
                () -> condition(stated, from, rows, read, set, new Type.ClassType(target)),
                set == null ? there.mapping() : dispatch.apply(in, target),
                set == null ? stated.targetSetId() : java.util.Objects.requireNonNull(root(set.extent())).setId(), in);
        // a class that keeps no dates has every version of a source that does
        boolean every = sweep || keeps == null && kept != null;
        TypedSpec values = step(objects, link.property(), dates, every, target, many);
        if (set == null) {
            return new Plain(values, there);
        }
        List<TypedSpec> at = keeps == null || !every && !dates.isEmpty() ? dates
                : every && dates.isEmpty() && of instanceof Mapped m && m.at() != null ? passed(m.set(), m.at(), property)
                : null;
        return new Mapped(kept(values, set.extent()), set, at, null);
    }

    /** The set of {@code classFqn} that {@code setId} is, its root where null, where it is mapped in Pure, or the sets of
     *  a union as one; null where it is one in tables. */
    private ClassSources.@com.legend.base.Nullable PureSet targetSet(String mapping, String classFqn,
            @com.legend.base.Nullable String setId) {
        ClassSources.PureSet set = sources.pureSet(mapping, classFqn, setId);
        if (set != null || setId != null || !sources.unionWithPure(mapping, classFqn)) {
            return set == null ? null : sources.taking(set, null, context);
        }
        set = sources.unionAsOne(mapping, classFqn, null, null, context);
        if (set == null) {
            throw new NotHere();
        }
        return set;
    }

    /** The objects of {@code target} that {@code property} of {@code objects} leads to. */
    private TypedSpec step(TypedSpec objects, String property, List<TypedSpec> dates, boolean sweep, String target,
            Multiplicity many) {
        ExprType to = of(objects, new ExprType(new Type.ClassType(target), sweep ? Multiplicity.Bounded.ZERO_MANY : many));
        return dates.isEmpty() && !sweep ? new TypedPropertyAccess(objects, property, to)
                : new TypedMilestonedAccess(objects, property, dates, sweep, to);
    }

    /** The condition of an association, {@code stated} over the objects of two classes, over those of {@code start},
     *  which {@code rows} hold ({@link Mapped#rows}), and {@code target} they are read from: by {@code from} and
     *  {@code to}, null for a class read as it is. */
    private TypedLambda condition(AssociationJoins.PredMaterial stated, ClassSources.@com.legend.base.Nullable PureSet from,
            @com.legend.base.Nullable SourceRows rows, Type.ClassType start,
            ClassSources.@com.legend.base.Nullable PureSet to, Type.ClassType target) {
        TypedVariable a = new TypedVariable(unused(), ExprType.one(start));
        TypedVariable b = new TypedVariable(unused(), ExprType.one(target));
        List<String> params = stated.cond().parameters();
        List<TypedSpec> body = stated.cond().body();
        Env env = Env.MAPPING.with(params.get(stated.reverse() ? 1 : 0), from == null ? new Plain(a)
                : new Mapped(a, from, null, rows)).with(params.get(stated.reverse() ? 0 : 1), to == null ? new Plain(b)
                : new Mapped(b, to, null, null));
        TypedSpec holds = plain(sources.conditionInlined(body.get(body.size() - 1)), env);
        return new TypedLambda(List.of(a.name(), b.name()), List.of(holds), ExprType.one(new Type.FunctionType(
                List.of(new Type.Param(a.info().type(), Multiplicity.Bounded.ONE),
                        new Type.Param(b.info().type(), Multiplicity.Bounded.ONE)),
                new Type.Param(Type.Primitive.BOOLEAN, Multiplicity.Bounded.ONE))));
    }

    // ---- what an expression is ---------------------------------------------

    private static TypedLambda over(TypedVariable v, TypedSpec body) {
        return new TypedLambda(List.of(v.name()), List.of(body), ExprType.one(new Type.FunctionType(
                List.of(new Type.Param(v.info().type(), v.info().multiplicity())),
                new Type.Param(body.info().type(), body.info().multiplicity()))));
    }

    static boolean toOne(TypedSpec n) {
        return n.info().multiplicity() instanceof Multiplicity.Bounded b && b.isToOne();
    }

    static boolean empty(TypedSpec n) {
        return n instanceof TypedCollection c && c.elements().isEmpty() || RowReads.isNone(n)
                || n instanceof com.legend.compiler.spec.typed.TypedCast cast && empty(cast.source());
    }

    /** Whether {@code e} is properties read one of another from {@code object}. */
    private static boolean path(TypedSpec e, String object) {
        TypedSpec n = Pipelines.unwrapToOne(e);
        return n instanceof TypedVariable v && v.name().equals(object)
                || n instanceof TypedPropertyAccess pa && path(pa.source(), object)
                || n instanceof TypedNewInstanceCast c && path(c.source(), object);
    }
}
