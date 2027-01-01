// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlType;

import java.util.List;

/**
 * The COLLECTION-value list encodings (extracted from {@link Lowerer} at
 * the file guardrail): map/slice over values that travel as DuckDB
 * lists. Relation-typed sources never come here — they take the
 * relation arms.
 */
final class ListEncodings {

    private ListEncodings() {
    }

    /**
     * {@code map} over a collection VALUE. WIRE SHAPE FOLLOWS THE TYPE
     * (tenet: types drive construction): a TO-ONE/[0..1] source cannot
     * feed {@code list_transform} bare — a BINDER error even in a dead
     * CASE arm (DuckDB type-checks both arms; assertEquals' many-path
     * over a {@code head()} actual — Phase 4 channel B, 12 essential
     * tests) — so a SCALAR-shaped source wraps as its singleton list
     * (one already list-shaped — a one-element collection literal —
     * passes through); and when the map RESULT is itself to-one/[0..1],
     * the value unwraps back to the scalar wire. A [0..1] source
     * null-guards both ways: map over EMPTY is EMPTY, never
     * {@code f(NULL)}.
     */
    /** The scalar-channel {@code TypedMap} lowering — moved from the
     * Lowerer at the shape limit (the numbered-seam split): the
     * wire-shape policy's own front door. {@code []->map(f) == []}
     * (Part-1 fix, 2026-08-26): a [0..0] source is the EMPTY value —
     * NullLit, the TypedCollection-empty convention (mapping over it
     * tripped the ONE-STAMP/LIST-SHAPE invariant). The mapper's param
     * stamps as the source's element (§4bZ-U leg 2,
     * LambdaBinding.mapMapper). */
    /** The scalar-channel {@code TypedSortBy} lowering (TDG lane S1):
     * collection sortBy = the SAME stable {k,i,v} struct-sort encoding
     * as the 3-arg native sort rule (Scalars: key first, index second
     * so equal keys stay stable, unwrap {@code .v}), with the key
     * lambda lowered under the map ELEMENT door. The database executes
     * the sort — never host Java (charter anti-pattern 1). */
    static SqlExpr lowerSortBy(Lowerer lw,
            com.legend.compiler.spec.typed.TypedSortBy sb,
            com.legend.lowering.Resolvers.ColumnResolver columns) {
        var mult = sb.source().info().multiplicity();
        if (mult instanceof com.legend.compiler.element.type.Multiplicity
                .Bounded z && z.upper() != null && z.upper() <= 1) {
            // sort over <=1 values IS the operand (the native rule's
            // stamp-read identity)
            return lw.scalar(sb.source(), columns);
        }
        if (sb.key().parameters().size() != 1) {
            throw new com.legend.error.NotImplementedException(
                    "collection sortBy expects a one-parameter key lambda");
        }
        SqlExpr src = lw.scalar(sb.source(), columns);
        String param = sb.key().parameters().get(0);
        SqlExpr keyBody = lw.scalar(LambdaBinding.last(sb.key()),
                LambdaBinding.mapElemResolver(param, src, false,
                        LambdaBinding.lambdaResolver(
                                sb.key().parameters(), columns)));
        // ELEMENT-carried indices (list_zip with 1..n) instead of
        // LIST_GET(src, i) inside the lambdas: a source that is itself a
        // scalar SUBQUERY (a JSON tree read off an executed frame) cannot
        // be referenced inside a lambda body (DuckDB: "subqueries in
        // lambda expressions are not supported"); the outer arguments
        // may be anything. The (k, i, v) struct sort keeps the stable
        // index tie-break exactly as before.
        SqlExpr range = SqlExpr.Call.of(SqlFn.RANGE_FN,
                new SqlExpr.IntLit(1),
                SqlExpr.Call.of(SqlFn.PLUS,
                        size(src),
                        new SqlExpr.IntLit(1)));
        SqlExpr zipped = SqlExpr.Call.of(SqlFn.LIST_ZIP, src, range);
        SqlExpr z = SqlExpr.Column.param("_sb_z", zipped);
        SqlExpr valAt = new SqlExpr.StructGet(z, "1");
        SqlExpr i = new SqlExpr.StructGet(z, "2");
        SqlExpr keyExpr = Scalars.substituteRef(keyBody, param, valAt);
        SqlExpr idxField = sb.ascending() ? i
                : SqlExpr.Call.of(SqlFn.MINUS, new SqlExpr.IntLit(0), i);
        SqlExpr pairs = SqlExpr.Call.of(SqlFn.LIST_TRANSFORM, zipped,
                new SqlExpr.Lambda(List.of("_sb_z"),
                        new SqlExpr.StructLit(List.of(
                                new SqlExpr.StructLit.Field("k", keyExpr),
                                new SqlExpr.StructLit.Field("i", idxField),
                                new SqlExpr.StructLit.Field("v", valAt)))));
        SqlExpr sorted = new SqlExpr.Call(
                sb.ascending() ? SqlFn.LIST_SORT : SqlFn.LIST_SORT_DESC,
                List.of(pairs));
        return SqlExpr.Call.of(SqlFn.LIST_TRANSFORM, sorted,
                new SqlExpr.Lambda(List.of("_sb_e"),
                        new SqlExpr.StructGet(
                                SqlExpr.Column.param("_sb_e", sorted), "v")));
    }

    static SqlExpr lowerMap(Lowerer lw,
            com.legend.compiler.spec.typed.TypedMap m,
            com.legend.lowering.Resolvers.ColumnResolver columns) {
        var mult = m.source().info().multiplicity();
        if (mult instanceof com.legend.compiler.element.type.Multiplicity
                .Bounded z && z.upper() != null && z.upper() == 0) {
            return new SqlExpr.NullLit();
        }
        SqlExpr mSrc = lw.scalar(m.source(), columns);
        // A LIST OF MIXED KINDS IS READ AS ITS KINDS UNDER map, as filter reads it (Lowerer's TypedFilter arm): the
        // function's parameter is then the element with its kind, and a comparison inside the function is the
        // rule's. Until 2026-11-29 a written list of two number kinds was read on its JSON carrier here, and
        // [1D, 2]->map(n | $n == 1) compared two JSON texts: false for the Decimal 1.
        SqlExpr.TaggedList mixedSource = Scalars.asTaggedList(m.source(), mSrc);
        if (mixedSource != null) {
            mSrc = mixedSource;
        }
        // A FUNCTION IS NOT APPLIED TO AN EMPTY SLOT (step 6B, slice 5): a list built by a map whose function may
        // answer nothing holds a NULL slot for each element it answered nothing for, which is no element of the Pure
        // list -- so a map OVER such a list reads it with those slots dropped. Until then
        // [1, 2]->map(x | if($x == 1, |1, |[]))->map(y | 7) answered [7, 7]. Only where the query's text shows the
        // source builds such slots: any other list is read as it is, and no statement that has no such source
        // grows (compacting every mapped list where it is built added a filter to statements that never read the
        // slots: the SQL size pins, the slice's first round).
        mSrc = CollectionLanes.withoutEmptySlots(m.source(), mSrc);
        // requireBounded: a VAR stamp surviving to lowering stays LOUD
        // (the Lowerer.isMany contract this call replaced)
        boolean mToOne = !mult.requireBounded("lowering").isMany();
        boolean optional = mult instanceof com.legend.compiler.element.type.Multiplicity.Bounded sb && sb.lower() == 0;
        boolean resultOne = m.info().multiplicity() instanceof com.legend.compiler.element.type.Multiplicity.Bounded rb
                && rb.upper() != null && rb.upper() == 1;
        if (mToOne && resultOne && m.mapper().parameters().size() == 1 && mSrc instanceof SqlExpr.Column read
                && readAgain(read)) {
            return ofOneColumn(lw, m, read, optional, columns);
        }
        // pure's map concatenates the per-element results: a mapper whose value is many (a spelled collection, a
        // many-valued property, an inner map or filter) flattens -- by the body's multiplicity, which a List<T>[1]
        // value (one object, an array in SQL) does not have
        List<com.legend.compiler.spec.typed.TypedSpec> body = m.mapper().body();
        boolean manyValued = body.get(body.size() - 1).info().multiplicity().requireBounded("lowering").isMany();
        return map(mSrc,
                LambdaBinding.mapMapper(lw, m, mSrc, mToOne, columns),
                mToOne,
                optional,
                resultOne,
                ValueCollections.isCollectionMapper(m.mapper()) || manyValued);
    }

    /** {@code valuesIn(json, @T, @[m])}: a property's values in a JSON document (Pure.Lite.VALUES_IN). */
    static SqlExpr valuesIn(com.legend.compiler.spec.typed.TypedNativeCall n, SqlExpr json) {
        return valuesIn(n.args().get(0), n.info(), json);
    }

    /** What {@code json}, which {@code document} lowers to, holds for a property declared {@code listed}, a date read
     *  from its text. */
    static SqlExpr valuesIn(com.legend.compiler.spec.typed.TypedSpec document,
            com.legend.compiler.element.type.ExprType listed, SqlExpr json) {
        if (!isDate(listed.type())) {
            var size = listed.multiplicity().requireBounded("a property's multiplicity");
            return size.isToOne() && com.legend.compiler.element.type.PlatformTypes.isVariant(listed.type())
                    ? oneIn(json, size) : listOf(document, listed, json, listed.type());
        }
        var text = com.legend.compiler.element.type.Type.Primitive.STRING;
        boolean many = listed.multiplicity().requireBounded("a date's multiplicity").isMany();
        return jsonDates(many ? listOf(document, listed, json, text) : CastPolicy.lower(
                new com.legend.compiler.spec.typed.TypedCast(document, text,
                        new com.legend.compiler.element.type.ExprType(text,
                                com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE),
                        com.legend.compiler.spec.typed.TypedCast.PURE_CAST), json, false), many);
    }

    /** The one value {@code json} is, or the one of a list of one, as it is held; null where it is none. */
    private static SqlExpr oneIn(SqlExpr json,
            com.legend.compiler.element.type.Multiplicity.Bounded bounds) {
        SqlExpr none = SqlExpr.Call.of(SqlFn.OR, SqlExpr.Call.of(SqlFn.IS_NULL, json),
                Scalars.isOfKind(json, com.legend.sql.JsonKind.NULL));
        SqlExpr alone = bounds.lower() > 0 ? Scalars.guarded(none, notOfSize(bounds, new SqlExpr.IntLit(0)), json)
                : new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.NOT, none), json)), null,
                        SqlExpr.Reason.USER);
        return ofOne(json, bounds, java.util.function.UnaryOperator.identity(), alone);
    }

    /** What {@code read} gives of the one value of the list that {@code json} may hold where a class has one value;
     *  {@code alone} where it holds no list. */
    static SqlExpr ofOne(SqlExpr json, com.legend.compiler.element.type.Multiplicity.Bounded bounds,
            java.util.function.UnaryOperator<SqlExpr> read, SqlExpr alone) {
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(Scalars.isOfKind(json, com.legend.sql.JsonKind.ARRAY),
                within(bounds, SqlExpr.Call.of(SqlFn.JSON_ARRAY_LENGTH, json), read.apply(
                        SqlExpr.Call.of(SqlFn.VARIANT_GET, json, new SqlExpr.IntLit(0)))))), alone, SqlExpr.Reason.USER);
    }

    /** {@code values}, {@code size} of them: raises where {@code bounds} do not hold as many. */
    private static SqlExpr within(
            com.legend.compiler.element.type.Multiplicity.Bounded bounds, SqlExpr size, SqlExpr values) {
        SqlExpr outside = bounds.lower() == 0 ? null
                : SqlExpr.Call.of(SqlFn.LESS, size, new SqlExpr.IntLit(bounds.lower()));
        if (bounds.upper() != null) {
            SqlExpr over = SqlExpr.Call.of(SqlFn.GREATER, size, new SqlExpr.IntLit(bounds.upper()));
            outside = outside == null ? over : SqlExpr.Call.of(SqlFn.OR, outside, over);
        }
        return outside == null ? values : Scalars.guarded(outside, notOfSize(bounds, size), values);
    }

    private static SqlExpr.RaiseText notOfSize(com.legend.compiler.element.type.Multiplicity.Bounded bounds, SqlExpr size) {
        return new SqlExpr.RaiseText(com.legend.sql.RaiseKind.SIZE_NOT_MULTIPLICITY,
                List.of(new SqlExpr.StringLit(bounds.text()), size));
    }

    static boolean isDate(com.legend.compiler.element.type.Type type) {
        return type == com.legend.compiler.element.type.Type.Primitive.DATE
                || type == com.legend.compiler.element.type.Type.Primitive.DATE_TIME;
    }

    /** The date-time {@code text}, a JSON document's, spells; of a list of them, each's. */
    static SqlExpr jsonDates(SqlExpr text, boolean many) {
        return !many ? SqlExpr.Call.of(SqlFn.JSON_DATE_TIME, text)
                : map(text, new SqlExpr.Lambda(List.of("_date"), SqlExpr.Call.of(SqlFn.JSON_DATE_TIME,
                        SqlExpr.Column.param("_date", text))), false, false, true, false);
    }

    /** The values {@code json} holds for a list declared {@code listed}, each read as {@code type}. */
    private static SqlExpr listOf(com.legend.compiler.spec.typed.TypedSpec document,
            com.legend.compiler.element.type.ExprType listed, SqlExpr json, com.legend.compiler.element.type.Type type) {
        // an array is asked for its elements only where it is one, so a cast says enough
        SqlExpr elements = com.legend.compiler.element.type.PlatformTypes.isVariant(type)
                ? new SqlExpr.Cast(json, new SqlType.Array(SqlType.Scalar.JSON), SqlExpr.Reason.USER)
                : CastPolicy.lower(new com.legend.compiler.spec.typed.TypedCast(document, type,
                new com.legend.compiler.element.type.ExprType(type,
                        com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_MANY),
                com.legend.builtin.Pure.AT_VARIANT_CONVERT_TO_MANY.get(0)), json, true);
        SqlExpr alone = new SqlExpr.CompactList(PureSql.asList(CastPolicy.lower(
                new com.legend.compiler.spec.typed.TypedCast(document, type,
                        new com.legend.compiler.element.type.ExprType(type,
                                com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE),
                        com.legend.compiler.spec.typed.TypedCast.PURE_CAST), json, false), false));
        SqlExpr values = new SqlExpr.Case(List.of(new SqlExpr.Case.When(Scalars.isOfKind(json,
                com.legend.sql.JsonKind.ARRAY), withoutNull(elements, listed.type()))), alone, SqlExpr.Reason.USER);
        return inBounds(values, listed.multiplicity());
    }

    /** {@code values}, a document's values of {@code type}, raising where one is null: a Variant may hold a null. */
    private static SqlExpr withoutNull(SqlExpr values, com.legend.compiler.element.type.Type type) {
        return com.legend.compiler.element.type.PlatformTypes.isVariant(type) ? values
                : raisingNull(SqlExpr.Call.of(SqlFn.LESS, size(new SqlExpr.CompactList(values)), size(values)), type, values);
    }

    /** {@code value}, a document's value of {@code type}, raising where it is null. */
    static SqlExpr notNull(SqlExpr value, com.legend.compiler.element.type.Type type) {
        return raisingNull(SqlExpr.Call.of(SqlFn.IS_NULL, value), type, value);
    }

    private static SqlExpr raisingNull(SqlExpr isNull, com.legend.compiler.element.type.Type type, SqlExpr value) {
        return Scalars.guarded(isNull, new SqlExpr.RaiseText(com.legend.sql.RaiseKind.CAST_IMPOSSIBLE,
                List.of(new SqlExpr.StringLit("null"), new SqlExpr.StringLit(type.typeName()))), value);
    }

    /** {@code values}, raising where they are fewer or more than {@code declared} says. */
    static SqlExpr inBounds(SqlExpr values, com.legend.compiler.element.type.Multiplicity declared) {
        var bounds = declared.requireBounded("a list property's multiplicity");
        SqlExpr outside = bounds.lower() == 0 ? null
                : SqlExpr.Call.of(SqlFn.LESS, size(values), new SqlExpr.IntLit(bounds.lower()));
        if (bounds.upper() != null) {
            SqlExpr over = SqlExpr.Call.of(SqlFn.GREATER, size(values), new SqlExpr.IntLit(bounds.upper()));
            outside = outside == null ? over : SqlExpr.Call.of(SqlFn.OR, outside, over);
        }
        return outside == null ? values : Scalars.guarded(outside, new SqlExpr.RaiseText(
                com.legend.sql.RaiseKind.SIZE_NOT_MULTIPLICITY,
                List.of(new SqlExpr.StringLit(bounds.text()), size(values))), values);
    }

    private static SqlExpr size(SqlExpr list) {
        return SqlExpr.Call.of(SqlFn.LIST_LENGTH, list);
    }

    /** Whether {@code read}'s column holds one plain value, so that reading it again costs nothing. */
    private static boolean readAgain(SqlExpr.Column read) {
        return read.type() instanceof com.legend.sql.TypeFact.Typed t
                && (t.type() instanceof SqlType.Decimal
                        || t.type() instanceof SqlType.Scalar s && s != SqlType.Scalar.JSON);
    }

    /** {@code map} over one column's value: the function written over the column itself, with no list to hold it. */
    private static SqlExpr ofOneColumn(Lowerer lw, com.legend.compiler.spec.typed.TypedMap m, SqlExpr.Column read,
            boolean optional, com.legend.lowering.Resolvers.ColumnResolver columns) {
        String param = m.mapper().parameters().get(0);
        SqlExpr applied = lw.scalar(LambdaBinding.last(m.mapper()),
                (var, prop) -> param.equals(var) && prop == null ? read : columns.resolve(var, prop));
        return optional
                ? new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.IS_NULL, read),
                        new SqlExpr.NullLit())), applied, SqlExpr.Reason.CARRIER)
                : applied;
    }

    /** The list of {@code value} alone. */
    static SqlExpr single(SqlExpr value) {
        return new SqlExpr.ArrayLit(List.of(value));
    }

    static SqlExpr map(SqlExpr src, SqlExpr lam, boolean srcOne,
            boolean srcNullable, boolean resultOne, boolean collectionMapper) {
        boolean alreadyList = src instanceof SqlExpr.ArrayLit
                || src instanceof SqlExpr.NullLit;
        boolean srcOptional = srcOne && srcNullable && !alreadyList;
        SqlExpr listSrc = src;
        if (srcOne && !alreadyList) {
            SqlExpr singleton = single(src);
            listSrc = srcOptional && !resultOne
                    ? new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                            SqlExpr.Call.of(SqlFn.IS_NULL, src),
                            new SqlExpr.ArrayLit(List.of()))), singleton, SqlExpr.Reason.CARRIER)
                    : singleton;
        }
        // a mixed list (track L; the L1 audit, 2026-10-29): the transform ranges over its positions, the lambda's
        // parameter the element there (LambdaBinding.mapElemResolver)
        SqlExpr transformed = listSrc instanceof SqlExpr.TaggedList tl
                ? TaggedLists.map(tl, (SqlExpr.Lambda) lam)
                : SqlExpr.Call.of(SqlFn.LIST_TRANSFORM, listSrc, SqlExpr.Lambda.bind(lam, listSrc));
        if (srcOne && resultOne) {
            SqlExpr applied = SqlExpr.Call.of(SqlFn.LIST_GET, transformed,
                    new SqlExpr.IntLit(1));
            return srcOptional
                    ? new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                            SqlExpr.Call.of(SqlFn.IS_NULL, src),
                            new SqlExpr.NullLit())), applied, SqlExpr.Reason.CARRIER)
                    : applied;
        }
        return collectionMapper
                ? SqlExpr.Call.of(SqlFn.LIST_FLATTEN, transformed)
                : transformed;
    }

    /** The concatenate RULE registration (seam split from
     * {@link Scalars} — the encoding's owner; the relation overload is
     * the TypedConcatenate set-op and never reaches scalar lowering).
     * A MIXED concatenation rides the VARIANT carrier — T solved to
     * Any, and ALSO mixed CLASS kinds under an ancestor LUB (§4bZ-U,
     * probed 1.5.0: DuckDB FIELD-UNIONS unequal struct arrays —
     * {name:'x'} ++ {place:'y'} delivers STRUCT(name, place) rows with
     * NULL-fill, SMEARING class identity; pure keeps per-element kinds
     * — testConcatenateTypeInference types the result as the common
     * superclass). One value, one carrier, whichever spelling built it
     * — the hetero-literal arm's doctrine. */
    static void registerConcatenate(java.util.Map<com.legend.model.FunctionId, Scalars.Rule> rules) {
        for (com.legend.model.FunctionId f : com.legend.model.FunctionId.all(com.legend.builtin.Pure.AT_COLLECTION_CONCATENATE, com.legend.builtin.Pure.AT_RELATION_CONCATENATE)) {
            rules.put(f, (n, args) -> {
                // scalar-encoded sides wrap null-guarded (concatSide)
                List<SqlExpr> args2 = new java.util.ArrayList<>(args.size());
                for (int i = 0; i < args.size(); i++) {
                    args2.add(concatSide(
                            Scalars.isToOne(n.args().get(i)), args.get(i)));
                }
                args = args2;
                boolean mixedStructs = args.size() == 2
                        && args.get(0).type()
                                instanceof com.legend.sql.TypeFact.Typed t0
                        && t0.type() instanceof SqlType.Array a0
                        && a0.element() instanceof SqlType.Struct s0
                        && args.get(1).type()
                                instanceof com.legend.sql.TypeFact.Typed t1
                        && t1.type() instanceof SqlType.Array a1
                        && a1.element() instanceof SqlType.Struct s1
                        && !s0.equals(s1);
                if (!PlatformTypes.isAny(n.info().type()) && !mixedStructs) {
                    return new SqlExpr.Call(SqlFn.LIST_CONCAT, args);
                }
                List<SqlExpr> wrapped = new java.util.ArrayList<>(args.size());
                for (int i = 0; i < args.size(); i++) {
                    if (PlatformTypes.isAny(n.args().get(i).info().type())) {
                        wrapped.add(args.get(i));
                    } else {
                        wrapped.add(SqlExpr.Call.of(SqlFn.LIST_TRANSFORM, args.get(i),
                                new SqlExpr.Lambda(List.of("_cv"),
                                        SqlExpr.Call.of(SqlFn.TO_VARIANT,
                                                SqlExpr.Column.param("_cv",
                                                        args.get(i))))));
                    }
                }
                return new SqlExpr.Call(SqlFn.LIST_CONCAT, wrapped);
            });
        }
    }

    /** The zip RULE registration (seam split from {@link Scalars} at
     * the 3,500-line shape guard — the encoding's owner registers its
     * own rule, the ScalarStats.register idiom). Empty/NULL sides
     * conform to their pure element's array (§4bZ-U leg 2 — the
     * typedList door: the pair-struct chain then types through
     * LIST_GET/StructLit/LIST_TRANSFORM). zip's c1-literal sides box
     * (DEEP_AUDIT §3). */
    static void registerZip(java.util.Map<com.legend.model.FunctionId, Scalars.Rule> rules) {
        for (com.legend.model.FunctionId f : com.legend.builtin.Pure.AT_COLLECTION_ZIP) {
            rules.put(f, (n, args) -> zip(
                    PureSql.typedList(PureSql.asList(args.get(0),
                            !CollectionLanes.c1Literal(n.args().get(0))),
                            n.args().get(0).info().type()),
                    PureSql.typedList(PureSql.asList(args.get(1),
                            !CollectionLanes.c1Literal(n.args().get(1))),
                            n.args().get(1).info().type())));
        }
    }

    /** {@code zip(a, b)}: pairwise {first, second} structs up to the
     * SHORTER side — DuckDB's own positional {@code list_zip(a, b,
     * truncate)} (probed 1.5.0: a NULL or empty side zips to {@code []},
     * a scalar-subquery side is fine), re-spelled from its unnamed
     * struct into the Pair layout every Pair read expects. The former
     * {@code list_get(a, i)} spelling put the sides INSIDE the lambda,
     * which DuckDB rejects for a subquery side ("subqueries in lambda
     * expressions are not supported" — a collected relation). */
    static SqlExpr zip(SqlExpr a, SqlExpr b) {
        SqlExpr zipped = SqlExpr.Call.of(SqlFn.LIST_ZIP, a, b, new SqlExpr.BoolLit(true));
        SqlExpr.Column x = SqlExpr.Column.param("_zip_e", zipped);
        SqlExpr body = new SqlExpr.StructLit(List.of(
                new SqlExpr.StructLit.Field("first", new SqlExpr.StructGet(x, "1")),
                new SqlExpr.StructLit.Field("second", new SqlExpr.StructGet(x, "2"))));
        return SqlExpr.Call.of(SqlFn.LIST_TRANSFORM, zipped,
                new SqlExpr.Lambda(List.of("_zip_e"), body));
    }

    /** {@code slice(start, stop)}: 0-based exclusive-stop → 1-based
     * inclusive array_slice; NEGATIVE bounds clamp to the list head
     * (PCT — DuckDB reads a negative bound FROM THE END), and inverted
     * bounds RAISE real pure's message, in the database, where the slice
     * is {@code checked} (Pure's; legend-engine's {@code sliceAsTheDatabase}
     * inside a store query is the database's own slice). */
    static SqlExpr slice(SqlExpr src, SqlExpr start, SqlExpr stop, boolean checked) {
        SqlExpr lo = clamp0(start);
        SqlExpr hi = clamp0(stop);
        SqlExpr sliced = SqlExpr.Call.of(SqlFn.LIST_SLICE, src,
                onePlus(lo), hi);
        // the product's guard, or the database's own slice of inverted bounds for the function that writes no check
        // (the slice's function, the type-checker's choice; L4 of the one-edition program, 2026-12-02)
        if (!checked) {
            return sliced;
        }
        return new SqlExpr.Case(List.of(
                new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.GREATER, lo, hi),
                SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(
                        com.legend.sql.RaiseKind.SLICE_BOUNDS_INVERTED, List.of(lo, hi))))),
                sliced, SqlExpr.Reason.CARRIER);
    }

    /**
     * FIRST-OCCURRENCE dedup (real removeDuplicates semantics — its PCT
     * asserts order without sorting). LIST_DISTINCT is UNORDERED in DuckDB;
     * keep element x at 1-based index i iff its first position is i.
     */
    static SqlExpr orderedDedup(SqlExpr list) {
        // The list appears TWICE (once as the filter source, once inside
        // the position lambda). A SUBQUERY-carried list inside the
        // lambda is a DuckDB binder error ("subqueries in lambda
        // expressions are not supported" — sql-exec burn 2026-08-30,
        // value-lane distinct probe), so it hoists through a one-row
        // carrier and the lambda references the COLUMN.
        if (hasSubquery(list)
                && list.type() instanceof com.legend.sql.TypeFact.Typed t) {
            SqlExpr l = SqlExpr.Column.of("_ddc", "l", t.type(),
                    t.nullable(), com.legend.sql.OutputCol.Origin.DERIVED);
            com.legend.sql.SqlSelect carry = new com.legend.sql.SqlSelect(
                    List.of(new com.legend.sql.SqlSelect.Projection(list, "l",
                            new com.legend.sql.OutputCol("l", t.type(),
                                    t.nullable()))),
                    false, new com.legend.sql.SqlSource.Dual(), null,
                    List.of(), null, null, List.of(), null, null, List.of());
            return new SqlExpr.ScalarSubquery(new com.legend.sql.SqlSelect(
                    List.of(new com.legend.sql.SqlSelect.Projection(
                            EqForm.firstOfEach(l, null), "v",
                            new com.legend.sql.OutputCol("v", t.type(),
                                    t.nullable()))),
                    false, new com.legend.sql.SqlSource.Subselect(carry,
                            "_ddc", null),
                    null, List.of(), null, null, List.of(), null, null,
                    List.of()));
        }
        return EqForm.firstOfEach(list, null);
    }

    private static boolean hasSubquery(SqlExpr e) {
        if (e instanceof SqlExpr.ScalarSubquery
                || e instanceof SqlExpr.Exists) {
            return true;
        }
        for (SqlExpr c : e.children()) {
            if (hasSubquery(c)) {
                return true;
            }
        }
        return false;
    }

    /** A concatenate SIDE: scalar encodings (TO-ONE stamps, many-
     * stamped CASE optionals) wrap null-guarded — SQL NULL is pure's
     * EMPTY, so the side contributes [], never [NULL]. Many-stamped
     * lists pass; the STAMP decides ({@code toOne} = the caller's
     * Stamps.toOne read). Moved from Scalars (file-length guard). */
    static SqlExpr concatSide(boolean toOne, SqlExpr e) {
        boolean list = e.type() instanceof com.legend.sql.TypeFact.Typed held && held.type() instanceof SqlType.Array;
        if (e instanceof SqlExpr.NullLit
                || !(toOne || e instanceof SqlExpr.Case && !list)) {
            return e;
        }
        // (the empty side typed as the one-element side: Postgres spells no untyped empty list)
        SqlExpr one = single(e);
        return new SqlExpr.Case(
                List.of(new SqlExpr.Case.When(
                        SqlExpr.Call.of(SqlFn.IS_NULL, e),
                        new SqlExpr.ArrayLit(List.of(), one.type()))),
                one, SqlExpr.Reason.CARRIER);
    }

    /** A branch of an if whose other branch is a list: one value is the list of it, an absent one the empty list. What
     *  the SQL carries decides, not the stamp: a joined column is stamped many and is one value a row. */
    static SqlExpr branchAsList(TypedSpec branch, SqlExpr e) {
        boolean one = !(e instanceof SqlExpr.ArrayLit) && !Equalities.aList(e)
                && (Stamps.atMostOne(branch) || e.type() instanceof com.legend.sql.TypeFact.Typed);
        return one ? concatSide(true, e) : e;
    }

    /** Clamp a (possibly negative) index to zero — PCT's slice/drop/take edge semantics. */
    static SqlExpr clamp0(SqlExpr e) {
        return e instanceof SqlExpr.IntLit i
                ? new SqlExpr.IntLit(Math.max(0, i.value()))
                : SqlExpr.Call.of(SqlFn.GREATEST, e, new SqlExpr.IntLit(0));
    }

    /** 0-based → 1-based shift, constant-folded for literals. */
    static SqlExpr onePlus(SqlExpr e) {
        return e instanceof SqlExpr.IntLit i
                ? new SqlExpr.IntLit(i.value() + 1)
                : SqlExpr.Call.of(SqlFn.PLUS, e, new SqlExpr.IntLit(1));
    }
}
