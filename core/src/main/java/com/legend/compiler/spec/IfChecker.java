package com.legend.compiler.spec;

import com.legend.error.TypeInferenceException;

import com.legend.platform.CoreFn;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;
import java.util.Optional;

/**
 * {@code if(cond, |then, |else)} (engine {@code IfChecker}): condition is Boolean;
 * result is the branches' common supertype at their common multiplicity.
 *
 * <p>{@code if} cannot run full {@code resolveOverload} &mdash; its branch params
 * are thunks ({@code Function<{->T[m]}>}) that don't match compiled-lambda types,
 * and its result is a <em>join</em> (least upper bound) over the branch types,
 * which unification cannot compute. But it still does <strong>not ignore</strong>
 * the signature: the condition's expected type is <em>sourced</em> from {@code if}'s
 * registered first param (Boolean), not hardcoded, so a contract change tracks here.
 */
final class IfChecker {

    private IfChecker() {
    }

    static TypedSpec check(Typer t, AppliedFunction af, Env env) {
        List<ValueSpecification> args = af.parameters();
        // The CONDLIST overload (real if.pure: if(condList:Pair<Function<
        // {->Boolean}>, Function<{->T}>>[*], last)) — its real-pure body
        // FOLDS the pairs into nested if()s; the emission here is that
        // fold, thunks β-reduced (the TypedMatch precedent).
        if (args.size() == 2
                && args.get(0) instanceof com.legend.protocol.spec.PureCollection pairs) {
            return multiIf(t, pairs, args.get(1), env);
        }
        // A BARE pair is the one-element condList (real if.pure overload
        // if(cond:Pair<...>[1], last) — pair(|c,|v)->if(|else)).
        if (args.size() == 2
                && args.get(0) instanceof AppliedFunction pf
                && com.legend.compiler.ResolvedNames.names(pf, com.legend.compiler.element.type.PlatformTypes.PAIR_FN)
                && pf.parameters().size() == 2) {
            return multiIf(t, new com.legend.protocol.spec.PureCollection(
                    List.of(args.get(0))), args.get(1), env);
        }
        TypedSpec cond = condition(t, t.synth(args.get(0), env), t.functionCandidates(af));
        TypedSpec thenBranch = thunkBody(t, args.get(1), env);
        return of(t, cond, thenBranch, args.size() > 2 ? Optional.of(thunkBody(t, args.get(2), env)) : Optional.empty());
    }

    /** {@code cond}, checked to be the one Boolean an {@code if} of the signatures {@code ifSigs} tests. */
    static TypedSpec condition(Typer t, TypedSpec cond, List<com.legend.compiler.element.TypedFunction> ifSigs) {
        if (ifSigs.isEmpty()) {
            throw new TypeInferenceException("no registered signature for 'if'");
        }
        Type expectedCond = ifSigs.get(0).parameters().get(0).type();   // Boolean, from the signature
        t.kernel().unify(expectedCond, cond.info().type(), new Bindings());   // condition must conform
        // Real Pure: if(test:Boolean[1], ...) — the condition's MULTIPLICITY
        // is part of the signature too; Boolean[0..1]/[*] must not slip by.
        if (!(cond.info().multiplicity() instanceof Multiplicity.Bounded b)
                || b.lower() != 1 || b.upper() == null || b.upper() != 1) {
            throw new TypeInferenceException("if condition must be Boolean[1], got multiplicity "
                    + cond.info().multiplicity());
        }
        return cond;
    }

    /** {@code if(cond, |thenBranch, |elseBranch)} of a condition checked ({@link #condition}) and its branches. */
    static TypedIf of(Typer t, TypedSpec cond, TypedSpec thenBranch, Optional<TypedSpec> elseBranch) {
        Type result = elseBranch
                .map(e -> t.kernel().commonSupertype(thenBranch.info().type(), e.info().type()))
                .orElse(thenBranch.info().type());
        // Result multiplicity is the branches' shared `m` (real-pure if<T|m>:T[m]) — the common
        // multiplicity of the two branches, NOT a hardcoded [1]. An else-less if is optional (the
        // false path yields nothing). Fixes engine-lite's unconditional [1] (§4.2 flagged bug).
        Multiplicity resultMult = elseBranch
                .map(e -> Multiplicity.union(thenBranch.info().multiplicity(),
                        e.info().multiplicity()))
                .orElse(optional(thenBranch.info().multiplicity()));
        return new TypedIf(cond, thenBranch, elseBranch, new ExprType(result, resultMult));
    }

    /**
     * The condList fold: each element must be a LITERAL pair(|cond, |value);
     * the chain nests right — if(c1, v1, if(c2, v2, last)). Validated against
     * the registered condList signature's shape (two args, pair collection).
     */
    private static TypedIf multiIf(Typer t, com.legend.protocol.spec.PureCollection pairs,
            ValueSpecification last, Env env) {
        TypedSpec chain = thunkBody(t, last, env);
        Type result = chain.info().type();
        Multiplicity resultMult = chain.info().multiplicity();
        List<ValueSpecification> elements = pairs.values();
        TypedIf out = null;
        for (int i = elements.size() - 1; i >= 0; i--) {
            // EXACT names only — a user function merely ENDING in "pair"
            // must not be hijacked and silently never called (audit; the
            // exact-FQN identification rule).
            if (!(elements.get(i) instanceof AppliedFunction pf)
                    || !com.legend.compiler.ResolvedNames.names(pf, com.legend.compiler.element.type.PlatformTypes.PAIR_FN)
                    || pf.parameters().size() != 2) {
                throw new TypeInferenceException("if(condList, last) expects literal"
                        + " pair(|cond, |value) elements");
            }
            TypedSpec cond = thunkBody(t, pf.parameters().get(0), env);
            t.kernel().unify(Type.Primitive.BOOLEAN, cond.info().type(), new Bindings());
            if (!(cond.info().multiplicity() instanceof Multiplicity.Bounded cb)
                    || cb.lower() != 1 || cb.upper() == null || cb.upper() != 1) {
                throw new TypeInferenceException("if condition must be Boolean[1],"
                        + " got multiplicity " + cond.info().multiplicity());
            }
            TypedSpec value = thunkBody(t, pf.parameters().get(1), env);
            result = t.kernel().commonSupertype(result, value.info().type());
            resultMult = Multiplicity.union(resultMult, value.info().multiplicity());
            TypedSpec elseB = out == null ? chain : out;
            out = new TypedIf(cond, value, Optional.of(elseB),
                    new ExprType(result, resultMult));
        }
        if (out == null) {
            throw new TypeInferenceException("if(condList, last) needs at least one pair");
        }
        return out;
    }

    /** Make a multiplicity optional ({@code lower = 0}) &mdash; an else-less branch may yield nothing. */
    private static Multiplicity optional(Multiplicity m) {
        return m instanceof Multiplicity.Bounded b ? new Multiplicity.Bounded(0, b.upper()) : m;
    }

    /** Type the body of a zero-parameter lambda thunk ({@code |expr}) in the current scope.
     * Multi-statement thunks ({@code |let a = x; expr;}) fold through the shared
     * {@link SourceSubst#inlineLets} funnel first (the #85 rule for parameterized lambdas). */
    private static TypedSpec thunkBody(Typer t, ValueSpecification vs, Env env) {
        if (!(vs instanceof LambdaFunction lam) || !lam.parameters().isEmpty()) {
            throw new TypeInferenceException("expected a zero-parameter single-expression thunk");
        }
        // the shared body rule: lets inline, fail/assert prefixes guard
        return t.synthBody(lam, env);
    }

    /** The corpus's {@code | fail('...'); expr;} branch shape (toDDL
     * getTable): {@code fail} ALWAYS throws, so the branch IS the fail
     * call — emitted with the FINAL expression's static type (bottom
     * spirit: the value is unreachable, the throw effect exact). Null =
     * not this shape. */
    static @com.legend.base.Nullable TypedSpec failThenValue(Typer t, LambdaFunction lam, Env env) {
        List<ValueSpecification> stmts = lam.body();
        if (stmts.size() < 2) {
            return null;
        }
        List<TypedSpec> body = new java.util.ArrayList<>(stmts.size());
        for (int i = 0; i < stmts.size() - 1; i++) {
            TypedSpec s = t.synth(stmts.get(i), env);
            if (!fails(s)) {
                return null;
            }
            body.add(s);
        }
        body.add(t.synth(stmts.get(stmts.size() - 1), env));
        return failThenValue(body);
    }

    /** {@code body}, the statements of a branch typed, where each before the last is a {@code fail}: the first,
     *  typed as the last. Null for any other body. */
    static @com.legend.base.Nullable TypedSpec failThenValue(List<TypedSpec> body) {
        if (body.size() < 2) {
            return null;
        }
        for (TypedSpec statement : body.subList(0, body.size() - 1)) {
            if (!fails(statement)) {
                return null;
            }
        }
        var fail = (com.legend.compiler.spec.typed.TypedNativeCall) body.get(0);
        // the fail's own place kept (the audit of e13a9c6d: an assertError over the body reads it)
        return new com.legend.compiler.spec.typed.TypedNativeCall(
                fail.callee(), fail.args(), body.get(body.size() - 1).info(), fail.pos());
    }

    private static boolean fails(TypedSpec statement) {
        return statement instanceof com.legend.compiler.spec.typed.TypedNativeCall nc
                && "meta::pure::functions::asserts::fail".equals(nc.callee().qualifiedName());
    }
}
