// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.builtin.Comparisons;
import com.legend.builtin.Pure;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedDrop;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedPackageableRef;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;
import com.legend.compiler.spec.typed.TypedSubst;

import java.util.List;
import java.util.function.Function;

/**
 * Chain-shape normalizations the resolver applies BEFORE object-space
 * resolution (group F burn, 2026-09-02) — two pure rewrites the engine's
 * own mapping-metamodel bodies need:
 *
 * <ul>
 *   <li><b>{@code last()} over a sorted chain</b> is {@code first()} over
 *   the same chain sorted the other way: every {@code sortBy} below
 *   (through the row-preserving filter / cast wrappers) flips direction and
 *   the call becomes the first-like row-count op the pipeline already
 *   lowers ({@code LIMIT 1}). A {@code last()} with no sort beneath stays
 *   as written — the resolver's loud wall, never an arbitrary row.</li>
 *   <li><b>Element identity equality</b>: {@code $x.cls == SomeElement}
 *   where the property is class-typed (a row) and the other side is a
 *   REFERENCE to a tracked, system-mapped element (D3) compares the D2
 *   identities — the row's primary-key pseudo-binding read against the
 *   reference's path literal ({@code elementToPath} on both sides, folded
 *   here). Pure's instance equality over metamodel elements IS identity.</li>
 * </ul>
 */
public final class ChainNormalizer {

    private ChainNormalizer() {
    }

    private static final String LAST_FQN = "meta::pure::functions::collection::last";

    static TypedSpec normalize(TypedSpec stmt, ModelContext ctx,
            Function<TypedPackageableRef, java.util.Optional<String>> trackedElementClass) {
        if (stmt.anyNode(ChainNormalizer::isTailOrInit)) {
            stmt.eachNode(ChainNormalizer::refuseACutBeforeAJoin);
        }
        return stmt.rewriteNodes(n -> true, n -> normalized(n, ctx, trackedElementClass));
    }

    /** {@code r}, its children normalized. */
    private static TypedSpec normalized(TypedSpec r, ModelContext ctx,
            Function<TypedPackageableRef, java.util.Optional<String>> trackedElementClass) {
        if (r instanceof TypedNativeCall c && c.args().size() == 1
                && LAST_FQN.equals(c.callee().qualifiedName())) {
            TypedSpec flipped = reversed(c.args().get(0));
            if (flipped != null) {
                return new TypedNativeCall(oneArgCallee(ctx,
                        "meta::pure::functions::collection::first"),
                        List.of(flipped), c.info());
            }
        }
        if (r instanceof TypedNativeCall c && Pure.AT_COLLECTION_TAIL.contains(c.callee().id())
                && isAnExtentsChain(c.args().get(0))) {
            return withoutFirst(aRowAnObject(c.args().get(0)), c.info());
        }
        if (r instanceof TypedNativeCall c && Pure.AT_COLLECTION_INIT.contains(c.callee().id())
                && isAnExtentsChain(c.args().get(0))) {
            return withoutLast(aRowAnObject(c.args().get(0)), c.info());
        }
        if (r instanceof TypedNativeCall c && c.args().size() == 2
                && Comparisons.EQUAL.contains(c.callee().id())) {
            TypedSpec a = c.args().get(0);
            TypedSpec b = c.args().get(1);
            TypedSpec rw = identityEquality(c, a, b, ctx, trackedElementClass);
            if (rw == null) {
                rw = identityEquality(c, b, a, ctx, trackedElementClass);
            }
            if (rw != null) {
                return rw;
            }
        }
        if (r instanceof TypedNativeCall c && Comparisons.TDS_CONTAINS.contains(c.callee().id())) {
            return ofItsObject(c);
        }
        return r;
    }

    /** {@code object->tdsContains([f, g], ...)} holding what each function answers for the object in the function's place:
     *  the object's own reads, which every later pass sees as any other of the query's. */
    private static TypedSpec ofItsObject(TypedNativeCall call) {
        TypedSpec object = call.args().get(0);
        TypedSpec functions = call.args().get(1);
        List<TypedSpec> values = new java.util.ArrayList<>();
        for (TypedSpec f : functions instanceof TypedCollection fs ? fs.elements() : List.of(functions)) {
            if (com.legend.compiler.element.type.PlatformTypes.functionTypeOf(f.info().type()) == null) {
                // no function, so the object's value already: a tree the resolver hands on is read here again
                values.add(f);
                continue;
            }
            if (!(Pipelines.unwrapToOne(f) instanceof TypedLambda l) || l.parameters().size() != 1 || l.body().size() != 1) {
                throw new com.legend.error.NotImplementedException("tdsContains of a function that is not written in the"
                        + " call as one expression is not supported yet");
            }
            values.add(TypedSubst.apply(l.body().get(0), java.util.Map.of(l.parameters().get(0), object)));
        }
        List<TypedSpec> args = new java.util.ArrayList<>(call.args());
        args.set(1, new TypedCollection(values, functions.info()));
        return call.withChildren(args);
    }

    /**
     * A query over stored objects without the {@code toOneMany()} calls that say only how many are expected, as
     * {@code toOne()} says it: one on the objects themselves, and one that is a column's whole value, which the column
     * holds a row each as it holds the values without the call. One that hands its values on to a function stays as
     * written, and so does one over values the query itself wrote, which is checked.
     */
    static TypedSpec withoutToOneMany(TypedSpec query) {
        return query.rewriteNodes(n -> true, n -> switch (n) {
            case TypedNativeCall c when isToOneMany(c) && Type.asClassType(c.args().get(0).info().type()) != null
                    && fromAnObject(c.args().get(0)) -> c.args().get(0);
            case TypedProject p -> {
                List<TypedFuncCol> columns = p.columns().stream().map(c -> {
                    TypedLambda fn = ofItsValues(c.fn());
                    return fn == c.fn() ? c : new TypedFuncCol(c.name(), fn, c.documentation());
                }).toList();
                yield columns.equals(p.columns()) ? p : new TypedProject(p.source(), columns, p.info());
            }
            case TypedGroupBy g -> {
                List<TypedGroupBy.GroupKey> keys = g.keys().stream().map(k -> {
                    TypedLambda written = k.fn().orElse(null);
                    TypedLambda fn = written == null ? null : ofItsValues(written);
                    return fn == written || fn == null ? k
                            : new TypedGroupBy.GroupKey(k.column(), java.util.Optional.of(fn));
                }).toList();
                List<TypedAggCol> aggs = g.aggs().stream().map(a -> {
                    TypedLambda map = ofItsValues(a.map());
                    return map == a.map() ? a : new TypedAggCol(a.name(), map, a.reduce(), a.order());
                }).toList();
                yield keys.equals(g.keys()) && aggs.equals(g.aggs()) ? g : new TypedGroupBy(g.source(), keys, aggs, g.info());
            }
            default -> n;
        });
    }

    private static boolean isToOneMany(TypedSpec n) {
        return n instanceof TypedNativeCall c && Pure.AT_MULTIPLICITY_TO_ONE_MANY.contains(c.callee().id());
    }

    /** {@code column} answering the values its {@code toOneMany()} is of, where that call is all it answers. */
    private static TypedLambda ofItsValues(TypedLambda column) {
        if (!(column.body().getLast() instanceof TypedNativeCall value) || !isToOneMany(value)
                || !fromAnObject(value.args().get(0))) {
            return column;
        }
        List<TypedSpec> body = new java.util.ArrayList<>(column.body());
        body.set(body.size() - 1, value.args().get(0));
        // a call of a call says the same twice
        return ofItsValues(new TypedLambda(column.parameters(), body, column.info(), column.quoted()));
    }

    /** Whether the values of {@code n} are stored objects, or are read off them by navigation alone: a list in the query
     *  is neither, nor is what a function computes, whatever it reads. */
    private static boolean fromAnObject(TypedSpec n) {
        return switch (n) {
            case com.legend.compiler.spec.typed.TypedGetAll ignored -> true;
            case com.legend.compiler.spec.typed.TypedVariable v -> Type.asClassType(v.info().type()) != null;
            case com.legend.compiler.spec.typed.TypedIf i -> fromAnObject(i.thenBranch())
                    && i.elseBranch().map(ChainNormalizer::fromAnObject).orElse(true);
            case TypedPropertyAccess read -> fromAnObject(read.source());
            case com.legend.compiler.spec.typed.TypedMilestonedAccess read -> fromAnObject(read.source());
            // what the mapper answers is the map's values: read off its parameter, not written or computed there
            case com.legend.compiler.spec.typed.TypedMap each -> fromAnObject(each.source())
                    && fromAnObject(each.mapper().body().getLast());
            case TypedFilter some -> fromAnObject(some.source());
            case TypedCast as -> fromAnObject(as.source());
            case TypedSortBy sorted -> fromAnObject(sorted.source());
            case com.legend.compiler.spec.typed.TypedLimit first -> fromAnObject(first.source());
            case com.legend.compiler.spec.typed.TypedDrop rest -> fromAnObject(rest.source());
            case com.legend.compiler.spec.typed.TypedSlice some -> fromAnObject(some.source());
            // the calls that say how many, which answer what they are given
            case TypedNativeCall c -> c.args().size() == 1 && (isToOneMany(c) || Pure.isToOneCall(c.callee().qualifiedName()))
                    && fromAnObject(c.args().get(0));
            default -> false;
        };
    }

    /** {@code tail()} and {@code init()} cut rows, which are the objects only where each object is one row: over an
     *  extent that is filtered, sorted and cut ({@link #aRowAnObject}), and where no function over the objects left joins
     *  rows to them. Anything else is refused until a cut is made over objects. */
    private static void refuseACutBeforeAJoin(TypedSpec n) {
        List<TypedSpec> parts = n.children();
        if (parts.stream().anyMatch(source -> cutsByTailOrInit(source)
                && parts.stream().anyMatch(other -> other != source && joinsRows(other)))) {
            throw cutOfJoinedRows(n);
        }
    }

    /** {@code chain}, where it is a row an object: an extent, and over it only sorts, filters and cuts that join no rows.
     *  A navigation or a map answers rows that are no object each, so neither is such a step. */
    private static TypedSpec aRowAnObject(TypedSpec chain) {
        TypedSpec at = chain;
        while (!(at instanceof com.legend.compiler.spec.typed.TypedGetAll)) {
            TypedSpec step = ClassSorts.classSortOf(at) instanceof TypedSortBy sort ? sort : at;
            List<TypedSpec> parts = step.children();
            if (!(step instanceof TypedSortBy || handsItsObjectsOn(step))
                    || parts.subList(1, parts.size()).stream().anyMatch(ChainNormalizer::joinsRows)) {
                throw cutOfJoinedRows(step);
            }
            at = parts.get(0);
        }
        return chain;
    }

    /** Whether {@code step} answers objects of its source, each as it was and in the order they came: a filter, a cut, a
     *  {@code toOneMany()}. The sorts beneath such a step still order what it answers. */
    private static boolean handsItsObjectsOn(TypedSpec step) {
        return step instanceof TypedFilter || step instanceof TypedDrop
                || step instanceof com.legend.compiler.spec.typed.TypedLimit
                || step instanceof com.legend.compiler.spec.typed.TypedSlice || isToOneMany(step);
    }

    private static NotImplementedException cutOfJoinedRows(TypedSpec reader) {
        CatalogFeature feature = switch (reader) {
            case TypedGroupBy g -> CatalogFeature.QUERY_GROUP_BY;
            case TypedFilter f -> CatalogFeature.QUERY_FILTER;
            default -> CatalogFeature.PROJECTION;
        };
        return new NotImplementedException(feature, "tail() and init() of a class's objects are supported over the"
                + " class's objects filtered, sorted by a key and cut, where no to-many property is read beneath the"
                + " cut or in a function over the objects left: only there is each object one row for the cut to"
                + " count");
    }

    /** Whether {@code part} of a function over objects joins rows to them: it reads a to-many property, or answers many
     *  values an object. */
    private static boolean joinsRows(TypedSpec part) {
        return part.anyNode(ChainNormalizer::readsMany)
                || part instanceof TypedLambda value && value.body().getLast().info().multiplicity().isMany();
    }

    /** Whether {@code n} is a read of a to-many property. */
    static boolean readsMany(TypedSpec n) {
        return (n instanceof TypedPropertyAccess || n instanceof com.legend.compiler.spec.typed.TypedMilestonedAccess)
                && n.info().multiplicity().isMany();
    }

    private static boolean cutsByTailOrInit(TypedSpec chain) {
        return chain.anyNode(n -> Type.asClassType(n.info().type()) != null, ChainNormalizer::isTailOrInit);
    }

    private static boolean isTailOrInit(TypedSpec n) {
        return n instanceof TypedNativeCall c && (Pure.AT_COLLECTION_TAIL.contains(c.callee().id())
                || Pure.AT_COLLECTION_INIT.contains(c.callee().id())) && isAnExtentsChain(c.args().get(0));
    }

    private static boolean isAnExtentsChain(TypedSpec n) {
        return Type.asClassType(n.info().type()) != null
                && n.anyNode(k -> k instanceof com.legend.compiler.spec.typed.TypedGetAll);
    }

    private static TypedSpec withoutFirst(TypedSpec chain, ExprType info) {
        return new TypedDrop(chain, new TypedCInteger(1L, ExprType.one(Type.Primitive.INTEGER)), info);
    }

    /** The objects of a sorted chain but the last: the first of the chain the other way round dropped, and the rest put
     *  back in order. */
    private static TypedSpec withoutLast(TypedSpec chain, ExprType info) {
        TypedSpec reversed = reversed(chain);
        List<TypedSortBy> order = order(chain);
        if (reversed == null || order.isEmpty()) {
            throw new com.legend.error.NotImplementedException("init() of a class's objects is supported where they are"
                    + " sorted: in no order none of them is the last");
        }
        return sorted(withoutFirst(reversed, info), order, true);
    }

    /** {@code n} the other way round: sorted by each key of its order turned round. Beneath a cast or a navigation, which
     *  keep their source's order, it is the source that is. Null where nothing sorts it. */
    static @com.legend.base.Nullable TypedSpec reversed(TypedSpec n) {
        List<TypedSortBy> order = order(n);
        if (!order.isEmpty()) {
            return sorted(n, order, false);
        }
        return switch (n) {
            case TypedFilter f -> {
                TypedSpec inner = reversed(f.source());
                yield inner == null ? null
                        : f.rebuilt(inner, f.predicate(), f.info());
            }
            case TypedCast tc -> {
                TypedSpec inner = reversed(tc.source());
                yield inner == null ? null : tc.withChildren(List.of(inner));
            }
            case TypedPropertyAccess pa -> {
                TypedSpec inner = reversed(pa.source());
                yield inner == null ? null : pa.withChildren(List.of(inner));
            }
            default -> null;
        };
    }

    /** The sorts that order {@code n}'s objects, the deciding one first: Pure's sort is stable, so each beneath decides
     *  among what those over it leave equal. */
    private static List<TypedSortBy> order(TypedSpec n) {
        List<TypedSortBy> order = new java.util.ArrayList<>();
        TypedSpec at = n;
        while (true) {
            TypedSortBy sort = at instanceof TypedSortBy sb ? sb : ClassSorts.classSortOf(at);
            if (sort != null) {
                if (order.stream().noneMatch(s -> s.key().equals(sort.key()))) {
                    order.add(sort);
                }
                at = sort.source();
            } else if (handsItsObjectsOn(at)) {
                at = at.children().get(0);
            } else {
                return order;
            }
        }
    }

    private static TypedSpec sorted(TypedSpec n, List<TypedSortBy> order, boolean asWritten) {
        TypedSpec out = n;
        for (TypedSortBy s : order.reversed()) {
            out = new TypedSortBy(out, s.key(), s.ascending() == asWritten, s.keyAlias(), n.info());
        }
        return out;
    }

    /** {@code equal(<class-typed row read>, <tracked element reference>)}
     * as key-equality; null when the pair is not that shape. */
    private static @com.legend.base.Nullable TypedSpec identityEquality(TypedNativeCall eq,
            TypedSpec row, TypedSpec ref, ModelContext ctx,
            Function<TypedPackageableRef, java.util.Optional<String>> trackedElementClass) {
        // the row read's class: bare or parameterized (the spec's
        // SetImplementation.class is Class<Any> — Type.classFqn)
        // a SINGLE-ELEMENT pick around the read (toOne / first / at(0) —
        // the system functions' `.resolved->toOne()`, a test's `->at(0)`)
        // is the read itself for identity: the rewrite yields one boolean
        // per picked row, and a many-row pick stays loud downstream (the
        // condition egress demands exactly one)
        row = unwrapSinglePick(row);
        if (!(row instanceof TypedPropertyAccess) && ref instanceof TypedPackageableRef gpr) {
            return keyIdentity(eq, row, gpr, ctx, trackedElementClass);
        }
        String rowCls = row instanceof TypedPropertyAccess rpa
                ? Type.classFqn(rpa.info().type()) : null;
        if (!(ref instanceof TypedPackageableRef pr)
                || !(row instanceof TypedPropertyAccess pa)
                || rowCls == null) {
            return null;
        }
        String refCls = trackedElementClass.apply(pr).orElse(null);
        // a CLASS reference is typed Class<X> (Typer.classReference); its
        // element is a Class row when the Class metaclass is seeded
        if (refCls == null && pr.info().type() instanceof Type.GenericType g
                && com.legend.compiler.element.type.PlatformTypes.isClassMetaclass(g)
                && ctx.tracksClassifier(com.legend.compiler.element.type.PlatformTypes.CLASS_METACLASS)) {
            refCls = com.legend.compiler.element.type.PlatformTypes.CLASS_METACLASS;
        }
        if (refCls == null || !(ctx.isSubtype(refCls, rowCls)
                || ctx.isSubtype(rowCls, refCls))) {
            return null;
        }
        // the navigation's FOREIGN-KEY IDENTITY pseudo-binding (registered
        // by ClassSources when the slot's join is one equality on the
        // target's key) — a plain row read, so it resolves in every scope;
        // an unregisterable slot stays the loud "not mapped" wall
        ExprType str = new ExprType(Type.Primitive.STRING, Multiplicity.Bounded.ONE);
        TypedSpec keyRead = new TypedPropertyAccess(pa.source(),
                com.legend.model.ClassMapping.foreignKeyBinding(pa.property()), str);
        return new TypedNativeCall(eq.callee(),
                List.of(keyRead, new TypedCString(pr.fullPath(), str)), eq.info(), null);
    }

    /** {@code equal(<element-typed class query>, <tracked element reference>)}
     * for a query that is NOT a navigation read (a union of guarded if
     * branches, a filtered extent): identity is the KEY — the query's
     * instances mapped to their primary-key pseudo-binding (every class
     * source registers it), the one instance's key against the reference's
     * path. Null when the pair is not that shape or the metaclass has no
     * single key column. */
    private static @com.legend.base.Nullable TypedSpec keyIdentity(TypedNativeCall eq,
            TypedSpec row, TypedPackageableRef pr, ModelContext ctx,
            Function<TypedPackageableRef, java.util.Optional<String>> trackedElementClass) {
        String rowCls = Type.classFqn(row.info().type());
        String refCls = trackedElementClass.apply(pr).orElse(null);
        if (rowCls == null || refCls == null || !(ctx.isSubtype(refCls, rowCls)
                || ctx.isSubtype(rowCls, refCls))) {
            return null;
        }
        var md = ctx.findMapping(com.legend.builtin.SystemMetamodel.MAPPING_FQN).orElse(null);
        List<String> pk = md == null ? List.of()
                : md.bindings().ofClass(refCls).stream().findFirst()
                        .map(com.legend.model.MappingDefinition.ClassBinding::primaryKeyColumns)
                        .orElse(List.of());
        if (pk.size() != 1) {
            return null;
        }
        var one = Multiplicity.Bounded.ONE;
        ExprType str = new ExprType(Type.Primitive.STRING, one);
        Type elem = row.info().type();
        String v = "_idk";
        TypedSpec keyRead = new TypedPropertyAccess(
                new com.legend.compiler.spec.typed.TypedVariable(v, new ExprType(elem, one)),
                com.legend.model.ClassMapping.primaryKeyBinding(pk.get(0)), str);
        var keys = new com.legend.compiler.spec.typed.TypedMap(row,
                new com.legend.compiler.spec.typed.TypedLambda(List.of(v), List.of(keyRead),
                        new ExprType(new Type.FunctionType(List.of(new Type.Param(elem, one)),
                                new Type.Param(Type.Primitive.STRING, one)), one)),
                new ExprType(Type.Primitive.STRING, Multiplicity.Bounded.ZERO_MANY));
        TypedSpec key = new TypedNativeCall(oneArgCallee(ctx,
                "meta::pure::functions::multiplicity::toOne"), List.of(keys), str);
        return new TypedNativeCall(eq.callee(),
                List.of(key, new TypedCString(pr.fullPath(), str)), eq.info(), null);
    }

    /** {@code equal(a, b)} as the identity condition of two element-typed
     *  sides — minted HERE (a compiler layer) for the verdict layer's
     *  {@code assertIs} arm; the normalizer's own identity rewrite then
     *  turns it into the key compare. */
    public static TypedSpec identityCondition(ModelContext ctx, TypedSpec a, TypedSpec b) {
        var eqFns = ctx.findFunction("meta::pure::functions::boolean::equal")
                .stream().filter(f -> f.parameters().size() == 2).toList();
        if (eqFns.size() != 1) {
            throw new IllegalStateException("resolver bug: expected one 2-arg boolean::equal");
        }
        return new TypedNativeCall(eqFns.get(0), List.of(a, b),
                new ExprType(Type.Primitive.BOOLEAN, Multiplicity.Bounded.ONE));
    }

    private static TypedSpec unwrapSinglePick(TypedSpec n) {
        while (n instanceof TypedNativeCall c && !c.args().isEmpty()) {
            // as its code wrote it (TypedNativeCall.writtenId: legend-engine's toOne with no check is a toOne; L4, 2026-12-02)
            com.legend.model.FunctionId key = c.writtenId();
            boolean pick = (Pure.AT_MULTIPLICITY_TO_ONE.contains(key) && c.args().size() == 1)
                    || ((Pure.AT_RELATION_FIRST.contains(key) || Pure.AT_COLLECTION_FIRST.contains(key)) && c.args().size() == 1)
                    // distinctness does not change WHICH elements: identity-preserving
                    || (Comparisons.REMOVE_DUPLICATES.contains(key) && c.args().size() == 1)
                    || (Pure.AT_COLLECTION_AT.contains(key) && c.args().size() == 2
                            && c.args().get(1) instanceof com.legend.compiler.spec.typed.TypedCInteger i
                            && i.value().longValue() == 0);
            if (!pick) {
                break;
            }
            n = c.args().get(0);
        }
        return n;
    }

    /** The one-parameter registration of a collection native by FQN. */
    static TypedFunction oneArgCallee(ModelContext ctx, String fqn) {
        var fns = ctx.findFunction(fqn).stream()
                .filter(f -> f.parameters().size() == 1).toList();
        if (fns.size() != 1) {
            throw new IllegalStateException("resolver bug: expected one 1-arg " + fqn);
        }
        return fns.get(0);
    }
}
