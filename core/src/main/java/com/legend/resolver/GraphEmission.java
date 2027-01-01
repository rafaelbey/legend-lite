// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;
import com.legend.builtin.Pure;
import com.legend.model.AsorRef;

import com.legend.compiler.element.HeldConstraint;
import com.legend.compiler.element.MilestoningStrategy;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.ConstraintReads;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedGraphTree;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedNewInstanceCast;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSerializeGraph;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.CatalogFeature;
import com.legend.error.MappingResolutionException;
import com.legend.error.NotImplementedException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.IntSupplier;
import java.util.function.UnaryOperator;
/**
 * GRAPH-terminal emission (plan H4a SNAPSHOT): the serialize envelope —
 * leaves substituted over the row, class-typed children as correlated
 * per-hop nodes (the EXISTS material shape), to-many children
 * array-wrapped; the implicit envelope enumerates the class's scalar
 * bindings plus the GENERATED temporal-context dates.
 */
final class GraphEmission {

    private final ModelContext ctx;
    private final ClassSources sources;
    private final AssociationJoins assocMaterial;
    private final TemporalFrame temporal;
    /** Mapping dispatch (context, classFqn) -> mappingFqn — the
     * resolver's runtime-aware routing. */
    private final BiFunction<StoreResolver.Context,
            String, String> dispatch;
    /** Fresh child row-var mint (shares the resolver's counter). */
    private final IntSupplier freshVar;
    /** The object this emitter builds, where the fetch checks it or an object below it; the lowering hoists a child's
     *  defects with the property's path node. */
    private final @com.legend.base.Nullable CheckedObject checked;

    // (keyText, a key's arguments in the plan style's text, D1.2: deleted 2026-12-03, census C06 of the one-edition
    // program -- a key with arguments is the property call as Pure writes it, callKey, on every door; legend-engine's
    // door re-spells it, edge.Presenter#engineKeys)

    GraphEmission(ModelContext ctx, ClassSources sources,
            AssociationJoins assocMaterial, TemporalFrame temporal,
            BiFunction<StoreResolver.Context, String,
                    String> dispatch,
            IntSupplier freshVar) {
        this(ctx, sources, assocMaterial, temporal, dispatch, freshVar, null);
    }

    GraphEmission(ModelContext ctx, ClassSources sources,
            AssociationJoins assocMaterial, TemporalFrame temporal,
            BiFunction<StoreResolver.Context, String,
                    String> dispatch,
            IntSupplier freshVar, @com.legend.base.Nullable CheckedObject checked) {
        this.ctx = ctx;
        this.sources = sources;
        this.assocMaterial = assocMaterial;
        this.temporal = temporal;
        this.dispatch = dispatch;
        this.freshVar = freshVar;
        this.checked = checked;
    }

    /** How a node's objects are written where the resolver wrote their tree: the class they are written as, null for
     *  their rows' own, and the rules that check them, null for none. */
    record Written(@com.legend.base.Nullable String classFqn,
            @com.legend.base.Nullable List<TypedGraphTree.Rule> rules) {
        static @com.legend.base.Nullable Written of(TypedGraphTree node) {
            return node.valueClass() == null && node.rules() == null ? null
                    : new Written(node.valueClass(), node.rules());
        }
    }

    /**
     * The implicit-serialize tree for a BARE class root: one leaf per
     * SCALAR binding, declaration order — class-typed bindings (embedded
     * ctors, navigation slots) are graph CHILDREN territory and stay out
     * of the bare-root envelope (plan §E10).
     */
    List<TypedGraphTree> synthesizeScalarTree(ClassSource cs) {
        List<TypedGraphTree> tree = new ArrayList<>();
        // the engine's instance select projects the set's OWN property
        // mappings (batch 68): a property the implicit same-extent
        // inheritance pre-pass merged from an ancestor's set is served on
        // ACCESS through that binding, never fetched with the instance
        // (StockProduct over milestoningmap: id, name, type — not the
        // Product set's stockProductName / classificationType joins)
        java.util.Set<String> own = sources.ownPropertiesOf(
                cs.mappingFqn(), cs.classFqn(), cs.setId());
        for (Map.Entry<String, TypedSpec> e : cs.bindings().entrySet()) {
            // subtype-dispatch pseudo-bindings are CAST machinery, not
            // properties of the class — the implicit envelope never
            // serializes them (they broke testAllForB when the #71
            // same-source synthesis joined the binding table)
            if (com.legend.model.ClassMapping.isSubTypeColumn(e.getKey())
                    || com.legend.model.ClassMapping.isPrimaryKeyBinding(e.getKey())) {
                continue;   // ...and so are the D3 key pseudo-bindings
            }
            if (!own.isEmpty() && !own.contains(e.getKey())) {
                continue;   // implicitly inherited: on demand, not eager
            }
            if (ClassSource.UNION_SET_ID.equals(cs.setId()) && ctx.findProperty(cs.classFqn(), e.getKey()).isEmpty()) {
                continue;   // a name of the sets' own
            }
            TypedSpec inner = e.getValue();
            if (inner instanceof TypedNativeCall c
                    && c.args().size() == 1
                    && com.legend.builtin.Pure.isToOneCall(c.callee().qualifiedName())) {
                inner = c.args().get(0);
            }
            if (inner instanceof TypedNewInstance
                    || Type.asClassType(inner.info().type())
                            instanceof Type.ClassType) {
                continue;
            }
            tree.add(new TypedGraphTree(e.getKey(), List.of()));
        }
        // GENERATED temporal-context properties ride the implicit envelope
        // (engine: temporal instances serialize their dates; sweeps read
        // each version row's own validity-start)
        MilestoningStrategy strat = temporal.temporalStrategy(cs.classFqn());
        if (strat != null) {
            // engine getTemporalDateAlias: a %latest date on a relation
            // that CANNOT support the strategy contributes NO alias — the
            // generated column simply does not exist (ledger cluster 13;
            // decided per axis — a bitemporal class over a business-only
            // table keeps k_businessDate, drops k_processingDate). A
            // CONCRETE date still projects (audit 14's ungate stands).
            Map<String, String> mcols = temporal.milestoneColumnsOf(
                    cs.pipeline(), cs.classFqn());
            if (strat != MilestoningStrategy.PROCESSING
                    && !cs.bindings().containsKey("businessDate")
                    && !(temporal.root().business()
                                instanceof com.legend.compiler.spec.typed
                                        .TypedCLatestDate
                            && mcols.get(TemporalFrame.GEN_BUSINESS_DATE)
                                    == null)) {
                tree.add(new TypedGraphTree("businessDate", List.of()));
            }
            if (strat != MilestoningStrategy.BUSINESS
                    && !cs.bindings().containsKey("processingDate")
                    && !(temporal.root().processing()
                                instanceof com.legend.compiler.spec.typed
                                        .TypedCLatestDate
                            && mcols.get(TemporalFrame.GEN_PROCESSING_DATE)
                                    == null)) {
                tree.add(new TypedGraphTree("processingDate", List.of()));
            }
        }
        return tree;
    }

    /** The generated date's VALUE for an envelope leaf: the fetch context
     * date when one exists (point fetch), else the row's own
     * validity-start milestone column (version sweep); {@code null} when
     * the property is not a generated date here. */
    @com.legend.base.Nullable TypedSpec generatedDateLeaf(ClassSource cs, String prop,
            Type.RelationType rowType,
            String rowVar) {
        if ((!prop.equals("businessDate") && !prop.equals("processingDate"))
                || temporal.temporalStrategy(cs.classFqn()) == null) {
            return null;
        }
        // the point-fetch CONSTANT needs no milestone columns — a temporal
        // class on a capability-tolerance (non-milestoned) table still has
        // a well-defined context date (audit 14 B-F8: the column check
        // walled it needlessly)
        TypedSpec ctxDate = prop.equals("businessDate")
                ? temporal.root().business() : temporal.root().processing();
        if (ctxDate != null) {
            return ctxDate;
        }
        Map<String, String> mc = temporal.milestoneColumnsOf(cs.pipeline(), cs.classFqn());
        if (mc.isEmpty()) {
            return null;
        }
        String col = mc.get(prop.equals("processingDate")
                ? TemporalFrame.GEN_PROCESSING_DATE
                : TemporalFrame.GEN_BUSINESS_DATE);
        if (col == null) {
            return null;
        }
        if (col.equals(com.legend.compiler.spec.DatedReads.NO_TIME)) {
            throw com.legend.compiler.spec.DatedReads.noTimesOfItsOwn(cs.classFqn(), prop);
        }
        var colDef = rowType.columns().stream()
                .filter(c -> c.name().equals(col)).findFirst().orElse(null);
        if (colDef == null) {
            return null;
        }
        return new TypedPropertyAccess(
                new TypedVariable(rowVar,
                        new ExprType(rowType,
                                com.legend.compiler.element.type.Multiplicity
                                        .Bounded.ONE)),
                col, new ExprType(
                        colDef.type(), colDef.multiplicity()));
    }

    /**
     * One envelope node (recursive): {@code leaves} substitute the class's
     * bindings over the row var; class-typed children become correlated
     * per-hop nodes — the child pipeline FILTERED by the association
     * condition with the PARENT row var free (the EXISTS material shape),
     * to-many children array-wrapped. Same-leaf pruning is by construction:
     * only tree entries are emitted.
     */
    TypedSerializeGraph buildGraphNode(ClassSource cs, TypedSpec pipeline,
            Map<String, String> slotPrefixes, Set<String> stripped, String rowVar,
            List<TypedGraphTree> tree, StoreResolver.Context context, boolean arrayWrap,
            ExprType info, boolean checked, @com.legend.base.Nullable Written written) {
        return checking(checked && written == null ? CheckedObject.root() : null).buildGraphNode0(cs, pipeline,
                slotPrefixes, stripped, rowVar, tree, context, arrayWrap, info, written);
    }

    /** THE DEMAND SEAM for a graph node's row (F-O, 2026-09-16): an
     * ASSOCIATION child's condition reads the parent's physical key
     * columns off THIS row — a routed (union) node projects only what its
     * own leaves demanded, so the keys widen here BEFORE the row type is
     * fixed (the stack builder's demandForCondition, the same rule an
     * association join applies to its target). Rows that carry the keys
     * already pass through untouched. */
    private TypedSpec demandAssociationParentKeys(ClassSource cs, TypedSpec pipeline,
            List<TypedGraphTree> tree) {
        for (TypedGraphTree node : tree) {
            if (node.value() != null) {
                if (ownObject(node.value())) {
                    pipeline = demandAssociationParentKeys(cs, pipeline, node.children());
                }
                continue;
            }
            if (node.subTypeFqn() == null
                    && !cs.bindings().containsKey(node.property())
                    && ctx.findAssociationOf(cs.classFqn(), node.property()).isPresent()) {
                AssociationJoins.ParentSide ps = assocMaterial.associationParentSide(cs, node.property());
                // (a union's row always holds the properties a condition reads)
                if (ps != null && !ps.properties()) {
                    pipeline = StackBuilder.demandForCondition(pipeline, ps.cond(), ps.parentParam());
                }
            }
        }
        return pipeline;
    }

    private static void requireNotMerged(ClassSource cs) {
        if (cs.merged()) {
            throw new NotImplementedException(CatalogFeature.MERGE, "a graph fetch of '" + cs.classFqn()
                    + "', whose sets a merge operation merges, is not supported yet: the objects its lambda matches are one object");
        }
    }

    /** Whether {@code node} is the source of a checked object, of a class that no set makes: one read from its store,
     *  which no layer wrote rules for. */
    static boolean isItsSource(TypedGraphTree node) {
        return node.place() == TypedGraphTree.Place.SOURCE && Written.of(node) == null;
    }

    /** The source {@code node} of a checked object, over the same row: written as an object of its class is in a
     *  fetch that is not checked, with no defects, and where its row is a record of a JSON connection, the record as
     *  its own source. */
    private TypedSerializeGraph itsSource(ClassSource cs, TypedSpec row, Map<String, String> slotPrefixes,
            Set<String> stripped, String rowVar, TypedGraphTree node, StoreResolver.Context context) {
        ExprType one = ExprType.one(Type.requireRelationSchema(row.info().type()));
        TypedSerializeGraph in = ruled(checking(null).buildGraphNode0(cs, row, slotPrefixes,
                stripped, rowVar, node.children(), context, false, one, null), List.of());
        List<TypedFuncCol> said = new ArrayList<>();
        JsonSourceFrame.ofItself(ctx, row, rowVar).forEach((name, value) -> said.add(
                new TypedFuncCol(name, new TypedLambda(List.of(rowVar), List.of(value), ExprType.one(
                        new Type.FunctionType(List.of(new Type.Param(one.type(), one.multiplicity())),
                                new Type.Param(value.info().type(), value.info().multiplicity())))))));
        if (said.isEmpty()) {
            return in;
        }
        List<TypedSerializeGraph.Child> nested = new ArrayList<>(in.nested());
        nested.add(new TypedSerializeGraph.Child(node.property(), new TypedSerializeGraph(row, rowVar, said, List.of(),
                false, false, null, one, true), TypedGraphTree.Place.SOURCE));
        return new TypedSerializeGraph(in.source(), in.rowVar(), in.leaves(), nested, in.arrayWrap(), in.bareValue(),
                in.classFqn(), in.info(), in.inlineChild(), in.subTypePatches(), in.typeKeyName(), in.fqTypePath(),
                in.checkedConstraints(), in.removeNullKeys(), in.removeEmptySets(), in.objectReference(),
                in.readThroughExecuteValues());
    }

    /** Whether {@code value} is its own object: a node written under a key over the same row. */
    static boolean ownObject(TypedLambda value) {
        return value.body().get(0) instanceof TypedVariable v && v.name().equals(value.parameters().get(0));
    }

    /** {@code node}, written {@code in} the object whose row its own is: a list of the one where its property is
     *  declared one. */
    private static TypedSerializeGraph.Child ofTheRow(TypedGraphTree node, TypedSerializeGraph in) {
        boolean many = java.util.Objects.requireNonNull(node.value()).functionType().result().multiplicity().isMany();
        // a broken rule's path holds the index of each list on its way: one of the row's own object gives none
        if (node.rules() != null && !node.rules().isEmpty() || many && hasChecks(in)) {
            throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "a checked graph fetch of '" + node.property()
                    + "', an object of its owner's own row, with constraints to check, is not supported yet");
        }
        return new TypedSerializeGraph.Child(node.property(), new TypedSerializeGraph(in.source(), in.rowVar(),
                in.leaves(), in.nested(), many, false, in.classFqn(), in.info(), true, in.subTypePatches(),
                null, false, in.checkedConstraints(), false, false, null, false), node.place());
    }

    private static TypedSerializeGraph.Child answered(TypedGraphTree node, TypedSerializeGraph.Child child) {
        return node.place() == child.place() ? child : new TypedSerializeGraph.Child(child.property(), child.node(), node.place());
    }

    private TypedSerializeGraph buildGraphNode0(ClassSource cs, TypedSpec pipeline,
            Map<String, String> slotPrefixes, Set<String> stripped, String rowVar,
            List<TypedGraphTree> tree, StoreResolver.Context context, boolean arrayWrap,
            ExprType info, @com.legend.base.Nullable Written written) {
        requireNotMerged(cs);
        CheckedObject.Checks checks = checked == null || written != null ? null
                : checked.checks(cs, tree, ctx, sources::constraintBodies);
        pipeline = demandAssociationParentKeys(cs, pipeline, checks == null ? tree : withReads(tree, checks.read()));
        final TypedSpec row = pipeline;
        var rowType = Type.requireRelationSchema(pipeline.info().type());
        java.util.function.Function<@com.legend.base.Nullable TypedSpec, TypedSpec> toRow = v -> new TypedVariable(
                rowVar, new ExprType(rowType,
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE));
        List<TypedFuncCol> leaves = new ArrayList<>();
        List<TypedSerializeGraph.Child> children = new ArrayList<>();
        List<TypedSerializeGraph.SubTypePatch> subTypePatches = new ArrayList<>();
        for (TypedGraphTree node : tree) {
            if (node.value() != null) {
                if (ownObject(node.value())) {
                    children.add(ofTheRow(node, isItsSource(node)
                            ? itsSource(cs, row, slotPrefixes, stripped, rowVar, node, context)
                            : buildGraphNode0(cs, row, slotPrefixes, stripped, rowVar, node.children(), context, false,
                                    ExprType.one(rowType), Written.of(node))));
                } else {
                    held(node, leaves, children);
                }
                continue;
            }
            // ->subType(@X){...}: the subtype VIEW — extracted builder
            if (node.subTypeFqn() != null) {
                // a source's is no view of a class: it shows what was read of a record that says its class
                if (node.place() == TypedGraphTree.Place.SOURCE) {
                    readAs(cs, node, rowVar, rowType, subTypePatches);
                } else {
                    subTypePatches.add(subTypePatch(cs, node, context, rowVar,
                            rowType, toRow, checks));
                }
                continue;
            }
            if (!node.children().isEmpty()
                    || (!cs.bindings().containsKey(node.property())
                            && ctx.findAssociationOf(cs.classFqn(), node.property())
                                    .isPresent())
                    || isDerivedClassProp(cs, node)
                    || isPlainClassProp(cs, node)) {
                children.add(answered(node, of(cs.classFqn(), node, childChecked(cs.classFqn(), node, checks))
                        .graphChild(cs, node, context, rowVar, rowType, pipeline)));
                continue;
            }
            TypedSpec binding = cs.bindings().get(node.property());
            if (binding == null) {
                // DERIVED (qualified) leaf: the class's parameterless
                // derived property inlines through its lifted body
                // function ($this reads substitute to the row bindings) —
                // the QUERY position gets this at the Typer front door;
                // tree leaves are bare names and inline here (task #78)
                TypedSpec derived = derivedLeaf(cs, node, context,
                        rowVar, rowType);
                if (derived != null) {
                    var dFn = new Type.FunctionType(
                            List.of(new Type.Param(rowType,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE)),
                            new Type.Param(derived.info().type(),
                                    leafMultiplicity(cs.classFqn(), node, derived)));
                    // the engine serializes qualifier leaves under the
                    // ALIAS when given, else the CALL spelling {"name()"}
                    leaves.add(new TypedFuncCol(node.alias() != null
                            ? node.alias() : callKey(node),
                            new TypedLambda(List.of(rowVar),
                                    List.of(derived),
                                    new ExprType(dFn,
                                            com.legend.compiler.element.type
                                                    .Multiplicity.Bounded
                                                    .ONE))));
                    continue;
                }
                // GENERATED temporal-context property on the envelope:
                // point fetch = the context date constant; VERSION SWEEP =
                // each row's own validity-start column (engine: the
                // property maps to BUS_FROM / PROCESSING_IN / snapshot)
                TypedSpec gen = generatedDateLeaf(cs, node.property(),
                        rowType, rowVar);
                if (gen == null) {
                    // an UNMAPPED OPTIONAL property serializes as null
                    // (engine graph semantics: milestoningModel's
                    // inlinedExchangeName rides unmapped in milestoningmap
                    // and the golden emits null); REQUIRED stays loud
                    var mp = ctx.findProperty(cs.classFqn(), node.property())
                            .orElse(null);
                    if (mp != null && mp.multiplicity()
                            instanceof com.legend.compiler.element.type
                                    .Multiplicity.Bounded ob
                            && ob.lower() == 0) {
                        gen = new com.legend.compiler.spec.typed
                                .TypedCollection(List.of(),
                                        new ExprType(mp.type(),
                                                com.legend.compiler.element
                                                        .type.Multiplicity
                                                        .Bounded.ZERO_ONE));
                    }
                }
                if (gen == null) {
                    throw new MappingResolutionException("property '"
                            + SyntheticHeads.displayName(node.property())
                            + "' of class '" + cs.classFqn()
                            + "' is not mapped in mapping '" + cs.mappingFqn()
                            + "'", cs.classFqn());
                }
                var genFn = new Type.FunctionType(
                        List.of(new Type.Param(
                                rowType,
                                com.legend.compiler.element.type.Multiplicity
                                        .Bounded.ONE)),
                        new Type.Param(
                                gen.info().type(), gen.info().multiplicity()));
                leaves.add(new TypedFuncCol(keyOf(node),
                        new TypedLambda(List.of(rowVar), List.of(gen),
                                new ExprType(genFn,
                                        com.legend.compiler.element.type
                                                .Multiplicity.Bounded.ONE))));
                continue;
            }
            TypedSpec inner = binding;
            if (inner instanceof TypedNativeCall c
                    && c.args().size() == 1
                    && com.legend.builtin.Pure.isToOneCall(c.callee().qualifiedName())) {
                inner = c.args().get(0);
            }
            TypedSerializeGraph.Child arrChild = primitiveArrayLeaf(
                    cs, cs.classFqn(), node, inner, rowVar, rowType);
            if (arrChild != null) {
                children.add(arrChild);
                continue;
            }
            // audit 23: any OTHER to-many read through a slot (wrapped in
            // a computed expression, deeper chain) would fall to the
            // joined-scalar path and EXPLODE parent rows — loud
            if (!(inner.info().multiplicity()
                    instanceof com.legend.compiler.element.type
                            .Multiplicity.Bounded bW
                    && Integer.valueOf(1).equals(bW.upper()))) {
                java.util.Set<String> slotish = new java.util.LinkedHashSet<>(
                        Pipelines.outerNavSteps(cs.pipeline()).keySet());
                slotish.addAll(Pipelines.joinSlots(cs.pipeline()).keySet());
                if (Pipelines.referencesAliasOn(inner, cs.rowVar(), slotish)) {
                    throw new NotImplementedException("graph leaf '"
                            + node.property() + "' reads a TO-MANY slot"
                            + " through a computed expression — the joined-"
                            + "scalar emission would explode parent rows");
                }
            }
            if (inner instanceof TypedNewInstance) {
                throw new NotImplementedException("graph leaf '" + node.property()
                        + "' is an EMBEDDED class property — embedded graph"
                        + " children are not supported yet (H4b)");
            }
            if (inner instanceof TypedNewInstanceCast cast) {
                CatalogFeature feature = ClassSources.classProperty(cast);
                throw new NotImplementedException(feature,
                        "graph property '" + node.property()
                        + "' is a MODEL-TO-MODEL cast binding — M2M graph"
                        + " children are not supported yet (H5c)");
            }
            // AGG-CONSUMED reads of STRIPPED to-many nav steps (the H4b
            // sub-aggregation leaf: employeeCount = count($row.employees)
            // through the M2M chain composition): the class-typed slot
            // read becomes the CORRELATED TARGET RELATION — the nav
            // condition keyed on the parent row var — and count/size/
            // isEmpty lower through the relation-predicate scalar arms as
            // correlated subqueries (engine: per-leaf subselect). Only
            // STRIPPED aliases rewrite; a materialized slot keeps the
            // joined-scalar path.
            TypedSpec navCorr = correlateStrippedNavReads(binding, cs,
                    rowVar, rowType, stripped, context);
            if (navCorr != null) {
                // ALREADY in final row terms (the walker re-points parent
                // reads at the leaf row var) — the rewriteRowReads pass
                // below must not walk the embedded relation
                leaves.add(aggLeaf(keyOf(node), navCorr,
                        leafMultiplicity(cs.classFqn(), node, navCorr), rowVar, rowType));
                continue;
            }
            // NAV CHAINS inside a scalar leaf (the M2M chain composition
            // inlines source nav markers verbatim: managers = joinStrings(
            // $row.manager.firstName->concatenate(...))): each chain
            // through an UNMATERIALIZED alias rewrites to the correlated
            // scalar subquery the derived-leaf route emits (depth-N).
            boolean[] navHit = {false};
            TypedSpec navRew = rewriteNavChains(binding, cs, context,
                    rowVar, rowType, slotPrefixes, navHit);
            if (navHit[0]) {
                binding = navRew;
            }
            // A leaf mapped through STRIPPED join slots (a nested child's
            // own joins materialize with empty demand) is a feature gap,
            // not a resolver bug (audit F5).
            if (Pipelines.referencesAliasOn(binding, cs.rowVar(), stripped)) {
                throw new NotImplementedException("graph leaf '" + node.property()
                        + "' of class '" + cs.classFqn() + "' is mapped through"
                        + " the class's own join slots — nested join demand"
                        + " inside a graph child is not supported yet (H4b)");
            }
            TypedSpec body = Pipelines.rewriteRowReads(binding, cs.rowVar(),
                    slotPrefixes, stripped, toRow::apply);
            // the leaf's RESULT type is the MODEL property's for the
            // DATE family: DateTime -> full instant, StrictDate -> bare,
            // abstract Date -> by the PHYSICAL value's precision (the
            // wrap dispatches at runtime; setup DDL can diverge from
            // the store declaration the binding is typed by)
            Type resultType = body.info().type();
            var mprop = ctx.findProperty(cs.classFqn(), node.property())
                    .orElse(null);
            if (mprop != null && isDateFamily(mprop.type())
                    && isDateFamily(resultType)) {
                resultType = mprop.type();
            }
            var fnType = new Type.FunctionType(
                    List.of(new Type.Param(rowType,
                            com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                    new Type.Param(resultType, leafMultiplicity(cs.classFqn(), node, body)));
            leaves.add(new TypedFuncCol(keyOf(node),
                    new TypedLambda(List.of(rowVar), List.of(body),
                            new ExprType(fnType,
                                    com.legend.compiler.element.type.Multiplicity.Bounded.ONE))));
        }
        TypedSerializeGraph node = new TypedSerializeGraph(pipeline, rowVar, leaves, children, arrayWrap, false,
                written != null && written.classFqn() != null ? written.classFqn() : cs.classFqn(), info, false,
                subTypePatches);
        if (written != null && written.rules() != null) {
            return ruled(node, written.rules());
        }
        return checks == null ? node : withChecked(node, cs, slotPrefixes, stripped,
                rowVar, rowType, context, toRow, checks.own(),
                unwrittenChildren(cs, tree, checks, context, rowVar, rowType, pipeline));
    }

    /** A node that holds its line's value: a value of the row, or the graph of the objects it leads to. */
    private void held(TypedGraphTree node, List<TypedFuncCol> leaves, List<TypedSerializeGraph.Child> children) {
        TypedLambda value = java.util.Objects.requireNonNull(node.value());
        if (value.body().get(0) instanceof TypedSerializeGraph graph) {
            children.add(answered(node, new TypedSerializeGraph.Child(node.property(), graph)));
        } else {
            leaves.add(new TypedFuncCol(node.property(), value));
        }
    }

    /** {@code node}, its objects checked by the rules the resolver wrote over their rows. */
    private TypedSerializeGraph ruled(TypedSerializeGraph node, List<TypedGraphTree.Rule> rules) {
        List<TypedSerializeGraph.CheckedConstraint> by = new ArrayList<>();
        for (TypedGraphTree.Rule r : rules) {
            TypedLambda message = r.message();
            by.add(new TypedSerializeGraph.CheckedConstraint(r.id(), r.externalId(),
                    new TypedFuncCol("constraint$" + r.id(), r.predicate()),
                    message == null ? null : new TypedFuncCol("constraintMsg$" + r.id(), message),
                    r.level(), r.definer()));
        }
        return new TypedSerializeGraph(node.source(), node.rowVar(), node.leaves(), node.nested(),
                node.arrayWrap(), node.bareValue(), node.classFqn(), node.info(), node.inlineChild(),
                node.subTypePatches(), node.typeKeyName(), node.fqTypePath(), by, node.removeNullKeys(),
                node.removeEmptySets(), node.objectReference(), node.readThroughExecuteValues());
    }

    private TypedSerializeGraph withChecked(TypedSerializeGraph node,
            ClassSource cs, Map<String, String> slotPrefixes,
            Set<String> stripped, String rowVar, Type.RelationType rowType,
            StoreResolver.Context context, java.util.function.Function<@com.legend.base.Nullable TypedSpec, TypedSpec> toRow,
            List<HeldConstraint> own, List<TypedSerializeGraph.Child> unwritten) {
        // CHECKED + ->subType patches: the engine's checked value carries
        // ONLY the subtype projection — base leaves/children drop
        // (RootSubType...Checked golden: {"value":{"coordinate":…,
        // "street":…}}, no Id/landmark; the unchecked run keeps them)
        List<TypedFuncCol> cLeaves = node.subTypePatches().isEmpty()
                ? node.leaves() : List.of();
        List<TypedSerializeGraph.Child> cNested = new ArrayList<>(
                node.subTypePatches().isEmpty() ? node.nested() : List.of());
        cNested.addAll(unwritten);
        // every other component carries over (the engine-execute
        // cardinality mark among them: TypedSerializeGraph's own javadoc)
        return new TypedSerializeGraph(node.source(), node.rowVar(),
                cLeaves, cNested, node.arrayWrap(),
                node.bareValue(), node.classFqn(), node.info(),
                node.inlineChild(), node.subTypePatches(),
                node.typeKeyName(), node.fqTypePath(),
                checkedConstraints(own, cs, slotPrefixes, stripped, rowVar,
                        rowType, context, toRow),
                node.removeNullKeys(), node.removeEmptySets(),
                node.objectReference(), node.readThroughExecuteValues());
    }

    /** The CHECKED envelope's constraint set, each predicate/message inlined
     * through the row bindings like any leaf. The DEFINER class rides as
     * {@code ruleDefinerPath}; a constraint without {@code ~message} has no
     * message here: its defect's words are the one catalog's, written by the
     * lowering (CheckedEnvelope; stage B's B2b S3, 2026-11-24). */
    private java.util.List<TypedSerializeGraph.CheckedConstraint>
            checkedConstraints(List<HeldConstraint> own, ClassSource cs,
            Map<String, String> slotPrefixes, Set<String> stripped,
            String rowVar, Type.RelationType rowType,
            StoreResolver.Context context, java.util.function.Function<@com.legend.base.Nullable TypedSpec, TypedSpec> toRow) {
        java.util.List<TypedSerializeGraph.CheckedConstraint> out =
                new ArrayList<>();
        for (HeldConstraint check : own) {
            var con = check.constraint();
            out.add(new TypedSerializeGraph.CheckedConstraint(con.name(), con.externalId().orElse(null),
                    constraintFnCol("constraint$" + con.name(), con.predicateFqn(), cs, slotPrefixes,
                            stripped, rowVar, rowType, context, toRow),
                    con.messageFqn().isPresent()
                            ? constraintFnCol("constraintMsg$" + con.name(), con.messageFqn().get(),
                                    cs, slotPrefixes, stripped, rowVar, rowType, context, toRow)
                            : null,
                    con.level() == com.legend.compiler.element.TypedConstraint.EnforcementLevel.WARN
                            ? "Warn" : "Error",
                    check.definer()));
        }
        return out;
    }

    private GraphEmission checking(@com.legend.base.Nullable CheckedObject object) {
        return java.util.Objects.equals(object, checked) ? this
                : new GraphEmission(ctx, sources, assocMaterial, temporal, dispatch, freshVar, object);
    }

    /** The emission of {@code node}, an object of a {@code classFqn}'s: the one date stated in its frame is the node's. */
    private GraphEmission of(String classFqn, TypedGraphTree node, @com.legend.base.Nullable CheckedObject object) {
        return at(temporal.withSpecs(temporal.statedBy(classFqn, node)), object);
    }

    private GraphEmission at(TemporalFrame frame, @com.legend.base.Nullable CheckedObject object) {
        return new GraphEmission(ctx, sources, assocMaterial, frame, dispatch, freshVar, object);
    }

    /** {@code tree} with a leaf for each property {@code reads} has and it does not. */
    private static List<TypedGraphTree> withReads(List<TypedGraphTree> tree, ConstraintReads reads) {
        List<TypedGraphTree> out = new ArrayList<>(tree);
        Set<String> written = new LinkedHashSet<>();
        tree.forEach(t -> written.add(t.property()));
        reads.children().keySet().stream().filter(p -> !written.contains(p))
                .forEach(p -> out.add(new TypedGraphTree(p, List.of())));
        return out;
    }

    /** What is checked of the object {@code node} of a {@code classFqn} fetches, null for nothing. */
    private @com.legend.base.Nullable CheckedObject childChecked(String classFqn, TypedGraphTree node,
            CheckedObject.@com.legend.base.Nullable Checks checks) {
        CheckedObject child = checked == null || checks == null ? null
                : checked.child(classFqn, node.property(), true, checks.read(), ctx);
        String target = ConstraintReads.targetOf(classFqn, node.property(), ctx);
        return child != null && target != null
                && CheckedObject.constrained(target, child.added(), node.children(), ctx) ? child : null;
    }

    /** What is read of the object {@code node} fetches: what the query wrote, and what its constraints read. */
    private List<TypedGraphTree> readOf(String classFqn, TypedGraphTree node) {
        if (checked == null) {
            return node.children();
        }
        ConstraintReads reads = checked.added().copy();
        HeldConstraint.of(classFqn, ctx)
                .forEach(c -> reads.add(ConstraintReads.of(sources.constraintBodies(c.constraint()))));
        return withReads(node.children(), reads);
    }

    /** What a checked fetch reads of its root's own row: {@code tree}, and the values the root's constraints read. */
    List<TypedGraphTree> readOfRoot(String classFqn, List<TypedGraphTree> tree) {
        return checking(CheckedObject.root()).readOf(classFqn, new TypedGraphTree("", tree)).stream()
                .filter(t -> tree.contains(t) || ConstraintReads.targetOf(classFqn, t.property(), ctx) == null).toList();
    }

    /** The children only the constraints read, for the defects of the objects they reach. */
    private List<TypedSerializeGraph.Child> unwrittenChildren(ClassSource cs, List<TypedGraphTree> tree,
            CheckedObject.Checks checks, StoreResolver.Context context, String rowVar,
            Type.RelationType rowType, TypedSpec pipeline) {
        CheckedObject here = java.util.Objects.requireNonNull(checked, "checked");
        List<TypedSerializeGraph.Child> out = new ArrayList<>();
        for (var read : checks.read().children().entrySet()) {
            String property = read.getKey();
            CheckedObject child = tree.stream().anyMatch(t -> t.property().equals(property)) ? null
                    : here.child(cs.classFqn(), property, false, checks.read(), ctx);
            String target = ConstraintReads.targetOf(cs.classFqn(), property, ctx);
            if (child == null || target == null
                    || !CheckedObject.constrained(target, read.getValue(), List.of(), ctx)) {
                continue;
            }
            if (checks.read().dated(property)) {
                throw new NotImplementedException(CatalogFeature.GRAPH_FETCH,
                        "a checked graph fetch of '" + cs.classFqn()
                        + "' whose constraints read '" + property + "' at a date of their own");
            }
            TypedGraphTree node = new TypedGraphTree(property, List.of());
            TypedSerializeGraph.Child built = of(cs.classFqn(), node, child)
                    .graphChild(cs, node, context, rowVar, rowType, pipeline);
            if (!hasChecks(built.node())) {
                continue;
            }
            if (child.shared()) {
                throw new NotImplementedException(CatalogFeature.GRAPH_FETCH,
                        "a checked graph fetch whose constraints read '" + property
                        + "' of '" + cs.classFqn() + "', where two objects may have the same one");
            }
            out.add(new TypedSerializeGraph.Child(property, built.node(), TypedGraphTree.Place.DEFECTS));
        }
        return out;
    }

    private static boolean hasChecks(TypedSerializeGraph node) {
        var own = node.checkedConstraints();
        return own != null && !own.isEmpty() || node.nested().stream().anyMatch(c -> hasChecks(c.node()));
    }

    /** One constraint body (predicate or message fn) inlined through the
     * bindings and re-pointed at the envelope row. */
    private TypedFuncCol constraintFnCol(String name, String bodyFqn,
            ClassSource cs, Map<String, String> slotPrefixes,
            Set<String> stripped, String rowVar, Type.RelationType rowType,
            StoreResolver.Context context, java.util.function.Function<@com.legend.base.Nullable TypedSpec, TypedSpec> toRow) {
        var cf = sources.compileConstraintFn(bodyFqn);
        String thisVar = cf.signature().parameters().get(0).name();
        TypedSpec body = inlineThis(cf.body().get(cf.body().size() - 1),
                thisVar, java.util.Map.of(), read(cs, cs.classFqn()), cs.classFqn(),
                name, frame(cs, cs.classFqn(), context, rowVar, rowType));
        body = Pipelines.rewriteRowReads(body, cs.rowVar(), slotPrefixes,
                stripped, toRow::apply);
        return rowFnCol(name, body, rowVar, rowType);
    }

    /** How many values {@code node}'s leaf says it has: a list where the class declares one, whatever single value
     *  its mapping gives, else what {@code body} has. */
    private com.legend.compiler.element.type.Multiplicity leafMultiplicity(@com.legend.base.Nullable String classFqn,
            TypedGraphTree node, TypedSpec body) {
        return classFqn == null ? body.info().multiplicity() : ctx.findProperty(classFqn, node.property())
                .map(p -> p.multiplicity())
                .filter(m -> m.isMany()).orElse(body.info().multiplicity());
    }

    private static TypedFuncCol rowFnCol(String name, TypedSpec body,
            String rowVar, Type.RelationType rowType) {
        var fn = new Type.FunctionType(
                java.util.List.of(new Type.Param(rowType,
                        com.legend.compiler.element.type.Multiplicity
                                .Bounded.ONE)),
                new Type.Param(body.info().type(),
                        body.info().multiplicity()));
        return new TypedFuncCol(name, new TypedLambda(
                java.util.List.of(rowVar), java.util.List.of(body),
                new ExprType(fn, com.legend.compiler.element.type
                        .Multiplicity.Bounded.ONE)));
    }

    /** A leaf whose body is ALREADY in final row terms (the correlated
     * sub-aggregation emission) — plain lambda wrap, no row-read pass. */
    private TypedFuncCol aggLeaf(String key, TypedSpec body,
            com.legend.compiler.element.type.Multiplicity values, String rowVar, Type.RelationType rowType) {
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        var fnT = new Type.FunctionType(
                List.of(new Type.Param(rowType, one)),
                new Type.Param(body.info().type(), values));
        return new TypedFuncCol(key, new TypedLambda(List.of(rowVar),
                List.of(body), new ExprType(fnT, one)));
    }

    /**
     * Rewrite reads of STRIPPED class-typed nav steps ({@code $row.<alias>})
     * inside a leaf binding to the CORRELATED TARGET RELATION: the step's
     * target ClassSource materialized (empty demand), filtered by the nav
     * condition with the parent-side reads re-pointed at {@code rowVar}.
     * Null when nothing rewrote (unchanged bindings keep their own walls).
     * Temporal targets stay un-rewritten (the per-hop date calculus does
     * not thread here) — their reads keep the loud H4b wall.
     */
    private @com.legend.base.Nullable TypedSpec correlateStrippedNavReads(TypedSpec n, ClassSource cs,
            String rowVar, Type.RelationType rowType, Set<String> stripped,
            StoreResolver.Context context) {
        var navSteps = Pipelines.outerNavSteps(cs.pipeline());
        boolean[] rewrote = {false};
        TypedSpec out = rewriteNavReads(n, cs, rowVar, rowType, stripped,
                navSteps, context, rewrote);
        if (!rewrote[0]) {
            return null;
        }
        // MIXED leaf (agg + plain column reads): the direct emission
        // bypasses the row-read rewrite, so residual parent-row reads
        // would dangle — keep the loud wall for that shape until demanded
        Set<String> residual = new LinkedHashSet<>();
        Pipelines.collectVarReads(out, cs.rowVar(), residual);
        return residual.isEmpty() ? out : null;
    }

    /** The source {@code step}, a navigate step of {@code cs}, goes to: a class the step's own mapping does not bind is
     *  read in the one the context names for it. */
    private ClassSource stepTarget(ClassSource cs, TypedNavigate step, StoreResolver.Context context) {
        String target = ((TypedGetAll) step.target()).classFqn();
        return !step.routes().isEmpty() || sources.bindsTarget(cs, step)
                ? sources.stepTarget(cs, target, step)
                : sources.get(dispatch.apply(context, target), target, ClassSources.lineSet(step), cs.context());
    }

    private TypedSpec rewriteNavReads(TypedSpec n, ClassSource cs,
            String rowVar, Type.RelationType rowType, Set<String> stripped,
            Map<String, TypedNavigate> navSteps,
            StoreResolver.Context context, boolean[] rewrote) {
        if (n instanceof TypedPropertyAccess pa
                && pa.source() instanceof TypedVariable v
                && v.name().equals(cs.rowVar())
                && stripped.contains(pa.property())
                && navSteps.get(pa.property()) != null) {
            TypedNavigate st = navSteps.get(pa.property());
            if (!(st.target() instanceof TypedGetAll ng)
                    || st.predicate().parameters().size() != 2
                    || temporal.temporalStrategy(ng.classFqn()) != null) {
                return n;
            }
            ClassSource t = stepTarget(cs, st, context);
            TypedSpec tPipe = StackBuilder.demandForCondition(Pipelines.materialize(t.pipeline(), Set.of(), t.classFqn()).pipeline(), st.predicate(), 1);
            Type.RelationType tRow = Type.requireRelationSchema(tPipe.info().type());
            String pVar = st.predicate().parameters().get(0);
            String tVar = st.predicate().parameters().get(1);
            var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
            List<TypedSpec> corrBody = st.predicate().body().stream().map(x ->
                    Pipelines.rewriteRowReads(x, pVar, Map.of(), Set.of(),
                            v2 -> new TypedVariable(rowVar,
                                    new ExprType(rowType, one)))).toList();
            TypedLambda corr = new TypedLambda(List.of(tVar), corrBody,
                    new ExprType(new Type.FunctionType(
                            List.of(new Type.Param(tRow, one)),
                            new Type.Param(Type.Primitive.BOOLEAN, one)), one));
            rewrote[0] = true;
            // CORRELATION stamp = the HONEST provenance (the deleted
            // toOneJoinEquals fake-[1] wraps existed only to defeat the
            // null-safe equality arm; the lowering now enters the
            // verbatim-equality scope on this stamp — C2,
            // STAMP_DISCIPLINE_PROGRAM)
            return new TypedFilter(tPipe, corr,
                    new ExprType(Type.relation(tRow), one),
                    TypedFilter.Stamp.CORRELATION);
        }
        if (n instanceof TypedNativeCall c) {
            List<TypedSpec> args = c.args().stream().map(a ->
                    rewriteNavReads(a, cs, rowVar, rowType, stripped,
                            navSteps, context, rewrote)).toList();
            return c.withChildren(args);
        }
        return n;
    }

    /**
     * A TO-MANY PRIMITIVE leaf as a BARE-VALUE child: the navigate slot's
     * target relation, correlated on the parent row exactly like
     * {@link #correlatedGraphChild}, aggregating the single column's raw
     * values (TypedSerializeGraph.bareValue).
     */
    private TypedSerializeGraph.Child primitiveArrayChild(String property,
            TypedSpec targetPipeline, TypedLambda cond,
            TypedPropertyAccess colRead,
            String parentRowVar, Type.RelationType parentRowType) {
        return primitiveArrayChild(property, targetPipeline, cond, colRead,
                parentRowVar, parentRowType,
                java.util.function.UnaryOperator.identity());
    }

    /** A TO-MANY PRIMITIVE leaf ($row.<slot>.COL through a to-many
     * navigate/join slot): reading it as a joined scalar EXPLODES the
     * parent rows — the engine serializes ["abc","def"] per parent. The
     * DECLARED property multiplicity is the guard (the raw read types
     * per COLUMN [0..1], masking the property's [*] — same rule as the
     * whole-source path). Null when the shape does not match. */
    private TypedSerializeGraph.@com.legend.base.Nullable Child primitiveArrayLeaf(ClassSource cs,
            String classFqn, com.legend.compiler.spec.typed.TypedGraphTree node,
            TypedSpec inner, String rowVar, Type.RelationType rowType) {
        var declLeaf = ctx.findProperty(classFqn, node.property())
                .orElse(null);
        boolean declaredMany = declLeaf != null
                && !(declLeaf.multiplicity()
                        instanceof com.legend.compiler.element.type
                                .Multiplicity.Bounded db1
                        && Integer.valueOf(1).equals(db1.upper()));
        // M2M MILESTONED leaf chain (synonymNames:
        // \$src.<nav>AllVersions.synonym / <nav>(%date).synonym): the
        // hop's temporal spec windows the nav target (a SWEEP serves the
        // RAW extent, a DATED hop stamps) — same primitive-array
        // emission over the resolved target pipeline
        if (declaredMany && inner instanceof TypedPropertyAccess mcp
                && mcp.source() instanceof com.legend.compiler.spec.typed
                        .TypedMilestonedAccess mma
                && mma.source() instanceof TypedVariable mmv
                && mmv.name().equals(cs.rowVar())) {
            var mNavP = Pipelines.outerNavSteps(cs.pipeline())
                    .get(mma.property());
            if (mNavP != null
                    && mNavP.target() instanceof com.legend.compiler.spec
                            .typed.TypedGetAll mtg
                    && sources.bindsTarget(cs, mNavP)) {
                ClassSource tcs = sources.stepTarget(cs, mtg.classFqn(), mNavP);
                TemporalFrame tf2 = temporal.withSpecs(java.util.Map.of(mma.property(), temporal.statedBy(mma)));
                TypedSpec tPipe = tf2.temporalTargetPipe(cs, tcs,
                        mma.property(),
                        Pipelines.materialize(tcs.pipeline(),
                                java.util.Set.of(), mtg.classFqn())
                                .pipeline());
                TypedSpec hopVar = new TypedPropertyAccess(mma.source(),
                        mma.property(), mma.info());
                return primitiveArrayChild(keyOf(node), tPipe,
                        mNavP.predicate(),
                        new TypedPropertyAccess(hopVar, mcp.property(),
                                mcp.info()),
                        rowVar, rowType);
            }
        }
        ListRead list = ListRead.of(cs, classFqn, node.property(), inner, ctx);
        if (list == null && !cs.composedPrefix().isEmpty() && classFqn.equals(cs.classFqn())) {
            list = ListRead.joined(cs, sources.get(cs.mappingFqn(), classFqn, cs.setId(), cs.context()),
                    node.property(), ctx);
        }
        if (list == null || !(list.step() instanceof ListRead.Step step)) {
            return null;
        }
        return primitiveArrayChild(keyOf(node), temporal.stampByOwnBlocks(step.table(), temporal.own(), "list"),
                step.condition(), list.column(), rowVar, rowType, list::each);
    }

    /** {@code valueWrap} rebuilds any per-element wrapper calls
     * (toString/datePart chains) over the correlated child-row read. */
    private TypedSerializeGraph.Child primitiveArrayChild(String property,
            TypedSpec targetPipeline, TypedLambda cond,
            TypedPropertyAccess colRead,
            String parentRowVar, Type.RelationType parentRowType,
            java.util.function.UnaryOperator<TypedSpec> valueWrap) {
        targetPipeline = StackBuilder.demandForCondition(targetPipeline, cond, 1);
        Type.RelationType targetRow = Type.requireRelationSchema(targetPipeline.info().type());
        String pVar = cond.parameters().get(0);
        String tVar = cond.parameters().get(1);
        List<TypedSpec> corrBody = cond.body().stream().map(x ->
                Pipelines.rewriteRowReads(x, pVar, Map.of(), Set.of(),
                        v -> new TypedVariable(parentRowVar,
                                new ExprType(parentRowType,
                                        com.legend.compiler.element.type
                                                .Multiplicity.Bounded.ONE))))
                .toList();
        TypedLambda corr = new TypedLambda(List.of(tVar), corrBody,
                new ExprType(
                        new Type.FunctionType(
                                List.of(new Type.Param(targetRow,
                                        com.legend.compiler.element.type
                                                .Multiplicity.Bounded.ONE)),
                                new Type.Param(Type.Primitive.BOOLEAN,
                                        com.legend.compiler.element.type
                                                .Multiplicity.Bounded.ONE)),
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE));
        TypedSpec childRel = new TypedFilter(targetPipeline, corr,
                targetPipeline.info(), TypedFilter.Stamp.CORRELATION);
        // same freshness guard as correlatedGraphChild (audit 23 #75 —
        // this mint lacked it): bump past any name the child value or
        // the correlation could capture
        Set<String> pcParams = new LinkedHashSet<>();
        PipelineWalks.collectLambdaParams(colRead, pcParams);
        pcParams.addAll(corr.parameters());
        String childVar;
        do {
            childVar = "_r" + freshVar.getAsInt();
        } while (pcParams.contains(childVar));
        TypedSpec value = valueWrap.apply(new TypedPropertyAccess(
                new TypedVariable(childVar,
                        new ExprType(targetRow,
                                com.legend.compiler.element.type
                                        .Multiplicity.Bounded.ONE)),
                colRead.property(), colRead.info()));
        // one row gives one element of the list, whatever the path to it says of them all
        var fnType = new Type.FunctionType(
                List.of(new Type.Param(targetRow,
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                new Type.Param(value.info().type(),
                        com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE));
        TypedFuncCol leaf = new TypedFuncCol(property,
                new TypedLambda(List.of(childVar), List.of(value),
                        new ExprType(fnType,
                                com.legend.compiler.element.type
                                        .Multiplicity.Bounded.ONE)));
        TypedSerializeGraph node = new TypedSerializeGraph(FlattenOps.inDocumentOrder(childRel), childVar,
                List.of(leaf), List.of(), /*arrayWrap*/ true, /*bareValue*/ true,
                colRead.info());
        return new TypedSerializeGraph.Child(property, node);
    }

    /** One nested hop: correlated child pipeline + the child's own envelope. */
    TypedSerializeGraph.Child graphChild(ClassSource cs, TypedGraphTree node,
            StoreResolver.Context context, String parentRowVar,
            Type.RelationType parentRowType, TypedSpec parentPipeline) {
        if (node.children().isEmpty() && (checked == null || checked.written())) {
            // a childless DERIVED class node still serializes (its filter
            // may make it empty — synonymsByTypes([]) yields [] per root)
            TypedSerializeGraph.Child dch0 = derivedChild(cs, node, context,
                    parentRowVar, parentRowType);
            if (dch0 != null) {
                return dch0;
            }
            // IMPLICIT CHILD EXPANSION: a childless CLASS-typed leaf
            // serializes the FULL nested object (engine) — synthesize the
            // child tree from the child class's scalar/enum model
            // properties and re-enter (routes handle demand; unmapped
            // optional scalars ride the [0..1]-gen arm)
            java.util.List<TypedGraphTree> implicit = implicitLeaves(cs,
                    node, context);
            if (implicit != null) {
                return graphChild(cs, new TypedGraphTree(node.property(),
                        implicit, node.alias(), node.args(), node.sweep(),
                        node.subTypeFqn()),
                        context, parentRowVar, parentRowType, parentPipeline);
            }
            throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "graph child '" + node.property()
                    + "' of class '" + cs.classFqn() + "' has no sub-tree — a"
                    + " class-typed leaf serializes nothing; list its properties");
        }
        // A BINDING-backed head: the M2M SOURCE-NAV MARKER ($src.assocProp,
        // re-pointed at the composed row var by ClassSources) fans out as a
        // correlated child through the UPSTREAM association; every other
        // binding kind (embedded ctor, navigate slot, otherwise) stays loud.
        if (cs.bindings().containsKey(node.property())) {
            TypedSpec b0 = cs.bindings().get(node.property());
            TypedSpec inner = b0;
            // the outermost M2M cast: the set this child is read through
            TypedNewInstanceCast cast = Pipelines.unwrapToOne(b0) instanceof TypedNewInstanceCast outer ? outer : null;
            // Unwrap the M2M cast (^Target($src.assocProp)) and toOne.
            if (inner instanceof TypedNewInstanceCast nic) {
                inner = nic.source();
            }
            if (inner instanceof TypedNativeCall c1
                    && c1.args().size() == 1
                    && com.legend.builtin.Pure.isToOneCall(c1.callee().qualifiedName())) {
                inner = c1.args().get(0);
            }
            if (inner instanceof TypedNewInstanceCast nic2) {
                inner = nic2.source();
            }
            if (inner instanceof com.legend.compiler.spec.typed.TypedRefusal refused) {
                // a child the typer refused, which this fetch reads: its refusal, at use
                throw refused.atUse();
            }
            // DATED fetch over a NON-TEMPORAL channel: [] at any date
            var edc = datedNonTemporalChild(cs, node, inner, context,
                    parentRowVar, parentRowType);
            if (edc != null) {
                return edc;
            }
            if (inner instanceof TypedPropertyAccess pa
                    && pa.source() instanceof TypedVariable v
                    && v.name().equals(cs.rowVar())
                    && Type.asClassType(v.info().type()) instanceof Type.ClassType srcCls
                    && ctx.findAssociationOf(srcCls.fqn(), pa.property()).isPresent()) {
                return m2mAssocChild(cs, node, cast, srcCls.fqn(), pa.property(),
                        context, parentRowVar, parentRowType);
            }
            // M2M MILESTONED-NAV marker ($src.<nav>(d)/<nav>AllVersions
            // composed as the temporal step over the source-class
            // marker): the assoc-marker dispatch with the hop's temporal
            // spec riding the frame (dated head / version sweep)
            if (inner instanceof com.legend.compiler.spec.typed
                    .TypedMilestonedAccess ma0
                    && ma0.source() instanceof TypedVariable mv0
                    && mv0.name().equals(cs.rowVar())
                    && Type.asClassType(mv0.info().type()) instanceof Type.ClassType mSrc) {
                // the TREE NODE's own temporal spec (synonymsMilestoned(
                // %date){…}) WINDOWS the child and beats the binding's
                // sweep — the mapping populates all versions, the fetch
                // date narrows (engine serialize-tree date semantics)
                GraphEmission em0 = temporal.spec(node.property()) != null ? this
                        : at(temporal.withSpecs(Map.of(node.property(), temporal.statedBy(ma0))), checked);
                if (ctx.findAssociationOf(mSrc.fqn(), ma0.property())
                        .isPresent()) {
                    return em0.m2mAssocChild(cs, node, cast, mSrc.fqn(),
                            ma0.property(), context, parentRowVar,
                            parentRowType);
                }
                // PLAIN class-typed property of the source: the composed
                // pipeline's nav step carries the target + join predicate
                var mNav = Pipelines.outerNavSteps(cs.pipeline())
                        .get(ma0.property());
                if (mNav != null) {
                    return em0.navSlotChild(cs, node, mNav, cast,
                            context, parentRowVar, parentRowType);
                }
            }
            // A NAVIGATE-SLOT read ($row.<alias>, the relational
            // association injected into the source pipeline): the slot's
            // TypedNavigate carries the raw target and the join predicate.
            if (inner instanceof TypedPropertyAccess pa2
                    && pa2.source() instanceof TypedVariable v2
                    && v2.name().equals(cs.rowVar())) {
                var navSteps = Pipelines.outerNavSteps(cs.pipeline());
                var nav = navSteps.get(pa2.property());
                if (nav != null) {
                    return navSlotChild(cs, node, nav, cast,
                            context, parentRowVar, parentRowType);
                }
                // rows of another class that this one's were joined to have none of its steps: its own is put on them
                ClassSource stepped = new NavProvenance(sources, assocMaterial, new Callees(ctx)::coalesce)
                        .spliceOwnStep(cs, node.property());
                if (stepped != null && stepped.pipeline() instanceof TypedNavigate own) {
                    return navSlotChild(stepped, node, own, cast, context, parentRowVar, parentRowType);
                }
            }
            // EMBEDDED child: the ^Inner ctor's bindings read the PARENT
            // row — an INLINE json object, no join, no subquery (V1 §D.4
            // semantics at the graph envelope; task #78 H4b slice 1).
            // otherwise() takes the embedded partial: per-leaf FK dispatch
            // at graph depth is its own rung, the partial serves the
            // mapped leaves and missing ones stay loud below.
            TypedSpec emb = inner;
            var ow2 = com.legend.resolver.Substitution.otherwiseOf(b0);
            if (ow2 != null) {
                // GRAPHFETCH ALWAYS TAKES THE FK FALLBACK (V1 §D.5; corpus
                // testOtherwiseEmbeddedMapping: description serializes the
                // fallback table's NOT_SO_GOOD_DETAIL 'P 1', NOT the
                // partial's parent column 'Bond 1') — the whole child
                // routes through the fallback's navigate; the partial
                // serves QUERY-position reads only.
                TypedSpec fb = ow2.args().get(1);
                while (fb instanceof TypedNativeCall fw && fw.args().size() == 1
                        && (com.legend.builtin.Pure.isToOneCall(fw.callee().qualifiedName())
                            || fw.callee().qualifiedName().equals(
                                "meta::pure::functions::collection::first"))) {
                    fb = fw.args().get(0);
                }
                if (fb instanceof TypedPropertyAccess fpa
                        && fpa.source() instanceof TypedVariable fv
                        && fv.name().equals(cs.rowVar())) {
                    var owNav = Pipelines.outerNavSteps(cs.pipeline())
                            .get(fpa.property());
                    if (owNav != null) {
                        return navSlotChild(cs, node, owNav, null,
                                context, parentRowVar, parentRowType);
                    }
                }
                emb = ow2.args().get(0);
            }
            if (emb instanceof TypedNewInstance ctor2) {
                return embeddedChild(cs, node, ctor2, context, parentPipeline,
                        ow2 == null ? null : ow2.args().get(1));
            }
            throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "graph child '" + node.property()
                    + "' of class '" + cs.classFqn() + "' is mapped as an"
                    + " embedded/join-slot/otherwise/M2M binding — only"
                    + " association children are supported yet (H4b/H5c)");
        }
        // DERIVED (qualified) child: the inline body's nav head + filter
        TypedSerializeGraph.Child dch = derivedChild(cs, node, context,
                parentRowVar, parentRowType);
        if (dch != null) {
            return dch;
        }
        return associationChild(cs, node, context, parentRowVar, parentRowType);
    }

    /** {@code node} through an association of {@code cs}'s class. */
    private TypedSerializeGraph.Child associationChild(ClassSource cs, TypedGraphTree node,
            StoreResolver.Context context, String parentRowVar, Type.RelationType parentRowType) {
        AssociationJoins.AssocJoin aj = assocMaterial.fetchedJoin(temporal, cs, node.property(), context,
                target -> readOf(target.classFqn(), node));
        var assoc = ctx.findAssociationOf(cs.classFqn(), node.property()).orElseThrow();
        var end = assoc.property1().propertyName().equals(node.property())
                ? assoc.property1() : assoc.property2();
        // a version SWEEP (<base>AllVersions) is MANY regardless of the
        // base end's cardinality — every version row serializes
        boolean toMany = !end.isToOne() || node.sweep();
        return correlatedGraphChild(aj.target(), aj.targetPipeline(), aj.targetRow(),
                java.util.Objects.requireNonNull(aj.condition()), toMany, node, parentRowVar, parentRowType,
                context, aj.targetSlotPrefixes(), temporal.nestedFrame(aj.target().classFqn(), node.property()));
    }

    /**
     * A graph child through a NAVIGATE SLOT: the slot's raw target composes
     * into the child's declared (possibly M2M) class; the slot predicate
     * λ(sourceRow, targetRow) correlates them.
     */
    TypedSerializeGraph.Child navSlotChild(ClassSource cs, TypedGraphTree node,
            TypedNavigate nav, @com.legend.base.Nullable TypedNewInstanceCast cast,
            StoreResolver.Context context, String parentRowVar,
            Type.RelationType parentRowType) {
        return navSlotChild(cs, cs.classFqn(), node, nav, cast,
                context, parentRowVar, parentRowType);
    }

    /** {@code ownerClassFqn}: the class DECLARING the child property —
     * the source class itself, or the EMBEDDED class when the slot sits
     * inside an embedded ctor (the pipeline/row stay the source's). */
    TypedSerializeGraph.Child navSlotChild(ClassSource cs,
            String ownerClassFqn, TypedGraphTree node,
            TypedNavigate nav, @com.legend.base.Nullable TypedNewInstanceCast cast,
            StoreResolver.Context context, String parentRowVar,
            Type.RelationType parentRowType) {
        String rawTarget = ((TypedGetAll) nav.target()).classFqn();
        var prop = ctx.findProperty(ownerClassFqn, node.property()).orElseThrow(
                () -> new IllegalStateException("resolver bug: graph child '"
                        + node.property() + "' is not a property of '"
                        + ownerClassFqn + "'"));
        String childClass = cast != null ? cast.classFqn()
                : Type.asClassType(prop.type()) instanceof Type.ClassType cc
                        ? cc.fqn() : null;
        if (childClass == null) {
            throw new IllegalStateException("resolver bug: navigate-slot graph child '"
                    + node.property() + "' is not class-typed");
        }
        boolean toMany = node.sweep() || !(prop.multiplicity()
                instanceof com.legend.compiler.element.type.Multiplicity.Bounded bm
                && Integer.valueOf(1).equals(bm.upper()));
        // the rows the slot's predicate reads: the step's routed union, else the set its line goes to
        ClassSource raw = stepTarget(cs, nav, context);
        ClassSource child = raw;
        if (!childClass.equals(rawTarget)) {
            child = cast != null
                    ? sources.handedOn(cs, cast, raw)
                    : sources.get(cs.mappingFqn(), childClass, cs.context());
            // The slot predicate's right side reads the RAW TARGET's physical
            // columns — the child's composed pipeline must bottom at that same
            // row or the correlation filters the wrong relation (audit: the
            // m2mAssocChild guard, applied to this sibling too).
            if (!child.rowVar().equals(raw.rowVar())) {
                throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "navigate-slot graph child '"
                        + node.property() + "': the child class '" + childClass
                        + "' does not compose the slot target '" + rawTarget
                        + "' — cross-source children are not supported yet");
            }
        }
        // demand CLOSES over join-condition prerequisites: a chained
        // composite slot (A__B) rides its base slot (A) — stripping the
        // base breaks the composite (same rule as the flatten route)
        Pipelines.Materialized cMat = childRows(temporal, node.property(), cs, raw, child, node);
        TypedSpec childPipe = cMat.pipeline();
        // GRAPH children pair STRICTLY per union member (the engine's
        // graph executor runs per-member serial child queries) — a merged
        // union navigate carries the paired variant for exactly this
        // consumer (TypedNavigate.pairedPredicate)
        TypedLambda navCond = nav.pairedPredicate().orElse(nav.predicate());
        // COMPOSITE chain (bridge-table hop: employees: @A > @B): the
        // condition reads a SIBLING joinslot of the parent — pull the
        // bridge INTO the child pipeline, correlated outward by hop-1's
        // condition (same reorientation as the exists route, #70)
        if (navCond.parameters().size() == 2) {
            CorrelatedSubselects.CompositeChain cc =
                    new CorrelatedSubselects(sources, assocMaterial)
                            .compositeChainTarget(cs, navCond, childPipe, JoinDates.between(temporal, cs, null,
                                    temporal.root(), node.property(), raw.classFqn()));
            if (cc != null) {
                childPipe = cc.pipeline();
                navCond = cc.orientedCond();
            }
        }
        return correlatedGraphChild(child, childPipe,
                Type.requireRelationSchema(childPipe.info().type()),
                navCond,
                toMany, node, parentRowVar, parentRowType, context,
                cMat.slotPrefixes(), temporal.nestedFrame(raw.classFqn(), node.property()));
    }

    /**
     * An M2M child through the SOURCE class's association: the upstream
     * association supplies the condition and the RAW target; the child
     * serialized is the node property's DECLARED M2M class, whose composed
     * pipeline bottoms at that same raw target row (M2M composition
     * preserves the inner pipeline and row var — the correlation aligns by
     * construction, asserted loudly).
     */
    /** DATED fetch over a NON-TEMPORAL channel (nonMilestonedSource ->
     * milestoned target): the produced instances carry NO business
     * validity — the engine serializes [] at any date (the AllVersions
     * fetch still serves the rows). The child emits with a FALSE
     * correlation; null when not this shape. */
    private TypedSerializeGraph.@com.legend.base.Nullable Child
            datedNonTemporalChild(ClassSource cs, TypedGraphTree node,
            TypedSpec inner, StoreResolver.Context context,
            String parentRowVar, Type.RelationType parentRowType) {
        if (!(!node.args().isEmpty() && !node.sweep()
                    && inner instanceof TypedPropertyAccess pdt
                    && pdt.source() instanceof TypedVariable pvt
                    && pvt.name().equals(cs.rowVar())
                    && Type.asClassType(pdt.info().type()) instanceof Type.ClassType pdc
                    && com.legend.compiler.element.Temporal.strategyOf(
                            ctx, pdc.fqn()) == null
                    && ctx.findProperty(cs.classFqn(), node.property())
                            .map(pp -> Type.asClassType(pp.type())
                                    instanceof Type.ClassType tcc
                                    && com.legend.compiler.element.Temporal
                                            .strategyOf(ctx, tcc.fqn())
                                            != null)
                            .orElse(false))) {
            return null;
        }
                var declP = ctx.findProperty(cs.classFqn(), node.property())
                        .orElseThrow();
                String ccFqn = ((Type.ClassType) declP.type()).fqn();
                ClassSource ecs = sources.get(
                        dispatch.apply(context, ccFqn), ccFqn, context);
                Pipelines.Materialized eMat = Pipelines.materialize(
                        ecs.pipeline(), java.util.Set.of(), ccFqn);
                var one0 = com.legend.compiler.element.type
                        .Multiplicity.Bounded.ONE;
                Type.RelationType eRow = Type.requireRelationSchema(eMat.pipeline().info().type());
                TypedLambda never = new TypedLambda(
                        java.util.List.of("p_ec", "t_ec"),
                        java.util.List.of(new com.legend.compiler.spec.typed
                                .TypedCBoolean(false,
                                        new ExprType(Type.Primitive.BOOLEAN,
                                                one0))),
                        new ExprType(new Type.FunctionType(
                                java.util.List.of(
                                        new Type.Param(parentRowType, one0),
                                        new Type.Param(eRow, one0)),
                                new Type.Param(Type.Primitive.BOOLEAN, one0)),
                                one0));
                boolean eMany = !(declP.multiplicity()
                        instanceof com.legend.compiler.element.type
                                .Multiplicity.Bounded eb
                        && Integer.valueOf(1).equals(eb.upper()));
                return correlatedGraphChild(ecs, eMat.pipeline(), eRow,
                        never, eMany, node, parentRowVar, parentRowType,
                        context, eMat.slotPrefixes(), temporal.nestedFrame(ccFqn, node.property()));
    }

    TypedSerializeGraph.Child m2mAssocChild(ClassSource cs, TypedGraphTree node,
            @com.legend.base.Nullable TypedNewInstanceCast cast, String srcClassFqn, String assocProp,
            StoreResolver.Context context,
            String parentRowVar,
            Type.RelationType parentRowType) {
        ClassSource rawParent = sources.get(cs.mappingOfSource(srcClassFqn), srcClassFqn, cs.context());
        TemporalFrame.TemporalSpec stated = temporal.spec(node.property());
        TemporalFrame source = temporal.withSpecs(stated == null ? Map.of() : Map.of(assocProp, stated));
        AssociationJoins.AssocJoin aj = assocMaterial.associationJoin(source, rawParent, assocProp, context, /*forExists*/ true);
        var prop = ctx.findProperty(cs.classFqn(), node.property()).orElseThrow(
                () -> new IllegalStateException("resolver bug: graph child '"
                        + node.property() + "' is not a property of '"
                        + cs.classFqn() + "'"));
        // Cardinality from the DECLARED property — the spec the consumer
        // typed against — not the source association's end (consistent with
        // navSlotChild; audit).
        boolean toMany = node.sweep() || !(prop.multiplicity()
                instanceof com.legend.compiler.element.type.Multiplicity.Bounded bm
                && Integer.valueOf(1).equals(bm.upper()));
        if (!(Type.asClassType(prop.type()) instanceof Type.ClassType childCls)) {
            throw new IllegalStateException("resolver bug: M2M graph child '"
                    + node.property() + "' is not class-typed");
        }
        ClassSource child = cast != null
                ? sources.handedOn(cs, cast, aj.target())
                : sources.get(cs.mappingFqn(), childCls.fqn(), cs.context());
        if (!child.rowVar().equals(aj.target().rowVar())) {
            CatalogFeature feature = ClassSources.classProperty(cast);
            throw new NotImplementedException(feature, "M2M graph child '" + node.property()
                    + "': the child class '" + childCls.fqn() + "' does not compose"
                    + " the association target '" + aj.target().classFqn()
                    + "' — cross-source M2M children are not supported yet");
        }
        Pipelines.Materialized cMat = childRows(source, assocProp, rawParent, aj.target(), child, node);
        TypedSpec childPipe = cMat.pipeline();
        return correlatedGraphChild(child, childPipe,
                Type.requireRelationSchema(childPipe.info().type()),
                java.util.Objects.requireNonNull(aj.condition()), toMany, node, parentRowVar, parentRowType,
                context, cMat.slotPrefixes(), source.nestedFrame(aj.target().classFqn(), assocProp));
    }

    /**
     * The correlated-child tail shared by ASSOCIATION children and M2M
     * source-association children: the condition λ(parent, target) frees its
     * parent reads onto the enclosing row var, filters the target pipeline,
     * and the child's own envelope builds beneath.
     * {@code slotPrefixes}: the child pipeline's CONVERTED slot aliases
     * (from its materialization) — leaves reading through them rewrite to
     * the prefixed flat columns instead of walling as stripped (H4b:
     * ViewAtChild's pnl reads Order's own @OrderPnlView join slot).
     * {@code inside}: the child's own frame.
     */
    TypedSerializeGraph.Child correlatedGraphChild(ClassSource target,
            TypedSpec targetPipeline,
            Type.RelationType targetRow,
            TypedLambda condition, boolean toMany, TypedGraphTree node,
            String parentRowVar,
            Type.RelationType parentRowType,
            StoreResolver.Context context,
            Map<String, String> slotPrefixes, TemporalFrame inside) {
        // The association condition λ(parent, target): parent reads become
        // the FREE parent row var (the lowerer's enclosing-scope channel);
        // the target param stays as the child filter's own row.
        TypedLambda cond = condition;
        targetPipeline = StackBuilder.demandForCondition(targetPipeline, cond, 1);
        targetRow = Type.requireRelationSchema(targetPipeline.info().type());
        String pVar = cond.parameters().get(0);
        String tVar = cond.parameters().get(1);
        List<TypedSpec> corrBody = cond.body().stream().map(b ->
                Pipelines.rewriteRowReads(b, pVar, Map.of(), Set.of(),
                        v -> new TypedVariable(parentRowVar,
                                new ExprType(parentRowType,
                                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE))))
                .toList();
        TypedLambda corr = new TypedLambda(List.of(tVar), corrBody,
                new ExprType(
                        new Type.FunctionType(
                                List.of(new Type.Param(
                                        targetRow,
                                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                                new Type.Param(
                                        Type.Primitive.BOOLEAN,
                                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE));
        TypedSpec childRel = new TypedFilter(targetPipeline, corr,
                targetPipeline.info(), TypedFilter.Stamp.CORRELATION);
        return childFromRel(target, childRel,
                new LinkedHashSet<>(cond.parameters()), toMany, node,
                context, slotPrefixes, inside);
    }

    /** The child-node tail shared by the correlated and DERIVED routes:
     * fresh child row var (capture-proof against {@code extraParams} and
     * the target's own lambda params), recursive node build over the
     * corr-filtered relation, in the child's own frame {@code inside}. */
    private TypedSerializeGraph.Child childFromRel(ClassSource target,
            TypedSpec childRel, Set<String> extraParams, boolean toMany,
            TypedGraphTree node, StoreResolver.Context context,
            Map<String, String> slotPrefixes, TemporalFrame inside) {
        Set<String> childParams = new LinkedHashSet<>();
        for (TypedSpec b : target.bindings().values()) {
            PipelineWalks.collectLambdaParams(b, childParams);
        }
        childParams.addAll(extraParams);
        String childVar;
        do {
            childVar = "_r" + freshVar.getAsInt();
        } while (childParams.contains(childVar));
        var childInfo = new ExprType(
                new Type.ClassType(target.classFqn()),
                toMany ? com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_MANY
                        : com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE);
        Set<String> childStripped = new LinkedHashSet<>(
                Pipelines.slotAliases(target.pipeline()));
        childStripped.removeAll(slotPrefixes.keySet());
        TypedSerializeGraph child = at(inside, checked).buildGraphNode0(target,
                toMany ? FlattenOps.inDocumentOrder(childRel) : childRel,
                slotPrefixes, childStripped, childVar,
                node.children(), context, toMany, childInfo, Written.of(node));
        return new TypedSerializeGraph.Child(
                childKey(node, target.classFqn()), child);
    }

    /** A DERIVED (qualified) property as a graph CHILD
     * ({@code synonymByType(CUSIP) { name }}): the lifted body's
     * navigation head resolves like any association hop
     * ({@link #navHeadRelation}); the body's own filter predicate rides
     * the child relation, substituted through the TARGET's bindings; tree
     * args bind positionally after {@code $this}. Null when the property
     * is not derived or the body is not a [filtered] nav head — the
     * association walls stay downstream. */
    /** A DERIVED class-typed tree node with matching call arity — routes
     * through {@link #graphChild} even childless. */
    /** A childless CLASS-typed PLAIN property (slot/assoc-backed, not
     * derived) — routes to graphChild for implicit expansion. */
    private boolean isPlainClassProp(ClassSource cs, TypedGraphTree node) {
        return node.children().isEmpty()
                && ctx.findProperty(cs.classFqn(), node.property())
                        .map(p -> !(p instanceof com.legend.compiler
                                .element.Property.Derived)
                                && Type.asClassType(p.type()) instanceof Type.ClassType)
                        .orElse(false);
    }

    /** The implicit full tree of a childless class-typed leaf: the child
     * class's primitive/enum-typed properties as leaves; null when the
     * child class is unresolvable. */
    private java.util.@com.legend.base.Nullable List<TypedGraphTree>
            implicitLeaves(ClassSource cs, TypedGraphTree node,
                    StoreResolver.Context context) {
        var p = ctx.findProperty(cs.classFqn(), node.property()).orElse(null);
        if (p == null || !(Type.asClassType(p.type()) instanceof Type.ClassType ct)) {
            return null;
        }
        var cls = ctx.findClass(ct.fqn()).orElse(null);
        if (cls == null) {
            return null;
        }
        // MAPPED properties only (the engine's implicit tree): filter
        // through the child source's bindings
        java.util.Set<String> mapped;
        try {
            mapped = sources.get(dispatch.apply(context, ct.fqn()),
                    ct.fqn(), context)
                    .bindings().keySet();
        } catch (RuntimeException unresolvable) {
            return null;
        }
        java.util.List<TypedGraphTree> out = new ArrayList<>();
        for (var cp : cls.properties()) {
            if ((cp.type() instanceof Type.Primitive
                    || cp.type() instanceof Type.EnumType)
                    && mapped.contains(cp.name())) {
                out.add(new TypedGraphTree(cp.name(), List.of()));
            }
        }
        return out.isEmpty() ? null : out;
    }

    private boolean isDerivedClassProp(ClassSource cs, TypedGraphTree node) {
        return ctx.findProperty(cs.classFqn(), node.property()).orElse(null)
                instanceof com.legend.compiler.element.Property.Derived d
                && Type.asClassType(d.type()) instanceof Type.ClassType
                && d.parameters().size() == node.args().size();
    }

    private TypedSerializeGraph.@com.legend.base.Nullable Child derivedChild(ClassSource cs,
            TypedGraphTree node, StoreResolver.Context context,
            String parentRowVar, Type.RelationType parentRowType) {
        var p = ctx.findProperty(cs.classFqn(), node.property()).orElse(null);
        if (!(p instanceof com.legend.compiler.element.Property.Derived d)
                || d.parameters().size() != node.args().size()) {
            return null;
        }
        var cf = sources.compileSynthFn(d.bodyFunctionFqn());
        if (cf.body().size() != 1) {
            return null;
        }
        String thisVar = cf.signature().parameters().get(0).name();
        Map<String, TypedSpec> argBinds = new java.util.LinkedHashMap<>();
        for (int i = 0; i < node.args().size(); i++) {
            argBinds.put(cf.signature().parameters().get(i + 1).name(),
                    node.args().get(i));
        }
        TypedSpec hop = unwrapToOneFirst(inlineDerivedCalls(
                substVars(cf.body().get(0), argBinds), 0));
        // CHAINED two-hop body ($this.h1[->filter(p)].h2->toOne() — the
        // qualifier-inside-qualifier shape after nested-call inlining)
        if (hop instanceof TypedPropertyAccess hp2
                && Type.asClassType(hp2.info().type()) instanceof Type.ClassType) {
            TypedSpec chSrc = unwrapToOneFirst(hp2.source());
            TypedLambda midPred = null;
            if (chSrc instanceof TypedFilter chF
                    && chF.predicate().parameters().size() == 1
                    && chF.predicate().body().size() == 1) {
                midPred = chF.predicate();
                chSrc = unwrapToOneFirst(chF.source());
            }
            if (chSrc instanceof TypedPropertyAccess hp1
                    && hp1.source() instanceof TypedVariable chV
                    && chV.name().equals(thisVar)
                    && Type.asClassType(hp1.info().type()) instanceof Type.ClassType) {
                var chained = chainedDerivedChild(cs, node, context,
                        parentRowVar, parentRowType, hp1.property(),
                        midPred, hp2.property(), d, thisVar);
                if (chained != null) {
                    return chained;
                }
            }
        }
        TypedLambda extraPred = null;
        if (hop instanceof TypedFilter hf
                && hf.predicate().parameters().size() == 1
                && hf.predicate().body().size() == 1) {
            extraPred = hf.predicate();
            hop = unwrapToOneFirst(hf.source());
        }
        SubqueryEnv env = frame(cs, cs.classFqn(), context, parentRowVar,
                parentRowType);
        HeadRel hr = navHeadRelation(env, hop, thisVar);
        if (hr == null) {
            return null;
        }
        ClassSource target = hr.target();
        TypedSpec childRel = hr.rel();
        Set<String> extraParams = new LinkedHashSet<>();
        extraParams.add(target.rowVar());
        if (extraPred != null) {
            TypedSpec pb = inlineThis(extraPred.body().get(0),
                    extraPred.parameters().get(0), Map.of(),
                    read(target, target.classFqn()), target.classFqn(), node.property());
            var predFn = new Type.FunctionType(
                    List.of(new Type.Param(hr.targetRow(),
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ONE)),
                    new Type.Param(Type.Primitive.BOOLEAN,
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ONE));
            childRel = new TypedFilter(childRel,
                    new TypedLambda(List.of(target.rowVar()), List.of(pb),
                            new ExprType(predFn,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE)),
                    childRel.info(), TypedFilter.Stamp.NONE /* child correlation; equality kind is push 10 */);
            extraParams.add(extraPred.parameters().get(0));
        }
        boolean toMany = !(d.multiplicity()
                instanceof com.legend.compiler.element.type
                        .Multiplicity.Bounded bm
                && Integer.valueOf(1).equals(bm.upper()));
        return childFromRel(target, childRel, extraParams, toMany, node,
                context, Map.of(), hr.inside().ofComputedObject());
    }

    /** β-inline NESTED derived-property calls inside a derived body
     * (qualifier-inside-qualifier): a user call with a single-statement
     * compilable body substitutes params for args, recursively
     * (depth-capped; a non-compilable callee keeps the call). */
    private TypedSpec inlineDerivedCalls(TypedSpec n, int depth) {
        if (depth > 8) {
            return n;
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedUserCall uc
                && uc.callee().body().isPresent()) {
            try {
                var cf2 = sources.compileSynthFn(uc.callee().qualifiedName());
                if (cf2.body().size() == 1 && cf2.signature().parameters()
                        .size() == uc.args().size()) {
                    Map<String, TypedSpec> binds =
                            new java.util.LinkedHashMap<>();
                    for (int i = 0; i < uc.args().size(); i++) {
                        binds.put(cf2.signature().parameters().get(i).name(),
                                inlineDerivedCalls(uc.args().get(i),
                                        depth + 1));
                    }
                    return inlineDerivedCalls(
                            substVars(cf2.body().get(0), binds), depth + 1);
                }
            } catch (RuntimeException notCompilable) {
                return n;
            }
            return n;
        }
        List<TypedSpec> kids = n.children();
        if (kids.isEmpty()) {
            return n;
        }
        List<TypedSpec> out = new ArrayList<>(kids.size());
        boolean changed = false;
        for (TypedSpec k : kids) {
            TypedSpec r = inlineDerivedCalls(k, depth);
            changed |= r != k;
            out.add(r);
        }
        return changed ? n.withChildren(out) : n;
    }

    /** The chained-hop derived child: secondHop's target correlated to the
     * parent through an EXISTS over firstHop's relation — parent↔firstHop via the
     * first association join, firstHop↔child via the second, the mid filter
     * substituted through firstHop's bindings (engine: nested per-hop join
     * chain; the EXISTS form is the [0..1]-safe emission). */
    private TypedSerializeGraph.@com.legend.base.Nullable Child chainedDerivedChild(
            ClassSource cs, TypedGraphTree node, StoreResolver.Context context,
            String parentRowVar, Type.RelationType parentRowType,
            String firstHop, @com.legend.base.Nullable TypedLambda midPred, String secondHop,
            com.legend.compiler.element.Property.Derived d, String thisVar) {
        HopJoin j1 = hopJoin(temporal, cs, firstHop, context);
        HopJoin j2 = j1 == null ? null : hopJoin(j1.inside(), j1.target(), secondHop, context);
        if (j1 == null || j2 == null) {
            return null;
        }
        ClassSource mid = j1.target();
        ClassSource target = j2.target();
        Type.RelationType midRow = j1.targetRow();
        Type.RelationType targetRow = j2.targetRow();
        TypedLambda c1 = j1.cond();
        TypedLambda c2 = j2.cond();
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        // FRESH row vars — source row-var names collide across hops
        // (both 'row'); every substitution below is single-key sequential
        String midName = "_r" + freshVar.getAsInt();
        String tName = "_r" + freshVar.getAsInt();
        TypedSpec midRead = new TypedVariable(midName,
                new ExprType(midRow, one));
        TypedSpec parentRead = new TypedVariable(parentRowVar,
                new ExprType(parentRowType, one));
        // MID-relation conjuncts (parent correlation + the body's own
        // filter) ride the mid relation's OWN filter — the exists
        // lambda keeps ONLY the mid<->child link, so the exists
        // emission chooser sees exactly one cross-row predicate
        List<TypedSpec> midConj = new ArrayList<>();
        TypedSpec userConj = null;
        for (TypedSpec cb : c1.body()) {
            TypedSpec b = Pipelines.rewriteRowReads(cb,
                    c1.parameters().get(0), Map.of(), Set.of(),
                    v -> parentRead);
            b = substVars(b, Map.of(c1.parameters().get(1), midRead));
            midConj.add(b);
        }
        if (midPred != null) {
            // the predicate reads BOTH rows: the mid instance through
            // mid's bindings, then $this through the PARENT's bindings
            TypedSpec mb = inlineThis(midPred.body().get(0),
                    midPred.parameters().get(0), Map.of(), read(mid, mid.classFqn()),
                    mid.classFqn(), node.property());
            mb = substVars(mb, Map.of(mid.rowVar(), midRead));
            mb = inlineThis(mb, thisVar, Map.of(), read(cs, cs.classFqn()),
                    cs.classFqn(), node.property());
            mb = substVars(mb, Map.of(cs.rowVar(), parentRead));
            userConj = mb;
        }
        var midFn = new Type.FunctionType(
                List.of(new Type.Param(midRow, one)),
                new Type.Param(Type.Primitive.BOOLEAN, one));
        // LAYERED filters (the Substitution membership idiom): the USER
        // predicate (midPred) keeps ordinary pure equality in its own
        // NONE-stamped layer; the mapping-join correlation conjuncts ride
        // a CORRELATION-stamped layer (verbatim '=' — engine @join
        // semantics; the deleted per-conjunct toOne wraps were the old,
        // type-lying spelling of the same split)
        TypedSpec midBase = j1.targetPipeline();
        if (userConj != null) {
            midBase = new TypedFilter(midBase,
                    new TypedLambda(List.of(midName), List.of(userConj),
                            new ExprType(midFn, one)),
                    midBase.info(), TypedFilter.Stamp.NONE /* user conjunct */);
        }
        TypedSpec midRel = new TypedFilter(midBase,
                new TypedLambda(List.of(midName), List.of(andFold(midConj)),
                        new ExprType(midFn, one)),
                midBase.info(), TypedFilter.Stamp.CORRELATION);
        List<TypedSpec> conj = new ArrayList<>();
        for (TypedSpec cb : c2.body()) {
            TypedSpec b = substVars(cb,
                    Map.of(c2.parameters().get(0), midRead));
            b = substVars(b, Map.of(c2.parameters().get(1),
                    new TypedVariable(tName, new ExprType(targetRow, one))));
            conj.add(b);
        }
        var existsFn = new Type.FunctionType(
                List.of(new Type.Param(midRow, one)),
                new Type.Param(Type.Primitive.BOOLEAN, one));
        TypedSpec existsCall = new TypedNativeCall(existsCallee(),
                List.of(midRel,
                        new TypedLambda(List.of(midName),
                                List.of(andFold(conj)),
                                new ExprType(existsFn, one))),
                new ExprType(Type.Primitive.BOOLEAN, one));
        var childFn = new Type.FunctionType(
                List.of(new Type.Param(targetRow, one)),
                new Type.Param(Type.Primitive.BOOLEAN, one));
        TypedSpec childRel = new TypedFilter(j2.targetPipeline(),
                new TypedLambda(List.of(tName), List.of(existsCall),
                        new ExprType(childFn, one)),
                j2.targetPipeline().info(), TypedFilter.Stamp.CORRELATION);
        Set<String> extraParams = new LinkedHashSet<>();
        extraParams.add(tName);
        extraParams.add(midName);
        boolean toMany = !(d.multiplicity()
                instanceof com.legend.compiler.element.type
                        .Multiplicity.Bounded bm
                && Integer.valueOf(1).equals(bm.upper()));
        return childFromRel(target, childRel, extraParams, toMany, node,
                context, Map.of(), j2.inside().ofComputedObject());
    }

    private record HopJoin(ClassSource target, TypedSpec targetPipeline,
            Type.RelationType targetRow, TypedLambda cond, TemporalFrame inside) {
    }

    /** ONE navigation hop resolved to (target, pipeline, row, condition)
     * — association ends AND join-slot-backed class properties (the two
     * navHeadRelation arms, hop-composable). Null when neither resolves. */
    private @com.legend.base.Nullable HopJoin hopJoin(TemporalFrame at, ClassSource src, String prop,
            StoreResolver.Context context) {
        requireMappedByEachSet(src, src.classFqn(), prop, src.bindings().get(prop));
        try {
            var aj = assocMaterial.associationJoin(at, src, prop,
                    context, /*forExists*/ true);
            if (aj != null && aj.condition() != null) {
                return new HopJoin(aj.target(), aj.targetPipeline(),
                        aj.targetRow(), aj.condition(), at.nestedFrame(aj.target().classFqn(), prop));
            }
        } catch (RuntimeException notAnAssoc) {
            // fall through to the slot route
        }
        TypedSpec bindingRead = src.bindings().get(prop);
        String alias = prop;
        var ow = bindingRead == null ? null
                : com.legend.resolver.Substitution.otherwiseOf(bindingRead);
        if (ow != null) {
            bindingRead = ow.args().get(1);
        }
        bindingRead = bindingRead == null ? null
                : unwrapToOneFirst(bindingRead);
        if (bindingRead instanceof TypedPropertyAccess bpa
                && bpa.source() instanceof TypedVariable bv
                && bv.name().equals(src.rowVar())) {
            alias = bpa.property();
        }
        TypedNavigate nav = Pipelines.outerNavSteps(src.pipeline())
                .get(alias);
        if (nav == null
                || !(nav.target() instanceof TypedGetAll navGa)) {
            return null;
        }
        String rawTarget = navGa.classFqn();
        ClassSource target = stepTarget(src, nav, context);
        Pipelines.Materialized cMat = Pipelines.materialize(
                target.pipeline(), Set.of(), rawTarget);
        TypedSpec targetPipeline = at.targetAt(src, target, prop, cMat, List.of(), Map.of());
        return new HopJoin(target, targetPipeline,
                Type.requireRelationSchema(targetPipeline.info().type()),
                nav.pairedPredicate().orElse(nav.predicate()), at.nestedFrame(target.classFqn(), prop));
    }

    /** Conjunction of predicate expressions — a multi-statement lambda
     * body keeps only its LAST statement (pure statement semantics), so
     * conjunct lists must AND-fold into one expression. */
    private TypedSpec andFold(List<TypedSpec> conj) {
        TypedSpec out = conj.get(0);
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        for (int i = 1; i < conj.size(); i++) {
            out = new TypedNativeCall(andCallee(),
                    List.of(out, conj.get(i)),
                    new ExprType(Type.Primitive.BOOLEAN, one));
        }
        return out;
    }

    private com.legend.compiler.element.TypedFunction andCallee() {
        var fns = ctx.findFunction("meta::pure::functions::boolean::and");
        if (fns.isEmpty()) {
            throw new IllegalStateException(
                    "resolver bug: no and registration");
        }
        return fns.get(0);
    }

    /** The registered exists overload — the chained-hop EXISTS emission. */
    private com.legend.compiler.element.TypedFunction existsCallee() {
        var fns = ctx.findFunction(
                "meta::pure::functions::collection::exists");
        if (fns.isEmpty()) {
            throw new IllegalStateException(
                    "resolver bug: no exists registration");
        }
        return fns.get(0);
    }

    /** The serialized key for a CLASS child: a child with no date
     * arguments over a milestoned target spells the RESOLVED context
     * date — the engine serializes the call with the propagated date
     * filled in ({@code synonyms(2023-10-15T00:00:00+0000)}), whether
     * {@code synonyms()} or {@code synonyms} was written: its JSON has
     * no mark for the parentheses (leg 8 step 2). */
    private String childKey(TypedGraphTree node, String childFqn) {
        if (node.alias() == null && node.args().isEmpty()) {
            MilestoningStrategy strat = temporal.temporalStrategy(childFqn);
            TypedSpec d = strat == null ? null
                    : temporal.rootContextDate(
                            strat != MilestoningStrategy.PROCESSING);
            if (d instanceof com.legend.compiler.spec.typed.TypedCDate cd) {
                // the context date as Pure writes it, as callKey writes a written one (census C06, 2026-12-03)
                return node.property() + "(%" + cd.value().canonicalText() + ")";
            }
        }
        return keyOf(node);
    }

    private TypedSerializeGraph.Child embeddedChild(ClassSource cs,
            TypedGraphTree node, TypedNewInstance ctor,
            StoreResolver.Context context, TypedSpec parentPipeline) {
        return embeddedChild(cs, node, ctor, context, parentPipeline, null);
    }

    private TypedSerializeGraph.Child embeddedChild(ClassSource cs,
            TypedGraphTree node, TypedNewInstance ctor,
            StoreResolver.Context context, TypedSpec parentPipeline,
            @com.legend.base.Nullable TypedSpec otherwiseFallback) {
        return embeddedChild(cs, cs.classFqn(), node, ctor, context,
                parentPipeline, otherwiseFallback);
    }

    /** {@code ownerFqn}: the class whose property {@code node} names — the
     *  PARENT'S class at the top level, the computed child class on
     *  nested recursion (study #22: it was computed then discarded, so
     *  nested embedded children resolved against the wrong class). */
    private TypedSerializeGraph.Child embeddedChild(ClassSource cs,
            String ownerFqn, TypedGraphTree node, TypedNewInstance ctor,
            StoreResolver.Context context, TypedSpec parentPipeline,
            @com.legend.base.Nullable TypedSpec otherwiseFallback) {
        DocumentInstance.notWhole(ctor, node.property());
        var prop = ctx.findProperty(ownerFqn, node.property())
                .orElseThrow(() -> new IllegalStateException(
                        "resolver bug: graph child '" + node.property()
                        + "' is not a property of '" + ownerFqn + "'"));
        String childClass = Type.asClassType(prop.type()) instanceof Type.ClassType cc
                ? cc.fqn() : ownerFqn;
        if (checked != null) {
            throw new NotImplementedException(CatalogFeature.GRAPH_FETCH,
                    "a checked graph fetch of the embedded '" + node.property()
                    + "' of '" + ownerFqn + "', which has constraints of its own");
        }
        List<TypedGraphTree> want = node.children().isEmpty()
                ? ctor.properties().keySet().stream()
                        .map(k -> new TypedGraphTree(k, List.of()))
                        .toList()
                : node.children();
        Type.RelationType rowT = Type.requireRelationSchema(parentPipeline.info().type());
        var rowInfo = new ExprType(rowT,
                com.legend.compiler.element.type.Multiplicity.Bounded.ONE);
        List<TypedFuncCol> leaves = new ArrayList<>();
        List<TypedSerializeGraph.Child> nested = new ArrayList<>();
        GraphEmission inside = at(temporal.nestedFrame(childClass, node.property()), checked);
        for (TypedGraphTree c : want) {
            if (c.value() != null) {
                if (ownObject(c.value())) {
                    nested.add(ofTheRow(c, embeddedChild(cs, ownerFqn, new TypedGraphTree(node.property(), c.children(),
                            null, node.args(), node.sweep(), null, null, c.valueClass(), c.rules(),
                            TypedGraphTree.Place.VALUE), ctor, context, parentPipeline, otherwiseFallback).node()));
                } else {
                    held(c, leaves, nested);
                }
                continue;
            }
            TypedSpec e = ctor.properties().get(c.property());
            if (e == null && otherwiseFallback != null) {
                // OTHERWISE per-leaf dispatch (map §6 / V1 §D.5): a leaf
                // MISSING from the embedded partial reads through the
                // FALLBACK join target — a correlated scalar subquery,
                // never a silent null
                HeadRel hr = navHeadRelation(
                        frame(cs, null, context, cs.rowVar(), rowT),
                        otherwiseFallback, cs.rowVar());
                TypedSpec fb = hr == null ? null
                        : hr.target().bindings().get(c.property());
                if (fb != null
                        && !(Type.asClassType(fb.info().type()) instanceof Type.ClassType)) {
                    var hr2 = java.util.Objects.requireNonNull(hr, "hr");
                    e = scalarLeafSubquery(hr2.rel(), hr2.target().rowVar(),
                            hr2.targetRow(), c.property(), fb);
                }
            }
            if (e == null) {
                // ASSOCIATION child of the EMBEDDED class (the inline-
                // embedded set's association mapping): the embedded node
                // shares the parent's row — the association correlates
                // against it (correlatedGraphChild rewrites the source
                // param onto the parent row var; same-table sets align)
                var embAssoc = ctx.findAssociationOf(childClass,
                        c.property());
                if (embAssoc.isPresent()) {
                    ClassSource embSrc = sources.get(cs.mappingFqn(), childClass, cs.context());
                    nested.add(inside.of(childClass, c, null).associationChild(embSrc, c, context,
                            cs.rowVar(), rowT));
                    continue;
                }
                // DERIVED property of the EMBEDDED class: the lifted body
                // inlines against the ctor's bindings — parent-row exprs,
                // same machinery as top-level qualifier leaves (task #78)
                TypedSpec dv = derivedLeaf(ctor.properties(), childClass, c);
                if (dv != null) {
                    var dFn2 = new Type.FunctionType(
                            List.of(new Type.Param(rowT,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE)),
                            new Type.Param(dv.info().type(),
                                    leafMultiplicity(childClass, c, dv)));
                    leaves.add(new TypedFuncCol(c.alias() != null
                            ? c.alias() : callKey(c),
                            new TypedLambda(List.of(cs.rowVar()),
                                    List.of(dv),
                                    new ExprType(dFn2,
                                            com.legend.compiler.element.type
                                                    .Multiplicity.Bounded
                                                    .ONE))));
                    continue;
                }
                throw new MappingResolutionException("property '"
                        + c.property() + "' of embedded '" + node.property()
                        + "' on class '" + cs.classFqn()
                        + "' is not mapped in mapping '" + cs.mappingFqn()
                        + "' [otherwise fallback="
                        + (otherwiseFallback == null ? "ABSENT"
                                : otherwiseFallback.getClass().getSimpleName())
                        + "]", cs.classFqn());
            }
            TypedSpec ei = e;
            if (ei instanceof TypedNativeCall tc1 && tc1.args().size() == 1
                    && com.legend.builtin.Pure.isToOneCall(tc1.callee().qualifiedName())) {
                ei = tc1.args().get(0);
            }
            if (ei instanceof com.legend.compiler.spec.typed.TypedRefusal refused) {
                throw refused.atUse();
            }
            if (ei instanceof TypedNewInstance subCtor) {
                nested.add(inside.of(childClass, c, null).embeddedChild(cs, childClass, c, subCtor,
                        context, parentPipeline, null));
                continue;
            }
            if (Type.asClassType(ei.info().type()) instanceof Type.ClassType) {
                // JOIN property INSIDE the embedded ctor (firm(employees:
                // @firmEmployees)): the embedded node shares the PARENT's
                // row, so the slot child correlates against the parent —
                // the same navigate-slot route as a top-level child
                if (ei instanceof TypedPropertyAccess pa3
                        && pa3.source() instanceof TypedVariable v3
                        && v3.name().equals(cs.rowVar())) {
                    var nav3 = Pipelines.outerNavSteps(cs.pipeline())
                            .get(pa3.property());
                    if (nav3 != null) {
                        nested.add(inside.of(childClass, c, null).navSlotChild(cs, childClass, c, nav3,
                                null, context, cs.rowVar(), rowT));
                        continue;
                    }
                }
                throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "embedded graph child '"
                        + node.property() + "." + c.property()
                        + "' is class-typed through a non-ctor binding —"
                        + " not supported yet");
            }
            // a TO-MANY PRIMITIVE leaf reading a join slot (the Inline
            // splice's authorId: toString(@Book_Authorship | ...) over
            // String[*]): the inline read would take ONE joined row — the
            // engine serializes the AGGREGATED array
            TypedSerializeGraph.Child list = inside.primitiveArrayLeaf(cs, childClass, c, ei, cs.rowVar(), rowT);
            if (list != null) {
                nested.add(list);
                continue;
            }
            var lFn = new Type.FunctionType(
                    List.of(new Type.Param(rowT,
                            com.legend.compiler.element.type.Multiplicity
                                    .Bounded.ONE)),
                    new Type.Param(e.info().type(), leafMultiplicity(childClass, c, e)));
            leaves.add(new TypedFuncCol(keyOf(c),
                    new TypedLambda(List.of(cs.rowVar()), List.of(e),
                            new ExprType(lFn,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE))));
        }
        // INLINE child: the pipeline is a row-typing CARRIER only (the
        // envelope reads leaves off the PARENT base) — carry the parent's
        // MATERIALIZED pipeline, never the raw cs.pipeline() whose
        // undemanded navigate thunks still hold getAll (the embedded
        // family's join-inside-embedded shape tripped the escapee wall)
        // a TO-MANY embedded property serializes as an ARRAY around the
        // inline object (engine: "authors":[{...}])
        boolean many = !(prop.multiplicity()
                instanceof com.legend.compiler.element.type.Multiplicity
                        .Bounded pb
                && Integer.valueOf(1).equals(pb.upper()));
        TypedSerializeGraph nodeG = new TypedSerializeGraph(parentPipeline,
                cs.rowVar(), leaves, nested, many, false, node.valueClass() != null ? node.valueClass() : childClass,
                rowInfo, true);
        return new TypedSerializeGraph.Child(
                childKey(node, childClass), nodeG);
    }

    /** The INLINED typed body of a parameterless derived property, its
     * {@code $this} reads substituted to the class's row bindings —
     * null when the name is not a parameterless derived property. */
    private @com.legend.base.Nullable TypedSpec derivedLeaf(ClassSource cs, TypedGraphTree node,
            StoreResolver.Context context, String rowVar,
            Type.RelationType rowType) {
        return derivedLeaf(cs, cs.classFqn(), node, context, rowVar, rowType);
    }

    /** {@code ownerClassFqn}: the class DECLARING the derived property —
     * the source class, or the SUBTYPE inside a {@code ->subType(@X)}
     * patch (the body's {@code $this} reads still resolve through the
     * SOURCE's bindings: inherited navs live there; subtype-only stored
     * reads fall to the louder walls). */
    private @com.legend.base.Nullable TypedSpec derivedLeaf(ClassSource cs, String ownerClassFqn,
            TypedGraphTree node,
            StoreResolver.Context context, String rowVar,
            Type.RelationType rowType) {
        String prop = node.property();
        var p = ctx.findProperty(ownerClassFqn, prop).orElse(null);
        if (!(p instanceof com.legend.compiler.element.Property.Derived d)
                || d.parameters().size() != node.args().size()) {
            return null;
        }
        var cf = sources.compileSynthFn(d.bodyFunctionFqn());
        if (cf.body().size() == 1) {
            String thisVar = cf.signature().parameters().get(0).name();
            Map<String, TypedSpec> binds = new java.util.LinkedHashMap<>();
            for (int i = 0; i < node.args().size(); i++) {
                binds.put(cf.signature().parameters().get(i + 1).name(),
                        node.args().get(i));
            }
            TypedSpec inlined = substVars(cf.body().get(0), binds);
            TypedSpec nav = navLeafSubquery(cs, ownerClassFqn, inlined, thisVar,
                    context, rowVar, rowType);
            if (nav != null) {
                return nav;
            }
            TypedSpec aggN = navAggSubquery(cs, ownerClassFqn, inlined, thisVar,
                    context, rowVar, rowType);
            if (aggN != null) {
                return aggN;
            }
            // aggregates NESTED under arithmetic (average(...)*2.0):
            // rewrite each agg-over-nav subnode; when the rewrite consumed
            // every $this read, the remaining expression is plain scalar
            boolean[] hit = {false};
            TypedSpec rew = rewriteNavAggs(inlined, cs, ownerClassFqn, thisVar, context,
                    rowVar, rowType, hit);
            if (hit[0]) {
                Set<String> residual = new LinkedHashSet<>();
                Pipelines.collectVarReads(rew, thisVar, residual);
                if (residual.isEmpty()) {
                    return rew;
                }
            }
        }
        return derivedLeaf(read(cs, ownerClassFqn), cs.classFqn(), node,
                frame(cs, ownerClassFqn, context, rowVar, rowType));
    }

    /** A derived body that AGGREGATES a depth-1 navigation chain —
     * {@code $this.employees.age->average()}: the corr-filtered target
     * projects the leaf and the aggregate native wraps the RELATION — the
     * lowering renders a correlated scalar aggregate subquery (the T1.7
     * reducer catalog is the one membership test). Null when the shape
     * does not match (the inline route's louder walls take over). */
    private @com.legend.base.Nullable TypedSpec navAggSubquery(ClassSource cs, @com.legend.base.Nullable String over,
            TypedSpec body, String thisVar, StoreResolver.Context context,
            String parentRowVar, Type.RelationType parentRowType) {
        if (!(body instanceof TypedNativeCall agg && agg.args().size() == 1
                && com.legend.compiler.element.Reducers.isReducer(agg.callee()))) {
            return null;
        }
        TypedSpec chain = unwrapToOneFirst(agg.args().get(0));
        if (!(chain instanceof TypedPropertyAccess leaf)) {
            return null;
        }
        SubqueryEnv env = frame(cs, over, context, parentRowVar,
                parentRowType);
        HeadRel hr = navHeadRelation(env, leaf.source(), thisVar);
        if (hr == null) {
            return null;
        }
        TypedSpec leafBind = read(hr.target(), over(env, hr.target())).get(leaf.property());
        if (leafBind == null
                || Type.asClassType(leafBind.info().type()) instanceof Type.ClassType) {
            return null;
        }
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        var leafFn = new Type.FunctionType(
                List.of(new Type.Param(hr.targetRow(), one)),
                new Type.Param(leafBind.info().type(),
                        leafBind.info().multiplicity()));
        Type.RelationType oneCol = new Type.RelationType(List.of(
                new Type.Column(leaf.property(), leafBind.info().type(),
                        leafBind.info().multiplicity())));
        TypedSpec proj = new com.legend.compiler.spec.typed.TypedProject(
                hr.rel(),
                List.of(new TypedFuncCol(leaf.property(),
                        new TypedLambda(List.of(hr.target().rowVar()),
                                List.of(leafBind),
                                new ExprType(leafFn, one)))),
                new ExprType(Type.relation(oneCol),
                        com.legend.compiler.element.type
                                .Multiplicity.Bounded.ZERO_MANY));
        return agg.withChildren(List.of(proj));
    }

    /** Each maximal row-var-rooted navigation CHAIN sub-expression
     * ({@code $row.manager.firstName} — head alias unmaterialized)
     * replaced by {@link #navLeafSubquery}'s correlated scalar subquery;
     * materialized slots keep the prefixed-column path. */
    private TypedSpec rewriteNavChains(TypedSpec n, ClassSource cs,
            StoreResolver.Context context, String rowVar,
            Type.RelationType rowType, Map<String, String> slotPrefixes,
            boolean[] hit) {
        String head = chainHeadAlias(n, cs.rowVar());
        if (head != null && !slotPrefixes.containsKey(head)) {
            TypedSpec r = navLeafSubquery(cs, null, n, cs.rowVar(), context,
                    rowVar, rowType);
            if (r != null) {
                hit[0] = true;
                return r;
            }
        }
        return n.mapChildren(c -> rewriteNavChains(c, cs, context, rowVar,
                rowType, slotPrefixes, hit));
    }

    /** The FIRST property read off the row var when {@code n} is a
     * SCALAR-resulting access chain crossing at least one CLASS-typed
     * hop; null otherwise. */
    private @com.legend.base.Nullable String chainHeadAlias(TypedSpec n,
            String rowVar) {
        TypedSpec b = unwrapToOneFirst(n);
        if (!(b instanceof TypedPropertyAccess leaf)
                || Type.asClassType(leaf.info().type()) instanceof Type.ClassType) {
            return null;
        }
        TypedSpec cur = unwrapToOneFirst(leaf.source());
        boolean classHop = false;
        String head = null;
        while (true) {
            switch (cur) {
                case TypedPropertyAccess pa -> {
                    classHop |= Type.asClassType(pa.info().type()) instanceof Type.ClassType;
                    head = pa.property();
                    cur = unwrapToOneFirst(pa.source());
                }
                case com.legend.compiler.spec.typed.TypedMilestonedAccess ma -> {
                    classHop |= Type.asClassType(ma.info().type()) instanceof Type.ClassType;
                    head = ma.property();
                    cur = unwrapToOneFirst(ma.source());
                }
                case TypedVariable v -> {
                    return classHop && v.name().equals(rowVar) ? head : null;
                }
                default -> {
                    return null;
                }
            }
        }
    }

    private TypedSpec rewriteNavAggs(TypedSpec n, ClassSource cs, @com.legend.base.Nullable String over,
            String thisVar, StoreResolver.Context context, String rowVar,
            Type.RelationType rowType, boolean[] hit) {
        TypedSpec r = navAggSubquery(cs, over, n, thisVar, context, rowVar, rowType);
        if (r != null) {
            hit[0] = true;
            return r;
        }
        return n.mapChildren(c -> rewriteNavAggs(c, cs, over, thisVar, context,
                rowVar, rowType, hit));
    }

    /** The enclosing-frame material the inline route needs to fall back
     * to a CORRELATED SCALAR SUBQUERY for a navigation SUB-EXPRESSION
     * (map §7 contract 4: qualified properties are child computations).
     * Null on paths without a frame (embedded ctor leaves). */
    record SubqueryEnv(ClassSource cs, StoreResolver.Context context,
            String rowVar, Type.RelationType rowType, Map<String, TypedSpec> bindings,
            @com.legend.base.Nullable String over) {
    }

    /** {@code over}: the class whose expression reads through the frame, held to what the sets that make its objects
     *  map; null where a tree's own leaf reads. */
    private SubqueryEnv frame(ClassSource cs, @com.legend.base.Nullable String over, StoreResolver.Context context,
            String rowVar, Type.RelationType rowType) {
        return new SubqueryEnv(cs, context, rowVar, rowType, read(cs, over), over);
    }

    /** What an expression of {@code env}'s runs over at {@code target}: its every object. */
    private static @com.legend.base.Nullable String over(SubqueryEnv env, ClassSource target) {
        return env.over() == null ? null : target.classFqn();
    }

    /** A predicate over {@code target}'s elements in their row's terms, {@code row}: it may read the enclosing object
     *  too, whose own row may bear the same name as the target's, so the element's has a name of its own. */
    private record ElementPredicate(String row, TypedSpec body) {
    }

    private ElementPredicate elementPredicate(TypedLambda p, ClassSource target, Type.RelationType targetRow,
            Map<String, String> slotPrefixes, SubqueryEnv env, String thisVar, Map<String, TypedSpec> binds,
            String classFqn, String prop) {
        String row = "_r" + freshVar.getAsInt();
        TypedSpec rowRead = new TypedVariable(row, new ExprType(targetRow,
                com.legend.compiler.element.type.Multiplicity.Bounded.ONE));
        Set<String> stripped = new LinkedHashSet<>(Pipelines.slotAliases(target.pipeline()));
        stripped.removeAll(slotPrefixes.keySet());
        Map<String, TypedSpec> held = read(target, over(env, target));
        Map<String, TypedSpec> bindings = new Reads() {
            @Override
            public @com.legend.base.Nullable TypedSpec get(Object key) {
                TypedSpec b = held.get(key);
                if (b != null && Pipelines.referencesAliasOn(b, target.rowVar(), stripped)
                        && !(Type.asClassType(b.info().type()) instanceof Type.ClassType)) {
                    throw new NotImplementedException(CatalogFeature.GRAPH_FETCH,
                            "a predicate over '" + target.classFqn() + "' reads '" + key
                            + "', mapped through a join of the class's own");
                }
                return b == null ? null : Pipelines.rewriteRowReads(b, target.rowVar(), slotPrefixes, Set.of(),
                        v -> rowRead);
            }

            @Override
            void leaf(String property, String leaf) {
                if (held instanceof Reads reads) {
                    reads.leaf(property, leaf);
                }
            }
        };
        // and the parameter one no mapping's row bears
        String element = "_e" + freshVar.getAsInt();
        TypedSpec outer = inlineThis(renamed(p.body().get(0), p.parameters().get(0), element), thisVar, binds,
                env.bindings(), classFqn, prop, env);
        return new ElementPredicate(row, inlineThis(outer, element, Map.of(), bindings,
                target.classFqn(), prop,
                new SubqueryEnv(target, env.context(), row, targetRow, bindings, over(env, target))));
    }

    /** The sets of the stacked {@code cs} that make {@code over}'s objects, the rows its expressions run over. */
    private List<ClassSource> setsOf(ClassSource cs, @com.legend.base.Nullable String over) {
        List<ClassSource> sets = over == null ? null : sources.stackLeaves(cs);
        if (sets == null || over == null) {
            return List.of();
        }
        return over.equals(cs.classFqn()) ? sets
                : sets.stream().filter(s -> s.classFqn().equals(over) || ctx.isSubtype(s.classFqn(), over)).toList();
    }

    /** Refuses an expression's read of {@code property} where a set it runs over leaves it out: the set's rows have
     *  no value to read, and legend-engine fails there or answers from another set's row. */
    private void requireMappedByEachSet(ClassSource cs, @com.legend.base.Nullable String over, Object property,
            @com.legend.base.Nullable TypedSpec binding) {
        if (binding != null) {
            for (ClassSource set : setsOf(cs, over)) {
                if (!set.bindings().containsKey(property)) {
                    throw leftOut(cs, over, property, set);
                }
            }
        }
    }

    /** The same of {@code leaf}, a property of the embedded object {@code property} holds. */
    private void requireEmbeddedLeafMappedByEachSet(ClassSource cs, @com.legend.base.Nullable String over,
            String property, String leaf) {
        for (ClassSource set : setsOf(cs, over)) {
            TypedSpec held = set.bindings().get(property);
            if (held != null && unwrapToOneFirst(held) instanceof com.legend.compiler.spec.typed.TypedNewInstance object
                    && !object.properties().containsKey(leaf)) {
                throw leftOut(cs, over, property + "." + leaf, set);
            }
        }
    }

    private static LeftOut leftOut(ClassSource cs, @com.legend.base.Nullable String over,
            Object property, ClassSource set) {
        return new LeftOut(cs.merged() ? CatalogFeature.MERGE : CatalogFeature.SEVERAL_SETS,
                "an expression over '" + over + "' reads '" + property + "', which its set '" + set.setId()
                + "' does not map");
    }

    /** The refusal of a read one set leaves out: no other road reads it, so none takes it for a shape of its own. */
    private static final class LeftOut extends NotImplementedException {
        LeftOut(CatalogFeature feature, String message) {
            super(feature, message);
        }
    }

    /** A class source's bindings as an expression reads them: a property by {@link #get}, and by {@link #leaf} one
     *  inside the object a property embeds. */
    private abstract static class Reads extends java.util.AbstractMap<String, TypedSpec> {
        abstract void leaf(String property, String leaf);

        @Override
        public Set<Entry<String, TypedSpec>> entrySet() {
            throw new UnsupportedOperationException();
        }
    }

    /** {@code cs}'s bindings as an expression of {@code over} reads them: what each set it runs over maps. */
    private Map<String, TypedSpec> read(ClassSource cs, @com.legend.base.Nullable String over) {
        if (setsOf(cs, over).isEmpty()) {
            return cs.bindings();
        }
        return new Reads() {
            @Override
            public @com.legend.base.Nullable TypedSpec get(Object key) {
                TypedSpec b = cs.bindings().get(key);
                requireMappedByEachSet(cs, over, key, b);
                return b;
            }

            @Override
            void leaf(String property, String leaf) {
                requireEmbeddedLeafMappedByEachSet(cs, over, property, leaf);
            }
        };
    }

    private static TypedSpec renamed(TypedSpec n, String from, String to) {
        return switch (n) {
            case TypedVariable v when v.name().equals(from) -> new TypedVariable(to, v.info());
            case TypedLambda l when l.parameters().contains(from) -> l;
            default -> n.mapChildren(c -> renamed(c, from, to));
        };
    }

    /** {@code $this.<nav>->exists(e|p)} and {@code forAll} as the native over the correlated rows; null where the
     *  collection is no navigation off {@code $this}. Where {@code p} may have no value for an element, the first
     *  element that decides does: one that settles the answer, or one {@code p} has no value for, as Pure stops at a
     *  match or raises. */
    private @com.legend.base.Nullable TypedSpec quantified(TypedNativeCall q, SubqueryEnv env, String thisVar,
            Map<String, TypedSpec> binds, String classFqn, String prop) {
        if (!(Pure.AT_COLLECTION_EXISTS.contains(q.callee().id())
                    || Pure.AT_COLLECTION_FOR_ALL.contains(q.callee().id()))
                || q.args().size() != 2 || !(q.args().get(1) instanceof TypedLambda p)
                || p.parameters().size() != 1 || p.body().size() != 1
                || !containsVar(q.args().get(0), thisVar)) {
            return null;
        }
        HeadRel hr = navHeadRelation(env, q.args().get(0), thisVar, List.of(p));
        if (hr == null) {
            return chainedQuantifier(q, p) instanceof TypedNativeCall c
                    ? quantified(c, env, thisVar, binds, classFqn, prop) : null;
        }
        ElementPredicate element = elementPredicate(p, hr.target(), hr.targetRow(), hr.slotPrefixes(), env, thisVar,
                binds, classFqn, prop);
        String row = element.row();
        TypedSpec body = element.body();
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        var fn = new ExprType(new Type.FunctionType(List.of(new Type.Param(hr.targetRow(), one)),
                new Type.Param(Type.Primitive.BOOLEAN, one)), one);
        TypedSpec holds = q.withChildren(List.of(hr.rel(), new TypedLambda(List.of(row), List.of(body), fn)));
        if (alwaysHasValue(body)) {
            return holds;
        }
        var maybe = new ExprType(Type.Primitive.BOOLEAN, com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE);
        var bool = new ExprType(Type.Primitive.BOOLEAN, one);
        boolean exists = Pure.AT_COLLECTION_EXISTS.contains(q.callee().id());
        TypedSpec absent = new TypedNativeCall(nativeFn(Pure.IS_EMPTY__T_MANY), List.of(body.withInfo(maybe)), bool);
        TypedSpec settles = exists ? body : new TypedNativeCall(nativeFn(Pure.NOT__BOOLEAN_1), List.of(body), bool);
        TypedSpec deciding = new TypedFilter(hr.rel(), new TypedLambda(List.of(row), List.of(new TypedNativeCall(
                nativeFn(Pure.OR__BOOLEAN_1__BOOLEAN_1), List.of(absent, settles), bool)), fn), hr.rel().info(),
                TypedFilter.Stamp.NONE);
        return new com.legend.compiler.spec.typed.TypedIf(
                new TypedNativeCall(nativeFn(Pure.IS_EMPTY__T_MANY), List.of(deciding), bool),
                new com.legend.compiler.spec.typed.TypedCBoolean(!exists, bool),
                java.util.Optional.of(firstOf(deciding, hr, row, body.withInfo(maybe))), maybe);
    }

    /** {@code value} of one of {@code rel}'s rows, the first by primary key: they have no order of their own, and the
     *  constraint they decide is to say the same at every run. */
    private TypedSpec firstOf(TypedSpec rel, HeadRel hr, String row, TypedSpec value) {
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        List<com.legend.compiler.spec.typed.TypedSort.TypedSortKey> keys = new ArrayList<>();
        for (String pk : RelationalRootForm.primaryKeyColumns(hr.target().classFqn(), rel, hr.target().mappingFqn(),
                ctx, sources)) {
            hr.targetRow().columns().stream().map(Type.Column::name)
                    .filter(c -> c.equals(pk) || RelationalRootForm.stripQ(c).equals(pk)).findFirst()
                    .ifPresent(c -> keys.add(new com.legend.compiler.spec.typed.TypedSort.TypedSortKey(c, true, null)));
        }
        TypedSpec ordered = keys.isEmpty() ? rel
                : new com.legend.compiler.spec.typed.TypedSort(rel, keys, rel.info());
        Type.RelationType answer = new Type.RelationType(List.of(
                new Type.Column("v", value.info().type(), value.info().multiplicity())));
        var fn = new ExprType(new Type.FunctionType(List.of(new Type.Param(hr.targetRow(), one)),
                new Type.Param(value.info().type(), value.info().multiplicity())), one);
        TypedSpec values = new com.legend.compiler.spec.typed.TypedProject(ordered,
                List.of(new TypedFuncCol("v", new TypedLambda(List.of(row), List.of(value), fn))),
                new ExprType(Type.relation(answer), com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_MANY));
        return new com.legend.compiler.spec.typed.TypedLimit(values,
                new com.legend.compiler.spec.typed.TypedCInteger(1L, ExprType.one(Type.Primitive.INTEGER)),
                new ExprType(Type.relation(answer), com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE));
    }

    private static void propertiesRead(TypedSpec n, Set<String> out) {
        if (n instanceof TypedPropertyAccess pa) {
            out.add(pa.property());
        }
        n.children().forEach(c -> propertiesRead(c, out));
    }

    /** {@code $a.b.c->exists(e|p)} as {@code $a.b->exists(x|$x.c->exists(e|p))}, {@code forAll} alike; null for a
     *  collection of another shape. */
    private @com.legend.base.Nullable TypedSpec chainedQuantifier(TypedNativeCall q, TypedLambda p) {
        if (!(q.args().get(0) instanceof TypedPropertyAccess last)
                || last.source() instanceof TypedVariable
                || !(Type.asClassType(last.source().info().type()) instanceof Type.ClassType owner)) {
            return null;
        }
        String x = "_x" + freshVar.getAsInt();
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        TypedSpec inner = q.withChildren(List.of(new TypedPropertyAccess(
                new TypedVariable(x, new ExprType(owner, one)), last.property(), last.info()), p));
        return q.withChildren(List.of(last.source(), new TypedLambda(List.of(x), List.of(inner),
                new ExprType(new Type.FunctionType(List.of(new Type.Param(owner, one)),
                        new Type.Param(Type.Primitive.BOOLEAN, one)), one))));
    }

    /** Whether {@code n}, a Boolean, is true or false of every row, a column's null included. */
    private static boolean alwaysHasValue(TypedSpec n) {
        if (n instanceof com.legend.compiler.spec.typed.TypedCBoolean) {
            return true;
        }
        if (!(n instanceof TypedNativeCall c)) {
            return false;
        }
        var callee = c.callee().id();
        return CONNECTIVES.contains(callee) ? c.args().stream().allMatch(GraphEmission::alwaysHasValue)
                : TWO_VALUED.contains(callee);
    }

    private static final List<com.legend.model.FunctionId> CONNECTIVES = com.legend.model.FunctionId.all(
            Pure.AT_BOOLEAN_AND, Pure.AT_BOOLEAN_OR, Pure.AT_BOOLEAN_NOT);
    private static final List<com.legend.model.FunctionId> TWO_VALUED = com.legend.model.FunctionId.all(
            Pure.AT_COLLECTION_IS_EMPTY, Pure.AT_COLLECTION_IS_NOT_EMPTY, Pure.AT_COLLECTION_EXISTS,
            Pure.AT_COLLECTION_FOR_ALL);

    private com.legend.compiler.element.TypedFunction nativeFn(com.legend.model.NativeFunctionDefinition declared) {
        var id = com.legend.model.FunctionId.ofAll(declared);
        return ctx.findFunction(declared.qualifiedName()).stream().filter(f -> id.contains(f.id())).findFirst()
                .orElseThrow(() -> new IllegalStateException("resolver bug: no " + id + " registration"));
    }

    /** The corr-filtered TARGET RELATION for a navigation HEAD read off
     * {@code $this} — the shared spine of the qualifier-as-child-
     * computation emissions (scalar leaf subquery, emptiness). Null when
     * the head shape does not match. */
    private record HeadRel(ClassSource target, Type.RelationType targetRow,
            TypedSpec rel, Map<String, String> slotPrefixes, TemporalFrame inside) {
    }

    private @com.legend.base.Nullable HeadRel navHeadRelation(SubqueryEnv env, TypedSpec hop,
            String thisVar) {
        return navHeadRelation(env, hop, thisVar, List.of());
    }

    /** {@code elementReads}: what reads the elements, for the joins its properties are mapped through. */
    private @com.legend.base.Nullable HeadRel navHeadRelation(SubqueryEnv env, TypedSpec hop,
            String thisVar, List<TypedSpec> elementReads) {
        ClassSource cs = env.cs();
        StoreResolver.Context context = env.context();
        while (hop instanceof TypedNativeCall w && w.args().size() == 1
                && (com.legend.builtin.Pure.isToOneCall(w.callee().qualifiedName())
                    || w.callee().qualifiedName().equals(
                        "meta::pure::functions::collection::first"))) {
            hop = w.args().get(0);
        }
        // a FILTERED head ($this.employees->filter(e | …)->isNotEmpty(),
        // ->count()): the filter's predicate rides the correlated relation,
        // inlined through the target's bindings (the shape the scalar-leaf
        // path already serves); the head beneath it is the navigation
        TypedLambda headFilter = null;
        if (hop instanceof TypedFilter hf
                && hf.predicate().parameters().size() == 1
                && hf.predicate().body().size() == 1) {
            headFilter = hf.predicate();
            hop = hf.source();
            while (hop instanceof TypedNativeCall w && w.args().size() == 1
                    && (com.legend.builtin.Pure.isToOneCall(w.callee().qualifiedName())
                        || w.callee().qualifiedName().equals(
                            "meta::pure::functions::collection::first"))) {
                hop = w.args().get(0);
            }
        }
        String headProp;
        TemporalFrame tf = temporal;
        if (hop instanceof TypedPropertyAccess hpa
                && hpa.source() instanceof TypedVariable hv
                && hv.name().equals(thisVar)
                && Type.asClassType(hpa.info().type()) instanceof Type.ClassType) {
            headProp = hpa.property();
        } else if (hop instanceof com.legend.compiler.spec.typed
                        .TypedMilestonedAccess hma
                && hma.source() instanceof TypedVariable hv2
                && hv2.name().equals(thisVar)) {
            // a DATED head registers its dates as the head's temporal spec
            // (the same channel query-position property functions use).
            // Generated-date reads ($this.businessDate from the inlined
            // qualifier) NORMALIZE against the fetch's root context — the
            // literal date the local subquery can actually spell (the
            // cycle-71 nested-cursor rule; a dateless root keeps the raw
            // read and its honest lowering wall).
            headProp = hma.property();
            tf = temporal.withSpecs(Map.of(headProp, temporal.statedBy(hma)));
        } else {
            return null;
        }
        requireMappedByEachSet(cs, env.over(), headProp, cs.bindings().get(headProp));
        ClassSource target;
        TypedSpec targetPipeline;
        Type.RelationType targetRow;
        TypedLambda cond;
        Map<String, String> slotPrefixes = Map.of();
        AssociationJoins.AssocJoin aj = null;
        try {
            Set<String> read = new LinkedHashSet<>();
            elementReads.forEach(e -> propertiesRead(e, read));
            if (headFilter != null) {
                propertiesRead(headFilter, read);
            }
            aj = assocMaterial.associationJoin(tf, cs, headProp,
                    context, /*forExists*/ true, read);
        } catch (RuntimeException notAnAssoc) {
            aj = null;
        }
        if (aj != null) {
            target = aj.target();
            targetPipeline = aj.targetPipeline();
            targetRow = aj.targetRow();
            cond = aj.condition();
            slotPrefixes = aj.targetSlotPrefixes();
        } else {
            // NAVIGATE-SLOT-backed head (join PM): the slot's TypedNavigate
            // carries the raw target and the predicate — navSlotChild's
            // route, scalar-shaped
            TypedSpec bindingRead = cs.bindings().get(headProp);
            if (bindingRead == null) {
                // the OTHERWISE-fallback case: the hop IS the slot read
                // (an alias, not a class property — bindings has no entry)
                bindingRead = hop;
            }
            // an OTHERWISE-wrapped binding routes through its FALLBACK
            // read (the FK-join navigate; the embedded partial serves
            // only its own ctor leaves)
            var owN = com.legend.resolver.Substitution
                    .otherwiseOf(bindingRead);
            if (owN != null) {
                bindingRead = owN.args().get(1);
            }
            // conform-by-emission wrappers (toOne over the slot read) unwrap
            while (bindingRead instanceof TypedNativeCall bw
                    && bw.args().size() == 1
                    && (com.legend.builtin.Pure.isToOneCall(bw.callee().qualifiedName())
                        || bw.callee().qualifiedName().equals(
                            "meta::pure::functions::collection::first"))) {
                bindingRead = bw.args().get(0);
            }
            TypedNavigate nav = null;
            if (bindingRead instanceof TypedPropertyAccess bpa
                    && bpa.source() instanceof TypedVariable bvv
                    && bvv.name().equals(cs.rowVar())) {
                nav = Pipelines.outerNavSteps(cs.pipeline()).get(bpa.property());
            }
            if (nav == null) {
                return null;
            }
            String rawTarget = ((TypedGetAll) nav.target()).classFqn();
            target = stepTarget(cs, nav, context);
            Pipelines.Materialized cMat = Pipelines.materialize(
                    target.pipeline(), Set.of(), rawTarget);
            cond = nav.pairedPredicate().orElse(nav.predicate());
            targetPipeline = StackBuilder.demandForCondition(
                    tf.targetAt(cs, target, headProp, cMat, List.of(), Map.of()), cond, 1);
            targetRow = Type.requireRelationSchema(targetPipeline.info().type());
        }
        String pVar = java.util.Objects.requireNonNull(cond, "cond").parameters().get(0);
        String tVar = cond.parameters().get(1);
        List<TypedSpec> corrBody = cond.body().stream().map(cb ->
                Pipelines.rewriteRowReads(cb, pVar, Map.of(), Set.of(),
                        v -> new TypedVariable(env.rowVar(),
                                new ExprType(env.rowType(),
                                        com.legend.compiler.element.type
                                                .Multiplicity.Bounded.ONE))))
                .toList();
        var boolFn = new Type.FunctionType(
                List.of(new Type.Param(targetRow,
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                new Type.Param(Type.Primitive.BOOLEAN,
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE));
        // conjuncts AND-fold: a multi-statement lambda body keeps only
        // its LAST statement (the chained-hop lesson — a compound join
        // condition would silently drop all but one equality)
        TypedLambda corr = new TypedLambda(List.of(tVar),
                List.of(andFold(corrBody)),
                new ExprType(boolFn,
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE));
        TypedSpec rel = new TypedFilter(targetPipeline, corr, targetPipeline.info(),
                TypedFilter.Stamp.CORRELATION);
        if (headFilter != null) {
            // the user's own predicate over the element, inlined through the
            // target's bindings — an ordinary filter (null-safe `==` and
            // all), never the correlation stamp
            ElementPredicate element = containsVar(headFilter, thisVar) || !slotPrefixes.isEmpty()
                    ? elementPredicate(headFilter, target, targetRow, slotPrefixes, env, thisVar, Map.of(), cs.classFqn(), headProp)
                    : new ElementPredicate(target.rowVar(), inlineThis(headFilter.body().get(0),
                            headFilter.parameters().get(0), Map.of(), read(target, over(env, target)),
                            target.classFqn(), headProp,
                            frame(target, over(env, target), context, target.rowVar(), targetRow)));
            rel = new TypedFilter(rel,
                    new TypedLambda(List.of(element.row()), List.of(element.body()),
                            new ExprType(boolFn,
                                    com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                    rel.info(), TypedFilter.Stamp.NONE /* child correlation; equality kind is push 10 */);
        }
        return new HeadRel(target, targetRow, rel, slotPrefixes, tf.nestedFrame(target.classFqn(), headProp));
    }

    /**
     * A derived body that is a DEPTH-1 NAVIGATION with a scalar leaf —
     * {@code $this.assoc.leaf} behind optional toOne/first wrappers —
     * emits as the fnlr encoding: the target pipeline filtered by the
     * oriented association condition (parent reads freed onto the
     * enclosing row var), projecting the leaf binding, LIMIT 1 — the
     * lowerer renders a relation in scalar position as a correlated
     * scalar subquery. Null when the shape does not match (the inline
     * route and its louder walls take over).
     */
    private @com.legend.base.Nullable TypedSpec navLeafSubquery(ClassSource cs, @com.legend.base.Nullable String over,
            TypedSpec body, String thisVar, StoreResolver.Context context, String parentRowVar,
            Type.RelationType parentRowType) {
        TypedSpec b = body;
        while (b instanceof TypedNativeCall w && w.args().size() == 1
                && (com.legend.builtin.Pure.isToOneCall(w.callee().qualifiedName())
                    || w.callee().qualifiedName().equals(
                        "meta::pure::functions::collection::first"))) {
            b = w.args().get(0);
        }
        if (!(b instanceof TypedPropertyAccess leaf)) {
            return null;
        }
        TypedSpec hop = leaf.source();
        while (hop instanceof TypedNativeCall w2 && w2.args().size() == 1
                && (com.legend.builtin.Pure.isToOneCall(w2.callee().qualifiedName())
                    || w2.callee().qualifiedName().equals(
                        "meta::pure::functions::collection::first"))) {
            hop = w2.args().get(0);
        }
        // a NESTED $prop$ qualifier CALL β-inlines here (compileSynthFn
        // keeps user calls: $this.synonymByType(CUSIP) arrives as a
        // TypedUserCall whose callee body is the filter shape below)
        if (hop instanceof com.legend.compiler.spec.typed.TypedUserCall uc
                && uc.callee().qualifiedName().contains("$prop$")) {
            var ccf = sources.compileSynthFn(uc.callee().qualifiedName());
            if (ccf.body().size() == 1
                    && ccf.signature().parameters().size() == uc.args().size()) {
                Map<String, TypedSpec> sub = new java.util.LinkedHashMap<>();
                for (int i = 0; i < uc.args().size(); i++) {
                    sub.put(ccf.signature().parameters().get(i).name(),
                            uc.args().get(i));
                }
                hop = substVars(ccf.body().get(0), sub);
                while (hop instanceof TypedNativeCall w4
                        && w4.args().size() == 1
                        && (com.legend.builtin.Pure.isToOneCall(w4.callee().qualifiedName())
                            || w4.callee().qualifiedName().equals(
                                "meta::pure::functions::collection::first"))) {
                    hop = w4.args().get(0);
                }
            }
        }
        // a FILTERED head (the qualifier-calls-qualifier inline:
        // toOne(filter($this.synonyms, pred)).name) carries its predicate
        // into the subquery, substituted through the TARGET's bindings
        TypedLambda extraPred = null;
        if (hop instanceof TypedFilter hf
                && hf.predicate().parameters().size() == 1
                && hf.predicate().body().size() == 1) {
            TypedSpec inner = hf.source();
            while (inner instanceof TypedNativeCall w3 && w3.args().size() == 1
                    && (com.legend.builtin.Pure.isToOneCall(w3.callee().qualifiedName())
                        || w3.callee().qualifiedName().equals(
                            "meta::pure::functions::collection::first"))) {
                inner = w3.args().get(0);
            }
            extraPred = hf.predicate();
            hop = inner;
        }
        SubqueryEnv env = frame(cs, over, context,
                parentRowVar, parentRowType);
        HeadRel hr = navHeadRelation(env, hop, thisVar);
        if (hr == null) {
            // DEPTH-2+ chain ($this.classification(bd).exchange(d).name,
            // $row.manager.manager.manager.firstName): peel the FIRST hop
            // off the var to its frame, rebuild the REMAINING chain over
            // the frame's row and recurse — each hop nests one correlated
            // subquery (the engine chains the joins; nesting keeps each
            // hop's window on its own alias)
            java.util.List<TypedSpec> steps = new ArrayList<>();
            TypedSpec walk = hop;
            while (true) {
                TypedSpec w = unwrapToOneFirst(walk);
                if (w instanceof TypedPropertyAccess wp) {
                    steps.add(w);
                    walk = wp.source();
                } else if (w instanceof com.legend.compiler.spec.typed
                        .TypedMilestonedAccess wm) {
                    steps.add(w);
                    walk = wm.source();
                } else {
                    break;
                }
            }
            if (steps.size() < 2 || !(unwrapToOneFirst(walk)
                    instanceof TypedVariable wv
                    && wv.name().equals(thisVar))) {
                return null;
            }
            HeadRel ih = navHeadRelation(env,
                    steps.get(steps.size() - 1), thisVar);
            if (ih == null) {
                return null;
            }
            String iVar = ih.target().rowVar();
            TypedSpec rebuilt = new TypedVariable(iVar,
                    new ExprType(ih.targetRow(),
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ONE));
            for (int si = steps.size() - 2; si >= 0; si--) {
                rebuilt = switch (steps.get(si)) {
                    case TypedPropertyAccess hp -> new TypedPropertyAccess(
                            rebuilt, hp.property(), hp.info());
                    case com.legend.compiler.spec.typed.TypedMilestonedAccess hm ->
                            new com.legend.compiler.spec.typed.TypedMilestonedAccess(
                                    rebuilt, hm.property(), hm.dates(),
                                    hm.sweep(), hm.info());
                    default -> throw new IllegalStateException(
                            "resolver bug: non-access chain step");
                };
            }
            TypedSpec nested = navLeafSubquery(ih.target(), over(env, ih.target()),
                    new TypedPropertyAccess(rebuilt,
                            leaf.property(), leaf.info()),
                    iVar, context, iVar, ih.targetRow());
            if (nested == null) {
                return null;
            }
            var nFn = new Type.FunctionType(
                    List.of(new Type.Param(ih.targetRow(),
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ONE)),
                    new Type.Param(leaf.info().type(),
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ZERO_ONE));
            Type.RelationType nCol = new Type.RelationType(List.of(
                    new Type.Column(leaf.property(), leaf.info().type(),
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ZERO_ONE)));
            TypedSpec nProj = new com.legend.compiler.spec.typed.TypedProject(
                    ih.rel(),
                    List.of(new TypedFuncCol(leaf.property(),
                            new TypedLambda(List.of(iVar), List.of(nested),
                                    new ExprType(nFn,
                                            com.legend.compiler.element.type
                                                    .Multiplicity.Bounded.ONE)))),
                    new ExprType(Type.relation(nCol),
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ZERO_MANY));
            return new com.legend.compiler.spec.typed.TypedLimit(nProj,
                    new com.legend.compiler.spec.typed.TypedCInteger(1L,
                            ExprType.one(Type.Primitive.INTEGER)),
                    new ExprType(Type.relation(nCol),
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ZERO_ONE));
        }
        ClassSource target = hr.target();
        Type.RelationType targetRow = hr.targetRow();
        TypedSpec leafBind = read(target, over(env, target)).get(leaf.property());
        if (leafBind == null
                || Type.asClassType(leafBind.info().type()) instanceof Type.ClassType) {
            return null;
        }
        TypedSpec rel = hr.rel();
        if (extraPred != null) {
            TypedSpec pb;
            try {
                pb = inlineThis(extraPred.body().get(0),
                        extraPred.parameters().get(0), Map.of(),
                        read(target, over(env, target)), target.classFqn(),
                        leaf.property());
            } catch (LeftOut refused) {
                throw refused;
            } catch (NotImplementedException unsupported) {
                return null;   // the inline route's louder wall takes over
            }
            var predFn = new Type.FunctionType(
                    List.of(new Type.Param(targetRow,
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ONE)),
                    new Type.Param(Type.Primitive.BOOLEAN,
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ONE));
            rel = new TypedFilter(rel,
                    new TypedLambda(List.of(target.rowVar()),
                            List.of(pb), new ExprType(predFn,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE)),
                    rel.info(), TypedFilter.Stamp.NONE /* child correlation; equality kind is push 10 */);
        }
        return scalarLeafSubquery(rel, target.rowVar(), targetRow,
                leaf.property(), leafBind);
    }

    /** The [0..1] scalar-subquery tail shared by the nav-leaf and
     * otherwise-fallback emissions: project ONE leaf column over the
     * corr-filtered relation, DEDUPED — the ENGINE's graph-fetch
     * discipline (D6, witness graphFetchCommon.pure:163: distinct=true
     * + hard-fail; no row-cap vocabulary exists in the reference).
     * Identical rows collapse; genuinely-multiple distinct values hit
     * the backend's own more-than-one-row subquery error. The old
     * {@code LIMIT 1} (commented "pure toOne semantics" — wrong on any
     * lane, pure raises on 2) silently picked a winner in the case the
     * engine treats as fatal AND suppressed that free backend check. */
    static TypedSpec scalarLeafSubquery(TypedSpec rel, String rowVar,
            Type.RelationType targetRow, String leafName, TypedSpec leafBind) {
        var leafFn = new Type.FunctionType(
                List.of(new Type.Param(targetRow,
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                new Type.Param(leafBind.info().type(),
                        leafBind.info().multiplicity()));
        Type.RelationType oneCol = new Type.RelationType(List.of(
                new Type.Column(leafName, leafBind.info().type(),
                        leafBind.info().multiplicity())));
        TypedSpec proj = new com.legend.compiler.spec.typed.TypedProject(rel,
                List.of(new TypedFuncCol(leafName,
                        new TypedLambda(List.of(rowVar),
                                List.of(leafBind),
                                new ExprType(leafFn,
                                        com.legend.compiler.element.type
                                                .Multiplicity.Bounded.ONE)))),
                new ExprType(Type.relation(oneCol),
                        com.legend.compiler.element.type
                                .Multiplicity.Bounded.ZERO_MANY));
        return new com.legend.compiler.spec.typed.TypedDistinct(proj,
                List.of(),
                new ExprType(Type.relation(oneCol),
                        com.legend.compiler.element.type
                                .Multiplicity.Bounded.ZERO_ONE));
    }

    private @com.legend.base.Nullable TypedSpec derivedLeaf(Map<String, TypedSpec> bindings,
            String classFqn, TypedGraphTree node) {
        return derivedLeaf(bindings, classFqn, node, null);
    }

    private @com.legend.base.Nullable TypedSpec derivedLeaf(Map<String, TypedSpec> bindings,
            String classFqn, TypedGraphTree node, @com.legend.base.Nullable SubqueryEnv env) {
        String prop = node.property();
        var p = ctx.findProperty(classFqn, prop).orElse(null);
        if (!(p instanceof com.legend.compiler.element.Property.Derived d)
                || d.parameters().size() != node.args().size()) {
            return null;
        }
        var cf = sources.compileSynthFn(d.bodyFunctionFqn());
        if (cf.body().size() != 1) {
            throw new NotImplementedException(CatalogFeature.DERIVED_PROPERTY, "derived graph leaf '" + prop
                    + "' has a multi-statement body — not supported yet");
        }
        // lifted signature = (this, <declared params>...) — call args
        // bind positionally after $this (tree args are typed literals)
        String thisVar = cf.signature().parameters().get(0).name();
        Map<String, TypedSpec> binds = new java.util.LinkedHashMap<>();
        for (int i = 0; i < node.args().size(); i++) {
            binds.put(cf.signature().parameters().get(i + 1).name(),
                    node.args().get(i));
        }
        return inlineThis(cf.body().get(0), thisVar, binds, bindings,
                classFqn, prop, env);
    }

    /** Substitute {@code $this.<stored>} reads with the row bindings.
     * Rebuild arms cover the expression shapes derived bodies produce;
     * an UNHANDLED node still CONTAINING {@code $this} throws loud —
     * never silent (an unreplaced var would only error later at the
     * lowering, far from its cause). */
    /** toOne/first wrappers drop for SHAPE matching (the value they wrap
     * is the read). */
    private static TypedSpec unwrapToOneFirst(TypedSpec v) {
        while (v instanceof TypedNativeCall w && w.args().size() == 1
                && (com.legend.builtin.Pure.isToOneCall(w.callee().qualifiedName())
                    || w.callee().qualifiedName().equals(
                        "meta::pure::functions::collection::first"))) {
            v = w.args().get(0);
        }
        return v;
    }

    private TypedSpec inlineThis(TypedSpec n, String thisVar,
            Map<String, TypedSpec> binds, Map<String, TypedSpec> bindings,
            String classFqn, String prop) {
        return inlineThis(n, thisVar, binds, bindings, classFqn, prop, null);
    }

    private TypedSpec inlineThis(TypedSpec n, String thisVar,
            Map<String, TypedSpec> binds, Map<String, TypedSpec> bindings,
            String classFqn, String prop, @com.legend.base.Nullable SubqueryEnv env) {
        if (n instanceof TypedVariable bv && binds.containsKey(bv.name())) {
            return binds.get(bv.name());
        }
        // EMBEDDED mid-hop ($this.address.name where 'address' binds to
        // an embedded ctor): the leaf is the ctor's own sub-binding — a
        // parent-row read, no join (the engine's embedded per-leaf rule)
        TypedSpec eSrc = n instanceof TypedPropertyAccess epa0
                ? unwrapToOneFirst(epa0.source()) : null;
        if (n instanceof TypedPropertyAccess epa
                && eSrc instanceof TypedPropertyAccess mid
                && mid.source() instanceof TypedVariable emv
                && emv.name().equals(thisVar)) {
            TypedSpec mb = bindings.get(mid.property());
            while (mb instanceof TypedNativeCall mw && mw.args().size() == 1
                    && (com.legend.builtin.Pure.isToOneCall(mw.callee().qualifiedName())
                        || mw.callee().qualifiedName().equals(
                            "meta::pure::functions::collection::first"))) {
                mb = mw.args().get(0);
            }
            if (mb instanceof com.legend.compiler.spec.typed
                    .TypedNewInstance eni) {
                if (bindings instanceof Reads reads) {
                    reads.leaf(mid.property(), epa.property());
                }
                TypedSpec lb = eni.properties().get(epa.property());
                if (lb != null
                        && !(Type.asClassType(lb.info().type()) instanceof Type.ClassType)) {
                    return lb;
                }
            }
        }
        if (n instanceof TypedPropertyAccess pa
                && pa.source() instanceof TypedVariable v
                && v.name().equals(thisVar)) {
            TypedSpec b = bindings.get(pa.property());
            if (b == null || Type.asClassType(b.info().type()) instanceof Type.ClassType) {
                throw new NotImplementedException(CatalogFeature.DERIVED_PROPERTY, "derived graph leaf '"
                        + prop + "' reads '" + pa.property() + "' which is "
                        + (b == null ? "not a stored binding"
                                : "class-typed (navigation)")
                        + " on '" + classFqn + "' — only same-class"
                        + " stored reads inline yet");
            }
            return b;
        }
        if (n instanceof TypedVariable v && v.name().equals(thisVar)) {
            throw new NotImplementedException(CatalogFeature.DERIVED_PROPERTY, "derived graph leaf '" + prop
                    + "' uses $" + thisVar + " as a whole value —"
                    + " not supported yet");
        }
        // EMPTINESS over a navigation head ($this.assoc->isEmpty()): the
        // corr-filtered target relation feeds the emptiness native — the
        // §133 lowering renders [NOT] EXISTS (engine qualifier goldens)
        if (env != null && n instanceof TypedNativeCall ec
                && ec.args().size() == 1
                && (ec.callee().qualifiedName().equals(
                        "meta::pure::functions::collection::isEmpty")
                    || ec.callee().qualifiedName().equals(
                        "meta::pure::functions::collection::isNotEmpty"))
                && containsVar(ec.args().get(0), thisVar)) {
            HeadRel hr = navHeadRelation(env, ec.args().get(0), thisVar);
            if (hr != null) {
                return new TypedNativeCall(ec.callee(),
                        List.of(hr.rel()), n.info(), null);
            }
        }
        if (env != null && n instanceof TypedNativeCall q
                && quantified(q, env, thisVar, binds, classFqn, prop) instanceof TypedSpec held) {
            return held;
        }
        // a REDUCER over a to-many navigation ($this.employees.name
        // ->isDistinct(), ->map(e | …)->sum()): one scalar per object — a
        // keyless group-by over the corr-filtered target relation, the
        // mapped value inlined through the target's bindings (NavReducer)
        if (env != null && n instanceof TypedNativeCall rc
                && CorrelatedSubselects.isAggregate(rc)
                && NavReducer.shapeOf(rc, thisVar) instanceof NavReducer.Shape sh
                && navHeadRelation(env, sh.head(), thisVar) instanceof HeadRel hr) {
            TypedSpec value = inlineThis(sh.body(), sh.var(), Map.of(),
                    read(hr.target(), over(env, hr.target())), hr.target().classFqn(), prop,
                    frame(hr.target(), over(env, hr.target()), env.context(), hr.target().rowVar(),
                            hr.targetRow()));
            return NavReducer.subquery(rc, hr.rel(), hr.target().rowVar(), hr.targetRow(), value);
        }
        if (n instanceof TypedNativeCall c) {
            List<TypedSpec> args = new ArrayList<>(c.args().size());
            for (TypedSpec a : c.args()) {
                args.add(inlineThis(a, thisVar, binds, bindings, classFqn, prop, env));
            }
            return c.withChildren(args);
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedIf i) {
            return new com.legend.compiler.spec.typed.TypedIf(
                    inlineThis(i.condition(), thisVar, binds, bindings, classFqn, prop, env),
                    inlineThis(i.thenBranch(), thisVar, binds, bindings, classFqn, prop, env),
                    i.elseBranch().map(e ->
                            inlineThis(e, thisVar, binds, bindings, classFqn, prop, env)),
                    n.info());
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedCollection tc) {
            List<TypedSpec> els = new ArrayList<>(tc.elements().size());
            for (TypedSpec e : tc.elements()) {
                els.add(inlineThis(e, thisVar, binds, bindings, classFqn, prop, env));
            }
            return new com.legend.compiler.spec.typed.TypedCollection(
                    els, tc.info());
        }
        if (n instanceof TypedLambda l && !l.parameters().contains(thisVar)) {
            return new TypedLambda(l.parameters(), l.body().stream()
                    .map(b -> inlineThis(b, thisVar, binds, bindings, classFqn, prop, env)).toList(), l.info());
        }
        if (n instanceof TypedFilter f && !containsVar(f.source(), thisVar) && containsVar(f.predicate(), thisVar)) {
            return f.rebuilt(f.source(), (TypedLambda) inlineThis(f.predicate(), thisVar, binds, bindings, classFqn,
                    prop, env), f.info());
        }
        if (containsVar(n, thisVar)) {
            // NAVIGATION SUB-EXPRESSION fallback: a nav+leaf chain inside
            // a larger expression emits as its own correlated scalar
            // subquery (map §7 contract 4 — the engine computes qualifier
            // expressions with navigations as embedded scalar subqueries).
            // TO-ONE reads only: the subquery LIMITs 1, so a to-many chain
            // (feeding an aggregate) would silently drop rows — stays loud.
            if (env != null
                    && n.info().multiplicity()
                            instanceof com.legend.compiler.element.type
                                    .Multiplicity.Bounded mb
                    && mb.upper() != null && mb.upper() <= 1) {
                TypedSpec sub = navLeafSubquery(env.cs(), env.over(), n, thisVar,
                        env.context(), env.rowVar(), env.rowType());
                if (sub != null) {
                    return sub;
                }
            }
            throw new NotImplementedException(CatalogFeature.DERIVED_PROPERTY, "derived graph leaf '" + prop
                    + "' body node " + n.getClass().getSimpleName()
                    + " referencing $" + thisVar
                    + " is not inlinable yet");
        }
        return n;
    }

    private static boolean isDateFamily(Type t) {
        return t == Type.Primitive.DATE || t == Type.Primitive.DATE_TIME
                || t == Type.Primitive.STRICT_DATE;
    }

    /** The rows of {@code node}, an object of {@code child} through the hop {@code chain} to {@code raw}, whose rows a
     * model-to-model one reads: the tables joined onto them for the values it takes off its own row, all at their dates. */
    private Pipelines.Materialized childRows(TemporalFrame frame, String chain, ClassSource parent, ClassSource raw,
            ClassSource child, TypedGraphTree node) {
        List<TypedGraphTree> tree = readOf(child.classFqn(), node);
        TemporalFrame dates = frame.withEmbedded(chain, child, tree);
        TemporalContext tables = dates.behind(chain, raw.classFqn());
        Set<List<String>> reads = InnerDemand.rowReads(tree, child, ctx);
        reads.addAll(assocMaterial.readsOfConditions(child, reads, InnerDemand.fetched(tree)));
        Pipelines.Materialized rows = Pipelines.materialize(child.pipeline(),
                JoinDates.tablesOf(dates, child, chain, tables, reads).keySet(), child.classFqn());
        return new Pipelines.Materialized(dates.targetAt(parent, raw, chain, rows.pipeline(),
                JoinDates.of(dates, child, chain, tables, reads, Map.of(), rows.slotPrefixes())),
                rows.slotPrefixes(), rows.stripped());
    }

    /** The key of a non-aliased qualifier leaf: the property call as Pure writes it -- {@code fullName(false)},
     *  {@code name()}, {@code synonyms(%2023-10-15T00:00:00)}, {@code byName('Smith')}, {@code classification($bd)}
     *  -- on every door (census C06 of the one-edition program, the user's ruling of 2026-12-03, "Okay let's do it":
     *  until then a date in lite's text of its type and a String bare, legend-engine's spelling asked of the plan's
     *  style). A literal argument at the precision it was written, as Pure keeps it; legend-engine's door re-spells the
     *  key in its own text (edge.Presenter#engineKeys). A Float, a Decimal or any other non-literal argument needs an alias
     *  (loud). */
    static String callKey(TypedGraphTree node) {
        StringBuilder k = new StringBuilder(node.property()).append('(');
        for (int i = 0; i < node.args().size(); i++) {
            if (i > 0) {
                k.append(", ");
            }
            TypedSpec a = node.args().get(i);
            if (a instanceof com.legend.compiler.spec.typed.TypedCBoolean b) {
                k.append(b.value());
            } else if (a instanceof
                    com.legend.compiler.spec.typed.TypedCInteger ci) {
                k.append(ci.value());
            } else if (a instanceof
                    com.legend.compiler.spec.typed.TypedCString cstr) {
                k.append(stringText(cstr.value()));
            } else if (a instanceof
                    com.legend.compiler.spec.typed.TypedCDate cd) {
                // the date as Pure writes it: its written precision, in UTC (the literal is read into UTC)
                k.append('%').append(cd.value().canonicalText());
            } else if (a instanceof
                    com.legend.compiler.spec.typed.TypedVariable v) {
                // a VARIABLE arg keeps its source spelling — the engine
                // key is "classification($bd)" verbatim
                k.append('$').append(v.name());
            } else {
                throw new NotImplementedException("parameterized qualifier"
                        + " tree leaf '" + node.property() + "' with a"
                        + " non-literal argument needs an alias — the"
                        + " rendered-key form only covers literals");
            }
        }
        return k.append(')').toString();
    }

    /** A String argument of a key as Pure writes it: quoted, a backslash and a quote escaped (census C06). */
    static String stringText(String value) {
        return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /**
     * A ->subType(@X){...} node as a member-gated patch: scalar leaves read
     * the row's stc carrier columns (NULL off-member); class-typed children
     * correlate against the SUBTYPE's own ClassSource; the $member witness
     * gates the branch at the envelope.
     */
    private TypedSerializeGraph.SubTypePatch subTypePatch(ClassSource cs,
            TypedGraphTree node, StoreResolver.Context context, String rowVar,
            Type.RelationType rowType,
            java.util.function.Function<@com.legend.base.Nullable TypedSpec, TypedSpec> toRow,
            CheckedObject.@com.legend.base.Nullable Checks checks) {
        String asked = java.util.Objects.requireNonNull(node.subTypeFqn(), "subtype node without a class");
        if (JsonSourceFrame.as(ctx, cs, asked, com.legend.model.ClassMapping.memberWitness())
                instanceof Map<String, TypedSpec> said) {
            return ofARecord(node, asked, said, cs.rowVar(), rowVar, rowType);
        }
        List<TypedFuncCol> patch = new ArrayList<>();
        List<TypedSerializeGraph.Child> patchChildren = new ArrayList<>();
        for (TypedGraphTree sub : node.children()) {
            if (!sub.children().isEmpty()) {
                // CLASS-typed subtype child (coordinate{...}): a correlated
                // child against the SUBTYPE's own ClassSource (its member
                // pipeline holds the binding); it rides INSIDE the
                // member-gated branch, so non-member rows never emit it
                ClassSource subCs = sources.get(cs.mappingFqn(),
                        java.util.Objects.requireNonNull(node.subTypeFqn(), "node.subTypeFqn()"), cs.context());
                patchChildren.add(of(subCs.classFqn(), sub, childChecked(subCs.classFqn(), sub, checks)).graphChild(subCs, sub, context,
                        rowVar, rowType,
                        Pipelines.materialize(subCs.pipeline(), Set.of(),
                                subCs.classFqn()).pipeline()));
                continue;
            }
            String col = com.legend.model.ClassMapping.subTypeColumn(
                    java.util.Objects.requireNonNull(node.subTypeFqn(),
                            "subtype node without a class"),
                    sub.property());
            Type.Column rc = rowType.columns().stream()
                    .filter(c -> c.name().equals(col))
                    .findFirst().orElse(null);
            if (rc == null) {
                // DERIVED property of the SUBTYPE (landmarkName(){$this
                // .landmark.lmName}): no carrier exists — inline the
                // lifted body against the SOURCE's bindings (inherited
                // navs); the member witness gates the branch
                TypedSpec dv = derivedLeaf(cs,
                        java.util.Objects.requireNonNull(node.subTypeFqn()), sub,
                        context, rowVar, rowType);
                if (dv != null) {
                    var dFn = new Type.FunctionType(
                            List.of(new Type.Param(rowType,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE)),
                            new Type.Param(dv.info().type(),
                                    leafMultiplicity(node.subTypeFqn(), sub, dv)));
                    patch.add(new TypedFuncCol(sub.alias() != null
                            ? sub.alias() : callKey(sub),
                            new TypedLambda(List.of(rowVar), List.of(dv),
                                    new ExprType(dFn,
                                            com.legend.compiler.element.type
                                                    .Multiplicity.Bounded
                                                    .ONE))));
                    continue;
                }
                throw new NotImplementedException("graph ->subType(@"
                        + node.subTypeFqn() + "): carrier column '"
                        + col + "' is not on the row (non-union"
                        + " subtype mapping) — not built yet");
            }
            TypedSpec read = new TypedPropertyAccess(
                    toRow.apply(null), col,
                    new ExprType(rc.type(), rc.multiplicity()));
            var pFn = new Type.FunctionType(
                    List.of(new Type.Param(rowType,
                            com.legend.compiler.element.type
                                    .Multiplicity.Bounded.ONE)),
                    new Type.Param(rc.type(), leafMultiplicity(node.subTypeFqn(), sub, read)));
            patch.add(new TypedFuncCol(keyOf(sub),
                    new TypedLambda(List.of(rowVar), List.of(read),
                            new ExprType(pFn,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE))));
        }
        String mcol = com.legend.model.ClassMapping.subTypeColumn(
                java.util.Objects.requireNonNull(node.subTypeFqn(),
                        "subtype node without a class"),
                com.legend.model.ClassMapping.memberWitness());
        Type.Column mrc = rowType.columns().stream()
                .filter(c -> c.name().equals(mcol))
                .findFirst().orElseThrow(() ->
                        new NotImplementedException("graph ->subType(@"
                                + node.subTypeFqn() + "): membership"
                                + " witness '" + mcol
                                + "' is not on the row"));
        TypedSpec mread = new TypedPropertyAccess(
                toRow.apply(null), mcol,
                new ExprType(mrc.type(), mrc.multiplicity()));
        var mFn = new Type.FunctionType(
                List.of(new Type.Param(rowType,
                        com.legend.compiler.element.type
                                .Multiplicity.Bounded.ONE)),
                new Type.Param(mrc.type(), mrc.multiplicity()));
        TypedFuncCol member = new TypedFuncCol(mcol,
                new TypedLambda(List.of(rowVar), List.of(mread),
                        new ExprType(mFn,
                                com.legend.compiler.element.type
                                        .Multiplicity.Bounded.ONE)));
        return new TypedSerializeGraph.SubTypePatch(
                java.util.Objects.requireNonNull(node.subTypeFqn(), "node.subTypeFqn()"),
                patch, member, patchChildren);
    }

    /** What a source shows of its object as {@code node}'s class, one under its own: what a JSON record holds as the
     *  class, where it says it is of the class. A source's tree has such a node of a record's object alone
     *  ({@code SourceTrees.asked}). */
    private void readAs(ClassSource cs, TypedGraphTree node, String rowVar, Type.RelationType rowType,
            List<TypedSerializeGraph.SubTypePatch> patches) {
        String as = java.util.Objects.requireNonNull(node.subTypeFqn(), "subtype node without a class");
        if (!(JsonSourceFrame.as(ctx, cs, as, com.legend.model.ClassMapping.memberWitness())
                instanceof Map<String, TypedSpec> said)) {
            throw new IllegalStateException("resolver bug: the source of an object has a node of '" + as
                    + "', a class under its own, over rows that say no class");
        }
        for (TypedSerializeGraph.SubTypePatch other : patches) {
            String o = other.subTypeFqn();
            // a record of a class under both is of both, and the first node a record is of says all it shows
            if (!ctx.isSubtype(as, o) && !ctx.isSubtype(o, as)
                    && ctx.subtree(as).stream().anyMatch(ctx.subtree(o)::contains)) {
                throw new NotImplementedException(CatalogFeature.M2M_TRANSFORM, "the source of an object read as two"
                        + " classes that one class is under both of ('" + o + "' and '" + as + "'), in a checked"
                        + " fetch, is not supported yet");
            }
        }
        patches.add(ofARecord(node, as, said, cs.rowVar(), rowVar, rowType));
    }

    /** {@code node}, the node of {@code asked}, a class under its record's own, over a JSON record: the values in
     *  {@code said}, what the record holds as the class, where it says it is of the class. They are read of
     *  {@code saidOf}, the record's row. */
    private TypedSerializeGraph.SubTypePatch ofARecord(TypedGraphTree node, String asked,
            Map<String, TypedSpec> said, String saidOf, String rowVar, Type.RelationType rowType) {
        List<TypedFuncCol> leaves = new ArrayList<>();
        for (TypedGraphTree sub : node.children()) {
            TypedSpec value = sub.children().isEmpty() && sub.args().isEmpty() ? said.get(sub.property()) : null;
            if (value == null) {
                throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "'" + sub.property() + "' of a JSON"
                        + " record read as '" + asked + "', a class under its own, in a fetch's tree is not supported"
                        + " yet");
            }
            leaves.add(rowFnCol(keyOf(sub), renamed(value, saidOf, rowVar), rowVar, rowType));
        }
        String witness = com.legend.model.ClassMapping.memberWitness();
        return new TypedSerializeGraph.SubTypePatch(asked, leaves, rowFnCol(witness,
                renamed(java.util.Objects.requireNonNull(said.get(witness)), saidOf, rowVar), rowVar, rowType),
                List.of());
    }

    /** The supported serialize-config surface: includeType (+ typeKeyName,
     * fullyQualifiedTypePath) emit the type key; every OTHER envelope-
     * changing flag walls loudly — never a silently-ignored config. */
    record SerializeTypeConfig(@com.legend.base.Nullable String typeKey,
            boolean fq, boolean includeEnumType, boolean removeNull,
            boolean removeEmpty, boolean includeObjectReference) {
    }

    static @com.legend.base.Nullable SerializeTypeConfig serializeTypeConfig(TypedSpec cfg) {
        // the alloyConfig ctor family (graphFetch.pure:126-171): decode
        // the CALL positionally by arity into the same flag surface
        if (cfg instanceof TypedNativeCall cc
                && com.legend.builtin.NativeFn.ResolverForm.of(cc.callee().id()).orElse(null) == com.legend.builtin.NativeFn.ResolverForm.ALLOY_CONFIG) {
            List<TypedSpec> a = cc.args();
            int n = a.size();
            boolean includeType = boolArg(a.get(0));
            boolean includeEnumType = boolArg(a.get(1));
            int rn = n == 8 ? 3 : 2;
            String key = n >= 6 ? strArg(a.get(n == 8 ? 5 : 4), "@type")
                    : "@type";
            boolean fq = n >= 6 ? boolArg(a.get(n == 8 ? 6 : 5)) : true;
            boolean ior = n == 5 ? boolArg(a.get(4))
                    : n >= 7 ? boolArg(a.get(n - 1)) : false;
            boolean removeNull = boolArg(a.get(rn));
            boolean removeEmpty = boolArg(a.get(rn + 1));
            return includeType || includeEnumType || removeNull
                    || removeEmpty || ior
                    ? new SerializeTypeConfig(includeType ? key : null,
                            includeType && fq, includeEnumType,
                            removeNull, removeEmpty, ior)
                    : null;
        }
        if (!(cfg instanceof com.legend.compiler.spec.typed.TypedNewInstance ni)
                || !"meta::pure::graphFetch::execution::AlloySerializationConfig"
                        .equals(ni.classFqn())) {
            throw new NotImplementedException("serialize config of shape "
                    + cfg.getClass().getSimpleName() + " is not supported yet");
        }
        boolean includeType = false;
        boolean includeEnumType2 = false;
        boolean fq = false;
        String key = "@type";
        for (var e : ni.properties().entrySet()) {
            TypedSpec v = e.getValue();
            switch (e.getKey()) {
                case "typeKeyName" -> {
                    if (v instanceof com.legend.compiler.spec.typed.TypedCString cs) {
                        key = cs.value();
                    }
                }
                case "includeType" -> includeType =
                        v instanceof com.legend.compiler.spec.typed
                                .TypedCBoolean b && b.value();
                case "includeEnumType" -> includeEnumType2 =
                        v instanceof com.legend.compiler.spec.typed
                                .TypedCBoolean b && b.value();
                case "fullyQualifiedTypePath" -> fq =
                        v instanceof com.legend.compiler.spec.typed
                                .TypedCBoolean b && b.value();
                default -> {
                    boolean nop = v instanceof com.legend.compiler.spec.typed
                            .TypedCBoolean b && !b.value();
                    if (!nop) {
                        throw new NotImplementedException("serialize config"
                                + " flag '" + e.getKey() + "' is not"
                                + " supported yet");
                    }
                }
            }
        }
        return includeType || includeEnumType2
                ? new SerializeTypeConfig(includeType ? key : null,
                        includeType && fq, includeEnumType2, false, false,
                        false)
                : null;
    }

    private static boolean boolArg(TypedSpec v) {
        return v instanceof com.legend.compiler.spec.typed.TypedCBoolean b
                && b.value();
    }

    private static String strArg(TypedSpec v, String dflt) {
        return v instanceof com.legend.compiler.spec.typed.TypedCString cs
                ? cs.value() : dflt;
    }

    /** Stamp the type-key config on EVERY node of a built envelope
     * (nested + patch children) — one application at the serialize arm.
     * includeEnumType wraps ENUM-typed leaf bodies with the enum's FQN
     * prefix ('pkg::Enum.VALUE' — the engine's includeEnumType form);
     * {@code plusCallee} is the registered String+String overload. */
    static TypedSerializeGraph withTypeKey(TypedSerializeGraph g,
            SerializeTypeConfig c,
            com.legend.compiler.element.TypedFunction plusCallee) {
        return withTypeKey(g, c, plusCallee, null);
    }

    /** {@code reference} is the ROOT node's only: a child is answered
     * without one. */
    static TypedSerializeGraph withTypeKey(TypedSerializeGraph g,
            SerializeTypeConfig c,
            com.legend.compiler.element.TypedFunction plusCallee,
            TypedSerializeGraph.@com.legend.base.Nullable ObjectReference reference) {
        List<TypedFuncCol> leaves = c.includeEnumType()
                ? g.leaves().stream().map(l ->
                        enumPrefixed(l, plusCallee)).toList()
                : g.leaves();
        return new TypedSerializeGraph(g.source(), g.rowVar(), leaves,
                g.nested().stream().map(ch -> new TypedSerializeGraph.Child(
                        ch.property(), withTypeKey(ch.node(), c, plusCallee), ch.place()))
                        .toList(),
                g.arrayWrap(), g.bareValue(), g.classFqn(), g.info(),
                g.inlineChild(),
                g.subTypePatches().stream().map(p ->
                        new TypedSerializeGraph.SubTypePatch(p.subTypeFqn(),
                                c.includeEnumType()
                                        ? p.leaves().stream().map(l ->
                                                enumPrefixed(l, plusCallee))
                                                .toList()
                                        : p.leaves(),
                                p.member(),
                                p.children().stream().map(ch ->
                                        new TypedSerializeGraph.Child(
                                                ch.property(),
                                                withTypeKey(ch.node(), c,
                                                        plusCallee)))
                                        .toList()))
                        .toList(),
                c.typeKey(), c.fq(),
                g.checkedConstraints(), c.removeNull(), c.removeEmpty(),
                reference, g.readThroughExecuteValues());
    }

    /** The reference {@code root}'s objects are answered with: the class's
     * static prefix, and the row's primary key where the row shows it. */
    static TypedSerializeGraph.ObjectReference objectReference(ModelContext mc, ClassSources sources,
            ClassSource cs, TypedSerializeGraph root) {
        var rowType = Type.requireRelationSchema(root.source().info().type());
        TypedSpec row = new TypedVariable(root.rowVar(),
                new ExprType(rowType, com.legend.compiler.element.type.Multiplicity.Bounded.ONE));
        List<TypedFuncCol> key = new ArrayList<>();
        for (String pk : RelationalRootForm.primaryKeyColumns(cs.classFqn(), root.source(), cs.mappingFqn(), mc, sources)) {
            rowType.columns().stream()
                    .filter(c -> c.name().equals(pk) || RelationalRootForm.stripQ(c.name()).equals(pk))
                    .findFirst()
                    .ifPresent(c -> key.add(new TypedFuncCol(c.name(), new TypedLambda(List.of(root.rowVar()),
                            List.of(new TypedPropertyAccess(row, c.name(), new ExprType(c.type(), c.multiplicity()))),
                            new ExprType(new Type.FunctionType(
                                    List.of(new Type.Param(rowType,
                                            com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                                    new Type.Param(c.type(), c.multiplicity())),
                                    com.legend.compiler.element.type.Multiplicity.Bounded.ONE)))));
        }
        return new TypedSerializeGraph.ObjectReference(asorPrefix(mc, cs), key);
    }

    /** The ASOR objectReference STATIC prefix (engine store-object-
     * reference protocol, decoded from the goldens): '001:010:' +
     * len10-prefixed segments — store kind, the DEFINING (include-aware)
     * mapping, the mangled set id twice, the canonical test-H2
     * connection protocol JSON. The per-row pk segment appends in SQL. */
    private static String asorPrefix(ModelContext mc, ClassSource cs) {
        // F3.4: the protocol lives ONCE in AsorRef; this keeps only the
        // model-derived inputs (defining mapping, set id)
        String defining = definingMapping(mc, cs.mappingFqn(), cs.classFqn());
        String setId = com.legend.model.SetId.defaultFor(cs.classFqn());
        return AsorRef.head(defining, setId, setId);
    }

    /** The include-closure mapping that DEFINES the class binding (the
     * engine's reference names the OWNING mapping, not the queried one):
     * own declarations win, else the first include that defines it. */
    private static String definingMapping(ModelContext mc, String mappingFqn,
            String classFqn) {
        String r = definingMapping0(mc, mappingFqn, classFqn);
        return r == null ? mappingFqn : r;
    }

    private static @com.legend.base.Nullable String definingMapping0(
            ModelContext mc, String mappingFqn, String classFqn) {
        var m = mc.findMapping(mappingFqn).orElse(null);
        if (m == null) {
            return null;
        }
        // OWN declarations win, then the includes — the order this method's
        // own javadoc states and the binding lookup applies; it used to scan
        // the includes FIRST, so a class bound in both named the include
        // (audit 2026-09-15 P2-3)
        if (!m.bindings().ofClass(classFqn).isEmpty()) {
            return mappingFqn;
        }
        for (var inc : m.includes()) {
            String r = definingMapping0(mc, inc.mappingPath(), classFqn);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    /** Upstream's string concatenation — {@code string::plus(String[*])},
     *  the one overload — the includeEnumType prefix. */
    static com.legend.compiler.element.TypedFunction stringPlusCallee(
            ModelContext mc) {
        List<com.legend.compiler.element.TypedFunction> plus =
                mc.findFunction(com.legend.builtin.Pure.STRING_PLUS__STRING_MANY.qualifiedName());
        if (plus.size() != 1) {
            throw new IllegalStateException("resolver bug: string::plus carries "
                    + plus.size() + " overloads");
        }
        return plus.get(0);
    }

    /** The bound of the two-element run [prefix, body]: one plus the body's. */
    private static com.legend.compiler.element.type.Multiplicity runBound(
            com.legend.compiler.element.type.Multiplicity body) {
        return body instanceof com.legend.compiler.element.type.Multiplicity.Bounded b
                ? new com.legend.compiler.element.type.Multiplicity.Bounded(
                        1 + b.lower(), b.upper() == null ? null : 1 + b.upper())
                : com.legend.compiler.element.type.Multiplicity.Bounded.ONE_MANY;
    }

    /** An ENUM-typed leaf body concat-prefixed with its enumeration FQN
     * (a NULL enum rides concat's null-skip — acceptable until the
     * removeNull sub-slice owns null keys). Non-enum leaves unchanged. */
    private static TypedFuncCol enumPrefixed(TypedFuncCol l,
            com.legend.compiler.element.TypedFunction plusCallee) {
        if (!(l.fn() instanceof TypedLambda lam)
                || lam.body().isEmpty()) {
            return l;
        }
        TypedSpec body = lam.body().get(lam.body().size() - 1);
        if (!(body.info().type() instanceof Type.EnumType et)) {
            return l;
        }
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        // the run ['<enum fqn>.', body] — string::plus(String[*]) (batch 5 leg 5)
        TypedSpec prefixed = new TypedNativeCall(plusCallee, List.of(
                new com.legend.compiler.spec.typed.TypedCollection(List.of(
                        new com.legend.compiler.spec.typed.TypedCString(
                                et.fqn() + ".",
                                new ExprType(Type.Primitive.STRING, one)),
                        body),
                        new ExprType(Type.Primitive.STRING, runBound(body.info().multiplicity())),
                        false)),
                new ExprType(Type.Primitive.STRING,
                        body.info().multiplicity()));
        List<TypedSpec> nb = new ArrayList<>(lam.body());
        nb.set(nb.size() - 1, prefixed);
        return new TypedFuncCol(l.name(), new TypedLambda(lam.parameters(),
                nb, lam.info()));
    }

    /** β-substitute free variables by name over the derived-body
     * vocabulary (shadowing lambdas drop their params). */
    private static TypedSpec substVars(TypedSpec n, Map<String, TypedSpec> sub) {
        if (sub.isEmpty()) {
            return n;
        }
        return switch (n) {
            case TypedVariable v ->
                    sub.getOrDefault(v.name(), v);
            case TypedPropertyAccess pa -> new TypedPropertyAccess(
                    substVars(pa.source(), sub), pa.property(), pa.info());
            case com.legend.compiler.spec.typed.TypedMilestonedAccess ma ->
                    new com.legend.compiler.spec.typed.TypedMilestonedAccess(
                            substVars(ma.source(), sub), ma.property(),
                            ma.dates().stream().map(d2 -> substVars(d2, sub))
                                    .toList(),
                            ma.sweep(), ma.info());
            case TypedNativeCall c -> c.withChildren(c.args().stream().map(a -> substVars(a, sub)).toList());
            case TypedFilter f -> f.rebuilt(substVars(f.source(), sub),
                    (TypedLambda) substVars(f.predicate(), sub), f.info());
            case TypedLambda l -> {
                Map<String, TypedSpec> inner = new java.util.LinkedHashMap<>(sub);
                l.parameters().forEach(inner::remove);
                yield new TypedLambda(l.parameters(),
                        l.body().stream().map(b2 -> substVars(b2, inner))
                                .toList(), l.info());
            }
            case com.legend.compiler.spec.typed.TypedIf i ->
                    new com.legend.compiler.spec.typed.TypedIf(
                            substVars(i.condition(), sub),
                            substVars(i.thenBranch(), sub),
                            i.elseBranch().map(e -> substVars(e, sub)),
                            i.info());
            case com.legend.compiler.spec.typed.TypedCollection tc ->
                    new com.legend.compiler.spec.typed.TypedCollection(
                            tc.elements().stream()
                                    .map(e -> substVars(e, sub)).toList(),
                            tc.info());
            default -> n;
        };
    }

    /** The serialized key: the tree alias when given, else the
     * property name. */
    private String keyOf(TypedGraphTree node) {
        if (node.alias() != null) {
            return node.alias();
        }
        return node.args().isEmpty() ? node.property() : callKey(node);
    }

    private static boolean containsVar(TypedSpec n, String var) {
        return com.legend.compiler.spec.typed.VarUse.reads(n, var);
    }
}
