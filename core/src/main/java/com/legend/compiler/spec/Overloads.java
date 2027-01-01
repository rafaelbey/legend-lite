package com.legend.compiler.spec;

import com.legend.error.SchemaInvariantException;

import com.legend.error.TypeInferenceException;

import com.legend.platform.CoreFn;
import com.legend.compiler.element.type.ExprType;
import com.legend.builtin.Pure;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.Property;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedAggColSpec;
import com.legend.compiler.spec.typed.TypedAggColSpecArray;
import com.legend.compiler.spec.typed.TypedCBoolean;
import com.legend.compiler.spec.typed.TypedCDate;
import com.legend.compiler.spec.typed.TypedCLatestDate;
import com.legend.compiler.spec.typed.TypedCTime;
import com.legend.compiler.spec.typed.TypedCDecimal;
import com.legend.compiler.spec.typed.TypedCFloat;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedColSpec;
import com.legend.compiler.spec.typed.TypedColSpecArray;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedEnumValue;
import com.legend.compiler.spec.typed.TypedSortInfo;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedFuncColSpec;
import com.legend.compiler.spec.typed.TypedFuncColSpecArray;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedPackageableRef;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTypeRef;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.AppliedProperty;
import com.legend.protocol.TypeExpression;
import com.legend.protocol.spec.CBoolean;
import com.legend.protocol.spec.CDate;
import com.legend.protocol.spec.CLatestDate;
import com.legend.protocol.spec.CTime;
import com.legend.protocol.spec.CDecimal;
import com.legend.protocol.spec.CFloat;
import com.legend.protocol.spec.CInteger;
import com.legend.protocol.spec.PathLiteral;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.ColSpec;
import com.legend.protocol.spec.ColSpecArray;
import com.legend.protocol.spec.EnumValue;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.NewInstance;
import com.legend.protocol.spec.NewInstanceCast;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.PureCollection;
import com.legend.values.PureDateLiteral;
import com.legend.protocol.spec.TypeAnnotation;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The typer's OVERLOAD MACHINERY: the generic application rule ({@link #applyGeneric}), the candidate sets
 * ({@link #functionCandidates}), the ranking and the retry over deferred lambda and column-spec arguments
 * ({@link #checkGeneric}, {@code checkWithDeferred}), lambda typing against a formal, and the NormalizeRequired and
 * schema-erased inlining the generic path performs. Moved out of {@code Typer} whole by execution plan W1.6
 * (2026-09-29), a pure move: W3.2 and W3.3 replace this machinery with the reference's matcher and candidate loop, and
 * it now has one home to replace. {@code Typer} keeps one-line delegates, so callers are unchanged.
 */
final class Overloads {

    private final Typer t;
    private final ModelContext ctx;
    private final InferenceKernel kernel;

    Overloads(Typer t, ModelContext ctx, InferenceKernel kernel) {
        this.t = t;
        this.ctx = ctx;
        this.kernel = kernel;
    }

    private TypedSpec synth(ValueSpecification vs, Env env) {
        return t.synth(vs, env);
    }

    private Type namedType(TypeExpression te) {
        return t.namedType(te);
    }

    /**
     * The one generic application rule (engine {@code ScalarChecker}): type the
     * arguments, resolve the overload against the registered signatures, and read
     * the output from the resolved return (§5) &mdash; emitting the plain call
     * node. Checkers whose non-structural overloads ride this path (collection
     * {@code sort}, non-{@code ^} {@code new}) call it directly.
     */
    TypedSpec applyGeneric(AppliedFunction af, Env env) {
        com.legend.protocol.spec.ValueSpecification coerced = CallShapes.toMultiplicityDesugar(af);
        if (coerced != null) {
            return synth(coerced, env);
        }
        TypedSpec autoMapped = CallShapes.autoMapReceiver(t, af, env);
        if (autoMapped != null) {
            return autoMapped;
        }
        Application a = checkGeneric(af, env);
        // format's %s slots print a CLASS-typed argument by its own
        // toString() (real pure's format calls toString per value): rewrite
        // those slots as `$arg->toString()` and type the call again — the
        // receiver's own body runs (derivedShadow); the rewritten slots are
        // Strings, so the second pass finds nothing to rewrite
        AppliedFunction printed = CallShapes.formatSlotsByToString(af, a);
        if (printed != null) {
            return applyGeneric(printed, env);
        }
        // MONOMORPHIZE AT THE APPLICATION: an executed call has its
        // arguments here; inside a stored lambda literal there are none
        // yet, so the call keeps its signature typing (the engine types
        // a closure body by signatures too; it pastes nothing)
        if (requiresNormalization(a.chosen()) && storedLambdas.isEmpty()) {
            // (a lambda the caller wrote into the call stays the caller's code inside the body: Typer.callerLambdas)
            af.parameters().forEach(t::writtenHere);
            return expanded(a, af.parameters(), env);
        }
        TypedSpec shadow = derivedShadow(af, a, env);
        if (shadow != null) {
            return shadow;
        }
        return applied(a.chosen(), a.args(), a.out(), af.pos(), env);
    }

    /** The body of the function {@code a} applies, typed into its call ({@link #inlineNormalized}). */
    private TypedSpec expanded(Application a, @com.legend.base.Nullable List<ValueSpecification> written, Env env) {
        // a function's body typed into the call: a body the query reaches, for the comparison setting (the edition
        // program's step 2b, 2026-11-26; until then never read, B3 step 5)
        // (in the function's own edition: P4, 2026-12-02; whether it is another than the caller's, asked before
        // the body's edition is taken up)
        boolean anotherEdition = t.ofAnotherEdition(a.chosen());
        TypedSpec inlined = t.inEditionOf(a.chosen().qualifiedName(), () -> t.comparing(t.whoseBody(a.chosen())
                == Typer.Compared.UNREAD ? Typer.Compared.UNREAD : Typer.Compared.GENERIC_BODY,
                a.chosen().qualifiedName(), () -> inlineNormalized(written, a, env, anotherEdition)));
        // a function declared to return a TabularDataSet returns a legacy TDS, whatever its body is written with
        return LegacyTdsColumns.asDeclared(ctx, a.chosen(), inlined);
    }

    /** Leg 6a — the receiver's OWN qualified property SHADOWS an
     * Any-first native: real pure routes property access FIRST and
     * consults the function library only when no property matched
     * (FunctionExpressionProcessor's ordering) — ClassWithComplexToString
     * declares {@code toString()} and {@code ->toString()} runs IT, not
     * {@code string::toString(Any)}. Decided AFTER one ordinary typing
     * pass (no double typing on the common path): the chosen native's
     * first parameter must be the TOP type (a catch-all — an
     * exact-typed native is more specific than the property and keeps
     * winning), the typed receiver's class must declare the same-name
     * {@code Property.Derived} at matching arity, and the rewrite
     * re-enters through the ordinary externalized-body route (the
     * shadow target is a user function, so no re-shadowing recursion). */
    private @com.legend.base.Nullable TypedSpec derivedShadow(AppliedFunction af,
            Application a, Env env) {
        if (af.parameters().isEmpty() || !a.chosen().isNative()
                || a.chosen().parameters().isEmpty()
                || !com.legend.compiler.element.type.PlatformTypes.isAny(
                        a.chosen().parameters().get(0).type())) {
            return null;
        }
        TypedSpec recv = a.args().get(0);
        String classFqn = recv.info().type() instanceof Type.ClassType ct ? ct.fqn()
                : recv.info().type() instanceof Type.GenericType g ? g.rawFqn() : null;
        if (classFqn == null
                || recv.info().multiplicity() instanceof Multiplicity.Bounded rb
                        && rb.isMany()) {
            return null;
        }
        // by the function's SIMPLE name: a fully qualified spelling of the
        // native (`->meta::pure::functions::string::toString()`, the PCT
        // printer's form) names the same call and real pure routes the
        // receiver's own toString() all the same (testPairToString, batch 152)
        int cut = af.function().lastIndexOf("::");
        String simple = cut < 0 ? af.function() : af.function().substring(cut + 2);
        if (!(ctx.findProperty(classFqn, simple).orElse(null)
                        instanceof Property.Derived d)
                || d.parameters().size() != af.parameters().size() - 1) {
            return null;
        }
        java.util.List<ValueSpecification> qargs = new ArrayList<>(af.parameters());
        if (!(recv.info().multiplicity() instanceof Multiplicity.Bounded rb1
                && rb1.lower() == 1)) {
            // the same [0..1]-runs-like-[1] conformance spelling as the
            // main derived route (ledger cluster 48)
            qargs.set(0, Calls.exact(com.legend.builtin.Pure.Lite.TRUST_ONE,
                    List.of(qargs.get(0))));
        }
        com.legend.builtin.DecisionProbe.lifted(af.propertyCall() ? "qp-owned:dot" : "qp-owned:call", simple, d.bodyFunctionFqn(), ctx.findFunction(d.bodyFunctionFqn()).size());
        return applyGeneric(Calls.exact(d.bodyFunctionFqn(), qargs), env);
    }

    /** Phase 1c (One-Platform Plan): {@code executeInDb} with a LITERAL
     * single READ types as the RELATION it produces, columns late-bound
     * (the dynamic-pivot rule; the execution boundary stamps the real
     * schema), and a {@code fetchDb*} catalog call with literal patterns
     * as its grid, of the declared schema ({@link CatalogGrids#grid}).
     * The spec surface stays byte-identical
     * ({@code executeInDb: ResultSet[1]}); the TYPE is the platform's,
     * exactly as TDS types as its relation. Statement shapes (DDL, DML,
     * multi-statement blobs) keep the declared opaque handle — they are
     * EFFECTS and ride the execute-once path. */
    private TypedSpec rawGridOrSelf(TypedSpec call, Env env) {
        if (!(call instanceof TypedNativeCall nc)) {
            return call;
        }
        String fqn = nc.callee().qualifiedName();
        String sql = null;
        // executeInDb or legend-engine's own (ruling 7): one effect, by its overloads' ids
        if ((com.legend.builtin.NativeFn.Effect.of(nc.callee().id()).orElse(null)
                        == com.legend.builtin.NativeFn.Effect.EXECUTE_IN_DB
                    || com.legend.compiler.element.type.PlatformTypes.EXECUTE_IN_DB_TO_TDS.equals(fqn))
                && !nc.args().isEmpty()
                && nc.args().get(0) instanceof
                        com.legend.compiler.spec.typed.TypedCString lit
                && com.legend.sql.RawSql.isSingleQuery(lit.value())) {
            sql = com.legend.sql.RawSql.splitStatements(lit.value()).get(0);
        } else if (com.legend.builtin.NativeFn.Carrier.fetchDbGrid(nc.callee().id()) != null) {
            TypedSpec grid = CatalogGrids.grid(nc);
            return grid != null ? grid : call;
        }
        if (sql == null) {
            return call;
        }
        // the text's language: the database its connection argument declares (decision D2); a grid the function
        // declares a TabularDataSet (executeInDbToTDS) is a legacy TDS's, of the class it declares
        Type grid = Type.relation(Type.RelationType.lateBound());
        Type declared = nc.callee().returnType();
        if (TdsErasure.isTds(ctx, declared)) {
            grid = Type.legacyTdsOf(grid, declared instanceof Type.ClassType c ? c.fqn()
                    : ((Type.GenericType) declared).rawFqn());
        }
        return new com.legend.compiler.spec.typed.TypedRawSqlRelation(
                sql, nc.args().size() > 1 ? declaredDatabase(nc.args().get(1), env) : null, ExprType.one(grid));
    }

    /** The database a connection argument declares (decision D2), read at typing as from() reads its runtime
     *  (FromChecker): a let-bound variable through its alias, typed; a helper's body read raw. Null when it cannot be
     *  read. */
    private @com.legend.base.Nullable String declaredDatabase(TypedSpec connection, Env env) {
        return com.legend.compiler.spec.typed.ExecutionContext.declaredDatabase(connection,
                com.legend.compiler.spec.typed.ExecutionContext.reader()
                        .overloads(ctx::findFunction).bind(LetChecker.values(t, env)));
    }

    /**
     * Engine {@code <<functionType.NormalizeRequiredFunction>>} doctrine: a
     * TDS-erased module function's body COMPUTES the plan (its schema
     * expressions read {@code .columns} facts and build colspecs), so it is
     * normalized away at its CALL SITE — β-substitute the raw arguments into
     * the parsed body, statically fold the schema vocabulary
     * ({@link StaticFold}), and type the result in the caller's env. The
     * gate is the stereotype, plus the TDS-erased helper shape those
     * functions call privately ({@code TDSColumn[*]} params —
     * {@code extendMatchColumns}): a signature over the schema-erasing
     * nominals cannot type standalone, only monomorphized.
     */
    private boolean requiresNormalization(TypedFunction f) {
        if (f.isNative() || f.body().isEmpty() || f.definition() == null) {
            return false;
        }
        boolean stereotyped = f.definition().stereotypes().stream()
                .anyMatch(s -> s.stereotypeName().equals("NormalizeRequiredFunction"));
        // a function GENERIC OVER RELATIONS is expanded at its call too (RelationGenerics, docs/SEMANTICS_REGISTER.md
        // S112): its body is typed over the call's own tables
        return stereotyped || RelationGenerics.of(f) || f.parameters().stream()
                .anyMatch(p -> isSchemaErased(p.type()))
                || isSchemaErased(f.returnType());
    }

    private static boolean isSchemaErased(com.legend.compiler.element.type.Type t) {
        // a FUNCTION over the erased nominals is itself erased — a helper
        // returning Function<{TDSRow[1]->Boolean[1]}> exists only inlined
        // (bare or Function<{...}>-wrapped alike)
        // the ERASED ROW itself (TDSRow in a type position — PlatformTypes.eraseTdsRow)
        if (t instanceof com.legend.compiler.element.type.Type.RelationType r && r.isLateBound()) {
            return true;
        }
        com.legend.compiler.element.type.Type.FunctionType ft = asFunctionType(t);
        if (ft != null) {
            return ft.params().stream().anyMatch(p -> isSchemaErased(p.type()))
                    || isSchemaErased(ft.result().type());
        }
        String raw = switch (t) {
            case com.legend.compiler.element.type.Type.ClassType c -> c.fqn();
            case com.legend.compiler.element.type.Type.GenericType g -> g.rawFqn();
            default -> null;
        };
        return com.legend.compiler.element.type.PlatformTypes.TABULAR_DATA_SET.equals(raw)
                || com.legend.compiler.element.type.PlatformTypes.TDS_ROW.equals(raw)
                || "meta::pure::tds::TDSColumn".equals(raw)
                // column specs are PLAN vocabulary — a spec-building helper
                // (getCols():ColumnSpecification<T>[*]) exists only inlined.
                // The bare spellings appear because module signatures keep
                // the IMPORT-scoped name unresolved (corpus testSimple.pure
                // declares `ColumnSpecification<Person>` under an import) —
                // retire them when signature types resolve through imports.
                || "meta::pure::tds::ColumnSpecification".equals(raw)
                || "meta::pure::tds::BasicColumnSpecification".equals(raw)
                || "ColumnSpecification".equals(raw)
                || "BasicColumnSpecification".equals(raw)
                // aggregate specs are the same plan vocabulary (legacy
                // groupBy's agg(mapFn, aggFn) literals)
                || "meta::pure::functions::collection::AggregateValue".equals(raw)
                || "AggregateValue".equals(raw);
    }

    private final java.util.ArrayDeque<com.legend.model.FunctionId> normalizing = new java.util.ArrayDeque<>();
    /** A record FIELD's value: a lambda literal there is STORED — it has no
     * application at this site (a let-bound lambda the same body applies
     * does, and keeps the eager paste: the TDS-extension programs rely on
     * it — measured, batch 147). */
    TypedSpec synthRecordField(ValueSpecification v, Env env) {
        if (!(v instanceof LambdaFunction lf)) {
            return synth(v, env);
        }
        storedLambdas.push(lf);
        try {
            return synth(v, env);
        } finally {
            storedLambdas.pop();
        }
    }

    /** The RECORD-FIELD lambda literals enclosing the current position (an
     * explicit frame stack, like {@code normalizing}). Monomorphization
     * needs an application: inside such a literal a schema-dependent helper
     * call is typed by its signature and pasted only when the closure is
     * applied (Phase 5 batch 147, row 15). */
    private final java.util.ArrayDeque<LambdaFunction> storedLambdas = new java.util.ArrayDeque<>();

    /** How deep one function may be expanded within itself: a call nested in another's argument (a mean of a mean)
     *  is typed with the outer's arguments, before the outer expands, and its typing read in the outer's body -- never
     *  an expansion within it (2026-10-28: a chain of any length of one function); a body that calls itself expands
     *  without end, and is stopped here (the 2026-10-26 relation-generic library: the guard had been "the same function
     *  anywhere on the stack", which refused a call nested in another's argument as recursion). */
    private static final int MAX_NESTED_EXPANSIONS = 16;


    /** {@code written}: the call's arguments as they were written; null for a set's call, whose arguments its body
     *  reads as they are typed. */
    private TypedSpec inlineNormalized(@com.legend.base.Nullable List<ValueSpecification> written, Application a, Env env,
            boolean anotherEdition) {
        TypedFunction chosen = a.chosen();
        com.legend.model.FunctionId key = chosen.id();
        if (java.util.Collections.frequency(normalizing, key) >= MAX_NESTED_EXPANSIONS) {
            throw new TypeInferenceException("recursive NormalizeRequired function '"
                    + chosen.qualifiedName() + "' cannot be inlined: it expands within itself more than "
                    + MAX_NESTED_EXPANSIONS + " deep (" + key + ")");
        }
        // A TABLE A LET NAMES, READ MORE THAN ONCE (2026-12-12): Pure's let binds one value. Spliced at each read, the
        // body's table was typed, inlined and written once per read -- the exponential average's block totals joined
        // back onto the rows they total wrote the rows' query twice, and three stacked averages compounded it. Such a
        // let -- its value a call every function of its name and arity declares a table -- stays a statement through
        // the passes below and is bound once (typedWithLets); every other let is spliced, so its reads fold as before.
        java.util.Set<String> readTwice = SourceSubst.letsReadTwice(t.bodyOf(chosen), this::declaresATable);
        LambdaFunction folded = SourceSubst.inlineLets(
                new LambdaFunction(List.of(), t.bodyOf(chosen)), readTwice);
        if (folded == null) {
            throw new TypeInferenceException("NormalizeRequired function '"
                    + chosen.qualifiedName()
                    + "' has non-let intermediate statements — cannot inline");
        }
        // each argument spliced in for its parameter -- a table the call typed already (the chain the call is on: a call
        // of a generic function over the answer of another) typed once: the body's static fold keeps it as it is (its own
        // calls folded where they were typed; a `.columns` the fold reads is its typing's) and the body's typing finds it
        // by its node (Typer.withPretyped) -- else each call of a chain types the chain under it twice, its check and its
        // body, and a chain of k calls planned in 2^k (the focused Pure audit, 2026-10-28: 16 calls of the library 13 s)
        if (a.args().size() != chosen.parameters().size()) {
            throw new IllegalStateException("typer bug: " + chosen.qualifiedName() + " typed with " + a.args().size()
                    + " argument(s) for its " + chosen.parameters().size() + " parameter(s)");
        }
        java.util.Map<String, ValueSpecification> subst = new java.util.LinkedHashMap<>();
        java.util.IdentityHashMap<ValueSpecification, TypedSpec> typedArgs = new java.util.IdentityHashMap<>();
        for (int i = 0; written != null && i < chosen.parameters().size(); i++) {
            ValueSpecification arg = written.get(i);
            TypedSpec typedArg = a.args().get(i);
            subst.put(chosen.parameters().get(i).name(), arg);
            if (!(arg instanceof LambdaFunction) && Type.schemaView(typedArg.info().type()) != null) {
                typedArgs.put(arg, typedArg);
            } else if (!(arg instanceof LambdaFunction) && anotherEdition) {
                // P4 (the audit of the proof's B2, 2026-12-02): an argument the caller wrote is the caller's code, of
                // the caller's edition: kept as the caller typed it, never typed again in the body's edition
                typedArgs.put(arg, typedArg);
            } else if (t.holdsAQueryAnswer(typedArg)) {
                // an argument written in the body a door receives keeps the setting's answers for the query: the body
                // is typed as a body, its argument as the caller typed it (B3 step 5a's review, M1, 2026-11-25; by the
                // answers' identity since the edition program's step 2b, when a door's answer stopped being a marker)
                typedArgs.put(arg, typedArg);
            }
        }
        // α-hygiene (the UserCallInliner rule at source level): the body's
        // lambda binders rename to fresh _nr<N> — a caller variable spelled
        // like a body binder (corpus: `let r = execute(...)` vs the body's
        // `filter(r:TDSRow[1]|…)`) must never be captured by the splice.
        // and a function generic over relations renames the columns its body makes for its own use, before the
        // call's arguments are in it (ColumnHygiene; the user, 2026-10-27)
        // (a body with lets kept passes as its lambda of statements: each pass walks a lambda's lets)
        ValueSpecification own = alpha.apply(readTwice.isEmpty() ? folded.body().get(0) : folded);
        boolean generic = RelationGenerics.of(chosen);
        ColumnHygiene.Renamed hygienic = generic
                ? columns.apply(own, chosen.returnType(), takenColumns(written == null ? List.of() : written, a))
                : new ColumnHygiene.Renamed(own, java.util.Map.of());
        ValueSpecification body = written == null ? standing(chosen, hygienic.body(), a.args(), typedArgs)
                : SourceSubst.substitute(hygienic.body(), subst);
        normalizing.push(key);
        try {
            TypedSpec typed = t.withPretyped(typedArgs, () -> readTwice.isEmpty()
                    ? synth(new StaticFold(t, env).fold(body), env)
                    : typedWithLets((LambdaFunction) body, env));
            if (generic) {
                holdToDeclared(chosen, a.out(), typed);
            }
            return typed;
        } catch (TypeInferenceException e) {
            String said = e.getMessage();
            if (hygienic.written().isEmpty() || said == null) {
                throw e;
            }
            throw restored(e, hygienic);
        } finally {
            normalizing.pop();
        }
    }

    /** {@code body}, {@code chosen}'s, whose parameters are variables of its own, each of them put in {@code typed}
     *  with the argument it stands for. */
    private ValueSpecification standing(TypedFunction chosen, ValueSpecification body, List<TypedSpec> args,
            java.util.Map<ValueSpecification, TypedSpec> typed) {
        AlphaRename.Apart own = alpha.apart(chosen.parameters().stream()
                .map(com.legend.compiler.element.TypedParameter::name).toList(), body);
        for (int i = 0; i < args.size(); i++) {
            com.legend.protocol.spec.Variable read = own.parameters().get(i);
            if (read != null) {
                typed.put(read, args.get(i));
            }
        }
        return own.body();
    }

    /** Whether every function {@code call} may be, of its arity, declares a table as its answer: a let of its value is a
     *  table, whatever the call's arguments (SourceSubst.letsReadTwice). */
    private boolean declaresATable(AppliedFunction call) {
        List<TypedFunction> may = functionCandidates(call).stream()
                .filter(f -> f.parameters().size() == call.parameters().size()).toList();
        return !may.isEmpty() && may.stream().allMatch(f -> Type.isRelation(f.returnType()));
    }

    /**
     * An expanded body whose tables a let names and the body reads more than once were kept
     * ({@link SourceSubst#letsReadTwice}), typed in {@code env}: each such let's value folded and typed once, on its
     * own, as Pure types a let, and bound to its name, the rest typed with the name in scope --
     * {@code {b | rest}->eval(value)}, the binding the inliner substitutes by reference
     * ({@code UserCallInliner.reduceEval}), so the one table stands at each read and the planner writes it once
     * ({@code lowering.SharedRelations}).
     */
    private TypedSpec typedWithLets(LambdaFunction body, Env env) {
        List<ValueSpecification> statements = body.body();
        List<String> names = new ArrayList<>();
        List<TypedSpec> values = new ArrayList<>();
        Env scope = env;
        for (ValueSpecification statement : statements.subList(0, statements.size() - 1)) {
            CString name = SourceSubst.letName(statement);
            if (name == null) {
                throw new IllegalStateException("typer bug: a kept let's statement is no longer a let: " + statement);
            }
            TypedSpec value = synth(new StaticFold(t, scope).fold(((AppliedFunction) statement).parameters().get(1)),
                    scope);
            if (!Type.isRelation(value.info().type())) {
                throw new IllegalStateException("typer bug: the let '" + name.value() + "', a call every function of"
                        + " its name declares a table, typed " + value.info().type().typeName());
            }
            names.add(name.value());
            values.add(value);
            scope = scope.with(name.value(), value.info());
        }
        TypedSpec typed = synth(new StaticFold(t, scope).fold(statements.get(statements.size() - 1)), scope);
        for (int i = names.size() - 1; i >= 0; i--) {
            TypedSpec value = values.get(i);
            typed = new com.legend.compiler.spec.typed.TypedEval(new TypedLambda(List.of(names.get(i)), List.of(typed),
                    ExprType.one(new Type.FunctionType(
                            List.of(new Type.Param(value.info().type(), value.info().multiplicity())),
                            new Type.Param(typed.info().type(), typed.info().multiplicity())))),
                    List.of(value), typed.info());
        }
        return typed;
    }

    /** {@code e} in the names the user wrote (stage B's B1, 2026-11-20; the one error model, BE, 2026-11-21): an error
     *  with a record keeps it, its values and its frames' values restored -- so the record an audience words keeps what
     *  the user wrote; any other error (no record: lite's words alone) its message restored, wrapping it (one with no
     *  message as it is). */
    private static TypeInferenceException restored(TypeInferenceException e, ColumnHygiene.Renamed hygienic) {
        com.legend.error.ErrorRecord r = e.record();
        if (r != null) {
            return new TypeInferenceException(new com.legend.error.ErrorRecord(r.code(),
                    r.values().stream().map(hygienic::restore).toList(), r.position(), r.frames().stream()
                            .map(f -> new com.legend.error.ErrorRecord.Frame(f.kind(),
                                    f.values().stream().map(hygienic::restore).toList())).toList()));
        }
        String said = e.getMessage();
        // no message: nothing written to restore
        return said == null ? e : new TypeInferenceException(hygienic.restore(said), e);
    }

    /** Every column name a call's tables have and its arguments name: what an expansion's fresh names avoid. */
    private static java.util.Set<String> takenColumns(List<ValueSpecification> written, Application a) {
        java.util.Set<String> taken = new java.util.HashSet<>();
        for (TypedSpec arg : a.args()) {
            Type.RelationType r = Type.schemaView(arg.info().type());
            if (r != null) {
                r.columns().forEach(c -> taken.add(c.name()));
            }
        }
        written.forEach(p -> columnNamesIn(p, taken));
        return taken;
    }

    private static void columnNamesIn(ValueSpecification v, java.util.Set<String> into) {
        if (v instanceof com.legend.protocol.spec.ColSpec cs) {
            into.add(cs.name());
        }
        for (ValueSpecification c : v.children()) {
            columnNamesIn(c, into);
        }
    }

    /**
     * A function generic over relations (docs/SEMANTICS_REGISTER.md S112) is typed by its body at each call, so its
     * declared return is held to that body here, under the call's own bindings ({@code declared}, the signature's
     * return as the call resolved it): a declared table's every column is in the body's answer, of a type that
     * conforms (the kernel's relation unify), and the answer has no column the declaration does not name -- a
     * working column left in it is refused, naming the function (2026-10-27, docs/PURE_LIBRARY_SPIKE_2026_10_27.md
     * GAP 3), as is a body that answers no table at all. A declaration that is not a resolved table
     * ({@code Relation<Any>}) names no columns, and holds none.
     */
    private void holdToDeclared(TypedFunction chosen, ExprType declared, TypedSpec typed) {
        Type.RelationType want = Type.relationSchema(declared.type());
        Type.RelationType got = Type.schemaView(typed.info().type());
        // a declared table whose body answers none (a number, a row) is refused, never typed as the body (the library
        // review, 2026-10-27: it was silently let through)
        if (got == null && declared.type() instanceof Type.GenericType g
                && com.legend.compiler.element.type.PlatformTypes.isRelationCarrier(g.rawFqn())) {
            throw new TypeInferenceException("the body of " + chosen.qualifiedName() + " answers "
                    + typed.info().type().typeName() + " where its declared " + declared.type().typeName() + " is a table");
        }
        if (want == null || got == null) {
            return;
        }
        String said = "the body of " + chosen.qualifiedName() + " answers " + columnNames(got)
                + " where its declared " + declared.type().typeName() + " has " + columnNames(want);
        try {
            kernel.unify(want, got, new Bindings());
        } catch (TypeInferenceException e) {
            // the unifier's error inside the body's frame (stage B's BE, 2026-11-21, the one error model)
            throw new TypeInferenceException(new com.legend.error.ErrorRecord.Frame(
                    com.legend.error.FrameKind.BODY_ANSWERS, java.util.List.of(chosen.qualifiedName(),
                            String.valueOf(columnNames(got)), declared.type().typeName(),
                            String.valueOf(columnNames(want)))), e);
        }
        List<String> extra = got.columns().stream().map(Type.Column::name)
                .filter(n -> want.columns().stream().noneMatch(c -> InferenceKernel.sameColumn(c.name(), n)))
                .toList();
        if (!extra.isEmpty()) {
            throw new TypeInferenceException(said + ": " + extra + " not declared");
        }
    }

    private static List<String> columnNames(Type.RelationType r) {
        return r.columns().stream().map(Type.Column::name).toList();
    }

    /** A helper CALL returning a function value over the schema-erasing TDS
     * nominals expands to its lambda literal IN ARGUMENT POSITION — the
     * literal types against the surrounding signature like any inline lambda
     * (a TDSRow annotation refines nothing; a function VALUE over TDSRow can
     * never unify with a row-bound type variable). */
    private AppliedFunction expandFunctionValuedHelperArgs(AppliedFunction af) {
        List<ValueSpecification> np = null;
        for (int i = 0; i < af.parameters().size(); i++) {
            if (!(af.parameters().get(i) instanceof AppliedFunction call)
                    || !functionValuedHelperCall(call)) {
                continue;
            }
            ValueSpecification ex = rawSchemaErasedExpansion(call);
            if (ex == null) {
                continue;
            }
            if (np == null) {
                np = new ArrayList<>(af.parameters());
            }
            np.set(i, ex);
        }
        return np == null ? af : af.withParameters(np);
    }

    /** A helper CALL returning a function value over the schema-erasing TDS
     * nominals — what {@link #rawSchemaErasedExpansion} expands. */
    boolean functionValuedHelperCall(AppliedFunction call) {
        // (a loop: asked of every argument that is a call, of every call the typer types)
        int arity = call.parameters().size();
        for (TypedFunction c : functionCandidates(call)) {
            if (c.parameters().size() == arity) {
                Type.FunctionType ft = asFunctionType(c.returnType());
                if (ft != null && isSchemaErased(ft)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * RAW β-expansion of a schema-erased helper call in a SPEC position
     * ({@code project(getCols())} — the col() literals must reach the
     * checker's SHAPE normalization, so typed inlining is too late).
     * Exactly one arity-matching NormalizeRequired candidate with a body
     * expands; anything else returns null and the checker's wall stands.
     */
    @com.legend.base.Nullable ValueSpecification rawSchemaErasedExpansion(ValueSpecification v) {
        if (!(v instanceof AppliedFunction af)) {
            return null;
        }
        List<TypedFunction> arityCands = functionCandidates(af).stream()
                .filter(c -> c.parameters().size() == af.parameters().size())
                .toList();
        // a NATIVE overload owns the call (concatenateTemporalTdsQueries:
        // the corpus re-definition is M3-reflective plan surgery; the
        // registered native is the platform's semantics) — never expand
        if (arityCands.stream().anyMatch(TypedFunction::isNative)) {
            return null;
        }
        // NormalizeRequired bodies, and any body RETURNING a function value
        // over the TDS nominals (a private accessor helper's literal must
        // reach its consumer's shape rules)
        List<TypedFunction> cands = arityCands.stream()
                .filter(c -> requiresNormalization(c)
                        || (c.statements().isPresent()
                                && asFunctionType(c.returnType()) instanceof Type.FunctionType rft
                                && isSchemaErased(rft)))
                .toList();
        if (cands.size() != 1) {
            return null;
        }
        TypedFunction chosen = cands.get(0);
        LambdaFunction folded = SourceSubst.inlineLets(
                new LambdaFunction(List.of(), t.bodyOf(chosen)));
        if (folded == null) {
            return null;
        }
        java.util.Map<String, ValueSpecification> subst = new java.util.LinkedHashMap<>();
        for (int i = 0; i < chosen.parameters().size(); i++) {
            subst.put(chosen.parameters().get(i).name(), af.parameters().get(i));
        }
        return SourceSubst.substitute(
                alpha.apply(folded.body().get(0)), subst);
    }

    /** Fresh binder names for inlined bodies (one counter per typer). */
    private final AlphaRename alpha = new AlphaRename();

    /** Fresh working-column names for expanded generic bodies (one counter per typer). */
    private final ColumnHygiene columns = new ColumnHygiene(this::functionCandidates);

    /** α-hygiene for a body about to be spliced under caller scope (the
     * UserCallInliner rule at source level) — shared with StaticFold's
     * user-call inlining. */
    ValueSpecification alphaRename(ValueSpecification v) {
        return alpha.apply(v);
    }

    AlphaRename.Apart renameApart(List<String> parameters, ValueSpecification body) {
        return alpha.apart(parameters, body);
    }

    /** The generic application rule without emitting a node — the CHECK
     * half of the check/emit split ({@link Application}); calls with
     * deferred arguments take {@link #checkWithDeferred}. */
    Application checkGeneric(AppliedFunction af, Env env) {
        return checkGeneric(af, env, null);
    }

    /** {@link #checkGeneric(AppliedFunction, Env)} with the caller's EXPECTED
     *  type of the call's value (bidirectional inference — the deferred slot
     *  of an enclosing call knows the parameter type it is filling). */
    Application checkGeneric(AppliedFunction af, Env env, @com.legend.base.Nullable Type expected) {
        af = expandFunctionValuedHelperArgs(af);
        for (ValueSpecification p : af.parameters()) {
            if (DeferredArgs.deferredArg(p)) {
                return checkWithDeferred(af, env);
            }
        }
        List<TypedSpec> args = new ArrayList<>(af.parameters().size());
        for (ValueSpecification p : af.parameters()) {
            args.add(synth(p, env));
        }
        return checkGenericTyped(af, args, expected);
    }

    /** The generic check over ALREADY-TYPED arguments (ConcatenateChecker
     * reads a type before choosing its rule; each argument synths ONCE — a
     * second synth repeats the typing, and nested, multiplies it; the typer
     * records no state per synth, so the cost is time: checked 2026-10-07,
     * Phase 3 audit S5). */
    Application checkGenericTyped(AppliedFunction af, List<TypedSpec> args) {
        return checkGenericTyped(af, args, null);
    }

    /** The call's arguments as {@link UpstreamOverloads} matches them: each typed one by its type, a function value
     *  written in place (a lambda or a column spec the call types against its overload, null here) as one. */
    private static List<UpstreamOverloads.Arg> upstreamArgs(java.util.List<? extends @com.legend.base.Nullable TypedSpec> args) {
        List<UpstreamOverloads.Arg> out = new java.util.ArrayList<>(args.size());
        for (@com.legend.base.Nullable TypedSpec a : args) {
            out.add(a == null ? UpstreamOverloads.Arg.WRITTEN_FUNCTION : UpstreamOverloads.Arg.of(a.info()));
        }
        return out;
    }

    Application checkGenericTyped(AppliedFunction af, List<TypedSpec> args,
            @com.legend.base.Nullable Type expected) {
        return checkGenericTyped(af.function(), af.propertyCall(), functionCandidates(af), args, expected);
    }

    /** The generic check of a call a set's node makes of {@code function}, over arguments typed already. */
    Application checkGenericTyped(String function, List<String> referents, List<TypedSpec> args) {
        List<TypedFunction> candidates = candidatesOf(function, referents);
        return candidates.size() == 1 && takesAnything(candidates.get(0), args.size())
                ? application(new InferenceKernel.Resolution(candidates.get(0),
                        new ExprType(candidates.get(0).returnType(), candidates.get(0).returnMultiplicity())), args)
                : checkGenericTyped(function, false, candidates, args, null);
    }

    /** Whether {@code function} takes any {@code arity} arguments and answers one type whatever they are: a comparison,
     *  a count. No argument chooses it or solves anything of it. */
    private static boolean takesAnything(TypedFunction function, int arity) {
        if (function.parameters().size() != arity || !(function.returnType() instanceof Type.Primitive)
                || !(function.returnMultiplicity() instanceof Multiplicity.Bounded)) {
            return false;
        }
        for (var parameter : function.parameters()) {
            if (!Multiplicity.Bounded.ZERO_MANY.equals(parameter.multiplicity())
                    || !com.legend.compiler.element.type.PlatformTypes.isAny(parameter.type())) {
                return false;
            }
        }
        return true;
    }

    /** The generic check of a call of {@code function}, one of {@code candidates}, over arguments typed already:
     *  the one rule for a call written as Pure and a call a set's node makes. */
    private Application checkGenericTyped(String function, boolean propertyCall, List<TypedFunction> candidates,
            List<TypedSpec> args, @com.legend.base.Nullable Type expected) {
        List<ExprType> argTypes = new ArrayList<>(args.size());
        for (TypedSpec arg : args) {
            argTypes.add(arg.info());
        }
        if (candidates.isEmpty()) {
            com.legend.builtin.DecisionProbe.unknownFunction(function, propertyCall, "generic");
            if (!com.legend.compiler.BareNames.catalogTiered(function).stream()
                    .allMatch(tier -> tier.getValue().isEmpty())) {
                // the name exists at another arity (the record is at the call's): an arity error, as before
                throw UpstreamOverloads.refusalOrGap(ctx, function, upstreamArgs(args), new TypeInferenceException(
                        "no overload of '" + function + "' accepts " + args.size() + " argument(s)"));
            }
            // C0.5a: zero candidates = the name is NOT IN THE CATALOG (an
            // unported platform function, usually) — say so plainly
            throw UpstreamOverloads.refusalOrGap(ctx, function, upstreamArgs(args),
                    new com.legend.error.UnknownFunctionException("unknown function '"
                    + function + "' — no function of this name in the"
                    + " native or user catalog (unported platform function,"
                    + " or a misspelling)"));
        }
        InferenceKernel.Resolution r;
        try {
            r = kernel.resolveOverload(candidates, argTypes, expected);
        } catch (com.legend.error.SchemaInvariantException invariant) {
            throw invariant;   // the program's defect, never an overload's mismatch
        } catch (TypeInferenceException noneAccepts) {
            // no overload the platform carries accepts the arguments: legend-engine's may (UpstreamOverloads)
            throw UpstreamOverloads.refusalOrGap(ctx, function, upstreamArgs(args), noneAccepts);
        }
        // (a Float literal written into a Decimal's sum, difference or product is the Decimal its digits write)
        return application(r, args);
    }

    /** The application of the overload {@code r} chose to {@code args}. */
    private Application application(InferenceKernel.Resolution r, List<TypedSpec> args) {
        List<TypedSpec> typedArgs = NumberLiterals.inExactArithmetic(r.chosen(), Typer.withOperatorRun(r.chosen(),
                args));
        return new Application(r.chosen(), typedArgs, NumberKinds.refine(r.chosen(), typedArgs,
                refineParseDate(r.chosen(), typedArgs, refineDecimalCarrier(r.chosen(), r.output()))));
    }

    /** The value of a call lite writes, applied as {@code a}: what {@link #applyGeneric} makes of the same call written
     *  as Pure. */
    TypedSpec applied(Application a, Env env) {
        return requiresNormalization(a.chosen()) && storedLambdas.isEmpty() ? expanded(a, null, env)
                : applied(a.chosen(), a.args(), a.out(), null, env);
    }

    /** {@link #checkWithDeferred} of a call of {@code function} over {@code values}, typed already, and then
     *  {@code last}. */
    Application checkWith(String function, List<String> referents, List<TypedSpec> values, Part.Slot last) {
        List<Part.@com.legend.base.Nullable Slot> slots = new ArrayList<>(values.size() + 1);
        for (int i = 0; i < values.size(); i++) {
            slots.add(null);
        }
        slots.add(last);
        return checkSlots(function, false, candidatesOf(function, referents), slots, values::get,
                (chosen, typed, out) -> out);
    }

    /** The function of {@code parameters} that answers {@code value}, typed over them already, as {@code declared}, the
     *  function type an overload's parameter states, takes it with what {@code b} has solved. */
    TypedLambda functionOf(List<com.legend.compiler.spec.typed.TypedVariable> parameters, TypedSpec value,
            Type declared, Bindings b) {
        Type.FunctionType ftype = extractFunctionType(declared);
        if (ftype.params().size() != parameters.size()) {
            throw new TypeInferenceException("lambda has " + parameters.size()
                    + " parameter(s) but the function type expects " + ftype.params().size());
        }
        return closed(ftype, parameters, value, b);
    }

    /** {@link #functionOf} where nothing is left to solve: {@code value} is held to {@code answer}. */
    TypedLambda functionOf(List<com.legend.compiler.spec.typed.TypedVariable> parameters, TypedSpec value,
            Type.Param answer) {
        return closed(new Type.FunctionType(List.of(), answer), parameters, value, new Bindings());
    }

    private TypedLambda closed(Type.FunctionType ftype,
            List<com.legend.compiler.spec.typed.TypedVariable> parameters, TypedSpec value, Bindings b) {
        List<String> names = new ArrayList<>(parameters.size());
        List<Type.Param> scope = new ArrayList<>(parameters.size());
        for (com.legend.compiler.spec.typed.TypedVariable parameter : parameters) {
            names.add(parameter.name());
            scope.add(new Type.Param(parameter.info().type(), parameter.info().multiplicity()));
        }
        return closeLambda(ftype, names, scope, new ArrayList<>(1), value, b);
    }

    /** What a function may answer: anything, at most one of anything, and whether something holds. */
    static final Type.Param VALUES = new Type.Param(new Type.TypeVar("V"), Multiplicity.Bounded.ZERO_MANY);
    static final Type.Param AT_MOST_ONE = new Type.Param(new Type.TypeVar("V"), Multiplicity.Bounded.ZERO_ONE);
    static final Type.Param HOLDS = one(Type.Primitive.BOOLEAN);

    static Type.Param one(Type type) {
        return new Type.Param(type, Multiplicity.Bounded.ONE);
    }

    /** A condition over a row of each of two tables, typed once both rows' types are known. */
    interface On {
        TypedLambda over(Type.RelationType left, Type.RelationType right);
    }

    /** {@code lam}, a condition over a row of each of {@code rows}, in their order. */
    TypedLambda condition(LambdaFunction lam, Env env, Type.RelationType... rows) {
        return (TypedLambda) typeLambda(lam, new Type.FunctionType(
                java.util.Arrays.stream(rows).map(Overloads::one).toList(), HOLDS), new Bindings(), env);
    }

    /** What {@code thunk}, a function of nothing, answers. */
    TypedSpec answerOf(LambdaFunction thunk, Env env) {
        TypedLambda typed = (TypedLambda) typeLambda(thunk, new Type.FunctionType(List.of(), VALUES), new Bindings(),
                env);
        return typed.body().get(typed.body().size() - 1);
    }

    /** Parameter {@code i} of a function typed against {@code ftype}, as {@code b} has solved it. */
    private Type.Param scopeParameter(Type.FunctionType ftype, int i, Bindings b) {
        Type paramType = kernel.resolve(ftype.params().get(i).type(), b);   // T -> the solved element type
        // C4 (STAMP_DISCIPLINE_PROGRAM): the TYPE resolves through
        // the binding but the MULTIPLICITY was taken RAW from the
        // signature — a Var("m") flowed into the lambda scope and
        // survived to lowering (37 census events: sort comparators'
        // y, fold accumulators). Resolve when bound; a var still
        // OPEN here (bound only by the body's result) stays, and the
        // census keeps counting it.
        Multiplicity paramMult = ftype.params().get(i).multiplicity();
        if (paramMult instanceof Multiplicity.Var mv) {
            paramMult = b.mult(mv.name()).orElse(paramMult);
        }
        return new Type.Param(paramType, paramMult);
    }

    /** The call of {@code chosen} with {@code args} as typed and {@code out} its value: the node every generic call
     *  of a native ends in, compared as every call is. */
    private TypedSpec applied(TypedFunction chosen, List<TypedSpec> args, ExprType out,
            com.legend.protocol.@com.legend.base.Nullable SourceInfo pos, Env env) {
        TypedSpec call = rawGridOrSelf(CallNodes.mint(ctx.implementations(), chosen, args, out, pos), env);
        // the one equality (B3 step 5, the user's ruling of 2026-11-24): a comparison across types is what the door's
        // comparison setting says it is (CrossTypeRule; the edition program's step 2b, 2026-11-26) -- lite's the marker
        // its planner refuses, a compatibility door's the database's comparison or Pure's answer; in code the setting
        // does not read (an island's translation, a planning-time frame, a mapping's operation) it is the call
        return t.compared(call, chosen, args, pos);
    }

    /** parseDate over a LITERAL refines its abstract Date output to the
     * kind the string's shape determines ('...T...' = DateTime, bare =
     * StrictDate) — real pure returns the written kind; the abstract root
     * cannot tell a midnight DateTime from a StrictDate at the wire. */
    private static ExprType refineParseDate(TypedFunction chosen, List<TypedSpec> args, ExprType out) {
        if (out.type() == com.legend.compiler.element.type.Type.Primitive.DATE
                && "meta::pure::functions::string::parseDate".equals(chosen.qualifiedName())
                && args.size() == 1
                && args.get(0) instanceof com.legend.compiler.spec.typed.TypedCString s) {
            String v = s.value().trim();
            if (v.matches("-?\\d{4,}-\\d{2}-\\d{2}[T ]\\d.*")) {
                return new ExprType(
                        com.legend.compiler.element.type.Type.Primitive.DATE_TIME,
                        out.multiplicity());
            }
            if (v.matches("-?\\d{4,}-\\d{2}-\\d{2}")) {
                return new ExprType(
                        com.legend.compiler.element.type.Type.Primitive.STRICT_DATE,
                        out.multiplicity());
            }
            return out;   // partial or exotic shapes keep the abstract Date
        }
        return out;
    }

    /** The context's tables — the checkers mint call nodes by them. */
    ModelContext ctx() {
        return ctx;
    }

    /**
     * A call carrying arguments typed after its overload is chosen: functions written in place and columns that
     * carry them, whose types are not known until the call is partly resolved (the bidirectional step, §3.4). So:
     * type the value arguments, pick the overload from them (plus the <em>shape</em> of the others), solve its
     * type variables, then type each of the others against its now-concrete parameter: a function against its
     * function type (binding any unbound return variable, e.g. {@code map}'s {@code V}), a mapped column against
     * its {@code FuncColSpec<F,Z>} (binding {@code Z} from the checked bodies).
     */
    private Application checkWithDeferred(AppliedFunction af, Env env) {
        List<ValueSpecification> raw = af.parameters();
        List<Part.@com.legend.base.Nullable Slot> slots = new ArrayList<>(raw.size());
        for (ValueSpecification p : raw) {
            slots.add(slotOf(p, env));
        }
        return checkSlots(af.function(), af.propertyCall(), functionCandidates(af), slots,
                i -> synth(raw.get(i), env),
                (chosen, typed, out) -> refineImportDataFlow(chosen, raw, typed, env, out));
    }

    /** {@code p}, an argument written as Pure, as the argument typed after its call's overload is chosen that it
     *  is; null for a value. */
    private Part.@com.legend.base.Nullable Slot slotOf(ValueSpecification p, Env env) {
        if (!DeferredArgs.deferredArg(p)) {
            return null;
        }
        return switch (p) {
            case LambdaFunction lam -> lambdaSlot(lam, env);
            case PureCollection list -> {
                List<Part.Lambda> each = new ArrayList<>(list.values().size());
                for (ValueSpecification v : list.values()) {
                    each.add(lambdaSlot((LambdaFunction) v, env));
                }
                yield new Part.Lambdas(each, () -> synth(list, env));
            }
            case AppliedFunction over -> new Part.Window(expected -> OverChecker.check(t, over, env, expected));
            case ColSpec one -> new Part.Columns(columnsOf(List.of(one), env), false, () -> synth(one, env));
            case ColSpecArray list ->
                    new Part.Columns(columnsOf(list.colSpecs(), env), true, () -> synth(list, env));
            default -> throw new IllegalStateException(
                    "an argument typed after its overload of no known kind: " + p.getClass().getSimpleName());
        };
    }

    private Part.Lambda lambdaSlot(LambdaFunction lam, Env env) {
        return new Part.Lambda(lam.parameters().size(), DeferredArgs.selfTypable(lam), () -> synth(lam, env),
                (against, b) -> typeLambda(lam, against, b, env));
    }

    /** What the output of a call's chosen overload is refined to from the call's own facts. */
    private interface Refinement {
        ExprType of(TypedFunction chosen, TypedSpec[] typed, ExprType out);
    }

    /**
     * {@link #checkWithDeferred} over the call's parts, whoever holds them: {@code slots} holds each argument typed
     * after the overload is chosen and null for a value, which {@code value} types.
     */
    private Application checkSlots(String function, boolean propertyCall, List<TypedFunction> candidates,
            List<Part.@com.legend.base.Nullable Slot> slots, java.util.function.IntFunction<TypedSpec> value,
            Refinement refinement) {
        int n = slots.size();
        List<TypedFunction> arity = new ArrayList<>(candidates.size());
        for (TypedFunction c : candidates) {
            if (c.parameters().size() == n && DeferredArgs.shapesMatch(t, c, slots)) {
                arity.add(c);
            }
        }
        if (arity.isEmpty()) {
            com.legend.builtin.DecisionProbe.unknownFunction(function, propertyCall, candidates.isEmpty() ? "deferred-none" : "deferred-arity");
            String noOverload = "no overload of '" + function
                    + "' matches " + n + " argument(s) of these shapes"
                    + (candidates.isEmpty() ? " (no candidates at all)"
                            : " — candidates: " + candidates.stream()
                                    .map(c -> c.qualifiedName() + "/"
                                            + c.parameters().size())
                                    .distinct().toList());
            // no candidate at all: a function nothing defines (UnknownFunctionException's ruling); legend-engine's
            // overload the platform does not carry may take the arguments (UpstreamOverloads), their values typed
            // here, on this refusal's way alone
            RuntimeException refusal = candidates.isEmpty()
                    ? new com.legend.error.UnknownFunctionException(noOverload)
                    : new TypeInferenceException(noOverload);
            if (com.legend.builtin.EngineHandlers.undeclaredAt(function, n).isEmpty()) {
                throw refusal;
            }
            List<@com.legend.base.Nullable TypedSpec> values = new java.util.ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                values.add(slots.get(i) != null ? null : value.apply(i));
            }
            throw UpstreamOverloads.refusalOrGap(ctx, function, upstreamArgs(values), refusal);
        }

        TypedSpec[] typed = new TypedSpec[n];
        for (int i = 0; i < n; i++) {
            if (slots.get(i) == null) {
                typed[i] = value.apply(i);   // value args first
            }
        }

        // REAL Pure searches with rollback (FunctionExpressionProcessor):
        // when the best-scored candidate dies typing a DEFERRED slot
        // (lambda/colspec), the next candidate gets its turn — selection
        // previously COMMITTED on non-lambda args and a deferred-slot
        // mismatch was a hard failure even with a fitting overload next
        // in line (study #14; program meaning depended on source order).
        List<TypedFunction> ranked;
        try {
            ranked = selectRankedByPresentArgs(function, arity, typed, slots);
        } catch (com.legend.error.SchemaInvariantException invariant) {
            throw invariant;
        } catch (TypeInferenceException noneAccepts) {
            throw UpstreamOverloads.refusalOrGap(ctx, function, upstreamArgs(java.util.Arrays.asList(typed)), noneAccepts);
        }
        TypeInferenceException firstFailure = null;
        for (TypedFunction cand : ranked) {
            try {
                Application built = bindSlots(cand, slots, typed.clone(), refinement);
                com.legend.builtin.DecisionProbe.retryAccept(function, ranked.get(0).id().qualified(), cand.id().qualified(), ranked.indexOf(cand));
                return built;
            } catch (SchemaInvariantException invariant) {
                throw invariant;   // the program's defect, never a
                                   // candidate mismatch — no retry
            } catch (TypeInferenceException e) {
                if (firstFailure == null) {
                    firstFailure = e;
                }
            }
            // (a gap of lite's met typing a candidate's lambda, a NotImplementedException, is never that candidate's
            // mismatch: lite cannot tell whether the candidate fits, so it never chooses another over it; the gap is
            // raised as it is, and the first query that reaches the call is refused. PR #407's fourth audit, S2)
        }
        // every overload the platform carries refused the call, its values bound and its lambdas typed against each:
        // the first refusal stands. legend-engine's registry is never asked here: a candidate's refusal may come from
        // typing a lambda, the lambda's own error (PR #407's fourth audit, its must-fix M4: a body's missing property
        // under a function-typed parameter was taken for the gap)
        throw java.util.Objects.requireNonNull(firstFailure);
    }

    /** The post-selection phase: unify present args, type the others
     *  against the candidate, resolve the output. Throws
     *  {@link TypeInferenceException} when the candidate cannot host
     *  them — the caller's retry loop moves on. */
    private Application bindSlots(TypedFunction chosen, List<Part.@com.legend.base.Nullable Slot> slots,
            TypedSpec[] typed, Refinement refinement) {
        Bindings b = new Bindings();
        int n = slots.size();
        for (int i = 0; i < n; i++) {
            if (typed[i] != null) {
                kernel.unify(chosen.parameters().get(i).type(), typed[i].info().type(), b);
                kernel.unifyMult(chosen.parameters().get(i).multiplicity(),
                        typed[i].info().multiplicity(), typed[i].info().type(), b);
            }
        }

        for (int i = 0; i < n; i++) {
            if (typed[i] != null) {
                continue;
            }
            Type pt = chosen.parameters().get(i).type();
            // whether the argument's own type binds the parameter's: one typed alone, or against what the
            // arguments before it solved, and not against a function type the parameter states
            boolean binds = true;
            switch (java.util.Objects.requireNonNull(slots.get(i))) {
                // the expected window type, its T resolved from the bindings the
                // relation argument made — real pure's context inference
                case Part.Window window -> typed[i] = window.expecting().apply(kernel.resolve(pt, b));
                // a type variable, and a NOMINAL function carrier (FunctionDefinition<Any> — no structural
                // signature to solve the lambda's params from), take the lambda typed alone, then the carrier
                // lattice judges (LambdaFunction ≤ FunctionDefinition)
                case Part.Lambda lambda when pt instanceof Type.TypeVar || nominalFunctionCarrier(pt) ->
                        typed[i] = lambda.alone().get();
                // the TOP type takes a self-typed lambda as a VALUE (cast(lambda, @FunctionDefinition<Any>)):
                // no signature to type against — the literal types itself, and binds nothing
                case Part.Lambda lambda when pt instanceof Type.ClassType any
                        && any.fqn().equals(com.legend.compiler.element.type.PlatformTypes.ANY) -> {
                    typed[i] = lambda.alone().get();
                    kernel.unifyMult(chosen.parameters().get(i).multiplicity(),
                            typed[i].info().multiplicity(), typed[i].info().type(), b);
                    binds = false;
                }
                case Part.Lambda lambda -> {
                    typed[i] = lambda.against().typed(pt, b);
                    binds = false;
                }
                // a list of them against a variable or Any (upstream's size(Any[*]) over lambdas): the values
                // type themselves, the parameter takes them
                case Part.Lambdas lambdas when pt instanceof Type.TypeVar
                        || com.legend.compiler.element.type.PlatformTypes.isAny(pt) ->
                        typed[i] = lambdas.alone().get();
                // pure [f] ≡ f in call position — each element types against the chosen signature's function
                // parameter (the corpus's filter([t|...]) / project([λ..], names)); a SINGLETON collapses to
                // the bare lambda (downstream consumers dispatch on TypedLambda)
                case Part.Lambdas lambdas -> {
                    List<TypedSpec> els = new ArrayList<>(lambdas.each().size());
                    for (Part.Lambda lambda : lambdas.each()) {
                        els.add(lambda.against().typed(pt, b));
                    }
                    typed[i] = els.size() == 1 ? els.get(0)
                            : new TypedCollection(els, new ExprType(
                                    els.get(0).info().type(),
                                    new Multiplicity.Bounded(els.size(), els.size())));
                    binds = false;
                }
                // a list of no column chosen against a PLAIN ColSpecArray param types as an ordinary value (it
                // waited only because its flavor was parameter-determined) — unify like the value loop would
                case Part.Columns none when genericRawIs(pt,
                        com.legend.compiler.element.type.PlatformTypes.COL_SPEC_ARRAY) ->
                        typed[i] = none.plain().get();
                case Part.Columns columns -> {
                    typed[i] = colSpecOf(columns.columns(), columns.array(), pt, b);
                    binds = false;
                }
            }
            if (binds) {
                kernel.unify(pt, typed[i].info().type(), b);
                kernel.unifyMult(chosen.parameters().get(i).multiplicity(),
                        typed[i].info().multiplicity(), typed[i].info().type(), b);
            }
        }

        ExprType out = kernel.resolveOutput(chosen.returnType(), chosen.returnMultiplicity(), b,
                java.util.Arrays.stream(typed).map(TypedSpec::info).toList());
        List<TypedSpec> typedArgs = NumberLiterals.inExactArithmetic(chosen, Typer.withOperatorRun(chosen,
                List.of(typed)));
        return new Application(chosen, typedArgs, NumberKinds.refine(chosen, typedArgs,
                refinement.of(chosen, typed, refineDecimalCarrier(chosen, out))));
    }

    /** The execute exeCtx overload under {@code importDataFlow}: the
     * Result's relation gains the union's key threads the executed
     * projection carries ({@link ImportDataFlow}) — a refinement of the
     * signature's output from the call's own facts, like the Decimal
     * carrier. */
    private ExprType refineImportDataFlow(TypedFunction chosen, List<ValueSpecification> raw,
            TypedSpec[] typed, Env env, ExprType out) {
        if (raw.size() != 5
                || !com.legend.model.FunctionId.of(Pure.ROUTER_EXECUTE__FN_1__MAPPING_1__RUNTIME_1__EXECUTION_CONTEXT_1__EXTENSION_MANY)
                        .equals(chosen.id())
                || !ImportDataFlow.requested(env.resolveAlias(raw.get(3)), typed[3])) {
            return out;
        }
        if (!(typed[1] instanceof com.legend.compiler.spec.typed.TypedPackageableRef mref)) {
            throw new com.legend.error.NotImplementedException("importDataFlow: the execute"
                    + " call's mapping must be a mapping reference");
        }
        return ImportDataFlow.widen(out, ImportDataFlow.columns(mref.fullPath(), typed[0], ctx));
    }

    /**
     * Decimal-PRODUCING conversions refine their declared bare Decimal to
     * the carrier precision — the engine's Decimal(38,18); a refinement of
     * the registered signature's output, never a bypass of its checks.
     */
    private static ExprType refineDecimalCarrier(TypedFunction chosen, ExprType out) {
        if (out.type() == com.legend.compiler.element.type.Type.Primitive.DECIMAL
                && DECIMAL_CARRIER_PRODUCERS.contains(chosen.qualifiedName())) {
            return new ExprType(
                    new com.legend.compiler.element.type.Type.PrecisionDecimal(38, 18),
                    out.multiplicity());
        }
        return out;
    }

    private static final java.util.Set<String> DECIMAL_CARRIER_PRODUCERS = java.util.Set.of(
            "meta::pure::functions::string::parseDecimal",
            "meta::pure::functions::math::toDecimal");

    boolean isFunctionTyped(Type t) {
        return t instanceof Type.FunctionType
                || (t instanceof Type.GenericType g && g.arguments().size() == 1
                        && g.arguments().get(0) instanceof Type.FunctionType)
                // an m3 Function SUBCLASS value (Property<U,V|m>) is a
                // function value: the kernel reads its instantiated supertype
                || kernel.functionTypeOf(t).isPresent()
                // FunctionDefinition<Any> etc: the whole carrier family is
                // function-typed even when the argument is not spelled as
                // a function type (E2E §4.4 cluster 2 — the kernel already
                // names FUNCTION_CARRIER_FQNS)
                || (t instanceof Type.GenericType g2
                        && com.legend.compiler.spec.InferenceKernel
                                .FUNCTION_CARRIER_FQNS.contains(g2.rawFqn()));
    }

    static boolean genericRawIs(Type t, com.legend.model.ClassDefinition def) {
        return genericRawIs(t, def.qualifiedName());
    }

    static boolean genericRawIs(Type t, String rawFqn) {
        return t instanceof Type.GenericType g && g.rawFqn().equals(rawFqn);
    }

    /** A function-carrier formal whose argument is NOMINAL, not a structural
     * signature ({@code FunctionDefinition<Any>}): function-typed, but with
     * no parameter shapes to drive a deferred lambda — the lambda
     * self-types and the carrier lattice judges conformance. */
    private static boolean nominalFunctionCarrier(Type t) {
        return t instanceof Type.GenericType g
                && com.legend.compiler.spec.InferenceKernel
                        .FUNCTION_CARRIER_FQNS.contains(g.rawFqn())
                && com.legend.compiler.element.type.PlatformTypes
                        .functionTypeOf(t) == null;
    }

    /** Candidates best-first by legend-pure's ranking over the typed arguments ({@link
     *  InferenceKernel#rankNonLambda}; stable — declaration order breaks ties, preserving
     *  first-max semantics for the winner; a candidate a typed argument does not fit comes
     *  last); arity misfits filtered; empty = the same loud no-overload error. */
    private List<TypedFunction> selectRankedByPresentArgs(String name,
            List<TypedFunction> arity, TypedSpec[] typed, List<Part.@com.legend.base.Nullable Slot> slots) {
        List<ExprType> argTypes = new ArrayList<>(typed.length);
        for (TypedSpec t : typed) {
            argTypes.add(t == null ? null : t.info());
        }
        record Ranked(TypedFunction fn, @com.legend.base.Nullable FunctionMatch rank, int declIdx) {
        }
        List<Ranked> ranked = new ArrayList<>();
        String arityRejection = null;
        for (int i = 0; i < arity.size(); i++) {
            TypedFunction c = arity.get(i);
            if (!lambdaAritiesFit(c, slots, typed)) {
                if (arityRejection == null) {
                    arityRejection = lambdaArityMismatch(c, slots, typed);
                }
                continue;
            }
            ranked.add(new Ranked(c, kernel.rankNonLambda(c, argTypes), i));
        }
        if (ranked.isEmpty()) {
            throw new TypeInferenceException(
                    "no overload of '" + name + "' matches the argument types"
                            + (arityRejection != null
                                    ? " (" + arityRejection + ")" : ""));
        }
        ranked.sort((a, b) -> {
            FunctionMatch ra = a.rank();
            FunctionMatch rb = b.rank();
            if (ra == null || rb == null) {
                int c = Boolean.compare(ra == null, rb == null);
                return c != 0 ? c : Integer.compare(a.declIdx(), b.declIdx());
            }
            int c = ra.compareTo(rb);
            return c != 0 ? c : Integer.compare(a.declIdx(), b.declIdx());
        });
        return ranked.stream().map(Ranked::fn).toList();
    }

    /** Whether every function written in place has the parameter count of the
     * candidate's function-typed parameter at its place. TypeVar params
     * accept any lambda (self-typable); a non-function param facing a
     * lambda rejects the candidate. */
    private static boolean lambdaAritiesFit(TypedFunction c,
            List<Part.@com.legend.base.Nullable Slot> slots, TypedSpec[] typed) {
        for (int i = 0; i < slots.size() && i < c.parameters().size(); i++) {
            if (typed[i] != null) {
                continue;
            }
            Type pt = c.parameters().get(i).type();
            if (pt instanceof Type.TypeVar || nominalFunctionCarrier(pt)) {
                // no structural signature to fit against — self-typable slot
                continue;
            }
            Type.FunctionType ft = functionTypeOrNull(pt);
            if (ft == null) {
                // a deferred LAMBDA against a non-function, non-variable
                // param can never type — except the TOP type: a lambda
                // IS an Any (cast(lambda, @FunctionDefinition<Any>))
                if (slots.get(i) instanceof Part.Lambda
                        && !(com.legend.compiler.element.type.PlatformTypes.isAny(pt))) {
                    return false;
                }
                continue;
            }
            if (misfit(slots.get(i), ft.params().size()) != null) {
                return false;
            }
        }
        return true;
    }

    /** How many parameters the first function of {@code slot} that does not have {@code want} of them has; null
     *  where each has, or {@code slot} is no function. */
    private static @com.legend.base.Nullable Integer misfit(Part.@com.legend.base.Nullable Slot slot, int want) {
        if (slot instanceof Part.Lambda one) {
            return one.parameters() == want ? null : Integer.valueOf(one.parameters());
        }
        if (slot instanceof Part.Lambdas list) {
            for (Part.Lambda each : list.each()) {
                if (each.parameters() != want) {
                    return each.parameters();
                }
            }
        }
        return null;
    }

    /** The first lambda-vs-function-type parameter-count mismatch that
     * made {@code lambdaAritiesFit} reject {@code c}, spelled for the
     * no-overload diagnostic ("lambda has 2 parameter(s) but the
     * function type expects 1"). */
    private static @com.legend.base.Nullable String lambdaArityMismatch(
            TypedFunction c, List<Part.@com.legend.base.Nullable Slot> slots, TypedSpec[] typed) {
        for (int i = 0; i < slots.size() && i < c.parameters().size(); i++) {
            if (typed[i] != null
                    || c.parameters().get(i).type() instanceof Type.TypeVar) {
                continue;
            }
            Type.FunctionType ft = functionTypeOrNull(c.parameters().get(i).type());
            if (ft == null) {
                continue;
            }
            int want = ft.params().size();
            Integer has = misfit(slots.get(i), want);
            if (has != null) {
                return "lambda has " + has
                        + " parameter(s) but the function type expects " + want;
            }
        }
        return null;
    }

    TypedSpec synthBody(LambdaFunction lam, Env scope) {   // LambdaBodies: the one body rule
        return LambdaBodies.synthBody(t, lam, scope);
    }

    /** Type a lambda argument against its function-type parameter, with type vars partly solved in {@code b}. */
    TypedSpec typeLambda(LambdaFunction lam, Type functionParamType, Bindings b, Env env) {
        // (a lambda its caller wrote into a body typed into its call is typed as its author's code)
        return t.asItsAuthors(lam, () -> typeLambdaHere(lam, functionParamType, b, env));
    }

    private TypedSpec typeLambdaHere(LambdaFunction lam, Type functionParamType, Bindings b, Env env) {
        Type.FunctionType ftype = extractFunctionType(functionParamType);
        boolean multiStatement = false;
        // the objects a let splice evaluates apart (docs/OBJECT_IDENTITY_2026_10_20.md §4.4)
        java.util.Set<Object> untracked = java.util.Set.of();
        if (ftype.params().size() != lam.parameters().size()) {
            throw new TypeInferenceException("lambda has " + lam.parameters().size()
                    + " parameter(s) but the function type expects " + ftype.params().size());
        }
        if (lam.body().size() != 1 && !lam.parameters().isEmpty()) {
            // A parameterized lambda's [let*, final] body FOLDS by
            // source-level let-inlining (pure lets are value bindings —
            // β-substitution is exact, and the single-expression result
            // drops nothing at lowering). Non-let intermediates stay loud.
            LambdaFunction folded = SourceSubst.inlineLets(lam);
            if (folded == null) {
                multiStatement = true;   // the shared body rule, once params are in scope
            } else {
                untracked = SourceSubst.untrackedLetNodes(lam);
                lam = folded;
            }
        }

        Env lambdaScope = env;
        List<String> names = new ArrayList<>();
        List<Type.Param> scopeParams = new ArrayList<>();
        for (int i = 0; i < lam.parameters().size(); i++) {
            Type.Param solved = scopeParameter(ftype, i, b);
            Type paramType = solved.type();
            Multiplicity paramMult = solved.multiplicity();
            Variable pv = lam.parameters().get(i);
            // a SOURCE annotation refines a signature-side Any (real pure:
            // the declared annotation is authoritative for the lambda's
            // own scope — executionPlan's Function<{Any[1]->Any[*]}>
            // param family relies on it for {var:String[1]|...})
            if (pv.type() != null && paramType instanceof Type.ClassType ct
                    && com.legend.compiler.element.type.PlatformTypes.ANY.equals(ct.fqn())) {
                paramType = namedType(pv.type());
                if (pv.multiplicity() != null) {
                    paramMult = Multiplicity.from(pv.multiplicity());
                }
            }
            names.add(pv.name());
            scopeParams.add(new Type.Param(paramType, paramMult));
            lambdaScope = lambdaScope.with(pv.name(),
                    new ExprType(paramType, paramMult));
        }

        // ZERO-ARG multi-statement bodies: leading lets bind into scope
        // (real pure statement semantics; the typed lets stay as STATEMENTS
        // for the consumer's sequencing), the final expression is the value.
        List<TypedSpec> typedStmts = new ArrayList<>();
        for (int si = 0; !multiStatement && si < lam.body().size() - 1; si++) {
            ValueSpecification st = lam.body().get(si);
            if (st instanceof AppliedFunction lf2
                    && com.legend.compiler.ResolvedNames.form(lf2).orElse(null) == CoreFn.LET
                    && lf2.parameters().size() == 2
                    && lf2.parameters().get(0) instanceof CString ln) {
                TypedSpec val = synth(lf2.parameters().get(1), lambdaScope);
                lambdaScope = lambdaScope.withLet(ln.value(), val.info(),
                        lf2.parameters().get(1));
                typedStmts.add(new com.legend.compiler.spec.typed.TypedLet(
                        ln.value(), val, val.info()));
                continue;
            }
            // a non-let statement: typed and KEPT as a statement (real pure
            // sequences it and discards the value — |[]->toOneMany(); 1;);
            // whether SQL can sequence it is the lowering's question
            typedStmts.add(synth(st, lambdaScope));
        }
        TypedSpec body = multiStatement ? synthBody(lam, lambdaScope)
                : synth(lam.body().get(lam.body().size() - 1), lambdaScope);
        if (!untracked.isEmpty()) {
            body = com.legend.compiler.spec.typed.Evaluation.untrack(body, untracked);
        }

        return closeLambda(ftype, names, scopeParams, typedStmts, body, b);
    }

    /** The lambda of {@code names} whose last statement is {@code body}, typed, after {@code typedStmts}: its value
     *  checked against, or binding, the result {@code ftype} states. */
    private TypedLambda closeLambda(Type.FunctionType ftype, List<String> names, List<Type.Param> scopeParams,
            List<TypedSpec> typedStmts, TypedSpec body, Bindings b) {
        // An unbound return variable (map's V) is inferred from the body. A
        // solved return is resolved then CHECKED (subtype-friendly, bindings
        // untouched — the long-standing semantics; SchemaAlgebra always takes
        // this path, since resolve() owns return-position algebra). ONLY a
        // structured return still carrying free vars ({->Relation<T>[1]}: the
        // slot-join thunk) — where the resolve path could only throw — unifies
        // UNRESOLVED into b, so the body's shape SOLVES the vars and later
        // parameters (the cond lambda's T[1] rows) see the solution.
        Type retType = ftype.result().type();
        if (retType instanceof Type.TypeVar rv && !b.hasType(rv.name())) {
            b.bindType(rv.name(), body.info().type());
        } else if (retType instanceof Type.TypeVar rv
                && kernel.resolve(retType, b) instanceof Type.ClassType nil
                && nil.fqn().equals(com.legend.compiler.element.type.PlatformTypes.NIL)) {
            // The return variable was solved to Nil by a []-born argument
            // (fold's init): BOTTOM carries no constraint — the body's type
            // IS the solution (covariant upgrade; Nil vanishes, the same rule
            // as in collection LUBs and type-var accumulation).
            b.bindType(rv.name(), body.info().type());
        } else if (retType instanceof Type.SchemaAlgebra || !kernel.hasFreeTypeVars(retType, b)) {
            kernel.unify(kernel.resolve(retType, b), body.info().type(), new Bindings());
        } else {
            kernel.unify(retType, body.info().type(), b);
        }
        // The body's MULTIPLICITY must satisfy the declared return too — a many-valued
        // body cannot serve a to-one slot (engine rejects sortBy on a to-many key:
        // {T[1]->U[1]} with a [*] body is a type error, not a silent acceptance).
        // LOWER bound stays LENIENT for lambda results — the reference's
        // observed covariance (its own corpus compiles sortBy over
        // optional association paths, a [0..1] body against U[1]);
        // kernel.unifyMultResult is the one owner of that rule.
        // EXCEPT a NIL-typed body (println side effects: Nil[0] is the
        // bottom VALUE and conforms to any return slot — real pure
        // compiles rows->map(r|println(...)); corpus testWithFilterGroupBy).
        boolean nilBody = body.info().type()
                instanceof Type.ClassType nbc
                && com.legend.compiler.element.type.PlatformTypes.NIL
                        .equals(nbc.fqn());
        if (!nilBody) {
            kernel.unifyMultResult(ftype.result().multiplicity(),
                    body.info().multiplicity(), body.info().type(), b);
        }

        typedStmts.add(body);
        return lambda(names, scopeParams, typedStmts);
    }

    /** A lambda of typed statements: a function from its parameters to its last statement's value. */
    static TypedLambda lambda(List<String> names, List<Type.Param> parameters, List<TypedSpec> statements) {
        ExprType value = statements.get(statements.size() - 1).info();
        return new TypedLambda(names, List.copyOf(statements), new ExprType(
                new Type.FunctionType(parameters, new Type.Param(value.type(), value.multiplicity())),
                Multiplicity.Bounded.ONE));
    }

    /** Unwrap a {@code Function<{…}>} (or a bare {@code FunctionType}) parameter to its function type. */
    /** The function type a declared type carries — bare or Function<{...}>
     * wrapped — or null when it is not function-typed at all. */
    private static Type.@com.legend.base.Nullable FunctionType asFunctionType(Type t) {
        if (t instanceof Type.FunctionType ft) {
            return ft;
        }
        if (t instanceof Type.GenericType g && g.arguments().size() == 1
                && g.arguments().get(0) instanceof Type.FunctionType ft) {
            return ft;
        }
        return null;
    }

    static Type.FunctionType extractFunctionType(Type t) {
        Type.FunctionType ft = functionTypeOrNull(t);
        if (ft == null) {
            throw new TypeInferenceException("expected a function-typed parameter, got " + t.typeName());
        }
        return ft;
    }

    /** {@link #extractFunctionType}'s function type, or null where it refuses: for the arity checks, which ask
     *  every candidate's every deferred slot and took a refusal as a plain "no" (an exception's stack trace is
     *  costly in the browser's module: 2% of a large model's compile there, 2026-12-15). */
    private static Type.@com.legend.base.Nullable FunctionType functionTypeOrNull(Type t) {
        if (t instanceof Type.FunctionType ft) {
            return ft;
        }
        if (t instanceof Type.GenericType g && g.arguments().size() == 1
                && g.arguments().get(0) instanceof Type.FunctionType ft) {
            return ft;
        }
        return null;
    }

    /**
     * Type a mapped column specification against its {@code FuncColSpec<F,Z>} /
     * {@code FuncColSpecArray<F,Z>} parameter: each {@code alias:x|body} lambda is
     * checked against {@code F} (whose parameter is the already-bound source row /
     * element), and {@code Z} binds to the row the aliases + body types form. This
     * is the one place unification <em>drives the lambda typer</em> &mdash; the
     * output schema stays signature-computed ({@code Relation<Z>}, {@code T+Z}).
     */
    private TypedSpec colSpecOf(List<Part.Column> specs, boolean array, Type formal, Bindings b) {
        if (!(formal instanceof Type.GenericType g) || g.arguments().size() < 2) {
            throw new TypeInferenceException("expected a mapped column-spec parameter, got "
                    + formal.typeName());
        }
        if (genericRawIs(formal, com.legend.compiler.element.type.PlatformTypes.AGG_COL_SPEC)
                || genericRawIs(formal, com.legend.compiler.element.type.PlatformTypes.AGG_COL_SPEC_ARRAY)) {
            return aggColSpecOf(specs, array, g, b);
        }
        Type.FunctionType f = extractFunctionType(g.arguments().get(0));

        List<TypedFuncCol> cols = new ArrayList<>(specs.size());
        List<Type.Column> schema = new ArrayList<>(specs.size());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Part.Column cs : specs) {
            Part.Function first = cs.first();
            if (first == null) {
                throw new TypeInferenceException(
                        "~" + cs.name() + " needs a mapping expression (alias:x|…) here");
            }
            requireOnce(seen, cs.name());
            TypedLambda lam = (TypedLambda) first.typed(f, b);
            Type.Param result = lam.functionType().result();
            cols.add(new TypedFuncCol(cs.name(), lam));
            schema.add(new Type.Column(cs.name(), result.type(), result.multiplicity()));
        }

        if (!(g.arguments().get(1) instanceof Type.TypeVar z)) {
            throw new TypeInferenceException("the column-spec schema slot must be a variable, got "
                    + g.arguments().get(1).typeName());
        }
        b.bindType(z.name(), new Type.RelationType(schema));
        Type solved = new Type.GenericType(g.rawFqn(), List.of(f, new Type.RelationType(schema)));
        return array
                ? new TypedFuncColSpecArray(cols, ExprType.one(solved))
                : new TypedFuncColSpec(cols.get(0), ExprType.one(solved));
    }

    /** The column {@code name} of a list of columns, {@code seen} those before it: a list names each once. A lookup,
     *  since a list can be thousands of columns wide. */
    static void requireOnce(java.util.Set<String> seen, String name) {
        if (!seen.add(name)) {
            throw new SchemaInvariantException("duplicate column '" + name + "' in ~[…]");
        }
    }

    /** The columns of a column specification written as Pure, each function typed as the Pure it is. */
    private List<Part.Column> columnsOf(List<ColSpec> specs, Env env) {
        List<Part.Column> columns = new ArrayList<>(specs.size());
        for (ColSpec cs : specs) {
            LambdaFunction first = cs.function1();
            LambdaFunction second = cs.function2();
            columns.add(new Part.Column(cs.name(),
                    first == null ? null : (against, bound) -> typeLambda(first, against, bound, env),
                    second == null ? null : (against, bound) -> typeLambda(second, against, bound, env)));
        }
        return columns;
    }

    /**
     * Type an aggregate column specification against {@code AggColSpec<F1,F2,R>} /
     * {@code AggColSpecArray<F1,F2,R>}: per column, the map lambda checks against
     * {@code F1 = {T[1]->K[0..1]}} (binding {@code K} from its body) and the reduce
     * lambda against {@code F2 = {K[*]->V[0..1]}}; the column's type is the reduce
     * body's. {@code K}/{@code V} solve in a <em>per-column copy</em> of the
     * bindings &mdash; the array signature shares them only syntactically, each
     * aggregate's value type is its own (engine compiles each colspec independently).
     * {@code R} binds in the parent for the enclosing {@code Z+R}/{@code T+R} output.
     */
    private TypedSpec aggColSpecOf(List<Part.Column> specs, boolean array, Type.GenericType g, Bindings b) {
        if (g.arguments().size() != 3) {
            throw new TypeInferenceException("an aggregate column-spec parameter needs <map, reduce, R>, got "
                    + g.typeName());
        }
        Type.FunctionType mapF = extractFunctionType(g.arguments().get(0));
        Type.FunctionType reduceF = extractFunctionType(g.arguments().get(1));

        List<TypedAggCol> cols = new ArrayList<>(specs.size());
        List<Type.Column> schema = new ArrayList<>(specs.size());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Part.Column cs : specs) {
            Part.Function first = cs.first();
            Part.Function second = cs.second();
            if (first == null || second == null) {
                throw new TypeInferenceException("~" + cs.name()
                        + " needs a map and a reduce expression (alias:x|…:y|…) here");
            }
            requireOnce(seen, cs.name());
            Bindings local = b.copy();   // K/V are per-column (see javadoc)
            TypedLambda map = (TypedLambda) first.typed(mapF, local);
            TypedLambda reduce = (TypedLambda) second.typed(reduceF, local);
            Type.Param result = reduce.functionType().result();
            cols.add(new TypedAggCol(cs.name(), map, reduce, List.of()));
            schema.add(new Type.Column(cs.name(), result.type(), result.multiplicity()));
        }

        if (!(g.arguments().get(2) instanceof Type.TypeVar r)) {
            throw new TypeInferenceException("the aggregate schema slot must be a variable, got "
                    + g.arguments().get(2).typeName());
        }
        b.bindType(r.name(), new Type.RelationType(schema));
        Type solved = new Type.GenericType(g.rawFqn(),
                List.of(mapF, reduceF, new Type.RelationType(schema)));
        return array
                ? new TypedAggColSpecArray(cols, ExprType.one(solved))
                : new TypedAggColSpec(cols.get(0), ExprType.one(solved));    }

    // =====================================================================
    // Forms &mdash; the non-application ValueSpecification shapes
    // =====================================================================

    /**
     * PCT function-POINTER spellings carry the engine's mangled signature
     * tail ({@code tanh_Number_1__Float_1_}) — strip it and resolve the
     * plain name; the call's ACTUAL arguments pick the overload. A plain
     * name that resolves directly never demangles.
     */
    List<TypedFunction> functionCandidates(String name) {
        List<TypedFunction> found = ctx.findFunction(name);
        if (!found.isEmpty()) {
            return found;
        }
        // a function referenced by its engine SIGNATURE ID names ONE overload,
        // registered under that exact id (a spelling this platform cannot
        // reproduce is a miss, never a redirect)
        return ctx.findFunctionById(name);
    }

    /**
     * Call-aware overload set: when the resolver recorded IMPORT-AMBIGUITY
     * candidates on the node (several imported packages define the simple
     * name), the overload set is the UNION across all of them — real
     * pure's function matching collects across imports and signature
     * scoring picks. Single-referent calls keep the plain name path.
     */
    List<TypedFunction> functionCandidates(AppliedFunction af) {
        List<TypedFunction> found = candidatesOf(af);
        if (com.legend.builtin.DecisionProbe.INSTALLED != null) {
            com.legend.builtin.DecisionProbe.candidates(af.function(), "record",
                    found.stream().map(TypedFunction::definition));
        }
        return found;
    }

    private List<TypedFunction> candidatesOf(AppliedFunction af) {
        return candidatesOf(af.function(), af.referents());
    }

    List<TypedFunction> candidatesOf(String function, List<String> referents) {
        // THE RECORD IS THE ONLY SOURCE (L7 "resolve once"): a full name is its own referent, a bare call carries
        // the names the resolver or the builder recorded; a bare call with no record is one nothing declares, and
        // the caller reports it so. No lookup from the spelling.
        // one name's candidates are the model's own list: nothing to join, and every call asks
        if (com.legend.compiler.ResolvedNames.full(function)) {
            return functionCandidates(function);
        }
        if (referents.size() == 1) {
            return functionCandidates(referents.get(0));
        }
        List<TypedFunction> union = new ArrayList<>();
        RuntimeException firstBroken = null;
        for (String fqn : referents) {
            try {
                union.addAll(functionCandidates(fqn));
            } catch (RuntimeException e) {
                // an import candidate whose overloads are ALL signature-
                // broken (tolerant module): it cannot be meant — the
                // healthy candidates decide, exactly like a broken overload
                // inside one FQN. Surface it only if NOTHING is healthy.
                if (firstBroken == null) {
                    firstBroken = e;
                }
            }
        }
        if (union.isEmpty() && firstBroken != null) {
            throw firstBroken;
        }
        return union;
    }
}
