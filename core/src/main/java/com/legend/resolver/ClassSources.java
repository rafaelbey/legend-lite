package com.legend.resolver;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.Temporal;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.CompiledFunction;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.spec.typed.TypedAccessPointRead;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedCBoolean;
import com.legend.compiler.spec.typed.TypedCDate;
import com.legend.compiler.spec.typed.TypedCDecimal;
import com.legend.compiler.spec.typed.TypedCFloat;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedDrop;
import com.legend.compiler.spec.typed.TypedEnumValue;
import com.legend.compiler.spec.typed.TypedExtend;
import com.legend.compiler.spec.typed.TypedExtendWindow;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedJoinSlot;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedNewInstanceCast;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedRefusal;
import com.legend.compiler.spec.typed.TypedRename;
import com.legend.compiler.spec.typed.TypedSelect;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSort;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.CatalogFeature;
import com.legend.error.MappingResolutionException;
import com.legend.error.NotImplementedException;
import com.legend.model.MappingDefinition;
import com.legend.model.MappingInclude;
import com.legend.model.Withheld;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
/**
 * Loads and memoizes {@link ClassSource}s: (mapping, class) &rarr; compiled
 * mapping body &rarr; split at the {@code map(row|^Class(...))} terminal.
 *
 * <p>Dispatch is by class within the active mapping (its own bindings, then
 * included mappings transitively). Multi-set-ID classes are loud until H5.
 * The body compiles through the shared {@link SpecCompiler} (every
 * synthesized body type-checks &mdash; the H1 census invariant), so a
 * terminal that is not a single-statement {@code map} over a
 * {@code ^Class(...)} lambda is a resolver-vs-normalizer CONTRACT violation
 * ({@code IllegalStateException}), not a user error.
 *
 * <p>A source is built of no other, but for a set whose rows are a query of
 * classes ({@code ~func}): one that comes round to a source being built is
 * refused by the way round.
 */
public final class ClassSources {

    private final SourceLinks links;
    /** The model, and the {@link #links} beside its own associations. */
    private final ModelContext ctx;
    private final SpecCompiler specs;
    private final Map<Asked, ClassSource> memo = new LinkedHashMap<>();
    /** What is being built, in order, the resolutions this one is nested in among it. */
    private final LinkedHashSet<Asked> resolving;

    /** What a source is asked for by. The context is part of it: a model-to-model set, a JSON connection and a
     *  constructed tree give the same class of the same mapping other rows in another context. */
    record Asked(String mappingFqn, String classFqn, @com.legend.base.Nullable String setId,
            StoreResolver.Context context) {
    }

    /** The model context (H5 set-ID hint lookups ride it). */
    ModelContext ctx() {
        return ctx;
    }

    SourceLinks links() {
        return links;
    }

    LinkedHashSet<Asked> resolving() {
        return resolving;
    }

    /** tree id -> (store table -> rows): the resolver's constructed
     * instances, read as inline rows under their tree's scope. */
    private java.util.function.Function<String, Map<String, List<List<String>>>>
            constructedRows = id -> Map.of();

    /** tree id -> the cells of its rows that are plan parameters, bound when the plan runs. */
    private java.util.function.Function<String, List<com.legend.plan.LazyRows.Parameter>>
            constructedParameters = id -> List.of();

    /** The model's and the mappings' code stamped as outside any store query as it is brought into a statement (its
     *  resolver's: {@link StampedCode}). */
    private final StampedCode outside;

    /** Says what answers each data product's access point the mappings' and the classes' code reads (its resolver's). */
    private final com.legend.compiler.spec.AccessPointReads.@com.legend.base.Nullable Served served;

    /** The classes this resolution made through a model-to-model mapping (the stamp's: a qualified property a graph
     *  fetch reads off such a class is the audience's own Java's, as its transforms are). */
    private final java.util.Set<String> composedClasses = new java.util.HashSet<>();
    /** The subclasses whose properties a source built here binds on a superclass's own rows, where nothing says which
     *  rows are the subclass's objects. */
    private final java.util.Set<String> castOnParentRows = new java.util.HashSet<>();

    void setConstructedRows(
            java.util.function.Function<String, Map<String, List<List<String>>>> rows,
            java.util.function.Function<String, List<com.legend.plan.LazyRows.Parameter>> parameters) {
        this.constructedRows = rows;
        this.constructedParameters = parameters;
    }

    /**
     * A class source UNDER A CONSTRUCTED SCOPE: the system store's table
     * leaves become inline relations of the tree's rows, typed with the
     * leaf's own row type (user ruling 2026-09-02: a query carries its own
     * constants; the system database is read-only after the graph's rows).
     * A table the tree has no rows for keeps its scan (a real element
     * inside a constructed tree reads the graph).
     */
    private ClassSource scoped(ClassSource built, String scope, StoreResolver.Context context) {
        Map<String, List<List<String>>> rows = constructedRows.apply(scope);
        ClassSource copy = new ClassSource(built.mappingFqn(), built.classFqn(), built.setId(),
                rows.isEmpty() ? built.pipeline()
                        : inlineStoreLeaves(built.pipeline(), rows, constructedParameters.apply(scope)),
                built.rowVar(), built.bindings(), built.rowType(), built.over(),
                built.composedPrefix(), built.castGate(), built.merged(), context);
        // a stack's leaf registry follows its scoped copy
        stacks.alias(built, copy);
        return copy;
    }

    private static TypedSpec inlineStoreLeaves(TypedSpec n,
            Map<String, List<List<String>>> rows, List<com.legend.plan.LazyRows.Parameter> parameters) {
        if (n instanceof com.legend.compiler.spec.typed.TypedTableReference tr
                && com.legend.builtin.SystemMetamodel.STORE_FQN.equals(tr.store())) {
            String table = tr.table().substring(tr.table().lastIndexOf('.') + 1);
            List<List<String>> mine = rows.get(table);
            if (mine != null) {
                List<List<String>> cells = new ArrayList<>(mine.size());
                for (List<String> row : mine) {
                    List<String> r = new ArrayList<>(row.size());
                    for (String c : row) {
                        // the literal node copies rows null-rejecting: an
                        // absent fact is an empty cell, which a literal
                        // cell reads as NULL (Scalars.tdsCell; it was
                        // legend-engine's TDSNull text until 2026-11-15, D1.3)
                        r.add(c == null ? "" : c);
                    }
                    cells.add(r);
                }
                List<com.legend.compiler.spec.typed.TypedTds.Parameter> mineParameters = new ArrayList<>();
                for (com.legend.plan.LazyRows.Parameter p : parameters) {
                    if (p.table().equals(table)) {
                        mineParameters.add(new com.legend.compiler.spec.typed.TypedTds.Parameter(p.row(), p.column(),
                                p.name()));
                    }
                }
                return new com.legend.compiler.spec.typed.TypedTds(cells, tr.info(), mineParameters);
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
            TypedSpec nk = inlineStoreLeaves(k, rows, parameters);
            changed |= nk != k;
            out.add(nk);
        }
        return changed ? n.withChildren(out) : n;
    }

    /** The stack builder (legacy routes as composition): an Operation
     * binding's source from its arms. */
    private final StackBuilder stacks;

    /** {@code outside}: the code stamped as outside any store query as it is brought into a statement (its resolver's,
     *  the planner's decision from the statement's shape, {@code planner.Placement}: {@code StampedCode.NONE} where the
     *  door's programs run whole in the store or the road plans no program's own code). {@code served}: its
     *  resolver's, too. */
    public ClassSources(ModelContext ctx, SpecCompiler specs, StampedCode outside,
            com.legend.compiler.spec.AccessPointReads.@com.legend.base.Nullable Served served) {
        this(new SourceLinks(Objects.requireNonNull(ctx, "ctx")), new LinkedHashSet<>(), specs, outside, served);
    }

    /** The sources of a resolution that shares {@code links} with the one it is nested in. */
    ClassSources(SourceLinks links, LinkedHashSet<Asked> resolving, SpecCompiler specs, StampedCode outside,
            com.legend.compiler.spec.AccessPointReads.@com.legend.base.Nullable Served served) {
        this.links = links;
        this.resolving = resolving;
        this.ctx = links.model();
        this.specs = Objects.requireNonNull(specs, "specs");
        this.outside = Objects.requireNonNull(outside, "outside");
        this.served = served;
        this.stacks = new StackBuilder(ctx, this);
    }

    /** The leaf arms of a stack source (null for a non-stack source). */
    @com.legend.base.Nullable List<ClassSource> stackLeaves(ClassSource cs) {
        return stacks.leavesOf(cs);
    }

    /** A query's own filter on a class a model-to-model mapping makes, placed where the statement runs it. */
    TypedLambda placed(TypedLambda predicate) {
        return outside.filters() ? (TypedLambda) outsideStore(predicate) : predicate;
    }

    /** Whether this resolution made {@code classFqn} through a model-to-model mapping. */
    boolean madeByModelToModel(String classFqn) {
        return composedClasses.contains(classFqn);
    }

    /** The compiled body of a SYNTHESIZED function (unique FQN — derived
     * property bodies for graph-leaf inlining, task #78). Where this resolution stamps a model-to-model mapping's
     * transforms and has made a class through one, the body is stamped too: a graph fetch over such a mapping reads
     * its tree's qualified properties off the objects the mapping made, in the audience's own Java. */
    CompiledFunction compileSynthFn(String fqn) {
        CompiledFunction cf = compiled(fqn);
        return rowsAsTheirTables(outside.transforms() && !composedClasses.isEmpty() ? stamped(cf) : cf);
    }

    /** The compiled body of a class constraint's function, for a checked graph fetch: stamped where this resolution
     *  stamps constraints. */
    CompiledFunction compileConstraintFn(String fqn) {
        CompiledFunction cf = compiled(fqn);
        return rowsAsTheirTables(outside.constraints() ? stamped(cf) : cf);
    }

    private CompiledFunction compiled(String fqn) {
        List<TypedFunction> fns = ctx.findFunction(fqn);
        if (fns.size() != 1) {
            throw new IllegalStateException("resolver bug: synthesized"
                    + " function '" + fqn + "' has " + fns.size()
                    + " overloads; synthesized FQNs are unique");
        }
        return broughtIn(fns.get(0), false);
    }

    /** {@code fn}, a mapping's or a class's, compiled and brought into the statement: each data product's access point
     *  it reads as it is answered, and each call that picks the one value of a table answered by the table, as the
     *  statement's own are, before anything reads its shape. {@code dated}: it gives the rows of a class with dates. */
    private CompiledFunction broughtIn(TypedFunction fn, boolean dated) {
        CompiledFunction cf = specs.compile(fn);
        return new CompiledFunction(cf.signature(), cf.body().stream()
                .map(n -> served == null ? n : accessPointsInlined(n, dated))
                .map(com.legend.compiler.spec.UserCallInliner::tablesPicked)
                .map(n -> com.legend.compiler.spec.UserCallInliner.literalFormsUnrolled(n, ctx)).toList());
    }

    private static CompiledFunction rowsAsTheirTables(CompiledFunction cf) {
        return new CompiledFunction(cf.signature(), cf.body().stream()
                .map(com.legend.compiler.spec.UserCallInliner::rowsAsTheirTables).toList());
    }

    private boolean dated(String classFqn) {
        return com.legend.compiler.element.Temporal.strategyOf(ctx, classFqn) != null;
    }

    private TypedSpec accessPointsInlined(TypedSpec n, boolean dated) {
        return n instanceof TypedAccessPointRead ? inlined(n, dated) : n.mapChildren(child -> accessPointsInlined(child, dated));
    }

    /** {@code n}, a call to a function or an access point's read, inlined as the statement's own are. */
    private TypedSpec inlined(TypedSpec n) {
        return inlined(n, false);
    }

    private TypedSpec inlined(TypedSpec n, boolean dated) {
        return (served == null ? new com.legend.compiler.spec.UserCallInliner(specs)
                : new com.legend.compiler.spec.UserCallInliner(specs, null, (read, any) -> served.served(read, dated)))
                .inlineBody(new ArrayList<>(List.of(n))).get(0);
    }

    private CompiledFunction stamped(CompiledFunction cf) {
        return new CompiledFunction(cf.signature(), cf.body().stream().map(this::outsideStore).toList());
    }

    /** {@code n} with every native call in it stamped as outside any store query, the code of each function it calls
     *  included: a call to a function is expanded here (the planner's own inliner), so that the calls of its body are
     *  stamped with it and no later expansion brings them in unstamped. */
    private TypedSpec outsideStore(TypedSpec n) {
        if (n instanceof TypedUserCall uc && uc.callee().body().isPresent()) {
            return com.legend.compiler.spec.edition.OutsideAStoreQuery.all(inlined(n), specs.ctx());
        }
        return com.legend.compiler.spec.edition.OutsideAStoreQuery.node(n.mapChildren(this::outsideStore), specs.ctx());
    }


    /**
     * The memoized extraction for {@code classFqn} under {@code mappingFqn}, read in {@code context}: the
     * {@link ClassSource#context()} of the source a target is fetched for, the query's own at a root. It names the
     * mapping a MODEL-TO-MODEL set reads its source class in ({@link #sourceMapping}) and the JSON connections;
     * {@code Context.NONE} restricts resolution to this mapping (+ includes).
     */
    ClassSource get(String mappingFqn, String classFqn, StoreResolver.Context context) {
        return get(mappingFqn, classFqn, null, context);
    }

    /** {@code setId} non-null = H5 SET-ID DISPATCH: the source of the set of that id under {@code mappingFqn}; the
     * class's root where no mapping there writes such a set, as where it is null. */
    ClassSource get(String mappingFqn, String classFqn,
            @com.legend.base.Nullable String setId, StoreResolver.Context asIs) {
        StoreResolver.Context context = asIs.ofSources();
        Asked asked = new Asked(mappingFqn, classFqn, setId, context);
        ClassSource cached = memo.get(asked);
        if (cached != null) {
            return cached;
        }
        if (setId != null && JsonSourceFrame.mappingOf(setId) != null) {
            ClassSource read = document(classFqn, setId, context);
            memo.put(asked, read);
            return read;
        }
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElseThrow(() ->
                new MappingResolutionException(
                        "unknown mapping '" + mappingFqn + "'", mappingFqn));
        String subclass = setId == null ? null : subclassOfSet(mapping, classFqn, setId);
        if (subclass != null) {
            ClassSource read = asItsSuperclass(get(mappingFqn, subclass, setId, context), classFqn);
            memo.put(asked, read);
            return read;
        }
        MappingDefinition.ClassBinding set = findSet(mapping, classFqn, setId);
        // one source a set, asked for by its id or as its class's root
        Asked own = new Asked(mappingFqn, classFqn, set == null ? null : setIdOf(set), context);
        ClassSource source = memo.get(own);
        if (source == null) {
            source = built(own, mapping, set);
        }
        memo.put(asked, source);
        return source;
    }

    /** The rows of a JSON document that {@code setId} names: its records, or the objects they hold. */
    private ClassSource document(String classFqn, String setId, StoreResolver.Context context) {
        String mapping = Objects.requireNonNull(JsonSourceFrame.mappingOf(setId));
        JsonSourceFrame.Holder holder = JsonSourceFrame.Holder.of(setId);
        if (holder != null && JsonSourceFrame.isRows(holder)) {
            ClassSource table = get(mapping, holder.classFqn(), JsonSourceFrame.setOf(setId), context);
            String property = holder.step().property();
            TypedSpec held = Objects.requireNonNull(
                    documentIn(table.bindings().get(property), table.rowVar(), table.pipeline()));
            MappingDefinition.ClassBinding set = Objects.requireNonNull(
                    findSet(ctx.findMapping(mapping).orElseThrow(), holder.classFqn(), table.setId()));
            return JsonSourceFrame.ofColumn(ctx, table, property, new Type.ClassType(classFqn), held, foundBy(table,
                    ownKey(set, table.pipeline(), table.rowType()), held));
        }
        return holder == null
                ? JsonSourceFrame.frame(ctx, mapping, classFqn, Objects.requireNonNull(jsonConnection(classFqn, context)),
                        context)
                : JsonSourceFrame.held(ctx, get(mapping, holder.classFqn(), holder.setId(), context), holder.step());
    }

    /** The JSON that {@code line}, of a row {@code rowVar} of {@code rows}, reads an object's properties of, where it
     *  is a column of the row itself; null for any other line. */
    private static @com.legend.base.Nullable TypedSpec documentIn(@com.legend.base.Nullable TypedSpec line, String rowVar,
            TypedSpec rows) {
        TypedSpec document = line != null && Pipelines.unwrapToOne(line) instanceof TypedNewInstance held
                ? DocumentInstance.document(held) : null;
        return document == null || Pipelines.referencesAliasOn(document, rowVar, Pipelines.slotAliases(rows)) ? null
                : document;
    }

    /** The names of the columns that tell the rows of {@code set} apart: those its mapping declares, else its table's. */
    private List<String> identityOf(MappingDefinition.ClassBinding set, String classFqn, TypedSpec rows,
            String mappingFqn) {
        return set.primaryKeyColumns().isEmpty()
                ? RelationalRootForm.primaryKeyColumns(classFqn, rows, mappingFqn, ctx, this) : set.primaryKeyColumns();
    }

    /** The columns of {@code row}, the type of {@code rows}, those of {@code set}, that a document they hold is found
     *  by: the key the set declares, else the key the rows start with, {@link #followed} through what makes them; none
     *  where they have none. The key is the set's own rows': another set of the class tells its own apart, never
     *  these, and a column that only has a key's name is no key. */
    private List<Type.Column> ownKey(MappingDefinition.ClassBinding set, TypedSpec rows, Type.RelationType row) {
        return keyOf(row, set.primaryKeyColumns().isEmpty() ? followed(rows) : set.primaryKeyColumns());
    }

    /** The names under which {@code rows} still have the key they start with, a table's primary key or a document's
     *  own: each key column is followed through a rename and through a projection that passes it on as it is. None
     *  where a step cuts a key column out, gives its name to another column, or makes the rows any other way, as a
     *  join or a concatenation does, which repeats a key. */
    private List<String> followed(TypedSpec rows) {
        if (rows.children().isEmpty() || !JsonSourceFrame.keys(rows).isEmpty()) {
            return RelationalRootForm.ofItsRows(rows, ctx);
        }
        Supplier<List<String>> key = () -> followed(rows.children().get(0));
        return switch (rows) {
            case TypedSelect step -> under(key.get(), k -> step.columns().stream().filter(c -> names(c, k)).findFirst());
            case TypedDistinct step -> under(key.get(), k -> step.columns().stream().filter(c -> names(c, k))
                    .findFirst());
            case TypedGroupBy step -> under(key.get(), k -> step.keys().stream().filter(g -> g.fn().isEmpty()
                    && names(g.column(), k)).map(TypedGroupBy.GroupKey::column).findFirst());
            case TypedRename step -> under(key.get(), k -> Optional.of(step.renames().stream()
                    .filter(r -> names(r.from(), k)).map(TypedRename.ColRename::to).findFirst().orElse(k)));
            case TypedProject step -> under(key.get(), k -> step.columns().stream().filter(c -> Pipelines.unwrapToOne(
                    c.fn().body().get(0)) instanceof TypedPropertyAccess read && read.source() instanceof TypedVariable row
                    && row.name().equals(c.fn().parameters().get(0)) && names(read.property(), k))
                    .map(TypedFuncCol::name).findFirst());
            case TypedExtend step -> beside(key.get(), step.columns().stream().map(TypedFuncCol::name));
            case TypedExtendWindow step -> beside(key.get(), Stream.concat(step.columns().stream().map(TypedFuncCol::name),
                    step.aggs().stream().map(TypedAggCol::name)));
            // the rows as they were, some of them or in another order
            default -> rows instanceof TypedNavigate || rows instanceof TypedJoinSlot || rows instanceof TypedFilter
                    || rows instanceof TypedSort || rows instanceof TypedLimit || rows instanceof TypedSlice
                    || rows instanceof TypedDrop ? key.get() : List.of();
        };
    }

    /** {@code key} beside the columns {@code added}: none where one of them takes a key column's name. */
    private static List<String> beside(List<String> key, Stream<String> added) {
        return added.noneMatch(c -> key.stream().anyMatch(k -> names(c, k))) ? key : List.of();
    }

    /** {@code key}, each of its columns under the name that {@code now} gives for it; none where one has none. */
    private static List<String> under(List<String> key, Function<String, Optional<String>> now) {
        List<String> out = new ArrayList<>();
        for (String k : key) {
            Optional<String> name = now.apply(k);
            if (name.isEmpty()) {
                return List.of();
            }
            out.add(name.get());
        }
        return out;
    }

    private static boolean names(String column, String key) {
        return column.equals(key) || RelationalRootForm.stripQ(column).equals(key);
    }

    /** The columns of {@code row} that {@code identity} names; none where one of them is no column of it. */
    private static List<Type.Column> keyOf(Type.RelationType row, List<String> identity) {
        List<Type.Column> key = new ArrayList<>();
        for (String name : identity) {
            row.columns().stream().filter(c -> c.name().equals(name) || RelationalRootForm.stripQ(c.name()).equals(name))
                    .findFirst().ifPresent(key::add);
        }
        return key.size() == identity.size() ? key : List.of();
    }

    /** The subclass of {@code classFqn} whose set {@code setId} names, where it names none of the class's own: a
     *  property's line may name one, {@code owner[e]} with {@code owner} a Person and {@code e} an Employee's set. */
    private @com.legend.base.Nullable String subclassOfSet(MappingDefinition mapping, String classFqn, String setId) {
        if (writesSet(mapping, classFqn, setId)) {
            return null;
        }
        return ctx.subtree(classFqn).stream().filter(sub -> writesSet(mapping, sub, setId)).findFirst().orElse(null);
    }

    private boolean writesSet(MappingDefinition mapping, String classFqn, String setId) {
        return findBinding(mapping, classFqn, setId, new LinkedHashSet<>()) != null
                || withheld(mapping, classFqn, setId, new LinkedHashSet<>()).isPresent();
    }

    /** {@code set}, a set of a subclass of {@code classFqn}, read as {@code classFqn}'s: its rows, their properties by
     *  their own names, and by the names a cast to the subclass, or to a class between the two, reads them. */
    private ClassSource asItsSuperclass(ClassSource set, String classFqn) {
        Map<String, TypedSpec> bindings = new LinkedHashMap<>(set.bindings());
        java.util.Set<String> below = ctx.subtree(classFqn);
        for (String cast : below) {
            if (cast.equals(set.classFqn()) || ctx.subtree(cast).contains(set.classFqn())) {
                set.bindings().forEach((property, read) -> {
                    if (!com.legend.model.ClassMapping.isSubTypeColumn(property)) {
                        bindings.putIfAbsent(com.legend.model.ClassMapping.subTypeColumn(cast, property), read);
                    }
                });
            }
        }
        ClassSource read = new ClassSource(set.mappingFqn(), classFqn, set.setId(), set.pipeline(), set.rowVar(), bindings,
                set.rowType(), set.over(), set.composedPrefix(), set.castGate(), set.merged(), set.context());
        stacks.alias(set, read);
        return read;
    }

    private ClassSource built(Asked key, MappingDefinition mapping,
            MappingDefinition.@com.legend.base.Nullable ClassBinding set) {
        if (!resolving.add(key)) {
            List<String> round = new java.util.ArrayList<>(resolving.stream().dropWhile(r -> !r.equals(key))
                    .map(Asked::classFqn).toList());
            round.add(key.classFqn());
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MAPPING, "the class "
                    + key.classFqn() + " reads itself in the mapping " + key.mappingFqn() + " (" + String.join(" -> ", round)
                    + "): a class's rows cannot be computed from its own", key.mappingFqn());
        }
        try {
            ClassSource built = inScope(mapping, key.classFqn(), set, key.context(), null);
            memo.put(key, built);
            return built;
        } finally {
            resolving.remove(key);
        }
    }

    /** {@link #build}, and the rows of the constructed tree {@code context} is in put in place of its tables. The
     *  sources it is built from are read outside the tree: their tables name what the set is. */
    private ClassSource inScope(MappingDefinition mapping, String classFqn,
            MappingDefinition.@com.legend.base.Nullable ClassBinding set, StoreResolver.Context context,
            @com.legend.base.Nullable ClassSource value) {
        String scope = context.constructedScope();
        ClassSource built = build(mapping, classFqn, set, context.withConstructedScope(null), value);
        return scope == null ? built : scoped(built, scope, context);
    }

    /** The set of {@code setId}, or the class's root where it is null and where no mapping writes such a set; null
     *  where the class has no binding. A set written and not realized is refused: its rows are not the root's. */
    private MappingDefinition.@com.legend.base.Nullable ClassBinding findSet(MappingDefinition mapping, String classFqn,
            @com.legend.base.Nullable String setId) {
        MappingDefinition.ClassBinding set = findBinding(mapping, classFqn, setId, new LinkedHashSet<>());
        if (set != null || setId == null) {
            return set;
        }
        MappingDefinition.ClassBinding root = findBinding(mapping, classFqn, new LinkedHashSet<>());
        // a root that is a union of mixed kinds has no binding: its class finds it; its members have theirs
        String mappingFqn = mapping.qualifiedName();
        List<String> mixed = root == null ? ctx.mixedUnionMembers(mappingFqn, classFqn) : null;
        java.util.Optional<Withheld> reason = withheld(mapping, classFqn, setId, new LinkedHashSet<>());
        if (reason.isPresent() || mixed != null && mixed.contains(setId)) {
            throw Withheld.refusing(new MappingResolutionException("class '" + classFqn + "' set '" + setId
                    + "' is not mapped in mapping '" + mappingFqn + "'"
                    + reason.map(r -> " (" + r.reason() + ")").orElse(""), classFqn), reason.orElse(null));
        }
        return root;
    }

    /** The sets {@code source} is rows of: a union's, those of a union among them in its place; none of any other. */
    List<ClassSource> armsOf(ClassSource source) {
        List<ClassSource> arms = stacks.leavesOf(source);
        return arms == null ? List.of() : arms.stream().flatMap(arm -> {
            List<ClassSource> of = armsOf(arm);
            return of.isEmpty() ? java.util.stream.Stream.of(arm) : of.stream();
        }).toList();
    }

    /** Whether {@code source} has the lines of the set {@code setId}: that set, one that extends it, or a union one of
     *  whose arms does. */
    boolean hasLinesOf(ClassSource source, String setId) {
        List<ClassSource> arms = stacks.leavesOf(source);
        return arms != null ? arms.stream().anyMatch(arm -> hasLinesOf(arm, setId))
                : source.setId() == null || hasLinesOf(source.mappingFqn(), source.classFqn(), source.setId(), setId);
    }

    /** Whether every set {@code source} is rows of has the lines of one of {@code sets}. */
    boolean eachHasLinesOf(ClassSource source, List<String> sets) {
        List<ClassSource> arms = stacks.leavesOf(source);
        return arms != null ? arms.stream().allMatch(arm -> eachHasLinesOf(arm, sets))
                : sets.isEmpty() || sets.stream().anyMatch(set -> hasLinesOf(source, set));
    }

    /** The ends of {@code classFqn} whose association is written in Pure and has lines for some of {@code arms} alone,
     *  each with the arms every row of which is of a set it has one for. */
    Map<String, List<Integer>> linedArms(String mappingFqn, String classFqn, List<ClassSource> arms) {
        Map<String, List<Integer>> out = new LinkedHashMap<>();
        java.util.Set<String> mapped = new LinkedHashSet<>();
        java.util.Set<String> seen = new LinkedHashSet<>();
        java.util.ArrayDeque<String> closure = new java.util.ArrayDeque<>(List.of(mappingFqn));
        while (!closure.isEmpty()) {
            String at = closure.poll();
            MappingDefinition mapping = seen.add(at) ? ctx.findMapping(at).orElse(null) : null;
            if (mapping == null) {
                continue;
            }
            mapping.includes().forEach(included -> closure.add(included.mappingPath()));
            for (MappingDefinition.AssociationBinding binding : mapping.associationBindings()) {
                var association = binding.ends().isEmpty() || !mapped.add(binding.associationFqn())
                        || ofTheRelationalLanguage(binding) ? null
                        : ctx.findAssociation(binding.associationFqn()).orElse(null);
                if (association == null) {
                    continue;
                }
                if (ctx.isSubtype(classFqn, association.property1().targetClassFqn())) {
                    addLinedArms(association.property2().propertyName(), arms,
                            binding.ends().stream().map(MappingDefinition.AssociationBinding.Ends::first).toList(), out);
                }
                if (ctx.isSubtype(classFqn, association.property2().targetClassFqn())) {
                    addLinedArms(association.property1().propertyName(), arms,
                            binding.ends().stream().map(MappingDefinition.AssociationBinding.Ends::second).toList(), out);
                }
            }
        }
        return out;
    }

    private void addLinedArms(String end, List<ClassSource> arms, List<String> sets, Map<String, List<Integer>> out) {
        List<Integer> each = java.util.stream.IntStream.range(0, arms.size())
                .filter(i -> eachHasLinesOf(arms.get(i), sets)).boxed().toList();
        if (each.size() < arms.size() && arms.stream().anyMatch(arm -> sets.stream().anyMatch(set ->
                hasLinesOf(arm, set)))) {
            out.put(end, each);
        }
    }

    private boolean ofTheRelationalLanguage(MappingDefinition.AssociationBinding binding) {
        return ctx.findFunction(binding.predicateFunctionFqn()).stream().anyMatch(f -> f.definition()
                instanceof com.legend.model.FunctionDefinition fd && fd.synthesizedFrom() != null
                && fd.synthesizedFrom().relationalLanguage());
    }

    /** Whether the set {@code id} of {@code classFqn} has the lines of the set {@code setId}: that set, or one that
     *  extends it. One no set of the mapping is, or a line's set it has not, is not judged. */
    boolean hasLinesOf(String mappingFqn, String classFqn, String id, String setId) {
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElse(null);
        if (mapping == null || setId.equals(id)
                || findBinding(mapping, classFqn, setId, new LinkedHashSet<>()) == null) {
            return true;
        }
        MappingDefinition.ClassBinding set = findBinding(mapping, classFqn, id, new LinkedHashSet<>());
        if (set == null) {
            return true;
        }
        java.util.Set<String> seen = new LinkedHashSet<>();
        for (String at = set.extendsSetId(); at != null && seen.add(at); ) {
            if (at.equals(setId)) {
                return true;
            }
            MappingDefinition.ClassBinding b = findBinding(mapping, classFqn, at, new LinkedHashSet<>());
            at = b == null ? null : b.extendsSetId();
        }
        return false;
    }

    /** The sets whose lines the set {@code setId} of {@code classFqn} has, its root where null. */
    java.util.function.Predicate<String> setsOf(String mappingFqn, String classFqn,
            @com.legend.base.Nullable String setId) {
        MappingDefinition.ClassBinding root = setId != null ? null : findBinding(ctx.findMapping(mappingFqn)
                .orElseThrow(), classFqn, new LinkedHashSet<>());
        String id = root == null ? setId : com.legend.model.SetId.of(root);
        return id == null ? of -> isRootOrNone(mappingFqn, classFqn, of) : of -> hasLinesOf(mappingFqn, classFqn, id, of);
    }

    /** Whether the set {@code setId} of {@code classFqn}, its root where null, read in {@code context}, has a line for
     *  {@code property}, or takes it of its source. */
    boolean hasLine(String mappingFqn, String classFqn, @com.legend.base.Nullable String setId, String property,
            StoreResolver.Context context) {
        PureSet set = pureSet(mappingFqn, classFqn, setId);
        return set == null ? get(mappingFqn, classFqn, setId, context).bindings().containsKey(property)
                : set.ctor().properties().containsKey(property) && (!set.taken().contains(property)
                        || given(set, null, property, context).orElse(false));
    }

    /** Why {@code mapping}, or one it includes, writes the set of {@code setId} and does not realize it. */
    private java.util.Optional<Withheld> withheld(MappingDefinition mapping, String classFqn, String setId,
            LinkedHashSet<String> visited) {
        java.util.Optional<Withheld> reason = ctx.mappingSetPoison(mapping.qualifiedName(), classFqn, setId)
                .or(() -> mapping.bindings().ofClass(classFqn).stream().filter(set -> setId.equals(setIdOf(set)))
                        .findFirst().map(set -> refusalOf(mapping, set)));
        visited.add(mapping.qualifiedName());
        for (MappingInclude inc : mapping.includes()) {
            if (reason.isEmpty() && !visited.contains(inc.mappingPath())) {
                reason = ctx.findMapping(inc.mappingPath()).flatMap(m -> withheld(m, classFqn, setId, visited));
            }
        }
        return reason;
    }

    /**
     * MIXED-KIND UNION extent (route b, docs/XSTORE_LEG.md): each member
     * set resolves to its OWN ClassSource (Relational members compose as
     * ever; Pure members ride the M2M composition) and the
     * STACK builder makes the union exactly as it makes an operation's:
     * the class's scalar properties per arm, every arm's own key, the
     * arms' class-typed steps lifted above the stack as routes.
     */
    private ClassSource mixedUnionSource(String mappingFqn, String classFqn,
            List<String> memberSetIds, StoreResolver.Context context) {
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElseThrow(() ->
                new MappingResolutionException("unknown mapping '" + mappingFqn + "'", mappingFqn));
        var optional = com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE;
        List<String> ordered = mixedArmOrder(mappingFqn, classFqn, memberSetIds);
        List<StackBuilder.Arm> arms = new ArrayList<>();
        for (String setId : ordered) {
            ClassSource m = get(mappingFqn, classFqn, setId, context);
            arms.add(new StackBuilder.Arm(m, StackBuilder.withoutNavSteps(m.pipeline()), null));
        }
        if (arms.isEmpty()) {
            throw new IllegalStateException("resolver bug: mixed union of '" + classFqn
                    + "' with no members");
        }
        // the arms' class-typed steps (a Relational member's pinned join)
        // lift above the stack as routes —
        // the same keyed child union every operation's stack builds
        return stacks.stackOf(mappingFqn, classFqn, mapping, arms, context);
    }

    /**
     * THE ROUTED UNION SOURCE (legacy routes as composition, docs/LEGACY_
     * ROUTES_AS_COMPOSITION_2026_09_13.md §5): the target of a several-route
     * navigate, built from the routes the NAVIGATOR wrote — one arm per
     * route over that route's target set (its own function, resolved under
     * this mapping), each arm projecting the class's scalar properties by
     * the set's bindings plus the union-row keys: its own route's target
     * reads under the route's key names, a typed NULL for every other key.
     * The union never learned who navigates to it; the navigator composed
     * it. Same shape as {@link #mixedUnionSource}, keys from the routes.
     */
    ClassSource routedUnionSource(String mappingFqn, String classFqn,
            List<com.legend.compiler.spec.typed.TypedNavigate.Route> routes,
            StoreResolver.Context context) {
        // one source per (navigate step's routes, mapping, context): every
        // lookup for the step — materialization, substitution, predicates —
        // reads the same bindings
        Asked asked = new Asked(mappingFqn, classFqn, null, context);
        Map<Asked, ClassSource> perRoutes = routedSources.computeIfAbsent(routes,
                k -> new LinkedHashMap<>());
        ClassSource memo = perRoutes.get(asked);
        if (memo != null) {
            return memo;
        }
        ClassSource built = buildRoutedUnionSource(mappingFqn, classFqn, routes, context);
        perRoutes.put(asked, built);
        return built;
    }

    private final java.util.IdentityHashMap<List<com.legend.compiler.spec.typed.TypedNavigate.Route>,
            Map<Asked, ClassSource>> routedSources = new java.util.IdentityHashMap<>();

    /** {@code rows}' class as its own mapping has it, not as another class's row carries it. */
    ClassSource asMapped(ClassSource rows) {
        return rows.composedPrefix().isEmpty() ? rows
                : get(rows.mappingFqn(), rows.classFqn(), rows.setId(), rows.context());
    }

    /**
     * THE TARGET OF A NAVIGATION — the one lookup: what {@code property} of {@code source}, whose binding reads
     * {@code step}, is read through. That is the rows the step goes to ({@link #stepTarget}) and, over them, the set a
     * model-to-model transform hands them on to: read off the step's own class, a property would be found by its name
     * alone. {@code property} may be a synthetic head of the property. No caller looks a target up on its own.
     */
    ClassSource navTarget(ClassSource source, String classFqn,
            com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedNavigate step, String property) {
        ClassSource to = stepTarget(source, classFqn, step);
        TypedNewInstanceCast cast = castOver(source, step, property);
        if (cast == null) {
            return to;
        }
        if (Temporal.strategyOf(ctx, to.classFqn()) != Temporal.strategyOf(ctx, cast.classFqn())) {
            throw new NotImplementedException("navigation '" + SyntheticHeads.realHead(property) + "' of '"
                    + source.classFqn() + "' reads '" + to.classFqn() + "' as '" + cast.classFqn()
                    + "', which is not milestoned the same way — not supported yet");
        }
        return handedOn(source, cast, to);
    }

    /** What the class at the end of {@code path}, navigations from {@code source}, is read through; null where one of
     *  them is no navigate step of the source it leaves. */
    @com.legend.base.Nullable ClassSource sourceAt(ClassSource source, List<String> path) {
        ClassSource at = source;
        for (String hop : path) {
            var steps = Pipelines.navSteps(at.pipeline());
            String alias = InnerDemand.navSlotAlias(at.bindings().get(SyntheticHeads.realHead(hop)), at.rowVar(),
                    steps.keySet());
            TypedNavigate step = alias == null ? null : steps.get(alias);
            if (step == null || !(step.target() instanceof TypedGetAll to) || !bindsTarget(at, step)) {
                return null;
            }
            at = navTarget(at, to.classFqn(), step, hop);
        }
        return at;
    }

    /** The cast that {@code property}, a property of {@code source} that reads {@code step}, hands the step's rows on
     *  with; null for a property that reads them as they are. */
    private static @com.legend.base.Nullable TypedNewInstanceCast castOver(ClassSource source,
            com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedNavigate step, String property) {
        String alias = step == null ? null : step.alias().orElse(null);
        if (alias == null) {
            return null;
        }
        TypedSpec read = source.bindings().get(SyntheticHeads.realHead(property));
        if (read != null && alias.equals(InnerDemand.navSlotAlias(read, source.rowVar(), java.util.Set.of(alias)))) {
            return Pipelines.unwrapToOne(read) instanceof TypedNewInstanceCast cast ? cast : null;
        }
        for (var e : source.bindings().entrySet()) {
            if (Pipelines.unwrapToOne(e.getValue()) instanceof TypedNewInstanceCast
                    && alias.equals(InnerDemand.navSlotAlias(e.getValue(), source.rowVar(), java.util.Set.of(alias)))) {
                throw new IllegalStateException("resolver bug: the target of step '" + alias + "' of '"
                        + source.classFqn() + "' asked for by '" + property + "', which is not the property that reads"
                        + " it: '" + e.getKey() + "' does, through a set of its own");
            }
        }
        return null;
    }

    /**
     * The rows {@code step} itself goes to (legacy routes as
     * composition, design §8.2): a step that carries routes answers with
     * its routed union (built from the navigator's own routes, memoized per
     * step); a step without routes lands on the set its line goes to.
     * {@code source} is the class source whose pipeline holds the step: the
     * target is found in the mapping that step is of ({@link ClassSource#mappingOf})
     * and read in the source's own context.
     */
    ClassSource stepTarget(ClassSource source, String classFqn,
            com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedNavigate step) {
        String mappingFqn = step == null ? source.mappingFqn() : source.mappingOf(step);
        if (step != null && !step.routes().isEmpty()) {
            // the routed union is the STEP's target class's (its routes are
            // the navigator's, its rows carry every arm's subtype columns and
            // membership witness): a cast to a subclass reads the same union
            // — never a per-class union that would drop the other arms and
            // join the property twice (the single-table hierarchy golden)
            String cls = step.target() instanceof TypedGetAll ga ? ga.classFqn() : classFqn;
            return routedUnionSource(mappingFqn, cls, step.routes(), source.context());
        }
        return get(mappingFqn, classFqn, lineSet(step), source.context());
    }

    /** Whether the class {@code step}, a navigate step of {@code source}, goes to is bound where the step finds it. */
    boolean bindsTarget(ClassSource source, com.legend.compiler.spec.typed.TypedNavigate step) {
        return step.target() instanceof TypedGetAll ga && (JsonSourceFrame.mappingOf(ga.setId()) != null
                || binds(source.mappingOf(step), ga.classFqn()));
    }

    /** The id of the set an un-routed step's line goes to: the class the step navigates to has it, or
     *  a subclass. */
    static @com.legend.base.Nullable String lineSet(
            com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedNavigate step) {
        return step != null && step.target() instanceof TypedGetAll all ? all.setId() : null;
    }

    /** The one union builder (the union heads fold their branches onto it). */
    StackBuilder stacks() {
        return stacks;
    }

    /** The navigate step {@code alias} names in {@code source}'s pipeline,
     * or null (a synthetic head the pipeline does not spell). */
    static com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedNavigate stepOf(
            ClassSource source, String alias) {
        // the OUTERMOST step of that alias: a stack's lifted navigate above
        // its arms' own same-named steps inside the concatenate
        return Pipelines.outerNavSteps(source.pipeline()).get(alias);
    }

    private ClassSource buildRoutedUnionSource(String mappingFqn, String classFqn,
            List<com.legend.compiler.spec.typed.TypedNavigate.Route> routes,
            StoreResolver.Context context) {
        // one ARM per (route, leaf of the route's target): a route naming a
        // set's function is one leaf; a route naming a class extent that is
        // a STACK spreads over its leaves — each leaf projects the route's
        // target reads off its OWN row, a typed NULL where the leaf's row
        // lacks the column (the engine's un-routed thread never matches).
        // The leaf's pipeline rides RAW (its own slots materialize on
        // demand, as in every source); a route's mids re-root onto it. The
        // stack builder makes the union — the same one that makes an
        // operation's — so the arms' own navigations ride above it.
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElseThrow(() ->
                new MappingResolutionException("unknown mapping '" + mappingFqn + "'", mappingFqn));
        // R-target (the engine's receipt, docs/LEG2_STACK_AUDIT_2026_09_14.md):
        // several distinct pinned sets resolve to the target class's ROOT
        // under this mapping — a route to a set outside the root's leaves is
        // DEAD (its keys ride the row as typed NULLs so the navigator's
        // condition still types; no arm ever matches them)
        java.util.Set<String> pinned = new LinkedHashSet<>();
        for (var r : routes) {
            String sid = routeSetId(mapping, r.target());
            if (sid != null) {
                pinned.add(sid);
            }
        }
        java.util.Set<String> rootLeaves = pinned.size() > 1
                ? stacks.leafSetIds(mapping, classFqn) : null;
        List<StackBuilder.Arm> arms = new ArrayList<>();
        List<StackBuilder.Extra> deadKeys = new ArrayList<>();
        boolean merges = false;
        for (var r : routes) {
            String sid = routeSetId(mapping, r.target());
            if (rootLeaves != null && sid != null && !rootLeaves.contains(sid)) {
                Type.RelationType tRow = StackBuilder.rowOf(
                        r.cond().functionType().params().get(1).type());
                for (int k = 0; k < r.keyNames().size(); k++) {
                    Type kt = tRow == null ? null : StackBuilder.pathType(tRow, r.targetReads().get(k));
                    deadKeys.add(new StackBuilder.Extra(r.keyNames().get(k),
                            java.util.Objects.requireNonNull(kt, "a dead route's key types"),
                            new LinkedHashMap<>()));
                }
                continue;
            }
            ClassSource m = routeTarget(mappingFqn, classFqn, r.target(), context);
            merges |= m.merged();
            List<ClassSource> leaves = stacks.leavesOf(m);
            for (ClassSource leaf0 : leaves != null ? leaves : List.of(m)) {
                // a stack's registered leaves are its arms as built; the arm
                // of THIS union is that leaf read in the caller's context
                // (a constructed scope reads inline rows, not the store)
                ClassSource leaf = leaves == null ? leaf0
                        : get(mappingFqn, leaf0.classFqn(), leaf0.setId(), context);
                arms.add(new StackBuilder.Arm(leaf,
                        rebaseRows(r.rows(), StackBuilder.withoutNavSteps(leaf.pipeline())), r));
            }
        }
        if (arms.isEmpty()) {
            throw new MappingResolutionException("every route of a navigation into '" + classFqn
                    + "' pins a set outside the class's root under mapping '" + mappingFqn
                    + "'", classFqn);
        }
        ClassSource union = stacks.stackOf(mappingFqn, classFqn, mapping, arms, deadKeys, true, context);
        return merges ? stacks.merging(union) : union;
    }

    /** The set id a route's target names (its set's function), or null for
     * a class extent. */
    private @com.legend.base.Nullable String routeSetId(MappingDefinition mapping, TypedSpec target) {
        if (!(target instanceof com.legend.compiler.spec.typed.TypedUserCall uc)) {
            return null;
        }
        MappingDefinition.ClassBinding cb = routed(mapping, uc);
        return cb == null ? null : setIdOf(cb);
    }

    /** The binding of the set whose function {@code call}, a route's target, calls: null where {@code mapping} and
     *  its includes have none. A set lite does not support is refused with its reason. */
    private MappingDefinition.@com.legend.base.Nullable ClassBinding routed(MappingDefinition mapping,
            com.legend.compiler.spec.typed.TypedUserCall call) {
        MappingDefinition.ClassBinding set = findBindingByFunction(mapping, call.callee().qualifiedName(),
                new LinkedHashSet<>());
        if (set == null) {
            specs.compile(call.callee());
        }
        return set;
    }

    /** The route's rows re-rooted: its base table reference (the set's main
     * table, as the navigator spelled it) replaced by the leaf's own
     * pipeline, so the mids the route joined ride the leaf's arm. Rows that
     * are a class extent (a lifted plain step) are the leaf itself. */
    private static TypedSpec rebaseRows(TypedSpec rows, TypedSpec base) {
        // the route's base relation — a table reference, the class extent
        // of a lifted plain step, or the inline rows a constructed scope
        // put in the table's place — IS the leaf's pipeline
        List<TypedSpec> kids = rows.children();
        if (kids.isEmpty() || rows instanceof TypedGetAll || viewProjection(rows)) {
            return base;
        }
        return StackBuilder.rechild0(rows, rebaseRows(kids.get(0), base));
    }

    /** A VIEW's projection as the navigator spelled it (a project straight
     * over a table reference): the leaf's own relation, replaced whole. */
    private static boolean viewProjection(TypedSpec rows) {
        return rows instanceof com.legend.compiler.spec.typed.TypedProject p
                && p.source() instanceof com.legend.compiler.spec.typed.TypedTableReference;
    }

    /** A route's target: the set's own FUNCTION (a user call — the binding
     * whose realizing function it is, under this mapping's closure), or a
     * class extent (class-level dispatch). */
    private ClassSource routeTarget(String mappingFqn, String classFqn, TypedSpec target,
            StoreResolver.Context context) {
        if (target instanceof com.legend.compiler.spec.typed.TypedUserCall uc) {
            MappingDefinition mapping = ctx.findMapping(mappingFqn).orElseThrow(() ->
                    new MappingResolutionException("unknown mapping '" + mappingFqn + "'",
                            mappingFqn));
            MappingDefinition.ClassBinding cb = routed(mapping, uc);
            if (cb == null) {
                throw new MappingResolutionException("route target '"
                        + uc.callee().qualifiedName() + "' is not a set's function in"
                        + " mapping '" + mappingFqn + "' or its includes", classFqn);
            }
            return get(mappingFqn, cb.classFqn(), setIdOf(cb), context);
        }
        if (target instanceof com.legend.compiler.spec.typed.TypedGetAll ga) {
            return get(mappingFqn, ga.classFqn(), ga.setId(), context);
        }
        throw new NotImplementedException("route target must be a set's function or a"
                + " class extent, got " + target.getClass().getSimpleName());
    }

    /** The binding realized by {@code functionFqn}: this mapping's own, else
     * an include's, depth-first. */
    /** The binding whose set id is {@code setId} — a set's own id, or the
     * class-derived id of a class-level set (the normalizer's one id rule)
     * — under the mapping's closure: own bindings first, then the includes.
     * Set ids are unique across a closure (the engine rejects duplicates),
     * so the first match is the answer. */
    MappingDefinition.@com.legend.base.Nullable ClassBinding findBindingBySetId(
            MappingDefinition mapping, String setId, java.util.Set<String> seen) {
        if (!seen.add(mapping.qualifiedName())) {
            return null;
        }
        MappingDefinition.ClassBinding own = mapping.bindings().withSetId(setId);
        if (own != null && written(own)) {
            return own;
        }
        for (MappingInclude inc : mapping.includes()) {
            MappingDefinition included = ctx.findMapping(inc.mappingPath()).orElse(null);
            if (included == null) {
                continue;
            }
            MappingDefinition.ClassBinding found = findBindingBySetId(included, setId, seen);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** The binding of the set {@code setId}, a member of an operation of {@code classFqn}. */
    MappingDefinition.ClassBinding memberOf(MappingDefinition mapping, String classFqn, String setId) {
        MappingDefinition.ClassBinding member = findBindingBySetId(mapping, setId, new LinkedHashSet<>());
        if (member != null) {
            return member;
        }
        Withheld why = withheldSet(mapping, setId, new LinkedHashSet<>());
        throw Withheld.refusing(new MappingResolutionException("operation '" + classFqn + "' names member set '"
                + setId + "', which mapping '" + mapping.qualifiedName() + "' and its includes do not bind"
                + (why == null ? "" : " (" + why.reason() + ")"), classFqn), why);
    }

    /** Why the set {@code setId}, of any class, has no binding in {@code mapping}'s closure, where one writes it. */
    private @com.legend.base.Nullable Withheld withheldSet(MappingDefinition mapping, String setId,
            java.util.Set<String> seen) {
        if (!seen.add(mapping.qualifiedName())) {
            return null;
        }
        MappingDefinition.ClassBinding own = mapping.bindings().withSetId(setId);
        Withheld why = own != null ? refusalOf(mapping, own) : mapping.facts().withheldSet(setId);
        for (MappingInclude inc : mapping.includes()) {
            MappingDefinition included = why != null ? null : ctx.findMapping(inc.mappingPath()).orElse(null);
            why = included == null ? why : withheldSet(included, setId, seen);
        }
        return why;
    }

    /** Why {@code set} has no rows to read, where its function is not written ({@link SpecCompiler#unwritten}): it is
     *  as a set the mapping does not bind, and nothing answers in its place. Null where it is written. */
    private @com.legend.base.Nullable Withheld unwritten(MappingDefinition.ClassBinding set) {
        List<TypedFunction> fns = ctx.findFunction(set.functionFqn());
        RuntimeException refusal = fns.size() == 1 ? specs.unwritten(fns.get(0)) : null;
        return refusal == null ? null : Withheld.by(refusal);
    }

    /** Whether {@code set} has rows to read. */
    boolean written(MappingDefinition.ClassBinding set) {
        return unwritten(set) == null;
    }

    /** {@link #unwritten}, as the reason a query of the set {@code set} itself is refused with. None for a union of
     *  sets of two kinds: the resolver makes its rows of its members'. */
    private @com.legend.base.Nullable Withheld refusalOf(MappingDefinition mapping, MappingDefinition.ClassBinding set) {
        return set instanceof MappingDefinition.ClassBinding.Operation
                && ctx.mixedUnionMembers(mapping.qualifiedName(), set.classFqn()) != null ? null : unwritten(set);
    }

    /** A binding's set id — {@link com.legend.model.SetId}, the one rule. */
    static String setIdOf(MappingDefinition.ClassBinding cb) {
        return com.legend.model.SetId.of(cb);
    }

    MappingDefinition.@com.legend.base.Nullable ClassBinding findBindingByFunction(
            MappingDefinition mapping, String functionFqn, java.util.Set<String> seen) {
        if (!seen.add(mapping.qualifiedName())) {
            return null;
        }
        MappingDefinition.ClassBinding own = mapping.bindings().realizedBy(functionFqn);
        if (own != null && written(own)) {
            return own;
        }
        for (MappingInclude inc : mapping.includes()) {
            MappingDefinition included = ctx.findMapping(inc.mappingPath()).orElse(null);
            if (included == null) {
                continue;
            }
            MappingDefinition.ClassBinding found = findBindingByFunction(included, functionFqn, seen);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** ARM ORDER = the engine's cross-store BATCH order: the relational
     * store's members first (declaration order within), the in-memory
     * (Pure) members after — both XStoreUnion fixture declaration orders
     * pin this. */
    private List<String> mixedArmOrder(String mappingFqn, String classFqn,
            List<String> memberSetIds) {
        MappingDefinition mdef = ctx.findMapping(mappingFqn).orElseThrow();
        List<String> ordered = new ArrayList<>();
        List<String> pureArms = new ArrayList<>();
        for (String memberId : memberSetIds) {
            MappingDefinition.ClassBinding mcb = findBinding(mdef, classFqn,
                    memberId, new LinkedHashSet<>());
            if (mcb instanceof MappingDefinition.ClassBinding.Pure) {
                pureArms.add(memberId);
            } else {
                ordered.add(memberId);
            }
        }
        ordered.addAll(pureArms);
        return ordered;
    }

    /**
     * THE MAPPING-SEAM WINDOW RULE: every window inside a class extent's
     * pipeline (a Relation {@code ~func} set — the only mapping kind whose
     * extent can carry one) is stamped as an extent boundary, so the
     * lowerer isolates its select and the query's operators over the
     * mapped class (its filter above all) land OUTSIDE it. The engine
     * treats the mapped relation as a non-mergeable view (corpus
     * testMappingWithWindowColumn: the rank counts every group member,
     * the class filter {@code age > 25} only drops rows); in plain
     * relation composition it folds the same predicate to WHERE under the
     * window (PCT testExtendFilterOutNull) — the fold rules keep that, and
     * this stamp is the resolver's decision the Fold contract names.
     * Structural walk over the whole extent (lambdas included: a window
     * nested in a correlated subquery of the extent is an extent fact too;
     * isolation is always sound).
     */
    private static TypedSpec sealExtentWindows(TypedSpec n) {
        TypedSpec rebuilt = n.mapChildren(ClassSources::sealExtentWindows);
        return switch (rebuilt) {
            case com.legend.compiler.spec.typed.TypedExtendWindow w -> w.withExtentBoundary();
            case com.legend.compiler.spec.typed.TypedExtendAgg a -> a.withExtentBoundary();
            default -> rebuilt;
        };
    }

    /**
     * The property names a relational set maps ITSELF (batch 68, the
     * engine rule): binding metadata stamped before the implicit
     * same-extent inheritance pre-pass merged an ancestor's mappings in.
     * Empty = no restriction — an explicit {@code extends} set carries its
     * parent's mappings by contract, a function-form or unknown binding
     * declares none.
     */
    java.util.Set<String> ownPropertiesOf(String mappingFqn, String classFqn,
            @com.legend.base.Nullable String setId) {
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElse(null);
        if (mapping == null) {
            return java.util.Set.of();
        }
        MappingDefinition.ClassBinding binding = setId != null
                ? findBinding(mapping, classFqn, setId, new LinkedHashSet<>())
                : null;
        if (binding == null) {
            binding = findBinding(mapping, classFqn, new LinkedHashSet<>());
        }
        if (binding instanceof MappingDefinition.ClassBinding.Relational r
                && r.extendsSetId() == null) {
            return new java.util.LinkedHashSet<>(r.declared().ownProperties());
        }
        return java.util.Set.of();
    }

    /** The row's PSEUDO-BINDINGS. SUBTYPE DISPATCH: a union/inheritance
     * synthesis carries class-qualified thread-local subtype columns
     * (ClassMapping.subTypeColumn contract) in its row — each is a binding
     * keyed by its own column name so subType(@Sub).prop reads dispatch
     * through the ordinary binding table (nav positions included: assocLeaf
     * resolves the synthetic leaf like any other). PRIMARY KEY
     * (ClassMapping.primaryKeyBinding): the declared ~primaryKey columns the
     * row carries, keyed by the D3 contract name — the element-reference
     * rule filters a metaclass extent on them (StoreResolver.elementRow);
     * never a property. */
    private static void pseudoBindings(Map<String, TypedSpec> bindings, Type.RelationType rowType,
            String rowVar, List<String> primaryKeyColumns) {
        for (Type.Column c : rowType.columns()) {
            if (com.legend.model.ClassMapping.isSubTypeColumn(c.name())) {
                bindings.put(c.name(), new TypedPropertyAccess(
                        new TypedVariable(rowVar, ExprType.one(rowType)),
                        c.name(), new ExprType(c.type(), c.multiplicity())));
            }
        }
        for (String pkCol : primaryKeyColumns) {
            for (Type.Column c : rowType.columns()) {
                if (c.name().equals(pkCol)) {
                    bindings.putIfAbsent(
                            com.legend.model.ClassMapping.primaryKeyBinding(pkCol),
                            new TypedPropertyAccess(
                                    new TypedVariable(rowVar, ExprType.one(rowType)),
                                    c.name(), new ExprType(c.type(), c.multiplicity())));
                }
            }
        }
    }

    /** The sets composed over a value handed to them, by the value's source. */
    private final java.util.IdentityHashMap<ClassSource, Map<Asked, ClassSource>> handedOn =
            new java.util.IdentityHashMap<>();

    /** The source an M2M line's value is read through: the set {@code cast} goes to, over the value's own source
     *  ({@code raw}, or a cast's within it). The source the set itself maps from is not asked for: another set, another
     *  class or the class's JSON connection may give it, whose rows are not the value. */
    ClassSource handedOn(ClassSource parent, TypedNewInstanceCast cast, ClassSource raw) {
        MappingDefinition mapping = ctx.findMapping(parent.mappingFqn()).orElseThrow();
        MappingDefinition.ClassBinding set = findSet(mapping, cast.classFqn(), cast.targetSetId());
        if (!mapsFromAClass(set)) {
            return get(parent.mappingFqn(), cast.classFqn(), cast.targetSetId(), parent.context());
        }
        // a cast within this one is written by the set the parent is composed over
        ClassSource value = Pipelines.unwrapToOne(cast.source()) instanceof TypedNewInstanceCast within
                ? handedOn(parent.over() == null ? parent : parent.over(), within, raw) : raw;
        Map<Asked, ClassSource> over = handedOn.computeIfAbsent(value, v -> new LinkedHashMap<>());
        Asked asked = new Asked(parent.mappingFqn(), cast.classFqn(), cast.targetSetId(), parent.context());
        ClassSource known = over.get(asked);
        if (known == null) {
            known = inScope(mapping, cast.classFqn(), set, parent.context(), value);
            over.put(asked, known);
        }
        return known;
    }

    /** Whether {@code setId} is the root of {@code classFqn} in {@code mappingFqn}, or no set there. */
    boolean isRootOrNone(String mappingFqn, String classFqn, String setId) {
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElseThrow();
        return Objects.equals(findSet(mapping, classFqn, setId),
                findBinding(mapping, classFqn, new LinkedHashSet<>()));
    }

    /** {@code sets} of {@code classFqn} but those of a union that is one of them. */
    List<String> withoutThoseOfUnions(String mappingFqn, String classFqn, List<String> sets) {
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElseThrow();
        java.util.Set<String> put = new java.util.HashSet<>();
        for (String id : sets) {
            MappingDefinition.ClassBinding set = findSet(mapping, classFqn, id);
            put.addAll(set instanceof MappingDefinition.ClassBinding.Operation union ? union.memberSetIds() : set != null
                    ? List.of() : Objects.requireNonNullElse(setsOfUnionWithPure(mappingFqn, classFqn), List.of()));
        }
        return sets.stream().filter(id -> !put.contains(id)).toList();
    }

    /** A set mapped in Pure, as the function that realizes it: the objects of {@code from} it reads, and what each
     *  property is of the one {@code srcVar} names. {@code severally}: the properties the sets it is one of
     *  ({@link SetsApart}) give objects or lists by lines of their own, which no one line is. {@code taken}: the
     *  properties no line gives, which are the source's ({@link #taking}). {@code among}: the sets of the union it is
     *  read as one of. */
    record PureSet(String mappingFqn, String classFqn, @com.legend.base.Nullable String setId, TypedSpec extent,
            String srcVar, TypedNewInstance ctor, Type.ClassType from, java.util.Set<String> severally,
            List<String> taken, List<String> among) {

        PureSet among(List<String> sets) {
            return new PureSet(mappingFqn, classFqn, setId, extent, srcVar, ctor, from, severally, taken, sets);
        }

        /** Whether this and {@code other} are one set, whatever objects each is given ({@link #taking}). */
        boolean isSameAs(PureSet other) {
            return mappingFqn.equals(other.mappingFqn) && classFqn.equals(other.classFqn)
                    && Objects.equals(setId, other.setId) && among.equals(other.among);
        }

        private PureSet without(List<String> properties) {
            Map<String, TypedSpec> lines = new LinkedHashMap<>(ctor.properties());
            lines.keySet().removeAll(properties);
            return new PureSet(mappingFqn, classFqn, setId, extent, srcVar, new TypedNewInstance(ctor.classFqn(), lines,
                    ctor.info(), ctor.evaluation()), from, severally, taken, among);
        }
    }

    /** {@code set}, read in {@code context} and given the objects that {@code rows} hold, its extent's where null: a
     *  property it would take of its source is none where that does not have it. */
    PureSet taking(PureSet set, @com.legend.base.Nullable SourceRows rows, StoreResolver.Context context) {
        List<String> none = set.taken().stream().filter(p -> !given(set, rows, p, context).orElse(false)).toList();
        return none.isEmpty() ? set : set.without(none);
    }

    /** {@code set}, a set or a union's as one, given the objects that {@code rows} hold in place of those it was. */
    PureSet regiven(PureSet set, @com.legend.base.Nullable SourceRows rows, StoreResolver.Context context) {
        PureSet whole = pureSet(set.mappingFqn(), set.classFqn(), set.setId());
        PureSet now = whole != null ? taking(whole, rows, context)
                : unionAsOne(set.mappingFqn(), set.classFqn(), set.from(), rows, context);
        return Objects.requireNonNull(now, "resolver bug: a set given objects is none").among(set.among());
    }

    /** The set {@code classFqn} is mapped by in {@code mappingFqn}, or the one {@code setId} names, where it is mapped
     *  in Pure; null where it is not. */
    @com.legend.base.Nullable PureSet pureSet(String mappingFqn, String classFqn,
            @com.legend.base.Nullable String setId) {
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElse(null);
        MappingDefinition.ClassBinding set = mapping == null ? null : findSet(mapping, classFqn, setId);
        if (!(set instanceof MappingDefinition.ClassBinding.Pure pure) || !mapsFromAClass(set)) {
            return null;
        }
        composedClasses.add(classFqn);
        CompiledFunction cf = broughtIn(realizing(set), dated(classFqn));
        TypedMap map = (TypedMap) cf.body().get(cf.body().size() - 1);
        TypedNewInstance ctor = (TypedNewInstance) map.mapper().body().get(map.mapper().body().size() - 1);
        TypedSpec extent = map.source();
        if (outside.transforms()) {
            extent = outsideStore(extent);
            ctor = (TypedNewInstance) outsideStore(ctor);
        }
        Map<String, TypedSpec> lines = new LinkedHashMap<>();
        ctor.properties().forEach((k, v) -> lines.put(k, pure.mappedAgain().contains(k)
                ? new com.legend.compiler.spec.typed.TypedRefusal(k, classFqn, new NotImplementedException(
                        CatalogFeature.M2M_TRANSFORM, "its model-to-model set in '" + mappingFqn
                                + "' maps it by more than one line, whose values together are the property's"), v.info())
                : callsInlined(v)));
        return new PureSet(mappingFqn, classFqn, setIdOf(set), ofItsSet(callsInlined(extent)),
                map.mapper().parameters().get(0),
                new TypedNewInstance(ctor.classFqn(), lines, ctor.info(), ctor.evaluation()),
                (Type.ClassType) Objects.requireNonNull(Type.asClassType(map.source().info().type())),
                java.util.Set.of(), pure.taken(), List.of());
    }

    /** {@code extent}, its filters a set's own. */
    private static TypedSpec ofItsSet(TypedSpec extent) {
        return extent instanceof TypedFilter f ? new TypedFilter(ofItsSet(f.source()), f.predicate(), f.info(),
                TypedFilter.Stamp.OF_A_SET) : extent;
    }

    /** A constraint's function over {@code $this}, its calls inlined. */
    Derived constraintBody(String fqn) {
        CompiledFunction cf = compileConstraintFn(fqn);
        return new Derived(cf.signature().parameters().get(0).name(), List.of(),
                callsInlined(cf.body().get(cf.body().size() - 1)));
    }

    /** A constraint's function and its message's, as compiled. */
    List<CompiledFunction> constraintBodies(com.legend.compiler.element.TypedConstraint constraint) {
        List<CompiledFunction> out = new ArrayList<>();
        out.add(compileConstraintFn(constraint.predicateFqn()));
        constraint.messageFqn().ifPresent(m -> out.add(compileConstraintFn(m)));
        return out;
    }

    /** A qualified property's body, its calls inlined. */
    record Derived(String thisVar, List<String> params, TypedSpec body) {}

    @com.legend.base.Nullable Derived derived(String classFqn, String property, int args) {
        if (!(ctx.findProperty(classFqn, property).orElse(null)
                instanceof com.legend.compiler.element.Property.Derived d) || d.parameters().size() != args) {
            return null;
        }
        CompiledFunction cf = compileSynthFn(d.bodyFunctionFqn());
        // each let's value stands where the statements after it read it
        Map<String, TypedSpec> lets = new LinkedHashMap<>();
        for (TypedSpec statement : cf.body().subList(0, cf.body().size() - 1)) {
            if (!(statement instanceof com.legend.compiler.spec.typed.TypedLet let)) {
                throw new NotImplementedException(CatalogFeature.M2M_TRANSFORM, "derived graph leaf '" + property
                        + "' of '" + classFqn + "' has a statement before its last that is no let, which is not"
                        + " supported yet");
            }
            lets.put(let.name(), com.legend.compiler.spec.typed.TypedSubst.apply(let.value(), lets));
        }
        TypedSpec last = cf.body().get(cf.body().size() - 1);
        TypedSpec value = com.legend.compiler.spec.typed.TypedSubst.apply(
                last instanceof com.legend.compiler.spec.typed.TypedLet let ? let.value() : last, lets);
        var ps = cf.signature().parameters();
        return new Derived(ps.get(0).name(), ps.subList(1, ps.size()).stream().map(q -> q.name()).toList(),
                callsInlined(value));
    }

    private TypedSpec callsInlined(TypedSpec n) {
        return n instanceof TypedUserCall uc && uc.callee().body().isPresent() ? inlined(n)
                : n.mapChildren(this::callsInlined);
    }

    /** {@code n}, an association's condition between sets one of which is mapped in Pure, its calls inlined: the code
     *  of a function it calls is placed as a qualified property's is ({@link #compileSynthFn}). */
    TypedSpec conditionInlined(TypedSpec n) {
        if (n instanceof TypedUserCall uc && uc.callee().body().isPresent()) {
            return outside.transforms() ? outsideStore(n) : inlined(n);
        }
        return n.mapChildren(this::conditionInlined);
    }

    /** The sets of the union {@code classFqn} is mapped by in {@code mappingFqn}, in the order they answer, where one of
     *  them is mapped in Pure; null where it is mapped otherwise. */
    @com.legend.base.Nullable List<String> setsOfUnionWithPure(String mappingFqn, String classFqn) {
        MappingDefinition mapping = ctx.findMapping(mappingFqn).orElse(null);
        if (mapping == null || findBinding(mapping, classFqn, new LinkedHashSet<>()) != null) {
            return null;
        }
        for (MappingDefinition m : mapping.withIncludes(ctx::findMapping)) {
            List<String> sets = ctx.mixedUnionMembers(m.qualifiedName(), classFqn);
            if (sets != null) {
                return mixedArmOrder(m.qualifiedName(), classFqn, sets);
            }
        }
        return null;
    }

    /** The union {@code classFqn} is mapped by in {@code mappingFqn} as the one set an object of {@code of}, or of the
     *  one class they all map from where it is null, is read through, each of them {@link #taking} what it does; null
     *  where one object may be of two of its sets, or one of them maps from another class. */
    @com.legend.base.Nullable PureSet unionAsOne(String mappingFqn, String classFqn,
            Type.@com.legend.base.Nullable ClassType of, @com.legend.base.Nullable SourceRows rows,
            StoreResolver.Context context) {
        List<PureSet> sets = new ArrayList<>();
        for (String id : Objects.requireNonNullElse(setsOfUnionWithPure(mappingFqn, classFqn), List.<String>of())) {
            PureSet set = pureSet(mappingFqn, classFqn, id);
            if (set == null || (of != null ? !ctx.isSubtype(of.fqn(), set.from().fqn())
                    : !sets.isEmpty() && !set.from().equals(sets.get(0).from()))) {
                return null;
            }
            sets.add(taking(set, rows, context));
        }
        return sets.isEmpty() ? null : SetsApart.asOne(ctx, sets);
    }

    /** The set of {@code mappingFqn} mapped in Pure, or a union of such as one, that {@code cast} hands the objects to
     *  which {@code rows} hold; null where it is neither. */
    @com.legend.base.Nullable PureSet givenTo(TypedNewInstanceCast cast, String mappingFqn,
            @com.legend.base.Nullable SourceRows rows, StoreResolver.Context context) {
        PureSet set = pureSet(mappingFqn, cast.classFqn(), cast.targetSetId());
        return set != null ? taking(set, rows, context)
                : Type.asClassType(cast.source().info().type()) instanceof Type.ClassType of
                        ? unionAsOne(mappingFqn, cast.classFqn(), of, rows, context) : null;
    }

    /** Whether what {@code mappingFqn} maps may lead to objects of a set mapped in Pure: it has such a set, and an
     *  association. No set's code is compiled to tell. */
    boolean mayLeadToPure(String mappingFqn) {
        List<MappingDefinition> all = ctx.findMapping(mappingFqn).map(m -> m.withIncludes(ctx::findMapping))
                .orElse(List.of());
        return all.stream().anyMatch(m -> !m.associationBindings().isEmpty())
                && all.stream().flatMap(m -> m.classBindings().stream())
                        .anyMatch(MappingDefinition.ClassBinding.Pure.class::isInstance);
    }

    /** Whether a column of a table that {@code mappingFqn} maps may hold a document: one of its sets has a line read
     *  through a Binding. No set's code is compiled to tell. */
    boolean mayHoldDocuments(String mappingFqn) {
        return ctx.findMapping(mappingFqn).stream().flatMap(m -> m.withIncludes(ctx::findMapping).stream())
                .flatMap(m -> m.classBindings().stream())
                .anyMatch(MappingDefinition.ClassBinding::throughBinding);
    }

    /** Whether one of the sets {@code mappingFqn} maps {@code classFqn} by is mapped in Pure. */
    boolean hasPureSet(String mappingFqn, String classFqn) {
        return ctx.findMapping(mappingFqn).stream().flatMap(m -> m.withIncludes(ctx::findMapping).stream())
                .flatMap(m -> m.bindings().ofClass(classFqn).stream())
                .anyMatch(set -> set instanceof MappingDefinition.ClassBinding.Pure && written(set));
    }

    /** Whether {@code classFqn} is mapped in {@code mappingFqn} by a union one of whose sets is mapped in Pure. */
    boolean unionWithPure(String mappingFqn, String classFqn) {
        return ctx.findMapping(mappingFqn).stream().flatMap(m -> m.withIncludes(ctx::findMapping).stream())
                .anyMatch(m -> ctx.mixedUnionMembers(m.qualifiedName(), classFqn) != null);
    }

    /** The id of the rows of the class {@code set} maps from where a JSON connection gives them; null where a mapping
     *  does. */
    @com.legend.base.Nullable String documentOf(PureSet set, StoreResolver.Context context) {
        return documentOf(set.from().fqn(), set.mappingFqn(), context);
    }

    /** The id of the rows of {@code classFqn} that a JSON connection gives the sets of {@code mappingFqn}; null where
     *  none does. */
    private @com.legend.base.Nullable String documentOf(String classFqn, String mappingFqn, StoreResolver.Context context) {
        return jsonConnection(classFqn, context) == null ? null : JsonSourceFrame.records(mappingFqn);
    }

    /** The context the class {@code set} maps from is read in: the query's own where a JSON connection gives it. */
    StoreResolver.Context contextOf(PureSet set, StoreResolver.Context context) {
        if (documentOf(set, context) != null) {
            return context;
        }
        boolean itself = set.from().equals(set.ctor().info().type());
        if (context.explicitMapping() == null && !itself && chainOf(context).isEmpty()) {
            return context;   // the runtime's own dispatch finds each class's mapping
        }
        return new StoreResolver.Context(sourceMapping(set.from().fqn(), set.mappingFqn(), itself, context),
                context.runtimeFqn(), context.chainMappings(), context.jsonSources(), context.constructedScope(),
                context.executedExtent(), context.extentFrame(), context.alone());
    }

    /** The stored property of its source that {@code line}, of a set read in {@code context}, reads though the source's
     *  objects, those that {@code rows} hold or its extent's where null, do not have it; null where it reads none. */
    @com.legend.base.Nullable String leftOut(PureSet set, @com.legend.base.Nullable SourceRows rows, TypedSpec line,
            StoreResolver.Context context) {
        if (line instanceof TypedPropertyAccess pa && pa.source() instanceof TypedVariable v
                && v.name().equals(set.srcVar()) && !given(set, rows, pa.property(), context).orElse(true)) {
            return pa.property();
        }
        return line.children().stream().map(k -> leftOut(set, rows, k, context)).filter(Objects::nonNull).findFirst()
                .orElse(null);
    }

    /** Whether the source that {@code set}, read in {@code context}, maps from has the stored {@code property} of its
     *  objects: of those that {@code rows} hold, else of its extent's; empty where its mapping does not say. */
    private Optional<Boolean> given(PureSet set, @com.legend.base.Nullable SourceRows rows, String property,
            StoreResolver.Context context) {
        String classFqn = set.from().fqn();
        if (ctx.findAssociationOf(classFqn, property).isPresent()
                || !(ctx.findProperty(classFqn, property).orElse(null)
                        instanceof com.legend.compiler.element.Property.Stored)) {
            return Optional.empty();
        }
        SourceRows from = rows != null || documentOf(set, context) == null ? rows : rowsOf(set, context);
        if (from != null) {
            return Optional.of(from.give(property));
        }
        StoreResolver.Context in = contextOf(set, context);
        String mapping = mappingOfSource(set, context, in);
        if (mapping == null) {
            return Optional.empty();
        }
        if (hasRoot(mapping, classFqn)) {
            return Optional.of(hasLine(mapping, classFqn, null, property, in));
        }
        List<String> union = Objects.requireNonNullElse(setsOfUnionWithPure(mapping, classFqn), List.of());
        return union.stream().anyMatch(id -> hasLine(mapping, classFqn, id, property, in)) ? Optional.of(true)
                : Optional.empty();
    }

    private boolean hasRoot(String mappingFqn, String classFqn) {
        return ctx.findMapping(mappingFqn).map(m -> findBinding(m, classFqn, new LinkedHashSet<>())).isPresent();
    }

    /** What holds the objects that {@code set}, read in {@code context}, maps from: a JSON document, or the root set of
     *  their class; null where that is a union, or their owners' rows hold them. */
    @com.legend.base.Nullable SourceRows rowsOf(PureSet set, StoreResolver.Context context) {
        String classFqn = set.from().fqn();
        StoreResolver.Context in = contextOf(set, context);
        String document = documentOf(set, context);
        if (document != null) {
            return new SourceRows.One(get(set.mappingFqn(), classFqn, document, in));
        }
        String mapping = mappingOfSource(set, context, in);
        if (mapping == null) {
            return null;
        }
        PureSet source = pureSet(mapping, classFqn, null);
        if (source != null) {
            return new SourceRows.Made(taking(source, null, in),
                    Objects.requireNonNullElse(rowsOf(source, in), SourceRows.NOT_TOLD), in);
        }
        return !hasRoot(mapping, classFqn) || hasPureSet(mapping, classFqn) ? null
                : new SourceRows.One(get(mapping, classFqn, in));
    }

    /** The mapping that has the source of {@code set}, which is read in {@code context} and it {@code in}; null where
     *  none maps its class, whose objects their owners' rows hold. */
    private @com.legend.base.Nullable String mappingOfSource(PureSet set, StoreResolver.Context context,
            StoreResolver.Context in) {
        String classFqn = set.from().fqn();
        List<String> mappings = new ArrayList<>(chainOf(context));
        mappings.add(set.mappingFqn());
        if (context.explicitMapping() != null) {
            mappings.add(context.explicitMapping());
        }
        if (context.runtimeFqn() != null) {
            ctx.findRuntime(context.runtimeFqn()).ifPresent(rt -> mappings.addAll(rt.mappings()));
        }
        return mappings.stream().noneMatch(m -> binds(m, classFqn)) ? null : dispatch(in, classFqn);
    }

    /** Whether the object {@code property} of {@code classFqn} leads to is held in its owner's row; so is any of an
     *  owner that has no set of its own. Not of a class mapped in Pure, whose source tells. */
    boolean embeds(String mappingFqn, String classFqn, String property, StoreResolver.Context context) {
        if (unionWithPure(mappingFqn, classFqn)) {
            return false;
        }
        MappingDefinition.ClassBinding set = findSet(ctx.findMapping(mappingFqn).orElseThrow(), classFqn, null);
        return set == null || !mapsFromAClass(set) && Substitution.embeddedPartialOf(
                get(mappingFqn, classFqn, context).bindings().get(property)) != null;
    }

    /** Whether {@code set} is a model-to-model one, which maps from a class. */
    private boolean mapsFromAClass(MappingDefinition.@com.legend.base.Nullable ClassBinding set) {
        if (!(set instanceof MappingDefinition.ClassBinding.Pure)) {
            return false;
        }
        List<TypedSpec> body = specs.compile(realizing(set)).body();
        return body.get(body.size() - 1) instanceof TypedMap map
                && Type.relationSchema(map.source().info().type()) == null
                && Type.asClassType(map.source().info().type()) instanceof Type.ClassType;
    }

    /** The one function that realizes {@code set}. */
    private TypedFunction realizing(MappingDefinition.ClassBinding set) {
        List<TypedFunction> fns = ctx.findFunction(set.functionFqn());
        if (fns.size() != 1) {
            throw new IllegalStateException("resolver bug: realizing function '" + set.functionFqn() + "' for class '"
                    + set.classFqn() + "' has " + fns.size() + " overloads; synthesized FQNs are unique");
        }
        return fns.get(0);
    }

    /** The mapping in which a set of {@code mappingFqn} reads {@code from}, the class it maps from. Under a chain of
     *  mappings that is the chain's next one after the set's, as legend-engine reads each in the next. Where there is
     *  none, or it does not bind the class, it is the set's own, which a set of the class {@code itself} never reads
     *  itself in, and else the one the context names for the class. A declared runtime's chain names no other. */
    private String sourceMapping(String from, String mappingFqn, boolean itself, StoreResolver.Context context) {
        if (context.isNone()) {
            return mappingFqn;
        }
        List<String> chain = chainOf(context);
        int next = chain.indexOf(mappingFqn) + 1;
        if (next < chain.size() && binds(chain.get(next), from)) {
            return chain.get(next);
        }
        if (!itself && binds(mappingFqn, from)) {
            return mappingFqn;
        }
        if (next < chain.size() && context.chainMappings() == null) {
            throw new MappingResolutionException("class '" + from + "', which a set of mapping '" + mappingFqn
                    + "' maps from, is not mapped in '" + chain.get(next) + "', the next mapping of the chain runtime '"
                    + context.runtimeFqn() + "' binds", from);
        }
        return dispatch(context, from, itself ? mappingFqn : null);
    }

    /** The url of the JSON connection {@code context} gives {@code classFqn}: its runtime value's, or the declared
     *  runtime's where it is no value; null where it gives none. */
    private @com.legend.base.Nullable String jsonConnection(String classFqn, StoreResolver.Context context) {
        if (context.jsonSources() != null) {
            return context.jsonSources().get(classFqn);
        }
        return ctx.jsonConnections(context.runtimeFqn()).stream().filter(j -> j.className().equals(classFqn))
                .findFirst().map(com.legend.model.JsonModelConnection::url).orElse(null);
    }

    /** The mappings {@code context}'s model store is a chain of: those the query or its runtime value carries, or
     *  those the declared runtime binds where neither says. */
    private List<String> chainOf(StoreResolver.Context context) {
        if (context.chainMappings() != null) {
            return context.chainMappings();
        }
        List<List<String>> chains = ctx.modelChains(context.runtimeFqn());
        if (chains.size() > 1) {
            throw new MappingResolutionException("runtime '" + context.runtimeFqn() + "' binds " + chains.size()
                    + " ModelChainConnections, and a runtime has one: merge their mappings into one",
                    context.runtimeFqn());
        }
        return chains.isEmpty() ? List.of() : chains.get(0);
    }

    /** {@code value}: the source an M2M set maps from here, null for the one it names. */
    private ClassSource build(MappingDefinition mapping, String classFqn,
            MappingDefinition.@com.legend.base.Nullable ClassBinding binding,
            StoreResolver.Context context, @com.legend.base.Nullable ClassSource value) {
        String mappingFqn = mapping.qualifiedName();
        if (binding == null) {
            // MIXED-KIND UNION (route b, XSTORE_LEG design note): a union
            // with a Pure (M2M) member has no eager synthesis — the member
            // list rides the normalized model and the arms build HERE, per
            // member, over composed ClassSources (a member's own miss is refused in findSet).
            List<String> mixed = ctx.mixedUnionMembers(mappingFqn, classFqn);
            if (mixed != null) {
                return mixedUnionSource(mappingFqn, classFqn, mixed, context);
            }
            // JSON SOURCE FRAME (XStore §1): an unmapped class carried by a
            // JsonModelConnection in the execution context realizes as its
            // payload's data: source relation — the class declaration is the
            // schema.
            String jsonUrl = jsonConnection(classFqn, context);
            if (jsonUrl != null && withheld(List.of(mappingFqn), classFqn).isEmpty()) {
                return JsonSourceFrame.frame(ctx, mappingFqn, classFqn,
                        jsonUrl, context);
            }
            @com.legend.base.Nullable Withheld withheld = withheld(List.of(mappingFqn), classFqn).values().stream()
                    .findFirst().orElse(null);
            throw Withheld.refusing(new MappingResolutionException("class '" + classFqn
                    + "' is not mapped in mapping '" + mappingFqn + "'"
                    + (withheld == null ? "" : " (" + withheld.reason() + ")"), classFqn), withheld);
        }

        // an OPERATION with several arms: the binding's FACT names them (the
        // set ids its body concatenates) — the stack builder composes the
        // source from the arms (design §11); nothing reads the body. An
        // inheritance operation with one mapped member is that member's own
        // synthesis and takes the plain path below.
        if (binding instanceof MappingDefinition.ClassBinding.Operation op
                && op.memberSetIds().size() > 1) {
            return stacks.build(mappingFqn, classFqn, mapping, op, context);
        }

        CompiledFunction cf = rowsAsTheirTables(broughtIn(realizing(binding), dated(classFqn)));

        // The terminal contract: a single-statement body whose last statement
        // is map(pipeline, row | ^Class(...)). Anything else is a normalizer
        // contract violation — the H1 census guarantees these bodies compile,
        // and the normalizer emits exactly this shape.
        TypedSpec last = cf.body().get(cf.body().size() - 1);
        if (!(last instanceof TypedMap map)) {
            throw new IllegalStateException("resolver bug: mapping body terminal for '"
                    + classFqn + "' in '" + mappingFqn + "' is "
                    + last.getClass().getSimpleName() + ", expected TypedMap"
                    + " (normalizer contract: pipeline -> map(row|^Class(...)))");
        }
        TypedLambda mapper = map.mapper();
        TypedSpec mapperBody = mapper.body().get(mapper.body().size() - 1);
        if (!(mapperBody instanceof TypedNewInstance ctor)
                || mapper.parameters().size() != 1) {
            throw new IllegalStateException("resolver bug: map terminal for '"
                    + classFqn + "' in '" + mappingFqn + "' is not a 1-param"
                    + " ^Class(...) constructor lambda: "
                    + mapperBody.getClass().getSimpleName());
        }

        TypedSpec pipeline = sealExtentWindows(map.source());
        Type.RelationType rowType = Type.relationSchema(pipeline.info().type());
        if (rowType == null) {
            // A CLASS-typed pipeline is a MODEL-TO-MODEL mapping: the body is
            // getAll(Upstream)->map(src|^Target(...)). Composition is pure
            // β-transitivity (plan H5): resolve the UPSTREAM class through
            // this same mapping (memo + cycle guard ride along), then
            // substitute every $src.prop read with the upstream's binding —
            // the composed table sits over the upstream's own pipeline.
            if (Type.asClassType(pipeline.info().type()) instanceof Type.ClassType src) {
                composedClasses.add(classFqn);
                if (outside.transforms()) {
                    // the stamp (the edition program's step 2): the transforms are the user's Pure -- the filters on
                    // the source extent and each property's expression, with the code of the functions they call --
                    // stamped here, where they are still the mapping's own code, before they are substituted into
                    // the source's rows
                    return composeModelToModel(mappingFqn, classFqn, binding, outsideStore(pipeline), mapper,
                            (TypedNewInstance) outsideStore(ctor), src, context, value);
                }
                return composeModelToModel(mappingFqn, classFqn, binding,
                        pipeline, mapper, ctor, src, context, value);
            }
            throw new IllegalStateException("resolver bug: mapping pipeline for '"
                    + classFqn + "' in '" + mappingFqn + "' types as "
                    + pipeline.info().type().typeName() + ", expected a relation row");
        }

        pipeline = onSubstitutedStores(toNamedSets(pipeline, mapping), mapping.resolvedStores());

        // Binding-table conformance: every ^Class key is a declared property.
        // (Full type/multiplicity conformance is G's guarantee — the body
        // compiled through NewChecker's strict subsumption. This assert
        // catches property-set drift loudly at the extraction seam.)
        Map<String, TypedSpec> bindings = new LinkedHashMap<>();
        for (Map.Entry<String, TypedSpec> e : ctor.properties().entrySet()) {
            // NewChecker is the construction gate: a ctor key that is not a
            // class property can ONLY be a validated mapping-LOCAL property
            // (+id: Integer[1]: COL — owned by the mapping); it binds like
            // any other (XStore predicates read locals through bindings)
            bindings.put(e.getKey(), e.getValue());
        }

        // the engine's resolvePrimaryKey order (RelationalRootForm.primaryKeyColumns, 2026-10-17: the Cypher
        // island's identity, docs/CYPHER_TCK_TO_ZERO_PLAN_2026_10_17.md W2): the mapping's declared ~primaryKey
        // columns first; the root table's PRIMARY KEY flags only when the mapping declares none; never any other
        // column (a class with neither has no identity, which elementId refuses by name)
        List<String> identity = identityOf(binding, classFqn, pipeline, mappingFqn);
        pseudoBindings(bindings, rowType, mapper.parameters().get(0), identity);

        ForeignKeyIdentity.register(bindings, ctor, mapper.parameters().get(0),
                pipeline, rowType, mapping, ctx);

        // SAME-SOURCE SUBTYPE DISPATCH for nav targets (#71, extends
        // family): a subclass mapped over the SAME root table (F[f]
        // extends [e]) contributes stc_<F>___<prop> pseudo-bindings from
        // its OWN ctor fields renamed onto this row — subType(@F).prop
        // casts through associations read them as ordinary leaves (engine
        // golden testExtendsForPropertyMapping.pure result4: the cast is
        // a plain same-row column read). Different-source, slot-reading,
        // or ctor-valued sub bindings stay un-synthesized (loud
        // downstream). Local bindings only — extends is same-mapping.
        Map<String, com.legend.compiler.spec.typed.TypedNavigate>
                stcNavTransplants = new LinkedHashMap<>();
        for (MappingDefinition.ClassBinding cb
                : mapping.bindings().ofClasses(ctx.subtree(classFqn))) {
            ClassSource sub;
            try {
                sub = get(mappingFqn, cb.classFqn(), context);
            } catch (RuntimeException notBuildable) {
                // a broken subclass mapping must not poison the PARENT
                // source — casts to it stay loud at their own read
                continue;
            }
            if (!sameRootTable(sub.pipeline(), pipeline)
                    && !sameRootTableUnderSubstitution(mapping,
                            sub.pipeline(), pipeline)) {
                continue;
            }
            if (!cb.classFqn().equals(classFqn)) {
                castOnParentRows.add(cb.classFqn());
            }
            java.util.Set<String> subSlots =
                    Pipelines.slotAliases(sub.pipeline());
            String pfx = com.legend.model.ClassMapping
                    .subTypeColumnPrefix(cb.classFqn());
            ExprType rowInfo = ExprType.one(rowType);
            var subNavSteps = Pipelines.navSteps(sub.pipeline());
            for (Map.Entry<String, TypedSpec> be : sub.bindings().entrySet()) {
                if (com.legend.model.ClassMapping.isSubTypeColumn(be.getKey())) {
                    continue;
                }
                // ctor-valued (EMBEDDED) sub bindings transplant like any
                // other same-row read when they touch no slot alias — the
                // generic rename below re-roots the ctor's column reads
                // and Substitution's ctor drill serves the cast leaves
                // (#71 single-table hierarchies); slot-reading ctors stay
                // un-synthesized (loud downstream)
                // a CLASS-typed slot read (rating:@Product_Rating on the
                // subclass): the cast hop navigates the SUB's slot — the
                // step TRANSPLANTS into this pipeline under the stc alias
                // (same root table, so its condition reads this row), and
                // the pseudo-binding is an ordinary slot read the demand /
                // SubNav machinery walks. Sibling-reading conditions stay
                // un-synthesized (their aliases don't exist here — loud).
                TypedSpec inner = Pipelines.unwrapToOne(be.getValue());
                if (inner instanceof TypedPropertyAccess spa
                        && spa.source() instanceof TypedVariable spv
                        && spv.name().equals(sub.rowVar())
                        && subNavSteps.containsKey(spa.property())
                        && Type.asClassType(inner.info().type()) instanceof Type.ClassType) {
                    var st = subNavSteps.get(spa.property());
                    java.util.Set<String> siblings =
                            new java.util.LinkedHashSet<>(subSlots);
                    siblings.remove(spa.property());
                    boolean readsSibling = false;
                    for (TypedSpec pb : st.predicate().body()) {
                        for (String sp0 : st.predicate().parameters()) {
                            if (Pipelines.referencesAliasOn(pb, sp0, siblings)) {
                                readsSibling = true;
                            }
                        }
                    }
                    if (!readsSibling) {
                        String stcAlias = pfx + be.getKey();
                        stcNavTransplants.putIfAbsent(stcAlias, st);
                        bindings.putIfAbsent(stcAlias, new TypedPropertyAccess(
                                new TypedVariable(mapper.parameters().get(0),
                                        rowInfo),
                                stcAlias, inner.info()));
                    }
                    continue;
                }
                if (Pipelines.referencesAliasOn(be.getValue(),
                        sub.rowVar(), subSlots)) {
                    continue;
                }
                bindings.putIfAbsent(pfx + be.getKey(),
                        Pipelines.rewriteRowReads(be.getValue(), sub.rowVar(),
                                Map.of(), java.util.Set.of(),
                                v -> new TypedVariable(
                                        mapper.parameters().get(0), rowInfo)));
            }
        }
        for (var tr : stcNavTransplants.entrySet()) {
            var st = tr.getValue();
            pipeline = new com.legend.compiler.spec.typed.TypedNavigate(
                    pipeline, java.util.Optional.of(tr.getKey()), st.target(),
                    st.predicate(), st.form(), pipeline.info());
        }

        // A ~func Relation pipeline may ITSELF be a class query
        // (PersonWithFirmId.all()->filter->project — the relation-family
        // MixedMapping): resolve it recursively with a FRESH resolver
        // instance (own per-resolution state — never the caller's frame)
        // against this same mapping.
        if (anchoredInFlow(pipeline)) {
            var nested = new StoreResolver(links, resolving, specs, outside, served)
                    .resolve(java.util.List.of(pipeline), null, mappingFqn);
            pipeline = nested.get(0);
        }

        ClassSource source = new ClassSource(mappingFqn, classFqn, setIdOf(binding),
                pipeline, mapper.parameters().get(0), bindings, rowType, false, context);
        return withColumns(source, ownKey(binding, pipeline, rowType));
    }

    /** What the {@code document} that a column of {@code table}'s rows holds is found by: the rows' {@code key}, or,
     *  of rows that have none, the column itself, since rows that hold the same document hold the same lists. None
     *  where such rows read the document of anything but a column of their own that holds documents. */
    private static List<Type.Column> foundBy(ClassSource table, List<Type.Column> key, TypedSpec document) {
        if (!key.isEmpty()) {
            return key;
        }
        TypedSpec read = document;
        for (TypedSpec in = null; in != read;) {
            in = read;
            read = Pipelines.unwrapToOne(read instanceof TypedCast as ? as.source() : read);
        }
        return read instanceof TypedPropertyAccess column && column.source() instanceof TypedVariable row
                && row.name().equals(table.rowVar())
                        ? table.rowType().columns().stream().filter(c -> c.name().equals(column.property())
                                && PlatformTypes.isVariant(c.type())).toList()
                        : List.of();
    }

    /** {@code table}, a set's own rows, with a step from each to the object that a column of its holds, a JSON
     *  document: what holds lists of its own is rows as a document's records are, found by the table's {@code key},
     *  or by the document itself ({@link #foundBy}). */
    private ClassSource withColumns(ClassSource table, List<Type.Column> key) {
        record Held(TypedPropertyAccess step, Type.ClassType of, TypedSpec document) {}
        Map<String, Held> columns = new LinkedHashMap<>();
        TypedSpec pipeline = table.pipeline();
        TypedVariable row = new TypedVariable(table.rowVar(), ExprType.one(table.rowType()));
        for (var line : List.copyOf(table.bindings().entrySet())) {
            TypedSpec document = documentIn(line.getValue(), table.rowVar(), table.pipeline());
            List<Type.Column> by = document == null ? List.of() : foundBy(table, key, document);
            if (by.isEmpty() || com.legend.model.ClassMapping.isSubTypeColumn(line.getKey())) {
                continue;
            }
            Type.ClassType of = new Type.ClassType(((TypedNewInstance) Pipelines.unwrapToOne(line.getValue())).classFqn());
            String slot = "u_held_" + line.getKey();
            pipeline = JsonSourceFrame.toColumn(ctx, pipeline, slot, of, JsonSourceFrame.inColumn(table, line.getKey()),
                    by);
            columns.put(line.getKey(), new Held(new TypedPropertyAccess(row, slot, ExprType.one(of)), of,
                    Objects.requireNonNull(document)));
        }
        if (columns.isEmpty()) {
            return table;
        }
        return new ClassSource(table.mappingFqn(), table.classFqn(), table.setId(), pipeline, table.rowVar(),
                new RowReads(table.bindings(), table.rowVar(), table.rowType(), "", (cells, path) -> {
                    Held held = path.isEmpty() ? null : columns.get(path.get(0).property());
                    return held == null ? null : path.size() == 1 ? held.step()
                            : JsonSourceFrame.in(ctx, held.of().fqn(), held.document(), path.subList(1, path.size()));
                }), table.rowType(), false, table.context());
    }

    /** {@code n}, a set's own rows, each step whose line names one set, of a mapping its own does not include, as the
     *  step to that set: it reads the set's rows, a union of one set only the properties of its class. */
    private TypedSpec toNamedSets(TypedSpec n, MappingDefinition mapping) {
        if (n.children().isEmpty() || Type.relationSchema(n.info().type()) == null) {
            return n;
        }
        TypedSpec in = toNamedSets(n.children().get(0), mapping);
        TypedSpec out = in == n.children().get(0) ? n : StackBuilder.rechild0(n, in);
        if (!(out instanceof TypedNavigate step) || step.routes().size() != 1
                || !(step.target() instanceof TypedGetAll all)
                || !(step.routes().get(0).target() instanceof TypedUserCall named)) {
            return out;
        }
        TypedNavigate.Route route = step.routes().get(0);
        MappingDefinition.ClassBinding set = findBindingByFunction(mapping, named.callee().qualifiedName(),
                new LinkedHashSet<>());
        return set == null || set instanceof MappingDefinition.ClassBinding.Operation
                || !set.classFqn().equals(all.classFqn())
                || !(route.rows().children().isEmpty() || viewProjection(route.rows())) ? step
                : new TypedNavigate(step.source(), step.alias(), all.ofSet(setIdOf(set)), route.cond(),
                        step.pairedPredicate(), step.frameName(), step.form(), step.info());
    }

    /** {@code n}, a set's own rows, each table read on the connection of the store the mapping substitutes for its
     *  own ({@code include m[A->B]}): the table is still the one the included mapping names. */
    private static TypedSpec onSubstitutedStores(TypedSpec n, Map<String, String> substitutes) {
        if (substitutes.isEmpty()) {
            return n;
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedTableReference t) {
            return t.onConnectionOf(substitutes.getOrDefault(t.store(), t.store()));
        }
        return n.mapChildren(c -> onSubstitutedStores(c, substitutes));
    }

    private static boolean anchoredInFlow(TypedSpec n) {
        return Anchors.anchoredInFlow(n);
    }

    /**
     * MODEL-TO-MODEL composition (plan H5, scalar slice): the target's
     * binding table substitutes through the upstream class's — a binding
     * {@code fullName: $src.firstName + ' ' + $src.lastName} composes to
     * the upstream's own row expressions, so the result is an ordinary
     * relation-backed {@link ClassSource} and NOTHING downstream knows M2M
     * existed. Association navigation and whole-instance uses of the
     * source are the class-typed slice (H5b) — loud.
     */
    private ClassSource composeModelToModel(String mappingFqn, String classFqn,
            MappingDefinition.ClassBinding binding, TypedSpec pipeline,
            TypedLambda mapper, TypedNewInstance ctor, Type.ClassType srcType,
            StoreResolver.Context context, @com.legend.base.Nullable ClassSource value) {
        // Ops between the extent and the constructor: instance-space
        // FILTERS compose (their predicates substitute through the
        // upstream bindings like everything else); other ops are loud.
        List<TypedFilter> filters = new ArrayList<>();
        TypedSpec cur = pipeline;
        while (!(cur instanceof TypedGetAll)) {
            if (cur instanceof TypedFilter f) {
                filters.add(f);
                cur = f.source();
                continue;
            }
            throw new NotImplementedException(CatalogFeature.M2M_TRANSFORM, "model-to-model pipeline of '"
                    + classFqn + "' in '" + mappingFqn + "' carries a "
                    + cur.getClass().getSimpleName() + " between the source"
                    + " extent and the constructor — not supported yet (H5c)");
        }
        // SELF-SOURCED M2M (Trade FROM Trade — the self-edge leaf idiom,
        // walkM2MChain's rule): the source NEVER re-resolves in this
        // mapping; the upstream layer is named EXCLUDING self.
        boolean selfSourced = srcType.fqn().equals(classFqn)
                || binding.classFqn().equals(srcType.fqn());
        ClassSource inner;
        String document = documentOf(srcType.fqn(), mappingFqn, context);
        if (value != null) {
            if (!ctx.isSubtype(value.classFqn(), srcType.fqn())) {
                throw new NotImplementedException(CatalogFeature.M2M_COMPLEX_PROPERTY, "a value of '" + value.classFqn() + "' handed on to a set of '"
                        + classFqn + "' that maps from '" + srcType.fqn() + "' in '" + mappingFqn
                        + "' — cross-source children are not supported yet");
            }
            inner = value;
        } else {
            inner = get(document != null ? mappingFqn : sourceMapping(srcType.fqn(), mappingFqn, selfSourced, context),
                    srcType.fqn(), document, context);
        }
        String srcVar = mapper.parameters().get(0);
        TypedSpec composedPipeline = inner.pipeline();
        for (int i = filters.size() - 1; i >= 0; i--) {
            TypedLambda lam = filters.get(i).predicate();
            String v = lam.parameters().get(0);
            List<TypedSpec> body = lam.body().stream().map(b ->
                    substituteSourceReads(b, v, inner, classFqn, mappingFqn, false)).toList();
            var fnType = new Type.FunctionType(
                    List.of(new Type.Param(inner.rowType(),
                            Multiplicity.Bounded.ONE)),
                    new Type.Param(Type.Primitive.BOOLEAN,
                            Multiplicity.Bounded.ONE));
            composedPipeline = new TypedFilter(
                    composedPipeline,
                    new TypedLambda(List.of(inner.rowVar()), body,
                            new ExprType(fnType,
                                    Multiplicity.Bounded.ONE)),
                    composedPipeline.info(), TypedFilter.Stamp.NONE /* composed pipeline body */);
        }
        Map<String, TypedSpec> composed = new LinkedHashMap<>();
        List<String> mappedAgain = binding instanceof MappingDefinition.ClassBinding.Pure set
                ? set.mappedAgain() : List.of();
        for (Map.Entry<String, TypedSpec> e : ctor.properties().entrySet()) {
            if (mappedAgain.contains(e.getKey())) {
                composed.put(e.getKey(), new TypedRefusal(e.getKey(), classFqn, new NotImplementedException(
                        CatalogFeature.M2M_TRANSFORM,
                        "its model-to-model set in '" + mappingFqn + "' maps it by more than one line, whose values"
                                + " together are the property's"), e.getValue().info()));
                continue;
            }
            if (readsUnmapped(e.getValue(), srcVar, inner)) {
                continue;   // as unmapped as the property it passes on
            }
            // a key that is NOT a class property is a mapping-LOCAL (+prop)
            // binding (the XStore assoc-key idiom): the normalizer emits it
            // with the isLocal KeyExpression and NewChecker types it by its
            // own value — unknown NON-local keys were already rejected at
            // NORMALIZE (synthM2M's deep property check), so it composes
            // as an extra binding column here.
            try {
                composed.put(e.getKey(), substituteSourceReads(e.getValue(),
                        srcVar, inner, classFqn, mappingFqn));
            } catch (NotImplementedException wall) {
                // refused where a query reads the property: one no query
                // reads must not sink the class's others
                composed.put(e.getKey(), new TypedRefusal(e.getKey(), classFqn, wall, e.getValue().info()));
            }
        }
        // audit 24 F4: the composition's FRAME IDENTITY — the deep source
        // class (jsonSources key); two sets sharing it share the frame
        return new ClassSource(mappingFqn, classFqn, setIdOf(binding),
                composedPipeline, inner.rowVar(), composed, inner.rowType(),
                inner, inner.merged(), context);
    }

    /** Whether {@code transform} passes on, as it is, a stored property of the source that the source's own mapping
     *  leaves out. */
    private boolean readsUnmapped(TypedSpec transform, String srcVar, ClassSource inner) {
        return transform instanceof TypedPropertyAccess pa
                && pa.source() instanceof TypedVariable v && v.name().equals(srcVar)
                && !inner.bindings().containsKey(pa.property())
                && ctx.findAssociationOf(inner.classFqn(), pa.property()).isEmpty()
                && ctx.findProperty(inner.classFqn(), pa.property()).orElse(null)
                        instanceof com.legend.compiler.element.Property.Stored;
    }

    /**
     * β-substitute {@code $src.prop} reads with the upstream's bindings.
     * Closed vocabulary with a LOUD default — a node this rewriter does not
     * know is a normalizer contract change, never silent.
     */
    private TypedSpec substituteSourceReads(TypedSpec n, String srcVar,
            ClassSource inner, String classFqn, String mappingFqn) {
        return substituteSourceReads(n, srcVar, inner, classFqn, mappingFqn, true);
    }

    private TypedSpec substituteSourceReads(TypedSpec n, String srcVar,
            ClassSource inner, String classFqn, String mappingFqn,
            boolean bindingPosition) {
        if (n instanceof TypedRefusal) {
            // a refused property reads no source: it stays itself, refused where a query reads it
            return n;
        }
        if (n instanceof TypedPropertyAccess pa
                && pa.source() instanceof TypedVariable v
                && v.name().equals(srcVar)) {
            TypedSpec bound = inner.bindings().get(pa.property());
            if (bound == null) {
                // An ASSOCIATION property of the source class: in BINDING
                // position the read becomes a SOURCE-NAV MARKER — the access
                // re-pointed at the composed row var, source-class-typed —
                // consumed only by the GRAPH-CHILD path (address:
                // $src.rawAddresses fans out as a correlated child). A read
                // THROUGH the association ($src.boss.age) stays loud: it
                // would need a scalar join this composition cannot emit.
                if (bindingPosition
                        && ctx.findAssociationOf(inner.classFqn(), pa.property()).isPresent()) {
                    return new TypedPropertyAccess(
                            new TypedVariable(
                                    inner.rowVar(),
                                    ExprType.one(
                                            new Type
                                                    .ClassType(inner.classFqn()))),
                            pa.property(), pa.info());
                }
                boolean association = ctx.findAssociationOf(inner.classFqn(), pa.property()).isPresent();
                CatalogFeature feature = transformOver(pa);
                throw new NotImplementedException(feature, "model-to-model binding of '"
                        + classFqn + "' in '" + mappingFqn + "' navigates '$"
                        + srcVar + "." + pa.property() + "' — "
                        + (association ? "an association of source class '" + inner.classFqn()
                                        + "' read inside an expression"
                                : "a property of source class '" + inner.classFqn() + "' its own mapping leaves out")
                        + " is not supported yet (H5b)");
            }
            return bound;
        }
        return switch (n) {
            case TypedVariable v
                    when v.name().equals(srcVar) -> {
                // WHOLE-SOURCE instance in BINDING position
                // (trader[trader_set]: $src): the SAME source row seen
                // through another set — re-point at the composed row var,
                // SOURCE-CLASS-typed (the assoc-marker discipline); sole
                // consumer is the graph-child path (wholeSrcChild), every
                // query-position read stays loud downstream.
                if (bindingPosition) {
                    yield new TypedVariable(inner.rowVar(),
                            ExprType.one(new Type.ClassType(inner.classFqn())));
                }
                throw new NotImplementedException(CatalogFeature.M2M_TRANSFORM, "model-to-model binding of '"
                        + classFqn + "' uses the whole source instance '$"
                        + srcVar + "' — not supported yet (H5b)");
            }
            case TypedVariable v -> v;
            // ^Target($src.prop): the M2M CAST — substitute within its
            // source; the cast survives as a CLASS-TYPED binding (read
            // sites give it graph-child / H4 stories, never silent SQL).
            case TypedNewInstanceCast nic ->
                    new TypedNewInstanceCast(
                            nic.classFqn(),
                            substituteSourceReads(nic.source(), srcVar, inner,
                                    classFqn, mappingFqn, bindingPosition),
                            nic.info(), nic.targetSetId());
            // a LEAF read through the MILESTONED step keeps binding
            // position (the marker chain: PropertyAccess over
            // MilestonedAccess over the source marker — the graph
            // child's primitive-array arm consumes it); ordinary
            // chains still query-position their sources
            case TypedPropertyAccess pa ->
                    new TypedPropertyAccess(
                            substituteSourceReads(pa.source(), srcVar, inner,
                                    classFqn, mappingFqn,
                                    bindingPosition && pa.source()
                                            instanceof com.legend.compiler
                                                    .spec.typed
                                                    .TypedMilestonedAccess),
                            pa.property(), pa.info());
            // a MILESTONED property access ($src.product(%d)) is a
            // property step with temporal arguments — source and dates
            // substitute independently, the step survives verbatim
            // BINDING position passes THROUGH the milestoned step: a
            // top-level $src.<generatedNav>(…) binding composes as the
            // source-class MARKER under the temporal step (the graph-
            // child channel's shape); query-position chains still
            // arrive with false from the enclosing access arm.
            case com.legend.compiler.spec.typed.TypedMilestonedAccess ma ->
                    new com.legend.compiler.spec.typed.TypedMilestonedAccess(
                            substituteSourceReads(ma.source(), srcVar, inner,
                                    classFqn, mappingFqn, bindingPosition),
                            ma.property(),
                            ma.dates().stream().map(d -> substituteSourceReads(
                                    d, srcVar, inner, classFqn, mappingFqn,
                                    false)).toList(),
                            ma.sweep(), ma.info());
            case TypedNativeCall c ->
                    c.withChildren(c.args().stream().map(a -> DocumentInstance.usedIn(c, substituteSourceReads(a,
                                    srcVar, inner, classFqn, mappingFqn, false))).toList());
            case TypedCollection c -> c.withChildren(c.elements().stream().map(a -> DocumentInstance.usedIn(c,
                                    substituteSourceReads(a, srcVar, inner, classFqn, mappingFqn, false))).toList());
            case TypedIf i ->
                    new TypedIf(
                            substituteSourceReads(i.condition(), srcVar, inner,
                                    classFqn, mappingFqn, false),
                            DocumentInstance.usedIn(i, substituteSourceReads(i.thenBranch(), srcVar, inner,
                                    classFqn, mappingFqn, false)),
                            i.elseBranch().map(e2 -> DocumentInstance.usedIn(i, substituteSourceReads(e2,
                                    srcVar, inner, classFqn, mappingFqn, false))),
                            i.info());
            case TypedUserCall call -> throw notComposed(
                    com.legend.model.DerivedPropertyNames.split(call.callee().qualifiedName()) != null
                            ? CatalogFeature.M2M_DERIVED_SOURCE_PROPERTY : CatalogFeature.M2M_TRANSFORM, n);
            case TypedMap m -> {
                overNoList(m, srcVar);
                yield new TypedMap(
                        substituteSourceReads(m.source(), srcVar, inner,
                                classFqn, mappingFqn, false),
                        (TypedLambda) substituteSourceReads(m.mapper(), srcVar, inner,
                                classFqn, mappingFqn, false),
                        m.info());
            }
            case TypedLambda l -> {
                if (l.parameters().contains(srcVar)) {
                    yield l;   // shadowing: substitution stops (capture rule)
                }
                // CAPTURE guard (audit F2): a lambda parameter named like
                // the UPSTREAM row var would capture the substituted
                // binding's row reads — loud, never silently mis-scoped.
                if (l.parameters().contains(inner.rowVar())
                        && readsVar(l, srcVar)) {
                    throw new NotImplementedException(CatalogFeature.M2M_TRANSFORM, "model-to-model binding of '"
                            + classFqn + "' in '" + mappingFqn + "' has a lambda"
                            + " parameter named '" + inner.rowVar() + "' shadowing"
                            + " the upstream mapping's row variable — rename the"
                            + " parameter");
                }
                yield new TypedLambda(l.parameters(),
                        l.body().stream().map(b -> DocumentInstance.usedIn(l, substituteSourceReads(b,
                                srcVar, inner, classFqn, mappingFqn, false))).toList(),
                        l.info());
            }
            case TypedCString ignored -> n;
            case TypedCInteger ignored -> n;
            case TypedCFloat ignored -> n;
            case TypedCDecimal ignored -> n;
            case TypedCBoolean ignored -> n;
            case TypedCDate ignored -> n;
            case com.legend.compiler.spec.typed.TypedCTime ignored -> n;
            case TypedEnumValue ignored -> n;
            case TypedNewInstance ignored -> throw notComposed(CatalogFeature.M2M_TARGET_INSTANTIATION, n);
            default -> throw notComposed(CatalogFeature.M2M_TRANSFORM, n);
        };
    }

    /** {@code map}, refused unless it makes one value of one value and reads no list of the source's: the join that
     *  reads a list has multiplied the rows, so the map read in place would be worked out once for each value. */
    private static void overNoList(TypedMap map, String srcVar) {
        if (map.info().multiplicity().isMany() || map.source().info().multiplicity().isMany()
                || map.anyNode(r -> r instanceof TypedPropertyAccess && r.info().multiplicity().isMany()
                        && readsVar(r, srcVar))) {
            throw notComposed(CatalogFeature.M2M_TRANSFORM_OVER_TO_MANY, map);
        }
    }

    /** The refusal of a model-to-model transform that holds {@code n}, a node lite does not compose one over yet. */
    private static NotImplementedException notComposed(CatalogFeature feature, TypedSpec n) {
        return new NotImplementedException(feature, "model-to-model binding node " + n.getClass().getSimpleName()
                + " is not substitutable yet (H5 vocabulary)");
    }

    /** The feature a transform that reads {@code read} is of: legend-engine's catalog holds one over a to-many apart. */
    private static CatalogFeature transformOver(TypedSpec read) {
        return read.info().multiplicity().isMany()
                ? CatalogFeature.M2M_TRANSFORM_OVER_TO_MANY : CatalogFeature.M2M_TRANSFORM;
    }

    /** The feature a class-typed model-to-model property is of: the source's object passed on as it is, or mapped to
     *  another class by that class's set. */
    static CatalogFeature classProperty(@com.legend.base.Nullable TypedNewInstanceCast cast) {
        return cast == null || cast.source().info().type().equals(cast.info().type())
                ? CatalogFeature.M2M_COMPLEX_PROPERTY : CatalogFeature.M2M_NESTED_SET;
    }

    /** Whether any {@code $var} read occurs in {@code n}'s subtree. */
    private static boolean readsVar(TypedSpec n, String var) {
        return com.legend.compiler.spec.typed.VarUse.reads(n, var);
    }

    /**
     * Whether {@code mappingFqn} (or its includes) binds {@code classFqn} —
     * the runtime-dispatch probe: a multi-mapping runtime picks the ONE
     * candidate that binds the fetched class. Never throws (a multi-set-ID
     * binding still counts as "binds", and so does a set lite cannot write;
     * the loud path is {@link #get}).
     */
    public boolean binds(String mappingFqn, String classFqn) {
        return ctx.findMapping(mappingFqn)
                .map(m -> bindsIn(m, classFqn, new LinkedHashSet<>()))
                .orElse(false);
    }

    private boolean bindsIn(MappingDefinition mapping, String classFqn,
                            LinkedHashSet<String> visited) {
        if (!visited.add(mapping.qualifiedName())) {
            return false;
        }
        if (!mapping.bindings().ofClass(classFqn).isEmpty() || mapping.facts().withheld().contains(classFqn)) {
            return true;
        }
        for (MappingInclude inc : mapping.includes()) {
            MappingDefinition inner = ctx.findMapping(inc.mappingPath()).orElseThrow(() ->
                    new MappingResolutionException("mapping '" + mapping.qualifiedName()
                            + "' includes unknown mapping '" + inc.mappingPath()
                            + "' (a silently-unresolved include hid class bindings)"));
            if (bindsIn(inner, classFqn, visited)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The class binding within {@code mapping} or its includes: hits are
     * collected across the WHOLE include closure — a class bound by two
     * included mappings is a loud ambiguity (real Legend errors on
     * duplicate class mappings), never a silent depth-first pick. A local
     * binding shadows included ones (checked first, include semantics).
     * Multi-set-ID within one mapping is a legal-but-unbuilt feature (H5).
     */
    /** As {@link #sameRootTable}, but stores equated through the mapping's
     * include-closure STORE SUBSTITUTIONS ({@code include m[db->MyDb]}):
     * the included set's pipeline keeps the ORIGINAL store name while a
     * local subclass extends it against the substituted one — same
     * physical table, two spellings of the store. */
    private boolean sameRootTableUnderSubstitution(MappingDefinition mapping,
            TypedSpec a, TypedSpec b) {
        var ra = rootTableOf(a);
        var rb = rootTableOf(b);
        if (ra == null || rb == null || !ra.table().equals(rb.table())) {
            return false;
        }
        java.util.LinkedHashSet<String> visited = new java.util.LinkedHashSet<>();
        java.util.ArrayDeque<MappingDefinition> work = new java.util.ArrayDeque<>();
        work.add(mapping);
        while (!work.isEmpty()) {
            MappingDefinition m = work.poll();
            if (!visited.add(m.qualifiedName())) {
                continue;
            }
            for (MappingInclude inc : m.includes()) {
                for (MappingInclude.StoreSubstitution sub
                        : inc.substitutions()) {
                    if ((sub.originalStore().equals(ra.store())
                                && sub.replacementStore().equals(rb.store()))
                            || (sub.originalStore().equals(rb.store())
                                && sub.replacementStore().equals(ra.store()))) {
                        return true;
                    }
                }
                ctx.findMapping(inc.mappingPath()).ifPresent(work::add);
            }
        }
        return false;
    }

    /** Whether a source built so far reads {@code subclass}'s properties on a superclass's own rows: a cast there reads
     *  them on every row, the subclass's or not. */
    boolean castsOnParentRows(String subclass) {
        return castOnParentRows.contains(subclass);
    }

    /** Both pipelines scan the SAME leftmost physical table. */
    private static boolean sameRootTable(TypedSpec a, TypedSpec b) {
        com.legend.compiler.spec.typed.TypedTableReference ra = rootTableOf(a);
        com.legend.compiler.spec.typed.TypedTableReference rb = rootTableOf(b);
        return ra != null && rb != null
                && ra.store().equals(rb.store())
                && ra.table().equals(rb.table());
    }

    /** The class source with its ROOT table identity standing for a planned
     * frame's CTE (rung 12): the first table reference of the pipeline, the
     * rest of the pipeline untouched. */
    /** A PLAIN pipeline (rung 12): mapping filters over ONE table — no join
     * step, no union, no view root, no groupBy — the shape a planned frame's
     * root rows can stand in for whole. */
    static boolean plainPipeline(TypedSpec pipeline) {
        return plainRoot(pipeline) != null;
    }

    private static com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedTableReference
            plainRoot(TypedSpec pipeline) {
        TypedSpec p = pipeline;
        while (p instanceof TypedFilter f) {
            p = f.source();
        }
        return p instanceof com.legend.compiler.spec.typed.TypedTableReference tr ? tr : null;
    }

    /** The same class source whose pipeline IS a planned frame's CTE (rung 12):
     * the frame's rows already passed the mapping filters, so the pipeline is
     * the table reference alone, redirected to the frame — the bindings read
     * the same columns. Loud when the pipeline is not plain: the executor
     * plans a class frame only for {@link #plainPipeline} sources. */
    static ClassSource withRootFrame(ClassSource cs, String frame) {
        var tr = plainRoot(cs.pipeline());
        if (tr == null) {
            throw new IllegalStateException("rung 12: planned class frame '" + frame
                    + "' over a non-plain pipeline of " + cs.classFqn() + " in " + cs.mappingFqn());
        }
        return new ClassSource(cs.mappingFqn(), cs.classFqn(), cs.setId(), tr.withFrame(frame),
                cs.rowVar(), cs.bindings(), cs.rowType(), cs.over(),
                cs.composedPrefix(), cs.castGate(), cs.merged(), cs.context());
    }

    static com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedTableReference
            rootTableOf(TypedSpec n) {
        if (n instanceof com.legend.compiler.spec.typed.TypedTableReference tr) {
            return tr;
        }
        for (TypedSpec c : n.children()) {
            var r = rootTableOf(c);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private MappingDefinition.@com.legend.base.Nullable ClassBinding findBinding(MappingDefinition mapping,
                                                       String classFqn,
                                                       LinkedHashSet<String> visited) {
        return findBinding(mapping, classFqn, null, visited);
    }

    /** {@code setId} non-null = H5 SET-ID DISPATCH: a route naming a set
     * resolves to THAT set's binding, root-ness irrelevant. Null = the
     * class-level lookup: the ROOT binding wins among a class's set
     * bindings (engine .all() = root only); a rootless multi-set class
     * yields no class-level binding (the normalizer's implicit-union
     * poison explains the 0-binder error). */
    MappingDefinition.@com.legend.base.Nullable ClassBinding findBinding(MappingDefinition mapping,
                                                       String classFqn,
                                                       @com.legend.base.Nullable String setId,
                                                       LinkedHashSet<String> visited) {
        Answer found = answer(mapping, classFqn, setId, visited);
        return found == null ? null : found.binding();
    }

    /** What {@link #findBinding} finds: the binding of the set it looks for, null where that set is withheld, so that
     *  no other is taken for it. */
    private record Answer(MappingDefinition.@com.legend.base.Nullable ClassBinding binding) {
    }

    private @com.legend.base.Nullable Answer answer(MappingDefinition mapping, String classFqn,
            @com.legend.base.Nullable String setId, LinkedHashSet<String> visited) {
        if (setId == null && mapping.facts().withheld().contains(classFqn)) {
            return new Answer(null);
        }
        MappingDefinition.ClassBinding own = ownBinding(mapping, classFqn, setId);
        // the mapping's own binding beats every include's (the engine's
        // rootClassMappingByClass: includes' answers first, then own,
        // the LAST root wins — clean-sheet homework R1); duplicate set
        // ids across a closure are rejected at Phase E (R5), as the
        // engine's compiler rejects them
        if (own != null && written(own)) {
            return new Answer(own);
        }
        // a class whose own root is not written has none; a set asked for by its id may be an included mapping's too
        if (own != null && setId == null) {
            return new Answer(null);
        }
        visited.add(mapping.qualifiedName());
        // R1 among the includes: each include answers with its own rule
        // (own beats its includes'); the LATER include beats the earlier.
        // A class mapped in two included mappings is legal in the engine;
        // the old "ambiguously mapped" wall here was ours alone.
        Answer last = null;
        for (MappingInclude inc : mapping.includes()) {
            if (visited.contains(inc.mappingPath())) {
                continue;
            }
            MappingDefinition inner = ctx.findMapping(inc.mappingPath()).orElseThrow(() ->
                    new MappingResolutionException("mapping '" + mapping.qualifiedName()
                            + "' includes unknown mapping '" + inc.mappingPath() + "'"));
            Answer found = answer(inner, classFqn, setId, visited);
            if (found != null) {
                last = found;
            }
        }
        return last;
    }

    /** The binding {@code mapping} itself has for the set {@code setId}, or for the class where that is null: its root's
     *  or its only set's. Null where it has none. */
    private MappingDefinition.@com.legend.base.Nullable ClassBinding ownBinding(MappingDefinition mapping,
            String classFqn, @com.legend.base.Nullable String setId) {
        List<MappingDefinition.ClassBinding> local = new ArrayList<>();
        for (MappingDefinition.ClassBinding cb : mapping.bindings().ofClass(classFqn)) {
            if (setId == null || setId.equals(com.legend.model.SetId.of(cb))) {
                local.add(cb);
            }
        }
        if (setId == null && local.size() > 1) {
            // an AggregationAware main's VIEWS are sets the ROUTER picks by
            // id (AggregationAwareRouting) — never class-level candidates
            // (engine: .all() is the main set; a view is a rewrite target)
            java.util.Set<String> viewIds = new java.util.HashSet<>();
            for (MappingDefinition.ClassBinding cb : local) {
                if (cb instanceof MappingDefinition.ClassBinding.Relational rb) {
                    for (var v : rb.aggregateViews()) {
                        viewIds.add(v.setId());
                    }
                }
            }
            if (!viewIds.isEmpty()) {
                local = local.stream()
                        .filter(cb -> cb.setId() == null || !viewIds.contains(cb.setId()))
                        .toList();
            }
        }
        if (setId == null && local.size() > 1) {
            List<MappingDefinition.ClassBinding> roots = local.stream()
                    .filter(MappingDefinition.ClassBinding::root).toList();
            if (roots.size() == 1) {
                local = roots;
            } else if (roots.isEmpty()) {
                local = List.of();   // rootless multi-set: 0-binder + poison
            } else {
                throw new MappingResolutionException("class '" + classFqn
                        + "' has " + roots.size() + " ROOT set bindings in"
                        + " mapping '" + mapping.qualifiedName() + "'",
                        classFqn);
            }
        }
        return local.size() == 1 ? local.get(0) : null;
    }

    /** Per-class dispatch: the runtime candidate that BINDS the class wins. */
    String dispatch(StoreResolver.Context context, String classFqn) {
        return dispatch(context, classFqn, null);
    }

    /** {@code exclude} non-null names a mapping the dispatch must NOT
     * pick — a SELF-SOURCED M2M's upstream layer (composeModelToModel). */
    private String dispatch(StoreResolver.Context context, String classFqn,
            @com.legend.base.Nullable String exclude) {
        String explicitMapping = context.explicitMapping();
        String runtimeFqn = context.runtimeFqn();
        List<String> chainMappings = context.chainMappings() == null ? List.of() : context.chainMappings();
        if (explicitMapping != null) {
            // MAPPING CHAIN (XStore leg slice 1): a class the explicit
            // mapping does NOT bind resolves through the runtime value's
            // ModelChainConnection mappings — the M2M ~src route (engine:
            // the ModelStore's connection IS another mapping). Exactly-one
            // binder, loud otherwise; no chain = the explicit mapping's
            // own downstream wall stays.
            if (!chainMappings.isEmpty()
                    && (!binds(explicitMapping, classFqn)
                            || explicitMapping.equals(exclude))) {
                List<String> chainBinders = chainMappings.stream()
                        .distinct()
                        .filter(m -> !m.equals(exclude) && binds(m, classFqn))
                        .toList();
                if (chainBinders.size() == 1) {
                    return chainBinders.get(0);
                }
                throw new MappingResolutionException("class '" + classFqn
                        + "' is not mapped in '" + explicitMapping
                        + "' and its ModelChainConnection "
                        + chainMappings + " has "
                        + chainBinders.size() + " binders — chain dispatch"
                        + " needs exactly one", classFqn);
            }
            if (!explicitMapping.equals(exclude)) {
                return explicitMapping;
            }
            // the EXCLUDED explicit mapping (self-sourced M2M upstream)
            // with no chain: fall through to the runtime candidates
            if (runtimeFqn == null) {
                throw new MappingResolutionException("self-sourced class '"
                        + classFqn + "' needs an upstream layer, but the"
                        + " context names only mapping '" + explicitMapping
                        + "' (no runtime candidate set)", classFqn);
            }
        }
        // NO explicit mapping but a CHAIN channel (query-side
        // withChainedMappings->from(rt), or a ModelChainConnection-only
        // runtime): the chain mappings ARE the dispatch candidates —
        // engine semantics, same exactly-one rule as the explicit arm
        // (slice-1 job 1: this arm existed only behind an explicit
        // mapping, so runtime-only chains fell to the ambient
        // candidate list).
        if (explicitMapping == null && !chainMappings.isEmpty()) {
            List<String> chainBinders = chainMappings.stream()
                    .distinct()
                    .filter(m -> !m.equals(exclude) && binds(m, classFqn))
                    .toList();
            if (chainBinders.size() == 1) {
                return chainBinders.get(0);
            }
            throw new MappingResolutionException("class '" + classFqn
                    + "' chain dispatch over " + chainMappings + " has "
                    + chainBinders.size() + " binders — needs exactly one",
                    classFqn);
        }
        // NO explicit mapping, NO chain: dispatch by the DECLARED
        // runtime's mapping list — a model-declared Runtime naming its
        // mappings is real engine API (the unit fixtures' test::
        // TestRuntime). The HARNESS compensation is gone regardless:
        // the corpus overlay runtime (rcorpus::Rt) now declares an
        // EMPTY mapping list (slice-1 job 1 — every corpus consumer
        // threads the call site's own mapping), so a corpus query
        // landing here walls loudly on zero candidates.
        com.legend.model.RuntimeDefinition rt = ctx.findRuntime(runtimeFqn).orElseThrow(() ->
                new MappingResolutionException(runtimeFqn != null && ctx.findDeployment(runtimeFqn).isPresent()
                        ? "the class '" + classFqn + "' is read through a mapping, and the query names none: the"
                                + " deployment '" + runtimeFqn + "' holds tables, not a model"
                        : "unknown runtime '" + runtimeFqn + "'", runtimeFqn));
        List<String> binders = rt.mappings().stream()
                .distinct()   // a runtime listing a mapping twice is not ambiguity
                .filter(m -> !m.equals(exclude) && binds(m, classFqn))
                .toList();
        if (binders.size() != 1) {
            // A 2-binder error is ambiguity, not poisoning.
            java.util.Map<String, Withheld> withheld = binders.isEmpty() ? withheld(rt.mappings(), classFqn)
                    : java.util.Map.of();
            if (binders.isEmpty() && withheld.isEmpty() && !rt.mappings().isEmpty()
                    && jsonConnection(classFqn, context) != null) {
                return rt.mappings().get(0);   // the runtime gives the class itself, whichever mapping is asked
            }
            StringBuilder why = new StringBuilder();
            withheld.forEach((mapping, by) -> why.append("; '").append(mapping)
                    .append("' failed to normalize this class: ").append(by.reason()));
            throw Withheld.refusing(new MappingResolutionException("runtime '" + runtimeFqn
                    + "' has " + binders.size() + " mappings binding class '"
                    + classFqn + "' (of " + rt.mappings().size()
                    + " candidates); class-query dispatch needs exactly one" + why,
                    classFqn), withheld.values().stream().findFirst().orElse(null));
        }
        return binders.get(0);
    }

    /** Why {@code classFqn}'s set in {@code mappings}, or in a mapping they include, failed to build (a tolerant
     *  build's record), by mapping; empty where none did. */
    private java.util.Map<String, Withheld> withheld(List<String> mappings, String classFqn) {
        java.util.Map<String, Withheld> out = new LinkedHashMap<>();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>(mappings);
        while (!queue.isEmpty()) {
            String m = queue.poll();
            if (!seen.add(m)) {
                continue;
            }
            Withheld recorded = ctx.mappingPoison(m, classFqn).orElse(null);
            MappingDefinition mapping = ctx.findMapping(m).orElse(null);
            MappingDefinition.ClassBinding own = mapping == null ? null : ownBinding(mapping, classFqn, null);
            Withheld unwritten = own == null ? null : unwritten(own);
            if (recorded != null || unwritten != null) {
                out.put(m, recorded == null ? unwritten : unwritten == null ? recorded : unwritten.and(recorded));
            }
            if (mapping != null) {
                mapping.includes().forEach(inc -> queue.add(inc.mappingPath()));
            }
        }
        return out;
    }
}
