// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CatalogFeature;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.NotImplementedException;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlType;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Variant/instance-literal SHAPE recognition for the {@link Lowerer} —
 * split from it purely by size (the file guardrail; the
 * Comparators/manyPropertyMap precedent). Pure static predicates and
 * rebuilds over the typed tree; no lowering state.
 */
final class VariantShapes {

    /** A comparison where one side rides the Any/JSON channel and the
     * other is a primitive LITERAL: the literal enters the channel
     * (to_json) — a bare VARCHAR would be parsed AS JSON by the engine
     * (getH2Versions' version cell against '1.4.200'). */
    static List<SqlExpr> alignLiteralToJson(List<TypedSpec> typed, List<SqlExpr> lowered) {
        for (int i = 0; i < 2; i++) {
            int j = 1 - i;
            if (isJson(lowered.get(i)) && !isJson(lowered.get(j))
                    && CastPolicy.literalish(typed.get(j))) {
                SqlExpr wrapped = SqlExpr.Call.of(SqlFn.TO_VARIANT, lowered.get(j));
                return i == 0 ? List.of(lowered.get(0), wrapped) : List.of(wrapped, lowered.get(1));
            }
        }
        return lowered;
    }

    private static boolean isJson(SqlExpr e) {
        return e.type() instanceof com.legend.sql.TypeFact.Typed t
                && t.type() == com.legend.sql.SqlType.Scalar.JSON;
    }

    private VariantShapes() {
    }

    /** An instance literal in relation position: {@code ^X(…)} or a collection of them. */
    static boolean isInstanceLiteral(TypedSpec source) {
        return source instanceof TypedNewInstance
                || (source instanceof TypedCollection c
                        && !c.elements().isEmpty()
                        && c.elements().stream().allMatch(e ->
                                e instanceof TypedNewInstance));
    }

    /** {@code $x.payload->get('person')->to(@Person)->isEmpty()}: EMPTINESS of a
     *  class conversion of a VARIANT. The conversion never materializes — the
     *  value is empty exactly when the JSON node is NULL (a missing key, a JSON
     *  null); the engine's DuckDB adapter passes these (PCT composition tests).
     *  The materialized to(@Class) VALUE stays its verbatim refusal (CastPolicy). */
    static boolean emptinessOverClassCast(com.legend.compiler.spec.typed.TypedNativeCall n) {
        return (Lowerer.isFamily(n, com.legend.builtin.Pure.AT_COLLECTION_IS_EMPTY) || Lowerer.isFamily(n, com.legend.builtin.Pure.AT_COLLECTION_IS_NOT_EMPTY))
                && n.args().size() == 1
                && n.args().get(0) instanceof TypedCast vc
                && variantCastBase(vc) == vc;
    }

    static SqlExpr emptiness(com.legend.compiler.spec.typed.TypedNativeCall n,
            java.util.function.Function<TypedSpec, SqlExpr> scalar) {
        TypedCast vc = (TypedCast) n.args().get(0);
        boolean none = Lowerer.isFamily(n, com.legend.builtin.Pure.AT_COLLECTION_IS_EMPTY);
        if (Stamps.isMany(vc)) {
            SqlExpr empty = Scalars.noElements(elements(scalar.apply(vc.source()), vc.info().multiplicity()));
            return none ? empty : SqlExpr.Call.of(SqlFn.NOT, empty);
        }
        // an object of a JSON source may be given as null, which has no text
        TypedSpec held = !vc.pure() ? vc.source()
                : new TypedCast(vc.source(), Type.Primitive.STRING,
                        new ExprType(Type.Primitive.STRING, Multiplicity.Bounded.ZERO_ONE), TypedCast.PURE_CAST);
        return SqlExpr.Call.of(none ? SqlFn.IS_NULL : SqlFn.IS_NOT_NULL, scalar.apply(held));
    }

    /**
     * The variant→class cast at the base of a property-access chain
     * ({@code to(@C).a.b} — every {@code source()} hop a property access,
     * an object of a JSON source held to one by {@code toOne()} too),
     * or null when the chain roots elsewhere.
     */
    static @com.legend.base.Nullable TypedCast variantCastBase(TypedSpec spec) {
        TypedSpec cur = spec;
        while (cur instanceof TypedPropertyAccess pa) {
            TypedSpec asked = askedForOne(pa.source());
            cur = asked != null ? asked : pa.source();
        }
        if (cur instanceof TypedCast vc
                && (vc.pure() || !readsOfOneAskedFor(spec))
                && vc.source().info().type() instanceof Type.ClassType vsrc
                && PlatformTypes.isVariant(vsrc)
                && vc.target() instanceof Type.ClassType vtgt
                && !PlatformTypes.isVariant(vtgt)) {
            return vc;
        }
        return null;
    }

    /** The object that {@code n} says is one, by {@code toOne()}; null where it says so of none. */
    private static @com.legend.base.Nullable TypedSpec askedForOne(TypedSpec n) {
        return n instanceof com.legend.compiler.spec.typed.TypedNativeCall c && c.args().size() == 1
                && Lowerer.isFamily(c, com.legend.builtin.Pure.AT_MULTIPLICITY_TO_ONE)
                && c.info().type() instanceof Type.ClassType ? c.args().get(0) : null;
    }

    /** Whether {@code spec} is read of an object that a {@code toOne()} on its path says is one. */
    static boolean readsOfOneAskedFor(TypedSpec spec) {
        return spec instanceof TypedPropertyAccess pa
                && (askedForOne(pa.source()) != null || readsOfOneAskedFor(pa.source()));
    }

    /** Whether {@code spec} is a list read out of a JSON document (a property's own values, or one property of each
     *  object of a list) or what a function gives of one, a list too ({@code $src.tags->sort()}). */
    static boolean listOfADocument(TypedSpec spec) {
        if (!spec.info().multiplicity().requireBounded("lowering").isMany()) {
            return false;
        }
        return switch (spec) {
            case TypedPropertyAccess p -> variantCastBase(p) != null;
            case com.legend.compiler.spec.typed.TypedNativeCall n ->
                    com.legend.builtin.Pure.AT_LEGEND_LITE_VALUES_IN.contains(n.callee().id())
                            || n.args().stream().anyMatch(VariantShapes::listOfADocument);
            case com.legend.compiler.spec.typed.TypedCast c -> listOfADocument(c.source());
            case com.legend.compiler.spec.typed.TypedMap m -> listOfADocument(m.source());
            case com.legend.compiler.spec.typed.TypedFilter f -> listOfADocument(f.source());
            case com.legend.compiler.spec.typed.TypedSort o -> listOfADocument(o.source());
            case com.legend.compiler.spec.typed.TypedSortBy o -> listOfADocument(o.source());
            case com.legend.compiler.spec.typed.TypedDistinct o -> listOfADocument(o.source());
            case com.legend.compiler.spec.typed.TypedLimit o -> listOfADocument(o.source());
            case com.legend.compiler.spec.typed.TypedDrop o -> listOfADocument(o.source());
            case com.legend.compiler.spec.typed.TypedSlice o -> listOfADocument(o.source());
            case com.legend.compiler.spec.typed.TypedConcatenate c -> listOfADocument(c.left())
                    || listOfADocument(c.right());
            case com.legend.compiler.spec.typed.TypedIf i -> listOfADocument(PureSql.thunkBody(i.thenBranch()))
                    || i.elseBranch().map(PureSql::thunkBody).filter(VariantShapes::listOfADocument).isPresent();
            default -> false;
        };
    }

    /** A list of a document's objects used as a value, which no read makes yet. */
    static NotImplementedException wholeObjects(Type.ClassType objects) {
        return new NotImplementedException(CatalogFeature.M2M_TRANSFORM_OVER_TO_MANY, "a list of '" + objects.fqn()
                + "' objects of a JSON document, used whole, is not supported yet");
    }

    /** {@code p} read out of the document its base casts to a class ({@link #variantCastBase}): a field at each
     *  property, the same field of every element where a list is read through, the last one at its own type. */
    static SqlExpr read(TypedPropertyAccess p, Function<TypedSpec, SqlExpr> scalar,
            Function<Type, Optional<List<Type.Column>>> layout, Supplier<String> element) {
        Type leaf = p.info().type();
        if (leaf instanceof Type.ClassType lc && !PlatformTypes.isVariant(lc) && !PlatformTypes.isAny(lc)) {
            if (Stamps.isMany(p) && variantCastBase(p) instanceof TypedCast vc
                    && vc.pure()) {
                throw wholeObjects(lc);
            }
            // a class-typed LEAF is the unsupported-column case: real relation runtime's verbatim rejection
            throw new ModelException(LegendCompileException.Phase.LOWER,
                    com.legend.error.CompileKind.TYPE_NOT_SUPPORTED_YET, List.of(lc.fqn()));
        }
        List<Step> path = new ArrayList<>();
        TypedSpec base = p;
        while (base instanceof TypedPropertyAccess read) {
            TypedSpec asked = askedForOne(read.source());
            path.add(0, new Step(read, asked != null));
            base = asked != null ? asked : read.source();
        }
        TypedCast document = (TypedCast) base;
        // the objects' names are the parameters of functions over lists, which not every database has: one value behind a
        // few objects does without
        Supplier<String> names = document.pure() && (Stamps.isMany(p) || path.size() > 3) ? element : null;
        SqlExpr from = scalar.apply(document.source());
        SqlExpr list = null;
        String x = "";
        List<Through> through = new ArrayList<>();
        if (Stamps.isMany(base) && !path.get(0).ofOne()) {
            // a null among a list's objects is one that gives nothing: only what is read of it says whether that may be
            list = elements(from, base.info().multiplicity());
            x = element.get();
            from = SqlExpr.Column.derived(null, x);
        } else {
            through.add(new Through(null, base.info().multiplicity().requireBounded("an object of a document"),
                    path.get(0).ofOne()));
        }
        for (int i = 0; i < path.size(); i++) {
            TypedPropertyAccess step = path.get(i).read();
            boolean asked = step != p && path.get(i + 1).ofOne();
            Multiplicity own = declared(step, layout, list != null);
            if (own.isMany() && !asked) {
                SqlExpr inner = readThrough(through, from, document, own.requireBounded("a list property").lower() > 0,
                        true, names,
                        held -> step == p ? leafOf(leaf, own, document, get(held, step)) : elements(get(held, step), own),
                        CanonicalRenderSql::emptyLike);
                list = list == null ? inner : each(list, x, inner, true);
                x = element.get();
                from = SqlExpr.Column.derived(null, x);
                through = new ArrayList<>();
            } else if (step != p) {
                through.add(new Through(step, own.requireBounded("an object of a document"), asked));
            } else {
                boolean required = list != null && Multiplicity.Bounded.ONE.equals(own) && !PlatformTypes.isVariant(leaf);
                SqlExpr read = readThrough(through, from, document, required, false, names, held -> {
                    SqlExpr value = leafOf(leaf, own, document, get(held, step));
                    return required ? ListEncodings.notNull(value, leaf) : value;
                }, value -> new SqlExpr.NullLit());
                if (list == null) {
                    return read;
                }
                SqlExpr values = each(list, x, read, false);
                // an object without an optional value, or without the object it is read of, gives none
                return required && through.stream().allMatch(Through::required) ? values : new SqlExpr.CompactList(values);
            }
        }
        return java.util.Objects.requireNonNull(list, "a path that ends in no value ends in a list");
    }

    private static SqlExpr get(SqlExpr object, TypedPropertyAccess step) {
        return SqlExpr.Call.of(SqlFn.VARIANT_GET, object, new SqlExpr.StringLit(step.property()));
    }

    /** A property of the path a document is read by, and whether {@code toOne()} says that the object it is read of is
     *  one. */
    private record Step(TypedPropertyAccess read, boolean ofOne) {
    }

    /** An object of a document a read goes through, the one {@code step} reads or where it is null the one it starts at,
     *  how many the class says there are, and whether {@code toOne()} says that it is one: an error even where there is
     *  no object to have it. */
    private record Through(@com.legend.base.Nullable TypedPropertyAccess step, Multiplicity.Bounded declared, boolean asked) {
        Through {
            declared = asked ? Multiplicity.Bounded.ONE : declared;
        }

        boolean required() {
            return declared.lower() > 0;
        }
    }

    /** What {@code read} gives of the object that {@code objects}, the outermost first, lead to from {@code from}: a
     *  required object of a JSON source that is not there raises, and without an optional one there is nothing to raise
     *  below it but for a {@code toOne()}, and {@code none} of what is read. A list of one that the source holds for an
     *  object is that object. {@code checked}: whether {@code read} may raise itself; {@code lists}: whether it gives a
     *  list. What is read of an object is written once where {@code names} gives it a name, else once for each way the
     *  source may hold it. The object a program converts ({@code to(@C)}) is asked nothing. */
    private static SqlExpr readThrough(List<Through> objects, SqlExpr from, TypedCast document, boolean checked,
            boolean lists, @com.legend.base.Nullable Supplier<String> names, UnaryOperator<SqlExpr> read,
            UnaryOperator<SqlExpr> none) {
        if (objects.isEmpty()) {
            return read.apply(from);
        }
        Through first = objects.get(0);
        SqlExpr object = first.step() == null ? from : get(from, first.step());
        if (names != null) {
            return readAlong(objects, ListEncodings.ofOne(object, first.declared(), UnaryOperator.identity(), object),
                    checked, lists, names, read, none);
        }
        List<Through> below = objects.subList(1, objects.size());
        UnaryOperator<SqlExpr> of = held -> readThrough(below, held, document, checked, lists, null, read, none);
        boolean must = first.required() && document.pure();
        boolean asks = must || checked || document.pure() && below.stream().anyMatch(Through::required);
        SqlExpr raise = raise(must, below);
        // the one of a list of one is asked what an object alone is: an empty list holds no object
        UnaryOperator<SqlExpr> alone = held -> {
            SqlExpr it = of.apply(held);
            return !asks ? it : new SqlExpr.Case(List.of(new SqlExpr.Case.When(Scalars.isOfKind(held,
                    com.legend.sql.JsonKind.OBJECT), it)), raise != null ? raise : none.apply(it), SqlExpr.Reason.RAISE);
        };
        return document.pure() ? ListEncodings.ofOne(object, first.declared(), alone, alone.apply(object))
                : alone.apply(object);
    }

    /** What is raised where an object that must be there is not; null where nothing is. */
    private static @com.legend.base.Nullable SqlExpr raise(boolean must, List<Through> below) {
        return !must && below.stream().noneMatch(Through::asked) ? null : SqlExpr.Call.of(SqlFn.ERROR,
                SqlExpr.RaiseText.placed(com.legend.sql.RaiseKind.SIZE_NOT_MULTIPLICITY, "[1]"));
    }

    /** {@link #readThrough} of a Pure document's {@code objects}, {@code first} the outermost, each under a name: the
     *  object reached so far is held in a list, which is empty once one on the way is not there, and each object's
     *  function is over that list. None is written inside another, which a database pays double for. */
    private static SqlExpr readAlong(List<Through> objects, SqlExpr first, boolean checked, boolean lists,
            Supplier<String> names, UnaryOperator<SqlExpr> read, UnaryOperator<SqlExpr> none) {
        SqlExpr reached = ListEncodings.single(first);
        for (int i = 0;; i++) {
            List<Through> below = objects.subList(i + 1, objects.size());
            boolean must = objects.get(i).required();
            boolean asks = must || checked || below.stream().anyMatch(Through::required);
            SqlExpr raise = raise(must, below);
            String x = names.get();
            SqlExpr held = SqlExpr.Column.derived(null, x);
            SqlExpr there = Scalars.isOfKind(held, com.legend.sql.JsonKind.OBJECT);
            if (below.isEmpty()) {
                SqlExpr it = read.apply(held);
                SqlExpr value = !asks ? it : new SqlExpr.Case(List.of(new SqlExpr.Case.When(there, it)),
                        raise != null ? raise : none.apply(it), SqlExpr.Reason.RAISE);
                SqlExpr values = ListEncodings.map(reached, new SqlExpr.Lambda(List.of(x), value), false, false, false,
                        lists);
                return lists ? values : SqlExpr.Call.of(SqlFn.LIST_GET, values, new SqlExpr.IntLit(1));
            }
            Through next = objects.get(i + 1);
            SqlExpr to = get(held, java.util.Objects.requireNonNull(next.step()));
            SqlExpr object = ListEncodings.ofOne(to, next.declared(), UnaryOperator.identity(), to);
            if (!asks) {
                reached = ListEncodings.map(reached, new SqlExpr.Lambda(List.of(x), object), false, false, false, false);
                continue;
            }
            SqlExpr one = ListEncodings.single(object);
            reached = ListEncodings.map(reached, new SqlExpr.Lambda(List.of(x), new SqlExpr.Case(List.of(
                    new SqlExpr.Case.When(there, one)), raise != null ? raise : CanonicalRenderSql.emptyLike(one),
                    SqlExpr.Reason.RAISE)), false, false, false, true);
        }
    }

    /** What the class says of the property {@code read} reads; a read's own multiplicity is that of the whole path. */
    private static Multiplicity declared(TypedPropertyAccess read, Function<Type, Optional<List<Type.Column>>> layout,
            boolean ofAList) {
        Type owner = read.source().info().type();
        Optional<Multiplicity> own = layout.apply(owner).orElse(List.of()).stream()
                .filter(c -> c.name().equals(read.property())).findFirst().map(Type.Column::multiplicity);
        if (own.isEmpty() && ofAList) {
            throw new NotImplementedException(CatalogFeature.M2M_TRANSFORM_OVER_TO_MANY, "'" + read.property() + "' of '"
                    + owner.typeName() + "', an association's end, read through a list of a JSON document is not supported yet");
        }
        return own.orElse(read.info().multiplicity());
    }

    /** The objects {@code document} holds where a list of them is declared: an array's elements, the one object it is,
     *  or none, as many as {@code declared} says. */
    private static SqlExpr elements(SqlExpr document, Multiplicity declared) {
        return ListEncodings.inBounds(new SqlExpr.Case(List.of(new SqlExpr.Case.When(Scalars.isOfKind(document, com.legend.sql.JsonKind.ARRAY),
                SqlExpr.Call.of(SqlFn.VARIANT_ELEMENTS, document))),
                new SqlExpr.CompactList(PureSql.asList(CollectionLanes.nullifyJsonNull(document), false)),
                SqlExpr.Reason.CARRIER), declared);
    }

    private static SqlExpr each(SqlExpr list, String x, SqlExpr value, boolean lists) {
        return ListEncodings.map(list, new SqlExpr.Lambda(List.of(x), value), false, false, false, lists);
    }

    /** {@code value}, what a JSON document's object holds for a plain property declared {@code own} of {@code type}: a
     *  date by the document's own reader. Of an object a program converts itself it is the database's cast. */
    private static SqlExpr leafOf(Type type, Multiplicity own, TypedCast document, SqlExpr value) {
        if (document.pure() && own.isMany()) {
            return ListEncodings.valuesIn(document.source(), new ExprType(type, own), value);
        }
        boolean date = ListEncodings.isDate(type) && document.pure();
        SqlType held = PureSql.type(date ? Type.Primitive.STRING : type);
        SqlExpr leaf = new SqlExpr.Cast(value, own.isMany() ? new SqlType.Array(held) : held, SqlExpr.Reason.DECLARED);
        return date ? ListEncodings.jsonDates(leaf, false) : leaf;
    }

    /** Rebuild a pair struct with fields COERCED to the LUB's slots (Any -> variant). A pair that is not there stays none,
     *  so that a list drops it, never a pair of nothings: one under a condition is rebuilt where the condition gives it,
     *  and any other that {@code mayBeNone} is asked. */
    static SqlExpr pairToLub(SqlExpr pair, Type own, Type.GenericType lub, boolean mayBeNone) {
        if (pair instanceof SqlExpr.NullLit) {
            return pair;
        }
        if (pair instanceof SqlExpr.Case c) {
            return new SqlExpr.Case(c.whens().stream().map(w -> new SqlExpr.Case.When(w.condition(), pairToLub(w.then(), own, lub,
                    mayBeNone))).toList(), c.otherwise() == null ? null : pairToLub(c.otherwise(), own, lub, mayBeNone),
                    c.reason());
        }
        String[] names = {"first", "second"};
        List<SqlExpr.StructLit.Field> fields = new ArrayList<>(2);
        for (int i = 0; i < 2; i++) {
            SqlExpr f = SqlExpr.StructGet.of(pair, names[i]);
            Type lubArg = lub.arguments().get(i);
            Type ownArg = own instanceof Type.GenericType og && og.arguments().size() == 2
                    ? og.arguments().get(i) : null;
            if (lubArg instanceof Type.ClassType lc
                    && PlatformTypes.isAny(lc)
                    && (ownArg == null || !(ownArg instanceof Type.ClassType oc
                            && PlatformTypes.isAny(oc)))) {
                f = SqlExpr.Call.of(SqlFn.TO_VARIANT, f);
            }
            fields.add(new SqlExpr.StructLit.Field(names[i], f));
        }
        SqlExpr rebuilt = new SqlExpr.StructLit(fields);
        return !mayBeNone || pair instanceof SqlExpr.StructLit ? rebuilt : new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                SqlExpr.Call.of(SqlFn.IS_NULL, pair), new SqlExpr.NullLit())), rebuilt, SqlExpr.Reason.CARRIER);
    }
}
