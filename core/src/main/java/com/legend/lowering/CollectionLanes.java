// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.compiler.spec.typed.TypedAggColSpec;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.compiler.spec.typed.TypedAggColSpecArray;
import com.legend.compiler.spec.typed.TypedAggregate;
import com.legend.compiler.spec.typed.TypedAsOfJoin;
import com.legend.compiler.spec.typed.TypedCBoolean;
import com.legend.compiler.spec.typed.TypedCDate;
import com.legend.compiler.spec.typed.TypedCDecimal;
import com.legend.compiler.spec.typed.TypedCFloat;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCLatestDate;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCTime;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedColSpec;
import com.legend.compiler.spec.typed.TypedColSpecArray;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedCollectionRelation;
import com.legend.compiler.spec.typed.TypedConcatenate;
import com.legend.compiler.spec.typed.TypedCopyInstance;
import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedDrop;
import com.legend.compiler.spec.typed.TypedEnumValue;
import com.legend.compiler.spec.typed.TypedEval;
import com.legend.compiler.spec.typed.TypedExtend;
import com.legend.compiler.spec.typed.TypedExtendAgg;
import com.legend.compiler.spec.typed.TypedExtendWindow;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedFlatten;
import com.legend.compiler.spec.typed.TypedFold;
import com.legend.compiler.spec.typed.TypedFrom;
import com.legend.compiler.spec.typed.TypedFuncColSpec;
import com.legend.compiler.spec.typed.TypedFuncColSpecArray;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedGraphFetch;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedJoin;
import com.legend.compiler.spec.typed.TypedJoinSlot;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedLet;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedMatch;
import com.legend.compiler.spec.typed.TypedMatchRuntime;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedNewInstanceCast;
import com.legend.compiler.spec.typed.TypedOver;
import com.legend.compiler.spec.typed.TypedPackageableRef;
import com.legend.compiler.spec.typed.TypedPivot;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedRawSqlRelation;
import com.legend.compiler.spec.typed.TypedRename;
import com.legend.compiler.spec.typed.TypedSelect;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSerializeGraph;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSort;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSortInfo;
import com.legend.compiler.spec.typed.TypedSourceUrl;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.compiler.spec.typed.TypedTds;
import com.legend.compiler.spec.typed.TypedTypeRef;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.compiler.spec.typed.TypedWrite;

/**
 * The TYPED collection-lane decision (COMPILER_SHORTCUT_AUDIT §1a,
 * Blocker 2): {@code toOne}/{@code toOneMany} pick their checked lane
 * from the OPERAND'S TYPED PROVENANCE, never by sniffing the SQL they
 * just emitted.
 *
 * <p>VALUE lane (pure raising semantics — size != bound raises in the
 * database with pure's message): collections whose provenance is
 * expression-space — literals, natives over value collections,
 * if-branches, and lane-preserving transforms. ROW lane (the engine's
 * relational {@code processNoOp} flow, ADJUDICATED: SQL cannot tell a
 * NULL cell from an empty): anything rooted in a store/relation read.
 *
 * <p>THE SWITCH IS EXHAUSTIVE over the sealed hierarchy — the
 * DEEP_AUDIT_2026_08_21 caught the first draft's {@code default ->
 * false} whitelist missing {@code TypedLimit} (a working
 * {@code take(1)->toOne()} became a compile abort), the exact
 * blind-spot class the whitelist replaced. javac is now the arbiter: a
 * NEW node type refuses to compile until it is classified here.
 */
final class CollectionLanes {

    private CollectionLanes() {
    }

    /** Is this typed collection VALUE-lane (pure raising semantics)? */
    static boolean valueLane(TypedSpec spec) {
        return switch (spec) {
            // ---- literals & literal-ish leaves: VALUE ----
            case TypedCollection c -> c.elements().stream()
                    .allMatch(CollectionLanes::valueLane);
            case TypedCInteger ignored -> true;
            case TypedCFloat ignored -> true;
            case TypedCDecimal ignored -> true;
            case TypedCString ignored -> true;
            case TypedCBoolean ignored -> true;
            case TypedCDate ignored -> true;
            case TypedCTime ignored -> true;
            case TypedCLatestDate ignored -> true;
            case com.legend.compiler.spec.typed.TypedMissingCell ignored -> false;   // a row's
            case TypedEnumValue ignored -> true;
            case TypedNewInstance ignored -> true;
            case TypedCopyInstance ignored -> true;
            case TypedTypeRef ignored -> true;
            case TypedPackageableRef ignored -> true;
            // compile-time reflection carrier — folds before lowering
            case com.legend.compiler.spec.typed.TypedDeactivate ignored -> true;
            // ---- lane-preserving transforms: the SOURCE decides ----
            case TypedIf i -> valueLane(PureSql.thunkBody(i.thenBranch()))
                    && i.elseBranch()
                            .map(e -> valueLane(PureSql.thunkBody(e)))
                            .orElse(true);
            case TypedFrom f -> valueLane(f.source());
            case TypedFilter f -> valueLane(f.source());
            case TypedMap m -> valueLane(m.source());
            case TypedCast c -> valueLane(c.source());
            // a comparison across types (B3 step 5): refused before the lowering; its call's lane if it is met
            case com.legend.compiler.spec.typed.TypedCrossTypeComparison x -> valueLane(x.comparison());
            case com.legend.compiler.spec.typed.TypedRunTimeComparison x -> {
                // (one answered "never equal, its sides evaluated" is a Boolean value as its comparison is: its lane
                // the comparison's, its SQL Lowerer.scalarInner's -- the third review of 2026-11-27, M5: refused
                // here, [x::same(1->plus(1), 1.5), true] stopped answering)
                if (!x.neverEqual() && x.fixedByTheCall()) {
                    // (as Lowerer.scalarInner: one whose types its call fixes is answered there or not at all)
                    throw new IllegalStateException("a comparison kept for its call (" + x.operator() + (x.function()
                            == null ? "" : " in " + x.function()) + ") reached the lowering unanswered");
                }
                yield valueLane(x.comparison());
            }
            // meta::json navigation: the SOURCE decides; a result envelope is
            // one scalar string value
            case com.legend.compiler.spec.typed.TypedJsonAccess ja -> valueLane(ja.source());
            case com.legend.compiler.spec.typed.TypedJsonResult ignored -> true;
            // Pure's whole Result of an execute(...): one object, a value (piece 2(b), decision 2)
            case com.legend.compiler.spec.typed.TypedResultValue ignored -> true;
            case TypedSlice s -> valueLane(s.source());
            case TypedSort s -> valueLane(s.source());
            case TypedSortBy s -> valueLane(s.source());
            // census carrier: folded to instance literals BEFORE lowering
            // (BodyDriver); its result is a VALUE — defensive true
            case com.legend.compiler.spec.typed.TypedCsvCensus c -> true;
            case com.legend.compiler.spec.typed.TypedTestDataGen g -> true;
            // a planned statement's one cell (B2d.2): a scalar value
            case com.legend.compiler.spec.typed.TypedPlannedValue v -> true;
            case com.legend.compiler.spec.typed.TypedSubQuery q -> throw new IllegalStateException(
                    "resolver bug: a sub-query's reads were not put in their places");
            case TypedDistinct d -> valueLane(d.source());
            case TypedDrop d -> valueLane(d.source());
            // take()/limit() — the DEEP_AUDIT catch: the whitelist had
            // no arm and a working query aborted the compile
            case TypedLimit l -> valueLane(l.source());
            case TypedConcatenate c ->
                    valueLane(c.left()) && valueLane(c.right());
            // a native call is value-lane iff every MANY-stamped data
            // argument is (vacuously true for scalar-built collections:
            // range, split) AND every ZERO-PARAM thunk's body is —
            // if() arrives as a NATIVE with thunk lambdas (thunks ARE
            // value sources); parameterized lambdas (filter/map element
            // functions) stay excluded — their collection arg decides.
            case TypedNativeCall nc -> nc.args().stream().allMatch(a ->
                    a instanceof TypedLambda l
                            ? l.parameters().isEmpty()
                                    ? valueLane(l.body()
                                            .get(l.body().size() - 1))
                                    : true
                            : !a.info().multiplicity().isMany()
                                    || valueLane(a));
            // ---- store/relation-rooted reads and relation ops: ROW
            // (the engine's processNoOp flow) ----
            // (but what is read of an object that toOne() says is one: a value, as that object is)
            case TypedPropertyAccess p -> VariantShapes.readsOfOneAskedFor(p) && VariantShapes.variantCastBase(p) != null;
            case TypedVariable ignored -> false;
            case TypedGetAll ignored -> false;
            case TypedMilestonedAccess ignored -> false;
            case TypedNavigate ignored -> false;
            case TypedTableReference ignored -> false;
            case TypedRawSqlRelation ignored -> false;
            // a compatibility door's print is judged by the host judge from its operand's rows, never lowered: refused
            // by name, as Lowerer.scalar refuses it (the final audit of part A, 2026-11-30, finding 6)
            case com.legend.compiler.spec.typed.TypedPrinted printed -> throw new com.legend.error
                    .NotImplementedException("a side a compatibility door took a print off is judged by the host judge"
                    + " from its typed rows and is never lowered: it stands only as an assert's own side");
            // an assert a compatibility door handed its edge is judged at its verdict from its planned sides, never
            // lowered (the one-seam program's build 1): refused by name, as Lowerer.scalar refuses it
            case com.legend.compiler.spec.typed.TypedJudgedAtEdge judged -> throw new com.legend.error
                    .NotImplementedException("an assert a compatibility door handed its edge (" + judged.name()
                    + ") is judged at its verdict from its planned sides and is never lowered");
            // a mapping's refused property is refused where the query is resolved (StoreEscapees): one never reaches a
            // lowering, and one that did is refused here as there
            case com.legend.compiler.spec.typed.TypedRefusal refused -> throw refused.atUse();
            // a graph-fetch tree written as a value: refused where the query is resolved (StoreEscapees), and here
            // as there
            case com.legend.compiler.spec.typed.TypedGraphTreeValue tree -> throw tree.gap();
            case com.legend.compiler.spec.typed.TypedCatalogGrid ignored -> false;
            case com.legend.compiler.spec.typed.TypedFrameRef ignored -> false;
            case com.legend.compiler.spec.typed.TypedHeldTable ignored -> false;
            // a relation read over a reloaded slice's rows (B2d.2): its source's lane
            case com.legend.compiler.spec.typed.TypedTableSwap t -> valueLane(t.source());
            case TypedCollectionRelation ignored -> false;
            case TypedTds ignored -> false;
            case TypedProject ignored -> false;
            case TypedSelect ignored -> false;
            case com.legend.compiler.spec.typed.TypedRecurse ignored -> false;
            case TypedRename ignored -> false;
            case TypedExtend ignored -> false;
            case TypedExtendAgg ignored -> false;
            case TypedExtendWindow ignored -> false;
            case TypedGroupBy ignored -> false;
            case TypedAggregate ignored -> false;
            case TypedPivot ignored -> false;
            case TypedFlatten ignored -> false;
            case TypedJoin ignored -> false;
            case TypedJoinSlot ignored -> false;
            case com.legend.compiler.spec.typed.TypedViewRelation ignored -> false;
            case com.legend.compiler.spec.typed.TypedAccessPointRead read -> throw read.escaped();
            case com.legend.compiler.spec.typed.TypedDeployedRead ignored -> false;
            case TypedAsOfJoin ignored -> false;
            case TypedOver ignored -> false;
            case TypedWrite ignored -> false;
            case com.legend.compiler.spec.typed.TypedStoreWrite ignored -> false;
            case TypedGraphFetch ignored -> false;
            case TypedSerialize ignored -> false;
            case TypedSerializeGraph ignored -> false;
            case TypedNewInstanceCast ignored -> false;
            case TypedSourceUrl ignored -> false;
            // ---- opaque evaluation / binder machinery: conservative
            // ROW (the inliner reduces the common forms before the
            // rules run — probed: let/eval raise correctly) ----
            case TypedUserCall ignored -> false;
            case TypedEval ignored -> false;
            case TypedLet ignored -> false;
            case TypedLambda ignored -> false;
            case TypedMatch ignored -> false;
            case TypedMatchRuntime ignored -> false;
            case TypedFold ignored -> false;
            // spec-fragment carriers — never a collection operand
            case TypedColSpec ignored -> false;
            case TypedColSpecArray ignored -> false;
            case TypedSortInfo ignored -> false;
            case TypedFuncColSpec ignored -> false;
            case TypedFuncColSpecArray ignored -> false;
            case TypedAggColSpec ignored -> false;
            case TypedAggColSpecArray ignored -> false;
        };
    }

    /**
     * Whether the list {@code spec} can hold NO empty slot, by how it is written: a written list each of whose
     * elements is exactly one value; a document's own elements; a {@code map} over such a list whose function
     * answers exactly one value, or a list that holds none; a {@code filter}, an upcast, a sort, a deduplication, a
     * take, a drop, a slice, a tail or an init of such a list; such lists joined; one value that is always there. A
     * list's SQL value holds a NULL slot where an element was empty (a written {@code [0..1]} read, a {@code map}
     * whose function may answer nothing), which a Pure collection does not hold ({@link #compactIfValueLane}); a
     * list that can hold none is compared, and counted, as it is. False for anything else: its slots are dropped
     * before it is read.
     */
    static boolean holdsNoEmptySlot(TypedSpec spec) {
        return switch (spec) {
            case TypedCollection c -> c.elements().stream().allMatch(e -> exactlyOne(e)
                    && !(e instanceof TypedCollection));
            case com.legend.compiler.spec.typed.TypedMap m -> holdsNoEmptySlot(m.source())
                    && answersNoEmptySlot(m.mapper());
            case com.legend.compiler.spec.typed.TypedFilter f -> holdsNoEmptySlot(f.source());
            // (a cast keeps the slots of what it casts, but a document read as a value of another type: a JSON null
            // is then no value, and its place an empty one)
            case com.legend.compiler.spec.typed.TypedCast c -> !readsADocumentAsAValue(c)
                    && (aDocumentsElements(c) || holdsNoEmptySlot(c.source()));
            // (what keeps, reorders or joins the elements it is given adds no empty slot: left to the default they
            // were compacted over clean sources, a list filter each -- review 7 of step 6B's slice 3, on SQL size)
            case com.legend.compiler.spec.typed.TypedSort o -> holdsNoEmptySlot(o.source());
            case com.legend.compiler.spec.typed.TypedSortBy o -> holdsNoEmptySlot(o.source());
            case com.legend.compiler.spec.typed.TypedDistinct o -> holdsNoEmptySlot(o.source());
            case com.legend.compiler.spec.typed.TypedLimit o -> holdsNoEmptySlot(o.source());
            case com.legend.compiler.spec.typed.TypedDrop o -> holdsNoEmptySlot(o.source());
            case com.legend.compiler.spec.typed.TypedSlice o -> holdsNoEmptySlot(o.source());
            case com.legend.compiler.spec.typed.TypedConcatenate o -> holdsNoEmptySlot(o.left())
                    && holdsNoEmptySlot(o.right());
            // (a function of the lists it is given, beside a value that is always there)
            case TypedNativeCall call when KEEPS_SLOTS.contains(call.callee().id())
                    || ENDS.contains(call.callee().id()) ->
                    call.args().stream().allMatch(CollectionLanes::holdsNoEmptySlot);
            // (what a class reads of a JSON source holds none: VariantShapes.read drops them)
            case com.legend.compiler.spec.typed.TypedPropertyAccess p when VariantShapes.variantCastBase(p)
                    instanceof TypedCast document && document.pure() -> true;
            case TypedNativeCall call when com.legend.builtin.Pure.AT_LEGEND_LITE_VALUES_IN.contains(
                    call.callee().id()) -> true;
            case TypedIf i -> exactlyOne(spec) || holdsNoEmptySlot(PureSql.thunkBody(i.thenBranch()))
                    && i.elseBranch().map(e -> holdsNoEmptySlot(PureSql.thunkBody(e))).orElse(true);
            // (one value that is always there, compared as the list of it, holds no empty slot either)
            default -> exactlyOne(spec);
        };
    }

    /** Whether {@code elements} reads one document as its own elements, each a Variant ({@code toMany(@Variant)}, a
     *  Variant read as many): a JSON null among them is an element, a value as any other, and no empty slot. */
    private static boolean aDocumentsElements(TypedCast elements) {
        return com.legend.compiler.element.type.PlatformTypes.isVariant(elements.info().type())
                && com.legend.compiler.element.type.PlatformTypes.isVariant(elements.source().info().type())
                && elements.info().multiplicity().requireBounded("lowering").isMany()
                && !elements.source().info().multiplicity().requireBounded("lowering").isMany();
    }

    /** Whether {@code cast} reads a Variant as a value of another type ({@code toMany(@Integer)}). */
    private static boolean readsADocumentAsAValue(TypedCast cast) {
        return com.legend.compiler.element.type.PlatformTypes.isVariant(cast.source().info().type())
                && !com.legend.compiler.element.type.PlatformTypes.isVariant(cast.info().type());
    }

    /** Whether a {@code map} with {@code mapper} adds no empty slot: its function answers exactly one value for an
     *  element, or a list that holds none (the lists it answers are read as one, their elements and nothing
     *  between them). */
    private static boolean answersNoEmptySlot(TypedLambda mapper) {
        TypedSpec answer = mapper.body().get(mapper.body().size() - 1);
        return exactlyOne(mapper.functionType().result().multiplicity())
                || answer.info().multiplicity().requireBounded("lowering").isMany() && holdsNoEmptySlot(answer);
    }

    private static boolean exactlyOne(TypedSpec e) {
        return exactlyOne(e.info().multiplicity());
    }

    private static boolean exactlyOne(com.legend.compiler.element.type.Multiplicity m) {
        return m instanceof com.legend.compiler.element.type.Multiplicity.Bounded b && b.lower() == 1
                && Integer.valueOf(1).equals(b.upper());
    }

    /**
     * Whether the query's TEXT shows that {@code list} is built with empty slots (step 6B, slice 5): a map whose
     * function may answer nothing for an element (its result declared at most one, possibly none) over a list in
     * the value lane; a filter over ONE optional value, which is read as the list of it and keeps the slot where the
     * value is none -- each read through a filter and a cast, which keep the slots they are given. The POSITIVE
     * test, for a reader that must not write a filter over a list it only suspects ({@link #holdsNoEmptySlot} is
     * the cautious one, for a comparison of two list values): what applies a function to each element
     * ({@code ListEncodings.lowerMap}) and what counts a list that is no comparison's side
     * ({@code Lowerer.withoutEmptySlots}); compacting on suspicion there added a filter to statements that never
     * held a slot (the slice's two rounds on the SQL size pin).
     */
    static boolean buildsEmptySlots(TypedSpec list) {
        return switch (list) {
            case com.legend.compiler.spec.typed.TypedFilter f -> optionalOne(f.source()) || buildsEmptySlots(f.source());
            case com.legend.compiler.spec.typed.TypedCast c -> buildsEmptySlots(c.source());
            case com.legend.compiler.spec.typed.TypedMap inner -> {
                java.util.List<TypedSpec> body = inner.mapper().body();
                TypedSpec answer = body.get(body.size() - 1);
                // (a function that answers a list leaves the slots of each list it answers)
                yield answer.info().multiplicity().requireBounded("lowering").isMany() ? buildsEmptySlots(answer)
                        : inner.source().info().multiplicity().requireBounded("lowering").isMany()
                        && body.get(body.size() - 1).info().multiplicity()
                                instanceof com.legend.compiler.element.type.Multiplicity.Bounded b
                        && b.lower() == 0 && b.upper() != null && b.upper() <= 1 && valueLane(inner);
            }
            // what orders, joins or thins the elements it is given keeps their slots
            case com.legend.compiler.spec.typed.TypedNativeCall call when KEEPS_SLOTS.contains(call.callee().id()) ->
                    call.args().stream().anyMatch(CollectionLanes::buildsEmptySlots);
            case com.legend.compiler.spec.typed.TypedSortBy sorted -> buildsEmptySlots(sorted.source());
            case com.legend.compiler.spec.typed.TypedConcatenate both -> buildsEmptySlots(both.left())
                    || buildsEmptySlots(both.right());
            default -> false;
        };
    }

    private static final java.util.Set<com.legend.model.FunctionId> KEEPS_SLOTS =
            java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(com.legend.model.FunctionId.all(
                    com.legend.builtin.Pure.AT_COLLECTION_SORT, com.legend.builtin.Pure.AT_COLLECTION_REVERSE,
                    com.legend.builtin.Pure.AT_COLLECTION_CONCATENATE, com.legend.builtin.Pure.AT_COLLECTION_ADD,
                    com.legend.builtin.Pure.AT_COLLECTION_SORT_BY, com.legend.builtin.Pure.AT_COLLECTION_SORT_BY_REVERSED,
                    com.legend.builtin.Pure.AT_COLLECTION_DISTINCT, com.legend.builtin.Pure.AT_COLLECTION_REMOVE_DUPLICATES,
                    com.legend.builtin.Pure.AT_COLLECTION_REMOVE_DUPLICATES_BY)));

    /** What reads a list from one of its ends: the elements it is given, but one. */
    private static final java.util.Set<com.legend.model.FunctionId> ENDS =
            java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(com.legend.model.FunctionId.all(
                    com.legend.builtin.Pure.AT_COLLECTION_TAIL, com.legend.builtin.Pure.AT_COLLECTION_INIT)));

    /** {@code lowered}, the list {@code list} lowers to, with its empty slots dropped where the query's text shows it is
     *  built with some ({@link #buildsEmptySlots}), and from a list read out of a JSON document unless it can hold none
     *  ({@link #holdsNoEmptySlot}): what every reader of a list by position, or of its emptiness, reads. A mixed list
     *  keeps its own size: its positions are its elements. */
    static com.legend.sql.SqlExpr withoutEmptySlots(TypedSpec list, com.legend.sql.SqlExpr lowered) {
        return Equalities.aList(lowered) && !(lowered instanceof com.legend.sql.SqlExpr.TaggedList
                || lowered instanceof com.legend.sql.SqlExpr.CompactList)
                && (buildsEmptySlots(list) || documentsWithSlots(list))
                ? new com.legend.sql.SqlExpr.CompactList(lowered) : lowered;
    }

    /** Whether {@code list}, read out of a JSON document, may hold an empty slot: it does unless it is known to hold
     *  none, so a list written in a way this does not know costs a filter, never an element that is not there. */
    private static boolean documentsWithSlots(TypedSpec list) {
        return VariantShapes.listOfADocument(list) && !holdsNoEmptySlot(list);
    }

    /** Whether {@code spec} is declared to hold at most one value and possibly none (through an upcast). */
    private static boolean optionalOne(TypedSpec spec) {
        return spec.info().multiplicity() instanceof com.legend.compiler.element.type.Multiplicity.Bounded b
                && b.lower() == 0 && b.upper() != null && b.upper() <= 1;
    }

    /** {@code lowered}, the list value {@code spec} lowers to, with its empty slots dropped unless it can hold none
     *  ({@link #holdsNoEmptySlot}): what a comparison of two list VALUES, and a test of a list's emptiness, read
     *  (review 6 of step 6B's slice 3: read raw, {@code [1, 2]->map(x | if($x == 1, |1, |[])) == [1]} was false on a
     *  database that compares lists, where the statement it replaced compared rows with the empty ones dropped). */
    static com.legend.sql.SqlExpr compacted(TypedSpec spec, com.legend.sql.SqlExpr lowered) {
        return lowered instanceof com.legend.sql.SqlExpr.CompactList || holdsNoEmptySlot(spec) ? lowered
                : new com.legend.sql.SqlExpr.CompactList(lowered);
    }

    /** Whether {@code element} of a written list is {@code if(condition, |x, |[])}: what a filter of the list leaves of an
     *  element whose condition the database decides. A list with a row's cell in it keeps its empty slots, an empty cell
     *  being data; the slot of a condition that does not hold is no cell, and a filtered list holds what was kept alone. */
    static boolean underACondition(TypedSpec element) {
        return element instanceof TypedIf i && i.elseBranch().map(PureSql::thunkBody).filter(none -> none instanceof
                com.legend.compiler.spec.typed.TypedCollection c && c.elements().isEmpty()).isPresent();
    }

    /** The §5 rule at a VALUE-LANE consumer: positional/counting reads
     * (size/at/indexOf — the ops SQL does not null-skip) consume the
     * COMPACTED carrier, because pure collections hold no empties and a
     * literal of {@code [0..1]} reads carries NULL slots for the empty
     * ones. Identity on definite lists; engine-TEXT renders the wrapper
     * verbatim (no golden movement). Row-lane operands ride through —
     * their carriers compact at the collect (Blocker 1). */
    static com.legend.sql.SqlExpr compactIfValueLane(TypedSpec typedOp,
            com.legend.sql.SqlExpr arg) {
        // (a list compacted where it was built is compacted: a second filter over it is SQL for nothing)
        return (valueLane(typedOp) && !scalarCarriedIf(typedOp) || documentsWithSlots(typedOp))
                && !(arg instanceof com.legend.sql.SqlExpr.CompactList) && !readAsItIs(typedOp)
                ? new com.legend.sql.SqlExpr.CompactList(arg)
                : arg;
    }

    /** Whether {@code list} is a list of Variants that holds no empty slot: read as it is, where any other list
     *  keeps the filter (a database whose lists are JSON holds an empty slot as a JSON null, and the filter would
     *  drop a null among a document's elements with it). */
    private static boolean readAsItIs(TypedSpec list) {
        return com.legend.compiler.element.type.PlatformTypes.isVariant(list.info().type()) && holdsNoEmptySlot(list);
    }

    /** A C1-COLLAPSED LITERAL operand ({@code [7]} — a to-one-stamped
     * collection literal lowered as its bare element, DEEP_AUDIT §3):
     * the ONE population that must re-box before a list-consuming
     * emission. A to-one PROPERTY READ must NOT box — the corpus pins
     * its null-guarded scalar arms (testContainsEscapePercentage:
     * {@code comments->contains('%')} over String[0..1] is
     * {@code IS NOT NULL AND strpos(...)}, never list_contains). */
    static boolean c1Literal(TypedSpec t) {
        return t instanceof TypedCollection
                && t.info().multiplicity() instanceof
                        com.legend.compiler.element.type.Multiplicity.Bounded b
                && b.upper() != null && b.upper() <= 1;
    }

    /** An if whose branch thunks are ALL to-one-stamped lowers on the
     * SCALAR carrier (MixedEncoding.lubCase — a bare CASE), a loose
     * {@code [*]} outer stamp notwithstanding: there is no list to
     * count, and the engine compiles exactly this {@code toOne} as the
     * unguarded CASE (corpus witness: the milestoned qualified property
     * {@code if(...->isEmpty(), |'empty', |...)->toOne()} in
     * testIsolationOfMilestoningFiltersReferencedInAllPartsOfIfStmt).
     * The guard rules FLOW these — identity over a scalar value. Typed
     * facts only; never the emitted SQL. */
    static boolean scalarCarriedIf(TypedSpec spec) {
        java.util.List<TypedSpec> branches = switch (spec) {
            case TypedIf i -> i.elseBranch()
                    .map(e -> java.util.List.of(
                            PureSql.thunkBody(i.thenBranch()),
                            PureSql.thunkBody(e)))
                    .orElseGet(() -> java.util.List.of(
                            PureSql.thunkBody(i.thenBranch())));
            case TypedNativeCall nc when nc.callee().qualifiedName()
                    .equals("meta::pure::functions::lang::if") ->
                    nc.args().stream()
                            .filter(a -> a instanceof TypedLambda)
                            .map(PureSql::thunkBody)
                            .toList();
            default -> null;
        };
        return branches != null && !branches.isEmpty()
                && branches.stream().allMatch(b ->
                        b.info().multiplicity() instanceof
                                com.legend.compiler.element.type
                                        .Multiplicity.Bounded bb
                        && bb.upper() != null && bb.upper() <= 1);
    }

    /** Whether {@code spec} is a {@code defaultIfEmpty} of at most one value with one default: one value, a bare
     *  COALESCE, which its stamp of one or more does not say. */
    static boolean oneOrItsDefault(TypedSpec spec) {
        return spec instanceof TypedNativeCall c
                && com.legend.builtin.Pure.AT_COLLECTION_DEFAULT_IF_EMPTY.contains(c.callee().id())
                && c.args().stream().noneMatch(a -> a.info().multiplicity().isMany());
    }

    /** NULL-cell membership: the list has at least one NULL element
     * (list_contains(NULL) is never true under three-valued equality —
     * both the ^TDSNull() needle and its wire sentinel route here). */
    static com.legend.sql.SqlExpr nullMembership(com.legend.sql.SqlExpr list) {
        return new com.legend.sql.SqlExpr.Call(com.legend.sql.SqlFn.GREATER,
                java.util.List.of(
                com.legend.sql.SqlExpr.Call.of(com.legend.sql.SqlFn.LIST_LENGTH,
                        com.legend.sql.SqlExpr.Call.of(
                                com.legend.sql.SqlFn.LIST_FILTER, list,
                                new com.legend.sql.SqlExpr.Lambda(
                                        java.util.List.of("_nv"),
                                        com.legend.sql.SqlExpr.Call.of(
                                                com.legend.sql.SqlFn.IS_NULL,
                                                com.legend.sql.SqlExpr.Column
                                                        .param("_nv", list))))),
                new com.legend.sql.SqlExpr.IntLit(0)));
    }

    /** The collection {@code add(set, value)} / {@code add(set, index,
     * value)} overloads only — {@code date::add(date, Duration)} is
     * DateShifts' (adjust over the Duration value's fields). */
    static java.util.List<com.legend.model.FunctionId> collectionAddKeys() {
        return com.legend.builtin.Pure.AT_COLLECTION_ADD;
    }

    /** firstNotNull(set) — pureToSQLQuery.pure: {@code $set->filter(v |
     * $v != TDSNull)->first()}. A LITERAL collection unrolls to a coalesce
     * over its elements (the literal-flattening doctrine; portable — no
     * list encoding); a computed collection filters the list carrier. The
     * null CELL is by lane: SQL NULL on the plain lane; on the variant lane
     * (an Any-typed / mixed collection) TDSNull is the json null slot
     * (MixedEncoding — TDSNull is DATA). A to-one value is itself. */
    static void registerFirstNotNull(java.util.Map<com.legend.model.FunctionId, Scalars.Rule> rules) {
        for (com.legend.model.FunctionId f : com.legend.builtin.Pure.AT_TDS_EXTENSIONS_FIRST_NOT_NULL) {
            rules.put(f, (n, args) -> {
                if (Scalars.isToOne(n.args().get(0))) {
                    return args.get(0);
                }
                com.legend.compiler.element.type.Type elems = n.args().get(0).info().type();
                boolean variant = com.legend.compiler.element.type.PlatformTypes.isAny(elems)
                        || com.legend.compiler.element.type.PlatformTypes.isVariant(elems);
                SqlExpr coll = args.get(0) instanceof SqlExpr.CompactList cl ? cl.list() : args.get(0);
                if (coll instanceof SqlExpr.ArrayLit al) {
                    // a LITERAL collection: a ^TDSNull() element is known at
                    // compile time and drops (the static fold the spec body's
                    // filter takes over a literal); a computed element on the
                    // variant lane may hold the json null slot at run time
                    java.util.List<TypedSpec> typedEls = n.args().get(0) instanceof TypedCollection tc
                            && tc.elements().size() == al.elements().size()
                            ? tc.elements() : null;
                    java.util.List<SqlExpr> slots = new java.util.ArrayList<>();
                    for (int i = 0; i < al.elements().size(); i++) {
                        TypedSpec te = typedEls == null ? null : typedEls.get(i);
                        if (te instanceof TypedNewInstance ni && com.legend.compiler.element.type
                                .PlatformTypes.TDS_NULL_FQN.equals(ni.classFqn())) {
                            continue;
                        }
                        boolean literal = te instanceof TypedCInteger || te instanceof TypedCFloat
                                || te instanceof TypedCDecimal || te instanceof TypedCString
                                || te instanceof TypedCBoolean || te instanceof TypedCDate;
                        SqlExpr el = al.elements().get(i);
                        slots.add(variant && !literal ? nullifyJsonNull(el) : el);
                    }
                    return slots.isEmpty() ? new SqlExpr.NullLit()
                            : slots.size() == 1 ? slots.get(0)
                            : new SqlExpr.Call(SqlFn.COALESCE, slots);
                }
                SqlExpr x = SqlExpr.Column.param("x", coll);
                SqlExpr notNull = variant
                        ? new SqlExpr.Call(SqlFn.AND, java.util.List.of(
                                new SqlExpr.Call(SqlFn.IS_NOT_NULL, java.util.List.of(x)),
                                new SqlExpr.Call(SqlFn.NOT_EQUAL, java.util.List.of(
                                        SqlExpr.Call.of(SqlFn.JSON_TYPE, x),
                                        new SqlExpr.JsonKindLit(com.legend.sql.JsonKind.NULL)))))
                        : new SqlExpr.Call(SqlFn.IS_NOT_NULL, java.util.List.of(x));
                // a computed collection IS find(set, v | v != TDSNull): the
                // find rule owns the carrier emission (no new list site)
                return java.util.Objects.requireNonNull(rules.get(
                        com.legend.builtin.Pure.AT_COLLECTION_FIND.get(0)))
                        .apply(n, java.util.List.of(coll,
                                new SqlExpr.Lambda(java.util.List.of("x"), notNull)));
            });
        }
    }

    /** A variant-lane element whose value is the json null slot reads as
     * SQL NULL (the coalesce sees the cell as empty). */
    static SqlExpr nullifyJsonNull(SqlExpr el) {
        return new SqlExpr.Case(java.util.List.of(new SqlExpr.Case.When(
                new SqlExpr.Call(SqlFn.EQUAL, java.util.List.of(
                        SqlExpr.Call.of(SqlFn.JSON_TYPE, el), new SqlExpr.JsonKindLit(com.legend.sql.JsonKind.NULL))),
                new SqlExpr.NullLit())), el, SqlExpr.Reason.CARRIER);
    }

    /** uniqueValueOnly over a group (collectionExtension.pure): the
     * single distinct value, else empty — CASE WHEN COUNT(DISTINCT x)
     * = 1 THEN MAX(x) END (max of one value IS the value); the 2-arg
     * form's DEFAULT rides as the CASE else. (Moved from {@link Lowerer}
     * at the shape limit.) */
    static SqlExpr uniqueValueOnlyAgg(java.util.List<SqlExpr> extra, SqlExpr value) {
        SqlExpr uvDefault = extra.isEmpty() ? new SqlExpr.NullLit() : extra.get(0);
        if (extra.size() > 1) {
            throw new IllegalStateException("uniqueValueOnly aggregate with "
                    + extra.size() + " extra arguments");
        }
        return new SqlExpr.Case(java.util.List.of(new SqlExpr.Case.When(
                SqlExpr.Call.of(SqlFn.EQUAL,
                        new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.COUNT,
                                java.util.List.of(value), true, java.util.List.of()),
                        new SqlExpr.IntLit(1)),
                new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.MAX,
                        java.util.List.of(value), false, java.util.List.of()))),
                uvDefault, SqlExpr.Reason.CARRIER);
    }
}
