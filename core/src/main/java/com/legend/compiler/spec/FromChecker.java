package com.legend.compiler.spec;

import com.legend.error.NotImplementedException;
import com.legend.error.CatalogFeature;
import com.legend.error.CompileKind;
import com.legend.error.TypeInferenceException;
import com.legend.model.DataSpaceDefinition;
import com.legend.model.ServiceDefinition;

import com.legend.builtin.NativeFn;
import com.legend.compiler.DataSpaceIncludes;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.ExecutionContext;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedEval;
import com.legend.compiler.spec.typed.TypedFrom;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedPackageableRef;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.protocol.spec.AppliedFunction;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * {@code from} (engine {@code FromChecker}) &mdash; binds a value to an execution
 * context. Fully generic type-wise (a passthrough: {@code from<T>(Relation<T>[1]
 * [, runtime:Any[1]])} and the M2M {@code from<T>(T[*], mapping, runtime)});
 * every non-source argument must be a packageable-element reference (mapping /
 * runtime / data space), slotted onto the node for the back-end:
 * {@code from(src)} &rarr; (&mdash;, &mdash;); {@code from(src, runtime)} &rarr;
 * (&mdash;, runtime); {@code from(src, mapping, runtime)} &rarr; (mapping, runtime);
 * {@code from(src, dataSpace)} &rarr; (its default context's mapping, that context's runtime where it names one).
 */
final class FromChecker {

    private FromChecker() {
    }

    static TypedSpec check(Typer t, AppliedFunction af, Env env) {
        // bind-once (family D): from()'s non-source arguments are METADATA
        // references consumed by NODE KIND, and a let-bound ref reaches
        // here as a variable whose node identity is lost. Resolve the
        // let-alias channel first so the reference node survives typing
        // (engine parallel: use-site inScopeVars resolution). ADOPT only
        // a reference — a let whose rhs is a helper CALL (instance-built
        // runtimes/mappings) keeps its variable so the walk's own splice
        // channels behave exactly as before.
        if (af.parameters().size() > 1) {
            List<com.legend.protocol.spec.ValueSpecification> ps =
                    new ArrayList<>(af.parameters());
            boolean changed = false;
            for (int i = 1; i < ps.size(); i++) {
                com.legend.protocol.spec.ValueSpecification r =
                        env.resolveAlias(ps.get(i));
                if (r != ps.get(i) && r instanceof com.legend.protocol.spec
                        .PackageableElementPtr) {
                    ps.set(i, r);
                    changed = true;
                }
            }
            if (changed) {
                af = af.withParameters(ps);
            }
        }
        Application a = t.checkGeneric(af, env);
        List<TypedPackageableRef> refs = new ArrayList<>(a.args().size() - 1);
        // the runtime VALUE argument (a constructed instance, a helper call,
        // a let-bound variable): the special form's rule reads the execution
        // context off it ONCE (ExecutionContext.Reader) — the instance's
        // connection content is otherwise harness-ambient (the module
        // runtime supplies the connections), so the runtime SLOT stays empty
        // and the mapping ref alone names the context
        ExecutionContext bound = ExecutionContext.NONE;
        TypedSpec held = null;
        ExecutionContext space = null;
        for (int i = 1; i < a.args().size(); i++) {
            ExecutionContext ofSpace = ofDataSpace(t, a.args().get(i), LetChecker.values(t, env));
            if (ofSpace != null) {
                space = ofSpace;
                continue;
            }
            if (a.args().get(i) instanceof TypedPackageableRef ref) {
                refs.add(ref);
                continue;
            }
            if (LetChecker.values(t, env).apply(a.args().get(i)) instanceof TypedNativeCall get
                    && NativeFn.ResolverForm.of(get.callee().id()).orElse(null) == NativeFn.ResolverForm.ENVIRONMENT_GET) {
                refs.addAll(ofEnvironment(t, get, LetChecker.values(t, env)));
                continue;
            }
            if (a.args().get(i).info().type()
                    instanceof com.legend.compiler.element.type.Type
                            .ClassType ct
                    && (ct.fqn().equals(PlatformTypes.RUNTIME)
                            || t.model().isSubtype(ct.fqn(), PlatformTypes.RUNTIME))) {
                // a LET-BOUND runtime ($runtime = getModelChainRuntime($m) /
                // ^EngineRuntime(...)), or a let inside one: the let's value,
                // typed, IS the value read
                java.util.function.UnaryOperator<TypedSpec> lets = LetChecker.values(t, env);
                bound = reader(t.model())
                        .bind(lets)
                        .dbOfCopy(cp -> {
                            var store = connectionStoreOf(t, env, cp.source());
                            return store != null && store.properties().get("element")
                                    instanceof TypedPackageableRef el ? el.fullPath() : null;
                        })
                        .read(Optional.empty(), lets.apply(a.args().get(i)));
                // which model connections it holds is known where the functions around it and in it are inlined
                held = bound.runtime().isEmpty() && bound.jsonSources() == null ? a.args().get(i) : null;
                continue;
            }
            throw new TypeInferenceException("from() argument " + i
                    + " must be a mapping, a runtime or a data space reference, got "
                    + a.args().get(i).getClass().getSimpleName());
        }
        // slotting by KIND when instance-runtimes dropped a ref: a sole
        // surviving ref that is a MAPPING slots as the mapping (the
        // 3-arg from(src, mapping, <instance runtime>) shape)
        boolean soleIsMapping = refs.size() == 1
                && a.args().size() >= 3;
        Optional<TypedPackageableRef> mapping =
                refs.size() >= 2 || soleIsMapping
                        ? Optional.of(refs.get(0)) : Optional.empty();
        Optional<TypedPackageableRef> runtime = switch (refs.size()) {
            case 0 -> bound.runtime();
            case 1 -> soleIsMapping ? bound.runtime()
                    : Optional.of(refs.get(0));
            default -> Optional.of(refs.get(1));
        };
        if (space != null) {
            mapping = space.mapping();
            runtime = space.runtime();
        }
        // QUERY-SIDE chain channel (engine withChainedMappings_T_m__
        // Mapping_MANY__T_m_): source->withChainedMappings([...])->from(rt)
        // — identity on the stream; its mapping refs join chainMappings
        // and the node strips (same channel as ModelChainConnection)
        TypedSpec src = a.args().get(0);
        if (src instanceof com.legend.compiler.spec.typed.TypedNativeCall wc
                && com.legend.builtin.NativeFn.ResolverForm.of(wc.callee().id()).orElse(null) == com.legend.builtin.NativeFn.ResolverForm.WITH_CHAINED_MAPPINGS
                && wc.args().size() == 2) {
            List<String> queryChain = new ArrayList<>();
            collectMappingRefs(wc.args().get(1), queryChain);
            bound = bound.plusChain(queryChain);
            src = wc.args().get(0);
        }
        // withMapping (real mappingExtension.pure:386 — the from()
        // sibling routing marker): source->withMapping(M)[->cast(@..)]
        // ->from(runtime) IS from(source[->cast], M, runtime) — identity
        // on the stream, M slots as THE mapping, the marker strips (the
        // withChainedMappings idiom above; witnesses
        // testFromWithMapping{,AndIntermediateFuncCall}). An explicit
        // from-mapping wins over the marker (no silent override).
        TypedPackageableRef[] wmRef = new TypedPackageableRef[1];
        src = stripWithMapping(src, wmRef);
        if (wmRef[0] != null && mapping.isEmpty()) {
            mapping = Optional.of(wmRef[0]);
        }
        return new TypedFrom(src, bound.withMapping(mapping).withRuntime(runtime), held, a.out());
    }

    /** The execution context {@code asked} names: a data space's default one, or the one of the key {@code space->get(key)}
     *  reads (legend-engine's {@code meta::pure::metamodel::dataSpace::get}, in its words where the key names none): its
     *  mapping, and its runtime where it names one; null where {@code asked} is of no data space. */
    private static @com.legend.base.Nullable ExecutionContext ofDataSpace(Typer t, TypedSpec asked,
            UnaryOperator<TypedSpec> lets) {
        TypedSpec value = lets.apply(asked);
        TypedNativeCall get = value instanceof TypedNativeCall call && NativeFn.ResolverForm.of(call.callee().id())
                .orElse(null) == NativeFn.ResolverForm.DATA_SPACE_GET ? call : null;
        if (!((get == null ? value : lets.apply(get.args().get(0))) instanceof TypedPackageableRef named)
                || !named.info().type().equals(new Type.ClassType(PlatformTypes.DATA_SPACE))) {
            return null;
        }
        DataSpaceDefinition space = t.model().findDataSpace(named.fullPath()).orElseThrow();
        String name = get == null ? space.defaultExecutionContext()
                : key(get.args().get(1), "the data space " + named.fullPath(), lets);
        if (name == null) {
            throw new TypeInferenceException(CompileKind.DATA_SPACE_ASKED_NO_DEFAULT, List.of(named.fullPath()));
        }
        DataSpaceDefinition.ExecutionContext context = space.executionContexts().stream()
                .filter(c -> c.name().equals(name)).findFirst().orElseThrow(() -> new TypeInferenceException(
                        CompileKind.DATA_SPACE_KEY_UNKNOWN, List.of(name, named.fullPath())));
        return ExecutionContext.of(
                Optional.of(new TypedPackageableRef(DataSpaceIncludes.mappingOf(space, context, t.model()::findDataProduct),
                        ExprType.one(new Type.ClassType(PlatformTypes.MAPPING)))),
                Optional.ofNullable(context.defaultRuntime()).map(r -> new TypedPackageableRef(r,
                        ExprType.one(new Type.ClassType(PlatformTypes.PACKAGEABLE_RUNTIME)))));
    }

    /** What an execution environment holds under the key {@code get} reads, {@code environment->get(key)} or
     *  {@code environment->get(masterKey, subKey)}: its mapping and its runtime (legend-engine's
     *  {@code meta::legend::service::get}, in its words where the key names none). */
    private static List<TypedPackageableRef> ofEnvironment(Typer t, TypedNativeCall get, UnaryOperator<TypedSpec> lets) {
        if (!(lets.apply(get.args().get(0)) instanceof TypedPackageableRef named)) {
            throw new NotImplementedException(CatalogFeature.EXECUTION_ENVIRONMENT,
                    "an execution environment that is not named where it is read is not"
                    + " supported yet");
        }
        List<ServiceDefinition.KeyedExecution> executions = t.model().findExecutionEnvironment(named.fullPath())
                .orElseThrow().executions();
        boolean grouped = !executions.isEmpty() && executions.get(0).masterKey() != null;
        if (grouped != (get.args().size() == 3)) {
            throw new TypeInferenceException(grouped ? CompileKind.ENVIRONMENT_SUBKEY_UNREAD
                    : CompileKind.ENVIRONMENT_SUBKEY_UNKNOWN, List.of(named.fullPath()));
        }
        if (grouped) {
            String master = key(get.args().get(1), "the execution environment " + named.fullPath(), lets);
            executions = executions.stream().filter(e -> master.equals(e.masterKey())).toList();
            if (executions.isEmpty()) {
                throw new TypeInferenceException(CompileKind.ENVIRONMENT_KEY_UNKNOWN,
                        List.of("master key", master, named.fullPath()));
            }
        }
        String key = key(get.args().get(get.args().size() - 1), "the execution environment " + named.fullPath(), lets);
        ServiceDefinition.KeyedExecution execution = executions.stream().filter(e -> key.equals(e.keyValue()))
                .findFirst().orElseThrow(() -> new TypeInferenceException(CompileKind.ENVIRONMENT_KEY_UNKNOWN,
                        List.of(grouped ? "sub key" : "key", key, named.fullPath())));
        if (execution.mapping() == null || execution.runtime() == null) {
            throw new NotImplementedException(CatalogFeature.EXECUTION_ENVIRONMENT,
                    "the execution environment " + named.fullPath() + " gives '" + key
                    + "' its runtime in place or by components, which is not supported yet");
        }
        return List.of(
                new TypedPackageableRef(execution.mapping(), ExprType.one(new Type.ClassType(PlatformTypes.MAPPING))),
                new TypedPackageableRef(execution.runtime(),
                        ExprType.one(new Type.ClassType(PlatformTypes.PACKAGEABLE_RUNTIME))));
    }

    /** The key {@code written} is, which {@code read} is read by: a String, itself, through its let, or as a parameter's value bound at its declared
     *  type ({@code {p: String[1]|$p}->eval('QA')}). */
    private static String key(TypedSpec written, String read, UnaryOperator<TypedSpec> lets) {
        TypedSpec value = lets.apply(written);
        while (value instanceof TypedEval eval && eval.args().size() == 1 && eval.fn() instanceof TypedLambda same
                && same.body().size() == 1 && same.body().get(0) instanceof TypedVariable itself
                && same.parameters().equals(List.of(itself.name()))) {
            value = lets.apply(eval.args().get(0));
        }
        if (value instanceof TypedCString key) {
            return key.value();
        }
        throw new NotImplementedException(CatalogFeature.EXECUTION_ENVIRONMENT,
                    read + " is read by a key that is not a written String, which is not supported yet");
    }

    /** The reader of a runtime written over {@code model}'s functions and declared runtimes. */
    static ExecutionContext.Reader reader(com.legend.compiler.element.ModelContext model) {
        return ExecutionContext.reader().overloads(model::findFunction).declaresModelConnection(
                fqn -> !model.modelChains(fqn).isEmpty() || !model.jsonConnections(fqn).isEmpty());
    }

    /** {@code answer}, a query's or that of an access point's or a view's function, read through the mapping it ends by
     *  naming, {@code ->withMapping(M)}: its runtime is whoever runs it's to name. Any other, itself. */
    static TypedSpec throughItsMapping(TypedSpec answer) {
        TypedPackageableRef[] named = new TypedPackageableRef[1];
        TypedSpec read = stripWithMapping(answer, named);
        return named[0] == null ? answer
                : new TypedFrom(read, ExecutionContext.NONE.withMapping(Optional.of(named[0])), answer.info());
    }

    /** Strip a {@code withMapping(M)} marker off the from-source spine,
     * seeing through casts (the intermediate-call witness); the found
     * mapping ref lands in {@code found[0]}. Any other shape passes
     * through untouched — unrecognized spellings stay loud downstream. */
    private static TypedSpec stripWithMapping(TypedSpec n,
            TypedPackageableRef[] found) {
        if (n instanceof com.legend.compiler.spec.typed.TypedNativeCall wm
                && com.legend.builtin.NativeFn.ResolverForm.of(wm.callee().id()).orElse(null) == com.legend.builtin.NativeFn.ResolverForm.WITH_MAPPING
                && wm.args().size() == 2
                && wm.args().get(1) instanceof TypedPackageableRef mref) {
            found[0] = mref;
            return wm.args().get(0);
        }
        if (n instanceof com.legend.compiler.spec.typed.TypedCast c) {
            TypedSpec inner = stripWithMapping(c.source(), found);
            return inner == c.source() ? n
                    : c.withChildren(List.of(inner));
        }
        return n;
    }

    private static void collectMappingRefs(TypedSpec n,
            List<String> out) {
        if (n instanceof TypedPackageableRef r) {
            out.add(r.fullPath());
            return;
        }
        for (TypedSpec c : n.children()) {
            collectMappingRefs(c, out);
        }
    }

    /** The {@code ^ConnectionStore(element=…, connection=…)} instance
     * whose {@code .connection} the expression denotes — structural
     * navigation over constructed values: {@code $runtime.connectionStores
     * ->at(0).connection->cast(@…)} through lets and zero-arg helpers
     * ({@code testRuntime()}). Null when the expression is not that shape. */
    private static com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedNewInstance
            connectionStoreOf(Typer t, Env env, TypedSpec e) {
        TypedSpec cur = e;
        while (cur instanceof com.legend.compiler.spec.typed.TypedCast c) {
            cur = c.source();
        }
        if (cur instanceof com.legend.compiler.spec.typed.TypedVariable v) {
            com.legend.protocol.spec.ValueSpecification raw =
                    env.resolveAlias(new com.legend.protocol.spec.Variable(v.name()));
            return raw instanceof com.legend.protocol.spec.Variable ? null
                    : connectionStoreOf(t, env, t.synth(raw, env));
        }
        if (cur instanceof com.legend.compiler.spec.typed.TypedPropertyAccess pa
                && pa.property().equals("connection")) {
            TypedSpec store = instanceOf(t, env, pa.source());
            return store instanceof com.legend.compiler.spec.typed.TypedNewInstance ni
                    ? ni : null;
        }
        return null;
    }

    /** The constructed instance an expression denotes: {@code ^X(...)}
     * itself, {@code coll->at(k)} of a literal collection, {@code inst.prop},
     * a let-bound variable, a zero-arg helper's value. */
    private static @com.legend.base.Nullable TypedSpec instanceOf(Typer t, Env env,
            TypedSpec e) {
        TypedSpec cur = e;
        while (cur instanceof com.legend.compiler.spec.typed.TypedCast c) {
            cur = c.source();
        }
        return switch (cur) {
            case com.legend.compiler.spec.typed.TypedNewInstance ni -> ni;
            case com.legend.compiler.spec.typed.TypedCollection tc
                    when tc.elements().size() == 1 -> instanceOf(t, env, tc.elements().get(0));
            case com.legend.compiler.spec.typed.TypedVariable v -> {
                com.legend.protocol.spec.ValueSpecification raw =
                        env.resolveAlias(new com.legend.protocol.spec.Variable(v.name()));
                yield raw instanceof com.legend.protocol.spec.Variable ? null
                        : instanceOf(t, env, t.synth(raw, env));
            }
            case com.legend.compiler.spec.typed.TypedPropertyAccess pa -> {
                TypedSpec src = instanceOf(t, env, pa.source());
                TypedSpec pv = src instanceof com.legend.compiler.spec.typed.TypedNewInstance ni
                        ? ni.properties().get(pa.property()) : null;
                yield pv == null ? null : instanceOf(t, env, pv);
            }
            case com.legend.compiler.spec.typed.TypedNativeCall nc
                    when !nc.args().isEmpty()
                    && (ResultEnvelopeSplice.AT_FQN.equals(nc.callee().qualifiedName())
                        || ResultEnvelopeSplice.TO_ONE_FQN.equals(nc.writtenName())
                        || ResultEnvelopeSplice.FIRST_FQN.equals(nc.callee().qualifiedName())) -> {
                TypedSpec coll = instanceOf(t, env, nc.args().get(0));
                if (coll instanceof com.legend.compiler.spec.typed.TypedCollection tc2) {
                    int k = nc.args().size() == 2 && nc.args().get(1)
                            instanceof com.legend.compiler.spec.typed.TypedCInteger ci
                            ? ci.value().intValue() : 0;
                    yield k >= 0 && k < tc2.elements().size()
                            ? instanceOf(t, env, tc2.elements().get(k)) : null;
                }
                yield coll;
            }
            case com.legend.compiler.spec.typed.TypedUserCall uc
                    when uc.args().isEmpty() && uc.callee().statements().isPresent()
                    && !uc.callee().statements().get().isEmpty() -> {
                var body = t.bodyOf(uc.callee());
                yield instanceOf(t, env, t.synth(body.get(body.size() - 1), env));
            }
            case null, default -> null;
        };
    }
}
