package com.legend.resolver;

import com.legend.builtin.Pure;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.compiler.spec.typed.TypedAggregate;
import com.legend.compiler.spec.typed.TypedCBoolean;
import com.legend.compiler.spec.typed.TypedCFloat;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedConcatenate;
import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedDrop;
import com.legend.compiler.spec.typed.TypedEnumValue;
import com.legend.compiler.spec.typed.TypedExtend;
import com.legend.compiler.spec.typed.TypedExtendAgg;
import com.legend.compiler.spec.typed.TypedExtendWindow;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedFrom;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedGraphFetch;
import com.legend.compiler.spec.typed.TypedGraphTree;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedAsOfJoin;
import com.legend.compiler.spec.typed.TypedJoin;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedNewInstanceCast;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedRename;
import com.legend.compiler.spec.typed.TypedSelect;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSerializeGraph;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSort;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.CatalogFeature;
import com.legend.error.MappingResolutionException;
import com.legend.error.NotImplementedException;
import com.legend.model.RuntimeDefinition;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
/**
 * Phase H &mdash; the pure {@code TypedSpec -> TypedSpec} rewriter replacing
 * object-space class queries with relation pipelines resolved against the
 * active mapping (contract: {@link com.legend.resolver} package doc; design:
 * {@code docs/PHASE_H2_H3_RESOLVER_PLAN.md}).
 *
 * <p>H2 scope: {@code getAll -> [filter|limit|take|slice|drop]* -> project}
 * chains over a single class. The projection boundary exits object space
 * with its {@code info} UNCHANGED, so everything downstream (relation
 * space) passes through untouched. Unsupported object-space constructs are
 * loud, naming the construct and the owning phase.
 */
public final class StoreResolver {

    private final ClassSources sources;
    /** The platform callees the resolver synthesizes calls to. */
    private final Callees callees;
    private final ConstructedInstances constructed;   // instances as rows
    private final SpecCompiler specs;
    private int freshVarCounter;
    private final QuestionPlanner questions;
    /** What each relation became, by the context it was resolved in: two mappings make two of it. */
    private final Map<TypedSpec, Map<Context, TypedSpec>> resolved = new IdentityHashMap<>();
    /** The set each class fetch mapped by an aggregation-aware set was routed to, in the order resolved: an aggregate
     *  view's id, or the main set's ({@link #routedSets}). */
    private final List<String> routedSets = new ArrayList<>();
    /** Synthetic head registry ('#f'/'#d'/'#c') — append-only. */
    private final SyntheticHeads synthetics;
    /** Query-body lets, shared by reference with every TemporalFrame. */
    private final Map<String, TypedSpec> letBindings =
            new java.util.LinkedHashMap<>();

    /** A variable's let binding in this body (the engine's inScopeVars),
     * else the node itself. */
    private TypedSpec letBound(TypedSpec v) {
        return v instanceof com.legend.compiler.spec.typed.TypedVariable tv
                && letBindings.containsKey(tv.name()) ? letBindings.get(tv.name()) : v;
    }

    /** Pre-seed the let env with bindings a caller already consumed
     * (the inliner β-reduces query lets, but graph-tree date args keep
     * their source spelling and resolve here — engine inScopeVars). */
    // (graphKeyText, a graph fetch's key arguments spelled in the plan's style, D1.2: deleted 2026-12-03, census C06 of
    // the one-edition program -- a key with arguments is the property call as Pure writes it on every door,
    // GraphEmission#callKey, and legend-engine's door re-spells it, edge.Presenter#engineKeys)

    /** P2 (2026-12-02): the planner's settling of each function whose answer depends on the statement's database
     *  ({@code compiler.spec.edition.OfTheDatabase}), applied to each statement once it is resolved. */
    private java.util.function.UnaryOperator<TypedSpec> settled = java.util.function.UnaryOperator.identity();

    /** {@link #settled}: the planner's, which knows the statement's database. */
    public StoreResolver withDatabaseSettled(java.util.function.UnaryOperator<TypedSpec> settle) {
        this.settled = settle;
        return this;
    }

    public StoreResolver withLetBindings(Map<String, TypedSpec> lets) {
        letBindings.putAll(lets);
        return this;
    }

    /** THE STAMP ON THE MODEL'S AND THE MAPPINGS' CODE (the edition program's step 2, 2026-11-25): the code this
     *  resolution stamps as outside any store query as it brings it into a statement ({@link StampedCode}):
     *  an edition's "as the database" functions in it mapped to Pure's own. The planner works it out from the
     *  statement's shape ({@code planner.Placement}, P10). Every resolver this one makes for a
     *  nested resolution is made with it. */
    private final StampedCode outside;

    /** Says what answers each data product's access point that a mapping's or a class's code reads ({@code UserCallInliner});
     *  null: one it reads is refused by name. */
    private final com.legend.compiler.spec.AccessPointReads.@com.legend.base.Nullable Served served;

    private GraphEmission.@com.legend.base.Nullable SerializeTypeConfig serializeTypeCfg;
    private boolean checkedEnvelope;   // graphFetchChecked defect gate
    /** Recursive navigate-target materialization (stateless service). */
    private final NavMaterializer navMaterializer;
    /** Association-route join material (stateless service). */
    private final AssociationJoins assocMaterial;
    private final CorrelatedSubselects corrSubs;
    private final DottedExists dottedExists;
    private final NavProvenance navProvenance;
    private final ChainDispatch chainDispatch;
    private final ListsTogether listsTogether;
    /** THE per-resolution temporal frame (root context + chain specs +
     * stamping machinery) — set at op-chain collection, specs attached
     * after the demand scan; nested sibling resolutions overwrite at
     * their own entry (audit 10 semantics). */
    private TemporalFrame temporal;

    private final ModelContext ctx;

    public StoreResolver(ModelContext ctx, SpecCompiler specs) {
        this(ctx, specs, StampedCode.NONE, null);
    }

    /** {@link #StoreResolver(ModelContext, SpecCompiler)}, stamping the code {@code outside} names, the access points
     *  the mappings' and the classes' code reads served by {@code served}. */
    public StoreResolver(ModelContext ctx, SpecCompiler specs, StampedCode outside,
            com.legend.compiler.spec.AccessPointReads.@com.legend.base.Nullable Served served) {
        this(new SourceLinks(Objects.requireNonNull(ctx, "ctx")), new java.util.LinkedHashSet<>(), specs, outside, served);
    }

    /** The resolver of a resolution that shares {@code links}, and what is being built, with the one it is nested in. */
    StoreResolver(SourceLinks links, java.util.LinkedHashSet<ClassSources.Asked> resolving, SpecCompiler specs, StampedCode outside,
            com.legend.compiler.spec.AccessPointReads.@com.legend.base.Nullable Served served) {
        this.specs = Objects.requireNonNull(specs, "specs");
        this.outside = Objects.requireNonNull(outside, "outside");
        this.served = served;
        this.sources = new ClassSources(links, resolving, specs, outside, served);
        this.ctx = sources.ctx();
        this.callees = new Callees(ctx);
        this.constructed = new ConstructedInstances(ctx, sources);
        sources.setConstructedRows(constructed::rowsFor, constructed::parametersFor);
        this.synthetics = new SyntheticHeads(ctx, this::planned);
        // an EMPTY frame until the op-chain phase constructs the real one —
        // pre-resolution consumers (lift walkers, resolveNode shape checks)
        // see NO context, exactly the old fields' initial values
        this.temporal = new TemporalFrame(ctx, sources, TemporalContext.NONE,
                Map.of(), letBindings);
        this.assocMaterial = new AssociationJoins(ctx, sources, specs,
                synthetics);
        this.questions = new QuestionPlanner(ctx, sources, assocMaterial, callees, () -> freshVarCounter++,
                this::resolveNested, this::onTheRow);
        this.corrSubs = new CorrelatedSubselects(sources, assocMaterial);
        this.dottedExists = new DottedExists(sources, assocMaterial, ctx, synthetics);
        this.navProvenance = new NavProvenance(sources, assocMaterial,
                callees::coalesce);
        this.corrSubs.setOwnStepSplicer(navProvenance::spliceOwnStep);
        this.chainDispatch = new ChainDispatch(ctx, callees::fail,
                () -> freshVarCounter++);
        this.listsTogether = new ListsTogether(sources, this::dispatch, this::fromContext, this::anchored,
                this::resolveNode, this::ofASet, () -> freshVarCounter++);
        this.navMaterializer = new NavMaterializer(sources, assocMaterial,
                synthetics, corrSubs);
        this.assocMaterial.setNavMaterializer(this.navMaterializer);
    }

    /** {@code condition} on the objects of a list, the questions it asks planned ({@link SyntheticHeads.Planned}). */
    private TypedLambda planned(TypedLambda condition, ClassSource rows, TemporalFrame dates,
            @com.legend.base.Nullable ClassSource around, TemporalFrame aroundDates) {
        return questions.planned(condition, rows, dates, around, aroundDates);
    }

    /** {@code n} as the joined row works it out: each filtered list it reads a path of the row, and each identity the
     *  text of its key. */
    private TypedSpec onTheRow(TypedSpec n, Context context) {
        // The identity reads (lite's elementId, docs/CYPHER_TCK_TO_ZERO_PLAN_2026_10_17.md W2, 2026-10-17): an
        // elementId($x) anywhere in the chain's lambdas becomes the text of $x's primary-key pseudo-binding, a
        // property read the one funnel (demand scan + substitution) then carries like any other
        return identityReads(synthetics.liftFilteredHeads(n), context);
    }

    /** A resolver for a resolution nested in this one: made as this one was, its per-chain state its own. */
    private StoreResolver nested() {
        return new StoreResolver(sources.links(), sources.resolving(), specs, outside, served);
    }

    public List<TypedSpec> resolve(List<TypedSpec> body) { return resolve(body, null); }

    /** THE SETS THIS RESOLUTION ROUTED TO (census C15 of the one-edition program, 2026-12-03; the user's ruling of that
     *  day, plan of record item 35: "kept, as a product fact -- the set an aggregation-aware query was routed to"):
     *  for each class fetch whose class an aggregation-aware set maps, in the order resolved, the aggregate view the
     *  router chose ({@link AggregationAwareRouting#chooseSet}), else the main set. An execute's activity records the
     *  first, its query's root ({@code planner.PlanAllocations}). */
    public List<String> routedSets() {
        return List.copyOf(routedSets);
    }

    /**
     * Resolve with a DRIVER-SUPPLIED execution context (the corpus shape:
     * queries carry no {@code ->from(...)}; the runtime arrives via the
     * service API). Precedence per the plan: an explicit {@code from()} in
     * the query always wins; the driver runtime is the outermost fallback.
     */
    public List<TypedSpec> resolve(List<TypedSpec> body,
            @com.legend.base.Nullable String driverRuntimeFqn) { return resolve(body, driverRuntimeFqn, null); }

    /** {@code explicitMappingFqn}: resolve class fetches against THIS
     * mapping (the ~func-pipeline recursion — ClassSources) — an explicit
     * from() in the body still wins. */
    public List<TypedSpec> resolve(List<TypedSpec> body,
            @com.legend.base.Nullable String driverRuntimeFqn,
            @com.legend.base.Nullable String explicitMappingFqn) {
        com.legend.base.RunScope.planning("resolve a body");
        // LAZY: runtime consulted only when a class fetch needs a
        // mapping; the runtime rides ALONGSIDE an explicit mapping
        // (self-sourced M2M upstream needs the candidate set)
        Context context = explicitMappingFqn != null
                ? new Context(explicitMappingFqn, driverRuntimeFqn)
                : driverRuntimeFqn == null ? Context.NONE
                : Context.ofRuntime(driverRuntimeFqn);
        // The let env below is one flat map keyed by name and read ahead of
        // every binder (SubQueryLift, the temporal frames' date reads): a
        // binder spelled like a let would be read as the let. Every such
        // binder is renamed first, as the lowerer does at its own boundary
        // (rebuild W0.6 push 2 / E1).
        java.util.Set<String> queryScope = new java.util.HashSet<>(letBindings.keySet());
        java.util.Set<String> reserved = new java.util.HashSet<>(letBindings.keySet());
        for (TypedSpec st : body) {
            if (st instanceof com.legend.compiler.spec.typed.TypedLet let) {
                queryScope.add(let.name());
                reserved.add(let.name());
            }
            reserved.addAll(com.legend.compiler.spec.typed.FreeVars.lets(st));
        }
        List<TypedSpec> out = new ArrayList<>(body.size());
        for (TypedSpec inlined : body) {
            TypedSpec stmt00 = com.legend.compiler.spec.UserCallInliner.rowsAsTheirTables(inlined);
            TypedSpec stmt0 = stmt00 instanceof com.legend.compiler.spec.typed.TypedLet let
                    ? let.withChildren(List.of(com.legend.compiler.spec.typed.TypedSubst
                            .renameBinders(let.value(), reserved, queryScope)))
                    : com.legend.compiler.spec.typed.TypedSubst.renameBinders(stmt00, reserved, queryScope);
            TypedSpec stmt = ChainNormalizer.normalize(chainDispatch.runtimeIfsAsUnions(stmt0, this::storeRooted), ctx,
                    pr -> java.util.Optional.ofNullable(trackedElementClass(pr)));
            stmt = storeRooted(stmt) ? ChainNormalizer.withoutToOneMany(stmt) : stmt;
            // milestoning-date let env (engine inScopeVars, M:648):
            // shared by reference with every TemporalFrame
            if (stmt instanceof com.legend.compiler.spec.typed.TypedLet l) {
                letBindings.put(l.name(), l.value());
            }
            // in-query CLASS SUBQUERIES under lambdas lift FIRST on the
            // execute() route too (batch 69c — the from() route lifted at
            // its TypedFrom, the driver-runtime route never did: the
            // datePeriods agg's `$reportEndDate.day` reached substitution)
            // an INERT diagnostic statement (println/print: the executor's
            // arm never evaluates the argument) passes through unresolved
            // — its argument may be a lambda VALUE, not a query
            if (stmt instanceof TypedNativeCall dg
                    && com.legend.builtin.NativeFn.Effect.isInertDiagnostic(dg.callee().id())) {
                out.add(stmt);
                continue;
            }
            stmt = SubQueryLift.lift(stmt, context, letBindings, this::storeRooted, this::nested);
            TypedSpec resolved = resolveNode(stmt, context);
            TemporalFrame.requireDatesInReach(stmt, resolved, letBindings.keySet());
            out.add(ObjectReferenceDecode.rewrite(resolved, ctx, sources));
            corrSubs.refuseTypeTestsOfUnsaidRows(stmt);
        }
        for (int i = 0; i < out.size(); i++) {
            out.set(i, onFormPass(Questions.placed(out.get(i)), callees.and()));
        }
        for (TypedSpec stmt : out) {
            if (stmt instanceof TypedNativeCall dg
                    && com.legend.builtin.NativeFn.Effect.isInertDiagnostic(dg.callee().id())) {
                continue;
            }
            assertNoStoreOnlyEscapees(stmt);
        }
        out.replaceAll(settled);
        return out;
    }

    /** ENGINE ON-FORM post-pass (memory milestoning-onclause-seam): a
     * LEFT/INNER join whose RIGHT side is temporal-STAMP filter layers
     * (STAMP_ROW_VAR-marked) hoists them into its ON — the window spells
     * in the join condition, the pipe joins raw. Runs over the FULLY
     * resolved tree, after every consumer decision (the grouped routes'
     * internals hoist identically — same rows, engine shape). */
    private static TypedSpec onFormPass(TypedSpec stmt,
            com.legend.compiler.element.TypedFunction andFn) {
        return stmt.rewriteNodes(n -> true, n -> onForm(n, andFn));
    }

    private static TypedSpec onForm(TypedSpec n, com.legend.compiler.element.TypedFunction andFn) {
        if (n instanceof TypedJoin j
                && ("LEFT".equals(j.kind().value())
                        || "INNER".equals(j.kind().value()))) {
            Object[] r = Pipelines.onFormRelocate(j.right(), j.condition(),
                    andFn);
            if (r[0] != j.right()) {
                return new TypedJoin(j.left(), (TypedSpec) r[0], j.kind(),
                        (com.legend.compiler.spec.typed.TypedLambda) r[1],
                        j.prefix(), j.frameName(), j.info(),
                j.userCondition() /* rebuild */);
            }
        }
        return n;
    }

    /** POST-CONDITION (core/README rule 9) — {@link StoreEscapees}. */
    static void assertNoStoreOnlyEscapees(TypedSpec n) {
        StoreEscapees.check(n);
    }

    /**
     * The execution context: an explicit mapping, or a runtime whose
     * candidate mappings are dispatched PER FETCHED CLASS — the candidate
     * that binds the class wins; zero or several binders is loud (plan
     * audit catch 1's precedence rule). A null {@code chainMappings} or
     * {@code jsonSources}: the query says none, and the runtime's own are read.
     * {@code alone}: {@link ListsTogether} only asks whether several lists may
     * be put together, so each of them is planned by itself.
     */
    record Context(@com.legend.base.Nullable String explicitMapping,
            @com.legend.base.Nullable String runtimeFqn, @com.legend.base.Nullable List<String> chainMappings,
            @com.legend.base.Nullable Map<String, String> jsonSources,
            @com.legend.base.Nullable String constructedScope,
            boolean executedExtent, @com.legend.base.Nullable String extentFrame, boolean alone) {
        Context(@com.legend.base.Nullable String explicitMapping,
                @com.legend.base.Nullable String runtimeFqn, @com.legend.base.Nullable List<String> chainMappings,
                @com.legend.base.Nullable Map<String, String> jsonSources,
                @com.legend.base.Nullable String constructedScope) {
            this(explicitMapping, runtimeFqn, chainMappings, jsonSources, constructedScope, false, null, false);
        }
        /** The planned class frame whose CTE is the extent's root table
         * (TypedFrom.extentFrame — lean ladder rung 12). */
        Context withExtentFrame(@com.legend.base.Nullable String frame) {
            return java.util.Objects.equals(frame, extentFrame) ? this
                    : new Context(explicitMapping, runtimeFqn, chainMappings, jsonSources,
                            constructedScope, executedExtent, frame, alone);
        }
        Context(@com.legend.base.Nullable String explicitMapping,
                @com.legend.base.Nullable String runtimeFqn) { this(explicitMapping, runtimeFqn, null, null, null); }
        Context withConstructedScope(@com.legend.base.Nullable String scope) {
            return java.util.Objects.equals(scope, constructedScope) ? this
                    : new Context(explicitMapping, runtimeFqn, chainMappings, jsonSources, scope, executedExtent,
                            extentFrame, alone);
        }
        /** What a class source is read in: everything but the facts of the one extent a query asks for. */
        Context ofSources() {
            return withExecutedExtent(false).withExtentFrame(null);
        }
        /** The executed-extent fact of the from() envelope in scope
         * (TypedFrom.executedExtent — batch 78). */
        Context withExecutedExtent(boolean extent) {
            return extent == executedExtent ? this
                    : new Context(explicitMapping, runtimeFqn, chainMappings, jsonSources, constructedScope, extent,
                            extentFrame, alone);
        }
        Context withAlone(boolean each) {
            return each == alone ? this
                    : new Context(explicitMapping, runtimeFqn, chainMappings, jsonSources, constructedScope, executedExtent,
                            extentFrame, each);
        }
        static final Context NONE = new Context(null, null);
        static Context ofMapping(String fqn) { return new Context(fqn, null); }
        static Context ofRuntime(String fqn) { return new Context(null, fqn); }
        boolean isNone() { return explicitMapping == null && runtimeFqn == null; }
    }

    // =====================================================================
    // The context walk
    // =====================================================================

    /** An ANCHORED if(): a RUNTIME condition choosing between two VALUES (a primitive or an enum of at most one --
     *  never a class, a relation or a collection, which no CASE can choose between) resolves part by part and the
     *  database decides it, CASE WHEN
     *  (2026-11-07, the DuckDB judges' parity: upstream's getQualifiedTableName, {@code if($t.schema.name ==
     *  'default', ...)} over a metamodel table, in a test helper's assert message the host judge plans); any other
     *  needs a condition decidable at planning ({@link #resolveStaticIf}). */
    private TypedSpec anchoredIf(TypedIf i, Context context) {
        if (LiteralFolds.staticBool(i.condition()) == null && !i.info().multiplicity().isMany()
                && (i.info().type() instanceof Type.Primitive || i.info().type() instanceof Type.EnumType)) {
            return structural(i, context);
        }
        TypedSpec st = resolveStaticIf(i, context);
        if (st == null) {   // pre-gate: silent null for non-static if
            throw new com.legend.error.NotImplementedException(
                    "class-typed if with a non-static condition"
                    + " is not supported yet");
        }
        return st;
    }

    /** if() over class queries: the condition must be STATICALLY
     * decidable — the chosen branch's thunk body resolves. */
    private @com.legend.base.Nullable TypedSpec resolveStaticIf(TypedIf i, Context context) {
        Boolean cond = LiteralFolds.staticBool(i.condition());
        if (cond == null) {
            throw new NotImplementedException("class query under if()"
                    + " with a runtime condition is not resolvable yet");
        }
        TypedSpec branch = cond ? i.thenBranch()
                : i.elseBranch().orElseThrow(() -> new NotImplementedException(
                        "class query under if() without an else branch"));
        return resolveNode(LiteralFolds.unthunk(branch), context);
    }

    /** A relation read twice under one mapping is resolved once: its two reads are one node still, which the lowering
     *  writes once ({@code lowering.SharedRelations}). */
    private TypedSpec resolveNode(TypedSpec n, Context context) {
        if (!Type.isRelation(n.info().type())) {
            return resolveAnew(n, context);
        }
        Map<Context, TypedSpec> under = resolved.computeIfAbsent(n, k -> new HashMap<>());
        TypedSpec known = under.get(context);
        if (known == null) {
            known = resolveAnew(n, context);
            under.put(context, known);
        }
        return known;
    }

    /**
     * TWO-LEVEL dispatch (remediation T3.1): a handful of space-independent
     * normalizations, then an EXHAUSTIVE switch on the node's decided
     * {@link Space} — OBJECT resolves as (part of) a chain, ANCHORED
     * dispatches by variant, INERT is the identity. Guard ORDER is now
     * structure: an arm's precedence is the space level it lives in.
     */
    private TypedSpec resolveAnew(TypedSpec asked, Context context) {
        // ---- space-independent normalizations (fire in ANY space) ----
        TypedSpec n = anchors.spaceOf(asked) == Space.ANCHORED ? rowMatchesNormalized(asked) : asked;
        // withFeatureFlags = IDENTITY (executionPlanFeature.pure:27);
        // evaluateAndDeactivate over a metamodel ROW is the row (a tree-as-
        // value native: the rows already are the deactivated tree)
        if (n instanceof TypedNativeCall wf
                && (com.legend.builtin.NativeFn.PlanWrapper.of(wf.callee().id()).orElse(null) == com.legend.builtin.NativeFn.PlanWrapper.WITH_FEATURE_FLAGS
                    || "meta::pure::functions::meta::evaluateAndDeactivate"
                        .equals(wf.callee().qualifiedName()))
                && !wf.args().isEmpty()) {
            return resolveNode(wf.args().get(0), context);
        }
        if (n instanceof TypedFrom from) {
            Context inner = fromContext(from, context);
            // in-query CLASS SUBQUERIES under lambdas lift FIRST
            // (SubQueryLift) under THIS from()'s context
            TypedSpec liftedSrc = SubQueryLift.lift(from.source(),
                    inner, letBindings, this::storeRooted, this::nested);
            return from.withSource(resolveNode(liftedSrc, inner), from.info());
        }
        // zip over two projections of ONE source -> two-column project
        if (n instanceof TypedMap zm
                && zm.source() instanceof TypedNativeCall zc
                && "meta::pure::functions::collection::zip".equals(
                        zc.callee().qualifiedName())
                && zc.args().size() == 2) {
            TypedSpec zp = CorrelatedSubselects.zipPairMap(zm, zc,
                    n2 -> resolveNode(n2, context));
            // null = POSITIONAL zip: the sides as list carriers, Scalars' list_zip
            return zp != null ? zp
                    : new TypedMap(structural(zc, context), zm.mapper(), zm.info());
        }
        // `.rows` MARKER erases here (audit 20c H1) — any space.
        if (n instanceof TypedPropertyAccess mk
                && mk.property().equals(com.legend.compiler
                        .element.type.PlatformTypes.ROWS_MARKER)
                && Type.isRelation(mk.source().info().type())) {
            return resolveNode(mk.source(), context);
        }
        if (n instanceof TypedSerialize sz
                && !(Type.asClassType(serializedChain(sz).info().type()) instanceof Type.ClassType)) {
            return arrayOf(sz, context);
        }
        // a CLASS WRITE over a direct mapping (docs/WRITES_DESIGN_2026_10_18.md §4, L2; 2026-10-20), in any space
        // (its rows are often a literal's or a staged let's, no class chain): L1's statement over the class's mapped
        // table, its properties renamed to their columns (ClassWrites), then resolved as an L1 write is
        if (n instanceof TypedNativeCall cw && com.legend.builtin.NativeFn.ResolverForm.of(cw.callee().id())
                .map(com.legend.builtin.NativeFn.ResolverForm::classWrite).orElse(false)) {
            return resolveNode(classWrite(cw, context), context);
        }
        TypedSpec together = listsTogether.of(n, context);
        if (together != null) {
            return together;
        }
        if (asksOfObjects(n)) {
            TypedSpec over = overSource(n, List.of(), context);
            if (over != null) {
                return over;
            }
        }
        return switch (anchors.spaceOf(n)) {
            case OBJECT -> objectNode(n, context);
            case ANCHORED -> anchoredNode(n, context);
            case INERT -> viewSlots(n);
        };
    }

    /** {@code n}, a query over the objects of a set, of the one it maps from ({@link SourceQueries}); null where it is
     *  read as it is. {@code among}: the sets of the union it asks one of. */
    private @com.legend.base.Nullable TypedSpec overSource(TypedSpec n, List<String> among, Context context) {
        SourceQueries.Written over = SourceQueries.of(n, among, sources, assocMaterial, () -> freshVarCounter++,
                this::dispatch, RoutingContext.spineContext(n, context, this::fromContext));
        return over == null ? null : resolveNode(over.query(), over.context());
    }

    /** {@code n}, a query over the objects of one of {@code sets}, a union's. */
    private TypedSpec ofASet(TypedSpec n, List<String> sets, Context context) {
        TypedSpec over = overSource(n, sets, context);
        return over != null ? over : resolveNode(n, context);
    }

    /** Whether {@code n} is a query over a chain of objects, or such a chain itself. */
    private boolean asksOfObjects(TypedSpec n) {
        return switch (anchors.spaceOf(n)) {
            case OBJECT -> !(n instanceof com.legend.compiler.spec.typed.TypedPackageableRef
                    || n instanceof com.legend.compiler.spec.typed.TypedNewInstance || n instanceof TypedMap);
            case ANCHORED -> !n.children().isEmpty()
                    && objectSpace(n instanceof TypedSerialize ? serializedChain(n) : n.children().get(0));
            case INERT -> false;
        };
    }

    /** A VIEW body's join slots (E.5: the one slot-bearing relation outside
     *  a class pipeline — a join-navigating view column) materialize with the
     *  body's OWN demand: the view's projection reads its slots the way a
     *  class's bindings read theirs, and {@link Pipelines#materialize}'s
     *  project arm derives that demand from the projection itself. ONE walk:
     *  the descent preserves identity where nothing changes (a slot-free
     *  INERT tree comes back as itself); a slot outside a view node is the
     *  resolver's own escapee wall (a normalizer emission this arm cannot own). */
    private TypedSpec viewSlots(TypedSpec stmt) {
        return stmt.rewriteNodes(n -> !(n instanceof com.legend.compiler.spec.typed.TypedViewRelation),
                n -> n instanceof com.legend.compiler.spec.typed.TypedViewRelation v
                        ? new com.legend.compiler.spec.typed.TypedViewRelation(v.view(),
                                Pipelines.materialize(v.body(), Set.of(), "view " + v.view()).pipeline(), v.info())
                        : n);
    }

    /** An OBJECT-space node: by the spine rules the only non-chain shape
     * is the CLASS-RESULT mapper — the auto-map flatten IS the mapper body
     * with the source spliced for the param; the resulting hop chain
     * re-enters resolution. Everything else is a chain segment. */
    private TypedSpec objectNode(TypedSpec n, Context context) {
        if (n instanceof com.legend.compiler.spec.typed.TypedPackageableRef
                || n instanceof com.legend.compiler.spec.typed.TypedNewInstance) {
            // a BARE element reference or constructed instance is a VALUE (an
            // argument, a let; WORLD_MAP §4: the struct carrier, key-tree
            // verdict) — either roots a chain only as a navigation SOURCE (D3)
            return structural(n, context);
        }
        return n instanceof TypedMap m
                ? resolveNode(Pipelines.substituteParam(specs, m.mapper(), m.source()), context)
                : resolveChain(n, context);
    }

    /** ROW-arm matches normalized to their union of branches first: the chain then roots on two lists of objects put
     *  together ({@link ListsTogether}). */
    private TypedSpec rowMatchesNormalized(TypedSpec n0) {
        return ChainDispatch.containsRowMatch(n0)
                ? chainDispatch.normalizeRowMatches(n0, this::objectSpace,
                        StoreResolver::sourceClassType, (l, r) -> Pipelines.substituteParam(specs, l, r))
                : n0;
    }

    /** ANCHORED: not itself object-space, but an unresolved anchor sits
     * beneath — chain TERMINALS first, then relation-space wrappers; an
     * unhandled variant is the NAMED H2-vocabulary wall, never a silent
     * pass-through. */
    private TypedSpec anchoredNode(TypedSpec n, Context context) {
        return switch (n) {
            case TypedProject p when objectSpace(p.source()) ->
                    resolveChain(p, context);
            case TypedIf i -> anchoredIf(i, context);
            // size()/count() over a class extent = row count (engine
            // emits select count(*)); classExtentCount projects ONE const
            case TypedNativeCall nc
                    when nc.args().size() == 1 && objectSpace(nc.args().get(0))
                    && (nc.callee().qualifiedName().equals(
                                    "meta::pure::functions::collection::size")
                            || nc.callee().qualifiedName().equals(
                                    "meta::pure::functions::collection::count")) ->
                    structural(Pipelines.classExtentCount(nc, ctx), context);
            // ->map(p|$p.scalarExpr) over instances = single-column
            // projection (map-terminal invariant)
            // ->match([...]) in CHAIN position over an object-space chain:
            // the per-row dispatch is the value-position match on a map
            // parameter (batch 2) — the chain form IS map(v|$v->match(...))
            case com.legend.compiler.spec.typed.TypedMatchRuntime mr
                    when objectSpace(mr.input()) ->
                    resolveNode(ChainDispatch.rowArms(mr)
                            ? chainDispatch.chainMatchAsUnion(mr,
                                    sourceClassType(mr.input()))
                            : chainDispatch.chainMatchAsMap(mr,
                                    sourceClassType(mr.input())), context);
            // ->map(o|$o.nav->match([...])) — a SCALAR map whose body is a
            // match over a navigation off the parameter: the flatten IS
            // the body with the source spliced for the parameter (the
            // class-result map rule), which lands on the chain form above
            case TypedMap m when objectSpace(m.source())
                    && m.mapper().body().size() == 1
                    && m.mapper().body().get(0)
                            instanceof com.legend.compiler.spec.typed.TypedMatchRuntime mr0
                    && ChainDispatch.navRootedAt(mr0.input(), m.mapper().parameters().get(0))
                    && ChainDispatch.countVarReads(mr0, m.mapper().parameters().get(0)) == 1 ->
                    resolveNode(Pipelines.substituteParam(specs, m.mapper(), m.source()), context);
            // map over a SCALAR read of an object chain: the mapper COMPOSES
            // over the read — map(chain, x | f($x.prop)) — served below
            case TypedMap m when m.source() instanceof TypedPropertyAccess pa
                    && !(Type.asClassType(pa.info().type()) instanceof Type.ClassType) && objectSpace(pa.source())
                    && Type.asClassType(pa.source().info().type()) instanceof Type.ClassType ec && m.mapper().parameters().size() == 1 ->
                    resolveNode(Pipelines.composeScalarReadMap(specs, m, pa, ec), context);
            case TypedMap m when objectSpace(m.source()) -> {
                TypedMap m2 = synthetics.liftValueMapFilter((TypedMap) questions.taken(m));
                yield resolvedScalarMapProject(m2.source(), m2.mapper(),
                        m2.info().multiplicity(), context);
            }
            case TypedFilter f
                    when anchored(f.source())
                    && !(Type.asClassType(f.source().info().type()) instanceof Type.ClassType)
                    && !Type.isRelation(f.source().info().type())
                    && f.source() instanceof TypedPropertyAccess ->
                    foldScalarHopFilter(f, context);
            case TypedSpec te when Anchors.tdsErase(te) != null ->
                    resolveNode(java.util.Objects.requireNonNull(Anchors.tdsErase(te)), context);
            case TypedPropertyAccess pa when objectSpace(pa.source())
                    && !(Type.asClassType(pa.info().type()) instanceof Type.ClassType) ->
                    scalarReadAsProject(pa, context);
            // Class-source groupBy (tds::groupBy cl:C[*] overload; the legacy
            // 4-arg form desugars into it): a relation-shaping TERMINAL like
            // project — key/map lambdas read the object and substitute
            // through the one funnel (plan: uniform lifting set). aggregate
            // is Relation-only in real pure — no class-source arm exists.
            case TypedGroupBy g when objectSpace(g.source()) ->
                    resolveChain(g, context);
            // serialize / graphFetch->serialize: the GRAPH terminal —
            // the graphFetch wrapper is source-preserving; the tree governs.
            case TypedSerialize sz when anchored(sz.source()) ->
                    resolveChain(sz, context);
            // RELATION-SPACE WRAPPERS above a class chain: every child
            // resolves structurally (a bare lambda is DATA — its arm below
            // is identity, so predicates/mappers/keys pass through
            // verbatim) and the variant rebuilds through its own
            // withChildren inverse (remediation T2.1).
            // a RELATION-ROOTED source: a table, the .rows collection,
            // or ONE ROW (an at()-pick — bare struct; Row-vs-Relation):
            // the per-cell read resolves structurally over the chain.
            case TypedPropertyAccess pa
                    when anchored(pa.source())
                    && Type.schemaView(pa.source().info().type()) != null ->
                    structural(pa, context);
            // a recursion (lite's recurse, the Cypher island's walk the data bounds, 2026-10-17): its base
            // resolves as the relation chain it is, and so does its step's body: the step's parameter is a
            // relation (no chain of a store), so what the body joins, filters and projects over resolves as any
            // relation expression above a class chain does, never as a lambda's data (which would leave a class
            // chain the step joins unresolved)
            case com.legend.compiler.spec.typed.TypedRecurse r -> new com.legend.compiler.spec.typed.TypedRecurse(
                    resolveNode(r.source(), context), new TypedLambda(r.step().parameters(),
                    r.step().body().stream().map(b -> resolveNode(b, context)).toList(), r.step().info(),
                    r.step().quoted()), r.info());
            // every RELATION OPERATOR above a resolved class chain is a
            // relation-space wrapper, rebuilt over its resolved source — named
            // once (TypedRelationOp), so none can be missed (TypedPivot was)
            case com.legend.compiler.spec.typed.TypedRelationOp op when anchored(op.source()) ->
                    structural(op, context);
            // a relation operator over rows no class chain feeds, a class query only in its lambdas (a closed one,
            // SubQueryLift.resolveClosedQueries: the Cypher island's writes over a domain model, 2026-10-20): the same
            // relation-space wrapper
            case com.legend.compiler.spec.typed.TypedRelationOp op -> structural(op, context);
            case TypedSpec js when com.legend.compiler.spec.typed.TypedJsonAccess.isJsonNode(js) -> structural(js, context);
            case TypedCast c
                    when anchored(c.source())
                    && Type.isRelation(c.info().type()) ->
                    structural(c, context);
            case TypedConcatenate c -> structural(c, context);
            // a WRITE of a class query's rows into a store table (docs/WRITES_DESIGN_2026_10_18.md §4, L1): the rows
            // resolve, the table is physical already
            case com.legend.compiler.spec.typed.TypedWrite w -> structural(w, context);
            case com.legend.compiler.spec.typed.TypedStoreWrite sw -> structural(sw, context);
            // navigate keeps its TARGET verbatim (the navigation pipeline
            // is resolver OUTPUT vocabulary) — only the source resolves
            case TypedNavigate nav
                    when anchored(nav.source())
                    && Type.isRelation(nav.target().info().type()) ->
                    nav.withSource(resolveNode(nav.source(), context), nav.info());
            case TypedJoin j -> structural(j, context);
            // an AS-OF join is a join: its two sides resolve, its match and key lambdas ride along over their columns
            case TypedAsOfJoin aj -> structural(aj, context);
            // map over RELATION rows above a class chain (the object-space
            // map arms matched earlier; this is the relation-space wrapper)
            case TypedMap m
                    when anchored(m.source())
                    && Type.relationValued(m.source().info()) ->
                    structural(m, context);
            // executionPlan(): the plan an execute runs is planned from its build before the resolver meets it (the
            // planner's plan-execute normalization, FramePlanner.chain); a plan it did not consume -- an executed plan's
            // whole result, say -- has no value of the core's and is refused by name, by the plan's own sentence
            // (NativeFn.PLAN_NOT_A_VALUE, the audit of build 3's follow-ups, F-3; register S427's until then, from build
            // 3 of the one-edition program's commit X, 2026-12-04; an opaque handle before it)
            case TypedNativeCall pn
                    when com.legend.compiler.element.type.PlatformTypes
                            .EXECUTION_PLAN.equals(pn.callee().qualifiedName()) ->
                    throw new com.legend.error.NotImplementedException(com.legend.builtin.NativeFn.PLAN_NOT_A_VALUE);
            // preval() is OPAQUE: a plan-time identity whose lambda is the query
            case TypedNativeCall pn
                    when com.legend.compiler.element.type.PlatformTypes
                            .PREVAL.equals(pn.callee().qualifiedName()) -> pn;
            // execute() args resolve under the CALL'S OWN routing
            case TypedNativeCall nc
                    when RoutingContext.routedEntryMapping(nc, this::letBound) != null ->
                    structural(Pipelines.classEmptinessRewrite(nc,
                            this::objectSpace),
                            RoutingContext.routedContext(nc, context, specs, letBindings.entrySet().stream()
                                    .<TypedSpec>map(e -> new com.legend.compiler.spec.typed.TypedLet(e.getKey(),
                                            e.getValue(), e.getValue().info())).toList()));
            // the identity of a mapped instance as a value (lite's elementId, the Cypher island's identity,
            // docs/CYPHER_TCK_TO_ZERO_PLAN_2026_10_17.md W2, 2026-10-17): the class's primary-key pseudo-binding
            // (the mapping's ~primaryKey, else the main table's PRIMARY KEY: ClassSources.pseudoBindings) read as
            // text through the ordinary property funnel
            case TypedNativeCall nc
                    when com.legend.builtin.NativeFn.ResolverForm.of(nc.callee().id()).orElse(null)
                            == com.legend.builtin.NativeFn.ResolverForm.ELEMENT_ID
                    && nc.args().size() == 1 && objectSpace(nc.args().get(0)) ->
                    resolveNode(elementIdRead(nc, context), context);
            // scalar/relation NATIVES over chains bottoming at a getAll:
            // args resolve structurally; CLASS-typed emptiness rewrites
            // FIRST (constant-project relation -> lowerer EXISTS; map §2).
            case TypedNativeCall nc ->
                    structural(Pipelines.classEmptinessRewrite(nc,
                            this::objectSpace), context);
            // collection literal whose ELEMENTS carry class chains:
            // each element resolves independently, structurally
            case com.legend.compiler.spec.typed.TypedCollection col ->
                    structural(col, context);
            // a CAST over a chain bottoming at a getAll (typed reads like
            // getFloat = cast(columnRead(chain))): the source resolves
            // structurally, the cast rides along
            case com.legend.compiler.spec.typed.TypedCast tc ->
                    structural(tc, context);
            case TypedNewInstance ni when ConstructedRowForm.chains(ni, this::objectSpace) > 0 -> rowForm(ni, context);
            case TypedPropertyAccess vpa   // genericType().rawType (M3)
                    when GenericTypeReflection.matches(vpa) ->
                    GenericTypeReflection.resolve(vpa, x -> resolveNode(x, context),
                            f -> {
                                Context sc = RoutingContext.spineContext(vpa, context, this::fromContext);
                                return sources.get(dispatch(sc, f), f, sc).pipeline();
                            },
                            ctx.elementFqns());
            // TDS.csv over a relation-shaped chain: structural, the lowerer renders
            case TypedPropertyAccess csvRead when Anchors.tdsCsvRead(csvRead, this::anchored) != null ->
                    structural(java.util.Objects.requireNonNull(Anchors.tdsCsvRead(csvRead, this::anchored)), context);
            // BARE value read over a class chain = auto-map sugar (Pipelines)
            case TypedPropertyAccess vpa when anchored(vpa.source()) -> {
                TypedSpec am = Pipelines.literalOrAutoMapRead(vpa);
                if (am == null) {
                    throw new NotImplementedException("class query under"
                            + " TypedPropertyAccess is not resolvable yet"
                            + " (H2 vocabulary)" + Anchors.debugSuffix(n));
                }
                yield resolveNode(am, context);
            }
            // a BARE lambda VALUE is DATA — but a SELF-CONTAINED query
            // beneath it has no other owner (SubQueryLift.resolveClosed
            // javadoc): resolve those, and the closed class queries
            // (SubQueryLift.resolveClosedQueries); leave param-dependent
            // reads as data
            case com.legend.compiler.spec.typed.TypedLambda l ->
                    l.mapChildren(b -> SubQueryLift.resolveClosedQueries(SubQueryLift.resolveClosed(b,
                            new java.util.LinkedHashSet<>(l.parameters()),
                            r -> resolveNode(r, context)), r -> resolveNode(r, context)));
            case com.legend.compiler.spec.typed.TypedFrameRef fr -> fr;   // leg 3.4 step 2: a planned frame's reference is resolved already
            // a reloaded slice's relation (B2d.2), an execute's whole Result (piece 2(b)): one child resolved, envelope kept
            case com.legend.compiler.spec.typed.TypedTableSwap ts -> ts.withChildren(List.of(resolveNode(ts.source(), context)));
            case com.legend.compiler.spec.typed.TypedResultValue rv -> rv.withChildren(List.of(resolveNode(rv.values(), context)));
            // The NAMED wall: an ANCHORED variant with no arm — loud, never
            // a silent pass-through; a USER CALL wrapper names its CALLEE
            // (§8 leg 4: the census buckets by function).
            default -> throw new NotImplementedException("class query under "
                    + n.getClass().getSimpleName()
                    + (System.getenv("LL_TMP_DEBUG") != null ? " <<" + Anchors.compact(n, 7) + ">>" : "")
                    + (n instanceof TypedUserCall wuc
                            ? "[" + wuc.callee().qualifiedName() + "]"
                            : "")
                    + " is not resolvable yet (H2 vocabulary)");
        };
    }

    /** A CONSTRUCTED INSTANCE over a STORE ROW (ConstructedRowForm). */
    private TypedSpec rowForm(TypedNewInstance ni, Context context) {
        return ConstructedRowForm.resolve(ni, this::objectSpace, () -> freshVarCounter++,
                this::resolvedScalarMapProject, this::structural, context);
    }

    /** Relation-space wrapper rebuild: children resolve, withChildren
     * reassembles — no field can be re-founded by hand. */
    private TypedSpec structural(TypedSpec n, Context context) {
        return n.mapChildren(k -> resolveNode(k, context));
    }

    /** The element CLASS of an object-space chain (for synthetic lambdas). */
    /** The NAV-SLOT correlation pass: a demanded navigate step whose lifted
     * head carries a CORRELATED predicate gets it ANDed into the step\u0027s
     * own condition (parentRow, targetTableRow — both in scope) BEFORE
     * materialization, via the association route\u0027s exact composition. */
    private TypedSpec augmentNavPredicates(TypedSpec pipe, ClassSource cs,
            Map<String, String> navHeadByAlias, Set<String> demandedNavs,
            Set<String> composed,
            Map<String, Substitution.AssocSub> parentAssocs,
            Map<String, NavMaterializer.NavMat> navMats) {
        // audit 21b F1: this walk must reach every navigate step
        // Pipelines.navSteps reaches — a scalar-through-join PM declared
        // after the class-typed Join PM leaves the TypedNavigate below a
        // TypedJoinSlot, and skipping it silently DROPPED the correlated
        // conjunct (PM-declaration-order wrong rows). The spine arms here
        // mirror navSteps' node set; materializeRoot's composed-or-loud
        // check backstops any spine node this walk still misses.
        if (pipe instanceof TypedNavigate nav && nav.alias().isPresent()) {
            TypedSpec src = augmentNavPredicates(nav.source(), cs,
                    navHeadByAlias, demandedNavs, composed, parentAssocs,
                    navMats);
            String head = navHeadByAlias.getOrDefault(nav.alias().get(),
                    nav.alias().get());
            TypedLambda corr = synthetics.correlatedPred(head);
            if (corr != null && demandedNavs.contains(nav.alias().get())
                    && nav.target() instanceof TypedGetAll ga) {
                ClassSource target = sources.navTarget(cs, ga.classFqn(), nav, head);
                NavMaterializer.NavMat mat = navMats.get(nav.alias().get());
                TypedLambda aug = assocMaterial.andCorrelatedIntoCondition(temporal, head,
                        nav.predicate(), corr, cs, target,
                        mat != null ? mat.slotPrefixes() : Map.of(),
                        parentAssocs,
                        mat != null ? mat.subNavs() : Map.of());
                composed.add(nav.alias().get());
                return nav.withSourceAndPredicate(src, aug, nav.info());
            }
            return src == nav.source() ? pipe : nav.withSource(src, nav.info());
        }
        if (pipe instanceof TypedFilter f) {
            TypedSpec src = augmentNavPredicates(f.source(), cs,
                    navHeadByAlias, demandedNavs, composed, parentAssocs,
                    navMats);
            return src == f.source() ? pipe
                    : f.rebuilt(src, f.predicate(), f.info());
        }
        if (pipe instanceof com.legend.compiler.spec.typed.TypedJoinSlot js) {
            TypedSpec src = augmentNavPredicates(js.source(), cs,
                    navHeadByAlias, demandedNavs, composed, parentAssocs,
                    navMats);
            return src == js.source() ? pipe
                    : new com.legend.compiler.spec.typed.TypedJoinSlot(src,
                            js.alias(), js.target(), js.condition(), js.frameName(), js.info());
        }
        return pipe;
    }

    /** A CORRELATED lifted predicate is only applicable at the association
     * route's join CONDITION (both rows in scope). Every OTHER consumer of
     * a synthetic head must refuse LOUDLY — applying only the closed
     * predicates would silently DROP the correlation (wrong rows). */
    private void requireNoCorrelatedPred(String head, String where) {
        requireNoCorrelatedPred(synthetics, head, where);
    }

    static void requireNoCorrelatedPred(SyntheticHeads synthetics, String head,
            String where) {
        if (synthetics.correlatedPred(head) != null) {
            throw new NotImplementedException("correlated filtered navigation"
                    + " '" + SyntheticHeads.realHead(head) + "' is not"
                    + " supported on the " + where + " route yet (the"
                    + " predicate reads the outer row)");
        }
    }

    /** A scalar property read over an object-space chain as the
     * single-column projection: EMBEDDED (non-assoc) class-hop prefixes
     * peel INTO the reading lambda (the funnel's embedded dispatch owns
     * them); ASSOCIATION hops stay in the chain for the flatten
     * (collectOpChain re-roots at their target). */
    private TypedSpec scalarReadAsProject(TypedPropertyAccess pa,
            Context context) {
        java.util.Deque<TypedSpec> path = new java.util.ArrayDeque<>();
        TypedSpec src = pa.source();
        // ALL class hops (association AND embedded) peel into the lambda:
        // the funnel's positional rules own scalar path explosion - it
        // routes associations through the full demand machinery (union
        // dispatch, otherwise, navigate slots), which the flatten's direct
        // AssociationBinding lookup cannot yet match. The flatten serves
        // only the CLASS-RESULT shapes (bare class root, class-result
        // maps), where no consuming lambda exists.
        while (Questions.isRead(src)
                && Type.asClassType(src.info().type()) instanceof Type.ClassType) {
            path.addFirst(src);
            src = Questions.readOf(src);
        }
        // a ROW-COUNT op below the hops (first()/limit/drop/slice): a
        // TO-MANY hop peeled into the lambda would join BENEATH the op
        // and the op would count the fanned rows (A.all()->first()
        // .links.tag returned ONE link). The outermost to-many hop and
        // everything under it stay in the chain — flatten hops join
        // ABOVE the op; the to-one remainder still peels.
        if (FlattenOps.rowCountOpBelow(src)) {
            List<TypedSpec> hops = new ArrayList<>(path);
            int cut = -1;
            for (int i = 0; i < hops.size(); i++) {
                if (hops.get(i).info().multiplicity().isMany()) {
                    cut = i;
                }
            }
            if (cut >= 0) {
                src = hops.get(cut);
                path = new java.util.ArrayDeque<>(hops.subList(cut + 1, hops.size()));
            }
        }
        Type rootClass = sourceClassType(src);
        TypedSpec read = new TypedVariable("p", ExprType.one(rootClass));
        boolean toOnePath = true;
        for (TypedSpec hp : path) {
            read = Questions.replaced(hp, Questions.readOf(hp), read);
            toOnePath &= !hp.info().multiplicity().isMany();
        }
        // the leaf read inside the lambda is PER ROW: over an all-to-one
        // path its multiplicity is the property's own, not the chain's
        // [*] (a witness-gated cast read stamps its carrier from it)
        ExprType leafInfo = pa.info();
        if (toOnePath && pa.info().multiplicity().isMany()
                && Type.asClassType(read.info().type()) instanceof Type.ClassType lc) {
            leafInfo = ctx.findProperty(lc.fqn(), pa.property())
                    .map(pr -> new ExprType(pa.info().type(), pr.multiplicity()))
                    .orElse(pa.info());
        }
        read = new TypedPropertyAccess(read, pa.property(), leafInfo);
        TypedLambda fn = new TypedLambda(List.of("p"), List.of(read),
                new ExprType(
                        new Type.FunctionType(
                                List.of(new Type.Param(rootClass,
                                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE)),
                                new Type.Param(pa.info().type(),
                                        pa.info().multiplicity())),
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE));
        return resolvedScalarMapProject(src, fn,
                pa.info().multiplicity(), context);
    }

    /** The NAVIGATE-SLOT flatten route: materialize the source pipeline
     * with the hop's TypedNavigate step DEMANDED (the same machinery the
     * funnel uses), then re-root at the step's target class with bindings
     * re-pointed through the slot prefix. */
    private ClassSource flattenNavSlot(ClassSource src, String hop, String alias,
            TypedNavigate step, Set<String> downstreamHeads,
            Set<List<String>> downstreamPaths,
            Map<String, Substitution.AssocSub> provOut,
            List<TypedSpec> belowOps, Context context,
            boolean rowPreserving) {
        if (!(step.target() instanceof TypedGetAll tg)) {
            throw new NotImplementedException("class flatten through a"
                    + " CHAINED navigate step ('" + alias
                    + "') is not supported yet");
        }
        String targetClass = tg.classFqn();
        ClassSource t = sources.navTarget(src, targetClass, step, hop);
        // DOWNSTREAM demand (#63): heads read off the re-rooted target
        // dispatch through its OWN nav/slot steps — materialize them INTO
        // the hop (composed prefixes employees_firm_*); provenance
        // AssocSubs give the dispatch route. Un-demanded steps strip.
        var tNavSteps = Pipelines.navSteps(t.pipeline());
        Set<String> tSlots = Pipelines.slotAliases(t.pipeline());
        Set<String> tSlotDemand = new LinkedHashSet<>();
        Set<String> tNavDemand = new LinkedHashSet<>();
        Map<String, String> headNavAlias = new LinkedHashMap<>();
        // another reading of a property already joined, at another date or through another filter, joins on its own
        Map<String, String> otherHeads = new LinkedHashMap<>();
        Map<String, Substitution.SubNav> otherSubNavs = new LinkedHashMap<>();
        // hop-colliding below-ops HOIST above the materialization; their
        // tail heads extend the hop's own demand (leg slice 2)
        FlattenOps.BelowSplit bsp = FlattenOps.splitBelowOps(belowOps, src,
                alias, Pipelines.navSteps(src.pipeline()).keySet(),
                end -> ctx.findAssociationOf(src.classFqn(), end).isPresent());
        Set<String> allHeads = new LinkedHashSet<>(downstreamHeads);
        allHeads.addAll(bsp.hopTailHeads());
        final Set<List<String>> targetReads = new LinkedHashSet<>(downstreamPaths);
        for (List<String> read : assocMaterial.readsOfConditions(t, downstreamPaths, allHeads)) {
            targetReads.add(read);
            allHeads.add(read.get(0));
        }
        for (String h : allHeads) {
            TypedSpec hb = t.bindings().get(SyntheticHeads.realHead(h));
            if (hb == null) {
                continue;
            }
            String na = InnerDemand.navSlotAlias(hb, t.rowVar(), tNavSteps.keySet());
            if (na != null) {
                tNavDemand.add(na);
                (headNavAlias.containsValue(na) ? otherHeads : headNavAlias).put(h, na);
                continue;
            }
            CorrelatedSubselects.collectAliasReads(hb, t.rowVar(), tSlots,
                    tSlotDemand);
        }
        final Set<String> fSlotDemand =
                Pipelines.closeOverConditions(t.pipeline(), tSlotDemand);
        final Set<String> fNavDemand = tNavDemand;
        bsp.hopTailHeads().forEach(h -> targetReads.add(List.of(h)));
        Pipelines.Materialized[] innerM = new Pipelines.Materialized[1];
        Map<String, NavMaterializer.NavMat> nestedMats = new LinkedHashMap<>();
        TypedSpec spliced = src.pipeline();
        if (!bsp.spliceOps().isEmpty()) {
            // non-colliding below-ops splice with THE factory's materials
            // (docs/NESTED_SCOPE_REGISTRIES.md — the Map.of() registries
            // walled multi-hop reads here, fe96e380)
            BelowScope bsc = belowScope(src, bsp.spliceOps(), context, unjoined(src));
            spliced = FlattenOps.spliceBelow(bsc.pipeline(),
                    bsp.spliceOps(), bsc.sub());
        }
        // HOISTED filters read the SOURCE row too ($p.extraInformation ==
        // $p.firm.legalName): their source-side slot-backed heads demand
        // the source's own join slots — without this the slot strips and
        // the hoisted rewrite walls (witness testUnionToUnionJoinSequence
        // WithMultipleChildrenInUnionSourceTree; engine: the slot table
        // left-joins off the root beside the hop's union OR-join)
        Set<String> srcSlots = Pipelines.slotAliases(src.pipeline());
        Set<String> srcSlotDemand = new LinkedHashSet<>(tablesRead(src, bsp.spliceFull()));
        Set<List<String>> srcReads = new LinkedHashSet<>(bsp.spliceFull());
        for (TypedSpec hop0 : bsp.hoisted()) {
            if (!(hop0 instanceof TypedFilter hf)) {
                continue;   // applyHoisted walls non-filter kinds loudly
            }
            hf.predicate().body().forEach(b -> FlattenOps.consumedPaths(b, hf.predicate().parameters().get(0), srcReads));
            Set<String> hh = new LinkedHashSet<>();
            InnerDemand.collectParamPathHeads(hf.predicate(),
                    hf.predicate().parameters().get(0), hh);
            for (String h : hh) {
                TypedSpec hb = src.bindings().get(SyntheticHeads.realHead(h));
                if (hb != null) {
                    CorrelatedSubselects.collectAliasReads(hb, src.rowVar(),
                            srcSlots, srcSlotDemand);
                }
            }
        }
        // a UNION source: the step's condition reads its source-side keys
        // off the union row — the member threads must project them
        if (Pipelines.containsConcatenate(spliced)) {
            Set<String> stepSrcReads = new LinkedHashSet<>();
            for (TypedSpec pb : step.predicate().body()) {
                Pipelines.collectVarReads(pb, step.predicate().parameters().get(0),
                        stepSrcReads);
            }
            spliced = StackBuilder.demandBelow(spliced, stepSrcReads);
        }
        final TemporalFrame dates = temporal;
        Pipelines.Materialized m = Pipelines.materialize(
                spliced,
                Pipelines.closeOverConditions(spliced, srcSlotDemand),
                java.util.Set.of(alias),
                src.classFqn(),
                (a, tc) -> {
                    // the slot's target; its OWN steps are the nested ones
                    ClassSource ownerT = sources.navTarget(src, tc, ClassSources.stepOf(src, a), hop);
                    Pipelines.Materialized im = Pipelines.materialize(
                            ownerT.pipeline(),
                            tc.equals(targetClass) ? fSlotDemand : java.util.Set.of(),
                            tc.equals(targetClass) ? fNavDemand : java.util.Set.of(),
                            tc,
                            (a2, tc2) -> navProvenance.nestedTarget(navMaterializer, dates,
                                    hop, ownerT, a2, tc2, headNavAlias, downstreamPaths, nestedMats));
                    TypedSpec behind = dates.behindAt(ownerT, hop, im, targetReads, headNavAlias);
                    if (!tc.equals(targetClass)) {
                        return behind;
                    }
                    innerM[0] = im;
                    return navMaterializer.foldExtraSubIdentities(dates, ownerT, behind, otherSubNavs, otherHeads,
                            FlattenOps.tailsOf(otherHeads.keySet(), downstreamPaths), tNavSteps, hop,
                            dates.contextAt(hop, tc, dates.handedDown(hop)));
                });
        Map<String, String> navigations = navigationsOf(src, bsp.spliceFull());
        navigations.put(alias, hop);
        m = new Pipelines.Materialized(dates.applyJoinTemporalFilters(m.pipeline(), src, JoinDates.of(dates, src, null,
                dates.root(), srcReads, navigations, m.slotPrefixes())), m.slotPrefixes(), m.stripped());
        String prefix = m.slotPrefixes().get(alias);
        if (prefix == null) {
            throw new IllegalStateException("resolver bug: demanded navigate"
                    + " slot '" + alias + "' produced no prefix");
        }
        Map<String, String> innerPrefixes = innerM[0] == null
                ? Map.of() : innerM[0].slotPrefixes();
        // binding pre-rewrite uses JOINSLOT prefixes only: a nav-HEAD
        // binding is a bare class-typed slot read (provenance AssocSub
        // dispatches it) — the row-read rewriter would throw on it
        Map<String, String> innerSlotOnly = new LinkedHashMap<>(innerPrefixes);
        innerSlotOnly.keySet().removeAll(fNavDemand);
        Map<String, Substitution.SubNav> hopSubNavs = navProvenance.registerHopHeads(
                t, prefix, headNavAlias, innerPrefixes, tNavSteps, nestedMats, provOut);
        otherSubNavs.forEach((h, sub) -> navProvenance.register(provOut, h, prefix, sub, t));
        hopSubNavs.putAll(otherSubNavs);
        // audit 21b F3 + POSITIONAL rule: value/graph terminals re-stamp
        // the hop's join INNER (a phantom all-null object must not
        // serialize/count); TDS terminals keep materialize's LEFT —
        // the engine's null rows are asserted by the corpus.
        TypedSpec innerized = rowPreserving ? m.pipeline()
                : FlattenOps.innerizeFlattenJoin(m.pipeline(), prefix);
        m = new Pipelines.Materialized(innerized, m.slotPrefixes(),
                m.stripped());
        if (!bsp.hoisted().isEmpty()) {
            // colliding below-ops apply HERE: reads through the hop head
            // dispatch via the hop's AssocSub (prefix + inner prefixes) —
            // row-equivalent to below-application under the INNER hop
            Map<String, Substitution.AssocSub> hopAssocs =
                    new LinkedHashMap<>();
            for (String hh : bsp.hopHeads()) {
                hopAssocs.put(hh, new Substitution.AssocSub(prefix,
                        t.rowVar(), t.bindings(), targetClass,
                        Pipelines.slotAliases(t.pipeline()), innerPrefixes,
                        null, null, temporal.milestoneColumnsOf(
                                t.pipeline(), targetClass), hopSubNavs));
            }
            final Pipelines.Materialized mf = m;
            String hv = CorrelatedSubselects.freshRowVar(src, bsp.hoisted(),
                    m.pipeline(), List.of(), List.of(), Map.of(),
                    () -> freshVarCounter++);
            m = new Pipelines.Materialized(
                    FlattenOps.applyHoisted(m.pipeline(), bsp.hoisted(),
                            fn -> substitution(src, mf, hopAssocs, Set.of(),
                                    Map.of(), Map.of(), Map.of(), true, hv, fn)
                                    .rewriteLambda(fn)),
                    m.slotPrefixes(), m.stripped());
        }
        Type.RelationType row =
                Type.requireRelationSchema(m.pipeline().info().type());
        ExprType rowInfo = new ExprType(row,
                com.legend.compiler.element.type.Multiplicity.Bounded.ONE);
        Map<String, TypedSpec> bindings = new LinkedHashMap<>();
        for (var e : t.bindings().entrySet()) {
            // scalar-through-slot bindings flatten onto the materialized
            // target row FIRST (inner slot prefixes), then the hop prefix
            TypedSpec b = e.getValue();
            if (!innerSlotOnly.isEmpty()
                    && !(Pipelines.unwrapToOne(b) instanceof TypedNewInstance)) {
                b = Pipelines.rewriteRowReads(b, t.rowVar(), innerSlotOnly,
                        Set.of(), java.util.function.UnaryOperator.identity());
            }
            bindings.put(e.getKey(), FlattenOps.prefixBinding(b,
                    t.rowVar(), prefix, src.rowVar(), rowInfo));
        }
        return new ClassSource(src.mappingFqn(), targetClass, t.setId(),
                m.pipeline(), src.rowVar(), bindings, row, src.merged() || t.merged(), src.context())
                .withComposedPrefix(prefix);
    }

    /** The objects {@code held}, one in each row of {@code src} that {@code belowOps} leave: an embedded object is there
     *  wherever the row it is kept in is. */
    private ClassSource heldInTheRow(ClassSource src, TypedNewInstance held, List<TypedSpec> belowOps, Context context) {
        TypedSpec rows = src.pipeline();
        if (!belowOps.isEmpty()) {
            BelowScope below = belowScope(src, belowOps, context, unjoined(src));
            rows = FlattenOps.spliceBelow(below.pipeline(), belowOps, below.sub());
        }
        return new ClassSource(src.mappingFqn(), held.classFqn(), src.setId(), rows, src.rowVar(), held.properties(),
                Type.requireRelationSchema(rows.info().type()), src.over(), src.composedPrefix(), null, src.merged(),
                src.context());
    }

    /**
     * The AUTO-MAP FLATTEN's composed source (slice 3): the class-terminal
     * hop {@code Source.all().assocEnd} re-roots the chain at the TARGET
     * class over the JOINED pipeline — source extent &#8904; target pipeline
     * on the association condition (row explosion = projection semantics),
     * target bindings re-pointed through the join prefix. JOIN KIND is
     * POSITIONAL: TDS terminals (project/groupBy) keep the engine's LEFT
     * (unmatched parents ride as null rows — corpus-asserted); value/graph
     * terminals stamp INNER = the engine READER's null-pk skip (21b F3). */
    private ClassSource flattenSource(ClassSource src, String hop,
            Context context, List<TypedSpec> ops,
            @com.legend.base.Nullable TypedSpec top,
            Set<String> extraHeads,
            Set<List<String>> extraTails,
            Map<String, Substitution.AssocSub> provOut,
            List<TypedSpec> belowOps, boolean rowPreserving) {
        belowOps = questions.planned(belowOps, src, temporal, context);
        // ROUTE by the hop's MAPPING: a class-typed Join PM is a NAVIGATE
        // SLOT (pipeline carries its TypedNavigate step); an
        // AssociationMapping end routes via the association predicate.
        Set<String> heads = FlattenOps.downstreamHeads(ops, top);
        heads.addAll(extraHeads);
        // MULTI-HOP: a hop the PREVIOUS flatten already materialized (its
        // navigate join rides the composed pipeline; provOut carries the
        // dispatch route) re-roots onto the joined columns — no second join.
        Substitution.AssocSub pre = provOut.remove(hop);
        if (pre != null) {
            return flattenMaterializedNav(src, pre, belowOps, context,
                    rowPreserving, provOut);
        }
        TypedSpec hopBinding = src.bindings().get(hop);
        if (hopBinding != null && Pipelines.unwrapToOne(hopBinding) instanceof TypedNewInstanceCast) {
            // the re-rooted source would lose the source its class is composed over
            throw new NotImplementedException("the instances of '" + hop + "' of '" + src.classFqn()
                    + "', a model-to-model property, taken as a query's own rows are not supported yet (H5c)");
        }
        var navSteps = Pipelines.navSteps(src.pipeline());
        String alias = hopBinding == null ? null
                : InnerDemand.navSlotAlias(hopBinding, src.rowVar(), navSteps.keySet());
        Set<List<String>> navTails = new LinkedHashSet<>();
        for (String h : heads) {
            navTails.add(List.of(h));
        }
        navTails.addAll(FlattenOps.downstreamPaths(ops, top));
        navTails.addAll(extraTails);
        if (alias != null) {
            return flattenNavSlot(src, hop, alias, java.util.Objects
                    .requireNonNull(navSteps.get(alias), "navSteps.get(alias)"),
                    heads, navTails, provOut, belowOps, context, rowPreserving);
        }
        // a NAVIGATE-SLOT hop off a COMPOSED source whose step was
        // stripped inside an earlier hop's target: the class's OWN step
        // spliced onto the composed row, then the slot route as usual
        // (what a record holds at a step is read by a name that only the class's own source knows)
        ClassSource withStep = hopBinding == null && RowReads.heldAt(hop) == null ? null
                : navProvenance.spliceOwnStep(src, hop);
        if (withStep != null) {
            String oa = java.util.Objects.requireNonNull(
                    ((TypedNavigate) withStep.pipeline()).alias().orElse(null));
            return flattenNavSlot(withStep, hop, oa, (TypedNavigate) withStep.pipeline(),
                    heads, navTails, provOut, belowOps, context, rowPreserving);
        }
        if (hopBinding != null && Pipelines.unwrapToOne(hopBinding) instanceof TypedNewInstance held) {
            return heldInTheRow(src, held, belowOps, context);
        }
        // DOWNSTREAM nav demand through an ASSOCIATION hop (the depth leg,
        // 2026-09-02): heads read off the re-rooted target that are the
        // target's own navigate slots materialize INTO the hop (the same
        // rule flattenNavSlot applies) and register provenance, so the
        // NEXT hop / a leaf path through them re-roots on the composed
        // columns instead of asking the target for a step it no longer
        // carries. Non-slot heads pass through the tail loop untouched.
        boolean toOneHop = !ctx.findProperty(src.classFqn(),
                SyntheticHeads.realHead(hop))
                .map(pr -> pr.multiplicity().isMany()).orElse(true);
        if (toOneHop) {
            // what is asked before a step to one object is read off the join the step makes
            readsBelow(src, belowOps).stream().filter(r -> r.size() > 1 && r.get(0).equals(hop)).forEach(r -> {
                heads.add(r.get(1));
                navTails.add(r.subList(1, r.size()));
            });
        }
        AssociationJoins.AssocJoin aj = assocMaterial.associationJoin(
                temporal, src, hop, context, false, heads, hop, navTails);
        for (var sn : aj.targetSubNavs().entrySet()) {
            navProvenance.register(provOut, sn.getKey(), aj.prefix(),
                    sn.getValue(), aj.target());
        }
        final Pipelines.Materialized m = joinedFor(src, belowOps, Set.of(hop));
        TypedSpec left = m.pipeline();
        // a CHAINED association hop (the parent is itself a flattened
        // source): a COLUMN-space condition reads the parent class's
        // physical columns, which ride the composed row under the
        // parent's prefix — re-point them (registerAssociationJoins'
        // hop>0 rule); a property-space condition is already composed
        // (its parameter row IS the composed row) and passes untouched
        TypedLambda cond = overRowOf(src, java.util.Objects.requireNonNull(aj.condition()));
        List<Type.Column> cols = new ArrayList<>(
                Type.requireRelationSchema(left.info().type()).columns());
        for (Type.Column c : aj.targetRow().columns()) {
            cols.add(new Type.Column(aj.prefix() + c.name(),
                    c.type(), c.multiplicity()));
        }
        Type.RelationType row = new Type.RelationType(cols);
        ExprType rowInfo = new ExprType(row,
                com.legend.compiler.element.type.Multiplicity.Bounded.ONE);
        final TypedLambda cond0 = cond;
        final ExprType joinInfo0 = new ExprType(Type.relation(row),
                com.legend.compiler.element.type.Multiplicity.Bounded.ONE);
        java.util.function.Function<TypedSpec, TypedSpec> joinTarget = l ->
                new TypedJoin(l, aj.targetPipeline(),
                AssociationJoins.leftKind(), cond0, Optional.of(aj.prefix()),
                // a VIEW-backed target joins as a frame NAMED BY THE VIEW
                // (legalentity_view_0, never the physical table's group)
                ViewFrames.frameNameOf(ctx, sources, aj.target()),
                joinInfo0, false /* resolver-synth */);
        TypedSpec joined;
        // a cut counts objects: a list read off the one the step leads to is joined above it
        boolean above = FlattenOps.readLists(ops, top) && belowOps.stream().anyMatch(FlattenOps::cuts);
        if (!belowOps.isEmpty() && toOneHop && !above) {
            // a TO-ONE hop with ops below it: the hop's own (row-
            // preserving) join comes FIRST and IS the below scope's
            // material for its head — the ops ($a.ancestor.x reads,
            // sort, first()) run over the joined row; a row-dropping
            // hop then innerizes that join. Joining the target a
            // second time after the ops doubled every column name.
            BelowScope bsc = belowScope(src, belowOps, context, new Pipelines.Materialized(
                    joinTarget.apply(left), m.slotPrefixes(), m.stripped()), Map.of(hop, aj));
            left = FlattenOps.applyBelow(bsc.pipeline(), belowOps, bsc.sub());
            joined = rowPreserving ? left
                    : FlattenOps.innerizeFlattenJoin(left, aj.prefix());
        } else {
            if (!belowOps.isEmpty()) {
                // slice 3: this splice ran with Map.of() registries — the
                // below-ops' consumed chains get the factory's materials
                // over the MATERIALIZED left (the assoc route joins above
                // it — a to-MANY hop must join ABOVE a row-count op)
                BelowScope bsc = belowScope(src, belowOps, context, m);
                left = FlattenOps.applyBelow(bsc.pipeline(), belowOps, bsc.sub());
                cols = new ArrayList<>(
                        Type.requireRelationSchema(left.info().type()).columns());
                for (Type.Column c : aj.targetRow().columns()) {
                    cols.add(new Type.Column(aj.prefix() + c.name(),
                            c.type(), c.multiplicity()));
                }
                row = new Type.RelationType(cols);
                rowInfo = new ExprType(row,
                        com.legend.compiler.element.type.Multiplicity.Bounded.ONE);
            }
            joined = new TypedJoin(left, aj.targetPipeline(),
                    rowPreserving ? AssociationJoins.leftKind() : AssociationJoins.innerKind(), cond,
                    Optional.of(aj.prefix()),
                    ViewFrames.frameNameOf(ctx, sources, aj.target()),
                    new ExprType(Type.relation(row),
                            com.legend.compiler.element.type.Multiplicity.Bounded.ONE),
                    false /* resolver-synth */);
        }
        // binding pre-rewrite uses JOINSLOT prefixes only: a nav-HEAD
        // binding is a bare class-typed slot read (the provenance
        // AssocSub dispatches it) — the row-read rewriter would throw on
        // it (the same exclusion flattenNavSlot applies)
        Map<String, String> slotOnly = new LinkedHashMap<>(aj.targetSlotPrefixes());
        var tNav = Pipelines.navSteps(aj.target().pipeline()).keySet();
        for (String navHead : aj.targetSubNavs().keySet()) {
            TypedSpec nb = aj.target().bindings().get(SyntheticHeads.realHead(navHead));
            String na = nb == null ? null
                    : InnerDemand.navSlotAlias(nb, aj.target().rowVar(), tNav);
            if (na != null) {
                slotOnly.remove(na);
            }
        }
        Map<String, TypedSpec> bindings = new LinkedHashMap<>();
        for (var e : aj.target().bindings().entrySet()) {
            // scalar-through-slot bindings flatten onto the MATERIALIZED
            // target row (W4 demandedLeaves), then prefix. Ctor bindings
            // skip: prefixBinding walks their props itself.
            TypedSpec b = e.getValue();
            if (!slotOnly.isEmpty()
                    && !(Pipelines.unwrapToOne(b) instanceof TypedNewInstance)) {
                b = Pipelines.rewriteRowReads(b, aj.target().rowVar(),
                        slotOnly, Set.of(),
                        java.util.function.UnaryOperator.identity());
            }
            bindings.put(e.getKey(), FlattenOps.prefixBinding(b,
                    aj.target().rowVar(), aj.prefix(), src.rowVar(), rowInfo));
        }
        return new ClassSource(src.mappingFqn(), aj.target().classFqn(),
                aj.target().setId(), joined, src.rowVar(), bindings, row, src.merged() || aj.target().merged(),
                src.context())
                .withComposedPrefix(aj.prefix());
    }

    /** {@code condition}, a step's from {@code of}'s objects, over their rows as an earlier step left them. */
    private TypedLambda overRowOf(ClassSource of, TypedLambda condition) {
        return of.composedPrefix().isEmpty()
                || condition.functionType().params().get(0).type().equals(of.rowType()) ? condition
                : FlattenOps.overRow(condition, of.composedPrefix(), of.rowType(), callees.coalesce());
    }

    /** MULTI-HOP flatten re-root (#63 testChainedFiltersGet): the hop's
     * target columns already ride the composed pipeline under the
     * provenance AssocSub's prefix — splice the segment below, stamp the
     * hop's join per the positional kind rule, re-point the bindings. */
    private ClassSource flattenMaterializedNav(ClassSource src,
            Substitution.AssocSub pre, List<TypedSpec> belowOps,
            Context context, boolean rowPreserving,
            Map<String, Substitution.AssocSub> provOut) {
        TypedSpec spliced = src.pipeline();
        if (!belowOps.isEmpty()) {
            // slice 3: the re-root splice ran with Map.of() registries —
            // factory materials over the composed pipeline
            BelowScope bsc = belowScope(src, belowOps, context, unjoined(src));
            spliced = FlattenOps.spliceBelow(bsc.pipeline(), belowOps,
                    bsc.sub());
        }
        TypedSpec innerized = rowPreserving ? spliced
                : FlattenOps.innerizeFlattenJoin(spliced, pre.prefix());
        Type.RelationType row =
                Type.requireRelationSchema(innerized.info().type());
        ExprType rowInfo = new ExprType(row,
                com.legend.compiler.element.type.Multiplicity.Bounded.ONE);
        Map<String, TypedSpec> bindings = new LinkedHashMap<>();
        for (var e : pre.targetBindings().entrySet()) {
            TypedSpec b = e.getValue();
            if (!pre.targetSlotPrefixes().isEmpty()
                    && !(Pipelines.unwrapToOne(b) instanceof TypedNewInstance)) {
                b = Pipelines.rewriteRowReads(b, pre.targetRowVar(),
                        pre.targetSlotPrefixes(), Set.of(),
                        java.util.function.UnaryOperator.identity());
            }
            bindings.put(e.getKey(), FlattenOps.prefixBinding(b,
                    pre.targetRowVar(), pre.prefix(), src.rowVar(), rowInfo));
        }
        ClassSource t = java.util.Objects.requireNonNull(pre.target(), "a materialized head's source");
        // the hop's OWN materialized slots (SubNav children) become the
        // provenance of the hops/paths above it
        for (var ch : pre.subNavs().entrySet()) {
            navProvenance.register(provOut, ch.getKey(), pre.prefix(),
                    ch.getValue(), t);
        }
        return new ClassSource(src.mappingFqn(), pre.targetClassFqn(),
                t.setId(), innerized, src.rowVar(), bindings, row, src.merged() || t.merged(), src.context())
                .withComposedPrefix(pre.prefix());
    }

    private static Type sourceClassType(TypedSpec chain) {
        Type t = chain.info().type();
        if (!(Type.asClassType(t) instanceof Type.ClassType)) {
            throw new IllegalStateException("resolver bug: object-space chain typed "
                    + t.typeName());
        }
        return t;
    }

    /** The scalar map/property read funnel ({@link ScalarValueReads}).
     * NULL-DROP note (COMPILER_SHORTCUT_AUDIT §5): the projection is
     * emitted UNFILTERED here by design — SQL aggregates over the cell
     * column (COUNT/listagg/SUM) skip NULLs natively, which IS pure's
     * "a collection holds no empties" on that consumption, and a WHERE
     * at this seam perturbs the un-ORDER-BY'd row order those consumers
     * ride (corpus witness: testSubAggregationMultiLevelJoinString).
     * The lowerer owns the drop at the carriers SQL does NOT null-skip:
     * LIST collects compact via {@code SqlExpr.CompactList}, and
     * row-wise COLLECTION egress filters at the root. */
    private TypedSpec resolvedScalarMapProject(TypedSpec source,
            TypedLambda mapper,
            com.legend.compiler.element.type.Multiplicity valueMult,
            Context context) {
        return resolveChain(ScalarValueReads.scalarMapAsProject(
                source, mapper, valueMult), context);
    }

    /** size()/count() over a class extent = the ROW COUNT of the resolved
     * pipeline: project ONE constant column (no slot demand — engine emits
     * select count(*)) and count the relation. */
    /** Every {@code elementId(X)} under {@code n} (the chain's lambdas included) rewritten to the read of X's
     *  identity ({@link #elementIdRead}); a lambda's own variables rewrite in place, so the read then rides the
     *  ordinary property funnel. Identity-preserving when there is nothing to rewrite. */
    private TypedSpec identityReads(TypedSpec n, Context context) {
        TypedSpec rw = n.mapChildren(k -> identityReads(k, context));
        if (rw instanceof TypedNativeCall nc
                && com.legend.builtin.NativeFn.ResolverForm.of(nc.callee().id()).orElse(null)
                        == com.legend.builtin.NativeFn.ResolverForm.ELEMENT_ID
                && nc.args().size() == 1) {
            return elementIdRead(nc, context);
        }
        return rw;
    }

    /** A class write ({@code writeInstances}, {@code mergeInstances}, {@code deleteInstances}, {@code link},
     *  {@code unlink}) as L1's statement over the table its class's mapping reads (ClassWrites). */
    private TypedSpec classWrite(TypedNativeCall nc, Context context) {
        var form = com.legend.builtin.NativeFn.ResolverForm.of(nc.callee().id()).orElseThrow();
        String classFqn = ClassWrites.classOf(nc);
        ClassSource cs = sources.get(dispatch(context, classFqn), classFqn, context);
        return ClassWrites.lower(nc, form, cs, c -> sources.get(dispatch(context, c), c, context), ctx, callees,
                assocMaterial);
    }

    /** {@code elementId($instance)} as the read of the instance's identity: its class's one primary-key
     *  pseudo-binding (the engine's precedence: the mapping's {@code ~primaryKey}, else the main table's
     *  {@code PRIMARY KEY}) as text. A class with neither has no identity: a compile error naming it; a composite
     *  key is refused by name until it is spelled. */
    private TypedSpec elementIdRead(TypedNativeCall nc, Context context) {
        TypedSpec instance = nc.args().get(0);
        if (!(Type.asClassType(instance.info().type()) instanceof Type.ClassType ct)) {
            throw new MappingResolutionException("elementId: its argument must be an instance of a class, not "
                    + instance.info().type().typeName());
        }
        String classFqn = ct.fqn();
        ClassSource cs = sources.get(dispatch(context, classFqn), classFqn, context);
        List<String> keys = cs.bindings().keySet().stream()
                .filter(com.legend.model.ClassMapping::isPrimaryKeyBinding).toList();
        if (keys.isEmpty()) {
            throw new MappingResolutionException("elementId: the class " + classFqn + " has no identity under the"
                    + " mapping " + cs.mappingFqn() + ": its mapping declares no ~primaryKey and its main table no"
                    + " PRIMARY KEY");
        }
        if (keys.size() > 1) {
            throw new com.legend.error.NotImplementedException("elementId: a composite key (" + keys.size()
                    + " columns) as the identity of " + classFqn + " is not supported yet");
        }
        // (the read composes the instance's multiplicity, as a property's does along its path)
        var mult = instance.info().multiplicity();
        if (!(mult instanceof com.legend.compiler.element.type.Multiplicity.Bounded mb)
                || !Integer.valueOf(1).equals(mb.upper())) {
            // several instances (the [*] overload: a to-many navigation): each its own identity, element-wise --
            // the concatenation over a collection would join them all (Pure's plus over String[*])
            String v = "_identity" + freshVarCounter++;
            var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
            TypedSpec each = new TypedVariable(v, new ExprType(ct, one));
            TypedSpec identity = identityText(each, classFqn, keys.get(0), cs, one);
            // (the lambda is typed by its function type, as every lambda is: {ct[1] -> String[1]})
            return new TypedMap(instance, new TypedLambda(List.of(v), List.of(identity),
                    new ExprType(new Type.FunctionType(List.of(new Type.Param(ct, one)),
                            new Type.Param(identity.info().type(), identity.info().multiplicity())), one)),
                    new ExprType(Type.Primitive.STRING, mult));
        }
        return identityText(instance, classFqn, keys.get(0), cs, mult);
    }

    /** One instance's identity as text: {@code '<class fqn>:' + toString($x.$pk)}, gated by the key's presence
     *  when the instance is optional. */
    private TypedSpec identityText(TypedSpec instance, String classFqn, String key, ClassSource cs,
            com.legend.compiler.element.type.Multiplicity mult) {
        TypedSpec binding = java.util.Objects.requireNonNull(cs.bindings().get(key));
        TypedSpec read = new TypedPropertyAccess(instance, key, new ExprType(binding.info().type(), mult));
        TypedSpec text = new TypedNativeCall(callees.toStringFn(), List.of(read),
                new ExprType(Type.Primitive.STRING, mult));
        // the identity is unique across the model: the class's FQN, a colon, the key's text (Neo4j's elementId
        // carries its type and database the same way) -- the run ['<fqn>:', text] of string::plus(String[*])
        var one = com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
        var bound = mult instanceof com.legend.compiler.element.type.Multiplicity.Bounded b
                ? new com.legend.compiler.element.type.Multiplicity.Bounded(1 + b.lower(),
                        b.upper() == null ? null : 1 + b.upper())
                : com.legend.compiler.element.type.Multiplicity.Bounded.ONE_MANY;
        TypedSpec prefixed = new TypedNativeCall(GraphEmission.stringPlusCallee(ctx), List.of(
                new com.legend.compiler.spec.typed.TypedCollection(List.of(
                        new TypedCString(classFqn + ":", new ExprType(Type.Primitive.STRING, one)), text),
                        new ExprType(Type.Primitive.STRING, bound), false, true)),
                new ExprType(Type.Primitive.STRING, mult));
        // an absent instance has NO identity: the concatenation skips an empty operand (Pure's plus over
        // String[*], the database's concat), so the key's presence gates it. Every read, not only an optional
        // instance's (an optional navigation, a left join's empty side): an element of a to-many navigation is
        // [1] in Pure, yet the database reads it as a null row where the navigation finds none (the far node of a
        // fanning hop, whose presence the Cypher island tests by its identity, 2026-10-17: ungated, the far node
        // of an empty second hop read as present under 'cls:' alone)
        var gated = mult instanceof com.legend.compiler.element.type.Multiplicity.Bounded b
                && b.upper() != null && b.upper() == 1
                ? com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE : mult;
        return new TypedIf(new TypedNativeCall(callees.isNotEmpty(), List.of(read),
                new ExprType(Type.Primitive.BOOLEAN, one)),
                prefixed,
                Optional.of(new com.legend.compiler.spec.typed.TypedCollection(List.of(),
                        new ExprType(Type.Primitive.STRING,
                                com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE))),
                new ExprType(Type.Primitive.STRING, gated));
    }

    /** Scalar-space filter over an exploded hop column: the folded source
     * is a ONE-COLUMN relation; the predicate's scalar param becomes a
     * read of that column. */
    private TypedSpec foldScalarHopFilter(TypedFilter f, Context context) {
        TypedSpec rel = resolveNode(f.source(), context);
        if (!(Type.relationSchema(rel.info().type()) instanceof Type.RelationType rt)
                || rt.columns().size() != 1) {
            throw new NotImplementedException("scalar filter over a"
                    + " class-derived collection did not fold to a"
                    + " one-column relation");
        }
        Type.RelationType.Column col = rt.columns().get(0);
        TypedSpec rowRead = new TypedPropertyAccess(
                new com.legend.compiler.spec.typed.TypedVariable(
                        "r", ExprType.one(rt)),
                col.name(), new ExprType(col.type(), col.multiplicity()));
        TypedSpec pred = Pipelines.substituteParam(specs, f.predicate(), rowRead);
        TypedLambda fn = new TypedLambda(List.of("r"), List.of(pred),
                f.predicate().info());
        return new TypedFilter(rel, fn, rel.info(), TypedFilter.Stamp.NONE /* store-rooted predicate */);
    }




    /** The node is (part of) an object-space chain — see {@link Anchors#spaceOf}. */
    private boolean objectSpace(TypedSpec s) {
        return anchors.spaceOf(s) == Space.OBJECT;
    }

    /** The distinct objects of {@code sorted}, which {@code before}, last first, made. The distinct goes under the
     *  sorts by one value an object: equal objects sort alike, and SQL sorts a DISTINCT by what it shows alone. */
    private TypedSpec instanceDistinct(ClassSource cs, Pipelines.Materialized m, TypedSpec sorted,
                                       List<TypedSpec> before, Map<TypedSpec, Substitution.AggRead> aggReads) {
        List<TypedSortBy> sorts = new ArrayList<>();
        TypedSpec pipeline = unsorted(sorted, before, aggReads, sorts);
        // dedup by the MAPPED row: own columns + TO-ONE navigation slots
        // + what those sorts read (dedup-neutral); to-many materials
        // multiply the row, stay out
        Set<String> sortReads = new LinkedHashSet<>();
        sorts.forEach(sb -> Pipelines.collectVarReads(sb.key(), sb.key().parameters().get(0), sortReads));
        Type.RelationType pipeRow =
                Type.requireRelationSchema(pipeline.info().type());
        Set<String> own = new LinkedHashSet<>();
        for (Type.Column c : cs.rowType().columns()) {
            // the row a linked object was reached from rides beside its own, and is no part of it
            if (c.name().startsWith(cs.composedPrefix())) {
                own.add(c.name());
            }
        }
        List<String> slotPfx = new ArrayList<>();
        for (var sp : m.slotPrefixes().entrySet()) {
            String prop = SyntheticHeads.realHead(sp.getKey());
            var pr = ctx.findProperty(cs.classFqn(), prop).orElse(null);
            if (pr != null && !pr.multiplicity().isMany()) {
                slotPfx.add(sp.getValue());
            }
        }
        List<Type.Column> kept = pipeRow.columns().stream()
                .filter(c -> own.contains(c.name()) || sortReads.contains(c.name())
                        || slotPfx.stream().anyMatch(c.name()::startsWith))
                .toList();
        TypedSpec out = kept.isEmpty()
                ? new TypedDistinct(pipeline, List.of(), pipeline.info())
                : new TypedDistinct(pipeline,
                        kept.stream().map(Type.Column::name).toList(),
                        new ExprType(Type.relation(new Type.RelationType(kept)),
                                pipeline.info().multiplicity()));
        for (TypedSortBy sb : sorts.reversed()) {
            out = new TypedSortBy(out, sb.key(), sb.ascending(), sb.keyAlias(), out.info());
        }
        return out;
    }

    /** {@code rows}, which {@code before}, last first, made, without the last sorts among them by one value an object:
     *  those go to {@code sorts}. */
    private static TypedSpec unsorted(TypedSpec rows, List<TypedSpec> before,
            Map<TypedSpec, Substitution.AggRead> aggReads, List<TypedSortBy> sorts) {
        TypedSpec last = before.isEmpty() ? null : before.get(0);
        if (last instanceof TypedFilter && rows instanceof TypedFilter f) {
            return f.rebuilt(unsorted(f.source(), before.subList(1, before.size()), aggReads, sorts), f.predicate(),
                    f.info());
        }
        if (last instanceof TypedSortBy asked && rows instanceof TypedSortBy sb
                && !asked.key().anyNode(n -> !aggReads.containsKey(n), ChainNormalizer::readsMany)) {
            sorts.add(sb);
            return unsorted(sb.source(), before.subList(1, before.size()), aggReads, sorts);
        }
        return rows;
    }

    /** {@code toOne(instances)}: multiplicity coercion over a class
     * collection — PASS-THROUGH in the pipeline (the engine raises on
     * N&ne;1; here the value compare sees all N and fails loud — a
     * documented, weaker-but-never-silent stand-in). */
    public static boolean isClassToOne(TypedNativeCall c) {
        return c.args().size() == 1
                && com.legend.builtin.Pure.isToOneCall(c.callee().qualifiedName());
    }

    static final String FIRST_FQN = "meta::pure::functions::collection::first";
    private static final String EQUAL_FQN = "meta::pure::functions::boolean::equal";
    private static final String EQ_FQN = "meta::pure::functions::boolean::eq";
    static final String HEAD_FQN = "meta::pure::functions::collection::head";
    static final String SORT_FQN = "meta::pure::functions::collection::sort";

    /** Statically decide an if() condition, or null when genuinely runtime. */

    /** Anchor reachability, memoized per pass — see {@link Anchors}. */
    private final Anchors anchors = new Anchors(
            pr -> trackedElementClass(pr) != null, this::constructedRow,
            this::planHandleRow);

    /** A HANDLE call whose rows are registered (at a let by the executor,
     * or on demand — ConstructedInstances.handleRows). */
    private boolean planHandleRow(TypedNativeCall pn) {
        return com.legend.compiler.element.type.PlatformTypes.handleRowClass(
                        pn.callee().id(), pn.callee().returnType()) != null
                && constructed.handleRows(pn);
    }

    /** The executor's on-demand handle-row builder (PlanAllocations): an inline lineage scan's rows. */
    public StoreResolver withHandleRegistrar(java.util.function.Function<TypedNativeCall,
            @com.legend.base.Nullable Map<String, List<List<String>>>> registrar) {
        constructed.setHandleRegistrar(registrar);
        return this;
    }

    /** The handles' rows the program holds (an execute's result and activities, a lineage scan's rows), registered
     *  under each handle's scope id; the handle then resolves as a constructed instance of its row class. */
    public StoreResolver withPlanRows(
            Map<String, Map<String, List<List<String>>>> rows) {
        rows.forEach(constructed::register);
        return this;
    }

    private boolean constructedRow(com.legend.compiler.spec.typed.TypedNewInstance ni) {
        return constructed.convertible(ni);
    }

    /** table -> rows the resolved body's constructed instances contribute. */
    /** D3 element references + the chain-position cast rules (built on
     * first use: ctx/sources are constructor-assigned). */
    private @com.legend.base.Nullable ElementReferences elementsRef;

    private ElementReferences elements() {
        if (elementsRef == null) {
            elementsRef = new ElementReferences(ctx, sources, this::dispatch,
                    callees::equal);
        }
        return elementsRef;
    }

    private @com.legend.base.Nullable String trackedElementClass(
            com.legend.compiler.spec.typed.TypedPackageableRef pr) {
        return elements().trackedElementClass(pr);
    }

    private boolean anchored(TypedSpec n) {
        return anchors.anchored(n);
    }

    static boolean containsGetAll(TypedSpec n) {
        return Anchors.containsGetAll(n);
    }

    /** Whether a class query READS THE STORE: a getAll, a tracked element
     * reference, or a table identity beneath it. Constructed instances
     * ({@code ^C(...)}) are not store reads — an object-space query over
     * them keeps the constructed-instance route. */
    private boolean storeRooted(TypedSpec n) {
        return n.anyNode(k -> k instanceof com.legend.compiler.spec.typed.TypedGetAll
                || k instanceof com.legend.compiler.spec.typed.TypedPackageableRef pr && trackedElementClass(pr) != null
                || k instanceof com.legend.compiler.spec.typed.TypedUserCall uc
                        && com.legend.compiler.spec.typed.StoreElementIdentity.isTableIdentity(uc));
    }

    /** Every {@code getAll} class FQN beneath {@code n} — D1's tracked-
     * classifier gate reads the FULL descent (a nested user-class fetch
     * under a metamodel chain must keep the wall). */
    private void collectGetAllClasses(TypedSpec n,
            java.util.Set<String> out) {
        if (n instanceof com.legend.compiler.spec.typed.TypedGetAll g) {
            out.add(g.classFqn());
        }
        // an element REFERENCE of a tracked metaclass is a fetch of that
        // metaclass (D3, collectOpChain) — it needs the same context
        if (n instanceof com.legend.compiler.spec.typed.TypedPackageableRef pr
                && trackedElementClass(pr) != null) {
            out.add(java.util.Objects.requireNonNull(trackedElementClass(pr)));
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedNewInstance cni
                && constructed.convertible(cni)) { out.add(cni.classFqn()); }
        // a store TABLE identity is a fetch of the Table metaclass (D2)
        if (n instanceof com.legend.compiler.spec.typed.TypedUserCall uc
                && com.legend.compiler.spec.typed.StoreElementIdentity.isTableIdentity(uc)) {
            out.add(ElementReferences.TABLE_METACLASS);
        }
        for (TypedSpec c : n.children()) {
            collectGetAllClasses(c, out);
        }
    }


    // =====================================================================
    // Object-space chain resolution (the H2 heart)
    // =====================================================================

    private TypedSpec resolveChain(TypedSpec top, Context context) {
        // a from() further in may name the mapping that this one leaves out
        if (RoutingContext.spineContext(top, context, this::fromContext).isNone()) {
            // D1 (METAMODEL_STORE_HANDOFF.md §2): a registry-tracked
            // metamodel classifier's store is INTRINSIC — with no
            // execution context, the resolver supplies the SYSTEM
            // metamodel mapping. User classes are untouched: the loud
            // wall stays (a forgotten ->from() must not return []).
            java.util.Set<String> fetched = new java.util.HashSet<>();
            collectGetAllClasses(top, fetched);
            // "intrinsic" = bound in the SYSTEM mapping (the registry's
            // extents are a subset: every seeded metaclass is mapped
            // there, and so are the metaclasses reached by navigation —
            // SetImplementation, Table — whose rows the seed derives)
            if (!fetched.isEmpty() && fetched.stream().allMatch(
                    elements()::intrinsicClass)) {
                context = Context.ofMapping(
                        com.legend.builtin.SystemMetamodel.MAPPING_FQN);
            } else {
                throw new MappingResolutionException(
                        "class query requires an execution context: add"
                                + " ->from(mapping, runtime) or supply a runtime");
            }
        }
        // EVERY chain resolution (nested ones via ANY recursion path)
        // restores the caller's temporal frame on exit (T1.3 class kill)
        TemporalFrame caller = temporal;
        try {
            return readThroughExecuteValues(top, resolveRows(top, context));
        } finally {
            temporal = caller;
        }
    }

    /** A serialize read as an {@code execute(...)}'s values
     * ({@code TypedSerialize.readThroughExecuteValues}, what the program wrote)
     * resolves to a graph carrying the same fact (its root's presentation was the
     * plan style's until census C12c, 2026-12-03: lite's array on
     * every door, legend-engine's fold printed at the edge, compat.PrintedSides;
     * no lowering reads the fact now). A serialize terminal always
     * resolves to its graph; anything else is a resolver bug, loud (Invariant 4:
     * the fact is never dropped silently). */
    private static TypedSpec readThroughExecuteValues(TypedSpec top, TypedSpec resolved) {
        if (!(top instanceof TypedSerialize sz) || !sz.readThroughExecuteValues()) {
            return resolved;
        }
        if (!(resolved instanceof TypedSerializeGraph g)) {
            throw new IllegalStateException("resolver bug: a serialize read as an execute()'s"
                    + " values resolved to " + resolved.getClass().getSimpleName()
                    + ", not its graph");
        }
        return g.readThroughExecute();
    }

    /**
     * Resolve one object-space chain (SCAN-THEN-MATERIALIZE, plan §2.2):
     * collect the ops, scan the user lambdas for demand, materialize the
     * pipeline (demanded slots -> prefixed LEFT joins; un-demanded slots
     * CANCELLED), THEN fold the ops back on with substitution against the
     * final row type. No restamp pass exists.
     */

    /** PHASE output: navigate-slot registration — the demanded slots and
     * nav steps, their materialized targets (NavMaterializer.NavMat trees), the per-head
     * substitution material, and the SECOND-identity extras routed to the
     * association fold (per-use join identity). */
    private record NavPlan(Set<String> demanded, Set<String> demandedNavs,
            Map<String, Substitution.AssocSub> assocs,
            Map<String, NavMaterializer.NavMat> navMats,
            Map<String, List<List<String>>> navTails,
            Map<String, String> navHeadByAlias,
            Map<String, String> extraNavHeads,
            Map<String, List<List<String>>> extraNavTails,
            Map<String, TypedNavigate> navSteps,
            Map<String, String> corrNavHeads,
            Map<String, TypedLambda> compositeConds) {}

    /** PHASE — slot + navigate-step demand: heads whose bindings read
     * join slots demand them; class-typed Join PM heads materialize their
     * targets (recursively, with per-hop temporal context) and register
     * the head substitution material under the chain key. */
    /** Filter/sortBy op-lambda demand: filter predicates feed filterPaths
     * (membership scan + corrPred outer demand), sortBy keys feed the
     * projection-side agg scan — the ENTRY RULE holds (scans enter through
     * lambda BODIES, never the lambda node). */
    private void collectOpDemand(List<TypedSpec> ops, ClassSource cs,
            Set<List<String>> filterPaths, Set<List<String>> projectionPaths,
            Map<String, List<AggDemand>> aggDemands) {
        for (TypedSpec op : ops) {
            if (op instanceof TypedFilter f) {
                for (TypedSpec b : f.predicate().body()) {
                    InnerDemand.memberScan(b, f.predicate().parameters().get(0), cs,
                            filterPaths, this::isToManyAssocHead);
                    InnerDemand.existsKindScan(b,
                            f.predicate().parameters().get(0), cs,
                            this::isToManyAssocHead, false);
                }
                // #69: outer reads in corrPreds may root at THIS filter's
                // param too (the RhsFilter family) — same parent demand
                // as the terminal-lambda scan
                synthetics.corrPredOuterDemand(f.predicate(), filterPaths);
            }
            if (op instanceof TypedSortBy sb) {
                for (TypedSpec b : sb.key().body()) {
                    CorrelatedSubselects.aggScan(b, sb.key().parameters().get(0), cs,
                            aggDemands, projectionPaths,
                            this::isToManyAssocHead, this::isAssocOrNavHead);
                }
            }
        }
    }



    private NavPlan registerNavigations(ClassSource cs,
            Set<List<String>> paths, Set<String> splitChains) {
        Set<String> slotAliases = Pipelines.slotAliases(cs.pipeline());
        Set<String> demanded = new LinkedHashSet<>(
                JoinDates.tablesOf(temporal, cs, null, temporal.root(), paths).keySet());

        // Navigate-step (class-typed Join PM) demand: a 2-hop path whose
        // head binding reads a navigate slot ($row.alias, class-typed)
        // demands that step; its target joins as the class's own pipeline.
        var navSteps = Pipelines.navSteps(cs.pipeline());
        Set<String> demandedNavs = new LinkedHashSet<>();
        Map<String, Substitution.AssocSub> assocs = new LinkedHashMap<>();
        Map<String, List<List<String>>> navTails =
                new LinkedHashMap<>();
        Map<String, String> navHeadByAlias = new LinkedHashMap<>();
        // SECOND identities on one physical slot (date-fingerprinted /
        // filter-lifted synthetic heads beside the base): the slot
        // materializes once for the FIRST identity; every other identity
        // emits its OWN prefixed join from the same nav material (engine:
        // joins keyed by date / per-use). headKey → slot alias, + tails.
        Map<String, String> extraNavHeads = new LinkedHashMap<>();
        Map<String, List<List<String>>> extraNavTails =
                new LinkedHashMap<>();
        Map<String, String> corrNavHeads = new LinkedHashMap<>();
        // slot claims resolve PLAIN-first (stable): the plain identity
        // keeps the physical slot; EVERY synthetic identity (#dN/#fN/#cN
        // — batch 7 co-occurrence) takes the extra prefixed route
        // (alias_fN_), else the plain identity's prefix collides with
        // the slot's columns (the duplicate-employees_ID class).
        List<List<String>> orderedPaths = new ArrayList<>(paths);
        orderedPaths.sort(java.util.Comparator.comparingInt(
                pp -> pp.get(0).indexOf('#') >= 0 ? 1 : 0));
        for (List<String> path : orderedPaths) {
            if (path.size() < 2) {
                continue;
            }
            TypedSpec headBinding = cs.bindings().get(SyntheticHeads.realHead(path.get(0)));
            if (headBinding == null) {
                continue;   // association heads (below)
            }
            TypedSpec navRead = OccurrenceBundling.otherwiseNavRead(headBinding, path, cs,
                    navSteps.keySet());
            if (navRead == null) {
                continue;   // embedded leaf: parent-alias read, no join
            }
            // EMBEDDED head: the path walks INTO the ^Inner ctor — the
            // navigate-slot demand comes from the ctor's MID property expr
            // ($p.classification.system.name where classification is
            // embedded and system a class-typed Join sub-PM hoisted onto
            // the owner pipeline); the AssocSub registers under the DOTTED
            // key, which rewritePath's chain lookup already consumes.
            int mid = 1;
            TypedSpec drill = navRead;
            while (true) {
                TypedSpec inner = drill;
                if (inner instanceof TypedNativeCall tc1 && tc1.args().size() == 1
                        && com.legend.builtin.Pure.isToOneCall(tc1.callee().qualifiedName())) {
                    inner = tc1.args().get(0);
                }
                if (inner instanceof TypedNewInstance ni
                        && mid + 1 < path.size()
                        && ni.properties().containsKey(
                                SyntheticHeads.realHead(path.get(mid)))) {
                    // a SYNTHETIC mid component drills by its REAL property;
                    // the parked pred applies at slot materialization (#70)
                    drill = ni.properties().get(
                            SyntheticHeads.realHead(path.get(mid)));
                    mid++;
                } else {
                    drill = inner;
                    break;
                }
            }
            String alias = InnerDemand.navSlotAlias(drill, cs.rowVar(), navSteps.keySet());
            if (alias == null) {
                continue;
            }
            String headKey = String.join(".", path.subList(0, mid));
            // a lifted head's predicate reads are TAILS too: they pull the
            // target's own slots exactly like demanded leaves
            List<List<String>> predTails =
                    synthetics.predTailsFor(path, mid);
            // JOIN IDENTITY: a SECOND head identity on one physical slot
            // routes through its own prefixed join (below) — the slot
            // itself materializes once for the first identity.
            String priorHead = navHeadByAlias.get(alias);
            if (priorHead != null && !priorHead.equals(headKey)) {
                extraNavHeads.putIfAbsent(headKey, alias);
                List<List<String>> et = extraNavTails
                        .computeIfAbsent(headKey, k -> new ArrayList<>());
                et.add(path.subList(mid, path.size()));
                et.addAll(predTails);
                continue;
            }
            // the head's TAIL paths drive the target's OWN slot demand
            // (nested navigation: $a.b.c.pk materializes b's target WITH
            // its c slot; the leaf reads the composed prefix b_c_pk)
            navTails.computeIfAbsent(alias, k -> new ArrayList<>())
                    .add(path.subList(mid, path.size()));
            navTails.get(alias).addAll(predTails);
            navHeadByAlias.put(alias, headKey);
            // #69 EXPLODING parent-copy reroute: a correlated pred whose
            // OUTER reads hop a parent NAV can never compose on the flat
            // navigate step's ON — the head leaves the slot spine (the
            // slot stays unmaterialized) and joins as an AssocJoin whose
            // target is the parent-copy subselect (fold 2b).
            if (assocMaterial.explodingReroutePred(path, mid) != null
                    && !demandedNavs.contains(alias)) {
                // (69b) the tail loop reaches the first tail hop only
                synthetics.unappliedCorrelatedWall(path, mid + 1);
                corrNavHeads.putIfAbsent(headKey, alias);
                continue;
            }
            if (mid > 1 && path.subList(0, mid).stream()
                    .anyMatch(c -> synthetics.correlatedPred(c) != null)) {
                // a CORRELATED pred on an embedded-drilled chain component
                // has no composition route yet — leave the step undemanded
                // (loud read), never an unfiltered join
                continue;
            }
            // (69b) unapplied tail-hop pred walls; PARENT-SCOPED composes (conditionFor)
            synthetics.unappliedCorrelatedWall(path, mid, true);
            if (demandedNavs.contains(alias)) {
                continue;
            }
            demandedNavs.add(alias);
        }
        // §4AD batch 5 (merged batch 3): per-occurrence mid-hop bundling
        // — the routing decision + emission live in OccurrenceBundling.
        Set<String> compositedNavs = new LinkedHashSet<>();
        Map<String, TypedLambda> compositeConds = new LinkedHashMap<>();
        for (String alias : demandedNavs) {
            var nav = java.util.Objects.requireNonNull(navSteps.get(alias));
            if (OccurrenceBundling.readsSiblingSlot(nav, slotAliases)
                    && OccurrenceBundling.perOccurrenceBundles(synthetics,
                            alias, navHeadByAlias, extraNavHeads,
                            head -> JoinDates.between(temporal, cs, null, temporal.root(), head, nav))) {
                compositedNavs.add(alias);
                continue;   // mid bundles into each occurrence's frame
            }
            // The nav condition may read joinslot sub-rows: demand them too.
            OccurrenceBundling.demandSiblingSlots(nav, slotAliases, demanded);
        }
        demanded = Pipelines.closeOverConditions(cs.pipeline(), demanded);
        // Materialize each demanded navigate TARGET with the slot demand its
        // tail paths imply (recursively — a tail through the target's own
        // class-typed slot materializes THAT slot's target too), then
        // register the head's substitution material with the REAL slot
        // prefixes (audit: Map.of() here walled every nested slot read).
        Map<String, NavMaterializer.NavMat> navMats = new LinkedHashMap<>();
        for (String alias : demandedNavs) {
            var nav = java.util.Objects.requireNonNull(
                    navSteps.get(alias));
            String targetClass = ((TypedGetAll)
                    nav.target()).classFqn();
            // the lifted head's parked preds thread as parkedPreds: their
            // DIRECT slot-alias reads join the demand (the sub-route's
            // rule, applied to the TOP materialization too — the Fork
            // concat-branch preds read the target's address slot)
            String bareKey0 = navHeadByAlias.getOrDefault(alias, alias);
            bareKey0 = bareKey0.substring(bareKey0.lastIndexOf('.') + 1);
            String head0 = navHeadByAlias.getOrDefault(alias, alias);
            navMats.put(alias, navMaterializer.navTargetMaterialized(temporal,
                    sources.navTarget(cs, targetClass, nav, head0), targetClass,
                    navTails.getOrDefault(alias, List.of()), head0, TemporalContext.NONE,
                    synthetics.allPreds(bareKey0), splitChains));
            // a LIFTED head's predicate applies INSIDE the join target
            // (engine: the chain filter parks on the navigation's join-tree
            // node); the composite right side carries its own filters, so
            // the outer join-stamping never double-stamps it
            String liftedHead = navHeadByAlias.getOrDefault(alias, alias);
            // preds park under the BARE synthetic head — a DOTTED chain
            // key (money.usdRates#f0) keys by its LAST component
            // (silent-skip = unfiltered join = wrong rows)
            String predKey = liftedHead.substring(
                    liftedHead.lastIndexOf('.') + 1);
            if (synthetics.hasPred(predKey)
                    && synthetics.correlatedPred(predKey) == null) {
                ClassSource target = sources.navTarget(cs, targetClass, nav, navHeadByAlias.getOrDefault(alias, alias));
                var mat = java.util.Objects.requireNonNull(
                        navMats.get(alias));
                navMats.put(alias, new NavMaterializer.NavMat(
                        synthetics.applyToPipe(predKey, mat.pipeline(), target, temporal.nestedFrame(targetClass, liftedHead),
                                (p, pred) -> CorrelatedSubselects.predFilteredPipe(p, target,
                                        mat.slotPrefixes(), mat.subNavs(),
                                        pred)),
                        mat.slotPrefixes(), mat.stripped(), mat.subNavs()));
            }
            if (compositedNavs.contains(alias)) {
                demanded = OccurrenceBundling.composite(cs, corrSubs, JoinDates.between(temporal, cs, null,
                                temporal.root(), navHeadByAlias.getOrDefault(alias, alias), targetClass),
                        alias, navSteps, navMats, compositeConds,
                        demanded, slotAliases);
            }
        }
        for (String alias : demandedNavs) {
            var nav = java.util.Objects.requireNonNull(
                    navSteps.get(alias));
            String targetClass = ((TypedGetAll)
                    nav.target()).classFqn();
            ClassSource target = sources.navTarget(cs, targetClass, nav, navHeadByAlias.getOrDefault(alias, alias));
            // SUB-navigation material: for each 3-hop tail, the mid
            // property's minted sub-alias, its materialized prefix, and the
            // SUB-TARGET's binding table (leaves resolve through it —
            // audit 12 F1). Un-materialized sub-steps (temporal/filtered
            // gates) are absent: their reads stay loud.
            Map<String, Substitution.SubNav> subNavs =
                    java.util.Objects.requireNonNull(navMats.get(alias)).subNavs();
            assocs.put(navHeadByAlias.getOrDefault(alias, alias),
                    new Substitution.AssocSub(Pipelines.slotPrefix(alias, cs.rowType(),
                            Type.requireRelationSchema(java.util.Objects.requireNonNull(
                                    navMats.get(alias)).pipeline().info().type())),
                    target.rowVar(), target.bindings(),
                    target.classFqn(),
                    Pipelines.slotAliases(target.pipeline()),
                    navMats.get(alias).slotPrefixes(), null, null,
                    temporal.milestoneColumnsOf(target.pipeline(), target.classFqn()),
                    subNavs, PipelineWalks.containsFilter(target.pipeline())));
        }

        return new NavPlan(demanded, demandedNavs, assocs, navMats, navTails,
                navHeadByAlias, extraNavHeads, extraNavTails, navSteps,
                corrNavHeads, compositeConds);
    }


    /** #70 composite chain-backed exists/scalar target: the pipeline with
     * the sibling slot's table joined IN, and hop-1's condition oriented
     * onto the composite row. Null when the shape does not apply. */
            /** True when the expression reads {@code var} other than through the
     * {@code slot} sub-row ({@code $var.slot.x}). */
        /** PHASE 2a'' — CLASS-TYPED LEAF under an emptiness call:
     * registers the DOTTED-path correlated-EXISTS material (engine:
     * semi-join + key null check on the exploded chain row); details in
     * the body comments. Mutates {@code existsSubs}. */


    /** PHASE 2b-i output: the root pipeline materialized (demanded
     * slots -> prefixed LEFT joins, un-demanded slots CANCELLED), every
     * milestoned join alias stamped by the ambient context, and the root
     * fetch's own milestoning filter applied. */
    private record RootPipe(Pipelines.Materialized m,
            TypedSpec materializedPipe) {}

    /** PHASE 2b-i — materialize the root pipeline and stamp it: slot
     * demand -> Pipelines.materialize; the join-walk applies the ambient
     * temporal context per alias (class-governed nav targets, chained-PM
     * mid tables by their OWN milestoning, physical slots); then the
     * fetch's own point/pair/range filter. */
    private RootPipe materializeRoot(ClassSource cs, TypedGetAll g,
            Set<String> demanded, Set<String> demandedNavs,
            Map<String, NavMaterializer.NavMat> navMats, Map<String, String> navHeadByAlias,
            Map<String, Substitution.AssocSub> parentAssocs,
            Set<String> dateAliases,
            Map<String, TypedLambda> compositeConds,
            List<String> firstRead, Map<String, Set<String>> mustFollow, Set<List<String>> paths) {
        Set<String> corrComposed = new LinkedHashSet<>();
        TypedSpec csPipe = augmentNavPredicates(
                Pipelines.sinkNavSteps(cs.pipeline(), dateAliases), cs,
                navHeadByAlias, demandedNavs, corrComposed, parentAssocs,
                navMats);
        // per-occurrence bundling (batch 5): install the oriented
        // hop-1 conditions on the composited steps
        csPipe = OccurrenceBundling.applyOrientedConds(csPipe,
                compositeConds);
        // audit 21b F1 backstop: a demanded navigate head carrying a
        // correlated predicate that the augment walk did NOT compose has
        // exactly one fate — loud. The lifted-pred apply site skips
        // correlated preds on the assumption they were composed here;
        // proceeding would silently drop the correlation (wrong rows).
        for (String alias : demandedNavs) {
            String head = navHeadByAlias.getOrDefault(alias, alias);
            if (synthetics.correlatedPred(head) != null
                    && !corrComposed.contains(alias)) {
                throw new IllegalStateException("resolver bug: correlated"
                        + " predicate on navigate step '" + alias + "' (head '"
                        + SyntheticHeads.realHead(head) + "') was not composed"
                        + " into the join condition — the augment walk missed"
                        + " the step (spine node unhandled?); proceeding would"
                        + " silently drop the correlation");
            }
        }
        Pipelines.Materialized m = Pipelines.materialize(
                csPipe, demanded, demandedNavs, cs.classFqn(),
                (alias, targetClass) -> navMats.containsKey(alias)
                        ? navMats.get(alias).pipeline()
                        : Pipelines.materialize(
                                sources.navTarget(cs, targetClass, ClassSources.stepOf(cs, alias),
                                                navHeadByAlias.getOrDefault(alias, alias))
                                        .pipeline(),
                                Set.of(), targetClass).pipeline(),
                firstRead, mustFollow);
        // §4AD P1 placement bit, slot channel (Pipelines owns the rule)
        m = Pipelines.innerizeValueSlots(m, navHeadByAlias, synthetics);
        final TypedSpec basePipe = temporal.applyJoinTemporalFilters(m.pipeline(), cs,
                JoinDates.of(temporal, cs, null, temporal.root(), paths, navHeadByAlias, m.slotPrefixes()));
        m = new Pipelines.Materialized(basePipe, m.slotPrefixes(), m.stripped());
        return new RootPipe(m, temporal.fetched(basePipe, g));
    }

    /** scalar-subquery IN (#78): class-query membership collections
     * resolve up front, identity-keyed for the substitution arm. */
    private Map<TypedSpec, Substitution.InQueryRead> inQueryReadsFor(
            List<TypedSpec> ops, TypedSpec top,
            @com.legend.base.Nullable List<TypedGraphTree> tree,
            Context context) {
        return InnerDemand.inQueryReads(ops, lambdasOf(top),
                chain -> resolveNode(chain, context));
    }


    /** PHASE 2b-ii output: the pipeline with association joins folded
     * (descriptor -> emission, first-demand order) plus the aggregated-
     * navigation materials the fold and substitution both consume. */
    private record JoinedPipe(Pipelines.Materialized m,
            List<AssociationJoins.AssocJoin> aggAssocJoins,
            Map<TypedSpec, Substitution.AggRead> aggReads) {}

    /** PHASE 2b-ii — fold the association joins and the aggregated-
     * navigation grouped subselects onto the materialized pipeline. */
    private JoinedPipe foldAssociationJoins(ClassSource cs,
            Pipelines.Materialized m, TypedSpec keyWidenedPipe,
            List<AssociationJoins.AssocJoin> assocJoins,
            Map<String, AssociationJoins.AssocJoin> aggMaterials,
            Map<String, List<AggDemand>> aggDemands,
            Map<String, AssociationJoins.AssocJoin> chainMids) {
        // 2b. Materialize the association joins (descriptor -> emission,
        //     first-demand order) onto the pipeline.
        TypedSpec withJoins = keyWidenedPipe;
        for (AssociationJoins.AssocJoin aj : assocJoins) {
            TypedSpec joinTarget = aj.targetPipeline();
            Type.RelationType joinTargetRow = aj.targetRow();
            TypedLambda joinCond = aj.condition();
            // ENGINE ON-FORM opt-in (the plain nav-join emitter): the
            // temporal window spells in the join condition, pipe raw
            // (memory milestoning-onclause-seam; exploding subs rebuild
            // their own cond and keep the stamped form)
            if (aj.corrSubPred() == null && aj.onForm() != null) {
                joinTarget = aj.onForm().pipeline();
                joinCond = aj.onForm().condition();
            }
            if (aj.corrSubPred() != null
                    || aj.targetSubNavs().keySet().stream().anyMatch(k ->
                            synthetics.correlatedPred(k) != null)) {
                CorrelatedSubselects.ExplodingSub ex =
                        corrSubs.explodingSubselect(cs, aj,
                                Type.requireRelationSchema(withJoins.info().type()));
                joinTarget = ex.target();
                joinTargetRow = ex.row();
                joinCond = ex.cond();
            }
            // the ON-form and exploding shapes rebuild the target after
            // the association join widened it: the condition's routed keys
            // are MEMBER columns the union arms project on demand (B3.1)
            {
                TypedSpec widened = StackBuilder.demandForCondition(joinTarget, joinCond, 1);
                if (widened != joinTarget) {
                    joinTarget = widened;
                    joinTargetRow = Type.requireRelationSchema(widened.info().type());
                }
            }
            Type.RelationType leftRow =
                    Type.requireRelationSchema(withJoins.info().type());
            List<Type.Column> cols =
                    new ArrayList<>(leftRow.columns());
            for (Type.Column c
                    : joinTargetRow.columns()) {
                cols.add(new Type.Column(
                        aj.prefix() + c.name(), c.type(), c.multiplicity()));
            }
            withJoins = new TypedJoin(withJoins,
                    joinTarget,
                    // §4AD P1 placement bit (INNER = row-dropping)
                    aj.rowDropping() ? AssociationJoins.innerKind() : AssociationJoins.leftKind(),
                    java.util.Objects.requireNonNull(joinCond, "joinCond"),
                    Optional.of(aj.prefix()),
                    ViewFrames.frameNameOf(ctx, sources, aj.target()),
                    new ExprType(
                            Type.relation(new Type.RelationType(cols)),
                            com.legend.compiler.element.type.Multiplicity.Bounded.ONE),
                false /* resolver-synth */);
        }
        // 2c. AGGREGATED navigations (the engine's subAggregation shape):
        // per to-many head, ONE grouped subselect — the target pipeline
        // grouped by the association's target-side equi-key columns (names
        // preserved, so the association condition joins it VERBATIM), one
        // aggregate column per demand. Each aggregate node then reads its
        // column off the joined row; no row explosion reaches the
        // projection, and the aggregate itself runs IN the database.
        Map<TypedSpec, Substitution.AggRead> aggReads =
                new IdentityHashMap<>();
        List<AssociationJoins.AssocJoin> aggAssocJoins = new ArrayList<>();
        // FILTER-position demands emit their OWN parent-copy subselect;
        // a projection demand on the same head keeps the target-grouped
        // shape (the engine's isolation differs by position — the root
        // tree is copied only into filter isolations)
        List<Map.Entry<String, List<AggDemand>>> aggGroups =
                CorrelatedSubselects.splitAggGroups(aggDemands);
        Set<String> aggJoinHeads = new LinkedHashSet<>();
        Set<String> usedChainPrefixes = new LinkedHashSet<>();
        for (var entry : aggGroups) {
            String head = entry.getKey();
            boolean filterPos = entry.getValue().get(0).filterPosition();
            AssociationJoins.AssocJoin aj = aggMaterials.get(head);
            if (aggJoinHeads.add(head)) {
                aggAssocJoins.add(aj);
            }
            // CHAIN-AGG head (mid.final — the aggScan chain arm): emit the
            // MID hop's LEFT join with a chain-private prefix, then re-point
            // the FINAL hop's parent-side condition reads onto the prefixed
            // columns; the grouped subselect below then keys/joins back
            // against the mid hop's row exactly like a depth-1 parent.
            AssociationJoins.AssocJoin midAj = chainMids.get(head);
            if (midAj != null && aj != null) {
                var cmf = corrSubs.foldChainMid(cs, head, aj, midAj,
                        filterPos, synthetics, withJoins, usedChainPrefixes,
                        ViewFrames.frameNameOf(ctx, sources, midAj.target()));
                withJoins = cmf.withJoins();
                aj = cmf.aj();
            }
            // #69 THE CORRELATED-AGGREGATE SUBSELECT (engine parent-copy
            // architecture): a correlated pred's parent-nav reads can
            // never resolve in the outer ON — the subselect re-joins the
            // PARENT extent (with the navs the pred demands), filters by
            // the pred over the joined row, groups by the PARENT-side
            // equi keys, and joins back on key equality.
            TypedLambda corrAgg = filterPos ? null
                    : synthetics.correlatedPred(head);
            CorrelatedSubselects.CorrAggSub cas =
                    corrSubs.corrAggSubSource(cs, head, java.util.Objects.requireNonNull(aj), corrAgg,
                            filterPos);
            String corrRowVar = cas.rowVar();
            String corrTp = cas.targetPrefix();
            Type.RelationType corrJoinedRow = cas.joinedRow();
            TypedSpec subSource = cas.subSource();
            List<String> keyCols = cas.keyCols();
            Type.RelationType keyRow = cas.keyRow();
            // UNION-mapped parent: equi-keys split per member (ID ->
            // ID_0/ID_1) — group by ALL split columns, join back on OR
            // of same-name pairs (engine unionBase model, task #27 U4)
            List<String> keyCols2 = CorrelatedSubselects
                    .expandSplitKeys(java.util.Objects.requireNonNull(keyCols, "keyCols"), keyRow);
            // a STACK parent's keys are per-member columns (a thread's key
            // is NULL in the other arms) whatever their spelling: the
            // join-back is the OR of the pairs, never their conjunction
            boolean splitKeys = !keyCols2.equals(keyCols)
                    || Pipelines.containsConcatenate(cs.pipeline());
            keyCols = keyCols2;
            CorrelatedSubselects.ParentCopy pc = cas.pc();
            List<TypedGroupBy.GroupKey>
                    keys = new ArrayList<>();
            List<Type.Column>
                    subCols = new ArrayList<>();
            CorrelatedSubselects.groupKeysInto(keyCols, keyRow, keys,
                    subCols);
            List<TypedAggCol> aggs =
                    new ArrayList<>();
            int ord = 0;
            var targetRowType = new ExprType(java.util.Objects
                    .requireNonNull(aj, "aj").targetRow(),
                    com.legend.compiler.element.type.Multiplicity.Bounded.ONE);
            for (AggDemand d : entry.getValue()) {
                String alias = "agg_" + ord++;
                aggs.add(corrSubs.aggColFor(cs, head, aj, d, alias,
                        corrAgg, corrTp, corrRowVar, corrJoinedRow,
                        cas.pc()));
                subCols.add(new Type.RelationType
                        .Column(alias, d.node().info().type(),
                        com.legend.compiler.element.type.Multiplicity
                                .Bounded.ZERO_ONE));
            }
            var subRow = new Type.RelationType(subCols);
            TypedSpec sub = new TypedGroupBy(
                    subSource, keys, aggs,
                    new ExprType(Type.relation(subRow),
                            com.legend.compiler.element.type.Multiplicity
                                    .Bounded.ONE));
            String prefix = AssociationJoins.prefixFor(
                    head + (filterPos ? "_fagg" : "_agg"), cs);
            Type.RelationType leftRow =
                    Type.requireRelationSchema(withJoins.info().type());
            List<Type.Column>
                    cols = new ArrayList<>(leftRow.columns());
            for (var c : subRow.columns()) {
                cols.add(new Type.RelationType
                        .Column(prefix + c.name(), c.type(), c.multiplicity()));
            }
            // A JOINED-ROW sub (correlated OR chained parent-copy shape,
            // targetPrefix set) already carries the association condition
            // INSIDE — the outer joins back on parent-key equality only.
            TypedLambda backCond = cas.targetPrefix() == null ? aj.condition()
                    : assocMaterial.pkEqualityCond(keyCols, keyCols,
                            Type.requireRelationSchema(withJoins.info().type()), subRow,
                            splitKeys);
            withJoins = new TypedJoin(withJoins,
                    sub, AssociationJoins.leftKind(), java.util.Objects.requireNonNull(backCond, "backCond"),
                    Optional.of(prefix), null,
                    new ExprType(
                            Type.relation(new Type.RelationType(cols)),
                            com.legend.compiler.element.type.Multiplicity
                                    .Bounded.ONE),
                false /* resolver-synth */);
            ord = 0;
            for (AggDemand d : entry.getValue()) {
                aggReads.put(d.node(), new Substitution.AggRead(prefix + "agg_" + ord++,
                        JsonSourceFrame.ofADocument(aj.target().pipeline()) ? Questions.ofNoValues(d.node(), ctx)
                                : CorrelatedSubselects.emptyGroupValue(d.node())));
            }
        }
        m = new Pipelines.Materialized(withJoins, m.slotPrefixes(), m.stripped());

        return new JoinedPipe(m, aggAssocJoins, aggReads);
    }

    /** ops + the terminal: value-position filtered navigation lives in
     * the map/project TERMINAL ($f.emps->filter(..).name — the qualifier
     * family), and its inner predicates demand target slots too. */
    private static List<TypedSpec> withTerminal(List<TypedSpec> ops,
            TypedSpec top) {
        List<TypedSpec> out = new ArrayList<>(ops);
        out.add(top);
        return out;
    }

    private Map<String, Substitution.ExistsSub> registerExistsSubs(
            ClassSource cs, Set<List<String>> paths,
            Set<List<String>> filterPaths, List<TypedSpec> ops,
            Context context, Map<String, Substitution.AssocSub> parentAssocs) {
        Map<String, Substitution.ExistsSub> existsSubs = new LinkedHashMap<>();
        for (List<String> path : paths) {
            String head = path.get(0);
            boolean filterTwoHop = path.size() == 2 && filterPaths.contains(path);
            if ((path.size() != 1 && !filterTwoHop) || existsSubs.containsKey(head)) {
                continue;
            }
            if (cs.bindings().containsKey(SyntheticHeads.realHead(head))) {
                // NAVIGATE-SLOT head (class-typed Join PM), incl. the
                // embedded-union dotted form — the whole arm lives in
                // NavExistsMaterial; a non-serveable head no-ops (loud
                // downstream, same as before the extraction)
                NavExistsMaterial.register(existsSubs, ctx, sources,
                        synthetics, temporal, assocMaterial, corrSubs,
                        cs, head, path, filterTwoHop, ops, parentAssocs,
                        (t2, key2, pipe2) -> nestedScope(t2, ops, key2,
                                context, pipe2));
                continue;
            }
            var assocOpt = ctx.findAssociationOf(cs.classFqn(), SyntheticHeads.realHead(head));
            if (assocOpt.isEmpty()) {
                continue;   // not an association — plain unmapped (loud later)
            }
            // EMBEDDED-ONLY coverage: no root binding for the target
            // class — property mappings override the association
            var hprop = ctx.findProperty(cs.classFqn(),
                    SyntheticHeads.realHead(head)).orElse(null);
            if (hprop != null && Type.asClassType(hprop.type()) instanceof Type.ClassType hct
                    && !sources.binds(cs.mappingFqn(), hct.fqn())) {
                continue;
            }
            // ANY multiplicity: EXISTS material is consumed only under
            // emptiness calls (class-typed isEmpty/isNotEmpty of any mult
            // => [NOT] EXISTS); a bare head keeps the honest H4 story.
            AssociationJoins.AssocJoin aj = assocMaterial.associationJoin(temporal, cs, head, context, true,
                    InnerDemand.leaves(ops, head));
            var assocEnd = assocOpt.get().property1().propertyName()
                    .equals(SyntheticHeads.realHead(head))
                    ? assocOpt.get().property1() : assocOpt.get().property2();
            boolean isToMany = !assocEnd.isToOne();
            // SCALAR (slot-undemanded) pipeline serves value-position
            // consumers; other consumers' slot demand must not fan a
            // single-row subquery out (audit 13 B3). B3 DEFERRED: a
            // separate scalar pipeline regressed real value-leaf reads
            // (testConstraintTargetingMultipleJoins...); stays
            // data-dependent-loud, plumbing (scalarPipeline) in place.
            NestedScope assocNs = nestedScope(aj.target(), ops, head, context,
                    aj.targetPipeline());
            existsSubs.put(head, new Substitution.ExistsSub(assocNs.pipeline(),
                    java.util.Objects.requireNonNull(aj.condition()), aj.target().rowVar(), aj.target().bindings(),
                    assocNs.row(), aj.target().classFqn(),
                    Pipelines.slotAliases(aj.target().pipeline()),
                    aj.targetSlotPrefixes(), isToMany)
                    .withInnerRegs(assocNs.regs()));
        }

        return existsSubs;
    }

    /** PHASE output: the association-route joins (one LEFT join per
     * hop, deduped by chain key) plus per-chain leaf demand. */
    private record AssocPlan(List<AssociationJoins.AssocJoin> assocJoins,
            Map<String, AssociationJoins.AssocJoin> joinsByChain,
            Map<String, Set<String>> leavesByChain) {}

    /** PHASE — association demand (heads that are NOT bindings): one
     * LEFT join per hop chained by prefix, plus SECOND head identities
     * on shared physical slots (2a-x). */
    /** One EXTRA head identity on a shared physical slot (2a-x): an
     * extra prefixed join from the SAME nav material — dotted
     * chainPrefix keys its own temporal spec, a lifted predicate parks
     * inside the target (BARE synthetic component — a dotted chain key
     * must strip to it or the pred silently drops), a composited step
     * bundles ITS OWN mid copy (OccurrenceBundling.extraPrefix rule),
     * and outer-dated windows bind to the identity's OWN join
     * (twoDatesOneChain). */
    private void registerExtraIdentity(ClassSource cs, String headKey,
            String alias, Map<String, com.legend.compiler.spec.typed
                    .TypedNavigate> navSteps,
            Map<String, List<List<String>>> extraNavTails,
            Set<String> compositedNavs,
            List<AssociationJoins.AssocJoin> assocJoins,
            Map<String, AssociationJoins.AssocJoin> joinsByChain,
            Map<String, Substitution.AssocSub> assocs) {
        var nav = java.util.Objects.requireNonNull(navSteps.get(alias));
        String targetClass = ((TypedGetAll) nav.target()).classFqn();
        ClassSource target = sources.navTarget(cs, targetClass, nav, headKey);
        NavMaterializer.NavMat mat = navMaterializer.navTargetMaterialized(temporal, target, targetClass,
                extraNavTails.getOrDefault(headKey, List.of()),
                headKey, TemporalContext.NONE);
        // the slot route's root stamp comes from the outer join-walk;
        // an extra join never passes it — stamp here (assoc emission)
        TypedSpec tPipe = temporal.temporalTargetPipe(cs, target, headKey, mat.pipeline());
        String exPredKey = headKey.substring(headKey.lastIndexOf('.') + 1);
        requireNoCorrelatedPred(exPredKey, "navigate-step chain");
        tPipe = synthetics.applyToPipe(exPredKey, tPipe, target, temporal.nestedFrame(targetClass, headKey), (p, pred) ->
                CorrelatedSubselects.predFilteredPipe(p, target,
                        mat.slotPrefixes(), mat.subNavs(), pred));
        var exc = OccurrenceBundling.extraComposite(cs, corrSubs,
                JoinDates.between(temporal, cs, null, temporal.root(), headKey, targetClass),
                compositedNavs.contains(alias), nav, tPipe, headKey, alias);
        tPipe = exc.pipe();
        AssociationJoins.AssocJoin aj = new AssociationJoins.AssocJoin(
                OccurrenceBundling.extraPrefix(headKey, alias, cs),
                target, tPipe,
                Type.requireRelationSchema(tPipe.info().type()),
                AssociationJoins.withOuterDatedWindow(temporal, cs, target,
                        headKey, exc.cond(), tPipe),
                mat.slotPrefixes(), Map.of(), null, null,
                // the placement bit keys the BARE synthetic component
                synthetics.isInnerValueHead(exPredKey));
        assocJoins.add(aj);
        joinsByChain.put(headKey, aj);
        assocs.put(headKey, new Substitution.AssocSub(aj.prefix(),
                target.rowVar(), target.bindings(), target.classFqn(),
                Pipelines.slotAliases(target.pipeline()),
                mat.slotPrefixes(), null, null,
                temporal.milestoneColumnsOf(target.pipeline(),
                        target.classFqn()),
                mat.subNavs()));
    }

    /** Whether {@code path} ends at a date its object's row is kept by ({@code $p.assoc.milestoning.from}): a column of
     *  that row, not a further hop. Only a class with dates and no property of its own named so has it. */
    private boolean readsItsDates(ClassSource cs, List<String> path) {
        if (path.size() < 2 || !path.get(path.size() - 2).equals("milestoning")) {
            return false;
        }
        String hopCls = CastNav.classAtHop(ctx, cs, path, path.size() - 2);
        return hopCls != null && com.legend.compiler.element.Temporal.strategyOf(ctx, hopCls) != null
                && ctx.findProperty(hopCls, "milestoning").isEmpty();
    }

    /** The joins {@code paths}, a query's own reads, go through; {@code read}: those and what the ends' conditions read. */
    private AssocPlan registerAssociationJoins(ClassSource cs,
            Set<List<String>> paths, Set<List<String>> read, Context context,
            Map<String, TypedNavigate> navSteps,
            Map<String, String> extraNavHeads,
            Map<String, List<List<String>>> extraNavTails,
            Map<String, Substitution.AssocSub> assocs,
            Map<String, String> corrNavHeads,
            Map<String, List<List<String>>> navTailsByAlias,
            Set<String> compositedNavs, Map<String, Substitution.AssocSub> joinedByAStep) {
        List<AssociationJoins.AssocJoin> assocJoins = new ArrayList<>();
        Map<String, AssociationJoins.AssocJoin> joinsByChain = new LinkedHashMap<>();
        // Per chain-prefix leaf demand: hop 'firm' materializes its OWN
        // slots feeding 'country'.
        Map<String, Set<String>> leavesByChain = new LinkedHashMap<>();
        for (List<String> path : read) {
            for (int i = 0; i + 1 < path.size(); i++) {
                leavesByChain.computeIfAbsent(String.join(".", path.subList(0, i + 1)),
                        k -> new LinkedHashSet<>()).add(path.get(i + 1));
            }
        }
        Map<String, Set<List<String>>> tailsByChain =
                assocMaterial.chainNavTails(cs, read);
        for (List<String> path : paths) {
            if (path.size() < 2) {
                continue;
            }
            AssociationJoins.PassThrough emb = null;
            if (cs.bindings().containsKey(SyntheticHeads.realHead(path.get(0)))) {
                // embedded/slot heads: ctor-drillable paths stay
                // substitution-side; a chain LEAVING ctor territory
                // re-roots at the embedded class on the same row and its
                // association hops register below (pass-through)
                emb = assocMaterial.embeddedPassThrough(cs, path);
                if (emb == null) {
                    continue;
                }
            }
            String head = path.get(0);
            // EVERY to-many crossing joins with ROW EXPLOSION — filter
            // position included (engine testInNegated golden: bare LEFT
            // JOIN, surviving rows duplicate the parent; distinct-
            // subselect semi-join reserved for EXPLICIT exists/isEmpty).
            // AUDIT 9: filter-only EXISTS was cardinality-wrong.
            ClassSource parent = cs;
            String parentPrefix = "";
            int effectiveSize = readsItsDates(cs, path) ? path.size() - 1 : path.size();
            for (int hop = 0; hop + 1 < effectiveSize; hop++) {
                if (emb != null && hop < emb.startHop()) {
                    // pass-through hops: same row, no join — the re-root
                    // class source becomes the parent at the boundary
                    if (hop == emb.startHop() - 1) {
                        parent = emb.root();
                    }
                    continue;
                }
                if (hop > 0 && parent.bindings().containsKey(SyntheticHeads.realHead(path.get(hop)))) {
                    // an embedded/slot property of the hop's target ($a.T.d.instant, d an embedded value of T's
                    // class): a read on the target's row, as at the root, no further join (2026-10-17, the
                    // #Cypher{...}# island's stored zoned values on a node a hop reaches, the study's §12.75)
                    break;
                }
                String chainKey = String.join(".", path.subList(0, hop + 1));
                Substitution.AssocSub joined = joinedByAStep.get(chainKey);
                if (joined != null) {
                    parent = java.util.Objects.requireNonNull(joined.target(), "a materialized head's source");
                    parentPrefix = joined.prefix();
                    if (hop + 2 < effectiveSize && joined.subNavs().containsKey(path.get(hop + 1))) {
                        break;
                    }
                    continue;
                }
                AssociationJoins.AssocJoin known = joinsByChain.get(chainKey);
                if (known != null) {
                    parent = known.target();
                    parentPrefix = known.prefix();
                    if (hop + 2 < effectiveSize
                            && known.targetSubNavs().containsKey(path.get(hop + 1))) {
                        break;   // the next hop rides this join's SubNav
                    }
                    continue;
                }
                if (hop > 0 && synthetics.hasPred(path.get(hop))
                        && synthetics.correlatedPred(path.get(hop)) != null
                        && assocMaterial.corrPredDemandsParentNav(
                                java.util.Objects.requireNonNull(
                                        synthetics.correlatedPred(path.get(hop))))) {
                    // CORRELATED pred on a chained MID hop demanding a
                    // parent NAV: parent-copy reroute serves hop-0 only —
                    // loud until the chained variant. Plain-property outer
                    // reads compose into the hop's ON (associationJoin's
                    // andCorrelatedIntoCondition + the hop>0 re-pointing);
                    // CLOSED preds park on the hop's target pipeline.
                    throw new com.legend.error.NotImplementedException(
                            "correlated filtered navigation as a chained"
                            + " association hop ('"
                            + SyntheticHeads.realHead(path.get(hop))
                            + "' at '" + chainKey + "') is not supported yet");
                }
                Set<String> leaves = leavesByChain.getOrDefault(chainKey, Set.of());
                Set<List<String>> past = tailsByChain.getOrDefault(chainKey, Set.of());
                AssociationJoins.AssocJoin aj = hop == 0
                        // what its condition reads of the root's own ends joins the root first
                        ? assocMaterial.joinOfRows(temporal, parent, path.get(hop), context, leaves, past,
                                assocMaterial.joinedBeside(temporal, cs, context, assocJoins, joinsByChain, assocs,
                                        leavesByChain, tailsByChain))
                        : assocMaterial.associationJoin(temporal, parent, path.get(hop), context, false, leaves, chainKey,
                                past);
                if (hop == 0 && !cs.composedPrefix().isEmpty()
                        && aj.condition() != null) {
                    // a head hop off a COMPOSED source (the chain's last
                    // flatten hop left the class's physical columns under
                    // its prefix): a COLUMN-space condition re-points its
                    // left reads exactly as flattenSource's association
                    // branch does; a property-space one is already composed
                    TypedLambda cond = overRowOf(cs, aj.condition());
                    aj = cond == aj.condition() ? aj : aj.withCondition(cond);
                }
                if (hop > 0) {
                    // A CHAINED hop: the parent's columns live PREFIXED on the
                    // accumulated joined row — re-point the condition's LEFT
                    // param reads (raw $d.ID -> dept_ID); the hop's own
                    // prefix extends the chain (dept_org_) with hop 0's
                    // collision guard.
                    String chainPrefix = AssociationJoins.chainedPrefix(
                            parentPrefix + path.get(hop), cs, joinsByChain);
                    final String pp2 = parentPrefix;
                    TypedLambda cond = aj.condition();
                    List<Type.Column>
                            leftCols = new ArrayList<>();
                    for (Type.Column c
                            : ((Type.RelationType)
                                    parent.rowType()).columns()) {
                        leftCols.add(new Type.Column(
                                pp2 + c.name(), c.type(), c.multiplicity()));
                    }
                    var leftRow = new Type.RelationType(leftCols);
                    String leftParam = java.util.Objects.requireNonNull(cond).parameters().get(0);
                    TypedSpec body = Pipelines.prefixColumns(
                            cond.body().get(cond.body().size() - 1), leftParam, pp2,
                            v -> new TypedVariable(leftParam,
                                    new ExprType(leftRow,
                                            com.legend.compiler.element.type.Multiplicity
                                                    .Bounded.ONE)));
                    cond = new TypedLambda(cond.parameters(), List.of(body),
                            cond.info());
                    aj = new AssociationJoins.AssocJoin(chainPrefix, aj.target(), aj.targetPipeline(),
                            aj.targetRow(), cond, aj.targetSlotPrefixes(),
                            aj.targetSubNavs(), aj.corrSubPred(), null,
                            aj.rowDropping());
                }
                assocJoins.add(aj);
                joinsByChain.put(chainKey, aj);
                assocs.put(chainKey, new Substitution.AssocSub(aj.prefix(),
                        aj.target().rowVar(), aj.target().bindings(),
                        aj.target().classFqn(),
                        Pipelines.slotAliases(aj.target().pipeline()),
                        aj.targetSlotPrefixes(), null, null,
                        temporal.milestoneColumnsOf(aj.target().pipeline(),
                                aj.target().classFqn()),
                        aj.targetSubNavs()));
                parent = aj.target();
                parentPrefix = aj.prefix();
                // the target's OWN navigate slot demanded as a tail (a
                // class-typed Join PM at the next hop) is materialized
                // INSIDE this hop and rides the AssocSub's SubNav: the
                // rest of the path resolves through it — asking the
                // target for an ASSOCIATION at that hop would be wrong
                // (depth leg, 2026-09-02: $a.links.rs.c.name)
                if (hop + 2 < effectiveSize
                        && aj.targetSubNavs().containsKey(path.get(hop + 1))) {
                    break;
                }
            }
        }

        // 2a-x. SECOND head identities on one physical slot (extracted
        // at the numbered seam — guardrail split).
        for (var extra : extraNavHeads.entrySet()) {
            registerExtraIdentity(cs, extra.getKey(), extra.getValue(),
                    navSteps, extraNavTails, compositedNavs, assocJoins,
                    joinsByChain, assocs);
        }

        // 2a-c. #69 CORRELATED-slot reroute: heads whose correlated pred
        // demands a parent NAV left the slot spine — each joins as an
        // AssocJoin carrying the pred for the parent-copy subselect.
        // CLOSED preds still apply in-target.
        for (var ch : corrNavHeads.entrySet()) {
            String headKey = ch.getKey();
            String alias = ch.getValue();
            var nav = java.util.Objects.requireNonNull(
                    navSteps.get(alias));
            String targetClass = ((TypedGetAll)
                    nav.target()).classFqn();
            ClassSource target = sources.navTarget(cs, targetClass, nav, headKey);
            NavMaterializer.NavMat mat = navMaterializer.navTargetMaterialized(temporal, target, targetClass,
                    navTailsByAlias.getOrDefault(alias, List.of()),
                    headKey, TemporalContext.NONE);
            TypedSpec tPipe = temporal.temporalTargetPipe(cs, target, headKey, mat.pipeline());
            tPipe = synthetics.applyToPipe(headKey, tPipe, target, temporal.nestedFrame(targetClass, headKey), (p, pred) ->
                    CorrelatedSubselects.predFilteredPipe(p, target, mat.slotPrefixes(),
                            mat.subNavs(), pred));
            AssociationJoins.AssocJoin aj = new AssociationJoins.AssocJoin(
                    AssociationJoins.prefixFor(headKey, cs), target, tPipe,
                    Type.requireRelationSchema(tPipe.info().type()),
                    AssociationJoins.withOuterDatedWindow(temporal, cs, target,
                            headKey, nav.predicate(), tPipe),
                    mat.slotPrefixes(), mat.subNavs(),
                    synthetics.correlatedPred(headKey), null,
                    synthetics.isInnerValueHead(headKey));
            assocJoins.add(aj);
            joinsByChain.put(headKey, aj);
            assocs.put(headKey, new Substitution.AssocSub(aj.prefix(),
                    target.rowVar(), target.bindings(), target.classFqn(),
                    Pipelines.slotAliases(target.pipeline()),
                    mat.slotPrefixes(), null, null,
                    temporal.milestoneColumnsOf(target.pipeline(), target.classFqn()),
                    mat.subNavs()));
        }

        return new AssocPlan(assocJoins, joinsByChain, leavesByChain);
    }

    /** Phase 1 output: the collected object-space chain — the (lifted)
     * terminal, the op stack down to the getAll, the effective execution
     * context after in-chain from() re-scoping, and the bound source.
     * Field side-effects (temporal.root(), temporalByHead reset) happen in
     * {@link #collectOpChain} — one construction site. */
    private record OpChain(TypedSpec top, @com.legend.base.Nullable List<TypedGraphTree> tree,
            boolean implicitSerialize, List<TypedSpec> ops, TypedGetAll getAll,
            Context context, ClassSource cs,
            Map<String, Substitution.AssocSub> flattenAssocs) {}

    /** PHASE 1 — collect the op chain (terminal detection, native-shape
     * normalization, from() re-scoping), validate the fetch, construct
     * THE root temporal context, bind the class source. */
    private OpChain collectOpChain(TypedSpec top, Context context, boolean objects) {
        // PRE-REWRITE (before the demand scan, ledger design): filtered
        // navigations consumed as bare collections lift into SYNTHETIC
        // 2-hop heads whose join target carries the predicate.
        final Context canonCtx = RoutingContext
                .spineContext(top, context, this::fromContext);
        top = onTheRow(questions.taken(corrSubs.castsAsFilters(top, canonCtx, fqn -> dispatch(canonCtx, fqn),
                java.util.Objects.requireNonNull(callees.isNotEmpty(), "callees.isNotEmpty()"))), canonCtx);
        // The relation-shaping TERMINAL: project or class-source groupBy
        // (lambdas through the one funnel), or the GRAPH terminals —
        // explicit serialize, and every other class-shaped root = the
        // IMPLICIT serialize over the class's scalar bindings (plan §E10).
        List<TypedGraphTree> tree = null;   // non-null => graph terminal
        boolean implicitSerialize = false;
        Context chainContext = context;     // an in-chain from() re-scopes
        TypedSpec cur;
        if (top instanceof TypedSerialize sz) {
            serializeTypeCfg = sz.config()
                    .map(GraphEmission::serializeTypeConfig).orElse(null);
            checkedEnvelope = sz.source() instanceof TypedGraphFetch g2 && g2.checked();
            tree = sz.tree();
            cur = sz.source() instanceof TypedGraphFetch gf ? gf.source() : sz.source();
        } else if (top instanceof TypedProject t) {
            cur = t.source();
        } else if (top instanceof TypedGroupBy t) {
            cur = t.source();
        } else {
            implicitSerialize = true;
            cur = top;
        }
        // 1. Collect the below-boundary op chain (top-down) to the getAll.
        List<TypedSpec> ops = new ArrayList<>();
        // flatten hops TOPMOST-FIRST; flatSegs.get(i) = ops BELOW hop i
        // (between hop i and the next-deeper hop, or down to the getAll)
        List<String> flattenHops = new ArrayList<>();
        List<Boolean> flattenHopMany = new ArrayList<>();   // to-many hop?
        Map<Integer, TypedSpec> hopReads = new LinkedHashMap<>();   // the read each is, by place; a cast is none
        String castGate = null;   // ->cast(@T) over a partial-membership row
        List<List<TypedSpec>> flatSegs = new ArrayList<>();
        while (!(cur instanceof TypedGetAll)) {
            // ROW ROOTS (ElementReferences.rowRoot): an element reference, a
            // plan handle, a function value's body, a constructed instance —
            // the chain re-roots at the metaclass extent keyed by the row
            ElementReferences.RootRow rr = elements().rowRoot(cur, chainContext,
                    constructed, this::planHandleRow,
                    () -> "_el" + (freshVarCounter++));
            if (rr != null) {
                cur = rr.row();
                chainContext = rr.context();
                continue;
            }
            if (cur instanceof TypedNativeCall dn && Anchors.isDeactivate(dn)) {
                cur = dn.args().get(0);   // identity over rows (Anchors.isDeactivate)
                continue;
            }
            // ->cast(@Sub) in CHAIN position: a cast the mapping PROVES total
            // is a re-typing; a partial-membership cast needs the witness
            // filter (step 2 serves it on the instance variable).
            if (cur instanceof TypedCast tc
                    && Type.asClassType(tc.target()) instanceof Type.ClassType tct
                    && Type.asClassType(tc.source().info().type()) instanceof Type.ClassType sct) {
                if (!tct.fqn().equals(sct.fqn())
                        && !elements().castTotalByRoute(chainContext, tc.source(), tct.fqn())
                        && !elements().totalMembershipCast(chainContext, sct.fqn(), tct.fqn())) {
                    // PARTIAL membership in CHAIN position: the chain keeps
                    // the union row, GATED — a non-conforming row RAISES
                    // (pure cast exception), reads of the target's own
                    // properties are $p->cast(@T).prop reads (castGate)
                    if (!flattenHops.isEmpty()) {
                        // BELOW a flatten hop: a PSEUDO-HOP (ChainDispatch)
                        chainDispatch.pseudoHop(tc.source(), sct, tct,
                                flattenHops, flattenHopMany, flatSegs);
                    } else {
                        castGate = chainDispatch.gate(tc.source(), sct, tct, ops,
                                castGate == null);
                    }
                }
                cur = tc.source();
                continue;
            }
            TypedSpec ofRows = ClassSorts.ofRows(cur);
            if (ofRows != null) {
                cur = ofRows;
                continue;
            }
            if (cur instanceof TypedNativeCall nc && isClassToOne(nc)) {
                cur = nc.args().get(0);
                continue;
            }
            // in-chain from() re-scopes BOTH locals — dispatch reads chainContext (#18 2-binder root cause)
            if (cur instanceof TypedFrom fr) {
                context = chainContext = fromContext(fr, chainContext);
                cur = fr.source();
                continue;
            }
            // ->map(f|$f.assocEnd->...) with a CLASS-result mapper: the
            // flatten IS the mapper body with the source spliced for the
            // param (flatten composition is associative) — keep walking.
            if (cur instanceof TypedMap cm && Anchors.givesObjects(cm)) {
                cur = Pipelines.substituteParam(specs, cm.mapper(), cm.source());
                continue;
            }
            // CLASS-TERMINAL ASSOCIATION HOP: the flatten boundary — the
            // chain re-roots at the target over the JOIN. EMBEDDED hops
            // never reach here (the funnel's embedded dispatch owns them).
            if (Questions.isRead(cur)
                    && Type.asClassType(cur.info().type()) instanceof Type.ClassType
                    && (Type.asClassType(Questions.readOf(cur).info().type()) instanceof Type.ClassType
                            // a function VALUE's body read (the lambda's type
                            // is the generic FunctionDefinition<F>)
                            || Anchors.functionBodyRead(cur)
                            // a HANDLE's rows (execute's Result<T|m> is
                            // generic; its activities are rows all the same)
                            || (Questions.readOf(cur) instanceof TypedNativeCall hpn
                                    && planHandleRow(hpn)))) {
                // ASSOCIATION hops and NAVIGATE-SLOT-mapped class props both
                // flatten; truly EMBEDDED hops hit the assoc loud wall (#63).
                hopReads.put(flattenHops.size(), cur);
                flattenHops.add(Questions.propertyOf(cur));
                flattenHopMany.add(cur.info().multiplicity().isMany());
                flatSegs.add(new ArrayList<>());
                cur = Questions.readOf(cur);
                continue;
            }
            (flattenHops.isEmpty() ? ops
                    : flatSegs.get(flattenHops.size() - 1)).add(cur);
            cur = switch (cur) {
                case TypedFilter f -> f.source();
                case TypedLimit l -> l.source();
                case TypedDrop d -> d.source();
                case TypedSlice sl -> sl.source();
                case TypedSortBy sb -> sb.source();
                // instance removeDuplicates: whole-row DISTINCT (at worst
                // UNDER-dedups on joined helper columns — honest FAIL)
                case TypedDistinct d -> d.source();
                default -> throw new NotImplementedException("object-space operation "
                        + cur.getClass().getSimpleName() + " is not supported yet");
            };
        }
        TypedGetAll g = (TypedGetAll) cur;
        if (g.forEachDate()) {
            g = new TypedGetAll(g.classFqn(), List.of(   // dates resolve NOW
                    SubQueryLift.resolveDatesRelation(g.milestoning().get(0),
                            chainContext, letBindings, this::nested)),
                    false, true, g.info(), g.setId());
        }
        if (g.milestoning().size() > 2) {
            throw new MappingResolutionException("class fetch of '"
                    + g.classFqn() + "' with " + g.milestoning().size()
                    + " milestoning arguments is not supported", g.classFqn());
        }

        QuestionPlanner.Rows extent = questions.extent(g);
        FlattenOps.sortAboveCuts(extent == null ? List.of(ops) : java.util.stream.Stream.concat(
                java.util.stream.Stream.of(ops), flatSegs.stream()).toList(), top, extent != null,
                extent == null ? FlattenOps.tellsOrder(top) : !questions.isInAnyOrder(g));
        if (extent == null && g.milestoning().isEmpty() && !g.versionSweep()
                && temporal.temporalStrategy(g.classFqn()) != null) {
            // engine: .all() on a temporal class REQUIRES a date argument —
            // an unfiltered extent silently returns every version
            throw new MappingResolutionException("fetch of temporal class '"
                    + g.classFqn() + "' requires a milestoning date argument"
                    + " (use allVersions() for the unfiltered extent)",
                    g.classFqn());
        }
        // M3 temporal context: fresh ROOT frame per getAll (audit 10);
        // calculus = engine getMilestoningContextForAll (M:830-844)
        temporal = extent != null ? extent.dates() : TemporalFrame.rootFrame(ctx, sources, letBindings,
                g.forEachDate() ? List.of() : g.milestoning(),
                g.versionSweep(), g.classFqn());
        final Context fctx = chainContext;
        // AGGREGATION-AWARE rewrite: a groupBy over an aggregation-aware root
        // re-roots at the view whose specification covers the query
        String document = JsonSourceFrame.mappingOf(g.setId());
        String aggSet = extent != null || document != null ? null : AggregationAwareRouting.chooseSet(ctx, specs,
                dispatch(fctx, g.classFqn()), g, ops, top);
        String mainSet = extent != null || document != null ? null
                : AggregationAwareRouting.mainSet(ctx, dispatch(fctx, g.classFqn()), g.classFqn());
        if (mainSet != null) {
            // the routing, a fact of the resolution (census C15, 2026-12-03): the view chosen, else the main set
            routedSets.add(aggSet != null ? aggSet : mainSet);
        }
        ClassSource cs = extent != null ? extent.of() : sources.get(document != null ? document
                : dispatch(fctx, g.classFqn()), g.classFqn(), aggSet != null ? aggSet : g.setId(), fctx);
        if (extent == null && fctx.extentFrame() != null) {
            // rung 12: the chain ranges over a PLANNED class frame — the pipeline
            // IS the frame's CTE for every reader (a count, a property read, a filter)
            cs = ClassSources.withRootFrame(cs, fctx.extentFrame());
        }

        if (!flattenHops.isEmpty()) {
            top = readTheDates(hopReads, flatSegs, ops, top);
            if (extent == null && flatSegs.stream().flatMap(List::stream).anyMatch(FlattenOps::cuts)) {
                cs = cs.withRows(temporal.fetched(cs.pipeline(), g));
                g = g.atItsDates();
            }
        }
        Map<String, Substitution.AssocSub> flattenAssocs = new LinkedHashMap<>();
        // legend-engine keeps a row for an object that leads to none; a list of values drops it by its empty value, so
        // that a value that raises is met only by the rows the chain keeps
        boolean aRowForNone = extent == null && !objects
                && (top instanceof TypedProject || top instanceof TypedGroupBy);
        Stepped stepped = applyFlattenHops(cs, flattenHops, hopReads, flattenHopMany, flatSegs, ops, top,
                fctx, flattenAssocs, aRowForNone);
        cs = castGate == null ? stepped.rows() : stepped.rows().withCastGate(castGate);
        TypedSpec shown = questions.planned(top, cs, temporal, context);
        if (objects) {
            questions.requireAskedLists(shown, cs, temporal, context);
        }
        shown = !aRowForNone || stepped.last() == null ? shown : questions.whereThere(shown, stepped.last());
        return cutFirst(new OpChain(shown, tree, implicitSerialize,
                new ArrayList<>(questions.planned(ops, cs, temporal, context)), g, context, cs, flattenAssocs),
                !flattenHops.isEmpty(), extent != null);
    }

    /** {@code chain}, a cut in it made before the join of a list read off the objects the cut leaves: it counts objects
     *  at their dates. */
    private OpChain cutFirst(OpChain chain, boolean stepped, boolean ofAQuestion) {
        List<TypedSpec> ops = chain.ops();
        int cut = stepped && !ofAQuestion ? -1 : FlattenOps.cutBeneathAList(ops, chain.top());
        if (cut < 0) {
            return chain;
        }
        if (stepped) {
            throw new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a list read off the objects that '"
                    + ops.get(cut).getClass().getSimpleName() + "' leaves of those a step leads to is not supported yet");
        }
        TypedGetAll g = chain.getAll();
        ClassSource all = ofAQuestion ? chain.cs()
                : chain.cs().withRows(temporal.fetched(chain.cs().pipeline(), g));
        return new OpChain(chain.top(), chain.tree(), chain.implicitSerialize(), new ArrayList<>(ops.subList(0, cut)),
                ofAQuestion ? g : g.atItsDates(), chain.context(),
                left(all, ops.subList(cut, ops.size()), chain.context()), chain.flattenAssocs());
    }

    /** {@code src}'s objects that {@code ops}, a filter, a sort or a cut each, leave. */
    private ClassSource left(ClassSource src, List<TypedSpec> ops, Context context) {
        BelowScope below = belowScope(src, ops, context, unjoined(src));
        return src.withRows(FlattenOps.spliceBelow(below.pipeline(), ops, below.sub()));
    }

    /** Learns the dates a class query's {@code steps} state, and those of what is read between and after them;
     *  {@code top}, what it reads at a second date told apart. */
    private TypedSpec readTheDates(Map<Integer, TypedSpec> steps, List<List<TypedSpec>> between, List<TypedSpec> ops,
            TypedSpec top) {
        StepDates dates = new StepDates(temporal);
        for (int i = between.size() - 1; i >= 0; i--) {
            TypedSpec step = steps.get(i);
            if (step != null) {
                DateSplit.splitBelow(between.get(i), step, dates.here(), synthetics);
            }
            dates.read(between.get(i));
            if (step != null) {
                dates = dates.after(step);
            }
        }
        TypedSpec shown = DateSplit.splitDatedHeads(ops, top, dates.here(), synthetics);
        dates.read(ops);
        if (shown instanceof TypedProject || shown instanceof TypedGroupBy) {
            terminalLambdas(shown).forEach(dates::read);
        }
        temporal = dates.all();
        return shown;
    }

    /** A query's rows once its steps are taken, and the last of the steps that leads to rows of its own: an object kept
     *  in the row before it is there wherever that is. */
    private record Stepped(ClassSource rows, QuestionPlanner.@com.legend.base.Nullable LastStep last) {}

    /** Re-root DEEPEST-FIRST: each flatten joins its hop target onto the
     * accumulated source after applying the segment below it; the hop
     * ABOVE reads off the re-rooted class, so its name joins the demand
     * heads (the target must materialize with that nav/slot step). A
     * cast pseudo-hop re-roots at the subtype's extent (CastReRoot). */
    private Stepped applyFlattenHops(ClassSource cs0, List<String> flattenHops,
            Map<Integer, TypedSpec> hopReads, List<Boolean> flattenHopMany, List<List<TypedSpec>> flatSegs,
            List<TypedSpec> ops, TypedSpec top, Context fctx,
            Map<String, Substitution.AssocSub> flattenAssocs, boolean keepsEveryRow) {
        ClassSource cs = cs0;
        QuestionPlanner.LastStep last = null;
        for (int i = flattenHops.size() - 1; i >= 0; i--) {
            String hop = flattenHops.get(i);
            requireDatesInReach(cs, flatSegs.get(i), null);
            if (hop.startsWith(ChainDispatch.CAST_HOP)) {
                cs = CastReRoot.reRoot(ctx, sources, callees, () -> freshVarCounter++,
                        this::belowOpsApplied, cs,
                        hop.substring(ChainDispatch.CAST_HOP.length()),
                        fctx, flatSegs.get(i));
                last = null;
                continue;
            }
            TypedSpec value = cs.bindings().get(hop);
            boolean ofItsOwn = value == null || !(Pipelines.unwrapToOne(value) instanceof TypedNewInstance);
            if (ofItsOwn) {
                last = QuestionPlanner.LastStep.of(cs, temporal, java.util.Objects.requireNonNull(hopReads.get(i)), fctx);
            }
            // the NEXT hop's downstream paths, prefixed by its name: the
            // tails this hop materializes for it (a slot-of-slot read past
            // the next hop composes inside this hop — the depth leg)
            // ...and every hop ABOVE it in turn: the whole remaining hop
            // chain with each hop's downstream paths, so one association
            // hop materializes the slot chain the rest of the query walks
            Set<List<String>> nextTails = FlattenOps.nextTails(i, flattenHops,
                    flattenHopMany, flatSegs, ops, top);
            Set<String> next = i == 0 || FlattenOps.nextHopFans(i, flattenHopMany, flatSegs, ops, top)
                    || flattenHops.get(i - 1).startsWith(ChainDispatch.CAST_HOP)
                    ? Set.of() : Set.of(flattenHops.get(i - 1));
            if (ofItsOwn && !next.isEmpty() && navProvenance.keepsInItsRow(cs, hop, flattenHops.get(i - 1))) {
                nextTails.remove(List.of(flattenHops.get(i - 1)));
                next = Set.of();
            }
            cs = flattenSource(cs, hop, fctx,
                    i == 0 ? ops : flatSegs.get(i - 1),
                    i == 0 ? top : null,
                    next, nextTails,
                    flattenAssocs, flatSegs.get(i), keepsEveryRow);
            // a step dates what it joins; an object kept in the row is read off joins still to be made
            temporal = (ofItsOwn ? temporal.settling(TemporalFrame.joinedOnto(cs.pipeline())) : temporal)
                    .goneOn(hop, cs.classFqn());
        }
        requireDatesInReach(cs, ops, top);
        return new Stepped(cs, last);
    }

    /** {@link TemporalFrame#requireDatesInReach} of all that {@code ops} and {@code top}, asked of {@code of}'s objects,
     *  read. */
    private void requireDatesInReach(ClassSource of, List<TypedSpec> ops,
            @com.legend.base.Nullable TypedSpec top) {
        for (TypedSpec op : ops) {
            if (op instanceof TypedFilter f) {
                temporal.requireDatesInReach(of, f.predicate());
            } else if (op instanceof TypedSortBy sb) {
                temporal.requireDatesInReach(of, sb.key());
            }
        }
        if (top instanceof TypedProject || top instanceof TypedGroupBy) {
            terminalLambdas(top).forEach(fn -> temporal.requireDatesInReach(of, fn));
        }
    }

    /** The segment below a cast pseudo-hop applied over the composed
     * source (materialized): CastReRoot's below-ops hook. */
    private TypedSpec belowOpsApplied(ClassSource src, List<TypedSpec> ops,
            Context context) {
        ops = questions.planned(ops, src, temporal, context);
        BelowScope bsc = belowScope(src, ops, context, joinedFor(src, ops, Set.of()));
        return FlattenOps.applyBelow(bsc.pipeline(), ops, bsc.sub());
    }

    /** {@code src}'s rows as its mapping writes them, none of its tables joined yet. */
    private static Pipelines.Materialized unjoined(ClassSource src) {
        return new Pipelines.Materialized(src.pipeline(), Map.of(), Set.of());
    }

    /** {@code src}'s rows with the tables that {@code ops} read joined to them, each at its dates. */
    private Pipelines.Materialized joinedFor(ClassSource src, List<TypedSpec> ops, Set<String> ends) {
        Set<List<String>> reads = new LinkedHashSet<>(readsBelow(src, ops));
        reads.addAll(assocMaterial.readsOfConditions(src, reads, ends));
        Pipelines.Materialized m = Pipelines.materialize(src.pipeline(), tablesRead(src, reads), src.classFqn());
        return new Pipelines.Materialized(temporal.applyJoinTemporalFilters(m.pipeline(), src, JoinDates.of(temporal,
                src, null, temporal.root(), reads, navigationsOf(src, reads), m.slotPrefixes())), m.slotPrefixes(),
                m.stripped());
    }

    /** What {@code ops}, asked of {@code src}'s objects before a step is taken from them, read of each. */
    private static Set<List<String>> readsBelow(ClassSource src, List<TypedSpec> ops) {
        return FlattenOps.splitBelowOps(ops, src).spliceFull();
    }

    /** The navigations of {@code src}'s own that {@code reads} go through, by their steps' aliases. */
    private static Map<String, String> navigationsOf(ClassSource src, Set<List<String>> reads) {
        Map<String, String> out = new LinkedHashMap<>();
        Set<String> steps = Pipelines.navSteps(src.pipeline()).keySet();
        for (List<String> path : reads) {
            TypedSpec value = src.bindings().get(SyntheticHeads.realHead(path.get(0)));
            String step = value == null ? null : InnerDemand.navSlotAlias(value, src.rowVar(), steps);
            if (step != null) {
                out.putIfAbsent(step, path.get(0));
            }
        }
        return out;
    }

    /** The tables {@code src}'s mapping joins that {@code reads} are read through, by their joins' aliases: a value's
     *  own, and those on the way to an object. */
    private Set<String> tablesRead(ClassSource src, Set<List<String>> reads) {
        Set<String> tables = Pipelines.slotAliases(src.pipeline());
        Set<String> read = new LinkedHashSet<>(
                JoinDates.tablesOf(temporal, src, null, temporal.root(), reads).keySet());
        Map<String, TypedNavigate> steps = Pipelines.navSteps(src.pipeline());
        navigationsOf(src, reads).keySet().forEach(alias -> OccurrenceBundling.demandSiblingSlots(
                java.util.Objects.requireNonNull(steps.get(alias)), tables, read));
        return Pipelines.closeOverConditions(src.pipeline(), read);
    }

    /** Refuses a read, before a step, of the object the step leads to as it is at another date, where the tables it is
     *  read through are joined to its owner's row: one join would serve both dates. */
    private static void requireOneDateOfItsTables(ClassSource src, Set<List<String>> reads) {
        Map<String, TypedNavigate> steps = Pipelines.navSteps(src.pipeline());
        for (List<String> path : reads) {
            if (SyntheticHeads.isAtAnotherDate(path.get(0))) {
                Set<String> onTheWay = new LinkedHashSet<>();
                navigationsOf(src, Set.of(path)).keySet().forEach(alias -> OccurrenceBundling.demandSiblingSlots(
                        java.util.Objects.requireNonNull(steps.get(alias)), Pipelines.slotAliases(src.pipeline()),
                        onTheWay));
                if (!onTheWay.isEmpty() || Substitution.embeddedPartialOf(
                        src.bindings().get(SyntheticHeads.realHead(path.get(0)))) != null) {
                    throw new NotImplementedException(CatalogFeature.DATED_NAVIGATION, "navigation '"
                            + SyntheticHeads.displayName(path.get(0)) + "', whose tables its owner's row joins, at one"
                            + " date in a filter and at another in the step after it is not supported yet");
                }
            }
        }
    }

    /** Milestoned property functions: each head's temporal arguments,
     * chain-keyed (conflicting dates for one chain are loud — the date
     * split renamed genuine two-date heads before this runs). */
    /** {@code predicate}, a query's own filter on {@code cs} with the class's bindings substituted in, placed outside
     *  any store query where the statement places it there ({@link StampedCode#filters}): on a class a model-to-model
     *  mapping made, under a graph fetch with no chain to a store (the one-edition plan of record's item 34,
     *  2026-12-03). Placed after the substitution, so that the reads the earlier passes keyed by the filter's own nodes
     *  are found; the mapping's transforms it brought in are placed alike already. */
    private TypedLambda placedFilter(ClassSource cs, TypedLambda predicate) {
        return outside.filters() && sources.madeByModelToModel(cs.classFqn())
                ? (TypedLambda) com.legend.compiler.spec.edition.OutsideAStoreQuery.all(predicate, ctx)
                : predicate;
    }

    private Map<String, TemporalFrame.TemporalSpec> collectChainSpecs(
            ClassSource cs, List<TypedSpec> ops, TypedSpec top,
            @com.legend.base.Nullable List<TypedGraphTree> tree) {
        Map<String, TemporalFrame.TemporalSpec> specs =
                new LinkedHashMap<>();
        Map<String, String> undated = new LinkedHashMap<>();
        for (TypedSpec op : ops) {
            if (op instanceof TypedFilter f) {
                temporal.collectTemporalSpecs(f.predicate(), specs, undated);
            }
            if (op instanceof TypedSortBy sb) {
                temporal.collectTemporalSpecs(sb.key(), specs, undated);
            }
        }
        for (TypedLambda fn : lambdasOf(top)) {
            temporal.collectTemporalSpecs(fn, specs, undated);
        }
        if (tree != null) {
            temporal.collectEmbeddedSpecs(cs.classFqn(), cs.bindings(), ofTheRow(tree), "", specs, undated);
        }
        temporal.requireOneDateAHop(specs, undated);
        return specs;
    }

    /** A nested statement resolved mid-pipeline (a closed from() inside a
     * predicate) keeps the OUTER serialize's envelope state (72b). */
    private TypedSpec resolveNested(TypedSpec r, Context context) {
        var cfg0 = serializeTypeCfg;
        boolean checked0 = checkedEnvelope;
        try {
            return resolveNode(r, context);
        } finally {
            serializeTypeCfg = cfg0;
            checkedEnvelope = checked0;
        }
    }

    /** The chain a graph terminal serializes, as the type-checker typed it: an explicit serialize's source under its
     *  graph fetch (the serialize itself is typed String), else the root itself (the implicit serialize). Its
     *  MULTIPLICITY is the graph node's: a chain ending in {@code first()} declares {@code [0..1]}, one ending in
     *  {@code toOne()} {@code [1]} ({@code GraphAnswerTypeTest}; the honest-verdicts build, 2026-12-05). The node's
     *  CLASS stays the extent's ({@code g.info()}), as on main: the chain's own class (a map to another class answers
     *  that class's objects) was taken out of step 1 on 2026-12-06 -- it turned the metamodel sides' database judge
     *  into a decline -- and lands with the metamodel documents' identity (BUILD.md's follow-up). */
    static TypedSpec serializedChain(TypedSpec top) {
        if (top instanceof TypedSerialize sz) {
            return sz.source() instanceof TypedGraphFetch gf ? gf.source() : sz.source();
        }
        return top;
    }

    private static TypedLambda lambdaOver(TypedVariable self, TypedSpec body) {
        return new TypedLambda(List.of(self.name()), List.of(body), ExprType.one(new Type.FunctionType(
                List.of(new Type.Param(self.info().type(), self.info().multiplicity())),
                new Type.Param(body.info().type(), body.info().multiplicity()))));
    }

    /** The nodes of {@code tree} read off the row itself: its own, and those of the objects written under a key over
     *  the same row. */
    private static List<TypedGraphTree> ofTheRow(List<TypedGraphTree> tree) {
        if (tree.stream().allMatch(t -> t.value() == null)) {
            return tree;
        }
        List<TypedGraphTree> out = new ArrayList<>();
        for (TypedGraphTree t : tree) {
            if (t.value() == null) {
                out.add(t);
            } else if (GraphEmission.ownObject(t.value())) {
                out.addAll(ofTheRow(t.children()));
            }
        }
        return out;
    }

    /** What a graph fetch reads of its root's own row: a checked one, what the root's constraints read too. */
    private List<TypedGraphTree> readOfRoot(List<TypedGraphTree> tree, ClassSource root) {
        return !checkedEnvelope ? tree : new GraphEmission(ctx, sources, assocMaterial, temporal, this::dispatch,
                () -> freshVarCounter++).readOfRoot(root.classFqn(), tree);
    }

    private static boolean mayBeNone(com.legend.compiler.element.type.Multiplicity m) {
        return !(m instanceof com.legend.compiler.element.type.Multiplicity.Bounded b) || b.lower() == 0;
    }

    /** The list of values {@code list} serializes, those there are, as one JSON array. */
    private TypedSpec arrayOf(TypedSerialize list, Context context) {
        TypedSpec values = Questions.inOrder(resolveNode(list.source(), context));
        if (values == null) {
            throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "a graph's list of values that no rows hold,"
                    + " made by " + list.source().getClass().getSimpleName() + ", is not supported yet");
        }
        Type.RelationType row = Type.requireRelationSchema(values.info().type());
        Type.Column held = row.columns().get(0);
        TypedVariable v = new TypedVariable("_v" + freshVarCounter++, ExprType.one(row));
        TypedSpec value = new TypedPropertyAccess(v, held.name(), new ExprType(held.type(), held.multiplicity()));
        TypedSpec there = !mayBeNone(held.multiplicity()) ? values : new TypedFilter(values, lambdaOver(v,
                new TypedNativeCall(java.util.Objects.requireNonNull(callees.isNotEmpty()), List.of(value),
                        ExprType.one(Type.Primitive.BOOLEAN))), values.info(), TypedFilter.Stamp.NONE);
        return new TypedSerializeGraph(there, v.name(), List.of(new TypedFuncCol("value", lambdaOver(v, value), null)),
                List.of(), true, true, new ExprType(held.type(),
                        com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_MANY));
    }

    /** {@code asked} over its class's rows. A graph's computed values go the one way a projection's columns do, and the
     *  graph is built of what they come to ({@link GraphValues}). */
    private TypedSpec resolveRows(TypedSpec asked, Context context) {
        TypedSerialize graph = asked instanceof TypedSerialize sz ? sz : null;
        TypedGraphFetch fetch = graph != null && graph.source() instanceof TypedGraphFetch gf ? gf : null;
        GraphValues values = graph == null ? null : GraphValues.of(graph);
        TypedSpec objects = serializedChain(asked);
        OpChain phase1 = collectOpChain(values == null || values.areNone() ? asked : values.over(objects), context,
                graph != null);
        TypedSpec top = phase1.top();
        List<TypedGraphTree> tree = phase1.tree();
        if (graph != null && top instanceof TypedProject planned) {
            values = java.util.Objects.requireNonNull(values).of(planned).inPlace();
            top = values.over(objects);
            tree = values.tree();
            serializeTypeCfg = graph.config().map(GraphEmission::serializeTypeConfig).orElse(null);
            checkedEnvelope = fetch != null && fetch.checked();
        }
        List<TypedSpec> ops = phase1.ops();
        top = DateSplit.splitDatedHeads(ops, top, temporal, synthetics);
        boolean implicitSerialize = phase1.implicitSerialize();
        TypedGetAll g = phase1.getAll();
        context = phase1.context();
        ClassSource cs0 = phase1.cs();

        // 2. Demand scan over ALL the chain's user lambdas (one funnel with
        //    the substitution — they cannot drift), close over slot
        //    conditions, materialize.
        // POSITION-AWARE demand (the positional rule table): to-many paths
        // in PROJECTION position explode via LEFT JOIN; in FILTER position
        // they become implicit EXISTS per boolean leaf.
        // ENTRY RULE (learned three times now): scans enter through the
        // lambda's BODY — entering via the lambda itself trips the shadow
        // stop on its own parameter.
        Set<List<String>> filterPaths = new LinkedHashSet<>();
        Set<List<String>> projectionPaths = new LinkedHashSet<>();
        Map<String, List<AggDemand>> aggDemands =
                new LinkedHashMap<>();
        collectOpDemand(ops, cs0, filterPaths, projectionPaths, aggDemands);
        CorrelatedSubselects.aggScanFilters(ops, cs0, aggDemands,
                this::isToManyAssocHead, this::isAssocOrNavHead);
        if (tree == null && implicitSerialize) {
            tree = new GraphEmission(ctx, sources, assocMaterial, temporal, this::dispatch, () -> freshVarCounter++).synthesizeScalarTree(cs0);
        }
        GraphEmission.Written written = fetch == null || fetch.as() == null && fetch.rules() == null ? null
                : new GraphEmission.Written(fetch.as(), fetch.rules());
        if (tree != null) {
            // GRAPH terminal: LEAF paths feed slot demand; class-typed
            // children correlate — buildGraphNode materializes them
            projectionPaths.addAll(InnerDemand.rowReads(
                    written != null ? ofTheRow(tree) : readOfRoot(ofTheRow(tree), cs0), cs0, ctx));
        }
        for (TypedLambda fn : lambdasOf(top)) {
            for (TypedSpec b : fn.body()) {
                CorrelatedSubselects.aggScan(b, fn.parameters().get(0), cs0,
                        aggDemands, projectionPaths,
                        this::isToManyAssocHead, this::isAssocOrNavHead);
            }
            synthetics.corrPredOuterDemand(fn, projectionPaths);
        }
        if (tree == null && context.executedExtent()) {
            // EXECUTED EXTENT (batch 78): a read over an executed frame's
            // values ranges over the instances the engine materialized —
            // the extent's rows, i.e. the set's own property mappings
            // joined exactly as the whole-instance envelope joins them
            // (six rows of a class whose primitive properties join a
            // versioned table; the read alone would join nothing and
            // give three). The implicit scalar tree's leaf paths are that
            // demand.
            projectionPaths.addAll(InnerDemand.rowReads(new GraphEmission(ctx, sources,
                    assocMaterial, temporal, this::dispatch,
                    () -> freshVarCounter++).synthesizeScalarTree(cs0), cs0, ctx));
        }
        Map<TypedSpec, Substitution.InQueryRead> inQueryReads =
                inQueryReadsFor(ops, top, tree, context);
        Set<List<String>> paths = new LinkedHashSet<>(filterPaths);
        paths.addAll(projectionPaths);

        Map<String, TemporalFrame.TemporalSpec> chainSpecs =
                collectChainSpecs(cs0, ops, top, tree);
        temporal = temporal.withSpecs(chainSpecs);

        // NAV-DATE (#32): a spec date that READS A NAVIGATION off the
        // parent ($o.product($o.orderDetails.settlementDate)) demands
        // that chain like any other read; its step SINKS below every
        // consuming head join (materializeRoot) so the composed date
        // column sits on the head's LEFT row for the outer-date window.
        // FIRST-READ order of the root's joins (SlotOrder), taken BEFORE
        // the nav-date chains are prepended for registration
        List<String> firstReadHeads = InnerDemand.firstReadHeads(projectionPaths, filterPaths);
        paths = InnerDemand.withNavDatePaths(paths, chainSpecs.values());
        Set<String> ends = new LinkedHashSet<>(aggDemands.keySet());
        if (tree != null) {
            ends.addAll(InnerDemand.fetched(written != null ? ofTheRow(tree) : readOfRoot(ofTheRow(tree), cs0)));
        }
        final Set<List<String>> read = assocMaterial.withReadsOfConditions(cs0, paths, ends,
                phase1.flattenAssocs().keySet());

        // View-join pruning on the FRAME path: un-read join-navigating
        // view columns release their frame slots (Pipelines.narrowFrameSource)
        final ClassSource cs = Pipelines.narrowFrameSource(cs0, read);
        read.forEach(cs::refuseUnreadable);

        NavPlan navPlan = registerNavigations(cs, read,
                InnerDemand.occurrenceSplitChains(filterPaths, projectionPaths));
        Set<String> dateAliases = InnerDemand.navDateAliases(
                chainSpecs.values(), navPlan.navHeadByAlias());
        Set<String> demanded = navPlan.demanded();
        Set<String> demandedNavs = navPlan.demandedNavs();
        Map<String, Substitution.AssocSub> assocs = navPlan.assocs();
        assocs.putAll(phase1.flattenAssocs());   // #63 flatten provenance
        Map<String, NavMaterializer.NavMat> navMats = navPlan.navMats();
        Map<String, String> navHeadByAlias = navPlan.navHeadByAlias();
        Map<String, String> extraNavHeads = navPlan.extraNavHeads();
        Map<String, List<List<String>>> extraNavTails =
                navPlan.extraNavTails();
        var navSteps = navPlan.navSteps();

        // Mapping ~distinct stays IN the pipeline (a distinct subselect —
        // the engine's own emission, its "could optimize to collapse" TODO
        // notwithstanding): deferring it to the projected output dedups
        // over the PROJECTED SUBSET of columns, which changes row counts
        // whenever the projection is not injective on the distinct tuple
        // (corpus testDistinctMappingSimpleProjectSelectOneOfTheDistinct-
        // Properties: name-only projection must keep BOTH 'IF 2' rows).
        RootPipe rootPipe = materializeRoot(cs, g, demanded, demandedNavs,
                navMats, navHeadByAlias, assocs, dateAliases,
                navPlan.compositeConds(),
                InnerDemand.stepOrder(firstReadHeads, navHeadByAlias),
                InnerDemand.navDateConsumers(chainSpecs, navHeadByAlias), read);
        Pipelines.Materialized m = rootPipe.m();
        final TypedSpec materializedPipe = rootPipe.materializedPipe();

        Map<String, Substitution.ExistsSub> existsSubs =
                registerExistsSubs(cs, paths, filterPaths,
                        withTerminal(ops, top), context, assocs);

        AssocPlan assocPlan = registerAssociationJoins(cs, paths, read, context,
                navSteps, extraNavHeads, extraNavTails, assocs,
                navPlan.corrNavHeads(), navPlan.navTails(),
                navPlan.compositeConds().keySet(), phase1.flattenAssocs());
        List<AssociationJoins.AssocJoin> assocJoins = assocPlan.assocJoins();
        Map<String, AssociationJoins.AssocJoin> joinsByChain = assocPlan.joinsByChain();

        // subType(@Sub) casts dispatch through the SUBTYPE's binding
        // table (same-source inheritance) — registered after
        // materialization so the scan never perturbs join demand; a
        // COMPOSED row (the chain flattened to-many hops) carries every
        // hop's subtype columns — the instance variable IS the last hop,
        // so its tables register under the composed prefix only
        CorrelatedSubselects.registerSubTypeSubs(cs, top, sources, assocs,
                cs.composedPrefix());

        // 2a'. JOIN-KEY COLLECTION under mapping ~distinct (engine L5135):
        // demanded joins' source-side key columns must survive the
        // ~distinct narrowing select — widen it (the distinct then dedups
        // over the widened row, exactly the engine's query-dependent
        // distinct tuple). Aggregated-navigation materials build here so
        // their conditions participate.
        Map<String, AssociationJoins.AssocJoin> chainMids =
                new LinkedHashMap<>();
        Map<String, AssociationJoins.AssocJoin> aggMaterials =
                corrSubs.buildAggMaterials(temporal, cs, context, aggDemands,
                        chainMids);
        TypedSpec keyWidenedPipe = Pipelines.widenPipeForJoinKeys(materializedPipe,
                assocJoins, aggMaterials, existsSubs);
        if (keyWidenedPipe != materializedPipe) {
            m = new Pipelines.Materialized(keyWidenedPipe, m.slotPrefixes(),
                    m.stripped());
        }

        dottedExists.register(temporal, cs, ops, DottedExists.EmptinessPaths.of(
                ops, lambdasOf(top)), context,
                assocs, existsSubs, this::nestedScope);

        JoinedPipe joined = foldAssociationJoins(cs, m, keyWidenedPipe,
                assocJoins, aggMaterials, aggDemands, chainMids);
        m = joined.m();
        // form-2 outer-nav dates: windows over the JOINED frame (Leg 2)
        m = temporal.applyOuterNavDateFilters(cs, m, joinsByChain);
        List<AssociationJoins.AssocJoin> aggAssocJoins = joined.aggAssocJoins();
        Map<TypedSpec, Substitution.AggRead> aggReads = joined.aggReads();

        // Association-end names for honest bare-head errors (audit R3).
        Set<String> assocEnds = new LinkedHashSet<>(assocs.keySet());
        for (List<String> path : paths) {
            if (!cs.bindings().containsKey(path.get(0))
                    && ctx.findAssociationOf(cs.classFqn(), path.get(0)).isPresent()) {
                assocEnds.add(path.get(0));
            }
        }

        // 3. Fold the ops back on, bottom-up, substituting filter lambdas.
        // Fresh row var must not collide with any lambda param in reach
        // (user lambdas may legally be named _rN); scan and skip.
        String fresh = CorrelatedSubselects.freshRowVar(cs, ops, top,
                assocJoins, aggAssocJoins, existsSubs,
                () -> freshVarCounter++);
        TypedSpec pipeline = m.pipeline();
        final Context closedCtx = context;   // a self-contained from() in a predicate resolves first (72b)
        for (int i = ops.size() - 1; i >= 0; i--) {
            pipeline = switch (ops.get(i)) {
                case TypedFilter f -> f.rebuilt(pipeline, placedFilter(cs,
                        substitution(cs, m, assocs, assocEnds, existsSubs, aggReads, inQueryReads, true, fresh, f.predicate(), context)
                                .rewriteLambda((TypedLambda) SubQueryLift.resolveClosed(
                                        f.predicate(), new java.util.LinkedHashSet<>(),
                                        r -> resolveNested(r, closedCtx)))),
                        pipeline.info());
                // a positional op (first/take/drop/slice) over an ORDERED
                // metamodel collection follows the store's declaration
                // ordinal, never the scan order (H2 scans a keyed table in
                // key order; corpus testEnumTheSame: enumerationMappings
                // ->first() is Foo by declaration, Active by key)
                case TypedLimit l -> new TypedLimit(FlattenOps.byDeclarationOrder(pipeline), l.count(), pipeline.info());
                case TypedDrop d -> new TypedDrop(FlattenOps.byDeclarationOrder(pipeline), d.count(), pipeline.info());
                case TypedSlice sl -> new TypedSlice(FlattenOps.byDeclarationOrder(pipeline), sl.start(), sl.stop(),
                        pipeline.info(), sl.function());
                case TypedSortBy sb -> new TypedSortBy(pipeline,
                        substitution(cs, m, assocs, assocEnds, existsSubs, aggReads, inQueryReads, false, fresh, sb.key(), context).rewriteLambda(sb.key()),
                        sb.ascending(), sb.keyAlias(), pipeline.info());
                case TypedDistinct d -> instanceDistinct(cs, m, pipeline, ops.subList(i + 1, ops.size()), aggReads);
                default -> throw new IllegalStateException("resolver bug: uncollected op");
            };
        }

        // 4. The relation-shaping boundary: info UNCHANGED.
        final TypedSpec base = questions.extent(g) != null && !questions.isInAnyOrder(g)
                ? FlattenOps.inDocumentOrder(pipeline) : pipeline;
        final Pipelines.Materialized rows = m;
        final Context rowContext = context;
        Function<TypedLambda, TypedLambda> sub = fn -> substitution(cs, rows, assocs, assocEnds, existsSubs,
                aggReads, inQueryReads, false, fresh, fn, rowContext).rewriteLambda(fn);
        if (tree != null) {   // 4a. GRAPH terminal (H4a snapshot envelope)
            GraphValues ofRow = values == null ? new GraphValues(tree, null)
                    : !(top instanceof TypedProject columns) ? new GraphValues(tree, values.rules())
                    : values.of(columns).with(f -> (TypedLambda) Questions.placed(sub.apply(f)));
            // the node's class is the extent's, its multiplicity the serialized chain's own (serializedChain)
            TypedSpec graphs = graphOf(cs, base, m, fresh, ofRow.tree(), context, written == null ? null
                    : new GraphEmission.Written(written.classFqn(), ofRow.rules()),
                    new ExprType(g.info().type(), objects.info().multiplicity()));
            return questions.extent(g) == null ? FlattenOps.besideOthers(graphs) : graphs;
        }
        // An agg map may be the BARE instance var (x|$x : y|$y->count()) —
        // COUNT(*)-style; it becomes the identity over the row.
        Function<TypedLambda, TypedLambda> whole = fn -> substitution(cs, rows, assocs, assocEnds, existsSubs,
                aggReads, inQueryReads, false, fresh, fn, rowContext).identityLambda(fn);
        TypedSpec shaped = shaped(top, base, sub, whole);
        return top instanceof TypedProject && questions.extent(g) == null ? FlattenOps.besideOthers(shaped) : shaped;
    }

    /** The graph of {@code tree} over {@code pipeline}'s rows, each of its values a function of the row {@code fresh}. */
    private TypedSpec graphOf(ClassSource cs, TypedSpec pipeline, Pipelines.Materialized m, String fresh,
            List<TypedGraphTree> tree, Context context, GraphEmission.@com.legend.base.Nullable Written written,
            ExprType info) {
        TypedSerializeGraph env = new GraphEmission(ctx, sources, assocMaterial, temporal.withSpecs(Map.of()),
                this::dispatch, () -> freshVarCounter++).buildGraphNode(cs, pipeline, m.slotPrefixes(), m.stripped(), fresh, tree,
                        context, /*arrayWrap*/ true, info, checkedEnvelope, written);
        return serializeTypeCfg == null ? env : GraphEmission.withTypeKey(env, serializeTypeCfg,
                GraphEmission.stringPlusCallee(ctx), serializeTypeCfg.includeObjectReference()
                        ? GraphEmission.objectReference(ctx, sources, cs, env) : null);
    }

    /** {@code top}, a projection or a grouping, over {@code base}: {@code sub} writes a lambda over the rows, and
     *  {@code whole} one that is its object itself. */
    private static TypedSpec shaped(TypedSpec top, TypedSpec base, Function<TypedLambda, TypedLambda> sub,
            Function<TypedLambda, TypedLambda> whole) {
        Function<TypedAggCol, TypedAggCol> subAgg = a ->
                new TypedAggCol(a.name(),
                        isBareUserVar(a.map()) ? whole.apply(a.map()) : sub.apply(a.map()),
                        a.reduce(),
                        a.order().stream().map(o -> new TypedAggCol.AggOrder(
                                sub.apply(o.key()), o.ascending(), o.nullOrder())).toList());
        return switch (top) {
            case TypedProject p -> new TypedProject(base,
                    p.columns().stream().map(col -> new TypedFuncCol(col.name(),
                            sub.apply(col.fn()), col.documentation())).toList(),
                    p.info());
            case TypedGroupBy gb -> new TypedGroupBy(base,
                    gb.keys().stream().map(k -> new TypedGroupBy.GroupKey(k.column(),
                            Optional.of(sub.apply(k.fn().orElseThrow(() ->
                                    new NotImplementedException(
                                            CatalogFeature.QUERY_GROUP_BY, "class-source groupBy"
                                            + " key '" + k.column() + "' without an"
                                            + " extraction lambda is not supported"
                                            + " yet")))))).toList(),
                    gb.aggs().stream().map(subAgg).toList(),
                    gb.info());
            default -> throw new IllegalStateException("unreachable");
        };
    }

    /** The lambdas {@code top} carries, where it shapes a relation; none where it is a graph of plain nodes. */
    private static List<TypedLambda> lambdasOf(TypedSpec top) {
        return top instanceof TypedProject || top instanceof TypedGroupBy ? terminalLambdas(top) : List.of();
    }

    /** The object-space lambdas a relation-shaping terminal carries. */
    static List<TypedLambda> terminalLambdas(TypedSpec top) {
        List<TypedLambda> out = new ArrayList<>();
        switch (top) {
            case TypedProject p -> p.columns().forEach(c -> out.add(c.fn()));
            case TypedGroupBy g -> {
                g.keys().forEach(k -> k.fn().ifPresent(out::add));
                g.aggs().forEach(a -> out.add(a.map()));
            }
            default -> throw new IllegalStateException("unreachable");
        }
        return out;
    }

    /** {@code x|$x} — the whole-instance map of a COUNT(*)-style aggregate. */
    private static boolean isBareUserVar(TypedLambda l) {
        return l.body().size() == 1
                && l.body().get(0) instanceof TypedVariable v
                && l.parameters().size() == 1
                && v.name().equals(l.parameters().get(0));
    }

    /** The navigate-slot alias a class-typed head binding reads, or null. */


    /** Aggregate natives that reduce a to-many navigation in projection
     * position (exact FQNs from the catalog — never name suffixes). */
            /** COUNT over no children is pure 0 — the LEFT join delivers NULL. */
        /** One aggregate call over a to-many association path in projection
     * position: {@code $f.employees.age->max()}. Substitutes as a column
     * read off the head's grouped-subselect join (engine subAggregation
     * shape) — the path is NOT bare-demanded, so no row explosion. */
    /** The class FQN reached after {@code upto} property hops from the
     * source class; null when any hop is not a class-typed property. */
    record AggDemand(TypedNativeCall node,
            @com.legend.base.Nullable String leaf, @com.legend.base.Nullable TypedLambda mapper,
            @com.legend.base.Nullable TypedLambda orderKey, boolean orderAsc,
            boolean filterPosition) {

        AggDemand(TypedNativeCall node, @com.legend.base.Nullable String leaf) { this(node, leaf, null, null, true, false); }
        AggDemand(TypedNativeCall node, @com.legend.base.Nullable String leaf,
                @com.legend.base.Nullable TypedLambda mapper) { this(node, leaf, mapper, null, true, false); }
        AggDemand(TypedNativeCall node, @com.legend.base.Nullable String leaf,
                @com.legend.base.Nullable TypedLambda mapper,
                @com.legend.base.Nullable TypedLambda orderKey, boolean orderAsc) {
            this(node, leaf, mapper, orderKey, orderAsc, false);
        }

        /** Target-side property heads this demand reads — feeds the
         * target's slot demand. */
        List<String> demandLeaves() {
            List<String> out = new ArrayList<>();
            if (leaf != null) {
                out.add(leaf);
            } else {
                for (List<String> pth : lambdaHeads(
                        java.util.Objects.requireNonNull(mapper, "mapper"))) {
                    out.add(pth.get(0));
                }
            }
            if (orderKey != null) {
                for (List<String> pth : lambdaHeads(orderKey)) {
                    out.add(pth.get(0));
                }
            }
            return out;
        }

        private static Set<List<String>> lambdaHeads(TypedLambda fn) {
            Set<List<String>> ps = new LinkedHashSet<>();
            for (TypedSpec b : fn.body()) {
                FlattenOps.consumedPaths(b, fn.parameters().get(0), ps);
            }
            return ps;
        }
    }

    /** See {@link AssociationJoins#isToManyAssocHead} (relocated). */
    private boolean isToManyAssocHead(ClassSource cs, String head) { return assocMaterial.isToManyAssocHead(cs, head); }

    /** See {@link AssociationJoins#isAssocOrNavHead} (relocated). */
    boolean isAssocOrNavHead(ClassSource cs, String head) { return assocMaterial.isAssocOrNavHead(cs, head); }

    /** The nested scope's registries PLUS the target pipeline widened with
     * the nested association joins (their prefixed columns must ride the
     * exists relation for assocLeaf reads — R2 arm 2). */
    record NestedScope(Substitution.Registries regs, TypedSpec pipeline,
                       Type.RelationType row) {
    }

    private NestedScope nestedScope(ClassSource t, List<TypedSpec> ops,
            String head, Context context, TypedSpec targetPipe) {
        return nestedScope(t, ops, List.of(head), context, targetPipe);
    }

    private NestedScope nestedScope(ClassSource t,
            List<TypedSpec> ops, List<String> pathKey, Context context,
            TypedSpec targetPipe) {
        Substitution.Registries none = Substitution.Registries.NONE;
        List<TypedLambda> inner = InnerDemand.lambdas(ops, pathKey);
        Type.RelationType row =
                Type.requireRelationSchema(targetPipe.info().type());
        if (inner.isEmpty()) {
            return new NestedScope(none, targetPipe, row);
        }
        Set<List<String>> innerPaths = new LinkedHashSet<>();
        Set<List<String>> innerFullPaths = new LinkedHashSet<>();
        List<TypedSpec> innerOps = new ArrayList<>();
        for (TypedLambda lam : inner) {
            if (lam.parameters().isEmpty()) {
                continue;
            }
            Set<String> heads = new LinkedHashSet<>();
            InnerDemand.collectParamPathHeads(lam, lam.parameters().get(0), heads);
            heads.forEach(h -> innerPaths.add(List.of(h)));
            // FULL paths feed depth-2+ leaf/nav demand (heads-only lost
            // the tails — multi-hop exists family, #70/#78)
            for (TypedSpec b : lam.body()) {
                FlattenOps.consumedPaths(b, lam.parameters().get(0), innerFullPaths);
            }
            innerOps.add(new TypedFilter(targetPipe, lam, targetPipe.info(), TypedFilter.Stamp.NONE /* target predicate */));
        }
        if (innerPaths.isEmpty()) {
            return new NestedScope(none, targetPipe, row);
        }
        return scopeMaterials(t, innerPaths, innerFullPaths, innerOps,
                context, targetPipe, pathKey);
    }

    /** A flatten splice's below-op scope: the factory-widened pipeline
     * and the substitution rewriter over it — ONE construction for all
     * three flatten splices (nav-slot, assoc-route, re-root; slice 3 of
     * docs/NESTED_SCOPE_REGISTRIES.md — the latter two ran with
     * {@code Map.of()} registries). */
    private record BelowScope(TypedSpec pipeline,
            java.util.function.Function<TypedLambda, TypedLambda> sub) {
    }

    private BelowScope belowScope(ClassSource src, List<TypedSpec> ops,
            Context context, Pipelines.Materialized rows) {
        return belowScope(src, ops, context, rows, Map.of());
    }

    private BelowScope belowScope(ClassSource src, List<TypedSpec> ops,
            Context context, Pipelines.Materialized rows,
            Map<String, AssociationJoins.AssocJoin> preJoins) {
        FlattenOps.BelowSplit bsp = FlattenOps.splitBelowOps(ops, src);
        requireOneDateOfItsTables(src, bsp.spliceFull());
        // FULL paths (not heads): an exists/leaf over a multi-hop path
        // inside a below-op ($r.lr.a->exists(...)) registers its chain
        // exactly as the root scope would (depth leg, 2026-09-02)
        NestedScope bs = scopeMaterials(src, bsp.spliceFull(), bsp.spliceFull(),
                ops, context, rows.pipeline(), List.of(), preJoins);
        temporal = temporal.settling(rows.pipeline(), bs.pipeline());
        Pipelines.Materialized bm = new Pipelines.Materialized(
                bs.pipeline(), rows.slotPrefixes(), rows.stripped());
        String bv = CorrelatedSubselects.freshRowVar(src, ops,
                src.pipeline(), List.of(), List.of(), Map.of(),
                () -> freshVarCounter++);
        // run-time type tests in the below-ops ($n->instanceOf(Sub) over
        // a flattened to-many hop's elements — the plan-node hierarchy)
        // dispatch through the hop's OWN subtype columns on the composed
        // row (other hops' witnesses ride the same row under their own
        // prefixes)
        Map<String, Substitution.AssocSub> belowAssocs =
                new LinkedHashMap<>(bs.regs().assocs());
        // (no sources registry: only the row's OWN subtype columns
        // register — a cast target the mapping never binds stays for the
        // substitution's loud wall, never a build of an unmapped class)
        for (TypedSpec op : ops) {
            CorrelatedSubselects.registerSubTypeSubs(src, op, null,
                    belowAssocs, src.composedPrefix());
        }
        return new BelowScope(bs.pipeline(),
                fn -> substitution(src, bm, belowAssocs, Set.of(),
                        bs.regs().existsSubs(), Map.of(), Map.of(), true,
                        bv, fn).rewriteLambda(fn));
    }

    /** THE registry factory (docs/NESTED_SCOPE_REGISTRIES.md): materials
     * for ANY scope consuming {@code paths} against {@code t} over
     * {@code targetPipe} — exists + assoc/chain registration, and the
     * pipeline WIDENED with the nested joins (R2 arm 2: the ordering the
     * reverted hand-rolled attempts got wrong). */
    private NestedScope scopeMaterials(ClassSource t,
            Set<List<String>> innerPaths, Set<List<String>> innerFullPaths,
            List<TypedSpec> innerOps, Context context, TypedSpec targetPipe,
            List<String> pathKey) {
        return scopeMaterials(t, innerPaths, innerFullPaths, innerOps, context,
                targetPipe, pathKey, Map.of());
    }

    private NestedScope scopeMaterials(ClassSource t,
            Set<List<String>> innerPaths, Set<List<String>> innerFullPaths,
            List<TypedSpec> innerOps, Context context, TypedSpec targetPipe,
            List<String> pathKey,
            Map<String, AssociationJoins.AssocJoin> preJoins) {
        Substitution.Registries none = Substitution.Registries.NONE;
        Type.RelationType row =
                Type.requireRelationSchema(targetPipe.info().type());
        // DATED-HOP cursor: nested registrations run under the hop's
        // own frame (root = hop date, specs re-keyed locally)
        TemporalFrame outerT = temporal;
        if (!pathKey.isEmpty()) {
            temporal = temporal.nestedFrame(t.classFqn(), String.join(".", pathKey));
        }
        try {
        // nested EXISTS materials (emptiness consumption)
        Map<String, Substitution.ExistsSub> nested =
                registerExistsSubs(t, innerPaths, Set.of(), innerOps, context, Map.of());
        // nested ASSOC materials (leaf reads) + deep chain keys — built
        // with the correlated-scope machinery (guardrail extraction)
        CorrelatedSubselects.NestedMaterials nm = corrSubs
                .nestedAssocMaterials(temporal, context, t, targetPipe,
                        innerPaths, innerFullPaths,
                        (cls, prop) -> !ctx.findAssociationOf(cls, prop)
                                .isEmpty(), preJoins);
        Map<String, Substitution.AssocSub> nestedAssocs = nm.assocs();
        TypedSpec pipe = nm.pipe();
        // DOTTED emptiness ($x.a.b->exists(...)) inside the nested scope:
        // the same demand-driven registration the root scope runs — a
        // scope is a scope, its predicates navigate the same depth
        Map<String, Substitution.ExistsSub> dotted = new LinkedHashMap<>(nested);
        dottedExists.register(temporal, t, innerOps,
                DottedExists.EmptinessPaths.of(innerOps, List.of()), context,
                nestedAssocs, dotted, this::nestedScope);
        nested = dotted;
        if (nested.isEmpty() && nestedAssocs.isEmpty()) {
            // callees still ride (objectReferenceIn in a nested predicate)
            return new NestedScope(new Substitution.Registries(Map.of(),
                    Set.of(), Map.of(), Map.of(), Map.of(), callees.isNotEmpty(),
                    callees.equalities(), List.of(), callees.in(), callees.bool("and"),
                    callees.bool("or"), callees.fail()), targetPipe, row);
        }
        return new NestedScope(
                new Substitution.Registries(nestedAssocs, Set.of(), nested,
                        Map.of(), Map.of(), callees.isNotEmpty(), callees.equalities(),
                        List.of(), callees.in()),
                pipe, Type.requireRelationSchema(pipe.info().type()));
        } finally {
            temporal = outerT;
        }
    }

    /** Context-less scopes (hop/nested registries): whole-source cast
     * heads stay at their loud wall there. */
    private Substitution substitution(ClassSource cs, Pipelines.Materialized m,
                                      Map<String, Substitution.AssocSub> assocs,
                                      Set<String> assocEnds,
                                      Map<String, Substitution.ExistsSub> existsSubs,
                                      Map<TypedSpec, Substitution.AggRead> aggReads,
                                      Map<TypedSpec, Substitution.InQueryRead> inQueryReads,
                                      boolean filterPosition,
                                      String freshRowVar, TypedLambda userLambda) {
        return substitution(cs, m, assocs, assocEnds, existsSubs, aggReads,
                inQueryReads, filterPosition, freshRowVar, userLambda,
                Context.NONE);
    }

    private Substitution substitution(ClassSource cs, Pipelines.Materialized m,
                                      Map<String, Substitution.AssocSub> assocs,
                                      Set<String> assocEnds,
                                      Map<String, Substitution.ExistsSub> existsSubs,
                                      Map<TypedSpec, Substitution.AggRead> aggReads,
                                      Map<TypedSpec, Substitution.InQueryRead> inQueryReads,
                                      boolean filterPosition,
                                      String freshRowVar, TypedLambda userLambda,
                                      Context context) {
        assocs = context.isNone() ? assocs
                : CastNav.withWholeSourceCasts(sources, cs, assocs);
        return new Substitution(new Substitution.Target(
                new Substitution.RowScope(userLambda.parameters().get(0),
                        freshRowVar, cs.classFqn(), cs.mappingFqn(),
                        cs.rowVar(), cs.bindings(),
                        Type.requireRelationSchema(m.pipeline().info().type()),
                        m.stripped(), m.slotPrefixes(),
                        temporal.milestoneColumnsOf(cs.pipeline(),
                                cs.classFqn()), cs.castGate()),
                new Substitution.Registries(assocs, assocEnds, existsSubs,
                        aggReads, inQueryReads, callees.isNotEmpty(), callees.equalities(),
                        RelationalRootForm.primaryKeyColumns(cs.classFqn(),
                                m.pipeline(), cs.mappingFqn(), ctx, sources),
                        callees.in(), callees.bool("and"), callees.bool("or"),
                        callees.fail(), ctx::isSubtype),
                new Substitution.TemporalView(temporal.root().legacyDates(),
                        temporal.headTemporalDates(), temporal.root(),
                        temporal.forEachDateColumn()),
                filterPosition, false));
    }


    /** ONE from()-scope entry: re-scoped Context + JSON source frames
     * (XStore §1) seeded into ClassSources' unmapped-class route. */
    private Context fromContext(TypedFrom fr, Context outer) {
        return JsonSourceFrame.fromContext(fr, outer, letBindings);
    }

    /** Rung 12: whether {@code root} (the plain extent at the root of the
     * chain {@code frame}) is bound, in the chain's own context, by a PLAIN
     * pipeline ({@link ClassSources#plainPipeline}) — the shape whose planned
     * root rows can stand for the whole mapped extent. */
    public boolean plainClassPipeline(TypedFrom frame,
            com.legend.compiler.spec.typed.TypedGetAll root) {
        Context c = fromContext(frame, Context.NONE);
        ClassSource cs = sources.get(dispatch(c, root.classFqn()), root.classFqn(), c);
        return ClassSources.plainPipeline(cs.pipeline());
    }

    /** The properties of {@code classFqn} that a query over {@code mappingFqn} on {@code runtimeFqn} can read: it is
     *  refused every other, as unmapped or by the reason its transform is not supported. */
    public List<String> mappedProperties(String mappingFqn, String runtimeFqn, String classFqn) {
        Context c = new Context(mappingFqn, runtimeFqn);
        ClassSource cs = sources.get(dispatch(c, classFqn), classFqn, c);
        // the bindings hold the resolver's own beside the class's: a row's key, a subtype's columns
        return cs.bindings().entrySet().stream()
                .filter(b -> ctx.findProperty(classFqn, b.getKey()).isPresent()
                        && (Pipelines.unwrapToOne(b.getValue()) instanceof com.legend.compiler.spec.typed.TypedNewInstance
                                || com.legend.compiler.spec.typed.TypedRefusal.in(List.of(b.getValue())).isEmpty()
                                || readByAQuery(classFqn, b.getKey(), c)))
                .map(Map.Entry::getKey).toList();
    }

    /** Whether a query reads {@code property} of {@code classFqn}, whose set's composition refuses it: one that answers
     *  values asks its line of the source ({@link SourceQueries}). */
    private boolean readByAQuery(String classFqn, String property, Context c) {
        var many = com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_MANY;
        TypedGetAll all = new TypedGetAll(classFqn, List.of(),
                com.legend.compiler.element.Temporal.strategyOf(ctx, classFqn) != null, false,
                new ExprType(new Type.ClassType(classFqn), many), null);
        ExprType values = new ExprType(ctx.findProperty(classFqn, property).orElseThrow().type(), many);
        try {
            nested().resolve(List.of(new TypedPropertyAccess(all, property, values)), c.runtimeFqn(),
                    c.explicitMapping());
            return true;
        } catch (NotImplementedException | MappingResolutionException refused) {
            return false;
        }
    }

    private String dispatch(Context context, String classFqn) {
        // D1 (METAMODEL_STORE_HANDOFF.md §2): a metaclass whose store is
        // INTRINSIC (registry-tracked, or bound in the SYSTEM metamodel
        // mapping) dispatches to the system mapping whenever the
        // context's own mapping does not bind it — under an explicit
        // user mapping exactly as with no context at all (the corpus
        // runs every test under the test's mapping; the metamodel's
        // rows are the same store either way)
        if (elements().intrinsicClass(classFqn)
                && (context.explicitMapping() == null
                        || !sources.binds(context.explicitMapping(), classFqn))) {
            return com.legend.builtin.SystemMetamodel.MAPPING_FQN;
        }
        return sources.dispatch(context, classFqn);
    }

}
