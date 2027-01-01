package com.legend.compiler.spec;

import com.legend.compiler.element.type.ExprType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The lexical environment for body type-checking: variable name &rarr; its
 * {@link ExprType}. Holds a function's parameters and (later) {@code let}
 * bindings and lambda parameters in scope. Immutable &mdash; {@link #with}
 * returns an extended copy, so nested scopes never mutate their parent.
 *
 * <p>Row-vs-Relation: the environment carries NO binding-kind bit. Whether
 * a variable holds one row (a bare struct) or a whole relation (wrapped
 * {@code Relation<T>}) is read off its TYPE &mdash; the split's whole point.
 */
public final class Env {

    private final Map<String, ExprType> vars;
    private final Map<String, com.legend.protocol.spec.ValueSpecification> exprAliases;
    private final boolean lenientNew;
    /** The mapping's set's function whose body this is ({@link #withSetFunction}); null in any other body. */
    private final @com.legend.base.Nullable SetFunction setFunction;
    /** The variables that stand for a set's row ({@link #withView}), by name. */
    private final Map<String, RowView> views;

    private Env(Map<String, ExprType> vars,
            Map<String, com.legend.protocol.spec.ValueSpecification> exprAliases,
            boolean lenientNew,
            @com.legend.base.Nullable SetFunction setFunction,
            Map<String, RowView> views) {
        this.vars = vars;
        this.exprAliases = exprAliases;
        this.lenientNew = lenientNew;
        this.setFunction = setFunction;
        this.views = views;
    }

    public static Env empty() {
        return new Env(Map.of(), Map.of(), false, null, Map.of());
    }

    /** The names of the variables in scope (IQ island, 2026-10-14, review 5's m1: an #IQ{...}# island matches a host
     *  variable's name to them as IQ matches names, without case). */
    public java.util.Set<String> names() {
        return java.util.Collections.unmodifiableSet(vars.keySet());
    }

    /** Look up a variable's type, empty if it is not in scope. */
    public Optional<ExprType> lookup(String name) {
        return Optional.ofNullable(vars.get(name));
    }

    /** A new environment with {@code name} bound to {@code type} (shadowing any
     * existing binding — including any syntactic alias under that name: a lambda
     * parameter shadowing a {@code let} must never substitute the outer
     * expression). */
    public Env with(String name, ExprType type) {
        Map<String, ExprType> next = new LinkedHashMap<>(vars);
        next.put(name, type);
        Map<String, RowView> nextViews = viewsUnder(name);
        if (exprAliases.containsKey(name)) {
            Map<String, com.legend.protocol.spec.ValueSpecification> nextAliases =
                    new LinkedHashMap<>(exprAliases);
            nextAliases.remove(name);
            return new Env(next, nextAliases, lenientNew, setFunction, nextViews);
        }
        return new Env(next, exprAliases, lenientNew, setFunction, nextViews);
    }

    /** The views left where {@code name} is bound anew: the binding is no view. A set's row keeps the name it has
     *  for itself ({@link RowView#own}). */
    private Map<String, RowView> viewsUnder(String name) {
        if (RowView.isOwn(name) && vars.containsKey(name)) {
            throw new com.legend.error.NotImplementedException("a variable named \"" + name
                    + "\" is not supported yet where a set's row has that name");
        }
        if (!views.containsKey(name)) {
            return views;
        }
        Map<String, RowView> next = new LinkedHashMap<>(views);
        next.remove(name);
        return next;
    }

    /** A new environment in which {@code name} stands for a set's row ({@code view}), whose type is {@code row}'s:
     *  a property of the variable is what the set reads for it, and the variable itself the row where the view gives
     *  it whole; where it does not, the name alone is unbound. A later binding of the name ({@link #with}) is no
     *  view. */
    public Env withView(String name, ExprType row, RowView view) {
        Env bound = with(name, row);
        Map<String, ExprType> held = bound.vars;
        if (!view.whole()) {
            held = new LinkedHashMap<>(held);
            held.remove(name);
        }
        Map<String, RowView> next = new LinkedHashMap<>(bound.views);
        next.put(name, view);
        return new Env(held, bound.exprAliases, lenientNew, setFunction, next);
    }

    /** The row {@code name} stands for ({@link #withView}); null for any other variable. */
    public @com.legend.base.Nullable RowView view(String name) {
        return views.isEmpty() ? null : views.get(name);
    }

    /** A {@code let} binding with its SYNTACTIC value alongside the type —
     * the checker-level substitution channel for the few checkers that need
     * SYNTAX, not just a type (match's branch collection through a let-bound
     * variable). Sound because pure's {@code let} is immutable and
     * referentially transparent; the Lowerer's {@code letBindings} applies
     * the same principle at lowering time. */
    public Env withLet(String name, ExprType type,
            com.legend.protocol.spec.ValueSpecification expr) {
        Map<String, ExprType> next = new LinkedHashMap<>(vars);
        next.put(name, type);
        Map<String, com.legend.protocol.spec.ValueSpecification> nextAliases =
                new LinkedHashMap<>(exprAliases);
        nextAliases.put(name, expr);
        return new Env(next, nextAliases, lenientNew, setFunction, viewsUnder(name));
    }

    /** The let-bound SYNTAX for {@code name}, empty when the name is not a
     * let binding in scope (or is shadowed). */
    public Optional<com.legend.protocol.spec.ValueSpecification> exprAlias(String name) {
        return Optional.ofNullable(exprAliases.get(name));
    }

    /** A DEFERRED let binding (bind-once, family A): the rhs is an
     * expression with no type outside a consuming call (a graph-fetch
     * tree, a mapped column spec), so the binding parks the RAW syntax
     * under the name — alias channel only, NO type entry. A consuming
     * checker resolves it via {@link #resolveAlias}; any other use fails
     * variable lookup loudly (the typer names the parked binding). The
     * rhs is static checker-structure, never evaluated, so statement
     * order is untouched. Any same-name var binding is dropped so a
     * stale type can never answer for the deferred name. */
    public Env withDeferred(String name,
            com.legend.protocol.spec.ValueSpecification expr) {
        Map<String, ExprType> next = vars;
        if (vars.containsKey(name)) {
            next = new LinkedHashMap<>(vars);
            next.remove(name);
        }
        Map<String, com.legend.protocol.spec.ValueSpecification> nextAliases =
                new LinkedHashMap<>(exprAliases);
        nextAliases.put(name, expr);
        return new Env(next, nextAliases, lenientNew, setFunction, viewsUnder(name));
    }

    /** Resolve {@code v} through the let-alias channel TRANSITIVELY: while
     * it is a variable whose name carries a let-bound syntactic alias, step
     * to that alias ({@code let m2 = $m1} chains). Sound for the same
     * reason as {@link #withLet}: pure lets are single-assignment and
     * referentially transparent, and shadowing binders already dropped
     * their alias in {@link #with} — the engine resolves the same way at
     * use sites (inScopeVars). Anything that is not an aliased variable
     * returns unchanged. */
    public com.legend.protocol.spec.ValueSpecification resolveAlias(
            com.legend.protocol.spec.ValueSpecification v) {
        // cycle guard: a helper parameter named like its caller's let
        // (loadAndTestExecution's runtime <- $runtime) self-aliases —
        // stepping stops at the first revisited name (the alias is
        // then the variable itself; plan-execute hang, 2026-09-01)
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (v instanceof com.legend.protocol.spec.Variable var) {
            if (!seen.add(var.name())) {
                return v;
            }
            com.legend.protocol.spec.ValueSpecification next =
                    exprAliases.get(var.name());
            if (next == null) {
                return v;
            }
            v = next;
        }
        return v;
    }

    /** The let-bound alias of the variable named {@code name}, stepped transitively as {@link #resolveAlias} does;
     *  null when it has none (a parameter, a lambda binder, an unaliased let). */
    public com.legend.protocol.spec.@com.legend.base.Nullable ValueSpecification aliasOf(String name) {
        com.legend.protocol.spec.ValueSpecification next = exprAliases.get(name);
        return next == null ? null : resolveAlias(next);
    }

    /** The whole let-alias channel (name &rarr; raw rhs), for consumers
     * that must CLOSE a captured expression over its free let references
     * (the test-data-generation checkers substitute into their query
     * lambda &mdash; the walls' named {@code SourceSubst} mechanism). */
    public Map<String, com.legend.protocol.spec.ValueSpecification> aliases() {
        return java.util.Collections.unmodifiableMap(exprAliases);
    }

    /** GENERATED-SOURCE escape for the ^new missing-required
     * validation — real pure's NewValidator carries the same escape
     * ({@code isNewValidationExceptionSource}): mapping-SYNTHESIZED
     * ctor bodies legitimately construct partial instances (a mapping
     * maps a SUBSET of properties). Set by SpecCompiler for
     * {@code $class$}-marked synth functions; user-written ^new is
     * always validated. */
    public Env withLenientNew() {
        return new Env(vars, exprAliases, true, setFunction, views);
    }

    public boolean lenientNew() {
        return lenientNew;
    }

    /** A SET'S FUNCTION ({@code $class$}-marked, the generated-source escape's first case): besides the escape, what
     *  lite cannot do of a property its constructor binds stands in the property's place as a refusal
     *  ({@code typed.TypedRefusal}), so a query that does not read the property answers. In a relational set's
     *  ({@code relational}: written in the relational language, which no upstream types when it compiles a mapping) so
     *  does any other error of the property's value; in any other set's, the user's Pure, that is the body's error, as
     *  every error is in a property's default value, the escape's other case. {@code refusals}: this function's, each
     *  added as the typer writes it ({@link #refused}), so its compile knows whether its body holds any without
     *  walking it. */
    public Env withSetFunction(java.util.List<com.legend.compiler.spec.typed.TypedRefusal> refusals,
            boolean relational) {
        return new Env(vars, exprAliases, true, new SetFunction(refusals, relational), views);
    }

    /** A set's function. {@code refusals}: the properties the typer refused in it, each added as it is written.
     *  {@code relational}: whether it is written in the relational language. */
    private record SetFunction(java.util.List<com.legend.compiler.spec.typed.TypedRefusal> refusals,
            boolean relational) {
    }

    /** Whether this is the body of a relational set's function. */
    boolean relationalSet() {
        return setFunction != null && setFunction.relational();
    }

    /** Whether {@code error}, met in the value of a property a constructor binds, is that property's refusal and not
     *  the body's error ({@link #withSetFunction}). */
    boolean leaves(RuntimeException error) {
        return setFunction != null
                && (setFunction.relational() || error instanceof com.legend.error.NotImplementedException);
    }

    /** A property the typer refused in this set function's constructor. */
    void refused(com.legend.compiler.spec.typed.TypedRefusal refusal) {
        java.util.Objects.requireNonNull(setFunction, "a refusal outside a set function").refusals().add(refusal);
    }
}
