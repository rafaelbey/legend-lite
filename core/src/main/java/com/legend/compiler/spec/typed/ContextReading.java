// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.platform.Feature;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.error.NotImplementedException;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * The body of {@link ExecutionContext.Reader#read}: the ONE place that knows
 * the shape of the engine's runtime classes ({@code connectionStores},
 * {@code connection}, {@code mappings}, {@code testDataSetupSqls},
 * {@code testDataSetupCsv}, {@code quoteIdentifiers}, {@code timeZone},
 * {@code type}, {@code element}, {@code url}) — over a typed value, a
 * let-bound variable (chased through {@code bind}) or a helper call's raw
 * body (through {@code overloads}, nested helpers depth-capped; the model
 * connections are read off the value alone, its helpers inlined).
 * Package-private: readers are minted through {@link ExecutionContext#reader()}.
 */
final class ContextReading {
    private final Function<String, List<com.legend.compiler.element.TypedFunction>> overloads;
    private final UnaryOperator<TypedSpec> bind;
    private final Function<TypedCopyInstance, @com.legend.base.Nullable String> dbOfCopy;
    private final Predicate<String> declaresModelConnection;

    ContextReading(Function<String, List<com.legend.compiler.element.TypedFunction>> overloads,
            UnaryOperator<TypedSpec> bind,
            Function<TypedCopyInstance, @com.legend.base.Nullable String> dbOfCopy,
            Predicate<String> declaresModelConnection) {
        this.overloads = overloads;
        this.bind = bind;
        this.dbOfCopy = dbOfCopy;
        this.declaresModelConnection = declaresModelConnection;
    }

    /** A helper's raw body by name: the first overload with one (the setups' rule; the database type reads every
     *  overload of the call's arity). */
    private Optional<List<ValueSpecification>> fnBody(String fqn) {
        return overloads.apply(fqn).stream().map(com.legend.compiler.element.TypedFunction::statements)
                .filter(Optional::isPresent).map(Optional::get).findFirst();
    }

    ExecutionContext read(Optional<TypedPackageableRef> mapping,
            @com.legend.base.Nullable TypedSpec runtimeArg) {
        if (runtimeArg == null) {
            return ExecutionContext.of(mapping, Optional.empty());
        }
        Optional<TypedPackageableRef> declared = declared(runtimeArg);
        if (declared.isPresent()) {
            return ExecutionContext.of(mapping, declared);
        }
        scope(runtimeArg, java.util.Set.of());
        scoped.add(runtimeArg);
        List<String> sql = new ArrayList<>();
        List<ExecutionContext.CsvSetup> csv = new ArrayList<>();
        collectSetups(runtimeArg, sql, csv, null);
        TypedNewInstance conn = connectionInstance(runtimeArg);
        boolean open = mayHold(runtimeArg);
        return new ExecutionContext(mapping, Optional.empty(), open ? null : List.of(), open ? null : Map.of(), sql, csv,
                timeZone(runtimeArg),
                conn != null ? typeOf(conn) : helperDatabaseType(runtimeArg),
                false, List.of(), postProcessors(runtimeArg),
                java.util.Set.of());
    }

    /** The declared runtime {@code runtime} is: named itself, or by its value ({@code model::RT.runtimeValue}). */
    Optional<TypedPackageableRef> declared(TypedSpec runtime) {
        TypedSpec v = peel(runtime, this::chase);
        return v instanceof TypedPackageableRef ref ? Optional.of(ref)
                : v instanceof TypedPropertyAccess value && value.source() instanceof TypedPackageableRef ref
                        && namesARuntime(ref) ? Optional.of(ref) : Optional.empty();
    }

    private static boolean namesARuntime(TypedSpec n) {
        return n.info().type() instanceof com.legend.compiler.element.type.Type.ClassType c
                && c.fqn().equals(PlatformTypes.PACKAGEABLE_RUNTIME);
    }

    /** The inline CSV test data {@code runtimeArg} carries, and nothing else of its context: {@link #read}'s
     *  {@code csvSetups}, for a caller that asks only whether there is any ({@code ProgramFacts.of}, of every
     *  statement of every body). One walk of the argument, where a whole context is ten (2026-11-29). */
    List<ExecutionContext.CsvSetup> csvSetups(TypedSpec runtimeArg) {
        if (runtimeArg instanceof TypedPackageableRef) {
            return List.of();
        }
        scope(runtimeArg, java.util.Set.of());
        scoped.add(runtimeArg);
        List<ExecutionContext.CsvSetup> csv = new ArrayList<>();
        collectSetups(runtimeArg, new ArrayList<>(), csv, null);
        return csv;
    }

    /** The connection's SQL post-processors (sqlQueryPostProcessors /
     * sqlQueryPostProcessorsConnectionAware hooks, MapperPostProcessor
     * postProcessors) as the frame's post-processor facts. */
    ExecutionContext.PostProcessors postProcessors(TypedSpec runtimeArg) {
        Map<String, String> out = new LinkedHashMap<>();
        // [0] = CTE extraction installed, [1] = nonExecutable installed
        boolean[] cte = {false, false};
        collectConnections(runtimeArg, out, cte, this::chase);
        return new ExecutionContext.PostProcessors(out, cte[0], cte[1]);
    }

    private static void collectConnections(TypedSpec n,
            Map<String, String> out, boolean[] cte,
            java.util.function.UnaryOperator<TypedSpec> bind) {
        if (n instanceof TypedNewInstance ni) {
            TypedSpec aware = ni.properties().get(
                    "sqlQueryPostProcessorsConnectionAware");
            if (aware != null) {
                for (TypedSpec hook : ppElements(aware)) {
                    readHook(hook, out, cte, bind);
                }
            }
            // the PLAIN slot carries the same replaceTables shape (hook
            // takes (SQLQuery) instead of (SQLQuery, DatabaseConnection))
            TypedSpec plain = ni.properties().get("sqlQueryPostProcessors");
            if (plain != null) {
                for (TypedSpec hook : ppElements(plain)) {
                    // LOUD (deep-audit D2-4, slice zero 2026-08-15;
                    // user ruling): the old catch-and-skip silently
                    // dropped any hook the recognizer didn't parse — and
                    // the cteExtraction corpus tests were "passing" with
                    // the very feature they test skipped (a false
                    // green). A hook is either recognized-and-applied
                    // (the replaceTables pattern) or the query REFUSES;
                    // the 7 cteExtraction tests are adjudicated
                    // blocked-on-feature until an IR CTE-extraction pass
                    // exists.
                    readHook(hook, out, cte, bind);
                }
            }
        }
        if (n instanceof TypedNewInstance ni
                && ni.properties().get("postProcessors") instanceof TypedSpec pps) {
            // the CONNECTION-LEVEL mapper post-processor (batch 80):
            // postProcessors = ^MapperPostProcessor(mappers = ^TableNameMapper(
            // schema = ^SchemaNameMapper(from, to), from, to)) — the engine
            // renames tables/schemas in the generated SQL
            // (runtime/connection/postprocessor.pure:35-48); a table
            // rename is the same IR pass as replaceTables (tableReplace).
            // Exact-FQN dispatch; any other post-processor kind is loud —
            // no IR pass exists for it, and the query must not run
            // un-post-processed.
            for (TypedSpec pp : ppElements(pps)) {
                readMapperPostProcessor(pp, out);
            }
        }
        if (n instanceof com.legend.compiler.spec.typed
                .TypedCopyInstance cp) {
            for (String key : new String[] {
                    "sqlQueryPostProcessorsConnectionAware",
                    "sqlQueryPostProcessors"}) {
                TypedSpec hooks = cp.overrides().get(key);
                if (hooks != null) {
                    for (TypedSpec hook : ppElements(hooks)) {
                        readHook(hook, out, cte, bind);
                    }
                }
            }
        }
        for (TypedSpec c : n.children()) {
            collectConnections(c, out, cte, bind);
        }
    }

    private static List<TypedSpec> ppElements(TypedSpec v) {
        return v instanceof TypedCollection tc ? tc.elements() : List.of(v);
    }

    private static final String MAPPER_PP_FQN =
            "meta::pure::alloy::connections::MapperPostProcessor";
    private static final String TABLE_MAPPER_FQN =
            "meta::pure::alloy::connections::TableNameMapper";
    private static final String SCHEMA_MAPPER_FQN =
            "meta::pure::alloy::connections::SchemaNameMapper";

    /** One {@code postProcessors} element: a MapperPostProcessor's table
     * mappers become tableReplace renames; a schema mapper that moves a
     * table to ANOTHER schema has no IR pass yet (loud), an identity
     * schema mapper is a no-op. */
    private static void readMapperPostProcessor(TypedSpec pp,
            Map<String, String> out) {
        if (!(pp instanceof TypedNewInstance mp)
                || !MAPPER_PP_FQN.equals(mp.classFqn())) {
            throw new NotImplementedException("connection post-processor "
                    + (pp instanceof TypedNewInstance x ? "'" + x.classFqn() + "'"
                            : pp.getClass().getSimpleName())
                    + " has no IR pass (only MapperPostProcessor is compiled)");
        }
        TypedSpec mappers = mp.properties().get("mappers");
        for (TypedSpec m : mappers == null ? List.<TypedSpec>of() : ppElements(mappers)) {
            if (!(m instanceof TypedNewInstance mi)) {
                throw new NotImplementedException(
                        "MapperPostProcessor mapper is not an instance literal");
            }
            String from = mapperLiteral(mi, "from");
            String to = mapperLiteral(mi, "to");
            if (TABLE_MAPPER_FQN.equals(mi.classFqn())) {
                if (mi.properties().get("schema") instanceof TypedNewInstance sch
                        && !mapperLiteral(sch, "from").equals(mapperLiteral(sch, "to"))) {
                    throw new NotImplementedException("TableNameMapper moving '"
                            + from + "' to another schema has no IR pass yet");
                }
                out.putIfAbsent(from, to);
            } else if (SCHEMA_MAPPER_FQN.equals(mi.classFqn())) {
                if (!from.equals(to)) {
                    throw new NotImplementedException("SchemaNameMapper '" + from
                            + "' -> '" + to + "' has no IR pass yet");
                }
            } else {
                throw new NotImplementedException("MapperPostProcessor mapper '"
                        + mi.classFqn() + "' is not a table/schema mapper");
            }
        }
    }

    private static String mapperLiteral(TypedNewInstance mi, String prop) {
        if (mi.properties().get(prop) instanceof com.legend.compiler.spec.typed.TypedCString cs) {
            return cs.value();
        }
        throw new NotImplementedException("mapper '" + prop
                + "' is not a string literal on " + mi.classFqn());
    }

    // one hook lambda: the ONLY recognized body is a terminal
    // replaceTables($query, <pairs>) call

    private static void readHook(TypedSpec hook, Map<String, String> out,
            boolean[] cte, java.util.function.UnaryOperator<TypedSpec> bind) {
        // {s | ^Result<SelectSQLQuery|1>(values = $s->extractSubqueriesAsCTEs())}
        // — the CTE-extraction processor (cteExtractionPostProcessor.pure:139)
        if (hook instanceof TypedLambda cl && !cl.body().isEmpty()
                && cl.body().get(cl.body().size() - 1) instanceof TypedNewInstance rni
                && rni.properties().get("values") instanceof TypedSpec vals
                && com.legend.builtin.NativeFn.ContextOption.of(Calls.calleeIdOf(vals)).orElse(null) == com.legend.builtin.NativeFn.ContextOption.EXTRACT_SUBQUERIES_AS_CTES) {
            cte[0] = true;
            return;
        }
        // {query | nonExecutable($query, extensions)} — the engine's
        // nonExecutable processor (nonExecutablePostProcessor.pure:24): a
        // platform post-processor, applied as the IR pass nonExecutable()
        if (hook instanceof TypedLambda nl && !nl.body().isEmpty()
                && com.legend.builtin.NativeFn.ContextOption.of(Calls.calleeIdOf(nl.body().get(nl.body().size() - 1))).orElse(null) == com.legend.builtin.NativeFn.ContextOption.NON_EXECUTABLE) {
            cte[1] = true;
            return;
        }
        // IDENTITY hook (ledger cluster 63): {query|$query->postprocess(
        // {rel|$rel})} — recognized-and-applied, and the application is
        // a no-op (the inner transform returns its argument). Any other
        // postprocess body stays at the loud wall below.
        if (hook instanceof TypedLambda idl && !idl.body().isEmpty()
                && idl.body().get(idl.body().size() - 1)
                        instanceof com.legend.compiler.spec.typed
                                .TypedUserCall pu
                && "meta::relational::postProcessor::postprocess"
                        .equals(pu.callee().qualifiedName())
                && pu.args().size() == 2
                && pu.args().get(1) instanceof TypedLambda inner
                && inner.parameters().size() == 1
                && inner.body().size() == 1
                && inner.body().get(0) instanceof com.legend.compiler.spec
                        .typed.TypedVariable iv
                && iv.name().equals(inner.parameters().get(0))) {
            return;
        }
        if (!(hook instanceof TypedLambda lam) || lam.body().isEmpty()
                || !(lam.body().get(lam.body().size() - 1)
                        instanceof TypedNativeCall call)
                || com.legend.builtin.NativeFn.ContextOption.of(call.callee().id()).orElse(null) != com.legend.builtin.NativeFn.ContextOption.REPLACE_TABLES
                || call.args().size() != 2) {
            throw new NotImplementedException(
                    "sqlQueryPostProcessorsConnectionAware hook shape is"
                    + " not a replaceTables lambda — post-processor"
                    + " recognizer pending for: " + hook);
        }
        for (TypedSpec pair : ppElements(bind.apply(peel(call.args().get(1), bind)), bind)) {
            TypedSpec p = peel(pair, bind);
            if (!(p instanceof TypedNativeCall pc)
                    || !com.legend.compiler.element.type.PlatformTypes.PAIR_FN.equals(pc.callee().qualifiedName())
                    || pc.args().size() != 2) {
                throw new NotImplementedException("replaceTables pair"
                        + " argument is not a literal pair(): " + pair);
            }
            composeRename(out, tableName(pc.args().get(0), bind),
                    tableName(pc.args().get(1), bind));
        }
    }

    /** Hooks apply SEQUENTIALLY (engine semantics): a later
     *  {@code from -> to} first rewrites the RESULTS of earlier renames
     *  (so A->B then B->A nets to identity), then registers itself for
     *  tables the earlier hooks left untouched. */
    private static void composeRename(Map<String, String> out, String from,
            String to) {
        for (var e : out.entrySet()) {
            if (e.getValue().equals(from)) {
                e.setValue(to);
            }
        }
        out.putIfAbsent(from, to);
    }

    /** {@code db->schema('X')->toOne()->table('Y')->toOne()} spelled as
     * the lowerer spells FROM sources: {@code Y}, or {@code X.Y} for a
     * non-default schema. */
    private static String tableName(TypedSpec nav,
            java.util.function.UnaryOperator<TypedSpec> bind) {
        var r = StoreElementIdentity.tableRef(nav, x -> peel(x, bind));
        if (r != null) {
            return "default".equals(r.schema()) ? r.table() : r.schema() + "." + r.table();
        }
        throw new NotImplementedException("replaceTables pair side is not"
                + " a schema()/table() navigation: " + nav);
    }

    /** toOne()/cast wrappers peel — identity for navigation. */
    private static List<TypedSpec> ppElements(TypedSpec v,
            java.util.function.UnaryOperator<TypedSpec> bind) {
        List<TypedSpec> out = new java.util.ArrayList<>();
        for (TypedSpec e : ppElements(v)) {
            out.add(bind.apply(e));
        }
        return out;
    }

    private static TypedSpec peel(TypedSpec v) {
        return peel(v, java.util.function.UnaryOperator.identity());
    }

    private static TypedSpec peel(TypedSpec v,
            java.util.function.UnaryOperator<TypedSpec> bind) {
        TypedSpec cur = v;
        while (true) {
            if (cur instanceof com.legend.compiler.spec.typed.TypedVariable) {
                TypedSpec bound = bind.apply(cur);
                if (bound != cur) {
                    cur = bound;
                    continue;
                }
            }
            if (cur instanceof TypedNativeCall c && c.args().size() == 1
                    && (com.legend.builtin.Pure.isToOneCall(c.callee().qualifiedName())
                            || c.callee().qualifiedName()
                                    .endsWith("::toOneMany"))) {
                cur = c.args().get(0);
                continue;
            }
            if (cur instanceof com.legend.compiler.spec.typed.TypedCast tc) {
                cur = tc.source();
                continue;
            }
            return cur;
        }
    }


    /** A Boolean option ({@code addDriverTablePkForProject},
     * {@code importDataFlow}) off an execute call's ExecutionContext
     * argument — a RelationalExecutionContext instance (let-bound or literal)
     * whose flag is a literal true; anything else is the default (false). */
    /** The feature flags an execute call's context argument carries: an
     *  {@code ExecutionOptionContext} (bound through the lets) whose
     *  {@code executionOptions} hold {@code FeatureFlagOption}s — every
     *  {@code flags} value is a literal member of the engine's Feature enum
     *  (a computed value, or a name the platform's mirror lacks, is loud: a
     *  flag is a compile-time fact, never guessed). Any other context kind
     *  carries none. */
    static java.util.Set<Feature> contextFeatures(@com.legend.base.Nullable TypedSpec contextArg,
            UnaryOperator<TypedSpec> bind) {
        if (contextArg == null) {
            return java.util.Set.of();
        }
        TypedSpec v = bind.apply(contextArg);
        if (!(v instanceof TypedNewInstance ni)
                || !PlatformTypes.EXECUTION_OPTION_CONTEXT.equals(ni.classFqn())) {
            return java.util.Set.of();
        }
        TypedSpec options = ni.properties().get("executionOptions");
        if (options == null) {
            return java.util.Set.of();
        }
        java.util.Set<Feature> out = java.util.EnumSet.noneOf(Feature.class);
        for (TypedSpec o : options instanceof TypedCollection c ? c.elements() : List.of(options)) {
            TypedSpec ob = bind.apply(o);
            if (!(ob instanceof TypedNewInstance opt)
                    || !PlatformTypes.FEATURE_FLAG_OPTION.equals(opt.classFqn())) {
                continue;
            }
            TypedSpec flags = opt.properties().get("flags");
            if (flags != null) {
                literalFlags(flags, out);
            }
        }
        return java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(out));
    }

    /** The engine's SECOND flag carrier: {@code withFeatureFlags(query, flags)}
     *  calls inside the query itself (plan generation finds them in the
     *  function body — executionPlan_generation.pure — and adds their flags
     *  to the context; the call is the identity for row semantics). */
    static java.util.Set<Feature> treeFeatures(List<TypedSpec> body) {
        java.util.Set<Feature> out = java.util.EnumSet.noneOf(Feature.class);
        for (TypedSpec s : body) {
            collectTreeFeatures(s, out);
        }
        return out.isEmpty() ? java.util.Set.of() : java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(out));
    }

    private static void collectTreeFeatures(TypedSpec n, java.util.Set<Feature> out) {
        if (n instanceof TypedNativeCall call && call.args().size() == 2
                && com.legend.model.FunctionId.of(com.legend.builtin.Pure.WITH_FEATURE_FLAGS__T_MANY__ENUM_MANY)
                        .equals(call.callee().id())) {
            literalFlags(call.args().get(1), out);
        }
        for (TypedSpec c : n.children()) {
            collectTreeFeatures(c, out);
        }
    }

    /** {@code flags} — one literal Feature value or a collection of them — into {@code out}. */
    private static void literalFlags(TypedSpec flags, java.util.Set<Feature> out) {
        for (TypedSpec f : flags instanceof TypedCollection fc ? fc.elements() : List.of(flags)) {
            if (!(f instanceof TypedEnumValue ev) || !Feature.FQN.equals(ev.enumFqn())) {
                throw new com.legend.error.NotImplementedException(
                        "a feature flag must be a literal Feature value; got "
                                + f.getClass().getSimpleName());
            }
            try {
                out.add(Feature.valueOf(ev.value()));
            } catch (IllegalArgumentException e) {
                throw new com.legend.error.NotImplementedException(
                        "feature flag " + ev.value() + " is not in the platform's mirror of "
                                + Feature.FQN + " (regenerate the mirror at the bump)");
            }
        }
    }

    static boolean contextFlag(String option, @com.legend.base.Nullable TypedSpec contextArg,
            UnaryOperator<TypedSpec> bind) {
        if (contextArg == null) {
            return false;
        }
        TypedSpec v = bind.apply(contextArg);
        if (!(v instanceof TypedNewInstance ni)
                || !PlatformTypes.RELATIONAL_EXECUTION_CONTEXT.equals(ni.classFqn())) {
            return false;
        }
        TypedSpec flag = ni.properties().get(option);
        if (flag == null) {
            return false;
        }
        if (flag instanceof TypedCBoolean b) {
            return b.value();
        }
        // the option is a compile-time fact of the call; a computed value
        // is loud, never a silent default (the reader never guesses)
        throw new com.legend.error.NotImplementedException(
                option + " must be a literal; got " + flag.getClass().getSimpleName());
    }

    /** Variable OCCURRENCES bound by an enclosing lambda parameter (by
     * identity): the let chase never reaches them — a hook lambda's
     * {@code query} is its own parameter even when a statement let shares
     * the name. Every subtree the chase brings in is scoped the same way
     * when first met. */
    private final java.util.Set<TypedSpec> lambdaBound =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private final java.util.Set<TypedSpec> scoped =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private void scope(TypedSpec n, java.util.Set<String> shadows) {
        if (n instanceof TypedVariable v) {
            if (shadows.contains(v.name())) {
                lambdaBound.add(v);
            }
            return;
        }
        if (n instanceof TypedLambda l) {
            java.util.Set<String> inner = new java.util.HashSet<>(shadows);
            inner.addAll(l.parameters());
            for (TypedSpec c : l.body()) {
                scope(c, inner);
            }
            return;
        }
        for (TypedSpec c : n.children()) {
            scope(c, shadows);
        }
    }

    private TypedSpec chase(TypedSpec v) {
        if (v instanceof TypedVariable && lambdaBound.contains(v)) {
            return v;
        }
        if (scoped.add(v)) {
            scope(v, java.util.Set.of());
        }
        TypedSpec b = bind.apply(v);
        if (b != v && scoped.add(b)) {
            scope(b, java.util.Set.of());
        }
        return b == null ? v : b;
    }

    // ---- model connections ----------------------------------------

    /** What a runtime value's model connections say: the mappings of its chain, in order, and the url each class's
     *  JSON is at. */
    record ModelConnections(List<String> chain, Map<String, String> json) {

        ModelConnections() {
            this(new ArrayList<>(), new LinkedHashMap<>());
        }
    }

    /** Those {@code runtime} holds, a value the functions it calls stand in; empty where a variable stands for one, or
     *  for what one says. One that cannot be known is refused: without it, a set's source would be read elsewhere. */
    Optional<ModelConnections> modelConnections(TypedSpec runtime) {
        scope(runtime, java.util.Set.of());
        scoped.add(runtime);
        ModelConnections out = new ModelConnections();
        return modelConnections(runtime, out) ? Optional.of(out) : Optional.empty();
    }

    private boolean modelConnections(TypedSpec n, ModelConnections out) {
        TypedSpec v = peel(n, this::chase);
        return switch (v) {
            case TypedSpec none when !mayHold(none) -> true;
            case TypedCollection c -> c.elements().stream().allMatch(e -> modelConnections(e, out));
            case TypedNewInstance chain when PlatformTypes.MODEL_CHAIN_CONNECTION.equals(chain.classFqn()) ->
                    chain(chain, out);
            case TypedNewInstance json when PlatformTypes.JSON_MODEL_CONNECTION.equals(json.classFqn()) ->
                    json(json, out);
            // a function it still holds is called by nothing here
            case TypedNewInstance other -> other.properties().values().stream()
                    .filter(p -> PlatformTypes.functionTypeOf(p.info().type()) == null)
                    .allMatch(p -> modelConnections(p, out));
            case TypedSpec open when !FreeVars.of(open).isEmpty() -> false;
            case TypedUserCall call -> throw new NotImplementedException("the model connections of '"
                    + call.callee().qualifiedName() + "', a function that cannot be inlined, are not supported yet");
            default -> throw notKnown("a runtime whose model connections are");
        };
    }

    private boolean chain(TypedNewInstance connection, ModelConnections out) {
        List<String> mappings = new ArrayList<>();
        TypedSpec written = connection.properties().get("mappings");
        boolean known = written == null
                || elements(written, mappings, "a ModelChainConnection whose mappings are");
        mappings.stream().filter(m -> !out.chain().contains(m)).forEach(out.chain()::add);
        return known;
    }

    private boolean json(TypedNewInstance connection, ModelConnections out) {
        List<String> of = new ArrayList<>();
        TypedSpec url = connection.properties().get("url");
        if (!elements(connection.properties().get("class"), of, "a JsonModelConnection whose class is")) {
            return false;
        }
        String text = foldLiteral(url);
        if (text == null && url != null && !FreeVars.of(url).isEmpty()) {
            return false;
        }
        if (text == null) {
            throw notKnown("a JsonModelConnection of '" + of.get(0) + "' whose url is");
        }
        out.json().put(of.get(0), text);
        return true;
    }

    /** The elements {@code n} names, into {@code out}; false where a variable stands for one. */
    private boolean elements(@com.legend.base.Nullable TypedSpec n, List<String> out, String what) {
        TypedSpec v = n == null ? null : peel(n, this::chase);
        return switch (v) {
            case TypedPackageableRef ref -> out.add(ref.fullPath());
            case TypedCollection c -> c.elements().stream().allMatch(e -> elements(e, out, what));
            case TypedSpec open when !FreeVars.of(open).isEmpty() -> false;
            case null, default -> throw notKnown(what);
        };
    }

    private static NotImplementedException notKnown(String what) {
        return new NotImplementedException(what + " not known when the query is planned is not supported yet");
    }

    /** Whether {@code n} may hold a model connection, by all it is made of: it builds one, or reads a declared runtime
     *  that has one, or it is what is not known here: a call, until the function stands inlined, and a variable no let
     *  binds. A value whose type says it holds none does not, a relational connection among them, whatever its
     *  post-processors call. */
    private boolean mayHold(TypedSpec n) {
        boolean none = switch (n.info().type()) {
            case com.legend.compiler.element.type.Type.Primitive p -> true;
            case com.legend.compiler.element.type.Type.EnumType e -> true;
            case com.legend.compiler.element.type.Type.ClassType c ->
                    PlatformTypes.isRelationalConnectionClass(c.fqn());
            default -> false;
        };
        if (none) {
            return false;
        }
        if (n instanceof TypedVariable) {
            TypedSpec b = chase(n);
            return b == n ? !lambdaBound.contains(n) : mayHold(b);
        }
        return n instanceof TypedUserCall
                || n instanceof TypedNewInstance ni && PlatformTypes.isModelConnection(ni.classFqn())
                || n instanceof TypedPackageableRef ref && namesARuntime(ref)
                        && declaresModelConnection.test(ref.fullPath())
                || n.children().stream().anyMatch(this::mayHold);
    }

    // ---- setup SQL / CSV -------------------------------------------

    private void collectSetups(TypedSpec n, List<String> out, List<ExecutionContext.CsvSetup> csv,
            @com.legend.base.Nullable String dbRef) {
        if (n instanceof TypedVariable) {
            TypedSpec b = chase(n);
            if (b != n) {
                collectSetups(b, out, csv, dbRef);
            }
            return;
        }
        if (n instanceof TypedUserCall uc && uc.callee().statements().isPresent()) {
            Map<String, ValueSpecification> lets = new java.util.HashMap<>();
            for (ValueSpecification b : uc.callee().statements().get()) {
                collectSetupsRaw(b, lets, out, 0, csv, dbRef);
            }
            return;
        }
        if (n instanceof TypedNewInstance ni) {
            String db = ni.properties().get("element")
                    instanceof TypedPackageableRef el ? el.fullPath() : dbRef;
            if (com.legend.model.ConnectionSpecification.TEST_DATA_SPECIFICATION_CLASS.equals(ni.classFqn())) {
                String s = foldLiteral(ni.properties().get("testDataSetupSqls"));
                if (s != null) {
                    out.add(s);
                }
            }
            String csvText = foldLiteral(ni.properties().get("testDataSetupCsv"));
            if (csvText != null) {
                csv.add(new ExecutionContext.CsvSetup(csvText, db));
            }
            for (TypedSpec c : n.children()) {
                collectSetups(c, out, csv, db);
            }
            return;
        }
        if (n instanceof TypedCopyInstance cp
                && foldLiteral(cp.overrides().get("testDataSetupCsv")) instanceof String c2) {
            csv.add(new ExecutionContext.CsvSetup(c2, dbOfCopy.apply(cp)));
        }
        for (TypedSpec c : n.children()) {
            collectSetups(c, out, csv, dbRef);
        }
    }

    /** The unchecked-source mirror of {@link #collectSetups}: helper
     * bodies carry the blobs behind lets; a nested helper call expands
     * its body in a fresh let scope (depth-capped). */
    private void collectSetupsRaw(ValueSpecification v,
            Map<String, ValueSpecification> lets, List<String> out, int depth,
            List<ExecutionContext.CsvSetup> csv, @com.legend.base.Nullable String dbRef) {
        switch (v) {
            case com.legend.protocol.spec.AppliedFunction af -> {
                if (com.legend.compiler.ResolvedNames.names(af,
                        com.legend.builtin.Pure.LET_FUNCTION__STRING_1__T_m.qualifiedName())
                        && af.parameters().size() == 2
                        && af.parameters().get(0)
                                instanceof com.legend.protocol.spec.CString nm) {
                    lets.put(nm.value(), af.parameters().get(1));
                }
                for (var p : af.parameters()) {
                    collectSetupsRaw(p, lets, out, depth, csv, dbRef);
                }
                if (depth < 3 && !com.legend.compiler.ResolvedNames.names(af,
                        com.legend.builtin.Pure.LET_FUNCTION__STRING_1__T_m.qualifiedName())) {
                    var body = fnBody(af.function());
                    if (body.isPresent()) {
                        Map<String, ValueSpecification> inner = new java.util.HashMap<>();
                        for (var b : body.get()) {
                            collectSetupsRaw(b, inner, out, depth + 1, csv, dbRef);
                        }
                    }
                }
            }
            case com.legend.protocol.spec.NewInstance ni -> {
                var el = ni.first("element");
                String db = el != null && el.value()
                        instanceof com.legend.protocol.spec.PackageableElementPtr ptr
                        ? ptr.fullPath() : dbRef;
                if (com.legend.model.ConnectionSpecification.isTestDataSpecificationClass(ni.className())) {
                    var ke = ni.first("testDataSetupSqls");
                    String s = ke == null ? null : foldRawLiteral(ke.value(), texts(lets));
                    if (s != null) {
                        out.add(s);
                    }
                }
                var kc = ni.first("testDataSetupCsv");
                String c = kc == null ? null : foldRawLiteral(kc.value(), texts(lets));
                if (c != null) {
                    csv.add(new ExecutionContext.CsvSetup(c, db));
                }
                for (var ke : ni.properties().stream()
                        .map(com.legend.protocol.spec.NewInstance.KeyBinding::expression)
                        .toList()) {
                    collectSetupsRaw(ke.value(), lets, out, depth, csv, db);
                }
            }
            case com.legend.protocol.spec.LambdaFunction lf -> {
                for (var b : lf.body()) {
                    collectSetupsRaw(b, lets, out, depth, csv, dbRef);
                }
            }
            case com.legend.protocol.spec.PureCollection pc -> {
                for (var e : pc.values()) {
                    collectSetupsRaw(e, lets, out, depth, csv, dbRef);
                }
            }
            default -> { }
        }
    }

    // ---- connection flags -----------------------------------------

    /** The FIRST connection instance under the value, or null. */
    private @com.legend.base.Nullable TypedNewInstance connectionInstance(TypedSpec runtimeArg) {
        ArrayDeque<TypedSpec> work = new ArrayDeque<>();
        work.add(runtimeArg);
        while (!work.isEmpty()) {
            TypedSpec t = work.poll();
            if (t instanceof TypedVariable) {
                TypedSpec b = chase(t);
                if (b != t) {
                    work.add(b);
                }
                continue;
            }
            if (t instanceof TypedNewInstance ni
                    && PlatformTypes.isRelationalConnectionClass(ni.classFqn())) {
                return ni;
            }
            work.addAll(t.children());
        }
        return null;
    }

    /** The connection's declared DatabaseType name, read statically: a literal, a let-bound one, or one a
     *  zero-parameter function answers. Null when it cannot be read: the language of the connection's raw text is
     *  then unknown, refused by name (decision D2), never assumed to be H2's (invariant 4; until the PR #39 audit,
     *  2026-10-14, every type but a literal read "H2"). */
    private @com.legend.base.Nullable String typeOf(TypedNewInstance conn) {
        return enumValue(conn.properties().get("type"), 0);
    }

    /** The enum value {@code t} names: a literal, a let-bound one, or a zero-parameter function's answer (its raw
     *  body); null otherwise. */
    private @com.legend.base.Nullable String enumValue(@com.legend.base.Nullable TypedSpec t, int depth) {
        if (t instanceof TypedEnumValue ev) {
            return ev.value();
        }
        if (t instanceof TypedVariable) {
            TypedSpec b = chase(t);
            return b == t ? null : enumValue(b, depth);
        }
        if (t instanceof TypedUserCall uc && uc.args().isEmpty() && uc.callee().statements().isPresent() && depth < 3) {
            List<ValueSpecification> body = uc.callee().statements().get();
            return body.isEmpty() ? null : rawEnumValue(body.get(body.size() - 1), name -> null, depth + 1);
        }
        return null;
    }

    /** The enum value a RAW expression names: a literal, a parameter the caller bound to one ({@code params}), or the
     *  answer of a function's overloads of its arity when they agree; null otherwise. */
    private @com.legend.base.Nullable String rawEnumValue(ValueSpecification v,
            Function<String, @com.legend.base.Nullable String> params, int depth) {
        return switch (v) {
            case com.legend.protocol.spec.EnumValue ev -> ev.value();
            case com.legend.protocol.spec.Variable var -> params.apply(var.name());
            case com.legend.protocol.spec.AppliedFunction af when depth < 3 -> {
                String agreed = null;
                for (com.legend.compiler.element.TypedFunction f : overloads.apply(af.function())) {
                    if (f.parameters().size() != af.parameters().size() || f.statements().isEmpty()
                            || f.statements().get().isEmpty()) {
                        continue;
                    }
                    List<ValueSpecification> body = f.statements().get();
                    String r = rawEnumValue(body.get(body.size() - 1), rawParams(f, af, params, depth), depth + 1);
                    if (r == null || agreed != null && !agreed.equals(r)) {
                        yield null;
                    }
                    agreed = r;
                }
                yield agreed;
            }
            default -> null;
        };
    }

    /** {@code f}'s parameters as the raw call {@code af} binds them: each to the enum value its argument names. */
    private Function<String, @com.legend.base.Nullable String> rawParams(com.legend.compiler.element.TypedFunction f,
            com.legend.protocol.spec.AppliedFunction af, Function<String, @com.legend.base.Nullable String> outer,
            int depth) {
        return name -> {
            for (int i = 0; i < f.parameters().size(); i++) {
                if (f.parameters().get(i).name().equals(name)) {
                    return rawEnumValue(af.parameters().get(i), outer, depth + 1);
                }
            }
            return null;
        };
    }

    /** A connection instance met in a raw body: its database, or null when its type cannot be read. */
    private record RawType(@com.legend.base.Nullable String type) {
    }

    /** The DatabaseType of the first connection instance in a helper call's raw body, met where the value holds no
     *  typed instance ({@code testRuntime()}, {@code createTestDatabaseConnection()}): read as the setups are, nested
     *  helpers through their overloads, depth-capped. Null when none appears, or when overloads disagree. */
    private @com.legend.base.Nullable String helperDatabaseType(TypedSpec n) {
        if (n instanceof TypedVariable) {
            TypedSpec b = chase(n);
            return b == n ? null : helperDatabaseType(b);
        }
        if (n instanceof TypedUserCall uc && uc.callee().statements().isPresent()) {
            // the helper's parameters, each the enum value its argument names here (my::conn(DatabaseType.DuckDB))
            Function<String, @com.legend.base.Nullable String> params = name -> {
                for (int i = 0; i < uc.callee().parameters().size(); i++) {
                    if (uc.callee().parameters().get(i).name().equals(name)) {
                        return enumValue(uc.args().get(i), 0);
                    }
                }
                return null;
            };
            for (ValueSpecification b : uc.callee().statements().get()) {
                RawType r = rawDatabaseType(b, 0, params);
                if (r != null) {
                    return r.type();
                }
            }
        }
        for (TypedSpec c : n.children()) {
            String r = helperDatabaseType(c);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    /** The database of the first connection instance in a raw body ({@code params}: the enum values its parameters
     *  are bound to), null when none appears; a {@link RawType} of null when one appears but its type cannot be read,
     *  or when the overloads read disagree. */
    private @com.legend.base.Nullable RawType rawDatabaseType(ValueSpecification v, int depth,
            Function<String, @com.legend.base.Nullable String> params) {
        if (v instanceof com.legend.protocol.spec.NewInstance ni
                && PlatformTypes.relationalConnectionSimpleName(ni.className()) != null) {
            com.legend.protocol.spec.KeyExpression ke = ni.first("type");
            return new RawType(ke == null ? null : rawEnumValue(ke.value(), params, depth));
        }
        List<ValueSpecification> kids = switch (v) {
            case com.legend.protocol.spec.NewInstance ni -> ni.properties().stream()
                    .map(b -> b.expression().value()).toList();
            case com.legend.protocol.spec.AppliedFunction af -> af.parameters();
            case com.legend.protocol.spec.PureCollection pc -> pc.values();
            case com.legend.protocol.spec.LambdaFunction lf -> lf.body();
            default -> List.of();
        };
        for (ValueSpecification c : kids) {
            RawType r = rawDatabaseType(c, depth, params);
            if (r != null) {
                return r;
            }
        }
        if (v instanceof com.legend.protocol.spec.AppliedFunction af && depth < 3
                && !com.legend.compiler.ResolvedNames.names(af,
                        com.legend.builtin.Pure.LET_FUNCTION__STRING_1__T_m.qualifiedName())) {
            // an unchecked body names its callee, not the overload: every overload of the call's arity is read, and
            // the database is theirs only when those that declare one agree (testRuntime(db)'s four answer H2)
            RawType agreed = null;
            for (com.legend.compiler.element.TypedFunction f : overloads.apply(af.function())) {
                if (f.parameters().size() != af.parameters().size() || f.statements().isEmpty()) {
                    continue;
                }
                RawType r = null;
                for (ValueSpecification b : f.statements().get()) {
                    r = rawDatabaseType(b, depth + 1, rawParams(f, af, params, depth));
                    if (r != null) {
                        break;
                    }
                }
                if (r != null && (r.type() == null || agreed != null && !java.util.Objects.equals(agreed.type(), r.type()))) {
                    // a connection whose type cannot be read, or overloads that disagree: unknown, never guessed
                    return new RawType(null);
                }
                agreed = r != null ? r : agreed;
            }
            return agreed;
        }
        return null;
    }

    /** The connection's {@code timeZone}: the property may be a helper's
     * parameter bound through lets — chased through {@link #bind}. */
    private @com.legend.base.Nullable String timeZone(TypedSpec runtimeArg) {
        ArrayDeque<TypedSpec> work = new ArrayDeque<>();
        work.add(runtimeArg);
        java.util.Set<TypedSpec> seen = java.util.Collections.newSetFromMap(
                new java.util.IdentityHashMap<>());
        while (!work.isEmpty()) {
            TypedSpec t = work.poll();
            if (!seen.add(t)) {
                continue;
            }
            if (t instanceof TypedVariable) {
                TypedSpec b = chase(t);
                if (b != t) {
                    work.add(b);
                }
                continue;
            }
            if (t instanceof TypedNewInstance ni
                    && ni.properties().get("timeZone") != null) {
                TypedSpec tzv = chase(ni.properties().get("timeZone"));
                if (tzv instanceof TypedCString tzs) {
                    return tzs.value();
                }
            }
            work.addAll(t.children());
        }
        return null;
    }

    // ---- literal folding -------------------------------------------

    /** A '+'-folded string literal, a let-bound part read as its value; null when any part is non-literal. */
    private @com.legend.base.Nullable String foldLiteral(@com.legend.base.Nullable TypedSpec value) {
        TypedSpec n = value;
        while (n instanceof TypedVariable) {
            TypedSpec b = chase(n);
            if (b == n) {
                return null;
            }
            n = b;
        }
        if (n instanceof TypedCString cs) {
            return cs.value();
        }
        List<TypedSpec> parts;
        if (n instanceof TypedNativeCall c && PlatformTypes.isPlus(c.callee().qualifiedName())) {
            parts = c.args();
        } else if (n instanceof TypedCollection tc) {
            parts = tc.elements();
        } else {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (TypedSpec p : parts) {
            String part = foldLiteral(p);
            if (part == null) {
                return null;
            }
            sb.append(part);
        }
        return sb.toString();
    }

    /** The text each let of {@code lets} binds its name to; null where it is no literal. */
    private static Function<String, @com.legend.base.Nullable String> texts(Map<String, ValueSpecification> lets) {
        return name -> {
            ValueSpecification bound = lets.get(name);
            return bound == null ? null : foldRawLiteral(bound, texts(lets));
        };
    }

    /** A raw-spec string literal folded through '+' chains, collections
     * and variables ({@code texts}); null when any part is non-literal. */
    private static @com.legend.base.Nullable String foldRawLiteral(ValueSpecification v,
            Function<String, @com.legend.base.Nullable String> texts) {
        return switch (v) {
            case com.legend.protocol.spec.CString cs -> cs.value();
            case com.legend.protocol.spec.Variable vr -> texts.apply(vr.name());
            case com.legend.protocol.spec.AppliedFunction af
                    when PlatformTypes.isPlus(af.function()) -> {
                // the parser's n-ary carrier plus([a, b, …]) (upstream's
                // string::plus(String[*]), batch 5 leg 5) — its run
                List<ValueSpecification> run = af.parameters().size() == 1
                        && af.parameters().get(0) instanceof com.legend.protocol.spec.PureCollection pc
                        ? pc.values() : af.parameters();
                StringBuilder sb = new StringBuilder();
                for (var p : run) {
                    String part = foldRawLiteral(p, texts);
                    if (part == null) {
                        yield null;
                    }
                    sb.append(part);
                }
                yield sb.toString();
            }
            case com.legend.protocol.spec.PureCollection pc -> {
                StringBuilder sb = new StringBuilder();
                for (var e : pc.values()) {
                    String part = foldRawLiteral(e, texts);
                    if (part == null) {
                        yield null;
                    }
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(part);
                }
                yield sb.isEmpty() ? null : sb.toString();
            }
            default -> null;
        };
    }
}
