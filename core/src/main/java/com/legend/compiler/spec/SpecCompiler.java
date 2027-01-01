package com.legend.compiler.spec;

import com.legend.error.TypeInferenceException;

import com.legend.platform.WalledBodies;
import com.legend.platform.CoreFn;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.TypedParameter;
import com.legend.compiler.spec.typed.TypedLet;
import com.legend.compiler.spec.typed.TypedRefusal;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Phase G &mdash; the whole-function compile <strong>driver</strong>
 * (PHASE_G_SPEC_COMPILER.md §2/§6): demand-driven, memoized compilation of
 * function bodies into {@link CompiledFunction}s. Expression-level type-checking
 * lives in the {@link Typer} (bidirectional synth/check + {@link CoreFn}
 * dispatch); the pure type machinery lives in the {@link InferenceKernel}.
 *
 * <p>The driver's one typing rule: a call is typed from the callee's
 * <em>signature</em>, never by recursing into its body &mdash; so compilation of a
 * function graph needs no cycle guard, only the worklist in
 * {@link #compileReachable}.
 */
public final class SpecCompiler {

    private final Typer typer;

    /**
     * Demand memo (G.4): one {@link CompiledFunction} per function body, keyed by
     * the F-cached {@link TypedFunction} <strong>identity</strong> (refined G-γ).
     * It is a field of this compiler, so it is bound to the immutable
     * {@link ModelContext} snapshot &mdash; a new model means a new compiler and an
     * empty memo, never a stale hit. It also doubles as the visited-set for
     * {@link #compileReachable}, which is why no cycle guard is needed.
     */
    private final Map<TypedFunction, CompiledFunction> memo = new IdentityHashMap<>();
    /** The functions whose body holds a property the typer refused ({@link #refusals}). */
    private final java.util.Set<TypedFunction> refusing =
            java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    /** What was noted of each function's body as it was typed, where anything was. */
    private final Map<TypedFunction, java.util.Set<BodyNote>> noted = new IdentityHashMap<>();
    /** What stopped the writing of a function lite writes itself ({@link #unwritten(TypedFunction)}). */
    private final Map<TypedFunction, RuntimeException> unwritten = new IdentityHashMap<>();
    /** What the writing of a function left for those written after it ({@link BodyWriter#after}). */
    private final Map<TypedFunction, BodyBuilder.Left> left = new IdentityHashMap<>();
    /** The functions compiled for what their writing left, or what stopped it ({@link #ask}). */
    private final java.util.Set<TypedFunction> asked = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private final ModelContext ctx;

    /** A compiler of lite's own edition. */
    public SpecCompiler(ModelContext ctx) {
        this(ctx, com.legend.compiler.spec.edition.Edition.LITE);
    }

    /** A compiler of {@code edition}'s code: the one value a door hands the type-checker for meaning
     *  ({@code TypedQuery.inEdition}; the one-edition program's E-2, 2026-12-01). */
    public SpecCompiler(ModelContext ctx, com.legend.compiler.spec.edition.Edition edition) {
        this(ctx, com.legend.compiler.spec.edition.Editions.all(edition));
    }

    /** A compiler of code in more than one edition (P4, 2026-12-02): the query in the admitted edition, each function's
     *  body in its package's ({@link com.legend.compiler.spec.edition.Editions}). */
    public SpecCompiler(ModelContext ctx, com.legend.compiler.spec.edition.Editions editions) {
        this(ctx, editions, com.legend.compiler.spec.edition.EditionRules.crossTypes(editions.admitted()));
    }

    /** A compiler whose comparisons across types are {@code crossTypes}'s, in lite's edition otherwise: the type-checker's
     *  own tests drive its setting through here ({@code CrossTypeRuleTest}). A door hands an edition, never a setting. */
    SpecCompiler(ModelContext ctx, CrossTypeRule crossTypes) {
        this(ctx, com.legend.compiler.spec.edition.Editions.all(com.legend.compiler.spec.edition.Edition.LITE),
                crossTypes);
    }

    private SpecCompiler(ModelContext ctx, com.legend.compiler.spec.edition.Editions editions, CrossTypeRule crossTypes) {
        this.ctx = ctx;
        // the edition's M2M rules, read where the compile check reads them, for the typer to check a handed-on value
        this.typer = new Typer(ctx, new InferenceKernel(ctx), editions, java.util.Objects.requireNonNull(crossTypes),
                () -> mappingChecks().upstreamRules()
                        != com.legend.compiler.spec.edition.EditionRules.UpstreamRules.LEGEND_PURES);
    }

    // (unchecked(ModelContext), a compiler for a reading that is no compile check -- lite's functions with
    // CrossTypeRule.AS_WRITTEN, an edition of no one's: deleted by B1a of the one-edition program, 2026-12-06; its last
    // users, a nested query's lineage and the test planner's effect scan, read the code in its own edition)

    private TypedSpec viewBody(TypedFunction fn) {
        List<TypedSpec> body = compile(fn).body();
        return body.get(body.size() - 1);
    }

    /** The lifted view {@code fn} AS A RELATION — its compiled body named by
     *  the view, the node the inliner produces for a call to it (the
     *  driver's view fetch plans this; nothing outside the compiler spells a
     *  view accessor). */
    public TypedSpec viewRelation(TypedFunction fn) {
        com.legend.base.RunScope.planning("type a spec");
        return com.legend.compiler.spec.typed.TypedViewRelation.of(fn, viewBody(fn));
    }

    /** The model this compiler compiles against (the literal unroll's
     * class-hierarchy arbiter). */
    public ModelContext ctx() {
        return ctx;
    }

    /**
     * The public entry: type-check {@code fn}'s body, demand-driven and memoized
     * &mdash; compiled once per (F-cached) {@link TypedFunction} and cached for the
     * snapshot's lifetime (G-γ). This is the single-function compile a consumer
     * (or lowering) asks for; {@link #compileReachable} is the eager whole-graph
     * variant built on top of it.
     */
    public CompiledFunction compile(TypedFunction fn) {
        com.legend.base.RunScope.planning("type a spec");
        CompiledFunction cached = memo.get(fn);
        if (cached != null) {
            return cached;
        }
        // a WALLED body (WalledBodies): never typed — the wall, named
        String wall = WalledBodies.reason(fn.qualifiedName());
        if (wall != null) {
            throw new com.legend.error.WalledBodyException("walled body '"
                    + fn.qualifiedName() + "': " + wall);
        }
        Typer.Noted<CompiledFunction> checked;
        // a set's function: the one body the typer leaves a refused property in (Env#withSetFunction), each added
        // here as it is written
        List<TypedRefusal> refused = setFunction(fn) ? new java.util.ArrayList<>() : null;
        // flat: check() never re-enters compile(); a function written after another has that one compiled first
        BodyBuilder.Left before = fn.body().orElse(null) instanceof BodyWriter writer ? before(writer) : null;
        try {
            checked = typer.noting(() -> check(fn, refused, before));
        } catch (TypeInferenceException e) {
            // Positions stopgap: name the ENCLOSING FUNCTION (synth FQNs
            // encode owner+property, e.g. test::Person$prop$age) — the
            // expression-level [line:col] is the deferred big lift.
            // -Dlegend.spec.trace=<name fragment> prints WHO demanded the body
            String trace = System.getProperty("legend.spec.trace");
            if (trace != null && fn.qualifiedName().contains(trace)) {
                System.err.println("[spec] compile of " + fn.qualifiedName() + " failed: " + e.getMessage());
                e.printStackTrace(System.err);
            }
            // the body's error inside the function's frame (stage B's BE, 2026-11-21, the one error model)
            TypeInferenceException framed = new TypeInferenceException(frameOf(fn), e);
            // a relational set's or association's function is typed when a query first reads it, never on the
            // compile route (the normalizer on demand, the design's amendment of 2026-12-18): a call to a function
            // nothing defines in a join's or a filter's condition is refused there as not supported, since it may
            // be a function lite lacks, as one in a property's formula is on its property (typed.TypedRefusal)
            if (com.legend.error.UnknownFunctionException.in(e)
                    && fn.definition() instanceof com.legend.model.FunctionDefinition written
                    && written.synthesizedFrom() != null && written.synthesizedFrom().relationalLanguage()
                    && (written.synthesizedFrom().hat() == com.legend.model.SynthHat.CLASS
                            || written.synthesizedFrom().hat() == com.legend.model.SynthHat.ASSOC)) {
                throw new com.legend.error.NotImplementedException("the " + written.synthesizedFrom().describe()
                        + " is not supported: " + framed.getMessage(), framed);
            }
            throw framed;
        }
        // a comparison across types the door's setting left as its marker in this body (lite's: the one equality
        // inside a function's and a mapping's code, the edition program's step 4, 2026-11-26): the function's compile
        // error, raised here, once its body is typed whole -- never where the comparison is typed
        CompiledFunction cf = checked.typed();
        if (!checked.notes().isEmpty()) {
            noted.put(fn, checked.notes());
            refuseAcrossTypes(cf.body(), checked.notes());
        }
        // a set function's refused properties (typed.TypedRefusal, left where they are, at use): each error in the
        // function's frame, the words its whole body's error had. A body is walked for them only where the typer
        // refused one while it was typed (every function's was walked, on every route, until the timings of
        // 2026-12-18)
        if (refused != null && !refused.isEmpty()) {
            List<TypedSpec> framed = TypedRefusal.reframed(cf.body(), e -> e instanceof TypeInferenceException tie
                    ? new TypeInferenceException(frameOf(fn), tie) : e);
            if (framed != cf.body()) {
                cf = new CompiledFunction(fn, framed);
                refusing.add(fn);
            }
        }
        memo.put(fn, cf);
        return cf;
    }

    /** Refuses the first comparison across types in {@code body}, of which {@code notes} were taken. */
    private static void refuseAcrossTypes(List<TypedSpec> body, java.util.Set<BodyNote> notes) {
        if (notes.contains(BodyNote.ACROSS_TYPES)) {
            CrossTypeComparisons.refuse(body);
        }
    }

    /**
     * What stops the writing of {@code fn}, a function lite writes itself ({@link BodyWriter}): what lite does not
     * support of it, or what the load met where the body reads it. Null where it is written, and of a function
     * someone wrote.
     */
    public @com.legend.base.Nullable RuntimeException unwritten(TypedFunction fn) {
        if (!(fn.body().orElse(null) instanceof BodyWriter) || memo.containsKey(fn)) {
            return null;
        }
        ask(fn);
        return unwritten.get(fn);
    }

    /** What the function {@code writer} writes after left; null where it writes after none, or that one left nothing. */
    private BodyBuilder.@com.legend.base.Nullable Left before(BodyWriter writer) {
        String name = writer.after();
        java.util.Collection<TypedFunction> named = name == null ? List.of() : ctx.findFunction(name);
        if (named.size() != 1) {
            return null;
        }
        TypedFunction first = named.iterator().next();
        ask(first);
        return left.get(first);
    }

    /** Compiles {@code fn}, once, for what its writing leaves or what stops it. A body refused is refused where it is
     *  compiled for itself. */
    private void ask(TypedFunction fn) {
        if (!memo.containsKey(fn) && asked.add(fn)) {
            try {
                compile(fn);
            } catch (com.legend.error.LegendCompileException | com.legend.error.NotImplementedException met) {
                // what stopped the writing is kept (unwritten)
            }
        }
    }

    /** The body {@code writer} writes with {@code b}. What lite does not support of it is said of the function: a
     *  query that needs a set lite cannot write is refused as that set's. */
    private TypedSpec written(TypedFunction fn, BodyWriter writer, BodyBuilder b) {
        RuntimeException refusal = unwritten.get(fn);
        if (refusal == null) {
            try {
                return writer.write(b);
            } catch (com.legend.error.UnsupportedMappingException gap) {
                refusal = gap;
            } catch (com.legend.error.ModelException mistake) {
                if (mistake.phase() == com.legend.error.LegendCompileException.Phase.TYPE
                        || M2mChecks.ofAValue(mistake)) {
                    // of what the body says, which was written
                    throw mistake;
                }
                refusal = mistake;
            }
            unwritten.put(fn, refusal);
        }
        com.legend.model.FunctionDefinition.Synthesized from =
                fn.definition() instanceof com.legend.model.FunctionDefinition of ? of.synthesizedFrom() : null;
        if (from == null) {
            throw new IllegalStateException("'" + fn.qualifiedName() + "' is written by lite and says not from what");
        }
        if (refusal instanceof com.legend.error.ModelException mistake) {
            throw mistake.element() != null ? mistake
                    : com.legend.error.ModelException.attributed(mistake, from.ownerFqn());
        }
        throw new com.legend.error.NotImplementedException("the " + from.describe() + " is not supported: "
                + refusal.getMessage(), refusal);
    }

    /** Whether {@code fn} is a mapping's set's function: the one body the typer leaves a refused property in
     *  ({@link Env#withSetFunction}, {@code NewChecker}). */
    private static boolean setFunction(TypedFunction fn) {
        // the marker is the engine's own generated-name convention: '$' cannot appear in a user's identifiers
        return fn.qualifiedName().contains("$class$");
    }

    /** Whether {@code fn}, a set's function, is written in the relational language. */
    private static boolean relationalLanguage(TypedFunction fn) {
        return fn.definition() instanceof com.legend.model.FunctionDefinition set && set.synthesizedFrom() != null
                && set.synthesizedFrom().relationalLanguage();
    }

    /** The properties the typer refused in {@code compiled}, a set's function this compiler compiled, in order
     *  ({@link TypedRefusal}); none in a function that holds none, which is not walked. */
    public List<TypedRefusal> refusals(CompiledFunction compiled) {
        return refusing.contains(compiled.signature()) ? TypedRefusal.in(compiled.body()) : List.of();
    }

    /** Where a body's error is: its function -- or, for a property's default and a function's condition, what was
     *  written (2026-10-21, the independent audit: their synthesized names leaked into the message). A derived
     *  property's and a mapping's synthesized functions keep their names, which the corpora's expectations quote. */
    /** The frame a body's error passes through: a property's default value, a pre- or post-condition, or else the
     *  function (stage B's BE, 2026-11-21: until then its text, "in " and the synthesized function's description). */
    private static com.legend.error.ErrorRecord.Frame frameOf(TypedFunction fn) {
        if (fn.definition() instanceof com.legend.model.FunctionDefinition fd && fd.synthesizedFrom() != null) {
            com.legend.model.FunctionDefinition.Synthesized s = fd.synthesizedFrom();
            switch (s.hat()) {
                case DEFAULT -> {
                    return new com.legend.error.ErrorRecord.Frame(com.legend.error.FrameKind.IN_DEFAULT_VALUE,
                            List.of(s.memberName(), s.ownerFqn()));
                }
                case PRE -> {
                    return new com.legend.error.ErrorRecord.Frame(com.legend.error.FrameKind.IN_PRE_CONDITION,
                            List.of(s.memberName(), s.ownerFqn()));
                }
                case POST -> {
                    return new com.legend.error.ErrorRecord.Frame(com.legend.error.FrameKind.IN_POST_CONDITION,
                            List.of(s.memberName(), s.ownerFqn()));
                }
                default -> {
                }
            }
        }
        return new com.legend.error.ErrorRecord.Frame(com.legend.error.FrameKind.IN_FUNCTION,
                List.of(fn.qualifiedName()));
    }

    /**
     * Eagerly compile {@code root} and every function its (transitive) typed body
     * references &mdash; each <strong>exactly once</strong>. This is whole-graph
     * validation done demand-driven: only functions reachable from {@code root}
     * are compiled.
     *
     * <p><strong>No cycle guard.</strong> The traversal lives in this worklist,
     * not in {@code check} (which types calls against signatures and never
     * recurses into a callee's body). The {@link #memo} doubles as the
     * visited-set, so a cycle {@code A→B→A} simply finds {@code A} already
     * compiled and stops.
     */
    public List<CompiledFunction> compileReachable(TypedFunction root) {
        com.legend.base.RunScope.planning("type a spec");
        List<CompiledFunction> compiled = new ArrayList<>();
        Deque<TypedFunction> work = new ArrayDeque<>();
        work.add(root);
        while (!work.isEmpty()) {
            TypedFunction fn = work.poll();
            if (memo.containsKey(fn)) {
                continue;                       // already compiled — dedup + cycle break
            }
            CompiledFunction cf = compile(fn);  // compiles fn's body (flat, signature-based)
            compiled.add(cf);
            for (TypedSpec stmt : cf.body()) {
                callees(stmt).forEach(work::add);   // enqueue the user functions it references
            }
        }
        return compiled;
    }

    /**
     * Every user-function callee a typed node (transitively) references &mdash; a
     * pure query over the HIR's one traversal spine ({@link TypedSpec#children()});
     * each node declares its own children, so this driver knows nothing about
     * node structure.
     */
    private static Stream<TypedFunction> callees(TypedSpec node) {
        Stream<TypedFunction> own = node instanceof TypedUserCall uc ? Stream.of(uc.callee()) : Stream.empty();
        return Stream.concat(own, node.children().stream().flatMap(SpecCompiler::callees));
    }

    /**
     * Type-check a whole function body against its declared signature (engine
     * {@code check(PureFunction)}) &mdash; the un-memoized worker behind
     * {@link #compile}. The parameters seed the environment, body statements are
     * checked in sequence, and the <strong>last</strong> statement is checked
     * (bidirectional {@code Check} mode, §2) against the declared return type.
     * Throws if the body is absent (native / dependency) or does not conform.
     *
     * <p>Single-statement bodies (the usual derived-property / constraint case)
     * are the common path; earlier statements in a multi-statement body are
     * inferred.
     */
    private CompiledFunction check(TypedFunction fn, @com.legend.base.Nullable List<TypedRefusal> refused,
            BodyBuilder.@com.legend.base.Nullable Left before) {
        return typer.inFunctionScope(fn, () -> checkBody(fn, refused, before));
    }

    /** The scope {@code fn}'s body is typed in. {@code refused}: a set's function's refusals, added as the typer
     *  writes each; null for any other function. */
    private Env scopeOf(TypedFunction fn, @com.legend.base.Nullable List<TypedRefusal> refused) {
        Env scope = Env.empty();
        if (refused != null) {
            // a set's function constructs partial instances by design (pure NewValidator parity), and holds the
            // refusals of its properties. A relational set's is typed when a query first reads its set (and on the
            // compile route in lite's edition); any other's is the user's Pure, typed on every edition's
            scope = scope.withSetFunction(refused, relationalLanguage(fn));
        }
        // a property's default value: legend-pure checks a default's type and multiplicity alone (PropertyValidator),
        // never its new instances' required properties (NewValidator), and the engine checks none -- the engine's own
        // State.debug = ^DebugContext() compiles in both (2026-10-21, the independent audit)
        if (fn.definition() instanceof com.legend.model.FunctionDefinition fd && fd.synthesizedFrom() != null
                && fd.synthesizedFrom().hat() == com.legend.model.SynthHat.DEFAULT) {
            scope = scope.withLenientNew();
        }
        for (TypedParameter p : fn.parameters()) {
            scope = scope.with(p.name(), new ExprType(p.type(), p.multiplicity()));
        }
        // TYPE VARIABLES (m3 Class.typeVariables; `Class X(x:Integer[1])`): a lifted
        // derived / constraint body of X may read $x — bound by its declaration
        // (the instance's VALUES are not carried: reading one at lowering is a wall)
        int lift = fn.qualifiedName().indexOf('$');
        if (lift > 0) {
            var owner = ctx.findClassDefinition(fn.qualifiedName().substring(0, lift));
            if (owner.isPresent()) {
                for (com.legend.protocol.ParameterDefinition tv : owner.get().typeVariables()) {
                    scope = scope.with(tv.name(), new ExprType(typer.namedType(tv.type()),
                            com.legend.compiler.element.type.Multiplicity.from(tv.multiplicity())));
                }
            }
        }
        return scope;
    }

    /** {@code value}, the value of {@code fn}'s last statement, which must conform to the return {@code fn}
     *  declares. */
    private TypedSpec returning(TypedFunction fn, TypedSpec value) {
        ExprType declaredReturn = new ExprType(fn.returnType(), fn.returnMultiplicity());
        // The return-position conformance names the CONTRACT: the
        // generic "expected X, got Y" reads like an inner expression
        // error, and callers (the corpus included) grep for the
        // declared-return wording.
        try {
            typer.requireConforms(value.info(), declaredReturn);
        } catch (TypeInferenceException e) {
            throw new TypeInferenceException("declares return type "
                    + simpleName(declaredReturn.type().typeName())
                    + " but body returns " + simpleName(value.info().type().typeName())
                    + " (" + e.getMessage() + ")");
        }
        return value;
    }


    /** {@code refused}: a set's function's refusals, added as the typer writes each; null for any other
     *  function. {@code before}: what the function this one is written after left. */
    private CompiledFunction checkBody(TypedFunction fn, @com.legend.base.Nullable List<TypedRefusal> refused,
            BodyBuilder.@com.legend.base.Nullable Left before) {
        if (fn.body().isEmpty()) {
            throw new TypeInferenceException(
                    "cannot type-check '" + fn.qualifiedName() + "': it has no body (native or dependency)");
        }
        Env scope = scopeOf(fn, refused);
        if (fn.body().get() instanceof BodyWriter writer) {
            BodyBuilder b = new BodyBuilder(typer, scope, before, parts -> left.put(fn, parts));
            return new CompiledFunction(fn, List.of(returning(fn, written(fn, writer, b))));
        }
        List<ValueSpecification> body = typer.bodyOf(fn);
        if (body.isEmpty()) {
            throw new TypeInferenceException("function '" + fn.qualifiedName() + "' has an empty body");
        }

        List<TypedSpec> typed = new ArrayList<>(body.size());
        int last = body.size() - 1;
        for (int i = 0; i < body.size(); i++) {
            // bind-once (family A): deferred-kind let rhs parks (same
            // rule as the query fold below — never the last statement)
            com.legend.protocol.spec.CString dn;
            if (i < last
                    && (dn = SourceSubst.letName(body.get(i))) != null
                    && Typer.deferredLetRhs(
                            ((com.legend.protocol.spec.AppliedFunction) body.get(i))
                                    .parameters().get(1))) {
                scope = scope.withDeferred(dn.value(),
                        ((com.legend.protocol.spec.AppliedFunction) body.get(i))
                                .parameters().get(1));
                continue;
            }
            TypedSpec stmt = statement(body.get(i), scope);
            if (i == last) {
                returning(fn, stmt);
            }
            typed.add(stmt);
            if (stmt instanceof TypedLet let) {
                // bind for the following statements — WITH the let's syntax
                // (the Env.exprAlias channel: match branches through a
                // let-bound variable). The TypedLet fact PROVES the protocol
                // shape (LetChecker rejects anything but letFunction(name,
                // value)) — no name string compare (dispatch freeze).
                scope = body.get(i) instanceof com.legend.protocol.spec.AppliedFunction paf
                        && paf.parameters().size() == 2
                        ? scope.withLet(let.name(), let.value().info(),
                                paf.parameters().get(1))
                        : scope.with(let.name(), let.value().info());
            }
        }
        return new CompiledFunction(fn, typed);
    }

    /**
     * Type-check a standalone query expression against the model snapshot &mdash;
     * the public expression entry the {@link com.legend.Compiler} façade drives
     * (an empty environment, inference mode).
     */
    public TypedSpec typeExpression(ValueSpecification query) {
        com.legend.base.RunScope.planning("type a spec");
        List<TypedSpec> body = typeQueryBody(query);
        return body.get(body.size() - 1);
    }

    /** Type a bare expression under explicit variable bindings — a mapping
     * specification lambda body ({@code $this.isCancelled} with {@code
     * this} bound to the class; {@code $mapped->sum()} with the map's
     * result bound), typed once by the router. */
    public TypedSpec typeExpression(ValueSpecification expr,
            java.util.Map<String, com.legend.compiler.element.type.ExprType> bindings) {
        com.legend.base.RunScope.planning("type a spec");
        Env env = Env.empty();
        for (var e : bindings.entrySet()) {
            env = env.with(e.getKey(), e.getValue());
        }
        return typer.typeBody(expr, env, Expected.infer());
    }

    /** {@code call}, a call a planner builds for this query after it was typed (an assert's condition written as the
     *  comparison it means, {@code AssertConditions.assertAsPredicate}; an assert's message written as the
     *  {@code format} it means, {@code AssertMessages}), as a call of the function this query's code means by it: the
     *  type-checker's choice in the code's edition, asked of it. Itself where the edition writes no other function for
     *  it, and for no call at all. (Named {@code asThisQueryCompares} until census C11 of the one-edition program,
     *  2026-12-03, when the assert's message became its second use.) */
    public @com.legend.base.Nullable TypedSpec asTheEditionMeans(@com.legend.base.Nullable TypedSpec call) {
        return call == null ? null : typer.doorsOwn(call);
    }

    /** {@code call}, a comparison a planner built over typed sides (an assert as the condition it means, over its
     *  sides as named values; the equality program's first slice, 2026-11-26), answered by the door's comparison
     *  setting as a comparison written in a query is ({@link CrossTypeRule#inQuery}): itself where its sides are of
     *  one type, else the setting's answer -- lite's the marker its planner refuses. The one way a call built after
     *  the typer meets the setting; {@link #typeQueryBodyMarked} is the body's. */
    public TypedSpec comparedAsInAQuery(com.legend.compiler.spec.typed.TypedNativeCall call) {
        com.legend.base.RunScope.planning("type a spec");
        return typer.comparing(Typer.Compared.QUERY, () -> typer.compared(call, call.callee(), call.args(), call.pos()));
    }

    /** The equality function this code compares by (P7 of the one-edition program, reworked in its L3, 2026-12-02):
     *  the function the type-checker chooses for an {@code ==} written in it -- lite's {@code equal}, or the one its
     *  edition compares by. A test body's plan names it, and the host judge implements it; never an audience. */
    public com.legend.model.FunctionId equalityFunction() {
        com.legend.model.FunctionId lites = com.legend.model.FunctionId.of(com.legend.builtin.Pure.EQUAL__ANY_MANY__ANY_MANY);
        com.legend.model.FunctionId editions =
                com.legend.compiler.spec.edition.EditionRules.comparisonFunction(typer.edition(), lites);
        return editions == null ? lites : editions;
    }

    /** The edition of the code this compiler types. */
    public com.legend.compiler.spec.edition.Edition edition() {
        return typer.edition();
    }

    /**
     * THE COMPILE CHECK: every body the model's check covers, typed in this compiler's edition, and each failure by
     * where it is, in name order; empty when the model compiles. The model's own bodies always. Its mappings as the
     * edition checks a mapping, which is asked here, of the edition's rules, and nowhere else
     * ({@link com.legend.compiler.spec.edition.EditionRules#mappingChecks}; the compile check by edition, the
     * design's amendment of 2026-12-18): what this answers is failures, and neither the planner that asks for them
     * nor the mapping's record that is asked takes anything of the edition.
     * <ul>
     *   <li>Every edition: the functions of a mapping's sets and associations written in the user's Pure
     *       ({@code MappingExpansion.functionsOfPure}: an M2M set's, a relation-function set's, an association's joined over
     *       Pure), typed as functions no index holds.</li>
     *   <li>legend-pure's and lite's: the mapping's refusal under legend-pure's structure rules
     *       ({@code MappingExpansion.structure}), at the mapping's name.</li>
     *   <li>lite's alone: every mapping expanded and every function typed, a relational set's among them, each
     *       property the typer refuses there reported ({@link TypedRefusal}); but the functions of a class mapping
     *       the structure rules refused, whose line the typer would refuse again in its own words.</li>
     *   <li>lite's alone, too: a store view's lifted function (a view's columns are written in the relational
     *       language, which neither upstream compiler types), and the function of a data product's access point
     *       (neither upstream has a data product).</li>
     * </ul>
     * {@code bootIds}, {@code boot}: the boot layer's functions and names, typed once at boot and no part of a
     * model's check. {@code asked}: what a deployed view asks of its database, for lite's edition.
     */
    public java.util.Map<String, RuntimeException> checkEveryBody(
            java.util.Set<com.legend.model.FunctionId> bootIds, com.legend.compiler.NameUniverse boot,
            LandedViews.Asked asked) {
        java.util.Map<String, RuntimeException> walls = new java.util.LinkedHashMap<>();
        com.legend.compiler.spec.edition.EditionRules.MappingChecks mappings = mappingChecks();
        boolean structure = mappings != com.legend.compiler.spec.edition.EditionRules.MappingChecks.NAMES;
        boolean everyFunction = everyFunction();
        java.util.Set<String> expanded = null;
        while (everyFunction && expanded == null) {
            try {
                expanded = ctx.functionFqns();
            } catch (com.legend.error.LegendCompileException expansion) {
                // by its mapping, where the expansion placed it; one with none under a key of its own, so a second
                // never replaces the first
                if (counts(expansion, true)) {
                    walls.put(expansion.element() != null ? expansion.element()
                            : "<a mapping's expansion " + (walls.size() + 1) + ">", expansion);
                }
            }
        }
        java.util.Set<String> fqns = expanded != null ? expanded : ctx.declaredFunctionFqns();
        java.util.Map<String, com.legend.model.FunctionDefinition> written = new java.util.HashMap<>();
        java.util.Map<String, RuntimeException> mappingFailures = new java.util.HashMap<>();
        // a mapping the structure rules refused: the class whose mapping the refusal is of
        java.util.Map<String, String> refusedClass = new java.util.HashMap<>();
        ctx.index().ifPresent(index -> {
            for (com.legend.model.MappingExpansion record : index.records()) {
                // the boot layer's mappings are the platform's, never the module's
                if (boot.contains(record.mappingFqn())) {
                    continue;
                }
                com.legend.model.MappingExpansion.Refusal refusal = structure ? record.structure() : null;
                if (refusal != null && counts(refusal.failure(), everyFunction)) {
                    // refused once, at its name: no function of the user's Pure is typed besides
                    mappingFailures.put(record.mappingFqn(), refusal.failure());
                    refusedClass.put(record.mappingFqn(), refusal.mappedClass());
                } else if (!everyFunction) {
                    // where every mapping is expanded its functions are the index's, typed as the model's
                    record.functionsOfPure().forEach(f -> written.putIfAbsent(f.qualifiedName(), f));
                }
            }
        });
        // the rules only one upstream compiler holds, where this edition holds them (MappingChecks.upstreamRules, the
        // same answer as the mapping checks'): legend-engine's own on its edition and lite's
        boolean engineOnlyToo = legendEnginesRulesToo();
        // and legend-pure's own on its edition and lite's
        boolean pureOnlyToo = mappings.upstreamRules()
                != com.legend.compiler.spec.edition.EditionRules.UpstreamRules.LEGEND_ENGINES;
        if (engineOnlyToo) {
            ctx.index().ifPresent(index -> com.legend.compiler.element.EngineRules.check(index, boot)
                    .forEach((element, e) -> {
                        if (counts(e, everyFunction)) {
                            mappingFailures.putIfAbsent(element, e);
                        }
                    }));
        }
        // the signatures of those written: the joins' check types an association's function before its turn below
        java.util.Map<String, TypedFunction> signatures = new java.util.HashMap<>();
        // the functions the joins' check answers for, which have no turn of their own
        java.util.Set<String> saidOfJoins = new java.util.HashSet<>();
        // a mapping's ModelJoins as legend-engine compiles them (legend-pure has no ModelJoin: every edition)
        java.util.Map<String, com.legend.model.MappingExpansion> recordsByMapping = new java.util.HashMap<>();
        ctx.index().ifPresent(index -> {
            for (com.legend.model.MappingExpansion record : index.records()) {
                recordsByMapping.put(record.mappingFqn(), record);
                if (!boot.contains(record.mappingFqn())) {
                    refusalOf(record.mappingFqn(), mappingFailures, everyFunction,
                            () -> ModelJoinChecks.check(record, this, fqn -> {
                                List<TypedFunction> functions = named(fqn, written, signatures);
                                return functions.isEmpty() ? null : functions.get(0);
                            }, everyFunction, saidOfJoins));
                }
            }
        });
        // a mapping's relation-function sets (both upstreams'), its AggregationAware views' specifications (both
        // upstreams'), its tests' queries (legend-engine's; legend-pure has none, so every edition holds them)
        ctx.index().ifPresent(index -> index.legacyMappings().forEach(md -> {
            if (!boot.contains(md.qualifiedName())) {
                com.legend.model.MappingExpansion record = recordsByMapping.get(md.qualifiedName());
                // each rule on its own: a refusal of one is never the others' (PR #407's fifth audit, M1)
                refusalOf(md.qualifiedName(), mappingFailures, everyFunction,
                        () -> RelationFunctionChecks.check(md, record, index, this,
                                fqn -> !everyFunction && !written.containsKey(fqn) ? List.of()
                                        : named(fqn, written, signatures)));
                if (record != null) {
                    refusalOf(md.qualifiedName(), mappingFailures, everyFunction,
                            () -> AggregateViewChecks.check(record, this));
                }
                refusalOf(md.qualifiedName(), mappingFailures, everyFunction, () -> MappingTestChecks.check(md, this));
            }
        }));
        checkLegendEnginesElements(bootIds, boot, mappings, everyFunction, mappingFailures);
        // the functions of the class mapping a structure refusal is of are not typed besides (the same line would
        // be refused again, in the typer's words); the mapping's other class mappings are
        java.util.Set<String> ofRefusedClasses = new java.util.HashSet<>();
        if (everyFunction && !refusedClass.isEmpty()) {
            ctx.index().ifPresent(index -> index.functions().forEach(f -> {
                if (f instanceof com.legend.model.FunctionDefinition fd && fd.synthesizedFrom() != null
                        && fd.synthesizedFrom().memberName().equals(
                                refusedClass.get(fd.synthesizedFrom().ownerFqn()))) {
                    ofRefusedClasses.add(fd.qualifiedName());
                }
            }));
        }
        if (everyFunction) {
            checkProductsAndViews(mappingFailures, asked);
            checkBarriers(mappingFailures);
        }
        // the mappings a function of whose the typer refused
        java.util.Set<String> refusedMappings = new java.util.HashSet<>();
        // the functions typed here with nothing refused in them: an M2M set's checked each value where it was typed
        // (each handed-on value at its cast: the one pass), so legend-engine's per-property rule is not typed again
        // for those (MappingExpansion.propertyTypings)
        java.util.Set<String> typedWithoutRefusal = new java.util.HashSet<>();
        // legend-engine's rule of a milestoned association end read with no date, over this check's bodies
        MilestonedEndChecks ends = new MilestonedEndChecks(this);
        java.util.TreeSet<String> ordered = new java.util.TreeSet<>(fqns);
        // what stops the writing of a view, said at its database: a set that reads the view is stopped by the same
        java.util.Set<RuntimeException> ofViews =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        ordered.removeAll(checkViews(boot, pureOnlyToo, everyFunction, mappingFailures, ofViews));
        ordered.addAll(written.keySet());
        ordered.addAll(mappingFailures.keySet());
        for (String fqn : ordered) {
            RuntimeException mappingFailure = mappingFailures.get(fqn);
            if (mappingFailure != null) {
                walls.put(fqn, mappingFailure);
            }
            if (ofRefusedClasses.contains(fqn) || saidOfJoins.contains(fqn)) {
                continue;
            }
            // a mapping's function: its signature typed here (never indexed); else the model's overloads
            com.legend.model.FunctionDefinition mappingFunction = written.get(fqn);
            if (mappingFunction == null && !fqns.contains(fqn)) {
                continue;
            }
            List<TypedFunction> overloads;
            try {
                overloads = named(fqn, written, signatures);
            } catch (RuntimeException e) {
                if (counts(e, everyFunction)) {
                    walls.put(fqn, e);
                }
                continue;
            }
            boolean typedAny = false;
            boolean refusedAny = false;
            for (TypedFunction tf : overloads) {
                // a function generic over relations is typed at each call, over that call's tables
                // (RelationGenerics, docs/SEMANTICS_REGISTER.md S112): its body has no check of its own
                if (mappingFunction == null && (tf.body().isEmpty() || bootIds.contains(tf.id())
                        || RelationGenerics.of(tf))) {
                    continue;
                }
                try {
                    // a relational set's function holds what the typer refuses of a property where a query would
                    // read it (TypedRefusal): the check that types the set reports the first, as the typer raised it
                    CompiledFunction compiled = compile(tf);
                    TypedRefusal refused = refusals(compiled).stream()
                            .filter(r -> counts(r.error(), everyFunction)).findFirst().orElse(null);
                    if (refused != null) {
                        walls.put(tf.id().qualified(), refused.error());
                        typerRefused(tf, refusedMappings);
                        refusedAny = true;
                    } else {
                        typedAny = true;
                        java.util.Set<BodyNote> notes =
                                engineOnlyToo ? noted.getOrDefault(tf, java.util.Set.of()) : java.util.Set.of();
                        if (!notes.isEmpty()) {
                            // legend-engine's rule of in() and the quantified comparisons over a relation, and of a
                            // milestoned association end read with no date
                            refusalOf(tf.id().qualified(), walls, everyFunction, () -> {
                                if (notes.contains(BodyNote.QUANTIFIED)) {
                                    RelationQuantifierChecks.check(compiled.body(), this);
                                }
                                if (notes.contains(BodyNote.CLASS_READ)) {
                                    ends.check(compiled.body());
                                }
                            });
                        }
                    }
                } catch (RuntimeException e) {
                    refusedAny = true;
                    if (!counts(e, everyFunction) || ofViews.contains(unwritten.get(tf))) {
                        // a gap of lite's, or an error this edition's upstream raises only when the expression runs:
                        // no compile error (counts); the first query that reaches it is refused
                        continue;
                    }
                    if (!pureOnlyToo && constraintMessage(tf)) {
                        // a constraint's message that does not compile: legend-pure's rule alone. legend-engine
                        // compiles the model with a warning and keeps no message for the constraint
                        // (HelperModelBuilder.processConstraints); the first query that evaluates the constraint is
                        // refused, the message's error its refusal (register constraint-message-by-edition)
                        continue;
                    }
                    walls.put(tf.id().qualified(), e);
                    typerRefused(tf, refusedMappings);
                }
            }
            if (typedAny && !refusedAny) {
                typedWithoutRefusal.add(fqn);
            }
        }
        // an M2M mapping's property mappings as legend-engine's third pass checks them, where the typer did not refuse
        // the mapping's functions already (in its own words, once): every edition, but the cases legend-pure compiles
        // (an enumeration mapping's source values, a union's members) where it does not hold them
        ctx.index().ifPresent(index -> {
            for (com.legend.model.MappingExpansion record : index.records()) {
                if (!boot.contains(record.mappingFqn()) && !walls.containsKey(record.mappingFqn())
                        && !refusedMappings.contains(record.mappingFqn())) {
                    refusalOf(record.mappingFqn(), walls, everyFunction, () -> M2mChecks.check(record, this,
                            engineOnlyToo, ends, typedWithoutRefusal::contains));
                }
            }
        });
        return walls;
    }

    /** Each access point of a data product and each materialized view of an ingest typed, every one a function of its own, as a
     *  read of it types it, and held to what a deployment that has it needs of it: lite's edition alone, neither upstream has
     *  one. */
    private void checkProductsAndViews(java.util.Map<String, RuntimeException> failures, LandedViews.Asked asked) {
        LandedViews landed = new LandedViews(this, asked);
        java.util.Map<String, String> deployedBy = new java.util.HashMap<>();
        ctx.deployments().forEach(d -> d.deployment().deploys().forEach(named -> deployedBy.putIfAbsent(named,
                d.qualifiedName())));
        ctx.index().ifPresent(index -> index.dataProducts().forEach(product ->
                product.dataProduct().accessPointGroups().stream().flatMap(g -> g.accessPoints().stream())
                        .forEach(point -> refusalOf(product.qualifiedName() + "." + point.id(), failures, true, () -> {
                            TypedSpec read = typeBody(com.legend.protocol.spec.DataProductAccessor.withItsOwnParameters(
                                    product.qualifiedName(), point.id(), point.func().parameters()), Env.empty(), Expected.infer());
                            String deployment = deployedBy.get(product.qualifiedName());
                            if (deployment != null) {
                                TypedSpec its = ((com.legend.compiler.spec.typed.TypedLambda) read).body().getLast();
                                AccessPointReads.deployed(this, product.qualifiedName() + "." + point.id(), deployment, its);
                                landed.readBy(product.qualifiedName(), its);
                            }
                        }))));
        ctx.index().ifPresent(index -> index.ingests().toList().forEach(ingest -> {
            ingest.ingest().datasets().stream().filter(ctx::isView).forEach(view -> refusalOf(ingest.qualifiedName() + "."
                    + view.name(), failures, true, () -> {
                        typeBody(com.legend.protocol.spec.IngestAccessor.reading(ingest.qualifiedName(), view.name()),
                                Env.empty(), Expected.infer());
                        landed.check(new com.legend.model.IngestDefinition.View(ingest, view));
                    }));
            refusalOf(ingest.qualifiedName(), failures, true, () -> landed.checkKept(ingest));
        }));
    }

    /** The functions {@code fqn} names: a mapping's, of {@code written}, whose signature is typed once and kept in
     *  {@code signatures}, or else the model's. */
    private List<TypedFunction> named(String fqn, java.util.Map<String, com.legend.model.FunctionDefinition> written,
            java.util.Map<String, TypedFunction> signatures) {
        com.legend.model.FunctionDefinition mappings = written.get(fqn);
        return mappings == null ? ctx.findFunction(fqn)
                : List.of(signatures.computeIfAbsent(fqn, f -> ctx.signatureOf(mappings)));
    }

    /** Whether {@code tf} is the message function of a class's or a function's constraint ({@code ~message}). */
    private static boolean constraintMessage(TypedFunction tf) {
        return tf.definition() instanceof com.legend.model.FunctionDefinition fd && fd.synthesizedFrom() != null
                && fd.synthesizedFrom().hat() == com.legend.model.SynthHat.CONSTRAINT_MSG;
    }

    /** Whether this compiler's edition types every body in full (lite's): its compile check expands every mapping and
     *  types every function, and counts a kind upstream raises when the expression runs ({@link #counts}). */
    private boolean everyFunction() {
        return mappingChecks() == com.legend.compiler.spec.edition.EditionRules.MappingChecks.STRUCTURE_AND_TYPES;
    }

    /** Whether the edition holds the rules only legend-engine's compiler has: its own, and lite's. */
    private boolean legendEnginesRulesToo() {
        return mappingChecks().upstreamRules()
                != com.legend.compiler.spec.edition.EditionRules.UpstreamRules.LEGEND_PURES;
    }

    /** The edition's mapping checks, of its rules: this compiler's one read of them. */
    private com.legend.compiler.spec.edition.EditionRules.MappingChecks mappingChecks() {
        return com.legend.compiler.spec.edition.EditionRules.mappingChecks(typer.edition());
    }

    /**
     * ONE PROGRAM OF A RULE OF THE COMPILE CHECK, JUDGED ALONE: {@code check} types one of the programs a rule holds (a
     * property's expression, a test's query or parameter value, a post validation's parameter, a data element's
     * instances, a specification, a join's condition) and holds the rule over it. A refusal that is a compile error in
     * this edition ({@link #counts}) is thrown, the element's failure; one that is not (lite's gap; a kind legend-engine
     * raises when the expression runs, where the edition leaves it to the query) is set aside: the program's other
     * checks wait for the first query that reaches it, and the rule goes on to its next program. Every rule types its
     * programs through this, as the check types each function body on its own. Until 2026-12-21 a rule typed its
     * programs in one loop, and the first refusal the check set aside ended the whole element's check: an M2M
     * mapping's property that called a function lite does not carry hid the next property's type error, on every
     * edition (PR #407's fifth audit, its must-fix M1).
     */
    void program(Runnable check) {
        try {
            check.run();
        } catch (com.legend.error.LegendCompileException | com.legend.error.NotImplementedException e) {
            if (counts(e, everyFunction())) {
                throw e;
            }
        }
    }

    /** The part of {@link #checkEveryBody} for the elements legend-engine alone has, whose rules every edition holds,
     *  legend-pure having none: a function's tests, a service, a data quality rule, a data element. What is refused is
     *  kept in {@code failures} under the element's name. */
    private void checkLegendEnginesElements(java.util.Set<com.legend.model.FunctionId> bootIds,
            com.legend.compiler.NameUniverse boot,
            com.legend.compiler.spec.edition.EditionRules.MappingChecks mappings, boolean everyFunction,
            java.util.Map<String, RuntimeException> failures) {
        ctx.index().ifPresent(index -> {
            // a function's tests' parameter values: a written function's, never a mapping's (whose expansion this
            // listing leaves waiting)
            index.functionsSoFar().forEach(f -> {
                if (f instanceof com.legend.model.FunctionDefinition fd && !fd.testSuites().isEmpty()
                        && !bootIds.contains(com.legend.model.FunctionId.of(fd))) {
                    refusalOf(com.legend.model.FunctionId.of(fd).qualified(), failures, everyFunction,
                            () -> FunctionTestChecks.check(fd, this));
                }
            });
            // a service's rules that type a value: its tests' parameter values, its legacy test's assertions, its post
            // validations (ServiceChecks)
            index.services().forEach(sv -> {
                if (!boot.contains(sv.qualifiedName())) {
                    refusalOf(sv.qualifiedName(), failures, everyFunction,
                            () -> ServiceChecks.check(sv, mappings.multiExecutionKeyIsAVariable(), this));
                }
            });
            index.dataQualityRules().forEach(dq -> {
                if (!boot.contains(dq.qualifiedName())) {
                    refusalOf(dq.qualifiedName(), failures, everyFunction,
                            () -> DataQualityChecks.check(dq.rule(), this));
                }
            });
            // a data element's model store instances, typed and of the class written for them
            index.dataElements().forEach(dd -> {
                if (!boot.contains(dd.qualifiedName())) {
                    refusalOf(dd.qualifiedName(), failures, everyFunction, () -> DataChecks.check(dd, index, this));
                }
            });
        });
    }

    /** The store views' part of {@link #checkEveryBody}: what the edition refuses of a view, kept in {@code failures}
     *  under the view's database, legend-pure's rules first. The answer: the views' lifted functions the check does not
     *  type. */
    private java.util.Set<String> checkViews(com.legend.compiler.NameUniverse boot, boolean pureOnlyToo,
            boolean everyFunction, java.util.Map<String, RuntimeException> failures,
            java.util.Set<RuntimeException> ofViews) {
        java.util.Set<String> untyped = new java.util.HashSet<>();
        if (pureOnlyToo) {
            // a column name mapped once, and every table a column names the view's database's or an included one's
            ctx.index().ifPresent(index -> index.databases().forEach(db -> {
                if (boot.contains(db.qualifiedName())) {
                    return;
                }
                for (com.legend.compiler.ModelBuilder.IndexedView view : index.viewsOf(db.qualifiedName())) {
                    com.legend.error.ModelException refusal = !view.definition().repeated().isEmpty()
                            ? new com.legend.error.ModelException(
                                    com.legend.error.LegendCompileException.Phase.MODEL,
                                    com.legend.error.CompileKind.VIEW_COLUMN_REPEATED,
                                    List.of(view.definition().repeated().get(0).name(), view.definition().name()),
                                    db.qualifiedName())
                            : com.legend.compiler.element.ViewRecord.tableOfAnotherDatabase(
                                    index, db.qualifiedName(), view.definition());
                    if (refusal != null && counts(refusal, everyFunction)) {
                        failures.putIfAbsent(db.qualifiedName(), refusal);
                        // the typer would refuse the same column again, in its own words
                        untyped.add(view.lift().fqn());
                    }
                }
            }));
        }
        // neither upstream compiler looks inside a view's column, so its lifted function is typed on lite's edition
        // alone, where an error of the model that stops its writing is the database's. Named by the index's views,
        // never by its functions, which would expand every mapping to list them
        ctx.index().ifPresent(index -> index.databases().forEach(db ->
                index.viewsOf(db.qualifiedName()).forEach(view -> {
                    String fqn = view.lift().fqn();
                    if (!everyFunction) {
                        untyped.add(fqn);
                        return;
                    }
                    for (TypedFunction f : ctx.findFunction(fqn)) {
                        RuntimeException refusal = unwritten(f);
                        if (refusal != null) {
                            untyped.add(fqn);
                            ofViews.add(refusal);
                            if (counts(refusal, true)) {
                                failures.putIfAbsent(db.qualifiedName(), refusal);
                            }
                            return;
                        }
                    }
                })));
        return untyped;
    }

    /** Run {@code check}, a rule of the compile check, and keep its refusal under {@code key}, the element it is of
     *  (the first one kept), where it {@link #counts}: the one place a rule's refusal becomes the element's failure.
     *  {@code everyFunction}: the edition types every body in full (lite's). Each of the rule's programs is judged
     *  alone ({@link #program}). */
    private static void refusalOf(String key, java.util.Map<String, RuntimeException> into, boolean everyFunction,
            Runnable check) {
        try {
            check.run();
        } catch (com.legend.error.LegendCompileException | com.legend.error.NotImplementedException e) {
            if (counts(e, everyFunction)) {
                into.putIfAbsent(key, e);
            }
        }
    }

    /**
     * WHETHER A FAILURE THE COMPILE CHECK MET IS A COMPILE ERROR IN THE EDITION (the ruling
     * {@code docs/decisions/check-what-is-asked.md}): every failure the check records passes here. A gap of lite's
     * (valid Pure lite cannot run yet: {@link #liteGap}) is none in any edition; a kind upstream raises when the
     * expression runs ({@link com.legend.error.CompileKind#atRun}) is none where the edition does not type every body
     * in full ({@code everyFunction}). Either is refused by the first query that reaches it.
     */
    private static boolean counts(RuntimeException e, boolean everyFunction) {
        return !liteGap(e) && (everyFunction || !com.legend.error.CompileKind.raisedAtRun(e));
    }

    /** Whether {@code e} is a gap of lite's: the innermost of its causes that says what it is, a
     *  {@link com.legend.error.NotImplementedException} (lite cannot do it yet) or a
     *  {@link com.legend.error.LegendCompileException} (the model's error), is the first. A refusal that frames the
     *  model's error ("the class mapping ... is not supported", over a join's unknown function) is the model's error;
     *  an error that frames a gap ("in call to ...", over a construct lite does not run) is the gap. */
    private static boolean liteGap(Throwable e) {
        boolean gap = false;
        for (Throwable c = e; c != null; c = c.getCause()) {
            if (c instanceof com.legend.error.NotImplementedException) {
                gap = true;
            } else if (c instanceof com.legend.error.LegendCompileException) {
                gap = false;
            }
        }
        return gap;
    }

    /** Note {@code tf}'s mapping, where the typer refused a function a mapping's expansion wrote. */
    private static void typerRefused(TypedFunction tf, java.util.Set<String> refusedMappings) {
        if (tf.definition() instanceof com.legend.model.FunctionDefinition fd && fd.synthesizedFrom() != null) {
            refusedMappings.add(fd.synthesizedFrom().ownerFqn());
        }
    }

    /** {@code comparison}, one written in a function between values whose types the caller gives, answered by the
     *  door's comparison setting now that the function stands in the query ({@link CrossTypeRule#atTheCall}). */
    TypedSpec atTheCall(com.legend.compiler.spec.typed.TypedRunTimeComparison comparison) {
        return typer.atTheCall(comparison);
    }

    /** Whether {@code comparison}, one kept for its call, keeps its two sides until the door's setting answers it
     *  there ({@link CrossTypeRule#answersAKeptComparisonByItsTypes}). */
    boolean keptForItsTypes(TypedSpec comparison) {
        return typer.keptForItsTypes(comparison);
    }

    /** The typer's common supertype of {@code a} and {@code b} (Any where they have no other in common). */
    com.legend.compiler.element.type.Type commonSupertype(com.legend.compiler.element.type.Type a,
            com.legend.compiler.element.type.Type b) {
        return typer.kernel().commonSupertype(a, b);
    }

    /** Whether a value of {@code actual} may stand where {@code declared} is written: the typer's own conformance (a
     *  subtype; a type variable binds), as legend-engine's isGenericCompatibleWith asks it. */
    boolean conforms(com.legend.compiler.element.type.Type declared, com.legend.compiler.element.type.Type actual) {
        try {
            typer.kernel().unify(declared, actual, new Bindings());
            return true;
        } catch (TypeInferenceException e) {
            return false;
        }
    }

    /** A lambda parameter's declared type and multiplicity, as {@link #typeQueryBody} puts it in scope. */
    public com.legend.compiler.element.type.ExprType declaredParameterType(com.legend.protocol.spec.Variable parameter) {
        com.legend.base.RunScope.planning("type a spec");
        return typer.declaredType(parameter);
    }

    /** Each ingest's barrier, a function of the batches it is given, held to one Boolean. */
    private void checkBarriers(java.util.Map<String, RuntimeException> failures) {
        ctx.index().ifPresent(index -> index.ingests().toList().forEach(ingest -> {
            com.legend.protocol.spec.LambdaFunction barrier = ingest.ingest().barrier();
            // one of any other number of parameters is refused where the model is made
            if (barrier != null && barrier.parameters().size() == 1) {
                refusalOf(ingest.qualifiedName() + ".barrier", failures, true, () -> IngestBarriers.answers(
                        ingest.qualifiedName(), typeWritten(ingest.qualifiedName(),
                                com.legend.protocol.spec.IngestBarrier.typed(barrier), java.util.Map.of())));
            }
        }));
    }

    /** {@code rule} as it is about to run: refused as a compile refuses it, and for what a compile of its edition lets
     *  pass. */
    public void checkToRun(com.legend.protocol.Protocol.PDataQuality rule) {
        com.legend.base.RunScope.planning("check a data quality rule");
        DataQualityChecks.checkToRun(rule, this);
    }

    /** {@link #typeQueryBody} for the body a door receives ({@code TypedQuery.body}): each comparison across types in it
     *  is the comparison setting's answer for the query ({@link CrossTypeRule#inQuery}; B3 step 5, the one equality) --
     *  lite's the marker its planner refuses. Its answer is read through the mapping it ends by naming ({@link
     *  FromChecker#throughItsMapping}). */
    public List<TypedSpec> typeQueryBodyMarked(ValueSpecification query) {
        List<TypedSpec> body = new java.util.ArrayList<>(typer.comparing(Typer.Compared.QUERY, () -> typeQueryBody(query)));
        body.add(FromChecker.throughItsMapping(body.removeLast()));
        return body;
    }

    /** {@link #typeQueryBody(ValueSpecification, java.util.Map)} of code a person wrote in {@code element}, held to what
     *  a function's body is ({@link #checkEveryBody}) and no more: a comparison across types answered as in a body, not as
     *  in a query, and refused where one is, and the two rules legend-engine has of a typed body, where the edition holds
     *  them. */
    List<TypedSpec> typeWritten(String element, ValueSpecification code,
            java.util.Map<String, com.legend.compiler.element.type.ExprType> given) {
        Typer.Noted<List<TypedSpec>> typed = typer.noting(
                () -> typer.comparing(Typer.Compared.BODY, element, () -> typeQueryBody(code, given)));
        List<TypedSpec> body = typed.typed();
        refuseAcrossTypes(body, typed.notes());
        if (legendEnginesRulesToo()) {
            if (typed.notes().contains(BodyNote.QUANTIFIED)) {
                RelationQuantifierChecks.check(body, this);
            }
            if (typed.notes().contains(BodyNote.CLASS_READ)) {
                new MilestonedEndChecks(this).check(body);
            }
        }
        return body;
    }

    /**
     * Type a standalone query as a STATEMENT SEQUENCE (the corpus/engine
     * convention: queries arrive as lambdas -- "|let a = ...; $a;" -- with lets
     * binding forward, and any declared parameters in scope). The full typed sequence is returned so
     * the lowering can thread let bindings; the query's value is the last
     * statement.
     */
    /** A test's parameter value, typed (a service's or a function's test, a legacy service test's assertion): the
     *  bytes {@code toBytes('...')} writes are {@code Byte[*]}, as legend-engine types them; any other value as a
     *  query's body. */
    public com.legend.compiler.element.type.ExprType typeTestValue(ValueSpecification value) {
        if (value instanceof com.legend.protocol.spec.CByteArray) {
            return new com.legend.compiler.element.type.ExprType(com.legend.compiler.element.type.Type.Primitive.BYTE,
                    com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_MANY);
        }
        List<TypedSpec> body = typeQueryBody(value);
        return body.get(body.size() - 1).info();
    }

    public List<TypedSpec> typeQueryBody(ValueSpecification query) {
        return typeQueryBody(query, java.util.Map.of());
    }

    /** {@link #typeQueryBody(ValueSpecification)} of a lambda whose parameters named in {@code given} are of the types it
     *  gives, whatever they are declared (a data quality rule's row, its relation). */
    List<TypedSpec> typeQueryBody(ValueSpecification query,
            java.util.Map<String, com.legend.compiler.element.type.ExprType> given) {
        com.legend.base.RunScope.planning("type a spec");
        // the statements an island program wrote (SQL's, Cypher's): typed by their own language's comparison rule (B3
        // step 5, 2026-11-25: 100 against a Float column is a valid SQL comparison), so never marked
        java.util.Set<ValueSpecification> islandStatements = java.util.Collections.newSetFromMap(
                new java.util.IdentityHashMap<>());
        query = withIslandPrograms(takenUp(query), islandStatements);
        // A query's PARAMETERS ({minQty: Integer[1]|...}) are in scope at their declared types:
        // the query's value is its BODY's, as legend-engine types it (lambdaReturnType,
        // lambdaRelationType) -- not the lambda's own function type. Undeclared parameters stay loud.
        if (query instanceof com.legend.protocol.spec.LambdaFunction lf
                && lf.parameters().stream().allMatch(p -> p.type() != null || given.containsKey(p.name()))) {
            Env scope = Env.empty();
            for (com.legend.protocol.spec.Variable p : lf.parameters()) {
                com.legend.compiler.element.type.ExprType known = given.get(p.name());
                scope = scope.with(p.name(), known != null ? known
                        : declared(java.util.Objects.requireNonNull(p.type()), p.multiplicity()));
            }
            return statements(lf.body(), scope, islandStatements);
        }
        return List.of(statement(query, Env.empty()));
    }

    /**
     * A program a mapping's record states ({@link com.legend.model.MappingExpansion.Program}), typed as a query of
     * its parameters is ({@link #typeQueryBody}): each parameter in scope at its declared type, each derived variable
     * at the type of the values its own program gives, any number of them; the statements in order, the program's
     * value the last's.
     */
    public List<TypedSpec> typeProgram(com.legend.model.MappingExpansion.Program program) {
        com.legend.base.RunScope.planning("type a spec");
        Env scope = Env.empty();
        for (com.legend.model.FunctionDefinition.ParameterDefinition p : program.parameters()) {
            scope = scope.with(p.name(), declared(p.type(), p.multiplicity()));
        }
        for (com.legend.model.MappingExpansion.Derived derived : program.derived()) {
            List<TypedSpec> values = typeProgram(derived.values());
            scope = scope.with(derived.name(), new com.legend.compiler.element.type.ExprType(
                    values.get(values.size() - 1).info().type(),
                    com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_MANY));
        }
        BodyBuilder b = new BodyBuilder(typer, scope);
        for (java.util.Map.Entry<String, java.util.Map<String, String>> held : program.reads().entrySet()) {
            java.util.Map<String, java.util.function.Supplier<TypedSpec>> reads = new java.util.LinkedHashMap<>();
            held.getValue().forEach((property, parameter) -> reads.put(property, () -> b.parameter(parameter)));
            TypedSpec instance = b.parameter(held.getKey());
            scope = scope.withView(held.getKey(), instance.info(), RowView.of(instance, reads));
        }
        java.util.Set<ValueSpecification> islandStatements = java.util.Collections.newSetFromMap(
                new java.util.IdentityHashMap<>());
        List<ValueSpecification> read = new ArrayList<>(program.statements().size());
        for (ValueSpecification statement : program.statements()) {
            read.add(takenUp(statement));
        }
        return statements(islandPrograms(read, islandStatements), scope, islandStatements);
    }

    /** What the writing of {@code set}'s function found of its lines; null where its rows are refused, which it is where
     *  it is typed. */
    @com.legend.base.Nullable RelationLines relationLines(TypedFunction set) {
        ask(set);
        BodyBuilder.Left of = left.get(set);
        return of != null && of.parts() instanceof RelationLines lines ? lines : null;
    }

    /** {@code code} as this compiler's edition reads it ({@link Typer#takenUp}). */
    private ValueSpecification takenUp(ValueSpecification code) {
        return typer.takenUp(code);
    }

    /** A parameter's declared type and multiplicity ([1] when unstated), as a value in scope. */
    com.legend.compiler.element.type.ExprType declared(com.legend.protocol.TypeExpression type,
            com.legend.protocol.@com.legend.base.Nullable Multiplicity multiplicity) {
        return typer.declared(type, multiplicity);
    }

    /** {@code statements} typed in order from {@code scope}, a let binding forward; {@code islandStatements}: the
     *  ones an island program wrote. */
    private List<TypedSpec> statements(List<ValueSpecification> statements, Env scope,
            java.util.Set<ValueSpecification> islandStatements) {
        List<TypedSpec> body = new ArrayList<>();
        List<ValueSpecification> stmts = new ArrayList<>(statements);
        // the names the query's statements bind, so a let a #TS island's lifting adds takes none of them
        java.util.Set<String> taken = new java.util.HashSet<>(scope.names());
        stmts.forEach(st -> {
            com.legend.protocol.spec.CString n = SourceSubst.letName(st);
            if (n != null) {
                taken.add(n.value());
            }
        });
        for (int si = 0; si < stmts.size(); si++) {
            ValueSpecification stmt = stmts.get(si);
            if (TsIslands.holdsIsland(stmt)) {
                // a relation a #TS island's query reads again bound once, ahead of the statement (TsIslands.lifted)
                Env at = scope;
                TsIslands.Lifted lifted = TsIslands.lifted(stmt, typer, ctx, at, taken);
                stmts.set(si, lifted.statement());
                stmts.addAll(si, lifted.lets());
                stmt = stmts.get(si);
            }
            int lastStmt = stmts.size() - 1;
            // bind-once (family A): a let whose rhs is a DEFERRED
            // kind parks the raw syntax instead of dying typing it;
            // consuming checkers resolve through the alias channel.
            // Never the last statement — the query's value stays loud.
            com.legend.protocol.spec.CString dn;
            if (si < lastStmt
                    && (dn = SourceSubst.letName(stmt)) != null
                    && Typer.deferredLetRhs(
                            ((com.legend.protocol.spec.AppliedFunction) stmt)
                                    .parameters().get(1))) {
                scope = scope.withDeferred(dn.value(),
                        ((com.legend.protocol.spec.AppliedFunction) stmt)
                                .parameters().get(1));
                continue;
            }
            ValueSpecification typing = stmt;
            Env typingScope = scope;
            TypedSpec typed = islandStatements.contains(stmt)
                    ? typer.comparing(Typer.Compared.UNREAD, () -> typer.synth(typing, typingScope))
                    : statement(stmt, scope);
            body.add(typed);
            if (typed instanceof TypedLet let) {
                // same syntax-carrying bind as the function-body fold
                // (TypedLet proves the letFunction(name, value) shape)
                scope = stmt instanceof com.legend.protocol.spec.AppliedFunction paf
                        && paf.parameters().size() == 2
                        ? scope.withLet(let.name(), let.value().info(),
                                selfAliasResolved(scope, let.name(),
                                        paf.parameters().get(1)))
                        : scope.with(let.name(), let.value().info());
            }
        }
        if (body.isEmpty()) {
            throw new TypeInferenceException("empty query lambda");
        }
        return body;
    }

    /** {@code query} with each of its statements that is a Cypher statement updating the graph replaced by that
     *  statement's program (docs/WRITES_DESIGN_2026_10_18.md §5: the staged rows' lets, the writes, the rows last;
     *  {@link CypherIslands#statements}), and likewise each {@code #SQL{...}#} statement that writes a table in more
     *  than one statement ({@link SqlIslands#isProgram}, {@link SqlIslands#statements}), as a lambda of the query's
     *  parameters; a query of none as it is. */
    private ValueSpecification withIslandPrograms(ValueSpecification query, java.util.Set<ValueSpecification> island) {
        List<ValueSpecification> body = query instanceof com.legend.protocol.spec.LambdaFunction lf ? lf.body()
                : List.of(query);
        List<ValueSpecification> out = islandPrograms(body, island);
        if (out == body) {
            return query;
        }
        return query instanceof com.legend.protocol.spec.LambdaFunction lf ? lf.withBody(out)
                : com.legend.protocol.spec.LambdaFunction.of(out);
    }

    /** {@link #withIslandPrograms} over a query's statements: {@code body} itself where none is such a statement. */
    private List<ValueSpecification> islandPrograms(List<ValueSpecification> body,
            java.util.Set<ValueSpecification> island) {
        if (body.stream().noneMatch(s -> s instanceof com.legend.protocol.spec.SqlIsland si
                && (CypherIslands.updates(si) || SqlIslands.isProgram(si)))) {
            return body;
        }
        List<ValueSpecification> out = new ArrayList<>();
        for (ValueSpecification stmt : body) {
            if (stmt instanceof com.legend.protocol.spec.SqlIsland si && CypherIslands.updates(si)) {
                List<ValueSpecification> written = CypherIslands.statements(si, ctx);
                island.addAll(written);
                out.addAll(written);
            } else if (stmt instanceof com.legend.protocol.spec.SqlIsland si && SqlIslands.isProgram(si)) {
                // a #SQL{...}# statement written in several statements (RETURNING, the writes design's leg 4; an ON
                // CONFLICT DO UPDATE's check of its keys, PR #67's second review)
                List<ValueSpecification> written = SqlIslands.statements(si,
                        source -> typer.comparing(Typer.Compared.UNREAD, () -> typer.synth(source, Env.empty())), ctx);
                island.addAll(written);
                out.addAll(written);
            } else {
                out.add(stmt);
            }
        }
        return out;
    }

    /**
     * A STATEMENT-level self-alias — {@code let query = $query} spelled
     * over a name already let-bound in the same statement scope (an
     * inlined helper's parameter re-bound under its caller's let name;
     * real pure would refuse the duplicate let outright) — re-binds the
     * OUTER alias, never the bare variable: a self-referential alias made
     * every later structural consumer (generateTestData's checker) see a
     * Variable and wall (batch 72a, 2026-09-05). Lambda-LOCAL lets are
     * untouched — the plan printer's injected {@code let v = $v}
     * Allocation lets shadow on purpose (Typer's lambda fold).
     */
    private static com.legend.protocol.spec.ValueSpecification selfAliasResolved(
            Env scope, String name, com.legend.protocol.spec.ValueSpecification rhs) {
        return rhs instanceof com.legend.protocol.spec.Variable v
                && v.name().equals(name)
                && scope.exprAlias(name).isPresent()
                ? scope.resolveAlias(rhs) : rhs;
    }

    private static String simpleName(String typeName) {
        int idx = typeName.lastIndexOf("::");
        return idx < 0 ? typeName : typeName.substring(idx + 2);
    }

    /** A statement of a body already taken up ({@link Typer#bodyOf}, {@link Typer#takenUp}), typed. */
    private TypedSpec statement(ValueSpecification vs, Env env) {
        return typer.synth(vs, env);
    }

    /**
     * Type-check a single expression &mdash; delegates to the {@link Typer}.
     * Package-private: the workhorse of {@link #check}, exercised directly by
     * in-package tests; not part of the public surface.
     */
    TypedSpec typeBody(ValueSpecification vs, Env env, Expected expected) {
        return typer.typeBody(vs, env, expected);
    }
}
